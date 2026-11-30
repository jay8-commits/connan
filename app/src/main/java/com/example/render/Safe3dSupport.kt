package com.example.render

import com.example.data.GlbAssetRepository
import com.example.model.Doctor3dReport
import com.example.model.Doctor3dStatus
import com.example.model.PreRender3dScanResult
import com.example.model.Safe3dMode
import com.example.model.Safe3dTier
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong

enum class StaticCheckSeverity { ERROR, WARN }

data class Html3dStaticIssue(
    val severity: StaticCheckSeverity,
    val code: String,
    val message: String
)

data class Html3dStaticCheckReport(
    val isWebGl: Boolean,
    val errors: List<Html3dStaticIssue>,
    val warnings: List<Html3dStaticIssue>,
    val glbModels: List<GlbReferencedAssetSummary> = emptyList()
) {
    val hasErrors: Boolean get() = errors.isNotEmpty()
    val hasWarnings: Boolean get() = warnings.isNotEmpty()
}

enum class ThermalAction {
    CONTINUE,
    PAUSE_COOLING,
    CHECKPOINT_AND_STOP
}

/**
 * Tracks Android thermal throttling polls every ~100 frames.
 * Status codes mirror [android.os.PowerManager]:
 * 0=NONE, 1=LIGHT, 2=MODERATE, 3=SEVERE, 4=CRITICAL, 5=EMERGENCY, 6=SHUTDOWN.
 */
class ThermalGuardTracker(
    val checkIntervalFrames: Int = 100,
    val maxCoolingPauses: Int = 3,
    val maxPauseDurationMs: Long = 60_000L
) {
    companion object {
        const val THERMAL_MODERATE = 2
        const val THERMAL_SEVERE = 3
        const val COOLING_MESSAGE = "Mainit ang phone, nagpapalamig muna"
    }

    var coolingPausesUsed: Int = 0
        private set

    fun shouldPollThermalStatus(framesProcessedInRun: Int): Boolean {
        if (framesProcessedInRun <= 0) return false
        return (framesProcessedInRun % checkIntervalFrames.coerceAtLeast(1)) == 0
    }

    fun isThermalSevereOrWorse(thermalStatus: Int): Boolean =
        thermalStatus >= THERMAL_SEVERE

    fun isThermalRecovered(thermalStatus: Int): Boolean =
        thermalStatus <= THERMAL_MODERATE

    /**
     * Called when thermal status is [THERMAL_SEVERE] or worse at a polling checkpoint.
     * Allows up to [maxCoolingPauses] (3) cooling pauses of up to 60s each; once 3 pauses
     * have already been used, instructs the pipeline to save checkpoint and stop.
     */
    fun onOverheatDetected(): ThermalAction {
        if (coolingPausesUsed >= maxCoolingPauses) {
            return ThermalAction.CHECKPOINT_AND_STOP
        }
        coolingPausesUsed++
        return ThermalAction.PAUSE_COOLING
    }

    fun evaluateAfterCoolingWait(thermalStatusAfterWait: Int): ThermalAction {
        if (isThermalRecovered(thermalStatusAfterWait)) {
            return ThermalAction.CONTINUE
        }
        return if (coolingPausesUsed >= maxCoolingPauses) {
            ThermalAction.CHECKPOINT_AND_STOP
        } else {
            // Still hot after a single 60s wait, continue only if cooled; otherwise caller can pause again or checkpoint if >= 3
            ThermalAction.CHECKPOINT_AND_STOP
        }
    }
}

object Safe3dSupport {

    const val TRIANGLE_WARN_THRESHOLD = 150_000L
    const val DRAW_CALL_WARN_THRESHOLD = 300L
    const val ESTIMATED_CAPTURE_WARN_SEC = 1800.0 // 30 minutes
    const val WEBGL_FIRST_FRAME_TIMEOUT_MS = 40_000L
    const val WEBGL_SUBSEQUENT_FRAME_TIMEOUT_MS = 10_000L
    const val MAX_WEBGL_CONTEXT_RECOVERIES = 2

    private val SOFTWARE_RENDERER_KEYWORDS = listOf("swiftshader", "llvmpipe", "software")

