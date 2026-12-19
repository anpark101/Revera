package com.music.spotui.ui.look

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.sp
import com.music.spotui.data.entity.LyricLine
import com.music.spotui.data.entity.LyricWord
import com.music.spotui.ui.theme.SFProDisplay
import com.music.spotui.ui.theme.TvSFProDisplay
import com.music.spotui.ui.theme.Vazirmatn
import com.music.spotui.ui.theme.bitChordTypography
import com.music.spotui.ui.theme.usesArabicScript
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** How long the sweep takes a word to be sung, its end known or not, and BitChord wavefront/font parity. */
class SweptLyricTimingTest {
    @Test fun aWordWithNoEndDoesNotFillAcrossThePauseAfterIt() {
        // Spotify's word timings: starts only (end = start). "Stay" is followed by 4 s of silence.
        val line = LyricLine(1_000, "Stay here", listOf(LyricWord(1_000, 1_000, "Stay "), LyricWord(5_000, 5_000, "here")))
        val swept = line.toSwept(nextLineMs = 9_000)
        assertEquals(1_700L, swept.words[0].endMs)
        assertEquals(5_700L, swept.words[1].endMs)
        // Fully lit well before the next word, not only as it starts.
        assertEquals(4f, swept.revealedChars(1_700), 0.01f)
    }

    @Test fun aWordWithNoEndStillEndsAtTheNextOneWhenItComesSooner() {
        val line = LyricLine(0, "one two", listOf(LyricWord(0, 0, "one "), LyricWord(300, 0, "two")))
        val swept = line.toSwept(nextLineMs = 400)
        assertEquals(300L, swept.words[0].endMs)
        assertEquals(400L, swept.words[1].endMs)
    }

    @Test fun aKnownEndIsKeptEvenWhenLong() {
        val line = LyricLine(0, "Oh", listOf(LyricWord(0, 3_000, "Oh")))
        assertEquals(3_000L, line.toSwept(nextLineMs = 5_000).words[0].endMs)
    }

    @Test fun startOnlyLastWordRespectsLineSungUntilMsWhenShorter() {
        val line = LyricLine(
            timeMs = 1_000,
            text = "Stay here",
            words = listOf(LyricWord(1_000, 1_400, "Stay "), LyricWord(1_500, 1_500, "here")),
            sungUntilMs = 1_850L,
        )
        val swept = line.toSwept(nextLineMs = 8_000)
        assertEquals(1_850L, swept.words[1].endMs)
    }

    @Test fun connectedWordsRunExactBitChordUnclampedContinuousWavefront() {
        // Connected singing (gaps < WORD_PAUSE_MS): ZERO per-word clamp and ZERO per-word feather
        // reset — identical to BitChord PlayerLyrics.kt sweepTo (`origin = 0`, `limit = len`).
        val swept = LyricLine(
            timeMs = 1_000,
            text = "I been tryna call",
            words = listOf(
                LyricWord(1_000, 1_220, "I"),
                LyricWord(1_260, 1_520, "been"),
                LyricWord(1_580, 1_920, "tryna"),
                LyricWord(1_950, 2_500, "call"),
            ),
        ).toSwept(nextLineMs = 3_000)

        val bounds = SweepBounds()
        for (sampleMs in listOf(1_100L, 1_240L, 1_400L, 1_550L, 1_750L, 1_935L, 2_250L)) {
            swept.sampleSweepInto(sampleMs, bounds)
            assertEquals("featherOriginChar at $sampleMs", 0, bounds.featherOriginChar)
            assertEquals("featherLimitChar at $sampleMs", swept.text.length, bounds.featherLimitChar)
            assertEquals(swept.revealedChars(sampleMs), bounds.revealedChars, 0.001f)
        }
    }

