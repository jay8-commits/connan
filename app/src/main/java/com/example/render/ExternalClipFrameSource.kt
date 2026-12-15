package com.example.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import java.io.Closeable
import java.io.File
import kotlin.math.ceil
import kotlin.math.max

/**
 * Decodes user-attached videos (via MediaExtractor + MediaCodec) and photos (.jpg/.png/.webp)
 * sequentially on the fly, center-cropped to the active canvas dimensions with seamless looping
 * when clips are shorter than their assigned scene duration.
 */
class ExternalClipFrameSource(
    private val context: Context,
    private val clipUris: List<Uri> = emptyList(),
    private val targetWidth: Int = 1080,
    private val targetHeight: Int = 1920,
    private val sceneClipUris: Map<Int, Uri> = emptyMap(),
    private val sceneIdsInOrder: List<Int> = emptyList(),
    private val cycleUnassignedScenes: Boolean = true
) : Closeable {

    companion object {
        private val VIDEO_EXTENSIONS = setOf("mp4", "mov", "mkv", "webm", "m4v", "3gp")
        private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "bmp", "heic", "heif")
        const val MAX_OPEN_VIDEO_DECODERS = 2

        fun <T> resolveSlotForSceneIndex(
            sceneIndex: Int,
            sceneIdsInOrder: List<Int>,
            sceneItems: Map<Int, T>,
            fallbackItems: List<T>,
            cycleUnassignedScenes: Boolean = true
        ): T? {
            val safeIdx = sceneIndex.coerceAtLeast(0)
            val sceneId = sceneIdsInOrder.getOrNull(safeIdx)?.takeIf { it > 0 } ?: (safeIdx + 1)
            sceneItems[sceneId]?.let { return it }
            if (fallbackItems.isNotEmpty()) {
                return fallbackItems[safeIdx % fallbackItems.size]
            }
            if (cycleUnassignedScenes && sceneItems.isNotEmpty()) {
                val sortedValues = sceneItems.toSortedMap().values.toList()
                return sortedValues[safeIdx % sortedValues.size]
            }
            return null
        }

        fun resolveUriForSceneIndex(
            sceneIndex: Int,
            sceneIdsInOrder: List<Int>,
            sceneClipUris: Map<Int, Uri>,
            fallbackClipUris: List<Uri>,
            cycleUnassignedScenes: Boolean = true
        ): Uri? = resolveSlotForSceneIndex(
            sceneIndex = sceneIndex,
            sceneIdsInOrder = sceneIdsInOrder,
            sceneItems = sceneClipUris,
            fallbackItems = fallbackClipUris,
            cycleUnassignedScenes = cycleUnassignedScenes
        )
    }

    private class VideoClipDecoder(
        val uri: Uri,
        val extractor: MediaExtractor,
        val codec: MediaCodec,
        val trackIndex: Int,
        val durationUs: Long,
        val rotationDeg: Int,
        var lastDecodedBitmap: Bitmap? = null,
        var lastDecodedPtsUs: Long = -1L,
        var argbBuffer: IntArray? = null,
        var rawDecodeBitmap: Bitmap? = null
    ) {
        var sawInputEos = false
        var sawOutputEos = false
    }

    private class RetrieverVideoHolder(
        val retriever: MediaMetadataRetriever,
        val durationMs: Long,
        val scaledBoundPx: Int = 0,
        var lastBucketMs: Long = -1L,
        var lastBitmap: Bitmap? = null
    )

    private val imageCache = mutableMapOf<String, Bitmap>()
    private val videoDecoders = LinkedHashMap<String, VideoClipDecoder>(4, 0.75f, true)
    private val failedMediaCodecKeys = HashSet<String>()
    private val retrieverCache = LinkedHashMap<String, RetrieverVideoHolder>(4, 0.75f, true)
    private val cropPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    fun hasClips(): Boolean = sceneClipUris.isNotEmpty() || clipUris.isNotEmpty()

    /**
     * Lightweight thumbnail probe (used during PipelineStep.ART) that reads a single frame
     * via MediaMetadataRetriever for videos so hardware MediaCodec instances are never
     * exhausted across many scenes before export starts.
     */
    fun getThumbnailBitmap(sceneIndex: Int, localTimeMs: Double = 100.0): Bitmap? {
        val uri = resolveUriForSceneIndex(
            sceneIndex = sceneIndex,
            sceneIdsInOrder = sceneIdsInOrder,
            sceneClipUris = sceneClipUris,
            fallbackClipUris = clipUris,
            cycleUnassignedScenes = cycleUnassignedScenes
        ) ?: return null

        val key = uri.toString()
        if (!isVideoUri(uri)) {
            return imageCache.getOrPut(key) {
                decodeScaledCenterCropImage(uri) ?: return null
            }
        }
        return decodeVideoFrameWithRetriever(uri, localTimeMs)
    }

    fun getFrameBitmap(sceneIndex: Int, localTimeMs: Double): Bitmap? {
        val uri = resolveUriForSceneIndex(
            sceneIndex = sceneIndex,
            sceneIdsInOrder = sceneIdsInOrder,
            sceneClipUris = sceneClipUris,
            fallbackClipUris = clipUris,
            cycleUnassignedScenes = cycleUnassignedScenes
        ) ?: return null

        val key = uri.toString()
        if (!isVideoUri(uri)) {
            return imageCache.getOrPut(key) {
                decodeScaledCenterCropImage(uri) ?: return null
            }
        }

        if (key !in failedMediaCodecKeys) {
            val decoder = videoDecoders[key] ?: run {
                evictOldestDecodersIfNeeded()
                createVideoDecoder(uri)?.also { videoDecoders[key] = it }
            }
            if (decoder != null) {
                val frame = decodeNextVideoFrame(decoder, localTimeMs)
                if (frame != null) {
                    return frame
                }
                // Release broken MediaCodec decoder and switch to MediaMetadataRetriever fallback
                releaseDecoder(decoder)
                videoDecoders.remove(key)
            }
            failedMediaCodecKeys.add(key)
        }

        return decodeVideoFrameWithRetriever(uri, localTimeMs)
    }

    private fun evictOldestDecodersIfNeeded() {
        while (videoDecoders.size >= MAX_OPEN_VIDEO_DECODERS) {
            val oldestKey = videoDecoders.keys.firstOrNull() ?: break
            val oldest = videoDecoders.remove(oldestKey)
            if (oldest != null) {
                releaseDecoder(oldest)
            }
        }
    }

    private fun releaseDecoder(dec: VideoClipDecoder) {
        runCatching { dec.codec.stop() }
        runCatching { dec.codec.release() }
        runCatching { dec.extractor.release() }
        runCatching { dec.rawDecodeBitmap?.recycle() }
        runCatching { dec.lastDecodedBitmap?.recycle() }
    }

    private fun isVideoUri(uri: Uri): Boolean {
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty().lowercase()
        if (mime.startsWith("video/")) return true
        if (mime.startsWith("image/")) return false
        val path = uri.toString().substringBefore('?').substringBefore('#').lowercase()
        val ext = path.substringAfterLast('.', "")
        if (ext in IMAGE_EXTENSIONS) return false
        if (ext in VIDEO_EXTENSIONS) return true
        return false
    }

    private fun openInputStream(uri: Uri) =
        if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            File(uri.path!!).takeIf { it.isFile }?.inputStream()
        } else {
            context.contentResolver.openInputStream(uri)
        }

    private fun decodeScaledCenterCropImage(uri: Uri): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sampleSize = 1
            while (bounds.outWidth / (sampleSize * 2) >= targetWidth &&
                bounds.outHeight / (sampleSize * 2) >= targetHeight
            ) {
                sampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val raw = openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            } ?: return null

            val exifRotation = runCatching {
                openInputStream(uri)?.use { s ->
                    when (
                        ExifInterface(s).getAttributeInt(
                            ExifInterface.TAG_ORIENTATION,
                            ExifInterface.ORIENTATION_NORMAL
                        )
                    ) {
                        ExifInterface.ORIENTATION_ROTATE_90 -> 90
                        ExifInterface.ORIENTATION_ROTATE_180 -> 180
                        ExifInterface.ORIENTATION_ROTATE_270 -> 270
                        else -> 0
                    }
                } ?: 0
            }.getOrDefault(0)

            val cropped = scaleCenterCrop(raw, targetWidth, targetHeight, rotationDeg = exifRotation)
            if (cropped !== raw && !raw.isRecycled) raw.recycle()
            cropped
        } catch (_: Throwable) {
            null
        }
    }

    private fun createVideoDecoder(uri: Uri): VideoClipDecoder? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                extractor.setDataSource(uri.path!!)
            } else {
                extractor.setDataSource(context, uri, null)
            }
            var trackIdx = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) {
                    trackIdx = i
                    format = fmt
                    break
                }
            }
            if (trackIdx == -1 || format == null) {
                extractor.release()
                return null
            }
            extractor.selectTrack(trackIdx)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            format.setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
            )
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(33_333L)
            } else {
                10_000_000L
            }
            val rotation = if (format.containsKey(MediaFormat.KEY_ROTATION)) {
                format.getInteger(MediaFormat.KEY_ROTATION)
            } else 0

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            VideoClipDecoder(
                uri = uri,
                extractor = extractor,
                codec = codec,
                trackIndex = trackIdx,
                durationUs = durationUs,
                rotationDeg = rotation
            )
        } catch (_: Throwable) {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
            null
        }
    }

    private fun decodeNextVideoFrame(dec: VideoClipDecoder, localTimeMs: Double): Bitmap? {
        val durUs = dec.durationUs.coerceAtLeast(33_333L)
        val rawTargetUs = (localTimeMs.coerceAtLeast(0.0) * 1000.0).toLong()
        val targetUs = rawTargetUs % durUs

        // Loop smoothly back to 0 when clip finishes before scene duration (or restarts at 0)
        if (dec.lastDecodedPtsUs >= 0L && (targetUs + 45_000L < dec.lastDecodedPtsUs || (dec.sawOutputEos && targetUs < dec.lastDecodedPtsUs))) {
            runCatching {
                dec.extractor.seekTo(0L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                dec.codec.flush()
                dec.sawInputEos = false
                dec.sawOutputEos = false
                dec.lastDecodedPtsUs = -1L
            }
        }

        if (dec.lastDecodedBitmap != null && dec.lastDecodedPtsUs >= targetUs) {
            return dec.lastDecodedBitmap
        }

        val info = MediaCodec.BufferInfo()
        var totalSteps = 0
        var noOutputSteps = 0
        while (!dec.sawOutputEos && totalSteps < 1500 && noOutputSteps < 90) {
            totalSteps++
            if (!dec.sawInputEos) {
                val inIdx = dec.codec.dequeueInputBuffer(4_000)
                if (inIdx >= 0) {
                    val inBuf = dec.codec.getInputBuffer(inIdx)
                    if (inBuf != null) {
                        val sampleSize = dec.extractor.readSampleData(inBuf, 0)
                        if (sampleSize < 0) {
                            dec.codec.queueInputBuffer(
                                inIdx, 0, 0, 0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            dec.sawInputEos = true
                        } else {
                            val pts = dec.extractor.sampleTime
                            dec.codec.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                            dec.extractor.advance()
                        }
                    }
                }
            }

            val outIdx = dec.codec.dequeueOutputBuffer(info, 4_000)
            if (outIdx >= 0) {
                noOutputSteps = 0
                val pts = info.presentationTimeUs
                val shouldConvert = info.size > 0 && (dec.lastDecodedBitmap == null || pts >= targetUs - 20_000L)
                if (shouldConvert) {
                    val image = runCatching { dec.codec.getOutputImage(outIdx) }.getOrNull()
                    if (image != null) {
                        try {
                            updateDecoderBitmapFromImage(dec, image)
                            dec.lastDecodedPtsUs = pts
                        } finally {
                            image.close()
                        }
                    }
                }
                dec.codec.releaseOutputBuffer(outIdx, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    dec.sawOutputEos = true
                }
                if (dec.lastDecodedBitmap != null && pts >= targetUs) {
                    break
                }
            } else {
                noOutputSteps++
            }
        }
        return dec.lastDecodedBitmap
    }

    private fun decodeVideoFrameWithRetriever(uri: Uri, localTimeMs: Double): Bitmap? {
        val key = uri.toString()
        val holder = retrieverCache[key] ?: run {
            while (retrieverCache.size >= MAX_OPEN_VIDEO_DECODERS) {
                val oldKey = retrieverCache.keys.firstOrNull() ?: break
                retrieverCache.remove(oldKey)?.let { old ->
                    runCatching { old.retriever.release() }
                    runCatching { old.lastBitmap?.recycle() }
                }
            }
            val retriever = MediaMetadataRetriever()
            val opened = runCatching {
                if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                    retriever.setDataSource(uri.path!!)
                } else {
                    retriever.setDataSource(context, uri)
                }
                true
            }.getOrDefault(false)
            if (!opened) {
                runCatching { retriever.release() }
                return null
            }
            val durationMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(33L)
                ?: 10_000L
            val metaW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val metaH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val metaRot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val normRot = ((metaRot % 360) + 360) % 360
            val effW = if (normRot == 90 || normRot == 270) metaH else metaW
            val effH = if (normRot == 90 || normRot == 270) metaW else metaH
            val scaledBoundPx = if (effW > 0 && effH > 0) {
                val coverScale = max(targetWidth.toFloat() / effW.toFloat(), targetHeight.toFloat() / effH.toFloat())
                if (coverScale < 0.99f) {
                    max(ceil(effW * coverScale).toInt(), ceil(effH * coverScale).toInt())
                } else {
                    0
                }
            } else {
                0
            }
            RetrieverVideoHolder(
                retriever = retriever,
                durationMs = durationMs,
                scaledBoundPx = scaledBoundPx
            ).also {
                retrieverCache[key] = it
            }
        }

        val durMs = holder.durationMs.coerceAtLeast(33L)
        val targetMs = localTimeMs.coerceAtLeast(0.0).toLong() % durMs
        // Quantize to ~33ms frame buckets so identical/nearby frame probes reuse decoded bitmap
        val bucketMs = (targetMs / 33L) * 33L
        if (holder.lastBitmap != null && holder.lastBucketMs == bucketMs && !holder.lastBitmap!!.isRecycled) {
            return holder.lastBitmap
        }
        val targetUs = targetMs * 1000L
        var raw = if (holder.scaledBoundPx > 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            runCatching {
                holder.retriever.getScaledFrameAtTime(
                    targetUs,
                    MediaMetadataRetriever.OPTION_CLOSEST,
                    holder.scaledBoundPx,
                    holder.scaledBoundPx
                )
            }.getOrNull()
        } else {
            null
        }
        if (raw == null) {
            raw = runCatching {
                holder.retriever.getFrameAtTime(targetUs, MediaMetadataRetriever.OPTION_CLOSEST)
            }.getOrNull()
        }
        if (raw == null) {
            raw = runCatching {
                holder.retriever.getFrameAtTime(targetUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }.getOrNull()
        }
        if (raw == null) {
            return holder.lastBitmap?.takeIf { !it.isRecycled }
        }
        return try {
            val cropped = scaleCenterCrop(raw, targetWidth, targetHeight, rotationDeg = 0)
            if (cropped !== raw && !raw.isRecycled) raw.recycle()
            val prev = holder.lastBitmap
            if (prev != null && prev !== cropped && !prev.isRecycled) {
                prev.recycle()
            }
            holder.lastBitmap = cropped
            holder.lastBucketMs = bucketMs
            cropped
        } catch (_: Throwable) {
            runCatching { if (!raw.isRecycled) raw.recycle() }
            holder.lastBitmap?.takeIf { !it.isRecycled }
        }
    }

    private fun updateDecoderBitmapFromImage(dec: VideoClipDecoder, image: android.media.Image) {
        val w = image.width
        val h = image.height
        if (w <= 0 || h <= 0 || image.planes.size < 3) return

        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer

        val yRowStride = yPlane.rowStride
        val yPixStride = yPlane.pixelStride
        val uRowStride = uPlane.rowStride
        val uPixStride = uPlane.pixelStride
        val vRowStride = vPlane.rowStride
        val vPixStride = vPlane.pixelStride

        val pixelCount = w * h
        val argb = dec.argbBuffer?.takeIf { it.size == pixelCount } ?: IntArray(pixelCount).also {
            dec.argbBuffer = it
        }

        for (y in 0 until h) {
            val yRowBase = y * yRowStride
            val uRowBase = (y ushr 1) * uRowStride
            val vRowBase = (y ushr 1) * vRowStride
            for (x in 0 until w) {
                val chromaX = x ushr 1
                val yVal = (yBuf.get(yRowBase + x * yPixStride).toInt() and 0xFF)
                val uVal = (uBuf.get(uRowBase + chromaX * uPixStride).toInt() and 0xFF) - 128
                val vVal = (vBuf.get(vRowBase + chromaX * vPixStride).toInt() and 0xFF) - 128

                val y1192 = 1192 * max(0, yVal - 16)
                var r = (y1192 + 1634 * vVal) shr 10
                var g = (y1192 - 833 * vVal - 400 * uVal) shr 10
                var b = (y1192 + 2066 * uVal) shr 10

                r = r.coerceIn(0, 255)
                g = g.coerceIn(0, 255)
                b = b.coerceIn(0, 255)
                argb[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }

        val rawBmp = dec.rawDecodeBitmap?.takeIf { it.width == w && it.height == h && !it.isRecycled }
            ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                dec.rawDecodeBitmap?.recycle()
                dec.rawDecodeBitmap = it
            }
        rawBmp.setPixels(argb, 0, w, 0, 0, w, h)

        val dstBmp = dec.lastDecodedBitmap?.takeIf { !it.isRecycled }
            ?: Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888).also {
                dec.lastDecodedBitmap = it
            }
        drawScaledCenterCropInto(rawBmp, dstBmp, dec.rotationDeg)
    }

    private fun scaleCenterCrop(src: Bitmap, dstW: Int, dstH: Int, rotationDeg: Int): Bitmap {
        val dst = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
        drawScaledCenterCropInto(src, dst, rotationDeg)
        return dst
    }

    private fun drawScaledCenterCropInto(src: Bitmap, dst: Bitmap, rotationDeg: Int) {
        val canvas = Canvas(dst)
        val effW = if (rotationDeg == 90 || rotationDeg == 270) src.height else src.width
        val effH = if (rotationDeg == 90 || rotationDeg == 270) src.width else src.height
        val scale = max(dst.width.toFloat() / effW.toFloat(), dst.height.toFloat() / effH.toFloat())
        val m = Matrix().apply {
            postTranslate(-src.width * 0.5f, -src.height * 0.5f)
            if (rotationDeg != 0) postRotate(rotationDeg.toFloat())
            postScale(scale, scale)
            postTranslate(dst.width * 0.5f, dst.height * 0.5f)
        }
        canvas.drawBitmap(src, m, cropPaint)
    }

    override fun close() {
        imageCache.values.forEach { bmp ->
            runCatching { if (!bmp.isRecycled) bmp.recycle() }
        }
        imageCache.clear()
        videoDecoders.values.forEach { releaseDecoder(it) }
        videoDecoders.clear()
        retrieverCache.values.forEach { holder ->
            runCatching { holder.retriever.release() }
            runCatching { holder.lastBitmap?.recycle() }
        }
        retrieverCache.clear()
    }
}
