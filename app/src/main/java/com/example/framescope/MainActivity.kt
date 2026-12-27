package com.example.framescope

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.framescope.encoding.EncodingForegroundService
import com.example.framescope.encoding.RecordingSessionManager
import com.example.framescope.ui.navigation.FrameScopeNavHost
import com.example.framescope.ui.theme.FrameScopeTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        splashScreen.setOnExitAnimationListener { splashScreenView ->
            splashScreenView.remove()
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        window.setBackgroundDrawableResource(android.R.color.transparent)
        handleIncomingIntent(intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        val app = application as FrameScopeApplication
        setContent {
            FrameScopeTheme {
                FrameScopeNavHost(application = app)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        RecordingSessionManager.setAppInForeground(true)
    }

    override fun onStop() {
        RecordingSessionManager.setAppInForeground(false)
        super.onStop()
    }

    private fun handleIncomingIntent(incoming: Intent?) {
        if (incoming?.action != EncodingForegroundService.ACTION_OPEN_POST_RECORDING_CROP) return
        val sessionId = incoming.getStringExtra(EncodingForegroundService.EXTRA_SESSION_ID)
        val recordingUri = incoming.getStringExtra(EncodingForegroundService.EXTRA_RECORDING_URI)
            ?: incoming.dataString
        val filePath = incoming.getStringExtra(EncodingForegroundService.EXTRA_RECORDING_PATH)

        if (!sessionId.isNullOrBlank()) {
            EncodingForegroundService.cancelCropReadyNotification(applicationContext)
            RecordingSessionManager.onCropLaunchIntentReceived(
                sessionId = sessionId,
                recordingUri = recordingUri,
                filePath = filePath
            )
            incoming.action = null
            incoming.removeExtra(EncodingForegroundService.EXTRA_SESSION_ID)
            incoming.removeExtra(EncodingForegroundService.EXTRA_RECORDING_URI)
            incoming.removeExtra(EncodingForegroundService.EXTRA_RECORDING_PATH)
        }
    }
}
