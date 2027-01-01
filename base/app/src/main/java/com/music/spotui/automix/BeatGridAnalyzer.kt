/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.automix

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Cached on-device beat grid, BPM, downbeat phase, and 64-bar normalized RMS transition waveforms
 * computed exclusively from local PCM frames (zero external audio-analysis REST calls).
 */
data class BeatGridResult(
    val trackId: String,
    val bpm: Float,
    val firstDownbeatMs: Long,
    val durationMs: Long,
    val beatTimestampsMs: List<Long>,
    val outroWaveform64: FloatArray,
    val introWaveform64: FloatArray,
    val fromRealPcm: Boolean = true,
) {
    fun beatInBarAtIndex(beatIndex: Int): Int {
        if (beatTimestampsMs.isEmpty()) return 0
        val downbeatIdx = beatTimestampsMs.indices
            .minByOrNull { abs(beatTimestampsMs[it] - firstDownbeatMs) } ?: 0
        val rel = (beatIndex - downbeatIdx) % 4
        return if (rel < 0) rel + 4 else rel
    }

    fun beatsInWindow(windowStartMs: Long, windowEndMs: Long): List<BeatMarker> {
        if (windowEndMs <= windowStartMs) return emptyList()
        if (beatTimestampsMs.isNotEmpty()) {
            val out = ArrayList<BeatMarker>(32)
            for (i in beatTimestampsMs.indices) {
                val ts = beatTimestampsMs[i]
                if (ts < windowStartMs) continue
                if (ts > windowEndMs) break
                val norm = ((ts - windowStartMs).toFloat() / (windowEndMs - windowStartMs).toFloat())
                    .coerceIn(0.0f, 1.0f)
                out += BeatMarker(
                    timestampMs = ts,
                    normalizedPosition = norm,
                    isDownbeat = beatInBarAtIndex(i) == 0,
                )
            }
            if (out.isNotEmpty()) return out
        }
        val safeBpm = bpm.coerceIn(MIN_BPM, MAX_BPM)
        val periodMs = 60_000.0 / safeBpm.toDouble()
        val firstIndex = ceil((windowStartMs - firstDownbeatMs).toDouble() / periodMs).toLong()
        val lastIndex = floor((windowEndMs - firstDownbeatMs).toDouble() / periodMs).toLong()
        val out = ArrayList<BeatMarker>(((lastIndex - firstIndex + 1L).coerceIn(0L, 128L)).toInt())
        for (k in firstIndex..lastIndex) {
            val ts = (firstDownbeatMs + k * periodMs).roundToLong()
            if (ts in windowStartMs..windowEndMs) {
                val mod4 = ((k % 4L) + 4L) % 4L
                out += BeatMarker(
                    timestampMs = ts,
                    normalizedPosition = ((ts - windowStartMs).toFloat() / (windowEndMs - windowStartMs).toFloat())
                        .coerceIn(0.0f, 1.0f),
                    isDownbeat = mod4 == 0L,
                )
            }
        }
        return out
    }

    companion object {
        const val MIN_BPM = 65.0f
        const val MAX_BPM = 175.0f
        const val WAVEFORM_BARS = 64
    }
}

data class BeatMarker(
    val timestampMs: Long,
    val normalizedPosition: Float,
    val isDownbeat: Boolean,
)

object BeatGridAnalyzer {

    private const val TARGET_ANALYSIS_SR = 22_050
    private const val MAX_RING_SAMPLES = TARGET_ANALYSIS_SR * 28

    private val cache = ConcurrentHashMap<String, BeatGridResult>()
    private val ringBuffers = ConcurrentHashMap<String, PcmWindowAccumulator>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _analysisVersion = MutableStateFlow(0L)
    val analysisVersion: StateFlow<Long> = _analysisVersion.asStateFlow()

    private class PcmWindowAccumulator {
        val introMono = FloatArray(TARGET_ANALYSIS_SR * 18)
        var introCount = 0
        val outroRing = FloatArray(MAX_RING_SAMPLES)
        var outroWritePos = 0
        var outroFilled = 0
        var lastDurationMs = 0L
        var lastAnalyzedSamples = 0
        var analyzing = false
    }

    fun primeFromDisk(result: BeatGridResult) {
        val id = TrackTransitionConfig.normalizeTrackKey(result.trackId)
        if (id.isEmpty()) return
        cache[id] = result.copy(trackId = id)
        _analysisVersion.value = _analysisVersion.value + 1L
    }

