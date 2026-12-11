/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.music.spotui.di

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.data.preferences.DetailSongSortPref
import com.music.spotui.data.preferences.EqPreset
import com.music.spotui.data.preferences.EqualizerPref
import com.music.spotui.data.preferences.PinnedPlaylistsPref
import com.music.spotui.data.preferences.SongSortOption
import com.music.spotui.scrobble.LastFmScrobbleClient
import com.music.spotui.scrobble.primaryScrobbleArtist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

@OptIn(UnstableApi::class)
class BitChordFeaturesTest {

    @Test
    fun allEqPresetsHaveTenBandsInValidRange() {
        for (preset in EqPreset.entries) {
            if (preset == EqPreset.CUSTOM) continue
            assertEquals(preset.name, EqBands.COUNT, preset.gains.size)
            assertTrue(preset.gains.all { it in EqBands.MIN_DB..EqBands.MAX_DB })
        }
        assertEquals(18, EqPreset.entries.size) // 17 named presets + CUSTOM
    }

    @Test
    fun dynamicTonePadProducesExpectedSpectralShapes() {
        val neutral = EqualizerPref.computeToneGains(0, 0, focused = false)
        assertEquals(EqBands.COUNT, neutral.size)
        assertTrue(neutral.all { abs(it) < 0.01f })

        val bright = EqualizerPref.computeToneGains(4, 0, focused = false)
        assertTrue("Bright pad should boost 16 kHz over 62 Hz", bright[9] > bright[1] + 2f)

        val scooped = EqualizerPref.computeToneGains(0, -4, focused = false)
        assertTrue("Scooped pad should boost sub-bass over 1 kHz mids", scooped[0] > scooped[5] + 2f)

        val focusedVocal = EqualizerPref.computeToneGains(0, 4, focused = true)
        assertTrue("Focused mid-forward mode should lift vocal midrange", focusedVocal[5] > focusedVocal[0] + 2f)
    }

    @Test
    fun loudnessAndBalanceProcessorHandlesStereoBalanceAndPassthrough() {
        var normOn = false
        var bal = 0f
        val proc = LoudnessAndBalanceProcessor(
            loudnessEnabled = { normOn },
            balanceSource = { bal },
        )
        val fmt = AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT)
        assertEquals(fmt, proc.configure(fmt))
        proc.flush()

        // Passthrough when both Sound Check and Balance are off
        val inPassthrough = ByteBuffer.allocateDirect(8).order(ByteOrder.LITTLE_ENDIAN)
        inPassthrough.putShort(12_000).putShort(12_000).putShort(-12_000).putShort(-12_000)
        inPassthrough.flip()
        proc.queueInput(inPassthrough)
        val outPassthrough = proc.output
        assertEquals(12_000.toShort(), outPassthrough.getShort(0))
        assertEquals(12_000.toShort(), outPassthrough.getShort(2))

        // Hard-left balance (-1f) should mute right channel while keeping left intact
        bal = -1f
        proc.flush()
        val inLeft = ByteBuffer.allocateDirect(8).order(ByteOrder.LITTLE_ENDIAN)
        inLeft.putShort(10_000).putShort(10_000).putShort(8_000).putShort(8_000)
        inLeft.flip()
        proc.queueInput(inLeft)
        val outLeft = proc.output
        assertTrue("Left channel preserved", outLeft.getShort(0) > 9_500)
        assertEquals("Right channel attenuated", 0.toShort(), outLeft.getShort(2))
    }

    @Test
    fun pinnedPlaylistsAndSongSortBehaveDeterministically() {
        val playlists = listOf("pl_a", "pl_b", "pl_c", "pl_d")
        val sorted = PinnedPlaylistsPref.sortPinnedFirst(playlists, pinnedIds = listOf("pl_d", "pl_b")) { it }
        assertEquals(listOf("pl_d", "pl_b", "pl_a", "pl_c"), sorted)

        val songs = listOf(
            SongsModel(1, "Zebra", "A", "Kavinsky", "", "s1", durationMs = 190_000),
            SongsModel(2, "Alpha", "A", "Air", "", "s2", durationMs = 310_000),
            SongsModel(3, "Midnight", "A", "M83", "", "s3", durationMs = 245_000),
        )
        assertEquals(listOf("Alpha", "Midnight", "Zebra"), DetailSongSortPref.sortSongs(songs, SongSortOption.TITLE_ASC).map { it.title })
        assertEquals(listOf("Air", "Kavinsky", "M83"), DetailSongSortPref.sortSongs(songs, SongSortOption.ARTIST_ASC).map { it.singer })
        assertEquals(listOf("Alpha", "Midnight", "Zebra"), DetailSongSortPref.sortSongs(songs, SongSortOption.DURATION_DESC).map { it.title })
    }

    @Test
    fun scrobbleHelpersSignAndExtractPrimaryArtist() {
        assertEquals("Daft Punk", "Daft Punk, Julian Casablancas".primaryScrobbleArtist())
        assertEquals("Kavinsky", "Kavinsky feat. The Weeknd".primaryScrobbleArtist())

        val sig = LastFmScrobbleClient.md5Sig(
            mapOf("method" to "auth.getMobileSession", "api_key" to "abc", "username" to "alice"),
            secret = "xyz",
        )
        assertEquals(32, sig.length)
        assertTrue(sig.all { it in '0'..'9' || it in 'a'..'f' })
    }
}
