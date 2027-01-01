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
import com.music.spotui.automix.StemChannelConfig
import com.music.spotui.automix.StemType
import com.music.spotui.automix.TrackTransitionConfig
import com.music.spotui.automix.TransitionCurveEvaluator
import com.music.spotui.automix.TransitionPresets
import com.music.spotui.automix.TransitionStyle
import com.music.spotui.automix.TransitionTimingMath
import com.music.spotui.di.Haptics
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
        )
    }
}

@Composable
internal fun ThreeBandEqPanel(
    config: TrackTransitionConfig,
    onConfigChanged: (TrackTransitionConfig) -> Unit,
) {
    val cardShape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(MixPalette.ElevatedSurface)
            .border(1.dp, MixPalette.HairlineBorder, cardShape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Bass Swap Crossover (20 - 180 Hz)", color = MixPalette.BassSwapCoral, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
            Text("${(config.bassSwapCrossoverPoint * 100f).roundToInt()}%", color = MixPalette.TextPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
        }
        CanvasHorizontalFader(
            fraction = ((config.bassSwapCrossoverPoint - 0.08f) / 0.84f).coerceIn(0f, 1f),
            accent = MixPalette.BassSwapCoral,
            onFractionChanged = { f -> onConfigChanged(TransitionPresets.withBassSwapCrossover(config, (0.08f + f * 0.84f).coerceIn(0.08f, 0.92f))) },
        )

        val midA = TransitionCurveEvaluator.evaluate(config.deckAMidHighCurve, 0.5f, 0.85f)
        val midB = TransitionCurveEvaluator.evaluate(config.deckBMidHighCurve, 0.5f, 0.85f)
        EqBandMidpointRow(
            title = "Midrange (250 Hz - 4.5 kHz)",
            valA = midA,
            valB = midB,
            onValA = { v ->
                onConfigChanged(config.copy(transitionStyle = TransitionStyle.CUSTOM, deckAMidHighCurve = listOf(AutomationPoint(0f, 1f), AutomationPoint(0.5f, v), AutomationPoint(1f, 0f)), customEdited = true))
            },
            onValB = { v ->
                onConfigChanged(config.copy(transitionStyle = TransitionStyle.CUSTOM, deckBMidHighCurve = listOf(AutomationPoint(0f, 0f), AutomationPoint(0.5f, v), AutomationPoint(1f, 1f)), customEdited = true))
            },
        )

        val highA = TransitionCurveEvaluator.evaluate(config.deckAHighCurve, 0.5f, midA)
        val highB = TransitionCurveEvaluator.evaluate(config.deckBHighCurve, 0.5f, midB)
        EqBandMidpointRow(
            title = "Highs / Air (4.5 - 16 kHz)",
            valA = highA,
            valB = highB,
            onValA = { v ->
                onConfigChanged(config.copy(transitionStyle = TransitionStyle.CUSTOM, deckAHighCurve = listOf(AutomationPoint(0f, 1f), AutomationPoint(0.5f, v), AutomationPoint(1f, 0f)), customEdited = true))
            },
            onValB = { v ->
                onConfigChanged(config.copy(transitionStyle = TransitionStyle.CUSTOM, deckBHighCurve = listOf(AutomationPoint(0f, 0f), AutomationPoint(0.5f, v), AutomationPoint(1f, 1f)), customEdited = true))
            },
        )
    }
}

