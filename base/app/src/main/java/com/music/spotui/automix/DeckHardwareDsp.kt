/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.automix

import android.annotation.TargetApi
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.os.Build
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Hardware-accelerated per-deck Bass Swap (`20–180 Hz`, `0 dB` <-> `-30 dB`) and DJ Filter Sweep
 * (`0.0f` = Low-Pass `400 Hz`, `0.5f` = Flat `20,000 Hz`, `1.0f` = High-Pass `2,500 Hz`) bound
 * directly to a real `ExoPlayer.audioSessionId` via Android `DynamicsProcessing` (API 28+) with
 * `Equalizer` fallback on older/restricted devices.
 *
 * Operating on `audioSessionId` applies EQ and filter sweeps at the `AudioTrack` output stage
 * (`~10ms` frame latency) instead of waiting behind ExoPlayer's decoded PCM buffer.
 */
class DeckHardwareDsp(private val deckLabel: String = "Deck") {

    @Volatile
    private var attachedSessionId: Int = 0

    @Volatile
    var isAttached: Boolean = false
        private set

    private var modernEffect: ModernSessionDsp? = null
    private var legacyEqualizer: LegacyEqualizerDsp? = null

    private var lastBassDb: Float = 0.0f
    private var lastFilterValue: Float = 0.5f

