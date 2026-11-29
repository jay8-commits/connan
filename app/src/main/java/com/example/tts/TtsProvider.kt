package com.example.tts

import com.example.model.ElevenLabsKeyEntry
import com.example.model.PronunciationEntry
import com.example.model.TtsProviderType
import java.io.File

data class TtsSynthesisRequest(
    val sceneText: String,
    val speaker: String = "",
    val previousText: String? = null,
    val nextText: String? = null,
    val speed: Float = 1.0f,
    val voice: String,
    val tempDir: File,
    val pronunciationDictionary: List<PronunciationEntry> = emptyList()
)

interface TtsProvider {
    val providerType: TtsProviderType
    suspend fun synthesize(request: TtsSynthesisRequest): TtsSynthesisOutput
}

class ElevenLabsTtsProvider(
    private val client: ElevenLabsClient,
    private val keyPoolProvider: suspend () -> List<ElevenLabsKeyEntry>,
    private val ttsBaseUrl: String,
    private val ttsModelId: String,
    private val onKeyStatusUpdate: suspend (ElevenLabsKeyEntry) -> Unit
) : TtsProvider {

    override val providerType: TtsProviderType = TtsProviderType.ELEVEN_LABS

    override suspend fun synthesize(request: TtsSynthesisRequest): TtsSynthesisOutput {
        return client.synthesizeScene(
            rawTagalogNarration = request.sceneText,
            voiceId = request.voice,
            keyPool = keyPoolProvider(),
            tempCacheDir = request.tempDir,
            customDictionary = request.pronunciationDictionary,
            previousText = request.previousText,
            nextText = request.nextText,
            ttsBaseUrl = ttsBaseUrl,
            ttsModelId = ttsModelId,
            narrationSpeed = request.speed,
            onKeyStatusUpdate = onKeyStatusUpdate
        )
    }
}
