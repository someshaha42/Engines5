package com.example.framescope.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.framescope.ui.theme.FrameScopeColors

/**
 * Lightweight flat background with zero radial-gradient canvas or blur overhead.
 */
@Composable
fun AeroGlassBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(FrameScopeColors.Background),
        content = content
    )
}

/**
 * Kept as a zero-overhead no-op to avoid heavy BlurMaskFilter shadow allocations.
 */
@Suppress("UNUSED_PARAMETER")
fun Modifier.neumorphicShadow(
    cornerRadius: Dp = 22.dp,
    elevation: Dp = 7.dp,
    lightColor: Color = Color.Transparent,
    darkColor: Color = Color.Transparent
): Modifier = this

/**
 * Clean flat card with solid surface fill and subtle crisp border (no shadow/blur layers).
 */
@Composable
fun NeumorphicGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 22.dp,
    @Suppress("UNUSED_PARAMETER") elevation: Dp = 0.dp,
    accentBorder: Color? = null,
    fillColors: List<Color>? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val fillColor = fillColors?.firstOrNull() ?: FrameScopeColors.ElevatedSurface
    val borderColor = accentBorder?.copy(alpha = 0.7f) ?: FrameScopeColors.BorderSubtle

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(fillColor)
            .border(
                width = if (accentBorder != null) 1.4.dp else 1.dp,
                color = borderColor,
                shape = shape
            )
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            content = content
        )
    }
}

/**
 * Lightweight circular icon button without BlurMaskFilter shadow or graphicsLayer scale allocations.
 */
@Composable
fun NeumorphicIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    active: Boolean = false,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val bgColor = if (active) FrameScopeColors.SelectionBlueTint else FrameScopeColors.ElevatedSurface
    val borderColor = if (active) FrameScopeColors.SelectionBlue else FrameScopeColors.BorderSubtle

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(size)
            .clip(CircleShape)
            .background(bgColor)
            .border(width = 1.dp, color = borderColor, shape = CircleShape)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = ripple(bounded = true),
                onClick = onClick
            ),
        contentAlignment = Alignment.Center,
        content = content
    )
}

/**
 * Lightweight interactive pill/chip container without BlurMaskFilter shadow overhead.
 */
@Composable
fun NeumorphicInteractiveSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp),
    @Suppress("UNUSED_PARAMETER") cornerRadius: Dp = 16.dp,
    selected: Boolean = false,
    enabled: Boolean = true,
    @Suppress("UNUSED_PARAMETER") elevation: Dp = 0.dp,
    selectedColor: Color = FrameScopeColors.SelectionBlueTint,
    selectedBorderColor: Color = FrameScopeColors.SelectionBlue,
    content: @Composable BoxScope.() -> Unit
) {
    val bgColor = if (selected) selectedColor else FrameScopeColors.ElevatedSurface
    val borderColor = if (selected) selectedBorderColor else FrameScopeColors.BorderSubtle

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(shape)
            .background(bgColor)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = borderColor,
                shape = shape
            )
            .clickable(enabled = enabled, onClick = onClick),
        content = content
    )
}
