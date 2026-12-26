package com.example.framescope.cutout

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Rect
import android.media.ExifInterface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.view.Surface
import com.example.framescope.crop.ImportedMediaInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.ArrayDeque
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Result of running the Cutout pipeline directly into a workspace file so it loads
 * straight into the top Crop Mode preview canvas and exports through the existing
 * Export button (image -> image, video -> video).
 */
data class CutoutWorkspaceResult(
    val isSuccess: Boolean,
    val outputFile: File? = null,
    val previewBitmap: Bitmap? = null,
    val delegateUsed: CutoutDelegateKind? = null,
    val errorMessage: String? = null
)

/**
 * Processes photos and videos with native MediaPipe `ImageSegmenter` and outputs
 * directly onto a solid opaque background (`0xFF00FF00`) into workspace files:
 * - Photos -> full-resolution PNG loaded straight back into the Crop workspace canvas.
 * - Videos -> frame-by-frame H.264 MP4 preserving original timing, duration, and audio track,
 *             loaded straight back into the Crop workspace canvas.
 */
object CutoutMediaProcessor {

    private const val MIME_AVC = MediaFormat.MIMETYPE_VIDEO_AVC
    private const val DEFAULT_FPS = 30
    private const val MAX_VIDEO_DIM = 1280

    private fun workspaceDir(context: Context): File {
        return File(context.cacheDir, "cutout_workspace").apply {
            if (!exists()) mkdirs()
        }
    }

