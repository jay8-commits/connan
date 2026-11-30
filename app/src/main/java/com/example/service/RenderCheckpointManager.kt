package com.example.service

import android.content.Context
import com.example.model.RenderCheckpointSummary
import com.example.model.WordTiming
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class CheckpointSegment(
    val fileName: String,
    val startFrame: Int,
    val endFrame: Int
)

data class RenderCheckpoint(
    val version: Int = 1,
    val title: String,
    val batchItemJson: String,
    val displayName: String,
    val providerName: String,
    val totalDurationMs: Double,
    val totalFrames: Int,
    val lastRenderedFrameIndex: Int,
    val videoWidth: Int,
    val videoHeight: Int,
    val videoBitrate: Int,
    val audioPcmFileName: String,
    val sceneStartMs: List<Double>,
    val sceneEndMs: List<Double>,
    val sceneWordTimings: List<List<WordTiming>>,
    val completedSegments: List<CheckpointSegment>,
    val pauseReason: String = "",
    val savedAtMs: Long = System.currentTimeMillis(),
    val audioSampleRate: Int = 44100,
    val audioChannels: Int = 1
) {
    fun toSummary(): RenderCheckpointSummary = RenderCheckpointSummary(
        title = title,
        lastRenderedFrameIndex = lastRenderedFrameIndex,
        totalFrames = totalFrames,
        pauseReason = pauseReason,
        providerName = providerName,
        savedAtMs = savedAtMs
    )

    fun toJsonString(): String {
        val obj = JSONObject()
        obj.put("version", version)
        obj.put("title", title)
        obj.put("batch_item_json", batchItemJson)
        obj.put("display_name", displayName)
        obj.put("provider_name", providerName)
        obj.put("total_duration_ms", totalDurationMs)
        obj.put("total_frames", totalFrames)
        obj.put("last_rendered_frame", lastRenderedFrameIndex)
        obj.put("video_width", videoWidth)
        obj.put("video_height", videoHeight)
        obj.put("video_bitrate", videoBitrate)
        obj.put("audio_pcm_file", audioPcmFileName)
        obj.put("pause_reason", pauseReason)
        obj.put("saved_at_ms", savedAtMs)
        obj.put("audio_sample_rate", audioSampleRate)
        obj.put("audio_channels", audioChannels)

        obj.put("scene_start_ms", JSONArray().apply {
            sceneStartMs.forEach { put(it) }
        })
        obj.put("scene_end_ms", JSONArray().apply {
            sceneEndMs.forEach { put(it) }
        })
        obj.put("scene_word_timings", JSONArray().apply {
            sceneWordTimings.forEach { sceneList ->
                val arr = JSONArray()
                sceneList.forEach { wt ->
                    arr.put(
                        JSONObject().apply {
                            put("w", wt.word)
                            put("s", wt.startMs)
                            put("e", wt.endMs)
                        }
                    )
                }
                put(arr)
            }
        })
        obj.put("completed_segments", JSONArray().apply {
            completedSegments.forEach { seg ->
                put(
                    JSONObject().apply {
                        put("file", seg.fileName)
                        put("start", seg.startFrame)
                        put("end", seg.endFrame)
                    }
                )
            }
        })
        return obj.toString()
    }

    companion object {
        fun fromJsonString(raw: String): RenderCheckpoint? {
            return runCatching {
                val obj = JSONObject(raw)
                val startArr = obj.optJSONArray("scene_start_ms") ?: JSONArray()
                val endArr = obj.optJSONArray("scene_end_ms") ?: JSONArray()
                val starts = List(startArr.length()) { i -> startArr.optDouble(i, 0.0) }
                val ends = List(endArr.length()) { i -> endArr.optDouble(i, 0.0) }

                val timingsOuter = obj.optJSONArray("scene_word_timings") ?: JSONArray()
                val timings = List(timingsOuter.length()) { i ->
                    val inner = timingsOuter.optJSONArray(i) ?: JSONArray()
                    List(inner.length()) { j ->
                        val wObj = inner.optJSONObject(j) ?: JSONObject()
                        WordTiming(
                            word = wObj.optString("w", ""),
                            startMs = wObj.optDouble("s", 0.0),
                            endMs = wObj.optDouble("e", 0.0)
                        )
                    }
                }

                val segArr = obj.optJSONArray("completed_segments") ?: JSONArray()
                val segments = buildList {
                    for (i in 0 until segArr.length()) {
                        val sObj = segArr.optJSONObject(i) ?: continue
                        val fileName = sObj.optString("file", "").trim()
                        val start = sObj.optInt("start", -1)
                        val end = sObj.optInt("end", -1)
                        if (fileName.isNotEmpty() && start >= 0 && end >= start) {
                            add(CheckpointSegment(fileName = fileName, startFrame = start, endFrame = end))
                        }
                    }
                }

                val batchItemJson = obj.optString("batch_item_json", "")
                val audioPcmFile = obj.optString("audio_pcm_file", "")
                if (batchItemJson.isBlank() || audioPcmFile.isBlank()) return null

                RenderCheckpoint(
                    version = obj.optInt("version", 1),
                    title = obj.optString("title", "TWIS Story"),
                    batchItemJson = batchItemJson,
                    displayName = obj.optString("display_name", "ToonForge_story.mp4"),
                    providerName = obj.optString("provider_name", ""),
                    totalDurationMs = obj.optDouble("total_duration_ms", 0.0),
                    totalFrames = obj.optInt("total_frames", 0),
                    lastRenderedFrameIndex = obj.optInt("last_rendered_frame", -1),
                    videoWidth = obj.optInt("video_width", 1080),
                    videoHeight = obj.optInt("video_height", 1920),
                    videoBitrate = obj.optInt("video_bitrate", 12_000_000),
                    audioPcmFileName = audioPcmFile,
                    sceneStartMs = starts,
                    sceneEndMs = ends,
                    sceneWordTimings = timings,
                    completedSegments = segments,
                    pauseReason = obj.optString("pause_reason", ""),
                    savedAtMs = obj.optLong("saved_at_ms", 0L),
                    audioSampleRate = obj.optInt("audio_sample_rate", 44100).coerceAtLeast(8000),
                    audioChannels = obj.optInt("audio_channels", 1).coerceIn(1, 2)
                )
            }.getOrNull()
        }
    }
}

