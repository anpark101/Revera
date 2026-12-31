package com.music.spotui.extensions

import app.myspoti.api.ArtistRef
import app.myspoti.api.Track
import app.myspoti.extensions.TrackInfo
import org.junit.Assert.*
import org.junit.Test

class YtmAudioMatchTest {
    private val wanted = TrackInfo("spotify-id", "spotify:track:spotify-id", "Hello", "Adele", listOf("Adele"), "25", 295_000)
    private fun hit(title: String = "Hello", artist: String = "Adele", duration: Long = 295_000) =
        Track("ytmusic:track:abcdefghijk", title, duration, listOf(ArtistRef("", artist)), null)

    @Test fun choosesOriginalRatherThanLiveRemixOrCover() {
        val original = hit()
        assertEquals(original, YtmAudioMatch.choose(wanted, listOf(hit("Hello (Live)"), hit("Hello (Remix)"), hit(artist = "Other"), original)))
    }
    @Test fun rejectsWrongLengthPreviewMissingLengthAndUnrelatedTitle() {
        for (candidate in listOf(hit(duration = 30_000), hit(duration = 310_000), hit(duration = 0), hit("Someone Like You")))
            assertNull(YtmAudioMatch.choose(wanted, listOf(candidate)))
    }
    @Test fun retainsRequestedVersionInsteadOfSubstitutingOriginal() {
        val live = hit("Hello (Live)")
        assertEquals(live, YtmAudioMatch.choose(wanted.copy(title = "Hello (Live)"), listOf(hit(), live)))
    }
    @Test fun doesNotGuessRecordingWithoutKnownDuration() {
        assertNull(YtmAudioMatch.choose(wanted.copy(durationMs = 0), listOf(hit())))
    }
}
