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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.framescope.caption.CaptionAnimationStyle
import com.example.framescope.caption.CaptionConfig
import com.example.framescope.caption.CaptionGroupedPage
import com.example.framescope.caption.CaptionGroupingBuilder
import com.example.framescope.caption.CaptionSegment
import com.example.framescope.caption.CaptionVisibleRows
import com.example.framescope.caption.CaptionWordRef
import com.example.framescope.caption.CaptionWordView
import com.example.framescope.caption.SrtCodec
import com.example.framescope.caption.WhisperModelManager
import com.example.framescope.caption.WhisperModelSnapshot
import com.example.framescope.crop.CropExportJob
import com.example.framescope.crop.CropExportJobStatus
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
 * 1. Whisper.cpp GGML Model Options Card
 * User imports ggml-small.en-q8_0.bin or ggml-base.en-q8_0.bin directly from device storage.
 * Zero bundled models, zero optional dependency pickers, fixed English mode (en-US / en / en-GB).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WhisperModelOptionsCard(
    snapshot: WhisperModelSnapshot,
    isImporting: Boolean,
    onImportModel: () -> Unit,
    onReplaceModel: (String) -> Unit,
    onSelectModel: (String) -> Unit,
    onRemoveModel: (String) -> Unit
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
            Text(
                text = "Whisper Model (.bin)",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = FrameScopeColors.TextPrimary
            )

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
                        text = "Importing & validating GGML .bin model…",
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
                                text = selected.quantization,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = FrameScopeColors.ReadyGreen
                            )
                        }
                        Text(
                            text = "File: ${selected.fileName} • ${WhisperModelManager.formatFileSize(selected.sizeBytes)} • SHA: ${selected.sha256Prefix}",
                            style = MaterialTheme.typography.labelSmall,
                            color = FrameScopeColors.TextSecondary,
                            maxLines = 2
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
                        text = "Import ggml-small.en-q8_0.bin or ggml-base.en-q8_0.bin from your device storage to run offline Whisper speech-to-caption directly on this phone.",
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
        }
    }
}

/**
 * 2. Combined Speech Generation & Green Screen MP4 Export Card
 * Houses the single "Generate Speech" action and the "Export Green Screen MP4" action + live job progress.
 */
