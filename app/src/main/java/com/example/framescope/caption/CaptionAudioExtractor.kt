package com.example.framescope.caption

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.sqrt

data class ExtractedSpeechAudio(
    val pcmFile: File,
    val sampleRateHz: Int = 16_000,
    val channelCount: Int = 1,
    val durationMs: Long = 0L,
    val speechIntervalsMs: List<Pair<Long, Long>> = emptyList()
)

/**
 * Decodes an imported video's audio track to raw 16 kHz mono 16-bit signed PCM
 * (matching TinyASR / Silero VAD / Android On-Device SpeechRecognizer audio expectations)
 * and computes energy-based Voice Activity Detection (VAD) intervals at 32 ms frames.
 */
object CaptionAudioExtractor {

    const val TARGET_SAMPLE_RATE = 16_000
    private const val VAD_FRAME_SAMPLES = 512 // 32 ms @ 16 kHz (matches Silero VAD)

    suspend fun extract16kMonoPcm(
        context: Context,
        sourceUri: Uri,
        onProgress: (Float, String) -> Unit
    ): Result<ExtractedSpeechAudio> = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val outDir = File(context.cacheDir, "caption_audio").apply { if (!exists()) mkdirs() }
        val pcmFile = File(outDir, "speech_${System.currentTimeMillis()}.pcm")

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
                return@withContext Result.failure(IllegalStateException("This video does not contain an audio track."))
            }

            extractor.selectTrack(audioTrackIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)!!
            val totalDurationUs = if (inputFormat.containsKey(MediaFormat.KEY_DURATION)) {
                inputFormat.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(1L)
            } else {
                1L
            }

            var srcSampleRate = inputFormat.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, TARGET_SAMPLE_RATE)
            var srcChannels = inputFormat.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 1).coerceAtLeast(1)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false

            val outSamplesAcc = ShortArray(VAD_FRAME_SAMPLES)
            var outAccCount = 0
            val frameRmsList = ArrayList<Float>(1024)
            var totalOutputSamples = 0L

            // Linear resampler accumulator
            var resamplePhase = 0.0
            var lastMonoSample = 0f

            val pcmOut = BufferedOutputStream(FileOutputStream(pcmFile), 64 * 1024)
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
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val outFmt = codec.outputFormat
                            srcSampleRate = outFmt.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, srcSampleRate)
                            srcChannels = outFmt.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, srcChannels).coerceAtLeast(1)
                        }

                        outIdx >= 0 -> {
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                outputDone = true
                            }
                            if (bufferInfo.size > 0) {
                                val outBuf = codec.getOutputBuffer(outIdx)
                                if (outBuf != null) {
                                    outBuf.position(bufferInfo.offset)
                                    outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                    val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                    val totalShorts = shortBuf.remaining()
                                    val frames = totalShorts / srcChannels

                                    val step = srcSampleRate.toDouble() / TARGET_SAMPLE_RATE.toDouble()
                                    var frameCursor = 0
                                    while (frameCursor < frames) {
                                        var sum = 0f
                                        val base = frameCursor * srcChannels
                                        for (c in 0 until srcChannels) {
                                            sum += shortBuf.get(base + c).toFloat() / 32768f
                                        }
                                        val mono = (sum / srcChannels).coerceIn(-1f, 1f)

                                        resamplePhase += 1.0
                                        while (resamplePhase >= step) {
                                            val frac = ((resamplePhase - step) / step).coerceIn(0.0, 1.0).toFloat()
                                            val interp = lastMonoSample + (mono - lastMonoSample) * (1f - frac)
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
                                            resamplePhase -= step
                                        }
                                        lastMonoSample = mono
                                        frameCursor++
                                    }
                                }
                            }
                            codec.releaseOutputBuffer(outIdx, false)

                            val progressFrac = (bufferInfo.presentationTimeUs.toFloat() / totalDurationUs.toFloat())
                                .coerceIn(0f, 1f)
                            onProgress(0.08f + progressFrac * 0.42f, "Extracting 16 kHz speech audio…")
                        }
                    }
                }
                if (outByteBuf.position() > 0) {
                    stream.write(outByteBuf.array(), 0, outByteBuf.position())
                }
            }

            if (!coroutineContext.isActive) {
                runCatching { pcmFile.delete() }
                return@withContext Result.failure(kotlinx.coroutines.CancellationException("Audio extraction cancelled."))
            }

            val durationMs = (totalOutputSamples * 1000L) / TARGET_SAMPLE_RATE
            val intervals = detectSpeechIntervals(frameRmsList, durationMs)
            onProgress(0.52f, "Detected ${intervals.size} speech region(s)…")

            Result.success(
                ExtractedSpeechAudio(
                    pcmFile = pcmFile,
                    sampleRateHz = TARGET_SAMPLE_RATE,
                    channelCount = 1,
                    durationMs = durationMs,
                    speechIntervalsMs = intervals
                )
            )
        } catch (t: Throwable) {
            runCatching { pcmFile.delete() }
            Result.failure(t)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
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
     * Adaptive energy VAD (32 ms frames @ 16 kHz) producing clean speech intervals.
     */
    private fun detectSpeechIntervals(frameRms: List<Float>, totalDurationMs: Long): List<Pair<Long, Long>> {
        if (frameRms.isEmpty() || totalDurationMs <= 0L) return emptyList()
        val sorted = frameRms.sorted()
        val noiseFloor = sorted[(sorted.size * 0.2f).toInt().coerceIn(0, sorted.lastIndex)]
        val peak = sorted.last().coerceAtLeast(0.01f)
        val onThreshold = maxOf(noiseFloor * 2.6f, peak * 0.10f, 0.012f)
        val offThreshold = onThreshold * 0.65f

        val frameMs = (VAD_FRAME_SAMPLES * 1000L) / TARGET_SAMPLE_RATE // 32 ms
        val minSilenceFrames = 14 // ~450 ms pause closes a segment
        val minSpeechFrames = 6   // ~192 ms minimum speech burst

        val intervals = mutableListOf<Pair<Long, Long>>()
        var inSpeech = false
        var speechStartFrame = 0
        var silenceRun = 0

        for (i in frameRms.indices) {
            val rms = frameRms[i]
            if (!inSpeech) {
                if (rms >= onThreshold) {
                    inSpeech = true
                    speechStartFrame = (i - 2).coerceAtLeast(0)
                    silenceRun = 0
                }
            } else {
                if (rms < offThreshold) {
                    silenceRun++
                    if (silenceRun >= minSilenceFrames) {
                        val endFrame = (i - silenceRun + 3).coerceAtLeast(speechStartFrame + 1)
                        if (endFrame - speechStartFrame >= minSpeechFrames) {
                            intervals += (speechStartFrame * frameMs) to (endFrame * frameMs).coerceAtMost(totalDurationMs)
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
            val endMs = totalDurationMs
            val startMs = speechStartFrame * frameMs
            if (endMs - startMs >= minSpeechFrames * frameMs) {
                intervals += startMs to endMs
            }
        }

        // Merge overly short gaps and cap ultra-long segments (~8s) for clean captions
        val split = mutableListOf<Pair<Long, Long>>()
        for ((s, e) in intervals) {
            var cur = s
            while (e - cur > 8_500L) {
                split += cur to (cur + 7_500L)
                cur += 7_500L
            }
            split += cur to e
        }
        return split
    }

    private fun MediaFormat.getIntegerOrDefault(key: String, default: Int): Int {
        return if (containsKey(key)) getInteger(key) else default
    }
}
