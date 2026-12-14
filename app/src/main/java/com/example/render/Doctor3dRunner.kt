package com.example.render

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import com.example.BuildConfig
import com.example.model.Doctor3dReport
import com.example.model.Doctor3dStatus
import com.example.model.PreRender3dScanResult
import com.example.model.Safe3dTier
import com.example.model.VideoAspectRatio
import com.example.service.DiagnosticLogBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.ceil

object Doctor3dRunner {

    private const val DOCTOR_WIDTH = 270
    private const val DOCTOR_HEIGHT = 480

    private data class SingleTierDoctorProbe(
        val passed: Boolean,
        val gpuInfo: WebGlGpuInfo,
        val avgFrameMs: Double,
        val hasNonBlankFrames: Boolean,
        val framesDiffer: Boolean,
        val failureReason: String? = null
    )

    fun loadDoctorTestHtml(context: Context): String {
        return context.assets.open("doctor_3d_test.html")
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
    }

    /**
     * Requirement 3: Renders the built-in Three.js rotating cube test page at 270x480
     * through the exact same [WebViewFrameRenderer] capture path.
     * Tests Tier 0 first, falling back to Tier 1 and Tier 2 when needed.
     */
    suspend fun runDoctor(
        context: Context,
        requestedTier: Safe3dTier? = null,
        onStatus: ((String) -> Unit)? = null
    ): Doctor3dReport {
        val html = runCatching { loadDoctorTestHtml(context) }.getOrElse { err ->
            val msg = "Hindi mabasa ang doctor_3d_test.html: ${err.message}"
            DiagnosticLogBuffer.record("3D_DOCTOR", msg, isError = true)
            return Doctor3dReport(
                status = Doctor3dStatus.NOT_SUPPORTED,
                recommendedTier = Safe3dTier.TIER_2_COMPAT_CAPTURE,
                tierTested = requestedTier ?: Safe3dTier.TIER_0_STANDARD,
                summaryMessage = msg,
                deviceModel = Build.MODEL.orEmpty(),
                androidVersion = Build.VERSION.RELEASE.orEmpty(),
                appVersionCode = BuildConfig.VERSION_CODE,
                testedAtMs = System.currentTimeMillis()
            )
        }

        val tiersToTest = if (requestedTier != null) {
            listOf(requestedTier)
        } else {
            listOf(
                Safe3dTier.TIER_0_STANDARD,
                Safe3dTier.TIER_1_SAFE_WEBGL,
                Safe3dTier.TIER_2_COMPAT_CAPTURE
            )
        }

        var lastProbe: SingleTierDoctorProbe? = null
        var lastTier = tiersToTest.first()

        for (tier in tiersToTest) {
            currentCoroutineContext().ensureActive()
            onStatus?.invoke("Testing 3D Doctor (${tier.shortLabel}) at ${DOCTOR_WIDTH}x${DOCTOR_HEIGHT}...")
            lastTier = tier
            val probe = testSingleTier(context, html, tier)
            lastProbe = probe

            if (probe.passed) {
                val isSoftware = Safe3dSupport.isSoftwareRendererName(probe.gpuInfo.renderer)
                val status = if (tier == Safe3dTier.TIER_0_STANDARD && !isSoftware) {
                    Doctor3dStatus.OK
                } else {
                    Doctor3dStatus.NEEDS_SAFE_MODE
                }
                val rendererLabel = probe.gpuInfo.renderer.ifBlank { "Unknown WebGL GPU" }
                val summary = buildString {
                    append("${status.displayLabel} (${tier.shortLabel}): $rendererLabel")
                    append(" • ${String.format(Locale.US, "%.0f", probe.avgFrameMs)} ms/frame")
                    if (isSoftware) {
                        append(" • WARNING: Software WebGL renderer detected — rendering will be very slow.")
                    }
                    if (tier == Safe3dTier.TIER_2_COMPAT_CAPTURE) {
                        append(" • Tier 2 compatibility mode (DOM overlays not captured).")
                    }
                }
                DiagnosticLogBuffer.record("3D_DOCTOR", summary)
                return Doctor3dReport(
                    status = status,
                    recommendedTier = tier,
                    tierTested = tier,
                    rendererString = probe.gpuInfo.renderer,
                    webGlVersion = probe.gpuInfo.version,
                    maxTextureSize = probe.gpuInfo.maxTextureSize,
                    isSoftwareRenderer = isSoftware,
                    avgFrameMs = probe.avgFrameMs,
                    hasNonBlankFrames = probe.hasNonBlankFrames,
                    framesDiffer = probe.framesDiffer,
                    contextLost = probe.gpuInfo.contextLost,
                    summaryMessage = summary,
                    deviceModel = Build.MODEL.orEmpty(),
                    androidVersion = Build.VERSION.RELEASE.orEmpty(),
                    appVersionCode = BuildConfig.VERSION_CODE,
                    testedAtMs = System.currentTimeMillis()
                )
            } else {
                DiagnosticLogBuffer.record(
                    "3D_DOCTOR",
                    "3D Doctor ${tier.shortLabel} failed: ${probe.failureReason ?: "Unknown"}",
                    isError = true
                )
            }
        }

        val gpu = lastProbe?.gpuInfo ?: WebGlGpuInfo()
        val failMsg = buildString {
            append("3D NOT SUPPORTED on this WebView: ")
            append(lastProbe?.failureReason ?: "WebGL context failed across all tiers.")
        }
        DiagnosticLogBuffer.record("3D_DOCTOR", failMsg, isError = true)
        return Doctor3dReport(
            status = Doctor3dStatus.NOT_SUPPORTED,
            recommendedTier = Safe3dTier.TIER_2_COMPAT_CAPTURE,
            tierTested = lastTier,
            rendererString = gpu.renderer,
            webGlVersion = gpu.version,
            maxTextureSize = gpu.maxTextureSize,
            isSoftwareRenderer = Safe3dSupport.isSoftwareRendererName(gpu.renderer),
            avgFrameMs = lastProbe?.avgFrameMs ?: 0.0,
            hasNonBlankFrames = lastProbe?.hasNonBlankFrames ?: false,
            framesDiffer = lastProbe?.framesDiffer ?: false,
            contextLost = gpu.contextLost,
            summaryMessage = failMsg,
            deviceModel = Build.MODEL.orEmpty(),
            androidVersion = Build.VERSION.RELEASE.orEmpty(),
            appVersionCode = BuildConfig.VERSION_CODE,
            testedAtMs = System.currentTimeMillis()
        )
    }

