/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * tv/src/main/java/com/music/bitchord/ui/tv/screens/TvSettingsScreen.kt.
 * Modified for Revera, 2026-11.
 */
package com.music.spotui.ui.tv

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.QueuePlayNext
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.myspoti.engine.BuildConfig
import app.myspoti.engine.R
import app.myspoti.power.EnergySettings
import com.music.spotui.data.api.ProfileCache
import com.music.spotui.data.preferences.AutoplayPref
import com.music.spotui.data.preferences.ConnectMirrorPref
import com.music.spotui.data.preferences.CrossfadePref
import com.music.spotui.data.preferences.LyricsBlurPref
import com.music.spotui.data.preferences.LyricsRomanizationPref
import com.music.spotui.data.preferences.TvLyricsOptimizedPref
import com.music.spotui.di.Graph
import com.music.spotui.di.SessionActions
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.components.LYRICS_SIZE_PRESETS
import com.music.spotui.ui.components.LyricsAppearancePrefs
import com.music.spotui.ui.components.formatLyricsOffsetMs
import com.music.spotui.ui.components.rememberLyricsAppearance
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val CrossfadeSteps = listOf(0, 3, 6, 9, 12)

/**
 * BitChord's tvOS two-pane Settings screen: app mark & contextual description on the left,
 * grouped tvOS platter rows on the right, plus Revera's full lyrics & playback controls.
 */
