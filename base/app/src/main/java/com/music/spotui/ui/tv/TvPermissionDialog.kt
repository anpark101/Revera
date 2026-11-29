/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch

/** Remote-readable permissions; consent and actions never disappear below the viewport. */
@Composable
internal fun TvPermissionDialog(
    onDismissRequest: () -> Unit,
    icon: @Composable () -> Unit,
    title: @Composable () -> Unit,
    consent: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val stepPx = with(androidx.compose.ui.platform.LocalDensity.current) { 120.dp.roundToPx() }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    Dialog(onDismissRequest, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.widthIn(max = 760.dp).fillMaxWidth(0.9f).fillMaxHeight(0.92f)
                .background(TvBg, RoundedCornerShape(16.dp)).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { icon(); title() }
            Column(
                Modifier.weight(1f).fillMaxWidth()
                    .border(2.dp, if (focused) TvAccent else Color.Transparent, RoundedCornerShape(8.dp))
                    .focusRequester(focus).onFocusChanged { focused = it.hasFocus }
                    .onKeyEvent { event ->
                        val direction = when (event.key) {
                            Key.DirectionDown -> 1
                            Key.DirectionUp -> -1
                            else -> return@onKeyEvent false
                        }
                        if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                        val canScroll = if (direction > 0) scroll.canScrollForward else scroll.canScrollBackward
                        if (canScroll) scope.launch {
                            scroll.scrollTo((scroll.value + direction * stepPx).coerceIn(0, scroll.maxValue))
                        }
                        // At an edge, normal focus navigation reaches the consent/footer.
                        canScroll
                    }.verticalScroll(scroll).focusable().padding(10.dp),
            ) { content() }
            HorizontalDivider()
            consent()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                dismissButton()
                confirmButton()
            }
        }
        LaunchedEffect(Unit) { withFrameNanos { }; focus.requestFocus() }
    }
}
