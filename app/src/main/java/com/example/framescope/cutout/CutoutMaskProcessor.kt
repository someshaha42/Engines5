package com.example.framescope.cutout

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Result of preparing a square letterboxed bitmap so models never distort aspect ratio.
 */
data class LetterboxedInput(
    val bitmap: Bitmap,
    val contentLeft: Int,
    val contentTop: Int,
    val contentWidth: Int,
    val contentHeight: Int,
    val originalWidth: Int,
    val originalHeight: Int
)

/**
 * Float alpha mask buffer in [0f, 1f], row-major (`y * width + x`).
 */
data class FloatMask(
    val width: Int,
    val height: Int,
    val values: FloatArray
)

/**
 * Pure Kotlin mask preprocessing, multiclass + hair fusion, edge refinement,
 * temporal EMA smoothing, and RGBA alpha compositing utilities.
 */
object CutoutMaskProcessor {

    /**
     * Pads the source bitmap into a square canvas without stretching or cropping.
     * Downscales only the *inference* copy when larger than [maxSide] to keep RAM bounded;
     * the original bitmap stays untouched for final full-resolution RGBA compositing.
     */
    fun createLetterboxedSquare(
        source: Bitmap,
        maxSide: Int = 512
    ): LetterboxedInput {
        val origW = source.width
        val origH = source.height
        val longest = max(origW, origH).coerceAtLeast(1)
        val side = min(longest, maxSide).coerceAtLeast(64)
        val scale = side.toFloat() / longest.toFloat()
        val drawW = (origW * scale).roundToInt().coerceIn(1, side)
        val drawH = (origH * scale).roundToInt().coerceIn(1, side)
        val left = (side - drawW) / 2
        val top = (side - drawH) / 2

        val canvasBitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(canvasBitmap)
        canvas.drawColor(Color.BLACK)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        canvas.drawBitmap(
            source,
            Rect(0, 0, origW, origH),
            Rect(left, top, left + drawW, top + drawH),
            paint
        )
        return LetterboxedInput(
            bitmap = canvasBitmap,
            contentLeft = left,
            contentTop = top,
            contentWidth = drawW,
            contentHeight = drawH,
            originalWidth = origW,
            originalHeight = origH
        )
    }

    /**
     * Crops away letterbox padding from an inference mask and maps it back to the
     * exact original resolution (`letterboxed.originalWidth x letterboxed.originalHeight`)
     * using bilinear interpolation.
     */
    fun restoreMaskToOriginal(
        rawMask: FloatMask,
        letterboxed: LetterboxedInput
    ): FloatMask {
        val sqSide = letterboxed.bitmap.width.coerceAtLeast(1)
        val cropLeftF = (letterboxed.contentLeft.toFloat() / sqSide) * rawMask.width
        val cropTopF = (letterboxed.contentTop.toFloat() / sqSide) * rawMask.height
        val cropWF = (letterboxed.contentWidth.toFloat() / sqSide) * rawMask.width
        val cropHF = (letterboxed.contentHeight.toFloat() / sqSide) * rawMask.height

        return sampleRegionBilinear(
            mask = rawMask,
            srcLeft = cropLeftF,
            srcTop = cropTopF,
            srcWidth = cropWF.coerceAtLeast(1f),
            srcHeight = cropHF.coerceAtLeast(1f),
            dstWidth = letterboxed.originalWidth,
            dstHeight = letterboxed.originalHeight
        )
    }

    /**
     * Combines `selfie_multiclass_256x256` person confidence with dedicated `hair_segmenter`
     * hair confidence to preserve fine hair strands around the head/shoulders while keeping
     * body and clothes solid.
     */
    fun combineMulticlassAndHair(
        personMask: FloatMask,
        hairMask: FloatMask,
        hairRefinementStrength: Float = 0.85f
    ): FloatMask {
        val w = personMask.width
        val h = personMask.height
        val alignedHair = if (hairMask.width == w && hairMask.height == h) {
            hairMask
        } else {
            sampleRegionBilinear(
                mask = hairMask,
                srcLeft = 0f,
                srcTop = 0f,
                srcWidth = hairMask.width.toFloat(),
                srcHeight = hairMask.height.toFloat(),
                dstWidth = w,
                dstHeight = h
            )
        }
        val k = hairRefinementStrength.coerceIn(0f, 1f)
        val out = FloatArray(w * h)
        val pVals = personMask.values
        val hVals = alignedHair.values
        for (i in out.indices) {
            val p = pVals[i].coerceIn(0f, 1f)
            val hair = hVals[i].coerceIn(0f, 1f)
            // Keep body/clothes confidence intact, blend/boost fine hair boundary from HairSegmenter
            val fused = max(p, hair * (0.35f + 0.65f * k))
            out[i] = fused.coerceIn(0f, 1f)
        }
        return FloatMask(w, h, out)
    }

