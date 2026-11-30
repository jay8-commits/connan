package com.example.tts

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Pure-Kotlin 48 kHz mastering DSP primitives:
 *  - 2nd-order Butterworth High-Pass Biquad (80 Hz sub-rumble removal)
 *  - 3 kHz (+2.5 dB) Biquad Peaking EQ (vocal intelligibility / presence)
 *  - RMS envelope auto-ducking for BGM
 *  - -1.0 dBFS C1-smooth soft-knee brickwall limiter
 */
class BiquadFilter(
    private val b0: Double,
    private val b1: Double,
    private val b2: Double,
    private val a1: Double,
    private val a2: Double
) {
    private var z1 = 0.0
    private var z2 = 0.0

    fun reset() {
        z1 = 0.0
        z2 = 0.0
    }

    fun processSample(x: Float): Float {
        val xd = x.toDouble()
        val y = b0 * xd + z1
        z1 = b1 * xd - a1 * y + z2
        z2 = b2 * xd - a2 * y
        return y.toFloat()
    }

    fun processInPlace(buffer: FloatArray, offset: Int = 0, length: Int = buffer.size - offset) {
        val end = (offset + length).coerceAtMost(buffer.size)
        for (i in offset.coerceAtLeast(0) until end) {
            buffer[i] = processSample(buffer[i])
        }
    }

    /**
     * Exact steady-state frequency response |H(e^(j*w))| in dB at [freqHz].
     */
    fun magnitudeResponseDb(freqHz: Double, sampleRate: Int = 48000): Double {
        val w = (2.0 * PI * freqHz) / sampleRate.toDouble()
        val cosW = cos(w)
        val sinW = sin(w)
        val cos2W = cos(2.0 * w)
        val sin2W = sin(2.0 * w)

        val numRe = b0 + b1 * cosW + b2 * cos2W
        val numIm = -(b1 * sinW + b2 * sin2W)
        val denRe = 1.0 + a1 * cosW + a2 * cos2W
        val denIm = -(a1 * sinW + a2 * sin2W)

        val mag = hypot(numRe, numIm) / hypot(denRe, denIm).coerceAtLeast(1e-12)
        return 20.0 * log10(mag.coerceAtLeast(1e-12))
    }

    companion object {
        val BUTTERWORTH_Q = 1.0 / sqrt(2.0)

        fun butterworthHighPass(
            sampleRate: Int = 48000,
            cutoffHz: Double = 80.0,
            q: Double = BUTTERWORTH_Q
        ): BiquadFilter {
            val w0 = (2.0 * PI * cutoffHz) / sampleRate.coerceAtLeast(8000).toDouble()
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = sinW0 / (2.0 * q.coerceAtLeast(0.1))

            val b0 = (1.0 + cosW0) * 0.5
            val b1 = -(1.0 + cosW0)
            val b2 = (1.0 + cosW0) * 0.5
            val a0 = 1.0 + alpha
            val a1 = -2.0 * cosW0
            val a2 = 1.0 - alpha

            return BiquadFilter(
                b0 = b0 / a0,
                b1 = b1 / a0,
                b2 = b2 / a0,
                a1 = a1 / a0,
                a2 = a2 / a0
            )
        }

        fun peakingEq(
            sampleRate: Int = 48000,
            centerHz: Double = 3000.0,
            gainDb: Double = 2.5,
            q: Double = 1.0
        ): BiquadFilter {
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = (2.0 * PI * centerHz) / sampleRate.coerceAtLeast(8000).toDouble()
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = sinW0 / (2.0 * q.coerceAtLeast(0.1))

            val b0 = 1.0 + alpha * a
            val b1 = -2.0 * cosW0
            val b2 = 1.0 - alpha * a
            val a0 = 1.0 + alpha / a
            val a1 = -2.0 * cosW0
            val a2 = 1.0 - alpha / a

            return BiquadFilter(
                b0 = b0 / a0,
                b1 = b1 / a0,
                b2 = b2 / a0,
                a1 = a1 / a0,
                a2 = a2 / a0
            )
        }
    }
}

/**
 * Stateful vocal chain: 2nd-order Butterworth 80 Hz HPF followed by 3 kHz (+2.5 dB) Biquad EQ.
 */
