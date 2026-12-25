package com.example.framescope.caption

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognitionPart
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
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume

/**
 * Single-session streaming speech-to-caption engine built for Android API 33–36.
 *
 * Key design fixes for ERROR_TOO_MANY_REQUESTS (error #10):
 * - Streams the ENTIRE extracted 16 kHz mono PCM audio in ONE SpeechRecognizer session
 *   using RecognizerIntent.EXTRA_SEGMENTED_SESSION + ParcelFileDescriptor.createPipe()
 *   (instead of firing 8–32 rapid-fire requests that trigger Android rate limiting).
 * - Immediately stops retrying when ERROR_TOO_MANY_REQUESTS (10) is returned so the
 *   service quota cools down instead of getting extended.
 * - Uses fixed English ("en-US") default with no language-picker UI.
 * - Extracts genuine word-level timestamps from RecognitionPart when provided by the engine.
 * - Strips all commas, periods, and punctuation/symbols from recognized speech output.
 */
class CaptionAsrEngine(private val context: Context) {

    private data class RawSegment(
        val text: String,
        val words: List<CaptionWord> = emptyList(),
        val detectedLanguage: String? = null
    )

    private sealed interface SessionOutcome {
        data class Success(
            val segments: List<RawSegment>,
            val backendLabel: String
        ) : SessionOutcome

        data class Error(
            val errorCode: Int?,
            val message: String,
            val partialSegments: List<RawSegment> = emptyList()
        ) : SessionOutcome
    }

    private enum class SessionBackend(val label: String, val onDevice: Boolean, val preferOffline: Boolean) {
        ON_DEVICE_SEGMENTED("Android On-Device ASR", onDevice = true, preferOffline = true),
        SYSTEM_OFFLINE_SEGMENTED("System SpeechRecognizer (Offline)", onDevice = false, preferOffline = true),
        SYSTEM_SEGMENTED("System SpeechRecognizer", onDevice = false, preferOffline = false)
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

            if (!coroutineContext.isActive) return CaptionAsrProgress.Cancelled()

