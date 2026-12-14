/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * tv/src/main/java/com/music/bitchord/ui/tv/TvApp.kt, screens/TvHomeScreen.kt,
 * TvExploreScreen.kt, TvLibraryScreen.kt, and TvSearchScreen.kt.
 * Modified for Revera, 2026-11.
 */
package com.music.spotui.ui.tv

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import com.music.spotui.data.preferences.PinnedPlaylistsPref
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.viewmodel.compose.viewModel
import app.myspoti.api.best
import app.myspoti.engine.R
import app.myspoti.host.android.MyspotiRuntime
import com.music.spotui.data.api.Api
import com.music.spotui.data.api.Features
import com.music.spotui.data.api.ProfileCache
import com.music.spotui.data.api.Response
import com.music.spotui.data.entity.ContextPageModel
import com.music.spotui.data.entity.HomeItem
import com.music.spotui.data.entity.HomeSection
import com.music.spotui.data.entity.LibraryEntry
import com.music.spotui.data.entity.SearchResults
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.data.entity.withoutDj
import com.music.spotui.data.offline.OfflineStore
import com.music.spotui.di.Graph
import com.music.spotui.di.LocalPlayer
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.immersive.screens.BrowseTile
import com.music.spotui.ui.immersive.screens.BrowseTileCard
import com.music.spotui.ui.immersive.screens.ImmersiveNewReleasesGenre
import com.music.spotui.ui.immersive.screens.rememberBrowseTiles
import com.music.spotui.ui.viewmodel.HomeViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

