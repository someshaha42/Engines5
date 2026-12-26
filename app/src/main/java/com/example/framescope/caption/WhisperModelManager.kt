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
        runCatching {
            val fileName = queryDisplayName(uri)?.takeIf { it.isNotBlank() } ?: "whisper-model.bin"
            if (!peekGgmlMagic(uri)) {
                error("Not supported — invalid Whisper GGML model format.")
            }

            val modelId = UUID.randomUUID().toString()
            val targetFile = File(modelsDir, "$modelId.bin")
            val shaPrefix = copyUriToFileAndHash(uri, targetFile)

            val info = inspectGgmlModel(modelId, fileName, targetFile, shaPrefix)
            if (!info.headerValid) {
                runCatching { targetFile.delete() }
                error("Not supported — invalid Whisper GGML model format.")
            }

            val reg = readRegistry()
            val updated = reg.models + info
            writeRegistry(WhisperRegistry(selectedModelId = info.id, models = updated))
            info
        }
    }

    suspend fun replaceModel(targetModelId: String, uri: Uri): Result<WhisperModelInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val reg = readRegistry()
            val old = reg.models.firstOrNull { it.id == targetModelId }
            val fileName = queryDisplayName(uri)?.takeIf { it.isNotBlank() } ?: "whisper-model.bin"
            if (!peekGgmlMagic(uri)) {
                error("Not supported — invalid Whisper GGML model format.")
            }

            val newId = UUID.randomUUID().toString()
            val targetFile = File(modelsDir, "$newId.bin")
            val shaPrefix = copyUriToFileAndHash(uri, targetFile)

            val info = inspectGgmlModel(newId, fileName, targetFile, shaPrefix)
            if (!info.headerValid) {
                runCatching { targetFile.delete() }
                error("Not supported — invalid Whisper GGML model format.")
            }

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
        val isEnglishOnly = nVocab == 51864 || lowerName.contains(".en")
        val tier = when {
            nAudioLayer >= 32 || lowerName.contains("large") -> "Large"
            nAudioLayer >= 24 || lowerName.contains("medium") -> "Medium"
            nAudioLayer >= 12 || lowerName.contains("small") -> "Small"
            nAudioLayer >= 6 || lowerName.contains("base") -> "Base"
            nAudioLayer >= 4 || lowerName.contains("tiny") -> "Tiny"
            else -> "GGML"
        }
        val quantLabel = mapQuantizationLabel(ftype, lowerName)
        val displayName = buildString {
            append("Whisper ")
            append(tier)
            if (isEnglishOnly) append(" (English)")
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

    private fun peekGgmlMagic(uri: Uri): Boolean {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { inp ->
                val header = ByteArray(4)
                val read = inp.read(header)
                read == 4 && ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).int == GGML_MAGIC_LE
            } ?: false
        }.getOrDefault(false)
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
