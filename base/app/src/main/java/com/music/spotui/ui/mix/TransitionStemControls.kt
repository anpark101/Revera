/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.mix

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import com.music.spotui.automix.AutomationPoint
import com.music.spotui.automix.BassSwapTransitionEngine
import com.music.spotui.automix.TrackTransitionConfig
import com.music.spotui.automix.TransitionCurveEvaluator
import com.music.spotui.automix.TransitionPresets
import com.music.spotui.automix.TransitionStyle
import com.music.spotui.automix.TransitionTimingMath
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun OverlapDurationBarRow(
    config: TrackTransitionConfig,
    bpmA: Float,
    bpmB: Float,
    onSelectBars: (Int) -> Unit,
    onFineDurationMs: (Long) -> Unit,
    onToggleBpmSync: () -> Unit,
    onDragActiveChanged: (Boolean) -> Unit = {},
) {
    val (speedRatio, locked) = TransitionTimingMath.computeTempoSyncRatio(bpmA, bpmB, config.bpmSyncEnabled)
    val syncLabel = if (config.bpmSyncEnabled && locked) {
        String.format(Locale.US, "BPM Sync %+.1f%%", (speedRatio - 1.0f) * 100.0f)
    } else {
        stringResource(R.string.playlist_mix_bpm_sync)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            ) {
                for (bars in listOf(2, 4, 8, 16)) {
                    MixPillChip("$bars Bars", null, config.overlapBars == bars, MixPalette.DeckBCyan) { onSelectBars(bars) }
                }
                MixPillChip(syncLabel, R.drawable.ic_mix_bpm_sync, config.bpmSyncEnabled, MixPalette.DeckAGreen, onToggleBpmSync)
            }
            Spacer(Modifier.width(8.dp))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .height(28.dp)
                    .clip(RoundedCornerShape(50))
                    .background(MixPalette.ControlTrack)
                    .border(1.dp, MixPalette.HairlineBorder, RoundedCornerShape(50))
                    .padding(horizontal = 10.dp),
            ) {
                Text(
                    text = String.format(Locale.US, "%.1fs", config.overlapDurationMs / 1_000.0f),
                    color = MixPalette.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        val span = (TrackTransitionConfig.MAX_OVERLAP_MS - TrackTransitionConfig.MIN_OVERLAP_MS).toFloat()
        val frac = ((config.overlapDurationMs - TrackTransitionConfig.MIN_OVERLAP_MS).toFloat() / span).coerceIn(0.0f, 1.0f)
        CanvasHorizontalFader(
            fraction = frac,
            accent = MixPalette.DeckAGreen,
            onFractionChanged = { f -> onFineDurationMs(TrackTransitionConfig.MIN_OVERLAP_MS + (f * span).toLong()) },
            onDragActiveChanged = onDragActiveChanged,
        )
    }
}

/** Read-only composite summary displayed exclusively on [EditorCurveTab.FULL_PREVIEW]. */
@Composable
internal fun FullPreviewSummaryPanel(
    config: TrackTransitionConfig,
    bpmA: Float,
    bpmB: Float,
) {
    val cardShape = RoundedCornerShape(12.dp)
    val styleLabel = styleDisplayResource(config.transitionStyle, bpmA, bpmB)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(MixPalette.ElevatedSurface)
            .border(1.dp, MixPalette.HairlineBorder, cardShape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Full Transition Overview",
                color = MixPalette.TextPrimary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
            )
            Text(
                text = String.format(Locale.US, "%s  |  %d Bars (%.1fs)", styleLabel, config.overlapBars, config.overlapDurationMs / 1000f),
                color = MixPalette.DeckAGreen,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LegendColorItem("Vol A/B", MixPalette.DeckAGreen, MixPalette.DeckBCyan)
            LegendColorItem("Bass A/B", MixPalette.BassOrangeA, MixPalette.BassGoldB)
            LegendColorItem("Filter A/B", MixPalette.FilterPurpleA, MixPalette.FilterPinkB)
        }
        Text(
            text = "Read-only composite view. Drag top or bottom waveform horizontally to shift cue points, or select Volume, Bass, or Filter to edit curves.",
            color = MixPalette.TextSecondary,
            fontSize = 11.sp,
            lineHeight = 15.sp,
        )
    }
}

