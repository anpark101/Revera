/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * tv/src/main/java/com/music/bitchord/ui/tv/screens/TvDetailScreen.kt, TvDetailParts.kt,
 * TvArtistPage.kt, and components/TvSongActionsDialog.kt.
 * Modified for Revera, 2026-11.
 */
package com.music.spotui.ui.tv

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.ui.platform.LocalContext
import com.music.spotui.data.preferences.DetailSongSortPref
import com.music.spotui.data.preferences.HiddenSongs
import com.music.spotui.data.preferences.PinnedPlaylistsPref
import com.music.spotui.data.preferences.SongSortOption
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import app.myspoti.engine.R
import com.music.spotui.data.api.Response
import com.music.spotui.data.entity.AlbumsModel
import com.music.spotui.data.entity.ArtistOverviewModel
import com.music.spotui.data.entity.ContextPageModel
import com.music.spotui.data.entity.LibraryEntry
import com.music.spotui.data.entity.ShowPage
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.di.Graph
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.viewmodel.PlayerViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.NumberFormat

/** Detail destination pushed over the open TV tab. */
internal sealed interface TvPage {
    data class Songs(val entry: LibraryEntry) : TvPage
    data class Artist(val id: String, val name: String) : TvPage
    data class Show(val id: String, val name: String) : TvPage
}

internal val TvDetailCover = 188.dp

