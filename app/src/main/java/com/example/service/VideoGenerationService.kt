package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.data.SettingsDataStore
import com.example.data.VideoGalleryRepository
import com.example.llm.DirectStoryboardParser
import com.example.model.ActorRole
import com.example.model.AnimationStyle
import com.example.model.CaptionStylePreset
import com.example.model.GenerationProgress
import com.example.model.PipelineStep
import com.example.model.DEFAULT_SECONDARY_SPEAKERS
import com.example.model.ProductionMode
import com.example.model.ScriptSourceMode
import com.example.model.StoryNiche
import com.example.model.TimelineScene
import com.example.model.TtsFallbackPrompt
import com.example.model.TtsProviderType
import com.example.model.VideoAspectRatio
import com.example.model.WordTiming
import com.example.net.NetworkPreflightHelper
import com.example.render.CharacterSpriteProcessor
import com.example.render.DeterministicVideoExporter
import com.example.render.ExternalClipFrameSource
import com.example.render.RenderHealthUtils
import com.example.render.StudioRendererBridge
import com.example.render.WebViewFrameRenderer
import com.example.render.WebViewFrameTimeoutException
import com.example.render.WebViewJsException
import com.example.render.WebViewRenderProcessGoneException
import com.example.tts.AudioPcmStitcher
import com.example.tts.EdgeTtsClient
import com.example.tts.ElevenLabsClient
import com.example.tts.ElevenLabsTtsProvider
import com.example.tts.PhoneTtsProvider
import com.example.tts.StitchedAudioTimeline
import com.example.tts.TtsProvider
import com.example.tts.TtsSynthesisRequest
import com.example.tts.TtsTextUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil

data class RenderBatchItem(
    val topic: String,
    val style: AnimationStyle,
    val durationSec: Int,
    val voiceIdOverride: String,
    val productionMode: ProductionMode,
    val importedClipUris: List<Uri>,
    val scriptSourceModeOverride: ScriptSourceMode?,
    val directScriptOverride: String,
    val voiceIdCatOverride: String = "",
    val aspectRatio: VideoAspectRatio = VideoAspectRatio.PORTRAIT_9_16,
    val niche: StoryNiche = StoryNiche.SA_BAYANG_ITO,
    val ttsProviderOverride: TtsProviderType? = null,
    val videoBitrateOverride: Int? = null,
    val captionStyleOverride: CaptionStylePreset? = null
)

class VideoGenerationService : Service() {

