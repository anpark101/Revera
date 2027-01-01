/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.mix

import android.widget.Toast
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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import com.music.spotui.automix.BeatGridAnalyzer
import com.music.spotui.automix.CamelotWheel
import com.music.spotui.automix.PlaylistMixRepository
import com.music.spotui.automix.TrackTransitionConfig
import com.music.spotui.automix.TransitionPresets
import com.music.spotui.automix.TransitionStyle
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.di.Haptics
import java.util.Locale
import kotlin.math.roundToInt

/** Spotify Mix + BitChord dark-surface DJ palette tokens. */
internal object MixPalette {
    val SheetBackground = Color(0xFF121212)
    val CanvasBg = Color(0xFF121212)
    val ElevatedSurface = Color(0xFF181818)
    val ControlTrack = Color(0xFF242424)
    val HairlineBorder = Color(0xFF2E2E2E)
    val DownbeatGrid = Color(0xFF3E3E3E)
    val DeckAGreen = Color(0xFF1DB954)
    val DeckBCyan = Color(0xFF2DE2E6)
    val BassSwapCoral = Color(0xFFFF6B35)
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
 * Stadium-shaped Spotify-style `"Mix"` toggle button (`height = 36.dp`, `RoundedCornerShape(50)`).
 * Uses `R.drawable.ic_mix_wave_toggle` exclusively with zero Unicode symbols.
 */
@Composable
fun PlaylistMixHeaderButton(
    playlistUri: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val enabled = rememberPlaylistMixEnabled(playlistUri)
    val bgColor by animateColorAsState(
        targetValue = if (enabled) MixPalette.DeckAGreen.copy(alpha = 0.20f) else MixPalette.ControlTrack,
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
            .height(36.dp)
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
            }
            .padding(horizontal = 14.dp),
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
            softWrap = false,
        )
    }
}

/**
 * Slim active Mix sub-bar displayed above the playlist rows when Mix Mode is ON:
 * triggers lazy bounded background BPM/Camelot analysis and offers `"Auto-Mix All"`.
 */
@Composable
fun PlaylistMixActiveBar(
    playlistUri: String,
    songs: List<SongsModel>,
    modifier: Modifier = Modifier,
) {
    if (songs.size < 2) return
    val context = LocalContext.current
    LaunchedEffect(playlistUri, songs.size) {
        BeatGridAnalyzer.requestLazyAnalysis(songs)
    }

    val barShape = RoundedCornerShape(12.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(barShape)
            .background(MixPalette.ElevatedSurface)
            .border(1.dp, MixPalette.DeckAGreen.copy(alpha = 0.35f), barShape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_mix_wave_toggle),
                contentDescription = null,
                tint = MixPalette.DeckAGreen,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.playlist_mix_active_label),
                color = MixPalette.DeckAGreen,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
            )
            MixCanvasDot()
            Text(
                text = "${songs.size - 1} pairs",
                color = MixPalette.TextSecondary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }

        val pillShape = RoundedCornerShape(50)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .height(28.dp)
                .clip(pillShape)
                .background(MixPalette.ControlTrack)
                .border(1.dp, MixPalette.HairlineBorder, pillShape)
                .clickable {
                    Haptics.confirm()
                    PlaylistMixRepository.autoMixAllPairs(context, playlistUri, songs)
                    Toast.makeText(context, R.string.playlist_mix_auto_mixed_all, Toast.LENGTH_SHORT).show()
                }
                .padding(horizontal = 10.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_mix_apply_all),
                contentDescription = null,
                tint = MixPalette.DeckBCyan,
                modifier = Modifier.size(13.dp),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = stringResource(R.string.playlist_mix_auto_mix_all),
                color = MixPalette.TextPrimary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/**
 * Inter-track Spotify Mix connector row rendered between Track `i` and Track `i + 1` when Mix Mode is ON:
 * displays `[ ic_mix_bass_swap  Bass Swap  (dot)  8 Bars  ic_mix_chevron_right ]` on the left and
 * outgoing BPM + Camelot harmonic badge (`124 BPM`, `Canvas` dot, `8A`) on the right.
 */
@Composable
fun PlaylistTransitionRowStrip(
    playlistUri: String,
    fromSong: SongsModel,
    toSong: SongsModel,
    onEditClick: () -> Unit,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 3.dp),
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
    val barsLabel = remember(config.overlapBars) { "${config.overlapBars} Bars" }
    val bpmLabel = remember(gridA.bpm) { "${gridA.bpm.roundToInt()} BPM" }
    val harmonic = remember(gridA.camelotKey, gridB.camelotKey) {
        CamelotWheel.isHarmonicallyCompatible(gridA.camelotKey, gridB.camelotKey)
    }
    val pillShape = RoundedCornerShape(50)
    val accentTint = if (isCustom) MixPalette.DeckAGreen else MixPalette.TextSecondary

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .padding(contentPadding),
    ) {
        Box(contentAlignment = Alignment.CenterStart) {
            Canvas(
                modifier = Modifier
                    .padding(start = 22.dp)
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
                    .padding(start = 10.dp)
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
                    painter = painterResource(transitionStyleIconRes(config.transitionStyle)),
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
                    softWrap = false,
                )
                MixCanvasDot()
                Text(
                    text = barsLabel,
                    color = MixPalette.TextSecondary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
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

        // Right-aligned Spotify Mix track BPM + Camelot Key badge (`124 BPM`, `Canvas` dot, `8A`)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .height(24.dp)
                .clip(pillShape)
                .background(MixPalette.ControlTrack.copy(alpha = 0.72f))
                .padding(horizontal = 8.dp),
        ) {
            Text(
                text = bpmLabel,
                color = MixPalette.TextSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
            )
            MixCanvasDot()
            Text(
                text = gridA.camelotKey,
                color = if (harmonic) MixPalette.DeckAGreen else MixPalette.DeckBCyan,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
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
            .padding(horizontal = 5.dp)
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
    TransitionStyle.CUSTOM -> stringResource(R.string.playlist_mix_style_custom)
}

internal fun transitionStyleIconRes(style: TransitionStyle): Int = when (style) {
    TransitionStyle.AUTO -> R.drawable.ic_mix_wave_toggle
    TransitionStyle.BASS_SWAP -> R.drawable.ic_mix_bass_swap
    TransitionStyle.SMOOTH_BLEND -> R.drawable.ic_mix_curve_volume
    TransitionStyle.RISE -> R.drawable.ic_mix_curve_bass
    TransitionStyle.FADE -> R.drawable.ic_mix_curve_volume
    TransitionStyle.FILTER_SWEEP -> R.drawable.ic_mix_curve_filter
    TransitionStyle.HARD_CUT -> R.drawable.ic_mix_drag_handle
    TransitionStyle.CUSTOM -> R.drawable.ic_mix_curve_bass
}

data class EditingTransitionPair(
    val fromSong: SongsModel,
    val toSong: SongsModel,
)
