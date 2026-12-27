package com.example.framescope.ui.crop

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.framescope.crop.CropExportState
import com.example.framescope.crop.CropMediaInspector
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
    val outputWidth: Int = 0,
    val outputHeight: Int = 0,
    val isPlaying: Boolean = true,
    val saveState: PostRecordingSaveState = PostRecordingSaveState.Idle
) {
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
                            outputWidth = outW,
                            outputHeight = outH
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
        val originalFile = File(originalFilePath)
        if (originalFile.exists() && originalFile.length() > 0L) {
            return Uri.fromFile(originalFile)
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
                val originalFile = File(originalFilePath)
                destinationFile = createDistinctDestinationFile(originalFile)

                val targetBitrateBps = resolvePreservedBitrateBps(media, current.outputWidth, current.outputHeight)
                val formatOption = media.videoExportOptions.firstOrNull() ?: VideoExportFormatOption(
                    label = "MP4",
                    container = VideoContainerFormat.MP4,
                    isOriginal = true
                )

                val result = VideoCropProcessor.exportCroppedVideo(
                    context = appContext,
                    media = media,
                    cropRect = current.cropRect,
                    formatOption = formatOption,
                    targetBitrateBps = targetBitrateBps,
                    trimStartMs = 0L,
                    trimEndMs = media.durationMs,
                    allowLosslessPassthrough = true,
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
                            withContext(Dispatchers.IO) {
                                if (originalFile.exists() &&
                                    originalFile.absolutePath != savedFile.absolutePath
                                ) {
                                    runCatching { originalFile.delete() }
                                }
                            }
                            EncodingForegroundService.cancelCropReadyNotification(appContext)
                            RecordingSessionManager.markCropSessionCompleted(sessionId)
                            RecordingSessionManager.markCompleted(savedFile.absolutePath)
                            _uiState.update {
                                it.copy(saveState = PostRecordingSaveState.Saved(savedFile.absolutePath))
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

    private fun createDistinctDestinationFile(originalFile: File): File {
        var candidate = recordingsRepository.createNewOutputFile()
        if (candidate.absolutePath == originalFile.absolutePath) {
            val baseName = candidate.nameWithoutExtension
            candidate = File(recordingsRepository.getRecordingsDirectory(), "${baseName}_cropped.mp4")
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
