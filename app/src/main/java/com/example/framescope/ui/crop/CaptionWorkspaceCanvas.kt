package com.example.framescope.ui.crop

import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import com.example.framescope.caption.CaptionCanvasRenderer
import com.example.framescope.caption.CaptionConfig
import com.example.framescope.caption.CaptionSegment
import com.example.framescope.crop.ImportedMediaInfo
import com.example.framescope.ui.theme.FrameScopeColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * Interactive free-aspect video + solid #00FF00 green screen caption preview canvas.
 * Supports direct touch-drag repositioning and pinch-to-zoom of the animated caption overlay.
 */
@OptIn(UnstableApi::class)
@Composable
fun CaptionWorkspaceCanvas(
    media: ImportedMediaInfo,
    segments: List<CaptionSegment>,
    config: CaptionConfig,
    isGreenScreenPreviewMode: Boolean,
    overlayOpacity: Float,
    isVideoPlaying: Boolean,
    videoVolume: Float,
    currentPositionMs: Long,
    seekRequestMs: Long?,
    maxWorkspaceHeightDp: Dp,
    maxWorkspaceWidthDp: Dp,
    onPositionChanged: (Long) -> Unit,
    onSeekHandled: () -> Unit,
    onPlaybackEnded: () -> Unit,
    onTransformGestureStart: () -> Unit,
    onTransformChanged: (Float, Float, Float) -> Unit,
    onTransformGestureEnd: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val player = remember(media.uri) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(media.uri))
            repeatMode = Player.REPEAT_MODE_OFF
            volume = videoVolume.coerceIn(0f, 1f)
            prepare()
        }
    }

    var livePosMs by remember { mutableLongStateOf(currentPositionMs) }
    val latestOnPosition by rememberUpdatedState(onPositionChanged)
    val latestOnEnded by rememberUpdatedState(onPlaybackEnded)
    val latestTransform by rememberUpdatedState(config.transform)

    LaunchedEffect(player, isVideoPlaying) {
        player.playWhenReady = isVideoPlaying
    }

    LaunchedEffect(player, videoVolume) {
        player.volume = videoVolume.coerceIn(0f, 1f)
    }

    LaunchedEffect(player, seekRequestMs) {
        if (seekRequestMs != null) {
            player.seekTo(seekRequestMs.coerceAtLeast(0L))
            livePosMs = seekRequestMs.coerceAtLeast(0L)
            onSeekHandled()
        }
    }

    LaunchedEffect(currentPositionMs, isVideoPlaying) {
        if (!isVideoPlaying) {
            livePosMs = currentPositionMs
        }
    }

    LaunchedEffect(player, isVideoPlaying) {
        while (isActive && isVideoPlaying) {
            val pos = player.currentPosition.coerceAtLeast(0L)
            livePosMs = pos
            latestOnPosition(pos)
            if (player.playbackState == Player.STATE_ENDED) {
                latestOnEnded()
                break
            }
            delay(33L) // ~30 fps smooth animation sync
        }
    }

    DisposableEffect(player, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                player.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            player.release()
        }
    }

    val srcAspect = (media.displayWidth.toFloat() / media.displayHeight.toFloat().coerceAtLeast(1f))
        .coerceIn(0.4f, 2.4f)
    val widthFromH = maxWorkspaceHeightDp * srcAspect
    val maxW = (maxWorkspaceWidthDp - 24.dp).coerceAtLeast(140.dp)
    val canvasW = minOf(maxW, widthFromH).coerceAtLeast(120.dp)
    val canvasH = (canvasW / srcAspect).coerceAtLeast(120.dp)

    Box(
        modifier = Modifier
            .size(canvasW, canvasH)
            .clip(RoundedCornerShape(14.dp))
            .background(if (isGreenScreenPreviewMode) Color(0xFF00FF00) else Color.Black)
            .border(
                width = 1.75.dp,
                color = if (isGreenScreenPreviewMode) FrameScopeColors.ReadyGreen else FrameScopeColors.SelectionBlue,
                shape = RoundedCornerShape(14.dp)
            )
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val firstDown = awaitPointerEvent().changes.firstOrNull { it.pressed } ?: continue
                        var started = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.any { it.pressed }
                            if (!pressed) {
                                if (started) onTransformGestureEnd()
                                break
                            }
                            if (event.changes.size >= 1) {
                                val pan = event.calculatePan()
                                val zoom = event.calculateZoom()
                                if (pan != androidx.compose.ui.geometry.Offset.Zero || kotlin.math.abs(zoom - 1f) > 0.002f) {
                                    if (!started) {
                                        onTransformGestureStart()
                                        started = true
                                    }
                                    val t = latestTransform
                                    val dx = pan.x / size.width.toFloat().coerceAtLeast(1f)
                                    val dy = pan.y / size.height.toFloat().coerceAtLeast(1f)
                                    onTransformChanged(
                                        t.offsetX + dx,
                                        t.offsetY + dy,
                                        t.scale * zoom
                                    )
                                    event.changes.forEach { it.consume() }
                                }
                            }
                        }
                        firstDown.consume()
                    }
                }
            }
            .testTag("caption_preview_canvas"),
        contentAlignment = Alignment.Center
    ) {
        // Underlying video playback (hidden in solid #00FF00 green screen preview mode)
        PlayerSurface(
            player = player,
            surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
            modifier = Modifier
                .fillMaxSize()
                .alpha(if (isGreenScreenPreviewMode) 0f else overlayOpacity.coerceIn(0f, 1f))
        )

        // Exact WYSIWYG animated caption canvas shared with Green Screen MP4 export
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawIntoCanvas { canvas ->
                CaptionCanvasRenderer.drawFrame(
                    canvas = canvas.nativeCanvas,
                    width = size.width.toInt().coerceAtLeast(1),
                    height = size.height.toInt().coerceAtLeast(1),
                    segments = segments,
                    positionMs = livePosMs,
                    config = config,
                    fillSolidGreenBackground = isGreenScreenPreviewMode,
                    drawBoundsGuide = true
                )
            }
        }

        // Top-left preview status pill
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
                        .background(if (isGreenScreenPreviewMode) Color(0xFF00FF00) else FrameScopeColors.SelectionBlue)
                )
                Text(
                    text = if (isGreenScreenPreviewMode) {
                        "Solid #00FF00 • ${config.animationStyle.label}"
                    } else {
                        "Video • ${config.animationStyle.label}"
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

        // Bottom-start gesture hint
        if (segments.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color(0xBD101622),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 16.dp)
            ) {
                Text(
                    text = "Run Speech Recognition or Import SRT to preview captions",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                )
            }
        }

        // Bottom-end timestamp pill
        if (media.durationMs > 0L) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color(0xBD101622),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
            ) {
                Text(
                    text = "${formatTimelineMs(livePosMs)} / ${formatTimelineMs(media.durationMs)}",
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
}
