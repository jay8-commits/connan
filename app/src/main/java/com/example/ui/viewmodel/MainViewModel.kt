package com.example.ui.viewmodel

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.GlbAssetRepository
import com.example.data.GlbModelAsset
import com.example.data.MediaVaultEntry
import com.example.data.MediaVaultRepository
import com.example.data.SettingsDataStore
import com.example.data.VideoGalleryRepository
import com.example.script.DirectStoryboardParser
import com.example.model.ActorAction
import com.example.model.ActorRole
import com.example.model.AnimationStyle
import com.example.model.AudioMasteringPresets
import com.example.model.BgmSourceMode
import com.example.model.CameraMotion
import com.example.model.CaptionStylePreset
import com.example.model.CutawayStage
import com.example.model.CutawaySubject
import com.example.model.EnvironmentTheme
import com.example.model.ExtraVoiceSlot
import com.example.model.GenerationProgress
import com.example.model.HudWidget
import com.example.model.ImportedClipItem
import com.example.model.PhoneTtsVoiceInfo
import com.example.model.PipelineStep
import com.example.model.PointerCallout
import com.example.model.ProductionMode
import com.example.model.RenderCheckpointSummary
import com.example.model.Safe3dFallbackPrompt
import com.example.model.Safe3dMode
import com.example.model.Safe3dTier
import com.example.model.SavedVideoItem
import com.example.model.SceneMediaType
import com.example.model.SceneScript
import com.example.model.SceneVideoAttachment
import com.example.model.ScriptSourceMode
import com.example.model.ShotFraming
import com.example.model.StatusPill
import com.example.model.StudioActorSpec
import com.example.model.StudioCameraSpec
import com.example.model.StudioSettings
import com.example.model.TimelineScene
import com.example.model.TtsFallbackPrompt
import com.example.model.TtsProviderType
import com.example.model.VideoAspectRatio
import com.example.model.VideoQualityPreset
import com.example.model.WordTiming
import com.example.model.WorldFx
import com.example.render.Doctor3dRunner
import com.example.render.Html3dStaticCheckReport
import com.example.render.RenderHealthUtils
import com.example.render.Safe3dSupport
import com.example.service.DiagnosticLogBuffer
import com.example.service.PipelineProgressBus
import com.example.service.RenderBatchItem
import com.example.tts.SonicPitchShifter
import kotlin.math.abs
import com.example.service.RenderCheckpoint
import com.example.service.RenderCheckpointManager
import com.example.service.VideoGenerationService
import com.example.tts.AudioPcmStitcher
import com.example.tts.DetectedVoice
import com.example.tts.EdgeTtsClient
import com.example.tts.EdgeTtsConstants
import com.example.tts.ElevenLabsClient
import com.example.tts.ElevenLabsTtsProvider
import com.example.tts.ImageAssetRepository
import com.example.tts.ImageCacheStats
import com.example.tts.PhoneTtsProvider
import com.example.tts.SfxAssetRepository
import com.example.tts.SfxCacheStats
import com.example.tts.SceneVideoRequest
import com.example.tts.TtsProvider
import com.example.tts.TtsSynthesisRequest
import com.example.tts.VideoCacheStats
import com.example.tts.VideoClipRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

data class DetectionBannerState(
    val isSuccess: Boolean,
    val message: String
)

