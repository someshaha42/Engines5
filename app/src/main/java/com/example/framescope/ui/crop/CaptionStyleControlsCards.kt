package com.example.framescope.ui.crop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EmojiEmotions
import androidx.compose.material.icons.rounded.FontDownload
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.framescope.caption.CaptionConfig
import com.example.framescope.caption.CaptionFontInfo
import com.example.framescope.caption.CaptionFontSnapshot
import com.example.framescope.ui.components.NeumorphicGlassCard
import com.example.framescope.ui.theme.FrameScopeColors

private enum class ColorPickerTarget { NONE, STROKE, SHADOW }

/**
 * Stroke, Shadow & Shadow Position card placed directly below Animation Style.
 * - Stroke slider + clickable color box opening the custom HSV color wheel picker
 * - Shadow slider + clickable color box opening the custom HSV color wheel picker
 * - 2D Position pad controlling shadow offset (default exact center 0, 0)
 */
@Composable
internal fun StrokeShadowPositionCard(
    config: CaptionConfig,
    isPositionExpanded: Boolean,
    onPositionExpandedChange: (Boolean) -> Unit,
    onStrokeWidthChange: (Float) -> Unit,
    onStrokeColorChange: (Int) -> Unit,
    onShadowStrengthChange: (Float) -> Unit,
    onShadowColorChange: (Int) -> Unit,
    onShadowOffsetChange: (Float, Float) -> Unit,
    onResetShadowOffset: () -> Unit,
    onCommitStyleEdit: () -> Unit,
    positionModifier: Modifier = Modifier
) {
    var pickerTarget by remember { mutableStateOf(ColorPickerTarget.NONE) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (isPositionExpanded) 180f else 0f,
        label = "position_chevron_rotation"
    )

    when (pickerTarget) {
        ColorPickerTarget.STROKE -> {
            CaptionColorPickerDialog(
                initialColorArgb = config.strokeColorArgb,
                onDismiss = { pickerTarget = ColorPickerTarget.NONE },
                onApply = { argb ->
                    onStrokeColorChange(argb)
                    onCommitStyleEdit()
                    pickerTarget = ColorPickerTarget.NONE
                }
            )
        }
        ColorPickerTarget.SHADOW -> {
            CaptionColorPickerDialog(
                initialColorArgb = config.shadowColorArgb,
                onDismiss = { pickerTarget = ColorPickerTarget.NONE },
                onApply = { argb ->
                    onShadowColorChange(argb)
                    onCommitStyleEdit()
                    pickerTarget = ColorPickerTarget.NONE
                }
            )
        }
        ColorPickerTarget.NONE -> Unit
    }

    NeumorphicGlassCard(
        cornerRadius = 18.dp,
        elevation = 5.dp,
        modifier = Modifier.testTag("caption_stroke_shadow_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 1. Stroke row with slider + right-side color swatch box
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Stroke",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = FrameScopeColors.TextPrimary
                )
                Text(
                    text = "${config.strokeWidth.toInt()}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = FrameScopeColors.SelectionBlue
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Slider(
                    value = config.strokeWidth.coerceIn(0f, 100f),
                    onValueChange = {
                        if (isPositionExpanded) onPositionExpandedChange(false)
                        onStrokeWidthChange(it)
                    },
                    onValueChangeFinished = onCommitStyleEdit,
                    valueRange = 0f..100f,
                    colors = SliderDefaults.colors(
                        thumbColor = FrameScopeColors.SelectionBlue,
                        activeTrackColor = FrameScopeColors.SelectionBlue,
                        inactiveTrackColor = FrameScopeColors.InsetTrack
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("caption_stroke_slider")
                )
                ColorSwatchButton(
                    colorArgb = config.strokeColorArgb,
                    contentDescription = "Stroke color",
                    testTag = "caption_stroke_color_box",
                    onClick = {
                        if (isPositionExpanded) onPositionExpandedChange(false)
                        pickerTarget = ColorPickerTarget.STROKE
                    }
                )
            }

            HorizontalDivider(color = FrameScopeColors.BorderSubtle.copy(alpha = 0.6f))

            // 2. Shadow row with slider + right-side color swatch box
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Shadow",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = FrameScopeColors.TextPrimary
                )
                Text(
                    text = "${config.shadowStrength.toInt()}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = FrameScopeColors.SelectionBlue
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Slider(
                    value = config.shadowStrength.coerceIn(0f, 100f),
                    onValueChange = {
                        if (isPositionExpanded) onPositionExpandedChange(false)
                        onShadowStrengthChange(it)
                    },
                    onValueChangeFinished = onCommitStyleEdit,
                    valueRange = 0f..100f,
                    colors = SliderDefaults.colors(
                        thumbColor = FrameScopeColors.SelectionBlue,
                        activeTrackColor = FrameScopeColors.SelectionBlue,
                        inactiveTrackColor = FrameScopeColors.InsetTrack
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("caption_shadow_slider")
                )
                ColorSwatchButton(
                    colorArgb = config.shadowColorArgb,
                    contentDescription = "Shadow color",
                    testTag = "caption_shadow_color_box",
                    onClick = {
                        if (isPositionExpanded) onPositionExpandedChange(false)
                        pickerTarget = ColorPickerTarget.SHADOW
                    }
                )
            }

            HorizontalDivider(color = FrameScopeColors.BorderSubtle.copy(alpha = 0.6f))

            // 3. Collapsible Shadow Position 2D Pad (always starts minimized to prevent accidental touch)
            Column(modifier = positionModifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onPositionExpandedChange(!isPositionExpanded) }
                        .padding(vertical = 2.dp)
                        .testTag("caption_shadow_position_toggle"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Position",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = FrameScopeColors.TextPrimary
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (isPositionExpanded && (config.shadowOffsetX != 0f || config.shadowOffsetY != 0f)) {
                            IconButton(
                                onClick = {
                                    onResetShadowOffset()
                                    onCommitStyleEdit()
                                },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("caption_shadow_position_reset")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.RestartAlt,
                                    contentDescription = "Reset shadow position",
                                    tint = FrameScopeColors.SelectionBlue,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .size(48.dp)
                                .testTag("caption_shadow_position_arrow"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = if (isPositionExpanded) "Collapse position controls" else "Expand position controls",
                                tint = if (isPositionExpanded) FrameScopeColors.SelectionBlue else FrameScopeColors.TextSecondary,
                                modifier = Modifier
                                    .size(24.dp)
                                    .rotate(chevronRotation)
                            )
                        }
                    }
                }
                AnimatedVisibility(
                    visible = isPositionExpanded,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    ShadowPositionPad(
                        offsetX = config.shadowOffsetX,
                        offsetY = config.shadowOffsetY,
                        onChange = onShadowOffsetChange,
                        onFinished = onCommitStyleEdit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .height(104.dp)
                            .testTag("caption_shadow_position_pad")
                    )
                }
            }
        }
    }
}

