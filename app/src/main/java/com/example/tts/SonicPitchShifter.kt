package com.example.tts

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure-Kotlin duration-preserving WSOLA (Waveform Similarity Overlap-Add) pitch shifter.
 *
 * Shifts pitch by [semitones] without changing output sample count/duration:
 *  1) Time-scale the waveform by `pitchFactor = 2^(semitones / 12)` via WSOLA
 *     (Hann-windowed 50% OLA with normalized cross-correlation phase alignment).
 *  2) Resample the time-scaled intermediate back to the exact input frame count
 *     using Catmull-Rom cubic interpolation so duration stays bit-exact to input.
 */
object SonicPitchShifter {

    const val MIN_SEMITONES = -1.5f
    const val MAX_SEMITONES = 1.0f
    private const val BYPASS_EPSILON = 1e-4f

    fun semitonesToPitchFactor(semitones: Float): Double {
        val clamped = semitones.coerceIn(MIN_SEMITONES, MAX_SEMITONES)
        return 2.0.pow(clamped.toDouble() / 12.0)
    }

    fun shiftPitchMono(
        samples: FloatArray,
        sampleRate: Int = 48000,
        semitones: Float
    ): FloatArray {
        val clampedSemitones = semitones.coerceIn(MIN_SEMITONES, MAX_SEMITONES)
        if (samples.isEmpty() || samples.size < 64 || abs(clampedSemitones) < BYPASS_EPSILON) {
            return samples.copyOf()
        }
        val safeRate = sampleRate.coerceAtLeast(8000)
        val pitchFactor = semitonesToPitchFactor(clampedSemitones)
        val stretchedLen = (samples.size * pitchFactor).roundToInt().coerceAtLeast(samples.size.coerceAtMost(32))
        val timeScaled = wsolaTimeScale(
            input = samples,
            sampleRate = safeRate,
            targetLength = stretchedLen
        )
        return resampleCubicExactLength(
            src = timeScaled,
            targetLength = samples.size
        )
    }

