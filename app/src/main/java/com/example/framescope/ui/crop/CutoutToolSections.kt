package com.example.framescope.ui.crop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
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
import com.example.framescope.cutout.CutoutModelKind
import com.example.framescope.cutout.CutoutModelRegistry
import com.example.framescope.cutout.CutoutModelSnapshot
import com.example.framescope.cutout.CutoutSelectionMode
import com.example.framescope.ui.components.NeumorphicGlassCard
import com.example.framescope.ui.theme.FrameScopeColors
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 1. Prominent **Start** button card placed directly BELOW the Crop Mode Export button.
 */
@Composable
internal fun CutoutStartActionCard(
    isProcessing: Boolean,
    progress: Float,
    statusText: String,
    selectedMode: CutoutSelectionMode,
    missingForSelectedMode: List<CutoutModelKind>,
    onStart: () -> Unit,
    onCancel: () -> Unit
) {
    val canStart = missingForSelectedMode.isEmpty()

    NeumorphicGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("cutout_start_card"),
        cornerRadius = 18.dp,
        elevation = 4.dp,
        accentBorder = if (isProcessing) FrameScopeColors.ReadyGreen else null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val btnShape = RoundedCornerShape(50)
            if (isProcessing) {
                Button(
                    onClick = onCancel,
                    shape = btnShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = FrameScopeColors.SpecRedContainer,
                        contentColor = FrameScopeColors.SpecRedText
                    ),
                    border = BorderStroke(1.dp, FrameScopeColors.SpecRedBorder),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("cutout_cancel_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Cancel",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Cancel (${(progress * 100f).roundToInt()}%)",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    )
                }
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    color = FrameScopeColors.ReadyGreen,
                    trackColor = FrameScopeColors.InsetTrack,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(50))
                )
            } else {
                Button(
                    onClick = onStart,
                    enabled = true,
                    shape = btnShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (canStart) FrameScopeColors.ReadyGreen else FrameScopeColors.InnerSurface,
                        contentColor = if (canStart) Color(0xFF06210E) else FrameScopeColors.TextSecondary
                    ),
                    border = if (canStart) null else BorderStroke(1.dp, FrameScopeColors.BorderSubtle),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("cutout_start_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Start",
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Start",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
            }

            if (statusText.isNotBlank()) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelMedium,
                    color = FrameScopeColors.TextSecondary,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            } else if (!canStart) {
                Text(
                    text = "Missing for ${selectedMode.descriptor.title}: " +
                        missingForSelectedMode.joinToString(", ") { it.expectedFileName },
                    style = MaterialTheme.typography.labelMedium,
                    color = FrameScopeColors.SpecRedText,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }
    }
}

/**
 * 2. Single **Import** button card placed directly BELOW the Start button.
 * Accepts `.zip` or supported `.tflite` model files. Shows ONLY missing model(s) —
 * never lists already-installed models with checkmarks.
 */
