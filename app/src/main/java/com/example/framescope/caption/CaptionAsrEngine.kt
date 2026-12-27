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
import dev.ffmpegkit.whisper.Whisper
import dev.ffmpegkit.whisper.WhisperConfig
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
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume

/**
 * On-device speech-to-caption engine:
 *
 * 1) PRIMARY (when user imports ggml-small.en-q8_0.bin or ggml-base.en-q8_0.bin):
 *    Runs REAL native whisper.cpp (libwhisper.so) 100% offline directly on the imported
 *    GGML model using a 16 kHz mono 16-bit PCM WAV extracted from the video.
 *    Produces genuine timestamps with zero SpeechRecognizer rate limits (#10).
 *
 * 2) FALLBACK (when no Whisper .bin model is imported yet):
 *    Uses Android SpeechRecognizer in ONE single streaming EXTRA_SEGMENTED_SESSION
 *    request with automatic English locale resolution (en-US -> en -> en-GB).
 *
 * All captions strip commas, full stops, and punctuation/symbols automatically.
 */
class CaptionAsrEngine(private val context: Context) {

    private data class RawSegment(
        val text: String,
        val words: List<CaptionWord> = emptyList()
    )

    private sealed interface SessionOutcome {
        data class Success(val segments: List<RawSegment>, val backendLabel: String) : SessionOutcome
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

    private val nonSpeechTagRegex = Regex("""(\[[^\]]*\]|\([^)]*\))""")

