package com.example.framescope.ui.crop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.framescope.caption.CaptionAnimationStyle
import com.example.framescope.caption.CaptionConfig
import com.example.framescope.caption.CaptionGenerationMode
import com.example.framescope.caption.CaptionGroupingBuilder
import com.example.framescope.caption.CaptionSegment
import com.example.framescope.caption.CaptionTargetLanguage
import com.example.framescope.caption.CaptionVisibleRows
import com.example.framescope.caption.CaptionWordRef
import com.example.framescope.caption.CaptionWordStyle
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

            // Side-by-side model tabs (no extra label): 1 model -> 1 tab, 2 -> 2 side-by-side, etc.
            if (snapshot.models.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("caption_model_tabs_row")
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

            if (isImporting) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        color = FrameScopeColors.SelectionBlue,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Importing…",
                        style = MaterialTheme.typography.bodySmall,
                        color = FrameScopeColors.TextSecondary
                    )
                }
            }

            // Action row: Single multi-select Import button / Replace / Remove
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
        }
    }
}

/**
 * Language Selector Tab Card — left label "Language", right-side clickable pill
 * showing currently selected language (default: English).
 * Tapping opens a floating vertical tab menu with:
 *   1) English
 *   2) Hindi
 *   3) Bengali
 */
@Composable
internal fun CaptionLanguageTabCard(
    selectedLanguage: CaptionTargetLanguage,
    onSelectLanguage: (CaptionTargetLanguage) -> Unit,
    onOpenMenu: () -> Unit = {}
) {
    var menuExpanded by remember { mutableStateOf(false) }

    NeumorphicGlassCard(
        cornerRadius = 18.dp,
        elevation = 5.dp,
        modifier = Modifier.testTag("caption_language_card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Translate,
                    contentDescription = null,
                    tint = FrameScopeColors.SelectionBlue,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Language",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = FrameScopeColors.TextPrimary
                )
            }

            Box {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = FrameScopeColors.SelectionBlueTint,
                    border = BorderStroke(1.25.dp, FrameScopeColors.SelectionBlue),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            onOpenMenu()
                            menuExpanded = true
                        }
                        .testTag("caption_language_tab_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = selectedLanguage.label,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = FrameScopeColors.TextPrimary,
                            maxLines = 1
                        )
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "Choose language",
                            tint = FrameScopeColors.SelectionBlue,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    modifier = Modifier
                        .background(FrameScopeColors.BackgroundSecondary)
                        .border(1.dp, FrameScopeColors.BorderSubtle, RoundedCornerShape(14.dp))
                        .testTag("caption_language_floating_menu")
                ) {
                    CaptionTargetLanguage.entries.forEach { lang ->
                        val isSelected = lang == selectedLanguage
                        DropdownMenuItem(
                            text = {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = lang.label,
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                            ),
                                            color = if (isSelected) FrameScopeColors.SelectionBlue else FrameScopeColors.TextPrimary
                                        )
                                        if (lang != CaptionTargetLanguage.ENGLISH) {
                                            Text(
                                                text = lang.nativeLabel,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = FrameScopeColors.TextMuted
                                            )
                                        }
                                    }
                                    if (isSelected) {
                                        Spacer(Modifier.width(10.dp))
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = "Selected",
                                            tint = FrameScopeColors.SelectionBlue,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            },
                            onClick = {
                                menuExpanded = false
                                onSelectLanguage(lang)
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("caption_language_option_${lang.name.lowercase()}")
                        )
                    }
                }
            }
        }
    }
}

/**
 * Choose Mode Card — placed directly ABOVE Generate Speech.
 * Switches between:
 *  1) Text & Numbers (normal plain words & numbers)
 *  2) Text, Numbers, Emoji & Symbol (adds $, ?, ! and emojis beside matching words with no space, never replacing words)
 */
