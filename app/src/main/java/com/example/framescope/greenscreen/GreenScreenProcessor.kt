package com.example.framescope.greenscreen

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

object GreenScreenProcessor {

    private const val SQRT3 = 1.7320508f

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val denom = (edge1 - edge0).coerceAtLeast(0.0001f)
        val t = ((x - edge0) / denom).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun mix(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    /**
     * Computes the raw unrefined foreground alpha mask [0..1] for a single source pixel
     * strictly using the selected extraction mode without modifying the original RGB.
     */
    fun computeRawMask(
        r: Float,
        g: Float,
        b: Float,
        mode: GreenScreenBlendMode,
        refR: Float,
        refG: Float,
        refB: Float
    ): Float {
        val lum = 0.299f * r + 0.587f * g + 0.114f * b
        return when (mode) {
            GreenScreenBlendMode.DARKEN -> {
                val minC = min(r, min(g, b))
                val maxDiffFromWhite = 1f - minC
                val lumaDarkness = 1f - lum
                mix(maxDiffFromWhite, lumaDarkness, 0.32f).coerceIn(0f, 1f)
            }
            GreenScreenBlendMode.MULTIPLY -> {
                val lumaAtten = 1f - lum
                val prodAtten = 1f - (r * g * b)
                mix(lumaAtten, prodAtten, 0.22f).coerceIn(0f, 1f)
            }
            GreenScreenBlendMode.SCREEN -> {
                val invProd = 1f - (1f - r) * (1f - g) * (1f - b)
                mix(invProd, lum, 0.28f).coerceIn(0f, 1f)
            }
            GreenScreenBlendMode.LIGHTEN -> {
                val maxC = max(r, max(g, b))
                mix(maxC, lum, 0.42f).coerceIn(0f, 1f)
            }
            GreenScreenBlendMode.DIFFERENCE -> {
                val dr = abs(r - refR)
                val dg = abs(g - refG)
                val db = abs(b - refB)
                val euclid = sqrt(dr * dr + dg * dg + db * db) / SQRT3
                val maxD = max(dr, max(dg, db))
                (mix(euclid, maxD, 0.48f) * 1.55f).coerceIn(0f, 1f)
            }
        }
    }

    /**
     * Samples border/corner pixels of a bitmap using histogram-bucket median estimation
     * to stably detect the background color for Difference mode.
     */
    fun estimateBackgroundColor(bitmap: Bitmap): Triple<Float, Float, Float> {
        val safeBmp = if (bitmap.config == Bitmap.Config.HARDWARE) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            bitmap
        }
        try {
            val w = safeBmp.width
            val h = safeBmp.height
            if (w <= 2 || h <= 2) return Triple(1f, 1f, 1f)

            val stepX = max(1, w / 28)
            val stepY = max(1, h / 28)
            val borderThicknessX = max(1, (w * 0.04f).roundToInt())
            val borderThicknessY = max(1, (h * 0.04f).roundToInt())

            val rSamples = ArrayList<Int>(256)
            val gSamples = ArrayList<Int>(256)
            val bSamples = ArrayList<Int>(256)

            // Quantized color bin counts (5-bit per channel = 32768 bins -> fast HashMap)
            val binCounts = HashMap<Int, Int>()
            val binSumR = HashMap<Int, Long>()
            val binSumG = HashMap<Int, Long>()
            val binSumB = HashMap<Int, Long>()

            fun recordPixel(pixel: Int) {
                val r = Color.red(pixel)
                val g = Color.green(pixel)
                val b = Color.blue(pixel)
                rSamples.add(r)
                gSamples.add(g)
                bSamples.add(b)
                val key = ((r shr 3) shl 10) or ((g shr 3) shl 5) or (b shr 3)
                binCounts[key] = (binCounts[key] ?: 0) + 1
                binSumR[key] = (binSumR[key] ?: 0L) + r
                binSumG[key] = (binSumG[key] ?: 0L) + g
                binSumB[key] = (binSumB[key] ?: 0L) + b
            }

            // Top & bottom border bands
            for (x in 0 until w step stepX) {
                recordPixel(safeBmp.getPixel(x, min(h - 1, borderThicknessY / 2)))
                recordPixel(safeBmp.getPixel(x, max(0, h - 1 - borderThicknessY / 2)))
            }
            // Left & right border bands
            for (y in 0 until h step stepY) {
                recordPixel(safeBmp.getPixel(min(w - 1, borderThicknessX / 2), y))
                recordPixel(safeBmp.getPixel(max(0, w - 1 - borderThicknessX / 2), y))
            }

            val bestEntry = binCounts.maxByOrNull { it.value }
            if (bestEntry != null && bestEntry.value >= 3) {
                val k = bestEntry.key
                val count = bestEntry.value.toFloat()
                return Triple(
                    ((binSumR[k] ?: 0L) / count / 255f).coerceIn(0f, 1f),
                    ((binSumG[k] ?: 0L) / count / 255f).coerceIn(0f, 1f),
                    ((binSumB[k] ?: 0L) / count / 255f).coerceIn(0f, 1f)
                )
            }

            if (rSamples.isEmpty()) return Triple(1f, 1f, 1f)
            rSamples.sort()
            gSamples.sort()
            bSamples.sort()
            val mid = rSamples.size / 2
            return Triple(
                rSamples[mid] / 255f,
                gSamples[mid] / 255f,
                bSamples[mid] / 255f
            )
        } finally {
            if (safeBmp !== bitmap) {
                runCatching { safeBmp.recycle() }
            }
        }
    }

