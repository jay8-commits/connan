package com.example.tts

import com.example.model.DEFAULT_SECONDARY_SPEAKERS
import com.example.model.PronunciationEntry
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Pure, unit-testable helpers shared across TTS providers:
 * - Tag stripping (`[audio tags]`, `(stage directions)`, `*asterisk actions*`)
 * - XML escaping & SSML prosody rate formatting
 * - Sentence-boundary splitting for long inputs
 * - Case-insensitive secondary speaker resolution
 * - WAV container wrapper for 44.1kHz mono PCM
 */
object TtsTextUtils {

    private val BRACKET_TAG_REGEX = Regex("\\[[^\\]\\r\\n]+\\]")
    private val PAREN_STAGE_REGEX = Regex("\\([^\\)\\r\\n]+\\)")
    private val ASTERISK_ACTION_REGEX = Regex("\\*[^*\\r\\n]+\\*")
    private val SPACE_BEFORE_PUNCT_REGEX = Regex("\\s+([,.;!?])")

    /**
     * Strips `[bracketed audio tags]`, `(stage directions)`, and `*asterisk actions*`
     * from narration text and collapses extra whitespace.
     */
    fun stripTagsForSpokenText(raw: String): String {
        if (raw.isBlank()) return ""
        var cleaned = BRACKET_TAG_REGEX.replace(raw, " ")
        cleaned = PAREN_STAGE_REGEX.replace(cleaned, " ")
        cleaned = ASTERISK_ACTION_REGEX.replace(cleaned, " ")
        cleaned = cleaned.replace(Regex("\\s+"), " ").trim()
        cleaned = SPACE_BEFORE_PUNCT_REGEX.replace(cleaned, "$1")
        return cleaned.trim()
    }

    fun extractCleanedWordTokens(cleanedText: String): List<String> {
        val trimmed = cleanedText.trim()
        if (trimmed.isEmpty()) return emptyList()
        return trimmed.split(Regex("\\s+")).filter { it.isNotBlank() }
    }

    /**
     * Strips inline performance/stage tags so captions and speech originate from the exact
     * same cleaned word list, then applies the Tagalog phonetic normalizer and custom
     * pronunciation dictionary for speech synthesis.
     */
    fun prepareCleanedSpeechAndDisplayWords(
        rawText: String,
        customDictionary: List<PronunciationEntry> = emptyList()
    ): Pair<String, List<String>> {
        val cleaned = stripTagsForSpokenText(rawText)
        val displayWords = extractCleanedWordTokens(cleaned)
        require(displayWords.isNotEmpty()) {
            "Narration has no spoken words after stripping stage tags."
        }
        val normalized = TagalogPhoneticNormalizer.sanitizeDigitsForTts(
            TagalogPhoneticNormalizer.normalize(cleaned, customDictionary)
        )
        val speechText = normalized.ifBlank { cleaned }
        return speechText to displayWords
    }

