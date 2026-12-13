package com.example.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import com.example.model.SceneMediaType
import com.example.model.SceneScript
import com.example.model.SceneVideoAttachment
import com.example.service.DiagnosticLogBuffer
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.URLDecoder
import java.util.Locale

data class MediaVaultEntry(
    val fileName: String,
    val filePath: String,
    val fileSizeBytes: Long,
    val modifiedAtMs: Long,
    val mediaType: SceneMediaType
) {
    val localUriString: String
        get() = runCatching { Uri.fromFile(File(filePath))?.toString() }.getOrNull()
            ?: "file://${File(filePath).absolutePath}"

    val webAssetUrl: String
        get() = MediaVaultRepository.buildWebAssetUrl(fileName)
}

data class MediaVaultImportItemResult(
    val fileName: String,
    val mediaType: SceneMediaType,
    val replacedExisting: Boolean,
    val entry: MediaVaultEntry
)

data class MediaVaultBatchImportResult(
    val imported: List<MediaVaultImportItemResult>,
    val addedCount: Int,
    val replacedCount: Int,
    val failedNames: List<String>
)

data class ResolvedSceneMediaBindings(
    val sceneVideoUris: Map<Int, String>,
    val sceneImageUris: Map<Int, String>,
    val matchedVaultFiles: Map<Int, MediaVaultEntry>,
    val unresolvedScriptFiles: List<Pair<Int, String>>
)

class MediaVaultRepository(private val context: Context) {

    companion object {
        const val TF_MEDIA_DIR_NAME = "tf_media"
        const val TF_MEDIA_HOST = "tf-assets.local"
        const val TF_MEDIA_PATH_PREFIX = "/tf_media/"
        const val TF_MEDIA_URL_PREFIX = "https://$TF_MEDIA_HOST$TF_MEDIA_PATH_PREFIX"
        const val MAX_MEDIA_FILE_BYTES = 512L * 1024L * 1024L

        val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "bmp", "heic", "heif", "gif")
        val VIDEO_EXTENSIONS = setOf("mp4", "mov", "mkv", "webm", "m4v", "3gp")

        fun getVaultDir(context: Context): File {
            val dir = File(context.filesDir, TF_MEDIA_DIR_NAME)
            if (!dir.exists()) {
                dir.mkdirs()
            }
            return dir
        }

        fun detectMediaType(mimeType: String?, fileName: String): SceneMediaType {
            val mime = mimeType.orEmpty().trim().lowercase(Locale.US)
            if (mime.startsWith("image/")) return SceneMediaType.IMAGE
            if (mime.startsWith("video/")) return SceneMediaType.VIDEO
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
            return if (ext in IMAGE_EXTENSIONS) {
                SceneMediaType.IMAGE
            } else {
                SceneMediaType.VIDEO
            }
        }

        /**
         * Preserves the exact user filename (including spaces, casing, underscores, dashes, dots)
         * while stripping unsafe path traversal / OS-illegal characters.
         */
        fun sanitizePreservingExactFilename(
            rawDisplayName: String?,
            mediaType: SceneMediaType
        ): String {
            val defaultExt = if (mediaType == SceneMediaType.IMAGE) "jpg" else "mp4"
            val tail = rawDisplayName.orEmpty()
                .substringAfterLast('/')
                .substringAfterLast('\\')
                .replace(Regex("[\\u0000-\\u001F?#*:\"<>|%]"), "")
                .replace("..", "")
                .trim()
                .trimStart('.')
                .trim()

            if (tail.isBlank() || tail == "." || tail == "..") {
                return "media_${System.nanoTime()}.$defaultExt"
            }
            val dotIdx = tail.lastIndexOf('.')
            return if (dotIdx <= 0 || dotIdx == tail.length - 1) {
                val base = tail.trimEnd('.')
                if (base.isBlank()) "media_${System.nanoTime()}.$defaultExt" else "$base.$defaultExt"
            } else {
                tail
            }
        }

