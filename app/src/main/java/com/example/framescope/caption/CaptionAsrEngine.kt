package com.example.framescope.caption

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume

/**
 * Offline speech-to-caption recognition pipeline.
 * - Default language is always English ("en") without prompting the user.
 * - Uses the user-imported TinyASR model metadata (.tzf / .tzf.gz) when available.
 * - Extracts 16 kHz mono PCM from the video via MediaCodec + runs VAD energy gating.
 * - Runs Android's on-device SpeechRecognizer with EXTRA_AUDIO_SOURCE (API 33-36)
 *   for genuine offline word recognition without microphone capture or cloud upload.
 * - Never fabricates mock sentences when an on-device engine is unavailable.
 */
class CaptionAsrEngine(private val context: Context) {

    suspend fun recognizeVideoSpeech(
        sourceUri: Uri,
        modelInfo: TinyAsrModelInfo?,
        onProgress: (CaptionAsrProgress.Running) -> Unit
    ): CaptionAsrProgress {
        var extracted: ExtractedSpeechAudio? = null
        return try {
            onProgress(CaptionAsrProgress.Running(0.03f, "Preparing offline speech recognition…"))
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
                    chunkEvenly(extracted.durationMs, maxChunkMs = 7_500L)
                } else {
                    emptyList()
                }
            }

            if (intervals.isEmpty()) {
                return CaptionAsrProgress.Unavailable(
                    message = "No speech audio detected in this video.",
                    speechIntervalsMs = emptyList()
                )
            }

            val supportedLangs = modelInfo?.supportedLanguages?.ifEmpty { listOf("en") } ?: listOf("en")

            // Check Android on-device recognizer availability (API 36 guarantees API exists; service pack may vary).
            val isOnDeviceAvailable = withContext(Dispatchers.Main) {
                runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
            }

            if (!isOnDeviceAvailable) {
                val modelLabel = modelInfo?.displayName ?: "TinyASR"
                val extraHint = if (!TinyAsrNativeBridge.isNativeLibraryLoaded) {
                    " Native libtinyasr.so is not bundled in this APK, and this device does not have an Android on-device SpeechRecognizer pack installed."
                } else {
                    ""
                }
                return CaptionAsrProgress.Unavailable(
                    message = "Extracted ${extracted.durationMs / 1000}s of 16 kHz mono audio and detected ${intervals.size} speech region(s) for $modelLabel.$extraHint Import an .srt file or add/edit captions directly.",
                    speechIntervalsMs = intervals
                )
            }

            val segments = mutableListOf<CaptionSegment>()
            var lastDetectedLang = "en"
            var recognizedAny = false
            var lastErrorMsg: String? = null

            for ((idx, range) in intervals.withIndex()) {
                if (!coroutineContext.isActive) {
                    return CaptionAsrProgress.Cancelled()
                }
                val (startMs, endMs) = range
                val progress = 0.54f + ((idx.toFloat() / intervals.size.coerceAtLeast(1)) * 0.42f)
                onProgress(
                    CaptionAsrProgress.Running(
                        progress = progress,
                        status = "Recognizing speech ${idx + 1}/${intervals.size}…"
                    )
                )

                val chunkFile = slicePcmChunk(extracted.pcmFile, startMs, endMs)
                try {
                    val outcome = recognizePcmChunkOnDevice(
                        chunkPcmFile = chunkFile,
                        supportedLanguages = supportedLangs
                    )
                    when (outcome) {
                        is ChunkOutcome.Text -> {
                            val clean = outcome.text.trim()
                            if (clean.isNotEmpty()) {
                                val lang = outcome.detectedLanguage
                                    ?: CaptionTextTransformer.detectScriptLanguageHint(clean, supportedLangs)
                                lastDetectedLang = lang
                                recognizedAny = true
                                segments += CaptionSegment(
                                    text = clean,
                                    startMs = startMs,
                                    endMs = endMs.coerceAtLeast(startMs + 250L),
                                    words = CaptionWordTimingBuilder.distributeWords(clean, startMs, endMs),
                                    isVisible = true,
                                    detectedLanguage = lang
                                )
                            }
                        }
                        is ChunkOutcome.Error -> {
                            lastErrorMsg = outcome.message
                        }
                    }
                } finally {
                    runCatching { chunkFile.delete() }
                }
            }

            if (!recognizedAny) {
                return CaptionAsrProgress.Unavailable(
                    message = buildString {
                        append("Audio extracted (${intervals.size} speech region(s)), ")
                        append(lastErrorMsg ?: "but the on-device speech service returned no transcript.")
                        append(" You can import an .srt file or add captions directly.")
                    },
                    speechIntervalsMs = intervals
                )
            }

