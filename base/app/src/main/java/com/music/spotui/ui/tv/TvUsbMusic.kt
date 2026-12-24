/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * tv/src/main/java/com/music/bitchord/data/TvUsbMusic.kt (v1.12).
 * Scans removable USB flash drives & external storage on Android TV and plays lossless folders.
 */
package com.music.spotui.ui.tv

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.storage.StorageManager
import com.music.spotui.data.local.LocalTrack
import com.music.spotui.di.LocalPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

object TvUsbMusic {
    private val AUDIO_EXT = setOf(
        "mp3", "m4a", "flac", "ogg", "opus", "aac", "wav", "wma", "aif", "aiff", "alac",
    )
    private const val MAX_DEPTH = 5
    private const val MAX_TRACKS = 2_000

    private val _tracks = MutableStateFlow<List<LocalTrack>>(emptyList())
    val tracks: StateFlow<List<LocalTrack>> = _tracks.asStateFlow()

    suspend fun scanRemovableDrives(context: Context): List<LocalTrack> = withContext(Dispatchers.IO) {
        val sm = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
            ?: return@withContext emptyList()
        val roots = ArrayList<File>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            for (vol in sm.storageVolumes) {
                if (!vol.isRemovable) continue
                val dir = vol.directory
                if (dir != null && dir.exists() && dir.canRead()) roots += dir
            }
        }
        if (roots.isEmpty()) {
            File("/storage").listFiles()?.forEach { candidate ->
                val name = candidate.name
                if (name != "emulated" && name != "self" && candidate.isDirectory && candidate.canRead()) {
                    roots += candidate
                }
            }
        }
        val audioFiles = ArrayList<File>()
        for (root in roots) {
            collectAudio(root, 0, audioFiles)
            if (audioFiles.size >= MAX_TRACKS) break
        }
        val result = audioFiles.mapIndexed { idx, file -> readTrack(file, -950_000L - idx) }
        _tracks.value = result
        result
    }

    fun playAll(shuffle: Boolean = false): Boolean {
        val list = _tracks.value
        if (list.isEmpty()) return false
        LocalPlayer.play(
            list = list,
            index = 0,
            shuffle = shuffle,
            context = "USB Drive Music",
            contextUri = "local:tv_usb",
        )
        return true
    }

    private fun collectAudio(dir: File, depth: Int, out: MutableList<File>) {
        if (depth > MAX_DEPTH || out.size >= MAX_TRACKS) return
        val children = dir.listFiles() ?: return
        for (child in children.sortedBy { it.name.lowercase(Locale.ROOT) }) {
            if (out.size >= MAX_TRACKS) return
            if (child.name.startsWith('.')) continue
            if (child.isDirectory) {
                collectAudio(child, depth + 1, out)
            } else if (child.extension.lowercase(Locale.ROOT) in AUDIO_EXT) {
                out += child
            }
        }
    }

    private fun readTrack(file: File, id: Long): LocalTrack {
        var title = file.nameWithoutExtension
        var artist = "USB Drive"
        var album = file.parentFile?.name ?: "USB Music"
        var durationMs = 0L
        runCatching {
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(file.absolutePath)
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    ?.takeIf { it.isNotBlank() }?.let { title = it }
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?.takeIf { it.isNotBlank() }?.let { artist = it }
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                    ?.takeIf { it.isNotBlank() }?.let { album = it }
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.takeIf { it > 0L }?.let { durationMs = it }
            } finally {
                runCatching { mmr.release() }
            }
        }
        return LocalTrack(
            id = id,
            uri = Uri.fromFile(file),
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            artUri = Uri.EMPTY,
            folder = file.parentFile?.absolutePath.orEmpty(),
        )
    }
}
