/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.automix

import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import app.myspoti.engine.android.DrmDualDeckCoordinator
import com.music.spotui.di.LocalPlayer
import com.music.spotui.di.NativeAudio
import com.music.spotui.di.SongPlayer
import com.music.spotui.di.createSpotifyDspProcessors
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Dual-Deck DJ Transition & 4-Stem Execution Engine (`10ms` automation tick) bridging:
 * - [app.myspoti.engine.android.Media3DrmPlayer] (`DrmDualDeckCoordinator`) for sequential-prefetch Spotify CDN streams,
 * - [LocalPlayer] for local, downloaded, and extension streams, and
 * - [TransitionPreviewPlayer] for `< 15ms` pre-armed looping transitions in `TransitionEditorSheet`.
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

    /** Live in-editor draft override applied immediately during `Preview` drags without writing to DB. */
    @Volatile
    private var livePreviewOverride: TrackTransitionConfig? = null

    /** Read directly inside `Canvas` draw phase during live transitions (`0.0..D` sec). */
    @Volatile
    var liveOverlapTimelineSec: Float? = null
        private set

    private val _liveOverlap = MutableStateFlow<LiveOverlapState?>(null)
    val liveOverlap: StateFlow<LiveOverlapState?> = _liveOverlap.asStateFlow()

    private fun updateLiveOverlap(state: LiveOverlapState?) {
        _liveOverlap.value = state
        PlaylistMixRepository.setLiveTransitionActive(state != null)
    }

    fun isAnyTransitionActive(): Boolean =
        _liveOverlap.value != null || PlaylistMixRepository.isMixActiveNow()

    fun updateLiveEditorConfig(config: TrackTransitionConfig?) {
        livePreviewOverride = config?.normalized()
    }

    /** Wakes both `LocalPlayer` and `Media3DrmPlayer` whenever Mix Mode or transition cues change. */
    fun onMixConfigChanged() {
        val looper = runCatching { Looper.getMainLooper() }.getOrNull() ?: return
        runCatching {
            Handler(looper).post {
                runCatching { LocalPlayer.autoMixSettingsChanged() }
            }
        }
        runCatching { NativeAudio.refreshMixPlan() }
    }

    private fun resolveActiveConfig(
        fromTrackUri: String,
        toTrackUri: String,
        bpmA: Float?,
        bpmB: Float?,
        explicitContextUri: String? = null,
    ): TrackTransitionConfig? {
        val fromId = TrackTransitionConfig.normalizeTrackKey(fromTrackUri)
        val toId = TrackTransitionConfig.normalizeTrackKey(toTrackUri)
        livePreviewOverride?.let { live ->
            if (live.fromTrackId == fromId && live.toTrackId == toId) {
                return live.normalized(bpmA, bpmB)
            }
        }
        val contextUri = explicitContextUri?.takeIf { it.isNotBlank() }
            ?: runCatching { SongPlayer.nowPlaying.value.contextUri }.getOrNull()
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

    /** Callbacks wired into `Media3DrmPlayer` for local dual-ExoPlayer CDN overlap mixing & preview loops. */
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

        override fun bindDeckAudioSession(processors: Array<AudioProcessor>, audioSessionId: Int) {
            findStemController(processors)?.attachHardwareSession(audioSessionId)
        }

        override fun releaseDeckProcessors(processors: Array<AudioProcessor>) {
            findStemController(processors)?.releaseResources()
        }

        override fun resolveOverlap(
            fromTrackUri: String,
            toTrackUri: String,
            durationAMs: Long,
            durationBMs: Long,
        ): DrmDualDeckCoordinator.OverlapPlan? {
            if (durationAMs < 6_000L) return null
            val fromId = TrackTransitionConfig.normalizeTrackKey(fromTrackUri)
            val toId = TrackTransitionConfig.normalizeTrackKey(toTrackUri)
            val gridA = BeatGridAnalyzer.getOrEstimate(fromId, durationAMs)
            val gridB = BeatGridAnalyzer.getOrEstimate(toId, max(durationBMs, 30_000L))
            val config = resolveActiveConfig(fromId, toId, gridA.bpm, gridB.bpm) ?: return null

            val maxSafeOverlap = min(
                TrackTransitionConfig.MAX_OVERLAP_MS,
                (durationAMs - 2_000L).coerceAtLeast(TrackTransitionConfig.MIN_OVERLAP_MS),
            )
            val overlapMs = config.overlapDurationMs.coerceIn(TrackTransitionConfig.MIN_OVERLAP_MS, maxSafeOverlap)
            val cueOutMs = config.deckACueOutMs.coerceIn(overlapMs, (durationAMs - 500L).coerceAtLeast(overlapMs))
            val alignedCueInMs = BeatGridAnalyzer.alignCueInToDownbeat(
                requestedCueInMs = config.deckBCueInMs,
                trackADurationMs = durationAMs,
                deckACueOutMs = cueOutMs,
                gridA = gridA,
                gridB = gridB,
            ).coerceIn(0L, max(0L, durationBMs - overlapMs - 1_000L))

            val (speedB, locked) = TransitionTimingMath.computeTempoSyncRatio(
                deckABpm = gridA.bpm,
                deckBBpm = gridB.bpm,
                syncEnabled = config.bpmSyncEnabled,
            )
            val recoveryMs = if (locked) TransitionTimingMath.computeTempoRecoveryDurationMs(gridB.bpm) else 0L
            val activePreviewKey = TransitionPreviewPlayer.nativeLoopPairKey
            val expectedKey = TrackTransitionConfig.pairKey(config.playlistId, fromId, toId)
            val isLoopPreview = activePreviewKey.isNotEmpty() && activePreviewKey == expectedKey
            val window = TrackTransitionConfig.computePreviewWindow(durationAMs, cueOutMs, overlapMs)

            return DrmDualDeckCoordinator.OverlapPlan(
                fromTrackUri = fromTrackUri,
                toTrackUri = toTrackUri,
                overlapDurationMs = overlapMs,
                deckACueOutMs = cueOutMs,
                deckBCueInMs = alignedCueInMs,
                initialSpeedB = speedB,
                recoveryDurationMs = recoveryMs,
                loopPreview = isLoopPreview,
                previewStartMs = window.previewStartMs,
                previewPostRollMs = window.postRollDurationMs,
            )
        }

        override fun onPrerollTick(fromTrackUri: String, toTrackUri: String, timelineSec: Float) {
            val activePreviewKey = TransitionPreviewPlayer.nativeLoopPairKey
            if (activePreviewKey.isNotEmpty()) {
                TransitionPreviewPlayer.reportExternalTimelineSec(activePreviewKey, timelineSec)
            }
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
            val sec = elapsedMs.toFloat() / 1_000.0f
            liveOverlapTimelineSec = sec
            val activePreviewKey = TransitionPreviewPlayer.nativeLoopPairKey
            if (activePreviewKey.isNotEmpty()) {
                TransitionPreviewPlayer.reportExternalTimelineSec(activePreviewKey, sec)
            }
            updateLiveOverlap(
                LiveOverlapState(
                    fromTrackId = TrackTransitionConfig.normalizeTrackKey(fromTrackUri),
                    toTrackId = TrackTransitionConfig.normalizeTrackKey(toTrackUri),
                    progress = t,
                    elapsedMs = elapsedMs,
                    overlapDurationMs = overlapDurationMs,
                    activeStyle = TransitionPresets.resolveEffectiveStyle(cfg.transitionStyle, gridA.bpm, gridB.bpm),
                ),
            )
        }

        override fun onOverlapFinished(
            processorsPromotedB: Array<AudioProcessor>,
            fromTrackUri: String,
            toTrackUri: String,
        ) {
            val ctrl = findStemController(processorsPromotedB)
            ctrl?.resetToUnity(snapImmediately = false)
            ctrl?.releaseResources()
            liveOverlapTimelineSec = null
            updateLiveOverlap(null)
        }

        override fun onOverlapAborted(
            processorsA: Array<AudioProcessor>,
            processorsB: Array<AudioProcessor>?,
        ) {
            findStemController(processorsA)?.resetToUnity(snapImmediately = true)
            if (processorsB != null) {
                findStemController(processorsB)?.snapMutedForPreroll()
            }
            liveOverlapTimelineSec = null
            updateLiveOverlap(null)
        }
    }

    /** Evaluates and applies 3-Band EQ + Bass-Swap + Filter + 4-Stem curves for `LocalPlayer` decks. */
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
        val elapsedMs = (u * cfg.overlapDurationMs).toLong()
        liveOverlapTimelineSec = elapsedMs.toFloat() / 1_000.0f
        updateLiveOverlap(
            LiveOverlapState(
                fromTrackId = TrackTransitionConfig.normalizeTrackKey(fromTrackUri),
                toTrackId = TrackTransitionConfig.normalizeTrackKey(toTrackUri),
                progress = u,
                elapsedMs = elapsedMs,
                overlapDurationMs = cfg.overlapDurationMs,
                activeStyle = TransitionPresets.resolveEffectiveStyle(cfg.transitionStyle, gridA.bpm, gridB.bpm),
            ),
        )
        return true
    }

    fun clearLocalPlayerMix(controllerA: StemMixerController?, controllerB: StemMixerController?) {
        controllerA?.resetToUnity(snapImmediately = false)
        controllerB?.resetToUnity(snapImmediately = false)
        controllerA?.releaseResources()
        liveOverlapTimelineSec = null
        updateLiveOverlap(null)
    }

    /** Builds a `MixPlan` for `LocalPlayer` when Playlist Mix Mode is active on the current list. */
    fun playlistMixPlanForLocal(
        durationAMs: Long,
        fromTrackId: String,
        toTrackId: String,
        localListUri: String = "",
    ): app.myspoti.automix.MixPlan? {
        if (durationAMs < 6_000L) return null
        val contextCandidate = localListUri.takeIf { it.isNotBlank() }
            ?: runCatching { SongPlayer.nowPlaying.value.contextUri }.getOrNull()
        val playlistKey = contextCandidate?.takeIf { it.contains("playlist") || it.contains("collection") || it.contains("liked") }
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
        val cueOutMs = cfg.deckACueOutMs.coerceIn(overlapMs, (durationAMs - 500L).coerceAtLeast(overlapMs))
        val alignedCueInMs = BeatGridAnalyzer.alignCueInToDownbeat(
            requestedCueInMs = cfg.deckBCueInMs,
            trackADurationMs = durationAMs,
            deckACueOutMs = cueOutMs,
            gridA = gridA,
            gridB = gridB,
        )
        val (speedB, locked) = TransitionTimingMath.computeTempoSyncRatio(gridA.bpm, gridB.bpm, cfg.bpmSyncEnabled)
        val restoreSec = if (locked) TransitionTimingMath.computeTempoRecoveryDurationMs(gridB.bpm) / 1000.0 else 0.0
        val style = when {
            cfg.transitionStyle == TransitionStyle.HARD_CUT -> app.myspoti.automix.MixPlan.Style.CUT
            locked -> app.myspoti.automix.MixPlan.Style.BLEND
            else -> app.myspoti.automix.MixPlan.Style.FADE
        }
        return app.myspoti.automix.MixPlan(
            style,
            ((durationAMs - cueOutMs).coerceAtLeast(0L)) / 1000.0,
            alignedCueInMs / 1000.0,
            overlapMs / 1000.0,
            speedB.toDouble(),
            cfg.overlapBars,
            cfg.bassSwapCrossoverPoint.toDouble(),
            0.02,
            1.0,
            restoreSec,
            "playlist mix: ${cfg.transitionStyle.name}",
        )
    }
}