    fun isWebGlHtml(htmlDocument: String): Boolean {
        if (htmlDocument.isBlank()) return false
        return htmlDocument.contains("THREE.") ||
            htmlDocument.contains("webgl", ignoreCase = true) ||
            htmlDocument.contains("three.min.js", ignoreCase = true)
    }

    fun isSoftwareRendererName(rendererString: String?): Boolean {
        val lower = rendererString.orEmpty().lowercase(Locale.US)
        if (lower.isBlank()) return false
        return SOFTWARE_RENDERER_KEYWORDS.any { lower.contains(it) }
    }

    fun resolveEffective3dTier(
        mode: Safe3dMode,
        doctorReport: Doctor3dReport?,
        rememberedDeviceTier: Safe3dTier?
    ): Safe3dTier {
        return when (mode) {
            Safe3dMode.TIER_0 -> Safe3dTier.TIER_0_STANDARD
            Safe3dMode.TIER_1 -> Safe3dTier.TIER_1_SAFE_WEBGL
            Safe3dMode.TIER_2 -> Safe3dTier.TIER_2_COMPAT_CAPTURE
            Safe3dMode.AUTO -> {
                val doctorTier = when (doctorReport?.status) {
                    Doctor3dStatus.OK, Doctor3dStatus.NEEDS_SAFE_MODE -> doctorReport.recommendedTier
                    else -> Safe3dTier.TIER_0_STANDARD
                }
                val remLevel = rememberedDeviceTier?.level ?: 0
                val docLevel = doctorTier.level
                val chosenLevel = max(remLevel, docLevel)
                Safe3dTier.entries.firstOrNull { it.level == chosenLevel } ?: Safe3dTier.TIER_0_STANDARD
            }
        }
    }

    fun shouldAutoRunDoctor(
        doctorReport: Doctor3dReport?,
        currentAppVersionCode: Int,
        currentDeviceModel: String,
        currentAndroidRelease: String
    ): Boolean {
        if (doctorReport == null || doctorReport.status == Doctor3dStatus.UNTESTED) return true
        if (doctorReport.appVersionCode != currentAppVersionCode) return true
        if (doctorReport.deviceModel.isNotBlank() &&
            !doctorReport.deviceModel.equals(currentDeviceModel.trim(), ignoreCase = true)
        ) {
            return true
        }
        if (doctorReport.androidVersion.isNotBlank() &&
            !doctorReport.androidVersion.equals(currentAndroidRelease.trim(), ignoreCase = true)
        ) {
            return true
        }
        return false
    }

    fun nextEscalationTier(currentTier: Safe3dTier): Safe3dTier? = when (currentTier) {
        Safe3dTier.TIER_0_STANDARD -> Safe3dTier.TIER_1_SAFE_WEBGL
        Safe3dTier.TIER_1_SAFE_WEBGL -> Safe3dTier.TIER_2_COMPAT_CAPTURE
        Safe3dTier.TIER_2_COMPAT_CAPTURE -> null
    }

    fun computeSampleTimes(totalDurationSec: Double, sampleCount: Int = 12): List<Double> {
        val count = sampleCount.coerceIn(2, 24)
        val dur = totalDurationSec.coerceAtLeast(1.0)
        return (0 until count).map { idx ->
            val frac = idx.toDouble() / (count - 1).toDouble()
            val t = (dur * 0.98) * frac
            (t * 100.0).roundToLong() / 100.0
        }
    }

