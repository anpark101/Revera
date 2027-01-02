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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import com.music.spotui.automix.BassSwapTransitionEngine
import com.music.spotui.automix.BeatGridAnalyzer
import com.music.spotui.automix.PlaylistMixRepository
import com.music.spotui.automix.TrackTransitionConfig
import com.music.spotui.automix.TransitionPresets
import com.music.spotui.automix.TransitionPreviewPlayer
import com.music.spotui.automix.TransitionStyle
import com.music.spotui.automix.TransitionTimingMath
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.di.Haptics

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransitionEditorSheet(
    playlistUri: String,
    fromSong: SongsModel,
    toSong: SongsModel,
    allPlaylistSongs: List<SongsModel>,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var isDraggingControl by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target ->
            if (isDraggingControl && target == SheetValue.Hidden) false else true
        },
    )
    val transitions by PlaylistMixRepository.transitions.collectAsState()
    val analysisTick by BeatGridAnalyzer.analysisVersion.collectAsState()
    val activePreviewPair by TransitionPreviewPlayer.activePairKey.collectAsState()
    val isPlayingPreviewGlobal by TransitionPreviewPlayer.isPlayingPreview.collectAsState()
    val liveOverlap by BassSwapTransitionEngine.liveOverlap.collectAsState()

    val fromId = fromSong.spotifyTrackId.ifEmpty { fromSong.id.toString() }
    val toId = toSong.spotifyTrackId.ifEmpty { toSong.id.toString() }
    val pairKey = remember(playlistUri, fromId, toId) {
        TrackTransitionConfig.pairKey(playlistUri, fromId, toId)
    }

    val durationAMs = fromSong.durationMs.toLong().takeIf { it > 6_000L } ?: 180_000L
    val durationBMs = toSong.durationMs.toLong().takeIf { it > 6_000L } ?: 180_000L
    val gridA = remember(fromId, durationAMs, analysisTick) { BeatGridAnalyzer.getOrEstimate(fromId, durationAMs) }
    val gridB = remember(toId, durationBMs, analysisTick) { BeatGridAnalyzer.getOrEstimate(toId, durationBMs) }

    val persistedConfig = remember(transitions, pairKey, gridA.bpm, gridB.bpm) {
        PlaylistMixRepository.getOrDefaultConfig(playlistUri, fromId, toId, gridA.bpm, gridB.bpm)
    }

    var draftConfig by remember(pairKey) { mutableStateOf(persistedConfig) }
    var hasDirtyEdits by remember(pairKey) { mutableStateOf(false) }
    var selectedTab by remember { mutableStateOf(EditorCurveTab.VOLUME) }

    LaunchedEffect(persistedConfig) {
        if (!hasDirtyEdits) {
            draftConfig = persistedConfig
            TransitionPreviewPlayer.updateDraftConfig(persistedConfig, cueShifted = false)
        }
    }

    LaunchedEffect(pairKey) {
        TransitionPreviewPlayer.preArmOnEditorOpen(
            playlistUri = playlistUri,
            fromSong = fromSong,
            toSong = toSong,
            config = draftConfig,
        )
    }

    DisposableEffect(pairKey) {
        onDispose { TransitionPreviewPlayer.releaseAll() }
    }

    fun updateDraft(next: TrackTransitionConfig, cueShifted: Boolean = false) {
        val norm = next.normalized(gridA.bpm, gridB.bpm)
        draftConfig = norm
        hasDirtyEdits = norm != persistedConfig
        TransitionPreviewPlayer.updateDraftConfig(norm, cueShifted = cueShifted)
    }

    fun saveAndApplyNow() {
        Haptics.confirm()
        val saved = draftConfig.copy(customEdited = true).normalized(gridA.bpm, gridB.bpm)
        draftConfig = saved
        PlaylistMixRepository.saveConfig(context, saved)
        TransitionPreviewPlayer.updateDraftConfig(saved, cueShifted = true)
        hasDirtyEdits = false
        Toast.makeText(context, R.string.playlist_mix_saved, Toast.LENGTH_SHORT).show()
    }

    val isPreviewPlaying = isPlayingPreviewGlobal && activePreviewPair == pairKey
    val isLiveOverlapActive = liveOverlap != null

    ModalBottomSheet(
        onDismissRequest = {
            TransitionPreviewPlayer.releaseAll()
            onDismiss()
        },
        sheetState = sheetState,
        containerColor = MixPalette.SheetBackground,
        contentColor = MixPalette.TextPrimary,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 4.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(MixPalette.HairlineBorder),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState(), enabled = !isDraggingControl)
                .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            EditorSheetHeaderBar(
                fromTitle = fromSong.title,
                toTitle = toSong.title,
                hasUnsavedChanges = hasDirtyEdits,
                onSave = ::saveAndApplyNow,
                onClose = {
                    TransitionPreviewPlayer.releaseAll()
                    onDismiss()
                },
            )

            Spacer(Modifier.height(12.dp))

            DualWaveformOverlapCard(
                fromSong = fromSong,
                toSong = toSong,
                config = draftConfig,
                gridA = gridA,
                gridB = gridB,
                durationAMs = durationAMs,
                durationBMs = durationBMs,
                selectedTab = selectedTab,
                isPreviewPlaying = isPreviewPlaying,
                isLivePlaybackActive = isLiveOverlapActive,
                playheadSecProvider = {
                    if (isPreviewPlaying) TransitionPreviewPlayer.currentTimelineSec
                    else BassSwapTransitionEngine.liveOverlapTimelineSec
                },
                onTogglePreview = {
                    Haptics.tap()
                    TransitionPreviewPlayer.togglePreview(playlistUri, fromSong, toSong, draftConfig)
                },
                onCuePointsChanged = { newCueOutMs, newCueInMs ->
                    updateDraft(
                        draftConfig.copy(deckACueOutMs = newCueOutMs, deckBCueInMs = newCueInMs, customEdited = true),
                        cueShifted = true,
                    )
                },
                onConfigCurveUpdated = { updated -> updateDraft(updated, cueShifted = false) },
                onInteractionActiveChanged = { active -> isDraggingControl = active },
            )

            Spacer(Modifier.height(14.dp))

            PresetCarouselRow(
                selectedStyle = draftConfig.transitionStyle,
                bpmA = gridA.bpm,
                bpmB = gridB.bpm,
                onSelectStyle = { style ->
                    Haptics.tap()
                    val styled = TransitionPresets.applyStyle(
                        base = draftConfig.copy(transitionStyle = style, customEdited = true),
                        style = style,
                        bpmA = gridA.bpm,
                        bpmB = gridB.bpm,
                    )
                    updateDraft(styled, cueShifted = false)
                },
            )

            Spacer(Modifier.height(12.dp))

            OverlapDurationBarRow(
                config = draftConfig,
                bpmA = gridA.bpm,
                bpmB = gridB.bpm,
                onSelectBars = { bars ->
                    Haptics.tap()
                    val newOverlapMs = TransitionTimingMath.barsToDurationMs(bars, gridA.bpm)
                    val deltaMs = newOverlapMs - draftConfig.overlapDurationMs
                    val adjustedCueOut = (draftConfig.deckACueOutMs + deltaMs).coerceIn(
                        newOverlapMs,
                        (durationAMs - 500L).coerceAtLeast(newOverlapMs),
                    )
                    updateDraft(
                        draftConfig.copy(overlapBars = bars, overlapDurationMs = newOverlapMs, deckACueOutMs = adjustedCueOut, customEdited = true),
                        cueShifted = true,
                    )
                },
                onFineDurationMs = { ms ->
                    val clamped = ms.coerceIn(TrackTransitionConfig.MIN_OVERLAP_MS, TrackTransitionConfig.MAX_OVERLAP_MS)
                    val bars = TransitionTimingMath.nearestStandardBars(clamped, gridA.bpm)
                    updateDraft(
                        draftConfig.copy(overlapBars = bars, overlapDurationMs = clamped, deckACueOutMs = draftConfig.deckACueOutMs.coerceAtLeast(clamped), customEdited = true),
                        cueShifted = true,
                    )
                },
                onToggleBpmSync = {
                    Haptics.tap()
                    updateDraft(draftConfig.copy(bpmSyncEnabled = !draftConfig.bpmSyncEnabled, customEdited = true), cueShifted = true)
                },
                onDragActiveChanged = { active -> isDraggingControl = active },
            )

            Spacer(Modifier.height(14.dp))

            EditorCurveTabRow(
                selectedTab = selectedTab,
                onSelectTab = { nextTab ->
                    Haptics.tap()
                    BassSwapTransitionEngine.clearImmediateSliderAudition()
                    selectedTab = nextTab
                },
            )

            Spacer(Modifier.height(10.dp))

            when (selectedTab) {
                EditorCurveTab.FULL_PREVIEW -> FullPreviewSummaryPanel(
                    config = draftConfig,
                    bpmA = gridA.bpm,
                    bpmB = gridB.bpm,
                )
                EditorCurveTab.VOLUME -> VolumeFaderPanel(
                    config = draftConfig,
                    onDragActiveChanged = { active -> isDraggingControl = active },
                    onConfigChanged = { updateDraft(it, cueShifted = false) },
                )
                EditorCurveTab.BASS -> BassSwapPanel(
                    config = draftConfig,
                    onDragActiveChanged = { active -> isDraggingControl = active },
                    onConfigChanged = { updateDraft(it, cueShifted = false) },
                )
                EditorCurveTab.FILTER -> FilterEffectsPanel(
                    config = draftConfig,
                    onDragActiveChanged = { active -> isDraggingControl = active },
                    onConfigChanged = { updateDraft(it, cueShifted = false) },
                )
            }

            Spacer(Modifier.height(16.dp))

            EditorFooterActionRow(
                isPreviewPlaying = isPreviewPlaying,
                hasUnsavedChanges = hasDirtyEdits,
                onPreviewClick = {
                    Haptics.tap()
                    TransitionPreviewPlayer.togglePreview(playlistUri, fromSong, toSong, draftConfig)
                },
                onSaveClick = ::saveAndApplyNow,
                onResetClick = {
                    Haptics.tap()
                    BassSwapTransitionEngine.clearImmediateSliderAudition()
                    PlaylistMixRepository.resetConfig(context, playlistUri, fromId, toId)
                    val freshDefault = TrackTransitionConfig.defaultFor(playlistUri, fromId, toId, gridA.bpm, gridB.bpm)
                    draftConfig = freshDefault
                    hasDirtyEdits = false
                    TransitionPreviewPlayer.updateDraftConfig(freshDefault, cueShifted = true)
                    Toast.makeText(context, R.string.playlist_mix_reset_done, Toast.LENGTH_SHORT).show()
                },
                onApplyAllClick = {
                    Haptics.confirm()
                    val saved = draftConfig.copy(customEdited = true).normalized(gridA.bpm, gridB.bpm)
                    PlaylistMixRepository.saveConfig(context, saved)
                    val ids = allPlaylistSongs.map { it.spotifyTrackId.ifEmpty { it.id.toString() } }
                    PlaylistMixRepository.applyToAllPairs(context, playlistUri, ids, saved)
                    hasDirtyEdits = false
                    Toast.makeText(context, R.string.playlist_mix_applied_all, Toast.LENGTH_SHORT).show()
                },
            )

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun EditorSheetHeaderBar(
    fromTitle: String,
    toTitle: String,
    hasUnsavedChanges: Boolean,
    onSave: () -> Unit,
    onClose: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.playlist_mix_editor_title),
                color = MixPalette.TextPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(fromTitle, color = MixPalette.DeckAGreen, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Icon(painterResource(R.drawable.ic_mix_chevron_right), contentDescription = null, tint = MixPalette.TextMuted, modifier = Modifier.padding(horizontal = 3.dp).size(13.dp))
                Text(toTitle, color = MixPalette.DeckBCyan, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            }
        }
        Spacer(Modifier.width(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val saveBg = if (hasUnsavedChanges) MixPalette.DeckAGreen else MixPalette.ControlTrack
            val saveText = if (hasUnsavedChanges) Color.Black else MixPalette.TextPrimary
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .height(34.dp)
                    .clip(RoundedCornerShape(50))
                    .background(saveBg)
                    .border(1.dp, if (hasUnsavedChanges) MixPalette.DeckAGreen else MixPalette.HairlineBorder, RoundedCornerShape(50))
                    .clickable(onClick = onSave)
                    .padding(horizontal = 13.dp),
            ) {
                Icon(painterResource(R.drawable.ic_mix_save), contentDescription = null, tint = saveText, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(5.dp))
                Text(stringResource(R.string.playlist_mix_save), color = saveText, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(34.dp).clip(CircleShape).background(MixPalette.ControlTrack).clickable(onClick = onClose),
            ) {
                Icon(painterResource(R.drawable.ic_mix_close), contentDescription = stringResource(R.string.playlist_mix_close), tint = MixPalette.TextPrimary, modifier = Modifier.size(17.dp))
            }
        }
    }
}

