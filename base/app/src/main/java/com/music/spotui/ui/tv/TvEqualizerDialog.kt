/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * tv/src/main/java/com/music/bitchord/ui/tv/dialogs/TvEqualizerDialog.kt and TvPinDialog.kt.
 * Modified for Revera, 2026-11.
 */
package com.music.spotui.ui.tv

import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import com.music.spotui.data.preferences.BitChordAudioPrefs
import com.music.spotui.data.preferences.EqPreset
import com.music.spotui.data.preferences.EqualizerPref
import com.music.spotui.discord.DiscordApiHelper
import com.music.spotui.discord.DiscordPrefs
import com.music.spotui.scrobble.ListenBrainzScrobbleClient
import com.music.spotui.scrobble.ScrobbleOutbox
import com.music.spotui.scrobble.ScrobblePrefs
import com.music.spotui.ui.screens.eqPresetLabel
import com.music.spotui.ui.screens.widthText
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private val TvEqLabels = listOf("32", "64", "125", "250", "500", "1K", "2K", "4K", "8K", "16K")

@Composable
internal fun TvEqualizerDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val pref = EqualizerPref
    val loudness = BitChordAudioPrefs.loudnessNormalization
    val loudnessBypass = BitChordAudioPrefs.loudnessOffOnSpeaker
    val float32 = BitChordAudioPrefs.outputFloat32
    val usbDac = BitChordAudioPrefs.preferUsbDac

    var page by remember { mutableIntStateOf(if (pref.dynamicMode) 1 else 0) }
    val masterFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { masterFocus.requestFocus() } }

    val activeSubtitle = when {
        !pref.enabled -> "Bypassed (Bit-Exact / Hardware Offload Eligible)"
        pref.dynamicMode -> "Dynamic Tone Pad (${if (pref.toneFocused) "Focused" else "Broad"})"
        else -> stringResource(eqPresetLabel(pref.preset))
    }

    TvOverlayDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.equalizer_title),
        message = activeSubtitle,
        width = 580.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TvListRow(
                title = stringResource(R.string.equalizer_enable),
                value = if (pref.enabled) "On" else "Off",
                leadingIcon = Icons.Rounded.GraphicEq,
                onClick = { pref.setEnabled(context, !pref.enabled) },
                modifier = Modifier.focusRequester(masterFocus),
            )

            TvSegmented(
                options = listOf("Bands", "Tone Pad", "Presets", "Spatial & Output"),
                selectedIndex = page,
                onSelect = { idx ->
                    page = idx
                    if (idx == 1 && !pref.dynamicMode) {
                        pref.setDynamicMode(context, true)
                    }
                },
            )

            when (page) {
                0 -> TvEqBandsPane(
                    gainsDb = pref.gains,
                    preampDb = pref.preamp,
                    enabled = pref.enabled,
                )
                1 -> TvEqTonePadPane(
                    toneX = pref.toneX,
                    toneY = pref.toneY,
                    focusedSlope = pref.toneFocused,
                )
                2 -> TvEqPresetsPane(
                    activePreset = if (pref.dynamicMode) null else pref.preset,
                )
                3 -> TvEqSpatialOutputPane(
                    spatial = pref.spatial,
                    spatialWidth = pref.spatialWidth,
                    loudness = loudness,
                    loudnessBypass = loudnessBypass,
                    balance = pref.balance,
                    float32 = float32,
                    usbDac = usbDac,
                )
            }

            TvDialogButton(
                text = stringResource(R.string.tv_lyrics_done),
                onClick = onDismiss,
            )
        }
    }
}

