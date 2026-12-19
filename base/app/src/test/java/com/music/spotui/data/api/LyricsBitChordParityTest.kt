package com.music.spotui.data.api

import com.music.spotui.data.entity.LyricLine
import com.music.spotui.data.entity.LyricWord
import com.music.spotui.data.entity.Lyrics
import com.music.spotui.data.entity.LyricsColors
import com.music.spotui.extensions.LyricsMerge
import com.music.spotui.ui.look.fullArtworkBlurRadius
import com.music.spotui.ui.look.toSwept
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsBitChordParityTest {
    @Suppress("UNCHECKED_CAST")
    private fun parseLrc(text: String): List<LyricLine> =
        LyricsApi::class.java.getDeclaredMethod("parseLrc", String::class.java).let {
            it.isAccessible = true
            it.invoke(LyricsApi, text) as List<LyricLine>
        }

    @Test
    fun enhancedLrcExtractsWordTimingsVoiceLanesAndSinglePassEntities() {
        val raw = """
            [00:01.00] v1: <00:01.00>I&apos;m <00:01.50>ready <00:02.10>now
            [00:03.20] v2: <00:03.20>Don&#39;t <00:03.80>look &amp;apos;back
        """.trimIndent()
        val lines = parseLrc(raw)
        assertEquals(2, lines.size)

        assertEquals(1, lines[0].voice)
        assertEquals("I'm ready now", lines[0].text)
        assertNotNull(lines[0].words)
        assertEquals(listOf(1000L, 1500L, 2100L), lines[0].words!!.map { it.startMs })

        assertEquals(2, lines[1].voice)
        // Single-pass decode: &#39; -> ', while &amp;apos; decodes once to literal &apos;
        assertEquals("Don't look &apos;back", lines[1].text)
    }

    @Test
    fun syllableRunsMergeIntoWholeWordsWithPerSyllableSweepSpans() {
        val line = LyricLine(
            timeMs = 1_000L,
            text = "I've had enough now",
            words = listOf(
                LyricWord(1_000L, 1_300L, "I've "),
                LyricWord(1_300L, 1_600L, "had "),
                LyricWord(1_600L, 1_900L, "e"),
                LyricWord(2_050L, 2_500L, "nough "),
                LyricWord(2_500L, 3_000L, "now"),
            ),
        )
        val swept = line.toSwept(3_500L)
        assertEquals(listOf("I've", "had", "enough", "now"), swept.words.map { it.text })
        val enough = swept.words[2]
        assertEquals(2, enough.syllables.size)
        assertEquals(0 to 1, enough.syllables[0].startChar to enough.syllables[0].endChar)
        assertEquals(1 to 6, enough.syllables[1].startChar to enough.syllables[1].endChar)
        // Pause between syllable 1 (ends 1900) and syllable 2 (starts 2050) rests cleanly at char 1.0f
        assertEquals(1.0f, enough.charsSungAt(1_975L), 0.001f)
        // Sweep spans contain all 5 timed pieces while wordSpans contain the 4 whole words
        assertEquals(4, swept.wordSpans.size)
        assertEquals(5, swept.sweepSpans.size)
    }

    @Test
    fun unspacedCjkSyllablesStaySeparateWordsWhileUntimedApostropheMerges() {
        val cjk = LyricLine(
            timeMs = 0L,
            text = "夢ならば",
            words = listOf(
                LyricWord(0L, 400L, "夢"),
                LyricWord(400L, 900L, "ならば"),
            ),
        )
        val sweptCjk = cjk.toSwept()
        assertEquals(listOf("夢", "ならば"), sweptCjk.words.map { it.text })

        val contraction = LyricLine(
            timeMs = 500L,
            text = "don't stop",
            words = listOf(
                LyricWord(500L, 700L, "don"),
                LyricWord(700L, 900L, "t"),
                LyricWord(900L, 1_300L, "stop"),
            ),
        )
        val sweptContraction = contraction.toSwept()
        assertEquals(listOf("don't", "stop"), sweptContraction.words.map { it.text })
        assertEquals(0 to 4, sweptContraction.words[0].syllables[0].let { it.startChar to it.endChar })
        assertEquals(4 to 5, sweptContraction.words[0].syllables[1].let { it.startChar to it.endChar })
    }

    @Test
    fun ttmlNestedSpansAndMissingParagraphBeginPreserveSyllablesAndSungUntil() {
        val xml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
              <head><metadata><ttm:agent xml:id="chorus" type="group"/></metadata></head>
              <body><div>
                <p end="4.200" ttm:agent="chorus">
                  <span begin="1.000" end="4.200">
                    <span begin="1.000" end="1.500">For</span><span begin="1.500" end="2.400">ever</span>
                  </span>
                </p>
              </div></body>
            </tt>
        """.trimIndent()
        val parsed = LyricsApi.parseTtml(xml) { org.kxml2.io.KXmlParser() }
        assertNotNull(parsed)
        val line = parsed!!.lines.single()
        assertEquals(1_000L, line.timeMs)
        assertEquals(4_200L, line.sungUntilMs)
        assertEquals(0, line.voice)
        assertEquals("Forever", line.text)
        assertEquals(listOf("For", "ever"), line.words!!.map { it.text })
        val swept = line.toSwept()
        assertEquals(listOf("Forever"), swept.words.map { it.text })
        assertEquals(2, swept.words.single().syllables.size)
    }

    @Test
    fun enhancedLrcUsesClosingStampAndNextLineTimeMs() {
        val raw = """
            [00:01.00] <00:01.00>Hold <00:01.50>on<00:02.20>
            [00:02.50] <00:02.50>Let <00:03.00>go
            [00:05.00] <00:05.00>Done
        """.trimIndent()
        val lines = parseLrc(raw)
        assertEquals(1_500L to 2_200L, lines[0].words!![1].let { it.startMs to it.endMs })
        assertEquals(3_000L to 5_000L, lines[1].words!![1].let { it.startMs to it.endMs })
    }

    @Test
    fun betterLyricsJsonParsesPortatoKaraokeQrcAndEnhancedLrcEnvelopes() {
        val qrc = "[1000,1800]Hello (1000,700)world(1700,1100)"
        val qrcBody = JSONObject().put("lyric", qrc).toString()
        val parsedQrc = LyricsApi.parseBetterLyricsJson(qrcBody)
        assertNotNull(parsedQrc)
        assertTrue(parsedQrc!!.wordSynced)
        assertEquals("Hello world", parsedQrc.lines.single().text)
        assertEquals(listOf(1000L to 1700L, 1700L to 2800L), parsedQrc.lines.single().words!!.map { it.startMs to it.endMs })

        val elrcBody = JSONObject().put("lrc", "[00:05.00] <00:05.00>Sing <00:05.60>along").toString()
        val parsedElrc = LyricsApi.parseBetterLyricsJson(elrcBody)
        assertNotNull(parsedElrc)
        assertTrue(parsedElrc!!.wordSynced)
        assertEquals("Sing along", parsedElrc.lines.single().text)
    }

    @Test
    fun zeroDurationWordStampsAreRankedBelowRealSyllableDurations() {
        val zeroDurationSpotify = Lyrics(
            synced = true,
            wordSynced = true,
            lines = listOf(
                LyricLine(
                    timeMs = 1_000L,
                    text = "Hold on",
                    words = listOf(
                        LyricWord(1_000L, 1_000L, "Hold "),
                        LyricWord(1_800L, 1_800L, "on"),
                    ),
                ),
            ),
        )
        val realTtml = Lyrics(
            synced = true,
            wordSynced = true,
            lines = listOf(
                LyricLine(
                    timeMs = 1_000L,
                    text = "Hold on",
                    sungUntilMs = 3_400L,
                    words = listOf(
                        LyricWord(1_000L, 1_750L, "Hold "),
                        LyricWord(1_800L, 3_400L, "on"),
                    ),
                ),
            ),
        )
        assertFalse(LyricsApi.hasRealWordDurations(zeroDurationSpotify))
        assertTrue(LyricsApi.hasRealWordDurations(realTtml))
        assertTrue(LyricsMerge.rank(realTtml) > LyricsMerge.rank(zeroDurationSpotify))

        val spotifyCompleteNoDurations = zeroDurationSpotify.copy(
            provider = "Musixmatch",
            colors = LyricsColors(1, 2, 3),
            uncapped = true,
        )
        val extWithDurations = realTtml.copy(provider = "LyricsPlus")
        val chosen = LyricsMerge.choose(spotifyCompleteNoDurations, extWithDurations)
        assertNotNull(chosen)
        assertEquals("LyricsPlus", chosen!!.provider)
        assertEquals(LyricsColors(1, 2, 3), chosen.colors)
    }

    @Test
    fun lyricsPlusInsertsWordBoundarySpacesWhenPartFlagEndsWord() {
        val payload = JSONObject().put(
            "lyrics",
            JSONArray().put(
                JSONObject()
                    .put("time", 1_000L)
                    .put("duration", 2_200L)
                    .put(
                        "syllabus",
                        JSONArray()
                            .put(JSONObject().put("time", 1_000L).put("duration", 400L).put("text", "nev").put("part", true))
                            .put(JSONObject().put("time", 1_400L).put("duration", 500L).put("text", "er").put("part", false))
                            .put(JSONObject().put("time", 1_900L).put("duration", 1_300L).put("text", "gonna").put("part", false)),
                    ),
            ),
        )
        val parsed = LyricsApi.lyricsPlusLines(payload)
        assertNotNull(parsed)
        val line = parsed!!.lines.single()
        assertEquals("never gonna", line.text)
        val swept = line.toSwept()
        assertEquals(listOf("never", "gonna"), swept.words.map { it.text })
        assertEquals(2, swept.words[0].syllables.size)
        assertEquals(1_900L to 3_200L, swept.words[1].let { it.startMs to it.endMs })
    }

    @Test
    fun fullArtworkBlurRadiusMatchesBitChordFormula() {
        assertEquals(10, fullArtworkBlurRadius(128, 128))
        assertEquals(8, fullArtworkBlurRadius(128, 96))
        assertEquals(2, fullArtworkBlurRadius(16, 16))
    }
}
