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
import com.example.framescope.cutout.CutoutModelManager
import com.example.framescope.cutout.CutoutModelSnapshot
import com.example.framescope.cutout.CutoutSegmenterEngine
import com.example.framescope.cutout.CutoutSelectionMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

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
    val message: String? = null
)

class CutoutToolViewModel(
    private val appContext: Context
) : ViewModel() {

    private val modelManager = CutoutModelManager(appContext)
    private val _uiState = MutableStateFlow(CutoutToolUiState())
    val uiState: StateFlow<CutoutToolUiState> = _uiState.asStateFlow()

    private var activeCutoutJob: Job? = null

    init {
        viewModelScope.launch {
            val snapshot = modelManager.loadSnapshot()
            _uiState.update { it.copy(modelSnapshot = snapshot) }
        }
    }

    fun selectMode(mode: CutoutSelectionMode) {
        if (_uiState.value.selectedMode == mode) return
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

    /**
     * Accepts either a `.zip` archive or expected `.tflite` model file(s).
     * Rejects any other file type immediately with "Not supported".
     */
    fun importModels(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isImportingModels = true,
                    statusText = "Importing…",
                    message = null
                )
            }
            val summary = modelManager.importUris(uris)
            val feedback = when {
                summary.importedKinds.isNotEmpty() && summary.errors.isEmpty() -> {
                    "Imported: ${summary.importedKinds.joinToString(", ") { it.expectedFileName }}"
                }
                summary.importedKinds.isNotEmpty() && summary.errors.isNotEmpty() -> {
                    "Imported: ${summary.importedKinds.joinToString(", ") { it.expectedFileName }} • ${summary.errors.first()}"
                }
                summary.errors.isNotEmpty() -> {
                    summary.errors.first()
                }
                else -> "Not supported"
            }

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

    /**
     * Processes the active photo or video directly into a workspace file and sends it
     * back to the top Crop Mode preview canvas via [onMediaProcessed].
     */
    fun startCutout(
        media: ImportedMediaInfo,
        onMediaProcessed: (File, Bitmap?) -> Unit
    ) {
        val current = _uiState.value
        val missing = current.modelSnapshot.missingFor(current.selectedMode)
        if (missing.isNotEmpty()) {
            _uiState.update {
                it.copy(
                    message = "Missing: ${missing.joinToString(", ") { m -> m.expectedFileName }}"
                )
            }
            return
        }

        activeCutoutJob?.cancel()
        activeCutoutJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isProcessing = true,
                    progress = 0.05f,
                    statusText = "Starting…",
                    message = null
                )
            }
            try {
                val result = if (media.mediaType == CropMediaType.IMAGE) {
                    CutoutMediaProcessor.processImageCutoutToFile(
                        context = appContext,
                        sourceUri = media.uri,
                        mode = current.selectedMode,
                        snapshot = current.modelSnapshot,
                        edgeSmoothing = current.edgeSmoothing
                    ) { status, prog ->
                        _uiState.update { it.copy(statusText = status, progress = prog) }
                    }
                } else {
                    CutoutMediaProcessor.processVideoCutoutToFile(
                        context = appContext,
                        media = media,
                        mode = current.selectedMode,
                        snapshot = current.modelSnapshot,
                        edgeSmoothing = current.edgeSmoothing,
                        temporalStability = current.temporalStability
                    ) { status, prog ->
                        _uiState.update { it.copy(statusText = status, progress = prog) }
                    }
                }

                val outFile = result.outputFile
                if (result.isSuccess && outFile != null && outFile.exists()) {
                    onMediaProcessed(outFile, result.previewBitmap)
                    _uiState.update {
                        it.copy(
                            isProcessing = false,
                            progress = 1f,
                            statusText = "Ready",
                            lastDelegateUsed = result.delegateUsed ?: it.lastDelegateUsed,
                            message = null
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isProcessing = false,
                            progress = 0f,
                            statusText = "",
                            message = result.errorMessage ?: "Cutout failed."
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
                        message = t.message ?: "Cutout failed."
                    )
                }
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

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    override fun onCleared() {
        activeCutoutJob?.cancel()
        CutoutSegmenterEngine.releaseAll()
        super.onCleared()
    }

    class Factory(private val appContext: Context) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return CutoutToolViewModel(appContext.applicationContext) as T
        }
    }
}
