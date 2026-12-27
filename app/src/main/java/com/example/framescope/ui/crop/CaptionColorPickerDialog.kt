package com.example.framescope.ui.crop

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.framescope.ui.theme.FrameScopeColors
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Custom HSV color wheel + upright equilateral SV triangle + vertical checkerboard alpha slider
 * + top split preview pill (#RRGGBB) + tilted eyedropper pen tool with blue '+' badge.
 * Designed directly from the user's reference image.
 */
@Composable
internal fun CaptionColorPickerDialog(
    initialColorArgb: Int,
    onDismiss: () -> Unit,
    onApply: (Int) -> Unit
) {
    val initialHsv = remember(initialColorArgb) {
        FloatArray(3).also { AndroidColor.colorToHSV(initialColorArgb, it) }
    }
    var hue by remember { mutableFloatStateOf(initialHsv[0]) }
    var sat by remember { mutableFloatStateOf(initialHsv[1]) }
    var value by remember { mutableFloatStateOf(initialHsv[2]) }
    var alpha by remember { mutableFloatStateOf(AndroidColor.alpha(initialColorArgb) / 255f) }
    var showQuickTools by remember { mutableStateOf(false) }

    val pureHueColor = remember(hue) {
        Color(AndroidColor.HSVToColor(255, floatArrayOf(hue, 1f, 1f)))
    }
    val selectedRgbColor = remember(hue, sat, value) {
        Color(AndroidColor.HSVToColor(255, floatArrayOf(hue, sat, value)))
    }
    val selectedArgb = remember(hue, sat, value, alpha) {
        AndroidColor.HSVToColor((alpha * 255f).roundToInt().coerceIn(0, 255), floatArrayOf(hue, sat, value))
    }
    val selectedHex = remember(selectedRgbColor) {
        String.format("#%06X", selectedRgbColor.toArgb() and 0xFFFFFF)
    }

    // Regenerate smooth SV triangle bitmap whenever hue changes
    val triangleBitmap = remember(hue) {
        renderSvTriangleBitmap(sizePx = 220, hue = hue)
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xFF0E121E),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("caption_color_picker_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Top Row: Tilted Eyedropper Pen with blue '+' badge + Center Split Preview Pill
                Box(modifier = Modifier.fillMaxWidth()) {
                    EyedropperAddButton(
                        tintColor = pureHueColor,
                        onClick = { showQuickTools = !showQuickTools },
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .testTag("caption_color_eyedropper_button")
                    )

                    // Top center split circular pill: top = selected color, bottom = #RRGGBB
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(width = 86.dp, height = 74.dp)
                            .clip(RoundedCornerShape(37.dp))
                            .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(37.dp))
                            .clickable { showQuickTools = !showQuickTools }
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .background(Color(selectedArgb))
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(0.88f)
                                .background(Color(0xFF232836)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = selectedHex,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontFeatureSettings = "tnum",
                                    fontSize = 12.5.sp
                                ),
                                color = Color.White,
                                maxLines = 1
                            )
                        }
                    }
                }

                // Expandable quick hex + swatch bar when eyedropper / hex pill is tapped
                if (showQuickTools) {
                    var hexInput by remember(selectedHex) { mutableStateOf(selectedHex) }
                    val quickColors = remember {
                        listOf(
                            0xFF000000.toInt(),
                            0xFFFFFFFF.toInt(),
                            0xFFFF0000.toInt(),
                            0xFFFFEA00.toInt(),
                            0xFF00E676.toInt(),
                            0xFF00B0FF.toInt(),
                            0xFF0000FF.toInt(),
                            0xFFFF00FF.toInt()
                        )
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            quickColors.forEach { argb ->
                                Box(
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .background(Color(argb))
                                        .border(1.dp, Color.White.copy(alpha = 0.45f), CircleShape)
                                        .clickable {
                                            val hsv = FloatArray(3)
                                            AndroidColor.colorToHSV(argb, hsv)
                                            hue = hsv[0]
                                            sat = hsv[1]
                                            value = hsv[2]
                                        }
                                )
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFF1A2030),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                            modifier = Modifier.width(140.dp)
                        ) {
                            BasicTextField(
                                value = hexInput,
                                onValueChange = { raw ->
                                    val filtered = raw.uppercase().filter { it.isDigit() || it in 'A'..'F' || it == '#' }.take(7)
                                    hexInput = filtered
                                    val clean = filtered.removePrefix("#")
                                    if (clean.length == 6) {
                                        runCatching {
                                            val parsed = AndroidColor.parseColor("#$clean")
                                            val hsv = FloatArray(3)
                                            AndroidColor.colorToHSV(parsed, hsv)
                                            hue = hsv[0]
                                            sat = hsv[1]
                                            value = hsv[2]
                                        }
                                    }
                                },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.labelLarge.copy(
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center
                                ),
                                cursorBrush = SolidColor(FrameScopeColors.SelectionBlue),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                            )
                        }
                    }
                }

                // Main Picker Area: Hue Ring + Upright SV Triangle (Left/Center) + Vertical Alpha Bar (Right)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(238.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    HueRingWithSvTriangle(
                        hue = hue,
                        sat = sat,
                        value = value,
                        pureHueColor = pureHueColor,
                        selectedRgbColor = selectedRgbColor,
                        triangleBitmap = triangleBitmap,
                        onHueChanged = { hue = it },
                        onSvChanged = { s, v ->
                            sat = s
                            value = v
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(238.dp)
                    )

                    VerticalAlphaSlider(
                        alpha = alpha,
                        selectedRgbColor = selectedRgbColor,
                        onAlphaChanged = { alpha = it },
                        modifier = Modifier
                            .width(34.dp)
                            .height(228.dp)
                    )
                }

                // Bottom action row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Text("Cancel", color = Color.White.copy(alpha = 0.72f))
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { onApply(selectedArgb) },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = FrameScopeColors.SelectionBlue),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("caption_color_apply_button")
                    ) {
                        Text("Apply", fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun EyedropperAddButton(
    tintColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(62.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(56.dp)) {
            val w = size.width
            val h = size.height

            // Tilted glass dropper pipette behind badge
            rotate(degrees = 42f, pivot = Offset(w * 0.44f, h * 0.56f)) {
                val bodyW = w * 0.24f
                val bodyH = h * 0.46f
                val left = w * 0.32f
                val top = h * 0.42f
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.90f),
                    topLeft = Offset(left, top),
                    size = Size(bodyW, bodyH),
                    cornerRadius = CornerRadius(bodyW * 0.5f, bodyW * 0.5f)
                )
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        listOf(tintColor, Color(0xFF00E5FF))
                    ),
                    topLeft = Offset(left + 2.5f, top + bodyH * 0.25f),
                    size = Size(bodyW - 5f, bodyH * 0.72f - 2f),
                    cornerRadius = CornerRadius(bodyW * 0.42f, bodyW * 0.42f)
                )
                // Dark rubber collar
                drawRoundRect(
                    color = Color(0xFF3A4152),
                    topLeft = Offset(left - bodyW * 0.28f, top - h * 0.08f),
                    size = Size(bodyW * 1.56f, h * 0.14f),
                    cornerRadius = CornerRadius(6f, 6f)
                )
            }

            // Blue circular '+' badge on top right of dropper
            val badgeCenter = Offset(w * 0.56f, h * 0.30f)
            val badgeR = w * 0.26f
            drawCircle(
                color = Color(0xFF1D4DFF),
                radius = badgeR,
                center = badgeCenter
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.28f),
                radius = badgeR,
                center = badgeCenter,
                style = Stroke(width = 1.5f)
            )
            val plusHalf = badgeR * 0.50f
            drawLine(
                color = Color.White,
                start = Offset(badgeCenter.x - plusHalf, badgeCenter.y),
                end = Offset(badgeCenter.x + plusHalf, badgeCenter.y),
                strokeWidth = 4.2f,
                cap = StrokeCap.Round
            )
            drawLine(
                color = Color.White,
                start = Offset(badgeCenter.x, badgeCenter.y - plusHalf),
                end = Offset(badgeCenter.x, badgeCenter.y + plusHalf),
                strokeWidth = 4.2f,
                cap = StrokeCap.Round
            )
        }
    }
}