object Tv {
    /** True on Android TV (leanback) devices or when UI mode is television. */
    fun isTv(context: Context): Boolean =
        (context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
}

internal const val TvLikedUri = "spotify:collection:tracks"

@Composable
internal fun rememberTvTabLabels(): Map<TvTab, String> = mapOf(
    TvTab.Home to stringResource(R.string.navigationbar_musicappitems_home_title),
    TvTab.Explore to "Explore",
    TvTab.Library to stringResource(R.string.aa_library),
    TvTab.Extensions to stringResource(R.string.extensions_title),
    TvTab.NowPlaying to stringResource(R.string.immersive_shell_now_playing),
    TvTab.Search to stringResource(R.string.navigationbar_musicappitems_search_title),
    TvTab.Settings to stringResource(R.string.tv_tab_settings),
)

/**
 * BitChord's tvOS canvas: solid dark base with a gentle radial glow from the currently
 * playing artwork in the upper right (skipped in Pure Black OLED mode).
 */
@Composable
internal fun Modifier.tvCanvas(artworkUrl: String?): Modifier {
    val palette = LocalTvColors.current
    val oled = palette === TvOledPalette
    val base = palette.background
    val glow = animateColorAsState(
        targetValue = if (oled || artworkUrl.isNullOrBlank()) Color.Transparent else rememberDominantCardColor(artworkUrl),
        animationSpec = tween(700),
        label = "tvCanvasGlow",
    )
    return drawBehind {
        drawRect(base)
        val c = glow.value
        if (c.alpha > 0.01f) {
            val w = size.width
            val h = size.height
            drawRect(
                Brush.radialGradient(
                    colors = listOf(c.copy(alpha = 0.50f), c.copy(alpha = 0.16f), Color.Transparent),
                    center = Offset(w * 0.62f, h * 0.18f),
                    radius = w.coerceAtLeast(h) * 0.90f,
                ),
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TvApp() {
    BitChordTvTheme {
        val display = rememberTvDisplayState()
        val chrome = remember { TvChrome() }
        val stateHolder = rememberSaveableStateHolder()
        var currentTab by remember { mutableStateOf(TvTab.Home) }
        var showNowPlaying by remember { mutableStateOf(false) }
        var blackout by remember { mutableStateOf(false) }
        var songMenu by remember { mutableStateOf<SongsModel?>(null) }
        var pinUnlocked by remember { mutableStateOf(display.profilePin.length != 4) }
        val pinLocked = display.profilePin.length == 4 && !pinUnlocked

        val detailStack = remember { mutableStateListOf<TvPage>() }
        val focusBeforePush = remember { mutableStateListOf<FocusRequester?>() }
        var focusToRestore by remember { mutableStateOf<FocusRequester?>(null) }
        var focusBeforePlayer by remember { mutableStateOf<FocusRequester?>(null) }
        var wasShowingNowPlaying by remember { mutableStateOf(false) }
        var enterContentTick by remember { mutableIntStateOf(0) }
        var focusBeforeModal by remember { mutableStateOf<FocusRequester?>(null) }

        val tabFocus = remember { FocusRequester() }
        val tabRequesters = remember { TvTab.entries.associateWith { FocusRequester() } }
        val contentFocus = remember { FocusRequester() }
        val detailFocus = remember { FocusRequester() }
        val homeFirstFocus = remember { FocusRequester() }
        val exploreFirstFocus = remember { FocusRequester() }
        val libraryFirstFocus = remember { FocusRequester() }
        val searchFieldFocus = remember { FocusRequester() }
        val settingsFirstFocus = remember { FocusRequester() }
        var tabHasFocus by remember { mutableStateOf(false) }

        val currentCover by Graph.currentSongState.coverUri
        val currentTitle by Graph.currentSongState.title
        val isPlaying by Graph.currentSongState.playingState
        val labels = rememberTvTabLabels()

        fun focusTab(tab: TvTab = currentTab): Boolean {
            val target = tabRequesters[tab] ?: tabFocus
            return runCatching { target.requestFocus() }.getOrDefault(false)
        }

        fun openNowPlaying() {
            if (!showNowPlaying) {
                focusBeforePlayer = chrome.lastFocused
                showNowPlaying = true
            }
        }

        fun hoverSelectTab(tab: TvTab) {
            if (tab == TvTab.NowPlaying) return
            if (currentTab != tab) {
                detailStack.clear()
                focusBeforePush.clear()
                currentTab = tab
                chrome.contentScrolled = false
                chrome.epoch++
            }
        }

        fun activateTab(tab: TvTab) {
            if (tab == TvTab.NowPlaying) {
                openNowPlaying()
                return
            }
            showNowPlaying = false
            detailStack.clear()
            focusBeforePush.clear()
            if (currentTab != tab) {
                currentTab = tab
                chrome.contentScrolled = false
                chrome.epoch++
            }
            enterContentTick++
        }

        val pushDetail: (TvPage) -> Unit = { page ->
            focusBeforePush.add(chrome.lastFocused)
            detailStack.add(page)
            chrome.contentScrolled = false
            chrome.epoch++
        }

        val onPlayed: () -> Unit = { openNowPlaying() }
        val openSongMenu: (SongsModel) -> Unit = { song ->
            focusBeforeModal = chrome.lastFocused
            songMenu = song
        }

        // Initial launch focus on the floating top capsule bar
        LaunchedEffect(pinLocked) {
            if (!pinLocked) {
                delay(60)
                focusTab(currentTab)
            }
        }

        // Returning to the tab bar brings the current page back to its top, matching BitChord's TvMainShell.
        LaunchedEffect(tabHasFocus) {
            if (tabHasFocus) {
                chrome.contentScrolled = false
                chrome.scrollToTopRequests++
            }
        }

        // Move focus into the active tab's primary control when activated from TvTopBar
        LaunchedEffect(enterContentTick) {
            if (enterContentTick == 0) return@LaunchedEffect
            delay(50)
            val target = when (currentTab) {
                TvTab.Home -> homeFirstFocus
                TvTab.Explore -> exploreFirstFocus
                TvTab.Library -> libraryFirstFocus
                TvTab.Search -> searchFieldFocus
                TvTab.Settings -> settingsFirstFocus
                else -> contentFocus
            }
            val moved = runCatching { target.requestFocus() }.getOrDefault(false)
            if (!moved) runCatching { contentFocus.requestFocus() }
        }

        // Restore previous focus (or top bar) deterministically whenever Now Playing exits
        LaunchedEffect(showNowPlaying) {
            if (showNowPlaying) {
                wasShowingNowPlaying = true
            } else if (wasShowingNowPlaying) {
                wasShowingNowPlaying = false
                delay(45)
                val prev = focusBeforePlayer
                focusBeforePlayer = null
                val restored = if (prev != null) {
                    runCatching { prev.requestFocus() }.getOrDefault(false)
                } else {
                    false
                }
                if (!restored) {
                    chrome.contentScrolled = false
                    focusTab(currentTab)
                }
            }
        }

        LaunchedEffect(focusToRestore) {
            val target = focusToRestore ?: return@LaunchedEffect
            focusToRestore = null
            delay(45)
            val ok = runCatching { target.requestFocus() }.getOrDefault(false)
            if (!ok) {
                chrome.contentScrolled = false
                focusTab(currentTab)
            }
        }

        BackHandler(enabled = blackout) { blackout = false }
        BackHandler(enabled = !blackout && songMenu != null) {
            songMenu = null
            focusToRestore = focusBeforeModal ?: chrome.lastFocused
            focusBeforeModal = null
        }
        BackHandler(enabled = !blackout && songMenu == null && !showNowPlaying && detailStack.isNotEmpty()) {
            detailStack.removeAt(detailStack.lastIndex)
            focusToRestore = focusBeforePush.removeLastOrNull()
            chrome.contentScrolled = false
            chrome.epoch++
        }
        BackHandler(
            enabled = !blackout && songMenu == null && !showNowPlaying && detailStack.isEmpty() &&
                (!tabHasFocus || currentTab != TvTab.Home),
        ) {
            if (!tabHasFocus) {
                chrome.scrollToTopRequests++
                chrome.contentScrolled = false
                if (!focusTab(currentTab) && currentTab != TvTab.Home) {
                    hoverSelectTab(TvTab.Home)
                    focusTab(TvTab.Home)
                }
            } else {
                hoverSelectTab(TvTab.Home)
                focusTab(TvTab.Home)
            }
        }

        val covered = showNowPlaying || blackout || pinLocked
        val modalOpen = songMenu != null || blackout || pinLocked
        val barVisible = !covered && (!chrome.contentScrolled || tabHasFocus)
        val barProgress by animateFloatAsState(
            targetValue = if (barVisible) 1f else 0f,
            animationSpec = if (barVisible) TvMotion.FocusEnter else TvMotion.FocusExit,
            label = "tvTopBarProgress",
        )

        val activeDetail = detailStack.lastOrNull()
        val activeTabRequester = tabRequesters[currentTab] ?: tabFocus

        Box(
            modifier = Modifier
                .fillMaxSize()
                .tvCanvas(artworkUrl = currentCover),
        ) {
            // Main browse shell scoped to LocalTvChrome (kept strictly separate from Now Playing,
            // matching BitChord's TvApp.kt so Now Playing controls never overwrite chrome.lastFocused).
            CompositionLocalProvider(LocalTvChrome provides chrome) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = if (covered) 0f else 1f }
                        .focusProperties {
                            if (covered || modalOpen) {
                                canFocus = false
                                onEnter = { cancelFocusChange() }
                            }
                        }
                        .focusGroup(),
                ) {
                    // Keep active tab mounted behind detailStack & Now Playing so scroll/focus state never resets
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = if (activeDetail == null) 1f else 0f }
                            .focusProperties {
                                if (covered || modalOpen || activeDetail != null) {
                                    canFocus = false
                                    onEnter = { cancelFocusChange() }
                                }
                            }
                            .focusGroup(),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .focusRequester(contentFocus)
                                .focusProperties { up = activeTabRequester }
                                .focusGroup(),
                        ) {
                            stateHolder.SaveableStateProvider(currentTab.name) {
                                when (currentTab) {
                                    TvTab.Home -> TvHome(
                                        onOpen = pushDetail,
                                        firstFocus = homeFirstFocus,
                                        onLongPressSong = openSongMenu,
                                    )
                                    TvTab.Explore -> TvExplore(
                                        onOpen = pushDetail,
                                        firstFocus = exploreFirstFocus,
                                    )
                                    TvTab.Library -> TvLibrary(
                                        onOpen = pushDetail,
                                        onPlayed = onPlayed,
                                        firstFocus = libraryFirstFocus,
                                        onLongPressSong = openSongMenu,
                                    )
                                    TvTab.Extensions -> TvExtensions()
                                    TvTab.Search -> TvSearch(
                                        onOpen = pushDetail,
                                        onPlayed = onPlayed,
                                        fieldFocus = searchFieldFocus,
                                        onLongPressSong = openSongMenu,
                                    )
                                    TvTab.Settings -> TvSettings(
                                        onBlackout = { blackout = true },
                                        contentFocus = settingsFirstFocus,
                                    )
                                    TvTab.NowPlaying -> Unit
                                }
                            }
                        }
                    }

                    // Detail page layer
                    if (activeDetail != null) {
                        androidx.compose.runtime.key(activeDetail) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .focusRequester(detailFocus)
                                    .focusProperties {
                                        up = activeTabRequester
                                        if (covered || modalOpen) {
                                            canFocus = false
                                            onEnter = { cancelFocusChange() }
                                        }
                                    }
                                    .focusGroup(),
                            ) {
                                when (activeDetail) {
                                    is TvPage.Songs -> TvSongs(
                                        entry = activeDetail.entry,
                                        onPlayed = onPlayed,
                                        onLongPressSong = openSongMenu,
                                    )
                                    is TvPage.Artist -> TvArtist(
                                        page = activeDetail,
                                        onOpen = pushDetail,
                                        onPlayed = onPlayed,
                                        onLongPressSong = openSongMenu,
                                    )
                                    is TvPage.Show -> TvShow(page = activeDetail, onPlayed = onPlayed)
                                }
                            }
                        }
                    }

                    // Permanently mounted TvTopBar (never unmounts, so tabFocus & focus memory never break!)
                    TvTopBar(
                        selected = currentTab,
                        labels = labels,
                        onSelect = ::activateTab,
                        onHoverSelect = ::hoverSelectTab,
                        tabFocus = tabFocus,
                        tabRequesters = tabRequesters,
                        contentFocus = if (activeDetail != null) detailFocus else contentFocus,
                        avatarUrl = ProfileCache.imageUrl,
                        autoSwitchTabs = detailStack.isEmpty(),
                        nowPlayingTitle = currentTitle.takeIf { it.isNotBlank() },
                        nowPlayingCoverUrl = currentCover.takeIf { it.isNotBlank() },
                        nowPlayingIsPlaying = isPlaying,
                        onOpenAccount = { activateTab(TvTab.Settings) },
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .zIndex(10f)
                            .graphicsLayer {
                                alpha = barProgress
                                translationY = -(1f - barProgress) * 64.dp.toPx()
                            }
                            .focusProperties {
                                if (covered || modalOpen) {
                                    canFocus = false
                                    onEnter = { cancelFocusChange() }
                                }
                            }
                            .onFocusChanged { tabHasFocus = it.hasFocus },
                    )
                }
            }

            // Now Playing overlay (outside LocalTvChrome, matching BitChord's TvApp.kt)
            AnimatedVisibility(
                visible = showNowPlaying,
                enter = fadeIn(TvMotion.ScreenEnter),
                exit = fadeOut(TvMotion.ScreenExit),
                modifier = Modifier.zIndex(15f),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .focusProperties {
                            if (!showNowPlaying || modalOpen) {
                                canFocus = false
                                onEnter = { cancelFocusChange() }
                            }
                        }
                        .focusGroup(),
                ) {
                    TvNowPlaying(
                        active = showNowPlaying && !modalOpen,
                        onClose = {
                            showNowPlaying = false
                            chrome.epoch++
                        },
                        onArtist = { id, name ->
                            showNowPlaying = false
                            detailStack.clear()
                            focusBeforePush.clear()
                            pushDetail(TvPage.Artist(id, name))
                        },
                        onAlbum = { id, name, coverUrl ->
                            showNowPlaying = false
                            detailStack.clear()
                            focusBeforePush.clear()
                            pushDetail(
                                TvPage.Songs(
                                    LibraryEntry(
                                        id,
                                        name,
                                        "",
                                        coverUrl,
                                        isPlaylist = false,
                                        uri = if (':' in id) id else "spotify:album:$id",
                                    ),
                                ),
                            )
                        },
                        onBlackout = { blackout = true },
                    )
                }
            }

            val activeSongMenu = songMenu
            if (activeSongMenu != null) {
                TvSongMenuDialog(
                    song = activeSongMenu,
                    onDismiss = {
                        songMenu = null
                        focusToRestore = focusBeforeModal ?: chrome.lastFocused
                        focusBeforeModal = null
                    },
                    onPlayNow = {
                        if (playTvSong(activeSongMenu, null, listOf(activeSongMenu))) {
                            openNowPlaying()
                        }
                    },
                    onAddToQueue = {
                        val trackId = activeSongMenu.spotifyTrackId.ifBlank {
                            activeSongMenu.url.removePrefix("spotify:track:")
                        }
                        SongPlayer.addToQueue(trackId)
                    },
                    onGoToArtist = activeSongMenu.artistIds.firstOrNull()?.takeIf { it.isNotBlank() }?.let { artistId ->
                        {
                            showNowPlaying = false
                            pushDetail(TvPage.Artist(artistId, activeSongMenu.singer.substringBefore(',').trim()))
                        }
                    },
                    onGoToAlbum = activeSongMenu.albumId.takeIf { it.isNotBlank() }?.let { albumId ->
                        {
                            showNowPlaying = false
                            pushDetail(
                                TvPage.Songs(
                                    LibraryEntry(
                                        albumId,
                                        activeSongMenu.album.ifBlank { activeSongMenu.title },
                                        activeSongMenu.singer,
                                        activeSongMenu.coverUri,
                                        isPlaylist = false,
                                        uri = if (':' in albumId) albumId else "spotify:album:$albumId",
                                    ),
                                ),
                            )
                        }
                    },
                )
            }

            if (pinLocked) {
                TvPinDialog(
                    expectedPin = display.profilePin,
                    title = "Enter Profile PIN",
                    subtitle = "Enter your 4-digit PIN to unlock Revera",
                    onSuccess = { pinUnlocked = true },
                )
            }

            if (blackout) {
                val wakeFocus = remember { FocusRequester() }
                LaunchedEffect(Unit) { runCatching { delay(50); wakeFocus.requestFocus() } }
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .pointerInput(Unit) { detectTapGestures { blackout = false } }
                        .onPreviewKeyEvent { e ->
                            if (e.type == KeyEventType.KeyDown) {
                                blackout = false
                                return@onPreviewKeyEvent true
                            }
                            false
                        }
                        .focusRequester(wakeFocus)
                        .focusable(),
                )
            }
        }
    }
}

