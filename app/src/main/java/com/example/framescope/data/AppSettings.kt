package com.example.framescope.data

import com.example.framescope.encoding.EncodingSpec
import com.example.framescope.encoding.EncodingTab
import com.example.framescope.encoding.RecordingOrientation

enum class RecordingMode {
    FULL_SCREEN,
    REGION_AREA
}

enum class AudioSourceMode {
    INTERNAL_AUDIO
}

data class RegionBounds(
    val leftFraction: Float = 0.08f,
    val topFraction: Float = 0.14f,
    val rightFraction: Float = 0.92f,
    val bottomFraction: Float = 0.80f
) {
    fun widthFraction(): Float = (rightFraction - leftFraction).coerceIn(0.20f, 1.0f)
    fun heightFraction(): Float = (bottomFraction - topFraction).coerceIn(0.20f, 1.0f)
}

data class AppSettings(
    val recordingMode: RecordingMode = RecordingMode.FULL_SCREEN,
    val orientation: RecordingOrientation = RecordingOrientation.PORTRAIT,
    val audioSource: AudioSourceMode = AudioSourceMode.INTERNAL_AUDIO,
    val videoCodec: EncodingTab = EncodingTab.H265,
    val bitrateMbps: Float = EncodingSpec.DEFAULT_BITRATE_MBPS,
    val showRegionBorder: Boolean = false,
    val regionBounds: RegionBounds = RegionBounds(),
    val keepScreenAwake: Boolean = false,
    val iFrameIntervalSeconds: Int = EncodingSpec.DEFAULT_I_FRAME_INTERVAL_SECONDS,
    val keyframeIntervalSeconds: Int = EncodingSpec.DEFAULT_KEYFRAME_INTERVAL_SECONDS,
    val idrIntervalSeconds: Int = EncodingSpec.DEFAULT_IDR_INTERVAL_SECONDS,
    val bFrames: Int = EncodingSpec.DEFAULT_B_FRAMES,
    val frameIntervalMs: Float = EncodingSpec.DEFAULT_FRAME_INTERVAL_MS,
    val portraitAspectWidth: Int = EncodingSpec.DEFAULT_PORTRAIT_ASPECT_WIDTH,
    val portraitAspectHeight: Int = EncodingSpec.DEFAULT_PORTRAIT_ASPECT_HEIGHT,
    val landscapeAspectWidth: Int = EncodingSpec.DEFAULT_LANDSCAPE_ASPECT_WIDTH,
    val landscapeAspectHeight: Int = EncodingSpec.DEFAULT_LANDSCAPE_ASPECT_HEIGHT
) {
    val effectiveBitrateBps: Int
        get() = (bitrateMbps.toDouble() * 1_000_000.0)
            .toLong()
            .coerceIn(1L, Int.MAX_VALUE.toLong())
            .toInt()

    fun activeAspectRatio(): Pair<Int, Int> {
        return when (orientation) {
            RecordingOrientation.PORTRAIT -> portraitAspectWidth to portraitAspectHeight
            RecordingOrientation.LANDSCAPE -> landscapeAspectWidth to landscapeAspectHeight
        }
    }
}
