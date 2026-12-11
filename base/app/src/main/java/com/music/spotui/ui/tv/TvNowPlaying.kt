/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * tv/src/main/java/com/music/bitchord/ui/tv/player/TvNowPlayingScreen.kt and TvNowPlayingParts.kt.
 * Modified for Revera, 2026-11.
 */
package com.music.spotui.ui.tv

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import com.music.spotui.data.preferences.BitChordPlayerPrefs
import com.music.spotui.data.preferences.EqualizerPref
import com.music.spotui.di.NerdStats
import com.music.spotui.ui.look.PreBlurredArtworkBackdrop
import com.music.spotui.ui.screens.eqPresetLabel
import kotlin.math.roundToInt
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.navigation.compose.rememberNavController
import app.myspoti.engine.R
import com.music.spotui.data.preferences.AutoplayPref
import com.music.spotui.data.preferences.TvLyricsOptimizedPref
import com.music.spotui.di.LocalPlayer
import com.music.spotui.di.SongPlayer
import com.music.spotui.extensions.ExtensionAudio
import com.music.spotui.ui.components.ArtistChooser
import com.music.spotui.ui.components.LYRICS_SIZE_PRESETS
import com.music.spotui.ui.components.LyricsAppearancePrefs
import com.music.spotui.ui.components.formatLyricsOffsetMs
import com.music.spotui.ui.components.playingSourceLabel
import com.music.spotui.ui.components.rememberLyricsAppearance
import com.music.spotui.ui.immersive.lyrics.ImmersiveLyricsPanel
import com.music.spotui.ui.immersive.lyrics.ImmersiveQueuePanel
import com.music.spotui.ui.immersive.player.ImmersivePlayerActions
import com.music.spotui.ui.immersive.player.ImmersivePlayerState
import com.music.spotui.ui.immersive.player.ImmersiveRepeat
import com.music.spotui.ui.immersive.player.rememberImmersivePlayer
import com.music.spotui.ui.look.MeshGradientBackground
import com.music.spotui.ui.look.MeshPalette
import com.music.spotui.ui.look.rememberArtworkColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private const val TRANSPORT_IDLE_MS = 5_000L
private const val SCRUB_STEP_MS = 10_000L
private const val SCRUB_COMMIT_MS = 650L

private val CoverShape = RoundedCornerShape(11.dp)
private val StageStartInset = 51.dp
private val StageEndInset = 38.dp

private val TransportScrim = Brush.verticalGradient(
    0.0f to Color.Transparent,
    0.34f to Color.Black.copy(alpha = 0.54f),
    1.0f to Color.Black.copy(alpha = 0.88f),
)

private fun readTvLyricsOptimized(context: Context): Boolean =
    runCatching { TvLyricsOptimizedPref.on }
        .getOrElse { context.getSharedPreferences("settings_prefs", Context.MODE_PRIVATE).getBoolean("tv_lyrics_optimized", true) }

private fun setTvLyricsOptimized(context: Context, on: Boolean) {
    runCatching { TvLyricsOptimizedPref.set(context, on) }
        .onFailure { context.getSharedPreferences("settings_prefs", Context.MODE_PRIVATE).edit().putBoolean("tv_lyrics_optimized", on).apply() }
}

/**
 * BitChord's 10-foot TV Now Playing screen adapted for Revera: full-bleed mesh artwork backdrop,
 * animated album sleeve that glides from center to left when synced lyrics open, auto-hiding
 * bottom glass transport bar with lossless stream badge, frame-smooth D-pad scrubber, expandable
 * Up Next shelf, flash transport glyph, and D-pad-friendly Lyrics Appearance & Sync tuning.
 */
@Composable
internal fun TvNowPlaying(onArtist: (id: String, name: String) -> Unit, onBlackout: () -> Unit = {}) {
    val context = LocalContext.current
    val bridge = rememberImmersivePlayer(rememberNavController())
    val state = bridge.state
    var devices by remember { mutableStateOf(false) }
    var tuneLyrics by remember { mutableStateOf(false) }
    val tvOptimized = readTvLyricsOptimized(context)
    val scope = rememberCoroutineScope()

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .focusProperties { canFocus = !devices },
        ) {
            TvPlayerScreen(
                state = state,
                actions = bridge.actions,
                palette = rememberArtworkColors(state.coverUrl.ifBlank { null }),
                onArtist = {
                    scope.launch {
                        val a = ArtistChooser.artistsOf(state.trackId, state.artist).firstOrNull { it.uri.isNotBlank() } ?: return@launch
                        val id = if (a.uri.startsWith("spotify:")) a.uri.substringAfterLast(':') else a.uri
                        onArtist(id, a.name)
                    }
                },
                onDevices = { devices = true },
                onBlackout = onBlackout,
                showLyricsTuneExternal = tuneLyrics,
                onShowLyricsTuneChange = { tuneLyrics = it },
                tvOptimized = tvOptimized,
            ) { queue, modifier ->
                if (queue) {
                    ImmersiveQueuePanel(modifier, PaddingValues(vertical = 8.dp))
                } else {
                    ImmersiveLyricsPanel(
                        modifier = modifier,
                        contentPadding = PaddingValues(vertical = 8.dp),
                        centerFocus = true,
                        tvInteractive = true,
                        tvOptimized = tvOptimized,
                        onAppearance = { tuneLyrics = true },
                    )
                }
            }
        }
        if (devices) {
            TvDevicesDialog { devices = false }
        }
    }
}

