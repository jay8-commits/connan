package com.example

import com.example.script.DirectStoryboardParser
import com.example.model.AnimationStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets

class GoldenStoryboardRegressionTest {

    private data class ExpectedScene(
        val speaker: String,
        val narration: String,
        val durationSec: Double
    )

    private fun readFixtureBytes(fileName: String): ByteArray {
        val stream = javaClass.classLoader?.getResourceAsStream("fixtures/$fileName")
        if (stream != null) {
            return stream.use { it.readBytes() }
        }
        val candidates = listOf(
            File("src/test/resources/fixtures/$fileName"),
            File("app/src/test/resources/fixtures/$fileName")
        )
        val file = candidates.firstOrNull { it.exists() }
        requireNotNull(file) { "Fixture not found: $fileName" }
        return file.readBytes()
    }

    private fun readFixtureText(fileName: String): String =
        String(readFixtureBytes(fileName), StandardCharsets.UTF_8)

    private fun assertGoldenScenes(
        fixtureName: String,
        expected: List<ExpectedScene>
    ) {
        val html = readFixtureText(fixtureName)
        val parsed = DirectStoryboardParser.parse(
            rawInput = html,
            style = AnimationStyle.ATMOSPHERIC_2D_STORY
        )
        assertEquals("$fixtureName scene count", expected.size, parsed.scenes.size)
        expected.forEachIndexed { idx, exp ->
            val actual = parsed.scenes[idx]
            assertEquals("$fixtureName scene[$idx] speaker", exp.speaker, actual.speaker)
            assertEquals("$fixtureName scene[$idx] narration", exp.narration, actual.tagalogNarration)
            assertEquals("$fixtureName scene[$idx] durationSec", exp.durationSec, actual.durationSec, 0.0001)
        }
    }

    @Test
    fun `all 6 fixtures define required window hooks`() {
        val fixtures = listOf(
            "fixture_01_cat_rat_4_scenes.html",
            "fixture_02_single_narrator_6_scenes.html",
            "fixture_03_script_tag_json.html",
            "fixture_04_bom_crlf_fenced.html",
            "fixture_05_legacy_start_end.html",
            "fixture_06_punctuation_tagalog.html"
        )
        val requiredHooks = listOf(
            "window.setSceneTimings",
            "window.setAspectRatio",
            "window.seekToTime",
            "window.setSceneTime",
            "window.__toonforgeReady"
        )
        fixtures.forEach { name ->
            val text = readFixtureText(name)
            requiredHooks.forEach { hook ->
                assertTrue("$name missing hook $hook", text.contains(hook))
            }
        }
    }

    @Test
    fun `fixture 01 minimal cat and rat 4 scenes matches golden output`() {
        assertGoldenScenes(
            fixtureName = "fixture_01_cat_rat_4_scenes.html",
            expected = listOf(
                ExpectedScene(
                    speaker = "rat",
                    narration = "Nakita mo ba kung saan napunta ang gintong susi ng bodega?",
                    durationSec = 3.2
                ),
                ExpectedScene(
                    speaker = "cat",
                    narration = "Huminahon ka muna, nakita ko itong nakatago sa ilalim ng mesa.",
                    durationSec = 3.8
                ),
                ExpectedScene(
                    speaker = "rat",
                    narration = "Tara na agad bago pa magising ang bantay sa kabilang pinto!",
                    durationSec = 3.5
                ),
                ExpectedScene(
                    speaker = "cat",
                    narration = "Magaling, sabay nating buksan ang lumang baul ngayong gabi.",
                    durationSec = 3.6
                )
            )
        )
    }

    @Test
    fun `fixture 02 single narrator 6 scenes matches golden output`() {
        assertGoldenScenes(
            fixtureName = "fixture_02_single_narrator_6_scenes.html",
            expected = listOf(
                ExpectedScene(
                    speaker = "narrator",
                    narration = "Sa tahimik na baryo sa tabi ng ilog, may lumang parol na laging nakasindi.",
                    durationSec = 4.0
                ),
                ExpectedScene(
                    speaker = "narrator",
                    narration = "Walang nakakaalam kung sino ang naglalagay ng langis gabi-gabi.",
                    durationSec = 3.6
                ),
                ExpectedScene(
                    speaker = "narrator",
                    narration = "Isang gabing maulan, biglang namatay ang apoy sa gitna ng hangin.",
                    durationSec = 3.8
                ),
                ExpectedScene(
                    speaker = "narrator",
                    narration = "Every villager gathered near the wooden bridge to watch the dark sky.",
                    durationSec = 3.7
                ),
                ExpectedScene(
                    speaker = "narrator",
                    narration = "Then a tiny spark floated down from the hill and lit the lantern again.",
                    durationSec = 4.1
                ),
                ExpectedScene(
                    speaker = "narrator",
                    narration = "Simula noon, natuto silang magbantay at magtulungan hanggang bukang-liwayway.",
                    durationSec = 4.3
                )
            )
        )
    }