private enum class WheelDragTarget { NONE, HUE_RING, SV_TRIANGLE }

@Composable
private fun HueRingWithSvTriangle(
    hue: Float,
    sat: Float,
    value: Float,
    pureHueColor: Color,
    selectedRgbColor: Color,
    triangleBitmap: Bitmap,
    onHueChanged: (Float) -> Unit,
    onSvChanged: (Float, Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var dragTarget by remember { mutableStateOf(WheelDragTarget.NONE) }

    val hueSweepBrush = remember {
        // Matches reference orientation: red at right (0°), yellow-green bottom, cyan left, blue/magenta top
        Brush.sweepGradient(
            listOf(
                Color(0xFFFF0000),
                Color(0xFFFFFF00),
                Color(0xFF00FF00),
                Color(0xFF00FFFF),
                Color(0xFF0000FF),
                Color(0xFFFF00FF),
                Color(0xFFFF0000)
            )
        )
    }

    val triImg = remember(triangleBitmap) { triangleBitmap.asImageBitmap() }

    fun handleTouch(pos: Offset, size: Size, decideTarget: Boolean) {
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val outerR = min(size.width, size.height) * 0.48f
        val ringWidth = outerR * 0.21f
        val innerR = outerR - ringWidth
        val triR = innerR * 0.88f

        val dx = pos.x - cx
        val dy = pos.y - cy
        val dist = sqrt(dx * dx + dy * dy)

        if (decideTarget) {
            dragTarget = if (dist >= innerR - 10f) WheelDragTarget.HUE_RING else WheelDragTarget.SV_TRIANGLE
        }

        when (dragTarget) {
            WheelDragTarget.HUE_RING -> {
                val angleDeg = ((atan2(dy, dx) * (180.0 / PI)) + 360.0) % 360.0
                // Sweep gradient goes clockwise from 0°=Red -> 60°=Yellow -> 120°=Green -> 180°=Cyan -> 240°=Blue -> 300°=Magenta
                onHueChanged(angleDeg.toFloat())
            }
            WheelDragTarget.SV_TRIANGLE -> {
                val vWhite = Offset(cx, cy - triR)
                val vBlack = Offset(cx - triR * 0.8660254f, cy + triR * 0.5f)
                val vHue = Offset(cx + triR * 0.8660254f, cy + triR * 0.5f)

                val (wWhite, wBlack, wHue) = pointToBarycentricClamped(pos, vWhite, vBlack, vHue)
                val nextValue = (1f - wBlack).coerceIn(0f, 1f)
                val nextSat = if (nextValue > 0.001f) (wHue / nextValue).coerceIn(0f, 1f) else 0f
                onSvChanged(nextSat, nextValue)
            }
            WheelDragTarget.NONE -> Unit
        }
    }

    Canvas(
        modifier = modifier
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    handleTouch(offset, Size(size.width.toFloat(), size.height.toFloat()), decideTarget = true)
                    dragTarget = WheelDragTarget.NONE
                }
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { start ->
                        handleTouch(start, Size(size.width.toFloat(), size.height.toFloat()), decideTarget = true)
                    },
                    onDragEnd = { dragTarget = WheelDragTarget.NONE },
                    onDragCancel = { dragTarget = WheelDragTarget.NONE },
                    onDrag = { change, _ ->
                        change.consume()
                        handleTouch(change.position, Size(size.width.toFloat(), size.height.toFloat()), decideTarget = false)
                    }
                )
            }
    ) {
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val outerR = min(size.width, size.height) * 0.48f
        val ringWidth = outerR * 0.21f
        val midR = outerR - ringWidth * 0.5f
        val innerR = outerR - ringWidth
        val triR = innerR * 0.88f

        // 1. Outer smooth rainbow Hue Ring
        drawCircle(
            brush = hueSweepBrush,
            radius = midR,
            center = Offset(cx, cy),
            style = Stroke(width = ringWidth)
        )

        // 2. Upright equilateral SV Triangle (top = White, bottom-left = Black, bottom-right = Pure Hue)
        val vWhite = Offset(cx, cy - triR)
        val vBlack = Offset(cx - triR * 0.8660254f, cy + triR * 0.5f)
        val vHue = Offset(cx + triR * 0.8660254f, cy + triR * 0.5f)

        val triPath = Path().apply {
            moveTo(vWhite.x, vWhite.y)
            lineTo(vBlack.x, vBlack.y)
            lineTo(vHue.x, vHue.y)
            close()
        }
        clipPath(triPath) {
            val left = vBlack.x.roundToInt()
            val top = vWhite.y.roundToInt()
            val dstW = (vHue.x - vBlack.x).roundToInt().coerceAtLeast(1)
            val dstH = (vBlack.y - vWhite.y).roundToInt().coerceAtLeast(1)
            drawImage(
                image = triImg,
                dstOffset = IntOffset(left, top),
                dstSize = IntSize(dstW, dstH)
            )
        }
        drawPath(
            path = triPath,
            color = Color.White.copy(alpha = 0.85f),
            style = Stroke(width = 2.2f)
        )

        // 3. Hue Ring Thumb
        val hueRad = hue * (PI / 180.0)
        val hueThumbCenter = Offset(
            x = cx + (midR * cos(hueRad)).toFloat(),
            y = cy + (midR * sin(hueRad)).toFloat()
        )
        drawCircle(color = pureHueColor, radius = ringWidth * 0.62f, center = hueThumbCenter)
        drawCircle(color = Color.White, radius = ringWidth * 0.62f, center = hueThumbCenter, style = Stroke(width = 3.5f))

        // 4. SV Triangle Thumb mapped cleanly from (sat, value) to barycentric weights
        val wHue = value * sat
        val wWhite = value * (1f - sat)
        val wBlack = 1f - value
        val svThumbCenter = Offset(
            x = wWhite * vWhite.x + wBlack * vBlack.x + wHue * vHue.x,
            y = wWhite * vWhite.y + wBlack * vBlack.y + wHue * vHue.y
        )
        drawCircle(color = selectedRgbColor, radius = 13.dp.toPx(), center = svThumbCenter)
        drawCircle(color = Color.White, radius = 13.dp.toPx(), center = svThumbCenter, style = Stroke(width = 3.2f))
    }
}

