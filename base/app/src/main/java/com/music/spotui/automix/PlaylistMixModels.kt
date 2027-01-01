/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.automix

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
                style = transitionStyle,
                bpmA = bpmA,
                bpmB = bpmB,
            )
        } else {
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
                deckAMidHighCurve = sanitizeCurve(deckAMidHighCurve, 1.0f, 0.0f),
                deckBMidHighCurve = sanitizeCurve(deckBMidHighCurve, 0.0f, 1.0f),
                stemSettings = ensureAllStems(stemSettings),
            )
        }
    }

    companion object {
        const val MIN_OVERLAP_MS = 2_000L
        const val MAX_OVERLAP_MS = 16_000L
        const val DEFAULT_OVERLAP_MS = 8_000L
        const val DEFAULT_OVERLAP_BARS = 4
        const val DEZIPPER_RAMP_MS = 40.0f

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
)
