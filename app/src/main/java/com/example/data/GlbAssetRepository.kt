package com.example.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import com.example.render.GlbBinaryParser
import com.example.render.GlbMetadata
import com.example.service.DiagnosticLogBuffer
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Locale

data class GlbModelAsset(
    val fileName: String,
    val filePath: String,
    val fileSizeBytes: Long,
    val modifiedAtMs: Long,
    val metadata: GlbMetadata
) {
    val assetUrl: String get() = "${GlbAssetRepository.TF_ASSET_URL_PREFIX}$fileName"
}

sealed interface TfAssetUrlMatch {
    data object NotTfAsset : TfAssetUrlMatch
    data class Invalid(val rawName: String, val reason: String) : TfAssetUrlMatch
    data class Valid(val filename: String) : TfAssetUrlMatch
}

data class RemoteGlbServeResult(
    val cacheFilename: String,
    val cacheFile: File?,
    val fromCache: Boolean,
    val errorMessage: String? = null
)

class GlbAssetRepository(private val context: Context) {

    companion object {
        const val TF_ASSET_DIR_NAME = "tf_assets"
        const val TF_ASSET_HOST = "appassets.androidplatform.net"
        const val TF_ASSET_PATH_PREFIX = "/tf-asset/"
        const val TF_ASSET_URL_PREFIX = "https://$TF_ASSET_HOST$TF_ASSET_PATH_PREFIX"
        const val GLB_MIME_TYPE = "model/gltf-binary"
        const val MAX_REMOTE_GLB_BYTES = 25L * 1024L * 1024L
        const val REMOTE_CONNECT_TIMEOUT_MS = 30_000
        const val REMOTE_READ_TIMEOUT_MS = 30_000
        private const val MAX_REMOTE_REDIRECTS = 5
        private const val MAX_FILENAME_LENGTH = 180

        private val SAFE_FILENAME_REGEX = Regex("^[A-Za-z0-9._-]+$")
        private val TF_ASSET_HTML_REGEX = Regex(
            """https://appassets\.androidplatform\.net/tf-asset/([^\s"'<>)]*)""",
            RegexOption.IGNORE_CASE
        )
        private val HTTPS_URL_HTML_REGEX = Regex(
            """https://[^\s"'<>)]+""",
            RegexOption.IGNORE_CASE
        )

        fun getAssetsDir(context: Context): File {
            val dir = File(context.filesDir, TF_ASSET_DIR_NAME)
            if (!dir.exists()) {
                dir.mkdirs()
            }
            return dir
        }

        /**
         * Strict filename validation:
         * - Only letters, digits, dot, dash, underscore
         * - Rejects empty, ".", "..", path separators, percent-encoding, or whitespace
         */
        fun isValidAssetFilename(filename: String): Boolean {
            if (filename.isEmpty() || filename.length > MAX_FILENAME_LENGTH) return false
            if (filename == "." || filename == "..") return false
            if (!SAFE_FILENAME_REGEX.matches(filename)) return false
            return true
        }

        /**
         * Parses a WebView request URL for `https://appassets.androidplatform.net/tf-asset/<filename>`.
         * Uses raw string checks so encoded path traversal (%2e%2e%2f), nested paths, or queries are caught.
         */
        fun parseTfAssetRequestUrl(rawUrl: String?): TfAssetUrlMatch {
            val url = rawUrl?.trim().orEmpty()
            if (url.isEmpty()) return TfAssetUrlMatch.NotTfAsset

            val schemeSep = url.indexOf("://")
            if (schemeSep <= 0) return TfAssetUrlMatch.NotTfAsset
            val scheme = url.substring(0, schemeSep).lowercase(Locale.US)
            if (scheme != "https") return TfAssetUrlMatch.NotTfAsset

            val afterScheme = url.substring(schemeSep + 3)
            val slashIdx = afterScheme.indexOf('/')
            if (slashIdx <= 0) return TfAssetUrlMatch.NotTfAsset

            val authority = afterScheme.substring(0, slashIdx).lowercase(Locale.US)
            if (authority != TF_ASSET_HOST) return TfAssetUrlMatch.NotTfAsset

            val pathAndRest = afterScheme.substring(slashIdx)
            if (!pathAndRest.startsWith(TF_ASSET_PATH_PREFIX)) {
                return TfAssetUrlMatch.NotTfAsset
            }

            val remainder = pathAndRest.removePrefix(TF_ASSET_PATH_PREFIX)
            if (remainder.isEmpty()) {
                return TfAssetUrlMatch.Invalid("", "Empty asset filename")
            }
            if (remainder.contains('?') || remainder.contains('#')) {
                return TfAssetUrlMatch.Invalid(remainder, "Query/fragment not allowed in tf-asset URL")
            }
            if (remainder.contains('/') || remainder.contains('\\') || remainder.contains('%')) {
                return TfAssetUrlMatch.Invalid(remainder, "Path separators or percent-encoding not allowed")
            }
            if (!isValidAssetFilename(remainder)) {
                return TfAssetUrlMatch.Invalid(remainder, "Filename contains disallowed characters")
            }
            return TfAssetUrlMatch.Valid(remainder)
        }

        /**
         * Checks whether [rawUrl] is a remote `https://` URL (excluding `appassets.androidplatform.net`)
         * whose last path segment ends with `.glb` (case-insensitive).
         */
        fun isRemoteGlbUrl(rawUrl: String?, lastPathSegmentOverride: String? = null): Boolean {
            val url = rawUrl?.trim().orEmpty()
            if (!url.startsWith("https://", ignoreCase = true)) return false

            val afterScheme = url.substring(8)
            val slashIdx = afterScheme.indexOf('/')
            if (slashIdx <= 0) return false
            val authority = afterScheme.substring(0, slashIdx).lowercase(Locale.US)
            if (authority == TF_ASSET_HOST) return false

            val segment = lastPathSegmentOverride?.takeIf { it.isNotBlank() }
                ?: extractLastPathSegment(afterScheme.substring(slashIdx))
            return segment.endsWith(".glb", ignoreCase = true)
        }

        internal fun extractLastPathSegment(pathAndQuery: String): String {
            val pathOnly = pathAndQuery
                .substringBefore('?')
                .substringBefore('#')
                .trimEnd('/')
            val rawSegment = pathOnly.substringAfterLast('/')
            return runCatching {
                URLDecoder.decode(rawSegment, "UTF-8")
            }.getOrDefault(rawSegment)
        }

        /**
         * Derives deterministic cache filename `<sanitized_base_name>_<8char_sha256>.glb`
         * from a remote `.glb` URL.
         */
        fun computeRemoteCacheFilename(rawUrl: String, lastPathSegmentOverride: String? = null): String {
            val trimmed = rawUrl.trim()
            val afterScheme = if (trimmed.contains("://")) trimmed.substringAfter("://") else trimmed
            val pathAndQuery = if (afterScheme.contains('/')) "/" + afterScheme.substringAfter('/') else ""
            val segment = lastPathSegmentOverride?.takeIf { it.isNotBlank() }
                ?: extractLastPathSegment(pathAndQuery)

            val withoutExt = if (segment.endsWith(".glb", ignoreCase = true)) {
                segment.dropLast(4)
            } else {
                segment
            }
            val sanitizedBase = withoutExt
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .replace(Regex("_+"), "_")
                .trim('_', '.')
                .take(120)
                .ifEmpty { "model" }

            val digest = MessageDigest.getInstance("SHA-256")
                .digest(trimmed.toByteArray(Charsets.UTF_8))
            val hash8 = digest.take(4).joinToString("") { b -> "%02x".format(Locale.US, b) }
            val candidate = "${sanitizedBase}_${hash8}.glb"
            return if (isValidAssetFilename(candidate)) candidate else "model_${hash8}.glb"
        }

        fun extractTfAssetUrlsFromHtml(htmlDocument: String): List<String> {
            if (!htmlDocument.contains(TF_ASSET_HOST, ignoreCase = true)) return emptyList()
            return TF_ASSET_HTML_REGEX.findAll(htmlDocument)
                .map { it.value }
                .distinct()
                .toList()
        }

        fun extractRemoteGlbUrlsFromHtml(htmlDocument: String): List<String> {
            if (!htmlDocument.contains(".glb", ignoreCase = true)) return emptyList()
            return HTTPS_URL_HTML_REGEX.findAll(htmlDocument)
                .map { it.value }
                .filter { isRemoteGlbUrl(it) }
                .distinct()
                .toList()
        }

        fun resolveAssetFile(assetsDir: File, filename: String): File? {
            if (!isValidAssetFilename(filename)) return null
            return runCatching {
                val canonicalDir = assetsDir.canonicalFile
                val candidate = File(canonicalDir, filename).canonicalFile
                if (candidate.parentFile != canonicalDir) return null
                candidate
            }.getOrNull()
        }

        fun sanitizeImportFilename(rawDisplayName: String?): String {
            val base = rawDisplayName.orEmpty()
                .substringAfterLast('/')
                .substringAfterLast('\\')
                .trim()
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .trim('.')
            val withExt = when {
                base.isEmpty() -> "model.glb"
                base.lowercase(Locale.US).endsWith(".glb") -> base
                else -> "$base.glb"
            }
            val clamped = if (withExt.length > MAX_FILENAME_LENGTH) {
                withExt.take(MAX_FILENAME_LENGTH - 4) + ".glb"
            } else {
                withExt
            }
            return if (isValidAssetFilename(clamped)) clamped else "model.glb"
        }

        fun createGlbOkResponse(file: File): WebResourceResponse =
            WebResourceResponse(
                GLB_MIME_TYPE,
                null,
                200,
                "OK",
                mapOf("Access-Control-Allow-Origin" to "*"),
                FileInputStream(file)
            )

        fun createNotFoundWebResourceResponse(): WebResourceResponse =
            WebResourceResponse(
                "text/plain",
                "UTF-8",
                404,
                "Not Found",
                mapOf("Access-Control-Allow-Origin" to "*"),
                ByteArrayInputStream(ByteArray(0))
            )

        internal fun resolveOrDownloadRemoteGlb(
            assetsDir: File,
            rawUrl: String,
            lastPathSegmentOverride: String? = null,
            downloader: (String, File) -> Unit = { url, tmpFile -> downloadRemoteGlbToTempFile(url, tmpFile) }
        ): RemoteGlbServeResult {
            if (!assetsDir.exists()) {
                assetsDir.mkdirs()
            }
            val cacheFilename = computeRemoteCacheFilename(rawUrl, lastPathSegmentOverride)
            val destFile = resolveAssetFile(assetsDir, cacheFilename)
                ?: return RemoteGlbServeResult(
                    cacheFilename = cacheFilename,
                    cacheFile = null,
                    fromCache = false,
                    errorMessage = "Invalid cache filename: $cacheFilename"
                )

            if (destFile.isFile && destFile.length() > 0L) {
                DiagnosticLogBuffer.record(
                    "TF_ASSET",
                    "Loaded cached remote GLB: $cacheFilename (${GlbBinaryParser.formatBytes(destFile.length())})"
                )
                return RemoteGlbServeResult(
                    cacheFilename = cacheFilename,
                    cacheFile = destFile,
                    fromCache = true
                )
            }

            val tempFile = File.createTempFile("remote_", ".tmp", assetsDir)
            return try {
                downloader(rawUrl, tempFile)
                val size = tempFile.length()
                if (size <= 0L) {
                    return RemoteGlbServeResult(
                        cacheFilename = cacheFilename,
                        cacheFile = null,
                        fromCache = false,
                        errorMessage = "Downloaded remote GLB is empty ($rawUrl)"
                    )
                }
                if (size > MAX_REMOTE_GLB_BYTES) {
                    return RemoteGlbServeResult(
                        cacheFilename = cacheFilename,
                        cacheFile = null,
                        fromCache = false,
                        errorMessage = "Remote GLB exceeds 25 MB limit (${GlbBinaryParser.formatBytes(size)})"
                    )
                }
                val parsed = GlbBinaryParser.parseFile(tempFile)
                if (!parsed.isValidGlb) {
                    return RemoteGlbServeResult(
                        cacheFilename = cacheFilename,
                        cacheFile = null,
                        fromCache = false,
                        errorMessage = "Remote file is not a valid glTF 2.0 binary: ${parsed.errorMessage ?: "Invalid header"}"
                    )
                }
                if (parsed.unsupportedExtensionsRequired.isNotEmpty()) {
                    return RemoteGlbServeResult(
                        cacheFilename = cacheFilename,
                        cacheFile = null,
                        fromCache = false,
                        errorMessage = "Remote GLB requires unsupported extension(s): ${parsed.unsupportedExtensionsRequired.joinToString(", ")}"
                    )
                }

                if (destFile.exists()) {
                    destFile.delete()
                }
                if (!tempFile.renameTo(destFile)) {
                    tempFile.copyTo(destFile, overwrite = true)
                    tempFile.delete()
                }
                DiagnosticLogBuffer.record(
                    "TF_ASSET",
                    "Auto-downloaded and cached $cacheFilename"
                )
                RemoteGlbServeResult(
                    cacheFilename = cacheFilename,
                    cacheFile = destFile,
                    fromCache = false
                )
            } catch (e: Exception) {
                val msg = "Failed remote GLB download '$rawUrl': ${e.message ?: e.javaClass.simpleName}"
                DiagnosticLogBuffer.record("TF_ASSET", msg, isError = true)
                RemoteGlbServeResult(
                    cacheFilename = cacheFilename,
                    cacheFile = null,
                    fromCache = false,
                    errorMessage = msg
                )
            } finally {
                if (tempFile.exists()) {
                    runCatching { tempFile.delete() }
                }
            }
        }

        private fun downloadRemoteGlbToTempFile(rawUrl: String, destTempFile: File) {
            var currentUrl = rawUrl
            var redirects = 0
            while (true) {
                val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = REMOTE_CONNECT_TIMEOUT_MS
                    readTimeout = REMOTE_READ_TIMEOUT_MS
                    requestMethod = "GET"
                    setRequestProperty("Accept", "$GLB_MIME_TYPE,application/octet-stream,*/*")
                }
                try {
                    val code = conn.responseCode
                    if (code in listOf(
                            HttpURLConnection.HTTP_MOVED_PERM,
                            HttpURLConnection.HTTP_MOVED_TEMP,
                            HttpURLConnection.HTTP_SEE_OTHER,
                            307,
                            308
                        )
                    ) {
                        val location = conn.getHeaderField("Location").orEmpty().trim()
                        if (location.isEmpty() || redirects >= MAX_REMOTE_REDIRECTS) {
                            error("Too many or empty redirects (HTTP $code)")
                        }
                        val nextUrl = URL(URL(currentUrl), location).toString()
                        if (!nextUrl.startsWith("https://", ignoreCase = true)) {
                            error("Blocked non-HTTPS redirect for GLB download")
                        }
                        currentUrl = nextUrl
                        redirects++
                        continue
                    }

                    if (code !in 200..299) {
                        error("HTTP $code")
                    }

                    val contentLen = conn.contentLengthLong
                    if (contentLen > MAX_REMOTE_GLB_BYTES) {
                        error("Content-Length (${GlbBinaryParser.formatBytes(contentLen)}) exceeds 25 MB limit")
                    }

                    conn.inputStream.use { input ->
                        copyBoundedStream(input, destTempFile, MAX_REMOTE_GLB_BYTES)
                    }
                    return
                } finally {
                    conn.disconnect()
                }
            }
        }