@Composable
private fun TvEqBandsPane(
    gainsDb: FloatArray,
    preampDb: Float,
    enabled: Boolean,
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "Left / Right picks a band · Up / Down adjusts ±1 dB · Select resets band to 0 dB",
            style = TvType.Caption,
            color = TvGlass.TextSecondary,
            textAlign = TextAlign.Center,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(176.dp)
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvEqLabels.forEachIndexed { index, label ->
                val curDb = if (index < gainsDb.size) gainsDb[index] else 0f
                TvBandFader(
                    label = label,
                    db = curDb,
                    enabled = enabled,
                    onStep = { delta ->
                        val next = (curDb + delta).coerceIn(-12f, 12f)
                        if (!enabled) EqualizerPref.setEnabled(context, true)
                        EqualizerPref.setGain(context, index, next)
                    },
                    onReset = { EqualizerPref.setGain(context, index, 0f) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TvListRow(
                title = stringResource(R.string.equalizer_preamp),
                value = formatSignedDb(preampDb),
                subtitle = "Click to cycle -6 / -3 / 0 / +3 / +6 dB",
                onClick = {
                    val steps = listOf(-6f, -3f, 0f, 3f, 6f)
                    val cur = steps.indexOfFirst { abs(it - preampDb) < 0.6f }
                    val next = steps[(cur + 1) % steps.size]
                    EqualizerPref.setPreamp(context, next)
                },
                modifier = Modifier.weight(1f),
            )
            TvListRow(
                title = stringResource(R.string.equalizer_reset),
                leadingIcon = Icons.Rounded.Refresh,
                onClick = { EqualizerPref.setPreset(context, EqPreset.FLAT) },
                modifier = Modifier.weight(0.75f),
            )
        }
    }
}

@Composable
private fun TvBandFader(
    label: String,
    db: Float,
    enabled: Boolean,
    onStep: (Float) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val focusManager = LocalFocusManager.current
    val normalized = ((db + 12f) / 24f).coerceIn(0f, 1f)
    val dbInt = db.roundToInt()

    Column(
        modifier = modifier
            .fillMaxHeight()
            .tvLift(interaction, RoundedCornerShape(10.dp), focusedScale = 1.05f, elevation = 10.dp)
            .tvPlatter(interaction, resting = Color.White.copy(alpha = 0.06f))
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        if (db >= 12f) focusManager.moveFocus(FocusDirection.Up) else onStep(1f)
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (db <= -12f) focusManager.moveFocus(FocusDirection.Down) else onStep(-1f)
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        onReset()
                        true
                    }
                    else -> false
                }
            }
            .pointerInput(Unit) { detectTapGestures { onReset() } }
            .focusable(interactionSource = interaction)
            .padding(vertical = 8.dp, horizontal = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = if (dbInt > 0) "+$dbInt" else "$dbInt",
            style = TvType.Caption.copy(fontSize = 10.sp, fontWeight = FontWeight.W600),
            color = when {
                focused -> TvGlass.OnPlatter
                !enabled -> TvGlass.TextTertiary
                dbInt != 0 -> TvGlass.AppleRed
                else -> TvGlass.TextSecondary
            },
            maxLines = 1,
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .width(8.dp)
                .padding(vertical = 5.dp)
                .clip(CircleShape)
                .background(if (focused) Color.Black.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.12f)),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(normalized)
                    .clip(CircleShape)
                    .background(
                        when {
                            focused -> TvGlass.OnPlatter
                            enabled -> TvGlass.AppleRed
                            else -> TvGlass.TextTertiary
                        },
                    ),
            )
        }
        Text(
            text = label,
            style = TvType.Caption.copy(fontSize = 10.sp),
            color = if (focused) TvGlass.OnPlatterSecondary else TvGlass.TextSecondary,
            maxLines = 1,
        )
    }
}

