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
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import app.myspoti.engine.PlayableMedia
import kotlin.math.abs

/**
 * Local dual-decoder coordinator for [Media3DrmPlayer] with `< 15ms` cue-in jitter:
 * - Pre-arms `standbyExo` seeked to `deckBCueInMs` (`playWhenReady = false`, `STATE_READY`) at least
 *   `16s` before `durationAMs - deckACueOutMs` (or immediately when preview loop is active).
 * - Engages a `12ms` drift-compensated clock (`SystemClock.elapsedRealtime()` + Deck A position)
 *   `2.5s` before `deckACueOutMs` so Deck B triggers within `< 15ms` of the exact cue timestamp.
 * - Supports local Preview Loop Mode (`[previewStartMs .. trigger + overlap + 2000ms]`) without
 *   emitting premature `PlayerEvent.Ended` or opening concurrent streaming sessions.
 */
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
        )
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
    private var preloadedMedia: PlayableMedia? = null
    private var preloadedUriString: String = ""
    private var standbyExo: ExoPlayer? = null
    private var standbyProcessors: Array<AudioProcessor> = emptyArray()
    private var standbyMediaId: String = ""
    private var standbyPreparedCueInMs: Long = -1L
    private var activePlan: OverlapPlan? = null
    private var cueWatchActive: Boolean = false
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

    /** 12ms drift-compensated clock engaged 2.5s before cue-out for < 15ms Deck B trigger jitter. */
    private val cueWatchTick = object : Runnable {
        override fun run() {
            if (!cueWatchActive || overlapRunning) return
            val cur = currentPrimaryMedia ?: return
            val next = preloadedMedia ?: return
            val a = activePrimaryExoProvider() ?: return
            val b = standbyExo ?: return
            if (!a.isPlaying) {
                cueWatchActive = false
                return
            }
            val plan = callbacks?.resolveOverlap(cur.trackUri, next.trackUri, currentDurationAMs, next.durationMs)
                ?: activePlan
                ?: return
            activePlan = plan
            if (abs(standbyPreparedCueInMs - plan.deckBCueInMs) > 25L && b.playbackState == Player.STATE_READY) {
                standbyPreparedCueInMs = plan.deckBCueInMs
                b.seekTo(plan.deckBCueInMs)
            }
            val rawPos = primaryPosProvider()
            val nowElapsed = SystemClock.elapsedRealtime()
            if (rawPos != cueAnchorPosAMs) {
                cueAnchorPosAMs = rawPos
                cueAnchorElapsedMs = nowElapsed
            }
            val driftCompensatedPosA = cueAnchorPosAMs +
                ((nowElapsed - cueAnchorElapsedMs) * a.playbackParameters.speed).toLong().coerceIn(0L, 60L)
            val triggerPosMs = (currentDurationAMs - plan.deckACueOutMs).coerceAtLeast(0L)

            if (plan.loopPreview && driftCompensatedPosA < triggerPosMs) {
                val sec = (driftCompensatedPosA - triggerPosMs).toFloat() / 1_000.0f
                callbacks?.onPrerollTick(plan.fromTrackUri, plan.toTrackUri, sec)
            }

            if (driftCompensatedPosA >= triggerPosMs && b.playbackState == Player.STATE_READY) {
                cueWatchActive = false
                startOverlap(plan, b, next)
            } else {
                handler.postDelayed(this, 12L)
            }
        }
    }

    /** 10ms real-time DSP automation & preview loop clock. */
    private val fastTick = object : Runnable {
        override fun run() {
            val b = standbyExo ?: return
            if (!overlapRunning) return
            val cur = currentPrimaryMedia
            val next = preloadedMedia
            val plan = if (cur != null && next != null) {
                callbacks?.resolveOverlap(cur.trackUri, next.trackUri, currentDurationAMs, next.durationMs) ?: activePlan
            } else {
                activePlan
            } ?: return
            activePlan = plan

            val elapsed = (SystemClock.elapsedRealtime() - overlapStartedElapsedMs).coerceAtLeast(0L)
            val ovDur = plan.overlapDurationMs.coerceAtLeast(1L)
            val t = (elapsed.toFloat() / ovDur.toFloat()).coerceIn(0.0f, 1.0f)
            val aPos = primaryPosProvider()
            val bPos = b.currentPosition.coerceAtLeast(0L)

            callbacks?.onOverlapTick(
                processorsA = primaryProcessors,
                processorsB = standbyProcessors,
                fromTrackUri = plan.fromTrackUri,
                toTrackUri = plan.toTrackUri,
                t = t,
                elapsedMs = elapsed,
                overlapDurationMs = ovDur,
                posAMs = aPos,
                posBMs = bPos,
            )

            if (plan.loopPreview) {
                val a = activePrimaryExoProvider()
                if (elapsed >= ovDur && a?.isPlaying == true) {
                    a.pause()
                }
                if (elapsed >= ovDur) {
                    val postElapsed = (elapsed - ovDur).toFloat()
                    val postRatio = (postElapsed / plan.previewPostRollMs.coerceAtLeast(1L).toFloat()).coerceIn(0.0f, 1.0f)
                    val desiredSpeed = (plan.initialSpeedB + (1.0f - plan.initialSpeedB) * postRatio) * baseSpeedProvider()
                    if (abs(b.playbackParameters.speed - desiredSpeed) > 0.001f) {
                        b.playbackParameters = PlaybackParameters(desiredSpeed.coerceIn(0.5f, 3.0f), 1.0f)
                    }
                }
                if (elapsed >= ovDur + plan.previewPostRollMs) {
                    restartPreviewLoopCycle(plan, b)
                    return
                }
                handler.postDelayed(this, 10L)
            } else if (t >= 1.0f) {
                finishOverlapAndPromote(plan, b)
            } else {
                handler.postDelayed(this, 10L)
            }
        }
    }

    private val recoveryTick = object : Runnable {
        override fun run() {
            val dur = recoveryDurationMs
            val p = activePrimaryExoProvider() ?: return
            if (dur <= 0L) return
            val elapsed = (SystemClock.elapsedRealtime() - recoveryStartElapsedMs).coerceAtLeast(0L)
            val k = (elapsed.toFloat() / dur.toFloat()).coerceIn(0.0f, 1.0f)
            val smooth = k * k * (3.0f - 2.0f * k)
            val base = baseSpeedProvider()
            val factor = recoveryFromSpeed + (1.0f - recoveryFromSpeed) * smooth
            val desired = (factor * base).coerceIn(0.5f, 3.0f)
            if (abs(p.playbackParameters.speed - desired) > 0.0005f) {
                p.playbackParameters = PlaybackParameters(desired, 1.0f)
            }
            if (k < 1.0f) {
                handler.postDelayed(this, 25L)
            } else {
                recoveryDurationMs = 0L
                p.playbackParameters = PlaybackParameters(base, 1.0f)
            }
        }
    }

    fun buildExoInstance(
        processors: Array<AudioProcessor>,
        manageFocus: Boolean,
        customRenderers: DefaultRenderersFactory? = null,
    ): ExoPlayer {
        val rf = customRenderers ?: object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                ctx: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink? {
                if (processors.isEmpty()) {
                    return super.buildAudioSink(ctx, enableFloatOutput, true)
                }
                val sink = DefaultAudioSink.Builder(ctx)
                    .setEnableFloatOutput(false)
                    .setEnableAudioTrackPlaybackParams(true)
                    .setAudioProcessors(processors)
                    .build()
                return object : ForwardingAudioSink(sink) {
                    override fun supportsFormat(format: Format): Boolean =
                        getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED

                    override fun getFormatSupport(format: Format): Int =
                        if (format.sampleMimeType == MimeTypes.AUDIO_RAW) super.getFormatSupport(format)
                        else AudioSink.SINK_FORMAT_UNSUPPORTED

                    override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport =
                        AudioOffloadSupport.DEFAULT_UNSUPPORTED
                }
            }
        }
        val builder = ExoPlayer.Builder(context, rf)
            .setLooper(handler.looper)
            .setAudioAttributes(musicAttributes, manageFocus)
            .setHandleAudioBecomingNoisy(manageFocus)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(25_000, 60_000, 200, 500)
                    .setBackBuffer(15_000, true)
                    .build(),
            )
        sharedPlaybackLooper?.let { builder.setPlaybackLooper(it) }
        return builder.build().also { exo ->
            exo.addListener(object : Player.Listener {
                override fun onAudioSessionIdChanged(audioSessionId: Int) {
                    callbacks?.bindDeckAudioSession(processors, audioSessionId)
                }
            })
        }
    }

    fun onTrackLoaded(media: PlayableMedia, positionMs: Long) {
        currentPrimaryMedia = media
        currentDurationAMs = media.durationMs
        callbacks?.bindDeckTrack(primaryProcessors, media.trackUri, positionMs, media.durationMs)
    }

    fun onPreloaded(media: PlayableMedia, cdnUriString: String) {
        if (preloadedMedia?.fileId != media.fileId) {
            releaseStandbyOnly()
        }
        preloadedMedia = media
        preloadedUriString = cdnUriString
    }

    fun isOverlapActive(): Boolean = overlapRunning || activePlan?.loopPreview == true

    fun invalidatePlan(sources: ProgressiveMediaSource.Factory, nextGeneration: () -> Long) {
        val cur = currentPrimaryMedia ?: return
        val next = preloadedMedia ?: return
        activePlan = callbacks?.resolveOverlap(cur.trackUri, next.trackUri, currentDurationAMs, next.durationMs)
        val plan = activePlan ?: return
        val b = standbyExo
        if (b != null && !overlapRunning && abs(standbyPreparedCueInMs - plan.deckBCueInMs) > 25L) {
            standbyPreparedCueInMs = plan.deckBCueInMs
            b.seekTo(plan.deckBCueInMs)
        } else if (b == null && !overlapRunning) {
            val pos = primaryPosProvider()
            checkSchedule(cur, pos, currentDurationAMs, muted = false, sources = sources, nextGeneration = nextGeneration)
        }
    }

    fun consumePromotedHandoff(fileId: String): PromotedHandoff? {
        val h = promotedHandoff ?: return null
        if (h.media.fileId != fileId) {
            abortAndReset()
            return null
        }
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
        currentPrimaryMedia = currentMedia
        currentDurationAMs = durationAMs
        if (callbacks == null || muted || overlapRunning) return
        val nextMedia = preloadedMedia ?: return
        if (nextMedia.fileId == currentMedia.fileId || durationAMs < 6_000L) return

        val plan = callbacks.resolveOverlap(
            fromTrackUri = currentMedia.trackUri,
            toTrackUri = nextMedia.trackUri,
            durationAMs = durationAMs,
            durationBMs = nextMedia.durationMs,
        )?.also { activePlan = it } ?: return

        val remainingMs = (durationAMs - posAMs).coerceAtLeast(0L)
        // Pre-arm standby Deck B >= 16s ahead of cue-out (or immediately in preview loop mode)
        val prepareThresholdMs = plan.deckACueOutMs + 16_000L
        if (standbyExo == null && (plan.loopPreview || (remainingMs <= prepareThresholdMs && remainingMs > 200L))) {
            prepareStandbyDeck(nextMedia, plan, sources, nextGeneration())
        }
        val b = standbyExo ?: return
        if (abs(standbyPreparedCueInMs - plan.deckBCueInMs) > 25L && b.playbackState == Player.STATE_READY) {
            standbyPreparedCueInMs = plan.deckBCueInMs
            b.seekTo(plan.deckBCueInMs)
        }

        // Start 12ms drift-compensated clock 2.5s ahead of cue-out
        val watchThresholdMs = plan.deckACueOutMs + 2_500L
        if (!cueWatchActive && (plan.loopPreview || remainingMs <= watchThresholdMs)) {
            cueWatchActive = true
            cueAnchorPosAMs = posAMs
            cueAnchorElapsedMs = SystemClock.elapsedRealtime()
            handler.removeCallbacks(cueWatchTick)
            handler.post(cueWatchTick)
        }
    }

    private fun prepareStandbyDeck(
        nextMedia: PlayableMedia,
        plan: OverlapPlan,
        sources: ProgressiveMediaSource.Factory,
        gen: Long,
    ) {
        val procs = callbacks?.createDeckProcessors(true) ?: emptyArray()
        standbyProcessors = procs
        callbacks?.bindDeckTrack(procs, nextMedia.trackUri, plan.deckBCueInMs, nextMedia.durationMs)
        val b = buildExoInstance(procs, manageFocus = false)
        val mediaId = "${nextMedia.fileId}:$gen"
        standbyMediaId = mediaId
        standbyPreparedCueInMs = plan.deckBCueInMs
        b.volume = targetVolumeProvider(nextMedia)
        val startSpeed = (plan.initialSpeedB * baseSpeedProvider()).coerceIn(0.5f, 3.0f)
        b.playbackParameters = PlaybackParameters(startSpeed, 1.0f)
        b.setMediaSource(
            sources.createMediaSource(
                MediaItem.Builder().setUri(preloadedUriString).setMediaId(mediaId).build(),
            ),
            plan.deckBCueInMs,
        )
        b.playWhenReady = false
        b.prepare()
        standbyExo = b
        log("dual-deck standby armed ${nextMedia.trackUri} @${plan.deckBCueInMs}ms (cueOut=${plan.deckACueOutMs}ms)")
    }

    private fun startOverlap(plan: OverlapPlan, b: ExoPlayer, nextMedia: PlayableMedia) {
        overlapRunning = true
        cueWatchActive = false
        handler.removeCallbacks(cueWatchTick)
        overlapStartedElapsedMs = SystemClock.elapsedRealtime()
        b.volume = targetVolumeProvider(nextMedia)
        val startSpeed = (plan.initialSpeedB * baseSpeedProvider()).coerceIn(0.5f, 3.0f)
        b.playbackParameters = PlaybackParameters(startSpeed, 1.0f)
        callbacks?.onOverlapTick(
            processorsA = primaryProcessors,
            processorsB = standbyProcessors,
            fromTrackUri = plan.fromTrackUri,
            toTrackUri = plan.toTrackUri,
            t = 0.0f,
            elapsedMs = 0L,
            overlapDurationMs = plan.overlapDurationMs,
            posAMs = primaryPosProvider(),
            posBMs = b.currentPosition.coerceAtLeast(0L),
        )
        b.playWhenReady = true
        handler.removeCallbacks(fastTick)
        handler.postDelayed(fastTick, 10L)
        log("dual-deck overlap started ${plan.fromTrackUri} -> ${plan.toTrackUri} (${plan.overlapDurationMs}ms)")
    }

    private fun restartPreviewLoopCycle(plan: OverlapPlan, b: ExoPlayer) {
        handler.removeCallbacks(fastTick)
        overlapRunning = false
        val a = activePrimaryExoProvider() ?: return
        b.pause()
        standbyPreparedCueInMs = plan.deckBCueInMs
        b.seekTo(plan.deckBCueInMs)
        callbacks?.onOverlapAborted(primaryProcessors, standbyProcessors)
        a.seekTo(plan.previewStartMs)
        a.play()
        cueWatchActive = true
        cueAnchorPosAMs = plan.previewStartMs
        cueAnchorElapsedMs = SystemClock.elapsedRealtime()
        handler.removeCallbacks(cueWatchTick)
        handler.postDelayed(cueWatchTick, 16L)
    }

    private fun finishOverlapAndPromote(plan: OverlapPlan, b: ExoPlayer) {
        handler.removeCallbacks(fastTick)
        overlapRunning = false
        cueWatchActive = false
        val nextMedia = preloadedMedia
        if (nextMedia == null) {
            abortAndReset()
            return
        }
        val oldPrimaryProcs = primaryProcessors
        primaryProcessors = standbyProcessors
        standbyProcessors = emptyArray()
        standbyExo = null
        activePlan = null
        preloadedMedia = null
        currentPrimaryMedia = nextMedia
        currentDurationAMs = nextMedia.durationMs

        callbacks?.onOverlapFinished(primaryProcessors, plan.fromTrackUri, plan.toTrackUri)
        callbacks?.onOverlapAborted(oldPrimaryProcs, null)
        callbacks?.releaseDeckProcessors(oldPrimaryProcs)

        val handoff = PromotedHandoff(
            player = b,
            processors = primaryProcessors,
            media = nextMedia,
            mediaId = standbyMediaId,
        )
        promotedHandoff = handoff

        if (abs(plan.initialSpeedB - 1.0f) > 0.002f && plan.recoveryDurationMs > 0L) {
            recoveryFromSpeed = plan.initialSpeedB
            recoveryDurationMs = plan.recoveryDurationMs
            recoveryStartElapsedMs = SystemClock.elapsedRealtime()
            handler.removeCallbacks(recoveryTick)
            handler.postDelayed(recoveryTick, 25L)
        }
        val endPos = primaryPosProvider()
        onOverlapCompletePromote?.invoke(handoff, endPos)
    }

    fun onPause() {
        cueWatchActive = false
        handler.removeCallbacks(cueWatchTick)
        if (overlapRunning) {
            handler.removeCallbacks(fastTick)
            standbyExo?.pause()
        }
    }

    fun onResume() {
        if (overlapRunning) {
            standbyExo?.play()
            handler.removeCallbacks(fastTick)
            handler.postDelayed(fastTick, 10L)
        }
    }

    fun abortAndReset() {
        cueWatchActive = false
        handler.removeCallbacks(cueWatchTick)
        handler.removeCallbacks(fastTick)
        handler.removeCallbacks(recoveryTick)
        recoveryDurationMs = 0L
        overlapRunning = false
        activePlan = null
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
        standbyExo?.let { b ->
            standbyExo = null
            runCatching { b.release() }
        }
        standbyProcessors = emptyArray()
        standbyMediaId = ""
        standbyPreparedCueInMs = -1L
        if (oldProcs.isNotEmpty()) {
            callbacks?.releaseDeckProcessors(oldProcs)
        }
    }
}
