package com.example

import com.example.data.GlbAssetRepository
import com.example.data.TfAssetUrlMatch
import com.example.model.Safe3dTier
import com.example.render.GlbBinaryParser
import com.example.render.HtmlContractValidator
import com.example.render.Safe3dSupport
import com.example.render.WebViewFrameRenderer
import com.example.render.WebViewModelLoadTimeoutException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

class GlbSupportTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun buildSyntheticGlb(jsonText: String): ByteArray {
        val rawJson = jsonText.toByteArray(Charsets.UTF_8)
        val paddedLen = (rawJson.size + 3) and 3.inv()
        val paddedJson = ByteArray(paddedLen) { idx ->
            if (idx < rawJson.size) rawJson[idx] else ' '.code.toByte()
        }
        val totalLen = 12 + 8 + paddedLen
        val buf = ByteBuffer.allocate(totalLen).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(GlbBinaryParser.GLB_MAGIC)
        buf.putInt(GlbBinaryParser.GLB_VERSION_2)
        buf.putInt(totalLen)
        buf.putInt(paddedLen)
        buf.putInt(GlbBinaryParser.CHUNK_TYPE_JSON)
        buf.put(paddedJson)
        return buf.array()
    }

    // ---- 1. Filename & URL validation ----

    @Test
    fun assetFilenameValidation_allowsSafeNamesAndBlocksTraversal() {
        assertTrue(GlbAssetRepository.isValidAssetFilename("robot.glb"))
        assertTrue(GlbAssetRepository.isValidAssetFilename("hero_v2-01.GLB"))
        assertTrue(GlbAssetRepository.isValidAssetFilename("cat.character.glb"))

        assertFalse(GlbAssetRepository.isValidAssetFilename(""))
        assertFalse(GlbAssetRepository.isValidAssetFilename("."))
        assertFalse(GlbAssetRepository.isValidAssetFilename(".."))
        assertFalse(GlbAssetRepository.isValidAssetFilename("../secret.glb"))
        assertFalse(GlbAssetRepository.isValidAssetFilename("sub/robot.glb"))
        assertFalse(GlbAssetRepository.isValidAssetFilename("sub\\robot.glb"))
        assertFalse(GlbAssetRepository.isValidAssetFilename("robot%20.glb"))
        assertFalse(GlbAssetRepository.isValidAssetFilename("robot model.glb"))
        assertFalse(GlbAssetRepository.isValidAssetFilename("robot.glb?v=1"))
    }

    @Test
    fun parseTfAssetRequestUrl_distinguishesValidInvalidAndOtherUrls() {
        assertEquals(
            TfAssetUrlMatch.NotTfAsset,
            GlbAssetRepository.parseTfAssetRequestUrl("file:///android_asset/three.min.js")
        )
        assertEquals(
            TfAssetUrlMatch.NotTfAsset,
            GlbAssetRepository.parseTfAssetRequestUrl("https://example.com/tf-asset/robot.glb")
        )
        assertEquals(
            TfAssetUrlMatch.Valid("robot_v1.glb"),
            GlbAssetRepository.parseTfAssetRequestUrl("https://appassets.androidplatform.net/tf-asset/robot_v1.glb")
        )
        assertTrue(
            GlbAssetRepository.parseTfAssetRequestUrl("https://appassets.androidplatform.net/tf-asset/../secret.glb") is TfAssetUrlMatch.Invalid
        )
        assertTrue(
            GlbAssetRepository.parseTfAssetRequestUrl("https://appassets.androidplatform.net/tf-asset/%2e%2e/secret.glb") is TfAssetUrlMatch.Invalid
        )
        assertTrue(
            GlbAssetRepository.parseTfAssetRequestUrl("https://appassets.androidplatform.net/tf-asset/dir/robot.glb") is TfAssetUrlMatch.Invalid
        )
        assertTrue(
            GlbAssetRepository.parseTfAssetRequestUrl("https://appassets.androidplatform.net/tf-asset/robot.glb?cache=1") is TfAssetUrlMatch.Invalid
        )
    }

    // ---- 2. GLB header, JSON chunk & triangle estimation ----

    @Test
    fun glbBinaryParser_parsesHeaderCountsAndIndexedAndNonIndexedTriangles() {
        val json = """
            {
              "asset": { "version": "2.0" },
              "meshes": [
                {
                  "primitives": [
                    { "attributes": { "POSITION": 0 }, "indices": 1 },
                    { "attributes": { "POSITION": 2 } }
                  ]
                },
                {
                  "primitives": [
                    { "attributes": { "POSITION": 0 }, "indices": 3 }
                  ]
                }
              ],
              "materials": [{ "name": "matA" }, { "name": "matB" }],
              "textures": [{ "source": 0 }],
              "animations": [{ "name": "Idle" }, { "name": "Walk" }, { "name": "Wave" }],
              "accessors": [
                { "count": 500 },
                { "count": 3600 },
                { "count": 900 },
                { "count": 600 }
              ]
            }
        """.trimIndent()

        val bytes = buildSyntheticGlb(json)
        val file = File(tempFolder.root, "sample.glb").apply { writeBytes(bytes) }
        val meta = GlbBinaryParser.parseFile(file)

        assertTrue(meta.isValidGlb)
        assertEquals("glTF", meta.magicString)
        assertEquals(2, meta.version)
        assertEquals(bytes.size.toLong(), meta.fileSizeBytes)
        assertEquals(2, meta.meshCount)
        assertEquals(2, meta.materialCount)
        assertEquals(1, meta.textureCount)
        assertEquals(3, meta.animationCount)
        // Indexed: 3600/3 = 1200 + non-indexed POSITION: 900/3 = 300 + indexed: 600/3 = 200 => 1700
        assertEquals(1700L, meta.estimatedTriangles)
        assertTrue(meta.unsupportedExtensionsRequired.isEmpty())
    }

    @Test
    fun glbBinaryParser_rejectsInvalidMagicVersionAndFlagsUnsupportedExtensions() {
        val badMagic = buildSyntheticGlb("""{"asset":{"version":"2.0"}}""").apply {
            this[0] = 'X'.code.toByte()
        }
        assertFalse(GlbBinaryParser.parseBytes(badMagic).isValidGlb)

        val badVersion = buildSyntheticGlb("""{"asset":{"version":"2.0"}}""").apply {
            ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).putInt(4, 1)
        }
        assertFalse(GlbBinaryParser.parseBytes(badVersion).isValidGlb)

        val dracoBytes = buildSyntheticGlb(
            """
            {
              "asset": { "version": "2.0" },
              "extensionsRequired": ["KHR_draco_mesh_compression", "KHR_texture_basisu", "EXT_meshopt_compression"]
            }
            """.trimIndent()
        )
        val dracoMeta = GlbBinaryParser.parseBytes(dracoBytes)
        assertTrue(dracoMeta.isValidGlb)
        assertEquals(
            listOf("KHR_draco_mesh_compression", "KHR_texture_basisu", "EXT_meshopt_compression"),
            dracoMeta.unsupportedExtensionsRequired
        )
    }

    // ---- 3. Read-only GLB pre-flight validation ----

    @Test
    fun preflightValidator_allowsCleanGlbSceneAndFlagsErrorsAndWarningsWithoutMutatingHtml() {
        val assetsDir = tempFolder.newFolder("tf_assets")
        File(assetsDir, "hero.glb").writeBytes(
            buildSyntheticGlb(
                """
                {
                  "asset": { "version": "2.0" },
                  "meshes": [{"primitives": [{"attributes": {"POSITION": 0}, "indices": 1}]}],
                  "materials": [{}],
                  "textures": [],
                  "animations": [{}],
                  "accessors": [{"count": 300}, {"count": 3000}]
                }
                """.trimIndent()
            )
        )

        val cleanHtml = """
            <!DOCTYPE html>
            <html>
            <head><title>GLB Scene</title></head>
            <body>
            <script>
              window.__toonforgeReady = false;
              const renderer = new THREE.WebGLRenderer();
              const loader = new THREE.GLTFLoader();
              loader.load('https://appassets.androidplatform.net/tf-asset/hero.glb', function(gltf) {
                window.__toonforgeReady = true;
              });
              window.seekToTime = function(t) {};
            </script>
            </body>
            </html>
        """.trimIndent()
        val snapshot = cleanHtml + ""

        val cleanReport = Safe3dSupport.runStatic3dHtmlChecks(cleanHtml, tfAssetsDir = assetsDir)
        assertEquals(snapshot, cleanHtml) // read-only
        assertTrue(cleanReport.isWebGl)
        assertFalse("Unexpected errors: ${cleanReport.errors}", cleanReport.hasErrors)
        assertFalse("Unexpected warnings: ${cleanReport.warnings}", cleanReport.hasWarnings)
        assertEquals(1, cleanReport.glbModels.size)
        assertTrue(cleanReport.glbModels.first().isImported)
        assertEquals(1000L, cleanReport.glbModels.first().metadata?.estimatedTriangles)

        // Missing model error + missing ready=false + SkeletonUtils + DRACOLoader warnings
        val problematicHtml = """
            <html><body><script>
              const r = new THREE.WebGLRenderer();
              const l = new THREE.GLTFLoader();
              const d = new DRACOLoader();
              const cloned = THREE.SkeletonUtils.clone(obj);
              l.load('https://appassets.androidplatform.net/tf-asset/missing.glb', function(){});
            </script></body></html>
        """.trimIndent()
        val probReport = Safe3dSupport.runStatic3dHtmlChecks(problematicHtml, tfAssetsDir = assetsDir)
        val errCodes = probReport.errors.map { it.code }.toSet()
        val warnCodes = probReport.warnings.map { it.code }.toSet()
        assertFalse(errCodes.contains("EXTERNAL_URL"))
        assertTrue(errCodes.contains("TF_ASSET_MISSING"))
        assertTrue(warnCodes.contains("GLTF_MISSING_READY_FALSE"))
        assertTrue(warnCodes.contains("GLTF_SKELETON_UTILS"))
        assertTrue(warnCodes.contains("GLTF_DRACO_LOADER"))
    }

    @Test
    fun preflightValidator_warnsOnLargeFileSingleOver30kAndTotalOver80kTriangles() {
        val assetsDir = tempFolder.newFolder("tf_assets_heavy")
        // Two 45,000-triangle models => each > 30k, total = 90k > 80k
        val fortyFiveKBytes = buildSyntheticGlb(
            """
            {
              "asset": { "version": "2.0" },
              "meshes": [{"primitives": [{"attributes": {"POSITION": 0}, "indices": 1}]}],
              "accessors": [{"count": 3000}, {"count": 135000}]
            }
            """.trimIndent()
        )
        File(assetsDir, "m1.glb").writeBytes(fortyFiveKBytes)

        // Make m2 > 10 MB sparse/padded binary chunk
        val m2File = File(assetsDir, "m2.glb")
        m2File.writeBytes(fortyFiveKBytes)
        RandomAccessFile(m2File, "rw").use { raf ->
            raf.setLength(11L * 1024L * 1024L)
        }

        val html = """
            <html><body><script>
              window.__toonforgeReady = false;
              const l = new THREE.GLTFLoader();
              l.load('https://appassets.androidplatform.net/tf-asset/m1.glb', function(){});
              l.load('https://appassets.androidplatform.net/tf-asset/m2.glb', function(){});
            </script></body></html>
        """.trimIndent()

        val result = HtmlContractValidator.validateGlbHtmlContracts(html, tfAssetsDir = assetsDir)
        val warnCodes = result.warnings.map { it.code }.toSet()
        assertTrue(warnCodes.contains("GLB_LARGE_FILE"))
        assertTrue(warnCodes.contains("GLB_HIGH_TRIANGLES"))
        assertTrue(warnCodes.contains("GLB_TOTAL_TRIANGLES"))
    }

    // ---- 4. prepareHtmlForWebView GLTFLoader.js injection ----

    @Test
    fun prepareHtmlForWebView_injectsGltfLoaderRightAfterThreeMinJsOnlyWhenNeeded() {
        val plainSvg = "<html><head></head><body><svg></svg></body></html>"
        assertEquals(plainSvg, WebViewFrameRenderer.prepareHtmlForWebView(plainSvg))

        val htmlWithoutThreeTag = """
            <html><head><title>3D</title></head><body><script>
              const r = new THREE.WebGLRenderer();
              const l = new THREE.GLTFLoader();
            </script></body></html>
        """.trimIndent()
        val injectedBoth = WebViewFrameRenderer.prepareHtmlForWebView(htmlWithoutThreeTag, Safe3dTier.TIER_0_STANDARD)
        val expectedPair = "<script src=\"three.min.js\"></script>\n<script src=\"GLTFLoader.js\"></script>"
        assertTrue(injectedBoth.contains(expectedPair))
        assertEquals(injectedBoth, WebViewFrameRenderer.prepareHtmlForWebView(injectedBoth))

        val htmlWithExistingThreeTag = """
            <html><head>
            <script src="three.min.js"></script>
            </head><body><script>
              const r = new THREE.WebGLRenderer();
              const l = new THREE.GLTFLoader();
            </script></body></html>
        """.trimIndent()
        val injectedAfterExisting = WebViewFrameRenderer.prepareHtmlForWebView(htmlWithExistingThreeTag)
        assertTrue(injectedAfterExisting.contains("<script src=\"three.min.js\"></script>\n<script src=\"GLTFLoader.js\"></script>"))
        assertEquals(1, Regex("three\\.min\\.js").findAll(injectedAfterExisting).count())
        assertEquals(1, Regex("GLTFLoader\\.js").findAll(injectedAfterExisting).count())
        assertEquals(injectedAfterExisting, WebViewFrameRenderer.prepareHtmlForWebView(injectedAfterExisting))
    }

    // ---- 5. Async readiness polling logic ----

    @Test
    fun awaitReadyFlag_waitsWhenReadyIsFalseThenSucceedsAndTimesOutClearly() = runTest {
        var polls = 0
        var readyCallbackCalled = false
        WebViewFrameRenderer.awaitReadyFlagWithEvaluator(
            shouldAbort = { false },
            evalIsReadyStrictlyFalse = { true },
            evalIsReadyStrictlyTrue = {
                polls++
                polls >= 5
            },
            evalFallbackReady = { error("Should not use fallback when __toonforgeReady === false") },
            onAsyncModelReady = { readyCallbackCalled = true }
        )
        assertEquals(5, polls)
        assertTrue(readyCallbackCalled)

        var timedOutCallbackCalled = false
        var thrown: Throwable? = null
        try {
            WebViewFrameRenderer.awaitReadyFlagWithEvaluator(
                shouldAbort = { false },
                evalIsReadyStrictlyFalse = { true },
                evalIsReadyStrictlyTrue = { false },
                evalFallbackReady = { false },
                maxModelWaitMs = 60_000L,
                modelPollIntervalMs = 100L,
                onAsyncModelTimeout = { timedOutCallbackCalled = true }
            )
        } catch (t: Throwable) {
            thrown = t
        }
        assertTrue(timedOutCallbackCalled)
        assertTrue(thrown is WebViewModelLoadTimeoutException)
        assertEquals("The 3D models did not finish loading", thrown?.message)

        // When __toonforgeReady is NOT strictly false (e.g. undefined or true), uses legacy fallback immediately
        var fallbackCalls = 0
        var asyncTrueChecks = 0
        WebViewFrameRenderer.awaitReadyFlagWithEvaluator(
            shouldAbort = { false },
            evalIsReadyStrictlyFalse = { false },
            evalIsReadyStrictlyTrue = {
                asyncTrueChecks++
                true
            },
            evalFallbackReady = {
                fallbackCalls++
                true
            }
        )
        assertEquals(0, asyncTrueChecks)
        assertEquals(1, fallbackCalls)

        // When no .glb assets exist, 3D model waiting/timeout is bypassed immediately even if __toonforgeReady === false
        var noGlbFallbackCalls = 0
        var noGlbPollCalls = 0
        WebViewFrameRenderer.awaitReadyFlagWithEvaluator(
            shouldAbort = { false },
            evalIsReadyStrictlyFalse = { true },
            evalIsReadyStrictlyTrue = {
                noGlbPollCalls++
                false
            },
            evalFallbackReady = {
                noGlbFallbackCalls++
                true
            },
            hasGlbAssets = false
        )
        assertEquals(0, noGlbPollCalls)
        assertEquals(1, noGlbFallbackCalls)
    }

    // ---- 6. Remote .glb URL matching, deterministic caching & validation ----

    @Test
    fun remoteGlbUrlMatchingAndDeterministicCacheFilename_handlesQueryParamsAndExcludesTfAsset() {
        assertTrue(GlbAssetRepository.isRemoteGlbUrl("https://cdn.example.com/models/hero.glb"))
        assertTrue(GlbAssetRepository.isRemoteGlbUrl("https://cdn.example.com/models/Robot%20Model.GLB?v=123&token=abc"))
        assertFalse(GlbAssetRepository.isRemoteGlbUrl("http://cdn.example.com/models/hero.glb"))
        assertFalse(GlbAssetRepository.isRemoteGlbUrl("https://appassets.androidplatform.net/tf-asset/hero.glb"))
        assertFalse(GlbAssetRepository.isRemoteGlbUrl("https://cdn.example.com/models/hero.gltf"))

        val urlA = "https://cdn.example.com/assets/Robot%20Hero.glb?v=123&token=abc"
        val urlB = "https://cdn.example.com/assets/Robot%20Hero.glb?v=124&token=abc"
        val nameA1 = GlbAssetRepository.computeRemoteCacheFilename(urlA)
        val nameA2 = GlbAssetRepository.computeRemoteCacheFilename(urlA)
        val nameB = GlbAssetRepository.computeRemoteCacheFilename(urlB)

        assertEquals(nameA1, nameA2)
        assertTrue("Expected sanitized prefix: $nameA1", Regex("""^Robot_Hero_[0-9a-f]{8}\.glb$""").matches(nameA1))
        assertTrue("Different query strings must hash differently", nameA1 != nameB)
        assertTrue(GlbAssetRepository.isValidAssetFilename(nameA1))
    }

    @Test
    fun resolveOrDownloadRemoteGlb_cachesValidGlbAndRejectsInvalidOrDraco() {
        val assetsDir = tempFolder.newFolder("tf_assets_remote")
        val remoteUrl = "https://cdn.example.com/models/Knight.glb?rev=2"
        val expectedCacheName = GlbAssetRepository.computeRemoteCacheFilename(remoteUrl)
        val validGlbBytes = buildSyntheticGlb(
            """
            {
              "asset": { "version": "2.0" },
              "meshes": [{"primitives": [{"attributes": {"POSITION": 0}, "indices": 1}]}],
              "accessors": [{"count": 120}, {"count": 300}]
            }
            """.trimIndent()
        )

        var downloadCalls = 0
        val firstResult = GlbAssetRepository.resolveOrDownloadRemoteGlb(
            assetsDir = assetsDir,
            rawUrl = remoteUrl,
            downloader = { _, tmpFile ->
                downloadCalls++
                tmpFile.writeBytes(validGlbBytes)
            }
        )
        assertEquals(1, downloadCalls)
        assertFalse(firstResult.fromCache)
        assertEquals(expectedCacheName, firstResult.cacheFilename)
        assertTrue(firstResult.cacheFile?.isFile == true)
        assertTrue(firstResult.cacheFile!!.readBytes().contentEquals(validGlbBytes))
        assertEquals(null, firstResult.errorMessage)

        // Second call hits local cache without invoking downloader
        val secondResult = GlbAssetRepository.resolveOrDownloadRemoteGlb(
            assetsDir = assetsDir,
            rawUrl = remoteUrl,
            downloader = { _, _ -> error("Downloader must not run on cache hit") }
        )
        assertTrue(secondResult.fromCache)
        assertEquals(firstResult.cacheFile, secondResult.cacheFile)
        assertEquals(1, downloadCalls)

        // Unsupported Draco extension must be rejected and NOT cached
        val dracoUrl = "https://cdn.example.com/models/draco_mesh.glb"
        val dracoBytes = buildSyntheticGlb(
            """{"asset":{"version":"2.0"},"extensionsRequired":["KHR_draco_mesh_compression"]}"""
        )
        val dracoResult = GlbAssetRepository.resolveOrDownloadRemoteGlb(
            assetsDir = assetsDir,
            rawUrl = dracoUrl,
            downloader = { _, tmp -> tmp.writeBytes(dracoBytes) }
        )
        assertEquals(null, dracoResult.cacheFile)
        assertTrue(dracoResult.errorMessage?.contains("KHR_draco_mesh_compression") == true)
        assertFalse(File(assetsDir, dracoResult.cacheFilename).exists())
        assertTrue(assetsDir.listFiles()?.none { it.name.endsWith(".tmp") } == true)
    }

    @Test
    fun preflightValidator_allowsUncachedRemoteGlbAndValidatesCachedRemoteGlb() {
        val assetsDir = tempFolder.newFolder("tf_assets_remote_preflight")
        val remoteUrl = "https://cdn.example.com/chars/hero.glb?v=1"
        val html = """
            <html><body><script>
              window.__toonforgeReady = false;
              const r = new THREE.WebGLRenderer();
              const l = new THREE.GLTFLoader();
              l.load('$remoteUrl', function() { window.__toonforgeReady = true; });
            </script></body></html>
        """.trimIndent()

        // Uncached remote GLB is permitted without EXTERNAL_URL or TF_ASSET_MISSING errors
        val uncachedReport = Safe3dSupport.runStatic3dHtmlChecks(html, tfAssetsDir = assetsDir)
        assertFalse("Unexpected errors: ${uncachedReport.errors}", uncachedReport.hasErrors)
        assertEquals(1, uncachedReport.glbModels.size)
        assertTrue(uncachedReport.glbModels.first().isRemoteAutoDownload)
        assertFalse(uncachedReport.glbModels.first().isImported)

        // When cached copy is corrupt or uses Draco, validator catches it
        val cacheName = GlbAssetRepository.computeRemoteCacheFilename(remoteUrl)
        File(assetsDir, cacheName).writeBytes(
            buildSyntheticGlb("""{"asset":{"version":"2.0"},"extensionsRequired":["KHR_draco_mesh_compression"]}""")
        )
        val cachedBadReport = Safe3dSupport.runStatic3dHtmlChecks(html, tfAssetsDir = assetsDir)
        assertTrue(cachedBadReport.glbModels.first().isImported)
        assertTrue(cachedBadReport.errors.any { it.code == "GLB_UNSUPPORTED_EXTENSION" })
    }

    // ---- 7. Bundled GLTFLoader.js asset verification ----

    @Test
    fun bundledGltfLoaderAsset_isPresentNonModuleUsesEs6ClassesAndNoDeprecatedLoaderUtils() {
        val candidates = listOf(
            File("src/main/assets/GLTFLoader.js"),
            File("app/src/main/assets/GLTFLoader.js")
        )
        val loaderFile = candidates.firstOrNull { it.isFile }
        assertTrue("Expected app/src/main/assets/GLTFLoader.js to exist", loaderFile != null)

        val js = loaderFile!!.readText(Charsets.UTF_8)
        assertTrue("GLTFLoader.js must attach THREE.GLTFLoader", js.contains("THREE.GLTFLoader = GLTFLoader"))
        assertTrue("GLTFLoader must extend THREE.Loader via ES6 class", js.contains("class GLTFLoader extends THREE.Loader"))
        assertTrue("GLTFLoader constructor must call super(manager)", js.contains("super( manager )") || js.contains("super(manager)"))
        assertTrue("GLTFCubicSplineInterpolant must extend THREE.Interpolant", js.contains("class GLTFCubicSplineInterpolant extends THREE.Interpolant"))
        assertTrue("GLTFLoader must use TextDecoder for JSON decoding", js.contains("new TextDecoder().decode"))

        assertFalse(
            "GLTFLoader.js must NEVER invoke THREE.* constructors with .call(this)",
            Regex("""THREE\.[A-Za-z0-9_]+\.call\(\s*this\b""").containsMatchIn(js)
        )
        assertFalse(
            "GLTFLoader.js must NOT call deprecated THREE.LoaderUtils.decodeText",
            js.contains("LoaderUtils.decodeText")
        )
        assertFalse(
            "GLTFLoader.js must not use ES module import statements",
            Regex("""(?m)^\s*import\s+""").containsMatchIn(js)
        )
        assertFalse(
            "GLTFLoader.js must not use ES module export statements",
            Regex("""(?m)^\s*export\s+""").containsMatchIn(js)
        )
        assertFalse(
            "GLTFLoader.js must remain compatible with Three.js r128 (no Quaternion.normalizeFlat)",
            js.contains("normalizeFlat")
        )
    }
}