// ─────────────────────────────────────────────────────────────────────────────
// Album / Playlist / Liked Songs Detail Page (BitChord TvDetailScreen.kt)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
internal fun TvSongs(
    entry: LibraryEntry,
    onPlayed: () -> Unit,
    onLongPressSong: ((SongsModel) -> Unit)? = null,
) {
    val vm: PlayerViewModel = viewModel()
    var page by remember(entry) { mutableStateOf<ContextPageModel?>(null) }
    var failed by remember(entry) { mutableStateOf(false) }
    var attempt by remember(entry) { mutableIntStateOf(0) }

    LaunchedEffect(entry, attempt) {
        failed = false
        val uri = entry.uri.ifBlank {
            if (':' in entry.spotifyId) entry.spotifyId
            else "spotify:${if (entry.isPlaylist) "playlist" else "album"}:${entry.spotifyId}"
        }
        val id = if (uri.startsWith("spotify:")) uri.substringAfterLast(':') else uri
        try {
            withContext(Dispatchers.IO) {
                val flow = when {
                    uri == TvLikedUri -> Graph.api.getLikedPage()
                    ":album:" in uri || !entry.isPlaylist -> Graph.api.getAlbumPage(id)
                    else -> Graph.api.getPlaylistPage(id)
                }
                flow.collect { r ->
                    when (r) {
                        is Response.Success -> page = r.data
                        is Response.Loading -> Unit
                        else -> if (page == null) failed = true
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            if (page == null) failed = true
        }
    }

    val context = LocalContext.current
    val p = page
    val collectionKey = (p?.uri?.ifBlank { entry.uri } ?: entry.uri).ifBlank { entry.spotifyId }
    val sortOption = DetailSongSortPref.forCollection(collectionKey)
    when {
        failed && p == null -> TvErrorState(message = stringResource(R.string.search_failed), onRetry = { attempt++ })
        p == null -> TvShelvesLoading()
        else -> {
            val orderedTracks = remember(p.tracks, sortOption) {
                DetailSongSortPref.sortSongs(p.tracks, sortOption)
            }
            TvSongsPage(
                entry = entry,
                p = p.copy(tracks = orderedTracks),
                onPlay = {
                    val visible = orderedTracks.filterNot(HiddenSongs::isHidden)
                    val first = visible.firstOrNull()
                    if (first != null) {
                        vm.updateShuffleState(false)
                        if (playTvSong(first, p.uri, visible)) onPlayed()
                    } else if (orderedTracks.isNotEmpty()) {
                        android.widget.Toast.makeText(context, R.string.hide_song, android.widget.Toast.LENGTH_SHORT).show()
                    }
                },
                onShuffle = {
                    val visible = orderedTracks.filterNot(HiddenSongs::isHidden)
                    if (visible.isNotEmpty()) {
                        vm.updateShuffleState(true)
                        if (playTvSong(visible.random(), p.uri, visible)) onPlayed()
                    } else if (orderedTracks.isNotEmpty()) {
                        android.widget.Toast.makeText(context, R.string.hide_song, android.widget.Toast.LENGTH_SHORT).show()
                    }
                },
                onSong = { s ->
                    if (HiddenSongs.isHidden(s)) {
                        onLongPressSong?.invoke(s)
                            ?: android.widget.Toast.makeText(context, R.string.hide_song, android.widget.Toast.LENGTH_SHORT).show()
                    } else if (playTvSong(s, p.uri, orderedTracks)) {
                        onPlayed()
                    }
                },
                onLongPressSong = onLongPressSong,
            )
        }
    }
}

/**
 * BitChord's Apple Music tvOS release page: dominant-colour wash from top, cover & metadata
 * header with circular Shuffle / Play / More actions, followed by full-width hairline track rows.
 */
@Composable
internal fun TvSongsPage(
    entry: LibraryEntry,
    p: ContextPageModel,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onSong: (SongsModel) -> Unit,
    onLongPressSong: ((SongsModel) -> Unit)? = null,
) {
    val context = LocalContext.current
    val cover = p.coverUri.ifBlank { entry.coverUri }
    val name = p.name.ifBlank { entry.name }
    val numbered = p.type == "album" || (!entry.isPlaylist && ":playlist:" !in p.uri && p.uri != TvLikedUri)
    val state = rememberLazyListState()
    TvChromeScrollEffect(state)
    var showMoreDialog by remember { mutableStateOf(false) }

    val tint = animateColorAsState(
        targetValue = rememberDominantCardColor(cover, seed = name),
        animationSpec = tween(420),
        label = "releaseTint",
    )
    val nowPlaying by SongPlayer.nowPlaying
    val currentUrl = nowPlaying.uri
    val isPlaying by Graph.currentSongState.playingState
    val itemUri = p.uri.ifBlank { entry.uri }
    val collectionKey = itemUri.ifBlank { entry.spotifyId }
    val isPinned = PinnedPlaylistsPref.isPinned(itemUri)
    val sortOption = DetailSongSortPref.forCollection(collectionKey)

    val owner = p.ownerName.ifBlank { entry.subtitle }
    val countLabel = if (p.tracks.isNotEmpty()) {
        pluralStringResource(R.plurals.liked_songs_header_metadata_text, p.tracks.size, p.tracks.size)
    } else {
        ""
    }
    val totalMinutes = remember(p.tracks) { p.tracks.sumOf { it.durationMs.toLong() } / 60_000L }
    val summary = remember(p.metaLine, countLabel, totalMinutes, sortOption) {
        val base = p.metaLine.ifBlank {
            listOfNotNull(
                countLabel.takeIf { it.isNotBlank() },
                totalMinutes.takeIf { it > 0L }?.let { "$it min" },
            ).joinToString(" · ")
        }
        if (sortOption == SongSortOption.DEFAULT) base
        else listOfNotNull(base.takeIf { it.isNotBlank() }, sortOption.label).joinToString(" · ")
    }
    val cleanDescription = remember(p.description) { stripHtml(p.description) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawBehind {
                drawRect(
                    Brush.verticalGradient(
                        0f to tint.value.copy(alpha = 0.80f),
                        0.72f to Color.Transparent,
                    ),
                )
            },
    ) {
        ProvideTvComfortScrolling(top = 64.dp, bottom = 58.dp) {
            LazyColumn(
                state = state,
                contentPadding = PaddingValues(top = TvDimensions.ContentTop + 6.dp, bottom = 44.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(key = "header", contentType = "header") {
                    TvReleaseHeader(
                        title = name,
                        subtitle = owner.ifBlank { null },
                        meta = summary.ifBlank { null },
                        description = cleanDescription.ifBlank { null },
                        artworkUrl = cover,
                        hasTracks = p.tracks.isNotEmpty(),
                        onPlay = onPlay,
                        onShuffle = onShuffle,
                        onMore = { showMoreDialog = true },
                        modifier = Modifier.padding(
                            start = TvDimensions.SafeMarginHorizontal,
                            end = TvDimensions.SafeMarginHorizontal,
                            bottom = 16.dp,
                        ),
                    )
                }
                itemsIndexed(
                    items = p.tracks,
                    key = { index, track -> "${track.url}#$index" },
                    contentType = { _, _ -> "track" },
                ) { index, track ->
                    val current = currentUrl.isNotEmpty() && (track.url == currentUrl || track.spotifyTrackId.isNotEmpty() && currentUrl.endsWith(track.spotifyTrackId))
                    TvTrackLine(
                        song = track,
                        number = if (numbered) index + 1 else null,
                        isCurrent = current,
                        isPlaying = current && isPlaying,
                        showDivider = index < p.tracks.lastIndex,
                        onClick = { onSong(track) },
                        onLongClick = onLongPressSong?.let { handler -> { handler(track) } },
                        modifier = Modifier.padding(horizontal = TvDimensions.SafeMarginHorizontal),
                    )
                }
                if (p.footer.isNotEmpty()) {
                    item(key = "footer", contentType = "footer") {
                        Column(
                            modifier = Modifier.padding(
                                start = TvDimensions.SafeMarginHorizontal,
                                end = TvDimensions.SafeMarginHorizontal,
                                top = 18.dp,
                            ),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            p.footer.forEach { line ->
                                Text(text = line, style = TvType.Caption, color = TvGlass.TextTertiary)
                            }
                        }
                    }
                }
            }
        }
        if (showMoreDialog) {
            TvOverlayDialog(
                onDismissRequest = { showMoreDialog = false },
                title = name,
                message = "Pin to Library or sort tracks",
                width = 432.dp,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (itemUri.isNotBlank()) {
                        TvListRow(
                            title = if (isPinned) "Unpin from Library Top" else "Pin to Library Top",
                            leadingIcon = Icons.Rounded.PushPin,
                            onClick = {
                                PinnedPlaylistsPref.toggle(context, itemUri)
                                showMoreDialog = false
                            },
                            modifier = Modifier.tvInitialFocus(),
                        )
                    }
                    SongSortOption.entries.forEachIndexed { idx, opt ->
                        TvListRow(
                            title = "Sort: ${opt.label}",
                            trailingIcon = if (sortOption == opt) Icons.Rounded.Check else null,
                            onClick = {
                                DetailSongSortPref.set(context, collectionKey, opt)
                                showMoreDialog = false
                            },
                            modifier = if (itemUri.isBlank() && idx == 0) Modifier.tvInitialFocus() else Modifier,
                        )
                    }
                    TvDialogButton(
                        text = stringResource(R.string.tv_lyrics_done),
                        onClick = { showMoreDialog = false },
                    )
                }
            }
        }
    }
}

@Composable
internal fun TvReleaseHeader(
    title: String,
    subtitle: String?,
    meta: String?,
    description: String?,
    artworkUrl: String?,
    hasTracks: Boolean,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    modifier: Modifier = Modifier,
    onMore: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(28.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        TvArtwork(
            url = artworkUrl,
            shape = RoundedCornerShape(11.dp),
            seed = title,
            px = 640,
            modifier = Modifier
                .size(TvDetailCover)
                .shadow(24.dp, RoundedCornerShape(11.dp)),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = TvDetailCover),
            verticalArrangement = Arrangement.Bottom,
        ) {
            Text(
                text = title,
                style = TvType.LargeTitle.copy(fontSize = 31.sp, lineHeight = 36.sp, fontWeight = FontWeight.W800),
                color = TvGlass.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = subtitle,
                    style = TvType.Headline,
                    color = TvGlass.AppleRed,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!meta.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = meta,
                    style = TvType.Caption.copy(fontSize = 12.sp),
                    color = TvGlass.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!description.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = description,
                    style = TvType.Caption.copy(fontSize = 12.sp, lineHeight = 16.sp),
                    color = TvGlass.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 512.dp),
                )
            }
            if (hasTracks) {
                Spacer(modifier = Modifier.height(14.dp))
                TvActionRow(onPlay = onPlay, onShuffle = onShuffle, onMore = onMore)
            }
        }
    }
}

