package com.example.tts

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.pow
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
        private val BUTTERWORTH_Q = 1.0 / sqrt(2.0)

        fun butterworthHighPass(
            sampleRate: Int = 48000,
            cutoffHz: Double = 80.0
        ): BiquadFilter {
            val w0 = (2.0 * PI * cutoffHz) / sampleRate.coerceAtLeast(8000).toDouble()
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = sinW0 / (2.0 * BUTTERWORTH_Q)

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
 * Streaming RMS auto-ducker for BGM based on sliding vocal RMS power.
 * Smoothly ducks BGM down to [duckedGain] during speech and releases to [pauseGain] during pauses.
 */
class RmsAutoDucker(
    sampleRate: Int = 48000,
    private val duckedGain: Float = AudioPcmStitcher.BGM_DUCKED_LEVEL,
    private val pauseGain: Float = AudioPcmStitcher.BGM_PAUSE_LEVEL,
    private val thresholdRms: Float = 0.015f,
    private val fullDuckRms: Float = 0.065f
) {
    private val rmsWindowSamples = ((sampleRate * 0.025).toInt()).coerceAtLeast(16)
    private val ringSq = DoubleArray(rmsWindowSamples)
    private var ringIdx = 0
    private var runningSqSum = 0.0

    private val attackCoeff = (1.0 - exp(-1.0 / (sampleRate * 0.012))).toFloat()
    private val releaseCoeff = (1.0 - exp(-1.0 / (sampleRate * 0.220))).toFloat()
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
        val coeff = if (targetDuck > duckEnvelope) attackCoeff else releaseCoeff
        duckEnvelope += (targetDuck - duckEnvelope) * coeff
        return pauseGain - (pauseGain - duckedGain) * duckEnvelope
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
