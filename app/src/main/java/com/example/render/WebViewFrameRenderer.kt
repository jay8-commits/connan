package com.example.render

import android.annotation.SuppressLint
import android.app.Presentation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONTokener
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

class WebViewRenderProcessGoneException(
    val timeSec: Double,
    val recentErrors: List<String>,
    message: String
) : RuntimeException(message)

class WebViewJsException(
    val timeSec: Double,
    val jsError: String,
    val recentErrors: List<String>,
    message: String
) : RuntimeException(message)

class WebViewFrameTimeoutException(
    val timeSec: Double,
    val recentErrors: List<String>,
    message: String
) : RuntimeException(message)

/**
 * Offscreen 1080x1920 / 1920x1080 deterministic WebView frame renderer that drives
 * `window.seekToTime(seconds)` frame-by-frame for [DeterministicVideoExporter].
 * Keeps hardware acceleration (`View.LAYER_TYPE_HARDWARE` + `Presentation` + `PixelCopy`)
 * active for GPU/WebGL Three.js canvases and waits for `requestAnimationFrame` completion.
 */
class WebViewFrameRenderer private constructor(
    private val width: Int,
    private val height: Int
) : Closeable {

    companion object {
        private const val TAG = "WebViewFrameRenderer"
        const val ASSET_BASE_URL = "file:///android_asset/"
        private const val THREE_JS_SCRIPT_TAG = "<script src=\"three.min.js\"></script>"
        private const val WEBGL_PRESERVE_BUFFER_SHIM = """<script>(function(){if(window.__tfWebGlPatched)return;window.__tfWebGlPatched=true;var orig=HTMLCanvasElement.prototype.getContext;HTMLCanvasElement.prototype.getContext=function(t,a){if(t==='webgl'||t==='webgl2'||t==='experimental-webgl'){var m={};if(a&&typeof a==='object'){for(var k in a){if(Object.prototype.hasOwnProperty.call(a,k))m[k]=a[k];}}m.preserveDrawingBuffer=true;return orig.call(this,t,m);}return orig.call(this,t,a);};})();</script>"""

        private val requestCounter = AtomicLong(1L)
        @Volatile
        private var slowWholeDocEnabled = false

        private const val PER_FRAME_TIMEOUT_MS = 10_000L
        private const val MAX_RECENT_JS_ERRORS = 8

        fun buildSetSceneTimingsScript(durationsSec: List<Double>): String {
            val formatted = durationsSec.joinToString(",") { sec ->
                String.format(java.util.Locale.US, "%.4f", sec.coerceAtLeast(0.05))
            }
            return "if(window.setSceneTimings){window.setSceneTimings([$formatted]);}"
        }

        fun buildSetAspectRatioScript(ratioKey: String): String {
            val safeRatio = ratioKey.trim().replace("'", "").replace("\"", "")
            return "if(typeof window.setAspectRatio==='function'){window.setAspectRatio('$safeRatio');}"
        }

        fun buildLoadEpisodeJsonScript(episodeJson: String): String {
            val quotedJson = org.json.JSONObject.quote(episodeJson)
            return "if(typeof window.loadEpisodeJSON==='function'){window.loadEpisodeJSON($quotedJson);}"
        }

        fun buildSeekToTimeScript(seconds: Double): String {
            val formattedSec = String.format(java.util.Locale.US, "%.2f", seconds.coerceAtLeast(0.0))
            return "if(typeof window.seekToTime==='function'){window.seekToTime($formattedSec);}"
        }

        fun wrapStatementWithErrorCapture(statement: String): String {
            return "(function(){try{$statement;return 'OK';}catch(e){return 'ERR:'+(e&&e.message?e.message:String(e));}})();"
        }

        fun decodeEvalJsResult(raw: String?): String {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty() || trimmed == "null" || trimmed == "undefined") return ""
            return runCatching {
                when (val parsed = JSONTokener(trimmed).nextValue()) {
                    is String -> parsed
                    else -> parsed?.toString().orEmpty()
                }
            }.getOrElse {
                trimmed.removeSurrounding("\"")
            }
        }

        /**
         * Prepares Custom HTML for offline asset loading via `loadDataWithBaseURL("file:///android_asset/", ...)`:
         * - Automatically injects `<script src="three.min.js"></script>` before `</head>` if the HTML
         *   references `THREE.` and does not already include `three.min.js`.
         * - Ensures WebGL `preserveDrawingBuffer: true` is enforced before user scripts execute so
         *   `PixelCopy.request(...)` captures Three.js / WebGL frames reliably without blank buffers.
         */
        fun prepareHtmlForWebView(htmlDocument: String): String {
            val trimmed = htmlDocument.trim()
            if (trimmed.isEmpty()) return htmlDocument

            val referencesThree = htmlDocument.contains("THREE.")
            val hasThreeScript = htmlDocument.contains("three.min.js", ignoreCase = true)
            val usesWebGl = referencesThree || htmlDocument.contains("webgl", ignoreCase = true)
            val hasWebGlShim = htmlDocument.contains("__tfWebGlPatched")

            val headInjections = buildString {
                if (usesWebGl && !hasWebGlShim) {
                    append(WEBGL_PRESERVE_BUFFER_SHIM)
                    append('\n')
                }
                if (referencesThree && !hasThreeScript) {
                    append(THREE_JS_SCRIPT_TAG)
                    append('\n')
                }
            }
            if (headInjections.isEmpty()) return htmlDocument

            val closeHeadIdx = htmlDocument.indexOf("</head>", ignoreCase = true)
            if (closeHeadIdx >= 0) {
                return htmlDocument.substring(0, closeHeadIdx) +
                    headInjections +
                    htmlDocument.substring(closeHeadIdx)
            }

            val bodyOpenIdx = htmlDocument.indexOf("<body", ignoreCase = true)
            if (bodyOpenIdx >= 0) {
                return htmlDocument.substring(0, bodyOpenIdx) +
                    "<head>\n$headInjections</head>\n" +
                    htmlDocument.substring(bodyOpenIdx)
            }

            return "$headInjections$htmlDocument"
        }

        @SuppressLint("SetJavaScriptEnabled")
        suspend fun create(
            context: Context,
            htmlDocument: String,
            width: Int = 1080,
            height: Int = 1920,
            sceneDurationsSec: List<Double> = emptyList(),
            aspectRatioKey: String = "",
            episodeJson: String = ""
        ): WebViewFrameRenderer = withContext(Dispatchers.Main.immediate) {
            if (!slowWholeDocEnabled) {
                runCatching { WebView.enableSlowWholeDocumentDraw() }
                slowWholeDocEnabled = true
            }

            val renderer = WebViewFrameRenderer(width, height)
            renderer.initializeOnMain(context, htmlDocument, sceneDurationsSec, aspectRatioKey, episodeJson)
            renderer
        }
    }

    private var webView: WebView? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var presentation: Presentation? = null
    private var useHardwarePresentation: Boolean = false
    @Volatile
    private var rendererCrashed: Boolean = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pendingRafLatches = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val jsErrorLock = Any()
    private val recentJsErrors = ArrayDeque<String>(MAX_RECENT_JS_ERRORS)

    fun recordJsError(message: String) {
        val clean = message.replace('\n', ' ').trim()
        if (clean.isEmpty()) return
        synchronized(jsErrorLock) {
            if (recentJsErrors.size >= MAX_RECENT_JS_ERRORS) {
                recentJsErrors.removeFirst()
            }
            recentJsErrors.addLast(clean)
        }
        Log.w(TAG, clean)
    }

    fun getRecentJsErrors(): List<String> = synchronized(jsErrorLock) {
        recentJsErrors.toList()
    }

    private inner class RafJsBridge {
        @JavascriptInterface
        fun onRafDone(token: String) {
            pendingRafLatches.remove(token)?.complete(Unit)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun initializeOnMain(
        context: Context,
        htmlDocument: String,
        sceneDurationsSec: List<Double> = emptyList(),
        aspectRatioKey: String = "",
        episodeJson: String = ""
    ) {
        val pageFinished = CompletableDeferred<Unit>()
        val preparedHtml = prepareHtmlForWebView(htmlDocument)

        // Create hardware-accelerated offscreen VirtualDisplay + Presentation surface
        val displayContext: Context = tryCreateHardwarePresentationContext(context) ?: context

        val wv = WebView(displayContext).apply {
            setBackgroundColor(Color.BLACK)
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setInitialScale(100)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = false
                allowFileAccess = true
                allowContentAccess = false
                useWideViewPort = true
                loadWithOverviewMode = true
                cacheMode = WebSettings.LOAD_NO_CACHE
                builtInZoomControls = false
                displayZoomControls = false
            }
            addJavascriptInterface(RafJsBridge(), "__tfBridge")
            layoutParams = ViewGroup.LayoutParams(width, height)
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                    if (consoleMessage != null) {
                        val level = consoleMessage.messageLevel()
                        val msg = consoleMessage.message().orEmpty()
                        if (level == ConsoleMessage.MessageLevel.ERROR ||
                            msg.contains("Uncaught", ignoreCase = true) ||
                            msg.contains("TypeError", ignoreCase = true) ||
                            msg.contains("ReferenceError", ignoreCase = true) ||
                            msg.contains("SyntaxError", ignoreCase = true)
                        ) {
                            recordJsError("Console(L${consoleMessage.lineNumber()}): $msg")
                        }
                    }
                    return super.onConsoleMessage(consoleMessage)
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean = true

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (!pageFinished.isCompleted) {
                        pageFinished.complete(Unit)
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
                    recordJsError("WebView renderer process gone (didCrash=$didCrash)")
                    Log.e(TAG, "Offscreen WebView renderer process gone (didCrash=$didCrash)")
                    if (!pageFinished.isCompleted) {
                        pageFinished.complete(Unit)
                    }
                    pendingRafLatches.values.forEach { it.cancel() }
                    pendingRafLatches.clear()
                    runCatching {
                        (view?.parent as? ViewGroup)?.removeView(view)
                        view?.stopLoading()
                        view?.destroy()
                    }
                    if (webView === view) {
                        webView = null
                    }
                    return true
                }
            }
        }
        webView = wv

        if (useHardwarePresentation && presentation != null) {
            wv.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            runCatching {
                presentation?.setContentView(wv)
                presentation?.show()
            }.onFailure { err ->
                Log.e(TAG, "Failed to attach/show hardware Presentation surface: ${err.message}", err)
            }
        } else {
            Log.w(TAG, "Hardware Presentation unavailable (API=${Build.VERSION.SDK_INT}); using default layer")
            wv.setLayerType(View.LAYER_TYPE_NONE, null)
        }

        layoutWebView(wv)
        wv.loadDataWithBaseURL(ASSET_BASE_URL, preparedHtml, "text/html", "UTF-8", null)

        withTimeoutOrNull(12_000L) {
            pageFinished.await()
        }
        if (rendererCrashed) {
            throw WebViewRenderProcessGoneException(
                timeSec = 0.0,
                recentErrors = getRecentJsErrors(),
                message = "Nag-crash ang WebView bago magsimula ang pag-render."
            )
        }
        layoutWebView(wv)
        awaitReadyFlag(wv)
        if (rendererCrashed) {
            throw WebViewRenderProcessGoneException(
                timeSec = 0.0,
                recentErrors = getRecentJsErrors(),
                message = "Nag-crash ang WebView habang hinihintay ang storyboard."
            )
        }
        if (episodeJson.isNotBlank()) {
            evaluateLoadEpisodeJsonOnWebView(wv, episodeJson)
        }
        if (aspectRatioKey.isNotBlank()) {
            evaluateAspectRatioOnWebView(wv, aspectRatioKey)
        }
        if (sceneDurationsSec.isNotEmpty()) {
            evaluateSceneTimingsOnWebView(wv, sceneDurationsSec)
        }
        awaitNextAnimationFrame(wv)
        awaitVisualCommit(wv)
    }

    suspend fun loadEpisodeJson(episodeJson: String) = withContext(Dispatchers.Main.immediate) {
        val wv = webView ?: return@withContext
        if (episodeJson.isBlank()) return@withContext
        evaluateLoadEpisodeJsonOnWebView(wv, episodeJson)
        wv.invalidate()
        awaitNextAnimationFrame(wv)
        awaitVisualCommit(wv)
    }

    suspend fun setAspectRatio(ratioKey: String) = withContext(Dispatchers.Main.immediate) {
        val wv = webView ?: return@withContext
        if (ratioKey.isBlank()) return@withContext
        evaluateAspectRatioOnWebView(wv, ratioKey)
        wv.invalidate()
        awaitNextAnimationFrame(wv)
        awaitVisualCommit(wv)
    }

    suspend fun setSceneTimings(durationsSec: List<Double>) = withContext(Dispatchers.Main.immediate) {
        val wv = webView ?: return@withContext
        if (durationsSec.isEmpty()) return@withContext
        evaluateSceneTimingsOnWebView(wv, durationsSec)
        wv.invalidate()
        awaitNextAnimationFrame(wv)
        awaitVisualCommit(wv)
    }

    private suspend fun evaluateJsCapturingErrors(wv: WebView, label: String, js: String): String {
        val raw = suspendCancellableCoroutine<String?> { cont ->
            wv.evaluateJavascript(js) { value ->
                if (cont.isActive) cont.resume(value)
            }
        }
        val decoded = decodeEvalJsResult(raw)
        if (decoded.startsWith("ERR:")) {
            recordJsError("$label -> ${decoded.removePrefix("ERR:")}")
        }
        return decoded
    }

    private suspend fun evaluateLoadEpisodeJsonOnWebView(wv: WebView, episodeJson: String) {
        val js = wrapStatementWithErrorCapture(buildLoadEpisodeJsonScript(episodeJson))
        evaluateJsCapturingErrors(wv, "loadEpisodeJSON", js)
    }

    private suspend fun evaluateAspectRatioOnWebView(wv: WebView, ratioKey: String) {
        val js = wrapStatementWithErrorCapture(buildSetAspectRatioScript(ratioKey))
        evaluateJsCapturingErrors(wv, "setAspectRatio", js)
    }

    private suspend fun evaluateSceneTimingsOnWebView(wv: WebView, durationsSec: List<Double>) {
        val js = wrapStatementWithErrorCapture(buildSetSceneTimingsScript(durationsSec))
        evaluateJsCapturingErrors(wv, "setSceneTimings", js)
    }

    private fun tryCreateHardwarePresentationContext(context: Context): Context? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        return runCatching {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
                ?: return null
            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3).apply {
                setOnImageAvailableListener({ r ->
                    runCatching { r.acquireLatestImage()?.close() }
                }, mainHandler)
            }
            val vd = dm.createVirtualDisplay(
                "ToonForgeOffscreenWeb",
                width,
                height,
                160,
                reader.surface,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
            )
            val displayCtx = context.createDisplayContext(vd.display)
            val pres = Presentation(displayCtx, vd.display)
            imageReader = reader
            virtualDisplay = vd
            presentation = pres
            useHardwarePresentation = true
            displayCtx
        }.getOrElse { err ->
            Log.e(TAG, "Failed to create VirtualDisplay/Presentation for hardware WebGL: ${err.message}", err)
            tearDownHardwarePresentation()
            null
        }
    }

    private fun tearDownHardwarePresentation() {
        useHardwarePresentation = false
        runCatching { presentation?.dismiss() }
        presentation = null
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
    }

    private fun layoutWebView(wv: WebView) {
        val wSpec = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
        val hSpec = View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        wv.measure(wSpec, hSpec)
        wv.layout(0, 0, width, height)
    }

    private suspend fun awaitReadyFlag(wv: WebView) {
        for (attempt in 0 until 20) {
            val ready = suspendCancellableCoroutine<Boolean> { cont ->
                wv.evaluateJavascript(
                    "Boolean(window.__toonforgeReady) || (document.readyState === 'complete' && (typeof window.seekToTime === 'function' || (document.body && document.body.children.length > 0)))"
                ) { raw ->
                    if (cont.isActive) cont.resume(raw == "true")
                }
            }
            if (ready) return
            kotlinx.coroutines.delay(25L)
        }
    }

    private suspend fun awaitNextAnimationFrame(wv: WebView) {
        val token = "raf_${requestCounter.getAndIncrement()}"
        val latch = CompletableDeferred<Unit>()
        pendingRafLatches[token] = latch
        wv.evaluateJavascript(
            "(function(){requestAnimationFrame(function(){if(window.__tfBridge&&window.__tfBridge.onRafDone){window.__tfBridge.onRafDone('$token');}});})();",
            null
        )
        withTimeoutOrNull(450L) {
            latch.await()
        }
        pendingRafLatches.remove(token)
    }

    private suspend fun seekAndAwaitAnimationFrame(
        wv: WebView,
        seconds: Double,
        formattedSec: String
    ) {
        val token = "raf_${requestCounter.getAndIncrement()}"
        val latch = CompletableDeferred<Unit>()
        pendingRafLatches[token] = latch
        val js = "(function(){" +
            "try{" +
            "if(typeof window.seekToTime!=='function'){return 'ERR:MISSING_SEEK';}" +
            "window.seekToTime($formattedSec);" +
            "}catch(e){" +
            "return 'ERR:THROW:'+(e&&e.message?e.message:String(e));" +
            "}" +
            "requestAnimationFrame(function(){" +
            "if(window.__tfBridge&&window.__tfBridge.onRafDone){window.__tfBridge.onRafDone('$token');}" +
            "});" +
            "return 'OK';" +
            "})();"

        val evalResult = evaluateJsCapturingErrors(wv, "seekToTime($formattedSec)", js)
        if (evalResult == "ERR:MISSING_SEEK") {
            pendingRafLatches.remove(token)
            val errMsg = "Walang window.seekToTime function sa HTML (t=${formattedSec}s)."
            recordJsError(errMsg)
            throw WebViewJsException(
                timeSec = seconds,
                jsError = "window.seekToTime is not defined",
                recentErrors = getRecentJsErrors(),
                message = errMsg
            )
        }
        if (evalResult.startsWith("ERR:THROW:")) {
            pendingRafLatches.remove(token)
            val jsErr = evalResult.removePrefix("ERR:THROW:").ifBlank { "Unknown JavaScript exception" }
            val errMsg = "May JS error sa window.seekToTime sa t=${formattedSec}s: $jsErr"
            recordJsError(errMsg)
            throw WebViewJsException(
                timeSec = seconds,
                jsError = jsErr,
                recentErrors = getRecentJsErrors(),
                message = errMsg
            )
        }

        withTimeoutOrNull(450L) {
            latch.await()
        }
        pendingRafLatches.remove(token)
    }

    suspend fun renderFrameAt(seconds: Double, targetBitmap: Bitmap): Boolean =
        withContext(Dispatchers.Main.immediate) {
            currentCoroutineContext().ensureActive()
            val formattedSec = String.format(java.util.Locale.US, "%.2f", seconds.coerceAtLeast(0.0))
            if (rendererCrashed || webView == null) {
                throw WebViewRenderProcessGoneException(
                    timeSec = seconds,
                    recentErrors = getRecentJsErrors(),
                    message = "Nag-crash ang WebView renderer habang nagre-render sa t=${formattedSec}s."
                )
            }

            var lastAttemptTimedOut = false
            for (attempt in 1..2) {
                currentCoroutineContext().ensureActive()
                val wv = webView ?: throw WebViewRenderProcessGoneException(
                    timeSec = seconds,
                    recentErrors = getRecentJsErrors(),
                    message = "Nawala ang WebView renderer habang nagre-render sa t=${formattedSec}s."
                )

                val result = withTimeoutOrNull(PER_FRAME_TIMEOUT_MS) {
                    attemptRenderFrameOnMain(wv, seconds, targetBitmap)
                }

                if (rendererCrashed) {
                    throw WebViewRenderProcessGoneException(
                        timeSec = seconds,
                        recentErrors = getRecentJsErrors(),
                        message = "Nag-crash ang WebView renderer process sa t=${formattedSec}s."
                    )
                }

                if (result == true) {
                    return@withContext true
                }

                lastAttemptTimedOut = (result == null)
                if (attempt == 1) {
                    val note = if (lastAttemptTimedOut) {
                        "Nag-timeout ang frame (>10s) sa t=${formattedSec}s; nag-retry ulit..."
                    } else {
                        "Nabigo ang PixelCopy sa t=${formattedSec}s; nag-retry ulit..."
                    }
                    recordJsError(note)
                    runCatching { wv.invalidate() }
                }
            }

            val recent = getRecentJsErrors()
            val errSuffix = recent.lastOrNull()?.let { " Last JS note: $it" }.orEmpty()
            val failMsg = if (lastAttemptTimedOut) {
                "Nag-timeout (10s) ang WebView frame sa t=${formattedSec}s kahit na-retry na.$errSuffix"
            } else {
                "Hindi ma-capture ang WebView frame sa t=${formattedSec}s kahit na-retry na.$errSuffix"
            }
            throw WebViewFrameTimeoutException(
                timeSec = seconds,
                recentErrors = recent,
                message = failMsg
            )
        }

    private suspend fun attemptRenderFrameOnMain(
        wv: WebView,
        seconds: Double,
        targetBitmap: Bitmap
    ): Boolean {
        val formattedSec = String.format(java.util.Locale.US, "%.6f", seconds.coerceAtLeast(0.0))

        // 1. Drive deterministic seekToTime(t) and wait for requestAnimationFrame completion
        seekAndAwaitAnimationFrame(wv, seconds, formattedSec)
        if (rendererCrashed) return false
        wv.invalidate()
        awaitVisualCommit(wv)
        if (rendererCrashed) return false

        // 2. Capture hardware-accelerated VirtualDisplay + Presentation surface via PixelCopy
        if (useHardwarePresentation && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val win = presentation?.window
            if (win != null) {
                if (captureViaPixelCopy(win, targetBitmap, formattedSec)) {
                    return true
                }
                // Retry once after an additional rAF + visual commit while keeping LAYER_TYPE_HARDWARE active
                awaitNextAnimationFrame(wv)
                wv.invalidate()
                awaitVisualCommit(wv)
                if (captureViaPixelCopy(win, targetBitmap, formattedSec)) {
                    return true
                }
                Log.e(
                    TAG,
                    "PixelCopy capture failed at t=${formattedSec}s; keeping View.LAYER_TYPE_HARDWARE active."
                )
                return false
            } else {
                Log.e(
                    TAG,
                    "Presentation window is null at t=${formattedSec}s while hardware presentation is active."
                )
                return false
            }
        }

        // Software draw path only used when API < 26 or DisplayManager/Presentation couldn't initialize
        val canvas = Canvas(targetBitmap)
        wv.draw(canvas)
        return true
    }

    private suspend fun awaitVisualCommit(wv: WebView) {
        withTimeoutOrNull(400L) {
            suspendCancellableCoroutine<Unit> { cont ->
                val reqId = requestCounter.getAndIncrement()
                wv.postVisualStateCallback(
                    reqId,
                    object : WebView.VisualStateCallback() {
                        override fun onComplete(requestId: Long) {
                            Choreographer.getInstance().postFrameCallback {
                                if (cont.isActive) cont.resume(Unit)
                            }
                        }
                    }
                )
            }
        }
    }

    private suspend fun captureViaPixelCopy(
        window: android.view.Window,
        targetBitmap: Bitmap,
        formattedSec: String
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        return withTimeoutOrNull(500L) {
            suspendCancellableCoroutine<Boolean> { cont ->
                runCatching {
                    PixelCopy.request(
                        window,
                        targetBitmap,
                        { copyResult ->
                            if (copyResult != PixelCopy.SUCCESS) {
                                Log.e(TAG, "PixelCopy.request failed with code=$copyResult at t=${formattedSec}s")
                            }
                            if (cont.isActive) {
                                cont.resume(copyResult == PixelCopy.SUCCESS)
                            }
                        },
                        mainHandler
                    )
                }.onFailure { err ->
                    Log.e(TAG, "PixelCopy.request threw at t=${formattedSec}s: ${err.message}", err)
                    if (cont.isActive) cont.resume(false)
                }
            }
        } ?: run {
            Log.e(TAG, "PixelCopy.request timed out at t=${formattedSec}s")
            false
        }
    }

    override fun close() {
        pendingRafLatches.values.forEach { it.cancel() }
        pendingRafLatches.clear()
        val cleanup = {
            val wv = webView
            webView = null
            if (wv != null) {
                runCatching {
                    (wv.parent as? ViewGroup)?.removeView(wv)
                    wv.stopLoading()
                    wv.destroy()
                }
            }
            tearDownHardwarePresentation()
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            cleanup()
        } else {
            mainHandler.post(cleanup)
        }
    }
}