    @Synchronized
    fun attach(audioSessionId: Int): Boolean {
        if (audioSessionId <= 0) return false
        if (attachedSessionId == audioSessionId && isAttached) return true
        releaseInternal()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val created = runCatching { ModernSessionDsp.create(audioSessionId) }.getOrNull()
            if (created != null) {
                modernEffect = created
                attachedSessionId = audioSessionId
                isAttached = true
                created.apply(lastBassDb, lastFilterValue, force = true)
                return true
            }
        }
        val fallback = runCatching { LegacyEqualizerDsp.create(audioSessionId) }.getOrNull()
        if (fallback != null) {
            legacyEqualizer = fallback
            attachedSessionId = audioSessionId
            isAttached = true
            fallback.apply(lastBassDb, lastFilterValue, force = true)
            return true
        }
        attachedSessionId = 0
        isAttached = false
        return false
    }

    /**
     * Immediately updates hardware `PreEq` bands on `audioSessionId`.
     * @param bassCurveValue Normalized `[0.0f..1.0f]` where `1.0f = 0 dB` and `0.0f = -30 dB` on `20–180 Hz`.
     * @param filterValue Normalized `[0.0f..1.0f]` (`0.0f = LP 400 Hz`, `0.5f = Flat 20 kHz`, `1.0f = HP 2,500 Hz`).
     */
    @Synchronized
    fun updateFromCurves(bassCurveValue: Float, filterValue: Float) {
        val bassDb = curveToBassDb(bassCurveValue)
        val clampedFilter = filterValue.coerceIn(0.0f, 1.0f)
        lastBassDb = bassDb
        lastFilterValue = clampedFilter
        modernEffect?.apply(bassDb, clampedFilter, force = false)
        legacyEqualizer?.apply(bassDb, clampedFilter, force = false)
    }

    @Synchronized
    fun resetFlat() {
        lastBassDb = 0.0f
        lastFilterValue = 0.5f
        modernEffect?.apply(0.0f, 0.5f, force = true)
        legacyEqualizer?.apply(0.0f, 0.5f, force = true)
    }

    @Synchronized
    fun release() {
        releaseInternal()
    }

    private fun releaseInternal() {
        modernEffect?.release()
        modernEffect = null
        legacyEqualizer?.release()
        legacyEqualizer = null
        attachedSessionId = 0
        isAttached = false
    }

    @TargetApi(Build.VERSION_CODES.P)
    private class ModernSessionDsp(
        private val dp: DynamicsProcessing,
        private val eq: DynamicsProcessing.Eq,
    ) {
        private val appliedGains = FloatArray(BAND_CUTOFFS_HZ.size) { Float.NaN }

        fun apply(bassDb: Float, filterValue: Float, force: Boolean) {
            var changed = force
            for (i in BAND_CUTOFFS_HZ.indices) {
                val centerHz = BAND_CENTERS_HZ[i]
                val filterDb = computeFilterGainDb(centerHz, filterValue)
                val lowSwapDb = if (i == 0) bassDb else 0.0f
                val totalDb = (lowSwapDb + filterDb).coerceIn(MIN_BAND_DB, 0.0f)
                if (force || appliedGains[i].isNaN() || abs(totalDb - appliedGains[i]) >= 0.20f) {
                    appliedGains[i] = totalDb
                    eq.setBand(i, DynamicsProcessing.EqBand(true, BAND_CUTOFFS_HZ[i], totalDb))
                    changed = true
                }
            }
            if (changed) {
                runCatching { dp.setPreEqAllChannelsTo(eq) }
            }
        }

        fun release() {
            runCatching { dp.release() }
        }

        companion object {
            fun create(sessionId: Int): ModernSessionDsp {
                val bandCount = BAND_CUTOFFS_HZ.size
                val cfg = DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                    2,
                    true,
                    bandCount,
                    false,
                    0,
                    false,
                    0,
                    true,
                ).setPreferredFrameDuration(10.0f).build()
                val eq = DynamicsProcessing.Eq(true, true, bandCount)
                for (i in 0 until bandCount) {
                    eq.setBand(i, DynamicsProcessing.EqBand(true, BAND_CUTOFFS_HZ[i], 0.0f))
                }
                cfg.setPreEqAllChannelsTo(eq)
                val dp = DynamicsProcessing(0, sessionId, cfg)
                dp.enabled = true
                return ModernSessionDsp(dp, eq)
            }
        }
    }

    private class LegacyEqualizerDsp(private val eq: Equalizer) {
        private val minMb = eq.bandLevelRange[0].toInt()
        private val maxMb = eq.bandLevelRange[1].toInt()
        private val centerHzByBand = FloatArray(eq.numberOfBands.toInt()) { idx ->
            (eq.getCenterFreq(idx.toShort()) / 1000.0f).coerceAtLeast(20.0f)
        }
        private val appliedMb = IntArray(centerHzByBand.size) { Int.MIN_VALUE }

        fun apply(bassDb: Float, filterValue: Float, force: Boolean) {
            runCatching {
                for (i in centerHzByBand.indices) {
                    val hz = centerHzByBand[i]
                    val lowSwapDb = if (hz <= BASS_CROSSOVER_HZ) bassDb else 0.0f
                    val filterDb = computeFilterGainDb(hz, filterValue)
                    val targetMb = ((lowSwapDb + filterDb) * 100.0f).roundToInt().coerceIn(minMb, maxMb)
                    if (force || targetMb != appliedMb[i]) {
                        eq.setBandLevel(i.toShort(), targetMb.toShort())
                        appliedMb[i] = targetMb
                    }
                }
            }
        }

        fun release() {
            runCatching { eq.release() }
        }

        companion object {
            fun create(sessionId: Int): LegacyEqualizerDsp {
                val eq = Equalizer(0, sessionId)
                eq.enabled = true
                return LegacyEqualizerDsp(eq)
            }
        }
    }

    companion object {
        const val BASS_CROSSOVER_HZ = 180.0f
        const val BASS_CUT_DB = -30.0f
        const val LP_MIN_CUTOFF_HZ = 400.0f
        const val FLAT_BYPASS_HZ = 20_000.0f
        const val HP_MAX_CUTOFF_HZ = 2_500.0f
        private const val MIN_BAND_DB = -36.0f
        private val INV_LN2 = (1.0 / ln(2.0)).toFloat()

        // Band 0 strictly covers 20 Hz - 180 Hz (Bass Swap band); Bands 1..7 cover >= 180 Hz up to 20 kHz.
        private val BAND_CUTOFFS_HZ = floatArrayOf(
            180.0f,
            400.0f,
            800.0f,
            1_400.0f,
            2_500.0f,
            5_000.0f,
            10_000.0f,
            20_000.0f,
        )
        private val BAND_CENTERS_HZ = floatArrayOf(
            90.0f,
            270.0f,
            565.0f,
            1_060.0f,
            1_870.0f,
            3_535.0f,
            7_070.0f,
            14_140.0f,
        )

        /** Maps normalized `[0.0f..1.0f]` bass curve to `[-30.0 dB .. 0.0 dB]`. */
        fun curveToBassDb(curveValue: Float): Float {
            val v = curveValue.coerceIn(0.0f, 1.0f)
            return (BASS_CUT_DB * (1.0f - v)).coerceIn(BASS_CUT_DB, 0.0f)
        }

        /** Maps `[-30.0 dB .. 0.0 dB]` bass gain to linear amplitude (`1.0f` at `0 dB`, `0.03162f` at `-30 dB`). */
        fun bassCurveToLinearGain(curveValue: Float): Float {
            val db = curveToBassDb(curveValue)
            return 10.0f.pow(db / 20.0f)
        }

        /** Exact DJ filter cutoff frequency in Hz (`0.0f` -> `400 Hz` LP, `0.5f` -> `20,000 Hz` Flat, `1.0f` -> `2,500 Hz` HP). */
        fun filterValueToCutoffHz(filterValue: Float): Float {
            val v = filterValue.coerceIn(0.0f, 1.0f)
            if (abs(v - 0.5f) <= 0.012f) return FLAT_BYPASS_HZ
            return if (v < 0.5f) {
                val norm = (v / 0.5f).coerceIn(0.0f, 1.0f)
                LP_MIN_CUTOFF_HZ * (FLAT_BYPASS_HZ / LP_MIN_CUTOFF_HZ).pow(norm)
            } else {
                val norm = ((v - 0.5f) / 0.5f).coerceIn(0.0f, 1.0f)
                20.0f * (HP_MAX_CUTOFF_HZ / 20.0f).pow(norm)
            }
        }

        /** Computes 4th-order (`-24 dB/oct`) LP / Flat / HP gain at `freqHz` for `filterValue` in `[0.0f..1.0f]`. */
        fun computeFilterGainDb(freqHz: Float, filterValue: Float): Float {
            val v = filterValue.coerceIn(0.0f, 1.0f)
            if (abs(v - 0.5f) <= 0.012f) return 0.0f
            return if (v < 0.5f) {
                val lpCutoff = filterValueToCutoffHz(v)
                if (freqHz <= lpCutoff) 0.0f
                else (-24.0f * ln(freqHz / lpCutoff) * INV_LN2).coerceIn(MIN_BAND_DB, 0.0f)
            } else {
                val hpCutoff = filterValueToCutoffHz(v)
                if (freqHz >= hpCutoff) 0.0f
                else (-24.0f * ln(hpCutoff / freqHz.coerceAtLeast(20.0f)) * INV_LN2).coerceIn(MIN_BAND_DB, 0.0f)
            }
        }
    }
}