@Composable
private fun TvEqTonePadPane(
    toneX: Int,
    toneY: Int,
    focusedSlope: Boolean,
) {
    val context = LocalContext.current
    val padInteraction = remember { MutableInteractionSource() }
    val padFocused by padInteraction.collectIsFocusedAsState()
    var adjustMode by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = if (adjustMode) {
                "Adjusting Tone Pad (X=$toneX, Y=$toneY): D-pad moves puck · Select / Back finishes"
            } else {
                "Press Select on the pad to steer Warm ↔ Bright & Scooped ↔ Mid-Forward"
            },
            style = TvType.Caption,
            color = if (adjustMode) TvGlass.AppleRed else TvGlass.TextSecondary,
            textAlign = TextAlign.Center,
        )

        Box(
            modifier = Modifier
                .size(width = 360.dp, height = 168.dp)
                .tvLift(padInteraction, RoundedCornerShape(14.dp), focusedScale = 1.03f, elevation = 12.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(if (padFocused) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.08f))
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    if (!adjustMode) {
                        if (event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                            event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_ENTER
                        ) {
                            adjustMode = true
                            EqualizerPref.setEnabled(context, true)
                            EqualizerPref.setDynamicMode(context, true)
                            return@onPreviewKeyEvent true
                        }
                        return@onPreviewKeyEvent false
                    }
                    when (event.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            EqualizerPref.setTonePad(context, (toneX - 1).coerceIn(-5, 5), toneY, focusedSlope)
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            EqualizerPref.setTonePad(context, (toneX + 1).coerceIn(-5, 5), toneY, focusedSlope)
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_UP -> {
                            EqualizerPref.setTonePad(context, toneX, (toneY + 1).coerceIn(-5, 5), focusedSlope)
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            EqualizerPref.setTonePad(context, toneX, (toneY - 1).coerceIn(-5, 5), focusedSlope)
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BACK -> {
                            adjustMode = false
                            true
                        }
                        else -> false
                    }
                }
                .pointerInput(focusedSlope) {
                    detectTapGestures { offset ->
                        val nx = (((offset.x / size.width) * 10f) - 5f).roundToInt().coerceIn(-5, 5)
                        val ny = (5f - ((offset.y / size.height) * 10f)).roundToInt().coerceIn(-5, 5)
                        EqualizerPref.setEnabled(context, true)
                        EqualizerPref.setDynamicMode(context, true)
                        EqualizerPref.setTonePad(context, nx, ny, focusedSlope)
                    }
                }
                .focusable(interactionSource = padInteraction),
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val midX = size.width / 2f
                val midY = size.height / 2f
                val grid = Color.White.copy(alpha = 0.14f)
                drawLine(grid, Offset(midX, 12f), Offset(midX, size.height - 12f), strokeWidth = 1.5f)
                drawLine(grid, Offset(12f, midY), Offset(size.width - 12f, midY), strokeWidth = 1.5f)
                val px = (((toneX + 5f) / 10f) * (size.width - 36f)) + 18f
                val py = (((5f - toneY) / 10f) * (size.height - 36f)) + 18f
                drawCircle(
                    color = TvGlass.AppleRed.copy(alpha = 0.30f),
                    radius = if (adjustMode) 22f else 16f,
                    center = Offset(px, py),
                )
                drawCircle(
                    color = Color.White,
                    radius = 8f,
                    center = Offset(px, py),
                )
            }
            Text("Warm", style = TvType.Caption, color = TvGlass.TextSecondary, modifier = Modifier.align(Alignment.CenterStart).padding(start = 10.dp))
            Text("Bright", style = TvType.Caption, color = TvGlass.TextSecondary, modifier = Modifier.align(Alignment.CenterEnd).padding(end = 10.dp))
            Text("Mid-Forward", style = TvType.Caption, color = TvGlass.TextSecondary, modifier = Modifier.align(Alignment.TopCenter).padding(top = 6.dp))
            Text("Scooped", style = TvType.Caption, color = TvGlass.TextSecondary, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp))
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TvListRow(
                title = "Curve Focus",
                value = if (focusedSlope) "Focused" else "Broad",
                leadingIcon = Icons.Rounded.Tune,
                onClick = {
                    EqualizerPref.setDynamicMode(context, true)
                    EqualizerPref.setTonePad(context, toneX, toneY, !focusedSlope)
                },
                modifier = Modifier.weight(1f),
            )
            TvListRow(
                title = "Center (0, 0)",
                leadingIcon = Icons.Rounded.Refresh,
                onClick = { EqualizerPref.setTonePad(context, 0, 0, focusedSlope) },
                modifier = Modifier.weight(0.85f),
            )
        }
    }
}

@Composable
private fun TvEqPresetsPane(activePreset: EqPreset?) {
    val context = LocalContext.current
    val presets = remember { EqPreset.entries.filter { it != EqPreset.CUSTOM } }
    ProvideTvComfortScrolling(top = 18.dp, bottom = 18.dp) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .height(216.dp),
            contentPadding = PaddingValues(vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(presets, key = { it.name }) { preset ->
                TvListRow(
                    title = stringResource(eqPresetLabel(preset)),
                    trailingIcon = if (activePreset == preset) Icons.Rounded.Check else null,
                    onClick = {
                        EqualizerPref.setEnabled(context, true)
                        EqualizerPref.setPreset(context, preset)
                    },
                )
            }
        }
    }
}