            if (extracted.durationMs <= 200L || extracted.pcmFile.length() <= 640L) {
                return CaptionAsrProgress.Unavailable(
                    message = "No speech audio found in this video.",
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

            // Strictly ordered minimal backend list — max 1 attempt per tier to avoid error #10 rate limits!
            val backends = buildList {
                if (onDeviceAvail) add(SessionBackend.ON_DEVICE_SEGMENTED)
                if (systemAvail) {
                    add(SessionBackend.SYSTEM_OFFLINE_SEGMENTED)
                    add(SessionBackend.SYSTEM_SEGMENTED)
                }
            }

            if (backends.isEmpty()) {
                val modelLabel = modelInfo?.displayName ?: "TinyASR"
                val extra = if (!TinyAsrNativeBridge.isNativeLibraryLoaded) {
                    " Note: Android SpeechRecognizer service is unavailable on this device, and libtinyasr.so is not bundled in this APK."
                } else ""
                return CaptionAsrProgress.Unavailable(
                    message = "Extracted ${extracted.durationMs / 1000}s audio for $modelLabel.$extra Import a valid .srt file or add captions manually.",
                    speechIntervalsMs = extracted.speechIntervalsMs
                )
            }

            val supportedLangs = modelInfo?.supportedLanguages?.ifEmpty { listOf("en") } ?: listOf("en")
            var chosenSegments: List<RawSegment> = emptyList()
            var usedBackendLabel: String? = null
            var lastErrorCode: Int? = null
            var lastErrorMsg: String? = null

            for ((idx, backend) in backends.withIndex()) {
                if (!coroutineContext.isActive) return CaptionAsrProgress.Cancelled()

                // Give the recognition service a clean cooldown before switching backends.
                if (idx > 0) {
                    onProgress(
                        CaptionAsrProgress.Running(
                            0.62f,
                            "Retrying with ${backend.label}…"
                        )
                    )
                    delay(1_200L)
                } else {
                    onProgress(
                        CaptionAsrProgress.Running(
                            0.55f,
                            "Generating speech captions (single session)…"
                        )
                    )
                }

                val outcome = runSingleSegmentedSession(
                    pcmFile = extracted.pcmFile,
                    audioDurationMs = extracted.durationMs,
                    backend = backend,
                    onSegmentProgress = { segCount ->
                        val frac = (0.56f + (segCount * 0.04f)).coerceAtMost(0.94f)
                        onProgress(
                            CaptionAsrProgress.Running(
                                frac,
                                "Recognized $segCount speech segment(s)…"
                            )
                        )
                    }
                )

                when (outcome) {
                    is SessionOutcome.Success -> {
                        if (outcome.segments.isNotEmpty()) {
                            chosenSegments = outcome.segments
                            usedBackendLabel = outcome.backendLabel
                            break
                        }
                    }
                    is SessionOutcome.Error -> {
                        lastErrorCode = outcome.errorCode
                        lastErrorMsg = outcome.message
                        if (outcome.partialSegments.isNotEmpty()) {
                            chosenSegments = outcome.partialSegments
                            usedBackendLabel = backend.label
                            break
                        }
                        // CRITICAL: Stop immediately on rate limit (#10) — retrying extends the cooldown!
                        if (outcome.errorCode == SpeechRecognizer.ERROR_TOO_MANY_REQUESTS) {
                            break
                        }
                        // Do not keep retrying if permission is explicitly denied.
                        if (outcome.errorCode == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                            break
                        }
                    }
                }
            }

            if (chosenSegments.isEmpty()) {
                val hint = when {
                    lastErrorCode == SpeechRecognizer.ERROR_TOO_MANY_REQUESTS ->
                        " Please wait 30–60 seconds before tapping Generate Speech again."
                    !hasRecordPermission && (
                        lastErrorCode == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ||
                            lastErrorCode == SpeechRecognizer.ERROR_AUDIO
                        ) -> " Allow Microphone permission so Android SpeechRecognizer can process video audio."
                    else -> ""
                }
                return CaptionAsrProgress.Unavailable(
                    message = buildString {
                        append("Scanned ${extracted.durationMs / 1000}s audio. ")
                        append(lastErrorMsg ?: "No spoken words were detected.")
                        append(hint)
                    },
                    speechIntervalsMs = extracted.speechIntervalsMs
                )
            }

            val finalSegments = alignSegmentsToTimeline(
                rawSegments = chosenSegments,
                speechIntervalsMs = extracted.speechIntervalsMs,
                totalDurationMs = extracted.durationMs,
                supportedLanguages = supportedLangs
            )

            if (finalSegments.isEmpty()) {
                return CaptionAsrProgress.Unavailable(
                    message = "Audio was scanned, but no clean spoken words remained after filtering.",
                    speechIntervalsMs = extracted.speechIntervalsMs
                )
            }

            val lastLang = finalSegments.lastOrNull()?.detectedLanguage ?: "en"
            onProgress(CaptionAsrProgress.Running(1f, "Generated ${finalSegments.size} caption segment(s)."))
            val label = usedBackendLabel ?: "Android SpeechRecognizer"
            val note = buildString {
                append("Generated via $label (single session) • No symbols")
                if (modelInfo != null && !TinyAsrNativeBridge.isNativeLibraryLoaded) {
                    append(" • ${modelInfo.displayName} metadata validated")
                }
            }
            CaptionAsrProgress.Completed(
                segments = finalSegments,
                detectedLanguage = lastLang,
                engineName = label,
                note = note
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

    private suspend fun runSingleSegmentedSession(
        pcmFile: File,
        audioDurationMs: Long,
        backend: SessionBackend,
        onSegmentProgress: (Int) -> Unit
    ): SessionOutcome = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            var recognizer: SpeechRecognizer? = null
            var readPfd: ParcelFileDescriptor? = null
            var writePfd: ParcelFileDescriptor? = null
            var writerJob: Job? = null
            var finished = false

            val collectedSegments = mutableListOf<RawSegment>()
            var latestPartialText = ""
            val mainHandler = Handler(Looper.getMainLooper())

            fun cleanup() {
                mainHandler.removeCallbacksAndMessages(null)
                writerJob?.cancel()
                writerJob = null
                runCatching { recognizer?.cancel() }
                runCatching { recognizer?.destroy() }
                recognizer = null
                runCatching { writePfd?.close() }
                writePfd = null
                runCatching { readPfd?.close() }
                readPfd = null
            }

            fun flushPartialIfNeeded() {
                val p = CaptionTextTransformer.stripSpeechSymbols(latestPartialText, keepCombiningMarks = true)
                if (p.isNotEmpty() && collectedSegments.none { it.text == p }) {
                    collectedSegments += RawSegment(text = p)
                }
                latestPartialText = ""
            }

            fun finish(outcome: SessionOutcome) {
                if (finished) return
                finished = true
                cleanup()
                if (cont.isActive) cont.resume(outcome)
            }

            cont.invokeOnCancellation {
                mainHandler.post { cleanup() }
            }

            try {
                val pipe = ParcelFileDescriptor.createPipe()
                readPfd = pipe[0]
                writePfd = pipe[1]

                recognizer = if (backend.onDevice) {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                } else {
                    SpeechRecognizer.createSpeechRecognizer(context)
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
                            latestPartialText = partial
                        }
                    }

                    override fun onSegmentResults(segmentResults: Bundle) {
                        val seg = parseBundleToSegment(segmentResults)
                        if (seg != null) {
                            collectedSegments += seg
                            latestPartialText = ""
                            onSegmentProgress(collectedSegments.size)
                        }
                    }

                    override fun onEndOfSegmentedSession() {
                        flushPartialIfNeeded()
                        if (collectedSegments.isNotEmpty()) {
                            finish(SessionOutcome.Success(collectedSegments.toList(), backend.label))
                        } else {
                            finish(
                                SessionOutcome.Error(
                                    errorCode = SpeechRecognizer.ERROR_NO_MATCH,
                                    message = "No spoken words matched in audio."
                                )
                            )
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        val seg = results?.let { parseBundleToSegment(it) }
                        if (seg != null) {
                            collectedSegments += seg
                            latestPartialText = ""
                        } else {
                            flushPartialIfNeeded()
                        }
                        if (collectedSegments.isNotEmpty()) {
                            finish(SessionOutcome.Success(collectedSegments.toList(), backend.label))
                        } else {
                            finish(
                                SessionOutcome.Error(
                                    errorCode = SpeechRecognizer.ERROR_NO_MATCH,
                                    message = "No spoken words matched in audio."
                                )
                            )
                        }
                    }

                    override fun onError(error: Int) {
                        flushPartialIfNeeded()
                        if (collectedSegments.isNotEmpty() &&
                            (error == SpeechRecognizer.ERROR_NO_MATCH ||
                                error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                                error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED)
                        ) {
                            finish(SessionOutcome.Success(collectedSegments.toList(), backend.label))
                        } else {
                            finish(
                                SessionOutcome.Error(
                                    errorCode = error,
                                    message = mapRecognizerError(error),
                                    partialSegments = collectedSegments.toList()
                                )
                            )
                        }
                    }
                })

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    // Fixed English default — never request missing ru-RU / uk-UA packs.
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, backend.preferOffline)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)

