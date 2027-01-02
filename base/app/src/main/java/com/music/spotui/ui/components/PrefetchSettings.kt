package com.music.spotui.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import com.music.spotui.data.preferences.PrefetchMode
import com.music.spotui.data.preferences.PrefetchPref
import com.music.spotui.data.preferences.PreloadMode
import com.music.spotui.data.preferences.PreloadModePref
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText
import com.music.spotui.ui.theme.tone

@Composable
internal fun preloadModeTitle(mode: PreloadMode): String = when (mode) {
    PreloadMode.LATE_30S_STANDARD -> stringResource(R.string.preload_mode_late_30s_title)
    PreloadMode.INSTANT_NO_PRELOAD -> stringResource(R.string.preload_mode_instant_title)
    PreloadMode.PRE_ARMED_MIX -> stringResource(R.string.preload_mode_pre_armed_title)
}

@Composable
internal fun preloadModeShortLabel(mode: PreloadMode): String = when (mode) {
    PreloadMode.LATE_30S_STANDARD -> stringResource(R.string.preload_mode_late_30s_short)
    PreloadMode.INSTANT_NO_PRELOAD -> stringResource(R.string.preload_mode_instant_short)
    PreloadMode.PRE_ARMED_MIX -> stringResource(R.string.preload_mode_pre_armed_short)
}

@Composable
internal fun preloadModeDetail(mode: PreloadMode): String = when (mode) {
    PreloadMode.LATE_30S_STANDARD -> stringResource(R.string.preload_mode_late_30s_detail)
    PreloadMode.INSTANT_NO_PRELOAD -> stringResource(R.string.preload_mode_instant_detail)
    PreloadMode.PRE_ARMED_MIX -> stringResource(R.string.preload_mode_pre_armed_detail)
}

@Composable
internal fun prefetchModeLabel(mode: PrefetchMode): String = when (mode) {
    PrefetchMode.OFF -> stringResource(R.string.settings_prefetch_mode_off)
    PrefetchMode.WIFI_ONLY -> stringResource(R.string.settings_prefetch_mode_wifi)
    PrefetchMode.ALWAYS -> stringResource(R.string.settings_prefetch_mode_always)
}

@Composable
internal fun prefetchDepthLabel(depth: Int): String = when (depth) {
    1 -> stringResource(R.string.settings_prefetch_depth_one)
    else -> stringResource(R.string.settings_prefetch_depth_many, depth)
}

/** Compact summary shown on settings links. */
@Composable
internal fun prefetchSummary(): String {
    val preload = PreloadModePref.mode
    return preloadModeShortLabel(preload)
}

/** Classic Settings controls for 3-Mode Song Preloading and network lookahead policy. */
@Composable
internal fun ClassicPrefetchSettings() {
    val ctx = LocalContext.current
    val preloadMode = PreloadModePref.mode
    val mode = PrefetchPref.mode
    val depth = PrefetchPref.depth
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
        Text(stringResource(R.string.settings_preload_mode_title), color = AppText, fontSize = 16.sp)
        Text(
            stringResource(R.string.settings_preload_mode_detail),
            color = AppMuted,
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 2.dp),
        )
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 10.dp),
        ) {
            for (choice in PreloadMode.entries) {
                val selected = preloadMode == choice
                val cardShape = RoundedCornerShape(12.dp)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(cardShape)
                        .background(if (selected) AppAccent.copy(alpha = 0.16f) else tone(0xFF222222))
                        .border(
                            width = 1.dp,
                            color = if (selected) AppAccent else Color.White.copy(alpha = 0.08f),
                            shape = cardShape,
                        )
                        .clickable { PreloadModePref.setMode(ctx, choice) }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = preloadModeTitle(choice),
                        color = if (selected) AppAccent else AppText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = preloadModeDetail(choice),
                        color = AppMuted,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }
        }
        if (preloadMode != PreloadMode.INSTANT_NO_PRELOAD) {
            Spacer(Modifier.height(14.dp))
            Text(stringResource(R.string.settings_prefetch_title), color = AppText, fontSize = 14.sp)
            Text(
                stringResource(R.string.settings_prefetch_detail),
                color = AppMuted,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 2.dp),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 8.dp),
            ) {
                for (choice in PrefetchMode.entries) {
                    val selected = mode == choice
                    Text(
                        prefetchModeLabel(choice),
                        color = if (selected) Color.Black else AppText,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (selected) AppAccent else tone(0xFF2A2A2A))
                            .clickable { PrefetchPref.setMode(ctx, choice) }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
            if (mode != PrefetchMode.OFF) {
                Text(
                    stringResource(R.string.settings_prefetch_depth_title),
                    color = AppMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 10.dp),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 6.dp),
                ) {
                    for (count in PrefetchPref.DEPTH_CHOICES) {
                        val selected = depth == count
                        Text(
                            prefetchDepthLabel(count),
                            color = if (selected) Color.Black else AppText,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (selected) AppAccent else tone(0xFF2A2A2A))
                                .clickable { PrefetchPref.setDepth(ctx, count) }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}
