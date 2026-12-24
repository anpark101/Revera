package com.music.spotui.ui.immersive.pages

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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

@Composable
internal fun LockScreenSettingsPage(back: () -> Unit) {
    val ctx = LocalContext.current
    var overlayGranted by remember { mutableStateOf(com.music.spotui.ui.lockscreen.LockScreenAccess.canDrawOverlays(ctx)) }
    var miuiGranted by remember {
        mutableStateOf(
            com.music.spotui.ui.lockscreen.LockScreenAccess.miuiShowWhenLocked(ctx) &&
                com.music.spotui.ui.lockscreen.LockScreenAccess.miuiBackgroundStart(ctx),
        )
    }
    var pendingEnableOnReturn by remember { mutableStateOf(false) }

    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        overlayGranted = com.music.spotui.ui.lockscreen.LockScreenAccess.canDrawOverlays(ctx)
        miuiGranted = com.music.spotui.ui.lockscreen.LockScreenAccess.miuiShowWhenLocked(ctx) &&
            com.music.spotui.ui.lockscreen.LockScreenAccess.miuiBackgroundStart(ctx)
        if (pendingEnableOnReturn && overlayGranted && miuiGranted) {
            pendingEnableOnReturn = false
            com.music.spotui.data.preferences.LockScreenPrefs.setEnabled(ctx, true)
        }
    }

    val allGranted = overlayGranted && miuiGranted
    val enabled = com.music.spotui.data.preferences.LockScreenPrefs.enabled

    ImmersivePage(
        title = "Lock Screen Player",
        subtitle = if (enabled && allGranted) "Active when locked" else "Disabled",
        onBack = back,
    ) {
        immersiveGroup(
            key = "lock_main",
            header = "Lock Screen Overlay",
            footer = "Shows full-screen album artwork, iOS-style Liquid Glass clock digits, synced word-by-word lyrics, and frosted media controls over the lock screen while music plays. Swipe up anywhere to unlock.",
        ) {
            row {
                ImmersiveSwitchRow(
                    title = "Lock Screen Music Player",
                    detail = if (allGranted) {
                        "Show full-screen player over the lock screen when waking the phone"
                    } else {
                        "Requires 'Display over other apps' permission to appear over the lock screen"
                    },
                    checked = enabled && allGranted,
                    onChecked = { want ->
                        if (want && !allGranted) {
                            pendingEnableOnReturn = true
                            com.music.spotui.ui.lockscreen.LockScreenAccess.openNextMissing(ctx)
                        } else {
                            pendingEnableOnReturn = false
                            com.music.spotui.data.preferences.LockScreenPrefs.setEnabled(ctx, want)
                        }
                    },
                )
            }
            if (!overlayGranted) {
                row {
                    ImmersiveGroupRow(
                        title = "Grant 'Display over other apps'",
                        detail = "Required by Android 10+ so Revera can present the player when the screen wakes",
                        chevron = true,
                        onClick = {
                            pendingEnableOnReturn = true
                            com.music.spotui.ui.lockscreen.LockScreenAccess.openOverlaySettings(ctx)
                        },
                    )
                }
            }
            if (com.music.spotui.ui.lockscreen.LockScreenAccess.isXiaomi && !miuiGranted) {
                row {
                    ImmersiveGroupRow(
                        title = "Grant MIUI / HyperOS Lock Screen Access",
                        detail = "Enable 'Show on Lock screen' and 'Start in background' in Xiaomi App Permissions",
                        chevron = true,
                        onClick = {
                            pendingEnableOnReturn = true
                            com.music.spotui.ui.lockscreen.LockScreenAccess.openMiuiPermissions(ctx)
                        },
                    )
                }
            }
            row {
                ImmersiveGroupRow(
                    title = "Preview Lock Screen Player",
                    detail = "Open a live preview of the lock screen player right now",
                    chevron = true,
                    onClick = {
                        ctx.startActivity(
                            android.content.Intent(ctx, com.music.spotui.ui.lockscreen.LockScreenActivity::class.java)
                                .putExtra(com.music.spotui.ui.lockscreen.LockScreenActivity.EXTRA_PREVIEW, true)
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP),
                        )
                    },
                )
            }
        }

        immersiveGroup(
            key = "lock_appearance",
            header = "Clock & Artwork",
        ) {
            row {
                ImmersiveSwitchRow(
                    title = "Large Liquid Glass Clock",
                    detail = "Display tall iOS-style frosted glass digits above the artwork instead of a compact single-line clock",
                    checked = com.music.spotui.data.preferences.LockScreenPrefs.largeClock,
                    onChecked = { com.music.spotui.data.preferences.LockScreenPrefs.setLargeClock(ctx, it) },
                )
            }
            row {
                ImmersiveSwitchRow(
                    title = "Tall 3:4 Portrait Artwork",
                    detail = "Extend album cover sleeve to a tall 3:4 ratio melting into the blurred backdrop",
                    checked = com.music.spotui.data.preferences.LockScreenPrefs.tallArtwork,
                    onChecked = { com.music.spotui.data.preferences.LockScreenPrefs.setTallArtwork(ctx, it) },
                )
            }
            row {
                ImmersiveSwitchRow(
                    title = "Animated Canvas Artwork",
                    detail = "Play looping Spotify Canvas visuals on the lock screen when available",
                    checked = com.music.spotui.data.preferences.LockScreenPrefs.animatedArtwork,
                    onChecked = { com.music.spotui.data.preferences.LockScreenPrefs.setAnimatedArtwork(ctx, it) },
                )
            }
        }

        immersiveGroup(
            key = "lock_behavior",
            header = "Behavior & Shortcuts",
        ) {
            row {
                ImmersiveSwitchRow(
                    title = "Show When Paused",
                    detail = "Keep showing the lock screen player while a track is loaded and paused",
                    checked = com.music.spotui.data.preferences.LockScreenPrefs.whenPaused,
                    onChecked = { com.music.spotui.data.preferences.LockScreenPrefs.setWhenPaused(ctx, it) },
                )
            }
            row {
                ImmersiveSwitchRow(
                    title = "Bottom Corner Quick Actions",
                    detail = "Show Flashlight and Open Revera (hold for Camera) buttons in the bottom corners",
                    checked = com.music.spotui.data.preferences.LockScreenPrefs.quickActions,
                    onChecked = { com.music.spotui.data.preferences.LockScreenPrefs.setQuickActions(ctx, it) },
                )
            }
            row {
                ImmersiveSwitchRow(
                    title = "Keep Screen Awake While Visible",
                    detail = "Prevent the lock screen from timing out while viewing artwork or synced lyrics",
                    checked = com.music.spotui.data.preferences.LockScreenPrefs.keepAwake,
                    onChecked = { com.music.spotui.data.preferences.LockScreenPrefs.setKeepAwake(ctx, it) },
                )
            }
        }
    }
}

