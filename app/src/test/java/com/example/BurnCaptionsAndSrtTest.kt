package com.example

import com.example.model.ActorAction
import com.example.model.ActorRole
import com.example.model.AnimationStyle
import com.example.model.CameraMotion
import com.example.model.CaptionStylePreset
import com.example.model.ProductionMode
import com.example.model.SceneScript
import com.example.model.StudioSettings
import com.example.model.TimelineScene
import com.example.model.VideoAspectRatio
import com.example.model.WordTiming
import com.example.model.WorldFx
import com.example.render.DeterministicVideoExporter
import com.example.render.SceneCompositor
import com.example.render.SrtSubtitleGenerator
import com.example.service.RenderBatchItem
import com.example.service.VideoGenerationService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BurnCaptionsAndSrtTest {

    private fun makeScene(id: Int, narration: String): SceneScript = SceneScript(
        sceneId = id,
        tagalogNarration = narration,
        backgroundPrompt = "Dark studio corridor",
        cameraMotion = CameraMotion.STATIC,
        actorRole = ActorRole.NARRATOR,
        actorAction = ActorAction.TALK_BOUNCE,
        worldFx = WorldFx.NONE
    )

    @Test
    fun studioSettings_defaultsToCleanDocumentaryNoBurnedCaptionsAndSrtSidecarEnabled() {
        val defaults = StudioSettings()
        assertFalse(defaults.burnCaptionsEnabled)
        assertTrue(defaults.exportSrtFileEnabled)
    }

    @Test
    fun captionGatingHelpers_respectBurnCaptionsEnabledFlag() {
        val scenes = listOf(
            TimelineScene(
                scene = makeScene(1, "Ang unang ebidensya ay natagpuan."),
                startMs = 0.0,
                endMs = 3000.0,
                wordTimings = emptyList()
            )
        )

        // When burnCaptionsEnabled is false, neither SceneCompositor nor custom-frame overlay draws captions
        assertFalse(SceneCompositor.shouldDrawBurnedInCaptions(burnCaptionsEnabled = false, scenes = scenes))
        assertFalse(
            DeterministicVideoExporter.shouldDrawCustomFrameCaptions(
                overlayCaptionsOnCustomFrames = true,
                burnCaptionsEnabled = false,
                hasScenes = true
            )
        )
        assertFalse(
            DeterministicVideoExporter.shouldDrawCustomFrameCaptions(
                overlayCaptionsOnCustomFrames = false,
                burnCaptionsEnabled = false,
                hasScenes = true
            )
        )

        // When burnCaptionsEnabled is true and scenes exist, caption compositing runs
        assertTrue(SceneCompositor.shouldDrawBurnedInCaptions(burnCaptionsEnabled = true, scenes = scenes))
        assertTrue(
            DeterministicVideoExporter.shouldDrawCustomFrameCaptions(
                overlayCaptionsOnCustomFrames = true,
                burnCaptionsEnabled = true,
                hasScenes = true
            )
        )
    }

    @Test
    fun renderBatchItem_roundTripsBurnCaptionsAndExportSrtOverrides() {
        val cleanDocItem = RenderBatchItem(
            topic = "LEMMiNO Style Mystery",
            style = AnimationStyle.ATMOSPHERIC_2D_STORY,
            durationSec = 60,
            voiceIdOverride = "v1",
            productionMode = ProductionMode.FULL_AI_STORY,
            importedClipUris = emptyList(),
            scriptSourceModeOverride = null,
            directScriptOverride = "{\"scenes\":[]}",
            aspectRatio = VideoAspectRatio.LANDSCAPE_16_9,
            captionStyleOverride = CaptionStylePreset.CLASSIC_DARK,
            burnCaptionsOverride = false,
            exportSrtOverride = true
        )
        val burnedItem = cleanDocItem.copy(
            burnCaptionsOverride = true,
            exportSrtOverride = false
        )

        val json = VideoGenerationService.serializeBatchItemsToJson(listOf(cleanDocItem, burnedItem))
        val restored = VideoGenerationService.deserializeBatchItemsFromJson(json)
        assertEquals(2, restored.size)
        assertEquals(false, restored[0].burnCaptionsOverride)
        assertEquals(true, restored[0].exportSrtOverride)
        assertEquals(true, restored[1].burnCaptionsOverride)
        assertEquals(false, restored[1].exportSrtOverride)
    }

    @Test
    fun srtGenerator_formatsStandardTimestampsAccurately() {
        assertEquals("00:00:00,000", SrtSubtitleGenerator.formatSrtTimestamp(0.0))
        assertEquals("00:00:00,000", SrtSubtitleGenerator.formatSrtTimestamp(-50.0))
        assertEquals("00:00:01,234", SrtSubtitleGenerator.formatSrtTimestamp(1234.0))
        assertEquals("00:01:01,500", SrtSubtitleGenerator.formatSrtTimestamp(61_500.0))
        assertEquals("01:01:01,999", SrtSubtitleGenerator.formatSrtTimestamp(3_661_999.0))
    }

    @Test
    fun srtGenerator_buildsCleanNonOverlappingCuesAndStripsElevenTags() {
        val timeline = listOf(
            TimelineScene(
                scene = makeScene(1, "[whispers] Walang nakakaalam sa loob ng bunker."),
                startMs = 0.0,
                endMs = 3200.0,
                wordTimings = listOf(
                    WordTiming("[whispers]", 0.0, 250.0),
                    WordTiming("Walang", 250.0, 700.0),
                    WordTiming("nakakaalam", 700.0, 1400.0),
                    WordTiming("sa", 1400.0, 1700.0),
                    WordTiming("loob", 1700.0, 2100.0),
                    WordTiming("ng", 2100.0, 2400.0),
                    WordTiming("bunker.", 2400.0, 3100.0)
                )
            ),
            TimelineScene(
                scene = makeScene(2, "[tense]Biglang tumunog ang radyo sa dilim."),
                startMs = 3200.0,
                endMs = 6400.0,
                wordTimings = emptyList()
            )
        )

        val cues = SrtSubtitleGenerator.buildCues(timeline)
        assertTrue(cues.size >= 2)
        for (i in cues.indices) {
            assertEquals(i + 1, cues[i].index)
            assertTrue(cues[i].endMs > cues[i].startMs)
            assertFalse(cues[i].text.contains("["))
            assertFalse(cues[i].text.contains("]"))
            if (i > 0) {
                assertTrue(cues[i].startMs >= cues[i - 1].endMs)
            }
        }

        val srt = SrtSubtitleGenerator.generateSrtContent(timeline)
        assertTrue(srt.contains("1\n00:00:00,250 --> 00:00:03,100\nWalang nakakaalam sa loob ng bunker."))
        assertTrue(srt.contains("2\n00:00:03,200 --> 00:00:06,400\nBiglang tumunog ang radyo sa dilim."))
    }
}
