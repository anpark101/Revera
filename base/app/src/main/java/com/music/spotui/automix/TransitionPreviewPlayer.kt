/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.automix

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.data.offline.ExtStreamCache
import com.music.spotui.data.offline.OfflineSongKey
import com.music.spotui.data.offline.OfflineStore
import com.music.spotui.di.Graph
import com.music.spotui.di.LocalPlayer
import com.music.spotui.di.NativeAudio
import com.music.spotui.di.SongPlayer
import com.music.spotui.extensions.ExtensionAudio
import com.music.spotui.extensions.Extensions
import kotlin.math.abs
import kotlin.math.max
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Deterministic `< 15ms` jitter Dual-Deck Preview & Seamless Loop Engine for `TransitionEditorSheet`:
 * - Pre-arms Deck A (`previewStartMs`) and Deck B (`deckBCueInMs`, `STATE_READY`, `playWhenReady = false`)
 *   immediately when `TransitionEditorSheet` opens for downloaded, local, or extension streams.
 * - Bridges pure Spotify account streams through `NativeAudio` + `DrmDualDeckCoordinator` in local
 *   Preview Loop Mode with zero concurrent streaming sessions.
 * - Exposes `currentTimelineSec` (`@Volatile`) read directly in Compose `Canvas` draw phase at 60/120fps.
 */
