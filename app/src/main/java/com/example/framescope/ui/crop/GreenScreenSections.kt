package com.example.framescope.ui.crop

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.framescope.greenscreen.GreenScreenBlendMode
import com.example.framescope.greenscreen.GreenScreenConfig
import com.example.framescope.ui.components.NeumorphicGlassCard
import com.example.framescope.ui.theme.FrameScopeColors
import kotlin.math.roundToInt

/**
 * Blend Mode selector card matching the Green Screen Convert layout:
 * 2-column grid of Darken / Multiply, Screen / Lighten, Difference + BG badge,
 * and Selected Mode summary line below.
 */
@Composable
internal fun GreenScreenBlendModeSection(
    config: GreenScreenConfig,
    onSelectMode: (GreenScreenBlendMode) -> Unit
) {
    val activeMode = config.mode

    NeumorphicGlassCard(
        modifier = Modifier.testTag("green_screen_blend_mode_section"),
        cornerRadius = 18.dp,
        elevation = 5.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Blend Mode",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp
                    ),
                    color = FrameScopeColors.TextPrimary
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = FrameScopeColors.ReadyGreenBg,
                    border = BorderStroke(1.dp, FrameScopeColors.ReadyGreen.copy(alpha = 0.55f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF00FF00))
                                .border(0.75.dp, Color.Black.copy(alpha = 0.35f), CircleShape)
                        )
                        Text(
                            text = "#00FF00",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Default,
                                fontFeatureSettings = "tnum",
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.5.sp
                            ),
                            color = FrameScopeColors.ReadyGreen
                        )
                    }
                }
            }

            // Row 1: Darken | Multiply
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                BlendModeTile(
                    mode = GreenScreenBlendMode.DARKEN,
                    selected = activeMode == GreenScreenBlendMode.DARKEN,
                    onClick = { onSelectMode(GreenScreenBlendMode.DARKEN) },
                    modifier = Modifier.weight(1f)
                )
                BlendModeTile(
                    mode = GreenScreenBlendMode.MULTIPLY,
                    selected = activeMode == GreenScreenBlendMode.MULTIPLY,
                    onClick = { onSelectMode(GreenScreenBlendMode.MULTIPLY) },
                    modifier = Modifier.weight(1f)
                )
            }

            // Row 2: Screen | Lighten
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                BlendModeTile(
                    mode = GreenScreenBlendMode.SCREEN,
                    selected = activeMode == GreenScreenBlendMode.SCREEN,
                    onClick = { onSelectMode(GreenScreenBlendMode.SCREEN) },
                    modifier = Modifier.weight(1f)
                )
                BlendModeTile(
                    mode = GreenScreenBlendMode.LIGHTEN,
                    selected = activeMode == GreenScreenBlendMode.LIGHTEN,
                    onClick = { onSelectMode(GreenScreenBlendMode.LIGHTEN) },
                    modifier = Modifier.weight(1f)
                )
            }

            // Row 3: Difference | Empty/Ref info card matching reference layout
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BlendModeTile(
                    mode = GreenScreenBlendMode.DIFFERENCE,
                    selected = activeMode == GreenScreenBlendMode.DIFFERENCE,
                    onClick = { onSelectMode(GreenScreenBlendMode.DIFFERENCE) },
                    modifier = Modifier.weight(1f)
                )
                if (activeMode == GreenScreenBlendMode.DIFFERENCE) {
                    val refColor = Color(
                        red = config.refR.coerceIn(0f, 1f),
                        green = config.refG.coerceIn(0f, 1f),
                        blue = config.refB.coerceIn(0f, 1f)
                    )
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = FrameScopeColors.InnerSurface,
                        border = BorderStroke(1.dp, FrameScopeColors.BorderSubtle),
                        modifier = Modifier.weight(1f)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(refColor)
                                    .border(1.dp, FrameScopeColors.BorderSubtle, RoundedCornerShape(5.dp))
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Auto BG Ref",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 11.5.sp
                                    ),
                                    color = FrameScopeColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "RGB locked",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                    color = FrameScopeColors.TextSecondary,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Selected Mode: ${activeMode.label}",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.5.sp
                    ),
                    color = FrameScopeColors.TextPrimary
                )
                Text(
                    text = activeMode.description,
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.5.sp),
                    color = FrameScopeColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun BlendModeTile(
    mode: GreenScreenBlendMode,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(14.dp)
    val bgColor by animateColorAsState(
        targetValue = if (selected) FrameScopeColors.ReadyGreenBg else FrameScopeColors.InnerSurface,
        label = "gs_mode_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) FrameScopeColors.ReadyGreen else FrameScopeColors.BorderSubtle,
        label = "gs_mode_border"
    )

    Surface(
        shape = shape,
        color = bgColor,
        border = BorderStroke(if (selected) 1.75.dp else 1.dp, borderColor),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(shape)
            .clickable(onClick = onClick)
            .testTag("gs_mode_${mode.name.lowercase()}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 15.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = mode.label,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                ),
                color = FrameScopeColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (selected) {
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.Outlined.CheckCircle,
                    contentDescription = "${mode.label} selected",
                    tint = FrameScopeColors.ReadyGreen,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

/**
 * Six mask refinement controls for clean boundaries, original RGB preservation,
 * and minimal spill/flicker across images and video frames.
 */
@Composable
internal fun GreenScreenRefinementSection(
    config: GreenScreenConfig,
    onGestureStart: () -> Unit,
    onGestureEnd: () -> Unit,
    onThresholdChange: (Float) -> Unit,
    onMaskStrengthChange: (Float) -> Unit,
    onEdgeRefinementChange: (Float) -> Unit,
    onEdgeSmoothnessChange: (Float) -> Unit,
    onFeatherChange: (Float) -> Unit,
    onSpillSuppressionChange: (Float) -> Unit,
    onReset: () -> Unit
) {
    NeumorphicGlassCard(
        modifier = Modifier.testTag("green_screen_refinement_section"),
        cornerRadius = 18.dp,
        elevation = 5.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = null,
                        tint = FrameScopeColors.ReadyGreen,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Mask Refinement",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.5.sp
                        ),
                        color = FrameScopeColors.TextPrimary
                    )
                }
                TextButton(
                    onClick = onReset,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("gs_reset_refinements_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        tint = FrameScopeColors.SelectionBlue,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Reset",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = FrameScopeColors.SelectionBlue
                    )
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            RefinementSliderRow(
                label = "Threshold",
                value = config.threshold,
                testTag = "gs_slider_threshold",
                onValueChange = {
                    onGestureStart()
                    onThresholdChange(it)
                },
                onValueChangeFinished = onGestureEnd
            )
            RefinementSliderRow(
                label = "Mask Strength",
                value = config.maskStrength,
                testTag = "gs_slider_mask_strength",
                onValueChange = {
                    onGestureStart()
                    onMaskStrengthChange(it)
                },
                onValueChangeFinished = onGestureEnd
            )
            RefinementSliderRow(
                label = "Edge Refinement",
                value = config.edgeRefinement,
                testTag = "gs_slider_edge_refinement",
                onValueChange = {
                    onGestureStart()
                    onEdgeRefinementChange(it)
                },
                onValueChangeFinished = onGestureEnd
            )
            RefinementSliderRow(
                label = "Edge Smoothness",
                value = config.edgeSmoothness,
                testTag = "gs_slider_edge_smoothness",
                onValueChange = {
                    onGestureStart()
                    onEdgeSmoothnessChange(it)
                },
                onValueChangeFinished = onGestureEnd
            )
            RefinementSliderRow(
                label = "Feather",
                value = config.feather,
                testTag = "gs_slider_feather",
                onValueChange = {
                    onGestureStart()
                    onFeatherChange(it)
                },
                onValueChangeFinished = onGestureEnd
            )
            RefinementSliderRow(
                label = "Spill Suppression",
                value = config.spillSuppression,
                testTag = "gs_slider_spill_suppression",
                onValueChange = {
                    onGestureStart()
                    onSpillSuppressionChange(it)
                },
                onValueChangeFinished = onGestureEnd
            )
        }
    }
}

@Composable
private fun RefinementSliderRow(
    label: String,
    value: Float,
    testTag: String,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit
) {
    val pct = (value.coerceIn(0f, 1f) * 100f).roundToInt()
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.5.sp
                ),
                color = FrameScopeColors.TextPrimary
            )
            Text(
                text = "$pct%",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = FontFamily.Default,
                    fontFeatureSettings = "tnum",
                    fontWeight = FontWeight.Bold
                ),
                color = FrameScopeColors.ReadyGreen
            )
        }
        Slider(
            value = value.coerceIn(0f, 1f),
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = 0f..1f,
            colors = SliderDefaults.colors(
                thumbColor = FrameScopeColors.ReadyGreen,
                activeTrackColor = FrameScopeColors.ReadyGreen,
                inactiveTrackColor = FrameScopeColors.InsetTrack
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(32.dp)
                .testTag(testTag)
        )
    }
}
