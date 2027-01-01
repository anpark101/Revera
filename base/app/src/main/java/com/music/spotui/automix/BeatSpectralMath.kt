/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.automix

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

internal object BeatSpectralMath {

    const val FFT_SIZE = 1024
    const val HOP_SIZE = 256

    class OnsetEnvelopes(
        val combined: FloatArray,
        val lowKick: FloatArray,
        val highTransient: FloatArray,
    )

    fun computeMultiBandOnsetEnvelope(samples: FloatArray, sampleRate: Int): OnsetEnvelopes {
        val numFrames = max(1, (samples.size - FFT_SIZE) / HOP_SIZE + 1)
        val combined = FloatArray(numFrames)
        val lowKick = FloatArray(numFrames)
        val highTransient = FloatArray(numFrames)

        val window = FloatArray(FFT_SIZE) { i ->
            (0.5 - 0.5 * cos(2.0 * PI * i.toDouble() / FFT_SIZE.toDouble())).toFloat()
        }
        val re = FloatArray(FFT_SIZE)
        val im = FloatArray(FFT_SIZE)
        val halfBins = FFT_SIZE / 2
        val prevMag = FloatArray(halfBins)

        val hzPerBin = sampleRate.toFloat() / FFT_SIZE.toFloat()
        val lowStart = max(1, (30.0f / hzPerBin).roundToInt())
        val lowEnd = min(halfBins - 1, max(lowStart + 1, (150.0f / hzPerBin).roundToInt()))
        val midEnd = min(halfBins - 1, max(lowEnd + 1, (2_000.0f / hzPerBin).roundToInt()))
        val highEnd = min(halfBins - 1, max(midEnd + 1, (8_000.0f / hzPerBin).roundToInt()))

        for (f in 0 until numFrames) {
            val base = f * HOP_SIZE
            for (i in 0 until FFT_SIZE) {
                val s = if (base + i < samples.size) samples[base + i] else 0.0f
                re[i] = s * window[i]
                im[i] = 0.0f
            }
            fftInPlace(re, im)
            var fluxLow = 0.0f
            var fluxMid = 0.0f
            var fluxHigh = 0.0f
            for (bin in lowStart..highEnd) {
                val mag = ln(1.0f + 16.0f * sqrt(re[bin] * re[bin] + im[bin] * im[bin]))
                val diff = mag - prevMag[bin]
                prevMag[bin] = mag
                if (diff > 0.0f) {
                    when {
                        bin <= lowEnd -> fluxLow += diff
                        bin <= midEnd -> fluxMid += diff
                        else -> fluxHigh += diff
                    }
                }
            }
            val normLow = fluxLow / max(1, lowEnd - lowStart + 1).toFloat()
            val normMid = fluxMid / max(1, midEnd - lowEnd).toFloat()
            val normHigh = fluxHigh / max(1, highEnd - midEnd).toFloat()
            lowKick[f] = normLow
            highTransient[f] = normHigh
            combined[f] = 1.65f * normLow + 0.50f * normMid + 1.20f * normHigh
        }
        subtractAdaptiveMeanAndNormalize(combined, max(3, (0.35f * sampleRate / HOP_SIZE).roundToInt()))
        subtractAdaptiveMeanAndNormalize(lowKick, max(3, (0.35f * sampleRate / HOP_SIZE).roundToInt()))
        subtractAdaptiveMeanAndNormalize(highTransient, max(3, (0.25f * sampleRate / HOP_SIZE).roundToInt()))
        return OnsetEnvelopes(combined, lowKick, highTransient)
    }