@Composable
internal fun ColorSwatchButton(
    colorArgb: Int,
    contentDescription: String,
    testTag: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .size(48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(Color(colorArgb))
                .border(1.5.dp, Color.White.copy(alpha = 0.72f), RoundedCornerShape(9.dp))
        )
    }
}

@Composable
private fun ShadowPositionPad(
    offsetX: Float,
    offsetY: Float,
    onChange: (Float, Float) -> Unit,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    fun mapPos(pos: Offset, w: Float, h: Float) {
        val nx = ((pos.x / w.coerceAtLeast(1f)) * 2f - 1f).coerceIn(-1f, 1f)
        val ny = ((pos.y / h.coerceAtLeast(1f)) * 2f - 1f).coerceIn(-1f, 1f)
        onChange(nx, ny)
    }

    val guideColor = FrameScopeColors.BorderSubtle.copy(alpha = 0.85f)
    val selectionColor = FrameScopeColors.SelectionBlue

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(FrameScopeColors.InnerSurface)
            .border(1.dp, FrameScopeColors.BorderSubtle, RoundedCornerShape(14.dp))
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    mapPos(offset, size.width.toFloat(), size.height.toFloat())
                    onFinished()
                }
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragEnd = { onFinished() },
                    onDragCancel = { onFinished() },
                    onDrag = { change, _ ->
                        change.consume()
                        mapPos(change.position, size.width.toFloat(), size.height.toFloat())
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            drawLine(guideColor, Offset(cx, 12f), Offset(cx, size.height - 12f), strokeWidth = 1.5f)
            drawLine(guideColor, Offset(12f, cy), Offset(size.width - 12f, cy), strokeWidth = 1.5f)
            drawCircle(color = guideColor, radius = 4.dp.toPx(), center = Offset(cx, cy))

            val px = ((offsetX.coerceIn(-1f, 1f) + 1f) * 0.5f) * size.width
            val py = ((offsetY.coerceIn(-1f, 1f) + 1f) * 0.5f) * size.height
            drawLine(
                color = selectionColor.copy(alpha = 0.55f),
                start = Offset(cx, cy),
                end = Offset(px, py),
                strokeWidth = 2.dp.toPx()
            )
            drawCircle(
                color = selectionColor,
                radius = 9.dp.toPx(),
                center = Offset(px, py)
            )
            drawCircle(
                color = Color.White,
                radius = 9.dp.toPx(),
                center = Offset(px, py),
                style = Stroke(width = 2.2.dp.toPx())
            )
        }
    }
}

/**
 * Side-by-side "Choose Font" and "Choose Emoji" card with NO headline/title.
 * - First tap (when none imported yet) opens file picker directly.
 * - Subsequent taps (when >= 1 imported) open a vertical selection list with "+ New" on top.
 */