class VocalMasteringChain(sampleRate: Int = 48000) {
    val highPass80Hz: BiquadFilter = BiquadFilter.butterworthHighPass(sampleRate = sampleRate, cutoffHz = 80.0)
    val presenceEq3kHz: BiquadFilter = BiquadFilter.peakingEq(
        sampleRate = sampleRate,
        centerHz = 3000.0,
        gainDb = 2.5,
        q = 1.0
    )

    fun processInPlace(samples: FloatArray, offset: Int = 0, length: Int = samples.size - offset) {
        highPass80Hz.processInPlace(samples, offset, length)
        presenceEq3kHz.processInPlace(samples, offset, length)
    }

    fun reset() {
        highPass80Hz.reset()
        presenceEq3kHz.reset()
    }
}

/**
 * Stereo 2nd-order Butterworth high-pass filter (default 45 Hz, Q = 0.707) for the mixed BGM + SFX bus.
 */
class StereoBusHighPassFilter(
    sampleRate: Int = 48000,
    cutoffHz: Double = 45.0,
    q: Double = BiquadFilter.BUTTERWORTH_Q
) {
    val left: BiquadFilter = BiquadFilter.butterworthHighPass(sampleRate = sampleRate, cutoffHz = cutoffHz, q = q)
    val right: BiquadFilter = BiquadFilter.butterworthHighPass(sampleRate = sampleRate, cutoffHz = cutoffHz, q = q)

    fun processInPlace(
        leftBuffer: FloatArray,
        rightBuffer: FloatArray,
        offset: Int = 0,
        length: Int = minOf(leftBuffer.size, rightBuffer.size) - offset
    ) {
        left.processInPlace(leftBuffer, offset, length)
        right.processInPlace(rightBuffer, offset, length)
    }

    fun reset() {
        left.reset()
        right.reset()
    }
}

/**
 * Streaming RMS auto-ducker for BGM based on sliding vocal RMS power.
 * Smoothly ducks BGM down to [duckedGain] during speech, holds ducking across inter-scene gaps
 * shorter than [holdTimeMs] (1.2s default), and releases slowly with [releaseTimeMs] (750ms default).
 */
class RmsAutoDucker(
    sampleRate: Int = 48000,
    private val duckedGain: Float = AudioPcmStitcher.BGM_DUCKED_LEVEL,
    private val pauseGain: Float = AudioPcmStitcher.BGM_PAUSE_LEVEL,
    private val thresholdRms: Float = 0.015f,
    private val fullDuckRms: Float = 0.065f,
    releaseTimeMs: Double = DEFAULT_RELEASE_MS,
    holdTimeMs: Double = DEFAULT_HOLD_MS
) {
    private val rmsWindowSamples = ((sampleRate * 0.025).toInt()).coerceAtLeast(16)
    private val ringSq = DoubleArray(rmsWindowSamples)
    private var ringIdx = 0
    private var runningSqSum = 0.0

    private val attackCoeff = (1.0 - exp(-1.0 / (sampleRate * (DEFAULT_ATTACK_MS / 1000.0)))).toFloat()
    private val releaseCoeff = (1.0 - exp(-1.0 / (sampleRate * (releaseTimeMs.coerceAtLeast(50.0) / 1000.0)))).toFloat()
    private val holdSamples = ((sampleRate * (holdTimeMs.coerceAtLeast(0.0) / 1000.0)).roundToInt()).coerceAtLeast(0)
    private var holdCounter = 0
    private var duckEnvelope = 0f

    fun currentRms(): Float = sqrt((runningSqSum / rmsWindowSamples.toDouble()).coerceAtLeast(0.0)).toFloat()

    /**
     * Feeds one vocal sample and returns the BGM ducking gain in `[duckedGain, pauseGain]`.
     */
    fun stepAndComputeBgmGain(vocalSample: Float): Float {
        val sq = vocalSample.toDouble() * vocalSample.toDouble()
        runningSqSum = (runningSqSum - ringSq[ringIdx] + sq).coerceAtLeast(0.0)
        ringSq[ringIdx] = sq
        ringIdx = (ringIdx + 1) % rmsWindowSamples

        val rms = currentRms()
        val targetDuck = ((rms - thresholdRms) / (fullDuckRms - thresholdRms).coerceAtLeast(1e-5f))
            .coerceIn(0f, 1f)

        if (targetDuck > 0.05f) {
            holdCounter = holdSamples
        }

        if (targetDuck > duckEnvelope) {
            duckEnvelope += (targetDuck - duckEnvelope) * attackCoeff
        } else if (holdCounter > 0) {
            holdCounter--
        } else {
            duckEnvelope += (targetDuck - duckEnvelope) * releaseCoeff
        }
        return pauseGain - (pauseGain - duckedGain) * duckEnvelope
    }

    companion object {
        const val DEFAULT_ATTACK_MS = 12.0
        const val DEFAULT_RELEASE_MS = 750.0
        const val DEFAULT_HOLD_MS = 1200.0
    }
}

