package com.example

import com.example.model.ActorAction
import com.example.model.ActorRole
import com.example.model.AnimationStyle
import com.example.model.CameraMotion
import com.example.model.CaptionPillStyle
import com.example.model.CaptionStylePreset
import com.example.model.ProductionMode
import com.example.model.SceneScript
import com.example.model.StatusPill
import com.example.model.TimelineScene
import com.example.model.VideoAspectRatio
import com.example.model.VideoQualityPreset
import com.example.model.WordTiming
import com.example.model.WorldFx
import com.example.render.KaraokeCaptionRenderer
import com.example.render.PreviewTimelineHelper
import com.example.render.WebViewFrameRenderer
import com.example.service.RenderBatchItem
import com.example.service.RenderCheckpoint
import com.example.service.VideoGenerationService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewQualityCaptionTest {

    private val sampleHtmlStoryboard = """
        <!DOCTYPE html>
        <html>
        <head><meta charset="utf-8"><title>Test Storyboard</title></head>
        <body>
        <div id="stage"></div>
        <script>
        window.STORYBOARD_SCENES = [
          {"id": 1, "speaker": "narrator", "emotion": "calm", "narration": "Una sa lahat pakinggan ang kwento ng pusa at daga.", "duration": 3.0, "sfx": ""},
          {"id": 2, "speaker": "cat", "emotion": "curious", "narration": "Bakit laging gising ang maliit na daga sa gabi?", "duration": 2.5, "sfx": ""},
          {"id": 3, "speaker": "rat", "emotion": "confident", "narration": "Dahil maaga akong naghahanda ng pagkain para bukas.", "duration": 0, "sfx": ""}
        ];
        window.setAspectRatio = function(r) {};
        window.setSceneTimings = function(d) {};
        window.seekToTime = function(t) {};
        window.setSceneTime = function(i, l, g) {};
        window.__toonforgeReady = true;
        </script>
        </body>
        </html>
    """.trimIndent()

    @Test
    fun videoQualityPreset_bitratesAndParsingMatchSpec() {
        assertEquals(6_000_000, VideoQualityPreset.LOW.bitrateBps)
        assertEquals(9_000_000, VideoQualityPreset.STANDARD.bitrateBps)
        assertEquals(12_000_000, VideoQualityPreset.HIGH.bitrateBps)

        assertEquals(VideoQualityPreset.LOW, VideoQualityPreset.fromRaw("low"))
        assertEquals(VideoQualityPreset.STANDARD, VideoQualityPreset.fromRaw("STANDARD"))
        assertEquals(VideoQualityPreset.HIGH, VideoQualityPreset.fromRaw("high"))
        assertEquals(VideoQualityPreset.HIGH, VideoQualityPreset.fromRaw("unknown_or_null"))
        assertEquals(VideoQualityPreset.HIGH, VideoQualityPreset.fromRaw(null))
    }

    @Test
    fun captionStylePreset_customizesFontColorHighlightAndPillWhileFittingLayout() {
        assertEquals(CaptionStylePreset.CLASSIC_DARK, CaptionStylePreset.fromRaw(null))
        assertEquals(CaptionStylePreset.BOLD_CYAN, CaptionStylePreset.fromRaw("bold_cyan"))
        assertEquals(CaptionStylePreset.CLEAN_CORAL, CaptionStylePreset.fromRaw("CLEAN_CORAL"))
        assertEquals(CaptionStylePreset.PAPER_AMBER, CaptionStylePreset.fromRaw("paper_amber"))
        assertEquals(CaptionStylePreset.NEON_MINT, CaptionStylePreset.fromRaw("neon_mint"))

        assertEquals(CaptionPillStyle.DARK_GLASS, CaptionStylePreset.CLASSIC_DARK.pillStyle)
        assertEquals(CaptionPillStyle.SOLID_DARK, CaptionStylePreset.BOLD_CYAN.pillStyle)
        assertEquals(CaptionPillStyle.NONE, CaptionStylePreset.CLEAN_CORAL.pillStyle)
        assertEquals(CaptionPillStyle.LIGHT_CREAM, CaptionStylePreset.PAPER_AMBER.pillStyle)
        assertEquals(CaptionPillStyle.ACCENT_BORDER, CaptionStylePreset.NEON_MINT.pillStyle)

        val words = listOf(
            WordTiming("BAKIT", 0.0, 400.0),
            WordTiming("SIKRETO", 400.0, 800.0)
        )
        val classicLayout = KaraokeCaptionRenderer.fitCaptionLayout(
            words = words,
            canvasWidthPx = 1080f,
            canvasHeightPx = 1920f,
            fontSizeScale = CaptionStylePreset.CLASSIC_DARK.fontSizeScale
        )
        val boldCyanLayout = KaraokeCaptionRenderer.fitCaptionLayout(
            words = words,
            canvasWidthPx = 1080f,
            canvasHeightPx = 1920f,
            fontSizeScale = CaptionStylePreset.BOLD_CYAN.fontSizeScale
        )
        val paperLayout = KaraokeCaptionRenderer.fitCaptionLayout(
            words = words,
            canvasWidthPx = 1080f,
            canvasHeightPx = 1920f,
            fontSizeScale = CaptionStylePreset.PAPER_AMBER.fontSizeScale
        )

        assertTrue(boldCyanLayout.fontSizePx > classicLayout.fontSizePx)
        assertTrue(paperLayout.fontSizePx < classicLayout.fontSizePx)
        assertTrue(boldCyanLayout.maxLineWidthPx <= boldCyanLayout.safeMaxWidthPx)
    }

    @Test
    fun previewTimelineHelper_usesEstimatedDurationsWhenNoAudioExists() {
        val plan = PreviewTimelineHelper.buildPreviewTimelinePlan(
            rawInput = sampleHtmlStoryboard,
            aspectRatio = VideoAspectRatio.PORTRAIT_9_16,
            narrationSpeed = 1.0f
        )

        assertNotNull(plan)
        val nonNull = plan!!
        assertFalse(nonNull.usesRealAudioTimings)
        assertTrue(nonNull.isCustomHtml)
        assertEquals(3, nonNull.scenes.size)
        // Scene 1 and 2 have explicit durations (3.0, 2.5), scene 3 falls back to word-count estimate
        assertEquals(3.0, nonNull.durationsSec[0], 0.01)
        assertEquals(2.5, nonNull.durationsSec[1], 0.01)
        assertTrue(nonNull.durationsSec[2] >= 1.8)
        assertEquals(nonNull.durationsSec.sum(), nonNull.totalDurationSec, 0.001)

        val at0 = nonNull.findSceneAtTime(0.0)
        assertEquals(1, at0?.sceneNumber)
        assertEquals("narrator", at0?.speaker)

        val at4 = nonNull.findSceneAtTime(4.0)
        assertEquals(2, at4?.sceneNumber)
        assertEquals("cat", at4?.speaker)
        assertTrue(at4?.narration?.contains("daga") == true)

        val atEnd = nonNull.findSceneAtTime(nonNull.totalDurationSec)
        assertEquals(3, atEnd?.sceneNumber)
        assertEquals("rat", atEnd?.speaker)
    }

    @Test
    fun previewTimelineHelper_prefersRealAudioDurationsFromCheckpointOrPreviewScenes() {
        val batchItem = RenderBatchItem(
            topic = "Test",
            style = AnimationStyle.ATMOSPHERIC_2D_STORY,
            durationSec = 15,
            voiceIdOverride = "v1",
            productionMode = ProductionMode.FULL_AI_STORY,
            importedClipUris = emptyList(),
            scriptSourceModeOverride = null,
            directScriptOverride = sampleHtmlStoryboard,
            aspectRatio = VideoAspectRatio.PORTRAIT_9_16,
            videoBitrateOverride = VideoQualityPreset.LOW.bitrateBps,
            captionStyleOverride = CaptionStylePreset.NEON_MINT
        )
        val checkpoint = RenderCheckpoint(
            title = "Test",
            batchItemJson = VideoGenerationService.serializeBatchItemsToJson(listOf(batchItem)),
            displayName = "TWIS_test.mp4",
            providerName = "Edge Voice",
            totalDurationMs = 11_200.0,
            totalFrames = 336,
            lastRenderedFrameIndex = 120,
            videoWidth = 1080,
            videoHeight = 1920,
            videoBitrate = 6_000_000,
            audioPcmFileName = "audio.pcm",
            sceneStartMs = listOf(0.0, 4_100.0, 7_600.0),
            sceneEndMs = listOf(4_100.0, 7_600.0, 11_200.0),
            sceneWordTimings = listOf(emptyList(), emptyList(), emptyList()),
            completedSegments = emptyList()
        )

        val fromCheckpoint = PreviewTimelineHelper.buildPreviewTimelinePlan(
            rawInput = sampleHtmlStoryboard,
            checkpoint = checkpoint
        )!!
        assertTrue(fromCheckpoint.usesRealAudioTimings)
        assertEquals(4.1, fromCheckpoint.durationsSec[0], 0.001)
        assertEquals(3.5, fromCheckpoint.durationsSec[1], 0.001)
        assertEquals(3.6, fromCheckpoint.durationsSec[2], 0.001)
        assertEquals(11.2, fromCheckpoint.totalDurationSec, 0.001)

        fun makeScene(id: Int, speaker: String, narration: String) = SceneScript(
            sceneId = id,
            tagalogNarration = narration,
            backgroundPrompt = "",
            cameraMotion = CameraMotion.STATIC,
            actorRole = ActorRole.NARRATOR,
            actorAction = ActorAction.TALK_BOUNCE,
            worldFx = WorldFx.NONE,
            statusPill = StatusPill.NONE,
            speaker = speaker
        )

        val liveScenes = listOf(
            TimelineScene(
                scene = makeScene(1, "narrator", "Una sa lahat pakinggan ang kwento ng pusa at daga."),
                startMs = 0.0,
                endMs = 3_800.0,
                wordTimings = emptyList()
            ),
            TimelineScene(
                scene = makeScene(2, "cat", "Bakit laging gising ang maliit na daga sa gabi?"),
                startMs = 3_800.0,
                endMs = 6_900.0,
                wordTimings = emptyList()
            ),
            TimelineScene(
                scene = makeScene(3, "rat", "Dahil maaga akong naghahanda ng pagkain para bukas."),
                startMs = 6_900.0,
                endMs = 10_400.0,
                wordTimings = emptyList()
            )
        )
        val fromLive = PreviewTimelineHelper.buildPreviewTimelinePlan(
            rawInput = sampleHtmlStoryboard,
            renderedPreviewScenes = liveScenes
        )!!
        assertTrue(fromLive.usesRealAudioTimings)
        assertEquals(3.8, fromLive.durationsSec[0], 0.001)
        assertEquals(3.1, fromLive.durationsSec[1], 0.001)
        assertEquals(3.5, fromLive.durationsSec[2], 0.001)
    }

    @Test
    fun webViewScripts_andRenderBatchItemRoundTrip_matchRendererContract() {
        assertEquals(
            "if(window.setSceneTimings){window.setSceneTimings([4.1000,3.5000,3.6000]);}",
            WebViewFrameRenderer.buildSetSceneTimingsScript(listOf(4.1, 3.5, 3.6))
        )
        assertEquals(
            "if(typeof window.setAspectRatio==='function'){window.setAspectRatio('9:16');}",
            WebViewFrameRenderer.buildSetAspectRatioScript("9:16")
        )
        assertEquals(
            "if(typeof window.seekToTime==='function'){window.seekToTime(2.75);}",
            WebViewFrameRenderer.buildSeekToTimeScript(2.75)
        )

        val original = RenderBatchItem(
            topic = "Preview Test",
            style = AnimationStyle.ATMOSPHERIC_2D_STORY,
            durationSec = 20,
            voiceIdOverride = "voiceA",
            productionMode = ProductionMode.FULL_AI_STORY,
            importedClipUris = emptyList(),
            scriptSourceModeOverride = null,
            directScriptOverride = "{\"scenes\":[]}",
            aspectRatio = VideoAspectRatio.LANDSCAPE_16_9,
            videoBitrateOverride = VideoQualityPreset.STANDARD.bitrateBps,
            captionStyleOverride = CaptionStylePreset.BOLD_CYAN
        )
        val json = VideoGenerationService.serializeBatchItemsToJson(listOf(original))
        val restored = VideoGenerationService.deserializeBatchItemsFromJson(json)
        assertEquals(1, restored.size)
        assertEquals(9_000_000, restored[0].videoBitrateOverride)
        assertEquals(CaptionStylePreset.BOLD_CYAN, restored[0].captionStyleOverride)
    }
}