    @Test fun pauseBetweenWordsNeverBleedsFeatherIntoNextWordsFirstLetterAndKeepsSoftSpaceTail() {
        // "Stay" = chars 0..3 (0..68px), ' ' = char 4 (68..93.5px), "here" = chars 5..8 (93.5..165px).
        // Across the 1700..5000ms vocal pause, "Stay" stays 100% solid, the feather fades across
        // the inter-word space (`hasSoftHead == true`, never a 0px razor cut), and "here" stays 0% lit.
        val swept = LyricLine(
            timeMs = 1_000,
            text = "Stay here",
            words = listOf(LyricWord(1_000, 1_700, "Stay"), LyricWord(5_000, 5_700, "here")),
        ).toSwept(nextLineMs = 7_000)

        val bounds = SweepBounds()
        val window = VisualLineSweep()
        val stayEndX = 68f
        val hereStartX = 93.5f

        for (pauseMs in listOf(1_700L, 2_200L, 3_500L, 4_999L)) {
            swept.sampleSweepInto(pauseMs, bounds)
            assertEquals("revealedChars holds at end of 'Stay' at $pauseMs", 4f, bounds.revealedChars, 0.001f)
            assertEquals("finishedEndChar at $pauseMs", 4, bounds.finishedEndChar)
            assertEquals("featherLimitChar at $pauseMs", 5, bounds.featherLimitChar)

            val drawn = computeVisualLineSweep(
                rtl = false,
                cut = true,
                feather = true,
                maxFeatherPx = 90f,
                lineLeft = 0f,
                lineRight = 180f,
                safeCharPos = stayEndX,
                originX = 0f,
                limitX = hereStartX,
                into = window,
            )
            assertTrue(drawn)
            assertTrue(
                "clipRight (${window.clipRight}) must never cross into 'here' ($hereStartX) at $pauseMs",
                window.clipRight <= hereStartX,
            )
            assertEquals(stayEndX, window.gradientStartX, 0.001f)
            assertTrue("Inter-word space keeps a soft feathered tail rather than a 0px razor cut", window.hasSoftHead)
        }

        // Exact frame "here" starts (5_000ms): C0 continuous with pause (`clipRight == hereStartX`)
        // and opens smoothly across the new phrase.
        swept.sampleSweepInto(5_000L, bounds)
        assertEquals(5f, bounds.revealedChars, 0.001f)
        assertEquals(5, bounds.featherOriginChar)
        assertEquals(9, bounds.featherLimitChar)
        val drawnAtWordStart = computeVisualLineSweep(
            rtl = false,
            cut = true,
            feather = true,
            maxFeatherPx = 90f,
            lineLeft = 0f,
            lineRight = 180f,
            safeCharPos = hereStartX,
            originX = hereStartX,
            limitX = 180f,
            into = window,
        )
        assertTrue(drawnAtWordStart)
        assertEquals(hereStartX, window.clipRight, 0.001f)
        assertFalse(window.hasSoftHead)
    }

    @Test fun slowSongWithStartOnlyStampsHoldsCleanlyBeforeUnsungNextWord() {
        // Start-only timestamps on a slow song: "Hold" at 0ms, "me" at 2880ms -> "Hold" ends at
        // 700ms (UNKNOWN_WORD_MAX_MS), leaving a 2180ms wait where "me" must remain 0% lit.
        val swept = LyricLine(
            timeMs = 0,
            text = "Hold me",
            words = listOf(LyricWord(0, 0, "Hold "), LyricWord(2_880, 0, "me")),
        ).toSwept(nextLineMs = 5_000)

        val bounds = SweepBounds()
        val window = VisualLineSweep()
        val holdEndX = 80f
        val meStartX = 104f

        swept.sampleSweepInto(1_800L, bounds)
        assertEquals(4f, bounds.revealedChars, 0.001f)
        assertEquals(5, bounds.featherLimitChar)
        assertTrue(
            computeVisualLineSweep(
                rtl = false,
                cut = true,
                feather = true,
                maxFeatherPx = 90f,
                lineLeft = 0f,
                lineRight = 160f,
                safeCharPos = holdEndX,
                originX = 0f,
                limitX = meStartX,
                into = window,
            ),
        )
        assertTrue("Feather must never reach 'me' during the wait", window.clipRight <= meStartX)
    }

