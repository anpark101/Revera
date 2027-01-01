/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.automix

import androidx.annotation.OptIn
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import app.myspoti.engine.android.DrmDualDeckCoordinator
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.di.SongPlayer
import com.music.spotui.di.createSpotifyDspProcessors
import kotlin.math.max
import kotlin.math.min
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

/**
 * Dual-Deck DJ Transition & 4-Stem Execution Engine (`10ms` automation tick) bridging:
 * - [Media3DrmPlayer] (`DrmDualDeckCoordinator`) for sequential-prefetch encrypted Spotify CDN streams,
 * - [com.music.spotui.di.LocalPlayer] for local, downloaded, and extension streams, and
 * - Live interactive preview playback inside `TransitionEditorSheet`.
 */
@OptIn(UnstableApi::class)
object BassSwapTransitionEngine {

    data class LiveOverlapState(
        val fromTrackId: String,
        val toTrackId: String,
        val progress: Float,
        val elapsedMs: Long,
        val overlapDurationMs: Long,
        val activeStyle: TransitionStyle,
    )

    data class PreviewPlayheadState(
        val active: Boolean = false,
        val pairKey: String = "",
        /** `-0.25f..0.0f` during 3s Track A pre-roll, `0.0f..1.0f` across the overlap window. */
        val normalizedProgress: Float = 0.0f,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var previewJob: Job? = null

    /** Live in-editor override config applied immediately during `Preview Transition` drags. */
    @Volatile
    private var livePreviewOverride: TrackTransitionConfig? = null

    private val _liveOverlap = MutableStateFlow<LiveOverlapState?>(null)
    val liveOverlap: StateFlow<LiveOverlapState?> = _liveOverlap.asStateFlow()

    private val _previewState = MutableStateFlow(PreviewPlayheadState())
    val previewState: StateFlow<PreviewPlayheadState> = _previewState.asStateFlow()

    fun isAnyTransitionActive(): Boolean = _liveOverlap.value != null || _previewState.value.active

    fun updateLiveEditorConfig(config: TrackTransitionConfig?) {
        livePreviewOverride = config?.normalized()
    }

    private fun resolveActiveConfig(
        fromTrackUri: String,
        toTrackUri: String,
        bpmA: Float?,
        bpmB: Float?,
    ): TrackTransitionConfig? {
        val fromId = TrackTransitionConfig.normalizeTrackKey(fromTrackUri)
        val toId = TrackTransitionConfig.normalizeTrackKey(toTrackUri)
        livePreviewOverride?.let { live ->
            if (live.fromTrackId == fromId && live.toTrackId == toId) {
                return live.normalized(bpmA, bpmB)
            }
        }
        val contextUri = runCatching { SongPlayer.nowPlaying.value.contextUri }.getOrNull()
        return PlaylistMixRepository.resolvePlaybackTransition(
            contextUri = contextUri,
            fromTrackUriOrId = fromId,
            toTrackUriOrId = toId,
            bpmA = bpmA,
            bpmB = bpmB,
        )
    }

    private fun findStemController(processors: Array<AudioProcessor>): StemMixerController? {
        for (p in processors) {
            if (p is StemMixerController) return p
        }
        return null
    }

    /** Callbacks wired into `Media3DrmPlayer` for local dual-ExoPlayer CDN overlap mixing. */
    val drmCallbacks = object : DrmDualDeckCoordinator.DualDeckMixCallbacks {
        override fun createDeckProcessors(isSecondaryDeck: Boolean): Array<AudioProcessor> {
            val stem = StemMixerController(if (isSecondaryDeck) "DrmDeckB" else "DrmDeckA")
            val downstream = createSpotifyDspProcessors()
            return arrayOf(stem, *downstream)
        }

        override fun bindDeckTrack(
            processors: Array<AudioProcessor>,
            trackUri: String,
            startPosMs: Long,
            durationMs: Long,
        ) {
            findStemController(processors)?.let { ctrl ->
                ctrl.resetToUnity(snapImmediately = true)
                ctrl.bindTrack(trackUri, startPosMs, durationMs)
            }
        }

        override fun resolveOverlap(
            fromTrackUri: String,
            toTrackUri: String,
            durationAMs: Long,
            durationBMs: Long,
        ): DrmDualDeckCoordinator.OverlapPlan? {
            if (durationAMs < 6_000L) return null
            val gridA = BeatGridAnalyzer.getOrEstimate(fromTrackUri, durationAMs)
            val gridB = BeatGridAnalyzer.getOrEstimate(toTrackUri, max(durationBMs, 30_000L))
            val config = resolveActiveConfig(fromTrackUri, toTrackUri, gridA.bpm, gridB.bpm) ?: return null

            val maxSafeOverlap = min(
                TrackTransitionConfig.MAX_OVERLAP_MS,
                (durationAMs - 2_000L).coerceAtLeast(TrackTransitionConfig.MIN_OVERLAP_MS),
            )
            val overlapMs = config.overlapDurationMs.coerceIn(TrackTransitionConfig.MIN_OVERLAP_MS, maxSafeOverlap)
            val cueOutMs = config.deckACueOutMs.coerceIn(overlapMs, (durationAMs - 1_000L).coerceAtLeast(overlapMs))
            val alignedCueInMs = BeatGridAnalyzer.alignCueInToDownbeat(
                requestedCueInMs = config.deckBCueInMs,
                trackADurationMs = durationAMs,
                deckACueOutMs = cueOutMs,
                gridA = gridA,
                gridB = gridB,
            ).coerceIn(0L, max(0L, durationBMs - overlapMs - 2_000L))

            val (speedB, locked) = TransitionTimingMath.computeTempoSyncRatio(
                deckABpm = gridA.bpm,
                deckBBpm = gridB.bpm,
                syncEnabled = config.bpmSyncEnabled,
            )
            val recoveryMs = if (locked) TransitionTimingMath.computeTempoRecoveryDurationMs(gridB.bpm) else 0L
            return DrmDualDeckCoordinator.OverlapPlan(
                fromTrackUri = fromTrackUri,
                toTrackUri = toTrackUri,
                overlapDurationMs = overlapMs,
                deckACueOutMs = cueOutMs,
                deckBCueInMs = alignedCueInMs,
                initialSpeedB = speedB,
                recoveryDurationMs = recoveryMs,
            )
        }

        override fun onOverlapTick(
            processorsA: Array<AudioProcessor>,
            processorsB: Array<AudioProcessor>,
            fromTrackUri: String,
            toTrackUri: String,
            t: Float,
            elapsedMs: Long,
            overlapDurationMs: Long,
            posAMs: Long,
            posBMs: Long,
        ) {
            val gridA = BeatGridAnalyzer.getOrEstimate(fromTrackUri)
            val gridB = BeatGridAnalyzer.getOrEstimate(toTrackUri)
            val cfg = resolveActiveConfig(fromTrackUri, toTrackUri, gridA.bpm, gridB.bpm) ?: return
            val frame = TransitionCurveEvaluator.sample(cfg, t, gridA.bpm, gridB.bpm)
            findStemController(processorsA)?.applyFrame(frame, isDeckA = true)
            findStemController(processorsB)?.applyFrame(frame, isDeckA = false)
            _liveOverlap.value = LiveOverlapState(
                fromTrackId = TrackTransitionConfig.normalizeTrackKey(fromTrackUri),
                toTrackId = TrackTransitionConfig.normalizeTrackKey(toTrackUri),
                progress = t,
                elapsedMs = elapsedMs,
                overlapDurationMs = overlapDurationMs,
                activeStyle = TransitionPresets.resolveEffectiveStyle(cfg.transitionStyle, gridA.bpm, gridB.bpm),
            )
        }

        override fun onOverlapFinished(
            processorsPromotedB: Array<AudioProcessor>,
            fromTrackUri: String,
            toTrackUri: String,
        ) {
            findStemController(processorsPromotedB)?.resetToUnity(snapImmediately = false)
            _liveOverlap.value = null
        }

        override fun onOverlapAborted(
            processorsA: Array<AudioProcessor>,
            processorsB: Array<AudioProcessor>?,
        ) {
            findStemController(processorsA)?.resetToUnity(snapImmediately = true)
            if (processorsB != null) {
                findStemController(processorsB)?.resetToUnity(snapImmediately = true)
            }
            _liveOverlap.value = null
        }
    }

    /**
     * Evaluates and applies 4-stem + Bass-Swap + Filter curves for `LocalPlayer` decks during its
     * dual-ExoPlayer mix loop. Returns `true` when custom/StemMixerController automation drove both decks.
     */
    fun applyLocalPlayerMixFrame(
        controllerA: StemMixerController?,
        controllerB: StemMixerController?,
        fromTrackUri: String,
        toTrackUri: String,
        progress: Float,
    ): Boolean {
        if (controllerA == null || controllerB == null) return false
        val gridA = BeatGridAnalyzer.getOrEstimate(fromTrackUri)
        val gridB = BeatGridAnalyzer.getOrEstimate(toTrackUri)
        val cfg = resolveActiveConfig(fromTrackUri, toTrackUri, gridA.bpm, gridB.bpm) ?: return false
        val u = progress.coerceIn(0.0f, 1.0f)
        val frame = TransitionCurveEvaluator.sample(cfg, u, gridA.bpm, gridB.bpm)
        controllerA.applyFrame(frame, isDeckA = true)
        controllerB.applyFrame(frame, isDeckA = false)
        _liveOverlap.value = LiveOverlapState(
            fromTrackId = TrackTransitionConfig.normalizeTrackKey(fromTrackUri),
            toTrackId = TrackTransitionConfig.normalizeTrackKey(toTrackUri),
            progress = u,
            elapsedMs = (u * cfg.overlapDurationMs).toLong(),
            overlapDurationMs = cfg.overlapDurationMs,
            activeStyle = TransitionPresets.resolveEffectiveStyle(cfg.transitionStyle, gridA.bpm, gridB.bpm),
        )
        return true
    }

    fun clearLocalPlayerMix(controllerA: StemMixerController?, controllerB: StemMixerController?) {
        controllerA?.resetToUnity(snapImmediately = false)
        controllerB?.resetToUnity(snapImmediately = false)
        _liveOverlap.value = null
    }

    /** Builds a `MixPlan` for `LocalPlayer` when Playlist Mix Mode is active on the current context. */
    fun playlistMixPlanForLocal(
        durationAMs: Long,
        fromTrackId: String,
        toTrackId: String,
    ): app.myspoti.automix.MixPlan? {
        if (durationAMs < 6_000L) return null
        val contextUri = runCatching { SongPlayer.nowPlaying.value.contextUri }.getOrNull()
        val playlistKey = contextUri?.takeIf { it.contains("playlist") || it.contains("collection") }
            ?.let(TrackTransitionConfig::normalizePlaylistKey)
            ?: PlaylistMixRepository.activePlaylistId
            ?: return null
        if (!PlaylistMixRepository.isMixEnabled(playlistKey)) return null
        val gridA = BeatGridAnalyzer.getOrEstimate(fromTrackId, durationAMs)
        val gridB = BeatGridAnalyzer.getOrEstimate(toTrackId, 180_000L)
        val cfg = livePreviewOverride?.takeIf {
            it.fromTrackId == TrackTransitionConfig.normalizeTrackKey(fromTrackId) &&
                it.toTrackId == TrackTransitionConfig.normalizeTrackKey(toTrackId)
        } ?: PlaylistMixRepository.getOrDefaultConfig(playlistKey, fromTrackId, toTrackId, gridA.bpm, gridB.bpm)
        val overlapMs = cfg.overlapDurationMs.coerceIn(
            TrackTransitionConfig.MIN_OVERLAP_MS,
            min(TrackTransitionConfig.MAX_OVERLAP_MS, (durationAMs - 2_000L).coerceAtLeast(TrackTransitionConfig.MIN_OVERLAP_MS)),
        )
        val cueOutMs = cfg.deckACueOutMs.coerceIn(overlapMs, (durationAMs - 1_000L).coerceAtLeast(overlapMs))
        val alignedCueInMs = BeatGridAnalyzer.alignCueInToDownbeat(
            requestedCueInMs = cfg.deckBCueInMs,
            trackADurationMs = durationAMs,
            deckACueOutMs = cueOutMs,
            gridA = gridA,
            gridB = gridB,
        )
        val (speedB, locked) = TransitionTimingMath.computeTempoSyncRatio(gridA.bpm, gridB.bpm, cfg.bpmSyncEnabled)
        val restoreSec = if (locked) TransitionTimingMath.computeTempoRecoveryDurationMs(gridB.bpm) / 1000.0 else 0.0
        val style = if (cfg.transitionStyle == TransitionStyle.HARD_CUT) {
            app.myspoti.automix.MixPlan.Style.CUT
        } else if (locked) {
            app.myspoti.automix.MixPlan.Style.BLEND
        } else {
            app.myspoti.automix.MixPlan.Style.FADE
        }
        return app.myspoti.automix.MixPlan(
            style,
            ((durationAMs - cueOutMs).coerceAtLeast(0L)) / 1000.0,
            alignedCueInMs / 1000.0,
            overlapMs / 1000.0,
            speedB.toDouble(),
            cfg.overlapBars,
            cfg.bassSwapCrossoverPoint.toDouble(),
            0.04,
            1.0,
            restoreSec,
            "playlist mix: ${cfg.transitionStyle.name}",
        )
    }

    /**
     * Starts an interactive live audio + playhead preview of `[fromSong -> toSong]` starting
     * `3000ms` before `trackADuration - deckACueOutMs`.
     */
    fun togglePreview(
        fromSong: SongsModel,
        toSong: SongsModel,
        config: TrackTransitionConfig,
        onTriggerPlaylistPairPlay: ((startPositionMs: Long) -> Unit)? = null,
    ) {
        val key = TrackTransitionConfig.pairKey(
            config.playlistId,
            fromSong.spotifyTrackId.ifEmpty { fromSong.id.toString() },
            toSong.spotifyTrackId.ifEmpty { toSong.id.toString() },
        )
        if (_previewState.value.active && _previewState.value.pairKey == key) {
            stopPreview(pauseAudio = true)
            return
        }
        stopPreview(pauseAudio = false)
        val normalized = config.normalized()
        livePreviewOverride = normalized
        PlaylistMixRepository.activePlaylistId = normalized.playlistId

        val durationAMs = fromSong.durationMs.toLong().takeIf { it > 8_000L } ?: 180_000L
        val prerollMs = 3_000L
        val cueStartMs = (durationAMs - normalized.deckACueOutMs).coerceAtLeast(0L)
        val seekTargetMs = (cueStartMs - prerollMs).coerceAtLeast(0L)
        val actualPrerollMs = (cueStartMs - seekTargetMs).coerceAtLeast(0L)

        onTriggerPlaylistPairPlay?.invoke(seekTargetMs)

        previewJob = scope.launch {
            if (seekTargetMs > 0L) {
                delay(550L)
                runCatching { SongPlayer.seekTo(seekTargetMs) }
            }
            val startWall = System.currentTimeMillis()
            val postRollMs = 2_000L
            val totalPreviewMs = actualPrerollMs + normalized.overlapDurationMs + postRollMs
            while (isActive) {
                val liveOverlapNow = _liveOverlap.value
                val elapsed = System.currentTimeMillis() - startWall
                val norm = if (liveOverlapNow != null &&
                    liveOverlapNow.fromTrackId == normalized.fromTrackId &&
                    liveOverlapNow.toTrackId == normalized.toTrackId
                ) {
                    liveOverlapNow.progress.coerceIn(0.0f, 1.0f)
                } else if (elapsed < actualPrerollMs) {
                    -((actualPrerollMs - elapsed).toFloat() / max(1L, actualPrerollMs).toFloat()) * 0.20f
                } else {
                    val intoOverlap = elapsed - actualPrerollMs
                    (intoOverlap.toFloat() / normalized.overlapDurationMs.coerceAtLeast(1L).toFloat())
                        .coerceIn(0.0f, 1.0f)
                }
                _previewState.value = PreviewPlayheadState(
                    active = true,
                    pairKey = key,
                    normalizedProgress = norm,
                )
                if (elapsed >= totalPreviewMs) break
                delay(16L)
            }
            _previewState.value = PreviewPlayheadState(active = false, pairKey = "", normalizedProgress = 0.0f)
        }
    }

    fun stopPreview(pauseAudio: Boolean = false) {
        previewJob?.cancel()
        previewJob = null
        livePreviewOverride = null
        if (_previewState.value.active) {
            _previewState.value = PreviewPlayheadState()
            if (pauseAudio) {
                runCatching { SongPlayer.pause() }
            }
        }
    }
}
