package com.example.framescope.ui.crop

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.text.format.DateFormat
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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.framescope.R
import com.example.framescope.crop.CropExportJob
import com.example.framescope.crop.CropExportJobStatus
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private enum class ActiveFloatingGsSlider {
    NONE,
    OPACITY,
    VOLUME
}

@Composable
fun GreenScreenToolScreen(
    onBack: () -> Unit,
    onPlayVideo: (String) -> Unit
) {
    val context = LocalContext.current
    val viewModel: GreenScreenToolViewModel = viewModel(
        factory = GreenScreenToolViewModel.Factory(context.applicationContext)
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    var viewingRecentProjectId by rememberSaveable { mutableStateOf<String?>(null) }
    var viewingExportJobId by rememberSaveable { mutableStateOf<String?>(null) }
    var isLiveExportPreviewOpen by rememberSaveable { mutableStateOf(false) }
    var showProjectSettingsDialog by remember { mutableStateOf(false) }
    var pendingDeleteProject by remember { mutableStateOf<CropProjectRecord?>(null) }
    var viewingProjectInfo by remember { mutableStateOf<CropProjectRecord?>(null) }
    var activeFloatingSlider by remember { mutableStateOf(ActiveFloatingGsSlider.NONE) }
    var showMediaInfoOverlay by rememberSaveable { mutableStateOf(false) }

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

    LaunchedEffect(state.showImportPanel) {
        if (state.showImportPanel) {
            activeFloatingSlider = ActiveFloatingGsSlider.NONE
            showMediaInfoOverlay = false
            isLiveExportPreviewOpen = false
            viewModel.refreshRecentProjects()
        }
    }

    DisposableEffect(Unit) {
        onDispose { viewModel.saveProjectOnExit() }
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
                val err = launchGsShareSheet(context, shareUri, latest.mimeType)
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

    BackHandler(enabled = state.isCompareOriginalMode && viewingRecentProjectId == null && viewingExportJobId == null && !isLiveExportPreviewOpen) {
        viewModel.exitCompareOriginalMode()
    }

    BackHandler(enabled = !state.isCompareOriginalMode && !state.showImportPanel && state.media != null && viewingRecentProjectId == null && viewingExportJobId == null && !isLiveExportPreviewOpen) {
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
                    modifier = Modifier.testTag("gs_cancel_delete_project_button")
                ) {
                    Text("Cancel", color = FrameScopeColors.TextSecondary)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteProject(project.id)
                        pendingDeleteProject = null
                    },
                    modifier = Modifier.testTag("gs_confirm_delete_project_button")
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
            overlayTestTag = "gs_media_info_overlay",
            overlayPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 86.dp, bottom = 20.dp),
            overlayAlignment = Alignment.Center,
            maxOverlayHeightFraction = 0.68f,
            infoContent = {
                val activeMedia = state.media
                if (activeMedia != null) {
                    GreenScreenMediaInfoOverlayContent(
                        media = activeMedia,
                        state = state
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
                        GreenScreenWorkspaceTopToolbar(
                            canUndo = state.canUndo,
                            canRedo = state.canRedo,
                            isOpacityOpen = activeFloatingSlider == ActiveFloatingGsSlider.OPACITY,
                            isInfoOpen = showMediaInfoOverlay,
                            onBack = {
                                if (state.isCompareOriginalMode) {
                                    viewModel.exitCompareOriginalMode()
                                } else {
                                    viewModel.openImportPanel()
                                }
                            },
                            onUndo = viewModel::undo,
                            onRedo = viewModel::redo,
                            onToggleOpacity = {
                                activeFloatingSlider = if (activeFloatingSlider == ActiveFloatingGsSlider.OPACITY) {
                                    ActiveFloatingGsSlider.NONE
                                } else {
                                    ActiveFloatingGsSlider.OPACITY
                                }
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
                                modifier = Modifier.testTag("gs_back_button")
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
                                text = stringResource(R.string.green_screen_tool_title),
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
                    val maxWorkspaceHeightDp = (maxHeight * 0.50f).coerceIn(240.dp, 460.dp)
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
                            verticalArrangement = Arrangement.spacedBy(8.dp)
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
                                            color = FrameScopeColors.ReadyGreen,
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

                                if (state.isSharingProjectExport && viewingRecentProjectId == null) {
                                    val pct = (state.shareExportProgress * 100f).toInt().coerceIn(0, 100)
                                    NeumorphicGlassCard(
                                        cornerRadius = 18.dp,
                                        elevation = 5.dp,
                                        accentBorder = FrameScopeColors.SelectionBlue,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("gs_recent_share_export_progress_card")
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
                                                        fontFamily = FontFamily.Default,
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
                                                    modifier = Modifier
                                                        .minimumInteractiveComponentSize()
                                                        .testTag("gs_recent_share_export_cancel_button")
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
                                                val err = launchGsShareSheet(context, shareUri, mimeType)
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
                                // Central Free Original-Aspect Preview Canvas (NO crop frame, NO canvas resize!)
                                Box(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    val srcAspect = (media.displayWidth.toFloat() / media.displayHeight.toFloat().coerceAtLeast(1f))
                                        .coerceIn(0.35f, 2.5f)
                                    val widthFromH = maxWorkspaceHeightDp * srcAspect
                                    val maxW = maxWorkspaceWidthDp - 24.dp
                                    val canvasW = minOf(maxW, widthFromH).coerceAtLeast(120.dp)
                                    val canvasH = (canvasW / srcAspect).coerceAtLeast(120.dp)

                                    Box(
                                        modifier = Modifier
                                            .size(canvasW, canvasH)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(Color(0xFF00FF00))
                                            .border(
                                                width = 1.75.dp,
                                                color = if (state.isCompareOriginalMode) {
                                                    FrameScopeColors.SelectionBlue
                                                } else {
                                                    FrameScopeColors.ReadyGreen
                                                },
                                                shape = RoundedCornerShape(14.dp)
                                            )
                                            .testTag("gs_preview_canvas"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        val origBmp = state.originalFrameBitmap
                                        val procBmp = state.processedPreviewBitmap

                                        if (origBmp != null) {
                                            val origImage = remember(origBmp) { origBmp.asImageBitmap() }
                                            Image(
                                                bitmap = origImage,
                                                contentDescription = media.displayName,
                                                contentScale = ContentScale.Fit,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        }

                                        if (procBmp != null && !state.isCompareOriginalMode) {
                                            val procImage = remember(procBmp) { procBmp.asImageBitmap() }
                                            Image(
                                                bitmap = procImage,
                                                contentDescription = "Green screen extracted preview (${state.greenScreenConfig.mode.label})",
                                                contentScale = ContentScale.Fit,
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .alpha(state.previewMixOpacity.coerceIn(0f, 1f))
                                            )
                                        }

                                        // Subtle status pill inside top-left of canvas
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = Color(0xBD101622),
                                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .padding(8.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(8.dp)
                                                        .clip(CircleShape)
                                                        .background(
                                                            if (state.isCompareOriginalMode) {
                                                                FrameScopeColors.SelectionBlue
                                                            } else {
                                                                Color(0xFF00FF00)
                                                            }
                                                        )
                                                )
                                                Text(
                                                    text = if (state.isCompareOriginalMode) {
                                                        "Original"
                                                    } else {
                                                        "${state.greenScreenConfig.mode.label} • #00FF00"
                                                    },
                                                    style = MaterialTheme.typography.labelSmall.copy(
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 10.5.sp
                                                    ),
                                                    color = Color.White,
                                                    maxLines = 1
                                                )
                                            }
                                        }

                                        if (state.isRenderingPreview) {
                                            Surface(
                                                shape = CircleShape,
                                                color = Color(0xAD101622),
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .padding(8.dp)
                                            ) {
                                                CircularProgressIndicator(
                                                    color = Color(0xFF00FF00),
                                                    strokeWidth = 2.dp,
                                                    modifier = Modifier
                                                        .padding(5.dp)
                                                        .size(14.dp)
                                                )
                                            }
                                        }

                                        if (media.mediaType == CropMediaType.VIDEO && media.durationMs > 0L) {
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = Color(0xBD101622),
                                                modifier = Modifier
                                                    .align(Alignment.BottomEnd)
                                                    .padding(8.dp)
                                            ) {
                                                Text(
                                                    text = "${formatTimelineMs(state.currentVideoPositionMs)} / ${formatTimelineMs(media.durationMs)}",
                                                    style = MaterialTheme.typography.labelSmall.copy(
                                                        fontFamily = FontFamily.Default,
                                                        fontFeatureSettings = "tnum",
                                                        fontWeight = FontWeight.SemiBold,
                                                        fontSize = 10.sp
                                                    ),
                                                    color = Color.White,
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                                )
                                            }
                                        }
                                    }

                                    // Floating translucent slider bar (exact same design as Crop Tool)
                                    val effectiveSlider = when {
                                        activeFloatingSlider == ActiveFloatingGsSlider.VOLUME && media.mediaType != CropMediaType.VIDEO ->
                                            ActiveFloatingGsSlider.NONE
                                        else -> activeFloatingSlider
                                    }
                                    androidx.compose.animation.AnimatedVisibility(
                                        visible = effectiveSlider != ActiveFloatingGsSlider.NONE,
                                        enter = fadeIn() + slideInVertically { it / 2 },
                                        exit = fadeOut() + slideOutVertically { it / 2 },
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .padding(horizontal = 14.dp, vertical = 10.dp)
                                    ) {
                                        val isOpacitySlider = effectiveSlider == ActiveFloatingGsSlider.OPACITY
                                        val sliderValue = if (isOpacitySlider) state.previewMixOpacity else state.videoVolume
                                        val sliderPct = (sliderValue * 100f).roundToInt().coerceIn(0, 100)
                                        Surface(
                                            shape = RoundedCornerShape(18.dp),
                                            color = Color(0xBD101622),
                                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag(if (isOpacitySlider) "gs_opacity_floating_bar" else "gs_volume_floating_bar")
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
                                                    contentDescription = if (isOpacitySlider) "Green screen blend preview opacity" else "Video volume",
                                                    tint = FrameScopeColors.ReadyGreen,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Text(
                                                    text = if (isOpacitySlider) "Mix" else "Volume",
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
                                                        if (isOpacitySlider) {
                                                            viewModel.setPreviewMixOpacity(nextVal)
                                                        } else {
                                                            viewModel.setVideoVolume(nextVal)
                                                        }
                                                    },
                                                    valueRange = 0f..1f,
                                                    colors = SliderDefaults.colors(
                                                        thumbColor = Color.White,
                                                        activeTrackColor = FrameScopeColors.ReadyGreen,
                                                        inactiveTrackColor = Color.White.copy(alpha = 0.26f)
                                                    ),
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .testTag(if (isOpacitySlider) "gs_opacity_slider" else "gs_volume_slider")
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

                                // Action Strip directly below Workspace (exact same layout as Crop Tool!)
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
                                            val isVolumeOpen = activeFloatingSlider == ActiveFloatingGsSlider.VOLUME
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = if (isVolumeOpen) {
                                                    FrameScopeColors.SelectionBlue
                                                } else {
                                                    FrameScopeColors.InnerSurface
                                                },
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (isVolumeOpen) {
                                                        FrameScopeColors.SelectionBlue
                                                    } else {
                                                        FrameScopeColors.BorderSubtle
                                                    }
                                                ),
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .clickable {
                                                        activeFloatingSlider = if (isVolumeOpen) {
                                                            ActiveFloatingGsSlider.NONE
                                                        } else {
                                                            ActiveFloatingGsSlider.VOLUME
                                                        }
                                                    }
                                                    .testTag("gs_volume_button")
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
                                                .size(48.dp)
                                                .clip(CircleShape)
                                                .clickable(onClick = viewModel::toggleVideoPlayPause)
                                                .testTag("gs_preview_play_pause_button")
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = if (state.isVideoPlaying) {
                                                        Icons.Rounded.Pause
                                                    } else {
                                                        Icons.Rounded.PlayArrow
                                                    },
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
                                            color = if (isLiveExportPreviewOpen) {
                                                FrameScopeColors.SelectionBlue
                                            } else {
                                                FrameScopeColors.SelectionBlueTint
                                            },
                                            border = BorderStroke(1.25.dp, FrameScopeColors.SelectionBlue),
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable {
                                                    if (state.isVideoPlaying) viewModel.toggleVideoPlayPause()
                                                    activeFloatingSlider = ActiveFloatingGsSlider.NONE
                                                    showMediaInfoOverlay = false
                                                    isLiveExportPreviewOpen = true
                                                }
                                                .testTag("gs_player_preview_button")
                                        ) {
                                            Box(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.CropFree,
                                                    contentDescription = "Preview media in player",
                                                    tint = if (isLiveExportPreviewOpen) Color.White else FrameScopeColors.SelectionBlue,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }

                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (state.isCompareOriginalMode) {
                                                FrameScopeColors.SelectionBlue
                                            } else {
                                                FrameScopeColors.SelectionBlueTint
                                            },
                                            border = BorderStroke(1.25.dp, FrameScopeColors.SelectionBlue),
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable(onClick = viewModel::toggleCompareOriginalMode)
                                                .testTag("gs_compare_preview_button")
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Visibility,
                                                    contentDescription = if (state.isCompareOriginalMode) {
                                                        "Show extracted green screen preview"
                                                    } else {
                                                        "Compare original source"
                                                    },
                                                    tint = if (state.isCompareOriginalMode) Color.White else FrameScopeColors.SelectionBlue,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Text(
                                                    text = if (state.isCompareOriginalMode) "Original" else "Preview",
                                                    style = MaterialTheme.typography.labelMedium.copy(
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.Bold
                                                    ),
                                                    color = if (state.isCompareOriginalMode) Color.White else FrameScopeColors.TextPrimary,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }

                                // Blend Mode Panel (replaces Aspect Ratio + Trim Timeline panels ONLY in Green Screen Mode!)
                                GreenScreenBlendModeSection(
                                    config = state.greenScreenConfig,
                                    onSelectMode = viewModel::selectBlendMode
                                )

                                // 6 Mask Refinement Controls
                                GreenScreenRefinementSection(
                                    config = state.greenScreenConfig,
                                    onGestureStart = viewModel::beginRefinementGesture,
                                    onGestureEnd = viewModel::commitRefinementGesture,
                                    onThresholdChange = viewModel::updateThreshold,
                                    onMaskStrengthChange = viewModel::updateMaskStrength,
                                    onEdgeRefinementChange = viewModel::updateEdgeRefinement,
                                    onEdgeSmoothnessChange = viewModel::updateEdgeSmoothness,
                                    onFeatherChange = viewModel::updateFeather,
                                    onSpillSuppressionChange = viewModel::updateSpillSuppression,
                                    onReset = viewModel::resetRefinements
                                )

                                if (media.mediaType == CropMediaType.IMAGE) {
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
                                GreenScreenExportActionCard(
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

                                Spacer(modifier = Modifier.height(6.dp))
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
                                    val err = launchGsShareSheet(context, shareUri, mimeType)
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
private fun GreenScreenWorkspaceTopToolbar(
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
                .testTag("gs_back_button")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Back",
                tint = FrameScopeColors.TextPrimary
            )
        }

        Text(
            text = stringResource(R.string.green_screen_tool_title),
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp
            ),
            color = FrameScopeColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )

        GsToolbarIconLabelAction(
            label = "Undo",
            icon = Icons.AutoMirrored.Rounded.Undo,
            enabled = canUndo,
            active = false,
            testTag = "gs_undo_button",
            onClick = onUndo
        )

        GsToolbarIconLabelAction(
            label = "Redo",
            icon = Icons.AutoMirrored.Rounded.Redo,
            enabled = canRedo,
            active = false,
            testTag = "gs_redo_button",
            onClick = onRedo
        )

        Box(
            modifier = Modifier
                .padding(horizontal = 2.dp)
                .width(1.dp)
                .height(28.dp)
                .background(FrameScopeColors.BorderSubtle)
        )

        GsToolbarIconLabelAction(
            label = "Opacity",
            icon = Icons.Rounded.Contrast,
            enabled = true,
            active = isOpacityOpen,
            activeColor = FrameScopeColors.SelectionBlue,
            testTag = "gs_opacity_button",
            onClick = onToggleOpacity
        )

        GsToolbarIconLabelAction(
            label = "Info",
            icon = Icons.Outlined.Info,
            enabled = true,
            active = isInfoOpen,
            activeColor = FrameScopeColors.SelectionBlue,
            testTag = "gs_info_button",
            onClick = onToggleInfo
        )
    }
}

@Composable
private fun GsToolbarIconLabelAction(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    active: Boolean,
    activeColor: Color = FrameScopeColors.SelectionBlue,
    testTag: String,
    onClick: () -> Unit
) {
    val contentColor = when {
        !enabled -> FrameScopeColors.TextMuted.copy(alpha = 0.5f)
        active -> activeColor
        else -> FrameScopeColors.TextPrimary
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(9.dp))
            .background(if (active) FrameScopeColors.SelectionBlueTint else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 5.dp, vertical = 4.dp)
            .testTag(testTag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = contentColor,
            modifier = Modifier.size(19.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = 10.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
            ),
            color = contentColor,
            maxLines = 1
        )
    }
}

@Composable
private fun GreenScreenExportActionCard(
    exportJobs: List<CropExportJob>,
    matchingExistingJob: CropExportJob?,
    isMatchingPersistedCompleted: Boolean,
    highlightedExportJobId: String?,
    formatLabel: String,
    outputWidth: Int,
    outputHeight: Int,
    onExport: () -> Unit,
    onCancelExportJob: (String) -> Unit,
    onDismissExportJob: (String) -> Unit,
    onOpenExportJob: (CropExportJob) -> Unit,
    onEditExportJob: (CropExportJob) -> Unit
) {
    val context = LocalContext.current
    val runningCount = exportJobs.count { it.status == CropExportJobStatus.RUNNING }

    NeumorphicGlassCard(
        modifier = Modifier.testTag("gs_export_card"),
        cornerRadius = 18.dp,
        elevation = 5.dp,
        accentBorder = if (runningCount > 0) FrameScopeColors.SelectionBlue else null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            val btnShape = RoundedCornerShape(50)
            Button(
                onClick = onExport,
                shape = btnShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = FrameScopeColors.SelectionBlue,
                    contentColor = Color.White
                ),
                contentPadding = PaddingValues(vertical = 12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .shadow(
                        elevation = 8.dp,
                        shape = btnShape,
                        ambientColor = FrameScopeColors.SelectionBlue.copy(alpha = 0.4f),
                        spotColor = FrameScopeColors.SelectionBlue.copy(alpha = 0.5f)
                    )
                    .testTag("gs_export_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoFixHigh,
                    contentDescription = null,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Export $formatLabel (${outputWidth}×${outputHeight})",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                )
            }

            if (matchingExistingJob?.status == CropExportJobStatus.RUNNING) {
                val matchingPct = (matchingExistingJob.progress * 100f).toInt().coerceIn(0, 100)
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gs_export_already_running_notice"),
                    shape = RoundedCornerShape(12.dp),
                    color = FrameScopeColors.SelectionBlueTint,
                    border = BorderStroke(1.dp, FrameScopeColors.SelectionBlue.copy(alpha = 0.6f))
                ) {
                    Text(
                        text = "Export still processing ($matchingPct%). Adjust mode or mask refinement to start another export.",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = FrameScopeColors.SelectionBlue,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                    )
                }
            } else if (matchingExistingJob?.status == CropExportJobStatus.COMPLETED || isMatchingPersistedCompleted) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gs_export_already_completed_notice"),
                    shape = RoundedCornerShape(12.dp),
                    color = FrameScopeColors.ReadyGreenBg,
                    border = BorderStroke(1.dp, FrameScopeColors.ReadyGreen.copy(alpha = 0.55f))
                ) {
                    Text(
                        text = "Already exported & completed (100%). Adjust mode or mask refinement to start a new export.",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = FrameScopeColors.ReadyGreen,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                    )
                }
            }

            if (exportJobs.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gs_running_export_list"),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Export Processes",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = FrameScopeColors.TextPrimary
                        )
                        if (runningCount > 0) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = FrameScopeColors.SelectionBlueTint,
                                border = BorderStroke(1.dp, FrameScopeColors.SelectionBlue)
                            ) {
                                Text(
                                    text = "$runningCount Active",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = FrameScopeColors.SelectionBlue,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }

                    exportJobs.forEachIndexed { index, job ->
                        val pct = (job.progress * 100f).toInt().coerceIn(0, 100)
                        val isRunning = job.status == CropExportJobStatus.RUNNING
                        val isCompleted = job.status == CropExportJobStatus.COMPLETED
                        val isHighlighted = (isRunning || isCompleted) &&
                            (job.jobId == highlightedExportJobId || job.jobId == matchingExistingJob?.jobId)
                        val borderColor = when (job.status) {
                            CropExportJobStatus.RUNNING -> if (isHighlighted) {
                                FrameScopeColors.SelectionBlue
                            } else {
                                FrameScopeColors.SelectionBlue.copy(alpha = 0.65f)
                            }
                            CropExportJobStatus.COMPLETED -> if (isHighlighted) {
                                FrameScopeColors.ReadyGreen
                            } else {
                                FrameScopeColors.ReadyGreen.copy(alpha = 0.65f)
                            }
                            CropExportJobStatus.FAILED -> FrameScopeColors.SpecRedBorder
                        }
                        val progressColor = when (job.status) {
                            CropExportJobStatus.RUNNING -> FrameScopeColors.SelectionBlue
                            CropExportJobStatus.COMPLETED -> FrameScopeColors.ReadyGreen
                            CropExportJobStatus.FAILED -> FrameScopeColors.SpecRedText
                        }

                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("gs_export_process_item_$index"),
                            shape = RoundedCornerShape(14.dp),
                            color = when {
                                isHighlighted && isRunning -> FrameScopeColors.SelectionBlueTint.copy(alpha = 0.32f)
                                isHighlighted && isCompleted -> FrameScopeColors.ReadyGreenBg.copy(alpha = 0.55f)
                                else -> FrameScopeColors.InnerSurface
                            },
                            border = BorderStroke(if (isHighlighted) 1.75.dp else 1.dp, borderColor)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = "#${index + 1}",
                                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                                color = FrameScopeColors.TextPrimary
                                            )
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = if (isCompleted) FrameScopeColors.ReadyGreenBg else FrameScopeColors.SelectionBlueTint,
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (isCompleted) FrameScopeColors.ReadyGreen.copy(alpha = 0.5f)
                                                    else FrameScopeColors.SelectionBlue.copy(alpha = 0.55f)
                                                )
                                            ) {
                                                Text(
                                                    text = job.formatLabel,
                                                    style = MaterialTheme.typography.labelMedium.copy(
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold
                                                    ),
                                                    color = if (isCompleted) FrameScopeColors.ReadyGreen else FrameScopeColors.SelectionBlue,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                            job.greenScreenConfig?.mode?.label?.let { modeName ->
                                                Text(
                                                    text = modeName,
                                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                    color = FrameScopeColors.ReadyGreen,
                                                    maxLines = 1
                                                )
                                            }
                                            Text(
                                                text = "${job.outputWidth}×${job.outputHeight}",
                                                style = MaterialTheme.typography.labelMedium.copy(
                                                    fontFamily = FontFamily.Default,
                                                    fontFeatureSettings = "tnum",
                                                    fontWeight = FontWeight.SemiBold
                                                ),
                                                color = FrameScopeColors.TextSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        val startTime = formatGsExportTime(context, job.clickedAtMs)
                                        val endTimeText = when (job.status) {
                                            CropExportJobStatus.COMPLETED -> {
                                                val endFormatted = job.completedAtMs
                                                    ?.takeIf { it > 0L }
                                                    ?.let { formatGsExportTime(context, it) }
                                                    ?: "--"
                                                "Start: $startTime  •  End: $endFormatted"
                                            }
                                            CropExportJobStatus.RUNNING -> "Start: $startTime  •  End: Processing…"
                                            CropExportJobStatus.FAILED -> "Start: $startTime  •  Failed"
                                        }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Schedule,
                                                contentDescription = null,
                                                tint = FrameScopeColors.TextMuted,
                                                modifier = Modifier.size(13.dp)
                                            )
                                            Text(
                                                text = endTimeText,
                                                style = MaterialTheme.typography.labelMedium.copy(
                                                    fontFamily = FontFamily.Default,
                                                    fontFeatureSettings = "tnum"
                                                ),
                                                color = FrameScopeColors.TextSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }

                                    Text(
                                        text = "$pct%",
                                        style = MaterialTheme.typography.titleSmall.copy(
                                            fontFamily = FontFamily.Default,
                                            fontFeatureSettings = "tnum",
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = progressColor
                                    )
                                }

                                LinearProgressIndicator(
                                    progress = { job.progress.coerceIn(0f, 1f) },
                                    color = progressColor,
                                    trackColor = FrameScopeColors.InsetTrack,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(50))
                                )

                                if (isCompleted) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = FrameScopeColors.ReadyGreenBg,
                                            border = BorderStroke(1.dp, FrameScopeColors.ReadyGreen.copy(alpha = 0.6f)),
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { onOpenExportJob(job) }
                                                .testTag("gs_open_export_job_$index")
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.PlayArrow,
                                                    contentDescription = "Open export #${index + 1}",
                                                    tint = FrameScopeColors.ReadyGreen,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Text(
                                                    text = "Open",
                                                    style = MaterialTheme.typography.labelMedium.copy(
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 12.sp
                                                    ),
                                                    color = FrameScopeColors.ReadyGreen,
                                                    maxLines = 1
                                                )
                                            }
                                        }

                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = FrameScopeColors.SelectionBlueTint,
                                            border = BorderStroke(1.dp, FrameScopeColors.SelectionBlue),
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { onEditExportJob(job) }
                                                .testTag("gs_edit_export_job_$index")
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Edit,
                                                    contentDescription = "Edit export #${index + 1}",
                                                    tint = FrameScopeColors.SelectionBlue,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Text(
                                                    text = "Edit",
                                                    style = MaterialTheme.typography.labelMedium.copy(
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 12.sp
                                                    ),
                                                    color = FrameScopeColors.TextPrimary,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                } else {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = when (job.status) {
                                                CropExportJobStatus.RUNNING -> job.statusText
                                                CropExportJobStatus.FAILED -> job.errorMessage ?: "Export failed"
                                                CropExportJobStatus.COMPLETED -> "100% Complete"
                                            },
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                            color = when (job.status) {
                                                CropExportJobStatus.RUNNING -> FrameScopeColors.TextSecondary
                                                CropExportJobStatus.FAILED -> FrameScopeColors.SpecRedText
                                                CropExportJobStatus.COMPLETED -> FrameScopeColors.ReadyGreen
                                            },
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )

                                        Spacer(modifier = Modifier.width(8.dp))

                                        if (isRunning) {
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = FrameScopeColors.SpecRedContainer,
                                                border = BorderStroke(1.dp, FrameScopeColors.SpecRedBorder),
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .clickable { onCancelExportJob(job.jobId) }
                                                    .testTag("gs_cancel_export_job_$index")
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Close,
                                                        contentDescription = "Cancel export #${index + 1}",
                                                        tint = FrameScopeColors.SpecRedText,
                                                        modifier = Modifier.size(15.dp)
                                                    )
                                                    Text(
                                                        text = "Cancel",
                                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                                        color = FrameScopeColors.SpecRedText
                                                    )
                                                }
                                            }
                                        } else if (job.status == CropExportJobStatus.FAILED) {
                                            TextButton(
                                                onClick = { onDismissExportJob(job.jobId) },
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .testTag("gs_dismiss_export_job_$index")
                                            ) {
                                                Text(
                                                    text = "Dismiss",
                                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                                    color = FrameScopeColors.TextSecondary
                                                )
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
    }
}

@Composable
private fun GreenScreenMediaInfoOverlayContent(
    media: ImportedMediaInfo,
    state: GreenScreenToolUiState
) {
    val isVideo = media.mediaType == CropMediaType.VIDEO
    val bitrateValue = if (isVideo) {
        val bps = media.originalBitrateBps ?: if (media.fileSizeBytes != null && media.fileSizeBytes > 0L && media.durationMs > 0L) {
            (media.fileSizeBytes * 8_000L) / media.durationMs
        } else null
        formatMetadataBitrate(bps)
    } else "N/A"
    val codecValue = if (isVideo) {
        mapVideoCodecLabel(media.sourceVideoMime ?: media.mimeType)
    } else {
        mapVideoCodecLabel(media.mimeType.ifBlank { media.extension })
    }
    val sizeValue = formatGsFileSize(media.fileSizeBytes)
    val resolutionValue = if (media.displayWidth > 0 && media.displayHeight > 0) {
        "${media.displayWidth} × ${media.displayHeight}"
    } else "N/A"
    val audioChannelValue = if (isVideo) {
        val hasAudio = media.audioMime != null || (media.audioChannelCount ?: 0) > 0
        formatAudioChannelLabel(media.audioChannelCount, hasAudio)
    } else "N/A"

    Text(
        text = "Metadata Info",
        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
        color = FrameScopeColors.TextPrimary
    )
    FloatingInfoItemRow(label = "Mode", value = state.greenScreenConfig.mode.label)
    FloatingInfoItemRow(label = "Background", value = "Solid Green (#00FF00)")
    FloatingInfoItemRow(label = "Bitrate", value = bitrateValue)
    FloatingInfoItemRow(label = "Codec", value = codecValue)
    FloatingInfoItemRow(label = "Size", value = sizeValue)
    FloatingInfoItemRow(label = "Resolution", value = resolutionValue)
    FloatingInfoItemRow(label = "Audio Channel", value = audioChannelValue)
}

private fun formatGsExportTime(context: Context, timestampMs: Long): String {
    val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm:ss" else "h:mm:ss a"
    return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(timestampMs))
}

private fun formatGsFileSize(bytes: Long?): String {
    if (bytes == null || bytes <= 0L) return "Unknown"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    val locale = Locale.getDefault()
    return when {
        gb >= 1.0 -> String.format(locale, "%.2f GB", gb)
        mb >= 1.0 -> String.format(locale, "%.2f MB", mb)
        kb >= 1.0 -> String.format(locale, "%.1f KB", kb)
        else -> "$bytes B"
    }
}

private fun launchGsShareSheet(
    context: Context,
    shareUri: Uri,
    mimeType: String
): String? {
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, shareUri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return runCatching {
        context.startActivity(Intent.createChooser(sendIntent, "Share"))
        null
    }.getOrElse {
        "Unable to open share sheet."
    }
}