/**
 * -1.0 dBFS C1-smooth soft-knee brickwall ceiling limiter.
 */
object SoftKneeLimiter {
    const val CEILING_DBFS = -1.0
    const val KNEE_START_DBFS = -3.0

    val CEILING_LINEAR: Float = 10.0.pow(CEILING_DBFS / 20.0).toFloat() // ~0.891251
    val KNEE_THRESHOLD_LINEAR: Float = 10.0.pow(KNEE_START_DBFS / 20.0).toFloat() // ~0.707946

    fun limitSample(x: Float): Float {
        val mag = abs(x)
        if (mag <= KNEE_THRESHOLD_LINEAR) return x
        val headroom = (CEILING_LINEAR - KNEE_THRESHOLD_LINEAR).coerceAtLeast(1e-5f)
        val excess = (mag - KNEE_THRESHOLD_LINEAR) / headroom
        val compressed = KNEE_THRESHOLD_LINEAR + headroom * tanh(excess.toDouble()).toFloat()
        val bounded = compressed.coerceAtMost(CEILING_LINEAR)
        return if (x >= 0f) bounded else -bounded
    }

    /**
     * Stereo-linked soft-knee limiting preserves center/stereo balance without image shift.
     */
    fun computeStereoLinkedGain(left: Float, right: Float): Float {
        val peak = maxOf(abs(left), abs(right))
        if (peak <= KNEE_THRESHOLD_LINEAR || peak < 1e-9f) return 1.0f
        val limitedPeak = limitSample(peak)
        return (limitedPeak / peak).coerceIn(0f, 1f)
    }
}

/**
 * Zero-click buffer conditioning:
 *  - Subtracts mean DC offset so buffer endpoints center cleanly on zero
 *  - Applies C1-smooth half-cosine fade-in & fade-out ramps (`0.5 * (1 - cos(PI * t))`)
 */
object AudioDeClickProcessor {
    const val SCENE_DECLICK_FADE_MS = 12.0
    const val SFX_DECLICK_FADE_MS = 35.0
    const val MASTER_FADE_IN_MS = 15.0
    const val MASTER_FADE_OUT_MS = 25.0

    const val TTS_MIN_DURATION_FOR_TRIM_MS = 300.0
    const val TTS_RELEASE_TRIM_MS = 65.0
    const val TTS_SPEECH_ACTIVE_THRESHOLD = 0.008f
    const val TTS_NATURAL_DECAY_HOLD_MS = 40.0
    const val TTS_END_FADE_OUT_MS = 45.0

    fun fadeSamplesForMs(sampleRate: Int, durationMs: Double): Int {
        if (sampleRate <= 0 || durationMs <= 0.0) return 0
        return ((durationMs / 1000.0) * sampleRate.toDouble()).roundToInt().coerceAtLeast(0)
    }

    fun cosineFadeInGain(indexFromStart: Int, fadeSamples: Int): Float {
        if (fadeSamples <= 0 || indexFromStart >= fadeSamples) return 1.0f
        if (indexFromStart <= 0 || fadeSamples == 1) return 0.0f
        return (0.5 * (1.0 - cos((PI * indexFromStart.toDouble()) / (fadeSamples - 1).toDouble()))).toFloat()
    }

    fun cosineFadeOutGain(distanceFromEnd: Int, fadeSamples: Int): Float {
        if (fadeSamples <= 0 || distanceFromEnd >= fadeSamples) return 1.0f
        if (distanceFromEnd <= 0 || fadeSamples == 1) return 0.0f
        return (0.5 * (1.0 - cos((PI * distanceFromEnd.toDouble()) / (fadeSamples - 1).toDouble()))).toFloat()
    }

