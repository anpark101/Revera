package com.music.spotui.ui.immersive.pages

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.music.spotui.data.preferences.UiScalePref
import com.music.spotui.discord.DiscordApiHelper
import com.music.spotui.discord.DiscordPrefs
import com.music.spotui.scrobble.LastFmScrobbleClient
import com.music.spotui.scrobble.ListenBrainzScrobbleClient
import com.music.spotui.scrobble.ScrobbleOutbox
import com.music.spotui.scrobble.ScrobblePrefs
import com.music.spotui.ui.immersive.Immersive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun UiScalePage(back: () -> Unit) {
    val ctx = LocalContext.current
    val current = UiScalePref.scale
    ImmersivePage(
        title = "Interface Size",
        subtitle = "Current: ${UiScalePref.percent}%",
        onBack = back,
    ) {
        immersiveGroup(
            key = "scale_quick",
            header = "Quick Zoom",
            footer = "Scales typography, album artwork, navigation bars, and controls proportionally across the entire app.",
        ) {
            row {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        enabled = current > 0.81f,
                        onClick = { UiScalePref.step(ctx, -1) },
                    ) { Text("− 10%", style = Immersive.Body.copy(color = Immersive.Accent)) }
                    TextButton(
                        enabled = abs(current - 1.0f) > 0.01f,
                        onClick = { UiScalePref.set(ctx, 1.0f) },
                    ) { Text("100%", style = Immersive.Body.copy(color = Immersive.TextSecondary)) }
                    TextButton(
                        enabled = current < 1.49f,
                        onClick = { UiScalePref.step(ctx, 1) },
                    ) { Text("+ 10%", style = Immersive.Body.copy(color = Immersive.Accent)) }
                }
            }
        }
        immersiveGroup("scale_presets", header = "Scale Presets") {
            for (step in UiScalePref.STEPS) {
                val pct = (step * 100f).roundToInt()
                row {
                    ImmersiveChoiceRow(
                        title = if (pct == 100) "100% (Default)" else "$pct%",
                        selected = abs(step - current) < 0.02f,
                        onClick = { UiScalePref.set(ctx, step) },
                    )
                }
            }
        }
    }
}

