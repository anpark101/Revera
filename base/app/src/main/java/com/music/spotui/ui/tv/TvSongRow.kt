/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.tv

import androidx.compose.runtime.Composable
import com.music.spotui.data.entity.SongsModel

/**
 * Convenience 3-argument overload forwarding to BitChord's tvOS [TvSongRow] in `TvParts.kt`.
 */
@Composable
internal fun TvSongRow(s: SongsModel, number: Int?, onClick: () -> Unit) {
    TvSongRow(song = s, index = number, onClick = onClick)
}
