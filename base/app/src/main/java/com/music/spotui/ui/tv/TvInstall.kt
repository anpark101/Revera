/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import app.myspoti.extensions.Clash
import app.myspoti.extensions.InstallPlan
import com.music.spotui.extensions.Extensions
import com.music.spotui.extensions.Grants
import com.music.spotui.extensions.ProtectedSurfaceEffect
import com.music.spotui.ui.screens.ActionRow
import com.music.spotui.ui.screens.ClashChoices
import com.music.spotui.ui.screens.ExtIcon
import com.music.spotui.ui.screens.PromptHeader
import com.music.spotui.ui.screens.RiskBox
import com.music.spotui.ui.screens.pending
import com.music.spotui.ui.screens.toastError
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText
import com.music.spotui.ui.theme.Warning
import kotlinx.coroutines.launch

/**
 * The install / update prompt on a TV: the same trust model as the phone's dialog (what the
 * extension asks, the clashes, the third-party notice and the one tick), drawn as a full-screen
 * page with a scrollable list.
 *
 * A Material dialog's text scrolls by touch only: on a TV the remote's D-pad cannot reach it, so
 * the actions and the tick at the foot of a long permission list were out of reach. As a page
 * with a [LazyColumn], the D-pad moves through the list and the Install button at the bottom is
 * always reachable.
 */
@Composable
internal fun TvInstallPrompt() {
    val p = pending.collectAsState().value ?: return
    ProtectedSurfaceEffect(app.myspoti.extensions.ProtectedSurface.INSTALL)
    val ctx = LocalContext.current
    val registry by Extensions.registry.collectAsState()
    val m = p.pkg.manifest
    val plan = p.plan
    var risk by remember(p) { mutableStateOf(false) }
    val clashes = remember(p) { Extensions.clashes(m) }
    val keepNew = remember(p) { mutableStateMapOf<Clash, Boolean>().apply { clashes.forEach { put(it, true) } } }
    val newKeys = (plan as? InstallPlan.Update)?.newAsks?.map { it.key }?.toSet().orEmpty()
    val silentUpdate = plan is InstallPlan.Update && !plan.reAsk
    // An update asking nothing new of an extension whose notice was accepted needs no tick.
    val askRisk = plan !is InstallPlan.NotNewer && (!silentUpdate || m.id !in registry.noticeAccepted)
    val dismiss = { pending.value = null }
    val scope = rememberCoroutineScope()

    LazyColumn(
        Modifier.fillMaxSize().background(TvBg).padding(horizontal = TvSpace.start, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item("head") {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFF1A1A1D)).padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ExtIcon(m.id, m.name, null, p.pkg.icon, 64.dp)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(if (plan is InstallPlan.Fresh) R.string.extensions_prompt_title_install else R.string.extensions_prompt_title_update, m.name),
                            color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 2,
                        )
                        Text(
                            stringResource(R.string.extensions_prompt_by, com.music.spotui.ui.screens.authorLine(m.author, p.origin?.repo), m.version, m.id),
                            color = TvSubtle, fontSize = 13.sp, maxLines = 2,
                        )
                        Text(
                            stringResource(R.string.extensions_prompt_source, if (p.source == "file") stringResource(R.string.extensions_prompt_source_file) else p.source),
                            color = TvSubtle, fontSize = 12.sp, maxLines = 2,
                        )
                    }
                }
            }
        }
        item("body") {
            Column(Modifier.fillMaxWidth()) {
                if (m.description.isNotBlank()) Text(m.description, color = Color.White, fontSize = 15.sp, modifier = Modifier.padding(bottom = 8.dp))
                if (plan is InstallPlan.Update && m.changelog.isNotBlank()) {
                    PromptHeader(R.string.extension_changelog)
                    Text(m.changelog, color = AppText, fontSize = 13.sp)
                }
                Text(stringResource(R.string.extensions_prompt_sha, p.pkg.sha256.take(16) + "…"), color = TvSubtle, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
                when {
                    plan is InstallPlan.NotNewer -> Text(stringResource(R.string.extensions_prompt_not_newer, plan.installed.version), color = Warning, modifier = Modifier.padding(top = 12.dp))
                    silentUpdate -> Text(stringResource(R.string.extensions_prompt_update_same_rights, (plan as InstallPlan.Update).from.version, m.version), color = Color.White, modifier = Modifier.padding(top = 12.dp))
                    else -> {
                        PromptHeader(R.string.actions_title)
                        val asks = m.asksShown().filter { plan !is InstallPlan.Update || it.key in newKeys || it.key in plan.refused }.sortedByDescending { it.critical }
                        asks.forEach { a -> ActionRow(a, new = a.key in newKeys) }
                        if (asks.any { it.critical }) Text(stringResource(R.string.actions_critical_warning), color = Warning, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                    }
                }
            }
        }
        if (plan !is InstallPlan.NotNewer) item("clash") { ClashChoices(m.name, clashes, keepNew) }
        if (askRisk) item("risk") { RiskBox(risk) { risk = it } }
        item("actions") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvPromptButton(
                    label = stringResource(if (plan is InstallPlan.Fresh) R.string.extensions_install else R.string.extensions_update),
                    enabled = !askRisk || risk,
                    tint = AppAccent,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        pending.value = null
                        val choice = keepNew.toMap()
                        scope.launch {
                            runCatching {
                                Extensions.install(p.zip, p.pkg, Grants.keys(m), p.source, clashes, { choice[it] != false }, noticeAccepted = true, origin = p.origin)
                            }.onFailure { toastError(ctx, it) }
                        }
                    },
                )
                TvPromptButton(
                    label = stringResource(R.string.extensions_cancel),
                    enabled = true,
                    tint = Color.White,
                    modifier = Modifier.weight(1f),
                    onClick = dismiss,
                )
            }
        }
    }
}

/** A focusable prompt button: filled in the [tint] when enabled, dim and unfocusable when not. */
@Composable
private fun TvPromptButton(label: String, enabled: Boolean, tint: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val fg = if (focused && enabled) Color.Black else Color.White
    Box(
        modifier
            .height(52.dp)
            .clip(RoundedCornerShape(50))
            .background(if (enabled) tint else Color(0xFF3A3A3E))
            .tvFocusLook(focused && enabled, RoundedCornerShape(50), 16.dp, focusedScale = 1.04f)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, enabled = enabled, onClick = onClick)
            .onFocusChanged { focused = it.isFocused },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = fg, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}
