package com.example.framescope.ui.crop

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.compose.ui.geometry.Offset
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.framescope.capability.CropCapabilitiesSnapshot
import com.example.framescope.capability.DeviceCapabilityEngine
import com.example.framescope.capability.OptionSupportInfo
import com.example.framescope.crop.CanvasAspectMode
import com.example.framescope.crop.CodecPipelineSupport
import com.example.framescope.crop.CropAspectRatio
import com.example.framescope.crop.CropEditSnapshot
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
import com.example.framescope.crop.CropTimelineThumbnails
import com.example.framescope.crop.CropWorkspaceExportRequest
import com.example.framescope.crop.ImageCropProcessor
import com.example.framescope.crop.ImageExportFormatOption
import com.example.framescope.crop.ImportedMediaInfo
import com.example.framescope.crop.NormalizedCropRect
import com.example.framescope.crop.PipExportSpec
import com.example.framescope.crop.PipOverlayTrack
import com.example.framescope.crop.TimelineSegment
import com.example.framescope.crop.VideoBitrateMode
import com.example.framescope.crop.VideoExportFormatOption
import com.example.framescope.crop.clampObjectPan
import com.example.framescope.crop.computeEffectiveSourceCropRect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

const val MAIN_TRACK_ID = "main_track"

data class CropToolUiState(
    val isLoadingMedia: Boolean = false,
    val media: ImportedMediaInfo? = null,
    val previewBitmap: Bitmap? = null,
    val showImportPanel: Boolean = true,
    val currentProjectId: String? = null,
    val currentProjectTitle: String? = null,
    val currentSourceUriString: String? = null,
    val currentLocalCopyPath: String? = null,
    val copyOriginalSourceEnabled: Boolean = false,
    val cropRect: NormalizedCropRect = NormalizedCropRect(),
    val zoom: Float = 1f,
    val panOffset: Offset = Offset.Zero,
    val isZoomEnabled: Boolean = false,
    val isPreviewMode: Boolean = false,
    val canvasAspectMode: CanvasAspectMode = CanvasAspectMode.ORIGINAL,
    val showCanvasOptions: Boolean = false,
    val customCanvasWidth: String = "4",
    val customCanvasHeight: String = "3",
    val aspectRatio: CropAspectRatio = CropAspectRatio.FREE,
    val customAspectWidth: String = "4",
    val customAspectHeight: String = "3",
    val customAspectError: String? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val canReset: Boolean = false,
    val isVideoPlaying: Boolean = false,
    val videoVolume: Float = 1f,
    val outsideOverlayOpacity: Float = 0.35f,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 0L,
    val currentVideoPositionMs: Long = 0L,
    val seekRequestMs: Long? = null,
    val mainSegments: List<TimelineSegment> = emptyList(),
    val mainThumbnails: List<Bitmap> = emptyList(),
    val pipTracks: List<PipOverlayTrack> = emptyList(),
    val selectedTrackId: String = MAIN_TRACK_ID,
    val selectedSegmentId: String? = null,
    val isTimelineScrubbing: Boolean = false,
    val timelineZoomDpPerSec: Float = 38f,
    val bitrateMode: VideoBitrateMode = VideoBitrateMode.ORIGINAL_PRESERVATION,
    val customBitrateMbps: Float = 12f,
    val selectedImageFormat: ImageExportFormatOption? = null,
    val selectedVideoFormat: VideoExportFormatOption? = null,
    val pipelineSupport: CodecPipelineSupport? = null,
    val cropCapabilities: CropCapabilitiesSnapshot = CropCapabilitiesSnapshot(),
    val aspectRatioSupport: Map<CropAspectRatio, OptionSupportInfo> = emptyMap(),
    val bitrateModeSupport: Map<VideoBitrateMode, OptionSupportInfo> = emptyMap(),
    val recentProjects: List<CropProjectRecord> = emptyList(),
    val projectThumbnails: Map<String, Bitmap> = emptyMap(),
    val allExportJobs: List<CropExportJob> = emptyList(),
    val currentProjectExportHistory: List<CropExportHistoryItem> = emptyList(),
    val highlightedExportJobId: String? = null,
    val persistedExportedSignature: String? = null,
    val isSharingProjectExport: Boolean = false,
    val sharingProjectId: String? = null,
    val sharingProjectTitle: String = "",
    val shareExportProgress: Float = 0f,
    val shareExportStatus: String = "",
    val shareExportReady: CropShareExportReady? = null,
    val message: String? = null
) {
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
                    cropLeft = item.cropLeft,
                    cropTop = item.cropTop,
                    cropRight = item.cropRight,
                    cropBottom = item.cropBottom,
                    aspectRatioName = item.aspectRatioName,
                    customAspectWidth = item.customAspectWidth,
                    customAspectHeight = item.customAspectHeight,
                    canvasAspectModeName = item.canvasAspectModeName,
                    customCanvasWidth = item.customCanvasWidth,
                    customCanvasHeight = item.customCanvasHeight,
                    trimStartMs = item.trimStartMs,
                    trimEndMs = item.trimEndMs,
                    bitrateModeName = item.bitrateModeName,
                    customBitrateMbps = item.customBitrateMbps,
                    selectedFormatLabel = item.selectedFormatLabel,
                    hasSavedEditSnapshot = item.hasSavedEditSnapshot,
                    objectZoom = item.objectZoom,
                    objectPanX = item.objectPanX,
                    objectPanY = item.objectPanY
                )
            }
            val liveMap = allExportJobs
                .filter { it.projectId == pid }
                .associateBy { it.jobId }
            return (persistedMap + liveMap).values.sortedBy { it.clickedAtMs }
        }

    val activeExportCountsByProject: Map<String, Int>
        get() = allExportJobs
            .filter { it.status == CropExportJobStatus.RUNNING }
            .groupingBy { it.projectId }
            .eachCount()

    val selectedPipTrack: PipOverlayTrack?
        get() = pipTracks.firstOrNull { it.id == selectedTrackId }

    val activeCropRect: NormalizedCropRect
        get() = selectedPipTrack?.cropRect ?: cropRect

    val effectiveCropRect: NormalizedCropRect
        get() = computeEffectiveSourceCropRect(cropRect, zoom, panOffset.x, panOffset.y)

    val activeAspectRatio: CropAspectRatio
        get() = selectedPipTrack?.aspectRatio ?: aspectRatio

    val activeCustomAspectWidth: String
        get() = selectedPipTrack?.customAspectWidth ?: customAspectWidth

    val activeCustomAspectHeight: String
        get() = selectedPipTrack?.customAspectHeight ?: customAspectHeight

    val activeSelectedVolume: Float
        get() = selectedPipTrack?.volume ?: videoVolume

    val totalTimelineDurationMs: Long
        get() {
            val info = media ?: return 0L
            val mainDur = if (info.mediaType == CropMediaType.VIDEO) {
                if (mainSegments.isNotEmpty()) {
                    mainSegments.sumOf { it.durationMs }
                } else {
                    info.durationMs
                }
            } else {
                if (pipTracks.isNotEmpty()) 5_000L else 0L
            }
            val pipMaxEnd = pipTracks.maxOfOrNull { it.timelineStartMs + it.totalDurationMs } ?: 0L
            return maxOf(mainDur, pipMaxEnd).coerceAtLeast(0L)
        }

    val activeTimelineSourceMs: Long
        get() = timelineMsToMainSourceMs(
            segments = mainSegments,
            timelineMs = currentVideoPositionMs,
            fallbackDurationMs = media?.durationMs ?: 0L
        )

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
            val segSig = mainSegments.joinToString(",") { "${it.sourceStartMs}-${it.sourceEndMs}" }
            val pipSig = pipTracks.joinToString(";") { pip ->
                val pSeg = pip.segments.joinToString(",") { "${it.sourceStartMs}-${it.sourceEndMs}" }
                String.format(
                    Locale.US,
                    "%s:%s:%d:%.3f,%.3f,%.3f:%.3f,%.3f,%.3f,%.3f:%s:%.2f:%.2f",
                    pip.id,
                    pip.media.uri.toString(),
                    pip.timelineStartMs,
                    pip.boxCenterX,
                    pip.boxCenterY,
                    pip.boxWidthFraction,
                    pip.cropRect.left,
                    pip.cropRect.top,
                    pip.cropRect.right,
                    pip.cropRect.bottom,
                    pSeg,
                    pip.volume,
                    pip.opacity
                )
            }
            val resolvedCrop = effectiveCropRect
            return listOf(
                pid,
                info.mediaType.name,
                String.format(
                    Locale.US,
                    "%.4f,%.4f,%.4f,%.4f",
                    resolvedCrop.left,
                    resolvedCrop.top,
                    resolvedCrop.right,
                    resolvedCrop.bottom
                ),
                "${outputWidth}x${outputHeight}",
                if (info.mediaType == CropMediaType.VIDEO) "${trimStartMs}-${trimEndMs}:$segSig" else "0-0:$currentVideoPositionMs",
                formatLabel,
                selectedImageFormat?.id?.name ?: "",
                selectedVideoFormat?.container?.name ?: "",
                bitrateMode.name,
                String.format(Locale.US, "%.2f", customBitrateMbps),
                String.format(Locale.US, "%.2f", videoVolume),
                pipSig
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
    val outputWidth: Int
        get() {
            val info = media ?: return 0
            val raw = (effectiveCropRect.widthFraction * info.displayWidth).roundToInt()
            return if (info.mediaType == CropMediaType.VIDEO) {
                (raw and 1.inv()).coerceIn(16, info.displayWidth)
            } else {
                raw.coerceIn(1, info.displayWidth)
            }
        }

    val outputHeight: Int
        get() {
            val info = media ?: return 0
            val raw = (effectiveCropRect.heightFraction * info.displayHeight).roundToInt()
            return if (info.mediaType == CropMediaType.VIDEO) {
                (raw and 1.inv()).coerceIn(16, info.displayHeight)
            } else {
                raw.coerceIn(1, info.displayHeight)
            }
        }

    val activeAspectRatioValue: Float?
        get() = when (aspectRatio) {
            CropAspectRatio.FREE -> null
            CropAspectRatio.CUSTOM -> {
                val w = customAspectWidth.toFloatOrNull()
                val h = customAspectHeight.toFloatOrNull()
                if (w != null && h != null && w > 0f && h > 0f) w / h else null
            }
            else -> aspectRatio.ratio
        }

    val activeSelectedAspectRatioValue: Float?
        get() {
            val pip = selectedPipTrack ?: return activeAspectRatioValue
            return when (pip.aspectRatio) {
                CropAspectRatio.FREE -> null
                CropAspectRatio.CUSTOM -> {
                    val w = pip.customAspectWidth.toFloatOrNull()
                    val h = pip.customAspectHeight.toFloatOrNull()
                    if (w != null && h != null && w > 0f && h > 0f) w / h else null
                }
                else -> pip.aspectRatio.ratio
            }
        }

    val activeCanvasAspectRatio: Float
        get() {
            val info = media
            return when (canvasAspectMode) {
                CanvasAspectMode.ORIGINAL -> if (info != null) {
                    (info.displayWidth.toFloat() / info.displayHeight.toFloat().coerceAtLeast(1f))
                        .coerceIn(0.35f, 2.5f)
                } else 1f
                CanvasAspectMode.RATIO_1_1 -> 1f
                CanvasAspectMode.CUSTOM -> {
                    val w = customCanvasWidth.toFloatOrNull()
                    val h = customCanvasHeight.toFloatOrNull()
                    if (w != null && h != null && w > 0f && h > 0f) {
                        (w / h).coerceIn(0.35f, 2.5f)
                    } else 1f
                }
                else -> canvasAspectMode.ratio ?: 1f
            }
        }

    val cropCompositionAspectRatio: Float
        get() {
            val info = media ?: return 1f
            val locked = activeAspectRatioValue
            if (locked != null && locked > 0f) {
                return locked.coerceIn(0.2f, 5f)
            }
            val eff = effectiveCropRect
            val cropW = (eff.widthFraction * info.displayWidth).coerceAtLeast(1f)
            val cropH = (eff.heightFraction * info.displayHeight).coerceAtLeast(1f)
            return (cropW / cropH).coerceIn(0.2f, 5f)
        }
}

