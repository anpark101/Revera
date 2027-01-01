/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.automix

import kotlin.math.abs
import kotlinx.serialization.Serializable

@Serializable
enum class TransitionStyle {
    AUTO,
    BASS_SWAP,
    SMOOTH_BLEND,
    RISE,
    FADE,
    FILTER_SWEEP,
    HARD_CUT,
    CUSTOM,
}

@Serializable
enum class StemType {
    BASS,
    VOCALS,
    DRUMS,
    MELODY,
}

@Serializable
data class AutomationPoint(
    val t: Float,
    val value: Float,
) {
    fun clamped(): AutomationPoint = AutomationPoint(
        t = t.coerceIn(0.0f, 1.0f),
        value = value.coerceIn(0.0f, 1.0f),
    )
}

@Serializable
data class StemChannelConfig(
    val deckAGain: Float = 1.0f,
    val deckBGain: Float = 1.0f,
    val deckAMuted: Boolean = false,
    val deckBMuted: Boolean = false,
    val deckASolo: Boolean = false,
    val deckBSolo: Boolean = false,
)

/** Exact preview window & cue-trigger timestamps on Track A and Track B. */
data class PreviewWindowTiming(
    val previewStartMs: Long,
    val transitionTriggerMs: Long,
    val previewEndMs: Long,
    val prerollDurationMs: Long,
    val overlapDurationMs: Long,
    val postRollDurationMs: Long,
    val totalLoopDurationMs: Long,
)

/** Standard DJ Camelot Wheel (`1A..12A` minor, `1B..12B` major) mapping & harmonic compatibility. */
object CamelotWheel {
    // 0..11 Major (C, C#, D, Eb, E, F, F#, G, Ab, A, Bb, B)
    private val majorByPitchClass = arrayOf(
        "8B", "3B", "10B", "5B", "12B", "7B", "2B", "9B", "4B", "11B", "6B", "1B",
    )

    // 0..11 Minor (Cm, C#m, Dm, Ebm, Em, Fm, F#m, Gm, Abm, Am, Bbm, Bm)
    private val minorByPitchClass = arrayOf(
        "5A", "12A", "7A", "2A", "9A", "4A", "11A", "6A", "1A", "8A", "3A", "10A",
    )

    /** Converts `:automix` `TrackAnalysis.key` (`0..11` major, `12..23` minor) to Camelot notation. */
    fun fromAutoMixKeyIndex(keyIndex: Int): String? = when (keyIndex) {
        in 0..11 -> majorByPitchClass[keyIndex]
        in 12..23 -> minorByPitchClass[keyIndex - 12]
        else -> null
    }

    fun fromPitchClass(pitchClass: Int, isMinor: Boolean): String {
        val idx = ((pitchClass % 12) + 12) % 12
        return if (isMinor) minorByPitchClass[idx] else majorByPitchClass[idx]
    }

    fun fallbackForTrack(trackId: String): String {
        val h = trackId.hashCode() and 0x7FFFFFFF
        val num = (h % 12) + 1
        val ring = if (((h ushr 4) and 1) == 0) "A" else "B"
        return "$num$ring"
    }

    fun parse(camelot: String): Pair<Int, Char>? {
        val clean = camelot.trim().uppercase()
        if (clean.length !in 2..3) return null
        val ring = clean.last()
        if (ring != 'A' && ring != 'B') return null
        val num = clean.dropLast(1).toIntOrNull() ?: return null
        if (num !in 1..12) return null
        return num to ring
    }

    fun wheelDistance(numA: Int, numB: Int): Int {
        val raw = abs(numA - numB)
        return minOf(raw, 12 - raw)
    }

    /** True when two Camelot keys mix harmonically (same key, +-1 fifth step, or relative major/minor). */
    fun isHarmonicallyCompatible(keyA: String, keyB: String): Boolean {
        val a = parse(keyA) ?: return false
        val b = parse(keyB) ?: return false
        if (a.first == b.first) return true
        return a.second == b.second && wheelDistance(a.first, b.first) <= 1
    }
}