    fun escapeXml(text: String): String {
        if (text.isEmpty()) return ""
        val sb = StringBuilder(text.length + 16)
        for (ch in text) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun formatSsmlProsodyRate(speed: Float): String {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        val pct = ((clamped - 1.0f) * 100f).roundToInt()
        return if (pct >= 0) "+$pct%" else "$pct%"
    }

    /**
     * Splits [text] into non-empty chunks each no longer than [maxChars], preferring
     * sentence boundaries (`. ! ?`), then clause boundaries (`, ; :`), then whitespace.
     */
    fun splitTextBySentenceBoundaries(text: String, maxChars: Int): List<String> {
        val trimmed = text.replace(Regex("\\s+"), " ").trim()
        if (trimmed.isEmpty()) return emptyList()
        val limit = maxChars.coerceAtLeast(1)
        if (trimmed.length <= limit) return listOf(trimmed)

        val sentences = trimmed.split(Regex("(?<=[.!?。！？])\\s+")).filter { it.isNotBlank() }
        val result = mutableListOf<String>()
        val current = StringBuilder()

        fun flushCurrent() {
            if (current.isNotEmpty()) {
                result.add(current.toString().trim())
                current.setLength(0)
            }
        }

        for (sentence in sentences) {
            val s = sentence.trim()
            if (s.isEmpty()) continue
            if (s.length <= limit) {
                val needed = if (current.isEmpty()) s.length else current.length + 1 + s.length
                if (needed <= limit) {
                    if (current.isNotEmpty()) current.append(' ')
                    current.append(s)
                } else {
                    flushCurrent()
                    current.append(s)
                }
            } else {
                flushCurrent()
                splitOverlongSentence(s, limit, result)
            }
        }
        flushCurrent()
        return result
    }

    private fun splitOverlongSentence(
        sentence: String,
        limit: Int,
        out: MutableList<String>
    ) {
        val clauses = sentence.split(Regex("(?<=[,;:])\\s+")).filter { it.isNotBlank() }
        val current = StringBuilder()

        fun flush() {
            if (current.isNotEmpty()) {
                out.add(current.toString().trim())
                current.setLength(0)
            }
        }

        for (clause in clauses) {
            val c = clause.trim()
            if (c.length <= limit) {
                val needed = if (current.isEmpty()) c.length else current.length + 1 + c.length
                if (needed <= limit) {
                    if (current.isNotEmpty()) current.append(' ')
                    current.append(c)
                } else {
                    flush()
                    current.append(c)
                }
            } else {
                flush()
                splitByWords(c, limit, out)
            }
        }
        flush()
    }

    private fun splitByWords(
        text: String,
        limit: Int,
        out: MutableList<String>
    ) {
        val words = text.split(Regex("\\s+")).filter { it.isNotBlank() }
        val current = StringBuilder()

        fun flush() {
            if (current.isNotEmpty()) {
                out.add(current.toString().trim())
                current.setLength(0)
            }
        }

        for (word in words) {
            if (word.length <= limit) {
                val needed = if (current.isEmpty()) word.length else current.length + 1 + word.length
                if (needed <= limit) {
                    if (current.isNotEmpty()) current.append(' ')
                    current.append(word)
                } else {
                    flush()
                    current.append(word)
                }
            } else {
                flush()
                var idx = 0
                while (idx < word.length) {
                    val end = (idx + limit).coerceAtMost(word.length)
                    out.add(word.substring(idx, end))
                    idx = end
                }
            }
        }
        flush()
    }

    fun isSecondarySpeaker(
        speaker: String?,
        secondarySpeakers: Collection<String> = DEFAULT_SECONDARY_SPEAKERS
    ): Boolean {
        val cleanSpeaker = speaker?.trim().orEmpty()
        if (cleanSpeaker.isEmpty()) return false
        return secondarySpeakers.any { entry ->
            val cleanEntry = entry.trim()
            cleanEntry.isNotEmpty() && cleanEntry.equals(cleanSpeaker, ignoreCase = true)
        }
    }

    @JvmOverloads
    fun resolveVoiceForSpeaker(
        speaker: String?,
        primaryVoice: String,
        secondaryVoice: String,
        secondarySpeakers: Collection<String> = DEFAULT_SECONDARY_SPEAKERS,
        extraVoiceBindings: List<Pair<Collection<String>, String>> = emptyList()
    ): String {
        val cleanPrimary = primaryVoice.replace("\r", "").replace("\n", "").trim()
        val cleanSecondary = secondaryVoice.replace("\r", "").replace("\n", "").trim()
        val cleanSpeaker = speaker?.trim().orEmpty()
        if (cleanSpeaker.isEmpty()) return cleanPrimary

        for ((aliases, rawExtraVoice) in extraVoiceBindings) {
            val cleanExtraVoice = rawExtraVoice.replace("\r", "").replace("\n", "").trim()
            if (cleanExtraVoice.isBlank()) continue
            val matched = aliases.any { entry ->
                val cleanEntry = entry.trim()
                cleanEntry.isNotEmpty() && cleanEntry.equals(cleanSpeaker, ignoreCase = true)
            }
            if (matched) return cleanExtraVoice
        }

        return if (isSecondarySpeaker(cleanSpeaker, secondarySpeakers) && cleanSecondary.isNotBlank()) {
            cleanSecondary
        } else {
            cleanPrimary
        }
    }

    fun buildWavFromPcm44100Mono(pcmBytes: ByteArray): ByteArray {
        val totalDataLen = pcmBytes.size
        val totalRiffLen = totalDataLen + 36
        val sampleRate = AudioPcmStitcher.TARGET_SAMPLE_RATE
        val channels = AudioPcmStitcher.TARGET_CHANNELS
        val byteRate = sampleRate * channels * 2

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put('R'.code.toByte())
            put('I'.code.toByte())
            put('F'.code.toByte())
            put('F'.code.toByte())
            putInt(totalRiffLen)
            put('W'.code.toByte())
            put('A'.code.toByte())
            put('V'.code.toByte())
            put('E'.code.toByte())
            put('f'.code.toByte())
            put('m'.code.toByte())
            put('t'.code.toByte())
            put(' '.code.toByte())
            putInt(16) // PCM chunk size
            putShort(1.toShort()) // PCM format
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort((channels * 2).toShort())
            putShort(16.toShort())
            put('d'.code.toByte())
            put('a'.code.toByte())
            put('t'.code.toByte())
            put('a'.code.toByte())
            putInt(totalDataLen)
        }.array()

        return ByteArrayOutputStream(44 + totalDataLen).apply {
            write(header)
            write(pcmBytes)
        }.toByteArray()
    }
}
