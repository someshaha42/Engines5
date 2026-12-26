package com.example.framescope.cutout

import android.content.Context
import android.graphics.Bitmap
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.ByteBufferExtractor
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.imagesegmenter.ImageSegmenter
import com.google.mediapipe.tasks.vision.imagesegmenter.ImageSegmenterResult
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileInputStream
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.util.Locale

private data class SegmenterCacheKey(
    val modelPath: String,
    val runningMode: RunningMode
)

private class CachedSegmenter(
    val segmenter: ImageSegmenter,
    val delegateUsed: CutoutDelegateKind,
    val labels: List<String>
)

/**
 * Native MediaPipe Tasks Vision `ImageSegmenter` engine.
 *
 * - Loads user-imported `.tflite` files via zero-copy `MappedByteBuffer` (`setModelAssetBuffer`).
 * - Attempts `Delegate.GPU` first and automatically falls back to `Delegate.CPU`.
 * - Supports both `RunningMode.IMAGE` and `RunningMode.VIDEO` with monotonic timestamps.
 * - Never executes on Main UI thread (callers run inside `Dispatchers.Default` / `Dispatchers.IO`).
 */
object CutoutSegmenterEngine {

    private val mutex = Mutex()
    private val cache = mutableMapOf<SegmenterCacheKey, CachedSegmenter>()

    data class SegmentationOutput(
        val mask: FloatMask,
        val delegateUsed: CutoutDelegateKind
    )

    suspend fun segmentImage(
        context: Context,
        mode: CutoutSelectionMode,
        snapshot: CutoutModelSnapshot,
        sourceBitmap: Bitmap,
        edgeSmoothing: Float
    ): SegmentationOutput = mutex.withLock {
        val letterboxed = CutoutMaskProcessor.createLetterboxedSquare(
            source = sourceBitmap,
            maxSide = if (mode == CutoutSelectionMode.MULTICLASS_PLUS_HAIR) 512 else 384
        )
        try {
            val mpImage = BitmapImageBuilder(letterboxed.bitmap).build()
            val (rawMask, delegate) = when (mode) {
                CutoutSelectionMode.SELFIE_SEGMENTATION -> {
                    val info = snapshot.get(CutoutModelKind.SELFIE_SEGMENTER)
                        ?: error("Missing model: ${CutoutModelKind.SELFIE_SEGMENTER.expectedFileName}")
                    val cached = getOrCreateLocked(context, info.localPath, RunningMode.IMAGE)
                    val res = cached.segmenter.segment(mpImage)
                    extractForegroundMask(res, cached.labels, CutoutModelKind.SELFIE_SEGMENTER) to cached.delegateUsed
                }

                CutoutSelectionMode.MULTICLASS_PLUS_HAIR -> {
                    val multiInfo = snapshot.get(CutoutModelKind.SELFIE_MULTICLASS)
                        ?: error("Missing model: ${CutoutModelKind.SELFIE_MULTICLASS.expectedFileName}")
                    val hairInfo = snapshot.get(CutoutModelKind.HAIR_SEGMENTER)
                        ?: error("Missing model: ${CutoutModelKind.HAIR_SEGMENTER.expectedFileName}")

                    val multiSeg = getOrCreateLocked(context, multiInfo.localPath, RunningMode.IMAGE)
                    val hairSeg = getOrCreateLocked(context, hairInfo.localPath, RunningMode.IMAGE)

                    val multiRes = multiSeg.segmenter.segment(mpImage)
                    val hairRes = hairSeg.segmenter.segment(mpImage)

                    val personMask = extractForegroundMask(multiRes, multiSeg.labels, CutoutModelKind.SELFIE_MULTICLASS)
                    val hairMask = extractHairMask(hairRes, hairSeg.labels)
                    val fused = CutoutMaskProcessor.combineMulticlassAndHair(personMask, hairMask)
                    val effectiveDelegate = if (multiSeg.delegateUsed == CutoutDelegateKind.CPU || hairSeg.delegateUsed == CutoutDelegateKind.CPU) {
                        CutoutDelegateKind.CPU
                    } else {
                        CutoutDelegateKind.GPU
                    }
                    fused to effectiveDelegate
                }
            }

            val restored = CutoutMaskProcessor.restoreMaskToOriginal(rawMask, letterboxed)
            val refined = CutoutMaskProcessor.refineEdges(restored, edgeSmoothing)
            SegmentationOutput(refined, delegate)
        } finally {
            if (!letterboxed.bitmap.isRecycled) {
                letterboxed.bitmap.recycle()
            }
        }
    }

