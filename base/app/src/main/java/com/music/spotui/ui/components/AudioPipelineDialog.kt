/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * app/src/main/java/com/music/bitchord/ui/components/AudioPipelineDialog.kt (v1.12).
 * Integrated for Revera.
 */
package com.music.spotui.ui.components

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.spotui.automix.AutoMix
import com.music.spotui.cast.CastPlayback
import com.music.spotui.data.preferences.BitChordAudioPrefs
import com.music.spotui.data.preferences.BitPerfectMode
import com.music.spotui.data.preferences.EqualizerPref
import com.music.spotui.data.preferences.OutputPcmMode
import com.music.spotui.di.BitPerfectOutput
import com.music.spotui.di.DacVolume
import com.music.spotui.di.DeviceCodecs
import com.music.spotui.di.Equalizer
import com.music.spotui.di.LocalPlayer
import com.music.spotui.di.LoudnessSpeakerGate
import com.music.spotui.di.NerdStats
import com.music.spotui.di.SmartBufferProtocol
import com.music.spotui.di.SmartTrackBuffer
import com.music.spotui.di.SongPlayer
import com.music.spotui.di.Spatial
import com.music.spotui.di.StereoBalance
import com.music.spotui.di.bitExactVerdict
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText
import com.music.spotui.ui.theme.tone
import java.util.Locale
import kotlin.math.abs

private val LosslessGreen = Color(0xFF34C759)
private val SignalGold = Color(0xFFFFB340)
private val DspPurple = Color(0xFFAF52DE)

