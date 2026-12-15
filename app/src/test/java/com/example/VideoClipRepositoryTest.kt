package com.example

import com.example.script.DirectStoryboardParser
import com.example.model.AnimationStyle
import com.example.model.ProductionMode
import com.example.model.Safe3dTier
import com.example.render.WebViewFrameRenderer
import com.example.service.DiagnosticLogBuffer
import com.example.service.RenderBatchItem
import com.example.service.VideoGenerationService
import com.example.tts.SceneVideoClipManifest
import com.example.tts.SceneVideoRequest
import com.example.tts.TfVidUrlMatch
import com.example.tts.VideoClipRepository
import com.example.tts.VideoSourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class VideoClipRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun buildFakeJpegBytes(sizeBytes: Int = 1024): ByteArray {
        val bytes = ByteArray(sizeBytes)
        bytes[0] = 0xFF.toByte()
        bytes[1] = 0xD8.toByte()
        bytes[2] = 0xFF.toByte()
        bytes[3] = 0xE0.toByte()
        for (i in 4 until sizeBytes - 2) {
            bytes[i] = ((i * 29) and 0x7F).toByte()
        }
        bytes[sizeBytes - 2] = 0xFF.toByte()
        bytes[sizeBytes - 1] = 0xD9.toByte()
        return bytes
    }

    @Test
    fun pexelsVideoJsonParsing_filtersMp4WidthAtLeast640AndSortsWidthAscAvoiding4K() {
        val searchUrl = VideoClipRepository.buildPexelsVideoSearchUrl("cctv hallway night")
        assertTrue(searchUrl.startsWith("https://api.pexels.com/videos/search?"))
        assertTrue(searchUrl.contains("query=cctv+hallway+night"))
        assertTrue(searchUrl.contains("orientation=landscape"))
        assertTrue(searchUrl.contains("per_page=3"))

        val mixedJson = """
            {
              "videos": [
                {
                  "id": 201,
                  "video_files": [
                    {
                      "quality": "uhd",
                      "file_type": "video/mp4",
                      "width": 3840,
                      "height": 2160,
                      "link": "https://videos.pexels.com/201/4k.mp4"
                    },
                    {
                      "quality": "sd",
                      "file_type": "video/mp4",
                      "width": 320,
                      "height": 180,
                      "link": "https://videos.pexels.com/201/too_small.mp4"
                    },
                    {
                      "quality": "sd",
                      "file_type": "video/webm",
                      "width": 640,
                      "height": 360,
                      "link": "https://videos.pexels.com/201/sd.webm"
                    },
                    {
                      "quality": "sd",
                      "file_type": "video/mp4",
                      "width": 640,
                      "height": 360,
                      "link": "https://videos.pexels.com/201/sd.mp4"
                    },
                    {
                      "quality": "hd",
                      "file_type": "video/mp4",
                      "width": 1080,
                      "height": 1920,
                      "link": "https://videos.pexels.com/201/portrait_hd.mp4"
                    },
                    {
                      "quality": "hd",
                      "file_type": "video/mp4",
                      "width": 1280,
                      "height": 720,
                      "link": "https://videos.pexels.com/201/landscape_720p.mp4"
                    },
                    {
                      "quality": "hd",
                      "file_type": "video/mp4",
                      "width": 1920,
                      "height": 1080,
                      "link": "http://insecure.example.com/1080p.mp4"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val candidates = VideoClipRepository.parsePexelsVideoCandidates(mixedJson)
        assertEquals(4, candidates.size) // excludes http://, width < 640, and non-mp4
        assertEquals(
            "https://videos.pexels.com/201/sd.mp4",
            VideoClipRepository.selectBestPexelsVideoUrl(mixedJson)
        )

        val hdAnd4kJson = """
            {
              "videos": [
                {
                  "id": 202,
                  "video_files": [
                    {
                      "quality": "uhd",
                      "file_type": "video/mp4",
                      "width": 3840,
                      "height": 2160,
                      "link": "https://videos.pexels.com/202/4k.mp4"
                    },
                    {
                      "quality": "hd",
                      "file_type": "video/mp4",
                      "width": 1280,
                      "height": 720,
                      "link": "https://videos.pexels.com/202/hd_720p.mp4"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        assertEquals(
            "https://videos.pexels.com/202/hd_720p.mp4",
            VideoClipRepository.selectBestPexelsVideoUrl(hdAnd4kJson)
        )
    }

    @Test
    fun frameIndexCalculation_matches12FpsAndLoopsCleanly() {
        assertEquals(-1, VideoClipRepository.computeFrameIndex(0.5, 0))
        assertEquals(0, VideoClipRepository.computeFrameIndex(0.0, 24))
        assertEquals(0, VideoClipRepository.computeFrameIndex(-1.5, 24))
        assertEquals(0, VideoClipRepository.computeFrameIndex(Double.NaN, 24))
        assertEquals(6, VideoClipRepository.computeFrameIndex(0.5, 24))
        assertEquals(12, VideoClipRepository.computeFrameIndex(1.0, 24))
        // 2.5s * 12fps = 30; 30 % 24 = 6
        assertEquals(6, VideoClipRepository.computeFrameIndex(2.5, 24))
        // Max 120 frames (10s clip) wraps cleanly at 10.25s -> frame 3
        assertEquals(3, VideoClipRepository.computeFrameIndex(10.25, 120))
    }

    @Test
    fun cacheHitAndUrlValidationAndClearCache() {
        val vidDir = tempFolder.newFolder("tf_vid")
        val clipHash = VideoClipRepository.computeClipHash("uri:content://media/external/video/42")
        assertTrue(VideoClipRepository.isValidClipHash(clipHash))

        val validUrl = VideoClipRepository.buildFrameUrl(clipHash, 5)
        val parsedValid = VideoClipRepository.parseTfVidRequestUrl(validUrl)
        assertTrue(parsedValid is TfVidUrlMatch.Valid)
        val validMatch = parsedValid as TfVidUrlMatch.Valid
        assertEquals(clipHash, validMatch.clipHash)
        assertEquals("frame_005.jpg", validMatch.frameFilename)

        assertTrue(VideoClipRepository.parseTfVidRequestUrl("https://tf-assets.local/tf_vid/../secret/frame_000.jpg") is TfVidUrlMatch.Invalid)
        assertTrue(VideoClipRepository.parseTfVidRequestUrl("https://tf-assets.local/tf_vid/$clipHash/frame_000.jpg?x=1") is TfVidUrlMatch.Invalid)
        assertTrue(VideoClipRepository.parseTfVidRequestUrl("https://example.com/other.jpg") is TfVidUrlMatch.NotTfVid)

        val resolvedSafe = VideoClipRepository.resolveFrameFile(vidDir, clipHash, "frame_000.jpg")
        assertNotNull(resolvedSafe)
        assertNull(VideoClipRepository.resolveFrameFile(vidDir, "../escape", "frame_000.jpg"))

        val clipDir = File(vidDir, clipHash).apply { mkdirs() }
        val fakeJpeg = buildFakeJpegBytes(1024)
        for (i in 0 until 12) {
            File(clipDir, VideoClipRepository.frameFilename(i)).writeBytes(fakeJpeg)
        }
        VideoClipRepository.writeReadyMarker(clipDir, 12)
        assertEquals(12, VideoClipRepository.readCachedFrameCount(clipDir))

        var extractorCalled = false
        val cacheHit = VideoClipRepository.resolveOrExtractVideo(
            videoDir = vidDir,
            request = SceneVideoRequest(sceneId = 2, localUriString = "content://media/external/video/42"),
            pexelsApiKey = "",
            httpGetText = { _, _ -> extractorCalled = true; null },
            httpDownloadToFile = { _, _ -> extractorCalled = true },
            mp4Extractor = { _, _ -> extractorCalled = true; 0 },
            uriExtractor = { _, _ -> extractorCalled = true; 0 }
        )
        assertFalse(extractorCalled)
        assertTrue(cacheHit.fromCache)
        assertEquals(VideoSourceType.CACHE, cacheHit.source)
        assertEquals(12, cacheHit.frameUrls.size)

        val stats = VideoClipRepository.getCacheStats(vidDir)
        assertEquals(1, stats.clipCount)
        assertEquals(12, stats.frameFileCount)
        assertEquals(12L * 1024L, stats.totalBytes)

        assertEquals(1, VideoClipRepository.clearCache(vidDir))
        assertEquals(0, VideoClipRepository.getCacheStats(vidDir).clipCount)
    }

    @Test
    fun missingVideoClipOrNetworkFailureFallsBackGracefullyWithoutThrowing() {
        DiagnosticLogBuffer.clear()
        val vidDir = tempFolder.newFolder("tf_vid_fallback")

        val emptyReq = VideoClipRepository.resolveOrExtractVideo(
            videoDir = vidDir,
            request = SceneVideoRequest(sceneId = 1, videoQuery = "", localUriString = ""),
            pexelsApiKey = "",
            httpGetText = { _, _ -> null },
            httpDownloadToFile = { _, _ -> },
            mp4Extractor = { _, _ -> 0 },
            uriExtractor = { _, _ -> 0 }
        )
        assertEquals(VideoSourceType.NONE, emptyReq.source)
        assertTrue(emptyReq.frameUrls.isEmpty())

        val offlineReq = VideoClipRepository.resolveOrExtractVideo(
            videoDir = vidDir,
            request = SceneVideoRequest(sceneId = 3, videoQuery = "cctv corridor"),
            pexelsApiKey = "px_test_123",
            httpGetText = { _, _ -> throw java.io.IOException("No network") },
            httpDownloadToFile = { _, _ -> },
            mp4Extractor = { _, _ -> 0 },
            uriExtractor = { _, _ -> 0 }
        )
        assertEquals(VideoSourceType.NONE, offlineReq.source)
        assertTrue(offlineReq.frameUrls.isEmpty())
        assertTrue(
            DiagnosticLogBuffer.snapshotEntries().any {
                it.contains("[TF_VID]") && it.contains("using image/canvas fallback")
            }
        )
    }

    @Test
    fun storyboardVideoQueryParsing_webViewInjection_andBatchItemRoundTrip() {
        val html = """
            <!DOCTYPE html>
            <html>
            <head><title>CCTV Case</title></head>
            <body>
            <canvas id="stage"></canvas>
            <script>
              window.STORYBOARD_SCENES = [
                {"id":1,"speaker":"narrator","narration":"Surveillance cam 04","duration":4,"videoQuery":"cctv security hallway"},
                {"id":2,"speaker":"narrator","narration":"Procedural dossier","duration":3}
              ];
              window.seekToTime = function(t) {
                var ctx = document.getElementById('stage').getContext('2d');
                if (!window.drawTfHeroVideo(ctx, 1, t, 40, 40, 640, 360, 'cctv')) {
                  ctx.fillRect(40, 40, 640, 360);
                }
              };
            </script>
            </body>
            </html>
        """.trimIndent()

        val parsed = DirectStoryboardParser.parse(html, AnimationStyle.ATMOSPHERIC_2D_STORY)
        assertEquals(2, parsed.scenes.size)
        assertEquals("cctv security hallway", parsed.scenes[0].videoQuery)
        assertEquals("", parsed.scenes[1].videoQuery)

        val requests = VideoClipRepository.extractSceneVideoRequests(
            htmlDocument = html,
            scenes = parsed.scenes,
            attachedSceneUris = mapOf(2 to "content://media/external/video/99")
        )
        assertEquals(2, requests.size)
        assertEquals(2, requests[0].sceneId)
        assertEquals("content://media/external/video/99", requests[0].localUriString)
        assertEquals(1, requests[1].sceneId)
        assertEquals("cctv security hallway", requests[1].videoQuery)

        val manifest = SceneVideoClipManifest(
            sceneId = 1,
            clipHash = "0123456789abcdef",
            frameCount = 12,
            fps = 12,
            frameUrls = (0 until 12).map { VideoClipRepository.buildFrameUrl("0123456789abcdef", it) }
        )
        val prepared = WebViewFrameRenderer.prepareHtmlForWebView(
            htmlDocument = html,
            safe3dTier = Safe3dTier.TIER_0_STANDARD,
            sceneVideos = mapOf(1 to manifest)
        )
        assertTrue(prepared.contains("window.TF_VIDEOS="))
        assertTrue(prepared.contains("window.TF_VIDEO_ELEMENTS="))
        assertTrue(prepared.contains("window.drawTfHeroVideo="))
        assertTrue(prepared.contains("window.__tfPreloadSceneVideo="))
        assertTrue(prepared.contains("window.__tfEnsureSceneVideoFrame="))
        assertTrue(prepared.contains("window.__tfIsSceneVideoFrameReady="))
        assertTrue(prepared.contains("window.__tfReleaseOtherSceneVideos="))
        assertTrue(prepared.contains("MAX_CACHED_FRAMES="))
        assertTrue(prepared.contains("imageSmoothingQuality='high'"))
        assertTrue(prepared.contains("https://tf-assets.local/tf_vid/0123456789abcdef/frame_000.jpg"))
        assertTrue(prepared.contains("m==='cctv'"))
        assertTrue(prepared.contains("m==='noir'"))

        val item = RenderBatchItem(
            topic = "CCTV Mystery",
            style = AnimationStyle.ATMOSPHERIC_2D_STORY,
            durationSec = 30,
            voiceIdOverride = "voice1",
            productionMode = ProductionMode.FULL_AI_STORY,
            importedClipUris = emptyList(),
            scriptSourceModeOverride = null,
            directScriptOverride = html,
            sceneVideoUris = mapOf(2 to "content://media/external/video/99")
        )
        val json = VideoGenerationService.serializeBatchItemsToJson(listOf(item))
        val decoded = VideoGenerationService.deserializeBatchItemsFromJson(json)
        assertEquals(1, decoded.size)
        assertEquals(mapOf(2 to "content://media/external/video/99"), decoded[0].sceneVideoUris)
    }

    @Test
    fun insufficientFramesDeletesPartialFolderAndFallsBackCleanly() {
        val vidDir = tempFolder.newFolder("tf_vid_partial")
        val uri = "content://media/external/video/partial_clip"
        val clipHash = VideoClipRepository.computeClipHash("uri:$uri")
        val clipDir = File(vidDir, clipHash)

        val partialResult = VideoClipRepository.resolveOrExtractVideo(
            videoDir = vidDir,
            request = SceneVideoRequest(sceneId = 1, localUriString = uri),
            pexelsApiKey = "",
            httpGetText = { _, _ -> null },
            httpDownloadToFile = { _, _ -> },
            mp4Extractor = { _, _ -> 0 },
            uriExtractor = { _, outDir ->
                for (i in 0 until 5) {
                    File(outDir, VideoClipRepository.frameFilename(i)).writeBytes(buildFakeJpegBytes(512))
                }
                5 // < MIN_EXTRACTED_FRAMES (12)
            }
        )
        assertEquals(VideoSourceType.NONE, partialResult.source)
        assertTrue(partialResult.frameUrls.isEmpty())
        assertFalse("Partial folder must be deleted when < 12 frames extracted", clipDir.exists())
    }

    @Test
    fun concurrentResolveOrExtractVideoDeduplicatesInFlightJobs() {
        val vidDir = tempFolder.newFolder("tf_vid_concurrent")
        val downloadCalls = AtomicInteger(0)
        val extractCalls = AtomicInteger(0)
        val workers = 4
        val startGate = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(workers)

        try {
            val futures = (1..workers).map { idx ->
                executor.submit<VideoSourceType> {
                    startGate.await(5, TimeUnit.SECONDS)
                    val res = VideoClipRepository.resolveOrExtractVideo(
                        videoDir = vidDir,
                        request = SceneVideoRequest(sceneId = idx, videoQuery = "rainy neon alley"),
                        pexelsApiKey = "px_test_concurrent",
                        httpGetText = { _, _ ->
                            """{"videos":[{"id":1,"video_files":[{"quality":"sd","file_type":"video/mp4","width":640,"height":360,"link":"https://videos.pexels.com/1/sd.mp4"}]}]}"""
                        },
                        httpDownloadToFile = { _, dest ->
                            downloadCalls.incrementAndGet()
                            Thread.sleep(60L)
                            dest.writeBytes(ByteArray(2048) { 0x2A })
                        },
                        mp4Extractor = { _, outDir ->
                            extractCalls.incrementAndGet()
                            val fake = buildFakeJpegBytes(512)
                            for (i in 0 until 12) {
                                File(outDir, VideoClipRepository.frameFilename(i)).writeBytes(fake)
                            }
                            VideoClipRepository.writeReadyMarker(outDir, 12)
                            12
                        },
                        uriExtractor = { _, _ -> 0 }
                    )
                    res.source
                }
            }
            startGate.countDown()
            val sources = futures.map { it.get(10, TimeUnit.SECONDS) }
            assertEquals(1, downloadCalls.get())
            assertEquals(1, extractCalls.get())
            assertTrue(sources.all { it == VideoSourceType.PEXELS || it == VideoSourceType.CACHE })
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun computeTargetDimensions_preservesPortraitAndRotationAndCaps4KTo1080p() {
        assertEquals(1920 to 1080, VideoClipRepository.computeTargetDimensions(1920, 1080, 0))
        assertEquals(1080 to 1920, VideoClipRepository.computeTargetDimensions(1080, 1920, 0))
        assertEquals(1080 to 1920, VideoClipRepository.computeTargetDimensions(1920, 1080, 90))
        assertEquals(1080 to 1920, VideoClipRepository.computeTargetDimensions(1920, 1080, 270))
        assertEquals(1920 to 1080, VideoClipRepository.computeTargetDimensions(3840, 2160, 0))
        assertEquals(1080 to 1920, VideoClipRepository.computeTargetDimensions(3840, 2160, 90))
        assertEquals(720 to 1280, VideoClipRepository.computeTargetDimensions(720, 1280, 0))
        assertEquals(1440 to 1080, VideoClipRepository.computeTargetDimensions(1440, 1080, 0))
        assertEquals(
            VideoClipRepository.TARGET_WIDTH to VideoClipRepository.TARGET_HEIGHT,
            VideoClipRepository.computeTargetDimensions(0, 0, 0)
        )
    }

    @Test
    fun legacyV1CacheMarker_invalidatesOld360pCacheForHdReExtraction() {
        val vidDir = tempFolder.newFolder("tf_vid_legacy")
        val clipHash = VideoClipRepository.computeClipHash("uri:content://media/external/video/legacy360")
        val clipDir = File(vidDir, clipHash).apply { mkdirs() }
        val fakeJpeg = buildFakeJpegBytes(1024)
        for (i in 0 until 12) {
            File(clipDir, VideoClipRepository.frameFilename(i)).writeBytes(fakeJpeg)
        }
        // Old v1 marker without version field (640x360 cache)
        File(clipDir, ".ready.json").writeText(
            """{"frameCount":12,"fps":12,"width":640,"height":360}""",
            Charsets.UTF_8
        )
        assertEquals(0, VideoClipRepository.readCachedFrameCount(clipDir))

        // Writing current HD marker restores valid cache hit
        VideoClipRepository.writeReadyMarker(clipDir, 12, 1080, 1920)
        assertEquals(12, VideoClipRepository.readCachedFrameCount(clipDir))
    }
}
