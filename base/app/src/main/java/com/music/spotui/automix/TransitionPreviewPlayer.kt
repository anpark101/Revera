/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.automix

import android.os.Handler
import android.os.Looper
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.data.offline.OfflineSongKey
import com.music.spotui.data.offline.OfflineStore
import com.music.spotui.di.LocalPlayer
import com.music.spotui.di.NativeAudio
import com.music.spotui.extensions.ExtensionAudio
import com.music.spotui.extensions.Extensions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Real-player Transition Preview coordinator:
 * - Zero detached/ghost `ExoPlayer` or `AudioTrack` instances.
 * - Drives Revera's actual [LocalPlayer] (`exo` + `mix.deck`) for downloaded/extension streams and
 *   actual [NativeAudio] (`Media3DrmPlayer` `exo` + `standbyExo`) for Spotify streams.
 * - Pushes every live draft edit directly to [BassSwapTransitionEngine.liveConfigFlow].
 */
object TransitionPreviewPlayer {

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    var currentTimelineSec: Float? = null
        private set

    @Volatile
    var nativeLoopPairKey: String = ""
        private set

    private val _isPlayingPreview = MutableStateFlow(false)
    val isPlayingPreview: StateFlow<Boolean> = _isPlayingPreview.asStateFlow()

    private val _activePairKey = MutableStateFlow("")
    val activePairKey: StateFlow<String> = _activePairKey.asStateFlow()

    private var localWatchJob: Job? = null
    private var previewBackendLocal: Boolean = false

    fun reportExternalTimelineSec(pairKey: String, sec: Float) {
        if (_activePairKey.value == pairKey || nativeLoopPairKey == pairKey) {
            currentTimelineSec = sec
        }
    }

    /**
     * Registers the editor's active draft in [BassSwapTransitionEngine.liveConfigFlow] and wakes
     * the real active player so `playerB` pre-arms at `deckBCueInMs` without spawning ghost players.
     */
    fun preArmOnEditorOpen(
        playlistUri: String,
        fromSong: SongsModel,
        toSong: SongsModel,
        config: TrackTransitionConfig,
    ) {
        val fromId = fromSong.spotifyTrackId.ifEmpty { fromSong.id.toString() }
        val toId = toSong.spotifyTrackId.ifEmpty { toSong.id.toString() }
        val pairKey = TrackTransitionConfig.pairKey(playlistUri, fromId, toId)
        _activePairKey.value = pairKey
        BassSwapTransitionEngine.updateLiveEditorConfig(config.normalized())
    }

    /** Updates draft parameters in `< 20ms` on Revera's real active players without saving to DB. */
    fun updateDraftConfig(config: TrackTransitionConfig, cueShifted: Boolean = false) {
        val norm = config.normalized()
        BassSwapTransitionEngine.updateLiveEditorConfig(norm)
        if (cueShifted && _isPlayingPreview.value) {
            NativeAudio.refreshMixPlan()
        }
    }

    fun togglePreview(
        playlistUri: String,
        fromSong: SongsModel,
        toSong: SongsModel,
        config: TrackTransitionConfig,
    ) {
        val fromId = fromSong.spotifyTrackId.ifEmpty { fromSong.id.toString() }
        val toId = toSong.spotifyTrackId.ifEmpty { toSong.id.toString() }
        val pairKey = TrackTransitionConfig.pairKey(playlistUri, fromId, toId)

        if (_isPlayingPreview.value && _activePairKey.value == pairKey) {
            stopPreview(pauseExternal = true)
            return
        }

        stopPreview(pauseExternal = false)
        val norm = config.normalized()
        BassSwapTransitionEngine.updateLiveEditorConfig(norm)
        PlaylistMixRepository.onPlaybackContextChanged(playlistUri)
        _activePairKey.value = pairKey
        nativeLoopPairKey = pairKey
        _isPlayingPreview.value = true
        PlaylistMixRepository.setPreviewActive(true)

        val durAMs = fromSong.durationMs.toLong().takeIf { it > 6_000L } ?: 180_000L
        val window = TrackTransitionConfig.computePreviewWindow(
            trackADurationMs = durAMs,
            deckACueOutMs = norm.deckACueOutMs,
            overlapDurationMs = norm.overlapDurationMs,
        )
        currentTimelineSec = -(window.prerollDurationMs / 1_000.0f)

        val cleanFrom = TrackTransitionConfig.normalizeTrackKey(fromId)
        val cleanTo = TrackTransitionConfig.normalizeTrackKey(toId)
        val bothDownloaded = runCatching {
            OfflineStore.isDownloaded(OfflineSongKey.of(fromSong)) &&
                OfflineStore.isDownloaded(OfflineSongKey.of(toSong))
        }.getOrDefault(false)

        if (bothDownloaded) {
            previewBackendLocal = true
            startLocalRealPlayerPreview(playlistUri, fromSong, toSong, window.previewStartMs, pairKey, durAMs)
            return
        }

        val hasExtSource = runCatching { Extensions.hasAudioSource() }.getOrDefault(false)
        ioScope.launch {
            val routedLocal = if (hasExtSource && cleanFrom.isNotBlank()) {
                runCatching {
                    ExtensionAudio.route(
                        trackId = cleanFrom,
                        songs = listOf(fromSong, toSong),
                        context = "Transition Preview",
                        shuffle = false,
                        contextUri = playlistUri,
                        startMs = window.previewStartMs,
                    )
                }.getOrDefault(false)
            } else {
                false
            }

            if (routedLocal) {
                previewBackendLocal = true
                startLocalLoopMonitor(playlistUri, fromSong, toSong, pairKey, durAMs)
            } else {
                previewBackendLocal = false
                withContext(Dispatchers.Main) { runCatching { LocalPlayer.pause() } }
                val ctxUri = playlistUri.takeIf { it.startsWith("spotify:") } ?: "spotify:track:$cleanFrom"
                runCatching {
                    NativeAudio.play(
                        contextUri = ctxUri,
                        trackUri = "spotify:track:$cleanFrom",
                        index = 0,
                        positionMs = window.previewStartMs,
                        order = listOf("spotify:track:$cleanFrom", "spotify:track:$cleanTo"),
                        shuffle = false,
                    )
                    NativeAudio.refreshMixPlan()
                }.onFailure {
                    postMain { stopPreview(pauseExternal = false) }
                }
            }
        }
    }

