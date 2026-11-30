package com.example

import com.example.model.ActorAction
import com.example.model.ActorRole
import com.example.model.AnimationStyle
import com.example.model.AudioMasteringPresets
import com.example.model.BgmSourceMode
import com.example.model.CameraMotion
import com.example.model.SceneScript
import com.example.model.StudioSettings
import com.example.model.WorldFx
import com.example.tts.AudioDeClickProcessor
import com.example.tts.AudioPcmStitcher
import com.example.tts.BiquadFilter
import com.example.tts.ProceduralSfxCue
import com.example.tts.RmsAutoDucker
import com.example.tts.ScheduledSfxEvent
import com.example.tts.SfxTimelineMixer
import com.example.tts.SoftKneeLimiter
import com.example.tts.SonicPitchShifter
import com.example.tts.StereoBusHighPassFilter
import com.example.tts.VocalMasteringChain
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class AudioMastering48kTest {

    private fun makeScene(
        sceneId: Int,
        tagalogNarration: String,
        sfxCues: List<String> = emptyList()
    ): SceneScript = SceneScript(
        sceneId = sceneId,
        tagalogNarration = tagalogNarration,
        backgroundPrompt = "Test studio scene",
        cameraMotion = CameraMotion.STATIC,
        actorRole = ActorRole.NARRATOR,
        actorAction = ActorAction.TALK_BOUNCE,
        worldFx = WorldFx.NONE,
        sfxCues = sfxCues
    )

    private fun generateMonoSineFloat(freqHz: Double, durationSec: Double, sampleRate: Int, amp: Float = 0.5f): FloatArray {
        val count = (durationSec * sampleRate).roundToInt()
        return FloatArray(count) { i ->
            (sin(2.0 * PI * freqHz * i / sampleRate.toDouble()) * amp).toFloat()
        }
    }

    private fun generateMono44100Pcm16(freqHz: Double, durationSec: Double, amp: Float = 0.45f): ByteArray {
        val sr = AudioPcmStitcher.TARGET_SAMPLE_RATE
        val count = (durationSec * sr).roundToInt()
        val out = ByteArray(count * 2)
        val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        for (i in 0 until count) {
            val s = (sin(2.0 * PI * freqHz * i / sr.toDouble()) * amp * 32767.0)
                .roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            buf.put(i, s.toShort())
        }
        return out
    }

    private fun estimateFrequencyZeroCrossings(samples: FloatArray, sampleRate: Int, startFrac: Double = 0.2, endFrac: Double = 0.8): Double {
        val start = (samples.size * startFrac).toInt().coerceIn(1, samples.size - 2)
        val end = (samples.size * endFrac).toInt().coerceIn(start + 10, samples.size - 1)
        val crossings = mutableListOf<Double>()
        for (i in start until end) {
            val prev = samples[i - 1]
            val curr = samples[i]
            if (prev <= 0f && curr > 0f) {
                val frac = -prev / (curr - prev).coerceAtLeast(1e-9f)
                crossings.add((i - 1) + frac.toDouble())
            }
        }
        if (crossings.size < 2) return 0.0
        val avgPeriodSamples = (crossings.last() - crossings.first()) / (crossings.size - 1).toDouble()
        return sampleRate.toDouble() / avgPeriodSamples
    }

    private fun rms(samples: FloatArray, startIdx: Int = 0, endIdx: Int = samples.size): Double {
        var sumSq = 0.0
        val n = (endIdx - startIdx).coerceAtLeast(1)
        for (i in startIdx until endIdx) {
            val v = samples[i].toDouble()
            sumSq += v * v
        }
        return sqrt(sumSq / n.toDouble())
    }

    @Test
    fun `studioSettings defaults and niche presets match specification`() {
        val defaults = StudioSettings()
        assertFalse(defaults.sceneTransitionSwooshEnabled)
        assertTrue(defaults.darkAmbienceBedEnabled)
        assertEquals(-0.85f, defaults.voicePitchSemitones, 0.001f)
        assertEquals(-0.85f, defaults.effectiveVoicePitchSemitones, 0.001f)

        // Horror / Docu Noir preset
        assertEquals(-0.85f, AudioMasteringPresets.HORROR_DOCU_NOIR_PITCH_SEMITONES, 0.001f)
        assertFalse(AudioMasteringPresets.HORROR_DOCU_NOIR_SWOOSH_ENABLED)
        assertTrue(AudioMasteringPresets.HORROR_DOCU_NOIR_DARK_AMBIENCE_ENABLED)

        // Explainer / Other Niche preset
        assertEquals(0.0f, AudioMasteringPresets.EXPLAINER_OTHER_PITCH_SEMITONES, 0.001f)
        assertTrue(AudioMasteringPresets.EXPLAINER_OTHER_SWOOSH_ENABLED)
        assertFalse(AudioMasteringPresets.EXPLAINER_OTHER_DARK_AMBIENCE_ENABLED)

        // Clamping range -1.5 .. +1.0
        assertEquals(-1.5f, StudioSettings(voicePitchSemitones = -3.0f).effectiveVoicePitchSemitones, 0.001f)
        assertEquals(1.0f, StudioSettings(voicePitchSemitones = 4.0f).effectiveVoicePitchSemitones, 0.001f)
    }

    @Test
    fun `wsola pitch shifter preserves exact sample count and shifts frequency without changing duration`() {
        val sr = 48000
        val baseFreq = 220.0
        val input = generateMonoSineFloat(freqHz = baseFreq, durationSec = 0.5, sampleRate = sr, amp = 0.5f)

        // Zero semitones: exact passthrough
        val bypass = SonicPitchShifter.shiftPitchMono(input, sampleRate = sr, semitones = 0.0f)
        assertEquals(input.size, bypass.size)
        assertArrayEquals(input, bypass, 1e-6f)

        // Downward pitch shift (-0.85 st -> ~209.46 Hz), exact same length
        val shiftedDown = SonicPitchShifter.shiftPitchMono(input, sampleRate = sr, semitones = -0.85f)
        assertEquals(input.size, shiftedDown.size)
        val downFreq = estimateFrequencyZeroCrossings(shiftedDown, sr)
        val expectedDown = baseFreq * SonicPitchShifter.semitonesToPitchFactor(-0.85f)
        assertEquals("Expected shifted-down frequency around $expectedDown Hz, got $downFreq", expectedDown, downFreq, 4.0)

        // Upward pitch shift (+1.0 st -> ~233.08 Hz), exact same length
        val shiftedUp = SonicPitchShifter.shiftPitchMono(input, sampleRate = sr, semitones = 1.0f)
        assertEquals(input.size, shiftedUp.size)
        val upFreq = estimateFrequencyZeroCrossings(shiftedUp, sr)
        val expectedUp = baseFreq * SonicPitchShifter.semitonesToPitchFactor(1.0f)
        assertEquals("Expected shifted-up frequency around $expectedUp Hz, got $upFreq", expectedUp, upFreq, 4.0)

        // PCM16 wrapper preserves byte length
        val pcmIn = generateMono44100Pcm16(200.0, 0.35)
        val pcmOut = SonicPitchShifter.shiftPitchPcm16Mono(pcmIn, sampleRate = 44100, semitones = -0.85f)
        assertEquals(pcmIn.size, pcmOut.size)
    }

    @Test
    fun `butterworth 80Hz high pass and 3kHz peaking eq match frequency and time-domain targets`() {
        val sr = 48000
        val hpf = BiquadFilter.butterworthHighPass(sampleRate = sr, cutoffHz = 80.0)
        assertEquals(-3.01, hpf.magnitudeResponseDb(80.0, sr), 0.05)
        assertTrue("30 Hz should be attenuated >15 dB", hpf.magnitudeResponseDb(30.0, sr) < -15.0)
        assertEquals(0.0, hpf.magnitudeResponseDb(1000.0, sr), 0.05)

        val eq = BiquadFilter.peakingEq(sampleRate = sr, centerHz = 3000.0, gainDb = 2.5, q = 1.0)
        assertEquals(2.5, eq.magnitudeResponseDb(3000.0, sr), 0.05)
        assertEquals(0.0, eq.magnitudeResponseDb(100.0, sr), 0.1)

        // Time-domain verification through VocalMasteringChain
        val chainLow = VocalMasteringChain(sr)
        val sub30 = generateMonoSineFloat(30.0, 0.5, sr, amp = 0.5f)
        val subBefore = rms(sub30, 4800, sub30.size)
        chainLow.processInPlace(sub30)
        val subAfter = rms(sub30, 4800, sub30.size)
        assertTrue("30 Hz rumble RMS should drop steeply ($subAfter vs $subBefore)", subAfter < subBefore * 0.25)

        val chainPresence = VocalMasteringChain(sr)
        val tone3k = generateMonoSineFloat(3000.0, 0.5, sr, amp = 0.4f)
        val presenceBefore = rms(tone3k, 4800, tone3k.size)
        chainPresence.processInPlace(tone3k)
        val presenceAfter = rms(tone3k, 4800, tone3k.size)
        assertTrue("3 kHz presence tone RMS should boost by ~1.33x ($presenceAfter vs $presenceBefore)", presenceAfter > presenceBefore * 1.28)
    }

    @Test
    fun `rms auto ducker ducks bgm during vocal activity and recovers during silence`() {
        val sr = 48000
        val ducker = RmsAutoDucker(sampleRate = sr)

        // Initial silence holds at pause level (~0.28)
        var pauseGain = 0f
        repeat(sr / 10) {
            pauseGain = ducker.stepAndComputeBgmGain(0f)
        }
        assertEquals(AudioPcmStitcher.BGM_PAUSE_LEVEL, pauseGain, 0.01f)

        // Feed active 1 kHz speech (~0.25 amplitude -> RMS ~0.177 > fullDuckRms 0.065)
        var duckedGain = pauseGain
        val speech = generateMonoSineFloat(1000.0, 0.25, sr, amp = 0.25f)
        for (s in speech) {
            duckedGain = ducker.stepAndComputeBgmGain(s)
        }
        assertEquals(AudioPcmStitcher.BGM_DUCKED_LEVEL, duckedGain, 0.015f)
    }

    @Test
    fun `soft knee limiter enforces strict -1 dBFS ceiling and preserves signals below knee`() {
        val belowKnee = 0.50f
        assertEquals(belowKnee, SoftKneeLimiter.limitSample(belowKnee), 1e-6f)

        for (hot in listOf(1.1f, 2.5f, -3.0f, 10.0f)) {
            val limited = SoftKneeLimiter.limitSample(hot)
            assertTrue(
                "Sample $hot exceeded -1.0 dBFS ceiling (${SoftKneeLimiter.CEILING_LINEAR}): $limited",
                abs(limited) <= SoftKneeLimiter.CEILING_LINEAR + 1e-6f
            )
        }

        // Stereo-linked gain maintains L/R balance while capping peak
        val gain = SoftKneeLimiter.computeStereoLinkedGain(left = 1.6f, right = 0.8f)
        assertTrue(1.6f * gain <= SoftKneeLimiter.CEILING_LINEAR + 1e-6f)
        assertEquals(2.0f, (1.6f * gain) / (0.8f * gain), 1e-5f)
    }

    @Test
    fun `48k stereo master produces exact 48kHz stereo PCM with 1_5s silence tail and bounded peaks`() {
        val scenes = listOf(
            makeScene(sceneId = 1, tagalogNarration = "Unang eksena sa dilim.", sfxCues = listOf("SUB_BASS_IMPACT")),
            makeScene(sceneId = 2, tagalogNarration = "Pangalawang eksena may kuryente.")
        )
        val scene1Pcm = generateMono44100Pcm16(240.0, 0.6, amp = 0.7f)
        val scene2Pcm = generateMono44100Pcm16(300.0, 0.6, amp = 0.7f)

        val mastered = AudioPcmStitcher.masterScenesTo48kStereoPcm(
            decodedPcmPerScene = listOf(scene1Pcm, scene2Pcm),
            localTimingsPerScene = listOf(emptyList(), emptyList()),
            narrationPerScene = scenes.map { it.tagalogNarration },
            scenes = scenes,
            style = AnimationStyle.DARK_SUSPENSE,
            sceneTransitionSwooshEnabled = false,
            darkAmbienceBedEnabled = true,
            voicePitchSemitones = -0.85f
        )

        val summary = mastered.summary
        assertEquals(48000, summary.sampleRate)
        assertEquals(2, summary.channels)
        assertEquals(72_000, summary.silenceTailFrames)
        assertEquals(summary.contentFrames + 72_000L, summary.totalFrames)
        assertEquals(summary.totalFrames * 4L, mastered.pcm48000StereoBytes.size.toLong())

        // Verify exact 1.5s digital silence tail = 72,000 stereo frames * 4 bytes = 288,000 zero bytes
        val tailByteCount = 72_000 * 4
        val tailStartByte = mastered.pcm48000StereoBytes.size - tailByteCount
        for (bIdx in tailStartByte until mastered.pcm48000StereoBytes.size) {
            assertEquals("Non-zero byte in 1.5s silence tail at byte $bIdx", 0.toByte(), mastered.pcm48000StereoBytes[bIdx])
        }

        // Verify peak does not exceed -1.0 dBFS ceiling
        val shorts = ShortArray(mastered.pcm48000StereoBytes.size / 2)
        ByteBuffer.wrap(mastered.pcm48000StereoBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shorts)
        val maxAllowedShort = (SoftKneeLimiter.CEILING_LINEAR * 32767f).roundToInt() + 1
        var maxSample = 0
        for (s in shorts) {
            val a = abs(s.toInt())
            if (a > maxSample) maxSample = a
        }
        assertTrue("Mastered peak $maxSample exceeded -1.0 dBFS short limit $maxAllowedShort", maxSample <= maxAllowedShort)
        assertTrue("Mastered content should have audible energy", maxSample > 1000)

        // Verify streaming method produces identical bytes
        val baos = ByteArrayOutputStream()
        val streamSummary = AudioPcmStitcher.masterScenesTo48kStereoPcmStream(
            outputStream = baos,
            decodedPcmPerScene = listOf(scene1Pcm, scene2Pcm),
            localTimingsPerScene = listOf(emptyList(), emptyList()),
            narrationPerScene = scenes.map { it.tagalogNarration },
            scenes = scenes,
            style = AnimationStyle.DARK_SUSPENSE,
            sceneTransitionSwooshEnabled = false,
            darkAmbienceBedEnabled = true,
            voicePitchSemitones = -0.85f
        )
        assertEquals(summary.totalFrames, streamSummary.totalFrames)
        assertArrayEquals(mastered.pcm48000StereoBytes, baos.toByteArray())
    }

    @Test
    fun `scene transition swoosh and dark ambience bed toggles gate timeline events and ambience`() {
        val scenes = listOf(
            makeScene(sceneId = 1, tagalogNarration = "Scene one", sfxCues = listOf("DARK_AMBIENCE")),
            makeScene(sceneId = 2, tagalogNarration = "Scene two"),
            makeScene(sceneId = 3, tagalogNarration = "Scene three")
        )
        val starts = listOf(0.0, 2000.0, 4000.0)
        val ends = listOf(2000.0, 4000.0, 6000.0)

        val withoutSwoosh = SfxTimelineMixer.buildSfxTimeline(
            scenes = scenes,
            sceneStartMs = starts,
            sceneEndMs = ends,
            style = AnimationStyle.PAPER_DIORAMA,
            sceneTransitionSwooshEnabled = false
        )
        assertFalse(
            "WHOOSH_CUT must not fire when sceneTransitionSwooshEnabled=false",
            withoutSwoosh.any { it.cue == ProceduralSfxCue.WHOOSH_CUT }
        )

        val withSwoosh = SfxTimelineMixer.buildSfxTimeline(
            scenes = scenes,
            sceneStartMs = starts,
            sceneEndMs = ends,
            style = AnimationStyle.PAPER_DIORAMA,
            sceneTransitionSwooshEnabled = true
        )
        assertEquals(2, withSwoosh.count { it.cue == ProceduralSfxCue.WHOOSH_CUT })

        // Dark ambience toggle gates both ambience check and required SFX cue collection
        assertTrue(SfxTimelineMixer.shouldEnableDarkAmbience(scenes, AnimationStyle.DARK_SUSPENSE, darkAmbienceBedEnabled = true))
        assertFalse(SfxTimelineMixer.shouldEnableDarkAmbience(scenes, AnimationStyle.DARK_SUSPENSE, darkAmbienceBedEnabled = false))

        val cuesEnabled = SfxTimelineMixer.collectRequiredSfxCues(scenes, AnimationStyle.DARK_SUSPENSE, darkAmbienceBedEnabled = true)
        assertTrue("DARK_AMBIENCE" in cuesEnabled)

        val cuesDisabled = SfxTimelineMixer.collectRequiredSfxCues(
            scenes = listOf(makeScene(sceneId = 1, tagalogNarration = "Scene one in dilim")),
            style = AnimationStyle.DARK_SUSPENSE,
            darkAmbienceBedEnabled = false
        )
        assertFalse("DARK_AMBIENCE" in cuesDisabled)
    }

    @Test
    fun `scene boundary PCM buffers and tf_sfx clips remove DC offset and end smoothly at zero amplitude`() {
        val sr = 48000
        val fadeSamples = AudioDeClickProcessor.fadeSamplesForMs(sr, AudioDeClickProcessor.SCENE_DECLICK_FADE_MS)
        assertEquals(576, fadeSamples)
        assertEquals(720, AudioDeClickProcessor.fadeSamplesForMs(sr, AudioDeClickProcessor.MASTER_FADE_IN_MS))
        assertEquals(1200, AudioDeClickProcessor.fadeSamplesForMs(sr, AudioDeClickProcessor.MASTER_FADE_OUT_MS))

        // 1. Scene PCM buffer with large +0.35 DC offset and non-zero cosine wave endpoints
        val rawScene = FloatArray(sr / 2) { i ->
            (0.35 + 0.45 * kotlin.math.cos(2.0 * PI * 250.0 * i / sr.toDouble())).toFloat()
        }
        assertTrue("Pre-conditioned scene[0] should be non-zero", abs(rawScene.first()) > 0.5f)
        assertTrue("Pre-conditioned scene[last] should be non-zero", abs(rawScene.last()) > 0.5f)

        val conditioned = AudioDeClickProcessor.removeDcAndApplyCosineFades(rawScene, sampleRate = sr)
        assertTrue("Start sample must be at zero amplitude (< 1e-4)", abs(conditioned.first()) < 1e-4f)
        assertTrue("End sample must be at zero amplitude (< 1e-4)", abs(conditioned.last()) < 1e-4f)
        // Interior mean DC offset should be removed (near 0)
        val interiorMean = conditioned.slice(fadeSamples until conditioned.size - fadeSamples).average()
        assertTrue("DC offset should be removed in interior (mean=$interiorMean)", abs(interiorMean) < 1e-3)
        // Verify smooth ramp at fade edges (neighboring step delta at boundary is tiny)
        assertTrue(abs(conditioned[1] - conditioned[0]) < 1e-3f)
        assertTrue(abs(conditioned[conditioned.size - 1] - conditioned[conditioned.size - 2]) < 1e-3f)

        // 2. Triggered tf_sfx clips (PAPER_RUSTLE, ELECTRIC_HUM, SUB_BASS_IMPACT, DARK_AMBIENCE)
        val customWithDcBias = FloatArray(sr / 2) { i ->
            (0.40 + 0.30 * kotlin.math.cos(2.0 * PI * 330.0 * i / sr.toDouble())).toFloat()
        }
        val customMap = mapOf(
            "PAPER_RUSTLE" to customWithDcBias,
            "ELECTRIC_HUM" to customWithDcBias,
            "SUB_BASS_IMPACT" to customWithDcBias,
            "DARK_AMBIENCE" to customWithDcBias
        )
        for (tag in listOf("PAPER_RUSTLE", "ELECTRIC_HUM", "SUB_BASS_IMPACT")) {
            val resolvedCustom = SfxTimelineMixer.resolveNormalizedEventSamples(
                ev = ScheduledSfxEvent(timeSec = 0.0, cue = ProceduralSfxCue.SUB_BASS_IMPACT, cueTag = tag),
                sampleRate = sr,
                resolvedSfxPcmByTag = customMap
            )
            assertTrue("$tag custom start must be < 1e-4", abs(resolvedCustom.first()) < 1e-4f)
            assertTrue("$tag custom end must be < 1e-4", abs(resolvedCustom.last()) < 1e-4f)

            val resolvedSynth = SfxTimelineMixer.resolveNormalizedEventSamples(
                ev = ScheduledSfxEvent(timeSec = 0.0, cue = ProceduralSfxCue.SUB_BASS_IMPACT, cueTag = tag),
                sampleRate = sr,
                resolvedSfxPcmByTag = emptyMap()
            )
            assertTrue("$tag synth start must be < 1e-4", abs(resolvedSynth.first()) < 1e-4f)
            assertTrue("$tag synth end must be < 1e-4", abs(resolvedSynth.last()) < 1e-4f)
        }
        val ambienceCustom = SfxTimelineMixer.prepareDarkAmbienceLoop(sampleRate = sr, customAmbienceMono = customWithDcBias)
        assertTrue("DARK_AMBIENCE custom start must be < 1e-4", abs(ambienceCustom.first()) < 1e-4f)
        assertTrue("DARK_AMBIENCE custom end must be < 1e-4", abs(ambienceCustom.last()) < 1e-4f)
        val ambienceSynth = SfxTimelineMixer.prepareDarkAmbienceLoop(sampleRate = sr, customAmbienceMono = null)
        assertTrue("DARK_AMBIENCE synth start must be < 1e-4", abs(ambienceSynth.first()) < 1e-4f)
        assertTrue("DARK_AMBIENCE synth end must be < 1e-4", abs(ambienceSynth.last()) < 1e-4f)

        // 3. End-to-end 48k stereo mastering across two scenes with DC-biased non-zero cosine edges
        val biasedSceneBytes = ByteArray((AudioPcmStitcher.TARGET_SAMPLE_RATE * 0.5).roundToInt() * 2)
        val shortBuf = ByteBuffer.wrap(biasedSceneBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        for (i in 0 until biasedSceneBytes.size / 2) {
            val s = ((0.25 + 0.45 * kotlin.math.cos(2.0 * PI * 260.0 * i / AudioPcmStitcher.TARGET_SAMPLE_RATE.toDouble())) * 32767.0)
                .roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            shortBuf.put(i, s.toShort())
        }
        val scenes = listOf(
            makeScene(sceneId = 1, tagalogNarration = "Scene one.", sfxCues = listOf("PAPER_RUSTLE", "SUB_BASS_IMPACT")),
            makeScene(sceneId = 2, tagalogNarration = "Scene two.", sfxCues = listOf("ELECTRIC_HUM"))
        )
        val mastered = AudioPcmStitcher.masterScenesTo48kStereoPcm(
            decodedPcmPerScene = listOf(biasedSceneBytes, biasedSceneBytes),
            localTimingsPerScene = listOf(emptyList(), emptyList()),
            narrationPerScene = scenes.map { it.tagalogNarration },
            scenes = scenes,
            style = AnimationStyle.DARK_SUSPENSE,
            targetDurationMs = 1800.0, // adds breathing pause between Scene 1 and Scene 2
            resolvedSfxPcmByTag48k = customMap,
            sceneTransitionSwooshEnabled = false,
            darkAmbienceBedEnabled = true,
            voicePitchSemitones = -0.85f
        )

        val totalStereoFrames = mastered.summary.totalFrames.toInt()
        val contentFrames = mastered.summary.contentFrames.toInt()
        val stereoShorts = ShortArray(totalStereoFrames * 2)
        ByteBuffer.wrap(mastered.pcm48000StereoBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(stereoShorts)

        fun leftAt(frame: Int): Float = stereoShorts[frame * 2] / 32768f
        fun rightAt(frame: Int): Float = stereoShorts[frame * 2 + 1] / 32768f

        // Master start frame (15ms fade-in begins at exact 0)
        assertTrue("Master start L must be < 1e-4, got ${leftAt(0)}", abs(leftAt(0)) < 1e-4f)
        assertTrue("Master start R must be < 1e-4, got ${rightAt(0)}", abs(rightAt(0)) < 1e-4f)

        // Master end of content leading into 1.5s outro silence (25ms fade-out ends at exact 0)
        assertTrue("Content end L must be < 1e-4, got ${leftAt(contentFrames - 1)}", abs(leftAt(contentFrames - 1)) < 1e-4f)
        assertTrue("Content end R must be < 1e-4, got ${rightAt(contentFrames - 1)}", abs(rightAt(contentFrames - 1)) < 1e-4f)

        // End of 1.5s outro silence
        assertTrue("Outro silence end L must be < 1e-4", abs(leftAt(totalStereoFrames - 1)) < 1e-4f)
        assertTrue("Outro silence end R must be < 1e-4", abs(rightAt(totalStereoFrames - 1)) < 1e-4f)

        // Boundary between Scene 1 speech+pause and Scene 2 start without BGM/SFX (with breathing pause)
        val dryMastered = AudioPcmStitcher.masterScenesTo48kStereoPcm(
            decodedPcmPerScene = listOf(biasedSceneBytes, biasedSceneBytes),
            localTimingsPerScene = listOf(emptyList(), emptyList()),
            narrationPerScene = scenes.map { it.tagalogNarration },
            scenes = emptyList(),
            targetDurationMs = 2200.0,
            voicePitchSemitones = 0.0f
        )
        val dryShorts = ShortArray(dryMastered.summary.totalFrames.toInt() * 2)
        ByteBuffer.wrap(dryMastered.pcm48000StereoBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(dryShorts)
        val scene2StartFrame = ((dryMastered.sceneStartMs[1] / 1000.0) * sr).roundToInt()
        val scene2StartAmp = abs(dryShorts[scene2StartFrame * 2] / 32768f)
        val preBoundaryAmp = abs(dryShorts[(scene2StartFrame - 1) * 2] / 32768f)
        assertTrue("Scene 2 start boundary should be smooth near zero (< 1e-4), got $scene2StartAmp", scene2StartAmp < 1e-4f)
        assertTrue("Pre-Scene-2 silence boundary should be near zero (< 1e-4), got $preBoundaryAmp", preBoundaryAmp < 1e-4f)

        // Back-to-back scenes with zero breathing pause: verify no step discontinuity across scene boundary
        val backToBack = AudioPcmStitcher.masterScenesTo48kStereoPcm(
            decodedPcmPerScene = listOf(biasedSceneBytes, biasedSceneBytes),
            localTimingsPerScene = listOf(emptyList(), emptyList()),
            narrationPerScene = scenes.map { it.tagalogNarration },
            scenes = emptyList(),
            targetDurationMs = null,
            voicePitchSemitones = 0.0f
        )
        val btbShorts = ShortArray(backToBack.summary.totalFrames.toInt() * 2)
        ByteBuffer.wrap(backToBack.pcm48000StereoBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(btbShorts)
        val btbBoundaryFrame = ((backToBack.sceneStartMs[1] / 1000.0) * sr).roundToInt()
        val btbJump = abs(btbShorts[btbBoundaryFrame * 2] - btbShorts[(btbBoundaryFrame - 1) * 2]) / 32768f
        assertTrue("Back-to-back scene transition must have no step click (< 5e-3), got $btbJump", btbJump < 5e-3f)
    }

    @Test
    fun `tts release thump is trimmed and 45ms speech-end fade gates trailing spike before WSOLA pitch shift`() {
        val sr = 48000
        assertEquals(3120, AudioDeClickProcessor.fadeSamplesForMs(sr, AudioDeClickProcessor.TTS_RELEASE_TRIM_MS))
        assertEquals(1920, AudioDeClickProcessor.fadeSamplesForMs(sr, AudioDeClickProcessor.TTS_NATURAL_DECAY_HOLD_MS))
        assertEquals(2160, AudioDeClickProcessor.fadeSamplesForMs(sr, AudioDeClickProcessor.TTS_END_FADE_OUT_MS))

        // 1.0s buffer at 48 kHz:
        // - Active speech (0.0s .. 0.50s)
        // - Low-level natural decay (< 0.008) from 0.50s .. 0.55s
        // - Silent tail with a loud simulated TTS hardware/engine release spike (0.95) in final 65 ms
        val totalSamples = sr
        val speechEndIdx = (0.50 * sr).roundToInt() // 24000
        val rawTts = FloatArray(totalSamples) { i ->
            when {
                i < speechEndIdx -> (0.45 * sin(2.0 * PI * 220.0 * i / sr.toDouble())).toFloat()
                i < speechEndIdx + (0.03 * sr).roundToInt() -> 0.004f // below 0.008 threshold
                i in (totalSamples - 2500)..(totalSamples - 400) ->
                    (0.92 * sin(2.0 * PI * 45.0 * i / sr.toDouble())).toFloat() // engine release thump
                else -> 0.0f
            }
        }

        val cleaned = AudioDeClickProcessor.trimTtsReleaseThumpAndFade(rawTts, sampleRate = sr)
        assertEquals(totalSamples, cleaned.size)

        // Active speech before fade remains intact
        var maxSpeech = 0f
        for (i in 0 until speechEndIdx) {
            val a = abs(cleaned[i])
            if (a > maxSpeech) maxSpeech = a
        }
        assertTrue("Active speech must stay audible (max=$maxSpeech)", maxSpeech > 0.40f)

        // Last active sample (~speechEndIdx - 1) + 1920 decay + 2160 fade => zeroed by ~28080
        val tailStart = speechEndIdx + 1920 + 2160 + 32
        var maxTailAfterFade = 0f
        for (i in tailStart until totalSamples) {
            val a = abs(cleaned[i])
            if (a > maxTailAfterFade) maxTailAfterFade = a
        }
        assertTrue(
            "Trailing samples and 65ms release spike must be strictly gated to zero (< 1e-5), got $maxTailAfterFade",
            maxTailAfterFade < 1e-5f
        )

        // Short buffer (<= 300 ms) must not lose trailing 65 ms blindly, while still fading cleanly
        val shortLen = (0.25 * sr).roundToInt() // 250 ms
        val shortTts = FloatArray(shortLen) { i ->
            (0.40 * sin(2.0 * PI * 300.0 * i / sr.toDouble())).toFloat()
        }
        val cleanedShort = AudioDeClickProcessor.trimTtsReleaseThumpAndFade(shortTts, sampleRate = sr)
        assertTrue("Short buffer interior should stay intact", abs(cleanedShort[shortLen / 4]) > 0.25f)
        assertTrue("Short buffer end must fade to zero (< 1e-5)", abs(cleanedShort.last()) < 1e-5f)

        // End-to-end 44.1 kHz scene PCM with trailing 50 Hz release spike -> -0.85 st WSOLA + EQ master
        val sr44 = AudioPcmStitcher.TARGET_SAMPLE_RATE
        val sceneFrames44 = sr44 // 1.0 s
        val speechEnd44 = (0.50 * sr44).roundToInt()
        val spikeStart44 = sceneFrames44 - (0.055 * sr44).roundToInt()
        val sceneBytesWithThump = ByteArray(sceneFrames44 * 2)
        val sb = ByteBuffer.wrap(sceneBytesWithThump).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        for (i in 0 until sceneFrames44) {
            val f = when {
                i < speechEnd44 -> (0.45 * sin(2.0 * PI * 210.0 * i / sr44.toDouble())).toFloat()
                i >= spikeStart44 -> (0.88 * sin(2.0 * PI * 50.0 * i / sr44.toDouble())).toFloat()
                else -> 0.0f
            }
            val pcm16 = (f * 32767f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            sb.put(i, pcm16.toShort())
        }

        val mastered = AudioPcmStitcher.masterScenesTo48kStereoPcm(
            decodedPcmPerScene = listOf(sceneBytesWithThump),
            localTimingsPerScene = listOf(emptyList()),
            narrationPerScene = listOf("Narration with engine thump."),
            scenes = emptyList(),
            voicePitchSemitones = -0.85f
        )
        val contentFrames = mastered.summary.contentFrames.toInt()
        val outShorts = ShortArray(mastered.summary.totalFrames.toInt() * 2)
        ByteBuffer.wrap(mastered.pcm48000StereoBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(outShorts)

        // Check final 150 ms of mastered speech content (where the 55 ms spike used to sit)
        val checkStart = (contentFrames - (0.15 * sr).roundToInt()).coerceAtLeast(0)
        var maxSpikeLeak = 0f
        for (f in checkStart until contentFrames) {
            val ampL = abs(outShorts[f * 2] / 32768f)
            val ampR = abs(outShorts[f * 2 + 1] / 32768f)
            maxSpikeLeak = maxOf(maxSpikeLeak, ampL, ampR)
        }
        assertTrue(
            "Simulated TTS release thump must not survive into WSOLA/EQ mastered tail (< 1e-4), got $maxSpikeLeak",
            maxSpikeLeak < 1e-4f
        )
    }

    @Test
    fun `inter-scene bgm ducking holds across 300ms gap, 45Hz bus hpf strips sub-bass, and sfx uses 35ms fades`() {
        val sr = 48000

        // 1. Verify 35 ms (1680 samples @ 48 kHz) SFX de-click fade constant & 750ms/1200ms ducking defaults
        assertEquals(35.0, AudioDeClickProcessor.SFX_DECLICK_FADE_MS, 1e-6)
        assertEquals(1680, AudioDeClickProcessor.fadeSamplesForMs(sr, AudioDeClickProcessor.SFX_DECLICK_FADE_MS))
        assertEquals(750.0, RmsAutoDucker.DEFAULT_RELEASE_MS, 1e-6)
        assertEquals(1200.0, RmsAutoDucker.DEFAULT_HOLD_MS, 1e-6)

        // 2. BGM RMS ducking hold across a 300ms silent inter-scene gap (zero pumping surge)
        val ducker = RmsAutoDucker(sampleRate = sr)
        val speech = generateMonoSineFloat(1000.0, 0.25, sr, amp = 0.25f)
        var duckedGain = 0f
        for (s in speech) {
            duckedGain = ducker.stepAndComputeBgmGain(s)
        }
        assertEquals(AudioPcmStitcher.BGM_DUCKED_LEVEL, duckedGain, 0.015f)

        // Feed 300 ms silence (14,400 samples): gain must stay held near BGM_DUCKED_LEVEL without pumping up
        var maxGainDuring300msGap = 0f
        repeat((0.30 * sr).roundToInt()) {
            val g = ducker.stepAndComputeBgmGain(0f)
            if (g > maxGainDuring300msGap) maxGainDuring300msGap = g
        }
        assertTrue(
            "BGM gain must NOT surge during 300ms inter-scene gap (max=$maxGainDuring300msGap vs ducked=${AudioPcmStitcher.BGM_DUCKED_LEVEL})",
            maxGainDuring300msGap <= AudioPcmStitcher.BGM_DUCKED_LEVEL + 0.015f
        )

        // Feed another 2.8 seconds of silence (> 1.2s hold + 750ms release): gain recovers smoothly toward pause level
        var recoveredGain = maxGainDuring300msGap
        repeat((2.8 * sr).roundToInt()) {
            recoveredGain = ducker.stepAndComputeBgmGain(0f)
        }
        assertTrue(
            "BGM gain should recover cleanly after >1.2s outro silence (got $recoveredGain)",
            recoveredGain > AudioPcmStitcher.BGM_PAUSE_LEVEL - 0.04f
        )

        // 3. 2nd-order 45 Hz Butterworth (Q = 0.707) high-pass filter on SFX + BGM bus
        val busHpf = StereoBusHighPassFilter(sampleRate = sr, cutoffHz = 45.0, q = BiquadFilter.BUTTERWORTH_Q)
        assertEquals(-3.01, busHpf.left.magnitudeResponseDb(45.0, sr), 0.05)
        assertTrue("15 Hz sub-bass should be attenuated > 18 dB", busHpf.left.magnitudeResponseDb(15.0, sr) < -18.0)
        assertEquals(0.0, busHpf.left.magnitudeResponseDb(200.0, sr), 0.1)

        val sub15L = generateMonoSineFloat(15.0, 0.6, sr, amp = 0.5f)
        val sub15R = generateMonoSineFloat(15.0, 0.6, sr, amp = 0.5f)
        val subBefore = rms(sub15L, 9600, sub15L.size)
        busHpf.processInPlace(sub15L, sub15R)
        val subAfter = rms(sub15L, 9600, sub15L.size)
        assertTrue("15 Hz sub-bass thump RMS must drop steeply ($subAfter vs $subBefore)", subAfter < subBefore * 0.15)

        // 4. End-to-end 48 kHz master strips 18 Hz infrasonic custom BGM thump while passing 200 Hz BGM cleanly
        val sr44 = AudioPcmStitcher.TARGET_SAMPLE_RATE
        val sub18BgmBytes = generateMono44100Pcm16(18.0, 1.5, amp = 0.8f)
        val pass200BgmBytes = generateMono44100Pcm16(200.0, 1.5, amp = 0.8f)
        val silentVoiceScene = ByteArray((1.5 * sr44).roundToInt() * 2)
        val scenes = listOf(makeScene(1, "Tahimik."))
        val masteredSub18 = AudioPcmStitcher.masterScenesTo48kStereoPcm(
            decodedPcmPerScene = listOf(silentVoiceScene),
            localTimingsPerScene = listOf(emptyList()),
            narrationPerScene = scenes.map { it.tagalogNarration },
            scenes = scenes,
            style = AnimationStyle.PAPER_DIORAMA,
            customBgmPcm44100Mono = sub18BgmBytes,
            darkAmbienceBedEnabled = false
        )
        val masteredPass200 = AudioPcmStitcher.masterScenesTo48kStereoPcm(
            decodedPcmPerScene = listOf(silentVoiceScene),
            localTimingsPerScene = listOf(emptyList()),
            narrationPerScene = scenes.map { it.tagalogNarration },
            scenes = scenes,
            style = AnimationStyle.PAPER_DIORAMA,
            customBgmPcm44100Mono = pass200BgmBytes,
            darkAmbienceBedEnabled = false
        )
        fun extractLeft(mastered: com.example.tts.MasteredStereoAudioTimeline): FloatArray {
            val outShorts = ShortArray(mastered.summary.contentFrames.toInt() * 2)
            ByteBuffer.wrap(mastered.pcm48000StereoBytes, 0, outShorts.size * 2)
                .order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(outShorts)
            return FloatArray(mastered.summary.contentFrames.toInt()) { i -> outShorts[i * 2] / 32768f }
        }
        val subLeft = extractLeft(masteredSub18)
        val passLeft = extractLeft(masteredPass200)
        // Measure 0.80s..1.15s (after opening 0.20s SUB_BASS_IMPACT finishes at 0.68s and before end fade)
        val sub18Rms = rms(subLeft, (0.80 * sr).toInt(), (1.15 * sr).toInt())
        val pass200Rms = rms(passLeft, (0.80 * sr).toInt(), (1.15 * sr).toInt())
        assertTrue(
            "45 Hz bus HPF must attenuate 18 Hz BGM far below 200 Hz BGM ($sub18Rms vs $pass200Rms)",
            sub18Rms < pass200Rms * 0.25 && sub18Rms < 0.04
        )
    }

    @Test
    fun `sub_bass_impact is capped at -12 dB headroom without pumping speech onset`() {
        val sr = 48000
        assertEquals(-12.0, SfxTimelineMixer.SUB_BASS_IMPACT_GAIN_DB, 1e-6)
        assertTrue(
            "SUB_BASS_IMPACT_TARGET_PEAK (${SfxTimelineMixer.SUB_BASS_IMPACT_TARGET_PEAK}) should be <= -12 dBFS (~0.2512)",
            SfxTimelineMixer.SUB_BASS_IMPACT_TARGET_PEAK < 0.252f && SfxTimelineMixer.SUB_BASS_IMPACT_TARGET_PEAK > 0.250f
        )

        val customFullScale = generateMonoSineFloat(60.0, 0.4, sr, amp = 0.98f)
        val customMap = mapOf(
            "SUB_BASS_IMPACT" to customFullScale,
            "ELECTRIC_HUM" to customFullScale
        )

        fun peakAbs(samples: FloatArray): Float {
            var maxA = 0f
            for (s in samples) {
                val a = abs(s)
                if (a > maxA) maxA = a
            }
            return maxA
        }

        val synthSub = SfxTimelineMixer.resolveNormalizedEventSamples(
            ev = ScheduledSfxEvent(timeSec = 0.0, cue = ProceduralSfxCue.SUB_BASS_IMPACT, cueTag = "SUB_BASS_IMPACT"),
            sampleRate = sr,
            resolvedSfxPcmByTag = emptyMap()
        )
        val customSub = SfxTimelineMixer.resolveNormalizedEventSamples(
            ev = ScheduledSfxEvent(timeSec = 0.0, cue = ProceduralSfxCue.SUB_BASS_IMPACT, cueTag = "SUB_BASS_IMPACT"),
            sampleRate = sr,
            resolvedSfxPcmByTag = customMap
        )
        val customHum = SfxTimelineMixer.resolveNormalizedEventSamples(
            ev = ScheduledSfxEvent(timeSec = 0.0, cue = ProceduralSfxCue.ELECTRIC_HUM, cueTag = "ELECTRIC_HUM"),
            sampleRate = sr,
            resolvedSfxPcmByTag = customMap
        )

        assertTrue(
            "Procedural SUB_BASS_IMPACT peak (${peakAbs(synthSub)}) must be capped <= -12 dB",
            peakAbs(synthSub) <= SfxTimelineMixer.SUB_BASS_IMPACT_TARGET_PEAK + 1e-5f
        )
        assertTrue(
            "Custom SUB_BASS_IMPACT peak (${peakAbs(customSub)}) must be capped <= -12 dB",
            peakAbs(customSub) <= SfxTimelineMixer.SUB_BASS_IMPACT_TARGET_PEAK + 1e-5f
        )
        assertEquals(
            "Non-sub-bass SFX retains -11 dB scene peak",
            SfxTimelineMixer.SCENE_SFX_TARGET_PEAK,
            peakAbs(customHum),
            1e-4f
        )

        // End-to-end mix with active speech + SUB_BASS_IMPACT at 0.20s stays cleanly under -1.0 dBFS limiter ceiling
        val sceneBytes = generateMono44100Pcm16(320.0, 0.8, amp = 0.50f)
        val scenes = listOf(makeScene(1, "Malakas na impact.", sfxCues = listOf("SUB_BASS_IMPACT")))
        val mastered = AudioPcmStitcher.masterScenesTo48kStereoPcm(
            decodedPcmPerScene = listOf(sceneBytes),
            localTimingsPerScene = listOf(emptyList()),
            narrationPerScene = scenes.map { it.tagalogNarration },
            scenes = scenes,
            style = AnimationStyle.DARK_SUSPENSE,
            resolvedSfxPcmByTag48k = customMap,
            darkAmbienceBedEnabled = false,
            voicePitchSemitones = 0.0f
        )
        val outShorts = ShortArray(mastered.summary.contentFrames.toInt() * 2)
        ByteBuffer.wrap(mastered.pcm48000StereoBytes, 0, outShorts.size * 2)
            .order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(outShorts)
        var maxOut = 0f
        for (s in outShorts) {
            val a = abs(s / 32768f)
            if (a > maxOut) maxOut = a
        }
        assertTrue(
            "Mixed speech + capped SUB_BASS_IMPACT peak ($maxOut) must stay <= -1.0 dBFS ceiling",
            maxOut <= SoftKneeLimiter.CEILING_LINEAR + 1e-4f
        )
    }

    @Test
    fun `12-scene sample-accurate boundary alignment prevents cumulative drift on padding and trimming`() {
        val sr = 48000
        val targetDurationsSec = listOf(
            1.137, 0.843, 1.251, 0.729,
            1.083, 0.917, 1.333, 0.667,
            1.191, 0.809, 1.042, 0.958
        )
        // Each scene's raw TTS is 1.0s: scenes >1.0s must be padded, scenes <1.0s must be trimmed smoothly
        val oneSecSceneBytes = generateMono44100Pcm16(260.0, 1.0, amp = 0.45f)
        val scenes = targetDurationsSec.indices.map { idx ->
            makeScene(idx + 1, "Eksena ${idx + 1} sa labindalawang bahagi.")
        }

        val mastered = AudioPcmStitcher.masterScenesTo48kStereoPcm(
            decodedPcmPerScene = List(12) { oneSecSceneBytes },
            localTimingsPerScene = List(12) { emptyList() },
            narrationPerScene = scenes.map { it.tagalogNarration },
            scenes = emptyList(),
            voicePitchSemitones = 0.0f,
            targetSceneDurationsSec = targetDurationsSec
        )

        val summary = mastered.summary
        assertEquals(12, summary.sceneStartMs.size)
        assertEquals(12, summary.sceneEndMs.size)

        var expectedCumulativeFrames = 0L
        for (i in targetDurationsSec.indices) {
            val expectedSceneFrames = Math.round(targetDurationsSec[i] * sr.toDouble())
            val actualStartFrame = Math.round((summary.sceneStartMs[i] / 1000.0) * sr.toDouble())
            val actualEndFrame = Math.round((summary.sceneEndMs[i] / 1000.0) * sr.toDouble())

            assertEquals("Scene ${i + 1} start frame drifted", expectedCumulativeFrames, actualStartFrame)
            assertEquals(
                "Scene ${i + 1} duration frames mismatch",
                expectedSceneFrames,
                actualEndFrame - actualStartFrame
            )
            expectedCumulativeFrames += expectedSceneFrames
        }

        assertEquals(expectedCumulativeFrames, summary.contentFrames)
        assertEquals(expectedCumulativeFrames + 72_000L, summary.totalFrames)

        // Trimmed buffer fades cleanly down to zero with no step click
        val longFloat = generateMonoSineFloat(250.0, 1.2, sr, amp = 0.5f)
        val trimmed = AudioPcmStitcher.alignSceneSamplesToExactDurationFrames(
            samples = longFloat,
            sceneDurationSec = 0.729,
            sampleRate = sr
        )
        assertEquals(Math.round(0.729 * sr).toInt(), trimmed.size)
        assertTrue("Trimmed scene tail must end near zero (< 1e-4)", abs(trimmed.last()) < 1e-4f)

        // Padded buffer expands to exact target frame count with digital silence padding
        val padded = AudioPcmStitcher.alignSceneSamplesToExactDurationFrames(
            samples = longFloat,
            sceneDurationSec = 1.413,
            sampleRate = sr
        )
        assertEquals(Math.round(1.413 * sr).toInt(), padded.size)
        assertEquals(0.0f, padded.last(), 1e-6f)
    }

    @Test
    fun `bgmSourceMode NONE produces zero BGM energy and isolates single active BGM source`() {
        val sr = 48000
        val sr44 = AudioPcmStitcher.TARGET_SAMPLE_RATE
        val silentVoice = ByteArray(sr44 * 2) // 1.0s digital silence
        val horrorScenes = listOf(
            makeScene(1, "Malalim na dilim at takot.", sfxCues = listOf("DARK_AMBIENCE")),
            makeScene(2, "Walang tunog.")
        )
        val customBgmBytes = generateMono44100Pcm16(220.0, 2.0, amp = 0.7f)

        // 1. BgmSourceMode.NONE must produce strictly zero audio even with DARK_SUSPENSE + DARK_AMBIENCE cue + customBgmBytes
        val noneMastered = AudioPcmStitcher.masterScenesTo48kStereoPcm(
            decodedPcmPerScene = listOf(silentVoice, silentVoice),
            localTimingsPerScene = listOf(emptyList(), emptyList()),
            narrationPerScene = horrorScenes.map { it.tagalogNarration },
            scenes = emptyList(), // isolate BGM layer check (no opening procedural SFX)
            style = AnimationStyle.DARK_SUSPENSE,
            customBgmPcm44100Mono = customBgmBytes,
            voicePitchSemitones = 0.0f,
            bgmSourceMode = BgmSourceMode.NONE
        )
        val noneShorts = ShortArray(noneMastered.summary.totalFrames.toInt() * 2)
        ByteBuffer.wrap(noneMastered.pcm48000StereoBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(noneShorts)
        var maxNoneSample = 0
        for (s in noneShorts) {
            val a = abs(s.toInt())
            if (a > maxNoneSample) maxNoneSample = a
        }
        assertEquals("BgmSourceMode.NONE must produce 0.0f BGM gain (all zero samples)", 0, maxNoneSample)

        // 2. collectRequiredSfxCues respects BgmSourceMode (only DARK_HORROR_DRONE requests DARK_AMBIENCE)
        assertFalse(
            "NONE must not collect DARK_AMBIENCE cue",
            "DARK_AMBIENCE" in SfxTimelineMixer.collectRequiredSfxCues(
                horrorScenes, AnimationStyle.DARK_SUSPENSE, bgmSourceMode = BgmSourceMode.NONE
            )
        )
        assertFalse(
            "AMBIENT_LOFI_SYNTH must not collect DARK_AMBIENCE cue",
            "DARK_AMBIENCE" in SfxTimelineMixer.collectRequiredSfxCues(
                horrorScenes, AnimationStyle.DARK_SUSPENSE, bgmSourceMode = BgmSourceMode.AMBIENT_LOFI_SYNTH
            )
        )
        assertFalse(
            "CUSTOM_AUDIO must not collect DARK_AMBIENCE cue",
            "DARK_AMBIENCE" in SfxTimelineMixer.collectRequiredSfxCues(
                horrorScenes, AnimationStyle.DARK_SUSPENSE, bgmSourceMode = BgmSourceMode.CUSTOM_AUDIO
            )
        )
        assertTrue(
            "DARK_HORROR_DRONE must collect DARK_AMBIENCE cue even on PAPER_DIORAMA",
            "DARK_AMBIENCE" in SfxTimelineMixer.collectRequiredSfxCues(
                listOf(makeScene(1, "Normal text.")), AnimationStyle.PAPER_DIORAMA, bgmSourceMode = BgmSourceMode.DARK_HORROR_DRONE
            )
        )

        // 3. Single active source verification: AMBIENT_LOFI_SYNTH ignores customBgmBytes when selected
        val lofiMastered = AudioPcmStitcher.masterScenesTo48kStereoPcm(
            decodedPcmPerScene = listOf(silentVoice),
            localTimingsPerScene = listOf(emptyList()),
            narrationPerScene = listOf("Silent."),
            scenes = emptyList(),
            style = AnimationStyle.DARK_SUSPENSE,
            customBgmPcm44100Mono = customBgmBytes,
            voicePitchSemitones = 0.0f,
            bgmSourceMode = BgmSourceMode.AMBIENT_LOFI_SYNTH
        )
        val lofiWithoutCustom = AudioPcmStitcher.masterScenesTo48kStereoPcm(
            decodedPcmPerScene = listOf(silentVoice),
            localTimingsPerScene = listOf(emptyList()),
            narrationPerScene = listOf("Silent."),
            scenes = emptyList(),
            style = AnimationStyle.DARK_SUSPENSE,
            customBgmPcm44100Mono = null,
            voicePitchSemitones = 0.0f,
            bgmSourceMode = BgmSourceMode.AMBIENT_LOFI_SYNTH
        )
        assertArrayEquals(
            "AMBIENT_LOFI_SYNTH must not mix custom BGM concurrently",
            lofiWithoutCustom.pcm48000StereoBytes,
            lofiMastered.pcm48000StereoBytes
        )
    }

    @Test
    fun `continuous BGM maintains phase continuity across scene cuts without resetting at cut timestamps`() {
        val sr = 48000
        val sr44 = AudioPcmStitcher.TARGET_SAMPLE_RATE
        // Use a cut timestamp of 1.00125s (= 48,060 frames @ 48kHz).
        // A 200 Hz sine wave has period 240 frames, so frame 48,060 is 1/4 cycle (sin = +1.0, derivative = 0),
        // whereas resetting to sample 0 at the scene cut would jump abruptly back to sin(0) = 0.0!
        val scene1DurSec = 1.00125
        val scene2DurSec = 1.00125
        val cutFrame = Math.round(scene1DurSec * sr).toInt() // 48,060

        val silentScene = ByteArray((1.1 * sr44).roundToInt() * 2)
        val continuous200HzBgm = generateMono44100Pcm16(200.0, 2.5, amp = 0.8f)

        val multiSceneCustom = AudioPcmStitcher.masterScenesTo48kStereoPcm(
            decodedPcmPerScene = listOf(silentScene, silentScene),
            localTimingsPerScene = listOf(emptyList(), emptyList()),
            narrationPerScene = listOf("Scene 1.", "Scene 2."),
            scenes = emptyList(),
            customBgmPcm44100Mono = continuous200HzBgm,
            voicePitchSemitones = 0.0f,
            targetSceneDurationsSec = listOf(scene1DurSec, scene2DurSec),
            bgmSourceMode = BgmSourceMode.CUSTOM_AUDIO
        )
        val singleSpanCustom = AudioPcmStitcher.masterScenesTo48kStereoPcm(
            decodedPcmPerScene = listOf(ByteArray((2.2 * sr44).roundToInt() * 2)),
            localTimingsPerScene = listOf(emptyList()),
            narrationPerScene = listOf("Single continuous."),
            scenes = emptyList(),
            customBgmPcm44100Mono = continuous200HzBgm,
            voicePitchSemitones = 0.0f,
            targetSceneDurationsSec = listOf(scene1DurSec + scene2DurSec),
            bgmSourceMode = BgmSourceMode.CUSTOM_AUDIO
        )
        // Multi-scene output must be bit-identical to single continuous span across the scene cut!
        assertArrayEquals(
            "Custom BGM across scene cut must be bit-identical to continuous single-span timeline",
            singleSpanCustom.pcm48000StereoBytes,
            multiSceneCustom.pcm48000StereoBytes
        )

        fun extractLeft(mastered: com.example.tts.MasteredStereoAudioTimeline): FloatArray {
            val outShorts = ShortArray(mastered.summary.contentFrames.toInt() * 2)
            ByteBuffer.wrap(mastered.pcm48000StereoBytes, 0, outShorts.size * 2)
                .order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(outShorts)
            return FloatArray(mastered.summary.contentFrames.toInt()) { i -> outShorts[i * 2] / 32768f }
        }

        val customLeft = extractLeft(multiSceneCustom)
        val cutDeltaCustom = abs(customLeft[cutFrame] - customLeft[cutFrame - 1])
        assertTrue(
            "Custom BGM across scene cut frame $cutFrame must have smooth sample delta (< 0.01), got $cutDeltaCustom",
            cutDeltaCustom < 0.01f
        )

        // Verify built-in Ambient Lo-Fi Synth and Dark Horror Drone are also bit-identical across scene cuts
        // (and smooth across both the scene cut and the 2.857s 84 BPM bar chord transition)
        for (mode in listOf(BgmSourceMode.AMBIENT_LOFI_SYNTH, BgmSourceMode.DARK_HORROR_DRONE)) {
            val multi = AudioPcmStitcher.masterScenesTo48kStereoPcm(
                decodedPcmPerScene = listOf(silentScene, silentScene, silentScene),
                localTimingsPerScene = listOf(emptyList(), emptyList(), emptyList()),
                narrationPerScene = listOf("S1", "S2", "S3"),
                scenes = emptyList(),
                voicePitchSemitones = 0.0f,
                targetSceneDurationsSec = listOf(1.00125, 1.950, 1.050),
                bgmSourceMode = mode
            )
            val single = AudioPcmStitcher.masterScenesTo48kStereoPcm(
                decodedPcmPerScene = listOf(ByteArray((4.2 * sr44).roundToInt() * 2)),
                localTimingsPerScene = listOf(emptyList()),
                narrationPerScene = listOf("All"),
                scenes = emptyList(),
                voicePitchSemitones = 0.0f,
                targetSceneDurationsSec = listOf(1.00125 + 1.950 + 1.050),
                bgmSourceMode = mode
            )
            assertArrayEquals(
                "$mode across scene cuts must match single continuous timeline identically",
                single.pcm48000StereoBytes,
                multi.pcm48000StereoBytes
            )
            val left = extractLeft(multi)
            val maxCutDelta = maxOf(
                abs(left[cutFrame] - left[cutFrame - 1]),
                abs(left[Math.round(2.95125 * sr).toInt()] - left[Math.round(2.95125 * sr).toInt() - 1])
            )
            assertTrue("$mode cut transition must have zero waveform jump (< 0.015), got $maxCutDelta", maxCutDelta < 0.015f)
            assertTrue("$mode must have audible BGM energy", rms(left, sr, sr * 2) > 0.005)
        }
    }

    @Test
    fun `buildSfxTimeline with alwaysTriggerSceneBoundarySfx false and no callouts emits zero POP_CALLOUT and one opening SUB_BASS_IMPACT`() {
        val scenes = listOf(
            makeScene(sceneId = 1, tagalogNarration = "Unang eksena sa dokumentaryo."),
            makeScene(sceneId = 2, tagalogNarration = "Pangalawang eksena nang walang callout."),
            makeScene(sceneId = 3, tagalogNarration = "Pangatlong eksena sa dilim.")
        )
        val starts = listOf(0.0, 2450.0, 5100.0)
        val ends = listOf(2450.0, 5100.0, 7800.0)

        val timeline = SfxTimelineMixer.buildSfxTimeline(
            scenes = scenes,
            sceneStartMs = starts,
            sceneEndMs = ends,
            style = AnimationStyle.DARK_SUSPENSE,
            alwaysTriggerSceneBoundarySfx = false,
            sceneTransitionSwooshEnabled = false
        )

        assertEquals(
            "Expected zero POP_CALLOUT events when alwaysTriggerSceneBoundarySfx=false and scenes have no callouts",
            0,
            timeline.count { it.cue == ProceduralSfxCue.POP_CALLOUT }
        )
        val subImpacts = timeline.filter { it.cue == ProceduralSfxCue.SUB_BASS_IMPACT }
        assertTrue(
            "Expected at most one opening SUB_BASS_IMPACT event, got ${subImpacts.size}",
            subImpacts.size <= 1
        )
        assertEquals(1, subImpacts.size)
        assertEquals(0.20, subImpacts.first().timeSec, 1e-6)
    }
}