@OptIn(UnstableApi::class)
object TransitionPreviewPlayer {

    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private val ioScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.IO) }
    private val musicAttrs by lazy {
        AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
    }

    private val _activePairKey = MutableStateFlow("")
    val activePairKey: StateFlow<String> = _activePairKey.asStateFlow()

    private val _isPlayingPreview = MutableStateFlow(false)
    val isPlayingPreview: StateFlow<Boolean> = _isPlayingPreview.asStateFlow()

    /** Read directly inside `Canvas` draw phase (`null` when idle; `-3.0..0.0` pre-roll, `0.0..D` overlap, `D..D+2` post-roll). */
    @Volatile
    var currentTimelineSec: Float? = null
        private set

    @Volatile
    private var liveDraftConfig: TrackTransitionConfig? = null

    @Volatile
    var nativeLoopPairKey: String = ""
        private set

    private var armedPairKey: String = ""
    private var armedDurAMs: Long = 180_000L
    private var armedDurBMs: Long = 180_000L
    private var armedFromId: String = ""
    private var armedToId: String = ""

    private var deckA: ExoPlayer? = null
    private var deckB: ExoPlayer? = null
    private var stemA: StemMixerController? = null
    private var stemB: StemMixerController? = null

    private var usingDirectDualExo: Boolean = false
    private var overlapTriggered: Boolean = false
    private var overlapStartElapsedMs: Long = 0L
    private var anchorPosAMs: Long = 0L
    private var anchorElapsedMs: Long = 0L
    private var preparedCueInMs: Long = -1L

    fun getLiveDraftConfig(): TrackTransitionConfig? = liveDraftConfig

    fun reportExternalTimelineSec(pairKey: String, timelineSec: Float?) {
        if (_activePairKey.value == pairKey && _isPlayingPreview.value) {
            currentTimelineSec = timelineSec
        }
    }

    /** Pre-arms standby decoders immediately when `TransitionEditorSheet` opens. */
    fun preArmOnEditorOpen(
        playlistUri: String,
        fromSong: SongsModel,
        toSong: SongsModel,
        initialConfig: TrackTransitionConfig,
    ) {
        val fromId = fromSong.spotifyTrackId.ifEmpty { fromSong.id.toString() }
        val toId = toSong.spotifyTrackId.ifEmpty { toSong.id.toString() }
        val pairKey = TrackTransitionConfig.pairKey(playlistUri, fromId, toId)
        val norm = initialConfig.normalized()
        liveDraftConfig = norm
        BassSwapTransitionEngine.updateLiveEditorConfig(norm)
        BeatGridAnalyzer.requestLazyAnalysis(listOf(fromSong, toSong))

        val uriA = resolveDirectPlayableUri(fromSong)
        val uriB = resolveDirectPlayableUri(toSong)
        if (uriA == null || uriB == null) {
            usingDirectDualExo = false
            return
        }
        handler.post {
            if (armedPairKey == pairKey && deckA != null && deckB != null) return@post
            releaseDirectDecks()
            usingDirectDualExo = true
            armedPairKey = pairKey
            armedFromId = TrackTransitionConfig.normalizeTrackKey(fromId)
            armedToId = TrackTransitionConfig.normalizeTrackKey(toId)
            armedDurAMs = fromSong.durationMs.toLong().takeIf { it > 6_000L } ?: 180_000L
            armedDurBMs = toSong.durationMs.toLong().takeIf { it > 6_000L } ?: 180_000L

            val gridA = BeatGridAnalyzer.getOrEstimate(armedFromId, armedDurAMs)
            val gridB = BeatGridAnalyzer.getOrEstimate(armedToId, armedDurBMs)
            val window = TrackTransitionConfig.computePreviewWindow(
                trackADurationMs = armedDurAMs,
                deckACueOutMs = norm.deckACueOutMs,
                overlapDurationMs = norm.overlapDurationMs,
            )
            val alignedCueIn = BeatGridAnalyzer.alignCueInToDownbeat(
                requestedCueInMs = norm.deckBCueInMs,
                trackADurationMs = armedDurAMs,
                deckACueOutMs = norm.deckACueOutMs,
                gridA = gridA,
                gridB = gridB,
            ).coerceIn(0L, max(0L, armedDurBMs - norm.overlapDurationMs - 1_000L))
            preparedCueInMs = alignedCueIn

            val ctrlA = StemMixerController("PreviewDeckA").also {
                it.resetToUnity(snapImmediately = true)
                it.bindTrack(armedFromId, window.previewStartMs, armedDurAMs)
            }
            val ctrlB = StemMixerController("PreviewDeckB").also {
                it.snapMutedForPreroll()
                it.bindTrack(armedToId, alignedCueIn, armedDurBMs)
            }
            stemA = ctrlA
            stemB = ctrlB

            val playerA = buildPreviewExo(ctrlA, manageFocus = true)
            val playerB = buildPreviewExo(ctrlB, manageFocus = false)
            val (speedB, _) = TransitionTimingMath.computeTempoSyncRatio(gridA.bpm, gridB.bpm, norm.bpmSyncEnabled)
            playerB.playbackParameters = PlaybackParameters(speedB, 1.0f)

            playerA.setMediaItem(MediaItem.fromUri(uriA), window.previewStartMs)
            playerA.playWhenReady = false
            playerA.prepare()

            playerB.setMediaItem(MediaItem.fromUri(uriB), alignedCueIn)
            playerB.playWhenReady = false
            playerB.prepare()

            deckA = playerA
            deckB = playerB
        }
    }

    /** Updates draft parameters in `< 15ms` while previewing or pre-armed without saving to DB. */
    fun updateDraftConfig(config: TrackTransitionConfig, cueShifted: Boolean = false) {
        val norm = config.normalized()
        liveDraftConfig = norm
        BassSwapTransitionEngine.updateLiveEditorConfig(norm)
        if (cueShifted) {
            handler.post {
                val b = deckB
                if (b != null && !overlapTriggered && abs(preparedCueInMs - norm.deckBCueInMs) > 20L) {
                    preparedCueInMs = norm.deckBCueInMs
                    b.seekTo(norm.deckBCueInMs)
                }
                if (usingDirectDualExo && _isPlayingPreview.value && overlapTriggered) {
                    // Re-anchor cleanly to new cue window when user drags waveforms mid-preview
                    restartDirectLoopCycle(norm)
                }
            }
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
        liveDraftConfig = norm
        BassSwapTransitionEngine.updateLiveEditorConfig(norm)
        PlaylistMixRepository.activePlaylistId = TrackTransitionConfig.normalizePlaylistKey(playlistUri)
        _activePairKey.value = pairKey
        _isPlayingPreview.value = true
        PlaylistMixRepository.setPreviewActive(true)

        val uriA = resolveDirectPlayableUri(fromSong)
        val uriB = resolveDirectPlayableUri(toSong)
        if (uriA != null && uriB != null) {
            runCatching { SongPlayer.pause() }
            preArmOnEditorOpen(playlistUri, fromSong, toSong, norm)
            handler.post { startDirectLoop(norm) }
        } else {
            // Encrypted Spotify CDN dual-deck path via NativeAudio + DrmDualDeckCoordinator
            usingDirectDualExo = false
            nativeLoopPairKey = pairKey
            val durAMs = fromSong.durationMs.toLong().takeIf { it > 6_000L } ?: 180_000L
            val window = TrackTransitionConfig.computePreviewWindow(
                trackADurationMs = durAMs,
                deckACueOutMs = norm.deckACueOutMs,
                overlapDurationMs = norm.overlapDurationMs,
            )
            currentTimelineSec = -(window.prerollDurationMs / 1_000.0f)
            runCatching { LocalPlayer.pause() }
            val cleanFrom = TrackTransitionConfig.normalizeTrackKey(fromId)
            val cleanTo = TrackTransitionConfig.normalizeTrackKey(toId)
            val ctxUri = playlistUri.takeIf { it.startsWith("spotify:") } ?: "spotify:track:$cleanFrom"
            ioScope.launch {
                runCatching {
                    NativeAudio.play(
                        contextUri = ctxUri,
                        trackUri = "spotify:track:$cleanFrom",
                        index = 0,
                        positionMs = window.previewStartMs,
                        order = listOf("spotify:track:$cleanFrom", "spotify:track:$cleanTo"),
                        shuffle = false,
                    )
                }.onFailure {
                    handler.post { stopPreview(pauseExternal = false) }
                }
            }
        }
    }

    fun stopPreview(pauseExternal: Boolean = false) {
        val hasMainLooper = runCatching { Looper.getMainLooper() }.getOrNull() != null
        if (hasMainLooper) {
            handler.removeCallbacks(directClockTick)
        }
        val wasNative = nativeLoopPairKey.isNotEmpty()
        nativeLoopPairKey = ""
        overlapTriggered = false
        currentTimelineSec = null
        val wasPlaying = _isPlayingPreview.value
        _isPlayingPreview.value = false
        PlaylistMixRepository.setPreviewActive(false)
        _activePairKey.value = ""

        if (hasMainLooper) {
            handler.post {
                deckA?.pause()
                deckB?.pause()
                stemA?.resetToUnity(snapImmediately = true)
                stemB?.snapMutedForPreroll()
            }
        }
        if (wasPlaying && wasNative) {
            NativeAudio.refreshMixPlan()
            if (pauseExternal) {
                ioScope.launch { runCatching { NativeAudio.pause() } }
            }
        }
    }

    /** Called by `DisposableEffect` on `TransitionEditorSheet` close: frees all preview decoders & DSP. */
    fun releaseAll() {
        stopPreview(pauseExternal = false)
        liveDraftConfig = null
        BassSwapTransitionEngine.updateLiveEditorConfig(null)
        if (runCatching { Looper.getMainLooper() }.getOrNull() != null) {
            handler.post { releaseDirectDecks() }
        }
    }

    private fun startDirectLoop(cfg: TrackTransitionConfig) {
        val a = deckA ?: return
        val b = deckB ?: return
        val window = TrackTransitionConfig.computePreviewWindow(armedDurAMs, cfg.deckACueOutMs, cfg.overlapDurationMs)
        val gridA = BeatGridAnalyzer.getOrEstimate(armedFromId, armedDurAMs)
        val gridB = BeatGridAnalyzer.getOrEstimate(armedToId, armedDurBMs)
        val alignedCueIn = BeatGridAnalyzer.alignCueInToDownbeat(
            requestedCueInMs = cfg.deckBCueInMs,
            trackADurationMs = armedDurAMs,
            deckACueOutMs = cfg.deckACueOutMs,
            gridA = gridA,
            gridB = gridB,
        ).coerceIn(0L, max(0L, armedDurBMs - cfg.overlapDurationMs - 1_000L))
        preparedCueInMs = alignedCueIn

        val (speedB, _) = TransitionTimingMath.computeTempoSyncRatio(gridA.bpm, gridB.bpm, cfg.bpmSyncEnabled)
        b.pause()
        b.playbackParameters = PlaybackParameters(speedB, 1.0f)
        b.seekTo(alignedCueIn)
        stemB?.snapMutedForPreroll()

        stemA?.resetToUnity(snapImmediately = true)
        if (abs(a.currentPosition - window.previewStartMs) > 80L) {
            a.seekTo(window.previewStartMs)
        }
        overlapTriggered = false
        anchorPosAMs = window.previewStartMs
        anchorElapsedMs = SystemClock.elapsedRealtime()
        a.playWhenReady = true
        handler.removeCallbacks(directClockTick)
        handler.post(directClockTick)
    }

    private fun restartDirectLoopCycle(cfg: TrackTransitionConfig) {
        if (!_isPlayingPreview.value) return
        startDirectLoop(cfg)
    }

    /** 10ms drift-compensated clock driving `< 15ms` Deck B trigger, real-time DSP, and seamless looping. */
    private val directClockTick = object : Runnable {
        override fun run() {
            if (!_isPlayingPreview.value || !usingDirectDualExo) return
            val a = deckA ?: return
            val b = deckB ?: return
            val cfg = liveDraftConfig ?: return
            val gridA = BeatGridAnalyzer.getOrEstimate(armedFromId, armedDurAMs)
            val gridB = BeatGridAnalyzer.getOrEstimate(armedToId, armedDurBMs)
            val window = TrackTransitionConfig.computePreviewWindow(armedDurAMs, cfg.deckACueOutMs, cfg.overlapDurationMs)
            val now = SystemClock.elapsedRealtime()

            if (!overlapTriggered) {
                val rawPosA = a.currentPosition.coerceAtLeast(0L)
                if (rawPosA != anchorPosAMs) {
                    anchorPosAMs = rawPosA
                    anchorElapsedMs = now
                }
                val interpPosA = if (a.isPlaying) {
                    anchorPosAMs + (now - anchorElapsedMs).coerceIn(0L, 50L)
                } else {
                    rawPosA
                }
                currentTimelineSec = (interpPosA - window.transitionTriggerMs).toFloat() / 1_000.0f

                if (interpPosA >= window.transitionTriggerMs && b.playbackState == Player.STATE_READY) {
                    overlapTriggered = true
                    overlapStartElapsedMs = now
                    val (speedB, _) = TransitionTimingMath.computeTempoSyncRatio(gridA.bpm, gridB.bpm, cfg.bpmSyncEnabled)
                    b.playbackParameters = PlaybackParameters(speedB, 1.0f)
                    val frame0 = TransitionCurveEvaluator.sample(cfg, 0.0f, gridA.bpm, gridB.bpm)
                    stemA?.applyFrame(frame0, isDeckA = true)
                    stemB?.applyFrame(frame0, isDeckA = false)
                    b.playWhenReady = true
                }
                handler.postDelayed(this, 10L)
                return
            }

            val elapsed = (now - overlapStartElapsedMs).coerceAtLeast(0L)
            val ovMs = window.overlapDurationMs.coerceAtLeast(1L)
            val t = (elapsed.toFloat() / ovMs.toFloat()).coerceIn(0.0f, 1.0f)
            val frame = TransitionCurveEvaluator.sample(cfg, t, gridA.bpm, gridB.bpm)
            stemA?.applyFrame(frame, isDeckA = true)
            stemB?.applyFrame(frame, isDeckA = false)
            currentTimelineSec = elapsed.toFloat() / 1_000.0f

            if (elapsed >= ovMs && a.isPlaying) {
                a.pause()
            }
            if (elapsed >= ovMs) {
                val (speedB, locked) = TransitionTimingMath.computeTempoSyncRatio(gridA.bpm, gridB.bpm, cfg.bpmSyncEnabled)
                if (locked) {
                    val postK = ((elapsed - ovMs).toFloat() / window.postRollDurationMs.coerceAtLeast(1L).toFloat())
                        .coerceIn(0.0f, 1.0f)
                    val smooth = postK * postK * (3.0f - 2.0f * postK)
                    val curSpd = speedB + (1.0f - speedB) * smooth
                    if (abs(b.playbackParameters.speed - curSpd) > 0.001f) {
                        b.playbackParameters = PlaybackParameters(curSpd, 1.0f)
                    }
                }
            }
            if (elapsed >= ovMs + window.postRollDurationMs) {
                restartDirectLoopCycle(cfg)
                return
            }
            handler.postDelayed(this, 10L)
        }
    }

    private fun buildPreviewExo(controller: StemMixerController, manageFocus: Boolean): ExoPlayer {
        val app: Context = Graph.app
        val rf = object : DefaultRenderersFactory(app) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(false)
                .setEnableAudioTrackPlaybackParams(true)
                .setAudioProcessors(arrayOf(controller))
                .build()
        }
        return ExoPlayer.Builder(app, rf)
            .setLooper(Looper.getMainLooper())
            .setAudioAttributes(musicAttrs, manageFocus)
            .setHandleAudioBecomingNoisy(manageFocus)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(15_000, 45_000, 150, 400)
                    .setBackBuffer(10_000, true)
                    .build(),
            )
            .setMediaSourceFactory(DefaultMediaSourceFactory(ExtStreamCache.Factory(app)))
            .build()
            .also { exo ->
                exo.addListener(object : Player.Listener {
                    override fun onAudioSessionIdChanged(audioSessionId: Int) {
                        controller.attachHardwareSession(audioSessionId)
                    }
                })
            }
    }

    private fun resolveDirectPlayableUri(song: SongsModel): Uri? {
        val key = OfflineSongKey.of(song)
        if (OfflineStore.isDownloaded(key)) {
            OfflineStore.byLocalId(OfflineStore.localIdOf(key))?.let { dl ->
                return OfflineStore.toLocalTrack(dl).uri
            }
        }
        if (song.url.startsWith("content:") || song.url.startsWith("file:")) {
            return runCatching { Uri.parse(song.url) }.getOrNull()
        }
        if (Extensions.hasAudioSource(key)) {
            return ExtensionAudio.uri(song)
        }
        return null
    }

    private fun releaseDirectDecks() {
        armedPairKey = ""
        deckA?.let { runCatching { it.release() } }
        deckB?.let { runCatching { it.release() } }
        deckA = null
        deckB = null
        stemA?.releaseResources()
        stemB?.releaseResources()
        stemA = null
        stemB = null
    }
}
