package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AudioMasteringPresets
import com.example.model.BgmSourceMode
import com.example.model.CaptionStylePreset
import com.example.model.DEFAULT_SECONDARY_SPEAKERS
import com.example.model.Doctor3dReport
import com.example.model.Doctor3dStatus
import com.example.model.ElevenLabsKeyEntry
import com.example.model.ExtraVoiceSlot
import com.example.model.PronunciationEntry
import com.example.model.Safe3dMode
import com.example.model.Safe3dTier
import com.example.model.SceneMediaType
import com.example.model.SceneVideoAttachment
import com.example.model.StudioSettings
import com.example.model.TtsProviderType
import com.example.model.VideoQualityPreset
import com.example.tts.EdgeTtsConstants
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "toonforge_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

typealias SettingsRepository = SettingsDataStore

class SettingsDataStore(private val context: Context) {

    private object Keys {
        val ELEVENLABS_KEYS_JSON = stringPreferencesKey("elevenlabs_keys_json")
        val SELECTED_VOICE_ID = stringPreferencesKey("selected_voice_id")
        val SECONDARY_VOICE_ID = stringPreferencesKey("secondary_voice_id")
        val DIRECT_SCRIPT_TEXT = stringPreferencesKey("direct_script_text")
        val CUSTOM_SPRITE_PATHS_JSON = stringPreferencesKey("custom_sprite_paths_json")
        val SPRITE_STICKER_OUTLINE = booleanPreferencesKey("sprite_sticker_outline")
        val CUSTOM_BGM_PATH = stringPreferencesKey("custom_bgm_path")
        val CUSTOM_BGM_NAME = stringPreferencesKey("custom_bgm_name")
        val BGM_SOURCE_MODE = stringPreferencesKey("bgm_source_mode")
        val PRONUNCIATION_DICT_JSON = stringPreferencesKey("pronunciation_dict_json")
        val TTS_BASE_URL = stringPreferencesKey("tts_base_url")
        val TTS_MODEL_ID = stringPreferencesKey("tts_model_id")
        val NARRATION_SPEED = floatPreferencesKey("narration_speed")
        val TTS_PROVIDER = stringPreferencesKey("tts_provider")
        val EDGE_PRIMARY_VOICE = stringPreferencesKey("edge_primary_voice")
        val EDGE_SECONDARY_VOICE = stringPreferencesKey("edge_secondary_voice")
        val PHONE_PRIMARY_VOICE = stringPreferencesKey("phone_primary_voice")
        val PHONE_SECONDARY_VOICE = stringPreferencesKey("phone_secondary_voice")
        val SECONDARY_SPEAKERS_JSON = stringPreferencesKey("secondary_speakers_json")
        val EXTRA_VOICE_SLOTS_JSON = stringPreferencesKey("extra_voice_slots_json")
        val VIDEO_QUALITY = stringPreferencesKey("video_quality")
        val CAPTION_STYLE = stringPreferencesKey("caption_style")
        val SAFE_3D_MODE = stringPreferencesKey("safe_3d_mode")
        val DOCTOR_3D_REPORT_JSON = stringPreferencesKey("doctor_3d_report_json")
        val REMEMBERED_3D_TIER = stringPreferencesKey("remembered_3d_tier")
        val FREESOUND_API_KEY = stringPreferencesKey("freesound_api_key")
        val SCENE_TRANSITION_SWOOSH_ENABLED = booleanPreferencesKey("scene_transition_swoosh_enabled")
        val DARK_AMBIENCE_BED_ENABLED = booleanPreferencesKey("dark_ambience_bed_enabled")
        val VOICE_PITCH_SEMITONES = floatPreferencesKey("voice_pitch_semitones")
        val BURN_CAPTIONS_ENABLED = booleanPreferencesKey("burn_captions_enabled")
        val EXPORT_SRT_FILE_ENABLED = booleanPreferencesKey("export_srt_file_enabled")
        val PEXELS_API_KEY = stringPreferencesKey("pexels_api_key")
        val SCENE_VIDEO_CLIPS_JSON = stringPreferencesKey("scene_video_clips_json")
    }

    private fun cleanCredential(raw: String?): String =
        raw.orEmpty().replace("\r", "").replace("\n", "").trim()