    /**
     * Soft-thresholds and smooths mask edges to avoid jagged/blocky cutouts while
     * preserving hair strands and fine edges.
     */
    fun refineEdges(
        mask: FloatMask,
        edgeSmoothing: Float // 0f..1f
    ): FloatMask {
        val s = edgeSmoothing.coerceIn(0f, 1f)
        if (s <= 0.02f) return mask

        val w = mask.width
        val h = mask.height
        val src = mask.values

        // Smooth edge transfer curve around 0.45 threshold
        val low = (0.42f - s * 0.24f).coerceIn(0.05f, 0.45f)
        val high = (0.58f + s * 0.24f).coerceIn(0.55f, 0.95f)
        val range = (high - low).coerceAtLeast(0.01f)

        val curved = FloatArray(w * h)
        for (i in src.indices) {
            val v = src[i].coerceIn(0f, 1f)
            val t = ((v - low) / range).coerceIn(0f, 1f)
            // Smoothstep
            curved[i] = t * t * (3f - 2f * t)
        }

        // Fast separable 3-tap box blur pass scaled by smoothing amount
        val radius = if (s > 0.65f) 2 else 1
        val tmp = FloatArray(w * h)
        val dst = FloatArray(w * h)
        val invSpan = 1f / (radius * 2 + 1)

        // Horizontal pass
        for (y in 0 until h) {
            val row = y * w
            var sum = 0f
            for (dx in -radius..radius) {
                sum += curved[row + dx.coerceIn(0, w - 1)]
            }
            for (x in 0 until w) {
                tmp[row + x] = sum * invSpan
                val removeIdx = (x - radius).coerceIn(0, w - 1)
                val addIdx = (x + radius + 1).coerceIn(0, w - 1)
                sum += curved[row + addIdx] - curved[row + removeIdx]
            }
        }

        // Vertical pass
        for (x in 0 until w) {
            var sum = 0f
            for (dy in -radius..radius) {
                sum += tmp[dy.coerceIn(0, h - 1) * w + x]
            }
            for (y in 0 until h) {
                val blurred = sum * invSpan
                val orig = curved[y * w + x]
                // Blend lightly so core stays crisp and only transition zone feathers
                val edgeWeight = 1f - kotlin.math.abs(orig * 2f - 1f)
                dst[y * w + x] = (orig + (blurred - orig) * (0.4f + 0.6f * s * edgeWeight)).coerceIn(0f, 1f)
                val removeY = (y - radius).coerceIn(0, h - 1)
                val addY = (y + radius + 1).coerceIn(0, h - 1)
                sum += tmp[addY * w + x] - tmp[removeY * w + x]
            }
        }
        return FloatMask(w, h, dst)
    }

    /**
     * Exponential Moving Average (EMA) frame-to-frame mask blending for flicker-free video cutouts.
     * Adaptive per-pixel weighting reacts quickly to large motion while stabilizing stationary edges.
     */
    fun applyTemporalSmoothing(
        current: FloatMask,
        previous: FloatMask?,
        stability: Float // 0f = off, 1f = strong stability
    ): FloatMask {
        val k = stability.coerceIn(0f, 0.92f)
        if (previous == null || k <= 0.01f ||
            previous.width != current.width || previous.height != current.height
        ) {
            return current
        }
        val out = FloatArray(current.values.size)
        val cVals = current.values
        val pVals = previous.values
        for (i in out.indices) {
            val c = cVals[i]
            val p = pVals[i]
            val diff = kotlin.math.abs(c - p)
            // Drop temporal hold when real motion occurs (> 0.35 diff)
            val adaptivePrevWeight = k * (1f - (diff / 0.45f).coerceIn(0f, 1f))
            out[i] = (c * (1f - adaptivePrevWeight) + p * adaptivePrevWeight).coerceIn(0f, 1f)
        }
        return FloatMask(current.width, current.height, out)
    }

