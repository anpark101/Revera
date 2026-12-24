/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * sharedUi/ui/player/MixViewPopup.kt (v1.12).
 * Dual-Deck 3-Band Colored DJ Waveform & Transition Inspector for Revera.
 */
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.music.spotui.automix.MixDeckUi
import com.music.spotui.automix.MixTransitionViewUi
import java.util.Locale

private val PopupShape = RoundedCornerShape(24.dp)
private val PopupColor = Color(0xFF0D0D0D)
private val PanelColor = Color(0xFF1A1A1E)
private val ChipColor = Color(0xFF282830)
private val LowColor = Color(0xFF2E45E6)
private val MidColor = Color(0xFFE08B35)
private val HighColor = Color(0xFFF1DDC4)
private val FrameColor = Color(0xFF3A9BDC)
private val FaderColor = Color(0xFFF2C230)
private val SecondaryText = Color.White.copy(alpha = 0.58f)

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
                .border(1.dp, Color.White.copy(alpha = 0.10f), PopupShape),
            shape = PopupShape,
            color = PopupColor,
            tonalElevation = 12.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(FrameColor.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.GraphicEq,
                                contentDescription = null,
                                tint = FrameColor,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                text = view.styleTitle,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                ),
                            )
                            val meta = buildString {
                                append(view.engineLabel)
                                append(" · ")
                                append(String.format(Locale.US, "%.1fs", view.durationSeconds))
                                view.bars?.takeIf { it > 0 }?.let {
                                    append(" · $it bars")
                                }
                                if (view.activeNow) append(" · LIVE")
                            }
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = if (view.activeNow) FaderColor else SecondaryText,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                            )
                        }
                    }

                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close Mix View",
                            tint = Color.White.copy(alpha = 0.72f),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))
                Text(
                    text = view.strategyReason,
                    style = MaterialTheme.typography.bodySmall.copy(color = SecondaryText),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                Spacer(Modifier.height(14.dp))

                DeckHeaderRow(label = "DECK A · OUTGOING", deck = view.deckA)
                Spacer(Modifier.height(6.dp))
                DeckWaveformWell(
                    deck = view.deckA,
                    progress = view.progress,
                    bassSwapFraction = view.bassSwapFraction,
                    activeNow = view.activeNow,
                )

                Spacer(Modifier.height(12.dp))

                DeckHeaderRow(label = "DECK B · INCOMING", deck = view.deckB)
                Spacer(Modifier.height(6.dp))
                DeckWaveformWell(
                    deck = view.deckB,
                    progress = view.progress,
                    bassSwapFraction = view.bassSwapFraction,
                    activeNow = view.activeNow,
                )

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LegendDot(color = LowColor, label = "Lows")
                    LegendDot(color = MidColor, label = "Mids")
                    LegendDot(color = HighColor, label = "Highs")
                    LegendDot(color = FaderColor, label = "Fader")
                    if (view.bassSwapFraction != null) {
                        LegendDot(color = FrameColor, label = "Bass Swap")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun DeckHeaderRow(label: String, deck: MixDeckUi) {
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
                    .background(ChipColor),
            )
            Spacer(Modifier.width(10.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    letterSpacing = 0.8.sp,
                    color = SecondaryText,
                    fontWeight = FontWeight.SemiBold,
                ),
            )
            Text(
                text = if (deck.artist.isNotBlank()) "${deck.title} — ${deck.artist}" else deck.title,
                style = MaterialTheme.typography.bodyMedium.copy(
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            deck.bpm?.let { bpm ->
                BadgeChip(String.format(Locale.US, "%.1f BPM", bpm))
            }
            deck.camelotKey?.let { key ->
                BadgeChip(key)
            }
        }
    }
}

@Composable
private fun BadgeChip(text: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(ChipColor)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                color = Color.White.copy(alpha = 0.90f),
                fontWeight = FontWeight.SemiBold,
            ),
        )
    }
}

@Composable
private fun DeckWaveformWell(
    deck: MixDeckUi,
    progress: Float,
    bassSwapFraction: Float?,
    activeNow: Boolean,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(92.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(PanelColor)
            .border(1.dp, FrameColor.copy(alpha = 0.28f), RoundedCornerShape(14.dp)),
    ) {
        Canvas(modifier = Modifier.matchParentSize().padding(horizontal = 8.dp, vertical = 8.dp)) {
            val count = deck.lowWave.size.coerceAtLeast(1)
            val barSlot = size.width / count.toFloat()
            val barWidth = (barSlot * 0.68f).coerceAtLeast(1.5f)
            val midY = size.height * 0.50f
            val maxHalf = size.height * 0.44f

            for (i in 0 until count) {
                val x = i * barSlot + (barSlot - barWidth) * 0.5f
                drawSymmetricBar(x, midY, barWidth, deck.lowWave[i] * maxHalf, LowColor)
                drawSymmetricBar(x, midY, barWidth, deck.midWave[i] * maxHalf, MidColor)
                drawSymmetricBar(x, midY, barWidth, deck.highWave[i] * maxHalf, HighColor)
            }

            if (bassSwapFraction != null) {
                val bx = (bassSwapFraction.coerceIn(0f, 1f)) * size.width
                drawLine(
                    color = FrameColor.copy(alpha = 0.85f),
                    start = Offset(bx, 0f),
                    end = Offset(bx, size.height),
                    strokeWidth = 1.6.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f),
                )
            }

            if (deck.faderCurve.size >= 2) {
                val path = Path()
                for (i in deck.faderCurve.indices) {
                    val fx = (i.toFloat() / (deck.faderCurve.size - 1).coerceAtLeast(1)) * size.width
                    val fy = size.height - (deck.faderCurve[i].coerceIn(0f, 1f) * (size.height - 6.dp.toPx())) - 3.dp.toPx()
                    if (i == 0) path.moveTo(fx, fy) else path.lineTo(fx, fy)
                }
                drawPath(
                    path = path,
                    color = FaderColor,
                    style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }

            if (activeNow || progress > 0.001f) {
                val px = progress.coerceIn(0f, 1f) * size.width
                drawLine(
                    color = Color.White,
                    start = Offset(px, 0f),
                    end = Offset(px, size.height),
                    strokeWidth = 2.dp.toPx(),
                )
            }
        }
    }
}

private fun DrawScope.drawSymmetricBar(
    x: Float,
    midY: Float,
    width: Float,
    halfHeight: Float,
    color: Color,
) {
    val h = (halfHeight * 2f).coerceAtLeast(2f)
    drawRoundRect(
        color = color,
        topLeft = Offset(x, midY - h * 0.5f),
        size = Size(width, h),
        cornerRadius = CornerRadius(width * 0.45f, width * 0.45f),
    )
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(color = SecondaryText),
        )
    }
}
