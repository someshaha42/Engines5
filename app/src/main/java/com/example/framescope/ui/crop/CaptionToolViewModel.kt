package com.example.framescope.ui.crop

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Typeface
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.framescope.caption.CaptionAnimationStyle
import com.example.framescope.caption.CaptionAsrEngine
import com.example.framescope.caption.CaptionAsrProgress
import com.example.framescope.caption.CaptionAutoFitResult
import com.example.framescope.caption.CaptionCanvasRenderer
import com.example.framescope.caption.CaptionConfig
import com.example.framescope.caption.CaptionFontManager
import com.example.framescope.caption.CaptionFontSnapshot
import com.example.framescope.caption.CaptionGenerationMode
import com.example.framescope.caption.CaptionGreenScreenExporter
import com.example.framescope.caption.CaptionProjectData
import com.example.framescope.caption.CaptionProjectRepository
import com.example.framescope.caption.CaptionScriptConverter
import com.example.framescope.caption.CaptionSegment
import com.example.framescope.caption.CaptionTargetLanguage
import com.example.framescope.caption.CaptionTextOutputMode
import com.example.framescope.caption.CaptionTransform
import com.example.framescope.caption.CaptionVisibleRows
import com.example.framescope.caption.CaptionWord
import com.example.framescope.caption.CaptionWordRef
import com.example.framescope.caption.CaptionWordStyle
import com.example.framescope.caption.CaptionWordTimingBuilder
import com.example.framescope.caption.CaptionWordView
import com.example.framescope.caption.SrtCodec
import com.example.framescope.caption.WhisperModelManager
import com.example.framescope.caption.WhisperModelSnapshot
import com.example.framescope.caption.WhisperRuntimeCache
import com.example.framescope.crop.CanvasAspectMode
import com.example.framescope.crop.CropAspectRatio
import com.example.framescope.crop.CropExportJob
import com.example.framescope.crop.CropExportJobStatus
import com.example.framescope.crop.CropExportState
import com.example.framescope.crop.CropMediaInspector
import com.example.framescope.crop.CropMediaType
import com.example.framescope.crop.CropProjectRecord
import com.example.framescope.crop.CropProjectsRepository
import com.example.framescope.crop.ImportedMediaInfo
import com.example.framescope.crop.NormalizedCropRect
import com.example.framescope.crop.VideoBitrateMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

private data class CaptionEditSnapshot(
    val segments: List<CaptionSegment>,
    val config: CaptionConfig
)

data class CaptionToolUiState(
    val isLoadingMedia: Boolean = false,
    val media: ImportedMediaInfo? = null,
    val showImportPanel: Boolean = true,
    val currentProjectId: String? = null,
    val currentProjectTitle: String? = null,
    val currentLocalCopyPath: String? = null,
    val copyOriginalSourceEnabled: Boolean = false,
    val recentProjects: List<CropProjectRecord> = emptyList(),
    val projectThumbnails: Map<String, Bitmap> = emptyMap(),

    // Whisper GGML Model state
    val modelSnapshot: WhisperModelSnapshot = WhisperModelSnapshot(),
    val isImportingModel: Boolean = false,

    // Speech Recognition state
    val isRecognizing: Boolean = false,
    val recognitionProgress: Float = 0f,
    val recognitionStatus: String = "",
    val lastEngineNote: String? = null,
    val detectedLanguage: String = "en",

    // Caption data & style
    val segments: List<CaptionSegment> = emptyList(),
    val selectedSegmentId: String? = null,
    val config: CaptionConfig = CaptionConfig(),

    // Playback & Preview
    val isVideoPlaying: Boolean = false,
    val videoVolume: Float = 1f,
    val overlayOpacity: Float = 1f,
    val isGreenScreenPreviewMode: Boolean = true,
    val currentVideoPositionMs: Long = 0L,
    val seekRequestMs: Long? = null,

    // Undo / Redo
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,

    // Auto-zoom & Free auto-crop bounds computed from active captions + wordView + visibleRows
    val maxCaptionScale: Float = 1f,
    val pendingAutoCropRect: NormalizedCropRect? = null,

    // Custom imported text font & emoji font (managed separately)
    val fontSnapshot: CaptionFontSnapshot = CaptionFontSnapshot(),
    val textTypeface: Typeface? = null,
    val emojiTypeface: Typeface? = null,

    // Export jobs (solid #00FF00 green screen MP4)
    val exportJobs: List<CropExportJob> = emptyList(),
    val lastExportedFilePath: String? = null,

    val message: String? = null
) {
    val activeSegmentIndex: Int
        get() {
            if (segments.isEmpty()) return -1
            val bySelection = selectedSegmentId?.let { id -> segments.indexOfFirst { it.id == id } } ?: -1
            if (bySelection >= 0) return bySelection
            val byTime = segments.indexOfFirst { currentVideoPositionMs in it.startMs..it.endMs }
            return if (byTime >= 0) byTime else 0
        }

    val activeSegment: CaptionSegment?
        get() = activeSegmentIndex.takeIf { it in segments.indices }?.let { segments[it] }

    val outputWidth: Int
        get() = ((media?.displayWidth ?: 1080) and 1.inv()).coerceIn(320, 1920)

    val outputHeight: Int
        get() = ((media?.displayHeight ?: 1920) and 1.inv()).coerceIn(320, 1920)
}

class CaptionToolViewModel(private val appContext: Context) : ViewModel() {

    private val projectsRepo = CropProjectsRepository(appContext, projectsFileName = "caption_projects.json")
    private val captionRepo = CaptionProjectRepository(appContext)
    private val modelManager = WhisperModelManager(appContext)
    private val fontManager = CaptionFontManager(appContext)
    private val asrEngine = CaptionAsrEngine(appContext)

    private val _uiState = MutableStateFlow(CaptionToolUiState())
    val uiState: StateFlow<CaptionToolUiState> = _uiState.asStateFlow()

    private val undoStack = ArrayDeque<CaptionEditSnapshot>()
    private val redoStack = ArrayDeque<CaptionEditSnapshot>()
    private var recognitionJob: Job? = null
    private val exportJobCoroutines = mutableMapOf<String, Job>()
    private var pendingGestureSnapshot: CaptionEditSnapshot? = null
    private var pendingParagraphEditSnapshot: CaptionEditSnapshot? = null
    private var pendingSpeechStartAfterLoad: Boolean = false

    init {
        viewModelScope.launch {
            projectsRepo.copyOriginalSourceFlow.collect { enabled ->
                _uiState.update { it.copy(copyOriginalSourceEnabled = enabled) }
            }
        }
        refreshModelSnapshot()
        refreshFontSnapshot()
        refreshRecentProjects()
    }

    fun refreshModelSnapshot() {
        viewModelScope.launch {
            val snap = modelManager.loadSnapshot()
            _uiState.update { it.copy(modelSnapshot = snap) }
        }
    }

    fun refreshFontSnapshot() {
        viewModelScope.launch {
            val snap = fontManager.loadSnapshot()
            val textTf = CaptionFontManager.resolveTypeface(snap.selectedFont)
            val emojiTf = CaptionFontManager.resolveTypeface(snap.selectedEmojiFont)
            _uiState.update { cur ->
                val syncedConfig = cur.config.copy(
                    selectedFontId = snap.selectedFontId,
                    selectedEmojiFontId = snap.selectedEmojiFontId
                )
                cur.copy(
                    fontSnapshot = snap,
                    textTypeface = textTf,
                    emojiTypeface = emojiTf,
                    config = syncedConfig
                )
            }
        }
    }