    private fun subtractAdaptiveMeanAndNormalize(arr: FloatArray, radius: Int) {
        if (arr.isEmpty()) return
        val copy = arr.copyOf()
        var maxVal = 1e-6f
        var running = 0.0
        var count = 0
        for (i in 0 until min(arr.size, radius)) {
            running += copy[i]
            count++
        }
        for (i in arr.indices) {
            val addIdx = i + radius
            if (addIdx < copy.size) {
                running += copy[addIdx]
                count++
            }
            val remIdx = i - radius - 1
            if (remIdx >= 0) {
                running -= copy[remIdx]
                count--
            }
            val mean = if (count > 0) (running / count.toDouble()).toFloat() else 0.0f
            val v = (copy[i] - mean).coerceAtLeast(0.0f)
            arr[i] = v
            if (v > maxVal) maxVal = v
        }
        val inv = 1.0f / maxVal
        for (i in arr.indices) arr[i] *= inv
    }

    fun estimateTempoBpm(
        combinedFlux: FloatArray,
        lowBandFlux: FloatArray,
        highBandFlux: FloatArray,
        fps: Float,
    ): Float {
        if (combinedFlux.size < 32) return 120.0f
        val minBpm = BeatGridResult.MIN_BPM
        val maxBpm = BeatGridResult.MAX_BPM
        val step = 0.25f
        val numSteps = ((maxBpm - minBpm) / step).roundToInt() + 1
        val scores = FloatArray(numSteps)

        for (idx in 0 until numSteps) {
            val bpm = minBpm + idx * step
            val lag = (60.0f * fps) / bpm
            val ac1 = lagCorrelation(combinedFlux, lag)
            val ac2 = lagCorrelation(combinedFlux, lag * 2.0f)
            val ac4 = lagCorrelation(lowBandFlux, lag * 4.0f)
            val acHalf = if (lag * 0.5f >= 4.0f) lagCorrelation(highBandFlux, lag * 0.5f) else 0.0f
            val logRatio = ln((bpm / 120.0f).toDouble()) / 0.58
            val prior = exp(-0.5 * logRatio * logRatio).toFloat()
            val comb = ac1 + 0.48f * ac2 + 0.26f * ac4 + 0.16f * acHalf
            scores[idx] = comb * (0.72f + 0.28f * prior)
        }

        var bestIdx = 0
        for (i in 1 until numSteps) {
            if (scores[i] > scores[bestIdx]) bestIdx = i
        }
        var refinedBpm = minBpm + bestIdx * step
        if (bestIdx in 1 until numSteps - 1) {
            val s0 = scores[bestIdx - 1]
            val s1 = scores[bestIdx]
            val s2 = scores[bestIdx + 1]
            val denom = (s0 - 2.0f * s1 + s2)
            if (abs(denom) > 1e-6f) {
                val delta = 0.5f * (s0 - s2) / denom
                refinedBpm = (refinedBpm + delta.coerceIn(-0.5f, 0.5f) * step).coerceIn(minBpm, maxBpm)
            }
        }

        val onsetRateHz = estimatePeakRateHz(combinedFlux, fps)
        if (refinedBpm < 84.0f && refinedBpm * 2.0f <= maxBpm) {
            val doubleIdx = ((refinedBpm * 2.0f - minBpm) / step).roundToInt().coerceIn(0, numSteps - 1)
            if (onsetRateHz >= 2.25f || scores[doubleIdx] >= scores[bestIdx] * 0.78f) {
                refinedBpm *= 2.0f
            }
        } else if (refinedBpm > 158.0f && refinedBpm * 0.5f >= minBpm) {
            val halfIdx = ((refinedBpm * 0.5f - minBpm) / step).roundToInt().coerceIn(0, numSteps - 1)
            if (onsetRateHz < 3.4f && scores[halfIdx] >= scores[bestIdx] * 0.80f) {
                refinedBpm *= 0.5f
            }
        }
        return ((refinedBpm * 10.0f).roundToInt() / 10.0f).coerceIn(minBpm, maxBpm)
    }

