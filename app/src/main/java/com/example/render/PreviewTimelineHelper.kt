package com.example.render

import android.content.Context
import com.example.script.DirectStoryboardParser
import com.example.model.AnimationStyle
import com.example.model.SceneScript
import com.example.model.StoryNiche
import com.example.model.TimelineScene
import com.example.model.VideoAspectRatio
import com.example.model.WordTiming
import com.example.service.RenderCheckpoint
import com.example.service.VideoGenerationService
import kotlin.math.round

data class PreviewSceneSpan(
    val sceneNumber: Int,
    val speaker: String,
    val narration: String,
    val startSec: Double,
    val endSec: Double,
    val durationSec: Double,
    val wordTimings: List<WordTiming> = emptyList()
)

data class PreviewTimelinePlan(
    val scenes: List<PreviewSceneSpan>,
    val durationsSec: List<Double>,
    val totalDurationSec: Double,
    val usesRealAudioTimings: Boolean,
    val isCustomHtml: Boolean,
    val htmlDocument: String,
    val episodeJson: String,
    val aspectRatioKey: String,
    val parsedScenes: List<SceneScript> = emptyList()
) {
    fun findSceneAtTime(timeSec: Double): PreviewSceneSpan? {
        if (scenes.isEmpty()) return null
        val t = timeSec.coerceIn(0.0, totalDurationSec.coerceAtLeast(0.0))
        return scenes.firstOrNull { t >= it.startSec && t < it.endSec } ?: scenes.last()
    }
}

object PreviewTimelineHelper {

    fun estimateSceneDurationSec(
        scene: SceneScript,
        narrationSpeed: Float = 1.0f
    ): Double {
        if (scene.durationSec > 0.2) {
            return round(scene.durationSec * 100.0) / 100.0
        }
        val words = KaraokeCaptionRenderer.extractCleanCaptionTokens(scene.tagalogNarration).size
        val safeSpeed = narrationSpeed.coerceIn(0.85f, 1.15f).toDouble()
        val estSec = if (words == 0) {
            2.5
        } else {
            ((words.toDouble() / (2.6 * safeSpeed)) + 0.45).coerceIn(1.8, 15.0)
        }
        return round(estSec * 100.0) / 100.0
    }

    fun resolveRealSceneDurationsSec(
        rawInput: String,
        parsedScenes: List<SceneScript>,
        checkpoint: RenderCheckpoint? = null,
        renderedPreviewScenes: List<TimelineScene> = emptyList()
    ): List<Double>? {
        if (parsedScenes.isEmpty()) return null
        val normalizedRaw = rawInput.trim()

        // 1. Check durable audio checkpoint if it matches the pasted script
        if (checkpoint != null &&
            checkpoint.sceneStartMs.size == parsedScenes.size &&
            checkpoint.sceneEndMs.size == parsedScenes.size
        ) {
            val cpScript = VideoGenerationService.deserializeBatchItemsFromJson(checkpoint.batchItemJson)
                .firstOrNull()
                ?.directScriptOverride
                ?.trim()
            if (cpScript != null && cpScript == normalizedRaw) {
                return parsedScenes.indices.map { idx ->
                    ((checkpoint.sceneEndMs[idx] - checkpoint.sceneStartMs[idx]) / 1000.0)
                        .coerceAtLeast(0.25)
                }
            }
        }

        // 2. Check active/completed in-memory rendered TimelineScenes
        if (renderedPreviewScenes.size == parsedScenes.size &&
            renderedPreviewScenes.indices.all { i ->
                renderedPreviewScenes[i].scene.tagalogNarration.trim() == parsedScenes[i].tagalogNarration.trim()
            }
        ) {
            val durations = renderedPreviewScenes.map { ts ->
                ((ts.endMs - ts.startMs) / 1000.0)
            }
            if (durations.all { it > 0.2 }) {
                return durations
            }
        }

        return null
    }

    fun buildPreviewTimelinePlan(
        rawInput: String,
        style: AnimationStyle = AnimationStyle.ATMOSPHERIC_2D_STORY,
        aspectRatio: VideoAspectRatio = VideoAspectRatio.PORTRAIT_9_16,
        narrationSpeed: Float = 1.0f,
        checkpoint: RenderCheckpoint? = null,
        renderedPreviewScenes: List<TimelineScene> = emptyList(),
        niche: StoryNiche = StoryNiche.SA_BAYANG_ITO,
        context: Context? = null
    ): PreviewTimelinePlan? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null

        val parsed = DirectStoryboardParser.parse(rawInput = trimmed, style = style)
        if (parsed.scenes.isEmpty()) return null

        val realDurations = resolveRealSceneDurationsSec(
            rawInput = trimmed,
            parsedScenes = parsed.scenes,
            checkpoint = checkpoint,
            renderedPreviewScenes = renderedPreviewScenes
        )
        val usesReal = realDurations != null
        val durations = realDurations ?: parsed.scenes.map { sc ->
            estimateSceneDurationSec(sc, narrationSpeed = narrationSpeed)
        }

        var cursor = 0.0
        val spans = parsed.scenes.mapIndexed { idx, sc ->
            val dur = durations[idx].coerceAtLeast(0.25)
            val start = cursor
            val end = start + dur
            cursor = end
            val timings = renderedPreviewScenes.getOrNull(idx)?.wordTimings
                ?.takeIf { it.isNotEmpty() }
                ?: checkpoint?.sceneWordTimings?.getOrNull(idx).orEmpty()
            PreviewSceneSpan(
                sceneNumber = idx + 1,
                speaker = sc.speaker.ifBlank { "narrator" },
                narration = sc.tagalogNarration,
                startSec = start,
                endSec = end,
                durationSec = dur,
                wordTimings = timings
            )
        }
        val totalDurationSec = cursor.coerceAtLeast(0.5)

        val timelineScenes = parsed.scenes.mapIndexed { idx, sc ->
            val span = spans[idx]
            TimelineScene(
                scene = sc,
                startMs = span.startSec * 1000.0,
                endMs = span.endSec * 1000.0,
                wordTimings = renderedPreviewScenes.getOrNull(idx)?.wordTimings.orEmpty()
            )
        }

        val topicTitle = DirectStoryboardParser.deriveTopicTitle(trimmed)
        val htmlDoc = parsed.customHtmlDocument ?: StudioRendererBridge.buildStudioHtmlDocument(
            scenes = timelineScenes,
            title = topicTitle,
            niche = niche,
            aspectRatio = aspectRatio,
            context = context
        )
        val episodeJson = if (parsed.customHtmlDocument == null) {
            StudioRendererBridge.buildEpisodeJson(
                scenes = timelineScenes,
                title = topicTitle,
                niche = niche,
                aspectRatio = aspectRatio
            )
        } else {
            ""
        }

        return PreviewTimelinePlan(
            scenes = spans,
            durationsSec = durations,
            totalDurationSec = totalDurationSec,
            usesRealAudioTimings = usesReal,
            isCustomHtml = parsed.customHtmlDocument != null,
            htmlDocument = htmlDoc,
            episodeJson = episodeJson,
            aspectRatioKey = aspectRatio.ratioKey,
            parsedScenes = parsed.scenes
        )
    }
}
