package com.example.framescope.caption

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dev.ffmpegkit.whisper.Whisper
import dev.ffmpegkit.whisper.WhisperModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * Manages cached native whisper.cpp model handle so repeated transcriptions
 * reuse the loaded GGML weights without re-reading 82–264 MB from storage.
 */
object WhisperRuntimeCache {
    private val mutex = Mutex()
    private var loadedPath: String? = null
    private var loadedModel: WhisperModel? = null

    suspend fun getOrLoad(context: Context, modelPath: String): WhisperModel = mutex.withLock {
        val existing = loadedModel
        if (existing != null && existing.isValid && loadedPath == modelPath) {
            return@withLock existing
        }
        releaseLocked()
        val fresh = Whisper.loadModel(context, modelPath)
        loadedPath = modelPath
        loadedModel = fresh
        fresh
    }

    suspend fun releaseIfMatches(modelPath: String) = mutex.withLock {
        if (loadedPath == modelPath) {
            releaseLocked()
        }
    }

    suspend fun releaseAll() = mutex.withLock {
        releaseLocked()
    }

    private fun releaseLocked() {
        val prev = loadedModel
        loadedModel = null
        loadedPath = null
        if (prev != null && prev.isValid) {
            runCatching { Whisper.releaseModel(prev) }
        }
    }
}

@Serializable
private data class WhisperRegistry(
    val selectedModelId: String? = null,
    val models: List<WhisperModelInfo> = emptyList()
)

data class WhisperModelSnapshot(
    val selectedModel: WhisperModelInfo? = null,
    val models: List<WhisperModelInfo> = emptyList()
)

data class WhisperBatchImportResult(
    val imported: List<WhisperModelInfo>,
    val skippedDuplicates: Int = 0,
    val unsupportedCount: Int = 0,
    val errorMessages: List<String> = emptyList()
)

/**
 * Manages user-imported whisper.cpp GGML models (.bin) such as:
 * - ggml-small.en-q8_0.bin (~264 MB, Small English Q8_0)
 * - ggml-base.en-q8_0.bin (~81.8 MB, Base English Q8_0)
 *
 * Models are NEVER bundled in the APK or downloaded automatically — users import
 * their own .bin files from device storage into app-private filesDir/whisper_models/.
 */