@Composable
internal fun TvSettings(onBlackout: () -> Unit) {
    val context = LocalContext.current
    TvChromePinned()

    val firstFocus = remember { FocusRequester() }
    val syncFocus = remember { FocusRequester() }
    val energy by EnergySettings.state.collectAsState()
    val sleepEndsAt by SongPlayer.sleepEndsAt
    val lyricsAppearance = rememberLyricsAppearance()
    val display = rememberTvDisplayState()

    var tuneLyrics by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    var blurb by remember {
        mutableStateOf("Configure playback, 10-foot synced lyrics, appearance, and account preferences.")
    }

    LaunchedEffect(Unit) { runCatching { delay(80); firstFocus.requestFocus() } }

    val accountName = ProfileCache.name?.takeIf { it.isNotBlank() } ?: "Signed in"
    val modalOpen = tuneLyrics || confirmSignOut

    Box(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .focusProperties { canFocus = !modalOpen }
                .padding(
                    start = TvDimensions.SafeMarginHorizontal,
                    end = TvDimensions.SafeMarginHorizontal,
                    top = TvDimensions.ContentTop + 6.dp,
                ),
            horizontalArrangement = Arrangement.spacedBy(51.dp),
        ) {
            Column(
                modifier = Modifier
                    .weight(0.40f)
                    .fillMaxHeight(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                TvAppMark(size = 118.dp)
                Spacer(modifier = Modifier.height(22.dp))
                AnimatedContent(
                    targetState = blurb,
                    transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(100)) },
                    label = "settingsBlurb",
                ) { text ->
                    Text(
                        text = text,
                        style = TvType.Callout,
                        color = TvGlass.TextSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.widthIn(max = 296.dp),
                    )
                }
            }

            ProvideTvComfortScrolling(top = 19.dp, bottom = 58.dp) {
                LazyColumn(
                    contentPadding = PaddingValues(top = 6.dp, bottom = 44.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .weight(0.60f)
                        .fillMaxHeight(),
                ) {
                    item(key = "h_playback") { TvListHeader("Playback") }
                    item(key = "connect") {
                        val onText = stringResource(R.string.tv_settings_connect_summary)
                        TvListRow(
                            title = stringResource(R.string.tv_settings_connect_title),
                            value = if (ConnectMirrorPref.on) "On" else "Off",
                            leadingIcon = Icons.Rounded.Devices,
                            onFocused = { blurb = onText },
                            onClick = { ConnectMirrorPref.set(context, !ConnectMirrorPref.on) },
                            modifier = Modifier.focusRequester(firstFocus),
                        )
                    }
                    item(key = "autoplay") {
                        val onText = stringResource(R.string.tv_settings_autoplay_summary)
                        TvListRow(
                            title = stringResource(R.string.tv_settings_autoplay_title),
                            value = if (AutoplayPref.on) "On" else "Off",
                            leadingIcon = Icons.Rounded.QueuePlayNext,
                            onFocused = { blurb = onText },
                            onClick = { AutoplayPref.set(context, !AutoplayPref.on) },
                        )
                    }
                    item(key = "crossfade") {
                        TvListRow(
                            title = "Crossfade",
                            value = if (CrossfadePref.seconds == 0) "Off" else "${CrossfadePref.seconds} s",
                            leadingIcon = Icons.Rounded.GraphicEq,
                            onFocused = { blurb = "Overlap the end of one song with the start of the next." },
                            onClick = {
                                val nextIdx = (CrossfadeSteps.indexOfFirst { it >= CrossfadePref.seconds } + 1) % CrossfadeSteps.size
                                CrossfadePref.set(context, CrossfadeSteps[nextIdx])
                            },
                        )
                    }
                    item(key = "sleep") {
                        TvListRow(
                            title = stringResource(R.string.tv_sleep_timer),
                            value = tvSleepLabel(sleepEndsAt),
                            leadingIcon = Icons.Rounded.Bedtime,
                            onFocused = { blurb = "Automatically pause playback after 15, 30, or 60 minutes, or at the end of the current track." },
                            onClick = { cycleTvSleepTimer(sleepEndsAt) },
                        )
                    }

                    item(key = "h_lyrics") { TvListHeader("Now Playing & Lyrics") }
                    item(key = "lyrics_tv_opt") {
                        val optSummary = stringResource(R.string.tv_lyrics_optimize_summary)
                        TvListRow(
                            title = stringResource(R.string.tv_lyrics_optimize_title),
                            value = if (TvLyricsOptimizedPref.on) "On" else "Off",
                            leadingIcon = Icons.Rounded.AutoAwesome,
                            onFocused = { blurb = optSummary },
                            onClick = { TvLyricsOptimizedPref.set(context, !TvLyricsOptimizedPref.on) },
                        )
                    }
                    item(key = "lyrics_size") {
                        TvListRow(
                            title = "${stringResource(R.string.settings_section_lyrics)} · ${stringResource(R.string.extension_detail_size)}",
                            value = "${lyricsAppearance.percent}%",
                            leadingIcon = Icons.Rounded.FormatSize,
                            onFocused = { blurb = "Scale synced lyrics from 70% up to 200% for comfortable living-room viewing." },
                            onClick = {
                                val idx = LYRICS_SIZE_PRESETS.indexOf(lyricsAppearance.percent)
                                val next = LYRICS_SIZE_PRESETS[(idx + 1) % LYRICS_SIZE_PRESETS.size]
                                LyricsAppearancePrefs.setPercent(context, next)
                            },
                        )
                    }
                    item(key = "lyrics_sync") {
                        val offsetSummary = stringResource(R.string.lyrics_offset_detail)
                        TvListRow(
                            title = stringResource(R.string.lyrics_appearance_title),
                            value = formatLyricsOffsetMs(lyricsAppearance.offsetMs),
                            leadingIcon = Icons.Rounded.Lyrics,
                            onFocused = { blurb = offsetSummary },
                            onClick = { tuneLyrics = true },
                            modifier = Modifier.focusRequester(syncFocus),
                        )
                    }
                    item(key = "lyrics_romanize") {
                        TvListRow(
                            title = "Romanize Lyrics",
                            value = if (LyricsRomanizationPref.on) "On" else "Off",
                            leadingIcon = Icons.Rounded.Translate,
                            onFocused = { blurb = "Show phonetic pronunciation lines under non-Latin lyrics when available." },
                            onClick = { LyricsRomanizationPref.set(context, !LyricsRomanizationPref.on) },
                        )
                    }
                    item(key = "lyrics_blur") {
                        TvListRow(
                            title = "Blur Inactive Lyrics",
                            value = if (LyricsBlurPref.on) "On" else "Off",
                            leadingIcon = Icons.Rounded.Contrast,
                            onFocused = { blurb = "Softly blur upcoming and past lyric lines when TV optimization is turned off." },
                            onClick = { LyricsBlurPref.set(context, !LyricsBlurPref.on) },
                        )
                    }

                    item(key = "h_display") { TvListHeader("Display") }
                    item(key = "appearance") {
                        TvListRow(
                            title = "Appearance",
                            value = display.appearance.label,
                            leadingIcon = Icons.Rounded.Palette,
                            onFocused = { blurb = "Choose Dynamic Artwork glow, deep Midnight blue, or Pure Black for OLED TVs." },
                            onClick = {
                                val all = TvAppearanceOption.entries
                                val next = all[(all.indexOf(display.appearance) + 1) % all.size]
                                TvDisplayPrefs.setAppearance(context, next)
                            },
                        )
                    }
                    item(key = "player_bg") {
                        TvListRow(
                            title = "Now Playing Background",
                            value = display.playerBackdrop.label,
                            leadingIcon = Icons.Rounded.Contrast,
                            onFocused = { blurb = "Blend colours from the current album sleeve on Now Playing, or keep a pure black stage." },
                            onClick = {
                                val all = TvPlayerBackdropStyle.entries
                                val next = all[(all.indexOf(display.playerBackdrop) + 1) % all.size]
                                TvDisplayPrefs.setPlayerBackdrop(context, next)
                            },
                        )
                    }
                    item(key = "ui_scale") {
                        TvListRow(
                            title = "Interface Size",
                            value = "${(display.uiScale * 100).roundToInt()}%",
                            leadingIcon = Icons.Rounded.ZoomIn,
                            onFocused = { blurb = "Scale cards, text, and controls to match your screen size and seating distance." },
                            onClick = {
                                val steps = TvDisplayPrefs.SCALE_STEPS
                                val curIdx = steps.indexOfFirst { kotlin.math.abs(it - display.uiScale) < 0.04f }
                                    .let { if (it < 0) 2 else it }
                                val next = steps[(curIdx + 1) % steps.size]
                                TvDisplayPrefs.setUiScale(context, next)
                            },
                        )
                    }
                    item(key = "energy") {
                        val energySummary = stringResource(R.string.energy_saver_summary)
                        TvListRow(
                            title = stringResource(R.string.energy_saver_title),
                            value = if (energy.manualSaver) "On" else "Off",
                            leadingIcon = Icons.Rounded.BatterySaver,
                            onFocused = { blurb = energySummary },
                            onClick = { EnergySettings.setSaver(!energy.manualSaver) },
                        )
                    }
                    item(key = "blackout") {
                        val blackoutSummary = stringResource(R.string.tv_blackout_summary)
                        TvListRow(
                            title = stringResource(R.string.tv_blackout_screen),
                            leadingIcon = Icons.Rounded.DarkMode,
                            onFocused = { blurb = blackoutSummary },
                            onClick = onBlackout,
                        )
                    }

                    item(key = "h_account") { TvListHeader("Account & General") }
                    item(key = "account_info") {
                        TvListRow(
                            title = "Account",
                            value = accountName,
                            leadingIcon = Icons.Rounded.Person,
                            onFocused = { blurb = "Connected music account used for your library, playlists, and recommendations." },
                            onClick = {},
                        )
                    }
                    item(key = "signout") {
                        TvListRow(
                            title = stringResource(R.string.tv_settings_sign_out),
                            leadingIcon = Icons.AutoMirrored.Rounded.Logout,
                            destructive = true,
                            onFocused = { blurb = "Sign out of your music account on this TV." },
                            onClick = { confirmSignOut = true },
                        )
                    }
                    item(key = "about") {
                        TvListRow(
                            title = "About Revera",
                            value = BuildConfig.VERSION_NAME,
                            leadingIcon = Icons.Rounded.Info,
                            onFocused = { blurb = "Revera ${BuildConfig.VERSION_NAME} for Android TV." },
                            onClick = {},
                        )
                    }
                }
            }
        }

        if (tuneLyrics) {
            TvLyricsTuneDialog {
                tuneLyrics = false
                runCatching { syncFocus.requestFocus() }
            }
        }

        if (confirmSignOut) {
            TvOverlayDialog(
                onDismissRequest = { confirmSignOut = false },
                title = "${stringResource(R.string.tv_settings_sign_out)}?",
                message = "Your playlists, library, and recommendations will be removed from this TV until you sign in again.",
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TvDialogButton(
                        text = stringResource(R.string.tv_settings_sign_out),
                        destructive = true,
                        onClick = {
                            confirmSignOut = false
                            SessionActions.logout(Graph.app)
                        },
                    )
                    TvDialogButton(
                        text = "Cancel",
                        initialFocus = true,
                        onClick = { confirmSignOut = false },
                    )
                }
            }
        }
    }
}

@Composable
internal fun tvSleepLabel(sleepEndsAt: Long?): String = when {
    sleepEndsAt == null -> stringResource(R.string.tv_sleep_off)
    sleepEndsAt < 0L -> stringResource(R.string.tv_sleep_end_of_track)
    else -> {
        val mins = ((sleepEndsAt - SystemClock.elapsedRealtime() + 59_999L) / 60_000L).coerceAtLeast(1L).toInt()
        stringResource(R.string.tv_sleep_minutes, mins)
    }
}

internal fun cycleTvSleepTimer(current: Long?) {
    val next = when {
        current == null -> 15
        current < 0L -> null
        else -> {
            val mins = (current - SystemClock.elapsedRealtime()) / 60_000L
            when {
                mins <= 15L -> 30
                mins <= 30L -> 60
                else -> 0
            }
        }
    }
    SongPlayer.setSleepTimer(next)
}
