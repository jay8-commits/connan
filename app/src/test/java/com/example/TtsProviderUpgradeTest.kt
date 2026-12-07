package com.example

import com.example.model.AnimationStyle
import com.example.model.DEFAULT_SECONDARY_SPEAKERS
import com.example.model.ExtraVoiceSlot
import com.example.model.ProductionMode
import com.example.model.PronunciationEntry
import com.example.model.StudioSettings
import com.example.model.TtsProviderType
import com.example.model.VideoAspectRatio
import com.example.service.RenderBatchItem
import com.example.service.VideoGenerationService
import com.example.tts.EdgeTtsClient
import com.example.tts.EdgeTtsConstants
import com.example.tts.EdgeWordBoundary
import com.example.tts.TtsTextUtils
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.security.MessageDigest

class TtsProviderUpgradeTest {

    // ---------------------------------------------------------------------
    // 1. Edge TTS SSML builder & XML escaping
    // ---------------------------------------------------------------------

    @Test
    fun `buildSsmlPayload escapes xml characters and formats prosody rate`() {
        val ssml = EdgeTtsClient.buildSsmlPayload(
            voice = "fil-PH-BlessicaNeural",
            text = """Ang sabi ni Cat & Rat: "Ano'ng <bago>?" 'Tara!'""",
            speed = 1.15f
        )

        assertTrue(ssml.startsWith("<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='en-US'>"))
        assertTrue(ssml.contains("<voice name='fil-PH-BlessicaNeural'>"))
        assertTrue(ssml.contains("<prosody pitch='+0Hz' rate='+15%' volume='+0%'>"))
        assertTrue(ssml.contains("&amp;"))
        assertTrue(ssml.contains("&lt;bago&gt;"))
        assertTrue(ssml.contains("&quot;Ano&apos;ng"))
        assertTrue(ssml.contains("&apos;Tara!&apos;"))
        assertFalse(ssml.contains("<bago>"))
    }

    @Test
    fun `buildSsmlPayload clamps extreme speeds and builds valid websocket headers`() {
        val slow = EdgeTtsClient.buildSsmlPayload(
            voice = "fil-PH-AngeloNeural",
            text = "Mabagal.",
            speed = 0.2f
        )
        val fast = EdgeTtsClient.buildSsmlPayload(
            voice = "fil-PH-AngeloNeural",
            text = "Mabilis.",
            speed = 3.0f
        )
        assertTrue(slow.contains("rate='-50%'"))
        assertTrue(fast.contains("rate='+100%'"))

        val msg = EdgeTtsClient.buildSsmlMessage(
            requestId = "abc123",
            timestamp = "Fri Nov 28 2026 00:00:00 GMT+0000 (Coordinated Universal Time)",
            voice = "fil-PH-BlessicaNeural",
            text = "Kumusta",
            speed = 1.0f
        )
        val parts = msg.split("\r\n\r\n")
        assertEquals(2, parts.size)
        assertTrue(parts[0].contains("X-RequestId:abc123"))
        assertTrue(parts[0].contains("Content-Type:application/ssml+xml"))
        assertTrue(parts[0].contains("Path:ssml"))
        assertTrue(parts[1].contains("rate='+0%'"))
    }

    @Test
    fun `extractAudioPayloadFromBinaryFrame parses Path audio frames cleanly`() {
        val header = "X-RequestId:123\r\nContent-Type:audio/mpeg\r\nPath:audio\r\n"
            .toByteArray(Charsets.US_ASCII)
        val audioPayload = byteArrayOf(0x49, 0x44, 0x33, 0x04)
        val frame = ByteBuffer.allocate(2 + header.size + audioPayload.size)
            .putShort(header.size.toShort())
            .put(header)
            .put(audioPayload)
            .array()

        val extracted = EdgeTtsClient.extractAudioPayloadFromBinaryFrame(frame)
        assertArrayEquals(audioPayload, extracted)

        val nonAudioHeader = "Path:turn.start\r\n".toByteArray(Charsets.US_ASCII)
        val nonAudioFrame = ByteBuffer.allocate(2 + nonAudioHeader.size)
            .putShort(nonAudioHeader.size.toShort())
            .put(nonAudioHeader)
            .array()
        assertNull(EdgeTtsClient.extractAudioPayloadFromBinaryFrame(nonAudioFrame))
    }

