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
import com.music.spotui.di.LocalOffload
import com.music.spotui.di.PlaybackPitch
import com.music.spotui.di.Reverb
import com.music.spotui.di.ReverbTuning
import com.music.spotui.di.Spatial
import com.music.spotui.di.StereoBalance
import com.music.spotui.di.TvSpatialAudioEngine
import kotlin.math.abs
import kotlin.math.max

private const val EQUALIZER_PREFS = "equalizer_prefs"

/** Start Android's preference-file read ahead of the first playback or settings screen. */
internal fun preloadEqualizerPreferences(context: Context) {
    context.getSharedPreferences(EQUALIZER_PREFS, Context.MODE_PRIVATE)
}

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

/** Ready-made stereo reverb tunings for [com.music.spotui.di.ReverbProcessor]. */
enum class ReverbPreset(val mix: Float, val roomSize: Float, val damping: Float) {
    OFF(mix = 0f, roomSize = 0.40f, damping = 0.50f),
    ROOM(mix = 0.22f, roomSize = 0.42f, damping = 0.45f),
    HALL(mix = 0.38f, roomSize = 0.72f, damping = 0.35f),
    SLOWED(mix = 0.48f, roomSize = 0.86f, damping = 0.62f),
    /** User-edited mix, room size, and damping values. */
    CUSTOM(mix = 0.30f, roomSize = 0.60f, damping = 0.50f),
}

/**
 * The equalizer, dynamic tone pad, stereo balance, spatial audio, speed and silence skipping
 * of the local player (ExoPlayer: extensions' streams, downloads, the device's files).
 */
object EqualizerPref {
    private fun prefs(c: Context) = c.getSharedPreferences(EQUALIZER_PREFS, Context.MODE_PRIVATE)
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
    var autoEqName by mutableStateOf(safeP?.getString("autoeq_name", null))
        private set
    var autoEqEnabled by mutableStateOf((safeP?.getBoolean("autoeq_enabled", false) ?: false) && safeP?.getString("autoeq_name", null) != null)
        private set
    private var autoEqGains by mutableStateOf(FloatArray(EqBands.COUNT) { safeP?.getFloat("autoeq_gain$it", 0f) ?: 0f })
    private var autoEqPreamp by mutableFloatStateOf(safeP?.getFloat("autoeq_preamp", 0f) ?: 0f)
    private var fixedBands = safeP?.getBoolean("autoeq_fixed_bands", false) ?: false

    /** BitChord Dynamic Tone Pad mode (true = Warm/Bright × Scooped/Mid-Forward pad, false = 10-band faders). */
    var dynamicMode by mutableStateOf(safeP?.getBoolean("dynamic_mode", false) ?: false)
        private set
    var toneX by mutableIntStateOf((safeP?.getInt("tone_x", 0) ?: 0).coerceIn(-5, 5))
        private set
    var toneY by mutableIntStateOf((safeP?.getInt("tone_y", 0) ?: 0).coerceIn(-5, 5))
        private set
    var toneFocused by mutableStateOf(safeP?.getBoolean("tone_focused", false) ?: false)
        private set

    var reverbEnabled by mutableStateOf(safeP?.getBoolean("reverb_enabled", false) ?: false)
        private set
    var reverbPreset by mutableStateOf(
        runCatching { ReverbPreset.valueOf(safeP?.getString("reverb_preset", null) ?: "OFF") }.getOrDefault(ReverbPreset.OFF),
    )
        private set
    private var customReverbMix by mutableFloatStateOf(
        (safeP?.getFloat("reverb_mix", ReverbPreset.CUSTOM.mix) ?: ReverbPreset.CUSTOM.mix).coerceIn(Reverb.MIN_PARAM, Reverb.MAX_PARAM),
    )
    private var customReverbRoomSize by mutableFloatStateOf(
        (safeP?.getFloat("reverb_room_size", ReverbPreset.CUSTOM.roomSize) ?: ReverbPreset.CUSTOM.roomSize).coerceIn(Reverb.MIN_PARAM, Reverb.MAX_PARAM),
    )
    private var customReverbDamping by mutableFloatStateOf(
        (safeP?.getFloat("reverb_damping", ReverbPreset.CUSTOM.damping) ?: ReverbPreset.CUSTOM.damping).coerceIn(Reverb.MIN_PARAM, Reverb.MAX_PARAM),
    )

    /** Left/right stereo balance trim: -1f hard left .. +1f hard right. */
    var balance by mutableFloatStateOf((safeP?.getFloat("balance", 0f) ?: 0f).coerceIn(-1f, 1f))
        private set