@Composable
internal fun AppIconPage(back: () -> Unit) {
    val ctx = LocalContext.current
    val selected = com.music.spotui.data.preferences.AppIconManager.current

    ImmersivePage(
        title = "App Icon",
        subtitle = selected.label,
        onBack = back,
    ) {
        immersiveGroup(
            key = "app_icons",
            header = "Launcher Icon",
            footer = "Changes the home screen and app drawer icon without interrupting music playback. Some launchers take a few seconds to refresh.",
        ) {
            for (icon in com.music.spotui.data.preferences.ReveraAppIcon.entries) {
                row {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .background(
                                    color = Color(if (icon.oledBackground) 0xFF09090B else 0xFF141416),
                                    shape = RoundedCornerShape(8.dp),
                                )
                                .border(0.8.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(8.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .background(color = Color(icon.accentHex), shape = CircleShape),
                            )
                        }
                        ImmersiveChoiceRow(
                            title = icon.label,
                            selected = icon == selected,
                            onClick = { com.music.spotui.data.preferences.AppIconManager.apply(ctx, icon) },
                        )
                    }
                }
            }
        }
    }
}

internal fun requestAddPlaybackTile(context: android.content.Context) {
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
        val statusBar = context.getSystemService(android.app.StatusBarManager::class.java)
        val icon = android.graphics.drawable.Icon.createWithResource(context, app.myspoti.engine.R.drawable.msp_ic_notification)
        statusBar?.requestAddTileService(
            android.content.ComponentName(context, com.music.spotui.widget.PlaybackTile::class.java),
            context.getString(app.myspoti.engine.R.string.app_name),
            icon,
            context.mainExecutor,
        ) { result ->
            when (result) {
                android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                    Toast.makeText(context, "Playback tile added to Quick Settings", Toast.LENGTH_SHORT).show()
                android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                    Toast.makeText(context, "Playback tile is already in Quick Settings", Toast.LENGTH_SHORT).show()
            }
        }
    } else {
        Toast.makeText(
            context,
            "Pull down Quick Settings, tap Edit, and drag the Revera tile into your panel.",
            Toast.LENGTH_LONG,
        ).show()
    }
}

