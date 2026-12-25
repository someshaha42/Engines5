package com.example.framescope.ui

import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.text.format.DateFormat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.framescope.R
import com.example.framescope.crop.rememberVideoMetadataDetails
import com.example.framescope.data.RecordedVideo
import com.example.framescope.ui.components.AeroGlassBackground
import com.example.framescope.ui.components.NeumorphicGlassCard
import com.example.framescope.ui.components.NeumorphicIconButton
import com.example.framescope.ui.components.neumorphicShadow
import com.example.framescope.ui.theme.FrameScopeColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun RecordedVideosScreen(
    viewModel: HomeViewModel,
    onBack: () -> Unit,
    onPlayVideo: (String) -> Unit
) {
    val context = LocalContext.current
    val recordings by viewModel.recordings.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    var pendingDelete by remember { mutableStateOf<RecordedVideo?>(null) }
    var viewingVideoInfo by remember { mutableStateOf<RecordedVideo?>(null) }

    LaunchedEffect(Unit) {
        viewModel.refreshRecordings()
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = FrameScopeColors.BackgroundSecondary,
            title = { Text("Delete Video?", color = FrameScopeColors.TextPrimary) },
            text = {
                Text(
                    text = "Remove ${target.fileName} from FrameScope storage?",
                    color = FrameScopeColors.TextSecondary
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteVideo(target.filePath)
                        pendingDelete = null
                    }
                ) {
                    Text("Delete", color = FrameScopeColors.RecordRed, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("Cancel", color = FrameScopeColors.TextSecondary)
                }
            }
        )
    }

    viewingVideoInfo?.let { video ->
        val metadata = rememberVideoMetadataDetails(
            context = context,
            filePathOrUri = video.filePath,
            fallbackWidth = video.width,
            fallbackHeight = video.height,
            fallbackBitrateBps = video.bitrateBps,
            fallbackSizeBytes = video.sizeBytes
        )

        AlertDialog(
            onDismissRequest = { viewingVideoInfo = null },
            containerColor = FrameScopeColors.BackgroundSecondary,
            shape = RoundedCornerShape(20.dp),
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        tint = FrameScopeColors.SelectionBlue,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = "Metadata Info",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = FrameScopeColors.TextPrimary
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column {
                        Text("Bitrate", style = MaterialTheme.typography.labelSmall, color = FrameScopeColors.TextMuted)
                        Text(metadata.bitrateText, style = MaterialTheme.typography.bodyMedium, color = FrameScopeColors.TextPrimary)
                    }
                    Column {
                        Text("Codec", style = MaterialTheme.typography.labelSmall, color = FrameScopeColors.TextMuted)
                        Text(metadata.codecText, style = MaterialTheme.typography.bodyMedium, color = FrameScopeColors.TextPrimary)
                    }
                    Column {
                        Text("Size", style = MaterialTheme.typography.labelSmall, color = FrameScopeColors.TextMuted)
                        Text(metadata.sizeText, style = MaterialTheme.typography.bodyMedium, color = FrameScopeColors.TextPrimary)
                    }
                    Column {
                        Text("Resolution", style = MaterialTheme.typography.labelSmall, color = FrameScopeColors.TextMuted)
                        Text(metadata.resolutionText, style = MaterialTheme.typography.bodyMedium, color = FrameScopeColors.TextPrimary)
                    }
                    Column {
                        Text("Audio Channel", style = MaterialTheme.typography.labelSmall, color = FrameScopeColors.TextMuted)
                        Text(metadata.audioChannelText, style = MaterialTheme.typography.bodyMedium, color = FrameScopeColors.TextPrimary)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewingVideoInfo = null }) {
                    Text("Close", color = FrameScopeColors.SelectionBlue, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    AeroGlassBackground {
        Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = {
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier.navigationBarsPadding()
                )
            },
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
                        modifier = Modifier.testTag("videos_back_button")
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
                        text = "Videos (${recordings.size})",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = FrameScopeColors.TextPrimary
                    )
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .navigationBarsPadding(),
                contentAlignment = Alignment.TopCenter
            ) {
                if (recordings.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(28.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        NeumorphicGlassCard(
                            modifier = Modifier.widthIn(max = 360.dp),
                            cornerRadius = 26.dp,
                            elevation = 7.dp
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 32.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(64.dp)
                                        .neumorphicShadow(
                                            cornerRadius = 20.dp,
                                            elevation = 4.dp,
                                            lightColor = FrameScopeColors.NeuShadowLight,
                                            darkColor = FrameScopeColors.NeuShadowDark
                                        )
                                        .clip(RoundedCornerShape(20.dp))
                                        .background(FrameScopeColors.InnerSurface)
                                        .border(1.dp, FrameScopeColors.GlassRimTop, RoundedCornerShape(20.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.VideoLibrary,
                                        contentDescription = null,
                                        tint = FrameScopeColors.SelectionBlue,
                                        modifier = Modifier.size(32.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(18.dp))
                                Text(
                                    text = "No videos yet",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = FrameScopeColors.TextPrimary,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "Recorded screen videos and Crop Tool exported videos will appear here.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = FrameScopeColors.TextSecondary,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item { Spacer(modifier = Modifier.height(4.dp)) }

                        itemsIndexed(recordings, key = { _, v -> v.filePath }) { index, video ->
                            UniversalVideoItemCard(
                                video = video,
                                index = index,
                                onPlay = { onPlayVideo(video.filePath) },
                                onInfo = { viewingVideoInfo = video },
                                onShare = {
                                    val shareFile = File(video.filePath)
                                    if (shareFile.exists() && shareFile.length() > 0L) {
                                        runCatching {
                                            val uri = FileProvider.getUriForFile(
                                                context,
                                                "${context.packageName}.fileprovider",
                                                shareFile
                                            )
                                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                type = "video/mp4"
                                                putExtra(Intent.EXTRA_STREAM, uri)
                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            }
                                            context.startActivity(Intent.createChooser(shareIntent, "Share Video"))
                                        }
                                    }
                                },
                                onExport = {
                                    coroutineScope.launch {
                                        val success = viewModel.exportVideoToGallery(video.filePath)
                                        if (success) {
                                            snackbarHostState.showSnackbar("Saved to Movies gallery")
                                        } else {
                                            snackbarHostState.showSnackbar("Failed to save to gallery")
                                        }
                                    }
                                },
                                onDelete = { pendingDelete = video }
                            )
                        }

                        item { Spacer(modifier = Modifier.height(24.dp)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun UniversalVideoItemCard(
    video: RecordedVideo,
    index: Int,
    onPlay: () -> Unit,
    onInfo: () -> Unit,
    onShare: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    var thumbBitmap by remember(video.filePath) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(video.filePath) {
        withContext(Dispatchers.IO) {
            val file = File(video.filePath)
            if (file.exists() && file.length() > 0L) {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(video.filePath)
                    thumbBitmap = retriever.getScaledFrameAtTime(
                        0L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        160,
                        160
                    ) ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                } catch (_: Throwable) {
                } finally {
                    runCatching { retriever.release() }
                }
            }
        }
    }

    val durSizeText = remember(video.durationMs, video.sizeBytes) {
        val dur = formatDuration(video.durationMs)
        val size = formatFileSize(video.sizeBytes)
        "$dur • $size"
    }

    val originTimeText = remember(video.isCropExport, video.createdAtMs) {
        val origin = if (video.isCropExport) "Crop Export" else "Screen Recording"
        val timePattern = if (DateFormat.is24HourFormat(context)) "HH:mm • d MMM" else "h:mm a • d MMM"
        val dateStr = SimpleDateFormat(timePattern, Locale.getDefault()).format(Date(video.createdAtMs))
        "$origin • $dateStr"
    }

    NeumorphicGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("recorded_video_card_$index"),
        cornerRadius = 20.dp,
        elevation = 5.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            // Main Top Row: Thumbnail + Info (Name, Duration, Size, Origin) + Action Buttons (Info + Play)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onPlay),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Video Thumbnail
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(FrameScopeColors.ElevatedSurface),
                    contentAlignment = Alignment.Center
                ) {
                    if (thumbBitmap != null) {
                        Image(
                            bitmap = thumbBitmap!!.asImageBitmap(),
                            contentDescription = video.fileName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Videocam,
                            contentDescription = null,
                            tint = FrameScopeColors.SelectionBlue,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                // Title and Details Column
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = video.fileName,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = FrameScopeColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = durSizeText,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.Medium
                        ),
                        color = FrameScopeColors.SelectionBlue,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = originTimeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = FrameScopeColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Info Button + Play Button
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = FrameScopeColors.ElevatedSurface,
                        border = BorderStroke(1.dp, FrameScopeColors.BorderSubtle),
                        modifier = Modifier
                            .size(38.dp)
                            .minimumInteractiveComponentSize()
                            .clip(CircleShape)
                            .clickable(onClick = onInfo)
                            .testTag("video_info_button_$index")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.Info,
                                contentDescription = "Video info",
                                tint = FrameScopeColors.SelectionBlue,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }

                    Surface(
                        shape = CircleShape,
                        color = FrameScopeColors.SelectionBlueTint,
                        border = BorderStroke(1.25.dp, FrameScopeColors.SelectionBlue),
                        modifier = Modifier
                            .size(44.dp)
                            .minimumInteractiveComponentSize()
                            .clip(CircleShape)
                            .clickable(onClick = onPlay)
                            .testTag("video_play_button_$index")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "Play video",
                                tint = FrameScopeColors.SelectionBlue,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(
                thickness = 1.dp,
                color = FrameScopeColors.BorderSubtle.copy(alpha = 0.6f)
            )
            Spacer(modifier = Modifier.height(6.dp))

            // Bottom Action Bar: Remove on the LEFT, Share & Download on the RIGHT
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = FrameScopeColors.SpecRedContainer.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, FrameScopeColors.SpecRedBorder),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onDelete)
                        .testTag("delete_video_button_$index")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Remove",
                            tint = FrameScopeColors.SpecRedText,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "Remove",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.5.sp
                            ),
                            color = FrameScopeColors.SpecRedText,
                            maxLines = 1
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    NeumorphicIconButton(
                        onClick = onExport,
                        size = 36.dp,
                        modifier = Modifier.testTag("save_video_button_$index")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SaveAlt,
                            contentDescription = "Save to Movies gallery",
                            tint = FrameScopeColors.TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = FrameScopeColors.ElevatedSurface,
                        border = BorderStroke(1.dp, FrameScopeColors.BorderSubtle),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onShare)
                            .testTag("share_video_button_$index")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = "Share",
                                tint = FrameScopeColors.SelectionBlue,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "Share",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 11.5.sp
                                ),
                                color = FrameScopeColors.TextPrimary,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format(Locale.getDefault(), "%02d:%02d", mins, secs)
}

private fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1000.0) {
        String.format(Locale.getDefault(), "%.2f GB", mb / 1024.0)
    } else {
        String.format(Locale.getDefault(), "%.1f MB", mb)
    }
}

private fun formatDateTime(createdAtMs: Long, context: android.content.Context): String {
    val locale = Locale.getDefault()
    val pattern = DateFormat.getBestDateTimePattern(locale, "MMMdHm")
    return SimpleDateFormat(pattern, locale).format(Date(createdAtMs))
}
