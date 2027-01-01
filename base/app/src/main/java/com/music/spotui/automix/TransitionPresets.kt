/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.automix

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

object TransitionPresets {

    /** Resolves `AUTO` based on whether Deck A and Deck B BPMs are within 8%. */
    fun resolveEffectiveStyle(
        style: TransitionStyle,
        bpmA: Float?,
        bpmB: Float?,
    ): TransitionStyle {
        if (style != TransitionStyle.AUTO) return style
        if (bpmA != null && bpmB != null && bpmA > 0f && bpmB > 0f) {
            val relDiff = abs(bpmA - bpmB) / max(bpmA, bpmB)
            return if (relDiff <= 0.08f) TransitionStyle.BASS_SWAP else TransitionStyle.SMOOTH_BLEND
        }
        return TransitionStyle.BASS_SWAP
    }

    fun applyStyle(
        base: TrackTransitionConfig,
        style: TransitionStyle,
        bpmA: Float? = null,
        bpmB: Float? = null,
    ): TrackTransitionConfig {
        val durationMs = base.overlapDurationMs.coerceIn(
            TrackTransitionConfig.MIN_OVERLAP_MS,
            TrackTransitionConfig.MAX_OVERLAP_MS,
        )
        val effective = resolveEffectiveStyle(style, bpmA, bpmB)
        val halfRamp = ((TrackTransitionConfig.DEZIPPER_RAMP_MS * 0.5f) / durationMs.toFloat())
            .coerceIn(0.002f, 0.03f)
        return when (effective) {
            TransitionStyle.BASS_SWAP -> {
                val x = base.bassSwapCrossoverPoint.coerceIn(0.10f, 0.90f)
                val x0 = (x - halfRamp).coerceAtLeast(0.01f)
                val x1 = (x + halfRamp).coerceAtMost(0.99f)
                base.copy(
                    transitionStyle = style,
                    overlapDurationMs = durationMs,
                    deckAVolumeCurve = listOf(
                        AutomationPoint(0.0f, 1.0f),
                        AutomationPoint(0.20f, 1.0f),
                        AutomationPoint(0.80f, 0.96f),
                        AutomationPoint(1.0f, 0.0f),
                    ),
                    deckBVolumeCurve = listOf(
                        AutomationPoint(0.0f, 0.0f),
                        AutomationPoint(0.20f, 0.96f),
                        AutomationPoint(0.80f, 1.0f),
                        AutomationPoint(1.0f, 1.0f),
                    ),
                    deckABassCurve = listOf(
                        AutomationPoint(0.0f, 1.0f),
                        AutomationPoint(x0, 1.0f),
                        AutomationPoint(x1, 0.0f),
                        AutomationPoint(1.0f, 0.0f),
                    ),
                    deckBBassCurve = listOf(
                        AutomationPoint(0.0f, 0.0f),
                        AutomationPoint(x0, 0.0f),
                        AutomationPoint(x1, 1.0f),
                        AutomationPoint(1.0f, 1.0f),
                    ),
                    deckAFilterCurve = flatFilterCurve(),
                    deckBFilterCurve = flatFilterCurve(),
                    deckAMidHighCurve = listOf(
                        AutomationPoint(0.0f, 1.0f),
                        AutomationPoint(0.65f, 0.92f),
                        AutomationPoint(1.0f, 0.0f),
                    ),
                    deckBMidHighCurve = listOf(
                        AutomationPoint(0.0f, 0.0f),
                        AutomationPoint(0.35f, 0.92f),
                        AutomationPoint(1.0f, 1.0f),
                    ),
                )
            }
            TransitionStyle.SMOOTH_BLEND -> {
                val steps = 8
                val volA = (0..steps).map { i ->
                    val t = i.toFloat() / steps.toFloat()
                    AutomationPoint(t, cos(t * PI * 0.5).toFloat().coerceIn(0.0f, 1.0f))
                }
                val volB = (0..steps).map { i ->
                    val t = i.toFloat() / steps.toFloat()
                    AutomationPoint(t, sin(t * PI * 0.5).toFloat().coerceIn(0.0f, 1.0f))
                }
                base.copy(
                    transitionStyle = style,
                    overlapDurationMs = durationMs,
                    deckAVolumeCurve = volA,
                    deckBVolumeCurve = volB,
                    deckABassCurve = volA,
                    deckBBassCurve = volB,
                    deckAFilterCurve = flatFilterCurve(),
                    deckBFilterCurve = flatFilterCurve(),
                    deckAMidHighCurve = volA,
                    deckBMidHighCurve = volB,
                )
            }
            TransitionStyle.RISE -> {
                val swap0 = (0.75f - halfRamp).coerceAtLeast(0.01f)
                val swap1 = (0.75f + halfRamp).coerceAtMost(0.99f)
                base.copy(
                    transitionStyle = style,
                    overlapDurationMs = durationMs,
                    bassSwapCrossoverPoint = 0.75f,
                    deckAVolumeCurve = listOf(
                        AutomationPoint(0.0f, 1.0f),
                        AutomationPoint(0.75f, 1.0f),
                        AutomationPoint(1.0f, 0.0f),
                    ),
                    deckBVolumeCurve = listOf(
                        AutomationPoint(0.0f, 0.0f),
                        AutomationPoint(0.45f, 0.62f),
                        AutomationPoint(0.75f, 0.95f),
                        AutomationPoint(1.0f, 1.0f),
                    ),
                    deckABassCurve = listOf(
                        AutomationPoint(0.0f, 1.0f),
                        AutomationPoint(swap0, 1.0f),
                        AutomationPoint(swap1, 0.0f),
                        AutomationPoint(1.0f, 0.0f),
                    ),
                    deckBBassCurve = listOf(
                        AutomationPoint(0.0f, 0.0f),
                        AutomationPoint(swap0, 0.0f),
                        AutomationPoint(swap1, 1.0f),
                        AutomationPoint(1.0f, 1.0f),
                    ),
                    deckAFilterCurve = listOf(
                        AutomationPoint(0.0f, 0.50f),
                        AutomationPoint(0.75f, 0.50f),
                        AutomationPoint(1.0f, 0.68f),
                    ),
                    deckBFilterCurve = listOf(
                        AutomationPoint(0.0f, 0.85f),
                        AutomationPoint(0.75f, 0.54f),
                        AutomationPoint(1.0f, 0.50f),
                    ),
                    deckAMidHighCurve = listOf(
                        AutomationPoint(0.0f, 1.0f),
                        AutomationPoint(0.75f, 0.95f),
                        AutomationPoint(1.0f, 0.0f),
                    ),
                    deckBMidHighCurve = listOf(
                        AutomationPoint(0.0f, 0.25f),
                        AutomationPoint(0.75f, 1.0f),
                        AutomationPoint(1.0f, 1.0f),
                    ),
                )
            }
            TransitionStyle.FADE -> {
                val linOut = listOf(AutomationPoint(0.0f, 1.0f), AutomationPoint(1.0f, 0.0f))
                val linIn = listOf(AutomationPoint(0.0f, 0.0f), AutomationPoint(1.0f, 1.0f))
                val flatOne = listOf(AutomationPoint(0.0f, 1.0f), AutomationPoint(1.0f, 1.0f))
                base.copy(
                    transitionStyle = style,
                    overlapDurationMs = durationMs,
                    deckAVolumeCurve = linOut,
                    deckBVolumeCurve = linIn,
                    deckABassCurve = flatOne,
                    deckBBassCurve = flatOne,
                    deckAFilterCurve = flatFilterCurve(),
                    deckBFilterCurve = flatFilterCurve(),
                    deckAMidHighCurve = flatOne,
                    deckBMidHighCurve = flatOne,
                )
            }
            TransitionStyle.FILTER_SWEEP -> {
                val x = base.bassSwapCrossoverPoint.coerceIn(0.20f, 0.80f)
                base.copy(
                    transitionStyle = style,
                    overlapDurationMs = durationMs,
                    deckAVolumeCurve = listOf(
                        AutomationPoint(0.0f, 1.0f),
                        AutomationPoint(0.50f, 0.82f),
                        AutomationPoint(1.0f, 0.0f),
                    ),
                    deckBVolumeCurve = listOf(
                        AutomationPoint(0.0f, 0.0f),
                        AutomationPoint(0.50f, 0.82f),
                        AutomationPoint(1.0f, 1.0f),
                    ),
                    deckABassCurve = listOf(
                        AutomationPoint(0.0f, 1.0f),
                        AutomationPoint(x, 0.72f),
                        AutomationPoint(1.0f, 0.0f),
                    ),
                    deckBBassCurve = listOf(
                        AutomationPoint(0.0f, 0.0f),
                        AutomationPoint(x, 0.55f),
                        AutomationPoint(1.0f, 1.0f),
                    ),
                    deckAFilterCurve = listOf(
                        AutomationPoint(0.0f, 0.50f),
                        AutomationPoint(0.55f, 0.28f),
                        AutomationPoint(1.0f, 0.10f),
                    ),
                    deckBFilterCurve = listOf(
                        AutomationPoint(0.0f, 0.90f),
                        AutomationPoint(0.55f, 0.66f),
                        AutomationPoint(1.0f, 0.50f),
                    ),
                    deckAMidHighCurve = listOf(
                        AutomationPoint(0.0f, 1.0f),
                        AutomationPoint(0.50f, 0.45f),
                        AutomationPoint(1.0f, 0.0f),
                    ),
                    deckBMidHighCurve = listOf(
                        AutomationPoint(0.0f, 0.35f),
                        AutomationPoint(0.65f, 0.90f),
                        AutomationPoint(1.0f, 1.0f),
                    ),
                )
            }
            TransitionStyle.HARD_CUT -> {
                val cut0 = (0.95f - halfRamp).coerceAtLeast(0.01f)
                val cut1 = (0.95f + halfRamp).coerceAtMost(0.999f)
                val dropA = listOf(
                    AutomationPoint(0.0f, 1.0f),
                    AutomationPoint(cut0, 1.0f),
                    AutomationPoint(cut1, 0.0f),
                    AutomationPoint(1.0f, 0.0f),
                )
                val jumpB = listOf(
                    AutomationPoint(0.0f, 0.0f),
                    AutomationPoint(cut0, 0.0f),
                    AutomationPoint(cut1, 1.0f),
                    AutomationPoint(1.0f, 1.0f),
                )
                base.copy(
                    transitionStyle = style,
                    overlapDurationMs = durationMs,
                    bassSwapCrossoverPoint = 0.95f,
                    deckAVolumeCurve = dropA,
                    deckBVolumeCurve = jumpB,
                    deckABassCurve = dropA,
                    deckBBassCurve = jumpB,
                    deckAFilterCurve = flatFilterCurve(),
                    deckBFilterCurve = flatFilterCurve(),
                    deckAMidHighCurve = dropA,
                    deckBMidHighCurve = jumpB,
                )
            }
            TransitionStyle.AUTO -> base
        }
    }

