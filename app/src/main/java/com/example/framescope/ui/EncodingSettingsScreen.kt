package com.example.framescope.ui

import android.hardware.display.DisplayManager
import android.view.Display
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.HdrOn
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.ListAlt
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.framescope.R
import com.example.framescope.encoding.EncodingSpec
import com.example.framescope.encoding.EncodingTab
import com.example.framescope.encoding.getLandscapeDimensions
import com.example.framescope.encoding.getPortraitDimensions
import com.example.framescope.ui.components.AeroGlassBackground
import com.example.framescope.ui.components.NeumorphicGlassCard
import com.example.framescope.ui.components.NeumorphicIconButton
import com.example.framescope.ui.theme.FrameScopeColors

internal data class FixedEncodingSpecItem(
    val title: String,
    val value: String,
    val icon: ImageVector
)

internal val COMMON_SPEC_ITEMS = listOf(
    FixedEncodingSpecItem(
        title = "Bitrate Mode",
        value = "CBR • Hardware Max",
        icon = Icons.Rounded.Tune
    ),
    FixedEncodingSpecItem(
        title = "Bitrate",
        value = "Hardware Max",
        icon = Icons.Rounded.Speed
    ),
    FixedEncodingSpecItem(
        title = "Color Depth",
        value = "8-bit YUV420",
        icon = Icons.Rounded.GridOn
    ),
    FixedEncodingSpecItem(
        title = "Frame Rate (FPS)",
        value = "Native Display-Driven Frame Capture (Unforced FPS)",
        icon = Icons.Rounded.Speed
    ),
    FixedEncodingSpecItem(
        title = "Portrait Aspect Ratio",
        value = "Display Max",
        icon = Icons.Rounded.GridOn
    ),
    FixedEncodingSpecItem(
        title = "Landscape Aspect Ratio",
        value = "Display Max",
        icon = Icons.Rounded.GridOn
    ),
    FixedEncodingSpecItem(
        title = "Color Standard",
        value = "BT.709 (SDR)",
        icon = Icons.Rounded.HdrOn
    ),
    FixedEncodingSpecItem(
        title = "Output Container",
        value = "MediaMuxer — MPEG_4 (.mp4)",
        icon = Icons.Rounded.ListAlt
    ),
    FixedEncodingSpecItem(
        title = "Rendering Pipeline",
        value = "Direct Surface + Async Callback + Dedicated Encoder Thread",
        icon = Icons.Rounded.Bolt
    ),
    FixedEncodingSpecItem(
        title = "I-Frame Interval",
        value = "5 seconds",
        icon = Icons.Rounded.Key
    ),
    FixedEncodingSpecItem(
        title = "Keyframe Interval",
        value = "5 seconds",
        icon = Icons.Rounded.Key
    ),
    FixedEncodingSpecItem(
        title = "IDR Interval",
        value = "5 seconds",
        icon = Icons.Rounded.Key
    ),
    FixedEncodingSpecItem(
        title = "B-Frames",
        value = "5",
        icon = Icons.Rounded.Bolt
    ),
    FixedEncodingSpecItem(
        title = "Color Range",
        value = "Limited 16–235",
        icon = Icons.Rounded.Contrast
    ),
    FixedEncodingSpecItem(
        title = "Audio Format",
        value = "Mono AAC-LC, 48 kHz, 128 kbps",
        icon = Icons.Rounded.Audiotrack
    ),
    FixedEncodingSpecItem(
        title = "Chroma Subsampling",
        value = "YUV 4:2:0",
        icon = Icons.Rounded.Palette
    )
)

