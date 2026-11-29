package com.example

import com.example.model.GenerationProgress
import com.example.model.PipelineStep
import com.example.model.WordTiming
import com.example.net.NetworkPreflightHelper
import com.example.render.FrameAnomalyTracker
import com.example.render.RenderHealthUtils
import com.example.render.WebViewFrameRenderer
import com.example.service.CheckpointSegment
import com.example.service.DiagnosticLogBuffer
import com.example.service.RenderCheckpoint
import com.example.service.RenderCheckpointManager
import com.example.tts.AudioPcmStitcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class RenderRobustnessTest {

    // ---- 1. Storage estimate & stale directory cleanup ----

    @Test
    fun storageEstimate_scalesWithDurationAndDetectsInsufficientSpace() {
        val shortEst = RenderHealthUtils.estimateRequiredStorageBytes(
            durationSec = 10.0,
            videoBitrate = 12_000_000
        )
        val longEst = RenderHealthUtils.estimateRequiredStorageBytes(
            durationSec = 90.0,
            videoBitrate = 12_000_000
        )

        assertTrue(shortEst.requiredBytes > shortEst.estimatedOutputBytes)
        assertTrue(longEst.requiredBytes > shortEst.requiredBytes)
        assertTrue(RenderHealthUtils.hasEnoughStorage(shortEst.requiredBytes + 1024L, shortEst.requiredBytes))
        assertFalse(RenderHealthUtils.hasEnoughStorage(shortEst.requiredBytes - 1L, shortEst.requiredBytes))
    }

    @Test
    fun cleanupStaleWorkDirs_deletesOnlyWorkDirsOlderThan24Hours() {
        val tempRoot = Files.createTempDirectory("twis_cleanup_test").toFile()
        try {
            val nowMs = 1_700_000_000_000L
            val staleWork = File(tempRoot, "toonforge_work_old").apply {
                mkdirs()
                File(this, "stale.pcm").writeText("old")
                setLastModified(nowMs - RenderHealthUtils.ONE_DAY_MS - 60_000L)
            }
            val freshWork = File(tempRoot, "toonforge_work_fresh").apply {
                mkdirs()
                File(this, "fresh.pcm").writeText("new")
                setLastModified(nowMs - 60_000L)
            }
            val unrelatedOldDir = File(tempRoot, "render_checkpoint").apply {
                mkdirs()
                File(this, "checkpoint.json").writeText("{}")
                setLastModified(nowMs - RenderHealthUtils.ONE_DAY_MS * 5L)
            }

            val deleted = RenderHealthUtils.cleanupStaleWorkDirs(
                cacheDir = tempRoot,
                nowMs = nowMs
            )

            assertEquals(1, deleted)
            assertFalse(staleWork.exists())
            assertTrue(freshWork.exists())
            assertTrue(unrelatedOldDir.exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    // ---- 2. Silence, empty, and zero-length audio validation ----

    @Test
    fun validateScenePcm_rejectsEmptyShortAndSilentAudio_andAcceptsAudibleSpeechTone() {
        val emptyResult = AudioPcmStitcher.validateScenePcm(ByteArray(0), sceneNumber = 1)
        assertFalse(emptyResult.isValid)
        assertTrue(emptyResult.errorMessage!!.contains("Scene 1"))

        val shortResult = AudioPcmStitcher.validateScenePcm(ByteArray(400), sceneNumber = 2)
        assertFalse(shortResult.isValid)
        assertTrue(shortResult.errorMessage!!.contains("Scene 2"))

        // 500ms of near-zero noise (amplitude 5 / 32768 -> RMS ~0.00015 < 0.002)
        val silentSamples = ShortArray(22050) { 5 }
        val silentBytes = shortsToLittleEndianBytes(silentSamples)
        val silentResult = AudioPcmStitcher.validateScenePcm(silentBytes, sceneNumber = 3)
        assertFalse(silentResult.isValid)
        assertTrue(silentResult.errorMessage!!.contains("Scene 3"))
        assertTrue(silentResult.rmsNormalized < AudioPcmStitcher.DEFAULT_SILENCE_RMS_THRESHOLD)

        // 500ms audible 440 Hz tone at 0.35 amplitude
        val audibleBytes = generateSineWavePcm16(
            sampleRate = 44100,
            channels = 1,
            freqHz = 440.0,
            durationSec = 0.5,
            amplitude = 0.35
        )
        val validResult = AudioPcmStitcher.validateScenePcm(audibleBytes, sceneNumber = 4)
        assertTrue(validResult.isValid)
        assertNull(validResult.errorMessage)
        assertTrue(validResult.rmsNormalized > 0.2)
    }

    // ---- 3. Resampling generated 440 Hz tone at 22.05, 24, and 48 kHz -> 44.1 kHz mono ----

    @Test
    fun wavAndPcmResampling_22050_24000_48000_producesAccurate44100MonoTone() {
        val testRates = listOf(22050, 24000, 48000)
        for (rate in testRates) {
            for (channels in listOf(1, 2)) {
                val pcmRaw = generateSineWavePcm16(
                    sampleRate = rate,
                    channels = channels,
                    freqHz = 440.0,
                    durationSec = 1.0,
                    amplitude = 0.5
                )
                val wavBytes = wrapPcm16AsWav(pcmRaw, sampleRate = rate, channels = channels)
                val out44100 = AudioPcmStitcher.decodeWavBytesToPcm44100Mono(wavBytes)

                // Exact 1.0s at 44100 Hz mono 16-bit = 44100 samples = 88200 bytes
                val sampleCount = out44100.size / 2
                assertEquals("Sample count mismatch for ${rate}Hz ch=$channels", 44100, sampleCount)

                // RMS of 0.5 amplitude sine is ~0.3535
                val rms = AudioPcmStitcher.computePcm16RmsNormalized(out44100)
                assertTrue("Unexpected low RMS ($rms) for ${rate}Hz ch=$channels", rms in 0.30..0.40)

                // Measure fundamental frequency via positive-going zero crossings
                val estFreqHz = estimateFrequencyHzFromZeroCrossings(out44100, 44100)
                assertTrue(
                    "Pitch shifted for ${rate}Hz ch=$channels: expected ~440Hz, got ${estFreqHz}Hz",
                    abs(estFreqHz - 440.0) < 3.0
                )
            }
        }
    }

    // ---- 4. Checkpointing serialization, validation, and clearing ----

    @Test
    fun checkpoint_roundTripAndDiskValidation_worksAndClearsCleanly() {
        val dir = Files.createTempDirectory("twis_checkpoint_test").toFile()
        try {
            val pcmFile = File(dir, RenderCheckpointManager.AUDIO_PCM_FILE_NAME)
            pcmFile.writeBytes(ByteArray(4096) { 1 })
            val seg0 = File(dir, "seg_0000.mp4").apply { writeBytes(ByteArray(512) { 2 }) }
            val seg1 = File(dir, "seg_0001.mp4").apply { writeBytes(ByteArray(512) { 3 }) }

            val cp = RenderCheckpoint(
                title = "Si Pagong at Matsing",
                batchItemJson = """{"topic":"Test","direct_script":"<html></html>"}""",
                displayName = "TWIS_Pagong.mp4",
                providerName = "Edge Voice",
                totalDurationMs = 12_500.0,
                totalFrames = 375,
                lastRenderedFrameIndex = 239,
                videoWidth = 1080,
                videoHeight = 1920,
                videoBitrate = 12_000_000,
                audioPcmFileName = RenderCheckpointManager.AUDIO_PCM_FILE_NAME,
                sceneStartMs = listOf(0.0, 6200.0),
                sceneEndMs = listOf(6200.0, 12500.0),
                sceneWordTimings = listOf(
                    listOf(WordTiming("Kumusta", 50.0, 500.0)),
                    listOf(WordTiming("Kaibigan", 6250.0, 6900.0))
                ),
                completedSegments = listOf(
                    CheckpointSegment("seg_0000.mp4", 0, 119),
                    CheckpointSegment("seg_0001.mp4", 120, 239)
                ),
                pauseReason = "Android 15 FGS timeout"
            )

            RenderCheckpointManager.saveCheckpoint(dir, cp)
            val loaded = RenderCheckpointManager.loadValidCheckpoint(dir)
            assertNotNull(loaded)
            assertEquals("Si Pagong at Matsing", loaded!!.title)
            assertEquals("Edge Voice", loaded.providerName)
            assertEquals(239, loaded.lastRenderedFrameIndex)
            assertEquals(2, loaded.completedSegments.size)
            assertEquals(2, loaded.sceneWordTimings.size)
            assertEquals("Kaibigan", loaded.sceneWordTimings[1][0].word)

            // If segment 1 was corrupted/missing, checkpoint still loads up to segment 0
            seg1.delete()
            val partial = RenderCheckpointManager.loadValidCheckpoint(dir)
            assertNotNull(partial)
            assertEquals(1, partial!!.completedSegments.size)
            assertEquals(119, partial.lastRenderedFrameIndex)

            // Deleting PCM invalidates checkpoint
            assertTrue(seg0.exists())
            pcmFile.delete()
            assertNull(RenderCheckpointManager.loadValidCheckpoint(dir))

            RenderCheckpointManager.clearCheckpoint(dir)
            assertFalse(dir.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    // ---- 5. Encoder fallback plan & MediaMetadataRetriever validation ----

    @Test
    fun encoderPlan_fallsBackToLowerBitrateAnd720p_whenSupportedOrConstrained() {
        val fullPlan = RenderHealthUtils.buildVideoEncoderAttemptPlan(
            requestedWidth = 1080,
            requestedHeight = 1920,
            requestedBitrate = 12_000_000,
            codecMaxWidth = 1920,
            codecMaxHeight = 1920,
            codecMaxBitrate = 20_000_000,
            requestedSizeSupported = true
        )
        assertEquals(3, fullPlan.size)
        assertEquals(1080, fullPlan[0].width)
        assertEquals(12_000_000, fullPlan[0].bitrateBps)
        assertFalse(fullPlan[0].isFallback)
        assertEquals(6_000_000, fullPlan[1].bitrateBps)
        assertEquals(720, fullPlan[2].width)
        assertEquals(1280, fullPlan[2].height)

        val constrainedPlan = RenderHealthUtils.buildVideoEncoderAttemptPlan(
            requestedWidth = 1080,
            requestedHeight = 1920,
            requestedBitrate = 12_000_000,
            codecMaxWidth = 1280,
            codecMaxHeight = 1280,
            codecMaxBitrate = 8_000_000,
            requestedSizeSupported = false
        )
        assertEquals(1, constrainedPlan.size)
        assertEquals(720, constrainedPlan[0].width)
        assertEquals(1280, constrainedPlan[0].height)
        assertTrue(constrainedPlan[0].isFallback)
    }

    @Test
    fun muxedMetadataValidation_checksVideoAudioAndDurationTolerance() {
        assertNull(
            RenderHealthUtils.validateMuxedMediaMetadata(
                hasVideo = true,
                hasAudio = true,
                muxedDurationMs = 15_200L,
                expectedDurationMs = 15_000L
            )
        )
        assertNotNull(
            RenderHealthUtils.validateMuxedMediaMetadata(
                hasVideo = false,
                hasAudio = true,
                muxedDurationMs = 15_000L,
                expectedDurationMs = 15_000L
            )
        )
        assertNotNull(
            RenderHealthUtils.validateMuxedMediaMetadata(
                hasVideo = true,
                hasAudio = false,
                muxedDurationMs = 15_000L,
                expectedDurationMs = 15_000L
            )
        )
        assertNotNull(
            RenderHealthUtils.validateMuxedMediaMetadata(
                hasVideo = true,
                hasAudio = true,
                muxedDurationMs = 4_000L,
                expectedDurationMs = 15_000L
            )
        )
    }

    // ---- 6. WebView frame anomaly tracker & JS result decoding ----

    @Test
    fun frameAnomalyTracker_warnsAfterSeveralSecondsOfBlackOrIdenticalFrames() {
        val blackTracker = FrameAnomalyTracker(sampleStepFrames = 3, fps = 30, warningStreakSeconds = 3.0)
        val blackPixels = IntArray(16) { 0xFF000000.toInt() }
        var blackWarningMsg: String? = null
        for (sampleIdx in 0 until 32) {
            val frame = sampleIdx * 3
            val w = blackTracker.inspectSampledPixels(blackPixels, frame, frame / 30.0, sceneNumber = 2)
            if (w != null) {
                assertTrue(w.isBlack)
                assertEquals(2, w.sceneNumber)
                blackWarningMsg = w.message
            }
        }
        assertNotNull(blackWarningMsg)

        val frozenTracker = FrameAnomalyTracker(sampleStepFrames = 3, fps = 30, warningStreakSeconds = 3.0)
        val nonBlackStaticPixels = IntArray(16) { 0xFF3388CC.toInt() }
        var frozenWarningMsg: String? = null
        for (sampleIdx in 0 until 32) {
            val frame = sampleIdx * 3
            val w = frozenTracker.inspectSampledPixels(nonBlackStaticPixels, frame, frame / 30.0, sceneNumber = 3)
            if (w != null) {
                assertTrue(w.isIdentical)
                assertFalse(w.isBlack)
                assertEquals(3, w.sceneNumber)
                frozenWarningMsg = w.message
            }
        }
        assertNotNull(frozenWarningMsg)
    }

    @Test
    fun decodeEvalJsResult_unquotesJsonEncodedErrorAndOkTokens() {
        assertEquals("ERR:ReferenceError: foo is not defined", WebViewFrameRenderer.decodeEvalJsResult("\"ERR:ReferenceError: foo is not defined\""))
        assertEquals("OK", WebViewFrameRenderer.decodeEvalJsResult("\"OK\""))
        assertEquals("", WebViewFrameRenderer.decodeEvalJsResult("null"))
    }

    // ---- 7. Network preflight & diagnostic log secret redaction ----

    @Test
    fun networkPreflight_flagsOfflineAndSlowConnections() {
        val offline = NetworkPreflightHelper.evaluateNetworkPreflight(
            hasInternetCapability = false,
            isValidated = false,
            downstreamKbps = 0,
            probeSucceeded = false,
            probeLatencyMs = 0L,
            providerName = "ElevenLabs"
        )
        assertFalse(offline.ok)
        assertTrue(offline.isOffline)
        assertTrue(offline.reason.contains("Phone Voice"))

        val slow = NetworkPreflightHelper.evaluateNetworkPreflight(
            hasInternetCapability = true,
            isValidated = true,
            downstreamKbps = 80,
            probeSucceeded = true,
            probeLatencyMs = 200L,
            providerName = "Edge Voice"
        )
        assertFalse(slow.ok)
        assertTrue(slow.isSlow)

        val healthy = NetworkPreflightHelper.evaluateNetworkPreflight(
            hasInternetCapability = true,
            isValidated = true,
            downstreamKbps = 12_000,
            probeSucceeded = true,
            probeLatencyMs = 140L,
            providerName = "Edge Voice"
        )
        assertTrue(healthy.ok)
    }

    @Test
    fun diagnosticLog_neverLeaksApiKeys() {
        DiagnosticLogBuffer.clear()
        val secretKey = "sk_live_test_998877665544332211"
        val altSecret = "my_secret_custom_token_value_123"

        DiagnosticLogBuffer.record(
            step = "AUDIO",
            message = "HTTP 401 with xi-api-key=$secretKey and header Bearer $altSecret",
            sceneNumber = 2,
            isError = true
        )

        val progress = GenerationProgress(
            step = PipelineStep.ERROR,
            currentSceneIndex = 2,
            sceneCount = 5,
            statusMessage = "Failed using $secretKey",
            errorMessage = "Quota exceeded for key $altSecret",
            warnings = listOf("Fallback check with api_key=$altSecret")
        )

        val report = DiagnosticLogBuffer.buildDiagnosticReport(
            progress = progress,
            providerName = "ElevenLabs",
            knownSecrets = listOf(secretKey, altSecret),
            manufacturer = "Google",
            model = "Pixel 8",
            androidRelease = "15",
            sdkInt = 35
        )

        assertFalse(report.contains(secretKey))
        assertFalse(report.contains(altSecret))
        assertTrue(report.contains("[REDACTED_KEY]"))
        assertTrue(report.contains("Pixel 8"))
        assertTrue(report.contains("ElevenLabs"))
        assertTrue(report.contains("Scene: 2/5"))
    }

    // ---- Helpers ----

    private fun generateSineWavePcm16(
        sampleRate: Int,
        channels: Int,
        freqHz: Double,
        durationSec: Double,
        amplitude: Double
    ): ByteArray {
        val frames = (sampleRate * durationSec).toInt()
        val samples = ShortArray(frames * channels)
        val scale = (amplitude.coerceIn(0.0, 1.0) * 32767.0)
        for (i in 0 until frames) {
            val value = (sin(2.0 * PI * freqHz * i.toDouble() / sampleRate.toDouble()) * scale)
                .toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
            for (c in 0 until channels) {
                samples[i * channels + c] = value
            }
        }
        return shortsToLittleEndianBytes(samples)
    }

    private fun shortsToLittleEndianBytes(samples: ShortArray): ByteArray {
        val bytes = ByteArray(samples.size * 2)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(samples)
        return bytes
    }

    private fun wrapPcm16AsWav(pcm16: ByteArray, sampleRate: Int, channels: Int): ByteArray {
        val out = ByteArrayOutputStream(44 + pcm16.size)
        val byteRate = sampleRate * channels * 2
        val blockAlign = channels * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(36 + pcm16.size)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(1) // PCM
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(byteRate)
        header.putShort(blockAlign.toShort())
        header.putShort(16)
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(pcm16.size)
        out.write(header.array())
        out.write(pcm16)
        return out.toByteArray()
    }

    private fun estimateFrequencyHzFromZeroCrossings(pcm16Mono: ByteArray, sampleRate: Int): Double {
        val count = pcm16Mono.size / 2
        if (count < 4) return 0.0
        val buf = ByteBuffer.wrap(pcm16Mono).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        var crossings = 0
        var prev = buf.get(0).toInt()
        for (i in 1 until count) {
            val cur = buf.get(i).toInt()
            if (prev < 0 && cur >= 0) {
                crossings++
            }
            prev = cur
        }
        val durationSec = count.toDouble() / sampleRate.toDouble()
        return crossings.toDouble() / durationSec
    }
}
