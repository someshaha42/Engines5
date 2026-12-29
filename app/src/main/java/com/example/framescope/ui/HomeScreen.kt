package com.example.framescope.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.view.Display
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.StayCurrentLandscape
import androidx.compose.material.icons.rounded.StayCurrentPortrait
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.framescope.R
import com.example.framescope.data.AppSettings
import com.example.framescope.encoding.EncodingForegroundService
import com.example.framescope.encoding.EncodingSpec
import com.example.framescope.encoding.EncodingTab
import com.example.framescope.encoding.RecordingOrientation
import com.example.framescope.encoding.RecordingSessionState
import com.example.framescope.encoding.VideoDimensions
import com.example.framescope.encoding.getLandscapeDimensions
import com.example.framescope.encoding.getPortraitDimensions
import com.example.framescope.ui.components.NeumorphicGlassCard
import com.example.framescope.ui.components.NeumorphicIconButton
import com.example.framescope.ui.components.SectionCard
import com.example.framescope.ui.components.SelectableOptionCard
import com.example.framescope.ui.components.neumorphicShadow
import com.example.framescope.ui.theme.FrameScopeColors
import com.example.framescope.ui.theme.OutfitFontFamily
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

@Suppress("UNUSED_PARAMETER")
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onOpenSettings: () -> Unit,
    onOpenRecordedVideos: () -> Unit
) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val sessionState by viewModel.sessionState.collectAsStateWithLifecycle()
    val recordings by viewModel.recordings.collectAsStateWithLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    val configuration = LocalConfiguration.current
    val displayInfo = remember(context, configuration) { readDisplayMetrics(context) }
    val sourceDimensions = remember(settings, displayInfo) {
        viewModel.computeTargetDimensions(
            currentSettings = settings,
            screenWidth = displayInfo.widthPx,
            screenHeight = displayInfo.heightPx
        )
    }
    val targetDimensions = remember(settings, sourceDimensions) {
        viewModel.computeCroppedTargetDimensions(
            currentSettings = settings,
            sourceDimensions = sourceDimensions
        )
    }
    val summaryLine = remember(settings, targetDimensions) {
        viewModel.buildSummaryLine(settings, targetDimensions)
    }

    val isRecording = sessionState is RecordingSessionState.Recording
    val isStopping = sessionState is RecordingSessionState.Stopping
    val controlsEnabled = !isRecording && !isStopping

    LaunchedEffect(statusMessage) {
        val msg = statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearStatusMessage()
    }

    val projectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val outputPath = viewModel.createOutputFilePath()
            val sessionId = UUID.randomUUID().toString()
            val (aspectW, aspectH) = settings.activeAspectRatio()
            val startIntent = Intent(context, EncodingForegroundService::class.java).apply {
                action = EncodingForegroundService.ACTION_START
                putExtra(EncodingForegroundService.EXTRA_SESSION_ID, sessionId)
                putExtra(EncodingForegroundService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(EncodingForegroundService.EXTRA_RESULT_DATA, result.data)
                putExtra(EncodingForegroundService.EXTRA_TAB, settings.videoCodec.name)
                putExtra(EncodingForegroundService.EXTRA_WIDTH, targetDimensions.width)
                putExtra(EncodingForegroundService.EXTRA_HEIGHT, targetDimensions.height)
                putExtra(EncodingForegroundService.EXTRA_SOURCE_WIDTH, sourceDimensions.width)
                putExtra(EncodingForegroundService.EXTRA_SOURCE_HEIGHT, sourceDimensions.height)
                putExtra(EncodingForegroundService.EXTRA_ASPECT_WIDTH, aspectW)
                putExtra(EncodingForegroundService.EXTRA_ASPECT_HEIGHT, aspectH)
                putExtra(EncodingForegroundService.EXTRA_FRAME_INTERVAL_MS, settings.frameIntervalMs)
                putExtra(EncodingForegroundService.EXTRA_DENSITY, displayInfo.densityDpi)
                putExtra(EncodingForegroundService.EXTRA_FRAME_RATE, displayInfo.refreshRateHz)
                putExtra(EncodingForegroundService.EXTRA_BITRATE, EncodingSpec.queryMaxHardwareBitrateBps(settings.videoCodec.mimeType))
                putExtra(EncodingForegroundService.EXTRA_OUTPUT_PATH, outputPath)
                putExtra(EncodingForegroundService.EXTRA_ORIENTATION, settings.orientation.name)
                putExtra(EncodingForegroundService.EXTRA_AUDIO_SOURCE, settings.audioSource.name)
                putExtra(EncodingForegroundService.EXTRA_SUMMARY, summaryLine)
                putExtra(EncodingForegroundService.EXTRA_SHOW_BORDER, false)
                putExtra(EncodingForegroundService.EXTRA_IS_REGION, false)
                putExtra(EncodingForegroundService.EXTRA_I_FRAME_INTERVAL, settings.iFrameIntervalSeconds)
                putExtra(EncodingForegroundService.EXTRA_KEYFRAME_INTERVAL, settings.keyframeIntervalSeconds)
                putExtra(EncodingForegroundService.EXTRA_IDR_INTERVAL, settings.idrIntervalSeconds)
                putExtra(EncodingForegroundService.EXTRA_B_FRAMES, settings.bFrames)
            }
            runCatching {
                ContextCompat.startForegroundService(context, startIntent)
            }.onFailure { err ->
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(
                        err.message ?: "Unable to start recording service."
                    )
                }
            }
        } else {
            coroutineScope.launch {
                snackbarHostState.showSnackbar("Screen capture permission was cancelled.")
            }
        }
    }

    val launchMediaProjectionPrompt = remember(context, projectionLauncher) {
        {
            val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE)
                as MediaProjectionManager
            projectionLauncher.launch(manager.createScreenCaptureIntent())
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grantResults ->
        val audioGranted = grantResults[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

        if (audioGranted) {
            launchMediaProjectionPrompt()
        } else {
            coroutineScope.launch {
                snackbarHostState.showSnackbar(
                    "Audio permission is required for AAC audio capture."
                )
            }
        }
    }

    fun onRecordButtonClicked() {
        if (isRecording) {
            val activeSessionId = (sessionState as? RecordingSessionState.Recording)?.sessionId
                ?.takeIf { it.isNotBlank() }
            val stopIntent = Intent(context, EncodingForegroundService::class.java).apply {
                action = EncodingForegroundService.ACTION_STOP
                activeSessionId?.let { putExtra(EncodingForegroundService.EXTRA_SESSION_ID, it) }
            }
            runCatching {
                context.startService(stopIntent)
            }.onFailure { err ->
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(
                        err.message ?: "Unable to stop recording service."
                    )
                }
            }
            return
        }
        if (isStopping) return

        val missingPermissions = buildList {
            if (ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.RECORD_AUDIO)
            }
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        if (missingPermissions.isNotEmpty()) {
            permissionLauncher.launch(missingPermissions.toTypedArray())
        } else {
            launchMediaProjectionPrompt()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.refreshRecordings()
    }

    LaunchedEffect(sessionState) {
        val err = (sessionState as? RecordingSessionState.Error)?.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(err)
        viewModel.clearRecordingError()
    }

    Scaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState)
        },
        topBar = {
            HomeTopBar(
                recordingsCount = recordings.size,
                onOpenRecordedVideos = onOpenRecordedVideos
            )
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val isWideLayout = maxWidth >= 720.dp
            val scrollState = rememberScrollState()

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = if (isWideLayout) 1040.dp else 600.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HeroRecordingCard(
                        sessionState = sessionState,
                        onRecordClick = ::onRecordButtonClicked
                    )

                    EncoderAndAudioSection(
                        codec = settings.videoCodec
                    )
                    OrientationSection(
                        selected = settings.orientation,
                        enabled = controlsEnabled,
                        onSelect = viewModel::setOrientation
                    )
                    val portraitMaxDims = remember(displayInfo) {
                        getPortraitDimensions(displayInfo.widthPx, displayInfo.heightPx)
                    }
                    val landscapeMaxDims = remember(displayInfo) {
                        getLandscapeDimensions(displayInfo.widthPx, displayInfo.heightPx)
                    }
                    EncodingParametersSection(
                        settings = settings,
                        maxDisplayFps = displayInfo.refreshRateHz,
                        portraitMaxDims = portraitMaxDims,
                        landscapeMaxDims = landscapeMaxDims,
                        maxHardwareBitrateMbps = remember(settings.videoCodec) {
                            EncodingSpec.queryMaxHardwareBitrateBps(settings.videoCodec.mimeType) / 1_000_000f
                        },
                        enabled = controlsEnabled,
                        onUpdateIFrameInterval = viewModel::setIFrameIntervalSeconds,
                        onUpdateKeyframeInterval = viewModel::setKeyframeIntervalSeconds,
                        onUpdateIdrInterval = viewModel::setIdrIntervalSeconds,
                        onUpdateBFrames = viewModel::setBFrames,
                        onUpdatePortraitAspectRatio = viewModel::setPortraitAspectRatio,
                        onUpdateLandscapeAspectRatio = viewModel::setLandscapeAspectRatio
                    )
                }
            }
        }
    }
}

