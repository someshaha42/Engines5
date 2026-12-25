package com.example.framescope.ui.crop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.framescope.caption.CaptionAnimationStyle
import com.example.framescope.caption.CaptionConfig
import com.example.framescope.caption.CaptionSegment
import com.example.framescope.caption.CaptionTextOutputMode
import com.example.framescope.caption.CaptionTextTransformer
import com.example.framescope.caption.CaptionVisibleRows
import com.example.framescope.caption.CaptionWord
import com.example.framescope.caption.CaptionWordView
import com.example.framescope.caption.SrtCodec
import com.example.framescope.caption.TinyAsrDependencyType
import com.example.framescope.caption.TinyAsrModelManager
import com.example.framescope.caption.TinyAsrModelSnapshot
import com.example.framescope.ui.components.NeumorphicGlassCard
import com.example.framescope.ui.theme.FrameScopeColors

/**
 * Simple playback scrubber bar (NO trim handles and NO split controls!).
 */
@Composable
internal fun CaptionPlaybackScrubberCard(
    durationMs: Long,
    currentPositionMs: Long,
    segmentCount: Int,
    onSeek: (Long) -> Unit
) {
    val safeDuration = durationMs.coerceAtLeast(1L)
    val pos = currentPositionMs.coerceIn(0L, safeDuration)
    NeumorphicGlassCard(
        cornerRadius = 18.dp,
        elevation = 4.dp,
        modifier = Modifier.testTag("caption_playback_scrubber_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = SrtCodec.formatSrtTimestamp(pos),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFeatureSettings = "tnum",
                        fontWeight = FontWeight.Bold
                    ),
                    color = FrameScopeColors.SelectionBlue
                )
                Text(
                    text = "$segmentCount segment(s) • ${formatTimelineMs(safeDuration)}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = FrameScopeColors.TextSecondary
                )
            }
            Slider(
                value = pos.toFloat(),
                onValueChange = { onSeek(it.toLong()) },
                valueRange = 0f..safeDuration.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = FrameScopeColors.SelectionBlue,
                    activeTrackColor = FrameScopeColors.SelectionBlue,
                    inactiveTrackColor = FrameScopeColors.InsetTrack
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("caption_playback_slider")
            )
        }
    }
}

