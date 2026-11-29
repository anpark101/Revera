/*
 * Adapted from Apple Music TV (https://github.com/JObersi10/apple-music-tv), GPL-3.0,
 * android/app/src/main/java/com/applemusicktv/ui/screens/NowPlayingScreen.kt at 7e5c594, and
 * BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/player/PlayerLyrics.kt at edc1e6f.
 * Modified for Myspoti / Revera, 2026-11.
 *
 * Changes: Revera's player state and actions (rememberImmersivePlayer), BitChord's mesh backdrop
 * and swept lyrics panel in both a wide two-column split stage and an expandable full-screen
 * BitChord lyric stage, with live TV remote controls for lyrics text size (85%–200%) and audio
 * latency sync offset.
 */
// Parts adapted from Android's Jetcaster sample (https://github.com/android/compose-samples), Copyright 2024 The Android Open Source Project, Apache License 2.0.
// Parts adapted from Android's JetStream sample (https://github.com/android/tv-samples), Copyright 2023 Google LLC, Apache License 2.0.
package com.music.spotui.ui.tv

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.rounded.CloseFullscreen
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.compose.rememberNavController
import app.myspoti.engine.R
import com.music.spotui.ui.components.ArtistChooser
import com.music.spotui.ui.components.rememberLyricsAppearance
import com.music.spotui.ui.components.rememberLyricsOffsetMs
import com.music.spotui.ui.components.setLyricsOffsetMs
import com.music.spotui.ui.components.stepLyricsOffsetMs
import com.music.spotui.ui.components.stepTvLyricsTextPercent
import com.music.spotui.ui.immersive.lyrics.ImmersiveLyricsPanel
import com.music.spotui.ui.immersive.lyrics.ImmersiveQueuePanel
import com.music.spotui.ui.immersive.player.ImmersivePlayerActions
import com.music.spotui.ui.immersive.player.ImmersivePlayerState
import com.music.spotui.ui.immersive.player.ImmersiveRepeat
import com.music.spotui.ui.immersive.player.rememberImmersivePlayer
import com.music.spotui.ui.look.MeshGradientBackground
import com.music.spotui.ui.look.rememberArtworkColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** The controls hide after this long without the remote; the cover, title and lyrics stay. */
private const val CHROME_HIDE_MS = 8_000L

/**
 * The full-screen TV player: BitChord's artwork mesh backdrop, split album/transport stage + wide
 * BitChord swept-lyrics stage, expandable into a full-screen BitChord lyric view, with remote
 * controls for lyric size and sync offset.
 */
@Composable
internal fun TvNowPlaying(onArtist: (id: String, name: String) -> Unit, onBlackout: () -> Unit = {}) {
    val bridge = rememberImmersivePlayer(rememberNavController())
    val state = bridge.state
    var devices by remember { mutableStateOf(false) }
    if (devices) TvDevicesDialog { devices = false }
    val scope = rememberCoroutineScope()
    TvPlayerScreen(
        state, bridge.actions, rememberArtworkColors(state.coverUrl.ifBlank { null }),
        onArtist = {
            scope.launch {
                val a = ArtistChooser.artistsOf(state.trackId, state.artist).firstOrNull { it.uri.isNotBlank() } ?: return@launch
                val id = if (a.uri.startsWith("spotify:")) a.uri.substringAfterLast(':') else a.uri
                onArtist(id, a.name)
            }
        },
        onDevices = { devices = true },
        onBlackout = onBlackout,
    ) { queue, modifier ->
        if (queue) {
            ImmersiveQueuePanel(modifier, PaddingValues(vertical = 8.dp))
        } else {
            // Upper-third focal top inset so the active BitChord swept line sits in the TV sweet spot
            // with the outgoing line softly visible above and upcoming lines readable below.
            ImmersiveLyricsPanel(modifier, PaddingValues(top = 64.dp, bottom = 36.dp))
        }
    }
}

