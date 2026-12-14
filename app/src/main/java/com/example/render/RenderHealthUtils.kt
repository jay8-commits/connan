package com.example.render

import android.graphics.Bitmap
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.StatFs
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil

data class StorageEstimate(
    val requiredBytes: Long,
    val estimatedOutputBytes: Long,
    val estimatedTempBytes: Long
) {
    val requiredMb: Long
        get() = ceil(requiredBytes.toDouble() / (1024.0 * 1024.0)).toLong().coerceAtLeast(1L)
}

data class FrameAnomalyWarning(
    val isBlack: Boolean,
    val isIdentical: Boolean,
    val streakSeconds: Double,
    val sceneNumber: Int,
    val timeSec: Double,
    val message: String
)

data class VideoProfileAttempt(
    val width: Int,
    val height: Int,
    val bitrateBps: Int,
    val isFallback: Boolean,
    val reason: String? = null
)

data class CodecCeiling(
    val maxWidth: Int,
    val maxHeight: Int,
    val maxBitrateBps: Int,
    val supportsRequested1080p: Boolean
)

object RenderHealthUtils {

    const val ONE_DAY_MS = 24L * 60 * 60 * 1000L
    const val SEGMENT_FRAME_COUNT = 120 // 4 seconds @ 30fps

    /**
     * Estimates free storage needed for temporary PCM/segment buffers plus final MP4 output
     * and final MediaStore copy overhead.
     */
    fun estimateRequiredStorageBytes(
        durationSec: Double,
        videoBitrate: Int,
        audioBitrate: Int = DeterministicVideoExporter.AUDIO_BITRATE
    ): StorageEstimate {
        val safeDuration = durationSec.coerceAtLeast(2.0)
        val outputBytes = (((videoBitrate.toLong() + audioBitrate.toLong()) / 8.0) * safeDuration).toLong()
            .coerceAtLeast(2L * 1024L * 1024L)
        // Stitched PCM (~88.2 KB/s) + temp encoded segment + final muxed MP4 + MediaStore safety headroom
        val pcmBytes = (44100.0 * 2.0 * safeDuration).toLong()
        val tempBytes = (pcmBytes * 3L) + (outputBytes * 2L) + (24L * 1024L * 1024L)
        val totalRequired = outputBytes + tempBytes
        return StorageEstimate(
            requiredBytes = totalRequired,
            estimatedOutputBytes = outputBytes,
            estimatedTempBytes = tempBytes
        )
    }

    fun hasEnoughStorage(availableBytes: Long, requiredBytes: Long): Boolean {
        return availableBytes >= requiredBytes
    }

    fun formatMb(bytes: Long): String {
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return String.format(Locale.US, "%.1f MB", mb.coerceAtLeast(0.0))
    }

    fun queryAvailableBytes(directory: File): Long {
        return runCatching {
            val target = if (directory.exists()) directory else (directory.parentFile ?: directory)
            StatFs(target.absolutePath).availableBytes
        }.getOrDefault(Long.MAX_VALUE)
    }

    /**
     * Deletes leftover `toonforge_work_*` (and stale `twis_voice_test_*`) directories
     * older than [maxAgeMs] (default 24 hours).
     */
    fun cleanupStaleWorkDirs(
        cacheDir: File,
        maxAgeMs: Long = ONE_DAY_MS,
        nowMs: Long = System.currentTimeMillis()
    ): Int {
        if (!cacheDir.exists() || !cacheDir.isDirectory) return 0
        var deletedCount = 0
        cacheDir.listFiles()?.forEach { entry ->
            if (entry.isDirectory && (entry.name.startsWith("toonforge_work_") || entry.name.startsWith("twis_voice_test_"))) {
                val ageMs = (nowMs - entry.lastModified()).coerceAtLeast(0L)
                if (ageMs >= maxAgeMs) {
                    if (runCatching { entry.deleteRecursively() }.getOrDefault(false)) {
                        deletedCount++
                    }
                }
            }
        }
        return deletedCount
    }

