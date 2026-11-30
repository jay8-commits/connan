package com.example

import com.example.model.Doctor3dReport
import com.example.model.Doctor3dStatus
import com.example.model.Safe3dMode
import com.example.model.Safe3dTier
import com.example.render.Safe3dSupport
import com.example.render.ThermalAction
import com.example.render.ThermalGuardTracker
import com.example.render.WebViewFrameRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Safe3dRenderingTest {

    private val nonWebGlHtml = """
        <!DOCTYPE html>
        <html>
        <head><title>2D SVG Story</title></head>
        <body>
        <svg viewBox="0 0 1080 1920"><rect width="1080" height="1920" fill="#123456"/></svg>
        <script>
          window.STORYBOARD_SCENES = [{"id":1,"speaker":"narrator","emotion":"calm","narration":"Hello world","duration":3,"sfx":""}];
          window.setAspectRatio = function(r) {};
          window.setSceneTimings = function(d) {};
          window.seekToTime = function(t) {};
        </script>
        </body>
        </html>
    """.trimIndent()

    private val webGlHtml = """
        <!DOCTYPE html>
        <html>
        <head><title>3D Scene</title></head>
        <body>
        <canvas id="c"></canvas>
        <script>
          window.STORYBOARD_SCENES = [{"id":1,"speaker":"narrator","emotion":"calm","narration":"Inside the 3D scene","duration":4,"sfx":""}];
          const renderer = new THREE.WebGLRenderer({ canvas: document.getElementById('c'), antialias: true });
          window.setAspectRatio = function(r) {};
          window.setSceneTimings = function(d) {};
          window.seekToTime = function(t) {};
        </script>
        </body>
        </html>
    """.trimIndent()

    // ---- 1. WebGL detection & Non-WebGL invariance ----

    @Test
    fun prepareHtmlForWebView_leavesNonWebGlHtmlByteForByteUntouched() {
        assertFalse(Safe3dSupport.isWebGlHtml(nonWebGlHtml))
        Safe3dTier.entries.forEach { tier ->
            assertEquals(nonWebGlHtml, WebViewFrameRenderer.prepareHtmlForWebView(nonWebGlHtml, tier))
        }
    }

    @Test
    fun prepareHtmlForWebView_injectsWebGlDiagnosticsShimAndThreeJsForWebGlHtml() {
        assertTrue(Safe3dSupport.isWebGlHtml(webGlHtml))

        val tier0 = WebViewFrameRenderer.prepareHtmlForWebView(webGlHtml, Safe3dTier.TIER_0_STANDARD)
        assertTrue(tier0.contains("preserveDrawingBuffer=true"))
        assertTrue(tier0.contains("window.__tfGl="))
        assertTrue(tier0.contains("webglcontextlost"))
        assertTrue(tier0.contains("webglcontextrestored"))
        assertTrue(tier0.contains("window.__tfGlLost="))
        assertTrue(tier0.contains("window.__tfStats="))
        assertTrue(tier0.contains("window.__tfResetStats="))
        assertTrue(tier0.contains("window.__tfGpuInfo="))
        assertTrue(tier0.contains("WEBGL_debug_renderer_info"))
        assertTrue(tier0.contains("drawArrays"))
        assertTrue(tier0.contains("drawElements"))
        assertTrue(tier0.contains("drawArraysInstanced"))
        assertTrue(tier0.contains("drawElementsInstanced"))
        assertTrue(tier0.contains("var __tfForceSafe=false"))
        assertTrue(tier0.contains("<script src=\"three.min.js\"></script>"))

        // Calling prepareHtmlForWebView again is idempotent for shim & three.min.js
        val twice = WebViewFrameRenderer.prepareHtmlForWebView(tier0, Safe3dTier.TIER_0_STANDARD)
        assertEquals(tier0, twice)
    }

    @Test
    fun prepareHtmlForWebView_tier1AndTier2ForceSafeWebGlOptionsAndWebGl1Fallback() {
        listOf(Safe3dTier.TIER_1_SAFE_WEBGL, Safe3dTier.TIER_2_COMPAT_CAPTURE).forEach { tier ->
            val prepared = WebViewFrameRenderer.prepareHtmlForWebView(webGlHtml, tier)
            assertTrue(prepared.contains("var __tfForceSafe=true"))
            assertTrue(prepared.contains("m.antialias=false"))
            assertTrue(prepared.contains("m.powerPreference='default'"))
            assertTrue(prepared.contains("m.failIfMajorPerformanceCaveat=false"))
            assertTrue(prepared.contains("if(__tfForceSafe&&(t==='webgl2'||t==='experimental-webgl2')){return null;}"))
        }
    }

    // ---- 2. Render tier resolution, auto-run Doctor, escalation & software renderer ----

    @Test
    fun resolveEffective3dTier_respectsExplicitModesAndAutoDoctorPlusRememberedTier() {
        val docOkTier0 = Doctor3dReport(
            status = Doctor3dStatus.OK,
            recommendedTier = Safe3dTier.TIER_0_STANDARD
        )
        val docSafeTier1 = Doctor3dReport(
            status = Doctor3dStatus.NEEDS_SAFE_MODE,
            recommendedTier = Safe3dTier.TIER_1_SAFE_WEBGL
        )

        assertEquals(
            Safe3dTier.TIER_0_STANDARD,
            Safe3dSupport.resolveEffective3dTier(Safe3dMode.TIER_0, docSafeTier1, Safe3dTier.TIER_2_COMPAT_CAPTURE)
        )
        assertEquals(
            Safe3dTier.TIER_1_SAFE_WEBGL,
            Safe3dSupport.resolveEffective3dTier(Safe3dMode.TIER_1, docOkTier0, null)
        )
        assertEquals(
            Safe3dTier.TIER_2_COMPAT_CAPTURE,
            Safe3dSupport.resolveEffective3dTier(Safe3dMode.TIER_2, docOkTier0, null)
        )

        // AUTO uses max(doctor recommended tier, remembered device tier)
        assertEquals(
            Safe3dTier.TIER_0_STANDARD,
            Safe3dSupport.resolveEffective3dTier(Safe3dMode.AUTO, docOkTier0, null)
        )
        assertEquals(
            Safe3dTier.TIER_1_SAFE_WEBGL,
            Safe3dSupport.resolveEffective3dTier(Safe3dMode.AUTO, docSafeTier1, null)
        )
        assertEquals(
            Safe3dTier.TIER_2_COMPAT_CAPTURE,
            Safe3dSupport.resolveEffective3dTier(Safe3dMode.AUTO, docSafeTier1, Safe3dTier.TIER_2_COMPAT_CAPTURE)
        )
    }

    @Test
    fun shouldAutoRunDoctor_triggersWhenUntestedOrAfterAppUpdateOrDeviceChange() {
        assertTrue(Safe3dSupport.shouldAutoRunDoctor(null, 1, "Pixel 8", "14"))

        val untested = Doctor3dReport(
            status = Doctor3dStatus.UNTESTED,
            deviceModel = "Pixel 8",
            androidVersion = "14",
            appVersionCode = 1
        )
        assertTrue(Safe3dSupport.shouldAutoRunDoctor(untested, 1, "Pixel 8", "14"))

        val verified = Doctor3dReport(
            status = Doctor3dStatus.OK,
            recommendedTier = Safe3dTier.TIER_0_STANDARD,
            deviceModel = "Pixel 8",
            androidVersion = "14",
            appVersionCode = 1
        )
        assertFalse(Safe3dSupport.shouldAutoRunDoctor(verified, 1, "Pixel 8", "14"))
        assertTrue(Safe3dSupport.shouldAutoRunDoctor(verified, 2, "Pixel 8", "14"))
        assertTrue(Safe3dSupport.shouldAutoRunDoctor(verified, 1, "Pixel 9", "14"))
        assertTrue(Safe3dSupport.shouldAutoRunDoctor(verified, 1, "Pixel 8", "15"))
    }

    @Test
    fun nextEscalationTier_andSoftwareRendererDetection() {
        assertEquals(Safe3dTier.TIER_1_SAFE_WEBGL, Safe3dSupport.nextEscalationTier(Safe3dTier.TIER_0_STANDARD))
        assertEquals(Safe3dTier.TIER_2_COMPAT_CAPTURE, Safe3dSupport.nextEscalationTier(Safe3dTier.TIER_1_SAFE_WEBGL))
        assertNull(Safe3dSupport.nextEscalationTier(Safe3dTier.TIER_2_COMPAT_CAPTURE))

        assertTrue(Safe3dSupport.isSoftwareRendererName("Google SwiftShader"))
        assertTrue(Safe3dSupport.isSoftwareRendererName("llvmpipe (LLVM 15.0.6, 256 bits)"))
        assertTrue(Safe3dSupport.isSoftwareRendererName("Android Software Rasterizer"))
        assertFalse(Safe3dSupport.isSoftwareRendererName("Adreno (TM) 740"))
        assertFalse(Safe3dSupport.isSoftwareRendererName("Mali-G78"))
    }

    // ---- 3. Pre-render 3D scan metrics & sample timestamps ----

    @Test
    fun computeSampleTimes_andEvaluate3dScanMetrics_warnsOnHeavySceneAndSoftwareGpu() {
        val times = Safe3dSupport.computeSampleTimes(totalDurationSec = 60.0, sampleCount = 12)
        assertEquals(12, times.size)
        assertEquals(0.0, times.first(), 0.001)
        assertTrue(times.zipWithNext().all { (a, b) -> b > a })

        val heavyScan = Safe3dSupport.evaluate3dScanMetrics(
            maxTriangles = 180_000L,
            maxDrawCalls = 350L,
            avgSeekMs = 1400.0,
            avgFrameMs = 1500.0,
            totalVideoFrames = 1500, // 2250s = 37.5 min > 30 min
            sampleCount = 12,
            blankSamplesCount = 2,
            rendererString = "Google SwiftShader",
            drawingBufferMismatch = true
        )
        assertEquals(6, heavyScan.warnings.size)
        assertTrue(heavyScan.warnings.any { it.contains("150,000") })
        assertTrue(heavyScan.warnings.any { it.contains("300") })
        assertTrue(heavyScan.warnings.any { it.contains("30 min") })
        assertTrue(heavyScan.warnings.any { it.contains("2/12") })
        assertTrue(heavyScan.warnings.any { it.contains("SwiftShader") })
        assertTrue(heavyScan.warnings.any { it.contains("drawingBuffer") })

        val lightScan = Safe3dSupport.evaluate3dScanMetrics(
            maxTriangles = 24_000L,
            maxDrawCalls = 42L,
            avgSeekMs = 45.0,
            avgFrameMs = 55.0,
            totalVideoFrames = 900,
            sampleCount = 12,
            blankSamplesCount = 0,
            rendererString = "Adreno (TM) 730",
            drawingBufferMismatch = false
        )
        assertTrue(lightScan.warnings.isEmpty())
    }

    // ---- 4. Pixel & post-mux 8-frame inspection ----

    @Test
    fun frameInspection_detectsBlankUniformBlackAndIdenticalFrames() {
        val allBlack = IntArray(64) { 0xFF000000.toInt() }
        val allBlueUniform = IntArray(64) { 0xFF1E90FF.toInt() }
        val variedFrameA = IntArray(64) { i -> 0xFF000000.toInt() or (i * 3 shl 16) or (i * 2 shl 8) or 0x40 }
        val variedFrameB = IntArray(64) { i -> 0xFF000000.toInt() or (0xC0 shl 16) or (i * 3 shl 8) or 0x20 }

        assertTrue(Safe3dSupport.isFrameBlankOrUniform(allBlack))
        assertTrue(Safe3dSupport.isFrameBlankOrUniform(allBlueUniform))
        assertFalse(Safe3dSupport.isFrameBlankOrUniform(variedFrameA))

        assertTrue(Safe3dSupport.isFrameMostlyBlack(allBlack))
        assertFalse(Safe3dSupport.isFrameMostlyBlack(variedFrameA))
        assertTrue(Safe3dSupport.doSampledFramesDiffer(variedFrameA, variedFrameB))
        assertFalse(Safe3dSupport.doSampledFramesDiffer(variedFrameA, variedFrameA.copyOf()))

        // Post-mux: 7/8 black (87.5% >= 80%) triggers black warning
        val mostlyBlackBatch = List(7) { allBlack } + listOf(variedFrameA)
        val blackWarn = Safe3dSupport.evaluatePostMuxSampleFrames(mostlyBlackBatch)
        assertNotNull(blackWarn)
        assertTrue(blackWarn!!.contains("halos itim/blanko"))

        // Post-mux: all 8 identical non-black frames triggers identical warning
        val identicalBatch = List(8) { variedFrameA.copyOf() }
        val identicalWarn = Safe3dSupport.evaluatePostMuxSampleFrames(identicalBatch)
        assertNotNull(identicalWarn)
        assertTrue(identicalWarn!!.contains("Magkakapareho"))

        // Post-mux: varied frames across timeline pass cleanly
        val healthyBatch = listOf(variedFrameA, variedFrameB, variedFrameA, variedFrameB, variedFrameA, variedFrameB, variedFrameA, variedFrameB)
        assertNull(Safe3dSupport.evaluatePostMuxSampleFrames(healthyBatch))
    }

    // ---- 5. Thermal protection tracker ----

    @Test
    fun thermalGuardTracker_pollsEvery100FramesAndStopsAfterThreeCoolingPauses() {
        val tracker = ThermalGuardTracker(checkIntervalFrames = 100, maxCoolingPauses = 3)

        assertFalse(tracker.shouldPollThermalStatus(0))
        assertFalse(tracker.shouldPollThermalStatus(99))
        assertTrue(tracker.shouldPollThermalStatus(100))
        assertTrue(tracker.shouldPollThermalStatus(200))

        assertFalse(tracker.isThermalSevereOrWorse(ThermalGuardTracker.THERMAL_MODERATE))
        assertTrue(tracker.isThermalSevereOrWorse(ThermalGuardTracker.THERMAL_SEVERE))
        assertTrue(tracker.isThermalRecovered(ThermalGuardTracker.THERMAL_MODERATE))

        assertEquals(ThermalAction.PAUSE_COOLING, tracker.onOverheatDetected())
        assertEquals(1, tracker.coolingPausesUsed)
        assertEquals(ThermalAction.CONTINUE, tracker.evaluateAfterCoolingWait(ThermalGuardTracker.THERMAL_MODERATE))

        assertEquals(ThermalAction.PAUSE_COOLING, tracker.onOverheatDetected())
        assertEquals(ThermalAction.PAUSE_COOLING, tracker.onOverheatDetected())
        assertEquals(3, tracker.coolingPausesUsed)

        // 4th overheat triggers checkpoint & graceful stop
        assertEquals(ThermalAction.CHECKPOINT_AND_STOP, tracker.onOverheatDetected())
    }

    // ---- 6. Read-only static 3D HTML validator & runtime guidance ----

    @Test
    fun runStatic3dHtmlChecks_detectsAllErrorsAndWarningsWithoutModifyingInput() {
        val problematic3dHtml = """
            <!DOCTYPE html>
            <html xmlns="http://www.w3.org/2000/svg">
            <head><title>Bad 3D</title></head>
            <body>
            <script type="module">
              import * as THREE from 'https://cdn.example.com/three.module.js';
              import { GLTFLoader } from 'https://cdn.example.com/GLTFLoader.js';
              const controls = new OrbitControls(camera, renderer.domElement);
              const comp = new EffectComposer(renderer);
              const fontLoader = new FontLoader();
              const txt = new TextGeometry('hi', {});
              const cap = new CapsuleGeometry(1, 1);
              const rbox = new RoundedBoxGeometry(1, 1, 1);
              const clock = new THREE.Clock();
              const tex = new THREE.TextureLoader().load('bg.png');
              renderer.shadowMap.enabled = true;
              renderer.setPixelRatio(window.devicePixelRatio);
              const l1 = new THREE.AmbientLight();
              const l2 = new THREE.DirectionalLight();
              const l3 = new THREE.PointLight();
              const l4 = new THREE.SpotLight();
              function animate() { requestAnimationFrame(animate); }
            </script>
            </body>
            </html>
        """.trimIndent()
        val originalSnapshot = String(problematic3dHtml.toCharArray())

        val report = Safe3dSupport.runStatic3dHtmlChecks(problematic3dHtml)
        assertEquals(originalSnapshot, problematic3dHtml) // strictly read-only
        assertTrue(report.isWebGl)

        val errorCodes = report.errors.map { it.code }.toSet()
        assertTrue(errorCodes.contains("MODULE_SCRIPT"))
        assertTrue(errorCodes.contains("ES_IMPORT"))
        assertTrue(errorCodes.contains("GLTFLOADER"))
        assertTrue(errorCodes.contains("ORBITCONTROLS"))
        assertTrue(errorCodes.contains("EFFECTCOMPOSER"))
        assertTrue(errorCodes.contains("FONTLOADER"))
        assertTrue(errorCodes.contains("TEXTGEOMETRY"))
        assertTrue(errorCodes.contains("CAPSULEGEOMETRY"))
        assertTrue(errorCodes.contains("ROUNDEDBOXGEOMETRY"))
        assertTrue(errorCodes.contains("THREE_CLOCK"))
        assertTrue(errorCodes.contains("TEXTURELOADER"))
        assertTrue(errorCodes.contains("EXTERNAL_URL"))

        val warnCodes = report.warnings.map { it.code }.toSet()
        assertTrue(warnCodes.contains("SHADOW_MAP"))
        assertTrue(warnCodes.contains("TOO_MANY_LIGHTS"))
        assertTrue(warnCodes.contains("RAF_LOOP"))
        assertTrue(warnCodes.contains("DEVICE_PIXEL_RATIO"))
    }

    @Test
    fun runStatic3dHtmlChecks_allowsW3OrgNamespaceAndCleanThreeR128Html() {
        val clean3dHtml = """
            <!DOCTYPE html>
            <html xmlns="http://www.w3.org/2000/svg">
            <head><title>Clean 3D</title></head>
            <body>
            <canvas id="c"></canvas>
            <script>
              const renderer = new THREE.WebGLRenderer({ canvas: document.getElementById('c') });
              const scene = new THREE.Scene();
              const l1 = new THREE.AmbientLight(0xffffff, 0.5);
              const l2 = new THREE.DirectionalLight(0xffffff, 1.0);
              const l3 = new THREE.PointLight(0xffffff, 0.6);
              window.seekToTime = function(t) { renderer.render(scene, camera); };
            </script>
            </body>
            </html>
        """.trimIndent()

        val report = Safe3dSupport.runStatic3dHtmlChecks(clean3dHtml)
        assertTrue(report.isWebGl)
        assertFalse(report.hasErrors)
        assertFalse(report.hasWarnings)
    }

    @Test
    fun detectThreeJsRuntimeErrorGuidance_explainsR128CoreBundle() {
        val msg1 = Safe3dSupport.detectThreeJsRuntimeErrorGuidance("ReferenceError: THREE is not defined")
        assertNotNull(msg1)
        assertTrue(msg1!!.contains("r128 core only"))

        val msg2 = Safe3dSupport.detectThreeJsRuntimeErrorGuidance("TypeError: THREE.GLTFLoader is not a constructor")
        assertNotNull(msg2)
        assertTrue(msg2!!.contains("GLTFLoader"))

        assertNull(Safe3dSupport.detectThreeJsRuntimeErrorGuidance("ReferenceError: foo is not defined"))
    }

    // ---- 7. Built-in 3D Doctor HTML asset contract ----

    @Test
    fun doctor3dAssetHtml_existsAndDefinesRequiredStoryboardHooks() {
        val candidates = listOf(
            File("src/main/assets/doctor_3d_test.html"),
            File("app/src/main/assets/doctor_3d_test.html")
        )
        val assetFile = candidates.firstOrNull { it.isFile }
        assertNotNull("Expected assets/doctor_3d_test.html to exist", assetFile)

        val html = assetFile!!.readText(Charsets.UTF_8)
        assertTrue(Safe3dSupport.isWebGlHtml(html))
        assertTrue(html.contains("window.setAspectRatio"))
        assertTrue(html.contains("window.setSceneTimings"))
        assertTrue(html.contains("window.seekToTime"))
        assertTrue(html.contains("window.__toonforgeReady"))
        assertFalse(Safe3dSupport.runStatic3dHtmlChecks(html).hasErrors)
    }

    // ---- 8. Bundled 3D Text Font (TF_FONT_HELVETIKER_BOLD) + THREE.TextGeometry ----

    @Test
    fun helvetikerBoldFontAsset_isPresentValidAndNonModule() {
        val candidates = listOf(
            File("src/main/assets/helvetiker_bold.typeface.js"),
            File("app/src/main/assets/helvetiker_bold.typeface.js")
        )
        val fontFile = candidates.firstOrNull { it.isFile }
        assertNotNull("Expected app/src/main/assets/helvetiker_bold.typeface.js to exist", fontFile)

        val js = fontFile!!.readText(Charsets.UTF_8)
        assertTrue(
            "Font asset must define window.TF_FONT_HELVETIKER_BOLD",
            js.startsWith("window.TF_FONT_HELVETIKER_BOLD = {")
        )
        assertTrue("Font asset must include glyphs", js.contains("\"glyphs\""))
        assertTrue("Font asset must be Helvetiker", js.contains("\"familyName\":\"Helvetiker\""))
        assertFalse(
            "Font asset must not use ES module import/export",
            Regex("""(?m)^\s*(import|export)\s+""").containsMatchIn(js)
        )
    }

    @Test
    fun prepareHtmlForWebView_injectsHelvetikerFontScriptOnlyWhen3dTextUsed() {
        val plainSvg = "<html><head></head><body><svg></svg></body></html>"
        assertEquals(plainSvg, WebViewFrameRenderer.prepareHtmlForWebView(plainSvg))

        val htmlWithoutScriptTags = """
            <html><head><title>3D Text</title></head><body><script>
              const r = new THREE.WebGLRenderer();
              const font = new THREE.Font(window.TF_FONT_HELVETIKER_BOLD);
              const geo = new THREE.TextGeometry("HELLO", {font:font, size:0.6, height:0.15, curveSegments:4, bevelEnabled:false});
              geo.center();
              window.seekToTime = function(t) {};
            </script></body></html>
        """.trimIndent()
        val prepared = WebViewFrameRenderer.prepareHtmlForWebView(htmlWithoutScriptTags)
        assertTrue(prepared.contains("<script src=\"three.min.js\"></script>"))
        assertTrue(prepared.contains("<script src=\"helvetiker_bold.typeface.js\"></script>"))
        assertTrue(
            prepared.indexOf("three.min.js") < prepared.indexOf("helvetiker_bold.typeface.js")
        )
        // Idempotent on second call
        assertEquals(prepared, WebViewFrameRenderer.prepareHtmlForWebView(prepared))

        // When three.min.js already exists in <head>, injects font script right after three.min.js
        val htmlWithExistingThree = """
            <html><head>
            <script src="three.min.js"></script>
            </head><body><script>
              const r = new THREE.WebGLRenderer();
              const font = new THREE.Font(window.TF_FONT_HELVETIKER_BOLD);
              const geo = new THREE.TextGeometry("HI", {font:font, size:0.6, height:0.15, curveSegments:4, bevelEnabled:false});
            </script></body></html>
        """.trimIndent()
        val injectedAfterThree = WebViewFrameRenderer.prepareHtmlForWebView(htmlWithExistingThree)
        assertTrue(
            injectedAfterThree.contains("<script src=\"three.min.js\"></script>\n<script src=\"helvetiker_bold.typeface.js\"></script>")
        )
        assertEquals(1, Regex("helvetiker_bold\\.typeface\\.js").findAll(injectedAfterThree).count())

        // Static validator passes cleanly for THREE.Font(window.TF_FONT_HELVETIKER_BOLD) + THREE.TextGeometry
        val report = Safe3dSupport.runStatic3dHtmlChecks(htmlWithoutScriptTags)
        assertTrue(report.isWebGl)
        assertFalse("Unexpected errors: ${report.errors}", report.hasErrors)
        assertFalse("Unexpected warnings: ${report.warnings}", report.hasWarnings)
    }
}
