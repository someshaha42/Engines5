package com.example.framescope.ui.crop

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.framescope.R
import com.example.framescope.crop.CropProjectRecord
import com.example.framescope.crop.formatAudioChannelLabel
import com.example.framescope.crop.formatMetadataBitrate
import com.example.framescope.crop.mapVideoCodecLabel
import com.example.framescope.crop.rememberVideoMetadataDetails
import com.example.framescope.ui.components.AeroGlassBackground
import com.example.framescope.ui.components.FloatingInfoItemRow
import com.example.framescope.ui.components.FloatingPassThroughInfoContainer
import com.example.framescope.ui.components.NeumorphicIconButton
import com.example.framescope.ui.theme.FrameScopeColors
import java.io.File
import kotlin.math.roundToInt

private enum class ActiveFloatingCaptionSlider {
    NONE,
    OPACITY,
    VOLUME
}

@Composable
fun CaptionToolScreen(
    onBack: () -> Unit,
    onPlayVideo: (String) -> Unit
) {
    val context = LocalContext.current
    val viewModel: CaptionToolViewModel = viewModel(
        factory = CaptionToolViewModel.Factory(context.applicationContext)
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var activeFloatingSlider by remember { mutableStateOf(ActiveFloatingCaptionSlider.NONE) }
    var showMediaInfoOverlay by remember { mutableStateOf(false) }
    var showLanguageDrawer by remember { mutableStateOf(false) }
    var showProjectSettingsDialog by remember { mutableStateOf(false) }
    var pendingDeleteProject by remember { mutableStateOf<CropProjectRecord?>(null) }
    var viewingProjectInfo by remember { mutableStateOf<CropProjectRecord?>(null) }
    var pendingReplaceModelId by remember { mutableStateOf<String?>(null) }

    var pendingSpeechAfterPermission by remember { mutableStateOf(false) }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        if (pendingSpeechAfterPermission) {
            pendingSpeechAfterPermission = false
            viewModel.startSpeechRecognition(forceRestart = true)
        }
    }

    fun triggerSpeechWithPermission() {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            viewModel.startSpeechRecognition(forceRestart = true)
        } else {
            pendingSpeechAfterPermission = true
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun handleImportedVideoUri(uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        viewModel.importVideo(uri, autoStartSpeech = granted)
        if (!granted) {
            pendingSpeechAfterPermission = true
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val videoGalleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            handleImportedVideoUri(uri)
        }
    }

    val videoFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            handleImportedVideoUri(uri)
        }
    }

    val modelImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val replaceId = pendingReplaceModelId
            pendingReplaceModelId = null
            if (replaceId != null) viewModel.replaceModel(replaceId, uri)
            else viewModel.importModel(uri)
        } else {
            pendingReplaceModelId = null
        }
    }

    val srtImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importSrtFromUri(uri)
    }

    val srtExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-subrip")
    ) { uri ->
        if (uri != null) viewModel.writeSrtToUri(uri)
    }

    LaunchedEffect(state.message) {
        val msg = state.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearMessage()
    }

    DisposableEffect(Unit) {
        onDispose { viewModel.saveProjectOnExit() }
    }

    BackHandler(enabled = !showLanguageDrawer && !state.showImportPanel && state.media != null) {
        viewModel.openImportPanel()
    }

    if (showProjectSettingsDialog) {
        ProjectSourceSettingsDialog(
            copyOriginalSourceEnabled = state.copyOriginalSourceEnabled,
            onToggleCopyOriginalSource = viewModel::setCopyOriginalSource,
            onDismiss = { showProjectSettingsDialog = false }
        )
    }

    pendingDeleteProject?.let { project ->
        AlertDialog(
            onDismissRequest = { pendingDeleteProject = null },
            containerColor = FrameScopeColors.BackgroundSecondary,
            title = { Text("Remove Project?", color = FrameScopeColors.TextPrimary) },
            text = {
                Text(
                    text = "Remove \"${project.title}\" from Recent Projects?",
                    color = FrameScopeColors.TextSecondary
                )
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteProject = null }) { Text("Cancel") }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteProject(project.id)
                    pendingDeleteProject = null
                }) {
                    Text("Remove", color = FrameScopeColors.SpecRedText, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    viewingProjectInfo?.let { proj ->
        val target = proj.exportedFilePath?.takeIf { File(it).exists() } ?: proj.sourceUriString
        val meta = rememberVideoMetadataDetails(
            context = context,
            filePathOrUri = target,
            fallbackWidth = proj.outputWidth,
            fallbackHeight = proj.outputHeight,
            isImage = false
        )
        AlertDialog(
            onDismissRequest = { viewingProjectInfo = null },
            containerColor = FrameScopeColors.BackgroundSecondary,
            title = { Text("Metadata Info", color = FrameScopeColors.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Resolution: ${meta.resolutionText}", color = FrameScopeColors.TextPrimary)
                    Text("Codec: ${meta.codecText}", color = FrameScopeColors.TextPrimary)
                    Text("Bitrate: ${meta.bitrateText}", color = FrameScopeColors.TextPrimary)
                    Text("Size: ${meta.sizeText}", color = FrameScopeColors.TextPrimary)
                    Text("Audio: ${meta.audioChannelText}", color = FrameScopeColors.TextPrimary)
                }
            },
            confirmButton = {
                TextButton(onClick = { viewingProjectInfo = null }) { Text("Close") }
            }
        )
    }

    val isWorkspaceVisible = state.media != null && !state.showImportPanel

    Box(modifier = Modifier.fillMaxSize()) {
        AeroGlassBackground {
            FloatingPassThroughInfoContainer(
                visible = showMediaInfoOverlay && isWorkspaceVisible && state.media != null,
                onDismiss = { showMediaInfoOverlay = false },
                overlayTestTag = "caption_media_info_overlay",
                overlayPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 86.dp, bottom = 20.dp),
                overlayAlignment = Alignment.Center,
                maxOverlayHeightFraction = 0.68f,
                infoContent = {
                    val activeMedia = state.media
                    if (activeMedia != null) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FloatingInfoItemRow("Canvas", "Free / Original (${activeMedia.displayWidth}×${activeMedia.displayHeight})")
                            FloatingInfoItemRow("Export", "Solid Green Screen (#00FF00) MP4")
                            FloatingInfoItemRow("Model", state.modelSnapshot.selectedModel?.displayName ?: "Not imported")
                            FloatingInfoItemRow("Language", state.config.outputLanguageName)
                            FloatingInfoItemRow("Codec", mapVideoCodecLabel(activeMedia.sourceVideoMime))
                            FloatingInfoItemRow("Bitrate", formatMetadataBitrate(activeMedia.originalBitrateBps))
                        FloatingInfoItemRow(
                            "Audio",
                            formatAudioChannelLabel(
                                channelCount = activeMedia.audioChannelCount,
                                hasAudioTrack = !activeMedia.audioMime.isNullOrBlank()
                            )
                        )
                    }
                }
            }
        ) {
            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                snackbarHost = {
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier.navigationBarsPadding()
                    )
                },
                topBar = {
                    if (isWorkspaceVisible) {
                        CaptionWorkspaceTopToolbar(
                            canUndo = state.canUndo,
                            canRedo = state.canRedo,
                            isOpacityOpen = activeFloatingSlider == ActiveFloatingCaptionSlider.OPACITY,
                            isInfoOpen = showMediaInfoOverlay,
                            onBack = viewModel::openImportPanel,
                            onUndo = viewModel::undo,
                            onRedo = viewModel::redo,
                            onToggleOpacity = {
                                activeFloatingSlider = if (activeFloatingSlider == ActiveFloatingCaptionSlider.OPACITY) {
                                    ActiveFloatingCaptionSlider.NONE
                                } else ActiveFloatingCaptionSlider.OPACITY
                            },
                            onToggleInfo = { showMediaInfoOverlay = !showMediaInfoOverlay }
                        )
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .statusBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            NeumorphicIconButton(
                                onClick = {
                                    viewModel.saveProjectOnExit()
                                    onBack()
                                },
                                modifier = Modifier.testTag("caption_back_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = "Back",
                                    tint = FrameScopeColors.TextPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(14.dp))
                            Text(
                                text = stringResource(R.string.caption_tool_title),
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                color = FrameScopeColors.TextPrimary,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            ) { innerPadding ->
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .navigationBarsPadding()
                ) {
                    val maxWorkspaceHeightDp = (maxHeight * 0.48f).coerceIn(240.dp, 460.dp)
                    val maxWorkspaceWidthDp = maxWidth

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
                            verticalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            if (state.isLoadingMedia) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(16.dp),
                                    color = FrameScopeColors.CardSurface,
                                    border = BorderStroke(1.dp, FrameScopeColors.BorderSubtle)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(18.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            color = FrameScopeColors.SelectionBlue,
                                            modifier = Modifier.size(22.dp),
                                            strokeWidth = 2.5.dp
                                        )
                                        Text("Loading video…", color = FrameScopeColors.TextPrimary)
                                    }
                                }
                            }

                            // Show Import Media + Model Options + Recent Projects when importing
                            if (state.showImportPanel || state.media == null) {
                                ImportInterfaceCard(
                                    hasLoadedMedia = state.media != null,
                                    onPickAll = {
                                        videoGalleryLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                                        )
                                    },
                                    onPickVideo = {
                                        videoGalleryLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                                        )
                                    },
                                    onPickImage = {
                                        videoGalleryLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                                        )
                                    },
                                    onPickFromFile = {
                                        videoFileLauncher.launch(arrayOf("video/*"))
                                    },
                                    onCancelImport = viewModel::closeImportPanelIfLoaded
                                )

                                WhisperModelOptionsCard(
                                    snapshot = state.modelSnapshot,
                                    isImporting = state.isImportingModel,
                                    onImportModel = {
                                        pendingReplaceModelId = null
                                        modelImportLauncher.launch(arrayOf("application/octet-stream", "*/*"))
                                    },
                                    onReplaceModel = { id ->
                                        pendingReplaceModelId = id
                                        modelImportLauncher.launch(arrayOf("application/octet-stream", "*/*"))
                                    },
                                    onSelectModel = viewModel::selectModel,
                                    onRemoveModel = viewModel::removeModel
                                )

                                RecentProjectsSection(
                                    projects = state.recentProjects,
                                    thumbnails = state.projectThumbnails,
                                    onOpenSettings = { showProjectSettingsDialog = true },
                                    onOpenInGallery = { proj ->
                                        val path = proj.exportedFilePath?.takeIf { File(it).exists() }
                                        if (path != null) onPlayVideo(path)
                                        else viewModel.openProject(proj)
                                    },
                                    onOpenInfo = { proj -> viewingProjectInfo = proj },
                                    onEditProject = viewModel::openProject,
                                    onShareProject = { proj ->
                                        val target = proj.exportedFilePath?.let { File(it) }
                                        if (target != null && target.exists()) {
                                            val shareUri = androidx.core.content.FileProvider.getUriForFile(
                                                context,
                                                "${context.packageName}.fileprovider",
                                                target
                                            )
                                            val share = Intent(Intent.ACTION_SEND).apply {
                                                type = "video/mp4"
                                                putExtra(Intent.EXTRA_STREAM, shareUri)
                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            }
                                            context.startActivity(Intent.createChooser(share, "Share Caption Video"))
                                        } else {
                                            viewModel.openProject(proj)
                                        }
                                    },
                                    onRequestDelete = { proj -> pendingDeleteProject = proj }
                                )
                            }

                            val media = state.media
                            if (media != null && !state.showImportPanel) {
                                // Interactive Free-Aspect Workspace Canvas (touch drag + pinch zoom!)
                                // NO Canvas aspect ratio selector panel!
                                Box(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CaptionWorkspaceCanvas(
                                        media = media,
                                        segments = state.segments,
                                        config = state.config,
                                        isGreenScreenPreviewMode = state.isGreenScreenPreviewMode,
                                        overlayOpacity = state.overlayOpacity,
                                        isVideoPlaying = state.isVideoPlaying,
                                        videoVolume = state.videoVolume,
                                        currentPositionMs = state.currentVideoPositionMs,
                                        seekRequestMs = state.seekRequestMs,
                                        maxWorkspaceHeightDp = maxWorkspaceHeightDp,
                                        maxWorkspaceWidthDp = maxWorkspaceWidthDp,
                                        onPositionChanged = viewModel::updateVideoPosition,
                                        onSeekHandled = viewModel::clearSeekRequest,
                                        onPlaybackEnded = { viewModel.setVideoPlaying(false) },
                                        onTransformGestureStart = viewModel::beginTransformGesture,
                                        onTransformChanged = viewModel::updateCaptionTransform,
                                        onTransformGestureEnd = viewModel::commitTransformGesture
                                    )

                                    androidx.compose.animation.AnimatedVisibility(
                                        visible = activeFloatingSlider != ActiveFloatingCaptionSlider.NONE,
                                        enter = fadeIn() + slideInVertically { it / 2 },
                                        exit = fadeOut() + slideOutVertically { it / 2 },
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .padding(horizontal = 14.dp, vertical = 10.dp)
                                    ) {
                                        val isOpacity = activeFloatingSlider == ActiveFloatingCaptionSlider.OPACITY
                                        val sliderVal = if (isOpacity) state.overlayOpacity else state.videoVolume
                                        Surface(
                                            shape = RoundedCornerShape(18.dp),
                                            color = Color(0xBD101622),
                                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Icon(
                                                    imageVector = if (isOpacity) Icons.Rounded.Contrast
                                                    else if (state.videoVolume <= 0.01f) Icons.AutoMirrored.Rounded.VolumeOff
                                                    else Icons.AutoMirrored.Rounded.VolumeUp,
                                                    contentDescription = null,
                                                    tint = FrameScopeColors.ReadyGreen,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Text(
                                                    text = if (isOpacity) "Video" else "Volume",
                                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                                    color = Color.White
                                                )
                                                Slider(
                                                    value = sliderVal,
                                                    onValueChange = {
                                                        if (isOpacity) viewModel.setOverlayOpacity(it)
                                                        else viewModel.setVideoVolume(it)
                                                    },
                                                    valueRange = 0f..1f,
                                                    colors = SliderDefaults.colors(
                                                        thumbColor = Color.White,
                                                        activeTrackColor = FrameScopeColors.ReadyGreen
                                                    ),
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Text(
                                                    text = "${(sliderVal * 100).roundToInt()}%",
                                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                                    color = Color.White
                                                )
                                            }
                                        }
                                    }
                                }

                                // Crop-Tool-style Action Strip directly below workspace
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
                                        val isVolOpen = activeFloatingSlider == ActiveFloatingCaptionSlider.VOLUME
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (isVolOpen) FrameScopeColors.SelectionBlue else FrameScopeColors.InnerSurface,
                                            border = BorderStroke(
                                                1.dp,
                                                if (isVolOpen) FrameScopeColors.SelectionBlue else FrameScopeColors.BorderSubtle
                                            ),
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable {
                                                    activeFloatingSlider = if (isVolOpen) ActiveFloatingCaptionSlider.NONE
                                                    else ActiveFloatingCaptionSlider.VOLUME
                                                }
                                        ) {
                                            Box(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = if (state.videoVolume <= 0.01f) Icons.AutoMirrored.Rounded.VolumeOff
                                                    else Icons.AutoMirrored.Rounded.VolumeUp,
                                                    contentDescription = "Adjust video volume",
                                                    tint = if (isVolOpen) Color.White else FrameScopeColors.SelectionBlue,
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
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .clickable(onClick = viewModel::toggleVideoPlayPause)
                                            .testTag("caption_play_pause_button")
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = if (state.isVideoPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                                contentDescription = if (state.isVideoPlaying) "Pause" else "Play",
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
                                            color = if (state.isGreenScreenPreviewMode) FrameScopeColors.ReadyGreenBg else FrameScopeColors.SelectionBlueTint,
                                            border = BorderStroke(
                                                1.25.dp,
                                                if (state.isGreenScreenPreviewMode) FrameScopeColors.ReadyGreen else FrameScopeColors.SelectionBlue
                                            ),
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable(onClick = viewModel::toggleGreenScreenPreviewMode)
                                                .testTag("caption_toggle_green_preview")
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = if (state.isGreenScreenPreviewMode) Icons.Rounded.CropFree else Icons.Rounded.Visibility,
                                                    contentDescription = "Toggle green screen preview",
                                                    tint = if (state.isGreenScreenPreviewMode) FrameScopeColors.ReadyGreen else FrameScopeColors.SelectionBlue,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Text(
                                                    text = if (state.isGreenScreenPreviewMode) "#00FF00" else "Video",
                                                    style = MaterialTheme.typography.labelMedium.copy(
                                                        fontSize = 11.5.sp,
                                                        fontWeight = FontWeight.Bold
                                                    ),
                                                    color = FrameScopeColors.TextPrimary
                                                )
                                            }
                                        }
                                    }
                                }

                                // Simple playback scrubber (NO Trim & Split timeline!)
                                CaptionPlaybackScrubberCard(
                                    durationMs = media.durationMs,
                                    currentPositionMs = state.currentVideoPositionMs,
                                    segmentCount = state.segments.size,
                                    onSeek = viewModel::seekVideo
                                )

                                // 1. Whisper.cpp GGML Model Options
                                WhisperModelOptionsCard(
                                    snapshot = state.modelSnapshot,
                                    isImporting = state.isImportingModel,
                                    onImportModel = {
                                        pendingReplaceModelId = null
                                        modelImportLauncher.launch(arrayOf("application/octet-stream", "*/*"))
                                    },
                                    onReplaceModel = { id ->
                                        pendingReplaceModelId = id
                                        modelImportLauncher.launch(arrayOf("application/octet-stream", "*/*"))
                                    },
                                    onSelectModel = viewModel::selectModel,
                                    onRemoveModel = viewModel::removeModel
                                )

                                // 2. Combined Generate Speech & Export Green Screen MP4 Card
                                SpeechAndExportCard(
                                    isRecognizing = state.isRecognizing,
                                    progress = state.recognitionProgress,
                                    statusText = state.recognitionStatus,
                                    engineNote = state.lastEngineNote,
                                    outputWidth = state.outputWidth,
                                    outputHeight = state.outputHeight,
                                    exportJobs = state.exportJobs,
                                    onStartSpeech = ::triggerSpeechWithPermission,
                                    onCancelSpeech = viewModel::cancelSpeechRecognition,
                                    onExportGreenScreen = viewModel::startGreenScreenExport,
                                    onCancelExport = viewModel::cancelExportJob,
                                    onDismissExport = viewModel::dismissExportJob,
                                    onOpenExportedVideo = onPlayVideo
                                )

                                // 3. Choose Language Row (opens right-aligned floating searchable drawer)
                                ChooseLanguageCard(
                                    selectedLanguageName = state.config.outputLanguageName,
                                    onOpenDrawer = { showLanguageDrawer = true }
                                )

                                // 4. Exactly 6 Animation Styles
                                AnimationStyleCard(
                                    selected = state.config.animationStyle,
                                    onSelect = viewModel::selectAnimationStyle
                                )

                                // 5. Word View (1..5) & Fixed Visible Rows (1..5)
                                WordViewAndRowsCard(
                                    wordView = state.config.wordView,
                                    visibleRows = state.config.visibleRows,
                                    onSelectWordView = viewModel::selectWordView,
                                    onSelectVisibleRows = viewModel::selectVisibleRows
                                )

                                // 6. SRT Import & Download
                                SrtOptionsCard(
                                    segmentCount = state.segments.size,
                                    onImportSrt = {
                                        srtImportLauncher.launch(
                                            arrayOf(
                                                "application/x-subrip",
                                                "text/srt",
                                                "text/plain",
                                                "application/octet-stream"
                                            )
                                        )
                                    },
                                    onDownloadSrt = {
                                        val base = (state.currentProjectTitle ?: "captions").substringBeforeLast('.')
                                        srtExportLauncher.launch("${base}.srt")
                                    },
                                    onShareSrt = {
                                        val srt = viewModel.buildSrtContent()
                                        if (srt.isNotBlank()) {
                                            val share = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, srt)
                                            }
                                            context.startActivity(Intent.createChooser(share, "Share SRT Subtitles"))
                                        }
                                    }
                                )

                                // 7. Caption Segments (mirrors Word View x Visible Rows; no timestamps, no mini word chips)
                                CaptionSegmentsEditorCard(
                                    segments = state.segments,
                                    currentPositionMs = state.currentVideoPositionMs,
                                    config = state.config,
                                    onSeekToMs = viewModel::seekVideo,
                                    onAddSegment = viewModel::addCaptionSegmentAtPlayhead,
                                    onUpdatePageWords = viewModel::updateGroupedPageWords,
                                    onDeletePageWords = viewModel::deleteGroupedPageWords
                                )

                                Spacer(modifier = Modifier.height(10.dp))
                            }
                        }
                    }
                }
            }
        }
        }

        // Right-aligned floating vertical searchable Language Picker Drawer
        // Closes ONLY when tapping the left gap/scrim or pressing Back
        LanguagePickerFloatingDrawer(
            visible = showLanguageDrawer,
            selectedLanguageCode = state.config.outputLanguageCode,
            onSelectLanguage = viewModel::selectOutputLanguage,
            onDismiss = { showLanguageDrawer = false }
        )
    }
}