@Composable
private fun PresetCarouselRow(
    selectedStyle: TransitionStyle,
    bpmA: Float,
    bpmB: Float,
    onSelectStyle: (TransitionStyle) -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    ) {
        for (style in TransitionStyle.entries) {
            MixPillChip(
                label = styleDisplayResource(style, bpmA, bpmB),
                iconRes = transitionStyleIconRes(style),
                selected = style == selectedStyle,
                accentColor = when (style) {
                    TransitionStyle.BASS_SWAP -> MixPalette.BassOrangeA
                    TransitionStyle.FILTER_SWEEP -> MixPalette.FilterPurpleA
                    else -> MixPalette.DeckAGreen
                },
                onClick = { onSelectStyle(style) },
            )
        }
    }
}

@Composable
private fun EditorCurveTabRow(selectedTab: EditorCurveTab, onSelectTab: (EditorCurveTab) -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    ) {
        MixPillChip(stringResource(R.string.playlist_mix_tab_full_preview), R.drawable.ic_mix_full_preview, selectedTab == EditorCurveTab.FULL_PREVIEW, MixPalette.DeckBCyan) { onSelectTab(EditorCurveTab.FULL_PREVIEW) }
        MixPillChip(stringResource(R.string.playlist_mix_tab_volume), R.drawable.ic_mix_curve_volume, selectedTab == EditorCurveTab.VOLUME, MixPalette.DeckAGreen) { onSelectTab(EditorCurveTab.VOLUME) }
        MixPillChip(stringResource(R.string.playlist_mix_tab_bass), R.drawable.ic_mix_bass_swap, selectedTab == EditorCurveTab.BASS, MixPalette.BassOrangeA) { onSelectTab(EditorCurveTab.BASS) }
        MixPillChip(stringResource(R.string.playlist_mix_tab_filter), R.drawable.ic_mix_curve_filter, selectedTab == EditorCurveTab.FILTER, MixPalette.FilterPurpleA) { onSelectTab(EditorCurveTab.FILTER) }
    }
}

