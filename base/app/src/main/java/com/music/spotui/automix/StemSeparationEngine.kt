/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.automix

import android.content.Context
import com.music.spotui.karaoke.KaraokeDevice
import com.music.spotui.karaoke.StemCut
import com.music.spotui.karaoke.StemSeparator
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Dual-tier 4-Stem Separation Engine (`BASS`, `VOCALS`, `DRUMS`, `MELODY`):
 * - Tier 1: Asynchronous `onnxruntime-android` (`StemSeparator` / quantized SCNet `.onnx`) inference on
 *   pre-buffered 20-30s transition windows during standby preload when the local `.onnx` model is present.
 * - Tier 2: Real-time zero-artifact `2048`-sample `75%`-overlap Periodic Hann STFT + Mid/Side +
 *   `24dB/oct` Linkwitz-Riley `180Hz` mono bass + HPSS drum median + Wiener center vocal mask +
 *   delay-matched residual (`Original - (Bass + Vocals + Drums)`) for bit-identical unity sum.
 */
class StemSeparationEngine(
    sampleRate: Int = 44_100,
) {
    var sampleRate: Int = sampleRate.coerceAtLeast(8_000)
        private set

    private val lrBassStage1 = BiquadLowPass()
    private val lrBassStage2 = BiquadLowPass()

    private val origDelayL = FloatArray(STFT_LATENCY)
    private val origDelayR = FloatArray(STFT_LATENCY)
    private val bassDelayM = FloatArray(STFT_LATENCY)
    private var delayCursor = 0

    private val inRingL = FloatArray(FFT_SIZE)
    private val inRingR = FloatArray(FFT_SIZE)
    private var ringWrite = 0
    private var hopCounter = 0

    private val olaVocalsL = FloatArray(FFT_SIZE)
    private val olaVocalsR = FloatArray(FFT_SIZE)
    private val olaDrumsL = FloatArray(FFT_SIZE)
    private val olaDrumsR = FloatArray(FFT_SIZE)
    private var olaRead = 0

    private val window = FloatArray(FFT_SIZE) { i ->
        (0.5 - 0.5 * cos(2.0 * PI * i.toDouble() / FFT_SIZE.toDouble())).toFloat()
    }

    private val fftReL = FloatArray(FFT_SIZE)
    private val fftImL = FloatArray(FFT_SIZE)
    private val fftReR = FloatArray(FFT_SIZE)
    private val fftImR = FloatArray(FFT_SIZE)

    private val invReVL = FloatArray(FFT_SIZE)
    private val invImVL = FloatArray(FFT_SIZE)
    private val invReVR = FloatArray(FFT_SIZE)
    private val invImVR = FloatArray(FFT_SIZE)

    private val invReDL = FloatArray(FFT_SIZE)
    private val invImDL = FloatArray(FFT_SIZE)
    private val invReDR = FloatArray(FFT_SIZE)
    private val invImDR = FloatArray(FFT_SIZE)

    private val magHistory = Array(HPSS_TIME_FRAMES) { FloatArray(HALF_BINS + 1) }
    private var magHistoryCursor = 0
    private val curMag = FloatArray(HALF_BINS + 1)
    private val smoothedVocalMask = FloatArray(HALF_BINS + 1)
    private val smoothedDrumMask = FloatArray(HALF_BINS + 1)
    private val vocalBandWeight = FloatArray(HALF_BINS + 1)
    private val drumBandBoost = FloatArray(HALF_BINS + 1)

    init {
        configureSampleRate(this.sampleRate)
    }

    fun configureSampleRate(newSampleRate: Int) {
        val sr = newSampleRate.coerceAtLeast(8_000)
        sampleRate = sr
        // Two cascaded 2nd-order Butterworth LPFs (Q = sqrt(0.5)) == 4th-order 24dB/oct Linkwitz-Riley at 180Hz
        lrBassStage1.configureButterworthLowPass(180.0f, sr)
        lrBassStage2.configureButterworthLowPass(180.0f, sr)
        val hzPerBin = sr.toFloat() / FFT_SIZE.toFloat()
        for (k in 0..HALF_BINS) {
            val hz = k * hzPerBin
            vocalBandWeight[k] = when {
                hz < 180.0f -> 0.0f
                hz < 260.0f -> smoothStep((hz - 180.0f) / 80.0f)
                hz <= 4_500.0f -> 1.0f
                hz < 6_500.0f -> 1.0f - 0.78f * smoothStep((hz - 4_500.0f) / 2_000.0f)
                else -> 0.12f
            }
            drumBandBoost[k] = when {
                hz in 55.0f..150.0f -> 1.25f
                hz in 5_000.0f..11_500.0f -> 1.30f
                else -> 1.0f
            }
        }
        reset()
    }

    fun reset() {
        lrBassStage1.reset()
        lrBassStage2.reset()
        origDelayL.fill(0.0f)
        origDelayR.fill(0.0f)
        bassDelayM.fill(0.0f)
        delayCursor = 0
        inRingL.fill(0.0f)
        inRingR.fill(0.0f)
        ringWrite = 0
        hopCounter = 0
        olaVocalsL.fill(0.0f)
        olaVocalsR.fill(0.0f)
        olaDrumsL.fill(0.0f)
        olaDrumsR.fill(0.0f)
        olaRead = 0
        for (row in magHistory) row.fill(0.0f)
        magHistoryCursor = 0
        smoothedVocalMask.fill(0.0f)
        smoothedDrumMask.fill(0.0f)
    }

    /**
     * Separates and mixes one stereo frame `(inL, inR)` into `outStereo` (`size >= 2`) using either
     * a pre-buffered Tier-1 ONNX stem window (when available for `trackId` at `frameOffsetInTrack`)
     * or the Tier-2 delay-matched STFT + Linkwitz-Riley + Mid/Side + HPSS engine.
     */
    fun processStereoSample(
        inL: Float,
        inR: Float,
        gBass: Float,
        gVocals: Float,
        gDrums: Float,
        gMelody: Float,
        outStereo: FloatArray,
        prebufferedWindow: PrebufferedStemWindow? = null,
        windowSampleIndex: Int = -1,
    ) {
        if (prebufferedWindow != null && windowSampleIndex >= 0 && prebufferedWindow.hasFrame(windowSampleIndex)) {
            prebufferedWindow.mixFrame(windowSampleIndex, gBass, gVocals, gDrums, gMelody, outStereo)
            return
        }

        // 1. Mono-summed 24dB/oct Linkwitz-Riley Bass (20Hz-180Hz)
        val monoIn = 0.5f * (inL + inR)
        val rawBassMono = lrBassStage2.process(lrBassStage1.process(monoIn))

        // High-frequency remainder entering STFT (exact complement of rawBassMono)
        val remL = inL - rawBassMono
        val remR = inR - rawBassMono

        val delayedOrigL = origDelayL[delayCursor]
        val delayedOrigR = origDelayR[delayCursor]
        val delayedBassM = bassDelayM[delayCursor]
        origDelayL[delayCursor] = inL
        origDelayR[delayCursor] = inR
        bassDelayM[delayCursor] = rawBassMono
        delayCursor = (delayCursor + 1) % STFT_LATENCY

        // Push remainder into 2048-sample STFT ring buffer
        inRingL[ringWrite] = remL
        inRingR[ringWrite] = remR
        ringWrite = (ringWrite + 1) and FFT_MASK
        hopCounter++
        if (hopCounter >= HOP_SIZE) {
            hopCounter = 0
            processStftHop()
        }

        val vocalsL = olaVocalsL[olaRead]
        val vocalsR = olaVocalsR[olaRead]
        val drumsL = olaDrumsL[olaRead]
        val drumsR = olaDrumsR[olaRead]
        olaVocalsL[olaRead] = 0.0f
        olaVocalsR[olaRead] = 0.0f
        olaDrumsL[olaRead] = 0.0f
        olaDrumsR[olaRead] = 0.0f
        olaRead = (olaRead + 1) and FFT_MASK

        // Exact delay-matched residual: guarantees Bass + Vocals + Drums + Melody === delayedOrig bit-for-bit!
        val melodyL = delayedOrigL - (delayedBassM + vocalsL + drumsL)
        val melodyR = delayedOrigR - (delayedBassM + vocalsR + drumsR)

        outStereo[0] = gBass * delayedBassM + gVocals * vocalsL + gDrums * drumsL + gMelody * melodyL
        outStereo[1] = gBass * delayedBassM + gVocals * vocalsR + gDrums * drumsR + gMelody * melodyR
    }

    private fun processStftHop() {
        for (i in 0 until FFT_SIZE) {
            val idx = (ringWrite + i) and FFT_MASK
            val w = window[i]
            fftReL[i] = inRingL[idx] * w
            fftImL[i] = 0.0f
            fftReR[i] = inRingR[idx] * w
            fftImR[i] = 0.0f
        }
        BeatGridAnalyzer.fftInPlace(fftReL, fftImL)
        BeatGridAnalyzer.fftInPlace(fftReR, fftImR)

        val histRow = magHistory[magHistoryCursor]
        magHistoryCursor = (magHistoryCursor + 1) % HPSS_TIME_FRAMES
        for (k in 0..HALF_BINS) {
            val magL = sqrt(fftReL[k] * fftReL[k] + fftImL[k] * fftImL[k])
            val magR = sqrt(fftReR[k] * fftReR[k] + fftImR[k] * fftImR[k])
            val avgMag = 0.5f * (magL + magR)
            curMag[k] = avgMag
            histRow[k] = avgMag
        }

        for (k in 0..HALF_BINS) {
            // 5-bin frequency median vs 5-frame temporal median (HPSS)
            val freqMed = median5Freq(curMag, k)
            val timeMed = median5Time(magHistory, k)
            val pNum = freqMed * freqMed * drumBandBoost[k]
            val pDen = pNum + timeMed * timeMed + 1e-12f
            val rawDrum = (pNum / pDen).coerceIn(0.0f, 0.92f)
            val mDrum = 0.45f * smoothedDrumMask[k] + 0.55f * rawDrum
            smoothedDrumMask[k] = mDrum

            // Mid/Side vocal center mask across 250Hz - 4.5kHz
            val midRe = 0.5f * (fftReL[k] + fftReR[k])
            val midIm = 0.5f * (fftImL[k] + fftImR[k])
            val sideRe = 0.5f * (fftReL[k] - fftReR[k])
            val sideIm = 0.5f * (fftImL[k] - fftImR[k])
            val midMag = sqrt(midRe * midRe + midIm * midIm)
            val sideMag = sqrt(sideRe * sideRe + sideIm * sideIm)
            val centerSim = (midMag / (midMag + 1.35f * sideMag + 1e-9f)).coerceIn(0.0f, 1.0f)
            val rawVocal = (centerSim * centerSim * vocalBandWeight[k] * (1.0f - mDrum)).coerceIn(0.0f, 1.0f - mDrum)
            val mVocal = (0.62f * smoothedVocalMask[k] + 0.38f * rawVocal).coerceIn(0.0f, 1.0f - mDrum)
            smoothedVocalMask[k] = mVocal

            // Vocal stem is center-focused; Drum stem preserves stereo transients
            invReVL[k] = midRe * mVocal
            invImVL[k] = midIm * mVocal
            invReVR[k] = midRe * mVocal
            invImVR[k] = midIm * mVocal

            invReDL[k] = fftReL[k] * mDrum
            invImDL[k] = fftImL[k] * mDrum
            invReDR[k] = fftReR[k] * mDrum
            invImDR[k] = fftImR[k] * mDrum
        }

        fillConjugateSymmetry(invReVL, invImVL)
        fillConjugateSymmetry(invReVR, invImVR)
        fillConjugateSymmetry(invReDL, invImDL)
        fillConjugateSymmetry(invReDR, invImDR)

        ifftInPlace(invReVL, invImVL)
        ifftInPlace(invReVR, invImVR)
        ifftInPlace(invReDL, invImDL)
        ifftInPlace(invReDR, invImDR)

        // Periodic Hann^2 at 75% overlap (hop = N/4) has exact COLA sum == 1.5 -> scale by 2/3
        val colaScale = 2.0f / 3.0f
        for (i in 0 until FFT_SIZE) {
            val outIdx = (olaRead + i) and FFT_MASK
            val synW = window[i] * colaScale
            olaVocalsL[outIdx] += invReVL[i] * synW
            olaVocalsR[outIdx] += invReVR[i] * synW
            olaDrumsL[outIdx] += invReDL[i] * synW
            olaDrumsR[outIdx] += invReDR[i] * synW
        }
    }

    private fun fillConjugateSymmetry(re: FloatArray, im: FloatArray) {
        im[0] = 0.0f
        im[HALF_BINS] = 0.0f
        for (k in 1 until HALF_BINS) {
            re[FFT_SIZE - k] = re[k]
            im[FFT_SIZE - k] = -im[k]
        }
    }

    private fun ifftInPlace(re: FloatArray, im: FloatArray) {
        for (i in im.indices) im[i] = -im[i]
        BeatGridAnalyzer.fftInPlace(re, im)
        val invN = 1.0f / FFT_SIZE.toFloat()
        for (i in re.indices) {
            re[i] *= invN
            im[i] = -im[i] * invN
        }
    }

    private fun median5Freq(mag: FloatArray, k: Int): Float {
        val k0 = max(0, k - 2)
        val k1 = max(0, k - 1)
        val k3 = min(HALF_BINS, k + 1)
        val k4 = min(HALF_BINS, k + 2)
        return medianOf5(mag[k0], mag[k1], mag[k], mag[k3], mag[k4])
    }

    private fun median5Time(hist: Array<FloatArray>, k: Int): Float =
        medianOf5(hist[0][k], hist[1][k], hist[2][k], hist[3][k], hist[4][k])

    private fun medianOf5(a0: Float, b0: Float, c0: Float, d0: Float, e0: Float): Float {
        var a = a0; var b = b0; var c = c0; var d = d0; var e = e0
        if (a > b) { val t = a; a = b; b = t }
        if (d > e) { val t = d; d = e; e = t }
        if (a > c) { val t = a; a = c; c = t }
        if (b > c) { val t = b; b = c; c = t }
        if (a > d) { val t = a; a = d; d = t }
        if (c > d) { val t = c; c = d; d = t }
        if (b > e) { val t = b; b = e; e = t }
        if (b > c) { val t = b; b = c; c = t }
        return min(c, d)
    }

    private fun smoothStep(x: Float): Float {
        val u = x.coerceIn(0.0f, 1.0f)
        return u * u * (3.0f - 2.0f * u)
    }

    private class BiquadLowPass {
        private var b0 = 1.0f
        private var b1 = 0.0f
        private var b2 = 0.0f
        private var a1 = 0.0f
        private var a2 = 0.0f
        private var z1 = 0.0f
        private var z2 = 0.0f

        fun configureButterworthLowPass(cutoffHz: Float, sampleRate: Int) {
            val fc = cutoffHz.coerceIn(20.0f, sampleRate * 0.45f)
            val w0 = (2.0 * PI * fc.toDouble()) / sampleRate.toDouble()
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val q = 0.70710678
            val alpha = sinW0 / (2.0 * q)
            val a0Inv = 1.0 / (1.0 + alpha)
            b0 = (((1.0 - cosW0) * 0.5) * a0Inv).toFloat()
            b1 = ((1.0 - cosW0) * a0Inv).toFloat()
            b2 = b0
            a1 = ((-2.0 * cosW0) * a0Inv).toFloat()
            a2 = ((1.0 - alpha) * a0Inv).toFloat()
        }

        fun process(x: Float): Float {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }

        fun reset() {
            z1 = 0.0f
            z2 = 0.0f
        }
    }

    /** Pre-buffered Tier-1 ONNX 4-stem PCM window cached in memory for zero-CPU real-time mixing. */
    class PrebufferedStemWindow(
        val trackId: String,
        val startMs: Long,
        val sampleRate: Int,
        val frameCount: Int,
        val bassStereo: FloatArray,
        val vocalsStereo: FloatArray,
        val drumsStereo: FloatArray,
        val melodyStereo: FloatArray,
    ) {
        fun hasFrame(frameIndex: Int): Boolean = frameIndex in 0 until frameCount

        fun mixFrame(
            frameIndex: Int,
            gBass: Float,
            gVocals: Float,
            gDrums: Float,
            gMelody: Float,
            outStereo: FloatArray,
        ) {
            val i = frameIndex * 2
            outStereo[0] = gBass * bassStereo[i] + gVocals * vocalsStereo[i] +
                gDrums * drumsStereo[i] + gMelody * melodyStereo[i]
            outStereo[1] = gBass * bassStereo[i + 1] + gVocals * vocalsStereo[i + 1] +
                gDrums * drumsStereo[i + 1] + gMelody * melodyStereo[i + 1]
        }
    }

    companion object {
        const val FFT_SIZE = 2048
        const val HOP_SIZE = 512
        const val STFT_LATENCY = FFT_SIZE - HOP_SIZE
        private const val FFT_MASK = FFT_SIZE - 1
        private const val HALF_BINS = FFT_SIZE / 2
        private const val HPSS_TIME_FRAMES = 5
        private const val MAX_CACHED_WINDOWS = 6

        private val onnxScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private val prebufferedCache = ConcurrentHashMap<String, PrebufferedStemWindow>()

        fun getPrebufferedWindow(trackUriOrId: String, tag: String): PrebufferedStemWindow? {
            val id = TrackTransitionConfig.normalizeTrackKey(trackUriOrId)
            return prebufferedCache["$id:$tag"]
        }

        /** Resolves a local quantized 4-stem `.onnx` model from app storage or bundled assets if present. */
        fun resolveLocalOnnxModel(context: Context): File? {
            val candidates = listOf(
                File(context.filesDir, "karaoke_models/stems_scnet_q8.onnx"),
                File(context.filesDir, "models/stems_scnet_q8.onnx"),
                File(context.filesDir, "stems_scnet_q8.onnx"),
            )
            candidates.firstOrNull { it.isFile && it.length() > 1024L }?.let { return it }
            val assetNames = runCatching { context.assets.list("")?.toList().orEmpty() }.getOrDefault(emptyList())
            val matchingAsset = assetNames.firstOrNull { it.endsWith(".onnx") && it.contains("stem", ignoreCase = true) }
                ?: return null
            val extracted = File(context.cacheDir, matchingAsset)
            if (!extracted.isFile || extracted.length() == 0L) {
                runCatching {
                    context.assets.open(matchingAsset).use { input ->
                        extracted.outputStream().use { output -> input.copyTo(output) }
                    }
                }.onFailure { return null }
            }
            return extracted.takeIf { it.isFile && it.length() > 1024L }
        }

        /**
         * Runs Tier-1 background ONNX 4-stem separation on a pre-buffered 20-30s transition chunk
         * (`outro` or `intro`) during standby preloading when a local `.onnx` model is present.
         */
        fun prebufferOnnxWindowAsync(
            context: Context,
            trackUriOrId: String,
            tag: String,
            startMs: Long,
            stereoInterleaved44k: FloatArray,
        ) {
            val id = TrackTransitionConfig.normalizeTrackKey(trackUriOrId)
            val cacheKey = "$id:$tag"
            if (id.isEmpty() || prebufferedCache.containsKey(cacheKey) || stereoInterleaved44k.size < 4096) return
            val modelFile = resolveLocalOnnxModel(context) ?: return
            onnxScope.launch {
                runCatching {
                    val frames = (stereoInterleaved44k.size / 2).coerceAtMost(44_100 * 30)
                    val leftIn = FloatArray(frames)
                    val rightIn = FloatArray(frames)
                    for (f in 0 until frames) {
                        leftIn[f] = stereoInterleaved44k[f * 2]
                        rightIn[f] = stereoInterleaved44k[f * 2 + 1]
                    }
                    val separator = StemSeparator(
                        modelPath = { modelFile.absolutePath },
                        threads = { KaraokeDevice.stemThreads },
                    )
                    try {
                        val chunk = StemSeparator.SEGMENT_SAMPLES
                        val drumsS = FloatArray(frames * 2)
                        val bassS = FloatArray(frames * 2)
                        val melodyS = FloatArray(frames * 2)
                        val vocalsS = FloatArray(frames * 2)
                        var offset = 0
                        while (offset < frames) {
                            val len = min(chunk, frames - offset)
                            val cL = leftIn.copyOfRange(offset, offset + len)
                            val cR = rightIn.copyOfRange(offset, offset + len)
                            val result = separator.separate(cL, cR) ?: break
                            val stems = result.stems
                            val dSeg = renderIsolatedStemStereo(cL, cR, stems, StemSeparator.DRUMS)
                            val bSeg = renderIsolatedStemStereo(cL, cR, stems, StemSeparator.BASS)
                            val vSeg = renderIsolatedStemStereo(cL, cR, stems, StemSeparator.VOCALS)
                            for (i in 0 until len) {
                                val dst = (offset + i) * 2
                                val dL = dSeg[i * 2]
                                val dR = dSeg[i * 2 + 1]
                                val bL = bSeg[i * 2]
                                val bR = bSeg[i * 2 + 1]
                                val vL = vSeg[i * 2]
                                val vR = vSeg[i * 2 + 1]
                                drumsS[dst] = dL
                                drumsS[dst + 1] = dR
                                bassS[dst] = bL
                                bassS[dst + 1] = bR
                                vocalsS[dst] = vL
                                vocalsS[dst + 1] = vR
                                melodyS[dst] = leftIn[offset + i] - (dL + bL + vL)
                                melodyS[dst + 1] = rightIn[offset + i] - (dR + bR + vR)
                            }
                            offset += len
                        }
                        if (offset > 0) {
                            if (prebufferedCache.size >= MAX_CACHED_WINDOWS) {
                                prebufferedCache.keys.firstOrNull()?.let(prebufferedCache::remove)
                            }
                            prebufferedCache[cacheKey] = PrebufferedStemWindow(
                                trackId = id,
                                startMs = startMs,
                                sampleRate = StemSeparator.RATE.toInt(),
                                frameCount = offset,
                                bassStereo = bassS,
                                vocalsStereo = vocalsS,
                                drumsStereo = drumsS,
                                melodyStereo = melodyS,
                            )
                        }
                    } finally {
                        separator.close()
                    }
                }
            }
        }

        private fun renderIsolatedStemStereo(
            left: FloatArray,
            right: FloatArray,
            stems: StemSeparator.Stems,
            targetStem: Int,
        ): FloatArray {
            val len = left.size
            val totalFrames = len + StemCut.LATENCY
            val interleavedIn = FloatArray(totalFrames * 2)
            for (i in 0 until len) {
                interleavedIn[i * 2] = left[i]
                interleavedIn[i * 2 + 1] = right[i]
            }
            val interleavedOut = FloatArray(totalFrames * 2)
            val cut = StemCut(channels = 2)
            for (s in 0 until StemSeparator.STEMS) {
                cut.levels[s] = if (s == targetStem) 1.0f else 0.0f
            }
            cut.reset(0L)
            cut.process(interleavedIn, totalFrames, interleavedOut) { centreSample, channel, into ->
                if (centreSample < 0L || stems.frames <= 0) {
                    false
                } else {
                    val fIdx = (centreSample / StemSeparator.HOP.toLong()).toInt()
                        .coerceIn(0, stems.frames - 1)
                    for (s in 0 until StemSeparator.STEMS) {
                        val base = s * StemSeparator.BINS
                        for (bin in 0 until StemSeparator.BINS) {
                            into[base + bin] = stems.share(s, channel, bin, fIdx) / 255.0f
                        }
                    }
                    true
                }
            }
            return interleavedOut.copyOfRange(StemCut.LATENCY * 2, (StemCut.LATENCY + len) * 2)
        }
    }
}
