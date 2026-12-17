package app.myspoti.host.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The CPU lock while this phone plays, the Wi-Fi lock only while a network stream loads, none for a remote. */
class PlaybackLocksTest {
    private fun info(id: String = "spotify:track:a", playing: Boolean = true, buffering: Boolean = false, position: Long = 0L, streamed: Boolean = true) =
        NowPlayingInfo(id, "t", "a", "al", null, 200_000L, position, playing, buffering, streamed = streamed)

    private val hold = PlaybackLocks.WIFI_HOLD_MS

    @Test fun aRemoteHoldsNoLock() {
        val l = PlaybackLocks()
        assertEquals(PlaybackLocks.Held(cpu = false, wifi = false), l.decide(info(), sounding = true, remote = true, now = 0))
    }

    @Test fun nothingSoundingHoldsNoLock() {
        val l = PlaybackLocks()
        assertEquals(PlaybackLocks.Held(cpu = false, wifi = false), l.decide(info(playing = false), sounding = false, remote = false, now = 0))
    }

    @Test fun aFileOfThePhoneHoldsTheCpuOnly() {
        val l = PlaybackLocks()
        assertEquals(PlaybackLocks.Held(cpu = true, wifi = false), l.decide(info(streamed = false), sounding = true, remote = false, now = 0))
    }

    @Test fun anActiveStreamHoldsCpuAndWifiContinuously() {
        val l = PlaybackLocks()
        val start = l.decide(info(playing = true), sounding = true, remote = false, now = 0)
        assertEquals(PlaybackLocks.Held(cpu = true, wifi = true), start)
        // Even well past the 20 s window, an actively playing network stream keeps Wi-Fi awake so
        // mid-song CDN segment fetches never stall in screen-off Wi-Fi power-save mode.
        val midSong = l.decide(info(playing = true, position = 90_000), sounding = true, remote = false, now = 90_000)
        assertEquals(PlaybackLocks.Held(cpu = true, wifi = true), midSong)
    }

    @Test fun aPausedStreamKeepsWifiForWindowThenLetsWifiGo() {
        val l = PlaybackLocks()
        l.decide(info(playing = true), sounding = true, remote = false, now = 0)
        // Paused while service is still briefly sounding: holds Wi-Fi for the grace window, then drops Wi-Fi.
        val paused = l.decide(info(playing = false, position = 5_000), sounding = true, remote = false, now = 5_000)
        assertTrue(paused.cpu && paused.wifi)
        assertEquals(PlaybackLocks.Held(cpu = true, wifi = false), l.decide(info(playing = false, position = 5_000), sounding = true, remote = false, now = 5_000 + hold))
    }

    @Test fun bufferingHoldsTheWifiUntilItEndsAndForTheWindowAfterWhenPaused() {
        val l = PlaybackLocks()
        l.decide(info(playing = false), sounding = true, remote = false, now = 0)
        assertEquals(PlaybackLocks.Held(cpu = true, wifi = true), l.decide(info(playing = false, buffering = true, position = 60_000), sounding = true, remote = false, now = 60_000))
        val after = l.decide(info(playing = false, position = 60_000), sounding = true, remote = false, now = 70_000)
        assertTrue(after.wifi)
        assertEquals(hold, after.recheckInMs)
        assertFalse(l.decide(info(playing = false, position = 60_000), sounding = true, remote = false, now = 70_000 + hold).wifi)
    }

    @Test fun aSeekOrANewSongWhilePausedLoadsAgain() {
        val l = PlaybackLocks()
        l.decide(info(playing = false), sounding = true, remote = false, now = 0)
        assertFalse(l.decide(info(playing = false, position = 0), sounding = true, remote = false, now = 30_000).wifi)
        // A seek while paused: the position jumped, so Wi-Fi is held for the grace window.
        assertTrue(l.decide(info(playing = false, position = 150_000), sounding = true, remote = false, now = 31_000).wifi)
        assertFalse(l.decide(info(playing = false, position = 150_000), sounding = true, remote = false, now = 31_000 + hold).wifi)
        assertTrue(l.decide(info(id = "spotify:track:b", playing = false), sounding = true, remote = false, now = 200_000).wifi)
    }

    @Test fun aFetchAheadIsCovered() {
        val l = PlaybackLocks()
        l.decide(info(playing = false), sounding = true, remote = false, now = 0)
        l.noteLoad(100_000)
        assertTrue(l.decide(info(playing = false, position = 0), sounding = true, remote = false, now = 100_000).wifi)
    }

    @Test fun aResumeAfterAPauseOrARemoteLoadsAgain() {
        val l = PlaybackLocks()
        l.decide(info(playing = true), sounding = true, remote = false, now = 0)
        l.decide(info(playing = true, position = 30_000), sounding = true, remote = true, now = 30_000)
        assertTrue(l.decide(info(playing = true, position = 31_000), sounding = true, remote = false, now = 100_000).wifi)
    }
}
