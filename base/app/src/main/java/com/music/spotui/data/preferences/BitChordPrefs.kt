/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * app/src/main/java/com/music/bitchord/data/settings/AppSettings.kt and data/stats/Backup.kt.
 * Integrated for Revera, 2026-11.
 */
package com.music.spotui.data.preferences

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.os.Build
import android.view.Window
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private const val BC_PREF = "bitchord_revera_prefs"

private fun bcPrefs(context: Context) = context.getSharedPreferences(BC_PREF, Context.MODE_PRIVATE)

private fun safeAppPrefs() = runCatching { bcPrefs(com.music.spotui.di.Graph.app) }.getOrNull()

// ─────────────────────────────────────────────────────────────────────────────
// Interface Zoom / UI Scale (Mobile, Tablet & Foldable; TV uses TvDisplayPrefs)
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Scales [androidx.compose.ui.platform.LocalDensity] across the entire application so cards,
 * typography, controls, bars, and sheets zoom uniformly from 80% up to 150%.
 */
object UiScalePref {
    private const val KEY = "ui_scale"
    val STEPS: List<Float> = listOf(0.80f, 0.90f, 0.95f, 1.00f, 1.05f, 1.10f, 1.15f, 1.25f, 1.35f, 1.50f)

    var scale by mutableFloatStateOf(
        safeAppPrefs()?.getFloat(KEY, 1.0f)?.coerceIn(0.80f, 1.50f) ?: 1.0f,
    )
        private set

    val percent: Int get() = (scale * 100f).roundToInt()

    fun set(context: Context, value: Float) {
        val clamped = value.coerceIn(0.80f, 1.50f)
        scale = clamped
        bcPrefs(context).edit().putFloat(KEY, clamped).apply()
    }

    fun step(context: Context, delta: Int) {
        val idx = STEPS.indexOfFirst { abs(it - scale) < 0.03f }.let { if (it < 0) 3 else it }
        val next = STEPS[(idx + delta).coerceIn(0, STEPS.lastIndex)]
        set(context, next)
    }

