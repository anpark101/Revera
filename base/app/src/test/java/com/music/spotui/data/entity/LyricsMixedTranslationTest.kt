package com.music.spotui.data.entity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LyricsMixedTranslationTest {
    private val mixed = Lyrics(
        lines = listOf(
            LyricLine(0, "Stay with me"),
            LyricLine(1000, "君に会いたい", translation = "I want to see you"),
        ),
        synced = true,
        language = "en",
        translationLanguage = "en-US",
    )

    @Test fun englishMetadataDoesNotDiscardTheForeignLinesEnglishTranslation() {
        assertEquals(listOf(null, "I want to see you"), mixed.translationsFor("en"))
    }

    @Test fun foreignTranslationIsStillRejectedForAnotherTarget() {
        assertNull(mixed.translationsFor("ru"))
    }

    @Test fun unknownDominantLanguageKeepsTheSuppliedTranslation() {
        assertEquals(listOf(null, "I want to see you"), mixed.copy(language = null).translationsFor("en"))
    }
}
