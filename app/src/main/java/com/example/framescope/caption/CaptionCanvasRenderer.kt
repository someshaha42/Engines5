package com.example.framescope.caption

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

data class RenderWordToken(
    val displayText: String,
    val startMs: Long,
    val endMs: Long,
    val isActive: Boolean,
    val isPast: Boolean,
    val progress: Float // 0f..1f elapsed progress within this word's window
)

data class RenderCaptionRow(
    val words: List<RenderWordToken>,
    val rowOffsetFromActive: Int
)

/**
 * Pure Android Canvas renderer shared identically by both:
 * 1) The live Compose preview canvas (100% WYSIWYG)
 * 2) The solid #00FF00 Green Screen MP4 video exporter
 *
 * Implements EXACTLY the 6 requested animation styles synchronized to actual
 * word and caption timestamps:
 *   - Normal
 *   - Pop
 *   - Stacked (Default)
 *   - Letter By Letter
 *   - Expanding
 *   - Word Fade
 */
object CaptionCanvasRenderer {

    const val SOLID_GREEN_COLOR: Int = 0xFF00FF00.toInt()

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.LEFT
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.LEFT
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val pillRect = RectF()

    fun computeVisibleRows(
        segments: List<CaptionSegment>,
        positionMs: Long,
        config: CaptionConfig
    ): List<RenderCaptionRow> {
        if (!config.globalVisible || segments.isEmpty()) return emptyList()

        val activeSegment = segments.firstOrNull { seg ->
            seg.isVisible && positionMs in seg.startMs..seg.endMs
        } ?: return emptyList()

        val rawWords = activeSegment.effectiveWords()
        if (rawWords.isEmpty()) return emptyList()

        val transformedWords = rawWords.mapNotNull { w ->
            val outText = CaptionTextTransformer.transform(
                text = w.text,
                mode = config.textOutputMode,
                languageCode = activeSegment.detectedLanguage
            )
            if (outText.isBlank()) null else w.copy(text = outText)
        }
        if (transformedWords.isEmpty()) return emptyList()

        // Determine active word index synchronized to actual word timestamps
        val activeWordIndex = transformedWords.indexOfFirst { positionMs in it.startMs..it.endMs }
            .let { idx ->
                when {
                    idx >= 0 -> idx
                    positionMs < transformedWords.first().startMs -> 0
                    else -> transformedWords.lastIndex
                }
            }

        val maxWordsPerWindow = config.wordView.maxWordsPerWindow
        val windows: List<List<Int>> = if (maxWordsPerWindow >= transformedWords.size) {
            listOf(transformedWords.indices.toList())
        } else {
            transformedWords.indices.chunked(maxWordsPerWindow)
        }

        val activeWindowIndex = windows.indexOfFirst { activeWordIndex in it }.coerceAtLeast(0)
        val rowCount = config.visibleRows.rowCount

        val startWin = if (rowCount == 1) {
            activeWindowIndex
        } else {
            // Show up to 3 rows centered around the active window independently of Word View
            (activeWindowIndex - 1).coerceIn(0, (windows.size - rowCount).coerceAtLeast(0))
        }
        val endWin = (startWin + rowCount - 1).coerceAtMost(windows.lastIndex)

        val rows = mutableListOf<RenderCaptionRow>()
        for (wIdx in startWin..endWin) {
            val indices = windows[wIdx]
            val tokens = indices.map { wordIdx ->
                val word = transformedWords[wordIdx]
                val isActive = wordIdx == activeWordIndex
                val isPast = wordIdx < activeWordIndex
                val dur = (word.endMs - word.startMs).coerceAtLeast(1L).toFloat()
                val progress = when {
                    isPast -> 1f
                    positionMs < word.startMs -> 0f
                    positionMs >= word.endMs -> 1f
                    else -> ((positionMs - word.startMs).toFloat() / dur).coerceIn(0f, 1f)
                }
                RenderWordToken(
                    displayText = word.text,
                    startMs = word.startMs,
                    endMs = word.endMs,
                    isActive = isActive,
                    isPast = isPast,
                    progress = progress
                )
            }
            rows += RenderCaptionRow(
                words = tokens,
                rowOffsetFromActive = wIdx - activeWindowIndex
            )
        }
        return rows
    }

