package com.example.framescope.caption

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class CaptionFontInfo(
    val id: String,
    val displayName: String,
    val fileName: String,
    val localPath: String,
    val sizeBytes: Long,
    val sha256Prefix: String,
    val isEmojiFont: Boolean,
    val importedAtMs: Long
)

@Serializable
private data class CaptionFontRegistry(
    val selectedId: String? = null,
    val items: List<CaptionFontInfo> = emptyList()
)

data class CaptionFontSnapshot(
    val selectedFontId: String? = null,
    val fonts: List<CaptionFontInfo> = emptyList(),
    val selectedEmojiFontId: String? = null,
    val emojiFonts: List<CaptionFontInfo> = emptyList()
) {
    val selectedFont: CaptionFontInfo?
        get() = selectedFontId?.let { id -> fonts.firstOrNull { it.id == id } }

    val selectedEmojiFont: CaptionFontInfo?
        get() = selectedEmojiFontId?.let { id -> emojiFonts.firstOrNull { it.id == id } }
}

/**
 * Manages separate user-imported text fonts and emoji fonts (.ttf / .otf / .ttc).
 * Strictly validates files by SFNT binary magic bytes (never by filename or extension).
 * Caches loaded [Typeface] objects safely in memory for fast preview & export rendering.
 */
class CaptionFontManager(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val fontsDir: File
        get() = File(context.filesDir, "caption_fonts").apply { if (!exists()) mkdirs() }

    private val textRegistryFile: File
        get() = File(fontsDir, "fonts_registry.json")

    private val emojiRegistryFile: File
        get() = File(fontsDir, "emoji_registry.json")

    suspend fun loadSnapshot(): CaptionFontSnapshot = withContext(Dispatchers.IO) {
        val textReg = readCleanRegistry(isEmoji = false)
        val emojiReg = readCleanRegistry(isEmoji = true)
        CaptionFontSnapshot(
            selectedFontId = textReg.selectedId,
            fonts = textReg.items,
            selectedEmojiFontId = emojiReg.selectedId,
            emojiFonts = emojiReg.items
        )
    }

    suspend fun importFont(uri: Uri, isEmoji: Boolean): Result<CaptionFontInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val rawName = queryDisplayName(uri)?.takeIf { it.isNotBlank() }
                ?: if (isEmoji) "emoji-font.ttf" else "font.ttf"
            if (!peekSfntMagic(uri)) {
                error("Not supported — invalid font file (.ttf / .otf).")
            }

            val id = UUID.randomUUID().toString()
            val ext = rawName.substringAfterLast('.', "").lowercase().takeIf {
                it == "ttf" || it == "otf" || it == "ttc"
            } ?: "ttf"
            val targetFile = File(fontsDir, "${if (isEmoji) "emoji" else "text"}_$id.$ext")
            val shaPrefix = copyUriToFileAndHash(uri, targetFile)

            // Verify Android can actually parse the Typeface from disk
            val loaded = runCatching { Typeface.createFromFile(targetFile) }.getOrNull()
            if (loaded == null) {
                runCatching { targetFile.delete() }
                error("Not supported — unable to load font file.")
            }

            val reg = readCleanRegistry(isEmoji)
            val existing = reg.items.firstOrNull {
                it.sha256Prefix == shaPrefix && it.sizeBytes == targetFile.length()
            }
            if (existing != null) {
                runCatching { targetFile.delete() }
                writeRegistry(isEmoji, reg.copy(selectedId = existing.id))
                return@runCatching existing
            }

            val label = rawName
                .substringBeforeLast('.')
                .replace('_', ' ')
                .replace('-', ' ')
                .trim()
                .ifBlank { rawName }

            val info = CaptionFontInfo(
                id = id,
                displayName = label,
                fileName = rawName,
                localPath = targetFile.absolutePath,
                sizeBytes = targetFile.length(),
                sha256Prefix = shaPrefix,
                isEmojiFont = isEmoji,
                importedAtMs = System.currentTimeMillis()
            )
            typefaceCache[info.localPath] = loaded
            writeRegistry(
                isEmoji,
                CaptionFontRegistry(selectedId = info.id, items = reg.items + info)
            )
            info
        }
    }

    suspend fun selectFont(fontId: String?, isEmoji: Boolean): CaptionFontSnapshot = withContext(Dispatchers.IO) {
        val reg = readCleanRegistry(isEmoji)
        val validId = fontId?.takeIf { id -> reg.items.any { it.id == id } }
        writeRegistry(isEmoji, reg.copy(selectedId = validId))
        loadSnapshot()
    }

    suspend fun removeFont(fontId: String, isEmoji: Boolean): CaptionFontSnapshot = withContext(Dispatchers.IO) {
        val reg = readCleanRegistry(isEmoji)
        reg.items.firstOrNull { it.id == fontId }?.let { old ->
            typefaceCache.remove(old.localPath)
            runCatching { File(old.localPath).delete() }
        }
        val remaining = reg.items.filterNot { it.id == fontId }
        val nextSelected = if (reg.selectedId == fontId) null else reg.selectedId
        writeRegistry(isEmoji, CaptionFontRegistry(selectedId = nextSelected, items = remaining))
        loadSnapshot()
    }

    private fun readCleanRegistry(isEmoji: Boolean): CaptionFontRegistry {
        val file = if (isEmoji) emojiRegistryFile else textRegistryFile
        if (!file.exists() || file.length() == 0L) return CaptionFontRegistry()
        val raw = runCatching { json.decodeFromString<CaptionFontRegistry>(file.readText()) }
            .getOrDefault(CaptionFontRegistry())
        val valid = raw.items.filter { info ->
            val f = File(info.localPath)
            f.exists() && f.length() > 0L
        }
        val sel = raw.selectedId?.takeIf { id -> valid.any { it.id == id } }
        if (valid.size != raw.items.size || sel != raw.selectedId) {
            writeRegistry(isEmoji, CaptionFontRegistry(selectedId = sel, items = valid))
        }
        return CaptionFontRegistry(selectedId = sel, items = valid)
    }

    private fun writeRegistry(isEmoji: Boolean, registry: CaptionFontRegistry) {
        val file = if (isEmoji) emojiRegistryFile else textRegistryFile
        val tmp = File(fontsDir, "${file.name}.tmp")
        tmp.writeText(json.encodeToString(registry))
        if (file.exists()) file.delete()
        tmp.renameTo(file)
    }

    private fun peekSfntMagic(uri: Uri): Boolean {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { inp ->
                val h = ByteArray(4)
                var total = 0
                while (total < 4) {
                    val n = inp.read(h, total, 4 - total)
                    if (n <= 0) break
                    total += n
                }
                if (total < 4) return@use false
                val b0 = h[0].toInt() and 0xFF
                val b1 = h[1].toInt() and 0xFF
                val b2 = h[2].toInt() and 0xFF
                val b3 = h[3].toInt() and 0xFF
                // TrueType: 00 01 00 00
                val isTtf = b0 == 0x00 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00
                // Apple TrueType: 'true' (74 72 75 65) or 'typ1' (74 79 70 31)
                val isAppleTtf = b0 == 0x74 && b1 == 0x72 && b2 == 0x75 && b3 == 0x65
                // OpenType CFF: 'OTTO' (4F 54 54 4F)
                val isOtf = b0 == 0x4F && b1 == 0x54 && b2 == 0x54 && b3 == 0x4F
                // TrueType Collection: 'ttcf' (74 74 63 66)
                val isTtc = b0 == 0x74 && b1 == 0x74 && b2 == 0x63 && b3 == 0x66
                isTtf || isAppleTtf || isOtf || isTtc
            } ?: false
        }.getOrDefault(false)
    }

    private fun copyUriToFileAndHash(uri: Uri, target: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            val inp = context.contentResolver.openInputStream(uri)
                ?: error("Cannot open selected font file.")
            BufferedInputStream(inp, 32 * 1024).use { bis ->
                FileOutputStream(target).use { fos ->
                    val buf = ByteArray(32 * 1024)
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

    companion object {
        private val typefaceCache = ConcurrentHashMap<String, Typeface>()

        fun resolveTypeface(info: CaptionFontInfo?): Typeface? {
            if (info == null) return null
            typefaceCache[info.localPath]?.let { return it }
            val file = File(info.localPath)
            if (!file.exists() || file.length() == 0L) return null
            return runCatching { Typeface.createFromFile(file) }
                .getOrNull()
                ?.also { typefaceCache[info.localPath] = it }
        }

        fun resolveTypefaceById(context: Context, id: String?, isEmoji: Boolean): Typeface? {
            if (id.isNullOrBlank()) return null
            val dir = File(context.filesDir, "caption_fonts")
            val file = File(dir, if (isEmoji) "emoji_registry.json" else "fonts_registry.json")
            if (!file.exists()) return null
            val json = Json { ignoreUnknownKeys = true }
            val reg = runCatching { json.decodeFromString<CaptionFontRegistry>(file.readText()) }.getOrNull()
                ?: return null
            val info = reg.items.firstOrNull { it.id == id } ?: return null
            return resolveTypeface(info)
        }
    }
}