    val settingsFlow: Flow<StudioSettings> = context.settingsDataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs ->
            runCatching {
                val customBgmPath = prefs[Keys.CUSTOM_BGM_PATH] ?: ""
                val customBgmName = prefs[Keys.CUSTOM_BGM_NAME] ?: ""
                val storedBgmMode = BgmSourceMode.fromRaw(prefs[Keys.BGM_SOURCE_MODE])
                val legacyDarkAmbience = prefs[Keys.DARK_AMBIENCE_BED_ENABLED]
                    ?: AudioMasteringPresets.HORROR_DOCU_NOIR_DARK_AMBIENCE_ENABLED
                val resolvedBgmMode = storedBgmMode ?: when {
                    customBgmPath.isNotBlank() -> BgmSourceMode.CUSTOM_AUDIO
                    legacyDarkAmbience -> BgmSourceMode.DARK_HORROR_DRONE
                    else -> BgmSourceMode.AMBIENT_LOFI_SYNTH
                }
                StudioSettings(
                    elevenLabsKeys = parseElevenLabsKeys(prefs[Keys.ELEVENLABS_KEYS_JSON]),
                    selectedVoiceId = cleanCredential(prefs[Keys.SELECTED_VOICE_ID]).ifBlank { "N2IVS1w4EtoT3dr4eOWO" },
                    secondaryVoiceId = cleanCredential(prefs[Keys.SECONDARY_VOICE_ID]),
                    ttsBaseUrl = cleanCredential(prefs[Keys.TTS_BASE_URL]).ifBlank { "https://api.elevenlabs.io" },
                    ttsModelId = cleanCredential(prefs[Keys.TTS_MODEL_ID]).ifBlank { "eleven_v4" },
                    directScriptText = prefs[Keys.DIRECT_SCRIPT_TEXT] ?: "",
                    customSpritePaths = parseSpritePaths(prefs[Keys.CUSTOM_SPRITE_PATHS_JSON]),
                    spriteStickerOutline = prefs[Keys.SPRITE_STICKER_OUTLINE] ?: true,
                    customBgmPath = customBgmPath,
                    customBgmName = customBgmName,
                    bgmSourceMode = resolvedBgmMode,
                    pronunciationDictionary = parsePronunciationDict(prefs[Keys.PRONUNCIATION_DICT_JSON]),
                    narrationSpeed = (prefs[Keys.NARRATION_SPEED] ?: 1.0f).coerceIn(0.85f, 1.15f),
                    ttsProvider = TtsProviderType.fromRaw(prefs[Keys.TTS_PROVIDER]),
                    edgePrimaryVoice = cleanCredential(prefs[Keys.EDGE_PRIMARY_VOICE])
                        .ifBlank { EdgeTtsConstants.DEFAULT_PRIMARY_VOICE },
                    edgeSecondaryVoice = cleanCredential(prefs[Keys.EDGE_SECONDARY_VOICE])
                        .ifBlank { EdgeTtsConstants.DEFAULT_SECONDARY_VOICE },
                    phonePrimaryVoice = cleanCredential(prefs[Keys.PHONE_PRIMARY_VOICE]),
                    phoneSecondaryVoice = cleanCredential(prefs[Keys.PHONE_SECONDARY_VOICE]),
                    secondarySpeakerNames = parseSecondarySpeakers(prefs[Keys.SECONDARY_SPEAKERS_JSON]),
                    extraVoiceSlots = parseExtraVoiceSlots(prefs[Keys.EXTRA_VOICE_SLOTS_JSON]),
                    videoQuality = VideoQualityPreset.fromRaw(prefs[Keys.VIDEO_QUALITY]),
                    captionStyle = CaptionStylePreset.fromRaw(prefs[Keys.CAPTION_STYLE]),
                    safe3dMode = Safe3dMode.fromRaw(prefs[Keys.SAFE_3D_MODE]),
                    doctor3dReport = parseDoctor3dReport(prefs[Keys.DOCTOR_3D_REPORT_JSON]),
                    rememberedDevice3dTier = Safe3dTier.fromRaw(prefs[Keys.REMEMBERED_3D_TIER]),
                    freesoundApiKey = cleanCredential(prefs[Keys.FREESOUND_API_KEY]),
                    sceneTransitionSwooshEnabled = prefs[Keys.SCENE_TRANSITION_SWOOSH_ENABLED]
                        ?: AudioMasteringPresets.HORROR_DOCU_NOIR_SWOOSH_ENABLED,
                    darkAmbienceBedEnabled = resolvedBgmMode == BgmSourceMode.DARK_HORROR_DRONE,
                    voicePitchSemitones = (
                        prefs[Keys.VOICE_PITCH_SEMITONES]
                            ?: AudioMasteringPresets.HORROR_DOCU_NOIR_PITCH_SEMITONES
                        ).coerceIn(
                        AudioMasteringPresets.MIN_VOICE_PITCH_SEMITONES,
                        AudioMasteringPresets.MAX_VOICE_PITCH_SEMITONES
                    ),
                    burnCaptionsEnabled = prefs[Keys.BURN_CAPTIONS_ENABLED] ?: false,
                    exportSrtFileEnabled = prefs[Keys.EXPORT_SRT_FILE_ENABLED] ?: true,
                    pexelsApiKey = cleanCredential(prefs[Keys.PEXELS_API_KEY]),
                    sceneVideoClips = parseSceneVideoClips(prefs[Keys.SCENE_VIDEO_CLIPS_JSON])
                )
            }.getOrElse { StudioSettings() }
        }

    suspend fun getSnapshot(): StudioSettings = settingsFlow.first()

    suspend fun setSelectedVoiceId(voiceId: String) {
        val clean = cleanCredential(voiceId)
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.SELECTED_VOICE_ID] = clean
        }
    }

    suspend fun setSecondaryVoiceId(voiceId: String) {
        val clean = cleanCredential(voiceId)
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.SECONDARY_VOICE_ID] = clean
        }
    }

    suspend fun addElevenLabsKey(rawKey: String) {
        val clean = cleanCredential(rawKey)
        if (clean.isEmpty()) return
        context.settingsDataStore.edit { prefs ->
            val list = parseElevenLabsKeys(prefs[Keys.ELEVENLABS_KEYS_JSON]).toMutableList()
            if (list.none { it.key == clean }) {
                list.add(ElevenLabsKeyEntry(key = clean))
                prefs[Keys.ELEVENLABS_KEYS_JSON] = serializeElevenLabsKeys(list)
            }
        }
    }

    suspend fun removeElevenLabsKey(key: String) {
        val clean = cleanCredential(key)
        context.settingsDataStore.edit { prefs ->
            val list = parseElevenLabsKeys(prefs[Keys.ELEVENLABS_KEYS_JSON])
                .filterNot { it.key == clean || it.key == key }
            prefs[Keys.ELEVENLABS_KEYS_JSON] = serializeElevenLabsKeys(list)
        }
    }

    suspend fun updateElevenLabsKeyEntry(updated: ElevenLabsKeyEntry) {
        val cleanUpdated = updated.copy(key = cleanCredential(updated.key))
        context.settingsDataStore.edit { prefs ->
            val list = parseElevenLabsKeys(prefs[Keys.ELEVENLABS_KEYS_JSON]).map {
                if (cleanCredential(it.key) == cleanUpdated.key) cleanUpdated else it
            }
            prefs[Keys.ELEVENLABS_KEYS_JSON] = serializeElevenLabsKeys(list)
        }
    }

    suspend fun saveTtsSettings(
        ttsBaseUrl: String = "https://api.elevenlabs.io",
        ttsModelId: String = "eleven_v4",
        selectedVoiceId: String? = null,
        secondaryVoiceId: String? = null,
        narrationSpeed: Float? = null
    ) {
        val cleanTtsBase = cleanCredential(ttsBaseUrl).ifBlank { "https://api.elevenlabs.io" }
        val cleanTtsModel = cleanCredential(ttsModelId).ifBlank { "eleven_v4" }
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.TTS_BASE_URL] = cleanTtsBase
            prefs[Keys.TTS_MODEL_ID] = cleanTtsModel
            if (selectedVoiceId != null) {
                prefs[Keys.SELECTED_VOICE_ID] = cleanCredential(selectedVoiceId).ifBlank { "N2IVS1w4EtoT3dr4eOWO" }
            }
            if (secondaryVoiceId != null) {
                prefs[Keys.SECONDARY_VOICE_ID] = cleanCredential(secondaryVoiceId)
            }
            if (narrationSpeed != null) {
                prefs[Keys.NARRATION_SPEED] = narrationSpeed.coerceIn(0.85f, 1.15f)
            }
        }
    }

    suspend fun setDirectScriptText(scriptText: String) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.DIRECT_SCRIPT_TEXT] = scriptText
        }
    }

    suspend fun setNarrationSpeed(speed: Float) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.NARRATION_SPEED] = speed.coerceIn(0.85f, 1.15f)
        }
    }

    suspend fun setTtsBaseUrl(ttsBaseUrl: String) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.TTS_BASE_URL] = cleanCredential(ttsBaseUrl).ifBlank { "https://api.elevenlabs.io" }
        }
    }

    suspend fun setTtsModelId(ttsModelId: String) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.TTS_MODEL_ID] = cleanCredential(ttsModelId).ifBlank { "eleven_v4" }
        }
    }

    suspend fun setCustomSpritePath(roleName: String, path: String?) {
        context.settingsDataStore.edit { prefs ->
            val map = parseSpritePaths(prefs[Keys.CUSTOM_SPRITE_PATHS_JSON]).toMutableMap()
            if (path.isNullOrBlank()) {
                map.remove(roleName)
            } else {
                map[roleName] = path
            }
            prefs[Keys.CUSTOM_SPRITE_PATHS_JSON] = serializeSpritePaths(map)
        }
    }

    suspend fun setSpriteStickerOutline(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.SPRITE_STICKER_OUTLINE] = enabled
        }
    }

    suspend fun setCustomBgm(path: String, displayName: String) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.CUSTOM_BGM_PATH] = path
            prefs[Keys.CUSTOM_BGM_NAME] = displayName
            if (path.isNotBlank()) {
                prefs[Keys.BGM_SOURCE_MODE] = BgmSourceMode.CUSTOM_AUDIO.storageKey
                prefs[Keys.DARK_AMBIENCE_BED_ENABLED] = false
            } else if (BgmSourceMode.fromRaw(prefs[Keys.BGM_SOURCE_MODE]) == BgmSourceMode.CUSTOM_AUDIO) {
                prefs[Keys.BGM_SOURCE_MODE] = BgmSourceMode.AMBIENT_LOFI_SYNTH.storageKey
            }
        }
    }

    suspend fun setBgmSourceMode(mode: BgmSourceMode) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.BGM_SOURCE_MODE] = mode.storageKey
            prefs[Keys.DARK_AMBIENCE_BED_ENABLED] = (mode == BgmSourceMode.DARK_HORROR_DRONE)
        }
    }

    suspend fun upsertPronunciationEntry(original: String, spoken: String) {
        val cleanOrig = original.trim()
        val cleanSpoken = spoken.trim()
        if (cleanOrig.isEmpty() || cleanSpoken.isEmpty()) return
        context.settingsDataStore.edit { prefs ->
            val list = parsePronunciationDict(prefs[Keys.PRONUNCIATION_DICT_JSON]).toMutableList()
            val idx = list.indexOfFirst { it.original.equals(cleanOrig, ignoreCase = true) }
            val entry = PronunciationEntry(cleanOrig, cleanSpoken)
            if (idx >= 0) {
                list[idx] = entry
            } else {
                list.add(0, entry)
            }
            prefs[Keys.PRONUNCIATION_DICT_JSON] = serializePronunciationDict(list)
        }
    }

    suspend fun deletePronunciationEntry(original: String) {
        context.settingsDataStore.edit { prefs ->
            val list = parsePronunciationDict(prefs[Keys.PRONUNCIATION_DICT_JSON])
                .filterNot { it.original.equals(original, ignoreCase = true) }
            prefs[Keys.PRONUNCIATION_DICT_JSON] = serializePronunciationDict(list)
        }
    }

    suspend fun setTtsProvider(provider: TtsProviderType) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.TTS_PROVIDER] = provider.storageKey
        }
    }

    suspend fun setEdgePrimaryVoice(voice: String) {
        val clean = cleanCredential(voice).ifBlank { EdgeTtsConstants.DEFAULT_PRIMARY_VOICE }
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.EDGE_PRIMARY_VOICE] = clean
        }
    }

    suspend fun setEdgeSecondaryVoice(voice: String) {
        val clean = cleanCredential(voice)
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.EDGE_SECONDARY_VOICE] = clean
        }
    }

    suspend fun setPhonePrimaryVoice(voice: String) {
        val clean = cleanCredential(voice)
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.PHONE_PRIMARY_VOICE] = clean
        }
    }

    suspend fun setPhoneSecondaryVoice(voice: String) {
        val clean = cleanCredential(voice)
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.PHONE_SECONDARY_VOICE] = clean
        }
    }

    suspend fun setSecondarySpeakers(names: List<String>) {
        val cleaned = normalizeSecondarySpeakerList(names)
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.SECONDARY_SPEAKERS_JSON] = serializeSecondarySpeakers(cleaned)
        }
    }

    suspend fun resetSecondarySpeakers() {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.SECONDARY_SPEAKERS_JSON] = serializeSecondarySpeakers(DEFAULT_SECONDARY_SPEAKERS)
        }
    }

    suspend fun setExtraVoiceSlots(slots: List<ExtraVoiceSlot>) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.EXTRA_VOICE_SLOTS_JSON] = ExtraVoiceSlot.toJsonArray(slots).toString()
        }
    }

    suspend fun addExtraVoiceSlots(count: Int = 1) {
        val safeCount = count.coerceIn(1, 20)
        context.settingsDataStore.edit { prefs ->
            val current = parseExtraVoiceSlots(prefs[Keys.EXTRA_VOICE_SLOTS_JSON]).toMutableList()
            repeat(safeCount) {
                val charIndex = current.size + 3
                val uniqueId = "extra_${System.currentTimeMillis()}_${charIndex}_${current.size}"
                val defaultTag = "character$charIndex"
                current.add(
                    ExtraVoiceSlot(
                        id = uniqueId,
                        label = "Character $charIndex",
                        speakerNames = listOf(defaultTag)
                    )
                )
            }
            prefs[Keys.EXTRA_VOICE_SLOTS_JSON] = ExtraVoiceSlot.toJsonArray(current).toString()
        }
    }

    suspend fun updateExtraVoiceSlot(updated: ExtraVoiceSlot) {
        context.settingsDataStore.edit { prefs ->
            val current = parseExtraVoiceSlots(prefs[Keys.EXTRA_VOICE_SLOTS_JSON])
            val next = current.map { slot ->
                if (slot.id == updated.id) {
                    updated.copy(
                        label = updated.label.trim().ifBlank { slot.label },
                        speakerNames = ExtraVoiceSlot.normalizeSpeakerTags(updated.speakerNames),
                        elevenLabsVoiceId = cleanCredential(updated.elevenLabsVoiceId),
                        edgeVoice = cleanCredential(updated.edgeVoice),
                        phoneVoice = cleanCredential(updated.phoneVoice)
                    )
                } else {
                    slot
                }
            }
            prefs[Keys.EXTRA_VOICE_SLOTS_JSON] = ExtraVoiceSlot.toJsonArray(next).toString()
        }
    }

    suspend fun updateExtraVoiceSlotLabel(slotId: String, label: String) {
        val cleanLabel = label.replace("\r", "").replace("\n", "").trim()
        if (cleanLabel.isEmpty()) return
        context.settingsDataStore.edit { prefs ->
            val current = parseExtraVoiceSlots(prefs[Keys.EXTRA_VOICE_SLOTS_JSON])
            val next = current.map { slot ->
                if (slot.id == slotId) slot.copy(label = cleanLabel) else slot
            }
            prefs[Keys.EXTRA_VOICE_SLOTS_JSON] = ExtraVoiceSlot.toJsonArray(next).toString()
        }
    }

    suspend fun updateExtraVoiceSlotVoice(slotId: String, provider: TtsProviderType, voice: String) {
        val cleanVoice = cleanCredential(voice)
        context.settingsDataStore.edit { prefs ->
            val current = parseExtraVoiceSlots(prefs[Keys.EXTRA_VOICE_SLOTS_JSON])
            val next = current.map { slot ->
                if (slot.id == slotId) {
                    when (provider) {
                        TtsProviderType.ELEVEN_LABS -> slot.copy(elevenLabsVoiceId = cleanVoice)
                        TtsProviderType.EDGE_VOICE -> slot.copy(edgeVoice = cleanVoice)
                        TtsProviderType.PHONE_VOICE -> slot.copy(phoneVoice = cleanVoice)
                    }
                } else {
                    slot
                }
            }
            prefs[Keys.EXTRA_VOICE_SLOTS_JSON] = ExtraVoiceSlot.toJsonArray(next).toString()
        }
    }

    suspend fun addExtraVoiceSlotSpeakers(slotId: String, tokens: List<String>) {
        if (tokens.isEmpty()) return
        context.settingsDataStore.edit { prefs ->
            val current = parseExtraVoiceSlots(prefs[Keys.EXTRA_VOICE_SLOTS_JSON])
            val next = current.map { slot ->
                if (slot.id == slotId) {
                    slot.copy(speakerNames = ExtraVoiceSlot.normalizeSpeakerTags(slot.speakerNames + tokens))
                } else {
                    slot
                }
            }
            prefs[Keys.EXTRA_VOICE_SLOTS_JSON] = ExtraVoiceSlot.toJsonArray(next).toString()
        }
    }

    suspend fun removeExtraVoiceSlotSpeaker(slotId: String, speakerName: String) {
        val target = speakerName.trim()
        context.settingsDataStore.edit { prefs ->
            val current = parseExtraVoiceSlots(prefs[Keys.EXTRA_VOICE_SLOTS_JSON])
            val next = current.map { slot ->
                if (slot.id == slotId) {
                    slot.copy(
                        speakerNames = slot.speakerNames.filterNot {
                            it.equals(target, ignoreCase = true)
                        }
                    )
                } else {
                    slot
                }
            }
            prefs[Keys.EXTRA_VOICE_SLOTS_JSON] = ExtraVoiceSlot.toJsonArray(next).toString()
        }
    }

    suspend fun removeExtraVoiceSlot(slotId: String) {
        context.settingsDataStore.edit { prefs ->
            val next = parseExtraVoiceSlots(prefs[Keys.EXTRA_VOICE_SLOTS_JSON])
                .filterNot { it.id == slotId }
            prefs[Keys.EXTRA_VOICE_SLOTS_JSON] = ExtraVoiceSlot.toJsonArray(next).toString()
        }
    }

    suspend fun clearExtraVoiceSlots() {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.EXTRA_VOICE_SLOTS_JSON] = "[]"
        }
    }

    suspend fun resetPronunciationDictionary() {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.PRONUNCIATION_DICT_JSON] =
                serializePronunciationDict(BuiltInPrompts.DEFAULT_PRONUNCIATION_DICTIONARY)
        }
    }

    suspend fun setVideoQuality(quality: VideoQualityPreset) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.VIDEO_QUALITY] = quality.storageKey
        }
    }

    suspend fun setCaptionStyle(captionStyle: CaptionStylePreset) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.CAPTION_STYLE] = captionStyle.storageKey
        }
    }

    suspend fun setBurnCaptionsEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.BURN_CAPTIONS_ENABLED] = enabled
        }
    }

    suspend fun setExportSrtFileEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.EXPORT_SRT_FILE_ENABLED] = enabled
        }
    }

    suspend fun setSafe3dMode(mode: Safe3dMode) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.SAFE_3D_MODE] = mode.storageKey
        }
    }

    suspend fun saveDoctor3dReport(report: Doctor3dReport) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.DOCTOR_3D_REPORT_JSON] = serializeDoctor3dReport(report)
        }
    }

    suspend fun setRememberedDevice3dTier(tier: Safe3dTier?) {
        context.settingsDataStore.edit { prefs ->
            if (tier == null) {
                prefs.remove(Keys.REMEMBERED_3D_TIER)
            } else {
                prefs[Keys.REMEMBERED_3D_TIER] = tier.storageKey
            }
        }
    }

    suspend fun setFreesoundApiKey(apiKey: String) {
        val clean = cleanCredential(apiKey)
        context.settingsDataStore.edit { prefs ->
            if (clean.isEmpty()) {
                prefs.remove(Keys.FREESOUND_API_KEY)
            } else {
                prefs[Keys.FREESOUND_API_KEY] = clean
            }
        }
    }

    suspend fun setPexelsApiKey(apiKey: String) {
        val clean = cleanCredential(apiKey)
        context.settingsDataStore.edit { prefs ->
            if (clean.isEmpty()) {
                prefs.remove(Keys.PEXELS_API_KEY)
            } else {
                prefs[Keys.PEXELS_API_KEY] = clean
            }
        }
    }

    suspend fun setSceneTransitionSwooshEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.SCENE_TRANSITION_SWOOSH_ENABLED] = enabled
        }
    }

    suspend fun setDarkAmbienceBedEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.DARK_AMBIENCE_BED_ENABLED] = enabled
            prefs[Keys.BGM_SOURCE_MODE] = if (enabled) {
                BgmSourceMode.DARK_HORROR_DRONE.storageKey
            } else {
                BgmSourceMode.AMBIENT_LOFI_SYNTH.storageKey
            }
        }
    }

    suspend fun setVoicePitchSemitones(semitones: Float) {
        val clamped = semitones.coerceIn(
            AudioMasteringPresets.MIN_VOICE_PITCH_SEMITONES,
            AudioMasteringPresets.MAX_VOICE_PITCH_SEMITONES
        )
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.VOICE_PITCH_SEMITONES] = clamped
        }
    }

    suspend fun applyAudioMasteringPreset(
        voicePitchSemitones: Float,
        sceneTransitionSwooshEnabled: Boolean,
        darkAmbienceBedEnabled: Boolean,
        bgmSourceMode: BgmSourceMode? = null
    ) {
        val clamped = voicePitchSemitones.coerceIn(
            AudioMasteringPresets.MIN_VOICE_PITCH_SEMITONES,
            AudioMasteringPresets.MAX_VOICE_PITCH_SEMITONES
        )
        val targetMode = bgmSourceMode ?: if (darkAmbienceBedEnabled) {
            BgmSourceMode.DARK_HORROR_DRONE
        } else {
            BgmSourceMode.AMBIENT_LOFI_SYNTH
        }
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.VOICE_PITCH_SEMITONES] = clamped
            prefs[Keys.SCENE_TRANSITION_SWOOSH_ENABLED] = sceneTransitionSwooshEnabled
            prefs[Keys.DARK_AMBIENCE_BED_ENABLED] = darkAmbienceBedEnabled
            prefs[Keys.BGM_SOURCE_MODE] = targetMode.storageKey
        }
    }

    suspend fun upsertSceneVideoClip(attachment: SceneVideoAttachment) {
        upsertSceneVideoClips(listOf(attachment))
    }

    suspend fun upsertSceneVideoClips(attachments: List<SceneVideoAttachment>) {
        if (attachments.isEmpty()) return
        context.settingsDataStore.edit { prefs ->
            val replacedIds = attachments.map { it.sceneId }.toSet()
            val current = parseSceneVideoClips(prefs[Keys.SCENE_VIDEO_CLIPS_JSON])
                .filterNot { it.sceneId in replacedIds }
            val dedupNew = attachments
                .filter { it.sceneId > 0 && it.uriString.isNotBlank() }
                .associateBy { it.sceneId }
                .values
            val updated = (current + dedupNew).sortedBy { it.sceneId }
            prefs[Keys.SCENE_VIDEO_CLIPS_JSON] = serializeSceneVideoClips(updated)
        }
    }

    suspend fun removeSceneVideoClip(sceneId: Int) {
        context.settingsDataStore.edit { prefs ->
            val updated = parseSceneVideoClips(prefs[Keys.SCENE_VIDEO_CLIPS_JSON])
                .filterNot { it.sceneId == sceneId }
            prefs[Keys.SCENE_VIDEO_CLIPS_JSON] = serializeSceneVideoClips(updated)
        }
    }

    suspend fun clearSceneVideoClips() {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.SCENE_VIDEO_CLIPS_JSON] = "[]"
        }
    }

    private fun parseSceneVideoClips(json: String?): List<SceneVideoAttachment> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val sceneId = obj.optInt("sceneId", 0)
                    val uri = obj.optString("uriString", "").trim()
                    val mediaType = SceneMediaType.fromRaw(obj.optString("mediaType", ""))
                    val defaultExt = if (mediaType == SceneMediaType.IMAGE) "jpg" else "mp4"
                    val name = obj.optString("displayName", "").trim().ifBlank { "scene_${sceneId}.$defaultExt" }
                    if (sceneId > 0 && uri.isNotEmpty()) {
                        add(
                            SceneVideoAttachment(
                                sceneId = sceneId,
                                uriString = uri,
                                displayName = name,
                                mediaType = mediaType
                            )
                        )
                    }
                }
            }.sortedBy { it.sceneId }
        }.getOrDefault(emptyList())
    }

    private fun serializeSceneVideoClips(list: List<SceneVideoAttachment>): String {
        val arr = JSONArray()
        list.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("sceneId", item.sceneId)
                    put("uriString", item.uriString)
                    put("displayName", item.displayName)
                    put("mediaType", item.mediaType.name)
                }
            )
        }
        return arr.toString()
    }

    private fun parseElevenLabsKeys(json: String?): List<ElevenLabsKeyEntry> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        ElevenLabsKeyEntry(
                            key = obj.getString("key"),
                            remainingChars = if (obj.has("remainingChars") && !obj.isNull("remainingChars")) {
                                obj.getInt("remainingChars")
                            } else null,
                            limitChars = if (obj.has("limitChars") && !obj.isNull("limitChars")) {
                                obj.getInt("limitChars")
                            } else null,
                            tier = obj.optString("tier", "").ifBlank { null },
                            lastError = obj.optString("lastError", "").ifBlank { null },
                            lastCheckedAtMs = obj.optLong("lastCheckedAtMs", 0L)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun serializeElevenLabsKeys(list: List<ElevenLabsKeyEntry>): String {
        val arr = JSONArray()
        list.forEach { entry ->
            arr.put(
                JSONObject().apply {
                    put("key", entry.key)
                    if (entry.remainingChars != null) put("remainingChars", entry.remainingChars)
                    if (entry.limitChars != null) put("limitChars", entry.limitChars)
                    if (entry.tier != null) put("tier", entry.tier)
                    if (entry.lastError != null) put("lastError", entry.lastError)
                    put("lastCheckedAtMs", entry.lastCheckedAtMs)
                }
            )
        }
        return arr.toString()
    }

    private fun parseSpritePaths(json: String?): Map<String, String> {
        if (json.isNullOrBlank()) return emptyMap()
        return try {
            val obj = JSONObject(json)
            buildMap {
                obj.keys().forEach { key ->
                    val path = obj.optString(key, "")
                    if (path.isNotBlank()) put(key, path)
                }
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun serializeSpritePaths(map: Map<String, String>): String {
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        return obj.toString()
    }

    private fun parsePronunciationDict(json: String?): List<PronunciationEntry> {
        if (json == null) return BuiltInPrompts.DEFAULT_PRONUNCIATION_DICTIONARY
        if (json.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val orig = obj.optString("original", "").trim()
                    val spoken = obj.optString("spoken", "").trim()
                    if (orig.isNotEmpty() && spoken.isNotEmpty()) {
                        add(PronunciationEntry(orig, spoken))
                    }
                }
            }
        } catch (_: Exception) {
            BuiltInPrompts.DEFAULT_PRONUNCIATION_DICTIONARY
        }
    }

    private fun serializePronunciationDict(list: List<PronunciationEntry>): String {
        val arr = JSONArray()
        list.forEach { entry ->
            arr.put(
                JSONObject().apply {
                    put("original", entry.original)
                    put("spoken", entry.spoken)
                }
            )
        }
        return arr.toString()
    }

    private fun normalizeSecondarySpeakerList(raw: List<String>): List<String> {
        val seen = LinkedHashSet<String>()
        val result = mutableListOf<String>()
        for (entry in raw) {
            val clean = entry.trim()
            if (clean.isNotEmpty() && seen.add(clean.lowercase())) {
                result.add(clean)
            }
        }
        return result
    }

    private fun parseSecondarySpeakers(json: String?): List<String> {
        if (json == null) return DEFAULT_SECONDARY_SPEAKERS
        if (json.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            val list = buildList {
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "").trim()
                    if (s.isNotEmpty()) add(s)
                }
            }
            normalizeSecondarySpeakerList(list)
        } catch (_: Exception) {
            DEFAULT_SECONDARY_SPEAKERS
        }
    }

    private fun serializeSecondarySpeakers(list: List<String>): String {
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        return arr.toString()
    }

    private fun parseExtraVoiceSlots(json: String?): List<ExtraVoiceSlot> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            ExtraVoiceSlot.fromJsonArray(JSONArray(json))
        }.getOrDefault(emptyList())
    }

    private fun serializeDoctor3dReport(report: Doctor3dReport): String {
        return JSONObject().apply {
            put("status", report.status.name)
            put("recommendedTier", report.recommendedTier.storageKey)
            put("tierTested", report.tierTested.storageKey)
            put("rendererString", report.rendererString)
            put("webGlVersion", report.webGlVersion)
            put("maxTextureSize", report.maxTextureSize)
            put("isSoftwareRenderer", report.isSoftwareRenderer)
            put("avgFrameMs", report.avgFrameMs)
            put("hasNonBlankFrames", report.hasNonBlankFrames)
            put("framesDiffer", report.framesDiffer)
            put("contextLost", report.contextLost)
            put("summaryMessage", report.summaryMessage)
            put("deviceModel", report.deviceModel)
            put("androidVersion", report.androidVersion)
            put("appVersionCode", report.appVersionCode)
            put("testedAtMs", report.testedAtMs)
        }.toString()
    }

    private fun parseDoctor3dReport(raw: String?): Doctor3dReport? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val obj = JSONObject(raw)
            Doctor3dReport(
                status = Doctor3dStatus.fromRaw(obj.optString("status", "")),
                recommendedTier = Safe3dTier.fromRaw(obj.optString("recommendedTier", ""))
                    ?: Safe3dTier.TIER_0_STANDARD,
                tierTested = Safe3dTier.fromRaw(obj.optString("tierTested", ""))
                    ?: Safe3dTier.TIER_0_STANDARD,
                rendererString = obj.optString("rendererString", ""),
                webGlVersion = obj.optString("webGlVersion", ""),
                maxTextureSize = obj.optInt("maxTextureSize", 0),
                isSoftwareRenderer = obj.optBoolean("isSoftwareRenderer", false),
                avgFrameMs = obj.optDouble("avgFrameMs", 0.0),
                hasNonBlankFrames = obj.optBoolean("hasNonBlankFrames", false),
                framesDiffer = obj.optBoolean("framesDiffer", false),
                contextLost = obj.optBoolean("contextLost", false),
                summaryMessage = obj.optString("summaryMessage", ""),
                deviceModel = obj.optString("deviceModel", ""),
                androidVersion = obj.optString("androidVersion", ""),
                appVersionCode = obj.optInt("appVersionCode", 0),
                testedAtMs = obj.optLong("testedAtMs", 0L)
            )
        }.getOrNull()
    }
}
