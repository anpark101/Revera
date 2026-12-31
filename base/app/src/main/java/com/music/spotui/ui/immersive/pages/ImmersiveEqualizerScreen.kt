package com.music.spotui.ui.immersive.pages

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import app.myspoti.engine.R
import com.music.spotui.data.preferences.BitChordAudioPrefs
import com.music.spotui.data.preferences.EqPreset
import com.music.spotui.data.preferences.EqualizerPref
import com.music.spotui.di.EqBands
import com.music.spotui.di.Spatial
import com.music.spotui.di.UsbDacRouter
import com.music.spotui.ui.immersive.Immersive
import com.music.spotui.ui.look.ThinSlider
import com.music.spotui.ui.screens.dbText
import com.music.spotui.ui.screens.eqBandLabel
import com.music.spotui.ui.screens.eqPresetLabel
import com.music.spotui.ui.screens.speedText
import com.music.spotui.ui.screens.widthStep
import com.music.spotui.ui.screens.widthText
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Settings > Playback > Equalizer (Immersive): Revera + BitChord audio engine controls in grouped
 * cards — 10-band Graphic EQ, interactive 2D Dynamic Tone Pad, 17 presets, Sound Check loudness
 * normalization, Stereo Balance, Spatial Audio, 32-bit Float PCM, and USB DAC routing.
 */