    companion object {
        const val ACTION_START = "com.example.action.START_GENERATION"
        const val ACTION_ENQUEUE = "com.example.action.ENQUEUE_GENERATION"
        const val ACTION_RESUME = "com.example.action.RESUME_GENERATION"
        const val ACTION_CANCEL = "com.example.action.CANCEL_GENERATION"
        const val EXTRA_TOPIC = "extra_topic"
        const val EXTRA_STYLE = "extra_style"
        const val EXTRA_DURATION_SEC = "extra_duration_sec"
        const val EXTRA_VOICE_ID = "extra_voice_id"
        const val EXTRA_SECONDARY_VOICE_ID = "extra_secondary_voice_id"
        const val EXTRA_ASPECT_RATIO = "extra_aspect_ratio"
        const val EXTRA_NICHE = "extra_niche"
        const val EXTRA_PRODUCTION_MODE = "extra_production_mode"
        const val EXTRA_IMPORTED_CLIP_URIS = "extra_imported_clip_uris"
        const val EXTRA_SCRIPT_SOURCE_MODE = "extra_script_source_mode"
        const val EXTRA_DIRECT_SCRIPT = "extra_direct_script"
        const val EXTRA_BATCH_QUEUE_FILE = "extra_batch_queue_file"
        const val EXTRA_TTS_PROVIDER_OVERRIDE = "extra_tts_provider_override"
        const val MAX_BATCH_QUEUE_SIZE = 5

        private const val CHANNEL_ID = "toonforge_render_channel"
        private const val NOTIFICATION_ID = 4201

        @JvmOverloads
        fun resolveSceneVoiceId(
            speaker: String?,
            voiceIdRat: String,
            voiceIdCat: String,
            secondarySpeakers: Collection<String> = DEFAULT_SECONDARY_SPEAKERS
        ): String = TtsTextUtils.resolveVoiceForSpeaker(
            speaker = speaker,
            primaryVoice = voiceIdRat,
            secondaryVoice = voiceIdCat,
            secondarySpeakers = secondarySpeakers
        )

        fun serializeBatchItemsToJson(items: List<RenderBatchItem>): String {
            val arr = JSONArray()
            items.take(MAX_BATCH_QUEUE_SIZE).forEach { item ->
                arr.put(
                    JSONObject().apply {
                        put("topic", item.topic)
                        put("style", item.style.name)
                        put("duration_sec", item.durationSec)
                        put("voice_id", item.voiceIdOverride)
                        put("voice_id_cat", item.voiceIdCatOverride)
                        put("aspect_ratio", item.aspectRatio.name)
                        put("niche", item.niche.nicheKey)
                        put("production_mode", item.productionMode.name)
                        put("script_source_mode", item.scriptSourceModeOverride?.name.orEmpty())
                        put("direct_script", item.directScriptOverride)
                        put("clip_uris", JSONArray(item.importedClipUris.map { it.toString() }))
                        if (item.ttsProviderOverride != null) {
                            put("tts_provider_override", item.ttsProviderOverride.storageKey)
                        }
                        if (item.videoBitrateOverride != null) {
                            put("video_bitrate_override", item.videoBitrateOverride)
                        }
                        if (item.captionStyleOverride != null) {
                            put("caption_style_override", item.captionStyleOverride.storageKey)
                        }
                    }
                )
            }
            return arr.toString()
        }

        fun deserializeBatchItemsFromJson(rawJson: String): List<RenderBatchItem> {
            return runCatching {
                val arr = JSONArray(rawJson)
                buildList {
                    for (i in 0 until minOf(MAX_BATCH_QUEUE_SIZE, arr.length())) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val rawClips = obj.optJSONArray("clip_uris")
                        val clips = buildList {
                            if (rawClips != null) {
                                for (k in 0 until rawClips.length()) {
                                    val s = rawClips.optString(k, "").trim()
                                    if (s.isNotEmpty()) {
                                        runCatching { Uri.parse(s) }.getOrNull()?.let { add(it) }
                                    }
                                }
                            }
                        }
                        val styleName = obj.optString("style", AnimationStyle.ATMOSPHERIC_2D_STORY.name)
                        val style = AnimationStyle.entries.firstOrNull { it.name == styleName }
                            ?: AnimationStyle.ATMOSPHERIC_2D_STORY
                        val modeName = obj.optString("script_source_mode", "")
                        val sourceMode = modeName.takeIf { it.isNotBlank() }?.let { ScriptSourceMode.fromRaw(it) }
                        val providerRaw = obj.optString("tts_provider_override", "").trim()
                        val providerOverride = providerRaw.takeIf { it.isNotEmpty() }?.let {
                            TtsProviderType.fromRaw(it)
                        }
                        val bitrateOverride = obj.optInt("video_bitrate_override", 0)
                            .takeIf { it > 0 }
                        val captionRaw = obj.optString("caption_style_override", "").trim()
                        val captionOverride = captionRaw.takeIf { it.isNotEmpty() }?.let {
                            CaptionStylePreset.fromRaw(it)
                        }
                        add(
                            RenderBatchItem(
                                topic = obj.optString("topic", "").trim(),
                                style = style,
                                durationSec = obj.optInt("duration_sec", 30),
                                voiceIdOverride = obj.optString("voice_id", ""),
                                productionMode = ProductionMode.fromRaw(obj.optString("production_mode", "")),
                                importedClipUris = clips,
                                scriptSourceModeOverride = sourceMode,
                                directScriptOverride = obj.optString("direct_script", ""),
                                voiceIdCatOverride = obj.optString("voice_id_cat", ""),
                                aspectRatio = VideoAspectRatio.fromRaw(obj.optString("aspect_ratio", "")),
                                niche = StoryNiche.fromRaw(obj.optString("niche", "")),
                                ttsProviderOverride = providerOverride,
                                videoBitrateOverride = bitrateOverride,
                                captionStyleOverride = captionOverride
                            )
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var activeJob: Job? = null
    private val queueLock = Any()
    private val renderQueue = ArrayDeque<RenderBatchItem>()
    private var totalBatchCount = 0
    private var completedBatchCount = 0

    @Volatile
    private var userCancelled = false
    @Volatile
    private var fgsTimedOut = false
    @Volatile
    private var latestCheckpoint: RenderCheckpoint? = null
    @Volatile
    private var pendingResumeCheckpoint: RenderCheckpoint? = null

    override fun onCreate() {
        super.onCreate()
        serviceScope.launch(Dispatchers.IO) {
            RenderHealthUtils.cleanupStaleWorkDirs(cacheDir)
        }
    }

    override fun onTimeout(startId: Int) {
        handleForegroundTimeout("Foreground service short timeout reached.")
        super.onTimeout(startId)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        handleForegroundTimeout("Android foreground service time limit reached.")
        super.onTimeout(startId, fgsType)
    }

    private fun handleForegroundTimeout(reason: String) {
        fgsTimedOut = true
        userCancelled = false
        val cpDir = RenderCheckpointManager.getCheckpointDir(applicationContext)
        val cp = latestCheckpoint?.copy(pauseReason = reason, savedAtMs = System.currentTimeMillis())
        if (cp != null) {
            runCatching { RenderCheckpointManager.saveCheckpoint(cpDir, cp) }
        }
        DiagnosticLogBuffer.record("SERVICE", "$reason (checkpoint saved)", isError = true)
        activeJob?.cancel(CancellationException(reason))
        stopForegroundCompat()
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun extractBatchItemsFromIntent(intent: Intent): List<RenderBatchItem> {
        val queueFilePath = intent.getStringExtra(EXTRA_BATCH_QUEUE_FILE).orEmpty()
        if (queueFilePath.isNotBlank()) {
            val file = File(queueFilePath)
            if (file.exists() && file.canRead()) {
                val parsed = runCatching {
                    val raw = file.readText(Charsets.UTF_8)
                    deserializeBatchItemsFromJson(raw)
                }.getOrDefault(emptyList())
                runCatching { file.delete() }
                if (parsed.isNotEmpty()) return parsed
            }
        }

        val topic = intent.getStringExtra(EXTRA_TOPIC).orEmpty().trim()
        val styleName = intent.getStringExtra(EXTRA_STYLE) ?: AnimationStyle.ATMOSPHERIC_2D_STORY.name
        val style = AnimationStyle.entries.firstOrNull { it.name == styleName }
            ?: AnimationStyle.ATMOSPHERIC_2D_STORY
        val durationSec = intent.getIntExtra(EXTRA_DURATION_SEC, 30)
        val voiceId = intent.getStringExtra(EXTRA_VOICE_ID).orEmpty()
        val voiceIdCat = intent.getStringExtra(EXTRA_SECONDARY_VOICE_ID).orEmpty()
        val aspectRatio = VideoAspectRatio.fromRaw(intent.getStringExtra(EXTRA_ASPECT_RATIO))
        val niche = StoryNiche.fromRaw(intent.getStringExtra(EXTRA_NICHE))
        val productionMode = ProductionMode.fromRaw(intent.getStringExtra(EXTRA_PRODUCTION_MODE))
        val importedClipUris = intent.getStringArrayListExtra(EXTRA_IMPORTED_CLIP_URIS)
            ?.mapNotNull { runCatching { Uri.parse(it) }.getOrNull() }
            .orEmpty()
        val scriptSourceModeOverride = intent.getStringExtra(EXTRA_SCRIPT_SOURCE_MODE)
            ?.takeIf { it.isNotBlank() }
            ?.let { ScriptSourceMode.fromRaw(it) }
        val directScriptOverride = intent.getStringExtra(EXTRA_DIRECT_SCRIPT).orEmpty()
        val ttsProviderOverride = intent.getStringExtra(EXTRA_TTS_PROVIDER_OVERRIDE)
            ?.takeIf { it.isNotBlank() }
            ?.let { TtsProviderType.fromRaw(it) }
        val effectiveTopic = topic.ifBlank {
            if (directScriptOverride.isNotBlank()) {
                DirectStoryboardParser.deriveTopicTitle(directScriptOverride)
            } else {
                ""
            }
        }
        val effectiveStyle = if (productionMode == ProductionMode.CROSS_SECTION_EXPLAINER) {
            AnimationStyle.CROSS_SECTION
        } else {
            style
        }
        if (effectiveTopic.isEmpty() && directScriptOverride.isBlank()) {
            return emptyList()
        }
        return listOf(
            RenderBatchItem(
                topic = effectiveTopic.ifBlank { "Direct Story" },
                style = effectiveStyle,
                durationSec = durationSec,
                voiceIdOverride = voiceId,
                productionMode = productionMode,
                importedClipUris = importedClipUris,
                scriptSourceModeOverride = scriptSourceModeOverride,
                directScriptOverride = directScriptOverride,
                voiceIdCatOverride = voiceIdCat,
                aspectRatio = aspectRatio,
                niche = niche,
                ttsProviderOverride = ttsProviderOverride
            )
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                userCancelled = true
                fgsTimedOut = false
                pendingResumeCheckpoint = null
                latestCheckpoint = null
                synchronized(queueLock) {
                    renderQueue.clear()
                    totalBatchCount = 0
                    completedBatchCount = 0
                }
                activeJob?.cancel(CancellationException("Kinansela ng user ang pag-render."))
                RenderCheckpointManager.clearCheckpoint(RenderCheckpointManager.getCheckpointDir(applicationContext))
                runCatching {
                    DeterministicVideoExporter.cleanupTemporaryCacheBuffers(
                        cacheDir = cacheDir,
                        activeWorkDir = null,
                        deleteBatchJsonOlderThanMs = 0L
                    )
                }
                DiagnosticLogBuffer.record("CANCEL", "Render cancelled by user.")
                PipelineProgressBus.update {
                    it.copy(
                        isRunning = false,
                        step = PipelineStep.IDLE,
                        statusMessage = "Kinansela ang pag-render.",
                        errorMessage = null,
                        queuedBatchCount = 0,
                        currentBatchIndex = 0,
                        totalBatchCount = 0,
                        canResume = false
                    )
                }
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RESUME -> {
                userCancelled = false
                fgsTimedOut = false
                val cpDir = RenderCheckpointManager.getCheckpointDir(applicationContext)
                val cp = RenderCheckpointManager.loadValidCheckpoint(cpDir)
                val item = cp?.let { deserializeBatchItemsFromJson(it.batchItemJson).firstOrNull() }
                if (cp == null || item == null) {
                    val msg = "Walang valid checkpoint na puwedeng i-resume. Mag-start ulit ng bagong render."
                    DiagnosticLogBuffer.record("RESUME", msg, isError = true)
                    PipelineProgressBus.update { cur ->
                        cur.copy(
                            step = PipelineStep.ERROR,
                            statusMessage = msg,
                            errorMessage = msg,
                            isRunning = false,
                            canResume = false
                        )
                    }
                    stopForegroundCompat()
                    stopSelf()
                    return START_NOT_STICKY
                }
                synchronized(queueLock) {
                    renderQueue.clear()
                    renderQueue.addLast(item)
                    totalBatchCount = 1
                    completedBatchCount = 0
                }
                pendingResumeCheckpoint = cp
                latestCheckpoint = cp
                DiagnosticLogBuffer.record(
                    "RESUME",
                    "Resuming '${cp.title}' from frame ${cp.lastRenderedFrameIndex + 1}/${cp.totalFrames}"
                )
                activeJob?.cancel()
                startQueueForegroundAndRun()
            }
            ACTION_ENQUEUE -> {
                val incoming = extractBatchItemsFromIntent(intent)
                if (incoming.isEmpty()) {
                    if (activeJob?.isActive != true) stopSelf()
                    return START_NOT_STICKY
                }
                val shouldStartLoop: Boolean
                val queuedSnapshot: Int
                val totalSnapshot: Int
                synchronized(queueLock) {
                    val activeOffset = if (activeJob?.isActive == true) 1 else 0
                    val availableSlots = (MAX_BATCH_QUEUE_SIZE - (renderQueue.size + activeOffset)).coerceAtLeast(0)
                    incoming.take(availableSlots).forEach { renderQueue.addLast(it) }
                    if (activeJob?.isActive == true) {
                        totalBatchCount = (completedBatchCount + activeOffset + renderQueue.size).coerceAtMost(MAX_BATCH_QUEUE_SIZE)
                    } else {
                        totalBatchCount = renderQueue.size
                        completedBatchCount = 0
                    }
                    queuedSnapshot = renderQueue.size
                    totalSnapshot = totalBatchCount
                    shouldStartLoop = activeJob?.isActive != true
                }
                PipelineProgressBus.update { cur ->
                    cur.copy(
                        queuedBatchCount = queuedSnapshot,
                        totalBatchCount = totalSnapshot
                    )
                }
                if (shouldStartLoop) {
                    userCancelled = false
                    fgsTimedOut = false
                    pendingResumeCheckpoint = null
                    startQueueForegroundAndRun()
                }
            }
            ACTION_START -> {
                val incoming = extractBatchItemsFromIntent(intent)
                if (incoming.isEmpty()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                userCancelled = false
                fgsTimedOut = false
                pendingResumeCheckpoint = null
                latestCheckpoint = null
                RenderCheckpointManager.clearCheckpoint(RenderCheckpointManager.getCheckpointDir(applicationContext))
                DiagnosticLogBuffer.clear()
                synchronized(queueLock) {
                    renderQueue.clear()
                    incoming.take(MAX_BATCH_QUEUE_SIZE).forEach { renderQueue.addLast(it) }
                    totalBatchCount = renderQueue.size
                    completedBatchCount = 0
                }
                activeJob?.cancel()
                startQueueForegroundAndRun()
            }
        }
        return START_NOT_STICKY
    }

    private fun startQueueForegroundAndRun() {
        ensureNotificationChannel()
        val initialNotif = buildNotification("Starting TWIS studio pipeline...", 5)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                initialNotif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, initialNotif)
        }

        activeJob = serviceScope.launch {
            processRenderQueue()
        }
    }

    private suspend fun processRenderQueue() {
        var lastSuccessResult: com.example.render.ExportResult? = null
        var lastFailureMessage: String? = null
        var lastCanResume = false
        var pendingFallbackPrompt: TtsFallbackPrompt? = null
        try {
            while (true) {
                val nextItem: RenderBatchItem?
                val remainingSnapshot: List<RenderBatchItem>
                val batchIdx: Int
                val batchTotal: Int
                val remainingCount: Int
                synchronized(queueLock) {
                    nextItem = renderQueue.removeFirstOrNull()
                    remainingSnapshot = renderQueue.toList()
                    remainingCount = remainingSnapshot.size
                    batchIdx = completedBatchCount + 1
                    batchTotal = maxOf(totalBatchCount, completedBatchCount + (if (nextItem != null) 1 else 0) + remainingCount)
                    totalBatchCount = batchTotal
                }
                if (nextItem == null) break

                val resumeCp = pendingResumeCheckpoint
                pendingResumeCheckpoint = null

                PipelineProgressBus.update { cur ->
                    cur.copy(
                        isRunning = true,
                        currentBatchIndex = batchIdx,
                        totalBatchCount = batchTotal,
                        queuedBatchCount = remainingCount,
                        completedBatchCount = completedBatchCount,
                        fallbackPrompt = null,
                        canResume = false,
                        warnings = if (resumeCp != null) cur.warnings else emptyList()
                    )
                }

                val itemOutcome = runPipeline(
                    topic = nextItem.topic.ifBlank { "Direct Story" },
                    style = nextItem.style,
                    durationSec = nextItem.durationSec,
                    voiceIdOverride = nextItem.voiceIdOverride,
                    voiceIdCatOverride = nextItem.voiceIdCatOverride,
                    aspectRatio = nextItem.aspectRatio,
                    niche = nextItem.niche,
                    productionMode = nextItem.productionMode,
                    importedClipUris = nextItem.importedClipUris,
                    scriptSourceModeOverride = nextItem.scriptSourceModeOverride,
                    directScriptOverride = nextItem.directScriptOverride,
                    ttsProviderOverride = nextItem.ttsProviderOverride,
                    batchItemForRetry = nextItem,
                    remainingBatchItems = remainingSnapshot,
                    batchIndex = batchIdx,
                    batchTotal = batchTotal,
                    resumeCheckpoint = resumeCp
                )

                if (itemOutcome.exportResult != null) {
                    lastSuccessResult = itemOutcome.exportResult
                    lastCanResume = false
                    synchronized(queueLock) {
                        completedBatchCount++
                    }
                    val doneNow = completedBatchCount
                    val remNow = synchronized(queueLock) { renderQueue.size }
                    PipelineProgressBus.update { cur ->
                        cur.copy(
                            completedBatchCount = doneNow,
                            queuedBatchCount = remNow,
                            outputVideoUri = itemOutcome.exportResult.mediaStoreUri,
                            outputDisplayName = itemOutcome.exportResult.displayName,
                            canResume = false
                        )
                    }
                } else {
                    lastFailureMessage = itemOutcome.errorMessage
                    lastCanResume = itemOutcome.canResume
                    if (itemOutcome.fallbackPrompt != null) {
                        pendingFallbackPrompt = itemOutcome.fallbackPrompt
                        synchronized(queueLock) {
                            renderQueue.clear()
                        }
                        break
                    }
                }
            }

            val totalDone = completedBatchCount
            val finalTotal = totalBatchCount.coerceAtLeast(totalDone)
            if (pendingFallbackPrompt != null) {
                val errMsg = lastFailureMessage ?: "Voice synthesis failed"
                PipelineProgressBus.update { cur ->
                    cur.copy(
                        step = PipelineStep.ERROR,
                        statusMessage = errMsg,
                        errorMessage = errMsg,
                        isRunning = false,
                        queuedBatchCount = 0,
                        fallbackPrompt = pendingFallbackPrompt,
                        canResume = lastCanResume
                    )
                }
                updateNotification(errMsg, 0)
            } else if (lastSuccessResult != null) {
                val finalMsg = if (finalTotal > 1) {
                    "Batch finished: $totalDone/$finalTotal video(s) saved to Movies/ToonForgeTagalog!"
                } else {
                    "Saved ${lastSuccessResult.displayName} to Movies/ToonForgeTagalog!"
                }
                DiagnosticLogBuffer.record("COMPLETED", finalMsg)
                PipelineProgressBus.update { cur ->
                    cur.copy(
                        step = PipelineStep.COMPLETED,
                        stepProgress = 1f,
                        overallProgress = 1f,
                        statusMessage = finalMsg,
                        outputVideoUri = lastSuccessResult.mediaStoreUri,
                        outputDisplayName = lastSuccessResult.displayName,
                        errorMessage = null,
                        isRunning = false,
                        queuedBatchCount = 0,
                        currentBatchIndex = finalTotal,
                        totalBatchCount = finalTotal,
                        completedBatchCount = totalDone,
                        fallbackPrompt = null,
                        canResume = false
                    )
                }
                updateNotification(finalMsg, 100)
            } else if (lastFailureMessage != null) {
                DiagnosticLogBuffer.record("ERROR", lastFailureMessage, isError = true)
                PipelineProgressBus.update { cur ->
                    cur.copy(
                        step = PipelineStep.ERROR,
                        statusMessage = "Failed: $lastFailureMessage",
                        errorMessage = lastFailureMessage,
                        isRunning = false,
                        queuedBatchCount = 0,
                        fallbackPrompt = null,
                        canResume = lastCanResume
                    )
                }
                updateNotification("Render failed: $lastFailureMessage", 0)
            }
        } catch (ce: CancellationException) {
            if (fgsTimedOut && !userCancelled) {
                val cp = RenderCheckpointManager.loadValidCheckpoint(
                    RenderCheckpointManager.getCheckpointDir(applicationContext)
                )
                val msg = if (cp != null) {
                    "Nag-timeout ang Android background service. Na-save ang checkpoint (${cp.lastRenderedFrameIndex + 1}/${cp.totalFrames} frames) — pindutin ang Resume para ituloy."
                } else {
                    "Nag-timeout ang Android background service habang nagre-render."
                }
                PipelineProgressBus.update { cur ->
                    cur.copy(
                        step = PipelineStep.ERROR,
                        statusMessage = msg,
                        errorMessage = msg,
                        isRunning = false,
                        queuedBatchCount = 0,
                        fallbackPrompt = null,
                        canResume = (cp != null)
                    )
                }
                updateNotification(msg, 0)
            } else {
                PipelineProgressBus.update { cur ->
                    cur.copy(
                        step = PipelineStep.IDLE,
                        statusMessage = "Kinansela ang pag-render.",
                        errorMessage = null,
                        isRunning = false,
                        queuedBatchCount = 0,
                        fallbackPrompt = null,
                        canResume = false
                    )
                }
            }
            throw ce
        } finally {
            stopForegroundCompat()
            stopSelf()
        }
    }

    private data class SingleRenderOutcome(
        val exportResult: com.example.render.ExportResult? = null,
        val errorMessage: String? = null,
        val fallbackPrompt: TtsFallbackPrompt? = null,
        val canResume: Boolean = false
    )
    private suspend fun runPipeline(
        topic: String,
        style: AnimationStyle,
        durationSec: Int,
        voiceIdOverride: String,
        voiceIdCatOverride: String = "",
        aspectRatio: VideoAspectRatio = VideoAspectRatio.PORTRAIT_9_16,
        niche: StoryNiche = StoryNiche.SA_BAYANG_ITO,
        productionMode: ProductionMode,
        importedClipUris: List<Uri>,
        scriptSourceModeOverride: ScriptSourceMode?,
        directScriptOverride: String,
        ttsProviderOverride: TtsProviderType? = null,
        batchItemForRetry: RenderBatchItem? = null,
        remainingBatchItems: List<RenderBatchItem> = emptyList(),
        batchIndex: Int = 1,
        batchTotal: Int = 1,
        resumeCheckpoint: RenderCheckpoint? = null
    ): SingleRenderOutcome {
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        val wakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "ToonForge::VideoRenderWakeLock"
        ).apply { setReferenceCounted(false) }
        wakeLock.acquire(15 * 60 * 1000L) // 15-minute safety ceiling

        val tempWorkDir = File(cacheDir, "toonforge_work_${System.currentTimeMillis()}").apply {
            mkdirs()
        }
        val checkpointDir = RenderCheckpointManager.getCheckpointDir(applicationContext)
        val renderBackdrops = mutableListOf<Bitmap>()
        var customSprites: Map<ActorRole, Bitmap> = emptyMap()
        var externalClipFrameSource: ExternalClipFrameSource? = null
        var webViewFrameRenderer: WebViewFrameRenderer? = null
        var activeSceneNumber = 0
        var activeFrameTimeSec = 0.0
        var sceneStartMsList: List<Double> = emptyList()
        var sceneEndMsList: List<Double> = emptyList()

        try {
            val settingsStore = SettingsDataStore(applicationContext)
            val settings = settingsStore.getSnapshot()
            val effectiveDirectScript = directScriptOverride.ifBlank { settings.directScriptText }.trim()
            val effectiveVoiceId = ElevenLabsClient.cleanCredential(voiceIdOverride)
                .ifBlank { settings.effectiveVoiceId }
            val effectiveSecondaryVoiceId = ElevenLabsClient.cleanCredential(voiceIdCatOverride)
                .ifBlank { settings.effectiveSecondaryVoiceId }
            val activeProviderType = ttsProviderOverride ?: settings.ttsProvider
            val requestedVideoBitrate = (batchItemForRetry?.videoBitrateOverride ?: settings.videoQuality.bitrateBps)
                .coerceAtLeast(2_000_000)
            val activeCaptionStyle = batchItemForRetry?.captionStyleOverride ?: settings.captionStyle
            val videoWidth = resumeCheckpoint?.videoWidth ?: aspectRatio.width
            val videoHeight = resumeCheckpoint?.videoHeight ?: aspectRatio.height
            if (effectiveDirectScript.isBlank()) {
                val errMsg = "Walang laman ang Direct Script. Mag-paste muna ng JSON o HTML/SVG storyboard sa Studio tab."
                if (batchTotal <= 1) {
                    PipelineProgressBus.update { cur ->
                        cur.copy(
                            step = PipelineStep.ERROR,
                            statusMessage = errMsg,
                            errorMessage = errMsg,
                            isRunning = false,
                            fallbackPrompt = null
                        )
                    }
                    updateNotification("Setup required: paste storyboard script", 0)
                }
                return SingleRenderOutcome(errorMessage = errMsg)
            }
            val galleryRepo = VideoGalleryRepository(applicationContext)
            val batchPrefix = if (batchTotal > 1) "[Batch $batchIndex/$batchTotal] " else ""

            fun publish(
                step: PipelineStep,
                stepProgress: Float,
                overall: Float,
                message: String,
                sceneIdx: Int = 0,
                sceneCount: Int = 0,
                providerInfo: String? = null
            ) {
                val prefixedMsg = "$batchPrefix$message"
                DiagnosticLogBuffer.record(step.label, prefixedMsg, sceneNumber = sceneIdx.takeIf { it > 0 })
                PipelineProgressBus.update { cur ->
                    cur.copy(
                        step = step,
                        stepProgress = stepProgress.coerceIn(0f, 1f),
                        overallProgress = overall.coerceIn(0f, 1f),
                        statusMessage = prefixedMsg,
                        currentSceneIndex = if (sceneIdx > 0) sceneIdx else cur.currentSceneIndex,
                        sceneCount = if (sceneCount > 0) sceneCount else cur.sceneCount,
                        providerInfo = providerInfo ?: cur.providerInfo,
                        errorMessage = null,
                        isRunning = true,
                        fallbackPrompt = null
                    )
                }
                updateNotification(prefixedMsg, (overall * 100).toInt().coerceIn(0, 100))
            }

            fun appendWarning(warningMsg: String) {
                DiagnosticLogBuffer.record("WARNING", warningMsg)
                PipelineProgressBus.update { cur ->
                    val updated = if (cur.warnings.contains(warningMsg)) cur.warnings else (cur.warnings + warningMsg)
                    cur.copy(warnings = updated)
                }
            }

            fun buildFallbackPrompt(
                failedSceneNumber: Int,
                totalScenes: Int,
                reason: String,
                preferPhoneFirst: Boolean = false
            ): TtsFallbackPrompt {
                val retryItem = batchItemForRetry ?: RenderBatchItem(
                    topic = topic,
                    style = style,
                    durationSec = durationSec,
                    voiceIdOverride = voiceIdOverride,
                    productionMode = productionMode,
                    importedClipUris = importedClipUris,
                    scriptSourceModeOverride = scriptSourceModeOverride,
                    directScriptOverride = effectiveDirectScript,
                    voiceIdCatOverride = voiceIdCatOverride,
                    aspectRatio = aspectRatio,
                    niche = niche,
                    ttsProviderOverride = activeProviderType,
                    videoBitrateOverride = requestedVideoBitrate,
                    captionStyleOverride = activeCaptionStyle
                )
                val alts = TtsProviderType.entries.filter { it != activeProviderType }.let { list ->
                    if (preferPhoneFirst) {
                        list.sortedBy { if (it == TtsProviderType.PHONE_VOICE) 0 else 1 }
                    } else list
                }
                return TtsFallbackPrompt(
                    failedProvider = activeProviderType,
                    failedSceneNumber = failedSceneNumber,
                    totalScenes = totalScenes,
                    reason = reason,
                    availableAlternatives = alts,
                    batchItemsJson = serializeBatchItemsToJson(listOf(retryItem) + remainingBatchItems)
                )
            }

            // STEP 1: PARSE DIRECT SCRIPT (JSON / HTML / SVG / Plain Text)
            publish(PipelineStep.SCRIPT, 0.1f, 0.05f, "Parsing Direct Script...")
            val parsedScript = DirectStoryboardParser.parse(
                rawInput = effectiveDirectScript,
                style = style
            )
            val directCustomHtmlDoc: String? = parsedScript.customHtmlDocument
            val scenes = parsedScript.scenes
            publish(
                PipelineStep.SCRIPT,
                1.0f,
                0.20f,
                "Script ready (${scenes.size} scenes) via ${parsedScript.providerLabel}",
                sceneCount = scenes.size,
                providerInfo = "${parsedScript.providerLabel} • ${activeProviderType.displayName}"
            )

            // PREFLIGHT 1: STORAGE FREE SPACE CHECK (temp buffers + output MP4)
            val estDurationSec = resumeCheckpoint?.totalDurationMs?.div(1000.0)
                ?: scenes.sumOf { it.durationSec }.takeIf { it > 0.0 }
                ?: durationSec.toDouble()
            val storageEst = RenderHealthUtils.estimateRequiredStorageBytes(
                durationSec = estDurationSec,
                videoBitrate = resumeCheckpoint?.videoBitrate ?: requestedVideoBitrate
            )
            val availableCacheBytes = RenderHealthUtils.queryAvailableBytes(cacheDir)
            if (!RenderHealthUtils.hasEnoughStorage(availableCacheBytes, storageEst.requiredBytes)) {
                val errMsg = "Kulang ang free storage space: kailangan ng ~${RenderHealthUtils.formatMb(storageEst.requiredBytes)} (temp + output), pero ${RenderHealthUtils.formatMb(availableCacheBytes)} na lang ang natitira. Magbawas muna ng files bago mag-render."
                DiagnosticLogBuffer.record("STORAGE", errMsg, isError = true)
                return SingleRenderOutcome(
                    errorMessage = errMsg,
                    canResume = (resumeCheckpoint != null)
                )
            }

            // STEP 2: SELECTED TTS PROVIDER + AUDIO CHECKPOINTING (OR LOAD FROM CHECKPOINT)
            val stitchedAudio: StitchedAudioTimeline = if (resumeCheckpoint != null) {
                val audioBytes = File(checkpointDir, resumeCheckpoint.audioPcmFileName).readBytes()
                publish(
                    PipelineStep.AUDIO,
                    1.0f,
                    0.42f,
                    "Loaded saved ${activeProviderType.displayName} audio & word timings from checkpoint (${scenes.size} scenes)...",
                    sceneIdx = scenes.size,
                    sceneCount = scenes.size,
                    providerInfo = activeProviderType.displayName
                )
                StitchedAudioTimeline(
                    unifiedPcm44100Mono = audioBytes,
                    totalDurationMs = resumeCheckpoint.totalDurationMs,
                    sceneStartMs = resumeCheckpoint.sceneStartMs,
                    sceneEndMs = resumeCheckpoint.sceneEndMs,
                    sceneWordTimings = resumeCheckpoint.sceneWordTimings
                )
            } else {
                // PREFLIGHT 2: NETWORK CHECK FOR CLOUD/ONLINE PROVIDERS
                if (activeProviderType == TtsProviderType.ELEVEN_LABS ||
                    activeProviderType == TtsProviderType.EDGE_VOICE
                ) {
                    val netCheck = NetworkPreflightHelper.checkProviderConnectivity(
                        context = applicationContext,
                        providerType = activeProviderType,
                        ttsBaseUrl = settings.effectiveTtsBaseUrl
                    )
                    if (!netCheck.ok) {
                        DiagnosticLogBuffer.record("NETWORK", netCheck.reason, sceneNumber = 1, isError = true)
                        return SingleRenderOutcome(
                            errorMessage = netCheck.reason,
                            fallbackPrompt = buildFallbackPrompt(
                                failedSceneNumber = 1,
                                totalScenes = scenes.size,
                                reason = netCheck.reason,
                                preferPhoneFirst = true
                            )
                        )
                    }
                }

                val (primaryVoice, secondaryVoice) = when (activeProviderType) {
                    TtsProviderType.ELEVEN_LABS -> effectiveVoiceId to effectiveSecondaryVoiceId
                    TtsProviderType.EDGE_VOICE -> settings.effectiveEdgePrimaryVoice to settings.effectiveEdgeSecondaryVoice
                    TtsProviderType.PHONE_VOICE -> settings.effectivePhonePrimaryVoice to settings.effectivePhoneSecondaryVoice
                }
                val ttsProvider: TtsProvider = when (activeProviderType) {
                    TtsProviderType.ELEVEN_LABS -> ElevenLabsTtsProvider(
                        client = ElevenLabsClient(applicationContext),
                        keyPoolProvider = { settingsStore.getSnapshot().elevenLabsKeys },
                        ttsBaseUrl = settings.effectiveTtsBaseUrl,
                        ttsModelId = settings.effectiveTtsModelId,
                        onKeyStatusUpdate = { updatedKey ->
                            settingsStore.updateElevenLabsKeyEntry(updatedKey)
                        }
                    )
                    TtsProviderType.EDGE_VOICE -> EdgeTtsClient()
                    TtsProviderType.PHONE_VOICE -> PhoneTtsProvider(applicationContext)
                }

                val pcmPerScene = mutableListOf<ByteArray>()
                val timingsPerScene = mutableListOf<List<WordTiming>>()

                for ((idx, scene) in scenes.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    activeSceneNumber = idx + 1
                    val frac = (idx + 1).toFloat() / scenes.size.toFloat()
                    publish(
                        PipelineStep.AUDIO,
                        frac * 0.85f,
                        0.20f + frac * 0.22f,
                        "Synthesizing ${activeProviderType.displayName} voiceover (${idx + 1}/${scenes.size})...",
                        sceneIdx = idx + 1,
                        sceneCount = scenes.size,
                        providerInfo = activeProviderType.displayName
                    )

                    val sceneVoiceId = resolveSceneVoiceId(
                        speaker = scene.speaker,
                        voiceIdRat = primaryVoice,
                        voiceIdCat = secondaryVoice,
                        secondarySpeakers = settings.secondarySpeakerNames
                    )
                    val pcm44100Mono: ByteArray
                    val synth = try {
                        val out = ttsProvider.synthesize(
                            TtsSynthesisRequest(
                                sceneText = scene.tagalogNarration,
                                speaker = scene.speaker,
                                previousText = scenes.getOrNull(idx - 1)?.tagalogNarration,
                                nextText = scenes.getOrNull(idx + 1)?.tagalogNarration,
                                speed = settings.narrationSpeed,
                                voice = sceneVoiceId,
                                tempDir = tempWorkDir,
                                pronunciationDictionary = settings.pronunciationDictionary
                            )
                        )
                        currentCoroutineContext().ensureActive()
                        if (out.audioBytes.isEmpty()) {
                            throw IOException("Walang audio bytes na ibinalik para sa Scene ${idx + 1}.")
                        }
                        pcm44100Mono = out.decodedPcm44100Mono ?: AudioPcmStitcher.decodeAudioBytesToPcm44100Mono(
                            audioBytes = out.audioBytes,
                            isWav = out.isWav,
                            tempCacheDir = tempWorkDir
                        )
                        val validation = AudioPcmStitcher.validateScenePcm(
                            pcm44100Mono = pcm44100Mono,
                            sceneNumber = idx + 1
                        )
                        if (!validation.isValid) {
                            throw IOException(validation.errorMessage ?: "Silent o sira ang audio ng Scene ${idx + 1}.")
                        }
                        out
                    } catch (ce: CancellationException) {
                        pcmPerScene.clear()
                        timingsPerScene.clear()
                        throw ce
                    } catch (e: Exception) {
                        currentCoroutineContext().ensureActive()
                        pcmPerScene.clear()
                        timingsPerScene.clear()
                        val reason = e.message?.takeIf { it.isNotBlank() }
                            ?: "${activeProviderType.displayName} failed on Scene ${idx + 1}"
                        DiagnosticLogBuffer.record(
                            "AUDIO",
                            "${activeProviderType.displayName} failed on Scene ${idx + 1}: $reason",
                            sceneNumber = idx + 1,
                            isError = true
                        )
                        return SingleRenderOutcome(
                            errorMessage = "${activeProviderType.displayName} failed on Scene ${idx + 1}: $reason",
                            fallbackPrompt = buildFallbackPrompt(
                                failedSceneNumber = idx + 1,
                                totalScenes = scenes.size,
                                reason = reason
                            )
                        )
                    }

                    pcmPerScene.add(pcm44100Mono)
                    timingsPerScene.add(synth.localWordTimings)
                }

                val customBgmPcm = if (settings.customBgmPath.isNotBlank()) {
                    runCatching {
                        val bgmFile = File(settings.customBgmPath)
                        if (bgmFile.exists() && bgmFile.canRead()) {
                            AudioPcmStitcher.decodeAudioBytesToPcm44100Mono(
                                audioBytes = bgmFile.readBytes(),
                                isWav = bgmFile.name.endsWith(".wav", ignoreCase = true),
                                tempCacheDir = tempWorkDir
                            )
                        } else null
                    }.getOrNull()
                } else null

                val builtTimeline = AudioPcmStitcher.stitchScenes(
                    decodedPcmPerScene = pcmPerScene,
                    localTimingsPerScene = timingsPerScene,
                    narrationPerScene = scenes.map { it.tagalogNarration },
                    scenes = scenes,
                    style = style,
                    customBgmPcm44100Mono = customBgmPcm,
                    targetDurationMs = durationSec * 1000.0,
                    alwaysTriggerSceneBoundarySfx = (directCustomHtmlDoc != null),
                    loopTailPaddingMs = AudioPcmStitcher.SEAMLESS_LOOP_TAIL_MS
                )
                pcmPerScene.clear()

                // Save durable audio + word timings checkpoint immediately
                if (!checkpointDir.exists()) checkpointDir.mkdirs()
                val audioPcmFile = File(checkpointDir, RenderCheckpointManager.AUDIO_PCM_FILE_NAME)
                audioPcmFile.writeBytes(builtTimeline.unifiedPcm44100Mono)
                val stampInit = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val slugInit = topic.lowercase(Locale.US)
                    .replace(Regex("[^a-z0-9]+"), "_")
                    .trim('_')
                    .take(24)
                    .ifBlank { "story" }
                val totalFramesEst = ceil((builtTimeline.totalDurationMs / 1000.0) * DeterministicVideoExporter.VIDEO_FPS)
                    .toInt()
                    .coerceAtLeast(30)
                val retryItemForCp = batchItemForRetry ?: RenderBatchItem(
                    topic = topic,
                    style = style,
                    durationSec = durationSec,
                    voiceIdOverride = voiceIdOverride,
                    productionMode = productionMode,
                    importedClipUris = importedClipUris,
                    scriptSourceModeOverride = scriptSourceModeOverride,
                    directScriptOverride = effectiveDirectScript,
                    voiceIdCatOverride = voiceIdCatOverride,
                    aspectRatio = aspectRatio,
                    niche = niche,
                    ttsProviderOverride = activeProviderType,
                    videoBitrateOverride = requestedVideoBitrate,
                    captionStyleOverride = activeCaptionStyle
                )
                val initialCp = RenderCheckpoint(
                    title = topic,
                    batchItemJson = serializeBatchItemsToJson(listOf(retryItemForCp)),
                    displayName = "ToonForge_${slugInit}_$stampInit.mp4",
                    providerName = activeProviderType.displayName,
                    totalDurationMs = builtTimeline.totalDurationMs,
                    totalFrames = totalFramesEst,
                    lastRenderedFrameIndex = -1,
                    videoWidth = videoWidth,
                    videoHeight = videoHeight,
                    videoBitrate = requestedVideoBitrate,
                    audioPcmFileName = RenderCheckpointManager.AUDIO_PCM_FILE_NAME,
                    sceneStartMs = builtTimeline.sceneStartMs,
                    sceneEndMs = builtTimeline.sceneEndMs,
                    sceneWordTimings = builtTimeline.sceneWordTimings,
                    completedSegments = emptyList(),
                    pauseReason = ""
                )
                RenderCheckpointManager.saveCheckpoint(checkpointDir, initialCp)
                latestCheckpoint = initialCp
                builtTimeline
            }

            sceneStartMsList = stitchedAudio.sceneStartMs
            sceneEndMsList = stitchedAudio.sceneEndMs

            // STEP 3: ART / CLIPS / BACKDROP PIPELINE
            val timelineScenes = mutableListOf<TimelineScene>()
            val previewScenes = mutableListOf<TimelineScene>()

            if (directCustomHtmlDoc != null) {
                publish(
                    PipelineStep.ART,
                    0.8f,
                    0.60f,
                    "Loaded custom HTML/SVG storyboard for ${videoWidth}x${videoHeight} deterministic render...",
                    sceneIdx = scenes.size,
                    sceneCount = scenes.size
                )
                scenes.forEachIndexed { idx, scene ->
                    currentCoroutineContext().ensureActive()
                    val ts = TimelineScene(
                        scene = scene,
                        startMs = stitchedAudio.sceneStartMs[idx],
                        endMs = stitchedAudio.sceneEndMs[idx],
                        wordTimings = stitchedAudio.sceneWordTimings[idx],
                        backdropBitmap = null
                    )
                    timelineScenes.add(ts)
                    previewScenes.add(ts)
                }
            } else if (productionMode == ProductionMode.CLIP_AUTO_EDITOR && importedClipUris.isNotEmpty()) {
                publish(
                    PipelineStep.ART,
                    0.2f,
                    0.46f,
                    "Preparing ${importedClipUris.size} imported video/image clip(s) for Auto-HUD...",
                    sceneIdx = 0,
                    sceneCount = scenes.size
                )
                val clipSource = ExternalClipFrameSource(
                    context = applicationContext,
                    clipUris = importedClipUris,
                    targetWidth = videoWidth,
                    targetHeight = videoHeight
                )
                externalClipFrameSource = clipSource
                val thumbW = if (aspectRatio == VideoAspectRatio.LANDSCAPE_16_9) 640 else 360
                val thumbH = if (aspectRatio == VideoAspectRatio.LANDSCAPE_16_9) 360 else 640
                scenes.forEachIndexed { idx, scene ->
                    currentCoroutineContext().ensureActive()
                    val sampleThumb = clipSource.getFrameBitmap(idx, 100.0)?.let {
                        Bitmap.createScaledBitmap(it, thumbW, thumbH, true)
                    }
                    val startMs = stitchedAudio.sceneStartMs[idx]
                    val endMs = stitchedAudio.sceneEndMs[idx]
                    val wordTimings = stitchedAudio.sceneWordTimings[idx]
                    timelineScenes.add(
                        TimelineScene(
                            scene = scene,
                            startMs = startMs,
                            endMs = endMs,
                            wordTimings = wordTimings,
                            backdropBitmap = null
                        )
                    )
                    previewScenes.add(
                        TimelineScene(
                            scene = scene,
                            startMs = startMs,
                            endMs = endMs,
                            wordTimings = wordTimings,
                            backdropBitmap = sampleThumb
                        )
                    )
                    publish(
                        PipelineStep.ART,
                        (idx + 1).toFloat() / scenes.size.toFloat(),
                        0.46f + ((idx + 1).toFloat() / scenes.size.toFloat()) * 0.18f,
                        "Indexed clip ${idx + 1}/${scenes.size}...",
                        sceneIdx = idx + 1,
                        sceneCount = scenes.size
                    )
                }
            } else {
                publish(
                    PipelineStep.ART,
                    0.95f,
                    0.60f,
                    "Prepared ${scenes.size} GSAP 2.5D Vector Studio scenes...",
                    sceneIdx = scenes.size,
                    sceneCount = scenes.size
                )
                scenes.forEachIndexed { idx, scene ->
                    currentCoroutineContext().ensureActive()
                    val startMs = stitchedAudio.sceneStartMs[idx]
                    val endMs = stitchedAudio.sceneEndMs[idx]
                    val wordTimings = stitchedAudio.sceneWordTimings[idx]
                    val ts = TimelineScene(
                        scene = scene,
                        startMs = startMs,
                        endMs = endMs,
                        wordTimings = wordTimings,
                        backdropBitmap = null
                    )
                    timelineScenes.add(ts)
                    previewScenes.add(ts)
                }
            }

            PipelineProgressBus.update { cur ->
                cur.copy(generatedScenesPreview = previewScenes)
            }

            // Load optional custom PNG character cutouts with sticker outlines
            customSprites = CharacterSpriteProcessor.loadCustomSpritesMap(
                paths = settings.customSpritePaths,
                stickerOutline = settings.spriteStickerOutline
            )

            // STEP 4 & 5: PUPPET RENDER + EGL14/MEDIACODEC/MEDIAMUXER
            val fileName = resumeCheckpoint?.displayName?.takeIf { it.isNotBlank() } ?: run {
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val slug = topic.lowercase(Locale.US)
                    .replace(Regex("[^a-z0-9]+"), "_")
                    .trim('_')
                    .take(24)
                    .ifBlank { "story" }
                "ToonForge_${slug}_$stamp.mp4"
            }

            val useWebViewMotionEngine = directCustomHtmlDoc != null ||
                !(productionMode == ProductionMode.CLIP_AUTO_EDITOR && importedClipUris.isNotEmpty())
            val frameProvider: (suspend (Int, Double, Bitmap) -> Boolean)? = if (useWebViewMotionEngine) {
                publish(
                    PipelineStep.PUPPET_RENDER,
                    0.02f,
                    0.64f,
                    if (directCustomHtmlDoc != null) {
                        "Booting ${videoWidth}x${videoHeight} WebView for Custom HTML/SVG Storyboard..."
                    } else {
                        "Booting ${videoWidth}x${videoHeight} Offline GSAP Studio Engine..."
                    }
                )
                val htmlDoc = directCustomHtmlDoc ?: StudioRendererBridge.buildStudioHtmlDocument(
                    scenes = timelineScenes,
                    title = topic,
                    niche = niche,
                    aspectRatio = aspectRatio,
                    context = applicationContext
                )
                val episodeJson = if (directCustomHtmlDoc == null) {
                    StudioRendererBridge.buildEpisodeJson(
                        scenes = timelineScenes,
                        title = topic,
                        niche = niche,
                        aspectRatio = aspectRatio
                    )
                } else {
                    ""
                }
                val sceneDurationsSec = stitchedAudio.sceneStartMs.indices.map { i ->
                    ((stitchedAudio.sceneEndMs[i] - stitchedAudio.sceneStartMs[i]) / 1000.0)
                        .coerceAtLeast(0.1)
                }
                val renderer = WebViewFrameRenderer.create(
                    context = applicationContext,
                    htmlDocument = htmlDoc,
                    width = videoWidth,
                    height = videoHeight,
                    sceneDurationsSec = sceneDurationsSec,
                    aspectRatioKey = aspectRatio.ratioKey,
                    episodeJson = episodeJson
                )
                webViewFrameRenderer = renderer
                { _, currentMs, targetBitmap ->
                    activeFrameTimeSec = currentMs / 1000.0
                    activeSceneNumber = RenderHealthUtils.findSceneNumberForTimeMs(
                        currentMs = currentMs,
                        sceneStartMs = sceneStartMsList,
                        sceneEndMs = sceneEndMsList
                    )
                    renderer.renderFrameAt(activeFrameTimeSec, targetBitmap)
                }
            } else {
                null
            }

            val startFrameIdx = if (resumeCheckpoint != null && resumeCheckpoint.lastRenderedFrameIndex >= 0) {
                resumeCheckpoint.lastRenderedFrameIndex + 1
            } else {
                0
            }

            val exporter = DeterministicVideoExporter(galleryRepo)
            val exportRes = exporter.exportToMediaStore(
                scenes = timelineScenes,
                unifiedPcm44100Mono = stitchedAudio.unifiedPcm44100Mono,
                totalDurationMs = stitchedAudio.totalDurationMs,
                style = style,
                displayName = fileName,
                tempCacheDir = tempWorkDir,
                onRenderProgress = { pct, msg ->
                    publish(
                        PipelineStep.PUPPET_RENDER,
                        pct,
                        0.64f + pct * 0.28f,
                        msg,
                        sceneIdx = activeSceneNumber
                    )
                },
                onMuxProgress = { msg ->
                    publish(
                        PipelineStep.MUXING,
                        0.85f,
                        0.95f,
                        msg
                    )
                },
                productionMode = productionMode,
                customSprites = customSprites,
                externalClipFrameSource = externalClipFrameSource,
                frameBitmapProvider = frameProvider,
                overlayCaptionsOnCustomFrames = true,
                videoBitrate = resumeCheckpoint?.videoBitrate ?: requestedVideoBitrate,
                videoWidth = videoWidth,
                videoHeight = videoHeight,
                startFrameIndex = startFrameIdx,
                existingSegments = resumeCheckpoint?.completedSegments.orEmpty(),
                checkpointDir = checkpointDir,
                onSegmentCommitted = { seg, lastFrameIdx, encW, encH, encBitrate ->
                    val baseCp = latestCheckpoint ?: return@exportToMediaStore
                    val updatedSegs = if (baseCp.completedSegments.any { it.fileName == seg.fileName }) {
                        baseCp.completedSegments
                    } else {
                        baseCp.completedSegments + seg
                    }
                    val updatedCp = baseCp.copy(
                        lastRenderedFrameIndex = lastFrameIdx,
                        videoWidth = encW,
                        videoHeight = encH,
                        videoBitrate = encBitrate,
                        completedSegments = updatedSegs,
                        savedAtMs = System.currentTimeMillis()
                    )
                    latestCheckpoint = updatedCp
                    RenderCheckpointManager.saveCheckpoint(checkpointDir, updatedCp)
                },
                onWarning = { warning -> appendWarning(warning) },
                sceneStartMs = sceneStartMsList,
                sceneEndMs = sceneEndMsList,
                captionStyle = activeCaptionStyle
            )

            // Success -> delete durable checkpoint
            latestCheckpoint = null
            RenderCheckpointManager.clearCheckpoint(checkpointDir)

            PipelineProgressBus.update { cur ->
                cur.copy(
                    generatedScenesPreview = previewScenes,
                    outputVideoUri = exportRes.mediaStoreUri,
                    outputDisplayName = exportRes.displayName,
                    canResume = false
                )
            }
            return SingleRenderOutcome(exportResult = exportRes)
        } catch (ce: CancellationException) {
            throw ce
        } catch (wvCrash: WebViewRenderProcessGoneException) {
            val tStr = String.format(Locale.US, "%.2f", wvCrash.timeSec.coerceAtLeast(activeFrameTimeSec))
            val sceneTag = activeSceneNumber.takeIf { it > 0 }?.let { "Scene $it " } ?: ""
            val errMsg = "Nag-crash ang WebView renderer sa ${sceneTag}(t=${tStr}s). Na-save ang checkpoint — pindutin ang Resume para ituloy."
            DiagnosticLogBuffer.record("WEBVIEW", "$errMsg | JS: ${wvCrash.recentErrors.joinToString("; ")}", sceneNumber = activeSceneNumber, isError = true)
            latestCheckpoint?.let { cp ->
                val saved = cp.copy(pauseReason = errMsg, savedAtMs = System.currentTimeMillis())
                latestCheckpoint = saved
                runCatching { RenderCheckpointManager.saveCheckpoint(checkpointDir, saved) }
            }
            return SingleRenderOutcome(errorMessage = errMsg, canResume = (latestCheckpoint != null))
        } catch (wvJs: WebViewJsException) {
            val tStr = String.format(Locale.US, "%.2f", wvJs.timeSec)
            val sceneTag = activeSceneNumber.takeIf { it > 0 }?.let { "Scene $it " } ?: ""
            val errMsg = "May JavaScript error sa ${sceneTag}at t=${tStr}s: ${wvJs.jsError}"
            DiagnosticLogBuffer.record("WEBVIEW_JS", "$errMsg | History: ${wvJs.recentErrors.joinToString("; ")}", sceneNumber = activeSceneNumber, isError = true)
            return SingleRenderOutcome(errorMessage = errMsg, canResume = false)
        } catch (wvTimeout: WebViewFrameTimeoutException) {
            val tStr = String.format(Locale.US, "%.2f", wvTimeout.timeSec)
            val sceneTag = activeSceneNumber.takeIf { it > 0 }?.let { "Scene $it " } ?: ""
            val errMsg = "Nag-timeout ang frame sa ${sceneTag}at t=${tStr}s kahit na-retry na: ${wvTimeout.message}"
            DiagnosticLogBuffer.record("WEBVIEW_TIMEOUT", errMsg, sceneNumber = activeSceneNumber, isError = true)
            latestCheckpoint?.let { cp ->
                val saved = cp.copy(pauseReason = errMsg, savedAtMs = System.currentTimeMillis())
                latestCheckpoint = saved
                runCatching { RenderCheckpointManager.saveCheckpoint(checkpointDir, saved) }
            }
            return SingleRenderOutcome(errorMessage = errMsg, canResume = (latestCheckpoint != null))
        } catch (e: Exception) {
            val sceneTag = activeSceneNumber.takeIf { it > 0 }?.let { " (Scene $it)" } ?: ""
            val raw = e.message ?: "Unexpected rendering error"
            val msg = if (raw.contains("Scene", ignoreCase = true)) raw else "$raw$sceneTag"
            DiagnosticLogBuffer.record("ERROR", msg, sceneNumber = activeSceneNumber, isError = true)
            val hasValidCp = RenderCheckpointManager.loadValidCheckpoint(checkpointDir) != null
            return SingleRenderOutcome(errorMessage = msg, canResume = hasValidCp)
        } finally {
            // Strict temporary file & bitmap memory hygiene
            renderBackdrops.forEach { bmp ->
                runCatching { if (!bmp.isRecycled) bmp.recycle() }
            }
            renderBackdrops.clear()
            customSprites.values.forEach { bmp ->
                runCatching { if (!bmp.isRecycled) bmp.recycle() }
            }
            customSprites = emptyMap()
            runCatching {
                webViewFrameRenderer?.getRecentJsErrors()?.forEach { jsErr ->
                    DiagnosticLogBuffer.record("JS_LOG", jsErr)
                }
            }
            runCatching { webViewFrameRenderer?.close() }
            webViewFrameRenderer = null
            runCatching { externalClipFrameSource?.close() }
            runCatching { tempWorkDir.deleteRecursively() }
            val queueEmpty = synchronized(queueLock) { renderQueue.isEmpty() }
            runCatching {
                DeterministicVideoExporter.cleanupTemporaryCacheBuffers(
                    cacheDir = cacheDir,
                    activeWorkDir = null,
                    deleteBatchJsonOlderThanMs = if (queueEmpty) 0L else 3_600_000L
                )
            }
            runCatching {
                if (wakeLock.isHeld) wakeLock.release()
            }
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            val existing = manager.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.notification_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = getString(R.string.notification_channel_desc)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    private fun buildNotification(content: String, progressPct: Int): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelIntent = Intent(this, VideoGenerationService::class.java).apply {
            action = ACTION_CANCEL
        }
        val cancelPending = PendingIntent.getService(
            this, 1, cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("TWIS Studio")
            .setContentText(content)
            .setProgress(100, progressPct, progressPct == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelPending)
            .build()
    }

    private fun updateNotification(content: String, progressPct: Int) {
        runCatching {
            val manager = getSystemService(NotificationManager::class.java)
            manager?.notify(NOTIFICATION_ID, buildNotification(content, progressPct))
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_DETACH)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}
