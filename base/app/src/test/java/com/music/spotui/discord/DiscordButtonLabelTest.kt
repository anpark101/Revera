package com.music.spotui.discord

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiscordButtonLabelTest {
    @Test
    fun substitutesPlaceholdersAndReturnsNullWhenBlank() {
        assertNull(DiscordPrefs.buttonLabel("   ", "Song", "Artist", "Album"))
        assertEquals(
            "Play Midnight City - M83",
            DiscordPrefs.buttonLabel("Play {song_name} - {artist_name}", "Midnight City", "M83", "Hurry Up"),
        )
    }

    @Test
    fun truncatesTo32CodePointsWithoutBreakingEmojiSurrogatePairs() {
        // 30 emojis + "ABDEF" = 35 code points (> 32), each emoji is 2 UTF-16 chars
        val thirtyEmojis = "🎵".repeat(30)
        val rendered = DiscordPrefs.buttonLabel("{song_name}", "${thirtyEmojis}ABCDE", "Artist", "Album")!!
        val codePoints = rendered.codePointCount(0, rendered.length)
        assertEquals(32, codePoints)
        assertEquals("${thirtyEmojis}A…", rendered)
    }
}
