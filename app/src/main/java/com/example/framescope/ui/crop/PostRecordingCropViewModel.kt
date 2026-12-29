package com.example.framescope.ui.crop

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.framescope.crop.CropAspectRatio
import com.example.framescope.crop.CropExportState
import com.example.framescope.crop.CropMediaInspector
import com.example.framescope.crop.CropMediaType
import com.example.framescope.crop.CropProjectRecord
import com.example.framescope.crop.ImportedMediaInfo
import com.example.framescope.crop.NormalizedCropRect
import com.example.framescope.crop.VideoContainerFormat
import com.example.framescope.crop.VideoCropProcessor
import com.example.framescope.crop.VideoExportFormatOption
import com.example.framescope.data.RecordingsRepository
import com.example.framescope.encoding.EncodingForegroundService
import com.example.framescope.encoding.RecordingSessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

sealed interface PostRecordingSaveState {
    data object Idle : PostRecordingSaveState
    data class Saving(val progress: Float, val statusText: String) : PostRecordingSaveState
    data class Saved(val outputPath: String) : PostRecordingSaveState
    data class Error(val message: String) : PostRecordingSaveState
}

data class PostRecordingCropUiState(
    val isLoading: Boolean = true,
    val media: ImportedMediaInfo? = null,
    val loadError: String? = null,
    val cropRect: NormalizedCropRect = NormalizedCropRect(0f, 0f, 1f, 1f),
    val aspectRatio: CropAspectRatio = CropAspectRatio.FREE,
    val customAspectWidth: String = "4",
    val customAspectHeight: String = "3",
    val customAspectError: String? = null,
    val outputWidth: Int = 0,
    val outputHeight: Int = 0,
    val isPlaying: Boolean = true,
    val videoVolume: Float = 1f,
    val currentVideoPositionMs: Long = 0L,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 0L,
    val seekRequestMs: Long? = null,
    val isTimelineScrubbing: Boolean = false,
    val saveState: PostRecordingSaveState = PostRecordingSaveState.Idle
) {
    val activeAspectRatioValue: Float?
        get() = when (aspectRatio) {
            CropAspectRatio.FREE -> null
            CropAspectRatio.CUSTOM -> {
                val w = customAspectWidth.toFloatOrNull()
                val h = customAspectHeight.toFloatOrNull()
                if (w != null && h != null && w > 0f && h > 0f) {
                    (w / h).coerceIn(0.05f, 20f)
                } else {
                    null
                }
            }
            else -> aspectRatio.ratio
        }

    val canSave: Boolean
        get() = !isLoading &&
            media != null &&
            saveState !is PostRecordingSaveState.Saving &&
            saveState !is PostRecordingSaveState.Saved
}