@Composable
internal fun SpeechAndExportCard(
    isRecognizing: Boolean,
    progress: Float,
    statusText: String,
    engineNote: String?,
    outputWidth: Int,
    outputHeight: Int,
    exportJobs: List<CropExportJob>,
    onStartSpeech: () -> Unit,
    onCancelSpeech: () -> Unit,
    onExportGreenScreen: () -> Unit,
    onCancelExport: (String) -> Unit,
    onDismissExport: (String) -> Unit,
    onOpenExportedVideo: (String) -> Unit
) {
    NeumorphicGlassCard(
        cornerRadius = 18.dp,
        elevation = 5.dp,
        accentBorder = if (isRecognizing) FrameScopeColors.SelectionBlue else null,
        modifier = Modifier.testTag("caption_asr_and_export_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Generate & Export",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = FrameScopeColors.TextPrimary
                )
            }

            if (isRecognizing) {
                val pct = (progress * 100f).toInt().coerceIn(0, 100)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = statusText.ifBlank { "Generating speech…" },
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
                    onClick = onCancelSpeech,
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
                    onClick = onStartSpeech,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = FrameScopeColors.SelectionBlue),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("caption_generate_asr_button")
                ) {
                    Icon(Icons.Rounded.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Generate Speech", fontWeight = FontWeight.Bold)
                }
            }

            if (!engineNote.isNullOrBlank()) {
                Text(
                    text = engineNote,
                    style = MaterialTheme.typography.labelSmall,
                    color = FrameScopeColors.TextSecondary
                )
            }

            HorizontalDivider(color = FrameScopeColors.BorderSubtle.copy(alpha = 0.6f))

            Button(
                onClick = onExportGreenScreen,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(containerColor = FrameScopeColors.ReadyGreen.copy(alpha = 0.92f)),
                contentPadding = PaddingValues(vertical = 12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .shadow(6.dp, RoundedCornerShape(50), ambientColor = FrameScopeColors.ReadyGreen.copy(alpha = 0.35f))
                    .testTag("caption_export_button")
            ) {
                Icon(
                    Icons.Rounded.Subtitles,
                    contentDescription = null,
                    tint = Color(0xFF0A1410),
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Export Green Screen MP4 (${outputWidth}×${outputHeight})",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = Color(0xFF0A1410)
                )
            }

            exportJobs.forEach { job ->
                val pct = (job.progress * 100f).toInt().coerceIn(0, 100)
                val color = when (job.status) {
                    CropExportJobStatus.COMPLETED -> FrameScopeColors.ReadyGreen
                    CropExportJobStatus.FAILED -> FrameScopeColors.SpecRedText
                    CropExportJobStatus.RUNNING -> FrameScopeColors.SelectionBlue
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = FrameScopeColors.InnerSurface,
                    border = BorderStroke(1.dp, color.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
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
                                text = job.statusText,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = FrameScopeColors.TextPrimary,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "$pct%",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = color
                            )
                        }
                        LinearProgressIndicator(
                            progress = { job.progress.coerceIn(0f, 1f) },
                            color = color,
                            trackColor = FrameScopeColors.InsetTrack,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(50))
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            when (job.status) {
                                CropExportJobStatus.RUNNING -> {
                                    TextButton(onClick = { onCancelExport(job.jobId) }) {
                                        Text("Cancel", color = FrameScopeColors.SpecRedText)
                                    }
                                }
                                CropExportJobStatus.COMPLETED -> {
                                    val path = job.outputPath
                                    if (path != null) {
                                        TextButton(onClick = { onOpenExportedVideo(path) }) {
                                            Text("Open", color = FrameScopeColors.ReadyGreen, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    TextButton(onClick = { onDismissExport(job.jobId) }) {
                                        Text("Dismiss")
                                    }
                                }
                                CropExportJobStatus.FAILED -> {
                                    TextButton(onClick = { onDismissExport(job.jobId) }) {
                                        Text("Dismiss")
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
 * Word View (1 to 5 words per row) & Visible Rows (strictly fixed 1 to 5 rows).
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
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Word View",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = FrameScopeColors.TextPrimary
                )
                Text(
                    text = "${wordView.maxWordsPerWindow} word(s) per row",
                    style = MaterialTheme.typography.labelSmall,
                    color = FrameScopeColors.TextSecondary
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Visible Rows",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = FrameScopeColors.TextPrimary
                )
                Text(
                    text = "Fixed ${visibleRows.rowCount} row(s)",
                    style = MaterialTheme.typography.labelSmall,
                    color = FrameScopeColors.SelectionBlue
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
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
 * Caption Segments Editor mirroring exact Word View (1..5) x Visible Rows (1..5) grouping.
 * - Clean plain text lines per row inside each card
 * - NO timestamps displayed in the list
 * - NO mini bordered chips around individual words
 */
@Composable
internal fun CaptionSegmentsEditorCard(
    segments: List<CaptionSegment>,
    currentPositionMs: Long,
    config: CaptionConfig,
    onSeekToMs: (Long) -> Unit,
    onAddSegment: (String) -> Unit,
    onUpdatePageWords: (List<Pair<CaptionWordRef, String>>) -> Unit,
    onDeletePageWords: (List<CaptionWordRef>) -> Unit
) {
    val pages = remember(segments, config.wordView, config.visibleRows) {
        CaptionGroupingBuilder.buildPages(
            segments = segments,
            config = config,
            onlyVisibleSegments = true
        )
    }
    val activePageIndex = remember(pages, currentPositionMs) {
        CaptionGroupingBuilder.findActivePageIndex(pages, currentPositionMs)
    }

    var showAddDialog by remember { mutableStateOf(false) }
    var editingPage by remember { mutableStateOf<CaptionGroupedPage?>(null) }

    if (showAddDialog) {
        var newText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            containerColor = FrameScopeColors.BackgroundSecondary,
            title = { Text("Add Caption", color = FrameScopeColors.TextPrimary) },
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

    editingPage?.let { page ->
        val flatRefs = remember(page) { page.allWords }
        val wordInputs = remember(page) {
            mutableStateListOf<String>().apply {
                addAll(flatRefs.map { it.displayText })
            }
        }
        AlertDialog(
            onDismissRequest = { editingPage = null },
            containerColor = FrameScopeColors.BackgroundSecondary,
            title = { Text("Edit Caption", color = FrameScopeColors.TextPrimary) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    flatRefs.forEachIndexed { idx, _ ->
                        OutlinedTextField(
                            value = wordInputs[idx],
                            onValueChange = { wordInputs[idx] = it },
                            singleLine = true,
                            label = if (flatRefs.size > 1) {
                                { Text("Word ${idx + 1}") }
                            } else {
                                { Text("Text") }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    onDeletePageWords(flatRefs)
                    editingPage = null
                }) { Text("Delete", color = FrameScopeColors.SpecRedText) }
            },
            confirmButton = {
                TextButton(onClick = {
                    val updates = flatRefs.mapIndexed { idx, ref -> ref to wordInputs[idx] }
                    onUpdatePageWords(updates)
                    editingPage = null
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
                    text = "Caption Segments (${pages.size})",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = FrameScopeColors.TextPrimary
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            val prev = pages.getOrNull((activePageIndex - 1).coerceAtLeast(0))
                            if (prev != null) onSeekToMs(prev.startMs)
                        },
                        enabled = pages.isNotEmpty() && activePageIndex > 0,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, contentDescription = "Previous caption")
                    }
                    IconButton(
                        onClick = {
                            val next = pages.getOrNull((activePageIndex + 1).coerceAtMost(pages.lastIndex))
                            if (next != null) onSeekToMs(next.startMs)
                        },
                        enabled = pages.isNotEmpty() && activePageIndex < pages.lastIndex,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = "Next caption")
                    }
                    IconButton(
                        onClick = { showAddDialog = true },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("caption_add_segment_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Add caption", tint = FrameScopeColors.SelectionBlue)
                    }
                }
            }

            if (pages.isEmpty()) {
                Text(
                    text = "No captions yet. Tap Generate Speech, import an .srt file, or tap + to add text.",
                    style = MaterialTheme.typography.bodySmall,
                    color = FrameScopeColors.TextMuted
                )
            } else {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = FrameScopeColors.InnerSurface,
                    border = BorderStroke(1.dp, FrameScopeColors.BorderSubtle),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .testTag("caption_segments_unified_card")
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        pages.forEachIndexed { idx, page ->
                            val isSelected = idx == activePageIndex
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        if (isSelected) FrameScopeColors.SelectionBlueTint.copy(alpha = 0.52f)
                                        else Color.Transparent
                                    )
                                    .clickable { onSeekToMs(page.startMs) }
                                    .padding(start = 12.dp, end = 2.dp)
                                    .testTag("caption_page_card_$idx"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(vertical = 4.dp),
                                    verticalArrangement = Arrangement.spacedBy(0.dp)
                                ) {
                                    page.rows.forEach { row ->
                                        Text(
                                            text = row.lineText,
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                lineHeight = 19.sp
                                            ),
                                            color = FrameScopeColors.TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { editingPage = page },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("caption_edit_page_$idx")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Edit,
                                        contentDescription = "Edit caption",
                                        tint = if (isSelected) FrameScopeColors.SelectionBlue else FrameScopeColors.TextSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            if (idx < pages.lastIndex) {
                                HorizontalDivider(
                                    thickness = 0.5.dp,
                                    color = FrameScopeColors.BorderSubtle.copy(alpha = 0.45f)
                                )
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