    fun removeDcOffsetInPlace(samples: FloatArray) {
        if (samples.isEmpty()) return
        var sum = 0.0
        for (s in samples) {
            sum += s.toDouble()
        }
        val mean = sum / samples.size.toDouble()
        if (abs(mean) < 1e-12) return
        for (i in samples.indices) {
            samples[i] = (samples[i].toDouble() - mean).toFloat()
        }
    }

    /**
     * Trims the trailing 65 ms hardware/engine release click (when duration > 300 ms),
     * detects the last active speech sample (|sample| > 0.008), keeps 40 ms of natural decay,
     * applies a smooth 45 ms half-cosine fade-out down to 0.0f, and zeroes out all remaining
     * trailing samples BEFORE WSOLA pitch shifting or Biquad EQ.
     */
    fun trimTtsReleaseThumpAndFadeInPlace(
        samples: FloatArray,
        sampleRate: Int = AudioPcmStitcher.MASTER_SAMPLE_RATE,
        minDurationMs: Double = TTS_MIN_DURATION_FOR_TRIM_MS,
        trimTrailingMs: Double = TTS_RELEASE_TRIM_MS,
        activeThreshold: Float = TTS_SPEECH_ACTIVE_THRESHOLD,
        keepDecayMs: Double = TTS_NATURAL_DECAY_HOLD_MS,
        fadeOutMs: Double = TTS_END_FADE_OUT_MS
    ): FloatArray {
        val n = samples.size
        if (n == 0) return samples

        val minDurationFrames = fadeSamplesForMs(sampleRate, minDurationMs)
        val trimFrames = fadeSamplesForMs(sampleRate, trimTrailingMs)
        val keepDecayFrames = fadeSamplesForMs(sampleRate, keepDecayMs)
        val fadeOutFrames = fadeSamplesForMs(sampleRate, fadeOutMs)

        val searchLimit = if (n > minDurationFrames && trimFrames in 1 until n) {
            n - trimFrames
        } else {
            n
        }
        for (i in searchLimit until n) {
            samples[i] = 0.0f
        }

        if (searchLimit > 0) {
            var sum = 0.0
            for (i in 0 until searchLimit) {
                sum += samples[i].toDouble()
            }
            val mean = sum / searchLimit.toDouble()
            if (abs(mean) >= 1e-12) {
                for (i in 0 until searchLimit) {
                    samples[i] = (samples[i].toDouble() - mean).toFloat()
                }
            }
        }

        var lastActiveIdx = -1
        for (i in (searchLimit - 1) downTo 0) {
            if (abs(samples[i]) > activeThreshold) {
                lastActiveIdx = i
                break
            }
        }
        if (lastActiveIdx < 0) {
            samples.fill(0.0f)
            return samples
        }

        val fadeEnd = (lastActiveIdx + 1 + keepDecayFrames + fadeOutFrames).coerceAtMost(searchLimit)
        val effFadeFrames = minOf(fadeOutFrames, fadeEnd)
        val fadeStart = fadeEnd - effFadeFrames
        for (i in fadeStart until fadeEnd) {
            val distFromEnd = fadeEnd - 1 - i
            samples[i] *= cosineFadeOutGain(distFromEnd, effFadeFrames)
        }
        for (i in fadeEnd until n) {
            samples[i] = 0.0f
        }
        return samples
    }

    fun trimTtsReleaseThumpAndFade(
        samples: FloatArray,
        sampleRate: Int = AudioPcmStitcher.MASTER_SAMPLE_RATE,
        minDurationMs: Double = TTS_MIN_DURATION_FOR_TRIM_MS,
        trimTrailingMs: Double = TTS_RELEASE_TRIM_MS,
        activeThreshold: Float = TTS_SPEECH_ACTIVE_THRESHOLD,
        keepDecayMs: Double = TTS_NATURAL_DECAY_HOLD_MS,
        fadeOutMs: Double = TTS_END_FADE_OUT_MS
    ): FloatArray = trimTtsReleaseThumpAndFadeInPlace(
        samples = samples.copyOf(),
        sampleRate = sampleRate,
        minDurationMs = minDurationMs,
        trimTrailingMs = trimTrailingMs,
        activeThreshold = activeThreshold,
        keepDecayMs = keepDecayMs,
        fadeOutMs = fadeOutMs
    )