    /**
     * Renders the animated caption frame onto [canvas].
     * When [fillSolidGreenBackground] is true, paints solid #00FF00 first (used for export and Green Screen preview).
     */
    fun drawFrame(
        canvas: Canvas,
        width: Int,
        height: Int,
        segments: List<CaptionSegment>,
        positionMs: Long,
        config: CaptionConfig,
        fillSolidGreenBackground: Boolean,
        drawBoundsGuide: Boolean = false
    ) {
        if (fillSolidGreenBackground) {
            canvas.drawColor(SOLID_GREEN_COLOR)
        }

        val rows = computeVisibleRows(segments, positionMs, config)
        if (rows.isEmpty()) return

        val baseDim = min(width, height).toFloat().coerceAtLeast(120f)
        val userScale = config.transform.scale.coerceIn(0.4f, 3.2f)
        val baseFontPx = (baseDim * (config.fontSizeSp / 340f)).coerceIn(14f, baseDim * 0.22f) * userScale

        textPaint.textSize = baseFontPx
        strokePaint.textSize = baseFontPx
        strokePaint.strokeWidth = max(2f, baseFontPx * 0.14f)
        strokePaint.color = Color.argb(225, 10, 14, 24)

        val spaceWidth = textPaint.measureText(" ")
        val lineHeight = baseFontPx * 1.32f
        val maxContentWidth = width * 0.88f

        // Compute wrapped lines if a single row exceeds canvas width
        data class LaidOutToken(
            val token: RenderWordToken,
            val textWidth: Float,
            val rowOffsetFromActive: Int
        )

        val finalLines = mutableListOf<List<LaidOutToken>>()
        for (row in rows) {
            val currentLine = mutableListOf<LaidOutToken>()
            var lineW = 0f
            for (token in row.words) {
                val tw = textPaint.measureText(token.displayText)
                val projected = if (currentLine.isEmpty()) tw else lineW + spaceWidth + tw
                if (currentLine.isNotEmpty() && projected > maxContentWidth) {
                    finalLines += currentLine.toList()
                    currentLine.clear()
                    lineW = 0f
                }
                currentLine += LaidOutToken(token, tw, row.rowOffsetFromActive)
                lineW += if (currentLine.size == 1) tw else (spaceWidth + tw)
            }
            if (currentLine.isNotEmpty()) {
                finalLines += currentLine
            }
        }

        if (finalLines.isEmpty()) return

        val totalBlockHeight = finalLines.size * lineHeight
        val centerX = (width * 0.5f) + (config.transform.offsetX.coerceIn(-0.48f, 0.48f) * width)
        val centerY = (height * 0.5f) + (config.transform.offsetY.coerceIn(-0.48f, 0.48f) * height)
        val topY = centerY - totalBlockHeight * 0.5f

        val normalColor = config.textColorArgb.toInt()
        val highlightColor = config.highlightColorArgb.toInt()
        val mutedColor = Color.argb(
            180,
            Color.red(normalColor),
            Color.green(normalColor),
            Color.blue(normalColor)
        )

        val fm = textPaint.fontMetrics
        val baselineOffset = -(fm.ascent + fm.descent) * 0.5f

        var maxLineW = 0f
        for (line in finalLines) {
            val lw = line.sumOf { it.textWidth.toDouble() }.toFloat() + spaceWidth * (line.size - 1).coerceAtLeast(0)
            if (lw > maxLineW) maxLineW = lw
        }

        if (config.showBackgroundPill) {
            val padX = baseFontPx * 0.52f
            val padY = baseFontPx * 0.26f
            pillRect.set(
                centerX - maxLineW * 0.5f - padX,
                topY - padY,
                centerX + maxLineW * 0.5f + padX,
                topY + totalBlockHeight + padY
            )
            pillPaint.color = Color.argb(185, 12, 18, 30)
            val corner = baseFontPx * 0.34f
            canvas.drawRoundRect(pillRect, corner, corner, pillPaint)
        }

        if (drawBoundsGuide) {
            val padX = baseFontPx * 0.62f
            val padY = baseFontPx * 0.34f
            val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.5f
                color = Color.argb(175, 255, 255, 255)
            }
            pillRect.set(
                centerX - maxLineW * 0.5f - padX,
                topY - padY,
                centerX + maxLineW * 0.5f + padX,
                topY + totalBlockHeight + padY
            )
            canvas.drawRoundRect(pillRect, baseFontPx * 0.38f, baseFontPx * 0.38f, guidePaint)
        }