    var speed by mutableFloatStateOf((safeP?.getFloat("speed", 1f) ?: 1f).coerceIn(0.5f, 2f))
        private set
    var pitch by mutableFloatStateOf(
        (safeP?.getFloat("pitch", PlaybackPitch.DEFAULT_PITCH) ?: PlaybackPitch.DEFAULT_PITCH)
            .coerceIn(PlaybackPitch.MIN_PITCH, PlaybackPitch.MAX_PITCH),
    )
        private set
    var linkPitchToSpeed by mutableStateOf(safeP?.getBoolean("link_pitch_to_speed", false) ?: false)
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

    /** The reverb parameters shown and heard: the active preset's, or the user's custom sliders. */
    val reverbMix: Float get() = if (reverbPreset == ReverbPreset.CUSTOM) customReverbMix else reverbPreset.mix
    val reverbRoomSize: Float get() = if (reverbPreset == ReverbPreset.CUSTOM) customReverbRoomSize else reverbPreset.roomSize
    val reverbDamping: Float get() = if (reverbPreset == ReverbPreset.CUSTOM) customReverbDamping else reverbPreset.damping
    val reverbActive: Boolean get() = reverbEnabled && reverbMix > ReverbTuning.SETTLED_MIX

    /** The gains shown and heard: AutoEQ profile, Dynamic Tone curve when in [dynamicMode], else the preset's or user's curve. */
    val gains: FloatArray
        get() = when {
            autoEqEnabled -> autoEqGains
            dynamicMode -> computeToneGains(toneX, toneY, toneFocused)
            preset == EqPreset.CUSTOM -> customGains
            else -> preset.gains
        }

    val preamp: Float
        get() = when {
            autoEqEnabled -> autoEqPreamp
            dynamicMode -> computeTonePreamp(gains)
            preset == EqPreset.CUSTOM -> customPreamp
            else -> preset.preamp
        }

    init {
        runCatching { push() }
    }

    /** Apply the saved settings before a playback engine starts, including after a cold launch. */
    fun initialize() = Unit

    fun setEnabled(c: Context, on: Boolean) {
        enabled = on
        prefs(c).edit().putBoolean("enabled", on).apply()
        push()
    }

    fun setDynamicMode(c: Context, on: Boolean) {
        dynamicMode = on
        if (on) autoEqEnabled = false
        prefs(c).edit().putBoolean("dynamic_mode", on).putBoolean("autoeq_enabled", autoEqEnabled).apply()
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
        // Custom picked from the list: the curve last made by hand.
        dynamicMode = false
        autoEqEnabled = false
        preset = value
        prefs(c).edit()
            .putBoolean("dynamic_mode", false)
            .putBoolean("autoeq_enabled", false)
            .putString("preset", value.name)
            .apply()
        push()
    }

    fun setAutoEqEnabled(c: Context, on: Boolean) {
        if (on && autoEqName == null) return
        autoEqEnabled = on
        if (on) {
            dynamicMode = false
            enabled = true
        }
        prefs(c).edit()
            .putBoolean("autoeq_enabled", on)
            .putBoolean("dynamic_mode", dynamicMode)
            .putBoolean("enabled", enabled)
            .apply()
        push()
    }

    fun setAutoEqProfile(c: Context, profile: AutoEqProfile) {
        autoEqName = profile.name
        autoEqGains = profile.gains.copyOf(EqBands.COUNT)
        autoEqPreamp = profile.preamp
        fixedBands = profile.fixedBands
        autoEqEnabled = true
        dynamicMode = false
        enabled = true
        prefs(c).edit().apply {
            putString("autoeq_name", autoEqName)
            putBoolean("autoeq_fixed_bands", fixedBands)
            putBoolean("autoeq_enabled", true)
            putBoolean("dynamic_mode", false)
            putBoolean("enabled", true)
            autoEqGains.forEachIndexed { i, gain -> putFloat("autoeq_gain$i", gain) }
            putFloat("autoeq_preamp", autoEqPreamp)
        }.apply()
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
        autoEqEnabled = false
        dynamicMode = false
        customGains = g; customPreamp = pre; preset = EqPreset.CUSTOM
        push()
        if (save) save(c)
    }

    fun save(c: Context) {
        prefs(c).edit().apply {
            customGains.forEachIndexed { i, v -> putFloat("gain$i", v) }
            putBoolean("autoeq_enabled", autoEqEnabled)
            putBoolean("dynamic_mode", dynamicMode)
            putFloat("preamp", customPreamp)
            putString("preset", preset.name)
        }.apply()
    }

