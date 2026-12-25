package com.example.framescope.encoding

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class NativeAudioEncoder(
    private val muxer: NativeMuxer,
    private val sampleRate: Int = EncodingSpec.AUDIO_SAMPLE_RATE,
    private val channelCount: Int = EncodingSpec.AUDIO_CHANNEL_COUNT,
    private val onFatalError: (Throwable) -> Unit
) {
    private data class PcmPacket(
        val data: ByteArray,
        val offset: Int,
        val size: Int,
        val presentationTimeUs: Long
    )

    private val running = AtomicBoolean(false)
    private val stopping = AtomicBoolean(false)
    private val eosQueued = AtomicBoolean(false)
    private val errorReported = AtomicBoolean(false)
    private val drainScheduled = AtomicBoolean(false)
    private val eosLatch = CountDownLatch(1)
    private val queueLock = Any()
    private val poolLock = Any()

    private val availableInputIndices = ArrayDeque<Int>(16)
    private val pendingPcmPackets = ArrayDeque<PcmPacket>(MAX_PENDING_PACKETS)
    private val pcmPool = ArrayDeque<ByteArray>(MAX_POOL_BUFFERS)
    private var poolBufferSize = 0
    private var lastQueuedPtsUs = 0L

    private var codec: MediaCodec? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null

    private val drainRunnable = Runnable {
        drainScheduled.set(false)
        codec?.let { drainPendingInputs(it) }
    }

    fun borrowPcmBuffer(requiredBytes: Int): ByteArray {
        synchronized(poolLock) {
            if (poolBufferSize != requiredBytes) {
                pcmPool.clear()
                poolBufferSize = requiredBytes
                repeat(INITIAL_POOL_BUFFERS) {
                    pcmPool.addLast(ByteArray(requiredBytes))
                }
            }
            return if (pcmPool.isNotEmpty()) {
                pcmPool.removeFirst()
            } else {
                ByteArray(requiredBytes)
            }
        }
    }

    fun recyclePcmBuffer(buffer: ByteArray) {
        if (stopping.get()) return
        synchronized(poolLock) {
            if (buffer.size == poolBufferSize && pcmPool.size < MAX_POOL_BUFFERS) {
                pcmPool.addLast(buffer)
            }
        }
    }

    fun start() {
        val encoderThread = HandlerThread(
            "AudioEncoderThread",
            Process.THREAD_PRIORITY_URGENT_AUDIO
        ).apply { start() }
        thread = encoderThread
        val encoderHandler = Handler(encoderThread.looper)
        handler = encoderHandler

        var mediaCodec: MediaCodec? = null
        try {
            mediaCodec = MediaCodec.createEncoderByType(EncodingSpec.AUDIO_MIME)
            codec = mediaCodec

            mediaCodec.setCallback(
                object : MediaCodec.Callback() {
                    override fun onInputBufferAvailable(codec: MediaCodec, index: Int) {
                        if (stopping.get()) {
                            synchronized(queueLock) {
                                if (pendingPcmPackets.isEmpty()) {
                                    queueEndOfStream(codec, index)
                                    return
                                }
                                availableInputIndices.addLast(index)
                            }
                            drainPendingInputs(codec)
                            return
                        }
                        if (!running.get()) return
                        synchronized(queueLock) {
                            availableInputIndices.addLast(index)
                        }
                        drainPendingInputs(codec)
                    }

                    override fun onOutputBufferAvailable(
                        codec: MediaCodec,
                        index: Int,
                        info: MediaCodec.BufferInfo
                    ) {
                        try {
                            val output = codec.getOutputBuffer(index)
                            if (output != null && info.size > 0) {
                                output.position(info.offset)
                                output.limit(info.offset + info.size)
                                muxer.writeAudio(output, info)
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
                        if (stopping.get()) return
                        try {
                            muxer.addAudioTrack(format)
                        } catch (t: Throwable) {
                            reportError(t)
                        }
                    }

                    override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
                        eosLatch.countDown()
                        reportError(e)
                    }
                },
                encoderHandler
            )

            mediaCodec.configure(
                EncodingSpec.createAudioFormat(
                    sampleRate = sampleRate,
                    channelCount = channelCount
                ),
                null,
                null,
                MediaCodec.CONFIGURE_FLAG_ENCODE
            )
            running.set(true)
            mediaCodec.start()
        } catch (t: Throwable) {
            running.set(false)
            runCatching { mediaCodec?.stop() }
            runCatching { mediaCodec?.release() }
            codec = null
            thread?.quitSafely()
            thread = null
            handler = null
            throw t
        }
    }

    fun queuePcm(
        pcm: ByteArray,
        size: Int,
        presentationTimeUs: Long
    ) {
        if (!running.get() || stopping.get() || size <= 0) {
            recyclePcmBuffer(pcm)
            return
        }
        var dropped: ByteArray? = null
        synchronized(queueLock) {
            if (pendingPcmPackets.size >= MAX_PENDING_PACKETS) {
                dropped = pendingPcmPackets.removeFirst().data
            }
            pendingPcmPackets.addLast(
                PcmPacket(
                    data = pcm,
                    offset = 0,
                    size = size,
                    presentationTimeUs = presentationTimeUs
                )
            )
        }
        dropped?.let { recyclePcmBuffer(it) }

        val encoderHandler = handler
        if (encoderHandler != null && drainScheduled.compareAndSet(false, true)) {
            if (!encoderHandler.post(drainRunnable)) {
                drainScheduled.set(false)
            }
        }
    }

    private fun drainPendingInputs(mediaCodec: MediaCodec) {
        val bytesPerFrame = (channelCount * 2).coerceAtLeast(2)
        while (true) {
            var packet: PcmPacket? = null
            var index: Int? = null
            synchronized(queueLock) {
                if (pendingPcmPackets.isEmpty() || availableInputIndices.isEmpty()) return@synchronized
                packet = pendingPcmPackets.removeFirst()
                index = availableInputIndices.removeFirst()
            }
            val currentPacket = packet ?: break
            val bufferIndex = index ?: break

            val input = runCatching { mediaCodec.getInputBuffer(bufferIndex) }.getOrNull()
            if (input == null) {
                synchronized(queueLock) {
                    pendingPcmPackets.addFirst(currentPacket)
                    availableInputIndices.addFirst(bufferIndex)
                }
                break
            }

            input.clear()
            val capacity = input.remaining()
            if (capacity <= 0) {
                synchronized(queueLock) {
                    pendingPcmPackets.addFirst(currentPacket)
                    availableInputIndices.addFirst(bufferIndex)
                }
                break
            }

            val writeSize = minOf(currentPacket.size, capacity)
            input.put(currentPacket.data, currentPacket.offset, writeSize)

            val pts = currentPacket.presentationTimeUs.coerceAtLeast(lastQueuedPtsUs)
            lastQueuedPtsUs = pts

            val queuedOk = runCatching {
                mediaCodec.queueInputBuffer(
                    bufferIndex,
                    0,
                    writeSize,
                    pts,
                    0
                )
            }.onFailure { err ->
                recyclePcmBuffer(currentPacket.data)
                reportError(err)
            }.isSuccess
            if (!queuedOk) return

            if (writeSize < currentPacket.size) {
                val remainingBytes = currentPacket.size - writeSize
                val writtenFrames = writeSize.toLong() / bytesPerFrame
                val nextPts = pts + (writtenFrames * 1_000_000L / sampleRate.coerceAtLeast(8_000))
                synchronized(queueLock) {
                    pendingPcmPackets.addFirst(
                        PcmPacket(
                            data = currentPacket.data,
                            offset = currentPacket.offset + writeSize,
                            size = remainingBytes,
                            presentationTimeUs = nextPts
                        )
                    )
                }
            } else {
                recyclePcmBuffer(currentPacket.data)
            }
        }

        if (!running.get()) {
            val eosIndex = synchronized(queueLock) {
                if (pendingPcmPackets.isEmpty() && availableInputIndices.isNotEmpty()) {
                    availableInputIndices.removeFirst()
                } else {
                    null
                }
            }
            if (eosIndex != null) {
                queueEndOfStream(mediaCodec, eosIndex)
            }
        }
    }

    private fun queueEndOfStream(mediaCodec: MediaCodec, index: Int) {
        if (eosQueued.compareAndSet(false, true)) {
            runCatching {
                mediaCodec.queueInputBuffer(
                    index,
                    0,
                    0,
                    lastQueuedPtsUs,
                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                )
            }
        }
    }

    private fun reportError(t: Throwable) {
        if (!stopping.get() && errorReported.compareAndSet(false, true)) {
            onFatalError(t)
        }
    }

    fun stop() {
        if (!stopping.compareAndSet(false, true)) return
        running.set(false)
        val mediaCodec = codec
        val encoderHandler = handler
        if (mediaCodec != null) {
            if (encoderHandler != null && thread?.isAlive == true) {
                encoderHandler.post {
                    drainPendingInputs(mediaCodec)
                }
                runCatching { eosLatch.await(1_000, TimeUnit.MILLISECONDS) }
                val releaseLatch = CountDownLatch(1)
                val posted = encoderHandler.post {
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
        }
        thread?.quitSafely()
        synchronized(queueLock) {
            availableInputIndices.clear()
            pendingPcmPackets.clear()
        }
        synchronized(poolLock) {
            pcmPool.clear()
            poolBufferSize = 0
        }
        codec = null
        thread = null
        handler = null
    }

    private companion object {
        const val MAX_PENDING_PACKETS = 64
        const val INITIAL_POOL_BUFFERS = 12
        const val MAX_POOL_BUFFERS = 32
    }
}
