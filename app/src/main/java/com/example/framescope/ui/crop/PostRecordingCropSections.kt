package com.example.framescope.ui.crop

import android.os.SystemClock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.framescope.crop.CropAspectRatio
import com.example.framescope.ui.components.NeumorphicGlassCard
import com.example.framescope.ui.theme.FrameScopeColors
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

private enum class PostCropTimelineDragTarget {
    NONE,
    START_HANDLE,
    END_HANDLE,
    PLAYHEAD,
    TRACK_SCRUB
}

internal enum class TrimTimeBound {
    START,
    END
}

@Composable
internal fun PostCropVideoTimelineSection(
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
        PostCropTrimTimeInputDialog(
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
                        .minimumInteractiveComponentSize()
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
                            text = "Start ${formatPostCropTimelineMs(displayStart)}",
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
                    text = formatPostCropTimelineMs(displayPos),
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
                        .minimumInteractiveComponentSize()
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
                            text = "End ${formatPostCropTimelineMs(displayEnd)}",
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
                                dPlay <= handleHitPx && dPlay < dStart && dPlay < dEnd -> PostCropTimelineDragTarget.PLAYHEAD
                                dStart <= handleHitPx && dStart <= dEnd -> PostCropTimelineDragTarget.START_HANDLE
                                dEnd <= handleHitPx -> PostCropTimelineDragTarget.END_HANDLE
                                dPlay <= handleHitPx -> PostCropTimelineDragTarget.PLAYHEAD
                                else -> PostCropTimelineDragTarget.TRACK_SCRUB
                            }

                            isDraggingState.value = true
                            localStartMsState.longValue = initStart
                            localEndMsState.longValue = initEnd
                            localPosMsState.longValue = initPos

                            var totalMoved = 0f
                            var scrubStarted = false
                            var lastVmEmitUptime = 0L

                            if (target == PostCropTimelineDragTarget.PLAYHEAD ||
                                target == PostCropTimelineDragTarget.START_HANDLE ||
                                target == PostCropTimelineDragTarget.END_HANDLE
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
                                        if (target == PostCropTimelineDragTarget.TRACK_SCRUB && totalMoved <= tapSlopPx) {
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
                                            PostCropTimelineDragTarget.START_HANDLE -> {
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
                                            PostCropTimelineDragTarget.END_HANDLE -> {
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
                                            PostCropTimelineDragTarget.PLAYHEAD,
                                            PostCropTimelineDragTarget.TRACK_SCRUB -> {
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
                                            PostCropTimelineDragTarget.NONE -> Unit
                                        }
                                    }
                                }
                            } finally {
                                when (target) {
                                    PostCropTimelineDragTarget.START_HANDLE -> {
                                        val finalStart = localStartMsState.longValue
                                        onTrimRangeChanged(finalStart, initEnd)
                                        onScrubTo(finalStart)
                                        onScrubEnd()
                                    }
                                    PostCropTimelineDragTarget.END_HANDLE -> {
                                        val finalEnd = localEndMsState.longValue
                                        onTrimRangeChanged(initStart, finalEnd)
                                        onScrubTo(finalEnd)
                                        onScrubEnd()
                                    }
                                    PostCropTimelineDragTarget.PLAYHEAD,
                                    PostCropTimelineDragTarget.TRACK_SCRUB -> {
                                        if (scrubStarted) {
                                            onScrubTo(localPosMsState.longValue)
                                            onScrubEnd()
                                        }
                                    }
                                    PostCropTimelineDragTarget.NONE -> Unit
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

                drawRoundRect(
                    color = innerSurfaceColor,
                    topLeft = Offset(trackLeft, trackTop),
                    size = Size(trackWidth, trackHeight),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                )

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
internal fun PostCropAspectRatioSection(
    selected: CropAspectRatio,
    customWidth: String,
    customHeight: String,
    customError: String?,
    enabled: Boolean = true,
    onSelectRatio: (CropAspectRatio) -> Unit,
    onCustomChanged: (String, String) -> Unit
) {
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
                        val tileModifier = if (useEvenRow) {
                            Modifier.weight(1f)
                        } else {
                            Modifier.widthIn(min = 50.dp)
                        }
                        PostCropAspectRatioTile(
                            ratio = ratio,
                            selected = isSelected,
                            enabled = enabled,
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
        }
    }
}

@Composable
private fun PostCropAspectRatioTile(
    ratio: CropAspectRatio,
    selected: Boolean,
    enabled: Boolean,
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
                .padding(horizontal = 2.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            PostCropAspectRatioGlyph(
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
        }
    }
}

@Composable
private fun PostCropAspectRatioGlyph(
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
                drawLine(tint, Offset(l, t + seg), Offset(l, t), strokePx, StrokeCap.Round)
                drawLine(tint, Offset(l, t), Offset(l + seg, t), strokePx, StrokeCap.Round)
                drawLine(tint, Offset(r - seg, t), Offset(r, t), strokePx, StrokeCap.Round)
                drawLine(tint, Offset(r, t), Offset(r, t + seg), strokePx, StrokeCap.Round)
                drawLine(tint, Offset(l, b - seg), Offset(l, b), strokePx, StrokeCap.Round)
                drawLine(tint, Offset(l, b), Offset(l + seg, b), strokePx, StrokeCap.Round)
                drawLine(tint, Offset(r - seg, b), Offset(r, b), strokePx, StrokeCap.Round)
                drawLine(tint, Offset(r, b), Offset(r, b - seg), strokePx, StrokeCap.Round)
            }

            CropAspectRatio.CUSTOM -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(pad, pad),
                    size = Size(availW, availH),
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
private fun PostCropTrimTimeInputDialog(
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
                    text = "Valid range: ${formatPostCropTimelineMs(allowedMinMs)} – ${formatPostCropTimelineMs(allowedMaxMs)} (Total ${formatPostCropTimelineMs(durationMs)})",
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

internal fun formatPostCropTimelineMs(ms: Long): String {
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
