/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * app/src/main/java/com/music/bitchord/ui/lockscreen/LockScreenPlayer.kt and
 * sharedUi/src/androidMain/kotlin/com/music/bitchord/ui/player/LockScreenNowPlaying.kt (v1.12).
 * Integrated for Revera.
 */
package com.music.spotui.ui.lockscreen

import android.graphics.Paint
import android.os.Build
import android.text.format.DateFormat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.MarqueeSpacing
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FlashlightOff
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.myspoti.engine.R
import app.myspoti.host.android.Covers
import app.myspoti.power.EnergySettings
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.music.spotui.data.DataSaver
import com.music.spotui.data.preferences.BitChordPlayerPrefs
import com.music.spotui.data.preferences.LockScreenPrefs
import com.music.spotui.data.preferences.isCanvasWifiOnly
import com.music.spotui.di.Graph
import com.music.spotui.di.Haptics
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.components.CanvasPlayer
import com.music.spotui.ui.components.spotifyImageUrl
import com.music.spotui.ui.immersive.lyrics.ImmersiveLyricsPanel
import com.music.spotui.ui.immersive.player.BrightChromeInk
import com.music.spotui.ui.immersive.player.CHROME_FULL_ALPHA
import com.music.spotui.ui.immersive.player.SliderChromeInk
import com.music.spotui.ui.immersive.player.VibrantChromeInk
import com.music.spotui.ui.immersive.player.additiveChrome
import com.music.spotui.ui.immersive.player.rememberChromeBlendEnabled
import com.music.spotui.ui.immersive.player.rememberPlayerScrub
import com.music.spotui.ui.immersive.player.vibrantChrome
import com.music.spotui.ui.look.ThinSlider
import com.music.spotui.ui.screens.CanvasVideo
import com.music.spotui.ui.viewmodel.PlayerViewModel
import com.music.spotui.ui.viewmodel.confirmedTrackIdForDisplay
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private val UNLOCK_DISTANCE = 110.dp
private const val UNLOCK_FLING_DP_S = 900f

private val CardShape = RoundedCornerShape(30.dp)
private val CardBorder = Brush.verticalGradient(
    0f to Color.White.copy(alpha = 0.24f),
    0.5f to Color.White.copy(alpha = 0.08f),
    1f to Color.White.copy(alpha = 0.14f),
)