            onProgress(CaptionAsrProgress.Running(1f, "Generated ${segments.size} caption segment(s)."))
            val engineLabel = if (modelInfo != null) {
                "${modelInfo.displayName} (Android On-Device ASR • English Default)"
            } else {
                "Android On-Device ASR (English Default)"
            }
            CaptionAsrProgress.Completed(
                segments = segments,
                detectedLanguage = lastDetectedLang,
                engineName = engineLabel,
                note = if (!TinyAsrNativeBridge.isNativeLibraryLoaded && modelInfo != null) {
                    "Model validated (${modelInfo.tzfVersion}). Recognized offline via Android On-Device SpeechRecognizer."
                } else null
            )
        } catch (_: CancellationException) {
            CaptionAsrProgress.Cancelled()
        } catch (t: Throwable) {
            CaptionAsrProgress.Failed(t.message ?: "Offline speech recognition failed.")
        } finally {
            extracted?.pcmFile?.let { file ->
                runCatching { file.delete() }
            }
        }
    }

    private sealed interface ChunkOutcome {
        data class Text(val text: String, val detectedLanguage: String?) : ChunkOutcome
        data class Error(val message: String) : ChunkOutcome
    }

    private suspend fun recognizePcmChunkOnDevice(
        chunkPcmFile: File,
        supportedLanguages: List<String>
    ): ChunkOutcome = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            var recognizer: SpeechRecognizer? = null
            var pfd: ParcelFileDescriptor? = null
            var finished = false
            val timeoutHandler = Handler(Looper.getMainLooper())

            fun cleanup() {
                timeoutHandler.removeCallbacksAndMessages(null)
                runCatching { recognizer?.destroy() }
                recognizer = null
                runCatching { pfd?.close() }
                pfd = null
            }

            fun finish(outcome: ChunkOutcome) {
                if (finished) return
                finished = true
                cleanup()
                if (cont.isActive) cont.resume(outcome)
            }

            cont.invokeOnCancellation {
                timeoutHandler.post { cleanup() }
            }

            try {
                pfd = ParcelFileDescriptor.open(chunkPcmFile, ParcelFileDescriptor.MODE_READ_ONLY)
                recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)

                recognizer?.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) = Unit
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = Unit
                    override fun onPartialResults(partialResults: Bundle?) = Unit
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit

                    override fun onError(error: Int) {
                        val msg = mapRecognizerError(error)
                        finish(ChunkOutcome.Error(msg))
                    }

                    override fun onResults(results: Bundle?) {
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val text = matches?.firstOrNull().orEmpty()
                        val detected = results?.getString(SpeechRecognizer.DETECTED_LANGUAGE)
                            ?.substringBefore('-')
                            ?.lowercase()
                        finish(ChunkOutcome.Text(text, detected))
                    }
                })

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    // Default speech-to-text language is always English (no user picker required).
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pfd)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, CaptionAudioExtractor.TARGET_SAMPLE_RATE)
                    if (supportedLanguages.size > 1) {
                        putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
                        putStringArrayListExtra(
                            RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES,
                            ArrayList(supportedLanguages.map { toBcp47(it) })
                        )
                    }
                }

                timeoutHandler.postDelayed({
                    finish(ChunkOutcome.Error("On-device recognizer timed out on this audio segment."))
                }, 14_000L)

                recognizer?.startListening(intent)
            } catch (t: Throwable) {
                finish(ChunkOutcome.Error(t.message ?: "Unable to start on-device speech recognizer."))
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

    private fun toBcp47(code: String): String {
        return when (code.lowercase()) {
            "en" -> "en-US"
            "ru" -> "ru-RU"
            "uk" -> "uk-UA"
            "de" -> "de-DE"
            "fr" -> "fr-FR"
            "es" -> "es-ES"
            "it" -> "it-IT"
            "pt" -> "pt-BR"
            "hi" -> "hi-IN"
            "bn" -> "bn-IN"
            else -> code
        }
    }

    private fun mapRecognizerError(code: Int): String {
        return when (code) {
            SpeechRecognizer.ERROR_AUDIO -> "On-device audio input error (service may not accept custom audio stream)."
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "Offline language pack not supported on this device."
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Offline English speech pack is not downloaded on this device."
            SpeechRecognizer.ERROR_NO_MATCH -> "No spoken words matched in audio."
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected in audio segment."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Speech service requested audio permission."
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "On-device speech recognizer is busy."
            else -> "On-device recognizer returned error #$code."
        }
    }
}