    fun shiftPitchPcm16Mono(
        pcm16Bytes: ByteArray,
        sampleRate: Int = 48000,
        semitones: Float
    ): ByteArray {
        val clampedSemitones = semitones.coerceIn(MIN_SEMITONES, MAX_SEMITONES)
        if (pcm16Bytes.size < 128 || abs(clampedSemitones) < BYPASS_EPSILON) {
            return pcm16Bytes.copyOf()
        }
        val count = pcm16Bytes.size / 2
        val inShorts = ShortArray(count)
        ByteBuffer.wrap(pcm16Bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(inShorts)
        val floats = FloatArray(count) { i -> inShorts[i] / 32768f }
        val shifted = shiftPitchMono(floats, sampleRate = sampleRate, semitones = clampedSemitones)
        val outBytes = ByteArray(shifted.size * 2)
        val outBuf = ByteBuffer.wrap(outBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        for (i in shifted.indices) {
            val s = (shifted[i] * 32767f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            outBuf.put(i, s.toShort())
        }
        return outBytes
    }

    /**
     * WSOLA time-scaling to [targetLength] without changing pitch.
     */
    internal fun wsolaTimeScale(
        input: FloatArray,
        sampleRate: Int,
        targetLength: Int
    ): FloatArray {
        val nIn = input.size
        if (nIn < 64 || targetLength <= 0 || targetLength == nIn) {
            return input.copyOf()
        }

        // 30 ms analysis/synthesis window, guaranteed even for exact 50% overlap-add
        val desiredWin = ((sampleRate * 0.030).roundToInt() and 0x7FFFFFFE).coerceIn(32, maxOf(32, nIn / 2 and 0x7FFFFFFE))
        val winSize = desiredWin.coerceAtLeast(32)
        val hopSyn = winSize / 2
        val hopAna = (hopSyn.toDouble() * nIn.toDouble()) / targetLength.toDouble()
        val searchRadius = ((sampleRate * 0.012).roundToInt()).coerceIn(8, hopSyn)

        val window = FloatArray(winSize) { k ->
            (0.5 * (1.0 - cos((2.0 * PI * k) / winSize))).toFloat()
        }

        val out = FloatArray(targetLength)
        val weightSum = FloatArray(targetLength)

        var synPos = 0
        var prevAnaPos = 0
        var frameIdx = 0

        while (synPos < targetLength) {
            val nominalAna = (frameIdx * hopAna).roundToInt().coerceIn(0, (nIn - winSize).coerceAtLeast(0))
            val bestAna = if (frameIdx == 0) {
                0
            } else {
                val naturalContinuation = (prevAnaPos + hopSyn).coerceIn(0, (nIn - hopSyn).coerceAtLeast(0))
                findBestWsolaOffset(
                    input = input,
                    referenceStart = naturalContinuation,
                    nominalStart = nominalAna,
                    searchRadius = searchRadius,
                    compareLen = hopSyn,
                    winSize = winSize
                )
            }

            val copyCount = minOf(winSize, targetLength - synPos, nIn - bestAna)
            for (k in 0 until copyCount) {
                val w = window[k]
                out[synPos + k] += input[bestAna + k] * w
                weightSum[synPos + k] += w
            }

            prevAnaPos = bestAna
            synPos += hopSyn
            frameIdx++
        }

        for (i in out.indices) {
            val w = weightSum[i]
            if (w > 1e-4f) {
                out[i] = (out[i] / w).coerceIn(-1.0f, 1.0f)
            }
        }
        return out
    }

    private fun findBestWsolaOffset(
        input: FloatArray,
        referenceStart: Int,
        nominalStart: Int,
        searchRadius: Int,
        compareLen: Int,
        winSize: Int
    ): Int {
        val maxStart = (input.size - winSize).coerceAtLeast(0)
        if (maxStart == 0 || referenceStart + compareLen > input.size) {
            return nominalStart.coerceIn(0, maxStart)
        }

        val minCand = (nominalStart - searchRadius).coerceIn(0, maxStart)
        val maxCand = (nominalStart + searchRadius).coerceIn(0, maxStart)
        if (minCand >= maxCand) return nominalStart.coerceIn(0, maxStart)

        var refEnergy = 0.0
        for (k in 0 until compareLen step 2) {
            val r = input[referenceStart + k].toDouble()
            refEnergy += r * r
        }
        if (refEnergy < 1e-8) {
            return nominalStart.coerceIn(0, maxStart)
        }

        var bestPos = nominalStart.coerceIn(minCand, maxCand)
        var bestScore = Double.NEGATIVE_INFINITY

        // Coarse-to-fine search keeps CPU low while hitting exact pitch-period alignment
        var cand = minCand
        while (cand <= maxCand) {
            var dot = 0.0
            var candEnergy = 0.0
            for (k in 0 until compareLen step 2) {
                val r = input[referenceStart + k].toDouble()
                val c = input[cand + k].toDouble()
                dot += r * c
                candEnergy += c * c
            }
            val denom = sqrt(refEnergy * candEnergy) + 1e-9
            val ncc = dot / denom
            if (ncc > bestScore) {
                bestScore = ncc
                bestPos = cand
            }
            cand += 2
        }

        var refEnergyFull = 0.0
        for (k in 0 until compareLen) {
            val r = input[referenceStart + k].toDouble()
            refEnergyFull += r * r
        }
        val refineMin = (bestPos - 2).coerceIn(minCand, maxCand)
        val refineMax = (bestPos + 2).coerceIn(minCand, maxCand)
        for (cPos in refineMin..refineMax) {
            var dot = 0.0
            var candEnergy = 0.0
            for (k in 0 until compareLen) {
                val r = input[referenceStart + k].toDouble()
                val c = input[cPos + k].toDouble()
                dot += r * c
                candEnergy += c * c
            }
            val denom = sqrt(refEnergyFull * candEnergy) + 1e-9
            val ncc = dot / denom
            if (ncc > bestScore) {
                bestScore = ncc
                bestPos = cPos
            }
        }
        return bestPos
    }

    /**
     * Catmull-Rom cubic interpolation to match [targetLength] samples exactly.
     */
    internal fun resampleCubicExactLength(
        src: FloatArray,
        targetLength: Int
    ): FloatArray {
        if (src.isEmpty() || targetLength <= 0) return FloatArray(0)
        if (src.size == targetLength) return src.copyOf()
        if (src.size == 1) return FloatArray(targetLength) { src[0] }

        val out = FloatArray(targetLength)
        val lastIdx = src.size - 1
        val ratio = if (targetLength > 1) {
            (src.size - 1).toDouble() / (targetLength - 1).toDouble()
        } else {
            0.0
        }

        for (i in 0 until targetLength) {
            val pos = i * ratio
            val idx1 = pos.toInt().coerceIn(0, lastIdx)
            val t = (pos - idx1).toFloat()
            val y0 = src[(idx1 - 1).coerceIn(0, lastIdx)]
            val y1 = src[idx1]
            val y2 = src[(idx1 + 1).coerceIn(0, lastIdx)]
            val y3 = src[(idx1 + 2).coerceIn(0, lastIdx)]

            val a0 = -0.5f * y0 + 1.5f * y1 - 1.5f * y2 + 0.5f * y3
            val a1 = y0 - 2.5f * y1 + 2.0f * y2 - 0.5f * y3
            val a2 = -0.5f * y0 + 0.5f * y2
            val a3 = y1

            val sample = ((a0 * t + a1) * t + a2) * t + a3
            out[i] = sample.coerceIn(-1.0f, 1.0f)
        }
        return out
    }
}