    /** Moves the bass-swap crossover point while preserving the 40ms de-zipper ramp. */
    fun withBassSwapCrossover(config: TrackTransitionConfig, crossover: Float): TrackTransitionConfig {
        val x = crossover.coerceIn(0.08f, 0.92f)
        val halfRamp = ((TrackTransitionConfig.DEZIPPER_RAMP_MS * 0.5f) / config.overlapDurationMs.coerceAtLeast(1L))
            .coerceIn(0.002f, 0.03f)
        val x0 = (x - halfRamp).coerceAtLeast(0.01f)
        val x1 = (x + halfRamp).coerceAtMost(0.99f)
        return config.copy(
            bassSwapCrossoverPoint = x,
            deckABassCurve = listOf(
                AutomationPoint(0.0f, 1.0f),
                AutomationPoint(x0, 1.0f),
                AutomationPoint(x1, 0.0f),
                AutomationPoint(1.0f, 0.0f),
            ),
            deckBBassCurve = listOf(
                AutomationPoint(0.0f, 0.0f),
                AutomationPoint(x0, 0.0f),
                AutomationPoint(x1, 1.0f),
                AutomationPoint(1.0f, 1.0f),
            ),
            customEdited = true,
        )
    }

    private fun flatFilterCurve(): List<AutomationPoint> = listOf(
        AutomationPoint(0.0f, 0.50f),
        AutomationPoint(1.0f, 0.50f),
    )
}

