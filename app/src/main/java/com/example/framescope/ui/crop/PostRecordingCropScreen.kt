package com.example.framescope.ui.crop

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.framescope.R
import com.example.framescope.encoding.EncodingForegroundService
import com.example.framescope.ui.components.AeroGlassBackground
import com.example.framescope.ui.theme.FrameScopeColors
import com.example.framescope.ui.theme.OutfitFontFamily
import kotlin.math.roundToInt

@Composable
fun PostRecordingCropScreen(
    viewModel: PostRecordingCropViewModel,
    onSaved: (String) -> Unit
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var isVolumeBarOpen by rememberSaveable { mutableStateOf(false) }
    var isFullscreenPreviewOpen by rememberSaveable { mutableStateOf(false) }

    // Mandatory post-recording Crop Editor: block system back navigation until saved.
    BackHandler(enabled = !isFullscreenPreviewOpen) {}

    LaunchedEffect(Unit) {
        EncodingForegroundService.cancelCropReadyNotification(context)
    }

    LaunchedEffect(uiState.saveState) {
        val saved = uiState.saveState as? PostRecordingSaveState.Saved ?: return@LaunchedEffect
        isFullscreenPreviewOpen = false
        onSaved(saved.outputPath)
    }

    val saveState = uiState.saveState
    val isSaving = saveState is PostRecordingSaveState.Saving

    AeroGlassBackground {
        Box(modifier = Modifier.fillMaxSize()) {
            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                topBar = {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.post_recording_crop_title),
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontFamily = OutfitFontFamily,
                                fontWeight = FontWeight.Bold
                            ),
                            color = FrameScopeColors.TextPrimary
                        )

                        if (uiState.outputWidth > 0 && uiState.outputHeight > 0) {
                            val widthPct = (uiState.cropRect.widthFraction * 100f).roundToInt().coerceIn(1, 100)
                            val heightPct = (uiState.cropRect.heightFraction * 100f).roundToInt().coerceIn(1, 100)
                            val isLowRes = uiState.outputWidth < 360 || uiState.outputHeight < 360
                            val badgeContainer = if (isLowRes) {
                                FrameScopeColors.SpecRedContainer
                            } else {
                                FrameScopeColors.SelectionBlueTint
                            }
                            val badgeBorder = if (isLowRes) {
                                FrameScopeColors.SpecRedBorder
                            } else {
                                FrameScopeColors.SelectionBlue.copy(alpha = 0.4f)
                            }
                            val badgeText = if (isLowRes) {
                                FrameScopeColors.SpecRedText
                            } else {
                                FrameScopeColors.SelectionBlue
                            }
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = badgeContainer,
                                border = BorderStroke(1.dp, badgeBorder),
                                modifier = Modifier.testTag("post_recording_crop_dimensions")
                            ) {
                                Text(
                                    text = "${uiState.outputWidth} × ${uiState.outputHeight} • $widthPct%×$heightPct%",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFeatureSettings = "tnum",
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 11.5.sp
                                    ),
                                    color = badgeText,
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                },
                bottomBar = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AnimatedVisibility(visible = saveState is PostRecordingSaveState.Error) {
                            val errMsg = (saveState as? PostRecordingSaveState.Error)?.message.orEmpty()
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = FrameScopeColors.SpecRedContainer,
                                border = BorderStroke(1.dp, FrameScopeColors.SpecRedBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 680.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ErrorOutline,
                                        contentDescription = null,
                                        tint = FrameScopeColors.SpecRedText,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = errMsg,
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = FrameScopeColors.SpecRedText
                                        )
                                        Text(
                                            text = stringResource(R.string.post_recording_crop_error_hint),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = FrameScopeColors.TextSecondary
                                        )
                                    }
                                }
                            }
                        }

                        if (isSaving) {
                            val progress = saveState.progress.coerceIn(0f, 1f)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 680.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = saveState.statusText,
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                        color = FrameScopeColors.TextSecondary
                                    )
                                    Text(
                                        text = "${(progress * 100f).roundToInt()}%",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontFeatureSettings = "tnum",
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = FrameScopeColors.SelectionBlue
                                    )
                                }
                                LinearProgressIndicator(
                                    progress = { progress },
                                    color = FrameScopeColors.SelectionBlue,
                                    trackColor = FrameScopeColors.InsetTrack,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(50))
                                )
                            }
                        }

                        val buttonShape = RoundedCornerShape(50)
                        Button(
                            onClick = viewModel::saveCroppedRecording,
                            enabled = uiState.canSave,
                            shape = buttonShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = FrameScopeColors.SelectionBlue,
                                contentColor = Color.White,
                                disabledContainerColor = FrameScopeColors.ElevatedSurface,
                                disabledContentColor = FrameScopeColors.TextSecondary
                            ),
                            contentPadding = PaddingValues(vertical = 15.dp, horizontal = 24.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 680.dp)
                                .minimumInteractiveComponentSize()
                                .shadow(
                                    elevation = if (uiState.canSave) 10.dp else 0.dp,
                                    shape = buttonShape,
                                    ambientColor = FrameScopeColors.SelectionBlue.copy(alpha = 0.35f),
                                    spotColor = FrameScopeColors.SelectionBlue.copy(alpha = 0.5f)
                                )
                                .testTag("post_recording_crop_save_button")
                        ) {
                            if (isSaving) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.2.dp,
                                    color = FrameScopeColors.SelectionBlue,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = stringResource(R.string.post_recording_crop_saving),
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 16.sp
                                    )
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.action_save),
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 16.sp
                                    )
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    val maxWorkspaceHeightDp = (maxHeight * 0.56f).coerceIn(280.dp, 540.dp)
                    val media = uiState.media

                    when {
                        uiState.isLoading -> {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    CircularProgressIndicator(color = FrameScopeColors.SelectionBlue)
                                    Text(
                                        text = stringResource(R.string.post_recording_crop_loading),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = FrameScopeColors.TextSecondary
                                    )
                                }
                            }
                        }

                        uiState.loadError != null || media == null -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(20.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = FrameScopeColors.SpecRedContainer,
                                    border = BorderStroke(1.dp, FrameScopeColors.SpecRedBorder),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .widthIn(max = 420.dp)
                                ) {
                                    Text(
                                        text = uiState.loadError ?: "Unable to load recorded video.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = FrameScopeColors.SpecRedText,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(20.dp)
                                    )
                                }
                            }
                        }

                        else -> {
                            val sourceAspect = (media.displayWidth.toFloat() /
                                media.displayHeight.toFloat().coerceAtLeast(1f))
                                .coerceIn(0.35f, 2.5f)

                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .widthIn(max = 680.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    // Central Workspace Canvas + Floating Translucent Volume Slider
                                    Box(
                                        modifier = Modifier.fillMaxWidth(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CropWorkspaceCanvas(
                                            media = media,
                                            previewBitmap = null,
                                            cropRect = uiState.cropRect,
                                            zoom = 1f,
                                            panOffset = Offset.Zero,
                                            isZoomEnabled = false,
                                            isPreviewMode = false,
                                            canvasAspectRatio = sourceAspect,
                                            cropCompositionAspectRatio = sourceAspect,
                                            lockedAspectRatio = uiState.activeAspectRatioValue,
                                            maxWorkspaceHeightDp = maxWorkspaceHeightDp,
                                            isVideoPlaying = uiState.isPlaying && !isSaving && !isFullscreenPreviewOpen,
                                            videoVolume = uiState.videoVolume,
                                            outsideOverlayOpacity = 0.56f,
                                            trimStartMs = uiState.trimStartMs,
                                            trimEndMs = if (uiState.trimEndMs > uiState.trimStartMs) uiState.trimEndMs else media.durationMs,
                                            seekRequestMs = uiState.seekRequestMs,
                                            onCropGestureStart = {},
                                            onCropGestureEnd = {},
                                            onCropChanged = viewModel::onCropChanged,
                                            onTransformChanged = { _, _ -> },
                                            onPanChanged = {},
                                            onVideoPositionChanged = viewModel::updateVideoPosition,
                                            onSeekHandled = viewModel::clearSeekRequest,
                                            onVideoPlaybackEnded = { viewModel.setVideoPlaying(false) },
                                            mainSegments = emptyList(),
                                            pipTracks = emptyList(),
                                            selectedTrackId = MAIN_TRACK_ID,
                                            currentTimelinePositionMs = uiState.currentVideoPositionMs,
                                            isTimelineScrubbing = uiState.isTimelineScrubbing,
                                            showEdgeHandles = true,
                                            modifier = Modifier.fillMaxWidth()
                                        )

                                        androidx.compose.animation.AnimatedVisibility(
                                            visible = isVolumeBarOpen,
                                            enter = fadeIn() + slideInVertically { it / 2 },
                                            exit = fadeOut() + slideOutVertically { it / 2 },
                                            modifier = Modifier
                                                .align(Alignment.BottomCenter)
                                                .padding(horizontal = 14.dp, vertical = 10.dp)
                                        ) {
                                            val sliderPct = (uiState.videoVolume * 100f).roundToInt().coerceIn(0, 100)
                                            Surface(
                                                shape = RoundedCornerShape(18.dp),
                                                color = Color(0xBD101622),
                                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("crop_volume_floating_bar")
                                            ) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 12.dp, vertical = 4.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = if (uiState.videoVolume <= 0.01f) {
                                                            Icons.AutoMirrored.Rounded.VolumeOff
                                                        } else {
                                                            Icons.AutoMirrored.Rounded.VolumeUp
                                                        },
                                                        contentDescription = "Video volume",
                                                        tint = FrameScopeColors.SelectionBlue,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Text(
                                                        text = "Volume",
                                                        style = MaterialTheme.typography.labelMedium.copy(
                                                            fontWeight = FontWeight.SemiBold,
                                                            fontSize = 11.5.sp
                                                        ),
                                                        color = Color.White,
                                                        maxLines = 1
                                                    )
                                                    Slider(
                                                        value = uiState.videoVolume.coerceIn(0f, 1f),
                                                        onValueChange = viewModel::setVideoVolume,
                                                        valueRange = 0f..1f,
                                                        colors = SliderDefaults.colors(
                                                            thumbColor = Color.White,
                                                            activeTrackColor = FrameScopeColors.SelectionBlue,
                                                            inactiveTrackColor = Color.White.copy(alpha = 0.26f)
                                                        ),
                                                        modifier = Modifier
                                                            .weight(1f)
                                                            .testTag("crop_volume_slider")
                                                    )
                                                    Text(
                                                        text = "$sliderPct%",
                                                        style = MaterialTheme.typography.labelMedium.copy(
                                                            fontFamily = FontFamily.Default,
                                                            fontFeatureSettings = "tnum",
                                                            fontWeight = FontWeight.Bold
                                                        ),
                                                        color = Color.White,
                                                        maxLines = 1
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    // Action Strip directly below Workspace (exact Crop Tool styling):
                                    // Far Left: Volume toggle | Center: Circular Play/Pause | Far Right: Fullscreen preview icon
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            modifier = Modifier.weight(1f),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.Start),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = if (isVolumeBarOpen) {
                                                    FrameScopeColors.SelectionBlue
                                                } else {
                                                    FrameScopeColors.InnerSurface
                                                },
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (isVolumeBarOpen) {
                                                        FrameScopeColors.SelectionBlue
                                                    } else {
                                                        FrameScopeColors.BorderSubtle
                                                    }
                                                ),
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .clickable(enabled = !isSaving) {
                                                        isVolumeBarOpen = !isVolumeBarOpen
                                                    }
                                                    .testTag("crop_volume_button")
                                            ) {
                                                Box(
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        imageVector = if (uiState.videoVolume <= 0.01f) {
                                                            Icons.AutoMirrored.Rounded.VolumeOff
                                                        } else {
                                                            Icons.AutoMirrored.Rounded.VolumeUp
                                                        },
                                                        contentDescription = "Adjust video volume",
                                                        tint = if (isVolumeBarOpen) Color.White else FrameScopeColors.SelectionBlue,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        }

                                        Surface(
                                            shape = CircleShape,
                                            color = FrameScopeColors.SelectionBlueTint,
                                            border = BorderStroke(1.5.dp, FrameScopeColors.SelectionBlue),
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .size(44.dp)
                                                .clip(CircleShape)
                                                .clickable(enabled = !isSaving, onClick = viewModel::toggleVideoPlayPause)
                                                .testTag("crop_preview_play_pause_button")
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = if (uiState.isPlaying) {
                                                        Icons.Rounded.Pause
                                                    } else {
                                                        Icons.Rounded.PlayArrow
                                                    },
                                                    contentDescription = if (uiState.isPlaying) "Pause" else "Play",
                                                    tint = FrameScopeColors.SelectionBlue,
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }
                                        }

                                        Row(
                                            modifier = Modifier.weight(1f),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = if (isFullscreenPreviewOpen) {
                                                    FrameScopeColors.SelectionBlue
                                                } else {
                                                    FrameScopeColors.SelectionBlueTint
                                                },
                                                border = BorderStroke(1.25.dp, FrameScopeColors.SelectionBlue),
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .clickable(enabled = !isSaving) {
                                                        if (uiState.isPlaying) {
                                                            viewModel.setVideoPlaying(false)
                                                        }
                                                        isVolumeBarOpen = false
                                                        isFullscreenPreviewOpen = true
                                                    }
                                                    .testTag("crop_player_preview_button")
                                            ) {
                                                Box(
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.CropFree,
                                                        contentDescription = "Preview export in fullscreen player",
                                                        tint = if (isFullscreenPreviewOpen) {
                                                            Color.White
                                                        } else {
                                                            FrameScopeColors.SelectionBlue
                                                        },
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    // Aspect Ratio Bar (exact Crop Tool styling — no Canvas panel)
                                    PostCropAspectRatioSection(
                                        selected = uiState.aspectRatio,
                                        customWidth = uiState.customAspectWidth,
                                        customHeight = uiState.customAspectHeight,
                                        customError = uiState.customAspectError,
                                        enabled = !isSaving,
                                        onSelectRatio = viewModel::selectAspectRatio,
                                        onCustomChanged = viewModel::updateCustomAspectRatio
                                    )

                                    // Bottom Video Seek & Trim Bar (exact Crop Tool styling)
                                    PostCropVideoTimelineSection(
                                        durationMs = media.durationMs,
                                        trimStartMs = uiState.trimStartMs,
                                        trimEndMs = if (uiState.trimEndMs > uiState.trimStartMs) uiState.trimEndMs else media.durationMs,
                                        currentPositionMs = uiState.currentVideoPositionMs,
                                        onSeek = viewModel::seekVideo,
                                        onTrimRangeChanged = viewModel::updateTrimRange,
                                        onScrubStart = viewModel::beginTimelineScrub,
                                        onScrubTo = viewModel::scrubTimelineTo,
                                        onScrubEnd = viewModel::endTimelineScrub
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (isFullscreenPreviewOpen) {
                val previewProject = remember(isFullscreenPreviewOpen, uiState.cropRect, uiState.trimStartMs, uiState.trimEndMs) {
                    viewModel.buildLivePreviewProjectRecord()
                }
                if (previewProject != null) {
                    key(previewProject.id, isFullscreenPreviewOpen) {
                        ProjectMediaViewer(
                            project = previewProject,
                            projects = listOf(previewProject),
                            isExportingForShare = false,
                            exportProgress = 0f,
                            exportStatusText = "",
                            onBack = { isFullscreenPreviewOpen = false },
                            onSelectProject = {},
                            onOpenProject = { isFullscreenPreviewOpen = false },
                            onShareProject = {},
                            onCancelShareExport = {}
                        )
                    }
                }
            }
        }
    }
}