@Composable
private fun TvEqSpatialOutputPane(
    spatial: Boolean,
    spatialWidth: Float,
    loudness: Boolean,
    loudnessBypass: Boolean,
    balance: Float,
    float32: Boolean,
    usbDac: Boolean,
) {
    val context = LocalContext.current
    val widthSteps = listOf(1.25f, 1.50f, 1.80f, 2.20f)
    val balanceLabel = when {
        abs(balance) < 0.03f -> "Center"
        balance < 0f -> "Left ${(abs(balance) * 100).roundToInt()}%"
        else -> "Right ${(balance * 100).roundToInt()}%"
    }

    ProvideTvComfortScrolling(top = 18.dp, bottom = 18.dp) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .height(216.dp),
            contentPadding = PaddingValues(vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item(key = "spatial") {
                TvListRow(
                    title = stringResource(R.string.spatial_title),
                    subtitle = stringResource(R.string.spatial_detail),
                    value = if (spatial) "On" else "Off",
                    onClick = { EqualizerPref.setSpatial(context, !spatial) },
                )
            }
            item(key = "spatial_width") {
                TvListRow(
                    title = stringResource(R.string.spatial_width),
                    value = widthText(spatialWidth),
                    enabled = spatial,
                    onClick = {
                        val idx = widthSteps.indexOfFirst { abs(it - spatialWidth) < 0.12f }
                        val next = widthSteps[(idx + 1) % widthSteps.size]
                        EqualizerPref.setSpatialWidth(context, next)
                    },
                )
            }
            item(key = "sound_check") {
                TvListRow(
                    title = "Sound Check",
                    subtitle = "Smooth RMS loudness normalization (-14.5 LUFS target) with soft limiter",
                    value = if (loudness) "On" else "Off",
                    onClick = { BitChordAudioPrefs.setLoudnessNormalization(context, !loudness) },
                )
            }
            item(key = "speaker_bypass") {
                TvListRow(
                    title = "Bypass Sound Check on Built-in Speakers",
                    value = if (loudnessBypass) "On" else "Off",
                    enabled = loudness,
                    onClick = { BitChordAudioPrefs.setLoudnessOffOnSpeaker(context, !loudnessBypass) },
                )
            }
            item(key = "balance") {
                TvListRow(
                    title = "Stereo Balance",
                    subtitle = "Click to step Left / Center / Right",
                    value = balanceLabel,
                    onClick = {
                        val steps = listOf(-0.5f, -0.25f, 0f, 0.25f, 0.5f)
                        val cur = steps.indexOfFirst { abs(it - balance) < 0.08f }
                        val next = steps[(cur + 1) % steps.size]
                        EqualizerPref.setBalance(context, next)
                    },
                )
            }
            item(key = "float32") {
                TvListRow(
                    title = "32-bit Float PCM Engine",
                    subtitle = "High-headroom IEEE-754 floating-point audio output",
                    value = if (float32) "On" else "Off",
                    onClick = { BitChordAudioPrefs.setOutputFloat32(context, !float32) },
                )
            }
            item(key = "usb_dac") {
                TvListRow(
                    title = "Prefer USB DAC",
                    subtitle = "Automatically route playback to external USB audio interfaces",
                    value = if (usbDac) "On" else "Off",
                    onClick = { BitChordAudioPrefs.setPreferUsbDac(context, !usbDac) },
                )
            }
        }
    }
}

private fun formatSignedDb(db: Float): String {
    val r = db.roundToInt()
    return if (r > 0) "+$r dB" else "$r dB"
}

// ─────────────────────────────────────────────────────────────────────────────
// TV Interface Size (Zoom) Picker Dialog — 80% to 150% Live Preview
// ─────────────────────────────────────────────────────────────────────────────

