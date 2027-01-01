/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.mix

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import com.music.spotui.automix.StemChannelConfig
import com.music.spotui.automix.StemType
import com.music.spotui.automix.TrackTransitionConfig
import com.music.spotui.automix.TransitionTimingMath
import com.music.spotui.di.Haptics
import java.util.Locale

@Composable
internal fun OverlapDurationBarRow(
    config: TrackTransitionConfig,
    bpmA: Float,
    onSelectBars: (Int) -> Unit,
    onFineDurationMs: (Long) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (bars in listOf(2, 4, 8, 16)) {
                    val barSec = TransitionTimingMath.barsToDurationMs(bars, bpmA) / 1000.0f
                    MixPillChip(
                        label = String.format(Locale.US, "%dB (%.1fs)", bars, barSec),
                        iconRes = null,
                        selected = config.overlapBars == bars,
                        accentColor = MixPalette.DeckBCyan,
                        onClick = { onSelectBars(bars) },
                    )
                }
            }
            Text(
                text = String.format(Locale.US, "%.1fs", config.overlapDurationMs / 1000.0f),
                color = MixPalette.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.height(8.dp))
        val frac = ((config.overlapDurationMs - TrackTransitionConfig.MIN_OVERLAP_MS).toFloat() /
            (TrackTransitionConfig.MAX_OVERLAP_MS - TrackTransitionConfig.MIN_OVERLAP_MS).toFloat())
            .coerceIn(0.0f, 1.0f)
        CanvasHorizontalFader(
            fraction = frac,
            accent = MixPalette.DeckAGreen,
            onFractionChanged = { f ->
                val ms = TrackTransitionConfig.MIN_OVERLAP_MS +
                    (f * (TrackTransitionConfig.MAX_OVERLAP_MS - TrackTransitionConfig.MIN_OVERLAP_MS)).toLong()
                onFineDurationMs(ms)
            },
        )
    }
}

@Composable
internal fun FourStemMixerGrid(
    stemSettings: Map<StemType, StemChannelConfig>,
    onStemUpdated: (StemType, StemChannelConfig) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StemChannelRow(
            title = stringResource(R.string.playlist_mix_stem_bass),
            iconRes = R.drawable.ic_mix_stem_bass,
            cfg = stemSettings[StemType.BASS] ?: StemChannelConfig(),
            onChange = { onStemUpdated(StemType.BASS, it) },
        )
        StemChannelRow(
            title = stringResource(R.string.playlist_mix_stem_vocals),
            iconRes = R.drawable.ic_mix_stem_vocals,
            cfg = stemSettings[StemType.VOCALS] ?: StemChannelConfig(),
            onChange = { onStemUpdated(StemType.VOCALS, it) },
        )
        StemChannelRow(
            title = stringResource(R.string.playlist_mix_stem_drums),
            iconRes = R.drawable.ic_mix_stem_drums,
            cfg = stemSettings[StemType.DRUMS] ?: StemChannelConfig(),
            onChange = { onStemUpdated(StemType.DRUMS, it) },
        )
        StemChannelRow(
            title = stringResource(R.string.playlist_mix_stem_melody),
            iconRes = R.drawable.ic_mix_stem_melody,
            cfg = stemSettings[StemType.MELODY] ?: StemChannelConfig(),
            onChange = { onStemUpdated(StemType.MELODY, it) },
        )
    }
}

@Composable
private fun StemChannelRow(
    title: String,
    @DrawableRes iconRes: Int,
    cfg: StemChannelConfig,
    onChange: (StemChannelConfig) -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MixPalette.ElevatedSurface)
            .border(1.dp, MixPalette.HairlineBorder, shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = MixPalette.TextPrimary,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = title,
                color = MixPalette.TextPrimary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(6.dp))
        DeckStemStripLine(
            deckLabel = "A",
            gain = cfg.deckAGain,
            muted = cfg.deckAMuted,
            solo = cfg.deckASolo,
            accent = MixPalette.DeckAGreen,
            onGain = { onChange(cfg.copy(deckAGain = it)) },
            onToggleMute = { Haptics.tap(); onChange(cfg.copy(deckAMuted = !cfg.deckAMuted)) },
            onToggleSolo = { Haptics.tap(); onChange(cfg.copy(deckASolo = !cfg.deckASolo)) },
        )
        Spacer(Modifier.height(5.dp))
        DeckStemStripLine(
            deckLabel = "B",
            gain = cfg.deckBGain,
            muted = cfg.deckBMuted,
            solo = cfg.deckBSolo,
            accent = MixPalette.DeckBCyan,
            onGain = { onChange(cfg.copy(deckBGain = it)) },
            onToggleMute = { Haptics.tap(); onChange(cfg.copy(deckBMuted = !cfg.deckBMuted)) },
            onToggleSolo = { Haptics.tap(); onChange(cfg.copy(deckBSolo = !cfg.deckBSolo)) },
        )
    }
}

