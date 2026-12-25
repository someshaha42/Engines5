package com.example.framescope.ui.crop

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import android.webkit.MimeTypeMap
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.framescope.capability.CropCapabilitiesSnapshot
import com.example.framescope.capability.DeviceCapabilityEngine
import com.example.framescope.crop.CanvasAspectMode
import com.example.framescope.crop.CropAspectRatio
import com.example.framescope.crop.CropExportForegroundService
import com.example.framescope.crop.CropExportHistoryItem
import com.example.framescope.crop.CropExportJob
import com.example.framescope.crop.CropExportJobStatus
import com.example.framescope.crop.CropExportManager
import com.example.framescope.crop.CropExportsRepository
import com.example.framescope.crop.CropMediaInspector
import com.example.framescope.crop.CropMediaType
import com.example.framescope.crop.CropProjectRecord
import com.example.framescope.crop.CropProjectsRepository
import com.example.framescope.crop.CropShareExportReady
import com.example.framescope.crop.ImageCropProcessor
import com.example.framescope.crop.ImageExportFormatOption
import com.example.framescope.crop.ImportedMediaInfo
import com.example.framescope.crop.NormalizedCropRect
import com.example.framescope.crop.VideoBitrateMode
import com.example.framescope.crop.VideoExportFormatOption
import com.example.framescope.crop.CropWorkspaceExportRequest
import com.example.framescope.greenscreen.GreenScreenBlendMode
import com.example.framescope.greenscreen.GreenScreenConfig
import com.example.framescope.greenscreen.GreenScreenProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID

const val GREEN_SCREEN_PROJECTS_FILE = "green_screen_projects.json"

data class GreenScreenToolUiState(
    val isLoadingMedia: Boolean = false,
    val isRenderingPreview: Boolean = false,
    val media: ImportedMediaInfo? = null,
    val originalFrameBitmap: Bitmap? = null,
    val processedPreviewBitmap: Bitmap? = null,
    val showImportPanel: Boolean = true,
    val currentProjectId: String? = null,
    val currentProjectTitle: String? = null,
    val currentSourceUriString: String? = null,
    val currentLocalCopyPath: String? = null,
    val copyOriginalSourceEnabled: Boolean = false,
    val greenScreenConfig: GreenScreenConfig = GreenScreenConfig(),
    val isCompareOriginalMode: Boolean = false,
    val previewMixOpacity: Float = 1f,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val isVideoPlaying: Boolean = false,
    val videoVolume: Float = 1f,
    val currentVideoPositionMs: Long = 0L,
    val selectedImageFormat: ImageExportFormatOption? = null,
    val selectedVideoFormat: VideoExportFormatOption? = null,
    val cropCapabilities: CropCapabilitiesSnapshot = CropCapabilitiesSnapshot(),
    val recentProjects: List<CropProjectRecord> = emptyList(),
    val projectThumbnails: Map<String, Bitmap> = emptyMap(),
    val allExportJobs: List<CropExportJob> = emptyList(),
    val currentProjectExportHistory: List<CropExportHistoryItem> = emptyList(),
    val highlightedExportJobId: String? = null,
    val persistedExportedSignature: String? = null,
    val isSharingProjectExport: Boolean = false,
    val shareExportProgress: Float = 0f,
    val shareExportStatus: String = "",
    val sharingProjectTitle: String = "",
    val shareExportReady: CropShareExportReady? = null,
    val message: String? = null
) {
    val outputWidth: Int
        get() {
            val info = media ?: return 0
            return if (info.mediaType == CropMediaType.VIDEO) {
                (info.displayWidth and 1.inv()).coerceAtLeast(16)
            } else {
                info.displayWidth.coerceAtLeast(1)
            }
        }

    val outputHeight: Int
        get() {
            val info = media ?: return 0
            return if (info.mediaType == CropMediaType.VIDEO) {
                (info.displayHeight and 1.inv()).coerceAtLeast(16)
            } else {
                info.displayHeight.coerceAtLeast(1)
            }
        }

    val projectExportJobs: List<CropExportJob>
        get() {
            val pid = currentProjectId ?: return emptyList()
            val title = currentProjectTitle ?: ""
            val persistedMap = currentProjectExportHistory.associate { item ->
                item.jobId to CropExportJob(
                    jobId = item.jobId,
                    notificationId = 0,
                    projectId = pid,
                    projectTitle = title,
                    configSignature = item.configSignature,
                    mediaType = item.mediaType,
                    formatLabel = item.formatLabel,
                    outputWidth = item.outputWidth,
                    outputHeight = item.outputHeight,
                    clickedAtMs = item.clickedAtMs,
                    completedAtMs = item.completedAtMs,
                    progress = 1f,
                    statusText = "100% Complete",
                    status = CropExportJobStatus.COMPLETED,
                    outputPath = item.outputPath,
                    fileName = item.fileName,
                    savedToGallery = item.savedToGallery,
                    galleryUriString = item.galleryUriString,
                    selectedFormatLabel = item.selectedFormatLabel,
                    hasSavedEditSnapshot = item.hasSavedEditSnapshot,
                    greenScreenConfig = item.greenScreenConfig
                )
            }
            val liveMap = allExportJobs
                .filter { it.projectId == pid }
                .associateBy { it.jobId }
            return (persistedMap + liveMap).values.sortedBy { it.clickedAtMs }
        }

    val activeExportCountsByProject: Map<String, Int>
        get() = allExportJobs
            .filter { it.status == CropExportJobStatus.RUNNING && it.greenScreenConfig != null }
            .groupingBy { it.projectId }
            .eachCount()

    val currentExportSignature: String
        get() {
            val info = media ?: return ""
            val formatLabel = if (info.mediaType == CropMediaType.VIDEO) {
                "MP4"
            } else {
                val chosen = selectedImageFormat
                if (chosen != null && !chosen.supportInfo.isSupported && !chosen.supportInfo.alternativeName.isNullOrBlank()) {
                    chosen.supportInfo.alternativeName
                } else {
                    chosen?.label ?: "PNG"
                }
            }
            val pid = currentProjectId ?: info.uri.toString()
            return listOf(
                pid,
                "GREEN_SCREEN",
                info.mediaType.name,
                "${outputWidth}x${outputHeight}",
                formatLabel,
                selectedImageFormat?.id?.name ?: "",
                selectedVideoFormat?.container?.name ?: "",
                String.format(Locale.US, "%.2f", videoVolume),
                greenScreenConfig.clamped().signature()
            ).joinToString("|")
        }

    val matchingExistingExportJob: CropExportJob?
        get() {
            val sig = currentExportSignature
            if (sig.isBlank()) return null
            val matching = projectExportJobs.filter { it.configSignature == sig }
            return matching.firstOrNull { it.status == CropExportJobStatus.RUNNING }
                ?: matching.firstOrNull { it.status == CropExportJobStatus.COMPLETED }
        }

    val isMatchingPersistedExportCompleted: Boolean
        get() {
            val sig = currentExportSignature
            return sig.isNotBlank() &&
                matchingExistingExportJob == null &&
                persistedExportedSignature == sig
        }
}

