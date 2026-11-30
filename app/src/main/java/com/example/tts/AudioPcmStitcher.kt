package com.example.tts

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.example.model.AnimationStyle
import com.example.model.CameraMotion
import com.example.model.AudioMasteringPresets
import com.example.model.BgmSourceMode
import com.example.model.HudWidget
import com.example.model.SceneScript
import com.example.model.StatusPill
import com.example.model.WordTiming
import com.example.model.WorldFx
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlin.random.Random

typealias PcmAudioStitcher = AudioPcmStitcher
typealias AudioMixer = AudioPcmStitcher

data class DecodedSceneAudio(
    val pcm44100MonoBytes: ByteArray,
    val exactDurationMs: Double,
    val normalizedWordTimings: List<WordTiming>
)

data class StitchedAudioTimeline(
    val unifiedPcm44100Mono: ByteArray,
    val totalDurationMs: Double,
    val sceneStartMs: List<Double>,
    val sceneEndMs: List<Double>,
    val sceneWordTimings: List<List<WordTiming>>
)

data class BreathingPausePlan(
    val transitionPausesMs: List<Double>,
    val outroHoldMs: Double
) {
    val totalAddedMs: Double
        get() = transitionPausesMs.sum() + outroHoldMs
}

object AudioPcmStitcher {

    const val TARGET_SAMPLE_RATE = 44100
    const val TARGET_CHANNELS = 1
    const val MASTER_SAMPLE_RATE = 48000
    const val MASTER_CHANNELS = 2
    const val MASTER_SILENCE_TAIL_MS = 1500.0
    const val MASTER_SILENCE_TAIL_FRAMES = 72000
    const val DEFAULT_SILENCE_RMS_THRESHOLD = 0.002
    const val MIN_VALID_SCENE_AUDIO_MS = 80.0
    const val BGM_DUCKED_LEVEL = 0.10f
    const val BGM_PAUSE_LEVEL = 0.28f
    const val MIN_BREATHING_PAUSE_MS = 350.0
    const val MAX_BREATHING_PAUSE_MS = 850.0
    const val MAX_OUTRO_HOLD_MS = 1200.0
    const val SEAMLESS_LOOP_TAIL_MS = 350.0

    data class SceneAudioValidationResult(
        val isValid: Boolean,
        val rmsNormalized: Double,
        val durationMs: Double,
        val errorMessage: String? = null
    )

    fun computePcm16RmsNormalized(pcm44100Mono: ByteArray): Double {
        val sampleCount = pcm44100Mono.size / 2
        if (sampleCount <= 0) return 0.0
        val buf = ByteBuffer.wrap(pcm44100Mono).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        var sumSq = 0.0
        for (i in 0 until sampleCount) {
            val norm = buf.get(i).toDouble() / 32768.0
            sumSq += norm * norm
        }
        return sqrt(sumSq / sampleCount.toDouble())
    }

    fun validateScenePcm(
        pcm44100Mono: ByteArray,
        sceneNumber: Int,
        minRmsThreshold: Double = DEFAULT_SILENCE_RMS_THRESHOLD,
        minDurationMs: Double = MIN_VALID_SCENE_AUDIO_MS
    ): SceneAudioValidationResult {
        if (pcm44100Mono.size < 2) {
            return SceneAudioValidationResult(
                isValid = false,
                rmsNormalized = 0.0,
                durationMs = 0.0,
                errorMessage = "Walang laman (empty/0-byte) ang audio ng Scene $sceneNumber."
            )
        }
        val durationMs = (pcm44100Mono.size / 2.0 / TARGET_SAMPLE_RATE.toDouble()) * 1000.0
        if (durationMs < minDurationMs) {
            return SceneAudioValidationResult(
                isValid = false,
                rmsNormalized = 0.0,
                durationMs = durationMs,
                errorMessage = "Sobrang ikli o zero-length ang audio ng Scene $sceneNumber (${durationMs.toInt()}ms)."
            )
        }
        val rms = computePcm16RmsNormalized(pcm44100Mono)
        if (rms < minRmsThreshold) {
            val rmsFormatted = String.format(java.util.Locale.US, "%.5f", rms)
            return SceneAudioValidationResult(
                isValid = false,
                rmsNormalized = rms,
                durationMs = durationMs,
                errorMessage = "Silent o mahinang-mahina ang audio ng Scene $sceneNumber (RMS=$rmsFormatted)."
            )
        }
        return SceneAudioValidationResult(
            isValid = true,
            rmsNormalized = rms,
            durationMs = durationMs,
            errorMessage = null
        )
    }

