package com.example.framescope.crop

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.os.Environment
import android.provider.MediaStore
import com.example.framescope.greenscreen.GreenScreenConfig
import com.example.framescope.greenscreen.GreenScreenProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

object ImageCropProcessor {

    suspend fun loadPreviewBitmap(
        context: Context,
        media: ImportedMediaInfo,
        maxDimension: Int = 2048
    ): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val source = ImageDecoder.createSource(context.contentResolver, media.uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_DEFAULT
                decoder.isMutableRequired = false
                val w = info.size.width
                val h = info.size.height
                val maxSide = maxOf(w, h)
                if (maxSide > maxDimension && maxDimension > 0) {
                    val scale = maxDimension.toFloat() / maxSide.toFloat()
                    decoder.setTargetSize(
                        (w * scale).roundToInt().coerceAtLeast(1),
                        (h * scale).roundToInt().coerceAtLeast(1)
                    )
                }
            }
        }.getOrElse {
            decodeWithBitmapFactory(context, media.uri, maxDimension)
        }
    }

    suspend fun exportCroppedImage(
        context: Context,
        media: ImportedMediaInfo,
        cropRect: NormalizedCropRect,
        formatOption: ImageExportFormatOption,
        pipOverlays: List<PipExportSpec> = emptyList(),
        timelinePositionMs: Long = 0L,
        greenScreenConfig: GreenScreenConfig? = null,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): CropExportState = withContext(Dispatchers.IO) {
        var croppedBitmap: Bitmap? = null
        var compositedBitmap: Bitmap? = null
        var processedBitmap: Bitmap? = null
        var finalBitmap: Bitmap? = null
        var outFile: File? = null

        try {
            coroutineContext.ensureActive()
            onProgress(0.10f, "Decoding image…")
            croppedBitmap = decodeCroppedBitmapFast(context, media.uri, cropRect)
                ?: return@withContext CropExportState.Error("Unable to decode the selected image.")

            coroutineContext.ensureActive()
            onProgress(0.45f, "Cropping image…")

            val outW = croppedBitmap.width.coerceAtLeast(1)
            val outH = croppedBitmap.height.coerceAtLeast(1)

            compositedBitmap = if (pipOverlays.isNotEmpty()) {
                compositePipOverlaysOntoBitmap(
                    context = context,
                    baseBitmap = croppedBitmap,
                    pipOverlays = pipOverlays,
                    timelinePositionMs = timelinePositionMs
                )
            } else {
                croppedBitmap
            }

            processedBitmap = if (greenScreenConfig != null) {
                coroutineContext.ensureActive()
                onProgress(0.58f, "Applying green screen…")
                GreenScreenProcessor.applyGreenScreenToBitmap(compositedBitmap, greenScreenConfig)
            } else {
                compositedBitmap
            }

            val outputSpec = resolveCompressSpec(formatOption, processedBitmap.hasAlpha())
            outFile = CropExportsRepository(context).createImageExportFile(outputSpec.extension)

            finalBitmap = if (!outputSpec.supportsAlpha && processedBitmap.hasAlpha()) {
                val targetColorSpace = processedBitmap.colorSpace
                    ?: android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
                val opaque = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888, false, targetColorSpace)
                val canvas = Canvas(opaque)
                canvas.drawColor(if (greenScreenConfig != null) GreenScreenConfig.PURE_GREEN_ARGB else Color.BLACK)
                canvas.drawBitmap(processedBitmap, 0f, 0f, null)
                opaque
            } else {
                processedBitmap
            }

            coroutineContext.ensureActive()
            onProgress(0.75f, "Encoding image…")
            BufferedOutputStream(FileOutputStream(outFile), 256 * 1024).use { bos ->
                val ok = finalBitmap.compress(outputSpec.compressFormat, outputSpec.quality, bos)
                if (!ok) {
                    runCatching { outFile?.delete() }
                    return@withContext CropExportState.Error("Image encoder failed for ${outputSpec.extension.uppercase(Locale.US)}.")
                }
            }

            coroutineContext.ensureActive()
            onProgress(0.92f, "Saving to gallery…")
            val galleryUri = exportImageToMediaStore(
                context = context,
                file = outFile,
                mimeType = outputSpec.mimeType
            )

            CropExportState.Success(
                outputPath = outFile.absolutePath,
                fileName = outFile.name,
                savedToGallery = galleryUri != null,
                mediaType = CropMediaType.IMAGE,
                galleryUriString = galleryUri
            )
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) {
                runCatching { outFile?.delete() }
                throw t
            }
            runCatching { outFile?.delete() }
            CropExportState.Error(t.message ?: "Failed to crop and export image.")
        } finally {
            if (finalBitmap != null && finalBitmap !== processedBitmap && finalBitmap !== compositedBitmap && finalBitmap !== croppedBitmap) {
                runCatching { finalBitmap.recycle() }
            }
            if (processedBitmap != null && processedBitmap !== compositedBitmap && processedBitmap !== croppedBitmap) {
                runCatching { processedBitmap.recycle() }
            }
            if (compositedBitmap != null && compositedBitmap !== croppedBitmap) {
                runCatching { compositedBitmap.recycle() }
            }
            runCatching { croppedBitmap?.recycle() }
        }
    }

    private fun compositePipOverlaysOntoBitmap(
        context: Context,
        baseBitmap: Bitmap,
        pipOverlays: List<PipExportSpec>,
        timelinePositionMs: Long
    ): Bitmap {
        val baseMutable = if (baseBitmap.isMutable && baseBitmap.config == Bitmap.Config.ARGB_8888) {
            baseBitmap
        } else {
            baseBitmap.copy(Bitmap.Config.ARGB_8888, true)
        }
        val outW = baseMutable.width.toFloat().coerceAtLeast(1f)
        val outH = baseMutable.height.toFloat().coerceAtLeast(1f)
        val canvas = Canvas(baseMutable)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        for (pip in pipOverlays) {
            val totalDurMs = pip.segments.sumOf { it.durationMs }.coerceAtLeast(1L)
            val relMs = timelinePositionMs - pip.timelineStartMs
            val isVisibleAtPlayhead = if (pip.segments.isEmpty()) {
                true
            } else {
                relMs in 0L..totalDurMs
            }
            if (!isVisibleAtPlayhead) continue

            val pipBitmap = if (pip.mediaType == CropMediaType.IMAGE) {
                decodeCroppedBitmapFast(context, pip.uri, pip.cropRect)
            } else {
                val sourceMs = resolveSegmentSourceMs(pip.segments, relMs.coerceAtLeast(0L))
                extractCroppedVideoFrame(context, pip.uri, sourceMs, pip.cropRect)
            } ?: continue

            try {
                val pipCropAspect = ((pip.cropRect.widthFraction * pip.displayWidth) /
                    (pip.cropRect.heightFraction * pip.displayHeight).coerceAtLeast(1f))
                    .coerceIn(0.05f, 20f)
                val boxW = (pip.boxWidthFraction.coerceIn(0.05f, 1.5f) * outW).coerceAtLeast(2f)
                val boxH = (boxW / pipCropAspect).coerceAtLeast(2f)
                val cx = pip.boxCenterX * outW
                val cy = pip.boxCenterY * outH
                val dstRect = RectF(cx - boxW * 0.5f, cy - boxH * 0.5f, cx + boxW * 0.5f, cy + boxH * 0.5f)
                paint.alpha = (pip.opacity.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
                canvas.drawBitmap(pipBitmap, null, dstRect, paint)
            } finally {
                runCatching { pipBitmap.recycle() }
            }
        }
        return baseMutable
    }

    private fun resolveSegmentSourceMs(segments: List<TimelineSegment>, relMs: Long): Long {
        if (segments.isEmpty()) return relMs.coerceAtLeast(0L)
        var acc = 0L
        for (seg in segments) {
            val dur = seg.durationMs
            if (relMs <= acc + dur) {
                return (seg.sourceStartMs + (relMs - acc)).coerceIn(seg.sourceStartMs, seg.sourceEndMs)
            }
            acc += dur
        }
        return segments.last().sourceEndMs
    }

    private fun extractCroppedVideoFrame(
        context: Context,
        uri: android.net.Uri,
        sourceMs: Long,
        cropRect: NormalizedCropRect
    ): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            val pfd = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
            if (pfd != null) {
                pfd.use { retriever.setDataSource(it.fileDescriptor) }
            } else {
                retriever.setDataSource(context, uri)
            }
            val raw = retriever.getFrameAtTime(sourceMs * 1_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return null
            val isFullCrop = cropRect.left <= 0.001f &&
                cropRect.top <= 0.001f &&
                cropRect.right >= 0.999f &&
                cropRect.bottom >= 0.999f
            if (isFullCrop) return raw
            val w = raw.width
            val h = raw.height
            val l = (cropRect.left * w).roundToInt().coerceIn(0, w - 1)
            val t = (cropRect.top * h).roundToInt().coerceIn(0, h - 1)
            val r = (cropRect.right * w).roundToInt().coerceIn(l + 1, w)
            val b = (cropRect.bottom * h).roundToInt().coerceIn(t + 1, h)
            val sub = Bitmap.createBitmap(raw, l, t, (r - l).coerceAtLeast(1), (b - t).coerceAtLeast(1))
            if (sub !== raw) runCatching { raw.recycle() }
            sub
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun decodeCroppedBitmapFast(
        context: Context,
        uri: android.net.Uri,
        cropRect: NormalizedCropRect
    ): Bitmap? {
        val resolver = context.contentResolver
        val isFullCrop = cropRect.left <= 0.001f &&
            cropRect.top <= 0.001f &&
            cropRect.right >= 0.999f &&
            cropRect.bottom >= 0.999f

        // 1. Primary single-open native path: ImageDecoder handles crop rect + orientation directly in one pass
        val decoderCropped = runCatching {
            val source = ImageDecoder.createSource(resolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = false
                if (!isFullCrop) {
                    val srcW = info.size.width
                    val srcH = info.size.height
                    if (srcW > 0 && srcH > 0) {
                        val leftPx = (cropRect.left * srcW).roundToInt().coerceIn(0, srcW - 1)
                        val topPx = (cropRect.top * srcH).roundToInt().coerceIn(0, srcH - 1)
                        val rightPx = (cropRect.right * srcW).roundToInt().coerceIn(leftPx + 1, srcW)
                        val bottomPx = (cropRect.bottom * srcH).roundToInt().coerceIn(topPx + 1, srcH)
                        decoder.crop = Rect(leftPx, topPx, rightPx, bottomPx)
                    }
                }
            }
        }.getOrNull()
        if (decoderCropped != null) return decoderCropped

        // 2. Fallback region decode for streams ImageDecoder did not accept directly
        if (!isFullCrop) {
            val orientation = resolver.openInputStream(uri)?.use { input ->
                runCatching {
                    ExifInterface(input).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL

            if (orientation == ExifInterface.ORIENTATION_NORMAL ||
                orientation == ExifInterface.ORIENTATION_UNDEFINED
            ) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                    val leftPx = (cropRect.left * bounds.outWidth).roundToInt().coerceIn(0, bounds.outWidth - 1)
                    val topPx = (cropRect.top * bounds.outHeight).roundToInt().coerceIn(0, bounds.outHeight - 1)
                    val rightPx = (cropRect.right * bounds.outWidth).roundToInt().coerceIn(leftPx + 1, bounds.outWidth)
                    val bottomPx = (cropRect.bottom * bounds.outHeight).roundToInt().coerceIn(topPx + 1, bounds.outHeight)
                    val regionBitmap = runCatching {
                        resolver.openInputStream(uri)?.use { stream ->
                            val regionDecoder = BitmapRegionDecoder.newInstance(stream, false)
                            try {
                                regionDecoder?.decodeRegion(
                                    Rect(leftPx, topPx, rightPx, bottomPx),
                                    BitmapFactory.Options().apply {
                                        inPreferredConfig = Bitmap.Config.ARGB_8888
                                    }
                                )
                            } finally {
                                regionDecoder?.recycle()
                            }
                        }
                    }.getOrNull()
                    if (regionBitmap != null) return regionBitmap
                }
            }
        }

        // 3. Safe fallback: full decode + sub-bitmap crop
        val sourceBitmap = decodeFullResolutionBitmap(context, uri) ?: return null
        return try {
            val srcW = sourceBitmap.width
            val srcH = sourceBitmap.height
            val leftPx = (cropRect.left * srcW).roundToInt().coerceIn(0, srcW - 1)
            val topPx = (cropRect.top * srcH).roundToInt().coerceIn(0, srcH - 1)
            val rightPx = (cropRect.right * srcW).roundToInt().coerceIn(leftPx + 1, srcW)
            val bottomPx = (cropRect.bottom * srcH).roundToInt().coerceIn(topPx + 1, srcH)
            val outW = (rightPx - leftPx).coerceIn(1, srcW)
            val outH = (bottomPx - topPx).coerceIn(1, srcH)
            val sub = Bitmap.createBitmap(sourceBitmap, leftPx, topPx, outW, outH)
            if (sub !== sourceBitmap) {
                runCatching { sourceBitmap.recycle() }
            }
            sub
        } catch (t: Throwable) {
            runCatching { sourceBitmap.recycle() }
            throw t
        }
    }

    private fun decodeFullResolutionBitmap(context: Context, uri: android.net.Uri): Bitmap? {
        val direct = try {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = false
            }
        } catch (_: Throwable) {
            null
        }
        if (direct != null) return direct

        return runCatching {
            decodeWithBitmapFactory(context, uri, maxDimension = 0)
        }.getOrNull()
    }

    private fun decodeWithBitmapFactory(
        context: Context,
        uri: android.net.Uri,
        maxDimension: Int
    ): Bitmap? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }

        var sampleSize = 1
        if (maxDimension > 0 && bounds.outWidth > 0 && bounds.outHeight > 0) {
            var halfW = bounds.outWidth / 2
            var halfH = bounds.outHeight / 2
            while (halfW / sampleSize >= maxDimension && halfH / sampleSize >= maxDimension) {
                sampleSize *= 2
            }
        }

        var raw: Bitmap? = null
        var attemptSample = sampleSize
        repeat(4) {
            if (raw != null) return@repeat
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = attemptSample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            raw = try {
                resolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, decodeOpts)
                }
            } catch (_: OutOfMemoryError) {
                attemptSample *= 2
                null
            }
        }
        val decoded = raw ?: return null

        val orientation = resolver.openInputStream(uri)?.use { input ->
            runCatching {
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        } ?: ExifInterface.ORIENTATION_NORMAL

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return decoded
        }

        return runCatching {
            val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            if (rotated !== decoded) decoded.recycle()
            rotated
        }.getOrDefault(decoded)
    }

    private data class CompressSpec(
        val compressFormat: Bitmap.CompressFormat,
        val quality: Int,
        val extension: String,
        val mimeType: String,
        val supportsAlpha: Boolean
    )

    private fun resolveCompressSpec(
        option: ImageExportFormatOption,
        sourceHasAlpha: Boolean
    ): CompressSpec {
        return when (option.id) {
            ImageExportFormatId.PNG -> CompressSpec(
                compressFormat = Bitmap.CompressFormat.PNG,
                quality = 100,
                extension = "png",
                mimeType = "image/png",
                supportsAlpha = true
            )
            ImageExportFormatId.JPG -> CompressSpec(
                compressFormat = Bitmap.CompressFormat.JPEG,
                quality = 100,
                extension = "jpg",
                mimeType = "image/jpeg",
                supportsAlpha = false
            )
            ImageExportFormatId.ORIGINAL -> {
                when (option.extension.lowercase(Locale.US)) {
                    "jpg", "jpeg" -> CompressSpec(
                        compressFormat = Bitmap.CompressFormat.JPEG,
                        quality = 100,
                        extension = option.extension,
                        mimeType = "image/jpeg",
                        supportsAlpha = false
                    )
                    "webp" -> CompressSpec(
                        compressFormat = Bitmap.CompressFormat.WEBP_LOSSLESS,
                        quality = 0,
                        extension = "webp",
                        mimeType = "image/webp",
                        supportsAlpha = true
                    )
                    else -> CompressSpec(
                        compressFormat = Bitmap.CompressFormat.PNG,
                        quality = 100,
                        extension = "png",
                        mimeType = "image/png",
                        supportsAlpha = true
                    )
                }
            }
        }
    }


    private fun exportImageToMediaStore(
        context: Context,
        file: File,
        mimeType: String
    ): String? {
        if (!file.exists() || file.length() <= 0L) return null
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Images.Media.MIME_TYPE, mimeType)
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/FrameScope")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { input -> input.copyTo(out, bufferSize = 512 * 1024) }
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            uri.toString()
        } catch (_: Throwable) {
            resolver.delete(uri, null, null)
            null
        }
    }
}