    @Test
    fun `fixture 03 script tag storyboard-json matches golden output`() {
        assertGoldenScenes(
            fixtureName = "fixture_03_script_tag_json.html",
            expected = listOf(
                ExpectedScene(
                    speaker = "elder",
                    narration = "Hindi nasusukat sa bilis ang tibay ng isang bahay na yari sa kawayan.",
                    durationSec = 4.2
                ),
                ExpectedScene(
                    speaker = "skeptic",
                    narration = "Pero paano kung dumating ang malakas na bagyo mula sa dagat?",
                    durationSec = 3.4
                ),
                ExpectedScene(
                    speaker = "elder",
                    narration = "Sumasayaw ang kawayan kasabay ng hangin kaya hindi ito agad nababali.",
                    durationSec = 3.9
                ),
                ExpectedScene(
                    speaker = "narrator",
                    narration = "At doon naunawaan ng lahat ang lihim ng matibay na ugat.",
                    durationSec = 3.5
                )
            )
        )
    }

    @Test
    fun `fixture 04 bom crlf markdown fenced matches golden output`() {
        val bytes = readFixtureBytes("fixture_04_bom_crlf_fenced.html")
        assertTrue(
            "Fixture 04 must start with UTF-8 BOM (EF BB BF)",
            bytes.size >= 3 &&
                bytes[0] == 0xEF.toByte() &&
                bytes[1] == 0xBB.toByte() &&
                bytes[2] == 0xBF.toByte()
        )
        val rawText = String(bytes, StandardCharsets.UTF_8)
        assertTrue("Fixture 04 must use CRLF line endings", rawText.contains("\r\n"))
        assertTrue("Fixture 04 must be wrapped in ```html fence", rawText.startsWith("\uFEFF```html\r\n"))

        assertGoldenScenes(
            fixtureName = "fixture_04_bom_crlf_fenced.html",
            expected = listOf(
                ExpectedScene(
                    speaker = "rat",
                    narration = "Nakita mo ba kung saan napunta ang gintong susi ng bodega?",
                    durationSec = 3.2
                ),
                ExpectedScene(
                    speaker = "cat",
                    narration = "Huminahon ka muna, nakita ko itong nakatago sa ilalim ng mesa.",
                    durationSec = 3.8
                ),
                ExpectedScene(
                    speaker = "rat",
                    narration = "Tara na agad bago pa magising ang bantay sa kabilang pinto!",
                    durationSec = 3.5
                ),
                ExpectedScene(
                    speaker = "cat",
                    narration = "Magaling, sabay nating buksan ang lumang baul ngayong gabi.",
                    durationSec = 3.6
                )
            )
        )
    }

    @Test
    fun `fixture 05 legacy start and end with no duration matches golden output`() {
        assertGoldenScenes(
            fixtureName = "fixture_05_legacy_start_end.html",
            expected = listOf(
                ExpectedScene(
                    speaker = "narrator",
                    narration = "Noong unang panahon, laging magkasama sa paglalakbay ang araw at buwan.",
                    durationSec = 0.0
                ),
                ExpectedScene(
                    speaker = "rat",
                    narration = "Bakit kaya sila naghihiwalay tuwing sumasapit ang dapithapon?",
                    durationSec = 0.0
                ),
                ExpectedScene(
                    speaker = "cat",
                    narration = "Para may liwanag pa rin ang langit kahit natutulog na ang lahat.",
                    durationSec = 0.0
                )
            )
        )
    }

    @Test
    fun `fixture 06 quotes apostrophes em dash and tagalog chars matches golden output`() {
        assertGoldenScenes(
            fixtureName = "fixture_06_punctuation_tagalog.html",
            expected = listOf(
                ExpectedScene(
                    speaker = "narrator",
                    narration = "\"Huwag kang matakot,\" sabi ni Doña Elena habang nakatingin sa malawak na karagatan — tahimik ngunit malalim.",
                    durationSec = 4.5
                ),
                ExpectedScene(
                    speaker = "skeptic",
                    narration = "It's hard to trust an old map when we don't even know where the Niño's lighthouse stands — right?",
                    durationSec = 4.0
                ),
                ExpectedScene(
                    speaker = "elder",
                    narration = "Ngunit ang tunay na gabay ng manlalayag ay ang liwanag sa loob ng puso't isipan.",
                    durationSec = 3.8
                )
            )
        )
    }
}