    fun computeBreathingPauses(
        sceneCount: Int,
        totalSpeechMs: Double,
        targetDurationMs: Double?
    ): BreathingPausePlan {
        if (sceneCount <= 0 || targetDurationMs == null || targetDurationMs <= 0.0 || totalSpeechMs >= targetDurationMs) {
            return BreathingPausePlan(
                transitionPausesMs = List((sceneCount - 1).coerceAtLeast(0)) { 0.0 },
                outroHoldMs = 0.0
            )
        }
        val gapMs = (targetDurationMs - totalSpeechMs).coerceAtLeast(0.0)
        val transitions = (sceneCount - 1).coerceAtLeast(0)
        if (transitions == 0) {
            return BreathingPausePlan(
                transitionPausesMs = emptyList(),
                outroHoldMs = gapMs.coerceAtMost(MAX_OUTRO_HOLD_MS)
            )
        }

        val maxTransitionCapacity = transitions * MAX_BREATHING_PAUSE_MS
        val desiredOutro = when {
            gapMs > maxTransitionCapacity -> (gapMs - maxTransitionCapacity).coerceIn(0.0, MAX_OUTRO_HOLD_MS)
            gapMs >= 500.0 -> (gapMs * 0.22).coerceIn(300.0, MAX_OUTRO_HOLD_MS)
            else -> gapMs
        }
        val remainingForTransitions = (gapMs - desiredOutro).coerceAtLeast(0.0)
        val pauses = MutableList(transitions) { 0.0 }

        if (remainingForTransitions >= MIN_BREATHING_PAUSE_MS) {
            val avgPerTransition = remainingForTransitions / transitions.toDouble()
            if (avgPerTransition >= MIN_BREATHING_PAUSE_MS) {
                val perBeat = avgPerTransition.coerceIn(MIN_BREATHING_PAUSE_MS, MAX_BREATHING_PAUSE_MS)
                for (i in 0 until transitions) {
                    pauses[i] = perBeat
                }
            } else {
                // Place natural 350ms breathing beats on as many transitions as budget supports
                val activeBeats = (remainingForTransitions / MIN_BREATHING_PAUSE_MS).toInt().coerceIn(1, transitions)
                val perBeat = (remainingForTransitions / activeBeats.toDouble())
                    .coerceIn(MIN_BREATHING_PAUSE_MS, MAX_BREATHING_PAUSE_MS)
                for (b in 0 until activeBeats) {
                    val slot = if (activeBeats == 1) transitions / 2 else (b * transitions) / activeBeats
                    pauses[slot.coerceIn(0, transitions - 1)] = perBeat
                }
            }
        }

        val usedByTransitions = pauses.sum()
        val finalOutro = (gapMs - usedByTransitions).coerceIn(0.0, MAX_OUTRO_HOLD_MS)
        return BreathingPausePlan(
            transitionPausesMs = pauses,
            outroHoldMs = finalOutro
        )
    }