fun timelineMsToMainSourceMs(
    segments: List<TimelineSegment>,
    timelineMs: Long,
    fallbackDurationMs: Long
): Long {
    if (segments.isEmpty()) return timelineMs.coerceIn(0L, fallbackDurationMs.coerceAtLeast(0L))
    var acc = 0L
    for (seg in segments) {
        val dur = seg.durationMs
        if (timelineMs <= acc + dur) {
            return (seg.sourceStartMs + (timelineMs - acc)).coerceIn(seg.sourceStartMs, seg.sourceEndMs)
        }
        acc += dur
    }
    return segments.last().sourceEndMs
}

fun mainSourceMsToTimelineMs(
    segments: List<TimelineSegment>,
    sourceMs: Long
): Long? {
    if (segments.isEmpty()) return sourceMs.coerceAtLeast(0L)
    var acc = 0L
    for (seg in segments) {
        if (sourceMs in seg.sourceStartMs..seg.sourceEndMs) {
            return acc + (sourceMs - seg.sourceStartMs)
        }
        acc += seg.durationMs
    }
    return null
}

class CropToolViewModel(
    private val appContext: Context
) : ViewModel() {

    private val projectsRepository = CropProjectsRepository(appContext)
    private val _uiState = MutableStateFlow(CropToolUiState())
    val uiState: StateFlow<CropToolUiState> = _uiState.asStateFlow()

    private val initialSnapshot = CropEditSnapshot()
    private val undoStack = ArrayDeque<CropEditSnapshot>()
    private val redoStack = ArrayDeque<CropEditSnapshot>()
    private var pendingGestureStartSnapshot: CropEditSnapshot? = null
    private var mainThumbJob: Job? = null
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
                        sharingProjectId = shareState.projectId,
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
                    _uiState.update { s ->
                        val isCurrent = s.currentProjectId == projectId && latest != null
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
        refreshRecentProjects()
    }

    private fun CropToolUiState.withDynamicSupport(): CropToolUiState {
        val targetMedia = selectedPipTrack?.media ?: media
        val targetCustomW = selectedPipTrack?.customAspectWidth ?: customAspectWidth
        val targetCustomH = selectedPipTrack?.customAspectHeight ?: customAspectHeight
        val aspectSupport = DeviceCapabilityEngine.probeAspectRatiosForMedia(
            media = targetMedia,
            customWidth = targetCustomW,
            customHeight = targetCustomH
        )
        val bitrateSupport = if (media?.mediaType == CropMediaType.VIDEO) {
            DeviceCapabilityEngine.probeCropVideoBitrateModes(
                media = media,
                customBitrateMbps = customBitrateMbps,
                container = selectedVideoFormat?.container
            )
        } else {
            emptyMap()
        }
        return copy(
            aspectRatioSupport = aspectSupport,
            bitrateModeSupport = bitrateSupport
        )
    }

    private fun CropToolUiState.toSnapshot(): CropEditSnapshot = CropEditSnapshot(
        cropRect = cropRect,
        aspectRatio = aspectRatio,
        customAspectWidth = customAspectWidth,
        customAspectHeight = customAspectHeight,
        zoom = zoom,
        panX = panOffset.x,
        panY = panOffset.y
    )

    private fun pushHistory(previous: CropEditSnapshot, current: CropEditSnapshot) {
        if (previous == current) return
        if (undoStack.size >= MAX_HISTORY_ENTRIES) {
            undoStack.removeFirst()
        }
        undoStack.addLast(previous)
        redoStack.clear()
    }

    private fun CropToolUiState.withHistoryFlags(): CropToolUiState = copy(
        canUndo = undoStack.isNotEmpty(),
        canRedo = redoStack.isNotEmpty(),
        canReset = toSnapshot() != initialSnapshot
    )

    fun setCopyOriginalSource(enabled: Boolean) {
        viewModelScope.launch {
            projectsRepository.setCopyOriginalSource(enabled)
        }
    }

    fun beginCropGesture() {
        if (pendingGestureStartSnapshot == null) {
            pendingGestureStartSnapshot = _uiState.value.toSnapshot()
        }
    }

    fun commitCropGesture() {
        val startSnap = pendingGestureStartSnapshot ?: return
        pendingGestureStartSnapshot = null
        val curSnap = _uiState.value.toSnapshot()
        if (startSnap != curSnap) {
            pushHistory(startSnap, curSnap)
            _uiState.update { it.withHistoryFlags() }
            persistCurrentProjectAsync()
        }
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        pendingGestureStartSnapshot = null
        val prevSnap = undoStack.removeLast()
        val curSnap = _uiState.value.toSnapshot()
        redoStack.addLast(curSnap)
        _uiState.update { state ->
            val z = prevSnap.zoom.coerceIn(1f, 20f)
            val (px, py) = clampObjectPan(prevSnap.panX, prevSnap.panY, prevSnap.cropRect, z)
            state.copy(
                cropRect = prevSnap.cropRect,
                aspectRatio = prevSnap.aspectRatio,
                customAspectWidth = prevSnap.customAspectWidth,
                customAspectHeight = prevSnap.customAspectHeight,
                zoom = z,
                panOffset = Offset(px, py),
                customAspectError = null
            ).withHistoryFlags().withDynamicSupport()
        }
        persistCurrentProjectAsync()
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        pendingGestureStartSnapshot = null
        val nextSnap = redoStack.removeLast()
        val curSnap = _uiState.value.toSnapshot()
        undoStack.addLast(curSnap)
        _uiState.update { state ->
            val z = nextSnap.zoom.coerceIn(1f, 20f)
            val (px, py) = clampObjectPan(nextSnap.panX, nextSnap.panY, nextSnap.cropRect, z)
            state.copy(
                cropRect = nextSnap.cropRect,
                aspectRatio = nextSnap.aspectRatio,
                customAspectWidth = nextSnap.customAspectWidth,
                customAspectHeight = nextSnap.customAspectHeight,
                zoom = z,
                panOffset = Offset(px, py),
                customAspectError = null
            ).withHistoryFlags().withDynamicSupport()
        }
        persistCurrentProjectAsync()
    }

    fun resetCropSelection() {
        pendingGestureStartSnapshot = null
        val curSnap = _uiState.value.toSnapshot()
        if (curSnap == initialSnapshot) return
        pushHistory(curSnap, initialSnapshot)
        _uiState.update { state ->
            state.copy(
                cropRect = initialSnapshot.cropRect,
                aspectRatio = initialSnapshot.aspectRatio,
                customAspectWidth = initialSnapshot.customAspectWidth,
                customAspectHeight = initialSnapshot.customAspectHeight,
                zoom = initialSnapshot.zoom,
                panOffset = Offset(initialSnapshot.panX, initialSnapshot.panY),
                customAspectError = null
            ).withHistoryFlags().withDynamicSupport()
        }
        persistCurrentProjectAsync()
    }

    fun enterPreviewMode() {
        val state = _uiState.value
        val media = state.media ?: return
        if (state.isPreviewMode) return
        val start = state.trimStartMs
        val end = if (state.trimEndMs > start) state.trimEndMs else media.durationMs
        val needsSeek = media.mediaType == CropMediaType.VIDEO &&
            (state.currentVideoPositionMs < start || (end > 0L && state.currentVideoPositionMs >= end))
        _uiState.update { prev ->
            prev.copy(
                isPreviewMode = true,
                showCanvasOptions = false,
                isZoomEnabled = false,
                seekRequestMs = if (needsSeek) start else prev.seekRequestMs
            )
        }
    }

    fun exitPreviewMode() {
        if (!_uiState.value.isPreviewMode) return
        _uiState.update { prev ->
            prev.copy(
                isPreviewMode = false
            )
        }
    }

    fun togglePreviewMode() {
        if (_uiState.value.isPreviewMode) {
            exitPreviewMode()
        } else {
            enterPreviewMode()
        }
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
        saveProjectNowAsync()
        _uiState.update {
            it.copy(
                showImportPanel = true,
                isVideoPlaying = false,
                isPreviewMode = false
            )
        }
        refreshRecentProjects()
    }

    fun saveProjectOnExit() {
        saveProjectNowAsync()
    }

    fun closeImportPanelIfLoaded() {
        if (_uiState.value.media != null) {
            _uiState.update { it.copy(showImportPanel = false) }
        }
    }

    fun importMedia(uri: Uri) {
        undoStack.clear()
        redoStack.clear()
        pendingGestureStartSnapshot = null

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoadingMedia = true,
                    isVideoPlaying = false,
                    isPreviewMode = false,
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

                val activeUri = if (localCopyPath != null) {
                    Uri.fromFile(File(localCopyPath))
                } else {
                    uri
                }

                val info = if (activeUri != uri) {
                    CropMediaInspector.inspect(appContext, activeUri).getOrDefault(inspectedInfo)
                        .copy(uri = activeUri)
                } else {
                    inspectedInfo
                }

                val bitmap = if (info.mediaType == CropMediaType.IMAGE) {
                    ImageCropProcessor.loadPreviewBitmap(appContext, info)
                } else {
                    null
                }

                if (info.mediaType == CropMediaType.IMAGE && bitmap == null) {
                    if (localCopyPath != null) runCatching { File(localCopyPath).delete() }
                    _uiState.update {
                        it.copy(
                            isLoadingMedia = false,
                            message = "Unable to decode selected image."
                        )
                    }
                    return@onSuccess
                }

                val oldBitmap = _uiState.value.previewBitmap
                if (oldBitmap != null && oldBitmap !== bitmap) {
                    runCatching { oldBitmap.recycle() }
                }

                val firstVideoFormat = info.videoExportOptions.firstOrNull {
                    it.isOriginal && it.supportInfo.isSupported
                } ?: info.videoExportOptions.firstOrNull {
                    it.supportInfo.isSupported
                } ?: info.videoExportOptions.firstOrNull()

                val pipelineSupport = withContext(Dispatchers.Default) {
                    if (info.mediaType == CropMediaType.VIDEO) {
                        CropMediaInspector.inspectVideoPipelineSupport(
                            sourceVideoMime = info.sourceVideoMime,
                            container = firstVideoFormat?.container
                        )
                    } else {
                        CodecPipelineSupport(
                            isHardwareDecoder = true,
                            isHardwareEncoder = true,
                            decoderName = "ImageDecoder",
                            encoderName = "Bitmap",
                            statusText = "✓ Hardware Image Decoder"
                        )
                    }
                }

                // Directly copy the video's original bitrate into Custom bitrate (no auto estimation!)
                val initialCustomMbps = if (info.mediaType == CropMediaType.VIDEO) {
                    val origBps = info.originalBitrateBps
                    if (origBps != null && origBps > 0L) {
                        (origBps / 1_000_000.0f).coerceIn(0f, 50f)
                    } else {
                        12f
                    }
                } else {
                    12f
                }

                val projectTitle = CropExportsRepository(appContext).formatClockDateTitle(System.currentTimeMillis())

                val initialSegs = emptyList<TimelineSegment>()

                recycleMediaThumbnails(_uiState.value)

                _uiState.update { prev ->
                    prev.copy(
                        isLoadingMedia = false,
                        media = info,
                        previewBitmap = bitmap,
                        showImportPanel = false,
                        currentProjectId = projectId,
                        currentProjectTitle = projectTitle,
                        currentSourceUriString = uri.toString(),
                        currentLocalCopyPath = localCopyPath,
                        cropRect = NormalizedCropRect(0f, 0f, 1f, 1f),
                        zoom = 1f,
                        panOffset = Offset.Zero,
                        isZoomEnabled = false,
                        isPreviewMode = false,
                        canvasAspectMode = CanvasAspectMode.ORIGINAL,
                        showCanvasOptions = false,
                        aspectRatio = CropAspectRatio.FREE,
                        customAspectWidth = "4",
                        customAspectHeight = "3",
                        customAspectError = null,
                        canUndo = false,
                        canRedo = false,
                        canReset = false,
                        isVideoPlaying = false,
                        videoVolume = 1f,
                        trimStartMs = 0L,
                        trimEndMs = info.durationMs,
                        currentVideoPositionMs = 0L,
                        seekRequestMs = null,
                        mainSegments = initialSegs,
                        mainThumbnails = emptyList(),
                        pipTracks = emptyList(),
                        selectedTrackId = MAIN_TRACK_ID,
                        selectedSegmentId = null,
                        isTimelineScrubbing = false,
                        timelineZoomDpPerSec = 38f,
                        bitrateMode = VideoBitrateMode.ORIGINAL_PRESERVATION,
                        customBitrateMbps = initialCustomMbps,
                        selectedImageFormat = info.imageExportOptions.firstOrNull(),
                        selectedVideoFormat = firstVideoFormat,
                        pipelineSupport = pipelineSupport,
                        currentProjectExportHistory = emptyList(),
                        persistedExportedSignature = null,
                        highlightedExportJobId = null
                    ).withDynamicSupport()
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
        undoStack.clear()
        redoStack.clear()
        pendingGestureStartSnapshot = null

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoadingMedia = true,
                    isVideoPlaying = false,
                    isPreviewMode = false,
                    highlightedExportJobId = null,
                    message = null
                )
            }

            val latestProject = projectsRepository.getProjectById(project.id) ?: project

            val accessible = projectsRepository.isProjectSourceAccessible(latestProject)
            if (!accessible) {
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
            val uriToLoad = if (localFile != null) {
                Uri.fromFile(localFile)
            } else {
                Uri.parse(latestProject.sourceUriString)
            }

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

                val bitmap = if (info.mediaType == CropMediaType.IMAGE) {
                    ImageCropProcessor.loadPreviewBitmap(appContext, info)
                } else {
                    null
                }

                if (info.mediaType == CropMediaType.IMAGE && bitmap == null) {
                    _uiState.update {
                        it.copy(
                            isLoadingMedia = false,
                            message = "Unable to decode project image."
                        )
                    }
                    return@onSuccess
                }

                val oldBitmap = _uiState.value.previewBitmap
                if (oldBitmap != null && oldBitmap !== bitmap) {
                    runCatching { oldBitmap.recycle() }
                }

                val savedImageFormat = info.imageExportOptions.firstOrNull {
                    it.label == latestProject.selectedFormatLabel
                } ?: info.imageExportOptions.firstOrNull()

                val savedVideoFormat = info.videoExportOptions.firstOrNull()

                val pipelineSupport = withContext(Dispatchers.Default) {
                    if (info.mediaType == CropMediaType.VIDEO) {
                        CropMediaInspector.inspectVideoPipelineSupport(
                            sourceVideoMime = info.sourceVideoMime,
                            container = com.example.framescope.crop.VideoContainerFormat.MP4
                        )
                    } else {
                        CodecPipelineSupport(
                            isHardwareDecoder = true,
                            isHardwareEncoder = true,
                            decoderName = "ImageDecoder",
                            encoderName = "Bitmap",
                            statusText = "✓ Hardware Image Decoder"
                        )
                    }
                }

                val safeLeft = latestProject.cropLeft.coerceIn(0f, 0.9999f)
                val safeTop = latestProject.cropTop.coerceIn(0f, 0.9999f)
                val restoredCrop = NormalizedCropRect(
                    left = safeLeft,
                    top = safeTop,
                    right = latestProject.cropRight.coerceIn(safeLeft + 0.0001f, 1f),
                    bottom = latestProject.cropBottom.coerceIn(safeTop + 0.0001f, 1f)
                )
                val restoredAspect = runCatching {
                    CropAspectRatio.valueOf(latestProject.aspectRatioName)
                }.getOrDefault(CropAspectRatio.FREE)
                val restoredCanvasMode = runCatching {
                    CanvasAspectMode.valueOf(latestProject.canvasAspectModeName)
                }.getOrDefault(CanvasAspectMode.ORIGINAL)

                val restoredTrimStart = latestProject.trimStartMs.coerceIn(0L, info.durationMs)
                val restoredTrimEnd = if (latestProject.trimEndMs > restoredTrimStart) {
                    latestProject.trimEndMs.coerceAtMost(info.durationMs)
                } else {
                    info.durationMs
                }

                val origBps = info.originalBitrateBps
                val restoredBitrateMbps = if (origBps != null && origBps > 0L) {
                    (origBps / 1_000_000f).coerceIn(0f, 50f)
                } else {
                    12f
                }

                val persistedSigIfValid = if (!latestProject.exportedFilePath.isNullOrBlank() &&
                    File(latestProject.exportedFilePath).exists()
                ) {
                    latestProject.lastExportedConfigSignature
                } else {
                    null
                }

                val openSegs = emptyList<TimelineSegment>()

                recycleMediaThumbnails(_uiState.value)

                val restoredZoom = latestProject.objectZoom.coerceIn(1f, 20f)
                val (restoredPanX, restoredPanY) = clampObjectPan(
                    latestProject.objectPanX,
                    latestProject.objectPanY,
                    restoredCrop,
                    restoredZoom
                )

                _uiState.update { prev ->
                    prev.copy(
                        isLoadingMedia = false,
                        media = info,
                        previewBitmap = bitmap,
                        showImportPanel = false,
                        currentProjectId = latestProject.id,
                        currentProjectTitle = latestProject.title,
                        currentSourceUriString = latestProject.sourceUriString,
                        currentLocalCopyPath = latestProject.localCopyPath,
                        cropRect = restoredCrop,
                        zoom = restoredZoom,
                        panOffset = Offset(restoredPanX, restoredPanY),
                        isZoomEnabled = false,
                        isPreviewMode = false,
                        canvasAspectMode = restoredCanvasMode,
                        showCanvasOptions = false,
                        customCanvasWidth = latestProject.customCanvasWidth,
                        customCanvasHeight = latestProject.customCanvasHeight,
                        aspectRatio = restoredAspect,
                        customAspectWidth = latestProject.customAspectWidth,
                        customAspectHeight = latestProject.customAspectHeight,
                        customAspectError = null,
                        canUndo = false,
                        canRedo = false,
                        isVideoPlaying = false,
                        videoVolume = 1f,
                        trimStartMs = restoredTrimStart,
                        trimEndMs = restoredTrimEnd,
                        currentVideoPositionMs = restoredTrimStart,
                        seekRequestMs = if (info.mediaType == CropMediaType.VIDEO && restoredTrimStart > 0L) {
                            restoredTrimStart
                        } else {
                            null
                        },
                        mainSegments = openSegs,
                        mainThumbnails = emptyList(),
                        pipTracks = emptyList(),
                        selectedTrackId = MAIN_TRACK_ID,
                        selectedSegmentId = null,
                        isTimelineScrubbing = false,
                        timelineZoomDpPerSec = 38f,
                        bitrateMode = VideoBitrateMode.ORIGINAL_PRESERVATION,
                        customBitrateMbps = restoredBitrateMbps,
                        selectedImageFormat = savedImageFormat,
                        selectedVideoFormat = savedVideoFormat,
                        pipelineSupport = pipelineSupport,
                        currentProjectExportHistory = latestProject.exportHistory,
                        persistedExportedSignature = persistedSigIfValid
                    ).withHistoryFlags().withDynamicSupport()
                }
            }
        }
    }

    fun toggleZoomMode() {
        _uiState.update { state ->
            val nextEnabled = !state.isZoomEnabled
            state.copy(
                isZoomEnabled = nextEnabled,
                showCanvasOptions = false
            )
        }
    }

    fun toggleCanvasOptions() {
        if (_uiState.value.isPreviewMode) return
        _uiState.update { state ->
            state.copy(showCanvasOptions = !state.showCanvasOptions)
        }
    }

    fun closeCanvasOptions() {
        _uiState.update { it.copy(showCanvasOptions = false) }
    }

    fun selectCanvasAspectMode(mode: CanvasAspectMode) {
        if (_uiState.value.isPreviewMode) return
        _uiState.update { state ->
            state.copy(
                canvasAspectMode = mode,
                showCanvasOptions = mode == CanvasAspectMode.CUSTOM
            )
        }
        persistCurrentProjectAsync()
    }

    fun updateCustomCanvasRatio(widthStr: String, heightStr: String) {
        val cleanW = widthStr.filter { it.isDigit() || it == '.' }
        val cleanH = heightStr.filter { it.isDigit() || it == '.' }
        _uiState.update {
            it.copy(
                canvasAspectMode = CanvasAspectMode.CUSTOM,
                customCanvasWidth = cleanW,
                customCanvasHeight = cleanH
            )
        }
        persistCurrentProjectAsync()
    }

    private fun loadMainThumbnailsAsync(info: ImportedMediaInfo) {
        mainThumbJob?.cancel()
        mainThumbJob = viewModelScope.launch {
            val thumbs = CropTimelineThumbnails.extractThumbnailStrip(
                context = appContext,
                media = info,
                count = 18
            )
            _uiState.update { state ->
                if (state.media?.uri == info.uri) {
                    state.copy(mainThumbnails = thumbs)
                } else {
                    thumbs.forEach { runCatching { it.recycle() } }
                    state
                }
            }
        }
    }

    private fun recycleMediaThumbnails(state: CropToolUiState) {
        // Thumbnails are small bitmaps held in StateFlow; avoid eager recycle() while Compose may still render a frame.
        // Only clear references via state update (full cleanup happens in onCleared()).
        state.pipTracks.forEach { pip ->
            runCatching { pip.previewBitmap?.recycle() }
            pip.thumbnails.forEach { runCatching { it.recycle() } }
        }
    }

    fun toggleVideoPlayPause() {
        _uiState.update { state ->
            val info = state.media ?: return@update state
            val canPlay = info.mediaType == CropMediaType.VIDEO || state.pipTracks.isNotEmpty()
            if (!canPlay) return@update state
            val nextPlay = !state.isVideoPlaying
            val totalDur = state.totalTimelineDurationMs
            val curPos = state.currentVideoPositionMs
            val trimStart = state.trimStartMs.coerceIn(0L, totalDur)
            val trimEnd = if (state.trimEndMs > trimStart) state.trimEndMs.coerceAtMost(totalDur) else totalDur
            val resetPos = if (nextPlay && info.mediaType == CropMediaType.VIDEO &&
                (curPos < trimStart || (trimEnd > trimStart && curPos >= trimEnd - 40L))
            ) {
                trimStart
            } else if (nextPlay && totalDur > 0L && curPos >= totalDur - 40L) {
                0L
            } else {
                curPos
            }
            val seekSource = if (nextPlay && info.mediaType == CropMediaType.VIDEO && resetPos != curPos) {
                resetPos
            } else {
                null
            }
            state.copy(
                isVideoPlaying = nextPlay,
                isTimelineScrubbing = false,
                currentVideoPositionMs = resetPos,
                seekRequestMs = seekSource ?: state.seekRequestMs
            )
        }
    }

    fun setVideoPlaying(playing: Boolean) {
        _uiState.update { it.copy(isVideoPlaying = playing) }
    }

    fun setVideoVolume(volume: Float) {
        setSelectedTrackVolume(volume)
    }

    fun setSelectedTrackVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        _uiState.update { state ->
            val trackId = state.selectedTrackId
            if (trackId == MAIN_TRACK_ID) {
                state.copy(videoVolume = clamped)
            } else {
                state.copy(
                    pipTracks = state.pipTracks.map { pip ->
                        if (pip.id == trackId) pip.copy(volume = clamped) else pip
                    }
                )
            }
        }
    }

    fun setOutsideOverlayOpacity(opacity: Float) {
        _uiState.update { it.copy(outsideOverlayOpacity = opacity.coerceIn(0f, 1f)) }
    }

    fun updateVideoPosition(sourceOrTimelineMs: Long) {
        val state = _uiState.value
        val info = state.media ?: return
        if (info.mediaType == CropMediaType.IMAGE) {
            val total = state.totalTimelineDurationMs
            _uiState.update {
                it.copy(currentVideoPositionMs = sourceOrTimelineMs.coerceIn(0L, total.coerceAtLeast(0L)))
            }
            return
        }
        val mappedTimeline = mainSourceMsToTimelineMs(state.mainSegments, sourceOrTimelineMs)
            ?: state.currentVideoPositionMs
        _uiState.update {
            it.copy(
                currentVideoPositionMs = mappedTimeline.coerceIn(
                    0L,
                    it.totalTimelineDurationMs.coerceAtLeast(0L)
                )
            )
        }
    }

    fun beginTimelineScrub() {
        _uiState.update {
            it.copy(
                isVideoPlaying = false,
                isTimelineScrubbing = true
            )
        }
    }

    fun scrubTimelineTo(timelineMs: Long) {
        val state = _uiState.value
        val info = state.media ?: return
        val total = state.totalTimelineDurationMs.coerceAtLeast(1L)
        val clampedTimeline = timelineMs.coerceIn(0L, total)
        val sourceTarget = if (info.mediaType == CropMediaType.VIDEO) {
            timelineMsToMainSourceMs(state.mainSegments, clampedTimeline, info.durationMs)
        } else {
            null
        }
        _uiState.update {
            it.copy(
                isVideoPlaying = false,
                isTimelineScrubbing = true,
                currentVideoPositionMs = clampedTimeline,
                seekRequestMs = sourceTarget
            )
        }
    }

    fun endTimelineScrub() {
        val state = _uiState.value
        val info = state.media
        val sourceTarget = if (info?.mediaType == CropMediaType.VIDEO) {
            timelineMsToMainSourceMs(state.mainSegments, state.currentVideoPositionMs, info.durationMs)
        } else {
            null
        }
        _uiState.update {
            it.copy(
                isTimelineScrubbing = false,
                seekRequestMs = sourceTarget ?: it.seekRequestMs
            )
        }
    }

    fun setTimelineZoom(dpPerSec: Float) {
        if (!dpPerSec.isFinite()) return
        _uiState.update {
            it.copy(timelineZoomDpPerSec = dpPerSec.coerceIn(0.25f, 240f))
        }
    }

    fun seekVideo(positionMs: Long, autoPlay: Boolean) {
        val state = _uiState.value
        val info = state.media ?: return
        val total = state.totalTimelineDurationMs.coerceAtLeast(0L)
        val clampedTimeline = positionMs.coerceIn(0L, total)
        val sourceMs = if (info.mediaType == CropMediaType.VIDEO) {
            timelineMsToMainSourceMs(state.mainSegments, clampedTimeline, info.durationMs)
        } else {
            null
        }
        _uiState.update { s ->
            s.copy(
                currentVideoPositionMs = clampedTimeline,
                seekRequestMs = sourceMs,
                isVideoPlaying = if (autoPlay) true else s.isVideoPlaying
            )
        }
    }

    fun clearSeekRequest() {
        _uiState.update { it.copy(seekRequestMs = null) }
    }

    fun updateTrimRange(startMs: Long, endMs: Long) {
        val state = _uiState.value
        val info = state.media ?: return
        val duration = if (info.mediaType == CropMediaType.VIDEO) info.durationMs else state.totalTimelineDurationMs
        if (duration <= 0L) return
        val minSpan = minOf(500L, duration)
        val clampedStart = startMs.coerceIn(0L, (duration - minSpan).coerceAtLeast(0L))
        val clampedEnd = endMs.coerceIn((clampedStart + minSpan).coerceAtMost(duration), duration)
        _uiState.update { prev ->
            prev.copy(
                trimStartMs = clampedStart,
                trimEndMs = clampedEnd,
                mainSegments = emptyList(),
                selectedSegmentId = null
            )
        }
        persistCurrentProjectAsync()
    }

    fun updateSegmentBounds(
        segmentId: String,
        newStartMs: Long,
        newEndMs: Long,
        previewSourceMs: Long
    ) {
        val state = _uiState.value
        val info = state.media ?: return
        if (info.mediaType != CropMediaType.VIDEO || state.mainSegments.isEmpty()) return
        val duration = info.durationMs.coerceAtLeast(1L)
        val idx = state.mainSegments.indexOfFirst { it.id == segmentId }
        if (idx < 0) return

        val oldSeg = state.mainSegments[idx]
        val segTimelineStart = state.mainSegments.take(idx).sumOf { it.durationMs }

        val minSpan = minOf(100L, duration)
        val minAllowedStart = if (idx > 0) state.mainSegments[idx - 1].sourceEndMs else 0L
        val maxAllowedEnd = if (idx < state.mainSegments.lastIndex) {
            state.mainSegments[idx + 1].sourceStartMs
        } else {
            duration
        }
        val clampedStart = newStartMs.coerceIn(minAllowedStart, (maxAllowedEnd - minSpan).coerceAtLeast(minAllowedStart))
        val clampedEnd = newEndMs.coerceIn((clampedStart + minSpan).coerceAtMost(maxAllowedEnd), maxAllowedEnd)

        val updatedSegs = state.mainSegments.toMutableList().apply {
            this[idx] = oldSeg.copy(sourceStartMs = clampedStart, sourceEndMs = clampedEnd)
        }
        val newTotal = updatedSegs.sumOf { it.durationMs }.coerceAtLeast(1L)
        val startDelta = clampedStart - oldSeg.sourceStartMs
        val rawPlayhead = if (startDelta != 0L && state.currentVideoPositionMs >= segTimelineStart) {
            (state.currentVideoPositionMs - startDelta).coerceIn(segTimelineStart, newTotal)
        } else {
            state.currentVideoPositionMs
        }
        val clampedPlayhead = rawPlayhead.coerceIn(0L, newTotal)
        _uiState.update { prev ->
            prev.copy(
                isVideoPlaying = false,
                isTimelineScrubbing = true,
                mainSegments = updatedSegs,
                selectedTrackId = MAIN_TRACK_ID,
                selectedSegmentId = segmentId,
                trimStartMs = updatedSegs.first().sourceStartMs,
                trimEndMs = updatedSegs.last().sourceEndMs,
                currentVideoPositionMs = clampedPlayhead,
                seekRequestMs = previewSourceMs.coerceIn(clampedStart, clampedEnd)
            )
        }
    }

    fun endSegmentTrim() {
        endTimelineScrub()
        persistCurrentProjectAsync()
    }

    fun selectTrackAndSegment(trackId: String, segmentId: String? = null) {
        _uiState.update { state ->
            val validTrack = trackId == MAIN_TRACK_ID || state.pipTracks.any { it.id == trackId }
            val resolvedTrack = if (validTrack) trackId else MAIN_TRACK_ID
            val resolvedSeg = segmentId ?: if (resolvedTrack == MAIN_TRACK_ID) {
                state.mainSegments.firstOrNull()?.id
            } else {
                state.pipTracks.firstOrNull { it.id == resolvedTrack }?.segments?.firstOrNull()?.id
            }
            state.copy(
                selectedTrackId = resolvedTrack,
                selectedSegmentId = resolvedSeg
            ).withDynamicSupport()
        }
    }

    fun importPipMedia(uri: Uri) {
        viewModelScope.launch {
            val inspected = CropMediaInspector.inspect(appContext, uri)
            inspected.onFailure { err ->
                _uiState.update { it.copy(message = err.message ?: "Unable to import PIP media.") }
            }.onSuccess { pipInfo ->
                val previewBmp = CropTimelineThumbnails.extractSinglePreviewBitmap(
                    context = appContext,
                    media = pipInfo,
                    timeMs = 0L,
                    maxDimension = 720
                )
                val pipId = "pip_${UUID.randomUUID()}"
                val pipDurMs = if (pipInfo.mediaType == CropMediaType.VIDEO && pipInfo.durationMs > 0L) {
                    pipInfo.durationMs
                } else {
                    4_000L
                }
                val firstSeg = TimelineSegment(
                    id = "pip_seg_${UUID.randomUUID()}",
                    sourceStartMs = 0L,
                    sourceEndMs = pipDurMs
                )
                val insertAtMs = _uiState.value.currentVideoPositionMs.coerceAtLeast(0L)
                val newTrack = PipOverlayTrack(
                    id = pipId,
                    media = pipInfo,
                    previewBitmap = previewBmp,
                    timelineStartMs = insertAtMs,
                    segments = listOf(firstSeg)
                )
                _uiState.update { prev ->
                    prev.copy(
                        isVideoPlaying = false,
                        pipTracks = prev.pipTracks + newTrack,
                        selectedTrackId = pipId,
                        selectedSegmentId = firstSeg.id
                    ).withDynamicSupport()
                }

                // Async thumbnail filmstrip for PIP track
                launch {
                    val thumbs = CropTimelineThumbnails.extractThumbnailStrip(
                        context = appContext,
                        media = pipInfo,
                        count = 14
                    )
                    _uiState.update { state ->
                        val exists = state.pipTracks.any { it.id == pipId }
                        if (!exists) {
                            thumbs.forEach { runCatching { it.recycle() } }
                            state
                        } else {
                            state.copy(
                                pipTracks = state.pipTracks.map { pip ->
                                    if (pip.id == pipId) pip.copy(thumbnails = thumbs) else pip
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    fun splitSelectedTrackAtPlayhead() {
        val state = _uiState.value
        val playheadMs = state.currentVideoPositionMs
        val minPartMs = 100L

        if (state.selectedTrackId == MAIN_TRACK_ID) {
            if (state.media?.mediaType != CropMediaType.VIDEO || state.mainSegments.isEmpty()) {
                _uiState.update { it.copy(message = "Select a video segment on the timeline to split.") }
                return
            }
            var acc = 0L
            var splitDone = false
            var newSelectedSegId: String? = null
            val nextSegments = buildList {
                for (seg in state.mainSegments) {
                    val dur = seg.durationMs
                    val segEndInTimeline = acc + dur
                    if (!splitDone && playheadMs > acc + minPartMs && playheadMs < segEndInTimeline - minPartMs) {
                        val cutSourceMs = seg.sourceStartMs + (playheadMs - acc)
                        val left = TimelineSegment(seg.id, seg.sourceStartMs, cutSourceMs)
                        val right = TimelineSegment("main_seg_${UUID.randomUUID()}", cutSourceMs, seg.sourceEndMs)
                        add(left)
                        add(right)
                        newSelectedSegId = right.id
                        splitDone = true
                    } else {
                        add(seg)
                    }
                    acc = segEndInTimeline
                }
            }
            if (!splitDone) {
                _uiState.update { it.copy(message = "Move playhead inside a clip to split it.") }
                return
            }
            _uiState.update {
                it.copy(
                    isVideoPlaying = false,
                    mainSegments = nextSegments,
                    selectedSegmentId = newSelectedSegId
                )
            }
            return
        }

        val pip = state.pipTracks.firstOrNull { it.id == state.selectedTrackId } ?: return
        val relMs = playheadMs - pip.timelineStartMs
        var acc = 0L
        var splitDone = false
        var newSelectedSegId: String? = null
        val nextPipSegments = buildList {
            for (seg in pip.segments) {
                val dur = seg.durationMs
                val segEndRel = acc + dur
                if (!splitDone && relMs > acc + minPartMs && relMs < segEndRel - minPartMs) {
                    val cutSourceMs = seg.sourceStartMs + (relMs - acc)
                    val left = TimelineSegment(seg.id, seg.sourceStartMs, cutSourceMs)
                    val right = TimelineSegment("pip_seg_${UUID.randomUUID()}", cutSourceMs, seg.sourceEndMs)
                    add(left)
                    add(right)
                    newSelectedSegId = right.id
                    splitDone = true
                } else {
                    add(seg)
                }
                acc = segEndRel
            }
        }
        if (!splitDone) {
            _uiState.update { it.copy(message = "Move playhead inside the PIP clip to split it.") }
            return
        }
        _uiState.update { prev ->
            prev.copy(
                isVideoPlaying = false,
                pipTracks = prev.pipTracks.map { t ->
                    if (t.id == pip.id) t.copy(segments = nextPipSegments) else t
                },
                selectedSegmentId = newSelectedSegId
            )
        }
    }

    fun deleteSegment(trackId: String, segmentId: String) {
        val state = _uiState.value
        if (trackId == MAIN_TRACK_ID) {
            if (state.mainSegments.size <= 1) {
                _uiState.update { it.copy(message = "At least one segment must remain on the main track.") }
                return
            }
            val nextSegs = state.mainSegments.filterNot { it.id == segmentId }
            val newStart = nextSegs.first().sourceStartMs
            val newEnd = nextSegs.last().sourceEndMs
            val newTotal = nextSegs.sumOf { it.durationMs }.coerceAtLeast(1L)
            val clampedPos = state.currentVideoPositionMs.coerceIn(0L, newTotal)
            val nextSourceMs = timelineMsToMainSourceMs(nextSegs, clampedPos, state.media?.durationMs ?: 0L)
            _uiState.update {
                it.copy(
                    isVideoPlaying = false,
                    mainSegments = nextSegs,
                    trimStartMs = newStart,
                    trimEndMs = newEnd,
                    selectedSegmentId = nextSegs.firstOrNull()?.id,
                    currentVideoPositionMs = clampedPos,
                    seekRequestMs = nextSourceMs
                )
            }
            persistCurrentProjectAsync()
            return
        }

        val pip = state.pipTracks.firstOrNull { it.id == trackId } ?: return
        if (pip.segments.size <= 1) {
            runCatching { pip.previewBitmap?.recycle() }
            pip.thumbnails.forEach { runCatching { it.recycle() } }
            _uiState.update { prev ->
                prev.copy(
                    isVideoPlaying = false,
                    pipTracks = prev.pipTracks.filterNot { it.id == trackId },
                    selectedTrackId = MAIN_TRACK_ID,
                    selectedSegmentId = prev.mainSegments.firstOrNull()?.id
                ).withDynamicSupport()
            }
        } else {
            val nextPipSegs = pip.segments.filterNot { it.id == segmentId }
            _uiState.update { prev ->
                prev.copy(
                    isVideoPlaying = false,
                    pipTracks = prev.pipTracks.map { t ->
                        if (t.id == trackId) t.copy(segments = nextPipSegs) else t
                    },
                    selectedSegmentId = nextPipSegs.firstOrNull()?.id
                )
            }
        }
    }

    fun deleteSelectedSegmentOrTrack() {
        val state = _uiState.value
        if (state.selectedTrackId == MAIN_TRACK_ID) {
            val targetSegId = state.selectedSegmentId ?: run {
                var acc = 0L
                val p = state.currentVideoPositionMs
                state.mainSegments.firstOrNull { seg ->
                    val end = acc + seg.durationMs
                    val hit = p in acc..end
                    acc = end
                    hit
                }?.id
            } ?: return
            deleteSegment(MAIN_TRACK_ID, targetSegId)
        } else {
            val pip = state.pipTracks.firstOrNull { it.id == state.selectedTrackId } ?: return
            val targetSegId = state.selectedSegmentId ?: pip.segments.firstOrNull()?.id ?: return
            deleteSegment(pip.id, targetSegId)
        }
    }

    fun mergeAdjacentSegments(trackId: String, leftSegId: String, rightSegId: String) {
        val state = _uiState.value
        fun mergeList(list: List<TimelineSegment>): List<TimelineSegment> {
            val idx = list.indexOfFirst { it.id == leftSegId }
            if (idx < 0 || idx + 1 >= list.size || list[idx + 1].id != rightSegId) return list
            val merged = TimelineSegment(leftSegId, list[idx].sourceStartMs, list[idx + 1].sourceEndMs)
            return list.take(idx) + merged + list.drop(idx + 2)
        }
        if (trackId == MAIN_TRACK_ID) {
            val merged = mergeList(state.mainSegments)
            _uiState.update {
                it.copy(
                    mainSegments = merged,
                    selectedSegmentId = leftSegId
                )
            }
        } else {
            _uiState.update { prev ->
                prev.copy(
                    pipTracks = prev.pipTracks.map { pip ->
                        if (pip.id == trackId) pip.copy(segments = mergeList(pip.segments)) else pip
                    },
                    selectedSegmentId = leftSegId
                )
            }
        }
    }

    fun resetSelectedTrack() {
        val state = _uiState.value
        if (state.selectedTrackId == MAIN_TRACK_ID) {
            resetCropSelection()
        } else {
            _uiState.update { prev ->
                prev.copy(
                    pipTracks = prev.pipTracks.map { pip ->
                        if (pip.id == prev.selectedTrackId) {
                            pip.copy(
                                cropRect = NormalizedCropRect(0f, 0f, 1f, 1f),
                                aspectRatio = CropAspectRatio.FREE,
                                boxCenterX = 0.5f,
                                boxCenterY = 0.5f,
                                boxWidthFraction = 0.42f,
                                volume = 1f
                            )
                        } else {
                            pip
                        }
                    }
                ).withDynamicSupport()
            }
        }
    }

    fun updateSelectedPipBox(centerX: Float, centerY: Float, widthFraction: Float) {
        val targetId = _uiState.value.selectedTrackId
        if (targetId == MAIN_TRACK_ID) return
        _uiState.update { prev ->
            prev.copy(
                pipTracks = prev.pipTracks.map { pip ->
                    if (pip.id == targetId) {
                        pip.copy(
                            boxCenterX = centerX.coerceIn(0.02f, 0.98f),
                            boxCenterY = centerY.coerceIn(0.02f, 0.98f),
                            boxWidthFraction = widthFraction.coerceIn(0.08f, 1.25f)
                        )
                    } else {
                        pip
                    }
                }
            )
        }
    }

    fun updatePipTimelineStart(trackId: String, newStartMs: Long) {
        _uiState.update { prev ->
            val maxStart = (prev.totalTimelineDurationMs - 200L).coerceAtLeast(0L)
            prev.copy(
                pipTracks = prev.pipTracks.map { pip ->
                    if (pip.id == trackId) {
                        pip.copy(timelineStartMs = newStartMs.coerceIn(0L, maxStart))
                    } else {
                        pip
                    }
                }
            )
        }
    }

    fun updateTransform(newZoom: Float, newPan: Offset) {
        val safeZoom = if (newZoom.isFinite()) newZoom else 1f
        val clampedZoom = safeZoom.coerceIn(0.2f, 20f)
        _uiState.update { state ->
            val (cx, cy) = clampObjectPan(newPan.x, newPan.y, state.cropRect, clampedZoom)
            state.copy(
                zoom = clampedZoom,
                panOffset = Offset(cx, cy)
            )
        }
    }

    fun updatePan(newPan: Offset) {
        _uiState.update { state ->
            val (cx, cy) = clampObjectPan(newPan.x, newPan.y, state.cropRect, state.zoom)
            state.copy(panOffset = Offset(cx, cy))
        }
    }

    fun updateCropRect(newCrop: NormalizedCropRect) {
        _uiState.update { state ->
            val minSpan = 0.0001f
            val l = newCrop.left.coerceIn(0f, 1f - minSpan)
            val t = newCrop.top.coerceIn(0f, 1f - minSpan)
            val sanitized = NormalizedCropRect(
                left = l,
                top = t,
                right = newCrop.right.coerceIn(l + minSpan, 1f),
                bottom = newCrop.bottom.coerceIn(t + minSpan, 1f)
            )
            if (state.selectedTrackId == MAIN_TRACK_ID) {
                val (cx, cy) = clampObjectPan(state.panOffset.x, state.panOffset.y, sanitized, state.zoom)
                state.copy(
                    cropRect = sanitized,
                    panOffset = Offset(cx, cy)
                ).withHistoryFlags()
            } else {
                state.copy(
                    pipTracks = state.pipTracks.map { pip ->
                        if (pip.id == state.selectedTrackId) pip.copy(cropRect = sanitized) else pip
                    }
                )
            }
        }
    }

    /**
     * Automatically updates the Free-aspect crop box (used by Caption Tool after speech
     * generation or word/row layout changes to remove empty top/bottom canvas space).
     */
    fun applyAutoFreeCropRect(newCrop: NormalizedCropRect) {
        _uiState.update { state ->
            if (state.media == null) return@update state
            val minSpan = 0.04f
            val l = newCrop.left.coerceIn(0f, 1f - minSpan)
            val t = newCrop.top.coerceIn(0f, 1f - minSpan)
            val sanitized = NormalizedCropRect(
                left = l,
                top = t,
                right = newCrop.right.coerceIn(l + minSpan, 1f),
                bottom = newCrop.bottom.coerceIn(t + minSpan, 1f)
            )
            val (cx, cy) = clampObjectPan(0f, 0f, sanitized, state.zoom)
            state.copy(
                aspectRatio = CropAspectRatio.FREE,
                cropRect = sanitized,
                panOffset = Offset(cx, cy),
                customAspectError = null
            ).withHistoryFlags().withDynamicSupport()
        }
        persistCurrentProjectAsync()
    }

    fun selectAspectRatio(ratio: CropAspectRatio) {
        val stateBefore = _uiState.value
        val activePip = stateBefore.selectedPipTrack
        val info = activePip?.media ?: stateBefore.media ?: return

        if (activePip != null) {
            val targetRatio = when (ratio) {
                CropAspectRatio.CUSTOM -> {
                    val w = activePip.customAspectWidth.toFloatOrNull()
                    val h = activePip.customAspectHeight.toFloatOrNull()
                    if (w != null && h != null && w > 0f && h > 0f) w / h else 1f
                }
                CropAspectRatio.FREE -> null
                else -> ratio.ratio
            }
            val centered = if (targetRatio == null) {
                activePip.cropRect
            } else {
                computeCenteredCropRect(info.displayWidth, info.displayHeight, targetRatio)
            }
            _uiState.update { prev ->
                prev.copy(
                    customAspectError = null,
                    pipTracks = prev.pipTracks.map { pip ->
                        if (pip.id == activePip.id) {
                            pip.copy(aspectRatio = ratio, cropRect = centered)
                        } else pip
                    }
                ).withDynamicSupport()
            }
            return
        }

        val prevSnap = stateBefore.toSnapshot()
        if (ratio == CropAspectRatio.CUSTOM) {
            val parsedW = stateBefore.customAspectWidth.toFloatOrNull()
            val parsedH = stateBefore.customAspectHeight.toFloatOrNull()
            val targetRatio = if (parsedW != null && parsedH != null && parsedW > 0f && parsedH > 0f) {
                parsedW / parsedH
            } else {
                1f
            }
            val centered = computeCenteredCropRect(info.displayWidth, info.displayHeight, targetRatio)
            val (cx, cy) = clampObjectPan(stateBefore.panOffset.x, stateBefore.panOffset.y, centered, stateBefore.zoom)
            val nextState = stateBefore.copy(
                aspectRatio = CropAspectRatio.CUSTOM,
                cropRect = centered,
                panOffset = Offset(cx, cy),
                customAspectError = null
            )
            pushHistory(prevSnap, nextState.toSnapshot())
            _uiState.value = nextState.withHistoryFlags().withDynamicSupport()
            persistCurrentProjectAsync()
            return
        }

        val centered = if (ratio == CropAspectRatio.FREE) {
            stateBefore.cropRect
        } else {
            computeCenteredCropRect(info.displayWidth, info.displayHeight, ratio.ratio!!)
        }

        val (cx, cy) = clampObjectPan(stateBefore.panOffset.x, stateBefore.panOffset.y, centered, stateBefore.zoom)
        val nextState = stateBefore.copy(
            aspectRatio = ratio,
            cropRect = centered,
            panOffset = Offset(cx, cy),
            customAspectError = null
        )
        pushHistory(prevSnap, nextState.toSnapshot())
        _uiState.value = nextState.withHistoryFlags().withDynamicSupport()
        persistCurrentProjectAsync()
    }

    fun updateCustomAspectRatio(widthStr: String, heightStr: String) {
        val stateBefore = _uiState.value
        val cleanW = widthStr.filter { it.isDigit() || it == '.' }
        val cleanH = heightStr.filter { it.isDigit() || it == '.' }
        val wVal = cleanW.toFloatOrNull()
        val hVal = cleanH.toFloatOrNull()
        val activePip = stateBefore.selectedPipTrack
        val info = activePip?.media ?: stateBefore.media

        if (wVal == null || hVal == null || wVal <= 0f || hVal <= 0f) {
            _uiState.update { prev ->
                if (activePip != null) {
                    prev.copy(
                        customAspectError = "Enter positive ratio numbers",
                        pipTracks = prev.pipTracks.map { pip ->
                            if (pip.id == activePip.id) {
                                pip.copy(
                                    aspectRatio = CropAspectRatio.CUSTOM,
                                    customAspectWidth = cleanW,
                                    customAspectHeight = cleanH
                                )
                            } else pip
                        }
                    ).withDynamicSupport()
                } else {
                    prev.copy(
                        aspectRatio = CropAspectRatio.CUSTOM,
                        customAspectWidth = cleanW,
                        customAspectHeight = cleanH,
                        customAspectError = "Enter positive ratio numbers"
                    ).withDynamicSupport()
                }
            }
            return
        }

        val targetRatio = (wVal / hVal).coerceIn(0.05f, 20f)
        val centered = if (info != null) {
            computeCenteredCropRect(info.displayWidth, info.displayHeight, targetRatio)
        } else {
            NormalizedCropRect()
        }

        if (activePip != null) {
            _uiState.update { prev ->
                prev.copy(
                    customAspectError = null,
                    pipTracks = prev.pipTracks.map { pip ->
                        if (pip.id == activePip.id) {
                            pip.copy(
                                aspectRatio = CropAspectRatio.CUSTOM,
                                customAspectWidth = cleanW,
                                customAspectHeight = cleanH,
                                cropRect = centered
                            )
                        } else pip
                    }
                ).withDynamicSupport()
            }
            return
        }

        val prevSnap = stateBefore.toSnapshot()
        val (cx, cy) = clampObjectPan(stateBefore.panOffset.x, stateBefore.panOffset.y, centered, stateBefore.zoom)
        val nextState = stateBefore.copy(
            aspectRatio = CropAspectRatio.CUSTOM,
            customAspectWidth = cleanW,
            customAspectHeight = cleanH,
            customAspectError = null,
            cropRect = centered,
            panOffset = Offset(cx, cy)
        )
        pushHistory(prevSnap, nextState.toSnapshot())
        _uiState.value = nextState.withHistoryFlags().withDynamicSupport()
        persistCurrentProjectAsync()
    }

    fun selectBitrateMode(mode: VideoBitrateMode) {
        _uiState.update {
            it.copy(bitrateMode = mode).withDynamicSupport()
        }
        persistCurrentProjectAsync()
    }

    fun setManualCustomBitrate(mbps: Float) {
        val clamped = mbps.coerceIn(0f, 50f)
        _uiState.update {
            it.copy(
                bitrateMode = VideoBitrateMode.CUSTOM,
                customBitrateMbps = clamped
            ).withDynamicSupport()
        }
        persistCurrentProjectAsync()
    }

    fun selectImageFormat(option: ImageExportFormatOption) {
        _uiState.update { it.copy(selectedImageFormat = option) }
        persistCurrentProjectAsync()
    }

    fun selectVideoFormat(option: VideoExportFormatOption) {
        val media = _uiState.value.media
        viewModelScope.launch {
            val effectiveContainer = if (option.supportInfo.isSupported) {
                option.container
            } else {
                media?.videoExportOptions?.firstOrNull { it.supportInfo.isSupported }?.container
                    ?: com.example.framescope.crop.VideoContainerFormat.MP4
            }
            val support = withContext(Dispatchers.Default) {
                CropMediaInspector.inspectVideoPipelineSupport(
                    sourceVideoMime = media?.sourceVideoMime,
                    container = effectiveContainer
                )
            }
            _uiState.update {
                it.copy(
                    selectedVideoFormat = option,
                    pipelineSupport = support
                ).withDynamicSupport()
            }
            persistCurrentProjectAsync()
        }
    }

    fun startExport() {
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
                            isVideoPlaying = false,
                            highlightedExportJobId = existingJob.jobId,
                            message = "Export is still processing ($pct%) — not completed yet. Make a change to start a new export."
                        )
                    }
                    return
                }
                CropExportJobStatus.COMPLETED -> {
                    _uiState.update {
                        it.copy(
                            isVideoPlaying = false,
                            highlightedExportJobId = existingJob.jobId,
                            message = "Already completed (100%). Make a change before exporting to start a new export."
                        )
                    }
                    return
                }
                CropExportJobStatus.FAILED -> Unit
            }
        }

        if (state.isMatchingPersistedExportCompleted) {
            _uiState.update {
                it.copy(
                    isVideoPlaying = false,
                    message = "Already completed (100%). Make a change before exporting to start a new export."
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                isVideoPlaying = false,
                highlightedExportJobId = null,
                message = null
            )
        }

        if (record != null) {
            viewModelScope.launch {
                projectsRepository.upsertProject(record)
            }
        }

        val pipSpecs = state.pipTracks.map { pip ->
            PipExportSpec(
                id = pip.id,
                uri = pip.media.uri,
                mediaType = pip.media.mediaType,
                displayWidth = pip.media.displayWidth,
                displayHeight = pip.media.displayHeight,
                timelineStartMs = pip.timelineStartMs,
                segments = pip.segments,
                boxCenterX = pip.boxCenterX,
                boxCenterY = pip.boxCenterY,
                boxWidthFraction = pip.boxWidthFraction,
                cropRect = pip.cropRect,
                volume = pip.volume,
                opacity = pip.opacity
            )
        }

        val request = CropWorkspaceExportRequest(
            media = media,
            cropRect = state.effectiveCropRect,
            imageFormat = state.selectedImageFormat,
            videoFormat = state.selectedVideoFormat,
            formatLabel = formatLabel,
            outputWidth = state.outputWidth,
            outputHeight = state.outputHeight,
            trimStartMs = state.trimStartMs,
            trimEndMs = state.trimEndMs,
            projectRecord = record,
            mainSegments = if (media.mediaType == CropMediaType.VIDEO) state.mainSegments else emptyList(),
            mainVolume = state.videoVolume,
            pipOverlays = pipSpecs,
            timelinePositionMs = state.currentVideoPositionMs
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
        val current = _uiState.value
        val info = current.media ?: return
        pendingGestureStartSnapshot = null

        val prevSnap = current.toSnapshot()
        if (!job.hasSavedEditSnapshot) {
            val matchedImageFormat = if (info.mediaType == CropMediaType.IMAGE) {
                info.imageExportOptions.firstOrNull {
                    it.label == (job.selectedFormatLabel ?: job.formatLabel)
                } ?: current.selectedImageFormat
            } else {
                current.selectedImageFormat
            }
            _uiState.update { state ->
                state.copy(
                    isPreviewMode = false,
                    isVideoPlaying = false,
                    isZoomEnabled = false,
                    selectedImageFormat = matchedImageFormat,
                    highlightedExportJobId = job.jobId,
                    message = "Restored export (${job.formatLabel}) to editor."
                ).withDynamicSupport()
            }
            persistCurrentProjectAsync()
            return
        }

        val safeLeft = job.cropLeft.coerceIn(0f, 0.9999f)
        val safeTop = job.cropTop.coerceIn(0f, 0.9999f)
        val restoredCrop = NormalizedCropRect(
            left = safeLeft,
            top = safeTop,
            right = job.cropRight.coerceIn(safeLeft + 0.0001f, 1f),
            bottom = job.cropBottom.coerceIn(safeTop + 0.0001f, 1f)
        )
        val restoredAspect = runCatching {
            CropAspectRatio.valueOf(job.aspectRatioName)
        }.getOrDefault(CropAspectRatio.FREE)
        val restoredCanvasMode = runCatching {
            CanvasAspectMode.valueOf(job.canvasAspectModeName)
        }.getOrDefault(CanvasAspectMode.ORIGINAL)
        val restoredTrimStart = if (info.mediaType == CropMediaType.VIDEO) {
            job.trimStartMs.coerceIn(0L, info.durationMs)
        } else {
            0L
        }
        val restoredTrimEnd = if (info.mediaType == CropMediaType.VIDEO) {
            if (job.trimEndMs > restoredTrimStart) {
                job.trimEndMs.coerceAtMost(info.durationMs)
            } else {
                info.durationMs
            }
        } else {
            0L
        }
        val restoredBitrateMode = runCatching {
            VideoBitrateMode.valueOf(job.bitrateModeName)
        }.getOrDefault(VideoBitrateMode.ORIGINAL_PRESERVATION)

        val formatTarget = job.selectedFormatLabel ?: job.formatLabel
        val restoredImageFormat = if (info.mediaType == CropMediaType.IMAGE) {
            info.imageExportOptions.firstOrNull { it.label == formatTarget }
                ?: current.selectedImageFormat
                ?: info.imageExportOptions.firstOrNull()
        } else {
            current.selectedImageFormat
        }
        val restoredVideoFormat = if (info.mediaType == CropMediaType.VIDEO) {
            info.videoExportOptions.firstOrNull { it.label == formatTarget }
                ?: current.selectedVideoFormat
                ?: info.videoExportOptions.firstOrNull()
        } else {
            current.selectedVideoFormat
        }

        val restoredZoom = job.objectZoom.coerceIn(0.2f, 20f)
        val (restoredPanX, restoredPanY) = clampObjectPan(
            job.objectPanX,
            job.objectPanY,
            restoredCrop,
            restoredZoom
        )

        val nextSnap = CropEditSnapshot(
            cropRect = restoredCrop,
            aspectRatio = restoredAspect,
            customAspectWidth = job.customAspectWidth,
            customAspectHeight = job.customAspectHeight,
            zoom = restoredZoom,
            panX = restoredPanX,
            panY = restoredPanY
        )
        pushHistory(prevSnap, nextSnap)

        _uiState.update { state ->
            state.copy(
                cropRect = restoredCrop,
                zoom = restoredZoom,
                panOffset = Offset(restoredPanX, restoredPanY),
                isZoomEnabled = false,
                isPreviewMode = false,
                canvasAspectMode = restoredCanvasMode,
                showCanvasOptions = false,
                customCanvasWidth = job.customCanvasWidth,
                customCanvasHeight = job.customCanvasHeight,
                aspectRatio = restoredAspect,
                customAspectWidth = job.customAspectWidth,
                customAspectHeight = job.customAspectHeight,
                customAspectError = null,
                isVideoPlaying = false,
                trimStartMs = restoredTrimStart,
                trimEndMs = restoredTrimEnd,
                currentVideoPositionMs = restoredTrimStart,
                seekRequestMs = if (info.mediaType == CropMediaType.VIDEO) restoredTrimStart else null,
                bitrateMode = restoredBitrateMode,
                customBitrateMbps = job.customBitrateMbps,
                selectedImageFormat = restoredImageFormat,
                selectedVideoFormat = restoredVideoFormat,
                highlightedExportJobId = job.jobId,
                message = "Loaded settings from export (${job.formatLabel}) — ready to edit."
            ).withHistoryFlags().withDynamicSupport()
        }
        persistCurrentProjectAsync()
    }

    fun isExportJobAvailable(job: CropExportJob): Boolean {
        val hasLocalExport = !job.outputPath.isNullOrBlank() && File(job.outputPath).let { it.exists() && it.length() > 0L }
        val hasGalleryExport = !job.galleryUriString.isNullOrBlank() && runCatching {
            val uri = Uri.parse(job.galleryUriString)
            appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        }.getOrDefault(false)
        if (!hasLocalExport && !hasGalleryExport) {
            _uiState.update {
                it.copy(message = "Exported file is no longer available.")
            }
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
        val trimDur = if (job.mediaType == CropMediaType.VIDEO && job.trimEndMs > job.trimStartMs) {
            (job.trimEndMs - job.trimStartMs).coerceAtLeast(0L)
        } else {
            0L
        }
        return base.copy(
            mediaTypeName = job.mediaType.name,
            exportedFilePath = job.outputPath,
            exportedGalleryUriString = job.galleryUriString,
            exportedFormatLabel = job.formatLabel,
            exportedWidth = job.outputWidth,
            exportedHeight = job.outputHeight,
            exportedDurationMs = trimDur,
            exportedAtMs = completedTs,
            updatedAtMs = completedTs
        )
    }

    fun buildLivePreviewProjectRecord(): CropProjectRecord? {
        val state = _uiState.value
        val base = buildProjectRecordFromState(state) ?: return null
        val effectiveCrop = computeEffectiveSourceCropRect(
            cropRect = state.cropRect,
            zoom = state.zoom,
            panX = state.panOffset.x,
            panY = state.panOffset.y
        )
        return base.copy(
            exportedFilePath = null,
            exportedGalleryUriString = null,
            exportedFormatLabel = null,
            exportedWidth = 0,
            exportedHeight = 0,
            exportedDurationMs = 0L,
            cropLeft = effectiveCrop.left,
            cropTop = effectiveCrop.top,
            cropRight = effectiveCrop.right,
            cropBottom = effectiveCrop.bottom,
            objectZoom = 1f,
            objectPanX = 0f,
            objectPanY = 0f
        )
    }

    fun cancelShareProjectExport() {
        val activeJobId = CropExportManager.shareState.value.activeJobId
        if (!activeJobId.isNullOrBlank()) {
            cancelExportJob(activeJobId)
        }
        CropExportManager.resetShareExportState()
    }

    fun consumeShareReadyEvent() {
        CropExportManager.consumeShareReadyEvent()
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

        // If an export for this project is already running, attach Share Sheet trigger to it instead of duplicating
        val runningJob = CropExportManager.findRunningJobForProject(project.id)
        if (runningJob != null) {
            CropExportManager.attachShareToExistingJob(runningJob)
            return
        }

        // Draft project has not been exported yet: run standard export via Foreground Service + history + notification
        val job = CropExportManager.enqueueShareExport(project)
        val serviceIntent = Intent(appContext, CropExportForegroundService::class.java).apply {
            action = CropExportForegroundService.ACTION_START_SHARE_EXPORT
            putExtra(CropExportForegroundService.EXTRA_JOB_ID, job.jobId)
        }
        runCatching {
            ContextCompat.startForegroundService(appContext, serviceIntent)
        }.onFailure { err ->
            CropExportManager.removeJob(job.jobId)
            CropExportManager.resetShareExportState()
            _uiState.update {
                it.copy(message = err.message ?: "Unable to start export service.")
            }
        }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    private fun saveProjectNowAsync() {
        val record = buildProjectRecordFromState(_uiState.value) ?: return
        viewModelScope.launch {
            projectsRepository.upsertProject(record)
        }
    }

    private fun persistCurrentProjectAsync() {
        val record = buildProjectRecordFromState(_uiState.value) ?: return
        persistProjectJob?.cancel()
        persistProjectJob = viewModelScope.launch {
            kotlinx.coroutines.delay(180L)
            projectsRepository.upsertProject(record)
            _uiState.update { s ->
                val updated = s.recentProjects.toMutableList()
                val idx = updated.indexOfFirst { it.id == record.id }
                if (idx >= 0) {
                    updated[idx] = record
                } else {
                    updated.add(0, record)
                }
                s.copy(recentProjects = updated.sortedByDescending { it.updatedAtMs })
            }
        }
    }

    private fun buildProjectRecordFromState(state: CropToolUiState): CropProjectRecord? {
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
            cropLeft = state.cropRect.left,
            cropTop = state.cropRect.top,
            cropRight = state.cropRect.right,
            cropBottom = state.cropRect.bottom,
            aspectRatioName = state.aspectRatio.name,
            customAspectWidth = state.customAspectWidth,
            customAspectHeight = state.customAspectHeight,
            canvasAspectModeName = state.canvasAspectMode.name,
            customCanvasWidth = state.customCanvasWidth,
            customCanvasHeight = state.customCanvasHeight,
            trimStartMs = state.trimStartMs,
            trimEndMs = state.trimEndMs,
            bitrateModeName = state.bitrateMode.name,
            customBitrateMbps = state.customBitrateMbps,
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
            objectZoom = state.zoom,
            objectPanX = state.panOffset.x,
            objectPanY = state.panOffset.y
        )
    }

    private fun computeCenteredCropRect(
        dispW: Int,
        dispH: Int,
        targetRatio: Float
    ): NormalizedCropRect {
        val srcRatio = dispW.toFloat() / dispH.toFloat().coerceAtLeast(1f)
        val (wFrac, hFrac) = if (targetRatio >= srcRatio) {
            1f to (srcRatio / targetRatio).coerceIn(0.05f, 1f)
        } else {
            (targetRatio / srcRatio).coerceIn(0.05f, 1f) to 1f
        }
        val left = (1f - wFrac) / 2f
        val top = (1f - hFrac) / 2f
        return NormalizedCropRect(
            left = left,
            top = top,
            right = left + wFrac,
            bottom = top + hFrac
        )
    }

    /**
     * Replaces the active workspace media with a processed file (photo PNG or video MP4)
     * so the result renders directly inside the top Crop Mode preview canvas and exports
     * seamlessly through the existing Export button.
     */
    fun applyProcessedMedia(
        processedFile: File,
        overridePreviewBitmap: Bitmap? = null
    ) {
        viewModelScope.launch {
            val newUri = Uri.fromFile(processedFile)
            val inspected = CropMediaInspector.inspect(appContext, newUri).getOrNull() ?: return@launch
            val nextPreview = if (inspected.mediaType == CropMediaType.IMAGE) {
                overridePreviewBitmap ?: ImageCropProcessor.loadPreviewBitmap(appContext, inspected)
            } else {
                null
            }
            val oldBitmap = _uiState.value.previewBitmap
            _uiState.update { prev ->
                val hasTransparency = inspected.mediaType == CropMediaType.IMAGE &&
                    (nextPreview?.hasAlpha() == true)
                val keptImageFormat = if (hasTransparency) {
                    inspected.imageExportOptions.firstOrNull {
                        it.label.equals("PNG", ignoreCase = true)
                    } ?: prev.selectedImageFormat?.let { current ->
                        inspected.imageExportOptions.firstOrNull { it.label == current.label }
                    } ?: inspected.imageExportOptions.firstOrNull()
                } else {
                    prev.selectedImageFormat?.let { current ->
                        inspected.imageExportOptions.firstOrNull { it.label == current.label }
                    } ?: inspected.imageExportOptions.firstOrNull()
                }
                val keptVideoFormat = prev.selectedVideoFormat?.let { current ->
                    inspected.videoExportOptions.firstOrNull { it.label == current.label }
                } ?: inspected.videoExportOptions.firstOrNull { it.isOriginal && it.supportInfo.isSupported }
                    ?: inspected.videoExportOptions.firstOrNull()
                prev.copy(
                    media = inspected,
                    previewBitmap = nextPreview,
                    currentSourceUriString = newUri.toString(),
                    currentLocalCopyPath = processedFile.absolutePath,
                    isVideoPlaying = false,
                    currentVideoPositionMs = 0L,
                    seekRequestMs = 0L,
                    trimStartMs = prev.trimStartMs.coerceIn(0L, inspected.durationMs),
                    trimEndMs = if (inspected.mediaType == CropMediaType.VIDEO) {
                        prev.trimEndMs.coerceIn(1L, inspected.durationMs)
                    } else {
                        inspected.durationMs
                    },
                    selectedImageFormat = keptImageFormat,
                    selectedVideoFormat = keptVideoFormat,
                    persistedExportedSignature = null
                ).withDynamicSupport()
            }
            if (oldBitmap != null && oldBitmap !== nextPreview && !oldBitmap.isRecycled) {
                runCatching { oldBitmap.recycle() }
            }
        }
    }

    override fun onCleared() {
        runCatching { _uiState.value.previewBitmap?.recycle() }
        recycleMediaThumbnails(_uiState.value)
        _uiState.value.projectThumbnails.values.forEach { bmp ->
            runCatching { bmp.recycle() }
        }
        super.onCleared()
    }

    class Factory(private val appContext: Context) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return CropToolViewModel(appContext.applicationContext) as T
        }
    }

    private companion object {
        const val MAX_HISTORY_ENTRIES = 60
    }
}
