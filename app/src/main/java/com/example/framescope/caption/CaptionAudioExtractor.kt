package com.example.framescope.caption

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.sqrt

data class ExtractedSpeechAudio(
    val pcmFile: File,
    val sampleRateHz: Int = 16_000,
    val channelCount: Int = 1,
    val durationMs: Long = 0L,
    val speechIntervalsMs: List<Pair<Long, Long>> = emptyList(),
    val peakRms: Float = 0f,
    val sourceSampleRateHz: Int = 0,
    val sourceChannelCount: Int = 0,
    val pcmEncoding: Int = AudioFormat.ENCODING_PCM_16BIT,
    val appliedGain: Float = 1f
)

/**
 * Decodes an imported video's audio track to raw headerless 16 kHz mono 16-bit signed PCM
 * (supporting 16-bit PCM, 32-bit float PCM, and 8-bit PCM decoder outputs), applies gentle
 * auto-gain normalization for quiet speech, and runs adaptive energy VAD at 32 ms frames.
 */
object CaptionAudioExtractor {

    const val TARGET_SAMPLE_RATE = 16_000
    private const val VAD_FRAME_SAMPLES = 512 // 32 ms @ 16 kHz

    suspend fun extract16kMonoPcm(
        context: Context,
        sourceUri: Uri,
        onProgress: (Float, String) -> Unit
    ): Result<ExtractedSpeechAudio> = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val outDir = File(context.cacheDir, "caption_audio").apply { if (!exists()) mkdirs() }
        val rawPcmFile = File(outDir, "speech_raw_${System.nanoTime()}.pcm")
        var finalPcmFile = rawPcmFile