object TransitionCurveEvaluator {

    /** Piecewise-linear interpolation of `points` at `t` in `[0.0f, 1.0f]`. */
    fun evaluate(points: List<AutomationPoint>, t: Float, defaultValue: Float = 1.0f): Float {
        if (points.isEmpty()) return defaultValue.coerceIn(0.0f, 1.0f)
        val clampedT = t.coerceIn(0.0f, 1.0f)
        if (points.size == 1) return points[0].value.coerceIn(0.0f, 1.0f)
        if (clampedT <= points.first().t) return points.first().value.coerceIn(0.0f, 1.0f)
        if (clampedT >= points.last().t) return points.last().value.coerceIn(0.0f, 1.0f)
        for (i in 0 until points.size - 1) {
            val p0 = points[i]
            val p1 = points[i + 1]
            if (clampedT <= p1.t) {
                val span = (p1.t - p0.t)
                if (span <= 1e-6f) return p1.value.coerceIn(0.0f, 1.0f)
                val alpha = ((clampedT - p0.t) / span).coerceIn(0.0f, 1.0f)
                return (p0.value + (p1.value - p0.value) * alpha).coerceIn(0.0f, 1.0f)
            }
        }
        return points.last().value.coerceIn(0.0f, 1.0f)
    }

    /** Evaluates all Deck A & Deck B automation curves + Mute/Solo stem matrix at `t`. */
    fun sample(config: TrackTransitionConfig, t: Float, bpmA: Float? = null, bpmB: Float? = null): TransitionCurveFrame {
        val norm = if (config.deckAVolumeCurve.isEmpty()) config.normalized(bpmA, bpmB) else config
        val u = t.coerceIn(0.0f, 1.0f)
        val anySoloA = norm.stemSettings.values.any { it.deckASolo }
        val anySoloB = norm.stemSettings.values.any { it.deckBSolo }
        val stemsA = HashMap<StemType, Float>(4)
        val stemsB = HashMap<StemType, Float>(4)
        val bassA = evaluate(norm.deckABassCurve, u, 1.0f)
        val bassB = evaluate(norm.deckBBassCurve, u, 1.0f)
        val midHighA = evaluate(norm.deckAMidHighCurve, u, 1.0f)
        val midHighB = evaluate(norm.deckBMidHighCurve, u, 1.0f)
        for (type in StemType.entries) {
            val ch = norm.stemSettings[type] ?: StemChannelConfig()
            val allowedA = !ch.deckAMuted && (!anySoloA || ch.deckASolo)
            val allowedB = !ch.deckBMuted && (!anySoloB || ch.deckBSolo)
            val laneModA = if (type == StemType.BASS) bassA else midHighA
            val laneModB = if (type == StemType.BASS) bassB else midHighB
            stemsA[type] = if (allowedA) (ch.deckAGain * laneModA).coerceIn(0.0f, 1.25f) else 0.0f
            stemsB[type] = if (allowedB) (ch.deckBGain * laneModB).coerceIn(0.0f, 1.25f) else 0.0f
        }
        return TransitionCurveFrame(
            t = u,
            deckAVolume = evaluate(norm.deckAVolumeCurve, u, 1.0f),
            deckBVolume = evaluate(norm.deckBVolumeCurve, u, 0.0f),
            deckABass = bassA,
            deckBBass = bassB,
            deckAFilter = evaluate(norm.deckAFilterCurve, u, 0.5f),
            deckBFilter = evaluate(norm.deckBFilterCurve, u, 0.5f),
            deckAMidHigh = midHighA,
            deckBMidHigh = midHighB,
            deckAStems = stemsA,
            deckBStems = stemsB,
        )
    }
}

