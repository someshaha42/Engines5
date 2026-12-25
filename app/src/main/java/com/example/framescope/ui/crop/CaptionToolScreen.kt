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
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.draw.shadow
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
import com.example.framescope.caption.TinyAsrDependencyType
import com.example.framescope.caption.TinyAsrModelManager
import com.example.framescope.crop.CropExportJob
import com.example.framescope.crop.CropExportJobStatus
import com.example.framescope.crop.CropProjectRecord
import com.example.framescope.crop.formatAudioChannelLabel
import com.example.framescope.crop.formatMetadataBitrate
import com.example.framescope.crop.mapVideoCodecLabel
import com.example.framescope.crop.rememberVideoMetadataDetails
import com.example.framescope.ui.components.AeroGlassBackground
import com.example.framescope.ui.components.FloatingInfoItemRow
import com.example.framescope.ui.components.FloatingPassThroughInfoContainer
import com.example.framescope.ui.components.NeumorphicGlassCard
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
    var showProjectSettingsDialog by remember { mutableStateOf(false) }
    var pendingDeleteProject by remember { mutableStateOf<CropProjectRecord?>(null) }
    var viewingProjectInfo by remember { mutableStateOf<CropProjectRecord?>(null) }
    var pendingReplaceModelId by remember { mutableStateOf<String?>(null) }
    var pendingDepType by remember { mutableStateOf<TinyAsrDependencyType?>(null) }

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

    val depImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val depType = pendingDepType
        pendingDepType = null
        if (uri != null && depType != null) {
            viewModel.importDependency(depType, uri)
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

    BackHandler(enabled = !state.showImportPanel && state.media != null) {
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
                        FloatingInfoItemRow("Default Lang", "English (fixed default)")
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

                                TinyAsrModelOptionsCard(
                                    snapshot = state.modelSnapshot,
                                    isImporting = state.isImportingModel,
                                    onImportModel = {
                                        pendingReplaceModelId = null
                                        modelImportLauncher.launch(arrayOf("*/*"))
                                    },
                                    onReplaceModel = { id ->
                                        pendingReplaceModelId = id
                                        modelImportLauncher.launch(arrayOf("*/*"))
                                    },
                                    onSelectModel = viewModel::selectModel,
                                    onRemoveModel = viewModel::removeModel,
                                    onImportDependency = { depType ->
                                        pendingDepType = depType
                                        depImportLauncher.launch(arrayOf("*/*"))
                                    },
                                    onRemoveDependency = viewModel::removeDependency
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
                                // Prominent top-level Generate Speech action bar (immediately visible above canvas)
                                TopGenerateSpeechBar(
                                    isRecognizing = state.isRecognizing,
                                    progress = state.recognitionProgress,
                                    statusText = state.recognitionStatus,
                                    segmentCount = state.segments.size,
                                    onGenerateSpeech = ::triggerSpeechWithPermission,
                                    onCancel = viewModel::cancelSpeechRecognition
                                )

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

                                // 1. TinyASR Model Options
                                TinyAsrModelOptionsCard(
                                    snapshot = state.modelSnapshot,
                                    isImporting = state.isImportingModel,
                                    onImportModel = {
                                        pendingReplaceModelId = null
                                        modelImportLauncher.launch(arrayOf("*/*"))
                                    },
                                    onReplaceModel = { id ->
                                        pendingReplaceModelId = id
                                        modelImportLauncher.launch(arrayOf("*/*"))
                                    },
                                    onSelectModel = viewModel::selectModel,
                                    onRemoveModel = viewModel::removeModel,
                                    onImportDependency = { depType ->
                                        pendingDepType = depType
                                        depImportLauncher.launch(arrayOf("*/*"))
                                    },
                                    onRemoveDependency = viewModel::removeDependency
                                )

                                // 2. Speech Recognition Status & Diagnostics
                                SpeechRecognitionCard(
                                    isRecognizing = state.isRecognizing,
                                    progress = state.recognitionProgress,
                                    statusText = state.recognitionStatus,
                                    engineNote = state.lastEngineNote,
                                    detectedLanguage = state.detectedLanguage,
                                    onStart = ::triggerSpeechWithPermission,
                                    onCancel = viewModel::cancelSpeechRecognition
                                )

                                // 3. Text Output Options (No Translation)
                                TextOutputOptionsCard(
                                    selected = state.config.textOutputMode,
                                    onSelect = viewModel::selectTextOutputMode
                                )

                                // 5. Exactly 6 Animation Styles
                                AnimationStyleCard(
                                    selected = state.config.animationStyle,
                                    onSelect = viewModel::selectAnimationStyle
                                )

                                // 6 & 7. Word View & Visible Rows (Independent)
                                WordViewAndRowsCard(
                                    wordView = state.config.wordView,
                                    visibleRows = state.config.visibleRows,
                                    onSelectWordView = viewModel::selectWordView,
                                    onSelectVisibleRows = viewModel::selectVisibleRows
                                )

                                // Display, Visibility, Highlighting & Transform Controls
                                CaptionDisplayControlsCard(
                                    config = state.config,
                                    onToggleVisible = viewModel::toggleGlobalCaptionVisibility,
                                    onToggleHighlight = viewModel::toggleWordHighlighting,
                                    onTogglePill = viewModel::toggleBackgroundPill,
                                    onScaleChange = { nextScale ->
                                        viewModel.updateCaptionTransform(
                                            state.config.transform.offsetX,
                                            state.config.transform.offsetY,
                                            nextScale
                                        )
                                    },
                                    onResetTransform = viewModel::resetCaptionTransform,
                                    onTextColor = viewModel::setTextColor,
                                    onHighlightColor = viewModel::setHighlightColor
                                )

                                // 8. SRT Import & Download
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

                                // 4. Caption Segments & Individual Word Editor
                                CaptionSegmentsEditorCard(
                                    segments = state.segments,
                                    activeSegmentIndex = state.activeSegmentIndex,
                                    config = state.config,
                                    onPrevSegment = { viewModel.navigateSegment(-1) },
                                    onNextSegment = { viewModel.navigateSegment(1) },
                                    onSelectSegment = viewModel::selectAndJumpToSegment,
                                    onToggleSegmentVisibility = viewModel::toggleSegmentVisibility,
                                    onAddSegment = viewModel::addCaptionSegmentAtPlayhead,
                                    onUpdateSegment = viewModel::updateSegment,
                                    onDeleteSegment = viewModel::deleteSegment,
                                    onUpdateWord = viewModel::updateIndividualWord,
                                    onDeleteWord = viewModel::deleteIndividualWord
                                )

                                // Solid #00FF00 Green Screen Caption MP4 Export Card
                                CaptionGreenScreenExportCard(
                                    outputWidth = state.outputWidth,
                                    outputHeight = state.outputHeight,
                                    exportJobs = state.exportJobs,
                                    onExport = viewModel::startGreenScreenExport,
                                    onCancel = viewModel::cancelExportJob,
                                    onDismiss = viewModel::dismissExportJob,
                                    onOpenVideo = onPlayVideo
                                )

                                Spacer(modifier = Modifier.height(10.dp))
                            }
                        }
                    }
                }
            }
        }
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
private fun TopGenerateSpeechBar(
    isRecognizing: Boolean,
    progress: Float,
    statusText: String,
    segmentCount: Int,
    onGenerateSpeech: () -> Unit,
    onCancel: () -> Unit
) {
    NeumorphicGlassCard(
        cornerRadius = 16.dp,
        elevation = 4.dp,
        accentBorder = if (isRecognizing) FrameScopeColors.SelectionBlue else null,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("caption_top_generate_speech_bar")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (isRecognizing) {
                val pct = (progress * 100f).toInt().coerceIn(0, 100)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        color = FrameScopeColors.SelectionBlue,
                        strokeWidth = 2.2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = statusText.ifBlank { "Generating speech…" },
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = FrameScopeColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        LinearProgressIndicator(
                            progress = { progress.coerceIn(0f, 1f) },
                            color = FrameScopeColors.SelectionBlue,
                            trackColor = FrameScopeColors.InsetTrack,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp)
                                .height(5.dp)
                                .clip(RoundedCornerShape(50))
                        )
                    }
                    Text(
                        text = "$pct%",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFeatureSettings = "tnum",
                            fontWeight = FontWeight.Bold
                        ),
                        color = FrameScopeColors.SelectionBlue
                    )
                    IconButton(
                        onClick = onCancel,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("caption_top_cancel_speech_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Cancel speech generation",
                            tint = FrameScopeColors.SpecRedText,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onGenerateSpeech,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = FrameScopeColors.SelectionBlue),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("caption_top_generate_speech_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Generate Speech",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                        )
                    }
                    if (segmentCount > 0) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = FrameScopeColors.ReadyGreenBg,
                            border = BorderStroke(1.dp, FrameScopeColors.ReadyGreen.copy(alpha = 0.6f))
                        ) {
                            Text(
                                text = "$segmentCount ready",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = FrameScopeColors.ReadyGreen,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }
        }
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

