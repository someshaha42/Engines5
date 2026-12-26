package com.example.framescope.ui.crop

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.framescope.cutout.CutoutModelKind
import com.example.framescope.cutout.CutoutModelRegistry
import com.example.framescope.cutout.CutoutModelSnapshot
import com.example.framescope.cutout.CutoutRunResult
import com.example.framescope.cutout.CutoutSelectionMode
import com.example.framescope.cutout.CutoutVideoAlphaSupport
import com.example.framescope.ui.components.NeumorphicGlassCard
import com.example.framescope.ui.theme.FrameScopeColors
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * 1. Prominent **Start Cutout** button card placed directly BELOW the Crop Mode Export button.
 */
@Composable
internal fun CutoutStartActionCard(
    isProcessing: Boolean,
    progress: Float,
    statusText: String,
    isVideo: Boolean,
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
                        contentDescription = "Cancel cutout",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Cancel Cutout (${(progress * 100f).roundToInt()}%)",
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
                        contentDescription = "Start cutout",
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isVideo) "Start Cutout Preview" else "Start Cutout",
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
 * 2. **Import Models** card placed directly BELOW the Start button.
 * Supports importing individual `.tflite` files OR a single `.zip` bundle.
 * Only highlights missing models so already-valid files never need re-importing.
 */