@Composable
fun ImmersiveEqualizerScreen(navController: NavController) {
    val ctx = LocalContext.current
    val pref = EqualizerPref
    val chooseProfile = com.music.spotui.ui.screens.rememberAutoEqChooser()
    var presets by rememberSaveable { mutableStateOf(false) }

    if (presets) {
        BackHandler { presets = false }
        ImmersivePage(title = stringResource(R.string.equalizer_preset), onBack = { presets = false }) {
            immersiveGroup("presets") {
                for (p in EqPreset.entries.filter { it != EqPreset.CUSTOM || pref.preset == EqPreset.CUSTOM }) row {
                    ImmersiveChoiceRow(
                        title = stringResource(eqPresetLabel(p)),
                        selected = !pref.dynamicMode && pref.preset == p,
                        onClick = { pref.setPreset(ctx, p); presets = false },
                    )
                }
            }
        }
        return
    }

    ImmersivePage(title = stringResource(R.string.equalizer_title), onBack = { navController.popBackStack() }) {
        immersiveBlock("scope") {
            Text(stringResource(R.string.equalizer_scope), style = Immersive.Caption, textAlign = TextAlign.Start)
        }
        immersiveGroup("eq", footerRes = R.string.equalizer_enable_detail) {
            row {
                ImmersiveSwitchRow(
                    title = stringResource(R.string.equalizer_enable),
                    checked = pref.enabled,
                    onChecked = { pref.setEnabled(ctx, it) },
                )
            }
            row {
                ImmersiveSegmentedControl(
                    options = listOf("10-Band Graphic", "Dynamic Tone Pad"),
                    selectedIndex = if (pref.dynamicMode) 1 else 0,
                    onSelect = { idx -> pref.setDynamicMode(ctx, idx == 1) },
                    modifier = Modifier.padding(12.dp),
                )
            }
            if (!pref.dynamicMode) {
                row {
                    ImmersiveSwitchRow(
                        title = stringResource(R.string.equalizer_autoeq),
                        checked = pref.enabled && pref.autoEqEnabled,
                        onChecked = { if (it && pref.autoEqName == null) chooseProfile() else pref.setAutoEqEnabled(ctx, it) },
                        detail = stringResource(R.string.equalizer_autoeq_detail),
                    )
                }
                row {
                    ImmersiveGroupRow(
                        title = stringResource(R.string.autoeq_browse),
                        value = pref.autoEqName ?: stringResource(R.string.equalizer_autoeq_none),
                        chevron = true,
                        onClick = { chooseProfile() },
                    )
                }
                row {
                    ImmersiveGroupRow(
                        title = stringResource(R.string.equalizer_preset),
                        value = pref.autoEqName.takeIf { pref.autoEqEnabled } ?: stringResource(eqPresetLabel(pref.preset)),
                        chevron = true,
                        enabled = pref.enabled && !pref.autoEqEnabled,
                        onClick = { presets = true },
                    )
                }
            }
        }

        if (pref.dynamicMode) {
            immersiveGroup("tone_pad") {
                row {
                    ImmersiveTonePadCard(
                        toneX = pref.toneX,
                        toneY = pref.toneY,
                        focused = pref.toneFocused,
                        enabled = pref.enabled,
                        onUpdate = { nx, ny ->
                            if (!pref.enabled) pref.setEnabled(ctx, true)
                            pref.setTonePad(ctx, nx, ny, pref.toneFocused)
                        },
                    )
                }
                row {
                    ImmersiveSwitchRow(
                        title = "Focused Curve Slope",
                        detail = "Tighter midrange & presence Q instead of broad shelving.",
                        checked = pref.toneFocused,
                        onChecked = { pref.setTonePad(ctx, pref.toneX, pref.toneY, it) },
                    )
                }
                row {
                    ImmersiveGroupRow(
                        title = "Reset Tone Pad to Center",
                        enabled = pref.toneX != 0 || pref.toneY != 0,
                        onClick = { pref.setTonePad(ctx, 0, 0, pref.toneFocused) },
                    )
                }
            }
        } else {
            immersiveLazyGroup("bands", EqBands.COUNT + 2, R.string.equalizer_bands, R.string.equalizer_preamp_detail) { index ->
                val editable = pref.enabled && !pref.autoEqEnabled
                when (index) {
                    EqBands.COUNT -> DbRow(
                        label = stringResource(R.string.equalizer_preamp),
                        value = pref.preamp,
                        min = EqBands.PREAMP_MIN_DB,
                        max = EqBands.PREAMP_MAX_DB,
                        enabled = editable,
                        onChange = { pref.setPreamp(ctx, it, save = false) },
                        onDone = { pref.save(ctx) },
                    )
                    EqBands.COUNT + 1 -> ImmersiveGroupRow(
                        title = stringResource(R.string.equalizer_reset),
                        enabled = editable,
                        onClick = { pref.setPreset(ctx, EqPreset.FLAT) },
                    )
                    else -> DbRow(
                        label = eqBandLabel(index),
                        value = pref.gains[index],
                        min = EqBands.MIN_DB,
                        max = EqBands.MAX_DB,
                        enabled = editable,
                        onChange = { pref.setGain(ctx, index, it, save = false) },
                        onDone = { pref.save(ctx) },
                    )
                }
            }
        }

        immersiveGroup("sound_check") {
            row {
                ImmersiveSwitchRow(
                    title = "Sound Check",
                    detail = "Smooth RMS loudness normalization (-14.5 LUFS target) with peak ceiling protection.",
                    checked = BitChordAudioPrefs.loudnessNormalization,
                    onChecked = { BitChordAudioPrefs.setLoudnessNormalization(ctx, it) },
                )
            }
            row {
                ImmersiveSwitchRow(
                    title = "Bypass on Built-in Speaker",
                    detail = "Skip loudness leveling when playing through the phone speaker.",
                    checked = BitChordAudioPrefs.loudnessOffOnSpeaker,
                    onChecked = { BitChordAudioPrefs.setLoudnessOffOnSpeaker(ctx, it) },
                )
            }
            row {
                BalanceRow(
                    balance = pref.balance,
                    onChange = { pref.setBalance(ctx, it, save = false) },
                    onDone = { pref.setBalance(ctx, pref.balance, save = true) },
                )
            }
            if (abs(pref.balance) >= 0.02f) {
                row {
                    ImmersiveGroupRow(
                        title = "Center Stereo Balance",
                        onClick = { pref.setBalance(ctx, 0f, save = true) },
                    )
                }
            }
        }

        immersiveGroup("spatial", headerRes = R.string.spatial_title, footerRes = R.string.spatial_detail) {
            row {
                ImmersiveSwitchRow(
                    title = stringResource(R.string.spatial_enable),
                    checked = pref.spatial,
                    onChecked = { pref.setSpatial(ctx, it) },
                )
            }
            row {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp),
                ) {
                    Text(
                        text = stringResource(R.string.spatial_width),
                        style = Immersive.Body.copy(color = if (pref.spatial) Immersive.Text else Immersive.TextTertiary),
                        modifier = Modifier.width(64.dp),
                    )
                    val min = Spatial.MIN_WIDTH
                    val max = Spatial.MAX_WIDTH
                    ThinSlider(
                        value = (pref.spatialWidth - min) / (max - min),
                        onValueChange = { if (pref.spatial) pref.setSpatialWidth(ctx, widthStep(min + it * (max - min)), save = false) },
                        onValueChangeFinished = { pref.setSpatialWidth(ctx, pref.spatialWidth) },
                        modifier = Modifier.weight(1f),
                        activeColor = if (pref.spatial) Immersive.Accent else Immersive.TextTertiary,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(widthText(pref.spatialWidth), style = Immersive.Caption, modifier = Modifier.width(56.dp), textAlign = TextAlign.End)
                }
            }
        }
        immersiveReverbSection(ctx)

        immersiveGroup("hi_res_output") {
            row {
                ImmersiveSwitchRow(
                    title = "32-bit Float PCM Engine",
                    detail = "Output high-headroom IEEE-754 floating-point PCM when DSP is flat.",
                    checked = BitChordAudioPrefs.outputFloat32,
                    onChecked = { BitChordAudioPrefs.setOutputFloat32(ctx, it) },
                )
            }
            row {
                val dacName = UsbDacRouter.attachedUsbName
                ImmersiveSwitchRow(
                    title = "Prefer USB DAC",
                    detail = if (dacName != null) "Connected: $dacName" else "Automatically route playback to external USB DACs and headsets.",
                    checked = BitChordAudioPrefs.preferUsbDac,
                    onChecked = { BitChordAudioPrefs.setPreferUsbDac(ctx, it) },
                )
            }
        }
        immersiveGroup("speed", headerRes = R.string.equalizer_speed, footerRes = R.string.equalizer_speed_detail) {
            row {
                ImmersiveSegmentedControl(
                    options = EqualizerPref.SPEEDS.map(::speedText),
                    selectedIndex = EqualizerPref.SPEEDS.indexOf(pref.speed).coerceAtLeast(0),
                    onSelect = { pref.setSpeed(ctx, EqualizerPref.SPEEDS[it]) },
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
        immersivePitchSection(ctx)
        immersiveGroup("silences") {
            row {
                ImmersiveSwitchRow(
                    title = stringResource(R.string.equalizer_skip_silence),
                    checked = pref.skipSilence,
                    onChecked = { pref.setSkipSilence(ctx, it) },
                    detail = stringResource(R.string.equalizer_skip_silence_detail),
                )
            }
        }
    }
}

@Composable
private fun ImmersiveTonePadCard(
    toneX: Int,
    toneY: Int,
    focused: Boolean,
    enabled: Boolean,
    onUpdate: (Int, Int) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(196.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color.White.copy(alpha = 0.06f))
                .pointerInput(focused) {
                    detectTapGestures { pos ->
                        val nx = (((pos.x / size.width) * 10f) - 5f).roundToInt().coerceIn(-5, 5)
                        val ny = (5f - ((pos.y / size.height) * 10f)).roundToInt().coerceIn(-5, 5)
                        onUpdate(nx, ny)
                    }
                }
                .pointerInput(focused) {
                    detectDragGestures { change, _ ->
                        change.consume()
                        val pos = change.position
                        val nx = (((pos.x / size.width) * 10f) - 5f).roundToInt().coerceIn(-5, 5)
                        val ny = (5f - ((pos.y / size.height) * 10f)).roundToInt().coerceIn(-5, 5)
                        onUpdate(nx, ny)
                    }
                },
        ) {
            val accent = if (enabled) Immersive.Accent else Immersive.TextTertiary
            Canvas(modifier = Modifier.fillMaxSize()) {
                val midX = size.width / 2f
                val midY = size.height / 2f
                val grid = Color.White.copy(alpha = 0.12f)
                drawLine(grid, Offset(midX, 14f), Offset(midX, size.height - 14f), strokeWidth = 1.5f)
                drawLine(grid, Offset(14f, midY), Offset(size.width - 14f, midY), strokeWidth = 1.5f)
                val px = (((toneX + 5f) / 10f) * (size.width - 40f)) + 20f
                val py = (((5f - toneY) / 10f) * (size.height - 40f)) + 20f
                drawCircle(accent.copy(alpha = 0.28f), radius = 24f, center = Offset(px, py))
                drawCircle(Color.White, radius = 9f, center = Offset(px, py))
            }
            Text("Warm", style = Immersive.Caption, modifier = Modifier.align(Alignment.CenterStart).padding(start = 10.dp))
            Text("Bright", style = Immersive.Caption, modifier = Modifier.align(Alignment.CenterEnd).padding(end = 10.dp))
            Text("Mid-Forward", style = Immersive.Caption, modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp))
            Text("Scooped", style = Immersive.Caption, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp))
        }
        val xDesc = when {
            toneX < 0 -> "Warm (${toneX})"
            toneX > 0 -> "Bright (+${toneX})"
            else -> "Neutral Tilt"
        }
        val yDesc = when {
            toneY < 0 -> "Scooped (${toneY})"
            toneY > 0 -> "Mid-Forward (+${toneY})"
            else -> "Flat Mids"
        }
        Text(
            text = "$xDesc · $yDesc · ${if (focused) "Focused" else "Broad"}",
            style = Immersive.Caption,
        )
    }
}