@Composable
private fun EncoderAndAudioSection(
    codec: EncodingTab
) {
    SectionCard(
        title = stringResource(R.string.section_encoder_and_audio),
        compact = true
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FixedActiveOptionCard(
                title = codec.shortName,
                icon = Icons.Rounded.Videocam,
                testTag = "encoder_card_h265",
                modifier = Modifier.weight(1f)
            )
            FixedActiveOptionCard(
                title = stringResource(R.string.audio_internal),
                icon = Icons.Rounded.GraphicEq,
                testTag = "audio_internal_card",
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun FixedActiveOptionCard(
    title: String,
    icon: ImageVector,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(16.dp)

    Box(
        modifier = modifier
            .clip(shape)
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = FrameScopeColors.SelectionBlue,
                    modifier = Modifier.size(20.dp)
                )

                ActiveCheckBadge()
            }

            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = FrameScopeColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ActiveCheckBadge() {
    Text(
        text = "✓",
        style = MaterialTheme.typography.labelMedium.copy(
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp
        ),
        color = FrameScopeColors.SelectionBlue
    )
}

@Composable
private fun HomeTopBar(
    recordingsCount: Int,
    onOpenRecordedVideos: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Rounded.Videocam,
            contentDescription = null,
            tint = FrameScopeColors.SelectionBlue,
            modifier = Modifier.size(24.dp)
        )

        Spacer(modifier = Modifier.width(10.dp))

        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.titleLarge.copy(
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            ),
            color = FrameScopeColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(contentAlignment = Alignment.TopEnd) {
                NeumorphicIconButton(
                    onClick = onOpenRecordedVideos,
                    size = 40.dp,
                    modifier = Modifier.testTag("topbar_videos_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VideoLibrary,
                        contentDescription = "Open recorded videos",
                        tint = FrameScopeColors.TextSecondary,
                        modifier = Modifier.size(19.dp)
                    )
                }
                if (recordingsCount > 0) {
                    Box(
                        modifier = Modifier
                            .offset(x = 2.dp, y = (-2).dp)
                            .clip(CircleShape)
                            .background(FrameScopeColors.SelectionBlue)
                            .border(1.5.dp, FrameScopeColors.Background, CircleShape)
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = recordingsCount.toString(),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = Color.White
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroRecordingCard(
    sessionState: RecordingSessionState,
    onRecordClick: () -> Unit
) {
    val isRecording = sessionState is RecordingSessionState.Recording
    val isStopping = sessionState is RecordingSessionState.Stopping

    val elapsedSeconds = (sessionState as? RecordingSessionState.Recording)?.elapsedSeconds ?: 0L

    NeumorphicGlassCard(
        cornerRadius = 22.dp,
        elevation = 0.dp,
        accentBorder = if (isRecording) FrameScopeColors.RecordRed else null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = formatTimer(elapsedSeconds),
                style = MaterialTheme.typography.headlineLarge.copy(
                    fontFamily = OutfitFontFamily,
                    fontFeatureSettings = "tnum",
                    fontSize = 32.sp,
                    lineHeight = 36.sp,
                    letterSpacing = 1.2.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = FrameScopeColors.TextPrimary,
                modifier = Modifier.testTag("recording_timer_text")
            )

            Spacer(modifier = Modifier.height(10.dp))

            val buttonShape = RoundedCornerShape(50)
            val idleGreenColor = if (FrameScopeColors.IsDark) Color(0xFF16A34A) else FrameScopeColors.ReadyGreen
            val buttonColor = if (isRecording) FrameScopeColors.RecordRedDark else idleGreenColor

            Button(
                onClick = onRecordClick,
                enabled = !isStopping,
                shape = buttonShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = buttonColor,
                    contentColor = Color.White,
                    disabledContainerColor = FrameScopeColors.ElevatedSurface,
                    disabledContentColor = FrameScopeColors.TextSecondary
                ),
                contentPadding = PaddingValues(vertical = 11.dp, horizontal = 20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("record_action_button")
            ) {
                if (isRecording) {
                    Icon(
                        imageVector = Icons.Rounded.Stop,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                } else if (!isStopping) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(FrameScopeColors.RecordRed)
                            .border(1.5.dp, Color.White, CircleShape)
                    )
                    Spacer(modifier = Modifier.width(9.dp))
                }
                Text(
                    text = when {
                        isStopping -> stringResource(R.string.recording_stopping)
                        isRecording -> stringResource(R.string.action_stop)
                        else -> stringResource(R.string.action_record)
                    },
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                )
            }
        }
    }
}

@Composable
private fun OrientationSection(
    selected: RecordingOrientation,
    enabled: Boolean,
    onSelect: (RecordingOrientation) -> Unit
) {
    SectionCard(
        title = stringResource(R.string.section_orientation),
        compact = true
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SelectableOptionCard(
                title = stringResource(R.string.orientation_portrait),
                icon = Icons.Rounded.StayCurrentPortrait,
                selected = selected == RecordingOrientation.PORTRAIT,
                enabled = enabled,
                compact = true,
                testTag = "orientation_portrait_card",
                onClick = { onSelect(RecordingOrientation.PORTRAIT) },
                modifier = Modifier.weight(1f)
            )
            SelectableOptionCard(
                title = stringResource(R.string.orientation_landscape),
                icon = Icons.Rounded.StayCurrentLandscape,
                selected = selected == RecordingOrientation.LANDSCAPE,
                enabled = enabled,
                compact = true,
                testTag = "orientation_landscape_card",
                onClick = { onSelect(RecordingOrientation.LANDSCAPE) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

private enum class EditableEncodingParam(
    val label: String,
    val unitSuffix: String,
    val minValue: Int,
    val testTag: String
) {
    I_FRAME("I-Frame Interval", "seconds", 1, "i_frame_interval"),
    KEYFRAME("Keyframe Interval", "seconds", 1, "keyframe_interval"),
    IDR("IDR Interval", "seconds", 1, "idr_interval"),
    B_FRAMES("B-Frames", "", 0, "b_frames")
}

private enum class EditableCaptureParam(
    val label: String,
    val testTag: String
) {
    PORTRAIT_ASPECT("Portrait Aspect Ratio", "portrait_aspect"),
    LANDSCAPE_ASPECT("Landscape Aspect Ratio", "landscape_aspect")
}

@Composable
private fun EncodingParametersSection(
    settings: AppSettings,
    maxDisplayFps: Int,
    portraitMaxDims: VideoDimensions,
    landscapeMaxDims: VideoDimensions,
    maxHardwareBitrateMbps: Float,
    enabled: Boolean,
    onUpdateIFrameInterval: (Int) -> Unit,
    onUpdateKeyframeInterval: (Int) -> Unit,
    onUpdateIdrInterval: (Int) -> Unit,
    onUpdateBFrames: (Int) -> Unit,
    onUpdatePortraitAspectRatio: (Int, Int) -> Unit,
    onUpdateLandscapeAspectRatio: (Int, Int) -> Unit
) {
    var editingParam by remember { mutableStateOf<EditableEncodingParam?>(null) }
    var editingCaptureParam by remember { mutableStateOf<EditableCaptureParam?>(null) }
    val bitrateLabel = remember(maxHardwareBitrateMbps) {
        "${EncodingSpec.formatBitrateMbps(maxHardwareBitrateMbps)} Mbps"
    }
    val isPortraitMax = settings.portraitAspectWidth <= 0 || settings.portraitAspectHeight <= 0
    val portraitAspectLabel = if (isPortraitMax) {
        "Max • ${portraitMaxDims.width}×${portraitMaxDims.height}"
    } else {
        "${settings.portraitAspectWidth}:${settings.portraitAspectHeight}"
    }
    val isLandscapeMax = settings.landscapeAspectWidth <= 0 || settings.landscapeAspectHeight <= 0
    val landscapeAspectLabel = if (isLandscapeMax) {
        "Max • ${landscapeMaxDims.width}×${landscapeMaxDims.height}"
    } else {
        "${settings.landscapeAspectWidth}:${settings.landscapeAspectHeight}"
    }

    NeumorphicGlassCard(
        cornerRadius = 20.dp,
        elevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp)
        ) {
            CompactEditableParamRow(
                label = EditableEncodingParam.I_FRAME.label,
                valueText = "${settings.iFrameIntervalSeconds} seconds",
                enabled = enabled,
                editTestTag = "edit_i_frame_interval_button",
                onEditClick = { editingParam = EditableEncodingParam.I_FRAME }
            )
            HorizontalDivider(
                thickness = 0.5.dp,
                color = FrameScopeColors.BorderSubtle
            )
            CompactEditableParamRow(
                label = EditableEncodingParam.KEYFRAME.label,
                valueText = "${settings.keyframeIntervalSeconds} seconds",
                enabled = enabled,
                editTestTag = "edit_keyframe_interval_button",
                onEditClick = { editingParam = EditableEncodingParam.KEYFRAME }
            )
            HorizontalDivider(
                thickness = 0.5.dp,
                color = FrameScopeColors.BorderSubtle
            )
            CompactEditableParamRow(
                label = EditableEncodingParam.IDR.label,
                valueText = "${settings.idrIntervalSeconds} seconds",
                enabled = enabled,
                editTestTag = "edit_idr_interval_button",
                onEditClick = { editingParam = EditableEncodingParam.IDR }
            )
            HorizontalDivider(
                thickness = 0.5.dp,
                color = FrameScopeColors.BorderSubtle
            )
            CompactEditableParamRow(
                label = EditableEncodingParam.B_FRAMES.label,
                valueText = "${settings.bFrames}",
                enabled = enabled,
                editTestTag = "edit_b_frames_button",
                onEditClick = { editingParam = EditableEncodingParam.B_FRAMES }
            )
            HorizontalDivider(
                thickness = 0.5.dp,
                color = FrameScopeColors.BorderSubtle
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
                    .testTag("fps_display_driven_row"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "FPS",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = FrameScopeColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Display-Driven • ${maxDisplayFps} FPS",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.sp,
                        fontFeatureSettings = "tnum",
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = FrameScopeColors.SelectionBlue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            HorizontalDivider(
                thickness = 0.5.dp,
                color = FrameScopeColors.BorderSubtle
            )
            CompactEditableParamRow(
                label = EditableCaptureParam.PORTRAIT_ASPECT.label,
                valueText = portraitAspectLabel,
                valueColor = if (isPortraitMax) FrameScopeColors.SelectionBlue else FrameScopeColors.TextPrimary,
                enabled = enabled,
                editTestTag = "edit_portrait_aspect_button",
                onEditClick = { editingCaptureParam = EditableCaptureParam.PORTRAIT_ASPECT }
            )
            HorizontalDivider(
                thickness = 0.5.dp,
                color = FrameScopeColors.BorderSubtle
            )
            CompactEditableParamRow(
                label = EditableCaptureParam.LANDSCAPE_ASPECT.label,
                valueText = landscapeAspectLabel,
                valueColor = if (isLandscapeMax) FrameScopeColors.SelectionBlue else FrameScopeColors.TextPrimary,
                enabled = enabled,
                editTestTag = "edit_landscape_aspect_button",
                onEditClick = { editingCaptureParam = EditableCaptureParam.LANDSCAPE_ASPECT }
            )
            HorizontalDivider(
                thickness = 0.5.dp,
                color = FrameScopeColors.BorderSubtle
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
                    .testTag("bitrate_hw_max_row"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Bitrate",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = FrameScopeColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Max • $bitrateLabel",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.sp,
                        fontFeatureSettings = "tnum",
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = FrameScopeColors.SelectionBlue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            HorizontalDivider(
                thickness = 0.5.dp,
                color = FrameScopeColors.BorderSubtle
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
                    .testTag("bitrate_mode_row"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Bitrate Mode",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = FrameScopeColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "CBR • Hardware Max",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = FrameScopeColors.SelectionBlue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    editingParam?.let { param ->
        val currentValue = when (param) {
            EditableEncodingParam.I_FRAME -> settings.iFrameIntervalSeconds
            EditableEncodingParam.KEYFRAME -> settings.keyframeIntervalSeconds
            EditableEncodingParam.IDR -> settings.idrIntervalSeconds
            EditableEncodingParam.B_FRAMES -> settings.bFrames
        }
        val onValueChange: (Int) -> Unit = when (param) {
            EditableEncodingParam.I_FRAME -> onUpdateIFrameInterval
            EditableEncodingParam.KEYFRAME -> onUpdateKeyframeInterval
            EditableEncodingParam.IDR -> onUpdateIdrInterval
            EditableEncodingParam.B_FRAMES -> onUpdateBFrames
        }
        EncodingParamEditDialog(
            param = param,
            initialValue = currentValue,
            onValueChange = onValueChange,
            onDismiss = { editingParam = null }
        )
    }

    editingCaptureParam?.let { captureParam ->
        when (captureParam) {
            EditableCaptureParam.PORTRAIT_ASPECT -> {
                AspectRatioEditDialog(
                    title = captureParam.label,
                    testTagPrefix = captureParam.testTag,
                    initialWidth = settings.portraitAspectWidth,
                    initialHeight = settings.portraitAspectHeight,
                    onRatioChange = onUpdatePortraitAspectRatio,
                    onDismiss = { editingCaptureParam = null }
                )
            }
            EditableCaptureParam.LANDSCAPE_ASPECT -> {
                AspectRatioEditDialog(
                    title = captureParam.label,
                    testTagPrefix = captureParam.testTag,
                    initialWidth = settings.landscapeAspectWidth,
                    initialHeight = settings.landscapeAspectHeight,
                    onRatioChange = onUpdateLandscapeAspectRatio,
                    onDismiss = { editingCaptureParam = null }
                )
            }
        }
    }
}

@Composable
private fun CompactEditableParamRow(
    label: String,
    valueText: String,
    enabled: Boolean,
    editTestTag: String,
    onEditClick: () -> Unit,
    valueColor: Color = FrameScopeColors.TextPrimary
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            ),
            color = FrameScopeColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = valueText,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 13.sp,
                fontFeatureSettings = "tnum",
                fontWeight = FontWeight.SemiBold
            ),
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        IconButton(
            onClick = onEditClick,
            enabled = enabled,
            modifier = Modifier.testTag(editTestTag)
        ) {
            Icon(
                imageVector = Icons.Rounded.Edit,
                contentDescription = "Edit $label",
                tint = if (enabled) FrameScopeColors.SelectionBlue else FrameScopeColors.TextSecondary,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun EncodingParamEditDialog(
    param: EditableEncodingParam,
    initialValue: Int,
    onValueChange: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember(param) { mutableStateOf(initialValue.toString()) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(param) {
        runCatching { focusRequester.requestFocus() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FrameScopeColors.BackgroundSecondary,
        shape = RoundedCornerShape(18.dp),
        title = {
            Text(
                text = param.label,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = FrameScopeColors.TextPrimary
            )
        },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { raw ->
                    val digitsOnly = raw.filter { it.isDigit() }
                    text = digitsOnly
                    val parsed = digitsOnly.toIntOrNull()
                    if (parsed != null && parsed >= param.minValue) {
                        onValueChange(parsed)
                    }
                },
                singleLine = true,
                suffix = if (param.unitSuffix.isNotEmpty()) {
                    {
                        Text(
                            text = param.unitSuffix,
                            color = FrameScopeColors.TextSecondary
                        )
                    }
                } else null,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { onDismiss() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .testTag("edit_${param.testTag}_input")
            )
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("edit_${param.testTag}_done")
            ) {
                Text(
                    text = "Done",
                    color = FrameScopeColors.SelectionBlue,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    )
}

@Composable
private fun AspectRatioEditDialog(
    title: String,
    testTagPrefix: String,
    initialWidth: Int,
    initialHeight: Int,
    onRatioChange: (Int, Int) -> Unit,
    onDismiss: () -> Unit
) {
    var widthText by remember(testTagPrefix) {
        mutableStateOf(if (initialWidth > 0) initialWidth.toString() else "")
    }
    var heightText by remember(testTagPrefix) {
        mutableStateOf(if (initialHeight > 0) initialHeight.toString() else "")
    }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(testTagPrefix) {
        runCatching { focusRequester.requestFocus() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FrameScopeColors.BackgroundSecondary,
        shape = RoundedCornerShape(18.dp),
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = FrameScopeColors.TextPrimary
            )
        },
        text = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = widthText,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }
                        widthText = digits
                        val w = digits.toIntOrNull()
                        val h = heightText.toIntOrNull()
                        if (w != null && w >= 1 && h != null && h >= 1) {
                            onRatioChange(w, h)
                        }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Next
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester)
                        .testTag("edit_${testTagPrefix}_width_input")
                )
                Text(
                    text = ":",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = FrameScopeColors.TextPrimary
                )
                OutlinedTextField(
                    value = heightText,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }
                        heightText = digits
                        val w = widthText.toIntOrNull()
                        val h = digits.toIntOrNull()
                        if (w != null && w >= 1 && h != null && h >= 1) {
                            onRatioChange(w, h)
                        }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { onDismiss() }),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("edit_${testTagPrefix}_height_input")
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    onRatioChange(0, 0)
                    onDismiss()
                },
                modifier = Modifier.testTag("edit_${testTagPrefix}_max")
            ) {
                Text(
                    text = "Max",
                    color = FrameScopeColors.TextSecondary,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("edit_${testTagPrefix}_done")
            ) {
                Text(
                    text = "Done",
                    color = FrameScopeColors.SelectionBlue,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    )
}

private data class DeviceDisplayInfo(
    val widthPx: Int,
    val heightPx: Int,
    val densityDpi: Int,
    val refreshRateHz: Int
)

private fun readDisplayMetrics(context: Context): DeviceDisplayInfo {
    val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    val bounds = windowManager.maximumWindowMetrics.bounds
    val densityDpi = context.resources.displayMetrics.densityDpi
    val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
    val defaultDisplay = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)
    val refreshRate = defaultDisplay?.supportedModes
        ?.maxOfOrNull { it.refreshRate }
        ?.toInt()
        ?.coerceAtLeast(1)
        ?: defaultDisplay?.refreshRate?.toInt()?.coerceAtLeast(1)
        ?: 60
    return DeviceDisplayInfo(
        widthPx = bounds.width().coerceAtLeast(16),
        heightPx = bounds.height().coerceAtLeast(16),
        densityDpi = densityDpi.coerceAtLeast(1),
        refreshRateHz = refreshRate
    )
}

private fun formatTimer(totalSeconds: Long): String {
    val hrs = totalSeconds / 3600
    val mins = (totalSeconds % 3600) / 60
    val secs = totalSeconds % 60
    return if (hrs > 0) {
        String.format(Locale.getDefault(), "%02d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(Locale.getDefault(), "%02d:%02d", mins, secs)
    }
}
