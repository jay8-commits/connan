package com.example.tts

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.example.model.AnimationStyle
import com.example.model.BgmSourceMode
import com.example.model.HudWidget
import com.example.model.SceneScript
import com.example.model.StatusPill
import com.example.model.WorldFx
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.random.Random

enum class ProceduralSfxCue {
    WHOOSH_CUT,
    POP_CALLOUT,
    DING_SUCCESS,
    BUZZ_ERROR,
    SUB_BASS_IMPACT,
    DOOR_KNOCK_3X,
    HEARTBEAT_THUMP,
    TENSION_RISER,
    ELECTRIC_HUM;

    companion object {
        fun fromRaw(raw: String?): ProceduralSfxCue? {
            val clean = raw?.trim()?.uppercase(Locale.US) ?: return null
            return entries.firstOrNull { it.name == clean } ?: when (clean) {
                "DOOR_KNOCK", "KNOCK", "KNOCK_3X" -> DOOR_KNOCK_3X
                "HEARTBEAT", "THUMP" -> HEARTBEAT_THUMP
                "RISER", "TENSION" -> TENSION_RISER
                "HUM", "ELECTRIC", "BUZZ_ELECTRIC" -> ELECTRIC_HUM
                else -> null
            }
        }
    }
}

data class ScheduledSfxEvent(
    val timeSec: Double,
    val cue: ProceduralSfxCue,
    val seed: Int = 0,
    val cueTag: String = cue.name
)

/**
 * 44.1kHz mono SFX timeline scheduler, cached CC0 MediaCodec decoder + linear resampler,
 * and multi-layered cinematic horror procedural PCM synthesizer.
 */
object SfxTimelineMixer {

    const val SAMPLE_RATE = 44100
    const val SCENE_SFX_GAIN_DB = -11.0
    const val SUB_BASS_IMPACT_GAIN_DB = -12.0
    const val DARK_AMBIENCE_BED_DB = -26.0
    const val DARK_AMBIENCE_FADE_SEC = 1.0

    val SCENE_SFX_TARGET_PEAK: Float = 10.0.pow(SCENE_SFX_GAIN_DB / 20.0).toFloat() // ~0.2818
    val SUB_BASS_IMPACT_TARGET_PEAK: Float = 10.0.pow(SUB_BASS_IMPACT_GAIN_DB / 20.0).toFloat() // ~0.2512
    val DARK_AMBIENCE_TARGET_PEAK: Float = 10.0.pow(DARK_AMBIENCE_BED_DB / 20.0).toFloat() // ~0.0501

    private val DARK_HORROR_CUE_TAGS = setOf(
        "DARK_AMBIENCE",
        "SUB_BASS_IMPACT",
        "HEARTBEAT_THUMP",
        "TENSION_RISER",
        "DOOR_SLAM",
        "DOOR_KNOCK_3X",
        "FLASHLIGHT_CLICK",
        "ELECTRIC_HUM",
        "GLASS_TAP"
    )

    private val DARK_HORROR_TEXT_KEYWORDS = listOf(
        "katok",
        "kumakatok",
        "tibok",
        "puso",
        "multo",
        "dilim",
        "lagim",
        "takot",
        "kababalaghan",
        "flashlight",
        "kulog"
    )

    fun buildSfxTimeline(
        scenes: List<SceneScript>,
        sceneStartMs: List<Double>,
        sceneEndMs: List<Double>,
        style: AnimationStyle,
        alwaysTriggerSceneBoundarySfx: Boolean = false,
        sceneTransitionSwooshEnabled: Boolean = true
    ): List<ScheduledSfxEvent> = buildSfxTimelineInternal(
        scenes = scenes,
        sceneStartMs = sceneStartMs,
        sceneEndMs = sceneEndMs,
        style = style,
        alwaysTriggerSceneBoundarySfx = alwaysTriggerSceneBoundarySfx,
        includeExplicitSceneCues = true,
        sceneTransitionSwooshEnabled = sceneTransitionSwooshEnabled
    )