    private suspend fun testSingleTier(
        context: Context,
        html: String,
        tier: Safe3dTier
    ): SingleTierDoctorProbe {
        var renderer: WebViewFrameRenderer? = null
        val bmpA = Bitmap.createBitmap(DOCTOR_WIDTH, DOCTOR_HEIGHT, Bitmap.Config.ARGB_8888)
        val bmpB = Bitmap.createBitmap(DOCTOR_WIDTH, DOCTOR_HEIGHT, Bitmap.Config.ARGB_8888)
        var hitRendererCrash = false
        try {
            renderer = WebViewFrameRenderer.create(
                context = context,
                htmlDocument = html,
                width = DOCTOR_WIDTH,
                height = DOCTOR_HEIGHT,
                sceneDurationsSec = listOf(3.0),
                aspectRatioKey = VideoAspectRatio.PORTRAIT_9_16.ratioKey,
                safe3dTier = tier
            )

            renderer.warmUpWebGl(midTimeSec = 1.0)
            val t0 = System.nanoTime()
            renderer.renderFrameAt(0.25, bmpA, isFirstCapturedFrame = true)
            val t1 = System.nanoTime()
            renderer.renderFrameAt(1.85, bmpB, isFirstCapturedFrame = false)
            val t2 = System.nanoTime()

            val avgMs = (((t1 - t0) + (t2 - t1)) / 2.0) / 1_000_000.0
            val gpuInfo = renderer.queryGpuInfo()
            val samplesA = RenderHealthUtils.sampleBitmapPixels(bmpA, gridSize = 12)
            val samplesB = RenderHealthUtils.sampleBitmapPixels(bmpB, gridSize = 12)

            val hasNonBlank = !Safe3dSupport.isFrameBlankOrUniform(samplesA) &&
                !Safe3dSupport.isFrameBlankOrUniform(samplesB)
            val differ = Safe3dSupport.doSampledFramesDiffer(samplesA, samplesB)

            val failureReason = when {
                !gpuInfo.hasContext -> "Walang nabuong WebGL context."
                gpuInfo.contextLost -> "Nag-webglcontextlost habang nagte-test."
                !hasNonBlank -> "Lumabas na blanko o iisang kulay lang ang 3D test frames."
                !differ -> "Hindi nagbago ang 3D test cube sa magkaibang timestamps."
                else -> null
            }

            return SingleTierDoctorProbe(
                passed = (failureReason == null),
                gpuInfo = gpuInfo,
                avgFrameMs = avgMs,
                hasNonBlankFrames = hasNonBlank,
                framesDiffer = differ,
                failureReason = failureReason
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            hitRendererCrash = e is WebViewRenderProcessGoneException
            val gpu = runCatching { renderer?.queryGpuInfo() }.getOrNull() ?: WebGlGpuInfo()
            return SingleTierDoctorProbe(
                passed = false,
                gpuInfo = gpu,
                avgFrameMs = 0.0,
                hasNonBlankFrames = false,
                framesDiffer = false,
                failureReason = e.message ?: e.javaClass.simpleName
            )
        } finally {
            withContext(NonCancellable) {
                runCatching { renderer?.closeAsync() }
            }
            runCatching { if (!bmpA.isRecycled) bmpA.recycle() }
            runCatching { if (!bmpB.isRecycled) bmpB.recycle() }
            if (hitRendererCrash) {
                delay(180L)
            }
        }
    }

    /**
     * Requirement 5: Pre-render 3D scan before the audio step.
     * Seeks the real HTML page to ~12 evenly spaced estimated timestamps using real
     * `setAspectRatio`, `setSceneTimings`, and `seekToTime`, captures small probe frames,
     * reads `window.__tfStats`, and flags heavy triangle counts, draw calls, or slow capture times.
     * Read-only: never alters the pasted HTML.
     */
    suspend fun runPreRender3dScan(
        context: Context,
        htmlDocument: String,
        sceneDurationsSec: List<Double>,
        aspectRatio: VideoAspectRatio,
        safe3dTier: Safe3dTier,
        onStatus: ((String) -> Unit)? = null
    ): PreRender3dScanResult {
        val (probeW, probeH) = when (aspectRatio) {
            VideoAspectRatio.LANDSCAPE_16_9 -> 480 to 270
            VideoAspectRatio.CLASSIC_4_3 -> 360 to 270
            VideoAspectRatio.PORTRAIT_3_4 -> 270 to 360
            VideoAspectRatio.PORTRAIT_9_16 -> 270 to 480
        }
        val totalEstDurationSec = sceneDurationsSec.sum().coerceAtLeast(1.0)
        val sampleTimes = Safe3dSupport.computeSampleTimes(totalEstDurationSec, sampleCount = 12)
        val totalVideoFrames = ceil(totalEstDurationSec * DeterministicVideoExporter.VIDEO_FPS).toInt().coerceAtLeast(30)

        var renderer: WebViewFrameRenderer? = null
        val probeBitmap = Bitmap.createBitmap(probeW, probeH, Bitmap.Config.ARGB_8888)
        try {
            onStatus?.invoke("Running Pre-render 3D scan (${sampleTimes.size} probe points, ${safe3dTier.shortLabel})...")
            renderer = WebViewFrameRenderer.create(
                context = context,
                htmlDocument = htmlDocument,
                width = probeW,
                height = probeH,
                sceneDurationsSec = sceneDurationsSec,
                aspectRatioKey = aspectRatio.ratioKey,
                safe3dTier = safe3dTier
            )

            renderer.queryAndResetStats()
            var maxTris = 0L
            var maxDraws = 0L
            var sumFrameMs = 0.0
            var blankCount = 0

            for ((idx, tSec) in sampleTimes.withIndex()) {
                currentCoroutineContext().ensureActive()
                val startNs = System.nanoTime()
                renderer.renderFrameAt(
                    seconds = tSec,
                    targetBitmap = probeBitmap,
                    isFirstCapturedFrame = (idx == 0)
                )
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
                sumFrameMs += elapsedMs

                val stats = renderer.queryAndResetStats()
                if (stats.triangles > maxTris) maxTris = stats.triangles
                if (stats.drawCalls > maxDraws) maxDraws = stats.drawCalls

                val sampled = RenderHealthUtils.sampleBitmapPixels(probeBitmap, gridSize = 10)
                if (Safe3dSupport.isFrameBlankOrUniform(sampled)) {
                    blankCount++
                }
            }

            val gpuInfo = renderer.queryGpuInfo()
            val avgFrameMs = sumFrameMs / sampleTimes.size.coerceAtLeast(1)
            val bufferMismatch = gpuInfo.hasContext &&
                gpuInfo.drawingBufferWidth > 0 &&
                gpuInfo.drawingBufferHeight > 0 &&
                (gpuInfo.drawingBufferWidth != probeW || gpuInfo.drawingBufferHeight != probeH)

            val result = Safe3dSupport.evaluate3dScanMetrics(
                maxTriangles = maxTris,
                maxDrawCalls = maxDraws,
                avgSeekMs = avgFrameMs,
                avgFrameMs = avgFrameMs,
                totalVideoFrames = totalVideoFrames,
                sampleCount = sampleTimes.size,
                blankSamplesCount = blankCount,
                rendererString = gpuInfo.renderer,
                drawingBufferMismatch = bufferMismatch
            )
            DiagnosticLogBuffer.record(
                "3D_SCAN",
                "Pre-render 3D scan (${safe3dTier.shortLabel}): maxTris=${result.maxTriangles}, maxDraws=${result.maxDrawCalls}, avg=${String.format(Locale.US, "%.0f", result.avgFrameMs)}ms/f, est=${String.format(Locale.US, "%.1f", result.estimatedTotalCaptureSec)}s, blanks=${result.blankSamplesCount}/${result.sampleCount}, warnings=${result.warnings.size}"
            )
            return result
        } finally {
            withContext(NonCancellable) {
                runCatching { renderer?.closeAsync() }
            }
            runCatching { if (!probeBitmap.isRecycled) probeBitmap.recycle() }
        }
    }
}