/**
 * 1. TinyASR Model Options Card
 * User imports .tzf / .tzf.gz directly from device storage — zero bundled model files.
 * Speech-to-text default language is fixed to English with NO language picker option.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TinyAsrModelOptionsCard(
    snapshot: TinyAsrModelSnapshot,
    isImporting: Boolean,
    onImportModel: () -> Unit,
    onReplaceModel: (String) -> Unit,
    onSelectModel: (String) -> Unit,
    onRemoveModel: (String) -> Unit,
    onImportDependency: (TinyAsrDependencyType) -> Unit,
    onRemoveDependency: (TinyAsrDependencyType) -> Unit
) {
    val selected = snapshot.selectedModel

    NeumorphicGlassCard(
        cornerRadius = 18.dp,
        elevation = 5.dp,
        modifier = Modifier.testTag("caption_model_options_card")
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
                    text = "TinyASR Model Options",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = FrameScopeColors.TextPrimary
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = FrameScopeColors.SelectionBlueTint,
                    border = BorderStroke(1.dp, FrameScopeColors.SelectionBlue.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = "Default: English",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = FrameScopeColors.SelectionBlue,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            if (isImporting) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        color = FrameScopeColors.SelectionBlue,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Importing & inspecting .tzf / .tzf.gz model…",
                        style = MaterialTheme.typography.bodySmall,
                        color = FrameScopeColors.TextSecondary
                    )
                }
            }

            if (selected != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = FrameScopeColors.InnerSurface,
                    border = BorderStroke(1.dp, FrameScopeColors.ReadyGreen.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = "Imported",
                                tint = FrameScopeColors.ReadyGreen,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = selected.displayName,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                color = FrameScopeColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = selected.tzfVersion,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = FrameScopeColors.ReadyGreen
                            )
                        }
                        Text(
                            text = "File: ${selected.fileName} • ${TinyAsrModelManager.formatFileSize(selected.sizeBytes)} • SHA: ${selected.sha256Prefix}",
                            style = MaterialTheme.typography.labelSmall,
                            color = FrameScopeColors.TextSecondary,
                            maxLines = 2
                        )
                        Text(
                            text = "Languages: ${selected.supportedLanguages.joinToString(", ") { TinyAsrModelManager.formatLanguageDisplay(it) }}",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = FrameScopeColors.TextPrimary
                        )
                        Text(
                            text = selected.notes,
                            style = MaterialTheme.typography.labelSmall,
                            color = FrameScopeColors.TextMuted
                        )
                    }
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = FrameScopeColors.InnerSurface,
                    border = BorderStroke(1.dp, FrameScopeColors.BorderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No TinyASR model imported yet. Import en-ru-uk.tzf.gz (or any .tzf / .tzf.gz file) directly from your device storage. Models are never bundled inside the APK.",
                        style = MaterialTheme.typography.bodySmall,
                        color = FrameScopeColors.TextSecondary,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            // Action row: Import / Replace / Remove
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onImportModel,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = FrameScopeColors.SelectionBlue),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("caption_import_model_button")
                ) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Import Model", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold))
                }
                if (selected != null) {
                    OutlinedButton(
                        onClick = { onReplaceModel(selected.id) },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("caption_replace_model_button")
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Replace model", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Replace", style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = { onRemoveModel(selected.id) },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, FrameScopeColors.SpecRedBorder),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("caption_remove_model_button")
                    ) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            contentDescription = "Remove model",
                            tint = FrameScopeColors.SpecRedText,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            // Multiple imported models selector
            if (snapshot.models.size > 1) {
                Text(
                    text = "Select Imported Model",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = FrameScopeColors.TextSecondary
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    snapshot.models.forEach { m ->
                        val isActive = m.id == selected?.id
                        CaptionOptionChip(
                            label = m.fileName,
                            selected = isActive,
                            testTag = "caption_select_model_${m.id}",
                            onClick = { onSelectModel(m.id) }
                        )
                    }
                }
            }

            HorizontalDivider(color = FrameScopeColors.BorderSubtle.copy(alpha = 0.6f))

            Text(
                text = "Model Dependencies (Optional)",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = FrameScopeColors.TextSecondary
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TinyAsrDependencyType.entries.forEach { depType ->
                    val existing = snapshot.dependencies[depType]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(FrameScopeColors.InnerSurface)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = depType.displayName,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = FrameScopeColors.TextPrimary
                            )
                            Text(
                                text = existing?.let { "${it.fileName} (${TinyAsrModelManager.formatFileSize(it.sizeBytes)})" }
                                    ?: depType.expectedHint,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (existing != null) FrameScopeColors.ReadyGreen else FrameScopeColors.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (existing != null) {
                            TextButton(
                                onClick = { onRemoveDependency(depType) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Text("Remove", color = FrameScopeColors.SpecRedText, style = MaterialTheme.typography.labelSmall)
                            }
                        } else {
                            TextButton(
                                onClick = { onImportDependency(depType) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Text("Import", color = FrameScopeColors.SelectionBlue, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 2. Offline Speech Recognition Control Card
 */
@Composable
internal fun SpeechRecognitionCard(
    isRecognizing: Boolean,
    progress: Float,
    statusText: String,
    engineNote: String?,
    detectedLanguage: String,
    onStart: () -> Unit,
    onCancel: () -> Unit
) {
    NeumorphicGlassCard(
        cornerRadius = 18.dp,
        elevation = 5.dp,
        accentBorder = if (isRecognizing) FrameScopeColors.SelectionBlue else null,
        modifier = Modifier.testTag("caption_asr_card")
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
                    text = "Offline Speech Recognition",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = FrameScopeColors.TextPrimary
                )
                Text(
                    text = "Auto-Detect • ${detectedLanguage.uppercase()}",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = FrameScopeColors.ReadyGreen
                )
            }

            if (isRecognizing) {
                val pct = (progress * 100f).toInt().coerceIn(0, 100)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = statusText.ifBlank { "Processing audio…" },
                        style = MaterialTheme.typography.labelMedium,
                        color = FrameScopeColors.TextPrimary,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "$pct%",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFeatureSettings = "tnum",
                            fontWeight = FontWeight.Bold
                        ),
                        color = FrameScopeColors.SelectionBlue
                    )
                }
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    color = FrameScopeColors.SelectionBlue,
                    trackColor = FrameScopeColors.InsetTrack,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(50))
                )
                OutlinedButton(
                    onClick = onCancel,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, FrameScopeColors.SpecRedBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("caption_cancel_asr_button")
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = null, tint = FrameScopeColors.SpecRedText, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Cancel Processing", color = FrameScopeColors.SpecRedText, fontWeight = FontWeight.Bold)
                }
            } else {
                Button(
                    onClick = onStart,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = FrameScopeColors.SelectionBlue),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("caption_generate_asr_button")
                ) {
                    Icon(Icons.Rounded.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Extract Audio & Generate Captions", fontWeight = FontWeight.Bold)
                }
            }

            if (!engineNote.isNullOrBlank()) {
                Text(
                    text = engineNote,
                    style = MaterialTheme.typography.labelSmall,
                    color = FrameScopeColors.TextSecondary
                )
            }
        }
    }
}

