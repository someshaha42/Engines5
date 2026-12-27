package com.example.framescope.encoding

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.LinkedHashSet

sealed interface RecordingSessionState {
    data object Idle : RecordingSessionState

    data class Recording(
        val elapsedSeconds: Long,
        val outputPath: String,
        val summaryText: String,
        val showRegionBorder: Boolean,
        val isRegionMode: Boolean,
        val isPaused: Boolean = false,
        val sessionId: String = ""
    ) : RecordingSessionState

    data object Stopping : RecordingSessionState

    data class Error(val message: String) : RecordingSessionState
}

data class PostRecordingCropRequest(
    val sessionId: String,
    val recordingUri: String,
    val filePath: String
)

object RecordingSessionManager {
    private const val MAX_TRACKED_SESSIONS = 64

    private val sessionLock = Any()
    private val completedCropSessionIds = LinkedHashSet<String>()

    private val _state = MutableStateFlow<RecordingSessionState>(RecordingSessionState.Idle)
    val state: StateFlow<RecordingSessionState> = _state.asStateFlow()

    private val _lastCompletedFile = MutableStateFlow<String?>(null)
    val lastCompletedFile: StateFlow<String?> = _lastCompletedFile.asStateFlow()

    private val _pendingCropRequest = MutableStateFlow<PostRecordingCropRequest?>(null)
    val pendingCropRequest: StateFlow<PostRecordingCropRequest?> = _pendingCropRequest.asStateFlow()

    @Volatile
    var isAppInForeground: Boolean = false
        private set

    @Volatile
    private var activeRecordingSessionId: String? = null

    fun setAppInForeground(inForeground: Boolean) {
        isAppInForeground = inForeground
    }

    fun registerActiveSession(sessionId: String) {
        synchronized(sessionLock) {
            activeRecordingSessionId = sessionId
        }
    }

    fun getActiveSessionId(): String? = synchronized(sessionLock) {
        activeRecordingSessionId
    }

    fun clearActiveSession(sessionId: String? = null) {
        synchronized(sessionLock) {
            if (sessionId == null || activeRecordingSessionId == sessionId) {
                activeRecordingSessionId = null
            }
        }
    }

    fun updateState(newState: RecordingSessionState) {
        _state.value = newState
    }

    fun markCompleted(outputPath: String) {
        _lastCompletedFile.value = outputPath
    }

    fun requestPostRecordingCrop(
        sessionId: String,
        recordingUri: String,
        filePath: String
    ): Boolean {
        if (sessionId.isBlank() || filePath.isBlank()) return false
        val file = File(filePath)
        if (!file.exists() || file.length() <= 0L) return false

        synchronized(sessionLock) {
            if (sessionId in completedCropSessionIds) return false
            val current = _pendingCropRequest.value
            if (current?.sessionId == sessionId) return false
            _pendingCropRequest.value = PostRecordingCropRequest(
                sessionId = sessionId,
                recordingUri = recordingUri.ifBlank { android.net.Uri.fromFile(file).toString() },
                filePath = filePath
            )
            return true
        }
    }

    fun onCropLaunchIntentReceived(
        sessionId: String?,
        recordingUri: String?,
        filePath: String?
    ): Boolean {
        if (sessionId.isNullOrBlank()) return false
        val resolvedPath = filePath?.takeIf { it.isNotBlank() }
            ?: recordingUri?.let { raw ->
                runCatching {
                    val parsed = android.net.Uri.parse(raw)
                    if (parsed.scheme.equals("file", ignoreCase = true)) parsed.path else null
                }.getOrNull()
            }
            ?: return false

        val resolvedUri = recordingUri?.takeIf { it.isNotBlank() }
            ?: android.net.Uri.fromFile(File(resolvedPath)).toString()

        return requestPostRecordingCrop(
            sessionId = sessionId,
            recordingUri = resolvedUri,
            filePath = resolvedPath
        )
    }

    fun markCropSessionCompleted(sessionId: String) {
        synchronized(sessionLock) {
            if (completedCropSessionIds.size >= MAX_TRACKED_SESSIONS) {
                val oldest = completedCropSessionIds.firstOrNull()
                if (oldest != null) completedCropSessionIds.remove(oldest)
            }
            completedCropSessionIds.add(sessionId)
            if (_pendingCropRequest.value?.sessionId == sessionId) {
                _pendingCropRequest.value = null
            }
        }
    }

    fun isCropSessionCompleted(sessionId: String): Boolean = synchronized(sessionLock) {
        sessionId in completedCropSessionIds
    }

    fun clearError() {
        if (_state.value is RecordingSessionState.Error) {
            _state.value = RecordingSessionState.Idle
        }
    }
}