@Composable
private fun CaptionGreenScreenExportCard(
    outputWidth: Int,
    outputHeight: Int,
    exportJobs: List<CropExportJob>,
    onExport: () -> Unit,
    onCancel: (String) -> Unit,
    onDismiss: (String) -> Unit,
    onOpenVideo: (String) -> Unit
) {
    NeumorphicGlassCard(
        cornerRadius = 18.dp,
        elevation = 5.dp,
        modifier = Modifier.testTag("caption_export_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Text(
                text = "Exports ONLY solid #00FF00 green screen with animated captions (original video is excluded).",
                style = MaterialTheme.typography.labelSmall,
                color = FrameScopeColors.ReadyGreen
            )
            Button(
                onClick = onExport,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(containerColor = FrameScopeColors.SelectionBlue),
                contentPadding = PaddingValues(vertical = 12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .shadow(8.dp, RoundedCornerShape(50), ambientColor = FrameScopeColors.SelectionBlue.copy(alpha = 0.4f))
                    .testTag("caption_export_button")
            ) {
                Icon(Icons.Rounded.Subtitles, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Export Green Screen MP4 (${outputWidth}×${outputHeight})",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                )
            }

            exportJobs.forEach { job ->
                val pct = (job.progress * 100f).toInt().coerceIn(0, 100)
                val color = when (job.status) {
                    CropExportJobStatus.COMPLETED -> FrameScopeColors.ReadyGreen
                    CropExportJobStatus.FAILED -> FrameScopeColors.SpecRedText
                    CropExportJobStatus.RUNNING -> FrameScopeColors.SelectionBlue
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = FrameScopeColors.InnerSurface,
                    border = BorderStroke(1.dp, color.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = job.statusText,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = FrameScopeColors.TextPrimary,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "$pct%",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = color
                            )
                        }
                        LinearProgressIndicator(
                            progress = { job.progress.coerceIn(0f, 1f) },
                            color = color,
                            trackColor = FrameScopeColors.InsetTrack,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(50))
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            when (job.status) {
                                CropExportJobStatus.RUNNING -> {
                                    TextButton(onClick = { onCancel(job.jobId) }) {
                                        Text("Cancel", color = FrameScopeColors.SpecRedText)
                                    }
                                }
                                CropExportJobStatus.COMPLETED -> {
                                    val path = job.outputPath
                                    if (path != null) {
                                        TextButton(onClick = { onOpenVideo(path) }) {
                                            Text("Open", color = FrameScopeColors.ReadyGreen, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    TextButton(onClick = { onDismiss(job.jobId) }) {
                                        Text("Dismiss")
                                    }
                                }
                                CropExportJobStatus.FAILED -> {
                                    TextButton(onClick = { onDismiss(job.jobId) }) {
                                        Text("Dismiss")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
