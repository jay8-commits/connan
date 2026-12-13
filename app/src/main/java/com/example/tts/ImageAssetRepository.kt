package com.example.tts

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.media.ExifInterface
import android.net.Uri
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max

data class ImageCacheStats(
    val fileCount: Int,
    val totalBytes: Long
)

enum class ImageSourceType {
    CACHE,
    LOCAL_URI,
    WIKIMEDIA,
    PEXELS,
    NONE
}

data class SceneImageRequest(
    val sceneId: Int,
    val imageQuery: String = "",
    val imageSource: String = "auto",
    val localUriString: String = ""
)

data class WikimediaImageCandidate(
    val url: String,
    val width: Int,
    val height: Int
)

data class ImageResolveResult(
    val query: String,
    val source: ImageSourceType,
    val file: File?,
    val fromCache: Boolean,
    val errorMessage: String? = null
)

sealed interface TfImgUrlMatch {
    data object NotTfImg : TfImgUrlMatch
    data class Invalid(val rawPath: String, val reason: String) : TfImgUrlMatch
    data class Valid(val filename: String) : TfImgUrlMatch
}

class ImageAssetRepository(
    private val context: Context,
    private val httpClient: OkHttpClient = SharedHttpClients.elevenLabsClient
) {

    companion object {
        const val TF_IMG_DIR_NAME = "tf_img"
        const val TF_IMG_HOST = "tf-assets.local"
        const val TF_IMG_PATH_PREFIX = "/tf_img/"
        const val TF_IMG_URL_PREFIX = "https://$TF_IMG_HOST$TF_IMG_PATH_PREFIX"
        const val TARGET_WIDTH = 1280
        const val TARGET_HEIGHT = 720
        const val JPEG_QUALITY = 85
        const val MIN_SOURCE_WIDTH = 640
        const val MIN_SOURCE_HEIGHT = 360
        const val MIN_VALID_IMAGE_BYTES = 1024L
        const val MAX_IMAGE_DOWNLOAD_BYTES = 25L * 1024L * 1024L
        const val USER_AGENT = "ToonForge/1.0"
        const val WIKIMEDIA_API_ENDPOINT = "https://commons.wikimedia.org/w/api.php"
        const val PEXELS_SEARCH_ENDPOINT = "https://api.pexels.com/v1/search"

        private val inFlightJobs = ConcurrentHashMap<String, CompletableFuture<ImageResolveResult>>()
        private val SAFE_IMG_FILENAME_REGEX = Regex("^[a-z0-9_-]+\\.jpg$")
        private val STORYBOARD_SCENES_ASSIGN_REGEX = Regex(
            """(?:window\s*\.\s*)?STORYBOARD_SCENES\s*=""",
            RegexOption.IGNORE_CASE
        )
        private val UNSUPPORTED_RASTER_EXT = listOf(".svg", ".tif", ".tiff", ".pdf", ".djvu", ".webm", ".ogv", ".ogg")
        private val BASE64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

        fun getImageDir(context: Context): File {
            val dir = File(context.filesDir, TF_IMG_DIR_NAME)
            if (!dir.exists()) {
                dir.mkdirs()
            }
            return dir
        }

        fun normalizeQuery(rawQuery: String?): String =
            rawQuery.orEmpty().trim().replace(Regex("\\s+"), " ")

        fun normalizeSource(rawSource: String?): String {
            return when (rawSource.orEmpty().trim().lowercase(Locale.US)) {
                "wikimedia" -> "wikimedia"
                "pexels" -> "pexels"
                else -> "auto"
            }
        }

        fun cacheFilenameForQuery(rawQuery: String, rawSource: String = "auto"): String {
            val cleanQuery = normalizeQuery(rawQuery)
            val cleanSource = normalizeSource(rawSource)
            val slug = cleanQuery
                .lowercase(Locale.US)
                .replace(Regex("[^a-z0-9]+"), "_")
                .replace(Regex("_+"), "_")
                .trim('_')
                .take(48)
                .ifEmpty { "img" }
            val digestInput = "$cleanSource|${cleanQuery.lowercase(Locale.US)}"
            val hashHex = sha256Hex(digestInput).take(10)
            val candidate = "${slug}_${hashHex}.jpg"
            return if (isValidImageFilename(candidate)) candidate else "img_${hashHex}.jpg"
        }

        fun isValidImageFilename(filename: String): Boolean {
            if (filename.isBlank() || filename.length > 160) return false
            if (filename.contains("..") || filename.contains('/') || filename.contains('\\')) return false
            return SAFE_IMG_FILENAME_REGEX.matches(filename)
        }

        fun buildImageUrl(filename: String): String = "$TF_IMG_URL_PREFIX$filename"

        fun parseTfImgRequestUrl(rawUrl: String?): TfImgUrlMatch {
            val url = rawUrl?.trim().orEmpty()
            if (url.isEmpty()) return TfImgUrlMatch.NotTfImg

            val schemeSep = url.indexOf("://")
            if (schemeSep <= 0) return TfImgUrlMatch.NotTfImg
            val scheme = url.substring(0, schemeSep).lowercase(Locale.US)
            if (scheme != "https") return TfImgUrlMatch.NotTfImg

            val afterScheme = url.substring(schemeSep + 3)
            val slashIdx = afterScheme.indexOf('/')
            if (slashIdx <= 0) return TfImgUrlMatch.NotTfImg

            val authority = afterScheme.substring(0, slashIdx).lowercase(Locale.US)
            if (authority != TF_IMG_HOST) return TfImgUrlMatch.NotTfImg

            val pathAndRest = afterScheme.substring(slashIdx)
            if (!pathAndRest.startsWith(TF_IMG_PATH_PREFIX)) {
                return TfImgUrlMatch.NotTfImg
            }

            val remainder = pathAndRest.removePrefix(TF_IMG_PATH_PREFIX)
            if (remainder.isEmpty()) {
                return TfImgUrlMatch.Invalid("", "Empty tf_img filename")
            }
            if (remainder.contains('?') || remainder.contains('#') || remainder.contains('%') ||
                remainder.contains('/') || remainder.contains('\\')
            ) {
                return TfImgUrlMatch.Invalid(remainder, "Disallowed characters or path separators in tf_img URL")
            }
            if (!isValidImageFilename(remainder)) {
                return TfImgUrlMatch.Invalid(remainder, "Invalid image filename '$remainder'")
            }
            return TfImgUrlMatch.Valid(remainder)
        }

        fun resolveImageFileByName(imgDir: File, filename: String): File? {
            if (!isValidImageFilename(filename)) return null
            return runCatching {
                val canonicalDir = imgDir.canonicalFile
                val candidate = File(canonicalDir, filename).canonicalFile
                if (candidate.parentFile != canonicalDir) return null
                candidate
            }.getOrNull()
        }

        fun interceptWebViewRequest(
            context: Context,
            request: WebResourceRequest?
        ): WebResourceResponse? {
            val rawUrl = request?.url?.toString()
            return when (val match = parseTfImgRequestUrl(rawUrl)) {
                TfImgUrlMatch.NotTfImg -> null
                is TfImgUrlMatch.Invalid -> {
                    DiagnosticLogBuffer.record(
                        "TF_IMG",
                        "Rejected invalid tf_img request '${match.rawPath}': ${match.reason}",
                        isError = true
                    )
                    notFoundResponse()
                }
                is TfImgUrlMatch.Valid -> {
                    val file = resolveImageFileByName(getImageDir(context), match.filename)
                    if (!isCacheFileValid(file)) {
                        notFoundResponse()
                    } else {
                        runCatching {
                            WebResourceResponse(
                                "image/jpeg",
                                "UTF-8",
                                200,
                                "OK",
                                mapOf("Access-Control-Allow-Origin" to "*"),
                                FileInputStream(file!!)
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

        fun resolveCacheFile(imgDir: File, rawQuery: String, rawSource: String = "auto"): File? {
            val filename = cacheFilenameForQuery(rawQuery, rawSource)
            return resolveImageFileByName(imgDir, filename)
        }

        fun isCacheFileValid(file: File?): Boolean =
            file != null && file.isFile && file.length() >= MIN_VALID_IMAGE_BYTES

        fun getCacheStats(imgDir: File): ImageCacheStats {
            if (!imgDir.exists() || !imgDir.isDirectory) return ImageCacheStats(0, 0L)
            val files = imgDir.listFiles()?.filter { it.isFile && isValidImageFilename(it.name) } ?: emptyList()
            return ImageCacheStats(
                fileCount = files.size,
                totalBytes = files.sumOf { it.length() }
            )
        }

        fun clearCache(imgDir: File): Int {
            if (!imgDir.exists() || !imgDir.isDirectory) return 0
            val files = imgDir.listFiles()?.filter {
                it.isFile && (isValidImageFilename(it.name) || it.name.endsWith(".tmp"))
            } ?: emptyList()
            var removed = 0
            for (f in files) {
                if (f.delete()) {
                    if (isValidImageFilename(f.name)) removed++
                }
            }
            if (removed > 0) {
                DiagnosticLogBuffer.record("TF_IMG", "Cleared $removed cached image file(s)")
            }
            return removed
        }

        fun buildWikimediaSearchUrl(query: String): String {
            val encoded = URLEncoder.encode(normalizeQuery(query), "UTF-8")
            return "$WIKIMEDIA_API_ENDPOINT?action=query&generator=search" +
                "&gsrsearch=filetype:bitmap+$encoded" +
                "&gsrnamespace=6&gsrlimit=6&prop=imageinfo&iiprop=url|size&iiurlwidth=1280&format=json"
        }

        fun parseWikimediaSearchCandidates(jsonText: String): List<WikimediaImageCandidate> {
            if (jsonText.isBlank()) return emptyList()
            return runCatching {
                val root = JSONObject(jsonText)
                val queryObj = root.optJSONObject("query") ?: return emptyList()
                val pagesObj = queryObj.optJSONObject("pages") ?: return emptyList()

                val candidates = ArrayList<WikimediaImageCandidate>()
                val keys = pagesObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val page = pagesObj.optJSONObject(key) ?: continue
                    val imageInfoArr = page.optJSONArray("imageinfo") ?: continue
                    if (imageInfoArr.length() == 0) continue
                    val info = imageInfoArr.optJSONObject(0) ?: continue

                    val origW = info.optInt("width", 0).takeIf { it > 0 } ?: info.optInt("thumbwidth", 0)
                    val origH = info.optInt("height", 0).takeIf { it > 0 } ?: info.optInt("thumbheight", 0)
                    if (origW < MIN_SOURCE_WIDTH || origH < MIN_SOURCE_HEIGHT) continue

                    val thumbUrl = info.optString("thumburl", "").trim()
                    val origUrl = info.optString("url", "").trim()
                    val selectedUrl = when {
                        isSafeRasterHttpsUrl(thumbUrl) -> thumbUrl
                        isSafeRasterHttpsUrl(origUrl) -> origUrl
                        else -> ""
                    }
                    if (selectedUrl.isNotEmpty()) {
                        candidates.add(
                            WikimediaImageCandidate(
                                url = selectedUrl,
                                width = origW,
                                height = origH
                            )
                        )
                    }
                }

                // Prefer landscape bitmaps closest to 1280px width first
                candidates.sortedWith(
                    compareByDescending<WikimediaImageCandidate> { it.width >= it.height }
                        .thenBy { abs(it.width - TARGET_WIDTH) }
                        .thenByDescending { it.width.toLong() * it.height.toLong() }
                )
            }.getOrDefault(emptyList())
        }

        fun buildPexelsSearchUrl(query: String): String {
            val encoded = URLEncoder.encode(normalizeQuery(query), "UTF-8")
            return "$PEXELS_SEARCH_ENDPOINT?query=$encoded&orientation=landscape&size=large&per_page=5"
        }

        fun parsePexelsImageUrls(jsonText: String): List<String> {
            if (jsonText.isBlank()) return emptyList()
            return runCatching {
                val root = JSONObject(jsonText)
                val photos = root.optJSONArray("photos") ?: return emptyList()
                val urls = ArrayList<String>()
                for (i in 0 until photos.length()) {
                    val photo = photos.optJSONObject(i) ?: continue
                    val src = photo.optJSONObject("src") ?: continue
                    val large2x = src.optString("large2x", "").trim()
                    val large = src.optString("large", "").trim()
                    val chosen = when {
                        large2x.startsWith("https://", ignoreCase = true) -> large2x
                        large.startsWith("https://", ignoreCase = true) -> large
                        else -> ""
                    }
                    if (chosen.isNotEmpty()) {
                        urls.add(chosen)
                    }
                }
                urls
            }.getOrDefault(emptyList())
        }

        fun isLikelyHtmlOrTextPayload(bytes: ByteArray): Boolean {
            if (bytes.isEmpty()) return true
            val headAscii = String(bytes, 0, minOf(bytes.size, 64), Charsets.US_ASCII)
                .trimStart()
                .lowercase(Locale.US)
            return headAscii.startsWith("<!doctype") ||
                headAscii.startsWith("<html") ||
                headAscii.startsWith("<?xml") ||
                headAscii.startsWith("{")
        }

        fun transcodeTo1280x720Jpeg(rawBytes: ByteArray): ByteArray? {
            if (rawBytes.isEmpty() || rawBytes.size > MAX_IMAGE_DOWNLOAD_BYTES) return null
            if (isLikelyHtmlOrTextPayload(rawBytes)) return null

            var decodedBitmap: Bitmap? = null
            var targetBitmap: Bitmap? = null
            return try {
                val boundsOpts = BitmapFactory.Options().apply {
                    inJustDecodeBounds = true
                }
                BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOpts)
                val rawW = boundsOpts.outWidth
                val rawH = boundsOpts.outHeight
                if (rawW < 320 || rawH < 180) return null

                var sampleSize = 1
                while ((rawW / (sampleSize * 2)) >= TARGET_WIDTH &&
                    (rawH / (sampleSize * 2)) >= TARGET_HEIGHT
                ) {
                    sampleSize *= 2
                }

                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                decodedBitmap = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                    ?: return null
                val orientation = runCatching {
                    ExifInterface(ByteArrayInputStream(rawBytes))
                        .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
                val rotationDeg = when (orientation) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
                val effW = if (rotationDeg == 90f || rotationDeg == 270f) decodedBitmap.height else decodedBitmap.width
                val effH = if (rotationDeg == 90f || rotationDeg == 270f) decodedBitmap.width else decodedBitmap.height
                if (effW <= 0 || effH <= 0) return null

                targetBitmap = Bitmap.createBitmap(TARGET_WIDTH, TARGET_HEIGHT, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(targetBitmap)
                val scale = max(TARGET_WIDTH.toFloat() / effW.toFloat(), TARGET_HEIGHT.toFloat() / effH.toFloat())
                val matrix = Matrix().apply {
                    postTranslate(-decodedBitmap.width * 0.5f, -decodedBitmap.height * 0.5f)
                    if (rotationDeg != 0f) postRotate(rotationDeg)
                    postScale(scale, scale)
                    postTranslate(TARGET_WIDTH * 0.5f, TARGET_HEIGHT * 0.5f)
                }
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(decodedBitmap, matrix, paint)

                val baos = ByteArrayOutputStream()
                val ok = targetBitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, baos)
                if (!ok) return null
                val encoded = baos.toByteArray()
                if (encoded.size < MIN_VALID_IMAGE_BYTES) null else encoded
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { decodedBitmap?.recycle() }
                runCatching { targetBitmap?.recycle() }
            }
        }

        fun extractSceneImageRequests(
            htmlDocument: String?,
            scenes: List<SceneScript> = emptyList(),
            attachedSceneImages: Map<Int, String> = emptyMap()
        ): List<SceneImageRequest> {
            val bySceneId = LinkedHashMap<Int, SceneImageRequest>()

            // 1. User-attached local photos always take priority for their assigned sceneId
            attachedSceneImages.toSortedMap().forEach { (sceneId, uri) ->
                val cleanUri = uri.trim()
                if (sceneId > 0 && cleanUri.isNotEmpty()) {
                    bySceneId[sceneId] = SceneImageRequest(
                        sceneId = sceneId,
                        imageQuery = "",
                        imageSource = "local",
                        localUriString = cleanUri
                    )
                }
            }

            if (!htmlDocument.isNullOrBlank() && htmlDocument.contains("STORYBOARD_SCENES", ignoreCase = true)) {
                val arr = extractStoryboardScenesJsonArray(htmlDocument)
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val query = normalizeQuery(
                            obj.optString("imageQuery", "").ifBlank { obj.optString("image_query", "") }
                        )
                        if (query.isBlank()) continue
                        val sceneId = obj.optInt("id", i + 1).let { if (it > 0) it else i + 1 }
                        val source = normalizeSource(
                            obj.optString("imageSource", "").ifBlank { obj.optString("image_source", "auto") }
                        )
                        val existing = bySceneId[sceneId]
                        if (existing == null) {
                            bySceneId[sceneId] = SceneImageRequest(
                                sceneId = sceneId,
                                imageQuery = query,
                                imageSource = source
                            )
                        } else if (existing.imageQuery.isBlank()) {
                            bySceneId[sceneId] = existing.copy(imageQuery = query, imageSource = source)
                        }
                    }
                }
            }

            scenes.forEachIndexed { idx, scene ->
                val query = normalizeQuery(scene.imageQuery)
                if (query.isNotBlank()) {
                    val sceneId = scene.sceneId.takeIf { it > 0 } ?: (idx + 1)
                    val existing = bySceneId[sceneId]
                    if (existing == null) {
                        bySceneId[sceneId] = SceneImageRequest(
                            sceneId = sceneId,
                            imageQuery = query,
                            imageSource = normalizeSource(scene.imageSource)
                        )
                    } else if (existing.imageQuery.isBlank()) {
                        bySceneId[sceneId] = existing.copy(
                            imageQuery = query,
                            imageSource = normalizeSource(scene.imageSource)
                        )
                    }
                }
            }

            return bySceneId.values.toList()
        }

        fun encodeJpegDataUrl(bytes: ByteArray): String =
            "data:image/jpeg;base64,${encodeBase64(bytes)}"

        fun encodeBase64(bytes: ByteArray): String {
            if (bytes.isEmpty()) return ""
            val sb = StringBuilder(((bytes.size + 2) / 3) * 4)
            var i = 0
            while (i < bytes.size) {
                val b0 = bytes[i].toInt() and 0xFF
                val hasB1 = i + 1 < bytes.size
                val hasB2 = i + 2 < bytes.size
                val b1 = if (hasB1) bytes[i + 1].toInt() and 0xFF else 0
                val b2 = if (hasB2) bytes[i + 2].toInt() and 0xFF else 0
                val triple = (b0 shl 16) or (b1 shl 8) or b2

                sb.append(BASE64_ALPHABET[(triple ushr 18) and 0x3F])
                sb.append(BASE64_ALPHABET[(triple ushr 12) and 0x3F])
                sb.append(if (hasB1) BASE64_ALPHABET[(triple ushr 6) and 0x3F] else '=')
                sb.append(if (hasB2) BASE64_ALPHABET[triple and 0x3F] else '=')
                i += 3
            }
            return sb.toString()
        }

        fun formatBytes(bytes: Long): String {
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
            return String.format(Locale.US, "%.2f MB", kb / 1024.0)
        }

        internal fun resolveOrDownloadImage(
            imgDir: File,
            rawQuery: String,
            rawSource: String,
            pexelsApiKey: String,
            httpGetText: (url: String, headers: Map<String, String>) -> String?,
            httpDownloadBytes: (url: String) -> ByteArray?,
            bitmapTranscoder: (ByteArray) -> ByteArray? = ::transcodeTo1280x720Jpeg
        ): ImageResolveResult {
            val cleanQuery = normalizeQuery(rawQuery)
            val cleanSource = normalizeSource(rawSource)
            if (cleanQuery.isBlank()) {
                return ImageResolveResult(
                    query = "",
                    source = ImageSourceType.NONE,
                    file = null,
                    fromCache = false,
                    errorMessage = "Empty imageQuery"
                )
            }

            if (!imgDir.exists()) {
                imgDir.mkdirs()
            }
            val destFile = resolveCacheFile(imgDir, cleanQuery, cleanSource)
                ?: return ImageResolveResult(
                    query = cleanQuery,
                    source = ImageSourceType.NONE,
                    file = null,
                    fromCache = false,
                    errorMessage = "Invalid cache path for '$cleanQuery'"
                )

            if (isCacheFileValid(destFile)) {
                DiagnosticLogBuffer.record(
                    "TF_IMG",
                    "Cache hit: ${destFile.name} (${formatBytes(destFile.length())}) for '$cleanQuery'"
                )
                return ImageResolveResult(
                    query = cleanQuery,
                    source = ImageSourceType.CACHE,
                    file = destFile,
                    fromCache = true
                )
            }

            val lockKey = runCatching { destFile.canonicalPath }.getOrElse { destFile.absolutePath }
            while (true) {
                val newFuture = CompletableFuture<ImageResolveResult>()
                val existing = inFlightJobs.putIfAbsent(lockKey, newFuture)
                if (existing != null) {
                    val awaited = runCatching { existing.get() }.getOrNull()
                    if (awaited != null) {
                        return awaited
                    }
                    continue
                }

                return try {
                    val resolved = performResolveOrDownloadImage(
                        imgDir = imgDir,
                        destFile = destFile,
                        cleanQuery = cleanQuery,
                        cleanSource = cleanSource,
                        pexelsApiKey = pexelsApiKey,
                        httpGetText = httpGetText,
                        httpDownloadBytes = httpDownloadBytes,
                        bitmapTranscoder = bitmapTranscoder
                    )
                    newFuture.complete(resolved)
                    resolved
                } catch (t: Throwable) {
                    val fallback = ImageResolveResult(
                        query = cleanQuery,
                        source = ImageSourceType.NONE,
                        file = null,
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

        private fun performResolveOrDownloadImage(
            imgDir: File,
            destFile: File,
            cleanQuery: String,
            cleanSource: String,
            pexelsApiKey: String,
            httpGetText: (url: String, headers: Map<String, String>) -> String?,
            httpDownloadBytes: (url: String) -> ByteArray?,
            bitmapTranscoder: (ByteArray) -> ByteArray?
        ): ImageResolveResult {
            if (isCacheFileValid(destFile)) {
                DiagnosticLogBuffer.record(
                    "TF_IMG",
                    "Cache hit: ${destFile.name} (${formatBytes(destFile.length())}) for '$cleanQuery'"
                )
                return ImageResolveResult(
                    query = cleanQuery,
                    source = ImageSourceType.CACHE,
                    file = destFile,
                    fromCache = true
                )
            }

            val cleanPexelsKey = pexelsApiKey.replace("\r", "").replace("\n", "").trim()
            var lastError: String? = null

            fun tryDownloadAndCache(candidateUrls: List<String>, sourceType: ImageSourceType): ImageResolveResult? {
                for (url in candidateUrls.take(3)) {
                    val rawBytes = runCatching { httpDownloadBytes(url) }.getOrElse { err ->
                        lastError = err.message ?: err.javaClass.simpleName
                        null
                    } ?: continue

                    if (isLikelyHtmlOrTextPayload(rawBytes)) {
                        lastError = "Non-image payload returned from $url"
                        continue
                    }

                    val jpegBytes = runCatching { bitmapTranscoder(rawBytes) }.getOrNull()
                    if (jpegBytes == null || jpegBytes.size < MIN_VALID_IMAGE_BYTES) {
                        lastError = "Image decode/downscale rejected for $url"
                        continue
                    }

                    var tempFile: File? = null
                    try {
                        tempFile = File.createTempFile("img_", ".tmp", imgDir)
                        FileOutputStream(tempFile).use { it.write(jpegBytes) }
                        if (destFile.exists()) {
                            destFile.delete()
                        }
                        if (!tempFile.renameTo(destFile)) {
                            tempFile.copyTo(destFile, overwrite = true)
                            tempFile.delete()
                        }
                        DiagnosticLogBuffer.record(
                            "TF_IMG",
                            "Cached ${sourceType.name.lowercase(Locale.US)} image: ${destFile.name} (${formatBytes(destFile.length())}) for '$cleanQuery'"
                        )
                        return ImageResolveResult(
                            query = cleanQuery,
                            source = sourceType,
                            file = destFile,
                            fromCache = false
                        )
                    } catch (e: Exception) {
                        lastError = e.message ?: e.javaClass.simpleName
                    } finally {
                        if (tempFile != null && tempFile.exists()) {
                            runCatching { tempFile.delete() }
                        }
                    }
                }
                return null
            }

            // Tier 1: Wikimedia Commons API (no key needed)
            if (cleanSource == "wikimedia" || cleanSource == "auto") {
                val wikiUrls = runCatching {
                    val searchUrl = buildWikimediaSearchUrl(cleanQuery)
                    val json = httpGetText(searchUrl, emptyMap())
                    if (json.isNullOrBlank()) {
                        lastError = "Empty Wikimedia response"
                        emptyList()
                    } else {
                        parseWikimediaSearchCandidates(json).map { it.url }
                    }
                }.getOrElse { err ->
                    lastError = err.message ?: err.javaClass.simpleName
                    emptyList()
                }
                if (wikiUrls.isNotEmpty()) {
                    tryDownloadAndCache(wikiUrls, ImageSourceType.WIKIMEDIA)?.let { return it }
                } else if (lastError == null) {
                    lastError = "No Wikimedia bitmap >= ${MIN_SOURCE_WIDTH}x${MIN_SOURCE_HEIGHT}"
                }
            }

            // Tier 2: Pexels API (when explicitly requested or as "auto" fallback when key is set)
            val shouldTryPexels = (cleanSource == "pexels" || cleanSource == "auto") && cleanPexelsKey.isNotBlank()
            if (shouldTryPexels) {
                val pexelsUrls = runCatching {
                    val searchUrl = buildPexelsSearchUrl(cleanQuery)
                    val json = httpGetText(searchUrl, mapOf("Authorization" to cleanPexelsKey))
                    if (json.isNullOrBlank()) {
                        lastError = "Empty Pexels response"
                        emptyList()
                    } else {
                        parsePexelsImageUrls(json)
                    }
                }.getOrElse { err ->
                    lastError = err.message ?: err.javaClass.simpleName
                    emptyList()
                }
                if (pexelsUrls.isNotEmpty()) {
                    tryDownloadAndCache(pexelsUrls, ImageSourceType.PEXELS)?.let { return it }
                } else if (lastError == null) {
                    lastError = "No Pexels photos matched"
                }
            }

            DiagnosticLogBuffer.record(
                "TF_IMG",
                "No image cached for '$cleanQuery', using procedural canvas fallback"
            )
            return ImageResolveResult(
                query = cleanQuery,
                source = ImageSourceType.NONE,
                file = null,
                fromCache = false,
                errorMessage = lastError ?: "No image resolved"
            )
        }

        private fun isSafeRasterHttpsUrl(url: String): Boolean {
            if (!url.startsWith("https://", ignoreCase = true)) return false
            val pathPart = url.substringBefore('?').substringBefore('#').lowercase(Locale.US)
            return UNSUPPORTED_RASTER_EXT.none { pathPart.endsWith(it) }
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

    fun imageDir(): File = getImageDir(context)

    fun getCacheStats(): ImageCacheStats = getCacheStats(imageDir())

    fun clearCache(): Int = clearCache(imageDir())

    fun invalidateLocalUriCache(localUriString: String): Boolean {
        val cleanUri = localUriString.trim()
        if (cleanUri.isEmpty()) return false
        val hashHex = sha256Hex("local|$cleanUri").take(12)
        val filename = "local_${hashHex}.jpg"
        val destFile = resolveImageFileByName(imageDir(), filename) ?: return false
        return if (destFile.exists()) runCatching { destFile.delete() }.getOrDefault(false) else false
    }

    fun resolveOrDownloadImage(
        rawQuery: String,
        rawSource: String = "auto",
        pexelsApiKey: String = ""
    ): ImageResolveResult {
        return resolveOrDownloadImage(
            imgDir = imageDir(),
            rawQuery = rawQuery,
            rawSource = rawSource,
            pexelsApiKey = pexelsApiKey,
            httpGetText = { url, headers -> executeGetText(url, headers) },
            httpDownloadBytes = { url -> executeGetBytes(url) }
        )
    }

    fun resolveLocalImage(localUriString: String): ImageResolveResult {
        val cleanUri = localUriString.trim()
        if (cleanUri.isEmpty()) {
            return ImageResolveResult(
                query = "",
                source = ImageSourceType.NONE,
                file = null,
                fromCache = false,
                errorMessage = "Empty local image URI"
            )
        }
        val imgDir = imageDir()
        val hashHex = sha256Hex("local|$cleanUri").take(12)
        val filename = "local_${hashHex}.jpg"
        val destFile = resolveImageFileByName(imgDir, filename)
            ?: return ImageResolveResult(
                query = cleanUri,
                source = ImageSourceType.NONE,
                file = null,
                fromCache = false,
                errorMessage = "Invalid local cache path"
            )
        if (isCacheFileValid(destFile)) {
            return ImageResolveResult(
                query = cleanUri,
                source = ImageSourceType.CACHE,
                file = destFile,
                fromCache = true
            )
        }
        return runCatching {
            val uri = Uri.parse(cleanUri)
            val rawBytes = if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                File(uri.path!!).readBytes()
            } else {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("Unable to open local photo URI")
            }
            val jpegBytes = transcodeTo1280x720Jpeg(rawBytes)
                ?: error("Unsupported or too small image dimensions")
            val tmp = File.createTempFile("local_img_", ".tmp", imgDir)
            try {
                FileOutputStream(tmp).use { it.write(jpegBytes) }
                if (destFile.exists()) destFile.delete()
                if (!tmp.renameTo(destFile)) {
                    tmp.copyTo(destFile, overwrite = true)
                    tmp.delete()
                }
            } finally {
                if (tmp.exists()) runCatching { tmp.delete() }
            }
            DiagnosticLogBuffer.record(
                "TF_IMG",
                "Cached local user photo: ${destFile.name} (${formatBytes(destFile.length())})"
            )
            ImageResolveResult(
                query = cleanUri,
                source = ImageSourceType.LOCAL_URI,
                file = destFile,
                fromCache = false
            )
        }.getOrElse { err ->
            ImageResolveResult(
                query = cleanUri,
                source = ImageSourceType.NONE,
                file = null,
                fromCache = false,
                errorMessage = err.message ?: err.javaClass.simpleName
            )
        }
    }

    /**
     * Resolves and caches documentary/B-roll images for all requested scenes, returning
     * `sceneId -> "https://tf-assets.local/tf_img/<filename>"` with zero Base64 bloat.
     * Never throws on network or offline failures.
     */
    fun prefetchSceneImageUrls(
        requests: List<SceneImageRequest>,
        pexelsApiKey: String
    ): Map<Int, String> {
        if (requests.isEmpty()) return emptyMap()
        val imageUrls = LinkedHashMap<Int, String>()

        for (req in requests) {
            val result = runCatching {
                if (req.localUriString.isNotBlank()) {
                    val localRes = resolveLocalImage(req.localUriString)
                    if (localRes.file != null || req.imageQuery.isBlank()) {
                        localRes
                    } else {
                        resolveOrDownloadImage(
                            rawQuery = req.imageQuery,
                            rawSource = req.imageSource,
                            pexelsApiKey = pexelsApiKey
                        )
                    }
                } else {
                    resolveOrDownloadImage(
                        rawQuery = req.imageQuery,
                        rawSource = req.imageSource,
                        pexelsApiKey = pexelsApiKey
                    )
                }
            }.getOrNull()
            val file = result?.file
            if (file != null && isCacheFileValid(file) && isValidImageFilename(file.name)) {
                imageUrls[req.sceneId] = buildImageUrl(file.name)
            }
        }
        return imageUrls
    }

    /**
     * Legacy Base64 helper retained only for unit tests/backward compatibility.
     * Runtime rendering uses [prefetchSceneImageUrls] with `tf-assets.local`.
     */
    fun prefetchSceneImagesAsBase64(
        requests: List<SceneImageRequest>,
        pexelsApiKey: String
    ): Map<Int, String> {
        if (requests.isEmpty()) return emptyMap()
        val dataUrls = LinkedHashMap<Int, String>()
        val encodedCacheByFilePath = HashMap<String, String>()

        for (req in requests) {
            val result = runCatching {
                if (req.localUriString.isNotBlank()) {
                    resolveLocalImage(req.localUriString)
                } else {
                    resolveOrDownloadImage(
                        rawQuery = req.imageQuery,
                        rawSource = req.imageSource,
                        pexelsApiKey = pexelsApiKey
                    )
                }
            }.getOrNull()
            val file = result?.file
            if (file != null && isCacheFileValid(file)) {
                val dataUrl = encodedCacheByFilePath.getOrPut(file.absolutePath) {
                    runCatching { encodeJpegDataUrl(file.readBytes()) }.getOrDefault("")
                }
                if (dataUrl.isNotEmpty()) {
                    dataUrls[req.sceneId] = dataUrl
                }
            }
        }
        return dataUrls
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

    private fun executeGetBytes(url: String): ByteArray? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "image/jpeg,image/png,image/webp,image/*,*/*")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                error("HTTP ${resp.code}")
            }
            val len = resp.body?.contentLength() ?: -1L
            if (len > MAX_IMAGE_DOWNLOAD_BYTES) {
                error("Image exceeds ${formatBytes(MAX_IMAGE_DOWNLOAD_BYTES)} limit")
            }
            val bytes = resp.body?.bytes() ?: return null
            if (bytes.size > MAX_IMAGE_DOWNLOAD_BYTES) {
                error("Downloaded image exceeds ${formatBytes(MAX_IMAGE_DOWNLOAD_BYTES)} limit")
            }
            return bytes
        }
    }
}