    fun decodeAudioBytesToPcm44100Mono(
        audioBytes: ByteArray,
        isWav: Boolean,
        tempCacheDir: File
    ): ByteArray {
        val isWavHeader = isWav || (
            audioBytes.size > 12 &&
                audioBytes[0] == 'R'.code.toByte() &&
                audioBytes[1] == 'I'.code.toByte() &&
                audioBytes[2] == 'F'.code.toByte() &&
                audioBytes[3] == 'F'.code.toByte()
            )
        if (isWavHeader && audioBytes.size > 44) {
            return decodeWavBytesToPcm44100Mono(audioBytes)
        }

        val tempFile = File(tempCacheDir, "scene_audio_${UUID.randomUUID()}.mp3")
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            tempFile.writeBytes(audioBytes)
            extractor.setDataSource(tempFile.absolutePath)

            var audioTrackIndex = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    inputFormat = fmt
                    break
                }
            }
            if (audioTrackIndex == -1 || inputFormat == null) {
                throw IllegalStateException("No audio track found in synthesized audio")
            }

            extractor.selectTrack(audioTrackIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)!!
            var srcSampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var srcChannels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            val rawPcmOut = ByteArrayOutputStream()
            val bufferInfo = MediaCodec.BufferInfo()
            var sawInputEos = false
            var sawOutputEos = false

            var stallCount = 0
            while (!sawOutputEos) {
                if (!sawInputEos) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(
                                inIdx, 0, 0, 0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            sawInputEos = true
                        } else {
                            val pts = extractor.sampleTime
                            codec.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000)
                when {
                    outIdx >= 0 -> {
                        stallCount = 0
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            val chunk = ByteArray(bufferInfo.size)
                            outBuf.get(chunk)
                            rawPcmOut.write(chunk)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            sawOutputEos = true
                        }
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        stallCount = 0
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            srcSampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            srcChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                    }
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        stallCount++
                        if (stallCount > 600) {
                            throw IllegalStateException("Audio decoder timed out waiting for output frames.")
                        }
                    }
                }
            }

            return convertPcmTo44100Mono(
                pcmBytes = rawPcmOut.toByteArray(),
                srcSampleRate = srcSampleRate,
                srcChannels = srcChannels
            )
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
            runCatching { if (tempFile.exists()) tempFile.delete() }
        }
    }

    fun decodeWavBytesToPcm44100Mono(wavBytes: ByteArray): ByteArray {
        if (wavBytes.size <= 44) return ByteArray(0)
        val buf = ByteBuffer.wrap(wavBytes).order(ByteOrder.LITTLE_ENDIAN)
        val channels = buf.getShort(22).toInt().coerceAtLeast(1)
        val sampleRate = buf.getInt(24).coerceAtLeast(8000)
        val bitsPerSample = buf.getShort(34).toInt().let { if (it <= 0) 16 else it }
        var offset = 12
        var dataOffset = 44
        var dataLen = (wavBytes.size - 44).coerceAtLeast(0)
        while (offset + 8 <= wavBytes.size) {
            val tag = String(wavBytes, offset, 4, Charsets.US_ASCII)
            val chunkSize = buf.getInt(offset + 4).coerceAtLeast(0)
            if (tag == "data") {
                dataOffset = offset + 8
                dataLen = chunkSize.coerceAtMost(wavBytes.size - dataOffset).coerceAtLeast(0)
                break
            }
            val paddedSize = chunkSize + (chunkSize and 1)
            val nextOffset = offset + 8 + paddedSize
            if (nextOffset <= offset) break
            offset = nextOffset
        }
        val rawPcm = wavBytes.copyOfRange(dataOffset, (dataOffset + dataLen).coerceAtMost(wavBytes.size))
        val pcm16 = if (bitsPerSample == 8) {
            val out = ByteArray(rawPcm.size * 2)
            val outBuf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            for (i in rawPcm.indices) {
                val unsigned = rawPcm[i].toInt() and 0xFF
                outBuf.put(i, ((unsigned - 128) shl 8).toShort())
            }
            out
        } else {
            rawPcm
        }
        return convertPcmTo44100Mono(pcm16, sampleRate, channels)
    }

    fun convertPcmTo44100Mono(
        pcmBytes: ByteArray,
        srcSampleRate: Int,
        srcChannels: Int
    ): ByteArray {
        if (pcmBytes.size < 2 || srcSampleRate <= 0) return ByteArray(0)
        val totalShorts = pcmBytes.size / 2
        val inBuf = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val srcSamples = ShortArray(totalShorts)
        inBuf.get(srcSamples)

        val ch = srcChannels.coerceAtLeast(1)
        val monoFrames = totalShorts / ch
        if (monoFrames <= 0) return ByteArray(0)
        val mono = ShortArray(monoFrames)
        if (ch == 1) {
            System.arraycopy(srcSamples, 0, mono, 0, monoFrames)
        } else {
            for (i in 0 until monoFrames) {
                var sum = 0
                for (c in 0 until ch) {
                    sum += srcSamples[i * ch + c].toInt()
                }
                mono[i] = (sum / ch).toShort()
            }
        }

        if (srcSampleRate == TARGET_SAMPLE_RATE) {
            val out = ByteArray(mono.size * 2)
            ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(mono)
            return out
        }

        val ratio = srcSampleRate.toDouble() / TARGET_SAMPLE_RATE.toDouble()
        val dstCount = round((mono.size.toDouble() * TARGET_SAMPLE_RATE.toDouble()) / srcSampleRate.toDouble())
            .toInt()
            .coerceAtLeast(1)
        val resampled = ShortArray(dstCount)
        for (i in 0 until dstCount) {
            val srcPos = i * ratio
            val idx0 = srcPos.toInt().coerceIn(0, mono.size - 1)
            val idx1 = (idx0 + 1).coerceIn(0, mono.size - 1)
            val frac = srcPos - idx0
            val sample = mono[idx0] * (1.0 - frac) + mono[idx1] * frac
            resampled[i] = sample.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }

        val out = ByteArray(resampled.size * 2)
        ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(resampled)
        return out
    }

    fun masterScenesTo48kStereoPcm(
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
        silenceTailMs: Double = MASTER_SILENCE_TAIL_MS,
        targetSceneDurationsSec: List<Double>? = null,
        bgmSourceMode: BgmSourceMode? = null
    ): MasteredStereoAudioTimeline = Audio48kStereoMaster.masterToBytes(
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

    fun masterScenesTo48kStereoPcmStream(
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
        silenceTailMs: Double = MASTER_SILENCE_TAIL_MS,
        targetSceneDurationsSec: List<Double>? = null,
        bgmSourceMode: BgmSourceMode? = null
    ): MasteredStereoAudioSummary = Audio48kStereoMaster.masterToStream(
        outputStream = outputStream,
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

    fun alignSceneSamplesToExactDurationFrames(
        samples: FloatArray,
        sceneDurationSec: Double,
        sampleRate: Int = MASTER_SAMPLE_RATE
    ): FloatArray = Audio48kStereoMaster.alignSceneSamplesToExactDurationFrames(
        samples = samples,
        sceneDurationSec = sceneDurationSec,
        sampleRate = sampleRate
    )

    fun stitchScenes(
        decodedPcmPerScene: List<ByteArray>,
        localTimingsPerScene: List<List<WordTiming>>,
        narrationPerScene: List<String>,
        scenes: List<SceneScript> = emptyList(),
        style: AnimationStyle = AnimationStyle.PAPER_DIORAMA,
        customBgmPcm44100Mono: ByteArray? = null,
        targetDurationMs: Double? = null,
        alwaysTriggerSceneBoundarySfx: Boolean = false,
        loopTailPaddingMs: Double = 0.0,
        resolvedSfxPcmByTag: Map<String, FloatArray> = emptyMap(),
        sceneTransitionSwooshEnabled: Boolean = true,
        darkAmbienceBedEnabled: Boolean = true
    ): StitchedAudioTimeline {
        val unifiedStream = ByteArrayOutputStream()
        val starts = mutableListOf<Double>()
        val ends = mutableListOf<Double>()
        val globalTimings = mutableListOf<List<WordTiming>>()

        val speechDurationsMs = decodedPcmPerScene.map { pcm ->
            (pcm.size / 2.0 / TARGET_SAMPLE_RATE.toDouble()) * 1000.0
        }
        val totalSpeechMs = speechDurationsMs.sum()
        val pausePlan = computeBreathingPauses(
            sceneCount = decodedPcmPerScene.size,
            totalSpeechMs = totalSpeechMs,
            targetDurationMs = targetDurationMs
        )

        var cumulativeOffsetMs = 0.0
        for (i in decodedPcmPerScene.indices) {
            val trimmedPcm = AudioDeClickProcessor.trimTtsReleaseThumpAndFadePcm16Mono(
                pcm16Bytes = decodedPcmPerScene[i],
                sampleRate = TARGET_SAMPLE_RATE
            )
            val pcm = AudioDeClickProcessor.removeDcAndApplyCosineFadesPcm16Mono(
                pcm16Bytes = trimmedPcm,
                sampleRate = TARGET_SAMPLE_RATE,
                fadeInMs = AudioDeClickProcessor.SCENE_DECLICK_FADE_MS,
                fadeOutMs = AudioDeClickProcessor.SCENE_DECLICK_FADE_MS
            )
            val speechDurationMs = speechDurationsMs[i]
            unifiedStream.write(pcm)

            val trailingSilenceMs = if (i < decodedPcmPerScene.lastIndex) {
                pausePlan.transitionPausesMs.getOrElse(i) { 0.0 }
            } else {
                maxOf(pausePlan.outroHoldMs, loopTailPaddingMs.coerceAtLeast(0.0))
            }
            val silenceSamples = ((trailingSilenceMs / 1000.0) * TARGET_SAMPLE_RATE).roundToInt().coerceAtLeast(0)
            val actualTrailingSilenceMs = (silenceSamples.toDouble() / TARGET_SAMPLE_RATE.toDouble()) * 1000.0
            if (silenceSamples > 0) {
                unifiedStream.write(ByteArray(silenceSamples * 2))
            }

            starts.add(cumulativeOffsetMs)
            val sceneEndMs = cumulativeOffsetMs + speechDurationMs + actualTrailingSilenceMs
            ends.add(sceneEndMs)

            val rawTimings = localTimingsPerScene.getOrNull(i).orEmpty()
            val shiftedTimings = if (rawTimings.isNotEmpty()) {
                rawTimings.map { wt ->
                    WordTiming(
                        word = wt.word,
                        startMs = (cumulativeOffsetMs + wt.startMs).coerceIn(cumulativeOffsetMs, cumulativeOffsetMs + speechDurationMs),
                        endMs = (cumulativeOffsetMs + wt.endMs).coerceIn(cumulativeOffsetMs, cumulativeOffsetMs + speechDurationMs)
                    )
                }
            } else {
                val words = narrationPerScene.getOrNull(i).orEmpty()
                    .trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                if (words.isEmpty()) {
                    emptyList()
                } else {
                    val totalChars = words.sumOf { it.length.coerceAtLeast(1) }.toDouble()
                    var cursor = cumulativeOffsetMs + 50.0
                    val usable = (speechDurationMs - 100.0).coerceAtLeast(100.0)
                    words.map { w ->
                        val dur = usable * (w.length.coerceAtLeast(1) / totalChars)
                        val wt = WordTiming(w, cursor, cursor + dur)
                        cursor += dur
                        wt
                    }
                }
            }
            globalTimings.add(shiftedTimings)
            cumulativeOffsetMs = sceneEndMs
        }

        val dryVoicePcm = unifiedStream.toByteArray()
        val finalPcm = if (scenes.isNotEmpty() && dryVoicePcm.size >= 2) {
            mixSfxAndAutoDuckingBgm(
                dryVoicePcm = dryVoicePcm,
                scenes = scenes,
                sceneStartMs = starts,
                sceneEndMs = ends,
                style = style,
                customBgmPcm44100Mono = customBgmPcm44100Mono,
                alwaysTriggerSceneBoundarySfx = alwaysTriggerSceneBoundarySfx,
                resolvedSfxPcmByTag = resolvedSfxPcmByTag,
                sceneTransitionSwooshEnabled = sceneTransitionSwooshEnabled,
                darkAmbienceBedEnabled = darkAmbienceBedEnabled
            )
        } else {
            dryVoicePcm
        }

        return StitchedAudioTimeline(
            unifiedPcm44100Mono = finalPcm,
            totalDurationMs = cumulativeOffsetMs,
            sceneStartMs = starts,
            sceneEndMs = ends,
            sceneWordTimings = globalTimings
        )
    }

    /**
     * Synthesizes & mixes 44100Hz 16-bit procedural SFX (whoosh, pop, metallic ka-ching, sub-bass thud)
     * plus either an imported custom BGM loop or a warm lo-fi/synth pulse BGM loop with automatic
     * sidechain ducking (10% during active ElevenLabs speech, swelling to 28% during pauses).
     */
    fun mixSfxAndAutoDuckingBgm(
        dryVoicePcm: ByteArray,
        scenes: List<SceneScript>,
        sceneStartMs: List<Double>,
        sceneEndMs: List<Double>,
        style: AnimationStyle,
        customBgmPcm44100Mono: ByteArray? = null,
        alwaysTriggerSceneBoundarySfx: Boolean = false,
        resolvedSfxPcmByTag: Map<String, FloatArray> = emptyMap(),
        sceneTransitionSwooshEnabled: Boolean = true,
        darkAmbienceBedEnabled: Boolean = true
    ): ByteArray {
        val sampleCount = dryVoicePcm.size / 2
        if (sampleCount == 0) return dryVoicePcm

        val voiceIn = ShortArray(sampleCount)
        ByteBuffer.wrap(dryVoicePcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(voiceIn)

        val mix = FloatArray(sampleCount)
        val speechEnvelope = FloatArray(sampleCount)

        // 1. Copy dry voice & extract smooth voice-activity envelope for sidechain ducking
        var env = 0f
        for (i in 0 until sampleCount) {
            val v = voiceIn[i] / 32768f
            mix[i] = v
            val level = abs(v)
            val coeff = if (level > env) 0.010f else 0.00016f
            env += (level - env) * coeff
            speechEnvelope[i] = (env * 5.8f).coerceIn(0f, 1f)
        }

        val darkAmbienceEnabled = SfxTimelineMixer.shouldEnableDarkAmbience(
            scenes = scenes,
            style = style,
            darkAmbienceBedEnabled = darkAmbienceBedEnabled
        )

        // 2. Render custom BGM (if imported), or -26 dB DARK_AMBIENCE bed for dark/horror cues, or lo-fi pulse
        if (customBgmPcm44100Mono != null && customBgmPcm44100Mono.size >= 4) {
            mixCustomBgmWithDucking(
                mix = mix,
                speechEnvelope = speechEnvelope,
                totalSamples = sampleCount,
                bgmPcmBytes = customBgmPcm44100Mono
            )
            if (darkAmbienceEnabled) {
                SfxTimelineMixer.mixLoopedDarkAmbience(
                    mix = mix,
                    sampleRate = TARGET_SAMPLE_RATE,
                    customAmbienceMono = resolvedSfxPcmByTag["DARK_AMBIENCE"]
                )
            }
        } else if (darkAmbienceEnabled) {
            SfxTimelineMixer.mixLoopedDarkAmbience(
                mix = mix,
                sampleRate = TARGET_SAMPLE_RATE,
                customAmbienceMono = resolvedSfxPcmByTag["DARK_AMBIENCE"]
            )
        } else {
            mixAmbientLoFiPulse(
                mix = mix,
                speechEnvelope = speechEnvelope,
                totalSamples = sampleCount
            )
        }

        // 3. Mix CC0 cached SFX (decoded & resampled) or procedural horror/cinematic synth via SfxTimelineMixer
        val sfxEvents = SfxTimelineMixer.buildSfxTimeline(
            scenes = scenes,
            sceneStartMs = sceneStartMs,
            sceneEndMs = sceneEndMs,
            style = style,
            alwaysTriggerSceneBoundarySfx = alwaysTriggerSceneBoundarySfx,
            sceneTransitionSwooshEnabled = sceneTransitionSwooshEnabled
        )
        SfxTimelineMixer.mixSfxEventsIntoBuffer(
            mix = mix,
            events = sfxEvents,
            sampleRate = TARGET_SAMPLE_RATE,
            resolvedSfxPcmByTag = resolvedSfxPcmByTag
        )

        // 4. Soft-saturation limiter + 16-bit PCM pack
        val outBytes = ByteArray(sampleCount * 2)
        val outBuf = ByteBuffer.wrap(outBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        for (i in 0 until sampleCount) {
            val x = mix[i]
            val limited = if (abs(x) > 0.90f) {
                tanh(x.toDouble()).toFloat()
            } else {
                x
            }
            val pcmVal = (limited * 32767f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            outBuf.put(i, pcmVal.toShort())
        }
        return outBytes
    }

    private fun mixCustomBgmWithDucking(
        mix: FloatArray,
        speechEnvelope: FloatArray,
        totalSamples: Int,
        bgmPcmBytes: ByteArray
    ) {
        val bgmLen = bgmPcmBytes.size / 2
        if (bgmLen <= 0) return
        val bgmShorts = ShortArray(bgmLen)
        ByteBuffer.wrap(bgmPcmBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(bgmShorts)

        val fadeSamples = (0.35 * TARGET_SAMPLE_RATE).toInt().coerceAtLeast(1)
        for (i in 0 until totalSamples) {
            val sample = bgmShorts[i % bgmLen] / 32768f
            val edgeFade = when {
                i < fadeSamples -> i.toFloat() / fadeSamples
                i > totalSamples - fadeSamples -> (totalSamples - i).coerceAtLeast(0).toFloat() / fadeSamples
                else -> 1f
            }
            val gain = (BGM_PAUSE_LEVEL - (BGM_PAUSE_LEVEL - BGM_DUCKED_LEVEL) * speechEnvelope[i]) * edgeFade
            mix[i] += sample * gain
        }
    }

    private fun mixAmbientLoFiPulse(
        mix: FloatArray,
        speechEnvelope: FloatArray,
        totalSamples: Int
    ) {
        // Warm 4-bar chill progression at 84 BPM: Fmaj7 -> Em7 -> Dm7 -> Cmaj7
        val chords = arrayOf(
            doubleArrayOf(174.61, 220.00, 261.63, 329.63),
            doubleArrayOf(164.81, 196.00, 246.94, 293.66),
            doubleArrayOf(146.83, 174.61, 220.00, 261.63),
            doubleArrayOf(130.81, 164.81, 196.00, 246.94)
        )
        val beatDurationSec = 60.0 / 84.0
        val barDurationSec = beatDurationSec * 4.0
        val sr = TARGET_SAMPLE_RATE.toDouble()

        val fadeSamples = (0.35 * sr).toInt().coerceAtLeast(1)
        for (i in 0 until totalSamples) {
            val t = i / sr
            val barFloat = (t / barDurationSec) % 4.0
            val chordIdx = barFloat.toInt().coerceIn(0, 3)
            val chord = chords[chordIdx]

            // Subtle sidechain pulse synchronized to beat
            val beatPhase = ((t / beatDurationSec) % 1.0)
            val pulseEnv = 0.72 + 0.28 * sin(beatPhase * PI)

            // Warm pad chord + gentle sub-bass root
            var pad = 0.0
            for (nIdx in chord.indices) {
                val freq = chord[nIdx]
                pad += sin(2.0 * PI * freq * t) * 0.20
                pad += sin(2.0 * PI * freq * 1.003 * t) * 0.06
            }
            val subBass = sin(2.0 * PI * (chord[0] * 0.5) * t) * 0.30 * pulseEnv
            val rawBgm = (pad * pulseEnv + subBass).toFloat()

            // Smooth fade-in/out on video edges
            val edgeFade = when {
                i < fadeSamples -> i.toFloat() / fadeSamples
                i > totalSamples - fadeSamples -> (totalSamples - i).coerceAtLeast(0).toFloat() / fadeSamples
                else -> 1f
            }

            // Sidechain ducking: 10% when speech is active, swells to 28% during pauses
            val gain = (BGM_PAUSE_LEVEL - (BGM_PAUSE_LEVEL - BGM_DUCKED_LEVEL) * speechEnvelope[i]) * edgeFade
            mix[i] += rawBgm * gain
        }
    }
}