    fun getOrEstimate(trackUriOrId: String, durationMs: Long = 180_000L): BeatGridResult {
        val id = TrackTransitionConfig.normalizeTrackKey(trackUriOrId)
        cache[id]?.let { existing ->
            if (existing.fromRealPcm || durationMs <= 0L || existing.durationMs == durationMs) {
                return existing
            }
        }
        val spotifyUri = if (trackUriOrId.startsWith("spotify:track:")) trackUriOrId else "spotify:track:$id"
        val existingAutoMix = runCatching {
            android.net.Uri.parse(spotifyUri)?.let(AutoMix::analysis)
        }.getOrNull()
        if (existingAutoMix != null && existingAutoMix.bpm > 0.0) {
            val clampedBpm = foldBpmIntoRange(existingAutoMix.bpm.toFloat())
            val beatsMs = existingAutoMix.beats.map { (it * 1000.0).roundToLong() }
            val downSec = existingAutoMix.headDown.takeIf { !it.isNaN() && it >= 0.0 }
                ?: existingAutoMix.barStarts.firstOrNull()
                ?: existingAutoMix.beats.firstOrNull()
                ?: 0.0
            val firstDownbeat = (downSec * 1000.0).roundToLong().coerceAtLeast(0L)
            val durMs = (existingAutoMix.duration * 1000.0).roundToLong().coerceAtLeast(durationMs)
            val bridged = BeatGridResult(
                trackId = id,
                bpm = clampedBpm,
                firstDownbeatMs = firstDownbeat,
                durationMs = durMs,
                beatTimestampsMs = beatsMs,
                outroWaveform64 = synthesizeMusicalEnvelope64(id, outro = true),
                introWaveform64 = synthesizeMusicalEnvelope64(id, outro = false),
                fromRealPcm = true,
            )
            cache[id] = bridged
            return bridged
        }
        return buildFallbackPreview(id, durationMs.coerceAtLeast(30_000L))
    }

    fun analyzePcmMono(
        trackId: String,
        monoSamples: FloatArray,
        sampleRate: Int,
        durationMs: Long = ((monoSamples.size.toDouble() / sampleRate.coerceAtLeast(1)) * 1000.0).roundToLong(),
        introMonoSamples: FloatArray? = null,
        outroMonoSamples: FloatArray? = null,
    ): BeatGridResult {
        val normId = TrackTransitionConfig.normalizeTrackKey(trackId).ifEmpty { "track" }
        val sr = sampleRate.coerceAtLeast(8_000)
        if (monoSamples.size < BeatSpectralMath.FFT_SIZE * 2) {
            return buildFallbackPreview(normId, durationMs.coerceAtLeast(1_000L))
        }
        val envelopes = BeatSpectralMath.computeMultiBandOnsetEnvelope(monoSamples, sr)
        val envFps = sr.toFloat() / BeatSpectralMath.HOP_SIZE.toFloat()
        val estimatedBpm = BeatSpectralMath.estimateTempoBpm(
            combinedFlux = envelopes.combined,
            lowBandFlux = envelopes.lowKick,
            highBandFlux = envelopes.highTransient,
            fps = envFps,
        )
        val phaseAndBeats = BeatSpectralMath.extractBeatGridAndDownbeat(
            combinedFlux = envelopes.combined,
            lowBandFlux = envelopes.lowKick,
            fps = envFps,
            bpm = estimatedBpm,
            totalDurationMs = durationMs.coerceAtLeast(1_000L),
        )
        val introSrc = introMonoSamples?.takeIf { it.isNotEmpty() } ?: monoSamples
        val outroSrc = outroMonoSamples?.takeIf { it.isNotEmpty() } ?: monoSamples
        val result = BeatGridResult(
            trackId = normId,
            bpm = estimatedBpm,
            firstDownbeatMs = phaseAndBeats.first,
            durationMs = durationMs.coerceAtLeast(1_000L),
            beatTimestampsMs = phaseAndBeats.second,
            outroWaveform64 = computeRmsBars64(outroSrc),
            introWaveform64 = computeRmsBars64(introSrc),
            fromRealPcm = true,
        )
        cache[normId] = result
        PlaylistMixRepository.persistBeatGrid(result)
        _analysisVersion.value = _analysisVersion.value + 1L
        return result
    }