/** The player drawn from plain state; [panel] draws the lyrics, or the queue when its flag is set. */
@Composable
internal fun TvPlayerScreen(
    state: ImmersivePlayerState,
    actions: ImmersivePlayerActions,
    palette: com.music.spotui.ui.look.MeshPalette,
    onArtist: () -> Unit,
    onDevices: () -> Unit,
    onBlackout: () -> Unit = {},
    panel: @Composable (queue: Boolean, Modifier) -> Unit,
) {
    val context = LocalContext.current
    var chromeVisible by remember { mutableStateOf(true) }
    var lastNavMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(chromeVisible, lastNavMs, state.playing) {
        if (!chromeVisible || !state.playing) return@LaunchedEffect
        while (isActive) {
            delay(500)
            if (System.currentTimeMillis() - lastNavMs > CHROME_HIDE_MS) { chromeVisible = false; break }
        }
    }
    val idle by animateFloatAsState(
        if (chromeVisible) 0f else 1f,
        if (chromeVisible) tween(240, easing = FastOutSlowInEasing) else tween(1600, easing = FastOutSlowInEasing),
        label = "idle",
    )
    val chromeAlpha = 1f - idle
    var queue by remember { mutableStateOf(false) }
    var lyricsFullscreen by remember { mutableStateOf(false) }
    BackHandler(enabled = lyricsFullscreen) { lyricsFullscreen = false }

    val appearance = rememberLyricsAppearance()
    val offsetMs = rememberLyricsOffsetMs()
    val weakTv = remember(context) { runCatching { TvCaps.probe(context).weak }.getOrDefault(true) }

    Box(
        Modifier.fillMaxSize().background(TvBg).onPreviewKeyEvent { e ->
            if (e.type == KeyEventType.KeyDown) {
                lastNavMs = System.currentTimeMillis()
                if (!chromeVisible) { chromeVisible = true; return@onPreviewKeyEvent true }
            }
            false
        },
    ) {
        // Radial gradients already draw soft colour orbs; skip 5K RenderEffect blur on weak TVs so lyrics hold 60 fps.
        MeshGradientBackground(
            palette,
            Modifier.fillMaxSize(),
            trackKey = state.title,
            blurRadius = if (weakTv) 0.dp else 36.dp,
        )
        // BitChord velvety contrast scrim: rich colour glow with crisp white lyric legibility.
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color(0x38000000), 0.42f to Color(0x60000000), 1f to Color(0xAD000000))))
        Box(Modifier.fillMaxSize().drawWithCache {
            val scrim = Brush.radialGradient(listOf(Color.Black, Color.Transparent), center = Offset(0f, size.height), radius = size.width * 1.5f)
            onDrawBehind { drawRect(scrim, blendMode = BlendMode.Multiply) }
        })

        if (state.title.isBlank()) {
            Text(stringResource(R.string.immersive_shell_now_playing), color = Color(0xFF888888), fontSize = 20.sp, modifier = Modifier.align(Alignment.Center))
            return@Box
        }

        val sleepEndsAt by com.music.spotui.di.SongPlayer.sleepEndsAt
        Row(
            Modifier.align(Alignment.TopEnd).padding(end = 32.dp, top = 16.dp).graphicsLayer { alpha = chromeAlpha },
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (sleepEndsAt != null) {
                Text(
                    tvSleepLabel(sleepEndsAt),
                    style = TextStyle(fontSize = 14.sp, color = TvAccent, fontWeight = FontWeight.SemiBold, shadow = Shadow(Color.Black.copy(alpha = 0.8f), blurRadius = 8f)),
                )
            }
            TvClock(Modifier)
        }

        if (lyricsFullscreen && !queue) {
            // BitChord Fullscreen Lyric Stage: compact glass header + wide full-screen swept lyrics.
            Column(
                Modifier.fillMaxSize().padding(horizontal = 64.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    Modifier.fillMaxWidth().widthIn(max = 880.dp).graphicsLayer { alpha = 0.35f + 0.65f * chromeAlpha },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    TvCover(state.coverUrl, Modifier.size(52.dp).shadow(12.dp, RoundedCornerShape(10.dp)), RoundedCornerShape(10.dp), seed = state.title)
                    Column(Modifier.weight(1f)) {
                        Text(state.title, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(state.artist, color = Color.White.copy(alpha = 0.72f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Row(
                        Modifier.graphicsLayer { alpha = chromeAlpha },
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TvIconButton(
                            if (state.playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                            stringResource(if (state.playing) R.string.immersive_player_pause else R.string.immersive_player_play),
                            size = 40.dp, tint = Color.Black, base = Color.White, onClick = actions.playPause,
                        )
                        TvLyricsSizeControls(
                            percent = appearance.percent,
                            onSmaller = { stepTvLyricsTextPercent(context, -1) },
                            onLarger = { stepTvLyricsTextPercent(context, +1) },
                        )
                        TvLyricsSyncPill(
                            offsetMs = offsetMs,
                            onStep = { delta -> stepLyricsOffsetMs(context, delta) },
                            onReset = { if (offsetMs != 0L) setLyricsOffsetMs(context, 0L) else stepLyricsOffsetMs(context, -100L) },
                        )
                        TvIconButton(
                            Icons.Rounded.CloseFullscreen,
                            stringResource(R.string.tv_lyrics_exit_fullscreen),
                            size = 40.dp, tint = TvAccent,
                        ) { lyricsFullscreen = false }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Box(Modifier.weight(1f).fillMaxWidth().widthIn(max = 880.dp)) {
                    panel(false, Modifier.fillMaxSize())
                }
            }
        } else {
            // BitChord Split Stage: balanced left cover/transport column + wide right BitChord lyric stage.
            Row(
                Modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(32.dp),
            ) {
                Column(
                    Modifier.width(304.dp).fillMaxHeight().graphicsLayer {
                        val s = 1f + 0.03f * idle
                        scaleX = s; scaleY = s
                        translationY = idle * 60f
                    },
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Crossfade(state.coverUrl, animationSpec = tween(800), label = "cover") { url ->
                        TvCover(url, Modifier.size(228.dp).shadow(32.dp, RoundedCornerShape(18.dp)), RoundedCornerShape(18.dp), seed = state.title)
                    }
                    Spacer(Modifier.height(14.dp))
                    TvMarquee(state.title, 24.sp, FontWeight.Bold, Color.White)
                    Box(Modifier.fillMaxWidth().tvPill(RoundedCornerShape(8.dp), focusedFill = Color(0x1FFFFFFF), focusedScale = 1f, onClick = onArtist)) {
                        TvMarquee(state.artist, 17.sp, FontWeight.Medium, TvAccent)
                    }
                    state.deviceName?.let { Text(it, color = TvSubtle, fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(top = 4.dp)) }
                    Spacer(Modifier.height(14.dp))
                    TvTransport(state, actions, Modifier.graphicsLayer { alpha = chromeAlpha })
                    Spacer(Modifier.height(12.dp))
                    TvSeekBar(state, actions, Modifier.graphicsLayer { alpha = chromeAlpha })
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    // Lyrics appearance, sync offset, fullscreen expand, queue & player tools.
                    Row(
                        Modifier.align(Alignment.End).padding(top = 14.dp).graphicsLayer { alpha = chromeAlpha },
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!queue) {
                            TvLyricsSizeControls(
                                percent = appearance.percent,
                                onSmaller = { stepTvLyricsTextPercent(context, -1) },
                                onLarger = { stepTvLyricsTextPercent(context, +1) },
                            )
                            TvLyricsSyncPill(
                                offsetMs = offsetMs,
                                onStep = { delta -> stepLyricsOffsetMs(context, delta) },
                                onReset = { if (offsetMs != 0L) setLyricsOffsetMs(context, 0L) else stepLyricsOffsetMs(context, -100L) },
                            )
                            TvIconButton(
                                Icons.Rounded.OpenInFull,
                                stringResource(R.string.tv_lyrics_fullscreen),
                                size = 36.dp, tint = Color.White.copy(alpha = 0.8f),
                            ) { lyricsFullscreen = true }
                        }
                        TvIconButton(Icons.Default.Lyrics, stringResource(R.string.immersive_player_lyrics), size = 36.dp,
                            tint = if (!queue) TvAccent else Color.White.copy(alpha = 0.6f)) { queue = false }
                        TvIconButton(Icons.AutoMirrored.Filled.QueueMusic, stringResource(R.string.immersive_player_queue), size = 36.dp,
                            tint = if (queue) TvAccent else Color.White.copy(alpha = 0.6f)) { queue = true; lyricsFullscreen = false }
                        TvIconButton(Icons.Default.Devices, stringResource(R.string.listen_on), size = 36.dp,
                            tint = if (state.deviceName != null) TvAccent else Color.White.copy(alpha = 0.6f), onClick = onDevices)
                        TvIconButton(Icons.Default.Bedtime, stringResource(R.string.tv_sleep_timer), size = 36.dp,
                            tint = if (sleepEndsAt != null) TvAccent else Color.White.copy(alpha = 0.6f)) {
                            cycleTvSleepTimer(sleepEndsAt)
                        }
                        TvIconButton(Icons.Default.DarkMode, stringResource(R.string.tv_blackout_screen), size = 36.dp,
                            tint = Color.White.copy(alpha = 0.6f), onClick = onBlackout)
                    }
                    // Lyrics stay visible when controls hide; queue fades with chrome.
                    panel(queue, Modifier.weight(1f).fillMaxWidth().graphicsLayer { alpha = if (queue) chromeAlpha else 1f })
                }
            }
        }
    }
}

/** Compact TV remote controls to decrease or increase BitChord lyrics text size live (85%..200%). */
@Composable
private fun TvLyricsSizeControls(
    percent: Int,
    onSmaller: () -> Unit,
    onLarger: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.10f))
            .padding(horizontal = 4.dp, vertical = 3.dp),
    ) {
        TvLyricsChipButton(
            label = "A−",
            description = stringResource(R.string.tv_lyrics_size_smaller),
            onClick = onSmaller,
        )
        Text(
            "$percent%",
            color = Color.White.copy(alpha = 0.85f),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 3.dp),
        )
        TvLyricsChipButton(
            label = "A+",
            description = stringResource(R.string.tv_lyrics_size_larger),
            onClick = onLarger,
        )
    }
}