    fun reload(context: Context) {
        scale = bcPrefs(context).getFloat(KEY, 1.0f).coerceIn(0.80f, 1.50f)
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Audio Pipeline & DSP Preferences (Bit-Perfect, Smart Buffer, Sound Check, Spatial, Atmos)
// ─────────────────────────────────────────────────────────────────────────────

enum class BitPerfectMode(val id: String, val label: String, val subtitle: String) {
    OFF(
        id = "off",
        label = "Off",
        subtitle = "Standard Android audio pipeline with Equalizer, Spatial Audio & AutoMix",
    ),
    USB_DIRECT(
        id = "usb_direct",
        label = "USB Direct (UAC1 / UAC2)",
        subtitle = "Bypass mixer on USB DACs with hardware USB Feature Unit dB volume control",
    ),
    DAP_EXCLUSIVE(
        id = "dap_exclusive",
        label = "DAP / Wired Exclusive",
        subtitle = "Pin output to wired headphone / internal Hi-Res DAC at native sample rate",
    ),
    USB_ANDROID(
        id = "usb_android",
        label = "USB (Android 14+ Bit-Perfect)",
        subtitle = "Use Android 14+ MIXER_BEHAVIOR_BIT_PERFECT bypass on supported USB DACs",
    ),
    ;

    companion object {
        fun fromId(id: String?): BitPerfectMode = entries.firstOrNull { it.id == id } ?: OFF
    }
}

enum class OutputPcmMode(val id: String, val label: String, val subtitle: String) {
    AUTO("auto", "Auto", "Match decoded track precision automatically"),
    FLOAT_32("float_32", "32-bit Float", "IEEE-754 floating-point headroom across DSP stages"),
    PCM_24("pcm_24", "24-bit Integer", "24-bit integer precision on supported outputs"),
    PCM_16("pcm_16", "16-bit PCM", "Universal 16-bit integer output"),
    ;

    companion object {
        fun fromId(id: String?): OutputPcmMode = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

object BitChordAudioPrefs {
    private const val KEY_LOUDNESS = "loudness_normalization"
    private const val KEY_LOUDNESS_SPEAKER_OFF = "loudness_off_on_speaker"
    private const val KEY_FLOAT_32 = "output_pcm_float32"
    private const val KEY_OUTPUT_PCM_MODE = "output_pcm_mode"
    private const val KEY_BIT_PERFECT_MODE = "bit_perfect_mode"
    private const val KEY_CONVERT_LIMITED_DAC = "convert_for_limited_dac"
    private const val KEY_USB_FIXED_VOLUME = "usb_allow_fixed_volume"
    private const val KEY_SMART_TRACK_BUFFER = "smart_track_buffer"
    private const val KEY_DOLBY_ATMOS = "dolby_atmos_enabled"
    private const val KEY_DIRECT_SOURCE_STREAM = "direct_source_stream"
    private const val KEY_UPGRADE_SLACK_SEC = "upgrade_length_slack_sec"
    private const val KEY_SPATIAL_CROSSFEED = "spatial_crossfeed_enabled"
    private const val KEY_PREFER_USB_DAC = "prefer_usb_dac"
    private const val KEY_SLEEP_FADE = "sleep_timer_fade_out"
    private const val KEY_AUTO_PLAY_BT = "auto_play_on_bluetooth"
    private const val KEY_KARAOKE_BUTTON = "karaoke_button_enabled"
    private const val KEY_KARAOKE_VOCALS = "karaoke_stem_vocals"
    private const val KEY_KARAOKE_DRUMS = "karaoke_stem_drums"
    private const val KEY_KARAOKE_BASS = "karaoke_stem_bass"
    private const val KEY_KARAOKE_OTHER = "karaoke_stem_other"
    private const val KEY_KARAOKE_NEURAL = "karaoke_neural_scnet"
    private const val KEY_KARAOKE_BETA_CONFIRMED = "karaoke_beta_confirmed"
    private const val KEY_AUTOMIX_PERF_MODE = "automix_performance_mode"
    private const val KEY_BITCHORD_MIX_STYLE = "bitchord_mix_style_override"

    /** BitChord's Sound Check: levels tracks toward a consistent perceived loudness with peak limiting. */
    var loudnessNormalization by mutableStateOf(
        safeAppPrefs()?.getBoolean(KEY_LOUDNESS, false) ?: false,
    )
        private set

    /** Skips loudness normalization when playing through the phone's built-in speaker. */
    var loudnessOffOnSpeaker by mutableStateOf(
        safeAppPrefs()?.getBoolean(KEY_LOUDNESS_SPEAKER_OFF, true) ?: true,
    )
        private set

    /** Requests 32-bit IEEE-754 floating-point PCM at the Media3 AudioTrack boundary instead of 16-bit PCM. */
    var outputFloat32 by mutableStateOf(
        safeAppPrefs()?.getBoolean(KEY_FLOAT_32, false) ?: false,
    )
        private set

    /** BitChord v1.12 explicit output PCM format policy. */
    var outputPcmMode by mutableStateOf(
        safeAppPrefs()?.getString(KEY_OUTPUT_PCM_MODE, null)?.let(OutputPcmMode::fromId)
            ?: if (outputFloat32) OutputPcmMode.FLOAT_32 else OutputPcmMode.AUTO,
    )
        private set

    /** BitChord v1.12 Bit-Perfect Output mode (Off / USB Direct / DAP Exclusive / Android 14+ USB). */
    @Volatile var bitPerfectModeVolatile: BitPerfectMode =
        BitPerfectMode.fromId(safeAppPrefs()?.getString(KEY_BIT_PERFECT_MODE, BitPerfectMode.OFF.id))
        private set
    var bitPerfectMode by mutableStateOf(bitPerfectModeVolatile)
        private set

    /** Polyphase Kaiser-windowed sinc resampling + TPDF dither when a DAC lacks the track's sample rate. */
    @Volatile var convertForLimitedDacVolatile: Boolean =
        safeAppPrefs()?.getBoolean(KEY_CONVERT_LIMITED_DAC, true) ?: true
        private set
    var convertForLimitedDac by mutableStateOf(convertForLimitedDacVolatile)
        private set

    /** Safety opt-in allowing USB Direct playback on DACs without hardware Feature Unit volume control. */
    @Volatile var usbAllowFixedVolumeVolatile: Boolean =
        safeAppPrefs()?.getBoolean(KEY_USB_FIXED_VOLUME, false) ?: false
        private set
    var usbAllowFixedVolume by mutableStateOf(usbAllowFixedVolumeVolatile)
        private set

    /** BitChord v1.12 Smart Track Buffering (off by default): buffers whole playing & next track to disk. */
    @Volatile var smartTrackBufferVolatile: Boolean =
        safeAppPrefs()?.getBoolean(KEY_SMART_TRACK_BUFFER, false) ?: false
        private set
    var smartTrackBuffer by mutableStateOf(smartTrackBufferVolatile)
        private set

    /** Prefer Dolby Atmos (E-AC-3 JOC / E-AC-3) streams when hardware decoder is present and Bit-Perfect is off. */
    var dolbyAtmos by mutableStateOf(
        safeAppPrefs()?.getBoolean(KEY_DOLBY_ATMOS, false) ?: false,
    )
        private set

    /** Prefer direct progressive source streams over segmented manifests where available. */
    var directSourceStream by mutableStateOf(
        safeAppPrefs()?.getBoolean(KEY_DIRECT_SOURCE_STREAM, false) ?: false,
    )
        private set

    /** Maximum track duration difference (0..15s) accepted when matching lossless / high-res source upgrades. */
    var upgradeLengthSlackSeconds by mutableIntStateOf(
        (safeAppPrefs()?.getInt(KEY_UPGRADE_SLACK_SEC, 3) ?: 3).coerceIn(0, 15),
    )
        private set

    /** BitChord's 15 ms low-passed opposite-channel acoustic crossfeed inside SpatialProcessor. */
    @Volatile var spatialCrossfeedVolatile: Boolean =
        safeAppPrefs()?.getBoolean(KEY_SPATIAL_CROSSFEED, true) ?: true
        private set
    var spatialCrossfeed by mutableStateOf(spatialCrossfeedVolatile)
        private set

    /** Automatically routes local playback to an attached USB DAC / USB headset when connected. */
    var preferUsbDac by mutableStateOf(
        safeAppPrefs()?.getBoolean(KEY_PREFER_USB_DAC, false) ?: false,
    )
        private set

    /** Smoothly ramps volume down before pausing when the Sleep Timer finishes. */
    var sleepTimerFadeOut by mutableStateOf(
        safeAppPrefs()?.getBoolean(KEY_SLEEP_FADE, true) ?: true,
    )
        private set

    /** Resumes playback automatically when a Bluetooth headphone or speaker connects. */
    var autoPlayOnBluetooth by mutableStateOf(
        safeAppPrefs()?.getBoolean(KEY_AUTO_PLAY_BT, false) ?: false,
    )
        private set

    /** Shows BitChord's Karaoke mic toggle & stem mixer in the lyrics panel. */
    var karaokeButtonEnabled by mutableStateOf(
        safeAppPrefs()?.getBoolean(KEY_KARAOKE_BUTTON, true) ?: true,
    )
        private set

    /** Session-scoped active Karaoke state (toggled from the lyrics mic disc or Audio Settings). */
    @Volatile var karaokeEnabledVolatile: Boolean = false
        private set
    var karaokeEnabled by mutableStateOf(false)
        private set

    @Volatile var karaokeVocalsVolatile: Float = safeAppPrefs()?.getFloat(KEY_KARAOKE_VOCALS, 0.20f)?.coerceIn(0f, 1f) ?: 0.20f
        private set
    @Volatile var karaokeDrumsVolatile: Float = safeAppPrefs()?.getFloat(KEY_KARAOKE_DRUMS, 1.0f)?.coerceIn(0f, 1f) ?: 1.0f
        private set
    @Volatile var karaokeBassVolatile: Float = safeAppPrefs()?.getFloat(KEY_KARAOKE_BASS, 1.0f)?.coerceIn(0f, 1f) ?: 1.0f
        private set
    @Volatile var karaokeOtherVolatile: Float = safeAppPrefs()?.getFloat(KEY_KARAOKE_OTHER, 1.0f)?.coerceIn(0f, 1f) ?: 1.0f
        private set

    var karaokeVocals by mutableFloatStateOf(karaokeVocalsVolatile)
        private set
    var karaokeDrums by mutableFloatStateOf(karaokeDrumsVolatile)
        private set
    var karaokeBass by mutableFloatStateOf(karaokeBassVolatile)
        private set
    var karaokeOther by mutableFloatStateOf(karaokeOtherVolatile)
        private set

    /** Uses BitChord's SCNet int8 ONNX 4-stem neural separator on local/cached tracks when downloaded. */
    @Volatile var karaokeNeuralEngineVolatile: Boolean =
        safeAppPrefs()?.getBoolean(KEY_KARAOKE_NEURAL, true) ?: true
        private set
    var karaokeNeuralEngine by mutableStateOf(karaokeNeuralEngineVolatile)
        private set

    /** Remembers that the listener acknowledged BitChord's Karaoke (Beta) thermal & AutoMix notice. */
    var karaokeBetaConfirmed by mutableStateOf(
        safeAppPrefs()?.getBoolean(KEY_KARAOKE_BETA_CONFIRMED, false) ?: false,
    )
        private set

    /** BitChord v1.12 AutoMix background CPU & ONNX BeatThis thread tier. */
    @Volatile var automixPerformanceModeVolatile: com.music.spotui.automix.AutomixPerformanceMode =
        com.music.spotui.automix.AutomixPerformanceMode.fromId(safeAppPrefs()?.getString(KEY_AUTOMIX_PERF_MODE, null))
        private set
    var automixPerformanceMode by mutableStateOf(automixPerformanceModeVolatile)
        private set

    /** `"auto"` (MixStrategy smart selector) or a pinned BitChord v1.12 [com.music.spotui.automix.MixStyleId.id]. */
    @Volatile var bitchordMixStyleOverrideVolatile: String =
        safeAppPrefs()?.getString(KEY_BITCHORD_MIX_STYLE, "auto") ?: "auto"
        private set
    var bitchordMixStyleOverride by mutableStateOf(bitchordMixStyleOverrideVolatile)
        private set

    fun isKaraokeProcessingActive(): Boolean =
        karaokeEnabledVolatile && (
            karaokeVocalsVolatile < 0.995f ||
                karaokeDrumsVolatile < 0.995f ||
                karaokeBassVolatile < 0.995f ||
                karaokeOtherVolatile < 0.995f
            )

    fun updateKaraokeSession(on: Boolean) {
        val next = on && karaokeButtonEnabled
        karaokeEnabledVolatile = next
        karaokeEnabled = next
        runCatching { com.music.spotui.di.LocalPlayer.applyOffload() }
        runCatching { com.music.spotui.di.LocalPlayer.refreshKaraokeTrack() }
    }

    fun setKaraokeNeuralEngine(context: Context, on: Boolean) {
        karaokeNeuralEngineVolatile = on
        karaokeNeuralEngine = on
        bcPrefs(context).edit().putBoolean(KEY_KARAOKE_NEURAL, on).apply()
        runCatching { com.music.spotui.di.LocalPlayer.refreshKaraokeTrack() }
    }

    fun setKaraokeBetaConfirmed(context: Context, confirmed: Boolean = true) {
        karaokeBetaConfirmed = confirmed
        bcPrefs(context).edit().putBoolean(KEY_KARAOKE_BETA_CONFIRMED, confirmed).apply()
    }

    fun setAutomixPerformanceMode(context: Context, mode: com.music.spotui.automix.AutomixPerformanceMode) {
        automixPerformanceModeVolatile = mode
        automixPerformanceMode = mode
        bcPrefs(context).edit().putString(KEY_AUTOMIX_PERF_MODE, mode.id).apply()
        runCatching {
            com.music.spotui.automix.AutoMix.changePerformancePriority(
                mode == com.music.spotui.automix.AutomixPerformanceMode.EFFICIENT,
            )
        }
    }

    fun setBitchordMixStyleOverride(context: Context, styleId: String) {
        bitchordMixStyleOverrideVolatile = styleId
        bitchordMixStyleOverride = styleId
        bcPrefs(context).edit().putString(KEY_BITCHORD_MIX_STYLE, styleId).apply()
        runCatching { com.music.spotui.di.LocalPlayer.autoMixSettingsChanged() }
    }

    fun setKaraokeButtonEnabled(context: Context, on: Boolean) {
        karaokeButtonEnabled = on
        bcPrefs(context).edit().putBoolean(KEY_KARAOKE_BUTTON, on).apply()
        if (!on && karaokeEnabledVolatile) {
            karaokeEnabledVolatile = false
            karaokeEnabled = false
            runCatching { com.music.spotui.di.LocalPlayer.applyOffload() }
        }
    }

    fun setKaraokeStem(context: Context, stem: com.music.spotui.di.KaraokeStem, level: Float) {
        val v = level.coerceIn(0f, 1f)
        val ed = bcPrefs(context).edit()
        when (stem) {
            com.music.spotui.di.KaraokeStem.Vocals -> {
                karaokeVocalsVolatile = v; karaokeVocals = v; ed.putFloat(KEY_KARAOKE_VOCALS, v)
            }
            com.music.spotui.di.KaraokeStem.Drums -> {
                karaokeDrumsVolatile = v; karaokeDrums = v; ed.putFloat(KEY_KARAOKE_DRUMS, v)
            }
            com.music.spotui.di.KaraokeStem.Bass -> {
                karaokeBassVolatile = v; karaokeBass = v; ed.putFloat(KEY_KARAOKE_BASS, v)
            }
            com.music.spotui.di.KaraokeStem.Other -> {
                karaokeOtherVolatile = v; karaokeOther = v; ed.putFloat(KEY_KARAOKE_OTHER, v)
            }
        }
        ed.apply()
        runCatching { com.music.spotui.di.LocalPlayer.applyOffload() }
    }

    fun setAutoPlayOnBluetooth(context: Context, on: Boolean) {
        autoPlayOnBluetooth = on
        bcPrefs(context).edit().putBoolean(KEY_AUTO_PLAY_BT, on).apply()
    }

    fun setLoudnessNormalization(context: Context, on: Boolean) {
        loudnessNormalization = on
        bcPrefs(context).edit().putBoolean(KEY_LOUDNESS, on).apply()
        runCatching { com.music.spotui.di.LocalPlayer.applyOffload() }
    }

    fun setLoudnessOffOnSpeaker(context: Context, on: Boolean) {
        loudnessOffOnSpeaker = on
        bcPrefs(context).edit().putBoolean(KEY_LOUDNESS_SPEAKER_OFF, on).apply()
        runCatching { com.music.spotui.di.LocalPlayer.applyOffload() }
    }

    fun setOutputFloat32(context: Context, on: Boolean) {
        val nextMode = if (on) OutputPcmMode.FLOAT_32 else OutputPcmMode.AUTO
        outputFloat32 = on
        outputPcmMode = nextMode
        bcPrefs(context).edit()
            .putBoolean(KEY_FLOAT_32, on)
            .putString(KEY_OUTPUT_PCM_MODE, nextMode.id)
            .apply()
        runCatching { com.music.spotui.di.LocalPlayer.rebuildForOutputMode() }
    }

    fun setOutputPcmMode(context: Context, mode: OutputPcmMode) {
        if (outputPcmMode == mode) return
        outputPcmMode = mode
        val wantFloat = mode == OutputPcmMode.FLOAT_32
        outputFloat32 = wantFloat
        bcPrefs(context).edit()
            .putString(KEY_OUTPUT_PCM_MODE, mode.id)
            .putBoolean(KEY_FLOAT_32, wantFloat)
            .apply()
        runCatching { com.music.spotui.di.LocalPlayer.rebuildForOutputMode() }
    }

    fun setBitPerfectMode(context: Context, mode: BitPerfectMode) {
        if (bitPerfectMode == mode) return
        bitPerfectModeVolatile = mode
        bitPerfectMode = mode
        bcPrefs(context).edit().putString(KEY_BIT_PERFECT_MODE, mode.id).apply()
        runCatching { com.music.spotui.di.BitPerfectOutput.onModeChanged(context, mode) }
        runCatching { com.music.spotui.di.LocalPlayer.rebuildForOutputMode() }
    }

    fun setConvertForLimitedDac(context: Context, on: Boolean) {
        convertForLimitedDacVolatile = on
        convertForLimitedDac = on
        bcPrefs(context).edit().putBoolean(KEY_CONVERT_LIMITED_DAC, on).apply()
        if (bitPerfectMode != BitPerfectMode.OFF) {
            runCatching { com.music.spotui.di.LocalPlayer.rebuildForOutputMode() }
        }
    }

    fun setUsbAllowFixedVolume(context: Context, on: Boolean) {
        usbAllowFixedVolumeVolatile = on
        usbAllowFixedVolume = on
        bcPrefs(context).edit().putBoolean(KEY_USB_FIXED_VOLUME, on).apply()
        if (bitPerfectMode == BitPerfectMode.USB_DIRECT) {
            runCatching { com.music.spotui.di.LocalPlayer.rebuildForOutputMode() }
        }
    }

    fun setSmartTrackBuffer(context: Context, on: Boolean) {
        smartTrackBufferVolatile = on
        smartTrackBuffer = on
        bcPrefs(context).edit().putBoolean(KEY_SMART_TRACK_BUFFER, on).apply()
        if (!on) {
            runCatching { com.music.spotui.di.SmartTrackBuffer.clearActive() }
        } else {
            runCatching { com.music.spotui.di.LocalPlayer.warmCurrentTrackBuffer() }
        }
    }

    fun setDolbyAtmos(context: Context, on: Boolean) {
        dolbyAtmos = on
        bcPrefs(context).edit().putBoolean(KEY_DOLBY_ATMOS, on).apply()
    }

    fun setDirectSourceStream(context: Context, on: Boolean) {
        directSourceStream = on
        bcPrefs(context).edit().putBoolean(KEY_DIRECT_SOURCE_STREAM, on).apply()
    }

    fun setUpgradeLengthSlackSeconds(context: Context, seconds: Int) {
        val clamped = seconds.coerceIn(0, 15)
        upgradeLengthSlackSeconds = clamped
        bcPrefs(context).edit().putInt(KEY_UPGRADE_SLACK_SEC, clamped).apply()
    }

    fun setSpatialCrossfeed(context: Context, on: Boolean) {
        spatialCrossfeedVolatile = on
        spatialCrossfeed = on
        bcPrefs(context).edit().putBoolean(KEY_SPATIAL_CROSSFEED, on).apply()
    }

    fun setPreferUsbDac(context: Context, on: Boolean) {
        preferUsbDac = on
        bcPrefs(context).edit().putBoolean(KEY_PREFER_USB_DAC, on).apply()
        runCatching { com.music.spotui.di.UsbDacRouter.refresh() }
    }

    fun setSleepTimerFadeOut(context: Context, on: Boolean) {
        sleepTimerFadeOut = on
        bcPrefs(context).edit().putBoolean(KEY_SLEEP_FADE, on).apply()
    }

    fun reload(context: Context) {
        val p = bcPrefs(context)
        loudnessNormalization = p.getBoolean(KEY_LOUDNESS, false)
        loudnessOffOnSpeaker = p.getBoolean(KEY_LOUDNESS_SPEAKER_OFF, true)
        outputFloat32 = p.getBoolean(KEY_FLOAT_32, false)
        outputPcmMode = p.getString(KEY_OUTPUT_PCM_MODE, null)?.let(OutputPcmMode::fromId)
            ?: if (outputFloat32) OutputPcmMode.FLOAT_32 else OutputPcmMode.AUTO
        bitPerfectModeVolatile = BitPerfectMode.fromId(p.getString(KEY_BIT_PERFECT_MODE, BitPerfectMode.OFF.id))
        bitPerfectMode = bitPerfectModeVolatile
        convertForLimitedDacVolatile = p.getBoolean(KEY_CONVERT_LIMITED_DAC, true)
        convertForLimitedDac = convertForLimitedDacVolatile
        usbAllowFixedVolumeVolatile = p.getBoolean(KEY_USB_FIXED_VOLUME, false)
        usbAllowFixedVolume = usbAllowFixedVolumeVolatile
        smartTrackBufferVolatile = p.getBoolean(KEY_SMART_TRACK_BUFFER, false)
        smartTrackBuffer = smartTrackBufferVolatile
        dolbyAtmos = p.getBoolean(KEY_DOLBY_ATMOS, false)
        directSourceStream = p.getBoolean(KEY_DIRECT_SOURCE_STREAM, false)
        upgradeLengthSlackSeconds = p.getInt(KEY_UPGRADE_SLACK_SEC, 3).coerceIn(0, 15)
        spatialCrossfeedVolatile = p.getBoolean(KEY_SPATIAL_CROSSFEED, true)
        spatialCrossfeed = spatialCrossfeedVolatile
        preferUsbDac = p.getBoolean(KEY_PREFER_USB_DAC, false)
        sleepTimerFadeOut = p.getBoolean(KEY_SLEEP_FADE, true)
        autoPlayOnBluetooth = p.getBoolean(KEY_AUTO_PLAY_BT, false)
        karaokeButtonEnabled = p.getBoolean(KEY_KARAOKE_BUTTON, true)
        karaokeVocalsVolatile = p.getFloat(KEY_KARAOKE_VOCALS, 0.20f).coerceIn(0f, 1f)
        karaokeDrumsVolatile = p.getFloat(KEY_KARAOKE_DRUMS, 1.0f).coerceIn(0f, 1f)
        karaokeBassVolatile = p.getFloat(KEY_KARAOKE_BASS, 1.0f).coerceIn(0f, 1f)
        karaokeOtherVolatile = p.getFloat(KEY_KARAOKE_OTHER, 1.0f).coerceIn(0f, 1f)
        karaokeVocals = karaokeVocalsVolatile
        karaokeDrums = karaokeDrumsVolatile
        karaokeBass = karaokeBassVolatile
        karaokeOther = karaokeOtherVolatile
        karaokeNeuralEngineVolatile = p.getBoolean(KEY_KARAOKE_NEURAL, true)
        karaokeNeuralEngine = karaokeNeuralEngineVolatile
        karaokeBetaConfirmed = p.getBoolean(KEY_KARAOKE_BETA_CONFIRMED, false)
        automixPerformanceModeVolatile = com.music.spotui.automix.AutomixPerformanceMode.fromId(
            p.getString(KEY_AUTOMIX_PERF_MODE, null),
        )
        automixPerformanceMode = automixPerformanceModeVolatile
        bitchordMixStyleOverrideVolatile = p.getString(KEY_BITCHORD_MIX_STYLE, "auto") ?: "auto"
        bitchordMixStyleOverride = bitchordMixStyleOverrideVolatile
    }
}

typealias KaraokeStem = com.music.spotui.di.KaraokeStem

/**
 * Ergonomic Karaoke preferences facade consumed by [com.music.spotui.ui.immersive.lyrics.ImmersiveKaraokeButton],
 * [com.music.spotui.ui.immersive.lyrics.ImmersiveLyricsPanel], and Audio Settings, backed by [BitChordAudioPrefs].
 */
object KaraokePrefs {
    val featureEnabled: Boolean
        get() = BitChordAudioPrefs.karaokeButtonEnabled

    val sessionEnabled: Boolean
        get() = BitChordAudioPrefs.karaokeEnabled

    fun setFeatureEnabled(context: Context, on: Boolean) {
        BitChordAudioPrefs.setKaraokeButtonEnabled(context, on)
    }

    fun setSessionEnabled(on: Boolean) {
        BitChordAudioPrefs.updateKaraokeSession(on)
    }

    fun stemLevel(stem: KaraokeStem): Float = when (stem) {
        KaraokeStem.Vocals -> BitChordAudioPrefs.karaokeVocals
        KaraokeStem.Drums -> BitChordAudioPrefs.karaokeDrums
        KaraokeStem.Bass -> BitChordAudioPrefs.karaokeBass
        KaraokeStem.Other -> BitChordAudioPrefs.karaokeOther
    }

    fun setStemLevel(context: Context, stem: KaraokeStem, level: Float) {
        BitChordAudioPrefs.setKaraokeStem(context, stem, level)
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Now Playing, Display & Performance Preferences
// ─────────────────────────────────────────────────────────────────────────────

enum class PlayerBackdropStyle(val id: String, val label: String) {
    DEFAULT("default", "Dynamic Artwork"),
    BLURRED_COVER("blurred_cover", "Artwork Blur"),
    MESH("mesh", "Classic Mesh"),
    AMOLED_BLACK("amoled", "Pure Black (OLED)");

    companion object {
        fun fromId(id: String?): PlayerBackdropStyle = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

object BitChordPlayerPrefs {
    private const val KEY_NERD_STATS = "show_nerd_stats"
    private const val KEY_BACKDROP_STYLE = "player_backdrop_style"
    private const val KEY_SHOW_TOTAL_DURATION = "show_total_duration"
    private const val KEY_HIDE_VOLUME_BAR = "hide_volume_bar"
    private const val KEY_FULL_BLEED_ARTWORK = "full_bleed_artwork"
    private const val KEY_REDUCE_MOTION = "reduce_motion_override"
    private const val KEY_HIGH_REFRESH = "high_performance_refresh"
    private const val KEY_REFRESH_HZ = "preferred_refresh_hz"
    private const val KEY_KEEP_SCREEN_ON = "keep_player_screen_on"
    private const val KEY_TAP_ARTWORK_PAUSE = "tap_artwork_pause"
    private const val KEY_SWIPE_ARTWORK_SKIP = "swipe_artwork_skip"
    private const val KEY_PORTRAIT_COVER = "portrait_cover_art"
    private const val KEY_HIDE_HANDLE = "hide_player_handle"
    private const val KEY_DISABLE_CANVAS = "disable_looping_canvas"
    private const val KEY_PLAYBACK_HAPTICS = "playback_haptics"
    private const val KEY_DISABLE_BLEND = "disable_blend_effects"

    var showNerdStats by mutableStateOf(
        safeAppPrefs()?.getBoolean(KEY_NERD_STATS, false) ?: false,
    )
        private set

    var disableBlendEffects by mutableStateOf(
        safeAppPrefs()?.getBoolean(KEY_DISABLE_BLEND, false) ?: false,
    )
        private set

    var playerBackdropStyle by mutableStateOf(
        PlayerBackdropStyle.fromId(safeAppPrefs()?.getString(KEY_BACKDROP_STYLE, null)),
    )
        private set

    var showTotalDuration by mutableStateOf(
        safeAppPrefs()?.getBoolean(KEY_SHOW_TOTAL_DURATION, false) ?: false,
    )
        private set

    var hideVolumeBar by mutableStateOf(
        safeAppPrefs()?.getBoolean(KEY_HIDE_VOLUME_BAR, false) ?: false,
    )
        private set

    var fullBleedArtwork by mutableStateOf(
        safeAppPrefs()?.getBoolean(KEY_FULL_BLEED_ARTWORK, false) ?: false,
    )
        private set

    var reduceMotionOverride by mutableStateOf(
        safeAppPrefs()?.getBoolean(KEY_REDUCE_MOTION, false) ?: false,
    )
        private set

    var highRefreshRate by mutableStateOf(
        safeAppPrefs()?.getBoolean(KEY_HIGH_REFRESH, false) ?: false,
    )
        private set

    /** 0 = highest supported mode; otherwise explicit Hz (50, 60, 90, 120). */
    var preferredRefreshRateHz by mutableIntStateOf(
        safeAppPrefs()?.getInt(KEY_REFRESH_HZ, 0) ?: 0,
    )
        private set

    var keepScreenOn by mutableStateOf(
        safeAppPrefs()?.getBoolean(KEY_KEEP_SCREEN_ON, false) ?: false,
    )
        private set

    var tapArtworkToPause by mutableStateOf(
        safeAppPrefs()?.getBoolean(KEY_TAP_ARTWORK_PAUSE, false) ?: false,
    )
        private set

    var swipeArtworkToSkip by mutableStateOf(
        safeAppPrefs()?.getBoolean(KEY_SWIPE_ARTWORK_SKIP, true) ?: true,
    )
        private set

    /** BitChord v1.11 4:3 Tall Cover Art ratio in portrait Now Playing. */
    var portraitCoverArt by mutableStateOf(
        safeAppPrefs()?.getBoolean(KEY_PORTRAIT_COVER, false) ?: false,
    )
        private set

    /** Hides the top sheet grabber handle on the Now Playing screen. */
    var hidePlayerHandle by mutableStateOf(
        safeAppPrefs()?.getBoolean(KEY_HIDE_HANDLE, false) ?: false,
    )
        private set

    /** Disables Spotify Canvas looping video backgrounds on Now Playing. */
    var disableLoopingCanvas by mutableStateOf(
        safeAppPrefs()?.getBoolean(KEY_DISABLE_CANVAS, false) ?: false,
    )
        private set

    /** Enables subtle haptic clicks on transport, lyric-seek, and slider controls. */
    var playbackHaptics by mutableStateOf(
        safeAppPrefs()?.getBoolean(KEY_PLAYBACK_HAPTICS, true) ?: true,
    )
        private set

    fun setShowNerdStats(context: Context, on: Boolean) {
        showNerdStats = on
        bcPrefs(context).edit().putBoolean(KEY_NERD_STATS, on).apply()
    }

    fun setPlayerBackdropStyle(context: Context, style: PlayerBackdropStyle) {
        playerBackdropStyle = style
        bcPrefs(context).edit().putString(KEY_BACKDROP_STYLE, style.id).apply()
    }

    fun setDisableBlendEffects(context: Context, on: Boolean) {
        disableBlendEffects = on
        bcPrefs(context).edit().putBoolean(KEY_DISABLE_BLEND, on).apply()
    }

    fun setShowTotalDuration(context: Context, on: Boolean) {
        showTotalDuration = on
        bcPrefs(context).edit().putBoolean(KEY_SHOW_TOTAL_DURATION, on).apply()
    }

    fun setHideVolumeBar(context: Context, on: Boolean) {
        hideVolumeBar = on
        bcPrefs(context).edit().putBoolean(KEY_HIDE_VOLUME_BAR, on).apply()
    }

    fun setFullBleedArtwork(context: Context, on: Boolean) {
        fullBleedArtwork = on
        bcPrefs(context).edit().putBoolean(KEY_FULL_BLEED_ARTWORK, on).apply()
    }

    fun setReduceMotionOverride(context: Context, on: Boolean) {
        reduceMotionOverride = on
        bcPrefs(context).edit().putBoolean(KEY_REDUCE_MOTION, on).apply()
    }

    fun setHighRefreshRate(context: Context, on: Boolean) {
        highRefreshRate = on
        bcPrefs(context).edit().putBoolean(KEY_HIGH_REFRESH, on).apply()
    }

    fun setPreferredRefreshRateHz(context: Context, hz: Int) {
        preferredRefreshRateHz = hz.coerceAtLeast(0)
        bcPrefs(context).edit().putInt(KEY_REFRESH_HZ, preferredRefreshRateHz).apply()
    }

    fun setKeepScreenOn(context: Context, on: Boolean) {
        keepScreenOn = on
        bcPrefs(context).edit().putBoolean(KEY_KEEP_SCREEN_ON, on).apply()
    }

    fun setTapArtworkToPause(context: Context, on: Boolean) {
        tapArtworkToPause = on
        bcPrefs(context).edit().putBoolean(KEY_TAP_ARTWORK_PAUSE, on).apply()
    }

    fun setSwipeArtworkToSkip(context: Context, on: Boolean) {
        swipeArtworkToSkip = on
        bcPrefs(context).edit().putBoolean(KEY_SWIPE_ARTWORK_SKIP, on).apply()
    }

    fun setPortraitCoverArt(context: Context, on: Boolean) {
        portraitCoverArt = on
        bcPrefs(context).edit().putBoolean(KEY_PORTRAIT_COVER, on).apply()
    }

    fun setHidePlayerHandle(context: Context, on: Boolean) {
        hidePlayerHandle = on
        bcPrefs(context).edit().putBoolean(KEY_HIDE_HANDLE, on).apply()
    }

    fun setDisableLoopingCanvas(context: Context, on: Boolean) {
        disableLoopingCanvas = on
        bcPrefs(context).edit().putBoolean(KEY_DISABLE_CANVAS, on).apply()
    }

    fun setPlaybackHaptics(context: Context, on: Boolean) {
        playbackHaptics = on
        bcPrefs(context).edit().putBoolean(KEY_PLAYBACK_HAPTICS, on).apply()
    }

    fun reload(context: Context) {
        val p = bcPrefs(context)
        showNerdStats = p.getBoolean(KEY_NERD_STATS, false)
        playerBackdropStyle = PlayerBackdropStyle.fromId(p.getString(KEY_BACKDROP_STYLE, null))
        disableBlendEffects = p.getBoolean(KEY_DISABLE_BLEND, false)
        showTotalDuration = p.getBoolean(KEY_SHOW_TOTAL_DURATION, false)
        hideVolumeBar = p.getBoolean(KEY_HIDE_VOLUME_BAR, false)
        fullBleedArtwork = p.getBoolean(KEY_FULL_BLEED_ARTWORK, false)
        reduceMotionOverride = p.getBoolean(KEY_REDUCE_MOTION, false)
        highRefreshRate = p.getBoolean(KEY_HIGH_REFRESH, false)
        preferredRefreshRateHz = p.getInt(KEY_REFRESH_HZ, 0)
        keepScreenOn = p.getBoolean(KEY_KEEP_SCREEN_ON, false)
        tapArtworkToPause = p.getBoolean(KEY_TAP_ARTWORK_PAUSE, false)
        swipeArtworkToSkip = p.getBoolean(KEY_SWIPE_ARTWORK_SKIP, true)
        portraitCoverArt = p.getBoolean(KEY_PORTRAIT_COVER, false)
        hidePlayerHandle = p.getBoolean(KEY_HIDE_HANDLE, false)
        disableLoopingCanvas = p.getBoolean(KEY_DISABLE_CANVAS, false)
        playbackHaptics = p.getBoolean(KEY_PLAYBACK_HAPTICS, true)
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Display Refresh Rate Controller (Mobile High Refresh + Android TV Match Hz)
// ─────────────────────────────────────────────────────────────────────────────

object RefreshRateController {
    fun supportedRatesHz(activity: Activity): List<Int> {
        val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { activity.display }.getOrNull()
        } else {
            @Suppress("DEPRECATION")
            activity.windowManager.defaultDisplay
        } ?: return listOf(60)
        val rates = display.supportedModes
            .map { it.refreshRate.roundToInt() }
            .filter { it >= 24 }
            .distinct()
            .sorted()
        return rates.ifEmpty { listOf(60) }
    }

    fun applyToWindow(window: Window, activity: Activity, targetHz: Float, energyCapHz: Float) {
        val params = window.attributes
        val effectiveHz = when {
            energyCapHz > 0f && targetHz > 0f -> minOf(targetHz, energyCapHz)
            energyCapHz > 0f -> energyCapHz
            else -> targetHz
        }
        val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { activity.display }.getOrNull()
        } else {
            @Suppress("DEPRECATION")
            activity.windowManager.defaultDisplay
        }
        var chosenModeId = 0
        if (effectiveHz > 0f && display != null) {
            val active = display.mode
            val sameResModes = display.supportedModes.filter {
                it.physicalWidth == active.physicalWidth && it.physicalHeight == active.physicalHeight
            }
            val match = sameResModes.minByOrNull { abs(it.refreshRate - effectiveHz) }
            if (match != null && abs(match.refreshRate - effectiveHz) <= 2.5f) {
                chosenModeId = match.modeId
            }
        }
        if (params.preferredRefreshRate != effectiveHz || params.preferredDisplayModeId != chosenModeId) {
            params.preferredRefreshRate = effectiveHz
            params.preferredDisplayModeId = chosenModeId
            window.attributes = params
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Pinned Playlists & Per-Collection Song Sort (BitChord Library & Detail Pages)
// ─────────────────────────────────────────────────────────────────────────────

object PinnedPlaylistsPref {
    private const val KEY = "pinned_playlists"
    const val MAX_PINNED = 5

    var ids by mutableStateOf(readInitial())
        private set

    private fun readInitial(): List<String> {
        val raw = safeAppPrefs()?.getString(KEY, null) ?: return emptyList()
        return raw.split('\n').map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_PINNED)
    }

    fun isPinned(id: String): Boolean = id.isNotBlank() && id in ids

    fun <T> sortPinnedFirst(items: List<T>, pinnedIds: List<String> = ids, keyOf: (T) -> String): List<T> {
        if (pinnedIds.isEmpty() || items.isEmpty()) return items
        val order = pinnedIds.withIndex().associate { (i, id) -> id to i }
        val (pinned, rest) = items.partition { keyOf(it) in order }
        if (pinned.isEmpty()) return items
        return pinned.sortedBy { order[keyOf(it)] ?: Int.MAX_VALUE } + rest
    }

    fun toggle(context: Context, id: String): Boolean {
        if (id.isBlank()) return false
        val next = ids.toMutableList()
        val nowPinned = if (id in next) {
            next.remove(id)
            false
        } else {
            if (next.size >= MAX_PINNED) next.removeAt(0)
            next.add(id)
            true
        }
        ids = next
        bcPrefs(context).edit().putString(KEY, next.joinToString("\n")).apply()
        return nowPinned
    }

    fun reload(context: Context) {
        val raw = bcPrefs(context).getString(KEY, null).orEmpty()
        ids = raw.split('\n').map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_PINNED)
    }
}

enum class SongSortOption(val id: String, val label: String) {
    DEFAULT("default", "Default Order"),
    TITLE_ASC("title_asc", "Title (A–Z)"),
    TITLE_DESC("title_desc", "Title (Z–A)"),
    ARTIST_ASC("artist_asc", "Artist (A–Z)"),
    DURATION_DESC("duration_desc", "Longest First"),
    ADDED_NEWEST("added_newest", "Recently Added");

    companion object {
        fun fromId(id: String?): SongSortOption = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

object DetailSongSortPref {
    private const val KEY = "detail_song_sorts"
    var map by mutableStateOf(readInitial())
        private set

    private fun readInitial(): Map<String, SongSortOption> {
        val raw = safeAppPrefs()?.getString(KEY, null) ?: return emptyMap()
        return parse(raw)
    }

    private fun parse(raw: String): Map<String, SongSortOption> = runCatching {
        val obj = JSONObject(raw)
        buildMap {
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                put(k, SongSortOption.fromId(obj.optString(k)))
            }
        }
    }.getOrDefault(emptyMap())

    fun forCollection(collectionId: String): SongSortOption =
        map[collectionId] ?: SongSortOption.DEFAULT

    fun set(context: Context, collectionId: String, sort: SongSortOption) {
        if (collectionId.isBlank()) return
        val updated = map.toMutableMap()
        if (sort == SongSortOption.DEFAULT) updated.remove(collectionId) else updated[collectionId] = sort
        map = updated
        val json = JSONObject().apply { updated.forEach { (k, v) -> put(k, v.id) } }
        bcPrefs(context).edit().putString(KEY, json.toString()).apply()
    }

    fun sortSongs(songs: List<com.music.spotui.data.entity.SongsModel>, option: SongSortOption): List<com.music.spotui.data.entity.SongsModel> =
        when (option) {
            SongSortOption.DEFAULT -> songs
            SongSortOption.TITLE_ASC -> songs.sortedBy { it.title.lowercase() }
            SongSortOption.TITLE_DESC -> songs.sortedByDescending { it.title.lowercase() }
            SongSortOption.ARTIST_ASC -> songs.sortedBy { it.singer.lowercase() }
            SongSortOption.DURATION_DESC -> songs.sortedByDescending { it.durationMs }
            SongSortOption.ADDED_NEWEST -> songs.asReversed()
        }
}

// ─────────────────────────────────────────────────────────────────────────────
// Portable Settings Backup & Restore (Typed JSON, Secret-Safe)
// ─────────────────────────────────────────────────────────────────────────────

object ReveraBackup {
    private const val APP_TAG = "revera"
    private const val SCHEMA_VERSION = 1

    private val BACKED_UP_FILES = listOf(
        "settings_prefs",
        "equalizer_prefs",
        "lyrics_appearance_prefs",
        "tv_display_prefs",
        BC_PREF,
        "scrobble_prefs",
        "discord_rpc_prefs",
        "bitchord_network_webdav",
        "bitchord_listen_together",
        "bitchord_canvas_prefs",
    )

    private val SECRET_KEYS = setOf(
        "lastfm_session_key",
        "lastfm_secret",
        "lastfm_password",
        "listenbrainz_token",
        "discord_token",
        "proxy_pass",
        "webdav_pass",
    )

    data class Summary(val settingsCount: Int, val exportedAt: String)

    fun suggestedFileName(): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        return "revera-backup-$stamp.json"
    }

    fun exportJson(context: Context): String {
        val (json, _) = buildExportJson(context)
        return json
    }

    private fun buildExportJson(context: Context): Pair<String, Int> {
        val root = JSONObject()
        root.put("app", APP_TAG)
        root.put("version", SCHEMA_VERSION)
        root.put("exportedAt", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).format(Date()))
        val filesObj = JSONObject()
        var count = 0
        for (fileName in BACKED_UP_FILES) {
            val prefs = context.getSharedPreferences(fileName, Context.MODE_PRIVATE)
            val entries = JSONObject()
            for ((key, value) in prefs.all) {
                if (key.startsWith("tok_") || key in SECRET_KEYS || value == null) continue
                val typed = encodeTyped(value) ?: continue
                entries.put(key, typed)
                count++
            }
            filesObj.put(fileName, entries)
        }
        root.put("preferences", filesObj)
        return root.toString(2) to count
    }

    suspend fun exportTo(context: Context, target: Uri): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val (json, count) = buildExportJson(context)
            val bytes = json.toByteArray(Charsets.UTF_8)
            context.contentResolver.openOutputStream(target, "wt")?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: error("Could not open backup destination")
            count
        }
    }

    suspend fun importJson(context: Context, text: String): Int =
        importSummaryFromJson(context, text).settingsCount

    private suspend fun importSummaryFromJson(context: Context, text: String): Summary {
        val root = JSONObject(text)
        val app = root.optString("app")
        require(app == APP_TAG || app == "bitchord") { "Not a valid Revera backup file" }
        require(root.optInt("version", 1) <= SCHEMA_VERSION) { "Backup came from a newer version" }
        val filesObj = root.optJSONObject("preferences") ?: JSONObject()
        var applied = 0
        for (fileName in BACKED_UP_FILES) {
            val entries = filesObj.optJSONObject(fileName) ?: continue
            val editor = context.getSharedPreferences(fileName, Context.MODE_PRIVATE).edit()
            val keys = entries.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (key.startsWith("tok_") || key in SECRET_KEYS) continue
                val entry = entries.optJSONObject(key) ?: continue
                if (applyTyped(editor, key, entry)) applied++
            }
            editor.apply()
        }
        withContext(Dispatchers.Main) {
            UiScalePref.reload(context)
            BitChordAudioPrefs.reload(context)
            BitChordPlayerPrefs.reload(context)
            PinnedPlaylistsPref.reload(context)
            LockScreenPrefs.reload(context)
            AppIconManager.reload(context)
        }
        return Summary(settingsCount = applied, exportedAt = root.optString("exportedAt"))
    }

    suspend fun importFrom(context: Context, source: Uri): Result<Summary> = withContext(Dispatchers.IO) {
        runCatching {
            val text = context.contentResolver.openInputStream(source)?.use {
                it.readBytes().toString(Charsets.UTF_8)
            } ?: error("Could not read backup file")
            importSummaryFromJson(context, text)
        }
    }

    private fun encodeTyped(value: Any): JSONObject? = when (value) {
        is Boolean -> JSONObject().put("t", "b").put("v", value)
        is Int -> JSONObject().put("t", "i").put("v", value)
        is Long -> JSONObject().put("t", "l").put("v", value)
        is Float -> JSONObject().put("t", "f").put("v", value.toDouble())
        is String -> JSONObject().put("t", "s").put("v", value)
        is Set<*> -> JSONObject().put("t", "ss").put("v", JSONArray(value.filterIsInstance<String>()))
        else -> null
    }

    private fun applyTyped(editor: android.content.SharedPreferences.Editor, key: String, obj: JSONObject): Boolean =
        when (obj.optString("t")) {
            "b" -> { editor.putBoolean(key, obj.optBoolean("v")); true }
            "i" -> { editor.putInt(key, obj.optInt("v")); true }
            "l" -> { editor.putLong(key, obj.optLong("v")); true }
            "f" -> { editor.putFloat(key, obj.optDouble("v").toFloat()); true }
            "s" -> { editor.putString(key, obj.optString("v")); true }
            "ss" -> {
                val arr = obj.optJSONArray("v") ?: JSONArray()
                val set = buildSet {
                    for (i in 0 until arr.length()) add(arr.optString(i))
                }
                editor.putStringSet(key, set)
                true
            }
            else -> false
        }
}

// ─────────────────────────────────────────────────────────────────────────────
// Lock Screen Music Player Preferences (BitChord v1.12)
// ─────────────────────────────────────────────────────────────────────────────

object LockScreenPrefs {
    private const val KEY_ENABLED = "lock_screen_player"
    private const val KEY_WHEN_PAUSED = "lock_screen_when_paused"
    private const val KEY_LARGE_CLOCK = "lock_screen_large_clock"
    private const val KEY_ANIMATED_ARTWORK = "lock_screen_animated_artwork"
    private const val KEY_TALL_ARTWORK = "lock_screen_tall_artwork"
    private const val KEY_QUICK_ACTIONS = "lock_screen_quick_actions"
    private const val KEY_KEEP_AWAKE = "lock_screen_keep_awake"

    @Volatile
    var enabledVolatile: Boolean = safeAppPrefs()?.getBoolean(KEY_ENABLED, false) ?: false
        private set

    @Volatile
    var whenPausedVolatile: Boolean = safeAppPrefs()?.getBoolean(KEY_WHEN_PAUSED, false) ?: false
        private set

    var enabled by mutableStateOf(enabledVolatile)
        private set

    var whenPaused by mutableStateOf(whenPausedVolatile)
        private set

    var largeClock by mutableStateOf(safeAppPrefs()?.getBoolean(KEY_LARGE_CLOCK, true) ?: true)
        private set

    var animatedArtwork by mutableStateOf(safeAppPrefs()?.getBoolean(KEY_ANIMATED_ARTWORK, true) ?: true)
        private set

    var tallArtwork by mutableStateOf(safeAppPrefs()?.getBoolean(KEY_TALL_ARTWORK, true) ?: true)
        private set

    var quickActions by mutableStateOf(safeAppPrefs()?.getBoolean(KEY_QUICK_ACTIONS, true) ?: true)
        private set

    var keepAwake by mutableStateOf(safeAppPrefs()?.getBoolean(KEY_KEEP_AWAKE, false) ?: false)
        private set

    fun setEnabled(context: Context, on: Boolean) {
        enabledVolatile = on
        enabled = on
        bcPrefs(context).edit().putBoolean(KEY_ENABLED, on).apply()
    }

    fun setWhenPaused(context: Context, on: Boolean) {
        whenPausedVolatile = on
        whenPaused = on
        bcPrefs(context).edit().putBoolean(KEY_WHEN_PAUSED, on).apply()
    }

    fun setLargeClock(context: Context, on: Boolean) {
        largeClock = on
        bcPrefs(context).edit().putBoolean(KEY_LARGE_CLOCK, on).apply()
    }

    fun setAnimatedArtwork(context: Context, on: Boolean) {
        animatedArtwork = on
        bcPrefs(context).edit().putBoolean(KEY_ANIMATED_ARTWORK, on).apply()
    }

    fun setTallArtwork(context: Context, on: Boolean) {
        tallArtwork = on
        bcPrefs(context).edit().putBoolean(KEY_TALL_ARTWORK, on).apply()
    }

    fun setQuickActions(context: Context, on: Boolean) {
        quickActions = on
        bcPrefs(context).edit().putBoolean(KEY_QUICK_ACTIONS, on).apply()
    }

    fun setKeepAwake(context: Context, on: Boolean) {
        keepAwake = on
        bcPrefs(context).edit().putBoolean(KEY_KEEP_AWAKE, on).apply()
    }

    fun reload(context: Context) {
        val p = bcPrefs(context)
        enabledVolatile = p.getBoolean(KEY_ENABLED, false)
        whenPausedVolatile = p.getBoolean(KEY_WHEN_PAUSED, false)
        enabled = enabledVolatile
        whenPaused = whenPausedVolatile
        largeClock = p.getBoolean(KEY_LARGE_CLOCK, true)
        animatedArtwork = p.getBoolean(KEY_ANIMATED_ARTWORK, true)
        tallArtwork = p.getBoolean(KEY_TALL_ARTWORK, true)
        quickActions = p.getBoolean(KEY_QUICK_ACTIONS, true)
        keepAwake = p.getBoolean(KEY_KEEP_AWAKE, false)
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Launcher App Icon Variants (BitChord AppIcon parity + Revera Accents)
// ─────────────────────────────────────────────────────────────────────────────

enum class ReveraAppIcon(
    val id: String,
    val label: String,
    val aliasClassName: String,
    val accentHex: Long,
    val oledBackground: Boolean = false,
) {
    Default("green", "Classic Green", "app.myspoti.engine.ui.LauncherGreen", 0xFF1ED760),
    Crimson("crimson", "BitChord Crimson", "app.myspoti.engine.ui.LauncherCrimson", 0xFFFA2D48),
    Monochrome("monochrome", "OLED Monochrome", "app.myspoti.engine.ui.LauncherMonochrome", 0xFFFFFFFF, oledBackground = true),
    Blue("blue", "Ocean Blue", "app.myspoti.engine.ui.LauncherBlue", 0xFF509BF5),
    Purple("purple", "Electric Violet", "app.myspoti.engine.ui.LauncherPurple", 0xFFB49BC8),
    Pink("pink", "Rose Pink", "app.myspoti.engine.ui.LauncherPink", 0xFFF573A0),
    Orange("orange", "Sunset Amber", "app.myspoti.engine.ui.LauncherOrange", 0xFFFF8A3D);

    companion object {
        fun fromId(id: String?): ReveraAppIcon =
            entries.firstOrNull { it.id == id } ?: Default
    }
}

object AppIconManager {
    private const val KEY_APP_ICON = "launcher_app_icon"

    var current by mutableStateOf(
        ReveraAppIcon.fromId(safeAppPrefs()?.getString(KEY_APP_ICON, null)),
    )
        private set

    /**
     * Enables [choice]'s launcher `<activity-alias>` BEFORE disabling the rest so the app never
     * briefly disappears from the home screen, using `DONT_KILL_APP` so playback continues.
     */
    fun apply(context: Context, choice: ReveraAppIcon) {
        val pm = context.packageManager
        val target = android.content.ComponentName(context.packageName, choice.aliasClassName)
        runCatching {
            if (pm.getComponentEnabledSetting(target) != android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                pm.setComponentEnabledSetting(
                    target,
                    android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    android.content.pm.PackageManager.DONT_KILL_APP,
                )
            }
            for (entry in ReveraAppIcon.entries) {
                if (entry == choice) continue
                val other = android.content.ComponentName(context.packageName, entry.aliasClassName)
                if (pm.getComponentEnabledSetting(other) != android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                    pm.setComponentEnabledSetting(
                        other,
                        android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        android.content.pm.PackageManager.DONT_KILL_APP,
                    )
                }
            }
        }
        current = choice
        bcPrefs(context).edit().putString(KEY_APP_ICON, choice.id).apply()
    }

    fun reload(context: Context) {
        val next = ReveraAppIcon.fromId(bcPrefs(context).getString(KEY_APP_ICON, null))
        apply(context, next)
    }
}