    fun evaluate3dScanMetrics(
        maxTriangles: Long,
        maxDrawCalls: Long,
        avgSeekMs: Double,
        avgFrameMs: Double,
        totalVideoFrames: Int,
        sampleCount: Int,
        blankSamplesCount: Int,
        rendererString: String = "",
        drawingBufferMismatch: Boolean = false
    ): PreRender3dScanResult {
        val estSec = ((avgFrameMs.coerceAtLeast(1.0) * totalVideoFrames.coerceAtLeast(1)) / 1000.0)
        val warnings = mutableListOf<String>()

        if (maxTriangles > TRIANGLE_WARN_THRESHOLD) {
            warnings.add(
                "Mabigat ang 3D scene: max $maxTriangles triangles (> 150,000 limit). Puwedeng bumagal o mag-crash ang WebGL."
            )
        }
        if (maxDrawCalls > DRAW_CALL_WARN_THRESHOLD) {
            warnings.add(
                "Maraming 3D draw calls: max $maxDrawCalls (> 300 limit). Puwedeng mag-stutter o mag-timeout sa mobile GPU."
            )
        }
        if (estSec > ESTIMATED_CAPTURE_WARN_SEC) {
            val estMin = (estSec / 60.0).roundToLong()
            warnings.add(
                "Tinatayang tatagal ng ~${estMin} minuto ang 3D frame capture (> 30 min). Mas mainam ang mas maikling video o mas magaang 3D scene."
            )
        }
        if (blankSamplesCount > 0) {
            warnings.add(
                "$blankSamplesCount/${sampleCount.coerceAtLeast(1)} scan frames ang lumabas na blanko/itim."
            )
        }
        if (isSoftwareRendererName(rendererString)) {
            warnings.add(
                "Software WebGL renderer ($rendererString) ang ginagamit ng phone — magiging sobrang bagal ang 3D capture."
            )
        }
        if (drawingBufferMismatch) {
            warnings.add(
                "Hindi tugma ang WebGL drawingBuffer size sa target video size; maaaring malabo o clipped ang 3D output."
            )
        }

        return PreRender3dScanResult(
            maxTriangles = maxTriangles,
            maxDrawCalls = maxDrawCalls,
            avgSeekMs = avgSeekMs,
            avgFrameMs = avgFrameMs,
            estimatedTotalCaptureSec = estSec,
            sampleCount = sampleCount,
            blankSamplesCount = blankSamplesCount,
            rendererString = rendererString,
            drawingBufferMismatch = drawingBufferMismatch,
            warnings = warnings
        )
    }

    /**
     * Checks whether sampled ARGB pixels are mostly black OR completely uniform (0 variance),
     * meaning no visible rendered scene geometry or animation variation.
     */
    fun isFrameBlankOrUniform(sampledArgb: IntArray): Boolean {
        if (sampledArgb.isEmpty()) return true
        var first = sampledArgb[0]
        var allSame = true
        var brightPixels = 0
        for (px in sampledArgb) {
            if (px != first) allSame = false
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            if (r > 8 || g > 8 || b > 8) brightPixels++
        }
        if (brightPixels == 0) return true
        if (allSame) return true
        return false
    }

    fun isFrameMostlyBlack(sampledArgb: IntArray): Boolean {
        if (sampledArgb.isEmpty()) return true
        var blackCount = 0
        for (px in sampledArgb) {
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            if (r <= 10 && g <= 10 && b <= 10) blackCount++
        }
        return blackCount * 10 >= sampledArgb.size * 9
    }

    fun doSampledFramesDiffer(a: IntArray, b: IntArray): Boolean {
        if (a.isEmpty() || b.isEmpty() || a.size != b.size) return false
        var diffCount = 0
        for (i in a.indices) {
            val pa = a[i]
            val pb = b[i]
            val dr = abs(((pa ushr 16) and 0xFF) - ((pb ushr 16) and 0xFF))
            val dg = abs(((pa ushr 8) and 0xFF) - ((pb ushr 8) and 0xFF))
            val db = abs((pa and 0xFF) - (pb and 0xFF))
            if (dr + dg + db > 12) diffCount++
        }
        return diffCount >= 2
    }

    /**
     * Requirement 8: inspect 8 frames spread across the muxed MP4.
     * Warn if >= 80% of sampled frames are almost black, or if all sampled frames are identical.
     */
    fun evaluatePostMuxSampleFrames(sampledFrames: List<IntArray>): String? {
        if (sampledFrames.isEmpty()) return null
        val mostlyBlackCount = sampledFrames.count { isFrameMostlyBlack(it) }
        if (mostlyBlackCount * 10 >= sampledFrames.size * 8) {
            val pct = (mostlyBlackCount * 100) / sampledFrames.size
            return "Post-mux check warning: $pct% ($mostlyBlackCount/${sampledFrames.size}) ng frames sa exported MP4 ay halos itim/blanko."
        }
        if (sampledFrames.size >= 2) {
            val first = sampledFrames.first()
            val anyDifferent = sampledFrames.drop(1).any { doSampledFramesDiffer(first, it) }
            if (!anyDifferent) {
                return "Post-mux check warning: Magkakapareho (frozen/identical) ang lahat ng ${sampledFrames.size} sampled frames sa exported MP4."
            }
        }
        return null
    }