@Composable
private fun EqBandMidpointRow(
    title: String,
    valA: Float,
    valB: Float,
    onValA: (Float) -> Unit,
    onValB: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(title, color = MixPalette.TextSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
        Spacer(Modifier.height(4.dp))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Text("A", color = MixPalette.DeckAGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                Spacer(Modifier.width(6.dp))
                CanvasHorizontalFader(valA.coerceIn(0f, 1f), MixPalette.DeckAGreen, onValA, Modifier.weight(1f))
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Text("B", color = MixPalette.DeckBCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                Spacer(Modifier.width(6.dp))
                CanvasHorizontalFader(valB.coerceIn(0f, 1f), MixPalette.DeckBCyan, onValB, Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun FilterEffectsPanel(
    config: TrackTransitionConfig,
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
        Text("Resonant LP (< 50%) / Bypass (50%) / HP (> 50%) Sweep", color = MixPalette.FilterAmber, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("Deck A Exit", color = MixPalette.DeckAGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, modifier = Modifier.width(68.dp))
            CanvasHorizontalFader(
                fraction = filterAEnd.coerceIn(0f, 1f),
                accent = MixPalette.FilterAmber,
                onFractionChanged = { v ->
                    onConfigChanged(config.copy(transitionStyle = TransitionStyle.CUSTOM, deckAFilterCurve = listOf(AutomationPoint(0f, 0.5f), AutomationPoint(0.55f, 0.5f + (v - 0.5f) * 0.55f), AutomationPoint(1f, v)), customEdited = true))
                },
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(filterPositionLabel(filterAEnd), color = MixPalette.TextSecondary, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, modifier = Modifier.width(44.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("Deck B Entry", color = MixPalette.DeckBCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, modifier = Modifier.width(68.dp))
            CanvasHorizontalFader(
                fraction = filterBStart.coerceIn(0f, 1f),
                accent = MixPalette.DeckBCyan,
                onFractionChanged = { v ->
                    onConfigChanged(config.copy(transitionStyle = TransitionStyle.CUSTOM, deckBFilterCurve = listOf(AutomationPoint(0f, v), AutomationPoint(0.55f, 0.5f + (v - 0.5f) * 0.45f), AutomationPoint(1f, 0.5f)), customEdited = true))
                },
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(filterPositionLabel(filterBStart), color = MixPalette.TextSecondary, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, modifier = Modifier.width(44.dp))
        }
    }
}

private fun filterPositionLabel(pos: Float): String = when {
    pos < 0.46f -> "LP ${(pos * 200f).roundToInt()}%"
    pos > 0.54f -> "HP ${((pos - 0.5f) * 200f).roundToInt()}%"
    else -> "Flat"
}

@Composable
internal fun FourStemMixerGrid(
    stemSettings: Map<StemType, StemChannelConfig>,
    onStemUpdated: (StemType, StemChannelConfig) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StemChannelRow(stringResource(R.string.playlist_mix_stem_bass), R.drawable.ic_mix_stem_bass, stemSettings[StemType.BASS] ?: StemChannelConfig()) { onStemUpdated(StemType.BASS, it) }
        StemChannelRow(stringResource(R.string.playlist_mix_stem_vocals), R.drawable.ic_mix_stem_vocals, stemSettings[StemType.VOCALS] ?: StemChannelConfig()) { onStemUpdated(StemType.VOCALS, it) }
        StemChannelRow(stringResource(R.string.playlist_mix_stem_drums), R.drawable.ic_mix_stem_drums, stemSettings[StemType.DRUMS] ?: StemChannelConfig()) { onStemUpdated(StemType.DRUMS, it) }
        StemChannelRow(stringResource(R.string.playlist_mix_stem_melody), R.drawable.ic_mix_stem_melody, stemSettings[StemType.MELODY] ?: StemChannelConfig()) { onStemUpdated(StemType.MELODY, it) }
    }
}

@Composable
private fun StemChannelRow(
    title: String,
    @DrawableRes iconRes: Int,
    cfg: StemChannelConfig,
    onChange: (StemChannelConfig) -> Unit,
) {
    val cardShape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(MixPalette.ElevatedSurface)
            .border(1.dp, MixPalette.HairlineBorder, cardShape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(iconRes), contentDescription = null, tint = MixPalette.TextPrimary, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(6.dp))
            Text(title, color = MixPalette.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
        }
        Spacer(Modifier.height(6.dp))
        DeckStemFaderLine(
            deckTag = "A",
            accent = MixPalette.DeckAGreen,
            gain = cfg.deckAGain,
            muted = cfg.deckAMuted,
            solo = cfg.deckASolo,
            onGain = { onChange(cfg.copy(deckAGain = it)) },
            onToggleMute = { Haptics.tap(); onChange(cfg.copy(deckAMuted = !cfg.deckAMuted, deckASolo = if (!cfg.deckAMuted) false else cfg.deckASolo)) },
            onToggleSolo = { Haptics.tap(); onChange(cfg.copy(deckASolo = !cfg.deckASolo, deckAMuted = if (!cfg.deckASolo) false else cfg.deckAMuted)) },
        )
        Spacer(Modifier.height(5.dp))
        DeckStemFaderLine(
            deckTag = "B",
            accent = MixPalette.DeckBCyan,
            gain = cfg.deckBGain,
            muted = cfg.deckBMuted,
            solo = cfg.deckBSolo,
            onGain = { onChange(cfg.copy(deckBGain = it)) },
            onToggleMute = { Haptics.tap(); onChange(cfg.copy(deckBMuted = !cfg.deckBMuted, deckBSolo = if (!cfg.deckBMuted) false else cfg.deckBSolo)) },
            onToggleSolo = { Haptics.tap(); onChange(cfg.copy(deckBSolo = !cfg.deckBSolo, deckBMuted = if (!cfg.deckBSolo) false else cfg.deckBMuted)) },
        )
    }
}

@Composable
private fun DeckStemFaderLine(
    deckTag: String,
    accent: Color,
    gain: Float,
    muted: Boolean,
    solo: Boolean,
    onGain: (Float) -> Unit,
    onToggleMute: () -> Unit,
    onToggleSolo: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(deckTag, color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, modifier = Modifier.width(16.dp))
        CanvasHorizontalFader((gain / 1.25f).coerceIn(0f, 1f), if (muted) MixPalette.TextMuted else accent, { f -> onGain((f * 1.25f).coerceIn(0f, 1.25f)) }, Modifier.weight(1f))
        Spacer(Modifier.width(6.dp))
        Text("${(gain * 100f).roundToInt()}%", color = MixPalette.TextSecondary, fontSize = 10.5.sp, maxLines = 1, softWrap = false, modifier = Modifier.width(34.dp))
        Spacer(Modifier.width(4.dp))
        MuteSoloMiniBadge("M", muted, MixPalette.MuteRed, onToggleMute)
        Spacer(Modifier.width(4.dp))
        MuteSoloMiniBadge("S", solo, MixPalette.FilterAmber, onToggleSolo)
    }
}

@Composable
private fun MuteSoloMiniBadge(label: String, active: Boolean, activeColor: Color, onClick: () -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(width = 24.dp, height = 22.dp)
            .clip(shape)
            .background(if (active) activeColor.copy(alpha = 0.25f) else MixPalette.ControlTrack)
            .border(1.dp, if (active) activeColor else MixPalette.HairlineBorder, shape)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
    ) {
        Text(label, color = if (active) activeColor else MixPalette.TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
    }
}

@Composable
internal fun CanvasHorizontalFader(
    fraction: Float,
    accent: Color,
    onFractionChanged: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestCb by rememberUpdatedState(onFractionChanged)
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(22.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset -> latestCb((offset.x / size.width.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)) }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    latestCb((change.position.x / size.width.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f))
                }
            },
    ) {
        val trackH = 4.dp.toPx()
        val yTop = (size.height - trackH) * 0.5f
        val r = CornerRadius(trackH * 0.5f, trackH * 0.5f)
        drawRoundRect(MixPalette.ControlTrack, Offset(0f, yTop), Size(size.width, trackH), r)
        val clamped = fraction.coerceIn(0f, 1f)
        drawRoundRect(accent, Offset(0f, yTop), Size((size.width * clamped).coerceAtLeast(trackH), trackH), r)
        val thumbX = (size.width * clamped).coerceIn(6.dp.toPx(), (size.width - 6.dp.toPx()).coerceAtLeast(6.dp.toPx()))
        drawCircle(Color.White, radius = 6.dp.toPx(), center = Offset(thumbX, size.height * 0.5f))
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
internal fun FooterIconActionButton(label: String, @DrawableRes iconRes: Int, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .height(42.dp)
            .clip(shape)
            .background(MixPalette.ControlTrack)
            .border(1.dp, MixPalette.HairlineBorder, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
    ) {
        Icon(painterResource(iconRes), contentDescription = label, tint = MixPalette.TextPrimary, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(5.dp))
        Text(label, color = MixPalette.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
    }
}