@Composable
private fun DeckStemStripLine(
    deckLabel: String,
    gain: Float,
    muted: Boolean,
    solo: Boolean,
    accent: Color,
    onGain: (Float) -> Unit,
    onToggleMute: () -> Unit,
    onToggleSolo: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = deckLabel,
            color = accent,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.width(16.dp),
        )
        Box(modifier = Modifier.weight(1f)) {
            CanvasHorizontalFader(
                fraction = (gain / 1.25f).coerceIn(0.0f, 1.0f),
                accent = if (muted) MixPalette.TextMuted else accent,
                onFractionChanged = { onGain((it * 1.25f).coerceIn(0.0f, 1.25f)) },
            )
        }
        Spacer(Modifier.width(8.dp))
        MiniBadgeToggle(label = "M", active = muted, activeColor = MixPalette.MuteRed, onClick = onToggleMute)
        Spacer(Modifier.width(4.dp))
        MiniBadgeToggle(label = "S", active = solo, activeColor = MixPalette.FilterAmber, onClick = onToggleSolo)
    }
}

@Composable
private fun MiniBadgeToggle(
    label: String,
    active: Boolean,
    activeColor: Color,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(24.dp)
            .clip(shape)
            .background(if (active) activeColor.copy(alpha = 0.24f) else MixPalette.ControlTrack)
            .border(1.dp, if (active) activeColor else MixPalette.HairlineBorder, shape)
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            color = if (active) activeColor else MixPalette.TextSecondary,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
internal fun CanvasHorizontalFader(
    fraction: Float,
    accent: Color,
    onFractionChanged: (Float) -> Unit,
) {
    val latestCallback by rememberUpdatedState(onFractionChanged)
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(22.dp)
            .pointerInput(Unit) {
                detectTapGestures { pos ->
                    latestCallback((pos.x / size.width.coerceAtLeast(1).toFloat()).coerceIn(0.0f, 1.0f))
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    latestCallback((change.position.x / size.width.coerceAtLeast(1).toFloat()).coerceIn(0.0f, 1.0f))
                }
            },
    ) {
        val trackH = 4.dp.toPx()
        val topY = (size.height - trackH) * 0.5f
        val r = CornerRadius(trackH * 0.5f, trackH * 0.5f)
        drawRoundRect(
            color = MixPalette.ControlTrack,
            topLeft = Offset(0f, topY),
            size = Size(size.width, trackH),
            cornerRadius = r,
        )
        val fillW = (fraction.coerceIn(0.0f, 1.0f) * size.width).coerceAtLeast(0f)
        drawRoundRect(
            color = accent,
            topLeft = Offset(0f, topY),
            size = Size(fillW, trackH),
            cornerRadius = r,
        )
        drawCircle(
            color = MixPalette.TextPrimary,
            radius = 6.5.dp.toPx(),
            center = Offset(fillW.coerceIn(6.5.dp.toPx(), size.width - 6.5.dp.toPx()), size.height * 0.5f),
        )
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
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp),
    ) {
        if (iconRes != null) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = if (selected) accentColor else MixPalette.TextSecondary,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(5.dp))
        }
        Text(
            text = label,
            color = if (selected) MixPalette.TextPrimary else MixPalette.TextSecondary,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
internal fun FooterIconActionButton(
    label: String,
    @DrawableRes iconRes: Int,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .height(44.dp)
            .clip(shape)
            .background(MixPalette.ControlTrack)
            .border(1.dp, MixPalette.HairlineBorder, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = label,
            tint = MixPalette.TextPrimary,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            color = MixPalette.TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}