    private fun buildSfxTimelineInternal(
        scenes: List<SceneScript>,
        sceneStartMs: List<Double>,
        sceneEndMs: List<Double>,
        style: AnimationStyle,
        alwaysTriggerSceneBoundarySfx: Boolean,
        includeExplicitSceneCues: Boolean,
        sceneTransitionSwooshEnabled: Boolean
    ): List<ScheduledSfxEvent> {
        if (scenes.isEmpty() || sceneStartMs.isEmpty()) return emptyList()
        val events = mutableListOf<ScheduledSfxEvent>()

        // 1. Opening hook impact (0.1s for custom HTML/SVG storyboards, 0.2s default)
        val openingImpactTime = if (alwaysTriggerSceneBoundarySfx) 0.10 else 0.20
        events += ScheduledSfxEvent(
            timeSec = openingImpactTime,
            cue = ProceduralSfxCue.SUB_BASS_IMPACT,
            seed = 101
        )

        for (idx in scenes.indices) {
            val scene = scenes[idx]
            val startMs = sceneStartMs.getOrNull(idx) ?: continue
            val endMs = sceneEndMs.getOrNull(idx) ?: startMs
            val durMs = (endMs - startMs).coerceAtLeast(300.0)
            val startSec = startMs / 1000.0

            // 2. Scene cut whoosh on transitions (idx > 0) only when enabled
            if (sceneTransitionSwooshEnabled && idx > 0) {
                events += ScheduledSfxEvent(timeSec = startSec, cue = ProceduralSfxCue.WHOOSH_CUT, seed = 409 + idx)
            }

            // 3. Status pill & callout banner triggers
            val effectivePill = if (scene.statusPill != StatusPill.NONE) {
                scene.statusPill
            } else if (style == AnimationStyle.TECH_EXPLAINER || style == AnimationStyle.CROSS_SECTION) {
                when ((scene.sceneId - 1).coerceAtLeast(0) % 4) {
                    0 -> StatusPill.GOAL
                    1 -> StatusPill.PROBLEM
                    2 -> StatusPill.FIX
                    else -> StatusPill.SECRET
                }
            } else {
                StatusPill.NONE
            }

            val hasBanner = scene.calloutBanner.isNotBlank() ||
                scene.topicPillLabel.isNotBlank() ||
                style == AnimationStyle.TECH_EXPLAINER ||
                style == AnimationStyle.CROSS_SECTION

            if (alwaysTriggerSceneBoundarySfx) {
                events += ScheduledSfxEvent(timeSec = startSec, cue = ProceduralSfxCue.POP_CALLOUT, seed = idx)
            } else if (hasBanner || effectivePill != StatusPill.NONE) {
                events += ScheduledSfxEvent(timeSec = startSec + 0.08, cue = ProceduralSfxCue.POP_CALLOUT, seed = idx)
            }

            when (effectivePill) {
                StatusPill.GOAL, StatusPill.FIX -> {
                    events += ScheduledSfxEvent(timeSec = startSec + 0.14, cue = ProceduralSfxCue.DING_SUCCESS, seed = idx)
                }
                StatusPill.PROBLEM -> {
                    events += ScheduledSfxEvent(timeSec = startSec + 0.12, cue = ProceduralSfxCue.BUZZ_ERROR, seed = idx)
                }
                else -> Unit
            }

            // Textual ✓ / ✕ cue markers in banners
            if (scene.calloutBanner.contains("✓") || scene.calloutBanner.contains("FIX", ignoreCase = true)) {
                events += ScheduledSfxEvent(timeSec = startSec + 0.18, cue = ProceduralSfxCue.DING_SUCCESS, seed = idx + 11)
            }
            if (scene.calloutBanner.contains("✕") || scene.calloutBanner.contains("ERROR", ignoreCase = true)) {
                events += ScheduledSfxEvent(timeSec = startSec + 0.18, cue = ProceduralSfxCue.BUZZ_ERROR, seed = idx + 19)
            }

            // 4. Checklist row ding reveals (every 0.6s)
            val effectiveWidget = if (scene.hudWidget != HudWidget.NONE) {
                scene.hudWidget
            } else if ((style == AnimationStyle.TECH_EXPLAINER || style == AnimationStyle.CROSS_SECTION) &&
                ((scene.sceneId - 1).coerceAtLeast(0) % 3 == 2)
            ) {
                HudWidget.ANIMATED_CHECKLIST
            } else {
                HudWidget.NONE
            }
            if (effectiveWidget == HudWidget.ANIMATED_CHECKLIST) {
                val itemCount = if (scene.checklistItems.isEmpty()) 3 else scene.checklistItems.size.coerceIn(1, 4)
                for (itemIdx in 0 until itemCount) {
                    val tickMs = itemIdx * 600.0 + 160.0
                    if (tickMs < durMs - 120.0) {
                        events += ScheduledSfxEvent(
                            timeSec = startSec + tickMs / 1000.0,
                            cue = ProceduralSfxCue.DING_SUCCESS,
                            seed = 700 + itemIdx
                        )
                    }
                }
            }

            // 5. Coin rain shimmer chimes
            if (scene.worldFx == WorldFx.COIN_RAIN) {
                val offsetsMs = listOf(160.0, 960.0, 1820.0, 2680.0)
                offsetsMs.forEachIndexed { hitIdx, off ->
                    if (off < durMs - 240.0) {
                        events += ScheduledSfxEvent(
                            timeSec = startSec + off / 1000.0,
                            cue = ProceduralSfxCue.DING_SUCCESS,
                            seed = 900 + hitIdx
                        )
                    }
                }
            }

            // 6. Explicit scene SFX cues from JSON "sfx" field
            val scheduledCuesInScene = mutableSetOf<ProceduralSfxCue>()
            if (includeExplicitSceneCues) {
                var explicitSlot = 0
                for (rawCue in scene.sfxCues) {
                    val normalized = SfxAssetRepository.normalizeCueName(rawCue)
                    if (normalized.isEmpty()) continue
                    if (normalized == "DARK_AMBIENCE") continue // Continuous -26 dB ambience bed
                    val mappedCue = ProceduralSfxCue.fromRaw(normalized)
                    if (mappedCue != null) {
                        scheduledCuesInScene += mappedCue
                    }
                    val fallbackEnum = mappedCue ?: when {
                        normalized.contains("CLICK") || normalized.contains("POP") || normalized.contains("TAP") ->
                            ProceduralSfxCue.POP_CALLOUT
                        normalized.contains("PRINT") || normalized.contains("PAPER") || normalized.contains("WHOOSH") ->
                            ProceduralSfxCue.WHOOSH_CUT
                        else -> ProceduralSfxCue.SUB_BASS_IMPACT
                    }
                    val offsetSec = explicitSlot * 0.35
                    if (offsetSec * 1000.0 < durMs - 80.0) {
                        events += ScheduledSfxEvent(
                            timeSec = startSec + offsetSec,
                            cue = fallbackEnum,
                            seed = 1200 + idx * 17 + explicitSlot,
                            cueTag = normalized
                        )
                    }
                    explicitSlot++
                }
            } else {
                scene.sfxCues.forEach { rawCue ->
                    ProceduralSfxCue.fromRaw(rawCue)?.let { scheduledCuesInScene += it }
                }
            }

            // 7. Contextual atmospheric/technical SFX from Tagalog narration & callouts
            val contextText = "${scene.tagalogNarration} ${scene.calloutBanner} ${scene.topicPillLabel}".lowercase()
            val contextualCues = buildList {
                if (contextText.contains("katok") || contextText.contains("kumakatok")) {
                    add(ProceduralSfxCue.DOOR_KNOCK_3X)
                }
                if (contextText.contains("tibok") || contextText.contains("puso")) {
                    add(ProceduralSfxCue.HEARTBEAT_THUMP)
                }
                if (contextText.contains("panganib") || contextText.contains("delikado") || contextText.contains("babala")) {
                    add(ProceduralSfxCue.TENSION_RISER)
                }
                if (contextText.contains("solar") || contextText.contains("kuryente") || contextText.contains("inverter")) {
                    add(ProceduralSfxCue.ELECTRIC_HUM)
                }
            }
            contextualCues
                .filter { it !in scheduledCuesInScene }
                .forEachIndexed { cIdx, cue ->
                    val offsetSec = if (durMs > 600.0) 0.14 + cIdx * 0.30 else 0.04
                    if (offsetSec * 1000.0 < durMs - 60.0) {
                        events += ScheduledSfxEvent(
                            timeSec = startSec + offsetSec,
                            cue = cue,
                            seed = 1500 + idx * 23 + cIdx
                        )
                    }
                }
        }
        return events
    }

