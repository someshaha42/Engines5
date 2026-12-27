package com.example.framescope.ui.crop

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.framescope.R
import com.example.framescope.caption.CaptionCanvasRenderer
import com.example.framescope.crop.CanvasAspectMode
import com.example.framescope.crop.CropMediaType
import com.example.framescope.crop.CropProjectRecord
import com.example.framescope.crop.ImportedMediaInfo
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
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

private enum class ActiveFloatingCaptionSlider {
    NONE,
    OPACITY,
    VOLUME
}

/**
 * Caption Tool — preserves 100% of the Crop Mode UI (import panel, recent projects,
 * crop canvas, toolbar, undo/redo, opacity/volume sliders, play/pause, preview,
 * aspect ratios, timeline/format, and Crop Export button in their exact original places)
 * and stacks ALL Caption Tool options directly BELOW the Crop Export button
 * (live animated captions render directly inside the top Crop preview canvas):
 *
 * 1. Whisper Model (.bin)
 * 2. Choose Mode (Text & Numbers vs Text, Numbers, Emoji & Symbol) — right above Generate Speech
 * 3. Generate Speech & Export Green Screen MP4
 * 4. Word Style (Aa aa, Aa Aa, aa aa, AA AA)
 * 5. Animation Style (6 Modes)
 * 6. Word View & Visible Rows
 * 7. SRT Subtitles
 * 8. Caption Segment (directly inline-editable continuous paragraph)
 */
