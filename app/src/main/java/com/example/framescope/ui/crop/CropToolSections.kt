package com.example.framescope.ui.crop

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.framescope.capability.OptionSupportInfo
import com.example.framescope.crop.CanvasAspectMode
import com.example.framescope.crop.CropAspectRatio
import com.example.framescope.crop.CropImportSource
import com.example.framescope.crop.CropMediaType
import com.example.framescope.crop.CropProjectRecord
import com.example.framescope.crop.ImageExportFormatOption
import com.example.framescope.crop.VideoBitrateMode
import com.example.framescope.crop.VideoExportFormatOption
import java.io.File
import androidx.compose.ui.graphics.Brush
import com.example.framescope.ui.components.AlternativeInUseBanner
import com.example.framescope.ui.components.NeumorphicGlassCard
import com.example.framescope.ui.components.SectionCard
import com.example.framescope.ui.components.SupportStatusPill
import com.example.framescope.ui.components.neumorphicShadow
import com.example.framescope.ui.theme.FrameScopeColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

private enum class TimelineDragTarget {
    NONE,
    START_HANDLE,
    END_HANDLE,
    PLAYHEAD,
    TRACK_SCRUB
}

@Composable
internal fun ImportInterfaceCard(
    hasLoadedMedia: Boolean,
    importSupport: Map<CropImportSource, OptionSupportInfo> = emptyMap(),
    onPickAll: () -> Unit,
    onPickVideo: () -> Unit,
    onPickImage: () -> Unit,
    onPickFromFile: () -> Unit,
    onCancelImport: () -> Unit
) {
    val allInfo = importSupport[CropImportSource.ALL] ?: OptionSupportInfo(true)
    val videoInfo = importSupport[CropImportSource.VIDEO] ?: OptionSupportInfo(true)
    val imageInfo = importSupport[CropImportSource.IMAGE] ?: OptionSupportInfo(true)
    val fileInfo = importSupport[CropImportSource.FILE] ?: OptionSupportInfo(true)

    SectionCard(
        title = "Import Media",
        trailing = if (hasLoadedMedia) {
            {
                TextButton(
                    onClick = onCancelImport,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text("Close", color = FrameScopeColors.TextSecondary)
                }
            }
        } else {
            null
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ImportTileButton(
                    label = "All",
                    icon = Icons.Rounded.Collections,
                    supportInfo = allInfo,
                    testTag = "crop_import_all",
                    onClick = onPickAll,
                    modifier = Modifier.weight(1f)
                )
                ImportTileButton(
                    label = "Video",
                    icon = Icons.Rounded.VideoLibrary,
                    supportInfo = videoInfo,
                    testTag = "crop_import_video",
                    onClick = onPickVideo,
                    modifier = Modifier.weight(1f)
                )
                ImportTileButton(
                    label = "Image",
                    icon = Icons.Rounded.Image,
                    supportInfo = imageInfo,
                    testTag = "crop_import_image",
                    onClick = onPickImage,
                    modifier = Modifier.weight(1f)
                )
            }

            OutlinedButton(
                onClick = onPickFromFile,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, FrameScopeColors.SelectionBlue),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = FrameScopeColors.SelectionBlueTint,
                    contentColor = FrameScopeColors.TextPrimary
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 13.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("crop_import_file")
            ) {
                Icon(
                    imageVector = Icons.Rounded.FolderOpen,
                    contentDescription = null,
                    tint = FrameScopeColors.SelectionBlue,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Pick From File",
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.weight(1f)
                )
                SupportStatusPill(isSupported = fileInfo.isSupported)
            }

            val unsupportedFallback = listOf(allInfo, videoInfo, imageInfo, fileInfo)
                .firstOrNull { !it.isSupported && !it.alternativeName.isNullOrBlank() }
                ?.alternativeName
            if (unsupportedFallback != null) {
                AlternativeInUseBanner(alternativeName = unsupportedFallback)
            }
        }
    }
}

@Composable
private fun ImportTileButton(
    label: String,
    icon: ImageVector,
    supportInfo: OptionSupportInfo,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .neumorphicShadow(
                cornerRadius = 16.dp,
                elevation = 4.dp,
                lightColor = FrameScopeColors.NeuShadowLight,
                darkColor = FrameScopeColors.NeuShadowDark
            )
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(FrameScopeColors.GlassFillTop, FrameScopeColors.InnerSurface)
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    listOf(FrameScopeColors.GlassRimTop, FrameScopeColors.GlassRimBottom)
                ),
                shape = shape
            )
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Spacer(modifier = Modifier.width(18.dp))
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = FrameScopeColors.SelectionBlue,
                    modifier = Modifier.size(22.dp)
                )
                SupportStatusPill(
                    isSupported = supportInfo.isSupported,
                    compact = true
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = FrameScopeColors.TextPrimary
            )
        }
    }
}