    suspend fun segmentVideoFrame(
        context: Context,
        mode: CutoutSelectionMode,
        snapshot: CutoutModelSnapshot,
        frameBitmap: Bitmap,
        timestampMs: Long,
        previousMask: FloatMask?,
        edgeSmoothing: Float,
        temporalStability: Float
    ): SegmentationOutput = mutex.withLock {
        val letterboxed = CutoutMaskProcessor.createLetterboxedSquare(
            source = frameBitmap,
            maxSide = if (mode == CutoutSelectionMode.MULTICLASS_PLUS_HAIR) 512 else 384
        )
        try {
            val mpImage = BitmapImageBuilder(letterboxed.bitmap).build()
            val (rawMask, delegate) = when (mode) {
                CutoutSelectionMode.SELFIE_SEGMENTATION -> {
                    val info = snapshot.get(CutoutModelKind.SELFIE_SEGMENTER)
                        ?: error("Missing model: ${CutoutModelKind.SELFIE_SEGMENTER.expectedFileName}")
                    val cached = getOrCreateLocked(context, info.localPath, RunningMode.VIDEO)
                    val res = cached.segmenter.segmentForVideo(mpImage, timestampMs)
                    extractForegroundMask(res, cached.labels, CutoutModelKind.SELFIE_SEGMENTER) to cached.delegateUsed
                }

                CutoutSelectionMode.MULTICLASS_PLUS_HAIR -> {
                    val multiInfo = snapshot.get(CutoutModelKind.SELFIE_MULTICLASS)
                        ?: error("Missing model: ${CutoutModelKind.SELFIE_MULTICLASS.expectedFileName}")
                    val hairInfo = snapshot.get(CutoutModelKind.HAIR_SEGMENTER)
                        ?: error("Missing model: ${CutoutModelKind.HAIR_SEGMENTER.expectedFileName}")

                    val multiSeg = getOrCreateLocked(context, multiInfo.localPath, RunningMode.VIDEO)
                    val hairSeg = getOrCreateLocked(context, hairInfo.localPath, RunningMode.VIDEO)

                    val multiRes = multiSeg.segmenter.segmentForVideo(mpImage, timestampMs)
                    val hairRes = hairSeg.segmenter.segmentForVideo(mpImage, timestampMs)

                    val personMask = extractForegroundMask(multiRes, multiSeg.labels, CutoutModelKind.SELFIE_MULTICLASS)
                    val hairMask = extractHairMask(hairRes, hairSeg.labels)
                    val fused = CutoutMaskProcessor.combineMulticlassAndHair(personMask, hairMask)
                    val effectiveDelegate = if (multiSeg.delegateUsed == CutoutDelegateKind.CPU || hairSeg.delegateUsed == CutoutDelegateKind.CPU) {
                        CutoutDelegateKind.CPU
                    } else {
                        CutoutDelegateKind.GPU
                    }
                    fused to effectiveDelegate
                }
            }

            val restored = CutoutMaskProcessor.restoreMaskToOriginal(rawMask, letterboxed)
            val smoothed = CutoutMaskProcessor.applyTemporalSmoothing(restored, previousMask, temporalStability)
            val refined = CutoutMaskProcessor.refineEdges(smoothed, edgeSmoothing)
            SegmentationOutput(refined, delegate)
        } finally {
            if (!letterboxed.bitmap.isRecycled) {
                letterboxed.bitmap.recycle()
            }
        }
    }

    /**
     * Releases any cached video segmenters (call before starting a fresh video run with timestamps resetting to 0).
     */
    suspend fun resetVideoSegmenters() = mutex.withLock {
        val videoKeys = cache.keys.filter { it.runningMode == RunningMode.VIDEO }
        for (key in videoKeys) {
            runCatching { cache.remove(key)?.segmenter?.close() }
        }
    }

    fun releaseModelPath(modelPath: String) {
        val matchingKeys = cache.keys.filter { it.modelPath == modelPath }
        for (key in matchingKeys) {
            runCatching { cache.remove(key)?.segmenter?.close() }
        }
    }

    fun releaseAll() {
        val all = cache.values.toList()
        cache.clear()
        for (entry in all) {
            runCatching { entry.segmenter.close() }
        }
    }