    /**
     * Pure logic that builds the prioritized H.264 encoder attempt plan based on device
     * MediaCodecList capabilities:
     * 1. Requested resolution + bitrate (clamped to codec max bitrate if lower)
     * 2. Lower bitrate retry (6 Mbps) at requested resolution
     * 3. Fallback 720p (720x1280 portrait or 1280x720 landscape) at 4 Mbps
     */
    fun buildVideoEncoderAttemptPlan(
        requestedWidth: Int,
        requestedHeight: Int,
        requestedBitrate: Int,
        codecMaxWidth: Int = Int.MAX_VALUE,
        codecMaxHeight: Int = Int.MAX_VALUE,
        codecMaxBitrate: Int = Int.MAX_VALUE,
        requestedSizeSupported: Boolean = true
    ): List<VideoProfileAttempt> {
        val isFourByThree = requestedWidth * 3 == requestedHeight * 4
        val isThreeByFour = requestedWidth * 4 == requestedHeight * 3
        val isLandscape = requestedWidth > requestedHeight
        val (fallbackW, fallbackH) = when {
            isFourByThree -> 960 to 720
            isThreeByFour -> 720 to 960
            isLandscape -> 1280 to 720
            else -> 720 to 1280
        }
        val loweredBitrate = minOf(requestedBitrate / 2, 6_000_000).coerceAtLeast(2_500_000)
        val fallbackBitrate = minOf(4_000_000, codecMaxBitrate.coerceAtLeast(2_000_000))

        val fitsDimensions = requestedSizeSupported &&
            requestedWidth <= codecMaxWidth &&
            requestedHeight <= codecMaxHeight

        val attempts = mutableListOf<VideoProfileAttempt>()
        if (fitsDimensions) {
            val cappedPrimaryBitrate = minOf(requestedBitrate, codecMaxBitrate.coerceAtLeast(1_500_000))
            val wasCapped = cappedPrimaryBitrate < requestedBitrate
            attempts.add(
                VideoProfileAttempt(
                    width = requestedWidth,
                    height = requestedHeight,
                    bitrateBps = cappedPrimaryBitrate,
                    isFallback = wasCapped,
                    reason = if (wasCapped) {
                        "Ibinaba ng device codec ceiling ang bitrate sa ${cappedPrimaryBitrate / 1_000_000} Mbps."
                    } else null
                )
            )
            if (loweredBitrate < cappedPrimaryBitrate) {
                attempts.add(
                    VideoProfileAttempt(
                        width = requestedWidth,
                        height = requestedHeight,
                        bitrateBps = loweredBitrate,
                        isFallback = true,
                        reason = "Nag-retry sa mas mababang bitrate (${loweredBitrate / 1_000_000} Mbps) para sa ${requestedWidth}x${requestedHeight}."
                    )
                )
            }
        }

        if (fallbackW != requestedWidth || fallbackH != requestedHeight || attempts.isEmpty()) {
            val reason = if (!fitsDimensions) {
                "Hindi supported ng device MediaCodec ang ${requestedWidth}x${requestedHeight} (max ${codecMaxWidth}x${codecMaxHeight}); ibinaba sa ${fallbackW}x${fallbackH}."
            } else {
                "Nag-error ang ${requestedWidth}x${requestedHeight} encoder; ibinaba sa ${fallbackW}x${fallbackH} (${fallbackBitrate / 1_000_000} Mbps)."
            }
            attempts.add(
                VideoProfileAttempt(
                    width = fallbackW,
                    height = fallbackH,
                    bitrateBps = fallbackBitrate,
                    isFallback = true,
                    reason = reason
                )
            )
        }
        return attempts
    }

    fun queryAvcCodecCeiling(requestedWidth: Int, requestedHeight: Int): CodecCeiling {
        return runCatching {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            val candidates = list.codecInfos.filter { info ->
                info.isEncoder && info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) }
            }
            val preferred = candidates.firstOrNull { info ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) !info.isSoftwareOnly else true
            } ?: candidates.firstOrNull()
                ?: return CodecCeiling(requestedWidth, requestedHeight, Int.MAX_VALUE, true)

            val caps = preferred.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).videoCapabilities
                ?: return CodecCeiling(requestedWidth, requestedHeight, Int.MAX_VALUE, true)

            val maxW = caps.supportedWidths.upper
            val maxH = caps.supportedHeights.upper
            val maxBitrate = caps.bitrateRange.upper
            val supported = runCatching { caps.isSizeSupported(requestedWidth, requestedHeight) }.getOrDefault(
                requestedWidth <= maxW && requestedHeight <= maxH
            )
            CodecCeiling(
                maxWidth = maxW,
                maxHeight = maxH,
                maxBitrateBps = maxBitrate,
                supportsRequested1080p = supported
            )
        }.getOrElse {
            CodecCeiling(requestedWidth, requestedHeight, Int.MAX_VALUE, true)
        }
    }

    /**
     * Validates muxed MP4 metadata extracted via MediaMetadataRetriever.
     * Returns null when valid, or a descriptive Taglish error string when invalid.
     */
    fun validateMuxedMediaMetadata(
        hasVideo: Boolean,
        hasAudio: Boolean,
        muxedDurationMs: Long,
        expectedDurationMs: Long
    ): String? {
        if (!hasVideo) {
            return "Sira ang na-mux na MP4 file: walang video track na nakita."
        }
        if (!hasAudio) {
            return "Sira ang na-mux na MP4 file: walang audio track na nakita."
        }
        if (muxedDurationMs <= 0L) {
            return "Sira ang na-mux na MP4 file: 0ms ang duration."
        }
        val expected = expectedDurationMs.coerceAtLeast(500L)
        val toleranceMs = maxOf(2500L, (expected * 0.18).toLong())
        if (abs(muxedDurationMs - expected) > toleranceMs) {
            val actualSec = String.format(Locale.US, "%.1f", muxedDurationMs / 1000.0)
            val expSec = String.format(Locale.US, "%.1f", expected / 1000.0)
            return "Hindi tugma ang haba ng na-export na video (${actualSec}s) sa audio timeline (${expSec}s)."
        }
        return null
    }

    fun sampleBitmapPixels(bitmap: Bitmap, gridSize: Int = 12): IntArray {
        val w = bitmap.width.coerceAtLeast(1)
        val h = bitmap.height.coerceAtLeast(1)
        val out = IntArray(gridSize * gridSize)
        var idx = 0
        for (gy in 0 until gridSize) {
            val py = ((gy + 0.5) * h / gridSize).toInt().coerceIn(0, h - 1)
            for (gx in 0 until gridSize) {
                val px = ((gx + 0.5) * w / gridSize).toInt().coerceIn(0, w - 1)
                out[idx++] = bitmap.getPixel(px, py)
            }
        }
        return out
    }

    fun findSceneNumberForTimeMs(
        currentMs: Double,
        sceneStartMs: List<Double>,
        sceneEndMs: List<Double>
    ): Int {
        if (sceneStartMs.isEmpty()) return 1
        for (i in sceneStartMs.indices) {
            val end = sceneEndMs.getOrElse(i) { Double.MAX_VALUE }
            if (currentMs <= end) return i + 1
        }
        return sceneStartMs.size
    }
}

