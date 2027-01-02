/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.data.preferences

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.music.spotui.automix.BassSwapTransitionEngine
import com.music.spotui.automix.BeatGridAnalyzer
import com.music.spotui.di.Graph
import com.music.spotui.di.LocalPlayer
import com.music.spotui.di.LocalQueuePrefetch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persistent 3-mode song preloading strategy controlling how Revera balances instant song startup
 * with gapless handoff and sub-20ms DJ transition pre-arming.
 */
enum class PreloadMode(val key: String) {
    /**
     * Mode 1: Every song starts immediately with zero next-track preload at startup.
     * Waits until Track A reaches <= 30,000ms remaining before quietly loading Track B
     * for standard gapless handoff. Disables custom DJ Mix transitions.
     */
    LATE_30S_STANDARD("late_30s_standard"),

    /**
     * Mode 2: Completely disables standby pre-buffering, background BPM/waveform scanning,
     * and early Track B initialization while Track A starts or plays.
     * Prepares Track B only when Transition Editor Preview opens or at triggerPosMs.
     */
    INSTANT_NO_PRELOAD("instant_no_preload"),

    /**
     * Mode 3: Waits until Track A is STATE_READY and playing smoothly for > 3,000ms before
     * quietly pre-arming Track B at deckBCueInMs (playWhenReady = false, STATE_READY)
     * so DJ transitions fire with < 20ms precision without slowing song startup.
     */
    PRE_ARMED_MIX("pre_armed_mix");

    val allowsMixTransitions: Boolean
        get() = this != LATE_30S_STANDARD

    val allowsPlaylistMixTransitions: Boolean
        get() = allowsMixTransitions

    val allowsEarlyStandbyPreArm: Boolean
        get() = this == PRE_ARMED_MIX

    val allowsBackgroundAnalysis: Boolean
        get() = this != INSTANT_NO_PRELOAD

    companion object {
        const val LATE_STANDARD_WINDOW_MS = 30_000L
        const val PRE_ARM_STEADY_PLAY_MS = 3_000L

        fun parse(raw: String?): PreloadMode =
            entries.firstOrNull { it.key == raw } ?: PRE_ARMED_MIX
    }
}

object PreloadModePref {
    private const val PREFS = "settings_prefs"
    private const val KEY_PRELOAD_MODE = "song_preload_mode"

    private val initialMode: PreloadMode = runCatching {
        PreloadMode.parse(
            Graph.app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_PRELOAD_MODE, null),
        )
    }.getOrDefault(PreloadMode.PRE_ARMED_MIX)

    private val _modeFlow = MutableStateFlow(initialMode)
    val modeFlow: StateFlow<PreloadMode> = _modeFlow.asStateFlow()

    var mode by mutableStateOf(initialMode)
        private set

    val current: PreloadMode
        get() = _modeFlow.value

    fun init(context: Context?) {
        val ctx = context ?: return
        val loaded = PreloadMode.parse(
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_PRELOAD_MODE, null),
        )
        _modeFlow.value = loaded
        mode = loaded
    }

    fun setForTesting(value: PreloadMode) {
        _modeFlow.value = value
        mode = value
    }

    fun setMode(context: Context?, value: PreloadMode) {
        if (_modeFlow.value == value) return
        _modeFlow.value = value
        mode = value
        val ctx = context ?: runCatching { Graph.app }.getOrNull()
        ctx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?.edit()
            ?.putString(KEY_PRELOAD_MODE, value.key)
            ?.apply()
        if (value == PreloadMode.INSTANT_NO_PRELOAD) {
            runCatching { LocalQueuePrefetch.cancel() }
            runCatching { BeatGridAnalyzer.cancelBackgroundQueue() }
        }
        runCatching { BassSwapTransitionEngine.onMixConfigChanged() }
        runCatching {
            val mainLooper = Looper.getMainLooper()
            if (mainLooper != null) {
                Handler(mainLooper).post { LocalPlayer.prefetchSettingsChanged() }
            }
        }
    }
}