@Composable
internal fun TvActionRow(
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onMore: (() -> Unit)? = null,
    initialFocusPlay: Boolean = true,
) {
    val playFocus = remember { FocusRequester() }
    LaunchedEffect(initialFocusPlay) {
        if (initialFocusPlay) {
            delay(60)
            runCatching { playFocus.requestFocus() }
        }
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TvCircleButton(
            icon = Icons.Rounded.Shuffle,
            contentDescription = stringResource(R.string.immersive_shell_shuffle),
            size = 43.dp,
            iconSize = 19.dp,
            resting = TvGlass.FillStrong,
            onClick = onShuffle,
        )
        TvCircleButton(
            icon = Icons.Rounded.PlayArrow,
            contentDescription = stringResource(R.string.immersive_player_play),
            size = 56.dp,
            iconSize = 29.dp,
            resting = TvGlass.AppleRed,
            onClick = onPlay,
            modifier = Modifier.focusRequester(playFocus),
        )
        if (onMore != null) {
            TvCircleButton(
                icon = Icons.Rounded.MoreHoriz,
                contentDescription = "More",
                size = 43.dp,
                iconSize = 19.dp,
                resting = TvGlass.FillStrong,
                onClick = onMore,
            )
        }
    }
}

@Composable
internal fun TvCircleButton(
    icon: ImageVector,
    contentDescription: String,
    size: Dp,
    iconSize: Dp,
    resting: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier = modifier
            .size(size)
            .tvLift(interaction, CircleShape, focusedScale = 1.12f, elevation = 13.dp)
            .tvPlatter(interaction, resting = resting)
            .tvClick(interaction, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (focused) TvGlass.OnPlatter else Color.White,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
internal fun TvTrackLine(
    song: SongsModel,
    number: Int?,
    isCurrent: Boolean,
    isPlaying: Boolean,
    showDivider: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val isHidden = HiddenSongs.isHidden(song)
    val primary = if (focused) TvGlass.OnPlatter else TvGlass.TextPrimary
    val secondary = if (focused) TvGlass.OnPlatterSecondary else TvGlass.TextSecondary
    val showCover = number == null

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (showCover) 46.dp else 43.dp)
                .graphicsLayer { alpha = if (isHidden && !focused) 0.42f else 1f }
                .tvLift(interaction, RoundedCornerShape(10.dp), focusedScale = 1.02f, elevation = 10.dp)
                .tvPlatter(interaction, resting = Color.Transparent)
                .tvClick(interaction, onLongClick = onLongClick, onClick = onClick)
                .padding(horizontal = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            if (!showCover) {
                Box(modifier = Modifier.width(22.dp), contentAlignment = Alignment.CenterStart) {
                    if (isCurrent) {
                        TvMiniEqualizer(
                            isPlaying = isPlaying,
                            barColor = if (focused) TvGlass.OnPlatter else TvGlass.AppleRed,
                        )
                    } else {
                        Text(text = number.toString(), style = TvType.Callout, color = secondary)
                    }
                }
            } else {
                Box(modifier = Modifier.size(34.dp)) {
                    TvArtwork(
                        url = song.coverUri,
                        shape = RoundedCornerShape(5.dp),
                        seed = song.title,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (isCurrent) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(5.dp))
                                .background(Color.Black.copy(alpha = 0.50f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            TvMiniEqualizer(isPlaying = isPlaying, barColor = Color.White, maxHeight = 9.dp)
                        }
                    }
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = song.title,
                    style = TvType.Body,
                    color = if (isCurrent && !focused) TvGlass.AppleRed else primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (song.singer.isNotBlank()) {
                    Text(
                        text = song.singer,
                        style = TvType.Caption,
                        color = secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (isHidden) {
                Icon(
                    imageVector = Icons.Rounded.Block,
                    contentDescription = null,
                    tint = secondary,
                    modifier = Modifier.size(16.dp),
                )
            }

            if (song.durationMs > 0) {
                Text(text = formatMs(song.durationMs.toLong()), style = TvType.Callout, color = secondary)
            }
        }
        if (showDivider) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = if (!showCover) 48.dp else 60.dp, end = 13.dp)
                    .height(1.dp)
                    .background(if (focused) Color.Transparent else TvGlass.Hairline),
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Artist Detail Page (BitChord TvArtistPage.kt)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
internal fun TvArtist(
    page: TvPage.Artist,
    onOpen: (TvPage) -> Unit,
    onPlayed: () -> Unit,
    onLongPressSong: ((SongsModel) -> Unit)? = null,
) {
    val vm: PlayerViewModel = viewModel()
    var overview by remember(page) { mutableStateOf<ArtistOverviewModel?>(null) }
    var failed by remember(page) { mutableStateOf(false) }
    var attempt by remember(page) { mutableIntStateOf(0) }

    LaunchedEffect(page, attempt) {
        failed = false
        try {
            withContext(Dispatchers.IO) {
                Graph.api.getArtistOverview(page.name, page.id).collect { r ->
                    when (r) {
                        is Response.Success -> overview = r.data
                        is Response.Loading -> Unit
                        else -> if (overview == null) failed = true
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            if (overview == null) failed = true
        }
    }

    val o = overview
    when {
        failed && o == null -> TvErrorState(message = stringResource(R.string.search_failed), onRetry = { attempt++ })
        o == null -> TvShelvesLoading()
        else -> TvArtistPage(
            o = o,
            onOpen = onOpen,
            onLongPressSong = onLongPressSong,
            onShuffle = {
                val allSongs = o.topTracks.map { it.song }
                val visible = allSongs.filterNot(HiddenSongs::isHidden)
                if (visible.isNotEmpty()) {
                    val pick = visible.random()
                    vm.updateShuffleState(true)
                    vm.updateQueue(visible)
                    if (playTvSong(pick, "spotify:artist:${o.id}", visible)) onPlayed()
                }
            },
            onPlayTrack = { index ->
                val songs = o.topTracks.map { it.song }
                val s = songs.getOrNull(index) ?: return@TvArtistPage
                if (HiddenSongs.isHidden(s)) {
                    onLongPressSong?.invoke(s)
                    return@TvArtistPage
                }
                val visible = songs.filterNot(HiddenSongs::isHidden)
                vm.updateShuffleState(false)
                vm.updateQueue(visible)
                if (playTvSong(s, "spotify:artist:${o.id}", visible)) onPlayed()
            },
        )
    }
}

@Composable
internal fun TvArtistPage(
    o: ArtistOverviewModel,
    onOpen: (TvPage) -> Unit,
    onPlayTrack: (Int) -> Unit,
    onShuffle: (() -> Unit)? = null,
    onLongPressSong: ((SongsModel) -> Unit)? = null,
) {
    val state = rememberLazyListState()
    TvChromeScrollEffect(state)
    val heroHeight = (LocalConfiguration.current.screenHeightDp * 0.66f).dp.coerceAtLeast(310.dp)
    val nowPlaying by SongPlayer.nowPlaying
    val currentUrl = nowPlaying.uri
    val isPlaying by Graph.currentSongState.playingState

    val releases = remember(o.popularReleases) { o.popularReleases.filter { it.spotifyId.isNotBlank() } }
    val latestRelease = remember(releases) { releases.firstOrNull() }
    val topColumns = remember(o.topTracks) { o.topTracks.map { it.song }.take(16).chunked(4) }
    val appearsOn = remember(o.appearsOn) { o.appearsOn.filter { it.spotifyId.isNotBlank() } }
    val related = remember(o.relatedArtists) { o.relatedArtists.filter { it.id.isNotBlank() } }
    val bio = remember(o.biography) { stripHtml(o.biography.orEmpty()) }

    ProvideTvComfortScrolling(top = 64.dp, bottom = 58.dp) {
        LazyColumn(
            state = state,
            contentPadding = PaddingValues(bottom = 44.dp),
            verticalArrangement = Arrangement.spacedBy(TvDimensions.ShelfSpacing),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "hero", contentType = "hero") {
                TvArtistHero(
                    name = o.name,
                    artworkUrl = o.headerImage.ifBlank { o.avatarImage },
                    monthlyListeners = o.monthlyListeners,
                    height = heroHeight,
                    hasTracks = o.topTracks.isNotEmpty(),
                    onPlay = { onPlayTrack(0) },
                    onShuffle = { (onShuffle ?: { onPlayTrack(0) }).invoke() },
                )
            }

            if (latestRelease != null) {
                item(key = "latest", contentType = "latest") {
                    val albumUri = if (':' in latestRelease.spotifyId) latestRelease.spotifyId else "spotify:album:${latestRelease.spotifyId}"
                    TvLatestRelease(
                        release = latestRelease,
                        artistFallback = o.name,
                        onClick = {
                            onOpen(
                                TvPage.Songs(
                                    LibraryEntry(
                                        latestRelease.spotifyId,
                                        latestRelease.name,
                                        latestRelease.artists.ifBlank { o.name },
                                        latestRelease.coverUri,
                                        isPlaylist = false,
                                        uri = albumUri,
                                    ),
                                ),
                            )
                        },
                    )
                }
            }

            if (topColumns.isNotEmpty()) {
                item(key = "top_songs", contentType = "songs") {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        TvShelfTitle(title = stringResource(R.string.artist_popular_tracks))
                        TvRow(
                            items = topColumns,
                            key = { col -> col.first().url.ifBlank { col.first().title } },
                            spacing = 16.dp,
                            top = 10.dp,
                            bottom = 10.dp,
                        ) { colIndex, column ->
                            Column(
                                modifier = Modifier.width(304.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                column.forEachIndexed { rowIndex, song ->
                                    val absoluteIndex = colIndex * 4 + rowIndex
                                    val current = currentUrl.isNotEmpty() && song.url == currentUrl
                                    TvSongRow(
                                        song = song,
                                        isCurrent = current,
                                        isPlaying = current && isPlaying,
                                        showArtwork = true,
                                        onLongClick = onLongPressSong?.let { h -> { h(song) } },
                                        onClick = { onPlayTrack(absoluteIndex) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (releases.isNotEmpty()) {
                item(key = "releases", contentType = "shelf") {
                    TvShelf(
                        title = stringResource(R.string.popular_releases_section_title),
                        items = releases,
                        key = { it.spotifyId },
                    ) { a ->
                        val albumUri = if (':' in a.spotifyId) a.spotifyId else "spotify:album:${a.spotifyId}"
                        TvLockup(
                            title = a.name,
                            subtitle = a.year,
                            artworkUrl = a.coverUri,
                            onClick = {
                                onOpen(
                                    TvPage.Songs(
                                        LibraryEntry(a.spotifyId, a.name, a.artists.ifBlank { o.name }, a.coverUri, isPlaylist = false, uri = albumUri),
                                    ),
                                )
                            },
                        )
                    }
                }
            }

            if (appearsOn.isNotEmpty()) {
                item(key = "appears_on", contentType = "shelf") {
                    TvShelf(
                        title = "Appears On",
                        items = appearsOn,
                        key = { it.spotifyId },
                    ) { a ->
                        val albumUri = if (':' in a.spotifyId) a.spotifyId else "spotify:album:${a.spotifyId}"
                        TvLockup(
                            title = a.name,
                            subtitle = a.year.ifBlank { a.artists },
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

            if (related.isNotEmpty()) {
                item(key = "related", contentType = "shelf") {
                    TvShelf(
                        title = stringResource(R.string.fans_also_like_section_title),
                        items = related,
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

            if (bio.isNotBlank()) {
                item(key = "about", contentType = "about") {
                    TvArtistAbout(name = o.name, description = bio)
                }
            }
        }
    }
}

@Composable
private fun TvArtistHero(
    name: String,
    artworkUrl: String?,
    monthlyListeners: Long?,
    height: Dp,
    hasTracks: Boolean,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height),
    ) {
        if (!artworkUrl.isNullOrBlank()) {
            TvArtwork(
                url = artworkUrl,
                shape = RectangleShape,
                seed = name,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        drawRect(
                            brush = Brush.verticalGradient(
                                0f to Color.Black,
                                0.55f to Color.Black,
                                1f to Color.Transparent,
                            ),
                            blendMode = BlendMode.DstIn,
                        )
                    },
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(tvSeedBrush(name))
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        drawRect(
                            brush = Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.72f),
                                1f to Color.Transparent,
                            ),
                            blendMode = BlendMode.DstIn,
                        )
                    },
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    drawRect(
                        Brush.horizontalGradient(
                            0f to Color.Black.copy(alpha = 0.56f),
                            0.55f to Color.Transparent,
                        ),
                    )
                },
        )
        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = TvDimensions.SafeMarginHorizontal, vertical = 14.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 26.dp)) {
                Text(
                    text = name,
                    style = TvType.LargeTitle.copy(fontSize = 39.sp, lineHeight = 44.sp, fontWeight = FontWeight.W800),
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (monthlyListeners != null && monthlyListeners > 0) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = stringResource(R.string.monthly_listeners_text, NumberFormat.getIntegerInstance().format(monthlyListeners)),
                        style = TvType.Callout,
                        color = Color.White.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (hasTracks) {
                TvActionRow(onPlay = onPlay, onShuffle = onShuffle)
            }
        }
    }
}

@Composable
private fun TvLatestRelease(
    release: AlbumsModel,
    artistFallback: String,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val primary = if (focused) TvGlass.OnPlatter else TvGlass.TextPrimary
    val secondary = if (focused) TvGlass.OnPlatterSecondary else TvGlass.TextSecondary

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = TvDimensions.SafeMarginHorizontal),
    ) {
        Text(
            text = "Latest Release",
            style = TvType.Headline,
            color = TvGlass.TextPrimary.copy(alpha = 0.88f),
            modifier = Modifier.padding(bottom = 11.dp),
        )
        Row(
            modifier = Modifier
                .width(432.dp)
                .height(144.dp)
                .tvLift(interaction, RoundedCornerShape(13.dp), focusedScale = 1.05f, elevation = 16.dp)
                .tvPlatter(interaction, resting = TvGlass.Fill)
                .tvClick(interaction, onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvArtwork(
                url = release.coverUri,
                shape = RectangleShape,
                seed = release.name,
                modifier = Modifier
                    .fillMaxHeight()
                    .width(144.dp),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 19.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = if (release.year.isNotBlank()) "RELEASE · ${release.year}" else "LATEST RELEASE",
                    style = TvType.Caption.copy(fontWeight = FontWeight.W700, letterSpacing = 0.6.sp),
                    color = if (focused) TvGlass.OnPlatterSecondary else TvGlass.AppleRed,
                )
                Text(
                    text = release.name,
                    style = TvType.Title.copy(fontSize = 18.sp, lineHeight = 22.sp),
                    color = primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = release.artists.ifBlank { artistFallback },
                    style = TvType.Callout,
                    color = secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun TvArtistAbout(name: String, description: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = TvDimensions.SafeMarginHorizontal),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "About $name",
            style = TvType.Headline,
            color = TvGlass.TextPrimary.copy(alpha = 0.88f),
        )
        Text(
            text = description,
            style = TvType.Callout.copy(lineHeight = 19.sp),
            color = TvGlass.TextSecondary,
            maxLines = 6,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 656.dp),
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Podcast / Audiobook Show Page
// ─────────────────────────────────────────────────────────────────────────────

@Composable
internal fun TvShow(page: TvPage.Show, onPlayed: () -> Unit) {
    var show by remember(page) { mutableStateOf<ShowPage?>(null) }
    var failed by remember(page) { mutableStateOf(false) }
    var attempt by remember(page) { mutableIntStateOf(0) }

    LaunchedEffect(page, attempt) {
        failed = false
        try {
            withContext(Dispatchers.IO) {
                Graph.api.getShowPage(page.id).collect { r ->
                    when (r) {
                        is Response.Success -> show = r.data
                        is Response.Loading -> Unit
                        else -> if (show == null) failed = true
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            if (show == null) failed = true
        }
    }

    val s = show
    when {
        failed && s == null -> TvErrorState(message = stringResource(R.string.search_failed), onRetry = { attempt++ })
        s == null -> TvShelvesLoading()
        else -> TvShowPage(s) { ep ->
            SongPlayer.playSong(ep.url, contextUri = s.contextUri.ifBlank { "spotify:show:${page.id}" })
            Graph.currentSongState.updateSongState(ep.coverUri, ep.title, ep.singer, true, ep.id, 0, ep.album)
            onPlayed()
        }
    }
}

@Composable
internal fun TvShowPage(s: ShowPage, onEpisode: (SongsModel) -> Unit) {
    val cover = s.coverUri.ifBlank { s.show.coverUri }
    val state = rememberLazyListState()
    TvChromeScrollEffect(state)
    val tint = animateColorAsState(
        targetValue = rememberDominantCardColor(cover, seed = s.show.name),
        animationSpec = tween(420),
        label = "showTint",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawBehind {
                drawRect(Brush.verticalGradient(0f to tint.value.copy(alpha = 0.80f), 0.72f to Color.Transparent))
            },
    ) {
        ProvideTvComfortScrolling(top = 64.dp, bottom = 58.dp) {
            LazyColumn(
                state = state,
                contentPadding = PaddingValues(top = TvDimensions.ContentTop + 6.dp, bottom = 44.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(key = "header", contentType = "header") {
                    TvReleaseHeader(
                        title = s.show.name,
                        subtitle = s.show.publisher.ifBlank { null },
                        meta = "${s.items.size} episodes",
                        description = stripHtml(s.show.description).ifBlank { null },
                        artworkUrl = cover,
                        hasTracks = s.items.isNotEmpty(),
                        onPlay = { s.items.firstOrNull()?.let(onEpisode) },
                        onShuffle = { if (s.items.isNotEmpty()) onEpisode(s.items.random()) },
                        modifier = Modifier.padding(
                            start = TvDimensions.SafeMarginHorizontal,
                            end = TvDimensions.SafeMarginHorizontal,
                            bottom = 16.dp,
                        ),
                    )
                }
                itemsIndexed(
                    items = s.items,
                    key = { i, e -> "$i:${e.url}" },
                    contentType = { _, _ -> "episode" },
                ) { index, ep ->
                    TvTrackLine(
                        song = ep,
                        number = null,
                        isCurrent = false,
                        isPlaying = false,
                        showDivider = index < s.items.lastIndex,
                        onClick = { onEpisode(ep) },
                        modifier = Modifier.padding(horizontal = TvDimensions.SafeMarginHorizontal),
                    )
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Song Action Menu & Spotify Connect Devices (In-Window tvOS Modals)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
internal fun TvSongMenuDialog(
    song: SongsModel,
    onDismiss: () -> Unit,
    onPlayNow: () -> Unit,
    onAddToQueue: () -> Unit,
    onGoToArtist: (() -> Unit)? = null,
    onGoToAlbum: (() -> Unit)? = null,
    onToggleNotInterested: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val sleepEndsAt by SongPlayer.sleepEndsAt
    val trackId = HiddenSongs.extractTrackId(song)
    val hidden = HiddenSongs.isHidden(trackId)
    TvOverlayDialog(
        onDismissRequest = onDismiss,
        title = song.title,
        message = song.singer.ifBlank { null },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!hidden) {
                TvListRow(
                    title = stringResource(R.string.immersive_player_play),
                    leadingIcon = Icons.Rounded.PlayArrow,
                    onClick = { onPlayNow(); onDismiss() },
                    modifier = Modifier.tvInitialFocus(),
                )
                TvListRow(
                    title = "Add to Queue",
                    leadingIcon = Icons.AutoMirrored.Rounded.QueueMusic,
                    onClick = { onAddToQueue(); onDismiss() },
                )
            }
            if (trackId.isNotBlank()) {
                TvListRow(
                    title = stringResource(if (hidden) R.string.show_song_again else R.string.hide_song),
                    leadingIcon = if (hidden) Icons.Rounded.Restore else Icons.Rounded.Block,
                    onClick = {
                        if (onToggleNotInterested != null) {
                            onToggleNotInterested()
                        } else if (hidden) {
                            HiddenSongs.show(context, trackId)
                        } else {
                            SongPlayer.hideSong(song)
                        }
                        onDismiss()
                    },
                    modifier = if (hidden) Modifier.tvInitialFocus() else Modifier,
                )
            }
            if (onGoToArtist != null) {
                TvListRow(
                    title = "Go to Artist",
                    leadingIcon = Icons.Rounded.Person,
                    onClick = { onDismiss(); onGoToArtist() },
                )
            }
            if (onGoToAlbum != null) {
                TvListRow(
                    title = "Go to Album",
                    leadingIcon = Icons.Rounded.Album,
                    onClick = { onDismiss(); onGoToAlbum() },
                )
            }
            TvListRow(
                title = stringResource(R.string.tv_sleep_timer),
                value = tvSleepLabel(sleepEndsAt),
                leadingIcon = Icons.Rounded.Bedtime,
                onClick = { cycleTvSleepTimer(sleepEndsAt) },
            )
        }
    }
}

/** Spotify Connect devices rendered as an in-window tvOS modal (never a separate touch Dialog window). */
@Composable
internal fun TvDevicesDialog(onDismiss: () -> Unit) {
    var devices by remember { mutableStateOf<List<SongPlayer.ConnectDevice>?>(null) }
    LaunchedEffect(Unit) { devices = runCatching { SongPlayer.devices() }.getOrDefault(emptyList()) }
    TvOverlayDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.listen_on),
    ) {
        TvDevicesList(devices) { d ->
            SongPlayer.transferTo(d)
            onDismiss()
        }
    }
}

@Composable
internal fun TvDevicesList(
    devices: List<SongPlayer.ConnectDevice>?,
    onPick: (SongPlayer.ConnectDevice) -> Unit,
) {
    val first = remember { FocusRequester() }
    Column(
        modifier = Modifier
            .widthIn(max = 440.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xFF1C1C20))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.listen_on),
            style = TvType.Title.copy(fontSize = 18.sp),
            color = TvGlass.TextPrimary,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
        val list = devices
        if (list == null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 22.dp),
                contentAlignment = Alignment.Center,
            ) {
                TvActivityIndicator()
            }
        } else if (list.isEmpty()) {
            Text(
                text = stringResource(R.string.nothing_here),
                style = TvType.Callout,
                color = TvGlass.TextSecondary,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            )
        } else {
            list.forEachIndexed { index, d ->
                val playing = d.isActive || (d.isSelf && list.none { it.isActive })
                TvListRow(
                    title = d.name,
                    value = if (playing) "Active" else null,
                    leadingIcon = deviceIcon(d.type),
                    resting = if (playing) TvGlass.AppleRed.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.06f),
                    onClick = { onPick(d) },
                    modifier = if (index == 0) Modifier.focusRequester(first) else Modifier,
                )
            }
        }
        LaunchedEffect(list?.isNotEmpty()) {
            if (!list.isNullOrEmpty()) runCatching { delay(80); first.requestFocus() }
        }
    }
}

private fun deviceIcon(type: String): ImageVector = when (type.uppercase()) {
    "COMPUTER" -> Icons.Default.Computer
    "SMARTPHONE", "TABLET" -> Icons.Default.Smartphone
    "TV" -> Icons.Default.Tv
    "SPEAKER", "AVR", "STB", "AUDIO_DONGLE" -> Icons.Default.Speaker
    else -> Icons.Default.Cast
}

private fun stripHtml(raw: String): String =
    raw.replace(Regex("<[^>]*>"), "")
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&nbsp;", " ")
        .trim()