        finalLines.forEachIndexed { lineIdx, line ->
            val lw = line.sumOf { it.textWidth.toDouble() }.toFloat() + spaceWidth * (line.size - 1).coerceAtLeast(0)
            var cursorX = centerX - lw * 0.5f
            val lineCenterY = topY + (lineIdx + 0.5f) * lineHeight

            for (item in line) {
                val tok = item.token
                val rowOffset = item.rowOffsetFromActive
                val isHighlighted = config.wordHighlighting && tok.isActive
                val baseColor = when {
                    isHighlighted -> highlightColor
                    rowOffset != 0 -> mutedColor
                    tok.isPast -> normalColor
                    else -> normalColor
                }

                // Exact timestamp-synchronized animation parameters
                val p = tok.progress.coerceIn(0f, 1f)
                var scaleX = 1f
                var scaleY = 1f
                var translateY = 0f
                var alpha = if (rowOffset != 0) 0.62f else 1f
                var drawnText = tok.displayText
                var letterSpacing = 0f

                when (config.animationStyle) {
                    CaptionAnimationStyle.NORMAL -> {
                        // Crisp instant display synced to exact timestamps
                        if (isHighlighted) {
                            scaleX = 1.04f
                            scaleY = 1.04f
                        }
                    }

                    CaptionAnimationStyle.POP -> {
                        if (tok.isActive) {
                            val pop = computePopScale(p)
                            scaleX = pop
                            scaleY = pop
                        } else if (!tok.isPast && rowOffset == 0) {
                            alpha = 0.35f
                            scaleX = 0.92f
                            scaleY = 0.92f
                        }
                    }

                    CaptionAnimationStyle.STACKED -> {
                        if (tok.isActive) {
                            val ease = easeOutCubic((p * 2.4f).coerceIn(0f, 1f))
                            translateY = (1f - ease) * baseFontPx * 0.55f
                            scaleX = 0.92f + 0.14f * ease
                            scaleY = 0.92f + 0.14f * ease
                            alpha = (0.35f + 0.65f * ease).coerceIn(0f, 1f)
                        } else if (!tok.isPast && rowOffset == 0) {
                            translateY = baseFontPx * 0.25f
                            alpha = 0.38f
                        } else if (rowOffset < 0) {
                            translateY = -baseFontPx * 0.08f
                            alpha = 0.62f
                        } else if (rowOffset > 0) {
                            translateY = baseFontPx * 0.08f
                            alpha = 0.55f
                        }
                    }

                    CaptionAnimationStyle.LETTER_BY_LETTER -> {
                        if (tok.isActive) {
                            val len = tok.displayText.length
                            val visibleChars = ceil((p * 1.25f).coerceIn(0.05f, 1f) * len).toInt().coerceIn(1, len)
                            drawnText = tok.displayText.substring(0, visibleChars)
                        } else if (!tok.isPast && rowOffset == 0) {
                            alpha = 0f
                        }
                    }

                    CaptionAnimationStyle.EXPANDING -> {
                        if (tok.isActive) {
                            val ease = easeOutCubic((p * 2.2f).coerceIn(0f, 1f))
                            scaleX = 0.55f + 0.52f * ease
                            scaleY = 0.85f + 0.18f * ease
                            letterSpacing = (1f - ease) * 0.14f
                            alpha = (0.25f + 0.75f * ease).coerceIn(0f, 1f)
                        } else if (!tok.isPast && rowOffset == 0) {
                            alpha = 0.35f
                            scaleX = 0.86f
                        }
                    }

                    CaptionAnimationStyle.WORD_FADE -> {
                        if (tok.isActive) {
                            val fade = easeOutCubic((p * 2.5f).coerceIn(0f, 1f))
                            alpha = (0.12f + 0.88f * fade).coerceIn(0f, 1f)
                        } else if (!tok.isPast && rowOffset == 0) {
                            alpha = 0.15f
                        } else if (tok.isPast) {
                            alpha = if (rowOffset == 0) 0.92f else 0.58f
                        }
                    }
                }

                if (alpha > 0.01f && drawnText.isNotEmpty()) {
                    val wordCenterX = cursorX + item.textWidth * 0.5f
                    val drawAlpha = (Color.alpha(baseColor) * alpha).toInt().coerceIn(0, 255)
                    val strokeAlpha = (225 * alpha).toInt().coerceIn(0, 255)

                    textPaint.color = Color.argb(drawAlpha, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
                    textPaint.letterSpacing = letterSpacing
                    strokePaint.color = Color.argb(strokeAlpha, 10, 14, 24)
                    strokePaint.letterSpacing = letterSpacing

                    canvas.save()
                    canvas.translate(wordCenterX, lineCenterY + translateY)
                    canvas.scale(scaleX, scaleY)
                    val drawOffsetX = -item.textWidth * 0.5f
                    canvas.drawText(drawnText, drawOffsetX, baselineOffset, strokePaint)
                    canvas.drawText(drawnText, drawOffsetX, baselineOffset, textPaint)
                    canvas.restore()
                }

                cursorX += item.textWidth + spaceWidth
            }
        }

        // Reset letterSpacing so future measurements remain clean
        textPaint.letterSpacing = 0f
        strokePaint.letterSpacing = 0f
    }

    private fun computePopScale(p: Float): Float {
        val t = (p * 3.0f).coerceIn(0f, 1f)
        return when {
            t < 0.45f -> 0.68f + (t / 0.45f) * 0.48f // 0.68 -> 1.16
            t < 0.8f -> 1.16f - ((t - 0.45f) / 0.35f) * 0.14f // 1.16 -> 1.02
            else -> 1.02f + sin(((t - 0.8f) / 0.2f) * PI).toFloat() * 0.02f
        }
    }

    private fun easeOutCubic(t: Float): Float {
        val inv = 1f - t.coerceIn(0f, 1f)
        return 1f - inv * inv * inv
    }

    /**
     * Helper to preview a realistic segment even when no segments match the exact millisecond.
     */
    fun hasVisibleSegmentAt(segments: List<CaptionSegment>, positionMs: Long): Boolean {
        return segments.any { it.isVisible && positionMs in it.startMs..it.endMs }
    }
}
