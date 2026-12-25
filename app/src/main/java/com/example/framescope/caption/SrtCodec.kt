package com.example.framescope.caption

import java.util.Locale

/**
 * Parses and generates standard SubRip (.srt) subtitle files with HH:MM:SS,mmm timestamps.
 */
object SrtCodec {

    private val timingRegex = Regex(
        """(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})\s*-->\s*(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})"""
    )
    private val htmlTagRegex = Regex("<[^>]+>")

    fun parse(rawContent: String): List<CaptionSegment> {
        val cleaned = rawContent
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .trim()
        if (cleaned.isEmpty()) return emptyList()

        val blocks = cleaned.split(Regex("\n\\s*\n+")).take(5_000)
        val segments = mutableListOf<CaptionSegment>()

        for (block in blocks) {
            if (block.length > 4_000) continue
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue

            val timingIndex = lines.indexOfFirst { it.length <= 120 && timingRegex.containsMatchIn(it) }
            if (timingIndex < 0) continue

            val match = timingRegex.find(lines[timingIndex]) ?: continue
            val startMs = runCatching {
                toMillis(
                    match.groupValues[1].toLong(),
                    match.groupValues[2].toLong(),
                    match.groupValues[3].toLong(),
                    match.groupValues[4].padEnd(3, '0').take(3).toLong()
                )
            }.getOrNull() ?: continue
            val endMs = runCatching {
                toMillis(
                    match.groupValues[5].toLong(),
                    match.groupValues[6].toLong(),
                    match.groupValues[7].toLong(),
                    match.groupValues[8].padEnd(3, '0').take(3).toLong()
                )
            }.getOrNull()?.coerceAtLeast(startMs + 120L) ?: continue

            val textLines = lines.drop(timingIndex + 1)
                .map { it.replace(htmlTagRegex, "").trim() }
                .filter { it.isNotEmpty() }
            val rawText = textLines.joinToString(" ").trim()
            val text = CaptionTextTransformer.stripSpeechSymbols(rawText, keepCombiningMarks = true)
            if (text.isEmpty()) continue

            val langHint = CaptionTextTransformer.detectScriptLanguageHint(text)
            segments += CaptionSegment(
                text = text,
                startMs = startMs,
                endMs = endMs,
                words = CaptionWordTimingBuilder.distributeWords(text, startMs, endMs),
                isVisible = true,
                detectedLanguage = langHint
            )
        }

        return segments.sortedBy { it.startMs }
    }

    fun generate(
        segments: List<CaptionSegment>,
        outputMode: CaptionTextOutputMode = CaptionTextOutputMode.ENGLISH_ALPHABET,
        includeHidden: Boolean = false
    ): String {
        val ordered = segments
            .filter { includeHidden || it.isVisible }
            .filter { it.text.isNotBlank() }
            .sortedBy { it.startMs }

        if (ordered.isEmpty()) return ""

        val sb = StringBuilder()
        ordered.forEachIndexed { index, segment ->
            val rawText = if (segment.words.isNotEmpty()) {
                CaptionWordTimingBuilder.rebuildTextFromWords(segment.words)
            } else {
                segment.text
            }
            val finalText = CaptionTextTransformer.transform(
                text = rawText,
                mode = outputMode,
                languageCode = segment.detectedLanguage
            ).trim()
            if (finalText.isEmpty()) return@forEachIndexed

            val safeStart = segment.startMs.coerceAtLeast(0L)
            val safeEnd = segment.endMs.coerceAtLeast(safeStart + 100L)

            sb.append(index + 1).append('\n')
            sb.append(formatSrtTimestamp(safeStart))
                .append(" --> ")
                .append(formatSrtTimestamp(safeEnd))
                .append('\n')
            sb.append(finalText).append("\n\n")
        }
        return sb.toString()
    }

    fun formatSrtTimestamp(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val hours = safe / 3_600_000L
        val minutes = (safe % 3_600_000L) / 60_000L
        val seconds = (safe % 60_000L) / 1_000L
        val millis = safe % 1_000L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, minutes, seconds, millis)
    }

    fun parseSrtTimestamp(raw: String): Long? {
        val trimmed = raw.trim()
        val m = Regex("""^(\d{1,3}):([0-5]?\d):([0-5]?\d)(?:[,.](\d{1,3}))?$""").matchEntire(trimmed)
            ?: return null
        val h = m.groupValues[1].toLongOrNull() ?: return null
        val min = m.groupValues[2].toLongOrNull() ?: return null
        val sec = m.groupValues[3].toLongOrNull() ?: return null
        val msRaw = m.groupValues[4]
        val ms = if (msRaw.isEmpty()) 0L else msRaw.padEnd(3, '0').take(3).toLongOrNull() ?: 0L
        return toMillis(h, min, sec, ms)
    }

    private fun toMillis(h: Long, m: Long, s: Long, ms: Long): Long {
        return h * 3_600_000L + m * 60_000L + s * 1_000L + ms
    }
}