    fun importFont(uri: Uri, isEmoji: Boolean) {
        viewModelScope.launch {
            val res = fontManager.importFont(uri, isEmoji)
            val snap = fontManager.loadSnapshot()
            val textTf = CaptionFontManager.resolveTypeface(snap.selectedFont)
            val emojiTf = CaptionFontManager.resolveTypeface(snap.selectedEmojiFont)
            res.fold(
                onSuccess = { info ->
                    _uiState.update { cur ->
                        val nextCfg = cur.config.copy(
                            selectedFontId = snap.selectedFontId,
                            selectedEmojiFontId = snap.selectedEmojiFontId
                        )
                        val autoFit = computeAutoFit(cur.segments, nextCfg, cur.media, textTf, emojiTf)
                        val nextMaxScale = autoFit?.maxSafeScale ?: cur.maxCaptionScale
                        val finalCfg = if (autoFit != null) {
                            nextCfg.copy(
                                transform = nextCfg.transform.copy(
                                    scale = nextCfg.transform.scale.coerceIn(0.15f, autoFit.maxSafeScale)
                                )
                            )
                        } else nextCfg
                        cur.copy(
                            fontSnapshot = snap,
                            textTypeface = textTf,
                            emojiTypeface = emojiTf,
                            config = finalCfg,
                            maxCaptionScale = nextMaxScale,
                            message = "${if (isEmoji) "Emoji font" else "Font"} added: ${info.displayName}"
                        )
                    }
                    persistCurrentCaptionData()
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(message = err.message ?: "Not supported — invalid font file.")
                    }
                }
            )
        }
    }

    fun selectFont(fontId: String?, isEmoji: Boolean) {
        viewModelScope.launch {
            val snap = fontManager.selectFont(fontId, isEmoji)
            val textTf = CaptionFontManager.resolveTypeface(snap.selectedFont)
            val emojiTf = CaptionFontManager.resolveTypeface(snap.selectedEmojiFont)
            _uiState.update { cur ->
                val nextCfg = cur.config.copy(
                    selectedFontId = snap.selectedFontId,
                    selectedEmojiFontId = snap.selectedEmojiFontId
                )
                val autoFit = computeAutoFit(cur.segments, nextCfg, cur.media, textTf, emojiTf)
                val nextMaxScale = autoFit?.maxSafeScale ?: cur.maxCaptionScale
                val finalCfg = if (autoFit != null) {
                    nextCfg.copy(
                        transform = nextCfg.transform.copy(
                            scale = nextCfg.transform.scale.coerceIn(0.15f, autoFit.maxSafeScale)
                        )
                    )
                } else nextCfg
                cur.copy(
                    fontSnapshot = snap,
                    textTypeface = textTf,
                    emojiTypeface = emojiTf,
                    config = finalCfg,
                    maxCaptionScale = nextMaxScale
                )
            }
            persistCurrentCaptionData()
        }
    }

    fun removeFont(fontId: String, isEmoji: Boolean) {
        viewModelScope.launch {
            val snap = fontManager.removeFont(fontId, isEmoji)
            val textTf = CaptionFontManager.resolveTypeface(snap.selectedFont)
            val emojiTf = CaptionFontManager.resolveTypeface(snap.selectedEmojiFont)
            _uiState.update { cur ->
                cur.copy(
                    fontSnapshot = snap,
                    textTypeface = textTf,
                    emojiTypeface = emojiTf,
                    config = cur.config.copy(
                        selectedFontId = snap.selectedFontId,
                        selectedEmojiFontId = snap.selectedEmojiFontId
                    )
                )
            }
            persistCurrentCaptionData()
        }
    }

    // ---- Stroke, Shadow & Shadow Position ----

    fun updateStrokeWidthLive(width: Float) {
        beginTransformGesture()
        _uiState.update { state ->
            state.copy(config = state.config.copy(strokeWidth = width.coerceIn(0f, 100f)))
        }
    }

    fun updateStrokeColor(colorArgb: Int) {
        _uiState.update { state ->
            state.copy(config = state.config.copy(strokeColorArgb = colorArgb))
        }
    }

    fun updateShadowStrengthLive(strength: Float) {
        beginTransformGesture()
        _uiState.update { state ->
            state.copy(config = state.config.copy(shadowStrength = strength.coerceIn(0f, 100f)))
        }
    }

    fun updateShadowColor(colorArgb: Int) {
        _uiState.update { state ->
            state.copy(config = state.config.copy(shadowColorArgb = colorArgb))
        }
    }

    fun updateShadowOffsetLive(offsetX: Float, offsetY: Float) {
        beginTransformGesture()
        _uiState.update { state ->
            state.copy(
                config = state.config.copy(
                    shadowOffsetX = offsetX.coerceIn(-1f, 1f),
                    shadowOffsetY = offsetY.coerceIn(-1f, 1f)
                )
            )
        }
    }

    fun resetShadowOffset() {
        beginTransformGesture()
        _uiState.update { state ->
            state.copy(config = state.config.copy(shadowOffsetX = 0f, shadowOffsetY = 0f))
        }
    }

    fun commitStyleGesture() {
        pendingGestureSnapshot?.let { before ->
            val current = _uiState.value
            if (before.config != current.config) {
                undoStack.addLast(before)
                if (undoStack.size > 40) undoStack.removeFirst()
                redoStack.clear()
                val autoFit = computeAutoFit(current.segments, current.config, current.media)
                val nextMaxScale = autoFit?.maxSafeScale ?: current.maxCaptionScale
                val finalCfg = if (autoFit != null) {
                    current.config.copy(
                        transform = current.config.transform.copy(
                            scale = current.config.transform.scale.coerceIn(0.15f, autoFit.maxSafeScale)
                        )
                    )
                } else current.config
                _uiState.update {
                    it.copy(
                        config = finalCfg,
                        maxCaptionScale = nextMaxScale,
                        canUndo = undoStack.isNotEmpty(),
                        canRedo = redoStack.isNotEmpty()
                    )
                }
                persistCurrentCaptionData()
            }
        }
        pendingGestureSnapshot = null
    }

    fun refreshRecentProjects() {
        viewModelScope.launch {
            val projects = projectsRepo.loadValidProjects()
            _uiState.update { it.copy(recentProjects = projects) }
            val thumbs = mutableMapOf<String, Bitmap>()
            projects.forEach { proj ->
                projectsRepo.loadThumbnail(proj)?.let { bmp -> thumbs[proj.id] = bmp }
            }
            _uiState.update { it.copy(projectThumbnails = thumbs) }
        }
    }

    fun setCopyOriginalSource(enabled: Boolean) {
        viewModelScope.launch {
            projectsRepo.setCopyOriginalSource(enabled)
        }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    fun openImportPanel() {
        saveProjectOnExit()
        _uiState.update { it.copy(showImportPanel = true, isVideoPlaying = false) }
    }

    fun closeImportPanelIfLoaded() {
        if (_uiState.value.media != null) {
            _uiState.update { it.copy(showImportPanel = false) }
        }
    }

    // ---- Whisper GGML Model Options ----

    fun importModel(uri: Uri) {
        importModels(listOf(uri))
    }

    fun importModels(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isImportingModel = true) }
            val batch = modelManager.importModels(uris)
            val snap = modelManager.loadSnapshot()
            val summary = buildString {
                if (batch.imported.isNotEmpty()) {
                    append("Imported ${batch.imported.size} model")
                    if (batch.imported.size > 1) append("s")
                }
                if (batch.skippedDuplicates > 0) {
                    if (isNotEmpty()) append(" • ")
                    append("${batch.skippedDuplicates} already added")
                }
                if (batch.unsupportedCount > 0) {
                    if (isNotEmpty()) append(" • ")
                    append("${batch.unsupportedCount} not supported")
                }
                if (isEmpty()) {
                    append(
                        batch.errorMessages.firstOrNull()
                            ?: "Not supported — invalid Whisper GGML model or ZIP file."
                    )
                }
            }
            _uiState.update { current ->
                current.copy(
                    modelSnapshot = snap,
                    isImportingModel = false,
                    message = summary
                )
            }
        }
    }

    fun replaceModel(modelId: String, uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isImportingModel = true) }
            val result = modelManager.replaceModel(modelId, uri)
            val snap = modelManager.loadSnapshot()
            _uiState.update { current ->
                result.fold(
                    onSuccess = { info ->
                        current.copy(
                            modelSnapshot = snap,
                            isImportingModel = false,
                            message = "Replaced model with ${info.displayName}."
                        )
                    },
                    onFailure = { err ->
                        current.copy(
                            modelSnapshot = snap,
                            isImportingModel = false,
                            message = err.message ?: "Failed to replace Whisper model."
                        )
                    }
                )
            }
        }
    }

    fun selectModel(modelId: String) {
        viewModelScope.launch {
            val snap = modelManager.selectModel(modelId)
            _uiState.update {
                it.copy(
                    modelSnapshot = snap,
                    message = snap.selectedModel?.let { m -> "Selected ${m.displayName}" }
                )
            }
        }
    }

    fun removeModel(modelId: String) {
        viewModelScope.launch {
            val snap = modelManager.removeModel(modelId)
            _uiState.update {
                it.copy(
                    modelSnapshot = snap,
                    message = "Whisper model removed from app storage."
                )
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        viewModelScope.launch {
            WhisperRuntimeCache.releaseAll()
        }
    }

    // ---- Media Import & Projects ----

    fun importVideo(uri: Uri, autoStartSpeech: Boolean = true) {
        recognitionJob?.cancel()
        recognitionJob = null
        pendingSpeechStartAfterLoad = false
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoadingMedia = true,
                    isVideoPlaying = false,
                    isRecognizing = false,
                    recognitionProgress = 0f,
                    recognitionStatus = ""
                )
            }
            val inspected = CropMediaInspector.inspect(appContext, uri).getOrNull()
            if (inspected == null) {
                _uiState.update {
                    it.copy(isLoadingMedia = false, message = "Unable to open selected video.")
                }
                return@launch
            }
            if (inspected.mediaType != CropMediaType.VIDEO) {
                _uiState.update {
                    it.copy(isLoadingMedia = false, message = "Please import a video file for Speech to Caption.")
                }
                return@launch
            }

            val projectId = UUID.randomUUID().toString()
            val localCopy = if (_uiState.value.copyOriginalSourceEnabled) {
                projectsRepo.copySourceToInternalStorage(projectId, uri, inspected.extension)
            } else null

            val effectiveUri = localCopy?.let { Uri.fromFile(File(it)) } ?: uri
            val finalMedia = inspected.copy(uri = effectiveUri)

            val record = CropProjectRecord(
                id = projectId,
                title = finalMedia.displayName,
                mediaTypeName = CropMediaType.VIDEO.name,
                sourceUriString = uri.toString(),
                localCopyPath = localCopy,
                aspectRatioName = CropAspectRatio.FREE.name,
                canvasAspectModeName = CanvasAspectMode.ORIGINAL.name,
                outputWidth = finalMedia.displayWidth,
                outputHeight = finalMedia.displayHeight,
                durationMs = finalMedia.durationMs,
                updatedAtMs = System.currentTimeMillis()
            )
            projectsRepo.upsertProject(record)

            undoStack.clear()
            redoStack.clear()

            _uiState.update {
                it.copy(
                    isLoadingMedia = false,
                    media = finalMedia,
                    showImportPanel = false,
                    currentProjectId = projectId,
                    currentProjectTitle = finalMedia.displayName,
                    currentLocalCopyPath = localCopy,
                    segments = emptyList(),
                    selectedSegmentId = null,
                    config = CaptionConfig(),
                    detectedLanguage = "en",
                    lastEngineNote = null,
                    currentVideoPositionMs = 0L,
                    seekRequestMs = 0L,
                    isVideoPlaying = false,
                    canUndo = false,
                    canRedo = false,
                    message = if (autoStartSpeech) {
                        "Video loaded — generating speech automatically…"
                    } else {
                        "Video loaded — checking speech permission…"
                    }
                )
            }
            persistCurrentCaptionData()
            refreshRecentProjects()

            val shouldStartNow = autoStartSpeech || pendingSpeechStartAfterLoad
            pendingSpeechStartAfterLoad = false
            if (shouldStartNow) {
                startSpeechRecognition(forceRestart = true)
            }
        }
    }

    fun openProject(project: CropProjectRecord) {
        recognitionJob?.cancel()
        recognitionJob = null
        pendingSpeechStartAfterLoad = false
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMedia = true, isVideoPlaying = false) }
            val localFile = project.localCopyPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
            val uri = if (localFile != null) Uri.fromFile(localFile) else Uri.parse(project.sourceUriString)
            val inspected = CropMediaInspector.inspect(appContext, uri).getOrNull()?.copy(uri = uri)
            if (inspected == null) {
                _uiState.update {
                    it.copy(isLoadingMedia = false, message = "Source video is no longer accessible.")
                }
                return@launch
            }
            val savedData = captionRepo.load(project.id)
            undoStack.clear()
            redoStack.clear()
            _uiState.update {
                it.copy(
                    isLoadingMedia = false,
                    media = inspected,
                    showImportPanel = false,
                    currentProjectId = project.id,
                    currentProjectTitle = project.title,
                    currentLocalCopyPath = project.localCopyPath,
                    segments = savedData?.segments.orEmpty(),
                    selectedSegmentId = savedData?.segments?.firstOrNull()?.id,
                    config = (savedData?.config ?: CaptionConfig()).let { cfg ->
                        cfg.copy(
                            globalVisible = true,
                            wordHighlighting = true,
                            transform = cfg.transform.copy(offsetX = 0f)
                        )
                    },
                    detectedLanguage = "en",
                    currentVideoPositionMs = 0L,
                    seekRequestMs = 0L,
                    isVideoPlaying = false,
                    canUndo = false,
                    canRedo = false
                )
            }
        }
    }

    fun deleteProject(projectId: String) {
        viewModelScope.launch {
            projectsRepo.deleteProject(projectId)
            captionRepo.delete(projectId)
            if (_uiState.value.currentProjectId == projectId) {
                _uiState.update {
                    it.copy(
                        media = null,
                        showImportPanel = true,
                        currentProjectId = null,
                        segments = emptyList()
                    )
                }
            }
            refreshRecentProjects()
        }
    }

    fun saveProjectOnExit() {
        persistCurrentCaptionData()
    }

    private fun persistCurrentCaptionData() {
        val snap = _uiState.value
        val pid = snap.currentProjectId ?: return
        viewModelScope.launch {
            captionRepo.save(
                CaptionProjectData(
                    projectId = pid,
                    segments = snap.segments,
                    config = snap.config,
                    detectedLanguage = snap.detectedLanguage,
                    selectedModelId = snap.modelSnapshot.selectedModel?.id
                )
            )
        }
    }

    // ---- Offline Speech Recognition ----

    fun startSpeechRecognition(forceRestart: Boolean = true) {
        val state = _uiState.value
        val media = state.media ?: run {
            if (state.isLoadingMedia) {
                pendingSpeechStartAfterLoad = true
            } else {
                _uiState.update { it.copy(message = "Import a video first.") }
            }
            return
        }
        if (state.isRecognizing && !forceRestart) return

        recognitionJob?.cancel()
        recognitionJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isRecognizing = true,
                    recognitionProgress = 0.02f,
                    recognitionStatus = "Starting automatic speech generation…",
                    lastEngineNote = null
                )
            }

            val result = asrEngine.recognizeVideoSpeech(
                sourceUri = media.uri,
                modelInfo = state.modelSnapshot.selectedModel,
                targetLanguage = state.config.targetLanguage,
                onProgress = { running ->
                    _uiState.update {
                        it.copy(
                            isRecognizing = true,
                            recognitionProgress = running.progress,
                            recognitionStatus = running.status
                        )
                    }
                }
            )

            when (result) {
                is CaptionAsrProgress.Completed -> {
                    pushUndoSnapshot()
                    val current = _uiState.value
                    val autoFit = CaptionCanvasRenderer.computeAutoFitAndCrop(
                        segments = result.segments,
                        config = current.config,
                        canvasWidth = media.displayWidth,
                        canvasHeight = media.displayHeight
                    )
                    val nextMaxScale = autoFit?.maxSafeScale ?: current.maxCaptionScale
                    val nextConfig = if (autoFit != null) {
                        current.config.copy(
                            transform = CaptionTransform(
                                offsetX = 0f,
                                offsetY = 0f,
                                scale = autoFit.maxSafeScale
                            )
                        )
                    } else current.config
                    val nextAutoCrop = autoFit?.let {
                        NormalizedCropRect(
                            left = it.cropLeftFraction,
                            top = it.cropTopFraction,
                            right = it.cropRightFraction,
                            bottom = it.cropBottomFraction
                        )
                    }
                    _uiState.update {
                        it.copy(
                            isRecognizing = false,
                            recognitionProgress = 1f,
                            recognitionStatus = "Done • ${result.segments.size} segment(s)",
                            lastEngineNote = result.note ?: result.engineName,
                            detectedLanguage = result.detectedLanguage,
                            segments = result.segments,
                            selectedSegmentId = result.segments.firstOrNull()?.id,
                            seekRequestMs = result.segments.firstOrNull()?.startMs ?: 0L,
                            config = nextConfig,
                            maxCaptionScale = nextMaxScale,
                            pendingAutoCropRect = nextAutoCrop,
                            canUndo = undoStack.isNotEmpty(),
                            canRedo = redoStack.isNotEmpty(),
                            message = "Generated ${result.segments.size} caption segment(s)."
                        )
                    }
                    persistCurrentCaptionData()
                }
                is CaptionAsrProgress.Unavailable -> {
                    _uiState.update {
                        it.copy(
                            isRecognizing = false,
                            recognitionProgress = 0f,
                            recognitionStatus = "",
                            lastEngineNote = result.message,
                            message = result.message
                        )
                    }
                }
                is CaptionAsrProgress.Cancelled -> {
                    _uiState.update {
                        it.copy(
                            isRecognizing = false,
                            recognitionProgress = 0f,
                            recognitionStatus = "Cancelled",
                            message = result.message
                        )
                    }
                }
                is CaptionAsrProgress.Failed -> {
                    _uiState.update {
                        it.copy(
                            isRecognizing = false,
                            recognitionProgress = 0f,
                            recognitionStatus = "Failed",
                            lastEngineNote = result.message,
                            message = result.message
                        )
                    }
                }
                is CaptionAsrProgress.Running -> Unit
            }
        }
    }

    fun cancelSpeechRecognition() {
        recognitionJob?.cancel()
        recognitionJob = null
        _uiState.update {
            it.copy(
                isRecognizing = false,
                recognitionProgress = 0f,
                recognitionStatus = "Cancelled",
                message = "Speech recognition cancelled."
            )
        }
    }

    // ---- Caption Style & Output Options ----

    fun consumePendingAutoCropRect() {
        _uiState.update { it.copy(pendingAutoCropRect = null) }
    }

    private fun computeAutoFit(
        segments: List<CaptionSegment>,
        config: CaptionConfig,
        media: ImportedMediaInfo?,
        textTf: Typeface? = _uiState.value.textTypeface,
        emojiTf: Typeface? = _uiState.value.emojiTypeface
    ): CaptionAutoFitResult? {
        if (media == null || segments.isEmpty()) return null
        return CaptionCanvasRenderer.computeAutoFitAndCrop(
            segments = segments,
            config = config,
            canvasWidth = media.displayWidth,
            canvasHeight = media.displayHeight,
            textTypeface = textTf,
            emojiTypeface = emojiTf
        )
    }

    private fun updateStyleAndRefit(
        snapToMaxZoom: Boolean,
        emitAutoCrop: Boolean,
        transform: (CaptionConfig) -> CaptionConfig
    ) {
        pushUndoSnapshot()
        _uiState.update { state ->
            val updatedCfg = transform(state.config)
            val autoFit = computeAutoFit(state.segments, updatedCfg, state.media)
            val nextMaxScale = autoFit?.maxSafeScale ?: state.maxCaptionScale
            val nextScale = if (autoFit != null) {
                if (snapToMaxZoom) {
                    autoFit.maxSafeScale
                } else {
                    updatedCfg.transform.scale.coerceIn(0.15f, autoFit.maxSafeScale)
                }
            } else {
                updatedCfg.transform.scale
            }
            val nextTransform = updatedCfg.transform.copy(
                offsetX = 0f,
                offsetY = if (snapToMaxZoom && autoFit != null) 0f else updatedCfg.transform.offsetY,
                scale = nextScale
            )
            val nextAutoCrop = if (emitAutoCrop && autoFit != null) {
                NormalizedCropRect(
                    left = autoFit.cropLeftFraction,
                    top = autoFit.cropTopFraction,
                    right = autoFit.cropRightFraction,
                    bottom = autoFit.cropBottomFraction
                )
            } else {
                state.pendingAutoCropRect
            }
            state.copy(
                config = updatedCfg.copy(transform = nextTransform),
                maxCaptionScale = nextMaxScale,
                pendingAutoCropRect = nextAutoCrop,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        persistCurrentCaptionData()
    }

    fun selectAnimationStyle(style: CaptionAnimationStyle) {
        updateStyleAndRefit(snapToMaxZoom = false, emitAutoCrop = true) {
            it.copy(animationStyle = style)
        }
    }

    fun updateAnimationAccentColor(colorArgb: Int) {
        updateConfig { it.withAnimationAccentColor(colorArgb) }
    }

    fun selectWordView(wordView: CaptionWordView) {
        updateStyleAndRefit(snapToMaxZoom = true, emitAutoCrop = true) {
            it.copy(wordView = wordView)
        }
    }

    fun selectVisibleRows(visibleRows: CaptionVisibleRows) {
        updateStyleAndRefit(snapToMaxZoom = true, emitAutoCrop = true) {
            it.copy(visibleRows = visibleRows)
        }
    }

    fun selectTextOutputMode(mode: CaptionTextOutputMode) {
        updateConfig { it.copy(textOutputMode = mode) }
    }

    fun selectGenerationMode(mode: CaptionGenerationMode) {
        updateStyleAndRefit(snapToMaxZoom = false, emitAutoCrop = true) {
            it.copy(generationMode = mode)
        }
    }

    fun selectWordStyle(style: CaptionWordStyle) {
        updateStyleAndRefit(snapToMaxZoom = false, emitAutoCrop = true) {
            it.copy(wordStyle = style)
        }
    }

    fun selectTargetLanguage(language: CaptionTargetLanguage) {
        val current = _uiState.value
        if (current.config.targetLanguage == language) return
        pushUndoSnapshot()
        val updatedConfig = current.config.copy(targetLanguage = language)
        val convertedSegments = if (current.segments.isNotEmpty()) {
            current.segments.map { seg ->
                val newText = CaptionScriptConverter.enforceTargetScript(seg.text, language)
                val newWords = seg.words.map { w ->
                    w.copy(text = CaptionScriptConverter.enforceTargetScript(w.text, language))
                }
                seg.copy(
                    text = newText,
                    words = newWords,
                    detectedLanguage = language.whisperCode
                )
            }
        } else {
            current.segments
        }
        val autoFit = computeAutoFit(convertedSegments, updatedConfig, current.media)
        val nextMaxScale = autoFit?.maxSafeScale ?: current.maxCaptionScale
        val finalConfig = if (autoFit != null) {
            updatedConfig.copy(
                transform = updatedConfig.transform.copy(
                    scale = updatedConfig.transform.scale.coerceIn(0.15f, autoFit.maxSafeScale)
                )
            )
        } else {
            updatedConfig
        }
        _uiState.update { state ->
            state.copy(
                config = finalConfig,
                segments = convertedSegments,
                detectedLanguage = language.whisperCode,
                maxCaptionScale = nextMaxScale,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        persistCurrentCaptionData()
    }

    /**
     * Attaches the active media imported via CropToolViewModel so Crop Mode controls
     * and Caption Mode controls stay synchronized on the same video/image project.
     */
    fun attachMedia(
        media: ImportedMediaInfo,
        projectId: String?,
        projectTitle: String?,
        localCopyPath: String?
    ) {
        val current = _uiState.value
        if (current.media?.uri == media.uri && current.currentProjectId == projectId) return

        viewModelScope.launch {
            val savedData = projectId?.let { captionRepo.load(it) }
            undoStack.clear()
            redoStack.clear()
            val loadedSegments = if (projectId != null && savedData != null) savedData.segments else emptyList()
            val loadedConfig = savedData?.config ?: _uiState.value.config
            val loadedAutoFit = computeAutoFit(loadedSegments, loadedConfig, media)
            val clampedConfig = if (loadedAutoFit != null) {
                loadedConfig.copy(
                    transform = loadedConfig.transform.copy(
                        offsetX = 0f,
                        scale = loadedConfig.transform.scale.coerceIn(0.15f, loadedAutoFit.maxSafeScale)
                    )
                )
            } else loadedConfig
            _uiState.update {
                it.copy(
                    media = media,
                    showImportPanel = false,
                    currentProjectId = projectId,
                    currentProjectTitle = projectTitle ?: media.displayName,
                    currentLocalCopyPath = localCopyPath,
                    segments = loadedSegments,
                    selectedSegmentId = loadedSegments.firstOrNull()?.id,
                    config = clampedConfig,
                    maxCaptionScale = loadedAutoFit?.maxSafeScale ?: 1f,
                    pendingAutoCropRect = null,
                    currentVideoPositionMs = 0L,
                    seekRequestMs = 0L,
                    canUndo = false,
                    canRedo = false
                )
            }
        }
    }

    /**
     * Updates the full caption text from the unified paragraph editor without losing
     * overall video timeline duration.
     */
    fun replaceAllCaptionText(newParagraphText: String) {
        val clean = newParagraphText.trim()
        val state = _uiState.value
        pushUndoSnapshot()
        if (clean.isEmpty()) {
            _uiState.update {
                it.copy(
                    segments = emptyList(),
                    selectedSegmentId = null,
                    canUndo = undoStack.isNotEmpty(),
                    canRedo = redoStack.isNotEmpty()
                )
            }
            persistCurrentCaptionData()
            return
        }
        val startMs = state.segments.minOfOrNull { it.startMs } ?: 0L
        val fallbackEnd = (state.media?.durationMs ?: 10_000L).coerceAtLeast(startMs + 1_000L)
        val endMs = state.segments.maxOfOrNull { it.endMs }?.coerceAtLeast(startMs + 500L) ?: fallbackEnd
        val singleSeg = CaptionSegment(
            text = clean,
            startMs = startMs,
            endMs = endMs,
            words = CaptionWordTimingBuilder.distributeWords(
                text = clean,
                startMs = startMs,
                endMs = endMs,
                stripSymbols = false,
                rawCueSourceText = clean
            ),
            isVisible = true,
            detectedLanguage = "en"
        )
        _uiState.update {
            it.copy(
                segments = listOf(singleSeg),
                selectedSegmentId = singleSeg.id,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        persistCurrentCaptionData()
    }

    fun beginParagraphEdit() {
        if (pendingParagraphEditSnapshot == null) {
            val s = _uiState.value
            pendingParagraphEditSnapshot = CaptionEditSnapshot(s.segments, s.config)
        }
    }

    /**
     * Lightweight live update for direct inline BasicTextField editing.
     * Avoids pushing an undo snapshot or writing to disk on every keystroke.
     */
    fun updateParagraphTextLive(newParagraphText: String) {
        val clean = newParagraphText.trim()
        val state = _uiState.value
        if (pendingParagraphEditSnapshot == null) {
            pendingParagraphEditSnapshot = CaptionEditSnapshot(state.segments, state.config)
        }
        if (clean.isEmpty()) {
            _uiState.update {
                it.copy(
                    segments = emptyList(),
                    selectedSegmentId = null
                )
            }
            return
        }
        val startMs = state.segments.minOfOrNull { it.startMs } ?: 0L
        val fallbackEnd = (state.media?.durationMs ?: 10_000L).coerceAtLeast(startMs + 1_000L)
        val endMs = state.segments.maxOfOrNull { it.endMs }?.coerceAtLeast(startMs + 500L) ?: fallbackEnd
        val existingId = state.segments.singleOrNull()?.id
        val singleSeg = CaptionSegment(
            id = existingId ?: UUID.randomUUID().toString(),
            text = clean,
            startMs = startMs,
            endMs = endMs,
            words = CaptionWordTimingBuilder.distributeWords(
                text = clean,
                startMs = startMs,
                endMs = endMs,
                stripSymbols = false,
                rawCueSourceText = clean
            ),
            isVisible = true,
            detectedLanguage = "en"
        )
        _uiState.update {
            it.copy(
                segments = listOf(singleSeg),
                selectedSegmentId = singleSeg.id
            )
        }
    }

    fun commitParagraphEdit() {
        val before = pendingParagraphEditSnapshot ?: return
        pendingParagraphEditSnapshot = null
        val current = _uiState.value
        if (before.segments != current.segments) {
            undoStack.addLast(before)
            if (undoStack.size > 40) undoStack.removeFirst()
            redoStack.clear()
            val autoFit = computeAutoFit(current.segments, current.config, current.media)
            val nextMaxScale = autoFit?.maxSafeScale ?: current.maxCaptionScale
            val nextConfig = if (autoFit != null) {
                current.config.copy(
                    transform = current.config.transform.copy(
                        scale = current.config.transform.scale.coerceIn(0.15f, autoFit.maxSafeScale)
                    )
                )
            } else current.config
            _uiState.update {
                it.copy(
                    config = nextConfig,
                    maxCaptionScale = nextMaxScale,
                    canUndo = undoStack.isNotEmpty(),
                    canRedo = redoStack.isNotEmpty()
                )
            }
            persistCurrentCaptionData()
        }
    }

    fun setOverlayOpacity(opacity: Float) {
        _uiState.update { it.copy(overlayOpacity = opacity.coerceIn(0f, 1f)) }
    }

    fun setVideoVolume(volume: Float) {
        _uiState.update { it.copy(videoVolume = volume.coerceIn(0f, 1f)) }
    }

    fun toggleGreenScreenPreviewMode() {
        _uiState.update { it.copy(isGreenScreenPreviewMode = !it.isGreenScreenPreviewMode) }
    }

    fun beginTransformGesture() {
        if (pendingGestureSnapshot == null) {
            val s = _uiState.value
            pendingGestureSnapshot = CaptionEditSnapshot(s.segments, s.config)
        }
    }

    fun updateCaptionTransform(offsetX: Float, offsetY: Float, scale: Float) {
        val maxAllowed = _uiState.value.maxCaptionScale.coerceAtLeast(0.15f)
        val next = CaptionTransform(
            offsetX = 0f,
            offsetY = offsetY.coerceIn(-0.49f, 0.49f),
            scale = scale.coerceIn(0.15f, maxAllowed)
        )
        _uiState.update { it.copy(config = it.config.copy(transform = next)) }
    }

    fun updateCaptionScaleLive(scale: Float) {
        beginTransformGesture()
        val maxAllowed = _uiState.value.maxCaptionScale.coerceAtLeast(0.15f)
        val clamped = scale.coerceIn(0.15f, maxAllowed)
        _uiState.update { state ->
            state.copy(
                config = state.config.copy(
                    transform = state.config.transform.copy(
                        offsetX = 0f,
                        scale = clamped
                    )
                )
            )
        }
    }

    fun commitTransformGesture() {
        pendingGestureSnapshot?.let { before ->
            val current = _uiState.value
            if (before.config.transform != current.config.transform) {
                undoStack.addLast(before)
                if (undoStack.size > 40) undoStack.removeFirst()
                redoStack.clear()
                _uiState.update {
                    it.copy(canUndo = undoStack.isNotEmpty(), canRedo = redoStack.isNotEmpty())
                }
                persistCurrentCaptionData()
            }
        }
        pendingGestureSnapshot = null
    }

    fun resetCaptionTransform() {
        updateConfig { it.copy(transform = CaptionTransform()) }
    }

    // ---- Playback ----

    fun toggleVideoPlayPause() {
        _uiState.update { it.copy(isVideoPlaying = !it.isVideoPlaying) }
    }

    fun setVideoPlaying(playing: Boolean) {
        _uiState.update { it.copy(isVideoPlaying = playing) }
    }

    fun updateVideoPosition(posMs: Long) {
        _uiState.update { it.copy(currentVideoPositionMs = posMs.coerceAtLeast(0L)) }
    }

    fun seekVideo(posMs: Long) {
        val clamped = posMs.coerceIn(0L, _uiState.value.media?.durationMs ?: Long.MAX_VALUE)
        _uiState.update { it.copy(currentVideoPositionMs = clamped, seekRequestMs = clamped) }
    }

    fun clearSeekRequest() {
        _uiState.update { it.copy(seekRequestMs = null) }
    }

    // ---- Undo / Redo ----

    private fun pushUndoSnapshot() {
        val s = _uiState.value
        undoStack.addLast(CaptionEditSnapshot(s.segments, s.config))
        if (undoStack.size > 40) undoStack.removeFirst()
        redoStack.clear()
    }

    private fun updateConfig(transform: (CaptionConfig) -> CaptionConfig) {
        pushUndoSnapshot()
        _uiState.update {
            it.copy(
                config = transform(it.config),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        persistCurrentCaptionData()
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        val current = _uiState.value
        redoStack.addLast(CaptionEditSnapshot(current.segments, current.config))
        val prev = undoStack.removeLast()
        _uiState.update {
            it.copy(
                segments = prev.segments,
                config = prev.config,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        persistCurrentCaptionData()
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        val current = _uiState.value
        undoStack.addLast(CaptionEditSnapshot(current.segments, current.config))
        val next = redoStack.removeLast()
        _uiState.update {
            it.copy(
                segments = next.segments,
                config = next.config,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        persistCurrentCaptionData()
    }

    // ---- Caption Segment & Word Editing ----

    fun selectAndJumpToSegment(segmentId: String) {
        val seg = _uiState.value.segments.firstOrNull { it.id == segmentId } ?: return
        _uiState.update {
            it.copy(
                selectedSegmentId = seg.id,
                currentVideoPositionMs = seg.startMs,
                seekRequestMs = seg.startMs
            )
        }
    }

    fun navigateSegment(delta: Int) {
        val list = _uiState.value.segments
        if (list.isEmpty()) return
        val cur = _uiState.value.activeSegmentIndex.coerceAtLeast(0)
        val nextIdx = (cur + delta).coerceIn(0, list.lastIndex)
        selectAndJumpToSegment(list[nextIdx].id)
    }

    fun addCaptionSegmentAtPlayhead(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val s = _uiState.value
        val dur = s.media?.durationMs ?: 10_000L
        val startMs = s.currentVideoPositionMs.coerceIn(0L, (dur - 200L).coerceAtLeast(0L))
        val endMs = (startMs + 2_500L).coerceAtMost(dur.coerceAtLeast(startMs + 1_000L))
        val seg = CaptionSegment(
            text = clean,
            startMs = startMs,
            endMs = endMs,
            words = CaptionWordTimingBuilder.distributeWords(clean, startMs, endMs, stripSymbols = false),
            isVisible = true,
            detectedLanguage = "en"
        )
        pushUndoSnapshot()
        val updated = (s.segments + seg).sortedBy { it.startMs }
        _uiState.update {
            it.copy(
                segments = updated,
                selectedSegmentId = seg.id,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        persistCurrentCaptionData()
    }

    fun updateSegment(segmentId: String, newText: String, newStartMs: Long, newEndMs: Long) {
        val clean = newText.trim()
        if (clean.isEmpty()) return
        val safeStart = newStartMs.coerceAtLeast(0L)
        val safeEnd = newEndMs.coerceAtLeast(safeStart + 120L)
        pushUndoSnapshot()
        val updated = _uiState.value.segments.map { seg ->
            if (seg.id == segmentId) {
                seg.copy(
                    text = clean,
                    startMs = safeStart,
                    endMs = safeEnd,
                    words = CaptionWordTimingBuilder.distributeWords(clean, safeStart, safeEnd, stripSymbols = false)
                )
            } else seg
        }.sortedBy { it.startMs }
        _uiState.update {
            it.copy(
                segments = updated,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        persistCurrentCaptionData()
    }

    fun toggleSegmentVisibility(segmentId: String) {
        pushUndoSnapshot()
        val updated = _uiState.value.segments.map { seg ->
            if (seg.id == segmentId) seg.copy(isVisible = !seg.isVisible) else seg
        }
        _uiState.update {
            it.copy(
                segments = updated,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        persistCurrentCaptionData()
    }

    fun deleteSegment(segmentId: String) {
        pushUndoSnapshot()
        val updated = _uiState.value.segments.filterNot { it.id == segmentId }
        _uiState.update {
            it.copy(
                segments = updated,
                selectedSegmentId = updated.firstOrNull()?.id,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        persistCurrentCaptionData()
    }

    fun updateIndividualWord(
        segmentId: String,
        wordId: String,
        newText: String,
        newStartMs: Long,
        newEndMs: Long
    ) {
        val clean = newText.trim()
        if (clean.isEmpty()) return
        pushUndoSnapshot()
        val updated = _uiState.value.segments.map { seg ->
            if (seg.id != segmentId) seg
            else {
                val baseWords = seg.effectiveWords()
                val nextWords = baseWords.map { w ->
                    if (w.id == wordId) {
                        val sMs = newStartMs.coerceAtLeast(0L)
                        val eMs = newEndMs.coerceAtLeast(sMs + 40L)
                        w.copy(text = clean, startMs = sMs, endMs = eMs)
                    } else w
                }.sortedBy { it.startMs }
                seg.copy(
                    text = CaptionWordTimingBuilder.rebuildTextFromWords(nextWords),
                    startMs = nextWords.minOf { it.startMs },
                    endMs = nextWords.maxOf { it.endMs },
                    words = nextWords
                )
            }
        }.sortedBy { it.startMs }
        _uiState.update {
            it.copy(
                segments = updated,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        persistCurrentCaptionData()
    }

    fun deleteIndividualWord(segmentId: String, wordId: String) {
        pushUndoSnapshot()
        val updated = _uiState.value.segments.mapNotNull { seg ->
            if (seg.id != segmentId) seg
            else {
                val remaining = seg.effectiveWords().filterNot { it.id == wordId }
                if (remaining.isEmpty()) null
                else seg.copy(
                    text = CaptionWordTimingBuilder.rebuildTextFromWords(remaining),
                    words = remaining
                )
            }
        }
        _uiState.update {
            it.copy(
                segments = updated,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        persistCurrentCaptionData()
    }

    fun updateGroupedPageWords(updates: List<Pair<CaptionWordRef, String>>) {
        if (updates.isEmpty()) return
        val updateMap = updates.associate { (ref, rawText) ->
            (ref.segmentId to ref.word.id) to rawText.trim()
        }
        pushUndoSnapshot()
        val updated = _uiState.value.segments.mapNotNull { seg ->
            val touched = seg.effectiveWords().any { w -> updateMap.containsKey(seg.id to w.id) }
            if (!touched) {
                seg
            } else {
                val nextWords = mutableListOf<CaptionWord>()
                for (w in seg.effectiveWords()) {
                    val key = seg.id to w.id
                    if (!updateMap.containsKey(key)) {
                        nextWords += w
                    } else {
                        val cleaned = updateMap[key].orEmpty()
                        if (cleaned.isNotBlank()) {
                            val parts = cleaned.split(Regex("\\s+")).filter { it.isNotBlank() }
                            if (parts.size == 1) {
                                nextWords += w.copy(text = parts.first())
                            } else {
                                nextWords += CaptionWordTimingBuilder.distributeWords(cleaned, w.startMs, w.endMs, stripSymbols = false)
                            }
                        }
                    }
                }
                if (nextWords.isEmpty()) null
                else seg.copy(
                    text = CaptionWordTimingBuilder.rebuildTextFromWords(nextWords),
                    startMs = nextWords.minOf { it.startMs },
                    endMs = nextWords.maxOf { it.endMs },
                    words = nextWords.sortedBy { it.startMs }
                )
            }
        }.sortedBy { it.startMs }
        _uiState.update {
            it.copy(
                segments = updated,
                selectedSegmentId = updated.firstOrNull { s -> s.id == it.selectedSegmentId }?.id
                    ?: updated.firstOrNull()?.id,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        persistCurrentCaptionData()
    }

    fun deleteGroupedPageWords(refs: List<CaptionWordRef>) {
        if (refs.isEmpty()) return
        val removeKeys = refs.map { it.segmentId to it.word.id }.toSet()
        pushUndoSnapshot()
        val updated = _uiState.value.segments.mapNotNull { seg ->
            val remaining = seg.effectiveWords().filterNot { w -> (seg.id to w.id) in removeKeys }
            if (remaining.isEmpty()) null
            else seg.copy(
                text = CaptionWordTimingBuilder.rebuildTextFromWords(remaining),
                startMs = remaining.minOf { it.startMs },
                endMs = remaining.maxOf { it.endMs },
                words = remaining
            )
        }.sortedBy { it.startMs }
        _uiState.update {
            it.copy(
                segments = updated,
                selectedSegmentId = updated.firstOrNull()?.id,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        persistCurrentCaptionData()
    }

    // ---- SRT Import & Download ----

    fun importSrtFromUri(uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val maxSrtBytes = 2 * 1024 * 1024 // 2 MB strict cap for subtitle files
                    var displayName: String? = null
                    var reportedSize = -1L

                    runCatching {
                        appContext.contentResolver.query(
                            uri,
                            arrayOf(
                                android.provider.OpenableColumns.DISPLAY_NAME,
                                android.provider.OpenableColumns.SIZE
                            ),
                            null,
                            null,
                            null
                        )?.use { cursor ->
                            if (cursor.moveToFirst()) {
                                val nameIdx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                                if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                                    displayName = cursor.getString(nameIdx)
                                }
                                val sizeIdx = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
                                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                                    reportedSize = cursor.getLong(sizeIdx)
                                }
                            }
                        }
                    }

                    val safeName = displayName?.trim().orEmpty()
                    if (safeName.isNotEmpty() && !safeName.lowercase().endsWith(".srt")) {
                        return@withContext Result.failure<List<CaptionSegment>>(
                            IllegalArgumentException("Please select a .srt subtitle file (not \"$safeName\").")
                        )
                    }

                    val mimeType = runCatching { appContext.contentResolver.getType(uri) }.getOrNull()?.lowercase().orEmpty()
                    if (mimeType.startsWith("video/") || mimeType.startsWith("image/") ||
                        mimeType.startsWith("audio/") || mimeType.contains("zip") || mimeType.contains("pdf")
                    ) {
                        return@withContext Result.failure<List<CaptionSegment>>(
                            IllegalArgumentException("Unsupported file type. Please choose a .srt subtitle file.")
                        )
                    }

                    if (reportedSize > maxSrtBytes) {
                        return@withContext Result.failure<List<CaptionSegment>>(
                            IllegalArgumentException("File is too large for an SRT subtitle file (max 2 MB).")
                        )
                    }

                    val bytes = appContext.contentResolver.openInputStream(uri)?.use { stream ->
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val read = stream.read(buf)
                            if (read <= 0) break
                            total += read
                            if (total > maxSrtBytes) {
                                return@withContext Result.failure<List<CaptionSegment>>(
                                    IllegalArgumentException("File exceeds 2 MB limit — not a valid SRT file.")
                                )
                            }
                            out.write(buf, 0, read)
                        }
                        out.toByteArray()
                    } ?: return@withContext Result.failure<List<CaptionSegment>>(
                        IllegalArgumentException("Unable to read selected file.")
                    )

                    if (bytes.isEmpty()) {
                        return@withContext Result.failure<List<CaptionSegment>>(
                            IllegalArgumentException("Selected SRT file is empty.")
                        )
                    }

                    // Detect UTF-16 BOM or reject binary files containing null bytes.
                    val isUtf16Le = bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()
                    val isUtf16Be = bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()
                    if (!isUtf16Le && !isUtf16Be) {
                        val checkLen = minOf(bytes.size, 4096)
                        var nullCount = 0
                        for (i in 0 until checkLen) {
                            if (bytes[i] == 0.toByte()) nullCount++
                        }
                        if (nullCount > 0) {
                            return@withContext Result.failure<List<CaptionSegment>>(
                                IllegalArgumentException("Selected file is binary data, not a valid .srt subtitle file.")
                            )
                        }
                    }

                    val charset = when {
                        isUtf16Le -> Charsets.UTF_16LE
                        isUtf16Be -> Charsets.UTF_16BE
                        else -> Charsets.UTF_8
                    }
                    val content = String(bytes, charset)
                    if (content.isBlank() || !content.contains("-->")) {
                        return@withContext Result.failure<List<CaptionSegment>>(
                            IllegalArgumentException("No valid SRT timestamps (-->) found in selected file.")
                        )
                    }

                    val parsed = SrtCodec.parse(content)
                    if (parsed.isEmpty()) {
                        Result.failure(IllegalArgumentException("No valid SRT subtitles found in file."))
                    } else {
                        Result.success(parsed)
                    }
                } catch (t: Throwable) {
                    Result.failure(IllegalArgumentException(t.message ?: "Failed to import SRT file safely."))
                }
            }

            result.fold(
                onSuccess = { parsed ->
                    pushUndoSnapshot()
                    val current = _uiState.value
                    val autoFit = computeAutoFit(parsed, current.config, current.media)
                    val nextMaxScale = autoFit?.maxSafeScale ?: current.maxCaptionScale
                    val nextConfig = if (autoFit != null) {
                        current.config.copy(
                            transform = CaptionTransform(
                                offsetX = 0f,
                                offsetY = 0f,
                                scale = autoFit.maxSafeScale
                            )
                        )
                    } else current.config
                    val nextAutoCrop = autoFit?.let {
                        NormalizedCropRect(
                            left = it.cropLeftFraction,
                            top = it.cropTopFraction,
                            right = it.cropRightFraction,
                            bottom = it.cropBottomFraction
                        )
                    }
                    _uiState.update {
                        it.copy(
                            segments = parsed,
                            selectedSegmentId = parsed.first().id,
                            seekRequestMs = parsed.first().startMs,
                            config = nextConfig,
                            maxCaptionScale = nextMaxScale,
                            pendingAutoCropRect = nextAutoCrop,
                            canUndo = undoStack.isNotEmpty(),
                            canRedo = redoStack.isNotEmpty(),
                            message = "Imported ${parsed.size} SRT subtitle(s)."
                        )
                    }
                    persistCurrentCaptionData()
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(message = err.message ?: "Invalid file. Please select a .srt subtitle file.")
                    }
                }
            )
        }
    }

    fun writeSrtToUri(uri: Uri) {
        val state = _uiState.value
        val srt = SrtCodec.generate(state.segments, state.config.textOutputMode)
        if (srt.isBlank()) {
            _uiState.update { it.copy(message = "No visible captions to export as SRT.") }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val ok = runCatching {
                appContext.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(srt) }
                true
            }.getOrDefault(false)
            _uiState.update {
                it.copy(message = if (ok) "SRT file saved with HH:MM:SS,mmm timestamps." else "Failed to save SRT file.")
            }
        }
    }

    fun buildSrtContent(): String {
        val state = _uiState.value
        return SrtCodec.generate(state.segments, state.config.textOutputMode)
    }

    fun buildLivePreviewProjectRecord(): CropProjectRecord? {
        val s = _uiState.value
        val media = s.media ?: return null
        return CropProjectRecord(
            id = s.currentProjectId ?: "caption_preview",
            title = s.currentProjectTitle ?: media.displayName,
            mediaTypeName = CropMediaType.VIDEO.name,
            sourceUriString = media.uri.toString(),
            localCopyPath = s.currentLocalCopyPath,
            outputWidth = s.outputWidth,
            outputHeight = s.outputHeight,
            durationMs = media.durationMs,
            exportedFilePath = s.lastExportedFilePath
        )
    }

    // ---- Solid #00FF00 Green Screen MP4 Export ----

    fun startGreenScreenExport() {
        val state = _uiState.value
        val media = state.media ?: run {
            _uiState.update { it.copy(message = "Import a video first.") }
            return
        }
        if (state.segments.isEmpty()) {
            _uiState.update { it.copy(message = "Generate or import captions before exporting.") }
            return
        }

        val jobId = UUID.randomUUID().toString()
        val outW = state.outputWidth
        val outH = state.outputHeight
        val targetBps = (outW.toLong() * outH.toLong() * 5L).coerceIn(2_500_000L, 18_000_000L).toInt()
        val newJob = CropExportJob(
            jobId = jobId,
            notificationId = 5100 + state.exportJobs.size,
            projectId = state.currentProjectId ?: "caption",
            projectTitle = state.currentProjectTitle ?: media.displayName,
            mediaType = CropMediaType.VIDEO,
            formatLabel = "Green MP4",
            outputWidth = outW,
            outputHeight = outH,
            clickedAtMs = System.currentTimeMillis(),
            progress = 0f,
            statusText = "Starting solid #00FF00 caption export…",
            status = CropExportJobStatus.RUNNING
        )

        _uiState.update { it.copy(exportJobs = listOf(newJob) + it.exportJobs) }

        val coroutineJob = viewModelScope.launch {
            val result = try {
                CaptionGreenScreenExporter.exportGreenScreenCaptionVideo(
                    context = appContext,
                    media = media,
                    segments = state.segments,
                    config = state.config,
                    outputWidth = outW,
                    outputHeight = outH,
                    targetBitrateBps = targetBps,
                    includeOriginalAudio = true,
                    onProgress = { progress, text ->
                        _uiState.update { cur ->
                            cur.copy(
                                exportJobs = cur.exportJobs.map { j ->
                                    if (j.jobId == jobId) j.copy(progress = progress, statusText = text) else j
                                }
                            )
                        }
                    }
                )
            } catch (_: kotlinx.coroutines.CancellationException) {
                _uiState.update { cur ->
                    cur.copy(exportJobs = cur.exportJobs.filterNot { it.jobId == jobId })
                }
                return@launch
            }

            when (result) {
                is CropExportState.Success -> {
                    _uiState.update { cur ->
                        cur.copy(
                            lastExportedFilePath = result.outputPath,
                            exportJobs = cur.exportJobs.map { j ->
                                if (j.jobId == jobId) {
                                    j.copy(
                                        progress = 1f,
                                        status = CropExportJobStatus.COMPLETED,
                                        statusText = if (result.savedToGallery) "Saved to Gallery" else "Ready",
                                        completedAtMs = System.currentTimeMillis(),
                                        outputPath = result.outputPath,
                                        fileName = result.fileName,
                                        savedToGallery = result.savedToGallery,
                                        galleryUriString = result.galleryUriString
                                    )
                                } else j
                            },
                            message = "Solid #00FF00 caption video exported (${result.fileName})."
                        )
                    }
                    state.currentProjectId?.let { pid ->
                        projectsRepo.getProjectById(pid)?.let { existing ->
                            projectsRepo.upsertProject(
                                existing.copy(
                                    exportedFilePath = result.outputPath,
                                    exportedGalleryUriString = result.galleryUriString,
                                    exportedFormatLabel = "Green MP4",
                                    exportedWidth = outW,
                                    exportedHeight = outH,
                                    exportedAtMs = System.currentTimeMillis(),
                                    updatedAtMs = System.currentTimeMillis()
                                )
                            )
                        }
                    }
                }
                is CropExportState.Error -> {
                    _uiState.update { cur ->
                        cur.copy(
                            exportJobs = cur.exportJobs.map { j ->
                                if (j.jobId == jobId) {
                                    j.copy(
                                        status = CropExportJobStatus.FAILED,
                                        statusText = "Export failed",
                                        errorMessage = result.message
                                    )
                                } else j
                            },
                            message = result.message
                        )
                    }
                }
                else -> Unit
            }
        }
        exportJobCoroutines[jobId] = coroutineJob
    }

    fun cancelExportJob(jobId: String) {
        exportJobCoroutines.remove(jobId)?.cancel()
        _uiState.update { cur ->
            cur.copy(exportJobs = cur.exportJobs.filterNot { it.jobId == jobId })
        }
    }

    fun dismissExportJob(jobId: String) {
        _uiState.update { cur ->
            cur.copy(exportJobs = cur.exportJobs.filterNot { it.jobId == jobId })
        }
    }

    class Factory(private val appContext: Context) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return CaptionToolViewModel(appContext) as T
        }
    }
}