/** The TV Now Playing stage drawn from plain state; [panel] renders synced lyrics or the full queue. */
@Composable
internal fun TvPlayerScreen(
    state: ImmersivePlayerState,
    actions: ImmersivePlayerActions,
    palette: MeshPalette,
    onArtist: () -> Unit,
    onDevices: () -> Unit,
    onBlackout: () -> Unit = {},
    showLyricsTuneExternal: Boolean = false,
    onShowLyricsTuneChange: ((Boolean) -> Unit)? = null,
    tvOptimized: Boolean = true,
    panel: @Composable (queue: Boolean, Modifier) -> Unit,
) {
    val context = LocalContext.current
    var internalLyricsTune by remember { mutableStateOf(false) }
    val lyricsTuneOpen = if (onShowLyricsTuneChange != null) showLyricsTuneExternal else internalLyricsTune
    val setLyricsTuneOpen: (Boolean) -> Unit = { open ->
        if (onShowLyricsTuneChange != null) onShowLyricsTuneChange(open) else internalLyricsTune = open
    }
    var showMore by remember { mutableStateOf(false) }
    var showEqDialog by remember { mutableStateOf(false) }
    var showZoomDialog by remember { mutableStateOf(false) }
    var showLyrics by remember { mutableStateOf(true) }
    var showUpNext by remember { mutableStateOf(false) }
    var showFullQueue by remember { mutableStateOf(false) }
    var scrubActive by remember { mutableStateOf(false) }
    val overlayOpen = lyricsTuneOpen || showMore || showEqDialog || showZoomDialog

    val view = LocalView.current
    DisposableEffect(view, state.playing) {
        val prev = view.keepScreenOn
        view.keepScreenOn = state.playing
        onDispose { view.keepScreenOn = prev }
    }

    val openLyricsTune: () -> Unit = { setLyricsTuneOpen(true) }

    var flashSeq by remember { mutableIntStateOf(0) }
    var flashIconRes by remember { mutableIntStateOf(R.drawable.ic_bc_play) }
    fun triggerFlash(@DrawableRes iconRes: Int) {
        flashIconRes = iconRes
        flashSeq++
    }

    val keepTransportUp = !state.playing || scrubActive || showUpNext || showFullQueue || overlayOpen
    var transportVisible by remember { mutableStateOf(true) }
    var wakeTick by remember { mutableIntStateOf(0) }
    fun wakeTransport() {
        wakeTick++
        transportVisible = true
    }

    LaunchedEffect(keepTransportUp, wakeTick) {
        if (keepTransportUp) {
            transportVisible = true
            return@LaunchedEffect
        }
        delay(TRANSPORT_IDLE_MS)
        transportVisible = false
    }

    BackHandler(enabled = showUpNext || showFullQueue) {
        if (showUpNext) showUpNext = false else showFullQueue = false
    }

    val transportAlpha by animateFloatAsState(
        targetValue = if (transportVisible) 1f else 0f,
        animationSpec = tween(if (transportVisible) 220 else 650, easing = FastOutSlowInEasing),
        label = "tvTransportAlpha",
    )

    val playFocus = remember { FocusRequester() }
    val scrubberFocus = remember { FocusRequester() }
    val lyricsTuneFocus = remember { FocusRequester() }
    val moreFocus = remember { FocusRequester() }
    LaunchedEffect(state.title.isNotBlank()) {
        if (state.title.isNotBlank()) {
            runCatching { delay(80); playFocus.requestFocus() }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TvBg)
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.MediaPlayPause -> {
                        triggerFlash(if (state.playing) R.drawable.ic_bc_pause else R.drawable.ic_bc_play)
                        actions.playPause()
                        true
                    }
                    Key.MediaPlay -> {
                        triggerFlash(R.drawable.ic_bc_play)
                        if (!state.playing) actions.playPause()
                        true
                    }
                    Key.MediaPause -> {
                        triggerFlash(R.drawable.ic_bc_pause)
                        if (state.playing) actions.playPause()
                        true
                    }
                    Key.MediaNext -> {
                        triggerFlash(R.drawable.ic_bc_next)
                        actions.next()
                        true
                    }
                    Key.MediaPrevious -> {
                        triggerFlash(R.drawable.ic_bc_previous)
                        actions.previous()
                        true
                    }
                    else -> {
                        if (!transportVisible) {
                            when (e.key) {
                                Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                                    triggerFlash(if (state.playing) R.drawable.ic_bc_pause else R.drawable.ic_bc_play)
                                    actions.playPause()
                                    true
                                }
                                Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight -> {
                                    wakeTransport()
                                    runCatching { playFocus.requestFocus() }
                                    true
                                }
                                else -> false
                            }
                        } else {
                            wakeTick++
                            false
                        }
                    }
                }
            },
    ) {
        // ── BitChord TvPlayerBackground (Zero-RenderEffect Pre-Blurred Artwork Cache) ──
        val displayState = rememberTvDisplayState()
        val isPureBlack = displayState.playerBackdrop == TvPlayerBackdropStyle.OLED || LocalTvColors.current === TvOledPalette
        if (isPureBlack) {
            Box(Modifier.fillMaxSize().background(Color.Black))
        } else if (state.coverUrl.isNotBlank()) {
            PreBlurredArtworkBackdrop(
                imageUrl = state.coverUrl,
                fallbackPalette = palette,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            MeshGradientBackground(
                palette = palette,
                modifier = Modifier.fillMaxSize(),
                animated = false,
                blurRadius = 0.dp,
                trackKey = state.title,
            )
        }
        val stagePanelShown = showLyrics || showFullQueue
        val veilAlpha by animateFloatAsState(
            targetValue = when {
                stagePanelShown && tvOptimized -> 0.36f
                stagePanelShown -> 0.26f
                else -> 0.22f
            },
            animationSpec = tween(420),
            label = "tvVeilAlpha",
        )
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = veilAlpha)))
        if (stagePanelShown) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            0.0f to Color.Transparent,
                            0.38f to Color.Black.copy(alpha = if (tvOptimized) 0.20f else 0.10f),
                            1.0f to Color.Black.copy(alpha = if (tvOptimized) 0.48f else 0.28f),
                        ),
                    ),
            )
        }

        if (state.title.isBlank()) {
            Text(
                text = stringResource(R.string.immersive_shell_now_playing),
                style = TvType.Title,
                color = TvGlass.Secondary,
                modifier = Modifier.align(Alignment.Center),
            )
            return@Box
        }

        // Top-left Stats for Nerds HUD (BitChord NerdStats)
        val mobileNerdStats = runCatching { BitChordPlayerPrefs.showNerdStats }.getOrDefault(false)
        if (displayState.showNerdStats || mobileNerdStats) {
            val snap by NerdStats.current
            Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = StageStartInset, top = 16.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.62f))
                    .border(1.dp, TvGlass.Hairline, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Text(
                    text = snap.compactLine(),
                    style = TvType.Caption.copy(fontWeight = FontWeight.W600),
                    color = Color.White,
                )
            }
        }

        // Top-right subtle status row (sleep timer & clock, fading with transport)
        val sleepEndsAt by SongPlayer.sleepEndsAt
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = StageEndInset, top = 18.dp)
                .graphicsLayer { alpha = transportAlpha },
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (sleepEndsAt != null) {
                Text(
                    text = tvSleepLabel(sleepEndsAt),
                    style = TvType.Callout.copy(
                        color = TvAccent,
                        fontWeight = FontWeight.SemiBold,
                        shadow = TvType.overImage,
                    ),
                )
            }
            TvClock(Modifier)
        }

        // ── BitChord TvNowPlayingStage ─────────────────────────────────────────────────
        Box(Modifier.fillMaxSize().focusProperties { canFocus = !overlayOpen }) {
            TvNowPlayingStage(
                state = state,
                showPanel = stagePanelShown,
                showQueue = showFullQueue,
                transportAlpha = transportAlpha,
                panel = panel,
            )

            // ── BitChord TvTransport + TvScrubber + TvUpNext ───────────────────────────
            TvBottomTransport(
                state = state,
                actions = actions,
                transportVisible = transportVisible,
                transportAlpha = transportAlpha,
                showLyrics = showLyrics && !showFullQueue,
                showUpNext = showUpNext,
                showFullQueue = showFullQueue,
                playFocus = playFocus,
                scrubberFocus = scrubberFocus,
                lyricsTuneFocus = lyricsTuneFocus,
                moreFocus = moreFocus,
                onScrubActiveChange = { scrubActive = it },
                onToggleLyrics = {
                    if (showFullQueue) {
                        showFullQueue = false
                        showLyrics = true
                    } else {
                        showLyrics = !showLyrics
                    }
                },
                onOpenLyricsTune = openLyricsTune,
                onToggleUpNext = { showUpNext = !showUpNext },
                onToggleFullQueue = {
                    showUpNext = false
                    showFullQueue = !showFullQueue
                },
                onOpenDevices = onDevices,
                onOpenMore = { showMore = true },
                context = context,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }

        // ── BitChord TvFlashGlyph ──────────────────────────────────────────────────────
        TvFlashGlyph(
            seq = flashSeq,
            iconRes = flashIconRes,
            modifier = Modifier.align(Alignment.Center),
        )

        // ── In-window TV overlays (kept in single Compose window so D-pad/Keyboard focus stays intact)
        if (showMore) {
            TvNowPlayingMoreDialog(
                state = state,
                onArtist = { showMore = false; onArtist() },
                onDevices = { showMore = false; onDevices() },
                onLyricsTune = { showMore = false; openLyricsTune() },
                onOpenEqualizer = { showMore = false; showEqDialog = true },
                onOpenZoom = { showMore = false; showZoomDialog = true },
                onBlackout = { showMore = false; onBlackout() },
                onDismiss = {
                    showMore = false
                    runCatching { moreFocus.requestFocus() }
                },
            )
        }
        if (showEqDialog) {
            TvEqualizerDialog(
                onDismiss = {
                    showEqDialog = false
                    runCatching { moreFocus.requestFocus() }
                },
            )
        }
        if (showZoomDialog) {
            TvUiScaleDialog(
                currentScale = displayState.uiScale,
                onDismiss = {
                    showZoomDialog = false
                    runCatching { moreFocus.requestFocus() }
                },
            )
        }
        if (lyricsTuneOpen) {
            TvLyricsTuneDialog(
                onDismiss = {
                    setLyricsTuneOpen(false)
                    runCatching { lyricsTuneFocus.requestFocus() }
                },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TvNowPlayingStage(
    state: ImmersivePlayerState,
    showPanel: Boolean,
    showQueue: Boolean,
    transportAlpha: Float,
    panel: @Composable (queue: Boolean, Modifier) -> Unit,
) {
    val density = LocalDensity.current
    val splitProgress by animateFloatAsState(
        targetValue = if (showPanel) 1f else 0f,
        animationSpec = tween(420, easing = FastOutSlowInEasing),
        label = "tvStageSplit",
    )
    val liftForTransport by animateFloatAsState(
        targetValue = if (transportAlpha > 0.5f) 1f else 0f,
        animationSpec = tween(380, easing = FastOutSlowInEasing),
        label = "tvCoverLift",
    )
    val idleCaptionAlpha by animateFloatAsState(
        targetValue = if (transportAlpha < 0.15f) 1f else 0f,
        animationSpec = tween(360, easing = FastOutSlowInEasing),
        label = "tvIdleCaption",
    )

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val maxW = maxWidth
        val maxH = maxHeight
        val soloSize = min(maxH * 0.62f, 320.dp)
        val sideSize = min(maxH * 0.54f, 272.dp)

        val soloX = (maxW - soloSize) / 2f
        val soloY = (maxH - soloSize) * (0.46f - 0.10f * liftForTransport)
        val sideX = StageStartInset
        val sideY = (maxH - sideSize) * (0.48f - 0.09f * liftForTransport)

        val curX = soloX + (sideX - soloX) * splitProgress
        val curY = soloY + (sideY - soloY) * splitProgress
        val curScale = 1f + ((sideSize / soloSize) - 1f) * splitProgress

        // Right-hand lyrics / queue stage with BitChord's soft bottom dissolve while transport shows
        if (splitProgress > 0.01f) {
            val panelStart = sideX + sideSize + 44.dp
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = panelStart, end = StageEndInset)
                    .graphicsLayer {
                        alpha = splitProgress * (if (showQueue) transportAlpha.coerceAtLeast(0.85f) else 1f)
                        compositingStrategy = CompositingStrategy.Offscreen
                    }
                    .drawWithContent {
                        drawContent()
                        if (transportAlpha > 0.01f) {
                            val bottomClear = 1f - transportAlpha
                            drawRect(
                                brush = Brush.verticalGradient(
                                    0.0f to Color.Black,
                                    0.56f to Color.Black,
                                    0.78f to Color.Black.copy(alpha = bottomClear),
                                    1.0f to Color.Black.copy(alpha = bottomClear),
                                ),
                                blendMode = BlendMode.DstIn,
                            )
                        }
                    },
            ) {
                panel(showQueue, Modifier.fillMaxSize())
            }
        }

        // Animated rounded album sleeve
        Box(
            modifier = Modifier
                .size(soloSize)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    translationX = with(density) { curX.toPx() }
                    translationY = with(density) { curY.toPx() }
                    scaleX = curScale
                    scaleY = curScale
                },
        ) {
            Crossfade(state.coverUrl, animationSpec = tween(650), label = "tvSleeve") { url ->
                TvCover(
                    url = url,
                    modifier = Modifier
                        .fillMaxSize()
                        .shadow(29.dp, CoverShape),
                    shape = CoverShape,
                    seed = state.title,
                )
            }
        }

        // BitChord's quiet under-sleeve caption when transport hides so the viewer always knows the song
        if (idleCaptionAlpha > 0.01f) {
            val shownCoverSize = soloSize * curScale
            val captionTop = (curY + shownCoverSize + 14.dp).coerceAtMost(maxH - 64.dp)
            Column(
                modifier = Modifier
                    .width(shownCoverSize + 36.dp)
                    .graphicsLayer {
                        translationX = with(density) { (curX - 18.dp).toPx() }
                        translationY = with(density) { captionTop.toPx() }
                        alpha = idleCaptionAlpha
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = state.title,
                    style = TvType.Headline.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, shadow = TvType.overImage),
                    color = Color.White.copy(alpha = 0.92f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().basicMarquee(),
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = state.artist,
                    style = TvType.Callout.copy(shadow = TvType.overImage),
                    color = TvGlass.Secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TvBottomTransport(
    state: ImmersivePlayerState,
    actions: ImmersivePlayerActions,
    transportVisible: Boolean,
    transportAlpha: Float,
    showLyrics: Boolean,
    showUpNext: Boolean,
    showFullQueue: Boolean,
    playFocus: FocusRequester,
    scrubberFocus: FocusRequester,
    lyricsTuneFocus: FocusRequester,
    moreFocus: FocusRequester,
    onScrubActiveChange: (Boolean) -> Unit,
    onToggleLyrics: () -> Unit,
    onOpenLyricsTune: () -> Unit,
    onToggleUpNext: () -> Unit,
    onToggleFullQueue: () -> Unit,
    onOpenDevices: () -> Unit,
    onOpenMore: () -> Unit,
    context: Context,
    modifier: Modifier = Modifier,
) {
    val appearance = rememberLyricsAppearance()
    val lyricsTuned = appearance.percent != 100 || appearance.offsetMs != 0 || appearance.argb != 0
    val upNextFirstFocus = remember { FocusRequester() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = transportAlpha
                translationY = (1f - transportAlpha) * 24f
            }
            .background(TransportScrim)
            .padding(top = 36.dp, bottom = 24.dp),
    ) {
        // Top row of transport: track credits + lossless pill on left, BitChord round glass platters on right
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = StageStartInset, end = StageEndInset),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = state.title,
                    style = TvType.Title.copy(
                        fontSize = 20.sp,
                        lineHeight = 25.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.25).sp,
                        shadow = TvType.overImage,
                    ),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().basicMarquee(),
                )
                val creditLine = buildString {
                    append(state.artist)
                    if (state.album.isNotBlank() && !state.album.equals(state.title, ignoreCase = true)) {
                        append(" — ")
                        append(state.album)
                    }
                    if (!state.deviceName.isNullOrBlank()) {
                        append(" · ")
                        append(state.deviceName)
                    }
                }
                if (creditLine.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = creditLine,
                        style = TvType.Body.copy(fontSize = 14.sp, shadow = TvType.overImage),
                        color = TvGlass.Secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TvQualityLine(state = state, modifier = Modifier.padding(top = 5.dp))
            }

            if (transportVisible) {
                val downToScrubber = Modifier.focusProperties { down = scrubberFocus }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvTransportPlatter(
                        painter = painterResource(if (state.playing) R.drawable.ic_bc_pause else R.drawable.ic_bc_play),
                        label = stringResource(if (state.playing) R.string.immersive_player_pause else R.string.immersive_player_play),
                        selected = false,
                        prominent = true,
                        modifier = downToScrubber.focusRequester(playFocus),
                        onClick = actions.playPause,
                    )
                    if (!state.isEpisode) {
                        TvTransportPlatter(
                            painter = rememberVectorPainter(if (state.liked) Icons.Rounded.Star else Icons.Rounded.StarOutline),
                            label = stringResource(if (state.liked) R.string.immersive_player_unlike else R.string.immersive_player_like),
                            selected = state.liked,
                            activeTint = TvAccent,
                            modifier = downToScrubber,
                            onClick = actions.toggleLike,
                        )
                    }
                    TvTransportPlatter(
                        painter = rememberVectorPainter(Icons.Rounded.FormatQuote),
                        label = stringResource(R.string.immersive_player_lyrics),
                        selected = showLyrics,
                        modifier = downToScrubber,
                        onClick = onToggleLyrics,
                    )
                    TvTransportPlatter(
                        painter = rememberVectorPainter(Icons.Rounded.FormatSize),
                        label = stringResource(R.string.lyrics_appearance_title),
                        selected = lyricsTuned,
                        activeTint = if (lyricsTuned) TvAccent else Color.White,
                        modifier = downToScrubber.focusRequester(lyricsTuneFocus),
                        onClick = onOpenLyricsTune,
                    )
                    TvTransportPlatter(
                        painter = rememberVectorPainter(Icons.AutoMirrored.Rounded.QueueMusic),
                        label = stringResource(R.string.immersive_player_queue),
                        selected = showUpNext || showFullQueue,
                        modifier = downToScrubber,
                        onClick = onToggleUpNext,
                    )
                    TvTransportPlatter(
                        painter = rememberVectorPainter(Icons.Rounded.Devices),
                        label = stringResource(R.string.listen_on),
                        selected = state.deviceName != null,
                        activeTint = if (state.deviceName != null) TvAccent else Color.White,
                        modifier = downToScrubber,
                        onClick = onOpenDevices,
                    )
                    TvTransportPlatter(
                        painter = rememberVectorPainter(Icons.Rounded.MoreHoriz),
                        label = "More options",
                        selected = false,
                        modifier = downToScrubber.focusRequester(moreFocus),
                        onClick = onOpenMore,
                    )
                }
            }
        }

        Spacer(Modifier.height(13.dp))

        // BitChord TvScrubber
        TvScrubber(
            state = state,
            actions = actions,
            enabled = transportVisible,
            scrubberFocus = scrubberFocus,
            upFocus = playFocus,
            onOpenUpNext = {
                if (!showUpNext) onToggleUpNext()
                runCatching { upNextFirstFocus.requestFocus() }
            },
            onScrubActiveChange = onScrubActiveChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = StageStartInset, end = StageEndInset),
        )

        // BitChord TvUpNext expandable shelf
        AnimatedVisibility(
            visible = showUpNext && transportVisible,
            enter = fadeIn(tween(220)) + expandVertically(tween(260, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(180)) + shrinkVertically(tween(220, easing = FastOutSlowInEasing)),
        ) {
            TvUpNextShelf(
                state = state,
                actions = actions,
                context = context,
                firstFocus = upNextFirstFocus,
                scrubberFocus = scrubberFocus,
                showFullQueue = showFullQueue,
                onToggleFullQueue = onToggleFullQueue,
            )
        }
    }
}

