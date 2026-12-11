package com.music.spotui.data.preferences

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.music.spotui.di.EqBands
import com.music.spotui.di.EqTuning
import com.music.spotui.di.Equalizer
import com.music.spotui.di.Spatial
import com.music.spotui.di.StereoBalance
import com.music.spotui.di.TvSpatialAudioEngine
import kotlin.math.abs
import kotlin.math.max

/**
 * The equalizer's ready-made curves (Revera + BitChord presets): ten band gains and the preamp
 * that keeps them under full scale, in dB.
 */
enum class EqPreset(val gains: FloatArray, val preamp: Float, val displayName: String) {
    FLAT(floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f), 0f, "Flat"),
    ACOUSTIC(floatArrayOf(4f, 4f, 3f, 1f, 2f, 1f, 3f, 3f, 3f, 2f), -4f, "Acoustic"),
    BASS_BOOST(floatArrayOf(6f, 5f, 4f, 2f, 0f, 0f, 0f, 0f, 0f, 0f), -5f, "Bass Booster"),
    BASS_CUT(floatArrayOf(-6f, -5f, -4f, -2f, 0f, 0f, 0f, 0f, 0f, 0f), 0f, "Bass Reducer"),
    CLASSICAL(floatArrayOf(3f, 2f, 1f, 0f, 0f, 0f, -1f, -1f, 1f, 2f), -2f, "Classical"),
    ELECTRONIC(floatArrayOf(5f, 4f, 1f, 0f, -2f, 1f, 0f, 1f, 4f, 5f), -4f, "Electronic"),
    HIP_HOP(floatArrayOf(5f, 4f, 2f, 3f, -1f, -1f, 1f, -1f, 2f, 3f), -4f, "Hip-Hop"),
    JAZZ(floatArrayOf(3f, 2f, 1f, 2f, -1f, -1f, 0f, 1f, 2f, 3f), -2f, "Jazz"),
    LOUDNESS(floatArrayOf(5.5f, 4f, 1.5f, 0f, -1.5f, -1f, 0.5f, 2f, 4f, 5f), -4.5f, "Loudness"),
    POP(floatArrayOf(-1f, 1f, 3f, 4f, 3f, 0f, -1f, -1f, 1f, 2f), -3f, "Pop"),
    ROCK(floatArrayOf(5f, 4f, 2f, -1f, -2f, -1f, 1f, 3f, 4f, 5f), -4f, "Rock"),
    SPOKEN_WORD(floatArrayOf(-4f, -3f, 0f, 1f, 3f, 4f, 4f, 3f, 1f, -2f), -3f, "Spoken Word"),
    TREBLE_BOOST(floatArrayOf(0f, 0f, 0f, 0f, 0f, 1f, 2f, 4f, 5f, 6f), -5f, "Treble Booster"),
    TREBLE_CUT(floatArrayOf(0f, 0f, 0f, 0f, 0f, -1f, -2f, -4f, -5f, -6f), 0f, "Treble Reducer"),
    VOCAL(floatArrayOf(-2f, -2f, -1f, 0f, 2f, 4f, 4f, 2f, 0f, -1f), -3f, "Vocal Booster"),
    SMALL_SPEAKERS(floatArrayOf(5f, 4.5f, 3.5f, 2f, 0f, -1f, -1.5f, -2f, -2.5f, -3f), -4f, "Small Speakers"),
    LATE_NIGHT(floatArrayOf(-3f, -2f, 1f, 2.5f, 3f, 2.5f, 1.5f, 0f, -1.5f, -2.5f), -2.5f, "Late Night"),
    /** The user's own curve (a band or the preamp moved by hand). */
    CUSTOM(FloatArray(10), 0f, "Custom"),
}

/**
 * The equalizer, dynamic tone pad, stereo balance, spatial audio, speed and silence skipping
 * of the local player (ExoPlayer: extensions' streams, downloads, the device's files).
 */
object EqualizerPref {
    private const val PREF = "equalizer_prefs"
    private fun prefs(c: Context) = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
    private val safeP get() = runCatching { prefs(com.music.spotui.di.Graph.app) }.getOrNull()

    val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