    @Test fun syllablePauseInsideWordClampsUntilResumedWhileContiguousSyllablesFlow() {
        val pausedWord = SweptLine(
            timeMs = 1_000,
            text = "forevermore",
            words = listOf(
                SweptWord(
                    startMs = 1_000,
                    endMs = 3_200,
                    text = "forevermore",
                    syllables = listOf(
                        SweptSyllable(1_000, 1_400, 0, 3), // "for"
                        SweptSyllable(2_300, 3_200, 3, 11), // 900ms pause, then "evermore"
                    ),
                ),
            ),
        )
        val bounds = SweepBounds()
        pausedWord.sampleSweepInto(1_200L, bounds)
        assertEquals(3, bounds.featherLimitChar)
        pausedWord.sampleSweepInto(1_800L, bounds)
        assertEquals(3f, bounds.revealedChars, 0.001f)
        assertEquals(3, bounds.featherLimitChar)
        pausedWord.sampleSweepInto(2_300L, bounds)
        assertEquals(3, bounds.featherOriginChar)
        assertEquals(11, bounds.featherLimitChar)

        // Contiguous syllables (gap == 0ms) followed by a 500ms pause before "now":
        // "forever" flows without mid-word pinching (`origin = 0, limit = 8`).
        val smoothWord = SweptLine(
            timeMs = 1_000,
            text = "forever now",
            words = listOf(
                SweptWord(
                    startMs = 1_000,
                    endMs = 2_000,
                    text = "forever",
                    syllables = listOf(
                        SweptSyllable(1_000, 1_450, 0, 3),
                        SweptSyllable(1_450, 2_000, 3, 7),
                    ),
                ),
                SweptWord(startMs = 2_500, endMs = 3_000, text = "now"),
            ),
        )
        smoothWord.sampleSweepInto(1_200L, bounds)
        assertEquals(0, bounds.featherOriginChar)
        assertEquals(8, bounds.featherLimitChar)
    }

    @Test fun rtlLineClampsFeatherRightOfUnsungNextWord() {
        val window = VisualLineSweep()
        val word1RightX = 196f

        val drawn = computeVisualLineSweep(
            rtl = true,
            cut = true,
            feather = true,
            maxFeatherPx = 90f,
            lineLeft = 0f,
            lineRight = 300f,
            safeCharPos = 220f,
            originX = 300f,
            limitX = word1RightX,
            into = window,
        )
        assertTrue(drawn)
        assertEquals(300f, window.clipRight, 0.001f)
        assertTrue(
            "RTL clipLeft (${window.clipLeft}) must not cross past unsung word 1 ($word1RightX)",
            window.clipLeft >= word1RightX,
        )
    }

    @Test fun bitChordTypographyAndArabicVazirmatnMatchUpstreamScale() {
        val sfTypo = bitChordTypography(SFProDisplay)
        assertEquals(34.sp, sfTypo.displayLarge.fontSize)
        assertEquals(40.sp, sfTypo.displayLarge.lineHeight)
        assertEquals(FontWeight.W800, sfTypo.displayLarge.fontWeight)
        assertEquals((-0.5).sp, sfTypo.displayLarge.letterSpacing)
        assertEquals(28.sp, sfTypo.displayMedium.fontSize)
        assertEquals(FontWeight.W700, sfTypo.displayMedium.fontWeight)
        assertEquals(16.sp, sfTypo.bodyLarge.fontSize)
        assertEquals(22.sp, sfTypo.bodyLarge.lineHeight)
        assertEquals(0.2.sp, sfTypo.bodyLarge.letterSpacing)
        assertEquals(12.sp, sfTypo.bodySmall.fontSize)
        assertEquals(0.4.sp, sfTypo.bodySmall.letterSpacing)
        assertSame(SFProDisplay, sfTypo.titleMedium.fontFamily)

        val vazirTypo = bitChordTypography(Vazirmatn)
        assertSame(Vazirmatn, vazirTypo.bodyLarge.fontFamily)
        assertEquals(0.sp, vazirTypo.bodyLarge.letterSpacing)
        assertEquals(0.sp, vazirTypo.displayLarge.letterSpacing)

        // Per-line Arabic/Persian detection switches lyric voice to Vazirmatn + 0sp tracking + RTL.
        assertTrue(usesArabicScript("شب‌های تهران"))
        assertFalse(usesArabicScript("Midnight City"))
        val base = TextStyle(fontFamily = SFProDisplay, fontSize = 34.sp, letterSpacing = (-0.4).sp)
        val persianVoice = lyricVoiceStyle(base, "شب‌های تهران")
        assertSame(Vazirmatn, persianVoice.fontFamily)
        assertEquals(0.sp, persianVoice.letterSpacing)
        assertEquals(TextAlign.Right, persianVoice.textAlign)
        assertEquals(TextDirection.Rtl, persianVoice.textDirection)

        val latinVoice = lyricVoiceStyle(base, "Midnight City")
        assertSame(SFProDisplay, latinVoice.fontFamily)
        assertEquals((-0.4).sp, latinVoice.letterSpacing)
        assertEquals(TextAlign.Left, latinVoice.textAlign)
        assertEquals(TextDirection.Ltr, latinVoice.textDirection)

        // TV font family remains distinct 10-foot SF Pro Display weight ramp.
        assertTrue(TvSFProDisplay !== SFProDisplay)
    }
}