                    // Single segmented streaming session — prevents ERROR_TOO_MANY_REQUESTS (#10)!
                    putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readPfd)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, CaptionAudioExtractor.TARGET_SAMPLE_RATE)

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        putExtra(RecognizerIntent.EXTRA_REQUEST_WORD_TIMING, true)
                    }
                }

                // Allow generous timeout scaled to the full video length (min 18s, max 120s).
                val timeoutMs = (audioDurationMs + 16_000L).coerceIn(18_000L, 120_000L)
                mainHandler.postDelayed({
                    flushPartialIfNeeded()
                    if (collectedSegments.isNotEmpty()) {
                        finish(SessionOutcome.Success(collectedSegments.toList(), backend.label))
                    } else {
                        finish(
                            SessionOutcome.Error(
                                errorCode = null,
                                message = "Speech recognition timed out while processing audio."
                            )
                        )
                    }
                }, timeoutMs)

                recognizer?.startListening(intent)

                // Stream the full raw headerless 16 kHz mono PCM through the pipe; kernel backpressure paces reading.
                val pipeWriter = writePfd
                if (pipeWriter != null) {
                    writePfd = null // ownership transferred to AutoCloseOutputStream
                    writerJob = CoroutineScope(Dispatchers.IO).launch {
                        try {
                            ParcelFileDescriptor.AutoCloseOutputStream(pipeWriter).use { out ->
                                FileInputStream(pcmFile).use { input ->
                                    val buf = ByteArray(4096)
                                    while (isActive) {
                                        val read = input.read(buf)
                                        if (read <= 0) break
                                        out.write(buf, 0, read)
                                    }
                                    out.flush()
                                }
                            }
                        } catch (_: Throwable) {
                            // Read side closed early or cancelled.
                        }
                    }
                }
            } catch (t: Throwable) {
                finish(
                    SessionOutcome.Error(
                        errorCode = null,
                        message = t.message ?: "Unable to start speech recognizer."
                    )
                )
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun parseBundleToSegment(bundle: Bundle): RawSegment? {
        val rawText = bundle
            .getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull()
            .orEmpty()
        val cleaned = CaptionTextTransformer.stripSpeechSymbols(rawText, keepCombiningMarks = true)
        if (cleaned.isEmpty()) return null

        val detectedLang = bundle.getString(SpeechRecognizer.DETECTED_LANGUAGE)
            ?.substringBefore('-')
            ?.lowercase()

        val timedWords = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                val parts = bundle.getParcelableArrayList(
                    SpeechRecognizer.RECOGNITION_PARTS,
                    RecognitionPart::class.java
                )
                if (!parts.isNullOrEmpty()) {
                    val result = mutableListOf<CaptionWord>()
                    parts.forEachIndexed { idx, part ->
                        val wText = CaptionTextTransformer.stripSpeechSymbols(
                            part.formattedText ?: part.rawText,
                            keepCombiningMarks = true
                        )
                        if (wText.isNotEmpty()) {
                            val startMs = part.timestampMillis.coerceAtLeast(0L)
                            val nextStart = parts.getOrNull(idx + 1)?.timestampMillis
                                ?.takeIf { it > startMs }
                                ?: (startMs + 320L)
                            result += CaptionWord(
                                text = wText,
                                startMs = startMs,
                                endMs = nextStart.coerceAtLeast(startMs + 60L)
                            )
                        }
                    }
                    result.takeIf { list -> list.isNotEmpty() && list.any { it.startMs > 0L } }
                } else null
            }.getOrNull().orEmpty()
        } else {
            emptyList()
        }

        return RawSegment(
            text = cleaned,
            words = timedWords,
            detectedLanguage = detectedLang
        )
    }

    private fun alignSegmentsToTimeline(
        rawSegments: List<RawSegment>,
        speechIntervalsMs: List<Pair<Long, Long>>,
        totalDurationMs: Long,
        supportedLanguages: List<String>
    ): List<CaptionSegment> {
        val safeTotal = totalDurationMs.coerceAtLeast(500L)

        // If engine returned genuine per-word timestamps, keep them directly!
        val hasEngineTimestamps = rawSegments.all { seg ->
            seg.words.isNotEmpty() && seg.words.first().startMs >= 0L && seg.words.last().endMs <= safeTotal + 2_000L
        }
        if (hasEngineTimestamps) {
            return rawSegments.mapNotNull { seg ->
                val clean = CaptionTextTransformer.stripSpeechSymbols(seg.text, keepCombiningMarks = true)
                if (clean.isEmpty()) return@mapNotNull null
                val startMs = seg.words.first().startMs.coerceIn(0L, safeTotal)
                val endMs = seg.words.last().endMs.coerceIn(startMs + 120L, safeTotal)
                val lang = seg.detectedLanguage
                    ?: CaptionTextTransformer.detectScriptLanguageHint(clean, supportedLanguages)
                CaptionSegment(
                    text = clean,
                    startMs = startMs,
                    endMs = endMs,
                    words = seg.words,
                    isVisible = true,
                    detectedLanguage = lang
                )
            }.sortedBy { it.startMs }
        }

        // Exact 1:1 alignment when VAD interval count matches segment count
        if (speechIntervalsMs.size == rawSegments.size) {
            return rawSegments.mapIndexed { idx, seg ->
                val (sMs, eMs) = speechIntervalsMs[idx]
                val safeEnd = eMs.coerceAtLeast(sMs + 200L)
                val lang = seg.detectedLanguage
                    ?: CaptionTextTransformer.detectScriptLanguageHint(seg.text, supportedLanguages)
                CaptionSegment(
                    text = seg.text,
                    startMs = sMs,
                    endMs = safeEnd,
                    words = CaptionWordTimingBuilder.distributeWords(seg.text, sMs, safeEnd),
                    isVisible = true,
                    detectedLanguage = lang
                )
            }
        }

        // Smooth proportional distribution across active speech span
        val spanStart = speechIntervalsMs.firstOrNull()?.first ?: 0L
        val spanEnd = (speechIntervalsMs.lastOrNull()?.second ?: safeTotal)
            .coerceAtLeast(spanStart + rawSegments.size * 300L)
        val totalSpan = (spanEnd - spanStart).coerceAtLeast(300L)
        val weights = rawSegments.map { it.text.split(Regex("\\s+")).size.coerceAtLeast(1).toFloat() }
        val totalWeight = weights.sum().coerceAtLeast(1f)

        var cursor = spanStart
        return rawSegments.mapIndexed { idx, seg ->
            val dur = if (idx == rawSegments.lastIndex) {
                (spanEnd - cursor).coerceAtLeast(250L)
            } else {
                ((weights[idx] / totalWeight) * totalSpan).toLong().coerceAtLeast(250L)
            }
            val startMs = cursor
            val endMs = (cursor + dur).coerceAtMost(spanEnd.coerceAtLeast(startMs + 250L))
            cursor = endMs
            val lang = seg.detectedLanguage
                ?: CaptionTextTransformer.detectScriptLanguageHint(seg.text, supportedLanguages)
            CaptionSegment(
                text = seg.text,
                startMs = startMs,
                endMs = endMs,
                words = CaptionWordTimingBuilder.distributeWords(seg.text, startMs, endMs),
                isVisible = true,
                detectedLanguage = lang
            )
        }
    }

    private fun mapRecognizerError(code: Int): String {
        return when (code) {
            SpeechRecognizer.ERROR_AUDIO -> "Audio input error — speech service rejected the audio stream."
            SpeechRecognizer.ERROR_CLIENT -> "Speech service client error."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is needed by Android SpeechRecognizer."
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "English speech language is not supported on this device."
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Offline English speech pack is not downloaded on this device."
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                "Offline English speech pack unavailable and network failed."
            SpeechRecognizer.ERROR_NO_MATCH -> "No spoken words matched in audio."
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer is busy — try again in a moment."
            SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_SERVER_DISCONNECTED ->
                "Speech recognition service disconnected."
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected in audio."
            SpeechRecognizer.ERROR_TOO_MANY_REQUESTS ->
                "Too many speech requests (error #10) — rate limit reached."
            else -> "Speech recognizer returned error #$code."
        }
    }
}
