package com.example.framescope.encoding

import android.Manifest
import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import com.example.framescope.MainActivity
import com.example.framescope.R
import com.example.framescope.data.AudioSourceMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class EncodingForegroundService : Service() {

    companion object {
        const val ACTION_START = "com.example.framescope.encoding.START"
        const val ACTION_STOP = "com.example.framescope.encoding.STOP"
        const val ACTION_PAUSE = "com.example.framescope.encoding.PAUSE"
        const val ACTION_RESUME = "com.example.framescope.encoding.RESUME"
        const val ACTION_TOGGLE_PAUSE = "com.example.framescope.encoding.TOGGLE_PAUSE"
        const val ACTION_OPEN_POST_RECORDING_CROP = "com.example.framescope.encoding.OPEN_POST_RECORDING_CROP"
        const val EXTRA_RESULT_CODE = "projection_result_code"
        const val EXTRA_RESULT_DATA = "projection_result_data"
        const val EXTRA_TAB = "encoding_tab"
        const val EXTRA_WIDTH = "width"
        const val EXTRA_HEIGHT = "height"
        const val EXTRA_DENSITY = "density_dpi"
        const val EXTRA_BITRATE = "existing_video_bitrate"
        const val EXTRA_OUTPUT_PATH = "output_path"
        const val EXTRA_ORIENTATION = "recording_orientation"
        const val EXTRA_AUDIO_SOURCE = "audio_source"
        const val EXTRA_SUMMARY = "summary_text"
        const val EXTRA_SHOW_BORDER = "show_border"
        const val EXTRA_IS_REGION = "is_region"
        const val EXTRA_FRAME_RATE = "frame_rate"
        const val EXTRA_SESSION_ID = "recording_session_id"
        const val EXTRA_RECORDING_URI = "recording_uri"
        const val EXTRA_RECORDING_PATH = "recording_file_path"

        private const val CHANNEL_ID = "framescope_encoding"
        private const val NOTIFICATION_ID = 4101
        private const val CROP_READY_CHANNEL_ID = "framescope_crop_ready"
        private const val CROP_READY_NOTIFICATION_ID = 4102

        fun cancelCropReadyNotification(context: Context) {
            val nm = context.getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            runCatching { nm.cancel(CROP_READY_NOTIFICATION_ID) }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val teardownLock = Any()
    private val sessionActive = AtomicBoolean(false)
    private val tearingDown = AtomicBoolean(false)

    @Volatile
    private var teardownLatch: CountDownLatch? = null

    private var timerJob: Job? = null
    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var muxer: NativeMuxer? = null
    private var videoEncoder: NativeVideoEncoder? = null
    private var audioEncoder: NativeAudioEncoder? = null
    private var audioCapture: NativeAudioCapture? = null
    private var displayCapture: NativeDisplayCapture? = null
    private var currentOutputPath: String? = null
    @Volatile
    private var currentSessionId: String? = null

    @Volatile
    private var isPaused = false
    @Volatile
    private var elapsedSeconds = 0L
    private var activeSummary = ""
    private var activeNotificationDesc = ""
    private var activeShowBorder = false
    private var activeIsRegion = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                if (sessionActive.compareAndSet(false, true)) {
                    startRecording(intent)
                }
            }
            ACTION_PAUSE -> setPausedState(true)
            ACTION_RESUME -> setPausedState(false)
            ACTION_TOGGLE_PAUSE -> setPausedState(!isPaused)
            ACTION_STOP -> {
                val requestedSessionId = intent.getStringExtra(EXTRA_SESSION_ID)
                val activeId = currentSessionId
                if (requestedSessionId != null && activeId != null && requestedSessionId != activeId) {
                    return START_NOT_STICKY
                }
                stopRecording(fatalError = null)
            }
        }
        return START_NOT_STICKY
    }

    private fun setPausedState(pause: Boolean) {
        if (!sessionActive.get() || tearingDown.get() || isPaused == pause) return
        isPaused = pause
        if (pause) {
            displayCapture?.pause()
            audioCapture?.setPaused(true)
            muxer?.setPaused(true)
        } else {
            muxer?.setPaused(false)
            audioCapture?.setPaused(false)
            displayCapture?.resume()
        }

        val path = currentOutputPath ?: return
        RecordingSessionManager.updateState(
            RecordingSessionState.Recording(
                elapsedSeconds = elapsedSeconds,
                outputPath = path,
                summaryText = activeSummary,
                showRegionBorder = activeShowBorder,
                isRegionMode = activeIsRegion,
                isPaused = pause,
                sessionId = currentSessionId.orEmpty()
            )
        )
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        runCatching {
            nm.notify(
                NOTIFICATION_ID,
                createNotification(
                    elapsedFormatted = formatElapsed(elapsedSeconds),
                    pipelineLabel = activeNotificationDesc,
                    paused = pause
                )
            )
        }
    }

    private fun startRecording(intent: Intent) {
        tearingDown.set(false)
        isPaused = false
        elapsedSeconds = 0L
        val sessionId = intent.getStringExtra(EXTRA_SESSION_ID)
            ?.takeIf { it.isNotBlank() }
            ?: UUID.randomUUID().toString()
        currentSessionId = sessionId
        RecordingSessionManager.registerActiveSession(sessionId)
        teardownLatch = CountDownLatch(1)
        createNotificationChannel()
        cancelCropReadyNotification(applicationContext)
        val notification = createNotification("00:00:00", paused = false)

        val audioSource = intent.getStringExtra(EXTRA_AUDIO_SOURCE)?.let { raw ->
            runCatching { AudioSourceMode.valueOf(raw) }.getOrNull()
        } ?: AudioSourceMode.INTERNAL_AUDIO

        val hasMicPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val serviceTypes = if (audioSource == AudioSourceMode.MICROPHONE && hasMicPermission) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        }

        startForeground(
            NOTIFICATION_ID,
            notification,
            serviceTypes
        )

        try {
            val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
            val resultData = IntentCompat.getParcelableExtra(
                intent,
                EXTRA_RESULT_DATA,
                Intent::class.java
            ) ?: error("MediaProjection consent data is missing.")

            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val mediaProjection = manager.getMediaProjection(resultCode, resultData)
                ?: error("MediaProjection could not be initialized.")
            projection = mediaProjection

            val tab = intent.getStringExtra(EXTRA_TAB)?.let { raw ->
                runCatching { EncodingTab.valueOf(raw) }.getOrNull()
            } ?: EncodingTab.H265

            val orientation = intent.getStringExtra(EXTRA_ORIENTATION)?.let { raw ->
                runCatching { RecordingOrientation.valueOf(raw) }.getOrNull()
            } ?: RecordingOrientation.PORTRAIT

            val width = intent.getIntExtra(EXTRA_WIDTH, 0)
            val height = intent.getIntExtra(EXTRA_HEIGHT, 0)
            val density = intent.getIntExtra(EXTRA_DENSITY, 0)
            val bitrate = intent.getIntExtra(EXTRA_BITRATE, tab.defaultBitrateMbps * 1_000_000)
            val preferredFrameRate = intent.getIntExtra(EXTRA_FRAME_RATE, 60).coerceAtLeast(1)
            val outputPath = intent.getStringExtra(EXTRA_OUTPUT_PATH)
                ?: error("Output MP4 path is missing.")
            val showBorder = intent.getBooleanExtra(EXTRA_SHOW_BORDER, false)
            val isRegion = intent.getBooleanExtra(EXTRA_IS_REGION, false)

            check(width > 0 && height > 0 && density > 0 && bitrate > 0) {
                "Invalid display dimensions or bitrate supplied."
            }

            currentOutputPath = outputPath
            val nativeMuxer = NativeMuxer(outputPath)
            muxer = nativeMuxer

            val vEncoder = NativeVideoEncoder(
                tab = tab,
                width = width,
                height = height,
                existingProjectVideoBitrate = bitrate,
                muxer = nativeMuxer,
                preferredFrameRate = preferredFrameRate,
                onFatalError = { err ->
                    stopRecording(fatalError = err.message ?: "Video encoder error")
                }
            )
            videoEncoder = vEncoder
            vEncoder.start()

            val targetWidth = vEncoder.configuredWidth
            val targetHeight = vEncoder.configuredHeight
            val (audioSampleRate, audioChannelCount) = resolveNativeAudioFormat(audioSource)

            val aEnc = NativeAudioEncoder(
                muxer = nativeMuxer,
                sampleRate = audioSampleRate,
                channelCount = audioChannelCount,
                onFatalError = { err ->
                    stopRecording(fatalError = err.message ?: "Audio encoder error")
                }
            ).also {
                audioEncoder = it
                it.start()
            }

            NativeAudioCapture(
                context = applicationContext,
                audioSourceMode = audioSource,
                projection = mediaProjection,
                encoder = aEnc,
                sampleRate = audioSampleRate,
                channelCount = audioChannelCount,
                onFatalError = { err ->
                    stopRecording(fatalError = err.message ?: "Audio capture error")
                }
            ).also {
                audioCapture = it
                it.start()
            }

            val activeAudioLabel = when (audioSource) {
                AudioSourceMode.INTERNAL_AUDIO -> "Internal Audio"
                AudioSourceMode.MICROPHONE -> "Microphone"
            }

            val rotationCoordinator = SurfaceRotationCoordinator().apply {
                updateInputSize(targetWidth, targetHeight)
                updateOutputSize(targetWidth, targetHeight)
                updateOrientation(orientation)
            }

            val dCapture = NativeDisplayCapture(mediaProjection)
            displayCapture = dCapture

            val callback = object : MediaProjection.Callback() {
                override fun onCapturedContentResize(newWidth: Int, newHeight: Int) {
                    dCapture.resizeHandler?.onCaptureSizeChanged(newWidth, newHeight)
                }

                override fun onStop() {
                    stopRecording(fatalError = null)
                }
            }
            projectionCallback = callback
            mediaProjection.registerCallback(callback, Handler(Looper.getMainLooper()))

            dCapture.start(
                width = targetWidth,
                height = targetHeight,
                densityDpi = density,
                encoderSurface = vEncoder.inputSurface,
                orientation = orientation,
                renderer = rotationCoordinator
            )

            val summary = buildActiveSummary(
                width = targetWidth,
                height = targetHeight,
                tab = vEncoder.activeTab,
                orientation = orientation,
                audioLabelOverride = activeAudioLabel,
                fallbackSummary = intent.getStringExtra(EXTRA_SUMMARY)
            )

            activeSummary = summary
            activeShowBorder = showBorder
            activeIsRegion = isRegion
            val notificationDesc = "${vEncoder.activeTab.shortName} • ${targetWidth}×${targetHeight}"
            activeNotificationDesc = notificationDesc

            RecordingSessionManager.updateState(
                RecordingSessionState.Recording(
                    elapsedSeconds = 0L,
                    outputPath = outputPath,
                    summaryText = summary,
                    showRegionBorder = showBorder,
                    isRegionMode = isRegion,
                    isPaused = false,
                    sessionId = sessionId
                )
            )

            val nmInitial = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            runCatching {
                nmInitial.notify(
                    NOTIFICATION_ID,
                    createNotification(
                        elapsedFormatted = "00:00:00",
                        pipelineLabel = notificationDesc,
                        paused = false
                    )
                )
            }

            timerJob?.cancel()
            timerJob = serviceScope.launch {
                val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
                while (isActive) {
                    delay(1_000L)
                    if (!isPaused) {
                        elapsedSeconds += 1L
                        val currentElapsed = elapsedSeconds
                        RecordingSessionManager.updateState(
                            RecordingSessionState.Recording(
                                elapsedSeconds = currentElapsed,
                                outputPath = outputPath,
                                summaryText = summary,
                                showRegionBorder = showBorder,
                                isRegionMode = isRegion,
                                isPaused = false,
                                sessionId = sessionId
                            )
                        )
                        runCatching {
                            nm.notify(
                                NOTIFICATION_ID,
                                createNotification(
                                    elapsedFormatted = formatElapsed(currentElapsed),
                                    pipelineLabel = notificationDesc,
                                    paused = false
                                )
                            )
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            stopRecording(fatalError = t.message ?: "Unable to start screen capture")
        }
    }

    private fun buildActiveSummary(
        width: Int,
        height: Int,
        tab: EncodingTab,
        orientation: RecordingOrientation,
        audioLabelOverride: String,
        fallbackSummary: String?
    ): String {
        val orientationLabel = when (orientation) {
            RecordingOrientation.PORTRAIT -> "Portrait"
            RecordingOrientation.LANDSCAPE -> "Landscape"
        }
        return if (width > 0 && height > 0) {
            "${tab.shortName} (${width}×${height}) • $orientationLabel • $audioLabelOverride"
        } else {
            fallbackSummary ?: "${width}×${height}"
        }
    }

    private fun resolveNativeAudioFormat(audioSource: AudioSourceMode): Pair<Int, Int> {
        val am = getSystemService(AUDIO_SERVICE) as? AudioManager
        val mixerRate = am?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)
            ?.toIntOrNull()
            ?.takeIf { it == 44_100 || it == 48_000 }
            ?: EncodingSpec.AUDIO_SAMPLE_RATE

        // Match native channel layout cleanly without unnecessary Stereo<->Mono conversion:
        // Internal playback mixer is stereo; microphone input is mono.
        val preferredChannels = if (audioSource == AudioSourceMode.INTERNAL_AUDIO) 2 else 1
        val preferredMask = if (preferredChannels == 2) {
            AudioFormat.CHANNEL_IN_STEREO
        } else {
            AudioFormat.CHANNEL_IN_MONO
        }
        val effectiveChannels = if (preferredChannels == 2 &&
            AudioRecord.getMinBufferSize(mixerRate, preferredMask, AudioFormat.ENCODING_PCM_16BIT) > 0
        ) {
            2
        } else {
            1
        }
        val effectiveMask = if (effectiveChannels == 2) {
            AudioFormat.CHANNEL_IN_STEREO
        } else {
            AudioFormat.CHANNEL_IN_MONO
        }
        val effectiveRate = if (
            AudioRecord.getMinBufferSize(mixerRate, effectiveMask, AudioFormat.ENCODING_PCM_16BIT) > 0
        ) {
            mixerRate
        } else {
            EncodingSpec.AUDIO_SAMPLE_RATE
        }
        return effectiveRate to effectiveChannels
    }

    private fun stopRecording(fatalError: String?) {
        if (!tearingDown.compareAndSet(false, true)) return

        RecordingSessionManager.updateState(RecordingSessionState.Stopping)
        timerJob?.cancel()
        timerJob = null

        val completedPath = currentOutputPath
        val completedSessionId = currentSessionId ?: UUID.randomUUID().toString()

        serviceScope.launch(Dispatchers.IO) {
            performTeardown(fatalError, completedPath, completedSessionId)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private suspend fun performTeardown(
        fatalError: String?,
        completedPath: String?,
        completedSessionId: String
    ) {
        try {
            var hasSamples = false
            synchronized(teardownLock) {
                runCatching { displayCapture?.stop() }
                displayCapture = null

                runCatching { audioCapture?.stop() }
                audioCapture = null

                runCatching { videoEncoder?.stop() }
                videoEncoder = null

                runCatching { audioEncoder?.stop() }
                audioEncoder = null

                projectionCallback?.let { cb ->
                    runCatching { projection?.unregisterCallback(cb) }
                }
                projectionCallback = null

                runCatching { projection?.stop() }
                projection = null

                muxer?.let { activeMuxer ->
                    runCatching { activeMuxer.stopAndRelease() }
                    hasSamples = activeMuxer.hasRecordedSamples()
                }
                muxer = null
            }

            if (fatalError == null && completedPath != null) {
                val outFile = File(completedPath)
                if (outFile.exists() && outFile.length() > 0L && hasSamples) {
                    val recordingUri = resolveShareableUri(outFile)
                    val queued = RecordingSessionManager.requestPostRecordingCrop(
                        sessionId = completedSessionId,
                        recordingUri = recordingUri.toString(),
                        filePath = completedPath
                    )
                    RecordingSessionManager.updateState(RecordingSessionState.Idle)
                    if (queued) {
                        launchPostRecordingCropEditor(
                            sessionId = completedSessionId,
                            recordingUri = recordingUri,
                            filePath = completedPath
                        )
                    }
                } else {
                    runCatching { outFile.delete() }
                    RecordingSessionManager.updateState(RecordingSessionState.Idle)
                }
            } else if (fatalError != null) {
                completedPath?.let { path ->
                    runCatching { File(path).delete() }
                }
                RecordingSessionManager.updateState(RecordingSessionState.Error(fatalError))
            } else {
                RecordingSessionManager.updateState(RecordingSessionState.Idle)
            }
        } finally {
            RecordingSessionManager.clearActiveSession(completedSessionId)
            currentSessionId = null
            currentOutputPath = null
            sessionActive.set(false)
            teardownLatch?.countDown()
        }
    }

    private fun resolveShareableUri(file: File): Uri {
        return runCatching {
            FileProvider.getUriForFile(
                applicationContext,
                "${packageName}.fileprovider",
                file
            )
        }.getOrElse {
            Uri.fromFile(file)
        }
    }

    private fun launchPostRecordingCropEditor(
        sessionId: String,
        recordingUri: Uri,
        filePath: String
    ) {
        // When the Activity is already visible in the foreground, FrameScopeNavHost
        // observes RecordingSessionManager.pendingCropRequest and navigates directly
        // without flashing a notification or re-delivering an Activity intent.
        if (RecordingSessionManager.isAppInForeground) {
            return
        }

        val launchIntent = Intent(applicationContext, MainActivity::class.java).apply {
            action = ACTION_OPEN_POST_RECORDING_CROP
            setDataAndType(recordingUri, "video/mp4")
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            putExtra(EXTRA_SESSION_ID, sessionId)
            putExtra(EXTRA_RECORDING_URI, recordingUri.toString())
            putExtra(EXTRA_RECORDING_PATH, filePath)
        }

        val creatorOptions = if (Build.VERSION.SDK_INT >= 35) {
            ActivityOptions.makeBasic().apply {
                pendingIntentCreatorBackgroundActivityStartMode =
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
            }.toBundle()
        } else {
            null
        }

        val requestCode = (sessionId.hashCode() and 0x7FFFFFFF).coerceAtLeast(100)
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            requestCode,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            creatorOptions
        )

        // Post the one-tap fallback notification before attempting background Activity launch.
        // MainActivity / PostRecordingCropScreen cancels it immediately once the Crop Editor opens.
        postCropReadyFallbackNotification(pendingIntent)

        // Attempt direct background Activity launch with explicit Android 14–17 BAL opt-in.
        runCatching {
            val senderOptions = if (Build.VERSION.SDK_INT >= 34) {
                ActivityOptions.makeBasic().apply {
                    pendingIntentBackgroundActivityStartMode =
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                }.toBundle()
            } else {
                null
            }
            if (senderOptions != null) {
                pendingIntent.send(applicationContext, 0, null, null, null, null, senderOptions)
            } else {
                pendingIntent.send()
            }
        }.onFailure {
            runCatching { startActivity(launchIntent) }
        }
    }

    private fun postCropReadyFallbackNotification(contentPendingIntent: PendingIntent) {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CROP_READY_CHANNEL_ID,
            getString(R.string.crop_ready_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        )
        manager.createNotificationChannel(channel)

        val notification = Notification.Builder(applicationContext, CROP_READY_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_crop)
            .setContentTitle(getString(R.string.crop_ready_notification_title))
            .setContentText(getString(R.string.crop_ready_notification_text))
            .setContentIntent(contentPendingIntent)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .build()

        runCatching {
            manager.notify(CROP_READY_NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        manager.createNotificationChannel(channel)
    }

    private fun createNotification(
        elapsedFormatted: String,
        pipelineLabel: String = getString(R.string.notification_text),
        paused: Boolean = false
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseIntent = Intent(this, EncodingForegroundService::class.java).apply {
            action = ACTION_PAUSE
        }
        val pausePending = PendingIntent.getService(
            this,
            2,
            pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val resumeIntent = Intent(this, EncodingForegroundService::class.java).apply {
            action = ACTION_RESUME
        }
        val resumePending = PendingIntent.getService(
            this,
            3,
            resumeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, EncodingForegroundService::class.java).apply {
            action = ACTION_STOP
            currentSessionId?.let { putExtra(EXTRA_SESSION_ID, it) }
        }
        val stopRequestCode = currentSessionId?.let { (it.hashCode() and 0x7FFFFFFF).coerceAtLeast(1) } ?: 1
        val stopPending = PendingIntent.getService(
            this,
            stopRequestCode,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dotRes = if (paused) R.drawable.bg_notif_dot_paused else R.drawable.bg_notif_dot_recording
        val activeTextColor = 0xFFFFFFFF.toInt()
        val mutedTextColor = 0x80FFFFFF.toInt()

        val toggleText = if (paused) getString(R.string.notification_action_continue) else getString(R.string.notification_action_pause)
        val togglePending = if (paused) resumePending else pausePending
        val toggleBg = if (paused) R.drawable.bg_notif_pill_resume else R.drawable.bg_notif_pill_pause

        val compactViews = RemoteViews(packageName, R.layout.notification_recording_compact).apply {
            setImageViewResource(R.id.notif_compact_dot, dotRes)
            setTextViewText(R.id.notif_compact_timer, elapsedFormatted)
            setTextViewText(R.id.notif_compact_pause_resume, toggleText)
            setInt(R.id.notif_compact_pause_resume, "setBackgroundResource", toggleBg)
            setOnClickPendingIntent(R.id.notif_compact_pause_resume, togglePending)
            setTextViewText(R.id.notif_compact_stop, getString(R.string.notification_action_save))
            setOnClickPendingIntent(R.id.notif_compact_stop, stopPending)
        }

        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notification_title))
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentIntent(openPending)
            .setOnlyAlertOnce(true)
            .setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(compactViews)
            .setOngoing(true)
            .build()
    }

    private fun formatElapsed(totalSeconds: Long): String {
        val hrs = totalSeconds / 3600
        val mins = (totalSeconds % 3600) / 60
        val secs = totalSeconds % 60
        return String.format(Locale.getDefault(), "%02d:%02d:%02d", hrs, mins, secs)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopRecording(fatalError = null)
        super.onTimeout(startId, fgsType)
    }

    override fun onDestroy() {
        if (sessionActive.get() || tearingDown.get()) {
            stopRecording(fatalError = null)
            runCatching { teardownLatch?.await(3_500, TimeUnit.MILLISECONDS) }
        }
        serviceScope.cancel()
        super.onDestroy()
    }
}
