/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.mix

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.bumptech.glide.integration.compose.placeholder
import com.music.spotui.automix.BassSwapTransitionEngine
import com.music.spotui.automix.BeatGridResult
import com.music.spotui.automix.TrackTransitionConfig
import com.music.spotui.automix.TransitionCurveEvaluator
import com.music.spotui.data.entity.SongsModel
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
fun DualWaveformOverlapCard(
    fromSong: SongsModel,
    toSong: SongsModel,
    config: TrackTransitionConfig,
    gridA: BeatGridResult,
    gridB: BeatGridResult,
    durationAMs: Long,
    durationBMs: Long,
    selectedTab: EditorCurveTab,
    isPreviewPlaying: Boolean,
    isLivePlaybackActive: Boolean,
    playheadSecProvider: () -> Float?,
    onTogglePreview: () -> Unit,
    onCuePointsChanged: (newCueOutMs: Long, newCueInMs: Long) -> Unit,
    onConfigCurveUpdated: (TrackTransitionConfig) -> Unit,
    onInteractionActiveChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val latestConfig by rememberUpdatedState(config)
    val latestTab by rememberUpdatedState(selectedTab)
    val latestOnCueChanged by rememberUpdatedState(onCuePointsChanged)
    val latestOnCurveUpdated by rememberUpdatedState(onConfigCurveUpdated)
    val latestOnInteract by rememberUpdatedState(onInteractionActiveChanged)

    var zoomFactor by remember { mutableFloatStateOf(1.0f) }
    var gestureMode by remember { mutableIntStateOf(0) }
    var activeCurveDeck by remember { mutableIntStateOf(0) }
    var activePointIdx by remember { mutableIntStateOf(-1) }

    val drawFrameTick = remember { mutableLongStateOf(0L) }
    LaunchedEffect(isPreviewPlaying, isLivePlaybackActive) {
        if (!isPreviewPlaying && !isLivePlaybackActive) return@LaunchedEffect
        while (true) {
            withFrameNanos { nanos -> drawFrameTick.longValue = nanos }
        }
    }

    val overlapSec = (config.overlapDurationMs.coerceAtLeast(1_000L) / 1_000.0f)
    val padSec = max(4.0f, overlapSec * 0.28f) / zoomFactor.coerceIn(1.0f, 2.5f)
    val totalTimelineSec = overlapSec + 2.0f * padSec
    val padMs = (padSec * 1_000.0f).roundToLong()

    val triggerAMs = (durationAMs - config.deckACueOutMs).coerceAtLeast(0L)
    val winStartAMs = (triggerAMs - padMs).coerceAtLeast(0L)
    val winEndAMs = (triggerAMs + config.overlapDurationMs + padMs).coerceAtMost(durationAMs)
    val winStartBMs = (config.deckBCueInMs - padMs).coerceAtLeast(0L)
    val winEndBMs = (config.deckBCueInMs + config.overlapDurationMs + padMs).coerceAtMost(durationBMs)

    val beatsA = remember(gridA, winStartAMs, winEndAMs) { gridA.beatsInWindow(winStartAMs, winEndAMs) }
    val beatsB = remember(gridB, winStartBMs, winEndBMs) { gridB.beatsInWindow(winStartBMs, winEndBMs) }

    val cardShape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(MixPalette.ElevatedSurface)
            .border(1.dp, MixPalette.HairlineBorder, cardShape)
            .padding(12.dp),
    ) {
        SongPairOverviewBar(
            durationAMs = durationAMs,
            durationBMs = durationBMs,
            triggerAMs = triggerAMs,
            cueInBMs = config.deckBCueInMs,
            overlapMs = config.overlapDurationMs,
            zoomFactor = zoomFactor,
            onCycleZoom = {
                zoomFactor = when {
                    zoomFactor < 1.3f -> 1.6f
                    zoomFactor < 2.1f -> 2.2f
                    else -> 1.0f
                }
            },
        )
        Spacer(Modifier.height(10.dp))
        EditorDeckSongRow(
            song = fromSong,
            bpm = gridA.bpm,
            camelotKey = gridA.camelotKey,
            cueText = formatSignedSeconds(-(config.deckACueOutMs / 1_000.0f)),
            accent = MixPalette.DeckAGreen,
        )
        Spacer(Modifier.height(8.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(216.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MixPalette.CanvasBg)
                .border(1.dp, MixPalette.HairlineBorder, RoundedCornerShape(12.dp))
                .pointerInput(durationAMs, durationBMs, gridA.bpm, gridB.bpm, zoomFactor) {
                    detectTapGestures(
                        onDoubleTap = { offset ->
                            if (latestTab == EditorCurveTab.FULL_PREVIEW) return@detectTapGestures
                            val cfg = latestConfig
                            val ovSec = cfg.overlapDurationMs / 1_000.0f
                            val pSec = max(4.0f, ovSec * 0.28f) / zoomFactor
                            val totSec = ovSec + 2.0f * pSec
                            val x0 = (pSec / totSec) * size.width
                            val x1 = ((pSec + ovSec) / totSec) * size.width
                            if (offset.x in x0..x1) {
                                val u = ((offset.x - x0) / (x1 - x0).coerceAtLeast(1f)).coerceIn(0.05f, 0.95f)
                                val v = (1.0f - (offset.y / size.height.coerceAtLeast(1).toFloat())).coerceIn(0.0f, 1.0f)
                                latestOnCurveUpdated(insertCurveControlPoint(cfg, latestTab, offset.y < size.height * 0.5f, u, v))
                            }
                        },
                    )
                }
                .pointerInput(durationAMs, durationBMs, gridA.bpm, gridB.bpm, zoomFactor) {
                    detectDragGestures(
                        onDragStart = { startOffset ->
                            latestOnInteract(true)
                            val cfg = latestConfig
                            val w = size.width.coerceAtLeast(1).toFloat()
                            val h = size.height.coerceAtLeast(1).toFloat()
                            val ovSec = cfg.overlapDurationMs / 1_000.0f
                            val pSec = max(4.0f, ovSec * 0.28f) / zoomFactor
                            val totSec = ovSec + 2.0f * pSec
                            val x0 = (pSec / totSec) * w
                            val x1 = ((pSec + ovSec) / totSec) * w
                            val hit = hitTestCurveHandle(startOffset, x0, x1, h, cfg, latestTab, 24.dp.toPx())
                            if (hit != null) {
                                gestureMode = 2
                                activeCurveDeck = hit.first
                                activePointIdx = hit.second
                            } else {
                                gestureMode = if (startOffset.y < h * 0.5f) 0 else 1
                            }
                        },
                        onDragEnd = { latestOnInteract(false) },
                        onDragCancel = { latestOnInteract(false) },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val cfg = latestConfig
                            val w = size.width.coerceAtLeast(1).toFloat()
                            val h = size.height.coerceAtLeast(1).toFloat()
                            val ovSec = cfg.overlapDurationMs / 1_000.0f
                            val pSec = max(4.0f, ovSec * 0.28f) / zoomFactor
                            val totSec = ovSec + 2.0f * pSec
                            val x0 = (pSec / totSec) * w
                            val x1 = ((pSec + ovSec) / totSec) * w
                            when (gestureMode) {
                                2 -> {
                                    val u = ((change.position.x - x0) / (x1 - x0).coerceAtLeast(1f)).coerceIn(0.0f, 1.0f)
                                    val v = (1.0f - (change.position.y / h)).coerceIn(0.0f, 1.0f)
                                    val nextCfg = dragCurveHandle(cfg, latestTab, activeCurveDeck, activePointIdx, u, v)
                                    latestOnCurveUpdated(nextCfg)
                                    val isDeckA = activeCurveDeck == 0
                                    when (latestTab) {
                                        EditorCurveTab.VOLUME -> BassSwapTransitionEngine.pushImmediateSliderAudition(isDeckA, volume = v, bassCurveValue = 1f, filterValue = 0.5f)
                                        EditorCurveTab.BASS -> if (activeCurveDeck <= 1) BassSwapTransitionEngine.pushImmediateSliderAudition(isDeckA, volume = null, bassCurveValue = v, filterValue = 0.5f)
                                        EditorCurveTab.FILTER -> BassSwapTransitionEngine.pushImmediateSliderAudition(isDeckA, volume = null, bassCurveValue = 1f, filterValue = v)
                                        EditorCurveTab.FULL_PREVIEW -> Unit
                                    }
                                }
                                0 -> {
                                    val msPerPx = (totSec * 1_000.0f) / w
                                    val deltaMs = (dragAmount.x * msPerPx).roundToLong()
                                    val rawCueOut = (cfg.deckACueOutMs + deltaMs).coerceIn(
                                        cfg.overlapDurationMs,
                                        (durationAMs - 500L).coerceAtLeast(cfg.overlapDurationMs),
                                    )
                                    latestOnCueChanged(snapNearBeat(rawCueOut, gridA, durationAMs, fromEnd = true), cfg.deckBCueInMs)
                                }
                                else -> {
                                    val msPerPx = (totSec * 1_000.0f) / w
                                    val deltaMs = (-dragAmount.x * msPerPx).roundToLong()
                                    val rawCueIn = (cfg.deckBCueInMs + deltaMs).coerceIn(
                                        0L,
                                        max(0L, durationBMs - cfg.overlapDurationMs - 1_000L),
                                    )
                                    latestOnCueChanged(cfg.deckACueOutMs, snapNearBeat(rawCueIn, gridB, durationBMs, fromEnd = false))
                                }
                            }
                        },
                    )
                },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawFrameTick.longValue
                val w = size.width
                val h = size.height
                val midY = h * 0.5f
                val x0 = (padSec / totalTimelineSec) * w
                val x1 = ((padSec + overlapSec) / totalTimelineSec) * w

                drawRect(
                    color = MixPalette.ElevatedSurface.copy(alpha = 0.85f),
                    topLeft = Offset(x0, 0f),
                    size = Size((x1 - x0).coerceAtLeast(2f), h),
                )
                drawLine(color = MixPalette.HairlineBorder, start = Offset(0f, midY), end = Offset(w, midY), strokeWidth = 1.dp.toPx())

                val totalWindowMs = (totalTimelineSec * 1_000.0f).coerceAtLeast(1f)
                val startTimeAMs = triggerAMs - padMs
                for (bm in beatsA) {
                    val x = ((bm.timestampMs - startTimeAMs).toFloat() / totalWindowMs) * w
                    if (x in 0f..w) {
                        drawLine(
                            color = if (bm.isDownbeat) MixPalette.DeckAGreen.copy(alpha = 0.55f) else MixPalette.HairlineBorder.copy(alpha = 0.45f),
                            start = Offset(x, 0f),
                            end = Offset(x, midY),
                            strokeWidth = if (bm.isDownbeat) 1.4.dp.toPx() else 0.75.dp.toPx(),
                        )
                        if (bm.isDownbeat) drawCircle(MixPalette.DeckAGreen, radius = 2.4.dp.toPx(), center = Offset(x, 4.dp.toPx()))
                    }
                }
                val startTimeBMs = config.deckBCueInMs - padMs
                for (bm in beatsB) {
                    val x = ((bm.timestampMs - startTimeBMs).toFloat() / totalWindowMs) * w
                    if (x in 0f..w) {
                        drawLine(
                            color = if (bm.isDownbeat) MixPalette.DeckBCyan.copy(alpha = 0.55f) else MixPalette.HairlineBorder.copy(alpha = 0.45f),
                            start = Offset(x, midY),
                            end = Offset(x, h),
                            strokeWidth = if (bm.isDownbeat) 1.4.dp.toPx() else 0.75.dp.toPx(),
                        )
                        if (bm.isDownbeat) drawCircle(MixPalette.DeckBCyan, radius = 2.4.dp.toPx(), center = Offset(x, h - 4.dp.toPx()))
                    }
                }

                val cols = 96
                val slotW = w / cols.toFloat()
                val barW = (slotW * 0.64f).coerceAtLeast(1.8.dp.toPx())
                val corner = CornerRadius(barW * 0.5f, barW * 0.5f)
                val laneMaxH = (midY - 12.dp.toPx()).coerceAtLeast(8f)

                for (c in 0 until cols) {
                    val normScreen = (c + 0.5f) / cols.toFloat()
                    val tSec = -padSec + normScreen * totalTimelineSec
                    val tMs = (tSec * 1_000.0f).roundToLong()
                    val xLeft = c * slotW + (slotW - barW) * 0.5f

                    val trackATimeMs = triggerAMs + tMs
                    if (trackATimeMs in 0L..durationAMs) {
                        val ampA = sampleTrackEnvelope(gridA.outroWaveform64, trackATimeMs, durationAMs, isOutro = true)
                        val barHA = (ampA * laneMaxH).coerceAtLeast(3.dp.toPx())
                        val alphaA = when {
                            tSec < 0f -> 0.94f
                            tSec <= overlapSec -> (0.28f + 0.72f * TransitionCurveEvaluator.evaluate(config.deckAVolumeCurve, (tSec / overlapSec).coerceIn(0f, 1f), 1.0f)).coerceIn(0.24f, 1.0f)
                            else -> 0.24f
                        }
                        drawRoundRect(MixPalette.DeckAGreen.copy(alpha = alphaA), Offset(xLeft, midY - barHA - 3.dp.toPx()), Size(barW, barHA), corner)
                    }

                    val trackBTimeMs = config.deckBCueInMs + tMs
                    if (trackBTimeMs in 0L..durationBMs) {
                        val ampB = sampleTrackEnvelope(gridB.introWaveform64, trackBTimeMs, durationBMs, isOutro = false)
                        val barHB = (ampB * laneMaxH).coerceAtLeast(3.dp.toPx())
                        val alphaB = when {
                            tSec < 0f -> 0.24f
                            tSec <= overlapSec -> (0.28f + 0.72f * TransitionCurveEvaluator.evaluate(config.deckBVolumeCurve, (tSec / overlapSec).coerceIn(0f, 1f), 1.0f)).coerceIn(0.24f, 1.0f)
                            else -> 0.94f
                        }
                        drawRoundRect(MixPalette.DeckBCyan.copy(alpha = alphaB), Offset(xLeft, midY + 3.dp.toPx()), Size(barW, barHB), corner)
                    }
                }

                drawLine(MixPalette.DeckBCyan.copy(alpha = 0.85f), Offset(x0, 0f), Offset(x0, h), strokeWidth = 1.6.dp.toPx())
                drawLine(MixPalette.DeckAGreen.copy(alpha = 0.85f), Offset(x1, 0f), Offset(x1, h), strokeWidth = 1.6.dp.toPx())
                clipRect(left = x0, top = 0f, right = x1, bottom = h) {
                    drawActiveTabCurves(config, selectedTab, x0, x1, h)
                }

                val playheadSec = playheadSecProvider()
                if (playheadSec != null) {
                    val px = (((playheadSec + padSec) / totalTimelineSec) * w).coerceIn(0f, w)
                    drawLine(MixPalette.TextPrimary, Offset(px, 0f), Offset(px, h), strokeWidth = 2.2.dp.toPx(), cap = StrokeCap.Round)
                    drawCircle(MixPalette.TextPrimary, radius = 4.2.dp.toPx(), center = Offset(px, midY))
                }
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(if (isPreviewPlaying) MixPalette.DeckBCyan else MixPalette.CanvasBg.copy(alpha = 0.88f))
                    .border(1.2.dp, if (isPreviewPlaying) MixPalette.DeckBCyan else MixPalette.TextPrimary.copy(alpha = 0.7f), CircleShape)
                    .clickable(onClick = onTogglePreview),
            ) {
                Icon(
                    painter = painterResource(if (isPreviewPlaying) R.drawable.ic_mix_preview_pause else R.drawable.ic_mix_preview_play),
                    contentDescription = null,
                    tint = if (isPreviewPlaying) Color.Black else MixPalette.TextPrimary,
                    modifier = Modifier.size(18.dp),
                )
            }

            val barPillLabel = remember(config.overlapBars, config.overlapDurationMs) {
                String.format(Locale.US, "%d Bars  %.1fs", config.overlapBars, config.overlapDurationMs / 1_000.0f)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 6.dp)
                    .height(22.dp)
                    .clip(RoundedCornerShape(50))
                    .background(MixPalette.CanvasBg.copy(alpha = 0.90f))
                    .border(1.dp, MixPalette.HairlineBorder, RoundedCornerShape(50))
                    .padding(horizontal = 10.dp),
            ) {
                Text(barPillLabel, color = MixPalette.TextPrimary, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
            }
        }

        Spacer(Modifier.height(8.dp))
        EditorDeckSongRow(
            song = toSong,
            bpm = gridB.bpm,
            camelotKey = gridB.camelotKey,
            cueText = formatSignedSeconds(config.deckBCueInMs / 1_000.0f),
            accent = MixPalette.DeckBCyan,
        )
    }
}