@Composable
private fun VerticalAlphaSlider(
    alpha: Float,
    selectedRgbColor: Color,
    onAlphaChanged: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    fun updateFromY(y: Float, height: Float) {
        val next = (1f - (y / height.coerceAtLeast(1f))).coerceIn(0f, 1f)
        onAlphaChanged(next)
    }

    Canvas(
        modifier = modifier
            .pointerInput(Unit) {
                detectTapGestures { pos ->
                    updateFromY(pos.y, size.height.toFloat())
                }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    change.consume()
                    updateFromY(change.position.y, size.height.toFloat())
                }
            }
    ) {
        val r = size.width * 0.5f
        val trackPath = Path().apply {
            addRoundRect(
                androidx.compose.ui.geometry.RoundRect(
                    left = 0f,
                    top = 0f,
                    right = size.width,
                    bottom = size.height,
                    cornerRadius = CornerRadius(r, r)
                )
            )
        }
        clipPath(trackPath) {
            // Checkerboard background
            val cell = size.width * 0.34f
            val rows = (size.height / cell).toInt() + 1
            val cols = (size.width / cell).toInt() + 1
            for (row in 0 until rows) {
                for (col in 0 until cols) {
                    drawRect(
                        color = if ((row + col) % 2 == 0) Color(0xFFDEE4EE) else Color(0xFFB5BDC9),
                        topLeft = Offset(col * cell, row * cell),
                        size = Size(cell, cell)
                    )
                }
            }
            // Top opaque -> Bottom transparent gradient
            drawRect(
                brush = Brush.verticalGradient(
                    listOf(
                        selectedRgbColor.copy(alpha = 1f),
                        selectedRgbColor.copy(alpha = 0f)
                    )
                ),
                size = size
            )
        }
        drawPath(
            path = trackPath,
            color = Color.White.copy(alpha = 0.55f),
            style = Stroke(width = 1.5f)
        )

        val thumbY = ((1f - alpha.coerceIn(0f, 1f)) * (size.height - size.width)) + r
        val thumbCenter = Offset(r, thumbY)
        drawCircle(color = selectedRgbColor.copy(alpha = alpha.coerceIn(0.15f, 1f)), radius = r * 0.86f, center = thumbCenter)
        drawCircle(color = Color.White, radius = r * 0.86f, center = thumbCenter, style = Stroke(width = 3.2f))
    }
}

