package com.example.framescope.crop

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.ExifInterface
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.example.framescope.capability.DeviceCapabilityEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.pow
import kotlin.math.roundToInt

object CropMediaInspector {

    private val cachedCodecInfos: Array<MediaCodecInfo> by lazy {
        MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
    }

    private val IMAGE_EXTENSIONS = setOf(
        "png", "jpg", "jpeg", "webp", "heic", "heif", "avif", "bmp", "gif", "wbmp", "dng", "tiff", "tif"
    )
    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "m4v", "mov", "mkv", "webm", "3gp", "3gpp", "avi", "ts", "mts", "flv"
    )

    suspend fun inspect(context: Context, uri: Uri): Result<ImportedMediaInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val rawMime = resolver.getType(uri)?.lowercase(Locale.US).orEmpty()
            val displayName = queryDisplayName(context, uri)
            val ext = displayName.substringAfterLast('.', "")
                .lowercase(Locale.US)
                .ifBlank { mimeToDefaultExtension(rawMime) }

            val guessedVideo = rawMime.startsWith("video/") || ext in VIDEO_EXTENSIONS
            val guessedImage = rawMime.startsWith("image/") || ext in IMAGE_EXTENSIONS

            when {
                guessedVideo -> inspectVideo(context, uri, displayName, rawMime, ext)
                guessedImage -> inspectImage(context, uri, displayName, rawMime, ext)
                else -> {
                    // Unknown MIME/extension: probe image first, then video
                    runCatching { inspectImage(context, uri, displayName, rawMime, ext) }
                        .getOrElse { inspectVideo(context, uri, displayName, rawMime, ext) }
                }
            }
        }
    }

    private fun inspectImage(
        context: Context,
        uri: Uri,
        displayName: String,
        rawMime: String,
        ext: String
    ): ImportedMediaInfo {
        val resolver = context.contentResolver
        var width = 0
        var height = 0
        var hasAlpha = false
        var detectedMime = rawMime

        // Fast header-only bounds probe first (avoids full-image pixel decode during inspection)
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching {
            resolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input, null, opts)
            }
        }
        if (opts.outWidth > 0 && opts.outHeight > 0) {
            val orientation = runCatching {
                resolver.openInputStream(uri)?.use { input ->
                    ExifInterface(input).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                }
            }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
            val swapsAxes = orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
                orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
                orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
                orientation == ExifInterface.ORIENTATION_TRANSVERSE
            width = if (swapsAxes) opts.outHeight else opts.outWidth
            height = if (swapsAxes) opts.outWidth else opts.outHeight
            if (!opts.outMimeType.isNullOrBlank()) {
                detectedMime = opts.outMimeType
            }
        }

        // Fallback to ImageDecoder header probe for formats BitmapFactory bounds didn't recognize
        if (width <= 0 || height <= 0) {
            runCatching {
                val source = ImageDecoder.createSource(resolver, uri)
                ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
                    width = info.size.width
                    height = info.size.height
                    detectedMime = info.mimeType.ifBlank { detectedMime }
                    decoder.setTargetSize(1, 1)
                }
            }
        }

        // Quick alpha check on PNG/WEBP/GIF/HEIC
        if (detectedMime.contains("png") ||
            detectedMime.contains("webp") ||
            detectedMime.contains("gif") ||
            ext in setOf("png", "webp", "gif", "heic", "heif", "avif")
        ) {
            hasAlpha = true
        }

        check(width > 0 && height > 0) {
            "Unable to decode image dimensions or unsupported image format."
        }

        val resolvedExt = ext.ifBlank { mimeToDefaultExtension(detectedMime) }.ifBlank { "png" }
        val exportOptions = buildImageExportOptions(resolvedExt, detectedMime, hasAlpha)
        val fileSizeBytes = queryFileSizeBytes(context, uri)
        val sourceOriginLabel = resolveSourceOriginLabel(context, uri)

        return ImportedMediaInfo(
            uri = uri,
            displayName = displayName,
            mimeType = detectedMime.ifBlank { "image/$resolvedExt" },
            extension = resolvedExt,
            mediaType = CropMediaType.IMAGE,
            rawWidth = width,
            rawHeight = height,
            rotationDegrees = 0,
            displayWidth = width,
            displayHeight = height,
            hasAlpha = hasAlpha,
            fileSizeBytes = fileSizeBytes,
            sourceOriginLabel = sourceOriginLabel,
            imageExportOptions = exportOptions
        )
    }

    private fun inspectVideo(
        context: Context,
        uri: Uri,
        displayName: String,
        rawMime: String,
        ext: String
    ): ImportedMediaInfo {
        val extractor = MediaExtractor()
        var retriever: MediaMetadataRetriever? = null

        var rawW = 0
        var rawH = 0
        var rotation = 0
        var durationMs = 0L
        var fps = 0
        var colorStandard: Int? = null
        var colorRange: Int? = null
        var colorTransfer: Int? = null
        var originalBitrate: Long? = null
        var videoMime: String? = null
        var audioMime: String? = null
        var audioChannelCount: Int? = null
        var audioSampleRateHz: Int? = null
        var audioBitrateBps: Long? = null

        try {
            extractor.setDataSource(context, uri, null)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") && videoMime == null) {
                    videoMime = mime
                    if (format.containsKey(MediaFormat.KEY_WIDTH)) {
                        rawW = format.getInteger(MediaFormat.KEY_WIDTH)
                    }
                    if (format.containsKey(MediaFormat.KEY_HEIGHT)) {
                        rawH = format.getInteger(MediaFormat.KEY_HEIGHT)
                    }
                    if (format.containsKey(MediaFormat.KEY_ROTATION)) {
                        rotation = format.getInteger(MediaFormat.KEY_ROTATION)
                    }
                    if (format.containsKey(MediaFormat.KEY_DURATION)) {
                        durationMs = format.getLong(MediaFormat.KEY_DURATION) / 1_000L
                    }
                    if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        val fVal = runCatching { format.getFloat(MediaFormat.KEY_FRAME_RATE) }
                            .getOrElse {
                                runCatching { format.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() }.getOrDefault(0f)
                            }
                        if (fVal > 0f) {
                            fps = fVal.roundToInt()
                        }
                    }
                    if (format.containsKey(MediaFormat.KEY_COLOR_STANDARD)) {
                        colorStandard = runCatching { format.getInteger(MediaFormat.KEY_COLOR_STANDARD) }.getOrNull()
                    }
                    if (format.containsKey(MediaFormat.KEY_COLOR_RANGE)) {
                        colorRange = runCatching { format.getInteger(MediaFormat.KEY_COLOR_RANGE) }.getOrNull()
                    }
                    if (format.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) {
                        colorTransfer = runCatching { format.getInteger(MediaFormat.KEY_COLOR_TRANSFER) }.getOrNull()
                    }
                    if (format.containsKey(MediaFormat.KEY_BIT_RATE)) {
                        val trackBitrate = format.getInteger(MediaFormat.KEY_BIT_RATE).toLong()
                        if (trackBitrate > 0L) {
                            originalBitrate = trackBitrate
                        }
                    }
                } else if (mime.startsWith("audio/") && audioMime == null) {
                    audioMime = mime
                    if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        val ch = runCatching { format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrNull()
                        if (ch != null && ch > 0) audioChannelCount = ch
                    }
                    if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        val sr = runCatching { format.getInteger(MediaFormat.KEY_SAMPLE_RATE) }.getOrNull()
                        if (sr != null && sr > 0) audioSampleRateHz = sr
                    }
                    if (format.containsKey(MediaFormat.KEY_BIT_RATE)) {
                        val ab = runCatching { format.getInteger(MediaFormat.KEY_BIT_RATE).toLong() }.getOrNull()
                        if (ab != null && ab > 0L) audioBitrateBps = ab
                    }
                }
            }

            if (rawW <= 0 || rawH <= 0 || durationMs <= 0L || originalBitrate == null) {
                runCatching {
                    val mmr = MediaMetadataRetriever().also { retriever = it }
                    mmr.setDataSource(context, uri)
                    if (rawW <= 0) {
                        rawW = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                            ?.toIntOrNull() ?: 0
                    }
                    if (rawH <= 0) {
                        rawH = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                            ?.toIntOrNull() ?: 0
                    }
                    if (rotation == 0) {
                        rotation = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                            ?.toIntOrNull() ?: 0
                    }
                    if (durationMs <= 0L) {
                        durationMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                            ?.toLongOrNull() ?: 0L
                    }
                    if (originalBitrate == null) {
                        val retrieverBitrate = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
                            ?.toLongOrNull()
                        if (retrieverBitrate != null && retrieverBitrate > 0L) {
                            originalBitrate = retrieverBitrate
                        }
                    }
                }
            }
        } finally {
            runCatching { retriever?.release() }
            runCatching { extractor.release() }
        }

        check(videoMime != null && rawW > 0 && rawH > 0) {
            "No decodable video track found or unsupported video format."
        }

        val normalizedRot = ((rotation % 360) + 360) % 360
        val (dispW, dispH) = if (normalizedRot == 90 || normalizedRot == 270) {
            rawH to rawW
        } else {
            rawW to rawH
        }

        val resolvedExt = ext.ifBlank { mimeToDefaultExtension(rawMime) }.ifBlank { "mp4" }
        val videoExportOptions = buildVideoExportOptions(resolvedExt, rawMime)
        val fileSizeBytes = queryFileSizeBytes(context, uri)
        val sourceOriginLabel = resolveSourceOriginLabel(context, uri)

        return ImportedMediaInfo(
            uri = uri,
            displayName = displayName,
            mimeType = rawMime.ifBlank { videoMime!! },
            extension = resolvedExt,
            mediaType = CropMediaType.VIDEO,
            rawWidth = rawW,
            rawHeight = rawH,
            rotationDegrees = normalizedRot,
            displayWidth = dispW,
            displayHeight = dispH,
            durationMs = durationMs.coerceAtLeast(0L),
            fps = if (fps > 0) fps else 30,
            originalBitrateBps = originalBitrate,
            colorStandard = colorStandard,
            colorRange = colorRange,
            colorTransfer = colorTransfer,
            sourceVideoMime = videoMime,
            fileSizeBytes = fileSizeBytes,
            sourceOriginLabel = sourceOriginLabel,
            audioMime = audioMime,
            audioChannelCount = audioChannelCount,
            audioSampleRateHz = audioSampleRateHz,
            audioBitrateBps = audioBitrateBps,
            videoExportOptions = videoExportOptions
        )
    }

    private fun buildImageExportOptions(
        originalExt: String,
        originalMime: String,
        sourceHasAlpha: Boolean
    ): List<ImageExportFormatOption> {
        val upperExt = originalExt.uppercase(Locale.US)
        val (origMime, origSupportsAlpha) = when (originalExt.lowercase(Locale.US)) {
            "png" -> "image/png" to true
            "jpg", "jpeg" -> "image/jpeg" to false
            "webp" -> "image/webp" to true
            else -> originalMime.ifBlank { "image/png" } to sourceHasAlpha
        }
        val rawOptions = listOf(
            ImageExportFormatOption(
                id = ImageExportFormatId.PNG,
                label = "PNG",
                extension = "png",
                mimeType = "image/png",
                supportsTransparency = true
            ),
            ImageExportFormatOption(
                id = ImageExportFormatId.JPG,
                label = "JPG",
                extension = "jpg",
                mimeType = "image/jpeg",
                supportsTransparency = false
            ),
            ImageExportFormatOption(
                id = ImageExportFormatId.ORIGINAL,
                label = "Original ($upperExt)",
                extension = originalExt.lowercase(Locale.US),
                mimeType = origMime,
                supportsTransparency = origSupportsAlpha
            )
        )
        return rawOptions.map { opt ->
            opt.copy(
                supportInfo = DeviceCapabilityEngine.probeImageExportSupport(
                    option = opt,
                    sourceHasAlpha = sourceHasAlpha
                )
            )
        }
    }

    private fun buildVideoExportOptions(
        originalExt: String,
        originalMime: String
    ): List<VideoExportFormatOption> {
        val codecInfos = cachedCodecInfos
        val canExportMp4 = hasSurfaceEncoderForAny(
            codecInfos,
            listOf(MediaFormat.MIMETYPE_VIDEO_AVC, MediaFormat.MIMETYPE_VIDEO_HEVC)
        )

        val fallbackLabel = if (canExportMp4) {
            "MP4 (H.264)"
        } else {
            "MP4 Software Safe"
        }

        val isOriginalMp4 = originalExt.equals("mp4", ignoreCase = true) ||
            originalExt.equals("m4v", ignoreCase = true) ||
            originalMime.equals("video/mp4", ignoreCase = true)

        val mp4Opt = VideoExportFormatOption(
            label = "MP4",
            container = VideoContainerFormat.MP4,
            isOriginal = isOriginalMp4,
            supportInfo = DeviceCapabilityEngine.probeVideoExportSupport(
                container = VideoContainerFormat.MP4,
                fallbackLabel = fallbackLabel
            )
        )

        return listOf(mp4Opt)
    }

    private fun hasSurfaceEncoderForAny(codecInfos: Array<MediaCodecInfo>, mimes: List<String>): Boolean {
        return codecInfos.any { info ->
            !info.isAlias && info.isEncoder && info.supportedTypes.any { type ->
                mimes.any { target ->
                    type.equals(target, ignoreCase = true) &&
                        runCatching {
                            MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface in
                                info.getCapabilitiesForType(type).colorFormats
                        }.getOrDefault(false)
                }
            }
        }
    }

    fun inspectVideoPipelineSupport(
        sourceVideoMime: String?,
        container: VideoContainerFormat?
    ): CodecPipelineSupport {
        val codecInfos = cachedCodecInfos

        val decoderInfo = if (!sourceVideoMime.isNullOrBlank()) {
            val decoders = codecInfos.filter { info ->
                !info.isAlias && !info.isEncoder && info.supportedTypes.any { it.equals(sourceVideoMime, ignoreCase = true) }
            }
            decoders.firstOrNull { it.isHardwareAccelerated } ?: decoders.firstOrNull()
        } else {
            null
        }

        val targetContainer = container ?: VideoContainerFormat.MP4
        val encoderMimes = when (targetContainer) {
            VideoContainerFormat.MP4 -> {
                if (sourceVideoMime.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, ignoreCase = true)) {
                    listOf(MediaFormat.MIMETYPE_VIDEO_HEVC, MediaFormat.MIMETYPE_VIDEO_AVC)
                } else {
                    listOf(MediaFormat.MIMETYPE_VIDEO_AVC, MediaFormat.MIMETYPE_VIDEO_HEVC)
                }
            }
            VideoContainerFormat.WEBM -> listOf(MediaFormat.MIMETYPE_VIDEO_VP9, MediaFormat.MIMETYPE_VIDEO_VP8)
            VideoContainerFormat.THREE_GP -> listOf(MediaFormat.MIMETYPE_VIDEO_AVC, MediaFormat.MIMETYPE_VIDEO_H263)
        }

        val matchingEncoders = encoderMimes.flatMap { mime ->
            codecInfos.filter { info ->
                !info.isAlias &&
                    info.isEncoder &&
                    info.supportedTypes.any { it.equals(mime, ignoreCase = true) } &&
                    runCatching {
                        MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface in
                            info.getCapabilitiesForType(mime).colorFormats
                    }.getOrDefault(false)
            }
        }
        val encoderInfo = matchingEncoders.firstOrNull { it.isHardwareAccelerated }
            ?: matchingEncoders.firstOrNull()

        val hwDecoder = decoderInfo?.isHardwareAccelerated == true
        val hwEncoder = encoderInfo?.isHardwareAccelerated == true

        val statusText = when {
            hwDecoder && hwEncoder -> "✓ Hardware Decoder & Hardware Encoder"
            !hwDecoder && !hwEncoder -> "✓ Software Decoder & Software Encoder"
            hwDecoder -> "✓ Hardware Decoder • Software Encoder"
            else -> "✓ Software Decoder • Hardware Encoder"
        }

        return CodecPipelineSupport(
            isHardwareDecoder = hwDecoder,
            isHardwareEncoder = hwEncoder,
            decoderName = decoderInfo?.name,
            encoderName = encoderInfo?.name,
            statusText = statusText
        )
    }

    fun calculateRecommendedBitrateMbps(
        outputWidth: Int,
        outputHeight: Int,
        fps: Int,
        sourceVideoMime: String? = null
    ): Float {
        val w = outputWidth.coerceAtLeast(16)
        val h = outputHeight.coerceAtLeast(16)
        val pixels = w.toDouble() * h.toDouble()
        val safeFps = fps.coerceAtLeast(1).toDouble()
        val isHevcOrAv1 = sourceVideoMime?.contains("hevc", ignoreCase = true) == true ||
            sourceVideoMime?.contains("av01", ignoreCase = true) == true ||
            sourceVideoMime?.contains("vp9", ignoreCase = true) == true

        // Bits-per-pixel complexity factor calibrated for crisp mobile/desktop playback
        val bpp = if (isHevcOrAv1) 0.14 else 0.21
        val fpsScale = (safeFps / 30.0).pow(0.75) * 30.0
        val rawBps = pixels * fpsScale * bpp
        val rawMbps = (rawBps / 1_000_000.0).toFloat()
        val stepped = (rawMbps * 2f).roundToInt() / 2f
        return stepped.coerceAtLeast(1.0f)
    }

    private fun queryDisplayName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val name = cursor.getString(idx)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "media_item" } ?: "media_item"
    }

    private fun queryFileSizeBytes(context: Context, uri: Uri): Long? {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !cursor.isNull(idx)) {
                        val size = cursor.getLong(idx)
                        if (size > 0L) return size
                    }
                }
            }
        }
        runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                if (afd.length > 0L) return afd.length
            }
        }
        if (uri.scheme.equals("file", ignoreCase = true)) {
            val fSize = uri.path?.let { File(it).length() } ?: 0L
            if (fSize > 0L) return fSize
        }
        return null
    }

    private fun resolveSourceOriginLabel(context: Context, uri: Uri): String {
        var relPath: String? = null
        var bucketName: String? = null
        runCatching {
            val cols = arrayOf(
                MediaStore.MediaColumns.RELATIVE_PATH,
                MediaStore.MediaColumns.BUCKET_DISPLAY_NAME
            )
            context.contentResolver.query(uri, cols, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val relIdx = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                    if (relIdx >= 0 && !cursor.isNull(relIdx)) {
                        relPath = cursor.getString(relIdx)?.trim()?.trimEnd('/')
                    }
                    val bIdx = cursor.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
                    if (bIdx >= 0 && !cursor.isNull(bIdx)) {
                        bucketName = cursor.getString(bIdx)?.trim()
                    }
                }
            }
        }

        if (uri.scheme.equals("file", ignoreCase = true)) {
            val parentName = uri.path?.let { File(it).parentFile?.name }.orEmpty()
            return if (uri.path?.contains(context.filesDir.absolutePath) == true) {
                "App Storage ($parentName)"
            } else if (parentName.isNotBlank()) {
                "Local File ($parentName)"
            } else {
                "Local File"
            }
        }

        val authority = uri.authority.orEmpty().lowercase(Locale.US)
        val pathStr = uri.path.orEmpty()
        val lastSeg = uri.lastPathSegment.orEmpty()

        val docFolder = if (authority == "com.android.externalstorage.documents" && lastSeg.contains(':')) {
            val afterColon = lastSeg.substringAfter(':').substringBeforeLast('/', "")
            afterColon.ifBlank { null }
        } else {
            null
        }

        val originPrefix = when {
            authority.contains("downloads") ||
                relPath?.startsWith("Download", ignoreCase = true) == true ||
                bucketName.equals("Download", ignoreCase = true) ||
                bucketName.equals("Downloads", ignoreCase = true) -> "Downloads"
            authority.contains("photopicker") || pathStr.contains("/picker") -> "Photo Picker"
            authority.contains("externalstorage.documents") -> "Files / Storage"
            authority.contains("media") -> "Media Gallery"
            authority.isNotBlank() -> authority.substringAfterLast('.').replaceFirstChar { it.uppercase(Locale.US) }
            else -> "Gallery / Content URI"
        }

        val folderDetail = listOfNotNull(
            relPath?.takeIf { it.isNotBlank() },
            docFolder?.takeIf { it.isNotBlank() && it != relPath },
            bucketName?.takeIf { it.isNotBlank() && !it.equals(originPrefix, ignoreCase = true) && relPath?.contains(it, ignoreCase = true) != true }
        ).firstOrNull()

        return if (folderDetail != null) {
            "$originPrefix • $folderDetail"
        } else {
            originPrefix
        }
    }

    private fun mimeToDefaultExtension(mime: String): String {
        return when (mime.lowercase(Locale.US)) {
            "image/png" -> "png"
            "image/jpeg", "image/jpg" -> "jpg"
            "image/webp" -> "webp"
            "image/heic" -> "heic"
            "image/heif" -> "heif"
            "image/avif" -> "avif"
            "image/gif" -> "gif"
            "image/bmp" -> "bmp"
            "video/mp4" -> "mp4"
            "video/webm" -> "webm"
            "video/3gpp" -> "3gp"
            "video/quicktime" -> "mov"
            "video/x-matroska" -> "mkv"
            else -> ""
        }
    }
}
