package com.example.framescope.caption

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.view.Surface
import com.example.framescope.crop.CropExportState
import com.example.framescope.crop.CropMediaType
import com.example.framescope.crop.ImportedMediaInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import kotlin.coroutines.coroutineContext

/**
 * Exports animated captions rendered strictly on top of a SOLID #00FF00 GREEN SCREEN
 * background MP4 (never exports the original video frames underneath).
 * Remuxes the source video's audio track when available so timing stays perfectly synced.
 */
object CaptionGreenScreenExporter {

    private const val MIME_AVC = MediaFormat.MIMETYPE_VIDEO_AVC
    private const val DEFAULT_FPS = 30

    suspend fun exportGreenScreenCaptionVideo(
        context: Context,
        media: ImportedMediaInfo,
        segments: List<CaptionSegment>,
        config: CaptionConfig,
        outputWidth: Int,
        outputHeight: Int,
        targetBitrateBps: Int,
        includeOriginalAudio: Boolean = true,
        onProgress: (Float, String) -> Unit
    ): CropExportState = withContext(Dispatchers.IO) {
        val safeW = (outputWidth and 1.inv()).coerceIn(320, 1920)
        val safeH = (outputHeight and 1.inv()).coerceIn(320, 1920)
        val fps = media.fps.coerceIn(24, 60).let { if (it <= 0) DEFAULT_FPS else it }
        val durationMs = media.durationMs.coerceAtLeast(
            segments.maxOfOrNull { it.endMs } ?: 3_000L
        )
        val totalFrames = ((durationMs * fps) / 1000L).toInt().coerceAtLeast(1)

        val outDir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "FrameScopeCaptions")
            .apply { if (!exists()) mkdirs() }
        val fileName = "FrameScope_Caption_${System.currentTimeMillis()}.mp4"
        val outFile = File(outDir, fileName)

        var encoder: MediaCodec? = null
        var inputSurface: Surface? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var audioExtractor: MediaExtractor? = null
        var videoTrackIndex = -1
        var audioTrackIndex = -1