object RenderCheckpointManager {

    private const val CHECKPOINT_DIR_NAME = "render_checkpoint"
    private const val CHECKPOINT_FILE_NAME = "checkpoint.json"
    const val AUDIO_PCM_FILE_NAME = "stitched_audio.pcm"

    fun getCheckpointDir(context: Context): File =
        File(context.filesDir, CHECKPOINT_DIR_NAME).apply { mkdirs() }

    fun saveCheckpoint(checkpointDir: File, checkpoint: RenderCheckpoint) {
        if (!checkpointDir.exists()) checkpointDir.mkdirs()
        val tmpFile = File(checkpointDir, "$CHECKPOINT_FILE_NAME.tmp")
        val targetFile = File(checkpointDir, CHECKPOINT_FILE_NAME)
        tmpFile.writeText(checkpoint.toJsonString(), Charsets.UTF_8)
        if (!tmpFile.renameTo(targetFile)) {
            targetFile.writeText(checkpoint.toJsonString(), Charsets.UTF_8)
            runCatching { tmpFile.delete() }
        }
    }

    fun loadValidCheckpoint(checkpointDir: File): RenderCheckpoint? {
        val file = File(checkpointDir, CHECKPOINT_FILE_NAME)
        if (!file.exists() || !file.canRead()) return null
        val cp = RenderCheckpoint.fromJsonString(runCatching { file.readText(Charsets.UTF_8) }.getOrNull().orEmpty())
            ?: return null
        val audioFile = File(checkpointDir, cp.audioPcmFileName)
        if (!audioFile.exists() || audioFile.length() < 160L) return null
        val validSegments = cp.completedSegments.takeWhile { seg ->
            val f = File(checkpointDir, seg.fileName)
            f.exists() && f.length() > 100L
        }
        val effectiveLastFrame = validSegments.lastOrNull()?.endFrame ?: -1
        return cp.copy(
            completedSegments = validSegments,
            lastRenderedFrameIndex = effectiveLastFrame
        )
    }

    fun clearCheckpoint(checkpointDir: File) {
        runCatching {
            if (checkpointDir.exists()) {
                checkpointDir.deleteRecursively()
            }
        }
    }
}