    private val THREE_R128_ERROR_PATTERNS = listOf(
        "three is not defined",
        "is not a constructor",
        "gltfloader",
        "orbitcontrols",
        "effectcomposer",
        "fontloader",
        "tf_font_helvetiker_bold",
        "not an instance of three.font",
        "capsulegeometry",
        "roundedboxgeometry",
        "textureloader"
    )

    fun detectThreeJsRuntimeErrorGuidance(errorText: String?): String? {
        val raw = errorText.orEmpty().trim()
        if (raw.isEmpty()) return null
        val lower = raw.lowercase(Locale.US)
        if (lower.contains("gltfloader")) {
            return "Hindi ma-load ang GLTFLoader: tiyaking classic THREE.GLTFLoader ang gamit at naka-bundle ang three@0.128.0 GLTFLoader.js sa app/src/main/assets/GLTFLoader.js. Error: $raw"
        }
        if (lower.contains("fontloader") || lower.contains("tf_font_helvetiker_bold") || lower.contains("not an instance of three.font")) {
            return "Huwag gumamit ng FontLoader.load (walang file access offline). Gamitin ang global font: const font = new THREE.Font(window.TF_FONT_HELVETIKER_BOLD); new THREE.TextGeometry(\"TEXT\", {font:font, size:0.6, height:0.15, curveSegments:4, bevelEnabled:false}); geo.center(). Error: $raw"
        }
        if (THREE_R128_ERROR_PATTERNS.any { lower.contains(it) }) {
            return "Ang naka-bundle na Three.js sa app ay r128 core only (walang OrbitControls, EffectComposer, FontLoader.load, CapsuleGeometry, RoundedBoxGeometry, o external imports; para sa 3D text gamitin ang new THREE.Font(window.TF_FONT_HELVETIKER_BOLD) at THREE.TextGeometry). Error: $raw"
        }
        return null
    }

    private val MODULE_SCRIPT_REGEX = Regex("""<script\b[^>]*\btype\s*=\s*["']?module["']?""", RegexOption.IGNORE_CASE)
    private val ES_IMPORT_STMT_REGEX = Regex("""(?m)^\s*import\s+(?:[\w*\{\}\s,]+\s+from\s+)?['"][^'"]+['"]""")
    private val DYNAMIC_IMPORT_REGEX = Regex("""\bimport\s*\(\s*['"]""")
    private val SCRIPT_BLOCK_REGEX = Regex("""<script\b[^>]*>([\s\S]*?)</script>""", RegexOption.IGNORE_CASE)
    private val HTTP_URL_REGEX = Regex("""https?://[^\s"'<>)]+""", RegexOption.IGNORE_CASE)
    private val SHADOW_MAP_TRUE_REGEX = Regex("""shadowMap\s*\.\s*enabled\s*=\s*true""")
    private val LIGHT_CONSTRUCTOR_REGEX = Regex(
        """\bnew\s+(?:THREE\s*\.\s*)?(?:DirectionalLight|PointLight|SpotLight|HemisphereLight|RectAreaLight|AmbientLight)\b"""
    )
    private val RAF_LOOP_REGEX = Regex("""\brequestAnimationFrame\s*\(""")
    private val DPR_REGEX = Regex("""\bdevicePixelRatio\b""")

