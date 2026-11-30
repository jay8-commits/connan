package com.example.tts

import com.example.model.AnimationStyle
import com.example.model.AudioMasteringPresets
import com.example.model.BgmSourceMode
import com.example.model.SceneScript
import com.example.model.WordTiming
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

data class MasteredStereoAudioSummary(
    val sampleRate: Int = AudioPcmStitcher.MASTER_SAMPLE_RATE,
    val channels: Int = AudioPcmStitcher.MASTER_CHANNELS,
    val contentFrames: Long,
    val silenceTailFrames: Int,
    val totalFrames: Long,
    val contentDurationMs: Double,
    val totalDurationMs: Double,
    val sceneStartMs: List<Double>,
    val sceneEndMs: List<Double>,
    val sceneWordTimings: List<List<WordTiming>>
)

data class MasteredStereoAudioTimeline(
    val pcm48000StereoBytes: ByteArray,
    val summary: MasteredStereoAudioSummary
) {
    val totalDurationMs: Double get() = summary.totalDurationMs
    val contentDurationMs: Double get() = summary.contentDurationMs
    val silenceTailFrames: Int get() = summary.silenceTailFrames
    val sceneStartMs: List<Double> get() = summary.sceneStartMs
    val sceneEndMs: List<Double> get() = summary.sceneEndMs
    val sceneWordTimings: List<List<WordTiming>> get() = summary.sceneWordTimings
}

/**
 * Streaming 48 kHz 16-bit stereo PCM mastering engine:
 *  1) Duration-preserving WSOLA pitch shift ([SonicPitchShifter]) per scene
 *  2) Stateful 2nd-order Butterworth 80 Hz HPF + 3 kHz (+2.5 dB) Biquad vocal EQ
 *  3) RMS auto-ducking ([RmsAutoDucker]) for custom BGM or lo-fi bed + optional -26 dBFS dark ambience
 *  4) Optional scene transition swooshes + contextual/CC0 SFX cues at 48 kHz
 *  5) -1.0 dBFS stereo-linked soft-knee brickwall limiter ([SoftKneeLimiter])
 *  6) Exact 1.5s (72,000 stereo frames) digital silence tail
 */
internal object Audio48kStereoMaster {

    private const val BLOCK_FRAMES = 4096

    private data class ResampledSceneBuffer(
        val speechSamples48k: FloatArray,
        val trailingSilenceFrames: Int,
        val speechDurationMs: Double,
        val actualTrailingSilenceMs: Double
    )

    private data class ScheduledSfx48kSpan(
        val startFrame: Long,
        val samples: FloatArray
    ) {
        val endFrame: Long get() = startFrame + samples.size.toLong()
    }

    fun masterToBytes(
        decodedPcmPerScene: List<ByteArray>,
        localTimingsPerScene: List<List<WordTiming>>,
        narrationPerScene: List<String>,
        scenes: List<SceneScript> = emptyList(),
        style: AnimationStyle = AnimationStyle.PAPER_DIORAMA,
        customBgmPcm44100Mono: ByteArray? = null,
        targetDurationMs: Double? = null,
        alwaysTriggerSceneBoundarySfx: Boolean = false,
        loopTailPaddingMs: Double = 0.0,
        resolvedSfxPcmByTag48k: Map<String, FloatArray> = emptyMap(),
        sceneTransitionSwooshEnabled: Boolean = AudioMasteringPresets.HORROR_DOCU_NOIR_SWOOSH_ENABLED,
        darkAmbienceBedEnabled: Boolean = AudioMasteringPresets.HORROR_DOCU_NOIR_DARK_AMBIENCE_ENABLED,
        voicePitchSemitones: Float = AudioMasteringPresets.HORROR_DOCU_NOIR_PITCH_SEMITONES,
        silenceTailMs: Double = AudioPcmStitcher.MASTER_SILENCE_TAIL_MS,
        targetSceneDurationsSec: List<Double>? = null,
        bgmSourceMode: BgmSourceMode? = null
    ): MasteredStereoAudioTimeline {
        val baos = ByteArrayOutputStream()
        val summary = masterToStream(
            outputStream = baos,
            decodedPcmPerScene = decodedPcmPerScene,
            localTimingsPerScene = localTimingsPerScene,
            narrationPerScene = narrationPerScene,
            scenes = scenes,
            style = style,
            customBgmPcm44100Mono = customBgmPcm44100Mono,
            targetDurationMs = targetDurationMs,
            alwaysTriggerSceneBoundarySfx = alwaysTriggerSceneBoundarySfx,
            loopTailPaddingMs = loopTailPaddingMs,
            resolvedSfxPcmByTag48k = resolvedSfxPcmByTag48k,
            sceneTransitionSwooshEnabled = sceneTransitionSwooshEnabled,
            darkAmbienceBedEnabled = darkAmbienceBedEnabled,
            voicePitchSemitones = voicePitchSemitones,
            silenceTailMs = silenceTailMs,
            targetSceneDurationsSec = targetSceneDurationsSec,
            bgmSourceMode = bgmSourceMode
        )
        return MasteredStereoAudioTimeline(
            pcm48000StereoBytes = baos.toByteArray(),
            summary = summary
        )
    }

