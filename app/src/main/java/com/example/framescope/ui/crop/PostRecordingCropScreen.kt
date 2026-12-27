package com.example.framescope.ui.crop

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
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

    // Mandatory post-recording Crop Editor: block system back navigation until saved.
    BackHandler(enabled = true) {}

    LaunchedEffect(Unit) {
        EncodingForegroundService.cancelCropReadyNotification(context)
    }

    LaunchedEffect(uiState.saveState) {
        val saved = uiState.saveState as? PostRecordingSaveState.Saved ?: return@LaunchedEffect
        onSaved(saved.outputPath)
    }

    val saveState = uiState.saveState
    val isSaving = saveState is PostRecordingSaveState.Saving

    AeroGlassBackground {
        Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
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
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AnimatedVisibility(visible = saveState is PostRecordingSaveState.Error) {
                        val errMsg = (saveState as? PostRecordingSaveState.Error)?.message.orEmpty()
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = FrameScopeColors.SpecRedContainer,
                            border = BorderStroke(1.dp, FrameScopeColors.SpecRedBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 560.dp)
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
                                .widthIn(max = 560.dp),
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
                            .widthIn(max = 560.dp)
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
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                val maxWorkspaceHeightDp = (maxHeight - 8.dp).coerceAtLeast(240.dp)
                val media = uiState.media

                when {
                    uiState.isLoading -> {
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

                    uiState.loadError != null || media == null -> {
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

                    else -> {
                        val sourceAspect = (media.displayWidth.toFloat() /
                            media.displayHeight.toFloat().coerceAtLeast(1f))
                            .coerceIn(0.35f, 2.5f)

                        CropWorkspaceCanvas(
                            media = media,
                            previewBitmap = null,
                            cropRect = uiState.cropRect,
                            zoom = 1f,
                            panOffset = androidx.compose.ui.geometry.Offset.Zero,
                            isZoomEnabled = false,
                            isPreviewMode = false,
                            canvasAspectRatio = sourceAspect,
                            cropCompositionAspectRatio = sourceAspect,
                            lockedAspectRatio = null,
                            maxWorkspaceHeightDp = maxWorkspaceHeightDp,
                            isVideoPlaying = uiState.isPlaying && !isSaving,
                            videoVolume = 1f,
                            outsideOverlayOpacity = 0.56f,
                            trimStartMs = 0L,
                            trimEndMs = media.durationMs,
                            seekRequestMs = null,
                            onCropGestureStart = {},
                            onCropGestureEnd = {},
                            onCropChanged = viewModel::onCropChanged,
                            onTransformChanged = { _, _ -> },
                            onPanChanged = {},
                            onVideoPositionChanged = {},
                            onSeekHandled = {},
                            onVideoPlaybackEnded = {},
                            showEdgeHandles = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}