@OptIn(ExperimentalHazeApi::class)
@Composable
fun LockScreenPlayer(
    resetKey: Int,
    onUnlock: () -> Unit,
    onOpenApp: () -> Unit,
    onOpenCamera: () -> Unit,
    torchAvailable: Boolean,
    torchOn: Boolean,
    onToggleTorch: () -> Unit,
) {
    val context = LocalContext.current
    val vm: PlayerViewModel = viewModel()
    val np by SongPlayer.nowPlaying
    val song = Graph.currentSongState

    val title = song.title.value
    val artist = song.singer.value
    val rawCover = song.coverUri.value
    val coverUrl = remember(rawCover) {
        val large = Covers.large(rawCover).orEmpty()
        spotifyImageUrl(large)?.takeIf { it.isNotBlank() } ?: large
    }
    val playing = song.playingState.value
    val songId = song.songId.value
    val liked = vm.likeState.value
    val buffering = SongPlayer.isBuffering
    val explicit = np.explicit
    val adPlaying = SongPlayer.adPlaying
    val trackId = confirmedTrackIdForDisplay(np.uri, songId)

    val largeClock = LockScreenPrefs.largeClock
    val animatedArtwork = LockScreenPrefs.animatedArtwork
    val tallArtwork = LockScreenPrefs.tallArtwork
    val quickActions = LockScreenPrefs.quickActions
    val showTotalDuration = BitChordPlayerPrefs.showTotalDuration
    val blendEnabled = rememberChromeBlendEnabled()

    // Poll duration cleanly while visible on the lock screen.
    var durationMs by remember { mutableLongStateOf(SongPlayer.getDuration()) }
    var positionMs by remember { mutableLongStateOf(SongPlayer.getCurrentPosition()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(songId, np.uri, playing, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                durationMs = SongPlayer.getDuration()
                positionMs = SongPlayer.getCurrentPosition()
                delay(if (playing) 250L else 1_000L)
            }
        }
    }

    // Animated Spotify Canvas lookup when lockScreenAnimatedArtwork is enabled.
    val energy by EnergySettings.state.collectAsStateWithLifecycle()
    val canvasAllowed = animatedArtwork &&
        energy.policy.allowCanvas &&
        !BitChordPlayerPrefs.disableLoopingCanvas &&
        !DataSaver.active &&
        !(DataSaver.metered && isCanvasWifiOnly(context))
    LaunchedEffect(trackId, canvasAllowed, buffering) {
        vm.loadCanvas(if (canvasAllowed) trackId else "", allowFetch = !buffering)
    }
    val canvasState = vm.canvasState.value
    val knownCanvas = remember(trackId) {
        if (trackId.isBlank()) null else runCatching { Graph.api.knownCanvas(trackId)?.getOrNull() }.getOrNull()
    }
    val canvasUrl = (if (canvasState.trackId == trackId) canvasState.url else knownCanvas)
        ?.takeIf { canvasAllowed && trackId.isNotBlank() && !adPlaying }
    var canvasReady by remember(canvasUrl) {
        mutableStateOf(canvasUrl != null && CanvasPlayer.isReady(canvasUrl))
    }

    var lyricsOpen by rememberSaveable { mutableStateOf(LockScreenController.lyricsOpen) }
    LaunchedEffect(lyricsOpen) {
        LockScreenController.lyricsOpen = lyricsOpen
    }
    val lyricsBlur by animateFloatAsState(
        targetValue = if (lyricsOpen) 1f else 0f,
        animationSpec = tween(360, easing = FastOutSlowInEasing),
        label = "lockLyricsBlur",
    )

    val hazeState = remember { HazeState() }

    val density = LocalDensity.current
    val unlockThresholdPx = with(density) { UNLOCK_DISTANCE.toPx() }
    val flingThresholdPx = with(density) { UNLOCK_FLING_DP_S.dp.toPx() }
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val scope = rememberCoroutineScope()
    val lift = remember { Animatable(0f) }
    var unlocking by remember { mutableStateOf(false) }
    val onUnlockLatest by rememberUpdatedState(onUnlock)

    // Horizontal track swipe state
    val trackSwipeX = remember { Animatable(0f) }

    LaunchedEffect(resetKey) {
        if (resetKey > 0) {
            unlocking = false
            lift.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(unlockThresholdPx, flingThresholdPx, touchSlop, lyricsOpen) {
                if (lyricsOpen) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var verticalDrag = false
                    var totalDy = 0f
                    val velocity = VelocityTracker()
                    velocity.addPosition(down.uptimeMillis, down.position)
                    var pointerId = down.id
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                        if (!change.pressed) break
                        if (change.isConsumed) {
                            scope.launch { lift.animateTo(0f, spring(stiffness = Spring.StiffnessMedium)) }
                            return@awaitEachGesture
                        }
                        velocity.addPosition(change.uptimeMillis, change.position)
                        val delta = change.positionChange()
                        if (!verticalDrag) {
                            totalDy += delta.y
                            if (totalDy < -touchSlop && abs(delta.y) > abs(delta.x) * 1.2f) {
                                verticalDrag = true
                            }
                        }
                        if (verticalDrag) {
                            change.consume()
                            val next = (lift.value - delta.y).coerceAtLeast(0f)
                            scope.launch { lift.snapTo(next) }
                        }
                    }
                    if (!verticalDrag) return@awaitEachGesture
                    val vy = -velocity.calculateVelocity().y
                    if (lift.value >= unlockThresholdPx || (lift.value > unlockThresholdPx * 0.3f && vy >= flingThresholdPx)) {
                        unlocking = true
                        onUnlockLatest()
                    } else {
                        scope.launch { lift.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow)) }
                    }
                }
            }
            .pointerInput(lyricsOpen, BitChordPlayerPrefs.swipeArtworkToSkip) {
                if (lyricsOpen || !BitChordPlayerPrefs.swipeArtworkToSkip) return@pointerInput
                var draggedX = 0f
                detectHorizontalDragGestures(
                    onDragEnd = {
                        val minSwipe = size.width * 0.22f
                        when {
                            draggedX <= -minSwipe -> {
                                Haptics.tap()
                                SongPlayer.swipeNext()
                            }
                            draggedX >= minSwipe -> {
                                Haptics.tap()
                                SongPlayer.swipePrevious()
                            }
                        }
                        draggedX = 0f
                        scope.launch { trackSwipeX.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow)) }
                    },
                    onDragCancel = {
                        draggedX = 0f
                        scope.launch { trackSwipeX.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow)) }
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        draggedX += dragAmount
                        scope.launch { trackSwipeX.snapTo((draggedX * 0.35f).coerceIn(-180f, 180f)) }
                    },
                )
            }
            .graphicsLayer {
                val progress = (lift.value / (unlockThresholdPx * 2.4f)).coerceIn(0f, 1f)
                translationY = -lift.value * 0.55f
                alpha = if (unlocking) (1f - progress * 0.55f) else (1f - progress * 0.35f)
            },
    ) {
        // 1. Full-bleed cover sleeve + blurred cover backdrop + optional looping Spotify Canvas
        FullBleedCover(
            coverUrl = coverUrl,
            canvasUrl = canvasUrl,
            canvasReady = canvasReady && playing && !buffering && !lyricsOpen,
            onCanvasFirstFrame = { canvasReady = true },
            tallArtwork = tallArtwork,
            swipeOffsetX = trackSwipeX.value,
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(hazeState),
        )

        // 2. Lyrics blur & darken overlay when synced lyrics are open
        if (lyricsBlur > 0.005f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = lyricsBlur }
                    .hazeEffect(hazeState) {
                        inputScale = HazeInputScale.Fixed(0.28f)
                        backgroundColor = Color.Black
                        tints = listOf(HazeTint(Color.Black.copy(alpha = 0.52f)))
                        blurRadius = 56.dp
                        noiseFactor = 0f
                    },
            )
        }

        // 3. Foreground column: Clock / Synced Lyrics + Frosted Media Card + Corner Quick Actions
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                LockScreenClock(
                    hazeState = hazeState,
                    large = largeClock,
                    blendEnabled = blendEnabled,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .graphicsLayer { alpha = 1f - lyricsBlur },
                )

                if (lyricsOpen || lyricsBlur > 0.01f) {
                    LockScreenLyrics(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = lyricsBlur },
                    )
                }
            }

            MediaCard(
                hazeState = hazeState,
                title = if (adPlaying) "Advertisement" else title.ifBlank { "Not Playing" },
                artist = artist,
                explicit = explicit,
                playing = playing,
                buffering = buffering,
                liked = liked,
                lyricsOpen = lyricsOpen,
                positionMs = positionMs,
                durationMs = durationMs,
                showTotalDuration = showTotalDuration,
                blendEnabled = blendEnabled,
                onPlayPause = {
                    Haptics.tap()
                    if (playing) SongPlayer.pause() else SongPlayer.play()
                    vm.updateSongState(
                        vm.currentSongCoverUri.value,
                        vm.currentSongTitle.value,
                        vm.currentSongSinger.value,
                        !playing,
                        vm.currentSongId.value,
                        vm.currentSongIndex.value,
                        vm.currentSongAlbum.value,
                    )
                },
                onPrevious = {
                    Haptics.tap()
                    SongPlayer.previous()
                },
                onNext = {
                    Haptics.tap()
                    SongPlayer.swipeNext()
                },
                onSeekTo = { targetMs ->
                    positionMs = targetMs
                    SongPlayer.seekTo(targetMs)
                },
                onToggleLike = {
                    Haptics.tap()
                    vm.updateLikeState(!liked)
                },
                onToggleLyrics = {
                    Haptics.tap()
                    lyricsOpen = !lyricsOpen
                },
                onOpenApp = onOpenApp,
            )

            if (quickActions) {
                Spacer(Modifier.height(14.dp))
                QuickActions(
                    hazeState = hazeState,
                    torchAvailable = torchAvailable,
                    torchOn = torchOn,
                    blendEnabled = blendEnabled,
                    onToggleTorch = onToggleTorch,
                    onOpenApp = onOpenApp,
                    onOpenCamera = onOpenCamera,
                )
            }

            Spacer(Modifier.height(22.dp))
        }

        // 4. Bottom swipe-up home indicator bar
        HomeIndicator(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 8.dp),
        )
    }
}

