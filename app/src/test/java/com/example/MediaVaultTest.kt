package com.example

import com.example.data.MediaVaultEntry
import com.example.data.MediaVaultRepository
import com.example.model.ActorAction
import com.example.model.ActorRole
import com.example.model.AnimationStyle
import com.example.model.CameraMotion
import com.example.model.SceneMediaType
import com.example.model.SceneScript
import com.example.model.SceneVideoAttachment
import com.example.model.WorldFx
import com.example.render.ExternalClipFrameSource
import com.example.render.WebViewFrameRenderer
import com.example.script.DirectStoryboardParser
import com.example.script.JsonSanitizer
import com.example.script.TagalogNarrationValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MediaVaultTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun testScene(
        sceneId: Int,
        narration: String,
        mediaFile: String = ""
    ) = SceneScript(
        sceneId = sceneId,
        tagalogNarration = narration,
        backgroundPrompt = "Obsidian stage",
        cameraMotion = CameraMotion.ZOOM_IN,
        actorRole = ActorRole.NARRATOR,
        actorAction = ActorAction.TALK_BOUNCE,
        worldFx = WorldFx.NONE,
        mediaFile = mediaFile
    )

    @Test
    fun sanitizePreservingExactFilename_keepsExactCharactersAndBlocksTraversal() {
        assertEquals(
            "Hero_Shot 01-FINAL.png",
            MediaVaultRepository.sanitizePreservingExactFilename("Hero_Shot 01-FINAL.png", SceneMediaType.IMAGE)
        )
        assertEquals(
            "Intro Clip.mp4",
            MediaVaultRepository.sanitizePreservingExactFilename("../folder/Intro Clip.mp4", SceneMediaType.VIDEO)
        )
        assertEquals(
            "clean.jpg",
            MediaVaultRepository.sanitizePreservingExactFilename("C:\\Users\\test\\clean.jpg", SceneMediaType.IMAGE)
        )
        assertEquals(
            "photo_without_ext.jpg",
            MediaVaultRepository.sanitizePreservingExactFilename("photo_without_ext", SceneMediaType.IMAGE)
        )
        assertEquals(
            "clip_no_ext.mp4",
            MediaVaultRepository.sanitizePreservingExactFilename("clip_no_ext", SceneMediaType.VIDEO)
        )
    }

    @Test
    fun normalizeRequestedFileName_extractsNameFromUrlsAndPrefixes() {
        assertEquals("hero.jpg", MediaVaultRepository.normalizeRequestedFileName("hero.jpg"))
        assertEquals("hero.jpg", MediaVaultRepository.normalizeRequestedFileName("tf_media/hero.jpg"))
        assertEquals(
            "Hero Shot 01.png",
            MediaVaultRepository.normalizeRequestedFileName("https://tf-assets.local/tf_media/Hero%20Shot%2001.png?v=2")
        )
        assertEquals("", MediaVaultRepository.normalizeRequestedFileName("../secret.jpg"))
        assertEquals("", MediaVaultRepository.normalizeRequestedFileName("sub/hero.jpg"))
    }

    @Test
    fun resolveVaultEntryByName_handlesExactCaseInsensitiveAndStemMatch() {
        val dir = tempFolder.newFolder("tf_media")
        val f1 = File(dir, "Hero_Shot 01.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val f2 = File(dir, "OutroClip.mp4").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        val entries = listOf(
            MediaVaultEntry("Hero_Shot 01.png", f1.absolutePath, f1.length(), 100L, SceneMediaType.IMAGE),
            MediaVaultEntry("OutroClip.mp4", f2.absolutePath, f2.length(), 100L, SceneMediaType.VIDEO)
        )

        assertEquals("Hero_Shot 01.png", MediaVaultRepository.resolveVaultEntryByName("Hero_Shot 01.png", entries)?.fileName)
        assertEquals("Hero_Shot 01.png", MediaVaultRepository.resolveVaultEntryByName("hero_shot 01.png", entries)?.fileName)
        assertEquals("OutroClip.mp4", MediaVaultRepository.resolveVaultEntryByName("outroclip", entries)?.fileName)
        assertNull(MediaVaultRepository.resolveVaultEntryByName("missing_file.mp4", entries))
    }

    @Test
    fun resolveSceneMediaBindings_enforcesOverridePriorityAndExactSceneMatch() {
        val dir = tempFolder.newFolder("vault_bind")
        val fHero = File(dir, "hero.jpg").apply { writeBytes(byteArrayOf(1)) }
        val fIntro = File(dir, "intro.mp4").apply { writeBytes(byteArrayOf(2)) }
        val fOverride = File(dir, "override_clip.mp4").apply { writeBytes(byteArrayOf(3)) }

        val entries = listOf(
            MediaVaultEntry("hero.jpg", fHero.absolutePath, fHero.length(), 100L, SceneMediaType.IMAGE),
            MediaVaultEntry("intro.mp4", fIntro.absolutePath, fIntro.length(), 100L, SceneMediaType.VIDEO)
        )

        val scenes = listOf(
            testScene(sceneId = 1, narration = "Scene 1", mediaFile = "intro.mp4"),
            testScene(sceneId = 2, narration = "Scene 2 (no media)"),
            testScene(sceneId = 3, narration = "Scene 3", mediaFile = "hero.jpg"),
            testScene(sceneId = 4, narration = "Scene 4", mediaFile = "not_in_vault.png")
        )

        val overrides = listOf(
            SceneVideoAttachment(
                sceneId = 1,
                uriString = "file://${fOverride.absolutePath}",
                displayName = "override_clip.mp4",
                mediaType = SceneMediaType.VIDEO
            )
        )

        val bindings = MediaVaultRepository.resolveSceneMediaBindings(
            scenes = scenes,
            perSceneOverrides = overrides,
            vaultEntries = entries
        )

        // Scene 1: Per-Scene Override wins over script "intro.mp4"
        assertEquals("file://${fOverride.absolutePath}", bindings.sceneVideoUris[1])
        // Scene 2: Unassigned stays unassigned
        assertFalse(bindings.sceneVideoUris.containsKey(2))
        assertFalse(bindings.sceneImageUris.containsKey(2))
        // Scene 3: Pulls exact "hero.jpg" from Vault
        assertTrue(bindings.sceneImageUris[3].orEmpty().endsWith("hero.jpg"))
        assertEquals("hero.jpg", bindings.matchedVaultFiles[3]?.fileName)
        // Scene 4: Reported in unresolvedScriptFiles
        assertEquals(listOf(4 to "not_in_vault.png"), bindings.unresolvedScriptFiles)

        // With cycleUnassignedScenes = false, Scene 2 must NOT borrow Scene 1 or Scene 3 media
        val sceneIds = listOf(1, 2, 3, 4)
        val combinedSlots = mapOf(1 to "override_clip.mp4", 3 to "hero.jpg")
        assertEquals(
            "override_clip.mp4",
            ExternalClipFrameSource.resolveSlotForSceneIndex(0, sceneIds, combinedSlots, emptyList(), cycleUnassignedScenes = false)
        )
        assertNull(
            ExternalClipFrameSource.resolveSlotForSceneIndex(1, sceneIds, combinedSlots, emptyList(), cycleUnassignedScenes = false)
        )
        assertEquals(
            "hero.jpg",
            ExternalClipFrameSource.resolveSlotForSceneIndex(2, sceneIds, combinedSlots, emptyList(), cycleUnassignedScenes = false)
        )
    }

    @Test
    fun jsonAndPlainTextAndHtmlParsers_extractExactMediaFilenamesAndStripTtsTags() {
        // 1. JSON format with "media" and minimal keys
        val jsonScript = """
            {
              "scenes": [
                { "scene_id": 1, "narration": "Panimula ng kwento.", "media": "intro_clip.mp4" },
                { "scene_id": 2, "narration": "Gitnang bahagi.", "image_file": "Hero Photo 02.jpg" }
              ]
            }
        """.trimIndent()
        val parsedJson = JsonSanitizer.parseAndValidateScenes(jsonScript)
        assertEquals(2, parsedJson.size)
        assertEquals("intro_clip.mp4", parsedJson[0].mediaFile)
        assertEquals("Hero Photo 02.jpg", parsedJson[1].mediaFile)

        // 2. Plain text format with [media: ...] and @media(...)
        val plainScript = """
            [media: scene_one.mp4] Unang eksena ng video na ito.

            @media(Hero Shot 02.png) Pangalawang eksena na may larawan.

            Walang media tag sa ikatlong eksena.
        """.trimIndent()
        val parsedPlain = DirectStoryboardParser.parse(plainScript, AnimationStyle.ATMOSPHERIC_2D_STORY)
        assertEquals(3, parsedPlain.scenes.size)
        assertEquals("scene_one.mp4", parsedPlain.scenes[0].mediaFile)
        assertEquals("Unang eksena ng video na ito.", parsedPlain.scenes[0].tagalogNarration)
        assertEquals("Hero Shot 02.png", parsedPlain.scenes[1].mediaFile)
        assertEquals("Pangalawang eksena na may larawan.", parsedPlain.scenes[1].tagalogNarration)
        assertEquals("", parsedPlain.scenes[2].mediaFile)

        // 3. TTS cleaners strip media directives while keeping valid narration
        val ttsClean = TagalogNarrationValidator.cleanForTts("[media: clip_1.mp4] [whispers] Mag-ingat ka.")
        assertFalse(ttsClean.contains("clip_1.mp4"))
        assertEquals("Mag-ingat ka.", ttsClean)

        val audioTagClean = TagalogNarrationValidator.cleanPreservingAudioTags("[media: clip_1.mp4] [whispers] Mag-ingat ka.")
        assertFalse(audioTagClean.contains("clip_1.mp4"))
        assertEquals("[whispers] Mag-ingat ka.", audioTagClean)

        // 4. Custom HTML STORYBOARD_SCENES extraction + TF_MEDIA_FILES helper injection
        val htmlDoc = """
            <!DOCTYPE html><html><head></head><body>
            <canvas id="c"></canvas>
            <script>
              window.STORYBOARD_SCENES = [
                { id: 1, speaker: "narrator", narration: "Unang frame.", media: "bg_open.jpg", duration: 3.0 },
                { id: 2, speaker: "narrator", narration: "Ikalawa.", mediaFile: "action_2.mp4", duration: 4.0 }
              ];
              function draw() { window.drawTfMediaByName(ctx, 'bg_open.jpg', 0, 0, 100, 100); }
            </script></body></html>
        """.trimIndent()
        val parsedHtml = DirectStoryboardParser.parse(htmlDoc, AnimationStyle.ATMOSPHERIC_2D_STORY)
        assertEquals(2, parsedHtml.scenes.size)
        assertEquals("bg_open.jpg", parsedHtml.scenes[0].mediaFile)
        assertEquals("action_2.mp4", parsedHtml.scenes[1].mediaFile)

        val dir = tempFolder.newFolder("html_vault")
        val fBg = File(dir, "bg_open.jpg").apply { writeBytes(byteArrayOf(1, 2)) }
        val prepared = WebViewFrameRenderer.prepareHtmlForWebView(
            htmlDocument = htmlDoc,
            vaultEntries = listOf(
                MediaVaultEntry("bg_open.jpg", fBg.absolutePath, fBg.length(), 10L, SceneMediaType.IMAGE)
            )
        )
        assertTrue(prepared.contains("tf-media-files-bootstrap"))
        assertTrue(prepared.contains("window.TF_MEDIA_FILES"))
        assertTrue(prepared.contains("https://tf-assets.local/tf_media/bg_open.jpg"))
    }

    @Test
    fun repositoryStorage_preservesExactFilenameOverwritesDuplicatesDeletesAndClears() {
        val sandboxFilesDir = tempFolder.newFolder("app_files")
        val mockCtx = object : android.content.ContextWrapper(null) {
            override fun getFilesDir(): File = sandboxFilesDir
            override fun getApplicationContext(): android.content.Context = this
        }
        val repo = MediaVaultRepository(mockCtx)

        val first = repo.importStreamReplacingExactName(
            rawFileName = "Scene_Hero 01.png",
            mediaType = SceneMediaType.IMAGE,
            inputStream = "OLD_IMAGE_BYTES".toByteArray().inputStream()
        )
        assertFalse(first.replacedExisting)
        assertEquals("Scene_Hero 01.png", first.fileName)
        assertEquals(1, repo.listEntries().size)

        // Upload duplicate filename -> must overwrite older file instead of renaming
        val second = repo.importStreamReplacingExactName(
            rawFileName = "Scene_Hero 01.png",
            mediaType = SceneMediaType.IMAGE,
            inputStream = "NEW_UPDATED_BYTES_V2".toByteArray().inputStream()
        )
        assertTrue(second.replacedExisting)
        assertEquals("Scene_Hero 01.png", second.fileName)
        assertEquals(1, repo.listEntries().size)
        assertEquals("NEW_UPDATED_BYTES_V2", File(second.entry.filePath).readText())

        // Add second file, delete first, clear remaining
        repo.importStreamReplacingExactName(
            rawFileName = "Outro.mp4",
            mediaType = SceneMediaType.VIDEO,
            inputStream = "VIDEO_BYTES".toByteArray().inputStream()
        )
        assertEquals(2, repo.listEntries().size)
        assertTrue(repo.deleteEntry("Scene_Hero 01.png"))
        assertEquals(1, repo.listEntries().size)
        assertEquals("Outro.mp4", repo.listEntries().first().fileName)

        assertEquals(1, repo.clearAll())
        assertTrue(repo.listEntries().isEmpty())
    }
}