/**
 * Standalone frame wrapper used by TvScreenshotTest: mounts BitChordTvTheme,
 * the artwork-tinted tvCanvas, and the floating TvTopBar over [page].
 */
@Composable
internal fun TvFrame(tab: TvTab, onSelect: (TvTab) -> Unit, page: @Composable () -> Unit) {
    BitChordTvTheme {
        val chrome = remember { TvChrome() }
        val labels = rememberTvTabLabels()
        val currentCover by Graph.currentSongState.coverUri
        CompositionLocalProvider(LocalTvChrome provides chrome) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .tvCanvas(artworkUrl = currentCover),
            ) {
                Box(Modifier.fillMaxSize()) { page() }
                if (tab != TvTab.NowPlaying) {
                    TvTopBar(
                        selected = tab,
                        labels = labels,
                        onSelect = onSelect,
                        avatarUrl = ProfileCache.imageUrl,
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Home Screen (BitChord TvHomeScreen.kt — Top Picks Cards + Lockup Shelves)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun TvHome(
    onOpen: (TvPage) -> Unit,
    firstFocus: FocusRequester = remember { FocusRequester() },
    @Suppress("UNUSED_PARAMETER") onLongPressSong: ((SongsModel) -> Unit)? = null,
) {
    val vm: HomeViewModel = viewModel()
    val home by vm.home.collectAsState()
    val feed = (home as? Response.Success)?.data
    when {
        feed == null && home is Response.Loading -> TvShelvesLoading()
        feed == null -> TvErrorState(message = stringResource(R.string.home_error), onRetry = { vm.retry() })
        else -> TvHomeShelves(
            greeting = feed.greeting,
            feedSections = feed.sections,
            firstFocus = firstFocus,
            autoFocusContent = false,
            onOpen = onOpen,
        )
    }
}

@Composable
internal fun TvHomeShelves(
    greeting: String,
    feedSections: List<HomeSection>,
    firstFocus: FocusRequester = remember { FocusRequester() },
    autoFocusContent: Boolean = true,
    onOpen: (TvPage) -> Unit,
) {
    val likedName = stringResource(R.string.collection_liked_songs_title)
    val homeName = stringResource(R.string.navigationbar_musicappitems_home_title)
    val sections = remember(feedSections, likedName) {
        feedSections.withoutDj()
            .map { s -> s.copy(items = s.items.filter { it.page(likedName) != null }) }
            .filter { it.items.isNotEmpty() }
    }
    val state = rememberLazyListState()
    TvChromeScrollEffect(state)

    ProvideTvFeedScrolling(anchor = TvDimensions.ContentTop + 6.dp) {
        LazyColumn(
            state = state,
            contentPadding = PaddingValues(top = TvDimensions.ContentTop + 6.dp, bottom = 44.dp),
            verticalArrangement = Arrangement.spacedBy(TvDimensions.ShelfSpacing),
            modifier = Modifier.fillMaxSize(),
        ) {
            itemsIndexed(
                items = sections,
                key = { i, s -> "$i:${s.title}" },
                contentType = { i, _ -> if (i == 0) "picks" else "shelf" },
            ) { shelfIndex, section ->
                val title = section.title.ifBlank {
                    if (shelfIndex == 0) greeting.ifBlank { "Top Picks for You" } else homeName
                }
                val isPicks = shelfIndex == 0
                val allArtists = !isPicks && section.items.all { it is HomeItem.Artist }

                Column(modifier = Modifier.fillMaxWidth()) {
                    TvShelfTitle(title = title)
                    TvRow(
                        items = section.items,
                        key = { item -> "${item.name}:${item.imageUrl}" },
                    ) { itemIndex, item ->
                        val page = item.page(likedName) ?: return@TvRow
                        val focusMod = if (shelfIndex == 0 && itemIndex == 0) Modifier.focusRequester(firstFocus) else Modifier
                        when {
                            isPicks -> TvCard(
                                title = item.name,
                                subtitle = item.subtitleText().ifBlank { null },
                                artworkUrl = item.imageUrl,
                                cardWidth = 163.dp,
                                onClick = { onOpen(page) },
                                modifier = focusMod,
                            )
                            allArtists || item is HomeItem.Artist -> TvLockup(
                                title = item.name,
                                subtitle = null,
                                artworkUrl = item.imageUrl,
                                circle = true,
                                width = 120.dp,
                                onClick = { onOpen(page) },
                                modifier = focusMod,
                            )
                            else -> TvLockup(
                                title = item.name,
                                subtitle = item.subtitleText().ifBlank { null },
                                artworkUrl = item.imageUrl,
                                width = 131.dp,
                                onClick = { onOpen(page) },
                                modifier = focusMod,
                            )
                        }
                    }
                }
            }
        }
    }

    if (autoFocusContent) {
        LaunchedEffect(sections.isNotEmpty()) {
            if (sections.isNotEmpty()) runCatching { delay(80); firstFocus.requestFocus() }
        }
    }
}

private fun HomeItem.page(likedName: String): TvPage? = when (this) {
    is HomeItem.Album -> if (id.isBlank()) null else TvPage.Songs(
        LibraryEntry(id, name, artists.ifBlank { subtitle }, imageUrl, isPlaylist = false, uri = "spotify:album:$id"),
    )
    is HomeItem.Playlist -> when {
        id == Api.HomeCache.LIKED_SONGS_ID -> TvPage.Songs(
            LibraryEntry("collection", likedName, "", imageUrl, isPlaylist = true, uri = TvLikedUri),
        )
        id.isNotBlank() -> TvPage.Songs(
            LibraryEntry(id, name, subtitle, imageUrl, isPlaylist = true, uri = "spotify:playlist:$id"),
        )
        else -> null
    }
    is HomeItem.Artist -> if (id.isBlank()) null else TvPage.Artist(id, name)
    is HomeItem.Show -> if (id.isBlank() || isEpisode || !Features.PODCASTS) null else TvPage.Show(uri.ifBlank { id }, name)
}

private fun HomeItem.subtitleText(): String = when (this) {
    is HomeItem.Album -> artists.ifBlank { subtitle }
    is HomeItem.Playlist -> subtitle
    is HomeItem.Show -> subtitle
    is HomeItem.Artist -> ""
}

// ─────────────────────────────────────────────────────────────────────────────
// Explore Screen (BitChord TvExploreScreen.kt — Browse Tiles + Category Grids)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun TvExplore(
    onOpen: (TvPage) -> Unit,
    firstFocus: FocusRequester = remember { FocusRequester() },
) {
    val tiles = rememberBrowseTiles()
    var selectedTile by remember { mutableStateOf<BrowseTile?>(null) }
    BackHandler(enabled = selectedTile != null) { selectedTile = null }

    val activeTile = selectedTile
    if (activeTile != null) {
        TvExploreCategoryPage(tile = activeTile, onOpen = onOpen)
        return
    }

    if (tiles.isEmpty()) {
        TvShelvesLoading()
        return
    }

    val gridState = rememberLazyGridState()
    TvChromeScrollEffect(gridState)

    ProvideTvComfortScrolling(top = 64.dp, bottom = 58.dp) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 184.dp),
            state = gridState,
            contentPadding = PaddingValues(
                start = TvDimensions.SafeMarginHorizontal,
                end = TvDimensions.SafeMarginHorizontal,
                top = TvDimensions.ContentTop + 10.dp,
                bottom = 44.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            itemsIndexed(tiles, key = { _, tile -> tile.key }) { index, tile ->
                val interaction = remember { MutableInteractionSource() }
                val shape = RoundedCornerShape(14.dp)
                BrowseTileCard(
                    tile = tile,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1.74f)
                        .then(if (index == 0) Modifier.focusRequester(firstFocus) else Modifier)
                        .tvLift(interaction, shape, focusedScale = 1.06f, elevation = 14.dp)
                        .tvClick(interaction) { selectedTile = tile },
                )
            }
        }
    }
}