class GreenScreenToolViewModel(
    private val appContext: Context
) : ViewModel() {

    private val projectsRepository = CropProjectsRepository(
        context = appContext,
        projectsFileName = GREEN_SCREEN_PROJECTS_FILE
    )
    private val _uiState = MutableStateFlow(GreenScreenToolUiState())
    val uiState: StateFlow<GreenScreenToolUiState> = _uiState.asStateFlow()

    private val undoStack = ArrayDeque<GreenScreenConfig>()
    private val redoStack = ArrayDeque<GreenScreenConfig>()
    private var sliderDragStartConfig: GreenScreenConfig? = null
    private var previewRenderJob: Job? = null
    private var videoPlaybackJob: Job? = null
    private var persistProjectJob: Job? = null

    init {
        val caps = DeviceCapabilityEngine.probeCropCapabilities(appContext)
        _uiState.update { it.copy(cropCapabilities = caps) }
        viewModelScope.launch {
            projectsRepository.copyOriginalSourceFlow.collect { enabled ->
                _uiState.update { it.copy(copyOriginalSourceEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            CropExportManager.jobs.collect { jobs ->
                _uiState.update { current ->
                    val keepHighlight = current.highlightedExportJobId?.let { hid ->
                        jobs.any {
                            it.jobId == hid &&
                                (it.status == CropExportJobStatus.RUNNING || it.status == CropExportJobStatus.COMPLETED)
                        } || current.currentProjectExportHistory.any { it.jobId == hid }
                    } == true
                    current.copy(
                        allExportJobs = jobs,
                        highlightedExportJobId = if (keepHighlight) current.highlightedExportJobId else null
                    )
                }
            }
        }
        viewModelScope.launch {
            CropExportManager.shareState.collect { shareState ->
                _uiState.update { current ->
                    current.copy(
                        isSharingProjectExport = shareState.isExporting,
                        sharingProjectTitle = shareState.projectTitle,
                        shareExportProgress = shareState.progress,
                        shareExportStatus = shareState.statusText,
                        shareExportReady = shareState.readyEvent,
                        message = shareState.errorMessage ?: current.message
                    )
                }
                if (shareState.errorMessage != null) {
                    CropExportManager.consumeShareError()
                }
            }
        }
        viewModelScope.launch {
            CropExportManager.lastUpdatedProjectId.collect { update ->
                if (update != null) {
                    val (_, projectId) = update
                    val latest = projectsRepository.getProjectById(projectId)
                    if (latest != null) {
                        _uiState.update { s ->
                            val isCurrent = s.currentProjectId == projectId
                            val nextPersistedSig = if (isCurrent) {
                                val hasFile = !latest.exportedFilePath.isNullOrBlank() && File(latest.exportedFilePath).exists()
                                if (hasFile) latest.lastExportedConfigSignature else null
                            } else {
                                s.persistedExportedSignature
                            }
                            s.copy(
                                projectThumbnails = s.projectThumbnails - projectId,
                                persistedExportedSignature = nextPersistedSig,
                                currentProjectExportHistory = if (isCurrent) latest.exportHistory else s.currentProjectExportHistory
                            )
                        }
                        refreshRecentProjects()
                    }
                }
            }
        }
        refreshRecentProjects()
    }

    private fun pushUndo(previous: GreenScreenConfig, current: GreenScreenConfig) {
        if (previous == current) return
        if (undoStack.size >= MAX_HISTORY_ENTRIES) undoStack.removeFirst()
        undoStack.addLast(previous)
        redoStack.clear()
    }

    private fun GreenScreenToolUiState.withHistoryFlags(): GreenScreenToolUiState = copy(
        canUndo = undoStack.isNotEmpty(),
        canRedo = redoStack.isNotEmpty()
    )

    fun setCopyOriginalSource(enabled: Boolean) {
        viewModelScope.launch { projectsRepository.setCopyOriginalSource(enabled) }
    }

    fun selectBlendMode(mode: GreenScreenBlendMode) {
        val prev = _uiState.value.greenScreenConfig
        if (prev.mode == mode) return
        val next = prev.copy(mode = mode).clamped()
        pushUndo(prev, next)
        _uiState.update {
            it.copy(
                greenScreenConfig = next,
                isCompareOriginalMode = false
            ).withHistoryFlags()
        }
        schedulePreviewRender(debounceMs = 0L)
        persistCurrentProjectAsync()
    }

    fun beginRefinementGesture() {
        if (sliderDragStartConfig == null) {
            sliderDragStartConfig = _uiState.value.greenScreenConfig
        }
    }

    fun commitRefinementGesture() {
        val start = sliderDragStartConfig ?: return
        sliderDragStartConfig = null
        val cur = _uiState.value.greenScreenConfig
        if (start != cur) {
            pushUndo(start, cur)
            _uiState.update { it.withHistoryFlags() }
            persistCurrentProjectAsync()
        }
    }

    fun updateThreshold(value: Float) {
        updateConfigImmediate { it.copy(threshold = value) }
    }

    fun updateMaskStrength(value: Float) {
        updateConfigImmediate { it.copy(maskStrength = value) }
    }

    fun updateEdgeRefinement(value: Float) {
        updateConfigImmediate { it.copy(edgeRefinement = value) }
    }

    fun updateEdgeSmoothness(value: Float) {
        updateConfigImmediate { it.copy(edgeSmoothness = value) }
    }

    fun updateFeather(value: Float) {
        updateConfigImmediate { it.copy(feather = value) }
    }

    fun updateSpillSuppression(value: Float) {
        updateConfigImmediate { it.copy(spillSuppression = value) }
    }

    fun resetRefinements() {
        val prev = _uiState.value.greenScreenConfig
        val next = GreenScreenConfig(
            mode = prev.mode,
            refR = prev.refR,
            refG = prev.refG,
            refB = prev.refB
        )
        if (prev == next) return
        pushUndo(prev, next)
        _uiState.update {
            it.copy(greenScreenConfig = next).withHistoryFlags()
        }
        schedulePreviewRender(debounceMs = 0L)
        persistCurrentProjectAsync()
    }

    private fun updateConfigImmediate(transform: (GreenScreenConfig) -> GreenScreenConfig) {
        _uiState.update { state ->
            state.copy(
                greenScreenConfig = transform(state.greenScreenConfig).clamped(),
                isCompareOriginalMode = false
            )
        }
        schedulePreviewRender(debounceMs = 28L)
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        sliderDragStartConfig = null
        val prev = undoStack.removeLast()
        val cur = _uiState.value.greenScreenConfig
        redoStack.addLast(cur)
        _uiState.update { it.copy(greenScreenConfig = prev).withHistoryFlags() }
        schedulePreviewRender(debounceMs = 0L)
        persistCurrentProjectAsync()
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        sliderDragStartConfig = null
        val next = redoStack.removeLast()
        val cur = _uiState.value.greenScreenConfig
        undoStack.addLast(cur)
        _uiState.update { it.copy(greenScreenConfig = next).withHistoryFlags() }
        schedulePreviewRender(debounceMs = 0L)
        persistCurrentProjectAsync()
    }

    fun toggleCompareOriginalMode() {
        _uiState.update { it.copy(isCompareOriginalMode = !it.isCompareOriginalMode) }
    }

    fun exitCompareOriginalMode() {
        if (_uiState.value.isCompareOriginalMode) {
            _uiState.update { it.copy(isCompareOriginalMode = false) }
        }
    }

    fun setPreviewMixOpacity(opacity: Float) {
        _uiState.update { it.copy(previewMixOpacity = opacity.coerceIn(0f, 1f)) }
    }

    fun setVideoVolume(volume: Float) {
        _uiState.update { it.copy(videoVolume = volume.coerceIn(0f, 1f)) }
    }

    fun selectImageFormat(option: ImageExportFormatOption) {
        _uiState.update { it.copy(selectedImageFormat = option) }
        persistCurrentProjectAsync()
    }

    fun toggleVideoPlayPause() {
        val state = _uiState.value
        val media = state.media ?: return
        if (media.mediaType != CropMediaType.VIDEO) return
        if (state.isVideoPlaying) {
            stopVideoPlayback()
        } else {
            startVideoPlayback(media)
        }
    }

    private fun startVideoPlayback(media: ImportedMediaInfo) {
        videoPlaybackJob?.cancel()
        _uiState.update { it.copy(isVideoPlaying = true) }
        videoPlaybackJob = viewModelScope.launch(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                val pfd = runCatching { appContext.contentResolver.openFileDescriptor(media.uri, "r") }.getOrNull()
                if (pfd != null) {
                    pfd.use { retriever.setDataSource(it.fileDescriptor) }
                } else {
                    retriever.setDataSource(appContext, media.uri)
                }
                val durationMs = media.durationMs.coerceAtLeast(100L)
                var posMs = _uiState.value.currentVideoPositionMs.coerceIn(0L, durationMs)
                if (posMs >= durationMs - 80L) posMs = 0L
                var lastTick = SystemClock.uptimeMillis()

                while (isActive && _uiState.value.isVideoPlaying) {
                    val loopStart = SystemClock.uptimeMillis()
                    val dt = (loopStart - lastTick).coerceIn(16L, 250L)
                    lastTick = loopStart
                    posMs += dt
                    if (posMs >= durationMs) {
                        posMs = 0L
                    }

                    val frame = runCatching {
                        retriever.getScaledFrameAtTime(
                            posMs * 1_000L,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                            480,
                            480
                        ) ?: retriever.getFrameAtTime(posMs * 1_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    }.getOrNull()

                    if (frame != null) {
                        val cfg = _uiState.value.greenScreenConfig
                        val processed = GreenScreenProcessor.applyGreenScreenToBitmap(frame, cfg)
                        val oldOrig = _uiState.value.originalFrameBitmap
                        val oldProc = _uiState.value.processedPreviewBitmap
                        _uiState.update {
                            it.copy(
                                originalFrameBitmap = frame,
                                processedPreviewBitmap = processed,
                                currentVideoPositionMs = posMs
                            )
                        }
                        if (oldOrig != null && oldOrig !== frame) runCatching { oldOrig.recycle() }
                        if (oldProc != null && oldProc !== processed) runCatching { oldProc.recycle() }
                    } else {
                        _uiState.update { it.copy(currentVideoPositionMs = posMs) }
                    }

                    val elapsed = SystemClock.uptimeMillis() - loopStart
                    val sleepMs = (66L - elapsed).coerceAtLeast(16L)
                    delay(sleepMs)
                }
            } catch (_: Throwable) {
                // Keep last rendered preview cleanly on error
            } finally {
                runCatching { retriever.release() }
                _uiState.update { it.copy(isVideoPlaying = false) }
            }
        }
    }

    private fun stopVideoPlayback() {
        videoPlaybackJob?.cancel()
        videoPlaybackJob = null
        _uiState.update { it.copy(isVideoPlaying = false) }
        schedulePreviewRender(debounceMs = 0L)
    }

    fun refreshRecentProjects() {
        viewModelScope.launch {
            val items = projectsRepository.loadValidProjects()
            _uiState.update { it.copy(recentProjects = items) }
            items.forEach { item ->
                if (!_uiState.value.projectThumbnails.containsKey(item.id)) {
                    val thumb = projectsRepository.loadThumbnail(item)
                    if (thumb != null) {
                        _uiState.update { state ->
                            state.copy(projectThumbnails = state.projectThumbnails + (item.id to thumb))
                        }
                    }
                }
            }
        }
    }

    fun deleteProject(projectId: String) {
        viewModelScope.launch {
            if (projectsRepository.deleteProject(projectId)) {
                _uiState.update { state ->
                    val deletedActive = state.currentProjectId == projectId
                    state.copy(
                        recentProjects = state.recentProjects.filterNot { it.id == projectId },
                        projectThumbnails = state.projectThumbnails - projectId,
                        currentProjectId = if (deletedActive) null else state.currentProjectId,
                        currentLocalCopyPath = if (deletedActive) null else state.currentLocalCopyPath
                    )
                }
            }
        }
    }

    fun openImportPanel() {
        stopVideoPlayback()
        saveProjectNowAsync()
        _uiState.update {
            it.copy(
                showImportPanel = true,
                isCompareOriginalMode = false
            )
        }
        refreshRecentProjects()
    }

    fun closeImportPanelIfLoaded() {
        if (_uiState.value.media != null) {
            _uiState.update { it.copy(showImportPanel = false) }
        }
    }

    fun saveProjectOnExit() {
        stopVideoPlayback()
        saveProjectNowAsync()
    }

    fun importMedia(uri: Uri) {
        stopVideoPlayback()
        undoStack.clear()
        redoStack.clear()
        sliderDragStartConfig = null

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoadingMedia = true,
                    isCompareOriginalMode = false,
                    message = null
                )
            }

            val initialResult = CropMediaInspector.inspect(appContext, uri)
            initialResult.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isLoadingMedia = false,
                        message = err.message ?: "Unable to import selected file."
                    )
                }
            }.onSuccess { inspectedInfo ->
                val projectId = UUID.randomUUID().toString()
                val shouldCopy = _uiState.value.copyOriginalSourceEnabled

                val localCopyPath = if (shouldCopy) {
                    projectsRepository.copySourceToInternalStorage(
                        projectId = projectId,
                        sourceUri = uri,
                        extension = inspectedInfo.extension
                    )
                } else {
                    null
                }

                val activeUri = if (localCopyPath != null) Uri.fromFile(File(localCopyPath)) else uri
                val info = if (activeUri != uri) {
                    CropMediaInspector.inspect(appContext, activeUri).getOrDefault(inspectedInfo)
                        .copy(uri = activeUri)
                } else {
                    inspectedInfo
                }

                val sourceBitmap = if (info.mediaType == CropMediaType.IMAGE) {
                    ImageCropProcessor.loadPreviewBitmap(appContext, info, maxDimension = 1080)
                } else {
                    GreenScreenProcessor.extractVideoPreviewFrame(appContext, info.uri, 0L, maxDimension = 720)
                }

                if (sourceBitmap == null) {
                    if (localCopyPath != null) runCatching { File(localCopyPath).delete() }
                    _uiState.update {
                        it.copy(
                            isLoadingMedia = false,
                            message = "Unable to decode selected media."
                        )
                    }
                    return@onSuccess
                }

                val (refR, refG, refB) = withContext(Dispatchers.Default) {
                    if (info.mediaType == CropMediaType.VIDEO) {
                        GreenScreenProcessor.estimateVideoBackgroundColor(appContext, info.uri, info.durationMs)
                    } else {
                        GreenScreenProcessor.estimateBackgroundColor(sourceBitmap)
                    }
                }
                val initialConfig = GreenScreenConfig(
                    mode = GreenScreenBlendMode.DARKEN,
                    refR = refR,
                    refG = refG,
                    refB = refB
                )
                val processedBitmap = withContext(Dispatchers.Default) {
                    GreenScreenProcessor.applyGreenScreenToBitmap(sourceBitmap, initialConfig)
                }

                recyclePreviewBitmaps(_uiState.value, keepOrig = sourceBitmap, keepProc = processedBitmap)

                val firstVideoFormat = info.videoExportOptions.firstOrNull {
                    it.isOriginal && it.supportInfo.isSupported
                } ?: info.videoExportOptions.firstOrNull {
                    it.supportInfo.isSupported
                } ?: info.videoExportOptions.firstOrNull()

                val projectTitle = CropExportsRepository(appContext).formatClockDateTitle(System.currentTimeMillis())

                _uiState.update { prev ->
                    prev.copy(
                        isLoadingMedia = false,
                        isRenderingPreview = false,
                        media = info,
                        originalFrameBitmap = sourceBitmap,
                        processedPreviewBitmap = processedBitmap,
                        showImportPanel = false,
                        currentProjectId = projectId,
                        currentProjectTitle = projectTitle,
                        currentSourceUriString = uri.toString(),
                        currentLocalCopyPath = localCopyPath,
                        greenScreenConfig = initialConfig,
                        isCompareOriginalMode = false,
                        previewMixOpacity = 1f,
                        isVideoPlaying = false,
                        videoVolume = 1f,
                        currentVideoPositionMs = 0L,
                        selectedImageFormat = info.imageExportOptions.firstOrNull(),
                        selectedVideoFormat = firstVideoFormat,
                        currentProjectExportHistory = emptyList(),
                        persistedExportedSignature = null,
                        highlightedExportJobId = null
                    ).withHistoryFlags()
                }

                val record = buildProjectRecordFromState(_uiState.value)
                if (record != null) {
                    projectsRepository.upsertProject(record)
                    refreshRecentProjects()
                }
            }
        }
    }

    fun openProject(project: CropProjectRecord) {
        stopVideoPlayback()
        undoStack.clear()
        redoStack.clear()
        sliderDragStartConfig = null

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoadingMedia = true,
                    isCompareOriginalMode = false,
                    highlightedExportJobId = null,
                    message = null
                )
            }

            val latestProject = projectsRepository.getProjectById(project.id) ?: project
            if (!projectsRepository.isProjectSourceAccessible(latestProject)) {
                projectsRepository.deleteProject(latestProject.id)
                refreshRecentProjects()
                _uiState.update {
                    it.copy(
                        isLoadingMedia = false,
                        message = "Original source media is no longer available in Gallery; project removed."
                    )
                }
                return@launch
            }

            val localFile = latestProject.localCopyPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
            val uriToLoad = if (localFile != null) Uri.fromFile(localFile) else Uri.parse(latestProject.sourceUriString)
            val result = CropMediaInspector.inspect(appContext, uriToLoad)

            result.onFailure {
                projectsRepository.deleteProject(latestProject.id)
                refreshRecentProjects()
                _uiState.update {
                    it.copy(
                        isLoadingMedia = false,
                        message = "Unable to open project media; project removed."
                    )
                }
            }.onSuccess { inspected ->
                val info = inspected.copy(uri = uriToLoad)
                val sourceBitmap = if (info.mediaType == CropMediaType.IMAGE) {
                    ImageCropProcessor.loadPreviewBitmap(appContext, info, maxDimension = 1080)
                } else {
                    GreenScreenProcessor.extractVideoPreviewFrame(appContext, info.uri, 0L, maxDimension = 720)
                }
                if (sourceBitmap == null) {
                    _uiState.update {
                        it.copy(
                            isLoadingMedia = false,
                            message = "Unable to decode project media."
                        )
                    }
                    return@onSuccess
                }

                val restoredConfig = latestProject.greenScreenConfig?.clamped() ?: run {
                    val (r, g, b) = GreenScreenProcessor.estimateBackgroundColor(sourceBitmap)
                    GreenScreenConfig(refR = r, refG = g, refB = b)
                }
                val processedBitmap = withContext(Dispatchers.Default) {
                    GreenScreenProcessor.applyGreenScreenToBitmap(sourceBitmap, restoredConfig)
                }

                recyclePreviewBitmaps(_uiState.value, keepOrig = sourceBitmap, keepProc = processedBitmap)

                val savedImageFormat = info.imageExportOptions.firstOrNull {
                    it.label == latestProject.selectedFormatLabel
                } ?: info.imageExportOptions.firstOrNull()
                val savedVideoFormat = info.videoExportOptions.firstOrNull()

                val persistedSigIfValid = if (!latestProject.exportedFilePath.isNullOrBlank() &&
                    File(latestProject.exportedFilePath).exists()
                ) {
                    latestProject.lastExportedConfigSignature
                } else {
                    null
                }

                _uiState.update { prev ->
                    prev.copy(
                        isLoadingMedia = false,
                        isRenderingPreview = false,
                        media = info,
                        originalFrameBitmap = sourceBitmap,
                        processedPreviewBitmap = processedBitmap,
                        showImportPanel = false,
                        currentProjectId = latestProject.id,
                        currentProjectTitle = latestProject.title,
                        currentSourceUriString = latestProject.sourceUriString,
                        currentLocalCopyPath = latestProject.localCopyPath,
                        greenScreenConfig = restoredConfig,
                        isCompareOriginalMode = false,
                        previewMixOpacity = 1f,
                        isVideoPlaying = false,
                        videoVolume = 1f,
                        currentVideoPositionMs = 0L,
                        selectedImageFormat = savedImageFormat,
                        selectedVideoFormat = savedVideoFormat,
                        currentProjectExportHistory = latestProject.exportHistory,
                        persistedExportedSignature = persistedSigIfValid
                    ).withHistoryFlags()
                }
            }
        }
    }

    private fun schedulePreviewRender(debounceMs: Long) {
        previewRenderJob?.cancel()
        previewRenderJob = viewModelScope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            val source = _uiState.value.originalFrameBitmap ?: return@launch
            val config = _uiState.value.greenScreenConfig
            _uiState.update { it.copy(isRenderingPreview = true) }
            val rendered = withContext(Dispatchers.Default) {
                GreenScreenProcessor.applyGreenScreenToBitmap(source, config)
            }
            val oldProc = _uiState.value.processedPreviewBitmap
            _uiState.update {
                it.copy(
                    processedPreviewBitmap = rendered,
                    isRenderingPreview = false
                )
            }
            if (oldProc != null && oldProc !== rendered && oldProc !== source) {
                runCatching { oldProc.recycle() }
            }
        }
    }

    fun startExport() {
        stopVideoPlayback()
        val state = _uiState.value
        val media = state.media ?: return

        val formatLabel = if (media.mediaType == CropMediaType.VIDEO) {
            "MP4"
        } else {
            val chosen = state.selectedImageFormat
            if (chosen != null && !chosen.supportInfo.isSupported && !chosen.supportInfo.alternativeName.isNullOrBlank()) {
                chosen.supportInfo.alternativeName
            } else {
                chosen?.label ?: "PNG"
            }
        }

        val record = buildProjectRecordFromState(state)
        val projectId = record?.id ?: state.currentProjectId ?: media.uri.toString()
        val projectTitle = record?.title
            ?: state.currentProjectTitle
            ?: CropExportsRepository(appContext).formatClockDateTitle(System.currentTimeMillis())
        val configSignature = state.currentExportSignature

        val existingJob = CropExportManager.findActiveOrCompletedJobBySignature(
            projectId = projectId,
            configSignature = configSignature
        ) ?: state.matchingExistingExportJob
        if (existingJob != null) {
            when (existingJob.status) {
                CropExportJobStatus.RUNNING -> {
                    val pct = (existingJob.progress * 100f).toInt().coerceIn(0, 100)
                    _uiState.update {
                        it.copy(
                            highlightedExportJobId = existingJob.jobId,
                            message = "Export is still processing ($pct%). Adjust mode or refinement to start a new export."
                        )
                    }
                    return
                }
                CropExportJobStatus.COMPLETED -> {
                    _uiState.update {
                        it.copy(
                            highlightedExportJobId = existingJob.jobId,
                            message = "Already completed (100%). Adjust mode or refinement to start a new export."
                        )
                    }
                    return
                }
                CropExportJobStatus.FAILED -> Unit
            }
        }

        if (state.isMatchingPersistedExportCompleted) {
            _uiState.update {
                it.copy(message = "Already completed (100%). Adjust mode or refinement to start a new export.")
            }
            return
        }

        _uiState.update {
            it.copy(highlightedExportJobId = null, message = null)
        }

        if (record != null) {
            viewModelScope.launch { projectsRepository.upsertProject(record) }
        }

        val request = CropWorkspaceExportRequest(
            media = media,
            cropRect = NormalizedCropRect(0f, 0f, 1f, 1f),
            imageFormat = state.selectedImageFormat,
            videoFormat = state.selectedVideoFormat,
            formatLabel = formatLabel,
            outputWidth = state.outputWidth,
            outputHeight = state.outputHeight,
            trimStartMs = 0L,
            trimEndMs = if (media.mediaType == CropMediaType.VIDEO) media.durationMs else 0L,
            projectRecord = record,
            mainVolume = state.videoVolume,
            greenScreenConfig = state.greenScreenConfig.clamped(),
            projectsFileName = GREEN_SCREEN_PROJECTS_FILE
        )
        val job = CropExportManager.enqueueWorkspaceExport(
            projectId = projectId,
            projectTitle = projectTitle,
            configSignature = configSignature,
            request = request
        )

        val serviceIntent = Intent(appContext, CropExportForegroundService::class.java).apply {
            action = CropExportForegroundService.ACTION_START_EXPORT
            putExtra(CropExportForegroundService.EXTRA_JOB_ID, job.jobId)
        }
        runCatching {
            ContextCompat.startForegroundService(appContext, serviceIntent)
        }.onFailure { err ->
            CropExportManager.failJob(
                jobId = job.jobId,
                message = err.message ?: "Unable to start background export service."
            )
        }
    }

    fun cancelExportJob(jobId: String) {
        val cancelIntent = Intent(appContext, CropExportForegroundService::class.java).apply {
            action = CropExportForegroundService.ACTION_CANCEL_EXPORT
            putExtra(CropExportForegroundService.EXTRA_JOB_ID, jobId)
        }
        runCatching { appContext.startService(cancelIntent) }
        CropExportManager.removeJob(jobId)
    }

    fun dismissExportJob(jobId: String) {
        CropExportManager.removeJob(jobId)
    }

    fun restoreExportHistoryItemForEdit(job: CropExportJob) {
        val restored = job.greenScreenConfig?.clamped() ?: return
        val prev = _uiState.value.greenScreenConfig
        pushUndo(prev, restored)
        _uiState.update {
            it.copy(
                greenScreenConfig = restored,
                isCompareOriginalMode = false,
                highlightedExportJobId = job.jobId,
                message = "Loaded settings (${restored.mode.label}) from export."
            ).withHistoryFlags()
        }
        schedulePreviewRender(debounceMs = 0L)
        persistCurrentProjectAsync()
    }

    fun isExportJobAvailable(job: CropExportJob): Boolean {
        val hasLocalExport = !job.outputPath.isNullOrBlank() && File(job.outputPath).let { it.exists() && it.length() > 0L }
        val hasGalleryExport = !job.galleryUriString.isNullOrBlank() && runCatching {
            val uri = Uri.parse(job.galleryUriString)
            appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        }.getOrDefault(false)
        if (!hasLocalExport && !hasGalleryExport) {
            _uiState.update { it.copy(message = "Exported file is no longer available.") }
            return false
        }
        return true
    }

    fun buildViewerRecordPure(job: CropExportJob): CropProjectRecord? {
        val state = _uiState.value
        val base = state.recentProjects.firstOrNull { it.id == job.projectId }
            ?: buildProjectRecordFromState(state)
            ?: return null
        val completedTs = job.completedAtMs ?: job.clickedAtMs
        return base.copy(
            mediaTypeName = job.mediaType.name,
            exportedFilePath = job.outputPath,
            exportedGalleryUriString = job.galleryUriString,
            exportedFormatLabel = job.formatLabel,
            exportedWidth = job.outputWidth,
            exportedHeight = job.outputHeight,
            exportedDurationMs = state.media?.durationMs ?: 0L,
            exportedAtMs = completedTs,
            updatedAtMs = completedTs
        )
    }

    fun buildLivePreviewProjectRecord(): CropProjectRecord? {
        val state = _uiState.value
        val base = buildProjectRecordFromState(state) ?: return null
        return base.copy(
            exportedFilePath = null,
            exportedGalleryUriString = null,
            exportedFormatLabel = null,
            exportedWidth = 0,
            exportedHeight = 0,
            exportedDurationMs = 0L,
            cropLeft = 0f,
            cropTop = 0f,
            cropRight = 1f,
            cropBottom = 1f
        )
    }

    fun shareProjectFromViewer(
        project: CropProjectRecord,
        onShareReady: (Uri, String, CropProjectRecord) -> Unit
    ) {
        if (_uiState.value.isSharingProjectExport) return
        val authority = "${appContext.packageName}.fileprovider"
        val defaultMime = if (project.mediaType == CropMediaType.VIDEO) "video/mp4" else "image/*"

        val expPath = project.exportedFilePath
        if (!expPath.isNullOrBlank()) {
            val file = File(expPath)
            if (file.exists() && file.length() > 0L) {
                val uri = runCatching { FileProvider.getUriForFile(appContext, authority, file) }.getOrNull()
                if (uri != null) {
                    val mime = MimeTypeMap.getSingleton()
                        .getMimeTypeFromExtension(file.extension.lowercase(Locale.US))
                        ?: defaultMime
                    onShareReady(uri, mime, project)
                    return
                }
            }
        }

        val galleryStr = project.exportedGalleryUriString
        if (!galleryStr.isNullOrBlank()) {
            val uri = runCatching { Uri.parse(galleryStr) }.getOrNull()
            if (uri != null) {
                val readable = runCatching {
                    appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
                }.getOrDefault(false)
                if (readable) {
                    val mime = appContext.contentResolver.getType(uri) ?: defaultMime
                    onShareReady(uri, mime, project)
                    return
                }
            }
        }

        val runningJob = CropExportManager.findRunningJobForProject(project.id)
        if (runningJob != null) {
            CropExportManager.attachShareToExistingJob(runningJob)
            return
        }

        val job = CropExportManager.enqueueShareExport(
            project = project,
            projectsFileName = GREEN_SCREEN_PROJECTS_FILE
        )
        val serviceIntent = Intent(appContext, CropExportForegroundService::class.java).apply {
            action = CropExportForegroundService.ACTION_START_SHARE_EXPORT
            putExtra(CropExportForegroundService.EXTRA_JOB_ID, job.jobId)
        }
        runCatching {
            ContextCompat.startForegroundService(appContext, serviceIntent)
        }.onFailure { err ->
            CropExportManager.removeJob(job.jobId)
            CropExportManager.resetShareExportState()
            _uiState.update { it.copy(message = err.message ?: "Unable to start export service.") }
        }
    }

    fun cancelShareProjectExport() {
        val activeJobId = CropExportManager.shareState.value.activeJobId
        if (!activeJobId.isNullOrBlank()) cancelExportJob(activeJobId)
        CropExportManager.resetShareExportState()
    }

    fun consumeShareReadyEvent() {
        CropExportManager.consumeShareReadyEvent()
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    private fun saveProjectNowAsync() {
        val record = buildProjectRecordFromState(_uiState.value) ?: return
        viewModelScope.launch { projectsRepository.upsertProject(record) }
    }

    private fun persistCurrentProjectAsync() {
        val record = buildProjectRecordFromState(_uiState.value) ?: return
        persistProjectJob?.cancel()
        persistProjectJob = viewModelScope.launch {
            delay(180L)
            projectsRepository.upsertProject(record)
            _uiState.update { s ->
                val updated = s.recentProjects.toMutableList()
                val idx = updated.indexOfFirst { it.id == record.id }
                if (idx >= 0) updated[idx] = record else updated.add(0, record)
                s.copy(recentProjects = updated.sortedByDescending { it.updatedAtMs })
            }
        }
    }

    private fun buildProjectRecordFromState(state: GreenScreenToolUiState): CropProjectRecord? {
        val media = state.media ?: return null
        val projectId = state.currentProjectId ?: return null
        val sourceUriStr = state.currentSourceUriString ?: media.uri.toString()
        val existing = state.recentProjects.firstOrNull { it.id == projectId }
        val formatLabel = if (media.mediaType == CropMediaType.VIDEO) {
            state.selectedVideoFormat?.label
        } else {
            state.selectedImageFormat?.label
        }
        val resolvedTitle = existing?.title
            ?: state.currentProjectTitle
            ?: CropExportsRepository(appContext).formatClockDateTitle(System.currentTimeMillis())

        return CropProjectRecord(
            id = projectId,
            title = resolvedTitle,
            mediaTypeName = media.mediaType.name,
            sourceUriString = sourceUriStr,
            localCopyPath = state.currentLocalCopyPath,
            cropLeft = 0f,
            cropTop = 0f,
            cropRight = 1f,
            cropBottom = 1f,
            aspectRatioName = CropAspectRatio.FREE.name,
            canvasAspectModeName = CanvasAspectMode.ORIGINAL.name,
            trimStartMs = 0L,
            trimEndMs = if (media.mediaType == CropMediaType.VIDEO) media.durationMs else 0L,
            bitrateModeName = VideoBitrateMode.ORIGINAL_PRESERVATION.name,
            selectedFormatLabel = formatLabel,
            outputWidth = state.outputWidth,
            outputHeight = state.outputHeight,
            durationMs = media.durationMs,
            exportedFilePath = existing?.exportedFilePath,
            exportedGalleryUriString = existing?.exportedGalleryUriString,
            exportedFormatLabel = existing?.exportedFormatLabel,
            exportedWidth = existing?.exportedWidth ?: 0,
            exportedHeight = existing?.exportedHeight ?: 0,
            exportedDurationMs = existing?.exportedDurationMs ?: 0L,
            updatedAtMs = System.currentTimeMillis(),
            exportedAtMs = existing?.exportedAtMs,
            lastExportedConfigSignature = existing?.lastExportedConfigSignature,
            exportHistory = ((existing?.exportHistory ?: emptyList()) + state.currentProjectExportHistory)
                .distinctBy { it.jobId }
                .sortedBy { it.clickedAtMs },
            greenScreenConfig = state.greenScreenConfig.clamped()
        )
    }

    private fun recyclePreviewBitmaps(
        state: GreenScreenToolUiState,
        keepOrig: Bitmap? = null,
        keepProc: Bitmap? = null
    ) {
        val oldOrig = state.originalFrameBitmap
        if (oldOrig != null && oldOrig !== keepOrig && oldOrig !== keepProc) {
            runCatching { oldOrig.recycle() }
        }
        val oldProc = state.processedPreviewBitmap
        if (oldProc != null && oldProc !== keepOrig && oldProc !== keepProc && oldProc !== oldOrig) {
            runCatching { oldProc.recycle() }
        }
    }

    override fun onCleared() {
        stopVideoPlayback()
        previewRenderJob?.cancel()
        recyclePreviewBitmaps(_uiState.value)
        _uiState.value.projectThumbnails.values.forEach { bmp ->
            runCatching { bmp.recycle() }
        }
        super.onCleared()
    }

    class Factory(private val appContext: Context) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return GreenScreenToolViewModel(appContext.applicationContext) as T
        }
    }

    private companion object {
        const val MAX_HISTORY_ENTRIES = 60
    }
}
