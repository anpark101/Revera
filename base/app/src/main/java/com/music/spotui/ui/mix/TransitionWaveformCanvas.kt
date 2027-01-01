/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.mix

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import com.music.spotui.automix.AutomationPoint
import com.music.spotui.automix.BeatGridAnalyzer
import com.music.spotui.automix.BeatGridResult
import com.music.spotui.automix.TrackTransitionConfig
import com.music.spotui.automix.TransitionCurveEvaluator
import com.music.spotui.automix.TransitionPresets
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToLong

enum class EditorCurveTab {
    VOLUME,
    BASS,
    FILTER,
    STEMS,
}

/**
 * Interactive dual-track RMS waveform & beat-grid canvas (`64` rounded amplitude bars per deck,
 * downbeat/beat grid ticks, draggable Deck A/B cue handles, and live playhead).
 */
@Composable
fun DualWaveformOverlapCanvas(
    config: TrackTransitionConfig,
    gridA: BeatGridResult,
    gridB: BeatGridResult,
    durationAMs: Long,
    durationBMs: Long,
    playheadProgress: Float?,
    onCuePointsChanged: (newCueOutMs: Long, newCueInMs: Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestConfig by rememberUpdatedState(config)
    val latestOnCueChanged by rememberUpdatedState(onCuePointsChanged)
    var dragLane by remember { mutableIntStateOf(0) } // 0 = top (Deck A cueOut), 1 = bottom (Deck B cueIn)

    val cueOutStartMs = (durationAMs - config.deckACueOutMs).coerceAtLeast(0L)
    val cueOutEndMs = (cueOutStartMs + config.overlapDurationMs).coerceAtMost(durationAMs)
    val beatsA = remember(gridA, cueOutStartMs, cueOutEndMs) {
        gridA.beatsInWindow(cueOutStartMs, cueOutEndMs)
    }
    val beatsB = remember(gridB, config.deckBCueInMs, config.overlapDurationMs) {
        gridB.beatsInWindow(config.deckBCueInMs, config.deckBCueInMs + config.overlapDurationMs)
    }

    val cardShape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(MixPalette.ElevatedSurface)
            .border(1.dp, MixPalette.HairlineBorder, cardShape)
            .padding(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(R.drawable.ic_mix_drag_handle),
                    contentDescription = null,
                    tint = MixPalette.DeckAGreen,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = String.format(Locale.US, "Deck A Cue -%.1fs", config.deckACueOutMs / 1000.0f),
                    color = MixPalette.DeckAGreen,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = String.format(Locale.US, "Deck B Cue +%.1fs", config.deckBCueInMs / 1000.0f),
                    color = MixPalette.DeckBCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                    painter = painterResource(R.drawable.ic_mix_drag_handle),
                    contentDescription = null,
                    tint = MixPalette.DeckBCyan,
                    modifier = Modifier.size(14.dp),
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(116.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MixPalette.CanvasBg)
                .border(1.dp, MixPalette.HairlineBorder, RoundedCornerShape(10.dp))
                .pointerInput(durationAMs, durationBMs, gridA.bpm, gridB.bpm) {
                    detectDragGestures(
                        onDragStart = { startOffset ->
                            dragLane = if (startOffset.y < size.height * 0.5f) 0 else 1
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val cfg = latestConfig
                            val msPerPixel = (cfg.overlapDurationMs.toFloat() / size.width.coerceAtLeast(1).toFloat())
                            val deltaMs = (-dragAmount.x * msPerPixel).roundToLong()
                            if (dragLane == 0) {
                                val rawCueOut = (cfg.deckACueOutMs + deltaMs).coerceIn(
                                    cfg.overlapDurationMs,
                                    (durationAMs - 1_000L).coerceAtLeast(cfg.overlapDurationMs),
                                )
                                latestOnCueChanged(rawCueOut, cfg.deckBCueInMs)
                            } else {
                                val rawCueIn = (cfg.deckBCueInMs + deltaMs).coerceIn(
                                    0L,
                                    max(0L, durationBMs - cfg.overlapDurationMs - 1_000L),
                                )
                                val snappedCueIn = BeatGridAnalyzer.alignCueInToDownbeat(
                                    requestedCueInMs = rawCueIn,
                                    trackADurationMs = durationAMs,
                                    deckACueOutMs = cfg.deckACueOutMs,
                                    gridA = gridA,
                                    gridB = gridB,
                                )
                                latestOnCueChanged(cfg.deckACueOutMs, snappedCueIn)
                            }
                        },
                    )
                },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val midY = h * 0.5f

                // Center horizontal deck divider
                drawLine(
                    color = MixPalette.HairlineBorder,
                    start = Offset(0f, midY),
                    end = Offset(w, midY),
                    strokeWidth = 1.dp.toPx(),
                )

                // Beat-grid vertical tick lines for Deck A (top half) and Deck B (bottom half)
                for (bm in beatsA) {
                    val x = bm.normalizedPosition * w
                    drawLine(
                        color = if (bm.isDownbeat) MixPalette.DownbeatGrid else MixPalette.HairlineBorder.copy(alpha = 0.65f),
                        start = Offset(x, 0f),
                        end = Offset(x, midY),
                        strokeWidth = if (bm.isDownbeat) 1.4.dp.toPx() else 0.8.dp.toPx(),
                    )
                }
                for (bm in beatsB) {
                    val x = bm.normalizedPosition * w
                    drawLine(
                        color = if (bm.isDownbeat) MixPalette.DownbeatGrid else MixPalette.HairlineBorder.copy(alpha = 0.65f),
                        start = Offset(x, midY),
                        end = Offset(x, h),
                        strokeWidth = if (bm.isDownbeat) 1.4.dp.toPx() else 0.8.dp.toPx(),
                    )
                }

                // 64 rounded RMS bars for Deck A (top lane) & Deck B (bottom lane)
                val barsA = gridA.outroWaveform64
                val barsB = gridB.introWaveform64
                val barCount = BeatGridResult.WAVEFORM_BARS
                val slotW = w / barCount.toFloat()
                val barW = (slotW * 0.62f).coerceAtLeast(1.8.dp.toPx())
                val corner = CornerRadius(barW * 0.5f, barW * 0.5f)
                val laneMaxH = (midY - 8.dp.toPx()).coerceAtLeast(8f)

                for (i in 0 until barCount) {
                    val u = (i + 0.5f) / barCount.toFloat()
                    val volA = TransitionCurveEvaluator.evaluate(config.deckAVolumeCurve, u, 1.0f)
                    val volB = TransitionCurveEvaluator.evaluate(config.deckBVolumeCurve, u, 1.0f)
                    val xLeft = i * slotW + (slotW - barW) * 0.5f

                    val ampA = barsA.getOrElse(i) { 0.4f }.coerceIn(0.06f, 1.0f)
                    val barHA = (ampA * laneMaxH).coerceAtLeast(3.dp.toPx())
                    val alphaA = (0.28f + 0.72f * volA).coerceIn(0.22f, 1.0f)
                    drawRoundRect(
                        color = MixPalette.DeckAGreen.copy(alpha = alphaA),
                        topLeft = Offset(xLeft, midY - barHA - 2.dp.toPx()),
                        size = Size(barW, barHA),
                        cornerRadius = corner,
                    )

                    val ampB = barsB.getOrElse(i) { 0.4f }.coerceIn(0.06f, 1.0f)
                    val barHB = (ampB * laneMaxH).coerceAtLeast(3.dp.toPx())
                    val alphaB = (0.28f + 0.72f * volB).coerceIn(0.22f, 1.0f)
                    drawRoundRect(
                        color = MixPalette.DeckBCyan.copy(alpha = alphaB),
                        topLeft = Offset(xLeft, midY + 2.dp.toPx()),
                        size = Size(barW, barHB),
                        cornerRadius = corner,
                    )
                }

                // Bass-swap crossover vertical marker
                val swapX = config.bassSwapCrossoverPoint.coerceIn(0.0f, 1.0f) * w
                drawLine(
                    color = MixPalette.FilterAmber.copy(alpha = 0.65f),
                    start = Offset(swapX, 0f),
                    end = Offset(swapX, h),
                    strokeWidth = 1.2.dp.toPx(),
                )

                // Live animated preview / playback playhead
                if (playheadProgress != null) {
                    val clampedP = playheadProgress.coerceIn(0.0f, 1.0f)
                    val px = clampedP * w
                    drawLine(
                        color = MixPalette.TextPrimary,
                        start = Offset(px, 0f),
                        end = Offset(px, h),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawCircle(
                        color = MixPalette.TextPrimary,
                        radius = 4.dp.toPx(),
                        center = Offset(px, midY),
                    )
                }
            }
        }
    }
}