        try {
            onProgress(0.02f, "Preparing solid #00FF00 green screen encoder…")

            val codecName = selectBestAvcEncoder()
            val format = MediaFormat.createVideoFormat(MIME_AVC, safeW, safeH).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                )
                setInteger(MediaFormat.KEY_BIT_RATE, targetBitrateBps.coerceIn(1_500_000, 30_000_000))
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }

            encoder = if (codecName != null) {
                MediaCodec.createByCodecName(codecName)
            } else {
                MediaCodec.createEncoderByType(MIME_AVC)
            }
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = encoder.createInputSurface()
            encoder.start()

            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            // Optionally prepare source audio track for lossless remuxing
            var audioFormat: MediaFormat? = null
            var sourceAudioTrackIdx = -1
            if (includeOriginalAudio) {
                runCatching {
                    val ex = MediaExtractor()
                    ex.setDataSource(context, media.uri, null)
                    for (i in 0 until ex.trackCount) {
                        val fmt = ex.getTrackFormat(i)
                        val m = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                        if (m.startsWith("audio/mp4a-latm") || m == MediaFormat.MIMETYPE_AUDIO_AAC) {
                            sourceAudioTrackIdx = i
                            audioFormat = fmt
                            ex.selectTrack(i)
                            audioExtractor = ex
                            break
                        }
                    }
                    if (sourceAudioTrackIdx < 0) {
                        ex.release()
                    }
                }
            }

            val bufferInfo = MediaCodec.BufferInfo()
            val dstRect = Rect(0, 0, safeW, safeH)
            val reusableBitmap = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
            val bmpCanvas = Canvas(reusableBitmap)
            val textTypeface = CaptionFontManager.resolveTypefaceById(context, config.selectedFontId, isEmoji = false)
            val emojiTypeface = CaptionFontManager.resolveTypefaceById(context, config.selectedEmojiFontId, isEmoji = true)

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

            val frameDurationUs = 1_000_000L / fps
            for (frameIdx in 0 until totalFrames) {
                if (!coroutineContext.isActive) {
                    throw CancellationException("Green screen caption export cancelled.")
                }

                val positionMs = (frameIdx.toLong() * 1000L) / fps

                // Render ONLY solid #00FF00 background + animated caption (NO original video frames!)
                CaptionCanvasRenderer.drawFrame(
                    canvas = bmpCanvas,
                    width = safeW,
                    height = safeH,
                    segments = segments,
                    positionMs = positionMs,
                    config = config,
                    fillSolidGreenBackground = true,
                    drawBoundsGuide = false,
                    textTypeface = textTypeface,
                    emojiTypeface = emojiTypeface
                )

                val surfaceCanvas = inputSurface.lockCanvas(dstRect)
                try {
                    surfaceCanvas.drawBitmap(reusableBitmap, 0f, 0f, null)
                } finally {
                    inputSurface.unlockCanvasAndPost(surfaceCanvas)
                }

                drainEncoder(endOfStream = false)

                if (frameIdx % 3 == 0 || frameIdx == totalFrames - 1) {
                    val p = 0.05f + ((frameIdx + 1).toFloat() / totalFrames.toFloat()) * 0.85f
                    onProgress(p, "Rendering green screen captions (${frameIdx + 1}/$totalFrames)…")
                }
            }

            drainEncoder(endOfStream = true)
            reusableBitmap.recycle()

            // Remux original AAC audio track when present & enabled
            if (muxerStarted && audioTrackIndex >= 0 && audioExtractor != null) {
                onProgress(0.92f, "Syncing audio track…")
                val ex = audioExtractor!!
                val audioBuf = ByteBuffer.allocate(256 * 1024)
                val audioInfo = MediaCodec.BufferInfo()
                while (coroutineContext.isActive) {
                    val size = ex.readSampleData(audioBuf, 0)
                    if (size < 0) break
                    val ptsUs = ex.sampleTime
                    if (ptsUs > durationMs * 1000L) break
                    audioInfo.offset = 0
                    audioInfo.size = size
                    audioInfo.presentationTimeUs = ptsUs.coerceAtLeast(0L)
                    audioInfo.flags = ex.sampleFlags
                    muxer.writeSampleData(audioTrackIndex, audioBuf, audioInfo)
                    ex.advance()
                }
            }

            runCatching { muxer.stop() }
            runCatching { muxer.release() }
            muxer = null

            onProgress(0.97f, "Saving MP4 to Gallery…")
            val galleryUri = saveVideoToGallery(context, outFile, fileName)
            onProgress(1f, "100% Complete")

            CropExportState.Success(
                outputPath = outFile.absolutePath,
                fileName = fileName,
                savedToGallery = galleryUri != null,
                mediaType = CropMediaType.VIDEO,
                galleryUriString = galleryUri?.toString()
            )
        } catch (ce: CancellationException) {
            runCatching { outFile.delete() }
            throw ce
        } catch (t: Throwable) {
            runCatching { outFile.delete() }
            CropExportState.Error(t.message ?: "Failed to export green screen caption video.")
        } finally {
            runCatching { audioExtractor?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { inputSurface?.release() }
            runCatching {
                if (muxerStarted) muxer?.stop()
                muxer?.release()
            }
        }
    }

    private fun selectBestAvcEncoder(): String? {
        val infos = MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
        val avcEncoders = infos.filter { info ->
            info.isEncoder && info.supportedTypes.any { it.equals(MIME_AVC, ignoreCase = true) }
        }
        val hw = avcEncoders.firstOrNull { info ->
            info.isHardwareAccelerated &&
                runCatching {
                    info.getCapabilitiesForType(MIME_AVC).colorFormats
                        .contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                }.getOrDefault(false)
        }
        if (hw != null) return hw.name
        return avcEncoders.firstOrNull { info ->
            runCatching {
                info.getCapabilitiesForType(MIME_AVC).colorFormats
                    .contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            }.getOrDefault(false)
        }?.name
    }

    private fun saveVideoToGallery(context: Context, file: File, displayName: String): Uri? {
        return runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/FrameScope")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(file).use { input ->
                    input.copyTo(out, bufferSize = 256 * 1024)
                }
            }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        }.getOrNull()
    }
}