@Composable
internal fun CutoutImportModelsCard(
    snapshot: CutoutModelSnapshot,
    isImporting: Boolean,
    onImportTflite: () -> Unit,
    onImportZip: () -> Unit,
    onRemoveModel: (CutoutModelKind) -> Unit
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Cutout Models (Offline)",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = FrameScopeColors.TextPrimary
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (snapshot.allInstalled) FrameScopeColors.ReadyGreenBg else FrameScopeColors.SelectionBlueTint,
                    border = BorderStroke(
                        1.dp,
                        if (snapshot.allInstalled) FrameScopeColors.ReadyGreen else FrameScopeColors.SelectionBlue
                    )
                ) {
                    Text(
                        text = "${snapshot.installedCount}/${snapshot.totalExpectedCount} Ready",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = if (snapshot.allInstalled) FrameScopeColors.ReadyGreen else FrameScopeColors.SelectionBlue,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onImportTflite,
                    enabled = !isImporting,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = FrameScopeColors.SelectionBlue,
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("cutout_import_tflite_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.UploadFile,
                        contentDescription = "Import .tflite models",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Import .tflite",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1
                    )
                }

                OutlinedButton(
                    onClick = onImportZip,
                    enabled = !isImporting,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, FrameScopeColors.SelectionBlue),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("cutout_import_zip_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FolderZip,
                        contentDescription = "Import ZIP bundle",
                        tint = FrameScopeColors.SelectionBlue,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Import .zip",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = FrameScopeColors.TextPrimary,
                        maxLines = 1
                    )
                }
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

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CutoutModelRegistry.allRequiredModels.forEach { kind ->
                    val info = snapshot.get(kind)
                    val installed = info != null
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (installed) FrameScopeColors.ReadyGreenBg.copy(alpha = 0.45f) else FrameScopeColors.InnerSurface,
                        border = BorderStroke(
                            1.dp,
                            if (installed) FrameScopeColors.ReadyGreen.copy(alpha = 0.55f) else FrameScopeColors.BorderSubtle
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cutout_model_row_${kind.name.lowercase(Locale.US)}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = if (installed) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                contentDescription = if (installed) "Imported" else "Missing",
                                tint = if (installed) FrameScopeColors.ReadyGreen else FrameScopeColors.TextMuted,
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
                                    text = if (installed && info != null) {
                                        val origin = if (info.isBundled) "Built-in" else "Imported"
                                        "$origin • ${kind.shortRole} • ${formatCutoutBytes(info.fileSizeBytes)}"
                                    } else {
                                        "Missing • ${kind.shortRole} (${kind.expectedPrecision})"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (installed) FrameScopeColors.TextSecondary else FrameScopeColors.TextMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (installed && info != null && !info.isBundled) {
                                IconButton(
                                    onClick = { onRemoveModel(kind) },
                                    modifier = Modifier.testTag("cutout_remove_model_${kind.name.lowercase(Locale.US)}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = "Remove ${kind.expectedFileName}",
                                        tint = FrameScopeColors.SpecRedText,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (missing.isNotEmpty()) {
                Text(
                    text = "Only missing model(s) need to be imported: ${missing.joinToString(", ") { it.expectedFileName }}",
                    style = MaterialTheme.typography.labelSmall,
                    color = FrameScopeColors.TextSecondary
                )
            }
        }
    }
}

/**
 * 3. **Choose Model** mode switcher (2 switchable modes in a clean chain).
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
                                    if (isSelected) FrameScopeColors.SelectionBlue else Color.Transparent
                                )
                                .background(
                                    if (!isSelected) FrameScopeColors.BorderSubtle.copy(alpha = 0.35f) else Color.Transparent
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
                                    text = "Needs: ${missing.joinToString(", ") { it.expectedFileName }}",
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
 * 4. Refinement sliders (edge smoothing for fine hair/body edges + temporal stability for video).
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
                        text = "Temporal Stability (anti-flicker)",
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

/**
 * 5. Transparent RGBA cutout preview rendered on a checkerboard background,
 * plus honest video alpha-channel codec notice when a video is loaded.
 */
@Composable
internal fun CutoutResultPreviewCard(
    previewBitmap: Bitmap?,
    lastResult: CutoutRunResult?,
    isVideo: Boolean,
    videoAlphaSupport: CutoutVideoAlphaSupport,
    onSaveFramePng: () -> Unit,
    onAttemptVideoExport: () -> Unit,
    onShareResult: (CutoutRunResult) -> Unit,
    onClear: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (isVideo) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = FrameScopeColors.SpecRedContainer.copy(alpha = 0.65f),
                border = BorderStroke(1.dp, FrameScopeColors.SpecRedBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("cutout_video_alpha_notice")
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = "Alpha video codec notice",
                        tint = FrameScopeColors.SpecRedText,
                        modifier = Modifier.size(18.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Transparent Video Alpha Support: ${videoAlphaSupport.containerLabel}",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = FrameScopeColors.SpecRedText
                        )
                        Text(
                            text = videoAlphaSupport.detailMessage,
                            style = MaterialTheme.typography.labelSmall,
                            color = FrameScopeColors.TextPrimary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(
                                onClick = onSaveFramePng,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("cutout_save_frame_png_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Download,
                                    contentDescription = null,
                                    tint = FrameScopeColors.SelectionBlue,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Save Frame PNG", color = FrameScopeColors.SelectionBlue, fontWeight = FontWeight.Bold)
                            }
                            TextButton(
                                onClick = onAttemptVideoExport,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("cutout_check_alpha_export_button")
                            ) {
                                Text("Check Codec", color = FrameScopeColors.TextSecondary)
                            }
                        }
                    }
                }
            }
        }

        if (previewBitmap != null) {
            NeumorphicGlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("cutout_result_preview_card"),
                cornerRadius = 18.dp,
                elevation = 5.dp,
                accentBorder = FrameScopeColors.ReadyGreen.copy(alpha = 0.65f)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (lastResult?.isSuccess == true) {
                                "Cutout Output (${lastResult.width}×${lastResult.height} PNG)"
                            } else {
                                "Cutout Transparent Preview"
                            },
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = FrameScopeColors.TextPrimary
                        )
                        IconButton(
                            onClick = onClear,
                            modifier = Modifier.testTag("cutout_clear_preview_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Clear cutout preview",
                                tint = FrameScopeColors.TextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    val aspect = (previewBitmap.width.toFloat() / previewBitmap.height.toFloat().coerceAtLeast(1f))
                        .coerceIn(0.45f, 2.2f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(aspect)
                            .clip(RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        CheckerboardBackground(modifier = Modifier.fillMaxSize())
                        val imgBmp = remember(previewBitmap) { previewBitmap.asImageBitmap() }
                        Image(
                            bitmap = imgBmp,
                            contentDescription = "Cutout transparent preview",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    if (lastResult?.isSuccess == true) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = lastResult.displayName ?: "Cutout PNG",
                                style = MaterialTheme.typography.labelSmall,
                                color = FrameScopeColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { onShareResult(lastResult) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("cutout_share_result_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Share,
                                    contentDescription = "Share cutout PNG",
                                    tint = FrameScopeColors.SelectionBlue,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Share PNG", color = FrameScopeColors.SelectionBlue, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CheckerboardBackground(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val cell = 14.dp.toPx()
        val cols = ceil(size.width / cell).toInt()
        val rows = ceil(size.height / cell).toInt()
        val light = Color(0xFFDCE3EC)
        val dark = Color(0xFFBAC5D4)
        for (r in 0..rows) {
            for (c in 0..cols) {
                val color = if ((r + c) % 2 == 0) light else dark
                drawRect(
                    color = color,
                    topLeft = Offset(c * cell, r * cell),
                    size = Size(cell, cell)
                )
            }
        }
    }
}

private fun formatCutoutBytes(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1.0) {
        String.format(Locale.US, "%.1f MB", mb)
    } else {
        "${(bytes / 1024L).coerceAtLeast(1)} KB"
    }
}