@Composable
internal fun CanvasAspectOptionsBar(
    customWidth: String,
    customHeight: String,
    onCustomChanged: (String, String) -> Unit,
    onClose: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("crop_canvas_options_bar"),
        shape = RoundedCornerShape(12.dp),
        color = FrameScopeColors.CardSurface,
        border = BorderStroke(1.dp, FrameScopeColors.SelectionBlue.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = customWidth,
                onValueChange = { onCustomChanged(it, customHeight) },
                singleLine = true,
                label = { Text("Canvas W") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = FrameScopeColors.SelectionBlue,
                    unfocusedBorderColor = FrameScopeColors.BorderSubtle,
                    focusedTextColor = FrameScopeColors.TextPrimary,
                    unfocusedTextColor = FrameScopeColors.TextPrimary
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("custom_canvas_width")
            )
            Text(":", color = FrameScopeColors.TextSecondary, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = customHeight,
                onValueChange = { onCustomChanged(customWidth, it) },
                singleLine = true,
                label = { Text("Canvas H") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = FrameScopeColors.SelectionBlue,
                    unfocusedBorderColor = FrameScopeColors.BorderSubtle,
                    focusedTextColor = FrameScopeColors.TextPrimary,
                    unfocusedTextColor = FrameScopeColors.TextPrimary
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("custom_canvas_height")
            )
            TextButton(
                onClick = onClose,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Text("Done", color = FrameScopeColors.SelectionBlue, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
internal fun VideoTimelineSection(
    durationMs: Long,
    trimStartMs: Long,
    trimEndMs: Long,
    currentPositionMs: Long,
    onSeek: (Long, Boolean) -> Unit,
    onTrimRangeChanged: (Long, Long) -> Unit,
    onScrubStart: () -> Unit = {},
    onScrubTo: (Long) -> Unit = { pos -> onSeek(pos, false) },
    onScrubEnd: () -> Unit = {}
) {
    val safeDuration = durationMs.coerceAtLeast(1L)
    val safeStart = trimStartMs.coerceIn(0L, safeDuration)
    val safeEnd = trimEndMs.coerceIn(safeStart, safeDuration).let {
        if (it <= safeStart && safeDuration > 0L) safeDuration else it
    }
    val safePos = currentPositionMs.coerceIn(0L, safeDuration)

    val density = LocalDensity.current
    val handleHitPx = with(density) { 24.dp.toPx() }
    val trackPadPx = with(density) { 14.dp.toPx() }
    val tapSlopPx = with(density) { 8.dp.toPx() }

    val isDraggingState = remember { mutableStateOf(false) }
    val localStartMsState = remember { mutableLongStateOf(safeStart) }
    val localEndMsState = remember { mutableLongStateOf(safeEnd) }
    val localPosMsState = remember { mutableLongStateOf(safePos) }

    LaunchedEffect(safeStart, safeEnd, safePos) {
        if (!isDraggingState.value) {
            localStartMsState.longValue = safeStart
            localEndMsState.longValue = safeEnd
            localPosMsState.longValue = safePos
        }
    }

    val displayStart = if (isDraggingState.value) localStartMsState.longValue.coerceIn(0L, safeDuration) else safeStart
    val displayEnd = if (isDraggingState.value) localEndMsState.longValue.coerceIn(displayStart, safeDuration) else safeEnd
    val displayPos = if (isDraggingState.value) localPosMsState.longValue.coerceIn(0L, safeDuration) else safePos

    val latestDuration by rememberUpdatedState(safeDuration)
    val latestStart by rememberUpdatedState(safeStart)
    val latestEnd by rememberUpdatedState(safeEnd)
    val latestPos by rememberUpdatedState(safePos)

    var editingBound by remember { mutableStateOf<TrimTimeBound?>(null) }

    editingBound?.let { bound ->
        TrimTimeInputDialog(
            bound = bound,
            durationMs = safeDuration,
            currentStartMs = safeStart,
            currentEndMs = safeEnd,
            onDismiss = { editingBound = null },
            onConfirmMs = { enteredMs ->
                val minSpan = minOf(500L, safeDuration)
                if (bound == TrimTimeBound.START) {
                    val nextStart = enteredMs.coerceIn(0L, (safeEnd - minSpan).coerceAtLeast(0L))
                    onTrimRangeChanged(nextStart, safeEnd)
                    onSeek(nextStart, false)
                } else {
                    val nextEnd = enteredMs.coerceIn((safeStart + minSpan).coerceAtMost(safeDuration), safeDuration)
                    onTrimRangeChanged(safeStart, nextEnd)
                    onSeek(nextEnd, false)
                }
                editingBound = null
            }
        )
    }

    NeumorphicGlassCard(
        modifier = Modifier.testTag("crop_video_timeline_card"),
        cornerRadius = 18.dp,
        elevation = 5.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = FrameScopeColors.InnerSurface,
                    border = BorderStroke(1.dp, FrameScopeColors.SelectionBlue.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { editingBound = TrimTimeBound.START }
                        .testTag("trim_start_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Start ${formatTimelineMs(displayStart)}",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = FontFamily.Default,
                                fontFeatureSettings = "tnum",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = FrameScopeColors.TextPrimary
                        )
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = "Edit start time",
                            tint = FrameScopeColors.SelectionBlue,
                            modifier = Modifier.size(11.dp)
                        )
                    }
                }

                Text(
                    text = formatTimelineMs(displayPos),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = FontFamily.Default,
                        fontFeatureSettings = "tnum",
                        fontWeight = FontWeight.Bold
                    ),
                    color = FrameScopeColors.SelectionBlue
                )

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = FrameScopeColors.InnerSurface,
                    border = BorderStroke(1.dp, FrameScopeColors.SelectionBlue.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { editingBound = TrimTimeBound.END }
                        .testTag("trim_end_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "End ${formatTimelineMs(displayEnd)}",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = FontFamily.Default,
                                fontFeatureSettings = "tnum",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = FrameScopeColors.TextPrimary
                        )
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = "Edit end time",
                            tint = FrameScopeColors.SelectionBlue,
                            modifier = Modifier.size(11.dp)
                        )
                    }
                }
            }

            val innerSurfaceColor = FrameScopeColors.InnerSurface
            val selectionBlueTintColor = FrameScopeColors.SelectionBlueTint
            val selectionBlueColor = FrameScopeColors.SelectionBlue
            val textPrimaryColor = FrameScopeColors.TextPrimary

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .testTag("crop_video_timeline")
                    .pointerInput(durationMs) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()

                            val trackLeft = trackPadPx
                            val trackRight = (size.width - trackPadPx).coerceAtLeast(trackLeft + 1f)
                            val trackWidth = (trackRight - trackLeft).coerceAtLeast(1f)
                            val dur = latestDuration.toFloat().coerceAtLeast(1f)

                            fun msToX(ms: Long): Float =
                                trackLeft + (ms.toFloat() / dur).coerceIn(0f, 1f) * trackWidth

                            fun xToMs(x: Float): Long =
                                (((x - trackLeft) / trackWidth).coerceIn(0f, 1f) * dur).roundToLong()

                            val initStart = latestStart
                            val initEnd = latestEnd
                            val initPos = latestPos
                            val startX = msToX(initStart)
                            val endX = msToX(initEnd)
                            val playX = msToX(initPos)
                            val downX = down.position.x

                            val dPlay = abs(downX - playX)
                            val dStart = abs(downX - startX)
                            val dEnd = abs(downX - endX)

                            val target = when {
                                dPlay <= handleHitPx && dPlay < dStart && dPlay < dEnd -> TimelineDragTarget.PLAYHEAD
                                dStart <= handleHitPx && dStart <= dEnd -> TimelineDragTarget.START_HANDLE
                                dEnd <= handleHitPx -> TimelineDragTarget.END_HANDLE
                                dPlay <= handleHitPx -> TimelineDragTarget.PLAYHEAD
                                else -> TimelineDragTarget.TRACK_SCRUB
                            }

                            isDraggingState.value = true
                            localStartMsState.longValue = initStart
                            localEndMsState.longValue = initEnd
                            localPosMsState.longValue = initPos

                            var totalMoved = 0f
                            var scrubStarted = false
                            var lastVmEmitUptime = 0L

                            if (target == TimelineDragTarget.PLAYHEAD ||
                                target == TimelineDragTarget.START_HANDLE ||
                                target == TimelineDragTarget.END_HANDLE
                            ) {
                                scrubStarted = true
                                onScrubStart()
                            }

                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val primary = event.changes.firstOrNull() ?: break
                                    if (!primary.pressed) {
                                        primary.consume()
                                        if (target == TimelineDragTarget.TRACK_SCRUB && totalMoved <= tapSlopPx) {
                                            val tappedMs = xToMs(primary.position.x)
                                            localPosMsState.longValue = tappedMs
                                            onSeek(tappedMs, true)
                                        }
                                        break
                                    }

                                    val delta = primary.positionChange()
                                    if (delta != Offset.Zero) {
                                        primary.consume()
                                        totalMoved += abs(delta.x)
                                        val draggedMs = xToMs(primary.position.x)
                                        val now = SystemClock.uptimeMillis()

                                        when (target) {
                                            TimelineDragTarget.START_HANDLE -> {
                                                val minSpan = minOf(500L, latestDuration)
                                                val nextStart = draggedMs.coerceIn(0L, (initEnd - minSpan).coerceAtLeast(0L))
                                                localStartMsState.longValue = nextStart
                                                localEndMsState.longValue = initEnd
                                                localPosMsState.longValue = nextStart
                                                if (now - lastVmEmitUptime >= 24L) {
                                                    lastVmEmitUptime = now
                                                    onTrimRangeChanged(nextStart, initEnd)
                                                    onScrubTo(nextStart)
                                                }
                                            }
                                            TimelineDragTarget.END_HANDLE -> {
                                                val minSpan = minOf(500L, latestDuration)
                                                val nextEnd = draggedMs.coerceIn((initStart + minSpan).coerceAtMost(latestDuration), latestDuration)
                                                localStartMsState.longValue = initStart
                                                localEndMsState.longValue = nextEnd
                                                localPosMsState.longValue = nextEnd
                                                if (now - lastVmEmitUptime >= 24L) {
                                                    lastVmEmitUptime = now
                                                    onTrimRangeChanged(initStart, nextEnd)
                                                    onScrubTo(nextEnd)
                                                }
                                            }
                                            TimelineDragTarget.PLAYHEAD,
                                            TimelineDragTarget.TRACK_SCRUB -> {
                                                if (!scrubStarted && totalMoved > tapSlopPx * 0.45f) {
                                                    scrubStarted = true
                                                    onScrubStart()
                                                }
                                                if (scrubStarted) {
                                                    localPosMsState.longValue = draggedMs
                                                    if (now - lastVmEmitUptime >= 24L) {
                                                        lastVmEmitUptime = now
                                                        onScrubTo(draggedMs)
                                                    }
                                                }
                                            }
                                            TimelineDragTarget.NONE -> Unit
                                        }
                                    }
                                }
                            } finally {
                                when (target) {
                                    TimelineDragTarget.START_HANDLE -> {
                                        val finalStart = localStartMsState.longValue
                                        onTrimRangeChanged(finalStart, initEnd)
                                        onScrubTo(finalStart)
                                        onScrubEnd()
                                    }
                                    TimelineDragTarget.END_HANDLE -> {
                                        val finalEnd = localEndMsState.longValue
                                        onTrimRangeChanged(initStart, finalEnd)
                                        onScrubTo(finalEnd)
                                        onScrubEnd()
                                    }
                                    TimelineDragTarget.PLAYHEAD,
                                    TimelineDragTarget.TRACK_SCRUB -> {
                                        if (scrubStarted) {
                                            onScrubTo(localPosMsState.longValue)
                                            onScrubEnd()
                                        }
                                    }
                                    TimelineDragTarget.NONE -> Unit
                                }
                                isDraggingState.value = false
                            }
                        }
                    }
            ) {
                val trackLeft = trackPadPx
                val trackRight = (size.width - trackPadPx).coerceAtLeast(trackLeft + 1f)
                val trackWidth = (trackRight - trackLeft).coerceAtLeast(1f)
                val centerY = size.height / 2f
                val trackHeight = 14.dp.toPx()
                val trackTop = centerY - trackHeight / 2f

                val activeStart = if (isDraggingState.value) localStartMsState.longValue.coerceIn(0L, safeDuration) else safeStart
                val activeEnd = if (isDraggingState.value) localEndMsState.longValue.coerceIn(activeStart, safeDuration) else safeEnd
                val activePos = if (isDraggingState.value) localPosMsState.longValue.coerceIn(0L, safeDuration) else safePos

                val startFrac = (activeStart.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
                val endFrac = (activeEnd.toFloat() / safeDuration.toFloat()).coerceIn(startFrac, 1f)
                val posFrac = (activePos.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)

                val startX = trackLeft + startFrac * trackWidth
                val endX = trackLeft + endFrac * trackWidth
                val playX = trackLeft + posFrac * trackWidth

                // Full track background
                drawRoundRect(
                    color = innerSurfaceColor,
                    topLeft = Offset(trackLeft, trackTop),
                    size = Size(trackWidth, trackHeight),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                )

                // Active trim segment
                val activeW = (endX - startX).coerceAtLeast(2f)
                drawRoundRect(
                    color = selectionBlueTintColor,
                    topLeft = Offset(startX, trackTop),
                    size = Size(activeW, trackHeight),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                )
                drawLine(
                    color = selectionBlueColor,
                    start = Offset(startX, trackTop),
                    end = Offset(endX, trackTop),
                    strokeWidth = 2.dp.toPx()
                )
                drawLine(
                    color = selectionBlueColor,
                    start = Offset(startX, trackTop + trackHeight),
                    end = Offset(endX, trackTop + trackHeight),
                    strokeWidth = 2.dp.toPx()
                )

                // Start & End trim handles
                val handleW = 7.dp.toPx()
                val handleH = 26.dp.toPx()
                drawRoundRect(
                    color = selectionBlueColor,
                    topLeft = Offset(startX - handleW / 2f, centerY - handleH / 2f),
                    size = Size(handleW, handleH),
                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                )
                drawRoundRect(
                    color = selectionBlueColor,
                    topLeft = Offset(endX - handleW / 2f, centerY - handleH / 2f),
                    size = Size(handleW, handleH),
                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                )

                // Playhead line + knob
                drawLine(
                    color = textPrimaryColor,
                    start = Offset(playX, centerY - 17.dp.toPx()),
                    end = Offset(playX, centerY + 17.dp.toPx()),
                    strokeWidth = 2.5.dp.toPx()
                )
                drawCircle(
                    color = textPrimaryColor,
                    radius = 6.5.dp.toPx(),
                    center = Offset(playX, centerY)
                )
                drawCircle(
                    color = selectionBlueColor,
                    radius = 3.5.dp.toPx(),
                    center = Offset(playX, centerY)
                )
            }
        }
    }
}

