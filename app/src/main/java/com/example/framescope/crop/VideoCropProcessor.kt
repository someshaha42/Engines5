package com.example.framescope.crop

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.opengl.Matrix
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.MediaStore
import android.view.Surface
import com.example.framescope.greenscreen.GreenScreenBlendMode
import com.example.framescope.greenscreen.GreenScreenConfig
import com.example.framescope.greenscreen.GreenScreenProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.roundToInt

object VideoCropProcessor {

    private const val MIN_SAFE_ENCODER_BITRATE_BPS = 250_000
    private const val PROGRESS_UPDATE_INTERVAL_MS = 100L
    private const val DEFAULT_ENCODER_FRAME_RATE = 30
    private const val UNIFORM_KEY_FRAME_INTERVAL_SEC = 2
    private const val CONDITION_WAIT_MS = 150L
    private const val MAX_LOW_RES_SW_PIXELS = 360 * 360

    private val cachedCodecInfos: Array<MediaCodecInfo> by lazy {
        MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
    }

    // Session cache of verified operating-rate/profile choices per codec so repeated exports start in 1 attempt
    private val verifiedDecoderRateCache = ConcurrentHashMap<String, Int>()
    private val verifiedEncoderAttemptCache = ConcurrentHashMap<String, Int>()

    private data class SelectedVideoEncoder(
        val codecName: String?,
        val mimeType: String,
        val isHardware: Boolean,
        val isSoftwareOnly: Boolean,
        val width: Int,
        val height: Int,
        val frameRate: Int,
        val bitrateBps: Int,
        val bitrateMode: Int?,
        val preferredComplexity: Int?,
        val preferredOperatingRate: Int?,
        val highQualityMode: Boolean = false
    )

    private data class DecodedFrameSlot(
        val index: Int,
        val ptsUs: Long,
        val doRender: Boolean,
        val isEos: Boolean
    )

    private data class DecoderCandidate(
        val codecName: String,
        val overrideMime: String?,
        val preferredOperatingRate: Int?,
        val isHardware: Boolean
    )

