package com.example.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.model.SavedVideoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

class VideoGalleryRepository(private val context: Context) {

    companion object {
        const val ALBUM_SUBDIR = "ToonForgeTagalog"
        val RELATIVE_MOVIES_PATH = "${Environment.DIRECTORY_MOVIES}/$ALBUM_SUBDIR"
        val RELATIVE_PICTURES_PATH = "${Environment.DIRECTORY_PICTURES}/$ALBUM_SUBDIR"
        val RELATIVE_DOWNLOADS_PATH = "${Environment.DIRECTORY_DOWNLOADS}/$ALBUM_SUBDIR"

        fun coverFileNameForVideo(videoDisplayName: String): String {
            val base = videoDisplayName
                .removeSuffix(".mp4")
                .removeSuffix(".MP4")
                .ifBlank { "ToonForge_cover" }
            return "${base}_cover.jpg"
        }

        fun srtFileNameForVideo(videoDisplayName: String): String {
            val base = videoDisplayName
                .removeSuffix(".mp4")
                .removeSuffix(".MP4")
                .ifBlank { "ToonForge_subtitles" }
            return "$base.srt"
        }
    }

    fun getLocalCoverFile(videoDisplayName: String): File {
        val dir = File(context.filesDir, "video_covers")
        return File(dir, coverFileNameForVideo(videoDisplayName))
    }

    fun getLocalSrtFile(videoDisplayName: String): File {
        val dir = File(context.filesDir, "video_subtitles")
        return File(dir, srtFileNameForVideo(videoDisplayName))
    }

    suspend fun saveSrtSidecar(
        srtContent: String,
        videoDisplayName: String
    ): Pair<File?, Uri?> = withContext(Dispatchers.IO) {
        if (srtContent.isBlank()) return@withContext null to null
        val srtName = srtFileNameForVideo(videoDisplayName)
        val localFile = getLocalSrtFile(videoDisplayName)
        val savedLocal = runCatching {
            localFile.parentFile?.mkdirs()
            localFile.writeText(srtContent, Charsets.UTF_8)
            localFile
        }.getOrNull()

        val publicUri = runCatching {
            val resolver = context.contentResolver
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, srtName)
                    put(MediaStore.Downloads.MIME_TYPE, "application/x-subrip")
                    put(MediaStore.Downloads.RELATIVE_PATH, RELATIVE_DOWNLOADS_PATH)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { out ->
                        out.write(srtContent.toByteArray(Charsets.UTF_8))
                    }
                    resolver.update(
                        uri,
                        ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) },
                        null,
                        null
                    )
                }
                uri
            } else {
                @Suppress("DEPRECATION")
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val targetDir = File(downloadsDir, ALBUM_SUBDIR).apply { mkdirs() }
                val destFile = File(targetDir, srtName)
                destFile.writeText(srtContent, Charsets.UTF_8)
                Uri.fromFile(destFile)
            }
        }.getOrNull()

        savedLocal to publicUri
    }

    suspend fun querySavedVideos(): List<SavedVideoItem> = withContext(Dispatchers.IO) {
        val items = mutableListOf<SavedVideoItem>()
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }

        val projection = mutableListOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DATE_ADDED
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            projection.add(MediaStore.Video.Media.RELATIVE_PATH)
        } else {
            @Suppress("DEPRECATION")
            projection.add(MediaStore.Video.Media.DATA)
        }

        val selection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?"
        } else {
            @Suppress("DEPRECATION")
            "${MediaStore.Video.Media.DATA} LIKE ?"
        }
        val selectionArgs = arrayOf("%$ALBUM_SUBDIR%")
        val sortOrder = "${MediaStore.Video.Media.DATE_ADDED} DESC"

        runCatching {
            context.contentResolver.query(
                collection,
                projection.toTypedArray(),
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndex(MediaStore.Video.Media._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME)
                val durCol = cursor.getColumnIndex(MediaStore.Video.Media.DURATION)
                val sizeCol = cursor.getColumnIndex(MediaStore.Video.Media.SIZE)
                val dateCol = cursor.getColumnIndex(MediaStore.Video.Media.DATE_ADDED)
                if (idCol < 0) return@use

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                    val name = if (nameCol >= 0) cursor.getString(nameCol) ?: "toonforge_$id.mp4" else "toonforge_$id.mp4"
                    val durationMs = if (durCol >= 0) cursor.getLong(durCol) else 0L
                    val sizeBytes = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L
                    val dateAdded = if (dateCol >= 0) cursor.getLong(dateCol) else 0L
                    val localCover = getLocalCoverFile(name).takeIf { it.exists() && it.length() > 0L }
                    items.add(
                        SavedVideoItem(
                            uri = uri,
                            displayName = name,
                            durationMs = durationMs,
                            sizeBytes = sizeBytes,
                            dateAddedSec = dateAdded,
                            coverFilePath = localCover?.absolutePath
                        )
                    )
                }
            }
        }
        items
    }

    suspend fun saveCoverThumbnail(
        coverBitmap: Bitmap,
        videoDisplayName: String
    ): File? = withContext(Dispatchers.IO) {
        val coverName = coverFileNameForVideo(videoDisplayName)
        val localFile = getLocalCoverFile(videoDisplayName)
        runCatching {
            localFile.parentFile?.mkdirs()
            FileOutputStream(localFile).use { out ->
                coverBitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
            }
        }.onFailure { return@withContext null }

        // Also publish _cover.jpg to Pictures/ToonForgeTagalog alongside Movies/ToonForgeTagalog
        runCatching {
            val resolver = context.contentResolver
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, coverName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, RELATIVE_PICTURES_PATH)
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { out ->
                        coverBitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
                    }
                    resolver.update(
                        uri,
                        ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) },
                        null,
                        null
                    )
                }
            }
        }
        localFile
    }

    suspend fun saveMp4ToMediaStore(
        tempMp4File: File,
        displayName: String,
        durationMs: Long
    ): Uri = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val safeName = if (displayName.endsWith(".mp4", ignoreCase = true)) {
            displayName
        } else {
            "$displayName.mp4"
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, safeName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, RELATIVE_MOVIES_PATH)
                put(MediaStore.Video.Media.DURATION, durationMs)
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Failed to create MediaStore video entry")

            try {
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(tempMp4File).use { input ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                } ?: throw IllegalStateException("Unable to open MediaStore output stream")

                val doneValues = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)
                uri
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val moviesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
            val targetDir = File(moviesDir, ALBUM_SUBDIR).apply { mkdirs() }
            val destFile = File(targetDir, safeName)
            tempMp4File.copyTo(destFile, overwrite = true)

            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, safeName)
                put(MediaStore.Video.Media.TITLE, safeName.removeSuffix(".mp4"))
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.DURATION, durationMs)
                @Suppress("DEPRECATION")
                put(MediaStore.Video.Media.DATA, destFile.absolutePath)
            }
            resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: Uri.fromFile(destFile)
        }
    }

    suspend fun deleteVideo(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.delete(uri, null, null) > 0
        }.getOrDefault(false)
    }
}