        try {
            onProgress(0.05f, "Opening video audio track…")
            extractor.setDataSource(context, sourceUri, null)

            var audioTrackIndex = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    inputFormat = fmt
                    break
                }
            }

            if (audioTrackIndex < 0 || inputFormat == null) {
                return@withContext Result.failure(
                    IllegalStateException("This video does not contain an audio track.")
                )
            }

            extractor.selectTrack(audioTrackIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)
                ?: return@withContext Result.failure(IllegalStateException("Unsupported audio track format."))

            val totalDurationUs = if (inputFormat.containsKey(MediaFormat.KEY_DURATION)) {
                inputFormat.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(1L)
            } else {
                1L
            }

            var srcSampleRate = inputFormat.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, TARGET_SAMPLE_RATE)
                .coerceAtLeast(4_000)
            var srcChannels = inputFormat.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 1)
                .coerceAtLeast(1)
            var pcmEncoding = inputFormat.getIntegerOrDefault(
                MediaFormat.KEY_PCM_ENCODING,
                AudioFormat.ENCODING_PCM_16BIT
            )

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var outputEosIdleCount = 0

            val outSamplesAcc = ShortArray(VAD_FRAME_SAMPLES)
            var outAccCount = 0
            val frameRmsList = ArrayList<Float>(1024)
            var totalOutputSamples = 0L
            var peakAbsSample = 0f

            // Exact fractional-phase linear resampler state
            var resamplePos = 0.0
            var hasPrevSample = false
            var prevMonoSample = 0f

            val pcmOut = BufferedOutputStream(FileOutputStream(rawPcmFile), 64 * 1024)
            val outByteBuf = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN)

            pcmOut.use { stream ->
                while (!outputDone && coroutineContext.isActive) {
                    if (!inputDone) {
                        val inIdx = codec.dequeueInputBuffer(10_000L)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx)
                            if (inBuf != null) {
                                val sampleSize = extractor.readSampleData(inBuf, 0)
                                if (sampleSize < 0) {
                                    codec.queueInputBuffer(
                                        inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                    )
                                    inputDone = true
                                } else {
                                    val ptsUs = extractor.sampleTime.coerceAtLeast(0L)
                                    codec.queueInputBuffer(inIdx, 0, sampleSize, ptsUs, 0)
                                    extractor.advance()
                                }
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (inputDone) {
                                outputEosIdleCount++
                                if (outputEosIdleCount > 120) {
                                    outputDone = true
                                }
                            }
                        }

                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val outFmt = codec.outputFormat
                            srcSampleRate = outFmt.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, srcSampleRate)
                                .coerceAtLeast(4_000)
                            srcChannels = outFmt.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, srcChannels)
                                .coerceAtLeast(1)
                            pcmEncoding = outFmt.getIntegerOrDefault(
                                MediaFormat.KEY_PCM_ENCODING,
                                pcmEncoding
                            )
                        }

                        outIdx >= 0 -> {
                            outputEosIdleCount = 0
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                outputDone = true
                            }
                            if (bufferInfo.size > 0) {
                                val outBuf = codec.getOutputBuffer(outIdx)
                                if (outBuf != null) {
                                    outBuf.position(bufferInfo.offset)
                                    outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                    outBuf.order(ByteOrder.LITTLE_ENDIAN)

                                    val step = srcSampleRate.toDouble() / TARGET_SAMPLE_RATE.toDouble()
                                    val frameCount = when (pcmEncoding) {
                                        AudioFormat.ENCODING_PCM_FLOAT -> outBuf.remaining() / (4 * srcChannels)
                                        AudioFormat.ENCODING_PCM_8BIT -> outBuf.remaining() / srcChannels
                                        else -> outBuf.remaining() / (2 * srcChannels)
                                    }

                                    val floatBuf = if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
                                        outBuf.asFloatBuffer()
                                    } else null
                                    val shortBuf = if (pcmEncoding != AudioFormat.ENCODING_PCM_FLOAT &&
                                        pcmEncoding != AudioFormat.ENCODING_PCM_8BIT
                                    ) {
                                        outBuf.asShortBuffer()
                                    } else null

                                    for (frameIdx in 0 until frameCount) {
                                        var sum = 0f
                                        val base = frameIdx * srcChannels
                                        when (pcmEncoding) {
                                            AudioFormat.ENCODING_PCM_FLOAT -> {
                                                val fb = floatBuf!!
                                                for (c in 0 until srcChannels) {
                                                    sum += fb.get(base + c).coerceIn(-1f, 1f)
                                                }
                                            }
                                            AudioFormat.ENCODING_PCM_8BIT -> {
                                                val pos = bufferInfo.offset + base
                                                for (c in 0 until srcChannels) {
                                                    val u = outBuf.get(pos + c).toInt() and 0xFF
                                                    sum += (u - 128) / 128f
                                                }
                                            }
                                            else -> {
                                                val sb = shortBuf!!
                                                for (c in 0 until srcChannels) {
                                                    sum += sb.get(base + c).toFloat() / 32768f
                                                }
                                            }
                                        }
                                        val mono = (sum / srcChannels).coerceIn(-1f, 1f)
                                        if (!hasPrevSample) {
                                            prevMonoSample = mono
                                            hasPrevSample = true
                                        }

                                        while (resamplePos < 1.0) {
                                            val interp = prevMonoSample + (mono - prevMonoSample) * resamplePos.toFloat()
                                            val absVal = abs(interp)
                                            if (absVal > peakAbsSample) peakAbsSample = absVal
                                            val pcm16 = (interp.coerceIn(-1f, 1f) * 32767f).toInt().toShort()

                                            if (outByteBuf.remaining() < 2) {
                                                stream.write(outByteBuf.array(), 0, outByteBuf.position())
                                                outByteBuf.clear()
                                            }
                                            outByteBuf.putShort(pcm16)

                                            outSamplesAcc[outAccCount++] = pcm16
                                            if (outAccCount >= VAD_FRAME_SAMPLES) {
                                                frameRmsList += computeRms(outSamplesAcc, VAD_FRAME_SAMPLES)
                                                outAccCount = 0
                                            }
                                            totalOutputSamples++
                                            resamplePos += step
                                        }
                                        resamplePos -= 1.0
                                        prevMonoSample = mono
                                    }
                                }
                            }
                            codec.releaseOutputBuffer(outIdx, false)

                            val progressFrac = (bufferInfo.presentationTimeUs.toFloat() / totalDurationUs.toFloat())
                                .coerceIn(0f, 1f)
                            onProgress(0.08f + progressFrac * 0.36f, "Extracting 16 kHz speech audio…")
                        }
                    }
                }
                if (outAccCount > 0) {
                    frameRmsList += computeRms(outSamplesAcc, outAccCount)
                }
                if (outByteBuf.position() > 0) {
                    stream.write(outByteBuf.array(), 0, outByteBuf.position())
                }
            }

            if (!coroutineContext.isActive) {
                runCatching { rawPcmFile.delete() }
                return@withContext Result.failure(CancellationException("Audio extraction cancelled."))
            }

            if (totalOutputSamples <= 0L || rawPcmFile.length() <= 0L) {
                runCatching { rawPcmFile.delete() }
                return@withContext Result.failure(
                    IllegalStateException("Audio track decoded zero samples.")
                )
            }

            // Gently normalize quiet speech so on-device ASR hears soft voices clearly.
            var appliedGain = 1f
            if (peakAbsSample in 0.01f..0.55f) {
                val desiredGain = (0.78f / peakAbsSample).coerceIn(1f, 6f)
                if (desiredGain > 1.25f) {
                    onProgress(0.46f, "Normalizing speech volume…")
                    val normFile = File(outDir, "speech_norm_${System.nanoTime()}.pcm")
                    normalizePcm16(rawPcmFile, normFile, desiredGain)
                    runCatching { rawPcmFile.delete() }
                    finalPcmFile = normFile
                    appliedGain = desiredGain
                    for (i in frameRmsList.indices) {
                        frameRmsList[i] = (frameRmsList[i] * desiredGain).coerceAtMost(1f)
                    }
                }
            }

            val durationMs = (totalOutputSamples * 1000L) / TARGET_SAMPLE_RATE
            val intervals = detectSpeechIntervals(frameRmsList, durationMs)
            val peakRms = frameRmsList.maxOrNull() ?: 0f
            onProgress(0.50f, "Detected ${intervals.size} speech region(s)…")

            Result.success(
                ExtractedSpeechAudio(
                    pcmFile = finalPcmFile,
                    sampleRateHz = TARGET_SAMPLE_RATE,
                    channelCount = 1,
                    durationMs = durationMs,
                    speechIntervalsMs = intervals,
                    peakRms = peakRms,
                    sourceSampleRateHz = srcSampleRate,
                    sourceChannelCount = srcChannels,
                    pcmEncoding = pcmEncoding,
                    appliedGain = appliedGain
                )
            )
        } catch (t: Throwable) {
            runCatching { rawPcmFile.delete() }
            if (finalPcmFile != rawPcmFile) {
                runCatching { finalPcmFile.delete() }
            }
            Result.failure(t)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun normalizePcm16(src: File, dst: File, gain: Float) {
        val inBuf = ByteArray(16 * 1024)
        val outBuf = ByteArray(16 * 1024)
        BufferedInputStream(FileInputStream(src), 32 * 1024).use { input ->
            BufferedOutputStream(FileOutputStream(dst), 32 * 1024).use { output ->
                while (true) {
                    val read = input.read(inBuf)
                    if (read <= 0) break
                    val even = read and 1.inv()
                    var i = 0
                    while (i < even) {
                        val lo = inBuf[i].toInt() and 0xFF
                        val hi = inBuf[i + 1].toInt() shl 8
                        val sample = (hi or lo).toShort().toFloat()
                        val scaled = (sample * gain).toInt().coerceIn(-32767, 32767)
                        outBuf[i] = (scaled and 0xFF).toByte()
                        outBuf[i + 1] = ((scaled ushr 8) and 0xFF).toByte()
                        i += 2
                    }
                    if (even > 0) output.write(outBuf, 0, even)
                }
            }
        }
    }

    private fun computeRms(samples: ShortArray, count: Int): Float {
        if (count <= 0) return 0f
        var sumSq = 0.0
        for (i in 0 until count) {
            val s = samples[i].toDouble() / 32768.0
            sumSq += s * s
        }
        return sqrt(sumSq / count).toFloat()
    }

    /**
     * Adaptive energy VAD (32 ms frames @ 16 kHz) using p15 noise floor and p85 speech reference
     * so isolated loud pops do not suppress normal speech segments.
     */
    private fun detectSpeechIntervals(frameRms: List<Float>, totalDurationMs: Long): List<Pair<Long, Long>> {
        if (frameRms.isEmpty() || totalDurationMs <= 0L) return emptyList()
        val sorted = frameRms.sorted()
        val noiseFloor = sorted[(sorted.size * 0.15f).toInt().coerceIn(0, sorted.lastIndex)]
        val speechRef = sorted[(sorted.size * 0.85f).toInt().coerceIn(0, sorted.lastIndex)]
            .coerceAtLeast(0.008f)
        val onThreshold = maxOf(noiseFloor * 2.2f, speechRef * 0.22f, 0.0045f)
        val offThreshold = onThreshold * 0.62f

        val frameMs = (VAD_FRAME_SAMPLES * 1000L) / TARGET_SAMPLE_RATE // 32 ms
        val prePadFrames = 6     // ~192 ms pre-roll
        val postPadFrames = 8    // ~256 ms tail
        val minSilenceFrames = 15 // ~480 ms pause closes a segment
        val minSpeechFrames = 5   // ~160 ms minimum speech burst

        val rawIntervals = mutableListOf<Pair<Long, Long>>()
        var inSpeech = false
        var speechStartFrame = 0
        var silenceRun = 0

        for (i in frameRms.indices) {
            val rms = frameRms[i]
            if (!inSpeech) {
                if (rms >= onThreshold) {
                    inSpeech = true
                    speechStartFrame = (i - prePadFrames).coerceAtLeast(0)
                    silenceRun = 0
                }
            } else {
                if (rms < offThreshold) {
                    silenceRun++
                    if (silenceRun >= minSilenceFrames) {
                        val endFrame = (i - silenceRun + postPadFrames).coerceAtLeast(speechStartFrame + 1)
                        if (endFrame - speechStartFrame >= minSpeechFrames) {
                            rawIntervals += (speechStartFrame * frameMs) to (endFrame * frameMs).coerceAtMost(totalDurationMs)
                        }
                        inSpeech = false
                        silenceRun = 0
                    }
                } else {
                    silenceRun = 0
                }
            }
        }
        if (inSpeech) {
            val startMs = speechStartFrame * frameMs
            if (totalDurationMs - startMs >= minSpeechFrames * frameMs) {
                rawIntervals += startMs to totalDurationMs
            }
        }

        // Merge intervals separated by very short pauses (< 280 ms)
        val merged = mutableListOf<Pair<Long, Long>>()
        for (range in rawIntervals) {
            if (merged.isEmpty()) {
                merged += range
            } else {
                val prev = merged.last()
                if (range.first - prev.second <= 280L) {
                    merged[merged.lastIndex] = prev.first to maxOf(prev.second, range.second)
                } else {
                    merged += range
                }
            }
        }

        // Cap long segments (~7.5s) for fast, reliable speech recognition
        val split = mutableListOf<Pair<Long, Long>>()
        for ((s, e) in merged) {
            var cur = s
            while (e - cur > 8_500L) {
                split += cur to (cur + 7_500L)
                cur += 7_500L
            }
            split += cur to e
        }
        return split
    }

    /**
     * Wraps a raw headerless 16 kHz mono 16-bit signed PCM file in a standard 44-byte
     * RIFF/WAVE container so whisper.cpp decodes it directly at native speed.
     */
    fun writeWavFromPcm16(
        pcmFile: File,
        wavFile: File,
        sampleRateHz: Int = TARGET_SAMPLE_RATE,
        channels: Int = 1,
        bitsPerSample: Int = 16
    ) {
        val dataSize = pcmFile.length().coerceAtLeast(0L)
        val byteRate = sampleRateHz.toLong() * channels * (bitsPerSample / 8)
        val blockAlign = (channels * (bitsPerSample / 8)).toShort()
        val riffChunkSize = (36L + dataSize).coerceAtMost(UInt.MAX_VALUE.toLong()).toInt()
        val dataSizeInt = dataSize.coerceAtMost(UInt.MAX_VALUE.toLong()).toInt()

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put('R'.code.toByte()); put('I'.code.toByte()); put('F'.code.toByte()); put('F'.code.toByte())
            putInt(riffChunkSize)
            put('W'.code.toByte()); put('A'.code.toByte()); put('V'.code.toByte()); put('E'.code.toByte())
            put('f'.code.toByte()); put('m'.code.toByte()); put('t'.code.toByte()); put(' '.code.toByte())
            putInt(16) // PCM subchunk size
            putShort(1.toShort()) // AudioFormat = PCM
            putShort(channels.toShort())
            putInt(sampleRateHz)
            putInt(byteRate.toInt())
            putShort(blockAlign)
            putShort(bitsPerSample.toShort())
            put('d'.code.toByte()); put('a'.code.toByte()); put('t'.code.toByte()); put('a'.code.toByte())
            putInt(dataSizeInt)
        }

        BufferedOutputStream(FileOutputStream(wavFile), 64 * 1024).use { out ->
            out.write(header.array())
            BufferedInputStream(FileInputStream(pcmFile), 64 * 1024).use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    out.write(buf, 0, read)
                }
            }
            out.flush()
        }
    }

    private fun MediaFormat.getIntegerOrDefault(key: String, default: Int): Int {
        return if (containsKey(key)) getInteger(key) else default
    }
}