        private fun copyBoundedStream(input: InputStream, destFile: File, maxBytes: Long) {
            FileOutputStream(destFile).use { out ->
                val buffer = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) {
                        error("Remote GLB download exceeded 25 MB limit")
                    }
                    out.write(buffer, 0, read)
                }
            }
        }

        fun interceptWebViewRequest(
            context: Context,
            request: WebResourceRequest?
        ): WebResourceResponse? {
            val uri = request?.url
            val rawUrl = uri?.toString()
            return when (val match = parseTfAssetRequestUrl(rawUrl)) {
                is TfAssetUrlMatch.Invalid -> {
                    DiagnosticLogBuffer.record(
                        "TF_ASSET",
                        "Rejected invalid tf-asset request '${match.rawName}': ${match.reason}",
                        isError = true
                    )
                    createNotFoundWebResourceResponse()
                }
                is TfAssetUrlMatch.Valid -> {
                    val dir = getAssetsDir(context)
                    val file = resolveAssetFile(dir, match.filename)
                    if (file == null || !file.isFile) {
                        DiagnosticLogBuffer.record(
                            "TF_ASSET",
                            "Missing tf-asset model: ${match.filename}",
                            isError = true
                        )
                        createNotFoundWebResourceResponse()
                    } else {
                        val sizeBytes = file.length()
                        DiagnosticLogBuffer.record(
                            "TF_ASSET",
                            "Loaded tf-asset model: ${match.filename} (${GlbBinaryParser.formatBytes(sizeBytes)})"
                        )
                        runCatching {
                            createGlbOkResponse(file)
                        }.getOrElse { err ->
                            DiagnosticLogBuffer.record(
                                "TF_ASSET",
                                "Failed to open tf-asset model '${match.filename}': ${err.message}",
                                isError = true
                            )
                            createNotFoundWebResourceResponse()
                        }
                    }
                }
                TfAssetUrlMatch.NotTfAsset -> {
                    if (rawUrl != null && isRemoteGlbUrl(rawUrl, uri.lastPathSegment)) {
                        val dir = getAssetsDir(context)
                        val result = resolveOrDownloadRemoteGlb(
                            assetsDir = dir,
                            rawUrl = rawUrl,
                            lastPathSegmentOverride = uri.lastPathSegment
                        )
                        val file = result.cacheFile
                        if (file != null && file.isFile) {
                            runCatching {
                                createGlbOkResponse(file)
                            }.getOrElse {
                                createNotFoundWebResourceResponse()
                            }
                        } else {
                            if (!result.errorMessage.isNullOrBlank()) {
                                DiagnosticLogBuffer.record("TF_ASSET", result.errorMessage, isError = true)
                            }
                            createNotFoundWebResourceResponse()
                        }
                    } else {
                        null
                    }
                }
            }
        }
    }

    fun assetsDir(): File = getAssetsDir(context)

    fun listModels(): List<GlbModelAsset> {
        val dir = assetsDir()
        val files = dir.listFiles()?.filter { it.isFile && isValidAssetFilename(it.name) } ?: emptyList()
        return files
            .sortedBy { it.name.lowercase(Locale.US) }
            .map { file ->
                GlbModelAsset(
                    fileName = file.name,
                    filePath = file.absolutePath,
                    fileSizeBytes = file.length(),
                    modifiedAtMs = file.lastModified(),
                    metadata = GlbBinaryParser.parseFile(file)
                )
            }
    }

    fun importGlbFromUri(uri: Uri): Result<GlbModelAsset> {
        return runCatching {
            val displayName = resolveDisplayName(uri)
            val sanitizedName = sanitizeImportFilename(displayName)
            val dir = assetsDir()
            val tempFile = File.createTempFile("import_", ".glb.tmp", dir)
            try {
                val input = context.contentResolver.openInputStream(uri)
                    ?: error("Hindi mabuksan ang napiling .glb file.")
                input.use { src ->
                    FileOutputStream(tempFile).use { dst ->
                        src.copyTo(dst)
                    }
                }
                if (tempFile.length() <= 0L) {
                    error("Walang laman ang napiling file.")
                }
                val parsed = GlbBinaryParser.parseFile(tempFile)
                if (!parsed.isValidGlb) {
                    error("Hindi valid na .glb (glTF 2.0 binary) file: ${parsed.errorMessage ?: "Invalid header"}")
                }
                val destFile = resolveAssetFile(dir, sanitizedName)
                    ?: error("Invalid model filename: $sanitizedName")
                if (destFile.exists()) {
                    destFile.delete()
                }
                if (!tempFile.renameTo(destFile)) {
                    tempFile.copyTo(destFile, overwrite = true)
                    tempFile.delete()
                }
                val finalMeta = GlbBinaryParser.parseFile(destFile)
                DiagnosticLogBuffer.record(
                    "TF_ASSET",
                    "Imported GLB model '${destFile.name}' (${GlbBinaryParser.formatBytes(destFile.length())}, ${finalMeta.estimatedTriangles} tris)"
                )
                GlbModelAsset(
                    fileName = destFile.name,
                    filePath = destFile.absolutePath,
                    fileSizeBytes = destFile.length(),
                    modifiedAtMs = destFile.lastModified(),
                    metadata = finalMeta
                )
            } finally {
                if (tempFile.exists()) {
                    tempFile.delete()
                }
            }
        }
    }

    fun deleteModel(filename: String): Boolean {
        val file = resolveAssetFile(assetsDir(), filename) ?: return false
        val deleted = file.isFile && file.delete()
        if (deleted) {
            DiagnosticLogBuffer.record("TF_ASSET", "Deleted GLB model '$filename'")
        }
        return deleted
    }

    private fun resolveDisplayName(uri: Uri): String? {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) {
                    return c.getString(idx)
                }
            }
        }
        return uri.lastPathSegment
    }
}
