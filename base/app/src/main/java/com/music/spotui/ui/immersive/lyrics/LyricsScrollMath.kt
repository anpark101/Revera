/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.immersive.lyrics

/**
 * Computes the exact scroll delta (in pixels) needed to bring an item at [itemOffset] with height [itemSize]
 * to its target slot inside a `LazyColumn` whose visible bounds are `[viewportStartOffset, viewportEndOffset]`.
 *
 * In Compose `LazyColumn`, `visibleItemsInfo[i].offset` is measured relative to the start of content
 * *after* `beforeContentPadding` (`viewportStartOffset == -beforeContentPadding`), so the visual center
 * of the viewport in item-offset coordinates is `(viewportStartOffset + viewportEndOffset) / 2f`.
 */
internal fun computeLyricsScrollDelta(
    centerFocus: Boolean,
    viewportStartOffset: Int,
    viewportEndOffset: Int,
    itemOffset: Int,
    itemSize: Int,
): Float {
    if (!centerFocus) return itemOffset.toFloat()
    val visibleHeight = (viewportEndOffset - viewportStartOffset).coerceAtLeast(1)
    val viewportCenter = (viewportStartOffset + viewportEndOffset) / 2f
    val centeredTop = viewportCenter - itemSize / 2f
    val minTop = viewportStartOffset + visibleHeight * 0.08f
    val targetTop = if (itemSize > visibleHeight * 0.78f) maxOf(centeredTop, minTop) else centeredTop
    return itemOffset - targetTop
}

/**
 * Computes the `scrollOffset` for `scrollToItem` / `animateScrollToItem` (`itemOffset == -scrollOffset`)
 * before the target item is measured in `visibleItemsInfo`.
 */
internal fun computeInitialLyricsScrollOffset(
    centerFocus: Boolean,
    viewportStartOffset: Int,
    viewportEndOffset: Int,
    estimatedItemSize: Int,
): Int {
    if (!centerFocus) return 0
    val viewportCenter = (viewportStartOffset + viewportEndOffset) / 2
    return estimatedItemSize / 2 - viewportCenter
}
