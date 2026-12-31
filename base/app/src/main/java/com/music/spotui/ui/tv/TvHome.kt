/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.tv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.myspoti.engine.R
import com.music.spotui.data.api.Api
import com.music.spotui.data.api.Features
import com.music.spotui.data.api.Response
import com.music.spotui.data.entity.HomeFeedModel
import com.music.spotui.data.entity.HomeItem
import com.music.spotui.data.entity.HomeSection
import com.music.spotui.data.entity.LibraryEntry
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.data.entity.withoutDj
import kotlinx.coroutines.delay

/**
 * TV Home content combining BitChord's tvOS Top Picks + Lockup shelves with upstream Revera's
 * playable [HomeItem.Song] track/shelf support, empty-feed retry, and 30 s delayed retry state.
 */
@Composable
internal fun TvHomeContent(
    home: Response<HomeFeedModel>,
    onRetry: () -> Unit,
    onSong: (SongsModel, List<SongsModel>) -> Unit,
    onOpen: (TvPage) -> Unit,
    firstFocus: FocusRequester = remember { FocusRequester() },
    autoFocusContent: Boolean = true,
    onLongPressSong: ((SongsModel) -> Unit)? = null,
) {
    if (home is Response.Success) {
        TvHomeShelves(
            greeting = home.data.greeting,
            feedSections = home.data.sections,
            onRetry = onRetry,
            onSong = onSong,
            onOpen = onOpen,
            firstFocus = firstFocus,
            autoFocusContent = autoFocusContent,
            onLongPressSong = onLongPressSong,
        )
        return
    }
    // Keep the remote focused on Retry during the ViewModel's background retries.
    // A late success still replaces this screen, without cancelling the in-flight request.
    var showRetry by remember { mutableStateOf(home is Response.Error) }
    LaunchedEffect(home, showRetry) {
        if (showRetry) return@LaunchedEffect
        if (home is Response.Loading) delay(30_000)
        showRetry = true
    }
    if (showRetry) {
        val message = if (home is Response.Error) R.string.home_error else R.string.tv_home_delayed
        TvErrorState(message = stringResource(message), onRetry = {
            if (home is Response.Loading) showRetry = false
            onRetry()
        })
    } else {
        TvShelvesLoading()
    }
}

private data class TvHomeEntry(val item: HomeItem, val page: TvPage?)
private data class TvHomeSection(val title: String, val entries: List<TvHomeEntry>)

@Composable
internal fun TvHomeShelves(
    greeting: String,
    feedSections: List<HomeSection>,
    firstFocus: FocusRequester = remember { FocusRequester() },
    autoFocusContent: Boolean = true,
    onRetry: () -> Unit = {},
    onSong: (SongsModel, List<SongsModel>) -> Unit = { _, _ -> },
    onLongPressSong: ((SongsModel) -> Unit)? = null,
    onOpen: (TvPage) -> Unit,
) {
    val likedName = stringResource(R.string.collection_liked_songs_title)
    val homeName = stringResource(R.string.navigationbar_musicappitems_home_title)
    val sections = remember(feedSections, likedName) {
        feedSections.withoutDj()
            .mapNotNull { s ->
                val resolved = s.items.mapNotNull { item ->
                    if (item is HomeItem.Song) {
                        val song = item.song
                        if (song.playable && song.url.isNotBlank() && !song.isEpisode && !song.isChapter) {
                            TvHomeEntry(item, null)
                        } else {
                            null
                        }
                    } else {
                        item.page(likedName)?.let { TvHomeEntry(item, it) }
                    }
                }
                if (resolved.isEmpty()) null else TvHomeSection(s.title, resolved)
            }
    }
    if (sections.isEmpty()) {
        TvErrorState(message = stringResource(R.string.home_empty), onRetry = onRetry)
        return
    }

    fun open(entry: TvHomeEntry, shelf: TvHomeSection) {
        val item = entry.item
        if (item is HomeItem.Song) {
            onSong(item.song, shelf.entries.mapNotNull { (it.item as? HomeItem.Song)?.song })
        } else {
            entry.page?.let(onOpen)
        }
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
                val allArtists = !isPicks && section.entries.all { it.item is HomeItem.Artist }

                Column(modifier = Modifier.fillMaxWidth()) {
                    TvShelfTitle(title = title)
                    TvRow(
                        items = section.entries,
                        key = { e -> "${e.item.name}:${e.item.imageUrl}" },
                    ) { itemIndex, entry ->
                        val item = entry.item
                        val focusMod = if (shelfIndex == 0 && itemIndex == 0) Modifier.focusRequester(firstFocus) else Modifier
                        val longClick = if (item is HomeItem.Song && onLongPressSong != null) {
                            { onLongPressSong(item.song) }
                        } else {
                            null
                        }
                        when {
                            isPicks -> TvCard(
                                title = item.name,
                                subtitle = item.subtitleText().ifBlank { null },
                                artworkUrl = item.imageUrl,
                                cardWidth = 163.dp,
                                onLongClick = longClick,
                                onClick = { open(entry, section) },
                                modifier = focusMod,
                            )
                            allArtists || item is HomeItem.Artist -> TvLockup(
                                title = item.name,
                                subtitle = null,
                                artworkUrl = item.imageUrl,
                                circle = true,
                                width = 120.dp,
                                onClick = { open(entry, section) },
                                modifier = focusMod,
                            )
                            else -> TvLockup(
                                title = item.name,
                                subtitle = item.subtitleText().ifBlank { null },
                                artworkUrl = item.imageUrl,
                                width = 131.dp,
                                onLongClick = longClick,
                                onClick = { open(entry, section) },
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
    is HomeItem.Song -> null
    is HomeItem.Album -> if (id.isBlank()) null else TvPage.Songs(
        LibraryEntry(id, name, artists.ifBlank { subtitle }, imageUrl, isPlaylist = false, uri = if (id.contains(':')) id else "spotify:album:$id"),
    )
    is HomeItem.Playlist -> when {
        id == Api.HomeCache.LIKED_SONGS_ID -> TvPage.Songs(
            LibraryEntry("collection", likedName, "", imageUrl, isPlaylist = true, uri = TvLikedUri),
        )
        id.isNotBlank() -> TvPage.Songs(
            LibraryEntry(id, name, subtitle, imageUrl, isPlaylist = true, uri = if (id.contains(':')) id else "spotify:playlist:$id"),
        )
        else -> null
    }
    is HomeItem.Artist -> if (id.isBlank()) null else TvPage.Artist(id, name)
    is HomeItem.Show -> if (id.isBlank() || isEpisode || !Features.PODCASTS) null else TvPage.Show(uri.ifBlank { id }, name)
}

private fun HomeItem.subtitleText(): String = when (this) {
    is HomeItem.Song -> song.singer
    is HomeItem.Album -> artists.ifBlank { subtitle }
    is HomeItem.Playlist -> subtitle
    is HomeItem.Show -> subtitle
    is HomeItem.Artist -> ""
}
