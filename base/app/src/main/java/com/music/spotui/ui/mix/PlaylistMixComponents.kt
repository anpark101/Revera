/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.mix

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import com.music.spotui.automix.BeatGridAnalyzer
import com.music.spotui.automix.PlaylistMixRepository
import com.music.spotui.automix.TrackTransitionConfig
import com.music.spotui.automix.TransitionPresets
import com.music.spotui.automix.TransitionStyle
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.di.Haptics
import java.util.Locale
import kotlin.math.roundToInt

/** Strict dark-surface DJ palette tokens shared across Playlist Mix UI and `TransitionEditorSheet`. */
internal object MixPalette {
    val CanvasBg = Color(0xFF121212)
    val ElevatedSurface = Color(0xFF181818)
    val ControlTrack = Color(0xFF242424)
    val HairlineBorder = Color(0xFF2E2E2E)
    val DownbeatGrid = Color(0xFF4A4A4A)
    val DeckAGreen = Color(0xFF1DB954)
    val DeckBCyan = Color(0xFF3D91F4)
    val FilterAmber = Color(0xFFE89B3C)
    val MuteRed = Color(0xFFE25555)
    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFFB3B3B3)
    val TextMuted = Color(0xFF727272)
}

@Composable
fun rememberPlaylistMixEnabled(playlistUri: String): Boolean {
    val context = LocalContext.current
    remember(context) { PlaylistMixRepository.ensureInitialized(context) }
    val enabledSet by PlaylistMixRepository.enabledPlaylists.collectAsState()
    val normId = remember(playlistUri) { TrackTransitionConfig.normalizePlaylistKey(playlistUri) }
    return enabledSet.contains(normId)
}

/**
 * Sleek Mix Mode pill toggle placed in the playlist header action row (Classic and Immersive).
 * Uses `R.drawable.ic_mix_wave_toggle` exclusively with zero text symbols.
 */
@Composable
fun PlaylistMixHeaderButton(
    playlistUri: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val enabled = rememberPlaylistMixEnabled(playlistUri)
    val bgColor by animateColorAsState(
        targetValue = if (enabled) MixPalette.DeckAGreen.copy(alpha = 0.18f) else MixPalette.ControlTrack,
        animationSpec = tween(180),
        label = "mixBtnBg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (enabled) MixPalette.DeckAGreen else MixPalette.HairlineBorder,
        animationSpec = tween(180),
        label = "mixBtnBorder",
    )
    val contentColor by animateColorAsState(
        targetValue = if (enabled) MixPalette.DeckAGreen else MixPalette.TextPrimary,
        animationSpec = tween(180),
        label = "mixBtnContent",
    )
    val pillShape = RoundedCornerShape(50)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .height(34.dp)
            .clip(pillShape)
            .background(bgColor)
            .border(1.dp, borderColor, pillShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                val nextState = !enabled
                Haptics.toggle(nextState)
                PlaylistMixRepository.setMixEnabled(context, playlistUri, nextState)
                if (nextState) {
                    PlaylistMixRepository.activePlaylistId = TrackTransitionConfig.normalizePlaylistKey(playlistUri)
                }
            }
            .padding(horizontal = 12.dp),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_mix_wave_toggle),
            contentDescription = stringResource(R.string.playlist_mix_toggle),
            tint = contentColor,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = stringResource(R.string.playlist_mix_toggle),
            color = contentColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/**
 * Compact inter-track transition connector pill rendered between Track `i` and Track `i + 1`
 * when Playlist Mix Mode is active. Uses `Canvas` separator dots and custom vector drawables.
 */