@Composable
private fun TvLyricsChipButton(
    label: String,
    description: String,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val bg by animateColorAsState(if (focused) Color.White else Color.White.copy(alpha = 0.14f), tween(120), label = "chipBg")
    val fg = if (focused) Color.Black else Color.White
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .height(30.dp)
            .clip(CircleShape)
            .background(bg)
            .border(if (focused) 2.dp else 0.dp, if (focused) TvAccent else Color.Transparent, CircleShape)
            .onFocusChanged { focused = it.isFocused }
            .semantics { contentDescription = description }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(horizontal = 8.dp),
    ) {
        Text(label, color = fg, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
    }
}

/**
 * TV remote lyrics sync offset pill: when focused, Left / Right nudges sync by ±100 ms for HDMI or
 * Bluetooth audio latency, and OK resets to 0 s (or steps -100 ms when at 0).
 */
@Composable
private fun TvLyricsSyncPill(
    offsetMs: Long,
    onStep: (Long) -> Unit,
    onReset: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val formatted = remember(offsetMs) { formatLyricsOffset(offsetMs) }
    val label = stringResource(R.string.tv_lyrics_sync_label, formatted)
    val bg by animateColorAsState(
        when {
            focused -> Color.White
            offsetMs != 0L -> TvAccent.copy(alpha = 0.28f)
            else -> Color.White.copy(alpha = 0.12f)
        },
        tween(120), label = "syncBg",
    )
    val fg = when {
        focused -> Color.Black
        offsetMs != 0L -> TvAccent
        else -> Color.White.copy(alpha = 0.85f)
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .height(38.dp)
            .clip(CircleShape)
            .background(bg)
            .border(if (focused) 2.dp else 0.dp, if (focused) TvAccent else Color.Transparent, CircleShape)
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (e.key) {
                    Key.DirectionLeft -> { onStep(-100L); true }
                    Key.DirectionRight -> { onStep(+100L); true }
                    else -> false
                }
            }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onReset)
            .padding(horizontal = 9.dp),
    ) {
        Text(label, color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
    }
}