    fun shouldEnableDarkAmbience(
        scenes: List<SceneScript>,
        style: AnimationStyle? = null,
        darkAmbienceBedEnabled: Boolean = true
    ): Boolean {
        if (!darkAmbienceBedEnabled) return false
        if (style == AnimationStyle.DARK_SUSPENSE) return true
        for (scene in scenes) {
            for (rawCue in scene.sfxCues) {
                if (SfxAssetRepository.normalizeCueName(rawCue) in DARK_HORROR_CUE_TAGS) {
                    return true
                }
            }
            val text = "${scene.tagalogNarration} ${scene.calloutBanner} ${scene.topicPillLabel}".lowercase(Locale.US)
            if (DARK_HORROR_TEXT_KEYWORDS.any { text.contains(it) }) {
                return true
            }
        }
        return false
    }

    fun shouldUseDarkAmbienceBed(
        scenes: List<SceneScript>,
        style: AnimationStyle,
        darkAmbienceBedEnabled: Boolean = true
    ): Boolean = shouldEnableDarkAmbience(scenes, style, darkAmbienceBedEnabled)

    fun collectRequiredSfxCues(
        scenes: List<SceneScript>,
        style: AnimationStyle? = null,
        darkAmbienceBedEnabled: Boolean = true,
        bgmSourceMode: BgmSourceMode? = null
    ): List<String> {
        val unique = LinkedHashSet<String>()
        for (scene in scenes) {
            for (rawCue in scene.sfxCues) {
                val normalized = SfxAssetRepository.normalizeCueName(rawCue)
                if (normalized.isNotEmpty()) {
                    unique.add(normalized)
                }
            }
        }
        val includeDarkAmbience = when (bgmSourceMode) {
            BgmSourceMode.DARK_HORROR_DRONE -> true
            BgmSourceMode.NONE, BgmSourceMode.AMBIENT_LOFI_SYNTH, BgmSourceMode.CUSTOM_AUDIO -> false
            null -> shouldEnableDarkAmbience(scenes, style, darkAmbienceBedEnabled)
        }
        if (includeDarkAmbience) {
            unique.add("DARK_AMBIENCE")
        } else if (bgmSourceMode != null) {
            unique.remove("DARK_AMBIENCE")
        }
        return unique.toList()
    }

    fun synthesizeCueSamples(
        cue: ProceduralSfxCue,
        sampleRate: Int = SAMPLE_RATE,
        seed: Int = 0
    ): FloatArray = when (cue) {
        ProceduralSfxCue.WHOOSH_CUT -> synthesizeWhoosh(sampleRate, seed)
        ProceduralSfxCue.POP_CALLOUT -> synthesizePop(sampleRate)
        ProceduralSfxCue.DING_SUCCESS -> synthesizeDingSuccess(sampleRate, seed)
        ProceduralSfxCue.BUZZ_ERROR -> synthesizeBuzzError(sampleRate)
        ProceduralSfxCue.SUB_BASS_IMPACT -> synthesizeSubBassImpact(sampleRate, seed)
        ProceduralSfxCue.DOOR_KNOCK_3X -> synthesizeDoorKnock3x(sampleRate)
        ProceduralSfxCue.HEARTBEAT_THUMP -> synthesizeHeartbeatThump(sampleRate)
        ProceduralSfxCue.TENSION_RISER -> synthesizeTensionRiser(sampleRate, seed)
        ProceduralSfxCue.ELECTRIC_HUM -> synthesizeElectricHum(sampleRate, seed)
    }

    fun synthesizeCueByTag(
        rawCueTag: String,
        sampleRate: Int = SAMPLE_RATE,
        seed: Int = 0
    ): FloatArray {
        val tag = SfxAssetRepository.normalizeCueName(rawCueTag)
        ProceduralSfxCue.fromRaw(tag)?.let { procedural ->
            return synthesizeCueSamples(procedural, sampleRate = sampleRate, seed = seed)
        }
        return when (tag) {
            "DOOR_SLAM" -> synthesizeDoorSlam(sampleRate, seed)
            "FLASHLIGHT_CLICK" -> synthesizeFlashlightClick(sampleRate)
            "PAPER_RUSTLE" -> synthesizePaperRustle(sampleRate, seed)
            "PRINTER_PRINT" -> synthesizePrinterPrint(sampleRate, seed)
            "GLASS_TAP" -> synthesizeGlassTap(sampleRate)
            "DARK_AMBIENCE" -> synthesizeDarkAmbience(sampleRate, seed)
            else -> synthesizeGenericAtmosphericHit(sampleRate, seed)
        }
    }

    fun resolveNormalizedEventSamples(
        ev: ScheduledSfxEvent,
        sampleRate: Int = SAMPLE_RATE,
        resolvedSfxPcmByTag: Map<String, FloatArray> = emptyMap(),
        normalizedCache: MutableMap<String, FloatArray> = HashMap()
    ): FloatArray {
        val normalizedTag = SfxAssetRepository.normalizeCueName(ev.cueTag)
        val isSubBassImpact = normalizedTag == ProceduralSfxCue.SUB_BASS_IMPACT.name ||
            ev.cue == ProceduralSfxCue.SUB_BASS_IMPACT
        val targetPeak = if (isSubBassImpact) {
            minOf(SCENE_SFX_TARGET_PEAK, SUB_BASS_IMPACT_TARGET_PEAK)
        } else {
            SCENE_SFX_TARGET_PEAK
        }
        val cacheKey = if (isSubBassImpact) "$normalizedTag#sub12" else normalizedTag
        val custom = resolvedSfxPcmByTag[normalizedTag]?.takeIf { it.isNotEmpty() }
            ?: resolvedSfxPcmByTag[ev.cue.name]?.takeIf { it.isNotEmpty() }
        return if (custom != null) {
            normalizedCache.getOrPut(cacheKey) {
                val deClicked = AudioDeClickProcessor.removeDcAndApplyCosineFades(
                    samples = custom,
                    sampleRate = sampleRate,
                    fadeInMs = AudioDeClickProcessor.SFX_DECLICK_FADE_MS,
                    fadeOutMs = AudioDeClickProcessor.SFX_DECLICK_FADE_MS
                )
                normalizePeakToTargetGain(deClicked, targetPeak)
            }
        } else {
            val synth = synthesizeCueByTag(normalizedTag, sampleRate = sampleRate, seed = ev.seed)
            val deClicked = AudioDeClickProcessor.removeDcAndApplyCosineFadesInPlace(
                samples = synth,
                sampleRate = sampleRate,
                fadeInMs = AudioDeClickProcessor.SFX_DECLICK_FADE_MS,
                fadeOutMs = AudioDeClickProcessor.SFX_DECLICK_FADE_MS
            )
            normalizePeakToTargetGain(deClicked, targetPeak)
        }
    }