@Composable
private fun LegendColorItem(label: String, colorA: Color, colorB: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(modifier = Modifier.size(7.dp)) { drawCircle(colorA) }
        Spacer(Modifier.width(3.dp))
        Canvas(modifier = Modifier.size(7.dp)) { drawCircle(colorB) }
        Spacer(Modifier.width(5.dp))
        Text(label, color = MixPalette.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
    }
}

/** Strict [EditorCurveTab.VOLUME]-only fader panel (`#1DB954` Deck A / `#2DE2E6` Deck B). */
@Composable
internal fun VolumeFaderPanel(
    config: TrackTransitionConfig,
    onDragActiveChanged: (Boolean) -> Unit,
    onConfigChanged: (TrackTransitionConfig) -> Unit,
) {
    val cardShape = RoundedCornerShape(12.dp)
    val midA = TransitionCurveEvaluator.evaluate(config.deckAVolumeCurve, 0.5f, 0.7f)
    val midB = TransitionCurveEvaluator.evaluate(config.deckBVolumeCurve, 0.5f, 0.7f)
    val endA = config.deckAVolumeCurve.lastOrNull()?.value ?: 0.0f
    val startB = config.deckBVolumeCurve.firstOrNull()?.value ?: 0.0f

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(MixPalette.ElevatedSurface)
            .border(1.dp, MixPalette.HairlineBorder, cardShape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "Volume Envelope Controls (Real ExoPlayer Gain)",
            color = MixPalette.DeckAGreen,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
        LabeledFaderRow(
            label = "Deck A Mid",
            valueText = "${(midA * 100f).roundToInt()}%",
            fraction = midA,
            accent = MixPalette.DeckAGreen,
            onDragActiveChanged = onDragActiveChanged,
            onChanged = { v ->
                BassSwapTransitionEngine.pushImmediateSliderAudition(isDeckA = true, volume = v, bassCurveValue = 1f, filterValue = 0.5f)
                onConfigChanged(
                    config.copy(
                        transitionStyle = TransitionStyle.CUSTOM,
                        deckAVolumeCurve = listOf(AutomationPoint(0f, 1f), AutomationPoint(0.5f, v), AutomationPoint(1f, endA)),
                        customEdited = true,
                    ),
                )
            },
        )
        LabeledFaderRow(
            label = "Deck B Mid",
            valueText = "${(midB * 100f).roundToInt()}%",
            fraction = midB,
            accent = MixPalette.DeckBCyan,
            onDragActiveChanged = onDragActiveChanged,
            onChanged = { v ->
                BassSwapTransitionEngine.pushImmediateSliderAudition(isDeckA = false, volume = v, bassCurveValue = 1f, filterValue = 0.5f)
                onConfigChanged(
                    config.copy(
                        transitionStyle = TransitionStyle.CUSTOM,
                        deckBVolumeCurve = listOf(AutomationPoint(0f, startB), AutomationPoint(0.5f, v), AutomationPoint(1f, 1f)),
                        customEdited = true,
                    ),
                )
            },
        )
    }
}