@Composable
private fun HomeIndicator(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(width = 134.dp, height = 5.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.70f)),
    )
}

@Composable
private fun LockScreenLyrics(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                val topEnd = (120.dp.toPx() / size.height).coerceIn(0.01f, 0.45f)
                val botStart = (1f - 80.dp.toPx() / size.height).coerceIn(0.55f, 0.99f)
                val stops = Array(18) { i ->
                    when {
                        i < 9 -> {
                            val t = i / 8f
                            (t * topEnd) to Color.White.copy(alpha = smootherStep(t))
                        }
                        else -> {
                            val t = (i - 9) / 8f
                            (botStart + t * (1f - botStart)) to Color.White.copy(alpha = smootherStep(1f - t))
                        }
                    }
                }
                val fadeMask = Brush.verticalGradient(*stops)
                onDrawWithContent {
                    drawContent()
                    drawRect(brush = fadeMask, blendMode = BlendMode.DstIn)
                }
            },
    ) {
        ImmersiveLyricsPanel(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 64.dp, bottom = 52.dp),
            showOverlayControls = false,
        )
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun FullBleedCover(
    coverUrl: String,
    canvasUrl: String?,
    canvasReady: Boolean,
    onCanvasFirstFrame: () -> Unit,
    tallArtwork: Boolean,
    swipeOffsetX: Float,
    modifier: Modifier = Modifier,
) {
    Box(modifier.background(Color(0xFF0A0A0E))) {
        if (coverUrl.isNotBlank()) {
            // Deeply blurred cover filling the full height behind the sleeve
            GlideImage(
                model = coverUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = 1.24f
                        scaleY = 1.24f
                    }
                    .then(
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            Modifier.blur(58.dp)
                        } else {
                            Modifier
                        },
                    ),
            )
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))
            }

            // Crisp album sleeve (square or 3:4 tall) melting smoothly into the blurred backdrop
            GlideImage(
                model = coverUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(if (tallArtwork) 3f / 4f else 1f)
                    .align(Alignment.Center)
                    .graphicsLayer {
                        translationX = swipeOffsetX
                        compositingStrategy = CompositingStrategy.Offscreen
                    }
                    .drawWithCache {
                        val fade = Array(27) { i ->
                            when {
                                i < 13 -> {
                                    val t = i / 12f
                                    (t * 0.24f) to Color.White.copy(alpha = smootherStep(t))
                                }
                                i == 13 -> 0.50f to Color.White
                                else -> {
                                    val t = (i - 14) / 12f
                                    (0.68f + t * 0.32f) to Color.White.copy(alpha = smootherStep(1f - t))
                                }
                            }
                        }
                        val mask = Brush.verticalGradient(*fade)
                        onDrawWithContent {
                            drawContent()
                            drawRect(brush = mask, blendMode = BlendMode.DstIn)
                        }
                    },
            )
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.22f),
                    modifier = Modifier.size(96.dp),
                )
            }
        }

        // Animated Spotify Canvas clip when available & enabled
        if (canvasUrl != null) {
            val canvasAlpha by animateFloatAsState(
                targetValue = if (canvasReady) 1f else 0f,
                animationSpec = tween(520, easing = FastOutSlowInEasing),
                label = "lockCanvasAlpha",
            )
            CanvasVideo(
                url = canvasUrl,
                playing = canvasReady || LockScreenPrefs.animatedArtwork,
                onFirstFrame = onCanvasFirstFrame,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = canvasAlpha },
            )
        }

        // Top & bottom readability scrims for the clock and frosted media card
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.00f to Color.Black.copy(alpha = 0.42f),
                        0.26f to Color.Black.copy(alpha = 0.10f),
                        0.56f to Color.Transparent,
                        0.80f to Color.Black.copy(alpha = 0.34f),
                        1.00f to Color.Black.copy(alpha = 0.68f),
                    ),
                ),
        )
    }
}

