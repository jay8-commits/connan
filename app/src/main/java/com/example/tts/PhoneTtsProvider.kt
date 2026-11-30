package com.example.tts

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.example.model.PhoneTtsVoiceInfo
import com.example.model.TtsProviderType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class PhoneTtsProvider(
    private val context: Context,
    private val audioDecoder: (ByteArray, Boolean, File) -> ByteArray = AudioPcmStitcher::decodeAudioBytesToPcm44100Mono
) : TtsProvider {

    override val providerType: TtsProviderType = TtsProviderType.PHONE_VOICE

    override suspend fun synthesize(request: TtsSynthesisRequest): TtsSynthesisOutput = withContext(Dispatchers.IO) {
        val (normalizedSpeech, displayWords) = TtsTextUtils.prepareCleanedSpeechAndDisplayWords(
            rawText = request.sceneText,
            customDictionary = request.pronunciationDictionary
        )

        val tts = createAndAwaitTts(context)
        try {
            val filipinoVoices = filterFilipinoVoices(tts.voices)
            if (filipinoVoices.isEmpty()) {
                throw IOException(NO_FILIPINO_VOICE_MESSAGE)
            }

            val requestedName = request.voice.replace("\r", "").replace("\n", "").trim()
            val chosenVoice = filipinoVoices.firstOrNull { it.name.equals(requestedName, ignoreCase = true) }
                ?: filipinoVoices.first()
            tts.voice = chosenVoice
            tts.setSpeechRate(request.speed.coerceIn(0.85f, 1.15f))

            val maxLen = TextToSpeech.getMaxSpeechInputLength().coerceIn(200, 3800)
            val chunks = TtsTextUtils.splitTextBySentenceBoundaries(normalizedSpeech, maxLen)
            if (chunks.isEmpty()) {
                throw IOException("Phone Voice: narration is empty after tag cleanup.")
            }

            val utteranceResults = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}

                override fun onDone(utteranceId: String?) {
                    utteranceId?.let { utteranceResults.remove(it)?.complete(Unit) }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    utteranceId?.let {
                        utteranceResults.remove(it)?.completeExceptionally(
                            IOException("Phone Text-to-Speech failed while synthesizing audio.")
                        )
                    }
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    utteranceId?.let {
                        utteranceResults.remove(it)?.completeExceptionally(
                            IOException("Phone Text-to-Speech error code $errorCode.")
                        )
                    }
                }
            })

            val combinedPcm = ByteArrayOutputStream()
            for ((idx, chunkText) in chunks.withIndex()) {
                currentCoroutineContext().ensureActive()
                val utteranceId = "twis_tts_${idx}_${UUID.randomUUID()}"
                val tempWav = File(request.tempDir, "$utteranceId.wav")
                val doneDeferred = CompletableDeferred<Unit>()
                utteranceResults[utteranceId] = doneDeferred

                try {
                    val params = Bundle().apply {
                        putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
                    }
                    val enqueueResult = tts.synthesizeToFile(chunkText, params, tempWav, utteranceId)
                    if (enqueueResult != TextToSpeech.SUCCESS) {
                        utteranceResults.remove(utteranceId)
                        throw IOException("Phone Text-to-Speech failed to start synthesis (code $enqueueResult).")
                    }

                    withTimeout(CHUNK_SYNTHESIS_TIMEOUT_MS) {
                        doneDeferred.await()
                    }

                    if (!tempWav.exists() || tempWav.length() <= 44L) {
                        throw IOException("Phone Text-to-Speech produced an empty audio file.")
                    }
                    val rawBytes = tempWav.readBytes()
                    val hasRiff = rawBytes.size > 12 &&
                        rawBytes[0] == 'R'.code.toByte() &&
                        rawBytes[1] == 'I'.code.toByte() &&
                        rawBytes[2] == 'F'.code.toByte() &&
                        rawBytes[3] == 'F'.code.toByte()
                    val rawChunkPcm = audioDecoder(rawBytes, hasRiff, request.tempDir)
                    if (rawChunkPcm.isEmpty()) {
                        throw IOException("Phone Text-to-Speech produced unreadable audio.")
                    }
                    val chunkPcm = AudioDeClickProcessor.trimTtsReleaseThumpAndFadePcm16Mono(
                        pcm16Bytes = rawChunkPcm,
                        sampleRate = AudioPcmStitcher.TARGET_SAMPLE_RATE
                    )
                    combinedPcm.write(chunkPcm)
                } finally {
                    utteranceResults.remove(utteranceId)
                    runCatching { if (tempWav.exists()) tempWav.delete() }
                }
            }

            val finalPcm = combinedPcm.toByteArray()
            val durationMs = ElevenLabsClient.calculatePcmDurationMs(finalPcm)
            if (finalPcm.isEmpty() || durationMs < 60.0) {
                throw IOException("Phone Text-to-Speech decoded audio too short (${durationMs.toInt()}ms).")
            }
            val wavBytes = TtsTextUtils.buildWavFromPcm44100Mono(finalPcm)
            val wordTimings = ElevenLabsClient.buildProportionalWordTimings(displayWords, durationMs)

            TtsSynthesisOutput(
                audioBytes = wavBytes,
                isWav = true,
                localWordTimings = wordTimings,
                keyUsed = null,
                decodedPcm44100Mono = finalPcm
            )
        } finally {
            runCatching { tts.stop() }
            runCatching { tts.shutdown() }
        }
    }

    companion object {
        const val INIT_TIMEOUT_MS = 10_000L
        const val CHUNK_SYNTHESIS_TIMEOUT_MS = 30_000L
        const val NO_FILIPINO_VOICE_MESSAGE =
            "No Filipino voice installed on this phone. Open your phone Settings -> Text-to-speech output -> Install voice data and download Filipino (Philippines)."

        suspend fun listFilipinoVoices(context: Context): Result<List<PhoneTtsVoiceInfo>> =
            withContext(Dispatchers.IO) {
                runCatching {
                    val tts = createAndAwaitTts(context)
                    try {
                        val filtered = filterFilipinoVoices(tts.voices)
                        filtered.map { voice ->
                            val tag = voice.locale?.toLanguageTag().orEmpty().ifBlank { "fil-PH" }
                            val offlineLabel = if (voice.isNetworkConnectionRequired) "Network" else "Offline"
                            val shortName = voice.name.substringAfterLast('#').ifBlank { voice.name }
                            PhoneTtsVoiceInfo(
                                name = voice.name,
                                localeTag = tag,
                                label = "$shortName ($tag • $offlineLabel)",
                                requiresNetwork = voice.isNetworkConnectionRequired
                            )
                        }
                    } finally {
                        runCatching { tts.shutdown() }
                    }
                }
            }

        internal fun isFilipinoLocale(locale: Locale?): Boolean {
            if (locale == null) return false
            val lang = locale.language.lowercase(Locale.US)
            val tag = locale.toLanguageTag().lowercase(Locale.US)
            return lang == "fil" || lang == "tl" || tag.startsWith("fil") || tag.startsWith("tl")
        }

        private fun filterFilipinoVoices(voices: Set<Voice>?): List<Voice> {
            if (voices.isNullOrEmpty()) return emptyList()
            return voices
                .filter { isFilipinoLocale(it.locale) }
                .sortedWith(
                    compareBy<Voice>(
                        { it.isNetworkConnectionRequired },
                        { !it.locale.toLanguageTag().equals("fil-PH", ignoreCase = true) },
                        { it.name.lowercase(Locale.US) }
                    )
                )
        }

        private suspend fun createAndAwaitTts(context: Context): TextToSpeech {
            val initDeferred = CompletableDeferred<Int>()
            var ttsRef: TextToSpeech? = null
            try {
                ttsRef = TextToSpeech(context.applicationContext) { status ->
                    initDeferred.complete(status)
                }
                val status = withTimeout(INIT_TIMEOUT_MS) {
                    initDeferred.await()
                }
                if (status != TextToSpeech.SUCCESS) {
                    runCatching { ttsRef.shutdown() }
                    throw IOException("Phone Text-to-Speech engine failed to initialize (status $status).")
                }
                return ttsRef
            } catch (e: Exception) {
                runCatching { ttsRef?.shutdown() }
                currentCoroutineContext().ensureActive()
                if (e is IOException) throw e
                throw IOException(
                    "Phone Text-to-Speech engine timed out or is unavailable on this device.",
                    e
                )
            }
        }
    }
}