    private val UNSUPPORTED_THREE_SYMBOLS = listOf(
        "OrbitControls" to "OrbitControls is not in bundled Three.js r128 core.",
        "EffectComposer" to "EffectComposer is not in bundled Three.js r128 core.",
        "FontLoader" to "FontLoader.load is unavailable offline (no file access); use new THREE.Font(window.TF_FONT_HELVETIKER_BOLD) with THREE.TextGeometry.",
        "CapsuleGeometry" to "CapsuleGeometry is not in Three.js r128 core (added in newer Three.js).",
        "RoundedBoxGeometry" to "RoundedBoxGeometry is not in bundled Three.js r128 core.",
        "THREE.Clock" to "THREE.Clock advances on real wall-clock time; use the deterministic t parameter from seekToTime(t).",
        "TextureLoader" to "TextureLoader fails offline / blocks deterministic frame capture; use procedural CanvasTexture or vertex colors."
    )
    private val BARE_GLTF_LOADER_REGEX = Regex("""\bGLTFLoader\b""")
    private val CLASSIC_THREE_GLTF_LOADER_REGEX = Regex("""\bTHREE\s*\.\s*GLTFLoader\b""")
    private val BARE_TEXT_GEOMETRY_REGEX = Regex("""\bTextGeometry\b""")
    private val CLASSIC_THREE_TEXT_GEOMETRY_REGEX = Regex("""\bTHREE\s*\.\s*TextGeometry\b""")