    private fun lagCorrelation(env: FloatArray, lagFrames: Float): Float {
        val l0 = lagFrames.toInt()
        if (l0 < 2 || l0 + 1 >= env.size) return 0.0f
        val frac = lagFrames - l0.toFloat()
        var sum = 0.0f
        var count = 0
        val limit = env.size - l0 - 1
        var i = 0
        while (i < limit) {
            val interp = env[i + l0] * (1.0f - frac) + env[i + l0 + 1] * frac
            sum += env[i] * interp
            count++
            i++
        }
        return if (count > 0) sum / count.toFloat() else 0.0f
    }

    private fun estimatePeakRateHz(env: FloatArray, fps: Float): Float {
        if (env.size < 8 || fps <= 0f) return 2.0f
        val minGap = max(2, (fps * 0.14f).roundToInt())
        var peaks = 0
        var lastPeak = -minGap
        for (i in 1 until env.size - 1) {
            if (i - lastPeak >= minGap && env[i] > 0.22f && env[i] >= env[i - 1] && env[i] >= env[i + 1]) {
                peaks++
                lastPeak = i
            }
        }
        val durationSec = env.size.toFloat() / fps
        return if (durationSec > 0.1f) peaks.toFloat() / durationSec else 2.0f
    }

    fun extractBeatGridAndDownbeat(
        combinedFlux: FloatArray,
        lowBandFlux: FloatArray,
        fps: Float,
        bpm: Float,
        totalDurationMs: Long,
    ): Pair<Long, List<Long>> {
        val periodFrames = (60.0f * fps) / bpm.coerceIn(BeatGridResult.MIN_BPM, BeatGridResult.MAX_BPM)
        val searchSteps = max(16, periodFrames.roundToInt())
        var bestPhaseFrames = 0.0f
        var bestPhaseScore = -1.0f
        for (p in 0 until searchSteps) {
            val phase = (p.toFloat() / searchSteps.toFloat()) * periodFrames
            var score = 0.0f
            var pos = phase
            while (pos < combinedFlux.size - 1) {
                score += sampleLinear(combinedFlux, pos) + 0.5f * sampleLinear(lowBandFlux, pos)
                pos += periodFrames
            }
            if (score > bestPhaseScore) {
                bestPhaseScore = score
                bestPhaseFrames = phase
            }
        }

        var bestBarOffset = 0
        var bestBarScore = -1.0f
        for (barOffset in 0..3) {
            var score = 0.0f
            var k = 0
            while (true) {
                val frame = bestPhaseFrames + k * periodFrames
                if (frame >= lowBandFlux.size - 1) break
                val kick = sampleLinear(lowBandFlux, frame)
                val full = sampleLinear(combinedFlux, frame)
                val weight = when ((k - barOffset).mod(4)) {
                    0 -> 2.1f
                    2 -> 1.15f
                    else -> 0.75f
                }
                score += weight * (1.4f * kick + 0.6f * full)
                k++
            }
            if (score > bestBarScore) {
                bestBarScore = score
                bestBarOffset = barOffset
            }
        }

        val beatPeriodMs = 60_000.0 / bpm.toDouble()
        val firstBeatMs = ((bestPhaseFrames / fps).toDouble() * 1000.0).roundToLong().coerceAtLeast(0L)
        val firstDownbeatMs = (firstBeatMs + (bestBarOffset * beatPeriodMs).roundToLong()).coerceAtLeast(0L)
        val totalBeats = ((totalDurationMs - firstBeatMs).toDouble() / beatPeriodMs).toInt().coerceIn(0, 4096)
        val beats = ArrayList<Long>(totalBeats + 1)
        for (b in 0..totalBeats) {
            val ts = (firstBeatMs + b * beatPeriodMs).roundToLong()
            if (ts <= totalDurationMs) beats += ts
        }
        return firstDownbeatMs to beats
    }

    private fun sampleLinear(arr: FloatArray, index: Float): Float {
        val i0 = index.toInt()
        if (i0 < 0 || i0 >= arr.size) return 0.0f
        if (i0 + 1 >= arr.size) return arr[i0]
        val f = index - i0.toFloat()
        return arr[i0] * (1.0f - f) + arr[i0 + 1] * f
    }

