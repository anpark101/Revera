/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.mix

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.music.spotui.automix.AutomationPoint
import com.music.spotui.automix.BeatGridResult
import com.music.spotui.automix.TrackTransitionConfig
import com.music.spotui.automix.TransitionPresets
import com.music.spotui.automix.TransitionStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Strictly isolated editor tabs:
 * - [FULL_PREVIEW]: Read-only multi-curve composite view (Volume + Bass + Filter, zero node handles).
 * - [VOLUME]: Renders & edits ONLY Volume curves (`#1DB954` / `#2DE2E6`).
 * - [BASS]: Renders & edits ONLY Bass curves (`#FF6B35` / `#FFB703`) + Bass Swap crossover.
 * - [FILTER]: Renders & edits ONLY Filter curves (`#A855F7` / `#EC4899`).
 */
enum class EditorCurveTab {
    FULL_PREVIEW,
    VOLUME,
    BASS,
    FILTER,
}

internal fun DrawScope.drawActiveTabCurves(
    cfg: TrackTransitionConfig,
    tab: EditorCurveTab,
    x0: Float,
    x1: Float,
    canvasH: Float,
) {
    val spanW = (x1 - x0).coerceAtLeast(1f)
    fun drawPointsCurve(points: List<AutomationPoint>, color: Color, showHandles: Boolean, strokeDp: Float = 2.4f) {
        if (points.isEmpty()) return
        val path = Path()
        points.forEachIndexed { idx, pt ->
            val px = x0 + pt.t.coerceIn(0f, 1f) * spanW
            val py = (1.0f - pt.value.coerceIn(0f, 1f)) * canvasH
            if (idx == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = strokeDp.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        if (showHandles) {
            for (pt in points) {
                val px = x0 + pt.t.coerceIn(0f, 1f) * spanW
                val py = (1.0f - pt.value.coerceIn(0f, 1f)) * canvasH
                drawCircle(color = MixPalette.CanvasBg, radius = 6.dp.toPx(), center = Offset(px, py))
                drawCircle(color = color, radius = 4.4.dp.toPx(), center = Offset(px, py))
            }
        }
    }

    when (tab) {
        EditorCurveTab.FULL_PREVIEW -> {
            // Read-only composite overlay of all 3 curve families (zero draggable handles)
            drawPointsCurve(cfg.deckAFilterCurve, MixPalette.FilterPurpleA.copy(alpha = 0.72f), showHandles = false, strokeDp = 1.7f)
            drawPointsCurve(cfg.deckBFilterCurve, MixPalette.FilterPinkB.copy(alpha = 0.72f), showHandles = false, strokeDp = 1.7f)
            drawPointsCurve(cfg.deckABassCurve, MixPalette.BassOrangeA.copy(alpha = 0.80f), showHandles = false, strokeDp = 1.9f)
            drawPointsCurve(cfg.deckBBassCurve, MixPalette.BassGoldB.copy(alpha = 0.80f), showHandles = false, strokeDp = 1.9f)
            drawPointsCurve(cfg.deckAVolumeCurve, MixPalette.DeckAGreen, showHandles = false, strokeDp = 2.5f)
            drawPointsCurve(cfg.deckBVolumeCurve, MixPalette.DeckBCyan, showHandles = false, strokeDp = 2.5f)
        }
        EditorCurveTab.VOLUME -> {
            drawPointsCurve(cfg.deckAVolumeCurve, MixPalette.DeckAGreen, showHandles = true)
            drawPointsCurve(cfg.deckBVolumeCurve, MixPalette.DeckBCyan, showHandles = true)
        }
        EditorCurveTab.BASS -> {
            drawPointsCurve(cfg.deckABassCurve, MixPalette.BassOrangeA, showHandles = true)
            drawPointsCurve(cfg.deckBBassCurve, MixPalette.BassGoldB, showHandles = true)
            val cx = x0 + cfg.bassSwapCrossoverPoint.coerceIn(0.05f, 0.95f) * spanW
            drawLine(
                color = MixPalette.BassOrangeA.copy(alpha = 0.55f),
                start = Offset(cx, 0f),
                end = Offset(cx, canvasH),
                strokeWidth = 1.5.dp.toPx(),
            )
            drawCircle(
                color = MixPalette.BassOrangeA,
                radius = 5.5.dp.toPx(),
                center = Offset(cx, canvasH * 0.5f),
            )
        }
        EditorCurveTab.FILTER -> {
            val midY = canvasH * 0.5f
            drawLine(
                color = MixPalette.HairlineBorder.copy(alpha = 0.7f),
                start = Offset(x0, midY),
                end = Offset(x1, midY),
                strokeWidth = 1.dp.toPx(),
            )
            drawPointsCurve(cfg.deckAFilterCurve, MixPalette.FilterPurpleA, showHandles = true)
            drawPointsCurve(cfg.deckBFilterCurve, MixPalette.FilterPinkB, showHandles = true)
        }
    }
}

internal fun sampleTrackEnvelope(
    bars64: FloatArray,
    trackTimeMs: Long,
    durationMs: Long,
    isOutro: Boolean,
): Float {
    if (bars64.isEmpty()) return 0.45f
    val regionSpanMs = 40_000.0f
    val normPos = if (isOutro) {
        val fromEndMs = (durationMs - trackTimeMs).coerceAtLeast(0L).toFloat()
        (1.0f - (fromEndMs / regionSpanMs)).coerceIn(0.0f, 1.0f)
    } else {
        (trackTimeMs.coerceAtLeast(0L).toFloat() / regionSpanMs).coerceIn(0.0f, 1.0f)
    }
    val fIdx = normPos * (bars64.size - 1).toFloat()
    val i0 = fIdx.toInt().coerceIn(0, bars64.lastIndex)
    val i1 = min(bars64.lastIndex, i0 + 1)
    val frac = fIdx - i0.toFloat()
    return (bars64[i0] * (1.0f - frac) + bars64[i1] * frac).coerceIn(0.08f, 0.98f)
}

internal fun snapNearBeat(rawMs: Long, grid: BeatGridResult, durationMs: Long, fromEnd: Boolean): Long {
    val safeBpm = grid.bpm.coerceIn(BeatGridResult.MIN_BPM, BeatGridResult.MAX_BPM)
    val beatMs = 60_000.0 / safeBpm.toDouble()
    val trackPosMs = if (fromEnd) (durationMs - rawMs).coerceAtLeast(0L) else rawMs
    val nearestBeatIdx = ((trackPosMs - grid.firstDownbeatMs).toDouble() / beatMs).roundToLong()
    val snappedPos = (grid.firstDownbeatMs + nearestBeatIdx * beatMs).roundToLong().coerceAtLeast(0L)
    return if (abs(snappedPos - trackPosMs) <= 85L) {
        if (fromEnd) (durationMs - snappedPos).coerceAtLeast(TrackTransitionConfig.MIN_OVERLAP_MS) else snappedPos
    } else {
        rawMs
    }
}

/**
 * Strictly hit-tests ONLY the active tab's curve nodes:
 * - [EditorCurveTab.FULL_PREVIEW]: returns `null` (read-only curves, zero node handles).
 * - [EditorCurveTab.BASS]: hit-tests `deckABassCurve` (`0`), `deckBBassCurve` (`1`), and crossover (`2 to 0`).
 * - [EditorCurveTab.VOLUME] / [EditorCurveTab.FILTER]: hit-tests ONLY that tab's Deck A / Deck B curves.
 */
internal fun hitTestCurveHandle(
    pos: Offset,
    x0: Float,
    x1: Float,
    canvasH: Float,
    cfg: TrackTransitionConfig,
    tab: EditorCurveTab,
    hitRadiusPx: Float,
): Pair<Int, Int>? {
    if (tab == EditorCurveTab.FULL_PREVIEW) return null
    if (pos.x < x0 - hitRadiusPx || pos.x > x1 + hitRadiusPx) return null
    val spanW = (x1 - x0).coerceAtLeast(1f)

    val (curveA, curveB) = when (tab) {
        EditorCurveTab.VOLUME -> cfg.deckAVolumeCurve to cfg.deckBVolumeCurve
        EditorCurveTab.BASS -> cfg.deckABassCurve to cfg.deckBBassCurve
        EditorCurveTab.FILTER -> cfg.deckAFilterCurve to cfg.deckBFilterCurve
        EditorCurveTab.FULL_PREVIEW -> return null
    }
    var bestDeck = -1
    var bestIdx = -1
    var bestDist = hitRadiusPx
    curveA.forEachIndexed { idx, pt ->
        val d = hypot(pos.x - (x0 + pt.t * spanW), pos.y - (1f - pt.value) * canvasH)
        if (d <= bestDist) { bestDist = d; bestDeck = 0; bestIdx = idx }
    }
    curveB.forEachIndexed { idx, pt ->
        val d = hypot(pos.x - (x0 + pt.t * spanW), pos.y - (1f - pt.value) * canvasH)
        if (d <= bestDist) { bestDist = d; bestDeck = 1; bestIdx = idx }
    }
    if (bestDeck >= 0) return bestDeck to bestIdx

    if (tab == EditorCurveTab.BASS) {
        val cx = x0 + cfg.bassSwapCrossoverPoint * spanW
        if (abs(pos.x - cx) <= hitRadiusPx && abs(pos.y - canvasH * 0.5f) <= hitRadiusPx * 1.4f) {
            return 2 to 0
        }
    }
    return null
}

internal fun dragCurveHandle(
    cfg: TrackTransitionConfig,
    tab: EditorCurveTab,
    deck: Int,
    idx: Int,
    u: Float,
    v: Float,
): TrackTransitionConfig {
    if (tab == EditorCurveTab.FULL_PREVIEW) return cfg
    if (tab == EditorCurveTab.BASS && deck == 2) {
        return TransitionPresets.withBassSwapCrossover(cfg, u)
    }
    fun mutate(list: List<AutomationPoint>): List<AutomationPoint> {
        if (idx !in list.indices) return list
        val m = list.toMutableList()
        val pinnedT = when (idx) {
            0 -> 0.0f
            m.lastIndex -> 1.0f
            else -> u.coerceIn(m[idx - 1].t + 0.02f, m[idx + 1].t - 0.02f)
        }
        m[idx] = AutomationPoint(pinnedT, v.coerceIn(0.0f, 1.0f))
        return m
    }
    return when (tab) {
        EditorCurveTab.VOLUME -> if (deck == 0) {
            cfg.copy(transitionStyle = TransitionStyle.CUSTOM, deckAVolumeCurve = mutate(cfg.deckAVolumeCurve), customEdited = true)
        } else {
            cfg.copy(transitionStyle = TransitionStyle.CUSTOM, deckBVolumeCurve = mutate(cfg.deckBVolumeCurve), customEdited = true)
        }
        EditorCurveTab.BASS -> if (deck == 0) {
            cfg.copy(transitionStyle = TransitionStyle.CUSTOM, deckABassCurve = mutate(cfg.deckABassCurve), customEdited = true)
        } else {
            cfg.copy(transitionStyle = TransitionStyle.CUSTOM, deckBBassCurve = mutate(cfg.deckBBassCurve), customEdited = true)
        }
        EditorCurveTab.FILTER -> if (deck == 0) {
            cfg.copy(transitionStyle = TransitionStyle.CUSTOM, deckAFilterCurve = mutate(cfg.deckAFilterCurve), customEdited = true)
        } else {
            cfg.copy(transitionStyle = TransitionStyle.CUSTOM, deckBFilterCurve = mutate(cfg.deckBFilterCurve), customEdited = true)
        }
        EditorCurveTab.FULL_PREVIEW -> cfg
    }
}

internal fun insertCurveControlPoint(
    cfg: TrackTransitionConfig,
    tab: EditorCurveTab,
    isTopDeck: Boolean,
    u: Float,
    v: Float,
): TrackTransitionConfig {
    fun addPt(list: List<AutomationPoint>): List<AutomationPoint> {
        if (list.size >= 8) return list
        return (list + AutomationPoint(u, v)).sortedBy { it.t }
    }
    return when (tab) {
        EditorCurveTab.VOLUME -> if (isTopDeck) {
            cfg.copy(transitionStyle = TransitionStyle.CUSTOM, deckAVolumeCurve = addPt(cfg.deckAVolumeCurve), customEdited = true)
        } else {
            cfg.copy(transitionStyle = TransitionStyle.CUSTOM, deckBVolumeCurve = addPt(cfg.deckBVolumeCurve), customEdited = true)
        }
        EditorCurveTab.BASS -> if (isTopDeck) {
            cfg.copy(transitionStyle = TransitionStyle.CUSTOM, deckABassCurve = addPt(cfg.deckABassCurve), customEdited = true)
        } else {
            cfg.copy(transitionStyle = TransitionStyle.CUSTOM, deckBBassCurve = addPt(cfg.deckBBassCurve), customEdited = true)
        }
        EditorCurveTab.FILTER -> if (isTopDeck) {
            cfg.copy(transitionStyle = TransitionStyle.CUSTOM, deckAFilterCurve = addPt(cfg.deckAFilterCurve), customEdited = true)
        } else {
            cfg.copy(transitionStyle = TransitionStyle.CUSTOM, deckBFilterCurve = addPt(cfg.deckBFilterCurve), customEdited = true)
        }
        EditorCurveTab.FULL_PREVIEW -> cfg
    }
}

internal fun formatSignedSeconds(seconds: Float): String {
    val sign = if (seconds < 0f) "-" else "+"
    val totalSec = abs(seconds).roundToInt()
    val mins = totalSec / 60
    val secs = totalSec % 60
    return String.format(Locale.US, "%s%d:%02d", sign, mins, secs)
}