@Composable
private fun TvQualityLine(state: ImmersivePlayerState, modifier: Modifier = Modifier) {
    if (state.adPlaying) return
    val shown = runCatching { com.music.spotui.data.preferences.PlayerSourceLinePref.shown }.getOrDefault(true)
    if (!shown) return

    val answers = ExtensionAudio.answers.intValue
    val localTrack = runCatching { if (LocalPlayer.active.value) LocalPlayer.current() else null }.getOrNull()
    val stream = remember(localTrack, answers) {
        localTrack?.uri?.takeIf { it.scheme == ExtensionAudio.SCHEME }?.lastPathSegment?.let(ExtensionAudio::streamOf)
    }
    val codec = stream?.codec.orEmpty()
    val mime = stream?.mimeType.orEmpty()
    val isLossless = stream?.manifest != null ||
        codec.contains("flac", ignoreCase = true) ||
        codec.contains("alac", ignoreCase = true) ||
        mime.contains("flac", ignoreCase = true)
    val hasRuntime = remember { runCatching { com.music.spotui.di.Graph.app }.isSuccess }
    val sourceLabel = if (hasRuntime) playingSourceLabel() else ""
    val badgeText = when {
        isLossless -> stringResource(R.string.player_badge_lossless)
        sourceLabel.isNotBlank() -> sourceLabel
        state.contextName.isNotBlank() -> state.contextName
        else -> ""
    }
    if (badgeText.isBlank()) return

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (isLossless) {
            Icon(
                painter = painterResource(R.drawable.ic_bc_lossless),
                contentDescription = null,
                tint = TvGlass.Secondary,
                modifier = Modifier.height(11.dp),
            )
        }
        Text(
            text = badgeText,
            style = TvType.Caption.copy(fontWeight = FontWeight.Medium, letterSpacing = 0.25.sp),
            color = TvGlass.Secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TvTransportPlatter(
    painter: Painter,
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    prominent: Boolean = false,
    activeTint: Color = Color.White,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val f by animateFloatAsState(if (focused) 1f else 0f, tween(150), label = "platterFocus")
    val discSize = if (prominent) 42.dp else 38.dp
    val iconSize = if (prominent) 20.dp else 18.dp
    val restFill = when {
        prominent -> TvGlass.FillStrong
        selected -> TvGlass.FillSelected
        else -> TvGlass.Fill
    }
    val fill = lerp(restFill, TvGlass.Platter, f)
    val tint = when {
        focused -> if (selected && activeTint == TvAccent) TvAccent else TvGlass.OnPlatter
        selected -> activeTint
        else -> Color.White.copy(alpha = 0.88f)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(discSize)
            .graphicsLayer {
                val s = 1f + 0.10f * f
                scaleX = s
                scaleY = s
            }
            .drawBehind {
                if (f > 0f) {
                    drawCircle(
                        color = Color.White.copy(alpha = 0.16f * f),
                        radius = size.minDimension / 2f + 5.dp.toPx(),
                    )
                }
            }
            .clip(CircleShape)
            .background(fill)
            .border(
                width = if (selected && !focused) 1.dp else 0.dp,
                color = if (selected && !focused) TvGlass.Hairline else Color.Transparent,
                shape = CircleShape,
            )
            .semantics { contentDescription = label; this.selected = selected }
            .onFocusChanged { focused = it.isFocused }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
    ) {
        Icon(
            painter = painter,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
private fun TvScrubber(
    state: ImmersivePlayerState,
    actions: ImmersivePlayerActions,
    enabled: Boolean,
    scrubberFocus: FocusRequester,
    upFocus: FocusRequester,
    onOpenUpNext: () -> Unit,
    onScrubActiveChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var positionMs by remember { mutableLongStateOf(state.positionMs()) }
    LaunchedEffect(state.positionMs) {
        while (isActive) {
            withFrameMillis { positionMs = state.positionMs() }
        }
    }
    val duration = state.durationMs.coerceAtLeast(1L)
    var focused by remember { mutableStateOf(false) }
    var scrubbing by remember(state.title) { mutableStateOf(false) }
    var scrubMs by remember(state.title) { mutableLongStateOf(positionMs) }
    var scrubCommitTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(focused, scrubbing) {
        onScrubActiveChange(focused || scrubbing)
    }
    LaunchedEffect(scrubCommitTick) {
        if (scrubCommitTick == 0 || !scrubbing) return@LaunchedEffect
        delay(SCRUB_COMMIT_MS)
        actions.seekTo(scrubMs)
        positionMs = scrubMs
        scrubbing = false
    }

    val focusAnim by animateFloatAsState(if (focused) 1f else 0f, tween(150), label = "tvScrubFocus")
    val shownMs = if (scrubbing) scrubMs else positionMs
    val progress = (positionMs.toFloat() / duration).coerceIn(0f, 1f)
    val shownFraction = (shownMs.toFloat() / duration).coerceIn(0f, 1f)
    val remainingMs = (state.durationMs - shownMs).coerceAtLeast(0L)

    Column(modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp)
                .focusRequester(scrubberFocus)
                .focusProperties { up = upFocus }
                .semantics { contentDescription = "Seek bar" }
                .onFocusChanged {
                    if (it.isFocused && !focused && !scrubbing) scrubMs = positionMs
                    focused = it.isFocused
                }
                .onKeyEvent { e ->
                    if (!enabled || e.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when (e.key) {
                        Key.DirectionLeft -> {
                            val base = if (scrubbing) scrubMs else positionMs
                            scrubMs = (base - SCRUB_STEP_MS).coerceAtLeast(0L)
                            scrubbing = true
                            scrubCommitTick++
                            true
                        }
                        Key.DirectionRight -> {
                            val base = if (scrubbing) scrubMs else positionMs
                            scrubMs = (base + SCRUB_STEP_MS).coerceAtMost(duration)
                            scrubbing = true
                            scrubCommitTick++
                            true
                        }
                        Key.DirectionDown -> {
                            onOpenUpNext()
                            true
                        }
                        else -> false
                    }
                }
                .clickable(
                    enabled = enabled,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {
                    if (scrubbing) {
                        actions.seekTo(scrubMs)
                        positionMs = scrubMs
                        scrubbing = false
                    } else {
                        actions.playPause()
                    }
                }
                .drawBehind {
                    val y = size.height / 2f
                    val trackStroke = (4f + 2f * focusAnim).dp.toPx()
                    drawLine(
                        color = TvGlass.FillStrong,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = trackStroke,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = Color.White.copy(alpha = if (focused) 0.96f else 0.84f),
                        start = Offset(0f, y),
                        end = Offset(size.width * progress, y),
                        strokeWidth = trackStroke,
                        cap = StrokeCap.Round,
                    )
                    if (scrubbing) {
                        drawLine(
                            color = TvAccent.copy(alpha = 0.85f),
                            start = Offset(0f, y),
                            end = Offset(size.width * shownFraction, y),
                            strokeWidth = trackStroke,
                            cap = StrokeCap.Round,
                        )
                    }
                    if (focusAnim > 0.01f) {
                        val knobX = size.width * shownFraction
                        val knobRadius = (5.5f + 1.5f * focusAnim).dp.toPx()
                        drawCircle(
                            color = Color.White.copy(alpha = 0.28f * focusAnim),
                            radius = knobRadius * 1.7f,
                            center = Offset(knobX, y),
                        )
                        drawCircle(
                            color = Color.White,
                            radius = knobRadius,
                            center = Offset(knobX, y),
                        )
                    }
                },
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = formatMs(shownMs),
                style = TvType.Caption.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    shadow = TvType.overImage,
                ),
                color = if (focused || scrubbing) Color.White else TvGlass.Secondary,
            )
            Text(
                text = "-${formatMs(remainingMs)}",
                style = TvType.Caption.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    shadow = TvType.overImage,
                ),
                color = TvGlass.Secondary,
            )
        }
    }
}

@Composable
private fun TvUpNextShelf(
    state: ImmersivePlayerState,
    actions: ImmersivePlayerActions,
    context: Context,
    firstFocus: FocusRequester,
    scrubberFocus: FocusRequester,
    showFullQueue: Boolean,
    onToggleFullQueue: () -> Unit,
) {
    val queue by SongPlayer.engineQueue
    val upcoming = remember(queue) { (queue.queued + queue.nextUp).take(20) }
    val autoplayOn = runCatching { AutoplayPref.on }.getOrDefault(true)
    val repeatOn = state.repeatMode != ImmersiveRepeat.OFF
    val upToScrubber = Modifier.focusProperties { up = scrubberFocus }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 16.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = StageStartInset, end = StageEndInset),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.immersive_player_queue),
                style = TvType.Headline,
                color = Color.White,
                modifier = Modifier.padding(end = 6.dp),
            )
            TvUpNextModePill(
                icon = Icons.Rounded.Shuffle,
                label = stringResource(if (state.shuffle) R.string.immersive_player_shuffle_on else R.string.immersive_player_shuffle_off),
                selected = state.shuffle,
                modifier = upToScrubber.focusRequester(firstFocus),
                onClick = actions.toggleShuffle,
            )
            TvUpNextModePill(
                icon = if (state.repeatMode == ImmersiveRepeat.ONE || state.repeatMode == ImmersiveRepeat.ONCE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                label = stringResource(
                    when (state.repeatMode) {
                        ImmersiveRepeat.ALL -> R.string.immersive_player_repeat_all
                        ImmersiveRepeat.ONE -> R.string.immersive_player_repeat_one
                        ImmersiveRepeat.ONCE -> R.string.immersive_player_repeat_once
                        else -> R.string.immersive_player_repeat_off
                    },
                ),
                selected = repeatOn,
                modifier = upToScrubber,
                onClick = actions.cycleRepeat,
            )
            TvUpNextModePill(
                icon = Icons.Rounded.AutoAwesome,
                label = stringResource(R.string.tv_settings_autoplay_title),
                selected = autoplayOn,
                modifier = upToScrubber,
                onClick = { runCatching { AutoplayPref.set(context, !AutoplayPref.on) } },
            )
            Spacer(Modifier.weight(1f))
            TvUpNextModePill(
                icon = Icons.AutoMirrored.Rounded.QueueMusic,
                label = if (showFullQueue) stringResource(R.string.immersive_player_lyrics) else stringResource(R.string.immersive_player_queue),
                selected = showFullQueue,
                modifier = upToScrubber,
                onClick = onToggleFullQueue,
            )
        }

        if (upcoming.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            LazyRow(
                contentPadding = PaddingValues(start = StageStartInset, end = StageEndInset),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(upcoming, key = { it.uid.ifBlank { it.uri } }) { item ->
                    TvUpNextCard(
                        item = item,
                        modifier = upToScrubber,
                        onClick = { SongPlayer.skipTo(item) },
                    )
                }
            }
        }
    }
}