private fun smootherStep(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return t * t * t * (t * (t * 6f - 15f) + 10f)
}

@Composable
private fun LockScreenClock(
    hazeState: HazeState,
    large: Boolean,
    blendEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val is24Hour = remember(context) { DateFormat.is24HourFormat(context) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            val delayMs = 60_000L - (now % 60_000L) + 50L
            delay(delayMs.coerceIn(500L, 60_050L))
        }
    }

    val locale = Locale.getDefault()
    val datePattern = remember(locale) { DateFormat.getBestDateTimePattern(locale, "EEEEdMMM") }
    val timeText = remember(now, is24Hour, locale) {
        SimpleDateFormat(if (is24Hour) "HH:mm" else "h:mm", locale).format(Date(now))
    }
    val dateText = remember(now, datePattern, locale) {
        SimpleDateFormat(datePattern, locale).format(Date(now))
    }

    val dateShadow = Shadow(
        color = Color.Black.copy(alpha = 0.40f),
        offset = Offset(0f, 2f),
        blurRadius = 10f,
    )

    if (large) {
        Column(
            modifier = modifier.padding(top = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = dateText,
                color = Color.White.copy(alpha = 0.90f),
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.2).sp,
                textAlign = TextAlign.Center,
                style = TextStyle(shadow = dateShadow),
            )
            GlassText(
                text = timeText,
                hazeState = hazeState,
                style = MaterialTheme.typography.displayLarge.copy(
                    fontSize = 104.sp,
                    lineHeight = 104.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-3).sp,
                    fontFeatureSettings = "case",
                ),
            )
        }
    } else {
        Row(
            modifier = modifier.padding(top = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = timeText,
                color = Color.White.copy(alpha = 0.96f),
                fontSize = 25.sp,
                lineHeight = 28.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.6).sp,
                style = TextStyle(shadow = dateShadow, fontFeatureSettings = "case"),
            )
            Text(
                text = dateText,
                color = if (blendEnabled) VibrantChromeInk else Color.White.copy(alpha = 0.74f),
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = (-0.2).sp,
                modifier = Modifier.vibrantChrome(blendEnabled),
            )
        }
    }
}