@Composable
internal fun AspectRatioSection(
    selected: CropAspectRatio,
    customWidth: String,
    customHeight: String,
    customError: String?,
    enabled: Boolean = true,
    aspectRatioSupport: Map<CropAspectRatio, OptionSupportInfo> = emptyMap(),
    onSelectRatio: (CropAspectRatio) -> Unit,
    onCustomChanged: (String, String) -> Unit
) {
    val selectedSupport = aspectRatioSupport[selected] ?: OptionSupportInfo(true)

    NeumorphicGlassCard(
        modifier = Modifier
            .alpha(if (enabled) 1f else 0.55f)
            .testTag("selection_aspect_ratio_section"),
        cornerRadius = 18.dp,
        elevation = 5.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val tileCount = CropAspectRatio.entries.size
                val spacing = 5.dp
                val fitWidth = (maxWidth - spacing * (tileCount - 1)) / tileCount
                val useEvenRow = fitWidth >= 46.dp

                Row(
                    modifier = if (useEvenRow) {
                        Modifier.fillMaxWidth()
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    },
                    horizontalArrangement = Arrangement.spacedBy(spacing)
                ) {
                    CropAspectRatio.entries.forEach { ratio ->
                        val isSelected = selected == ratio
                        val ratioInfo = aspectRatioSupport[ratio] ?: OptionSupportInfo(true)
                        val tileModifier = if (useEvenRow) {
                            Modifier.weight(1f)
                        } else {
                            Modifier.widthIn(min = 50.dp)
                        }
                        AspectRatioTile(
                            ratio = ratio,
                            selected = isSelected,
                            enabled = enabled,
                            supportInfo = ratioInfo,
                            onClick = { onSelectRatio(ratio) },
                            modifier = tileModifier
                        )
                    }
                }
            }

            if (selected == CropAspectRatio.CUSTOM) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = customWidth,
                        onValueChange = { if (enabled) onCustomChanged(it, customHeight) },
                        enabled = enabled,
                        singleLine = true,
                        label = { Text("W") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = FrameScopeColors.SelectionBlue,
                            unfocusedBorderColor = FrameScopeColors.BorderSubtle,
                            focusedTextColor = FrameScopeColors.TextPrimary,
                            unfocusedTextColor = FrameScopeColors.TextPrimary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("custom_ratio_width")
                    )
                    Text(":", color = FrameScopeColors.TextSecondary, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = customHeight,
                        onValueChange = { if (enabled) onCustomChanged(customWidth, it) },
                        enabled = enabled,
                        singleLine = true,
                        label = { Text("H") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = FrameScopeColors.SelectionBlue,
                            unfocusedBorderColor = FrameScopeColors.BorderSubtle,
                            focusedTextColor = FrameScopeColors.TextPrimary,
                            unfocusedTextColor = FrameScopeColors.TextPrimary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("custom_ratio_height")
                    )
                }
                if (customError != null) {
                    Text(
                        text = customError,
                        style = MaterialTheme.typography.labelMedium,
                        color = FrameScopeColors.SpecRedText
                    )
                }
            }

            if (!selectedSupport.isSupported && !selectedSupport.alternativeName.isNullOrBlank()) {
                AlternativeInUseBanner(alternativeName = selectedSupport.alternativeName)
            }
        }
    }
}