@Composable
private fun TvUpNextModePill(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val bg by animateColorAsState(
        targetValue = when {
            focused -> TvGlass.Platter
            selected -> TvGlass.FillSelected
            else -> TvGlass.Fill
        },
        animationSpec = tween(150),
        label = "upNextPillBg",
    )
    val fg = when {
        focused -> TvGlass.OnPlatter
        selected -> Color.White
        else -> TvGlass.Secondary
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .height(34.dp)
            .clip(CircleShape)
            .background(bg)
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp),
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
        Text(label, style = TvType.Callout.copy(fontWeight = FontWeight.SemiBold), color = fg, maxLines = 1)
    }
}

@Composable
private fun TvUpNextCard(
    item: SongPlayer.QueueItem,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = modifier
            .width(104.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
    ) {
        TvCover(
            url = item.song.coverUri,
            modifier = Modifier
                .size(99.dp)
                .tvFocusLook(focused, shape, 10.dp, focusedScale = 1.05f),
            shape = shape,
            seed = item.song.title,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = item.song.title,
            style = TvType.Caption.copy(fontWeight = FontWeight.SemiBold),
            color = if (focused) Color.White else Color.White.copy(alpha = 0.88f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = item.song.singer,
            style = TvType.Caption,
            color = TvGlass.Secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TvFlashGlyph(
    seq: Int,
    @DrawableRes iconRes: Int,
    modifier: Modifier = Modifier,
) {
    if (seq == 0) return
    val alpha = remember { Animatable(0f) }
    val scale = remember { Animatable(0.82f) }
    LaunchedEffect(seq) {
        alpha.snapTo(1f)
        scale.snapTo(0.82f)
        launch { scale.animateTo(1.06f, tween(420, easing = FastOutSlowInEasing)) }
        delay(180)
        alpha.animateTo(0f, tween(360, easing = FastOutSlowInEasing))
    }
    if (alpha.value <= 0.01f) return
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(94.dp)
            .graphicsLayer {
                this.alpha = alpha.value
                scaleX = scale.value
                scaleY = scale.value
            }
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.56f))
            .border(1.dp, TvGlass.Hairline, CircleShape),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(40.dp),
        )
    }
}