internal fun formatLyricsOffset(offsetMs: Long): String {
    if (offsetMs == 0L) return "0.0s"
    val sec = offsetMs / 1000.0
    return String.format(Locale.US, "%+.1fs", sec)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TvMarquee(text: String, size: androidx.compose.ui.unit.TextUnit, weight: FontWeight, color: Color) {
    Text(text, color = color, fontSize = size, fontWeight = weight, maxLines = 1, modifier = Modifier.fillMaxWidth().basicMarquee(),
        style = TextStyle(textAlign = androidx.compose.ui.text.style.TextAlign.Center))
}

/** Shuffle, previous, play/pause, next, repeat and like; play/pause has the focus at first. */
@Composable
private fun TvTransport(state: ImmersivePlayerState, actions: ImmersivePlayerActions, modifier: Modifier) {
    val playFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { delay(80); playFocus.requestFocus() } }
    val dim = Color.White.copy(alpha = 0.6f)
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        TvIconButton(Icons.Default.Shuffle,
            stringResource(if (state.shuffle) R.string.immersive_player_shuffle_on else R.string.immersive_player_shuffle_off),
            size = 42.dp, tint = if (state.shuffle) TvAccent else dim, onClick = actions.toggleShuffle)
        TvIconButton(Icons.Default.SkipPrevious, stringResource(R.string.immersive_player_previous), size = 50.dp, onClick = actions.previous)
        TvIconButton(
            if (state.playing) Icons.Default.Pause else Icons.Default.PlayArrow,
            stringResource(if (state.playing) R.string.immersive_player_pause else R.string.immersive_player_play),
            size = 64.dp, tint = Color.Black, base = Color.White, modifier = Modifier.focusRequester(playFocus), onClick = actions.playPause,
        )
        TvIconButton(Icons.Default.SkipNext, stringResource(R.string.immersive_player_next), size = 50.dp, onClick = actions.next)
        val repeatOn = state.repeatMode != ImmersiveRepeat.OFF
        TvIconButton(
            if (state.repeatMode == ImmersiveRepeat.ONE || state.repeatMode == ImmersiveRepeat.ONCE) Icons.Default.RepeatOne else Icons.Default.Repeat,
            stringResource(when (state.repeatMode) {
                ImmersiveRepeat.ALL -> R.string.immersive_player_repeat_all
                ImmersiveRepeat.ONE -> R.string.immersive_player_repeat_one
                ImmersiveRepeat.ONCE -> R.string.immersive_player_repeat_once
                else -> R.string.immersive_player_repeat_off
            }),
            size = 42.dp, tint = if (repeatOn) TvAccent else dim, onClick = actions.cycleRepeat,
        )
        if (!state.isEpisode) TvIconButton(
            if (state.liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
            stringResource(if (state.liked) R.string.immersive_player_unlike else R.string.immersive_player_like),
            size = 42.dp, tint = if (state.liked) TvAccent else dim, onClick = actions.toggleLike,
        )
    }
}