@Serializable
data class TrackTransitionConfig(
    val playlistId: String,
    val fromTrackId: String,
    val toTrackId: String,
    val transitionStyle: TransitionStyle = TransitionStyle.AUTO,
    val overlapDurationMs: Long = DEFAULT_OVERLAP_MS,
    val overlapBars: Int = DEFAULT_OVERLAP_BARS,
    val deckACueOutMs: Long = DEFAULT_OVERLAP_MS,
    val deckBCueInMs: Long = 0L,
    val bpmSyncEnabled: Boolean = true,
    val bassSwapCrossoverPoint: Float = 0.5f,
    val deckAVolumeCurve: List<AutomationPoint> = emptyList(),
    val deckBVolumeCurve: List<AutomationPoint> = emptyList(),
    val deckABassCurve: List<AutomationPoint> = emptyList(),
    val deckBBassCurve: List<AutomationPoint> = emptyList(),
    val deckAFilterCurve: List<AutomationPoint> = emptyList(),
    val deckBFilterCurve: List<AutomationPoint> = emptyList(),
    val deckAMidHighCurve: List<AutomationPoint> = emptyList(),
    val deckBMidHighCurve: List<AutomationPoint> = emptyList(),
    val deckAHighCurve: List<AutomationPoint> = emptyList(),
    val deckBHighCurve: List<AutomationPoint> = emptyList(),
    val stemSettings: Map<StemType, StemChannelConfig> = defaultStemSettings(),
    val customEdited: Boolean = false,
) {
    fun normalized(bpmA: Float? = null, bpmB: Float? = null): TrackTransitionConfig {
        val clampedDuration = overlapDurationMs.coerceIn(MIN_OVERLAP_MS, MAX_OVERLAP_MS)
        val clampedBars = when {
            overlapBars <= 2 -> 2
            overlapBars <= 4 -> 4
            overlapBars <= 8 -> 8
            else -> 16
        }
        val clampedCrossover = bassSwapCrossoverPoint.coerceIn(0.05f, 0.95f)
        return if (deckAVolumeCurve.isEmpty() || deckBVolumeCurve.isEmpty()) {
            TransitionPresets.applyStyle(
                base = copy(
                    overlapDurationMs = clampedDuration,
                    overlapBars = clampedBars,
                    bassSwapCrossoverPoint = clampedCrossover,
                ),
                style = if (transitionStyle == TransitionStyle.CUSTOM) TransitionStyle.BASS_SWAP else transitionStyle,
                bpmA = bpmA,
                bpmB = bpmB,
            )
        } else {
            val midA = sanitizeCurve(deckAMidHighCurve, 1.0f, 0.0f)
            val midB = sanitizeCurve(deckBMidHighCurve, 0.0f, 1.0f)
            copy(
                overlapDurationMs = clampedDuration,
                overlapBars = clampedBars,
                deckACueOutMs = deckACueOutMs.coerceAtLeast(clampedDuration),
                deckBCueInMs = deckBCueInMs.coerceAtLeast(0L),
                bassSwapCrossoverPoint = clampedCrossover,
                deckAVolumeCurve = sanitizeCurve(deckAVolumeCurve, 1.0f, 0.0f),
                deckBVolumeCurve = sanitizeCurve(deckBVolumeCurve, 0.0f, 1.0f),
                deckABassCurve = sanitizeCurve(deckABassCurve, 1.0f, 0.0f),
                deckBBassCurve = sanitizeCurve(deckBBassCurve, 0.0f, 1.0f),
                deckAFilterCurve = sanitizeCurve(deckAFilterCurve, 0.5f, 0.5f),
                deckBFilterCurve = sanitizeCurve(deckBFilterCurve, 0.5f, 0.5f),
                deckAMidHighCurve = midA,
                deckBMidHighCurve = midB,
                deckAHighCurve = if (deckAHighCurve.isEmpty()) midA else sanitizeCurve(deckAHighCurve, 1.0f, 0.0f),
                deckBHighCurve = if (deckBHighCurve.isEmpty()) midB else sanitizeCurve(deckBHighCurve, 0.0f, 1.0f),
                stemSettings = ensureAllStems(stemSettings),
            )
        }
    }

    companion object {
        const val MIN_OVERLAP_MS = 2_000L
        const val MAX_OVERLAP_MS = 32_000L
        const val DEFAULT_OVERLAP_MS = 8_000L
        const val DEFAULT_OVERLAP_BARS = 8
        const val DEZIPPER_RAMP_MS = 20.0f
        const val PREVIEW_PREROLL_MS = 3_000L
        const val PREVIEW_POSTROLL_MS = 2_000L
        const val PREARM_LEAD_MS = 16_000L
        const val DRIFT_CLOCK_LEAD_MS = 2_500L

        fun computePreviewWindow(
            trackADurationMs: Long,
            deckACueOutMs: Long,
            overlapDurationMs: Long,
        ): PreviewWindowTiming {
            val safeDurA = trackADurationMs.coerceAtLeast(4_000L)
            val safeOverlap = overlapDurationMs.coerceIn(MIN_OVERLAP_MS, MAX_OVERLAP_MS)
            val safeCueOut = deckACueOutMs.coerceIn(safeOverlap, (safeDurA - 500L).coerceAtLeast(safeOverlap))
            val triggerMs = (safeDurA - safeCueOut).coerceAtLeast(0L)
            val startMs = (triggerMs - PREVIEW_PREROLL_MS).coerceAtLeast(0L)
            val endMs = (triggerMs + safeOverlap + PREVIEW_POSTROLL_MS).coerceAtMost(safeDurA)
            val actualPreroll = (triggerMs - startMs).coerceAtLeast(0L)
            val totalLoopMs = actualPreroll + safeOverlap + PREVIEW_POSTROLL_MS
            return PreviewWindowTiming(
                previewStartMs = startMs,
                transitionTriggerMs = triggerMs,
                previewEndMs = endMs,
                prerollDurationMs = actualPreroll,
                overlapDurationMs = safeOverlap,
                postRollDurationMs = PREVIEW_POSTROLL_MS,
                totalLoopDurationMs = totalLoopMs,
            )
        }

        fun pairKey(playlistId: String, fromTrackId: String, toTrackId: String): String =
            "${normalizePlaylistKey(playlistId)}|${normalizeTrackKey(fromTrackId)}|${normalizeTrackKey(toTrackId)}"

        fun normalizePlaylistKey(raw: String): String =
            raw.trim().substringAfterLast(':').ifEmpty { raw.trim() }

        fun normalizeTrackKey(raw: String): String =
            raw.trim().substringAfterLast(':').ifEmpty { raw.trim() }

        fun defaultStemSettings(): Map<StemType, StemChannelConfig> = mapOf(
            StemType.BASS to StemChannelConfig(),
            StemType.VOCALS to StemChannelConfig(),
            StemType.DRUMS to StemChannelConfig(),
            StemType.MELODY to StemChannelConfig(),
        )

        fun ensureAllStems(input: Map<StemType, StemChannelConfig>): Map<StemType, StemChannelConfig> =
            StemType.entries.associateWith { type ->
                val cfg = input[type] ?: StemChannelConfig()
                cfg.copy(
                    deckAGain = cfg.deckAGain.coerceIn(0.0f, 1.25f),
                    deckBGain = cfg.deckBGain.coerceIn(0.0f, 1.25f),
                )
            }

        fun defaultFor(
            playlistId: String,
            fromTrackId: String,
            toTrackId: String,
            bpmA: Float? = null,
            bpmB: Float? = null,
        ): TrackTransitionConfig {
            val snappedMs = bpmA?.takeIf { it in 60f..190f }?.let {
                TransitionTimingMath.barsToDurationMs(DEFAULT_OVERLAP_BARS, it)
            } ?: DEFAULT_OVERLAP_MS
            val base = TrackTransitionConfig(
                playlistId = normalizePlaylistKey(playlistId),
                fromTrackId = normalizeTrackKey(fromTrackId),
                toTrackId = normalizeTrackKey(toTrackId),
                transitionStyle = TransitionStyle.AUTO,
                overlapDurationMs = snappedMs,
                overlapBars = DEFAULT_OVERLAP_BARS,
                deckACueOutMs = snappedMs,
                deckBCueInMs = 0L,
                bpmSyncEnabled = true,
                bassSwapCrossoverPoint = 0.5f,
                stemSettings = defaultStemSettings(),
            )
            return TransitionPresets.applyStyle(base, TransitionStyle.AUTO, bpmA, bpmB)
        }

        fun sanitizeCurve(
            points: List<AutomationPoint>,
            defaultStart: Float,
            defaultEnd: Float,
        ): List<AutomationPoint> {
            if (points.isEmpty()) {
                return listOf(
                    AutomationPoint(0.0f, defaultStart.coerceIn(0.0f, 1.0f)),
                    AutomationPoint(1.0f, defaultEnd.coerceIn(0.0f, 1.0f)),
                )
            }
            val sorted = points.map { it.clamped() }.sortedBy { it.t }.toMutableList()
            if (sorted.first().t > 0.001f) {
                sorted.add(0, AutomationPoint(0.0f, sorted.first().value))
            } else {
                sorted[0] = sorted[0].copy(t = 0.0f)
            }
            if (sorted.last().t < 0.999f) {
                sorted.add(AutomationPoint(1.0f, sorted.last().value))
            } else {
                sorted[sorted.lastIndex] = sorted.last().copy(t = 1.0f)
            }
            return sorted
        }
    }
}

/** Evaluated snapshot of all deck parameters at normalized transition time `t` in `[0.0f, 1.0f]`. */
data class TransitionCurveFrame(
    val t: Float,
    val deckAVolume: Float,
    val deckBVolume: Float,
    val deckABass: Float,
    val deckBBass: Float,
    val deckAFilter: Float,
    val deckBFilter: Float,
    val deckAMidHigh: Float,
    val deckBMidHigh: Float,
    val deckAStems: Map<StemType, Float>,
    val deckBStems: Map<StemType, Float>,
    val deckAHigh: Float = deckAMidHigh,
    val deckBHigh: Float = deckBMidHigh,
)