@Composable
fun PlaylistTransitionRowStrip(
    playlistUri: String,
    fromSong: SongsModel,
    toSong: SongsModel,
    onEditClick: () -> Unit,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
) {
    val transitions by PlaylistMixRepository.transitions.collectAsState()
    val analysisTick by BeatGridAnalyzer.analysisVersion.collectAsState()

    val fromId = fromSong.spotifyTrackId.ifEmpty { fromSong.id.toString() }
    val toId = toSong.spotifyTrackId.ifEmpty { toSong.id.toString() }
    val pairKey = remember(playlistUri, fromId, toId) {
        TrackTransitionConfig.pairKey(playlistUri, fromId, toId)
    }
    val gridA = remember(fromId, fromSong.durationMs, analysisTick) {
        BeatGridAnalyzer.getOrEstimate(fromId, fromSong.durationMs.toLong().coerceAtLeast(30_000L))
    }
    val gridB = remember(toId, toSong.durationMs, analysisTick) {
        BeatGridAnalyzer.getOrEstimate(toId, toSong.durationMs.toLong().coerceAtLeast(30_000L))
    }
    val config = remember(transitions, pairKey, gridA.bpm, gridB.bpm) {
        transitions[pairKey]?.normalized(gridA.bpm, gridB.bpm)
            ?: TrackTransitionConfig.defaultFor(playlistUri, fromId, toId, gridA.bpm, gridB.bpm)
    }

    val isCustom = config.customEdited || transitions.containsKey(pairKey)
    val styleLabel = styleDisplayResource(config.transitionStyle, gridA.bpm, gridB.bpm)
    val durationLabel = remember(config.overlapDurationMs) {
        String.format(Locale.US, "%.1fs", config.overlapDurationMs.toFloat() / 1000.0f)
    }
    val bpmLabel = remember(gridA.bpm) {
        "${gridA.bpm.roundToInt()} BPM"
    }
    val pillShape = RoundedCornerShape(50)
    val accentTint = if (isCustom) MixPalette.DeckAGreen else MixPalette.TextSecondary

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(contentPadding),
        contentAlignment = Alignment.CenterStart,
    ) {
        // Vertical hairline connector bridging Track i and Track i+1 behind the pill
        Canvas(
            modifier = Modifier
                .padding(start = 24.dp)
                .width(2.dp)
                .height(32.dp),
        ) {
            drawLine(
                color = MixPalette.HairlineBorder,
                start = Offset(size.width * 0.5f, 0f),
                end = Offset(size.width * 0.5f, size.height),
                strokeWidth = 1.dp.toPx(),
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .padding(start = 12.dp)
                .height(28.dp)
                .clip(pillShape)
                .background(MixPalette.ElevatedSurface)
                .border(
                    width = 1.dp,
                    color = if (isCustom) MixPalette.DeckAGreen.copy(alpha = 0.55f) else MixPalette.HairlineBorder,
                    shape = pillShape,
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {
                    Haptics.tap()
                    onEditClick()
                }
                .padding(horizontal = 10.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_mix_bass_swap),
                contentDescription = null,
                tint = accentTint,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = styleLabel,
                color = if (isCustom) MixPalette.TextPrimary else MixPalette.TextSecondary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            MixCanvasDot()
            Text(
                text = durationLabel,
                color = MixPalette.TextSecondary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            MixCanvasDot()
            Text(
                text = bpmLabel,
                color = MixPalette.DeckBCyan,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            Spacer(Modifier.width(5.dp))
            Icon(
                painter = painterResource(R.drawable.ic_mix_chevron_right),
                contentDescription = null,
                tint = MixPalette.TextMuted,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

/** Pure `Canvas` geometric separator dot (`drawCircle`) replacing any text bullet glyph. */
@Composable
internal fun MixCanvasDot(
    color: Color = MixPalette.TextMuted,
) {
    Canvas(
        modifier = Modifier
            .padding(horizontal = 6.dp)
            .size(3.dp),
    ) {
        drawCircle(
            color = color,
            radius = size.minDimension * 0.5f,
            center = Offset(size.width * 0.5f, size.height * 0.5f),
        )
    }
}

@Composable
internal fun styleDisplayResource(
    style: TransitionStyle,
    bpmA: Float? = null,
    bpmB: Float? = null,
): String = when (style) {
    TransitionStyle.AUTO -> {
        val resolved = TransitionPresets.resolveEffectiveStyle(style, bpmA, bpmB)
        val suffix = if (resolved == TransitionStyle.BASS_SWAP) {
            stringResource(R.string.playlist_mix_style_bass_swap)
        } else {
            stringResource(R.string.playlist_mix_style_smooth_blend)
        }
        "${stringResource(R.string.playlist_mix_style_auto)} ($suffix)"
    }
    TransitionStyle.BASS_SWAP -> stringResource(R.string.playlist_mix_style_bass_swap)
    TransitionStyle.SMOOTH_BLEND -> stringResource(R.string.playlist_mix_style_smooth_blend)
    TransitionStyle.RISE -> stringResource(R.string.playlist_mix_style_rise)
    TransitionStyle.FADE -> stringResource(R.string.playlist_mix_style_fade)
    TransitionStyle.FILTER_SWEEP -> stringResource(R.string.playlist_mix_style_filter_sweep)
    TransitionStyle.HARD_CUT -> stringResource(R.string.playlist_mix_style_hard_cut)
}

internal data class EditingTransitionPair(
    val fromSong: SongsModel,
    val toSong: SongsModel,
)
