package com.example

import com.example.model.ActorAction
import com.example.model.ActorRole
import com.example.model.AnimationStyle
import com.example.model.CameraMotion
import com.example.model.SceneScript
import com.example.model.WorldFx
import com.example.service.DiagnosticLogBuffer
import com.example.tts.AudioPcmStitcher
import com.example.tts.ProceduralSfxCue
import com.example.tts.SfxAssetRepository
import com.example.tts.SfxSource
import com.example.tts.SfxTimelineMixer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class SfxAutoDownloadTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun buildValidFakeMp3Bytes(sizeBytes: Int = 4096): ByteArray {
        val bytes = ByteArray(sizeBytes)
        // ID3v2 header followed by MPEG frame sync bytes
        bytes[0] = 'I'.code.toByte()
        bytes[1] = 'D'.code.toByte()
        bytes[2] = '3'.code.toByte()
        bytes[3] = 3
        bytes[10] = 0xFF.toByte()
        bytes[11] = 0xFB.toByte()
        for (i in 12 until sizeBytes) {
            bytes[i] = ((i * 31) and 0xFF).toByte()
        }
        return bytes
    }

    private fun buildStereoWavFile(
        file: File,
        sampleRate: Int,
        durationSec: Double
    ) {
        val frames = (sampleRate * durationSec).toInt()
        val channels = 2
        val dataBytes = frames * channels * 2
        val out = ByteArrayOutputStream(44 + dataBytes)
        val hdr = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        hdr.put("RIFF".toByteArray(Charsets.US_ASCII))
        hdr.putInt(36 + dataBytes)
        hdr.put("WAVE".toByteArray(Charsets.US_ASCII))
        hdr.put("fmt ".toByteArray(Charsets.US_ASCII))
        hdr.putInt(16) // PCM subchunk size
        hdr.putShort(1) // PCM format
        hdr.putShort(channels.toShort())
        hdr.putInt(sampleRate)
        hdr.putInt(sampleRate * channels * 2)
        hdr.putShort((channels * 2).toShort())
        hdr.putShort(16)
        hdr.put("data".toByteArray(Charsets.US_ASCII))
        hdr.putInt(dataBytes)
        out.write(hdr.array())

        val pcmBuf = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            val t = i.toDouble() / sampleRate.toDouble()
            val sample = (sin(2.0 * PI * 440.0 * t) * 16000.0).toInt().toShort()
            pcmBuf.putShort(sample)
            pcmBuf.putShort(sample)
        }
        out.write(pcmBuf.array())
        file.writeBytes(out.toByteArray())
    }

    @Test
    fun cueNormalizationAndFreesoundQueryMapping() {
        assertEquals("FLASHLIGHT_CLICK", SfxAssetRepository.normalizeCueName("flashlight-click "))
        assertEquals("SUB_BASS_IMPACT", SfxAssetRepository.normalizeCueName("sub bass impact"))
        assertEquals("ICE_CRACK", SfxAssetRepository.normalizeCueName(" ice_crack! "))
        assertEquals("DOOR_KNOCK_3X", SfxAssetRepository.normalizeCueName("door_knock"))

        assertEquals("FLASHLIGHT_CLICK.mp3", SfxAssetRepository.cacheFilenameForCue("flashlight click"))
        assertEquals("PRINTER_PRINT.mp3", SfxAssetRepository.cacheFilenameForCue("printer_print"))

        assertEquals("cinematic sub bass impact", SfxAssetRepository.buildFreesoundQuery("SUB_BASS_IMPACT"))
        assertEquals("metal switch click", SfxAssetRepository.buildFreesoundQuery("FLASHLIGHT_CLICK"))
        assertEquals("paper page turn", SfxAssetRepository.buildFreesoundQuery("PAPER_RUSTLE"))
        assertEquals("receipt printer", SfxAssetRepository.buildFreesoundQuery("PRINTER_PRINT"))
        assertEquals("dark eerie wind drone", SfxAssetRepository.buildFreesoundQuery("DARK_AMBIENCE"))
        assertEquals("ice crack", SfxAssetRepository.buildFreesoundQuery("ICE_CRACK"))

        val searchUrl = SfxAssetRepository.buildFreesoundSearchUrl("metal switch click", "demo_token_123")
        assertTrue(searchUrl.startsWith("https://freesound.org/apiv2/search/text/"))
        assertTrue(searchUrl.contains("query=metal+switch+click"))
        assertTrue(searchUrl.contains("Creative%20Commons%200"))
        assertTrue(searchUrl.contains("token=demo_token_123"))
    }

    @Test
    fun localCacheHitInTfSfx_skipsNetworkAndRejectsCorruptTinyFiles() {
        DiagnosticLogBuffer.clear()
        val sfxDir = tempFolder.newFolder("tf_sfx")
        val cachedFile = File(sfxDir, "DOOR_SLAM.mp3")
        val originalBytes = buildValidFakeMp3Bytes(4096)
        cachedFile.writeBytes(originalBytes)

        var httpGetCalled = false
        var httpDownloadCalled = false

        val hit = SfxAssetRepository.resolveOrDownloadCue(
            sfxDir = sfxDir,
            rawCue = "door slam",
            freesoundApiKey = "valid_key",
            httpGetText = {
                httpGetCalled = true
                "{}"
            },
            httpDownloadBytes = {
                httpDownloadCalled = true
                ByteArray(0)
            }
        )

        assertEquals(SfxSource.CACHE, hit.source)
        assertTrue(hit.fromCache)
        assertEquals(cachedFile.canonicalPath, hit.file?.canonicalPath)
        assertFalse("Network should not be called on valid >2KB cache hit", httpGetCalled)
        assertFalse("Download should not be called on valid >2KB cache hit", httpDownloadCalled)

        // Corrupt/tiny <= 2 KB file must NOT be treated as a cache hit
        val tinyFile = File(sfxDir, "GLASS_TAP.mp3")
        tinyFile.writeBytes(buildValidFakeMp3Bytes(1024))
        assertFalse(SfxAssetRepository.isCacheFileValid(tinyFile))

        val miss = SfxAssetRepository.resolveOrDownloadCue(
            sfxDir = sfxDir,
            rawCue = "GLASS_TAP",
            freesoundApiKey = "",
            httpGetText = { null },
            httpDownloadBytes = { null }
        )
        assertEquals(SfxSource.SYNTH_FALLBACK, miss.source)
        assertFalse(miss.fromCache)
        assertNull(miss.file)
    }

    @Test
    fun freesoundJsonParsingAndAtomicDownloadCaching() {
        val sampleJson = """
            {
              "count": 12,
              "results": [
                {
                  "id": 482910,
                  "name": "Flashlight Metal Click.wav",
                  "duration": 0.42,
                  "license": "https://creativecommons.org/publicdomain/zero/1.0/",
                  "previews": {
                    "preview-hq-mp3": "https://cdn.freesound.org/previews/482/482910_12345-hq.mp3",
                    "preview-lq-mp3": "https://cdn.freesound.org/previews/482/482910_12345-lq.mp3"
                  }
                }
              ]
            }
        """.trimIndent()

        val parsed = SfxAssetRepository.parseFreesoundPreviewUrl(sampleJson)
        assertNotNull(parsed)
        assertEquals(482910L, parsed!!.id)
        assertEquals("https://cdn.freesound.org/previews/482/482910_12345-hq.mp3", parsed.previewHqMp3Url)

        val sfxDir = tempFolder.newFolder("tf_sfx_dl")
        val fakeAudio = buildValidFakeMp3Bytes(6144)

        val downloaded = SfxAssetRepository.resolveOrDownloadCue(
            sfxDir = sfxDir,
            rawCue = "FLASHLIGHT_CLICK",
            freesoundApiKey = "fs_key_abc",
            httpGetText = { sampleJson },
            httpDownloadBytes = { url ->
                assertEquals("https://cdn.freesound.org/previews/482/482910_12345-hq.mp3", url)
                fakeAudio
            }
        )

        assertEquals(SfxSource.FREESOUND, downloaded.source)
        assertFalse(downloaded.fromCache)
        val downloadedFile = requireNotNull(downloaded.file)
        assertEquals("FLASHLIGHT_CLICK.mp3", downloadedFile.name)
        assertEquals(6144L, downloadedFile.length())

        val stats = SfxAssetRepository.getCacheStats(sfxDir)
        assertEquals(1, stats.fileCount)
        assertEquals(6144L, stats.totalBytes)

        // Reject HTML error payload instead of saving corrupt audio
        val htmlErr = SfxAssetRepository.resolveOrDownloadCue(
            sfxDir = sfxDir,
            rawCue = "PRINTER_PRINT",
            freesoundApiKey = "fs_key_abc",
            httpGetText = { sampleJson },
            httpDownloadBytes = { "<!DOCTYPE html><html>Rate limited</html>".repeat(100).toByteArray() }
        )
        assertEquals(SfxSource.SYNTH_FALLBACK, htmlErr.source)
        assertNull(htmlErr.file)
        assertFalse(File(sfxDir, "PRINTER_PRINT.mp3").exists())

        val cleared = SfxAssetRepository.clearCache(sfxDir)
        assertEquals(1, cleared)
        assertEquals(0, SfxAssetRepository.getCacheStats(sfxDir).fileCount)
    }

    @Test
    fun linearPcmResamplingAndDownmix_matchExpectedTargetSampleRateLength() {
        // Stereo downmix averages channels
        val stereo = shortArrayOf(16000, 8000, -16000, -8000)
        val mono = SfxTimelineMixer.downmixInterleavedShortsToMono(stereo, srcChannels = 2)
        assertEquals(2, mono.size)
        assertEquals(12000f / 32768f, mono[0], 0.0001f)
        assertEquals(-12000f / 32768f, mono[1], 0.0001f)

        // 22050 Hz -> 44100 Hz doubles sample count
        val halfRate = FloatArray(22050) { idx -> sin(2.0 * PI * 440.0 * idx / 22050.0).toFloat() }
        val upsampled = SfxTimelineMixer.resampleLinear(halfRate, srcSampleRate = 22050, targetSampleRate = 44100)
        assertEquals(44100, upsampled.size)

        // 48000 Hz -> 44100 Hz yields exact 44100 samples for 1.0s
        val fortyEight = FloatArray(48000) { idx -> sin(2.0 * PI * 440.0 * idx / 48000.0).toFloat() }
        val downsampled = SfxTimelineMixer.resampleLinear(fortyEight, srcSampleRate = 48000, targetSampleRate = 44100)
        assertEquals(44100, downsampled.size)

        // Synthetic 24000 Hz stereo WAV -> decoded + resampled to 44100 Hz mono
        val wavFile = File(tempFolder.root, "test_24k_stereo.wav")
        buildStereoWavFile(wavFile, sampleRate = 24000, durationSec = 0.5)
        val decoded = SfxTimelineMixer.decodeFileToMonoPcm(wavFile, targetSampleRate = 44100)
        assertEquals(22050, decoded.size)
        assertTrue(decoded.maxOf { abs(it) } > 0.25f)
    }

    @Test
    fun offlineSynthFallbackAndTimelineMixing_produceBoundedHorrorAndSceneAudio() {
        // 1. Offline synth cues cover all 10+ standard cues cleanly
        val requiredCues = listOf(
            "SUB_BASS_IMPACT",
            "HEARTBEAT_THUMP",
            "TENSION_RISER",
            "DOOR_SLAM",
            "ELECTRIC_HUM",
            "FLASHLIGHT_CLICK",
            "PAPER_RUSTLE",
            "PRINTER_PRINT",
            "GLASS_TAP",
            "DARK_AMBIENCE"
        )
        for (cue in requiredCues) {
            val samples = SfxTimelineMixer.synthesizeCueByTag(cue, sampleRate = 44100, seed = 42)
            assertTrue("Synth cue $cue should have > 2000 samples", samples.size > 2000)
            val peak = samples.maxOf { abs(it) }
            assertTrue("Synth cue $cue should not be silent", peak > 0.02f)
            assertTrue("Synth cue $cue should stay bounded in [-1, 1]", peak <= 1.0f)
        }

        // 2. Scene timeline + dark ambience bed + Stitcher integration
        val scenes = listOf(
            SceneScript(
                sceneId = 1,
                tagalogNarration = "Tahimik ang pasilyo nang biglang pumitik ang flashlight.",
                backgroundPrompt = "dark corridor",
                cameraMotion = CameraMotion.ZOOM_IN,
                actorRole = ActorRole.NARRATOR,
                actorAction = ActorAction.TALK_BOUNCE,
                worldFx = WorldFx.NONE,
                sfxCues = listOf("FLASHLIGHT_CLICK", "PAPER_RUSTLE")
            ),
            SceneScript(
                sceneId = 2,
                tagalogNarration = "Bumukas ang lumang pinto sa dulo ng silid.",
                backgroundPrompt = "old door",
                cameraMotion = CameraMotion.PAN_RIGHT,
                actorRole = ActorRole.NARRATOR,
                actorAction = ActorAction.TALK_BOUNCE,
                worldFx = WorldFx.NONE,
                sfxCues = listOf("DOOR_SLAM", "PRINTER_PRINT", "GLASS_TAP")
            )
        )

        val collected = SfxTimelineMixer.collectRequiredSfxCues(scenes)
        assertTrue(collected.containsAll(listOf("FLASHLIGHT_CLICK", "PAPER_RUSTLE", "DOOR_SLAM", "PRINTER_PRINT", "GLASS_TAP", "DARK_AMBIENCE")))
        assertTrue(SfxTimelineMixer.shouldEnableDarkAmbience(scenes))

        val timeline = SfxTimelineMixer.buildSfxTimeline(
            scenes = scenes,
            sceneStartMs = listOf(0.0, 2000.0),
            sceneEndMs = listOf(2000.0, 4000.0),
            style = AnimationStyle.DARK_SUSPENSE
        )
        assertTrue(timeline.any { it.cueTag == "FLASHLIGHT_CLICK" && abs(it.timeSec - 0.0) < 0.001 })
        assertTrue(timeline.any { it.cueTag == "DOOR_SLAM" && abs(it.timeSec - 2.0) < 0.001 })

        val totalSamples = 44100 * 4
        val silentVoice = ByteArray(totalSamples * 2)
        val mixed = AudioPcmStitcher.mixSfxAndAutoDuckingBgm(
            dryVoicePcm = silentVoice,
            scenes = scenes,
            sceneStartMs = listOf(0.0, 2000.0),
            sceneEndMs = listOf(2000.0, 4000.0),
            style = AnimationStyle.DARK_SUSPENSE
        )
        assertEquals(silentVoice.size, mixed.size)
        val rms = AudioPcmStitcher.computePcm16RmsNormalized(mixed)
        assertTrue("Mixed offline SFX + dark ambience should produce audible signal (rms=$rms)", rms > 0.005)
        assertEquals(9, ProceduralSfxCue.entries.size)
    }
}
