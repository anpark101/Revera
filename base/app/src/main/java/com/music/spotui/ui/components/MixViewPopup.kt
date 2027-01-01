/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.myspoti.engine.R
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.music.spotui.automix.MixDeckUi
import com.music.spotui.automix.MixTransitionViewUi
import com.music.spotui.ui.mix.MixCanvasDot
import com.music.spotui.ui.mix.MixPalette
import java.util.Locale

private val PopupShape = RoundedCornerShape(22.dp)
private val LowColor = Color(0xFF2E45E6)
private val MidColor = Color(0xFFE08B35)
private val HighColor = Color(0xFFF1DDC4)

/**
 * BitChord 1:1 Horizontally Overlapping Dual-Deck 3-Band DJ Waveform & Transition Inspector.
 * Deck A (outgoing) occupies `[-pad .. D]` on the top lane (with dimmed tail `> D`);
 * Deck B (incoming) starts at `0` (`x0`) on the bottom lane and continues past `D` (`x1`).
 */
@Composable
fun MixViewDialog(
    view: MixTransitionViewUi,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .widthIn(max = 480.dp)
                .border(1.dp, MixPalette.HairlineBorder, PopupShape),
            shape = PopupShape,
            color = MixPalette.SheetBackground,
            tonalElevation = 12.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(MixPalette.DeckAGreen.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_mix_wave_toggle),
                                contentDescription = null,
                                tint = MixPalette.DeckAGreen,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = view.styleTitle,
                                color = MixPalette.TextPrimary,
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = view.engineLabel,
                                    color = MixPalette.TextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                                MixCanvasDot()
                                Text(
                                    text = String.format(Locale.US, "%.1fs", view.durationSeconds),
                                    color = MixPalette.TextPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                                view.bars?.takeIf { it > 0 }?.let { bars ->
                                    MixCanvasDot()
                                    Text(
                                        text = "$bars Bars",
                                        color = MixPalette.TextSecondary,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                                if (view.activeNow) {
                                    MixCanvasDot()
                                    Text(
                                        text = "LIVE",
                                        color = MixPalette.DeckAGreen,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(MixPalette.ControlTrack)
                            .clickable(onClick = onDismiss),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_mix_close),
                            contentDescription = "Close Mix View",
                            tint = MixPalette.TextPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    text = view.strategyReason,
                    style = MaterialTheme.typography.bodySmall.copy(color = MixPalette.TextSecondary),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                Spacer(Modifier.height(12.dp))
                DeckHeaderRow(roleLabel = "OUTGOING", deck = view.deckA, accent = MixPalette.DeckAGreen)
                Spacer(Modifier.height(8.dp))

                SharedHorizontalOverlapWell(
                    deckA = view.deckA,
                    deckB = view.deckB,
                    progress = view.progress,
                    bassSwapFraction = view.bassSwapFraction,
                    activeNow = view.activeNow,
                    durationSeconds = view.durationSeconds,
                    bars = view.bars,
                )

                Spacer(Modifier.height(8.dp))
                DeckHeaderRow(roleLabel = "INCOMING", deck = view.deckB, accent = MixPalette.DeckBCyan)
                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LegendDot(color = LowColor, label = "Lows")
                    LegendDot(color = MidColor, label = "Mids")
                    LegendDot(color = HighColor, label = "Highs")
                    LegendDot(color = MixPalette.DeckAGreen, label = "Deck A")
                    LegendDot(color = MixPalette.DeckBCyan, label = "Deck B")
                }
            }
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun DeckHeaderRow(
    roleLabel: String,
    deck: MixDeckUi,
    accent: Color,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!deck.artworkUrl.isNullOrBlank()) {
            GlideImage(
                model = deck.artworkUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                    .background(MixPalette.ControlTrack),
            )
            Spacer(Modifier.width(10.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = roleLabel,
                color = accent,
                fontSize = 9.5.sp,
                letterSpacing = 0.8.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
            )
            Text(
                text = if (deck.artist.isNotBlank()) "${deck.title} - ${deck.artist}" else deck.title,
                color = MixPalette.TextPrimary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            deck.bpm?.let { bpm ->
                BadgeChip(String.format(Locale.US, "%.0f BPM", bpm), MixPalette.TextSecondary)
            }
            deck.camelotKey?.let { key ->
                BadgeChip(key, accent)
            }
        }
    }
}

@Composable
private fun BadgeChip(text: String, textColor: Color) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .height(23.dp)
            .clip(RoundedCornerShape(50))
            .background(MixPalette.ControlTrack)
            .padding(horizontal = 8.dp),
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun SharedHorizontalOverlapWell(
    deckA: MixDeckUi,
    deckB: MixDeckUi,
    progress: Float,
    bassSwapFraction: Float?,
    activeNow: Boolean,
    durationSeconds: Double,
    bars: Int?,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(176.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MixPalette.CanvasBg)
            .border(1.dp, MixPalette.HairlineBorder, RoundedCornerShape(14.dp)),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val midY = h * 0.5f
            val boxStart = 0.16f * w
            val boxEnd = 0.84f * w
            val overlapW = (boxEnd - boxStart).coerceAtLeast(2f)

            drawRect(
                color = MixPalette.ElevatedSurface.copy(alpha = 0.85f),
                topLeft = Offset(boxStart, 0f),
                size = Size(overlapW, h),
            )
            drawLine(
                color = MixPalette.HairlineBorder,
                start = Offset(0f, midY),
                end = Offset(w, midY),
                strokeWidth = 1.dp.toPx(),
            )

            val cols = 80
            val slotW = w / cols.toFloat()
            val barW = (slotW * 0.65f).coerceAtLeast(1.6.dp.toPx())
            val laneMaxH = (midY - 10.dp.toPx()).coerceAtLeast(8f)

            for (c in 0 until cols) {
                val xCenter = (c + 0.5f) * slotW
                val xLeft = c * slotW + (slotW - barW) * 0.5f

                // Top Half: Deck A enters from left (`0 .. boxEnd` active, `> boxEnd` dimmed tail)
                if (xCenter <= boxEnd + 0.08f * w) {
                    val fracA = (xCenter / (boxEnd + 0.08f * w)).coerceIn(0f, 1f)
                    val alphaA = if (xCenter <= boxEnd) 0.92f else 0.24f
                    drawThreeBandColumn(deckA, fracA, xLeft, midY, barW, laneMaxH, topHalf = true, alpha = alphaA)
                }

                // Bottom Half: Deck B enters at `boxStart` and continues to `w` (dimmed lead-in `< boxStart`)
                if (xCenter >= boxStart - 0.06f * w) {
                    val fracB = ((xCenter - (boxStart - 0.06f * w)) / (w - (boxStart - 0.06f * w))).coerceIn(0f, 1f)
                    val alphaB = if (xCenter >= boxStart) 0.92f else 0.24f
                    drawThreeBandColumn(deckB, fracB, xLeft, midY, barW, laneMaxH, topHalf = false, alpha = alphaB)
                }
            }

            drawLine(color = MixPalette.DeckBCyan.copy(alpha = 0.85f), start = Offset(boxStart, 0f), end = Offset(boxStart, h), strokeWidth = 1.5.dp.toPx())
            drawLine(color = MixPalette.DeckAGreen.copy(alpha = 0.85f), start = Offset(boxEnd, 0f), end = Offset(boxEnd, h), strokeWidth = 1.5.dp.toPx())

            clipRect(left = boxStart, top = 0f, right = boxEnd, bottom = h) {
                drawFaderPath(deckA.faderCurve, boxStart, overlapW, h, MixPalette.DeckAGreen)
                drawFaderPath(deckB.faderCurve, boxStart, overlapW, h, MixPalette.DeckBCyan)
                if (bassSwapFraction != null) {
                    val bx = boxStart + bassSwapFraction.coerceIn(0f, 1f) * overlapW
                    drawLine(
                        color = MixPalette.BassSwapCoral,
                        start = Offset(bx, 0f),
                        end = Offset(bx, h),
                        strokeWidth = 1.8.dp.toPx(),
                    )
                }
            }

            if (activeNow || progress > 0.001f) {
                val px = boxStart + progress.coerceIn(0f, 1f) * overlapW
                drawLine(color = Color.White, start = Offset(px, 0f), end = Offset(px, h), strokeWidth = 2.dp.toPx())
            }
        }

        val pillLabel = if (bars != null && bars > 0) {
            String.format(Locale.US, "%d Bars  %.1fs", bars, durationSeconds)
        } else {
            String.format(Locale.US, "%.1fs", durationSeconds)
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 5.dp)
                .height(21.dp)
                .clip(RoundedCornerShape(50))
                .background(MixPalette.CanvasBg.copy(alpha = 0.9f))
                .border(1.dp, MixPalette.HairlineBorder, RoundedCornerShape(50))
                .padding(horizontal = 9.dp),
        ) {
            Text(
                text = pillLabel,
                color = MixPalette.TextPrimary,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

private fun DrawScope.drawThreeBandColumn(
    deck: MixDeckUi,
    frac: Float,
    xLeft: Float,
    midY: Float,
    barW: Float,
    maxH: Float,
    topHalf: Boolean,
    alpha: Float,
) {
    val n = deck.lowWave.size.coerceAtLeast(1)
    val idx = (frac * (n - 1)).toInt().coerceIn(0, n - 1)
    val lowH = (deck.lowWave.getOrElse(idx) { 0.3f } * maxH).coerceAtLeast(2.dp.toPx())
    val midH = (deck.midWave.getOrElse(idx) { 0.25f } * maxH).coerceAtLeast(2.dp.toPx())
    val highH = (deck.highWave.getOrElse(idx) { 0.18f } * maxH).coerceAtLeast(2.dp.toPx())
    val r = CornerRadius(barW * 0.45f, barW * 0.45f)
    for ((bandH, col) in listOf(lowH to LowColor, midH to MidColor, highH to HighColor)) {
        val yTop = if (topHalf) midY - bandH - 2.dp.toPx() else midY + 2.dp.toPx()
        drawRoundRect(
            color = col.copy(alpha = alpha),
            topLeft = Offset(xLeft, yTop),
            size = Size(barW, bandH),
            cornerRadius = r,
        )
    }
}

private fun DrawScope.drawFaderPath(
    curve: FloatArray,
    boxStart: Float,
    overlapW: Float,
    canvasH: Float,
    color: Color,
) {
    if (curve.size < 2) return
    val path = Path()
    for (i in curve.indices) {
        val fx = boxStart + (i.toFloat() / (curve.size - 1).coerceAtLeast(1)) * overlapW
        val fy = (1.0f - curve[i].coerceIn(0f, 1f)) * (canvasH - 6.dp.toPx()) + 3.dp.toPx()
        if (i == 0) path.moveTo(fx, fy) else path.lineTo(fx, fy)
    }
    drawPath(
        path = path,
        color = color,
        style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            color = MixPalette.TextSecondary,
            fontSize = 10.5.sp,
            maxLines = 1,
            softWrap = false,
        )
    }
}