/**
 * iOS 26 Liquid Glass clock digits: clips the blurred Haze artwork to the exact SF Pro Display
 * ExtraBold glyph outlines (`fontFeatureSettings = "case"`), overlays a 0.38f luminous white glass
 * wash, and strokes a subtle inner specular rim light.
 */
@OptIn(ExperimentalHazeApi::class)
@Composable
private fun GlassText(
    text: String,
    hazeState: HazeState,
    style: TextStyle,
    modifier: Modifier = Modifier,
) {
    val resolver = LocalFontFamilyResolver.current
    val density = LocalDensity.current
    val typeface = remember(resolver, style.fontFamily, style.fontWeight) {
        (resolver.resolve(
            fontFamily = style.fontFamily,
            fontWeight = style.fontWeight ?: FontWeight.ExtraBold,
        ).value as? android.graphics.Typeface) ?: android.graphics.Typeface.DEFAULT_BOLD
    }
    val fontSizePx = with(density) {
        if (style.fontSize.isSp) style.fontSize.toPx() else 104.dp.toPx()
    }
    val letterSpacingEm = if (style.letterSpacing.isSp && style.fontSize.isSp && style.fontSize.value != 0f) {
        style.letterSpacing.value / style.fontSize.value
    } else {
        -0.028f
    }

    val glyph = remember(text, typeface, fontSizePx, letterSpacingEm, style.fontFeatureSettings) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.typeface = typeface
            textSize = fontSizePx
            letterSpacing = letterSpacingEm
            fontFeatureSettings = style.fontFeatureSettings
        }
        val fm = paint.fontMetrics
        val raw = android.graphics.Path()
        paint.getTextPath(text, 0, text.length, 0f, -fm.ascent, raw)
        val bounds = android.graphics.RectF()
        raw.computeBounds(bounds, true)
        GlyphOutline(
            path = raw.asComposePath(),
            inkLeft = bounds.left,
            inkWidth = bounds.width().coerceAtLeast(1f),
            height = (fm.descent - fm.ascent).coerceAtLeast(1f),
        )
    }

    val padPx = with(density) { 10.dp.toPx() }
    val widthDp = with(density) { (glyph.inkWidth + padPx * 2f).toDp() }
    val heightDp = with(density) { (glyph.height + padPx * 2f).toDp() }
    val shiftX = padPx - glyph.inkLeft

    Box(modifier = modifier.size(widthDp, heightDp)) {
        // Soft ambient drop shadow behind the glass digits
        Box(
            modifier = Modifier
                .matchParentSize()
                .then(
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Modifier.blur(8.dp) else Modifier,
                )
                .drawWithContent {
                    translate(left = shiftX, top = padPx + 2.dp.toPx()) {
                        drawPath(glyph.path, Color.Black.copy(alpha = 0.28f))
                    }
                },
        )
        // Frosted Haze clipped to the exact glyph outline + additive inner specular highlight
        Box(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithCache {
                    val rimLight = Brush.verticalGradient(
                        0.00f to Color.White.copy(alpha = 0.56f),
                        0.42f to Color.White.copy(alpha = 0.16f),
                        0.75f to Color.White.copy(alpha = 0.08f),
                        1.00f to Color.White.copy(alpha = 0.34f),
                        startY = padPx,
                        endY = padPx + glyph.height,
                    )
                    val rimStroke = Stroke(width = 3.dp.toPx(), join = StrokeJoin.Round)
                    onDrawWithContent {
                        translate(left = shiftX, top = padPx) {
                            clipPath(glyph.path) {
                                translate(left = -shiftX, top = -padPx) {
                                    this@onDrawWithContent.drawContent()
                                }
                                drawPath(
                                    path = glyph.path,
                                    brush = rimLight,
                                    style = rimStroke,
                                    blendMode = BlendMode.Plus,
                                )
                            }
                        }
                    }
                }
                .hazeEffect(hazeState) {
                    inputScale = HazeInputScale.Fixed(0.33f)
                    backgroundColor = Color.Black
                    tints = listOf(HazeTint(Color.White.copy(alpha = 0.38f)))
                    blurRadius = 26.dp
                    noiseFactor = 0f
                },
        )
    }
}