object TransitionTimingMath {
    const val BEATS_PER_BAR = 4
    const val MAX_TEMPO_STRETCH_RATIO = 0.12f

    fun barsToDurationMs(bars: Int, bpm: Float): Long {
        val safeBpm = bpm.takeIf { it in 50f..200f } ?: 120f
        val barMs = (60_000.0 / safeBpm.toDouble()) * BEATS_PER_BAR.toDouble()
        return (barMs * bars.coerceAtLeast(1)).roundToLong()
            .coerceIn(TrackTransitionConfig.MIN_OVERLAP_MS, TrackTransitionConfig.MAX_OVERLAP_MS)
    }

    fun snapDurationToBarGridMs(targetDurationMs: Long, bpm: Float?): Pair<Long, Int> {
        val clamped = targetDurationMs.coerceIn(
            TrackTransitionConfig.MIN_OVERLAP_MS,
            TrackTransitionConfig.MAX_OVERLAP_MS,
        )
        val safeBpm = bpm?.takeIf { it in 55f..190f } ?: return clamped to nearestStandardBars(clamped, 120f)
        val barMs = (60_000.0 / safeBpm.toDouble()) * BEATS_PER_BAR.toDouble()
        val wholeBars = max(1, (clamped.toDouble() / barMs).roundToInt())
        val snappedMs = (wholeBars * barMs).roundToLong()
            .coerceIn(TrackTransitionConfig.MIN_OVERLAP_MS, TrackTransitionConfig.MAX_OVERLAP_MS)
        return snappedMs to nearestStandardBars(snappedMs, safeBpm)
    }