    var enabled by mutableStateOf(safeP?.getBoolean("enabled", false) ?: false)
        private set
    var preset by mutableStateOf(
        runCatching { EqPreset.valueOf(safeP?.getString("preset", null) ?: "FLAT") }.getOrDefault(EqPreset.FLAT),
    )
        private set
    private var customGains by mutableStateOf(FloatArray(EqBands.COUNT) { safeP?.getFloat("gain$it", 0f) ?: 0f })
    private var customPreamp by mutableFloatStateOf(safeP?.getFloat("preamp", 0f) ?: 0f)

    /** BitChord Dynamic Tone Pad mode (true = Warm/Bright × Scooped/Mid-Forward pad, false = 10-band faders). */
    var dynamicMode by mutableStateOf(safeP?.getBoolean("dynamic_mode", false) ?: false)
        private set
    var toneX by mutableIntStateOf((safeP?.getInt("tone_x", 0) ?: 0).coerceIn(-5, 5))
        private set
    var toneY by mutableIntStateOf((safeP?.getInt("tone_y", 0) ?: 0).coerceIn(-5, 5))
        private set
    var toneFocused by mutableStateOf(safeP?.getBoolean("tone_focused", false) ?: false)
        private set

    /** Left/right stereo balance trim: -1f hard left .. +1f hard right. */
    var balance by mutableFloatStateOf((safeP?.getFloat("balance", 0f) ?: 0f).coerceIn(-1f, 1f))
        private set

    var speed by mutableFloatStateOf((safeP?.getFloat("speed", 1f) ?: 1f).coerceIn(0.5f, 2f))
        private set
    var skipSilence by mutableStateOf(safeP?.getBoolean("skip_silence", false) ?: false)
        private set
    var spatial by mutableStateOf(safeP?.getBoolean("spatial", false) ?: false)
        private set
    var spatialWidth by mutableFloatStateOf(
        (safeP?.getFloat("spatial_width", Spatial.DEFAULT_WIDTH) ?: Spatial.DEFAULT_WIDTH)
            .coerceIn(Spatial.MIN_WIDTH, Spatial.MAX_WIDTH),
    )
        private set

    /** The gains shown and heard: Dynamic Tone curve when in [dynamicMode], else the preset's or user's curve. */
    val gains: FloatArray
        get() = when {
            dynamicMode -> computeToneGains(toneX, toneY, toneFocused)
            preset == EqPreset.CUSTOM -> customGains
            else -> preset.gains
        }

    val preamp: Float
        get() = when {
            dynamicMode -> computeTonePreamp(gains)
            preset == EqPreset.CUSTOM -> customPreamp
            else -> preset.preamp
        }

    init {
        runCatching { push() }
    }

    fun setEnabled(c: Context, on: Boolean) {
        enabled = on
        prefs(c).edit().putBoolean("enabled", on).apply()
        push()
    }

    fun setDynamicMode(c: Context, on: Boolean) {
        dynamicMode = on
        prefs(c).edit().putBoolean("dynamic_mode", on).apply()
        push()
    }

    fun setTonePad(c: Context, x: Int, y: Int, focused: Boolean = toneFocused) {
        toneX = x.coerceIn(-5, 5)
        toneY = y.coerceIn(-5, 5)
        toneFocused = focused
        prefs(c).edit()
            .putInt("tone_x", toneX)
            .putInt("tone_y", toneY)
            .putBoolean("tone_focused", toneFocused)
            .apply()
        push()
    }

    fun setBalance(c: Context, value: Float, save: Boolean = true) {
        balance = if (abs(value) < 0.02f) 0f else value.coerceIn(-1f, 1f)
        push()
        if (save) prefs(c).edit().putFloat("balance", balance).apply()
    }

    fun setPreset(c: Context, value: EqPreset) {
        dynamicMode = false
        preset = value
        prefs(c).edit().putBoolean("dynamic_mode", false).putString("preset", value.name).apply()
        push()
    }

    fun setGain(c: Context, band: Int, db: Float, save: Boolean = true) {
        if (band !in 0 until EqBands.COUNT) return
        val g = (if (dynamicMode) customGains else gains).copyOf().also {
            it[band] = db.coerceIn(EqBands.MIN_DB, EqBands.MAX_DB)
        }
        dynamicMode = false
        custom(c, g, if (preset == EqPreset.CUSTOM) customPreamp else preset.preamp, save)
    }

