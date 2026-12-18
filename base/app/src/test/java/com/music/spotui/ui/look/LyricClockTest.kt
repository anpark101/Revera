package com.music.spotui.ui.look

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricClockTest {
    @Test
    fun absorbsSmallLatePollingSampleWithoutSteppingBackward() {
        val clock = LyricClock()
        // Initial sample at t=1_000ms wall, pos=5_000ms
        assertEquals(5_000L, clock.frame(nowMs = 1_000L, reportedMs = 5_000L, sampledAtMs = 1_000L, discontinuity = 1L))
        // Advance 3 vsync frames (8ms each at 120 Hz -> pos=5_024ms at wall=1_024ms)
        assertEquals(5_008L, clock.frame(nowMs = 1_008L, reportedMs = 5_000L, sampledAtMs = 1_000L, discontinuity = 1L))
        assertEquals(5_016L, clock.frame(nowMs = 1_016L, reportedMs = 5_000L, sampledAtMs = 1_000L, discontinuity = 1L))
        assertEquals(5_024L, clock.frame(nowMs = 1_024L, reportedMs = 5_000L, sampledAtMs = 1_000L, discontinuity = 1L))

        // New sample arrives 20ms behind our extrapolation (e.g. callback dispatch jitter):
        // Displayed position must clamp monotonically at >= 5_024ms instead of jumping backward!
        val jitterFrame = clock.frame(nowMs = 1_032L, reportedMs = 5_012L, sampledAtMs = 1_032L, discontinuity = 1L)
        assertTrue("Display should not step backward ($jitterFrame < 5024)", jitterFrame >= 5_024L)
    }

    @Test
    fun pauseAndResumePreserveDisplayWithoutBackwardSnap() {
        val clock = LyricClock()
        assertEquals(10_000L, clock.frame(nowMs = 2_000L, reportedMs = 10_000L, sampledAtMs = 2_000L, discontinuity = 5L))
        assertEquals(10_050L, clock.frame(nowMs = 2_050L, reportedMs = 10_000L, sampledAtMs = 2_000L, discontinuity = 5L))

        // Pause arrives with slightly older reported position (10_030ms) on same discontinuity:
        val held = clock.observe(
            reading = LyricClockReading(positionMs = 10_030L, sampledAtMs = 2_055L, discontinuity = 5L, isPlaying = false),
            nowMs = 2_060L,
            active = false,
        )
        assertEquals(10_050L, held)

        // Resume on same discontinuity keeps monotonic floor:
        val resumed = clock.frame(
            nowMs = 2_500L,
            reading = LyricClockReading(positionMs = 10_035L, sampledAtMs = 2_500L, discontinuity = 5L, isPlaying = true),
        )
        assertEquals(10_050L, resumed)

        // Explicit seek (new discontinuity) snaps cleanly backward:
        val seeked = clock.frame(
            nowMs = 2_516L,
            reading = LyricClockReading(positionMs = 3_200L, sampledAtMs = 2_516L, discontinuity = 6L, isPlaying = true),
        )
        assertEquals(3_200L, seeked)
    }

    @Test
    fun mediumDriftGlidesSmoothlyInsteadOfSnapping() {
        val clock = LyricClock()
        assertEquals(20_000L, clock.frame(nowMs = 1_000L, reportedMs = 20_000L, sampledAtMs = 1_000L, discontinuity = 1L))
        assertEquals(20_500L, clock.frame(nowMs = 1_500L, reportedMs = 20_000L, sampledAtMs = 1_000L, discontinuity = 1L))

        // Mid-song drift of +300ms (within HARD_DRIFT_MS..SNAP_MS): advances 10ms on the frame
        // the reading arrives instead of jumping to 20_810ms, then blends over DRIFT_BLEND_MS (350ms).
        val start = clock.frame(nowMs = 1_510L, reportedMs = 20_810L, sampledAtMs = 1_510L, discontinuity = 1L)
        val mid = clock.frame(nowMs = 1_685L, reportedMs = 20_810L, sampledAtMs = 1_510L, discontinuity = 1L)
        val done = clock.frame(nowMs = 1_860L, reportedMs = 20_810L, sampledAtMs = 1_510L, discontinuity = 1L)
        assertEquals(20_510L, start)
        assertTrue("Expected smooth midpoint between 20685 and 20985, got $mid", mid in 20_750L..20_980L)
        assertEquals(21_160L, done)
    }
}