@Composable
private fun AspectRatioTile(
    ratio: CropAspectRatio,
    selected: Boolean,
    enabled: Boolean,
    supportInfo: OptionSupportInfo,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(11.dp)
    val tintColor = if (selected) FrameScopeColors.SelectionBlue else FrameScopeColors.TextSecondary
    Surface(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(shape)
            .clickable(enabled = enabled, onClick = onClick)
            .testTag("aspect_chip_${ratio.name.lowercase()}"),
        shape = shape,
        color = if (selected) FrameScopeColors.SelectionBlueTint else FrameScopeColors.InnerSurface,
        border = BorderStroke(
            width = if (selected) 1.75.dp else 1.dp,
            color = if (selected) FrameScopeColors.SelectionBlue else FrameScopeColors.BorderSubtle
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            AspectRatioGlyph(
                ratio = ratio,
                tint = tintColor,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = ratio.label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                    fontSize = 10.sp
                ),
                color = if (selected) FrameScopeColors.TextPrimary else FrameScopeColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Clip
            )
            SupportStatusPill(
                isSupported = supportInfo.isSupported,
                compact = true
            )
        }
    }
}

@Composable
private fun AspectRatioGlyph(
    ratio: CropAspectRatio,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val strokePx = 1.6.dp.toPx()
        val pad = 2.dp.toPx()
        val availW = (size.width - pad * 2f).coerceAtLeast(4f)
        val availH = (size.height - pad * 2f).coerceAtLeast(4f)

        when (ratio) {
            CropAspectRatio.FREE -> {
                val l = pad
                val t = pad
                val r = size.width - pad
                val b = size.height - pad
                val seg = availW * 0.3f
                // Top-left bracket
                drawLine(tint, Offset(l, t + seg), Offset(l, t), strokePx, StrokeCap.Round)
                drawLine(tint, Offset(l, t), Offset(l + seg, t), strokePx, StrokeCap.Round)
                // Top-right bracket
                drawLine(tint, Offset(r - seg, t), Offset(r, t), strokePx, StrokeCap.Round)
                drawLine(tint, Offset(r, t), Offset(r, t + seg), strokePx, StrokeCap.Round)
                // Bottom-left bracket
                drawLine(tint, Offset(l, b - seg), Offset(l, b), strokePx, StrokeCap.Round)
                drawLine(tint, Offset(l, b), Offset(l + seg, b), strokePx, StrokeCap.Round)
                // Bottom-right bracket
                drawLine(tint, Offset(r - seg, b), Offset(r, b), strokePx, StrokeCap.Round)
                drawLine(tint, Offset(r, b), Offset(r, b - seg), strokePx, StrokeCap.Round)
            }

            CropAspectRatio.CUSTOM -> {
                val l = pad
                val t = pad
                val w = availW
                val h = availH
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(l, t),
                    size = Size(w, h),
                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                    style = Stroke(width = strokePx)
                )
                val cx = size.width * 0.5f
                val cy = size.height * 0.5f
                val cross = 2.8.dp.toPx()
                drawLine(tint, Offset(cx - cross, cy), Offset(cx + cross, cy), strokePx, StrokeCap.Round)
                drawLine(tint, Offset(cx, cy - cross), Offset(cx, cy + cross), strokePx, StrokeCap.Round)
            }

            else -> {
                val target = ratio.ratio ?: 1f
                val (rw, rh) = if (target >= 1f) {
                    availW to (availW / target).coerceAtLeast(5f)
                } else {
                    (availH * target).coerceAtLeast(5f) to availH
                }
                val l = (size.width - rw) * 0.5f
                val t = (size.height - rh) * 0.5f
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(l, t),
                    size = Size(rw, rh),
                    cornerRadius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx()),
                    style = Stroke(width = strokePx)
                )
            }
        }
    }
}