class PostRecordingCropViewModel(
    private val appContext: Context,
    private val recordingsRepository: RecordingsRepository,
    val sessionId: String,
    private val recordingUriString: String,
    private val originalFilePath: String
) : ViewModel() {

    private val saveInFlight = AtomicBoolean(false)

    private val _uiState = MutableStateFlow(PostRecordingCropUiState())
    val uiState: StateFlow<PostRecordingCropUiState> = _uiState.asStateFlow()

    init {
        EncodingForegroundService.cancelCropReadyNotification(appContext)
        loadRecording()
    }

    private fun loadRecording() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, loadError = null) }

            val candidateUri = resolveInspectionUri()
            var result = CropMediaInspector.inspect(appContext, candidateUri)
            if (result.isFailure && originalFilePath.isNotBlank()) {
                val file = File(originalFilePath)
                if (file.exists() && file.length() > 0L) {
                    result = CropMediaInspector.inspect(appContext, Uri.fromFile(file))
                }
            }

            result.fold(
                onSuccess = { info ->
                    val (outW, outH) = computeEvenOutputDimensions(info, NormalizedCropRect(0f, 0f, 1f, 1f))
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            media = info,
                            loadError = null,
                            cropRect = NormalizedCropRect(0f, 0f, 1f, 1f),
                            aspectRatio = CropAspectRatio.FREE,
                            customAspectError = null,
                            outputWidth = outW,
                            outputHeight = outH,
                            currentVideoPositionMs = 0L,
                            trimStartMs = 0L,
                            trimEndMs = info.durationMs.coerceAtLeast(0L),
                            seekRequestMs = null,
                            isTimelineScrubbing = false
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            loadError = err.message ?: "Unable to load recorded video."
                        )
                    }
                }
            )
        }
    }

    private fun resolveInspectionUri(): Uri {
        if (originalFilePath.isNotBlank()) {
            val originalFile = File(originalFilePath)
            if (originalFile.exists() && originalFile.length() > 0L) {
                return Uri.fromFile(originalFile)
            }
        }
        return Uri.parse(recordingUriString)
    }

    fun onCropChanged(newRect: NormalizedCropRect) {
        val current = _uiState.value
        if (current.saveState is PostRecordingSaveState.Saving || current.saveState is PostRecordingSaveState.Saved) {
            return
        }
        val safeRect = NormalizedCropRect(
            left = newRect.left.coerceIn(0f, 0.96f),
            top = newRect.top.coerceIn(0f, 0.96f),
            right = newRect.right.coerceIn(0.04f, 1f),
            bottom = newRect.bottom.coerceIn(0.04f, 1f)
        )
        val media = current.media
        val (outW, outH) = if (media != null) {
            computeEvenOutputDimensions(media, safeRect)
        } else {
            0 to 0
        }
        _uiState.update {
            it.copy(
                cropRect = safeRect,
                outputWidth = outW,
                outputHeight = outH,
                saveState = if (it.saveState is PostRecordingSaveState.Error) {
                    PostRecordingSaveState.Idle
                } else {
                    it.saveState
                }
            )
        }
    }

    fun selectAspectRatio(ratio: CropAspectRatio) {
        val stateBefore = _uiState.value
        val info = stateBefore.media ?: return
        if (stateBefore.saveState is PostRecordingSaveState.Saving || stateBefore.saveState is PostRecordingSaveState.Saved) {
            return
        }

        val targetRatio = when (ratio) {
            CropAspectRatio.FREE -> null
            CropAspectRatio.CUSTOM -> {
                val parsedW = stateBefore.customAspectWidth.toFloatOrNull()
                val parsedH = stateBefore.customAspectHeight.toFloatOrNull()
                if (parsedW != null && parsedH != null && parsedW > 0f && parsedH > 0f) {
                    (parsedW / parsedH).coerceIn(0.05f, 20f)
                } else {
                    1f
                }
            }
            else -> ratio.ratio
        }

        val nextRect = if (targetRatio == null) {
            stateBefore.cropRect
        } else {
            computeCenteredCropRect(info.displayWidth, info.displayHeight, targetRatio)
        }
        val (outW, outH) = computeEvenOutputDimensions(info, nextRect)
        _uiState.update {
            it.copy(
                aspectRatio = ratio,
                cropRect = nextRect,
                outputWidth = outW,
                outputHeight = outH,
                customAspectError = null
            )
        }
    }

    fun updateCustomAspectRatio(widthStr: String, heightStr: String) {
        val stateBefore = _uiState.value
        val cleanW = widthStr.filter { it.isDigit() || it == '.' }
        val cleanH = heightStr.filter { it.isDigit() || it == '.' }
        val wVal = cleanW.toFloatOrNull()
        val hVal = cleanH.toFloatOrNull()
        val info = stateBefore.media

        if (wVal == null || hVal == null || wVal <= 0f || hVal <= 0f) {
            _uiState.update {
                it.copy(
                    aspectRatio = CropAspectRatio.CUSTOM,
                    customAspectWidth = cleanW,
                    customAspectHeight = cleanH,
                    customAspectError = "Enter positive ratio numbers"
                )
            }
            return
        }

        val targetRatio = (wVal / hVal).coerceIn(0.05f, 20f)
        val centered = if (info != null) {
            computeCenteredCropRect(info.displayWidth, info.displayHeight, targetRatio)
        } else {
            NormalizedCropRect()
        }
        val (outW, outH) = if (info != null) {
            computeEvenOutputDimensions(info, centered)
        } else {
            0 to 0
        }
        _uiState.update {
            it.copy(
                aspectRatio = CropAspectRatio.CUSTOM,
                customAspectWidth = cleanW,
                customAspectHeight = cleanH,
                customAspectError = null,
                cropRect = centered,
                outputWidth = outW,
                outputHeight = outH
            )
        }
    }

    fun toggleVideoPlayPause() {
        _uiState.update { state ->
            val info = state.media ?: return@update state
            if (info.mediaType != CropMediaType.VIDEO) return@update state
            val nextPlay = !state.isPlaying
            val totalDur = info.durationMs.coerceAtLeast(0L)
            val curPos = state.currentVideoPositionMs
            val trimStart = state.trimStartMs.coerceIn(0L, totalDur)
            val trimEnd = if (state.trimEndMs > trimStart) state.trimEndMs.coerceAtMost(totalDur) else totalDur
            val resetPos = if (nextPlay && (curPos < trimStart || (trimEnd > trimStart && curPos >= trimEnd - 40L))) {
                trimStart
            } else {
                curPos
            }
            val seekTarget = if (nextPlay && resetPos != curPos) resetPos else null
            state.copy(
                isPlaying = nextPlay,
                isTimelineScrubbing = false,
                currentVideoPositionMs = resetPos,
                seekRequestMs = seekTarget ?: state.seekRequestMs
            )
        }
    }

    fun setVideoPlaying(playing: Boolean) {
        _uiState.update { it.copy(isPlaying = playing) }
    }

    fun setVideoVolume(volume: Float) {
        _uiState.update { it.copy(videoVolume = volume.coerceIn(0f, 1f)) }
    }

    fun updateVideoPosition(positionMs: Long) {
        val info = _uiState.value.media ?: return
        val maxDur = info.durationMs.coerceAtLeast(0L)
        _uiState.update {
            it.copy(currentVideoPositionMs = positionMs.coerceIn(0L, maxDur))
        }
    }

    fun beginTimelineScrub() {
        _uiState.update {
            it.copy(
                isPlaying = false,
                isTimelineScrubbing = true
            )
        }
    }

    fun scrubTimelineTo(positionMs: Long) {
        val info = _uiState.value.media ?: return
        val maxDur = info.durationMs.coerceAtLeast(1L)
        val clamped = positionMs.coerceIn(0L, maxDur)
        _uiState.update {
            it.copy(
                isPlaying = false,
                isTimelineScrubbing = true,
                currentVideoPositionMs = clamped,
                seekRequestMs = clamped
            )
        }
    }

    fun endTimelineScrub() {
        _uiState.update { state ->
            state.copy(
                isTimelineScrubbing = false,
                seekRequestMs = state.currentVideoPositionMs
            )
        }
    }

    fun seekVideo(positionMs: Long, autoPlay: Boolean) {
        val info = _uiState.value.media ?: return
        val maxDur = info.durationMs.coerceAtLeast(0L)
        val clamped = positionMs.coerceIn(0L, maxDur)
        _uiState.update { state ->
            state.copy(
                currentVideoPositionMs = clamped,
                seekRequestMs = clamped,
                isPlaying = if (autoPlay) true else state.isPlaying
            )
        }
    }

    fun updateTrimRange(startMs: Long, endMs: Long) {
        val info = _uiState.value.media ?: return
        val duration = info.durationMs
        if (duration <= 0L) return
        val minSpan = minOf(500L, duration)
        val clampedStart = startMs.coerceIn(0L, (duration - minSpan).coerceAtLeast(0L))
        val clampedEnd = endMs.coerceIn((clampedStart + minSpan).coerceAtMost(duration), duration)
        _uiState.update {
            it.copy(
                trimStartMs = clampedStart,
                trimEndMs = clampedEnd
            )
        }
    }

    fun clearSeekRequest() {
        _uiState.update { it.copy(seekRequestMs = null) }
    }

    fun buildLivePreviewProjectRecord(): CropProjectRecord? {
        val state = _uiState.value
        val media = state.media ?: return null
        val uriString = if (originalFilePath.isNotBlank()) {
            val file = File(originalFilePath)
            if (file.exists() && file.length() > 0L) {
                Uri.fromFile(file).toString()
            } else {
                recordingUriString
            }
        } else {
            recordingUriString
        }
        return CropProjectRecord(
            id = "post_crop_preview_$sessionId",
            title = media.displayName.ifBlank { "Recording" },
            mediaTypeName = CropMediaType.VIDEO.name,
            sourceUriString = uriString,
            localCopyPath = originalFilePath.takeIf { it.isNotBlank() },
            cropLeft = state.cropRect.left,
            cropTop = state.cropRect.top,
            cropRight = state.cropRect.right,
            cropBottom = state.cropRect.bottom,
            aspectRatioName = state.aspectRatio.name,
            customAspectWidth = state.customAspectWidth,
            customAspectHeight = state.customAspectHeight,
            trimStartMs = state.trimStartMs,
            trimEndMs = if (state.trimEndMs > state.trimStartMs) state.trimEndMs else media.durationMs,
            outputWidth = state.outputWidth,
            outputHeight = state.outputHeight,
            durationMs = media.durationMs,
            objectZoom = 1f,
            objectPanX = 0f,
            objectPanY = 0f
        )
    }

    fun saveCroppedRecording() {
        val current = _uiState.value
        val media = current.media ?: return
        if (!current.canSave) return
        if (!saveInFlight.compareAndSet(false, true)) return

        _uiState.update {
            it.copy(
                isPlaying = false,
                saveState = PostRecordingSaveState.Saving(0.02f, "Preparing…")
            )
        }

        viewModelScope.launch {
            var destinationFile: File? = null
            try {
                val originalFile = originalFilePath.takeIf { it.isNotBlank() }?.let { File(it) }
                val sourceBaseName = originalFile?.nameWithoutExtension
                    ?.takeIf { it.isNotBlank() }
                    ?: media.displayName.substringBeforeLast('.').ifBlank { "FrameScope" }
                destinationFile = createDistinctDestinationFile(originalFile, sourceBaseName)

                val targetBitrateBps = resolvePreservedBitrateBps(media, current.outputWidth, current.outputHeight)
                val formatOption = media.videoExportOptions.firstOrNull() ?: VideoExportFormatOption(
                    label = "MP4",
                    container = VideoContainerFormat.MP4,
                    isOriginal = true
                )
                val safeTrimStart = current.trimStartMs.coerceIn(0L, media.durationMs.coerceAtLeast(0L))
                val safeTrimEnd = if (current.trimEndMs > safeTrimStart) {
                    current.trimEndMs.coerceAtMost(media.durationMs.coerceAtLeast(safeTrimStart))
                } else {
                    media.durationMs
                }

                val result = VideoCropProcessor.exportCroppedVideo(
                    context = appContext,
                    media = media,
                    cropRect = current.cropRect,
                    formatOption = formatOption,
                    targetBitrateBps = targetBitrateBps,
                    trimStartMs = safeTrimStart,
                    trimEndMs = safeTrimEnd,
                    allowLosslessPassthrough = true,
                    mainVolume = 1f,
                    destinationFile = destinationFile,
                    highQualityMode = true,
                    onProgress = { progress, statusText ->
                        _uiState.update { state ->
                            if (state.saveState is PostRecordingSaveState.Saving) {
                                state.copy(saveState = PostRecordingSaveState.Saving(progress, statusText))
                            } else {
                                state
                            }
                        }
                    }
                )

                when (result) {
                    is CropExportState.Success -> {
                        val savedFile = File(result.outputPath)
                        if (savedFile.exists() && savedFile.length() > 0L) {
                            val outputRef = result.galleryUriString ?: savedFile.absolutePath
                            if (result.savedToGallery) {
                                withContext(Dispatchers.IO) {
                                    runCatching { savedFile.delete() }
                                }
                            }
                            EncodingForegroundService.cancelCropReadyNotification(appContext)
                            RecordingSessionManager.markCropSessionCompleted(sessionId)
                            RecordingSessionManager.markCompleted(outputRef)
                            _uiState.update {
                                it.copy(saveState = PostRecordingSaveState.Saved(outputRef))
                            }
                        } else {
                            runCatching { destinationFile.delete() }
                            saveInFlight.set(false)
                            _uiState.update {
                                it.copy(
                                    saveState = PostRecordingSaveState.Error(
                                        "Saved video file was empty. Original recording was kept."
                                    )
                                )
                            }
                        }
                    }
                    is CropExportState.Error -> {
                        runCatching { destinationFile.delete() }
                        saveInFlight.set(false)
                        _uiState.update {
                            it.copy(saveState = PostRecordingSaveState.Error(result.message))
                        }
                    }
                    CropExportState.Idle,
                    is CropExportState.Exporting -> {
                        runCatching { destinationFile.delete() }
                        saveInFlight.set(false)
                        _uiState.update {
                            it.copy(
                                saveState = PostRecordingSaveState.Error(
                                    "Crop export was interrupted. Original recording was kept."
                                )
                            )
                        }
                    }
                }
            } catch (t: Throwable) {
                runCatching { destinationFile?.delete() }
                saveInFlight.set(false)
                _uiState.update {
                    it.copy(
                        saveState = PostRecordingSaveState.Error(
                            t.message ?: "Failed to save cropped recording."
                        )
                    )
                }
            }
        }
    }

    private fun createDistinctDestinationFile(originalFile: File?, sourceBaseName: String): File {
        var candidate = recordingsRepository.createNewCropOutputFile(sourceBaseName)
        if (originalFile != null && candidate.absolutePath == originalFile.absolutePath) {
            val stamp = System.currentTimeMillis()
            candidate = File(
                recordingsRepository.getCropExportsDirectory(),
                "${sourceBaseName}_crop_$stamp.mp4"
            )
        }
        return candidate
    }

    private fun resolvePreservedBitrateBps(
        media: ImportedMediaInfo,
        outWidth: Int,
        outHeight: Int
    ): Int {
        val original = media.originalBitrateBps?.takeIf { it > 0L } ?: 0L
        val safeW = outWidth.coerceAtLeast(16).toLong()
        val safeH = outHeight.coerceAtLeast(16).toLong()
        val safeFps = media.fps.coerceAtLeast(1).toDouble()
        val isHighEfficiency = media.sourceVideoMime?.contains("hevc", ignoreCase = true) == true ||
            media.sourceVideoMime?.contains("av01", ignoreCase = true) == true ||
            media.sourceVideoMime?.contains("vp9", ignoreCase = true) == true
        // Allocate higher bits-per-pixel for crisp screen-recorded text and thin UI lines after cropping
        val bpp = if (isHighEfficiency) 0.28 else 0.38
        val fpsScale = Math.pow(safeFps / 30.0, 0.75) * 30.0
        val qualityFloorBps = (safeW.toDouble() * safeH.toDouble() * fpsScale * bpp).toLong()
        val desiredBps = maxOf(original, qualityFloorBps)
        return desiredBps.coerceIn(500_000L, 100_000_000L).toInt()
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

    private fun computeEvenOutputDimensions(
        media: ImportedMediaInfo,
        cropRect: NormalizedCropRect
    ): Pair<Int, Int> {
        val expectedW = (cropRect.widthFraction * media.displayWidth)
            .roundToInt()
            .coerceIn(1, media.displayWidth.coerceAtLeast(1))
        val expectedH = (cropRect.heightFraction * media.displayHeight)
            .roundToInt()
            .coerceIn(1, media.displayHeight.coerceAtLeast(1))
        val safeMaxW = media.displayWidth.coerceAtLeast(16)
        val safeMaxH = media.displayHeight.coerceAtLeast(16)
        val outW = (expectedW and 1.inv()).coerceIn(16.coerceAtMost(safeMaxW), safeMaxW)
        val outH = (expectedH and 1.inv()).coerceIn(16.coerceAtMost(safeMaxH), safeMaxH)
        return outW to outH
    }

    class Factory(
        private val appContext: Context,
        private val recordingsRepository: RecordingsRepository,
        private val sessionId: String,
        private val recordingUriString: String,
        private val originalFilePath: String
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return PostRecordingCropViewModel(
                appContext = appContext.applicationContext,
                recordingsRepository = recordingsRepository,
                sessionId = sessionId,
                recordingUriString = recordingUriString,
                originalFilePath = originalFilePath
            ) as T
        }
    }
}