@Composable
internal fun TvUiScaleDialog(
    currentScale: Float,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val currentPercent = (currentScale * 100).roundToInt()

    TvOverlayDialog(
        onDismissRequest = onDismiss,
        title = "Interface Size (Zoom)",
        message = "Current: $currentPercent% · Scales text, artwork, shelves & top bar cleanly",
        width = 456.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TvButton(
                    text = "Zoom Out (−10%)",
                    enabled = currentScale > 0.81f,
                    onClick = {
                        val next = (currentScale - 0.10f).coerceIn(0.80f, 1.50f)
                        TvDisplayPrefs.setUiScale(context, next)
                    },
                    modifier = Modifier.weight(1f),
                )
                TvButton(
                    text = "Reset 100%",
                    onClick = { TvDisplayPrefs.setUiScale(context, 1.00f) },
                    modifier = Modifier.weight(0.9f),
                )
                TvButton(
                    text = "Zoom In (+10%)",
                    icon = Icons.Rounded.ZoomIn,
                    enabled = currentScale < 1.49f,
                    onClick = {
                        val next = (currentScale + 0.10f).coerceIn(0.80f, 1.50f)
                        TvDisplayPrefs.setUiScale(context, next)
                    },
                    modifier = Modifier.weight(1f).tvInitialFocus(),
                )
            }

            ProvideTvComfortScrolling(top = 14.dp, bottom = 14.dp) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 200.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    items(TvDisplayPrefs.SCALE_STEPS, key = { it }) { step ->
                        val pct = (step * 100).roundToInt()
                        val selected = abs(step - currentScale) < 0.03f
                        TvListRow(
                            title = if (pct == 100) "100% (Default)" else "$pct%",
                            trailingIcon = if (selected) Icons.Rounded.Check else null,
                            onClick = { TvDisplayPrefs.setUiScale(context, step) },
                        )
                    }
                }
            }

            TvDialogButton(
                text = stringResource(R.string.tv_lyrics_done),
                onClick = onDismiss,
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// BitChord 4-Digit Profile PIN Dialog (Unlock & Set/Remove PIN)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
internal fun TvPinDialog(
    expectedPin: String?,
    title: String,
    subtitle: String,
    allowRemove: Boolean = false,
    onSuccess: (enteredPin: String) -> Unit,
    onRemovePin: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
) {
    var digits by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }

    TvOverlayDialog(
        onDismissRequest = { onDismiss?.invoke() },
        title = title,
        message = errorText ?: subtitle,
        width = 400.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(4) { i ->
                    val filled = i < digits.length
                    Box(
                        modifier = Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(if (filled) TvGlass.AppleRed else Color.White.copy(alpha = 0.20f)),
                    )
                }
            }

            val rows = listOf(
                listOf("1", "2", "3"),
                listOf("4", "5", "6"),
                listOf("7", "8", "9"),
                listOf("Clear", "0", "⌫"),
            )
            rows.forEachIndexed { rIdx, row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    row.forEachIndexed { cIdx, key ->
                        TvButton(
                            text = key,
                            onClick = {
                                errorText = null
                                when (key) {
                                    "Clear" -> digits = ""
                                    "⌫" -> if (digits.isNotEmpty()) digits = digits.dropLast(1)
                                    else -> if (digits.length < 4) {
                                        val next = digits + key
                                        digits = next
                                        if (next.length == 4) {
                                            if (expectedPin == null || next == expectedPin) {
                                                onSuccess(next)
                                            } else {
                                                digits = ""
                                                errorText = "Incorrect PIN — try again"
                                            }
                                        }
                                    }
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .then(if (rIdx == 0 && cIdx == 0) Modifier.tvInitialFocus() else Modifier),
                        )
                    }
                }
            }

            if (allowRemove && onRemovePin != null) {
                TvDialogButton(
                    text = "Remove PIN Lock",
                    destructive = true,
                    onClick = onRemovePin,
                )
            }
            if (onDismiss != null) {
                TvDialogButton(
                    text = "Cancel",
                    onClick = onDismiss,
                )
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// TV Scrobbling & Discord Rich Presence Setup Dialogs
// ─────────────────────────────────────────────────────────────────────────────

@Composable
internal fun TvScrobbleSetupDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lbEnabled = ScrobblePrefs.listenBrainzEnabled
    var lbToken by remember { mutableStateOf(ScrobblePrefs.listenBrainzToken) }
    var lbStatus by remember { mutableStateOf(ScrobblePrefs.listenBrainzUsername.ifBlank { "Not connected" }) }
    val lfmEnabled = ScrobblePrefs.lastfmEnabled
    val lfmUser = ScrobblePrefs.lastfmUsername
    val pendingCount = ScrobblePrefs.pendingOutboxCount

    TvOverlayDialog(
        onDismissRequest = onDismiss,
        title = "Scrobbling (ListenBrainz & Last.fm)",
        message = "Pending offline outbox: $pendingCount scrobbles",
        width = 480.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TvListRow(
                title = "ListenBrainz Scrobbling",
                value = if (lbEnabled) "On ($lbStatus)" else "Off",
                onClick = { ScrobblePrefs.setListenBrainzEnabled(context, !lbEnabled) },
                modifier = Modifier.tvInitialFocus(),
            )
            TvTextField(
                value = lbToken,
                onValueChange = { lbToken = it },
                placeholder = "ListenBrainz User Token",
                capitalization = KeyboardCapitalization.None,
                imeAction = ImeAction.Done,
            )
            TvButton(
                text = "Verify & Save ListenBrainz Token",
                isPrimary = true,
                enabled = lbToken.isNotBlank(),
                onClick = {
                    val trimmed = lbToken.trim()
                    scope.launch {
                        ListenBrainzScrobbleClient.validateToken(trimmed).onSuccess { uname ->
                            ScrobblePrefs.setListenBrainz(context, trimmed, uname, true)
                            lbStatus = uname
                            ScrobbleOutbox.flush(context)
                        }.onFailure { err ->
                            lbStatus = err.message ?: "Invalid token"
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            TvListRow(
                title = "Last.fm / Libre.fm",
                subtitle = if (lfmUser.isNotBlank()) "Signed in as $lfmUser" else "Sign in on phone or toggle session here",
                value = if (lfmEnabled) "On" else "Off",
                onClick = { ScrobblePrefs.setLastFmEnabled(context, !lfmEnabled) },
            )
            if (pendingCount > 0) {
                TvButton(
                    text = "Flush $pendingCount Queued Scrobbles Now",
                    onClick = { scope.launch { ScrobbleOutbox.flush(context) } },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            TvDialogButton(text = stringResource(R.string.tv_lyrics_done), onClick = onDismiss)
        }
    }
}

@Composable
internal fun TvDiscordSetupDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val enabled = DiscordPrefs.enabled
    val connected = DiscordPrefs.gatewayConnected
    val savedUser = DiscordPrefs.displayName.ifBlank { DiscordPrefs.username }
    var token by remember { mutableStateOf(DiscordPrefs.token) }
    var statusMsg by remember {
        mutableStateOf(
            when {
                connected && savedUser.isNotBlank() -> "Connected as $savedUser"
                savedUser.isNotBlank() -> "Configured for $savedUser"
                else -> "Paste Discord token to broadcast Listening status"
            },
        )
    }

    TvOverlayDialog(
        onDismissRequest = onDismiss,
        title = "Discord Rich Presence",
        message = statusMsg,
        width = 480.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TvListRow(
                title = "Broadcast Listening Activity",
                value = if (enabled) "On" else "Off",
                onClick = { DiscordPrefs.setEnabled(context, !enabled) },
                modifier = Modifier.tvInitialFocus(),
            )
            TvTextField(
                value = token,
                onValueChange = { token = it },
                placeholder = "Discord Token",
                leadingIcon = Icons.Rounded.Lock,
                capitalization = KeyboardCapitalization.None,
                imeAction = ImeAction.Done,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TvButton(
                    text = "Save & Connect",
                    isPrimary = true,
                    enabled = token.isNotBlank(),
                    onClick = {
                        val trimmed = token.trim()
                        scope.launch {
                            DiscordApiHelper.verifyToken(trimmed).onSuccess { profile ->
                                DiscordPrefs.setAccount(context, trimmed, profile.username, profile.globalName)
                                statusMsg = "Connected as ${profile.globalName}"
                            }.onFailure {
                                statusMsg = "Could not verify token"
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                if (DiscordPrefs.isSignedIn) {
                    TvButton(
                        text = "Sign Out",
                        destructive = true,
                        onClick = {
                            DiscordPrefs.disconnect(context)
                            token = ""
                            statusMsg = "Signed out"
                        },
                        modifier = Modifier.weight(0.75f),
                    )
                }
            }
            TvDialogButton(text = stringResource(R.string.tv_lyrics_done), onClick = onDismiss)
        }
    }
}