@Composable
private fun EditorFooterActionRow(
    isPreviewPlaying: Boolean,
    hasUnsavedChanges: Boolean,
    onPreviewClick: () -> Unit,
    onSaveClick: () -> Unit,
    onResetClick: () -> Unit,
    onApplyAllClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier
                .weight(1f)
                .height(42.dp)
                .clip(RoundedCornerShape(50))
                .background(if (isPreviewPlaying) MixPalette.DeckBCyan else MixPalette.DeckAGreen)
                .clickable(onClick = onPreviewClick)
                .padding(horizontal = 12.dp),
        ) {
            Icon(
                painter = painterResource(if (isPreviewPlaying) R.drawable.ic_mix_preview_pause else R.drawable.ic_mix_preview_play),
                contentDescription = null,
                tint = Color.Black,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = stringResource(if (isPreviewPlaying) R.string.playlist_mix_preview_stop else R.string.playlist_mix_preview),
                color = Color.Black,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
            )
        }
        FooterIconActionButton(
            label = stringResource(R.string.playlist_mix_save),
            iconRes = R.drawable.ic_mix_save,
            onClick = onSaveClick,
            highlighted = hasUnsavedChanges,
        )
        FooterIconActionButton(stringResource(R.string.playlist_mix_reset), R.drawable.ic_mix_reset, onResetClick)
        FooterIconActionButton(stringResource(R.string.playlist_mix_apply_all), R.drawable.ic_mix_apply_all, onApplyAllClick)
    }
}
