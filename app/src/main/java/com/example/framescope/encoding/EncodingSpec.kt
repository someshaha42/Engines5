package com.example.framescope.encoding

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import java.util.Locale

enum class EncodingTab(
    val mimeType: String,
    val displayName: String,
    val shortName: String,
    val defaultBitrateMbps: Float
) {
    H265(
        mimeType = MediaFormat.MIMETYPE_VIDEO_HEVC,
        displayName = "H.265 (HEVC)",
        shortName = "H.265",
        defaultBitrateMbps = 30f
    )
}

object EncodingSpec {
    const val DEFAULT_BITRATE_MBPS = 30f
    const val DEFAULT_BITRATE_BPS = 30_000_000
    const val AUDIO_MIME = MediaFormat.MIMETYPE_AUDIO_AAC
    const val AUDIO_SAMPLE_RATE = 48_000
    const val AUDIO_CHANNEL_COUNT = 1
    const val AUDIO_BITRATE = 128_000

    fun formatBitrateMbps(mbps: Float): String {
        return String.format(Locale.US, "%.3f", mbps)
            .trimEnd('0')
            .trimEnd('.')
            .ifEmpty { "0" }
    }

    /**
     * Queries the device's highest-priority hardware-accelerated Surface encoder for its
     * exact maximum supported bitrate (no app-side minimum/maximum limits).
     */
    fun queryMaxHardwareBitrateBps(mimeType: String = EncodingTab.H265.mimeType): Int {
        val infos = runCatching { MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos }
            .getOrNull() ?: return DEFAULT_BITRATE_BPS

        val bestUpper = infos
            .asSequence()
            .filter { info ->
                !info.isAlias &&
                    info.isEncoder &&
                    info.isHardwareAccelerated &&
                    !info.isSoftwareOnly &&
                    info.supportedTypes.any { it.equals(mimeType, ignoreCase = true) }
            }
            .sortedByDescending { if (it.isVendor) 1 else 0 }
            .mapNotNull { info ->
                val caps = runCatching { info.getCapabilitiesForType(mimeType) }.getOrNull()
                    ?: return@mapNotNull null
                if (MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface !in caps.colorFormats) {
                    return@mapNotNull null
                }
                caps.videoCapabilities?.bitrateRange?.upper?.takeIf { it > 0 }
            }
            .maxOrNull()

        return bestUpper ?: DEFAULT_BITRATE_BPS
    }
    const val DEFAULT_I_FRAME_INTERVAL_SECONDS = 5
    const val DEFAULT_KEYFRAME_INTERVAL_SECONDS = 5
    const val DEFAULT_IDR_INTERVAL_SECONDS = 5
    const val DEFAULT_B_FRAMES = 5
    const val DEFAULT_FRAME_INTERVAL_MS = 15.38f
    const val DEFAULT_PORTRAIT_ASPECT_WIDTH = 9
    const val DEFAULT_PORTRAIT_ASPECT_HEIGHT = 16
    const val DEFAULT_LANDSCAPE_ASPECT_WIDTH = 16
    const val DEFAULT_LANDSCAPE_ASPECT_HEIGHT = 9
    const val GOP_SECONDS = DEFAULT_KEYFRAME_INTERVAL_SECONDS
    const val MAX_B_FRAMES = DEFAULT_B_FRAMES

    fun configureVideoFormat(
        format: MediaFormat,
        existingProjectVideoBitrate: Int,
        bitrateMode: Int? = MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR,
        frameRate: Int,
        operatingRate: Int? = null,
        priority: Int? = 0,
        includeColorMetadata: Boolean = true,
        iFrameIntervalSeconds: Int = DEFAULT_I_FRAME_INTERVAL_SECONDS,
        maxBFrames: Int = DEFAULT_B_FRAMES
    ) {
        require(existingProjectVideoBitrate > 0) {
            "The existing project video bitrate must be supplied."
        }
        format.setInteger(MediaFormat.KEY_BIT_RATE, existingProjectVideoBitrate)
        if (bitrateMode != null) {
            format.setInteger(MediaFormat.KEY_BITRATE_MODE, bitrateMode)
        }
        format.setInteger(
            MediaFormat.KEY_COLOR_FORMAT,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
        )
        format.setInteger(
            MediaFormat.KEY_I_FRAME_INTERVAL,
            iFrameIntervalSeconds.coerceAtLeast(1)
        )
        if (maxBFrames >= 0) {
            format.setInteger(MediaFormat.KEY_MAX_B_FRAMES, maxBFrames)
        }
        if (priority != null) {
            format.setInteger(MediaFormat.KEY_PRIORITY, priority)
        }
        if (operatingRate != null && operatingRate > 0) {
            format.setInteger(MediaFormat.KEY_OPERATING_RATE, operatingRate)
        }
        if (includeColorMetadata) {
            format.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
            format.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            format.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        }
        format.setInteger(MediaFormat.KEY_FRAME_RATE, frameRate.coerceAtLeast(1))
    }

    fun createAudioFormat(
        sampleRate: Int = AUDIO_SAMPLE_RATE,
        channelCount: Int = AUDIO_CHANNEL_COUNT,
        bitrate: Int = if (channelCount > 1) 192_000 else AUDIO_BITRATE
    ): MediaFormat {
        return MediaFormat.createAudioFormat(
            AUDIO_MIME,
            sampleRate,
            channelCount
        ).apply {
            setInteger(
                MediaFormat.KEY_AAC_PROFILE,
                MediaCodecInfo.CodecProfileLevel.AACObjectLC
            )
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
        }
    }
}
