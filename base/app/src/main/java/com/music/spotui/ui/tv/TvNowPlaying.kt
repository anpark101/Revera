/*
 * Adapted directly from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * tv/src/main/java/com/music/bitchord/ui/tv/TvNowPlayingScreen.kt,
 * tv/src/main/java/com/music/bitchord/ui/tv/TvNowPlayingParts.kt,
 * tv/src/main/java/com/music/bitchord/ui/tv/dialogs/TvSongActionsDialog.kt, and
 * sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/icons/BitChordIcons.kt.
 * Adapted to Revera's player state & lyrics engine, 2026-11.
 */
package com.music.spotui.ui.tv

import android.content.Context
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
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
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.data.preferences.AutoplayPref
import com.music.spotui.data.preferences.HiddenSongs
import com.music.spotui.data.preferences.TvLyricsOptimizedPref
import com.music.spotui.di.Graph
import com.music.spotui.di.NerdStats
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.components.ArtistChooser
import com.music.spotui.ui.components.LYRICS_SIZE_PRESETS
import com.music.spotui.ui.components.LyricsAppearancePrefs
import com.music.spotui.ui.components.formatLyricsOffsetMs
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

private const val CONTROLS_HIDE_MS = 5_000L
private const val SCRUB_STEP_MS = 10_000L
private const val SCRUB_COMMIT_MS = 650L
private val CoverShape = RoundedCornerShape(14.dp)

private val TV_LYRICS_COLOR_OPTIONS: List<Pair<Int, String>> = listOf(
    0 to "White",
    0xFFFDE68A.toInt() to "Gold",
    0xFFA5F3FC.toInt() to "Ocean",
    0xFFFBCFE8.toInt() to "Rose",
    0xFFBBF7D0.toInt() to "Mint",
)

private fun readTvLyricsOptimized(context: Context): Boolean =
    runCatching { TvLyricsOptimizedPref.on }.getOrDefault(true)

private fun setTvLyricsOptimized(context: Context, on: Boolean) {
    runCatching { TvLyricsOptimizedPref.set(context, on) }
        .onFailure {
            context.getSharedPreferences("settings_prefs", Context.MODE_PRIVATE)
                .edit()
                .putBoolean("tv_lyrics_optimized", on)
                .apply()
        }
}

// ─────────────────────────────────────────────────────────────────────────────
// BitChord Icons (verbatim from BitChordIcons.kt & ic_player_*.xml)
// ─────────────────────────────────────────────────────────────────────────────

private object BitChordTvIcons {
    private const val STROKE = 2.2f
    private val stroke = SolidColor(Color.Black)

    val Queue: ImageVector by lazy {
        ImageVector.Builder(
            name = "bc_queue", defaultWidth = 24.dp, defaultHeight = 24.dp,
            viewportWidth = 24f, viewportHeight = 24f,
        ).apply {
            path(stroke = stroke, strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round) {
                for (y in listOf(6f, 12f, 18f)) {
                    moveTo(8f, y)
                    lineTo(21f, y)
                }
            }
            path(fill = stroke) {
                for (y in listOf(6f, 12f, 18f)) {
                    moveTo(4.35f, y)
                    arcToRelative(1.25f, 1.25f, 0f, true, true, -2.5f, 0f)
                    arcToRelative(1.25f, 1.25f, 0f, true, true, 2.5f, 0f)
                    close()
                }
            }
        }.build()
    }

    val LyricsQuote: ImageVector by lazy {
        ImageVector.Builder(
            name = "bc_lyrics_quote", defaultWidth = 24.dp, defaultHeight = 24.dp,
            viewportWidth = 24f, viewportHeight = 24f,
        ).apply {
            path(
                stroke = stroke, strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(6f, 3.5f)
                lineTo(18f, 3.5f)
                quadTo(21f, 3.5f, 21f, 6.5f)
                lineTo(21f, 15f)
                quadTo(21f, 18f, 18f, 18f)
                lineTo(10f, 18f)
                lineTo(6f, 21f)
                lineTo(6f, 18f)
                quadTo(3f, 18f, 3f, 15f)
                lineTo(3f, 6.5f)
                quadTo(3f, 3.5f, 6f, 3.5f)
                close()
            }
            path(fill = stroke) {
                for (x in listOf(7.6f, 12.8f)) {
                    moveTo(x, 8f)
                    lineTo(x + 3f, 8f)
                    lineTo(x + 3f, 11.1f)
                    quadTo(x + 3f, 13.2f, x + 0.5f, 13.7f)
                    lineTo(x + 0.5f, 12.3f)
                    quadTo(x + 1.7f, 12f, x + 1.7f, 11f)
                    lineTo(x, 11f)
                    close()
                }
            }
        }.build()
    }

    val Star: ImageVector by lazy { star("bc_star", filled = false) }
    val StarFilled: ImageVector by lazy { star("bc_star_filled", filled = true) }

    private fun star(name: String, filled: Boolean): ImageVector =
        ImageVector.Builder(
            name = name, defaultWidth = 24.dp, defaultHeight = 24.dp,
            viewportWidth = 24f, viewportHeight = 24f,
        ).apply {
            path(
                stroke = stroke, strokeLineWidth = STROKE,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
                fill = if (filled) stroke else null,
            ) {
                moveTo(12f, 3.86f)
                lineTo(14.33f, 9.66f)
                lineTo(20.56f, 10.08f)
                lineTo(15.77f, 14.08f)
                lineTo(17.29f, 20.14f)
                lineTo(12f, 16.82f)
                lineTo(6.71f, 20.14f)
                lineTo(8.23f, 14.08f)
                lineTo(3.44f, 10.08f)
                lineTo(9.67f, 9.66f)
                close()
            }
        }.build()

    val Shuffle: ImageVector by lazy {
        ImageVector.Builder(
            name = "bc_shuffle", defaultWidth = 24.dp, defaultHeight = 24.dp,
            viewportWidth = 24f, viewportHeight = 24f,
        ).apply {
            path(
                stroke = stroke, strokeLineWidth = STROKE,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(3.4f, 7.4f); lineTo(7f, 7.4f); lineTo(16.6f, 16.6f); lineTo(20.6f, 16.6f)
                moveTo(18.1f, 14.1f); lineTo(20.6f, 16.6f); lineTo(18.1f, 19.1f)
                moveTo(3.4f, 16.6f); lineTo(7f, 16.6f); lineTo(9.8f, 13.9f)
                moveTo(13.9f, 10.1f); lineTo(16.6f, 7.4f); lineTo(20.6f, 7.4f)
                moveTo(18.1f, 4.9f); lineTo(20.6f, 7.4f); lineTo(18.1f, 9.9f)
            }
        }.build()
    }

    val Repeat: ImageVector by lazy {
        ImageVector.Builder(
            name = "bc_repeat", defaultWidth = 24.dp, defaultHeight = 24.dp,
            viewportWidth = 24f, viewportHeight = 24f,
        ).apply {
            path(
                stroke = stroke, strokeLineWidth = STROKE,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(8.6f, 7.6f)
                lineTo(15.4f, 7.6f)
                arcToRelative(4.4f, 4.4f, 0f, false, true, 0f, 8.8f)
                lineTo(8.6f, 16.4f)
                arcToRelative(4.4f, 4.4f, 0f, false, true, 0f, -8.8f)
                close()
                moveTo(13.5f, 5.7f); lineTo(15.4f, 7.6f); lineTo(13.5f, 9.5f)
                moveTo(10.5f, 14.5f); lineTo(8.6f, 16.4f); lineTo(10.5f, 18.3f)
            }
        }.build()
    }

