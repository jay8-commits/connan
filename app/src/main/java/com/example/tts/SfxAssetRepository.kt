package com.example.tts

import android.content.Context
import com.example.model.AnimationStyle
import com.example.model.SceneScript
import com.example.net.SharedHttpClients
import com.example.service.DiagnosticLogBuffer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.Locale

data class FreesoundSearchMatch(
    val id: Long,
    val name: String,
    val previewHqMp3Url: String,
    val durationSec: Double,
    val license: String
)

enum class SfxSource {
    CACHE,
    FREESOUND,
    SYNTH_FALLBACK
}

data class SfxResolveResult(
    val normalizedCue: String,
    val file: File?,
    val fromCache: Boolean,
    val source: SfxSource,
    val errorMessage: String? = null
)

data class SfxCacheStats(
    val fileCount: Int,
    val totalBytes: Long
)

class SfxAssetRepository(
    private val context: Context,
    private val httpClient: OkHttpClient = SharedHttpClients.elevenLabsClient
) {

    companion object {
        const val TF_SFX_DIR_NAME = "tf_sfx"
        const val MIN_VALID_SFX_BYTES = 2048L
        const val MAX_SFX_BYTES = 15L * 1024L * 1024L
        const val USER_AGENT = "ToonForge/1.0"
        const val FREESOUND_SEARCH_ENDPOINT = "https://freesound.org/apiv2/search/text/"

        private val SAFE_SFX_FILENAME_REGEX = Regex("^[A-Za-z0-9._-]+\\.mp3$", RegexOption.IGNORE_CASE)

        private val CUE_ALIASES = mapOf(
            "DOOR_KNOCK" to "DOOR_KNOCK_3X",
            "KNOCK" to "DOOR_KNOCK_3X",
            "KNOCK_3X" to "DOOR_KNOCK_3X",
            "HEARTBEAT" to "HEARTBEAT_THUMP",
            "THUMP" to "HEARTBEAT_THUMP",
            "RISER" to "TENSION_RISER",
            "TENSION" to "TENSION_RISER",
            "HUM" to "ELECTRIC_HUM",
            "ELECTRIC" to "ELECTRIC_HUM",
            "BUZZ_ELECTRIC" to "ELECTRIC_HUM",
            "SUB_BASS" to "SUB_BASS_IMPACT",
            "BASS_IMPACT" to "SUB_BASS_IMPACT",
            "IMPACT" to "SUB_BASS_IMPACT",
            "SLAM" to "DOOR_SLAM",
            "DOOR" to "DOOR_SLAM",
            "FLASHLIGHT" to "FLASHLIGHT_CLICK",
            "PAPER" to "PAPER_RUSTLE",
            "PRINTER" to "PRINTER_PRINT",
            "GLASS" to "GLASS_TAP",
            "AMBIENCE" to "DARK_AMBIENCE",
            "HORROR_AMBIENCE" to "DARK_AMBIENCE"
        )

        private val CUE_SEARCH_QUERIES = mapOf(
            "SUB_BASS_IMPACT" to "cinematic sub bass impact",
            "FLASHLIGHT_CLICK" to "metal switch click",
            "PAPER_RUSTLE" to "paper page turn",
            "PRINTER_PRINT" to "receipt printer",
            "HEARTBEAT_THUMP" to "heartbeat thump",
            "TENSION_RISER" to "cinematic tension riser",
            "DOOR_SLAM" to "heavy door slam",
            "DOOR_KNOCK_3X" to "wooden door knock",
            "ELECTRIC_HUM" to "electrical buzz hum",
            "GLASS_TAP" to "glass tap clink",
            "DARK_AMBIENCE" to "dark eerie wind drone",
            "WHOOSH_CUT" to "cinematic whoosh transition",
            "POP_CALLOUT" to "ui pop click",
            "DING_SUCCESS" to "soft notification chime",
            "BUZZ_ERROR" to "short error buzz"
        )

        fun getSfxDir(context: Context): File {
            val dir = File(context.filesDir, TF_SFX_DIR_NAME)
            if (!dir.exists()) {
                dir.mkdirs()
            }
            return dir
        }

        fun normalizeCueName(rawCue: String?): String {
            val cleaned = rawCue.orEmpty()
                .trim()
                .uppercase(Locale.US)
                .replace(Regex("[\\s\\-]+"), "_")
                .replace(Regex("[^A-Z0-9_]"), "")
                .replace(Regex("_+"), "_")
                .trim('_')
            if (cleaned.isEmpty()) return "SFX_CUE"
            return CUE_ALIASES[cleaned] ?: cleaned
        }

        fun cacheFilenameForCue(rawCue: String?): String {
            val normalized = normalizeCueName(rawCue)
            val candidate = "${normalized.take(120)}.mp3"
            return if (isValidSfxFilename(candidate)) candidate else "SFX_CUE.mp3"
        }

        fun isValidSfxFilename(filename: String): Boolean {
            if (filename.isBlank() || filename.length > 160) return false
            if (filename.contains("..") || filename.contains('/') || filename.contains('\\')) return false
            return SAFE_SFX_FILENAME_REGEX.matches(filename)
        }

        fun resolveCacheFile(sfxDir: File, rawCue: String): File? {
            val filename = cacheFilenameForCue(rawCue)
            if (!isValidSfxFilename(filename)) return null
            return runCatching {
                val canonicalDir = sfxDir.canonicalFile
                val candidate = File(canonicalDir, filename).canonicalFile
                if (candidate.parentFile != canonicalDir) return null
                candidate
            }.getOrNull()
        }

        fun isCacheFileValid(file: File?): Boolean =
            file != null && file.isFile && file.length() > MIN_VALID_SFX_BYTES

        fun buildFreesoundQuery(rawCue: String): String {
            val normalized = normalizeCueName(rawCue)
            return CUE_SEARCH_QUERIES[normalized]
                ?: normalized.lowercase(Locale.US).replace('_', ' ').trim().ifEmpty { "sound effect" }
        }

        fun buildFreesoundSearchUrl(query: String, apiKey: String): String {
            val encodedQuery = URLEncoder.encode(query.trim(), "UTF-8")
            val encodedToken = URLEncoder.encode(apiKey.trim(), "UTF-8")
            return "$FREESOUND_SEARCH_ENDPOINT?query=$encodedQuery" +
                "&filter=license:%22Creative%20Commons%200%22%20duration:[0.2%20TO%2012.0]" +
                "&fields=id,name,previews,duration,license&page_size=1&token=$encodedToken"
        }

        fun parseFreesoundPreviewUrl(jsonText: String): FreesoundSearchMatch? {
            if (jsonText.isBlank()) return null
            return runCatching {
                val root = JSONObject(jsonText)
                val results = root.optJSONArray("results") ?: return null
                if (results.length() == 0) return null
                val first = results.optJSONObject(0) ?: return null
                val previews = first.optJSONObject("previews") ?: return null
                val hqUrl = previews.optString("preview-hq-mp3", "").trim()
                val lqUrl = previews.optString("preview-lq-mp3", "").trim()
                val chosenUrl = when {
                    hqUrl.startsWith("https://", ignoreCase = true) -> hqUrl
                    lqUrl.startsWith("https://", ignoreCase = true) -> lqUrl
                    else -> ""
                }
                if (chosenUrl.isEmpty()) return null
                FreesoundSearchMatch(
                    id = first.optLong("id", 0L),
                    name = first.optString("name", "").ifBlank { "freesound_${first.optLong("id", 0L)}" },
                    previewHqMp3Url = chosenUrl,
                    durationSec = first.optDouble("duration", 0.0),
                    license = first.optString("license", "")
                )
            }.getOrNull()
        }

        fun isLikelyValidAudioBytes(bytes: ByteArray): Boolean {
            if (bytes.size <= MIN_VALID_SFX_BYTES || bytes.size > MAX_SFX_BYTES) return false

            val headAscii = String(bytes, 0, minOf(bytes.size, 64), Charsets.US_ASCII)
                .trimStart()
                .lowercase(Locale.US)
            if (headAscii.startsWith("<!doctype") ||
                headAscii.startsWith("<html") ||
                headAscii.startsWith("<?xml") ||
                headAscii.startsWith("{")
            ) {
                return false
            }

            if (bytes.size >= 3 &&
                bytes[0] == 'I'.code.toByte() &&
                bytes[1] == 'D'.code.toByte() &&
                bytes[2] == '3'.code.toByte()
            ) {
                return true
            }
            if (bytes.size >= 4) {
                val magic4 = String(bytes, 0, 4, Charsets.US_ASCII)
                if (magic4 == "RIFF" || magic4 == "OggS" || magic4 == "fLaC") return true
            }
            if (bytes.size >= 12 && String(bytes, 4, 4, Charsets.US_ASCII) == "ftyp") {
                return true
            }
            // MP3 MPEG audio frame sync (11 set bits: 0xFF followed by 0xE0 mask)
            val scanLimit = minOf(bytes.size - 1, 512)
            for (i in 0 until scanLimit) {
                val b0 = bytes[i].toInt() and 0xFF
                val b1 = bytes[i + 1].toInt() and 0xFF
                if (b0 == 0xFF && (b1 and 0xE0) == 0xE0) {
                    return true
                }
            }
            return false
        }

        fun formatBytes(bytes: Long): String {
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
            return String.format(Locale.US, "%.2f MB", kb / 1024.0)
        }

        internal fun resolveOrDownloadCue(
            sfxDir: File,
            rawCue: String,
            freesoundApiKey: String,
            httpGetText: (String) -> String?,
            httpDownloadBytes: (String) -> ByteArray?
        ): SfxResolveResult {
            if (!sfxDir.exists()) {
                sfxDir.mkdirs()
            }
            val normalizedCue = normalizeCueName(rawCue)
            val destFile = resolveCacheFile(sfxDir, normalizedCue)
                ?: return SfxResolveResult(
                    normalizedCue = normalizedCue,
                    file = null,
                    fromCache = false,
                    source = SfxSource.SYNTH_FALLBACK,
                    errorMessage = "Invalid SFX cache path for $normalizedCue"
                )

            if (isCacheFileValid(destFile)) {
                DiagnosticLogBuffer.record(
                    "TF_SFX",
                    "Cache hit: ${destFile.name} (${formatBytes(destFile.length())})"
                )
                return SfxResolveResult(
                    normalizedCue = normalizedCue,
                    file = destFile,
                    fromCache = true,
                    source = SfxSource.CACHE
                )
            }

            val cleanKey = freesoundApiKey.replace("\r", "").replace("\n", "").trim()
            if (cleanKey.isBlank()) {
                DiagnosticLogBuffer.record("TF_SFX", "Using cinematic synth for: $normalizedCue")
                return SfxResolveResult(
                    normalizedCue = normalizedCue,
                    file = null,
                    fromCache = false,
                    source = SfxSource.SYNTH_FALLBACK
                )
            }

            var tempFile: File? = null
            return try {
                val query = buildFreesoundQuery(normalizedCue)
                val searchUrl = buildFreesoundSearchUrl(query, cleanKey)
                val json = httpGetText(searchUrl)
                    ?: error("Empty Freesound API response for '$query'")
                val match = parseFreesoundPreviewUrl(json)
                    ?: error("No CC0 Freesound preview found for '$query'")
                val audioBytes = httpDownloadBytes(match.previewHqMp3Url)
                    ?: error("Failed to download preview audio from ${match.previewHqMp3Url}")

                if (!isLikelyValidAudioBytes(audioBytes)) {
                    error("Downloaded bytes (${audioBytes.size}) failed audio validation for $normalizedCue")
                }

                tempFile = File.createTempFile("sfx_", ".tmp", sfxDir)
                FileOutputStream(tempFile).use { it.write(audioBytes) }

                if (destFile.exists()) {
                    destFile.delete()
                }
                if (!tempFile.renameTo(destFile)) {
                    tempFile.copyTo(destFile, overwrite = true)
                    tempFile.delete()
                }
                DiagnosticLogBuffer.record(
                    "TF_SFX",
                    "Downloaded CC0 SFX: ${destFile.name} (${formatBytes(destFile.length())}, ${match.name})"
                )
                SfxResolveResult(
                    normalizedCue = normalizedCue,
                    file = destFile,
                    fromCache = false,
                    source = SfxSource.FREESOUND
                )
            } catch (e: Exception) {
                val reason = e.message ?: e.javaClass.simpleName
                DiagnosticLogBuffer.record(
                    "TF_SFX",
                    "Using cinematic synth for: $normalizedCue ($reason)"
                )
                SfxResolveResult(
                    normalizedCue = normalizedCue,
                    file = null,
                    fromCache = false,
                    source = SfxSource.SYNTH_FALLBACK,
                    errorMessage = reason
                )
            } finally {
                if (tempFile != null && tempFile.exists()) {
                    runCatching { tempFile.delete() }
                }
            }
        }

        fun getCacheStats(sfxDir: File): SfxCacheStats {
            if (!sfxDir.exists() || !sfxDir.isDirectory) return SfxCacheStats(0, 0L)
            val files = sfxDir.listFiles()?.filter { it.isFile && isValidSfxFilename(it.name) } ?: emptyList()
            return SfxCacheStats(
                fileCount = files.size,
                totalBytes = files.sumOf { it.length() }
            )
        }

        fun clearCache(sfxDir: File): Int {
            if (!sfxDir.exists() || !sfxDir.isDirectory) return 0
            val files = sfxDir.listFiles()?.filter {
                it.isFile && (isValidSfxFilename(it.name) || it.name.endsWith(".tmp"))
            } ?: emptyList()
            var removed = 0
            for (f in files) {
                if (f.delete()) {
                    if (isValidSfxFilename(f.name)) removed++
                }
            }
            if (removed > 0) {
                DiagnosticLogBuffer.record("TF_SFX", "Cleared $removed cached SFX file(s)")
            }
            return removed
        }
    }

    fun sfxDir(): File = getSfxDir(context)

    fun getCacheStats(): SfxCacheStats = getCacheStats(sfxDir())

    fun clearCache(): Int = clearCache(sfxDir())

    fun resolveOrDownloadCue(rawCue: String, freesoundApiKey: String): SfxResolveResult {
        return resolveOrDownloadCue(
            sfxDir = sfxDir(),
            rawCue = rawCue,
            freesoundApiKey = freesoundApiKey,
            httpGetText = { url -> executeGetText(url) },
            httpDownloadBytes = { url -> executeGetBytes(url) }
        )
    }

    fun resolveAllCues(
        rawCues: Collection<String>,
        freesoundApiKey: String
    ): Map<String, File> {
        val uniqueCues = LinkedHashSet<String>()
        for (raw in rawCues) {
            val normalized = normalizeCueName(raw)
            if (normalized.isNotEmpty()) {
                uniqueCues.add(normalized)
            }
        }
        if (uniqueCues.isEmpty()) return emptyMap()

        val resolved = LinkedHashMap<String, File>()
        for (cue in uniqueCues) {
            val res = runCatching { resolveOrDownloadCue(cue, freesoundApiKey) }.getOrNull()
            val file = res?.file
            if (file != null && isCacheFileValid(file)) {
                resolved[cue] = file
            }
        }
        return resolved
    }

    /**
     * Resolves and caches all unique `sfx` cues referenced across [scenes] (plus `DARK_AMBIENCE`
     * when dark/horror ambience applies). Never throws on network/offline failure.
     */
    fun prefetchCuesForScenes(
        scenes: List<SceneScript>,
        style: AnimationStyle,
        freesoundApiKey: String
    ): Map<String, File> {
        val cues = SfxTimelineMixer.collectRequiredSfxCues(scenes, style)
        return resolveAllCues(cues, freesoundApiKey)
    }

    private fun executeGetText(url: String): String? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                error("HTTP ${resp.code}")
            }
            return resp.body?.string()
        }
    }

    private fun executeGetBytes(url: String): ByteArray? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "audio/mpeg,audio/*,*/*")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                error("HTTP ${resp.code}")
            }
            val len = resp.body?.contentLength() ?: -1L
            if (len > MAX_SFX_BYTES) {
                error("SFX preview exceeds ${formatBytes(MAX_SFX_BYTES)} limit")
            }
            val bytes = resp.body?.bytes() ?: return null
            if (bytes.size > MAX_SFX_BYTES) {
                error("Downloaded SFX exceeds ${formatBytes(MAX_SFX_BYTES)} limit")
            }
            return bytes
        }
    }
}