    suspend fun exportCroppedVideo(
        context: Context,
        media: ImportedMediaInfo,
        cropRect: NormalizedCropRect,
        formatOption: VideoExportFormatOption,
        targetBitrateBps: Int,
        trimStartMs: Long = 0L,
        trimEndMs: Long = media.durationMs,
        allowLosslessPassthrough: Boolean = false,
        mainSegments: List<TimelineSegment> = emptyList(),
        mainVolume: Float = 1f,
        pipOverlays: List<PipExportSpec> = emptyList(),
        greenScreenConfig: GreenScreenConfig? = null,
        destinationFile: File? = null,
        highQualityMode: Boolean = false,
        onProgress: (Float, String) -> Unit
    ): CropExportState = withContext(Dispatchers.IO) {
        var outFile: File? = null

        var videoPfd: ParcelFileDescriptor? = null
        var audioPfd: ParcelFileDescriptor? = null
        val videoExtractor = MediaExtractor()
        var audioExtractor: MediaExtractor? = null
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var surfaceTexture: SurfaceTexture? = null
        var decoderSurface: Surface? = null
        var encoderInputSurface: Surface? = null
        var frameThread: HandlerThread? = null
        var decoderCallbackThread: HandlerThread? = null
        var encoderCallbackThread: HandlerThread? = null
        var glContext: EglCropSurface? = null

        var muxerStarted = false
        val originalThreadPriority = runCatching {
            Process.getThreadPriority(Process.myTid())
        }.getOrNull()

        try {
            runCatching {
                Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
            }
            onProgress(0.02f, "Preparing encoder…")

            videoPfd = openExtractorDataSource(context, media.uri, videoExtractor)
            var videoTrackIndex = -1
            var audioTrackIndex = -1
            var videoInputFormat: MediaFormat? = null
            var audioInputFormat: MediaFormat? = null

            for (i in 0 until videoExtractor.trackCount) {
                val fmt = videoExtractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (videoTrackIndex < 0 && mime.startsWith("video/")) {
                    videoTrackIndex = i
                    videoInputFormat = fmt
                } else if (audioTrackIndex < 0 && mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioInputFormat = fmt
                }
            }

            check(videoTrackIndex >= 0 && videoInputFormat != null) {
                "Unable to locate a decodable video track."
            }

            val fallbackEndMs = if (trimEndMs > trimStartMs) trimEndMs else media.durationMs
            val effectiveSegments = if (mainSegments.isNotEmpty()) {
                mainSegments
            } else {
                listOf(
                    TimelineSegment(
                        id = "seg_0",
                        sourceStartMs = trimStartMs.coerceAtLeast(0L),
                        sourceEndMs = fallbackEndMs.coerceAtLeast(trimStartMs + 1L)
                    )
                )
            }
            val segRangesUs = effectiveSegments.map { seg ->
                val sUs = seg.sourceStartMs.coerceAtLeast(0L) * 1_000L
                val eMs = if (seg.sourceEndMs > seg.sourceStartMs) seg.sourceEndMs else media.durationMs
                val eUs = eMs.coerceAtLeast(seg.sourceStartMs + 1L) * 1_000L
                sUs to eUs
            }
            val segOutputStartUs = LongArray(segRangesUs.size)
            var accOutUs = 0L
            for (i in segRangesUs.indices) {
                segOutputStartUs[i] = accOutUs
                accOutUs += (segRangesUs[i].second - segRangesUs[i].first).coerceAtLeast(1_000L)
            }

            val targetContainer = VideoContainerFormat.MP4
            val isFullCrop = cropRect.left <= 0.002f &&
                cropRect.top <= 0.002f &&
                cropRect.right >= 0.998f &&
                cropRect.bottom >= 0.998f
            val isFullStart = trimStartMs <= 50L
            val isFullEnd = media.durationMs <= 0L || trimEndMs <= 0L || trimEndMs >= media.durationMs - 50L
            val sourceMime = videoInputFormat.getString(MediaFormat.KEY_MIME)
            if (allowLosslessPassthrough &&
                greenScreenConfig == null &&
                isFullCrop &&
                isFullStart &&
                effectiveSegments.size <= 1 &&
                mainVolume >= 0.99f &&
                pipOverlays.isEmpty() &&
                isVideoCompatibleWithContainer(sourceMime, targetContainer)
            ) {
                val compatibleAudio = audioInputFormat?.takeIf {
                    isAudioCompatibleWithContainer(
                        it.getString(MediaFormat.KEY_MIME),
                        targetContainer
                    )
                }
                val passthroughFile = destinationFile?.apply {
                    parentFile?.mkdirs()
                } ?: CropExportsRepository(context).createVideoExportFile(targetContainer.extension)
                outFile = passthroughFile
                val passthroughResult = runLosslessRemux(
                    context = context,
                    media = media,
                    videoExtractor = videoExtractor,
                    videoTrackIndex = videoTrackIndex,
                    videoInputFormat = videoInputFormat,
                    audioTrackIndex = audioTrackIndex,
                    compatibleAudioFormat = compatibleAudio,
                    container = targetContainer,
                    outFile = passthroughFile,
                    trimEndMs = if (isFullEnd) Long.MAX_VALUE else trimEndMs,
                    onProgress = onProgress
                )
                if (passthroughResult != null) {
                    return@withContext passthroughResult
                }
                if (destinationFile == null) {
                    runCatching { passthroughFile.delete() }
                }
                outFile = null
            }

            val initialStartUs = segRangesUs.first().first
            val durationUs = accOutUs.coerceAtLeast(1L)
            val keyFrameIntervalSec = if (highQualityMode) 1 else UNIFORM_KEY_FRAME_INTERVAL_SEC

            val expectedCropW = ((cropRect.widthFraction * media.displayWidth).roundToInt())
                .coerceIn(1, media.displayWidth)
            val expectedCropH = ((cropRect.heightFraction * media.displayHeight).roundToInt())
                .coerceIn(1, media.displayHeight)
            val rawOutW = (expectedCropW and 1.inv()).coerceIn(16, media.displayWidth)
            val rawOutH = (expectedCropH and 1.inv()).coerceIn(16, media.displayHeight)

            val sourceFps = if (media.fps > 0) media.fps else DEFAULT_ENCODER_FRAME_RATE
            val encoderCandidates = resolveVideoEncoderCandidates(
                requestedContainer = targetContainer,
                preferredMime = media.sourceVideoMime,
                requestedWidth = rawOutW,
                requestedHeight = rawOutH,
                maxSourceWidth = media.displayWidth,
                maxSourceHeight = media.displayHeight,
                frameRate = sourceFps,
                requestedBitrateBps = targetBitrateBps.coerceAtLeast(MIN_SAFE_ENCODER_BITRATE_BPS),
                highQualityMode = highQualityMode
            )
            if (encoderCandidates.isEmpty()) {
                return@withContext CropExportState.Error(
                    "No compatible video encoder found for ${formatOption.label}."
                )
            }

            // Shared coordination state for async encoder, async decoder, GL render loop, and parallel audio muxer
            val stopRequested = AtomicBoolean(false)
            val asyncError = AtomicReference<Throwable?>(null)
            val encoderFinished = AtomicBoolean(false)
            val muxerReady = AtomicBoolean(false)
            val audioWaitingOnVideoPts = AtomicBoolean(false)
            val lastVideoPtsUs = AtomicLong(-1L)
            val muxerLock = Any()

            val pipelineLock = ReentrantLock()
            val decodedQueueCondition = pipelineLock.newCondition()
            val muxerReadyCondition = pipelineLock.newCondition()
            val videoPtsCondition = pipelineLock.newCondition()
            val encoderDoneCondition = pipelineLock.newCondition()
            val decodedQueue = ArrayDeque<DecodedFrameSlot>(16)

            fun signalAllWaiters() {
                pipelineLock.withLock {
                    decodedQueueCondition.signalAll()
                    muxerReadyCondition.signalAll()
                    videoPtsCondition.signalAll()
                    encoderDoneCondition.signalAll()
                }
                glContext?.notifyStop()
            }

            val compatibleAudioFormat = if (mainVolume <= 0.01f) {
                null
            } else {
                audioInputFormat?.takeIf {
                    isAudioCompatibleWithContainer(
                        it.getString(MediaFormat.KEY_MIME),
                        targetContainer
                    )
                }
            }

            // Pre-open parallel audio extractor before starting codecs so muxer tracks & audio seek are ready
            var parallelAudioReady = false
            if (compatibleAudioFormat != null && audioTrackIndex >= 0) {
                val extraExtractor = MediaExtractor()
                val opened = runCatching {
                    audioPfd = openExtractorDataSource(context, media.uri, extraExtractor)
                    extraExtractor.selectTrack(audioTrackIndex)
                    if (initialStartUs > 0L) {
                        extraExtractor.seekTo(initialStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    }
                }.isSuccess
                if (opened) {
                    audioExtractor = extraExtractor
                    parallelAudioReady = true
                } else {
                    runCatching { extraExtractor.release() }
                    runCatching { audioPfd?.close() }
                    audioPfd = null
                }
            }

            val videoWeight = if (compatibleAudioFormat != null && !parallelAudioReady) 0.88f else 0.92f
            var lastProgressMs = 0L
            val progressLock = Any()
            var highestReportedProgress = 0.05f
            fun reportMonotonicProgress(progress: Float, text: String) {
                val clamped = synchronized(progressLock) {
                    val next = progress.coerceIn(highestReportedProgress, 0.99f)
                    highestReportedProgress = next
                    next
                }
                onProgress(clamped, text)
            }

            var muxerVideoTrack = -1
            var muxerAudioTrack = -1

            encoderCallbackThread = HandlerThread(
                "CropEncoderCallback",
                Process.THREAD_PRIORITY_DISPLAY
            ).apply { start() }
            val encoderHandler = Handler(encoderCallbackThread.looper)

            val encoderCallback = object : MediaCodec.Callback() {
                override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit

                override fun onOutputFormatChanged(codec: MediaCodec, encOutFormat: MediaFormat) {
                    if (stopRequested.get()) return
                    try {
                        val activeMuxer = muxer ?: error("Muxer not initialized before encoder output format.")
                        synchronized(muxerLock) {
                            check(!muxerStarted) { "Encoder format changed after muxer started." }
                            muxerVideoTrack = activeMuxer.addTrack(encOutFormat)
                            if (compatibleAudioFormat != null) {
                                muxerAudioTrack = activeMuxer.addTrack(compatibleAudioFormat)
                            }
                            activeMuxer.start()
                            muxerStarted = true
                            muxerReady.set(true)
                        }
                        pipelineLock.withLock {
                            muxerReadyCondition.signalAll()
                        }
                    } catch (t: Throwable) {
                        if (!stopRequested.get()) {
                            asyncError.compareAndSet(null, t)
                            stopRequested.set(true)
                            signalAllWaiters()
                        }
                    }
                }

                override fun onOutputBufferAvailable(
                    codec: MediaCodec,
                    index: Int,
                    encInfo: MediaCodec.BufferInfo
                ) {
                    if (stopRequested.get()) {
                        runCatching { codec.releaseOutputBuffer(index, false) }
                        return
                    }
                    try {
                        val activeMuxer = muxer
                        val isCodecConfig = (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                        val isEos = (encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0

                        if (activeMuxer != null &&
                            !isCodecConfig &&
                            encInfo.size > 0 &&
                            muxerReady.get() &&
                            muxerVideoTrack >= 0
                        ) {
                            val encodedBuf = codec.getOutputBuffer(index)
                            if (encodedBuf != null) {
                                val prevVideoPts = lastVideoPtsUs.get()
                                val pts = if (encInfo.presentationTimeUs <= prevVideoPts) {
                                    prevVideoPts + 1L
                                } else {
                                    encInfo.presentationTimeUs
                                }
                                lastVideoPtsUs.set(pts)
                                encInfo.presentationTimeUs = pts

                                encodedBuf.position(encInfo.offset)
                                encodedBuf.limit(encInfo.offset + encInfo.size)
                                synchronized(muxerLock) {
                                    if (muxerStarted) {
                                        activeMuxer.writeSampleData(muxerVideoTrack, encodedBuf, encInfo)
                                    }
                                }

                                if (audioWaitingOnVideoPts.get()) {
                                    pipelineLock.withLock {
                                        videoPtsCondition.signalAll()
                                    }
                                }

                                val nowMs = System.currentTimeMillis()
                                if (isEos || nowMs - lastProgressMs >= PROGRESS_UPDATE_INTERVAL_MS) {
                                    lastProgressMs = nowMs
                                    val ratio = (pts.toFloat() / durationUs.toFloat()).coerceIn(0f, 1f)
                                    reportMonotonicProgress(0.05f + ratio * videoWeight, "Cropping video frames…")
                                }
                            }
                        }

                        codec.releaseOutputBuffer(index, false)

                        if (isEos) {
                            encoderFinished.set(true)
                            pipelineLock.withLock {
                                encoderDoneCondition.signalAll()
                                muxerReadyCondition.signalAll()
                                videoPtsCondition.signalAll()
                            }
                        }
                    } catch (_: IllegalStateException) {
                        // Codec stopped/released during shutdown or cancellation
                    } catch (t: Throwable) {
                        if (!stopRequested.get()) {
                            asyncError.compareAndSet(null, t)
                            stopRequested.set(true)
                            signalAllWaiters()
                        }
                    }
                }

                override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
                    if (!stopRequested.get()) {
                        asyncError.compareAndSet(null, e)
                        stopRequested.set(true)
                        signalAllWaiters()
                    }
                }
            }

            var effectiveContainer: VideoContainerFormat? = null
            var activeEncoder: MediaCodec? = null
            var activeInputSurface: Surface? = null
            var activeEncoderSpec: SelectedVideoEncoder? = null

            for ((candidateContainer, candidateSpec) in encoderCandidates) {
                var probeEncoder: MediaCodec? = null
                var probeSurface: Surface? = null
                val ok = runCatching {
                    probeEncoder = if (candidateSpec.codecName != null) {
                        MediaCodec.createByCodecName(candidateSpec.codecName)
                    } else {
                        MediaCodec.createEncoderByType(candidateSpec.mimeType)
                    }
                    configureVideoEncoderWithFallback(
                        encoder = probeEncoder!!,
                        spec = candidateSpec,
                        iFrameIntervalSec = keyFrameIntervalSec,
                        colorStandard = media.colorStandard,
                        colorRange = media.colorRange,
                        colorTransfer = media.colorTransfer,
                        callback = encoderCallback,
                        callbackHandler = encoderHandler
                    )
                    probeSurface = probeEncoder!!.createInputSurface()
                    probeEncoder!!.start()
                }.isSuccess
                if (ok && probeEncoder != null && probeSurface != null) {
                    activeEncoder = probeEncoder
                    activeInputSurface = probeSurface
                    effectiveContainer = candidateContainer
                    activeEncoderSpec = candidateSpec
                    break
                } else {
                    runCatching { probeSurface?.release() }
                    runCatching { probeEncoder?.stop() }
                    runCatching { probeEncoder?.release() }
                }
            }

            val finalContainer = effectiveContainer
            encoder = activeEncoder
            encoderInputSurface = activeInputSurface
            if (encoder == null || encoderInputSurface == null || finalContainer == null || activeEncoderSpec == null) {
                return@withContext CropExportState.Error(
                    "All hardware and software video encoders rejected the export format."
                )
            }

            outFile = destinationFile?.apply {
                parentFile?.mkdirs()
            } ?: CropExportsRepository(context).createVideoExportFile(finalContainer.extension)
            muxer = MediaMuxer(outFile.absolutePath, finalContainer.muxerOutputFormat)

            val isExactUnscaledCrop = abs(activeEncoderSpec.width - expectedCropW) <= 1 &&
                abs(activeEncoderSpec.height - expectedCropH) <= 1

            val resolvedGreenScreenConfig = if (greenScreenConfig != null && greenScreenConfig.mode == GreenScreenBlendMode.DIFFERENCE) {
                val (br, bg, bb) = GreenScreenProcessor.estimateVideoBackgroundColor(
                    context = context,
                    uri = media.uri,
                    durationMs = media.durationMs
                )
                greenScreenConfig.clamped().copy(refR = br, refG = bg, refB = bb)
            } else {
                greenScreenConfig?.clamped()
            }

            glContext = EglCropSurface(
                appContext = context,
                encoderSurface = encoderInputSurface,
                cropRect = cropRect,
                rotationDegrees = media.rotationDegrees,
                outputWidth = activeEncoderSpec.width,
                outputHeight = activeEncoderSpec.height,
                useNearestFiltering = !highQualityMode && greenScreenConfig == null && isExactUnscaledCrop && pipOverlays.isEmpty(),
                pipOverlays = pipOverlays,
                greenScreenConfig = resolvedGreenScreenConfig
            )
            glContext.makeCurrent()

            frameThread = HandlerThread(
                "CropDecoderFrameThread",
                Process.THREAD_PRIORITY_DISPLAY
            ).apply { start() }
            val frameHandler = Handler(frameThread.looper)

            surfaceTexture = glContext.createSurfaceTexture(frameHandler).apply {
                if (media.rawWidth > 0 && media.rawHeight > 0) {
                    setDefaultBufferSize(media.rawWidth, media.rawHeight)
                }
            }
            decoderSurface = Surface(surfaceTexture)

            // Position videoExtractor at initial segment start BEFORE starting async decoder callbacks
            videoExtractor.selectTrack(videoTrackIndex)
            if (initialStartUs > 0L) {
                videoExtractor.seekTo(initialStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }

            val inputMime = videoInputFormat.getString(MediaFormat.KEY_MIME)
                ?: return@withContext CropExportState.Error("Missing source video MIME type.")
            val decoderCandidates = resolveCandidateDecoders(
                mimeType = inputMime,
                srcWidth = media.rawWidth,
                srcHeight = media.rawHeight,
                srcFps = sourceFps
            )

            decoderCallbackThread = HandlerThread(
                "CropDecoderCallback",
                Process.THREAD_PRIORITY_DISPLAY
            ).apply { start() }
            val decoderHandler = Handler(decoderCallbackThread.looper)

            val activeSegIndex = AtomicInteger(0)
            val inputDone = AtomicBoolean(false)
            val extractorExhausted = AtomicBoolean(false)
            val pastTrimCount = AtomicInteger(0)
            val decoderCallback = object : MediaCodec.Callback() {
                override fun onInputBufferAvailable(codec: MediaCodec, index: Int) {
                    if (stopRequested.get() || inputDone.get()) return
                    try {
                        if (extractorExhausted.get()) {
                            codec.queueInputBuffer(
                                index,
                                0,
                                0,
                                0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone.set(true)
                            return
                        }
                        val curSeg = activeSegIndex.get().coerceIn(0, segRangesUs.lastIndex)
                        val curEndUs = segRangesUs[curSeg].second
                        val inBuf = codec.getInputBuffer(index) ?: return
                        val sampleSize = videoExtractor.readSampleData(inBuf, 0)
                        val samplePtsUs = videoExtractor.sampleTime.coerceAtLeast(0L)
                        val pastTrimLimit = curEndUs < Long.MAX_VALUE && samplePtsUs > curEndUs + 150_000L
                        val trimMisses = if (pastTrimLimit) {
                            pastTrimCount.incrementAndGet()
                        } else {
                            pastTrimCount.set(0)
                            0
                        }

                        if (sampleSize < 0 || trimMisses >= 3) {
                            codec.queueInputBuffer(
                                index,
                                0,
                                0,
                                0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone.set(true)
                        } else {
                            codec.queueInputBuffer(
                                index,
                                0,
                                sampleSize,
                                samplePtsUs,
                                0
                            )
                            if (!videoExtractor.advance()) {
                                extractorExhausted.set(true)
                            }
                        }
                    } catch (_: IllegalStateException) {
                        // Codec stopped/released during shutdown
                    } catch (t: Throwable) {
                        if (!stopRequested.get()) {
                            asyncError.compareAndSet(null, t)
                            stopRequested.set(true)
                            signalAllWaiters()
                        }
                    }
                }

                override fun onOutputBufferAvailable(
                    codec: MediaCodec,
                    index: Int,
                    info: MediaCodec.BufferInfo
                ) {
                    if (stopRequested.get()) {
                        runCatching { codec.releaseOutputBuffer(index, false) }
                        return
                    }
                    try {
                        val ptsUs = info.presentationTimeUs
                        val isEos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        val isCodecConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                        val curSeg = activeSegIndex.get().coerceIn(0, segRangesUs.lastIndex)
                        val (segStartUs, segEndUs) = segRangesUs[curSeg]
                        val withinRange = ptsUs in segStartUs..segEndUs
                        val doRender = !isCodecConfig && info.size > 0 && withinRange

                        // Pre-trim / out-of-range non-EOS frames skip GL/EGL handoff immediately!
                        if (!doRender && !isEos) {
                            codec.releaseOutputBuffer(index, false)
                            return
                        }

                        pipelineLock.withLock {
                            decodedQueue.addLast(
                                DecodedFrameSlot(
                                    index = index,
                                    ptsUs = ptsUs,
                                    doRender = doRender,
                                    isEos = isEos
                                )
                            )
                            decodedQueueCondition.signal()
                        }
                    } catch (_: IllegalStateException) {
                        // Codec stopped/released during shutdown
                    } catch (t: Throwable) {
                        if (!stopRequested.get()) {
                            asyncError.compareAndSet(null, t)
                            stopRequested.set(true)
                            signalAllWaiters()
                        }
                    }
                }

                override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
                    if (!stopRequested.get()) {
                        asyncError.compareAndSet(null, e)
                        stopRequested.set(true)
                        signalAllWaiters()
                    }
                }

                override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) = Unit
            }

            var activeDecoder: MediaCodec? = null
            for (candidate in decoderCandidates) {
                activeDecoder = tryConfigureAndStartDecoder(
                    candidate = candidate,
                    sourceFormat = videoInputFormat,
                    decoderSurface = decoderSurface,
                    callback = decoderCallback,
                    callbackHandler = decoderHandler
                )
                if (activeDecoder != null) break
            }
            if (activeDecoder == null) {
                activeDecoder = tryConfigureAndStartDecoder(
                    candidate = DecoderCandidate(
                        codecName = "",
                        overrideMime = null,
                        preferredOperatingRate = null,
                        isHardware = false
                    ),
                    sourceFormat = videoInputFormat,
                    decoderSurface = decoderSurface,
                    callback = decoderCallback,
                    callbackHandler = decoderHandler
                )
            }
            decoder = activeDecoder ?: return@withContext CropExportState.Error(
                "No compatible video decoder could start for $inputMime."
            )

            reportMonotonicProgress(0.05f, "Cropping video frames…")

            // Stage 3b: Event-driven parallel interleaved audio muxer paced alongside encoded video PTS
            val parallelAudioThread: Thread? = if (parallelAudioReady && audioExtractor != null) {
                Thread({
                    try {
                        pipelineLock.withLock {
                            while (!muxerReady.get() && !stopRequested.get() && !encoderFinished.get()) {
                                muxerReadyCondition.await(CONDITION_WAIT_MS, TimeUnit.MILLISECONDS)
                            }
                        }
                        if (stopRequested.get() || !muxerReady.get() || muxerAudioTrack < 0) return@Thread

                        val maxAudioSize = (compatibleAudioFormat?.let {
                            if (it.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                                it.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
                            } else null
                        } ?: 256 * 1024).coerceAtLeast(64 * 1024)

                        val audioBuf = ByteBuffer.allocateDirect(maxAudioSize)
                        val audioInfo = MediaCodec.BufferInfo()
                        var lastAudioPtsUs = -1L

                        for (segIdx in segRangesUs.indices) {
                            if (stopRequested.get()) break
                            val (segStartUs, segEndUs) = segRangesUs[segIdx]
                            val segOutStart = segOutputStartUs[segIdx]
                            if (segIdx > 0 || segStartUs > 0L) {
                                audioExtractor.seekTo(segStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                            }
                            while (!stopRequested.get()) {
                                val sampleSize = audioExtractor.readSampleData(audioBuf, 0)
                                if (sampleSize < 0) break
                                val rawSampleTime = audioExtractor.sampleTime.coerceAtLeast(0L)
                                if (rawSampleTime > segEndUs) break
                                if (rawSampleTime < segStartUs) {
                                    if (!audioExtractor.advance()) break
                                    continue
                                }
                                val rebasedTime = segOutStart + (rawSampleTime - segStartUs).coerceAtLeast(0L)

                                if (!encoderFinished.get() && rebasedTime > lastVideoPtsUs.get() + 1_500_000L) {
                                    audioWaitingOnVideoPts.set(true)
                                    try {
                                        pipelineLock.withLock {
                                            while (!stopRequested.get() &&
                                                !encoderFinished.get() &&
                                                rebasedTime > lastVideoPtsUs.get() + 1_500_000L
                                            ) {
                                                videoPtsCondition.await(CONDITION_WAIT_MS, TimeUnit.MILLISECONDS)
                                            }
                                        }
                                    } finally {
                                        audioWaitingOnVideoPts.set(false)
                                    }
                                }
                                if (stopRequested.get()) break

                                if (encoderFinished.get()) {
                                    val maxVideoPts = lastVideoPtsUs.get()
                                    if (maxVideoPts > 0L && rebasedTime > maxVideoPts + 100_000L) {
                                        break
                                    }
                                }

                                val pts = if (rebasedTime <= lastAudioPtsUs) lastAudioPtsUs + 1L else rebasedTime
                                lastAudioPtsUs = pts

                                audioInfo.set(0, sampleSize, pts, audioExtractor.sampleFlags)
                                audioBuf.position(0)
                                audioBuf.limit(sampleSize)
                                synchronized(muxerLock) {
                                    if (muxerStarted && muxerAudioTrack >= 0) {
                                        muxer.writeSampleData(muxerAudioTrack, audioBuf, audioInfo)
                                    }
                                }
                                if (!audioExtractor.advance()) break
                            }
                        }
                    } catch (_: InterruptedException) {
                        // Normal cancellation cleanup
                    } catch (t: Throwable) {
                        if (!stopRequested.get()) {
                            asyncError.compareAndSet(null, t)
                            stopRequested.set(true)
                            signalAllWaiters()
                        }
                    }
                }, "CropAudioMuxer").apply {
                    start()
                }
            } else {
                null
            }

            try {
                // Stage 2: Event-driven EGL render loop consumes ready frames across segments
                var decoderDone = false
                var renderSegIdx = 0
                while (!decoderDone && !stopRequested.get()) {
                    if (!coroutineContext.isActive) {
                        stopRequested.set(true)
                        signalAllWaiters()
                        throw InterruptedException("Export cancelled.")
                    }
                    asyncError.get()?.let { err ->
                        stopRequested.set(true)
                        signalAllWaiters()
                        throw err
                    }

                    val slot = pipelineLock.withLock {
                        while (decodedQueue.isEmpty() && !stopRequested.get()) {
                            if (!coroutineContext.isActive || asyncError.get() != null) break
                            decodedQueueCondition.await(CONDITION_WAIT_MS, TimeUnit.MILLISECONDS)
                        }
                        if (decodedQueue.isEmpty()) null else decodedQueue.removeFirst()
                    } ?: continue

                    if (slot.doRender) {
                        decoder.releaseOutputBuffer(slot.index, true)
                        if (!glContext.awaitNewImage(stopRequested)) {
                            if (!coroutineContext.isActive) {
                                stopRequested.set(true)
                                signalAllWaiters()
                                throw InterruptedException("Export cancelled.")
                            }
                            asyncError.get()?.let { throw it }
                        }
                        val curSegStartUs = segRangesUs[renderSegIdx].first
                        val outputPtsUs = segOutputStartUs[renderSegIdx] + (slot.ptsUs - curSegStartUs).coerceAtLeast(0L)
                        glContext.drawCroppedFrame(outputPtsUs)
                    } else {
                        decoder.releaseOutputBuffer(slot.index, false)
                    }

                    if (slot.isEos) {
                        if (renderSegIdx < segRangesUs.lastIndex) {
                            renderSegIdx++
                            decoder.flush()
                            pipelineLock.withLock { decodedQueue.clear() }
                            activeSegIndex.set(renderSegIdx)
                            pastTrimCount.set(0)
                            extractorExhausted.set(false)
                            inputDone.set(false)
                            videoExtractor.seekTo(segRangesUs[renderSegIdx].first, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                            decoder.start()
                        } else {
                            decoderDone = true
                            encoder.signalEndOfInputStream()
                        }
                    }
                }

                // Wait via Condition for encoder EOS instead of join-polling
                pipelineLock.withLock {
                    while (!encoderFinished.get() && !stopRequested.get()) {
                        if (!coroutineContext.isActive) {
                            stopRequested.set(true)
                            signalAllWaiters()
                            throw InterruptedException("Export cancelled.")
                        }
                        asyncError.get()?.let { err ->
                            stopRequested.set(true)
                            signalAllWaiters()
                            throw err
                        }
                        encoderDoneCondition.await(CONDITION_WAIT_MS, TimeUnit.MILLISECONDS)
                    }
                }

                if (parallelAudioThread != null) {
                    reportMonotonicProgress(0.95f, "Muxing audio track…")
                    while (parallelAudioThread.isAlive && !stopRequested.get()) {
                        if (!coroutineContext.isActive) {
                            stopRequested.set(true)
                            signalAllWaiters()
                            throw InterruptedException("Export cancelled.")
                        }
                        parallelAudioThread.join(40L)
                    }
                }

                asyncError.get()?.let { throw it }
            } finally {
                stopRequested.set(true)
                signalAllWaiters()
                runCatching { parallelAudioThread?.join(500L) }
            }

            // Fallback sequential audio pass ONLY if parallel audio extractor could not be opened
            if (!parallelAudioReady && muxerStarted && muxerAudioTrack >= 0 && audioTrackIndex >= 0) {
                reportMonotonicProgress(0.94f, "Muxing audio track…")
                videoExtractor.unselectTrack(videoTrackIndex)
                videoExtractor.selectTrack(audioTrackIndex)

                val maxAudioSize = (compatibleAudioFormat?.let {
                    if (it.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                        it.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
                    } else null
                } ?: 256 * 1024).coerceAtLeast(64 * 1024)

                val audioBuf = ByteBuffer.allocateDirect(maxAudioSize)
                val audioInfo = MediaCodec.BufferInfo()
                var lastAudioPtsUs = -1L

                for (segIdx in segRangesUs.indices) {
                    if (!coroutineContext.isActive) break
                    val (segStartUs, segEndUs) = segRangesUs[segIdx]
                    val segOutStart = segOutputStartUs[segIdx]
                    videoExtractor.seekTo(segStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    while (coroutineContext.isActive) {
                        val sampleSize = videoExtractor.readSampleData(audioBuf, 0)
                        if (sampleSize < 0) break
                        val rawSampleTime = videoExtractor.sampleTime.coerceAtLeast(0L)
                        if (rawSampleTime > segEndUs) break
                        if (rawSampleTime < segStartUs) {
                            if (!videoExtractor.advance()) break
                            continue
                        }
                        val rebasedTime = segOutStart + (rawSampleTime - segStartUs).coerceAtLeast(0L)
                        val maxVideoPts = lastVideoPtsUs.get()
                        if (maxVideoPts > 0L && rebasedTime > maxVideoPts + 100_000L) {
                            break
                        }
                        val pts = if (rebasedTime <= lastAudioPtsUs) lastAudioPtsUs + 1L else rebasedTime
                        lastAudioPtsUs = pts

                        audioInfo.set(
                            0,
                            sampleSize,
                            pts,
                            videoExtractor.sampleFlags
                        )
                        audioBuf.position(0)
                        audioBuf.limit(sampleSize)
                        synchronized(muxerLock) {
                            muxer.writeSampleData(muxerAudioTrack, audioBuf, audioInfo)
                        }
                        if (!videoExtractor.advance()) break
                    }
                }
            }

            synchronized(muxerLock) {
                if (muxerStarted) {
                    muxer.stop()
                    muxerStarted = false
                }
            }

            reportMonotonicProgress(0.98f, "Saving to gallery…")
            val galleryUri = exportVideoToMediaStore(
                context = context,
                file = outFile,
                mimeType = finalContainer.mimeType
            )

            CropExportState.Success(
                outputPath = outFile.absolutePath,
                fileName = outFile.name,
                savedToGallery = galleryUri != null,
                mediaType = CropMediaType.VIDEO,
                galleryUriString = galleryUri
            )
        } catch (t: Throwable) {
            runCatching { outFile?.delete() }
            if (t is InterruptedException || t is kotlinx.coroutines.CancellationException) {
                CropExportState.Idle
            } else {
                CropExportState.Error(t.message ?: "Failed to crop and export video.")
            }
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { decoderCallbackThread?.quitSafely() }
            runCatching { encoderCallbackThread?.quitSafely() }
            runCatching { audioExtractor?.release() }
            runCatching { audioPfd?.close() }
            runCatching { videoExtractor.release() }
            runCatching { videoPfd?.close() }
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
            runCatching { decoderSurface?.release() }
            runCatching { surfaceTexture?.release() }
            runCatching { frameThread?.quitSafely() }
            runCatching { glContext?.release() }
            runCatching { encoderInputSurface?.release() }
            if (originalThreadPriority != null) {
                runCatching { Process.setThreadPriority(originalThreadPriority) }
            }
        }
    }

    private fun openExtractorDataSource(
        context: Context,
        uri: android.net.Uri,
        extractor: MediaExtractor
    ): ParcelFileDescriptor? {
        val pfd = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
        if (pfd != null) {
            val ok = runCatching {
                extractor.setDataSource(pfd.fileDescriptor)
            }.isSuccess
            if (ok) return pfd
            runCatching { pfd.close() }
        }
        extractor.setDataSource(context, uri, null)
        return null
    }

    private fun tryConfigureAndStartDecoder(
        candidate: DecoderCandidate,
        sourceFormat: MediaFormat,
        decoderSurface: Surface,
        callback: MediaCodec.Callback,
        callbackHandler: Handler
    ): MediaCodec? {
        val targetMime = candidate.overrideMime ?: sourceFormat.getString(MediaFormat.KEY_MIME) ?: return null
        val cacheKey = if (candidate.codecName.isNotBlank()) "${candidate.codecName}|$targetMime" else null
        val cachedRate = cacheKey?.let { verifiedDecoderRateCache[it] }

        data class DecoderAttempt(
            val operatingRate: Int?,
            val priority: Int?
        )

        val attempts = buildList {
            if (cachedRate != null) {
                add(DecoderAttempt(operatingRate = if (cachedRate > 0) cachedRate else null, priority = if (cachedRate > 0) 1 else null))
            } else {
                candidate.preferredOperatingRate?.let { rate ->
                    add(DecoderAttempt(operatingRate = rate, priority = 1))
                }
                add(DecoderAttempt(operatingRate = null, priority = null))
            }
        }.distinct()

        val probeDecoder: MediaCodec = runCatching {
            if (candidate.codecName.isNotBlank()) {
                MediaCodec.createByCodecName(candidate.codecName)
            } else {
                MediaCodec.createDecoderByType(targetMime)
            }
        }.getOrNull() ?: return null

        for ((idx, attempt) in attempts.withIndex()) {
            val ok = runCatching {
                if (idx > 0) {
                    probeDecoder.reset()
                }
                probeDecoder.setCallback(callback, callbackHandler)
                // Ensure SurfaceTexture receives raw frames cleanly without Surface-level rotation surprises
                val decoderFormat = MediaFormat(sourceFormat).apply {
                    if (candidate.overrideMime != null) {
                        setString(MediaFormat.KEY_MIME, candidate.overrideMime)
                    }
                    if (containsKey(MediaFormat.KEY_ROTATION)) {
                        setInteger(MediaFormat.KEY_ROTATION, 0)
                    }
                    if (attempt.operatingRate != null) {
                        setInteger(MediaFormat.KEY_OPERATING_RATE, attempt.operatingRate)
                    }
                    if (attempt.priority != null) {
                        setInteger(MediaFormat.KEY_PRIORITY, attempt.priority)
                    }
                }
                probeDecoder.configure(decoderFormat, decoderSurface, null, 0)
                probeDecoder.start()
            }.isSuccess

            if (ok) {
                if (cacheKey != null && cachedRate == null) {
                    verifiedDecoderRateCache[cacheKey] = attempt.operatingRate ?: 0
                }
                return probeDecoder
            }
        }

        runCatching { probeDecoder.stop() }
        runCatching { probeDecoder.release() }
        return null
    }

    private fun resolveCandidateDecoders(
        mimeType: String,
        srcWidth: Int,
        srcHeight: Int,
        srcFps: Int
    ): List<DecoderCandidate> {
        val codecInfos = cachedCodecInfos
        val safeFps = srcFps.coerceAtLeast(1)
        val isLowResClip = srcWidth > 0 && srcHeight > 0 && (srcWidth.toLong() * srcHeight.toLong() <= MAX_LOW_RES_SW_PIXELS)
        val requestedPoint = if (srcWidth > 0 && srcHeight > 0) {
            MediaCodecInfo.VideoCapabilities.PerformancePoint(srcWidth, srcHeight, safeFps)
        } else {
            null
        }

        fun collectForMime(targetMime: String, overrideMime: String?): List<DecoderCandidate> {
            return codecInfos
                .filter { info ->
                    !info.isAlias && !info.isEncoder && info.supportedTypes.any { it.equals(targetMime, ignoreCase = true) }
                }
                .mapNotNull { info ->
                    val caps = runCatching { info.getCapabilitiesForType(targetMime) }.getOrNull()
                    val videoCaps = caps?.videoCapabilities
                    if (videoCaps != null && srcWidth > 0 && srcHeight > 0 && !videoCaps.isSizeSupported(srcWidth, srcHeight)) {
                        return@mapNotNull null
                    }
                    val coversRate = if (videoCaps != null && srcWidth > 0 && srcHeight > 0) {
                        runCatching { videoCaps.areSizeAndRateSupported(srcWidth, srcHeight, safeFps.toDouble()) }.getOrDefault(true)
                    } else {
                        true
                    }
                    val coversPerformancePoint = requestedPoint != null && (videoCaps?.supportedPerformancePoints?.any {
                        runCatching { it.covers(requestedPoint) }.getOrDefault(false)
                    } == true)

                    val isHw = info.isHardwareAccelerated && !info.isSoftwareOnly
                    val maxOpRate = if (videoCaps != null && srcWidth > 0 && srcHeight > 0) {
                        val upperFps = runCatching {
                            videoCaps.getSupportedFrameRatesFor(srcWidth, srcHeight).upper.toInt()
                        }.getOrDefault(safeFps * 4)
                        upperFps.coerceIn(safeFps, 480)
                    } else {
                        (safeFps * 8).coerceIn(120, 480)
                    }

                    // Hardware decoders are not always fastest on tiny clips or when they don't cover the requested
                    // size/rate or PerformancePoint; score capability match cleanly instead of blind HW preference.
                    val score = buildIntScore(
                        isHw = isHw,
                        isVendor = info.isVendor,
                        coversRate = coversRate,
                        coversPerformancePoint = coversPerformancePoint,
                        isLowResClip = isLowResClip
                    )
                    score to DecoderCandidate(
                        codecName = info.name,
                        overrideMime = overrideMime,
                        preferredOperatingRate = maxOpRate,
                        isHardware = isHw
                    )
                }
                .sortedByDescending { it.first }
                .map { it.second }
        }

        val primary = collectForMime(mimeType, overrideMime = null)
        if (!mimeType.equals("video/dolby-vision", ignoreCase = true)) {
            return primary
        }
        return primary + collectForMime(MediaFormat.MIMETYPE_VIDEO_HEVC, overrideMime = MediaFormat.MIMETYPE_VIDEO_HEVC)
    }

    private fun buildIntScore(
        isHw: Boolean,
        isVendor: Boolean,
        coversRate: Boolean,
        coversPerformancePoint: Boolean,
        isLowResClip: Boolean
    ): Int {
        var score = 0
        if (coversRate) score += 20
        if (coversPerformancePoint) score += 10
        if (isHw) {
            score += if (isLowResClip && !coversPerformancePoint) 4 else 16
            if (isVendor) score += 2
        } else {
            // Fast Codec2 / software decoder can beat throttled/unverified HW decoders on tiny clips
            score += if (isLowResClip) 12 else 4
        }
        return score
    }

    private fun resolveVideoEncoderCandidates(
        requestedContainer: VideoContainerFormat,
        preferredMime: String?,
        requestedWidth: Int,
        requestedHeight: Int,
        maxSourceWidth: Int,
        maxSourceHeight: Int,
        frameRate: Int,
        requestedBitrateBps: Int,
        highQualityMode: Boolean = false
    ): List<Pair<VideoContainerFormat, SelectedVideoEncoder>> {
        val containerOrder = buildList {
            add(requestedContainer)
            if (requestedContainer != VideoContainerFormat.MP4) {
                add(VideoContainerFormat.MP4)
            }
        }
        val codecInfos = cachedCodecInfos
        val candidates = mutableListOf<Pair<VideoContainerFormat, SelectedVideoEncoder>>()
        val seenKeys = HashSet<String>()

        for (container in containerOrder) {
            val candidateMimes = when (container) {
                VideoContainerFormat.MP4 -> {
                    if (preferredMime.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, ignoreCase = true)) {
                        listOf(MediaFormat.MIMETYPE_VIDEO_HEVC, MediaFormat.MIMETYPE_VIDEO_AVC)
                    } else {
                        listOf(MediaFormat.MIMETYPE_VIDEO_AVC, MediaFormat.MIMETYPE_VIDEO_HEVC)
                    }
                }
                VideoContainerFormat.WEBM -> listOf(
                    MediaFormat.MIMETYPE_VIDEO_VP9,
                    MediaFormat.MIMETYPE_VIDEO_VP8
                )
                VideoContainerFormat.THREE_GP -> listOf(
                    MediaFormat.MIMETYPE_VIDEO_AVC,
                    MediaFormat.MIMETYPE_VIDEO_H263
                )
            }

            val hwCandidates = mutableListOf<Pair<VideoContainerFormat, SelectedVideoEncoder>>()
            val swCandidates = mutableListOf<Pair<VideoContainerFormat, SelectedVideoEncoder>>()

            for (mime in candidateMimes) {
                val encoders = codecInfos.filter { info ->
                    info.isEncoder &&
                        !info.isAlias &&
                        info.supportedTypes.any { it.equals(mime, ignoreCase = true) } &&
                        supportsSurface(info, mime)
                }
                for (info in encoders) {
                    if (!seenKeys.add("${container.name}|${info.name}|$mime")) continue
                    val caps = runCatching { info.getCapabilitiesForType(mime) }.getOrNull() ?: continue
                    val videoCaps = caps.videoCapabilities ?: continue
                    val encoderCaps = caps.encoderCapabilities

                    val (outW, outH) = fitDimensionsWithoutUpscale(
                        videoCaps = videoCaps,
                        requestedW = requestedWidth,
                        requestedH = requestedHeight,
                        maxSourceW = maxSourceWidth,
                        maxSourceH = maxSourceHeight
                    ) ?: continue

                    val rawLow = videoCaps.bitrateRange.lower.coerceAtLeast(1)
                    val rawHigh = videoCaps.bitrateRange.upper.coerceAtLeast(rawLow)
                    if (rawHigh < 64_000) continue
                    val safeLow = rawLow.coerceAtLeast(MIN_SAFE_ENCODER_BITRATE_BPS).coerceAtMost(rawHigh)
                    val safeBitrate = requestedBitrateBps.coerceIn(safeLow, rawHigh)

                    val bitrateMode = when {
                        encoderCaps == null -> MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
                        encoderCaps.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR) ->
                            MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
                        encoderCaps.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR) ->
                            MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
                        else -> null
                    }

                    val preferredComplexity = runCatching {
                        if (highQualityMode) {
                            encoderCaps?.complexityRange?.upper
                        } else {
                            encoderCaps?.complexityRange?.lower
                        }
                    }.getOrNull()
                    val calibratedOpRate = runCatching {
                        videoCaps.getSupportedFrameRatesFor(outW, outH).upper.toInt().coerceIn(frameRate.coerceAtLeast(30), 480)
                    }.getOrElse { (frameRate * 8).coerceIn(120, 480) }

                    val entry = container to SelectedVideoEncoder(
                        codecName = info.name,
                        mimeType = mime,
                        isHardware = info.isHardwareAccelerated,
                        isSoftwareOnly = info.isSoftwareOnly,
                        width = outW,
                        height = outH,
                        frameRate = frameRate,
                        bitrateBps = safeBitrate,
                        bitrateMode = bitrateMode,
                        preferredComplexity = preferredComplexity,
                        preferredOperatingRate = calibratedOpRate,
                        highQualityMode = highQualityMode
                    )
                    if (info.isHardwareAccelerated && !info.isSoftwareOnly) {
                        hwCandidates += entry
                    } else {
                        swCandidates += entry
                    }
                }
            }

            // Strictly prefer verified hardware-accelerated Surface encoders first with exact dimension alignment
            candidates += hwCandidates

            // Only add system-default fallback if no explicit hardware encoder matched for this container
            if (hwCandidates.isEmpty()) {
                for (mime in candidateMimes) {
                    candidates += container to SelectedVideoEncoder(
                        codecName = null,
                        mimeType = mime,
                        isHardware = true,
                        isSoftwareOnly = false,
                        width = (requestedWidth and 15.inv()).coerceAtLeast(16),
                        height = (requestedHeight and 15.inv()).coerceAtLeast(16),
                        frameRate = frameRate,
                        bitrateBps = requestedBitrateBps,
                        bitrateMode = MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR,
                        preferredComplexity = null,
                        preferredOperatingRate = (frameRate * 4).coerceIn(120, 240),
                        highQualityMode = highQualityMode
                    )
                }
            }

            // Software-only Surface encoders as last resort
            candidates += swCandidates
        }
        return candidates
    }

    private fun configureVideoEncoderWithFallback(
        encoder: MediaCodec,
        spec: SelectedVideoEncoder,
        iFrameIntervalSec: Int,
        colorStandard: Int?,
        colorRange: Int?,
        colorTransfer: Int?,
        callback: MediaCodec.Callback,
        callbackHandler: Handler
    ) {
        data class Attempt(
            val bitrateMode: Int?,
            val includeColorMetadata: Boolean,
            val operatingRate: Int?,
            val priority: Int?,
            val includeComplexity: Boolean
        )

        val hasColorMetadata = colorStandard != null || colorRange != null || colorTransfer != null
        val hasComplexity = spec.preferredComplexity != null
        val calibratedRate = spec.preferredOperatingRate
        val attempts = buildList {
            if (hasColorMetadata) {
                if (calibratedRate != null) {
                    add(Attempt(spec.bitrateMode, true, calibratedRate, 1, hasComplexity))
                }
                add(Attempt(spec.bitrateMode, true, null, null, hasComplexity))
                add(Attempt(spec.bitrateMode, true, null, null, false))
            }
            if (calibratedRate != null) {
                add(Attempt(spec.bitrateMode, false, calibratedRate, 1, hasComplexity))
            }
            add(Attempt(spec.bitrateMode, false, null, null, hasComplexity))
            add(Attempt(spec.bitrateMode, false, null, null, false))
            if (spec.bitrateMode != null) {
                add(Attempt(null, false, null, null, false))
            }
        }.distinct()

        val cacheKey = spec.codecName?.let { "$it|${spec.mimeType}|color=$hasColorMetadata|hq=${spec.highQualityMode}" }
        val cachedIdx = cacheKey?.let { verifiedEncoderAttemptCache[it] }
        val orderedIndices = if (cachedIdx != null && cachedIdx in attempts.indices) {
            listOf(cachedIdx) + attempts.indices.filter { it != cachedIdx }
        } else {
            attempts.indices.toList()
        }

        var lastError: Throwable? = null
        for ((loopPos, attemptIdx) in orderedIndices.withIndex()) {
            val attempt = attempts[attemptIdx]
            val format = MediaFormat.createVideoFormat(spec.mimeType, spec.width, spec.height).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                )
                setInteger(MediaFormat.KEY_BIT_RATE, spec.bitrateBps)
                setInteger(MediaFormat.KEY_FRAME_RATE, spec.frameRate.coerceAtLeast(1))
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, iFrameIntervalSec)
                if (attempt.operatingRate != null) {
                    setInteger(MediaFormat.KEY_OPERATING_RATE, attempt.operatingRate)
                }
                if (attempt.priority != null) {
                    setInteger(MediaFormat.KEY_PRIORITY, attempt.priority)
                }
                if (attempt.includeComplexity && spec.preferredComplexity != null) {
                    setInteger(MediaFormat.KEY_COMPLEXITY, spec.preferredComplexity)
                }
                if (attempt.includeColorMetadata) {
                    colorStandard?.let { setInteger(MediaFormat.KEY_COLOR_STANDARD, it) }
                    colorRange?.let { setInteger(MediaFormat.KEY_COLOR_RANGE, it) }
                    colorTransfer?.let { setInteger(MediaFormat.KEY_COLOR_TRANSFER, it) }
                }
                if (attempt.bitrateMode != null) {
                    setInteger(MediaFormat.KEY_BITRATE_MODE, attempt.bitrateMode)
                }
            }

            val res = runCatching {
                if (loopPos > 0) {
                    encoder.reset()
                }
                encoder.setCallback(callback, callbackHandler)
                encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
            if (res.isSuccess) {
                if (cacheKey != null) {
                    verifiedEncoderAttemptCache[cacheKey] = attemptIdx
                }
                return
            }
            lastError = res.exceptionOrNull()
        }
        throw lastError ?: IllegalStateException("Unable to configure video encoder.")
    }

    private suspend fun runLosslessRemux(
        context: Context,
        media: ImportedMediaInfo,
        videoExtractor: MediaExtractor,
        videoTrackIndex: Int,
        videoInputFormat: MediaFormat,
        audioTrackIndex: Int,
        compatibleAudioFormat: MediaFormat?,
        container: VideoContainerFormat,
        outFile: File,
        trimEndMs: Long,
        onProgress: (Float, String) -> Unit
    ): CropExportState? {
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        val trimEndUs = if (trimEndMs > 0L && trimEndMs < Long.MAX_VALUE) trimEndMs * 1_000L else Long.MAX_VALUE
        val effectiveDurationUs = (if (trimEndUs < Long.MAX_VALUE) trimEndUs else (media.durationMs * 1_000L)).coerceAtLeast(1L)
        return try {
            muxer = MediaMuxer(outFile.absolutePath, container.muxerOutputFormat)
            if (media.rotationDegrees != 0) {
                runCatching { muxer.setOrientationHint(media.rotationDegrees) }
            }
            val muxerVideoTrack = muxer.addTrack(videoInputFormat)
            val muxerAudioTrack = if (compatibleAudioFormat != null && audioTrackIndex >= 0) {
                muxer.addTrack(compatibleAudioFormat)
            } else {
                -1
            }
            muxer.start()
            muxerStarted = true

            onProgress(0.15f, "Copying lossless stream…")
            videoExtractor.selectTrack(videoTrackIndex)
            if (muxerAudioTrack >= 0 && audioTrackIndex >= 0) {
                videoExtractor.selectTrack(audioTrackIndex)
            }
            val maxVideoSize = (if (videoInputFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                videoInputFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
            } else {
                1024 * 1024
            }).coerceAtLeast(512 * 1024)
            val maxAudioSize = (if (compatibleAudioFormat != null && compatibleAudioFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                compatibleAudioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
            } else {
                256 * 1024
            }).coerceAtLeast(64 * 1024)
            val sampleBuf = ByteBuffer.allocateDirect(maxOf(maxVideoSize, maxAudioSize))
            val info = MediaCodec.BufferInfo()
            var lastVideoPts = -1L
            var lastAudioPts = -1L
            var videoDone = false
            var audioDone = muxerAudioTrack < 0 || audioTrackIndex < 0
            var lastProgressMs = 0L

            while (coroutineContext.isActive && !(videoDone && audioDone)) {
                val sampleSize = videoExtractor.readSampleData(sampleBuf, 0)
                if (sampleSize < 0) break
                val trackIdx = videoExtractor.sampleTrackIndex
                val rawPts = videoExtractor.sampleTime.coerceAtLeast(0L)

                if (trackIdx == videoTrackIndex) {
                    if (rawPts > trimEndUs) {
                        videoDone = true
                        runCatching { videoExtractor.unselectTrack(videoTrackIndex) }
                    } else {
                        val pts = if (rawPts <= lastVideoPts) lastVideoPts + 1L else rawPts
                        lastVideoPts = pts
                        info.set(0, sampleSize, pts, videoExtractor.sampleFlags)
                        sampleBuf.position(0)
                        sampleBuf.limit(sampleSize)
                        muxer.writeSampleData(muxerVideoTrack, sampleBuf, info)

                        val nowMs = System.currentTimeMillis()
                        if (nowMs - lastProgressMs >= PROGRESS_UPDATE_INTERVAL_MS) {
                            lastProgressMs = nowMs
                            val ratio = (pts.toFloat() / effectiveDurationUs.toFloat()).coerceIn(0f, 1f)
                            onProgress(0.15f + ratio * 0.78f, "Copying lossless stream…")
                        }
                    }
                } else if (trackIdx == audioTrackIndex && muxerAudioTrack >= 0) {
                    val pastEnd = rawPts > trimEndUs || (videoDone && lastVideoPts > 0L && rawPts > lastVideoPts + 100_000L)
                    if (pastEnd) {
                        audioDone = true
                        runCatching { videoExtractor.unselectTrack(audioTrackIndex) }
                    } else {
                        val pts = if (rawPts <= lastAudioPts) lastAudioPts + 1L else rawPts
                        lastAudioPts = pts
                        info.set(0, sampleSize, pts, videoExtractor.sampleFlags)
                        sampleBuf.position(0)
                        sampleBuf.limit(sampleSize)
                        muxer.writeSampleData(muxerAudioTrack, sampleBuf, info)
                    }
                }

                if (videoDone && audioDone) break
                if (!videoExtractor.advance()) break
            }

            muxer.stop()
            muxerStarted = false

            onProgress(0.98f, "Saving to gallery…")
            val galleryUri = exportVideoToMediaStore(
                context = context,
                file = outFile,
                mimeType = container.mimeType
            )
            CropExportState.Success(
                outputPath = outFile.absolutePath,
                fileName = outFile.name,
                savedToGallery = galleryUri != null,
                mediaType = CropMediaType.VIDEO,
                galleryUriString = galleryUri
            )
        } catch (t: Throwable) {
            if (t is InterruptedException || t is kotlinx.coroutines.CancellationException) {
                throw t
            }
            runCatching {
                if (audioTrackIndex >= 0) videoExtractor.unselectTrack(audioTrackIndex)
                videoExtractor.unselectTrack(videoTrackIndex)
                videoExtractor.seekTo(0L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }
            null
        } finally {
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
        }
    }

    private fun isVideoCompatibleWithContainer(
        videoMime: String?,
        container: VideoContainerFormat
    ): Boolean {
        if (videoMime.isNullOrBlank()) return false
        return when (container) {
            VideoContainerFormat.MP4 -> videoMime.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) ||
                videoMime.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, ignoreCase = true)
            VideoContainerFormat.WEBM -> videoMime.equals(MediaFormat.MIMETYPE_VIDEO_VP9, ignoreCase = true) ||
                videoMime.equals(MediaFormat.MIMETYPE_VIDEO_VP8, ignoreCase = true)
            VideoContainerFormat.THREE_GP -> videoMime.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) ||
                videoMime.equals(MediaFormat.MIMETYPE_VIDEO_H263, ignoreCase = true)
        }
    }

    private fun supportsSurface(info: MediaCodecInfo, mimeType: String): Boolean {
        val caps = runCatching { info.getCapabilitiesForType(mimeType) }.getOrNull() ?: return false
        return MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface in caps.colorFormats
    }

    private fun fitDimensionsWithoutUpscale(
        videoCaps: MediaCodecInfo.VideoCapabilities,
        requestedW: Int,
        requestedH: Int,
        maxSourceW: Int,
        maxSourceH: Int
    ): Pair<Int, Int>? {
        val wAlign = videoCaps.widthAlignment.coerceAtLeast(2).let { if (it % 2 == 0) it else it * 2 }
        val hAlign = videoCaps.heightAlignment.coerceAtLeast(2).let { if (it % 2 == 0) it else it * 2 }
        val minW = videoCaps.supportedWidths.lower.coerceAtLeast(wAlign)
        val minH = videoCaps.supportedHeights.lower.coerceAtLeast(hAlign)
        val maxW = videoCaps.supportedWidths.upper.coerceAtMost(maxSourceW)
        val maxH = videoCaps.supportedHeights.upper.coerceAtMost(maxSourceH)

        if (maxW < minW || maxH < minH) return null

        fun alignDown(v: Int, align: Int, minVal: Int): Int {
            return ((v / align) * align).coerceAtLeast(minVal)
        }

        val w0 = alignDown(requestedW.coerceIn(minW, maxW), wAlign, minW)
        val h0 = alignDown(requestedH.coerceIn(minH, maxH), hAlign, minH)
        if (videoCaps.isSizeSupported(w0, h0)) return w0 to h0

        val scales = listOf(0.85f, 0.75f, 0.5f, 0.35f)
        for (s in scales) {
            val sw = alignDown((requestedW * s).roundToInt().coerceIn(minW, maxW), wAlign, minW)
            val sh = alignDown((requestedH * s).roundToInt().coerceIn(minH, maxH), hAlign, minH)
            if (videoCaps.isSizeSupported(sw, sh)) return sw to sh
        }
        return null
    }

    private fun isAudioCompatibleWithContainer(
        audioMime: String?,
        container: VideoContainerFormat
    ): Boolean {
        if (audioMime.isNullOrBlank()) return false
        return when (container) {
            VideoContainerFormat.MP4 -> audioMime.equals(MediaFormat.MIMETYPE_AUDIO_AAC, ignoreCase = true)
            VideoContainerFormat.WEBM -> audioMime.equals(MediaFormat.MIMETYPE_AUDIO_OPUS, ignoreCase = true) ||
                audioMime.equals(MediaFormat.MIMETYPE_AUDIO_VORBIS, ignoreCase = true)
            VideoContainerFormat.THREE_GP -> audioMime.equals(MediaFormat.MIMETYPE_AUDIO_AAC, ignoreCase = true) ||
                audioMime.equals(MediaFormat.MIMETYPE_AUDIO_AMR_NB, ignoreCase = true) ||
                audioMime.equals(MediaFormat.MIMETYPE_AUDIO_AMR_WB, ignoreCase = true)
        }
    }

    private fun exportVideoToMediaStore(
        context: Context,
        file: File,
        mimeType: String
    ): String? {
        if (!file.exists() || file.length() <= 0L) return null
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Video.Media.MIME_TYPE, mimeType)
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/FrameScope")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            var copiedViaChannel = false
            resolver.openFileDescriptor(uri, "w")?.use { pfd ->
                FileInputStream(file).channel.use { src ->
                    FileOutputStream(pfd.fileDescriptor).channel.use { dst ->
                        val total = src.size()
                        var transferred = 0L
                        val chunk = 16L * 1024L * 1024L
                        while (transferred < total) {
                            val written = src.transferTo(transferred, chunk, dst)
                            if (written <= 0L) break
                            transferred += written
                        }
                        copiedViaChannel = transferred >= total
                    }
                }
            }
            if (!copiedViaChannel) {
                resolver.openOutputStream(uri)?.use { out ->
                    file.inputStream().use { input -> input.copyTo(out, bufferSize = 2 * 1024 * 1024) }
                }
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            uri.toString()
        } catch (_: Throwable) {
            resolver.delete(uri, null, null)
            null
        }
    }

    private class EglCropSurface(
        private val appContext: Context,
        encoderSurface: Surface,
        cropRect: NormalizedCropRect,
        private val rotationDegrees: Int,
        private val outputWidth: Int,
        private val outputHeight: Int,
        private val useNearestFiltering: Boolean,
        private val pipOverlays: List<PipExportSpec> = emptyList(),
        private val greenScreenConfig: GreenScreenConfig? = null
    ) {
        private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        private var textureId = 0
        private var program = 0
        private var aPosHandle = 0
        private var aTexHandle = 0
        private var uStMatrixHandle = 0
        private var uOpacityHandle = 0
        private var uGsModeHandle = -1
        private var uGsThresholdHandle = -1
        private var uGsMaskStrengthHandle = -1
        private var uGsEdgeRefinementHandle = -1
        private var uGsEdgeSmoothnessHandle = -1
        private var uGsFeatherHandle = -1
        private var uGsSpillSuppressionHandle = -1
        private var uGsRefColorHandle = -1
        private var uGsTexelStepHandle = -1
        private var surfaceTexture: SurfaceTexture? = null

        private var pip2dProgram = 0
        private var p2dPosHandle = 0
        private var p2dTexHandle = 0
        private var p2dStMatrixHandle = 0
        private var p2dOpacityHandle = 0
        private val identityMatrix = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
        private val pipRenderers = mutableListOf<PipGlRenderer>()

        private val frameSync = Object()
        private var pendingFrameCount = 0

        private val stMatrix = FloatArray(16)
        private val vertexBuffer: FloatBuffer
        private val texBuffer: FloatBuffer

        private interface PipGlRenderer {
            fun drawIfActive(timelineMs: Long)
            fun release()
        }

        init {
            val positions = floatArrayOf(
                -1f, -1f,
                 1f, -1f,
                -1f,  1f,
                 1f,  1f
            )
            vertexBuffer = ByteBuffer.allocateDirect(positions.size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .apply {
                    put(positions)
                    position(0)
                }

            val displayCorners = arrayOf(
                cropRect.left to cropRect.bottom,
                cropRect.right to cropRect.bottom,
                cropRect.left to cropRect.top,
                cropRect.right to cropRect.top
            )
            val texCoords = FloatArray(8)
            for (i in 0 until 4) {
                val (dx, dy) = displayCorners[i]
                val (rx, ry) = when (rotationDegrees) {
                    90 -> dy to (1f - dx)
                    180 -> (1f - dx) to (1f - dy)
                    270 -> (1f - dy) to dx
                    else -> dx to dy
                }
                texCoords[i * 2] = rx.coerceIn(0f, 1f)
                texCoords[i * 2 + 1] = (1f - ry).coerceIn(0f, 1f)
            }
            texBuffer = ByteBuffer.allocateDirect(texCoords.size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .apply {
                    put(texCoords)
                    position(0)
                }

            initEgl(encoderSurface)
        }

        private fun initEgl(encoderSurface: Surface) {
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            check(eglDisplay != EGL14.EGL_NO_DISPLAY) { "Unable to acquire EGLDisplay." }

            val version = IntArray(2)
            check(EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
                "Unable to initialize EGL14."
            }

            val configAttribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGLExt.EGL_RECORDABLE_ANDROID, 1,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            check(EGL14.eglChooseConfig(eglDisplay, configAttribs, 0, configs, 0, 1, numConfigs, 0)) {
                "Unable to choose EGLConfig."
            }
            val config = configs[0] ?: error("No matching EGLConfig found.")

            val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            eglContext = EGL14.eglCreateContext(eglDisplay, config, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            check(eglContext != EGL14.EGL_NO_CONTEXT) { "Unable to create EGLContext." }

            val surfAttribs = intArrayOf(EGL14.EGL_NONE)
            eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, config, encoderSurface, surfAttribs, 0)
            check(eglSurface != EGL14.EGL_NO_SURFACE) { "Unable to create EGLWindowSurface." }
        }

        fun makeCurrent() {
            check(EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
                "eglMakeCurrent failed."
            }
            setupGlShader()
            if (pipOverlays.isNotEmpty()) {
                setupPip2dShader()
                pipOverlays.forEach { spec ->
                    runCatching { createPipRenderer(spec) }
                        .getOrNull()
                        ?.let { pipRenderers.add(it) }
                }
            }
        }

        fun createSurfaceTexture(handler: Handler): SurfaceTexture {
            val textures = IntArray(1)
            GLES20.glGenTextures(1, textures, 0)
            textureId = textures[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
            val filter = if (useNearestFiltering) GLES20.GL_NEAREST.toFloat() else GLES20.GL_LINEAR.toFloat()
            GLES20.glTexParameterf(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, filter)
            GLES20.glTexParameterf(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, filter)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            return SurfaceTexture(textureId).also { st ->
                st.setOnFrameAvailableListener({
                    synchronized(frameSync) {
                        pendingFrameCount++
                        frameSync.notifyAll()
                    }
                }, handler)
                surfaceTexture = st
            }
        }

        fun notifyStop() {
            synchronized(frameSync) {
                frameSync.notifyAll()
            }
        }

        fun awaitNewImage(stopRequested: AtomicBoolean): Boolean {
            synchronized(frameSync) {
                val deadline = System.currentTimeMillis() + 3_000L
                while (pendingFrameCount <= 0) {
                    if (stopRequested.get()) return false
                    val remaining = deadline - System.currentTimeMillis()
                    if (remaining <= 0L) {
                        error("Timed out waiting for decoded video frame.")
                    }
                    frameSync.wait(minOf(remaining, 250L))
                }
                pendingFrameCount = 0
            }
            surfaceTexture?.updateTexImage()
            return true
        }

        fun drawCroppedFrame(ptsUs: Long) {
            val st = surfaceTexture ?: return
            st.getTransformMatrix(stMatrix)

            val gs = greenScreenConfig
            if (gs != null) {
                GLES20.glClearColor(0f, 1f, 0f, 1f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            }
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glUseProgram(program)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
            GLES20.glUniform1f(uOpacityHandle, 1f)
            GLES20.glUniformMatrix4fv(uStMatrixHandle, 1, false, stMatrix, 0)
            if (gs != null) {
                if (uGsModeHandle >= 0) GLES20.glUniform1i(uGsModeHandle, gs.mode.shaderId)
                if (uGsThresholdHandle >= 0) GLES20.glUniform1f(uGsThresholdHandle, gs.threshold)
                if (uGsMaskStrengthHandle >= 0) GLES20.glUniform1f(uGsMaskStrengthHandle, gs.maskStrength)
                if (uGsEdgeRefinementHandle >= 0) GLES20.glUniform1f(uGsEdgeRefinementHandle, gs.edgeRefinement)
                if (uGsEdgeSmoothnessHandle >= 0) GLES20.glUniform1f(uGsEdgeSmoothnessHandle, gs.edgeSmoothness)
                if (uGsFeatherHandle >= 0) GLES20.glUniform1f(uGsFeatherHandle, gs.feather)
                if (uGsSpillSuppressionHandle >= 0) GLES20.glUniform1f(uGsSpillSuppressionHandle, gs.spillSuppression)
                if (uGsRefColorHandle >= 0) GLES20.glUniform3f(uGsRefColorHandle, gs.refR, gs.refG, gs.refB)
                if (uGsTexelStepHandle >= 0) {
                    val needsSpatial = gs.edgeSmoothness > 0.01f || gs.edgeRefinement > 0.01f || gs.feather > 0.05f
                    if (needsSpatial) {
                        val baseScale = (minOf(outputWidth, outputHeight) / 480f).coerceIn(1f, 3.5f)
                        val radiusPx = ((gs.edgeSmoothness * 1.6f + gs.edgeRefinement * 1.0f + gs.feather * 1.1f) * baseScale)
                            .coerceIn(1f, 5f)
                        val normRot = ((rotationDegrees % 360) + 360) % 360
                        val texW = if (normRot == 90 || normRot == 270) outputHeight.toFloat() else outputWidth.toFloat()
                        val texH = if (normRot == 90 || normRot == 270) outputWidth.toFloat() else outputHeight.toFloat()
                        GLES20.glUniform2f(
                            uGsTexelStepHandle,
                            radiusPx / texW.coerceAtLeast(1f),
                            radiusPx / texH.coerceAtLeast(1f)
                        )
                    } else {
                        GLES20.glUniform2f(uGsTexelStepHandle, 0f, 0f)
                    }
                }
            }

            vertexBuffer.position(0)
            GLES20.glVertexAttribPointer(aPosHandle, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)
            GLES20.glEnableVertexAttribArray(aPosHandle)

            texBuffer.position(0)
            GLES20.glVertexAttribPointer(aTexHandle, 2, GLES20.GL_FLOAT, false, 0, texBuffer)
            GLES20.glEnableVertexAttribArray(aTexHandle)

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            if (pipRenderers.isNotEmpty()) {
                val timelineMs = ptsUs / 1_000L
                GLES20.glEnable(GLES20.GL_BLEND)
                GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                pipRenderers.forEach { it.drawIfActive(timelineMs) }
                GLES20.glDisable(GLES20.GL_BLEND)
            }

            EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, ptsUs * 1_000L)
            EGL14.eglSwapBuffers(eglDisplay, eglSurface)
        }

        private fun buildPipQuadVertexBuffer(spec: PipExportSpec): FloatBuffer {
            val outAspect = outputWidth.toFloat() / outputHeight.toFloat().coerceAtLeast(1f)
            val pipCropAspect = ((spec.cropRect.widthFraction * spec.displayWidth) /
                (spec.cropRect.heightFraction * spec.displayHeight).coerceAtLeast(1f))
                .coerceIn(0.05f, 20f)
            val wFrac = spec.boxWidthFraction.coerceIn(0.05f, 1.5f)
            val hFrac = (wFrac * outAspect) / pipCropAspect
            val leftNdc = (spec.boxCenterX - wFrac * 0.5f) * 2f - 1f
            val rightNdc = (spec.boxCenterX + wFrac * 0.5f) * 2f - 1f
            val topNdc = 1f - (spec.boxCenterY - hFrac * 0.5f) * 2f
            val bottomNdc = 1f - (spec.boxCenterY + hFrac * 0.5f) * 2f
            val verts = floatArrayOf(
                leftNdc, bottomNdc,
                rightNdc, bottomNdc,
                leftNdc, topNdc,
                rightNdc, topNdc
            )
            return ByteBuffer.allocateDirect(verts.size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .apply {
                    put(verts)
                    position(0)
                }
        }

        private fun createPipRenderer(spec: PipExportSpec): PipGlRenderer? {
            val quadVerts = buildPipQuadVertexBuffer(spec)
            if (spec.mediaType == CropMediaType.IMAGE) {
                val src = ImageDecoder.createSource(appContext.contentResolver, spec.uri)
                val bmp = ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = false
                    val maxSide = maxOf(outputWidth, outputHeight, 512)
                    val w = info.size.width
                    val h = info.size.height
                    val scale = (maxSide.toFloat() / maxOf(w, h).coerceAtLeast(1).toFloat()).coerceAtMost(1f)
                    if (scale < 0.99f) {
                        decoder.setTargetSize(
                            (w * scale).roundToInt().coerceAtLeast(1),
                            (h * scale).roundToInt().coerceAtLeast(1)
                        )
                    }
                }
                val textures = IntArray(1)
                GLES20.glGenTextures(1, textures, 0)
                val texId = textures[0]
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
                bmp.recycle()

                val uvs = floatArrayOf(
                    spec.cropRect.left, spec.cropRect.bottom,
                    spec.cropRect.right, spec.cropRect.bottom,
                    spec.cropRect.left, spec.cropRect.top,
                    spec.cropRect.right, spec.cropRect.top
                )
                val uvBuf = ByteBuffer.allocateDirect(uvs.size * 4)
                    .order(ByteOrder.nativeOrder())
                    .asFloatBuffer()
                    .apply {
                        put(uvs)
                        position(0)
                    }
                val totalDurMs = spec.segments.sumOf { it.durationMs }.coerceAtLeast(1L)
                return object : PipGlRenderer {
                    override fun drawIfActive(timelineMs: Long) {
                        val rel = timelineMs - spec.timelineStartMs
                        if (rel < 0L || rel > totalDurMs) return
                        GLES20.glUseProgram(pip2dProgram)
                        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
                        GLES20.glUniform1f(p2dOpacityHandle, spec.opacity.coerceIn(0f, 1f))
                        GLES20.glUniformMatrix4fv(p2dStMatrixHandle, 1, false, identityMatrix, 0)
                        quadVerts.position(0)
                        GLES20.glVertexAttribPointer(p2dPosHandle, 2, GLES20.GL_FLOAT, false, 0, quadVerts)
                        GLES20.glEnableVertexAttribArray(p2dPosHandle)
                        uvBuf.position(0)
                        GLES20.glVertexAttribPointer(p2dTexHandle, 2, GLES20.GL_FLOAT, false, 0, uvBuf)
                        GLES20.glEnableVertexAttribArray(p2dTexHandle)
                        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                    }

                    override fun release() {
                        runCatching { GLES20.glDeleteTextures(1, intArrayOf(texId), 0) }
                    }
                }
            } else {
                return PipVideoGlRenderer(appContext, spec, quadVerts)
            }
        }

        private inner class PipVideoGlRenderer(
            context: Context,
            private val spec: PipExportSpec,
            private val quadVerts: FloatBuffer
        ) : PipGlRenderer {
            private val pipExtractor = MediaExtractor()
            private var pipPfd: ParcelFileDescriptor? = null
            private var pipDecoder: MediaCodec? = null
            private var pipSurfaceTex: SurfaceTexture? = null
            private var pipSurface: Surface? = null
            private var pipTexId = 0
            private val pipStMatrix = FloatArray(16)
            private val pipUvBuf: FloatBuffer
            private var pipRotation = 0
            private val pipTotalDurMs = spec.segments.sumOf { it.durationMs }.coerceAtLeast(1L)
            private var currentSegIdx = 0
            private var lastDecodedPtsUs = Long.MIN_VALUE
            private var hasFrame = false
            private var decoderInputEos = false
            private var decoderOutputEos = false
            private val bufInfo = MediaCodec.BufferInfo()

            init {
                pipPfd = openExtractorDataSource(context, spec.uri, pipExtractor)
                var vIdx = -1
                var vFmt: MediaFormat? = null
                for (i in 0 until pipExtractor.trackCount) {
                    val f = pipExtractor.getTrackFormat(i)
                    val m = f.getString(MediaFormat.KEY_MIME) ?: continue
                    if (m.startsWith("video/")) {
                        vIdx = i
                        vFmt = f
                        pipRotation = if (f.containsKey(MediaFormat.KEY_ROTATION)) f.getInteger(MediaFormat.KEY_ROTATION) else 0
                        break
                    }
                }
                check(vIdx >= 0 && vFmt != null) { "Missing PIP video track." }
                pipExtractor.selectTrack(vIdx)
                val firstStartUs = (spec.segments.firstOrNull()?.sourceStartMs ?: 0L) * 1_000L
                if (firstStartUs > 0L) {
                    pipExtractor.seekTo(firstStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                }

                val texs = IntArray(1)
                GLES20.glGenTextures(1, texs, 0)
                pipTexId = texs[0]
                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, pipTexId)
                GLES20.glTexParameterf(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR.toFloat())
                GLES20.glTexParameterf(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR.toFloat())
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

                pipSurfaceTex = SurfaceTexture(pipTexId)
                pipSurface = Surface(pipSurfaceTex)

                val mime = vFmt.getString(MediaFormat.KEY_MIME)!!
                val codec = MediaCodec.createDecoderByType(mime)
                val decFmt = MediaFormat(vFmt).apply {
                    if (containsKey(MediaFormat.KEY_ROTATION)) setInteger(MediaFormat.KEY_ROTATION, 0)
                }
                codec.configure(decFmt, pipSurface, null, 0)
                codec.start()
                pipDecoder = codec

                val normRot = ((pipRotation % 360) + 360) % 360
                val corners = arrayOf(
                    spec.cropRect.left to spec.cropRect.bottom,
                    spec.cropRect.right to spec.cropRect.bottom,
                    spec.cropRect.left to spec.cropRect.top,
                    spec.cropRect.right to spec.cropRect.top
                )
                val texCoords = FloatArray(8)
                for (i in 0 until 4) {
                    val (dx, dy) = corners[i]
                    val (rx, ry) = when (normRot) {
                        90 -> dy to (1f - dx)
                        180 -> (1f - dx) to (1f - dy)
                        270 -> (1f - dy) to dx
                        else -> dx to dy
                    }
                    texCoords[i * 2] = rx.coerceIn(0f, 1f)
                    texCoords[i * 2 + 1] = (1f - ry).coerceIn(0f, 1f)
                }
                pipUvBuf = ByteBuffer.allocateDirect(texCoords.size * 4)
                    .order(ByteOrder.nativeOrder())
                    .asFloatBuffer()
                    .apply {
                        put(texCoords)
                        position(0)
                    }
            }

            private fun resolveTargetSegmentAndSourceUs(relMs: Long): Pair<Int, Long> {
                if (spec.segments.isEmpty()) return 0 to (relMs * 1_000L)
                var acc = 0L
                for (i in spec.segments.indices) {
                    val seg = spec.segments[i]
                    val dur = seg.durationMs
                    if (relMs <= acc + dur || i == spec.segments.lastIndex) {
                        val sMs = (seg.sourceStartMs + (relMs - acc)).coerceIn(seg.sourceStartMs, seg.sourceEndMs)
                        return i to (sMs * 1_000L)
                    }
                    acc += dur
                }
                val last = spec.segments.last()
                return spec.segments.lastIndex to (last.sourceEndMs * 1_000L)
            }

            override fun drawIfActive(timelineMs: Long) {
                val relMs = timelineMs - spec.timelineStartMs
                if (relMs < 0L || relMs > pipTotalDurMs) return
                val codec = pipDecoder ?: return
                val st = pipSurfaceTex ?: return

                val (targetSeg, targetSourceUs) = resolveTargetSegmentAndSourceUs(relMs)
                if (targetSeg != currentSegIdx) {
                    currentSegIdx = targetSeg
                    runCatching {
                        codec.flush()
                        pipExtractor.seekTo(targetSourceUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                        decoderInputEos = false
                        decoderOutputEos = false
                        lastDecodedPtsUs = Long.MIN_VALUE
                    }
                }

                var guard = 0
                while (!decoderOutputEos && lastDecodedPtsUs < targetSourceUs - 16_000L && guard++ < 48) {
                    if (!decoderInputEos) {
                        val inIdx = codec.dequeueInputBuffer(2_000L)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx)
                            val sampleSize = if (inBuf != null) pipExtractor.readSampleData(inBuf, 0) else -1
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                decoderInputEos = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, sampleSize, pipExtractor.sampleTime.coerceAtLeast(0L), 0)
                                pipExtractor.advance()
                            }
                        }
                    }
                    val outIdx = codec.dequeueOutputBuffer(bufInfo, 4_000L)
                    if (outIdx >= 0) {
                        if ((bufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            decoderOutputEos = true
                        }
                        val pts = bufInfo.presentationTimeUs
                        val render = bufInfo.size > 0 && pts >= targetSourceUs - 60_000L
                        codec.releaseOutputBuffer(outIdx, render)
                        if (render) {
                            lastDecodedPtsUs = pts
                            runCatching { st.updateTexImage() }
                            hasFrame = true
                        }
                    }
                }
                if (!hasFrame) return

                st.getTransformMatrix(pipStMatrix)
                GLES20.glUseProgram(program)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, pipTexId)
                GLES20.glUniform1f(uOpacityHandle, spec.opacity.coerceIn(0f, 1f))
                GLES20.glUniformMatrix4fv(uStMatrixHandle, 1, false, pipStMatrix, 0)
                quadVerts.position(0)
                GLES20.glVertexAttribPointer(aPosHandle, 2, GLES20.GL_FLOAT, false, 0, quadVerts)
                GLES20.glEnableVertexAttribArray(aPosHandle)
                pipUvBuf.position(0)
                GLES20.glVertexAttribPointer(aTexHandle, 2, GLES20.GL_FLOAT, false, 0, pipUvBuf)
                GLES20.glEnableVertexAttribArray(aTexHandle)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            }

            override fun release() {
                runCatching { pipDecoder?.stop() }
                runCatching { pipDecoder?.release() }
                runCatching { pipSurface?.release() }
                runCatching { pipSurfaceTex?.release() }
                runCatching { pipExtractor.release() }
                runCatching { pipPfd?.close() }
                if (pipTexId != 0) {
                    runCatching { GLES20.glDeleteTextures(1, intArrayOf(pipTexId), 0) }
                }
            }
        }

        private fun setupGlShader() {
            val vertexSrc = """
                precision highp float;
                attribute vec4 aPosition;
                attribute vec4 aTextureCoord;
                uniform mat4 uSTMatrix;
                varying vec2 vTextureCoord;
                void main() {
                    gl_Position = aPosition;
                    vTextureCoord = (uSTMatrix * aTextureCoord).xy;
                }
            """.trimIndent()

            val fragmentSrc = if (greenScreenConfig != null) {
                GreenScreenProcessor.GREEN_SCREEN_FRAGMENT_SHADER
            } else {
                """
                #extension GL_OES_EGL_image_external : require
                #ifdef GL_FRAGMENT_PRECISION_HIGH
                precision highp float;
                #else
                precision mediump float;
                #endif
                varying vec2 vTextureCoord;
                uniform samplerExternalOES sTexture;
                uniform float uOpacity;
                void main() {
                    vec4 c = texture2D(sTexture, vTextureCoord);
                    gl_FragColor = vec4(c.rgb, c.a * uOpacity);
                }
                """.trimIndent()
            }

            val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSrc)
            val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
            program = GLES20.glCreateProgram()
            GLES20.glAttachShader(program, vs)
            GLES20.glAttachShader(program, fs)
            GLES20.glLinkProgram(program)
            GLES20.glDeleteShader(vs)
            GLES20.glDeleteShader(fs)

            val linkStatus = IntArray(1)
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linkStatus, 0)
            check(linkStatus[0] == GLES20.GL_TRUE) {
                "GL program link failed: ${GLES20.glGetProgramInfoLog(program)}"
            }

            aPosHandle = GLES20.glGetAttribLocation(program, "aPosition")
            aTexHandle = GLES20.glGetAttribLocation(program, "aTextureCoord")
            uStMatrixHandle = GLES20.glGetUniformLocation(program, "uSTMatrix")
            uOpacityHandle = GLES20.glGetUniformLocation(program, "uOpacity")
            if (greenScreenConfig != null) {
                uGsModeHandle = GLES20.glGetUniformLocation(program, "uMode")
                uGsThresholdHandle = GLES20.glGetUniformLocation(program, "uThreshold")
                uGsMaskStrengthHandle = GLES20.glGetUniformLocation(program, "uMaskStrength")
                uGsEdgeRefinementHandle = GLES20.glGetUniformLocation(program, "uEdgeRefinement")
                uGsEdgeSmoothnessHandle = GLES20.glGetUniformLocation(program, "uEdgeSmoothness")
                uGsFeatherHandle = GLES20.glGetUniformLocation(program, "uFeather")
                uGsSpillSuppressionHandle = GLES20.glGetUniformLocation(program, "uSpillSuppression")
                uGsRefColorHandle = GLES20.glGetUniformLocation(program, "uRefColor")
                uGsTexelStepHandle = GLES20.glGetUniformLocation(program, "uTexelStep")
            }

            GLES20.glViewport(0, 0, outputWidth, outputHeight)
            GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
            GLES20.glScissor(0, 0, outputWidth, outputHeight)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glDisable(GLES20.GL_DITHER)
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glDisable(GLES20.GL_STENCIL_TEST)
            GLES20.glDisable(GLES20.GL_CULL_FACE)
            GLES20.glUseProgram(program)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        }

        private fun setupPip2dShader() {
            val vertexSrc = """
                precision highp float;
                attribute vec4 aPosition;
                attribute vec4 aTextureCoord;
                uniform mat4 uSTMatrix;
                varying vec2 vTextureCoord;
                void main() {
                    gl_Position = aPosition;
                    vTextureCoord = (uSTMatrix * aTextureCoord).xy;
                }
            """.trimIndent()
            val fragmentSrc = """
                precision mediump float;
                varying vec2 vTextureCoord;
                uniform sampler2D sTexture;
                uniform float uOpacity;
                void main() {
                    vec4 c = texture2D(sTexture, vTextureCoord);
                    gl_FragColor = vec4(c.rgb, c.a * uOpacity);
                }
            """.trimIndent()
            val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSrc)
            val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
            pip2dProgram = GLES20.glCreateProgram()
            GLES20.glAttachShader(pip2dProgram, vs)
            GLES20.glAttachShader(pip2dProgram, fs)
            GLES20.glLinkProgram(pip2dProgram)
            GLES20.glDeleteShader(vs)
            GLES20.glDeleteShader(fs)

            p2dPosHandle = GLES20.glGetAttribLocation(pip2dProgram, "aPosition")
            p2dTexHandle = GLES20.glGetAttribLocation(pip2dProgram, "aTextureCoord")
            p2dStMatrixHandle = GLES20.glGetUniformLocation(pip2dProgram, "uSTMatrix")
            p2dOpacityHandle = GLES20.glGetUniformLocation(pip2dProgram, "uOpacity")
        }

        private fun compileShader(type: Int, src: String): Int {
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, src)
            GLES20.glCompileShader(shader)
            val status = IntArray(1)
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
            check(status[0] == GLES20.GL_TRUE) {
                "Shader compile failed: ${GLES20.glGetShaderInfoLog(shader)}"
            }
            return shader
        }

        fun release() {
            pipRenderers.forEach { it.release() }
            pipRenderers.clear()
            if (pip2dProgram != 0) {
                runCatching { GLES20.glDeleteProgram(pip2dProgram) }
                pip2dProgram = 0
            }
            if (program != 0) {
                runCatching { GLES20.glDeleteProgram(program) }
                program = 0
            }
            if (textureId != 0) {
                runCatching { GLES20.glDeleteTextures(1, intArrayOf(textureId), 0) }
                textureId = 0
            }
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (eglSurface != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglDestroySurface(eglDisplay, eglSurface)
                }
                if (eglContext != EGL14.EGL_NO_CONTEXT) {
                    EGL14.eglDestroyContext(eglDisplay, eglContext)
                }
                EGL14.eglTerminate(eglDisplay)
            }
            eglSurface = EGL14.EGL_NO_SURFACE
            eglContext = EGL14.EGL_NO_CONTEXT
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }
    }
}