    fun setPreamp(c: Context, db: Float, save: Boolean = true) {
        dynamicMode = false
        custom(c, gains.copyOf(), db.coerceIn(EqBands.PREAMP_MIN_DB, EqBands.PREAMP_MAX_DB), save)
    }

    private fun custom(c: Context, g: FloatArray, pre: Float, save: Boolean) {
        customGains = g
        customPreamp = pre
        preset = EqPreset.CUSTOM
        push()
        if (save) save(c)
    }

    fun save(c: Context) {
        prefs(c).edit().apply {
            customGains.forEachIndexed { i, v -> putFloat("gain$i", v) }
            putFloat("preamp", customPreamp)
            putString("preset", preset.name)
            putBoolean("dynamic_mode", dynamicMode)
        }.apply()
    }

    fun setSpeed(c: Context, value: Float) {
        speed = value.coerceIn(0.5f, 2f)
        prefs(c).edit().putFloat("speed", speed).apply()
        runCatching { com.music.spotui.di.LocalPlayer.applyPlayback() }
        runCatching { com.music.spotui.di.AccountSync.listen.refresh() }
    }

    fun setSkipSilence(c: Context, on: Boolean) {
        skipSilence = on
        prefs(c).edit().putBoolean("skip_silence", on).apply()
        runCatching { com.music.spotui.di.LocalPlayer.applyPlayback() }
    }

    fun setSpatial(c: Context, on: Boolean) {
        spatial = on
        prefs(c).edit().putBoolean("spatial", on).apply()
        TvSpatialAudioEngine.syncEnabled(on)
        push()
    }

    fun setSpatialWidth(c: Context, value: Float, save: Boolean = true) {
        spatialWidth = value.coerceIn(Spatial.MIN_WIDTH, Spatial.MAX_WIDTH)
        push()
        if (save) prefs(c).edit().putFloat("spatial_width", spatialWidth).apply()
    }

    private fun push() {
        Equalizer.current = if (enabled) EqTuning(gains, preamp) else null
        Spatial.current = if (spatial) spatialWidth else null
        StereoBalance.current = balance
        runCatching { com.music.spotui.di.LocalPlayer.applyOffload() }
    }

    /**
     * BitChord's Dynamic Tone synthesis across the 10 octave bands:
     * - [x] (-5..+5): spectral tilt (Warm boosts lows/cuts highs; Bright boosts highs/cuts lows).
     * - [y] (-5..+5): mid contour (Scooped V-curve vs Mid-forward vocal presence).
     * - [focused]: tighter mid/presence Q when true, gentler broad shelves when false.
     */
    internal fun computeToneGains(x: Int, y: Int, focused: Boolean): FloatArray {
        val tiltWeights = if (focused) {
            floatArrayOf(-0.95f, -0.85f, -0.60f, -0.30f, -0.05f, 0.10f, 0.35f, 0.65f, 0.88f, 1.00f)
        } else {
            floatArrayOf(-1.00f, -0.80f, -0.55f, -0.32f, -0.10f, 0.10f, 0.32f, 0.55f, 0.80f, 1.00f)
        }
        val contourWeights = if (focused) {
            floatArrayOf(-0.45f, -0.35f, -0.10f, 0.45f, 0.90f, 1.00f, 0.75f, 0.20f, -0.25f, -0.40f)
        } else {
            floatArrayOf(-0.65f, -0.50f, -0.15f, 0.35f, 0.75f, 0.85f, 0.65f, 0.20f, -0.35f, -0.55f)
        }
        val tiltDb = x * 1.25f
        val contourDb = y * 1.20f
        return FloatArray(EqBands.COUNT) { i ->
            (tiltDb * tiltWeights[i] + contourDb * contourWeights[i]).coerceIn(EqBands.MIN_DB, EqBands.MAX_DB)
        }
    }

    private fun computeTonePreamp(gains: FloatArray): Float {
        val peakBoost = gains.maxOrNull() ?: 0f
        return if (peakBoost > 0.5f) -max(0f, peakBoost * 0.55f) else 0f
    }
}