@Composable
internal fun VideoBitrateModeSection(
    originalBitrateBps: Long?,
    bitrateModeSupport: Map<VideoBitrateMode, OptionSupportInfo> = emptyMap()
) {
    val origMbpsText = if (originalBitrateBps != null && originalBitrateBps > 0L) {
        String.format(Locale.getDefault(), "%.1f Mbps", originalBitrateBps / 1_000_000.0)
    } else {
        "Auto (Original)"
    }
    val origSupport = bitrateModeSupport[VideoBitrateMode.ORIGINAL_PRESERVATION]
        ?: OptionSupportInfo(isSupported = true)

    SectionCard(title = "Bitrate") {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("bitrate_mode_original"),
            shape = RoundedCornerShape(12.dp),
            color = FrameScopeColors.InnerSurface,
            border = BorderStroke(1.dp, FrameScopeColors.BorderSubtle)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Original Bitrate",
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = FrameScopeColors.TextPrimary
                    )
                    Text(
                        text = origMbpsText,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = FontFamily.Default,
                            fontFeatureSettings = "tnum",
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = FrameScopeColors.ReadyGreen
                    )
                }
                SupportStatusPill(isSupported = origSupport.isSupported)
            }
        }
    }
}

@Composable
internal fun ImageFormatSection(
    options: List<ImageExportFormatOption>,
    selected: ImageExportFormatOption?,
    onSelect: (ImageExportFormatOption) -> Unit
) {
    SectionCard(
        title = "Export Format",
        compact = true
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                options.forEach { option ->
                    val isSelected = selected?.id == option.id
                    FormatChip(
                        label = option.label,
                        selected = isSelected,
                        supportInfo = option.supportInfo,
                        testTag = "image_format_${option.id.name.lowercase()}",
                        onClick = { onSelect(option) }
                    )
                }
            }

            if (selected != null && !selected.supportInfo.isSupported && !selected.supportInfo.alternativeName.isNullOrBlank()) {
                AlternativeInUseBanner(alternativeName = selected.supportInfo.alternativeName, compact = true)
            }
        }
    }
}