    fun trimTtsReleaseThumpAndFadePcm16Mono(
        pcm16Bytes: ByteArray,
        sampleRate: Int = AudioPcmStitcher.TARGET_SAMPLE_RATE
    ): ByteArray {
        val sampleCount = pcm16Bytes.size / 2
        if (sampleCount <= 0) return pcm16Bytes.copyOf()
        val inShorts = ShortArray(sampleCount)
        ByteBuffer.wrap(pcm16Bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(inShorts)
        val floats = FloatArray(sampleCount) { i -> inShorts[i] / 32768f }
        trimTtsReleaseThumpAndFadeInPlace(samples = floats, sampleRate = sampleRate)
        val outBytes = ByteArray(sampleCount * 2)
        val outBuf = ByteBuffer.wrap(outBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        for (i in 0 until sampleCount) {
            val s = (floats[i] * 32767f)
                .roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            outBuf.put(i, s.toShort())
        }
        return outBytes
    }

    fun applyCosineFadesInPlace(
        samples: FloatArray,
        fadeInSamples: Int,
        fadeOutSamples: Int
    ) {
        val n = samples.size
        if (n == 0) return
        val effIn = if (n == 1) 0 else fadeInSamples.coerceIn(0, n / 2)
        val effOut = fadeOutSamples.coerceIn(0, (n - effIn).coerceAtLeast(0))

        for (i in 0 until effIn) {
            samples[i] *= cosineFadeInGain(i, effIn)
        }
        for (d in 0 until effOut) {
            val idx = n - 1 - d
            samples[idx] *= cosineFadeOutGain(d, effOut)
        }
    }

    fun removeDcAndApplyCosineFadesInPlace(
        samples: FloatArray,
        sampleRate: Int = AudioPcmStitcher.MASTER_SAMPLE_RATE,
        fadeInMs: Double = SCENE_DECLICK_FADE_MS,
        fadeOutMs: Double = SCENE_DECLICK_FADE_MS
    ): FloatArray {
        if (samples.isEmpty()) return samples
        removeDcOffsetInPlace(samples)
        applyCosineFadesInPlace(
            samples = samples,
            fadeInSamples = fadeSamplesForMs(sampleRate, fadeInMs),
            fadeOutSamples = fadeSamplesForMs(sampleRate, fadeOutMs)
        )
        return samples
    }

    fun removeDcAndApplyCosineFades(
        samples: FloatArray,
        sampleRate: Int = AudioPcmStitcher.MASTER_SAMPLE_RATE,
        fadeInMs: Double = SCENE_DECLICK_FADE_MS,
        fadeOutMs: Double = SCENE_DECLICK_FADE_MS
    ): FloatArray {
        val copy = samples.copyOf()
        return removeDcAndApplyCosineFadesInPlace(
            samples = copy,
            sampleRate = sampleRate,
            fadeInMs = fadeInMs,
            fadeOutMs = fadeOutMs
        )
    }

    fun removeDcAndApplyCosineFadesPcm16Mono(
        pcm16Bytes: ByteArray,
        sampleRate: Int = AudioPcmStitcher.TARGET_SAMPLE_RATE,
        fadeInMs: Double = SCENE_DECLICK_FADE_MS,
        fadeOutMs: Double = SCENE_DECLICK_FADE_MS
    ): ByteArray {
        val sampleCount = pcm16Bytes.size / 2
        if (sampleCount <= 0) return pcm16Bytes.copyOf()
        val inShorts = ShortArray(sampleCount)
        ByteBuffer.wrap(pcm16Bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(inShorts)
        val floats = FloatArray(sampleCount) { i -> inShorts[i] / 32768f }
        removeDcAndApplyCosineFadesInPlace(
            samples = floats,
            sampleRate = sampleRate,
            fadeInMs = fadeInMs,
            fadeOutMs = fadeOutMs
        )
        val outBytes = ByteArray(sampleCount * 2)
        val outBuf = ByteBuffer.wrap(outBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        for (i in 0 until sampleCount) {
            val s = (floats[i] * 32767f)
                .roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            outBuf.put(i, s.toShort())
        }
        return outBytes
    }
}