    suspend fun recognizeVideoSpeech(
        sourceUri: Uri,
        modelInfo: WhisperModelInfo?,
        targetLanguage: CaptionTargetLanguage = CaptionTargetLanguage.ENGLISH,
        onProgress: (CaptionAsrProgress.Running) -> Unit
    ): CaptionAsrProgress {
        var extracted: ExtractedSpeechAudio? = null
        var wavFile: File? = null
        return try {
            onProgress(CaptionAsrProgress.Running(0.03f, "Extracting 16 kHz speech audio…"))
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

            // ---- PATH 1: Native whisper.cpp GGML inference (when model .bin is imported) ----
            if (modelInfo != null) {
                val modelFile = File(modelInfo.localPath)
                if (!modelFile.exists() || modelFile.length() == 0L) {
                    return CaptionAsrProgress.Failed("Imported Whisper model file is missing. Please re-import it.")
                }

                onProgress(CaptionAsrProgress.Running(0.55f, "Preparing audio for ${modelInfo.displayName}…"))
                val outWav = File(extracted.pcmFile.parentFile, "whisper_in_${System.nanoTime()}.wav")
                wavFile = outWav
                withContext(Dispatchers.IO) {
                    CaptionAudioExtractor.writeWavFromPcm16(
                        pcmFile = extracted.pcmFile,
                        wavFile = outWav,
                        sampleRateHz = CaptionAudioExtractor.TARGET_SAMPLE_RATE,
                        channels = 1,
                        bitsPerSample = 16
                    )
                }

                if (!coroutineContext.isActive) return CaptionAsrProgress.Cancelled()

                onProgress(CaptionAsrProgress.Running(0.62f, "Loading ${modelInfo.displayName}…"))
                val whisperModel = WhisperRuntimeCache.getOrLoad(context, modelFile.absolutePath)

                if (!coroutineContext.isActive) return CaptionAsrProgress.Cancelled()

                val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
                val whisperLangCode = if (modelInfo.englishOnly) "en" else "auto"
                onProgress(
                    CaptionAsrProgress.Running(
                        0.72f,
                        "Transcribing offline with Whisper (${modelInfo.modelTier} • ${targetLanguage.label})…"
                    )
                )

                val result = Whisper.transcribe(
                    model = whisperModel,
                    audioPath = outWav.absolutePath,
                    config = WhisperConfig(
                        language = whisperLangCode,
                        translate = false,
                        threads = threads,
                        printTimestamps = true
                    )
                )

                if (!coroutineContext.isActive) return CaptionAsrProgress.Cancelled()

                val builtSegments = mutableListOf<CaptionSegment>()
                if (result.segments.isNotEmpty()) {
                    for (seg in result.segments) {
                        val cleanText = cleanAndScriptText(seg.text, targetLanguage)
                        if (cleanText.isEmpty()) continue
                        val sMs = seg.startMs.coerceIn(0L, extracted.durationMs)
                        val eMs = seg.endMs.coerceIn(sMs + 180L, extracted.durationMs.coerceAtLeast(sMs + 180L))
                        val words = CaptionWordTimingBuilder.distributeWords(
                            text = cleanText,
                            startMs = sMs,
                            endMs = eMs,
                            stripSymbols = true,
                            rawCueSourceText = seg.text
                        )
                        if (words.isNotEmpty()) {
                            builtSegments += CaptionSegment(
                                text = cleanText,
                                startMs = sMs,
                                endMs = eMs,
                                words = words,
                                isVisible = true,
                                detectedLanguage = targetLanguage.whisperCode
                            )
                        }
                    }
                } else {
                    val cleanAll = cleanAndScriptText(result.text, targetLanguage)
                    if (cleanAll.isNotEmpty()) {
                        val eMs = extracted.durationMs.coerceAtLeast(400L)
                        builtSegments += CaptionSegment(
                            text = cleanAll,
                            startMs = 0L,
                            endMs = eMs,
                            words = CaptionWordTimingBuilder.distributeWords(
                                text = cleanAll,
                                startMs = 0L,
                                endMs = eMs,
                                stripSymbols = true,
                                rawCueSourceText = result.text
                            ),
                            isVisible = true,
                            detectedLanguage = targetLanguage.whisperCode
                        )
                    }
                }

                if (builtSegments.isEmpty()) {
                    return CaptionAsrProgress.Unavailable(
                        message = "Whisper scanned ${extracted.durationMs / 1000}s audio but detected no speech.",
                        speechIntervalsMs = extracted.speechIntervalsMs
                    )
                }

                val secs = (result.processingTimeMs / 1000.0)
                onProgress(CaptionAsrProgress.Running(1f, "Generated ${builtSegments.size} caption segment(s)."))
                return CaptionAsrProgress.Completed(
                    segments = builtSegments.sortedBy { it.startMs },
                    detectedLanguage = targetLanguage.whisperCode,
                    engineName = modelInfo.displayName,
                    note = "Offline whisper.cpp (${modelInfo.modelTier} ${modelInfo.quantization} • ${targetLanguage.label}) • ${String.format(Locale.US, "%.1f", secs)}s"
                )
            }

            // ---- PATH 2: Android SpeechRecognizer fallback (single segmented session, English auto-fallback) ----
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
                if (onDeviceAvail) add(SessionBackend.ON_DEVICE_SEGMENTED)
                if (systemAvail) {
                    add(SessionBackend.SYSTEM_OFFLINE_SEGMENTED)
                    add(SessionBackend.SYSTEM_SEGMENTED)
                }
            }

            if (backends.isEmpty()) {
                return CaptionAsrProgress.Unavailable(
                    message = "Import a Whisper model (ggml-base.en-q8_0.bin or ggml-small.en-q8_0.bin) for offline speech generation, or import an .srt file.",
                    speechIntervalsMs = extracted.speechIntervalsMs
                )
            }

            val selectedLocale = when (targetLanguage) {
                CaptionTargetLanguage.ENGLISH -> resolveBestEnglishLocale()
                CaptionTargetLanguage.HINDI -> "hi-IN"
                CaptionTargetLanguage.BENGALI -> "bn-IN"
            }
            var chosenSegments: List<RawSegment> = emptyList()
            var usedBackendLabel: String? = null
            var lastErrorCode: Int? = null
            var lastErrorMsg: String? = null

            for ((idx, backend) in backends.withIndex()) {
                if (!coroutineContext.isActive) return CaptionAsrProgress.Cancelled()

                if (idx > 0) {
                    onProgress(CaptionAsrProgress.Running(0.62f, "Retrying with ${backend.label}…"))
                    delay(1_200L)
                } else {
                    onProgress(CaptionAsrProgress.Running(0.55f, "Generating speech…"))
                }

                val outcome = runSingleSegmentedSession(
                    pcmFile = extracted.pcmFile,
                    audioDurationMs = extracted.durationMs,
                    languageTag = selectedLocale,
                    backend = backend,
                    onSegmentProgress = { segCount ->
                        val frac = (0.56f + (segCount * 0.04f)).coerceAtMost(0.94f)
                        onProgress(CaptionAsrProgress.Running(frac, "Recognized $segCount segment(s)…"))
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
                        if (outcome.errorCode == SpeechRecognizer.ERROR_TOO_MANY_REQUESTS ||
                            outcome.errorCode == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
                        ) {
                            break
                        }
                    }
                }
            }

            if (chosenSegments.isEmpty()) {
                val hint = when {
                    lastErrorCode == SpeechRecognizer.ERROR_TOO_MANY_REQUESTS ->
                        " Import ggml-base.en-q8_0.bin or ggml-small.en-q8_0.bin for unlimited offline Whisper recognition."
                    !hasRecordPermission && (
                        lastErrorCode == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ||
                            lastErrorCode == SpeechRecognizer.ERROR_AUDIO
                        ) -> " Allow Microphone permission or import a Whisper .bin model for offline recognition."
                    else -> " Import ggml-base.en-q8_0.bin or ggml-small.en-q8_0.bin for best offline results."
                }
                return CaptionAsrProgress.Unavailable(
                    message = buildString {
                        append("Scanned ${extracted.durationMs / 1000}s audio. ")
                        append(lastErrorMsg ?: "No English speech detected.")
                        append(hint)
                    },
                    speechIntervalsMs = extracted.speechIntervalsMs
                )
            }

            val finalSegments = alignSegmentsToTimeline(
                rawSegments = chosenSegments,
                speechIntervalsMs = extracted.speechIntervalsMs,
                totalDurationMs = extracted.durationMs,
                targetLanguage = targetLanguage
            )

            if (finalSegments.isEmpty()) {
                return CaptionAsrProgress.Unavailable(
                    message = "No clean words were detected.",
                    speechIntervalsMs = extracted.speechIntervalsMs
                )
            }

            onProgress(CaptionAsrProgress.Running(1f, "Generated ${finalSegments.size} caption segment(s)."))
            val label = usedBackendLabel ?: "Android SpeechRecognizer"
            CaptionAsrProgress.Completed(
                segments = finalSegments,
                detectedLanguage = targetLanguage.whisperCode,
                engineName = label,
                note = "Generated via $label (${targetLanguage.label})"
            )
        } catch (_: CancellationException) {
            CaptionAsrProgress.Cancelled()
        } catch (t: Throwable) {
            CaptionAsrProgress.Failed(t.message ?: "Speech recognition failed.")
        } finally {
            wavFile?.let { runCatching { it.delete() } }
            extracted?.pcmFile?.let { runCatching { it.delete() } }
        }
    }

