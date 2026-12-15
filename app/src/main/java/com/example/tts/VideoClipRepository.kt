package com.example.tts

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import com.example.model.SceneScript
import com.example.net.SharedHttpClients
import com.example.service.DiagnosticLogBuffer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

data class VideoCacheStats(
    val clipCount: Int,
    val frameFileCount: Int,
    val totalBytes: Long
)

enum class VideoSourceType {
    CACHE,
    LOCAL_URI,
    PEXELS,
    NONE
}

data class SceneVideoRequest(
    val sceneId: Int,
    val videoQuery: String = "",
    val localUriString: String = ""
)

data class PexelsVideoFileCandidate(
    val url: String,
    val quality: String,
    val width: Int,
    val height: Int,
    val fileType: String
)

data class SceneVideoClipManifest(
    val sceneId: Int,
    val clipHash: String,
    val frameCount: Int,
    val fps: Int = VideoClipRepository.EXTRACTION_FPS,
    val frameUrls: List<String>
)

data class VideoResolveResult(
    val sceneId: Int,
    val clipHash: String,
    val source: VideoSourceType,
    val clipDir: File?,
    val frameUrls: List<String>,
    val fromCache: Boolean,
    val errorMessage: String? = null
)

sealed interface TfVidUrlMatch {
    data object NotTfVid : TfVidUrlMatch
    data class Invalid(val rawPath: String, val reason: String) : TfVidUrlMatch
    data class Valid(val clipHash: String, val frameFilename: String) : TfVidUrlMatch
}

