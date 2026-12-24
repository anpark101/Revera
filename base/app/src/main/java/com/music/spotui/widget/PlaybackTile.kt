/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * app/src/main/java/com/music/bitchord/widget/PlaybackTile.kt (v1.12).
 * Integrated for Revera.
 */
package com.music.spotui.widget

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.myspoti.MainActivity
import app.myspoti.engine.R
import com.music.spotui.di.Graph
import com.music.spotui.di.SongPlayer

/**
 * Quick Settings tile: Play / Pause toggle with the current track title as subtitle on Android 10+.
 * Synchronised automatically whenever [NowPlayingWidget.show] updates.
 */
class PlaybackTile : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refresh()
    }

    override fun onClick() {
        super.onClick()
        val hasLiveTrack = runCatching { Graph.currentSongState.title.value.isNotBlank() }.getOrDefault(false)
        val snap = readSnapshot(this)
        if (!hasLiveTrack && snap.title.isBlank()) {
            val launch = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startActivityAndCollapse(
                    PendingIntent.getActivity(
                        this,
                        0,
                        launch,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(launch)
            }
            return
        }
        val wasPlaying = runCatching { SongPlayer.isPlaying() }.getOrDefault(snap.playing)
        if (wasPlaying) {
            SongPlayer.pause(by = "qs_tile")
        } else {
            SongPlayer.play(by = "qs_tile")
        }
        qsTile?.apply {
            state = if (!wasPlaying) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val snap = readSnapshot(this)
        val livePlaying = runCatching { SongPlayer.isPlaying() }.getOrDefault(snap.playing)
        val liveTitle = runCatching { Graph.currentSongState.title.value }.getOrDefault("").ifBlank { snap.title }
        tile.label = getString(R.string.app_name)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = liveTitle.ifBlank {
                if (livePlaying) "Playing" else "Paused"
            }
        }
        tile.icon = Icon.createWithResource(this, R.drawable.msp_ic_notification)
        tile.state = if (livePlaying) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    companion object {
        private const val PREFS = "playback_tile_snapshot"
        private const val KEY_TITLE = "title"
        private const val KEY_ARTIST = "artist"
        private const val KEY_PLAYING = "playing"

        data class Snapshot(val title: String, val artist: String, val playing: Boolean)

        fun readSnapshot(context: Context): Snapshot {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return Snapshot(
                title = p.getString(KEY_TITLE, "") ?: "",
                artist = p.getString(KEY_ARTIST, "") ?: "",
                playing = p.getBoolean(KEY_PLAYING, false),
            )
        }

        fun sync(context: Context, title: String, artist: String, playing: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_TITLE, title)
                .putString(KEY_ARTIST, artist)
                .putBoolean(KEY_PLAYING, playing)
                .apply()
            runCatching {
                requestListeningState(context, ComponentName(context, PlaybackTile::class.java))
            }
        }
    }
}
