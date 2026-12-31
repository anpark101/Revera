/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * tv/src/main/java/com/music/bitchord/ui/tv/screens/TvSettingsScreen.kt.
 * Modified for Revera, 2026-11.
 */
package com.music.spotui.ui.tv

import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MotionPhotosOff
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.QueuePlayNext
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.SpatialAudioOff
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.music.spotui.ui.screens.eqPresetLabel
import kotlinx.coroutines.launch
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
import com.music.spotui.data.preferences.BitChordAudioPrefs
import com.music.spotui.data.preferences.ConnectMirrorPref
import com.music.spotui.data.preferences.CrossfadePref
import com.music.spotui.data.preferences.EqualizerPref
import com.music.spotui.data.preferences.GeniusPref
import com.music.spotui.data.preferences.HiddenSongs
import com.music.spotui.data.preferences.LyricsBlurPref
import com.music.spotui.data.preferences.LyricsRomanizationPref
import com.music.spotui.data.preferences.ReveraBackup
import com.music.spotui.data.preferences.TvLyricsOptimizedPref
import com.music.spotui.di.Graph
import com.music.spotui.di.SessionActions
import com.music.spotui.di.SongPlayer
import com.music.spotui.discord.DiscordPrefs
import com.music.spotui.scrobble.ScrobblePrefs
import com.music.spotui.ui.components.LYRICS_SIZE_PRESETS
import com.music.spotui.ui.components.LyricsAppearancePrefs
import com.music.spotui.ui.components.formatLyricsOffsetMs
import app.myspoti.extensions.Action
import com.music.spotui.extensions.ACCOUNT_SOURCE
import com.music.spotui.extensions.BuiltinAudioSources
import com.music.spotui.extensions.Extensions
import com.music.spotui.ui.components.rememberLyricsAppearance
import kotlin.math.roundToInt

private val CrossfadeSteps = listOf(0, 3, 6, 9, 12)

/**
 * BitChord's tvOS two-pane Settings screen: app mark & contextual description on the left,
 * grouped tvOS platter rows on the right, plus Revera's full audio engine, interface zoom,
 * lyrics, scrobbling, Discord RPC, PIN lock, and backup/restore controls.
 */
