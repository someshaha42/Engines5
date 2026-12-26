package com.example.framescope.cutout

import kotlinx.serialization.Serializable

/**
 * Built-in model slots supported by the Google Cutout tool.
 * Models are NEVER bundled in the APK — users import their own .tflite files
 * individually or inside a single .zip archive.
 */
enum class CutoutModelKind(
    val expectedFileName: String,
    val displayName: String,
    val shortRole: String,
    val expectedPrecision: String,
    val isBundledByDefault: Boolean = false,
    val minExpectedBytes: Long = 64L * 1024L
) {
    SELFIE_SEGMENTER(
        expectedFileName = "selfie_segmenter.tflite",
        displayName = "Selfie Segmenter",
        shortRole = "Person vs background",
        expectedPrecision = "float16",
        isBundledByDefault = true
    ),
    SELFIE_MULTICLASS(
        expectedFileName = "selfie_multiclass_256x256.tflite",
        displayName = "Selfie Multiclass",
        shortRole = "6-class person parsing",
        expectedPrecision = "float32",
        isBundledByDefault = false
    ),
    HAIR_SEGMENTER(
        expectedFileName = "hair_segmenter.tflite",
        displayName = "Hair Segmenter",
        shortRole = "Fine hair edge refinement",
        expectedPrecision = "float32",
        isBundledByDefault = true
    );

    companion object {
        fun fromFileName(rawName: String): CutoutModelKind? {
            val base = rawName.substringAfterLast('/').substringAfterLast('\\').trim().lowercase()
            return entries.firstOrNull { it.expectedFileName.lowercase() == base }
        }
    }
}

/**
 * Extensible descriptor enabling future segmentation/matting pipelines to register
 * without rewriting the Crop Mode UI or model storage layer.
 */
data class CutoutPipelineDescriptor(
    val id: String,
    val title: String,
    val subtitle: String,
    val requiredModels: List<CutoutModelKind>,
    val isExperimental: Boolean = false
)

enum class CutoutSelectionMode(
    val descriptor: CutoutPipelineDescriptor
) {
    SELFIE_SEGMENTATION(
        descriptor = CutoutPipelineDescriptor(
            id = "selfie_segmentation",
            title = "Selfie Segmentation",
            subtitle = "Fast person & background cutout (selfie_segmenter.tflite)",
            requiredModels = listOf(CutoutModelKind.SELFIE_SEGMENTER)
        )
    ),
    MULTICLASS_PLUS_HAIR(
        descriptor = CutoutPipelineDescriptor(
            id = "multiclass_plus_hair",
            title = "Multiclass + HairSegmenter",
            subtitle = "Detailed body, clothes & hair refinement (multiclass + hair)",
            requiredModels = listOf(
                CutoutModelKind.SELFIE_MULTICLASS,
                CutoutModelKind.HAIR_SEGMENTER
            )
        )
    );

    val requiredModels: List<CutoutModelKind>
        get() = descriptor.requiredModels
}

/**
 * Registry abstraction so future cutout/matting pipelines can be plugged in easily.
 */
object CutoutModelRegistry {
    val allRequiredModels: List<CutoutModelKind> = CutoutModelKind.entries
    val allModes: List<CutoutSelectionMode> = CutoutSelectionMode.entries

    fun missingModelsFor(
        mode: CutoutSelectionMode,
        snapshot: CutoutModelSnapshot
    ): List<CutoutModelKind> {
        return mode.requiredModels.filterNot { snapshot.isInstalled(it) }
    }

    fun missingAllModels(snapshot: CutoutModelSnapshot): List<CutoutModelKind> {
        return allRequiredModels.filterNot { snapshot.isInstalled(it) }
    }
}

@Serializable
data class CutoutModelInfo(
    val kindName: String,
    val fileName: String,
    val localPath: String,
    val fileSizeBytes: Long,
    val sha256Prefix: String,
    val headerValid: Boolean,
    val importedAtMs: Long,
    val isBundled: Boolean = false
) {
    val kind: CutoutModelKind?
        get() = runCatching { CutoutModelKind.valueOf(kindName) }.getOrNull()
}

data class CutoutModelSnapshot(
    val modelsByKind: Map<CutoutModelKind, CutoutModelInfo> = emptyMap()
) {
    fun get(kind: CutoutModelKind): CutoutModelInfo? = modelsByKind[kind]
    fun isInstalled(kind: CutoutModelKind): Boolean = modelsByKind.containsKey(kind)
    val installedCount: Int get() = modelsByKind.size
    val totalExpectedCount: Int get() = CutoutModelKind.entries.size
    val allInstalled: Boolean get() = installedCount == totalExpectedCount
    fun missingFor(mode: CutoutSelectionMode): List<CutoutModelKind> =
        CutoutModelRegistry.missingModelsFor(mode, this)
    fun missingAll(): List<CutoutModelKind> = CutoutModelRegistry.missingAllModels(this)
}

data class CutoutImportSummary(
    val importedKinds: List<CutoutModelKind>,
    val skippedEntries: List<String>,
    val errors: List<String>,
    val snapshot: CutoutModelSnapshot
) {
    val missingAfterImport: List<CutoutModelKind>
        get() = snapshot.missingAll()
}

enum class CutoutDelegateKind(val label: String) {
    GPU("GPU"),
    CPU("CPU (fallback)")
}

enum class CutoutOutputFormat {
    PNG_TRANSPARENT,
    VIDEO_TRANSPARENT_ALPHA
}

/**
 * Result of probing whether the current device exposes a real alpha-channel video encoder
 * compatible with transparent output. Never silently substitutes a black background.
 */
data class CutoutVideoAlphaSupport(
    val isSupported: Boolean,
    val codecLabel: String,
    val containerLabel: String,
    val detailMessage: String
)

data class CutoutRunResult(
    val isSuccess: Boolean,
    val outputPath: String? = null,
    val galleryUriString: String? = null,
    val displayName: String? = null,
    val mimeType: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val delegateUsed: CutoutDelegateKind? = null,
    val errorMessage: String? = null,
    val alphaVideoUnsupported: Boolean = false
)