    /**
     * Inspects a validated TFLite model's MediaPipe output labels on CPU so imported
     * models can be routed to the correct role regardless of how the user renamed them.
     */
    fun inspectModelLabels(context: Context, modelFile: File): List<String> {
        return runCatching {
            val mapped = mapModelFile(modelFile.absolutePath)
            val baseOptions = BaseOptions.builder()
                .setModelAssetBuffer(mapped)
                .setDelegate(Delegate.CPU)
                .build()
            val options = ImageSegmenter.ImageSegmenterOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.IMAGE)
                .setOutputConfidenceMasks(true)
                .setOutputCategoryMask(false)
                .build()
            val seg = ImageSegmenter.createFromOptions(context, options)
            try {
                runCatching { seg.labels }.getOrDefault(emptyList())
            } finally {
                runCatching { seg.close() }
            }
        }.getOrDefault(emptyList())
    }

    private fun getOrCreateLocked(
        context: Context,
        modelPath: String,
        runningMode: RunningMode
    ): CachedSegmenter {
        val key = SegmenterCacheKey(modelPath, runningMode)
        cache[key]?.let { return it }

        val mapped = mapModelFile(modelPath)
        // Prefer GPU delegate first, cleanly fall back to CPU if GPU init fails
        val created = tryCreateWithDelegate(context, mapped, runningMode, Delegate.GPU)
            ?: tryCreateWithDelegate(context, mapped, runningMode, Delegate.CPU)
            ?: error("Unable to initialize MediaPipe ImageSegmenter for ${File(modelPath).name}.")

        cache[key] = created
        return created
    }

    private fun tryCreateWithDelegate(
        context: Context,
        modelBuffer: MappedByteBuffer,
        runningMode: RunningMode,
        delegate: Delegate
    ): CachedSegmenter? {
        return runCatching {
            val baseOptions = BaseOptions.builder()
                .setModelAssetBuffer(modelBuffer)
                .setDelegate(delegate)
                .build()
            val options = ImageSegmenter.ImageSegmenterOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(runningMode)
                .setOutputConfidenceMasks(true)
                .setOutputCategoryMask(false)
                .build()
            val seg = ImageSegmenter.createFromOptions(context, options)
            val labels = runCatching { seg.labels }.getOrDefault(emptyList())
            val kind = if (delegate == Delegate.GPU) CutoutDelegateKind.GPU else CutoutDelegateKind.CPU
            CachedSegmenter(seg, kind, labels)
        }.getOrNull()
    }

    private fun mapModelFile(modelPath: String): MappedByteBuffer {
        val file = File(modelPath)
        require(file.exists() && file.length() > 0L) {
            "Imported model file not found: ${file.name}"
        }
        FileInputStream(file).use { fis ->
            val channel = fis.channel
            return channel.map(FileChannel.MapMode.READ_ONLY, 0L, channel.size())
        }
    }

    private fun extractForegroundMask(
        result: ImageSegmenterResult,
        labels: List<String>,
        kind: CutoutModelKind
    ): FloatMask {
        val masksOpt = result.confidenceMasks()
        if (masksOpt.isPresent && masksOpt.get().isNotEmpty()) {
            val masks = masksOpt.get()
            if (masks.size == 1) {
                val single = readFloatMask(masks[0])
                val label0 = labels.firstOrNull()?.lowercase(Locale.US).orEmpty()
                val isBackgroundChannel = label0.contains("background")
                return if (isBackgroundChannel) invertMask(single) else single
            }

            // Multi-channel: find background channel index by label or default to 0
            val bgIndex = labels.indexOfFirst { it.lowercase(Locale.US).contains("background") }
                .takeIf { it in masks.indices } ?: 0

            val bgMask = readFloatMask(masks[bgIndex])
            return if (kind == CutoutModelKind.SELFIE_MULTICLASS || masks.size > 2) {
                invertMask(bgMask)
            } else {
                // Binary 2-channel model: foreground channel is the other index
                val fgIndex = if (bgIndex == 0) 1 else 0
                readFloatMask(masks[fgIndex])
            }
        }

        // Fallback if a model only emits categoryMask
        val catOpt = result.categoryMask()
        if (catOpt.isPresent) {
            return readCategoryMaskAsForeground(catOpt.get())
        }
        error("Segmentation returned no mask output for ${kind.expectedFileName}.")
    }

    private fun extractHairMask(
        result: ImageSegmenterResult,
        labels: List<String>
    ): FloatMask {
        val masksOpt = result.confidenceMasks()
        if (masksOpt.isPresent && masksOpt.get().isNotEmpty()) {
            val masks = masksOpt.get()
            val hairIndex = labels.indexOfFirst { it.lowercase(Locale.US).contains("hair") }
                .takeIf { it in masks.indices }
            if (hairIndex != null) {
                return readFloatMask(masks[hairIndex])
            }
            return if (masks.size >= 2) {
                readFloatMask(masks[1])
            } else {
                readFloatMask(masks[0])
            }
        }
        val catOpt = result.categoryMask()
        if (catOpt.isPresent) {
            return readCategoryMaskAsForeground(catOpt.get())
        }
        error("Hair segmentation returned no mask output.")
    }

    private fun readFloatMask(mpImage: MPImage): FloatMask {
        val w = mpImage.width
        val h = mpImage.height
        val floatBuffer = ByteBufferExtractor.extract(mpImage).asFloatBuffer()
        val arr = FloatArray(w * h)
        floatBuffer.rewind()
        val count = minOf(arr.size, floatBuffer.remaining())
        floatBuffer.get(arr, 0, count)
        return FloatMask(w, h, arr)
    }

    private fun readCategoryMaskAsForeground(mpImage: MPImage): FloatMask {
        val w = mpImage.width
        val h = mpImage.height
        val byteBuf = ByteBufferExtractor.extract(mpImage)
        byteBuf.rewind()
        val out = FloatArray(w * h)
        for (i in out.indices) {
            if (!byteBuf.hasRemaining()) break
            val v = byteBuf.get().toInt() and 0xFF
            out[i] = if (v > 0) 1f else 0f
        }
        return FloatMask(w, h, out)
    }

    private fun invertMask(mask: FloatMask): FloatMask {
        val out = FloatArray(mask.values.size)
        val v = mask.values
        for (i in out.indices) {
            out[i] = (1f - v[i]).coerceIn(0f, 1f)
        }
        return FloatMask(mask.width, mask.height, out)
    }
}
