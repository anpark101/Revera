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
 * Local dual-decoder coordinator for [Media3DrmPlayer].
 *
 * Uses Track B's sequentially pre-fetched CDN segments and pre-acquired Widevine session to spin up
 * a local secondary [ExoPlayer] (`standbyExo`) ahead of `deckACueOutMs`, mixes Deck A and Deck B
 * locally at `10ms` automation resolution, promotes Deck B seamlessly at `t = 1.0f`, and delays
 * backend `PlayerEvent.Ended` reporting until Deck A has completely finished fading out.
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
    )

    interface DualDeckMixCallbacks {
        fun createDeckProcessors(isSecondaryDeck: Boolean): Array<AudioProcessor>
        fun bindDeckTrack(processors: Array<AudioProcessor>, trackUri: String, startPosMs: Long, durationMs: Long)
        fun resolveOverlap(fromTrackUri: String, toTrackUri: String, durationAMs: Long, durationBMs: Long): OverlapPlan?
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

    private var preloadedMedia: PlayableMedia? = null
    private var preloadedUriString: String = ""
    private var standbyExo: ExoPlayer? = null
    private var standbyProcessors: Array<AudioProcessor> = emptyArray()
    private var standbyMediaId: String = ""
    private var activePlan: OverlapPlan? = null
    private var overlapStartedElapsedMs: Long = 0L
    private var overlapRunning: Boolean = false
    private var recoveryStartElapsedMs: Long = 0L
    private var recoveryDurationMs: Long = 0L
    private var recoveryFromSpeed: Float = 1.0f
    private var promotedHandoff: PromotedHandoff? = null

    var onOverlapCompletePromote: ((PromotedHandoff, Long) -> Unit)? = null
    var baseSpeedProvider: () -> Float = { 1.0f }
    var targetVolumeProvider: (PlayableMedia) -> Float = { 1.0f }

    private val fastTick = object : Runnable {
        override fun run() {
            val plan = activePlan ?: return
            val b = standbyExo ?: return
            if (!overlapRunning) return
            val elapsed = (SystemClock.elapsedRealtime() - overlapStartedElapsedMs).coerceAtLeast(0L)
            val t = (elapsed.toFloat() / plan.overlapDurationMs.coerceAtLeast(1L).toFloat()).coerceIn(0.0f, 1.0f)
            val aPos = primaryPosProvider()
            val bPos = b.currentPosition.coerceAtLeast(0L)
            callbacks?.onOverlapTick(
                processorsA = primaryProcessors,
                processorsB = standbyProcessors,
                fromTrackUri = plan.fromTrackUri,
                toTrackUri = plan.toTrackUri,
                t = t,
                elapsedMs = elapsed,
                overlapDurationMs = plan.overlapDurationMs,
                posAMs = aPos,
                posBMs = bPos,
            )
            if (t >= 1.0f) {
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

    var primaryPosProvider: () -> Long = { 0L }
    var activePrimaryExoProvider: () -> ExoPlayer? = { null }
    private val sharedPlaybackThread: HandlerThread? =
        if (callbacks != null) HandlerThread("engine-dual-playback", Process.THREAD_PRIORITY_AUDIO).apply { start() } else null
    val sharedPlaybackLooper: Looper? get() = sharedPlaybackThread?.looper

    fun buildExoInstance(processors: Array<AudioProcessor>, manageFocus: Boolean, customRenderers: DefaultRenderersFactory? = null): ExoPlayer {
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
                    .setBufferDurationsMs(25_000, 60_000, 250, 750)
                    .setBackBuffer(15_000, true)
                    .build(),
            )
        sharedPlaybackLooper?.let { builder.setPlaybackLooper(it) }
        return builder.build()
    }

    fun onTrackLoaded(media: PlayableMedia, positionMs: Long) {
        callbacks?.bindDeckTrack(primaryProcessors, media.trackUri, positionMs, media.durationMs)
    }

    fun onPreloaded(media: PlayableMedia, cdnUriString: String) {
        if (preloadedMedia?.fileId != media.fileId) {
            releaseStandbyOnly()
        }
        preloadedMedia = media
        preloadedUriString = cdnUriString
    }

    fun isOverlapActive(): Boolean = overlapRunning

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

    /** Called every position tick on the player thread while Deck A is audibly playing. */
    fun checkSchedule(
        currentMedia: PlayableMedia,
        posAMs: Long,
        durationAMs: Long,
        muted: Boolean,
        sources: ProgressiveMediaSource.Factory,
        nextGeneration: () -> Long,
    ) {
        if (callbacks == null || muted || overlapRunning) return
        val nextMedia = preloadedMedia ?: return
        if (nextMedia.fileId == currentMedia.fileId || durationAMs < 8_000L) return
        val plan = activePlan ?: callbacks.resolveOverlap(
            fromTrackUri = currentMedia.trackUri,
            toTrackUri = nextMedia.trackUri,
            durationAMs = durationAMs,
            durationBMs = nextMedia.durationMs,
        )?.also { activePlan = it } ?: return

        val remainingMs = (durationAMs - posAMs).coerceAtLeast(0L)
        val prepareThresholdMs = plan.deckACueOutMs + 5_500L
        if (standbyExo == null && remainingMs <= prepareThresholdMs && remainingMs > 400L) {
            prepareStandbyDeck(nextMedia, plan, sources, nextGeneration())
        }
        val b = standbyExo ?: return
        if (remainingMs <= plan.deckACueOutMs && b.playbackState == Player.STATE_READY) {
            startOverlap(plan, b, nextMedia)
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
        log("dual-deck standby prepared ${nextMedia.trackUri} @${plan.deckBCueInMs}ms (cueOut=${plan.deckACueOutMs}ms)")
    }

    private fun startOverlap(plan: OverlapPlan, b: ExoPlayer, nextMedia: PlayableMedia) {
        overlapRunning = true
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

    private fun finishOverlapAndPromote(plan: OverlapPlan, b: ExoPlayer) {
        handler.removeCallbacks(fastTick)
        overlapRunning = false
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

        callbacks?.onOverlapFinished(primaryProcessors, plan.fromTrackUri, plan.toTrackUri)
        callbacks?.onOverlapAborted(oldPrimaryProcs, null)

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
        sharedPlaybackThread?.quitSafely()
    }

    private fun releaseStandbyOnly() {
        standbyExo?.let { b ->
            standbyExo = null
            runCatching { b.release() }
        }
        standbyProcessors = emptyArray()
        standbyMediaId = ""
    }
}
