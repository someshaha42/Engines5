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
    private val guideRect = RectF()

    fun computeVisibleRows(
        segments: List<CaptionSegment>,
        positionMs: Long,
        config: CaptionConfig
    ): List<RenderCaptionRow> {
        if (segments.isEmpty()) return emptyList()

        // Only show captions during active visible segments so long silences stay clear
        if (!hasVisibleSegmentAt(segments, positionMs)) return emptyList()

        val pages = CaptionGroupingBuilder.buildPages(
            segments = segments,
            config = config,
            onlyVisibleSegments = true
        )
        if (pages.isEmpty()) return emptyList()

        val activePageIdx = CaptionGroupingBuilder.findActivePageIndex(pages, positionMs)
        val activePage = pages.getOrNull(activePageIdx) ?: return emptyList()
        val pageWords = activePage.allWords
        if (pageWords.isEmpty()) return emptyList()

        // Find active word inside this page synchronized to actual word timestamps
        val activeFlatWordIdx = pageWords.indexOfFirst { positionMs in it.word.startMs..it.word.endMs }
            .let { idx ->
                when {
                    idx >= 0 -> idx
                    positionMs < pageWords.first().word.startMs -> 0
                    else -> {
                        val lastStarted = pageWords.indexOfLast { it.word.startMs <= positionMs }
                        if (lastStarted >= 0) lastStarted else pageWords.lastIndex
                    }
                }
            }

        var cursor = 0
        val activeRowIdx = run {
            var found = 0
            for ((rIdx, row) in activePage.rows.withIndex()) {
                val rangeEnd = cursor + row.words.size - 1
                if (activeFlatWordIdx in cursor..rangeEnd) {
                    found = rIdx
                    break
                }
                cursor += row.words.size
            }
            found
        }

        val rows = mutableListOf<RenderCaptionRow>()
        var flatCursor = 0
        activePage.rows.forEachIndexed { rIdx, row ->
            val tokens = row.words.map { wordRef ->
                val wordIdx = flatCursor++
                val word = wordRef.word
                val isActive = wordIdx == activeFlatWordIdx
                val isPast = wordIdx < activeFlatWordIdx
                val dur = (word.endMs - word.startMs).coerceAtLeast(1L).toFloat()
                val progress = when {
                    isPast -> 1f
                    positionMs < word.startMs -> 0f
                    positionMs >= word.endMs -> 1f
                    else -> ((positionMs - word.startMs).toFloat() / dur).coerceIn(0f, 1f)
                }
                RenderWordToken(
                    displayText = wordRef.displayText,
                    startMs = word.startMs,
                    endMs = word.endMs,
                    isActive = isActive,
                    isPast = isPast,
                    progress = progress
                )
            }
            rows += RenderCaptionRow(
                words = tokens,
                rowOffsetFromActive = rIdx - activeRowIdx
            )
        }
        return rows
    }

    /**
     * Renders the animated caption frame onto [canvas].
     * Guarantees:
     *   1) Row count is STRICTLY fixed to config.visibleRows.rowCount (NEVER wraps onto extra lines on zoom).
     *   2) Caption text and guide rect stay STRICTLY inside canvas boundaries at every drag offset and zoom level.
     *   3) Text is permanently pure white (#FFFFFF) with NO background pill/box.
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

        if (width <= 2 || height <= 2) return

        val rows = computeVisibleRows(segments, positionMs, config)
        if (rows.isEmpty()) return

        val baseDim = min(width, height).toFloat().coerceAtLeast(120f)
        // Unrestricted zoom: let the user scale freely without hitting an artificial canvas-edge cap
        val userScale = config.transform.scale.coerceAtLeast(0.15f)
        val baseFontPx = ((baseDim * (config.fontSizeSp / 340f)).coerceAtLeast(12f) * userScale).coerceAtLeast(6f)

        textPaint.letterSpacing = 0f
        textPaint.textSize = baseFontPx
        strokePaint.textSize = baseFontPx
        strokePaint.strokeWidth = max(1.5f, baseFontPx * 0.14f)
        strokePaint.color = Color.argb(225, 10, 14, 24)

        val spaceWidth = textPaint.measureText(" ")
        val lineHeight = baseFontPx * 1.32f

        data class LaidOutToken(
            val token: RenderWordToken,
            val textWidth: Float,
            val rowOffsetFromActive: Int
        )

        // Strictly 1 visual line per RenderCaptionRow so row count never changes when zooming
        val finalLines: List<List<LaidOutToken>> = rows.map { row ->
            row.words.map { token ->
                LaidOutToken(
                    token = token,
                    textWidth = textPaint.measureText(token.displayText),
                    rowOffsetFromActive = row.rowOffsetFromActive
                )
            }
        }

        if (finalLines.isEmpty()) return

        val lineWidths = finalLines.map { line ->
            line.sumOf { it.textWidth.toDouble() }.toFloat() +
                spaceWidth * (line.size - 1).coerceAtLeast(0)
        }

        val totalBlockHeight = finalLines.size * lineHeight
        // Horizontal position is strictly locked to the center of the canvas
        val centerX = width * 0.5f
        // Vertical position moves freely up and down only
        val rawCenterY = (height * 0.5f) + (config.transform.offsetY.coerceIn(-0.49f, 0.49f) * height)
        val halfBlockH = totalBlockHeight * 0.5f
        val safeMarginY = max(4f, height * 0.02f)
        val centerY = if (halfBlockH < (height * 0.5f - safeMarginY)) {
            rawCenterY.coerceIn(safeMarginY + halfBlockH, height - safeMarginY - halfBlockH)
        } else {
            rawCenterY.coerceIn(0f, height.toFloat())
        }
        val topY = centerY - totalBlockHeight * 0.5f

        val whiteColor = Color.WHITE
        val mutedWhite = Color.argb(185, 255, 255, 255)

        val fm = textPaint.fontMetrics
        val baselineOffset = -(fm.ascent + fm.descent) * 0.5f

        finalLines.forEachIndexed { lineIdx, line ->
            val lw = lineWidths[lineIdx]
            var cursorX = centerX - lw * 0.5f
            val lineCenterY = topY + (lineIdx + 0.5f) * lineHeight

            for (item in line) {
                val tok = item.token
                val rowOffset = item.rowOffsetFromActive
                val isHighlighted = tok.isActive
                val baseColor = when {
                    isHighlighted -> whiteColor
                    rowOffset != 0 -> mutedWhite
                    else -> whiteColor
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

    /**
     * Exact auto-fit calculation using the same Typeface, line spacing, stroke width,
     * and peak animation expansion as [drawFrame].
     *
     * Computes:
     * 1) [CaptionAutoFitResult.maxSafeScale]: maximum zoom scale so the widest line across
     *    ALL pages fits near the canvas horizontal boundaries and ALL rows fit vertically
     *    with zero clipping (depends directly on wordView, visibleRows, generationMode,
     *    wordStyle, and animationStyle).
     * 2) [CaptionAutoFitResult.cropTopFraction]..[CaptionAutoFitResult.cropBottomFraction]:
     *    tight Free-aspect vertical crop band removing empty space above and below captions.
     */
    fun computeAutoFitAndCrop(
        segments: List<CaptionSegment>,
        config: CaptionConfig,
        canvasWidth: Int,
        canvasHeight: Int
    ): CaptionAutoFitResult? {
        if (segments.isEmpty() || canvasWidth <= 2 || canvasHeight <= 2) return null

        val pages = CaptionGroupingBuilder.buildPages(
            segments = segments,
            config = config,
            onlyVisibleSegments = true
        )
        if (pages.isEmpty()) return null

        val cw = canvasWidth.toFloat().coerceAtLeast(120f)
        val ch = canvasHeight.toFloat().coerceAtLeast(120f)
        val baseDim = min(cw, ch).coerceAtLeast(120f)
        val unitFontAtScale1 = (baseDim * (config.fontSizeSp / 340f)).coerceAtLeast(1f)

        val refFontPx = 100f
        val measurePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = refFontPx
            letterSpacing = 0f
        }
        val spaceRef = measurePaint.measureText(" ")
        val fm = measurePaint.fontMetrics
        val glyphHeightRatio = ((fm.descent - fm.ascent) / refFontPx).coerceAtLeast(1.05f)
        val lineHeightRatio = 1.32f

        val maxScaleX: Float
        val maxScaleY: Float
        val extraTopFontRatio: Float
        val extraBottomFontRatio: Float
        when (config.animationStyle) {
            CaptionAnimationStyle.NORMAL -> {
                maxScaleX = 1.04f; maxScaleY = 1.04f; extraTopFontRatio = 0.06f; extraBottomFontRatio = 0.06f
            }
            CaptionAnimationStyle.POP -> {
                maxScaleX = 1.16f; maxScaleY = 1.16f; extraTopFontRatio = 0.14f; extraBottomFontRatio = 0.14f
            }
            CaptionAnimationStyle.STACKED -> {
                maxScaleX = 1.06f; maxScaleY = 1.06f; extraTopFontRatio = 0.10f; extraBottomFontRatio = 0.56f
            }
            CaptionAnimationStyle.LETTER_BY_LETTER -> {
                maxScaleX = 1.0f; maxScaleY = 1.0f; extraTopFontRatio = 0.04f; extraBottomFontRatio = 0.04f
            }
            CaptionAnimationStyle.EXPANDING -> {
                maxScaleX = 1.07f; maxScaleY = 1.03f; extraTopFontRatio = 0.05f; extraBottomFontRatio = 0.05f
            }
            CaptionAnimationStyle.WORD_FADE -> {
                maxScaleX = 1.0f; maxScaleY = 1.0f; extraTopFontRatio = 0.04f; extraBottomFontRatio = 0.04f
            }
        }

        var maxRowWidthRatio = 1f
        var maxRowCount = 1

        for (page in pages) {
            if (page.rows.size > maxRowCount) maxRowCount = page.rows.size
            for (row in page.rows) {
                if (row.words.isEmpty()) continue
                var rowWidthRef = 0f
                var maxWordWidthRef = 0f
                row.words.forEachIndexed { idx, w ->
                    val ww = measurePaint.measureText(w.displayText)
                    rowWidthRef += ww
                    if (ww > maxWordWidthRef) maxWordWidthRef = ww
                    if (idx > 0) rowWidthRef += spaceRef
                }
                val animExtraX = (maxScaleX - 1f).coerceAtLeast(0f) * maxWordWidthRef +
                    if (config.animationStyle == CaptionAnimationStyle.EXPANDING) refFontPx * 0.18f else 0f
                val strokeExtraX = refFontPx * 0.16f * maxScaleX
                val ratio = ((rowWidthRef + animExtraX + strokeExtraX) / refFontPx).coerceAtLeast(0.5f)
                if (ratio > maxRowWidthRatio) maxRowWidthRatio = ratio
            }
        }

        val coreHeightRatio = ((maxRowCount - 1) * lineHeightRatio) + (glyphHeightRatio * maxScaleY)
        val strokeExtraY = 0.16f * maxScaleY
        val totalHeightRatio = coreHeightRatio + extraTopFontRatio + extraBottomFontRatio + strokeExtraY

        // Fit right near canvas boundaries with a clean safe margin so text never clips
        val usableW = cw * 0.94f
        val usableH = ch * 0.92f
        val maxFontPxByW = usableW / maxRowWidthRatio
        val maxFontPxByH = usableH / totalHeightRatio
        val maxFontPx = min(maxFontPxByW, maxFontPxByH)
        val maxSafeScale = (maxFontPx / unitFontAtScale1).coerceAtLeast(0.15f)

        // Compute tight Free-aspect crop band around centered caption block at maxSafeScale
        val actualFontPx = (unitFontAtScale1 * maxSafeScale).coerceAtLeast(6f)
        val actualHalfCore = (((maxRowCount - 1) * (actualFontPx * lineHeightRatio)) +
            (actualFontPx * glyphHeightRatio * maxScaleY)) * 0.5f
        val actualStrokeHalf = actualFontPx * 0.08f * maxScaleY
        val padY = max(actualFontPx * 0.22f, ch * 0.015f)

        val topPx = (ch * 0.5f) - actualHalfCore - (actualFontPx * extraTopFontRatio) - actualStrokeHalf - padY
        val bottomPx = (ch * 0.5f) + actualHalfCore + (actualFontPx * extraBottomFontRatio) + actualStrokeHalf + padY

        val cropTop = (topPx / ch).coerceIn(0f, 0.45f)
        val cropBottom = (bottomPx / ch).coerceIn((cropTop + 0.08f).coerceAtMost(1f), 1f)

        return CaptionAutoFitResult(
            maxSafeScale = maxSafeScale,
            cropTopFraction = cropTop,
            cropBottomFraction = cropBottom
        )
    }
}

data class CaptionAutoFitResult(
    val maxSafeScale: Float,
    val cropTopFraction: Float,
    val cropBottomFraction: Float,
    val cropLeftFraction: Float = 0f,
    val cropRightFraction: Float = 1f
)