/** Strict [EditorCurveTab.BASS]-only panel (`20 - 180 Hz`, `-30 .. 0 dB`, `#FF6B35` / `#FFB703`). */
@Composable
internal fun BassSwapPanel(
    config: TrackTransitionConfig,
    onDragActiveChanged: (Boolean) -> Unit,
    onConfigChanged: (TrackTransitionConfig) -> Unit,
) {
    val cardShape = RoundedCornerShape(12.dp)
    val bassAEnd = config.deckABassCurve.lastOrNull()?.value ?: 0.0f
    val bassBStart = config.deckBBassCurve.firstOrNull()?.value ?: 0.0f
    val dbA = (-30f * (1f - bassAEnd)).roundToInt()
    val dbB = (-30f * (1f - bassBStart)).roundToInt()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(MixPalette.ElevatedSurface)
            .border(1.dp, MixPalette.HairlineBorder, cardShape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        LabeledFaderRow(
            label = "Swap Point",
            valueText = "${(config.bassSwapCrossoverPoint * 100f).roundToInt()}%",
            fraction = ((config.bassSwapCrossoverPoint - 0.08f) / 0.84f).coerceIn(0f, 1f),
            accent = MixPalette.BassOrangeA,
            onDragActiveChanged = onDragActiveChanged,
            onChanged = { f ->
                val cp = (0.08f + f * 0.84f).coerceIn(0.08f, 0.92f)
                onConfigChanged(TransitionPresets.withBassSwapCrossover(config, cp))
            },
        )
        LabeledFaderRow(
            label = "Deck A Bass",
            valueText = "${dbA} dB",
            fraction = bassAEnd,
            accent = MixPalette.BassOrangeA,
            onDragActiveChanged = onDragActiveChanged,
            onChanged = { v ->
                BassSwapTransitionEngine.pushImmediateSliderAudition(isDeckA = true, volume = null, bassCurveValue = v, filterValue = 0.5f)
                onConfigChanged(
                    config.copy(
                        transitionStyle = TransitionStyle.CUSTOM,
                        deckABassCurve = listOf(AutomationPoint(0f, 1f), AutomationPoint(config.bassSwapCrossoverPoint, (0.5f + v * 0.5f).coerceIn(0f, 1f)), AutomationPoint(1f, v)),
                        customEdited = true,
                    ),
                )
            },
        )
        LabeledFaderRow(
            label = "Deck B Bass",
            valueText = "${dbB} dB",
            fraction = bassBStart,
            accent = MixPalette.BassGoldB,
            onDragActiveChanged = onDragActiveChanged,
            onChanged = { v ->
                BassSwapTransitionEngine.pushImmediateSliderAudition(isDeckA = false, volume = null, bassCurveValue = v, filterValue = 0.5f)
                onConfigChanged(
                    config.copy(
                        transitionStyle = TransitionStyle.CUSTOM,
                        deckBBassCurve = listOf(AutomationPoint(0f, v), AutomationPoint(config.bassSwapCrossoverPoint, (0.5f + v * 0.5f).coerceIn(0f, 1f)), AutomationPoint(1f, 1f)),
                        customEdited = true,
                    ),
                )
            },
        )
    }
}

/** Strict [EditorCurveTab.FILTER]-only panel (`400 Hz LP .. Flat .. 2.5 kHz HP`, `#A855F7` / `#EC4899`). */
@Composable
internal fun FilterEffectsPanel(
    config: TrackTransitionConfig,
    onDragActiveChanged: (Boolean) -> Unit,
    onConfigChanged: (TrackTransitionConfig) -> Unit,
) {
    val cardShape = RoundedCornerShape(12.dp)
    val filterAEnd = config.deckAFilterCurve.lastOrNull()?.value ?: 0.5f
    val filterBStart = config.deckBFilterCurve.firstOrNull()?.value ?: 0.5f
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(MixPalette.ElevatedSurface)
            .border(1.dp, MixPalette.HairlineBorder, cardShape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "Filter Sweep (400 Hz LP  /  Flat  /  2.5 kHz HP)",
            color = MixPalette.FilterPurpleA,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
        LabeledFaderRow(
            label = "Deck A Exit",
            valueText = filterPositionLabel(filterAEnd),
            fraction = filterAEnd,
            accent = MixPalette.FilterPurpleA,
            onDragActiveChanged = onDragActiveChanged,
            onChanged = { v ->
                BassSwapTransitionEngine.pushImmediateSliderAudition(isDeckA = true, volume = null, bassCurveValue = 1f, filterValue = v)
                onConfigChanged(
                    config.copy(
                        transitionStyle = TransitionStyle.CUSTOM,
                        deckAFilterCurve = listOf(AutomationPoint(0f, 0.5f), AutomationPoint(0.55f, 0.5f + (v - 0.5f) * 0.55f), AutomationPoint(1f, v)),
                        customEdited = true,
                    ),
                )
            },
        )
        LabeledFaderRow(
            label = "Deck B Entry",
            valueText = filterPositionLabel(filterBStart),
            fraction = filterBStart,
            accent = MixPalette.FilterPinkB,
            onDragActiveChanged = onDragActiveChanged,
            onChanged = { v ->
                BassSwapTransitionEngine.pushImmediateSliderAudition(isDeckA = false, volume = null, bassCurveValue = 1f, filterValue = v)
                onConfigChanged(
                    config.copy(
                        transitionStyle = TransitionStyle.CUSTOM,
                        deckBFilterCurve = listOf(AutomationPoint(0f, v), AutomationPoint(0.55f, 0.5f + (v - 0.5f) * 0.45f), AutomationPoint(1f, 0.5f)),
                        customEdited = true,
                    ),
                )
            },
        )
    }
}