    val Infinity: ImageVector by lazy {
        ImageVector.Builder(
            name = "bc_infinity", defaultWidth = 24.dp, defaultHeight = 24.dp,
            viewportWidth = 24f, viewportHeight = 24f,
        ).apply {
            path(
                stroke = stroke, strokeLineWidth = STROKE,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 12f)
                curveTo(10.1f, 9.1f, 8.7f, 8f, 7.1f, 8f)
                arcToRelative(4f, 4f, 0f, false, false, 0f, 8f)
                curveTo(8.7f, 16f, 10.1f, 14.9f, 12f, 12f)
                curveTo(13.9f, 9.1f, 15.3f, 8f, 16.9f, 8f)
                arcToRelative(4f, 4f, 0f, false, true, 0f, 8f)
                curveTo(15.3f, 16f, 13.9f, 14.9f, 12f, 12f)
            }
        }.build()
    }

    val MusicNote: ImageVector by lazy {
        ImageVector.Builder(
            name = "bc_music_note", defaultWidth = 24.dp, defaultHeight = 24.dp,
            viewportWidth = 24f, viewportHeight = 24f,
        ).apply {
            path(fill = stroke) {
                moveTo(4.2f, 17.7f)
                arcToRelative(2.9f, 2.5f, 0f, true, true, 5.8f, 0f)
                arcToRelative(2.9f, 2.5f, 0f, true, true, -5.8f, 0f)
                close()
                moveTo(14.2f, 15.9f)
                arcToRelative(2.9f, 2.5f, 0f, true, true, 5.8f, 0f)
                arcToRelative(2.9f, 2.5f, 0f, true, true, -5.8f, 0f)
                close()
            }
            path(
                stroke = stroke, strokeLineWidth = STROKE,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(10f, 17.7f); lineTo(10f, 6.7f)
                moveTo(20f, 15.9f); lineTo(20f, 4.9f)
                moveTo(10f, 6.7f); lineTo(20f, 4.9f)
            }
        }.build()
    }

    val PlayerPlay: ImageVector by lazy {
        ImageVector.Builder(
            name = "ic_player_play", defaultWidth = 24.dp, defaultHeight = 24.dp,
            viewportWidth = 960f, viewportHeight = 960f,
        ).addPath(
            pathData = addPathNodes("M406.6,242.0 L699.6,433.1 A56,56 0 0 1 699.6,526.9 L406.6,718.0 A56,56 0 0 1 320.0,671.0 L320.0,289.0 A56,56 0 0 1 406.6,242.0 Z"),
            fill = stroke,
        ).build()
    }

    val PlayerPause: ImageVector by lazy {
        ImageVector.Builder(
            name = "ic_player_pause", defaultWidth = 24.dp, defaultHeight = 24.dp,
            viewportWidth = 960f, viewportHeight = 960f,
        ).addPath(
            pathData = addPathNodes("M325,240 L405,240 A40,40 0 0 1 445,280 L445,680 A40,40 0 0 1 405,720 L325,720 A40,40 0 0 1 285,680 L285,280 A40,40 0 0 1 325,240 Z M555,240 L635,240 A40,40 0 0 1 675,280 L675,680 A40,40 0 0 1 635,720 L555,720 A40,40 0 0 1 515,680 L515,280 A40,40 0 0 1 555,240 Z"),
            fill = stroke,
        ).build()
    }

    val PlayerNext: ImageVector by lazy {
        ImageVector.Builder(
            name = "ic_player_next", defaultWidth = 40.dp, defaultHeight = 40.dp,
            viewportWidth = 960f, viewportHeight = 960f,
        ).addPath(
            pathData = addPathNodes("M144.5,207.9 L462.0,434.4 A56,56 0 0 1 462.0,525.6 L144.5,752.1 A56,56 0 0 1 55.9,706.5 L55.9,253.5 A56,56 0 0 1 144.5,207.9 Z M563.7,207.9 L881.3,434.4 A56,56 0 0 1 881.3,525.6 L563.7,752.1 A56,56 0 0 1 475.2,706.5 L475.2,253.5 A56,56 0 0 1 563.7,207.9 Z"),
            fill = stroke,
        ).build()
    }

    val PlayerPrevious: ImageVector by lazy {
        ImageVector.Builder(
            name = "ic_player_previous", defaultWidth = 40.dp, defaultHeight = 40.dp,
            viewportWidth = 960f, viewportHeight = 960f,
        ).addPath(
            pathData = addPathNodes("M814.2,207.9 L496.7,434.4 A56,56 0 0 0 496.7,525.6 L814.2,752.1 A56,56 0 0 0 902.7,706.5 L902.7,253.5 A56,56 0 0 0 814.2,207.9 Z M398.3,207.9 L80.7,434.4 A56,56 0 0 0 80.7,525.6 L398.3,752.1 A56,56 0 0 0 486.8,706.5 L486.8,253.5 A56,56 0 0 0 398.3,207.9 Z"),
            fill = stroke,
        ).build()
    }
}

private enum class FlashAction { Play, Pause, Next, Previous }
private data class FlashEvent(val id: Int, val action: FlashAction)