@Composable
fun EncodingSettingsScreen(
    viewModel: HomeViewModel,
    onBack: () -> Unit
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val maxDisplayFps = androidx.compose.runtime.remember(context) {
        val dm = context.getSystemService(DisplayManager::class.java)
        val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
        display?.supportedModes
            ?.maxOfOrNull { it.refreshRate }
            ?.toInt()
            ?.coerceAtLeast(1)
            ?: display?.refreshRate?.toInt()?.coerceAtLeast(1)
            ?: 60
    }
    val displayBounds = androidx.compose.runtime.remember(context) {
        val wm = context.getSystemService(WindowManager::class.java)
        val b = wm?.maximumWindowMetrics?.bounds
        (b?.width()?.coerceAtLeast(16) ?: 1080) to (b?.height()?.coerceAtLeast(16) ?: 2400)
    }
    val portraitMaxDims = androidx.compose.runtime.remember(displayBounds) {
        getPortraitDimensions(displayBounds.first, displayBounds.second)
    }
    val landscapeMaxDims = androidx.compose.runtime.remember(displayBounds) {
        getLandscapeDimensions(displayBounds.first, displayBounds.second)
    }

    AeroGlassBackground {
        Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    NeumorphicIconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("settings_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = FrameScopeColors.TextPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(14.dp))
                    Text(
                        text = stringResource(R.string.encoding_settings_title),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = FrameScopeColors.TextPrimary
                    )
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 700.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    val maxHardwareBitrateMbps = androidx.compose.runtime.remember(settings.videoCodec) {
                        EncodingSpec.queryMaxHardwareBitrateBps(settings.videoCodec.mimeType) / 1_000_000f
                    }
                    ActiveCodecHeaderCard(
                        codec = settings.videoCodec,
                        bitrateMbps = maxHardwareBitrateMbps
                    )

                    val bitrateLabel = "${EncodingSpec.formatBitrateMbps(maxHardwareBitrateMbps)} Mbps"
                    COMMON_SPEC_ITEMS.forEach { spec ->
                        val portraitAspectLabel = if (settings.portraitAspectWidth <= 0 || settings.portraitAspectHeight <= 0) {
                            "Max • ${portraitMaxDims.width}×${portraitMaxDims.height}"
                        } else {
                            "${settings.portraitAspectWidth}:${settings.portraitAspectHeight}"
                        }
                        val landscapeAspectLabel = if (settings.landscapeAspectWidth <= 0 || settings.landscapeAspectHeight <= 0) {
                            "Max • ${landscapeMaxDims.width}×${landscapeMaxDims.height}"
                        } else {
                            "${settings.landscapeAspectWidth}:${settings.landscapeAspectHeight}"
                        }
                        val resolvedSpec = when (spec.title) {
                            "Bitrate Mode" -> spec.copy(value = "CBR • Hardware Max")
                            "Bitrate" -> spec.copy(value = "Max • $bitrateLabel")
                            "Frame Rate (FPS)" -> spec.copy(value = "Display-Driven • ${maxDisplayFps} FPS")
                            "Portrait Aspect Ratio" -> spec.copy(value = portraitAspectLabel)
                            "Landscape Aspect Ratio" -> spec.copy(value = landscapeAspectLabel)
                            "I-Frame Interval" -> spec.copy(value = "${settings.iFrameIntervalSeconds} seconds")
                            "Keyframe Interval" -> spec.copy(value = "${settings.keyframeIntervalSeconds} seconds")
                            "IDR Interval" -> spec.copy(value = "${settings.idrIntervalSeconds} seconds")
                            "B-Frames" -> spec.copy(value = "${settings.bFrames}")
                            else -> spec
                        }
                        EncodingSpecCard(item = resolvedSpec)
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                }
            }
        }
    }
}

@Composable
private fun ActiveCodecHeaderCard(
    codec: EncodingTab,
    bitrateMbps: Float
) {
    NeumorphicGlassCard(
        modifier = Modifier.testTag("codec_header_${codec.name.lowercase()}"),
        cornerRadius = 22.dp,
        elevation = 7.dp,
        accentBorder = FrameScopeColors.SelectionBlue.copy(alpha = 0.45f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = null,
                    tint = FrameScopeColors.SelectionBlue,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = codec.displayName,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = FrameScopeColors.TextPrimary
                )
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = Color.Transparent
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(FrameScopeColors.SelectionBlue)
                    )
                    Text(
                        text = "${codec.shortName} • ${EncodingSpec.formatBitrateMbps(bitrateMbps)} Mbps",
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = FrameScopeColors.TextPrimary
                    )
                }
            }
        }
    }
}

@Composable
private fun EncodingSpecCard(
    item: FixedEncodingSpecItem
) {
    NeumorphicGlassCard(
        cornerRadius = 20.dp,
        elevation = 5.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = item.icon,
                    contentDescription = null,
                    tint = FrameScopeColors.SelectionBlue,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = FrameScopeColors.TextPrimary
                )
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = Color.Transparent
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = item.value,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.5.sp
                        ),
                        color = FrameScopeColors.TextPrimary
                    )
                }
            }
        }
    }
}