@Composable
internal fun CaptionChooseModeCard(
    selectedMode: CaptionGenerationMode,
    onSelectMode: (CaptionGenerationMode) -> Unit
) {
    NeumorphicGlassCard(
        cornerRadius = 18.dp,
        elevation = 5.dp,
        modifier = Modifier.testTag("caption_choose_mode_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Choose Mode",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = FrameScopeColors.TextPrimary
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CaptionGenerationMode.entries.forEach { mode ->
                    val isSelected = mode == selectedMode
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSelected) FrameScopeColors.SelectionBlueTint else FrameScopeColors.InnerSurface,
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) FrameScopeColors.SelectionBlue else FrameScopeColors.BorderSubtle
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onSelectMode(mode) }
                            .testTag("caption_mode_${mode.name.lowercase()}")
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
                                    .border(
                                        width = if (isSelected) 5.dp else 1.5.dp,
                                        color = if (isSelected) FrameScopeColors.SelectionBlue else FrameScopeColors.TextMuted,
                                        shape = CircleShape
                                    )
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                    color = FrameScopeColors.TextPrimary
                                )
                                Text(
                                    text = mode.description,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = FrameScopeColors.TextSecondary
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
 * Word Style Card — 4 casing styles: Aa aa, Aa Aa, aa aa, AA AA.
 */
@Composable
internal fun CaptionWordStyleCard(
    selectedStyle: CaptionWordStyle,
    onSelectStyle: (CaptionWordStyle) -> Unit
) {
    NeumorphicGlassCard(
        cornerRadius = 18.dp,
        elevation = 5.dp,
        modifier = Modifier.testTag("caption_word_style_card")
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
                    text = "Word Style",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = FrameScopeColors.TextPrimary
                )
                Text(
                    text = selectedStyle.description,
                    style = MaterialTheme.typography.labelSmall,
                    color = FrameScopeColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CaptionWordStyle.entries.forEach { style ->
                    val isSelected = style == selectedStyle
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) FrameScopeColors.SelectionBlue else FrameScopeColors.InnerSurface,
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) FrameScopeColors.SelectionBlue else FrameScopeColors.BorderSubtle
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelectStyle(style) }
                            .testTag("caption_word_style_${style.name.lowercase()}")
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = style.label,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                ),
                                color = if (isSelected) Color.White else FrameScopeColors.TextPrimary,
                                maxLines = 1
                            )
                        }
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
 * 5. All 10 Caption Animation Styles with conditional top-right color palette swatch
 * (visible ONLY when the selected animation style uses an accent color: Casual Display, Scrawl).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AnimationStyleCard(
    selected: CaptionAnimationStyle,
    accentColorArgb: Int,
    onSelect: (CaptionAnimationStyle) -> Unit,
    onAccentColorChange: (Int) -> Unit,
    onOpenColorPicker: () -> Unit = {}
) {
    var showColorPicker by remember { mutableStateOf(false) }

    if (showColorPicker && selected.usesAccentColor) {
        CaptionColorPickerDialog(
            initialColorArgb = accentColorArgb,
            onDismiss = { showColorPicker = false },
            onApply = { argb ->
                onAccentColorChange(argb)
                showColorPicker = false
            }
        )
    }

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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Animation Style (${CaptionAnimationStyle.entries.size} Modes)",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = FrameScopeColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                AnimatedVisibility(
                    visible = selected.usesAccentColor,
                    enter = fadeIn() + scaleIn(initialScale = 0.8f),
                    exit = fadeOut() + scaleOut(targetScale = 0.8f)
                ) {
                    ColorSwatchButton(
                        colorArgb = accentColorArgb,
                        contentDescription = "${selected.label} color",
                        testTag = "caption_animation_color_box",
                        onClick = {
                            onOpenColorPicker()
                            showColorPicker = true
                        }
                    )
                }
            }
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
 * Word View (1 to 5 words per row), Visible Rows (strictly fixed 1 to 5 rows),
 * and Caption Zoom slider strictly capped at the computed safe maximum limit.
 */