@Composable
private fun BalanceRow(
    balance: Float,
    onChange: (Float) -> Unit,
    onDone: () -> Unit,
) {
    val label = when {
        abs(balance) < 0.03f -> "Center"
        balance < 0f -> "L ${(abs(balance) * 100).roundToInt()}%"
        else -> "R ${(balance * 100).roundToInt()}%"
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp),
    ) {
        Text("Balance", style = Immersive.Body, modifier = Modifier.width(72.dp))
        ThinSlider(
            value = (balance + 1f) / 2f,
            onValueChange = { onChange((it * 2f - 1f).coerceIn(-1f, 1f)) },
            onValueChangeFinished = onDone,
            modifier = Modifier.weight(1f),
            activeColor = Immersive.Accent,
        )
        Spacer(Modifier.width(10.dp))
        Text(label, style = Immersive.Caption, modifier = Modifier.width(56.dp), textAlign = TextAlign.End)
    }
}

/** One band (or the preamp): its name, the look's thin slider in 0.5 dB steps, its gain. */
@Composable
private fun DbRow(
    label: String,
    value: Float,
    min: Float,
    max: Float,
    enabled: Boolean,
    onChange: (Float) -> Unit,
    onDone: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp)) {
        Text(label, style = Immersive.Body.copy(color = if (enabled) Immersive.Text else Immersive.TextTertiary), modifier = Modifier.width(64.dp))
        ThinSlider(
            value = ((value - min) / (max - min)).coerceIn(0f, 1f),
            onValueChange = { if (enabled) onChange(Math.round((min + it * (max - min)) * 2) / 2f) },
            onValueChangeFinished = onDone,
            modifier = Modifier.weight(1f),
            activeColor = if (enabled) Immersive.Accent else Immersive.TextTertiary,
        )
        Spacer(Modifier.width(10.dp))
        Text(stringResource(R.string.equalizer_db, dbText(value)), style = Immersive.Caption, modifier = Modifier.width(56.dp), textAlign = TextAlign.End)
    }
}
