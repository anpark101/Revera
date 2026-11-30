package com.music.spotui.ui.components

import com.music.spotui.ui.immersive.lyrics.computeInitialLyricsScrollOffset
import com.music.spotui.ui.immersive.lyrics.computeLyricsScrollDelta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsAppearanceMathTest {
    @Test fun presetsIncludeBiggerOptionsUpTo200Percent() {
        assertTrue(140 in LYRICS_SIZE_PRESETS)
        assertTrue(170 in LYRICS_SIZE_PRESETS)
        assertTrue(200 in LYRICS_SIZE_PRESETS)
        assertEquals(70, clampLyricsPercent(20))
        assertEquals(200, clampLyricsPercent(260))
        assertEquals(170, clampLyricsPercent(170))
    }

    @Test fun adjustedPositionAndSeekTargetAccountForOutputLagAndUserOffset() {
        // Bluetooth lag 200ms, user advances lyrics +100ms -> net -100ms from raw player position
        val pos = adjustedLyricsPositionMs(rawPositionMs = 5_000L, outputLagMs = 200L, userOffsetMs = 100)
        assertEquals(4_900L, pos)

        // Seeking to a line at 4_900ms seeks audio to 5_000ms so heard vocal lands on 4_900ms
        val seek = adjustedLyricsSeekTargetMs(lineTimeMs = 4_900L, outputLagMs = 200L, userOffsetMs = 100)
        assertEquals(5_000L, seek)

        // Never negative near track start
        assertEquals(0L, adjustedLyricsPositionMs(rawPositionMs = 50L, outputLagMs = 200L, userOffsetMs = -300))
        assertEquals(0L, adjustedLyricsSeekTargetMs(lineTimeMs = 50L, outputLagMs = 0L, userOffsetMs = 500))
    }

    @Test fun offsetFormattingAndBounds() {
        assertEquals("0 ms", formatLyricsOffsetMs(0))
        assertEquals("+150 ms", formatLyricsOffsetMs(150))
        assertEquals("-250 ms", formatLyricsOffsetMs(-250))
        assertEquals(-2000, clampLyricsOffsetMs(-5000))
        assertEquals(2000, clampLyricsOffsetMs(5000))
    }

    @Test fun tvCenterFocusKeepsActiveLyricCenteredAtAllTextSizes() {
        // 1000px viewport with 460px top contentPadding -> LazyColumn coordinates [-460, 540]
        val viewportStart = -460
        val viewportEnd = 540

        for (itemSize in listOf(56, 92, 160, 260, 380)) {
            val initScrollOffset = computeInitialLyricsScrollOffset(
                centerFocus = true,
                viewportStartOffset = viewportStart,
                viewportEndOffset = viewportEnd,
                estimatedItemSize = itemSize,
            )
            val placedItemOffset = -initScrollOffset
            // Screen Y is (itemOffset - viewportStartOffset)
            val screenCenterY = (placedItemOffset - viewportStart) + itemSize / 2f
            assertEquals(500f, screenCenterY, 1f)

            // If item currently sits lower at +220 (e.g. before scrolling), delta moves its center to 500px
            val currentOffset = 220
            val delta = computeLyricsScrollDelta(
                centerFocus = true,
                viewportStartOffset = viewportStart,
                viewportEndOffset = viewportEnd,
                itemOffset = currentOffset,
                itemSize = itemSize,
            )
            val newOffset = currentOffset - delta
            val settledScreenCenterY = (newOffset - viewportStart) + itemSize / 2f
            assertEquals(500f, settledScreenCenterY, 1f)
        }

        // Non-centered mode aligns top of item to content start (0)
        assertEquals(135f, computeLyricsScrollDelta(false, -40, 800, 135, 90), 0.01f)
        assertEquals(0, computeInitialLyricsScrollOffset(false, -40, 800, 90))
    }
}