    /**
     * Automatically selects the best available English locale with strict priority:
     * en-US -> en -> en-GB -> any en-*.
     */
    private fun resolveBestEnglishLocale(): String {
        val availableTags = Locale.getAvailableLocales()
            .filter { it.language.equals("en", ignoreCase = true) }
            .map { it.toLanguageTag() }
            .toSet()

        return when {
            availableTags.any { it.equals("en-US", ignoreCase = true) } -> "en-US"
            availableTags.any { it.equals("en", ignoreCase = true) } -> "en"
            availableTags.any { it.equals("en-GB", ignoreCase = true) } -> "en-GB"
            else -> availableTags.firstOrNull() ?: "en-US"
        }
    }

    private fun cleanWhisperText(raw: String): String {
        val noTags = raw.replace(nonSpeechTagRegex, " ")
        return CaptionTextTransformer.stripSpeechSymbols(noTags, keepCombiningMarks = true)
    }

    private fun cleanAndScriptText(raw: String, targetLanguage: CaptionTargetLanguage): String {
        val cleaned = cleanWhisperText(raw)
        if (cleaned.isEmpty()) return ""
        val converted = CaptionScriptConverter.enforceTargetScript(cleaned, targetLanguage)
        return CaptionTextTransformer.stripSpeechSymbols(
            converted,
            keepCombiningMarks = targetLanguage != CaptionTargetLanguage.ENGLISH
        )
    }

