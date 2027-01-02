/* SPDX-License-Identifier: GPL-3.0-only */
package app.myspoti.engine.android

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import app.myspoti.engine.PlayableMedia
import kotlin.math.abs

@OptIn(UnstableApi::class)
class DrmDualDeckCoordinator(
    private val context: Context,
    private val handler: Handler,
    private val musicAttributes: AudioAttributes,
    private val callbacks: DualDeckMixCallbacks?,
    private val log: (String) -> Unit,
) {
    data class OverlapPlan(
        val fromTrackUri: String,
        val toTrackUri: String,
        val overlapDurationMs: Long,
        val deckACueOutMs: Long,
        val deckBCueInMs: Long,
        val initialSpeedB: Float,
        val recoveryDurationMs: Long,
        val loopPreview: Boolean = false,
        val previewStartMs: Long = 0L,
        val previewPostRollMs: Long = 2_000L,
    )

    interface DualDeckMixCallbacks {
        fun createDeckProcessors(isSecondaryDeck: Boolean): Array<AudioProcessor>
        fun bindDeckTrack(processors: Array<AudioProcessor>, trackUri: String, startPosMs: Long, durationMs: Long)
        fun bindDeckAudioSession(processors: Array<AudioProcessor>, audioSessionId: Int) {}
        fun releaseDeckProcessors(processors: Array<AudioProcessor>) {}
        fun allowEarlyStandbyPreArm(loopPreview: Boolean, primarySteadyPlayedMs: Long): Boolean = true
        fun resolveOverlap(fromTrackUri: String, toTrackUri: String, durationAMs: Long, durationBMs: Long): OverlapPlan?
        fun onPrerollTick(fromTrackUri: String, toTrackUri: String, timelineSec: Float) {}
        fun onOverlapTick(
            processorsA: Array<AudioProcessor>,
            processorsB: Array<AudioProcessor>,
            fromTrackUri: String,
            toTrackUri: String,
            t: Float,
            elapsedMs: Long,
            overlapDurationMs: Long,
            posAMs: Long,
            posBMs: Long,
        ): Pair<Float, Float>?
        fun onLiveAudition(processors: Array<AudioProcessor>, bass: Float, filter: Float) {}
        fun onOverlapFinished(processorsPromotedB: Array<AudioProcessor>, fromTrackUri: String, toTrackUri: String)
        fun onOverlapAborted(processorsA: Array<AudioProcessor>, processorsB: Array<AudioProcessor>?)
    }

    data class PromotedHandoff(
        val player: ExoPlayer,
        val processors: Array<AudioProcessor>,
        val media: PlayableMedia,
        val mediaId: String,
    )

    var primaryProcessors: Array<AudioProcessor> = callbacks?.createDeckProcessors(false) ?: emptyArray()
        private set

    private var currentPrimaryMedia: PlayableMedia? = null
    private var currentDurationAMs: Long = 0L
    private var primaryReadySinceElapsedMs: Long = 0L
    private var preloadedMedia: PlayableMedia? = null
    private var preloadedUriString: String = ""
    private var standbyExo: ExoPlayer? = null
    private var standbyProcessors: Array<AudioProcessor> = emptyArray()
    private var standbyMediaId: String = ""
    private var standbyPreparedCueInMs: Long = -1L
    private var activePlan: OverlapPlan? = null
    private var cueWatchActive: Boolean = false
    private var waitingAtTrigger: Boolean = false
    private var cueAnchorPosAMs: Long = 0L
    private var cueAnchorElapsedMs: Long = 0L
    private var overlapStartedElapsedMs: Long = 0L
    private var overlapRunning: Boolean = false
    private var recoveryStartElapsedMs: Long = 0L
    private var recoveryDurationMs: Long = 0L
    private var recoveryFromSpeed: Float = 1.0f
    private var promotedHandoff: PromotedHandoff? = null

    var onOverlapCompletePromote: ((PromotedHandoff, Long) -> Unit)? = null
    var baseSpeedProvider: () -> Float = { 1.0f }
    var targetVolumeProvider: (PlayableMedia) -> Float = { 1.0f }
    var primaryPosProvider: () -> Long = { 0L }
    var activePrimaryExoProvider: () -> ExoPlayer? = { null }

    private val sharedPlaybackThread: HandlerThread? =
        if (callbacks != null) HandlerThread("engine-dual-playback", Process.THREAD_PRIORITY_AUDIO).apply { start() } else null
    val sharedPlaybackLooper: Looper? get() = sharedPlaybackThread?.looper

    fun attachPrimaryPlayer(exo: ExoPlayer) {
        callbacks?.bindDeckAudioSession(primaryProcessors, exo.audioSessionId)
        exo.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                callbacks?.bindDeckAudioSession(primaryProcessors, audioSessionId)
            }
        })
    }

    private val cueWatchTick = object : Runnable {
        override fun run() {
            if (!cueWatchActive || overlapRunning) return
            val cur = currentPrimaryMedia ?: return
            val next = preloadedMedia ?: return
            val a = activePrimaryExoProvider() ?: return
            val b = standbyExo ?: return
            if (!a.playWhenReady && a.playbackState != Player.STATE_ENDED) {
                cueWatchActive = false; waitingAtTrigger = false; return
            }
            val plan = callbacks?.resolveOverlap(cur.trackUri, next.trackUri, currentDurationAMs, next.durationMs)
                ?: activePlan ?: return
            activePlan = plan
            if (abs(standbyPreparedCueInMs - plan.deckBCueInMs) > 25L && b.playbackState == Player.STATE_READY) {
                standbyPreparedCueInMs = plan.deckBCueInMs; b.seekTo(plan.deckBCueInMs)
            }
            val rawPos = if (a.playbackState == Player.STATE_ENDED) currentDurationAMs else primaryPosProvider()
            val nowElapsed = SystemClock.elapsedRealtime()
            if (rawPos != cueAnchorPosAMs) { cueAnchorPosAMs = rawPos; cueAnchorElapsedMs = nowElapsed }
            val driftCompensatedPosA = if (a.isPlaying) {
                cueAnchorPosAMs + ((nowElapsed - cueAnchorElapsedMs) * a.playbackParameters.speed).toLong().coerceIn(0L, 40L)
            } else rawPos
            val triggerPosMs = (currentDurationAMs - plan.deckACueOutMs).coerceAtLeast(0L)

            if (plan.loopPreview && driftCompensatedPosA < triggerPosMs) {
                callbacks?.onPrerollTick(plan.fromTrackUri, plan.toTrackUri, (driftCompensatedPosA - triggerPosMs).toFloat() / 1_000.0f)
            }
            if (driftCompensatedPosA >= triggerPosMs) {
                waitingAtTrigger = true
                if (b.playbackState == Player.STATE_READY) {
                    cueWatchActive = false; waitingAtTrigger = false
                    startOverlap(plan, b, next)
                    return
                }
            }
            handler.postDelayed(this, 20L)
        }
    }

    private val fastTick = object : Runnable {
        override fun run() {
            val b = standbyExo ?: return
            if (!overlapRunning) return
            val cur = currentPrimaryMedia
            val next = preloadedMedia
            val plan = (if (cur != null && next != null) {
                callbacks?.resolveOverlap(cur.trackUri, next.trackUri, currentDurationAMs, next.durationMs) ?: activePlan
            } else activePlan) ?: return
            activePlan = plan

            val elapsed = (SystemClock.elapsedRealtime() - overlapStartedElapsedMs).coerceAtLeast(0L)
            val ovDur = plan.overlapDurationMs.coerceAtLeast(1L)
            val t = (elapsed.toFloat() / ovDur.toFloat()).coerceIn(0.0f, 1.0f)
            val a = activePrimaryExoProvider()
            val vols = callbacks?.onOverlapTick(
                primaryProcessors, standbyProcessors, plan.fromTrackUri, plan.toTrackUri,
                t, elapsed, ovDur, primaryPosProvider(), b.currentPosition.coerceAtLeast(0L),
            )
            if (vols != null) {
                if (a != null && cur != null) a.volume = (targetVolumeProvider(cur) * vols.first.coerceIn(0f, 1f)).coerceIn(0f, 1f)
                if (next != null) b.volume = (targetVolumeProvider(next) * vols.second.coerceIn(0f, 1f)).coerceIn(0f, 1f)
            }

            if (plan.loopPreview) {
                if (elapsed >= ovDur && a?.isPlaying == true) a.pause()
                if (elapsed >= ovDur) {
                    if (next != null) b.volume = targetVolumeProvider(next).coerceIn(0f, 1f)
                    val postRatio = ((elapsed - ovDur).toFloat() / plan.previewPostRollMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
                    val desiredSpeed = (plan.initialSpeedB + (1f - plan.initialSpeedB) * postRatio) * baseSpeedProvider()
                    if (abs(b.playbackParameters.speed - desiredSpeed) > 0.001f) {
                        b.playbackParameters = PlaybackParameters(desiredSpeed.coerceIn(0.5f, 3.0f), 1.0f)
                    }
                }
                if (elapsed >= ovDur + plan.previewPostRollMs) {
                    restartPreviewLoopCycle(plan, b)
                    return
                }
                handler.postDelayed(this, 20L)
            } else if (t >= 1.0f) {
                finishOverlapAndPromote(plan, b)
            } else {
                handler.postDelayed(this, 20L)
            }
        }
    }

    private val recoveryTick = object : Runnable {
        override fun run() {
            val dur = recoveryDurationMs
            val p = activePrimaryExoProvider() ?: return
            if (dur <= 0L) return
            val k = ((SystemClock.elapsedRealtime() - recoveryStartElapsedMs).coerceAtLeast(0L).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            val smooth = k * k * (3.0f - 2.0f * k)
            val base = baseSpeedProvider()
            val desired = ((recoveryFromSpeed + (1.0f - recoveryFromSpeed) * smooth) * base).coerceIn(0.5f, 3.0f)
            if (abs(p.playbackParameters.speed - desired) > 0.0005f) p.playbackParameters = PlaybackParameters(desired, 1.0f)
            if (k < 1.0f) handler.postDelayed(this, 25L) else { recoveryDurationMs = 0L; p.playbackParameters = PlaybackParameters(base, 1.0f) }
        }
    }

    fun buildExoInstance(
        processors: Array<AudioProcessor>,
        manageFocus: Boolean,
        customRenderers: DefaultRenderersFactory? = null,
    ): ExoPlayer = DrmDualDeckBuilder.buildExo(
        context, handler.looper, sharedPlaybackLooper, musicAttributes, processors, manageFocus, customRenderers,
    ) { sessionId -> callbacks?.bindDeckAudioSession(processors, sessionId) }

    fun onTrackLoaded(media: PlayableMedia, positionMs: Long) {
        currentPrimaryMedia = media
        currentDurationAMs = media.durationMs
        primaryReadySinceElapsedMs = SystemClock.elapsedRealtime()
        activePrimaryExoProvider()?.let { exo ->
            callbacks?.bindDeckAudioSession(primaryProcessors, exo.audioSessionId)
            exo.volume = targetVolumeProvider(media).coerceIn(0f, 1f)
        }
        callbacks?.bindDeckTrack(primaryProcessors, media.trackUri, positionMs, media.durationMs)
    }

    fun onPreloaded(media: PlayableMedia, cdnUriString: String) {
        if (preloadedMedia?.fileId != media.fileId) releaseStandbyOnly()
        preloadedMedia = media
        preloadedUriString = cdnUriString
    }

    fun isOverlapActive(): Boolean = overlapRunning || waitingAtTrigger || activePlan?.loopPreview == true

    fun onPrimarySeek(positionMs: Long) {
        handler.removeCallbacks(fastTick)
        overlapRunning = false; waitingAtTrigger = false
        val cur = currentPrimaryMedia
        activePrimaryExoProvider()?.let { a -> if (cur != null) a.volume = targetVolumeProvider(cur).coerceIn(0f, 1f) }
        standbyExo?.let { b ->
            b.pause(); b.volume = 0f
            val cueIn = activePlan?.deckBCueInMs ?: standbyPreparedCueInMs
            if (cueIn >= 0L) { standbyPreparedCueInMs = cueIn; b.seekTo(cueIn) }
        }
        callbacks?.onOverlapAborted(primaryProcessors, standbyProcessors.takeIf { it.isNotEmpty() })
        cueAnchorPosAMs = positionMs; cueAnchorElapsedMs = SystemClock.elapsedRealtime()
        if (standbyExo != null && activePlan != null) {
            cueWatchActive = true; handler.removeCallbacks(cueWatchTick); handler.postDelayed(cueWatchTick, 20L)
        } else cueWatchActive = false
    }

    fun applyLiveAudition(isDeckA: Boolean, volume: Float?, bass: Float, filter: Float) {
        handler.post {
            if (overlapRunning) return@post
            if (isDeckA) {
                val a = activePrimaryExoProvider(); val cur = currentPrimaryMedia
                if (a != null && cur != null && volume != null) a.volume = (targetVolumeProvider(cur) * volume.coerceIn(0f, 1f)).coerceIn(0f, 1f)
                callbacks?.onLiveAudition(primaryProcessors, bass, filter)
            } else {
                val b = standbyExo; val next = preloadedMedia
                if (b != null && b.isPlaying && next != null && volume != null) b.volume = (targetVolumeProvider(next) * volume.coerceIn(0f, 1f)).coerceIn(0f, 1f)
                if (standbyProcessors.isNotEmpty()) callbacks?.onLiveAudition(standbyProcessors, bass, filter)
            }
        }
    }

    fun clearLiveAudition() {
        handler.post {
            if (overlapRunning) return@post
            val a = activePrimaryExoProvider(); val cur = currentPrimaryMedia
            if (a != null && cur != null) a.volume = targetVolumeProvider(cur).coerceIn(0f, 1f)
            callbacks?.onOverlapAborted(primaryProcessors, null)
        }
    }

    fun invalidatePlan(sources: ProgressiveMediaSource.Factory, nextGeneration: () -> Long) {
        val cur = currentPrimaryMedia ?: return
        val next = preloadedMedia ?: return
        activePlan = callbacks?.resolveOverlap(cur.trackUri, next.trackUri, currentDurationAMs, next.durationMs)
        val plan = activePlan
        if (plan == null) { if (overlapRunning) abortAndReset() else releaseStandbyOnly(); return }
        val b = standbyExo
        if (b != null && !overlapRunning && abs(standbyPreparedCueInMs - plan.deckBCueInMs) > 25L) {
            standbyPreparedCueInMs = plan.deckBCueInMs; b.seekTo(plan.deckBCueInMs)
        } else if (b == null && !overlapRunning) {
            checkSchedule(cur, primaryPosProvider(), currentDurationAMs, muted = false, sources = sources, nextGeneration = nextGeneration)
        }
    }

    fun consumePromotedHandoff(fileId: String): PromotedHandoff? {
        val h = promotedHandoff ?: return null
        if (h.media.fileId != fileId) { abortAndReset(); return null }
        promotedHandoff = null
        return h
    }

    fun retainItemUris(baseSet: Set<String>): Set<String> =
        if (preloadedUriString.isNotEmpty()) baseSet + preloadedUriString else baseSet

    fun checkSchedule(
        currentMedia: PlayableMedia,
        posAMs: Long,
        durationAMs: Long,
        muted: Boolean,
        sources: ProgressiveMediaSource.Factory,
        nextGeneration: () -> Long,
    ) {
        currentPrimaryMedia = currentMedia; currentDurationAMs = durationAMs
        if (callbacks == null || muted || overlapRunning) return
        val nextMedia = preloadedMedia ?: return
        if (nextMedia.fileId == currentMedia.fileId || durationAMs < 6_000L) return
        val plan = callbacks.resolveOverlap(currentMedia.trackUri, nextMedia.trackUri, durationAMs, nextMedia.durationMs)
            ?.also { activePlan = it } ?: return

        val remainingMs = (durationAMs - posAMs).coerceAtLeast(0L)
        val steadyPlayedMs = if (primaryReadySinceElapsedMs > 0L) (SystemClock.elapsedRealtime() - primaryReadySinceElapsedMs).coerceAtLeast(0L) else 0L
        val earlyAllowed = callbacks.allowEarlyStandbyPreArm(plan.loopPreview, steadyPlayedMs)
        val atTriggerNow = remainingMs <= plan.deckACueOutMs + 120L

        if (standbyExo == null && (plan.loopPreview || earlyAllowed || atTriggerNow)) {
            prepareStandbyDeck(nextMedia, plan, sources, nextGeneration())
        }
        val b = standbyExo ?: return
        if (abs(standbyPreparedCueInMs - plan.deckBCueInMs) > 25L && b.playbackState == Player.STATE_READY) {
            standbyPreparedCueInMs = plan.deckBCueInMs; b.seekTo(plan.deckBCueInMs)
        }
        if (!cueWatchActive && (plan.loopPreview || remainingMs <= plan.deckACueOutMs + 4_000L)) {
            cueWatchActive = true; cueAnchorPosAMs = posAMs; cueAnchorElapsedMs = SystemClock.elapsedRealtime()
            handler.removeCallbacks(cueWatchTick); handler.post(cueWatchTick)
        }
    }

    private fun prepareStandbyDeck(nextMedia: PlayableMedia, plan: OverlapPlan, sources: ProgressiveMediaSource.Factory, gen: Long) {
        val procs = callbacks?.createDeckProcessors(true) ?: emptyArray()
        standbyProcessors = procs
        callbacks?.bindDeckTrack(procs, nextMedia.trackUri, plan.deckBCueInMs, nextMedia.durationMs)
        val b = buildExoInstance(procs, manageFocus = false)
        val mediaId = "${nextMedia.fileId}:$gen"
        standbyMediaId = mediaId; standbyPreparedCueInMs = plan.deckBCueInMs
        b.volume = 0f
        b.playbackParameters = PlaybackParameters((plan.initialSpeedB * baseSpeedProvider()).coerceIn(0.5f, 3.0f), 1.0f)
        b.setMediaSource(sources.createMediaSource(MediaItem.Builder().setUri(preloadedUriString).setMediaId(mediaId).build()), plan.deckBCueInMs)
        b.playWhenReady = false
        b.prepare()
        standbyExo = b
        log("dual-deck standby pre-armed ${nextMedia.trackUri} @${plan.deckBCueInMs}ms (cueOut=${plan.deckACueOutMs}ms)")
    }

    private fun startOverlap(plan: OverlapPlan, b: ExoPlayer, nextMedia: PlayableMedia) {
        overlapRunning = true; cueWatchActive = false; waitingAtTrigger = false
        handler.removeCallbacks(cueWatchTick)
        overlapStartedElapsedMs = SystemClock.elapsedRealtime()
        b.playbackParameters = PlaybackParameters((plan.initialSpeedB * baseSpeedProvider()).coerceIn(0.5f, 3.0f), 1.0f)
        val a = activePrimaryExoProvider(); val cur = currentPrimaryMedia
        val vols = callbacks?.onOverlapTick(
            primaryProcessors, standbyProcessors, plan.fromTrackUri, plan.toTrackUri,
            0f, 0L, plan.overlapDurationMs, primaryPosProvider(), b.currentPosition.coerceAtLeast(0L),
        )
        if (vols != null) {
            if (a != null && cur != null) a.volume = (targetVolumeProvider(cur) * vols.first.coerceIn(0f, 1f)).coerceIn(0f, 1f)
            b.volume = (targetVolumeProvider(nextMedia) * vols.second.coerceIn(0f, 1f)).coerceIn(0f, 1f)
        } else b.volume = targetVolumeProvider(nextMedia).coerceIn(0f, 1f)
        b.playWhenReady = true; b.play()
        handler.removeCallbacks(fastTick); handler.postDelayed(fastTick, 20L)
        log("dual-deck overlap started ${plan.fromTrackUri} -> ${plan.toTrackUri} (${plan.overlapDurationMs}ms)")
    }

    private fun restartPreviewLoopCycle(plan: OverlapPlan, b: ExoPlayer) {
        handler.removeCallbacks(fastTick)
        overlapRunning = false; waitingAtTrigger = false
        val a = activePrimaryExoProvider() ?: return
        currentPrimaryMedia?.let { cur -> a.volume = targetVolumeProvider(cur).coerceIn(0f, 1f) }
        b.pause(); b.volume = 0f
        standbyPreparedCueInMs = plan.deckBCueInMs; b.seekTo(plan.deckBCueInMs)
        callbacks?.onOverlapAborted(primaryProcessors, standbyProcessors)
        a.seekTo(plan.previewStartMs); a.play()
        cueWatchActive = true; cueAnchorPosAMs = plan.previewStartMs; cueAnchorElapsedMs = SystemClock.elapsedRealtime()
        handler.removeCallbacks(cueWatchTick); handler.postDelayed(cueWatchTick, 20L)
    }

    private fun finishOverlapAndPromote(plan: OverlapPlan, b: ExoPlayer) {
        handler.removeCallbacks(fastTick)
        overlapRunning = false; cueWatchActive = false; waitingAtTrigger = false
        val nextMedia = preloadedMedia ?: run { abortAndReset(); return }
        b.volume = targetVolumeProvider(nextMedia).coerceIn(0f, 1f)
        val oldPrimaryProcs = primaryProcessors
        primaryProcessors = standbyProcessors; standbyProcessors = emptyArray(); standbyExo = null
        activePlan = null; preloadedMedia = null; currentPrimaryMedia = nextMedia; currentDurationAMs = nextMedia.durationMs
        primaryReadySinceElapsedMs = SystemClock.elapsedRealtime()
        callbacks?.onOverlapFinished(primaryProcessors, plan.fromTrackUri, plan.toTrackUri)
        callbacks?.onOverlapAborted(oldPrimaryProcs, null)
        callbacks?.releaseDeckProcessors(oldPrimaryProcs)
        val handoff = PromotedHandoff(b, primaryProcessors, nextMedia, standbyMediaId)
        promotedHandoff = handoff
        if (abs(plan.initialSpeedB - 1.0f) > 0.002f && plan.recoveryDurationMs > 0L) {
            recoveryFromSpeed = plan.initialSpeedB; recoveryDurationMs = plan.recoveryDurationMs
            recoveryStartElapsedMs = SystemClock.elapsedRealtime()
            handler.removeCallbacks(recoveryTick); handler.postDelayed(recoveryTick, 25L)
        }
        onOverlapCompletePromote?.invoke(handoff, primaryPosProvider())
    }

    fun onPause() {
        cueWatchActive = false; waitingAtTrigger = false; handler.removeCallbacks(cueWatchTick)
        if (overlapRunning) { handler.removeCallbacks(fastTick); standbyExo?.pause() }
    }

    fun onResume() {
        if (overlapRunning) { standbyExo?.play(); handler.removeCallbacks(fastTick); handler.postDelayed(fastTick, 20L) }
    }

    fun abortAndReset() {
        cueWatchActive = false; waitingAtTrigger = false
        handler.removeCallbacks(cueWatchTick); handler.removeCallbacks(fastTick); handler.removeCallbacks(recoveryTick)
        recoveryDurationMs = 0L; overlapRunning = false; activePlan = null
        currentPrimaryMedia?.let { cur -> activePrimaryExoProvider()?.volume = targetVolumeProvider(cur).coerceIn(0f, 1f) }
        promotedHandoff?.player?.let { p -> runCatching { p.release() } }
        promotedHandoff = null
        callbacks?.onOverlapAborted(primaryProcessors, standbyProcessors.takeIf { it.isNotEmpty() })
        releaseStandbyOnly()
    }

    fun shutdown() {
        abortAndReset()
        callbacks?.releaseDeckProcessors(primaryProcessors)
        sharedPlaybackThread?.quitSafely()
    }

    private fun releaseStandbyOnly() {
        val oldProcs = standbyProcessors
        standbyExo?.let { b -> standbyExo = null; runCatching { b.release() } }
        standbyProcessors = emptyArray(); standbyMediaId = ""; standbyPreparedCueInMs = -1L
        if (oldProcs.isNotEmpty()) callbacks?.releaseDeckProcessors(oldProcs)
    }
}
