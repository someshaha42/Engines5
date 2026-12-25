package com.example.framescope.encoding

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Process
import com.example.framescope.data.AudioSourceMode
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

class NativeAudioCapture(
    private val context: Context,
    private val audioSourceMode: AudioSourceMode,
    private val projection: MediaProjection,
    private val encoder: NativeAudioEncoder,
    private val sampleRate: Int = EncodingSpec.AUDIO_SAMPLE_RATE,
    private val channelCount: Int = EncodingSpec.AUDIO_CHANNEL_COUNT,
    private val onFatalError: (Throwable) -> Unit
) {
    private val running = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    private val pauseSync = Object()
    private var recorder: AudioRecord? = null
    private var captureThread: Thread? = null

    fun setPaused(isPaused: Boolean) {
        synchronized(pauseSync) {
            if (paused.getAndSet(isPaused) == isPaused) return
            val activeRecorder = recorder
            if (isPaused) {
                // Stop hardware capture while paused so HAL ring buffers do not accumulate stale audio
                runCatching { activeRecorder?.stop() }
            } else {
                runCatching { activeRecorder?.startRecording() }
            }
            pauseSync.notifyAll()
        }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        val channelMask = if (channelCount >= 2) {
            AudioFormat.CHANNEL_IN_STEREO
        } else {
            AudioFormat.CHANNEL_IN_MONO
        }
        val bytesPerFrame = (channelCount * 2).coerceAtLeast(2)
        val aacFrameBytes = 1024 * bytesPerFrame

        val minBuffer = AudioRecord.getMinBufferSize(
            sampleRate,
            channelMask,
            AudioFormat.ENCODING_PCM_16BIT
        )
        check(minBuffer > 0) {
            "AudioRecord does not support $sampleRate Hz (${channelCount}ch) PCM format."
        }

        val audioFormat = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sampleRate)
            .setChannelMask(channelMask)
            .build()

        // Align capture chunk to 1 or 2 AAC frames for low latency without tiny-buffer frame drops
        val alignedChunk = if (minBuffer > aacFrameBytes * 2) {
            aacFrameBytes * 2
        } else {
            aacFrameBytes
        }
        val recordBufferBytes = maxOf(minBuffer * 4, alignedChunk * 8)

        val audioRecord = when (audioSourceMode) {
            AudioSourceMode.INTERNAL_AUDIO -> {
                val playbackConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build()

                AudioRecord.Builder()
                    .setAudioPlaybackCaptureConfig(playbackConfig)
                    .setAudioFormat(audioFormat)
                    .setBufferSizeInBytes(recordBufferBytes)
                    .build()
            }

            AudioSourceMode.MICROPHONE -> {
                val micRecord = AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.MIC)
                    .setAudioFormat(audioFormat)
                    .setBufferSizeInBytes(recordBufferBytes)
                    .build()

                runCatching { selectPreferredExternalMic(micRecord) }
                micRecord
            }
        }

        check(audioRecord.state == AudioRecord.STATE_INITIALIZED) {
            runCatching { audioRecord.release() }
            "AudioRecord initialization failed for $audioSourceMode."
        }

        recorder = audioRecord
        running.set(true)
        audioRecord.startRecording()

        captureThread = Thread({
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
            val audioTimestamp = AudioTimestamp()
            var audioAnchorUs = -1L
            var totalFrames = 0L
            var readCycles = 0
            var wasPaused = false

            try {
                while (running.get()) {
                    if (paused.get()) {
                        wasPaused = true
                        synchronized(pauseSync) {
                            while (paused.get() && running.get()) {
                                pauseSync.wait(250L)
                            }
                        }
                        continue
                    }

                    if (wasPaused) {
                        wasPaused = false
                        audioAnchorUs = -1L
                        totalFrames = 0L
                        readCycles = 0
                    }

                    val pcmBuffer = encoder.borrowPcmBuffer(alignedChunk)
                    val count = audioRecord.read(
                        pcmBuffer,
                        0,
                        alignedChunk,
                        AudioRecord.READ_BLOCKING
                    )

                    if (count > 0) {
                        if (paused.get()) {
                            encoder.recyclePcmBuffer(pcmBuffer)
                            continue
                        }

                        val frames = (count / bytesPerFrame).toLong()
                        val chunkDurationUs = frames * 1_000_000L / sampleRate
                        val nowUs = System.nanoTime() / 1_000L

                        // Anchor and periodically calibrate against hardware CLOCK_MONOTONIC timestamps when supported
                        var hwSyncUs: Long? = null
                        if (audioAnchorUs < 0L || (readCycles and 31) == 0) {
                            val tsStatus = runCatching {
                                audioRecord.getTimestamp(audioTimestamp, AudioTimestamp.TIMEBASE_MONOTONIC)
                            }.getOrDefault(AudioRecord.ERROR_INVALID_OPERATION)
                            if (tsStatus == AudioRecord.SUCCESS && audioTimestamp.nanoTime > 0L) {
                                val hwFrameUs = audioTimestamp.nanoTime / 1_000L
                                val deltaFrames = totalFrames - audioTimestamp.framePosition
                                hwSyncUs = hwFrameUs + (deltaFrames * 1_000_000L / sampleRate)
                            }
                        }
                        readCycles++

                        if (audioAnchorUs < 0L) {
                            audioAnchorUs = (hwSyncUs ?: (nowUs - chunkDurationUs)).coerceAtLeast(0L)
                        }

                        var ptsUs = audioAnchorUs + (totalFrames * 1_000_000L / sampleRate)
                        if (hwSyncUs != null) {
                            val hwDriftUs = hwSyncUs - ptsUs
                            if (abs(hwDriftUs) > MAX_HW_SYNC_DRIFT_US) {
                                audioAnchorUs += hwDriftUs
                                ptsUs = audioAnchorUs + (totalFrames * 1_000_000L / sampleRate)
                            }
                        } else {
                            val driftUs = nowUs - (ptsUs + chunkDurationUs)
                            if (abs(driftUs) > MAX_AV_DRIFT_US) {
                                audioAnchorUs += driftUs
                                ptsUs = audioAnchorUs + (totalFrames * 1_000_000L / sampleRate)
                            }
                        }

                        encoder.queuePcm(
                            pcm = pcmBuffer,
                            size = count,
                            presentationTimeUs = ptsUs
                        )
                        totalFrames += frames
                    } else {
                        encoder.recyclePcmBuffer(pcmBuffer)
                        if (count < 0 && running.get()) {
                            if (count == AudioRecord.ERROR_DEAD_OBJECT ||
                                count == AudioRecord.ERROR_INVALID_OPERATION
                            ) {
                                onFatalError(IllegalStateException("Audio capture stopped ($count)"))
                                break
                            }
                        }
                    }
                }
            } catch (_: InterruptedException) {
                // Normal shutdown interruption
            } catch (t: Throwable) {
                if (running.get()) onFatalError(t)
            }
        }, "AudioCaptureThread").apply {
            start()
        }
    }

    private fun selectPreferredExternalMic(audioRecord: AudioRecord) {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val inputs = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
        val directExternalTypes = listOf(
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_WIRED_HEADSET
        )
        for (type in directExternalTypes) {
            val match = inputs.firstOrNull { it.type == type }
            if (match != null) {
                audioRecord.setPreferredDevice(match)
                return
            }
        }
        val activeComm = audioManager.communicationDevice
        if (activeComm != null &&
            (activeComm.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                activeComm.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        ) {
            val match = inputs.firstOrNull { it.type == activeComm.type }
            if (match != null) {
                audioRecord.setPreferredDevice(match)
            }
        }
    }

    fun stop() {
        running.set(false)
        synchronized(pauseSync) {
            paused.set(false)
            pauseSync.notifyAll()
        }
        runCatching { recorder?.stop() }
        captureThread?.interrupt()
        runCatching { captureThread?.join(800) }
        runCatching { recorder?.release() }
        recorder = null
        captureThread = null
    }

    companion object {
        private const val MAX_HW_SYNC_DRIFT_US = 30_000L
        private const val MAX_AV_DRIFT_US = 120_000L
    }
}
