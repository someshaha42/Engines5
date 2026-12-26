package com.example.framescope.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.framescope.FrameScopeApplication
import com.example.framescope.encoding.RecordingSessionManager
import com.example.framescope.encoding.RecordingSessionState
import com.example.framescope.ui.EncodingSettingsScreen
import com.example.framescope.ui.HomeViewModel
import com.example.framescope.ui.MainTabsScreen
import com.example.framescope.ui.RecordedVideosScreen
import com.example.framescope.ui.VideoPlayerScreen
import com.example.framescope.ui.crop.CaptionToolScreen
import com.example.framescope.ui.crop.CropToolScreen
import com.example.framescope.ui.crop.CutoutToolScreen
import com.example.framescope.ui.crop.GreenScreenToolScreen
import com.example.framescope.ui.welcome.WelcomeScreen
import kotlinx.serialization.Serializable

@Serializable
data object WelcomeRoute

@Serializable
data object HomeRoute

@Serializable
data object EncodingSettingsRoute

@Serializable
data object RecordedVideosRoute

@Serializable
data class VideoPlayerRoute(val filePath: String)

@Serializable
data object CropToolRoute

@Serializable
data object GreenScreenToolRoute

@Serializable
data object CaptionToolRoute

@Serializable
data object CutoutToolRoute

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

    val startRoute: Any = remember {
        val isRecordingActive = RecordingSessionManager.state.value !is RecordingSessionState.Idle
        if (application.hasCompletedWelcomeInProcess || isRecordingActive) {
            HomeRoute
        } else {
            WelcomeRoute
        }
    }

    NavHost(
        navController = navController,
        startDestination = startRoute
    ) {
        composable<WelcomeRoute> {
            WelcomeScreen(
                onEnter = {
                    application.hasCompletedWelcomeInProcess = true
                    navController.navigate(HomeRoute) {
                        popUpTo<WelcomeRoute> { inclusive = true }
                        launchSingleTop = true
                    }
                }
            )
        }

        composable<HomeRoute> {
            MainTabsScreen(
                homeViewModel = homeViewModel,
                onOpenSettings = { navController.navigate(EncodingSettingsRoute) },
                onOpenRecordedVideos = { navController.navigate(RecordedVideosRoute) },
                onOpenCropTool = { navController.navigate(CropToolRoute) },
                onOpenGreenScreenTool = { navController.navigate(GreenScreenToolRoute) },
                onOpenCaptionTool = { navController.navigate(CaptionToolRoute) },
                onOpenCutoutTool = { navController.navigate(CutoutToolRoute) }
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
                }
            )
        }

        composable<VideoPlayerRoute> { backStackEntry ->
            val route = backStackEntry.toRoute<VideoPlayerRoute>()
            VideoPlayerScreen(
                filePath = route.filePath,
                onBack = { navController.popBackStack() }
            )
        }

        composable<CropToolRoute> {
            CropToolScreen(
                onBack = { navController.popBackStack() },
                onPlayVideo = { filePath ->
                    navController.navigate(VideoPlayerRoute(filePath = filePath))
                }
            )
        }

        composable<GreenScreenToolRoute> {
            GreenScreenToolScreen(
                onBack = { navController.popBackStack() },
                onPlayVideo = { filePath ->
                    navController.navigate(VideoPlayerRoute(filePath = filePath))
                }
            )
        }

        composable<CaptionToolRoute> {
            CaptionToolScreen(
                onBack = { navController.popBackStack() },
                onPlayVideo = { filePath ->
                    navController.navigate(VideoPlayerRoute(filePath = filePath))
                }
            )
        }

        composable<CutoutToolRoute> {
            CutoutToolScreen(
                onBack = { navController.popBackStack() },
                onPlayVideo = { filePath ->
                    navController.navigate(VideoPlayerRoute(filePath = filePath))
                }
            )
        }
    }
}