    fun setSpeed(c: Context, value: Float) {
        val clamped = value.coerceIn(0.5f, 2f)
        speed = if (abs(clamped - 1f) < 0.001f) 1f else clamped
        prefs(c).edit().putFloat("speed", speed).apply()
        runCatching { com.music.spotui.di.LocalPlayer.applyPlayback() }
        runCatching { com.music.spotui.di.AccountSync.listen.refresh() }
    }

    fun setPitch(c: Context, value: Float, save: Boolean = true) {
        val clamped = value.coerceIn(PlaybackPitch.MIN_PITCH, PlaybackPitch.MAX_PITCH)
        pitch = if (abs(clamped - 1f) < 0.001f) 1f else clamped
        if (save) prefs(c).edit().putFloat("pitch", pitch).apply()
        runCatching { com.music.spotui.di.LocalPlayer.applyPlayback() }
    }

    fun setLinkPitchToSpeed(c: Context, on: Boolean) {
        linkPitchToSpeed = on
        prefs(c).edit().putBoolean("link_pitch_to_speed", on).apply()
        runCatching { com.music.spotui.di.LocalPlayer.applyPlayback() }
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

    fun setReverbEnabled(c: Context, on: Boolean) {
        reverbEnabled = on
        if (on && reverbPreset == ReverbPreset.OFF) {
            reverbPreset = ReverbPreset.ROOM
        }
        prefs(c).edit()
            .putBoolean("reverb_enabled", reverbEnabled)
            .putString("reverb_preset", reverbPreset.name)
            .apply()
        push()
    }

    fun setReverbPreset(c: Context, value: ReverbPreset) {
        reverbPreset = value
        reverbEnabled = value != ReverbPreset.OFF
        prefs(c).edit()
            .putBoolean("reverb_enabled", reverbEnabled)
            .putString("reverb_preset", reverbPreset.name)
            .apply()
        push()
    }

    fun setReverbMix(c: Context, value: Float, save: Boolean = true) {
        updateCustomReverb(c, mix = value, roomSize = reverbRoomSize, damping = reverbDamping, save = save)
    }

    fun setReverbRoomSize(c: Context, value: Float, save: Boolean = true) {
        updateCustomReverb(c, mix = reverbMix, roomSize = value, damping = reverbDamping, save = save)
    }

    fun setReverbDamping(c: Context, value: Float, save: Boolean = true) {
        updateCustomReverb(c, mix = reverbMix, roomSize = reverbRoomSize, damping = value, save = save)
    }

    fun saveReverb(c: Context) {
        prefs(c).edit()
            .putBoolean("reverb_enabled", reverbEnabled)
            .putString("reverb_preset", reverbPreset.name)
            .putFloat("reverb_mix", customReverbMix)
            .putFloat("reverb_room_size", customReverbRoomSize)
            .putFloat("reverb_damping", customReverbDamping)
            .apply()
    }

    private fun updateCustomReverb(c: Context, mix: Float, roomSize: Float, damping: Float, save: Boolean) {
        customReverbMix = mix.coerceIn(Reverb.MIN_PARAM, Reverb.MAX_PARAM)
        customReverbRoomSize = roomSize.coerceIn(Reverb.MIN_PARAM, Reverb.MAX_PARAM)
        customReverbDamping = damping.coerceIn(Reverb.MIN_PARAM, Reverb.MAX_PARAM)
        reverbPreset = ReverbPreset.CUSTOM
        push()
        if (save) saveReverb(c)
    }

    /** Hands the EQ curve, spatial width, stereo balance, and reverb tuning to the players' audio stages. */
    private fun push() {
        val previouslyFlat = LocalOffload.flatEffects(Equalizer.current, Spatial.current, Reverb.current)
        Equalizer.current = if (enabled) EqTuning(gains, preamp, autoEqEnabled && fixedBands) else null
        Spatial.current = if (spatial) spatialWidth else null
        StereoBalance.current = balance
        Reverb.current = if (reverbActive) ReverbTuning(reverbMix, reverbRoomSize, reverbDamping) else null
        if (previouslyFlat != LocalOffload.flatEffects(Equalizer.current, Spatial.current, Reverb.current) || abs(balance) >= 0.005f) {
            runCatching { com.music.spotui.di.LocalPlayer.applyOffload() }
        }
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
