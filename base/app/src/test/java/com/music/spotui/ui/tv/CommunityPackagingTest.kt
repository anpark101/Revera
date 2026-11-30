/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.tv

import app.myspoti.engine.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

class CommunityPackagingTest {
    @Test fun independentEditionCannotReplaceOriginalOrReceiveItsUpdates() {
        assumeTrue(BuildConfig.APK_NAME == "Revera-TV-Community")
        assertEquals("app.revera.community.tv", BuildConfig.APPLICATION_ID)
        assertNotEquals("app.revera.dev", BuildConfig.APPLICATION_ID)
        assertEquals("", BuildConfig.UPDATE_BASE_URL)
        assertEquals("https://github.com/anpark101/Revera", BuildConfig.PROJECT_URL)
    }
}