@Composable
private fun CaptionWorkspaceTopToolbar(
    canUndo: Boolean,
    canRedo: Boolean,
    isOpacityOpen: Boolean,
    isInfoOpen: Boolean,
    onBack: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onToggleOpacity: () -> Unit,
    onToggleInfo: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(FrameScopeColors.CardSurface)
            .statusBarsPadding()
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("caption_back_button")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Back",
                tint = FrameScopeColors.TextPrimary
            )
        }
        Text(
            text = stringResource(R.string.caption_tool_title),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, fontSize = 16.sp),
            color = FrameScopeColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        CaptionToolbarAction("Undo", Icons.AutoMirrored.Rounded.Undo, canUndo, false, "caption_undo_button", onUndo)
        CaptionToolbarAction("Redo", Icons.AutoMirrored.Rounded.Redo, canRedo, false, "caption_redo_button", onRedo)
        Box(
            modifier = Modifier
                .padding(horizontal = 2.dp)
                .width(1.dp)
                .height(26.dp)
                .background(FrameScopeColors.BorderSubtle)
        )
        CaptionToolbarAction("Video", Icons.Rounded.Contrast, true, isOpacityOpen, "caption_opacity_button", onToggleOpacity)
        CaptionToolbarAction("Info", Icons.Outlined.Info, true, isInfoOpen, "caption_info_button", onToggleInfo)
    }
}

@Composable
private fun CaptionToolbarAction(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    active: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    val tint = when {
        !enabled -> FrameScopeColors.TextMuted.copy(alpha = 0.5f)
        active -> FrameScopeColors.SelectionBlue
        else -> FrameScopeColors.TextPrimary
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(9.dp))
            .background(if (active) FrameScopeColors.SelectionBlueTint else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 5.dp, vertical = 4.dp)
            .testTag(testTag)
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(19.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
            ),
            color = tint
        )
    }
}


