package com.music.spotui.extensions

import app.myspoti.api.Track
import app.myspoti.catalog.Match
import app.myspoti.extensions.TrackInfo

/** Only song-catalog results enter this gate, never arbitrary YouTube videos. */
internal object YtmAudioMatch {
    fun choose(wanted: TrackInfo, candidates: List<Track>): Track? = candidates.asSequence()
        .filter { it.playable && it.durationMs > 0 && wanted.durationMs > 0 }
        .filter { Match.artistFit(wanted.artist, it.artists.map { artist -> artist.name }) >= 0.85 }
        .map { it to Match.score(wanted.title, wanted.artist, wanted.durationMs, it) }
        .filter { it.second >= Match.SURE }
        .maxByOrNull { it.second }?.first
}
