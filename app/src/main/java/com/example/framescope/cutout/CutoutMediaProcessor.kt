package com.example.framescope.cutout

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Handles full-resolution image cutout export (transparent RGBA PNG),
 * video cutout preview frames (with temporal stability & timestamps),
 * and honest device probing for alpha-channel video encoding.
 */
object CutoutMediaProcessor {

    /**
     * Probes real Android `MediaCodecList` encoders to check if native alpha-channel
     * video encoding + muxing is available on this device.
     *
     * Standard Android `MediaCodec` + `MediaMuxer` (H.264/HEVC MP4 and stock WebM muxer)
     * do not encode a separate alpha plane (`BlockAdditions` / `AlphaMode=1`).
     * Rather than silently replacing transparent pixels with black, this method honestly
     * reports lack of alpha-video encoder support.
     */
    fun probeVideoAlphaSupport(): CutoutVideoAlphaSupport {
        val encoders = runCatching {
            MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.filter { it.isEncoder }
        }.getOrDefault(emptyList())

        val vp9Encoders = encoders.filter { info ->
            info.supportedTypes.any { it.equals("video/x-vnd.on2.vp9", ignoreCase = true) }
        }
        val vp8Encoders = encoders.filter { info ->
            info.supportedTypes.any { it.equals("video/x-vnd.on2.vp8", ignoreCase = true) }
        }

        val hasAlphaCapableColorFormat = (vp9Encoders + vp8Encoders).any { info ->
            val mime = info.supportedTypes.firstOrNull {
                it.equals("video/x-vnd.on2.vp9", true) || it.equals("video/x-vnd.on2.vp8", true)
            } ?: return@any false
            val caps = runCatching { info.getCapabilitiesForType(mime) }.getOrNull() ?: return@any false
            caps.colorFormats.any { fmt ->
                fmt == MediaCodecInfo.CodecCapabilities.COLOR_Format32bitABGR2101010 ||
                    fmt == MediaCodecInfo.CodecCapabilities.COLOR_FormatRGBAFlexible
            }
        }

        // Note: Even when VP8/VP9 encoders exist, stock Android MediaMuxer does not write
        // WebM BlockAdditions alpha side-data planes required for true RGBA transparent video.
        return CutoutVideoAlphaSupport(
            isSupported = false,
            codecLabel = when {
                vp9Encoders.isNotEmpty() -> "VP9 (${vp9Encoders.first().name}) — no muxer alpha plane"
                vp8Encoders.isNotEmpty() -> "VP8 (${vp8Encoders.first().name}) — no muxer alpha plane"
                else -> "H.264 / HEVC only (no alpha channel)"
            },
            containerLabel = if (hasAlphaCapableColorFormat) "WebM (alpha muxing unavailable)" else "MP4 / WebM (no alpha)",
            detailMessage = "This device's Android MediaCodec/MediaMuxer stack cannot encode true transparent (RGBA alpha) video. " +
                "Silent black-background fallback is disabled. You can still preview video cutouts frame-by-frame and save transparent PNG frames."
        )
    }