/**
 * Interactive DJ Automation Curve Canvas for `Volume`, `Bass`, and `Filter` tabs.
 * Supports dragging multi-point curve nodes directly on the canvas or dragging the Bass-Swap crossover line.
 */
@Composable
fun InteractiveAutomationCurveCanvas(
    tab: EditorCurveTab,
    config: TrackTransitionConfig,
    onConfigEdited: (TrackTransitionConfig) -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestConfig by rememberUpdatedState(config)
    val latestCallback by rememberUpdatedState(onConfigEdited)
    var draggingDeck by remember { mutableStateOf(true) } // true = Deck A, false = Deck B
    var draggingPointIdx by remember { mutableIntStateOf(-1) }

    val pointsA = when (tab) {
        EditorCurveTab.VOLUME -> config.deckAVolumeCurve
        EditorCurveTab.BASS -> config.deckABassCurve
        EditorCurveTab.FILTER -> config.deckAFilterCurve
        EditorCurveTab.STEMS -> emptyList()
    }
    val pointsB = when (tab) {
        EditorCurveTab.VOLUME -> config.deckBVolumeCurve
        EditorCurveTab.BASS -> config.deckBBassCurve
        EditorCurveTab.FILTER -> config.deckBFilterCurve
        EditorCurveTab.STEMS -> emptyList()
    }

    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(152.dp)
            .clip(shape)
            .background(MixPalette.ElevatedSurface)
            .border(1.dp, MixPalette.HairlineBorder, shape)
            .padding(12.dp)
            .pointerInput(tab) {
                if (tab == EditorCurveTab.BASS) {
                    detectTapGestures { tap ->
                        val normX = (tap.x / size.width.coerceAtLeast(1).toFloat()).coerceIn(0.08f, 0.92f)
                        latestCallback(TransitionPresets.withBassSwapCrossover(latestConfig, normX))
                    }
                }
            }
            .pointerInput(tab, pointsA.size, pointsB.size) {
                detectDragGestures(
                    onDragStart = { start ->
                        val w = size.width.coerceAtLeast(1).toFloat()
                        val h = size.height.coerceAtLeast(1).toFloat()
                        if (tab == EditorCurveTab.BASS) {
                            draggingPointIdx = 0
                            return@detectDragGestures
                        }
                        val curA = currentPointsFor(latestConfig, tab, isDeckA = true)
                        val curB = currentPointsFor(latestConfig, tab, isDeckA = false)
                        var bestDist = Float.MAX_VALUE
                        var bestIsA = true
                        var bestIdx = -1
                        curA.forEachIndexed { idx, pt ->
                            val dx = pt.t * w - start.x
                            val dy = (1.0f - pt.value) * h - start.y
                            val d2 = dx * dx + dy * dy
                            if (d2 < bestDist) { bestDist = d2; bestIsA = true; bestIdx = idx }
                        }
                        curB.forEachIndexed { idx, pt ->
                            val dx = pt.t * w - start.x
                            val dy = (1.0f - pt.value) * h - start.y
                            val d2 = dx * dx + dy * dy
                            if (d2 < bestDist) { bestDist = d2; bestIsA = false; bestIdx = idx }
                        }
                        draggingDeck = bestIsA
                        draggingPointIdx = bestIdx
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val w = size.width.coerceAtLeast(1).toFloat()
                        val h = size.height.coerceAtLeast(1).toFloat()
                        val normX = (change.position.x / w).coerceIn(0.0f, 1.0f)
                        val normY = (1.0f - change.position.y / h).coerceIn(0.0f, 1.0f)
                        val cfg = latestConfig
                        if (tab == EditorCurveTab.BASS) {
                            latestCallback(TransitionPresets.withBassSwapCrossover(cfg, normX))
                        } else if (draggingPointIdx >= 0) {
                            val src = currentPointsFor(cfg, tab, draggingDeck).toMutableList()
                            if (draggingPointIdx in src.indices) {
                                val fixedT = when (draggingPointIdx) {
                                    0 -> 0.0f
                                    src.lastIndex -> 1.0f
                                    else -> normX.coerceIn(
                                        src[draggingPointIdx - 1].t + 0.02f,
                                        src[draggingPointIdx + 1].t - 0.02f,
                                    )
                                }
                                src[draggingPointIdx] = AutomationPoint(fixedT, normY)
                                latestCallback(replacePointsFor(cfg, tab, draggingDeck, src))
                            }
                        }
                    },
                )
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // Subtle 25% / 50% / 75% grid lines
            for (step in 1..3) {
                val gx = w * (step * 0.25f)
                val gy = h * (step * 0.25f)
                drawLine(MixPalette.HairlineBorder.copy(alpha = 0.5f), Offset(gx, 0f), Offset(gx, h), 0.8.dp.toPx())
                drawLine(
                    color = if (tab == EditorCurveTab.FILTER && step == 2) MixPalette.FilterAmber.copy(alpha = 0.55f)
                    else MixPalette.HairlineBorder.copy(alpha = 0.5f),
                    start = Offset(0f, gy),
                    end = Offset(w, gy),
                    strokeWidth = if (tab == EditorCurveTab.FILTER && step == 2) 1.2.dp.toPx() else 0.8.dp.toPx(),
                )
            }

            drawAutomationCurveWithNodes(pointsA, MixPalette.DeckAGreen, w, h)
            drawAutomationCurveWithNodes(pointsB, MixPalette.DeckBCyan, w, h)

            if (tab == EditorCurveTab.BASS) {
                val cx = config.bassSwapCrossoverPoint.coerceIn(0.0f, 1.0f) * w
                drawLine(
                    color = MixPalette.FilterAmber,
                    start = Offset(cx, 0f),
                    end = Offset(cx, h),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                drawCircle(
                    color = MixPalette.FilterAmber,
                    radius = 6.dp.toPx(),
                    center = Offset(cx, h * 0.5f),
                )
                drawCircle(
                    color = MixPalette.CanvasBg,
                    radius = 2.5.dp.toPx(),
                    center = Offset(cx, h * 0.5f),
                )
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawAutomationCurveWithNodes(
    points: List<AutomationPoint>,
    color: Color,
    w: Float,
    h: Float,
) {
    if (points.isEmpty()) return
    val strokePath = Path()
    val fillPath = Path()
    points.forEachIndexed { idx, pt ->
        val px = pt.t.coerceIn(0.0f, 1.0f) * w
        val py = (1.0f - pt.value.coerceIn(0.0f, 1.0f)) * h
        if (idx == 0) {
            strokePath.moveTo(px, py)
            fillPath.moveTo(px, h)
            fillPath.lineTo(px, py)
        } else {
            strokePath.lineTo(px, py)
            fillPath.lineTo(px, py)
        }
    }
    val lastX = points.last().t.coerceIn(0.0f, 1.0f) * w
    fillPath.lineTo(lastX, h)
    fillPath.close()

    drawPath(path = fillPath, color = color.copy(alpha = 0.12f))
    drawPath(
        path = strokePath,
        color = color,
        style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
    )

    for (pt in points) {
        val px = pt.t.coerceIn(0.0f, 1.0f) * w
        val py = (1.0f - pt.value.coerceIn(0.0f, 1.0f)) * h
        drawCircle(color = color, radius = 4.6.dp.toPx(), center = Offset(px, py))
        drawCircle(color = MixPalette.CanvasBg, radius = 2.0.dp.toPx(), center = Offset(px, py))
    }
}

private fun currentPointsFor(
    cfg: TrackTransitionConfig,
    tab: EditorCurveTab,
    isDeckA: Boolean,
): List<AutomationPoint> = when (tab) {
    EditorCurveTab.VOLUME -> if (isDeckA) cfg.deckAVolumeCurve else cfg.deckBVolumeCurve
    EditorCurveTab.BASS -> if (isDeckA) cfg.deckABassCurve else cfg.deckBBassCurve
    EditorCurveTab.FILTER -> if (isDeckA) cfg.deckAFilterCurve else cfg.deckBFilterCurve
    EditorCurveTab.STEMS -> emptyList()
}

private fun replacePointsFor(
    cfg: TrackTransitionConfig,
    tab: EditorCurveTab,
    isDeckA: Boolean,
    updated: List<AutomationPoint>,
): TrackTransitionConfig = when (tab) {
    EditorCurveTab.VOLUME -> if (isDeckA) cfg.copy(deckAVolumeCurve = updated, customEdited = true)
    else cfg.copy(deckBVolumeCurve = updated, customEdited = true)
    EditorCurveTab.BASS -> if (isDeckA) cfg.copy(deckABassCurve = updated, customEdited = true)
    else cfg.copy(deckBBassCurve = updated, customEdited = true)
    EditorCurveTab.FILTER -> if (isDeckA) cfg.copy(deckAFilterCurve = updated, customEdited = true)
    else cfg.copy(deckBFilterCurve = updated, customEdited = true)
    EditorCurveTab.STEMS -> cfg
}