    /**
     * Estimates a temporally consistent background reference color by sampling early,
     * middle, and late frames of a video so Difference mode stays locked with zero flicker.
     */
    suspend fun estimateVideoBackgroundColor(
        context: Context,
        uri: Uri,
        durationMs: Long
    ): Triple<Float, Float, Float> = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            val pfd = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
            if (pfd != null) {
                pfd.use { retriever.setDataSource(it.fileDescriptor) }
            } else {
                retriever.setDataSource(context, uri)
            }
            val timestampsMs = if (durationMs > 1_000L) {
                listOf(
                    (durationMs * 0.05f).toLong().coerceAtLeast(0L),
                    (durationMs * 0.50f).toLong(),
                    (durationMs * 0.88f).toLong()
                )
            } else {
                listOf(0L)
            }
            var sumR = 0f
            var sumG = 0f
            var sumB = 0f
            var samples = 0
            for (ms in timestampsMs) {
                val frame = runCatching {
                    retriever.getScaledFrameAtTime(
                        ms * 1_000L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        256,
                        256
                    ) ?: retriever.getFrameAtTime(ms * 1_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }.getOrNull() ?: continue
                try {
                    val (r, g, b) = estimateBackgroundColor(frame)
                    sumR += r
                    sumG += g
                    sumB += b
                    samples++
                } finally {
                    runCatching { frame.recycle() }
                }
            }
            if (samples > 0) {
                Triple(
                    (sumR / samples).coerceIn(0f, 1f),
                    (sumG / samples).coerceIn(0f, 1f),
                    (sumB / samples).coerceIn(0f, 1f)
                )
            } else {
                Triple(1f, 1f, 1f)
            }
        } catch (_: Throwable) {
            Triple(1f, 1f, 1f)
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Extracts a scaled frame from a video for instant live preview inside Green Screen Convert.
     */
    suspend fun extractVideoPreviewFrame(
        context: Context,
        uri: Uri,
        positionMs: Long,
        maxDimension: Int = 720,
        exact: Boolean = false
    ): Bitmap? = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            val pfd = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
            if (pfd != null) {
                pfd.use { retriever.setDataSource(it.fileDescriptor) }
            } else {
                retriever.setDataSource(context, uri)
            }
            val option = if (exact) {
                MediaMetadataRetriever.OPTION_CLOSEST
            } else {
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC
            }
            val scaled = runCatching {
                retriever.getScaledFrameAtTime(positionMs.coerceAtLeast(0L) * 1_000L, option, maxDimension, maxDimension)
            }.getOrNull()
            if (scaled != null) return@withContext scaled

            val raw = retriever.getFrameAtTime(positionMs.coerceAtLeast(0L) * 1_000L, option)
                ?: return@withContext null
            val maxSide = max(raw.width, raw.height)
            if (maxSide > maxDimension && maxDimension > 0) {
                val scale = maxDimension.toFloat() / maxSide.toFloat()
                val resized = Bitmap.createScaledBitmap(
                    raw,
                    (raw.width * scale).roundToInt().coerceAtLeast(1),
                    (raw.height * scale).roundToInt().coerceAtLeast(1),
                    true
                )
                if (resized !== raw) runCatching { raw.recycle() }
                resized
            } else {
                raw
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Generates an extracted ARGB_8888 Bitmap using:
     * 1) Selected extraction mode -> Alpha Mask
     * 2) Mask Refinement (Threshold, Feather, Edge Refinement, Edge Smoothness, Mask Strength)
     * 3) Original RGB Color Preservation with edge-only Spill Suppression
     * 4) Pure solid green screen background (#00FF00)
     */
    fun applyGreenScreenToBitmap(
        source: Bitmap,
        rawConfig: GreenScreenConfig
    ): Bitmap {
        val config = rawConfig.clamped()
        val width = source.width
        val height = source.height
        val safeSrc = if (source.config == Bitmap.Config.HARDWARE || source.config != Bitmap.Config.ARGB_8888) {
            source.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            source
        }

        val total = width * height
        val srcPixels = IntArray(total)
        val rawAlpha = FloatArray(total)
        val outPixels = IntArray(total)

        safeSrc.getPixels(srcPixels, 0, width, 0, 0, width, height)
        if (safeSrc !== source) {
            runCatching { safeSrc.recycle() }
        }

        val mode = config.mode
        val refR = config.refR
        val refG = config.refG
        val refB = config.refB
        val threshold = config.threshold
        val maskStrength = config.maskStrength
        val edgeRefinement = config.edgeRefinement
        val edgeSmoothness = config.edgeSmoothness
        val feather = config.feather
        val spillSuppression = config.spillSuppression

        val low = (threshold * 0.88f - feather * 0.30f - 0.015f).coerceIn(0f, 0.96f)
        val high = (threshold * 0.88f + (1f - maskStrength) * 0.26f + feather * 0.34f + 0.045f)
            .coerceIn(low + 0.025f, 1f)
        val strengthExp = mix(1.55f, 0.48f, maskStrength)

        // Pass 1: Extract raw mask strictly from source RGB (never altering source colors)
        for (i in 0 until total) {
            val px = srcPixels[i]
            val aSrc = ((px ushr 24) and 0xFF) / 255f
            if (aSrc <= 0.01f) {
                rawAlpha[i] = 0f
                continue
            }
            val r = ((px ushr 16) and 0xFF) / 255f
            val g = ((px ushr 8) and 0xFF) / 255f
            val b = (px and 0xFF) / 255f
            val rawM = computeRawMask(r, g, b, mode, refR, refG, refB) * aSrc
            rawAlpha[i] = smoothstep(low, high, rawM)
        }

        // Spatial sampling radius scaled gently by resolution for consistent edge feel
        val needsSpatial = edgeSmoothness > 0.01f || edgeRefinement > 0.01f || feather > 0.05f
        val baseScale = (min(width, height) / 480f).coerceIn(1f, 3.5f)
        val radius = if (needsSpatial) {
            ((edgeSmoothness * 1.6f + edgeRefinement * 1.0f + feather * 1.1f) * baseScale)
                .roundToInt()
                .coerceIn(1, 5)
        } else {
            0
        }

        val isDarkBgMode = mode == GreenScreenBlendMode.SCREEN || mode == GreenScreenBlendMode.LIGHTEN
        val isBrightBgMode = mode == GreenScreenBlendMode.DARKEN || mode == GreenScreenBlendMode.MULTIPLY

        // Pass 2: Spatial Mask Refinement + Edge-only Spill Suppression + #00FF00 Composite
        for (y in 0 until height) {
            val rowOffset = y * width
            val yUp = max(0, y - radius) * width
            val yDn = min(height - 1, y + radius) * width

            for (x in 0 until width) {
                val idx = rowOffset + x
                val cAlpha = rawAlpha[idx]

                val alpha = if (radius > 0) {
                    val xL = max(0, x - radius)
                    val xR = min(width - 1, x + radius)

                    val aN = rawAlpha[yUp + x]
                    val aS = rawAlpha[yDn + x]
                    val aW = rawAlpha[rowOffset + xL]
                    val aE = rawAlpha[rowOffset + xR]
                    val aNW = rawAlpha[yUp + xL]
                    val aNE = rawAlpha[yUp + xR]
                    val aSW = rawAlpha[yDn + xL]
                    val aSE = rawAlpha[yDn + xR]

                    // Weighted Gaussian-like 9-tap smoothing
                    val avg = (cAlpha * 4f + (aN + aS + aW + aE) * 2f + (aNW + aNE + aSW + aSE)) / 16f
                    val minNeighbor = min(
                        cAlpha,
                        min(
                            min(aN, aS),
                            min(min(aW, aE), min(min(aNW, aNE), min(aSW, aSE)))
                        )
                    )

                    val smoothed = mix(cAlpha, avg, (edgeSmoothness * 0.92f).coerceIn(0f, 1f))
                    val choked = mix(smoothed, min(smoothed, minNeighbor * 1.12f), (edgeRefinement * 0.78f).coerceIn(0f, 1f))
                    val shaped = choked.coerceAtLeast(0f).pow(strengthExp).coerceIn(0f, 1f)
                    when {
                        shaped < 0.014f -> 0f
                        shaped > 0.986f -> 1f
                        else -> shaped
                    }
                } else {
                    val shaped = cAlpha.coerceAtLeast(0f).pow(strengthExp).coerceIn(0f, 1f)
                    when {
                        shaped < 0.014f -> 0f
                        shaped > 0.986f -> 1f
                        else -> shaped
                    }
                }

                if (alpha <= 0.001f) {
                    outPixels[idx] = GreenScreenConfig.PURE_GREEN_ARGB
                    continue
                }

                // Retrieve exact original source RGB
                val px = srcPixels[idx]
                var r = ((px ushr 16) and 0xFF) / 255f
                var g = ((px ushr 8) and 0xFF) / 255f
                var b = (px and 0xFF) / 255f

                // Preserve 100% untouched original RGB in solid interior;
                // apply gentle background spill suppression strictly at transition edges!
                if (alpha < 0.96f && spillSuppression > 0.01f) {
                    val edgeWeight = ((1f - alpha) * spillSuppression).coerceIn(0f, 0.85f)
                    when {
                        isBrightBgMode -> {
                            // Remove fractional bright/white halo bleed at edge pixels
                            val denom = (1f - edgeWeight * 0.55f).coerceAtLeast(0.45f)
                            r = ((r - edgeWeight * 0.55f) / denom).coerceIn(0f, 1f)
                            g = ((g - edgeWeight * 0.55f) / denom).coerceIn(0f, 1f)
                            b = ((b - edgeWeight * 0.55f) / denom).coerceIn(0f, 1f)
                        }
                        isDarkBgMode -> {
                            // Subtle edge de-darkening while protecting hue & contrast
                            val lift = 1f / (1f - edgeWeight * 0.45f).coerceAtLeast(0.55f)
                            r = (r * lift).coerceIn(0f, 1f)
                            g = (g * lift).coerceIn(0f, 1f)
                            b = (b * lift).coerceIn(0f, 1f)
                        }
                        else -> {
                            // Difference mode: remove fractional reference background tint from fringe
                            val factor = edgeWeight * 0.6f
                            val inv = (1f - factor).coerceAtLeast(0.4f)
                            r = ((r - refR * factor) / inv).coerceIn(0f, 1f)
                            g = ((g - refG * factor) / inv).coerceIn(0f, 1f)
                            b = ((b - refB * factor) / inv).coerceIn(0f, 1f)
                        }
                    }
                }

                // Composite original foreground RGB onto pure solid green (#00FF00)
                val outR = (r * alpha * 255f).roundToInt().coerceIn(0, 255)
                val outG = ((1f - alpha + g * alpha) * 255f).roundToInt().coerceIn(0, 255)
                val outB = (b * alpha * 255f).roundToInt().coerceIn(0, 255)
                outPixels[idx] = (0xFF shl 24) or (outR shl 16) or (outG shl 8) or outB
            }
        }

        val outBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        outBitmap.setPixels(outPixels, 0, width, 0, 0, width, height)
        return outBitmap
    }

    /**
     * Generates a GLSL ES 2.0 fragment shader mirroring the exact extraction,
     * mask refinement, original RGB preservation, spill suppression, and #00FF00
     * green screen compositing logic for hardware-accelerated video export.
     */
    val GREEN_SCREEN_FRAGMENT_SHADER: String = """
        #extension GL_OES_EGL_image_external : require
        #ifdef GL_FRAGMENT_PRECISION_HIGH
        precision highp float;
        #else
        precision mediump float;
        #endif

        varying vec2 vTextureCoord;
        uniform samplerExternalOES sTexture;
        uniform float uOpacity;
        uniform int uMode;
        uniform float uThreshold;
        uniform float uMaskStrength;
        uniform float uEdgeRefinement;
        uniform float uEdgeSmoothness;
        uniform float uFeather;
        uniform float uSpillSuppression;
        uniform vec3 uRefColor;
        uniform vec2 uTexelStep;

        float gsRawMask(vec3 c) {
            float lum = dot(c, vec3(0.299, 0.587, 0.114));
            if (uMode == 0) {
                float minC = min(c.r, min(c.g, c.b));
                return clamp(mix(1.0 - minC, 1.0 - lum, 0.32), 0.0, 1.0);
            } else if (uMode == 1) {
                float lumaAtten = 1.0 - lum;
                float prodAtten = 1.0 - (c.r * c.g * c.b);
                return clamp(mix(lumaAtten, prodAtten, 0.22), 0.0, 1.0);
            } else if (uMode == 2) {
                float invProd = 1.0 - (1.0 - c.r) * (1.0 - c.g) * (1.0 - c.b);
                return clamp(mix(invProd, lum, 0.28), 0.0, 1.0);
            } else if (uMode == 3) {
                float maxC = max(c.r, max(c.g, c.b));
                return clamp(mix(maxC, lum, 0.42), 0.0, 1.0);
            } else {
                vec3 diff = abs(c - uRefColor);
                float euclid = length(diff) / 1.7320508;
                float maxD = max(diff.r, max(diff.g, diff.b));
                return clamp(mix(euclid, maxD, 0.48) * 1.55, 0.0, 1.0);
            }
        }

        float gsThresholdAlpha(vec2 uv, float low, float high) {
            vec3 c = texture2D(sTexture, clamp(uv, 0.0, 1.0)).rgb;
            return smoothstep(low, high, gsRawMask(c));
        }

        void main() {
            vec3 src = texture2D(sTexture, vTextureCoord).rgb;
            float low = clamp(uThreshold * 0.88 - uFeather * 0.30 - 0.015, 0.0, 0.96);
            float high = clamp(uThreshold * 0.88 + (1.0 - uMaskStrength) * 0.26 + uFeather * 0.34 + 0.045, low + 0.025, 1.0);
            float strengthExp = mix(1.55, 0.48, uMaskStrength);

            float cAlpha = smoothstep(low, high, gsRawMask(src));
            vec2 stepUv = uTexelStep;

            float alpha;
            if (stepUv.x > 0.0 || stepUv.y > 0.0) {
                float aN = gsThresholdAlpha(vTextureCoord + vec2(0.0, -stepUv.y), low, high);
                float aS = gsThresholdAlpha(vTextureCoord + vec2(0.0,  stepUv.y), low, high);
                float aW = gsThresholdAlpha(vTextureCoord + vec2(-stepUv.x, 0.0), low, high);
                float aE = gsThresholdAlpha(vTextureCoord + vec2( stepUv.x, 0.0), low, high);
                float aNW = gsThresholdAlpha(vTextureCoord + vec2(-stepUv.x, -stepUv.y), low, high);
                float aNE = gsThresholdAlpha(vTextureCoord + vec2( stepUv.x, -stepUv.y), low, high);
                float aSW = gsThresholdAlpha(vTextureCoord + vec2(-stepUv.x,  stepUv.y), low, high);
                float aSE = gsThresholdAlpha(vTextureCoord + vec2( stepUv.x,  stepUv.y), low, high);

                float avg = (cAlpha * 4.0 + (aN + aS + aW + aE) * 2.0 + (aNW + aNE + aSW + aSE)) / 16.0;
                float minN = min(cAlpha, min(min(aN, aS), min(min(aW, aE), min(min(aNW, aNE), min(aSW, aSE)))));

                float smoothed = mix(cAlpha, avg, clamp(uEdgeSmoothness * 0.92, 0.0, 1.0));
                float choked = mix(smoothed, min(smoothed, minN * 1.12), clamp(uEdgeRefinement * 0.78, 0.0, 1.0));
                alpha = clamp(pow(max(choked, 0.0), strengthExp), 0.0, 1.0);
            } else {
                alpha = clamp(pow(max(cAlpha, 0.0), strengthExp), 0.0, 1.0);
            }

            if (alpha < 0.014) alpha = 0.0;
            if (alpha > 0.986) alpha = 1.0;

            vec3 cleanRgb = src;
            if (alpha > 0.001 && alpha < 0.96 && uSpillSuppression > 0.01) {
                float edgeWeight = clamp((1.0 - alpha) * uSpillSuppression, 0.0, 0.85);
                if (uMode == 0 || uMode == 1) {
                    float denom = max(1.0 - edgeWeight * 0.55, 0.45);
                    cleanRgb = clamp((src - vec3(edgeWeight * 0.55)) / denom, 0.0, 1.0);
                } else if (uMode == 2 || uMode == 3) {
                    float lift = 1.0 / max(1.0 - edgeWeight * 0.45, 0.55);
                    cleanRgb = clamp(src * lift, 0.0, 1.0);
                } else {
                    float factor = edgeWeight * 0.6;
                    float inv = max(1.0 - factor, 0.4);
                    cleanRgb = clamp((src - uRefColor * factor) / inv, 0.0, 1.0);
                }
            }

            vec3 greenBg = vec3(0.0, 1.0, 0.0);
            vec3 finalRgb = mix(greenBg, cleanRgb, alpha);
            gl_FragColor = vec4(finalRgb, 1.0 * uOpacity);
        }
    """.trimIndent()
}