    // ---------------------------------------------------------------------
    // 2. Tag stripping & cleaned speech/caption word alignment
    // ---------------------------------------------------------------------

    @Test
    fun `stripTagsForSpokenText removes bracket paren and asterisk cues cleanly`() {
        val raw = "[excited] Kumusta, (laughs softly) mga kaibigan! *waves paw* Handa na ba kayo [dramatic pause]?"
        val cleaned = TtsTextUtils.stripTagsForSpokenText(raw)
        assertEquals("Kumusta, mga kaibigan! Handa na ba kayo?", cleaned)
    }

    @Test
    fun `prepareCleanedSpeechAndDisplayWords keeps display words synced with cleaned text and applies dictionary`() {
        val raw = "(whispering) Ang GCash ni Cat [chuckles] ay ligtas *nods*."
        val dict = listOf(PronunciationEntry(original = "GCash", spoken = "Jee-Cash"))

        val (speechText, displayWords) = TtsTextUtils.prepareCleanedSpeechAndDisplayWords(
            rawText = raw,
            customDictionary = dict
        )

        assertEquals(listOf("Ang", "GCash", "ni", "Cat", "ay", "ligtas."), displayWords)
        assertTrue(speechText.contains("Jee-Cash"))
        assertFalse(speechText.contains("whispering"))
        assertFalse(speechText.contains("chuckles"))
        assertFalse(speechText.contains("nods"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `prepareCleanedSpeechAndDisplayWords fails when only tags remain`() {
        TtsTextUtils.prepareCleanedSpeechAndDisplayWords("[sigh] (silence) *blink*")
    }

    // ---------------------------------------------------------------------
    // 3. Sentence splitting
    // ---------------------------------------------------------------------

    @Test
    fun `splitTextBySentenceBoundaries preserves sentences and enforces maxChars`() {
        val text = "Unang pangungusap ito. Pangalawang pangungusap ay medyo mahaba nang kaunti! Pangatlo na ito? Pang-apat ay tapos na."
        val chunks = TtsTextUtils.splitTextBySentenceBoundaries(text, maxChars = 60)

        assertTrue(chunks.size >= 2)
        chunks.forEach { chunk ->
            assertTrue("Chunk exceeded maxChars: '${chunk.length}'", chunk.length <= 60)
            assertTrue(chunk.isNotBlank())
        }
        assertEquals(text, chunks.joinToString(" "))
    }

    @Test
    fun `splitTextBySentenceBoundaries splits long single sentence on clauses and words`() {
        val longClause = "Unang mahabang bahagi ng kwento, pangalawang mahabang bahagi ng eksena; pangatlong bahagi: at panghuli."
        val chunks = TtsTextUtils.splitTextBySentenceBoundaries(longClause, maxChars = 35)

        assertTrue(chunks.size >= 3)
        chunks.forEach { chunk ->
            assertTrue(chunk.length <= 35)
            assertTrue(chunk.isNotBlank())
        }
        assertEquals(longClause, chunks.joinToString(" "))

        assertTrue(TtsTextUtils.splitTextBySentenceBoundaries("   ", maxChars = 50).isEmpty())
    }

    // ---------------------------------------------------------------------
    // 4. Sec-MS-GEC token, Server Date skew, and 100-ns WordBoundary conversion
    // ---------------------------------------------------------------------

    @Test
    fun `computeSecMsGec matches exact rany2 edge-tts formula on fixed clock`() {
        val fixedEpoch = 1_700_000_123L // inside [1_700_000_100 .. 1_700_000_399] 5-min window
        val expectedRoundedWinSec = ((fixedEpoch + 11644473600L) / 300L) * 300L
        val expectedTicks = expectedRoundedWinSec * 10_000_000L
        val expectedInput = "${expectedTicks}${EdgeTtsConstants.TRUSTED_CLIENT_TOKEN}"
        val expectedHex = MessageDigest.getInstance("SHA-256")
            .digest(expectedInput.toByteArray(Charsets.US_ASCII))
            .joinToString("") { "%02X".format(it) }

        val actual = EdgeTtsClient.computeSecMsGec(epochSeconds = fixedEpoch)
        assertEquals(64, actual.length)
        assertEquals(expectedHex, actual)
        assertEquals(actual.uppercase(), actual)

        // Same 5-minute window produces identical token
        val sameBucket = EdgeTtsClient.computeSecMsGec(epochSeconds = 1_700_000_250L)
        assertEquals(actual, sameBucket)

        // Crossing 5-minute boundary produces a new token
        val nextBucket = EdgeTtsClient.computeSecMsGec(epochSeconds = 1_700_000_400L)
        assertNotEquals(actual, nextBucket)

        // Applying clock skew shifts window identically to adding skew to epoch
        val skewed = EdgeTtsClient.computeSecMsGec(epochSeconds = fixedEpoch, clockSkewSeconds = 300L)
        assertEquals(nextBucket, skewed)
    }

    @Test
    fun `parseServerDateEpochSec parses HTTP Date header and WordBoundary converts 100ns ticks`() {
        val parsedEpoch = EdgeTtsClient.parseServerDateEpochSec("Wed, 15 Nov 2023 00:00:00 GMT")
        assertEquals(1_700_006_400L, parsedEpoch)

        val metadataJson = """
            {
              "Metadata": [
                {
                  "Type": "WordBoundary",
                  "Data": {
                    "Offset": 5000000,
                    "Duration": 2500000,
                    "text": { "Text": "Kumusta" }
                  }
                },
                {
                  "Type": "WordBoundary",
                  "Data": {
                    "Offset": 8000000,
                    "Duration": 3000000,
                    "text": { "Text": "ka" }
                  }
                }
              ]
            }
        """.trimIndent()

        val boundaries = EdgeTtsClient.parseWordBoundaryMetadata(metadataJson)
        assertEquals(2, boundaries.size)
        assertEquals("Kumusta", boundaries[0].text)
        assertEquals(500.0, boundaries[0].startMs, 0.001)
        assertEquals(750.0, boundaries[0].endMs, 0.001)
        assertEquals(800.0, boundaries[1].startMs, 0.001)
        assertEquals(1100.0, boundaries[1].endMs, 0.001)

        val timings = EdgeTtsClient.mapBoundariesToWordTimings(
            displayWords = listOf("Kumusta!", "ka"),
            boundaries = boundaries,
            totalDurationMs = 1200.0
        )
        assertEquals(2, timings.size)
        assertEquals("Kumusta!", timings[0].word)
        assertEquals(500.0, timings[0].startMs, 0.001)
        assertEquals(750.0, timings[0].endMs, 0.001)
        assertEquals("ka", timings[1].word)
        assertEquals(800.0, timings[1].startMs, 0.001)
    }

    // ---------------------------------------------------------------------
    // 5. Editable case-insensitive Speaker Map & Provider config helpers
    // ---------------------------------------------------------------------

    @Test
    fun `speaker map defaults and case-insensitive matching work across providers`() {
        assertEquals(setOf("cat", "elder", "lola", "secondary"), DEFAULT_SECONDARY_SPEAKERS.toSet())

        val secondaryCandidates = listOf("cat", "CAT", "Elder", "LoLa", "secondary", "  SECONDARY ")
        secondaryCandidates.forEach { speaker ->
            assertTrue("Expected secondary for '$speaker'", TtsTextUtils.isSecondarySpeaker(speaker))
            assertEquals(
                "voice_sec",
                TtsTextUtils.resolveVoiceForSpeaker(speaker, "voice_pri", "voice_sec")
            )
            assertEquals(
                "voice_sec",
                VideoGenerationService.resolveSceneVoiceId(speaker, "voice_pri", "voice_sec")
            )
        }

        val primaryCandidates = listOf("rat", "NARRATOR", "skeptic", "host", "", null)
        primaryCandidates.forEach { speaker ->
            assertFalse("Expected primary for '$speaker'", TtsTextUtils.isSecondarySpeaker(speaker))
            assertEquals(
                "voice_pri",
                TtsTextUtils.resolveVoiceForSpeaker(speaker, "voice_pri", "voice_sec")
            )
            assertEquals(
                "voice_pri",
                VideoGenerationService.resolveSceneVoiceId(speaker, "voice_pri", "voice_sec")
            )
        }

        // Custom editable speaker list
        val customSpeakers = listOf("bata", "manong")
        assertEquals(
            "voice_sec",
            VideoGenerationService.resolveSceneVoiceId("MANONG", "voice_pri", "voice_sec", customSpeakers)
        )
        assertEquals(
            "voice_pri",
            VideoGenerationService.resolveSceneVoiceId("cat", "voice_pri", "voice_sec", customSpeakers)
        )

        // Blank secondary falls back to primary
        assertEquals(
            "voice_pri",
            TtsTextUtils.resolveVoiceForSpeaker("cat", "voice_pri", "   ")
        )
    }

    @Test
    fun `TtsProviderType and RenderBatchItem override serialize safely`() {
        assertEquals(TtsProviderType.ELEVEN_LABS, StudioSettings().ttsProvider)
        assertEquals(TtsProviderType.ELEVEN_LABS, TtsProviderType.fromRaw(null))
        assertEquals(TtsProviderType.EDGE_VOICE, TtsProviderType.fromRaw("EDGE_VOICE"))
        assertEquals(TtsProviderType.PHONE_VOICE, TtsProviderType.fromRaw("PHONE_VOICE"))

        val batch = RenderBatchItem(
            topic = "Test",
            style = AnimationStyle.ATMOSPHERIC_2D_STORY,
            durationSec = 30,
            voiceIdOverride = "v1",
            productionMode = ProductionMode.FULL_AI_STORY,
            importedClipUris = emptyList(),
            scriptSourceModeOverride = null,
            directScriptOverride = "{}",
            aspectRatio = VideoAspectRatio.PORTRAIT_9_16,
            ttsProviderOverride = TtsProviderType.EDGE_VOICE
        )
        val json = VideoGenerationService.serializeBatchItemsToJson(listOf(batch))
        val restored = VideoGenerationService.deserializeBatchItemsFromJson(json)
        assertEquals(1, restored.size)
        assertEquals(TtsProviderType.EDGE_VOICE, restored.first().ttsProviderOverride)
    }

    @Test
    fun `extra character voice slots route 3 plus speakers across all providers and roundtrip in batch json`() {
        val slots = listOf(
            ExtraVoiceSlot(
                id = "extra_3",
                label = "Character 3",
                speakerNames = listOf("mayor", "cap"),
                elevenLabsVoiceId = "eleven_v3_id",
                edgeVoice = "en-US-GuyNeural",
                phoneVoice = "fil-ph-x-male-local"
            ),
            ExtraVoiceSlot(
                id = "extra_4",
                label = "Nanay",
                speakerNames = listOf("nanay", "mama"),
                elevenLabsVoiceId = "eleven_v4_id",
                edgeVoice = "fil-PH-BlessicaNeural",
                phoneVoice = "fil-ph-x-female-local"
            ),
            ExtraVoiceSlot(
                id = "extra_5",
                label = "Villain",
                speakerNames = listOf("boss"),
                elevenLabsVoiceId = "eleven_v5_id",
                edgeVoice = "en-GB-RyanNeural",
                phoneVoice = "" // Intentionally blank for Phone Voice fallback check
            ),
            ExtraVoiceSlot(
                id = "extra_6",
                label = "Character 6",
                speakerNames = listOf("witness"),
                elevenLabsVoiceId = "eleven_v6_id",
                edgeVoice = "fil-PH-AngeloNeural",
                phoneVoice = "fil-ph-x-alt-local"
            )
        )

        // ElevenLabs routing across Primary, Secondary, and 4 Extra Character slots
        val elevenBindings = VideoGenerationService.buildExtraVoiceBindings(slots, TtsProviderType.ELEVEN_LABS)
        assertEquals(
            "eleven_pri",
            VideoGenerationService.resolveSceneVoiceId("narrator", "eleven_pri", "eleven_sec", extraVoiceBindings = elevenBindings)
        )
        assertEquals(
            "eleven_sec",
            VideoGenerationService.resolveSceneVoiceId("CAT", "eleven_pri", "eleven_sec", extraVoiceBindings = elevenBindings)
        )
        assertEquals(
            "eleven_v3_id",
            VideoGenerationService.resolveSceneVoiceId("Mayor", "eleven_pri", "eleven_sec", extraVoiceBindings = elevenBindings)
        )
        assertEquals(
            "eleven_v4_id",
            VideoGenerationService.resolveSceneVoiceId("MAMA", "eleven_pri", "eleven_sec", extraVoiceBindings = elevenBindings)
        )
        assertEquals(
            "eleven_v5_id",
            VideoGenerationService.resolveSceneVoiceId("Villain", "eleven_pri", "eleven_sec", extraVoiceBindings = elevenBindings)
        )
        assertEquals(
            "eleven_v6_id",
            VideoGenerationService.resolveSceneVoiceId("witness", "eleven_pri", "eleven_sec", extraVoiceBindings = elevenBindings)
        )

        // Edge Voice routing
        val edgeBindings = VideoGenerationService.buildExtraVoiceBindings(slots, TtsProviderType.EDGE_VOICE)
        assertEquals(
            "en-US-GuyNeural",
            VideoGenerationService.resolveSceneVoiceId("cap", "edge_pri", "edge_sec", extraVoiceBindings = edgeBindings)
        )
        assertEquals(
            "en-GB-RyanNeural",
            VideoGenerationService.resolveSceneVoiceId("boss", "edge_pri", "edge_sec", extraVoiceBindings = edgeBindings)
        )

        // Phone Voice routing & safe fallback when an extra slot has no Phone voice assigned
        val phoneBindings = VideoGenerationService.buildExtraVoiceBindings(slots, TtsProviderType.PHONE_VOICE)
        assertEquals(
            "fil-ph-x-male-local",
            VideoGenerationService.resolveSceneVoiceId("mayor", "phone_pri", "phone_sec", extraVoiceBindings = phoneBindings)
        )
        assertEquals(
            "phone_pri",
            VideoGenerationService.resolveSceneVoiceId("boss", "phone_pri", "phone_sec", extraVoiceBindings = phoneBindings)
        )

        // Batch serialization round-trip preserves all extra voice slots
        val batch = RenderBatchItem(
            topic = "Multi-Voice Story",
            style = AnimationStyle.ATMOSPHERIC_2D_STORY,
            durationSec = 45,
            voiceIdOverride = "eleven_pri",
            voiceIdCatOverride = "eleven_sec",
            productionMode = ProductionMode.FULL_AI_STORY,
            importedClipUris = emptyList(),
            scriptSourceModeOverride = null,
            directScriptOverride = "{}",
            extraVoiceSlots = slots
        )
        val restored = VideoGenerationService.deserializeBatchItemsFromJson(
            VideoGenerationService.serializeBatchItemsToJson(listOf(batch))
        )
        assertEquals(1, restored.size)
        assertEquals(4, restored.first().extraVoiceSlots.size)
        assertEquals("Character 3", restored.first().extraVoiceSlots[0].label)
        assertEquals(listOf("mayor", "cap"), restored.first().extraVoiceSlots[0].speakerNames)
        assertEquals("eleven_v5_id", restored.first().extraVoiceSlots[2].elevenLabsVoiceId)
        assertEquals("fil-ph-x-alt-local", restored.first().extraVoiceSlots[3].phoneVoice)
    }
}