data class QueuedRenderUiItem(
    val id: String,
    val title: String,
    val summary: String,
    val request: RenderBatchItem
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext ?: application
    private val settingsStore by lazy { SettingsDataStore(appContext) }
    private val galleryRepo by lazy { VideoGalleryRepository(appContext) }
    private val glbRepo by lazy { GlbAssetRepository(appContext) }
    private val sfxRepo by lazy { SfxAssetRepository(appContext) }
    private val imageRepo by lazy { ImageAssetRepository(appContext) }
    private val videoClipRepo by lazy { VideoClipRepository(appContext) }
    private val mediaVaultRepo by lazy { MediaVaultRepository(appContext) }
    private val elevenLabsClient by lazy { ElevenLabsClient(appContext) }

    val settings: StateFlow<StudioSettings> = settingsStore.settingsFlow
        .catch { err ->
            DiagnosticLogBuffer.record(
                step = "SETTINGS",
                message = "Settings flow error: ${err.message ?: err.javaClass.simpleName}",
                isError = true
            )
            emit(StudioSettings())
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = StudioSettings()
        )

    val progress: StateFlow<GenerationProgress> = PipelineProgressBus.progress

    private val _directScriptText = MutableStateFlow("")
    val directScriptText: StateFlow<String> = _directScriptText.asStateFlow()
    private var directScriptHydrated = false

    private val _productionMode = MutableStateFlow(ProductionMode.FULL_AI_STORY)
    val productionMode: StateFlow<ProductionMode> = _productionMode.asStateFlow()

    private val _selectedStyle = MutableStateFlow(AnimationStyle.ATMOSPHERIC_2D_STORY)
    val selectedStyle: StateFlow<AnimationStyle> = _selectedStyle.asStateFlow()

    private val _importedClips = MutableStateFlow<List<ImportedClipItem>>(emptyList())
    val importedClips: StateFlow<List<ImportedClipItem>> = _importedClips.asStateFlow()

    private val _selectedDurationSec = MutableStateFlow(30)
    val selectedDurationSec: StateFlow<Int> = _selectedDurationSec.asStateFlow()

    private val _aspectRatio = MutableStateFlow(VideoAspectRatio.PORTRAIT_9_16)
    val aspectRatio: StateFlow<VideoAspectRatio> = _aspectRatio.asStateFlow()

    private val _savedVideos = MutableStateFlow<List<SavedVideoItem>>(emptyList())
    val savedVideos: StateFlow<List<SavedVideoItem>> = _savedVideos.asStateFlow()

    private val _stagedRenderQueue = MutableStateFlow<List<QueuedRenderUiItem>>(emptyList())
    val stagedRenderQueue: StateFlow<List<QueuedRenderUiItem>> = _stagedRenderQueue.asStateFlow()

    private val _isLoadingVideos = MutableStateFlow(false)
    val isLoadingVideos: StateFlow<Boolean> = _isLoadingVideos.asStateFlow()

    private val _isCheckingCredits = MutableStateFlow(false)
    val isCheckingCredits: StateFlow<Boolean> = _isCheckingCredits.asStateFlow()

    private val _detectedVoices = MutableStateFlow<List<DetectedVoice>>(emptyList())
    val detectedVoices: StateFlow<List<DetectedVoice>> = _detectedVoices.asStateFlow()

    private val _isDetectingVoices = MutableStateFlow(false)
    val isDetectingVoices: StateFlow<Boolean> = _isDetectingVoices.asStateFlow()

    private val _voiceDetectionBanner = MutableStateFlow<DetectionBannerState?>(null)
    val voiceDetectionBanner: StateFlow<DetectionBannerState?> = _voiceDetectionBanner.asStateFlow()

    private val _phoneVoices = MutableStateFlow<List<PhoneTtsVoiceInfo>>(emptyList())
    val phoneVoices: StateFlow<List<PhoneTtsVoiceInfo>> = _phoneVoices.asStateFlow()

    private val _isLoadingPhoneVoices = MutableStateFlow(false)
    val isLoadingPhoneVoices: StateFlow<Boolean> = _isLoadingPhoneVoices.asStateFlow()

    private val _phoneVoiceLoadError = MutableStateFlow<String?>(null)
    val phoneVoiceLoadError: StateFlow<String?> = _phoneVoiceLoadError.asStateFlow()

    private val _testingVoiceProvider = MutableStateFlow<TtsProviderType?>(null)
    val testingVoiceProvider: StateFlow<TtsProviderType?> = _testingVoiceProvider.asStateFlow()

    private val _testingVoiceSlotId = MutableStateFlow<String?>(null)
    val testingVoiceSlotId: StateFlow<String?> = _testingVoiceSlotId.asStateFlow()

    private val _isRunning3dDoctor = MutableStateFlow(false)
    val isRunning3dDoctor: StateFlow<Boolean> = _isRunning3dDoctor.asStateFlow()

    private val _doctor3dLiveStatus = MutableStateFlow<String?>(null)
    val doctor3dLiveStatus: StateFlow<String?> = _doctor3dLiveStatus.asStateFlow()

    private val _glbModels = MutableStateFlow<List<GlbModelAsset>>(emptyList())
    val glbModels: StateFlow<List<GlbModelAsset>> = _glbModels.asStateFlow()

    private val _isImportingGlb = MutableStateFlow(false)
    val isImportingGlb: StateFlow<Boolean> = _isImportingGlb.asStateFlow()

    private val _sfxCacheStats = MutableStateFlow(SfxCacheStats(0, 0L))
    val sfxCacheStats: StateFlow<SfxCacheStats> = _sfxCacheStats.asStateFlow()

    private val _imageCacheStats = MutableStateFlow(ImageCacheStats(0, 0L))
    val imageCacheStats: StateFlow<ImageCacheStats> = _imageCacheStats.asStateFlow()

    private val _videoCacheStats = MutableStateFlow(VideoCacheStats(0, 0, 0L))
    val videoCacheStats: StateFlow<VideoCacheStats> = _videoCacheStats.asStateFlow()

    private val _extractingSceneVideoId = MutableStateFlow<Int?>(null)
    val extractingSceneVideoId: StateFlow<Int?> = _extractingSceneVideoId.asStateFlow()

    private val _mediaVaultEntries = MutableStateFlow<List<MediaVaultEntry>>(emptyList())
    val mediaVaultEntries: StateFlow<List<MediaVaultEntry>> = _mediaVaultEntries.asStateFlow()

    private val _isImportingVaultMedia = MutableStateFlow(false)
    val isImportingVaultMedia: StateFlow<Boolean> = _isImportingVaultMedia.asStateFlow()

    private var voiceTestJob: Job? = null
    @Volatile
    private var activeTestTrack: AudioTrack? = null

    private val _uiMessage = MutableStateFlow<String?>(null)
    val uiMessage: StateFlow<String?> = _uiMessage.asStateFlow()

    private val _availableCheckpoint = MutableStateFlow<RenderCheckpointSummary?>(null)
    val availableCheckpoint: StateFlow<RenderCheckpointSummary?> = _availableCheckpoint.asStateFlow()

    private val _activeCheckpoint = MutableStateFlow<RenderCheckpoint?>(null)
    val activeCheckpoint: StateFlow<RenderCheckpoint?> = _activeCheckpoint.asStateFlow()

    // Interactive Live Preview state
    private val _previewPlaying = MutableStateFlow(false)
    val previewPlaying: StateFlow<Boolean> = _previewPlaying.asStateFlow()

    private val _previewTimeMs = MutableStateFlow(0.0)
    val previewTimeMs: StateFlow<Double> = _previewTimeMs.asStateFlow()

    private val _demoActorRole = MutableStateFlow(ActorRole.HERO)
    val demoActorRole: StateFlow<ActorRole> = _demoActorRole.asStateFlow()

    private val _demoActorAction = MutableStateFlow(ActorAction.POINT_STICK)
    val demoActorAction: StateFlow<ActorAction> = _demoActorAction.asStateFlow()

    private val _demoWorldFx = MutableStateFlow(WorldFx.COIN_RAIN)
    val demoWorldFx: StateFlow<WorldFx> = _demoWorldFx.asStateFlow()

    private val _demoStatusPill = MutableStateFlow(StatusPill.NONE)
    val demoStatusPill: StateFlow<StatusPill> = _demoStatusPill.asStateFlow()

    private val _demoHudWidget = MutableStateFlow(HudWidget.NONE)
    val demoHudWidget: StateFlow<HudWidget> = _demoHudWidget.asStateFlow()

    private val _demoShotFraming = MutableStateFlow(ShotFraming.WIDE_FULL_BODY)
    val demoShotFraming: StateFlow<ShotFraming> = _demoShotFraming.asStateFlow()

    val previewBackdropCache = mutableMapOf<Int, Bitmap>()

    init {
        refreshVideos()
        refreshGlbModels()
        refreshSfxCacheStats()
        refreshImageCacheStats()
        refreshVideoCacheStats()
        refreshMediaVault()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                RenderHealthUtils.cleanupStaleWorkDirs(appContext.cacheDir)
                val cp = RenderCheckpointManager
                    .loadValidCheckpoint(RenderCheckpointManager.getCheckpointDir(appContext))
                _activeCheckpoint.value = cp
                _availableCheckpoint.value = cp?.toSummary()
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                DiagnosticLogBuffer.record(
                    step = "STARTUP",
                    message = "Startup checkpoint/cleanup failed: ${e.message ?: e.javaClass.simpleName}",
                    isError = true
                )
            }
        }
        viewModelScope.launch {
            settings.collect { st ->
                if (!directScriptHydrated && st.directScriptText.isNotEmpty() && _directScriptText.value.isEmpty()) {
                    _directScriptText.value = st.directScriptText
                }
                directScriptHydrated = true
            }
        }
        viewModelScope.launch {
            var lastCompletedBatchCount = 0
            var wasRunning = false
            PipelineProgressBus.progress.collect { state ->
                if (state.step == PipelineStep.COMPLETED || state.completedBatchCount > lastCompletedBatchCount) {
                    lastCompletedBatchCount = state.completedBatchCount
                    refreshVideos()
                    refreshSfxCacheStats()
                }
                if (wasRunning && !state.isRunning) {
                    refreshCheckpoint()
                    refreshSfxCacheStats()
                } else if (state.canResume || state.step == PipelineStep.COMPLETED || state.step == PipelineStep.IDLE) {
                    refreshCheckpoint()
                }
                wasRunning = state.isRunning
            }
        }
        viewModelScope.launch {
            while (isActive) {
                delay(33L)
                if (_previewPlaying.value) {
                    val scenes = progress.value.generatedScenesPreview
                    val maxDur = if (scenes.isNotEmpty()) {
                        scenes.last().endMs.coerceAtLeast(1000.0)
                    } else {
                        4200.0
                    }
                    val next = _previewTimeMs.value + 33.0
                    _previewTimeMs.value = if (next >= maxDur) 0.0 else next
                }
            }
        }
    }


    fun updateDirectScriptText(value: String) {
        _directScriptText.value = value
        directScriptHydrated = true
        viewModelScope.launch {
            settingsStore.setDirectScriptText(value)
        }
    }

    fun importDirectScriptFile(uri: Uri) {
        viewModelScope.launch {
            try {
                val (fileName, text) = withContext(Dispatchers.IO) {
                    val resolver = appContext.contentResolver
                    val name = queryDisplayName(uri, fallback = "Direct_Script.txt")
                    val content = resolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                        it.readText()
                    }.orEmpty()
                    name to content
                }
                if (text.isBlank()) {
                    showMessage("Selected file is empty")
                    return@launch
                }
                _directScriptText.value = text
                directScriptHydrated = true
                settingsStore.setDirectScriptText(text)
                val summary = DirectStoryboardParser.estimatePreviewSummary(text)
                showMessage("Imported \"$fileName\" ($summary)")
            } catch (e: Exception) {
                showMessage("Failed to import script file: ${e.message}")
            }
        }
    }

    fun notifyMessage(message: String) {
        showMessage(message)
    }

    fun selectProductionMode(mode: ProductionMode) {
        _productionMode.value = mode
        if (mode == ProductionMode.CROSS_SECTION_EXPLAINER) {
            _selectedStyle.value = AnimationStyle.CROSS_SECTION
        } else if (mode == ProductionMode.FULL_AI_STORY && _selectedStyle.value == AnimationStyle.CROSS_SECTION) {
            _selectedStyle.value = AnimationStyle.ATMOSPHERIC_2D_STORY
        }
        previewBackdropCache.clear()
    }

    fun selectStyle(style: AnimationStyle) {
        _selectedStyle.value = style
        if (style == AnimationStyle.CROSS_SECTION) {
            _productionMode.value = ProductionMode.CROSS_SECTION_EXPLAINER
        } else if (_productionMode.value == ProductionMode.CROSS_SECTION_EXPLAINER) {
            _productionMode.value = ProductionMode.FULL_AI_STORY
        }
        previewBackdropCache.clear()
    }

    fun selectDuration(seconds: Int) {
        _selectedDurationSec.value = seconds
    }

    fun selectAspectRatio(ratio: VideoAspectRatio) {
        _aspectRatio.value = ratio
    }

    fun togglePreviewPlay() {
        _previewPlaying.value = !_previewPlaying.value
    }

    fun seekPreview(ms: Double) {
        _previewTimeMs.value = ms.coerceAtLeast(0.0)
    }

    fun setDemoRole(role: ActorRole) {
        _demoActorRole.value = role
    }

    fun setDemoAction(action: ActorAction) {
        _demoActorAction.value = action
    }

    fun setDemoWorldFx(fx: WorldFx) {
        _demoWorldFx.value = fx
    }

    fun setDemoStatusPill(pill: StatusPill) {
        _demoStatusPill.value = pill
    }

    fun setDemoHudWidget(widget: HudWidget) {
        _demoHudWidget.value = widget
    }

    fun setDemoShotFraming(framing: ShotFraming) {
        _demoShotFraming.value = framing
    }

    fun buildDemoPreviewScenes(): List<TimelineScene> {
        val role = _demoActorRole.value
        val action = _demoActorAction.value
        val fx = _demoWorldFx.value
        val style = _selectedStyle.value
        val pill = if (style == AnimationStyle.TECH_EXPLAINER && _demoStatusPill.value == StatusPill.NONE) {
            StatusPill.GOAL
        } else {
            _demoStatusPill.value
        }
        val widget = if (style == AnimationStyle.TECH_EXPLAINER && _demoHudWidget.value == HudWidget.NONE) {
            HudWidget.PROGRESS_GAUGE
        } else {
            _demoHudWidget.value
        }
        val callout = if (style == AnimationStyle.TECH_EXPLAINER || pill != StatusPill.NONE || widget != HudWidget.NONE) {
            "90% FOCUS"
        } else {
            ""
        }
        val narration = if (style == AnimationStyle.PIXEL_CUTAWAY_EXPLAINER) {
            "This is how energy flows inside the circuit when a surge hits!"
        } else {
            "Ever wonder why 90% of your progress happens in the final stretch?"
        }
        val demoBgTheme = when (style) {
            AnimationStyle.DARK_SUSPENSE -> "town_storm"
            AnimationStyle.CROSS_SECTION,
            AnimationStyle.PIXEL_CUTAWAY_EXPLAINER -> "anatomy_lab"
            else -> "town_sunset"
        }
        val demoActors = listOf(
            StudioActorSpec(
                role = when (role) {
                    ActorRole.RICH_MAN -> "mayor"
                    ActorRole.POOR_MAN -> "bully"
                    else -> "hero"
                },
                x = 0.5f,
                y = 0.58f,
                scale = 1.0f,
                targetScale = 1.06f,
                facing = 1,
                mood = "determined",
                action = "idle"
            )
        )
        val demoFxKey = when {
            style == AnimationStyle.DARK_SUSPENSE -> "rain_storm"
            fx == WorldFx.FIRE_SPARKS -> "nerve_sparks"
            else -> "sunbeams"
        }
        val words = narration.split(" ")
        var cursor = 120.0
        val timings = words.map { w ->
            val wt = WordTiming(w, cursor, cursor + 340.0)
            cursor += 350.0
            wt
        }
        return listOf(
            TimelineScene(
                scene = SceneScript(
                    sceneId = 1,
                    tagalogNarration = narration,
                    backgroundPrompt = if (style == AnimationStyle.PIXEL_CUTAWAY_EXPLAINER) {
                        "16-bit cutaway diagram of glowing lithium battery circuit board"
                    } else {
                        "bright sunny animated street with warm lanterns"
                    },
                    cameraMotion = CameraMotion.ZOOM_IN,
                    actorRole = role,
                    actorAction = action,
                    worldFx = fx,
                    statusPill = pill,
                    calloutBanner = callout,
                    hudWidget = widget,
                    hudLabel = "PROGRESS POWER",
                    hudFromValue = 18,
                    hudToValue = 88,
                    checklistItems = listOf(
                        "Eliminate small leaks",
                        "Automate your savings",
                        "Reinvest consistently"
                    ),
                    shotFraming = _demoShotFraming.value,
                    cutawayStage = if (style == AnimationStyle.PIXEL_CUTAWAY_EXPLAINER) {
                        CutawayStage.STRAND_AND_VESSEL_REBUILD
                    } else null,
                    pointerCallouts = if (style == AnimationStyle.PIXEL_CUTAWAY_EXPLAINER) {
                        listOf(
                            PointerCallout("ION BRIDGE", 135f, 166f),
                            PointerCallout("COPPER BUS", 148f, 218f)
                        )
                    } else emptyList(),
                    environmentTheme = if (style == AnimationStyle.DARK_SUSPENSE) {
                        EnvironmentTheme.DRAMATIC_SUNSET_CITY
                    } else {
                        EnvironmentTheme.SUNNY_MARKET_STREET
                    },
                    cutawaySubject = if (style == AnimationStyle.PIXEL_CUTAWAY_EXPLAINER) {
                        CutawaySubject.BATTERY_CIRCUIT_CHARGE
                    } else null,
                    speaker = "narrator",
                    durationSec = 4.2,
                    bgTheme = demoBgTheme,
                    cameraSpec = StudioCameraSpec(preset = "push_in", zoom = 1.12f),
                    actors = demoActors,
                    fxKey = demoFxKey,
                    episodeTitle = "STUDIO PREVIEW"
                ),
                startMs = 0.0,
                endMs = 4200.0,
                wordTimings = timings,
                backdropBitmap = null
            )
        )
    }

    fun selectVoiceId(voiceId: String) {
        viewModelScope.launch {
            settingsStore.setSelectedVoiceId(voiceId)
        }
    }

    fun setSecondaryVoiceId(voiceId: String) {
        viewModelScope.launch {
            settingsStore.setSecondaryVoiceId(voiceId)
        }
    }

    fun addImportedClips(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val newItems = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    runCatching {
                        appContext.contentResolver.takePersistableUriPermission(
                            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    }
                    val name = queryDisplayName(uri, fallback = "Clip_${uri.lastPathSegment ?: "media"}")
                    val mime = runCatching { appContext.contentResolver.getType(uri) }.getOrNull().orEmpty()
                    val isVideo = mime.startsWith("video/") ||
                        name.endsWith(".mp4", true) ||
                        name.endsWith(".mov", true) ||
                        name.endsWith(".mkv", true) ||
                        name.endsWith(".webm", true)
                    ImportedClipItem(
                        uriString = uri.toString(),
                        displayName = name,
                        isVideo = isVideo
                    )
                }
            }
            val current = _importedClips.value.toMutableList()
            var addedCount = 0
            newItems.forEach { item ->
                if (current.none { it.uriString == item.uriString }) {
                    current.add(item)
                    addedCount++
                }
            }
            _importedClips.value = current
            if (addedCount > 0) {
                showMessage("Added $addedCount clip(s) for Auto-HUD finishing")
            }
        }
    }

    fun removeImportedClip(uriString: String) {
        _importedClips.value = _importedClips.value.filterNot { it.uriString == uriString }
    }

    fun clearImportedClips() {
        _importedClips.value = emptyList()
    }

    fun importCustomBgm(uri: Uri) {
        viewModelScope.launch {
            try {
                val oldPath = settings.value.customBgmPath
                val (path, displayName) = withContext(Dispatchers.IO) {
                    val name = queryDisplayName(uri, fallback = "custom_bgm.mp3")
                    val ext = name.substringAfterLast('.', "mp3").lowercase().let {
                        if (it in setOf("mp3", "wav", "m4a", "aac", "ogg")) it else "mp3"
                    }
                    val dir = File(appContext.filesDir, "custom_bgm").apply { mkdirs() }
                    val outFile = File(dir, "bgm_${System.currentTimeMillis()}.$ext")
                    appContext.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(outFile).use { output ->
                            input.copyTo(output)
                        }
                    } ?: throw IllegalStateException("Unable to read audio file")
                    if (oldPath.isNotBlank()) {
                        runCatching { File(oldPath).delete() }
                    }
                    outFile.absolutePath to name
                }
                settingsStore.setCustomBgm(path, displayName)
                showMessage("Imported custom BGM: $displayName")
            } catch (e: Exception) {
                showMessage("Failed to import BGM: ${e.message}")
            }
        }
    }

    fun setBgmSourceMode(mode: BgmSourceMode) {
        viewModelScope.launch {
            settingsStore.setBgmSourceMode(mode)
        }
    }

    fun clearCustomBgm() {
        viewModelScope.launch {
            val oldPath = settings.value.customBgmPath
            settingsStore.setCustomBgm("", "")
            if (oldPath.isNotBlank()) {
                withContext(Dispatchers.IO) { runCatching { File(oldPath).delete() } }
            }
            showMessage("Removed custom BGM and switched to Ambient Lo-Fi Synth")
        }
    }

    fun upsertPronunciation(original: String, spoken: String) {
        if (original.isBlank() || spoken.isBlank()) {
            showMessage("Enter both the word and its phonetic pronunciation")
            return
        }
        viewModelScope.launch {
            settingsStore.upsertPronunciationEntry(original, spoken)
            showMessage("Saved pronunciation: \"$original\" -> \"$spoken\"")
        }
    }

    fun deletePronunciation(original: String) {
        viewModelScope.launch {
            settingsStore.deletePronunciationEntry(original)
        }
    }

    fun resetPronunciationDictionary() {
        viewModelScope.launch {
            settingsStore.resetPronunciationDictionary()
            showMessage("Restored default pronunciation dictionary")
        }
    }

    private fun queryDisplayName(uri: Uri, fallback: String): String {
        var name = fallback
        runCatching {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) name = c.getString(idx) ?: name
                }
            }
        }
        return name
    }

    fun removeQueuedRenderItem(id: String) {
        _stagedRenderQueue.value = _stagedRenderQueue.value.filterNot { it.id == id }
    }

    fun clearRenderQueue() {
        _stagedRenderQueue.value = emptyList()
        showMessage("Cleared render queue")
    }

    fun addToRenderQueue(
        voiceIdDraft: String? = null,
        voiceIdCatDraft: String? = null
    ) {
        val mode = _productionMode.value
        val clips = _importedClips.value
        if (mode == ProductionMode.CLIP_AUTO_EDITOR && clips.isEmpty()) {
            showMessage("Select at least 1 .mp4 or image clip for Clip + Auto-HUD mode")
            return
        }

        viewModelScope.launch {
            val prepared = prepareValidatedRenderRequest(
                voiceIdDraft = voiceIdDraft,
                voiceIdCatDraft = voiceIdCatDraft
            ) ?: return@launch
            val (item, summaryLabel) = prepared

            if (progress.value.isRunning) {
                val activeAndQueued = 1 + progress.value.queuedBatchCount
                if (activeAndQueued >= VideoGenerationService.MAX_BATCH_QUEUE_SIZE) {
                    showMessage("Batch queue is full (max ${VideoGenerationService.MAX_BATCH_QUEUE_SIZE} videos)")
                    return@launch
                }
                val queueFile = writeBatchQueueFile(listOf(item))
                val intent = Intent(appContext, VideoGenerationService::class.java).apply {
                    action = VideoGenerationService.ACTION_ENQUEUE
                    putExtra(VideoGenerationService.EXTRA_BATCH_QUEUE_FILE, queueFile.absolutePath)
                }
                ContextCompat.startForegroundService(appContext, intent)
                _directScriptText.value = ""
                settingsStore.setDirectScriptText("")
                showMessage("Added \"${item.topic}\" to active batch queue")
            } else {
                val current = _stagedRenderQueue.value
                if (current.size >= VideoGenerationService.MAX_BATCH_QUEUE_SIZE) {
                    showMessage("Queue full (max ${VideoGenerationService.MAX_BATCH_QUEUE_SIZE} videos)")
                    return@launch
                }
                val uiItem = QueuedRenderUiItem(
                    id = "${System.currentTimeMillis()}_${current.size}",
                    title = item.topic,
                    summary = summaryLabel,
                    request = item
                )
                val updated = current + uiItem
                _stagedRenderQueue.value = updated
                _directScriptText.value = ""
                settingsStore.setDirectScriptText("")
                showMessage("Queued (${updated.size}/${VideoGenerationService.MAX_BATCH_QUEUE_SIZE}): ${item.topic}")
            }
        }
    }

    private suspend fun prepareValidatedRenderRequest(
        voiceIdDraft: String?,
        voiceIdCatDraft: String? = null
    ): Pair<RenderBatchItem, String>? {
        val mode = _productionMode.value
        val clips = _importedClips.value
        val cleanVoiceDraft = voiceIdDraft?.let { ElevenLabsClient.cleanCredential(it) }.orEmpty()
        if (cleanVoiceDraft.isNotEmpty()) {
            settingsStore.setSelectedVoiceId(cleanVoiceDraft)
        }
        val cleanVoiceCatDraft = voiceIdCatDraft?.let { ElevenLabsClient.cleanCredential(it) }
        if (cleanVoiceCatDraft != null) {
            settingsStore.setSecondaryVoiceId(cleanVoiceCatDraft)
        }
        val snapshot = settingsStore.getSnapshot()
        val scriptDraft = _directScriptText.value.trim().ifBlank { snapshot.directScriptText.trim() }

        if (scriptDraft.isEmpty()) {
            showMessage("Paste a JSON, HTML/SVG storyboard, or plain script first")
            return null
        }

        val effectiveVoice = cleanVoiceDraft.ifBlank { snapshot.effectiveVoiceId }
        val effectiveSecondaryVoice = cleanVoiceCatDraft ?: snapshot.effectiveSecondaryVoiceId
        val selectedRatio = _aspectRatio.value

        val launchTopic = DirectStoryboardParser.deriveTopicTitle(scriptDraft)
        val effectiveStyle = if (mode == ProductionMode.CROSS_SECTION_EXPLAINER) {
            AnimationStyle.CROSS_SECTION
        } else {
            _selectedStyle.value
        }
        val request = RenderBatchItem(
            topic = launchTopic.ifBlank { "Direct Story" },
            style = effectiveStyle,
            durationSec = _selectedDurationSec.value,
            voiceIdOverride = effectiveVoice,
            voiceIdCatOverride = effectiveSecondaryVoice,
            aspectRatio = selectedRatio,
            productionMode = mode,
            importedClipUris = clips.map { Uri.parse(it.uriString) },
            scriptSourceModeOverride = ScriptSourceMode.DIRECT_SCRIPT,
            directScriptOverride = scriptDraft,
            ttsProviderOverride = snapshot.ttsProvider,
            videoBitrateOverride = snapshot.videoQuality.bitrateBps,
            captionStyleOverride = snapshot.captionStyle,
            burnCaptionsOverride = snapshot.burnCaptionsEnabled,
            exportSrtOverride = snapshot.exportSrtFileEnabled,
            sceneVideoUris = snapshot.sceneVideoClips
                .filter { it.mediaType == SceneMediaType.VIDEO }
                .associate { it.sceneId to it.uriString },
            sceneImageUris = snapshot.sceneVideoClips
                .filter { it.mediaType == SceneMediaType.IMAGE }
                .associate { it.sceneId to it.uriString },
            extraVoiceSlots = snapshot.extraVoiceSlots
        )
        val baseSummary = DirectStoryboardParser.estimatePreviewSummary(scriptDraft)
        val summary = "$baseSummary • ${selectedRatio.shortLabel} • ${snapshot.videoQuality.shortLabel} • ${snapshot.ttsProvider.displayName}"
        return request to summary
    }

    private suspend fun writeBatchQueueFile(items: List<RenderBatchItem>): File =
        withContext(Dispatchers.IO) {
            val file = File(appContext.cacheDir, "toonforge_batch_${System.currentTimeMillis()}.json")
            file.writeText(VideoGenerationService.serializeBatchItemsToJson(items), Charsets.UTF_8)
            file
        }

    fun startGeneration(
        voiceIdDraft: String? = null,
        voiceIdCatDraft: String? = null
    ) {
        val mode = _productionMode.value
        val clips = _importedClips.value
        if (mode == ProductionMode.CLIP_AUTO_EDITOR && clips.isEmpty()) {
            showMessage("Select at least 1 .mp4 or image clip for Clip + Auto-HUD mode")
            return
        }
        if (progress.value.isRunning) return

        viewModelScope.launch {
            val staged = _stagedRenderQueue.value
            if (staged.isNotEmpty()) {
                val batchRequests = staged.map { it.request }.toMutableList()
                if (_directScriptText.value.isNotBlank() &&
                    batchRequests.size < VideoGenerationService.MAX_BATCH_QUEUE_SIZE
                ) {
                    prepareValidatedRenderRequest(voiceIdDraft, voiceIdCatDraft)?.let { (extraItem, _) ->
                        batchRequests.add(extraItem)
                    }
                }
                _stagedRenderQueue.value = emptyList()
                val queueFile = writeBatchQueueFile(batchRequests)
                val intent = Intent(appContext, VideoGenerationService::class.java).apply {
                    action = VideoGenerationService.ACTION_START
                    putExtra(VideoGenerationService.EXTRA_BATCH_QUEUE_FILE, queueFile.absolutePath)
                }
                ContextCompat.startForegroundService(appContext, intent)
                return@launch
            }

            val prepared = prepareValidatedRenderRequest(voiceIdDraft, voiceIdCatDraft) ?: return@launch
            val (item, _) = prepared
            val queueFile = writeBatchQueueFile(listOf(item))
            val intent = Intent(appContext, VideoGenerationService::class.java).apply {
                action = VideoGenerationService.ACTION_START
                putExtra(VideoGenerationService.EXTRA_BATCH_QUEUE_FILE, queueFile.absolutePath)
            }
            ContextCompat.startForegroundService(appContext, intent)
        }
    }

    fun cancelGeneration() {
        val intent = Intent(appContext, VideoGenerationService::class.java).apply {
            action = VideoGenerationService.ACTION_CANCEL
        }
        appContext.startService(intent)
    }

    fun refreshCheckpoint() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val cp = RenderCheckpointManager
                    .loadValidCheckpoint(RenderCheckpointManager.getCheckpointDir(appContext))
                _activeCheckpoint.value = cp
                _availableCheckpoint.value = cp?.toSummary()
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                DiagnosticLogBuffer.record(
                    step = "CHECKPOINT",
                    message = "Failed to load checkpoint: ${e.message ?: e.javaClass.simpleName}",
                    isError = true
                )
            }
        }
    }

    fun resumeRender() {
        if (progress.value.isRunning) return
        viewModelScope.launch {
            val cp = withContext(Dispatchers.IO) {
                RenderCheckpointManager
                    .loadValidCheckpoint(RenderCheckpointManager.getCheckpointDir(appContext))
            }
            _activeCheckpoint.value = cp
            val summary = cp?.toSummary()
            if (summary == null) {
                _availableCheckpoint.value = null
                showMessage("Walang valid checkpoint na pwedeng i-resume.")
                return@launch
            }
            val intent = Intent(appContext, VideoGenerationService::class.java).apply {
                action = VideoGenerationService.ACTION_RESUME
            }
            ContextCompat.startForegroundService(appContext, intent)
        }
    }

    fun discardCheckpoint() {
        viewModelScope.launch(Dispatchers.IO) {
            RenderCheckpointManager.clearCheckpoint(
                RenderCheckpointManager.getCheckpointDir(appContext)
            )
            _activeCheckpoint.value = null
            _availableCheckpoint.value = null
            PipelineProgressBus.update { cur ->
                if (cur.canResume) cur.copy(canResume = false) else cur
            }
            withContext(Dispatchers.Main) {
                showMessage("Tinanggal ang saved render checkpoint.")
            }
        }
    }

    fun buildDiagnosticLogText(): String {
        val snap = settings.value
        val curProgress = progress.value
        val secrets = buildList {
            addAll(snap.elevenLabsKeys.map { it.key })
            if (snap.effectiveFreesoundApiKey.isNotBlank()) {
                add(snap.effectiveFreesoundApiKey)
            }
        }
        val baseReport = DiagnosticLogBuffer.buildDiagnosticReport(
            progress = curProgress,
            providerName = snap.ttsProvider.displayName,
            knownSecrets = secrets
        )
        val effectiveTier = Safe3dSupport.resolveEffective3dTier(
            mode = snap.safe3dMode,
            doctorReport = snap.doctor3dReport,
            rememberedDeviceTier = snap.rememberedDevice3dTier
        )
        val safe3dSummary = buildString {
            appendLine()
            appendLine("--- Safe 3D Diagnostics ---")
            appendLine("3D Mode Setting: ${snap.safe3dMode.displayName} -> Effective: ${effectiveTier.displayName}")
            snap.rememberedDevice3dTier?.let {
                appendLine("Remembered Safe Tier: ${it.displayName}")
            }
            val doc = snap.doctor3dReport
            if (doc != null) {
                appendLine(
                    "3D Doctor: ${doc.status.displayLabel} | Tier=${doc.recommendedTier.shortLabel} | GPU=${doc.rendererString.ifBlank { "n/a" }} | Avg=${String.format(java.util.Locale.US, "%.0f", doc.avgFrameMs)}ms/f | Software=${doc.isSoftwareRenderer}"
                )
            } else {
                appendLine("3D Doctor: Not tested yet")
            }
            curProgress.last3dScanResult?.let { scan ->
                appendLine(
                    "Last 3D Scan: maxTris=${scan.maxTriangles}, maxDraws=${scan.maxDrawCalls}, avg=${String.format(java.util.Locale.US, "%.0f", scan.avgFrameMs)}ms/f, est=${String.format(java.util.Locale.US, "%.1f", scan.estimatedTotalCaptureSec)}s, blanks=${scan.blankSamplesCount}/${scan.sampleCount}"
                )
            }
        }.trimEnd()
        return baseReport + safe3dSummary
    }

    fun refreshVideos() {
        viewModelScope.launch {
            _isLoadingVideos.value = true
            try {
                _savedVideos.value = galleryRepo.querySavedVideos()
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                DiagnosticLogBuffer.record(
                    step = "GALLERY",
                    message = "Failed to query saved videos: ${e.message ?: e.javaClass.simpleName}",
                    isError = true
                )
            } finally {
                _isLoadingVideos.value = false
            }
        }
    }

    fun deleteVideo(uri: Uri) {
        viewModelScope.launch {
            val ok = galleryRepo.deleteVideo(uri)
            if (ok) {
                showMessage("Video deleted")
                refreshVideos()
            } else {
                showMessage("Could not delete video")
            }
        }
    }

    fun addElevenLabsKey(key: String, ttsBaseUrl: String = settings.value.effectiveTtsBaseUrl) {
        val cleanKey = ElevenLabsClient.cleanCredential(key)
        val cleanBase = ElevenLabsClient.cleanTtsBaseUrl(ttsBaseUrl)
        if (cleanKey.isBlank()) return
        viewModelScope.launch {
            settingsStore.addElevenLabsKey(cleanKey)
            settingsStore.setTtsBaseUrl(cleanBase)
            val updated = elevenLabsClient.checkSubscriptionQuota(cleanKey, cleanBase)
            settingsStore.updateElevenLabsKeyEntry(updated)
            showMessage("ElevenLabs key added")
        }
    }

    fun removeElevenLabsKey(key: String) {
        viewModelScope.launch {
            settingsStore.removeElevenLabsKey(key)
            showMessage("ElevenLabs key removed")
        }
    }

    fun checkAllElevenLabsCredits(ttsBaseUrl: String = settings.value.effectiveTtsBaseUrl) {
        viewModelScope.launch {
            _isCheckingCredits.value = true
            try {
                val cleanBase = ElevenLabsClient.cleanTtsBaseUrl(ttsBaseUrl)
                settingsStore.setTtsBaseUrl(cleanBase)
                val keys = settingsStore.getSnapshot().elevenLabsKeys
                if (keys.isEmpty()) {
                    showMessage("Add at least one ElevenLabs key first")
                    return@launch
                }
                for (entry in keys) {
                    val checked = elevenLabsClient.checkSubscriptionQuota(entry.key, cleanBase)
                    settingsStore.updateElevenLabsKeyEntry(checked)
                }
                showMessage("Quota refreshed for ${keys.size} key(s)")
            } finally {
                _isCheckingCredits.value = false
            }
        }
    }

    fun detectVoicesAndCredits(ttsBaseUrl: String, draftApiKey: String) {
        if (_isDetectingVoices.value) return
        viewModelScope.launch {
            _isDetectingVoices.value = true
            _isCheckingCredits.value = true
            _voiceDetectionBanner.value = null
            try {
                val cleanBase = ElevenLabsClient.cleanTtsBaseUrl(ttsBaseUrl)
                val cleanDraft = ElevenLabsClient.cleanCredential(draftApiKey)
                settingsStore.setTtsBaseUrl(cleanBase)
                if (cleanDraft.isNotBlank()) {
                    settingsStore.addElevenLabsKey(cleanDraft)
                }
                val snapshot = settingsStore.getSnapshot()
                val keyToUse = cleanDraft.ifBlank { snapshot.elevenLabsKeys.firstOrNull()?.key.orEmpty() }
                if (keyToUse.isBlank()) {
                    _voiceDetectionBanner.value = DetectionBannerState(
                        isSuccess = false,
                        message = "Enter or add an ElevenLabs API key first."
                    )
                    return@launch
                }

                val result = elevenLabsClient.detectVoicesAndCredits(
                    ttsBaseUrl = cleanBase,
                    apiKey = keyToUse
                )
                result.onSuccess { res ->
                    _detectedVoices.value = res.voices
                    val quota = res.quotaEntry
                    if (quota != null) {
                        settingsStore.updateElevenLabsKeyEntry(quota)
                    }
                    // Also refresh remaining keys in pool if any
                    for (entry in settingsStore.getSnapshot().elevenLabsKeys) {
                        if (entry.key != keyToUse) {
                            val otherQuota = elevenLabsClient.checkSubscriptionQuota(entry.key, cleanBase)
                            settingsStore.updateElevenLabsKeyEntry(otherQuota)
                        }
                    }
                    val creditSummary = when {
                        quota?.remainingChars != null ->
                            " • ${quota.remainingChars} / ${quota.limitChars ?: "?"} chars left (${quota.tier ?: "free"})"
                        quota?.lastError != null ->
                            " • Credits: ${quota.lastError}"
                        else -> ""
                    }
                    _voiceDetectionBanner.value = DetectionBannerState(
                        isSuccess = true,
                        message = "Detected ${res.voices.size} voices$creditSummary"
                    )
                }.onFailure { err ->
                    _voiceDetectionBanner.value = DetectionBannerState(
                        isSuccess = false,
                        message = err.message ?: "Failed to detect voices & credits"
                    )
                }
            } finally {
                _isDetectingVoices.value = false
                _isCheckingCredits.value = false
            }
        }
    }

    fun detectVoices(ttsBaseUrl: String, draftApiKey: String) {
        detectVoicesAndCredits(ttsBaseUrl, draftApiKey)
    }

    fun setTtsBaseUrl(ttsBaseUrl: String) {
        viewModelScope.launch {
            settingsStore.setTtsBaseUrl(ElevenLabsClient.cleanTtsBaseUrl(ttsBaseUrl))
        }
    }

    fun setTtsModelId(ttsModelId: String) {
        viewModelScope.launch {
            settingsStore.setTtsModelId(ttsModelId)
        }
    }

    fun setNarrationSpeed(speed: Float) {
        viewModelScope.launch {
            settingsStore.setNarrationSpeed(speed)
        }
    }

    fun setVideoQuality(quality: VideoQualityPreset) {
        viewModelScope.launch {
            settingsStore.setVideoQuality(quality)
        }
    }

    fun setCaptionStyle(preset: CaptionStylePreset) {
        viewModelScope.launch {
            settingsStore.setCaptionStyle(preset)
        }
    }

    fun setBurnCaptionsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setBurnCaptionsEnabled(enabled)
        }
    }

    fun setExportSrtFileEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setExportSrtFileEnabled(enabled)
        }
    }

    fun setTtsProvider(provider: TtsProviderType) {
        viewModelScope.launch {
            settingsStore.setTtsProvider(provider)
            if (provider == TtsProviderType.PHONE_VOICE) {
                refreshPhoneVoices()
            }
        }
    }

    fun setEdgePrimaryVoice(voice: String) {
        viewModelScope.launch {
            settingsStore.setEdgePrimaryVoice(voice)
        }
    }

    fun setEdgeSecondaryVoice(voice: String) {
        viewModelScope.launch {
            settingsStore.setEdgeSecondaryVoice(voice)
        }
    }

    fun setPhonePrimaryVoice(voice: String) {
        viewModelScope.launch {
            settingsStore.setPhonePrimaryVoice(voice)
        }
    }

    fun setPhoneSecondaryVoice(voice: String) {
        viewModelScope.launch {
            settingsStore.setPhoneSecondaryVoice(voice)
        }
    }

    fun addSecondarySpeaker(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val current = settingsStore.getSnapshot().secondarySpeakerNames
            settingsStore.setSecondarySpeakers(current + clean)
        }
    }

    fun removeSecondarySpeaker(name: String) {
        viewModelScope.launch {
            val current = settingsStore.getSnapshot().secondarySpeakerNames
            settingsStore.setSecondarySpeakers(
                current.filterNot { it.equals(name.trim(), ignoreCase = true) }
            )
        }
    }

    fun resetSecondarySpeakers() {
        viewModelScope.launch {
            settingsStore.resetSecondarySpeakers()
            showMessage("Restored default secondary speakers (cat, elder, lola, secondary)")
        }
    }

    fun addExtraVoiceSlots(count: Int = 1) {
        viewModelScope.launch {
            settingsStore.addExtraVoiceSlots(count)
            val total = settingsStore.getSnapshot().extraVoiceSlots.size
            showMessage(
                if (count > 1) {
                    "Added $count character voice slots ($total extra active)"
                } else {
                    "Added Character ${total + 2} voice slot"
                }
            )
        }
    }

    fun updateExtraVoiceSlotLabel(slotId: String, label: String) {
        viewModelScope.launch {
            settingsStore.updateExtraVoiceSlotLabel(slotId, label)
        }
    }

    fun updateExtraVoiceSlotVoice(slotId: String, provider: TtsProviderType, voice: String) {
        viewModelScope.launch {
            settingsStore.updateExtraVoiceSlotVoice(slotId, provider, voice)
        }
    }

    fun addExtraVoiceSlotSpeakers(slotId: String, rawNames: String) {
        val tokens = rawSpeakersToTokens(rawNames)
        if (tokens.isEmpty()) return
        viewModelScope.launch {
            settingsStore.addExtraVoiceSlotSpeakers(slotId, tokens)
        }
    }

    fun removeExtraVoiceSlotSpeaker(slotId: String, speakerName: String) {
        viewModelScope.launch {
            settingsStore.removeExtraVoiceSlotSpeaker(slotId, speakerName)
        }
    }

    fun removeExtraVoiceSlot(slotId: String) {
        viewModelScope.launch {
            if (_testingVoiceSlotId.value == slotId) {
                stopVoiceTest()
            }
            settingsStore.removeExtraVoiceSlot(slotId)
        }
    }

    private fun rawSpeakersToTokens(rawNames: String): List<String> =
        rawNames.split(',', ';', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    fun refreshPhoneVoices() {
        if (_isLoadingPhoneVoices.value) return
        viewModelScope.launch {
            _isLoadingPhoneVoices.value = true
            _phoneVoiceLoadError.value = null
            try {
                val res = PhoneTtsProvider.listFilipinoVoices(appContext)
                res.onSuccess { voices ->
                    _phoneVoices.value = voices
                    if (voices.isNotEmpty()) {
                        val snap = settingsStore.getSnapshot()
                        if (snap.effectivePhonePrimaryVoice.isBlank()) {
                            settingsStore.setPhonePrimaryVoice(voices.first().name)
                        }
                    }
                }.onFailure { err ->
                    _phoneVoices.value = emptyList()
                    _phoneVoiceLoadError.value = err.message ?: "Unable to query Android Text-to-Speech voices."
                }
            } finally {
                _isLoadingPhoneVoices.value = false
            }
        }
    }

    fun stopVoiceTest() {
        voiceTestJob?.cancel()
        voiceTestJob = null
        runCatching {
            activeTestTrack?.pause()
            activeTestTrack?.flush()
            activeTestTrack?.release()
        }
        activeTestTrack = null
        _testingVoiceProvider.value = null
        _testingVoiceSlotId.value = null
    }

    fun testVoice(
        providerOverride: TtsProviderType? = null,
        voiceOverride: String? = null,
        speedOverride: Float? = null,
        slotKeyOverride: String? = null
    ) {
        val currentTesting = _testingVoiceProvider.value
        val currentSlot = _testingVoiceSlotId.value
        if (currentTesting != null) {
            stopVoiceTest()
            val sameTarget = (providerOverride == null || currentTesting == providerOverride) &&
                currentSlot == slotKeyOverride
            if (sameTarget) {
                return
            }
        }

        val snap = settings.value
        val providerType = providerOverride ?: snap.ttsProvider
        val cleanedOverride = voiceOverride?.trim().orEmpty()
        if (slotKeyOverride != null && cleanedOverride.isEmpty()) {
            showMessage("Select or paste a voice for this character first.")
            return
        }
        val chosenVoice = cleanedOverride.ifEmpty {
            when (providerType) {
                TtsProviderType.ELEVEN_LABS -> snap.effectiveVoiceId
                TtsProviderType.EDGE_VOICE -> snap.effectiveEdgePrimaryVoice
                TtsProviderType.PHONE_VOICE -> snap.effectivePhonePrimaryVoice
            }
        }
        val speed = speedOverride ?: snap.narrationSpeed

        voiceTestJob = viewModelScope.launch {
            _testingVoiceProvider.value = providerType
            _testingVoiceSlotId.value = slotKeyOverride
            val tempDir = File(appContext.cacheDir, "twis_voice_test_${System.currentTimeMillis()}").apply {
                mkdirs()
            }
            try {
                val pcm = withContext(Dispatchers.IO) {
                    val ttsProvider: TtsProvider = when (providerType) {
                        TtsProviderType.ELEVEN_LABS -> ElevenLabsTtsProvider(
                            client = elevenLabsClient,
                            keyPoolProvider = { settingsStore.getSnapshot().elevenLabsKeys },
                            ttsBaseUrl = snap.effectiveTtsBaseUrl,
                            ttsModelId = snap.effectiveTtsModelId,
                            onKeyStatusUpdate = { updated -> settingsStore.updateElevenLabsKeyEntry(updated) }
                        )
                        TtsProviderType.EDGE_VOICE -> EdgeTtsClient()
                        TtsProviderType.PHONE_VOICE -> PhoneTtsProvider(appContext)
                    }
                    val out = ttsProvider.synthesize(
                        TtsSynthesisRequest(
                            sceneText = EdgeTtsConstants.SAMPLE_TEST_SENTENCE,
                            speaker = "narrator",
                            speed = speed,
                            voice = chosenVoice,
                            tempDir = tempDir,
                            pronunciationDictionary = snap.pronunciationDictionary
                        )
                    )
                    val rawPcm = out.decodedPcm44100Mono ?: AudioPcmStitcher.decodeAudioBytesToPcm44100Mono(
                        audioBytes = out.audioBytes,
                        isWav = out.isWav,
                        tempCacheDir = tempDir
                    )
                    if (abs(snap.effectiveVoicePitchSemitones) > 0.01f && rawPcm.size >= 128) {
                        SonicPitchShifter.shiftPitchPcm16Mono(
                            pcm16Bytes = rawPcm,
                            sampleRate = AudioPcmStitcher.TARGET_SAMPLE_RATE,
                            semitones = snap.effectiveVoicePitchSemitones
                        )
                    } else {
                        rawPcm
                    }
                }

                if (pcm.isEmpty()) {
                    showMessage("Test voice returned empty audio.")
                    return@launch
                }

                withContext(Dispatchers.IO) {
                    playPcm44100Mono(pcm)
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                showMessage("${providerType.displayName} test failed: ${e.message ?: "Unknown error"}")
            } finally {
                runCatching { tempDir.deleteRecursively() }
                if (_testingVoiceProvider.value == providerType && _testingVoiceSlotId.value == slotKeyOverride) {
                    _testingVoiceProvider.value = null
                    _testingVoiceSlotId.value = null
                }
            }
        }
    }

    private suspend fun playPcm44100Mono(pcm: ByteArray) {
        val sampleRate = AudioPcmStitcher.TARGET_SAMPLE_RATE
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)
        val bufferSize = maxOf(minBuf, pcm.size)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()

        activeTestTrack = track
        try {
            track.write(pcm, 0, pcm.size)
            track.play()
            val durationMs = ((pcm.size / 2.0 / sampleRate.toDouble()) * 1000.0).toLong() + 180L
            delay(durationMs.coerceAtLeast(300L))
        } finally {
            runCatching {
                track.pause()
                track.flush()
                track.release()
            }
            if (activeTestTrack === track) {
                activeTestTrack = null
            }
        }
    }

    fun dismissFallbackPrompt() {
        PipelineProgressBus.update { cur ->
            cur.copy(fallbackPrompt = null)
        }
    }

    fun retryWithAlternativeProvider(
        prompt: TtsFallbackPrompt,
        chosenProvider: TtsProviderType
    ) {
        PipelineProgressBus.update { cur ->
            cur.copy(
                fallbackPrompt = null,
                step = PipelineStep.IDLE,
                errorMessage = null,
                statusMessage = "Switching whole video to ${chosenProvider.displayName}..."
            )
        }
        viewModelScope.launch {
            val items = VideoGenerationService.deserializeBatchItemsFromJson(prompt.batchItemsJson)
                .map { it.copy(ttsProviderOverride = chosenProvider) }
            if (items.isEmpty()) {
                showMessage("Unable to restart render queue.")
                return@launch
            }
            val queueFile = writeBatchQueueFile(items)
            val intent = Intent(appContext, VideoGenerationService::class.java).apply {
                action = VideoGenerationService.ACTION_START
                putExtra(VideoGenerationService.EXTRA_BATCH_QUEUE_FILE, queueFile.absolutePath)
            }
            ContextCompat.startForegroundService(appContext, intent)
        }
    }

    fun setSafe3dMode(mode: Safe3dMode) {
        viewModelScope.launch {
            settingsStore.setSafe3dMode(mode)
        }
    }

    fun run3dDoctor(tierOverride: Safe3dTier? = null) {
        if (_isRunning3dDoctor.value) return
        viewModelScope.launch {
            _isRunning3dDoctor.value = true
            _doctor3dLiveStatus.value = "Starting 3D Doctor..."
            try {
                val report = Doctor3dRunner.runDoctor(
                    context = appContext,
                    requestedTier = tierOverride,
                    onStatus = { status -> _doctor3dLiveStatus.value = status }
                )
                settingsStore.saveDoctor3dReport(report)
                _doctor3dLiveStatus.value = report.summaryMessage
                showMessage(report.summaryMessage)
            } catch (e: Exception) {
                val msg = "3D Doctor error: ${e.message ?: "Unknown error"}"
                _doctor3dLiveStatus.value = msg
                showMessage(msg)
            } finally {
                _isRunning3dDoctor.value = false
            }
        }
    }

    fun inspectStatic3dHtml(scriptText: String): Html3dStaticCheckReport {
        val dir = runCatching { glbRepo.assetsDir() }.getOrNull()
        return Safe3dSupport.runStatic3dHtmlChecks(scriptText, tfAssetsDir = dir)
    }

    fun refreshGlbModels() {
        viewModelScope.launch {
            _glbModels.value = withContext(Dispatchers.IO) {
                runCatching { glbRepo.listModels() }.getOrElse { emptyList() }
            }
        }
    }

    fun importGlbModel(uri: Uri) {
        if (_isImportingGlb.value) return
        viewModelScope.launch {
            _isImportingGlb.value = true
            try {
                val result = withContext(Dispatchers.IO) {
                    glbRepo.importGlbFromUri(uri)
                }
                result.onSuccess { asset ->
                    _glbModels.value = withContext(Dispatchers.IO) { glbRepo.listModels() }
                    showMessage("Imported ${asset.fileName} (${com.example.render.GlbBinaryParser.formatBytes(asset.fileSizeBytes)})")
                }.onFailure { err ->
                    showMessage(err.message ?: "Failed to import .glb model")
                }
            } finally {
                _isImportingGlb.value = false
            }
        }
    }

    fun deleteGlbModel(fileName: String) {
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) {
                runCatching { glbRepo.deleteModel(fileName) }.getOrDefault(false)
            }
            if (deleted) {
                _glbModels.value = withContext(Dispatchers.IO) { glbRepo.listModels() }
                showMessage("Deleted $fileName")
            } else {
                showMessage("Could not delete $fileName")
            }
        }
    }

    fun dismissSafe3dFallbackPrompt() {
        PipelineProgressBus.update { cur ->
            cur.copy(safe3dFallbackPrompt = null)
        }
    }

    fun retryWithSafe3dTier(prompt: Safe3dFallbackPrompt) {
        PipelineProgressBus.update { cur ->
            cur.copy(
                safe3dFallbackPrompt = null,
                step = PipelineStep.IDLE,
                errorMessage = null,
                statusMessage = "Retrying in Safe 3D mode (${prompt.suggestedTier.shortLabel})..."
            )
        }
        viewModelScope.launch {
            settingsStore.setRememberedDevice3dTier(prompt.suggestedTier)
            val items = VideoGenerationService.deserializeBatchItemsFromJson(prompt.batchItemsJson)
                .map { it.copy(safe3dTierOverride = prompt.suggestedTier) }
            if (items.isEmpty()) {
                showMessage("Unable to restart render queue.")
                return@launch
            }
            val queueFile = writeBatchQueueFile(items)
            val intent = Intent(appContext, VideoGenerationService::class.java).apply {
                action = VideoGenerationService.ACTION_START
                putExtra(VideoGenerationService.EXTRA_BATCH_QUEUE_FILE, queueFile.absolutePath)
            }
            ContextCompat.startForegroundService(appContext, intent)
        }
    }

    fun saveTtsSettings(
        ttsBaseUrl: String = settings.value.effectiveTtsBaseUrl,
        ttsModelId: String = settings.value.effectiveTtsModelId,
        selectedVoiceId: String = settings.value.effectiveVoiceId,
        secondaryVoiceId: String = settings.value.effectiveSecondaryVoiceId,
        narrationSpeed: Float = settings.value.narrationSpeed
    ) {
        viewModelScope.launch {
            settingsStore.saveTtsSettings(
                ttsBaseUrl = ElevenLabsClient.cleanTtsBaseUrl(ttsBaseUrl),
                ttsModelId = ElevenLabsClient.cleanCredential(ttsModelId),
                selectedVoiceId = ElevenLabsClient.cleanCredential(selectedVoiceId),
                secondaryVoiceId = ElevenLabsClient.cleanCredential(secondaryVoiceId),
                narrationSpeed = narrationSpeed
            )
            showMessage("Audio & voice settings saved")
        }
    }

    fun setFreesoundApiKey(apiKey: String) {
        viewModelScope.launch {
            settingsStore.setFreesoundApiKey(apiKey)
        }
    }

    fun refreshSfxCacheStats() {
        viewModelScope.launch {
            _sfxCacheStats.value = withContext(Dispatchers.IO) {
                runCatching { sfxRepo.getCacheStats() }.getOrElse { SfxCacheStats(0, 0L) }
            }
        }
    }

    fun clearSfxCache() {
        viewModelScope.launch {
            val cleared = withContext(Dispatchers.IO) {
                runCatching { sfxRepo.clearCache() }.getOrDefault(0)
            }
            _sfxCacheStats.value = withContext(Dispatchers.IO) {
                runCatching { sfxRepo.getCacheStats() }.getOrElse { SfxCacheStats(0, 0L) }
            }
            if (cleared > 0) {
                showMessage("Cleared $cleared cached SFX file(s)")
            } else {
                showMessage("SFX cache is already empty")
            }
        }
    }

    fun setPexelsApiKey(apiKey: String) {
        viewModelScope.launch {
            settingsStore.setPexelsApiKey(apiKey)
        }
    }

    fun refreshImageCacheStats() {
        viewModelScope.launch {
            _imageCacheStats.value = withContext(Dispatchers.IO) {
                runCatching { imageRepo.getCacheStats() }.getOrElse { ImageCacheStats(0, 0L) }
            }
        }
    }

    fun clearImageCache() {
        viewModelScope.launch {
            val cleared = withContext(Dispatchers.IO) {
                runCatching { imageRepo.clearCache() }.getOrDefault(0)
            }
            _imageCacheStats.value = withContext(Dispatchers.IO) {
                runCatching { imageRepo.getCacheStats() }.getOrElse { ImageCacheStats(0, 0L) }
            }
            if (cleared > 0) {
                showMessage("Cleared $cleared cached image(s)")
            } else {
                showMessage("Image cache is already empty")
            }
        }
    }

    private fun detectMediaType(uri: Uri, displayName: String): SceneMediaType {
        val mime = runCatching { appContext.contentResolver.getType(uri) }.getOrNull().orEmpty().lowercase()
        if (mime.startsWith("image/")) return SceneMediaType.IMAGE
        if (mime.startsWith("video/")) return SceneMediaType.VIDEO
        val ext = displayName.substringAfterLast('.', "").lowercase()
        return if (ext in setOf("jpg", "jpeg", "png", "webp", "bmp", "heic", "heif")) {
            SceneMediaType.IMAGE
        } else {
            SceneMediaType.VIDEO
        }
    }

    private fun sceneMediaDir(): File = File(appContext.filesDir, "scene_media").apply { mkdirs() }

    private fun copyUriToSceneMediaFile(
        sceneId: Int,
        uri: Uri,
        displayName: String,
        mediaType: SceneMediaType
    ): File? = runCatching {
        val rawExt = displayName.substringAfterLast('.', "").lowercase().replace(Regex("[^a-z0-9]"), "")
        val ext = rawExt.ifBlank { if (mediaType == SceneMediaType.IMAGE) "jpg" else "mp4" }
        val outFile = File(sceneMediaDir(), "scene_${sceneId}_${System.nanoTime()}.$ext")
        appContext.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(outFile).use { out ->
                val buf = ByteArray(16 * 1024)
                var total = 0L
                val maxBytes = 512L * 1024L * 1024L
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) error("Media file exceeds 512 MB limit")
                    out.write(buf, 0, read)
                }
            }
        } ?: return null
        outFile
    }.getOrNull()

    private fun persistPickedMediaUri(
        sceneId: Int,
        uri: Uri,
        displayName: String,
        mediaType: SceneMediaType
    ): String {
        val persisted = runCatching {
            appContext.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            true
        }.getOrDefault(false)
        if (persisted && mediaType == SceneMediaType.VIDEO) {
            return uri.toString()
        }
        val copied = copyUriToSceneMediaFile(sceneId, uri, displayName, mediaType)
        return if (copied != null) Uri.fromFile(copied).toString() else uri.toString()
    }

    private fun cleanupManagedMediaFile(uriString: String) {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return
        val uriPath = uri.path
        if (uri.scheme == "file" && !uriPath.isNullOrBlank()) {
            val f = File(uriPath)
            val root = runCatching { sceneMediaDir().canonicalPath }.getOrNull()
            val target = runCatching { f.canonicalPath }.getOrNull()
            if (root != null && target != null && target.startsWith(root)) {
                runCatching { f.delete() }
            }
        }
    }

    fun attachSceneVideoClip(sceneId: Int, uri: Uri) {
        attachSceneMediaClip(sceneId, uri)
    }

    fun attachSceneMediaClip(sceneId: Int, uri: Uri) {
        if (sceneId <= 0) return
        viewModelScope.launch {
            _extractingSceneVideoId.value = sceneId
            try {
                val previous = settings.value.sceneVideoClips.firstOrNull { it.sceneId == sceneId }
                val attachment = withContext(Dispatchers.IO) {
                    val rawName = queryDisplayName(uri, fallback = "scene_$sceneId")
                    val mediaType = detectMediaType(uri, rawName)
                    val displayName = if (rawName.contains('.')) {
                        rawName
                    } else if (mediaType == SceneMediaType.IMAGE) {
                        "$rawName.jpg"
                    } else {
                        "$rawName.mp4"
                    }
                    val storedUri = persistPickedMediaUri(sceneId, uri, displayName, mediaType)
                    SceneVideoAttachment(
                        sceneId = sceneId,
                        uriString = storedUri,
                        displayName = displayName,
                        mediaType = mediaType
                    )
                }
                if (previous != null && previous.uriString != attachment.uriString) {
                    withContext(Dispatchers.IO) { cleanupManagedMediaFile(previous.uriString) }
                }
                settingsStore.upsertSceneVideoClip(attachment)

                if (attachment.mediaType == SceneMediaType.IMAGE) {
                    val imgRes = withContext(Dispatchers.IO) {
                        imageRepo.resolveLocalImage(attachment.uriString)
                    }
                    _imageCacheStats.value = withContext(Dispatchers.IO) {
                        runCatching { imageRepo.getCacheStats() }.getOrElse { ImageCacheStats(0, 0L) }
                    }
                    if (imgRes.file != null) {
                        showMessage("Attached photo '${attachment.displayName}' to Scene $sceneId")
                    } else {
                        showMessage("Attached photo '${attachment.displayName}' to Scene $sceneId (${imgRes.errorMessage ?: "ready"})")
                    }
                } else {
                    val resolved = withContext(Dispatchers.IO) {
                        videoClipRepo.resolveVideoClip(
                            request = SceneVideoRequest(
                                sceneId = sceneId,
                                localUriString = attachment.uriString
                            ),
                            pexelsApiKey = settings.value.effectivePexelsApiKey
                        )
                    }
                    _videoCacheStats.value = withContext(Dispatchers.IO) {
                        runCatching { videoClipRepo.getCacheStats() }.getOrElse { VideoCacheStats(0, 0, 0L) }
                    }
                    if (resolved.frameUrls.isNotEmpty()) {
                        showMessage("Attached video '${attachment.displayName}' to Scene $sceneId (${resolved.frameUrls.size} frames @ 12fps)")
                    } else {
                        showMessage("Attached video '${attachment.displayName}' to Scene $sceneId")
                    }
                }
            } finally {
                _extractingSceneVideoId.value = null
            }
        }
    }

    fun attachMultipleSceneMedia(uris: List<Uri>, startSceneId: Int = 1) {
        if (uris.isEmpty()) return
        val baseId = startSceneId.coerceAtLeast(1)
        viewModelScope.launch {
            _extractingSceneVideoId.value = baseId
            try {
                val existingById = settings.value.sceneVideoClips.associateBy { it.sceneId }
                val attachments = withContext(Dispatchers.IO) {
                    uris.mapIndexedNotNull { idx, uri ->
                        val sid = baseId + idx
                        val rawName = queryDisplayName(uri, fallback = "scene_$sid")
                        val mediaType = detectMediaType(uri, rawName)
                        val displayName = if (rawName.contains('.')) {
                            rawName
                        } else if (mediaType == SceneMediaType.IMAGE) {
                            "$rawName.jpg"
                        } else {
                            "$rawName.mp4"
                        }
                        val storedUri = persistPickedMediaUri(sid, uri, displayName, mediaType)
                        existingById[sid]?.let { prev ->
                            if (prev.uriString != storedUri) cleanupManagedMediaFile(prev.uriString)
                        }
                        SceneVideoAttachment(
                            sceneId = sid,
                            uriString = storedUri,
                            displayName = displayName,
                            mediaType = mediaType
                        )
                    }
                }
                if (attachments.isEmpty()) return@launch
                settingsStore.upsertSceneVideoClips(attachments)

                withContext(Dispatchers.IO) {
                    attachments.forEach { item ->
                        _extractingSceneVideoId.value = item.sceneId
                        if (item.mediaType == SceneMediaType.IMAGE) {
                            runCatching { imageRepo.resolveLocalImage(item.uriString) }
                        } else {
                            runCatching {
                                videoClipRepo.resolveVideoClip(
                                    request = SceneVideoRequest(
                                        sceneId = item.sceneId,
                                        localUriString = item.uriString
                                    ),
                                    pexelsApiKey = settings.value.effectivePexelsApiKey
                                )
                            }
                        }
                    }
                }
                _imageCacheStats.value = withContext(Dispatchers.IO) {
                    runCatching { imageRepo.getCacheStats() }.getOrElse { ImageCacheStats(0, 0L) }
                }
                _videoCacheStats.value = withContext(Dispatchers.IO) {
                    runCatching { videoClipRepo.getCacheStats() }.getOrElse { VideoCacheStats(0, 0, 0L) }
                }
                val videoCount = attachments.count { it.mediaType == SceneMediaType.VIDEO }
                val photoCount = attachments.count { it.mediaType == SceneMediaType.IMAGE }
                showMessage("Attached $videoCount video(s) & $photoCount photo(s) from Scene $baseId")
            } finally {
                _extractingSceneVideoId.value = null
            }
        }
    }

    fun refreshMediaVault() {
        viewModelScope.launch {
            _mediaVaultEntries.value = withContext(Dispatchers.IO) {
                runCatching { mediaVaultRepo.listEntries() }.getOrElse { emptyList() }
            }
        }
    }

    fun importBulkMediaToVault(uris: List<Uri>) {
        if (uris.isEmpty() || _isImportingVaultMedia.value) return
        viewModelScope.launch {
            _isImportingVaultMedia.value = true
            try {
                var addedCount = 0
                var replacedCount = 0
                val failedNames = mutableListOf<String>()
                withContext(Dispatchers.IO) {
                    uris.forEach { uri ->
                        runCatching {
                            val imported = mediaVaultRepo.importFromUri(uri)
                            if (imported.replacedExisting) {
                                replacedCount++
                            } else {
                                addedCount++
                            }
                            // Invalidate any stale transcoded photo/video frame caches keyed by localUriString
                            if (imported.mediaType == SceneMediaType.IMAGE) {
                                imageRepo.invalidateLocalUriCache(imported.entry.localUriString)
                            } else {
                                videoClipRepo.invalidateLocalUriCache(imported.entry.localUriString)
                            }
                        }.onFailure { err ->
                            val fallbackName = queryDisplayName(uri, fallback = "media")
                            failedNames.add(fallbackName)
                            DiagnosticLogBuffer.record(
                                step = "VAULT",
                                message = "Vault import failed for '$fallbackName': ${err.message ?: err.javaClass.simpleName}",
                                isError = true
                            )
                        }
                    }
                }
                _mediaVaultEntries.value = withContext(Dispatchers.IO) {
                    runCatching { mediaVaultRepo.listEntries() }.getOrElse { emptyList() }
                }
                val summary = buildString {
                    append("Media Vault: added $addedCount")
                    if (replacedCount > 0) append(", replaced $replacedCount")
                    if (failedNames.isNotEmpty()) append(", failed ${failedNames.size}")
                    append(" (exact filenames kept)")
                }
                showMessage(summary)
            } finally {
                _isImportingVaultMedia.value = false
            }
        }
    }

    fun deleteVaultMediaFile(fileName: String) {
        if (fileName.isBlank()) return
        viewModelScope.launch {
            val removedEntry = withContext(Dispatchers.IO) {
                val entry = mediaVaultRepo.findEntryByName(fileName)
                val deleted = mediaVaultRepo.deleteEntry(fileName)
                if (deleted && entry != null) {
                    if (entry.mediaType == SceneMediaType.IMAGE) {
                        imageRepo.invalidateLocalUriCache(entry.localUriString)
                    } else {
                        videoClipRepo.invalidateLocalUriCache(entry.localUriString)
                    }
                    entry
                } else {
                    null
                }
            }
            _mediaVaultEntries.value = withContext(Dispatchers.IO) {
                runCatching { mediaVaultRepo.listEntries() }.getOrElse { emptyList() }
            }
            if (removedEntry != null) {
                showMessage("Deleted '${removedEntry.fileName}' from Media Vault")
            }
        }
    }

    fun clearMediaVault() {
        viewModelScope.launch {
            val removed = withContext(Dispatchers.IO) {
                val current = mediaVaultRepo.listEntries()
                val cleared = mediaVaultRepo.clearAll()
                current.forEach { entry ->
                    if (entry.mediaType == SceneMediaType.IMAGE) {
                        imageRepo.invalidateLocalUriCache(entry.localUriString)
                    } else {
                        videoClipRepo.invalidateLocalUriCache(entry.localUriString)
                    }
                }
                cleared
            }
            _mediaVaultEntries.value = emptyList()
            showMessage(
                if (removed > 0) "Cleared $removed file(s) from Media Vault"
                else "Media Vault is already empty"
            )
        }
    }

    fun removeSceneVideoClip(sceneId: Int) {
        viewModelScope.launch {
            val removed = settings.value.sceneVideoClips.firstOrNull { it.sceneId == sceneId }
            settingsStore.removeSceneVideoClip(sceneId)
            if (removed != null) {
                withContext(Dispatchers.IO) { cleanupManagedMediaFile(removed.uriString) }
            }
            showMessage("Removed media from Scene $sceneId")
        }
    }

    fun clearSceneVideoClips() {
        viewModelScope.launch {
            val current = settings.value.sceneVideoClips
            settingsStore.clearSceneVideoClips()
            withContext(Dispatchers.IO) {
                current.forEach { cleanupManagedMediaFile(it.uriString) }
            }
            showMessage("Cleared all attached scene videos & photos")
        }
    }

    fun refreshVideoCacheStats() {
        viewModelScope.launch {
            _videoCacheStats.value = withContext(Dispatchers.IO) {
                runCatching { videoClipRepo.getCacheStats() }.getOrElse { VideoCacheStats(0, 0, 0L) }
            }
        }
    }

    fun clearVideoCache() {
        viewModelScope.launch {
            val cleared = withContext(Dispatchers.IO) {
                runCatching { videoClipRepo.clearCache() }.getOrDefault(0)
            }
            _videoCacheStats.value = withContext(Dispatchers.IO) {
                runCatching { videoClipRepo.getCacheStats() }.getOrElse { VideoCacheStats(0, 0, 0L) }
            }
            if (cleared > 0) {
                showMessage("Cleared $cleared cached video clip(s)")
            } else {
                showMessage("Video clip cache is already empty")
            }
        }
    }

    fun setSceneTransitionSwooshEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setSceneTransitionSwooshEnabled(enabled)
        }
    }

    fun setDarkAmbienceBedEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setDarkAmbienceBedEnabled(enabled)
        }
    }

    fun setVoicePitchSemitones(semitones: Float) {
        viewModelScope.launch {
            settingsStore.setVoicePitchSemitones(semitones)
        }
    }

    fun applyHorrorDocuNoirPreset() {
        viewModelScope.launch {
            settingsStore.applyAudioMasteringPreset(
                voicePitchSemitones = AudioMasteringPresets.HORROR_DOCU_NOIR_PITCH_SEMITONES,
                sceneTransitionSwooshEnabled = AudioMasteringPresets.HORROR_DOCU_NOIR_SWOOSH_ENABLED,
                darkAmbienceBedEnabled = AudioMasteringPresets.HORROR_DOCU_NOIR_DARK_AMBIENCE_ENABLED,
                bgmSourceMode = BgmSourceMode.DARK_HORROR_DRONE
            )
            showMessage("Applied Horror / Docu Noir preset (-0.85 st, Dark Horror Drone)")
        }
    }

    fun applyExplainerOtherPreset() {
        viewModelScope.launch {
            settingsStore.applyAudioMasteringPreset(
                voicePitchSemitones = AudioMasteringPresets.EXPLAINER_OTHER_PITCH_SEMITONES,
                sceneTransitionSwooshEnabled = AudioMasteringPresets.EXPLAINER_OTHER_SWOOSH_ENABLED,
                darkAmbienceBedEnabled = AudioMasteringPresets.EXPLAINER_OTHER_DARK_AMBIENCE_ENABLED,
                bgmSourceMode = BgmSourceMode.AMBIENT_LOFI_SYNTH
            )
            showMessage("Applied Explainer / Other Niche preset (0.00 st, Ambient Lo-Fi Synth)")
        }
    }

    fun clearMessage() {
        _uiMessage.value = null
    }

    private fun showMessage(msg: String) {
        _uiMessage.value = msg
    }

    override fun onCleared() {
        stopVoiceTest()
        previewBackdropCache.values.forEach { bmp ->
            runCatching { if (!bmp.isRecycled) bmp.recycle() }
        }
        previewBackdropCache.clear()
        super.onCleared()
    }
}