@Composable
private fun SongPairOverviewBar(
    durationAMs: Long,
    durationBMs: Long,
    triggerAMs: Long,
    cueInBMs: Long,
    overlapMs: Long,
    zoomFactor: Float,
    onCycleZoom: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .weight(1f)
                .height(14.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(MixPalette.CanvasBg),
        ) {
            val w = size.width
            val h = size.height
            val halfW = w * 0.5f - 3.dp.toPx()
            val safeDurA = durationAMs.coerceAtLeast(1L).toFloat()
            val safeDurB = durationBMs.coerceAtLeast(1L).toFloat()
            val r = CornerRadius(4.dp.toPx())

            drawRoundRect(MixPalette.DeckAGreen.copy(alpha = 0.18f), Offset(0f, 3.dp.toPx()), Size(halfW, h - 6.dp.toPx()), r)
            val startFracA = (triggerAMs / safeDurA).coerceIn(0f, 0.96f)
            val widthFracA = (overlapMs / safeDurA).coerceIn(0.04f, 1f - startFracA)
            drawRoundRect(MixPalette.DeckAGreen, Offset(startFracA * halfW, 1.5.dp.toPx()), Size((widthFracA * halfW).coerceAtLeast(6.dp.toPx()), h - 3.dp.toPx()), r)

            val bBaseX = w - halfW
            drawRoundRect(MixPalette.DeckBCyan.copy(alpha = 0.18f), Offset(bBaseX, 3.dp.toPx()), Size(halfW, h - 6.dp.toPx()), r)
            val startFracB = (cueInBMs / safeDurB).coerceIn(0f, 0.96f)
            val widthFracB = (overlapMs / safeDurB).coerceIn(0.04f, 1f - startFracB)
            drawRoundRect(MixPalette.DeckBCyan, Offset(bBaseX + startFracB * halfW, 1.5.dp.toPx()), Size((widthFracB * halfW).coerceAtLeast(6.dp.toPx()), h - 3.dp.toPx()), r)
        }
        Spacer(Modifier.width(8.dp))
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .height(22.dp)
                .clip(RoundedCornerShape(50))
                .background(MixPalette.ControlTrack)
                .border(1.dp, MixPalette.HairlineBorder, RoundedCornerShape(50))
                .clickable(onClick = onCycleZoom)
                .padding(horizontal = 8.dp),
        ) {
            Text(String.format(Locale.US, "%.1fx", zoomFactor), color = MixPalette.TextSecondary, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun EditorDeckSongRow(
    song: SongsModel,
    bpm: Float,
    camelotKey: String,
    cueText: String,
    accent: Color,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        GlideImage(
            model = song.coverUri,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            failure = placeholder(R.drawable.placeholder),
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(7.dp))
                .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(7.dp)),
        )
        Spacer(Modifier.width(9.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(song.title, color = MixPalette.TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Text(song.singer, color = MixPalette.TextSecondary, fontSize = 11.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .height(24.dp)
                .clip(RoundedCornerShape(50))
                .background(MixPalette.ControlTrack)
                .padding(horizontal = 8.dp),
        ) {
            Text("${bpm.roundToInt()} BPM", color = MixPalette.TextSecondary, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
            MixCanvasDot()
            Text(camelotKey, color = accent, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            MixCanvasDot()
            Text(cueText, color = MixPalette.TextPrimary, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
        }
    }
}
