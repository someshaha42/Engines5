package com.example.framescope.encoding

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.Surface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class NativeVideoEncoder(
    private val tab: EncodingTab,
    private val width: Int,
    private val height: Int,
    private val existingProjectVideoBitrate: Int,
    private val muxer: NativeMuxer,
    private val preferredFrameRate: Int = 60,
    private val iFrameIntervalSeconds: Int = EncodingSpec.DEFAULT_I_FRAME_INTERVAL_SECONDS,
    private val keyframeIntervalSeconds: Int = EncodingSpec.DEFAULT_KEYFRAME_INTERVAL_SECONDS,
    private val idrIntervalSeconds: Int = EncodingSpec.DEFAULT_IDR_INTERVAL_SECONDS,
    private val maxBFrames: Int = EncodingSpec.DEFAULT_B_FRAMES,
    private val onFatalError: (Throwable) -> Unit
) {
    private data class ResolvedEncoderSpec(
        val codecName: String?,
        val width: Int,
        val height: Int,
        val bitrateBps: Int,
        val frameRate: Int,
        val bitrateMode: Int?,
        val operatingRate: Int?
    )

    private data class ConfigAttempt(
        val bitrateMode: Int?,
        val operatingRate: Int?,
        val priority: Int?,
        val includeColorMetadata: Boolean,
        val maxBFrames: Int
    )

    private val stopped = AtomicBoolean(false)
    private val errorReported = AtomicBoolean(false)
    private val eosLatch = CountDownLatch(1)
    private var codec: MediaCodec? = null
    private var encoderThread: HandlerThread? = null
    private var callbackHandler: Handler? = null

    val activeTab: EncodingTab = tab
    private val activeMime: String = tab.mimeType
    private val resolvedSpec: ResolvedEncoderSpec = resolveOptimalHardwareSpec()
    val configuredWidth: Int = resolvedSpec.width
    val configuredHeight: Int = resolvedSpec.height
    val configuredBitrateBps: Int = resolvedSpec.bitrateBps

    lateinit var inputSurface: Surface
        private set

    fun start() {
        val thread = HandlerThread(
            "VideoEncoderThread",
            Process.THREAD_PRIORITY_DISPLAY
        ).apply { start() }
        encoderThread = thread
        val handler = Handler(thread.looper)
        callbackHandler = handler

        var mediaCodec: MediaCodec? = null
        try {
            mediaCodec = if (resolvedSpec.codecName != null) {
                MediaCodec.createByCodecName(resolvedSpec.codecName)
            } else {
                MediaCodec.createEncoderByType(activeMime)
            }
            configureNativeCodec(mediaCodec, handler)
            val surface = mediaCodec.createInputSurface()
            inputSurface = surface
            codec = mediaCodec
            mediaCodec.start()
            runCatching {
                mediaCodec.setParameters(
                    Bundle().apply {
                        putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, configuredBitrateBps)
                    }
                )
            }
            scheduleSyncFrameIfNeeded(mediaCodec, handler)
        } catch (t: Throwable) {
            runCatching { mediaCodec?.stop() }
            runCatching { mediaCodec?.release() }
            if (::inputSurface.isInitialized) {
                runCatching { inputSurface.release() }
            }
            encoderThread?.quitSafely()
            encoderThread = null
            callbackHandler = null
            throw t
        }
    }

    private fun attachCallback(mediaCodec: MediaCodec, handler: Handler) {
        mediaCodec.setCallback(
            object : MediaCodec.Callback() {
                override fun onInputBufferAvailable(codec: MediaCodec, index: Int) {
                    // Surface-input encoder: frames come directly from VirtualDisplay Surface.
                }

                override fun onOutputBufferAvailable(
                    codec: MediaCodec,
                    index: Int,
                    info: MediaCodec.BufferInfo
                ) {
                    if (stopped.get()) {
                        runCatching { codec.releaseOutputBuffer(index, false) }
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            eosLatch.countDown()
                        }
                        return
                    }
                    try {
                        val output = codec.getOutputBuffer(index)
                        if (output != null && info.size > 0) {
                            output.position(info.offset)
                            output.limit(info.offset + info.size)
                            muxer.writeVideo(output, info)
                        }
                    } catch (_: IllegalStateException) {
                        // Codec stopped during teardown
                    } catch (t: Throwable) {
                        reportError(t)
                    } finally {
                        runCatching { codec.releaseOutputBuffer(index, false) }
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            eosLatch.countDown()
                        }
                    }
                }

                override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) {
                    if (stopped.get()) return
                    try {
                        validateVideoOutputFormat(format)
                        muxer.addVideoTrack(format)
                    } catch (t: Throwable) {
                        reportError(t)
                    }
                }

                override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
                    eosLatch.countDown()
                    reportError(e)
                }
            },
            handler
        )
    }

    private fun configureNativeCodec(mediaCodec: MediaCodec, handler: Handler) {
        val safeBFrames = maxBFrames.coerceAtLeast(0)
        val safeIFrameSec = iFrameIntervalSeconds.coerceAtLeast(1)
        val bFrameCandidates = if (safeBFrames > 0) listOf(safeBFrames, 0) else listOf(0)
        val cbrMode = MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
        val attempts = buildList {
            for (bFrames in bFrameCandidates) {
                if (resolvedSpec.operatingRate != null) {
                    add(ConfigAttempt(cbrMode, resolvedSpec.operatingRate, 0, true, bFrames))
                    add(ConfigAttempt(cbrMode, resolvedSpec.operatingRate, 0, false, bFrames))
                }
                add(ConfigAttempt(cbrMode, null, 0, true, bFrames))
                add(ConfigAttempt(cbrMode, null, null, false, bFrames))
            }
        }.distinct()

        val cacheKey = "${resolvedSpec.codecName ?: "default"}|$activeMime|$safeIFrameSec|$safeBFrames|CBR"
        val cachedIdx = verifiedConfigIndexCache[cacheKey]
        val orderedIndices = if (cachedIdx != null && cachedIdx in attempts.indices) {
            listOf(cachedIdx) + attempts.indices.filter { it != cachedIdx }
        } else {
            attempts.indices.toList()
        }

        var currentCodec = mediaCodec
        var lastError: Throwable? = null
        for ((loopPos, attemptIdx) in orderedIndices.withIndex()) {
            val attempt = attempts[attemptIdx]
            val format = MediaFormat.createVideoFormat(
                activeMime,
                configuredWidth,
                configuredHeight
            )
            EncodingSpec.configureVideoFormat(
                format = format,
                existingProjectVideoBitrate = configuredBitrateBps,
                bitrateMode = attempt.bitrateMode,
                frameRate = resolvedSpec.frameRate,
                operatingRate = attempt.operatingRate,
                priority = attempt.priority,
                includeColorMetadata = attempt.includeColorMetadata,
                iFrameIntervalSeconds = safeIFrameSec,
                maxBFrames = attempt.maxBFrames
            )

            val result = runCatching {
                if (loopPos > 0) {
                    runCatching { currentCodec.release() }
                    currentCodec = if (resolvedSpec.codecName != null) {
                        MediaCodec.createByCodecName(resolvedSpec.codecName)
                    } else {
                        MediaCodec.createEncoderByType(activeMime)
                    }
                    codec = currentCodec
                }
                attachCallback(currentCodec, handler)
                currentCodec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
            if (result.isSuccess) {
                muxer.setVideoBFramesEnabled(attempt.maxBFrames > 0)
                verifiedConfigIndexCache[cacheKey] = attemptIdx
                return
            }
            lastError = result.exceptionOrNull()
        }
        throw lastError ?: IllegalStateException("Unable to configure ${tab.displayName} encoder.")
    }

    private fun resolveOptimalHardwareSpec(): ResolvedEncoderSpec {
        val safeFps = preferredFrameRate.coerceAtLeast(1)
        val requestedW = (width and 1.inv()).coerceAtLeast(16)
        val requestedH = (height and 1.inv()).coerceAtLeast(16)
        val requestedPoint = MediaCodecInfo.VideoCapabilities.PerformancePoint(requestedW, requestedH, safeFps)

        data class ScoredHwCandidate(
            val score: Int,
            val spec: ResolvedEncoderSpec
        )

        val hardwareMatches = cachedCodecInfos
            .asSequence()
            .filter { info ->
                !info.isAlias &&
                    info.isEncoder &&
                    info.isHardwareAccelerated &&
                    !info.isSoftwareOnly &&
                    info.supportedTypes.any { it.equals(activeMime, ignoreCase = true) }
            }
            .mapNotNull { info ->
                val caps = runCatching { info.getCapabilitiesForType(activeMime) }.getOrNull() ?: return@mapNotNull null
                if (MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface !in caps.colorFormats) {
                    return@mapNotNull null
                }
                val videoCaps = caps.videoCapabilities ?: return@mapNotNull null
                val (alignedW, alignedH) = fitEncoderDimensions(videoCaps, requestedW, requestedH) ?: return@mapNotNull null

                val lowBps = videoCaps.bitrateRange.lower.coerceAtLeast(250_000)
                val highBps = videoCaps.bitrateRange.upper.coerceAtLeast(lowBps)
                val safeBitrate = existingProjectVideoBitrate.coerceIn(lowBps, highBps)

                val bitrateMode = MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR

                val coversRate = runCatching {
                    videoCaps.areSizeAndRateSupported(alignedW, alignedH, safeFps.toDouble())
                }.getOrDefault(false)
                val coversPoint = videoCaps.supportedPerformancePoints?.any {
                    runCatching { it.covers(requestedPoint) }.getOrDefault(false)
                } == true
                val opRate = runCatching {
                    val upper = videoCaps.getSupportedFrameRatesFor(alignedW, alignedH).upper.toInt()
                    safeFps.coerceAtMost(upper).coerceAtLeast(1)
                }.getOrDefault(safeFps)

                val exactSizeMatch = (alignedW == requestedW && alignedH == requestedH)
                var score = 100
                if (info.isVendor) score += 20
                if (exactSizeMatch) score += 30
                if (coversPoint) score += 25
                if (coversRate) score += 15

                ScoredHwCandidate(
                    score = score,
                    spec = ResolvedEncoderSpec(
                        codecName = info.name,
                        width = alignedW,
                        height = alignedH,
                        bitrateBps = safeBitrate,
                        frameRate = safeFps,
                        bitrateMode = bitrateMode,
                        operatingRate = opRate
                    )
                )
            }
            .sortedByDescending { it.score }
            .toList()

        return hardwareMatches.firstOrNull()?.spec ?: ResolvedEncoderSpec(
            codecName = null,
            width = requestedW,
            height = requestedH,
            bitrateBps = existingProjectVideoBitrate.coerceAtLeast(250_000),
            frameRate = safeFps,
            bitrateMode = MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR,
            operatingRate = safeFps
        )
    }

    private var syncFrameRunnable: Runnable? = null

    private fun scheduleSyncFrameIfNeeded(mediaCodec: MediaCodec, handler: Handler) {
        val syncIntervalSec = minOf(
            keyframeIntervalSeconds.coerceAtLeast(1),
            idrIntervalSeconds.coerceAtLeast(1)
        )
        if (syncIntervalSec >= iFrameIntervalSeconds.coerceAtLeast(1)) return
        val intervalMs = syncIntervalSec * 1_000L
        val task = object : Runnable {
            override fun run() {
                if (stopped.get()) return
                runCatching {
                    mediaCodec.setParameters(
                        Bundle().apply {
                            putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
                        }
                    )
                }
                if (!stopped.get()) {
                    handler.postDelayed(this, intervalMs)
                }
            }
        }
        syncFrameRunnable = task
        handler.postDelayed(task, intervalMs)
    }

    private fun fitEncoderDimensions(
        videoCaps: MediaCodecInfo.VideoCapabilities,
        requestedW: Int,
        requestedH: Int
    ): Pair<Int, Int>? {
        val wAlign = videoCaps.widthAlignment.coerceAtLeast(2).let { if (it % 2 == 0) it else it * 2 }
        val hAlign = videoCaps.heightAlignment.coerceAtLeast(2).let { if (it % 2 == 0) it else it * 2 }
        val minW = videoCaps.supportedWidths.lower.coerceAtLeast(wAlign)
        val minH = videoCaps.supportedHeights.lower.coerceAtLeast(hAlign)
        val maxW = videoCaps.supportedWidths.upper
        val maxH = videoCaps.supportedHeights.upper
        if (maxW < minW || maxH < minH) return null

        fun alignDown(v: Int, align: Int, minVal: Int): Int = ((v / align) * align).coerceAtLeast(minVal)

        val w0 = alignDown(requestedW.coerceIn(minW, maxW), wAlign, minW)
        val h0 = alignDown(requestedH.coerceIn(minH, maxH), hAlign, minH)
        if (videoCaps.isSizeSupported(w0, h0)) return w0 to h0

        val scales = floatArrayOf(0.85f, 0.75f, 0.5f)
        for (s in scales) {
            val sw = alignDown((requestedW * s).toInt().coerceIn(minW, maxW), wAlign, minW)
            val sh = alignDown((requestedH * s).toInt().coerceIn(minH, maxH), hAlign, minH)
            if (videoCaps.isSizeSupported(sw, sh)) return sw to sh
        }
        return null
    }

    private fun validateVideoOutputFormat(format: MediaFormat) {
        if (format.containsKey(MediaFormat.KEY_MIME)) {
            val actualMime = format.getString(MediaFormat.KEY_MIME)
            check(actualMime == null || actualMime.equals(activeMime, ignoreCase = true)) {
                "Encoder output MIME ($actualMime) does not match active codec ($activeMime)."
            }
        }
    }

    private fun reportError(t: Throwable) {
        if (!stopped.get() && errorReported.compareAndSet(false, true)) {
            onFatalError(t)
        }
    }

    fun stop() {
        if (!stopped.compareAndSet(false, true)) return
        val mediaCodec = codec
        if (mediaCodec == null) {
            if (::inputSurface.isInitialized) {
                runCatching { inputSurface.release() }
            }
            encoderThread?.quitSafely()
            encoderThread = null
            callbackHandler = null
            return
        }

        runCatching { mediaCodec.signalEndOfInputStream() }
        runCatching { eosLatch.await(1_500, TimeUnit.MILLISECONDS) }

        val handler = callbackHandler
        syncFrameRunnable?.let { task ->
            handler?.removeCallbacks(task)
            syncFrameRunnable = null
        }
        if (handler != null && encoderThread?.isAlive == true) {
            val releaseLatch = CountDownLatch(1)
            val posted = handler.post {
                runCatching { mediaCodec.stop() }
                runCatching { mediaCodec.release() }
                releaseLatch.countDown()
            }
            if (posted) {
                runCatching { releaseLatch.await(1_000, TimeUnit.MILLISECONDS) }
            } else {
                runCatching { mediaCodec.stop() }
                runCatching { mediaCodec.release() }
            }
        } else {
            runCatching { mediaCodec.stop() }
            runCatching { mediaCodec.release() }
        }

        if (::inputSurface.isInitialized) {
            runCatching { inputSurface.release() }
        }
        encoderThread?.quitSafely()
        codec = null
        encoderThread = null
        callbackHandler = null
    }

    private companion object {
        val cachedCodecInfos: Array<MediaCodecInfo> by lazy {
            MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
        }
        val verifiedConfigIndexCache = ConcurrentHashMap<String, Int>()
    }
}
