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

class GlbAssetRepository(private val context: Context) {

    companion object {
        const val TF_ASSET_DIR_NAME = "tf_assets"
        const val TF_ASSET_HOST = "appassets.androidplatform.net"
        const val TF_ASSET_PATH_PREFIX = "/tf-asset/"
        const val TF_ASSET_URL_PREFIX = "https://$TF_ASSET_HOST$TF_ASSET_PATH_PREFIX"
        const val GLB_MIME_TYPE = "model/gltf-binary"
        private const val MAX_FILENAME_LENGTH = 180

        private val SAFE_FILENAME_REGEX = Regex("^[A-Za-z0-9._-]+$")
        private val TF_ASSET_HTML_REGEX = Regex(
            """https://appassets\.androidplatform\.net/tf-asset/([^\s"'<>)]*)""",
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

        fun extractTfAssetUrlsFromHtml(htmlDocument: String): List<String> {
            if (!htmlDocument.contains(TF_ASSET_HOST, ignoreCase = true)) return emptyList()
            return TF_ASSET_HTML_REGEX.findAll(htmlDocument)
                .map { it.value }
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

        fun createNotFoundWebResourceResponse(): WebResourceResponse =
            WebResourceResponse(
                "text/plain",
                "UTF-8",
                404,
                "Not Found",
                mapOf("Access-Control-Allow-Origin" to "*"),
                ByteArrayInputStream(ByteArray(0))
            )

        fun interceptWebViewRequest(
            context: Context,
            request: WebResourceRequest?
        ): WebResourceResponse? {
            val rawUrl = request?.url?.toString()
            return when (val match = parseTfAssetRequestUrl(rawUrl)) {
                TfAssetUrlMatch.NotTfAsset -> null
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
                            WebResourceResponse(
                                GLB_MIME_TYPE,
                                null,
                                200,
                                "OK",
                                mapOf("Access-Control-Allow-Origin" to "*"),
                                FileInputStream(file)
                            )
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