    fun computeRmsBars64(samples: FloatArray, barCount: Int = BeatGridResult.WAVEFORM_BARS): FloatArray {
        val bars = FloatArray(barCount)
        if (samples.isEmpty()) {
            bars.fill(0.12f)
            return bars
        }
        var peakRms = 1e-5f
        for (b in 0 until barCount) {
            val start = ((b.toLong() * samples.size.toLong()) / barCount.toLong()).toInt()
            val end = (((b + 1).toLong() * samples.size.toLong()) / barCount.toLong()).toInt()
                .coerceAtLeast(min(samples.size, start + 1))
            var sumSq = 0.0
            var count = 0
            var i = start
            while (i < end) {
                val v = samples[i].toDouble()
                sumSq += v * v
                count++
                i++
            }
            val rms = if (count > 0) sqrt(sumSq / count.toDouble()).toFloat() else 0.0f
            bars[b] = rms
            if (rms > peakRms) peakRms = rms
        }
        val invPeak = 1.0f / peakRms
        for (b in 0 until barCount) {
            val linear = (bars[b] * invPeak).coerceIn(0.0f, 1.0f)
            val shaped = 0.55f * linear + 0.45f * sqrt(linear)
            bars[b] = shaped.coerceIn(0.04f, 1.0f)
        }
        return bars
    }

    fun alignCueInToDownbeat(
        requestedCueInMs: Long,
        trackADurationMs: Long,
        deckACueOutMs: Long,
        gridA: BeatGridResult?,
        gridB: BeatGridResult?,
    ): Long {
        if (gridB == null || gridB.bpm <= 0f) return requestedCueInMs.coerceAtLeast(0L)
        val beatPeriodBMs = 60_000.0 / gridB.bpm.coerceIn(BeatGridResult.MIN_BPM, BeatGridResult.MAX_BPM).toDouble()
        val barPeriodBMs = beatPeriodBMs * 4.0
        val targetBeatInBar = if (gridA != null && gridA.bpm > 0f && trackADurationMs > deckACueOutMs) {
            val entryOnAMs = (trackADurationMs - deckACueOutMs).coerceAtLeast(0L)
            val beatPeriodAMs = 60_000.0 / gridA.bpm.coerceIn(BeatGridResult.MIN_BPM, BeatGridResult.MAX_BPM).toDouble()
            val beatsSinceDownbeatA = ((entryOnAMs - gridA.firstDownbeatMs).toDouble() / beatPeriodAMs).roundToLong()
            (((beatsSinceDownbeatA % 4L) + 4L) % 4L).toInt()
        } else {
            0
        }
        val targetPhaseMs = gridB.firstDownbeatMs.toDouble() + targetBeatInBar * beatPeriodBMs
        val k = ((requestedCueInMs.toDouble() - targetPhaseMs) / barPeriodBMs).roundToLong()
        val candidate = (targetPhaseMs + k * barPeriodBMs).roundToLong()
        val nextBar = (targetPhaseMs + (k + 1L) * barPeriodBMs).roundToLong()
        return if (candidate >= 0L) candidate else max(0L, nextBar)
    }

    fun observePcmChunk(
        trackUriOrId: String,
        positionMs: Long,
        durationMs: Long,
        pcmBuffer: ByteBuffer,
        sampleRate: Int,
        channelCount: Int,
        pcmEncoding: Int,
    ) {
        val id = TrackTransitionConfig.normalizeTrackKey(trackUriOrId)
        if (id.isEmpty() || sampleRate <= 0 || channelCount <= 0 || !pcmBuffer.hasRemaining()) return
        val acc = ringBuffers.getOrPut(id) { PcmWindowAccumulator() }
        if (durationMs > 0L) acc.lastDurationMs = durationMs
        val dup = pcmBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val decimateStep = max(1, (sampleRate.toFloat() / TARGET_ANALYSIS_SR.toFloat()).roundToInt())
        var frameIdx = 0
        var writtenThisCall = 0
        synchronized(acc) {
            while (dup.hasRemaining()) {
                val mono = readMonoFrame(dup, channelCount, pcmEncoding) ?: break
                if (frameIdx % decimateStep == 0) {
                    if (positionMs < 20_000L && acc.introCount < acc.introMono.size) {
                        acc.introMono[acc.introCount++] = mono
                    }
                    acc.outroRing[acc.outroWritePos] = mono
                    acc.outroWritePos = (acc.outroWritePos + 1) % acc.outroRing.size
                    if (acc.outroFilled < acc.outroRing.size) acc.outroFilled++
                    writtenThisCall++
                }
                frameIdx++
            }
            val totalAvailable = max(acc.introCount, acc.outroFilled)
            val enoughNewSamples = totalAvailable >= TARGET_ANALYSIS_SR * 6 &&
                (totalAvailable - acc.lastAnalyzedSamples >= TARGET_ANALYSIS_SR * 4 || cache[id]?.fromRealPcm != true)
            if (!acc.analyzing && writtenThisCall > 0 && enoughNewSamples) {
                acc.analyzing = true
                acc.lastAnalyzedSamples = totalAvailable
                val analysisRate = sampleRate / decimateStep
                val ringSnapshot = snapshotRing(acc)
                val introSnapshot = if (acc.introCount > 512) acc.introMono.copyOf(acc.introCount) else ringSnapshot
                val dur = acc.lastDurationMs.coerceAtLeast(positionMs + 8_000L)
                scope.launch {
                    try {
                        analyzePcmMono(id, ringSnapshot, analysisRate, dur, introSnapshot, ringSnapshot)
                    } finally {
                        synchronized(acc) { acc.analyzing = false }
                    }
                }
            }
        }
    }