@Composable
internal fun VideoFormatSection(
    options: List<VideoExportFormatOption>,
    sourceExtension: String
) {
    val mp4Option = options.firstOrNull()
    val supportInfo = mp4Option?.supportInfo ?: OptionSupportInfo(isSupported = true)
    val isAlreadyMp4 = mp4Option?.isOriginal == true ||
        sourceExtension.equals("mp4", ignoreCase = true) ||
        sourceExtension.equals("m4v", ignoreCase = true)
    val statusDetail = if (isAlreadyMp4) {
        "Original MP4 format"
    } else {
        "${sourceExtension.uppercase(Locale.US).ifBlank { "Video" }} → MP4"
    }

    SectionCard(title = "Export Format") {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("video_format_mp4"),
            shape = RoundedCornerShape(12.dp),
            color = FrameScopeColors.InnerSurface,
            border = BorderStroke(1.dp, FrameScopeColors.BorderSubtle)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "MP4",
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = FrameScopeColors.TextPrimary
                    )
                    Text(
                        text = statusDetail,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = FrameScopeColors.TextSecondary
                    )
                }
                SupportStatusPill(isSupported = supportInfo.isSupported)
            }
        }
    }
}

@Composable
private fun FormatChip(
    label: String,
    selected: Boolean,
    supportInfo: OptionSupportInfo,
    testTag: String,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    Surface(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(shape)
            .clickable(onClick = onClick)
            .testTag(testTag),
        shape = shape,
        color = if (selected) FrameScopeColors.SelectionBlueTint else FrameScopeColors.InnerSurface,
        border = BorderStroke(
            if (selected) 1.5.dp else 1.dp,
            if (selected) FrameScopeColors.SelectionBlue else FrameScopeColors.BorderSubtle
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = if (selected) FrameScopeColors.SelectionBlue else FrameScopeColors.TextPrimary
            )
            SupportStatusPill(
                isSupported = supportInfo.isSupported,
                compact = true
            )
        }
    }
}