@Composable
internal fun WordViewAndRowsCard(
    wordView: CaptionWordView,
    visibleRows: CaptionVisibleRows,
    currentScale: Float,
    maxScale: Float,
    hasCaptions: Boolean,
    onSelectWordView: (CaptionWordView) -> Unit,
    onSelectVisibleRows: (CaptionVisibleRows) -> Unit,
    onScaleChanged: (Float) -> Unit,
    onScaleChangeFinished: () -> Unit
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

            if (hasCaptions) {
                HorizontalDivider(color = FrameScopeColors.BorderSubtle.copy(alpha = 0.6f))
                val safeMax = maxScale.coerceAtLeast(0.16f)
                val safeCurrent = currentScale.coerceIn(0.15f, safeMax)
                val pctOfMax = ((safeCurrent / safeMax) * 100f).toInt().coerceIn(1, 100)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Caption Zoom Limit",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = FrameScopeColors.TextPrimary
                    )
                    Text(
                        text = if (pctOfMax >= 99) "100% (Max)" else "$pctOfMax%",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = FrameScopeColors.SelectionBlue
                    )
                }
                Slider(
                    value = safeCurrent,
                    onValueChange = onScaleChanged,
                    onValueChangeFinished = onScaleChangeFinished,
                    valueRange = 0.15f..safeMax,
                    colors = SliderDefaults.colors(
                        thumbColor = FrameScopeColors.SelectionBlue,
                        activeTrackColor = FrameScopeColors.SelectionBlue,
                        inactiveTrackColor = FrameScopeColors.InsetTrack
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("caption_zoom_limit_slider")
                )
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
 * Unified Caption Segment Card — ONE continuous directly-editable paragraph box.
 * - NO pencil icon, NO + icon, NO popups/dialogs/tabs
 * - Tapping directly anywhere in the text opens the keyboard right in place
 * - NO line breaks, NO line gaps, NO timestamps
 */
@Composable
internal fun CaptionSegmentsEditorCard(
    segments: List<CaptionSegment>,
    config: CaptionConfig,
    onBeginParagraphEdit: () -> Unit,
    onUpdateParagraphLive: (String) -> Unit,
    onCommitParagraphEdit: () -> Unit
) {
    val paragraphText = remember(segments, config.generationMode, config.wordStyle) {
        CaptionGroupingBuilder.buildContinuousParagraph(
            segments = segments,
            config = config,
            onlyVisibleSegments = true
        )
    }

    var isFocused by remember { mutableStateOf(false) }
    var textFieldValue by remember {
        mutableStateOf(
            TextFieldValue(
                text = paragraphText,
                selection = TextRange(paragraphText.length)
            )
        )
    }

    // Sync external updates (Generate Speech, SRT import, Choose Mode, Word Style)
    // only while the user is NOT actively typing, so cursor never jumps.
    LaunchedEffect(paragraphText, isFocused) {
        if (!isFocused && textFieldValue.text != paragraphText) {
            textFieldValue = TextFieldValue(
                text = paragraphText,
                selection = TextRange(paragraphText.length)
            )
        }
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
            Text(
                text = "Caption Segment",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = FrameScopeColors.TextPrimary
            )

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = FrameScopeColors.InnerSurface,
                border = BorderStroke(
                    width = if (isFocused) 1.5.dp else 1.dp,
                    color = if (isFocused) FrameScopeColors.SelectionBlue else FrameScopeColors.BorderSubtle
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("caption_segments_unified_card")
            ) {
                BasicTextField(
                    value = textFieldValue,
                    onValueChange = { next ->
                        val textChanged = next.text != textFieldValue.text
                        textFieldValue = next
                        if (textChanged) {
                            onUpdateParagraphLive(next.text)
                        }
                    },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.Medium,
                        lineHeight = 22.sp,
                        color = FrameScopeColors.TextPrimary
                    ),
                    cursorBrush = SolidColor(FrameScopeColors.SelectionBlue),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 76.dp)
                        .padding(horizontal = 12.dp, vertical = 11.dp)
                        .onFocusChanged { focusState ->
                            val nowFocused = focusState.isFocused
                            if (nowFocused && !isFocused) {
                                onBeginParagraphEdit()
                            } else if (!nowFocused && isFocused) {
                                onCommitParagraphEdit()
                            }
                            isFocused = nowFocused
                        }
                        .testTag("caption_segments_inline_input"),
                    decorationBox = { innerTextField ->
                        Box(modifier = Modifier.fillMaxWidth()) {
                            if (textFieldValue.text.isEmpty()) {
                                Text(
                                    text = "Tap here to type or edit captions",
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        lineHeight = 22.sp
                                    ),
                                    color = FrameScopeColors.TextMuted
                                )
                            }
                            innerTextField()
                        }
                    }
                )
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