    private fun startLocalRealPlayerPreview(
        playlistUri: String,
        fromSong: SongsModel,
        toSong: SongsModel,
        startMs: Long,
        pairKey: String,
        fallbackDurAMs: Long,
    ) {
        postMain {
            val pair = listOf(ExtensionAudio.localTrack(fromSong), ExtensionAudio.localTrack(toSong))
            LocalPlayer.play(
                list = pair,
                index = 0,
                shuffle = false,
                context = "Transition Preview",
                contextUri = playlistUri,
                startMs = startMs,
            )
            LocalPlayer.autoMixSettingsChanged()
        }
        startLocalLoopMonitor(playlistUri, fromSong, toSong, pairKey, fallbackDurAMs)
    }

    private fun startLocalLoopMonitor(
        playlistUri: String,
        fromSong: SongsModel,
        toSong: SongsModel,
        pairKey: String,
        fallbackDurAMs: Long,
    ) {
        localWatchJob?.cancel()
        val cleanTo = TrackTransitionConfig.normalizeTrackKey(toSong.spotifyTrackId.ifEmpty { toSong.id.toString() })
        localWatchJob = ioScope.launch {
            var postRollEnteredAt = 0L
            while (isActive && _isPlayingPreview.value && nativeLoopPairKey == pairKey) {
                val cfg = BassSwapTransitionEngine.liveConfigFlow.value
                if (cfg != null) {
                    val curTrack = withContext(Dispatchers.Main) { LocalPlayer.current() }
                    val curId = withContext(Dispatchers.Main) {
                        curTrack?.let { LocalPlayer.spotifyIdOf(it).ifEmpty { it.uri.toString() } }.orEmpty()
                    }
                    val pos = withContext(Dispatchers.Main) { LocalPlayer.position() }
                    val dur = withContext(Dispatchers.Main) { LocalPlayer.duration().takeIf { it > 6_000L } ?: fallbackDurAMs }
                    val window = TrackTransitionConfig.computePreviewWindow(dur, cfg.deckACueOutMs, cfg.overlapDurationMs)
                    val overlapActive = BassSwapTransitionEngine.liveOverlap.value != null
                    if (!overlapActive && TrackTransitionConfig.normalizeTrackKey(curId) != cleanTo) {
                        postRollEnteredAt = 0L
                        currentTimelineSec = (pos - window.transitionTriggerMs).toFloat() / 1_000.0f
                    } else if (!overlapActive && TrackTransitionConfig.normalizeTrackKey(curId) == cleanTo) {
                        val now = System.currentTimeMillis()
                        if (postRollEnteredAt == 0L) postRollEnteredAt = now
                        val postElapsed = now - postRollEnteredAt
                        currentTimelineSec = (cfg.overlapDurationMs + postElapsed).toFloat() / 1_000.0f
                        if (postElapsed >= window.postRollDurationMs) {
                            postRollEnteredAt = 0L
                            withContext(Dispatchers.Main) {
                                val pair = listOf(ExtensionAudio.localTrack(fromSong), ExtensionAudio.localTrack(toSong))
                                LocalPlayer.play(
                                    list = pair,
                                    index = 0,
                                    shuffle = false,
                                    context = "Transition Preview",
                                    contextUri = playlistUri,
                                    startMs = window.previewStartMs,
                                )
                                LocalPlayer.autoMixSettingsChanged()
                            }
                        }
                    }
                }
                delay(20L)
            }
        }
    }

    fun stopPreview(pauseExternal: Boolean = false) {
        localWatchJob?.cancel()
        localWatchJob = null
        val wasNative = nativeLoopPairKey.isNotEmpty() && !previewBackendLocal
        val wasLocal = nativeLoopPairKey.isNotEmpty() && previewBackendLocal
        nativeLoopPairKey = ""
        currentTimelineSec = null
        val wasPlaying = _isPlayingPreview.value
        _isPlayingPreview.value = false
        PlaylistMixRepository.setPreviewActive(false)

        if (wasPlaying) {
            if (wasNative) {
                NativeAudio.refreshMixPlan()
                if (pauseExternal) {
                    ioScope.launch { runCatching { NativeAudio.pause() } }
                }
            } else if (wasLocal && pauseExternal) {
                postMain { runCatching { LocalPlayer.pause() } }
            }
        }
    }

    /** Called on `TransitionEditorSheet` close: clears live draft & restores unity audition state. */
    fun releaseAll() {
        stopPreview(pauseExternal = false)
        _activePairKey.value = ""
        BassSwapTransitionEngine.clearImmediateSliderAudition()
        BassSwapTransitionEngine.updateLiveEditorConfig(null)
    }

    private fun postMain(block: () -> Unit) {
        val looper = runCatching { Looper.getMainLooper() }.getOrNull() ?: return
        Handler(looper).post(block)
    }
}
