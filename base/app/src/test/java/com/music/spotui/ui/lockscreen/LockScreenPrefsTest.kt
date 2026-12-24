package com.music.spotui.ui.lockscreen

import com.music.spotui.data.preferences.LockScreenPrefs
import com.music.spotui.data.preferences.ReveraAppIcon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockScreenPrefsTest {
    @Test
    fun defaultsMatchBitChordV112() {
        // Off by default until overlay access is explicitly granted in Settings.
        assertFalse(LockScreenPrefs.enabled)
        assertFalse(LockScreenPrefs.whenPaused)
        assertTrue(LockScreenPrefs.largeClock)
        assertTrue(LockScreenPrefs.animatedArtwork)
        assertTrue(LockScreenPrefs.tallArtwork)
        assertTrue(LockScreenPrefs.quickActions)
        assertFalse(LockScreenPrefs.keepAwake)
    }

    @Test
    fun appIconLookupResolvesAllVariantsAndDefaultsCleanly() {
        assertEquals(ReveraAppIcon.Default, ReveraAppIcon.fromId(null))
        assertEquals(ReveraAppIcon.Default, ReveraAppIcon.fromId("unknown"))
        assertEquals(ReveraAppIcon.Crimson, ReveraAppIcon.fromId("crimson"))
        assertEquals(ReveraAppIcon.Monochrome, ReveraAppIcon.fromId("monochrome"))
        assertEquals(ReveraAppIcon.Blue, ReveraAppIcon.fromId("blue"))
        assertEquals(ReveraAppIcon.Purple, ReveraAppIcon.fromId("purple"))
        assertEquals(ReveraAppIcon.Pink, ReveraAppIcon.fromId("pink"))
        assertEquals(ReveraAppIcon.Orange, ReveraAppIcon.fromId("orange"))
        assertEquals(7, ReveraAppIcon.entries.map { it.aliasClassName }.toSet().size)
    }
}