@Composable
internal fun BitPerfectOutputPage(back: () -> Unit) {
    val ctx = LocalContext.current
    val bp by com.music.spotui.di.BitPerfectOutput.status.collectAsState()
    val currentMode = com.music.spotui.data.preferences.BitChordAudioPrefs.bitPerfectMode
    val pcmMode = com.music.spotui.data.preferences.BitChordAudioPrefs.outputPcmMode
    var showPipeline by remember { mutableStateOf(false) }

    val statusSubtitle = when {
        bp.active -> "${bp.driver} · ${bp.deviceName} (${bp.sampleRateHz / 1000.0} kHz / ${bp.outputBits}-bit)"
        currentMode == com.music.spotui.data.preferences.BitPerfectMode.OFF -> "Standard Android audio pipeline"
        !bp.fallbackReason.isNullOrBlank() -> bp.fallbackReason!!
        else -> "${currentMode.label} armed — starts on next lossless / PCM stream"
    }

    ImmersivePage(
        title = "Bit-Perfect & Hi-Res Output",
        subtitle = statusSubtitle,
        onBack = back,
    ) {
        immersiveGroup(
            key = "bp_mode",
            header = "Bit-Perfect Output Mode",
            footer = "When active, Equalizer, Spatial Audio, Sound Check, Karaoke, and AutoMix are bypassed so unscaled integer PCM reaches your DAC untouched.",
        ) {
            for (mode in com.music.spotui.data.preferences.BitPerfectMode.entries) {
                val supported = mode != com.music.spotui.data.preferences.BitPerfectMode.USB_ANDROID ||
                    android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                row {
                    ImmersiveChoiceRow(
                        title = mode.label,
                        detail = if (supported) mode.subtitle else "Requires Android 14 (API 34) or newer",
                        selected = currentMode == mode,
                        onClick = {
                            if (supported) {
                                com.music.spotui.data.preferences.BitChordAudioPrefs.setBitPerfectMode(ctx, mode)
                            } else {
                                Toast.makeText(ctx, "Android 14+ required for system mixer bit-perfect mode", Toast.LENGTH_SHORT).show()
                            }
                        },
                    )
                }
            }
        }

        if (bp.dacVolumeAvailable) {
            immersiveGroup(
                key = "bp_dac_volume",
                header = "Hardware USB DAC Volume",
                footer = "Adjusts your USB DAC's internal UAC1/UAC2 Feature Unit attenuator in 1/256 dB steps without scaling digital PCM samples.",
            ) {
                row {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("Attenuation", color = Immersive.Text)
                            Text(
                                String.format(java.util.Locale.US, "%.1f dB", bp.dacVolumeDb),
                                color = Immersive.TextSecondary,
                            )
                        }
                        val frac = com.music.spotui.di.DacVolume.fractionForDb(bp.dacVolumeDb, bp.dacMinDb, bp.dacMaxDb)
                        Slider(
                            value = frac,
                            onValueChange = { com.music.spotui.di.BitPerfectOutput.setHardwareVolumeFraction(ctx, it) },
                            steps = com.music.spotui.di.DacVolume.STEPS - 1,
                        )
                    }
                }
            }
        }

        if (currentMode != com.music.spotui.data.preferences.BitPerfectMode.OFF) {
            immersiveGroup(
                key = "bp_dac_options",
                header = "DAC Compatibility & Safety",
                footer = "Fixed-volume USB DACs play at 0 dBFS full scale — enable Fixed-Volume USB DACs only when an external amplifier or analog knob controls volume.",
            ) {
                row {
                    ImmersiveSwitchRow(
                        title = "Convert for Rate-Limited DACs",
                        detail = "Use 64-tap Kaiser-windowed sinc resampling + TPDF dither when a track exceeds your DAC's max rate.",
                        checked = com.music.spotui.data.preferences.BitChordAudioPrefs.convertForLimitedDac,
                        onChecked = { com.music.spotui.data.preferences.BitChordAudioPrefs.setConvertForLimitedDac(ctx, it) },
                    )
                }
                if (currentMode == com.music.spotui.data.preferences.BitPerfectMode.USB_DIRECT) {
                    row {
                        ImmersiveSwitchRow(
                            title = "Allow Fixed-Volume USB DACs",
                            detail = "Permit unattenuated 0 dBFS output on USB DACs without hardware Feature Unit volume.",
                            checked = com.music.spotui.data.preferences.BitChordAudioPrefs.usbAllowFixedVolume,
                            onChecked = { com.music.spotui.data.preferences.BitChordAudioPrefs.setUsbAllowFixedVolume(ctx, it) },
                        )
                    }
                }
            }
        }

        immersiveGroup(
            key = "bp_pcm_mode",
            header = "Standard Mixer PCM Precision",
            footer = "Applies when Bit-Perfect Output is Off or in standby.",
        ) {
            for (m in com.music.spotui.data.preferences.OutputPcmMode.entries) {
                row {
                    ImmersiveChoiceRow(
                        title = m.label,
                        detail = m.subtitle,
                        selected = pcmMode == m,
                        onClick = { com.music.spotui.data.preferences.BitChordAudioPrefs.setOutputPcmMode(ctx, m) },
                    )
                }
            }
        }

        immersiveGroup(key = "bp_signal_path", header = "Diagnostics") {
            row {
                ImmersiveGroupRow(
                    title = "Inspect Audio Signal Path",
                    detail = "Live 5-stage visualizer: Source, Decoder, Rate Matching, DSP & Hardware Output",
                    chevron = true,
                    onClick = { showPipeline = true },
                )
            }
        }
    }

    if (showPipeline) {
        com.music.spotui.ui.components.AudioPipelineSheet(
            onDismiss = { showPipeline = false },
        )
    }
}


