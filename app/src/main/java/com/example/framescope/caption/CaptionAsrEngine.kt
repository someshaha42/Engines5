package com.example.framescope.caption

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume

/**
 * Automatic speech-to-caption recognition pipeline.
 * - Default speech-to-text language is always English ("en-US") with no user picker UI.
 * - Extracts 16 kHz mono PCM from the video via MediaCodec (supports 16-bit, float, and 8-bit PCM),
 *   normalizes quiet speech, and runs adaptive energy VAD.
 * - Uses Android SpeechRecognizer with ParcelFileDescriptor.createPipe() streaming (official API 33–36
 *   contract), partial-result recovery, file-FD fallback, and on-device -> standard recognizer fallback.
 * - Strips all punctuation/symbols (commas, periods, etc.) from recognized speech output.
 * - Never fabricates mock transcripts when no speech recognition engine is available on the device.
 */
class CaptionAsrEngine(private val context: Context) {

    private enum class RecognizerBackend(val label: String) {
        ON_DEVICE_PIPE("Android On-Device ASR"),
        ON_DEVICE_FILE("Android On-Device ASR"),
        SYSTEM_OFFLINE_PIPE("System SpeechRecognizer (Offline Preferred)"),
        SYSTEM_PIPE("System SpeechRecognizer")
    }

