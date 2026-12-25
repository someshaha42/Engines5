package com.example.framescope.crop

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class VideoMetadataDetails(
    val bitrateText: String,
    val codecText: String,
    val sizeText: String,
    val resolutionText: String,
    val audioChannelText: String
)

fun mapVideoCodecLabel(mime: String?): String {
    if (mime.isNullOrBlank()) return "N/A"
    val lower = mime.lowercase(Locale.US)
    return when {
        lower.contains("avc") || lower.contains("h264") -> "H.264 (AVC)"
        lower.contains("hevc") || lower.contains("h265") -> "H.265 (HEVC)"
        lower.contains("vp8") -> "VP8"
        lower.contains("vp9") -> "VP9"
        lower.contains("av01") || lower.contains("av1") -> "AV1"
        lower.contains("mp4v") -> "MPEG-4"
        lower.startsWith("video/") -> lower.substringAfter("video/").uppercase(Locale.US)
        lower.startsWith("image/") -> lower.substringAfter("image/").uppercase(Locale.US)
        else -> mime.uppercase(Locale.US)
    }
}

fun formatMetadataBitrate(bps: Long?): String {
    if (bps == null || bps <= 0L) return "N/A"
    return if (bps >= 1_000_000L) {
        String.format(Locale.getDefault(), "%.1f Mbps", bps / 1_000_000.0)
    } else {
        val kbps = (bps / 1_000L).coerceAtLeast(1L)
        "$kbps kbps"
    }
}

fun formatMetadataSize(bytes: Long?): String {
    if (bytes == null || bytes <= 0L) return "N/A"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    val locale = Locale.getDefault()
    return when {
        gb >= 1.0 -> String.format(locale, "%.2f GB", gb)
        mb >= 1.0 -> String.format(locale, "%.1f MB", mb)
        kb >= 1.0 -> String.format(locale, "%.1f KB", kb)
        else -> "$bytes B"
    }
}

fun formatAudioChannelLabel(channelCount: Int?, hasAudioTrack: Boolean): String {
    if (!hasAudioTrack) return "No Audio"
    return when (channelCount) {
        null -> "Audio"
        0 -> "No Audio"
        1 -> "1 (Mono)"
        2 -> "2 (Stereo)"
        else -> "$channelCount Channels"
    }
}