    /**
     * Loads the source image at full resolution (respecting EXIF orientation, never overwriting source),
     * runs MediaPipe cutout, composites onto the cutout background, and saves a lossless PNG
     * ready to display directly in the top Crop Mode workspace canvas.
     */
    suspend fun processImageCutoutToFile(
        context: Context,
        sourceUri: Uri,
        mode: CutoutSelectionMode,
        snapshot: CutoutModelSnapshot,
        edgeSmoothing: Float,
        onStatus: (String, Float) -> Unit
    ): CutoutWorkspaceResult = withContext(Dispatchers.Default) {
        try {
            val missing = snapshot.missingFor(mode)
            if (missing.isNotEmpty()) {
                return@withContext CutoutWorkspaceResult(
                    isSuccess = false,
                    errorMessage = "Missing: ${missing.joinToString(", ") { it.expectedFileName }}"
                )
            }

            onStatus("Loading image…", 0.12f)
            val originalBitmap = decodeFullResolutionWithExif(context, sourceUri)
                ?: return@withContext CutoutWorkspaceResult(
                    isSuccess = false,
                    errorMessage = "Unable to decode selected image."
                )

            var cutoutBitmap: Bitmap? = null
            try {
                onStatus("Processing cutout…", 0.42f)
                val seg = CutoutSegmenterEngine.segmentImage(
                    context = context,
                    mode = mode,
                    snapshot = snapshot,
                    sourceBitmap = originalBitmap,
                    edgeSmoothing = edgeSmoothing
                )

                onStatus("Applying cutout…", 0.72f)
                cutoutBitmap = CutoutMaskProcessor.applyMaskTransparentRgba(originalBitmap, seg.mask)

                onStatus("Updating preview…", 0.90f)
                val outFile = File(workspaceDir(context), "cutout_${System.currentTimeMillis()}.png")
                FileOutputStream(outFile).use { fos ->
                    cutoutBitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
                    fos.flush()
                }

                val previewBmp = downscaleCopyIfNeeded(cutoutBitmap, maxSide = 1600)
                onStatus("Ready", 1f)
                CutoutWorkspaceResult(
                    isSuccess = true,
                    outputFile = outFile,
                    previewBitmap = previewBmp,
                    delegateUsed = seg.delegateUsed
                )
            } finally {
                if (cutoutBitmap != null && !cutoutBitmap.isRecycled) cutoutBitmap.recycle()
                if (!originalBitmap.isRecycled) originalBitmap.recycle()
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            CutoutWorkspaceResult(
                isSuccess = false,
                errorMessage = t.message ?: "Cutout processing failed."
            )
        }
    }

    /**
     * Processes a video frame-by-frame with MediaPipe `RunningMode.VIDEO` + temporal EMA smoothing,
     * composites each frame over the cutout background, encodes to MP4 via `MediaCodec` + `MediaMuxer`
     * preserving original duration, timestamps, and audio track, and writes directly to a workspace MP4
     * loaded back into the top Crop Mode preview canvas.
     */
    suspend fun processVideoCutoutToFile(
        context: Context,
        media: ImportedMediaInfo,
        mode: CutoutSelectionMode,
        snapshot: CutoutModelSnapshot,
        edgeSmoothing: Float,
        temporalStability: Float,
        onStatus: (String, Float) -> Unit
    ): CutoutWorkspaceResult = withContext(Dispatchers.Default) {
        val missing = snapshot.missingFor(mode)
        if (missing.isNotEmpty()) {
            return@withContext CutoutWorkspaceResult(
                isSuccess = false,
                errorMessage = "Missing: ${missing.joinToString(", ") { it.expectedFileName }}"
            )
        }

        val durationMs = media.durationMs.coerceAtLeast(100L)
        val sourceFps = media.fps.let { if (it in 10..60) it else DEFAULT_FPS }
        val targetFps = sourceFps.coerceIn(15, 30)
        val totalFrames = ((durationMs * targetFps) / 1000L).toInt().coerceAtLeast(1)

        val srcW = media.displayWidth.coerceAtLeast(2)
        val srcH = media.displayHeight.coerceAtLeast(2)
        val maxSrcDim = max(srcW, srcH)
        val scale = if (maxSrcDim > MAX_VIDEO_DIM) MAX_VIDEO_DIM.toFloat() / maxSrcDim.toFloat() else 1f
        val outW = ((srcW * scale).roundToInt() and 1.inv()).coerceIn(64, MAX_VIDEO_DIM)
        val outH = ((srcH * scale).roundToInt() and 1.inv()).coerceIn(64, MAX_VIDEO_DIM)
        val bitrateBps = (media.originalBitrateBps?.toInt() ?: estimateBitrate(outW, outH, targetFps))
            .coerceIn(2_000_000, 20_000_000)

        val outFile = File(workspaceDir(context), "cutout_${System.currentTimeMillis()}.mp4")
        var retriever: MediaMetadataRetriever? = null
        var encoder: MediaCodec? = null
        var inputSurface: Surface? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var audioExtractor: MediaExtractor? = null
        var videoTrackIndex = -1
        var audioTrackIndex = -1
        var usedDelegate: CutoutDelegateKind? = null

        try {
            onStatus("Preparing video cutout…", 0.03f)
            CutoutSegmenterEngine.resetVideoSegmenters()

            retriever = MediaMetadataRetriever().apply {
                setDataSource(context, media.uri)
            }

            val codecName = selectBestAvcEncoder()
            val videoFormat = MediaFormat.createVideoFormat(MIME_AVC, outW, outH).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
                setInteger(MediaFormat.KEY_FRAME_RATE, targetFps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }

            encoder = if (codecName != null) {
                MediaCodec.createByCodecName(codecName)
            } else {
                MediaCodec.createEncoderByType(MIME_AVC)
            }
            encoder.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = encoder.createInputSurface()
            encoder.start()

            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            var audioFormat: MediaFormat? = null
            runCatching {
                val ex = MediaExtractor()
                ex.setDataSource(context, media.uri, null)
                for (i in 0 until ex.trackCount) {
                    val fmt = ex.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith("audio/mp4a-latm") || mime == MediaFormat.MIMETYPE_AUDIO_AAC) {
                        audioFormat = fmt
                        ex.selectTrack(i)
                        audioExtractor = ex
                        break
                    }
                }
                if (audioFormat == null) ex.release()
            }

            val bufferInfo = MediaCodec.BufferInfo()
            val dstRect = Rect(0, 0, outW, outH)
            val ptsQueue = ArrayDeque<Long>()
            val frameDurationUs = 1_000_000L / targetFps
            var lastWrittenPtsUs = -1L

            val activeMuxer = muxer
            fun drainEncoder(endOfStream: Boolean) {
                if (endOfStream) {
                    encoder.signalEndOfInputStream()
                }
                while (true) {
                    val status = encoder.dequeueOutputBuffer(bufferInfo, if (endOfStream) 10_000L else 0L)
                    when {
                        status == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!endOfStream) break
                        }
                        status == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (!muxerStarted) {
                                videoTrackIndex = activeMuxer.addTrack(encoder.outputFormat)
                                if (audioFormat != null) {
                                    audioTrackIndex = runCatching { activeMuxer.addTrack(audioFormat!!) }.getOrDefault(-1)
                                }
                                activeMuxer.start()
                                muxerStarted = true
                            }
                        }
                        status >= 0 -> {
                            val encoded = encoder.getOutputBuffer(status)
                            if (encoded != null && bufferInfo.size > 0 && muxerStarted) {
                                if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                                    encoded.position(bufferInfo.offset)
                                    encoded.limit(bufferInfo.offset + bufferInfo.size)
                                    val queuedPts = if (ptsQueue.isNotEmpty()) {
                                        ptsQueue.removeFirst()
                                    } else {
                                        (lastWrittenPtsUs + frameDurationUs).coerceAtLeast(0L)
                                    }
                                    val monotonicPts = if (queuedPts <= lastWrittenPtsUs) {
                                        lastWrittenPtsUs + 1_000L
                                    } else {
                                        queuedPts
                                    }
                                    bufferInfo.presentationTimeUs = monotonicPts
                                    lastWrittenPtsUs = monotonicPts
                                    activeMuxer.writeSampleData(videoTrackIndex, encoded, bufferInfo)
                                }
                            }
                            encoder.releaseOutputBuffer(status, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                break
                            }
                        }
                    }
                }
            }

            var previousMask: FloatMask? = null
            var lastValidCutout: Bitmap? = null

            for (frameIdx in 0 until totalFrames) {
                if (!coroutineContext.isActive) {
                    throw CancellationException("Cutout cancelled.")
                }

                val timestampMs = ((frameIdx.toLong() * durationMs) / totalFrames.toLong()).coerceIn(0L, durationMs)
                val timestampUs = timestampMs * 1_000L
                val rawFrame = runCatching {
                    retriever.getFrameAtTime(timestampUs, MediaMetadataRetriever.OPTION_CLOSEST)
                        ?: retriever.getFrameAtTime(timestampUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }.getOrNull()

                val frameToDraw: Bitmap
                if (rawFrame != null) {
                    val sizedFrame = if (rawFrame.width == outW && rawFrame.height == outH) {
                        rawFrame
                    } else {
                        val scaled = Bitmap.createScaledBitmap(rawFrame, outW, outH, true)
                        if (scaled !== rawFrame) rawFrame.recycle()
                        scaled
                    }
                    try {
                        val seg = CutoutSegmenterEngine.segmentVideoFrame(
                            context = context,
                            mode = mode,
                            snapshot = snapshot,
                            frameBitmap = sizedFrame,
                            timestampMs = timestampMs,
                            previousMask = previousMask,
                            edgeSmoothing = edgeSmoothing,
                            temporalStability = temporalStability
                        )
                        usedDelegate = seg.delegateUsed
                        previousMask = seg.mask
                        val greenFrame = CutoutMaskProcessor.applyMaskSolidGreen(sizedFrame, seg.mask)
                        if (lastValidCutout != null && lastValidCutout !== greenFrame && !lastValidCutout.isRecycled) {
                            lastValidCutout.recycle()
                        }
                        lastValidCutout = greenFrame
                        frameToDraw = greenFrame
                    } finally {
                        if (!sizedFrame.isRecycled) sizedFrame.recycle()
                    }
                } else if (lastValidCutout != null && !lastValidCutout.isRecycled) {
                    frameToDraw = lastValidCutout
                } else {
                    continue
                }

                ptsQueue.addLast(timestampUs)
                val surfaceCanvas = inputSurface.lockCanvas(dstRect)
                try {
                    surfaceCanvas.drawBitmap(frameToDraw, null, dstRect, null)
                } finally {
                    inputSurface.unlockCanvasAndPost(surfaceCanvas)
                }

                drainEncoder(endOfStream = false)

                if (frameIdx % 2 == 0 || frameIdx == totalFrames - 1) {
                    val prog = 0.05f + ((frameIdx + 1).toFloat() / totalFrames.toFloat()) * 0.85f
                    onStatus("Processing video (${frameIdx + 1}/$totalFrames)…", prog)
                }
            }

            if (lastValidCutout != null && !lastValidCutout.isRecycled) {
                lastValidCutout.recycle()
                lastValidCutout = null
            }

            drainEncoder(endOfStream = true)

            if (muxerStarted && audioTrackIndex >= 0 && audioExtractor != null) {
                onStatus("Syncing audio…", 0.94f)
                val ex = audioExtractor!!
                val audioBuf = ByteBuffer.allocate(256 * 1024)
                val audioInfo = MediaCodec.BufferInfo()
                while (coroutineContext.isActive) {
                    val size = ex.readSampleData(audioBuf, 0)
                    if (size < 0) break
                    val ptsUs = ex.sampleTime
                    if (ptsUs > durationMs * 1_000L + 50_000L) break
                    audioInfo.offset = 0
                    audioInfo.size = size
                    audioInfo.presentationTimeUs = ptsUs.coerceAtLeast(0L)
                    audioInfo.flags = ex.sampleFlags
                    muxer.writeSampleData(audioTrackIndex, audioBuf, audioInfo)
                    ex.advance()
                }
            }

            if (muxerStarted) {
                runCatching { muxer.stop() }
            }
            runCatching { muxer.release() }
            muxer = null

            onStatus("Ready", 1f)
            CutoutWorkspaceResult(
                isSuccess = true,
                outputFile = outFile,
                previewBitmap = null,
                delegateUsed = usedDelegate
            )
        } catch (ce: CancellationException) {
            runCatching { outFile.delete() }
            throw ce
        } catch (t: Throwable) {
            runCatching { outFile.delete() }
            CutoutWorkspaceResult(
                isSuccess = false,
                errorMessage = t.message ?: "Video cutout processing failed."
            )
        } finally {
            runCatching { retriever?.release() }
            runCatching { audioExtractor?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { inputSurface?.release() }
            runCatching { if (muxerStarted) muxer?.stop() }
            runCatching { muxer?.release() }
        }
    }

    private fun selectBestAvcEncoder(): String? {
        return runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .firstOrNull { info ->
                    info.isEncoder && info.supportedTypes.any { it.equals(MIME_AVC, ignoreCase = true) }
                }?.name
        }.getOrNull()
    }

    private fun estimateBitrate(width: Int, height: Int, fps: Int): Int {
        val pixels = width.toLong() * height.toLong()
        return ((pixels * fps * 0.14).toLong()).coerceIn(2_500_000L, 18_000_000L).toInt()
    }

    private fun downscaleCopyIfNeeded(source: Bitmap, maxSide: Int): Bitmap {
        val longest = max(source.width, source.height)
        if (longest <= maxSide) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
        }
        val scale = maxSide.toFloat() / longest.toFloat()
        val nw = (source.width * scale).roundToInt().coerceAtLeast(1)
        val nh = (source.height * scale).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, nw, nh, true)
    }

    private fun decodeFullResolutionWithExif(context: Context, uri: Uri): Bitmap? {
        val decodeOpts = BitmapFactory.Options().apply {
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

        return if (bitmap.config == Bitmap.Config.ARGB_8888) {
            bitmap
        } else {
            val argb = bitmap.copy(Bitmap.Config.ARGB_8888, false)
            bitmap.recycle()
            argb
        }
    }
}