/** The time of day, top right, in the TV's own format. */
@Composable
private fun TvClock(modifier: Modifier) {
    var text by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        val fmt = DateFormat.getTimeInstance(DateFormat.SHORT)
        while (isActive) {
            text = fmt.format(Date())
            delay(1_000)
        }
    }
    Text(
        text = text,
        modifier = modifier,
        style = TvType.Body.copy(color = Color(0xCCFFFFFF), shadow = TvType.overImage),
    )
}

@Composable
private fun TvNowPlayingMoreDialog(
    state: ImmersivePlayerState,
    onArtist: () -> Unit,
    onDevices: () -> Unit,
    onLyricsTune: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onOpenZoom: () -> Unit,
    onBlackout: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val firstFocus = remember { FocusRequester() }
    val sleepEndsAt by SongPlayer.sleepEndsAt
    val tvOptimized = readTvLyricsOptimized(context)
    val appearance = rememberLyricsAppearance()
    val display = rememberTvDisplayState()
    LaunchedEffect(Unit) { runCatching { delay(60); firstFocus.requestFocus() } }

    BackHandler(onBack = onDismiss)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .pointerInput(Unit) { detectTapGestures { onDismiss() } },
        contentAlignment = Alignment.CenterEnd,
    ) {
        Column(
            modifier = Modifier
                .padding(end = StageEndInset)
                .width(396.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xF216161A))
                .border(1.dp, TvGlass.Hairline, RoundedCornerShape(22.dp))
                .pointerInput(Unit) { detectTapGestures {} }
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = state.title,
                style = TvType.Headline,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = state.artist,
                style = TvType.Callout,
                color = TvGlass.Secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 4.dp),
            )
            TvSheetOptionRow(
                icon = Icons.Rounded.Equalizer,
                title = "Equalizer & Spatial Audio",
                value = when {
                    !EqualizerPref.enabled -> "Off"
                    EqualizerPref.dynamicMode -> "Tone Pad"
                    else -> stringResource(eqPresetLabel(EqualizerPref.preset))
                },
                modifier = Modifier.focusRequester(firstFocus),
                onClick = onOpenEqualizer,
            )
            TvSheetOptionRow(
                icon = Icons.Rounded.FormatSize,
                title = stringResource(R.string.lyrics_appearance_title),
                value = "${appearance.percent}% · ${formatLyricsOffsetMs(appearance.offsetMs)}",
                onClick = onLyricsTune,
            )
            TvSheetOptionRow(
                icon = Icons.Rounded.FormatQuote,
                title = stringResource(R.string.tv_lyrics_optimize_title),
                value = if (tvOptimized) "On" else "Off",
                onClick = { setTvLyricsOptimized(context, !tvOptimized) },
            )
            TvSheetOptionRow(
                icon = Icons.Rounded.ZoomIn,
                title = "Interface Size (Zoom)",
                value = "${(display.uiScale * 100).roundToInt()}%",
                onClick = onOpenZoom,
            )
            TvSheetOptionRow(
                icon = Icons.Rounded.Person,
                title = state.artist.ifBlank { "Artist" },
                value = "",
                onClick = onArtist,
            )
            TvSheetOptionRow(
                icon = Icons.Rounded.Devices,
                title = stringResource(R.string.listen_on),
                value = state.deviceName.orEmpty(),
                onClick = onDevices,
            )
            TvSheetOptionRow(
                icon = Icons.Rounded.Bedtime,
                title = stringResource(R.string.tv_sleep_timer),
                value = tvSleepLabel(sleepEndsAt),
                onClick = { cycleTvSleepTimer(sleepEndsAt) },
            )
            TvSheetOptionRow(
                icon = Icons.Rounded.BugReport,
                title = "Stats for Nerds",
                value = if (display.showNerdStats) "On" else "Off",
                onClick = { TvDisplayPrefs.setShowNerdStats(context, !display.showNerdStats) },
            )
            TvSheetOptionRow(
                icon = Icons.Rounded.DarkMode,
                title = stringResource(R.string.tv_blackout_screen),
                value = "",
                onClick = onBlackout,
            )
        }
    }
}

