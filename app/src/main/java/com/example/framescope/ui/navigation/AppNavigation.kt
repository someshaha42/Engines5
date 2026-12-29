package com.example.framescope.ui.navigation

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.framescope.FrameScopeApplication
import com.example.framescope.ui.EncodingSettingsScreen
import com.example.framescope.ui.HomeScreen
import com.example.framescope.ui.HomeViewModel
import com.example.framescope.ui.RecordedVideosScreen
import com.example.framescope.ui.VideoPlayerScreen
import com.example.framescope.ui.components.AeroGlassBackground
import com.example.framescope.ui.crop.PostRecordingCropScreen
import com.example.framescope.ui.crop.PostRecordingCropViewModel
import kotlinx.serialization.Serializable
import java.io.File
import java.util.UUID

@Serializable
data object HomeRoute

@Serializable
data object EncodingSettingsRoute

@Serializable
data object RecordedVideosRoute

@Serializable
data class VideoPlayerRoute(val filePath: String)

@Serializable
data class PostRecordingCropRoute(
    val sessionId: String,
    val recordingUri: String,
    val filePath: String
)

@Composable
fun FrameScopeNavHost(application: FrameScopeApplication) {
    val navController = rememberNavController()
    val homeViewModel: HomeViewModel = viewModel(
        factory = HomeViewModel.Factory(
            appContext = application.applicationContext,
            settingsRepository = application.settingsRepository,
            recordingsRepository = application.recordingsRepository
        )
    )

    val openCropEditor: (String) -> Unit = { filePath ->
        val uriString = Uri.fromFile(File(filePath)).toString()
        navController.navigate(
            PostRecordingCropRoute(
                sessionId = "manual_${UUID.randomUUID()}",
                recordingUri = uriString,
                filePath = filePath
            )
        )
    }

    NavHost(
        navController = navController,
        startDestination = HomeRoute
    ) {
        composable<HomeRoute> {
            AeroGlassBackground {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding()
                ) {
                    HomeScreen(
                        viewModel = homeViewModel,
                        onOpenSettings = { navController.navigate(EncodingSettingsRoute) },
                        onOpenRecordedVideos = { navController.navigate(RecordedVideosRoute) }
                    )
                }
            }
        }

        composable<PostRecordingCropRoute> { backStackEntry ->
            val route = backStackEntry.toRoute<PostRecordingCropRoute>()
            val cropViewModel: PostRecordingCropViewModel = viewModel(
                key = "post_recording_crop_${route.sessionId}",
                factory = PostRecordingCropViewModel.Factory(
                    appContext = application.applicationContext,
                    recordingsRepository = application.recordingsRepository,
                    sessionId = route.sessionId,
                    recordingUriString = route.recordingUri,
                    originalFilePath = route.filePath
                )
            )
            PostRecordingCropScreen(
                viewModel = cropViewModel,
                onBack = { navController.popBackStack() },
                onSaved = {
                    homeViewModel.refreshRecordings()
                    val popped = navController.popBackStack(RecordedVideosRoute, inclusive = false)
                    if (!popped) {
                        navController.navigate(HomeRoute) {
                            popUpTo(0) { inclusive = true }
                            launchSingleTop = true
                        }
                        navController.navigate(RecordedVideosRoute) {
                            launchSingleTop = true
                        }
                    }
                }
            )
        }

        composable<EncodingSettingsRoute> {
            EncodingSettingsScreen(
                viewModel = homeViewModel,
                onBack = { navController.popBackStack() }
            )
        }

        composable<RecordedVideosRoute> {
            RecordedVideosScreen(
                viewModel = homeViewModel,
                onBack = { navController.popBackStack() },
                onPlayVideo = { filePath ->
                    navController.navigate(VideoPlayerRoute(filePath = filePath))
                },
                onCropVideo = openCropEditor
            )
        }

        composable<VideoPlayerRoute> { backStackEntry ->
            val route = backStackEntry.toRoute<VideoPlayerRoute>()
            VideoPlayerScreen(
                filePath = route.filePath,
                onBack = { navController.popBackStack() },
                onOpenInCrop = openCropEditor
            )
        }
    }
}