fun inspectVideoMetadata(
    context: Context,
    filePathOrUri: String?,
    fallbackWidth: Int = 0,
    fallbackHeight: Int = 0,
    fallbackBitrateBps: Long = 0L,
    fallbackSizeBytes: Long = 0L,
    isImage: Boolean = false
): VideoMetadataDetails {
    var rawWidth = fallbackWidth
    var rawHeight = fallbackHeight
    var rotation = 0
    var durationMs = 0L
    var bitrate = fallbackBitrateBps
    var sizeBytes = fallbackSizeBytes
    var codec = if (isImage) "Image" else "N/A"
    var audioChannels = if (isImage) "N/A" else "No Audio"
    var foundVideo = false
    var foundAudio = false

    if (!filePathOrUri.isNullOrBlank()) {
        val parsedUri = runCatching { Uri.parse(filePathOrUri) }.getOrNull()
        val isContentUri = parsedUri?.scheme.equals("content", ignoreCase = true)
        val localFile = when {
            isContentUri -> null
            parsedUri?.scheme.equals("file", ignoreCase = true) -> parsedUri?.path?.let { File(it) }
            else -> File(filePathOrUri)
        }

        if (localFile != null && localFile.exists() && localFile.length() > 0L) {
            sizeBytes = localFile.length()
        } else if (isContentUri && parsedUri != null && sizeBytes <= 0L) {
            runCatching {
                context.contentResolver.query(
                    parsedUri,
                    arrayOf(OpenableColumns.SIZE),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (idx >= 0 && !cursor.isNull(idx)) {
                            val queried = cursor.getLong(idx)
                            if (queried > 0L) sizeBytes = queried
                        }
                    }
                }
            }
        }

        if (isImage) {
            val mime = if (isContentUri && parsedUri != null) {
                runCatching { context.contentResolver.getType(parsedUri) }.getOrNull()
            } else null
            val ext = localFile?.extension ?: parsedUri?.lastPathSegment?.substringAfterLast('.', "")
            codec = when {
                !mime.isNullOrBlank() -> mapVideoCodecLabel(mime)
                !ext.isNullOrBlank() -> ext.uppercase(Locale.US)
                else -> "Image"
            }
        } else {
            val extractor = MediaExtractor()
            try {
                if (isContentUri && parsedUri != null) {
                    extractor.setDataSource(context, parsedUri, null)
                } else {
                    extractor.setDataSource(localFile?.absolutePath ?: filePathOrUri)
                }
                for (i in 0 until extractor.trackCount) {
                    val format = extractor.getTrackFormat(i)
                    val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                    if (mime.startsWith("video/") && !foundVideo) {
                        foundVideo = true
                        codec = mapVideoCodecLabel(mime)
                        if (format.containsKey(MediaFormat.KEY_WIDTH)) {
                            val w = format.getInteger(MediaFormat.KEY_WIDTH)
                            if (w > 0) rawWidth = w
                        }
                        if (format.containsKey(MediaFormat.KEY_HEIGHT)) {
                            val h = format.getInteger(MediaFormat.KEY_HEIGHT)
                            if (h > 0) rawHeight = h
                        }
                        if (format.containsKey(MediaFormat.KEY_ROTATION)) {
                            rotation = runCatching { format.getInteger(MediaFormat.KEY_ROTATION) }.getOrDefault(0)
                        }
                        if (format.containsKey(MediaFormat.KEY_DURATION)) {
                            durationMs = runCatching { format.getLong(MediaFormat.KEY_DURATION) / 1_000L }.getOrDefault(0L)
                        }
                        if (format.containsKey(MediaFormat.KEY_BIT_RATE)) {
                            val br = runCatching { format.getInteger(MediaFormat.KEY_BIT_RATE).toLong() }.getOrDefault(0L)
                            if (br > 0L) bitrate = br
                        }
                    } else if (mime.startsWith("audio/") && !foundAudio) {
                        foundAudio = true
                        val ch = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            runCatching { format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrNull()
                        } else null
                        audioChannels = formatAudioChannelLabel(ch, hasAudioTrack = true)
                    }
                }
            } catch (_: Throwable) {
            } finally {
                runCatching { extractor.release() }
            }

            if (rawWidth <= 0 || rawHeight <= 0 || bitrate <= 0L || rotation == 0 || !foundAudio) {
                val retriever = MediaMetadataRetriever()
                try {
                    if (isContentUri && parsedUri != null) {
                        retriever.setDataSource(context, parsedUri)
                    } else {
                        retriever.setDataSource(localFile?.absolutePath ?: filePathOrUri)
                    }
                    if (rawWidth <= 0) {
                        val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                        if (w > 0) rawWidth = w
                    }
                    if (rawHeight <= 0) {
                        val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                        if (h > 0) rawHeight = h
                    }
                    if (rotation == 0) {
                        rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                    }
                    if (durationMs <= 0L) {
                        durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    }
                    if (bitrate <= 0L) {
                        val br = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull() ?: 0L
                        if (br > 0L) bitrate = br
                    }
                    if (!foundAudio) {
                        val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
                        if (hasAudio.equals("yes", ignoreCase = true)) {
                            foundAudio = true
                            audioChannels = "Audio"
                        }
                    }
                } catch (_: Throwable) {
                } finally {
                    runCatching { retriever.release() }
                }
            }

            if (bitrate <= 0L && sizeBytes > 0L && durationMs > 0L) {
                bitrate = (sizeBytes * 8_000L) / durationMs
            }
        }
    }

    val isRotated = ((rotation % 360) + 360) % 360 in listOf(90, 270)
    val displayWidth = if (isRotated && rawWidth > 0 && rawHeight > 0) rawHeight else rawWidth
    val displayHeight = if (isRotated && rawWidth > 0 && rawHeight > 0) rawWidth else rawHeight

    val resFormatted = if (displayWidth > 0 && displayHeight > 0) "$displayWidth × $displayHeight" else "N/A"

    return VideoMetadataDetails(
        bitrateText = if (isImage) "N/A" else formatMetadataBitrate(bitrate),
        codecText = codec,
        sizeText = formatMetadataSize(sizeBytes),
        resolutionText = resFormatted,
        audioChannelText = if (isImage) "N/A" else audioChannels
    )
}

@Composable
fun rememberVideoMetadataDetails(
    context: Context,
    filePathOrUri: String?,
    fallbackWidth: Int = 0,
    fallbackHeight: Int = 0,
    fallbackBitrateBps: Long = 0L,
    fallbackSizeBytes: Long = 0L,
    isImage: Boolean = false
): VideoMetadataDetails {
    val initial = VideoMetadataDetails(
        bitrateText = if (isImage) "N/A" else formatMetadataBitrate(fallbackBitrateBps),
        codecText = if (isImage) "Image" else "N/A",
        sizeText = formatMetadataSize(fallbackSizeBytes),
        resolutionText = if (fallbackWidth > 0 && fallbackHeight > 0) "$fallbackWidth × $fallbackHeight" else "N/A",
        audioChannelText = if (isImage) "N/A" else "Checking…"
    )
    val details by produceState(
        initialValue = initial,
        key1 = filePathOrUri,
        key2 = fallbackWidth,
        key3 = fallbackHeight
    ) {
        value = withContext(Dispatchers.IO) {
            inspectVideoMetadata(
                context = context,
                filePathOrUri = filePathOrUri,
                fallbackWidth = fallbackWidth,
                fallbackHeight = fallbackHeight,
                fallbackBitrateBps = fallbackBitrateBps,
                fallbackSizeBytes = fallbackSizeBytes,
                isImage = isImage
            )
        }
    }
    return details
}