@Composable
internal fun CutoutImportModelsCard(
    snapshot: CutoutModelSnapshot,
    isImporting: Boolean,
    onImport: () -> Unit
) {
    val missing = snapshot.missingAll()

    NeumorphicGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("cutout_import_models_card"),
        cornerRadius = 18.dp,
        elevation = 4.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onImport,
                enabled = !isImporting,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = FrameScopeColors.SelectionBlue,
                    contentColor = Color.White
                ),
                contentPadding = PaddingValues(vertical = 12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("cutout_import_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.UploadFile,
                    contentDescription = "Import",
                    modifier = Modifier.size(19.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Import",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1
                )
            }

            if (isImporting) {
                LinearProgressIndicator(
                    color = FrameScopeColors.SelectionBlue,
                    trackColor = FrameScopeColors.InsetTrack,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(50))
                )
            }

            if (missing.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    missing.forEach { kind ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = FrameScopeColors.InnerSurface,
                            border = BorderStroke(1.dp, FrameScopeColors.BorderSubtle),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("cutout_missing_model_${kind.name.lowercase(Locale.US)}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = "Missing",
                                    tint = FrameScopeColors.SpecRedText,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = kind.expectedFileName,
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace
                                        ),
                                        color = FrameScopeColors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "Missing • ${kind.shortRole}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = FrameScopeColors.TextMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 3. **Choose Model** mode switcher (Selfie Segmentation / Multiclass + HairSegmenter).
 */
@Composable
internal fun CutoutChooseModelCard(
    selectedMode: CutoutSelectionMode,
    snapshot: CutoutModelSnapshot,
    onSelectMode: (CutoutSelectionMode) -> Unit
) {
    NeumorphicGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("cutout_choose_model_card"),
        cornerRadius = 18.dp,
        elevation = 4.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Layers,
                    contentDescription = null,
                    tint = FrameScopeColors.SelectionBlue,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Choose Model",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = FrameScopeColors.TextPrimary
                )
            }

            CutoutModelRegistry.allModes.forEach { mode ->
                val isSelected = mode == selectedMode
                val missing = snapshot.missingFor(mode)
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (isSelected) FrameScopeColors.SelectionBlueTint else FrameScopeColors.InnerSurface,
                    border = BorderStroke(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) FrameScopeColors.SelectionBlue else FrameScopeColors.BorderSubtle
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onSelectMode(mode) }
                        .testTag("cutout_mode_${mode.descriptor.id}")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isSelected) FrameScopeColors.SelectionBlue else FrameScopeColors.BorderSubtle.copy(alpha = 0.35f)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isSelected) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(Color.White)
                                )
                            }
                        }

                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = mode.descriptor.title,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                color = FrameScopeColors.TextPrimary
                            )
                            Text(
                                text = mode.descriptor.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = FrameScopeColors.TextSecondary
                            )
                            if (missing.isNotEmpty()) {
                                Text(
                                    text = "Missing: ${missing.joinToString(", ") { it.expectedFileName }}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = FrameScopeColors.SpecRedText
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 4. Refinement sliders (edge smoothing + temporal stability for video).
 */
@Composable
internal fun CutoutRefinementCard(
    isVideo: Boolean,
    edgeSmoothing: Float,
    temporalStability: Float,
    lastDelegateLabel: String?,
    onEdgeSmoothingChanged: (Float) -> Unit,
    onTemporalStabilityChanged: (Float) -> Unit
) {
    NeumorphicGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("cutout_refinement_card"),
        cornerRadius = 18.dp,
        elevation = 4.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = FrameScopeColors.SelectionBlue,
                        modifier = Modifier.size(17.dp)
                    )
                    Text(
                        text = "Edge & Stability",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = FrameScopeColors.TextPrimary
                    )
                }
                if (!lastDelegateLabel.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = FrameScopeColors.InnerSurface,
                        border = BorderStroke(1.dp, FrameScopeColors.BorderSubtle)
                    ) {
                        Text(
                            text = "Engine: $lastDelegateLabel",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = FrameScopeColors.TextSecondary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Edge Smoothing",
                    style = MaterialTheme.typography.labelMedium,
                    color = FrameScopeColors.TextSecondary
                )
                Text(
                    text = "${(edgeSmoothing * 100f).roundToInt()}%",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFeatureSettings = "tnum",
                        fontWeight = FontWeight.Bold
                    ),
                    color = FrameScopeColors.TextPrimary
                )
            }
            Slider(
                value = edgeSmoothing,
                onValueChange = onEdgeSmoothingChanged,
                valueRange = 0f..1f,
                colors = SliderDefaults.colors(
                    thumbColor = FrameScopeColors.SelectionBlue,
                    activeTrackColor = FrameScopeColors.SelectionBlue,
                    inactiveTrackColor = FrameScopeColors.InsetTrack
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("cutout_edge_smoothing_slider")
            )

            if (isVideo) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Temporal Stability",
                        style = MaterialTheme.typography.labelMedium,
                        color = FrameScopeColors.TextSecondary
                    )
                    Text(
                        text = "${(temporalStability * 100f).roundToInt()}%",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFeatureSettings = "tnum",
                            fontWeight = FontWeight.Bold
                        ),
                        color = FrameScopeColors.TextPrimary
                    )
                }
                Slider(
                    value = temporalStability,
                    onValueChange = onTemporalStabilityChanged,
                    valueRange = 0f..0.92f,
                    colors = SliderDefaults.colors(
                        thumbColor = FrameScopeColors.ReadyGreen,
                        activeTrackColor = FrameScopeColors.ReadyGreen,
                        inactiveTrackColor = FrameScopeColors.InsetTrack
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("cutout_temporal_stability_slider")
                )
            }
        }
    }
}