// ─────────────────────────────────────────────────────────────────────────────
// TvNowPlaying entry point & TvPlayerScreen (BitChord TvNowPlayingScreen.kt)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
internal fun TvNowPlaying(
    active: Boolean = true,
    onClose: (() -> Unit)? = null,
    onArtist: (id: String, name: String) -> Unit,
    onAlbum: ((id: String, name: String, coverUrl: String) -> Unit)? = null,
    onBlackout: () -> Unit = {},
) {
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
                .focusProperties {
                    if (!active || devices) {
                        canFocus = false
                        onEnter = { cancelFocusChange() }
                    }
                }
                .focusGroup(),
        ) {
            TvPlayerScreenContent(
                state = state,
                actions = bridge.actions,
                palette = rememberArtworkColors(state.coverUrl.ifBlank { null }),
                active = active && !devices,
                onClose = onClose,
                onArtist = {
                    scope.launch {
                        val a = ArtistChooser.artistsOf(state.trackId, state.artist)
                            .firstOrNull { it.uri.isNotBlank() } ?: return@launch
                        val id = if (a.uri.startsWith("spotify:")) a.uri.substringAfterLast(':') else a.uri
                        onArtist(id, a.name)
                    }
                },
                onAlbum = onAlbum?.let { openAlbum ->
                    val currentQueueSong = SongPlayer.engineQueue.value.current
                    val albumId = currentQueueSong?.albumId.orEmpty()
                    val albumName = state.album.ifBlank { Graph.currentSongState.album.value }
                    if (albumId.isNotBlank()) {
                        { openAlbum(albumId, albumName.ifBlank { state.title }, state.coverUrl) }
                    } else null
                },
                onDevices = { devices = true },
                onBlackout = onBlackout,
                showLyricsTuneExternal = tuneLyrics,
                onShowLyricsTuneChange = { tuneLyrics = it },
                tvOptimized = tvOptimized,
                showStandaloneLyricsTuneButton = false,
                initialFocusOnButtons = false,
            ) { queue, _, modifier ->
                if (queue) {
                    ImmersiveQueuePanel(modifier, PaddingValues(vertical = 8.dp))
                } else {
                    ImmersiveLyricsPanel(
                        modifier = modifier,
                        contentPadding = PaddingValues(vertical = 8.dp),
                        centerFocus = true,
                        tvInteractive = false,
                        tvOptimized = tvOptimized,
                        showOverlayControls = false,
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

/** Standalone entry point kept for TvScreenshotTest. */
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
    TvPlayerScreenContent(
        state = state,
        actions = actions,
        palette = palette,
        active = true,
        onClose = null,
        onArtist = onArtist,
        onAlbum = null,
        onDevices = onDevices,
        onBlackout = onBlackout,
        showLyricsTuneExternal = showLyricsTuneExternal,
        onShowLyricsTuneChange = onShowLyricsTuneChange,
        tvOptimized = tvOptimized,
        showStandaloneLyricsTuneButton = true,
        initialFocusOnButtons = true,
    ) { queue, _, modifier ->
        panel(queue, modifier)
    }
}

@Composable
private fun TvPlayerScreenContent(
    state: ImmersivePlayerState,
    actions: ImmersivePlayerActions,
    palette: MeshPalette,
    active: Boolean,
    onClose: (() -> Unit)?,
    onArtist: () -> Unit,
    onAlbum: (() -> Unit)?,
    onDevices: () -> Unit,
    onBlackout: () -> Unit,
    showLyricsTuneExternal: Boolean,
    onShowLyricsTuneChange: ((Boolean) -> Unit)?,
    tvOptimized: Boolean,
    showStandaloneLyricsTuneButton: Boolean,
    initialFocusOnButtons: Boolean,
    panel: @Composable (queue: Boolean, controlsVisible: Boolean, Modifier) -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val display = rememberTvDisplayState()

    // Keep TV screen awake while playing (BitChord TvNowPlayingScreen.kt)
    DisposableEffect(active, state.playing) {
        if (active && state.playing) {
            view.keepScreenOn = true
        }
        onDispose {
            view.keepScreenOn = false
        }
    }

    var internalLyricsTune by remember { mutableStateOf(false) }
    val lyricsTuneOpen = if (onShowLyricsTuneChange != null) showLyricsTuneExternal else internalLyricsTune
    val setLyricsTuneOpen: (Boolean) -> Unit = { open ->
        if (onShowLyricsTuneChange != null) onShowLyricsTuneChange(open) else internalLyricsTune = open
    }

    var controlsVisible by remember { mutableStateOf(true) }
    var interactionTick by remember { mutableIntStateOf(0) }
    var scrubbing by remember { mutableStateOf(false) }
    var showLyrics by remember { mutableStateOf(true) }
    var showQueue by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    var showEqDialog by remember { mutableStateOf(false) }
    var showZoomDialog by remember { mutableStateOf(false) }
    var flash by remember { mutableStateOf<FlashEvent?>(null) }
    var hasAnyFocus by remember { mutableStateOf(false) }
    var focusAssignedOnce by remember { mutableStateOf(false) }

    val overlayOpen = lyricsTuneOpen || showMore || showEqDialog || showZoomDialog

    val lyricsBtnFocus = remember { FocusRequester() }
    val scrubberFocus = remember { FocusRequester() }
    val stageFocus = remember { FocusRequester() }
    val upNextFirstFocus = remember { FocusRequester() }

    fun bumpControls() {
        controlsVisible = true
        interactionTick++
    }

    fun triggerFlash(action: FlashAction) {
        flash = FlashEvent((flash?.id ?: 0) + 1, action)
    }

    // Live playhead sampled smoothly on frame nanos while playing
    var livePositionMs by remember(state.trackId) {
        mutableLongStateOf(state.positionMs().coerceAtLeast(0L))
    }
    LaunchedEffect(state.trackId, state.playing) {
        livePositionMs = state.positionMs().coerceAtLeast(0L)
        if (!state.playing) return@LaunchedEffect
        while (isActive) {
            withFrameNanos { }
            livePositionMs = state.positionMs().coerceAtLeast(0L)
        }
    }

    // Auto-hide transport after inactivity while playing (BitChord TvNowPlayingScreen.kt)
    LaunchedEffect(controlsVisible, state.playing, showQueue, overlayOpen, scrubbing, interactionTick) {
        if (controlsVisible && state.playing && !showQueue && !overlayOpen && !scrubbing) {
            delay(CONTROLS_HIDE_MS)
            controlsVisible = false
        }
    }

    // Focus management between visible transport, Up Next, and hidden stage
    LaunchedEffect(active, controlsVisible, showQueue, overlayOpen, state.title.isBlank()) {
        if (!active || overlayOpen || state.title.isBlank()) return@LaunchedEffect
        delay(25)
        when {
            showQueue -> runCatching { upNextFirstFocus.requestFocus() }
            controlsVisible -> {
                val preferButtons = initialFocusOnButtons && !focusAssignedOnce
                focusAssignedOnce = true
                if (preferButtons) {
                    val ok = runCatching { lyricsBtnFocus.requestFocus() }.getOrDefault(false)
                    if (!ok) runCatching { scrubberFocus.requestFocus() }
                } else {
                    val ok = runCatching { scrubberFocus.requestFocus() }.getOrDefault(false)
                    if (!ok) runCatching { lyricsBtnFocus.requestFocus() }
                }
            }
            else -> runCatching { stageFocus.requestFocus() }
        }
    }

    // Self-healing watchdog if focus ever drops while staying on Now Playing
    LaunchedEffect(active, overlayOpen, state.title.isBlank(), hasAnyFocus) {
        if (!active || overlayOpen || state.title.isBlank() || hasAnyFocus) return@LaunchedEffect
        delay(120)
        if (!active || overlayOpen || state.title.isBlank() || hasAnyFocus) return@LaunchedEffect
        when {
            showQueue -> runCatching { upNextFirstFocus.requestFocus() }
            controlsVisible -> {
                val ok = runCatching { scrubberFocus.requestFocus() }.getOrDefault(false)
                if (!ok) runCatching { lyricsBtnFocus.requestFocus() }
            }
            else -> runCatching { stageFocus.requestFocus() }
        }
    }

    // Single-press Return handler: closes Up Next if open, otherwise immediately exits Now Playing
    BackHandler(enabled = active && !overlayOpen && (showQueue || onClose != null)) {
        if (showQueue) {
            showQueue = false
            bumpControls()
        } else {
            onClose?.invoke()
        }
    }

    val transportVisible = controlsVisible || showQueue
    val transportAlpha by animateFloatAsState(
        targetValue = if (transportVisible) 1f else 0f,
        animationSpec = tween(if (transportVisible) 220 else 380, easing = FastOutSlowInEasing),
        label = "transportAlpha",
    )
    val stageDim by animateFloatAsState(
        targetValue = if (showQueue) 0.12f else 1f,
        animationSpec = tween(280, easing = FastOutSlowInEasing),
        label = "stageDim",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusProperties {
                up = FocusRequester.Cancel
                if (!active) {
                    canFocus = false
                    onEnter = { cancelFocusChange() }
                }
            }
            .focusGroup()
            .onFocusChanged { hasAnyFocus = it.hasFocus }
            .onPreviewKeyEvent { event ->
                if (!active || overlayOpen) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown) {
                    val code = event.nativeKeyEvent.keyCode
                    when (code) {
                        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                        KeyEvent.KEYCODE_HEADSETHOOK -> {
                            triggerFlash(if (state.playing) FlashAction.Pause else FlashAction.Play)
                            actions.playPause()
                            true
                        }
                        KeyEvent.KEYCODE_MEDIA_PLAY -> {
                            if (!state.playing) {
                                triggerFlash(FlashAction.Play)
                                actions.playPause()
                            }
                            true
                        }
                        KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                            if (state.playing) {
                                triggerFlash(FlashAction.Pause)
                                actions.playPause()
                            }
                            true
                        }
                        KeyEvent.KEYCODE_MEDIA_NEXT -> {
                            triggerFlash(FlashAction.Next)
                            actions.next()
                            true
                        }
                        KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                            triggerFlash(FlashAction.Previous)
                            actions.previous()
                            true
                        }
                        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                            if (state.durationMs > 0L) {
                                val target = (livePositionMs + SCRUB_STEP_MS).coerceAtMost(state.durationMs)
                                livePositionMs = target
                                actions.seekTo(target)
                            }
                            bumpControls()
                            true
                        }
                        KeyEvent.KEYCODE_MEDIA_REWIND -> {
                            if (state.durationMs > 0L) {
                                val target = (livePositionMs - SCRUB_STEP_MS).coerceAtLeast(0L)
                                livePositionMs = target
                                actions.seekTo(target)
                            }
                            bumpControls()
                            true
                        }
                        else -> {
                            // When transport auto-hid, handle D-pad right at preview so the first key
                            // press NEVER drops even if focus is mid-transition.
                            if (state.title.isNotBlank() && !controlsVisible && !showQueue) {
                                when (code) {
                                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                                        showQueue = true
                                        bumpControls()
                                        true
                                    }
                                    KeyEvent.KEYCODE_DPAD_CENTER,
                                    KeyEvent.KEYCODE_ENTER,
                                    KeyEvent.KEYCODE_NUMPAD_ENTER,
                                    KeyEvent.KEYCODE_DPAD_UP -> {
                                        bumpControls()
                                        true
                                    }
                                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                                        triggerFlash(FlashAction.Previous)
                                        actions.previous()
                                        true
                                    }
                                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                        triggerFlash(FlashAction.Next)
                                        actions.next()
                                        true
                                    }
                                    else -> false
                                }
                            } else {
                                if (code != KeyEvent.KEYCODE_BACK) {
                                    interactionTick++
                                }
                                false
                            }
                        }
                    }
                } else {
                    false
                }
            },
    ) {
        // Backdrop: pure black OLED, BitChord FullArtworkBlurBackdrop, or ArtworkMeshBackdrop
        when (display.playerBackdrop) {
            TvPlayerBackdropStyle.OLED -> Unit
            TvPlayerBackdropStyle.BLUR -> {
                com.music.spotui.ui.look.FullArtworkBlurBackdrop(
                    imageUrl = state.coverUrl.ifBlank { null },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            TvPlayerBackdropStyle.MESH -> {
                com.music.spotui.ui.look.ArtworkMeshBackdrop(
                    imageUrl = state.coverUrl.ifBlank { null },
                    palette = palette,
                    trackKey = state.coverUrl,
                    portrait = false,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        if (state.title.isBlank()) {
            TvNothingPlaying(onBack = onClose)
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .focusProperties {
                        if (!active || overlayOpen) {
                            canFocus = false
                            onEnter = { cancelFocusChange() }
                        }
                    },
            ) {
                TvNowPlayingStage(
                    state = state,
                    showLyrics = showLyrics && !showQueue,
                    controlsVisible = transportVisible,
                    transportAlpha = transportAlpha,
                    stageDim = stageDim,
                    showStandaloneLyricsTuneButton = showStandaloneLyricsTuneButton && controlsVisible && showLyrics && !showQueue,
                    onOpenLyricsTune = { setLyricsTuneOpen(true) },
                    panel = panel,
                )

                // Permanently mounted hidden-controls stage focus catcher (BitChord TvNowPlayingScreen.kt)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .focusRequester(stageFocus)
                        .focusProperties {
                            if (transportVisible || !active || overlayOpen) {
                                canFocus = false
                            }
                        }
                        .focusable(),
                )

                // BitChord TvTransport (bottom gradient, track info, 4 circular buttons, TvScrubber + inline TvUpNext)
                if (transportAlpha > 0.01f) {
                    TvTransport(
                        state = state,
                        actions = actions,
                        context = context,
                        positionMs = livePositionMs,
                        durationMs = state.durationMs,
                        showNerdStats = display.showNerdStats,
                        showLyrics = showLyrics,
                        showQueue = showQueue,
                        lyricsBtnFocus = lyricsBtnFocus,
                        scrubberFocus = scrubberFocus,
                        upNextFirstFocus = upNextFirstFocus,
                        onToggleLike = {
                            actions.toggleLike()
                            bumpControls()
                        },
                        onToggleLyrics = {
                            showQueue = false
                            showLyrics = !showLyrics
                            bumpControls()
                        },
                        onToggleQueue = {
                            showQueue = !showQueue
                            bumpControls()
                        },
                        onOpenMore = {
                            bumpControls()
                            showMore = true
                        },
                        onPlayPause = {
                            triggerFlash(if (state.playing) FlashAction.Pause else FlashAction.Play)
                            actions.playPause()
                            bumpControls()
                        },
                        onSeekTo = { ms ->
                            livePositionMs = ms
                            actions.seekTo(ms)
                            bumpControls()
                        },
                        onScrubbingChange = {
                            scrubbing = it
                            if (it) bumpControls()
                        },
                        onScrubberDown = {
                            showQueue = true
                            bumpControls()
                        },
                        onDismissQueue = {
                            showQueue = false
                            bumpControls()
                            runCatching { scrubberFocus.requestFocus() }
                        },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .graphicsLayer { alpha = transportAlpha }
                            .focusProperties {
                                if (!transportVisible || overlayOpen) {
                                    canFocus = false
                                    onEnter = { cancelFocusChange() }
                                }
                            },
                    )
                }

                TvFlashGlyph(
                    event = flash,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }

        if (showMore) {
            TvNowPlayingActionMenuDialog(
                state = state,
                actions = actions,
                tvOptimized = tvOptimized,
                showNerdStats = display.showNerdStats,
                onToggleTvOptimized = { setTvLyricsOptimized(context, !tvOptimized) },
                onToggleNerdStats = { TvDisplayPrefs.setShowNerdStats(context, !display.showNerdStats) },
                onOpenLyricsTune = {
                    showMore = false
                    setLyricsTuneOpen(true)
                },
                onOpenDevices = {
                    showMore = false
                    onDevices()
                },
                onOpenEqualizer = {
                    showMore = false
                    showEqDialog = true
                },
                onOpenZoom = {
                    showMore = false
                    showZoomDialog = true
                },
                onOpenArtist = {
                    showMore = false
                    onArtist()
                },
                onOpenAlbum = onAlbum?.let { goAlbum ->
                    {
                        showMore = false
                        goAlbum()
                    }
                },
                onBlackout = {
                    showMore = false
                    onBlackout()
                },
                onDismiss = {
                    showMore = false
                    bumpControls()
                },
            )
        }

        if (showEqDialog) {
            TvEqualizerDialog(
                onDismiss = {
                    showEqDialog = false
                    bumpControls()
                },
            )
        }

        if (showZoomDialog) {
            TvUiScaleDialog(
                currentScale = display.uiScale,
                onDismiss = {
                    showZoomDialog = false
                    bumpControls()
                },
            )
        }

        if (lyricsTuneOpen) {
            TvLyricsTuneDialog(
                onDismiss = {
                    setLyricsTuneOpen(false)
                    bumpControls()
                },
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Stage: Artwork & Lyrics (BitChord TvNowPlayingScreen.kt)
// ─────────────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TvNowPlayingStage(
    state: ImmersivePlayerState,
    showLyrics: Boolean,
    controlsVisible: Boolean,
    transportAlpha: Float,
    stageDim: Float,
    showStandaloneLyricsTuneButton: Boolean,
    onOpenLyricsTune: () -> Unit,
    panel: @Composable (queue: Boolean, controlsVisible: Boolean, Modifier) -> Unit,
) {
    val density = LocalDensity.current
    val split by animateFloatAsState(
        targetValue = if (showLyrics) 1f else 0f,
        animationSpec = tween(420, easing = FastOutSlowInEasing),
        label = "stageSplit",
    )
    val liftForTransport by animateFloatAsState(
        targetValue = if (transportAlpha > 0.5f) 1f else 0f,
        animationSpec = tween(380, easing = FastOutSlowInEasing),
        label = "coverLift",
    )
    val idleCaptionAlpha by animateFloatAsState(
        targetValue = if (transportAlpha < 0.15f) 1f else 0f,
        animationSpec = tween(360, easing = FastOutSlowInEasing),
        label = "idleCaption",
    )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = stageDim },
    ) {
        val soloSize = min(maxHeight * 0.64f, 326.dp)
        val sideSize = min(maxHeight * 0.56f, 278.dp)

        val soloX = (maxWidth - soloSize) / 2
        val soloY = (maxHeight - soloSize) * (0.46f - 0.10f * liftForTransport)
        val sideX = 67.dp
        val sideY = (maxHeight - sideSize) * (0.48f - 0.09f * liftForTransport)

        val x = soloX + (sideX - soloX) * split
        val y = soloY + (sideY - soloY) * split
        val scale = 1f + ((sideSize / soloSize) - 1f) * split

        if (split > 0.01f) {
            val lyricsStart = sideX + sideSize + 48.dp
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = lyricsStart, end = 58.dp)
                    .graphicsLayer {
                        alpha = split
                        compositingStrategy = CompositingStrategy.Offscreen
                    }
                    .drawWithContent {
                        drawContent()
                        if (transportAlpha > 0.01f) {
                            val clear = 1f - transportAlpha
                            drawRect(
                                brush = Brush.verticalGradient(
                                    0.0f to Color.Black,
                                    0.56f to Color.Black,
                                    0.78f to Color.Black.copy(alpha = clear),
                                    1.0f to Color.Black.copy(alpha = clear),
                                ),
                                blendMode = BlendMode.DstIn,
                            )
                        }
                    },
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .focusProperties {
                            canFocus = false
                            onEnter = { cancelFocusChange() }
                        }
                        .focusGroup(),
                ) {
                    panel(false, controlsVisible, Modifier.fillMaxSize())
                }

                if (showStandaloneLyricsTuneButton) {
                    TvTransportButton(
                        icon = Icons.Rounded.FormatSize,
                        contentDescription = stringResource(R.string.lyrics_appearance_title),
                        onClick = onOpenLyricsTune,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 18.dp),
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .size(soloSize)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    translationX = with(density) { x.toPx() }
                    translationY = with(density) { y.toPx() }
                    scaleX = scale
                    scaleY = scale
                },
        ) {
            Crossfade(state.coverUrl, animationSpec = tween(650), label = "sleeve") { url ->
                TvCover(
                    url = url,
                    shape = CoverShape,
                    seed = state.title,
                    modifier = Modifier
                        .fillMaxSize()
                        .shadow(29.dp, CoverShape),
                )
            }
        }

        // Quiet title & artist caption under the sleeve when transport hides (BitChord TvNowPlayingScreen.kt)
        if (idleCaptionAlpha > 0.01f) {
            val coverSize = soloSize * scale
            val captionTop = (y + coverSize + 13.dp).coerceAtMost(maxHeight - 54.dp)
            Column(
                modifier = Modifier
                    .width(coverSize)
                    .graphicsLayer {
                        translationX = with(density) { x.toPx() }
                        translationY = with(density) { captionTop.toPx() }
                        alpha = idleCaptionAlpha
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = state.title,
                    style = TvType.Body.copy(fontWeight = FontWeight.W600),
                    color = TvGlass.TextPrimary,
                    maxLines = 1,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .basicMarquee(iterations = Int.MAX_VALUE),
                )
                if (state.artist.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = state.artist,
                        style = TvType.Caption,
                        color = TvGlass.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Transport & Scrubber (verbatim BitChord TvNowPlayingParts.kt)
// ─────────────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TvTransport(
    state: ImmersivePlayerState,
    actions: ImmersivePlayerActions,
    context: Context,
    positionMs: Long,
    durationMs: Long,
    showNerdStats: Boolean,
    showLyrics: Boolean,
    showQueue: Boolean,
    lyricsBtnFocus: FocusRequester,
    scrubberFocus: FocusRequester,
    upNextFirstFocus: FocusRequester,
    onToggleLike: () -> Unit,
    onToggleLyrics: () -> Unit,
    onToggleQueue: () -> Unit,
    onOpenMore: () -> Unit,
    onPlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onScrubbingChange: (Boolean) -> Unit,
    onScrubberDown: () -> Unit,
    onDismissQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val downToScrubber = Modifier.focusProperties { down = scrubberFocus }
    val bottomFadeAlpha by animateFloatAsState(
        targetValue = if (showQueue) 0.90f else 0.58f,
        animationSpec = tween(240),
        label = "transportFade",
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = bottomFadeAlpha)),
                ),
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 36.dp, bottom = 31.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 67.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(23.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = state.title,
                            style = TvType.Title.copy(fontSize = 19.sp, lineHeight = 23.sp),
                            color = TvGlass.TextPrimary,
                            maxLines = 1,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE),
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = buildString {
                                append(state.artist)
                                val album = state.album.ifBlank { Graph.currentSongState.album.value }
                                if (album.isNotBlank()) {
                                    append(" — ")
                                    append(album)
                                }
                            },
                            style = TvType.Callout,
                            color = TvGlass.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        TvQualityLine(showNerdStats = showNerdStats)
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TvTransportButton(
                            icon = if (state.liked) BitChordTvIcons.StarFilled else BitChordTvIcons.Star,
                            contentDescription = if (state.liked) "Unfavorite" else "Favorite",
                            iconTint = if (state.liked) TvGlass.AppleRed else null,
                            onClick = onToggleLike,
                            modifier = downToScrubber.focusProperties { left = FocusRequester.Cancel },
                        )
                        TvTransportButton(
                            icon = BitChordTvIcons.LyricsQuote,
                            contentDescription = stringResource(R.string.immersive_player_lyrics),
                            active = showLyrics && !showQueue,
                            onClick = onToggleLyrics,
                            modifier = downToScrubber.focusRequester(lyricsBtnFocus),
                        )
                        TvTransportButton(
                            icon = BitChordTvIcons.Queue,
                            contentDescription = stringResource(R.string.immersive_player_queue),
                            active = showQueue,
                            onClick = onToggleQueue,
                            modifier = downToScrubber,
                        )
                        TvTransportButton(
                            icon = Icons.Rounded.MoreHoriz,
                            contentDescription = stringResource(R.string.immersive_player_more),
                            onClick = onOpenMore,
                            modifier = downToScrubber.focusProperties { right = FocusRequester.Cancel },
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                TvScrubber(
                    positionMs = positionMs,
                    durationMs = durationMs,
                    focusRequester = scrubberFocus,
                    onUpFocus = lyricsBtnFocus,
                    downOpen = showQueue,
                    downFocus = upNextFirstFocus,
                    onSeekTo = onSeekTo,
                    onPlayPause = onPlayPause,
                    onScrubbingChange = onScrubbingChange,
                    onDown = onScrubberDown,
                )
            }

            AnimatedVisibility(
                visible = showQueue,
                enter = expandVertically(tween(280)) + fadeIn(tween(220)),
                exit = shrinkVertically(tween(240)) + fadeOut(tween(180)),
            ) {
                TvUpNext(
                    state = state,
                    actions = actions,
                    context = context,
                    firstFocus = upNextFirstFocus,
                    scrubberFocus = scrubberFocus,
                    onDismiss = onDismissQueue,
                )
            }
        }
    }
}

@Composable
private fun TvQualityLine(showNerdStats: Boolean) {
    val stats by NerdStats.current
    val lossless = stats.isLossless
    val detail = if (showNerdStats) stats.compactLine().ifBlank { null } else null
    if (!lossless && detail == null) return

    Spacer(modifier = Modifier.height(6.dp))
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (lossless) TvNerdPill(stats.qualityBadge ?: "Lossless")
        if (detail != null) {
            Text(
                text = detail,
                style = TvType.Caption,
                color = TvGlass.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TvNerdPill(label: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(TvGlass.FillStrong)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = label,
            style = TvType.Caption.copy(fontSize = 10.sp, fontWeight = FontWeight.W600),
            color = TvGlass.TextPrimary,
        )
    }
}

@Composable
private fun TvTransportButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    iconTint: Color? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val resting = if (active) TvGlass.FillSelected else TvGlass.Fill
    val tint = iconTint ?: when {
        focused -> TvGlass.OnPlatter
        else -> TvGlass.TextPrimary
    }

    Box(
        modifier = modifier
            .size(37.dp)
            .semantics {
                this.contentDescription = contentDescription
                this.selected = active
            }
            .tvLift(interaction, CircleShape, focusedScale = 1.12f, elevation = 13.dp)
            .tvPlatter(interaction, resting = resting)
            .tvClick(interaction, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(17.dp),
        )
    }
}

/**
 * BitChord's TvScrubber: the progress bar itself is focusable; Left/Right scrub in
 * 10-second steps (committed after a short pause), Select toggles Play/Pause or
 * commits an active scrub, and Down opens Up Next.
 */
@Composable
private fun TvScrubber(
    positionMs: Long,
    durationMs: Long,
    focusRequester: FocusRequester,
    onUpFocus: FocusRequester,
    downOpen: Boolean,
    downFocus: FocusRequester,
    onSeekTo: (Long) -> Unit,
    onPlayPause: () -> Unit,
    onScrubbingChange: (Boolean) -> Unit,
    onDown: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()

    var previewMs by remember { mutableStateOf<Long?>(null) }
    var scrubBump by remember { mutableIntStateOf(0) }

    LaunchedEffect(previewMs != null) { onScrubbingChange(previewMs != null) }

    LaunchedEffect(scrubBump) {
        val target = previewMs ?: return@LaunchedEffect
        delay(SCRUB_COMMIT_MS)
        onSeekTo(target)
        previewMs = null
    }

    LaunchedEffect(focused) {
        if (!focused && previewMs != null) {
            onSeekTo(previewMs!!)
            previewMs = null
        }
    }

    val shown = previewMs ?: positionMs
    val progress = if (durationMs > 0L) (shown.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(18.dp)
                .focusRequester(focusRequester)
                .focusProperties {
                    up = onUpFocus
                    if (downOpen) down = downFocus
                    left = FocusRequester.Cancel
                    right = FocusRequester.Cancel
                }
                .semantics { contentDescription = "Seek bar" }
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when (event.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            if (durationMs > 0L) {
                                val base = previewMs ?: positionMs
                                previewMs = (base - SCRUB_STEP_MS).coerceAtLeast(0L)
                                scrubBump++
                            }
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            if (durationMs > 0L) {
                                val base = previewMs ?: positionMs
                                previewMs = (base + SCRUB_STEP_MS).coerceAtMost(durationMs)
                                scrubBump++
                            }
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_CENTER,
                        KeyEvent.KEYCODE_ENTER,
                        KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            val pending = previewMs
                            if (pending != null) {
                                previewMs = null
                                onSeekTo(pending)
                            } else {
                                onPlayPause()
                            }
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (downOpen) {
                                runCatching { downFocus.requestFocus() }
                            } else {
                                onDown()
                            }
                            true
                        }
                        else -> false
                    }
                }
                .focusable(interactionSource = interaction)
                .drawWithContent {
                    val trackHeight = if (focused) 6.dp.toPx() else 4.dp.toPx()
                    val y = size.height / 2f
                    val radius = CornerRadius(trackHeight / 2f)
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.24f),
                        topLeft = Offset(0f, y - trackHeight / 2f),
                        size = Size(size.width, trackHeight),
                        cornerRadius = radius,
                    )
                    val fillWidth = size.width * progress
                    if (fillWidth > 0f) {
                        drawRoundRect(
                            color = Color.White.copy(alpha = if (focused) 1f else 0.88f),
                            topLeft = Offset(0f, y - trackHeight / 2f),
                            size = Size(fillWidth, trackHeight),
                            cornerRadius = radius,
                        )
                    }
                    if (focused) {
                        drawCircle(
                            color = Color.White,
                            radius = 6.5.dp.toPx(),
                            center = Offset(fillWidth.coerceIn(6.5.dp.toPx(), size.width - 6.5.dp.toPx()), y),
                        )
                    }
                },
        )

        Spacer(modifier = Modifier.height(3.dp))
        TvScrubTimes(
            shownPositionMs = shown,
            durationMs = durationMs,
            scrubbing = previewMs != null,
        )
    }
}