@Composable
internal fun TvSettings(
    onBlackout: () -> Unit,
    contentFocus: FocusRequester = remember { FocusRequester() },
) {
    val context = LocalContext.current
    val chrome = LocalTvChrome.current
    val listState = rememberLazyListState()
    TvChromePinned()

    LaunchedEffect(chrome.scrollToTopRequests) {
        if (chrome.scrollToTopRequests > 0) {
            listState.scrollToItem(0)
        }
    }

    val zoomFocus = contentFocus
    val eqFocus = remember { FocusRequester() }
    val hiddenFocus = remember { FocusRequester() }
    val syncFocus = remember { FocusRequester() }
    val scrobbleFocus = remember { FocusRequester() }
    val discordFocus = remember { FocusRequester() }
    val pinFocus = remember { FocusRequester() }

    val scope = rememberCoroutineScope()
    val energy by EnergySettings.state.collectAsState()
    val sleepEndsAt by SongPlayer.sleepEndsAt
    val lyricsAppearance = rememberLyricsAppearance()
    val display = rememberTvDisplayState()
    val loudness = BitChordAudioPrefs.loudnessNormalization
    val spatial = EqualizerPref.spatial
    val sleepFade = BitChordAudioPrefs.sleepTimerFadeOut
    val lbEnabled = ScrobblePrefs.listenBrainzEnabled
    val lfmEnabled = ScrobblePrefs.lastfmEnabled
    val pendingScrobbles = ScrobblePrefs.pendingOutboxCount
    val discordEnabled = DiscordPrefs.enabled
    val discordConnected = DiscordPrefs.gatewayConnected
    val registry by Extensions.registry.collectAsState()
    val audioLine = remember(
        registry,
        com.music.spotui.data.preferences.YtmAudioSourcePref.on,
        com.music.spotui.data.preferences.AccountProviderPref.id,
    ) { Extensions.savedSourceLine(Action.AUDIO_SOURCE) }
    val accountLabel = stringResource(R.string.sources_account)

    var showZoomDialog by remember { mutableStateOf(false) }
    var showEqDialog by remember { mutableStateOf(false) }
    var showHiddenSongsDialog by remember { mutableStateOf(false) }
    var tuneLyrics by remember { mutableStateOf(false) }
    var showScrobbleDialog by remember { mutableStateOf(false) }
    var showDiscordDialog by remember { mutableStateOf(false) }
    var showPinDialog by remember { mutableStateOf(false) }
    var showSignalPathDialog by remember { mutableStateOf(false) }
    var showListenTogetherSheet by remember { mutableStateOf(false) }
    var showProxySheet by remember { mutableStateOf(false) }
    var showWebDavSheet by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    val usbTracks by TvUsbMusic.tracks.collectAsState()
    val jamSnap by com.music.spotui.listentogether.ListenTogether.snapshot.collectAsState()
    var blurb by remember {
        mutableStateOf("Configure interface zoom, 10-band equalizer, spatial audio, 10-foot synced lyrics, scrobbling, and display preferences.")
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                ReveraBackup.exportTo(context, uri).onSuccess { count ->
                    Toast.makeText(context, "Exported $count settings", Toast.LENGTH_SHORT).show()
                }.onFailure {
                    Toast.makeText(context, "Backup failed: ${it.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                ReveraBackup.importFrom(context, uri).onSuccess { summary ->
                    Toast.makeText(context, "Restored ${summary.settingsCount} settings", Toast.LENGTH_SHORT).show()
                }.onFailure {
                    Toast.makeText(context, "Restore failed: ${it.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val accountName = ProfileCache.name?.takeIf { it.isNotBlank() } ?: "Signed in"
    val modalOpen = showZoomDialog || showEqDialog || showHiddenSongsDialog || tuneLyrics || showScrobbleDialog ||
        showDiscordDialog || showPinDialog || showSignalPathDialog || showListenTogetherSheet ||
        showProxySheet || showWebDavSheet || confirmSignOut
    var wasModalOpen by remember { mutableStateOf(false) }
    var focusBeforeModal by remember { mutableStateOf<FocusRequester?>(null) }

    LaunchedEffect(modalOpen) {
        if (modalOpen) {
            if (!wasModalOpen) {
                focusBeforeModal = chrome.lastFocused
                wasModalOpen = true
            }
        } else if (wasModalOpen) {
            wasModalOpen = false
            kotlinx.coroutines.delay(45)
            val target = focusBeforeModal ?: chrome.lastFocused ?: zoomFocus
            focusBeforeModal = null
            val ok = runCatching { target.requestFocus() }.getOrDefault(false)
            if (!ok) runCatching { zoomFocus.requestFocus() }
        }
    }

    val eqSummaryValue = when {
        !EqualizerPref.enabled -> "Off"
        EqualizerPref.dynamicMode -> "Tone Pad"
        else -> stringResource(eqPresetLabel(EqualizerPref.preset))
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compactSettings = maxWidth < 800.dp
        val sideMargin = if (compactSettings) 24.dp else TvDimensions.SafeMarginHorizontal
        val bottomComfort = if (maxHeight < 430.dp) 22.dp else 48.dp

        Row(
            modifier = Modifier
                .fillMaxSize()
                .focusProperties {
                    if (modalOpen) {
                        canFocus = false
                        onEnter = { cancelFocusChange() }
                    }
                }
                .focusGroup()
                .padding(
                    start = sideMargin,
                    end = sideMargin,
                    top = TvDimensions.ContentTop + 6.dp,
                ),
            horizontalArrangement = Arrangement.spacedBy(if (compactSettings) 0.dp else 44.dp),
        ) {
            if (!compactSettings) {
                Column(
                    modifier = Modifier
                        .weight(0.36f)
                        .fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    TvAppMark(size = 112.dp)
                    Spacer(modifier = Modifier.height(20.dp))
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
            }

            ProvideTvComfortScrolling(top = 14.dp, bottom = bottomComfort) {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(top = 6.dp, bottom = 68.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .weight(if (compactSettings) 1f else 0.64f)
                        .fillMaxHeight(),
                ) {
                    if (compactSettings) {
                        item(key = "compact_blurb") {
                            Text(
                                text = blurb,
                                style = TvType.Caption,
                                color = TvGlass.TextSecondary,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            )
                        }
                    }
                    item(key = "h_display") { TvListHeader("Display & Interface Zoom") }
                    item(key = "ui_scale") {
                        TvListRow(
                            title = "Interface Size (Zoom)",
                            value = "${(display.uiScale * 100).roundToInt()}%",
                            leadingIcon = Icons.Rounded.ZoomIn,
                            onFocused = { blurb = "Zoom the entire TV interface between 80% and 150% with clean proportional typography and artwork scaling." },
                            onClick = { showZoomDialog = true },
                            modifier = Modifier.focusRequester(zoomFocus),
                        )
                    }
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
                            onFocused = { blurb = "Render cached pre-blurred album sleeve colours on Now Playing, or keep a pure black OLED stage." },
                            onClick = {
                                val all = TvPlayerBackdropStyle.entries
                                val next = all[(all.indexOf(display.playerBackdrop) + 1) % all.size]
                                TvDisplayPrefs.setPlayerBackdrop(context, next)
                            },
                        )
                    }
                    item(key = "refresh_hz") {
                        val hzLabel = if (display.preferredRefreshHz == 0) "Automatic" else "${display.preferredRefreshHz} Hz"
                        TvListRow(
                            title = "Display Refresh Rate",
                            value = hzLabel,
                            leadingIcon = Icons.Rounded.Speed,
                            onFocused = { blurb = "Request 50 Hz, 60 Hz, or 120 Hz display output when supported by your TV." },
                            onClick = {
                                val steps = TvDisplayPrefs.REFRESH_STEPS
                                val idx = steps.indexOf(display.preferredRefreshHz).let { if (it < 0) 0 else it }
                                val next = steps[(idx + 1) % steps.size]
                                TvDisplayPrefs.setPreferredRefreshHz(context, next)
                            },
                        )
                    }
                    item(key = "reduce_motion") {
                        TvListRow(
                            title = "Reduce Motion",
                            value = if (display.reduceMotion) "On" else "Off",
                            leadingIcon = Icons.Rounded.MotionPhotosOff,
                            onFocused = { blurb = "Pause animated equalizers and replace screen transitions with gentle instant fades." },
                            onClick = { TvDisplayPrefs.setReduceMotion(context, !display.reduceMotion) },
                        )
                    }
                    item(key = "reduce_transparency") {
                        TvListRow(
                            title = "Reduce Transparency",
                            value = if (display.reduceTransparency) "On" else "Off",
                            leadingIcon = Icons.Rounded.Contrast,
                            onFocused = { blurb = "Use solid dark surfaces on the top navigation bar and segmented controls for maximum legibility." },
                            onClick = { TvDisplayPrefs.setReduceTransparency(context, !display.reduceTransparency) },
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

                    item(key = "h_playback") { TvListHeader("Audio & Playback") }
                    item(key = "equalizer") {
                        TvListRow(
                            title = "Equalizer & Audio Engine",
                            value = eqSummaryValue,
                            leadingIcon = Icons.Rounded.Equalizer,
                            onFocused = { blurb = "Open 10-band equalizer, Dynamic Tone Pad, 17 presets, stereo balance, 32-bit float PCM, and USB DAC routing." },
                            onClick = { showEqDialog = true },
                            modifier = Modifier.focusRequester(eqFocus),
                        )
                    }
                    item(key = "sound_check") {
                        TvListRow(
                            title = "Sound Check (Loudness Normalization)",
                            value = if (loudness) "On" else "Off",
                            leadingIcon = Icons.Rounded.VolumeUp,
                            onFocused = { blurb = "Keep volume consistent across quiet acoustic tracks and loud masters (-14.5 LUFS target with soft limiter)." },
                            onClick = { BitChordAudioPrefs.setLoudnessNormalization(context, !loudness) },
                        )
                    }
                    item(key = "spatial") {
                        TvListRow(
                            title = "Spatial Audio",
                            value = if (spatial) "On" else "Off",
                            leadingIcon = Icons.Rounded.SpatialAudioOff,
                            onFocused = { blurb = "Engage Android Spatializer or stereo stage widener on compatible soundbars, AV receivers, and headphones." },
                            onClick = { EqualizerPref.setSpatial(context, !spatial) },
                        )
                    }
                    item(key = "bit_perfect") {
                        val bpMode = BitChordAudioPrefs.bitPerfectMode
                        TvListRow(
                            title = "Bit-Perfect & HDMI / USB DAC Output",
                            value = bpMode.label,
                            leadingIcon = Icons.Rounded.GraphicEq,
                            onFocused = { blurb = bpMode.subtitle },
                            onClick = {
                                val modes = com.music.spotui.data.preferences.BitPerfectMode.entries
                                val next = modes[(modes.indexOf(bpMode) + 1) % modes.size]
                                BitChordAudioPrefs.setBitPerfectMode(context, next)
                            },
                        )
                    }
                    item(key = "smart_buffer") {
                        val sb = BitChordAudioPrefs.smartTrackBuffer
                        TvListRow(
                            title = "Smart Track Buffering",
                            value = if (sb) "On" else "Off",
                            leadingIcon = Icons.Rounded.Speed,
                            onFocused = { blurb = "Pre-buffer the full current and upcoming track to local storage for instant seeks and zero dropouts." },
                            onClick = { BitChordAudioPrefs.setSmartTrackBuffer(context, !sb) },
                        )
                    }
                    item(key = "signal_path") {
                        TvListRow(
                            title = "Audio Signal Path Inspector",
                            leadingIcon = Icons.Rounded.GraphicEq,
                            onFocused = { blurb = "Inspect the live 5-stage pipeline from Source through Decoder, Rate Matching, DSP, and TV Output Hardware." },
                            onClick = { showSignalPathDialog = true },
                        )
                    }
                    item(key = "usb_music") {
                        TvListRow(
                            title = "USB Flash Drive Music",
                            value = if (usbTracks.isEmpty()) "Scan & Play" else "${usbTracks.size} tracks",
                            leadingIcon = Icons.Rounded.Devices,
                            onFocused = { blurb = "Scan removable USB drives plugged into your Android TV for lossless FLAC, WAV, MP3, and M4A music." },
                            onClick = {
                                scope.launch {
                                    val found = TvUsbMusic.scanRemovableDrives(context)
                                    if (found.isEmpty()) {
                                        Toast.makeText(context, "No audio files found on USB storage", Toast.LENGTH_SHORT).show()
                                    } else {
                                        TvUsbMusic.playAll()
                                        Toast.makeText(context, "Playing ${found.size} USB tracks", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                        )
                    }
                    if (audioLine.size > 1) {
                        item(key = "h_audio_sources") { TvListHeader(stringResource(R.string.settings_sources_tab)) }
                        audioLine.forEachIndexed { idx, id ->
                            val name = when (id) {
                                ACCOUNT_SOURCE -> accountLabel
                                BuiltinAudioSources.YTM -> "YouTube Music"
                                else -> registry.find(id)?.name ?: id
                            }
                            item(key = "audio_source_$id") {
                                val actionHint = if (idx > 0) stringResource(R.string.extensions_move_up) else stringResource(R.string.extensions_move_down)
                                TvListRow(
                                    title = "${idx + 1}. $name",
                                    subtitle = actionHint,
                                    value = "#${idx + 1}",
                                    leadingIcon = Icons.Rounded.GraphicEq,
                                    onFocused = { blurb = "Select to reorder preferred audio sources on Android TV ($actionHint)." },
                                    onClick = {
                                        Extensions.moveSource(Action.AUDIO_SOURCE, id, if (idx > 0) -1 else 1)
                                    },
                                )
                            }
                        }
                    }
                    item(key = "connect") {
                        val onText = stringResource(R.string.tv_settings_connect_summary)
                        TvListRow(
                            title = stringResource(R.string.tv_settings_connect_title),
                            value = if (ConnectMirrorPref.on) "On" else "Off",
                            leadingIcon = Icons.Rounded.Devices,
                            onFocused = { blurb = onText },
                            onClick = { ConnectMirrorPref.set(context, !ConnectMirrorPref.on) },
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
                    item(key = "hidden_songs") {
                        val hiddenDetail = stringResource(R.string.hidden_songs_detail)
                        val hiddenCount = HiddenSongs.songs.size
                        TvListRow(
                            title = stringResource(R.string.hidden_songs_title),
                            value = if (hiddenCount == 0) "None" else "$hiddenCount",
                            leadingIcon = Icons.Rounded.Block,
                            onFocused = { blurb = hiddenDetail },
                            onClick = { showHiddenSongsDialog = true },
                            modifier = Modifier.focusRequester(hiddenFocus),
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
                    item(key = "sleep_fade") {
                        TvListRow(
                            title = "Gentle Sleep Fade-Out",
                            value = if (sleepFade) "On" else "Off",
                            leadingIcon = Icons.Rounded.Bedtime,
                            onFocused = { blurb = "Smoothly fade volume down before the sleep timer pauses playback." },
                            onClick = { BitChordAudioPrefs.setSleepTimerFadeOut(context, !sleepFade) },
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
                    item(key = "genius") {
                        val geniusTitle = stringResource(R.string.settings_genius_title)
                        val geniusDetail = stringResource(R.string.settings_genius_detail)
                        TvListRow(
                            title = geniusTitle,
                            value = if (GeniusPref.on) "On" else "Off",
                            leadingIcon = Icons.Rounded.Lightbulb,
                            onFocused = { blurb = geniusDetail },
                            onClick = { GeniusPref.set(context, !GeniusPref.on) },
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
                    item(key = "nerd_stats") {
                        TvListRow(
                            title = "Stats for Nerds",
                            value = if (display.showNerdStats) "On" else "Off",
                            leadingIcon = Icons.Rounded.BugReport,
                            onFocused = { blurb = "Display live audio codec, sample rate, bit depth, DSP chain, and offload status on Now Playing." },
                            onClick = { TvDisplayPrefs.setShowNerdStats(context, !display.showNerdStats) },
                        )
                    }

                    item(key = "h_account") { TvListHeader("Integrations, Backup & Account") }
                    item(key = "listen_together") {
                        TvListRow(
                            title = "Listen Together (Jam Party)",
                            value = if (jamSnap != null) "Room ${jamSnap!!.code}" else "Idle",
                            leadingIcon = Icons.Rounded.CastConnected,
                            onFocused = { blurb = "Host or join live 5-member NTP-synced listening rooms from your living-room TV." },
                            onClick = { showListenTogetherSheet = true },
                        )
                    }
                    item(key = "network_proxy") {
                        TvListRow(
                            title = "Network Proxy (HTTP / SOCKS5)",
                            value = if (com.music.spotui.network.NetworkAndWebDavPrefs.proxyEnabled) {
                                com.music.spotui.network.NetworkAndWebDavPrefs.proxyProtocol.name
                            } else {
                                "Off"
                            },
                            leadingIcon = Icons.Rounded.Devices,
                            onFocused = { blurb = "Route TV network requests through HTTP, HTTPS, or SOCKS5 proxy servers." },
                            onClick = { showProxySheet = true },
                        )
                    }
                    item(key = "webdav_cloud") {
                        TvListRow(
                            title = "WebDAV Cloud Library & Sync",
                            value = if (com.music.spotui.network.WebDavConfig.isConfigured(com.music.spotui.network.NetworkAndWebDavPrefs.webDavUrl)) "Configured" else "Off",
                            leadingIcon = Icons.Rounded.Backup,
                            onFocused = { blurb = "Stream lossless music folders from Nextcloud or Synology NAS over WebDAV and sync cloud backups." },
                            onClick = { showWebDavSheet = true },
                        )
                    }
                    item(key = "scrobbling") {
                        val scrobbleStatus = when {
                            lbEnabled && lfmEnabled -> "ListenBrainz + Last.fm"
                            lbEnabled -> "ListenBrainz"
                            lfmEnabled -> "Last.fm"
                            pendingScrobbles > 0 -> "$pendingScrobbles queued"
                            else -> "Off"
                        }
                        TvListRow(
                            title = "Music Scrobbling",
                            value = scrobbleStatus,
                            leadingIcon = Icons.Rounded.CastConnected,
                            onFocused = { blurb = "Scrobble tracks to ListenBrainz and Last.fm / Libre.fm with offline retry outbox." },
                            onClick = { showScrobbleDialog = true },
                            modifier = Modifier.focusRequester(scrobbleFocus),
                        )
                    }
                    item(key = "discord") {
                        val discordLabel = when {
                            discordConnected -> "Live"
                            discordEnabled -> "Enabled"
                            else -> "Off"
                        }
                        TvListRow(
                            title = "Discord Rich Presence",
                            value = discordLabel,
                            leadingIcon = Icons.Rounded.CastConnected,
                            onFocused = { blurb = "Broadcast live Now Playing artwork, artist, and track timestamps to your Discord profile." },
                            onClick = { showDiscordDialog = true },
                            modifier = Modifier.focusRequester(discordFocus),
                        )
                    }
                    item(key = "profile_pin") {
                        TvListRow(
                            title = "Profile PIN Lock",
                            value = if (display.profilePin.length == 4) "Enabled" else "Off",
                            leadingIcon = Icons.Rounded.Lock,
                            onFocused = { blurb = "Require a 4-digit remote PIN when launching Revera on shared living-room TVs." },
                            onClick = { showPinDialog = true },
                            modifier = Modifier.focusRequester(pinFocus),
                        )
                    }
                    item(key = "backup_export") {
                        TvListRow(
                            title = "Export Settings Backup",
                            leadingIcon = Icons.Rounded.Backup,
                            onFocused = { blurb = "Export equalizer curves, display zoom, lyrics tuning, and pinned playlists to a JSON file (tokens excluded)." },
                            onClick = { exportLauncher.launch(ReveraBackup.suggestedFileName()) },
                        )
                    }
                    item(key = "backup_import") {
                        TvListRow(
                            title = "Restore Settings Backup",
                            leadingIcon = Icons.Rounded.Restore,
                            onFocused = { blurb = "Import a Revera JSON backup file from storage." },
                            onClick = { importLauncher.launch(arrayOf("application/json", "text/*")) },
                        )
                    }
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

        if (showZoomDialog) {
            TvUiScaleDialog(
                currentScale = display.uiScale,
                onDismiss = {
                    showZoomDialog = false
                    runCatching { zoomFocus.requestFocus() }
                },
            )
        }

        if (showEqDialog) {
            TvEqualizerDialog(
                onDismiss = {
                    showEqDialog = false
                    runCatching { eqFocus.requestFocus() }
                },
            )
        }

        if (showHiddenSongsDialog) {
            TvHiddenSongsDialog(
                onDismiss = {
                    showHiddenSongsDialog = false
                    runCatching { hiddenFocus.requestFocus() }
                },
            )
        }

        if (tuneLyrics) {
            TvLyricsTuneDialog {
                tuneLyrics = false
                runCatching { syncFocus.requestFocus() }
            }
        }

        if (showScrobbleDialog) {
            TvScrobbleSetupDialog {
                showScrobbleDialog = false
                runCatching { scrobbleFocus.requestFocus() }
            }
        }

        if (showDiscordDialog) {
            TvDiscordSetupDialog {
                showDiscordDialog = false
                runCatching { discordFocus.requestFocus() }
            }
        }

        if (showSignalPathDialog) {
            com.music.spotui.ui.components.AudioPipelineDialog(
                onDismiss = { showSignalPathDialog = false },
            )
        }

        if (showListenTogetherSheet) {
            com.music.spotui.ui.components.ListenTogetherSheet(
                onDismiss = { showListenTogetherSheet = false },
            )
        }

        if (showProxySheet) {
            com.music.spotui.ui.components.NetworkProxySheet(
                onDismiss = { showProxySheet = false },
            )
        }

        if (showWebDavSheet) {
            com.music.spotui.ui.components.WebDavCloudSheet(
                onDismiss = { showWebDavSheet = false },
            )
        }

        if (showPinDialog) {
            TvPinDialog(
                expectedPin = null,
                title = if (display.profilePin.length == 4) "Change 4-Digit PIN" else "Set 4-Digit Profile PIN",
                subtitle = "Enter 4 digits using your remote",
                allowRemove = display.profilePin.length == 4,
                onSuccess = { newPin ->
                    TvDisplayPrefs.setProfilePin(context, newPin)
                    showPinDialog = false
                    runCatching { pinFocus.requestFocus() }
                },
                onRemovePin = {
                    TvDisplayPrefs.setProfilePin(context, "")
                    showPinDialog = false
                    runCatching { pinFocus.requestFocus() }
                },
                onDismiss = {
                    showPinDialog = false
                    runCatching { pinFocus.requestFocus() }
                },
            )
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

@Composable
private fun TvHiddenSongsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val songs = HiddenSongs.songs
    val firstRowFocus = remember { FocusRequester() }
    val closeFocus = remember { FocusRequester() }

    LaunchedEffect(songs.size) {
        kotlinx.coroutines.delay(45)
        if (songs.isNotEmpty()) {
            runCatching { firstRowFocus.requestFocus() }
        } else {
            runCatching { closeFocus.requestFocus() }
        }
    }

    TvOverlayDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.hidden_songs_title),
        message = stringResource(R.string.hidden_songs_detail),
        width = 500.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (songs.isEmpty()) {
                Text(
                    text = stringResource(R.string.hidden_songs_empty),
                    style = TvType.Callout,
                    color = TvGlass.TextSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                )
            } else {
                songs.forEachIndexed { index, item ->
                    TvListRow(
                        title = item.title.ifBlank { item.id },
                        subtitle = item.singer.ifBlank { null },
                        trailingIcon = Icons.Rounded.Restore,
                        onClick = { HiddenSongs.show(context, item.id) },
                        modifier = if (index == 0) Modifier.focusRequester(firstRowFocus) else Modifier,
                    )
                }
            }
            TvDialogButton(
                text = "Done",
                onClick = onDismiss,
                modifier = Modifier.focusRequester(closeFocus),
            )
        }
    }
}

