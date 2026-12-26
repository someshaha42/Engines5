package com.example.framescope.cutout

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipInputStream

@Serializable
private data class CutoutRegistryFile(
    val models: List<CutoutModelInfo> = emptyList()
)

/**
 * Stores and validates user-imported MediaPipe TFLite cutout models in app-private storage:
 * `filesDir/cutout_models/`.
 *
 * Supports:
 * 1. Individual `.tflite` import (single or multiple selection).
 * 2. Single `.zip` archive import extracting only recognized model files with zip-slip protection.
 *
 * `selfie_segmenter.tflite` (~244 KB) and `hair_segmenter.tflite` (~763 KB) are bundled
 * inside APK assets (`assets/cutout_models/`) and automatically seeded into app-private
 * storage on first launch. `selfie_multiclass_256x256.tflite` is NOT bundled and must be
 * imported by the user (individually or inside a `.zip` archive).
 * Already-valid imported models are preserved across partial imports.
 */
class CutoutModelManager(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val modelsDir: File
        get() = File(context.filesDir, "cutout_models").apply { if (!exists()) mkdirs() }

    private val registryFile: File
        get() = File(modelsDir, "registry.json")

    suspend fun loadSnapshot(): CutoutModelSnapshot = withContext(Dispatchers.IO) {
        val reg = readRegistry()
        val valid = mutableMapOf<CutoutModelKind, CutoutModelInfo>()
        var dirty = false

        for (info in reg.models) {
            val kind = info.kind
            val file = File(info.localPath)
            if (kind != null && file.exists() && file.length() >= kind.minExpectedBytes && hasValidTfliteHeader(file)) {
                valid[kind] = info
            } else {
                dirty = true
            }
        }

        if (seedBundledModelsIfMissing(valid)) {
            dirty = true
        }

        if (dirty) {
            writeRegistry(CutoutRegistryFile(valid.values.toList()))
        }
        CutoutModelSnapshot(valid)
    }

    private fun seedBundledModelsIfMissing(
        currentValid: MutableMap<CutoutModelKind, CutoutModelInfo>
    ): Boolean {
        var addedAny = false
        for (kind in CutoutModelKind.entries) {
            if (!kind.isBundledByDefault || currentValid.containsKey(kind)) continue
            val assetPath = "cutout_models/${kind.expectedFileName}"
            val tempFile = File(modelsDir, "${kind.name.lowercase(Locale.US)}_asset_${System.currentTimeMillis()}.tmp")
            val targetFile = File(modelsDir, kind.expectedFileName)
            val seeded = runCatching {
                val digest = MessageDigest.getInstance("SHA-256")
                context.assets.open(assetPath).use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            digest.update(buf, 0, read)
                        }
                        output.flush()
                    }
                }
                if (validateTfliteFile(tempFile, kind) != null) {
                    runCatching { tempFile.delete() }
                    return@runCatching false
                }
                if (targetFile.exists()) {
                    runCatching { targetFile.delete() }
                }
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    runCatching { tempFile.delete() }
                }
                val shaPrefix = digest.digest().joinToString("") { "%02x".format(it) }.take(12)
                currentValid[kind] = CutoutModelInfo(
                    kindName = kind.name,
                    fileName = kind.expectedFileName,
                    localPath = targetFile.absolutePath,
                    fileSizeBytes = targetFile.length(),
                    sha256Prefix = shaPrefix,
                    headerValid = true,
                    importedAtMs = System.currentTimeMillis(),
                    isBundled = true
                )
                true
            }.getOrDefault(false)
            if (seeded) addedAny = true
        }
        return addedAny
    }

    /**
     * Imports one or more URIs (either `.tflite` files or `.zip` archives).
     * Never deletes already-valid models that weren't included in this selection.
     */
    suspend fun importUris(uris: List<Uri>): CutoutImportSummary = withContext(Dispatchers.IO) {
        val imported = mutableListOf<CutoutModelKind>()
        val skipped = mutableListOf<String>()
        val errors = mutableListOf<String>()

        val currentMap = loadSnapshot().modelsByKind.toMutableMap()

        for (uri in uris) {
            val displayName = queryDisplayName(uri) ?: "model.tflite"
            val magic = peekMagicHeader(uri)
            val isZip = magic.isZip || displayName.lowercase(Locale.US).endsWith(".zip")
            val isTflite = magic.isTflite

            when {
                isZip -> {
                    val zipResult = extractModelsFromZip(uri, currentMap)
                    imported += zipResult.first
                    skipped += zipResult.second
                    errors += zipResult.third
                }

                isTflite -> {
                    val singleResult = importSingleTflite(uri, displayName, currentMap)
                    singleResult.onSuccess { kind ->
                        imported += kind
                    }.onFailure { err ->
                        errors += err.message ?: "Not supported"
                    }
                }

                else -> {
                    errors += "Not supported"
                }
            }
        }

        writeRegistry(CutoutRegistryFile(currentMap.values.toList()))
        val finalSnapshot = CutoutModelSnapshot(currentMap.toMap())
        CutoutImportSummary(
            importedKinds = imported.distinct(),
            skippedEntries = skipped,
            errors = errors,
            snapshot = finalSnapshot
        )
    }

    suspend fun removeModel(kind: CutoutModelKind): CutoutModelSnapshot = withContext(Dispatchers.IO) {
        val currentMap = loadSnapshot().modelsByKind.toMutableMap()
        currentMap.remove(kind)?.let { old ->
            CutoutSegmenterEngine.releaseModelPath(old.localPath)
            runCatching { File(old.localPath).delete() }
        }
        writeRegistry(CutoutRegistryFile(currentMap.values.toList()))
        CutoutModelSnapshot(currentMap.toMap())
    }

    private fun importSingleTflite(
        uri: Uri,
        displayName: String,
        currentMap: MutableMap<CutoutModelKind, CutoutModelInfo>
    ): Result<CutoutModelKind> = runCatching {
        val tempFile = File(modelsDir, "import_${System.currentTimeMillis()}.tmp")
        val shaPrefix = copyUriToTempAndHash(uri, tempFile)

        if (!isValidRawTflite(tempFile)) {
            runCatching { tempFile.delete() }
            error("Not supported")
        }

        val kind = detectModelKind(
            tempFile = tempFile,
            originalName = displayName,
            currentMap = currentMap
        )
        val targetFile = File(modelsDir, kind.expectedFileName)
        commitModelFile(tempFile, targetFile, kind, shaPrefix, currentMap)
        kind
    }

    /**
     * Returns (importedKinds, skippedEntries, errors).
     * Accepts any `.tflite` / `TFL3` model entry inside the ZIP regardless of filename.
     * Enforces zip-slip protection, skips non-model entries safely, and enforces per-entry byte cap.
     */
    private fun extractModelsFromZip(
        uri: Uri,
        currentMap: MutableMap<CutoutModelKind, CutoutModelInfo>
    ): Triple<List<CutoutModelKind>, List<String>, List<String>> {
        val imported = mutableListOf<CutoutModelKind>()
        val skipped = mutableListOf<String>()
        val errors = mutableListOf<String>()

        runCatching {
            val stream = context.contentResolver.openInputStream(uri)
                ?: error("Unable to open selected ZIP archive.")
            stream.use { raw ->
                ZipInputStream(BufferedInputStream(raw)).use { zis ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        try {
                            if (entry.isDirectory) continue
                            val entryName = entry.name
                            // Reject suspicious path traversal entries (zip-slip guard)
                            if (entryName.contains("..") || entryName.startsWith("/") || entryName.startsWith("\\")) {
                                skipped += entryName
                                continue
                            }
                            val baseName = entryName.substringAfterLast('/').substringAfterLast('\\')
                            if (baseName.startsWith("._") || baseName.isBlank()) {
                                continue
                            }
                            if (!baseName.lowercase(Locale.US).endsWith(".tflite")) {
                                continue
                            }

                            val tempFile = File(modelsDir, "zip_${System.currentTimeMillis()}_${imported.size}.tmp")
                            val digest = MessageDigest.getInstance("SHA-256")
                            var totalBytes = 0L
                            var exceededCap = false

                            FileOutputStream(tempFile).use { fos ->
                                while (true) {
                                    val read = zis.read(buffer)
                                    if (read <= 0) break
                                    totalBytes += read
                                    if (totalBytes > MAX_MODEL_BYTES) {
                                        exceededCap = true
                                        break
                                    }
                                    fos.write(buffer, 0, read)
                                    digest.update(buffer, 0, read)
                                }
                                fos.flush()
                            }

                            if (exceededCap || !isValidRawTflite(tempFile)) {
                                runCatching { tempFile.delete() }
                                skipped += baseName
                                continue
                            }

                            val kind = detectModelKind(
                                tempFile = tempFile,
                                originalName = baseName,
                                currentMap = currentMap
                            )
                            val targetFile = File(modelsDir, kind.expectedFileName)
                            val shaPrefix = digest.digest().joinToString("") { "%02x".format(it) }.take(12)
                            commitModelFile(tempFile, targetFile, kind, shaPrefix, currentMap)
                            imported += kind
                        } finally {
                            zis.closeEntry()
                        }
                    }
                }
            }
        }.onFailure { err ->
            errors += err.message ?: "Not supported"
        }

        if (imported.isEmpty() && errors.isEmpty()) {
            errors += "Not supported"
        }
        return Triple(imported, skipped, errors)
    }

    private fun isValidRawTflite(file: File): Boolean {
        return file.exists() &&
            file.length() >= MIN_MODEL_BYTES &&
            file.length() <= MAX_MODEL_BYTES &&
            hasValidTfliteHeader(file)
    }

    /**
     * Determines which model slot a validated TFLite file belongs to WITHOUT requiring
     * any exact filename:
     * 1. Inspects MediaPipe output labels inside the TFLite model metadata.
     * 2. Falls back to loose filename hints if metadata labels are absent.
     * 3. Falls back to the single currently missing slot (e.g. selfie_multiclass_256x256.tflite).
     * 4. Falls back to model file size heuristic.
     */
    private fun detectModelKind(
        tempFile: File,
        originalName: String,
        currentMap: Map<CutoutModelKind, CutoutModelInfo>
    ): CutoutModelKind {
        val labels = CutoutSegmenterEngine.inspectModelLabels(context, tempFile)
            .map { it.lowercase(Locale.US) }

        if (labels.isNotEmpty()) {
            val isMulticlass = labels.size >= 4 ||
                labels.any { it.contains("clothes") || it.contains("body") || it.contains("face") }
            if (isMulticlass) return CutoutModelKind.SELFIE_MULTICLASS

            val isHairOnly = labels.any { it.contains("hair") } && labels.size <= 3
            if (isHairOnly) return CutoutModelKind.HAIR_SEGMENTER

            if (labels.size in 1..3) return CutoutModelKind.SELFIE_SEGMENTER
        }

        val lowerName = originalName.lowercase(Locale.US)
        when {
            lowerName.contains("multiclass") || lowerName.contains("multi") -> return CutoutModelKind.SELFIE_MULTICLASS
            lowerName.contains("hair") -> return CutoutModelKind.HAIR_SEGMENTER
            lowerName.contains("selfie") -> return CutoutModelKind.SELFIE_SEGMENTER
        }

        val missing = CutoutModelKind.entries.filterNot { currentMap.containsKey(it) }
        if (missing.size == 1) return missing.first()

        val sizeBytes = tempFile.length()
        return when {
            sizeBytes >= 2L * 1024L * 1024L -> CutoutModelKind.SELFIE_MULTICLASS
            sizeBytes >= 450L * 1024L -> CutoutModelKind.HAIR_SEGMENTER
            else -> CutoutModelKind.SELFIE_SEGMENTER
        }
    }

    private fun commitModelFile(
        tempFile: File,
        targetFile: File,
        kind: CutoutModelKind,
        shaPrefix: String,
        currentMap: MutableMap<CutoutModelKind, CutoutModelInfo>
    ) {
        CutoutSegmenterEngine.releaseModelPath(targetFile.absolutePath)
        if (targetFile.exists()) {
            runCatching { targetFile.delete() }
        }
        if (!tempFile.renameTo(targetFile)) {
            tempFile.copyTo(targetFile, overwrite = true)
            runCatching { tempFile.delete() }
        }
        currentMap[kind] = CutoutModelInfo(
            kindName = kind.name,
            fileName = kind.expectedFileName,
            localPath = targetFile.absolutePath,
            fileSizeBytes = targetFile.length(),
            sha256Prefix = shaPrefix,
            headerValid = true,
            importedAtMs = System.currentTimeMillis(),
            isBundled = false
        )
    }

    private fun validateTfliteFile(file: File, kind: CutoutModelKind): String? {
        if (!file.exists() || file.length() < kind.minExpectedBytes) {
            return "${kind.expectedFileName} is too small or empty (${file.length()} bytes)."
        }
        if (file.length() > MAX_MODEL_BYTES) {
            return "${kind.expectedFileName} exceeds the maximum supported file size."
        }
        if (!hasValidTfliteHeader(file)) {
            return "Not supported"
        }
        return null
    }

    private fun hasValidTfliteHeader(file: File): Boolean {
        return runCatching {
            FileInputStream(file).use { fis ->
                val header = ByteArray(8)
                val read = fis.read(header)
                read == 8 &&
                    header[4] == 'T'.code.toByte() &&
                    header[5] == 'F'.code.toByte() &&
                    header[6] == 'L'.code.toByte() &&
                    header[7] == '3'.code.toByte()
            }
        }.getOrDefault(false)
    }

    private fun copyUriToTempAndHash(uri: Uri, target: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val input = context.contentResolver.openInputStream(uri)
            ?: error("Unable to open selected model file.")
        input.use { raw ->
            FileOutputStream(target).use { out ->
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val read = raw.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_MODEL_BYTES) {
                        error("Selected file exceeds maximum allowed model size.")
                    }
                    out.write(buf, 0, read)
                    digest.update(buf, 0, read)
                }
                out.flush()
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }.take(12)
    }

    private fun queryDisplayName(uri: Uri): String? {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) return cursor.getString(idx)
                    }
                }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun readRegistry(): CutoutRegistryFile {
        if (!registryFile.exists()) return CutoutRegistryFile()
        return runCatching {
            json.decodeFromString<CutoutRegistryFile>(registryFile.readText())
        }.getOrDefault(CutoutRegistryFile())
    }

    private fun writeRegistry(reg: CutoutRegistryFile) {
        runCatching {
            val tmp = File(modelsDir, "registry.json.tmp")
            tmp.writeText(json.encodeToString(reg))
            if (!tmp.renameTo(registryFile)) {
                tmp.copyTo(registryFile, overwrite = true)
                tmp.delete()
            }
        }
    }

    private data class MagicKind(val isZip: Boolean, val isTflite: Boolean)

    private fun peekMagicHeader(uri: Uri): MagicKind {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { inp ->
                val header = ByteArray(8)
                val read = inp.read(header)
                val isZip = read >= 4 &&
                    header[0] == 0x50.toByte() &&
                    header[1] == 0x4B.toByte()
                val isTflite = read >= 8 &&
                    header[4] == 'T'.code.toByte() &&
                    header[5] == 'F'.code.toByte() &&
                    header[6] == 'L'.code.toByte() &&
                    header[7] == '3'.code.toByte()
                MagicKind(isZip = isZip, isTflite = isTflite)
            } ?: MagicKind(isZip = false, isTflite = false)
        }.getOrDefault(MagicKind(isZip = false, isTflite = false))
    }

    companion object {
        private const val MIN_MODEL_BYTES = 64L * 1024L
        private const val MAX_MODEL_BYTES = 200L * 1024L * 1024L // 200 MB safety cap per model
    }
}