@Composable
private fun TvScrubTimes(
    shownPositionMs: Long,
    durationMs: Long,
    scrubbing: Boolean,
) {
    val remaining = (durationMs - shownPositionMs).coerceAtLeast(0L)
    Box(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = formatTvPlayerTime(shownPositionMs),
            style = TvType.Caption.copy(fontWeight = FontWeight.W500),
            color = if (scrubbing) TvGlass.TextPrimary else TvGlass.TextSecondary,
            modifier = Modifier.align(Alignment.CenterStart),
        )
        Text(
            text = if (durationMs > 0L) "-${formatTvPlayerTime(remaining)}" else "—:—",
            style = TvType.Caption.copy(fontWeight = FontWeight.W500),
            color = TvGlass.TextSecondary,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
    }
}

private fun formatTvPlayerTime(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L)) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) "%d:%02d:%02d".format(hours, minutes, seconds) else "%d:%02d".format(minutes, seconds)
}

// ─────────────────────────────────────────────────────────────────────────────
// Up Next Queue Sheet (verbatim BitChord TvNowPlayingParts.kt)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun TvUpNext(
    state: ImmersivePlayerState,
    actions: ImmersivePlayerActions,
    context: Context,
    firstFocus: FocusRequester,
    scrubberFocus: FocusRequester,
    onDismiss: () -> Unit,
) {
    val queue by SongPlayer.engineQueue
    val upcoming = remember(queue) { (queue.queued + queue.nextUp).take(24) }
    val autoplayOn = runCatching { AutoplayPref.on }.getOrDefault(true)
    val repeatOn = state.repeatMode != ImmersiveRepeat.OFF
    val repeatOne = state.repeatMode == ImmersiveRepeat.ONE || state.repeatMode == ImmersiveRepeat.ONCE
    val shuffleFocus = remember { FocusRequester() }
    val cardFirstFocus = remember { FocusRequester() }

    val upClosesQueue = Modifier
        .focusProperties { up = scrubberFocus }
        .onPreviewKeyEvent { event ->
            if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                onDismiss()
                true
            } else {
                false
            }
        }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 18.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .focusGroup()
                .padding(horizontal = 67.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Up Next",
                style = TvType.Headline,
                color = TvGlass.TextPrimary,
                modifier = Modifier.padding(end = 10.dp),
            )
            TvPillToggle(
                icon = BitChordTvIcons.Shuffle,
                label = "Shuffle",
                active = state.shuffle,
                onClick = actions.toggleShuffle,
                modifier = upClosesQueue
                    .focusProperties {
                        left = FocusRequester.Cancel
                        if (upcoming.isNotEmpty()) down = cardFirstFocus else down = FocusRequester.Cancel
                    }
                    .focusRequester(shuffleFocus)
                    .then(if (upcoming.isEmpty()) Modifier.focusRequester(firstFocus) else Modifier),
            )
            TvPillToggle(
                icon = BitChordTvIcons.Repeat,
                label = if (repeatOne) "Repeat 1" else "Repeat",
                active = repeatOn,
                onClick = actions.cycleRepeat,
                modifier = upClosesQueue.focusProperties {
                    if (upcoming.isNotEmpty()) down = cardFirstFocus else down = FocusRequester.Cancel
                },
            )
            TvPillToggle(
                icon = BitChordTvIcons.Infinity,
                label = "AutoPlay",
                active = autoplayOn,
                onClick = { runCatching { AutoplayPref.set(context, !AutoplayPref.on) } },
                modifier = upClosesQueue.focusProperties {
                    right = FocusRequester.Cancel
                    if (upcoming.isNotEmpty()) down = cardFirstFocus else down = FocusRequester.Cancel
                },
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        if (upcoming.isEmpty()) {
            Text(
                text = "Nothing queued after this song.",
                style = TvType.Callout,
                color = TvGlass.TextSecondary,
                modifier = Modifier.padding(horizontal = 67.dp, vertical = 18.dp),
            )
        } else {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 67.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.focusProperties {
                    up = shuffleFocus
                    down = FocusRequester.Cancel
                },
            ) {
                itemsIndexed(upcoming, key = { idx, item -> "$idx:${item.uid.ifBlank { item.uri }}" }) { index, item ->
                    TvQueueCard(
                        item = item,
                        onClick = {
                            SongPlayer.skipTo(item)
                            onDismiss()
                        },
                        modifier = Modifier
                            .focusProperties {
                                up = shuffleFocus
                                down = FocusRequester.Cancel
                            }
                            .then(
                                if (index == 0) {
                                    Modifier
                                        .focusRequester(cardFirstFocus)
                                        .focusRequester(firstFocus)
                                        .focusProperties { left = FocusRequester.Cancel }
                                } else {
                                    Modifier
                                },
                            )
                            .then(
                                if (index == upcoming.lastIndex) {
                                    Modifier.focusProperties { right = FocusRequester.Cancel }
                                } else {
                                    Modifier
                                },
                            ),
                    )
                }
            }
        }
    }
}