/**
 * 3. Text Output Options (No Translation — Latin script conversion only)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TextOutputOptionsCard(
    selected: CaptionTextOutputMode,
    onSelect: (CaptionTextOutputMode) -> Unit
) {
    NeumorphicGlassCard(
        cornerRadius = 18.dp,
        elevation = 5.dp,
        modifier = Modifier.testTag("caption_text_output_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Text Output (No Translation)",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = FrameScopeColors.TextPrimary
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CaptionTextOutputMode.entries.forEach { mode ->
                    CaptionOptionChip(
                        label = mode.shortLabel,
                        selected = mode == selected,
                        testTag = "caption_output_${mode.name.lowercase()}",
                        onClick = { onSelect(mode) }
                    )
                }
            }
            Text(
                text = "${selected.label}: ${selected.description}",
                style = MaterialTheme.typography.labelSmall,
                color = FrameScopeColors.TextSecondary
            )
        }
    }
}

/**
 * 5. EXACTLY the 6 requested Animation Styles
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AnimationStyleCard(
    selected: CaptionAnimationStyle,
    onSelect: (CaptionAnimationStyle) -> Unit
) {
    NeumorphicGlassCard(
        cornerRadius = 18.dp,
        elevation = 5.dp,
        modifier = Modifier.testTag("caption_animation_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Animation Style (6 Modes)",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = FrameScopeColors.TextPrimary
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CaptionAnimationStyle.entries.forEach { style ->
                    CaptionOptionChip(
                        label = style.label,
                        selected = style == selected,
                        testTag = "caption_anim_${style.name.lowercase()}",
                        onClick = { onSelect(style) }
                    )
                }
            }
            Text(
                text = selected.description,
                style = MaterialTheme.typography.labelSmall,
                color = FrameScopeColors.TextSecondary
            )
        }
    }
}

/**
 * 6 & 7. Independent Word View & Visible Row Options
 */
@Composable
internal fun WordViewAndRowsCard(
    wordView: CaptionWordView,
    visibleRows: CaptionVisibleRows,
    onSelectWordView: (CaptionWordView) -> Unit,
    onSelectVisibleRows: (CaptionVisibleRows) -> Unit
) {
    NeumorphicGlassCard(
        cornerRadius = 18.dp,
        elevation = 5.dp,
        modifier = Modifier.testTag("caption_word_row_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Text(
                text = "Word View",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = FrameScopeColors.TextPrimary
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CaptionWordView.entries.forEach { wv ->
                    CaptionOptionChip(
                        label = wv.label,
                        selected = wv == wordView,
                        testTag = "caption_word_view_${wv.name.lowercase()}",
                        onClick = { onSelectWordView(wv) }
                    )
                }
            }

            HorizontalDivider(color = FrameScopeColors.BorderSubtle.copy(alpha = 0.6f))

            Text(
                text = "Visible Rows (Independent)",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = FrameScopeColors.TextPrimary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CaptionVisibleRows.entries.forEach { vr ->
                    CaptionOptionChip(
                        label = vr.label,
                        selected = vr == visibleRows,
                        testTag = "caption_visible_rows_${vr.name.lowercase()}",
                        onClick = { onSelectVisibleRows(vr) }
                    )
                }
            }
        }
    }
}

/**
 * Caption Display Controls: Visibility, Word Highlighting, Background Pill, Scale/Position Reset, Colors
 */