/**
 * Tracks consecutive black or identical frames and emits a single warning per streak
 * once a streak lasts several seconds (default 3.0s).
 */
class FrameAnomalyTracker(
    private val sampleStepFrames: Int = 3,
    private val fps: Int = DeterministicVideoExporter.VIDEO_FPS,
    private val warningStreakSeconds: Double = 3.0
) {
    private val streakThresholdSamples: Int =
        ((warningStreakSeconds * fps.toDouble()) / sampleStepFrames.coerceAtLeast(1)).toInt().coerceAtLeast(2)

    private var consecutiveBlackSamples = 0
    private var consecutiveIdenticalSamples = 0
    private var lastSignature: Long? = null
    private var warnedBlackThisStreak = false
    private var warnedIdenticalThisStreak = false

    fun inspectSampledPixels(
        sampledArgb: IntArray,
        frameIndex: Int,
        timeSec: Double,
        sceneNumber: Int
    ): FrameAnomalyWarning? {
        if (sampledArgb.isEmpty()) return null

        var allBlack = true
        var hash = -3750763034362895579L // FNV-1a 64-bit offset basis
        for (px in sampledArgb) {
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            if (r > 8 || g > 8 || b > 8) {
                allBlack = false
            }
            hash = hash xor (px.toLong() and 0xFFFFFFFFL)
            hash *= 1099511628211L
        }

        if (allBlack) {
            consecutiveBlackSamples++
            consecutiveIdenticalSamples = 0
            warnedIdenticalThisStreak = false
        } else {
            consecutiveBlackSamples = 0
            warnedBlackThisStreak = false
            if (lastSignature != null && lastSignature == hash) {
                consecutiveIdenticalSamples++
            } else {
                consecutiveIdenticalSamples = 1
                warnedIdenticalThisStreak = false
            }
        }
        lastSignature = hash

        val streakSecBlack = (consecutiveBlackSamples * sampleStepFrames).toDouble() / fps.toDouble()
        val streakSecIdentical = (consecutiveIdenticalSamples * sampleStepFrames).toDouble() / fps.toDouble()
        val tStr = String.format(Locale.US, "%.1f", timeSec)

        if (consecutiveBlackSamples >= streakThresholdSamples && !warnedBlackThisStreak) {
            warnedBlackThisStreak = true
            return FrameAnomalyWarning(
                isBlack = true,
                isIdentical = false,
                streakSeconds = streakSecBlack,
                sceneNumber = sceneNumber,
                timeSec = timeSec,
                message = "Warning: Puro itim (black) ang video frames nang ~${String.format(Locale.US, "%.1f", streakSecBlack)}s sa Scene $sceneNumber (t=${tStr}s, frame $frameIndex)."
            )
        }

        if (consecutiveIdenticalSamples >= streakThresholdSamples && !warnedIdenticalThisStreak) {
            warnedIdenticalThisStreak = true
            return FrameAnomalyWarning(
                isBlack = false,
                isIdentical = true,
                streakSeconds = streakSecIdentical,
                sceneNumber = sceneNumber,
                timeSec = timeSec,
                message = "Warning: Pare-pareho (frozen/identical) ang video frames nang ~${String.format(Locale.US, "%.1f", streakSecIdentical)}s sa Scene $sceneNumber (t=${tStr}s, frame $frameIndex)."
            )
        }

        return null
    }
}