/**
 * BitChord v1.12 visual 5-stage Audio Signal Path bottom sheet (`Track Info -> Decoder ->
 * Rate Matching -> DSP Chain -> Output Device`), complete with animated vertical signal pulse,
 * bit-exactness verdict badge, Smart Track Buffer telemetry, and hardware USB DAC volume control.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioPipelineSheet(
    onDismiss: () -> Unit,
    onOpenRawTelemetry: (() -> Unit)? = null,
) {
    LookSheet(onDismissRequest = onDismiss, containerColor = tone(0xFF1A1A1E)) {
        AudioPipelineContent(
            onOpenRawTelemetry = onOpenRawTelemetry,
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 20.dp),
        )
    }
}

@Composable
fun AudioPipelineDialog(
    onDismiss: () -> Unit,
    onOpenRawTelemetry: (() -> Unit)? = null,
) = AudioPipelineSheet(onDismiss = onDismiss, onOpenRawTelemetry = onOpenRawTelemetry)

@Composable
fun AudioPipelineContent(
    modifier: Modifier = Modifier,
    onOpenRawTelemetry: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val stats by NerdStats.current
    val bp by BitPerfectOutput.status.collectAsState()
    val smart by SmartTrackBuffer.status.collectAsState()
    val playing = SongPlayer.isPlaying()

    val am = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    val nativeMixerHz = remember(am) {
        am?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 48_000
    }
    val routeInfo = remember(am, bp.deviceName, CastPlayback.active) {
        describeActiveRoute(am, bp)
    }

    val activeDsp = remember(
        bp.active,
        EqualizerPref.preset,
        EqualizerPref.dynamicMode,
        BitChordAudioPrefs.karaokeEnabled,
        Spatial.current,
        BitChordAudioPrefs.loudnessNormalization,
        StereoBalance.current,
        AutoMix.on,
    ) {
        NerdStats.activeDspStages()
    }

    val resampledByMixer = !bp.active && !stats.offloadActive &&
        stats.sampleRateHz > 0 && stats.sampleRateHz != nativeMixerHz
    val (isExact, verdictText) = bitExactVerdict(
        bitPerfectActive = bp.active,
        bitPerfectExact = bp.exact,
        bitPerfectVerified = bp.verified,
        dacLimited = bp.dacLimited,
        resampledBySystem = resampledByMixer,
        activeDspStages = activeDsp,
    )

    val pulseTransition = rememberInfiniteTransition(label = "signal_pulse")
    val flowProgress by pulseTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "flow_progress",
    )

    val signalTint = when {
        bp.active && bp.exact -> LosslessGreen
        stats.isHiRes -> LosslessGreen
        activeDsp.isNotEmpty() -> DspPurple
        else -> SignalGold
    }

    var stage0Y by remember { mutableFloatStateOf(0f) }
    var stage4Y by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val iconCenterX = with(density) { 38.dp.toPx() }
    val iconHalfY = with(density) { 18.dp.toPx() }

    Column(modifier = modifier) {
        // Header + Verdict Pill
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Signal Path",
                    color = AppText,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = if (isExact) "Lossless / Bit-Exact Pipeline" else "Enhanced Audio Pipeline",
                    color = signalTint,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (onOpenRawTelemetry != null) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.08f))
                        .clickable(onClick = onOpenRawTelemetry)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = "Stats for Nerds",
                        color = AppText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        // Verdict Summary Card
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(signalTint.copy(alpha = 0.12f))
                .border(1.dp, signalTint.copy(alpha = 0.32f), RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Text(
                text = verdictText,
                color = Color.White.copy(alpha = 0.92f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
        }

        // Hardware USB DAC Volume Slider (visible when UAC1/UAC2 Feature Unit volume is active)
        if (bp.dacVolumeAvailable) {
            val frac = DacVolume.fractionForDb(bp.dacVolumeDb, bp.dacMinDb, bp.dacMaxDb)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.05f))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Hardware DAC Volume",
                        color = AppText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = String.format(Locale.US, "%.1f dB", bp.dacVolumeDb),
                        color = LosslessGreen,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Slider(
                    value = frac,
                    onValueChange = { BitPerfectOutput.setHardwareVolumeFraction(context, it) },
                    steps = DacVolume.STEPS - 1,
                    colors = SliderDefaults.colors(
                        thumbColor = LosslessGreen,
                        activeTrackColor = LosslessGreen,
                    ),
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        // 5-Stage Pipeline with Animated Signal Bus
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    if (stage4Y > stage0Y) {
                        val yStart = stage0Y + iconHalfY
                        val yEnd = stage4Y + iconHalfY
                        drawLine(
                            color = Color.White.copy(alpha = 0.14f),
                            start = Offset(iconCenterX, yStart),
                            end = Offset(iconCenterX, yEnd),
                            strokeWidth = 2.dp.toPx(),
                        )
                        if (playing) {
                            val pulseY = yStart + (yEnd - yStart) * flowProgress
                            val glowLen = 46.dp.toPx()
                            drawLine(
                                brush = Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        signalTint.copy(alpha = 0.85f),
                                        Color.Transparent,
                                    ),
                                    startY = pulseY - glowLen,
                                    endY = pulseY + glowLen,
                                ),
                                start = Offset(iconCenterX, (pulseY - glowLen).coerceAtLeast(yStart)),
                                end = Offset(iconCenterX, (pulseY + glowLen).coerceAtMost(yEnd)),
                                strokeWidth = 3.dp.toPx(),
                            )
                            drawCircle(
                                color = signalTint,
                                radius = 4.5.dp.toPx(),
                                center = Offset(iconCenterX, pulseY),
                            )
                        }
                    }
                },
        ) {
            // Stage 0: Source & Track Format
            PipelineStageRow(
                icon = Icons.Rounded.MusicNote,
                title = "Source",
                badge = stats.qualityBadge ?: stats.codec.ifBlank { "Stream" },
                tint = if (stats.isLossless) LosslessGreen else SignalGold,
                lit = playing && flowProgress < 0.25f,
                modifier = Modifier.onGloballyPositioned { stage0Y = it.positionInParent().y },
                rows = buildList {
                    if (stats.sourceLabel.isNotBlank()) add("Origin" to stats.sourceLabel)
                    if (stats.codec.isNotBlank()) add("Codec" to stats.codec)
                    if (stats.sampleRateHz > 0) {
                        val depthStr = if (stats.bitDepth > 0) "${stats.bitDepth}-bit / " else ""
                        add("Format" to "$depthStr${formatKhz(stats.sampleRateHz)}")
                    }
                    if (stats.bitrateKbps > 0) add("Bitrate" to "${stats.bitrateKbps} kbps")
                    if (stats.channels > 0) add("Channels" to if (stats.channels == 2) "Stereo (2.0)" else "${stats.channels} ch")
                    if (BitChordAudioPrefs.smartTrackBuffer) {
                        add("Smart Buffer" to smart.statusLabel())
                    } else if (smart.state != SmartBufferProtocol.BufferState.IDLE) {
                        add("Buffer" to smart.statusLabel())
                    }
                },
            )

            // Stage 1: Decoder
            val localActive = LocalPlayer.active.value
            PipelineStageRow(
                icon = Icons.Rounded.Memory,
                title = "Decoder",
                badge = when {
                    stats.offloadActive -> "Hardware DSP"
                    localActive -> "Media3 Native"
                    else -> "Account Engine"
                },
                tint = if (stats.isLossless || stats.offloadActive) LosslessGreen else SignalGold,
                lit = playing && flowProgress in 0.18f..0.45f,
                rows = buildList {
                    add(
                        "Engine" to when {
                            CastPlayback.active -> "Remote Cast / Sonos Receiver"
                            localActive -> "ExoPlayer 1.8 AudioRenderer"
                            else -> "Revera Native / Account Decoder"
                        },
                    )
                    val pcmOut = when {
                        bp.active -> "${bp.sourceBits.takeIf { it > 0 } ?: 24}-bit Integer PCM"
                        BitChordAudioPrefs.outputPcmMode == OutputPcmMode.FLOAT_32 || BitChordAudioPrefs.outputFloat32 -> "32-bit IEEE Float PCM"
                        else -> "${stats.bitDepth.takeIf { it > 0 } ?: 16}-bit Integer PCM"
                    }
                    add("Decoded Stream" to pcmOut)
                    if (DeviceCodecs.playsDolbyAtmos) {
                        add("Dolby Atmos" to if (DeviceCodecs.atmosWanted) "Enabled (Hardware JOC)" else "Hardware Capable")
                    }
                },
            )

            // Stage 2: Sample Rate & Resampler
            val rateBadge = when {
                bp.active && !bp.dacLimited -> "Bit-Exact Rate"
                bp.active && bp.dacLimited -> "Kaiser Sinc"
                stats.offloadActive -> "Direct Offload"
                resampledByMixer -> "Mixer SRC"
                else -> "Native Rate"
            }
            PipelineStageRow(
                icon = Icons.Rounded.GraphicEq,
                title = "Sample Rate Matching",
                badge = rateBadge,
                tint = if (!resampledByMixer && !bp.dacLimited) LosslessGreen else SignalGold,
                lit = playing && flowProgress in 0.38f..0.65f,
                rows = buildList {
                    if (bp.active) {
                        if (bp.dacLimited) {
                            add("Resampler" to "64-Tap Polyphase Kaiser Sinc + TPDF Dither")
                            add("Conversion" to "${formatKhz(bp.sourceRateHz)} → ${formatKhz(bp.sampleRateHz)} (${bp.outputBits}-bit)")
                        } else {
                            add("Clock" to "Locked at ${formatKhz(bp.sampleRateHz)} (${bp.outputBits}-bit)")
                        }
                    } else {
                        val inHz = stats.sampleRateHz.takeIf { it > 0 }?.let(::formatKhz) ?: "Auto"
                        add("Stream Rate" to inHz)
                        add("System Mixer" to formatKhz(nativeMixerHz))
                    }
                },
            )

            // Stage 3: DSP Chain
            PipelineStageRow(
                icon = Icons.Rounded.Tune,
                title = "DSP Processing",
                badge = when {
                    bp.active -> "Bypassed (Bit-Perfect)"
                    activeDsp.isEmpty() -> "Passthrough"
                    else -> "${activeDsp.size} Active"
                },
                tint = if (bp.active || activeDsp.isEmpty()) LosslessGreen else DspPurple,
                lit = playing && flowProgress in 0.58f..0.85f,
                rows = buildList {
                    if (bp.active) {
                        add("Software DSP" to "100% Bypassed (Unscaled Integer Samples)")
                    } else {
                        val eqLabel = if (EqualizerPref.dynamicMode) "Dynamic Tone Pad" else EqualizerPref.preset.displayName
                        add("Equalizer" to if (Equalizer.current?.flat != false) "Flat (Bypassed)" else eqLabel)
                        add(
                            "Sound Check" to if (LoudnessSpeakerGate.effectiveNormalizationActive()) {
                                "Active (-14.5 LUFS Target)"
                            } else {
                                "Bypassed"
                            },
                        )
                        val spWidth = Spatial.current
                        add(
                            "Spatial Audio" to if (spWidth != null && spWidth > 1f) {
                                val xf = if (BitChordAudioPrefs.spatialCrossfeed) " + 15 ms Crossfeed" else ""
                                String.format(Locale.US, "%.1fx Width%s", spWidth, xf)
                            } else {
                                "Off (Bypassed)"
                            },
                        )
                        add("Karaoke Stems" to if (BitChordAudioPrefs.isKaraokeProcessingActive()) "Active (4-Stem)" else "Off")
                        if (abs(StereoBalance.current) >= 0.01f) {
                            add("Stereo Balance" to String.format(Locale.US, "%+.2f", StereoBalance.current))
                        }
                    }
                },
            )

            // Stage 4: Output Hardware
            PipelineStageRow(
                icon = Icons.Rounded.Headphones,
                title = "Output Device",
                badge = routeInfo.badge,
                tint = if (bp.active) LosslessGreen else AppAccent,
                lit = playing && flowProgress >= 0.78f,
                modifier = Modifier.onGloballyPositioned { stage4Y = it.positionInParent().y },
                rows = buildList {
                    add("Device" to routeInfo.name)
                    add("Transport" to routeInfo.transport)
                    if (bp.mode != BitPerfectMode.OFF) {
                        add(
                            "Bit-Perfect Mode" to if (bp.active) {
                                "${bp.mode.label} (${bp.driver})"
                            } else {
                                "${bp.mode.label} — ${bp.fallbackReason ?: "Standby"}"
                            },
                        )
                    }
                },
            )
        }
    }
}

@Composable
private fun PipelineStageRow(
    icon: ImageVector,
    title: String,
    badge: String,
    tint: Color,
    lit: Boolean,
    rows: List<Pair<String, String>>,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 7.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(if (lit) tint.copy(alpha = 0.26f) else Color(0xFF26262C))
                .border(
                    width = if (lit) 1.5.dp else 1.dp,
                    color = if (lit) tint else tint.copy(alpha = 0.42f),
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .background(Color.White.copy(alpha = 0.05f))
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    color = AppText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(tint.copy(alpha = 0.16f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = badge,
                        color = tint,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            rows.forEach { (label, value) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                ) {
                    Text(
                        text = label,
                        color = AppMuted,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(0.40f),
                    )
                    Text(
                        text = value,
                        color = AppText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(0.60f),
                    )
                }
            }
        }
    }
}

private data class RouteDescription(
    val name: String,
    val badge: String,
    val transport: String,
)

private fun describeActiveRoute(
    am: AudioManager?,
    bp: BitPerfectOutput.Status,
): RouteDescription {
    if (CastPlayback.active) {
        return RouteDescription(
            name = "Cast / Sonos Speaker",
            badge = "Network",
            transport = "Network Stream Cast",
        )
    }
    if (bp.active) {
        return RouteDescription(
            name = bp.deviceName.ifBlank { "External DAC" },
            badge = if (bp.verified) "Bit-Perfect" else "Direct DAC",
            transport = bp.driver,
        )
    }
    val outputs = am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
    val external = outputs.firstOrNull {
        it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
            it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
            it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            it.type == AudioDeviceInfo.TYPE_HDMI ||
            it.type == AudioDeviceInfo.TYPE_HDMI_EARC
    } ?: outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }

    if (external == null) {
        return RouteDescription("Phone Speaker", "Speaker", "Android AudioTrack")
    }
    val prod = external.productName?.toString()?.takeIf { it.isNotBlank() }
    return when (external.type) {
        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE ->
            RouteDescription(prod ?: "USB DAC", "USB Audio", "Android USB AudioTrack")
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER ->
            RouteDescription(prod ?: "Bluetooth Audio", "Bluetooth", "Bluetooth A2DP / LE Audio")
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET ->
            RouteDescription(prod ?: "Wired Headphones", "Wired", "Analog / Internal DAC")
        AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_EARC ->
            RouteDescription(prod ?: "HDMI / eARC", "HDMI", "Digital HDMI Output")
        else ->
            RouteDescription(prod ?: "Built-in Speaker", "Speaker", "Android AudioTrack")
    }
}

private fun formatKhz(hz: Int): String =
    if (hz % 1000 == 0) "${hz / 1000} kHz" else String.format(Locale.US, "%.1f kHz", hz / 1000.0)
