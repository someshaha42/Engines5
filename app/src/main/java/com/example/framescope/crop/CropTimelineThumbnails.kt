package com.example.framescope.crop

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

object CropTimelineThumbnails {

    suspend fun extractThumbnailStrip(
        context: Context,
        media: ImportedMediaInfo,
        count: Int = 18,
        targetHeightPx: Int = 92
    ): List<Bitmap> = withContext(Dispatchers.IO) {
        if (media.mediaType == CropMediaType.IMAGE) {
            val bmp = ImageCropProcessor.loadPreviewBitmap(
                context = context,
                media = media,
                maxDimension = 180
            )
            return@withContext if (bmp != null) listOf(bmp) else emptyList()
        }

        val durationMs = media.durationMs.coerceAtLeast(1L)
        val safeCount = count.coerceIn(4, 36)
        val retriever = MediaMetadataRetriever()
        val result = ArrayList<Bitmap>(safeCount)

        try {
            val pfd = runCatching {
                context.contentResolver.openFileDescriptor(media.uri, "r")
            }.getOrNull()
            if (pfd != null) {
                pfd.use {
                    retriever.setDataSource(it.fileDescriptor)
                }
            } else {
                retriever.setDataSource(context, media.uri)
            }

            val aspect = (media.displayWidth.toFloat() / media.displayHeight.toFloat().coerceAtLeast(1f))
                .coerceIn(0.35f, 3.0f)
            val dstH = targetHeightPx.coerceIn(48, 140)
            val dstW = (dstH * aspect).roundToInt().coerceIn(36, 260)

            for (i in 0 until safeCount) {
                coroutineContext.ensureActive()
                val frac = if (safeCount == 1) 0f else i.toFloat() / (safeCount - 1).toFloat()
                val timeUs = (frac * (durationMs - 10L).coerceAtLeast(0L) * 1_000L).toLong()
                val frame = runCatching {
                    retriever.getScaledFrameAtTime(
                        timeUs,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        dstW,
                        dstH
                    )
                }.getOrNull() ?: runCatching {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { raw ->
                        val scaled = Bitmap.createScaledBitmap(raw, dstW, dstH, true)
                        if (scaled !== raw) runCatching { raw.recycle() }
                        scaled
                    }
                }.getOrNull()

                if (frame != null) {
                    result.add(frame)
                }
            }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) {
                result.forEach { runCatching { it.recycle() } }
                throw t
            }
        } finally {
            runCatching { retriever.release() }
        }
        result
    }

    suspend fun extractSinglePreviewBitmap(
        context: Context,
        media: ImportedMediaInfo,
        timeMs: Long = 0L,
        maxDimension: Int = 720
    ): Bitmap? = withContext(Dispatchers.IO) {
        if (media.mediaType == CropMediaType.IMAGE) {
            return@withContext ImageCropProcessor.loadPreviewBitmap(
                context = context,
                media = media,
                maxDimension = maxDimension
            )
        }
        val retriever = MediaMetadataRetriever()
        try {
            val pfd = runCatching {
                context.contentResolver.openFileDescriptor(media.uri, "r")
            }.getOrNull()
            if (pfd != null) {
                pfd.use { retriever.setDataSource(it.fileDescriptor) }
            } else {
                retriever.setDataSource(context, media.uri)
            }
            val srcW = media.displayWidth.coerceAtLeast(1)
            val srcH = media.displayHeight.coerceAtLeast(1)
            val scale = (maxDimension.toFloat() / maxOf(srcW, srcH).toFloat()).coerceAtMost(1f)
            val dstW = (srcW * scale).roundToInt().coerceAtLeast(16)
            val dstH = (srcH * scale).roundToInt().coerceAtLeast(16)
            retriever.getScaledFrameAtTime(
                timeMs.coerceAtLeast(0L) * 1_000L,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                dstW,
                dstH
            )
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }
}