@Composable
internal fun CaptionDisplayControlsCard(
    config: CaptionConfig,
    onToggleVisible: (Boolean) -> Unit,
    onToggleHighlight: (Boolean) -> Unit,
    onTogglePill: (Boolean) -> Unit,
    onScaleChange: (Float) -> Unit,
    onResetTransform: () -> Unit,
    onTextColor: (Long) -> Unit,
    onHighlightColor: (Long) -> Unit
) {
    val highlightSwatches = listOf(0xFFFFE042L, 0xFF38BDF8L, 0xFFFF5E7EL, 0xFFFFFFFFL)
    val textSwatches = listOf(0xFFFFFFFFL, 0xFF111827L, 0xFFFFF3C4L, 0xFFBAE6FDL)

    NeumorphicGlassCard(
        cornerRadius = 18.dp,
        elevation = 5.dp,
        modifier = Modifier.testTag("caption_display_card")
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
                    text = "Caption Visibility & Position",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = FrameScopeColors.TextPrimary
                )
                TextButton(
                    onClick = onResetTransform,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text("Reset Pos", color = FrameScopeColors.SelectionBlue, style = MaterialTheme.typography.labelMedium)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Show Captions", style = MaterialTheme.typography.bodyMedium, color = FrameScopeColors.TextPrimary)
                Switch(
                    checked = config.globalVisible,
                    onCheckedChange = onToggleVisible,
                    colors = SwitchDefaults.colors(checkedTrackColor = FrameScopeColors.SelectionBlue),
                    modifier = Modifier.testTag("caption_global_visibility_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Word Highlighting", style = MaterialTheme.typography.bodyMedium, color = FrameScopeColors.TextPrimary)
                Switch(
                    checked = config.wordHighlighting,
                    onCheckedChange = onToggleHighlight,
                    colors = SwitchDefaults.colors(checkedTrackColor = FrameScopeColors.SelectionBlue),
                    modifier = Modifier.testTag("caption_word_highlight_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Dark Backdrop Pill", style = MaterialTheme.typography.bodyMedium, color = FrameScopeColors.TextPrimary)
                Switch(
                    checked = config.showBackgroundPill,
                    onCheckedChange = onTogglePill,
                    colors = SwitchDefaults.colors(checkedTrackColor = FrameScopeColors.SelectionBlue)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Zoom ${(config.transform.scale * 100).toInt()}%",
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = FrameScopeColors.TextSecondary,
                    modifier = Modifier.width(74.dp)
                )
                Slider(
                    value = config.transform.scale.coerceIn(0.45f, 3.0f),
                    onValueChange = onScaleChange,
                    valueRange = 0.45f..3.0f,
                    colors = SliderDefaults.colors(
                        thumbColor = FrameScopeColors.SelectionBlue,
                        activeTrackColor = FrameScopeColors.SelectionBlue
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("caption_zoom_slider")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Text", style = MaterialTheme.typography.labelSmall, color = FrameScopeColors.TextSecondary)
                    textSwatches.forEach { argb ->
                        ColorDot(argb = argb, selected = config.textColorArgb == argb, onClick = { onTextColor(argb) })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Active", style = MaterialTheme.typography.labelSmall, color = FrameScopeColors.TextSecondary)
                    highlightSwatches.forEach { argb ->
                        ColorDot(argb = argb, selected = config.highlightColorArgb == argb, onClick = { onHighlightColor(argb) })
                    }
                }
            }
        }
    }
}

@Composable
private fun ColorDot(argb: Long, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(Color(argb.toInt()))
                .border(
                    width = if (selected) 2.5.dp else 1.dp,
                    color = if (selected) FrameScopeColors.SelectionBlue else Color.Gray,
                    shape = CircleShape
                )
        )
    }
}

/**
 * 8. SRT Import & Download Card (HH:MM:SS,mmm)
 */