    suspend fun recognizeVideoSpeech(
        sourceUri: Uri,
        modelInfo: TinyAsrModelInfo?,
        onProgress: (CaptionAsrProgress.Running) -> Unit
    ): CaptionAsrProgress {
        var extracted: ExtractedSpeechAudio? = null
        return try {
            onProgress(CaptionAsrProgress.Running(0.03f, "Extracting speech audio…"))
            val extractResult = CaptionAudioExtractor.extract16kMonoPcm(context, sourceUri) { p, msg ->
                onProgress(CaptionAsrProgress.Running(p, msg))
            }
            extracted = extractResult.getOrElse { err ->
                if (err is CancellationException) return CaptionAsrProgress.Cancelled()
                return CaptionAsrProgress.Failed(err.message ?: "Failed to extract speech audio from video.")
            }

            if (!coroutineContext.isActive) {
                return CaptionAsrProgress.Cancelled()
            }

            val intervals = extracted.speechIntervalsMs.ifEmpty {
                if (extracted.durationMs > 250L) {
                    chunkEvenly(extracted.durationMs, maxChunkMs = 7_000L)
                } else {
                    emptyList()
                }
            }

            if (intervals.isEmpty()) {
                return CaptionAsrProgress.Unavailable(
                    message = "No speech audio found in this video (${extracted.durationMs / 1000}s decoded).",
                    speechIntervalsMs = emptyList()
                )
            }

            val hasRecordPermission = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

            val (onDeviceAvail, systemAvail) = withContext(Dispatchers.Main) {
                val od = runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
                val sys = runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)
                od to sys
            }

            val backends = buildList {
                if (onDeviceAvail) {
                    add(RecognizerBackend.ON_DEVICE_PIPE)
                    add(RecognizerBackend.ON_DEVICE_FILE)
                }
                if (systemAvail) {
                    add(RecognizerBackend.SYSTEM_OFFLINE_PIPE)
                    add(RecognizerBackend.SYSTEM_PIPE)
                }
            }

            if (backends.isEmpty()) {
                val modelLabel = modelInfo?.displayName ?: "TinyASR"
                val nativeNote = if (!TinyAsrNativeBridge.isNativeLibraryLoaded) {
                    " Note: native libtinyasr.so is not bundled in this APK, and no Android SpeechRecognizer service is available on this device."
                } else ""
                return CaptionAsrProgress.Unavailable(
                    message = "Extracted ${extracted.durationMs / 1000}s audio (${intervals.size} speech region(s)) for $modelLabel.$nativeNote Import an .srt file or add captions manually.",
                    speechIntervalsMs = intervals
                )
            }

            val supportedLangs = modelInfo?.supportedLanguages?.ifEmpty { listOf("en") } ?: listOf("en")
            val segments = mutableListOf<CaptionSegment>()
            var lastDetectedLang = "en"
            var usedBackend: RecognizerBackend? = null
            var activeBackend: RecognizerBackend = backends.first()
            var lastErrorCode: Int? = null
            var lastErrorMsg: String? = null

            for ((idx, range) in intervals.withIndex()) {
                if (!coroutineContext.isActive) {
                    return CaptionAsrProgress.Cancelled()
                }
                val (startMs, endMs) = range
                val progress = 0.52f + ((idx.toFloat() / intervals.size.coerceAtLeast(1)) * 0.44f)
                onProgress(
                    CaptionAsrProgress.Running(
                        progress = progress,
                        status = "Generating speech ${idx + 1}/${intervals.size}…"
                    )
                )

                val chunkFile = slicePcmChunk(extracted.pcmFile, startMs, endMs)
                try {
                    var chunkOutcome: ChunkOutcome? = null

                    // Build ordered attempt list starting from the currently working backend.
                    val attemptOrder = buildList {
                        add(activeBackend)
                        for (b in backends) if (b != activeBackend) add(b)
                    }

                    for ((attemptIdx, backend) in attemptOrder.withIndex()) {
                        if (!coroutineContext.isActive) return CaptionAsrProgress.Cancelled()
                        val outcome = recognizeChunkWithRetry(chunkFile, backend)
                        chunkOutcome = outcome

                        when (outcome) {
                            is ChunkOutcome.Text -> {
                                activeBackend = backend
                                usedBackend = backend
                                break
                            }
                            is ChunkOutcome.Error -> {
                                lastErrorCode = outcome.errorCode
                                lastErrorMsg = outcome.message
                                val shouldTryNextBackend = outcome.errorCode == SpeechRecognizer.ERROR_AUDIO ||
                                    outcome.errorCode == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                                    outcome.errorCode == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                                    outcome.errorCode == SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT ||
                                    outcome.errorCode == SpeechRecognizer.ERROR_CLIENT ||
                                    outcome.errorCode == SpeechRecognizer.ERROR_NETWORK ||
                                    outcome.errorCode == SpeechRecognizer.ERROR_SERVER ||
                                    (outcome.errorCode == SpeechRecognizer.ERROR_NO_MATCH && attemptIdx == 0 && chunkFile.length() > 8_000L)
                                if (!shouldTryNextBackend) {
                                    break
                                }
                            }
                        }
                    }

                    if (chunkOutcome is ChunkOutcome.Text) {
                        val stripped = CaptionTextTransformer.stripSpeechSymbols(
                            chunkOutcome.text,
                            keepCombiningMarks = true
                        )
                        if (stripped.isNotEmpty()) {
                            val lang = chunkOutcome.detectedLanguage
                                ?: CaptionTextTransformer.detectScriptLanguageHint(stripped, supportedLangs)
                            lastDetectedLang = lang
                            val safeEnd = endMs.coerceAtLeast(startMs + 250L)
                            val words = CaptionWordTimingBuilder.distributeWords(stripped, startMs, safeEnd)
                            if (words.isNotEmpty()) {
                                segments += CaptionSegment(
                                    text = stripped,
                                    startMs = startMs,
                                    endMs = safeEnd,
                                    words = words,
                                    isVisible = true,
                                    detectedLanguage = lang
                                )
                            }
                        }
                    }
                } finally {
                    runCatching { chunkFile.delete() }
                }
            }

            if (segments.isEmpty()) {
                val permissionHint = if (!hasRecordPermission &&
                    (lastErrorCode == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ||
                        lastErrorCode == SpeechRecognizer.ERROR_AUDIO)
                ) {
                    " Microphone permission is required by Android SpeechRecognizer even for video audio."
                } else ""
                val modelHint = if (modelInfo != null && !TinyAsrNativeBridge.isNativeLibraryLoaded) {
                    " (TinyASR native library libtinyasr.so is not bundled in this APK.)"
                } else ""
                val gainText = if (extracted.appliedGain > 1.25f) {
                    " Boosted quiet audio ${"%.1f".format(extracted.appliedGain)}x."
                } else ""
                return CaptionAsrProgress.Unavailable(
                    message = buildString {
                        append("Scanned ${extracted.durationMs / 1000}s audio (${intervals.size} region(s)).$gainText ")
                        append(lastErrorMsg ?: "No spoken words were detected.")
                        append(permissionHint)
                        append(modelHint)
                    },
                    speechIntervalsMs = intervals
                )
            }

            onProgress(CaptionAsrProgress.Running(1f, "Generated ${segments.size} caption segment(s)."))
            val backendLabel = usedBackend?.label ?: "Android SpeechRecognizer"
            val engineLabel = if (modelInfo != null) {
                "${modelInfo.displayName} • $backendLabel (English)"
            } else {
                "$backendLabel (English Default)"
            }
            CaptionAsrProgress.Completed(
                segments = segments,
                detectedLanguage = lastDetectedLang,
                engineName = engineLabel,
                note = buildString {
                    append("Generated via $backendLabel • Symbols removed")
                    if (!TinyAsrNativeBridge.isNativeLibraryLoaded && modelInfo != null) {
                        append(" • TinyASR ${modelInfo.tzfVersion} metadata validated")
                    }
                }
            )
        } catch (_: CancellationException) {
            CaptionAsrProgress.Cancelled()
        } catch (t: Throwable) {
            CaptionAsrProgress.Failed(t.message ?: "Speech recognition failed.")
        } finally {
            extracted?.pcmFile?.let { file ->
                runCatching { file.delete() }
            }
        }
    }

    private sealed interface ChunkOutcome {
        data class Text(val text: String, val detectedLanguage: String?) : ChunkOutcome
        data class Error(val errorCode: Int?, val message: String) : ChunkOutcome
    }

    private suspend fun recognizeChunkWithRetry(
        chunkPcmFile: File,
        backend: RecognizerBackend
    ): ChunkOutcome {
        val first = recognizeChunkOnce(chunkPcmFile, backend)
        if (first is ChunkOutcome.Error && first.errorCode == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) {
            delay(350L)
            return recognizeChunkOnce(chunkPcmFile, backend)
        }
        return first
    }

    private suspend fun recognizeChunkOnce(
        chunkPcmFile: File,
        backend: RecognizerBackend
    ): ChunkOutcome = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            var recognizer: SpeechRecognizer? = null
            var readPfd: ParcelFileDescriptor? = null
            var writePfd: ParcelFileDescriptor? = null
            var writerJob: Job? = null
            var finished = false
            var bestPartial = ""
            val mainHandler = Handler(Looper.getMainLooper())

            fun cleanup() {
                mainHandler.removeCallbacksAndMessages(null)
                writerJob?.cancel()
                writerJob = null
                runCatching { recognizer?.destroy() }
                recognizer = null
                runCatching { writePfd?.close() }
                writePfd = null
                runCatching { readPfd?.close() }
                readPfd = null
            }

            fun finish(outcome: ChunkOutcome) {
                if (finished) return
                finished = true
                cleanup()
                if (cont.isActive) cont.resume(outcome)
            }

            cont.invokeOnCancellation {
                mainHandler.post { cleanup() }
            }

            try {
                val usePipe = backend != RecognizerBackend.ON_DEVICE_FILE
                if (usePipe) {
                    val pipe = ParcelFileDescriptor.createPipe()
                    readPfd = pipe[0]
                    writePfd = pipe[1]
                } else {
                    readPfd = ParcelFileDescriptor.open(chunkPcmFile, ParcelFileDescriptor.MODE_READ_ONLY)
                }

                recognizer = when (backend) {
                    RecognizerBackend.ON_DEVICE_PIPE,
                    RecognizerBackend.ON_DEVICE_FILE -> SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                    RecognizerBackend.SYSTEM_OFFLINE_PIPE,
                    RecognizerBackend.SYSTEM_PIPE -> SpeechRecognizer.createSpeechRecognizer(context)
                }

                recognizer?.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) = Unit
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = Unit
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit

                    override fun onPartialResults(partialResults: Bundle?) {
                        val partial = partialResults
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        if (partial.isNotEmpty()) {
                            bestPartial = partial
                        }
                    }

                    override fun onError(error: Int) {
                        // Recover spoken text if recognizer emitted partial results before NO_MATCH / TIMEOUT.
                        if (bestPartial.isNotEmpty() &&
                            (error == SpeechRecognizer.ERROR_NO_MATCH ||
                                error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                        ) {
                            finish(ChunkOutcome.Text(bestPartial, "en"))
                        } else {
                            finish(ChunkOutcome.Error(error, mapRecognizerError(error)))
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val text = matches?.firstOrNull()?.trim().orEmpty().ifEmpty { bestPartial }
                        val detected = results?.getString(SpeechRecognizer.DETECTED_LANGUAGE)
                            ?.substringBefore('-')
                            ?.lowercase()
                        if (text.isNotEmpty()) {
                            finish(ChunkOutcome.Text(text, detected))
                        } else {
                            finish(ChunkOutcome.Error(SpeechRecognizer.ERROR_NO_MATCH, "No spoken words matched in audio."))
                        }
                    }
                })

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    // Fixed English default — never trigger missing ru-RU/uk-UA packs.
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, backend != RecognizerBackend.SYSTEM_PIPE)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readPfd)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, CaptionAudioExtractor.TARGET_SAMPLE_RATE)
                }

                // Timeout scales gently with audio chunk duration (minimum 12s, max 24s).
                val chunkDurationMs = (chunkPcmFile.length() / 32L).coerceAtLeast(1_000L)
                val timeoutMs = (chunkDurationMs + 10_000L).coerceIn(12_000L, 24_000L)
                mainHandler.postDelayed({
                    if (bestPartial.isNotEmpty()) {
                        finish(ChunkOutcome.Text(bestPartial, "en"))
                    } else {
                        finish(ChunkOutcome.Error(null, "Speech recognizer timed out on this audio segment."))
                    }
                }, timeoutMs)

                recognizer?.startListening(intent)

                // Start streaming raw headerless 16 kHz mono PCM into the write end of the pipe and close at EOF.
                val pipeWriter = writePfd
                if (usePipe && pipeWriter != null) {
                    writePfd = null // ownership moved to AutoCloseOutputStream
                    writerJob = CoroutineScope(Dispatchers.IO).launch {
                        try {
                            ParcelFileDescriptor.AutoCloseOutputStream(pipeWriter).use { out ->
                                FileInputStream(chunkPcmFile).use { input ->
                                    val buf = ByteArray(4096)
                                    while (isActive) {
                                        val read = input.read(buf)
                                        if (read <= 0) break
                                        out.write(buf, 0, read)
                                        out.flush()
                                    }
                                }
                            }
                        } catch (_: Throwable) {
                            // Recognizer closed read end early or cancelled.
                        }
                    }
                }
            } catch (t: Throwable) {
                finish(ChunkOutcome.Error(null, t.message ?: "Unable to start speech recognizer."))
            }
        }
    }

    private suspend fun slicePcmChunk(pcmFile: File, startMs: Long, endMs: Long): File =
        withContext(Dispatchers.IO) {
            val bytesPerMs = (CaptionAudioExtractor.TARGET_SAMPLE_RATE * 2L) / 1000L // 32 bytes/ms
            val startByte = ((startMs.coerceAtLeast(0L) * bytesPerMs) and 1L.inv()).coerceAtMost(pcmFile.length())
            val endByte = ((endMs.coerceAtLeast(startMs + 200L) * bytesPerMs) and 1L.inv()).coerceAtMost(pcmFile.length())
            val out = File(pcmFile.parentFile, "chunk_${System.nanoTime()}.pcm")

            RandomAccessFile(pcmFile, "r").use { raf ->
                FileOutputStream(out).use { fos ->
                    raf.seek(startByte)
                    val buf = ByteArray(16 * 1024)
                    var remaining = (endByte - startByte).coerceAtLeast(0L)
                    while (remaining > 0L) {
                        val toRead = minOf(buf.size.toLong(), remaining).toInt()
                        val read = raf.read(buf, 0, toRead)
                        if (read <= 0) break
                        fos.write(buf, 0, read)
                        remaining -= read
                    }
                }
            }
            out
        }

    private fun chunkEvenly(durationMs: Long, maxChunkMs: Long): List<Pair<Long, Long>> {
        val list = mutableListOf<Pair<Long, Long>>()
        var cur = 0L
        while (cur < durationMs) {
            val next = (cur + maxChunkMs).coerceAtMost(durationMs)
            list += cur to next
            cur = next
        }
        return list
    }

    private fun mapRecognizerError(code: Int): String {
        return when (code) {
            SpeechRecognizer.ERROR_AUDIO -> "Audio input error — speech service rejected the audio stream."
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "English speech language is not supported by this service."
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Offline English speech pack is not downloaded on this device."
            SpeechRecognizer.ERROR_NO_MATCH -> "No spoken words matched in audio."
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected in audio segment."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is needed by Android SpeechRecognizer."
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer is busy."
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Offline speech pack unavailable (network required by fallback engine)."
            else -> "Speech recognizer returned error #$code."
        }
    }
}
