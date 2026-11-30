package com.example.render

import com.example.model.TimelineScene
import com.example.model.WordTiming
import java.util.Locale
import kotlin.math.roundToLong

/**
 * Pure-Kotlin SubRip (.srt) subtitle sidecar generator using measured scene/word timings.
 * Produces standard UTF-8 SRT cues even when burned-in video captions are turned off.
 */
object SrtSubtitleGenerator {

    private const val MAX_WORDS_PER_CUE = 8
    private const val MAX_CHARS_PER_CUE = 48

    data class SrtCue(
        val index: Int,
        val startMs: Long,
        val endMs: Long,
        val text: String
    )

    fun formatSrtTimestamp(ms: Double): String {
        val totalMs = ms.coerceAtLeast(0.0).roundToLong()
        val hours = totalMs / 3_600_000L
        val minutes = (totalMs % 3_600_000L) / 60_000L
        val seconds = (totalMs % 60_000L) / 1_000L
        val millis = totalMs % 1_000L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, minutes, seconds, millis)
    }

    fun buildCues(scenes: List<TimelineScene>): List<SrtCue> {
        if (scenes.isEmpty()) return emptyList()
        val cues = mutableListOf<SrtCue>()
        var nextIndex = 1
        var prevCueEndMs = 0L

        for (ts in scenes) {
            val sceneStart = ts.startMs.coerceAtLeast(0.0).roundToLong()
            val sceneEnd = ts.endMs.coerceAtLeast(ts.startMs + 250.0).roundToLong()
            val sceneWords = resolveCleanWordsForScene(ts, sceneStart, sceneEnd)
            if (sceneWords.isEmpty()) continue

            val chunks = chunkWordsForSrt(sceneWords)
            for (chunk in chunks) {
                val rawStart = chunk.first().startMs.roundToLong()
                val rawEnd = chunk.last().endMs.roundToLong()
                val cueStart = maxOf(prevCueEndMs, rawStart, sceneStart).coerceAtMost(sceneEnd - 100L)
                val cueEnd = maxOf(cueStart + 120L, rawEnd).coerceAtMost(maxOf(sceneEnd, cueStart + 120L))
                val text = chunk.joinToString(" ") { it.word.trim() }.trim()
                if (text.isNotEmpty()) {
                    cues.add(
                        SrtCue(
                            index = nextIndex++,
                            startMs = cueStart,
                            endMs = cueEnd,
                            text = text
                        )
                    )
                    prevCueEndMs = cueEnd
                }
            }
        }
        return cues
    }

    fun generateSrtContent(scenes: List<TimelineScene>): String {
        val cues = buildCues(scenes)
        if (cues.isEmpty()) return ""
        return buildString {
            cues.forEachIndexed { idx, cue ->
                if (idx > 0) append("\n\n")
                append(cue.index)
                append('\n')
                append(formatSrtTimestamp(cue.startMs.toDouble()))
                append(" --> ")
                append(formatSrtTimestamp(cue.endMs.toDouble()))
                append('\n')
                append(cue.text)
            }
            append('\n')
        }
    }

    private fun resolveCleanWordsForScene(
        ts: TimelineScene,
        sceneStartMs: Long,
        sceneEndMs: Long
    ): List<WordTiming> {
        val sanitized = KaraokeCaptionRenderer.sanitizeCaptionWordTimings(ts.wordTimings)
        if (sanitized.isNotEmpty()) {
            return sanitized
        }
        val tokens = KaraokeCaptionRenderer.extractCleanCaptionTokens(ts.scene.tagalogNarration)
        if (tokens.isEmpty()) return emptyList()
        val spanMs = (sceneEndMs - sceneStartMs).coerceAtLeast(250L).toDouble()
        val stepMs = spanMs / tokens.size.toDouble()
        return tokens.mapIndexed { idx, token ->
            WordTiming(
                word = token,
                startMs = sceneStartMs + idx * stepMs,
                endMs = sceneStartMs + (idx + 1) * stepMs
            )
        }
    }

    private fun chunkWordsForSrt(words: List<WordTiming>): List<List<WordTiming>> {
        if (words.isEmpty()) return emptyList()
        val result = mutableListOf<List<WordTiming>>()
        var current = mutableListOf<WordTiming>()
        var currentChars = 0

        for (w in words) {
            val tokenLen = w.word.length
            val projectedChars = if (current.isEmpty()) tokenLen else currentChars + 1 + tokenLen
            val shouldBreak = current.isNotEmpty() && (
                current.size >= MAX_WORDS_PER_CUE ||
                    projectedChars > MAX_CHARS_PER_CUE
                )
            if (shouldBreak) {
                result.add(current)
                current = mutableListOf()
                currentChars = 0
            }
            current.add(w)
            currentChars = if (currentChars == 0) tokenLen else currentChars + 1 + tokenLen

            val endsSentence = w.word.endsWith(".") || w.word.endsWith("!") || w.word.endsWith("?")
            if (endsSentence && current.size >= 3) {
                result.add(current)
                current = mutableListOf()
                currentChars = 0
            }
        }
        if (current.isNotEmpty()) {
            result.add(current)
        }
        return result
    }
}