@Composable
private fun TvSheetOptionRow(
    icon: ImageVector,
    title: String,
    value: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val bg by animateColorAsState(if (focused) TvGlass.Platter else TvGlass.Fill, tween(140), label = "sheetRowBg")
    val fg = if (focused) TvGlass.OnPlatter else Color.White
    val sub = if (focused) TvGlass.OnPlatter.copy(alpha = 0.72f) else TvGlass.Secondary
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
        Text(
            text = title,
            style = TvType.Body.copy(fontWeight = FontWeight.SemiBold),
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (value.isNotBlank()) {
            Text(text = value, style = TvType.Caption.copy(fontWeight = FontWeight.SemiBold), color = sub, maxLines = 1)
        }
    }
}

private val TV_LYRICS_COLOR_OPTIONS = listOf(
    0 to R.string.language_auto,
    0xFF80CBC4.toInt() to R.string.color_green,
    0xFF90CAF9.toInt() to R.string.color_blue,
    0xFFF48FB1.toInt() to R.string.color_pink,
    0xFFFFD54F.toInt() to 0,
)

@Composable
internal fun TvLyricsTuneDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val appearance = rememberLyricsAppearance()
    var tvOptState by remember { mutableStateOf(readTvLyricsOptimized(context)) }
    val tvOptimized = runCatching { TvLyricsOptimizedPref.on }.getOrDefault(tvOptState)
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { delay(60); firstFocus.requestFocus() } }

    BackHandler(onBack = onDismiss)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.35f))
            .pointerInput(Unit) { detectTapGestures { onDismiss() } },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(610.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xF216161A))
                .border(1.dp, TvGlass.Hairline, RoundedCornerShape(24.dp))
                .pointerInput(Unit) { detectTapGestures {} }
                .padding(horizontal = 28.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.lyrics_appearance_title),
                style = TvType.Title,
                color = Color.White,
            )

            // TV Lyrics Optimization toggle
            TvDialogSwitchRow(
                title = stringResource(R.string.tv_lyrics_optimize_title),
                subtitle = stringResource(R.string.tv_lyrics_optimize_summary),
                checked = tvOptimized,
                onToggle = {
                    val next = !tvOptimized
                    tvOptState = next
                    setTvLyricsOptimized(context, next)
                },
            )

            // Text Size (70% .. 200%)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.extension_detail_size),
                    style = TvType.Body.copy(fontWeight = FontWeight.SemiBold),
                    color = Color(0xFFD5D5DC),
                )
                Text(
                    text = "${appearance.percent}%",
                    style = TvType.Body.copy(fontWeight = FontWeight.Bold),
                    color = TvAccent,
                )
            }
            val defaultFocusIndex = LYRICS_SIZE_PRESETS.indexOf(appearance.percent).takeIf { it >= 0 } ?: 2
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LYRICS_SIZE_PRESETS.forEachIndexed { idx, p ->
                    val chosen = appearance.percent == p
                    TvTuneChip(
                        label = "${p}%",
                        selected = chosen,
                        modifier = if (idx == defaultFocusIndex) Modifier.weight(1f).focusRequester(firstFocus) else Modifier.weight(1f),
                        onClick = { LyricsAppearancePrefs.setPercent(context, p) },
                    )
                }
            }

            // Color presets
            Text(
                text = stringResource(R.string.supporter_accent),
                style = TvType.Body.copy(fontWeight = FontWeight.SemiBold),
                color = Color(0xFFD5D5DC),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TV_LYRICS_COLOR_OPTIONS.forEach { (argb, labelRes) ->
                    val label = if (labelRes != 0) stringResource(labelRes) else "Gold"
                    TvColorChip(
                        argb = argb,
                        label = label,
                        selected = appearance.argb == argb,
                        modifier = Modifier.weight(1f),
                        onClick = { LyricsAppearancePrefs.setColor(context, argb) },
                    )
                }
            }

            // Lyrics Sync Offset (-250 .. +250 ms + Reset)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.lyrics_offset_title),
                    style = TvType.Body.copy(fontWeight = FontWeight.SemiBold),
                    color = Color(0xFFD5D5DC),
                )
                Text(
                    text = formatLyricsOffsetMs(appearance.offsetMs),
                    style = TvType.Body.copy(fontWeight = FontWeight.Bold),
                    color = if (appearance.offsetMs == 0) TvGlass.Secondary else TvAccent,
                )
            }
            Text(
                text = stringResource(R.string.lyrics_offset_detail),
                style = TvType.Caption,
                color = TvGlass.Secondary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val steps = listOf(
                    -250 to "−250",
                    -100 to "−100",
                    -50 to "−50",
                    0 to stringResource(R.string.lyrics_offset_reset),
                    50 to "+50",
                    100 to "+100",
                    250 to "+250",
                )
                steps.forEach { (delta, label) ->
                    TvTuneChip(
                        label = label,
                        selected = delta == 0 && appearance.offsetMs == 0,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            val next = if (delta == 0) 0 else appearance.offsetMs + delta
                            LyricsAppearancePrefs.setOffsetMs(context, next)
                        },
                    )
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TvTuneChip(
                    label = stringResource(R.string.tv_lyrics_done),
                    selected = true,
                    modifier = Modifier.width(120.dp),
                    onClick = onDismiss,
                )
            }
        }
    }
}

