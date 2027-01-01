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

enum class EditorCurveTab {
    VOLUME,
    BASS,
    FILTER,
    STEMS,
}

internal fun DrawScope.drawActiveTabCurves(
    cfg: TrackTransitionConfig,
    tab: EditorCurveTab,
    x0: Float,
    x1: Float,
    canvasH: Float,
) {
    val spanW = (x1 - x0).coerceAtLeast(1f)
    fun drawPointsCurve(points: List<AutomationPoint>, color: Color, showHandles: Boolean) {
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
            style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        if (showHandles) {
            for (pt in points) {
                val px = x0 + pt.t.coerceIn(0f, 1f) * spanW
                val py = (1.0f - pt.value.coerceIn(0f, 1f)) * canvasH
                drawCircle(color = MixPalette.CanvasBg, radius = 5.5.dp.toPx(), center = Offset(px, py))
                drawCircle(color = color, radius = 4.dp.toPx(), center = Offset(px, py))
            }
        }
    }

    when (tab) {
        EditorCurveTab.VOLUME -> {
            drawPointsCurve(cfg.deckAVolumeCurve, MixPalette.DeckAGreen, showHandles = true)
            drawPointsCurve(cfg.deckBVolumeCurve, MixPalette.DeckBCyan, showHandles = true)
        }
        EditorCurveTab.BASS -> {
            drawPointsCurve(cfg.deckABassCurve, MixPalette.DeckAGreen.copy(alpha = 0.85f), showHandles = false)
            drawPointsCurve(cfg.deckBBassCurve, MixPalette.DeckBCyan.copy(alpha = 0.85f), showHandles = false)
            val cx = x0 + cfg.bassSwapCrossoverPoint.coerceIn(0.05f, 0.95f) * spanW
            drawLine(
                color = MixPalette.BassSwapCoral,
                start = Offset(cx, 0f),
                end = Offset(cx, canvasH),
                strokeWidth = 2.dp.toPx(),
            )
            drawCircle(
                color = MixPalette.BassSwapCoral,
                radius = 6.dp.toPx(),
                center = Offset(cx, canvasH * 0.5f),
            )
        }
        EditorCurveTab.FILTER -> {
            drawPointsCurve(cfg.deckAFilterCurve, MixPalette.FilterAmber, showHandles = true)
            drawPointsCurve(cfg.deckBFilterCurve, MixPalette.DeckBCyan, showHandles = true)
        }
        EditorCurveTab.STEMS -> {
            drawPointsCurve(cfg.deckAMidHighCurve, MixPalette.DeckAGreen.copy(alpha = 0.75f), showHandles = false)
            drawPointsCurve(cfg.deckBMidHighCurve, MixPalette.DeckBCyan.copy(alpha = 0.75f), showHandles = false)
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

internal fun hitTestCurveHandle(
    pos: Offset,
    x0: Float,
    x1: Float,
    canvasH: Float,
    cfg: TrackTransitionConfig,
    tab: EditorCurveTab,
    hitRadiusPx: Float,
): Pair<Int, Int>? {
    if (pos.x < x0 - hitRadiusPx || pos.x > x1 + hitRadiusPx) return null
    val spanW = (x1 - x0).coerceAtLeast(1f)
    if (tab == EditorCurveTab.BASS) {
        val cx = x0 + cfg.bassSwapCrossoverPoint * spanW
        if (abs(pos.x - cx) <= hitRadiusPx) return 0 to 0
        return null
    }
    val (curveA, curveB) = when (tab) {
        EditorCurveTab.VOLUME -> cfg.deckAVolumeCurve to cfg.deckBVolumeCurve
        EditorCurveTab.FILTER -> cfg.deckAFilterCurve to cfg.deckBFilterCurve
        else -> return null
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
    return if (bestDeck >= 0) bestDeck to bestIdx else null
}

internal fun dragCurveHandle(
    cfg: TrackTransitionConfig,
    tab: EditorCurveTab,
    deck: Int,
    idx: Int,
    u: Float,
    v: Float,
): TrackTransitionConfig {
    if (tab == EditorCurveTab.BASS) {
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
        EditorCurveTab.FILTER -> if (deck == 0) {
            cfg.copy(transitionStyle = TransitionStyle.CUSTOM, deckAFilterCurve = mutate(cfg.deckAFilterCurve), customEdited = true)
        } else {
            cfg.copy(transitionStyle = TransitionStyle.CUSTOM, deckBFilterCurve = mutate(cfg.deckBFilterCurve), customEdited = true)
        }
        else -> cfg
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
        EditorCurveTab.FILTER -> if (isTopDeck) {
            cfg.copy(transitionStyle = TransitionStyle.CUSTOM, deckAFilterCurve = addPt(cfg.deckAFilterCurve), customEdited = true)
        } else {
            cfg.copy(transitionStyle = TransitionStyle.CUSTOM, deckBFilterCurve = addPt(cfg.deckBFilterCurve), customEdited = true)
        }
        else -> cfg
    }
}

internal fun formatSignedSeconds(seconds: Float): String {
    val sign = if (seconds < 0f) "-" else "+"
    val totalSec = abs(seconds).roundToInt()
    val mins = totalSec / 60
    val secs = totalSec % 60
    return String.format(Locale.US, "%s%d:%02d", sign, mins, secs)
}