@Composable
fun CaptionToolScreen(
    onBack: () -> Unit,
    onPlayVideo: (String) -> Unit
) {
    val context = LocalContext.current
    val viewModel: CropToolViewModel = viewModel(
        factory = CropToolViewModel.Factory(context.applicationContext)
    )
    val captionViewModel: CaptionToolViewModel = viewModel(
        factory = CaptionToolViewModel.Factory(context.applicationContext)
    )

    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val captionState by captionViewModel.uiState.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    var viewingRecentProjectId by rememberSaveable { mutableStateOf<String?>(null) }
    var viewingExportJobId by rememberSaveable { mutableStateOf<String?>(null) }
    var isLiveExportPreviewOpen by rememberSaveable { mutableStateOf(false) }
    var showProjectSettingsDialog by remember { mutableStateOf(false) }
    var pendingDeleteProject by remember { mutableStateOf<CropProjectRecord?>(null) }
    var viewingProjectInfo by remember { mutableStateOf<CropProjectRecord?>(null) }
    var activeFloatingSlider by remember { mutableStateOf(ActiveFloatingCaptionSlider.NONE) }
    var showMediaInfoOverlay by rememberSaveable { mutableStateOf(false) }
    var pendingReplaceModelId by remember { mutableStateOf<String?>(null) }
    var pendingSpeechAfterPermission by remember { mutableStateOf(false) }
    // Shadow Position pad always starts minimized and auto-collapses when leaving the area or closing the tool
    var isPositionExpanded by remember { mutableStateOf(false) }
    var scrollViewportTopPx by remember { mutableStateOf(0f) }
    var scrollViewportBottomPx by remember { mutableStateOf(Float.MAX_VALUE) }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        if (pendingSpeechAfterPermission) {
            pendingSpeechAfterPermission = false
            captionViewModel.startSpeechRecognition(forceRestart = true)
        }
    }

    fun triggerSpeechWithPermission() {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            captionViewModel.startSpeechRecognition(forceRestart = true)
        } else {
            pendingSpeechAfterPermission = true
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val galleryPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            viewModel.importMedia(uri)
        }
    }

    val fileManagerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            viewModel.importMedia(uri)
        }
    }

    val modelMultiImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            captionViewModel.importModels(uris)
        }
    }

    val modelReplaceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val replaceId = pendingReplaceModelId
        pendingReplaceModelId = null
        if (uri != null && replaceId != null) {
            captionViewModel.replaceModel(replaceId, uri)
        }
    }

    val fontImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) captionViewModel.importFont(uri, isEmoji = false)
    }

    val emojiImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) captionViewModel.importFont(uri, isEmoji = true)
    }

    val srtImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) captionViewModel.importSrtFromUri(uri)
    }

    val srtExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-subrip")
    ) { uri ->
        if (uri != null) captionViewModel.writeSrtToUri(uri)
    }

    // Keep CaptionToolViewModel synced with active Crop Tool media/project
    LaunchedEffect(state.media?.uri, state.currentProjectId) {
        val activeMedia = state.media ?: return@LaunchedEffect
        captionViewModel.attachMedia(
            media = activeMedia,
            projectId = state.currentProjectId,
            projectTitle = state.currentProjectTitle,
            localCopyPath = state.currentLocalCopyPath
        )
    }

    // Automatically crop empty top/bottom space into Free aspect ratio whenever
    // speech generation or Word View / Visible Rows changes compute a new auto-fit rect.
    LaunchedEffect(captionState.pendingAutoCropRect) {
        val rect = captionState.pendingAutoCropRect ?: return@LaunchedEffect
        viewModel.applyAutoFreeCropRect(rect)
        captionViewModel.consumePendingAutoCropRect()
    }

    LaunchedEffect(state.showImportPanel) {
        if (state.showImportPanel) {
            activeFloatingSlider = ActiveFloatingCaptionSlider.NONE
            showMediaInfoOverlay = false
            isLiveExportPreviewOpen = false
            isPositionExpanded = false
            viewModel.refreshRecentProjects()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            isPositionExpanded = false
            viewModel.saveProjectOnExit()
            captionViewModel.commitParagraphEdit()
            captionViewModel.saveProjectOnExit()
        }
    }

    var pendingNotificationAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        pendingNotificationAction?.invoke()
        pendingNotificationAction = null
    }

    fun runWithExportNotificationPermission(action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingNotificationAction = action
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            action()
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                isPositionExpanded = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            isPositionExpanded = false
        }
    }
    LaunchedEffect(state.shareExportReady, lifecycleOwner) {
        if (state.shareExportReady == null) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val latest = viewModel.uiState.value.shareExportReady ?: return@repeatOnLifecycle
            if (viewingRecentProjectId != null) {
                viewingRecentProjectId = latest.updatedProject.id
            }
            val shareUri = runCatching { Uri.parse(latest.shareUriString) }.getOrNull()
            viewModel.consumeShareReadyEvent()
            if (shareUri != null) {
                val err = launchCaptionShareSheet(context, shareUri, latest.mimeType)
                if (err != null) {
                    snackbarHostState.showSnackbar(err)
                }
            }
        }
    }

    LaunchedEffect(state.message) {
        val msg = state.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearMessage()
    }

    LaunchedEffect(captionState.message) {
        val msg = captionState.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        captionViewModel.clearMessage()
    }

    BackHandler(enabled = state.isPreviewMode && viewingRecentProjectId == null && viewingExportJobId == null && !isLiveExportPreviewOpen) {
        viewModel.exitPreviewMode()
    }

    BackHandler(enabled = !state.isPreviewMode && !state.showImportPanel && state.media != null && viewingRecentProjectId == null && viewingExportJobId == null && !isLiveExportPreviewOpen) {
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
                    text = "Remove \"${project.title}\" from Recent Projects history? Your files saved in the Gallery will not be deleted.",
                    color = FrameScopeColors.TextSecondary
                )
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingDeleteProject = null },
                    modifier = Modifier.testTag("caption_cancel_delete_project_button")
                ) {
                    Text("Cancel", color = FrameScopeColors.TextSecondary)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteProject(project.id)
                        captionViewModel.deleteProject(project.id)
                        pendingDeleteProject = null
                    },
                    modifier = Modifier.testTag("caption_confirm_delete_project_button")
                ) {
                    Text("Remove", color = FrameScopeColors.SpecRedText, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    viewingProjectInfo?.let { proj ->
        val targetPathOrUri = remember(proj) {
            proj.exportedFilePath?.takeIf { File(it).exists() }
                ?: proj.localCopyPath?.takeIf { File(it).exists() }
                ?: proj.exportedGalleryUriString
                ?: proj.sourceUriString
        }
        val fallbackW = if (proj.exportedWidth > 0) proj.exportedWidth else proj.outputWidth
        val fallbackH = if (proj.exportedHeight > 0) proj.exportedHeight else proj.outputHeight
        val metadata = rememberVideoMetadataDetails(
            context = context,
            filePathOrUri = targetPathOrUri,
            fallbackWidth = fallbackW,
            fallbackHeight = fallbackH,
            isImage = proj.mediaType != CropMediaType.VIDEO
        )
        AlertDialog(
            onDismissRequest = { viewingProjectInfo = null },
            containerColor = FrameScopeColors.BackgroundSecondary,
            shape = RoundedCornerShape(20.dp),
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        tint = FrameScopeColors.SelectionBlue,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = "Metadata Info",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = FrameScopeColors.TextPrimary
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column {
                        Text("Bitrate", style = MaterialTheme.typography.labelSmall, color = FrameScopeColors.TextMuted)
                        Text(metadata.bitrateText, style = MaterialTheme.typography.bodyMedium, color = FrameScopeColors.TextPrimary)
                    }
                    Column {
                        Text("Codec", style = MaterialTheme.typography.labelSmall, color = FrameScopeColors.TextMuted)
                        Text(metadata.codecText, style = MaterialTheme.typography.bodyMedium, color = FrameScopeColors.TextPrimary)
                    }
                    Column {
                        Text("Size", style = MaterialTheme.typography.labelSmall, color = FrameScopeColors.TextMuted)
                        Text(metadata.sizeText, style = MaterialTheme.typography.bodyMedium, color = FrameScopeColors.TextPrimary)
                    }
                    Column {
                        Text("Resolution", style = MaterialTheme.typography.labelSmall, color = FrameScopeColors.TextMuted)
                        Text(metadata.resolutionText, style = MaterialTheme.typography.bodyMedium, color = FrameScopeColors.TextPrimary)
                    }
                    Column {
                        Text("Audio Channel", style = MaterialTheme.typography.labelSmall, color = FrameScopeColors.TextMuted)
                        Text(metadata.audioChannelText, style = MaterialTheme.typography.bodyMedium, color = FrameScopeColors.TextPrimary)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewingProjectInfo = null }) {
                    Text("Close", color = FrameScopeColors.SelectionBlue, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    val isWorkspaceEditingVisible = state.media != null && !state.showImportPanel

    AeroGlassBackground {
        FloatingPassThroughInfoContainer(
            visible = showMediaInfoOverlay && isWorkspaceEditingVisible && state.media != null,
            onDismiss = { showMediaInfoOverlay = false },
            overlayTestTag = "caption_media_info_overlay",
            overlayPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 86.dp, bottom = 20.dp),
            overlayAlignment = Alignment.Center,
            maxOverlayHeightFraction = 0.68f,
            infoContent = {
                val activeMedia = state.media
                if (activeMedia != null) {
                    CaptionMediaInfoOverlayContent(
                        media = activeMedia,
                        modelName = captionState.modelSnapshot.selectedModel?.displayName ?: "Not imported"
                    )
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
                    if (isWorkspaceEditingVisible) {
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
                                    captionViewModel.saveProjectOnExit()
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
                        .onGloballyPositioned { coords ->
                            val r = coords.boundsInRoot()
                            scrollViewportTopPx = r.top
                            scrollViewportBottomPx = r.bottom
                        }
                ) {
                    val maxWorkspaceHeightDp = (maxHeight * 0.46f).coerceIn(220.dp, 460.dp)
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
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(20.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            color = FrameScopeColors.SelectionBlue,
                                            modifier = Modifier.size(24.dp),
                                            strokeWidth = 2.5.dp
                                        )
                                        Text(
                                            text = "Inspecting media…",
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = FrameScopeColors.TextPrimary
                                        )
                                    }
                                }
                            }

                            if (state.showImportPanel || state.media == null) {
                                ImportInterfaceCard(
                                    hasLoadedMedia = state.media != null,
                                    importSupport = state.cropCapabilities.importSupport,
                                    onPickAll = {
                                        galleryPickerLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                                        )
                                    },
                                    onPickVideo = {
                                        galleryPickerLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                                        )
                                    },
                                    onPickImage = {
                                        galleryPickerLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    },
                                    onPickFromFile = {
                                        fileManagerLauncher.launch(arrayOf("image/*", "video/*"))
                                    },
                                    onCancelImport = viewModel::closeImportPanelIfLoaded
                                )

                                WhisperModelOptionsCard(
                                    snapshot = captionState.modelSnapshot,
                                    isImporting = captionState.isImportingModel,
                                    onImportModel = {
                                        pendingReplaceModelId = null
                                        modelMultiImportLauncher.launch(arrayOf("*/*"))
                                    },
                                    onReplaceModel = { id ->
                                        pendingReplaceModelId = id
                                        modelReplaceLauncher.launch(arrayOf("*/*"))
                                    },
                                    onSelectModel = captionViewModel::selectModel,
                                    onRemoveModel = captionViewModel::removeModel
                                )

                                if (state.isSharingProjectExport && viewingRecentProjectId == null) {
                                    val pct = (state.shareExportProgress * 100f).toInt().coerceIn(0, 100)
                                    NeumorphicGlassCard(
                                        cornerRadius = 18.dp,
                                        elevation = 5.dp,
                                        accentBorder = FrameScopeColors.SelectionBlue,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 12.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = if (state.sharingProjectTitle.isNotBlank()) {
                                                        "Exporting ${state.sharingProjectTitle} to share…"
                                                    } else {
                                                        state.shareExportStatus.ifBlank { "Exporting to share…" }
                                                    },
                                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                                    color = FrameScopeColors.TextPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(
                                                    text = "$pct%",
                                                    style = MaterialTheme.typography.labelLarge.copy(
                                                        fontFeatureSettings = "tnum",
                                                        fontWeight = FontWeight.Bold
                                                    ),
                                                    color = FrameScopeColors.SelectionBlue
                                                )
                                            }
                                            LinearProgressIndicator(
                                                progress = { state.shareExportProgress.coerceIn(0f, 1f) },
                                                color = FrameScopeColors.SelectionBlue,
                                                trackColor = FrameScopeColors.InsetTrack,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(6.dp)
                                                    .clip(RoundedCornerShape(50))
                                            )
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = state.shareExportStatus.ifBlank { "Processing…" },
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = FrameScopeColors.TextSecondary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                TextButton(
                                                    onClick = viewModel::cancelShareProjectExport,
                                                    modifier = Modifier.minimumInteractiveComponentSize()
                                                ) {
                                                    Text(
                                                        text = "Cancel",
                                                        color = FrameScopeColors.SpecRedText,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                RecentProjectsSection(
                                    projects = state.recentProjects,
                                    thumbnails = state.projectThumbnails,
                                    activeExportCounts = state.activeExportCountsByProject,
                                    onOpenSettings = { showProjectSettingsDialog = true },
                                    onOpenInGallery = { project -> viewingRecentProjectId = project.id },
                                    onOpenInfo = { project -> viewingProjectInfo = project },
                                    onEditProject = viewModel::openProject,
                                    onShareProject = { proj ->
                                        runWithExportNotificationPermission {
                                            viewModel.shareProjectFromViewer(proj) { shareUri, mimeType, _ ->
                                                val err = launchCaptionShareSheet(context, shareUri, mimeType)
                                                if (err != null) {
                                                    coroutineScope.launch { snackbarHostState.showSnackbar(err) }
                                                }
                                            }
                                        }
                                    },
                                    onRequestDelete = { project -> pendingDeleteProject = project }
                                )
                            }

                            val media = state.media
                            if (media != null && !state.showImportPanel) {
                                // === 100% FULL CROP MODE OPTIONS (verbatim order) ===
                                if (state.showCanvasOptions && state.canvasAspectMode == CanvasAspectMode.CUSTOM && !state.isPreviewMode) {
                                    CanvasAspectOptionsBar(
                                        customWidth = state.customCanvasWidth,
                                        customHeight = state.customCanvasHeight,
                                        onCustomChanged = viewModel::updateCustomCanvasRatio,
                                        onClose = viewModel::closeCanvasOptions
                                    )
                                }

                                Box(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CropWorkspaceCanvas(
                                        media = media,
                                        previewBitmap = state.previewBitmap,
                                        cropRect = state.cropRect,
                                        zoom = state.zoom,
                                        panOffset = state.panOffset,
                                        isZoomEnabled = false,
                                        isPreviewMode = state.isPreviewMode,
                                        canvasAspectRatio = state.activeCanvasAspectRatio,
                                        cropCompositionAspectRatio = state.cropCompositionAspectRatio,
                                        lockedAspectRatio = state.activeAspectRatioValue,
                                        maxWorkspaceHeightDp = maxWorkspaceHeightDp,
                                        isVideoPlaying = state.isVideoPlaying,
                                        videoVolume = state.videoVolume,
                                        outsideOverlayOpacity = state.outsideOverlayOpacity,
                                        trimStartMs = state.trimStartMs,
                                        trimEndMs = state.trimEndMs,
                                        seekRequestMs = state.seekRequestMs,
                                        onCropGestureStart = viewModel::beginCropGesture,
                                        onCropGestureEnd = viewModel::commitCropGesture,
                                        onCropChanged = viewModel::updateCropRect,
                                        onTransformChanged = viewModel::updateTransform,
                                        onPanChanged = viewModel::updatePan,
                                        onVideoPositionChanged = viewModel::updateVideoPosition,
                                        onSeekHandled = viewModel::clearSeekRequest,
                                        onVideoPlaybackEnded = { viewModel.setVideoPlaying(false) },
                                        mainSegments = emptyList(),
                                        pipTracks = emptyList(),
                                        selectedTrackId = MAIN_TRACK_ID,
                                        currentTimelinePositionMs = state.currentVideoPositionMs,
                                        isTimelineScrubbing = state.isTimelineScrubbing,
                                        showSolidGreenBackground = true,
                                        overlayContent = if (media.mediaType == CropMediaType.VIDEO && captionState.segments.isNotEmpty()) {
                                            {
                                                Canvas(modifier = Modifier.fillMaxSize()) {
                                                    drawIntoCanvas { canvas ->
                                                        CaptionCanvasRenderer.drawFrame(
                                                            canvas = canvas.nativeCanvas,
                                                            width = size.width.toInt().coerceAtLeast(1),
                                                            height = size.height.toInt().coerceAtLeast(1),
                                                            segments = captionState.segments,
                                                            positionMs = state.currentVideoPositionMs,
                                                            config = captionState.config,
                                                            fillSolidGreenBackground = false,
                                                            drawBoundsGuide = false,
                                                            textTypeface = captionState.textTypeface,
                                                            emojiTypeface = captionState.emojiTypeface
                                                        )
                                                    }
                                                }
                                            }
                                        } else {
                                            null
                                        }
                                    )

                                    val effectiveSlider = when {
                                        activeFloatingSlider == ActiveFloatingCaptionSlider.VOLUME && media.mediaType != CropMediaType.VIDEO ->
                                            ActiveFloatingCaptionSlider.NONE
                                        else -> activeFloatingSlider
                                    }

                                    androidx.compose.animation.AnimatedVisibility(
                                        visible = effectiveSlider != ActiveFloatingCaptionSlider.NONE,
                                        enter = fadeIn() + slideInVertically { it / 2 },
                                        exit = fadeOut() + slideOutVertically { it / 2 },
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .padding(horizontal = 14.dp, vertical = 10.dp)
                                    ) {
                                        val isOpacitySlider = effectiveSlider == ActiveFloatingCaptionSlider.OPACITY
                                        val sliderValue = if (isOpacitySlider) state.outsideOverlayOpacity else state.videoVolume
                                        val sliderPct = (sliderValue * 100f).roundToInt().coerceIn(0, 100)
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
                                                    imageVector = if (isOpacitySlider) {
                                                        Icons.Rounded.Contrast
                                                    } else if (state.videoVolume <= 0.01f) {
                                                        Icons.AutoMirrored.Rounded.VolumeOff
                                                    } else {
                                                        Icons.AutoMirrored.Rounded.VolumeUp
                                                    },
                                                    contentDescription = if (isOpacitySlider) "Outside mask opacity" else "Video volume",
                                                    tint = FrameScopeColors.SelectionBlue,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Text(
                                                    text = if (isOpacitySlider) "Opacity" else "Volume",
                                                    style = MaterialTheme.typography.labelMedium.copy(
                                                        fontWeight = FontWeight.SemiBold,
                                                        fontSize = 11.5.sp
                                                    ),
                                                    color = Color.White,
                                                    maxLines = 1
                                                )
                                                Slider(
                                                    value = sliderValue.coerceIn(0f, 1f),
                                                    onValueChange = { nextVal ->
                                                        if (isOpacitySlider) viewModel.setOutsideOverlayOpacity(nextVal)
                                                        else viewModel.setVideoVolume(nextVal)
                                                    },
                                                    valueRange = 0f..1f,
                                                    colors = SliderDefaults.colors(
                                                        thumbColor = Color.White,
                                                        activeTrackColor = FrameScopeColors.SelectionBlue,
                                                        inactiveTrackColor = Color.White.copy(alpha = 0.26f)
                                                    ),
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Text(
                                                    text = "$sliderPct%",
                                                    style = MaterialTheme.typography.labelMedium.copy(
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

                                // Crop Mode Action Strip directly below Workspace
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
                                        if (media.mediaType == CropMediaType.VIDEO) {
                                            val isVolumeOpen = activeFloatingSlider == ActiveFloatingCaptionSlider.VOLUME
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = if (isVolumeOpen) FrameScopeColors.SelectionBlue else FrameScopeColors.InnerSurface,
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (isVolumeOpen) FrameScopeColors.SelectionBlue else FrameScopeColors.BorderSubtle
                                                ),
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .clickable {
                                                        activeFloatingSlider = if (isVolumeOpen) ActiveFloatingCaptionSlider.NONE
                                                        else ActiveFloatingCaptionSlider.VOLUME
                                                    }
                                                    .testTag("caption_crop_volume_button")
                                            ) {
                                                Box(
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        imageVector = if (state.videoVolume <= 0.01f) {
                                                            Icons.AutoMirrored.Rounded.VolumeOff
                                                        } else {
                                                            Icons.AutoMirrored.Rounded.VolumeUp
                                                        },
                                                        contentDescription = "Adjust video volume",
                                                        tint = if (isVolumeOpen) Color.White else FrameScopeColors.SelectionBlue,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (media.mediaType == CropMediaType.VIDEO) {
                                        Surface(
                                            shape = CircleShape,
                                            color = FrameScopeColors.SelectionBlueTint,
                                            border = BorderStroke(1.5.dp, FrameScopeColors.SelectionBlue),
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .size(44.dp)
                                                .clip(CircleShape)
                                                .clickable(onClick = viewModel::toggleVideoPlayPause)
                                                .testTag("caption_crop_play_pause_button")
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
                                    }

                                    Row(
                                        modifier = Modifier.weight(1f),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (isLiveExportPreviewOpen) FrameScopeColors.SelectionBlue else FrameScopeColors.SelectionBlueTint,
                                            border = BorderStroke(1.25.dp, FrameScopeColors.SelectionBlue),
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable {
                                                    if (state.isVideoPlaying) viewModel.toggleVideoPlayPause()
                                                    activeFloatingSlider = ActiveFloatingCaptionSlider.NONE
                                                    showMediaInfoOverlay = false
                                                    isLiveExportPreviewOpen = true
                                                }
                                                .testTag("caption_crop_player_preview_button")
                                        ) {
                                            Box(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.CropFree,
                                                    contentDescription = "Preview export in player",
                                                    tint = if (isLiveExportPreviewOpen) Color.White else FrameScopeColors.SelectionBlue,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }

                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (state.isPreviewMode) FrameScopeColors.SelectionBlue else FrameScopeColors.SelectionBlueTint,
                                            border = BorderStroke(1.25.dp, FrameScopeColors.SelectionBlue),
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable(onClick = viewModel::togglePreviewMode)
                                                .testTag("caption_crop_preview_button")
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Visibility,
                                                    contentDescription = "Preview cropped area",
                                                    tint = if (state.isPreviewMode) Color.White else FrameScopeColors.SelectionBlue,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Text(
                                                    text = "Preview",
                                                    style = MaterialTheme.typography.labelMedium.copy(
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.Bold
                                                    ),
                                                    color = if (state.isPreviewMode) Color.White else FrameScopeColors.TextPrimary,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }

                                AspectRatioSection(
                                    selected = state.aspectRatio,
                                    customWidth = state.customAspectWidth,
                                    customHeight = state.customAspectHeight,
                                    customError = state.customAspectError,
                                    enabled = true,
                                    aspectRatioSupport = state.aspectRatioSupport,
                                    onSelectRatio = viewModel::selectAspectRatio,
                                    onCustomChanged = viewModel::updateCustomAspectRatio
                                )

                                if (media.mediaType == CropMediaType.VIDEO) {
                                    VideoTimelineSection(
                                        durationMs = media.durationMs,
                                        trimStartMs = state.trimStartMs,
                                        trimEndMs = state.trimEndMs,
                                        currentPositionMs = state.currentVideoPositionMs,
                                        onSeek = viewModel::seekVideo,
                                        onTrimRangeChanged = viewModel::updateTrimRange,
                                        onScrubStart = viewModel::beginTimelineScrub,
                                        onScrubTo = viewModel::scrubTimelineTo,
                                        onScrubEnd = viewModel::endTimelineScrub
                                    )
                                } else {
                                    ImageFormatSection(
                                        options = media.imageExportOptions,
                                        selected = state.selectedImageFormat,
                                        onSelect = viewModel::selectImageFormat
                                    )
                                }

                                val formatLabel = if (media.mediaType == CropMediaType.VIDEO) {
                                    "MP4"
                                } else {
                                    state.selectedImageFormat?.label ?: "PNG"
                                }
                                CutoutCropExportActionCard(
                                    exportJobs = state.projectExportJobs,
                                    matchingExistingJob = state.matchingExistingExportJob,
                                    isMatchingPersistedCompleted = state.isMatchingPersistedExportCompleted,
                                    highlightedExportJobId = state.highlightedExportJobId,
                                    formatLabel = formatLabel,
                                    outputWidth = state.outputWidth,
                                    outputHeight = state.outputHeight,
                                    onExport = { runWithExportNotificationPermission(viewModel::startExport) },
                                    onCancelExportJob = viewModel::cancelExportJob,
                                    onDismissExportJob = viewModel::dismissExportJob,
                                    onOpenExportJob = { job ->
                                        if (viewModel.isExportJobAvailable(job)) {
                                            viewingExportJobId = job.jobId
                                        }
                                    },
                                    onEditExportJob = viewModel::restoreExportHistoryItemForEdit
                                )

                                // === BELOW CROP EXPORT BUTTON: CAPTION TOOL OPTIONS ===

                                // 1. Whisper Model (.bin)
                                WhisperModelOptionsCard(
                                    snapshot = captionState.modelSnapshot,
                                    isImporting = captionState.isImportingModel,
                                    onImportModel = {
                                        isPositionExpanded = false
                                        pendingReplaceModelId = null
                                        modelMultiImportLauncher.launch(arrayOf("*/*"))
                                    },
                                    onReplaceModel = { id ->
                                        isPositionExpanded = false
                                        pendingReplaceModelId = id
                                        modelReplaceLauncher.launch(arrayOf("*/*"))
                                    },
                                    onSelectModel = { id ->
                                        isPositionExpanded = false
                                        captionViewModel.selectModel(id)
                                    },
                                    onRemoveModel = { id ->
                                        isPositionExpanded = false
                                        captionViewModel.removeModel(id)
                                    }
                                )

                                // Language selector floating vertical tab (English default, Hindi, Bengali)
                                CaptionLanguageTabCard(
                                    selectedLanguage = captionState.config.targetLanguage,
                                    onSelectLanguage = { lang ->
                                        isPositionExpanded = false
                                        captionViewModel.selectTargetLanguage(lang)
                                    },
                                    onOpenMenu = { isPositionExpanded = false }
                                )

                                // 3. Choose Mode — directly ABOVE Generate Speech
                                CaptionChooseModeCard(
                                    selectedMode = captionState.config.generationMode,
                                    onSelectMode = { mode ->
                                        isPositionExpanded = false
                                        captionViewModel.selectGenerationMode(mode)
                                    }
                                )

                                // 4. Generate Speech & Export Green Screen MP4
                                SpeechAndExportCard(
                                    isRecognizing = captionState.isRecognizing,
                                    progress = captionState.recognitionProgress,
                                    statusText = captionState.recognitionStatus,
                                    engineNote = captionState.lastEngineNote,
                                    outputWidth = captionState.outputWidth,
                                    outputHeight = captionState.outputHeight,
                                    exportJobs = captionState.exportJobs,
                                    onStartSpeech = {
                                        isPositionExpanded = false
                                        triggerSpeechWithPermission()
                                    },
                                    onCancelSpeech = captionViewModel::cancelSpeechRecognition,
                                    onExportGreenScreen = {
                                        isPositionExpanded = false
                                        captionViewModel.startGreenScreenExport()
                                    },
                                    onCancelExport = captionViewModel::cancelExportJob,
                                    onDismissExport = captionViewModel::dismissExportJob,
                                    onOpenExportedVideo = { path ->
                                        isPositionExpanded = false
                                        onPlayVideo(path)
                                    }
                                )

                                // 5. Word Style (Aa aa, Aa Aa, aa aa, AA AA)
                                CaptionWordStyleCard(
                                    selectedStyle = captionState.config.wordStyle,
                                    onSelectStyle = { style ->
                                        isPositionExpanded = false
                                        captionViewModel.selectWordStyle(style)
                                    }
                                )

                                // 6. Animation Style (10 Modes) with conditional color swatch
                                AnimationStyleCard(
                                    selected = captionState.config.animationStyle,
                                    accentColorArgb = captionState.config.activeAnimationAccentColorArgb(),
                                    onSelect = { style ->
                                        isPositionExpanded = false
                                        captionViewModel.selectAnimationStyle(style)
                                    },
                                    onAccentColorChange = captionViewModel::updateAnimationAccentColor,
                                    onOpenColorPicker = { isPositionExpanded = false }
                                )

                                // Stroke, Shadow & collapsible Shadow Position (with custom HSV Color Picker)
                                StrokeShadowPositionCard(
                                    config = captionState.config,
                                    isPositionExpanded = isPositionExpanded,
                                    onPositionExpandedChange = { expanded -> isPositionExpanded = expanded },
                                    onStrokeWidthChange = captionViewModel::updateStrokeWidthLive,
                                    onStrokeColorChange = captionViewModel::updateStrokeColor,
                                    onShadowStrengthChange = captionViewModel::updateShadowStrengthLive,
                                    onShadowColorChange = captionViewModel::updateShadowColor,
                                    onShadowOffsetChange = captionViewModel::updateShadowOffsetLive,
                                    onResetShadowOffset = captionViewModel::resetShadowOffset,
                                    onCommitStyleEdit = captionViewModel::commitStyleGesture,
                                    positionModifier = Modifier.onGloballyPositioned { coords ->
                                        if (isPositionExpanded) {
                                            val r = coords.boundsInRoot()
                                            val scrolledOut = r.bottom < scrollViewportTopPx || r.top > scrollViewportBottomPx
                                            if (scrolledOut) {
                                                isPositionExpanded = false
                                            }
                                        }
                                    }
                                )

                                // Word View (1..5), Visible Rows (1..5) & Bounded Caption Zoom Limit
                                WordViewAndRowsCard(
                                    wordView = captionState.config.wordView,
                                    visibleRows = captionState.config.visibleRows,
                                    currentScale = captionState.config.transform.scale,
                                    maxScale = captionState.maxCaptionScale,
                                    hasCaptions = captionState.segments.isNotEmpty(),
                                    onSelectWordView = { wv ->
                                        isPositionExpanded = false
                                        captionViewModel.selectWordView(wv)
                                    },
                                    onSelectVisibleRows = { vr ->
                                        isPositionExpanded = false
                                        captionViewModel.selectVisibleRows(vr)
                                    },
                                    onScaleChanged = { s ->
                                        isPositionExpanded = false
                                        captionViewModel.updateCaptionScaleLive(s)
                                    },
                                    onScaleChangeFinished = captionViewModel::commitTransformGesture
                                )

                                // Side-by-side Choose Font & Choose Emoji (no headline)
                                CaptionFontEmojiCard(
                                    snapshot = captionState.fontSnapshot,
                                    onPickNewFont = {
                                        isPositionExpanded = false
                                        fontImportLauncher.launch(arrayOf("*/*"))
                                    },
                                    onSelectFont = { id ->
                                        isPositionExpanded = false
                                        captionViewModel.selectFont(id, isEmoji = false)
                                    },
                                    onRemoveFont = { id ->
                                        isPositionExpanded = false
                                        captionViewModel.removeFont(id, isEmoji = false)
                                    },
                                    onPickNewEmoji = {
                                        isPositionExpanded = false
                                        emojiImportLauncher.launch(arrayOf("*/*"))
                                    },
                                    onSelectEmoji = { id ->
                                        isPositionExpanded = false
                                        captionViewModel.selectFont(id, isEmoji = true)
                                    },
                                    onRemoveEmoji = { id ->
                                        isPositionExpanded = false
                                        captionViewModel.removeFont(id, isEmoji = true)
                                    }
                                )

                                // 8. SRT Import & Download
                                SrtOptionsCard(
                                    segmentCount = captionState.segments.size,
                                    onImportSrt = {
                                        isPositionExpanded = false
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
                                        isPositionExpanded = false
                                        val base = (state.currentProjectTitle ?: "captions").substringBeforeLast('.')
                                        srtExportLauncher.launch("${base}.srt")
                                    },
                                    onShareSrt = {
                                        isPositionExpanded = false
                                        val srt = captionViewModel.buildSrtContent()
                                        if (srt.isNotBlank()) {
                                            val share = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, srt)
                                            }
                                            context.startActivity(Intent.createChooser(share, "Share SRT Subtitles"))
                                        }
                                    }
                                )

                                // 8. Unified Caption Segment (directly inline-editable continuous paragraph)
                                CaptionSegmentsEditorCard(
                                    segments = captionState.segments,
                                    config = captionState.config,
                                    onBeginParagraphEdit = {
                                        isPositionExpanded = false
                                        captionViewModel.beginParagraphEdit()
                                    },
                                    onUpdateParagraphLive = captionViewModel::updateParagraphTextLive,
                                    onCommitParagraphEdit = captionViewModel::commitParagraphEdit
                                )

                                Spacer(modifier = Modifier.height(10.dp))
                            }
                        }
                    }
                }
            }

            val activeLivePreviewProject = remember(isLiveExportPreviewOpen) {
                if (isLiveExportPreviewOpen) viewModel.buildLivePreviewProjectRecord() else null
            }
            val activeExportJob = viewingExportJobId?.let { jobId ->
                state.projectExportJobs.firstOrNull { it.jobId == jobId }
            }
            val activeExportViewerProject = activeExportJob?.let { job ->
                viewModel.buildViewerRecordPure(job)
            }
            val activeRecentViewerProject = viewingRecentProjectId?.let { selectedId ->
                state.recentProjects.firstOrNull { it.id == selectedId }
            }
            val activeViewerProject = activeLivePreviewProject
                ?: activeExportViewerProject
                ?: activeRecentViewerProject
            val viewerProjectList = when {
                activeLivePreviewProject != null -> listOf(activeLivePreviewProject)
                activeExportViewerProject != null -> listOf(activeExportViewerProject)
                else -> state.recentProjects
            }

            if (activeViewerProject != null) {
                key(
                    activeViewerProject.id,
                    activeViewerProject.exportedFilePath,
                    activeViewerProject.exportedGalleryUriString,
                    isLiveExportPreviewOpen
                ) {
                    ProjectMediaViewer(
                        project = activeViewerProject,
                        projects = viewerProjectList,
                        isExportingForShare = state.isSharingProjectExport,
                        exportProgress = state.shareExportProgress,
                        exportStatusText = state.shareExportStatus,
                        onBack = {
                            isLiveExportPreviewOpen = false
                            viewingExportJobId = null
                            viewingRecentProjectId = null
                        },
                        onSelectProject = { nextProject ->
                            if (viewingExportJobId == null) {
                                viewingRecentProjectId = nextProject.id
                            }
                        },
                        onOpenProject = { proj ->
                            val matchingJob = activeExportJob
                            viewingExportJobId = null
                            viewingRecentProjectId = null
                            if (matchingJob != null) {
                                viewModel.restoreExportHistoryItemForEdit(matchingJob)
                            } else {
                                viewModel.openProject(proj)
                            }
                        },
                        onShareProject = { proj ->
                            runWithExportNotificationPermission {
                                viewModel.shareProjectFromViewer(proj) { shareUri, mimeType, updated ->
                                    if (viewingRecentProjectId != null) {
                                        viewingRecentProjectId = updated.id
                                    }
                                    val err = launchCaptionShareSheet(context, shareUri, mimeType)
                                    if (err != null) {
                                        coroutineScope.launch { snackbarHostState.showSnackbar(err) }
                                    }
                                }
                            }
                        },
                        onCancelShareExport = viewModel::cancelShareProjectExport
                    )
                }
            }
        }
    }
}

@Composable
private fun CaptionMediaInfoOverlayContent(
    media: ImportedMediaInfo,
    modelName: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FloatingInfoItemRow("Resolution", "${media.displayWidth}×${media.displayHeight}")
        FloatingInfoItemRow("Model", modelName)
        FloatingInfoItemRow("Codec", mapVideoCodecLabel(media.sourceVideoMime))
        FloatingInfoItemRow("Bitrate", formatMetadataBitrate(media.originalBitrateBps))
        FloatingInfoItemRow(
            "Audio",
            formatAudioChannelLabel(
                channelCount = media.audioChannelCount,
                hasAudioTrack = !media.audioMime.isNullOrBlank()
            )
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
        CaptionToolbarAction("Opacity", Icons.Rounded.Contrast, true, isOpacityOpen, "caption_opacity_button", onToggleOpacity)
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
            color = tint,
            maxLines = 1
        )
    }
}

private fun launchCaptionShareSheet(
    context: Context,
    shareUri: Uri,
    mimeType: String
): String? {
    return runCatching {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, shareUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "Share Caption Export").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
        null
    }.getOrElse { err ->
        err.message ?: "Unable to open share sheet."
    }
}
