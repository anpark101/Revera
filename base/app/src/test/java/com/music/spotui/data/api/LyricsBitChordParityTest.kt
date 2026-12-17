package com.music.spotui.data.api

import com.music.spotui.data.entity.LyricLine
import org.json.JSONObject
import org.junit.Assert.assertEquals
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
}