@Composable
internal fun RecentProjectsSection(
    projects: List<CropProjectRecord>,
    thumbnails: Map<String, Bitmap>,
    activeExportCounts: Map<String, Int> = emptyMap(),
    onOpenSettings: () -> Unit,
    onOpenInGallery: (CropProjectRecord) -> Unit,
    onOpenInfo: (CropProjectRecord) -> Unit = {},
    onEditProject: (CropProjectRecord) -> Unit,
    onShareProject: (CropProjectRecord) -> Unit = {},
    onRequestDelete: (CropProjectRecord) -> Unit
) {
    val timeFormat = remember { SimpleDateFormat("hh:mm a • MMM d", Locale.getDefault()) }

    SectionCard(
        title = "Recent Projects",
        trailing = {
            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("crop_recent_settings_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = "Project settings",
                    tint = FrameScopeColors.TextSecondary
                )
            }
        }
    ) {
        if (projects.isEmpty()) {
            Text(
                text = "No recent crop projects yet. Import a photo or video to start.",
                style = MaterialTheme.typography.bodyMedium,
                color = FrameScopeColors.TextMuted,
                modifier = Modifier.padding(vertical = 8.dp)
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                projects.forEachIndexed { index, project ->
                    val thumb = thumbnails[project.id]
                    val expFileExists = !project.exportedFilePath.isNullOrBlank() &&
                        File(project.exportedFilePath).exists()
                    val cardShape = RoundedCornerShape(18.dp)

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .neumorphicShadow(
                                cornerRadius = 18.dp,
                                elevation = 4.dp,
                                lightColor = FrameScopeColors.NeuShadowLight,
                                darkColor = FrameScopeColors.NeuShadowDark
                            )
                            .clip(cardShape)
                            .background(
                                Brush.linearGradient(
                                    listOf(FrameScopeColors.GlassFillTop, FrameScopeColors.InnerSurface)
                                )
                            )
                            .border(
                                width = 1.dp,
                                brush = Brush.linearGradient(
                                    listOf(FrameScopeColors.GlassRimTop, FrameScopeColors.GlassRimBottom)
                                ),
                                shape = cardShape
                            )
                            .testTag("recent_project_item_$index")
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            // Tapping project card opens directly in Edit mode
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                                    .clickable { onEditProject(project) }
                                    .padding(10.dp)
                                    .testTag("open_project_item_$index"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(FrameScopeColors.ElevatedSurface),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (thumb != null) {
                                        val imgBmp = remember(thumb) { thumb.asImageBitmap() }
                                        Image(
                                            bitmap = imgBmp,
                                            contentDescription = project.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(
                                            imageVector = if (project.mediaType == CropMediaType.VIDEO) {
                                                Icons.Rounded.VideoLibrary
                                            } else {
                                                Icons.Rounded.Image
                                            },
                                            contentDescription = project.title,
                                            tint = FrameScopeColors.SelectionBlue,
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }
                                }

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = project.title,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = FrameScopeColors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )

                                    val storageSizeText = remember(project) {
                                        calculateProjectStorageSizeText(project)
                                    }
                                    Text(
                                        text = storageSizeText,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = FrameScopeColors.TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = FrameScopeColors.ElevatedSurface,
                                        border = BorderStroke(1.dp, FrameScopeColors.BorderSubtle),
                                        modifier = Modifier
                                            .size(40.dp)
                                            .minimumInteractiveComponentSize()
                                            .clip(CircleShape)
                                            .clickable { onOpenInfo(project) }
                                            .testTag("info_project_item_$index")
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Outlined.Info,
                                                contentDescription = "Info for ${project.title}",
                                                tint = FrameScopeColors.SelectionBlue,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }

                                    Surface(
                                        shape = CircleShape,
                                        color = FrameScopeColors.SelectionBlueTint,
                                        border = BorderStroke(1.25.dp, FrameScopeColors.SelectionBlue),
                                        modifier = Modifier
                                            .size(44.dp)
                                            .minimumInteractiveComponentSize()
                                            .clip(CircleShape)
                                            .clickable { onOpenInGallery(project) }
                                            .testTag("play_project_item_$index")
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Rounded.PlayArrow,
                                                contentDescription = "Play ${project.title}",
                                                tint = FrameScopeColors.SelectionBlue,
                                                modifier = Modifier.size(26.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            HorizontalDivider(
                                thickness = 1.dp,
                                color = FrameScopeColors.BorderSubtle.copy(alpha = 0.7f)
                            )

                            // Bottom Action Bar: Remove on the LEFT, Share on the RIGHT
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = FrameScopeColors.SpecRedContainer.copy(alpha = 0.65f),
                                    border = BorderStroke(1.dp, FrameScopeColors.SpecRedBorder),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onRequestDelete(project) }
                                        .testTag("remove_project_item_$index")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = "Remove ${project.title}",
                                            tint = FrameScopeColors.SpecRedText,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = "Remove",
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 11.5.sp
                                            ),
                                            color = FrameScopeColors.SpecRedText,
                                            maxLines = 1
                                        )
                                    }
                                }

                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = FrameScopeColors.ElevatedSurface,
                                    border = BorderStroke(1.dp, FrameScopeColors.BorderSubtle),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onShareProject(project) }
                                        .testTag("share_project_item_$index")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Share,
                                            contentDescription = "Share ${project.title}",
                                            tint = FrameScopeColors.SelectionBlue,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = "Share",
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 11.5.sp
                                            ),
                                            color = FrameScopeColors.TextPrimary,
                                            maxLines = 1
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

@Composable
internal fun ProjectSourceSettingsDialog(
    copyOriginalSourceEnabled: Boolean,
    onToggleCopyOriginalSource: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FrameScopeColors.BackgroundSecondary,
        title = {
            Text(
                text = "Recent Projects Settings",
                color = FrameScopeColors.TextPrimary,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = FrameScopeColors.InnerSurface,
                    border = BorderStroke(1.dp, FrameScopeColors.BorderSubtle)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "Copy Original Source",
                                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = FrameScopeColors.TextPrimary
                            )
                            Text(
                                text = if (copyOriginalSourceEnabled) {
                                    "Enabled: Imported photos and videos are copied inside app storage so projects remain even if deleted from Gallery."
                                } else {
                                    "Disabled (Default): Uses the original Gallery file directly without copying. If deleted from Gallery, the project is removed."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = FrameScopeColors.TextSecondary
                            )
                        }
                        Switch(
                            checked = copyOriginalSourceEnabled,
                            onCheckedChange = onToggleCopyOriginalSource,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = FrameScopeColors.SelectionBlue,
                                uncheckedThumbColor = FrameScopeColors.TextSecondary,
                                uncheckedTrackColor = FrameScopeColors.ElevatedSurface
                            ),
                            modifier = Modifier.testTag("copy_original_source_switch")
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("crop_recent_settings_close")
            ) {
                Text("Back", color = FrameScopeColors.SelectionBlue, fontWeight = FontWeight.SemiBold)
            }
        }
    )
}

internal enum class TrimTimeBound {
    START,
    END
}