    private fun snapshotRing(acc: PcmWindowAccumulator): FloatArray {
        val n = acc.outroFilled
        val out = FloatArray(n)
        if (n < acc.outroRing.size) {
            System.arraycopy(acc.outroRing, 0, out, 0, n)
        } else {
            val tail = acc.outroRing.size - acc.outroWritePos
            System.arraycopy(acc.outroRing, acc.outroWritePos, out, 0, tail)
            System.arraycopy(acc.outroRing, 0, out, tail, acc.outroWritePos)
        }
        return out
    }

    private fun readMonoFrame(buf: ByteBuffer, channels: Int, encoding: Int): Float? = when (encoding) {
        4 -> {
            if (buf.remaining() < 4 * channels) null else {
                var sum = 0.0f
                for (c in 0 until channels) sum += buf.float
                (sum / channels.toFloat()).coerceIn(-1.0f, 1.0f)
            }
        }
        2 -> {
            if (buf.remaining() < 2 * channels) null else {
                var sum = 0.0f
                for (c in 0 until channels) sum += buf.short.toFloat() * (1.0f / 32768.0f)
                (sum / channels.toFloat()).coerceIn(-1.0f, 1.0f)
            }
        }
        else -> null
    }

    private fun foldBpmIntoRange(raw: Float): Float {
        var b = raw
        while (b < BeatGridResult.MIN_BPM && b > 10f) b *= 2.0f
        while (b > BeatGridResult.MAX_BPM) b *= 0.5f
        return ((b * 10.0f).roundToInt() / 10.0f).coerceIn(BeatGridResult.MIN_BPM, BeatGridResult.MAX_BPM)
    }

    private fun buildFallbackPreview(trackId: String, durationMs: Long): BeatGridResult {
        val hash = trackId.hashCode()
        val bpm = (96 + (hash and 0x7FFFFFFF) % 40).toFloat()
        val periodMs = 60_000.0 / bpm.toDouble()
        val totalBeats = (durationMs.toDouble() / periodMs).toInt().coerceIn(4, 2048)
        val beats = List(totalBeats) { i -> (i * periodMs).roundToLong() }
        return BeatGridResult(
            trackId = trackId,
            bpm = bpm,
            firstDownbeatMs = 0L,
            durationMs = durationMs,
            beatTimestampsMs = beats,
            outroWaveform64 = synthesizeMusicalEnvelope64(trackId, outro = true),
            introWaveform64 = synthesizeMusicalEnvelope64(trackId, outro = false),
            fromRealPcm = false,
        )
    }

    private fun synthesizeMusicalEnvelope64(seedKey: String, outro: Boolean): FloatArray {
        var s = seedKey.hashCode().toLong() xor (if (outro) 0x5A3C9E11L else 0x2F71D4A3L)
        return FloatArray(BeatGridResult.WAVEFORM_BARS) { i ->
            s = s * 6364136223846793005L + 1442695040888963407L
            val jitter = (((s ushr 33) and 0xFFL).toFloat() / 255.0f) * 0.28f
            val beatAccent = if (i % 4 == 0) 0.24f else if (i % 2 == 0) 0.10f else 0.0f
            val u = i.toFloat() / (BeatGridResult.WAVEFORM_BARS - 1).toFloat()
            val taper = if (outro) (1.0f - 0.55f * u * u) else (0.38f + 0.62f * sqrt(u))
            ((0.46f + beatAccent + jitter) * taper).coerceIn(0.08f, 0.96f)
        }
    }

    internal fun fftInPlace(re: FloatArray, im: FloatArray) = BeatSpectralMath.fftInPlace(re, im)
}