@Composable
private fun LabeledFaderRow(
    label: String,
    valueText: String,
    fraction: Float,
    accent: Color,
    onDragActiveChanged: (Boolean) -> Unit,
    onChanged: (Float) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, modifier = Modifier.width(78.dp))
        CanvasHorizontalFader(
            fraction = fraction.coerceIn(0f, 1f),
            accent = accent,
            onFractionChanged = onChanged,
            onDragActiveChanged = onDragActiveChanged,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(valueText, color = MixPalette.TextPrimary, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, modifier = Modifier.width(50.dp))
    }
}

private fun filterPositionLabel(pos: Float): String = when {
    pos < 0.46f -> "LP ${(400f + (pos / 0.46f) * 3_600f).roundToInt()}Hz"
    pos > 0.54f -> "HP ${(120f + ((pos - 0.54f) / 0.46f) * 2_380f).roundToInt()}Hz"
    else -> "Flat"
}

@Composable
internal fun CanvasHorizontalFader(
    fraction: Float,
    accent: Color,
    onFractionChanged: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onDragActiveChanged: (Boolean) -> Unit = {},
) {
    val latestCb by rememberUpdatedState(onFractionChanged)
    val latestActive by rememberUpdatedState(onDragActiveChanged)
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(24.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    latestCb((offset.x / size.width.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f))
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { latestActive(true) },
                    onDragEnd = { latestActive(false) },
                    onDragCancel = { latestActive(false) },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        latestCb((change.position.x / size.width.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f))
                    },
                )
            },
    ) {
        val trackH = 4.5.dp.toPx()
        val yTop = (size.height - trackH) * 0.5f
        val r = CornerRadius(trackH * 0.5f, trackH * 0.5f)
        drawRoundRect(MixPalette.ControlTrack, Offset(0f, yTop), Size(size.width, trackH), r)
        val clamped = fraction.coerceIn(0f, 1f)
        drawRoundRect(accent, Offset(0f, yTop), Size((size.width * clamped).coerceAtLeast(trackH), trackH), r)
        val thumbX = (size.width * clamped).coerceIn(6.dp.toPx(), (size.width - 6.dp.toPx()).coerceAtLeast(6.dp.toPx()))
        drawCircle(Color.White, radius = 6.5.dp.toPx(), center = Offset(thumbX, size.height * 0.5f))
    }
}

@Composable
internal fun MixPillChip(
    label: String,
    @DrawableRes iconRes: Int?,
    selected: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .height(30.dp)
            .clip(shape)
            .background(if (selected) accentColor.copy(alpha = 0.20f) else MixPalette.ControlTrack)
            .border(1.dp, if (selected) accentColor else MixPalette.HairlineBorder, shape)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(horizontal = 11.dp),
    ) {
        if (iconRes != null) {
            Icon(painterResource(iconRes), contentDescription = null, tint = if (selected) accentColor else MixPalette.TextSecondary, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(label, color = if (selected) MixPalette.TextPrimary else MixPalette.TextSecondary, fontSize = 11.5.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1, softWrap = false)
    }
}

@Composable
internal fun FooterIconActionButton(
    label: String,
    @DrawableRes iconRes: Int,
    onClick: () -> Unit,
    highlighted: Boolean = false,
) {
    val shape = RoundedCornerShape(50)
    val bg = if (highlighted) MixPalette.DeckAGreen else MixPalette.ControlTrack
    val border = if (highlighted) MixPalette.DeckAGreen else MixPalette.HairlineBorder
    val fg = if (highlighted) Color.Black else MixPalette.TextPrimary
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .height(42.dp)
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
    ) {
        Icon(painterResource(iconRes), contentDescription = label, tint = fg, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(5.dp))
        Text(label, color = fg, fontSize = 12.sp, fontWeight = if (highlighted) FontWeight.Bold else FontWeight.Medium, maxLines = 1, softWrap = false)
    }
}
