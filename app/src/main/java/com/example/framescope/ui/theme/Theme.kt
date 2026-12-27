package com.example.framescope.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.framescope.R

val OutfitFontFamily = FontFamily(
    Font(R.font.outfit, FontWeight.Normal),
    Font(R.font.outfit, FontWeight.Medium),
    Font(R.font.outfit, FontWeight.SemiBold),
    Font(R.font.outfit, FontWeight.Bold),
    Font(R.font.outfit, FontWeight.ExtraBold)
)

val PlusJakartaSansFontFamily = FontFamily(
    Font(R.font.plus_jakarta_sans, FontWeight.Normal),
    Font(R.font.plus_jakarta_sans, FontWeight.Medium),
    Font(R.font.plus_jakarta_sans, FontWeight.SemiBold),
    Font(R.font.plus_jakarta_sans, FontWeight.Bold)
)

@Immutable
data class FrameScopeColorPalette(
    val isDark: Boolean,
    val background: Color,
    val backgroundSecondary: Color,
    val cardSurface: Color,
    val innerSurface: Color,
    val elevatedSurface: Color,
    val borderSubtle: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val selectionBlue: Color,
    val selectionBlueLight: Color,
    val selectionBlueTint: Color,
    val selectionBlueIconBg: Color,
    val recordRed: Color,
    val recordRedDark: Color,
    val specRedBorder: Color,
    val specRedContainer: Color,
    val specRedText: Color,
    val readyGreen: Color,
    val readyGreenBg: Color,
    // Combined Neumorphic + Glassmorphism + Minimalist tokens
    val neuShadowLight: Color,
    val neuShadowDark: Color,
    val glassFillTop: Color,
    val glassFillBottom: Color,
    val glassRimTop: Color,
    val glassRimBottom: Color,
    val ambientOrbOne: Color,
    val ambientOrbTwo: Color,
    val ambientOrbThree: Color,
    val insetTrack: Color
)

private val TransparentWallpaperPalette = FrameScopeColorPalette(
    isDark = true,
    background = Color.Transparent,
    backgroundSecondary = Color(0xE00C111D),
    cardSurface = Color(0x7A0B0F17),
    innerSurface = Color(0x700B0F17),
    elevatedSurface = Color(0x8A0B0F17),
    borderSubtle = Color(0x38FFFFFF),
    textPrimary = Color(0xFFF8FAFC),
    textSecondary = Color(0xFFE2E8F0),
    textMuted = Color(0xFFCBD5E1),
    selectionBlue = Color(0xFF4F8BFF),
    selectionBlueLight = Color(0xFF93C5FD),
    selectionBlueTint = Color(0x523B82F6),
    selectionBlueIconBg = Color(0xFF2563EB),
    recordRed = Color(0xFFF43F5E),
    recordRedDark = Color(0xFFE11D48),
    specRedBorder = Color(0x80FB7185),
    specRedContainer = Color(0x4D881337),
    specRedText = Color(0xFFFFB4C2),
    readyGreen = Color(0xFF4ADE80),
    readyGreenBg = Color(0x4014532D),
    neuShadowLight = Color.Transparent,
    neuShadowDark = Color.Transparent,
    glassFillTop = Color(0x700B0F17),
    glassFillBottom = Color(0x550B0F17),
    glassRimTop = Color(0x40FFFFFF),
    glassRimBottom = Color(0x1FFFFFFF),
    ambientOrbOne = Color.Transparent,
    ambientOrbTwo = Color.Transparent,
    ambientOrbThree = Color.Transparent,
    insetTrack = Color(0x55000000)
)

private val LocalFrameScopeColors = staticCompositionLocalOf { TransparentWallpaperPalette }

object FrameScopeColors {
    val IsDark: Boolean
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.isDark
    val Background: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.background
    val BackgroundSecondary: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.backgroundSecondary
    val CardSurface: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.cardSurface
    val InnerSurface: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.innerSurface
    val ElevatedSurface: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.elevatedSurface
    val BorderSubtle: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.borderSubtle

    val TextPrimary: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.textPrimary
    val TextSecondary: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.textSecondary
    val TextMuted: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.textMuted

    val SelectionBlue: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.selectionBlue
    val SelectionBlueLight: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.selectionBlueLight
    val SelectionBlueTint: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.selectionBlueTint
    val SelectionBlueIconBg: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.selectionBlueIconBg

    val RecordRed: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.recordRed
    val RecordRedDark: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.recordRedDark
    val SpecRedBorder: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.specRedBorder
    val SpecRedContainer: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.specRedContainer
    val SpecRedText: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.specRedText

    val ReadyGreen: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.readyGreen
    val ReadyGreenBg: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.readyGreenBg

    val NeuShadowLight: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.neuShadowLight
    val NeuShadowDark: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.neuShadowDark
    val GlassFillTop: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.glassFillTop
    val GlassFillBottom: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.glassFillBottom
    val GlassRimTop: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.glassRimTop
    val GlassRimBottom: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.glassRimBottom
    val AmbientOrbOne: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.ambientOrbOne
    val AmbientOrbTwo: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.ambientOrbTwo
    val AmbientOrbThree: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.ambientOrbThree
    val InsetTrack: Color
        @Composable @ReadOnlyComposable get() = LocalFrameScopeColors.current.insetTrack
}

private val FrameScopeTypography = Typography(
    headlineLarge = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.5).sp
    ),
    titleLarge = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 21.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.25).sp
    ),
    titleMedium = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.1).sp
    ),
    bodyLarge = TextStyle(
        fontFamily = PlusJakartaSansFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 21.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = PlusJakartaSansFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    labelMedium = TextStyle(
        fontFamily = PlusJakartaSansFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
)

private val FrameScopeShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp)
)

private val WallpaperM3Scheme = darkColorScheme(
    primary = Color(0xFF4F8BFF),
    onPrimary = Color.White,
    primaryContainer = Color(0x523B82F6),
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = Color(0xFFE2E8F0),
    onSecondary = Color(0xFF0C111D),
    background = Color.Transparent,
    onBackground = Color(0xFFF8FAFC),
    surface = Color(0x8A0B0F17),
    onSurface = Color(0xFFF8FAFC),
    surfaceVariant = Color(0x700B0F17),
    onSurfaceVariant = Color(0xFFE2E8F0),
    outline = Color(0x55FFFFFF),
    outlineVariant = Color(0x38FFFFFF),
    error = Color(0xFFF43F5E),
    onError = Color.White
)

@Composable
fun FrameScopeTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalFrameScopeColors provides TransparentWallpaperPalette) {
        MaterialTheme(
            colorScheme = WallpaperM3Scheme,
            typography = FrameScopeTypography,
            shapes = FrameScopeShapes,
            content = content
        )
    }
}