    fun prepareDarkAmbienceLoop(
        sampleRate: Int = SAMPLE_RATE,
        customAmbienceMono: FloatArray? = null
    ): FloatArray {
        val rawAmbience = customAmbienceMono?.takeIf { it.isNotEmpty() }
            ?: synthesizeDarkAmbience(sampleRate, seed = 777)
        val deClicked = AudioDeClickProcessor.removeDcAndApplyCosineFades(
            samples = rawAmbience,
            sampleRate = sampleRate,
            fadeInMs = AudioDeClickProcessor.SFX_DECLICK_FADE_MS,
            fadeOutMs = AudioDeClickProcessor.SFX_DECLICK_FADE_MS
        )
        return normalizePeakToTargetGain(deClicked, DARK_AMBIENCE_TARGET_PEAK)
    }

    fun mixSfxEventsIntoBuffer(
        mix: FloatArray,
        events: List<ScheduledSfxEvent>,
        sampleRate: Int = SAMPLE_RATE,
        resolvedSfxPcmByTag: Map<String, FloatArray> = emptyMap()
    ) {
        if (mix.isEmpty() || events.isEmpty()) return
        val normalizedCache = HashMap<String, FloatArray>()
        for (ev in events) {
            val startSample = (ev.timeSec * sampleRate).toInt()
            if (startSample < 0 || startSample >= mix.size) continue
            val samples = resolveNormalizedEventSamples(
                ev = ev,
                sampleRate = sampleRate,
                resolvedSfxPcmByTag = resolvedSfxPcmByTag,
                normalizedCache = normalizedCache
            )
            for (k in samples.indices) {
                val pos = startSample + k
                if (pos >= mix.size) break
                mix[pos] += samples[k]
            }
        }
    }

    fun mixLoopedDarkAmbience(
        mix: FloatArray,
        sampleRate: Int = SAMPLE_RATE,
        customAmbienceMono: FloatArray? = null
    ) {
        if (mix.isEmpty()) return
        val ambience = prepareDarkAmbienceLoop(sampleRate, customAmbienceMono)
        if (ambience.isEmpty()) return

        val fadeSamples = (DARK_AMBIENCE_FADE_SEC * sampleRate).toInt().coerceIn(1, mix.size / 2 + 1)
        for (i in mix.indices) {
            val envIn = if (i < fadeSamples) i.toFloat() / fadeSamples.toFloat() else 1f
            val distFromEnd = mix.size - 1 - i
            val envOut = if (distFromEnd < fadeSamples) {
                distFromEnd.coerceAtLeast(0).toFloat() / fadeSamples.toFloat()
            } else {
                1f
            }
            val env = minOf(envIn, envOut)
            mix[i] += ambience[i % ambience.size] * env
        }
    }

    fun normalizePeakToTargetGain(
        samples: FloatArray,
        targetPeak: Float
    ): FloatArray {
        if (samples.isEmpty()) return samples
        var maxAbs = 0f
        for (s in samples) {
            val a = abs(s)
            if (a > maxAbs) maxAbs = a
        }
        if (maxAbs < 1e-6f) return samples
        val scale = targetPeak / maxAbs
        return FloatArray(samples.size) { idx ->
            (samples[idx] * scale).coerceIn(-1.0f, 1.0f)
        }
    }

    fun downmixInterleavedShortsToMono(
        interleavedPcm16: ShortArray,
        srcChannels: Int
    ): FloatArray {
        if (interleavedPcm16.isEmpty()) return FloatArray(0)
        val ch = srcChannels.coerceAtLeast(1)
        val frameCount = interleavedPcm16.size / ch
        if (frameCount <= 0) return FloatArray(0)

        val mono = FloatArray(frameCount)
        if (ch == 1) {
            for (i in 0 until frameCount) {
                mono[i] = interleavedPcm16[i] / 32768f
            }
        } else {
            val invCh = 1f / ch.toFloat()
            for (i in 0 until frameCount) {
                var sum = 0f
                val base = i * ch
                for (c in 0 until ch) {
                    sum += interleavedPcm16[base + c] / 32768f
                }
                mono[i] = (sum * invCh).coerceIn(-1.0f, 1.0f)
            }
        }
        return mono
    }

    fun resampleLinear(
        mono: FloatArray,
        srcSampleRate: Int,
        targetSampleRate: Int = SAMPLE_RATE
    ): FloatArray {
        if (mono.isEmpty() || srcSampleRate <= 0 || targetSampleRate <= 0) return FloatArray(0)
        if (srcSampleRate == targetSampleRate) return mono

        val ratio = srcSampleRate.toDouble() / targetSampleRate.toDouble()
        val dstCount = round((mono.size.toDouble() * targetSampleRate.toDouble()) / srcSampleRate.toDouble())
            .toInt()
            .coerceAtLeast(1)
        val resampled = FloatArray(dstCount)
        for (i in 0 until dstCount) {
            val srcPos = i * ratio
            val idx0 = srcPos.toInt().coerceIn(0, mono.size - 1)
            val idx1 = (idx0 + 1).coerceIn(0, mono.size - 1)
            val frac = (srcPos - idx0).toFloat()
            resampled[i] = (mono[idx0] * (1.0f - frac) + mono[idx1] * frac).coerceIn(-1.0f, 1.0f)
        }
        return resampled
    }