    /**
     * Applies [mask] to [source] creating a transparent RGBA `ARGB_8888` bitmap at exact
     * source resolution. Never modifies [source] in place.
     */
    fun applyMaskTransparentRgba(source: Bitmap, mask: FloatMask): Bitmap {
        val w = source.width
        val h = source.height
        val alignedMask = if (mask.width == w && mask.height == h) {
            mask
        } else {
            sampleRegionBilinear(
                mask = mask,
                srcLeft = 0f,
                srcTop = 0f,
                srcWidth = mask.width.toFloat(),
                srcHeight = mask.height.toFloat(),
                dstWidth = w,
                dstHeight = h
            )
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setHasAlpha(true)

        val rowPixels = IntArray(w)
        val mVals = alignedMask.values
        for (y in 0 until h) {
            source.getPixels(rowPixels, 0, w, 0, y, w, 1)
            val rowOffset = y * w
            for (x in 0 until w) {
                val px = rowPixels[x]
                val srcA = (px ushr 24) and 0xFF
                val newA = ((mVals[rowOffset + x].coerceIn(0f, 1f)) * srcA).roundToInt().coerceIn(0, 255)
                rowPixels[x] = (newA shl 24) or (px and 0x00FFFFFF)
            }
            out.setPixels(rowPixels, 0, w, 0, y, w, 1)
        }
        return out
    }

    /**
     * Composites [source] using [mask] onto a solid opaque background (`0xFF00FF00`)
     * at exact source resolution. Never modifies [source] in place.
     */
    fun applyMaskSolidGreen(source: Bitmap, mask: FloatMask): Bitmap {
        val w = source.width
        val h = source.height
        val alignedMask = if (mask.width == w && mask.height == h) {
            mask
        } else {
            sampleRegionBilinear(
                mask = mask,
                srcLeft = 0f,
                srcTop = 0f,
                srcWidth = mask.width.toFloat(),
                srcHeight = mask.height.toFloat(),
                dstWidth = w,
                dstHeight = h
            )
        }

        val safeSrc = if (source.config == Bitmap.Config.ARGB_8888) {
            source
        } else {
            source.copy(Bitmap.Config.ARGB_8888, false)
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val rowPixels = IntArray(w)
        val mVals = alignedMask.values
        try {
            for (y in 0 until h) {
                safeSrc.getPixels(rowPixels, 0, w, 0, y, w, 1)
                val rowOffset = y * w
                for (x in 0 until w) {
                    val alpha = mVals[rowOffset + x].coerceIn(0f, 1f)
                    if (alpha <= 0.004f) {
                        rowPixels[x] = 0xFF00FF00.toInt()
                    } else if (alpha < 0.996f) {
                        val px = rowPixels[x]
                        val srcR = (px ushr 16) and 0xFF
                        val srcG = (px ushr 8) and 0xFF
                        val srcB = px and 0xFF
                        val invA = 1f - alpha
                        val outR = (srcR * alpha).roundToInt().coerceIn(0, 255)
                        val outG = (srcG * alpha + 255f * invA).roundToInt().coerceIn(0, 255)
                        val outB = (srcB * alpha).roundToInt().coerceIn(0, 255)
                        rowPixels[x] = (0xFF shl 24) or (outR shl 16) or (outG shl 8) or outB
                    }
                }
                out.setPixels(rowPixels, 0, w, 0, y, w, 1)
            }
        } finally {
            if (safeSrc !== source && !safeSrc.isRecycled) {
                safeSrc.recycle()
            }
        }
        return out
    }

    private fun sampleRegionBilinear(
        mask: FloatMask,
        srcLeft: Float,
        srcTop: Float,
        srcWidth: Float,
        srcHeight: Float,
        dstWidth: Int,
        dstHeight: Int
    ): FloatMask {
        val mw = mask.width
        val mh = mask.height
        val mv = mask.values
        val dst = FloatArray(dstWidth * dstHeight)

        val xScale = srcWidth / dstWidth.coerceAtLeast(1)
        val yScale = srcHeight / dstHeight.coerceAtLeast(1)

        for (y in 0 until dstHeight) {
            val fy = (srcTop + (y + 0.5f) * yScale - 0.5f).coerceIn(0f, (mh - 1).toFloat())
            val y0 = fy.toInt()
            val y1 = min(y0 + 1, mh - 1)
            val wy = fy - y0
            val wy0 = 1f - wy
            val row0 = y0 * mw
            val row1 = y1 * mw
            val outRow = y * dstWidth

            for (x in 0 until dstWidth) {
                val fx = (srcLeft + (x + 0.5f) * xScale - 0.5f).coerceIn(0f, (mw - 1).toFloat())
                val x0 = fx.toInt()
                val x1 = min(x0 + 1, mw - 1)
                val wx = fx - x0
                val wx0 = 1f - wx

                val v00 = mv[row0 + x0]
                val v10 = mv[row0 + x1]
                val v01 = mv[row1 + x0]
                val v11 = mv[row1 + x1]

                val top = v00 * wx0 + v10 * wx
                val bot = v01 * wx0 + v11 * wx
                dst[outRow + x] = (top * wy0 + bot * wy).coerceIn(0f, 1f)
            }
        }
        return FloatMask(dstWidth, dstHeight, dst)
    }
}