        fun normalizeRequestedFileName(rawReference: String?): String {
            var s = rawReference.orEmpty().trim().trim('"', '\'')
            if (s.isEmpty()) return ""

            if (s.startsWith(TF_MEDIA_URL_PREFIX, ignoreCase = true)) {
                s = s.substring(TF_MEDIA_URL_PREFIX.length)
            } else if (s.startsWith("https://$TF_MEDIA_HOST/tf-media/", ignoreCase = true)) {
                s = s.substring("https://$TF_MEDIA_HOST/tf-media/".length)
            } else if (s.startsWith("/tf_media/", ignoreCase = true)) {
                s = s.substring("/tf_media/".length)
            } else if (s.startsWith("tf_media/", ignoreCase = true)) {
                s = s.substring("tf_media/".length)
            }

            s = s.substringBefore('?').substringBefore('#').trim()
            if (s.contains('%')) {
                s = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)
            }
            if (s.isEmpty() || s == "." || s == ".." || s.contains('/') || s.contains('\\') || s.contains("..")) {
                return ""
            }
            return s
        }

        fun buildWebAssetUrl(fileName: String): String {
            val clean = sanitizePreservingExactFilename(
                fileName,
                detectMediaType(null, fileName)
            )
            val encoded = runCatching { Uri.encode(clean) }.getOrNull()
                ?: java.net.URLEncoder.encode(clean, "UTF-8").replace("+", "%20")
            return "$TF_MEDIA_URL_PREFIX$encoded"
        }

        fun resolveVaultEntryByName(
            requestedName: String?,
            entries: Collection<MediaVaultEntry>
        ): MediaVaultEntry? {
            val target = normalizeRequestedFileName(requestedName)
            if (target.isEmpty() || entries.isEmpty()) return null

            entries.firstOrNull { it.fileName == target }?.let { return it }
            entries.firstOrNull { it.fileName.equals(target, ignoreCase = true) }?.let { return it }

            if (!target.contains('.')) {
                val stemMatches = entries.filter { entry ->
                    entry.fileName.substringBeforeLast('.', entry.fileName)
                        .equals(target, ignoreCase = true)
                }
                if (stemMatches.size == 1) {
                    return stemMatches.first()
                }
            }
            return null
        }

        /**
         * Resolves final visual attachments per scene using strict priority:
         * 1. Explicit per-scene manual override (from Settings or staged batch item)
         * 2. Script `mediaFile` filename looked up in [vaultEntries]
         */
        fun resolveSceneMediaBindings(
            scenes: List<SceneScript>,
            perSceneOverrides: List<SceneVideoAttachment> = emptyList(),
            vaultEntries: Collection<MediaVaultEntry> = emptyList(),
            explicitOverrideVideos: Map<Int, String> = emptyMap(),
            explicitOverrideImages: Map<Int, String> = emptyMap()
        ): ResolvedSceneMediaBindings {
            val videoOut = LinkedHashMap<Int, String>()
            val imageOut = LinkedHashMap<Int, String>()
            val matchedVault = LinkedHashMap<Int, MediaVaultEntry>()
            val unresolved = mutableListOf<Pair<Int, String>>()

            val overrideByScene = LinkedHashMap<Int, Pair<SceneMediaType, String>>()
            perSceneOverrides.forEach { att ->
                val clean = att.uriString.trim()
                if (att.sceneId > 0 && clean.isNotEmpty()) {
                    overrideByScene[att.sceneId] = att.mediaType to clean
                }
            }
            explicitOverrideImages.forEach { (sid, uri) ->
                val clean = uri.trim()
                if (sid > 0 && clean.isNotEmpty()) {
                    overrideByScene[sid] = SceneMediaType.IMAGE to clean
                }
            }
            explicitOverrideVideos.forEach { (sid, uri) ->
                val clean = uri.trim()
                if (sid > 0 && clean.isNotEmpty()) {
                    overrideByScene[sid] = SceneMediaType.VIDEO to clean
                }
            }

            scenes.forEachIndexed { idx, scene ->
                val sid = scene.sceneId.takeIf { it > 0 } ?: (idx + 1)
                val override = overrideByScene[sid]
                if (override != null) {
                    if (override.first == SceneMediaType.IMAGE) {
                        imageOut[sid] = override.second
                    } else {
                        videoOut[sid] = override.second
                    }
                    return@forEachIndexed
                }

                val requestedFile = scene.mediaFile.trim()
                if (requestedFile.isNotEmpty()) {
                    val found = resolveVaultEntryByName(requestedFile, vaultEntries)
                    if (found != null) {
                        matchedVault[sid] = found
                        if (found.mediaType == SceneMediaType.IMAGE) {
                            imageOut[sid] = found.localUriString
                        } else {
                            videoOut[sid] = found.localUriString
                        }
                    } else {
                        unresolved.add(sid to requestedFile)
                    }
                }
            }

            // Preserve overrides on higher scene IDs beyond parsed script length if present
            overrideByScene.forEach { (sid, pair) ->
                if (!imageOut.containsKey(sid) && !videoOut.containsKey(sid)) {
                    if (pair.first == SceneMediaType.IMAGE) {
                        imageOut[sid] = pair.second
                    } else {
                        videoOut[sid] = pair.second
                    }
                }
            }

            return ResolvedSceneMediaBindings(
                sceneVideoUris = videoOut,
                sceneImageUris = imageOut,
                matchedVaultFiles = matchedVault,
                unresolvedScriptFiles = unresolved
            )
        }

        fun mimeTypeForFilename(fileName: String): String {
            return when (fileName.substringAfterLast('.', "").lowercase(Locale.US)) {
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "webp" -> "image/webp"
                "bmp" -> "image/bmp"
                "gif" -> "image/gif"
                "heic", "heif" -> "image/heif"
                "mp4", "m4v" -> "video/mp4"
                "mov" -> "video/quicktime"
                "webm" -> "video/webm"
                "mkv" -> "video/x-matroska"
                "3gp" -> "video/3gpp"
                else -> "application/octet-stream"
            }
        }

        fun interceptWebViewRequest(
            context: Context,
            request: WebResourceRequest?
        ): WebResourceResponse? {
            val rawUrl = request?.url?.toString()?.trim().orEmpty()
            if (!rawUrl.startsWith("https://$TF_MEDIA_HOST", ignoreCase = true)) return null
            if (!rawUrl.contains(TF_MEDIA_PATH_PREFIX, ignoreCase = true) &&
                !rawUrl.contains("/tf-media/", ignoreCase = true)
            ) {
                return null
            }
            val cleanName = normalizeRequestedFileName(rawUrl)
            if (cleanName.isEmpty()) {
                return createNotFoundResponse()
            }
            val repo = MediaVaultRepository(context.applicationContext)
            val entry = repo.findEntryByName(cleanName) ?: return createNotFoundResponse()
            val target = File(entry.filePath)
            val canonicalRoot = runCatching { getVaultDir(context).canonicalFile }.getOrNull() ?: return createNotFoundResponse()
            val canonicalFile = runCatching { target.canonicalFile }.getOrNull() ?: return createNotFoundResponse()
            if (canonicalFile.parentFile != canonicalRoot || !canonicalFile.isFile) {
                return createNotFoundResponse()
            }
            return runCatching {
                WebResourceResponse(
                    mimeTypeForFilename(entry.fileName),
                    null,
                    200,
                    "OK",
                    mapOf("Access-Control-Allow-Origin" to "*"),
                    FileInputStream(canonicalFile)
                )
            }.getOrElse { createNotFoundResponse() }
        }

        private fun createNotFoundResponse(): WebResourceResponse =
            WebResourceResponse(
                "text/plain",
                "UTF-8",
                404,
                "Not Found",
                mapOf("Access-Control-Allow-Origin" to "*"),
                ByteArrayInputStream(ByteArray(0))
            )
    }

    fun listEntries(): List<MediaVaultEntry> {
        val dir = getVaultDir(context)
        val files = dir.listFiles() ?: return emptyList()
        return files
            .filter { it.isFile && !it.name.endsWith(".tmp") && !it.name.startsWith(".") }
            .map { f ->
                MediaVaultEntry(
                    fileName = f.name,
                    filePath = f.absolutePath,
                    fileSizeBytes = f.length(),
                    modifiedAtMs = f.lastModified(),
                    mediaType = detectMediaType(null, f.name)
                )
            }
            .sortedBy { it.fileName.lowercase(Locale.US) }
    }

    fun findEntryByName(requestedName: String?): MediaVaultEntry? =
        resolveVaultEntryByName(requestedName, listEntries())

    fun importStreamReplacingExactName(
        rawFileName: String?,
        mediaType: SceneMediaType,
        inputStream: InputStream
    ): MediaVaultImportItemResult {
        val dir = getVaultDir(context)
        val exactName = sanitizePreservingExactFilename(rawFileName, mediaType)
        val targetFile = resolveSafeChildFile(dir, exactName)
            ?: error("Invalid vault filename: $rawFileName")
        val existingExact = findEntryByName(exactName)?.takeIf {
            it.fileName != exactName && it.fileName.equals(exactName, ignoreCase = true)
        }
        val replaced = targetFile.exists() || existingExact != null

        val tempFile = File(dir, ".import_${System.nanoTime()}.tmp")
        var copiedBytes = 0L
        try {
            FileOutputStream(tempFile).use { out ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val read = inputStream.read(buf)
                    if (read <= 0) break
                    copiedBytes += read
                    if (copiedBytes > MAX_MEDIA_FILE_BYTES) {
                        error("Media file '$exactName' exceeds 512 MB limit")
                    }
                    out.write(buf, 0, read)
                }
            }
            if (copiedBytes <= 0L) {
                error("Media file '$exactName' is empty")
            }
            if (existingExact != null) {
                runCatching { File(existingExact.filePath).delete() }
            }
            if (targetFile.exists()) {
                targetFile.delete()
            }
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
        } catch (t: Throwable) {
            runCatching { tempFile.delete() }
            throw t
        }

        val entry = MediaVaultEntry(
            fileName = targetFile.name,
            filePath = targetFile.absolutePath,
            fileSizeBytes = targetFile.length(),
            modifiedAtMs = targetFile.lastModified(),
            mediaType = mediaType
        )
        DiagnosticLogBuffer.record(
            step = "VAULT",
            message = "${if (replaced) "Replaced" else "Stored"} '${entry.fileName}' (${entry.mediaType.name}, ${entry.fileSizeBytes} bytes)"
        )
        return MediaVaultImportItemResult(
            fileName = entry.fileName,
            mediaType = mediaType,
            replacedExisting = replaced,
            entry = entry
        )
    }

    fun importFromUri(uri: Uri): MediaVaultImportItemResult {
        val rawName = queryDisplayName(uri)
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        val mediaType = detectMediaType(mime, rawName)
        val exactName = sanitizePreservingExactFilename(rawName, mediaType)
        val stream = context.contentResolver.openInputStream(uri)
            ?: error("Unable to open selected media stream for '$exactName'")
        return stream.use { input ->
            importStreamReplacingExactName(
                rawFileName = exactName,
                mediaType = mediaType,
                inputStream = input
            )
        }
    }

    fun deleteEntry(fileName: String): Boolean {
        val entry = findEntryByName(fileName) ?: return false
        val target = File(entry.filePath)
        val root = runCatching { getVaultDir(context).canonicalFile }.getOrNull() ?: return false
        val canonicalTarget = runCatching { target.canonicalFile }.getOrNull() ?: return false
        if (canonicalTarget.parentFile != root) return false
        return runCatching { canonicalTarget.delete() }.getOrDefault(false)
    }

    fun clearAll(): Int {
        val dir = getVaultDir(context)
        val files = dir.listFiles() ?: return 0
        var removed = 0
        files.forEach { f ->
            if (f.isFile && runCatching { f.delete() }.getOrDefault(false)) {
                removed++
            }
        }
        return removed
    }

    private fun queryDisplayName(uri: Uri): String {
        val resolverName = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
            }
        }.getOrNull()
        if (!resolverName.isNullOrBlank()) return resolverName.trim()
        val lastSeg = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')?.trim()
        return lastSeg?.takeIf { it.isNotBlank() } ?: "media_${System.nanoTime()}"
    }

    private fun resolveSafeChildFile(dir: File, exactName: String): File? {
        return runCatching {
            val canonicalDir = dir.canonicalFile
            val candidate = File(canonicalDir, exactName).canonicalFile
            if (candidate.parentFile != canonicalDir) return null
            candidate
        }.getOrNull()
    }
}