@Composable
private fun TvPillToggle(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val resting = if (active) TvGlass.FillSelected else TvGlass.Fill
    val fg = if (focused) TvGlass.OnPlatter else TvGlass.TextPrimary

    Row(
        modifier = modifier
            .height(32.dp)
            .tvLift(interaction, CircleShape, focusedScale = 1.06f, elevation = 10.dp)
            .tvPlatter(interaction, resting = resting)
            .tvClick(interaction, onClick = onClick)
            .padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = fg, modifier = Modifier.size(14.dp))
        Text(text = label, style = TvType.Caption.copy(fontWeight = FontWeight.W600), color = fg)
    }
}

@Composable
private fun TvQueueCard(
    item: SongPlayer.QueueItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()

    Column(
        modifier = modifier
            .width(149.dp)
            .tvClick(interaction, onClick = onClick),
    ) {
        TvArtwork(
            url = item.song.coverUri,
            px = 400,
            shape = RoundedCornerShape(11.dp),
            seed = item.song.title,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .tvLift(interaction, RoundedCornerShape(11.dp), focusedScale = 1.07f, elevation = 18.dp),
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = item.song.title,
            style = TvType.CardTitle,
            color = if (focused) TvGlass.TextPrimary else TvGlass.TextPrimary.copy(alpha = 0.90f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = item.song.singer,
            style = TvType.Caption,
            color = TvGlass.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Nothing Playing & Flash Glyph (verbatim BitChord TvNowPlayingParts.kt)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun TvNothingPlaying(onBack: (() -> Unit)?) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = BitChordTvIcons.MusicNote,
            contentDescription = null,
            tint = TvGlass.TextTertiary,
            modifier = Modifier.size(51.dp),
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(text = "Not Playing", style = TvType.Title, color = TvGlass.TextPrimary)
        Spacer(modifier = Modifier.height(5.dp))
        Text(text = "Pick a song to start listening.", style = TvType.Callout, color = TvGlass.TextSecondary)
        if (onBack != null) {
            Spacer(modifier = Modifier.height(22.dp))
            TvButton(text = "Back", onClick = onBack, modifier = Modifier.tvInitialFocus())
        }
    }
}

@Composable
private fun TvFlashGlyph(event: FlashEvent?, modifier: Modifier = Modifier) {
    var visible by remember { mutableStateOf(false) }
    var action by remember { mutableStateOf(FlashAction.Play) }

    LaunchedEffect(event?.id) {
        if (event == null) return@LaunchedEffect
        action = event.action
        visible = true
        delay(560)
        visible = false
    }

    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(if (visible) 90 else 280),
        label = "flashAlpha",
    )
    val scale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.82f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
        label = "flashScale",
    )
    if (alpha < 0.01f) return

    Box(
        modifier = modifier
            .size(88.dp)
            .graphicsLayer {
                this.alpha = alpha
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.52f)),
        contentAlignment = Alignment.Center,
    ) {
        val icon = when (action) {
            FlashAction.Play -> BitChordTvIcons.PlayerPlay
            FlashAction.Pause -> BitChordTvIcons.PlayerPause
            FlashAction.Next -> BitChordTvIcons.PlayerNext
            FlashAction.Previous -> BitChordTvIcons.PlayerPrevious
        }
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = TvGlass.TextPrimary,
            modifier = Modifier.size(38.dp),
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Song Action Menu Dialog (BitChord TvSongActionMenuDialog, scrollable at any zoom)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun TvNowPlayingActionMenuDialog(
    state: ImmersivePlayerState,
    actions: ImmersivePlayerActions,
    tvOptimized: Boolean,
    showNerdStats: Boolean,
    onToggleTvOptimized: () -> Unit,
    onToggleNerdStats: () -> Unit,
    onOpenLyricsTune: () -> Unit,
    onOpenDevices: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onOpenZoom: () -> Unit,
    onOpenArtist: () -> Unit,
    onOpenAlbum: (() -> Unit)?,
    onBlackout: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sleepEndsAt by SongPlayer.sleepEndsAt

    TvOverlayDialog(
        onDismissRequest = onDismiss,
        title = state.title,
        message = state.artist.ifBlank { null },
        width = 456.dp,
    ) {
        TvArtwork(
            url = state.coverUrl,
            px = 320,
            shape = RoundedCornerShape(8.dp),
            seed = state.title,
            modifier = Modifier
                .padding(bottom = 16.dp)
                .size(72.dp),
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            TvListRow(
                title = if (state.liked) "Unlove" else "Love",
                trailingIcon = if (state.liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                modifier = Modifier.tvInitialFocus(),
                onClick = {
                    actions.toggleLike()
                    onDismiss()
                },
            )
            val currentTrackId = state.song?.let(HiddenSongs::extractTrackId)?.takeIf { it.isNotBlank() } ?: state.trackId
            if (!state.isEpisode && currentTrackId.isNotBlank()) {
                val context = LocalContext.current
                val isHidden = HiddenSongs.isHidden(currentTrackId)
                TvListRow(
                    title = stringResource(if (isHidden) R.string.show_song_again else R.string.hide_song),
                    trailingIcon = Icons.Rounded.Block,
                    onClick = {
                        if (isHidden) {
                            HiddenSongs.show(context, currentTrackId)
                        } else {
                            val targetSong = state.song?.copy(spotifyTrackId = currentTrackId) ?: SongsModel(
                                id = currentTrackId.hashCode(),
                                title = state.title,
                                album = state.album,
                                singer = state.artist,
                                coverUri = state.coverUrl,
                                url = "spotify:track:$currentTrackId",
                                spotifyTrackId = currentTrackId,
                            )
                            SongPlayer.hideSong(targetSong)
                        }
                        onDismiss()
                    },
                )
            }
            TvListRow(
                title = stringResource(R.string.lyrics_appearance_title),
                trailingIcon = Icons.Rounded.FormatSize,
                onClick = onOpenLyricsTune,
            )
            TvListRow(
                title = stringResource(R.string.listen_on),
                trailingIcon = Icons.Rounded.Devices,
                onClick = onOpenDevices,
            )
            TvListRow(
                title = "Equalizer & Audio",
                trailingIcon = Icons.Rounded.Equalizer,
                onClick = onOpenEqualizer,
            )
            TvListRow(
                title = "Go to Artist",
                trailingIcon = Icons.Rounded.Person,
                onClick = onOpenArtist,
            )
            if (onOpenAlbum != null) {
                TvListRow(
                    title = "Go to Album",
                    trailingIcon = Icons.Rounded.Album,
                    onClick = onOpenAlbum,
                )
            }
            TvListRow(
                title = stringResource(R.string.tv_sleep_timer),
                value = tvSleepLabel(sleepEndsAt),
                trailingIcon = Icons.Rounded.Bedtime,
                onClick = { cycleTvSleepTimer(sleepEndsAt) },
            )
            TvListRow(
                title = stringResource(R.string.tv_lyrics_optimize_title),
                value = if (tvOptimized) "On" else "Off",
                onClick = onToggleTvOptimized,
            )
            TvListRow(
                title = "Stats for Nerds",
                value = if (showNerdStats) "On" else "Off",
                trailingIcon = Icons.Rounded.BugReport,
                onClick = onToggleNerdStats,
            )
            TvListRow(
                title = "Interface Size (Zoom)",
                trailingIcon = Icons.Rounded.ZoomIn,
                onClick = onOpenZoom,
            )
            TvListRow(
                title = stringResource(R.string.tv_blackout_screen),
                trailingIcon = Icons.Rounded.DarkMode,
                onClick = onBlackout,
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Lyrics Size, Color & Sync Tuning Dialog (scrollable via TvOverlayDialog)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
internal fun TvLyricsTuneDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val appearance = rememberLyricsAppearance()
    val tvOptimized = readTvLyricsOptimized(context)
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { delay(45); firstFocus.requestFocus() } }

    TvOverlayDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.lyrics_appearance_title),
        width = 580.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TvDialogSwitchRow(
                title = stringResource(R.string.tv_lyrics_optimize_title),
                subtitle = stringResource(R.string.tv_lyrics_optimize_summary),
                checked = tvOptimized,
                onToggle = { setTvLyricsOptimized(context, !tvOptimized) },
            )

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
                    color = TvGlass.AppleRed,
                )
            }
            val defaultFocusIndex = LYRICS_SIZE_PRESETS.indexOf(appearance.percent).takeIf { it >= 0 } ?: 2
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LYRICS_SIZE_PRESETS.forEachIndexed { idx, p ->
                    val chosen = appearance.percent == p
                    TvTuneChip(
                        label = "${p}%",
                        selected = chosen,
                        modifier = if (idx == defaultFocusIndex) Modifier.width(68.dp).focusRequester(firstFocus) else Modifier.width(68.dp),
                        onClick = { LyricsAppearancePrefs.setPercent(context, p) },
                    )
                }
            }

            Text(
                text = stringResource(R.string.supporter_accent),
                style = TvType.Body.copy(fontWeight = FontWeight.SemiBold),
                color = Color(0xFFD5D5DC),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TV_LYRICS_COLOR_OPTIONS.forEach { (argb, label) ->
                    TvColorChip(
                        argb = argb,
                        label = label,
                        selected = appearance.argb == argb,
                        modifier = Modifier.width(96.dp),
                        onClick = { LyricsAppearancePrefs.setColor(context, argb) },
                    )
                }
            }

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
                    color = if (appearance.offsetMs == 0) TvGlass.TextSecondary else TvGlass.AppleRed,
                )
            }
            Text(
                text = stringResource(R.string.lyrics_offset_detail),
                style = TvType.Caption,
                color = TvGlass.TextSecondary,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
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
                        modifier = Modifier.width(66.dp),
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
    val sub = if (focused) TvGlass.OnPlatter.copy(alpha = 0.72f) else TvGlass.TextSecondary
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .onFocusChanged { focused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onToggle)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(text = title, style = TvType.Body.copy(fontWeight = FontWeight.SemiBold), color = fg)
            Text(text = subtitle, style = TvType.Caption, color = sub, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = TvGlass.AppleRed,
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
            selected -> TvGlass.AppleRed.copy(alpha = 0.28f)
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
                color = if (selected && !focused) TvGlass.AppleRed else Color.Transparent,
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
            selected -> TvGlass.AppleRed.copy(alpha = 0.28f)
            else -> TvGlass.FillStrong
        },
        animationSpec = tween(140),
        label = "tvTuneChipBg",
    )
    val fg = when {
        focused -> TvGlass.OnPlatter
        selected -> TvGlass.AppleRed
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
