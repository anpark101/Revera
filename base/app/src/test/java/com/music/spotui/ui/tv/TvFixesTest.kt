/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.tv

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodes
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import app.myspoti.extensions.Clash
import app.myspoti.extensions.ExtensionPackage
import com.music.spotui.data.entity.AlbumsModel
import com.music.spotui.data.entity.ArtistsModel
import com.music.spotui.data.entity.LibraryEntry
import com.music.spotui.data.entity.SearchResults
import com.music.spotui.extensions.Extensions
import com.music.spotui.ui.immersive.player.ImmersivePlayerActions
import com.music.spotui.ui.immersive.player.ImmersivePlayerState
import com.music.spotui.ui.immersive.player.ImmersiveRepeat
import com.music.spotui.ui.look.LyricClock
import com.music.spotui.ui.look.MeshPalette
import com.music.spotui.ui.screens.PendingInstall
import com.music.spotui.ui.screens.TvInstallPromptCard
import java.io.File
import java.nio.file.Files
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class TvFixesTest {
    @get:Rule val rule = createComposeRule()

    @Composable
    private fun RemoteMode(content: @Composable () -> Unit) {
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
        content()
    }

    @Test
    fun tvExtensionInstallPromptScrollsDownToAgreeWithDpad() {
        val dir = Files.createTempDirectory("tv-ext-test").toFile()
        try {
            File(dir, "manifest.json").writeText(
                """
                {
                  "id": "io.github.revera.tvtest",
                  "name": "TV HiFi Suite",
                  "version": "1.2.0",
                  "author": "Revera Team",
                  "description": "Full extension with many permissions that overflows a 540dp TV screen.",
                  "actions": [
                    { "name": "audio.source", "why": "Streams lossless audio tracks directly" },
                    { "name": "lyrics.provide", "why": "Fetches word-synced karaoke lyrics" },
                    { "name": "lyrics.romanize", "why": "Adds phonetic romanization lines" },
                    { "name": "trackinfo.provide", "why": "Displays studio liner notes" },
                    { "name": "playback.control", "why": "Syncs remote transport keys" },
                    { "name": "playback.queue", "why": "Queues related bonus tracks" },
                    { "name": "playback.events", "why": "Reads active song timestamps" },
                    { "name": "library.read", "why": "Matches saved albums in library" },
                    { "name": "spotify.catalog", "why": "Resolves album art and metadata" }
                  ]
                }
                """.trimIndent(),
            )
            File(dir, "main.js").writeText("myspoti.provide('lyrics', function () { return null; });")
            val zip = ExtensionPackage.pack(dir)
            val pkg = ExtensionPackage.read(zip)
            val install = PendingInstall(zip, pkg, "https://github.com/example/tv-ext", Extensions.plan(pkg))
            var confirmed = false

            rule.mainClock.autoAdvance = false
            rule.setContent {
                RemoteMode {
                    val keepNew = remember { mutableMapOf<Clash, Boolean>() }
                    TvInstallPromptCard(
                        p = install,
                        noticeAccepted = false,
                        clashes = emptyList(),
                        keepNew = keepNew,
                        onDismiss = {},
                        onConfirm = { confirmed = true },
                    )
                }
            }
            rule.mainClock.advanceTimeBy(400)

            // Install starts disabled until the user scrolls down and agrees to the risk box.
            rule.onNodeWithText("Install").assertIsNotEnabled()

            // Step down through all 9 permission rows using D-pad Down until RiskBox is focused.
            var reachedRiskBox = false
            for (step in 0 until 16) {
                if (runCatching { rule.onNode(isToggleable() and isFocused()).fetchSemanticsNode() }.isSuccess) {
                    reachedRiskBox = true
                    break
                }
                rule.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionDown) }
                rule.mainClock.advanceTimeBy(300)
            }
            assertTrue("D-pad Down should scroll through permissions to focus RiskBox on TV", reachedRiskBox)

            // Agree to the third-party risk checkbox and verify Install unlocks and confirms.
            rule.onNode(isToggleable()).performClick()
            rule.mainClock.advanceTimeBy(300)
            rule.onNodeWithText("Install").assertIsEnabled()
            rule.onNodeWithText("Install").performClick()
            rule.mainClock.advanceTimeBy(150)
            assertTrue("Clicking enabled Install button should confirm installation", confirmed)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun tvSearchResultsHandleBlankDuplicatePlaylistUrisAndCatalogAlbums() {
        var opened: TvPage? = null
        val results = SearchResults(
            playlists = listOf(
                LibraryEntry(spotifyId = "pl1", name = "Chill Synth", subtitle = "Playlist", coverUri = "", isPlaylist = true, uri = ""),
                LibraryEntry(spotifyId = "pl2", name = "Late Night", subtitle = "Playlist", coverUri = "", isPlaylist = true, uri = ""),
                LibraryEntry(spotifyId = "pl2", name = "Duplicate Playlist", subtitle = "Playlist", coverUri = "", isPlaylist = true, uri = ""),
            ),
            albums = listOf(
                AlbumsModel(id = 1, artists = "Daft Punk", coverUri = "", name = "Discovery (YTM)", time = "2001", spotifyId = "ytmusic:album:MPREb_discovery"),
                AlbumsModel(id = 2, artists = "M83", coverUri = "", name = "Hurry Up", time = "2011", spotifyId = "4aawyAB9vmqN3uQ7FjRGTy"),
            ),
            artists = listOf(
                ArtistsModel(name = "Daft Punk", coverUri = "", id = "ytmusic:artist:UC_daft"),
                ArtistsModel(name = "Daft Punk Mirror", coverUri = "", id = "ytmusic:artist:UC_daft"),
            ),
        )

        rule.mainClock.autoAdvance = false
        rule.setContent {
            RemoteMode {
                TvSearchResults(results, onOpen = { opened = it }, onSong = {})
            }
        }
        rule.mainClock.advanceTimeBy(300)

        // Clicking a non-Spotify catalog album preserves its provider URI instead of prefixing spotify:album:.
        rule.onNodeWithText("Discovery (YTM)").performClick()
        rule.mainClock.advanceTimeBy(150)
        val albumPage = opened as? TvPage.Songs
        assertNotNull(albumPage)
        assertEquals("ytmusic:album:MPREb_discovery", albumPage!!.entry.uri)

        // Scroll the outer LazyColumn down to the playlists shelf (below 540dp) and verify blank URI fallback.
        opened = null
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Chill Synth"))
        rule.mainClock.advanceTimeBy(250)
        rule.onNodeWithText("Chill Synth").performClick()
        rule.mainClock.advanceTimeBy(150)
        val plPage = opened as? TvPage.Songs
        assertNotNull(plPage)
        assertEquals("spotify:playlist:pl1", plPage!!.entry.uri)
    }

    @Test
    fun tvLyricsSizeAndSyncOffsetControlsScaleUpTo200PercentAndToggleFullscreen() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("settings_prefs", 0)
        val prevSize = prefs.getInt("lyrics_text_percent", 100)
        val prevOffset = prefs.getLong("lyrics_sync_offset_ms", 0L)
        try {
            prefs.edit().putInt("lyrics_text_percent", 100).putLong("lyrics_sync_offset_ms", 0L).commit()
            rule.mainClock.autoAdvance = false
            rule.setContent {
                RemoteMode {
                    TvPlayerScreen(
                        state = ImmersivePlayerState(
                            title = "Midnight City",
                            artist = "M83",
                            playing = true,
                            positionMs = { 42_000L },
                            durationMs = 243_000L,
                            shuffle = false,
                            repeatMode = ImmersiveRepeat.OFF,
                            liked = true,
                        ),
                        actions = ImmersivePlayerActions(),
                        palette = MeshPalette(listOf(Color(0xFF3A1C71), Color(0xFFD76D77), Color(0xFF2B5876), Color(0xFFFFAF7B))),
                        onArtist = {},
                        onDevices = {},
                    ) { _, modifier ->
                        Box(modifier) { Text("Waiting in a car") }
                    }
                }
            }
            rule.mainClock.advanceTimeBy(400)
            rule.onNodeWithText("100%").assertIsDisplayed()

            // Step size up 4 times: 100 -> 120 -> 140 -> 165 -> 200%.
            repeat(4) {
                rule.onNodeWithContentDescription("Larger lyrics").performClick()
                rule.mainClock.advanceTimeBy(150)
            }
            assertEquals(200, prefs.getInt("lyrics_text_percent", 0))
            rule.onNodeWithText("200%").assertIsDisplayed()

            // Step size down once: 200 -> 165%.
            rule.onNodeWithContentDescription("Smaller lyrics").performClick()
            rule.mainClock.advanceTimeBy(150)
            assertEquals(165, prefs.getInt("lyrics_text_percent", 0))
            rule.onNodeWithText("165%").assertIsDisplayed()

            // Adjust sync offset via D-pad Left twice (-200 ms) for HDMI / soundbar latency.
            rule.onNodeWithText("Sync 0.0s").requestFocus()
            rule.mainClock.advanceTimeBy(100)
            rule.onNode(isFocused()).performKeyInput {
                pressKey(Key.DirectionLeft)
                pressKey(Key.DirectionLeft)
            }
            rule.mainClock.advanceTimeBy(150)
            assertEquals(-200L, prefs.getLong("lyrics_sync_offset_ms", 0L))
            rule.onNodeWithText("Sync -0.2s").assertIsDisplayed()

            // Expand into BitChord Fullscreen Lyrics stage and return to Split player.
            rule.onNodeWithContentDescription("Fullscreen lyrics").performClick()
            rule.mainClock.advanceTimeBy(250)
            rule.onNodeWithContentDescription("Split player").assertIsDisplayed()

            rule.onNodeWithContentDescription("Split player").performClick()
            rule.mainClock.advanceTimeBy(250)
            rule.onNodeWithContentDescription("Fullscreen lyrics").assertIsDisplayed()
        } finally {
            prefs.edit().putInt("lyrics_text_percent", prevSize).putLong("lyrics_sync_offset_ms", prevOffset).commit()
        }
    }

    @Test
    fun lyricClockSettlesRateOverSpacedSamplesAndGlidesStartupDriftWithoutGoingBackwards() {
        val clock = LyricClock(0L)
        var lastShown = 0L
        var sampledMs = 0L
        var sampledAt = 0.0

        // Simulate 8 seconds (480 frames at 60 Hz > 4x LyricClock's 1.8s drift glide constant) where
        // the audio engine initially lagged by 600 ms, then advances steadily at 1.0x with 200 ms samples.
        val totalFrames = 480
        for (frame in 0..totalFrames) {
            val nowMs = frame * (1000.0 / 60.0)
            val trueAudioMs = (nowMs - 600.0).coerceAtLeast(0.0).toLong()
            if (frame == 0 || nowMs - sampledAt >= 200.0) {
                sampledMs = trueAudioMs
                sampledAt = nowMs
            }
            val shown = clock.frame(
                nowMs = nowMs,
                reportedMs = sampledMs,
                sampledAtMs = sampledAt,
                discontinuity = 0L,
            )
            assertTrue("LyricClock must never jump backwards ($shown < $lastShown at frame $frame)", shown >= lastShown)
            lastShown = shown
        }

        val finalTrueAudioMs = (totalFrames * (1000.0 / 60.0) - 600.0).toLong()
        assertTrue(
            "LyricClock should converge tightly onto true audio position (got $lastShown vs $finalTrueAudioMs)",
            abs(lastShown - finalTrueAudioMs) <= 25L,
        )
    }
}