private fun renderSvTriangleBitmap(sizePx: Int, hue: Float): Bitmap {
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val hueRgb = AndroidColor.HSVToColor(255, floatArrayOf(hue, 1f, 1f))
    val hR = AndroidColor.red(hueRgb)
    val hG = AndroidColor.green(hueRgb)
    val hB = AndroidColor.blue(hueRgb)
    val pixels = IntArray(sizePx * sizePx)

    val denom = (sizePx - 1).coerceAtLeast(1).toFloat()
    for (y in 0 until sizePx) {
        val tY = y / denom // 0 at top (white), 1 at bottom (black -> pure hue)
        for (x in 0 until sizePx) {
            val tX = x / denom
            val wWhite = (1f - tY).coerceIn(0f, 1f)
            val span = tY.coerceAtLeast(0.0001f)
            val xLocal = ((tX - 0.5f * (1f - tY)) / span).coerceIn(0f, 1f)
            val wHue = (tY * xLocal).coerceIn(0f, 1f)

            val r = (wWhite * 255f + wHue * hR).roundToInt().coerceIn(0, 255)
            val g = (wWhite * 255f + wHue * hG).roundToInt().coerceIn(0, 255)
            val b = (wWhite * 255f + wHue * hB).roundToInt().coerceIn(0, 255)
            pixels[y * sizePx + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
    bmp.setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
    return bmp
}

private fun pointToBarycentricClamped(
    p: Offset,
    a: Offset,
    b: Offset,
    c: Offset
): Triple<Float, Float, Float> {
    val v0x = b.x - a.x; val v0y = b.y - a.y
    val v1x = c.x - a.x; val v1y = c.y - a.y
    val v2x = p.x - a.x; val v2y = p.y - a.y
    val d00 = v0x * v0x + v0y * v0y
    val d01 = v0x * v1x + v0y * v1y
    val d11 = v1x * v1x + v1y * v1y
    val d20 = v2x * v0x + v2y * v0y
    val d21 = v2x * v1x + v2y * v1y
    val denom = (d00 * d11 - d01 * d01).let { if (kotlin.math.abs(it) < 1e-5f) 1e-5f else it }
    var wB = (d11 * d20 - d01 * d21) / denom
    var wC = (d00 * d21 - d01 * d20) / denom
    var wA = 1f - wB - wC

    // Clamp cleanly onto triangle boundary
    wA = max(0f, wA)
    wB = max(0f, wB)
    wC = max(0f, wC)
    val sum = (wA + wB + wC).coerceAtLeast(1e-5f)
    return Triple(wA / sum, wB / sum, wC / sum)
}
