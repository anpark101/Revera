package com.music.spotui.ui.look

import kotlin.math.abs

internal data class LyricClockReading(
    val positionMs: Long,
    val sampledAtMs: Long,
    val discontinuity: Long,
    val isPlaying: Boolean,
)

/**
 * Keeps a lyric position moving smoothly at frame rate between coarse player samples.
 *
 * Player backends publish `positionMs` once per polling tick while the UI draws at 60–120 Hz.
 * Reading `positionMs + (now - sampledAtMs)` directly jumps back by 10–40 ms whenever a new
 * sample arrives slightly behind our wall-clock extrapolation — visible as jitter on a word
 * sweep. Instead, we hold the lowest anchor consistent with all samples seen since the last
 * explicit discontinuity (so small late polls can only confirm or pull back the anchor without
 * snapping the displayed time), clamp the displayed value monotonic across normal frames, and
 * blend genuine mid-stream drift (`HARD_DRIFT_MS..SNAP_MS`) in smoothly rather than snapping.
 */
internal class LyricClock {
    private var anchorPositionMs = 0L
    private var anchorWallMs = 0L
    private var lastSampledAtMs = Long.MIN_VALUE
    private var lastDiscontinuity = Long.MIN_VALUE
    private var heldDiscontinuity = Long.MIN_VALUE
    private var displayedMs = 0L
    private var initialized = false
    private var held = true
    private var correctionFromMs = 0L
    private var correctionStartMs = 0L
    private var correctionGlide = false

    fun hold(
        positionMs: Long,
        nowMs: Long,
        discontinuity: Long = lastDiscontinuity,
        preserveDisplay: Boolean = false,
    ): Long {
        val clamped = positionMs.coerceAtLeast(0L)
        if (!preserveDisplay || !initialized || discontinuity != heldDiscontinuity) {
            displayedMs = clamped
        }
        anchorPositionMs = displayedMs
        anchorWallMs = nowMs
        heldDiscontinuity = discontinuity
        correctionGlide = false
        initialized = true
        held = true
        return displayedMs
    }

    /** Applies pause/seek/track updates arriving through state flows without needing a vsync frame. */
    fun observe(
        reading: LyricClockReading,
        nowMs: Long,
        active: Boolean = reading.isPlaying,
    ): Long {
        val reported = reading.positionMs.coerceAtLeast(0L)
        return when {
            !active -> hold(
                positionMs = reported,
                nowMs = nowMs,
                discontinuity = reading.discontinuity,
                preserveDisplay = reading.discontinuity == lastDiscontinuity,
            )
            !initialized || reading.discontinuity != lastDiscontinuity ->
                frame(nowMs, reported, reading.sampledAtMs, reading.discontinuity)
            else -> displayedMs
        }
    }

    fun frame(
        nowMs: Long,
        reading: LyricClockReading,
        rate: Float = 1f,
    ): Long = if (!reading.isPlaying) {
        observe(reading, nowMs, active = false)
    } else {
        frame(nowMs, reading.positionMs, reading.sampledAtMs, reading.discontinuity, rate)
    }

    fun frame(
        nowMs: Long,
        reportedMs: Long,
        sampledAtMs: Long,
        discontinuity: Long,
        rate: Float = 1f,
    ): Long {
        val reported = reportedMs.coerceAtLeast(0L)
        val safeRate = if (rate.isFinite() && rate > 0f) rate else 1f
        val sampleOrigin = sampledAtMs.coerceAtMost(nowMs)
        val discontinuous = !initialized || discontinuity != lastDiscontinuity
        val resuming = held && !discontinuous
        if (discontinuous || resuming) {
            anchorPositionMs = reported
            anchorWallMs = sampleOrigin
            lastSampledAtMs = sampledAtMs
            lastDiscontinuity = discontinuity
            heldDiscontinuity = discontinuity
            val target = (reported + ((nowMs - sampleOrigin).coerceAtLeast(0L) * safeRate).toLong())
                .coerceAtLeast(0L)
            if (!resuming || target >= displayedMs) {
                displayedMs = target
            }
            correctionGlide = false
            initialized = true
            held = false
            return displayedMs
        }

        if (sampledAtMs != lastSampledAtMs) {
            lastSampledAtMs = sampledAtMs
            val impliedAtAnchor = reported - ((sampleOrigin - anchorWallMs) * safeRate).toLong()
            val drift = impliedAtAnchor - anchorPositionMs
            when {
                abs(drift) >= SNAP_MS -> {
                    anchorPositionMs = reported
                    anchorWallMs = sampleOrigin
                    displayedMs = (reported + ((nowMs - sampleOrigin).coerceAtLeast(0L) * safeRate).toLong())
                        .coerceAtLeast(0L)
                    correctionGlide = false
                    return displayedMs
                }
                abs(drift) >= HARD_DRIFT_MS -> {
                    correctionFromMs = displayedMs
                    correctionStartMs = nowMs
                    correctionGlide = true
                    anchorPositionMs = reported
                    anchorWallMs = sampleOrigin
                }
                impliedAtAnchor < anchorPositionMs -> {
                    // Sample arrived slightly behind our anchor — adopt the lower anchor cleanly;
                    // the monotonic clamp below holds the display steady for those few ms instead
                    // of jumping backward.
                    anchorPositionMs = reported
                    anchorWallMs = sampleOrigin
                    correctionGlide = false
                }
            }
        }

        val predicted = (anchorPositionMs + ((nowMs - anchorWallMs).coerceAtLeast(0L) * safeRate).toLong())
            .coerceAtLeast(0L)
        if (correctionGlide) {
            val elapsed = (nowMs - correctionStartMs).coerceAtLeast(0L)
            if (elapsed >= CORRECTION_BLEND_MS) {
                correctionGlide = false
                displayedMs = predicted
            } else {
                val t = elapsed.toFloat() / CORRECTION_BLEND_MS.toFloat()
                val eased = t * t * (3f - 2f * t)
                displayedMs = (correctionFromMs + ((predicted - correctionFromMs) * eased).toLong())
                    .coerceAtLeast(0L)
            }
            return displayedMs
        }

        if (predicted > displayedMs) {
            displayedMs = predicted
        }
        return displayedMs
    }

    companion object {
        /** Drift within normal polling / callback jitter: absorbed without moving backward. */
        const val HARD_DRIFT_MS = 140L

        /** Drift too large to glide across (unflagged seek, device handoff): snap cleanly. */
        const val SNAP_MS = 900L

        /** Smoothstep window for mid-stream audio clock resyncs. */
        const val CORRECTION_BLEND_MS = 180L
    }
}
