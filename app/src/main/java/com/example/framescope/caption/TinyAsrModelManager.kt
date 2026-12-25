package com.example.framescope.caption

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
import java.util.UUID
import java.util.zip.GZIPInputStream

/**
 * Optional native bridge hook for TinyASR C-API (libtinyasr.so).
 * Safely checks library availability without crashing when no native .so is bundled in the APK.
 */
object TinyAsrNativeBridge {
    val isNativeLibraryLoaded: Boolean by lazy {
        try {
            System.loadLibrary("tinyasr")
            true
        } catch (_: Throwable) {
            false
        }
    }
}

@Serializable
private data class TinyAsrRegistry(
    val selectedModelId: String? = null,
    val models: List<TinyAsrModelInfo> = emptyList(),
    val dependencies: List<TinyAsrDependencyInfo> = emptyList()
)

data class TinyAsrModelSnapshot(
    val selectedModel: TinyAsrModelInfo? = null,
    val models: List<TinyAsrModelInfo> = emptyList(),
    val dependencies: Map<TinyAsrDependencyType, TinyAsrDependencyInfo> = emptyMap(),
    val isNativeTinyAsrLinked: Boolean = TinyAsrNativeBridge.isNativeLibraryLoaded
)

/**
 * Manages user-imported TinyASR (.tzf / .tzf.gz) models and companion dependency files
 * strictly in app-private storage (never bundled in APK or source tree).
 */
