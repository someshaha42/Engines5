package com.example.framescope.ui.crop

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.framescope.crop.TimelineSegment
import com.example.framescope.ui.components.NeumorphicGlassCard
import com.example.framescope.ui.theme.FrameScopeColors
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private enum class TimelineTouchMode {
    SCRUB_OR_TAP,
    TRIM_LEFT_HANDLE,
    TRIM_RIGHT_HANDLE,
    PINCH_ZOOM
}

private data class SplitGapSelection(
    val leftSegId: String,
    val rightSegId: String,
    val anchorX: Float
)

@Composable
internal fun CropTimelineBar(
    sourceDurationMs: Long,
    totalTimelineDurationMs: Long,
    trimStartMs: Long,
    trimEndMs: Long,
    currentPositionMs: Long,
    mainSegments: List<TimelineSegment>,
    mainThumbnails: List<Bitmap>,
    selectedSegmentId: String?,
    timelineZoomDpPerSec: Float,
    onScrubStart: () -> Unit,
    onScrubTo: (Long) -> Unit,
    onScrubEnd: () -> Unit,
    onSeek: (Long, Boolean) -> Unit,
    onTrimRangeChanged: (Long, Long) -> Unit,
    onUpdateSegmentBounds: (String, Long, Long, Long) -> Unit,
    onEndSegmentTrim: () -> Unit,
    onTimelineZoomChanged: (Float) -> Unit,
    onSelectSegment: (String) -> Unit,
    onSplitAtPlayhead: () -> Unit,
    onDeleteSegment: (String) -> Unit,
    onDeleteSelected: () -> Unit,
    onMergeSegments: (String, String) -> Unit
) {
    val safeSourceDur = sourceDurationMs.coerceAtLeast(1L)
    val safeTotalDur = totalTimelineDurationMs.coerceAtLeast(1L)
    val safeStart = trimStartMs.coerceIn(0L, safeSourceDur)
    val safeEnd = trimEndMs.coerceIn(safeStart, safeSourceDur).let {
        if (it <= safeStart && safeSourceDur > 0L) safeSourceDur else it
    }
    val safePos = currentPositionMs.coerceIn(0L, safeTotalDur)

    var editingBound by remember { mutableStateOf<TrimTimeBound?>(null) }
    var openGapMenu by remember { mutableStateOf<SplitGapSelection?>(null) }

    editingBound?.let { bound ->
        TrimTimeInputDialog(
            bound = bound,
            durationMs = safeSourceDur,
            currentStartMs = safeStart,
            currentEndMs = safeEnd,
            onDismiss = { editingBound = null },
            onConfirmMs = { enteredMs ->
                val minSpan = minOf(100L, safeSourceDur)
                if (bound == TrimTimeBound.START) {
                    val nextStart = enteredMs.coerceIn(0L, (safeEnd - minSpan).coerceAtLeast(0L))
                    onTrimRangeChanged(nextStart, safeEnd)
                    onSeek(0L, false)
                } else {
                    val nextEnd = enteredMs.coerceIn((safeStart + minSpan).coerceAtMost(safeSourceDur), safeSourceDur)
                    onTrimRangeChanged(safeStart, nextEnd)
                    onSeek(safeTotalDur, false)
                }
                editingBound = null
            }
        )
    }

    val thumbImages: List<ImageBitmap> = remember(mainThumbnails) {
        mainThumbnails.mapNotNull { bmp ->
            if (!bmp.isRecycled) runCatching { bmp.asImageBitmap() }.getOrNull() else null
        }
    }

    val density = LocalDensity.current
    val minZoomDpPerSec = remember(safeSourceDur) {
        val durSec = (safeSourceDur / 1_000f).coerceAtLeast(1f)
        (240f / durSec).coerceIn(0.25f, 14f)
    }
    val maxZoomDpPerSec = 240f
    val clampedZoomDp = timelineZoomDpPerSec.coerceIn(minZoomDpPerSec, maxZoomDpPerSec)

    // Local gesture-phase states: updated at full touch rate so Canvas & timestamps move with zero lag
    val isGestureActiveState = remember { mutableStateOf(false) }
    val localPosMsState = remember { mutableLongStateOf(safePos) }
    val localZoomDpState = remember { mutableFloatStateOf(clampedZoomDp) }
    val localTrimSegIdState = remember { mutableStateOf<String?>(null) }
    val localTrimStartMsState = remember { mutableLongStateOf(0L) }
    val localTrimEndMsState = remember { mutableLongStateOf(0L) }

    LaunchedEffect(safePos) {
        if (!isGestureActiveState.value) {
            localPosMsState.longValue = safePos
        }
    }
    LaunchedEffect(clampedZoomDp) {
        if (!isGestureActiveState.value) {
            localZoomDpState.floatValue = clampedZoomDp
        }
    }

    val activeTrimId = localTrimSegIdState.value
    val displaySegments = if (activeTrimId != null) {
        mainSegments.map { seg ->
            if (seg.id == activeTrimId) {
                seg.copy(
                    sourceStartMs = localTrimStartMsState.longValue,
                    sourceEndMs = localTrimEndMsState.longValue
                )
            } else {
                seg
            }
        }
    } else {
        mainSegments
    }
    val displayTotalDur = if (displaySegments.isNotEmpty()) {
        displaySegments.sumOf { it.durationMs }.coerceAtLeast(1L)
    } else {
        safeTotalDur
    }
    val displayStart = displaySegments.firstOrNull()?.sourceStartMs ?: safeStart
    val displayEnd = displaySegments.lastOrNull()?.sourceEndMs ?: safeEnd
    val displayPos = if (isGestureActiveState.value) {
        localPosMsState.longValue.coerceIn(0L, displayTotalDur)
    } else {
        safePos
    }

    val handleHitPx = with(density) { 26.dp.toPx() }
    val seamHitPx = with(density) { 16.dp.toPx() }
    val tapSlopPx = with(density) { 8.dp.toPx() }

    val latestPos by rememberUpdatedState(safePos)
    val latestTotalDur by rememberUpdatedState(safeTotalDur)
    val latestSourceDur by rememberUpdatedState(safeSourceDur)
    val latestMinZoomDp by rememberUpdatedState(minZoomDpPerSec)
    val latestSegments by rememberUpdatedState(mainSegments)
    val latestSelectedSegId by rememberUpdatedState(selectedSegmentId)

    NeumorphicGlassCard(
        modifier = Modifier.testTag("crop_video_timeline_card"),
        cornerRadius = 18.dp,
        elevation = 5.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Top Row: Start pill | Normal Duration Display | End pill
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
                                fontSize = 11.sp,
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
                    text = "${formatTimelineMs(displayPos)} / ${formatTimelineMs(displayTotalDur)}",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = FontFamily.Default,
                        fontFeatureSettings = "tnum",
                        fontSize = 12.sp,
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
                                fontSize = 11.sp,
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

            // Clean Transparent Filmstrip Timeline (fixed height, no black background box, no ruler/graph):
            // 2-Finger Horizontal Width Pinch-Zoom + Draggable Left/Right Trim Handles + Live Scrubbing
            val selectionBlue = FrameScopeColors.SelectionBlue
            val placeholderTrackColor = FrameScopeColors.InsetTrack.copy(alpha = 0.45f)
            val gapWidthPx = with(density) { 8.dp.toPx() }
            val handleWidthPx = with(density) { 11.dp.toPx() }

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clipToBounds()
                    .testTag("crop_video_timeline")
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()

                            val viewportW = size.width.toFloat().coerceAtLeast(1f)
                            val centerX = viewportW * 0.5f
                            val startZoomDp = localZoomDpState.floatValue
                                .coerceIn(latestMinZoomDp, maxZoomDpPerSec)
                            val startPxPerSec = with(density) { startZoomDp.dp.toPx() }.coerceAtLeast(1f)
                            val startPxPerMs = (startPxPerSec / 1_000f).coerceAtLeast(0.0005f)
                            val initialPos = latestPos
                            val initialTotalDur = latestTotalDur
                            val playheadOffsetPx = centerX - initialPos * startPxPerMs
                            val segs = latestSegments
                            val selSegId = latestSelectedSegId ?: segs.firstOrNull()?.id

                            data class SegLayout(
                                val index: Int,
                                val seg: TimelineSegment,
                                val timelineStartMs: Long,
                                val leftPx: Float,
                                val rightPx: Float
                            )

                            val layouts = buildList {
                                var accMs = 0L
                                segs.forEachIndexed { idx, s ->
                                    val lPx = playheadOffsetPx + accMs * startPxPerMs +
                                        (if (idx > 0) gapWidthPx * 0.5f else 0f)
                                    val rPx = playheadOffsetPx + (accMs + s.durationMs) * startPxPerMs -
                                        (if (idx < segs.lastIndex) gapWidthPx * 0.5f else 0f)
                                    add(SegLayout(idx, s, accMs, lPx, maxOf(rPx, lPx + 6f)))
                                    accMs += s.durationMs
                                }
                            }

                            val selLayout = layouts.firstOrNull { it.seg.id == selSegId } ?: layouts.firstOrNull()
                            var touchMode = TimelineTouchMode.SCRUB_OR_TAP
                            if (selLayout != null) {
                                val distLeft = abs(down.position.x - selLayout.leftPx)
                                val distRight = abs(down.position.x - selLayout.rightPx)
                                when {
                                    distLeft <= handleHitPx && distLeft <= distRight -> {
                                        touchMode = TimelineTouchMode.TRIM_LEFT_HANDLE
                                    }
                                    distRight <= handleHitPx -> {
                                        touchMode = TimelineTouchMode.TRIM_RIGHT_HANDLE
                                    }
                                }
                            }

                            val trimIdx = selLayout?.index ?: -1
                            val trimTargetSeg = selLayout?.seg
                            val trimSegTimelineStart = selLayout?.timelineStartMs ?: 0L
                            val trimInitialStart = trimTargetSeg?.sourceStartMs ?: 0L
                            val trimInitialEnd = trimTargetSeg?.sourceEndMs ?: latestSourceDur
                            val trimMinAllowedStart = if (trimIdx > 0) segs[trimIdx - 1].sourceEndMs else 0L
                            val trimMaxAllowedEnd = if (trimIdx in 0 until segs.lastIndex) {
                                segs[trimIdx + 1].sourceStartMs
                            } else {
                                latestSourceDur
                            }
                            var trimAccDx = 0f

                            isGestureActiveState.value = true
                            localPosMsState.longValue = initialPos
                            localZoomDpState.floatValue = startZoomDp

                            var totalMove = 0f
                            var dragPosMs = initialPos.toDouble()
                            var scrubbingStarted = false
                            var lastVmEmitUptime = 0L
                            var lastScrubEmitPos = initialPos

                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.isEmpty()) break

                                    if (pressed.size >= 2) {
                                        if ((touchMode == TimelineTouchMode.TRIM_LEFT_HANDLE ||
                                                touchMode == TimelineTouchMode.TRIM_RIGHT_HANDLE) &&
                                            localTrimSegIdState.value != null
                                        ) {
                                            trimTargetSeg?.let { seg ->
                                                val pSrc = if (touchMode == TimelineTouchMode.TRIM_LEFT_HANDLE) {
                                                    localTrimStartMsState.longValue
                                                } else {
                                                    localTrimEndMsState.longValue
                                                }
                                                onUpdateSegmentBounds(
                                                    seg.id,
                                                    localTrimStartMsState.longValue,
                                                    localTrimEndMsState.longValue,
                                                    pSrc
                                                )
                                            }
                                            onEndSegmentTrim()
                                            localTrimSegIdState.value = null
                                        } else if (scrubbingStarted) {
                                            scrubbingStarted = false
                                            onScrubTo(localPosMsState.longValue)
                                            onScrubEnd()
                                        }
                                        touchMode = TimelineTouchMode.PINCH_ZOOM

                                        val zoomDelta = event.calculateZoom()
                                        if (zoomDelta.isFinite() && zoomDelta > 0.2f && zoomDelta < 5f && zoomDelta != 1f) {
                                            val nextDp = (localZoomDpState.floatValue * zoomDelta)
                                                .coerceIn(latestMinZoomDp, maxZoomDpPerSec)
                                            localZoomDpState.floatValue = nextDp
                                            val now = SystemClock.uptimeMillis()
                                            if (now - lastVmEmitUptime >= 32L) {
                                                lastVmEmitUptime = now
                                                onTimelineZoomChanged(nextDp)
                                            }
                                        }
                                        pressed.forEach { it.consume() }
                                        continue
                                    }

                                    if (touchMode == TimelineTouchMode.PINCH_ZOOM) {
                                        pressed.forEach { it.consume() }
                                        continue
                                    }

                                    val primary = pressed.first()
                                    val delta = primary.positionChange()
                                    totalMove += abs(delta.x) + abs(delta.y)

                                    val activePxPerSec = with(density) {
                                        localZoomDpState.floatValue.dp.toPx()
                                    }.coerceAtLeast(1f)
                                    val activePxPerMs = (activePxPerSec / 1_000f).coerceAtLeast(0.0005f)
                                    val now = SystemClock.uptimeMillis()

                                    when (touchMode) {
                                        TimelineTouchMode.TRIM_LEFT_HANDLE -> {
                                            if (abs(delta.x) > 0.05f && trimTargetSeg != null) {
                                                primary.consume()
                                                trimAccDx += delta.x
                                                val deltaMs = (trimAccDx / activePxPerMs).roundToLong()
                                                val minSpan = minOf(100L, (trimMaxAllowedEnd - trimMinAllowedStart).coerceAtLeast(1L))
                                                val nextStart = (trimInitialStart + deltaMs).coerceIn(
                                                    trimMinAllowedStart,
                                                    (trimInitialEnd - minSpan).coerceAtLeast(trimMinAllowedStart)
                                                )
                                                val startDelta = nextStart - trimInitialStart
                                                val newTotal = (initialTotalDur - startDelta).coerceAtLeast(1L)
                                                val nextPlayhead = if (startDelta != 0L && initialPos >= trimSegTimelineStart) {
                                                    (initialPos - startDelta).coerceIn(trimSegTimelineStart, newTotal)
                                                } else {
                                                    initialPos.coerceIn(0L, newTotal)
                                                }

                                                localTrimSegIdState.value = trimTargetSeg.id
                                                localTrimStartMsState.longValue = nextStart
                                                localTrimEndMsState.longValue = trimInitialEnd
                                                localPosMsState.longValue = nextPlayhead

                                                if (now - lastVmEmitUptime >= 24L) {
                                                    lastVmEmitUptime = now
                                                    onUpdateSegmentBounds(
                                                        trimTargetSeg.id,
                                                        nextStart,
                                                        trimInitialEnd,
                                                        nextStart
                                                    )
                                                }
                                            }
                                        }

                                        TimelineTouchMode.TRIM_RIGHT_HANDLE -> {
                                            if (abs(delta.x) > 0.05f && trimTargetSeg != null) {
                                                primary.consume()
                                                trimAccDx += delta.x
                                                val deltaMs = (trimAccDx / activePxPerMs).roundToLong()
                                                val minSpan = minOf(100L, (trimMaxAllowedEnd - trimMinAllowedStart).coerceAtLeast(1L))
                                                val nextEnd = (trimInitialEnd + deltaMs).coerceIn(
                                                    (trimInitialStart + minSpan).coerceAtMost(trimMaxAllowedEnd),
                                                    trimMaxAllowedEnd
                                                )
                                                val newTotal = (initialTotalDur + (nextEnd - trimInitialEnd)).coerceAtLeast(1L)

                                                localTrimSegIdState.value = trimTargetSeg.id
                                                localTrimStartMsState.longValue = trimInitialStart
                                                localTrimEndMsState.longValue = nextEnd
                                                localPosMsState.longValue = initialPos.coerceIn(0L, newTotal)

                                                if (now - lastVmEmitUptime >= 24L) {
                                                    lastVmEmitUptime = now
                                                    onUpdateSegmentBounds(
                                                        trimTargetSeg.id,
                                                        trimInitialStart,
                                                        nextEnd,
                                                        nextEnd
                                                    )
                                                }
                                            }
                                        }

                                        TimelineTouchMode.SCRUB_OR_TAP -> {
                                            if (abs(delta.x) > 0.1f) {
                                                if (!scrubbingStarted && totalMove > tapSlopPx * 0.45f) {
                                                    scrubbingStarted = true
                                                    onScrubStart()
                                                }
                                                if (scrubbingStarted) {
                                                    primary.consume()
                                                    val deltaMs = -(delta.x / activePxPerMs)
                                                    dragPosMs = (dragPosMs + deltaMs)
                                                        .coerceIn(0.0, initialTotalDur.toDouble())
                                                    val nextPos = dragPosMs.roundToLong()
                                                    localPosMsState.longValue = nextPos
                                                    if (now - lastVmEmitUptime >= 24L && nextPos != lastScrubEmitPos) {
                                                        lastVmEmitUptime = now
                                                        lastScrubEmitPos = nextPos
                                                        onScrubTo(nextPos)
                                                    }
                                                }
                                            }
                                        }

                                        TimelineTouchMode.PINCH_ZOOM -> Unit
                                    }
                                }

                                // Clean tap: select segment or open split seam action menu
                                if (touchMode == TimelineTouchMode.SCRUB_OR_TAP &&
                                    !scrubbingStarted &&
                                    totalMove <= tapSlopPx
                                ) {
                                    val tapX = down.position.x
                                    var tappedGap: SplitGapSelection? = null
                                    for (i in 0 until layouts.lastIndex) {
                                        val seamCenter = (layouts[i].rightPx + layouts[i + 1].leftPx) * 0.5f
                                        if (abs(tapX - seamCenter) <= seamHitPx) {
                                            tappedGap = SplitGapSelection(
                                                leftSegId = layouts[i].seg.id,
                                                rightSegId = layouts[i + 1].seg.id,
                                                anchorX = seamCenter
                                            )
                                            break
                                        }
                                    }
                                    if (tappedGap != null) {
                                        openGapMenu = tappedGap
                                    } else {
                                        val hitSeg = layouts.firstOrNull { tapX in it.leftPx..it.rightPx }
                                        if (hitSeg != null) {
                                            onSelectSegment(hitSeg.seg.id)
                                        }
                                    }
                                }
                            } finally {
                                when (touchMode) {
                                    TimelineTouchMode.TRIM_LEFT_HANDLE -> {
                                        if (trimTargetSeg != null && localTrimSegIdState.value != null) {
                                            onUpdateSegmentBounds(
                                                trimTargetSeg.id,
                                                localTrimStartMsState.longValue,
                                                localTrimEndMsState.longValue,
                                                localTrimStartMsState.longValue
                                            )
                                        }
                                        localTrimSegIdState.value = null
                                        onEndSegmentTrim()
                                    }
                                    TimelineTouchMode.TRIM_RIGHT_HANDLE -> {
                                        if (trimTargetSeg != null && localTrimSegIdState.value != null) {
                                            onUpdateSegmentBounds(
                                                trimTargetSeg.id,
                                                localTrimStartMsState.longValue,
                                                localTrimEndMsState.longValue,
                                                localTrimEndMsState.longValue
                                            )
                                        }
                                        localTrimSegIdState.value = null
                                        onEndSegmentTrim()
                                    }
                                    TimelineTouchMode.PINCH_ZOOM -> {
                                        onTimelineZoomChanged(localZoomDpState.floatValue)
                                    }
                                    TimelineTouchMode.SCRUB_OR_TAP -> {
                                        if (scrubbingStarted) {
                                            onScrubTo(localPosMsState.longValue)
                                            onScrubEnd()
                                        }
                                    }
                                }
                                isGestureActiveState.value = false
                            }
                        }
                    }
            ) {
                val viewportWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)

                Canvas(modifier = Modifier.fillMaxSize()) {
                    // Reading local states directly inside Canvas draw lambda avoids recomposing parent screens during drag/zoom
                    val activeZoomDp = localZoomDpState.floatValue.coerceIn(minZoomDpPerSec, maxZoomDpPerSec)
                    val activePxPerSec = activeZoomDp.dp.toPx().coerceAtLeast(1f)
                    val activePxPerMs = (activePxPerSec / 1_000f).coerceAtLeast(0.0005f)
                    val activePos = if (isGestureActiveState.value) {
                        localPosMsState.longValue.coerceIn(0L, displayTotalDur)
                    } else {
                        safePos
                    }

                    val centerX = size.width * 0.5f
                    val playheadOffsetPx = centerX - (activePos * activePxPerMs)
                    val trackTop = 4.dp.toPx()
                    val trackBottom = size.height - 4.dp.toPx()
                    val trackH = (trackBottom - trackTop).coerceAtLeast(12f)

                    val selId = selectedSegmentId ?: displaySegments.firstOrNull()?.id
                    val tileWidthPx = (trackH * 1.15f).coerceAtLeast(26f)
                    var accMs = 0L

                    displaySegments.forEachIndexed { idx, seg ->
                        val segDurMs = seg.durationMs
                        val rawLeft = playheadOffsetPx + accMs * activePxPerMs +
                            (if (idx > 0) gapWidthPx * 0.5f else 0f)
                        val rawRight = playheadOffsetPx + (accMs + segDurMs) * activePxPerMs -
                            (if (idx < displaySegments.lastIndex) gapWidthPx * 0.5f else 0f)
                        val segVisualRight = maxOf(rawRight, rawLeft + 6f)
                        accMs += segDurMs

                        if (segVisualRight < -24f || rawLeft > size.width + 24f) {
                            return@forEachIndexed
                        }

                        val visLeft = rawLeft.coerceIn(0f, size.width)
                        val visRight = segVisualRight.coerceIn(visLeft, size.width)
                        val visWidth = visRight - visLeft
                        val isSegSelected = seg.id == selId

                        if (visWidth > 0.5f) {
                            if (thumbImages.isEmpty()) {
                                drawRoundRect(
                                    color = placeholderTrackColor,
                                    topLeft = Offset(visLeft, trackTop),
                                    size = Size(visWidth, trackH),
                                    cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx())
                                )
                            } else {
                                clipRect(visLeft, trackTop, visRight, trackBottom) {
                                    val fullSegW = (segVisualRight - rawLeft).coerceAtLeast(1f)
                                    val firstTile = floor(((visLeft - rawLeft) / tileWidthPx).toDouble())
                                        .toInt().coerceAtLeast(0)
                                    val lastTile = ceil(((visRight - rawLeft) / tileWidthPx).toDouble())
                                        .toInt().coerceAtLeast(firstTile)
                                    for (tileIdx in firstTile..lastTile) {
                                        val tileLeft = rawLeft + tileIdx * tileWidthPx
                                        val tileRight = minOf(tileLeft + tileWidthPx, segVisualRight)
                                        val tileW = (tileRight - tileLeft).coerceAtLeast(1f)
                                        val midFrac = ((tileLeft + tileW * 0.5f - rawLeft) / fullSegW).coerceIn(0f, 1f)
                                        val srcMs = seg.sourceStartMs + segDurMs * midFrac
                                        val bmpIdx = ((srcMs / safeSourceDur.toFloat()).coerceIn(0f, 1f) * (thumbImages.size - 1))
                                            .roundToInt()
                                            .coerceIn(0, thumbImages.lastIndex)
                                        val img = thumbImages[bmpIdx]
                                        drawImage(
                                            image = img,
                                            srcOffset = IntOffset.Zero,
                                            srcSize = IntSize(img.width, img.height),
                                            dstOffset = IntOffset(tileLeft.roundToInt(), trackTop.roundToInt()),
                                            dstSize = IntSize(
                                                ceil(tileW).toInt().coerceAtLeast(1),
                                                trackH.roundToInt().coerceAtLeast(1)
                                            )
                                        )
                                    }
                                }
                            }

                            drawRoundRect(
                                color = if (isSegSelected) Color.White else Color.White.copy(alpha = 0.42f),
                                topLeft = Offset(visLeft, trackTop),
                                size = Size(visWidth, trackH),
                                cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                                style = Stroke(width = if (isSegSelected) 2.2.dp.toPx() else 1.dp.toPx())
                            )
                        }

                        // Draggable Left & Right Trim Handles on selected segment
                        if (isSegSelected) {
                            if (rawLeft in -handleWidthPx..(size.width + handleWidthPx)) {
                                val hl = rawLeft - handleWidthPx * 0.35f
                                drawRoundRect(
                                    color = Color.White,
                                    topLeft = Offset(hl, trackTop - 1.dp.toPx()),
                                    size = Size(handleWidthPx, trackH + 2.dp.toPx()),
                                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                                )
                                drawLine(
                                    color = selectionBlue,
                                    start = Offset(hl + handleWidthPx * 0.5f, trackTop + trackH * 0.25f),
                                    end = Offset(hl + handleWidthPx * 0.5f, trackBottom - trackH * 0.25f),
                                    strokeWidth = 2.dp.toPx()
                                )
                            }
                            if (segVisualRight in -handleWidthPx..(size.width + handleWidthPx)) {
                                val hr = segVisualRight - handleWidthPx * 0.65f
                                drawRoundRect(
                                    color = Color.White,
                                    topLeft = Offset(hr, trackTop - 1.dp.toPx()),
                                    size = Size(handleWidthPx, trackH + 2.dp.toPx()),
                                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                                )
                                drawLine(
                                    color = selectionBlue,
                                    start = Offset(hr + handleWidthPx * 0.5f, trackTop + trackH * 0.25f),
                                    end = Offset(hr + handleWidthPx * 0.5f, trackBottom - trackH * 0.25f),
                                    strokeWidth = 2.dp.toPx()
                                )
                            }
                        }

                        // Split Seam Marker between adjacent segments
                        if (idx < displaySegments.lastIndex) {
                            val seamX = segVisualRight + gapWidthPx * 0.5f
                            if (seamX in -12f..(size.width + 12f)) {
                                drawRoundRect(
                                    color = selectionBlue,
                                    topLeft = Offset(seamX - 3.dp.toPx(), trackTop + trackH * 0.2f),
                                    size = Size(6.dp.toPx(), trackH * 0.6f),
                                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                                )
                                drawRoundRect(
                                    color = Color.White,
                                    topLeft = Offset(seamX - 1.5.dp.toPx(), trackTop + trackH * 0.3f),
                                    size = Size(3.dp.toPx(), trackH * 0.4f),
                                    cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx())
                                )
                            }
                        }
                    }

                    // Fixed Center Playhead Needle
                    drawLine(
                        color = selectionBlue,
                        start = Offset(centerX, 0f),
                        end = Offset(centerX, size.height),
                        strokeWidth = 2.5.dp.toPx()
                    )
                    drawLine(
                        color = Color.White,
                        start = Offset(centerX, 2.dp.toPx()),
                        end = Offset(centerX, size.height - 2.dp.toPx()),
                        strokeWidth = 1.2.dp.toPx()
                    )
                }

                // Anchored DropdownMenu when a split seam gap is tapped
                openGapMenu?.let { gap ->
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(gap.anchorX.coerceIn(0f, viewportWidthPx).roundToInt(), 14) }
                            .size(1.dp)
                    ) {
                        DropdownMenu(
                            expanded = true,
                            onDismissRequest = { openGapMenu = null },
                            containerColor = FrameScopeColors.CardSurface
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        "Delete Left Part",
                                        color = FrameScopeColors.SpecRedText,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                },
                                onClick = {
                                    openGapMenu = null
                                    onDeleteSegment(gap.leftSegId)
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        "Delete Right Part",
                                        color = FrameScopeColors.SpecRedText,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                },
                                onClick = {
                                    openGapMenu = null
                                    onDeleteSegment(gap.rightSegId)
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        "Merge Split",
                                        color = FrameScopeColors.SelectionBlue,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                },
                                onClick = {
                                    openGapMenu = null
                                    onMergeSegments(gap.leftSegId, gap.rightSegId)
                                }
                            )
                        }
                    }
                }
            }

            // Bottom Timeline Action Bar: ONLY Split and Delete
            val canSplit = displaySegments.isNotEmpty()
            val canDelete = displaySegments.size > 1

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TimelineBarActionButton(
                    icon = Icons.Rounded.ContentCut,
                    label = "Split",
                    enabled = canSplit,
                    testTag = "timeline_split_button",
                    onClick = onSplitAtPlayhead,
                    modifier = Modifier.weight(1f)
                )
                TimelineBarActionButton(
                    icon = Icons.Rounded.DeleteOutline,
                    label = "Delete",
                    enabled = canDelete,
                    tintOverride = if (canDelete) FrameScopeColors.SpecRedText else null,
                    testTag = "timeline_delete_button",
                    onClick = onDeleteSelected,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun TimelineBarActionButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tintOverride: Color? = null
) {
    val contentTint = when {
        !enabled -> FrameScopeColors.TextSecondary.copy(alpha = 0.45f)
        tintOverride != null -> tintOverride
        else -> FrameScopeColors.SelectionBlue
    }
    val textTint = when {
        !enabled -> FrameScopeColors.TextSecondary.copy(alpha = 0.45f)
        else -> FrameScopeColors.TextPrimary
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = FrameScopeColors.InnerSurface,
        border = BorderStroke(1.dp, FrameScopeColors.BorderSubtle),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .alpha(if (enabled) 1f else 0.55f)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = contentTint,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = textTint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