    fun nearestStandardBars(durationMs: Long, bpm: Float): Int {
        val barMs = (60_000.0 / bpm.coerceIn(55f, 190f).toDouble()) * BEATS_PER_BAR.toDouble()
        val rawBars = durationMs.toDouble() / barMs
        val candidates = intArrayOf(2, 4, 8, 16)
        return candidates.minByOrNull { abs(it - rawBars) } ?: 4
    }

    fun computeTempoSyncRatio(deckABpm: Float?, deckBBpm: Float?, syncEnabled: Boolean): Pair<Float, Boolean> {
        if (!syncEnabled || deckABpm == null || deckBBpm == null || deckABpm <= 0f || deckBBpm <= 0f) {
            return 1.0f to false
        }
        val candidates = floatArrayOf(
            deckABpm / deckBBpm,
            (deckABpm * 0.5f) / deckBBpm,
            (deckABpm * 2.0f) / deckBBpm,
        )
        val best = candidates.minByOrNull { abs(it - 1.0f) } ?: return 1.0f to false
        return if (abs(best - 1.0f) <= MAX_TEMPO_STRETCH_RATIO) {
            best.coerceIn(1.0f - MAX_TEMPO_STRETCH_RATIO, 1.0f + MAX_TEMPO_STRETCH_RATIO) to true
        } else {
            1.0f to false
        }
    }

    fun computeTempoRecoveryDurationMs(deckBBpm: Float?): Long {
        val safeBpm = deckBBpm?.takeIf { it in 60f..185f } ?: 120f
        val fourBarsMs = ((60_000.0 / safeBpm.toDouble()) * 16.0).roundToLong()
        return fourBarsMs.coerceIn(1_800L, 4_000L)
    }
}