class WhisperModelManager(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val modelsDir: File
        get() = File(context.filesDir, "whisper_models").apply { if (!exists()) mkdirs() }

    private val registryFile: File
        get() = File(modelsDir, "registry.json")

    suspend fun loadSnapshot(): WhisperModelSnapshot = withContext(Dispatchers.IO) {
        val reg = readRegistry()
        val validModels = reg.models.filter { info ->
            val f = File(info.localPath)
            f.exists() && f.length() > 0L
        }
        val selectedId = reg.selectedModelId?.takeIf { id -> validModels.any { it.id == id } }
            ?: validModels.firstOrNull()?.id

        if (validModels.size != reg.models.size || selectedId != reg.selectedModelId) {
            writeRegistry(WhisperRegistry(selectedId, validModels))
        }
        WhisperModelSnapshot(
            selectedModel = validModels.firstOrNull { it.id == selectedId },
            models = validModels
        )
    }

    suspend fun importModel(uri: Uri): Result<WhisperModelInfo> = withContext(Dispatchers.IO) {
        val batch = importModels(listOf(uri))
        val first = batch.imported.firstOrNull()
        if (first != null) {
            Result.success(first)
        } else {
            val msg = batch.errorMessages.firstOrNull()
                ?: if (batch.skippedDuplicates > 0) "Model is already imported."
                else "Not supported — invalid Whisper GGML model or ZIP file."
            Result.failure(IllegalArgumentException(msg))
        }
    }

    /**
     * Imports one or multiple selected URIs in a single batch.
     * Supports BOTH direct Whisper GGML model files AND .zip archives (even mixed together),
     * detected strictly by binary magic bytes (never by filename or extension).
     */
    suspend fun importModels(uris: List<Uri>): WhisperBatchImportResult = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) {
            return@withContext WhisperBatchImportResult(imported = emptyList())
        }
        val reg = readRegistry()
        val workingModels = reg.models.toMutableList()
        val newlyImported = mutableListOf<WhisperModelInfo>()
        var skippedDuplicates = 0
        var unsupportedCount = 0
        val errors = mutableListOf<String>()
        var lastSelectedId = reg.selectedModelId

        fun tryAddModel(info: WhisperModelInfo, file: File): Boolean {
            if (!info.headerValid) {
                runCatching { file.delete() }
                return false
            }
            val duplicate = workingModels.firstOrNull {
                it.sha256Prefix == info.sha256Prefix && it.sizeBytes == info.sizeBytes
            }
            if (duplicate != null) {
                runCatching { file.delete() }
                skippedDuplicates++
                lastSelectedId = duplicate.id
                return true
            }
            workingModels += info
            newlyImported += info
            lastSelectedId = info.id
            return true
        }

        for (uri in uris) {
            val displayName = queryDisplayName(uri)?.takeIf { it.isNotBlank() } ?: "whisper-model.bin"
            when (peekInputKind(uri)) {
                InputKind.GGML -> {
                    val result = runCatching {
                        val modelId = UUID.randomUUID().toString()
                        val targetFile = File(modelsDir, "$modelId.bin")
                        val shaPrefix = copyUriToFileAndHash(uri, targetFile)
                        val info = inspectGgmlModel(modelId, displayName, targetFile, shaPrefix)
                        info to targetFile
                    }
                    result.fold(
                        onSuccess = { (info, file) ->
                            if (!tryAddModel(info, file)) {
                                unsupportedCount++
                                errors += "Not supported: $displayName"
                            }
                        },
                        onFailure = { err ->
                            unsupportedCount++
                            errors += err.message ?: "Not supported: $displayName"
                        }
                    )
                }
                InputKind.ZIP -> {
                    val extractedList = runCatching { extractGgmlModelsFromZip(uri) }
                    extractedList.fold(
                        onSuccess = { entries ->
                            if (entries.isEmpty()) {
                                unsupportedCount++
                                errors += "Not supported: $displayName (no Whisper GGML model inside ZIP)"
                            } else {
                                var validInside = 0
                                for ((info, file) in entries) {
                                    if (tryAddModel(info, file)) validInside++
                                }
                                if (validInside == 0) {
                                    unsupportedCount++
                                    errors += "Not supported: $displayName"
                                }
                            }
                        },
                        onFailure = { err ->
                            unsupportedCount++
                            errors += err.message ?: "Not supported: $displayName"
                        }
                    )
                }
                InputKind.UNSUPPORTED -> {
                    unsupportedCount++
                    errors += "Not supported: $displayName"
                }
            }
        }

        if (newlyImported.isNotEmpty() || skippedDuplicates > 0) {
            writeRegistry(WhisperRegistry(selectedModelId = lastSelectedId, models = workingModels))
        }

        WhisperBatchImportResult(
            imported = newlyImported,
            skippedDuplicates = skippedDuplicates,
            unsupportedCount = unsupportedCount,
            errorMessages = errors
        )
    }

    suspend fun replaceModel(targetModelId: String, uri: Uri): Result<WhisperModelInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val reg = readRegistry()
            val old = reg.models.firstOrNull { it.id == targetModelId }
            val fileName = queryDisplayName(uri)?.takeIf { it.isNotBlank() } ?: "whisper-model.bin"

            val candidate: Pair<WhisperModelInfo, File> = when (peekInputKind(uri)) {
                InputKind.GGML -> {
                    val newId = UUID.randomUUID().toString()
                    val targetFile = File(modelsDir, "$newId.bin")
                    val shaPrefix = copyUriToFileAndHash(uri, targetFile)
                    val info = inspectGgmlModel(newId, fileName, targetFile, shaPrefix)
                    if (!info.headerValid) {
                        runCatching { targetFile.delete() }
                        error("Not supported — invalid Whisper GGML model format.")
                    }
                    info to targetFile
                }
                InputKind.ZIP -> {
                    val extracted = extractGgmlModelsFromZip(uri)
                    val first = extracted.firstOrNull()
                        ?: error("Not supported — no Whisper GGML model found inside ZIP.")
                    // Clean up any extra extracted files if user chose Replace (1-to-1)
                    extracted.drop(1).forEach { (_, extraFile) -> runCatching { extraFile.delete() } }
                    first
                }
                InputKind.UNSUPPORTED -> {
                    error("Not supported — invalid Whisper GGML model or ZIP file.")
                }
            }

            val (info, _) = candidate
            old?.let {
                WhisperRuntimeCache.releaseIfMatches(it.localPath)
                runCatching { File(it.localPath).delete() }
            }
            val updated = reg.models.filterNot { it.id == targetModelId } + info
            writeRegistry(WhisperRegistry(selectedModelId = info.id, models = updated))
            info
        }
    }

    suspend fun selectModel(modelId: String): WhisperModelSnapshot = withContext(Dispatchers.IO) {
        val reg = readRegistry()
        if (reg.models.any { it.id == modelId }) {
            if (reg.selectedModelId != modelId) {
                WhisperRuntimeCache.releaseAll()
            }
            writeRegistry(reg.copy(selectedModelId = modelId))
        }
        loadSnapshot()
    }

    suspend fun removeModel(modelId: String): WhisperModelSnapshot = withContext(Dispatchers.IO) {
        val reg = readRegistry()
        reg.models.firstOrNull { it.id == modelId }?.let { old ->
            WhisperRuntimeCache.releaseIfMatches(old.localPath)
            runCatching { File(old.localPath).delete() }
        }
        val remaining = reg.models.filterNot { it.id == modelId }
        val nextSelected = reg.selectedModelId?.takeIf { id -> remaining.any { it.id == id } }
            ?: remaining.firstOrNull()?.id
        writeRegistry(WhisperRegistry(selectedModelId = nextSelected, models = remaining))
        loadSnapshot()
    }

    private fun inspectGgmlModel(
        modelId: String,
        fileName: String,
        file: File,
        shaPrefix: String
    ): WhisperModelInfo {
        var headerValid = false
        var nVocab = 0
        var nAudioLayer = 0
        var ftype = -1

        runCatching {
            FileInputStream(file).use { fis ->
                val header = ByteArray(48)
                val read = fis.read(header)
                if (read >= 48) {
                    val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                    val magic = bb.int
                    if (magic == GGML_MAGIC_LE) {
                        headerValid = true
                        nVocab = bb.int          // 4
                        bb.int                   // n_audio_ctx (8)
                        bb.int                   // n_audio_state (12)
                        bb.int                   // n_audio_head (16)
                        nAudioLayer = bb.int     // 20
                        bb.int                   // n_text_ctx (24)
                        bb.int                   // n_text_state (28)
                        bb.int                   // n_text_head (32)
                        bb.int                   // n_text_layer (36)
                        bb.int                   // n_mels (40)
                        ftype = bb.int           // 44
                    }
                }
            }
        }

        val lowerName = fileName.lowercase(Locale.US)
        // Determine English-only vs Multilingual strictly from GGML header vocab size
        // (51864 = English-only, 51865+ = Multilingual such as ggml-small-q8_0.bin) — never require a filename.
        val isEnglishOnly = if (nVocab > 0) nVocab == 51864 else false
        val tier = when {
            nAudioLayer >= 32 -> "Large"
            nAudioLayer >= 24 -> "Medium"
            nAudioLayer >= 12 -> "Small"
            nAudioLayer >= 6 -> "Base"
            nAudioLayer >= 4 -> "Tiny"
            lowerName.contains("large") -> "Large"
            lowerName.contains("medium") -> "Medium"
            lowerName.contains("small") -> "Small"
            lowerName.contains("base") -> "Base"
            lowerName.contains("tiny") -> "Tiny"
            else -> "GGML"
        }
        val quantLabel = mapQuantizationLabel(ftype, lowerName)
        val displayName = buildString {
            append("Whisper ")
            append(tier)
            append(if (isEnglishOnly) " (English)" else " (Multilingual)")
            if (quantLabel.isNotBlank()) append(" • ").append(quantLabel)
        }

        return WhisperModelInfo(
            id = modelId,
            displayName = displayName,
            fileName = fileName,
            localPath = file.absolutePath,
            sizeBytes = file.length(),
            quantization = quantLabel.ifBlank { "GGML" },
            modelTier = tier,
            englishOnly = isEnglishOnly,
            headerValid = headerValid,
            importedAtMs = System.currentTimeMillis(),
            sha256Prefix = shaPrefix,
            notes = "On-device whisper.cpp GGML • Offline recognition"
        )
    }

    private fun mapQuantizationLabel(ftype: Int, lowerName: String): String {
        return when (ftype) {
            0 -> "F32"
            1 -> "F16"
            2 -> "Q4_0"
            3 -> "Q4_1"
            7 -> "Q5_0"
            8 -> "Q5_1"
            9 -> "Q8_0"
            else -> when {
                lowerName.contains("q8_0") -> "Q8_0"
                lowerName.contains("q5_1") -> "Q5_1"
                lowerName.contains("q5_0") -> "Q5_0"
                lowerName.contains("q4_1") -> "Q4_1"
                lowerName.contains("q4_0") -> "Q4_0"
                lowerName.contains("f16") -> "F16"
                else -> "Q8_0"
            }
        }
    }

    private enum class InputKind {
        GGML,
        ZIP,
        UNSUPPORTED
    }

    private fun isGgmlMagic(bytes: ByteArray, length: Int = bytes.size): Boolean {
        if (length < 4) return false
        return ByteBuffer.wrap(bytes, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int == GGML_MAGIC_LE
    }

    private fun isZipMagic(bytes: ByteArray, length: Int = bytes.size): Boolean {
        if (length < 4) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF
        return b0 == 0x50 && b1 == 0x4B && (
            (b2 == 0x03 && b3 == 0x04) ||
                (b2 == 0x05 && b3 == 0x06) ||
                (b2 == 0x07 && b3 == 0x08)
            )
    }

    private fun peekInputKind(uri: Uri): InputKind {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { inp ->
                val header = ByteArray(4)
                val read = readFullyUpTo(inp, header, 4)
                when {
                    isGgmlMagic(header, read) -> InputKind.GGML
                    isZipMagic(header, read) -> InputKind.ZIP
                    else -> InputKind.UNSUPPORTED
                }
            } ?: InputKind.UNSUPPORTED
        }.getOrDefault(InputKind.UNSUPPORTED)
    }

    private fun readFullyUpTo(input: java.io.InputStream, buffer: ByteArray, target: Int): Int {
        var total = 0
        while (total < target) {
            val n = input.read(buffer, total, target - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun extractGgmlModelsFromZip(uri: Uri): List<Pair<WhisperModelInfo, File>> {
        val extracted = mutableListOf<Pair<WhisperModelInfo, File>>()
        val maxEntries = 100
        val maxSingleModelBytes = 4L * 1024L * 1024L * 1024L // 4 GB safety cap
        val input = context.contentResolver.openInputStream(uri)
            ?: error("Cannot open selected ZIP file.")

        try {
            ZipInputStream(BufferedInputStream(input, 64 * 1024)).use { zis ->
                var entryCount = 0
                val header = ByteArray(4)
                val buf = ByteArray(64 * 1024)
                while (entryCount < maxEntries) {
                    val entry = zis.nextEntry ?: break
                    entryCount++
                    if (entry.isDirectory) {
                        zis.closeEntry()
                        continue
                    }
                    val safeName = entry.name
                        .substringAfterLast('/')
                        .substringAfterLast('\\')
                        .trim()
                        .ifBlank { "whisper-model.bin" }
                    val read = readFullyUpTo(zis, header, 4)
                    if (!isGgmlMagic(header, read)) {
                        zis.closeEntry()
                        continue
                    }

                    val modelId = UUID.randomUUID().toString()
                    val targetFile = File(modelsDir, "$modelId.bin")
                    val digest = MessageDigest.getInstance("SHA-256")
                    var totalBytes = 0L
                    try {
                        FileOutputStream(targetFile).use { fos ->
                            fos.write(header, 0, read)
                            digest.update(header, 0, read)
                            totalBytes += read
                            while (true) {
                                val n = zis.read(buf)
                                if (n <= 0) break
                                totalBytes += n
                                if (totalBytes > maxSingleModelBytes) {
                                    error("ZIP entry exceeds maximum allowed model size.")
                                }
                                fos.write(buf, 0, n)
                                digest.update(buf, 0, n)
                            }
                            fos.flush()
                        }
                        val shaPrefix = digest.digest().joinToString("") { "%02x".format(it) }.take(12)
                        val info = inspectGgmlModel(modelId, safeName, targetFile, shaPrefix)
                        if (info.headerValid) {
                            extracted += info to targetFile
                        } else {
                            runCatching { targetFile.delete() }
                        }
                    } catch (t: Throwable) {
                        runCatching { targetFile.delete() }
                        throw t
                    } finally {
                        runCatching { zis.closeEntry() }
                    }
                }
            }
        } catch (t: Throwable) {
            // Keep already-extracted valid files? Clean up on corrupt ZIP stream so state stays consistent.
            extracted.forEach { (_, f) -> runCatching { f.delete() } }
            throw t
        }
        return extracted
    }

    private fun copyUriToFileAndHash(uri: Uri, target: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: error("Cannot open selected model file.")
            BufferedInputStream(input, 64 * 1024).use { bis ->
                FileOutputStream(target).use { fos ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = bis.read(buf)
                        if (n <= 0) break
                        fos.write(buf, 0, n)
                        digest.update(buf, 0, n)
                    }
                    fos.flush()
                }
            }
        } catch (t: Throwable) {
            runCatching { target.delete() }
            throw t
        }
        return digest.digest().joinToString("") { "%02x".format(it) }.take(12)
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && !c.isNull(idx)) c.getString(idx) else null
                } else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun readRegistry(): WhisperRegistry {
        val f = registryFile
        if (!f.exists() || f.length() == 0L) return WhisperRegistry()
        return runCatching { json.decodeFromString<WhisperRegistry>(f.readText()) }
            .getOrDefault(WhisperRegistry())
    }

    private fun writeRegistry(registry: WhisperRegistry) {
        val tmp = File(modelsDir, "${registryFile.name}.tmp")
        tmp.writeText(json.encodeToString(registry))
        if (registryFile.exists()) registryFile.delete()
        tmp.renameTo(registryFile)
    }

    companion object {
        // whisper.cpp GGML magic integer 0x67676d6c ('l','m','g','g' little-endian bytes)
        private const val GGML_MAGIC_LE = 0x67676d6c

        fun formatFileSize(bytes: Long): String {
            return when {
                bytes >= 1_000_000_000L -> String.format(Locale.US, "%.2f GB", bytes / 1_000_000_000.0)
                bytes >= 1_000_000L -> String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
                bytes >= 1_000L -> String.format(Locale.US, "%.0f KB", bytes / 1_000.0)
                else -> "$bytes B"
            }
        }
    }
}