@Composable
private fun TvExploreCategoryPage(tile: BrowseTile, onOpen: (TvPage) -> Unit) {
    var entries by remember(tile.key) { mutableStateOf<List<LibraryEntry>?>(null) }
    var failed by remember(tile.key) { mutableStateOf(false) }
    var attempt by remember(tile.key) { mutableIntStateOf(0) }

    LaunchedEffect(tile.key, attempt) {
        failed = false
        try {
            withContext(Dispatchers.IO) {
                if (tile.key == ImmersiveNewReleasesGenre) {
                    val followed = runCatching {
                        MyspotiRuntime.api.home.whatsNew(0, 40).items.map { a ->
                            val id = a.uri.substringAfterLast(':')
                            LibraryEntry(
                                spotifyId = id,
                                name = a.name,
                                subtitle = a.artists.joinToString(", ") { it.name },
                                coverUri = a.images.best(300)?.url.orEmpty(),
                                isPlaylist = false,
                                uri = a.uri.ifBlank { "spotify:album:$id" },
                            )
                        }
                    }.getOrDefault(emptyList())
                    val latest = runCatching {
                        Graph.api.newReleases().map { a ->
                            LibraryEntry(
                                spotifyId = a.spotifyId,
                                name = a.name,
                                subtitle = a.artists,
                                coverUri = a.coverUri,
                                isPlaylist = false,
                                uri = if (':' in a.spotifyId) a.spotifyId else "spotify:album:${a.spotifyId}",
                            )
                        }
                    }.getOrDefault(emptyList())
                    entries = (followed + latest).distinctBy { it.uri }
                } else {
                    Graph.repository.provideCategoryPlaylists(tile.key).collect { r ->
                        when (r) {
                            is Response.Success -> entries = r.data
                            is Response.Loading -> Unit
                            is Response.Error -> if (entries == null) failed = true
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            if (entries == null) failed = true
        }
    }

    val list = entries
    when {
        failed && list == null -> TvErrorState(message = stringResource(R.string.search_failed), onRetry = { attempt++ })
        list == null -> TvShelvesLoading()
        list.isEmpty() -> TvEmptyState(title = tile.title, message = stringResource(R.string.nothing_here))
        else -> {
            val state = rememberLazyListState()
            TvChromeScrollEffect(state)
            val rows = remember(list) { list.chunked(5) }
            val firstFocus = remember { FocusRequester() }

            ProvideTvComfortScrolling(top = 64.dp, bottom = 58.dp) {
                LazyColumn(
                    state = state,
                    contentPadding = PaddingValues(top = TvDimensions.ContentTop + 8.dp, bottom = 44.dp),
                    verticalArrangement = Arrangement.spacedBy(19.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    item(key = "title") {
                        Text(
                            text = tile.title,
                            style = TvType.LargeTitle,
                            color = TvGlass.TextPrimary,
                            modifier = Modifier.padding(horizontal = TvDimensions.SafeMarginHorizontal),
                        )
                    }
                    itemsIndexed(rows, key = { idx, _ -> "row:$idx" }) { rowIndex, row ->
                        TvGridRow(row, columns = 5) { colIndex, entry ->
                            val resolved = if (entry.uri.isNotBlank()) entry else entry.copy(
                                uri = "spotify:${if (entry.isPlaylist) "playlist" else "album"}:${entry.spotifyId}",
                            )
                            TvLockup(
                                title = resolved.name,
                                subtitle = resolved.subtitle.ifBlank { null },
                                artworkUrl = resolved.coverUri,
                                width = Dp.Unspecified,
                                onClick = { onOpen(resolved.page()) },
                                modifier = Modifier
                                    .weight(1f)
                                    .then(if (rowIndex == 0 && colIndex == 0) Modifier.focusRequester(firstFocus) else Modifier),
                            )
                        }
                    }
                }
            }
            LaunchedEffect(rows.isNotEmpty()) {
                if (rows.isNotEmpty()) runCatching { delay(60); firstFocus.requestFocus() }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Two-Pane Library Screen (BitChord TvLibraryScreen.kt)
// ─────────────────────────────────────────────────────────────────────────────

private enum class TvLibCategory { All, Playlists, Artists, Albums, LikedSongs, Podcasts, Downloaded }

private data class TvLibNavItem(val category: TvLibCategory, val label: String, val icon: ImageVector)

@Composable
private fun TvLibrary(
    onOpen: (TvPage) -> Unit,
    onPlayed: () -> Unit,
    firstFocus: FocusRequester = remember { FocusRequester() },
    onLongPressSong: ((SongsModel) -> Unit)? = null,
) {
    val context = LocalContext.current
    TvChromePinned()

    var category by remember { mutableStateOf(TvLibCategory.All) }
    var folder by remember { mutableStateOf<LibraryEntry?>(null) }
    var rootEntries by remember { mutableStateOf<List<LibraryEntry>?>(null) }
    var likedPage by remember { mutableStateOf<ContextPageModel?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    val pinnedUris = PinnedPlaylistsPref.ids

    val offlineTracks by remember {
        derivedStateOf { OfflineStore.tracks.values.sortedByDescending { it.addedAt } }
    }

    BackHandler(enabled = folder != null) { folder = null }

    LaunchedEffect(folder, attempt) {
        failed = false
        val f = folder
        try {
            withContext(Dispatchers.IO) {
                val flow = if (f == null) Graph.api.getLibraryRoot() else Graph.api.getLibraryFolder(f.folderUri)
                when (val r = flow.first { it !is Response.Loading }) {
                    is Response.Success -> {
                        val liked = LibraryEntry(
                            "collection",
                            context.getString(R.string.collection_liked_songs_title),
                            "",
                            Api.HomeCache.LIKED_COVER,
                            isPlaylist = true,
                            uri = TvLikedUri,
                        )
                        rootEntries = (if (f == null) listOf(liked) else emptyList()) +
                            r.data.filter { it.folderUri.isNotEmpty() || it.opens() }.filterNot { it.uri == TvLikedUri }
                    }
                    else -> failed = true
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            failed = true
        }
    }

    LaunchedEffect(category) {
        if (category == TvLibCategory.LikedSongs && likedPage == null) {
            runCatching {
                withContext(Dispatchers.IO) {
                    Graph.api.getLikedPage().collect { r ->
                        if (r is Response.Success) likedPage = r.data
                    }
                }
            }
        }
    }

    val navItems = remember(Features.PODCASTS) {
        buildList {
            add(TvLibNavItem(TvLibCategory.All, "Library", Icons.AutoMirrored.Rounded.QueueMusic))
            add(TvLibNavItem(TvLibCategory.Playlists, "Playlists", Icons.AutoMirrored.Rounded.PlaylistPlay))
            add(TvLibNavItem(TvLibCategory.Artists, "Artists", Icons.Rounded.Person))
            add(TvLibNavItem(TvLibCategory.Albums, "Albums", Icons.Rounded.Album))
            add(TvLibNavItem(TvLibCategory.LikedSongs, "Liked Songs", Icons.Rounded.Favorite))
            if (Features.PODCASTS) add(TvLibNavItem(TvLibCategory.Podcasts, "Podcasts", Icons.Rounded.Podcasts))
            add(TvLibNavItem(TvLibCategory.Downloaded, "Downloaded", Icons.Rounded.DownloadDone))
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val compactLibrary = maxWidth < 780.dp
        val sideMargin = if (compactLibrary) 24.dp else TvDimensions.SafeMarginHorizontal
        val sidebarWidth = if (compactLibrary) 176.dp else 228.dp
        val columnGap = if (compactLibrary) 16.dp else 29.dp
        val gridCols = if (compactLibrary) 3 else 4

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = sideMargin,
                    end = sideMargin,
                    top = TvDimensions.ContentTop + 10.dp,
                ),
            horizontalArrangement = Arrangement.spacedBy(columnGap),
        ) {
            LazyColumn(
                contentPadding = PaddingValues(top = 3.dp, bottom = 48.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier
                    .width(sidebarWidth)
                    .fillMaxHeight(),
            ) {
                items(navItems, key = { it.category }) { item ->
                    val selected = category == item.category
                    TvListRow(
                        title = item.label,
                        leadingIcon = item.icon,
                        resting = if (selected) TvGlass.FillStrong else Color.Transparent,
                        onFocused = {
                            if (category != item.category) {
                                folder = null
                                category = item.category
                            }
                        },
                        onClick = {
                            folder = null
                            category = item.category
                        },
                        modifier = if (selected) Modifier.focusRequester(firstFocus) else Modifier,
                    )
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            ) {
                val all = rootEntries
                when {
                    category == TvLibCategory.Downloaded -> TvDownloadedPane(
                        tracks = offlineTracks.map { t ->
                            SongsModel(
                                id = t.trackId.hashCode(),
                                title = t.title,
                                album = t.album,
                                singer = t.artist,
                                coverUri = t.coverUrl,
                                url = "spotify:track:${t.trackId}",
                                spotifyTrackId = t.trackId,
                                durationMs = t.durationMs.toInt(),
                            )
                        },
                        onLongPressSong = onLongPressSong,
                        onPlayIndex = { idx, shuffle ->
                            val picked = offlineTracks.getOrNull(idx)
                            if (!shuffle && picked != null && com.music.spotui.data.preferences.HiddenSongs.isHidden(picked.trackId)) {
                                onLongPressSong?.invoke(
                                    SongsModel(
                                        id = picked.trackId.hashCode(),
                                        title = picked.title,
                                        album = picked.album,
                                        singer = picked.artist,
                                        coverUri = picked.coverUrl,
                                        url = "spotify:track:${picked.trackId}",
                                        spotifyTrackId = picked.trackId,
                                        durationMs = picked.durationMs.toInt(),
                                    ),
                                )
                            } else {
                                val visible = offlineTracks.filterNot { com.music.spotui.data.preferences.HiddenSongs.isHidden(it.trackId) }
                                if (visible.isNotEmpty()) {
                                    val startIdx = if (shuffle) {
                                        visible.indices.random()
                                    } else if (picked != null) {
                                        visible.indexOfFirst { it.trackId == picked.trackId }.coerceAtLeast(0)
                                    } else 0
                                    LocalPlayer.play(
                                        visible.map(OfflineStore::toLocalTrack),
                                        startIdx,
                                        shuffle = shuffle,
                                        context = context.getString(R.string.collection_downloaded),
                                    )
                                    onPlayed()
                                } else if (offlineTracks.isNotEmpty()) {
                                    android.widget.Toast.makeText(context, R.string.hide_song, android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                    )
                    category == TvLibCategory.LikedSongs -> {
                        val lp = likedPage
                        if (lp == null) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { TvActivityIndicator() }
                        } else if (lp.tracks.isEmpty()) {
                            TvEmptyState(title = "No Liked Songs", message = "Songs you heart appear here.")
                        } else {
                            TvLibrarySongsPane(
                                title = stringResource(R.string.collection_liked_songs_title),
                                songs = lp.tracks,
                                contextUri = TvLikedUri,
                                onPlayed = onPlayed,
                                onLongPressSong = onLongPressSong,
                            )
                        }
                    }
                    failed && all == null -> TvErrorState(
                        message = stringResource(R.string.search_failed),
                        onRetry = { attempt++ },
                    )
                    all == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { TvActivityIndicator() }
                    else -> AnimatedContent(
                        targetState = category to folder,
                        transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(100)) },
                        label = "tvLibPane",
                    ) { (cat, activeFolder) ->
                        val filtered = remember(all, cat, activeFolder, pinnedUris) {
                            val base = when (cat) {
                                TvLibCategory.All -> all
                                TvLibCategory.Playlists -> all.filter { it.isPlaylist || ":playlist:" in it.uri || it.folderUri.isNotEmpty() }
                                TvLibCategory.Artists -> all.filter { ":artist:" in it.uri }
                                TvLibCategory.Albums -> all.filter { ":album:" in it.uri || (!it.isPlaylist && ":artist:" !in it.uri && ":show:" !in it.uri && it.folderUri.isEmpty()) }
                                TvLibCategory.Podcasts -> all.filter { ":show:" in it.uri || ":audiobook:" in it.uri }
                                else -> all
                            }
                            PinnedPlaylistsPref.sortPinnedFirst(base, pinnedUris) { it.uri }
                        }
                        if (filtered.isEmpty()) {
                            TvEmptyState(
                                title = activeFolder?.name ?: cat.name,
                                message = stringResource(R.string.nothing_here),
                            )
                        } else {
                            val rows = remember(filtered, gridCols) { filtered.chunked(gridCols) }
                            val gridListState = rememberLazyListState()
                            ProvideTvComfortScrolling(top = 19.dp, bottom = 36.dp) {
                                LazyColumn(
                                    state = gridListState,
                                    contentPadding = PaddingValues(top = 4.dp, bottom = 56.dp),
                                    verticalArrangement = Arrangement.spacedBy(19.dp),
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    if (activeFolder != null) {
                                        item(key = "folder_title") {
                                            Text(
                                                text = activeFolder.name,
                                                style = TvType.Title,
                                                color = TvGlass.TextPrimary,
                                            )
                                        }
                                    }
                                    itemsIndexed(rows, key = { idx, _ -> "lib:$idx" }) { _, row ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(TvDimensions.CardSpacing),
                                        ) {
                                            row.forEach { e ->
                                                val isFolder = e.folderUri.isNotEmpty()
                                                val isArtist = ":artist:" in e.uri
                                                val isPinned = e.uri.isNotBlank() && e.uri in pinnedUris
                                                val baseSubtitle = e.subtitle.ifBlank { if (isFolder) "Folder" else "" }
                                                val subtitleText = when {
                                                    isPinned && baseSubtitle.isNotBlank() -> "Pinned · $baseSubtitle"
                                                    isPinned -> "Pinned"
                                                    baseSubtitle.isNotBlank() -> baseSubtitle
                                                    else -> null
                                                }
                                                TvLockup(
                                                    title = e.name,
                                                    subtitle = subtitleText,
                                                    artworkUrl = e.coverUri,
                                                    circle = isArtist,
                                                    width = Dp.Unspecified,
                                                    overlay = if (isFolder && e.coverUri.isBlank()) {
                                                        {
                                                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                                                Icon(
                                                                    Icons.Rounded.Folder,
                                                                    contentDescription = null,
                                                                    tint = TvGlass.AppleRed,
                                                                    modifier = Modifier.fillMaxSize(0.42f),
                                                                )
                                                            }
                                                        }
                                                    } else null,
                                                    onClick = {
                                                        if (isFolder) folder = e else onOpen(e.page())
                                                    },
                                                    modifier = Modifier.weight(1f),
                                                )
                                            }
                                            repeat(gridCols - row.size) { Spacer(Modifier.weight(1f)) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TvLibrarySongsPane(
    title: String,
    songs: List<SongsModel>,
    contextUri: String,
    onPlayed: () -> Unit,
    onLongPressSong: ((SongsModel) -> Unit)?,
) {
    val nowPlaying by SongPlayer.nowPlaying
    val currentUrl = nowPlaying.uri
    val isPlaying by Graph.currentSongState.playingState

    ProvideTvComfortScrolling(top = 19.dp, bottom = 58.dp) {
        LazyColumn(
            contentPadding = PaddingValues(top = 3.dp, bottom = 44.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(text = title, style = TvType.Title, color = TvGlass.TextPrimary)
                        Text(text = "${songs.size} songs", style = TvType.Caption, color = TvGlass.TextSecondary)
                    }
                    TvActionRow(
                        initialFocusPlay = false,
                        onPlay = {
                            val visible = songs.filterNot(com.music.spotui.data.preferences.HiddenSongs::isHidden)
                            visible.firstOrNull()?.let {
                                if (playTvSong(it, contextUri, visible)) onPlayed()
                            }
                        },
                        onShuffle = {
                            val visible = songs.filterNot(com.music.spotui.data.preferences.HiddenSongs::isHidden)
                            if (visible.isNotEmpty()) {
                                if (playTvSong(visible.random(), contextUri, visible)) onPlayed()
                            }
                        },
                    )
                }
            }
            itemsIndexed(songs, key = { idx, s -> "${s.url}#$idx" }) { _, song ->
                val current = currentUrl.isNotEmpty() && song.url == currentUrl
                TvSongRow(
                    song = song,
                    isCurrent = current,
                    isPlaying = current && isPlaying,
                    showArtwork = true,
                    onLongClick = onLongPressSong?.let { h -> { h(song) } },
                    onClick = {
                        if (com.music.spotui.data.preferences.HiddenSongs.isHidden(song)) {
                            onLongPressSong?.invoke(song)
                        } else if (playTvSong(song, contextUri, songs)) {
                            onPlayed()
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun TvDownloadedPane(
    tracks: List<SongsModel>,
    onLongPressSong: ((SongsModel) -> Unit)? = null,
    onPlayIndex: (Int, Boolean) -> Unit,
) {
    if (tracks.isEmpty()) {
        TvEmptyState(title = "No Downloads", message = "Offline downloaded songs appear here.")
        return
    }
    ProvideTvComfortScrolling(top = 19.dp, bottom = 58.dp) {
        LazyColumn(
            contentPadding = PaddingValues(top = 3.dp, bottom = 44.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(text = stringResource(R.string.collection_downloaded), style = TvType.Title, color = TvGlass.TextPrimary)
                        Text(text = "${tracks.size} songs", style = TvType.Caption, color = TvGlass.TextSecondary)
                    }
                    TvActionRow(
                        initialFocusPlay = false,
                        onPlay = { onPlayIndex(0, false) },
                        onShuffle = { onPlayIndex(0, true) },
                    )
                }
            }
            itemsIndexed(tracks, key = { idx, s -> "${s.url}#$idx" }) { idx, song ->
                TvSongRow(
                    song = song,
                    showArtwork = true,
                    onLongClick = onLongPressSong?.let { h -> { h(song) } },
                    onClick = { onPlayIndex(idx, false) },
                )
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Search Screen (BitChord TvSearchScreen.kt — Centered Pill Field + Segmented)
// ─────────────────────────────────────────────────────────────────────────────

internal enum class TvSearchFilter(val label: String) {
    All("All"),
    Songs("Songs"),
    Albums("Albums"),
    Artists("Artists"),
    Playlists("Playlists"),
}

@Composable
private fun TvSearch(
    onOpen: (TvPage) -> Unit,
    onPlayed: () -> Unit,
    fieldFocus: FocusRequester = remember { FocusRequester() },
    onLongPressSong: ((SongsModel) -> Unit)? = null,
) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var query by remember { mutableStateOf("") }
    var asked by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(TvSearchFilter.All) }
    var found by remember { mutableStateOf<SearchResults?>(null) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    LaunchedEffect(query) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) {
            asked = ""
            found = null
            loading = false
            failed = false
            return@LaunchedEffect
        }
        delay(320)
        asked = trimmed
    }

    LaunchedEffect(asked) {
        if (asked.isBlank()) return@LaunchedEffect
        failed = false
        loading = found == null
        try {
            withContext(Dispatchers.IO) {
                Graph.api.searchEverything(asked).collect { r ->
                    when (r) {
                        is Response.Loading -> if (found == null) loading = true
                        is Response.Success -> {
                            found = r.data
                            loading = false
                            failed = false
                        }
                        is Response.Error -> {
                            loading = false
                            if (found == null) failed = true
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            loading = false
            if (found == null) failed = true
        }
    }

    val submitSearch = {
        val trimmed = query.trim()
        asked = trimmed
        runCatching { keyboard?.hide() }
        if (trimmed.isNotBlank()) runCatching { focusManager.moveFocus(FocusDirection.Down) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = TvDimensions.ContentTop + 8.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = TvDimensions.SafeMarginHorizontal),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TvTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = stringResource(R.string.immersive_shell_search_hint),
                leadingIcon = Icons.Rounded.Search,
                imeAction = ImeAction.Search,
                capitalization = KeyboardCapitalization.Words,
                onImeAction = { submitSearch() },
                modifier = Modifier
                    .widthIn(max = 576.dp)
                    .fillMaxWidth()
                    .focusRequester(fieldFocus),
            )
            if (found != null) {
                Spacer(modifier = Modifier.height(12.dp))
                TvSegmented(
                    options = TvSearchFilter.entries.map { it.label },
                    selectedIndex = filter.ordinal,
                    onSelect = { filter = TvSearchFilter.entries[it] },
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        val f = found
        when {
            failed -> TvErrorState(
                message = stringResource(R.string.search_failed),
                onRetry = { asked = ""; asked = query.trim() },
            )
            loading && f == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                TvActivityIndicator(size = 28.dp)
            }
            f == null -> TvChromePinned()
            f.isEmpty() -> TvEmptyState(
                title = "No Results",
                message = context.getString(R.string.assisted_curation_search_empty_view_no_result_title, asked),
            )
            else -> TvSearchResults(
                f = f,
                onOpen = onOpen,
                onSong = { s ->
                    if (com.music.spotui.data.preferences.HiddenSongs.isHidden(s)) {
                        onLongPressSong?.invoke(s)
                            ?: android.widget.Toast.makeText(context, R.string.hide_song, android.widget.Toast.LENGTH_SHORT).show()
                    } else if (playTvSong(s, null, f.songs.ifEmpty { listOf(s) })) {
                        onPlayed()
                    }
                },
                filter = filter,
                topPadding = 4.dp,
                onLongPressSong = onLongPressSong,
            )
        }
    }
}

private fun SearchResults.isEmpty() =
    songs.isEmpty() && albums.isEmpty() && artists.isEmpty() && playlists.isEmpty() && (!Features.PODCASTS || shows.isEmpty())

@Composable
internal fun TvSearchResults(
    f: SearchResults,
    onOpen: (TvPage) -> Unit,
    onSong: (SongsModel) -> Unit,
    filter: TvSearchFilter = TvSearchFilter.All,
    topPadding: Dp = TvDimensions.ContentTop + 6.dp,
    onLongPressSong: ((SongsModel) -> Unit)? = null,
) {
    val state = rememberLazyListState()
    TvChromeScrollEffect(state)
    val nowPlaying by SongPlayer.nowPlaying
    val currentUrl = nowPlaying.uri
    val isPlaying by Graph.currentSongState.playingState

    val artists = remember(f.artists) { f.artists.filter { it.id.isNotBlank() } }
    val albums = remember(f.albums) { f.albums.filter { it.spotifyId.isNotBlank() } }
    val shows = remember(f.shows) { if (Features.PODCASTS) f.shows.filter { it.id.isNotBlank() } else emptyList() }

    ProvideTvComfortScrolling(top = 64.dp, bottom = 58.dp) {
        LazyColumn(
            state = state,
            contentPadding = PaddingValues(top = topPadding, bottom = 44.dp),
            verticalArrangement = Arrangement.spacedBy(TvDimensions.ShelfSpacing),
            modifier = Modifier.fillMaxSize(),
        ) {
            when (filter) {
                TvSearchFilter.All -> {
                    if (f.songs.isNotEmpty()) {
                        item(key = "songs", contentType = "songs") {
                            val columns = remember(f.songs) { f.songs.take(9).chunked(3) }
                            Column(modifier = Modifier.fillMaxWidth()) {
                                TvShelfTitle(title = stringResource(R.string.assisted_curation_search_filter_songs))
                                Spacer(modifier = Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = TvDimensions.SafeMarginHorizontal),
                                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                                ) {
                                    columns.forEach { col ->
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            col.forEach { s ->
                                                val current = currentUrl.isNotEmpty() && s.url == currentUrl
                                                TvSongRow(
                                                    song = s,
                                                    isCurrent = current,
                                                    isPlaying = current && isPlaying,
                                                    showArtwork = true,
                                                    onLongClick = onLongPressSong?.let { h -> { h(s) } },
                                                    onClick = { onSong(s) },
                                                )
                                            }
                                        }
                                    }
                                    repeat((3 - columns.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                    if (artists.isNotEmpty()) {
                        item(key = "artists", contentType = "shelf") {
                            TvShelf(
                                title = stringResource(R.string.assisted_curation_search_filter_artists),
                                items = artists,
                                key = { it.id },
                            ) { a ->
                                TvLockup(
                                    title = a.name,
                                    subtitle = null,
                                    artworkUrl = a.coverUri,
                                    circle = true,
                                    width = 120.dp,
                                    onClick = { onOpen(TvPage.Artist(a.id, a.name)) },
                                )
                            }
                        }
                    }
                    if (albums.isNotEmpty()) {
                        item(key = "albums", contentType = "shelf") {
                            TvShelf(
                                title = stringResource(R.string.assisted_curation_search_filter_albums),
                                items = albums,
                                key = { it.spotifyId },
                            ) { a ->
                                val albumUri = if (':' in a.spotifyId) a.spotifyId else "spotify:album:${a.spotifyId}"
                                TvLockup(
                                    title = a.name,
                                    subtitle = a.artists,
                                    artworkUrl = a.coverUri,
                                    onClick = {
                                        onOpen(
                                            TvPage.Songs(
                                                LibraryEntry(a.spotifyId, a.name, a.artists, a.coverUri, isPlaylist = false, uri = albumUri),
                                            ),
                                        )
                                    },
                                )
                            }
                        }
                    }
                    if (f.playlists.isNotEmpty()) {
                        item(key = "playlists", contentType = "shelf") {
                            TvShelf(
                                title = stringResource(R.string.assisted_curation_search_filter_playlists),
                                items = f.playlists,
                                key = { "${it.spotifyId}:${it.uri}" },
                            ) { e ->
                                val resolved = if (e.uri.isNotBlank()) e else e.copy(
                                    uri = if (':' in e.spotifyId) e.spotifyId else "spotify:playlist:${e.spotifyId}",
                                )
                                TvLockup(
                                    title = resolved.name,
                                    subtitle = resolved.subtitle,
                                    artworkUrl = resolved.coverUri,
                                    onClick = { onOpen(TvPage.Songs(resolved)) },
                                )
                            }
                        }
                    }
                    if (shows.isNotEmpty()) {
                        item(key = "shows", contentType = "shelf") {
                            TvShelf(
                                title = stringResource(R.string.assisted_curation_search_filter_podcasts),
                                items = shows,
                                key = { it.id },
                            ) { sh ->
                                TvLockup(
                                    title = sh.name,
                                    subtitle = sh.publisher,
                                    artworkUrl = sh.coverUri,
                                    onClick = { onOpen(TvPage.Show(sh.id, sh.name)) },
                                )
                            }
                        }
                    }
                }

                TvSearchFilter.Songs -> {
                    val rows = f.songs.chunked(3)
                    itemsIndexed(rows, key = { idx, _ -> "srow:$idx" }) { _, row ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = TvDimensions.SafeMarginHorizontal),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            row.forEach { s ->
                                val current = currentUrl.isNotEmpty() && s.url == currentUrl
                                TvSongRow(
                                    song = s,
                                    isCurrent = current,
                                    isPlaying = current && isPlaying,
                                    showArtwork = true,
                                    onLongClick = onLongPressSong?.let { h -> { h(s) } },
                                    onClick = { onSong(s) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }

                TvSearchFilter.Albums -> {
                    itemsIndexed(albums.chunked(5), key = { idx, _ -> "alrow:$idx" }) { _, row ->
                        TvGridRow(row, columns = 5) { _, a ->
                            val albumUri = if (':' in a.spotifyId) a.spotifyId else "spotify:album:${a.spotifyId}"
                            TvLockup(
                                title = a.name,
                                subtitle = a.artists,
                                artworkUrl = a.coverUri,
                                width = Dp.Unspecified,
                                onClick = {
                                    onOpen(
                                        TvPage.Songs(
                                            LibraryEntry(a.spotifyId, a.name, a.artists, a.coverUri, isPlaylist = false, uri = albumUri),
                                        ),
                                    )
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                TvSearchFilter.Artists -> {
                    itemsIndexed(artists.chunked(5), key = { idx, _ -> "arrow:$idx" }) { _, row ->
                        TvGridRow(row, columns = 5) { _, a ->
                            TvLockup(
                                title = a.name,
                                subtitle = null,
                                artworkUrl = a.coverUri,
                                circle = true,
                                width = Dp.Unspecified,
                                onClick = { onOpen(TvPage.Artist(a.id, a.name)) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                TvSearchFilter.Playlists -> {
                    itemsIndexed(f.playlists.chunked(5), key = { idx, _ -> "plrow:$idx" }) { _, row ->
                        TvGridRow(row, columns = 5) { _, e ->
                            val resolved = if (e.uri.isNotBlank()) e else e.copy(
                                uri = if (':' in e.spotifyId) e.spotifyId else "spotify:playlist:${e.spotifyId}",
                            )
                            TvLockup(
                                title = resolved.name,
                                subtitle = resolved.subtitle,
                                artworkUrl = resolved.coverUri,
                                width = Dp.Unspecified,
                                onClick = { onOpen(TvPage.Songs(resolved)) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun <T> TvGridRow(
    items: List<T>,
    columns: Int,
    content: @Composable androidx.compose.foundation.layout.RowScope.(Int, T) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = TvDimensions.SafeMarginHorizontal),
        horizontalArrangement = Arrangement.spacedBy(TvDimensions.CardSpacing),
    ) {
        items.forEachIndexed { idx, item -> content(idx, item) }
        repeat((columns - items.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f)) }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Shared Helpers
// ─────────────────────────────────────────────────────────────────────────────

private fun LibraryEntry.opens() =
    ":playlist:" in uri || ":album:" in uri || ":artist:" in uri || uri == TvLikedUri ||
        (Features.PODCASTS && (":show:" in uri || ":audiobook:" in uri))

private fun LibraryEntry.page(): TvPage = when {
    ":artist:" in uri -> TvPage.Artist(uri.substringAfterLast(':'), name)
    ":show:" in uri || ":audiobook:" in uri -> TvPage.Show(uri, name)
    else -> TvPage.Songs(this)
}

internal fun formatMs(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

internal fun playTvSong(song: SongsModel, contextUri: String?, songs: List<SongsModel>): Boolean {
    if (com.music.spotui.data.preferences.HiddenSongs.isHidden(song)) return false
    val visible = songs.filterNot(com.music.spotui.data.preferences.HiddenSongs::isHidden)
    SongPlayer.playSong(song.url, contextUri = contextUri, songs = visible.ifEmpty { listOf(song) })
    Graph.currentSongState.updateSongState(
        song.coverUri,
        song.title,
        song.singer,
        true,
        song.id,
        visible.indexOf(song).coerceAtLeast(0),
        song.album,
    )
    return true
}