@Composable
internal fun SrtOptionsCard(
    segmentCount: Int,
    onImportSrt: () -> Unit,
    onDownloadSrt: () -> Unit,
    onShareSrt: () -> Unit
) {
    NeumorphicGlassCard(
        cornerRadius = 18.dp,
        elevation = 5.dp,
        modifier = Modifier.testTag("caption_srt_card")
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
                Icon(Icons.Rounded.Subtitles, contentDescription = null, tint = FrameScopeColors.SelectionBlue, modifier = Modifier.size(18.dp))
                Text(
                    text = "SRT Subtitles (HH:MM:SS,mmm)",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = FrameScopeColors.TextPrimary
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onImportSrt,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("caption_srt_import_button")
                ) {
                    Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Import SRT", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold))
                }
                Button(
                    onClick = onDownloadSrt,
                    enabled = segmentCount > 0,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = FrameScopeColors.SelectionBlue),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("caption_srt_download_button")
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Save SRT", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold))
                }
                IconButton(
                    onClick = onShareSrt,
                    enabled = segmentCount > 0,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("caption_srt_share_button")
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = "Share SRT", tint = FrameScopeColors.SelectionBlue)
                }
            }
        }
    }
}

/**
 * 4. Caption Segments & Individual Word Editor Card
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CaptionSegmentsEditorCard(
    segments: List<CaptionSegment>,
    activeSegmentIndex: Int,
    config: CaptionConfig,
    onPrevSegment: () -> Unit,
    onNextSegment: () -> Unit,
    onSelectSegment: (String) -> Unit,
    onToggleSegmentVisibility: (String) -> Unit,
    onAddSegment: (String) -> Unit,
    onUpdateSegment: (String, String, Long, Long) -> Unit,
    onDeleteSegment: (String) -> Unit,
    onUpdateWord: (String, String, String, Long, Long) -> Unit,
    onDeleteWord: (String, String) -> Unit
) {
    var showAddDialog by remember { mutableStateOf(false) }
    var editingSegment by remember { mutableStateOf<CaptionSegment?>(null) }
    var editingWordPair by remember { mutableStateOf<Pair<CaptionSegment, CaptionWord>?>(null) }

    if (showAddDialog) {
        var newText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            containerColor = FrameScopeColors.BackgroundSecondary,
            title = { Text("Add Caption Segment", color = FrameScopeColors.TextPrimary) },
            text = {
                OutlinedTextField(
                    value = newText,
                    onValueChange = { newText = it },
                    label = { Text("Caption text") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) { Text("Cancel") }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (newText.isNotBlank()) onAddSegment(newText)
                    showAddDialog = false
                }) { Text("Add", fontWeight = FontWeight.Bold) }
            }
        )
    }

    editingSegment?.let { seg ->
        var text by remember(seg.id) { mutableStateOf(seg.text) }
        var startStr by remember(seg.id) { mutableStateOf(SrtCodec.formatSrtTimestamp(seg.startMs)) }
        var endStr by remember(seg.id) { mutableStateOf(SrtCodec.formatSrtTimestamp(seg.endMs)) }
        AlertDialog(
            onDismissRequest = { editingSegment = null },
            containerColor = FrameScopeColors.BackgroundSecondary,
            title = { Text("Edit Caption Segment", color = FrameScopeColors.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text("Text") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = startStr,
                        onValueChange = { startStr = it },
                        label = { Text("Start (HH:MM:SS,mmm)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = endStr,
                        onValueChange = { endStr = it },
                        label = { Text("End (HH:MM:SS,mmm)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    onDeleteSegment(seg.id)
                    editingSegment = null
                }) { Text("Delete", color = FrameScopeColors.SpecRedText) }
            },
            confirmButton = {
                TextButton(onClick = {
                    val sMs = SrtCodec.parseSrtTimestamp(startStr) ?: seg.startMs
                    val eMs = SrtCodec.parseSrtTimestamp(endStr) ?: seg.endMs
                    onUpdateSegment(seg.id, text, sMs, eMs)
                    editingSegment = null
                }) { Text("Save", fontWeight = FontWeight.Bold) }
            }
        )
    }

    editingWordPair?.let { (seg, word) ->
        var wText by remember(word.id) { mutableStateOf(word.text) }
        var sStr by remember(word.id) { mutableStateOf(SrtCodec.formatSrtTimestamp(word.startMs)) }
        var eStr by remember(word.id) { mutableStateOf(SrtCodec.formatSrtTimestamp(word.endMs)) }
        AlertDialog(
            onDismissRequest = { editingWordPair = null },
            containerColor = FrameScopeColors.BackgroundSecondary,
            title = { Text("Edit Word & Timing", color = FrameScopeColors.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = wText,
                        onValueChange = { wText = it },
                        label = { Text("Word") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = sStr,
                        onValueChange = { sStr = it },
                        label = { Text("Start (HH:MM:SS,mmm)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = eStr,
                        onValueChange = { eStr = it },
                        label = { Text("End (HH:MM:SS,mmm)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    onDeleteWord(seg.id, word.id)
                    editingWordPair = null
                }) { Text("Delete", color = FrameScopeColors.SpecRedText) }
            },
            confirmButton = {
                TextButton(onClick = {
                    val sMs = SrtCodec.parseSrtTimestamp(sStr) ?: word.startMs
                    val eMs = SrtCodec.parseSrtTimestamp(eStr) ?: word.endMs
                    onUpdateWord(seg.id, word.id, wText, sMs, eMs)
                    editingWordPair = null
                }) { Text("Save", fontWeight = FontWeight.Bold) }
            }
        )
    }

    NeumorphicGlassCard(
        cornerRadius = 18.dp,
        elevation = 5.dp,
        modifier = Modifier.testTag("caption_segments_card")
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
                    text = "Caption Segments (${segments.size})",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = FrameScopeColors.TextPrimary
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onPrevSegment,
                        enabled = segments.isNotEmpty() && activeSegmentIndex > 0,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, contentDescription = "Previous segment")
                    }
                    IconButton(
                        onClick = onNextSegment,
                        enabled = segments.isNotEmpty() && activeSegmentIndex < segments.lastIndex,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = "Next segment")
                    }
                    IconButton(
                        onClick = { showAddDialog = true },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("caption_add_segment_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Add caption segment", tint = FrameScopeColors.SelectionBlue)
                    }
                }
            }

            if (segments.isEmpty()) {
                Text(
                    text = "No captions yet. Run Speech Recognition, import an .srt file, or tap + to add a caption manually.",
                    style = MaterialTheme.typography.bodySmall,
                    color = FrameScopeColors.TextMuted
                )
            } else {
                segments.forEachIndexed { idx, seg ->
                    val isSelected = idx == activeSegmentIndex
                    val display = CaptionTextTransformer.transform(
                        seg.text,
                        config.textOutputMode,
                        seg.detectedLanguage
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSelected) FrameScopeColors.SelectionBlueTint.copy(alpha = 0.55f) else FrameScopeColors.InnerSurface,
                        border = BorderStroke(
                            if (isSelected) 1.5.dp else 1.dp,
                            if (isSelected) FrameScopeColors.SelectionBlue else FrameScopeColors.BorderSubtle
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onSelectSegment(seg.id) }
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "#${idx + 1} • ${SrtCodec.formatSrtTimestamp(seg.startMs)} → ${SrtCodec.formatSrtTimestamp(seg.endMs)}",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = FontFamily.Default,
                                        fontFeatureSettings = "tnum",
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = FrameScopeColors.SelectionBlue,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { onToggleSegmentVisibility(seg.id) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(
                                        imageVector = if (seg.isVisible) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                                        contentDescription = "Toggle caption visibility",
                                        tint = if (seg.isVisible) FrameScopeColors.ReadyGreen else FrameScopeColors.TextMuted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { editingSegment = seg },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Edit,
                                        contentDescription = "Edit segment",
                                        tint = FrameScopeColors.TextPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            Text(
                                text = display,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = if (seg.isVisible) FrameScopeColors.TextPrimary else FrameScopeColors.TextMuted
                            )
                            if (isSelected) {
                                Text(
                                    text = "Tap any word to edit word text or timestamp:",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = FrameScopeColors.TextSecondary
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    seg.effectiveWords().forEach { w ->
                                        val wDisp = CaptionTextTransformer.transform(
                                            w.text,
                                            config.textOutputMode,
                                            seg.detectedLanguage
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = FrameScopeColors.CardSurface,
                                            border = BorderStroke(1.dp, FrameScopeColors.SelectionBlue.copy(alpha = 0.5f)),
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { editingWordPair = seg to w }
                                        ) {
                                            Text(
                                                text = wDisp,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = FrameScopeColors.TextPrimary,
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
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
    }
}

@Composable
internal fun CaptionOptionChip(
    label: String,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) FrameScopeColors.SelectionBlue else FrameScopeColors.InnerSurface,
        border = BorderStroke(
            1.dp,
            if (selected) FrameScopeColors.SelectionBlue else FrameScopeColors.BorderSubtle
        ),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            ),
            color = if (selected) Color.White else FrameScopeColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
        )
    }
}