@Composable
internal fun ScrobblingPage(back: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var lbToken by remember { mutableStateOf(ScrobblePrefs.listenBrainzToken) }
    var lbBusy by remember { mutableStateOf(false) }

    var lfmUser by remember { mutableStateOf(ScrobblePrefs.lastfmUsername) }
    var lfmPassword by remember { mutableStateOf("") }
    var lfmApiKey by remember { mutableStateOf(ScrobblePrefs.lastfmApiKey) }
    var lfmSecret by remember { mutableStateOf(ScrobblePrefs.lastfmSecret) }
    var lfmEndpoint by remember { mutableStateOf(ScrobblePrefs.lastfmEndpoint) }
    var lfmBusy by remember { mutableStateOf(false) }

    val pending = ScrobblePrefs.pendingOutboxCount

    ImmersivePage(
        title = "Music Scrobbling",
        onBack = back,
    ) {
        immersiveGroup(
            key = "listenbrainz",
            header = "ListenBrainz",
            footer = "Paste your user token from listenbrainz.org/settings to submit real-time Playing Now and scrobbles.",
        ) {
            row {
                ImmersiveSwitchRow(
                    title = "Enable ListenBrainz",
                    detail = if (ScrobblePrefs.listenBrainzUsername.isNotBlank()) "Connected as ${ScrobblePrefs.listenBrainzUsername}" else null,
                    checked = ScrobblePrefs.listenBrainzEnabled,
                    enabled = ScrobblePrefs.isListenBrainzConfigured,
                    onChecked = { ScrobblePrefs.setListenBrainzEnabled(ctx, it) },
                )
            }
            row {
                ImmersiveInputField(
                    label = "ListenBrainz User Token",
                    value = lbToken,
                    onValueChange = { lbToken = it },
                    secret = true,
                )
            }
            row {
                ImmersiveGroupRow(
                    title = if (lbBusy) "Verifying Token…" else "Verify & Save ListenBrainz Token",
                    enabled = !lbBusy && lbToken.isNotBlank(),
                    onClick = {
                        lbBusy = true
                        scope.launch {
                            ListenBrainzScrobbleClient.validateToken(lbToken.trim())
                                .onSuccess { uname ->
                                    ScrobblePrefs.setListenBrainz(ctx, lbToken.trim(), uname, true)
                                    Toast.makeText(ctx, "Connected to ListenBrainz as $uname", Toast.LENGTH_SHORT).show()
                                    ScrobbleOutbox.flush(ctx)
                                }
                                .onFailure { err ->
                                    Toast.makeText(ctx, err.message ?: "Invalid ListenBrainz token", Toast.LENGTH_SHORT).show()
                                }
                            lbBusy = false
                        }
                    },
                )
            }
            row {
                ImmersiveSwitchRow(
                    title = "Primary Artist Only (ListenBrainz)",
                    detail = "Strip featured artists when submitting to ListenBrainz.",
                    checked = ScrobblePrefs.listenBrainzPrimaryArtistOnly,
                    onChecked = { ScrobblePrefs.setListenBrainzPrimaryArtistOnly(ctx, it) },
                )
            }
        }

        immersiveGroup(
            key = "lastfm",
            header = "Last.fm & Libre.fm",
            footer = "Supports Last.fm (ws.audioscrobbler.com/2.0/), Libre.fm (libre.fm/2.0/), or any Audioscrobbler 2.0 endpoint.",
        ) {
            row {
                ImmersiveSwitchRow(
                    title = "Enable Last.fm / Libre.fm",
                    detail = if (ScrobblePrefs.isLastFmSignedIn) "Signed in as ${ScrobblePrefs.lastfmUsername}" else "Sign in below",
                    checked = ScrobblePrefs.lastfmEnabled,
                    enabled = ScrobblePrefs.isLastFmSignedIn,
                    onChecked = { ScrobblePrefs.setLastFmEnabled(ctx, it) },
                )
            }
            row {
                ImmersiveSegmentedControl(
                    options = listOf("Last.fm", "Libre.fm"),
                    selectedIndex = if (lfmEndpoint.contains("libre.fm", true)) 1 else 0,
                    onSelect = { idx ->
                        lfmEndpoint = if (idx == 1) ScrobblePrefs.LIBREFM_ENDPOINT else ScrobblePrefs.DEFAULT_LASTFM_ENDPOINT
                    },
                    modifier = Modifier.padding(12.dp),
                )
            }
            if (!ScrobblePrefs.isLastFmSignedIn) {
                row { ImmersiveInputField("Username", lfmUser, { lfmUser = it }) }
                row { ImmersiveInputField("Password", lfmPassword, { lfmPassword = it }, secret = true) }
                row { ImmersiveInputField("API Key", lfmApiKey, { lfmApiKey = it }) }
                row { ImmersiveInputField("Shared Secret", lfmSecret, { lfmSecret = it }, secret = true) }
                row {
                    ImmersiveGroupRow(
                        title = if (lfmBusy) "Signing In…" else "Sign In to Scrobbler",
                        enabled = !lfmBusy && lfmUser.isNotBlank() && lfmPassword.isNotBlank() && lfmApiKey.isNotBlank() && lfmSecret.isNotBlank(),
                        onClick = {
                            lfmBusy = true
                            scope.launch {
                                LastFmScrobbleClient.authenticateMobileSession(
                                    username = lfmUser.trim(),
                                    password = lfmPassword,
                                    apiKey = lfmApiKey.trim(),
                                    secret = lfmSecret.trim(),
                                    endpoint = lfmEndpoint.trim(),
                                ).onSuccess { (sessionKey, canonicalUser) ->
                                    ScrobblePrefs.setLastFmSession(
                                        c = ctx,
                                        username = canonicalUser,
                                        sessionKey = sessionKey,
                                        apiKey = lfmApiKey.trim(),
                                        secret = lfmSecret.trim(),
                                        endpoint = lfmEndpoint.trim(),
                                    )
                                    lfmPassword = ""
                                    Toast.makeText(ctx, "Signed in as $canonicalUser", Toast.LENGTH_SHORT).show()
                                    ScrobbleOutbox.flush(ctx)
                                }.onFailure { err ->
                                    Toast.makeText(ctx, err.message ?: "Authentication failed", Toast.LENGTH_SHORT).show()
                                }
                                lfmBusy = false
                            }
                        },
                    )
                }
            } else {
                row {
                    ImmersiveSwitchRow(
                        title = "Update Now Playing",
                        checked = ScrobblePrefs.lastfmNowPlaying,
                        onChecked = { ScrobblePrefs.setLastFmNowPlaying(ctx, it) },
                    )
                }
                row {
                    ImmersiveSwitchRow(
                        title = "Primary Artist Only",
                        checked = ScrobblePrefs.lastfmPrimaryArtistOnly,
                        onChecked = { ScrobblePrefs.setLastFmPrimaryArtistOnly(ctx, it) },
                    )
                }
                row {
                    ImmersiveGroupRow(
                        title = "Sign Out of ${ScrobblePrefs.lastfmUsername}",
                        destructive = true,
                        onClick = { ScrobblePrefs.signOutLastFm(ctx) },
                    )
                }
            }
        }

        immersiveGroup(
            key = "scrobble_outbox",
            header = "Rules & Offline Outbox",
            footer = "Offline listens are saved locally and automatically delivered with exponential retry when your connection returns.",
        ) {
            row {
                val pct = (ScrobblePrefs.delayPercent * 100f).roundToInt()
                ImmersiveGroupRow(
                    title = "Scrobble Threshold",
                    value = "$pct% (or ${ScrobblePrefs.delayMaxSeconds / 60} min)",
                    onClick = {
                        val steps = listOf(0.50f, 0.65f, 0.75f)
                        val cur = steps.indexOfFirst { abs(it - ScrobblePrefs.delayPercent) < 0.05f }
                        val next = steps[(cur + 1) % steps.size]
                        ScrobblePrefs.setRules(ctx, ScrobblePrefs.minDurationSeconds, next, ScrobblePrefs.delayMaxSeconds)
                    },
                )
            }
            row {
                ImmersiveGroupRow(
                    title = "Queued Offline Scrobbles",
                    value = "$pending",
                    enabled = pending > 0,
                    onClick = {
                        scope.launch {
                            ScrobbleOutbox.flush(ctx)
                            Toast.makeText(ctx, "Flushed scrobble queue", Toast.LENGTH_SHORT).show()
                        }
                    },
                )
            }
        }
    }
}

