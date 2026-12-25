package com.example.framescope.caption

import kotlinx.serialization.Serializable
import java.util.UUID

enum class CaptionAnimationStyle(val label: String, val description: String) {
    NORMAL("Normal", "Crisp instant display synced to timestamps"),
    POP("Pop", "Elastic scale pop on every word"),
    STACKED("Stacked", "Words rise and lock cleanly into place"),
    LETTER_BY_LETTER("Letter By Letter", "Progressive character reveal per word"),
    EXPANDING("Expanding", "Tracking and scale expand on onset"),
    WORD_FADE("Word Fade", "Smooth opacity fade synced per word")
}

enum class CaptionWordView(val label: String, val maxWordsPerWindow: Int) {
    ONE("1 Word", 1),
    TWO("2 Words", 2),
    THREE("3 Words", 3),
    FOUR("4 Words", 4),
    FULL("Full Word", Int.MAX_VALUE)
}

enum class CaptionVisibleRows(val label: String, val rowCount: Int) {
    ONE("1 Row", 1),
    THREE("3 Rows", 3)
}

enum class CaptionTextOutputMode(val label: String, val shortLabel: String, val description: String) {
    ENGLISH_ALPHABET(
        "English Alphabet (A–Z)",
        "A–Z Default",
        "Latin A–Z script without translating meaning"
    ),
    LANGUAGE_AWARE_ROMANIZATION(
        "Language-aware Romanization",
        "Romanize",
        "Phonetic Cyrillic/script transliteration to Latin"
    ),
    PRESERVE_ORIGINAL(
        "Preserve Original Spoken Words",
        "Original",
        "Keep exact recognized script and spoken words"
    ),
    PRESERVE_LATIN(
        "Preserve Existing Latin-Script Text",
        "Keep Latin",
        "Leave existing Latin words untouched"
    )
}

enum class TinyAsrDependencyType(
    val displayName: String,
    val expectedHint: String,
    val supportedExtensions: List<String>
) {
    SILERO_VAD("Silero VAD", "silero_vad.onnx / .onnx.gz", listOf("onnx", "gz")),
    TINY_LID("TinyLID", "tinylid.bin / .bin.gz", listOf("bin", "gz")),
    TINY_PAR("TinyPar", "tinypar.tpar / .tpar.gz", listOf("tpar", "gz"))
}

@Serializable
data class CaptionWord(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val startMs: Long,
    val endMs: Long
) {
    val safeDurationMs: Long get() = (endMs - startMs).coerceAtLeast(1L)
}

@Serializable
data class CaptionSegment(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val words: List<CaptionWord> = emptyList(),
    val isVisible: Boolean = true,
    val detectedLanguage: String = "en"
) {
    val safeDurationMs: Long get() = (endMs - startMs).coerceAtLeast(1L)

    fun effectiveWords(): List<CaptionWord> {
        if (words.isNotEmpty()) return words
        return CaptionWordTimingBuilder.distributeWords(text, startMs, endMs)
    }
}

@Serializable
data class CaptionTransform(
    val offsetX: Float = 0f,
    val offsetY: Float = 0.24f,
    val scale: Float = 1f
)

@Serializable
data class CaptionConfig(
    val animationStyle: CaptionAnimationStyle = CaptionAnimationStyle.STACKED,
    val wordView: CaptionWordView = CaptionWordView.ONE,
    val visibleRows: CaptionVisibleRows = CaptionVisibleRows.ONE,
    val textOutputMode: CaptionTextOutputMode = CaptionTextOutputMode.ENGLISH_ALPHABET,
    val wordHighlighting: Boolean = true,
    val globalVisible: Boolean = true,
    val transform: CaptionTransform = CaptionTransform(),
    val textColorArgb: Long = 0xFFFFFFFFL,
    val highlightColorArgb: Long = 0xFFFFE042L,
    val showBackgroundPill: Boolean = true,
    val fontSizeSp: Float = 30f
)

@Serializable
data class TinyAsrModelInfo(
    val id: String,
    val displayName: String,
    val fileName: String,
    val localPath: String,
    val sizeBytes: Long,
    val isGzipped: Boolean,
    val tzfVersion: String,
    val supportedLanguages: List<String>,
    val headerValid: Boolean,
    val importedAtMs: Long,
    val sha256Prefix: String,
    val notes: String = ""
)

@Serializable
data class TinyAsrDependencyInfo(
    val type: TinyAsrDependencyType,
    val fileName: String,
    val localPath: String,
    val sizeBytes: Long,
    val isGzipped: Boolean,
    val importedAtMs: Long
)

@Serializable
data class CaptionProjectData(
    val projectId: String,
    val segments: List<CaptionSegment> = emptyList(),
    val config: CaptionConfig = CaptionConfig(),
    val detectedLanguage: String = "en",
    val selectedModelId: String? = null,
    val updatedAtMs: Long = 0L
)

object CaptionWordTimingBuilder {
    fun distributeWords(text: String, startMs: Long, endMs: Long): List<CaptionWord> {
        val cleaned = CaptionTextTransformer.stripSpeechSymbols(text, keepCombiningMarks = true)
        val tokens = cleaned.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return emptyList()
        val safeStart = startMs.coerceAtLeast(0L)
        val safeEnd = endMs.coerceAtLeast(safeStart + tokens.size * 120L)
        val totalMs = (safeEnd - safeStart).coerceAtLeast(tokens.size.toLong())
        val weights = tokens.map { token -> token.length.coerceAtLeast(2).toFloat() }
        val totalWeight = weights.sum().coerceAtLeast(1f)

        var cursor = safeStart
        return tokens.mapIndexed { idx, token ->
            val wordDuration = if (idx == tokens.lastIndex) {
                (safeEnd - cursor).coerceAtLeast(1L)
            } else {
                ((weights[idx] / totalWeight) * totalMs).toLong().coerceAtLeast(1L)
            }
            val wStart = cursor
            val wEnd = if (idx == tokens.lastIndex) safeEnd else (cursor + wordDuration).coerceAtMost(safeEnd)
            cursor = wEnd
            CaptionWord(
                text = token,
                startMs = wStart,
                endMs = wEnd.coerceAtLeast(wStart + 1L)
            )
        }
    }

    fun rebuildTextFromWords(words: List<CaptionWord>): String {
        val raw = words.joinToString(" ") { it.text.trim() }.trim()
        return CaptionTextTransformer.stripSpeechSymbols(raw, keepCombiningMarks = true)
    }
}

sealed interface CaptionAsrProgress {
    data class Running(val progress: Float, val status: String) : CaptionAsrProgress
    data class Completed(
        val segments: List<CaptionSegment>,
        val detectedLanguage: String,
        val engineName: String,
        val note: String? = null
    ) : CaptionAsrProgress
    data class Unavailable(
        val message: String,
        val speechIntervalsMs: List<Pair<Long, Long>> = emptyList()
    ) : CaptionAsrProgress
    data class Cancelled(val message: String = "Recognition cancelled.") : CaptionAsrProgress
    data class Failed(val message: String) : CaptionAsrProgress
}