@Composable
internal fun CaptionFontEmojiCard(
    snapshot: CaptionFontSnapshot,
    onPickNewFont: () -> Unit,
    onSelectFont: (String?) -> Unit,
    onRemoveFont: (String) -> Unit,
    onPickNewEmoji: () -> Unit,
    onSelectEmoji: (String?) -> Unit,
    onRemoveEmoji: (String) -> Unit
) {
    var openPickerForEmoji by remember { mutableStateOf<Boolean?>(null) }

    openPickerForEmoji?.let { isEmoji ->
        val items = if (isEmoji) snapshot.emojiFonts else snapshot.fonts
        val selectedId = if (isEmoji) snapshot.selectedEmojiFontId else snapshot.selectedFontId
        FontSelectionVerticalDialog(
            isEmoji = isEmoji,
            items = items,
            selectedId = selectedId,
            onDismiss = { openPickerForEmoji = null },
            onAddNew = {
                openPickerForEmoji = null
                if (isEmoji) onPickNewEmoji() else onPickNewFont()
            },
            onSelect = { id ->
                if (isEmoji) onSelectEmoji(id) else onSelectFont(id)
                openPickerForEmoji = null
            },
            onRemove = { id ->
                if (isEmoji) onRemoveEmoji(id) else onRemoveFont(id)
            }
        )
    }

    NeumorphicGlassCard(
        cornerRadius = 18.dp,
        elevation = 5.dp,
        modifier = Modifier.testTag("caption_font_emoji_card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (snapshot.selectedFont != null) FrameScopeColors.SelectionBlue else FrameScopeColors.InnerSurface,
                border = BorderStroke(
                    1.dp,
                    if (snapshot.selectedFont != null) FrameScopeColors.SelectionBlue else FrameScopeColors.BorderSubtle
                ),
                modifier = Modifier
                    .weight(1f)
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable {
                        if (snapshot.fonts.isEmpty()) onPickNewFont()
                        else openPickerForEmoji = false
                    }
                    .testTag("caption_choose_font_button")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FontDownload,
                        contentDescription = null,
                        tint = if (snapshot.selectedFont != null) Color.White else FrameScopeColors.SelectionBlue,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = snapshot.selectedFont?.displayName ?: "Choose Font",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = if (snapshot.selectedFont != null) Color.White else FrameScopeColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (snapshot.selectedEmojiFont != null) FrameScopeColors.SelectionBlue else FrameScopeColors.InnerSurface,
                border = BorderStroke(
                    1.dp,
                    if (snapshot.selectedEmojiFont != null) FrameScopeColors.SelectionBlue else FrameScopeColors.BorderSubtle
                ),
                modifier = Modifier
                    .weight(1f)
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable {
                        if (snapshot.emojiFonts.isEmpty()) onPickNewEmoji()
                        else openPickerForEmoji = true
                    }
                    .testTag("caption_choose_emoji_button")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.EmojiEmotions,
                        contentDescription = null,
                        tint = if (snapshot.selectedEmojiFont != null) Color.White else FrameScopeColors.SelectionBlue,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = snapshot.selectedEmojiFont?.displayName ?: "Choose Emoji",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = if (snapshot.selectedEmojiFont != null) Color.White else FrameScopeColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun FontSelectionVerticalDialog(
    isEmoji: Boolean,
    items: List<CaptionFontInfo>,
    selectedId: String?,
    onDismiss: () -> Unit,
    onAddNew: () -> Unit,
    onSelect: (String?) -> Unit,
    onRemove: (String) -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = FrameScopeColors.BackgroundSecondary,
            border = BorderStroke(1.dp, FrameScopeColors.BorderSubtle),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // "+ New" row directly at the top
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = FrameScopeColors.SelectionBlue,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onAddNew)
                        .testTag(if (isEmoji) "caption_add_new_emoji_button" else "caption_add_new_font_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Add new",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "New",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = Color.White
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // Default option (system font / keyboard emoji)
                    SelectableFontRow(
                        label = if (isEmoji) "Default (Phone Emoji)" else "Default",
                        selected = selectedId == null,
                        onClick = { onSelect(null) },
                        onRemove = null
                    )

                    items.forEach { item ->
                        SelectableFontRow(
                            label = item.displayName,
                            selected = item.id == selectedId,
                            onClick = { onSelect(item.id) },
                            onRemove = { onRemove(item.id) }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = onDismiss,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Text("Close", color = FrameScopeColors.TextSecondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectableFontRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    onRemove: (() -> Unit)?
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) FrameScopeColors.SelectionBlueTint else FrameScopeColors.InnerSurface,
        border = BorderStroke(
            1.dp,
            if (selected) FrameScopeColors.SelectionBlue else FrameScopeColors.BorderSubtle
        ),
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = if (onRemove != null) 4.dp else 12.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "Selected",
                    tint = FrameScopeColors.SelectionBlue,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                ),
                color = FrameScopeColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (onRemove != null) {
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Remove",
                        tint = FrameScopeColors.SpecRedText,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}