    fun masterToStream(
        outputStream: OutputStream,
        decodedPcmPerScene: List<ByteArray>,
        localTimingsPerScene: List<List<WordTiming>>,
        narrationPerScene: List<String>,
        scenes: List<SceneScript> = emptyList(),
        style: AnimationStyle = AnimationStyle.PAPER_DIORAMA,
        customBgmPcm44100Mono: ByteArray? = null,
        targetDurationMs: Double? = null,
        alwaysTriggerSceneBoundarySfx: Boolean = false,
        loopTailPaddingMs: Double = 0.0,
        resolvedSfxPcmByTag48k: Map<String, FloatArray> = emptyMap(),
        sceneTransitionSwooshEnabled: Boolean = AudioMasteringPresets.HORROR_DOCU_NOIR_SWOOSH_ENABLED,
        darkAmbienceBedEnabled: Boolean = AudioMasteringPresets.HORROR_DOCU_NOIR_DARK_AMBIENCE_ENABLED,
        voicePitchSemitones: Float = AudioMasteringPresets.HORROR_DOCU_NOIR_PITCH_SEMITONES,
        silenceTailMs: Double = AudioPcmStitcher.MASTER_SILENCE_TAIL_MS,
        targetSceneDurationsSec: List<Double>? = null,
        bgmSourceMode: BgmSourceMode? = null
    ): MasteredStereoAudioSummary {
        val sampleRate = AudioPcmStitcher.MASTER_SAMPLE_RATE
        val channels = AudioPcmStitcher.MASTER_CHANNELS

        // 1. Compute breathing pauses based on speech durations
        val rawSpeechDurationsMs = decodedPcmPerScene.map { pcm ->
            (pcm.size / 2.0 / AudioPcmStitcher.TARGET_SAMPLE_RATE.toDouble()) * 1000.0
        }
        val pausePlan = AudioPcmStitcher.computeBreathingPauses(
            sceneCount = decodedPcmPerScene.size,
            totalSpeechMs = rawSpeechDurationsMs.sum(),
            targetDurationMs = targetDurationMs
        )

        // 2. Resample each scene's 44.1k mono PCM -> 48k mono float + duration-preserving WSOLA pitch shift
        val clampedPitch = voicePitchSemitones.coerceIn(
            AudioMasteringPresets.MIN_VOICE_PITCH_SEMITONES,
            AudioMasteringPresets.MAX_VOICE_PITCH_SEMITONES
        )
        val sceneBuffers = ArrayList<ResampledSceneBuffer>(decodedPcmPerScene.size)
        val starts = ArrayList<Double>(decodedPcmPerScene.size)
        val ends = ArrayList<Double>(decodedPcmPerScene.size)
        val globalTimings = ArrayList<List<WordTiming>>(decodedPcmPerScene.size)

        var cumulativeFrames = 0L
        var cumulativeOffsetMs = 0.0
        var contentFrames = 0L

        for (i in decodedPcmPerScene.indices) {
            val rawPcmBytes = decodedPcmPerScene[i]
            val mono48k = pcm44100MonoBytesToFloat48k(rawPcmBytes)
            AudioDeClickProcessor.trimTtsReleaseThumpAndFadeInPlace(
                samples = mono48k,
                sampleRate = sampleRate
            )
            val pitchShiftedRaw = SonicPitchShifter.shiftPitchMono(
                samples = mono48k,
                sampleRate = sampleRate,
                semitones = clampedPitch
            )
            val declickSamples = AudioDeClickProcessor.fadeSamplesForMs(
                sampleRate = sampleRate,
                durationMs = AudioDeClickProcessor.SCENE_DECLICK_FADE_MS
            )
            AudioDeClickProcessor.applyCosineFadesInPlace(
                samples = pitchShiftedRaw,
                fadeInSamples = declickSamples,
                fadeOutSamples = declickSamples
            )

            val explicitDurSec = targetSceneDurationsSec?.getOrNull(i)?.takeIf { it > 0.0 }
            val trailingSilenceMs = if (i < decodedPcmPerScene.lastIndex) {
                pausePlan.transitionPausesMs.getOrElse(i) { 0.0 }
            } else {
                maxOf(pausePlan.outroHoldMs, loopTailPaddingMs.coerceAtLeast(0.0))
            }
            val defaultSilenceFrames = ((trailingSilenceMs / 1000.0) * sampleRate).roundToInt().coerceAtLeast(0)
            val targetSceneFrames = if (explicitDurSec != null) {
                Math.round(explicitDurSec * sampleRate.toDouble()).toInt().coerceAtLeast(0)
            } else {
                val sceneDurSec = (pitchShiftedRaw.size + defaultSilenceFrames).toDouble() / sampleRate.toDouble()
                Math.round(sceneDurSec * sampleRate.toDouble()).toInt().coerceAtLeast(0)
            }

            // Pad or trim scene speech buffer so total scene frames = exact Math.round(sceneDurationSec * 48000)
            val pitchShifted48k = if (pitchShiftedRaw.size > targetSceneFrames) {
                alignSceneSamplesToExactDurationFrames(
                    samples = pitchShiftedRaw,
                    sceneDurationSec = targetSceneFrames.toDouble() / sampleRate.toDouble(),
                    sampleRate = sampleRate
                )
            } else {
                pitchShiftedRaw
            }
            val silenceFrames = (targetSceneFrames - pitchShifted48k.size).coerceAtLeast(0)
            val speechDurMs = (pitchShifted48k.size.toDouble() / sampleRate.toDouble()) * 1000.0
            val actualTrailingSilenceMs = (silenceFrames.toDouble() / sampleRate.toDouble()) * 1000.0

            val sceneStartFrame = cumulativeFrames
            val sceneEndFrame = cumulativeFrames + targetSceneFrames.toLong()
            val sceneStartMsExact = (sceneStartFrame.toDouble() / sampleRate.toDouble()) * 1000.0
            val sceneEndMsExact = (sceneEndFrame.toDouble() / sampleRate.toDouble()) * 1000.0

            starts.add(sceneStartMsExact)
            ends.add(sceneEndMsExact)

            val rawTimings = localTimingsPerScene.getOrNull(i).orEmpty()
            val shiftedTimings = if (rawTimings.isNotEmpty()) {
                rawTimings.map { wt ->
                    WordTiming(
                        word = wt.word,
                        startMs = (sceneStartMsExact + wt.startMs).coerceIn(sceneStartMsExact, sceneStartMsExact + speechDurMs),
                        endMs = (sceneStartMsExact + wt.endMs).coerceIn(sceneStartMsExact, sceneStartMsExact + speechDurMs)
                    )
                }
            } else {
                val words = narrationPerScene.getOrNull(i).orEmpty()
                    .trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                if (words.isEmpty()) {
                    emptyList()
                } else {
                    val totalChars = words.sumOf { it.length.coerceAtLeast(1) }.toDouble()
                    var cursor = sceneStartMsExact + 50.0
                    val usable = (speechDurMs - 100.0).coerceAtLeast(100.0)
                    words.map { w ->
                        val dur = usable * (w.length.coerceAtLeast(1) / totalChars)
                        val wt = WordTiming(w, cursor, cursor + dur)
                        cursor += dur
                        wt
                    }
                }
            }
            globalTimings.add(shiftedTimings)

            sceneBuffers.add(
                ResampledSceneBuffer(
                    speechSamples48k = pitchShifted48k,
                    trailingSilenceFrames = silenceFrames,
                    speechDurationMs = speechDurMs,
                    actualTrailingSilenceMs = actualTrailingSilenceMs
                )
            )
            cumulativeFrames = sceneEndFrame
            contentFrames = cumulativeFrames
            cumulativeOffsetMs = sceneEndMsExact
        }

        val silenceTailFrames = ((silenceTailMs.coerceAtLeast(0.0) / 1000.0) * sampleRate).roundToInt().coerceAtLeast(0)
        val actualSilenceTailMs = (silenceTailFrames.toDouble() / sampleRate.toDouble()) * 1000.0
        val totalFrames = contentFrames + silenceTailFrames.toLong()

        // 3. Prepare continuous timeline BGM & SFX at 48 kHz (never restarts at scene cuts)
        val hasSfxLayer = scenes.isNotEmpty() && contentFrames > 0L
        val hasBgmLayer = if (bgmSourceMode != null) {
            bgmSourceMode != BgmSourceMode.NONE && contentFrames > 0L
        } else {
            hasSfxLayer
        }
        val hasMixLayers = hasSfxLayer || hasBgmLayer

        val allowCustomBgm = hasBgmLayer && when (bgmSourceMode) {
            null, BgmSourceMode.CUSTOM_AUDIO -> true
            BgmSourceMode.NONE, BgmSourceMode.DARK_HORROR_DRONE, BgmSourceMode.AMBIENT_LOFI_SYNTH -> false
        }
        val customBgm48k = if (allowCustomBgm && customBgmPcm44100Mono != null && customBgmPcm44100Mono.size >= 4) {
            pcm44100MonoBytesToFloat48k(customBgmPcm44100Mono).also { bgm ->
                AudioDeClickProcessor.removeDcOffsetInPlace(bgm)
                if (bgm.size > 4800) {
                    val loopFade = AudioDeClickProcessor.fadeSamplesForMs(sampleRate, AudioDeClickProcessor.SCENE_DECLICK_FADE_MS)
                    AudioDeClickProcessor.applyCosineFadesInPlace(bgm, fadeInSamples = loopFade, fadeOutSamples = loopFade)
                }
            }
        } else {
            null
        }
        val useDarkAmbience = hasBgmLayer && when (bgmSourceMode) {
            BgmSourceMode.DARK_HORROR_DRONE -> true
            BgmSourceMode.NONE, BgmSourceMode.AMBIENT_LOFI_SYNTH, BgmSourceMode.CUSTOM_AUDIO -> false
            null -> SfxTimelineMixer.shouldEnableDarkAmbience(
                scenes = scenes,
                style = style,
                darkAmbienceBedEnabled = darkAmbienceBedEnabled
            )
        }
        val useLoFiPad = hasBgmLayer && when (bgmSourceMode) {
            BgmSourceMode.AMBIENT_LOFI_SYNTH -> true
            BgmSourceMode.NONE, BgmSourceMode.DARK_HORROR_DRONE, BgmSourceMode.CUSTOM_AUDIO -> false
            null -> customBgm48k == null && !useDarkAmbience
        }
        val darkAmbienceLoop48k = if (useDarkAmbience) {
            SfxTimelineMixer.prepareDarkAmbienceLoop(
                sampleRate = sampleRate,
                customAmbienceMono = resolvedSfxPcmByTag48k["DARK_AMBIENCE"]
            )
        } else {
            FloatArray(0)
        }
        val sfxSpans48k: List<ScheduledSfx48kSpan> = if (hasSfxLayer) {
            val sfxEvents = SfxTimelineMixer.buildSfxTimeline(
                scenes = scenes,
                sceneStartMs = starts,
                sceneEndMs = ends,
                style = style,
                alwaysTriggerSceneBoundarySfx = alwaysTriggerSceneBoundarySfx,
                sceneTransitionSwooshEnabled = sceneTransitionSwooshEnabled
            )
            val cache = HashMap<String, FloatArray>()
            sfxEvents.mapNotNull { ev ->
                val startFrame = (ev.timeSec * sampleRate).toLong()
                if (startFrame < 0L || startFrame >= contentFrames) {
                    null
                } else {
                    val samples = SfxTimelineMixer.resolveNormalizedEventSamples(
                        ev = ev,
                        sampleRate = sampleRate,
                        resolvedSfxPcmByTag = resolvedSfxPcmByTag48k,
                        normalizedCache = cache
                    )
                    if (samples.isEmpty()) null else ScheduledSfx48kSpan(startFrame, samples)
                }
            }
        } else {
            emptyList()
        }

        // 4. Streaming DSP & block-by-block stereo mix (4096-frame bounded memory)
        val vocalChain = VocalMasteringChain(sampleRate = sampleRate)
        val ducker = RmsAutoDucker(sampleRate = sampleRate)
        val bgmSfxBusHpf = StereoBusHighPassFilter(
            sampleRate = sampleRate,
            cutoffHz = 45.0,
            q = BiquadFilter.BUTTERWORTH_Q
        )

        val vocalBlock = FloatArray(BLOCK_FRAMES)
        val bgmSfxLeftBlock = FloatArray(BLOCK_FRAMES)
        val bgmSfxRightBlock = FloatArray(BLOCK_FRAMES)
        val outBytesBlock = ByteArray(BLOCK_FRAMES * channels * 2)

        var cursorSceneIdx = 0
        var cursorInSceneSample = 0
        var cursorInSilence = false
        var globalFrame = 0L

        val bgmFadeFrames = (0.35 * sampleRate).roundToInt().coerceAtLeast(1)
        val ambienceFadeFrames = (SfxTimelineMixer.DARK_AMBIENCE_FADE_SEC * sampleRate).roundToInt().coerceAtLeast(1)
        val sfxOutFadeFrames = AudioDeClickProcessor.fadeSamplesForMs(
            sampleRate = sampleRate,
            durationMs = AudioDeClickProcessor.SFX_DECLICK_FADE_MS
        ).coerceAtLeast(1)
        val ambienceStereoOffset = (0.012 * sampleRate).roundToInt()
        val masterFadeInFrames = AudioDeClickProcessor.fadeSamplesForMs(
            sampleRate = sampleRate,
            durationMs = AudioDeClickProcessor.MASTER_FADE_IN_MS
        ).coerceAtMost((contentFrames / 2L).toInt())
        val masterFadeOutFrames = AudioDeClickProcessor.fadeSamplesForMs(
            sampleRate = sampleRate,
            durationMs = AudioDeClickProcessor.MASTER_FADE_OUT_MS
        ).coerceAtMost((contentFrames - masterFadeInFrames.toLong()).coerceAtLeast(0L).toInt())

        while (globalFrame < contentFrames) {
            val chunkFrames = minOf(BLOCK_FRAMES.toLong(), contentFrames - globalFrame).toInt()
            val chunkEndFrame = globalFrame + chunkFrames

            // 4a. Fill vocal mono block from scene buffers + breathing silences
            var filled = 0
            while (filled < chunkFrames && cursorSceneIdx < sceneBuffers.size) {
                val sb = sceneBuffers[cursorSceneIdx]
                if (!cursorInSilence) {
                    val avail = sb.speechSamples48k.size - cursorInSceneSample
                    if (avail > 0) {
                        val take = minOf(avail, chunkFrames - filled)
                        System.arraycopy(sb.speechSamples48k, cursorInSceneSample, vocalBlock, filled, take)
                        filled += take
                        cursorInSceneSample += take
                    }
                    if (cursorInSceneSample >= sb.speechSamples48k.size) {
                        cursorInSilence = true
                        cursorInSceneSample = 0
                    }
                } else {
                    val availSil = sb.trailingSilenceFrames - cursorInSceneSample
                    if (availSil > 0) {
                        val take = minOf(availSil, chunkFrames - filled)
                        vocalBlock.fill(0f, filled, filled + take)
                        filled += take
                        cursorInSceneSample += take
                    }
                    if (cursorInSceneSample >= sb.trailingSilenceFrames) {
                        cursorSceneIdx++
                        cursorInSceneSample = 0
                        cursorInSilence = false
                    }
                }
            }
            if (filled < chunkFrames) {
                vocalBlock.fill(0f, filled, chunkFrames)
            }

            // 4b. Apply Butterworth 80 Hz HPF + 3 kHz (+2.5 dB) Biquad vocal EQ
            vocalChain.processInPlace(vocalBlock, 0, chunkFrames)

            // 4c. Render RMS-ducked BGM + dark ambience onto dedicated SFX+BGM bus
            for (k in 0 until chunkFrames) {
                val gFrame = globalFrame + k
                val v = vocalBlock[k]
                val bgmGain = ducker.stepAndComputeBgmGain(v)
                var busL = 0f
                var busR = 0f

                if (hasBgmLayer) {
                    val distToEnd = (contentFrames - 1L - gFrame).coerceAtLeast(0L)
                    val bgmEdgeFade = when {
                        gFrame < bgmFadeFrames -> gFrame.toFloat() / bgmFadeFrames.toFloat()
                        distToEnd < bgmFadeFrames -> distToEnd.toFloat() / bgmFadeFrames.toFloat()
                        else -> 1f
                    }

                    if (customBgm48k != null && customBgm48k.isNotEmpty()) {
                        val idxL = (gFrame % customBgm48k.size.toLong()).toInt()
                        val bgmSample = customBgm48k[idxL] * bgmGain * bgmEdgeFade
                        busL += bgmSample
                        busR += bgmSample
                    } else if (useLoFiPad) {
                        // Warm stereo lo-fi pad sampled continuously across totalTimelineSamples
                        val (padL, padR) = sampleLoFiStereoPad(gFrame, sampleRate)
                        busL += padL * bgmGain * bgmEdgeFade
                        busR += padR * bgmGain * bgmEdgeFade
                    }

                    if (darkAmbienceLoop48k.isNotEmpty()) {
                        val ambFadeIn = if (gFrame < ambienceFadeFrames) {
                            gFrame.toFloat() / ambienceFadeFrames.toFloat()
                        } else 1f
                        val ambFadeOut = if (distToEnd < ambienceFadeFrames) {
                            distToEnd.toFloat() / ambienceFadeFrames.toFloat()
                        } else 1f
                        val ambEnv = minOf(ambFadeIn, ambFadeOut)
                        val len = darkAmbienceLoop48k.size
                        val idxL = (gFrame % len.toLong()).toInt()
                        val idxR = ((gFrame + ambienceStereoOffset) % len.toLong()).toInt()
                        busL += darkAmbienceLoop48k[idxL] * ambEnv
                        busR += darkAmbienceLoop48k[idxR] * ambEnv
                    }
                }

                bgmSfxLeftBlock[k] = busL
                bgmSfxRightBlock[k] = busR
            }

            // 4d. Mix overlapping 48 kHz SFX events onto the SFX+BGM bus & strip sub-45 Hz thumps
            for (span in sfxSpans48k) {
                if (span.endFrame <= globalFrame || span.startFrame >= chunkEndFrame) continue
                val overlapStart = maxOf(globalFrame, span.startFrame)
                val overlapEnd = minOf(chunkEndFrame, span.endFrame, contentFrames)
                var gf = overlapStart
                while (gf < overlapEnd) {
                    val localIdx = (gf - globalFrame).toInt()
                    val sfxIdx = (gf - span.startFrame).toInt()
                    val distToContentEnd = (contentFrames - 1L - gf).coerceAtLeast(0L)
                    val tailClamp = if (distToContentEnd < sfxOutFadeFrames) {
                        distToContentEnd.toFloat() / sfxOutFadeFrames.toFloat()
                    } else 1f
                    val sfxSample = span.samples[sfxIdx] * tailClamp
                    bgmSfxLeftBlock[localIdx] += sfxSample
                    bgmSfxRightBlock[localIdx] += sfxSample
                    gf++
                }
            }
            if (hasMixLayers) {
                bgmSfxBusHpf.processInPlace(bgmSfxLeftBlock, bgmSfxRightBlock, 0, chunkFrames)
            }

            // 4e. Sum vocal + filtered SFX/BGM bus, apply master 15ms/25ms fades, -1.0 dBFS limiter & pack PCM16
            val byteBuf = ByteBuffer.wrap(outBytesBlock, 0, chunkFrames * channels * 2)
                .order(ByteOrder.LITTLE_ENDIAN)
            for (k in 0 until chunkFrames) {
                val gFrame = globalFrame + k
                var masterEnv = 1.0f
                if (masterFadeInFrames > 0 && gFrame < masterFadeInFrames) {
                    masterEnv *= AudioDeClickProcessor.cosineFadeInGain(gFrame.toInt(), masterFadeInFrames)
                }
                val distToContentEnd = (contentFrames - 1L - gFrame).coerceAtLeast(0L)
                if (masterFadeOutFrames > 0 && distToContentEnd < masterFadeOutFrames) {
                    masterEnv *= AudioDeClickProcessor.cosineFadeOutGain(distToContentEnd.toInt(), masterFadeOutFrames)
                }
                val l = (vocalBlock[k] + bgmSfxLeftBlock[k]) * masterEnv
                val r = (vocalBlock[k] + bgmSfxRightBlock[k]) * masterEnv
                val gain = SoftKneeLimiter.computeStereoLinkedGain(l, r)
                val limitedL = (l * gain).coerceIn(-SoftKneeLimiter.CEILING_LINEAR, SoftKneeLimiter.CEILING_LINEAR)
                val limitedR = (r * gain).coerceIn(-SoftKneeLimiter.CEILING_LINEAR, SoftKneeLimiter.CEILING_LINEAR)
                val pcmL = (limitedL * 32767f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                val pcmR = (limitedR * 32767f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                byteBuf.putShort(pcmL.toShort())
                byteBuf.putShort(pcmR.toShort())
            }
            outputStream.write(outBytesBlock, 0, chunkFrames * channels * 2)
            globalFrame = chunkEndFrame
        }

        // 5. Append exact 1.5s digital silence tail (pure 0x00 samples)
        if (silenceTailFrames > 0) {
            val zeroChunk = ByteArray(BLOCK_FRAMES * channels * 2)
            var remainingTailFrames = silenceTailFrames
            while (remainingTailFrames > 0) {
                val writeFrames = minOf(BLOCK_FRAMES, remainingTailFrames)
                outputStream.write(zeroChunk, 0, writeFrames * channels * 2)
                remainingTailFrames -= writeFrames
            }
        }
        outputStream.flush()

        return MasteredStereoAudioSummary(
            sampleRate = sampleRate,
            channels = channels,
            contentFrames = contentFrames,
            silenceTailFrames = silenceTailFrames,
            totalFrames = totalFrames,
            contentDurationMs = cumulativeOffsetMs,
            totalDurationMs = cumulativeOffsetMs + actualSilenceTailMs,
            sceneStartMs = starts,
            sceneEndMs = ends,
            sceneWordTimings = globalTimings
        )
    }

    internal fun alignSceneSamplesToExactDurationFrames(
        samples: FloatArray,
        sceneDurationSec: Double,
        sampleRate: Int = AudioPcmStitcher.MASTER_SAMPLE_RATE
    ): FloatArray {
        val targetFrames = Math.round(sceneDurationSec.coerceAtLeast(0.0) * sampleRate.toDouble())
            .toInt()
            .coerceAtLeast(0)
        if (targetFrames == 0) return FloatArray(0)
        if (samples.size == targetFrames) return samples.copyOf()
        val out = FloatArray(targetFrames)
        val copyLen = minOf(samples.size, targetFrames)
        System.arraycopy(samples, 0, out, 0, copyLen)
        if (samples.size > targetFrames) {
            val fadeFrames = minOf(
                AudioDeClickProcessor.fadeSamplesForMs(sampleRate, AudioDeClickProcessor.SCENE_DECLICK_FADE_MS),
                targetFrames
            )
            for (d in 0 until fadeFrames) {
                val idx = targetFrames - 1 - d
                out[idx] *= AudioDeClickProcessor.cosineFadeOutGain(d, fadeFrames)
            }
        }
        return out
    }

    internal fun pcm44100MonoBytesToFloat48k(pcm44100MonoBytes: ByteArray): FloatArray {
        val srcCount = pcm44100MonoBytes.size / 2
        if (srcCount <= 0) return FloatArray(0)
        val inShorts = ShortArray(srcCount)
        ByteBuffer.wrap(pcm44100MonoBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(inShorts)
        val mono44100 = FloatArray(srcCount) { i -> inShorts[i] / 32768f }
        return SfxTimelineMixer.resampleLinear(
            mono = mono44100,
            srcSampleRate = AudioPcmStitcher.TARGET_SAMPLE_RATE,
            targetSampleRate = AudioPcmStitcher.MASTER_SAMPLE_RATE
        )
    }

    private fun sampleLoFiStereoPad(globalFrame: Long, sampleRate: Int): Pair<Float, Float> {
        val chords = arrayOf(
            doubleArrayOf(174.61, 220.00, 261.63, 329.63),
            doubleArrayOf(164.81, 196.00, 246.94, 293.66),
            doubleArrayOf(146.83, 174.61, 220.00, 261.63),
            doubleArrayOf(130.81, 164.81, 196.00, 246.94)
        )
        val t = globalFrame.toDouble() / sampleRate.toDouble()
        val beatDurationSec = 60.0 / 84.0
        val barDurationSec = beatDurationSec * 4.0
        val barPos = t / barDurationSec
        val barNum = barPos.toLong()
        val chordIdx = (barNum % 4L).toInt().coerceIn(0, 3)
        val prevChordIdx = (((barNum - 1L) % 4L).let { if (it < 0L) it + 4L else it }).toInt().coerceIn(0, 3)
        val timeInBar = t - barNum * barDurationSec
        val beatPhase = (t / beatDurationSec) % 1.0
        val pulseEnv = 0.72 + 0.28 * sin(beatPhase * PI)

        fun evalChord(chord: DoubleArray): Pair<Float, Float> {
            var padL = 0.0
            var padR = 0.0
            for (nIdx in chord.indices) {
                val freq = chord[nIdx]
                val panL = if (nIdx % 2 == 0) 0.22 else 0.16
                val panR = if (nIdx % 2 == 0) 0.16 else 0.22
                val osc = sin(2.0 * PI * freq * t)
                val detuneL = sin(2.0 * PI * freq * 1.003 * t)
                val detuneR = cos(2.0 * PI * freq * 0.997 * t)
                padL += osc * panL + detuneL * 0.06
                padR += osc * panR + detuneR * 0.06
            }
            val subBass = sin(2.0 * PI * (chord[0] * 0.5) * t) * 0.30 * pulseEnv
            return ((padL * pulseEnv + subBass).toFloat()) to ((padR * pulseEnv + subBass).toFloat())
        }

        val (curL, curR) = evalChord(chords[chordIdx])
        val crossfadeSec = 0.060
        if (barNum > 0L && timeInBar < crossfadeSec) {
            val alpha = (timeInBar / crossfadeSec).coerceIn(0.0, 1.0)
            val wCur = (0.5 * (1.0 - cos(PI * alpha))).toFloat()
            val wPrev = 1.0f - wCur
            val (prevL, prevR) = evalChord(chords[prevChordIdx])
            return (curL * wCur + prevL * wPrev) to (curR * wCur + prevR * wPrev)
        }
        return curL to curR
    }
}
