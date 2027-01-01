/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.mix

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.bumptech.glide.integration.compose.placeholder
import app.myspoti.engine.R
import com.music.spotui.automix.BassSwapTransitionEngine
import com.music.spotui.automix.BeatGridAnalyzer
import com.music.spotui.automix.PlaylistMixRepository
import com.music.spotui.automix.TrackTransitionConfig
import com.music.spotui.automix.TransitionPresets
import com.music.spotui.automix.TransitionStyle
import com.music.spotui.automix.TransitionTimingMath
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.di.Haptics
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalGlideComposeApi::class)
@Composable
fun TransitionEditorSheet(
    playlistUri: String,
    fromSong: SongsModel,
    toSong: SongsModel,
    allPlaylistTrackIds: List<String>,
    onTriggerPreviewPlay: (SongsModel) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val analysisTick by BeatGridAnalyzer.analysisVersion.collectAsState()
    val previewState by BassSwapTransitionEngine.previewState.collectAsState()
    val liveOverlap by BassSwapTransitionEngine.liveOverlap.collectAsState()

    val fromId = fromSong.spotifyTrackId.ifEmpty { fromSong.id.toString() }
    val toId = toSong.spotifyTrackId.ifEmpty { toSong.id.toString() }
    val durAMs = fromSong.durationMs.toLong().takeIf { it > 8_000L } ?: 180_000L
    val durBMs = toSong.durationMs.toLong().takeIf { it > 8_000L } ?: 180_000L

    val gridA = remember(fromId, durAMs, analysisTick) { BeatGridAnalyzer.getOrEstimate(fromId, durAMs) }
    val gridB = remember(toId, durBMs, analysisTick) { BeatGridAnalyzer.getOrEstimate(toId, durBMs) }

    var workingConfig by remember(playlistUri, fromId, toId) {
        mutableStateOf(
            PlaylistMixRepository.getOrDefaultConfig(playlistUri, fromId, toId, gridA.bpm, gridB.bpm),
        )
    }
    var selectedTab by remember { mutableStateOf(EditorCurveTab.BASS) }

    fun commitConfig(next: TrackTransitionConfig) {
        val normalized = next.normalized(gridA.bpm, gridB.bpm)
        workingConfig = normalized
        PlaylistMixRepository.saveConfig(context, normalized)
        BassSwapTransitionEngine.updateLiveEditorConfig(normalized)
    }

    LaunchedEffect(workingConfig) {
        BassSwapTransitionEngine.updateLiveEditorConfig(workingConfig)
    }
    DisposableEffect(Unit) {
        onDispose {
            BassSwapTransitionEngine.stopPreview(pauseAudio = false)
        }
    }

    val pairKey = remember(playlistUri, fromId, toId) {
        TrackTransitionConfig.pairKey(playlistUri, fromId, toId)
    }
    val isPreviewingThisPair = previewState.active && previewState.pairKey == pairKey
    val activePlayhead: Float? = when {
        isPreviewingThisPair -> previewState.normalizedProgress.coerceIn(0.0f, 1.0f)
        liveOverlap != null &&
            liveOverlap?.fromTrackId == TrackTransitionConfig.normalizeTrackKey(fromId) &&
            liveOverlap?.toTrackId == TrackTransitionConfig.normalizeTrackKey(toId) -> liveOverlap?.progress
        else -> null
    }

    ModalBottomSheet(
        onDismissRequest = {
            BassSwapTransitionEngine.stopPreview(pauseAudio = false)
            onDismiss()
        },
        sheetState = sheetState,
        containerColor = MixPalette.CanvasBg,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 4.dp)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(MixPalette.HairlineBorder),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.playlist_mix_editor_title),
                    color = MixPalette.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MixPillChip(
                        label = stringResource(R.string.playlist_mix_bpm_sync),
                        iconRes = R.drawable.ic_mix_bpm_sync,
                        selected = workingConfig.bpmSyncEnabled,
                        accentColor = MixPalette.DeckAGreen,
                        onClick = {
                            Haptics.toggle(!workingConfig.bpmSyncEnabled)
                            commitConfig(workingConfig.copy(bpmSyncEnabled = !workingConfig.bpmSyncEnabled, customEdited = true))
                        },
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(50))
                            .background(MixPalette.ControlTrack)
                            .clickable { onDismiss() },
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_mix_close),
                            contentDescription = stringResource(R.string.playlist_mix_close),
                            tint = MixPalette.TextSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            val (speedRatio, syncedLock) = TransitionTimingMath.computeTempoSyncRatio(
                gridA.bpm,
                gridB.bpm,
                workingConfig.bpmSyncEnabled,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                DeckHeaderCard(
                    song = fromSong,
                    deckTag = "DECK A",
                    bpmText = String.format(Locale.US, "%.1f BPM", gridA.bpm),
                    accent = MixPalette.DeckAGreen,
                    modifier = Modifier.weight(1f),
                )
                DeckHeaderCard(
                    song = toSong,
                    deckTag = "DECK B",
                    bpmText = if (syncedLock) {
                        String.format(Locale.US, "%.1f BPM (%.2fx)", gridB.bpm * speedRatio, speedRatio)
                    } else {
                        String.format(Locale.US, "%.1f BPM", gridB.bpm)
                    },
                    accent = MixPalette.DeckBCyan,
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(Modifier.height(12.dp))

            DualWaveformOverlapCanvas(
                config = workingConfig,
                gridA = gridA,
                gridB = gridB,
                durationAMs = durAMs,
                durationBMs = durBMs,
                playheadProgress = activePlayhead,
                onCuePointsChanged = { newCueOut, newCueIn ->
                    commitConfig(
                        workingConfig.copy(
                            deckACueOutMs = newCueOut,
                            deckBCueInMs = newCueIn,
                            customEdited = true,
                        ),
                    )
                },
            )

            Spacer(Modifier.height(10.dp))

            OverlapDurationBarRow(
                config = workingConfig,
                bpmA = gridA.bpm,
                onSelectBars = { bars ->
                    Haptics.tap()
                    val newMs = TransitionTimingMath.barsToDurationMs(bars, gridA.bpm)
                    val newCueOut = workingConfig.deckACueOutMs.coerceAtLeast(newMs)
                    commitConfig(
                        workingConfig.copy(
                            overlapBars = bars,
                            overlapDurationMs = newMs,
                            deckACueOutMs = newCueOut,
                            customEdited = true,
                        ),
                    )
                },
                onFineDurationMs = { ms ->
                    val clamped = ms.coerceIn(TrackTransitionConfig.MIN_OVERLAP_MS, TrackTransitionConfig.MAX_OVERLAP_MS)
                    val bars = TransitionTimingMath.nearestStandardBars(clamped, gridA.bpm)
                    commitConfig(
                        workingConfig.copy(
                            overlapDurationMs = clamped,
                            overlapBars = bars,
                            deckACueOutMs = workingConfig.deckACueOutMs.coerceAtLeast(clamped),
                            customEdited = true,
                        ),
                    )
                },
            )

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (preset in TransitionStyle.entries) {
                    val label = styleDisplayResource(preset, gridA.bpm, gridB.bpm)
                    MixPillChip(
                        label = label,
                        iconRes = if (preset == TransitionStyle.BASS_SWAP) R.drawable.ic_mix_bass_swap else null,
                        selected = workingConfig.transitionStyle == preset,
                        accentColor = MixPalette.DeckAGreen,
                        onClick = {
                            Haptics.tap()
                            val updated = TransitionPresets.applyStyle(workingConfig, preset, gridA.bpm, gridB.bpm)
                                .copy(customEdited = true)
                            commitConfig(updated)
                        },
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MixPillChip(
                    label = stringResource(R.string.playlist_mix_tab_volume),
                    iconRes = R.drawable.ic_mix_curve_volume,
                    selected = selectedTab == EditorCurveTab.VOLUME,
                    accentColor = MixPalette.DeckBCyan,
                    onClick = { Haptics.tap(); selectedTab = EditorCurveTab.VOLUME },
                )
                MixPillChip(
                    label = stringResource(R.string.playlist_mix_tab_bass),
                    iconRes = R.drawable.ic_mix_curve_bass,
                    selected = selectedTab == EditorCurveTab.BASS,
                    accentColor = MixPalette.FilterAmber,
                    onClick = { Haptics.tap(); selectedTab = EditorCurveTab.BASS },
                )
                MixPillChip(
                    label = stringResource(R.string.playlist_mix_tab_filter),
                    iconRes = R.drawable.ic_mix_curve_filter,
                    selected = selectedTab == EditorCurveTab.FILTER,
                    accentColor = MixPalette.FilterAmber,
                    onClick = { Haptics.tap(); selectedTab = EditorCurveTab.FILTER },
                )
                MixPillChip(
                    label = stringResource(R.string.playlist_mix_tab_stems),
                    iconRes = R.drawable.ic_mix_stem_melody,
                    selected = selectedTab == EditorCurveTab.STEMS,
                    accentColor = MixPalette.DeckAGreen,
                    onClick = { Haptics.tap(); selectedTab = EditorCurveTab.STEMS },
                )
            }

            Spacer(Modifier.height(10.dp))

            if (selectedTab == EditorCurveTab.STEMS) {
                FourStemMixerGrid(
                    stemSettings = workingConfig.stemSettings,
                    onStemUpdated = { type, updatedChannel ->
                        val nextMap = workingConfig.stemSettings.toMutableMap()
                        nextMap[type] = updatedChannel
                        commitConfig(workingConfig.copy(stemSettings = nextMap, customEdited = true))
                    },
                )
            } else {
                InteractiveAutomationCurveCanvas(
                    tab = selectedTab,
                    config = workingConfig,
                    onConfigEdited = ::commitConfig,
                )
            }

            Spacer(Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(50))
                        .background(if (isPreviewingThisPair) MixPalette.DeckBCyan else MixPalette.DeckAGreen)
                        .clickable {
                            Haptics.confirm()
                            BassSwapTransitionEngine.togglePreview(
                                fromSong = fromSong,
                                toSong = toSong,
                                config = workingConfig,
                                onTriggerPlaylistPairPlay = { onTriggerPreviewPlay(fromSong) },
                            )
                        }
                        .padding(horizontal = 14.dp),
                ) {
                    Icon(
                        painter = painterResource(
                            if (isPreviewingThisPair) R.drawable.ic_mix_preview_pause else R.drawable.ic_mix_preview_play,
                        ),
                        contentDescription = null,
                        tint = Color.Black,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(
                            if (isPreviewingThisPair) R.string.playlist_mix_preview_stop else R.string.playlist_mix_preview,
                        ),
                        color = Color.Black,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }

                FooterIconActionButton(
                    label = stringResource(R.string.playlist_mix_reset),
                    iconRes = R.drawable.ic_mix_reset,
                    onClick = {
                        Haptics.tap()
                        PlaylistMixRepository.resetConfig(context, playlistUri, fromId, toId)
                        workingConfig = TrackTransitionConfig.defaultFor(playlistUri, fromId, toId, gridA.bpm, gridB.bpm)
                        Toast.makeText(context, R.string.playlist_mix_reset_done, Toast.LENGTH_SHORT).show()
                    },
                )

                FooterIconActionButton(
                    label = stringResource(R.string.playlist_mix_apply_all),
                    iconRes = R.drawable.ic_mix_apply_all,
                    onClick = {
                        Haptics.confirm()
                        PlaylistMixRepository.applyToAllPairs(context, playlistUri, allPlaylistTrackIds, workingConfig)
                        Toast.makeText(context, R.string.playlist_mix_applied_all, Toast.LENGTH_SHORT).show()
                    },
                )
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun DeckHeaderCard(
    song: SongsModel,
    deckTag: String,
    bpmText: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(shape)
            .background(MixPalette.ElevatedSurface)
            .border(1.dp, accent.copy(alpha = 0.40f), shape)
            .padding(8.dp),
    ) {
        GlideImage(
            model = song.coverUri,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            failure = placeholder(R.drawable.placeholder),
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(8.dp)),
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = deckTag,
                color = accent,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Text(
                text = song.title,
                color = MixPalette.TextPrimary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = song.singer,
                color = MixPalette.TextSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = bpmText,
                color = accent,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}