    /**
     * Loads the original image at FULL resolution (respecting EXIF orientation, never overwriting source),
     * runs MediaPipe cutout, and saves a lossless transparent RGBA PNG to app storage + MediaStore Gallery.
     */
    suspend fun processAndExportImageCutout(
        context: Context,
        sourceUri: Uri,
        mode: CutoutSelectionMode,
        snapshot: CutoutModelSnapshot,
        edgeSmoothing: Float,
        onStatus: (String, Float) -> Unit
    ): CutoutRunResult = withContext(Dispatchers.Default) {
        try {
            val missing = snapshot.missingFor(mode)
            if (missing.isNotEmpty()) {
                return@withContext CutoutRunResult(
                    isSuccess = false,
                    errorMessage = "Missing required model(s): ${missing.joinToString(", ") { it.expectedFileName }}"
                )
            }

            onStatus("Loading full-resolution image…", 0.12f)
            val originalBitmap = decodeFullResolutionWithExif(context, sourceUri)
                ?: return@withContext CutoutRunResult(
                    isSuccess = false,
                    errorMessage = "Unable to decode source image."
                )

            val origW = originalBitmap.width
            val origH = originalBitmap.height
            var cutoutBitmap: Bitmap? = null
            try {
                onStatus("Running ${mode.descriptor.title}…", 0.40f)
                val seg = CutoutSegmenterEngine.segmentImage(
                    context = context,
                    mode = mode,
                    snapshot = snapshot,
                    sourceBitmap = originalBitmap,
                    edgeSmoothing = edgeSmoothing
                )

                onStatus("Applying transparent RGBA mask (${origW}×${origH})…", 0.72f)
                cutoutBitmap = CutoutMaskProcessor.applyMaskTransparentRgba(originalBitmap, seg.mask)

                onStatus("Saving lossless PNG…", 0.88f)
                val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val fileName = "FrameScope_Cutout_${timestamp}.png"
                val outDir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "Cutout").apply {
                    if (!exists()) mkdirs()
                }
                val outFile = File(outDir, fileName)
                FileOutputStream(outFile).use { fos ->
                    cutoutBitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
                    fos.flush()
                }

                val galleryUri = savePngToMediaStore(context, outFile, fileName)
                onStatus("Completed (${origW}×${origH} • ${seg.delegateUsed.label})", 1f)
                CutoutRunResult(
                    isSuccess = true,
                    outputPath = outFile.absolutePath,
                    galleryUriString = galleryUri?.toString(),
                    displayName = fileName,
                    mimeType = "image/png",
                    width = origW,
                    height = origH,
                    delegateUsed = seg.delegateUsed
                )
            } finally {
                if (cutoutBitmap != null && !cutoutBitmap.isRecycled) cutoutBitmap.recycle()
                if (!originalBitmap.isRecycled) originalBitmap.recycle()
            }
        } catch (t: Throwable) {
            CutoutRunResult(
                isSuccess = false,
                errorMessage = t.message ?: "Cutout image processing failed."
            )
        }
    }

    /**
     * Generates a single transparent RGBA preview cutout bitmap (for either an image or a video frame)
     * without mutating the source file.
     */
    suspend fun generatePreviewCutout(
        context: Context,
        sourceUri: Uri,
        isVideo: Boolean,
        videoPositionMs: Long,
        mode: CutoutSelectionMode,
        snapshot: CutoutModelSnapshot,
        edgeSmoothing: Float,
        temporalStability: Float,
        previousMask: FloatMask?,
        maxPreviewSide: Int = 1080
    ): Triple<Bitmap, FloatMask, CutoutDelegateKind> = withContext(Dispatchers.Default) {
        val raw = if (isVideo) {
            extractVideoFrame(context, sourceUri, videoPositionMs, maxPreviewSide)
                ?: error("Unable to extract video frame at ${videoPositionMs}ms.")
        } else {
            decodeBoundedWithExif(context, sourceUri, maxPreviewSide)
                ?: error("Unable to decode image for cutout preview.")
        }
        try {
            val seg = if (isVideo) {
                CutoutSegmenterEngine.segmentVideoFrame(
                    context = context,
                    mode = mode,
                    snapshot = snapshot,
                    frameBitmap = raw,
                    timestampMs = videoPositionMs.coerceAtLeast(0L),
                    previousMask = previousMask,
                    edgeSmoothing = edgeSmoothing,
                    temporalStability = temporalStability
                )
            } else {
                CutoutSegmenterEngine.segmentImage(
                    context = context,
                    mode = mode,
                    snapshot = snapshot,
                    sourceBitmap = raw,
                    edgeSmoothing = edgeSmoothing
                )
            }
            val rgba = CutoutMaskProcessor.applyMaskTransparentRgba(raw, seg.mask)
            Triple(rgba, seg.mask, seg.delegateUsed)
        } finally {
            if (!raw.isRecycled) raw.recycle()
        }
    }

    /**
     * Exports a transparent PNG frame extracted from a video at [timestampMs] at full video frame resolution.
     */
    suspend fun exportVideoFrameAsTransparentPng(
        context: Context,
        sourceUri: Uri,
        timestampMs: Long,
        mode: CutoutSelectionMode,
        snapshot: CutoutModelSnapshot,
        edgeSmoothing: Float,
        temporalStability: Float,
        previousMask: FloatMask?
    ): CutoutRunResult = withContext(Dispatchers.Default) {
        try {
            val missing = snapshot.missingFor(mode)
            if (missing.isNotEmpty()) {
                return@withContext CutoutRunResult(
                    isSuccess = false,
                    errorMessage = "Missing required model(s): ${missing.joinToString(", ") { it.expectedFileName }}"
                )
            }

            val fullFrame = extractVideoFrame(context, sourceUri, timestampMs, maxSide = 0)
                ?: return@withContext CutoutRunResult(
                    isSuccess = false,
                    errorMessage = "Unable to decode video frame."
                )

            val w = fullFrame.width
            val h = fullFrame.height
            var cutout: Bitmap? = null
            try {
                CutoutSegmenterEngine.resetVideoSegmenters()
                val seg = CutoutSegmenterEngine.segmentVideoFrame(
                    context = context,
                    mode = mode,
                    snapshot = snapshot,
                    frameBitmap = fullFrame,
                    timestampMs = timestampMs.coerceAtLeast(0L),
                    previousMask = previousMask,
                    edgeSmoothing = edgeSmoothing,
                    temporalStability = temporalStability
                )
                cutout = CutoutMaskProcessor.applyMaskTransparentRgba(fullFrame, seg.mask)
                val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val fileName = "FrameScope_CutoutFrame_${ts}.png"
                val outDir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "Cutout").apply {
                    if (!exists()) mkdirs()
                }
                val outFile = File(outDir, fileName)
                FileOutputStream(outFile).use { fos ->
                    cutout.compress(Bitmap.CompressFormat.PNG, 100, fos)
                    fos.flush()
                }
                val galleryUri = savePngToMediaStore(context, outFile, fileName)
                CutoutRunResult(
                    isSuccess = true,
                    outputPath = outFile.absolutePath,
                    galleryUriString = galleryUri?.toString(),
                    displayName = fileName,
                    mimeType = "image/png",
                    width = w,
                    height = h,
                    delegateUsed = seg.delegateUsed
                )
            } finally {
                if (cutout != null && !cutout.isRecycled) cutout.recycle()
                if (!fullFrame.isRecycled) fullFrame.recycle()
            }
        } catch (t: Throwable) {
            CutoutRunResult(
                isSuccess = false,
                errorMessage = t.message ?: "Failed to export video frame cutout."
            )
        }
    }

    /**
     * Checks whether alpha video encoding is supported; never silently outputs black background.
     */
    suspend fun processAndExportVideoCutout(
        context: Context,
        sourceUri: Uri,
        trimStartMs: Long,
        trimEndMs: Long,
        mode: CutoutSelectionMode,
        snapshot: CutoutModelSnapshot,
        edgeSmoothing: Float,
        temporalStability: Float,
        onStatus: (String, Float) -> Unit
    ): CutoutRunResult = withContext(Dispatchers.Default) {
        val missing = snapshot.missingFor(mode)
        if (missing.isNotEmpty()) {
            return@withContext CutoutRunResult(
                isSuccess = false,
                errorMessage = "Missing required model(s): ${missing.joinToString(", ") { it.expectedFileName }}"
            )
        }

        val alphaSupport = probeVideoAlphaSupport()
        if (!alphaSupport.isSupported) {
            return@withContext CutoutRunResult(
                isSuccess = false,
                alphaVideoUnsupported = true,
                errorMessage = alphaSupport.detailMessage
            )
        }

        // Guard in case future Android / codec stack adds native alpha muxing
        onStatus("Alpha video encoder not implemented for ${alphaSupport.codecLabel}.", 0f)
        CutoutRunResult(
            isSuccess = false,
            alphaVideoUnsupported = true,
            errorMessage = alphaSupport.detailMessage
        )
    }

    private fun extractVideoFrame(
        context: Context,
        uri: Uri,
        timestampMs: Long,
        maxSide: Int
    ): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val raw = retriever.getFrameAtTime(
                timestampMs.coerceAtLeast(0L) * 1000L,
                MediaMetadataRetriever.OPTION_CLOSEST
            ) ?: retriever.getFrameAtTime(
                timestampMs.coerceAtLeast(0L) * 1000L,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC
            ) ?: return null

            if (maxSide <= 0 || (raw.width <= maxSide && raw.height <= maxSide)) {
                raw
            } else {
                val scale = maxSide.toFloat() / maxOf(raw.width, raw.height).toFloat()
                val nw = (raw.width * scale).toInt().coerceAtLeast(1)
                val nh = (raw.height * scale).toInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(raw, nw, nh, true)
                if (scaled !== raw) raw.recycle()
                scaled
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun decodeFullResolutionWithExif(context: Context, uri: Uri): Bitmap? {
        return decodeBoundedWithExif(context, uri, maxSide = 0)
    }

    private fun decodeBoundedWithExif(context: Context, uri: Uri, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        if (maxSide > 0) {
            while (maxOf(bounds.outWidth / sampleSize, bounds.outHeight / sampleSize) > maxSide * 2) {
                sampleSize *= 2
            }
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = false
        }
        var bitmap = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return null

        val orientation = runCatching {
            context.contentResolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            else -> {}
        }

        if (!matrix.isIdentity) {
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap) {
                bitmap.recycle()
                bitmap = rotated
            }
        }

        if (maxSide > 0 && maxOf(bitmap.width, bitmap.height) > maxSide) {
            val scale = maxSide.toFloat() / maxOf(bitmap.width, bitmap.height).toFloat()
            val nw = (bitmap.width * scale).toInt().coerceAtLeast(1)
            val nh = (bitmap.height * scale).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(bitmap, nw, nh, true)
            if (scaled !== bitmap) {
                bitmap.recycle()
                bitmap = scaled
            }
        }

        return if (bitmap.config == Bitmap.Config.ARGB_8888) {
            bitmap
        } else {
            val argb = bitmap.copy(Bitmap.Config.ARGB_8888, false)
            bitmap.recycle()
            argb
        }
    }

    private fun savePngToMediaStore(context: Context, file: File, displayName: String): Uri? {
        return runCatching {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/FrameScope")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { inp -> inp.copyTo(out) }
                out.flush()
            }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        }.getOrNull()
    }
}