@Composable
internal fun TrimTimeInputDialog(
    bound: TrimTimeBound,
    durationMs: Long,
    currentStartMs: Long,
    currentEndMs: Long,
    onDismiss: () -> Unit,
    onConfirmMs: (Long) -> Unit
) {
    val initialMs = if (bound == TrimTimeBound.START) currentStartMs else currentEndMs
    val initTotalSec = (initialMs.coerceAtLeast(0L) / 1_000L)
    var hoursText by remember(bound, initialMs) {
        mutableStateOf((initTotalSec / 3600L).toString())
    }
    var minutesText by remember(bound, initialMs) {
        mutableStateOf(((initTotalSec % 3600L) / 60L).toString().padStart(2, '0'))
    }
    var secondsText by remember(bound, initialMs) {
        mutableStateOf((initTotalSec % 60L).toString().padStart(2, '0'))
    }
    var errorText by remember { mutableStateOf<String?>(null) }

    val minSpan = minOf(500L, durationMs)
    val allowedMinMs = if (bound == TrimTimeBound.START) 0L else (currentStartMs + minSpan).coerceAtMost(durationMs)
    val allowedMaxMs = if (bound == TrimTimeBound.START) (currentEndMs - minSpan).coerceAtLeast(0L) else durationMs

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FrameScopeColors.BackgroundSecondary,
        title = {
            Text(
                text = if (bound == TrimTimeBound.START) "Set Start Time" else "Set End Time",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = FrameScopeColors.TextPrimary
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Valid range: ${formatTimelineMs(allowedMinMs)} – ${formatTimelineMs(allowedMaxMs)} (Total ${formatTimelineMs(durationMs)})",
                    style = MaterialTheme.typography.labelMedium,
                    color = FrameScopeColors.TextSecondary
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = hoursText,
                        onValueChange = { raw ->
                            hoursText = raw.filter { it.isDigit() }.take(3)
                            errorText = null
                        },
                        singleLine = true,
                        label = { Text("Hrs") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = FrameScopeColors.SelectionBlue,
                            unfocusedBorderColor = FrameScopeColors.BorderSubtle,
                            focusedTextColor = FrameScopeColors.TextPrimary,
                            unfocusedTextColor = FrameScopeColors.TextPrimary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("trim_input_hours")
                    )
                    Text(":", color = FrameScopeColors.TextSecondary, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = minutesText,
                        onValueChange = { raw ->
                            minutesText = raw.filter { it.isDigit() }.take(2)
                            errorText = null
                        },
                        singleLine = true,
                        label = { Text("Min") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = FrameScopeColors.SelectionBlue,
                            unfocusedBorderColor = FrameScopeColors.BorderSubtle,
                            focusedTextColor = FrameScopeColors.TextPrimary,
                            unfocusedTextColor = FrameScopeColors.TextPrimary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("trim_input_minutes")
                    )
                    Text(":", color = FrameScopeColors.TextSecondary, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = secondsText,
                        onValueChange = { raw ->
                            secondsText = raw.filter { it.isDigit() }.take(2)
                            errorText = null
                        },
                        singleLine = true,
                        label = { Text("Sec") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = FrameScopeColors.SelectionBlue,
                            unfocusedBorderColor = FrameScopeColors.BorderSubtle,
                            focusedTextColor = FrameScopeColors.TextPrimary,
                            unfocusedTextColor = FrameScopeColors.TextPrimary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("trim_input_seconds")
                    )
                }

                if (errorText != null) {
                    Text(
                        text = errorText!!,
                        style = MaterialTheme.typography.labelMedium,
                        color = FrameScopeColors.SpecRedText
                    )
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("trim_time_dialog_cancel")
            ) {
                Text("Cancel", color = FrameScopeColors.TextSecondary)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val h = hoursText.ifBlank { "0" }.toLongOrNull()
                    val m = minutesText.ifBlank { "0" }.toLongOrNull()
                    val s = secondsText.ifBlank { "0" }.toLongOrNull()
                    if (h == null || m == null || s == null) {
                        errorText = "Enter valid numeric values."
                        return@TextButton
                    }
                    if (m >= 60L || s >= 60L) {
                        errorText = "Minutes and seconds must be 00–59."
                        return@TextButton
                    }
                    val targetMs = ((h * 3600L) + (m * 60L) + s) * 1_000L
                    onConfirmMs(targetMs.coerceIn(allowedMinMs, allowedMaxMs))
                },
                modifier = Modifier.testTag("trim_time_dialog_apply")
            ) {
                Text("Apply", color = FrameScopeColors.SelectionBlue, fontWeight = FontWeight.Bold)
            }
        }
    )
}

internal fun formatTimelineMs(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1_000L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    val hrs = mins / 60L
    val locale = Locale.getDefault()
    return if (hrs > 0L) {
        String.format(locale, "%d:%02d:%02d", hrs, mins % 60L, secs)
    } else {
        String.format(locale, "%02d:%02d", mins, secs)
    }
}

private fun calculateProjectStorageSizeText(project: com.example.framescope.crop.CropProjectRecord): String {
    var totalBytes = 0L
    project.exportedFilePath?.let { path ->
        val f = java.io.File(path)
        if (f.exists()) totalBytes += f.length()
    }
    project.exportHistory.forEach { item ->
        item.outputPath?.let { p ->
            val f = java.io.File(p)
            if (f.exists()) totalBytes += f.length()
        }
    }
    project.localCopyPath?.let { path ->
        val f = java.io.File(path)
        if (f.exists()) totalBytes += f.length()
    }

    val sizeStr = if (totalBytes > 0L) {
        val mb = totalBytes / (1024.0 * 1024.0)
        if (mb >= 1000.0) {
            String.format(Locale.getDefault(), "%.2f GB", mb / 1024.0)
        } else {
            String.format(Locale.getDefault(), "%.1f MB", mb)
        }
    } else {
        "Draft"
    }

    val durStr = if (project.durationMs > 0L) {
        val sec = (project.durationMs / 1000L).coerceAtLeast(0L)
        String.format(Locale.getDefault(), "%02d:%02d • ", sec / 60, sec % 60)
    } else ""

    return "$durStr$sizeStr"
}