private class GlyphOutline(
    val path: androidx.compose.ui.graphics.Path,
    val inkLeft: Float,
    val inkWidth: Float,
    val height: Float,
)

@OptIn(ExperimentalHazeApi::class, ExperimentalFoundationApi::class)
@Composable
private fun MediaCard(
    hazeState: HazeState,
    title: String,
    artist: String,
    explicit: Boolean,
    playing: Boolean,
    buffering: Boolean,
    liked: Boolean,
    lyricsOpen: Boolean,
    positionMs: Long,
    durationMs: Long,
    showTotalDuration: Boolean,
    blendEnabled: Boolean,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleLike: () -> Unit,
    onToggleLyrics: () -> Unit,
    onOpenApp: () -> Unit,
) {
    val scrub = rememberPlayerScrub(
        trackKey = "$title|$artist|$durationMs",
        position = { positionMs },
        durationMs = durationMs,
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .hazeEffect(hazeState) {
                inputScale = HazeInputScale.Fixed(0.33f)
                backgroundColor = Color.Black
                tints = listOf(HazeTint(Color(0xFF0E0E12).copy(alpha = 0.44f)))
                blurRadius = 42.dp
                noiseFactor = 0f
            }
            .border(width = 0.8.dp, brush = CardBorder, shape = CardShape)
            .padding(horizontal = 22.dp, vertical = 18.dp),
    ) {
        // Title & Artist centered marquee block (tap opens Revera)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onOpenApp,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 17.sp,
                    lineHeight = 21.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .basicMarquee(
                            iterations = Int.MAX_VALUE,
                            repeatDelayMillis = 2_400,
                            initialDelayMillis = 1_600,
                            spacing = MarqueeSpacing(36.dp),
                            velocity = 26.dp,
                        ),
                )
                if (explicit) {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .size(16.dp)
                            .clip(RoundedCornerShape(3.5.dp))
                            .background(Color.White.copy(alpha = 0.24f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "E",
                            color = Color.Black,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            lineHeight = 10.sp,
                        )
                    }
                }
            }

            if (artist.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = artist,
                    color = if (blendEnabled) BrightChromeInk else Color.White.copy(alpha = 0.68f),
                    fontSize = 15.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier
                        .additiveChrome(blendEnabled)
                        .basicMarquee(
                            iterations = Int.MAX_VALUE,
                            repeatDelayMillis = 2_400,
                            initialDelayMillis = 2_200,
                            spacing = MarqueeSpacing(36.dp),
                            velocity = 26.dp,
                        ),
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Hairline scrubber + elapsed / remaining timestamps
        val shownFraction = scrub.shown(positionMs, durationMs)
        val shownMs = (shownFraction * durationMs).toLong().coerceIn(0L, durationMs.coerceAtLeast(0L))
        val rightTimeMs = if (showTotalDuration) {
            durationMs
        } else {
            -(durationMs - shownMs).coerceAtLeast(0L)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = formatLockTime(shownMs),
                color = if (blendEnabled) VibrantChromeInk else Color.White.copy(alpha = 0.60f),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                style = TextStyle(fontFeatureSettings = "tnum"),
                modifier = Modifier.vibrantChrome(blendEnabled),
            )
            ThinSlider(
                value = { scrub.shown(positionMs, durationMs) },
                onValueChange = { scrub.drag(it) },
                onValueChangeFinished = {
                    scrub.release { frac -> onSeekTo((frac * durationMs).toLong()) }
                },
                loading = buffering && durationMs <= 0L,
                sheen = buffering,
                idleHeight = 6.dp,
                activeHeight = 11.dp,
                activeColor = if (blendEnabled) Color.White.copy(alpha = 0.90f) else Color.White.copy(alpha = 0.92f),
                inactiveColor = if (blendEnabled) SliderChromeInk.copy(alpha = 0.30f) else Color.White.copy(alpha = 0.24f),
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (rightTimeMs < 0L) "-${formatLockTime(-rightTimeMs)}" else formatLockTime(rightTimeMs),
                color = if (blendEnabled) VibrantChromeInk else Color.White.copy(alpha = 0.60f),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                style = TextStyle(fontFeatureSettings = "tnum"),
                modifier = Modifier.vibrantChrome(blendEnabled),
            )
        }

        Spacer(Modifier.height(8.dp))

        // Transport bar: Blended Star | Previous | Play/Pause | Next | Synced Lyrics
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            // Favorite Star button (blended chrome per BitChord v1.12 b6d4a367)
            LockIconButton(
                onClick = onToggleLike,
                size = 38.dp,
                contentDescription = if (liked) "Remove from Liked Songs" else "Add to Liked Songs",
                modifier = Modifier.vibrantChrome(blendEnabled && !liked),
            ) {
                Icon(
                    imageVector = if (liked) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                    contentDescription = null,
                    tint = when {
                        liked -> Color.White
                        blendEnabled -> VibrantChromeInk
                        else -> Color.White.copy(alpha = CHROME_FULL_ALPHA)
                    },
                    modifier = Modifier.size(24.dp),
                )
            }

            // Previous
            LockIconButton(
                onClick = onPrevious,
                size = 44.dp,
                contentDescription = "Previous track",
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_bc_previous),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(34.dp),
                )
            }

            // Play / Pause with buffering ring
            LockIconButton(
                onClick = onPlayPause,
                size = 56.dp,
                contentDescription = if (playing) "Pause" else "Play",
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (buffering) {
                        CircularProgressIndicator(
                            color = Color.White.copy(alpha = 0.72f),
                            strokeWidth = 2.2.dp,
                            modifier = Modifier.size(50.dp),
                        )
                    }
                    AnimatedContent(
                        targetState = playing,
                        transitionSpec = {
                            (fadeIn(tween(150)) + scaleIn(initialScale = 0.78f, animationSpec = tween(180)))
                                .togetherWith(fadeOut(tween(110)))
                        },
                        label = "lockPlayPause",
                    ) { isPlaying ->
                        Icon(
                            painter = painterResource(if (isPlaying) R.drawable.ic_bc_pause else R.drawable.ic_bc_play),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(44.dp),
                        )
                    }
                }
            }

            // Next
            LockIconButton(
                onClick = onNext,
                size = 44.dp,
                contentDescription = "Next track",
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_bc_next),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(34.dp),
                )
            }

            // Synced Lyrics toggle pill
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(if (lyricsOpen) Color.White.copy(alpha = 0.22f) else Color.Transparent)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = onToggleLyrics,
                    )
                    .semantics { contentDescription = "Toggle synced lyrics" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.FormatQuote,
                    contentDescription = null,
                    tint = when {
                        lyricsOpen -> Color.White
                        blendEnabled -> VibrantChromeInk
                        else -> Color.White.copy(alpha = CHROME_FULL_ALPHA)
                    },
                    modifier = Modifier
                        .size(22.dp)
                        .vibrantChrome(blendEnabled && !lyricsOpen),
                )
            }
        }
    }
}