    // Krumhansl-Kessler major and minor pitch-class profiles (C..B)
    private val majorProfile = floatArrayOf(6.35f, 2.23f, 3.48f, 2.33f, 4.38f, 4.09f, 2.52f, 5.19f, 2.39f, 3.66f, 2.29f, 2.88f)
    private val minorProfile = floatArrayOf(6.33f, 2.68f, 3.52f, 5.38f, 2.60f, 3.53f, 2.54f, 4.75f, 3.98f, 2.69f, 3.34f, 3.17f)

    /** Lightweight 12-bin chroma Krumhansl-Kessler key detector mapping directly to Camelot `1A..12B`. */
    fun estimateCamelotKey(samples: FloatArray, sampleRate: Int, fallbackId: String): String {
        val nFft = 2048
        if (samples.size < nFft || sampleRate <= 0) return CamelotWheel.fallbackForTrack(fallbackId)
        val chroma = FloatArray(12)
        val re = FloatArray(nFft)
        val im = FloatArray(nFft)
        val win = FloatArray(nFft) { i ->
            (0.5 - 0.5 * cos(2.0 * PI * i.toDouble() / nFft.toDouble())).toFloat()
        }
        val hop = 2048
        val hzPerBin = sampleRate.toFloat() / nFft.toFloat()
        val kMin = max(2, (65.0f / hzPerBin).roundToInt())
        val kMax = min(nFft / 2 - 1, (2_100.0f / hzPerBin).roundToInt())
        if (kMax <= kMin) return CamelotWheel.fallbackForTrack(fallbackId)
        val invLn2 = (1.0 / ln(2.0)).toFloat()
        var pos = 0
        while (pos + nFft <= samples.size) {
            for (i in 0 until nFft) {
                re[i] = samples[pos + i] * win[i]
                im[i] = 0.0f
            }
            fftInPlace(re, im)
            for (k in kMin..kMax) {
                val mag = sqrt(re[k] * re[k] + im[k] * im[k])
                if (mag > 1e-6f) {
                    val hz = k * hzPerBin
                    val midi = (12.0f * ln(hz / 440.0f) * invLn2 + 69.0f).roundToInt()
                    val pc = ((midi % 12) + 12) % 12
                    chroma[pc] += mag
                }
            }
            pos += hop
        }
        var total = 0.0f
        for (v in chroma) total += v
        if (total <= 1e-5f) return CamelotWheel.fallbackForTrack(fallbackId)
        for (i in 0 until 12) chroma[i] /= total

        var bestScore = Float.NEGATIVE_INFINITY
        var bestPc = 0
        var bestMinor = true
        for (root in 0 until 12) {
            var majSum = 0.0f
            var minSum = 0.0f
            for (interval in 0 until 12) {
                val c = chroma[(root + interval) % 12]
                majSum += c * majorProfile[interval]
                minSum += c * minorProfile[interval]
            }
            if (majSum > bestScore) {
                bestScore = majSum
                bestPc = root
                bestMinor = false
            }
            if (minSum > bestScore) {
                bestScore = minSum
                bestPc = root
                bestMinor = true
            }
        }
        return CamelotWheel.fromPitchClass(bestPc, bestMinor)
    }

    fun fftInPlace(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len.toDouble()
            val wLenRe = cos(ang).toFloat()
            val wLenIm = sin(ang).toFloat()
            val half = len shr 1
            var i = 0
            while (i < n) {
                var wRe = 1.0f
                var wIm = 0.0f
                for (k in 0 until half) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val vRe = re[i + k + half] * wRe - im[i + k + half] * wIm
                    val vIm = re[i + k + half] * wIm + im[i + k + half] * wRe
                    re[i + k] = uRe + vRe
                    im[i + k] = uIm + vIm
                    re[i + k + half] = uRe - vRe
                    im[i + k + half] = uIm - vIm
                    val nextWRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nextWRe
                }
                i += len
            }
            len = len shl 1
        }
    }
}
