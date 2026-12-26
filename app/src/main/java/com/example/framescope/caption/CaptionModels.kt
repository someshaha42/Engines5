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
    ONE("1", 1),
    TWO("2", 2),
    THREE("3", 3),
    FOUR("4", 4),
    FIVE("5", 5)
}

enum class CaptionVisibleRows(val label: String, val rowCount: Int) {
    ONE("1", 1),
    TWO("2", 2),
    THREE("3", 3),
    FOUR("4", 4),
    FIVE("5", 5)
}

data class CaptionLanguageOption(
    val code: String,
    val name: String
)

object CaptionLanguages {
    val DEFAULT = CaptionLanguageOption("en", "English")

    val ALL: List<CaptionLanguageOption> = listOf(
        DEFAULT,
        CaptionLanguageOption("bn", "Bengali"),
        CaptionLanguageOption("hi", "Hindi"),
        CaptionLanguageOption("es", "Spanish"),
        CaptionLanguageOption("fr", "French"),
        CaptionLanguageOption("de", "German"),
        CaptionLanguageOption("ar", "Arabic"),
        CaptionLanguageOption("pt", "Portuguese"),
        CaptionLanguageOption("ru", "Russian"),
        CaptionLanguageOption("uk", "Ukrainian"),
        CaptionLanguageOption("it", "Italian"),
        CaptionLanguageOption("ja", "Japanese"),
        CaptionLanguageOption("ko", "Korean"),
        CaptionLanguageOption("zh", "Chinese"),
        CaptionLanguageOption("tr", "Turkish"),
        CaptionLanguageOption("id", "Indonesian"),
        CaptionLanguageOption("vi", "Vietnamese"),
        CaptionLanguageOption("th", "Thai"),
        CaptionLanguageOption("nl", "Dutch"),
        CaptionLanguageOption("pl", "Polish"),
        CaptionLanguageOption("ur", "Urdu"),
        CaptionLanguageOption("ta", "Tamil"),
        CaptionLanguageOption("te", "Telugu"),
        CaptionLanguageOption("mr", "Marathi"),
        CaptionLanguageOption("gu", "Gujarati"),
        CaptionLanguageOption("pa", "Punjabi"),
        CaptionLanguageOption("fa", "Persian"),
        CaptionLanguageOption("ms", "Malay"),
        CaptionLanguageOption("tl", "Filipino"),
        CaptionLanguageOption("el", "Greek"),
        CaptionLanguageOption("he", "Hebrew"),
        CaptionLanguageOption("sv", "Swedish"),
        CaptionLanguageOption("no", "Norwegian"),
        CaptionLanguageOption("da", "Danish"),
        CaptionLanguageOption("fi", "Finnish"),
        CaptionLanguageOption("cs", "Czech"),
        CaptionLanguageOption("ro", "Romanian"),
        CaptionLanguageOption("hu", "Hungarian")
    )

    fun findByCode(code: String): CaptionLanguageOption {
        return ALL.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: DEFAULT
    }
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
        "Phonetic script transliteration to Latin"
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

/**
 * Caption display configuration.
 * - Text color is permanently pure white (#FFFFFF).
 * - No text background pill/box is ever rendered behind captions.
 */
@Serializable
data class CaptionConfig(
    val animationStyle: CaptionAnimationStyle = CaptionAnimationStyle.STACKED,
    val wordView: CaptionWordView = CaptionWordView.ONE,
    val visibleRows: CaptionVisibleRows = CaptionVisibleRows.ONE,
    val textOutputMode: CaptionTextOutputMode = CaptionTextOutputMode.ENGLISH_ALPHABET,
    val outputLanguageCode: String = "en",
    val outputLanguageName: String = "English",
    val wordHighlighting: Boolean = true,
    val globalVisible: Boolean = true,
    val transform: CaptionTransform = CaptionTransform(),
    val fontSizeSp: Float = 30f
)

@Serializable
data class WhisperModelInfo(
    val id: String,
    val displayName: String,
    val fileName: String,
    val localPath: String,
    val sizeBytes: Long,
    val quantization: String,
    val modelTier: String,
    val englishOnly: Boolean,
    val headerValid: Boolean,
    val importedAtMs: Long,
    val sha256Prefix: String,
    val notes: String = ""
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

data class CaptionWordRef(
    val segmentId: String,
    val word: CaptionWord,
    val displayText: String,
    val detectedLanguage: String
)

data class CaptionGroupedRow(
    val words: List<CaptionWordRef>
) {
    val lineText: String get() = words.joinToString(" ") { it.displayText }
    val startMs: Long get() = words.firstOrNull()?.word?.startMs ?: 0L
    val endMs: Long get() = words.lastOrNull()?.word?.endMs ?: 0L
}

data class CaptionGroupedPage(
    val pageIndex: Int,
    val rows: List<CaptionGroupedRow>
) {
    val startMs: Long get() = rows.firstOrNull()?.startMs ?: 0L
    val endMs: Long get() = rows.lastOrNull()?.endMs ?: 0L
    val allWords: List<CaptionWordRef> get() = rows.flatMap { it.words }
}

/**
 * Single source of truth for grouping captions into Word View (1..5 words per row)
 * and Visible Rows (1..5 rows per card/frame).
 * Used identically by:
 *   1) CaptionCanvasRenderer (live preview + green screen MP4 export)
 *   2) CaptionSegmentsEditorCard (Caption Segments list UI)
 */
object CaptionGroupingBuilder {
    fun buildPages(
        segments: List<CaptionSegment>,
        config: CaptionConfig,
        onlyVisibleSegments: Boolean = true
    ): List<CaptionGroupedPage> {
        val orderedSegments = segments
            .filter { !onlyVisibleSegments || it.isVisible }
            .sortedBy { it.startMs }

        val flatWords = mutableListOf<CaptionWordRef>()
        for (seg in orderedSegments) {
            val segWords = seg.effectiveWords().sortedBy { it.startMs }
            for (w in segWords) {
                val cleaned = CaptionTextTransformer.stripSpeechSymbols(
                    w.text,
                    keepCombiningMarks = true
                )
                if (cleaned.isNotBlank()) {
                    flatWords += CaptionWordRef(
                        segmentId = seg.id,
                        word = w,
                        displayText = cleaned,
                        detectedLanguage = seg.detectedLanguage
                    )
                }
            }
        }
        if (flatWords.isEmpty()) return emptyList()

        // Sort globally chronologically to mirror exact spoken order across all segments
        flatWords.sortBy { it.word.startMs }

        val wordsPerRow = config.wordView.maxWordsPerWindow.coerceIn(1, 5)
        val rowsPerPage = config.visibleRows.rowCount.coerceIn(1, 5)

        val rows = flatWords.chunked(wordsPerRow).map { CaptionGroupedRow(it) }
        return rows.chunked(rowsPerPage).mapIndexed { idx, chunk ->
            CaptionGroupedPage(pageIndex = idx, rows = chunk)
        }
    }

    fun findActivePageIndex(pages: List<CaptionGroupedPage>, positionMs: Long): Int {
        if (pages.isEmpty()) return -1
        val exact = pages.indexOfFirst { positionMs in it.startMs..it.endMs }
        if (exact >= 0) return exact
        // Nearest preceding page if between gaps
        val lastBefore = pages.indexOfLast { it.startMs <= positionMs }
        return if (lastBefore >= 0) lastBefore else 0
    }
}

