/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.immersive.lyrics

import org.junit.Assert.assertEquals
import org.junit.Test

class TvLyricPositionTest {
    @Test fun seeksInBothDirectionsAreImmediate() {
        val head = LyricsPlayhead(30_000)
        head.followPlayer(90_000, 100.0)
        assertEquals(90_000L, head.clock.longValue)
        head.followPlayer(10_000, 116.0)
        assertEquals(10_000L, head.clock.longValue)
    }

    @Test fun bufferedPositionDoesNotDriftAndResumeDoesNotCatchUpSlowly() {
        val head = LyricsPlayhead(5_000)
        repeat(60) { head.followPlayer(5_000, it * 16.0) }
        assertEquals(5_000L, head.clock.longValue)
        head.followPlayer(5_250, 1_200.0)
        assertEquals(5_250L, head.clock.longValue)
    }

    @Test fun alreadySpeedAdjustedPositionIsNotResmoothed() {
        val head = LyricsPlayhead(0)
        repeat(120) { frame ->
            val position = frame * 32L // Player is advancing at twice the frame clock's rate.
            head.followPlayer(position, frame * 16.0)
            assertEquals(position, head.clock.longValue)
        }
    }
}
