package com.example

import com.example.script.DirectStoryboardParser
import com.example.model.AnimationStyle
import com.example.model.Safe3dTier
import com.example.render.WebViewFrameRenderer
import com.example.service.DiagnosticLogBuffer
import com.example.tts.ImageAssetRepository
import com.example.tts.ImageSourceType
import com.example.tts.TfImgUrlMatch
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

class ImageAssetRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun buildFakeJpegBytes(sizeBytes: Int = 2048): ByteArray {
        val bytes = ByteArray(sizeBytes)
        bytes[0] = 0xFF.toByte()
        bytes[1] = 0xD8.toByte()
        bytes[2] = 0xFF.toByte()
        bytes[3] = 0xE0.toByte()
        for (i in 4 until sizeBytes - 2) {
            bytes[i] = ((i * 17) and 0x7F).toByte()
        }
        bytes[sizeBytes - 2] = 0xFF.toByte()
        bytes[sizeBytes - 1] = 0xD9.toByte()
        return bytes
    }

    @Test
    fun wikimediaCommonsJsonParsing_extractsThumbUrlAndFiltersSmallAndSvgImages() {
        val searchUrl = ImageAssetRepository.buildWikimediaSearchUrl("abandoned hospital corridor")
        assertTrue(searchUrl.startsWith("https://commons.wikimedia.org/w/api.php?"))
        assertTrue(searchUrl.contains("gsrsearch=filetype:bitmap+abandoned+hospital+corridor"))
        assertTrue(searchUrl.contains("iiurlwidth=1280"))

        val json = """
            {
              "query": {
                "pages": {
                  "101": {
                    "title": "File:Tiny_icon.png",
                    "imageinfo": [{
                      "width": 128,
                      "height": 128,
                      "thumburl": "https://upload.wikimedia.org/tiny_icon.png",
                      "url": "https://upload.wikimedia.org/tiny_icon_orig.png"
                    }]
                  },
                  "102": {
                    "title": "File:Narrow_portrait.jpg",
                    "imageinfo": [{
                      "width": 500,
                      "height": 900,
                      "thumburl": "https://upload.wikimedia.org/narrow.jpg"
                    }]
                  },
                  "103": {
                    "title": "File:Vector_diagram.svg",
                    "imageinfo": [{
                      "width": 1600,
                      "height": 900,
                      "url": "https://upload.wikimedia.org/diagram.svg"
                    }]
                  },
                  "104": {
                    "title": "File:Tall_building.jpg",
                    "imageinfo": [{
                      "width": 800,
                      "height": 1200,
                      "thumburl": "https://upload.wikimedia.org/tall_building_800.jpg"
                    }]
                  },
                  "105": {
                    "title": "File:Abandoned_corridor.jpg",
                    "imageinfo": [{
                      "width": 1920,
                      "height": 1080,
                      "thumburl": "https://upload.wikimedia.org/thumb/corridor_1280.jpg",
                      "url": "https://upload.wikimedia.org/orig/corridor.jpg"
                    }]
                  }
                }
              }
            }
        """.trimIndent()

        val candidates = ImageAssetRepository.parseWikimediaSearchCandidates(json)
        assertEquals(2, candidates.size)
        // Landscape 1920x1080 thumburl is ranked first over portrait 800x1200
        assertEquals("https://upload.wikimedia.org/thumb/corridor_1280.jpg", candidates[0].url)
        assertEquals(1920, candidates[0].width)
        assertEquals(1080, candidates[0].height)
        assertEquals("https://upload.wikimedia.org/tall_building_800.jpg", candidates[1].url)
    }

    @Test
    fun pexelsJsonParsing_prefersLarge2xAndFallsBackToLarge() {
        val url = ImageAssetRepository.buildPexelsSearchUrl("foggy pine forest night")
        assertTrue(url.startsWith("https://api.pexels.com/v1/search?"))
        assertTrue(url.contains("query=foggy+pine+forest+night"))
        assertTrue(url.contains("orientation=landscape"))
        assertTrue(url.contains("per_page=5"))

        val json = """
            {
              "photos": [
                {
                  "id": 11,
                  "src": {
                    "original": "https://images.pexels.com/photos/11/orig.jpeg",
                    "large2x": "https://images.pexels.com/photos/11/large2x.jpeg",
                    "large": "https://images.pexels.com/photos/11/large.jpeg"
                  }
                },
                {
                  "id": 12,
                  "src": {
                    "large2x": "",
                    "large": "https://images.pexels.com/photos/12/large.jpeg"
                  }
                }
              ]
            }
        """.trimIndent()

        val urls = ImageAssetRepository.parsePexelsImageUrls(json)
        assertEquals(2, urls.size)
        assertEquals("https://images.pexels.com/photos/11/large2x.jpeg", urls[0])
        assertEquals("https://images.pexels.com/photos/12/large.jpeg", urls[1])
    }

    @Test
    fun cacheFilenameSanitizationAndCacheHitAndClear() {
        val traversal = ImageAssetRepository.cacheFilenameForQuery("../../etc/passwd?foo=1&bar=2")
        assertFalse(traversal.contains(".."))
        assertFalse(traversal.contains("/"))
        assertFalse(traversal.contains("\\"))
        assertTrue(ImageAssetRepository.isValidImageFilename(traversal))
        assertTrue(traversal.endsWith(".jpg"))

        val cleanName = ImageAssetRepository.cacheFilenameForQuery("Manila Old Bridge 1945!")
        assertTrue(cleanName.startsWith("manila_old_bridge_1945_"))
        assertTrue(ImageAssetRepository.isValidImageFilename(cleanName))

        val imgDir = tempFolder.newFolder("tf_img")
        val target = ImageAssetRepository.resolveCacheFile(imgDir, "dark alley rain", "auto")!!
        val fakeJpeg = buildFakeJpegBytes(3072)
        target.writeBytes(fakeJpeg)

        var httpCalled = false
        val hit = ImageAssetRepository.resolveOrDownloadImage(
            imgDir = imgDir,
            rawQuery = "dark alley rain",
            rawSource = "auto",
            pexelsApiKey = "",
            httpGetText = { _, _ -> httpCalled = true; null },
            httpDownloadBytes = { _ -> httpCalled = true; null },
            bitmapTranscoder = { it }
        )
        assertFalse(httpCalled)
        assertTrue(hit.fromCache)
        assertEquals(ImageSourceType.CACHE, hit.source)
        assertEquals(target.absolutePath, hit.file?.absolutePath)

        val statsBefore = ImageAssetRepository.getCacheStats(imgDir)
        assertEquals(1, statsBefore.fileCount)
        assertEquals(3072L, statsBefore.totalBytes)

        val removed = ImageAssetRepository.clearCache(imgDir)
        assertEquals(1, removed)
        assertEquals(0, ImageAssetRepository.getCacheStats(imgDir).fileCount)
    }

    @Test
    fun autoFallbackToPexelsAndGracefulEmptyOnNetworkFailure() {
        DiagnosticLogBuffer.clear()
        val imgDir = tempFolder.newFolder("tf_img_fallback")
        val transcodedJpeg = buildFakeJpegBytes(2400)

        var pexelsAuthHeader: String? = null
        val pexelsResult = ImageAssetRepository.resolveOrDownloadImage(
            imgDir = imgDir,
            rawQuery = "empty courtroom",
            rawSource = "auto",
            pexelsApiKey = "px_test_key_999",
            httpGetText = { url, headers ->
                if (url.contains("commons.wikimedia.org")) {
                    """{"query":{"pages":{}}}"""
                } else {
                    pexelsAuthHeader = headers["Authorization"]
                    """{"photos":[{"src":{"large2x":"https://images.pexels.com/photos/7/large2x.jpeg"}}]}"""
                }
            },
            httpDownloadBytes = { _ -> transcodedJpeg },
            bitmapTranscoder = { it }
        )

        assertEquals("px_test_key_999", pexelsAuthHeader)
        assertEquals(ImageSourceType.PEXELS, pexelsResult.source)
        assertNotNull(pexelsResult.file)
        assertTrue(pexelsResult.file!!.exists())

        // Offline / exception case should never throw and must emit TF_IMG diagnostic log
        val offlineResult = ImageAssetRepository.resolveOrDownloadImage(
            imgDir = imgDir,
            rawQuery = "abandoned lighthouse",
            rawSource = "auto",
            pexelsApiKey = "",
            httpGetText = { _, _ -> throw java.io.IOException("Offline") },
            httpDownloadBytes = { _ -> null },
            bitmapTranscoder = { it }
        )
        assertEquals(ImageSourceType.NONE, offlineResult.source)
        assertNull(offlineResult.file)
        assertFalse(offlineResult.fromCache)

        val logs = DiagnosticLogBuffer.snapshotEntries()
        assertTrue(
            logs.any {
                it.contains("[TF_IMG] No image cached for 'abandoned lighthouse', using procedural canvas fallback")
            }
        )
    }

    @Test
    fun storyboardImageQueryParsingAndWebViewInjection() {
        val html = """
            <!DOCTYPE html>
            <html>
            <head><title>Docu</title></head>
            <body>
            <canvas id="stage"></canvas>
            <script>
              window.STORYBOARD_SCENES = [
                {"id":1,"speaker":"narrator","narration":"Opening dossier","duration":4,"imageQuery":"1950s radar station","imageSource":"wikimedia"},
                {"id":2,"speaker":"narrator","narration":"No photo needed","duration":3}
              ];
              window.seekToTime = function(t) {
                var ctx = document.getElementById('stage').getContext('2d');
                window.drawTfHeroImage(ctx, 1, 0, 0, 1280, 720, 'noir');
              };
            </script>
            </body>
            </html>
        """.trimIndent()

        val parsed = DirectStoryboardParser.parse(html, AnimationStyle.ATMOSPHERIC_2D_STORY)
        assertEquals(2, parsed.scenes.size)
        assertEquals("1950s radar station", parsed.scenes[0].imageQuery)
        assertEquals("wikimedia", parsed.scenes[0].imageSource)
        assertEquals("", parsed.scenes[1].imageQuery)

        val requests = ImageAssetRepository.extractSceneImageRequests(html, parsed.scenes)
        assertEquals(1, requests.size)
        assertEquals(1, requests[0].sceneId)
        assertEquals("1950s radar station", requests[0].imageQuery)
        assertEquals("wikimedia", requests[0].imageSource)

        val fakeDataUrl = ImageAssetRepository.encodeJpegDataUrl(buildFakeJpegBytes(1200))
        val prepared = WebViewFrameRenderer.prepareHtmlForWebView(
            htmlDocument = html,
            safe3dTier = Safe3dTier.TIER_0_STANDARD,
            sceneImagesDataUrls = mapOf(1 to fakeDataUrl)
        )
        assertTrue(prepared.contains("window.TF_IMAGES="))
        assertTrue(prepared.contains("window.TF_IMAGE_ELEMENTS="))
        assertTrue(prepared.contains("img.decode"))
        assertTrue(prepared.contains("window.drawTfHeroImage="))
        assertTrue(prepared.contains("data:image/jpeg;base64,"))

        val virtualImgUrl = ImageAssetRepository.buildImageUrl("radar_station_1234abcd.jpg")
        assertEquals("https://tf-assets.local/tf_img/radar_station_1234abcd.jpg", virtualImgUrl)
        assertTrue(ImageAssetRepository.parseTfImgRequestUrl(virtualImgUrl) is TfImgUrlMatch.Valid)
        assertTrue(ImageAssetRepository.parseTfImgRequestUrl("https://tf-assets.local/tf_img/../secret.jpg") is TfImgUrlMatch.Invalid)
        assertTrue(ImageAssetRepository.parseTfImgRequestUrl("https://tf-assets.local/tf_img/foo.jpg?v=1") is TfImgUrlMatch.Invalid)
        assertTrue(ImageAssetRepository.parseTfImgRequestUrl("https://example.com/foo.jpg") is TfImgUrlMatch.NotTfImg)

        val zeroBase64Prepared = WebViewFrameRenderer.prepareHtmlForWebView(
            htmlDocument = html,
            safe3dTier = Safe3dTier.TIER_0_STANDARD,
            sceneImagesDataUrls = mapOf(1 to virtualImgUrl)
        )
        assertTrue(zeroBase64Prepared.contains(virtualImgUrl))
        assertFalse(zeroBase64Prepared.contains("data:image/jpeg;base64,"))
    }

    @Test
    fun concurrentResolveOrDownloadImageDeduplicatesInFlightJobs() {
        val imgDir = tempFolder.newFolder("tf_img_concurrent")
        val searchCalls = AtomicInteger(0)
        val downloadCalls = AtomicInteger(0)
        val fakeJpeg = buildFakeJpegBytes(2400)
        val workers = 4
        val startGate = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(workers)

        try {
            val futures = (1..workers).map {
                executor.submit<ImageSourceType> {
                    startGate.await(5, TimeUnit.SECONDS)
                    val res = ImageAssetRepository.resolveOrDownloadImage(
                        imgDir = imgDir,
                        rawQuery = "foggy dockyard 1970",
                        rawSource = "wikimedia",
                        pexelsApiKey = "",
                        httpGetText = { _, _ ->
                            searchCalls.incrementAndGet()
                            Thread.sleep(50L)
                            """{"query":{"pages":{"1":{"title":"File:Dock.jpg","imageinfo":[{"width":1280,"height":720,"thumburl":"https://upload.wikimedia.org/dock.jpg"}]}}}}"""
                        },
                        httpDownloadBytes = { _ ->
                            downloadCalls.incrementAndGet()
                            Thread.sleep(40L)
                            fakeJpeg
                        },
                        bitmapTranscoder = { it }
                    )
                    res.source
                }
            }
            startGate.countDown()
            val sources = futures.map { it.get(10, TimeUnit.SECONDS) }
            assertEquals(1, searchCalls.get())
            assertEquals(1, downloadCalls.get())
            assertTrue(sources.all { it == ImageSourceType.WIKIMEDIA || it == ImageSourceType.CACHE })
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun localAttachedSceneImagesPrioritizeLocalUriRequests() {
        val scenes = listOf(
            com.example.model.SceneScript(
                sceneId = 1,
                tagalogNarration = "Unang eksena may attached local photo kahit may imageQuery.",
                backgroundPrompt = "city",
                cameraMotion = com.example.model.CameraMotion.ZOOM_IN,
                actorRole = com.example.model.ActorRole.NARRATOR,
                actorAction = com.example.model.ActorAction.TALK_BOUNCE,
                worldFx = com.example.model.WorldFx.NONE,
                imageQuery = "manila skyline",
                imageSource = "wikimedia"
            ),
            com.example.model.SceneScript(
                sceneId = 2,
                tagalogNarration = "Pangalawang eksena may attached local photo lang.",
                backgroundPrompt = "room",
                cameraMotion = com.example.model.CameraMotion.PAN_LEFT,
                actorRole = com.example.model.ActorRole.NARRATOR,
                actorAction = com.example.model.ActorAction.TALK_BOUNCE,
                worldFx = com.example.model.WorldFx.NONE
            )
        )

        val requests = ImageAssetRepository.extractSceneImageRequests(
            htmlDocument = null,
            scenes = scenes,
            attachedSceneImages = mapOf(
                1 to "file:///data/user/0/com.example/files/scene_media/scene1.jpg",
                2 to "file:///data/user/0/com.example/files/scene_media/scene2.png"
            )
        )

        assertEquals(2, requests.size)
        assertEquals(1, requests[0].sceneId)
        assertEquals("file:///data/user/0/com.example/files/scene_media/scene1.jpg", requests[0].localUriString)
        assertEquals("manila skyline", requests[0].imageQuery)
        assertEquals(2, requests[1].sceneId)
        assertEquals("local", requests[1].imageSource)
        assertEquals("file:///data/user/0/com.example/files/scene_media/scene2.png", requests[1].localUriString)
    }
}
