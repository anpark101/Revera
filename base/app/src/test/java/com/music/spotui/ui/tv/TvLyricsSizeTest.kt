/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.tv

import org.junit.Assert.assertEquals
import org.junit.Test

class TvLyricsSizeTest {
    @Test fun remoteCyclesAllSizesAndReturnsToNormal() {
        var percent = 100
        val observed = mutableListOf(percent)
        repeat(5) { percent = nextTvLyricsPercent(percent); observed += percent }
        assertEquals(listOf(100, 125, 150, 175, 200, 100), observed)
    }

    @Test fun unknownOldSizeMovesToNextValidChoice() {
        assertEquals(150, nextTvLyricsPercent(140))
        assertEquals(100, nextTvLyricsPercent(250))
    }
}