/**
 * The seek bar and its times, as Jetcaster TV's Seekbar: a line and a knob, the knob ringed when
 * the bar has the focus. Focused, ← and → move the knob by 10 s and OK seeks there; the playhead is
 * read every frame here only, not by the whole screen.
 */
@Composable
private fun TvSeekBar(state: ImmersivePlayerState, actions: ImmersivePlayerActions, modifier: Modifier) {
    var positionMs by remember { mutableLongStateOf(state.positionMs()) }
    LaunchedEffect(state.positionMs) { while (isActive) withFrameMillis { positionMs = state.positionMs() } }
    val duration = state.durationMs.coerceAtLeast(1L)
    var focused by remember { mutableStateOf(false) }
    val f by animateFloatAsState(if (focused) 1f else 0f, tween(150), label = "seekFocus")
    var scrubMs by remember(state.title) { mutableLongStateOf(positionMs) }
    val progress = (positionMs.toFloat() / duration).coerceIn(0f, 1f)
    val scrub = (scrubMs.toFloat() / duration).coerceIn(0f, 1f)
    val shadow = Shadow(Color.Black.copy(alpha = 0.8f), blurRadius = 8f)
    Column(modifier.fillMaxWidth()) {
        Box(
            Modifier.fillMaxWidth().height(22.dp)
                .onFocusChanged { if (it.isFocused && !focused) scrubMs = positionMs; focused = it.isFocused }
                .onKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when (e.key) {
                        Key.DirectionLeft -> { scrubMs = (scrubMs - 10_000).coerceAtLeast(0); true }
                        Key.DirectionRight -> { scrubMs = (scrubMs + 10_000).coerceAtMost(duration); true }
                        else -> false
                    }
                }
                .focusable()
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { actions.seekTo(scrubMs); positionMs = scrubMs }
                .drawBehind {
                    val y = size.height / 2
                    val stroke = (4f + 2f * f).dp.toPx()
                    val knob = (5f + 2f * f).dp.toPx()
                    drawLine(Color(0x44FFFFFF), Offset(0f, y), Offset(size.width, y), stroke, StrokeCap.Round)
                    drawLine(Color.White, Offset(0f, y), Offset(size.width * progress, y), stroke, StrokeCap.Round)
                    if (f > 0f) drawLine(TvAccent.copy(alpha = 0.6f * f), Offset(0f, y), Offset(size.width * scrub, y), stroke, StrokeCap.Round)
                    val at = Offset(size.width * (if (focused) scrub else progress), y)
                    if (f > 0f) drawCircle(Color.White.copy(alpha = 0.6f * f), knob * 1.6f, at)
                    drawCircle(Color.White, knob, at)
                },
        )
        Row(Modifier.fillMaxWidth().padding(top = 2.dp), Arrangement.SpaceBetween) {
            Text(formatMs(if (focused) scrubMs else positionMs), style = TextStyle(fontSize = 13.sp, color = if (focused) Color.White else Color(0xFFAAAAAA), shadow = shadow))
            Text(formatMs(state.durationMs), style = TextStyle(fontSize = 13.sp, color = Color(0xFFAAAAAA), shadow = shadow))
        }
    }
}

/** The time of day, top right, in the TV's own format. */
@Composable
private fun TvClock(modifier: Modifier) {
    var text by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        val fmt = DateFormat.getTimeInstance(DateFormat.SHORT)
        while (isActive) { text = fmt.format(Date()); delay(1_000) }
    }
    Text(text, modifier, style = TextStyle(fontSize = 17.sp, color = Color(0xCCFFFFFF), shadow = Shadow(Color.Black.copy(alpha = 0.8f), blurRadius = 8f)))
}