class VideoClipRepository(
    private val context: Context,
    private val httpClient: OkHttpClient = SharedHttpClients.elevenLabsClient
) {

    companion object {
        const val TF_VID_DIR_NAME = "tf_vid"
        const val TARGET_WIDTH = 1920
        const val TARGET_HEIGHT = 1080
        const val MAX_TARGET_LONG_EDGE = 1920
        const val JPEG_QUALITY = 92
        const val EXTRACTION_FPS = 12
        const val MIN_EXTRACTED_FRAMES = 12
        const val MAX_DURATION_SEC = 10
        const val MAX_FRAMES = EXTRACTION_FPS * MAX_DURATION_SEC // 120 frames max
        const val CACHE_FORMAT_VERSION = 2
        const val MAX_VIDEO_DOWNLOAD_BYTES = 50L * 1024L * 1024L
        const val MAX_LOCAL_VIDEO_COPY_BYTES = 512L * 1024L * 1024L
        const val MIN_VALID_FRAME_BYTES = 256L
        const val USER_AGENT = "ToonForge/1.0"
        const val PEXELS_VIDEOS_SEARCH_ENDPOINT = "https://api.pexels.com/videos/search"

        const val TF_VID_HOST = "tf-assets.local"
        const val TF_VID_PATH_PREFIX = "/tf_vid/"
        const val TF_VID_URL_PREFIX = "https://$TF_VID_HOST$TF_VID_PATH_PREFIX"

        private const val READY_MARKER_FILE = ".ready.json"
        private val inFlightJobs = ConcurrentHashMap<String, CompletableFuture<VideoResolveResult>>()
        private val SAFE_CLIP_HASH_REGEX = Regex("^[a-f0-9]{12,64}$")
        private val SAFE_FRAME_FILENAME_REGEX = Regex("^frame_\\d{3}\\.jpg$")
        private val STORYBOARD_SCENES_ASSIGN_REGEX = Regex(
            """(?:window\s*\.\s*)?STORYBOARD_SCENES\s*=""",
            RegexOption.IGNORE_CASE
        )

        fun getVideoDir(context: Context): File {
            val dir = File(context.filesDir, TF_VID_DIR_NAME)
            if (!dir.exists()) {
                dir.mkdirs()
            }
            return dir
        }

        fun normalizeQuery(rawQuery: String?): String =
            rawQuery.orEmpty().trim().replace(Regex("\\s+"), " ")

        fun computeClipHash(sourceIdentifier: String): String {
            val clean = sourceIdentifier.trim().ifEmpty { "empty" }
            return sha256Hex(clean).take(16)
        }

        fun frameFilename(index: Int): String =
            String.format(Locale.US, "frame_%03d.jpg", index.coerceAtLeast(0))

        fun buildFrameUrl(clipHash: String, frameIndex: Int): String =
            "$TF_VID_URL_PREFIX$clipHash/${frameFilename(frameIndex)}"

        fun computeFrameIndex(
            localTimeSec: Double,
            totalFrames: Int,
            fps: Int = EXTRACTION_FPS
        ): Int {
            if (totalFrames <= 0 || fps <= 0) return -1
            val safeTime = if (localTimeSec.isFinite() && localTimeSec >= 0.0) localTimeSec else 0.0
            return floor((safeTime * fps.toDouble()) % totalFrames.toDouble())
                .toInt()
                .coerceIn(0, totalFrames - 1)
        }

        fun isValidClipHash(hash: String): Boolean =
            SAFE_CLIP_HASH_REGEX.matches(hash)

        fun isValidFrameFilename(filename: String): Boolean =
            SAFE_FRAME_FILENAME_REGEX.matches(filename)

        fun parseTfVidRequestUrl(rawUrl: String?): TfVidUrlMatch {
            val url = rawUrl?.trim().orEmpty()
            if (url.isEmpty()) return TfVidUrlMatch.NotTfVid

            val schemeSep = url.indexOf("://")
            if (schemeSep <= 0) return TfVidUrlMatch.NotTfVid
            val scheme = url.substring(0, schemeSep).lowercase(Locale.US)
            if (scheme != "https") return TfVidUrlMatch.NotTfVid

            val afterScheme = url.substring(schemeSep + 3)
            val slashIdx = afterScheme.indexOf('/')
            if (slashIdx <= 0) return TfVidUrlMatch.NotTfVid

            val authority = afterScheme.substring(0, slashIdx).lowercase(Locale.US)
            if (authority != TF_VID_HOST) return TfVidUrlMatch.NotTfVid

            val pathAndRest = afterScheme.substring(slashIdx)
            if (!pathAndRest.startsWith(TF_VID_PATH_PREFIX)) {
                return TfVidUrlMatch.NotTfVid
            }

            val remainder = pathAndRest.removePrefix(TF_VID_PATH_PREFIX)
            if (remainder.isEmpty()) {
                return TfVidUrlMatch.Invalid("", "Empty tf-vid path")
            }
            if (remainder.contains('?') || remainder.contains('#') || remainder.contains('%') || remainder.contains('\\')) {
                return TfVidUrlMatch.Invalid(remainder, "Disallowed characters in tf-vid URL")
            }
            val parts = remainder.split('/')
            if (parts.size != 2) {
                return TfVidUrlMatch.Invalid(remainder, "Expected <clip_hash>/frame_NNN.jpg")
            }
            val clipHash = parts[0]
            val frameFile = parts[1]
            if (!isValidClipHash(clipHash)) {
                return TfVidUrlMatch.Invalid(remainder, "Invalid clip hash '$clipHash'")
            }
            if (!isValidFrameFilename(frameFile)) {
                return TfVidUrlMatch.Invalid(remainder, "Invalid frame filename '$frameFile'")
            }
            return TfVidUrlMatch.Valid(clipHash = clipHash, frameFilename = frameFile)
        }

        fun resolveFrameFile(videoDir: File, clipHash: String, frameFilename: String): File? {
            if (!isValidClipHash(clipHash) || !isValidFrameFilename(frameFilename)) return null
            return runCatching {
                val canonicalRoot = videoDir.canonicalFile
                val clipDir = File(canonicalRoot, clipHash).canonicalFile
                if (clipDir.parentFile != canonicalRoot) return null
                val frameFile = File(clipDir, frameFilename).canonicalFile
                if (frameFile.parentFile != clipDir) return null
                frameFile
            }.getOrNull()
        }

        fun interceptWebViewRequest(
            context: Context,
            request: WebResourceRequest?
        ): WebResourceResponse? {
            val rawUrl = request?.url?.toString()
            return when (val match = parseTfVidRequestUrl(rawUrl)) {
                TfVidUrlMatch.NotTfVid -> null
                is TfVidUrlMatch.Invalid -> {
                    DiagnosticLogBuffer.record(
                        "TF_VID",
                        "Rejected invalid tf-vid request '${match.rawPath}': ${match.reason}",
                        isError = true
                    )
                    notFoundResponse()
                }
                is TfVidUrlMatch.Valid -> {
                    val file = resolveFrameFile(getVideoDir(context), match.clipHash, match.frameFilename)
                    if (file == null || !file.isFile || file.length() < MIN_VALID_FRAME_BYTES) {
                        notFoundResponse()
                    } else {
                        runCatching {
                            WebResourceResponse(
                                "image/jpeg",
                                "UTF-8",
                                200,
                                "OK",
                                mapOf("Access-Control-Allow-Origin" to "*"),
                                FileInputStream(file)
                            )
                        }.getOrElse {
                            notFoundResponse()
                        }
                    }
                }
            }
        }

        private fun notFoundResponse(): WebResourceResponse =
            WebResourceResponse(
                "text/plain",
                "UTF-8",
                404,
                "Not Found",
                mapOf("Access-Control-Allow-Origin" to "*"),
                ByteArrayInputStream(ByteArray(0))
            )

        fun buildPexelsVideoSearchUrl(query: String): String {
            val encoded = URLEncoder.encode(normalizeQuery(query), "UTF-8")
            return "$PEXELS_VIDEOS_SEARCH_ENDPOINT?query=$encoded&orientation=landscape&per_page=3"
        }

        fun parsePexelsVideoCandidates(jsonText: String): List<PexelsVideoFileCandidate> {
            if (jsonText.isBlank()) return emptyList()
            return runCatching {
                val root = JSONObject(jsonText)
                val videos = root.optJSONArray("videos") ?: return emptyList()
                val indexedCandidates = ArrayList<Pair<Int, PexelsVideoFileCandidate>>()

                for (i in 0 until videos.length()) {
                    val video = videos.optJSONObject(i) ?: continue
                    val files = video.optJSONArray("video_files") ?: continue
                    for (j in 0 until files.length()) {
                        val f = files.optJSONObject(j) ?: continue
                        val link = f.optString("link", "").trim()
                        if (!link.startsWith("https://", ignoreCase = true)) continue
                        val fileType = f.optString("file_type", "").trim().lowercase(Locale.US)
                        if (fileType != "video/mp4") continue
                        val width = f.optInt("width", 0)
                        if (width < 640) continue
                        val quality = f.optString("quality", "").trim().lowercase(Locale.US)
                        val height = f.optInt("height", 0)
                        indexedCandidates.add(
                            i to PexelsVideoFileCandidate(
                                url = link,
                                quality = quality,
                                width = width,
                                height = height,
                                fileType = fileType
                            )
                        )
                    }
                }

                // Prefer videos[0], landscape orientation, sorted by width ASC so 640x360 SD or 1280x720 HD is chosen before 4K
                indexedCandidates.sortedWith(
                    compareBy<Pair<Int, PexelsVideoFileCandidate>> { it.first }
                        .thenByDescending { it.second.width >= it.second.height }
                        .thenBy { it.second.width }
                ).map { it.second }
            }.getOrDefault(emptyList())
        }

        fun selectBestPexelsVideoUrl(jsonText: String): String? =
            parsePexelsVideoCandidates(jsonText).firstOrNull()?.url

        fun computeTargetDimensions(
            sourceWidth: Int,
            sourceHeight: Int,
            rotationDeg: Int = 0,
            maxLongEdge: Int = MAX_TARGET_LONG_EDGE
        ): Pair<Int, Int> {
            if (sourceWidth <= 0 || sourceHeight <= 0) {
                return TARGET_WIDTH to TARGET_HEIGHT
            }
            val normRot = ((rotationDeg % 360) + 360) % 360
            val effW = if (normRot == 90 || normRot == 270) sourceHeight else sourceWidth
            val effH = if (normRot == 90 || normRot == 270) sourceWidth else sourceHeight
            val safeMax = maxLongEdge.coerceAtLeast(320)
            val longEdge = max(effW, effH)
            if (longEdge <= safeMax) {
                val evenW = (effW and 1.inv()).coerceAtLeast(2)
                val evenH = (effH and 1.inv()).coerceAtLeast(2)
                return evenW to evenH
            }
            val scale = safeMax.toDouble() / longEdge.toDouble()
            val scaledW = ((effW * scale).roundToInt() and 1.inv()).coerceAtLeast(2)
            val scaledH = ((effH * scale).roundToInt() and 1.inv()).coerceAtLeast(2)
            return scaledW to scaledH
        }

        fun readCachedFrameCount(clipDir: File): Int {
            if (!clipDir.isDirectory) return 0
            val readyFile = File(clipDir, READY_MARKER_FILE)
            if (!readyFile.isFile) return 0
            val meta = runCatching {
                JSONObject(readyFile.readText(Charsets.UTF_8))
            }.getOrNull() ?: return 0
            if (meta.optInt("version", 1) < CACHE_FORMAT_VERSION) return 0
            val count = meta.optInt("frameCount", 0)
            if (count < MIN_EXTRACTED_FRAMES) return 0
            val firstFrame = File(clipDir, frameFilename(0))
            val lastFrame = File(clipDir, frameFilename(count - 1))
            if (!firstFrame.isFile || firstFrame.length() < MIN_VALID_FRAME_BYTES) return 0
            if (!lastFrame.isFile || lastFrame.length() < MIN_VALID_FRAME_BYTES) return 0
            return count
        }

        fun writeReadyMarker(
            clipDir: File,
            frameCount: Int,
            width: Int = TARGET_WIDTH,
            height: Int = TARGET_HEIGHT
        ) {
            val readyObj = JSONObject().apply {
                put("version", CACHE_FORMAT_VERSION)
                put("frameCount", frameCount)
                put("fps", EXTRACTION_FPS)
                put("width", width)
                put("height", height)
            }
            File(clipDir, READY_MARKER_FILE).writeText(readyObj.toString(), Charsets.UTF_8)
        }

        fun getCacheStats(videoDir: File): VideoCacheStats {
            if (!videoDir.exists() || !videoDir.isDirectory) return VideoCacheStats(0, 0, 0L)
            val clipDirs = videoDir.listFiles()?.filter { it.isDirectory && isValidClipHash(it.name) } ?: emptyList()
            var frameFiles = 0
            var totalBytes = 0L
            for (dir in clipDirs) {
                val files = dir.listFiles() ?: continue
                for (f in files) {
                    if (f.isFile && isValidFrameFilename(f.name)) {
                        frameFiles++
                        totalBytes += f.length()
                    }
                }
            }
            return VideoCacheStats(
                clipCount = clipDirs.size,
                frameFileCount = frameFiles,
                totalBytes = totalBytes
            )
        }

        fun clearCache(videoDir: File): Int {
            if (!videoDir.exists() || !videoDir.isDirectory) return 0
            val entries = videoDir.listFiles() ?: return 0
            var removedClips = 0
            for (entry in entries) {
                if (entry.isDirectory && isValidClipHash(entry.name)) {
                    if (entry.deleteRecursively()) {
                        removedClips++
                    }
                } else if (entry.isFile && entry.name.endsWith(".tmp")) {
                    entry.delete()
                }
            }
            if (removedClips > 0) {
                DiagnosticLogBuffer.record("TF_VID", "Cleared $removedClips cached video clip(s)")
            }
            return removedClips
        }

        fun extractSceneVideoRequests(
            htmlDocument: String?,
            scenes: List<SceneScript> = emptyList(),
            attachedSceneUris: Map<Int, String> = emptyMap()
        ): List<SceneVideoRequest> {
            val bySceneId = LinkedHashMap<Int, SceneVideoRequest>()

            // 1. User-attached local .mp4 clips always take priority for their assigned sceneId
            attachedSceneUris.toSortedMap().forEach { (sceneId, uri) ->
                val cleanUri = uri.trim()
                if (sceneId > 0 && cleanUri.isNotEmpty()) {
                    bySceneId[sceneId] = SceneVideoRequest(
                        sceneId = sceneId,
                        videoQuery = "",
                        localUriString = cleanUri
                    )
                }
            }

            // 2. Embedded window.STORYBOARD_SCENES videoQuery attributes
            if (!htmlDocument.isNullOrBlank() && htmlDocument.contains("STORYBOARD_SCENES", ignoreCase = true)) {
                val arr = extractStoryboardScenesJsonArray(htmlDocument)
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val query = normalizeQuery(
                            obj.optString("videoQuery", "").ifBlank { obj.optString("video_query", "") }
                        )
                        if (query.isBlank()) continue
                        val sceneId = obj.optInt("id", i + 1).let { if (it > 0) it else i + 1 }
                        val existing = bySceneId[sceneId]
                        if (existing == null) {
                            bySceneId[sceneId] = SceneVideoRequest(
                                sceneId = sceneId,
                                videoQuery = query,
                                localUriString = ""
                            )
                        } else if (existing.videoQuery.isBlank()) {
                            bySceneId[sceneId] = existing.copy(videoQuery = query)
                        }
                    }
                }
            }

            // 3. Parsed SceneScript videoQuery attributes
            scenes.forEachIndexed { idx, scene ->
                val query = normalizeQuery(scene.videoQuery)
                if (query.isNotBlank()) {
                    val sceneId = scene.sceneId.takeIf { it > 0 } ?: (idx + 1)
                    val existing = bySceneId[sceneId]
                    if (existing == null) {
                        bySceneId[sceneId] = SceneVideoRequest(
                            sceneId = sceneId,
                            videoQuery = query,
                            localUriString = ""
                        )
                    } else if (existing.videoQuery.isBlank()) {
                        bySceneId[sceneId] = existing.copy(videoQuery = query)
                    }
                }
            }

            return bySceneId.values.toList()
        }

        fun extractFramesFromMediaMetadataRetriever(
            retriever: MediaMetadataRetriever,
            outputClipDir: File
        ): Int {
            var resolvedWidth = TARGET_WIDTH
            var resolvedHeight = TARGET_HEIGHT
            val writtenCount = runCatching {
                if (!outputClipDir.exists()) {
                    outputClipDir.mkdirs()
                }
                val durationMs = retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()
                    ?.coerceAtLeast(0L)
                    ?: 0L
                val metaWidth = retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    ?.toIntOrNull()
                    ?: 0
                val metaHeight = retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull()
                    ?: 0
                val downsampleLargeSource = max(metaWidth, metaHeight) > MAX_TARGET_LONG_EDGE

                val extractDurationMs = if (durationMs > 0L) {
                    minOf(durationMs, MAX_DURATION_SEC * 1000L)
                } else {
                    1000L
                }
                val rawTargetFrameCount = ((extractDurationMs / 1000.0) * EXTRACTION_FPS)
                    .toInt()
                    .coerceIn(1, MAX_FRAMES)
                val targetFrameCount = rawTargetFrameCount.coerceAtLeast(MIN_EXTRACTED_FRAMES)
                val clipDurationUs = (durationMs.takeIf { it > 0L } ?: 1000L) * 1000L

                var targetBitmap: Bitmap? = null
                var canvas: Canvas? = null
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                var initializedDims = false

                var count = 0
                try {
                    for (i in 0 until targetFrameCount) {
                        val rawTimeUs = (i.toLong() * 1_000_000L) / EXTRACTION_FPS.toLong()
                        val timeUs = if (durationMs in 1L until 1000L) {
                            rawTimeUs % clipDurationUs.coerceAtLeast(1L)
                        } else {
                            rawTimeUs
                        }
                        var srcBitmap = if (downsampleLargeSource && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                            runCatching {
                                retriever.getScaledFrameAtTime(
                                    timeUs,
                                    MediaMetadataRetriever.OPTION_CLOSEST,
                                    MAX_TARGET_LONG_EDGE,
                                    MAX_TARGET_LONG_EDGE
                                )
                            }.getOrNull()
                        } else {
                            null
                        }
                        if (srcBitmap == null) {
                            srcBitmap = runCatching {
                                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                            }.getOrNull()
                        }
                        if (srcBitmap == null) {
                            srcBitmap = runCatching {
                                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            }.getOrNull()
                        }
                        if (srcBitmap == null) {
                            if (count > 0) break else continue
                        }

                        try {
                            val srcW = srcBitmap.width
                            val srcH = srcBitmap.height
                            if (srcW <= 0 || srcH <= 0) continue

                            if (!initializedDims) {
                                val dims = computeTargetDimensions(srcW, srcH, rotationDeg = 0)
                                resolvedWidth = dims.first
                                resolvedHeight = dims.second
                                initializedDims = true
                            }

                            val outFile = File(outputClipDir, frameFilename(count))
                            if (srcW == resolvedWidth && srcH == resolvedHeight) {
                                FileOutputStream(outFile).use { fos ->
                                    srcBitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, fos)
                                }
                            } else {
                                val dstBmp = targetBitmap ?: Bitmap.createBitmap(
                                    resolvedWidth,
                                    resolvedHeight,
                                    Bitmap.Config.ARGB_8888
                                ).also {
                                    targetBitmap = it
                                    canvas = Canvas(it)
                                }
                                val scale = max(
                                    resolvedWidth.toFloat() / srcW.toFloat(),
                                    resolvedHeight.toFloat() / srcH.toFloat()
                                )
                                val drawW = srcW * scale
                                val drawH = srcH * scale
                                val dx = (resolvedWidth - drawW) / 2f
                                val dy = (resolvedHeight - drawH) / 2f
                                val dstRect = RectF(dx, dy, dx + drawW, dy + drawH)

                                canvas?.drawBitmap(srcBitmap, null, dstRect, paint)
                                FileOutputStream(outFile).use { fos ->
                                    dstBmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, fos)
                                }
                            }
                            if (outFile.isFile && outFile.length() >= MIN_VALID_FRAME_BYTES) {
                                count++
                            } else {
                                outFile.delete()
                            }
                        } finally {
                            runCatching { if (!srcBitmap.isRecycled) srcBitmap.recycle() }
                        }
                    }
                } finally {
                    runCatching { targetBitmap?.let { if (!it.isRecycled) it.recycle() } }
                }
                count
            }.getOrElse { 0 }

            if (writtenCount >= MIN_EXTRACTED_FRAMES) {
                writeReadyMarker(outputClipDir, writtenCount, resolvedWidth, resolvedHeight)
                return writtenCount
            }
            runCatching { outputClipDir.deleteRecursively() }
            return 0
        }

        internal fun resolveOrExtractVideo(
            videoDir: File,
            request: SceneVideoRequest,
            pexelsApiKey: String,
            httpGetText: (url: String, headers: Map<String, String>) -> String?,
            httpDownloadToFile: (url: String, destFile: File) -> Unit,
            mp4Extractor: (mp4File: File, outputClipDir: File) -> Int,
            uriExtractor: (uriString: String, outputClipDir: File) -> Int
        ): VideoResolveResult {
            val cleanUri = request.localUriString.trim()
            val cleanQuery = normalizeQuery(request.videoQuery)
            if (cleanUri.isEmpty() && cleanQuery.isEmpty()) {
                return VideoResolveResult(
                    sceneId = request.sceneId,
                    clipHash = "",
                    source = VideoSourceType.NONE,
                    clipDir = null,
                    frameUrls = emptyList(),
                    fromCache = false,
                    errorMessage = "No video URI or videoQuery specified"
                )
            }

            if (!videoDir.exists()) {
                videoDir.mkdirs()
            }

            val sourceKey = if (cleanUri.isNotEmpty()) "uri:$cleanUri" else "pexels:${cleanQuery.lowercase(Locale.US)}"
            val clipHash = computeClipHash(sourceKey)
            val clipDir = File(videoDir, clipHash)

            // Fast disk cache hit path
            val fastCachedCount = readCachedFrameCount(clipDir)
            if (fastCachedCount >= MIN_EXTRACTED_FRAMES) {
                val urls = (0 until fastCachedCount).map { buildFrameUrl(clipHash, it) }
                DiagnosticLogBuffer.record(
                    "TF_VID",
                    "Cache hit for Scene ${request.sceneId}: $clipHash ($fastCachedCount frames @ ${EXTRACTION_FPS}fps)"
                )
                return VideoResolveResult(
                    sceneId = request.sceneId,
                    clipHash = clipHash,
                    source = VideoSourceType.CACHE,
                    clipDir = clipDir,
                    frameUrls = urls,
                    fromCache = true
                )
            }

            val lockKey = runCatching { clipDir.canonicalPath }.getOrElse { clipDir.absolutePath }
            while (true) {
                val newFuture = CompletableFuture<VideoResolveResult>()
                val existing = inFlightJobs.putIfAbsent(lockKey, newFuture)
                if (existing != null) {
                    val awaited = runCatching { existing.get() }.getOrNull()
                    if (awaited != null) {
                        return awaited.copy(sceneId = request.sceneId)
                    }
                    continue
                }

                return try {
                    val resolved = performResolveOrExtractVideo(
                        videoDir = videoDir,
                        clipDir = clipDir,
                        clipHash = clipHash,
                        cleanUri = cleanUri,
                        cleanQuery = cleanQuery,
                        sceneId = request.sceneId,
                        pexelsApiKey = pexelsApiKey,
                        httpGetText = httpGetText,
                        httpDownloadToFile = httpDownloadToFile,
                        mp4Extractor = mp4Extractor,
                        uriExtractor = uriExtractor
                    )
                    newFuture.complete(resolved)
                    resolved
                } catch (t: Throwable) {
                    val fallback = VideoResolveResult(
                        sceneId = request.sceneId,
                        clipHash = clipHash,
                        source = VideoSourceType.NONE,
                        clipDir = null,
                        frameUrls = emptyList(),
                        fromCache = false,
                        errorMessage = t.message ?: t.javaClass.simpleName
                    )
                    newFuture.complete(fallback)
                    fallback
                } finally {
                    inFlightJobs.remove(lockKey, newFuture)
                }
            }
        }

        private fun performResolveOrExtractVideo(
            videoDir: File,
            clipDir: File,
            clipHash: String,
            cleanUri: String,
            cleanQuery: String,
            sceneId: Int,
            pexelsApiKey: String,
            httpGetText: (url: String, headers: Map<String, String>) -> String?,
            httpDownloadToFile: (url: String, destFile: File) -> Unit,
            mp4Extractor: (mp4File: File, outputClipDir: File) -> Int,
            uriExtractor: (uriString: String, outputClipDir: File) -> Int
        ): VideoResolveResult {
            // Re-check disk cache under exclusive in-flight ownership
            val cachedCount = readCachedFrameCount(clipDir)
            if (cachedCount >= MIN_EXTRACTED_FRAMES) {
                val urls = (0 until cachedCount).map { buildFrameUrl(clipHash, it) }
                DiagnosticLogBuffer.record(
                    "TF_VID",
                    "Cache hit for Scene $sceneId: $clipHash ($cachedCount frames @ ${EXTRACTION_FPS}fps)"
                )
                return VideoResolveResult(
                    sceneId = sceneId,
                    clipHash = clipHash,
                    source = VideoSourceType.CACHE,
                    clipDir = clipDir,
                    frameUrls = urls,
                    fromCache = true
                )
            }

            // Clean up any stale partial clip folder (< 12 valid frames)
            if (clipDir.exists()) {
                runCatching { clipDir.deleteRecursively() }
            }

            // 2. User-attached local .mp4 URI takes priority
            if (cleanUri.isNotEmpty()) {
                var uriErr: String? = null
                val count = runCatching {
                    if (!clipDir.exists()) clipDir.mkdirs()
                    uriExtractor(cleanUri, clipDir)
                }.getOrElse { err ->
                    uriErr = err.message ?: err.javaClass.simpleName
                    0
                }
                if (count >= MIN_EXTRACTED_FRAMES) {
                    val urls = (0 until count).map { buildFrameUrl(clipHash, it) }
                    DiagnosticLogBuffer.record(
                        "TF_VID",
                        "Extracted $count HD frames (@ ${EXTRACTION_FPS}fps, native aspect up to ${MAX_TARGET_LONG_EDGE}px) from attached clip for Scene $sceneId"
                    )
                    return VideoResolveResult(
                        sceneId = sceneId,
                        clipHash = clipHash,
                        source = VideoSourceType.LOCAL_URI,
                        clipDir = clipDir,
                        frameUrls = urls,
                        fromCache = false
                    )
                }
                runCatching { clipDir.deleteRecursively() }
                if (cleanQuery.isEmpty()) {
                    DiagnosticLogBuffer.record(
                        "TF_VID",
                        "Failed to extract attached video for Scene $sceneId (${uriErr ?: "extracted $count < $MIN_EXTRACTED_FRAMES frames"}), falling back",
                        isError = false
                    )
                    return VideoResolveResult(
                        sceneId = sceneId,
                        clipHash = clipHash,
                        source = VideoSourceType.NONE,
                        clipDir = null,
                        frameUrls = emptyList(),
                        fromCache = false,
                        errorMessage = uriErr ?: "Insufficient frames ($count < $MIN_EXTRACTED_FRAMES) from local URI"
                    )
                }
            }

            // 3. Optional Pexels Videos API search + download + extraction
            val cleanKey = pexelsApiKey.replace("\r", "").replace("\n", "").trim()
            if (cleanQuery.isEmpty() || cleanKey.isBlank()) {
                DiagnosticLogBuffer.record(
                    "TF_VID",
                    "No video cached for Scene $sceneId ('$cleanQuery'), using image/canvas fallback"
                )
                return VideoResolveResult(
                    sceneId = sceneId,
                    clipHash = clipHash,
                    source = VideoSourceType.NONE,
                    clipDir = null,
                    frameUrls = emptyList(),
                    fromCache = false,
                    errorMessage = if (cleanKey.isBlank()) "Pexels API key not set" else "Empty videoQuery"
                )
            }

            var tempMp4: File? = null
            return try {
                val searchUrl = buildPexelsVideoSearchUrl(cleanQuery)
                val json = httpGetText(searchUrl, mapOf("Authorization" to cleanKey))
                    ?: error("Empty Pexels Videos API response")
                val videoUrl = selectBestPexelsVideoUrl(json)
                    ?: error("No landscape MP4 video (>=640w) matched '$cleanQuery'")

                if (!clipDir.exists()) clipDir.mkdirs()
                tempMp4 = File.createTempFile("vid_", ".mp4.tmp", videoDir)
                httpDownloadToFile(videoUrl, tempMp4)
                if (!tempMp4.isFile || tempMp4.length() <= 1024L) {
                    error("Downloaded video file is empty or too small")
                }

                val extracted = runCatching { mp4Extractor(tempMp4, clipDir) }.getOrElse { 0 }
                if (extracted < MIN_EXTRACTED_FRAMES) {
                    error("MediaMetadataRetriever extracted $extracted frames (< $MIN_EXTRACTED_FRAMES required)")
                }

                val urls = (0 until extracted).map { buildFrameUrl(clipHash, it) }
                DiagnosticLogBuffer.record(
                    "TF_VID",
                    "Cached Pexels video for Scene $sceneId: $extracted frames @ ${EXTRACTION_FPS}fps ('$cleanQuery')"
                )
                VideoResolveResult(
                    sceneId = sceneId,
                    clipHash = clipHash,
                    source = VideoSourceType.PEXELS,
                    clipDir = clipDir,
                    frameUrls = urls,
                    fromCache = false
                )
            } catch (e: Exception) {
                runCatching { clipDir.deleteRecursively() }
                val reason = e.message ?: e.javaClass.simpleName
                DiagnosticLogBuffer.record(
                    "TF_VID",
                    "No video cached for Scene $sceneId ('$cleanQuery'), using image/canvas fallback ($reason)"
                )
                VideoResolveResult(
                    sceneId = sceneId,
                    clipHash = clipHash,
                    source = VideoSourceType.NONE,
                    clipDir = null,
                    frameUrls = emptyList(),
                    fromCache = false,
                    errorMessage = reason
                )
            } finally {
                if (tempMp4 != null && tempMp4.exists()) {
                    runCatching { tempMp4.delete() }
                }
            }
        }

        private fun extractStoryboardScenesJsonArray(html: String): JSONArray? {
            val match = STORYBOARD_SCENES_ASSIGN_REGEX.find(html) ?: return null
            val openBracketIdx = html.indexOf('[', startIndex = match.range.last + 1)
            if (openBracketIdx < 0) return null

            var depth = 0
            var inString = false
            var escaped = false
            for (i in openBracketIdx until html.length) {
                val c = html[i]
                if (escaped) {
                    escaped = false
                    continue
                }
                if (inString) {
                    if (c == '\\') {
                        escaped = true
                    } else if (c == '"') {
                        inString = false
                    }
                    continue
                }
                when (c) {
                    '"' -> inString = true
                    '[' -> depth++
                    ']' -> {
                        depth--
                        if (depth == 0) {
                            val jsonSlice = html.substring(openBracketIdx, i + 1)
                            return runCatching { JSONArray(jsonSlice) }.getOrNull()
                        }
                    }
                }
            }
            return null
        }

        private fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { b -> String.format(Locale.US, "%02x", b.toInt() and 0xFF) }
        }
    }

    fun videoDir(): File = getVideoDir(context)

    fun getCacheStats(): VideoCacheStats = getCacheStats(videoDir())

    fun clearCache(): Int = clearCache(videoDir())

    fun invalidateLocalUriCache(localUriString: String): Boolean {
        val cleanUri = localUriString.trim()
        if (cleanUri.isEmpty()) return false
        val clipHash = computeClipHash("uri:$cleanUri")
        val clipDir = File(videoDir(), clipHash)
        return if (clipDir.exists()) runCatching { clipDir.deleteRecursively() }.getOrDefault(false) else false
    }

    fun resolveVideoClip(
        request: SceneVideoRequest,
        pexelsApiKey: String = ""
    ): VideoResolveResult {
        return resolveOrExtractVideo(
            videoDir = videoDir(),
            request = request,
            pexelsApiKey = pexelsApiKey,
            httpGetText = { url, headers -> executeGetText(url, headers) },
            httpDownloadToFile = { url, dest -> downloadFile(url, dest) },
            mp4Extractor = { mp4File, outDir -> extractFramesFromFile(mp4File, outDir) },
            uriExtractor = { uriStr, outDir -> extractFramesFromUriString(uriStr, outDir) }
        )
    }

    fun prefetchSceneVideos(
        requests: List<SceneVideoRequest>,
        pexelsApiKey: String = ""
    ): Map<Int, SceneVideoClipManifest> {
        if (requests.isEmpty()) return emptyMap()
        val result = LinkedHashMap<Int, SceneVideoClipManifest>()
        for (req in requests) {
            val resolved = runCatching { resolveVideoClip(req, pexelsApiKey) }.getOrNull()
            if (resolved != null && resolved.frameUrls.isNotEmpty()) {
                result[req.sceneId] = SceneVideoClipManifest(
                    sceneId = req.sceneId,
                    clipHash = resolved.clipHash,
                    frameCount = resolved.frameUrls.size,
                    fps = EXTRACTION_FPS,
                    frameUrls = resolved.frameUrls
                )
            }
        }
        return result
    }

    private fun extractFramesFromFile(mp4File: File, outputClipDir: File): Int {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(mp4File.absolutePath)
            extractFramesFromMediaMetadataRetriever(retriever, outputClipDir)
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun extractFramesFromUriString(uriString: String, outputClipDir: File): Int {
        val uri = Uri.parse(uriString)
        val retriever = MediaMetadataRetriever()
        val directCount = runCatching {
            retriever.setDataSource(context, uri)
            extractFramesFromMediaMetadataRetriever(retriever, outputClipDir)
        }.getOrElse { 0 }
        runCatching { retriever.release() }
        if (directCount > 0) return directCount

        // Fallback: copy content:// stream to temp file so MediaMetadataRetriever works on all SAF providers
        val tempFile = File.createTempFile("saf_vid_", ".mp4.tmp", videoDir())
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { out ->
                    val buf = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_LOCAL_VIDEO_COPY_BYTES) {
                            error("Attached video clip exceeds 512 MB limit")
                        }
                        out.write(buf, 0, read)
                    }
                }
            } ?: error("Unable to open attached video clip URI")
            extractFramesFromFile(tempFile, outputClipDir)
        } finally {
            runCatching { if (tempFile.exists()) tempFile.delete() }
        }
    }

    private fun executeGetText(url: String, headers: Map<String, String>): String? {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .get()
        headers.forEach { (k, v) -> builder.header(k, v) }
        httpClient.newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) {
                error("HTTP ${resp.code}")
            }
            return resp.body?.string()
        }
    }

    private fun downloadFile(url: String, destFile: File) {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "video/mp4,video/*,*/*")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                error("HTTP ${resp.code}")
            }
            val len = resp.body?.contentLength() ?: -1L
            if (len > MAX_VIDEO_DOWNLOAD_BYTES) {
                error("Video exceeds 50 MB limit")
            }
            val body = resp.body ?: error("Empty video response body")
            body.byteStream().use { input ->
                FileOutputStream(destFile).use { out ->
                    val buf = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_VIDEO_DOWNLOAD_BYTES) {
                            error("Downloaded video exceeds 50 MB limit")
                        }
                        out.write(buf, 0, read)
                    }
                }
            }
        }
    }
}