    /**
     * Downmixes interleaved multi-channel 16-bit PCM to mono FloatArray in [-1, 1]
     * and applies linear sample-rate resampling to [targetSampleRate].
     */
    fun downmixAndResampleToMonoFloat(
        interleavedPcm16: ShortArray,
        srcSampleRate: Int,
        srcChannels: Int,
        targetSampleRate: Int = SAMPLE_RATE
    ): FloatArray {
        val mono = downmixInterleavedShortsToMono(interleavedPcm16, srcChannels)
        return resampleLinear(mono, srcSampleRate, targetSampleRate)
    }

    fun decodeFileToMonoPcm(
        file: File,
        targetSampleRate: Int = SAMPLE_RATE
    ): FloatArray = decodeAudioFileToMonoFloat(file, targetSampleRate) ?: FloatArray(0)

    fun decodeAudioFileToMonoFloat(
        file: File,
        targetSampleRate: Int = SAMPLE_RATE
    ): FloatArray? {
        if (!file.isFile || file.length() <= 44L) return null
        return runCatching {
            val head = ByteArray(12)
            file.inputStream().use { it.read(head) }
            val isWav = head[0] == 'R'.code.toByte() &&
                head[1] == 'I'.code.toByte() &&
                head[2] == 'F'.code.toByte() &&
                head[3] == 'F'.code.toByte()
            if (isWav) {
                val wavBytes = file.readBytes()
                val pcm44100 = AudioPcmStitcher.decodeWavBytesToPcm44100Mono(wavBytes)
                val shortCount = pcm44100.size / 2
                if (shortCount <= 0) return null
                val shorts = ShortArray(shortCount)
                ByteBuffer.wrap(pcm44100).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shorts)
                return downmixAndResampleToMonoFloat(
                    interleavedPcm16 = shorts,
                    srcSampleRate = AudioPcmStitcher.TARGET_SAMPLE_RATE,
                    srcChannels = 1,
                    targetSampleRate = targetSampleRate
                )
            }

            val extractor = MediaExtractor()
            var codec: MediaCodec? = null
            try {
                extractor.setDataSource(file.absolutePath)
                var trackIdx = -1
                var inputFormat: MediaFormat? = null
                for (i in 0 until extractor.trackCount) {
                    val fmt = extractor.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("audio/")) {
                        trackIdx = i
                        inputFormat = fmt
                        break
                    }
                }
                if (trackIdx < 0 || inputFormat == null) return null

                extractor.selectTrack(trackIdx)
                val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: return null
                var srcSampleRate = if (inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                } else SAMPLE_RATE
                var srcChannels = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else 1

                codec = MediaCodec.createDecoderByType(mime)
                codec.configure(inputFormat, null, null, 0)
                codec.start()

                val rawOut = ByteArrayOutputStream()
                val info = MediaCodec.BufferInfo()
                var sawInEos = false
                var sawOutEos = false
                var stalls = 0

                while (!sawOutEos) {
                    if (!sawInEos) {
                        val inIdx = codec.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx)!!
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInEos = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                    when {
                        outIdx >= 0 -> {
                            stalls = 0
                            val outBuf = codec.getOutputBuffer(outIdx)
                            if (outBuf != null && info.size > 0) {
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                val chunk = ByteArray(info.size)
                                outBuf.get(chunk)
                                rawOut.write(chunk)
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                sawOutEos = true
                            }
                        }
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            stalls = 0
                            val outFmt = codec.outputFormat
                            if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                srcSampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            }
                            if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                srcChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            }
                        }
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            stalls++
                            if (stalls > 500) break
                        }
                    }
                }

                val rawPcmBytes = rawOut.toByteArray()
                val shortCount = rawPcmBytes.size / 2
                if (shortCount <= 0) return null
                val interleaved = ShortArray(shortCount)
                ByteBuffer.wrap(rawPcmBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(interleaved)
                downmixAndResampleToMonoFloat(
                    interleavedPcm16 = interleaved,
                    srcSampleRate = srcSampleRate,
                    srcChannels = srcChannels,
                    targetSampleRate = targetSampleRate
                )
            } finally {
                runCatching { codec?.stop() }
                runCatching { codec?.release() }
                runCatching { extractor.release() }
            }
        }.getOrNull()
    }

    // ---- Upgraded Multi-Layered Cinematic Horror Procedural Synthesizers ----

    private fun synthesizeWhoosh(sampleRate: Int, seed: Int): FloatArray {
        val len = (0.30 * sampleRate).toInt().coerceAtLeast(1)
        val out = FloatArray(len)
        val rng = Random(seed)
        var lp = 0f
        var hpIn = 0f
        var hpOut = 0f
        for (k in 0 until len) {
            val frac = k.toFloat() / len.toFloat()
            val env = sin(PI * frac).toFloat()
            val cutoff = 0.045f + 0.25f * env
            val white = rng.nextFloat() * 2f - 1f
            hpOut = 0.90f * (hpOut + white - hpIn)
            hpIn = white
            lp += (hpOut - lp) * cutoff
            out[k] = (lp * env * 0.24f).coerceIn(-1.0f, 1.0f)
        }
        return out
    }

    private fun synthesizePop(sampleRate: Int): FloatArray {
        val len = (0.09 * sampleRate).toInt().coerceAtLeast(1)
        val out = FloatArray(len)
        val attackSamples = (0.004 * sampleRate).toInt().coerceAtLeast(1)
        val startFreq = 520.0
        val peakFreq = 1280.0
        var phase = 0.0
        for (k in 0 until len) {
            val t = k.toDouble() / sampleRate.toDouble()
            val frac = k.toDouble() / len.toDouble()
            val freq = if (frac < 0.45) {
                startFreq + (peakFreq - startFreq) * (frac / 0.45)
            } else {
                peakFreq - (peakFreq - startFreq * 1.4) * ((frac - 0.45) / 0.55)
            }
            phase += (2.0 * PI * freq) / sampleRate.toDouble()
            val attack = if (k < attackSamples) k.toFloat() / attackSamples else 1f
            val decay = exp(-t * 34.0).toFloat()
            out[k] = (sin(phase).toFloat() * attack * decay * 0.20f).coerceIn(-1.0f, 1.0f)
        }
        return out
    }

    private fun synthesizeDingSuccess(sampleRate: Int, seed: Int): FloatArray {
        val len = (0.26 * sampleRate).toInt().coerceAtLeast(1)
        val out = FloatArray(len)
        val attackSamples = (0.002 * sampleRate).toInt().coerceAtLeast(1)
        val baseFreq = 1318.51 * (1.0 + (seed % 4) * 0.05)
        for (k in 0 until len) {
            val t = k.toDouble() / sampleRate.toDouble()
            val attack = if (k < attackSamples) k.toFloat() / attackSamples else 1f
            val decay1 = exp(-t * 14.0)
            val decay2 = exp(-t * 24.0)
            val wave = (
                sin(2.0 * PI * baseFreq * t) * 0.55 * decay1 +
                    sin(2.0 * PI * (baseFreq * 1.498) * t) * 0.30 * decay1 +
                    sin(2.0 * PI * (baseFreq * 2.0) * t) * 0.20 * decay2
                ).toFloat()
            out[k] = (wave * attack * 0.16f).coerceIn(-1.0f, 1.0f)
        }
        return out
    }

    private fun synthesizeBuzzError(sampleRate: Int): FloatArray {
        val len = (0.24 * sampleRate).toInt().coerceAtLeast(1)
        val out = FloatArray(len)
        val attackSamples = (0.004 * sampleRate).toInt().coerceAtLeast(1)
        for (k in 0 until len) {
            val t = k.toDouble() / sampleRate.toDouble()
            val frac = k.toDouble() / len.toDouble()
            val pulseEnv = if (frac < 0.44) {
                sin(PI * (frac / 0.44)).toFloat()
            } else if (frac > 0.52) {
                sin(PI * ((frac - 0.52) / 0.48)).toFloat()
            } else {
                0.08f
            }
            val attack = if (k < attackSamples) k.toFloat() / attackSamples else 1f
            val raw = (
                sin(2.0 * PI * 145.0 * t) * 0.62 +
                    sin(2.0 * PI * 290.0 * t) * 0.25 +
                    sin(2.0 * PI * 435.0 * t) * 0.14
                ).toFloat()
            out[k] = (raw * pulseEnv * attack * exp(-t * 4.0).toFloat() * 0.22f).coerceIn(-1.0f, 1.0f)
        }
        return out
    }

    private fun synthesizeSubBassImpact(sampleRate: Int, seed: Int): FloatArray {
        val len = (0.48 * sampleRate).toInt().coerceAtLeast(1)
        val out = FloatArray(len)
        val attackSamples = (0.004 * sampleRate).toInt().coerceAtLeast(1)
        val rng = Random(seed + 19)
        var phase = 0.0
        var punchPhase = 0.0
        var noiseLp = 0f
        for (k in 0 until len) {
            val t = k.toDouble() / sampleRate.toDouble()
            val freq = 118.0 * exp(-t * 9.5) + 34.0
            phase += (2.0 * PI * freq) / sampleRate.toDouble()
            val punchFreq = 220.0 * exp(-t * 28.0) + 55.0
            punchPhase += (2.0 * PI * punchFreq) / sampleRate.toDouble()

            val white = rng.nextFloat() * 2f - 1f
            noiseLp += (white - noiseLp) * 0.16f
            val noiseBurst = noiseLp * exp(-t * 24.0).toFloat() * 0.35f

            val subBody = (sin(phase) * 0.78 + sin(phase * 2.0) * 0.18).toFloat() * exp(-t * 5.8).toFloat()
            val punchTransient = sin(punchPhase).toFloat() * exp(-t * 26.0).toFloat() * 0.40f
            val attack = if (k < attackSamples) k.toFloat() / attackSamples else 1f
            out[k] = ((subBody + punchTransient + noiseBurst) * attack * 0.34f).coerceIn(-1.0f, 1.0f)
        }
        return out
    }

    private fun synthesizeDoorSlam(sampleRate: Int, seed: Int): FloatArray {
        val len = (0.55 * sampleRate).toInt().coerceAtLeast(1)
        val out = FloatArray(len)
        val rng = Random(seed + 53)
        var subPhase = 0.0
        var lpNoise = 0f
        var hpIn = 0f
        var hpOut = 0f
        for (k in 0 until len) {
            val t = k.toDouble() / sampleRate.toDouble()
            val attack = (t / 0.002).coerceIn(0.0, 1.0)
            val subFreq = 92.0 * exp(-t * 14.0) + 32.0
            subPhase += (2.0 * PI * subFreq) / sampleRate.toDouble()
            val thump = sin(subPhase) * exp(-t * 7.5) * 0.72
            val woodBody = (sin(2.0 * PI * 142.0 * t) * 0.50 + sin(2.0 * PI * 276.0 * t) * 0.25) * exp(-t * 14.0)

            val white = rng.nextFloat() * 2f - 1f
            hpOut = 0.85f * (hpOut + white - hpIn)
            hpIn = white
            lpNoise += (hpOut - lpNoise) * 0.28f
            val crack = lpNoise * exp(-t * 22.0).toFloat() * 0.55f

            out[k] = (((thump + woodBody).toFloat() + crack) * attack.toFloat() * 0.34f).coerceIn(-1.0f, 1.0f)
        }
        return out
    }

    private fun synthesizeDoorKnock3x(sampleRate: Int): FloatArray {
        val len = (0.58 * sampleRate).toInt().coerceAtLeast(1)
        val out = FloatArray(len)
        val knockStartsSec = doubleArrayOf(0.0, 0.18, 0.36)
        val knockPitchHz = doubleArrayOf(158.0, 148.0, 140.0)
        for (k in 0 until len) {
            val t = k.toDouble() / sampleRate.toDouble()
            var sum = 0.0
            for (n in knockStartsSec.indices) {
                val localT = t - knockStartsSec[n]
                if (localT >= 0.0 && localT < 0.14) {
                    val attack = (localT / 0.0025).coerceIn(0.0, 1.0)
                    val woodyDecay = exp(-localT * 30.0)
                    val freq = knockPitchHz[n] * exp(-localT * 6.0) + 72.0
                    val body = sin(2.0 * PI * freq * localT) * 0.72 +
                        sin(2.0 * PI * (freq * 2.15) * localT) * 0.28
                    val tapClick = sin(2.0 * PI * 680.0 * localT) * exp(-localT * 110.0) * 0.25
                    sum += (body * woodyDecay + tapClick) * attack
                }
            }
            out[k] = (sum * 0.30).toFloat().coerceIn(-1.0f, 1.0f)
        }
        return out
    }

    private fun synthesizeHeartbeatThump(sampleRate: Int): FloatArray {
        val len = (0.60 * sampleRate).toInt().coerceAtLeast(1)
        val out = FloatArray(len)
        val beatStarts = doubleArrayOf(0.0, 0.20)
        val beatGains = doubleArrayOf(1.0, 0.74)
        for (k in 0 until len) {
            val t = k.toDouble() / sampleRate.toDouble()
            var sum = 0.0
            for (b in beatStarts.indices) {
                val localT = t - beatStarts[b]
                if (localT >= 0.0 && localT < 0.20) {
                    val attack = (localT / 0.008).coerceIn(0.0, 1.0)
                    val decay = exp(-localT * 16.5)
                    val freq = (68.0 + b * 7.0) * exp(-localT * 4.5) + 33.0
                    val pulse = sin(2.0 * PI * freq * localT) * 0.85 +
                        sin(2.0 * PI * (freq * 2.0) * localT) * 0.20 +
                        sin(2.0 * PI * 110.0 * localT) * exp(-localT * 28.0) * 0.14
                    sum += pulse * attack * decay * beatGains[b]
                }
            }
            out[k] = (sum * 0.35).toFloat().coerceIn(-1.0f, 1.0f)
        }
        return out
    }

    private fun synthesizeTensionRiser(sampleRate: Int, seed: Int): FloatArray {
        val len = (0.95 * sampleRate).toInt().coerceAtLeast(1)
        val out = FloatArray(len)
        val rng = Random(seed + 77)
        var lp = 0f
        var hpPrevIn = 0f
        var hpPrevOut = 0f
        var synthPhase = 0.0
        var detunePhase = 0.0
        for (k in 0 until len) {
            val frac = k.toFloat() / len.toFloat()
            val swell = frac * frac
            val tailFade = if (frac > 0.90f) ((1.0f - frac) / 0.10f).coerceIn(0f, 1f) else 1f
            val white = rng.nextFloat() * 2f - 1f
            val hp = 0.94f * (hpPrevOut + white - hpPrevIn)
            hpPrevIn = white
            hpPrevOut = hp
            val cutoff = 0.03f + 0.42f * frac * frac
            lp += (hp - lp) * cutoff

            val sweepFreq = 95.0 + 280.0 * frac * frac
            synthPhase += (2.0 * PI * sweepFreq) / sampleRate.toDouble()
            detunePhase += (2.0 * PI * (sweepFreq * 1.018)) / sampleRate.toDouble()
            val shimmer = (sin(synthPhase) * 0.25 + sin(detunePhase) * 0.20).toFloat()

            out[k] = ((lp * 0.65f + shimmer) * swell * tailFade * 0.32f).coerceIn(-1.0f, 1.0f)
        }
        return out
    }

    private fun synthesizeElectricHum(sampleRate: Int, seed: Int): FloatArray {
        val len = (0.65 * sampleRate).toInt().coerceAtLeast(1)
        val out = FloatArray(len)
        val rng = Random(seed + 31)
        val fadeInSamples = (0.025 * sampleRate).toInt().coerceAtLeast(1)
        val fadeOutSamples = (0.060 * sampleRate).toInt().coerceAtLeast(1)
        var bp = 0f
        for (k in 0 until len) {
            val t = k.toDouble() / sampleRate.toDouble()
            val envIn = if (k < fadeInSamples) k.toFloat() / fadeInSamples else 1f
            val envOut = if (k > len - fadeOutSamples) {
                ((len - k).coerceAtLeast(0).toFloat() / fadeOutSamples)
            } else 1f
            val hum = (
                sin(2.0 * PI * 60.0 * t) * 0.50 +
                    sin(2.0 * PI * 120.0 * t) * 0.28 +
                    sin(2.0 * PI * 180.0 * t) * 0.14 +
                    sin(2.0 * PI * 240.0 * t) * 0.06
                ).toFloat()
            val crackleRaw = if (rng.nextFloat() < 0.04f) (rng.nextFloat() * 2f - 1f) * 0.35f else 0f
            bp += (crackleRaw - bp) * 0.35f
            out[k] = ((hum * 0.85f + bp) * envIn * envOut * 0.24f).coerceIn(-1.0f, 1.0f)
        }
        return out
    }

    private fun synthesizeFlashlightClick(sampleRate: Int): FloatArray {
        val len = (0.12 * sampleRate).toInt().coerceAtLeast(1)
        val out = FloatArray(len)
        val rng = Random(882)
        val clickTimes = doubleArrayOf(0.0, 0.022)
        val clickFreqs = doubleArrayOf(1850.0, 2950.0)
        var hpIn = 0f
        var hpOut = 0f
        for (k in 0 until len) {
            val t = k.toDouble() / sampleRate.toDouble()
            val white = rng.nextFloat() * 2f - 1f
            hpOut = 0.72f * (hpOut + white - hpIn)
            hpIn = white
            var sample = 0.0
            for (c in clickTimes.indices) {
                val lt = t - clickTimes[c]
                if (lt >= 0.0 && lt < 0.028) {
                    val env = exp(-lt * 220.0)
                    val tone = sin(2.0 * PI * clickFreqs[c] * lt) * 0.65 +
                        sin(2.0 * PI * (clickFreqs[c] * 1.48) * lt) * 0.35
                    sample += (tone + hpOut * 0.45) * env
                }
            }
            out[k] = (sample * 0.32).toFloat().coerceIn(-1.0f, 1.0f)
        }
        return out
    }

    private fun synthesizePaperRustle(sampleRate: Int, seed: Int): FloatArray {
        val len = (0.42 * sampleRate).toInt().coerceAtLeast(1)
        val out = FloatArray(len)
        val rng = Random(seed + 412)
        var b0 = 0f
        var b1 = 0f
        var b2 = 0f
        var hpIn = 0f
        var hpOut = 0f
        for (k in 0 until len) {
            val frac = k.toFloat() / len.toFloat()
            val white = rng.nextFloat() * 2f - 1f
            // Pink-ish noise + band-pass for crisp dry paper fibers
            b0 = 0.997f * b0 + white * 0.029f
            b1 = 0.985f * b1 + white * 0.032f
            b2 = 0.950f * b2 + white * 0.048f
            val pink = (b0 + b1 + b2 + white * 0.18f) * 0.45f
            hpOut = 0.80f * (hpOut + pink - hpIn)
            hpIn = pink

            val swell1 = sin(PI * (frac / 0.55f).coerceIn(0f, 1f)).toFloat()
            val swell2 = if (frac > 0.38f) sin(PI * ((frac - 0.38f) / 0.62f)).toFloat() * 0.85f else 0f
            val env = maxOf(swell1, swell2)
            out[k] = (hpOut * env * 0.34f).coerceIn(-1.0f, 1.0f)
        }
        return out
    }

    private fun synthesizePrinterPrint(sampleRate: Int, seed: Int): FloatArray {
        val len = (0.72 * sampleRate).toInt().coerceAtLeast(1)
        val out = FloatArray(len)
        val rng = Random(seed + 619)
        var hpIn = 0f
        var hpOut = 0f
        for (k in 0 until len) {
            val t = k.toDouble() / sampleRate.toDouble()
            val frac = k.toFloat() / len.toFloat()
            val stepperRate = 18.0 // 18 micro-steps/sec receipt feed
            val stepMod = 0.55 + 0.45 * sin(2.0 * PI * stepperRate * t)
            val motor = (sin(2.0 * PI * 380.0 * t) * 0.45 +
                sin(2.0 * PI * 760.0 * t) * 0.30 +
                sin(2.0 * PI * 1140.0 * t) * 0.20) * stepMod

            val white = rng.nextFloat() * 2f - 1f
            hpOut = 0.78f * (hpOut + white - hpIn)
            hpIn = white
            val feedHiss = hpOut * stepMod.toFloat() * 0.22f

            val envIn = (t / 0.03).coerceIn(0.0, 1.0).toFloat()
            val envOut = if (frac > 0.85f) ((1.0f - frac) / 0.15f).coerceIn(0f, 1f) else 1f
            out[k] = ((motor.toFloat() * 0.55f + feedHiss) * envIn * envOut * 0.28f).coerceIn(-1.0f, 1.0f)
        }
        return out
    }

    private fun synthesizeGlassTap(sampleRate: Int): FloatArray {
        val len = (0.38 * sampleRate).toInt().coerceAtLeast(1)
        val out = FloatArray(len)
        val attackSamples = (0.0015 * sampleRate).toInt().coerceAtLeast(1)
        for (k in 0 until len) {
            val t = k.toDouble() / sampleRate.toDouble()
            val attack = if (k < attackSamples) k.toFloat() / attackSamples else 1f
            val wave = (
                sin(2.0 * PI * 1840.0 * t) * 0.50 * exp(-t * 14.0) +
                    sin(2.0 * PI * 2920.0 * t) * 0.32 * exp(-t * 20.0) +
                    sin(2.0 * PI * 4310.0 * t) * 0.22 * exp(-t * 30.0)
                ).toFloat()
            out[k] = (wave * attack * 0.26f).coerceIn(-1.0f, 1.0f)
        }
        return out
    }

    private fun synthesizeDarkAmbience(sampleRate: Int, seed: Int): FloatArray {
        val durationSec = 4.0
        val len = (durationSec * sampleRate).toInt().coerceAtLeast(1)
        val out = FloatArray(len)
        val rng = Random(seed + 909)
        var windLp = 0f
        for (k in 0 until len) {
            val t = k.toDouble() / sampleRate.toDouble()
            // Integer cycle frequencies so loop boundary is phase-continuous
            val lfo = 0.72 + 0.28 * sin(2.0 * PI * 0.25 * t)
            val drone = (
                sin(2.0 * PI * 48.0 * t) * 0.52 +
                    sin(2.0 * PI * 72.0 * t) * 0.30 +
                    sin(2.0 * PI * 96.0 * t) * 0.16
                ) * lfo

            val white = rng.nextFloat() * 2f - 1f
            windLp += (white - windLp) * 0.018f
            val windMod = (0.65f + 0.35f * cos(2.0 * PI * 0.5 * t).toFloat())
            out[k] = ((drone.toFloat() * 0.60f + windLp * windMod * 0.45f) * 0.24f).coerceIn(-1.0f, 1.0f)
        }
        // Short crossfade across loop seam for click-free looping
        val seamSamples = (0.05 * sampleRate).toInt().coerceIn(1, len / 4)
        for (i in 0 until seamSamples) {
            val w = i.toFloat() / seamSamples.toFloat()
            val tailIdx = len - seamSamples + i
            val blended = out[i] * w + out[tailIdx] * (1f - w)
            out[i] = blended
            out[tailIdx] = blended
        }
        return out
    }

    private fun synthesizeGenericAtmosphericHit(sampleRate: Int, seed: Int): FloatArray {
        val len = (0.32 * sampleRate).toInt().coerceAtLeast(1)
        val out = FloatArray(len)
        val rng = Random(seed + 13)
        var phase = 0.0
        var lp = 0f
        for (k in 0 until len) {
            val t = k.toDouble() / sampleRate.toDouble()
            val freq = 140.0 * exp(-t * 10.0) + 46.0
            phase += (2.0 * PI * freq) / sampleRate.toDouble()
            val white = rng.nextFloat() * 2f - 1f
            lp += (white - lp) * 0.12f
            val env = (t / 0.004).coerceIn(0.0, 1.0).toFloat() * exp(-t * 9.0).toFloat()
            out[k] = ((sin(phase).toFloat() * 0.72f + lp * 0.28f) * env * 0.28f).coerceIn(-1.0f, 1.0f)
        }
        return out
    }
}
