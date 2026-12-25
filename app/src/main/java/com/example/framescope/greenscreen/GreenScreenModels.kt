package com.example.framescope.greenscreen

import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable
enum class GreenScreenBlendMode(
    val label: String,
    val description: String,
    val shaderId: Int
) {
    DARKEN(
        label = "Darken",
        description = "Extract darker foreground objects from white or bright backgrounds",
        shaderId = 0
    ),
    MULTIPLY(
        label = "Multiply",
        description = "Separate darker foreground objects using luminance-based extraction",
        shaderId = 1
    ),
    SCREEN(
        label = "Screen",
        description = "Extract brighter foreground objects from black or dark backgrounds",
        shaderId = 2
    ),
    LIGHTEN(
        label = "Lighten",
        description = "Prioritize brighter foreground regions against darker backgrounds",
        shaderId = 3
    ),
    DIFFERENCE(
        label = "Difference",
        description = "Identify foreground regions using pixel-level color differences",
        shaderId = 4
    )
}

@Serializable
data class GreenScreenConfig(
    val mode: GreenScreenBlendMode = GreenScreenBlendMode.DARKEN,
    val threshold: Float = 0.26f,
    val maskStrength: Float = 0.80f,
    val edgeRefinement: Float = 0.22f,
    val edgeSmoothness: Float = 0.30f,
    val feather: Float = 0.18f,
    val spillSuppression: Float = 0.35f,
    val refR: Float = 1f,
    val refG: Float = 1f,
    val refB: Float = 1f
) {
    fun clamped(): GreenScreenConfig = copy(
        threshold = threshold.coerceIn(0f, 1f),
        maskStrength = maskStrength.coerceIn(0f, 1f),
        edgeRefinement = edgeRefinement.coerceIn(0f, 1f),
        edgeSmoothness = edgeSmoothness.coerceIn(0f, 1f),
        feather = feather.coerceIn(0f, 1f),
        spillSuppression = spillSuppression.coerceIn(0f, 1f),
        refR = refR.coerceIn(0f, 1f),
        refG = refG.coerceIn(0f, 1f),
        refB = refB.coerceIn(0f, 1f)
    )

    fun signature(): String = String.format(
        Locale.US,
        "gs:%s:%.3f:%.3f:%.3f:%.3f:%.3f:%.3f:%.3f,%.3f,%.3f",
        mode.name,
        threshold,
        maskStrength,
        edgeRefinement,
        edgeSmoothness,
        feather,
        spillSuppression,
        refR,
        refG,
        refB
    )

    companion object {
        const val PURE_GREEN_ARGB: Int = 0xFF00FF00.toInt()
    }
}
