package com.example.framescope.ui.crop

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.framescope.crop.CropMediaType
import com.example.framescope.crop.ImportedMediaInfo
import com.example.framescope.cutout.CutoutDelegateKind
import com.example.framescope.cutout.CutoutMediaProcessor
import com.example.framescope.cutout.CutoutModelKind
import com.example.framescope.cutout.CutoutModelManager
import com.example.framescope.cutout.CutoutModelSnapshot
import com.example.framescope.cutout.CutoutRunResult
import com.example.framescope.cutout.CutoutSegmenterEngine
import com.example.framescope.cutout.CutoutSelectionMode
import com.example.framescope.cutout.CutoutVideoAlphaSupport
import com.example.framescope.cutout.FloatMask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CutoutToolUiState(
    val modelSnapshot: CutoutModelSnapshot = CutoutModelSnapshot(),
    val selectedMode: CutoutSelectionMode = CutoutSelectionMode.SELFIE_SEGMENTATION,
    val isImportingModels: Boolean = false,
    val isProcessing: Boolean = false,
    val progress: Float = 0f,
    val statusText: String = "",
    val edgeSmoothing: Float = 0.45f,
    val temporalStability: Float = 0.55f,
    val lastDelegateUsed: CutoutDelegateKind? = null,
    val previewCutoutBitmap: Bitmap? = null,
    val lastResult: CutoutRunResult? = null,
    val videoAlphaSupport: CutoutVideoAlphaSupport = CutoutVideoAlphaSupport(
        isSupported = false,
        codecLabel = "Checking…",
        containerLabel = "Checking…",
        detailMessage = ""
    ),
    val message: String? = null
)