@Composable
private fun LockIconButton(
    onClick: () -> Unit,
    size: androidx.compose.ui.unit.Dp,
    contentDescription: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val a11yLabel = contentDescription
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.86f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "lockBtnScale",
    )
    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { this.contentDescription = a11yLabel },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@OptIn(ExperimentalHazeApi::class, ExperimentalFoundationApi::class)
@Composable
private fun QuickActions(
    hazeState: HazeState,
    torchAvailable: Boolean,
    torchOn: Boolean,
    blendEnabled: Boolean,
    onToggleTorch: () -> Unit,
    onOpenApp: () -> Unit,
    onOpenCamera: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 30.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (torchAvailable) {
            CornerAction(
                hazeState = hazeState,
                icon = if (torchOn) Icons.Rounded.FlashlightOn else Icons.Rounded.FlashlightOff,
                active = torchOn,
                blendEnabled = blendEnabled,
                contentDescription = if (torchOn) "Turn off flashlight" else "Turn on flashlight",
                onClick = {
                    Haptics.tap()
                    onToggleTorch()
                },
            )
        } else {
            Spacer(Modifier.size(52.dp))
        }

        // Tap opens Revera (unlocking keyguard); long-press launches the lock-screen camera!
        CornerAction(
            hazeState = hazeState,
            icon = Icons.Rounded.OpenInNew,
            active = false,
            blendEnabled = blendEnabled,
            contentDescription = "Open Revera (hold for Camera)",
            onClick = {
                Haptics.tap()
                onOpenApp()
            },
            onLongClick = {
                Haptics.tap()
                onOpenCamera()
            },
        )
    }
}