    /**
     * Read-only static validation for 3D WebGL HTML. Never alters the HTML string.
     */
    fun runStatic3dHtmlChecks(
        htmlDocument: String,
        tfAssetsDir: File? = null
    ): Html3dStaticCheckReport {
        val isWebGl = isWebGlHtml(htmlDocument)
        if (!isWebGl) {
            return Html3dStaticCheckReport(
                isWebGl = false,
                errors = emptyList(),
                warnings = emptyList(),
                glbModels = emptyList()
            )
        }

        val errors = mutableListOf<Html3dStaticIssue>()
        val warnings = mutableListOf<Html3dStaticIssue>()

        if (MODULE_SCRIPT_REGEX.containsMatchIn(htmlDocument)) {
            errors.add(
                Html3dStaticIssue(
                    StaticCheckSeverity.ERROR,
                    "MODULE_SCRIPT",
                    "<script type=\"module\"> is unsupported offline; use a classic <script> with global THREE (r128 core)."
                )
            )
        }

        val scriptBodies = SCRIPT_BLOCK_REGEX.findAll(htmlDocument)
            .map { it.groupValues[1] }
            .joinToString("\n")
            .ifBlank { htmlDocument }

        if (ES_IMPORT_STMT_REGEX.containsMatchIn(scriptBodies) || DYNAMIC_IMPORT_REGEX.containsMatchIn(scriptBodies)) {
            errors.add(
                Html3dStaticIssue(
                    StaticCheckSeverity.ERROR,
                    "ES_IMPORT",
                    "ES import statements are unsupported offline; Three.js r128 core is loaded globally as window.THREE."
                )
            )
        }

        // Bare GLTFLoader (without THREE.GLTFLoader) still fails offline; classic THREE.GLTFLoader is supported.
        if (BARE_GLTF_LOADER_REGEX.containsMatchIn(scriptBodies) &&
            !CLASSIC_THREE_GLTF_LOADER_REGEX.containsMatchIn(scriptBodies)
        ) {
            errors.add(
                Html3dStaticIssue(
                    StaticCheckSeverity.ERROR,
                    "GLTFLOADER",
                    "GLTFLoader detected without global THREE.GLTFLoader; use classic new THREE.GLTFLoader()."
                )
            )
        }

        // Bare TextGeometry (without THREE.TextGeometry) fails offline; THREE.TextGeometry with THREE.Font(window.TF_FONT_HELVETIKER_BOLD) is supported.
        val hasBareTextGeometry = BARE_TEXT_GEOMETRY_REGEX.containsMatchIn(scriptBodies)
        val hasClassicTextGeometry = CLASSIC_THREE_TEXT_GEOMETRY_REGEX.containsMatchIn(scriptBodies)
        if (hasBareTextGeometry && !hasClassicTextGeometry) {
            errors.add(
                Html3dStaticIssue(
                    StaticCheckSeverity.ERROR,
                    "TEXTGEOMETRY",
                    "TextGeometry detected without global THREE.TextGeometry; use new THREE.TextGeometry(\"TEXT\", {font: new THREE.Font(window.TF_FONT_HELVETIKER_BOLD), size: 0.6, height: 0.15, curveSegments: 4, bevelEnabled: false})."
                )
            )
        } else if (hasClassicTextGeometry &&
            !scriptBodies.contains("THREE.Font") &&
            !scriptBodies.contains("TF_FONT_HELVETIKER_BOLD")
        ) {
            warnings.add(
                Html3dStaticIssue(
                    StaticCheckSeverity.WARN,
                    "THREE_TEXT_NO_FONT",
                    "THREE.TextGeometry detected without THREE.Font(window.TF_FONT_HELVETIKER_BOLD); pass {font: new THREE.Font(window.TF_FONT_HELVETIKER_BOLD), ...}."
                )
            )
        }

        for ((symbol, reason) in UNSUPPORTED_THREE_SYMBOLS) {
            val pattern = if (symbol == "THREE.Clock") {
                Regex("""\bTHREE\s*\.\s*Clock\b""")
            } else {
                Regex("""\b${Regex.escape(symbol)}\b""")
            }
            if (pattern.containsMatchIn(scriptBodies)) {
                errors.add(
                    Html3dStaticIssue(
                        StaticCheckSeverity.ERROR,
                        symbol.uppercase(Locale.US).replace('.', '_'),
                        "$symbol detected: $reason"
                    )
                )
            }
        }

        val externalUrls = HTTP_URL_REGEX.findAll(htmlDocument)
            .map { it.value }
            .filterNot { url ->
                val lower = url.lowercase(Locale.US)
                lower.startsWith("http://www.w3.org/") ||
                    lower.startsWith("https://www.w3.org/") ||
                    lower.startsWith(GlbAssetRepository.TF_ASSET_URL_PREFIX.lowercase(Locale.US)) ||
                    GlbAssetRepository.isRemoteGlbUrl(url)
            }
            .distinct()
            .toList()
        if (externalUrls.isNotEmpty()) {
            errors.add(
                Html3dStaticIssue(
                    StaticCheckSeverity.ERROR,
                    "EXTERNAL_URL",
                    "External http(s) URL(s) detected (${externalUrls.first()}); offline renderer blocks network fetches and uses bundled three.min.js (r128 core)."
                )
            )
        }

        if (SHADOW_MAP_TRUE_REGEX.containsMatchIn(scriptBodies)) {
            warnings.add(
                Html3dStaticIssue(
                    StaticCheckSeverity.WARN,
                    "SHADOW_MAP",
                    "shadowMap.enabled = true increases GPU memory & frame render time significantly on mobile."
                )
            )
        }

        val lightCount = LIGHT_CONSTRUCTOR_REGEX.findAll(scriptBodies).count()
        if (lightCount > 3) {
            warnings.add(
                Html3dStaticIssue(
                    StaticCheckSeverity.WARN,
                    "TOO_MANY_LIGHTS",
                    "$lightCount Three.js light constructors found (> 3); extra lights multiply shader cost per fragment."
                )
            )
        }

        if (RAF_LOOP_REGEX.containsMatchIn(scriptBodies)) {
            warnings.add(
                Html3dStaticIssue(
                    StaticCheckSeverity.WARN,
                    "RAF_LOOP",
                    "requestAnimationFrame loop detected in HTML; prefer deterministic updates only inside seekToTime(t)."
                )
            )
        }

        if (DPR_REGEX.containsMatchIn(scriptBodies)) {
            warnings.add(
                Html3dStaticIssue(
                    StaticCheckSeverity.WARN,
                    "DEVICE_PIXEL_RATIO",
                    "devicePixelRatio usage detected; renderer prefers fixed 1:1 pixel ratio matching video resolution."
                )
            )
        }

        val glbContract = HtmlContractValidator.validateGlbHtmlContracts(
            htmlDocument = htmlDocument,
            tfAssetsDir = tfAssetsDir
        )
        errors.addAll(glbContract.errors)
        warnings.addAll(glbContract.warnings)

        return Html3dStaticCheckReport(
            isWebGl = true,
            errors = errors,
            warnings = warnings,
            glbModels = glbContract.referencedModels
        )
    }
}