class CutoutToolViewModel(
    private val appContext: Context
) : ViewModel() {

    private val modelManager = CutoutModelManager(appContext)
    private val _uiState = MutableStateFlow(CutoutToolUiState())
    val uiState: StateFlow<CutoutToolUiState> = _uiState.asStateFlow()

    private var activeCutoutJob: Job? = null
    private var previousVideoMask: FloatMask? = null

    init {
        viewModelScope.launch {
            val snapshot = modelManager.loadSnapshot()
            val alphaSupport = CutoutMediaProcessor.probeVideoAlphaSupport()
            _uiState.update {
                it.copy(
                    modelSnapshot = snapshot,
                    videoAlphaSupport = alphaSupport
                )
            }
        }
    }

    fun selectMode(mode: CutoutSelectionMode) {
        if (_uiState.value.selectedMode == mode) return
        previousVideoMask = null
        _uiState.update {
            it.copy(
                selectedMode = mode,
                message = null
            )
        }
    }

    fun updateEdgeSmoothing(value: Float) {
        _uiState.update { it.copy(edgeSmoothing = value.coerceIn(0f, 1f)) }
    }

    fun updateTemporalStability(value: Float) {
        _uiState.update { it.copy(temporalStability = value.coerceIn(0f, 0.92f)) }
    }

    fun importModels(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isImportingModels = true,
                    statusText = "Validating & importing models…",
                    message = null
                )
            }
            val summary = modelManager.importUris(uris)
            val missing = summary.missingAfterImport
            val feedback = buildString {
                if (summary.importedKinds.isNotEmpty()) {
                    append("Imported: ")
                    append(summary.importedKinds.joinToString(", ") { it.expectedFileName })
                }
                if (summary.errors.isNotEmpty()) {
                    if (isNotEmpty()) append("\n")
                    append(summary.errors.first())
                }
                if (missing.isEmpty() && summary.importedKinds.isNotEmpty()) {
                    append(" • All 3 models ready!")
                } else if (missing.isNotEmpty() && summary.importedKinds.isNotEmpty()) {
                    append(" • Missing: ")
                    append(missing.joinToString(", ") { it.expectedFileName })
                }
            }.ifBlank { "No matching cutout models were imported." }

            _uiState.update {
                it.copy(
                    isImportingModels = false,
                    modelSnapshot = summary.snapshot,
                    statusText = "",
                    message = feedback
                )
            }
        }
    }

    fun removeModel(kind: CutoutModelKind) {
        viewModelScope.launch {
            val updated = modelManager.removeModel(kind)
            _uiState.update {
                it.copy(
                    modelSnapshot = updated,
                    message = "Removed ${kind.expectedFileName}"
                )
            }
        }
    }

    /**
     * Starts the Cutout pipeline when the user taps the **Start** button below Export.
     * - For Images: previews transparent cutout AND exports lossless full-resolution RGBA PNG.
     * - For Videos: generates live frame cutout preview using `RunningMode.VIDEO` + temporal EMA
     *   and transparently alerts the user about Android alpha-video encoding support.
     */
    fun startCutout(media: ImportedMediaInfo, currentVideoPositionMs: Long) {
        val current = _uiState.value
        val missing = current.modelSnapshot.missingFor(current.selectedMode)
        if (missing.isNotEmpty()) {
            _uiState.update {
                it.copy(
                    message = "Import missing model(s) for ${current.selectedMode.descriptor.title}: " +
                        missing.joinToString(", ") { m -> m.expectedFileName }
                )
            }
            return
        }

        activeCutoutJob?.cancel()
        activeCutoutJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isProcessing = true,
                    progress = 0.08f,
                    statusText = "Starting ${current.selectedMode.descriptor.title}…",
                    message = null
                )
            }
            try {
                if (media.mediaType == CropMediaType.IMAGE) {
                    // Generate live transparent preview bitmap first
                    val (previewBmp, _, delegate) = CutoutMediaProcessor.generatePreviewCutout(
                        context = appContext,
                        sourceUri = media.uri,
                        isVideo = false,
                        videoPositionMs = 0L,
                        mode = current.selectedMode,
                        snapshot = current.modelSnapshot,
                        edgeSmoothing = current.edgeSmoothing,
                        temporalStability = 0f,
                        previousMask = null,
                        maxPreviewSide = 1080
                    )
                    updatePreviewBitmap(previewBmp)
                    _uiState.update {
                        it.copy(
                            lastDelegateUsed = delegate,
                            progress = 0.35f,
                            statusText = "Exporting full-resolution transparent PNG…"
                        )
                    }

                    val exportRes = CutoutMediaProcessor.processAndExportImageCutout(
                        context = appContext,
                        sourceUri = media.uri,
                        mode = current.selectedMode,
                        snapshot = current.modelSnapshot,
                        edgeSmoothing = current.edgeSmoothing
                    ) { status, prog ->
                        _uiState.update { it.copy(statusText = status, progress = prog) }
                    }

                    _uiState.update {
                        it.copy(
                            isProcessing = false,
                            progress = if (exportRes.isSuccess) 1f else 0f,
                            statusText = if (exportRes.isSuccess) {
                                "Saved transparent PNG (${exportRes.width}×${exportRes.height})"
                            } else {
                                ""
                            },
                            lastDelegateUsed = exportRes.delegateUsed ?: it.lastDelegateUsed,
                            lastResult = exportRes,
                            message = if (exportRes.isSuccess) {
                                "Transparent PNG saved to Pictures/FrameScope (${exportRes.width}×${exportRes.height})"
                            } else {
                                exportRes.errorMessage
                            }
                        )
                    }
                } else {
                    // Video: run real RunningMode.VIDEO frame preview with temporal stability
                    _uiState.update {
                        it.copy(
                            progress = 0.35f,
                            statusText = "Segmenting video frame at ${formatTimelineMs(currentVideoPositionMs)}…"
                        )
                    }
                    val (frameCutout, mask, delegate) = CutoutMediaProcessor.generatePreviewCutout(
                        context = appContext,
                        sourceUri = media.uri,
                        isVideo = true,
                        videoPositionMs = currentVideoPositionMs,
                        mode = current.selectedMode,
                        snapshot = current.modelSnapshot,
                        edgeSmoothing = current.edgeSmoothing,
                        temporalStability = current.temporalStability,
                        previousMask = previousVideoMask,
                        maxPreviewSide = 960
                    )
                    previousVideoMask = mask
                    updatePreviewBitmap(frameCutout)

                    val alphaSupport = CutoutMediaProcessor.probeVideoAlphaSupport()
                    _uiState.update {
                        it.copy(
                            isProcessing = false,
                            progress = 1f,
                            statusText = "Preview ready (${formatTimelineMs(currentVideoPositionMs)} • ${delegate.label})",
                            lastDelegateUsed = delegate,
                            videoAlphaSupport = alphaSupport,
                            message = "Frame cutout ready (${delegate.label}). Save current frame as transparent PNG below."
                        )
                    }
                }
            } catch (_: CancellationException) {
                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        progress = 0f,
                        statusText = "Cancelled"
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        progress = 0f,
                        statusText = "",
                        message = t.message ?: "Cutout processing failed."
                    )
                }
            }
        }
    }

    fun exportCurrentVideoFramePng(media: ImportedMediaInfo, currentVideoPositionMs: Long) {
        val current = _uiState.value
        val missing = current.modelSnapshot.missingFor(current.selectedMode)
        if (missing.isNotEmpty()) {
            _uiState.update {
                it.copy(message = "Missing model(s): ${missing.joinToString(", ") { m -> m.expectedFileName }}")
            }
            return
        }

        activeCutoutJob?.cancel()
        activeCutoutJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isProcessing = true,
                    progress = 0.25f,
                    statusText = "Exporting full-resolution transparent frame PNG…"
                )
            }
            val result = CutoutMediaProcessor.exportVideoFrameAsTransparentPng(
                context = appContext,
                sourceUri = media.uri,
                timestampMs = currentVideoPositionMs,
                mode = current.selectedMode,
                snapshot = current.modelSnapshot,
                edgeSmoothing = current.edgeSmoothing,
                temporalStability = current.temporalStability,
                previousMask = previousVideoMask
            )
            _uiState.update {
                it.copy(
                    isProcessing = false,
                    progress = if (result.isSuccess) 1f else 0f,
                    statusText = if (result.isSuccess) "Frame saved (${result.width}×${result.height})" else "",
                    lastResult = result,
                    lastDelegateUsed = result.delegateUsed ?: it.lastDelegateUsed,
                    message = if (result.isSuccess) {
                        "Saved transparent PNG frame to Pictures/FrameScope (${result.width}×${result.height})"
                    } else {
                        result.errorMessage
                    }
                )
            }
        }
    }

    fun attemptTransparentVideoExport(media: ImportedMediaInfo, trimStartMs: Long, trimEndMs: Long) {
        val current = _uiState.value
        viewModelScope.launch {
            val res = CutoutMediaProcessor.processAndExportVideoCutout(
                context = appContext,
                sourceUri = media.uri,
                trimStartMs = trimStartMs,
                trimEndMs = trimEndMs,
                mode = current.selectedMode,
                snapshot = current.modelSnapshot,
                edgeSmoothing = current.edgeSmoothing,
                temporalStability = current.temporalStability
            ) { status, prog ->
                _uiState.update { it.copy(statusText = status, progress = prog) }
            }
            _uiState.update {
                it.copy(
                    lastResult = res,
                    message = res.errorMessage ?: "Video cutout finished."
                )
            }
        }
    }

    fun cancelCutout() {
        activeCutoutJob?.cancel()
        activeCutoutJob = null
        _uiState.update {
            it.copy(
                isProcessing = false,
                progress = 0f,
                statusText = "Cancelled"
            )
        }
    }

    fun clearCutoutPreview() {
        previousVideoMask = null
        updatePreviewBitmap(null)
        _uiState.update {
            it.copy(
                lastResult = null,
                statusText = "",
                progress = 0f
            )
        }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    private fun updatePreviewBitmap(next: Bitmap?) {
        val prev = _uiState.value.previewCutoutBitmap
        _uiState.update { it.copy(previewCutoutBitmap = next) }
        if (prev != null && prev !== next && !prev.isRecycled) {
            prev.recycle()
        }
    }

    override fun onCleared() {
        activeCutoutJob?.cancel()
        CutoutSegmenterEngine.releaseAll()
        val prev = _uiState.value.previewCutoutBitmap
        if (prev != null && !prev.isRecycled) {
            prev.recycle()
        }
        super.onCleared()
    }

    class Factory(private val appContext: Context) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return CutoutToolViewModel(appContext.applicationContext) as T
        }
    }
}