class TinyAsrModelManager(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val baseDir: File
        get() = File(context.filesDir, "tinyasr_models").apply { if (!exists()) mkdirs() }

    private val depsDir: File
        get() = File(baseDir, "dependencies").apply { if (!exists()) mkdirs() }

    private val registryFile: File
        get() = File(baseDir, "registry.json")

    suspend fun loadSnapshot(): TinyAsrModelSnapshot = withContext(Dispatchers.IO) {
        val reg = readRegistry()
        val validModels = reg.models.filter { File(it.localPath).exists() && File(it.localPath).length() > 0L }
        val validDeps = reg.dependencies.filter { File(it.localPath).exists() && File(it.localPath).length() > 0L }
        val selectedId = reg.selectedModelId?.takeIf { id -> validModels.any { it.id == id } }
            ?: validModels.firstOrNull()?.id

        if (validModels.size != reg.models.size || validDeps.size != reg.dependencies.size || selectedId != reg.selectedModelId) {
            writeRegistry(TinyAsrRegistry(selectedId, validModels, validDeps))
        }

        TinyAsrModelSnapshot(
            selectedModel = validModels.firstOrNull { it.id == selectedId },
            models = validModels.sortedByDescending { it.importedAtMs },
            dependencies = validDeps.associateBy { it.type },
            isNativeTinyAsrLinked = TinyAsrNativeBridge.isNativeLibraryLoaded
        )
    }

    suspend fun importModel(uri: Uri): Result<TinyAsrModelInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val fileName = queryDisplayName(uri) ?: "tinyasr_model.tzf.gz"
            val lower = fileName.lowercase(Locale.US)
            require(
                lower.endsWith(".tzf.gz") || lower.endsWith(".tzf") || lower.endsWith(".gz") || lower.endsWith(".bin")
            ) {
                "Unsupported model file. Please import a TinyASR .tzf or .tzf.gz file."
            }

            val modelId = UUID.randomUUID().toString()
            val safeName = sanitizeFileName(fileName)
            val destFile = File(baseDir, "${modelId}_$safeName")

            copyUriToFile(uri, destFile)
            val inspected = inspectTzfModel(modelId, fileName, destFile)

            val current = readRegistry()
            val updatedModels = (current.models + inspected).sortedByDescending { it.importedAtMs }
            writeRegistry(
                current.copy(
                    selectedModelId = inspected.id,
                    models = updatedModels
                )
            )
            inspected
        }
    }

    suspend fun replaceModel(targetModelId: String, uri: Uri): Result<TinyAsrModelInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val current = readRegistry()
            val old = current.models.firstOrNull { it.id == targetModelId }
            val fileName = queryDisplayName(uri) ?: "tinyasr_model.tzf.gz"
            val lower = fileName.lowercase(Locale.US)
            require(
                lower.endsWith(".tzf.gz") || lower.endsWith(".tzf") || lower.endsWith(".gz") || lower.endsWith(".bin")
            ) {
                "Unsupported model file. Please select a TinyASR .tzf or .tzf.gz file."
            }

            val newId = old?.id ?: UUID.randomUUID().toString()
            val safeName = sanitizeFileName(fileName)
            val destFile = File(baseDir, "${newId}_${System.currentTimeMillis()}_$safeName")
            copyUriToFile(uri, destFile)

            val inspected = inspectTzfModel(newId, fileName, destFile)
            if (old != null && old.localPath != destFile.absolutePath) {
                runCatching { File(old.localPath).delete() }
            }

            val updatedModels = (current.models.filterNot { it.id == newId } + inspected)
                .sortedByDescending { it.importedAtMs }
            writeRegistry(
                current.copy(
                    selectedModelId = inspected.id,
                    models = updatedModels
                )
            )
            inspected
        }
    }

    suspend fun selectModel(modelId: String): TinyAsrModelSnapshot = withContext(Dispatchers.IO) {
        val current = readRegistry()
        if (current.models.any { it.id == modelId }) {
            writeRegistry(current.copy(selectedModelId = modelId))
        }
        loadSnapshot()
    }

    suspend fun removeModel(modelId: String): TinyAsrModelSnapshot = withContext(Dispatchers.IO) {
        val current = readRegistry()
        val target = current.models.firstOrNull { it.id == modelId }
        if (target != null) {
            runCatching { File(target.localPath).delete() }
        }
        val remaining = current.models.filterNot { it.id == modelId }
        val nextSelected = if (current.selectedModelId == modelId) {
            remaining.firstOrNull()?.id
        } else {
            current.selectedModelId
        }
        writeRegistry(current.copy(selectedModelId = nextSelected, models = remaining))
        loadSnapshot()
    }

    suspend fun importDependency(type: TinyAsrDependencyType, uri: Uri): Result<TinyAsrDependencyInfo> =
        withContext(Dispatchers.IO) {
            runCatching {
                val fileName = queryDisplayName(uri) ?: type.expectedHint.substringBefore(" ")
                val safeName = sanitizeFileName(fileName)
                val destFile = File(depsDir, "${type.name.lowercase(Locale.US)}_$safeName")

                val current = readRegistry()
                current.dependencies.firstOrNull { it.type == type }?.let { old ->
                    if (old.localPath != destFile.absolutePath) {
                        runCatching { File(old.localPath).delete() }
                    }
                }

                copyUriToFile(uri, destFile)
                val info = TinyAsrDependencyInfo(
                    type = type,
                    fileName = fileName,
                    localPath = destFile.absolutePath,
                    sizeBytes = destFile.length(),
                    isGzipped = hasGzipMagic(destFile),
                    importedAtMs = System.currentTimeMillis()
                )
                val nextDeps = current.dependencies.filterNot { it.type == type } + info
                writeRegistry(current.copy(dependencies = nextDeps))
                info
            }
        }

    suspend fun removeDependency(type: TinyAsrDependencyType): TinyAsrModelSnapshot =
        withContext(Dispatchers.IO) {
            val current = readRegistry()
            current.dependencies.firstOrNull { it.type == type }?.let { old ->
                runCatching { File(old.localPath).delete() }
            }
            val nextDeps = current.dependencies.filterNot { it.type == type }
            writeRegistry(current.copy(dependencies = nextDeps))
            loadSnapshot()
        }

    private fun inspectTzfModel(modelId: String, fileName: String, file: File): TinyAsrModelInfo {
        val isGzipped = hasGzipMagic(file)
        val shaPrefix = computeSha256Prefix(file)
        val headerBytes = readUncompressedHeader(file, isGzipped, maxBytes = 64 * 1024)
        val headerAscii = String(headerBytes.copyOfRange(0, minOf(headerBytes.size, 64)), Charsets.ISO_8859_1)

        val tzfMatch = Regex("TZF([1-9])").find(headerAscii)
        val tzfVersion = when {
            tzfMatch != null -> "TZF${tzfMatch.groupValues[1]}"
            headerAscii.contains("TZF") -> "TZF"
            isGzipped -> "GZIP / TZF"
            else -> "Custom Binary"
        }
        val headerValid = tzfMatch != null || headerAscii.contains("TZF") || fileName.lowercase(Locale.US).contains(".tzf")

        val languages = detectLanguagesFromModel(fileName, headerBytes)
        val displayBase = fileName
            .removeSuffix(".gz")
            .removeSuffix(".tzf")
            .ifBlank { "TinyASR Model" }

        val notes = buildString {
            append(if (isGzipped) "Compressed INT4 pack (.tzf.gz)" else "Uncompressed pack (.tzf)")
            if (!TinyAsrNativeBridge.isNativeLibraryLoaded) {
                append(" • Runtime uses Android On-Device SpeechRecognizer (default English)")
            } else {
                append(" • Native libtinyasr ready")
            }
        }

        return TinyAsrModelInfo(
            id = modelId,
            displayName = "TinyASR • $displayBase",
            fileName = fileName,
            localPath = file.absolutePath,
            sizeBytes = file.length(),
            isGzipped = isGzipped,
            tzfVersion = tzfVersion,
            supportedLanguages = languages,
            headerValid = headerValid,
            importedAtMs = System.currentTimeMillis(),
            sha256Prefix = shaPrefix,
            notes = notes
        )
    }

    private fun detectLanguagesFromModel(fileName: String, headerBytes: ByteArray): List<String> {
        val found = linkedSetOf<String>()
        val knownCodes = mapOf(
            "en" to "English",
            "ru" to "Russian",
            "uk" to "Ukrainian",
            "de" to "German",
            "fr" to "French",
            "es" to "Spanish",
            "it" to "Italian",
            "pt" to "Portuguese",
            "pl" to "Polish",
            "tr" to "Turkish",
            "ar" to "Arabic",
            "hi" to "Hindi",
            "bn" to "Bengali",
            "zh" to "Chinese",
            "ja" to "Japanese",
            "ko" to "Korean",
            "vi" to "Vietnamese",
            "id" to "Indonesian",
            "nl" to "Dutch"
        )

        val base = fileName.lowercase(Locale.US)
            .removeSuffix(".gz")
            .removeSuffix(".tzf")
            .removeSuffix(".bin")
        val tokens = base.split('-', '_', '.', ' ').filter { it.length == 2 }
        for (token in tokens) {
            if (token in knownCodes) found += token
        }

        // Also inspect initial ASCII metadata block of TZF header (TZF3+ embeds language codes).
        val headerSnippet = String(headerBytes.copyOfRange(0, minOf(headerBytes.size, 4096)), Charsets.ISO_8859_1)
        val langTagRegex = Regex("""\b(en|ru|uk|de|fr|es|it|pt|pl|tr|ar|hi|bn|zh|ja|ko|vi|id|nl)\b""")
        if (found.isEmpty()) {
            langTagRegex.findAll(headerSnippet).take(8).forEach { m ->
                found += m.groupValues[1]
            }
        }

        if (found.isEmpty()) {
            found += "en"
        }
        return found.toList()
    }

    private fun hasGzipMagic(file: File): Boolean {
        return runCatching {
            FileInputStream(file).use { input ->
                val b0 = input.read()
                val b1 = input.read()
                b0 == 0x1F && b1 == 0x8B
            }
        }.getOrDefault(false)
    }

    private fun readUncompressedHeader(file: File, isGzipped: Boolean, maxBytes: Int): ByteArray {
        return runCatching {
            FileInputStream(file).use { fis ->
                val stream = if (isGzipped) {
                    GZIPInputStream(BufferedInputStream(fis))
                } else {
                    BufferedInputStream(fis)
                }
                stream.use { s ->
                    val buffer = ByteArray(maxBytes)
                    var offset = 0
                    while (offset < maxBytes) {
                        val read = s.read(buffer, offset, maxBytes - offset)
                        if (read <= 0) break
                        offset += read
                    }
                    buffer.copyOf(offset)
                }
            }
        }.getOrDefault(ByteArray(0))
    }

    private fun computeSha256Prefix(file: File): String {
        return runCatching {
            val md = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buf = ByteArray(64 * 1024)
                var total = 0L
                val maxSampleBytes = 4L * 1024L * 1024L
                while (total < maxSampleBytes) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    md.update(buf, 0, read)
                    total += read
                }
            }
            md.digest().take(6).joinToString("") { "%02x".format(it) }
        }.getOrDefault("unknown")
    }

    private fun copyUriToFile(uri: Uri, target: File) {
        val ok = context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(target).use { output ->
                input.copyTo(output, bufferSize = 256 * 1024)
            }
            true
        } ?: false
        check(ok && target.exists() && target.length() > 0L) {
            "Could not read the selected file."
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        if (uri.scheme == "file") return uri.lastPathSegment
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull()
    }

    private fun sanitizeFileName(raw: String): String {
        return raw.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
    }

    private fun readRegistry(): TinyAsrRegistry {
        val f = registryFile
        if (!f.exists() || f.length() == 0L) return TinyAsrRegistry()
        return runCatching {
            json.decodeFromString<TinyAsrRegistry>(f.readText())
        }.getOrDefault(TinyAsrRegistry())
    }

    private fun writeRegistry(registry: TinyAsrRegistry) {
        runCatching {
            val tmp = File(baseDir, "registry.json.tmp")
            tmp.writeText(json.encodeToString(registry))
            if (registryFile.exists()) registryFile.delete()
            tmp.renameTo(registryFile)
        }
    }

    companion object {
        fun formatLanguageDisplay(code: String): String {
            return when (code.lowercase(Locale.US)) {
                "en" -> "English (en)"
                "ru" -> "Russian (ru)"
                "uk" -> "Ukrainian (uk)"
                "de" -> "German (de)"
                "fr" -> "French (fr)"
                "es" -> "Spanish (es)"
                "it" -> "Italian (it)"
                "pt" -> "Portuguese (pt)"
                "pl" -> "Polish (pl)"
                "tr" -> "Turkish (tr)"
                "ar" -> "Arabic (ar)"
                "hi" -> "Hindi (hi)"
                "bn" -> "Bengali (bn)"
                "zh" -> "Chinese (zh)"
                "ja" -> "Japanese (ja)"
                "ko" -> "Korean (ko)"
                "vi" -> "Vietnamese (vi)"
                "id" -> "Indonesian (id)"
                "nl" -> "Dutch (nl)"
                else -> code.uppercase(Locale.US)
            }
        }

        fun formatFileSize(bytes: Long): String {
            if (bytes <= 0L) return "0 B"
            val mb = bytes / (1024.0 * 1024.0)
            return if (mb >= 1.0) {
                String.format(Locale.US, "%.1f MB", mb)
            } else {
                String.format(Locale.US, "%.0f KB", bytes / 1024.0)
            }
        }
    }
}