@OptIn(ExperimentalHazeApi::class, ExperimentalFoundationApi::class)
@Composable
private fun CornerAction(
    hazeState: HazeState,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    active: Boolean,
    blendEnabled: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 1.12f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "cornerActionScale",
    )

    val surfaceModifier = if (active) {
        Modifier.background(Color.White, CircleShape)
    } else {
        Modifier
            .clip(CircleShape)
            .hazeEffect(hazeState) {
                inputScale = HazeInputScale.Fixed(0.33f)
                backgroundColor = Color.Black
                tints = listOf(HazeTint(Color(0xFF0E0E12).copy(alpha = 0.44f)))
                blurRadius = 36.dp
                noiseFactor = 0f
            }
            .border(0.8.dp, CardBorder, CircleShape)
    }

    val a11yLabel = contentDescription
    Box(
        modifier = Modifier
            .size(52.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .then(surfaceModifier)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .semantics { this.contentDescription = a11yLabel },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = when {
                active -> Color.Black
                blendEnabled -> VibrantChromeInk
                else -> Color.White.copy(alpha = 0.88f)
            },
            modifier = Modifier
                .size(22.dp)
                .vibrantChrome(blendEnabled && !active),
        )
    }
}

private fun formatLockTime(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1_000L)
    val hrs = totalSec / 3_600L
    val mins = (totalSec % 3_600L) / 60L
    val secs = totalSec % 60L
    return if (hrs > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(Locale.US, "%d:%02d", mins, secs)
    }
}
