package com.music.spotui.ui.look

import com.music.spotui.data.entity.LyricLine
import com.music.spotui.data.entity.LyricWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** How long the sweep takes a word to be sung, its end known or not, and where its feather stops. */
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

    @Test fun pauseBetweenWordsNeverBleedsFeatherIntoNextWordsFirstLetter() {
        // "Stay" = chars 0..3 (0..68px), ' ' = char 4 (68..76.5px), "here" = chars 5..8 (76.5..145px).
        // With 30dp (~90px at 3x density) feather vs 8.5dp (~25.5px) space, an unclamped feather
        // used to advance ~1/4 into "here" and park there across the entire 1700..5000ms pause.
        val swept = LyricLine(
            timeMs = 1_000,
            text = "Stay here",
            words = listOf(LyricWord(1_000, 1_700, "Stay"), LyricWord(5_000, 5_700, "here")),
        ).toSwept(nextLineMs = 7_000)

        val bounds = SweepBounds()
        val window = VisualLineSweep()
        val stayEndX = 68f
        val hereStartX = 93.5f // 25.5px inter-word space at 3x density
        val spaceMidX = (stayEndX + hereStartX) * 0.5f

        for (pauseMs in listOf(1_700L, 2_200L, 3_500L, 4_999L)) {
            swept.sampleSweepInto(pauseMs, bounds)
            assertEquals("finishedEndChar at $pauseMs", 4, bounds.finishedEndChar)
            assertEquals("featherLimitChar at $pauseMs", 5, bounds.featherLimitChar)
            assertTrue("revealedChars stays strictly before 'here' at $pauseMs", bounds.revealedChars < 5f)

            val throughSpace = (bounds.revealedChars - 4f).coerceIn(0f, 1f)
            val safeCharPos = stayEndX + throughSpace * (hereStartX - stayEndX)
            val drawn = computeVisualLineSweep(
                rtl = false,
                cut = true,
                feather = true,
                maxFeatherPx = 90f,
                lineLeft = 0f,
                lineRight = 180f,
                safeCharPos = safeCharPos,
                originX = 0f,
                limitX = spaceMidX,
                into = window,
            )
            assertTrue(drawn)
            assertTrue(
                "clipRight (${window.clipRight}) must stay strictly left of 'here' ($hereStartX) at $pauseMs",
                window.clipRight < hereStartX,
            )
            assertTrue(
                "'Stay' end ($stayEndX) must be 100% solid behind gradientStartX (${window.gradientStartX}) at $pauseMs",
                window.gradientStartX >= stayEndX,
            )
        }

        // Exact frame "here" starts (5_000ms): feather resets to originChar = 5 so it opens from 0px
        // without popping 'h' in half-lit on frame 0.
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

    @Test fun slowHeldWordNeverLightsNextWordBeforeNextWordStarts() {
        // Slow ballad: "Hold" held for 2.8s (0..2800ms), tiny 80ms breath, "me" at 2880..4200ms.
        val swept = LyricLine(
            timeMs = 0,
            text = "Hold me",
            words = listOf(LyricWord(0, 2_800, "Hold"), LyricWord(2_880, 4_200, "me")),
        ).toSwept(nextLineMs = 5_000)

        val bounds = SweepBounds()
        val window = VisualLineSweep()
        val holdEndX = 80f
        val meStartX = 104f
        val limitX = (holdEndX + meStartX) * 0.5f

        // Late in the slow 2.8s note (t = 2500ms, 89% through "Hold"):
        swept.sampleSweepInto(2_500L, bounds)
        assertEquals(0, bounds.featherOriginChar)
        assertEquals(4, bounds.finishedEndChar)
        assertEquals(5, bounds.featherLimitChar)

        val safeCharPos = (bounds.revealedChars / 4f) * holdEndX
        assertTrue(
            computeVisualLineSweep(
                rtl = false,
                cut = true,
                feather = true,
                maxFeatherPx = 90f,
                lineLeft = 0f,
                lineRight = 160f,
                safeCharPos = safeCharPos,
                originX = 0f,
                limitX = limitX,
                into = window,
            ),
        )
        assertTrue("Feather must never reach 'me' while 'Hold' is still being sung", window.clipRight < meStartX)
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

        // Contiguous syllables (gap == 0ms) flow across the whole word without mid-word pinching.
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
        // RTL visual line from right=300px down to left=0px:
        // word 0 occupies 220..300px, space 196..220px, unsung word 1 occupies 110..196px.
        val word0LeftX = 220f
        val word1RightX = 196f
        val rtlSpaceMidX = (word0LeftX + word1RightX) * 0.5f

        val drawn = computeVisualLineSweep(
            rtl = true,
            cut = true,
            feather = true,
            maxFeatherPx = 90f,
            lineLeft = 0f,
            lineRight = 300f,
            safeCharPos = 215f,
            originX = 300f,
            limitX = rtlSpaceMidX,
            into = window,
        )
        assertTrue(drawn)
        assertEquals(300f, window.clipRight, 0.001f)
        assertTrue(
            "RTL clipLeft (${window.clipLeft}) must stay strictly right of unsung word 1 ($word1RightX)",
            window.clipLeft > word1RightX,
        )
    }
}

