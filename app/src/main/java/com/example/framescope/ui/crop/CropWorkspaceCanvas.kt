package com.example.framescope.ui.crop

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import com.example.framescope.crop.CropAspectRatio
import com.example.framescope.crop.CropMediaType
import com.example.framescope.crop.ImportedMediaInfo
import com.example.framescope.crop.NormalizedCropRect
import com.example.framescope.crop.PipOverlayTrack
import com.example.framescope.crop.TimelineSegment
import com.example.framescope.crop.clampObjectPan
import com.example.framescope.crop.computeEffectiveSourceCropRect
import com.example.framescope.ui.theme.FrameScopeColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.roundToInt

const val MAIN_TRACK_ID = "main_track"

private enum class CropDragTarget {
    NONE,
    OUTSIDE_CROP,
    CENTER_CONTENT,
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT,
    LEFT_EDGE,
    TOP_EDGE,
    RIGHT_EDGE,
    BOTTOM_EDGE
}

@Composable
fun CropWorkspaceCanvas(
    media: ImportedMediaInfo,
    previewBitmap: Bitmap?,
    cropRect: NormalizedCropRect,
    zoom: Float,
    panOffset: Offset,
    isZoomEnabled: Boolean,
    isPreviewMode: Boolean,
    canvasAspectRatio: Float,
    cropCompositionAspectRatio: Float,
    lockedAspectRatio: Float?,
    maxWorkspaceHeightDp: Dp,
    isVideoPlaying: Boolean,
    videoVolume: Float = 1f,
    outsideOverlayOpacity: Float = 0.35f,
    trimStartMs: Long,
    trimEndMs: Long,
    seekRequestMs: Long?,
    onCropGestureStart: () -> Unit,
    onCropGestureEnd: () -> Unit,
    onCropChanged: (NormalizedCropRect) -> Unit,
    onTransformChanged: (Float, Offset) -> Unit,
    onPanChanged: (Offset) -> Unit,
    onVideoPositionChanged: (Long) -> Unit,
    onSeekHandled: () -> Unit,
    onVideoPlaybackEnded: () -> Unit,
    modifier: Modifier = Modifier,
    mainSegments: List<TimelineSegment> = emptyList(),
    pipTracks: List<PipOverlayTrack> = emptyList(),
    selectedTrackId: String = MAIN_TRACK_ID,
    currentTimelinePositionMs: Long = 0L,
    isTimelineScrubbing: Boolean = false,
    onSelectTrack: (String) -> Unit = {},
    onPipBoxChanged: (Float, Float, Float) -> Unit = { _, _, _ -> },
    showSolidGreenBackground: Boolean = false,
    showEdgeHandles: Boolean = false,
    overlayContent: (@Composable () -> Unit)? = null
) {
    val density = LocalDensity.current
    val cornerHitRadiusPx = with(density) { 40.dp.toPx() }
    val edgeHitRadiusPx = with(density) { 30.dp.toPx() }
    val minCropPx = with(density) { 42.dp.toPx() }
    val innerMarginPx = with(density) { 12.dp.toPx() }

    // Clock ticker when base media is an IMAGE with active PIP layers playing
    val latestIsPlaying by rememberUpdatedState(isVideoPlaying)
    val latestTimelinePosMs by rememberUpdatedState(currentTimelinePositionMs)
    val latestOnVideoPosChanged by rememberUpdatedState(onVideoPositionChanged)
    val pipMaxEndMs = pipTracks.maxOfOrNull { it.timelineStartMs + it.totalDurationMs } ?: 0L
    val imagePlaybackDurationMs = if (media.mediaType == CropMediaType.IMAGE && pipTracks.isNotEmpty()) {
        maxOf(5_000L, pipMaxEndMs)
    } else {
        0L
    }
    LaunchedEffect(media.uri, media.mediaType, isVideoPlaying, imagePlaybackDurationMs) {
        if (media.mediaType != CropMediaType.IMAGE || !isVideoPlaying || imagePlaybackDurationMs <= 0L) {
            return@LaunchedEffect
        }
        var currentMs = latestTimelinePosMs.coerceIn(0L, imagePlaybackDurationMs)
        var lastTick = SystemClock.uptimeMillis()
        while (isActive && latestIsPlaying) {
            delay(33L)
            val now = SystemClock.uptimeMillis()
            val dt = (now - lastTick).coerceIn(1L, 120L)
            lastTick = now
            currentMs += dt
            if (currentMs >= imagePlaybackDurationMs) {
                currentMs = 0L
            }
            latestOnVideoPosChanged(currentMs)
        }
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        val targetWorkspaceRatio = if (isPreviewMode) {
            cropCompositionAspectRatio.coerceIn(0.2f, 5f)
        } else {
            canvasAspectRatio.coerceIn(0.35f, 2.5f)
        }

        val availW = maxWidth
        val availH = maxWorkspaceHeightDp.coerceAtLeast(240.dp)
        val widthFromH = availH * targetWorkspaceRatio
        val targetCanvasWidthDp = minOf(availW, widthFromH)
        val targetCanvasHeightDp = (targetCanvasWidthDp / targetWorkspaceRatio).coerceAtLeast(100.dp)

        val canvasWidthDp by animateDpAsState(
            targetValue = targetCanvasWidthDp,
            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
            label = "preview_canvas_width"
        )
        val canvasHeightDp by animateDpAsState(
            targetValue = targetCanvasHeightDp,
            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
            label = "preview_canvas_height"
        )

        val canvasWidthPx = with(density) { canvasWidthDp.toPx() }.coerceAtLeast(1f)
        val canvasHeightPx = with(density) { canvasHeightDp.toPx() }.coerceAtLeast(1f)

        val srcW = media.displayWidth.toFloat().coerceAtLeast(1f)
        val srcH = media.displayHeight.toFloat().coerceAtLeast(1f)
        val srcRatio = srcW / srcH

        // Editing coordinates: media is permanently centered & fitted proportionally inside the single canvas.
        val fitW = (canvasWidthPx - innerMarginPx * 2f).coerceAtLeast(1f)
        val fitH = (canvasHeightPx - innerMarginPx * 2f).coerceAtLeast(1f)
        val fitRatio = fitW / fitH
        val (editMediaW, editMediaH) = if (srcRatio >= fitRatio) {
            fitW to (fitW / srcRatio)
        } else {
            (fitH * srcRatio) to fitH
        }
        val editMediaLeft = (canvasWidthPx - editMediaW) / 2f
        val editMediaTop = (canvasHeightPx - editMediaH) / 2f

        // Preview coordinates: keep media container fitted inside canvas (never clamped by parent!)
        // and apply uniform graphicsLayer scale + translation so ONLY the selected crop area zooms
        // cleanly to fill the reshaped Preview Canvas edge-to-edge without distortion.
        val previewBaseScale = minOf(canvasWidthPx / srcW, canvasHeightPx / srcH)
        val previewBaseW = (srcW * previewBaseScale).coerceAtLeast(1f)
        val previewBaseH = (srcH * previewBaseScale).coerceAtLeast(1f)
        val previewBaseLeft = (canvasWidthPx - previewBaseW) * 0.5f
        val previewBaseTop = (canvasHeightPx - previewBaseH) * 0.5f

        val effectiveCrop = computeEffectiveSourceCropRect(cropRect, zoom, panOffset.x, panOffset.y)
        val previewTargetCrop = if (isPreviewMode) effectiveCrop else cropRect
        val cropBaseW = (previewTargetCrop.widthFraction * previewBaseW).coerceAtLeast(1f)
        val cropBaseH = (previewTargetCrop.heightFraction * previewBaseH).coerceAtLeast(1f)
        val previewZoomScale = if (isPreviewMode) {
            minOf(canvasWidthPx / cropBaseW, canvasHeightPx / cropBaseH).coerceAtLeast(1f)
        } else {
            1f
        }
        val cropCenterNormX = (previewTargetCrop.left + previewTargetCrop.right) * 0.5f
        val cropCenterNormY = (previewTargetCrop.top + previewTargetCrop.bottom) * 0.5f
        val previewTx = if (isPreviewMode) {
            -((cropCenterNormX - 0.5f) * previewBaseW) * previewZoomScale
        } else {
            0f
        }
        val previewTy = if (isPreviewMode) {
            -((cropCenterNormY - 0.5f) * previewBaseH) * previewZoomScale
        } else {
            0f
        }

        val activeMediaLeft = if (isPreviewMode) previewBaseLeft else editMediaLeft
        val activeMediaTop = if (isPreviewMode) previewBaseTop else editMediaTop
        val activeMediaW = if (isPreviewMode) previewBaseW else editMediaW
        val activeMediaH = if (isPreviewMode) previewBaseH else editMediaH

        val mediaWidthDp = with(density) { activeMediaW.toDp() }
        val mediaHeightDp = with(density) { activeMediaH.toDp() }

        // Main cropped output container in viewport coordinates (where PIP overlays live)
        val editCropCanvasRect = Rect(
            left = editMediaLeft + cropRect.left * editMediaW,
            top = editMediaTop + cropRect.top * editMediaH,
            right = editMediaLeft + cropRect.right * editMediaW,
            bottom = editMediaTop + cropRect.bottom * editMediaH
        )
        val previewOutputW = (cropBaseW * previewZoomScale).coerceAtLeast(1f)
        val previewOutputH = (cropBaseH * previewZoomScale).coerceAtLeast(1f)
        val previewCropCanvasRect = Rect(
            left = (canvasWidthPx - previewOutputW) * 0.5f,
            top = (canvasHeightPx - previewOutputH) * 0.5f,
            right = (canvasWidthPx + previewOutputW) * 0.5f,
            bottom = (canvasHeightPx + previewOutputH) * 0.5f
        )
        val activePipContainerRect = if (isPreviewMode) previewCropCanvasRect else editCropCanvasRect

        val visiblePipTracks = pipTracks.filter { pip ->
            val dur = pip.totalDurationMs
            if (dur <= 0L) true
            else currentTimelinePositionMs in pip.timelineStartMs..(pip.timelineStartMs + dur)
        }

        val (clampedPanX, clampedPanY) = clampObjectPan(panOffset.x, panOffset.y, cropRect, zoom)
        val clampedPan = if (isPreviewMode) Offset.Zero else Offset(clampedPanX, clampedPanY)
        val clampedObjectPan = Offset(clampedPanX, clampedPanY)

        val latestCrop by rememberUpdatedState(cropRect)
        val latestZoom by rememberUpdatedState(zoom)
        val latestPan by rememberUpdatedState(clampedObjectPan)
        val latestZoomEnabled by rememberUpdatedState(isZoomEnabled)
        val latestPreviewMode by rememberUpdatedState(isPreviewMode)
        val latestAspect by rememberUpdatedState(lockedAspectRatio)
        val latestCanvasW by rememberUpdatedState(canvasWidthPx)
        val latestCanvasH by rememberUpdatedState(canvasHeightPx)
        val latestMediaLeft by rememberUpdatedState(editMediaLeft)
        val latestMediaTop by rememberUpdatedState(editMediaTop)
        val latestMediaW by rememberUpdatedState(editMediaW)
        val latestMediaH by rememberUpdatedState(editMediaH)
        val latestPreviewBaseW by rememberUpdatedState(previewBaseW)
        val latestPreviewBaseH by rememberUpdatedState(previewBaseH)
        val latestPreviewZoom by rememberUpdatedState(previewZoomScale)
        val latestSrcRatio by rememberUpdatedState(srcRatio)
        val latestVisiblePips by rememberUpdatedState(visiblePipTracks)
        val latestSelectedTrackId by rememberUpdatedState(selectedTrackId)
        val latestPipContainer by rememberUpdatedState(activePipContainerRect)
        val latestOnSelectTrack by rememberUpdatedState(onSelectTrack)
        val latestOnPipBoxChanged by rememberUpdatedState(onPipBoxChanged)

        val workspaceBorderColor = when {
            isPreviewMode -> FrameScopeColors.SelectionBlue
            isZoomEnabled -> FrameScopeColors.SelectionBlue
            else -> FrameScopeColors.BorderSubtle
        }

        // Single Central Workspace Box (no nested/double frame layers)
        Box(
            modifier = Modifier
                .size(canvasWidthDp, canvasHeightDp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF070A10))
                .border(
                    width = if (isZoomEnabled || isPreviewMode) 1.75.dp else 1.dp,
                    color = workspaceBorderColor,
                    shape = RoundedCornerShape(14.dp)
                )
                .clipToBounds()
                .testTag("crop_preview_canvas")
                .pointerInput(media.uri) {
                    awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = false)
                        firstDown.consume()

                        // Object-Only Zoom Mode: crop frame & canvas stay stationary; 2-finger pinch zooms object, 1-finger pans object underneath.
                        if (latestZoomEnabled && !latestPreviewMode) {
                            onCropGestureStart()
                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val pressedChanges = event.changes.filter { it.pressed }
                                    if (pressedChanges.isEmpty()) break

                                    val mW = latestMediaW.coerceAtLeast(1f)
                                    val mH = latestMediaH.coerceAtLeast(1f)
                                    val mediaCenterX = latestMediaLeft + mW * 0.5f
                                    val mediaCenterY = latestMediaTop + mH * 0.5f

                                    if (pressedChanges.size >= 2) {
                                        val zoomDelta = event.calculateZoom()
                                        val panDelta = event.calculatePan()
                                        val centroid = event.calculateCentroid(useCurrent = true)
                                        val curZoom = latestZoom.coerceAtLeast(0.2f)
                                        val curPan = latestPan
                                        val safeDelta = if (zoomDelta.isFinite() && zoomDelta > 0.01f) zoomDelta else 1f
                                        val nextZoom = (curZoom * safeDelta).coerceIn(0.2f, 20f)
                                        val ratioScale = nextZoom / curZoom

                                        val hasCentroid = centroid.x.isFinite() && centroid.y.isFinite()
                                        val dxCenter = if (hasCentroid) centroid.x - mediaCenterX else 0f
                                        val dyCenter = if (hasCentroid) centroid.y - mediaCenterY else 0f

                                        val rawPanX = (dxCenter * (1f - ratioScale) + curPan.x * mW * ratioScale + panDelta.x) / mW
                                        val rawPanY = (dyCenter * (1f - ratioScale) + curPan.y * mH * ratioScale + panDelta.y) / mH
                                        val (cx, cy) = clampObjectPan(rawPanX, rawPanY, latestCrop, nextZoom)
                                        onTransformChanged(nextZoom, Offset(cx, cy))
                                        pressedChanges.forEach { it.consume() }
                                    } else {
                                        val primary = pressedChanges.first()
                                        val screenDelta = primary.positionChange()
                                        if (screenDelta != Offset.Zero) {
                                            primary.consume()
                                            val curZoom = latestZoom.coerceAtLeast(0.2f)
                                            val curPan = latestPan
                                            val rawPanX = curPan.x + screenDelta.x / mW
                                            val rawPanY = curPan.y + screenDelta.y / mH
                                            val (cx, cy) = clampObjectPan(rawPanX, rawPanY, latestCrop, curZoom)
                                            onPanChanged(Offset(cx, cy))
                                        }
                                    }
                                }
                            } finally {
                                onCropGestureEnd()
                            }
                            return@awaitEachGesture
                        }

                        // Stationary 1x canvas coordinates (crop box & handles stay fixed at 1x)
                        val localDown = firstDown.position

                        // 1) Check if touch hits a visible PIP overlay (prioritize currently selected PIP)
                        val container = latestPipContainer
                        val orderedPips = latestVisiblePips.sortedByDescending { it.id == latestSelectedTrackId }
                        var hitPip: PipOverlayTrack? = null
                        var hitPipTarget = CropDragTarget.NONE
                        for (pip in orderedPips) {
                            val pipRect = computePipDisplayRect(pip, container)
                            val target = hitTestCropTarget(
                                pos = localDown,
                                rect = pipRect,
                                cornerRadius = cornerHitRadiusPx * 0.8f,
                                edgeRadius = edgeHitRadiusPx * 0.75f
                            )
                            if (target != CropDragTarget.NONE && target != CropDragTarget.OUTSIDE_CROP) {
                                hitPip = pip
                                hitPipTarget = target
                                break
                            }
                        }

                        if (hitPip != null) {
                            val activePipId = hitPip.id
                            if (latestSelectedTrackId != activePipId) {
                                latestOnSelectTrack(activePipId)
                            }
                            onCropGestureStart()
                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val pressedChanges = event.changes.filter { it.pressed }
                                    if (pressedChanges.isEmpty()) break

                                    val currentPip = latestVisiblePips.firstOrNull { it.id == activePipId }
                                        ?: break
                                    val curContainer = latestPipContainer
                                    val containerW = curContainer.width.coerceAtLeast(1f)
                                    val containerH = curContainer.height.coerceAtLeast(1f)

                                    if (pressedChanges.size >= 2) {
                                        val zoomDelta = event.calculateZoom()
                                        val panDelta = event.calculatePan()
                                        val safeZoom = if (zoomDelta.isFinite() && zoomDelta > 0.01f) zoomDelta else 1f
                                        val nextWFrac = (currentPip.boxWidthFraction * safeZoom).coerceIn(0.08f, 1.25f)
                                        val nextCx = (currentPip.boxCenterX + panDelta.x / containerW).coerceIn(0.02f, 0.98f)
                                        val nextCy = (currentPip.boxCenterY + panDelta.y / containerH).coerceIn(0.02f, 0.98f)
                                        latestOnPipBoxChanged(nextCx, nextCy, nextWFrac)
                                        pressedChanges.forEach { it.consume() }
                                    } else {
                                        val primary = pressedChanges.first()
                                        val screenDelta = primary.positionChange()
                                        if (screenDelta != Offset.Zero) {
                                            primary.consume()
                                            if (latestPreviewMode || hitPipTarget == CropDragTarget.CENTER_CONTENT) {
                                                // Move PIP overlay smoothly over canvas
                                                val nextCx = (currentPip.boxCenterX + screenDelta.x / containerW).coerceIn(0.02f, 0.98f)
                                                val nextCy = (currentPip.boxCenterY + screenDelta.y / containerH).coerceIn(0.02f, 0.98f)
                                                latestOnPipBoxChanged(nextCx, nextCy, currentPip.boxWidthFraction)
                                            } else {
                                                // Adjust PIP crop rectangle via corner/edge handles
                                                val pipRect = computePipDisplayRect(currentPip, curContainer)
                                                val fullW = (pipRect.width / currentPip.cropRect.widthFraction).coerceAtLeast(1f)
                                                val fullH = (pipRect.height / currentPip.cropRect.heightFraction).coerceAtLeast(1f)
                                                val pipSrcRatio = (currentPip.media.displayWidth.toFloat() /
                                                    currentPip.media.displayHeight.toFloat().coerceAtLeast(1f)).coerceIn(0.05f, 20f)
                                                val pipLockedRatio = resolvePipLockedAspectRatio(currentPip)
                                                val updatedCrop = computeResizedCropRect(
                                                    current = currentPip.cropRect,
                                                    target = hitPipTarget,
                                                    dx = screenDelta.x / fullW,
                                                    dy = screenDelta.y / fullH,
                                                    minWFrac = 0.08f,
                                                    minHFrac = 0.08f,
                                                    lockedRatio = pipLockedRatio,
                                                    sourceRatio = pipSrcRatio
                                                )
                                                onCropChanged(updatedCrop)
                                            }
                                        }
                                    }
                                }
                            } finally {
                                onCropGestureEnd()
                            }
                            return@awaitEachGesture
                        }

                        // Touch did not hit any PIP: select Main track if a PIP was selected
                        if (latestSelectedTrackId != MAIN_TRACK_ID) {
                            latestOnSelectTrack(MAIN_TRACK_ID)
                        }

                        if (latestPreviewMode) {
                            onCropGestureStart()
                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val pressedChanges = event.changes.filter { it.pressed }
                                    if (pressedChanges.isEmpty()) break

                                    val displayW = (latestPreviewBaseW * latestPreviewZoom).coerceAtLeast(1f)
                                    val displayH = (latestPreviewBaseH * latestPreviewZoom).coerceAtLeast(1f)
                                    val cur = latestCrop
                                    val curZoom = latestZoom.coerceAtLeast(0.2f)

                                    if (pressedChanges.size >= 2) {
                                        val zoomDelta = event.calculateZoom()
                                        val panDelta = event.calculatePan()
                                        val safeZoom = if (zoomDelta.isFinite() && zoomDelta > 0.01f) zoomDelta else 1f
                                        if (curZoom > 1.001f) {
                                            val nextZoom = (curZoom * safeZoom).coerceIn(1f, 20f)
                                            val nextPanX = latestPan.x + (panDelta.x / displayW) * curZoom
                                            val nextPanY = latestPan.y + (panDelta.y / displayH) * curZoom
                                            val (cx, cy) = clampObjectPan(nextPanX, nextPanY, cur, nextZoom)
                                            onTransformChanged(nextZoom, Offset(cx, cy))
                                        } else {
                                            val curW = cur.widthFraction
                                            val curH = cur.heightFraction
                                            val ratioNorm = (curW / curH).coerceIn(0.05f, 20f)
                                            val maxW = minOf(1f, ratioNorm)
                                            val minW = maxOf(0.0001f, 0.0001f * ratioNorm).coerceAtMost(maxW)

                                            val targetW = (curW / safeZoom).coerceIn(minW, maxW)
                                            val targetH = (targetW / ratioNorm).coerceIn(0.0001f, 1f)

                                            val centerX = (cur.left + cur.right) * 0.5f - (panDelta.x / displayW)
                                            val centerY = (cur.top + cur.bottom) * 0.5f - (panDelta.y / displayH)

                                            val newLeft = (centerX - targetW * 0.5f).coerceIn(0f, (1f - targetW).coerceAtLeast(0f))
                                            val newTop = (centerY - targetH * 0.5f).coerceIn(0f, (1f - targetH).coerceAtLeast(0f))

                                            onCropChanged(
                                                NormalizedCropRect(
                                                    left = newLeft,
                                                    top = newTop,
                                                    right = newLeft + targetW,
                                                    bottom = newTop + targetH
                                                )
                                            )
                                        }
                                        pressedChanges.forEach { it.consume() }
                                    } else {
                                        val primary = pressedChanges.first()
                                        val screenDelta = primary.positionChange()
                                        if (screenDelta != Offset.Zero) {
                                            primary.consume()
                                            if (curZoom > 1.001f) {
                                                val nextPanX = latestPan.x + (screenDelta.x / displayW) * curZoom
                                                val nextPanY = latestPan.y + (screenDelta.y / displayH) * curZoom
                                                val (cx, cy) = clampObjectPan(nextPanX, nextPanY, cur, curZoom)
                                                onPanChanged(Offset(cx, cy))
                                            } else {
                                                val dLeft = -screenDelta.x / displayW
                                                val dTop = -screenDelta.y / displayH
                                                val wFrac = cur.widthFraction
                                                val hFrac = cur.heightFraction
                                                val newLeft = (cur.left + dLeft).coerceIn(0f, (1f - wFrac).coerceAtLeast(0f))
                                                val newTop = (cur.top + dTop).coerceIn(0f, (1f - hFrac).coerceAtLeast(0f))
                                                onCropChanged(
                                                    NormalizedCropRect(
                                                        left = newLeft,
                                                        top = newTop,
                                                        right = newLeft + wFrac,
                                                        bottom = newTop + hFrac
                                                    )
                                                )
                                            }
                                        }
                                    }
                                }
                            } finally {
                                onCropGestureEnd()
                            }
                            return@awaitEachGesture
                        }

                        // Normal Crop Editing Mode for Main Track (stationary 1x canvas coordinates)
                        val hitRect = Rect(
                            left = latestMediaLeft + latestCrop.left * latestMediaW,
                            top = latestMediaTop + latestCrop.top * latestMediaH,
                            right = latestMediaLeft + latestCrop.right * latestMediaW,
                            bottom = latestMediaTop + latestCrop.bottom * latestMediaH
                        )
                        val dragTarget = hitTestCropTarget(
                            pos = localDown,
                            rect = hitRect,
                            cornerRadius = cornerHitRadiusPx,
                            edgeRadius = edgeHitRadiusPx
                        )

                        val isEditableTarget = dragTarget != CropDragTarget.NONE &&
                            dragTarget != CropDragTarget.OUTSIDE_CROP
                        if (isEditableTarget) {
                            onCropGestureStart()
                        }

                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val pressedChanges = event.changes.filter { it.pressed }
                                if (pressedChanges.isEmpty()) break

                                if (!isEditableTarget || latestZoomEnabled || latestPreviewMode) {
                                    pressedChanges.forEach { it.consume() }
                                    continue
                                }

                                val primary = pressedChanges.first()
                                val screenDelta = primary.positionChange()
                                if (screenDelta != Offset.Zero) {
                                    primary.consume()
                                    val cur = latestCrop
                                    val mW = latestMediaW.coerceAtLeast(1f)
                                    val mH = latestMediaH.coerceAtLeast(1f)

                                    when (dragTarget) {
                                        CropDragTarget.CENTER_CONTENT -> {
                                            val dLeft = screenDelta.x / mW
                                            val dTop = screenDelta.y / mH
                                            val wFrac = cur.widthFraction
                                            val hFrac = cur.heightFraction
                                            val newLeft = (cur.left + dLeft).coerceIn(0f, 1f - wFrac)
                                            val newTop = (cur.top + dTop).coerceIn(0f, 1f - hFrac)
                                            onCropChanged(
                                                NormalizedCropRect(
                                                    left = newLeft,
                                                    top = newTop,
                                                    right = newLeft + wFrac,
                                                    bottom = newTop + hFrac
                                                )
                                            )
                                        }

                                        CropDragTarget.NONE,
                                        CropDragTarget.OUTSIDE_CROP -> Unit

                                        else -> {
                                            val minWFrac = (minCropPx / mW).coerceIn(0.04f, 0.8f)
                                            val minHFrac = (minCropPx / mH).coerceIn(0.04f, 0.8f)
                                            val dx = screenDelta.x / mW
                                            val dy = screenDelta.y / mH

                                            val updated = computeResizedCropRect(
                                                current = cur,
                                                target = dragTarget,
                                                dx = dx,
                                                dy = dy,
                                                minWFrac = minWFrac,
                                                minHFrac = minHFrac,
                                                lockedRatio = latestAspect,
                                                sourceRatio = latestSrcRatio
                                            )
                                            onCropChanged(updated)
                                        }
                                    }
                                }
                            }
                        } finally {
                            if (isEditableTarget) {
                                onCropGestureEnd()
                            }
                        }
                    }
                }
        ) {
            // Single Central Viewport: crop box & handles remain stationary at 1x while ONLY the media object transforms beneath them.
            val mediaLayerScale = if (isPreviewMode) previewZoomScale else zoom.coerceAtLeast(1f)
            val mediaLayerTx = if (isPreviewMode) previewTx else clampedObjectPan.x * editMediaW
            val mediaLayerTy = if (isPreviewMode) previewTy else clampedObjectPan.y * editMediaH

            Box(modifier = Modifier.fillMaxSize()) {
                // Base Main Media Layer (object-only zoom & pan)
                Box(
                    modifier = Modifier
                        .offset { IntOffset(activeMediaLeft.roundToInt(), activeMediaTop.roundToInt()) }
                        .size(mediaWidthDp, mediaHeightDp)
                        .graphicsLayer {
                            scaleX = mediaLayerScale
                            scaleY = mediaLayerScale
                            translationX = mediaLayerTx
                            translationY = mediaLayerTy
                        }
                ) {
                    if (media.mediaType == CropMediaType.IMAGE && previewBitmap != null) {
                        val imageBitmap = remember(previewBitmap) { previewBitmap.asImageBitmap() }
                        val showTransparencyGrid = remember(media.uri, previewBitmap) {
                            media.uri.path?.contains("/cutout_workspace/") == true && previewBitmap.hasAlpha()
                        }
                        if (showTransparencyGrid) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val cell = 12.dp.toPx()
                                val cols = (size.width / cell).toInt() + 1
                                val rows = (size.height / cell).toInt() + 1
                                val light = Color(0xFFDCE3EC)
                                val dark = Color(0xFFBAC5D4)
                                for (r in 0 until rows) {
                                    for (c in 0 until cols) {
                                        drawRect(
                                            color = if ((r + c) % 2 == 0) light else dark,
                                            topLeft = Offset(c * cell, r * cell),
                                            size = Size(cell, cell)
                                        )
                                    }
                                }
                            }
                        }
                        Image(
                            bitmap = imageBitmap,
                            contentDescription = media.displayName,
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else if (media.mediaType == CropMediaType.VIDEO) {
                        CropVideoTexturePreview(
                            media = media,
                            isPlaying = isVideoPlaying,
                            videoVolume = videoVolume,
                            trimStartMs = trimStartMs,
                            trimEndMs = trimEndMs,
                            mainSegments = mainSegments,
                            seekRequestMs = seekRequestMs,
                            isTimelineScrubbing = isTimelineScrubbing,
                            onPositionChanged = onVideoPositionChanged,
                            onSeekHandled = onSeekHandled,
                            onPlaybackError = onVideoPlaybackEnded
                        )
                    }
                    if (showSolidGreenBackground) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0xFF00FF00))
                        )
                    }
                    overlayContent?.invoke()
                }

                // Main Crop Scrim & Corner Brackets (rendered before PIPs so active PIPs appear inside output frame)
                if (!isPreviewMode) {
                    val cropCanvasRect = editCropCanvasRect

                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val scrimColor = Color.Black.copy(alpha = outsideOverlayOpacity.coerceIn(0f, 1f))
                        val cLeft = cropCanvasRect.left.coerceIn(0f, size.width)
                        val cTop = cropCanvasRect.top.coerceIn(0f, size.height)
                        val cRight = cropCanvasRect.right.coerceIn(cLeft, size.width)
                        val cBottom = cropCanvasRect.bottom.coerceIn(cTop, size.height)
                        val cWidth = (cRight - cLeft).coerceAtLeast(0f)
                        val cHeight = (cBottom - cTop).coerceAtLeast(0f)

                        if (scrimColor.alpha > 0.001f) {
                            if (cTop > 0f) {
                                drawRect(scrimColor, Offset.Zero, Size(size.width, cTop))
                            }
                            if (cBottom < size.height) {
                                drawRect(scrimColor, Offset(0f, cBottom), Size(size.width, size.height - cBottom))
                            }
                            if (cLeft > 0f && cHeight > 0f) {
                                drawRect(scrimColor, Offset(0f, cTop), Size(cLeft, cHeight))
                            }
                            if (cRight < size.width && cHeight > 0f) {
                                drawRect(scrimColor, Offset(cRight, cTop), Size(size.width - cRight, cHeight))
                            }
                        }

                        if (cWidth > 2f && cHeight > 2f) {
                            val isMainSelected = selectedTrackId == MAIN_TRACK_ID
                            val overlayAlpha = when {
                                isZoomEnabled -> 0.85f
                                !isMainSelected -> 0.4f
                                else -> 1f
                            }

                            drawRect(
                                color = Color.White.copy(alpha = 0.65f * overlayAlpha),
                                topLeft = Offset(cLeft, cTop),
                                size = Size(cWidth, cHeight),
                                style = Stroke(width = 1.dp.toPx())
                            )

                            if (isMainSelected) {
                                val armLen = if (showEdgeHandles) {
                                    minOf(20.dp.toPx(), cWidth * 0.25f, cHeight * 0.25f)
                                } else {
                                    minOf(12.dp.toPx(), cWidth * 0.22f, cHeight * 0.22f)
                                }
                                val cornerStroke = Stroke(
                                    width = if (showEdgeHandles) 3.2.dp.toPx() else 2.dp.toPx(),
                                    cap = StrokeCap.Square,
                                    join = StrokeJoin.Miter
                                )
                                val cornerColor = Color.White.copy(alpha = 0.96f * overlayAlpha)
                                val cornerPath = Path().apply {
                                    moveTo(cLeft, cTop + armLen)
                                    lineTo(cLeft, cTop)
                                    lineTo(cLeft + armLen, cTop)
                                    moveTo(cRight - armLen, cTop)
                                    lineTo(cRight, cTop)
                                    lineTo(cRight, cTop + armLen)
                                    moveTo(cLeft, cBottom - armLen)
                                    lineTo(cLeft, cBottom)
                                    lineTo(cLeft + armLen, cBottom)
                                    moveTo(cRight - armLen, cBottom)
                                    lineTo(cRight, cBottom)
                                    lineTo(cRight, cBottom - armLen)
                                }
                                drawPath(
                                    path = cornerPath,
                                    color = cornerColor,
                                    style = cornerStroke
                                )

                                if (showEdgeHandles) {
                                    val edgeHalfLen = minOf(12.dp.toPx(), cWidth * 0.16f, cHeight * 0.16f)
                                    val edgeStrokeWidth = 3.2.dp.toPx()
                                    val midX = (cLeft + cRight) * 0.5f
                                    val midY = (cTop + cBottom) * 0.5f
                                    drawLine(
                                        color = cornerColor,
                                        start = Offset(midX - edgeHalfLen, cTop),
                                        end = Offset(midX + edgeHalfLen, cTop),
                                        strokeWidth = edgeStrokeWidth,
                                        cap = StrokeCap.Round
                                    )
                                    drawLine(
                                        color = cornerColor,
                                        start = Offset(midX - edgeHalfLen, cBottom),
                                        end = Offset(midX + edgeHalfLen, cBottom),
                                        strokeWidth = edgeStrokeWidth,
                                        cap = StrokeCap.Round
                                    )
                                    drawLine(
                                        color = cornerColor,
                                        start = Offset(cLeft, midY - edgeHalfLen),
                                        end = Offset(cLeft, midY + edgeHalfLen),
                                        strokeWidth = edgeStrokeWidth,
                                        cap = StrokeCap.Round
                                    )
                                    drawLine(
                                        color = cornerColor,
                                        start = Offset(cRight, midY - edgeHalfLen),
                                        end = Offset(cRight, midY + edgeHalfLen),
                                        strokeWidth = edgeStrokeWidth,
                                        cap = StrokeCap.Round
                                    )
                                }
                            }
                        }
                    }
                }

                // Active Picture-in-Picture (PIP) Overlay Layers clipped to main output frame
                if (visiblePipTracks.isNotEmpty()) {
                    val container = activePipContainerRect
                    val containerW = container.width.coerceAtLeast(1f)
                    val containerH = container.height.coerceAtLeast(1f)
                    val containerWDp = with(density) { containerW.toDp() }
                    val containerHDp = with(density) { containerH.toDp() }

                    Box(
                        modifier = Modifier
                            .offset { IntOffset(container.left.roundToInt(), container.top.roundToInt()) }
                            .size(containerWDp, containerHDp)
                            .clipToBounds()
                    ) {
                        visiblePipTracks.forEach { pip ->
                            key(pip.id) {
                                val isPipSelected = selectedTrackId == pip.id
                                val pipDispW = pip.media.displayWidth.toFloat().coerceAtLeast(1f)
                                val pipDispH = pip.media.displayHeight.toFloat().coerceAtLeast(1f)
                                val pipCropAspect = ((pip.cropRect.widthFraction * pipDispW) /
                                    (pip.cropRect.heightFraction * pipDispH)).coerceIn(0.05f, 20f)
                                val boxW = (pip.boxWidthFraction * containerW).coerceAtLeast(24f)
                                val boxH = (boxW / pipCropAspect).coerceAtLeast(24f)
                                val boxLeft = pip.boxCenterX * containerW - boxW * 0.5f
                                val boxTop = pip.boxCenterY * containerH - boxH * 0.5f

                                val boxWDp = with(density) { boxW.toDp() }
                                val boxHDp = with(density) { boxH.toDp() }

                                val fullW = (boxW / pip.cropRect.widthFraction).coerceAtLeast(1f)
                                val fullH = (boxH / pip.cropRect.heightFraction).coerceAtLeast(1f)
                                val fullWDp = with(density) { fullW.toDp() }
                                val fullHDp = with(density) { fullH.toDp() }
                                val innerOffX = -(pip.cropRect.left * fullW)
                                val innerOffY = -(pip.cropRect.top * fullH)

                                val relPosMs = (currentTimelinePositionMs - pip.timelineStartMs).coerceAtLeast(0L)

                                Box(
                                    modifier = Modifier
                                        .offset { IntOffset(boxLeft.roundToInt(), boxTop.roundToInt()) }
                                        .size(boxWDp, boxHDp)
                                        .alpha(pip.opacity.coerceIn(0f, 1f))
                                        .clipToBounds()
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .offset { IntOffset(innerOffX.roundToInt(), innerOffY.roundToInt()) }
                                            .size(fullWDp, fullHDp)
                                    ) {
                                        if (pip.media.mediaType == CropMediaType.IMAGE && pip.previewBitmap != null) {
                                            val bmp = remember(pip.previewBitmap) { pip.previewBitmap.asImageBitmap() }
                                            Image(
                                                bitmap = bmp,
                                                contentDescription = pip.media.displayName,
                                                contentScale = ContentScale.FillBounds,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        } else if (pip.media.mediaType == CropMediaType.VIDEO) {
                                            PipVideoTexturePreview(
                                                pip = pip,
                                                isPlaying = isVideoPlaying,
                                                relativeTimelineMs = relPosMs,
                                                isTimelineScrubbing = isTimelineScrubbing
                                            )
                                        }
                                    }

                                    // Selection highlight + white corner crop brackets when selected
                                    if (!isPreviewMode && isPipSelected) {
                                        val pipBorderBlue = FrameScopeColors.SelectionBlue
                                        Canvas(modifier = Modifier.fillMaxSize()) {
                                            drawRect(
                                                color = pipBorderBlue,
                                                style = Stroke(width = 1.6.dp.toPx())
                                            )
                                            val arm = minOf(9.dp.toPx(), size.width * 0.25f, size.height * 0.25f)
                                            val sw = 2.dp.toPx()
                                            val cornerPath = Path().apply {
                                                moveTo(0f, arm); lineTo(0f, 0f); lineTo(arm, 0f)
                                                moveTo(size.width - arm, 0f); lineTo(size.width, 0f); lineTo(size.width, arm)
                                                moveTo(0f, size.height - arm); lineTo(0f, size.height); lineTo(arm, size.height)
                                                moveTo(size.width - arm, size.height); lineTo(size.width, size.height); lineTo(size.width, size.height - arm)
                                            }
                                            drawPath(
                                                path = cornerPath,
                                                color = Color.White,
                                                style = Stroke(width = sw, cap = StrokeCap.Square, join = StrokeJoin.Miter)
                                            )
                                        }
                                    } else if (!isPreviewMode) {
                                        Canvas(modifier = Modifier.fillMaxSize()) {
                                            drawRect(
                                                color = Color.White.copy(alpha = 0.45f),
                                                style = Stroke(width = 0.8.dp.toPx())
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (isZoomEnabled && !isPreviewMode) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = FrameScopeColors.CardSurface.copy(alpha = 0.9f),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                ) {
                    Text(
                        text = "Zoom ${String.format(java.util.Locale.getDefault(), "%.1fx", zoom)} • Crop Fixed",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = FrameScopeColors.SelectionBlue,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

private fun computePipDisplayRect(pip: PipOverlayTrack, containerRect: Rect): Rect {
    val pipDispW = pip.media.displayWidth.toFloat().coerceAtLeast(1f)
    val pipDispH = pip.media.displayHeight.toFloat().coerceAtLeast(1f)
    val pipCropAspect = ((pip.cropRect.widthFraction * pipDispW) /
        (pip.cropRect.heightFraction * pipDispH)).coerceIn(0.05f, 20f)
    val boxW = (pip.boxWidthFraction * containerRect.width).coerceAtLeast(24f)
    val boxH = (boxW / pipCropAspect).coerceAtLeast(24f)
    val cx = containerRect.left + pip.boxCenterX * containerRect.width
    val cy = containerRect.top + pip.boxCenterY * containerRect.height
    return Rect(
        left = cx - boxW * 0.5f,
        top = cy - boxH * 0.5f,
        right = cx + boxW * 0.5f,
        bottom = cy + boxH * 0.5f
    )
}

private fun resolvePipLockedAspectRatio(pip: PipOverlayTrack): Float? {
    return when (pip.aspectRatio) {
        CropAspectRatio.FREE -> null
        CropAspectRatio.CUSTOM -> {
            val w = pip.customAspectWidth.toFloatOrNull()
            val h = pip.customAspectHeight.toFloatOrNull()
            if (w != null && h != null && w > 0f && h > 0f) w / h else null
        }
        else -> pip.aspectRatio.ratio
    }
}

private fun resolvePipSourceMs(segments: List<TimelineSegment>, relMs: Long): Long {
    if (segments.isEmpty()) return relMs.coerceAtLeast(0L)
    var acc = 0L
    for (seg in segments) {
        val dur = seg.durationMs
        if (relMs <= acc + dur) {
            return (seg.sourceStartMs + (relMs - acc)).coerceIn(seg.sourceStartMs, seg.sourceEndMs)
        }
        acc += dur
    }
    return segments.last().sourceEndMs
}

@OptIn(UnstableApi::class)
@Composable
private fun CropVideoTexturePreview(
    media: ImportedMediaInfo,
    isPlaying: Boolean,
    videoVolume: Float,
    trimStartMs: Long,
    trimEndMs: Long,
    mainSegments: List<TimelineSegment>,
    seekRequestMs: Long?,
    isTimelineScrubbing: Boolean,
    onPositionChanged: (Long) -> Unit,
    onSeekHandled: () -> Unit,
    onPlaybackError: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var isPrepared by remember(media.uri) { mutableStateOf(false) }
    var isLifecycleResumed by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    var lastKnownPositionMs by remember(media.uri) {
        mutableLongStateOf(trimStartMs.coerceAtLeast(0L))
    }

    val latestIsPlaying by rememberUpdatedState(isPlaying)
    val latestVideoVolume by rememberUpdatedState(videoVolume.coerceIn(0f, 1f))
    val latestIsLifecycleResumed by rememberUpdatedState(isLifecycleResumed)
    val latestTrimStartMs by rememberUpdatedState(trimStartMs)
    val latestTrimEndMs by rememberUpdatedState(trimEndMs)
    val latestSegments by rememberUpdatedState(mainSegments)
    val latestSeekRequestMs by rememberUpdatedState(seekRequestMs)
    val latestIsScrubbing by rememberUpdatedState(isTimelineScrubbing)
    val latestOnPositionChanged by rememberUpdatedState(onPositionChanged)
    val latestOnSeekHandled by rememberUpdatedState(onSeekHandled)
    val latestOnPlaybackError by rememberUpdatedState(onPlaybackError)

    val exoPlayer = remember(media.uri) {
        runCatching {
            val renderersFactory = DefaultRenderersFactory(context).apply {
                setEnableDecoderFallback(true)
            }
            ExoPlayer.Builder(context, renderersFactory).build().apply {
                repeatMode = Player.REPEAT_MODE_ONE
                volume = latestVideoVolume
                setMediaItem(MediaItem.fromUri(media.uri))
                val initialPos = if (latestTrimEndMs > latestTrimStartMs) {
                    lastKnownPositionMs.coerceIn(latestTrimStartMs, latestTrimEndMs)
                } else {
                    lastKnownPositionMs.coerceAtLeast(latestTrimStartMs)
                }
                if (initialPos > 0L) {
                    seekTo(initialPos)
                }
                prepare()
                playWhenReady = latestIsPlaying && latestIsLifecycleResumed
            }
        }.onFailure {
            latestOnPlaybackError()
        }.getOrNull()
    }

    DisposableEffect(exoPlayer) {
        val player = exoPlayer
        val listener = if (player != null) {
            object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY) {
                        isPrepared = true
                        if (!latestIsScrubbing) {
                            latestOnPositionChanged(player.currentPosition.coerceAtLeast(0L))
                        }
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    isPrepared = false
                    latestOnPlaybackError()
                }
            }.also { player.addListener(it) }
        } else {
            null
        }

        onDispose {
            isPrepared = false
            if (player != null) {
                if (listener != null) {
                    player.removeListener(listener)
                }
                runCatching { player.release() }
            }
        }
    }

    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    isLifecycleResumed = true
                }
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    isLifecycleResumed = false
                    exoPlayer?.let { player ->
                        runCatching {
                            lastKnownPositionMs = player.currentPosition.coerceAtLeast(0L)
                            player.playWhenReady = false
                        }
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(exoPlayer, isPlaying, isLifecycleResumed) {
        val player = exoPlayer ?: return@LaunchedEffect
        val shouldPlay = isPlaying && isLifecycleResumed
        if (shouldPlay) {
            runCatching { player.setSeekParameters(SeekParameters.EXACT) }
            if (player.playbackState == Player.STATE_IDLE) {
                player.prepare()
            }
            player.playWhenReady = true
        } else {
            lastKnownPositionMs = player.currentPosition.coerceAtLeast(0L)
            player.playWhenReady = false
        }
    }

    LaunchedEffect(exoPlayer, videoVolume) {
        exoPlayer?.volume = videoVolume.coerceIn(0f, 1f)
    }

    // Coalesced, non-cancelling live-scrubbing seek loop:
    // Uses CLOSEST_SYNC during drag so frames update smoothly without decoder stalls,
    // refines to EXACT if held still for 140ms, and snaps to EXACT on finger release.
    LaunchedEffect(exoPlayer) {
        val player = exoPlayer ?: return@LaunchedEffect
        var lastDispatchedMs = Long.MIN_VALUE
        var lastDispatchUptime = 0L
        var wasScrubbing = false
        var exactSettled = true
        while (isActive) {
            val scrubbing = latestIsScrubbing
            val req = latestSeekRequestMs
            if (scrubbing != wasScrubbing) {
                wasScrubbing = scrubbing
                if (!scrubbing) {
                    val exactTarget = req ?: lastKnownPositionMs
                    runCatching {
                        player.setSeekParameters(SeekParameters.EXACT)
                        player.seekTo(exactTarget.coerceAtLeast(0L))
                        lastKnownPositionMs = exactTarget.coerceAtLeast(0L)
                    }
                    lastDispatchedMs = exactTarget
                    exactSettled = true
                    if (req != null) latestOnSeekHandled()
                    delay(16L)
                    continue
                } else {
                    runCatching {
                        player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
                    }
                }
            }

            if (req != null && req != lastDispatchedMs) {
                lastDispatchedMs = req
                lastDispatchUptime = SystemClock.uptimeMillis()
                exactSettled = false
                runCatching {
                    player.setSeekParameters(
                        if (scrubbing) SeekParameters.CLOSEST_SYNC else SeekParameters.EXACT
                    )
                    player.seekTo(req.coerceAtLeast(0L))
                    lastKnownPositionMs = req.coerceAtLeast(0L)
                }
                latestOnSeekHandled()
                delay(if (scrubbing) 16L else 12L)
            } else if (scrubbing && !exactSettled &&
                SystemClock.uptimeMillis() - lastDispatchUptime >= 140L
            ) {
                exactSettled = true
                runCatching {
                    player.setSeekParameters(SeekParameters.EXACT)
                    player.seekTo(lastKnownPositionMs.coerceAtLeast(0L))
                }
                delay(16L)
            } else {
                delay(12L)
            }
        }
    }

    // Multi-segment playback tracker (skips deleted sections automatically)
    LaunchedEffect(exoPlayer, isPlaying, isPrepared, isLifecycleResumed, trimStartMs, trimEndMs) {
        val player = exoPlayer ?: return@LaunchedEffect
        if (!isPlaying || !isLifecycleResumed) return@LaunchedEffect
        while (isActive) {
            val segs = latestSegments
            val pos = player.currentPosition.coerceAtLeast(0L)
            if (segs.isNotEmpty()) {
                val activeIdx = segs.indexOfFirst { pos in (it.sourceStartMs - 40L)..(it.sourceEndMs + 40L) }
                if (activeIdx < 0) {
                    val nextSeg = segs.firstOrNull { it.sourceStartMs > pos } ?: segs.first()
                    player.seekTo(nextSeg.sourceStartMs)
                    lastKnownPositionMs = nextSeg.sourceStartMs
                    latestOnPositionChanged(nextSeg.sourceStartMs)
                } else {
                    val curSeg = segs[activeIdx]
                    if (pos >= curSeg.sourceEndMs - 30L) {
                        val nextSeg = if (activeIdx + 1 < segs.size) segs[activeIdx + 1] else segs.first()
                        player.seekTo(nextSeg.sourceStartMs)
                        lastKnownPositionMs = nextSeg.sourceStartMs
                        latestOnPositionChanged(nextSeg.sourceStartMs)
                    } else {
                        lastKnownPositionMs = pos
                        latestOnPositionChanged(pos)
                    }
                }
            } else {
                lastKnownPositionMs = pos
                latestOnPositionChanged(pos)
                if (latestTrimEndMs > latestTrimStartMs && pos >= latestTrimEndMs) {
                    player.seekTo(latestTrimStartMs.coerceAtLeast(0L))
                    lastKnownPositionMs = latestTrimStartMs
                    latestOnPositionChanged(latestTrimStartMs)
                }
            }
            delay(33L)
        }
    }

    if (exoPlayer != null) {
        PlayerSurface(
            player = exoPlayer,
            surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
            modifier = Modifier.fillMaxSize()
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun PipVideoTexturePreview(
    pip: PipOverlayTrack,
    isPlaying: Boolean,
    relativeTimelineMs: Long,
    isTimelineScrubbing: Boolean
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var isLifecycleResumed by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }

    val targetSourceMs = resolvePipSourceMs(pip.segments, relativeTimelineMs)
    val latestTargetSourceMs by rememberUpdatedState(targetSourceMs)
    val latestIsPlaying by rememberUpdatedState(isPlaying)
    val latestIsScrubbing by rememberUpdatedState(isTimelineScrubbing)
    val latestVolume by rememberUpdatedState(pip.volume.coerceIn(0f, 1f))
    val latestResumed by rememberUpdatedState(isLifecycleResumed)

    val exoPlayer = remember(pip.id, pip.media.uri) {
        runCatching {
            val rf = DefaultRenderersFactory(context).apply {
                setEnableDecoderFallback(true)
            }
            ExoPlayer.Builder(context, rf).build().apply {
                repeatMode = Player.REPEAT_MODE_OFF
                volume = latestVolume
                setMediaItem(MediaItem.fromUri(pip.media.uri))
                if (targetSourceMs > 0L) {
                    seekTo(targetSourceMs)
                }
                prepare()
                playWhenReady = latestIsPlaying && latestResumed
            }
        }.getOrNull()
    }

    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isLifecycleResumed = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    isLifecycleResumed = false
                    exoPlayer?.playWhenReady = false
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(exoPlayer) {
        onDispose {
            runCatching { exoPlayer?.release() }
        }
    }

    LaunchedEffect(exoPlayer, pip.volume) {
        exoPlayer?.volume = pip.volume.coerceIn(0f, 1f)
    }

    LaunchedEffect(exoPlayer, isPlaying, isLifecycleResumed) {
        val player = exoPlayer ?: return@LaunchedEffect
        player.playWhenReady = isPlaying && isLifecycleResumed
    }

    // Keep PIP video synchronized both during playback (resync if drifted > 280ms) and during live scrubbing
    LaunchedEffect(exoPlayer) {
        val player = exoPlayer ?: return@LaunchedEffect
        var lastSeekTarget = Long.MIN_VALUE
        var wasScrubbing = false
        while (isActive) {
            val target = latestTargetSourceMs
            val playing = latestIsPlaying && latestResumed
            val scrubbing = latestIsScrubbing
            if (scrubbing != wasScrubbing) {
                wasScrubbing = scrubbing
                runCatching {
                    player.setSeekParameters(
                        if (scrubbing) SeekParameters(150_000L, 150_000L) else SeekParameters.EXACT
                    )
                }
                if (!scrubbing && !playing) {
                    runCatching { player.seekTo(target) }
                    lastSeekTarget = target
                }
            }
            if (playing) {
                val cur = player.currentPosition.coerceAtLeast(0L)
                if (abs(cur - target) > 280L) {
                    runCatching {
                        player.setSeekParameters(SeekParameters.EXACT)
                        player.seekTo(target)
                    }
                }
                delay(40L)
            } else {
                if (abs(target - lastSeekTarget) > 8L) {
                    lastSeekTarget = target
                    runCatching {
                        player.setSeekParameters(
                            if (scrubbing) SeekParameters(150_000L, 150_000L) else SeekParameters.EXACT
                        )
                        player.seekTo(target)
                    }
                    delay(if (scrubbing) 36L else 18L)
                } else {
                    delay(16L)
                }
            }
        }
    }

    if (exoPlayer != null) {
        PlayerSurface(
            player = exoPlayer,
            surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
            modifier = Modifier.fillMaxSize()
        )
    }
}

private fun hitTestCropTarget(
    pos: Offset,
    rect: Rect,
    cornerRadius: Float,
    edgeRadius: Float
): CropDragTarget {
    val dTopLeft = (pos - Offset(rect.left, rect.top)).getDistance()
    val dTopRight = (pos - Offset(rect.right, rect.top)).getDistance()
    val dBottomLeft = (pos - Offset(rect.left, rect.bottom)).getDistance()
    val dBottomRight = (pos - Offset(rect.right, rect.bottom)).getDistance()

    val nearestCorner = listOf(
        CropDragTarget.TOP_LEFT to dTopLeft,
        CropDragTarget.TOP_RIGHT to dTopRight,
        CropDragTarget.BOTTOM_LEFT to dBottomLeft,
        CropDragTarget.BOTTOM_RIGHT to dBottomRight
    ).minByOrNull { it.second }

    if (nearestCorner != null && nearestCorner.second <= cornerRadius) {
        return nearestCorner.first
    }

    val nearLeft = abs(pos.x - rect.left) <= edgeRadius
    val nearRight = abs(pos.x - rect.right) <= edgeRadius
    val nearTop = abs(pos.y - rect.top) <= edgeRadius
    val nearBottom = abs(pos.y - rect.bottom) <= edgeRadius

    val withinX = pos.x in (rect.left - edgeRadius)..(rect.right + edgeRadius)
    val withinY = pos.y in (rect.top - edgeRadius)..(rect.bottom + edgeRadius)

    return when {
        nearLeft && withinY -> CropDragTarget.LEFT_EDGE
        nearRight && withinY -> CropDragTarget.RIGHT_EDGE
        nearTop && withinX -> CropDragTarget.TOP_EDGE
        nearBottom && withinX -> CropDragTarget.BOTTOM_EDGE
        pos.x in rect.left..rect.right && pos.y in rect.top..rect.bottom -> CropDragTarget.CENTER_CONTENT
        else -> CropDragTarget.OUTSIDE_CROP
    }
}

private fun computeResizedCropRect(
    current: NormalizedCropRect,
    target: CropDragTarget,
    dx: Float,
    dy: Float,
    minWFrac: Float,
    minHFrac: Float,
    lockedRatio: Float?,
    sourceRatio: Float
): NormalizedCropRect {
    if (lockedRatio == null) {
        var l = current.left
        var t = current.top
        var r = current.right
        var b = current.bottom

        when (target) {
            CropDragTarget.TOP_LEFT -> {
                l = (l + dx).coerceIn(0f, r - minWFrac)
                t = (t + dy).coerceIn(0f, b - minHFrac)
            }
            CropDragTarget.TOP_RIGHT -> {
                r = (r + dx).coerceIn(l + minWFrac, 1f)
                t = (t + dy).coerceIn(0f, b - minHFrac)
            }
            CropDragTarget.BOTTOM_LEFT -> {
                l = (l + dx).coerceIn(0f, r - minWFrac)
                b = (b + dy).coerceIn(t + minHFrac, 1f)
            }
            CropDragTarget.BOTTOM_RIGHT -> {
                r = (r + dx).coerceIn(l + minWFrac, 1f)
                b = (b + dy).coerceIn(t + minHFrac, 1f)
            }
            CropDragTarget.LEFT_EDGE -> l = (l + dx).coerceIn(0f, r - minWFrac)
            CropDragTarget.RIGHT_EDGE -> r = (r + dx).coerceIn(l + minWFrac, 1f)
            CropDragTarget.TOP_EDGE -> t = (t + dy).coerceIn(0f, b - minHFrac)
            CropDragTarget.BOTTOM_EDGE -> b = (b + dy).coerceIn(t + minHFrac, 1f)
            else -> Unit
        }
        return NormalizedCropRect(l, t, r, b)
    }

    val normRatio = (lockedRatio / sourceRatio).coerceIn(0.05f, 20f)
    val effectiveMinW = maxOf(minWFrac, minHFrac * normRatio)
    val effectiveMinH = effectiveMinW / normRatio

    var l = current.left
    var t = current.top
    var r = current.right
    var b = current.bottom

    when (target) {
        CropDragTarget.BOTTOM_RIGHT -> {
            val deltaW = if (abs(dx) >= abs(dy * normRatio)) dx else dy * normRatio
            val maxW = minOf(1f - l, (1f - t) * normRatio)
            val newW = (r - l + deltaW).coerceIn(effectiveMinW, maxW.coerceAtLeast(effectiveMinW))
            val newH = newW / normRatio
            r = l + newW
            b = t + newH
        }
        CropDragTarget.TOP_LEFT -> {
            val deltaW = if (abs(dx) >= abs(dy * normRatio)) -dx else -dy * normRatio
            val maxW = minOf(r, b * normRatio)
            val newW = (r - l + deltaW).coerceIn(effectiveMinW, maxW.coerceAtLeast(effectiveMinW))
            val newH = newW / normRatio
            l = r - newW
            t = b - newH
        }
        CropDragTarget.TOP_RIGHT -> {
            val deltaW = if (abs(dx) >= abs(dy * normRatio)) dx else -dy * normRatio
            val maxW = minOf(1f - l, b * normRatio)
            val newW = (r - l + deltaW).coerceIn(effectiveMinW, maxW.coerceAtLeast(effectiveMinW))
            val newH = newW / normRatio
            r = l + newW
            t = b - newH
        }
        CropDragTarget.BOTTOM_LEFT -> {
            val deltaW = if (abs(dx) >= abs(dy * normRatio)) -dx else dy * normRatio
            val maxW = minOf(r, (1f - t) * normRatio)
            val newW = (r - l + deltaW).coerceIn(effectiveMinW, maxW.coerceAtLeast(effectiveMinW))
            val newH = newW / normRatio
            l = r - newW
            b = t + newH
        }
        CropDragTarget.RIGHT_EDGE -> {
            val centerY = (t + b) / 2f
            val maxHalfH = minOf(centerY, 1f - centerY)
            val maxW = minOf(1f - l, maxHalfH * 2f * normRatio)
            val newW = (r - l + dx).coerceIn(effectiveMinW, maxW.coerceAtLeast(effectiveMinW))
            val newH = newW / normRatio
            r = l + newW
            t = (centerY - newH / 2f).coerceIn(0f, 1f - newH)
            b = t + newH
        }
        CropDragTarget.LEFT_EDGE -> {
            val centerY = (t + b) / 2f
            val maxHalfH = minOf(centerY, 1f - centerY)
            val maxW = minOf(r, maxHalfH * 2f * normRatio)
            val newW = (r - l - dx).coerceIn(effectiveMinW, maxW.coerceAtLeast(effectiveMinW))
            val newH = newW / normRatio
            l = r - newW
            t = (centerY - newH / 2f).coerceIn(0f, 1f - newH)
            b = t + newH
        }
        CropDragTarget.BOTTOM_EDGE -> {
            val centerX = (l + r) / 2f
            val maxHalfW = minOf(centerX, 1f - centerX)
            val maxH = minOf(1f - t, (maxHalfW * 2f) / normRatio)
            val newH = (b - t + dy).coerceIn(effectiveMinH, maxH.coerceAtLeast(effectiveMinH))
            val newW = newH * normRatio
            b = t + newH
            l = (centerX - newW / 2f).coerceIn(0f, 1f - newW)
            r = l + newW
        }
        CropDragTarget.TOP_EDGE -> {
            val centerX = (l + r) / 2f
            val maxHalfW = minOf(centerX, 1f - centerX)
            val maxH = minOf(b, (maxHalfW * 2f) / normRatio)
            val newH = (b - t - dy).coerceIn(effectiveMinH, maxH.coerceAtLeast(effectiveMinH))
            val newW = newH * normRatio
            t = b - newH
            l = (centerX - newW / 2f).coerceIn(0f, 1f - newW)
            r = l + newW
        }
        else -> Unit
    }

    return NormalizedCropRect(
        left = l.coerceIn(0f, 1f),
        top = t.coerceIn(0f, 1f),
        right = r.coerceIn(0f, 1f),
        bottom = b.coerceIn(0f, 1f)
    )
}
