/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.automix

import java.util.EnumMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

object TransitionPresets {

    /** Resolves `AUTO` based on whether Deck A and Deck B BPMs are within 8% (or half/double). */
    fun resolveEffectiveStyle(
        style: TransitionStyle,
        bpmA: Float?,
        bpmB: Float?,
    ): TransitionStyle {
        if (style != TransitionStyle.AUTO) return style
        if (bpmA != null && bpmB != null && bpmA > 0f && bpmB > 0f) {
            val (_, syncable) = TransitionTimingMath.computeTempoSyncRatio(bpmA, bpmB, syncEnabled = true)
            return if (syncable) TransitionStyle.BASS_SWAP else TransitionStyle.SMOOTH_BLEND
        }
        return TransitionStyle.BASS_SWAP
    }

    /** Picks an intelligent harmonic + BPM-aware preset for `Auto-Mix All`. */
    fun recommendSmartStyle(
        bpmA: Float?,
        bpmB: Float?,
        camelotA: String?,
        camelotB: String?,
    ): TransitionStyle {
        val (_, syncable) = TransitionTimingMath.computeTempoSyncRatio(bpmA, bpmB, syncEnabled = true)
        val harmonic = camelotA != null && camelotB != null && CamelotWheel.isHarmonicallyCompatible(camelotA, camelotB)
        return when {
            syncable && harmonic -> TransitionStyle.BASS_SWAP
            syncable -> TransitionStyle.FILTER_SWEEP
            harmonic -> TransitionStyle.SMOOTH_BLEND
            else -> TransitionStyle.RISE
        }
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
        if (style == TransitionStyle.CUSTOM && base.deckAVolumeCurve.isNotEmpty() && base.deckBVolumeCurve.isNotEmpty()) {
            return base.copy(
                transitionStyle = TransitionStyle.CUSTOM,
                overlapDurationMs = durationMs,
                customEdited = true,
            ).normalized(bpmA, bpmB)
        }
        val effective = resolveEffectiveStyle(style, bpmA, bpmB)
        val halfRamp = ((TrackTransitionConfig.DEZIPPER_RAMP_MS * 0.5f) / durationMs.toFloat())
            .coerceIn(0.002f, 0.03f)
        return when (effective) {
            TransitionStyle.BASS_SWAP -> {
                val x = base.bassSwapCrossoverPoint.coerceIn(0.10f, 0.90f)
                val x0 = (x - halfRamp).coerceAtLeast(0.01f)
                val x1 = (x + halfRamp).coerceAtMost(0.99f)
                val midA = listOf(
                    AutomationPoint(0.0f, 1.0f),
                    AutomationPoint(0.65f, 0.92f),
                    AutomationPoint(1.0f, 0.0f),
                )
                val midB = listOf(
                    AutomationPoint(0.0f, 0.0f),
                    AutomationPoint(0.35f, 0.92f),
                    AutomationPoint(1.0f, 1.0f),
                )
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
                    deckAMidHighCurve = midA,
                    deckBMidHighCurve = midB,
                    deckAHighCurve = midA,
                    deckBHighCurve = midB,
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
                    deckAHighCurve = volA,
                    deckBHighCurve = volB,
                )
            }
            TransitionStyle.RISE -> {
                val swap0 = (0.75f - halfRamp).coerceAtLeast(0.01f)
                val swap1 = (0.75f + halfRamp).coerceAtMost(0.99f)
                val midA = listOf(
                    AutomationPoint(0.0f, 1.0f),
                    AutomationPoint(0.75f, 0.95f),
                    AutomationPoint(1.0f, 0.0f),
                )
                val midB = listOf(
                    AutomationPoint(0.0f, 0.25f),
                    AutomationPoint(0.75f, 1.0f),
                    AutomationPoint(1.0f, 1.0f),
                )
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
                    deckAMidHighCurve = midA,
                    deckBMidHighCurve = midB,
                    deckAHighCurve = midA,
                    deckBHighCurve = midB,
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
                    deckAHighCurve = flatOne,
                    deckBHighCurve = flatOne,
                )
            }
            TransitionStyle.FILTER_SWEEP -> {
                val x = base.bassSwapCrossoverPoint.coerceIn(0.20f, 0.80f)
                val midA = listOf(
                    AutomationPoint(0.0f, 1.0f),
                    AutomationPoint(0.50f, 0.45f),
                    AutomationPoint(1.0f, 0.0f),
                )
                val midB = listOf(
                    AutomationPoint(0.0f, 0.35f),
                    AutomationPoint(0.65f, 0.90f),
                    AutomationPoint(1.0f, 1.0f),
                )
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
                    deckAMidHighCurve = midA,
                    deckBMidHighCurve = midB,
                    deckAHighCurve = midA,
                    deckBHighCurve = midB,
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
                    deckAHighCurve = dropA,
                    deckBHighCurve = jumpB,
                )
            }
            TransitionStyle.AUTO, TransitionStyle.CUSTOM -> base
        }
    }

    /** Moves the bass-swap crossover point while preserving the 20ms de-zipper ramp. */
    fun withBassSwapCrossover(config: TrackTransitionConfig, crossover: Float): TrackTransitionConfig {
        val x = crossover.coerceIn(0.08f, 0.92f)
        val halfRamp = ((TrackTransitionConfig.DEZIPPER_RAMP_MS * 0.5f) / config.overlapDurationMs.coerceAtLeast(1L))
            .coerceIn(0.002f, 0.03f)
        val x0 = (x - halfRamp).coerceAtLeast(0.01f)
        val x1 = (x + halfRamp).coerceAtMost(0.99f)
        return config.copy(
            transitionStyle = TransitionStyle.CUSTOM,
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

    /** Evaluates all Deck A & Deck B automation curves + 3-band EQ + Mute/Solo stem matrix at `t`. */
    fun sample(config: TrackTransitionConfig, t: Float, bpmA: Float? = null, bpmB: Float? = null): TransitionCurveFrame {
        val norm = if (config.deckAVolumeCurve.isEmpty()) config.normalized(bpmA, bpmB) else config
        val u = t.coerceIn(0.0f, 1.0f)
        val anySoloA = norm.stemSettings.values.any { it.deckASolo }
        val anySoloB = norm.stemSettings.values.any { it.deckBSolo }
        val stemsA = EnumMap<StemType, Float>(StemType::class.java)
        val stemsB = EnumMap<StemType, Float>(StemType::class.java)
        val bassA = evaluate(norm.deckABassCurve, u, 1.0f)
        val bassB = evaluate(norm.deckBBassCurve, u, 1.0f)
        val midA = evaluate(norm.deckAMidHighCurve, u, 1.0f)
        val midB = evaluate(norm.deckBMidHighCurve, u, 1.0f)
        val highA = if (norm.deckAHighCurve.isEmpty()) midA else evaluate(norm.deckAHighCurve, u, midA)
        val highB = if (norm.deckBHighCurve.isEmpty()) midB else evaluate(norm.deckBHighCurve, u, midB)
        for (type in StemType.entries) {
            val ch = norm.stemSettings[type] ?: StemChannelConfig()
            val allowedA = !ch.deckAMuted && (!anySoloA || ch.deckASolo)
            val allowedB = !ch.deckBMuted && (!anySoloB || ch.deckBSolo)
            val laneModA = when (type) {
                StemType.BASS -> bassA
                StemType.DRUMS -> highA
                StemType.VOCALS, StemType.MELODY -> midA
            }
            val laneModB = when (type) {
                StemType.BASS -> bassB
                StemType.DRUMS -> highB
                StemType.VOCALS, StemType.MELODY -> midB
            }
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
            deckAMidHigh = midA,
            deckBMidHigh = midB,
            deckAStems = stemsA,
            deckBStems = stemsB,
            deckAHigh = highA,
            deckBHigh = highB,
        )
    }
}

object TransitionTimingMath {
    const val BEATS_PER_BAR = 4
    const val MAX_TEMPO_STRETCH_RATIO = 0.08f
    const val DEFAULT_TEMPO_RECOVERY_MS = 2_000L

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
        return candidates.minByOrNull { abs(it - rawBars) } ?: 8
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

    fun computeTempoRecoveryDurationMs(deckBBpm: Float? = null): Long =
        if (deckBBpm != null && deckBBpm > 0f) DEFAULT_TEMPO_RECOVERY_MS else DEFAULT_TEMPO_RECOVERY_MS
}
