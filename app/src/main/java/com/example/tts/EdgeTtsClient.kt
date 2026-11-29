package com.example.tts

import com.example.model.TtsProviderType
import com.example.model.WordTiming
import com.example.net.SharedHttpClients
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class EdgeWordBoundary(
    val text: String,
    val startMs: Double,
    val endMs: Double
)

class EdgeHttpAuthException(
    val statusCode: Int,
    val serverDateHeader: String?,
    message: String
) : IOException(message)

class EdgeTtsClient(
    private val httpClient: OkHttpClient = SharedHttpClients.baseClient,
    private val audioDecoder: (ByteArray, Boolean, File) -> ByteArray = AudioPcmStitcher::decodeAudioBytesToPcm44100Mono,
    private val clockEpochSeconds: () -> Long = { System.currentTimeMillis() / 1000L }
) : TtsProvider {

    override val providerType: TtsProviderType = TtsProviderType.EDGE_VOICE

    @Volatile
    private var clockSkewSeconds: Long = 0L

    override suspend fun synthesize(request: TtsSynthesisRequest): TtsSynthesisOutput = withContext(Dispatchers.IO) {
        val voice = request.voice.ifBlank { EdgeTtsConstants.DEFAULT_PRIMARY_VOICE }
            .replace("\r", "")
            .replace("\n", "")
            .trim()
        val (normalizedSpeech, displayWords) = TtsTextUtils.prepareCleanedSpeechAndDisplayWords(
            rawText = request.sceneText,
            customDictionary = request.pronunciationDictionary
        )

        val chunks = TtsTextUtils.splitTextBySentenceBoundaries(
            text = normalizedSpeech,
            maxChars = EdgeTtsConstants.MAX_CHARS_PER_CHUNK
        )
        if (chunks.isEmpty()) {
            throw IOException("Edge Voice: narration is empty after tag cleanup.")
        }

        val combinedMp3 = ByteArrayOutputStream()
        val combinedPcm = ByteArrayOutputStream()
        val allBoundaries = mutableListOf<EdgeWordBoundary>()
        var cumulativeOffsetMs = 0.0

        for ((chunkIdx, chunkText) in chunks.withIndex()) {
            val chunkResult = synthesizeChunkWithSkewRetry(
                text = chunkText,
                voice = voice,
                speed = request.speed
            )
            if (chunkResult.mp3Bytes.isEmpty()) {
                throw IOException("Edge Voice returned empty audio on part ${chunkIdx + 1}/${chunks.size}.")
            }
            val chunkPcm = audioDecoder(chunkResult.mp3Bytes, false, request.tempDir)
            val chunkDurationMs = ElevenLabsClient.calculatePcmDurationMs(chunkPcm)
            if (chunkPcm.isEmpty() || chunkDurationMs < 60.0) {
                throw IOException("Edge Voice decoded empty or invalid audio (${chunkDurationMs.toInt()}ms).")
            }

            combinedMp3.write(chunkResult.mp3Bytes)
            combinedPcm.write(chunkPcm)

            for (wb in chunkResult.wordBoundaries) {
                allBoundaries.add(
                    EdgeWordBoundary(
                        text = wb.text,
                        startMs = cumulativeOffsetMs + wb.startMs,
                        endMs = cumulativeOffsetMs + wb.endMs
                    )
                )
            }
            cumulativeOffsetMs += chunkDurationMs
        }

        val finalPcm = combinedPcm.toByteArray()
        val totalDurationMs = ElevenLabsClient.calculatePcmDurationMs(finalPcm)
        val wordTimings = mapBoundariesToWordTimings(
            displayWords = displayWords,
            boundaries = allBoundaries,
            totalDurationMs = totalDurationMs
        )

        TtsSynthesisOutput(
            audioBytes = combinedMp3.toByteArray(),
            isWav = false,
            localWordTimings = wordTimings,
            keyUsed = null,
            decodedPcm44100Mono = finalPcm
        )
    }

    private data class ChunkSynthResult(
        val mp3Bytes: ByteArray,
        val wordBoundaries: List<EdgeWordBoundary>
    )

    private suspend fun synthesizeChunkWithSkewRetry(
        text: String,
        voice: String,
        speed: Float
    ): ChunkSynthResult {
        var lastError: Exception? = null
        val maxAttempts = EdgeTtsConstants.MAX_AUTH_CLOCK_RETRIES + 1
        for (attempt in 1..maxAttempts) {
            try {
                return synthesizeSingleChunk(text = text, voice = voice, speed = speed)
            } catch (authEx: EdgeHttpAuthException) {
                lastError = authEx
                val serverEpoch = parseServerDateEpochSec(authEx.serverDateHeader)
                if (serverEpoch != null) {
                    clockSkewSeconds = serverEpoch - clockEpochSeconds()
                }
                if (attempt >= maxAttempts) {
                    throw IOException(
                        "Edge Voice rejected request (HTTP ${authEx.statusCode}) after $attempt attempts.",
                        authEx
                    )
                }
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                throw IOException("Edge Voice failed: ${e.message ?: e.javaClass.simpleName}", e)
            }
        }
        throw lastError ?: IOException("Edge Voice synthesis failed.")
    }

    private suspend fun synthesizeSingleChunk(
        text: String,
        voice: String,
        speed: Float
    ): ChunkSynthResult {
        val connectionId = randomHex32()
        val requestId = randomHex32()
        val muid = randomHex32().uppercase(Locale.US)
        val nowEpoch = clockEpochSeconds()
        val secMsGec = computeSecMsGec(
            epochSeconds = nowEpoch,
            clockSkewSeconds = clockSkewSeconds
        )
        val wssUrl = buildWebSocketUrl(
            connectionId = connectionId,
            secMsGec = secMsGec
        )
        val timestamp = formatEdgeTimestamp(nowEpoch + clockSkewSeconds)

        val client = httpClient.newBuilder()
            .connectTimeout(EdgeTtsConstants.REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(EdgeTtsConstants.REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .writeTimeout(EdgeTtsConstants.REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .callTimeout(EdgeTtsConstants.REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()

        val req = Request.Builder()
            .url(wssUrl)
            .header("Pragma", EdgeTtsConstants.PRAGMA_HEADER)
            .header("Cache-Control", EdgeTtsConstants.CACHE_CONTROL_HEADER)
            .header("Origin", EdgeTtsConstants.ORIGIN_HEADER)
            .header("User-Agent", EdgeTtsConstants.USER_AGENT)
            .header("Accept-Language", EdgeTtsConstants.ACCEPT_LANGUAGE)
            .header("Cookie", "muid=$muid;")
            .build()

        val audioOut = ByteArrayOutputStream()
        val boundaries = mutableListOf<EdgeWordBoundary>()
        val completion = CompletableDeferred<Unit>()
        var webSocketRef: WebSocket? = null

        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                try {
                    webSocket.send(buildSpeechConfigMessage(timestamp))
                    webSocket.send(
                        buildSsmlMessage(
                            requestId = requestId,
                            timestamp = timestamp,
                            voice = voice,
                            text = text,
                            speed = speed
                        )
                    )
                } catch (e: Exception) {
                    completion.completeExceptionally(e)
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val splitIdx = text.indexOf("\r\n\r\n")
                val headers = if (splitIdx >= 0) text.substring(0, splitIdx) else text
                val body = if (splitIdx >= 0) text.substring(splitIdx + 4) else ""

                when {
                    headers.contains("Path:audio.metadata", ignoreCase = true) -> {
                        boundaries.addAll(parseWordBoundaryMetadata(body))
                    }
                    headers.contains("Path:turn.end", ignoreCase = true) -> {
                        completion.complete(Unit)
                    }
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                val arr = bytes.toByteArray()
                val audioPayload = extractAudioPayloadFromBinaryFrame(arr)
                if (audioPayload != null && audioPayload.isNotEmpty()) {
                    synchronized(audioOut) {
                        audioOut.write(audioPayload)
                    }
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                if (!completion.isCompleted) {
                    if (audioOut.size() > 0) {
                        completion.complete(Unit)
                    } else {
                        completion.completeExceptionally(
                            IOException("Edge Voice WebSocket closed ($code: $reason) before receiving audio.")
                        )
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!completion.isCompleted) {
                    val code = response?.code
                    if (code == 401 || code == 403) {
                        completion.completeExceptionally(
                            EdgeHttpAuthException(
                                statusCode = code,
                                serverDateHeader = response.header("Date"),
                                message = "Edge Voice HTTP $code handshake failure"
                            )
                        )
                    } else {
                        completion.completeExceptionally(
                            IOException(
                                "Edge Voice connection failed${code?.let { " (HTTP $it)" } ?: ""}: ${t.message ?: t.javaClass.simpleName}",
                                t
                            )
                        )
                    }
                }
            }
        }

        try {
            webSocketRef = client.newWebSocket(req, listener)
            withTimeout(EdgeTtsConstants.REQUEST_TIMEOUT_MS) {
                completion.await()
            }
        } finally {
            runCatching { webSocketRef?.close(1000, "done") }
            runCatching { webSocketRef?.cancel() }
        }

        return ChunkSynthResult(
            mp3Bytes = synchronized(audioOut) { audioOut.toByteArray() },
            wordBoundaries = boundaries
        )
    }

    companion object {
        private val CONNECTION_COUNTER = AtomicInteger(0)

        fun computeSecMsGec(
            epochSeconds: Long,
            clockSkewSeconds: Long = 0L,
            trustedClientToken: String = EdgeTtsConstants.TRUSTED_CLIENT_TOKEN
        ): String {
            val adjusted = epochSeconds + clockSkewSeconds + EdgeTtsConstants.WIN_EPOCH_SECONDS
            val remainder = ((adjusted % EdgeTtsConstants.ROUND_INTERVAL_SECONDS) + EdgeTtsConstants.ROUND_INTERVAL_SECONDS) %
                EdgeTtsConstants.ROUND_INTERVAL_SECONDS
            val rounded = adjusted - remainder
            val fileTimeTicks = rounded * EdgeTtsConstants.TICKS_PER_SECOND
            val payload = "$fileTimeTicks$trustedClientToken"
            val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.US_ASCII))
            val hex = StringBuilder(digest.size * 2)
            for (b in digest) {
                val v = b.toInt() and 0xFF
                if (v < 16) hex.append('0')
                hex.append(Integer.toHexString(v).uppercase(Locale.US))
            }
            return hex.toString()
        }

        fun parseServerDateEpochSec(dateHeader: String?): Long? {
            val clean = dateHeader?.trim().orEmpty()
            if (clean.isEmpty()) return null
            val patterns = listOf(
                "EEE, dd MMM yyyy HH:mm:ss zzz",
                "EEEE, dd-MMM-yy HH:mm:ss zzz",
                "EEE MMM d HH:mm:ss yyyy"
            )
            for (pattern in patterns) {
                val parsed = runCatching {
                    SimpleDateFormat(pattern, Locale.US).apply {
                        timeZone = TimeZone.getTimeZone("GMT")
                    }.parse(clean)
                }.getOrNull()
                if (parsed != null) {
                    return parsed.time / 1000L
                }
            }
            return null
        }

        fun buildWebSocketUrl(
            connectionId: String = randomHex32(),
            secMsGec: String,
            secMsGecVersion: String = EdgeTtsConstants.SEC_MS_GEC_VERSION
        ): String =
            "${EdgeTtsConstants.WSS_BASE_URL}?" +
                "TrustedClientToken=${EdgeTtsConstants.TRUSTED_CLIENT_TOKEN}" +
                "&ConnectionId=$connectionId" +
                "&Sec-MS-GEC=$secMsGec" +
                "&Sec-MS-GEC-Version=$secMsGecVersion"

        fun formatEdgeTimestamp(epochSeconds: Long): String {
            val fmt = SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US)
            fmt.timeZone = TimeZone.getTimeZone("UTC")
            return fmt.format(Date(epochSeconds * 1000L))
        }

        fun buildSpeechConfigMessage(timestamp: String): String {
            val json = """{"context":{"synthesis":{"audio":{"metadataoptions":{"sentenceBoundaryEnabled":"false","wordBoundaryEnabled":"true"},"outputFormat":"${EdgeTtsConstants.OUTPUT_FORMAT}"}}}}"""
            return "X-Timestamp:$timestamp\r\n" +
                "Content-Type:application/json; charset=utf-8\r\n" +
                "Path:speech.config\r\n\r\n" +
                json
        }

        fun buildSsmlPayload(
            voice: String,
            text: String,
            speed: Float = 1.0f
        ): String {
            val cleanVoice = voice.ifBlank { EdgeTtsConstants.DEFAULT_PRIMARY_VOICE }
                .replace("\r", "")
                .replace("\n", "")
                .trim()
            val escapedVoice = TtsTextUtils.escapeXml(cleanVoice)
            val escapedText = TtsTextUtils.escapeXml(text)
            val rate = TtsTextUtils.formatSsmlProsodyRate(speed)
            return "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='en-US'>" +
                "<voice name='$escapedVoice'>" +
                "<prosody pitch='+0Hz' rate='$rate' volume='+0%'>$escapedText</prosody>" +
                "</voice></speak>"
        }

        fun buildSsmlMessage(
            requestId: String,
            timestamp: String,
            voice: String,
            text: String,
            speed: Float = 1.0f
        ): String {
            val ssml = buildSsmlPayload(voice = voice, text = text, speed = speed)
            return "X-RequestId:$requestId\r\n" +
                "Content-Type:application/ssml+xml\r\n" +
                "X-Timestamp:${timestamp}Z\r\n" +
                "Path:ssml\r\n\r\n" +
                ssml
        }

        fun extractAudioPayloadFromBinaryFrame(frameBytes: ByteArray): ByteArray? {
            if (frameBytes.size < 2) return null
            val headerLen = ((frameBytes[0].toInt() and 0xFF) shl 8) or (frameBytes[1].toInt() and 0xFF)
            if (2 + headerLen > frameBytes.size) return null
            val header = String(frameBytes, 2, headerLen, Charsets.US_ASCII)
            if (!header.contains("Path:audio", ignoreCase = true)) return null
            return frameBytes.copyOfRange(2 + headerLen, frameBytes.size)
        }

        fun parseWordBoundaryMetadata(jsonBody: String): List<EdgeWordBoundary> {
            val trimmed = jsonBody.trim()
            if (trimmed.isEmpty()) return emptyList()
            val root = runCatching { JSONObject(trimmed) }.getOrNull() ?: return emptyList()
            val metadataArr = root.optJSONArray("Metadata") ?: return emptyList()
            return buildList {
                for (i in 0 until metadataArr.length()) {
                    val item = metadataArr.optJSONObject(i) ?: continue
                    val type = item.optString("Type", "")
                    if (!type.equals("WordBoundary", ignoreCase = true)) continue
                    val data = item.optJSONObject("Data") ?: continue
                    val offsetTicks = data.optLong("Offset", -1L)
                    val durationTicks = data.optLong("Duration", 0L)
                    if (offsetTicks < 0L) continue
                    val wordText = data.optJSONObject("text")?.optString("Text", "")?.trim().orEmpty()
                    val startMs = offsetTicks.toDouble() / EdgeTtsConstants.HUNDRED_NS_TICKS_PER_MS
                    val durMs = (durationTicks.toDouble() / EdgeTtsConstants.HUNDRED_NS_TICKS_PER_MS)
                        .coerceAtLeast(40.0)
                    add(
                        EdgeWordBoundary(
                            text = wordText,
                            startMs = startMs,
                            endMs = startMs + durMs
                        )
                    )
                }
            }
        }

        fun mapBoundariesToWordTimings(
            displayWords: List<String>,
            boundaries: List<EdgeWordBoundary>,
            totalDurationMs: Double
        ): List<WordTiming> {
            if (displayWords.isEmpty()) return emptyList()
            if (boundaries.isEmpty()) {
                return ElevenLabsClient.buildProportionalWordTimings(displayWords, totalDurationMs)
            }
            if (boundaries.size == displayWords.size) {
                return displayWords.mapIndexed { idx, w ->
                    val b = boundaries[idx]
                    WordTiming(w, b.startMs, b.endMs.coerceAtLeast(b.startMs + 40.0))
                }
            }
            val totalStart = boundaries.first().startMs.coerceAtLeast(0.0)
            val totalEnd = boundaries.last().endMs.coerceAtLeast(totalStart + 300.0)
            val span = (totalEnd - totalStart).coerceAtLeast(300.0)
            val totalChars = displayWords.sumOf { it.length.coerceAtLeast(1) }.toDouble()
            var cursor = totalStart
            return displayWords.map { w ->
                val weight = w.length.coerceAtLeast(1) / totalChars
                val dur = span * weight
                val wt = WordTiming(w, cursor, cursor + dur)
                cursor += dur
                wt
            }
        }

        private fun randomHex32(): String {
            val uuid = UUID.randomUUID().toString().replace("-", "")
            CONNECTION_COUNTER.incrementAndGet()
            return uuid
        }
    }
}
