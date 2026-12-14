package com.example.ui.screens

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.os.Build
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.data.GlbAssetRepository
import com.example.data.MediaVaultRepository
import com.example.script.DirectStoryboardParser
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.model.CaptionPillStyle
import com.example.model.CaptionStylePreset
import com.example.model.SceneMediaType
import com.example.model.VideoAspectRatio
import com.example.model.WordTiming
import com.example.render.KaraokeCaptionRenderer
import com.example.render.PreviewSceneSpan
import com.example.render.PreviewTimelineHelper
import com.example.render.Safe3dSupport
import com.example.render.WebViewFrameRenderer
import com.example.service.DiagnosticLogBuffer
import com.example.tts.ImageAssetRepository
import com.example.tts.SceneVideoClipManifest
import com.example.tts.VideoClipRepository
import com.example.ui.theme.ForgeAmber
import com.example.ui.theme.ForgeCoral
import com.example.ui.theme.ForgeCyan
import com.example.ui.theme.ForgeMint
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioOutlineSpecular
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.TextSecondary
import com.example.ui.viewmodel.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PreviewScreen(
    viewModel: MainViewModel,
    onOpenStudioTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density.coerceAtLeast(1f)
    val directScriptText by viewModel.directScriptText.collectAsStateWithLifecycle()
    val aspectRatio by viewModel.aspectRatio.collectAsStateWithLifecycle()
    val selectedStyle by viewModel.selectedStyle.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val progress by viewModel.progress.collectAsStateWithLifecycle()
    val activeCheckpoint by viewModel.activeCheckpoint.collectAsStateWithLifecycle()
    val mediaVaultEntries by viewModel.mediaVaultEntries.collectAsStateWithLifecycle()
    val resolved3dTier = remember(settings.safe3dMode, settings.doctor3dReport, settings.rememberedDevice3dTier) {
        Safe3dSupport.resolveEffective3dTier(
            mode = settings.safe3dMode,
            doctorReport = settings.doctor3dReport,
            rememberedDeviceTier = settings.rememberedDevice3dTier
        )
    }

    val previewPlan = remember(
        directScriptText,
        aspectRatio,
        selectedStyle,
        settings.narrationSpeed,
        activeCheckpoint,
        progress.generatedScenesPreview
    ) {
        PreviewTimelineHelper.buildPreviewTimelinePlan(
            rawInput = directScriptText,
            style = selectedStyle,
            aspectRatio = aspectRatio,
            narrationSpeed = settings.narrationSpeed,
            checkpoint = activeCheckpoint,
            renderedPreviewScenes = progress.generatedScenesPreview,
            context = context
        )
    }

    var isPlaying by remember { mutableStateOf(false) }
    var currentTimeSec by remember { mutableDoubleStateOf(0.0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var pageLoaded by remember { mutableStateOf(false) }
    var waitingForModels by remember { mutableStateOf(false) }
    var asyncReadyCheckNonce by remember { mutableIntStateOf(0) }
    var rendererCrashed by remember { mutableStateOf(false) }
    var webViewReloadNonce by remember { mutableIntStateOf(0) }
    var jsErrorBanner by remember { mutableStateOf<String?>(null) }
    var loadedDocKey by remember { mutableStateOf<String?>(null) }
    var lastAppliedTimingsKey by remember { mutableStateOf<String?>(null) }
    var containerW by remember { mutableIntStateOf(0) }
    var containerH by remember { mutableIntStateOf(0) }

    // Trigger media pre-resolution strictly when script content hash changes (or attached clips / API key change),
    // never on playback ticks, activeCheckpoint, progress.generatedScenesPreview, or recompositions.
    val scriptContentHash = remember(directScriptText) { directScriptText.trim().hashCode() }
    val scriptMediaParsed = remember(scriptContentHash) {
        val trimmed = directScriptText.trim()
        if (trimmed.isEmpty()) null else DirectStoryboardParser.parse(rawInput = trimmed, style = selectedStyle)
    }

    val resolvedMediaBindings = remember(scriptMediaParsed, settings.sceneVideoClips, mediaVaultEntries) {
        MediaVaultRepository.resolveSceneMediaBindings(
            scenes = scriptMediaParsed?.scenes.orEmpty(),
            perSceneOverrides = settings.sceneVideoClips,
            vaultEntries = mediaVaultEntries
        )
    }

    val vaultSig = remember(mediaVaultEntries) {
        mediaVaultEntries.joinToString(",") { "${it.fileName}:${it.modifiedAtMs}:${it.fileSizeBytes}" }.hashCode()
    }
    val attachedSceneImageUris = resolvedMediaBindings.sceneImageUris
    val previewImageRequests = remember(scriptContentHash, attachedSceneImageUris) {
        val parsed = scriptMediaParsed ?: return@remember emptyList()
        ImageAssetRepository.extractSceneImageRequests(
            htmlDocument = parsed.customHtmlDocument,
            scenes = parsed.scenes,
            attachedSceneImages = attachedSceneImageUris
        )
    }
    val imageRequestKey = remember(scriptContentHash, attachedSceneImageUris, previewImageRequests, settings.effectivePexelsApiKey, vaultSig) {
        if (previewImageRequests.isEmpty()) {
            ""
        } else {
            val attachedImgSig = attachedSceneImageUris.entries
                .sortedBy { it.key }
                .joinToString(",") { "${it.key}=${it.value}" }
                .hashCode()
            "${scriptContentHash}|${attachedImgSig}|${settings.effectivePexelsApiKey.hashCode()}|$vaultSig"
        }
    }
    var resolvedSceneImages by remember { mutableStateOf<Map<Int, String>>(emptyMap()) }
    var resolvedImagesKey by remember { mutableStateOf("") }

    LaunchedEffect(imageRequestKey) {
        if (previewImageRequests.isEmpty()) {
            resolvedSceneImages = emptyMap()
            resolvedImagesKey = ""
        } else {
            resolvedSceneImages = withContext(Dispatchers.IO) {
                runCatching {
                    ImageAssetRepository(context.applicationContext)
                        .prefetchSceneImageUrls(
                            requests = previewImageRequests,
                            pexelsApiKey = settings.effectivePexelsApiKey
                        )
                }.getOrDefault(emptyMap())
            }
            resolvedImagesKey = imageRequestKey
        }
    }

    val attachedSceneVideoUris = resolvedMediaBindings.sceneVideoUris
    val previewVideoRequests = remember(scriptContentHash, attachedSceneVideoUris) {
        val parsed = scriptMediaParsed ?: return@remember emptyList()
        VideoClipRepository.extractSceneVideoRequests(
            htmlDocument = parsed.customHtmlDocument,
            scenes = parsed.scenes,
            attachedSceneUris = attachedSceneVideoUris
        )
    }
    val videoRequestKey = remember(scriptContentHash, attachedSceneVideoUris, previewVideoRequests, settings.effectivePexelsApiKey, vaultSig) {
        if (previewVideoRequests.isEmpty()) {
            ""
        } else {
            "${scriptContentHash}|${attachedSceneVideoUris.entries.sortedBy { it.key }.joinToString(",") { "${it.key}=${it.value}" }.hashCode()}|${settings.effectivePexelsApiKey.hashCode()}|$vaultSig"
        }
    }
    var resolvedSceneVideos by remember { mutableStateOf<Map<Int, SceneVideoClipManifest>>(emptyMap()) }
    var resolvedVideosKey by remember { mutableStateOf("") }

    LaunchedEffect(videoRequestKey) {
        if (previewVideoRequests.isEmpty()) {
            resolvedSceneVideos = emptyMap()
            resolvedVideosKey = ""
        } else {
            resolvedSceneVideos = withContext(Dispatchers.IO) {
                runCatching {
                    VideoClipRepository(context.applicationContext)
                        .prefetchSceneVideos(
                            requests = previewVideoRequests,
                            pexelsApiKey = settings.effectivePexelsApiKey
                        )
                }.getOrDefault(emptyMap())
            }
            resolvedVideosKey = videoRequestKey
        }
    }

    fun evaluateHookScript(wv: WebView, statement: String) {
        if (rendererCrashed || webViewRef !== wv) return
        val wrapped = WebViewFrameRenderer.wrapStatementWithErrorCapture(statement)
        runCatching {
            wv.evaluateJavascript(wrapped) { raw ->
                val decoded = WebViewFrameRenderer.decodeEvalJsResult(raw)
                if (decoded.startsWith("ERR:")) {
                    jsErrorBanner = decoded.removePrefix("ERR:")
                }
            }
        }
    }

    fun applyPreviewViewportScale(wv: WebView, ratioKey: String) {
        val script = PreviewViewportScaler.buildViewportScaleScript(
            ratioKey = ratioKey,
            containerW = containerW,
            containerH = containerH,
            density = density,
            currentTimeSec = currentTimeSec
        )
        runCatching {
            wv.evaluateJavascript(script, null)
            wv.invalidate()
        }
    }

    fun applyInitialPreviewHooks(wv: WebView) {
        val latestPlan = previewPlan ?: return
        if (latestPlan.episodeJson.isNotBlank()) {
            evaluateHookScript(
                wv,
                WebViewFrameRenderer.buildLoadEpisodeJsonScript(latestPlan.episodeJson)
            )
        }
        evaluateHookScript(
            wv,
            WebViewFrameRenderer.buildSetAspectRatioScript(latestPlan.aspectRatioKey)
        )
        evaluateHookScript(
            wv,
            WebViewFrameRenderer.buildSetSceneTimingsScript(latestPlan.durationsSec)
        )
        applyPreviewViewportScale(wv, latestPlan.aspectRatioKey)
        lastAppliedTimingsKey =
            "${latestPlan.aspectRatioKey}|${latestPlan.durationsSec.joinToString(",") { String.format(Locale.US, "%.3f", it) }}"
    }

    LaunchedEffect(asyncReadyCheckNonce, waitingForModels) {
        if (!waitingForModels) return@LaunchedEffect
        val wv = webViewRef ?: return@LaunchedEffect
        val hasGlbAssets = previewPlan?.htmlDocument?.contains(".glb", ignoreCase = true) == true
        if (!hasGlbAssets) {
            waitingForModels = false
            applyInitialPreviewHooks(wv)
            pageLoaded = true
            return@LaunchedEffect
        }
        val maxPolls = (WebViewFrameRenderer.ASYNC_MODEL_READY_TIMEOUT_MS /
            WebViewFrameRenderer.ASYNC_MODEL_READY_POLL_MS).toInt().coerceAtLeast(1)
        var ready = false
        for (poll in 0..maxPolls) {
            if (!isActive || rendererCrashed || webViewRef !== wv || !waitingForModels) return@LaunchedEffect
            val isTrue = withTimeoutOrNull(800L) {
                suspendCancellableCoroutine<Boolean> { cont ->
                    wv.evaluateJavascript("window.__toonforgeReady === true") { raw ->
                        if (cont.isActive) cont.resume(raw == "true")
                    }
                }
            } ?: false
            if (isTrue) {
                ready = true
                break
            }
            if (poll < maxPolls) {
                delay(WebViewFrameRenderer.ASYNC_MODEL_READY_POLL_MS)
            }
        }
        waitingForModels = false
        if (!rendererCrashed && webViewRef === wv) {
            if (ready) {
                DiagnosticLogBuffer.record("TF_ASSET", "Preview async 3D models ready (window.__toonforgeReady === true)")
                applyInitialPreviewHooks(wv)
                pageLoaded = true
            } else {
                DiagnosticLogBuffer.record("TF_ASSET", "Preview: ${WebViewFrameRenderer.MODEL_LOAD_TIMEOUT_MESSAGE}", isError = true)
                jsErrorBanner = WebViewFrameRenderer.MODEL_LOAD_TIMEOUT_MESSAGE
                pageLoaded = true
            }
        }
    }

    // Clamp time & reset playback cleanly if storyboard changes
    LaunchedEffect(previewPlan?.totalDurationSec, previewPlan?.htmlDocument) {
        val maxDur = previewPlan?.totalDurationSec ?: 0.0
        if (currentTimeSec > maxDur) {
            currentTimeSec = 0.0
        }
    }

    // Smooth ~30fps playback advancing seekToTime while playing
    LaunchedEffect(isPlaying, previewPlan) {
        val plan = previewPlan ?: return@LaunchedEffect
        if (!isPlaying) return@LaunchedEffect
        var lastTickNs = System.nanoTime()
        while (isActive && isPlaying) {
            delay(33L)
            val nowNs = System.nanoTime()
            val dtSec = ((nowNs - lastTickNs) / 1_000_000_000.0).coerceIn(0.0, 0.12)
            lastTickNs = nowNs
            val next = currentTimeSec + dtSec
            if (next >= plan.totalDurationSec) {
                currentTimeSec = plan.totalDurationSec
                isPlaying = false
            } else {
                currentTimeSec = next
            }
        }
    }

    // Sync scene timings whenever durations update on a loaded page
    LaunchedEffect(pageLoaded, previewPlan?.durationsSec, previewPlan?.aspectRatioKey) {
        val wv = webViewRef ?: return@LaunchedEffect
        val plan = previewPlan ?: return@LaunchedEffect
        if (!pageLoaded) return@LaunchedEffect
        val timingsKey = "${plan.aspectRatioKey}|${plan.durationsSec.joinToString(",") { String.format(Locale.US, "%.3f", it) }}"
        if (lastAppliedTimingsKey != timingsKey) {
            lastAppliedTimingsKey = timingsKey
            if (plan.episodeJson.isNotBlank()) {
                evaluateHookScript(wv, WebViewFrameRenderer.buildLoadEpisodeJsonScript(plan.episodeJson))
            }
            evaluateHookScript(wv, WebViewFrameRenderer.buildSetAspectRatioScript(plan.aspectRatioKey))
            evaluateHookScript(wv, WebViewFrameRenderer.buildSetSceneTimingsScript(plan.durationsSec))
            applyPreviewViewportScale(wv, plan.aspectRatioKey)
        }
    }

    // Recompute and apply uniform fit-to-box zoom whenever container bounds, page load, or aspect ratio changes
    LaunchedEffect(pageLoaded, containerW, containerH, previewPlan?.aspectRatioKey) {
        val wv = webViewRef ?: return@LaunchedEffect
        val plan = previewPlan ?: return@LaunchedEffect
        if (!pageLoaded || containerW <= 0 || containerH <= 0) return@LaunchedEffect
        applyPreviewViewportScale(wv, plan.aspectRatioKey)
    }

    // Preload active scene's video frames on scene change
    val activePreviewSceneNumber = previewPlan?.findSceneAtTime(currentTimeSec)?.sceneNumber
    LaunchedEffect(pageLoaded, activePreviewSceneNumber, resolvedVideosKey) {
        val wv = webViewRef ?: return@LaunchedEffect
        val sid = activePreviewSceneNumber ?: return@LaunchedEffect
        if (!pageLoaded) return@LaunchedEffect
        if (resolvedSceneVideos.containsKey(sid)) {
            val tStr = String.format(Locale.US, "%.3f", currentTimeSec.coerceAtLeast(0.0))
            evaluateHookScript(
                wv,
                "if(typeof window.__tfPreloadSceneVideo==='function'){window.__tfPreloadSceneVideo($sid).then(function(){if(typeof window.seekToTime==='function'){var target=typeof window.__tfLastSeekTimeSec==='number'?window.__tfLastSeekTimeSec:$tStr;window.seekToTime(target);}});}"
            )
        }
    }

    // Drive window.seekToTime(t) identically to WebViewFrameRenderer on every time update
    LaunchedEffect(pageLoaded, currentTimeSec) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (!pageLoaded) return@LaunchedEffect
        val tStr = String.format(Locale.US, "%.2f", currentTimeSec.coerceAtLeast(0.0))
        evaluateHookScript(
            wv,
            "window.__tfLastSeekTimeSec=$tStr;${WebViewFrameRenderer.buildSeekToTimeScript(currentTimeSec)}"
        )
    }

    DisposableEffect(webViewReloadNonce) {
        onDispose {
            isPlaying = false
            val wv = webViewRef
            webViewRef = null
            if (wv != null) {
                runCatching {
                    (wv.parent as? ViewGroup)?.removeView(wv)
                    wv.stopLoading()
                    wv.destroy()
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 640.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (previewPlan == null) {
                EmptyPreviewCard(onOpenStudioTab = onOpenStudioTab)
                return@Column
            }

            val activeScene = previewPlan.findSceneAtTime(currentTimeSec)
            val resolvedRatio = VideoAspectRatio.fromRaw(previewPlan.aspectRatioKey)
            val isLandscapePreview = resolvedRatio.width > resolvedRatio.height

            // Header bar with real vs estimated badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Slideshow,
                        contentDescription = null,
                        tint = ForgeCoral,
                        modifier = Modifier.size(22.dp)
                    )
                    Column {
                        Text(
                            text = "Storyboard Preview",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${previewPlan.aspectRatioKey} WebView • ${previewPlan.scenes.size} scenes • ${String.format(Locale.US, "%.1f", previewPlan.totalDurationSec)}s • ${if (settings.burnCaptionsEnabled) "Captions On" else "Clean (No Captions)"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }
                }

                val badgeColor = if (previewPlan.usesRealAudioTimings) ForgeMint else ForgeAmber
                Surface(
                    color = badgeColor.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.45f)),
                    modifier = Modifier.testTag("preview_timing_source_badge")
                ) {
                    Text(
                        text = if (previewPlan.usesRealAudioTimings) "Real Audio Timings" else "Estimated Timings",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = badgeColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            // Dynamic Preview Stage: 16:9 and 4:3 fill width cleanly; portrait 9:16 and 3:4 fit within 360.dp height centered
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                val containerAspectModifier = when (resolvedRatio) {
                    VideoAspectRatio.PORTRAIT_9_16 -> Modifier
                        .heightIn(max = 360.dp)
                        .aspectRatio(9f / 16f)
                    VideoAspectRatio.PORTRAIT_3_4 -> Modifier
                        .heightIn(max = 360.dp)
                        .aspectRatio(3f / 4f)
                    VideoAspectRatio.CLASSIC_4_3 -> Modifier
                        .fillMaxWidth()
                        .aspectRatio(4f / 3f)
                    VideoAspectRatio.LANDSCAPE_16_9 -> Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                }
                Surface(
                    color = Color.Black,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.5.dp, StudioOutlineSpecular.copy(alpha = 0.75f)),
                    modifier = containerAspectModifier
                        .onSizeChanged { size ->
                            containerW = size.width
                            containerH = size.height
                        }
                        .clip(RoundedCornerShape(16.dp))
                        .testTag("preview_webview_container")
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        key(webViewReloadNonce) {
                            AndroidView(
                                factory = { ctx ->
                                    WebViewFrameRenderer.ensureSlowWholeDocumentDrawEnabled()
                                    WebView(ctx).apply {
                                        setBackgroundColor(AndroidColor.BLACK)
                                        isVerticalScrollBarEnabled = false
                                        isHorizontalScrollBarEnabled = false
                                        overScrollMode = WebView.OVER_SCROLL_NEVER
                                        setInitialScale(0)
                                        layoutParams = ViewGroup.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT
                                        )
                                        getSettings().apply {
                                            javaScriptEnabled = true
                                            domStorageEnabled = false
                                            allowFileAccess = true
                                            allowContentAccess = false
                                            useWideViewPort = true
                                            loadWithOverviewMode = true
                                            setSupportZoom(false)
                                            builtInZoomControls = false
                                            displayZoomControls = false
                                            cacheMode = WebSettings.LOAD_NO_CACHE
                                        }
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                                runCatching {
                                                    setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
                                                }
                                            }
                                            webChromeClient = object : WebChromeClient() {
                                                override fun onConsoleMessage(cm: ConsoleMessage?): Boolean {
                                                    if (cm != null && cm.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                                        jsErrorBanner = "JS(L${cm.lineNumber()}): ${cm.message()}"
                                                    }
                                                    return super.onConsoleMessage(cm)
                                                }
                                            }
                                            webViewClient = object : WebViewClient() {
                                                override fun shouldOverrideUrlLoading(
                                                    view: WebView?,
                                                    request: WebResourceRequest?
                                                ): Boolean = true

                                                override fun shouldInterceptRequest(
                                                    view: WebView?,
                                                    request: WebResourceRequest?
                                                ): WebResourceResponse? {
                                                    return GlbAssetRepository.interceptWebViewRequest(ctx, request)
                                                        ?: MediaVaultRepository.interceptWebViewRequest(ctx, request)
                                                        ?: ImageAssetRepository.interceptWebViewRequest(ctx, request)
                                                        ?: VideoClipRepository.interceptWebViewRequest(ctx, request)
                                                        ?: super.shouldInterceptRequest(view, request)
                                                }

                                                override fun onPageFinished(view: WebView?, url: String?) {
                                                    val wv = view ?: return
                                                    if (rendererCrashed || webViewRef !== wv) return
                                                    val hasGlbAssets = previewPlan.htmlDocument.contains(".glb", ignoreCase = true)
                                                    if (!hasGlbAssets) {
                                                        waitingForModels = false
                                                        applyInitialPreviewHooks(wv)
                                                        pageLoaded = true
                                                        return
                                                    }
                                                    wv.evaluateJavascript("window.__toonforgeReady === false") { raw ->
                                                        if (rendererCrashed || webViewRef !== wv) return@evaluateJavascript
                                                        if (raw == "true") {
                                                            waitingForModels = true
                                                            asyncReadyCheckNonce++
                                                        } else {
                                                            waitingForModels = false
                                                            applyInitialPreviewHooks(wv)
                                                            pageLoaded = true
                                                        }
                                                    }
                                                }

                                                override fun onRenderProcessGone(
                                                    view: WebView?,
                                                    detail: RenderProcessGoneDetail?
                                                ): Boolean {
                                                    val didCrash = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                                        detail?.didCrash() == true
                                                    } else {
                                                        true
                                                    }
                                                    rendererCrashed = true
                                                    isPlaying = false
                                                    pageLoaded = false
                                                    jsErrorBanner = "Nag-crash ang Preview WebView renderer (didCrash=$didCrash). Pindutin ang Reload Preview para magsimula ulit."
                                                    DiagnosticLogBuffer.record(
                                                        "PREVIEW_WEBVIEW",
                                                        "Preview WebView renderer process gone (didCrash=$didCrash)",
                                                        isError = true
                                                    )
                                                    runCatching {
                                                        (view?.parent as? ViewGroup)?.removeView(view)
                                                        view?.stopLoading()
                                                        view?.destroy()
                                                    }
                                                    if (webViewRef === view) {
                                                        webViewRef = null
                                                    }
                                                    return true
                                                }
                                            }
                                            webViewRef = this
                                        }
                                    },
                                    update = { wv ->
                                        if (rendererCrashed) return@AndroidView
                                        if (imageRequestKey.isNotEmpty() && resolvedImagesKey != imageRequestKey) {
                                            return@AndroidView
                                        }
                                        if (videoRequestKey.isNotEmpty() && resolvedVideosKey != videoRequestKey) {
                                            return@AndroidView
                                        }
                                        webViewRef = wv
                                        val activeImages = if (imageRequestKey.isNotEmpty()) resolvedSceneImages else emptyMap()
                                        val activeVideos = if (videoRequestKey.isNotEmpty()) resolvedSceneVideos else emptyMap()
                                        val newDocKey = "${webViewReloadNonce}_${previewPlan.htmlDocument.hashCode()}_${previewPlan.aspectRatioKey}_${resolved3dTier.storageKey}_${resolvedImagesKey.hashCode()}_${resolvedVideosKey.hashCode()}_$vaultSig"
                                        if (loadedDocKey != newDocKey) {
                                            loadedDocKey = newDocKey
                                            pageLoaded = false
                                            waitingForModels = false
                                            jsErrorBanner = null
                                            lastAppliedTimingsKey = null
                                            val prepared = WebViewFrameRenderer.prepareHtmlForWebView(
                                                htmlDocument = previewPlan.htmlDocument,
                                                safe3dTier = resolved3dTier,
                                                sceneImagesDataUrls = activeImages,
                                                sceneVideos = activeVideos,
                                                vaultEntries = mediaVaultEntries
                                            )
                                            wv.loadDataWithBaseURL(
                                                WebViewFrameRenderer.ASSET_BASE_URL,
                                                prepared,
                                                "text/html",
                                                "UTF-8",
                                                null
                                            )
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )
                            }

                            if (!pageLoaded && !rendererCrashed) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(Color.Black.copy(alpha = 0.55f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        CircularProgressIndicator(color = ForgeCoral)
                                        if (waitingForModels) {
                                            Text(
                                                text = "Loading 3D models...",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = Color.White
                                            )
                                        }
                                    }
                                }
                            } else if (rendererCrashed) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(Color.Black.copy(alpha = 0.85f))
                                        .padding(20.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.ErrorOutline,
                                            contentDescription = "Preview renderer crashed",
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(36.dp)
                                        )
                                        Text(
                                            text = "WebView Renderer Crashed",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White
                                        )
                                        Button(
                                            onClick = {
                                                rendererCrashed = false
                                                pageLoaded = false
                                                jsErrorBanner = null
                                                loadedDocKey = null
                                                lastAppliedTimingsKey = null
                                                webViewReloadNonce++
                                            },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = ForgeCoral,
                                                contentColor = Color(0xFF07080B)
                                            ),
                                            modifier = Modifier.testTag("preview_reload_button")
                                        ) {
                                            Icon(Icons.Rounded.Replay, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Reload Preview", fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }

                            // WYSIWYG Live Caption Overlay (completely hidden when burnCaptionsEnabled == false)
                            if (settings.burnCaptionsEnabled && pageLoaded && !rendererCrashed && activeScene != null) {
                                PreviewBurnedCaptionOverlay(
                                    scene = activeScene,
                                    currentTimeSec = currentTimeSec,
                                    captionStyle = settings.captionStyle,
                                    isLandscape = isLandscapePreview,
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(
                                            horizontal = 16.dp,
                                            vertical = if (isLandscapePreview) 14.dp else 28.dp
                                        )
                                        .testTag("preview_burned_caption_overlay")
                                )
                            }
                        }
                    }
            }

            if (!jsErrorBanner.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = "JS error",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = jsErrorBanner.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Playback + Seek Controls
            Card(
                colors = CardDefaults.cardColors(containerColor = StudioSurfaceElevated),
                border = BorderStroke(1.dp, StudioOutline),
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            IconButton(
                                onClick = {
                                    isPlaying = false
                                    currentTimeSec = 0.0
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("preview_restart_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Replay,
                                    contentDescription = "Restart preview",
                                    tint = TextSecondary
                                )
                            }

                            IconButton(
                                onClick = {
                                    isPlaying = false
                                    val prevIdx = ((activeScene?.sceneNumber ?: 1) - 2)
                                        .coerceIn(0, previewPlan.scenes.lastIndex)
                                    currentTimeSec = previewPlan.scenes[prevIdx].startSec
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("preview_prev_scene_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SkipPrevious,
                                    contentDescription = "Previous scene",
                                    tint = Color.White
                                )
                            }

                            Surface(
                                onClick = {
                                    if (!isPlaying && currentTimeSec >= previewPlan.totalDurationSec - 0.05) {
                                        currentTimeSec = 0.0
                                    }
                                    isPlaying = !isPlaying
                                },
                                color = ForgeCoral,
                                shape = CircleShape,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("preview_play_pause_button")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = if (isPlaying) "Pause preview" else "Play preview",
                                        tint = Color.White,
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                            }

                            IconButton(
                                onClick = {
                                    isPlaying = false
                                    val nextIdx = (activeScene?.sceneNumber ?: 1)
                                        .coerceIn(0, previewPlan.scenes.lastIndex)
                                    currentTimeSec = previewPlan.scenes[nextIdx].startSec
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("preview_next_scene_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SkipNext,
                                    contentDescription = "Next scene",
                                    tint = Color.White
                                )
                            }
                        }

                        Text(
                            text = "${String.format(Locale.US, "%.1f", currentTimeSec)}s / ${String.format(Locale.US, "%.1f", previewPlan.totalDurationSec)}s",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = ForgeCyan,
                            modifier = Modifier.testTag("preview_time_readout")
                        )
                    }

                    Slider(
                        value = currentTimeSec.toFloat().coerceIn(0f, previewPlan.totalDurationSec.toFloat()),
                        onValueChange = { newSec ->
                            isPlaying = false
                            currentTimeSec = newSec.toDouble()
                        },
                        valueRange = 0f..previewPlan.totalDurationSec.toFloat().coerceAtLeast(0.5f),
                        colors = SliderDefaults.colors(
                            thumbColor = ForgeCoral,
                            activeTrackColor = ForgeCoral,
                            inactiveTrackColor = StudioOutline
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("preview_seek_slider")
                    )
                }
            }

            // Current Scene Number & Narration Card
            if (activeScene != null) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = StudioSurface),
                    border = BorderStroke(1.dp, ForgeCyan.copy(alpha = 0.4f)),
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("preview_scene_info_card")
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    color = ForgeCoral.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, ForgeCoral.copy(alpha = 0.5f))
                                ) {
                                    Text(
                                        text = "Scene ${activeScene.sceneNumber} / ${previewPlan.scenes.size}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = ForgeCoral,
                                        modifier = Modifier
                                            .padding(horizontal = 8.dp, vertical = 4.dp)
                                            .testTag("preview_scene_number_label")
                                    )
                                }
                                Surface(
                                    color = ForgeCyan.copy(alpha = 0.14f),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = activeScene.speaker.uppercase(Locale.US),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = ForgeCyan,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                            Text(
                                text = "${String.format(Locale.US, "%.1f", activeScene.startSec)}s – ${String.format(Locale.US, "%.1f", activeScene.endSec)}s",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )
                        }
                        Text(
                            text = activeScene.narration.ifBlank { "(No narration text for this scene)" },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.testTag("preview_scene_narration_text")
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun EmptyPreviewCard(onOpenStudioTab: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(1.dp, StudioOutline),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 24.dp)
            .testTag("preview_empty_card")
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(ForgeCoral.copy(alpha = 0.14f))
                    .border(1.dp, ForgeCoral.copy(alpha = 0.35f), RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Code,
                    contentDescription = null,
                    tint = ForgeCoral,
                    modifier = Modifier.size(28.dp)
                )
            }
            Text(
                text = "No Storyboard Loaded",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Paste an HTML/SVG storyboard or JSON script in the Studio tab first, then open Preview to scrub scenes and inspect animations.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
            Button(
                onClick = onOpenStudioTab,
                colors = ButtonDefaults.buttonColors(
                    containerColor = ForgeCoral,
                    contentColor = Color(0xFF07080B)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("Go to Studio", color = Color(0xFF07080B), fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun PreviewBurnedCaptionOverlay(
    scene: PreviewSceneSpan,
    currentTimeSec: Double,
    captionStyle: CaptionStylePreset,
    isLandscape: Boolean,
    modifier: Modifier = Modifier
) {
    val words = remember(scene.sceneNumber, scene.narration, scene.wordTimings) {
        val sanitized = KaraokeCaptionRenderer.sanitizeCaptionWordTimings(scene.wordTimings)
        if (sanitized.isNotEmpty()) {
            sanitized.map { it.copy(word = it.word.uppercase(Locale.US)) }
        } else {
            val tokens = KaraokeCaptionRenderer.extractCleanCaptionTokens(scene.narration)
            val spanMs = (scene.durationSec * 1000.0).coerceAtLeast(250.0)
            val stepMs = if (tokens.isEmpty()) spanMs else spanMs / tokens.size.toDouble()
            val startMs = scene.startSec * 1000.0
            tokens.mapIndexed { idx, token ->
                WordTiming(
                    word = token.uppercase(Locale.US),
                    startMs = startMs + idx * stepMs,
                    endMs = startMs + (idx + 1) * stepMs
                )
            }
        }
    }
    if (words.isEmpty()) return

    val currentMs = currentTimeSec * 1000.0
    val activeIdx = words.indexOfFirst { currentMs >= it.startMs && currentMs <= it.endMs }
        .let { if (it == -1) words.indexOfLast { w -> currentMs >= w.startMs }.coerceAtLeast(0) else it }
    val chunkSize = 2
    val startIdx = (activeIdx / chunkSize) * chunkSize
    val endIdx = (startIdx + chunkSize).coerceAtMost(words.size)
    val visible = words.subList(startIdx, endIdx)

    val pillShape = RoundedCornerShape(
        when (captionStyle.pillStyle) {
            CaptionPillStyle.SOLID_DARK -> 10.dp
            CaptionPillStyle.ACCENT_BORDER -> 8.dp
            else -> 7.dp
        }
    )
    val boxMod = if (captionStyle.pillStyle == CaptionPillStyle.NONE) {
        modifier.padding(horizontal = 8.dp, vertical = 4.dp)
    } else {
        modifier
            .clip(pillShape)
            .background(Color(captionStyle.pillFillArgb))
            .border(
                width = if (captionStyle.pillStyle == CaptionPillStyle.ACCENT_BORDER) 1.5.dp else 1.dp,
                color = Color(captionStyle.pillBorderArgb),
                shape = pillShape
            )
            .padding(horizontal = 10.dp, vertical = 5.dp)
    }

    val fontSp = (if (isLandscape) 12f else 15f) * captionStyle.fontSizeScale
    Box(modifier = boxMod, contentAlignment = Alignment.Center) {
        Text(
            text = buildAnnotatedString {
                visible.forEachIndexed { localIdx, wt ->
                    if (localIdx > 0) append(" ")
                    val globalIdx = startIdx + localIdx
                    val isActive = globalIdx == activeIdx
                    withStyle(
                        SpanStyle(
                            color = if (isActive) {
                                Color(captionStyle.highlightColorArgb)
                            } else {
                                Color(captionStyle.textColorArgb)
                            }
                        )
                    ) {
                        append(wt.word)
                    }
                }
            },
            textAlign = TextAlign.Center,
            style = TextStyle(
                fontSize = fontSp.sp,
                fontWeight = FontWeight.ExtraBold,
                shadow = Shadow(
                    color = Color(captionStyle.strokeColorArgb),
                    offset = Offset(1.5f, 2f),
                    blurRadius = 3f
                )
            ),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

internal object PreviewViewportScaler {
    fun targetWidth(ratioKey: String): Float = when (VideoAspectRatio.fromRaw(ratioKey)) {
        VideoAspectRatio.LANDSCAPE_16_9 -> 1920f
        VideoAspectRatio.CLASSIC_4_3 -> 1440f
        VideoAspectRatio.PORTRAIT_3_4,
        VideoAspectRatio.PORTRAIT_9_16 -> 1080f
    }

    fun targetHeight(ratioKey: String): Float = when (VideoAspectRatio.fromRaw(ratioKey)) {
        VideoAspectRatio.LANDSCAPE_16_9,
        VideoAspectRatio.CLASSIC_4_3 -> 1080f
        VideoAspectRatio.PORTRAIT_3_4 -> 1440f
        VideoAspectRatio.PORTRAIT_9_16 -> 1920f
    }

    fun targetWidth(isVertical9x16: Boolean): Float =
        targetWidth(if (isVertical9x16) VideoAspectRatio.PORTRAIT_9_16.ratioKey else VideoAspectRatio.LANDSCAPE_16_9.ratioKey)

    fun targetHeight(isVertical9x16: Boolean): Float =
        targetHeight(if (isVertical9x16) VideoAspectRatio.PORTRAIT_9_16.ratioKey else VideoAspectRatio.LANDSCAPE_16_9.ratioKey)

    fun computeFitScale(
        containerW: Int,
        containerH: Int,
        targetW: Float,
        targetH: Float
    ): Float {
        if (containerW <= 0 || containerH <= 0 || targetW <= 0f || targetH <= 0f) return 1f
        return minOf(containerW.toFloat() / targetW, containerH.toFloat() / targetH)
    }

    fun buildViewportScaleScript(
        isVertical9x16: Boolean,
        containerW: Int,
        containerH: Int,
        density: Float,
        currentTimeSec: Double
    ): String = buildViewportScaleScript(
        ratioKey = if (isVertical9x16) VideoAspectRatio.PORTRAIT_9_16.ratioKey else VideoAspectRatio.LANDSCAPE_16_9.ratioKey,
        containerW = containerW,
        containerH = containerH,
        density = density,
        currentTimeSec = currentTimeSec
    )

    fun buildViewportScaleScript(
        ratioKey: String,
        containerW: Int,
        containerH: Int,
        density: Float,
        currentTimeSec: Double
    ): String {
        val resolved = VideoAspectRatio.fromRaw(ratioKey)
        val targetW = resolved.width.toFloat()
        val targetH = resolved.height.toFloat()
        val fitScale = computeFitScale(containerW, containerH, targetW, targetH)
        val safeDensity = density.coerceAtLeast(1f)
        val ratioArg = "'${resolved.ratioKey}'"
        val targetWInt = targetW.toInt()
        val targetHInt = targetH.toInt()
        val fitScaleStr = String.format(Locale.US, "%.6f", fitScale)
        val densityStr = String.format(Locale.US, "%.4f", safeDensity)
        val formattedTime = String.format(Locale.US, "%.4f", currentTimeSec.coerceAtLeast(0.0))

        return """
            (function(){
              try {
                if (typeof window.setAspectRatio === 'function') {
                  window.setAspectRatio($ratioArg);
                }
                var vp = document.querySelector('meta[name="viewport"]');
                if (!vp) {
                  vp = document.createElement('meta');
                  vp.setAttribute('name', 'viewport');
                  if (document.head) document.head.appendChild(vp);
                }
                if (vp) {
                  vp.setAttribute('content', 'width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no');
                }
                document.documentElement.style.margin = '0';
                document.documentElement.style.padding = '0';
                document.documentElement.style.overflow = 'hidden';
                if (document.body) {
                  document.body.style.margin = '0';
                  document.body.style.padding = '0';
                  document.body.style.overflow = 'hidden';
                }
                function applyScaleAndRender() {
                  if (!document.body) return;
                  var dpr = window.devicePixelRatio || $densityStr;
                  var cssBoxW = $containerW > 0 ? ($containerW / dpr) : (window.innerWidth || $targetWInt);
                  var cssBoxH = $containerH > 0 ? ($containerH / dpr) : (window.innerHeight || $targetHInt);
                  document.body.style.zoom = '1';
                  var contentW = Math.max(
                    document.documentElement.scrollWidth || 0,
                    document.body.scrollWidth || 0
                  );
                  var contentH = Math.max(
                    document.documentElement.scrollHeight || 0,
                    document.body.scrollHeight || 0
                  );
                  var els = document.querySelectorAll('canvas, svg');
                  for (var i = 0; i < els.length; i++) {
                    var r = els[i].getBoundingClientRect();
                    if (r && r.width > contentW) contentW = r.width;
                    if (r && r.height > contentH) contentH = r.height;
                  }
                  var appliedZoom = 1;
                  if (contentW > cssBoxW * 1.02 || contentH > cssBoxH * 1.02) {
                    var refW = Math.max(contentW, $targetWInt);
                    var refH = Math.max(contentH, $targetHInt);
                    appliedZoom = Math.min(cssBoxW / refW, cssBoxH / refH);
                  } else {
                    var requestedScale = $fitScaleStr;
                    var cssScale = requestedScale / dpr;
                    if (contentW >= $targetWInt * 0.9 && cssScale > 0 && cssScale < 1) {
                      appliedZoom = cssScale;
                    }
                  }
                  document.body.style.zoom = String(appliedZoom);
                  var tNow = $formattedTime;
                  if (typeof window.seekToTime === 'function') {
                    window.seekToTime(tNow);
                  }
                  if (typeof window.render === 'function') {
                    try { window.render(tNow); } catch(_e) {}
                  }
                }
                applyScaleAndRender();
                if (typeof requestAnimationFrame === 'function') {
                  requestAnimationFrame(applyScaleAndRender);
                }
              } catch (_err) {}
            })();
        """.trimIndent()
    }
}

