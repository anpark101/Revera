/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.tv

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.myspoti.engine.R
import com.music.spotui.ui.components.rememberLyricsAppearance

internal fun nextTvLyricsPercent(current: Int): Int =
    listOf(100, 125, 150, 175, 200).firstOrNull { it > current } ?: 100

internal fun cycleTvLyricsSize(context: Context, current: Int) {
    context.getSharedPreferences("settings_prefs", Context.MODE_PRIVATE).edit()
        .putInt("tv_lyrics_text_percent", nextTvLyricsPercent(current)).apply()
}

@Composable
internal fun TvLyricsSizeButton() {
    val context = LocalContext.current
    val appearance = rememberLyricsAppearance(tvMode = true)
    val description = stringResource(R.string.tv_lyrics_size_value, appearance.percent)
    TvPillButton(Icons.Default.FormatSize, "${appearance.percent}%", filled = false,
        modifier = Modifier.semantics { contentDescription = description }) {
        cycleTvLyricsSize(context, appearance.percent)
    }
}