@Composable
internal fun DiscordPage(back: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tokenInput by remember { mutableStateOf(DiscordPrefs.token) }
    var verifying by remember { mutableStateOf(false) }

    val statusOptions = listOf("online" to "Online", "idle" to "Idle", "dnd" to "Do Not Disturb")

    ImmersivePage(
        title = "Discord Rich Presence",
        onBack = back,
    ) {
        immersiveGroup(
            key = "discord_account",
            header = "Discord Gateway v10",
            footer = "Publishes live album artwork, artist, track progress timestamps, and lossless badges over Discord Gateway v10.",
        ) {
            row {
                val detail = when {
                    DiscordPrefs.gatewayConnected -> "Live on Discord as ${DiscordPrefs.displayName.ifBlank { DiscordPrefs.username }}"
                    DiscordPrefs.isSignedIn -> "Configured for ${DiscordPrefs.displayName.ifBlank { DiscordPrefs.username }}"
                    else -> "Verify your Discord token below"
                }
                ImmersiveSwitchRow(
                    title = "Enable Rich Presence",
                    detail = detail,
                    checked = DiscordPrefs.enabled,
                    enabled = DiscordPrefs.isSignedIn,
                    onChecked = { DiscordPrefs.setEnabled(ctx, it) },
                )
            }
            if (!DiscordPrefs.isSignedIn) {
                row {
                    ImmersiveInputField(
                        label = "Discord Token",
                        value = tokenInput,
                        onValueChange = { tokenInput = it },
                        secret = true,
                    )
                }
                row {
                    ImmersiveGroupRow(
                        title = if (verifying) "Connecting…" else "Verify & Connect Discord",
                        enabled = !verifying && tokenInput.isNotBlank(),
                        onClick = {
                            verifying = true
                            scope.launch {
                                DiscordApiHelper.verifyToken(tokenInput.trim())
                                    .onSuccess { profile ->
                                        DiscordPrefs.setAccount(ctx, tokenInput.trim(), profile.username, profile.globalName)
                                        Toast.makeText(ctx, "Connected as ${profile.globalName}", Toast.LENGTH_SHORT).show()
                                    }
                                    .onFailure { err ->
                                        Toast.makeText(ctx, err.message ?: "Token verification failed", Toast.LENGTH_SHORT).show()
                                    }
                                verifying = false
                            }
                        },
                    )
                }
            } else {
                row {
                    ImmersiveGroupRow(
                        title = "Disconnect ${DiscordPrefs.displayName.ifBlank { DiscordPrefs.username }}",
                        destructive = true,
                        onClick = {
                            DiscordPrefs.disconnect(ctx)
                            tokenInput = ""
                        },
                    )
                }
            }
        }

        immersiveGroup("discord_appearance", header = "Presence Layout") {
            row {
                ImmersiveSegmentedControl(
                    options = statusOptions.map { it.second },
                    selectedIndex = statusOptions.indexOfFirst { it.first == DiscordPrefs.status }.coerceAtLeast(0),
                    onSelect = { idx -> DiscordPrefs.setStatus(ctx, statusOptions[idx].first) },
                    modifier = Modifier.padding(12.dp),
                )
            }
            row {
                ImmersiveSwitchRow(
                    title = "Use Song Title as Activity Name",
                    detail = "Shows 'Listening to <Track Title>' instead of 'Listening to Revera'.",
                    checked = DiscordPrefs.useTrackAsStatus,
                    onChecked = { DiscordPrefs.setUseTrackAsStatus(ctx, it) },
                )
            }
            row {
                ImmersiveSwitchRow(
                    title = "Show Audio Quality Badge",
                    detail = "Appends Lossless / Hi-Res / codec details on the album hover tooltip.",
                    checked = DiscordPrefs.showAudioQuality,
                    onChecked = { DiscordPrefs.setShowAudioQuality(ctx, it) },
                )
            }
            row {
                ImmersiveSwitchRow(
                    title = "Show Track Buttons",
                    detail = "Adds clickable Listen link buttons to your Discord activity card.",
                    checked = DiscordPrefs.showButtons,
                    onChecked = { DiscordPrefs.setShowButtons(ctx, it) },
                )
            }
            if (DiscordPrefs.showButtons) {
                row {
                    ImmersiveInputField(
                        label = "Button 1 Label ({song_name}, {artist_name}, {album_name})",
                        value = DiscordPrefs.button1Text,
                        onValueChange = { DiscordPrefs.setButton1Text(ctx, it) },
                    )
                }
                row {
                    ImmersiveInputField(
                        label = "Button 2 Label (optional, e.g. {artist_name})",
                        value = DiscordPrefs.button2Text,
                        onValueChange = { DiscordPrefs.setButton2Text(ctx, it) },
                    )
                }
                row {
                    val sampleTitle = com.music.spotui.di.Graph.currentSongState.title.value.ifBlank { "Midnight City" }
                    val sampleArtist = com.music.spotui.di.Graph.currentSongState.singer.value.ifBlank { "M83" }
                    val preview1 = DiscordPrefs.buttonLabel(
                        DiscordPrefs.button1Text.ifBlank { "Listen on Spotify" },
                        sampleTitle,
                        sampleArtist,
                        "Hurry Up, We're Dreaming",
                    ) ?: "Listen on Spotify"
                    val preview2 = DiscordPrefs.buttonLabel(
                        DiscordPrefs.button2Text,
                        sampleTitle,
                        sampleArtist,
                        "Hurry Up, We're Dreaming",
                    )
                    ImmersiveGroupRow(
                        title = "Button Preview (max 32 chars)",
                        detail = if (preview2 != null) "1: \"$preview1\" · 2: \"$preview2\"" else "1: \"$preview1\"",
                        onClick = {},
                    )
                }
            }
        }
    }
}

@Composable
private fun ImmersiveInputField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    secret: Boolean = false,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label) },
            singleLine = true,
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                keyboardType = if (secret) KeyboardType.Password else KeyboardType.Ascii,
            ),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Immersive.Accent,
                unfocusedBorderColor = Immersive.Separator,
                focusedTextColor = Immersive.Text,
                unfocusedTextColor = Immersive.Text,
                focusedLabelColor = Immersive.Accent,
                unfocusedLabelColor = Immersive.TextSecondary,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