    private suspend fun runSingleSegmentedSession(
        pcmFile: File,
        audioDurationMs: Long,
        languageTag: String,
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
                val p = cleanWhisperText(latestPartialText)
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
                        if (partial.isNotEmpty()) latestPartialText = partial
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
                            finish(SessionOutcome.Error(SpeechRecognizer.ERROR_NO_MATCH, "No English words matched."))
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
                            finish(SessionOutcome.Error(SpeechRecognizer.ERROR_NO_MATCH, "No English words matched."))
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
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, backend.preferOffline)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                    putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readPfd)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, CaptionAudioExtractor.TARGET_SAMPLE_RATE)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        putExtra(RecognizerIntent.EXTRA_REQUEST_WORD_TIMING, true)
                    }
                }

                val timeoutMs = (audioDurationMs + 16_000L).coerceIn(18_000L, 120_000L)
                mainHandler.postDelayed({
                    flushPartialIfNeeded()
                    if (collectedSegments.isNotEmpty()) {
                        finish(SessionOutcome.Success(collectedSegments.toList(), backend.label))
                    } else {
                        finish(SessionOutcome.Error(null, "Speech recognition timed out."))
                    }
                }, timeoutMs)

                recognizer?.startListening(intent)

                val pipeWriter = writePfd
                if (pipeWriter != null) {
                    writePfd = null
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
                            // Pipe closed early.
                        }
                    }
                }
            } catch (t: Throwable) {
                finish(SessionOutcome.Error(null, t.message ?: "Unable to start speech recognizer."))
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun parseBundleToSegment(bundle: Bundle): RawSegment? {
        val rawText = bundle
            .getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull()
            .orEmpty()
        val cleaned = cleanWhisperText(rawText)
        if (cleaned.isEmpty()) return null

        val timedWords = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                val parts = bundle.getParcelableArrayList(
                    SpeechRecognizer.RECOGNITION_PARTS,
                    RecognitionPart::class.java
                )
                if (!parts.isNullOrEmpty()) {
                    val result = mutableListOf<CaptionWord>()
                    parts.forEachIndexed { idx, part ->
                        val wText = cleanWhisperText(part.formattedText ?: part.rawText)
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

        return RawSegment(text = cleaned, words = timedWords)
    }

    private fun alignSegmentsToTimeline(
        rawSegments: List<RawSegment>,
        speechIntervalsMs: List<Pair<Long, Long>>,
        totalDurationMs: Long,
        targetLanguage: CaptionTargetLanguage
    ): List<CaptionSegment> {
        val safeTotal = totalDurationMs.coerceAtLeast(500L)

        fun applyScript(seg: RawSegment): RawSegment {
            val mappedText = cleanAndScriptText(seg.text, targetLanguage)
            val mappedWords = seg.words.mapNotNull { w ->
                val wt = cleanAndScriptText(w.text, targetLanguage)
                if (wt.isBlank()) null else w.copy(text = wt)
            }
            return RawSegment(text = mappedText, words = mappedWords)
        }

        val scripted = rawSegments.map(::applyScript).filter { it.text.isNotBlank() }
        if (scripted.isEmpty()) return emptyList()

        val hasEngineTimestamps = scripted.all { seg ->
            seg.words.isNotEmpty() && seg.words.first().startMs >= 0L && seg.words.last().endMs <= safeTotal + 2_000L
        }
        if (hasEngineTimestamps) {
            return scripted.map { seg ->
                val startMs = seg.words.first().startMs.coerceIn(0L, safeTotal)
                val endMs = seg.words.last().endMs.coerceIn(startMs + 120L, safeTotal)
                CaptionSegment(
                    text = seg.text,
                    startMs = startMs,
                    endMs = endMs,
                    words = seg.words,
                    isVisible = true,
                    detectedLanguage = targetLanguage.whisperCode
                )
            }.sortedBy { it.startMs }
        }

        if (speechIntervalsMs.size == scripted.size) {
            return scripted.mapIndexed { idx, seg ->
                val (sMs, eMs) = speechIntervalsMs[idx]
                val safeEnd = eMs.coerceAtLeast(sMs + 200L)
                CaptionSegment(
                    text = seg.text,
                    startMs = sMs,
                    endMs = safeEnd,
                    words = CaptionWordTimingBuilder.distributeWords(seg.text, sMs, safeEnd, stripSymbols = true),
                    isVisible = true,
                    detectedLanguage = targetLanguage.whisperCode
                )
            }
        }

        val spanStart = speechIntervalsMs.firstOrNull()?.first ?: 0L
        val spanEnd = (speechIntervalsMs.lastOrNull()?.second ?: safeTotal)
            .coerceAtLeast(spanStart + scripted.size * 300L)
        val totalSpan = (spanEnd - spanStart).coerceAtLeast(300L)
        val weights = scripted.map { it.text.split(Regex("\\s+")).size.coerceAtLeast(1).toFloat() }
        val totalWeight = weights.sum().coerceAtLeast(1f)

        var cursor = spanStart
        return scripted.mapIndexed { idx, seg ->
            val dur = if (idx == scripted.lastIndex) {
                (spanEnd - cursor).coerceAtLeast(250L)
            } else {
                ((weights[idx] / totalWeight) * totalSpan).toLong().coerceAtLeast(250L)
            }
            val startMs = cursor
            val endMs = (cursor + dur).coerceAtMost(spanEnd.coerceAtLeast(startMs + 250L))
            cursor = endMs
            CaptionSegment(
                text = seg.text,
                startMs = startMs,
                endMs = endMs,
                words = CaptionWordTimingBuilder.distributeWords(seg.text, startMs, endMs, stripSymbols = true),
                isVisible = true,
                detectedLanguage = targetLanguage.whisperCode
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
            SpeechRecognizer.ERROR_NO_MATCH -> "No English spoken words matched."
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer is busy."
            SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_SERVER_DISCONNECTED ->
                "Speech service disconnected."
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected in audio."
            SpeechRecognizer.ERROR_TOO_MANY_REQUESTS ->
                "Android SpeechRecognizer rate limit reached (error #10)."
            else -> "Speech recognizer returned error #$code."
        }
    }
}
