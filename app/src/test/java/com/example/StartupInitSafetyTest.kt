package com.example

import android.app.Application
import com.example.data.BuiltInPrompts
import com.example.script.DirectStoryboardParser
import com.example.model.GenerationProgress
import com.example.model.PipelineStep
import com.example.model.StudioSettings
import com.example.net.PublicDohFallbackDns
import com.example.net.SharedHttpClients
import com.example.render.Safe3dSupport
import com.example.service.DiagnosticLogBuffer
import com.example.service.PipelineProgressBus
import com.example.service.RenderCheckpoint
import com.example.tts.AudioPcmStitcher
import com.example.tts.EdgeTtsConstants
import com.example.tts.ElevenLabsClient
import com.example.ui.viewmodel.MainViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupInitSafetyTest {

    @Test
    fun mainViewModelExposesPublicApplicationConstructor() {
        val ctor = MainViewModel::class.java.getConstructor(Application::class.java)
        assertNotNull(ctor)
    }

    @Test
    fun startupSingletonsAndModelsInitializeWithoutExceptions() {
        val defaultSettings = StudioSettings()
        assertEquals("N2IVS1w4EtoT3dr4eOWO", defaultSettings.effectiveVoiceId)
        assertTrue(BuiltInPrompts.DEFAULT_PRONUNCIATION_DICTIONARY.isNotEmpty())
        assertTrue(EdgeTtsConstants.PRESET_VOICES.isNotEmpty())

        val progress = GenerationProgress()
        assertEquals(PipelineStep.IDLE, progress.step)
        assertEquals(PipelineStep.IDLE, PipelineProgressBus.progress.value.step)

        DiagnosticLogBuffer.clear()
        DiagnosticLogBuffer.record("STARTUP_TEST", "sk_test1234567890abcdef safe log")
        val entries = DiagnosticLogBuffer.snapshotEntries()
        assertTrue(entries.isNotEmpty())
        assertTrue(entries.last().contains("[REDACTED_KEY]"))

        assertNotNull(SharedHttpClients.dns)
        assertNotNull(SharedHttpClients.baseClient)
        assertNotNull(SharedHttpClients.elevenLabsClient)
        assertTrue(PublicDohFallbackDns.buildDohCandidateUrls("api.elevenlabs.io").size == 4)

        assertEquals(44100, AudioPcmStitcher.TARGET_SAMPLE_RATE)
        assertTrue(ElevenLabsClient.DEFAULT_TTS_BASE_URL.startsWith("https://"))
        assertTrue(DirectStoryboardParser.CAMERA_MOTION_ROTATION.isNotEmpty())
        assertTrue(Safe3dSupport.runStatic3dHtmlChecks("<html></html>").isWebGl.not())
    }

    @Test
    fun malformedCheckpointJsonReturnsNullSafely() {
        assertNull(RenderCheckpoint.fromJsonString(""))
        assertNull(RenderCheckpoint.fromJsonString("{broken json"))
        assertNull(RenderCheckpoint.fromJsonString("{}"))
    }
}
