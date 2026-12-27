package com.example.framescope.caption

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class CaptionTargetLanguage(
    val label: String,
    val whisperCode: String,
    val bcp47Tag: String,
    val nativeLabel: String
) {
    ENGLISH("English", "en", "en-US", "English"),
    HINDI("Hindi", "hi", "hi-IN", "हिन्दी"),
    BENGALI("Bengali", "bn", "bn-IN", "বাংলা")
}

enum class CaptionAnimationStyle(
    val label: String,
    val description: String,
    val usesAccentColor: Boolean = false,
    val defaultAccentColorArgb: Int = 0xFFFFFFFF.toInt()
) {
    NORMAL("Normal", "Crisp instant display synced to timestamps"),
    POP("Pop", "Elastic scale pop on every word"),
    STACKED("Stacked", "Words rise and lock cleanly into place"),
    LETTER_BY_LETTER("Letter By Letter", "Progressive character reveal per word"),
    EXPANDING("Expanding", "Tracking and scale expand on onset"),
    WORD_FADE("Word Fade", "Smooth opacity fade synced per word"),
    HEADLINES("Headlines", "Bold editorial serif word swap with crisp outline"),
    SHORT_HAND("Short Hand", "Playful tilted bold word pop with thick outline"),
    CASUAL_DISPLAY(
        "Casual Display",
        "Sliding highlight box jumps to the active word",
        usesAccentColor = true,
        defaultAccentColorArgb = 0xFFC81E61.toInt()
    ),
    SCRAWL(
        "Scrawl",
        "Italic progressive reveal highlighting the active word",
        usesAccentColor = true,
        defaultAccentColorArgb = 0xFFFFD400.toInt()
    )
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

enum class CaptionGenerationMode(val label: String, val shortLabel: String, val description: String) {
    TEXT_AND_NUMBERS(
        "Text & Numbers",
        "Text & Numbers",
        "Clean words and numbers only"
    ),
    TEXT_NUMBERS_EMOJI_SYMBOL(
        "Text, Numbers, Emoji & Symbol",
        "Emoji & Symbol",
        "Adds $, ?, ! and emojis directly beside matching words"
    )
}

enum class CaptionWordStyle(val label: String, val description: String) {
    SENTENCE_CASE("Aa aa", "First word capitalized, rest lowercase"),
    TITLE_CASE("Aa Aa", "Every word capitalized"),
    LOWERCASE("aa aa", "All lowercase letters"),
    UPPERCASE("AA AA", "All uppercase letters")
}

@Serializable
data class CaptionWord(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val rawCueText: String = ""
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
    val generationMode: CaptionGenerationMode = CaptionGenerationMode.TEXT_AND_NUMBERS,
    val wordStyle: CaptionWordStyle = CaptionWordStyle.SENTENCE_CASE,
    val wordHighlighting: Boolean = true,
    val globalVisible: Boolean = true,
    val transform: CaptionTransform = CaptionTransform(),
    val fontSizeSp: Float = 30f,
    val strokeWidth: Float = 20f,
    val strokeColorArgb: Int = 0xE10A0E18.toInt(),
    val shadowStrength: Float = 0f,
    val shadowColorArgb: Int = 0xCC000000.toInt(),
    val shadowOffsetX: Float = 0f,
    val shadowOffsetY: Float = 0f,
    val selectedFontId: String? = null,
    val selectedEmojiFontId: String? = null,
    val casualDisplayColorArgb: Int = 0xFFC81E61.toInt(),
    val scrawlColorArgb: Int = 0xFFFFD400.toInt(),
    val targetLanguage: CaptionTargetLanguage = CaptionTargetLanguage.ENGLISH
) {
    fun activeAnimationAccentColorArgb(): Int = when (animationStyle) {
        CaptionAnimationStyle.CASUAL_DISPLAY -> casualDisplayColorArgb
        CaptionAnimationStyle.SCRAWL -> scrawlColorArgb
        else -> animationStyle.defaultAccentColorArgb
    }

    fun withAnimationAccentColor(colorArgb: Int): CaptionConfig = when (animationStyle) {
        CaptionAnimationStyle.CASUAL_DISPLAY -> copy(casualDisplayColorArgb = colorArgb)
        CaptionAnimationStyle.SCRAWL -> copy(scrawlColorArgb = colorArgb)
        else -> this
    }
}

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
    fun distributeWords(
        text: String,
        startMs: Long,
        endMs: Long,
        stripSymbols: Boolean = true,
        rawCueSourceText: String = ""
    ): List<CaptionWord> {
        val cleaned = if (stripSymbols) {
            CaptionTextTransformer.stripSpeechSymbols(text, keepCombiningMarks = true)
        } else {
            text.trim()
        }
        val tokens = cleaned.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return emptyList()
        val cueTokens = if (rawCueSourceText.isNotBlank()) {
            CaptionEmojiSymbolEnhancer.cleanAsrKeepingCueSymbols(rawCueSourceText)
                .split(Regex("\\s+"))
                .filter { it.isNotBlank() }
        } else emptyList()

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
            val cue = when {
                cueTokens.size == tokens.size -> cueTokens[idx]
                idx == tokens.lastIndex && cueTokens.isNotEmpty() -> cueTokens.last()
                else -> ""
            }
            CaptionWord(
                text = token,
                startMs = wStart,
                endMs = wEnd.coerceAtLeast(wStart + 1L),
                rawCueText = cue
            )
        }
    }

    fun rebuildTextFromWords(words: List<CaptionWord>): String {
        return words.joinToString(" ") { it.text.trim() }.trim()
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
 * and Visible Rows (1..5 rows per card/frame), and formatting them according to
 * [CaptionConfig.generationMode] and [CaptionConfig.wordStyle].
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
            val segFirstLower = segWords.firstOrNull()?.text?.trim()?.lowercase()?.filter { it.isLetterOrDigit() }.orEmpty()
            segWords.forEachIndexed { idx, w ->
                val display = CaptionEmojiSymbolEnhancer.formatWordForDisplay(
                    wordText = w.text.trim(),
                    rawCueText = w.rawCueText,
                    mode = config.generationMode,
                    wordStyle = config.wordStyle,
                    isFirstWordInSegment = idx == 0,
                    isLastWordInSegment = idx == segWords.lastIndex,
                    segmentFirstWordLower = segFirstLower
                )
                if (display.isNotBlank()) {
                    flatWords += CaptionWordRef(
                        segmentId = seg.id,
                        word = w,
                        displayText = display,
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

    /**
     * Builds ONE continuous paragraph containing every visible caption without
     * separate cards, line breaks, or timestamps. Inserts a space + pause emoji
     * wherever the speaker pauses between segments.
     */
    fun buildContinuousParagraph(
        segments: List<CaptionSegment>,
        config: CaptionConfig,
        onlyVisibleSegments: Boolean = true
    ): String {
        val orderedSegments = segments
            .filter { !onlyVisibleSegments || it.isVisible }
            .sortedBy { it.startMs }
        if (orderedSegments.isEmpty()) return ""

        val sb = StringBuilder()
        var pauseCount = 0
        var prevEndMs: Long? = null

        for (seg in orderedSegments) {
            val segWords = seg.effectiveWords().sortedBy { it.startMs }
            if (segWords.isEmpty()) continue
            val segFirstLower = segWords.firstOrNull()?.text?.trim()?.lowercase()?.filter { it.isLetterOrDigit() }.orEmpty()
            val formattedWords = segWords.mapIndexedNotNull { idx, w ->
                CaptionEmojiSymbolEnhancer.formatWordForDisplay(
                    wordText = w.text.trim(),
                    rawCueText = w.rawCueText,
                    mode = config.generationMode,
                    wordStyle = config.wordStyle,
                    isFirstWordInSegment = idx == 0,
                    isLastWordInSegment = idx == segWords.lastIndex,
                    segmentFirstWordLower = segFirstLower
                ).takeIf { it.isNotBlank() }
            }
            if (formattedWords.isEmpty()) continue

            if (sb.isNotEmpty()) {
                val gapMs = prevEndMs?.let { seg.startMs - it } ?: 0L
                // Speaker paused between segments -> insert a space + emoji
                if (gapMs >= 0L) {
                    sb.append(' ')
                    sb.append(CaptionEmojiSymbolEnhancer.pauseEmoji(pauseCount++))
                    sb.append(' ')
                } else {
                    sb.append(' ')
                }
            }
            sb.append(formattedWords.joinToString(" "))
            prevEndMs = seg.endMs
        }
        return sb.toString().trim()
    }

    fun findActivePageIndex(pages: List<CaptionGroupedPage>, positionMs: Long): Int {
        if (pages.isEmpty()) return -1
        val exact = pages.indexOfFirst { positionMs in it.startMs..it.endMs }
        if (exact >= 0) return exact
        val lastBefore = pages.indexOfLast { it.startMs <= positionMs }
        return if (lastBefore >= 0) lastBefore else 0
    }
}