@Composable
private fun TvDialogSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val bg by animateColorAsState(if (focused) TvGlass.Platter else TvGlass.Fill, tween(140), label = "tvOptRowBg")
    val fg = if (focused) TvGlass.OnPlatter else Color.White
    val sub = if (focused) TvGlass.OnPlatter.copy(alpha = 0.72f) else TvGlass.Secondary
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onToggle)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(text = title, style = TvType.Body.copy(fontWeight = FontWeight.SemiBold), color = fg)
            Text(text = subtitle, style = TvType.Caption, color = sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = TvAccent,
                uncheckedThumbColor = Color(0xFFB0B0B6),
                uncheckedTrackColor = Color(0xFF3A3A3E),
            ),
        )
    }
}

@Composable
private fun TvColorChip(
    argb: Int,
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val bg by animateColorAsState(
        targetValue = when {
            focused -> TvGlass.Platter
            selected -> TvAccent.copy(alpha = 0.28f)
            else -> TvGlass.Fill
        },
        animationSpec = tween(140),
        label = "tvColorChipBg",
    )
    val fg = when {
        focused -> TvGlass.OnPlatter
        selected -> Color.White
        else -> Color.White.copy(alpha = 0.85f)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        modifier = modifier
            .height(38.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(
                width = if (selected && !focused) 1.dp else 0.dp,
                color = if (selected && !focused) TvAccent else Color.Transparent,
                shape = RoundedCornerShape(12.dp),
            )
            .semantics { contentDescription = label; this.selected = selected }
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(horizontal = 8.dp),
    ) {
        val swatch = if (argb == 0) Color.White else Color(argb)
        Box(
            modifier = Modifier
                .size(14.dp)
                .clip(CircleShape)
                .background(swatch)
                .border(1.dp, Color.Black.copy(alpha = 0.28f), CircleShape),
        )
        if (selected) {
            Icon(Icons.Rounded.Check, contentDescription = null, tint = fg, modifier = Modifier.size(14.dp))
        } else {
            Text(text = label, style = TvType.Caption.copy(fontWeight = FontWeight.SemiBold), color = fg, maxLines = 1)
        }
    }
}

@Composable
private fun TvTuneChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val bg by animateColorAsState(
        targetValue = when {
            focused -> TvGlass.Platter
            selected -> TvAccent.copy(alpha = 0.28f)
            else -> TvGlass.FillStrong
        },
        animationSpec = tween(140),
        label = "tvTuneChipBg",
    )
    val fg = when {
        focused -> TvGlass.OnPlatter
        selected -> TvAccent
        else -> Color.White
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .semantics { contentDescription = label; this.selected = selected }
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(horizontal = 6.dp),
    ) {
        Text(
            text = label,
            style = TvType.Callout.copy(fontWeight = FontWeight.SemiBold),
            color = fg,
            maxLines = 1,
        )
    }
}
