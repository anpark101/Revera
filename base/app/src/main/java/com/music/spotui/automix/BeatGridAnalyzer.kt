/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.automix

import com.music.spotui.data.entity.SongsModel
import com.music.spotui.data.preferences.PreloadModePref
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import java.util.LinkedHashMap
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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Compact cached on-device beat grid, BPM, Camelot harmonic key (`1A..12B`), downbeat phase,
 * and 64-bar normalized RMS transition waveforms computed strictly asynchronously from bounded
 * `10s` `11025 Hz` mono slices (`< 2 MB` peak RAM, zero external audio-analysis REST calls).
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
    val camelotKey: String = CamelotWheel.fallbackForTrack(trackId),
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
        val span = (windowEndMs - windowStartMs).toFloat()
        if (beatTimestampsMs.isNotEmpty()) {
            val out = ArrayList<BeatMarker>(32)
            for (i in beatTimestampsMs.indices) {
                val ts = beatTimestampsMs[i]
                if (ts < windowStartMs) continue
                if (ts > windowEndMs) break
                val norm = ((ts - windowStartMs).toFloat() / span).coerceIn(0.0f, 1.0f)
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
                    normalizedPosition = ((ts - windowStartMs).toFloat() / span).coerceIn(0.0f, 1.0f),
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

@OptIn(ExperimentalCoroutinesApi::class)
object BeatGridAnalyzer {

    /** Mobile-optimized 11025 Hz mono slice rate (`10s` = `110,250` floats = `441 KB`, `< 2 MB` peak RAM). */
    const val TARGET_ANALYSIS_SR = 11_025
    const val SLICE_SECONDS = 10
    private const val MAX_SLICE_SAMPLES = TARGET_ANALYSIS_SR * SLICE_SECONDS
    private const val MAX_LRU_ENTRIES = 128

    val analysisDispatcher = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + analysisDispatcher)
    @Volatile private var lazyJob: Job? = null

    fun cancelBackgroundQueue() {
        lazyJob?.cancel()
        lazyJob = null
        ringBuffers.clear()
    }

    private val lruCache: MutableMap<String, BeatGridResult> = Collections.synchronizedMap(
        object : LinkedHashMap<String, BeatGridResult>(MAX_LRU_ENTRIES, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, BeatGridResult>?): Boolean =
                size > MAX_LRU_ENTRIES
        },
    )
    private val ringBuffers = ConcurrentHashMap<String, PcmSliceCapture>()

    private val _analysisVersion = MutableStateFlow(0L)
    val analysisVersion: StateFlow<Long> = _analysisVersion.asStateFlow()

    /** Bounded `10s` `11025 Hz` mono capture freed immediately once `BeatGridResult` is computed. */
    private class PcmSliceCapture {
        val sliceMono = FloatArray(MAX_SLICE_SAMPLES)
        var writeCount = 0
        var lastDurationMs = 0L
        var analyzing = false
    }

    fun hasRealAnalysis(trackUriOrId: String): Boolean {
        val id = TrackTransitionConfig.normalizeTrackKey(trackUriOrId)
        if (id.isEmpty()) return false
        return lruCache[id]?.fromRealPcm == true
    }

    fun primeFromDisk(result: BeatGridResult) {
        val id = TrackTransitionConfig.normalizeTrackKey(result.trackId)
        if (id.isEmpty()) return
        lruCache[id] = result.copy(trackId = id)
        _analysisVersion.value = _analysisVersion.value + 1L
    }

    /** Fast non-blocking memory/cache lookup (never performs I/O or decoding on caller thread). */
    fun getOrEstimate(trackUriOrId: String, durationMs: Long = 180_000L): BeatGridResult {
        val id = TrackTransitionConfig.normalizeTrackKey(trackUriOrId)
        lruCache[id]?.let { existing ->
            if (existing.fromRealPcm || durationMs <= 0L || existing.durationMs == durationMs) {
                return existing
            }
        }
        val bridged = tryBridgeFromAutoMixCache(id, trackUriOrId, durationMs)
        if (bridged != null) {
            lruCache[id] = bridged
            return bridged
        }
        return buildFallbackPreview(id, durationMs.coerceAtLeast(30_000L))
    }

    /**
     * Lazily schedules bounded single-lane background metadata resolution (`limitedParallelism(1)`)
     * when `TransitionEditorSheet` opens or Mix Mode is enabled, with zero main/playback thread impact.
     */
    fun requestLazyAnalysis(songs: List<SongsModel>) {
        if (songs.isEmpty() || !PreloadModePref.current.allowsBackgroundAnalysis) return
        lazyJob?.cancel()
        lazyJob = scope.launch {
            var updated = false
            for (song in songs.take(24)) {
                if (!PreloadModePref.current.allowsBackgroundAnalysis) break
                val id = song.spotifyTrackId.ifEmpty { song.id.toString() }
                val norm = TrackTransitionConfig.normalizeTrackKey(id)
                if (norm.isEmpty() || lruCache[norm]?.fromRealPcm == true) continue
                val dur = song.durationMs.toLong().coerceAtLeast(30_000L)
                val bridged = tryBridgeFromAutoMixCache(norm, "spotify:track:$norm", dur)
                if (bridged != null) {
                    lruCache[norm] = bridged
                    PlaylistMixRepository.persistBeatGrid(bridged)
                    updated = true
                }
            }
            if (updated) {
                _analysisVersion.value = _analysisVersion.value + 1L
            }
        }
    }

    private fun tryBridgeFromAutoMixCache(
        id: String,
        rawUriOrId: String,
        durationMs: Long,
    ): BeatGridResult? {
        val spotifyUri = if (rawUriOrId.startsWith("spotify:track:")) rawUriOrId else "spotify:track:$id"
        val existingAutoMix = runCatching {
            android.net.Uri.parse(spotifyUri)?.let(AutoMix::analysis)
        }.getOrNull() ?: return null
        if (existingAutoMix.bpm <= 0.0) return null
        val clampedBpm = foldBpmIntoRange(existingAutoMix.bpm.toFloat())
        val beatsMs = existingAutoMix.beats.map { (it * 1000.0).roundToLong() }
        val downSec = existingAutoMix.headDown.takeIf { !it.isNaN() && it >= 0.0 }
            ?: existingAutoMix.barStarts.firstOrNull()
            ?: existingAutoMix.beats.firstOrNull()
            ?: 0.0
        val firstDownbeat = (downSec * 1000.0).roundToLong().coerceAtLeast(0L)
        val durMs = (existingAutoMix.duration * 1000.0).roundToLong().coerceAtLeast(durationMs)
        val camelot = CamelotWheel.fromAutoMixKeyIndex(existingAutoMix.key)
            ?: CamelotWheel.fallbackForTrack(id)
        val outroEnv = extractBarEnvelope64(existingAutoMix.barDb, fromEnd = true)
            ?: synthesizeMusicalEnvelope64(id, outro = true)
        val introEnv = extractBarEnvelope64(existingAutoMix.barDb, fromEnd = false)
            ?: synthesizeMusicalEnvelope64(id, outro = false)
        return BeatGridResult(
            trackId = id,
            bpm = clampedBpm,
            firstDownbeatMs = firstDownbeat,
            durationMs = durMs,
            beatTimestampsMs = beatsMs,
            outroWaveform64 = outroEnv,
            introWaveform64 = introEnv,
            fromRealPcm = true,
            camelotKey = camelot,
        )
    }

    private fun extractBarEnvelope64(barDb: FloatArray, fromEnd: Boolean): FloatArray? {
        if (barDb.size < 4) return null
        val windowBars = min(barDb.size, 16)
        val startIdx = if (fromEnd) (barDb.size - windowBars).coerceAtLeast(0) else 0
        var minDb = 0f
        var maxDb = -80f
        for (i in startIdx until startIdx + windowBars) {
            val v = barDb[i]
            if (v < minDb) minDb = v
            if (v > maxDb) maxDb = v
        }
        val span = (maxDb - minDb).coerceAtLeast(6.0f)
        return FloatArray(BeatGridResult.WAVEFORM_BARS) { b ->
            val pos = startIdx + (b.toFloat() / (BeatGridResult.WAVEFORM_BARS - 1).toFloat()) * (windowBars - 1)
            val i0 = pos.toInt().coerceIn(0, barDb.lastIndex)
            val i1 = (i0 + 1).coerceAtMost(barDb.lastIndex)
            val frac = pos - i0.toFloat()
            val db = barDb[i0] * (1f - frac) + barDb[i1] * frac
            val norm = ((db - minDb) / span).coerceIn(0.08f, 1.0f)
            val pulse = if (b % 4 == 0) 1.08f else 0.94f
            (norm * pulse).coerceIn(0.08f, 0.98f)
        }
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
        val detectedCamelot = BeatSpectralMath.estimateCamelotKey(monoSamples, sr, normId)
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
            camelotKey = detectedCamelot,
        )
        lruCache[normId] = result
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

    /**
     * Captures at most ONE `10s` `11025 Hz` mono slice (`441 KB`) strictly AFTER playback startup
     * has settled (`positionMs >= 5_000L`), dispatches analysis on `limitedParallelism(1)`, and
     * immediately frees the capture buffer from `ringBuffers` upon completion.
     */
    fun observePcmChunk(
        trackUriOrId: String,
        positionMs: Long,
        durationMs: Long,
        pcmBuffer: ByteBuffer,
        sampleRate: Int,
        channelCount: Int,
        pcmEncoding: Int,
    ) {
        if (!PreloadModePref.current.allowsBackgroundAnalysis) return
        if (positionMs < 5_000L || sampleRate <= 0 || channelCount <= 0 || !pcmBuffer.hasRemaining()) return
        val id = TrackTransitionConfig.normalizeTrackKey(trackUriOrId)
        if (id.isEmpty() || lruCache[id]?.fromRealPcm == true) return
        val cap = ringBuffers.getOrPut(id) { PcmSliceCapture() }
        if (cap.analyzing) return
        val decimateStep = max(1, (sampleRate.toFloat() / TARGET_ANALYSIS_SR.toFloat()).roundToInt())
        val bytesPerSample = if (pcmEncoding == 4) 4 else if (pcmEncoding == 2) 2 else return
        val bytesPerFrame = bytesPerSample * channelCount
        val totalFrames = pcmBuffer.remaining() / bytesPerFrame
        if (totalFrames <= 0) return

        var readySnapshot: FloatArray? = null
        var analysisSr = TARGET_ANALYSIS_SR
        var effectiveDur = durationMs
        val basePos = pcmBuffer.position()
        pcmBuffer.order(ByteOrder.LITTLE_ENDIAN)
        synchronized(cap) {
            if (cap.analyzing) return
            if (durationMs > 0L) cap.lastDurationMs = durationMs
            var frame = 0
            while (frame < totalFrames && cap.writeCount < cap.sliceMono.size) {
                val byteOffset = basePos + frame * bytesPerFrame
                var sum = 0.0f
                if (pcmEncoding == 4) {
                    for (c in 0 until channelCount) {
                        sum += pcmBuffer.getFloat(byteOffset + c * 4)
                    }
                } else {
                    for (c in 0 until channelCount) {
                        sum += pcmBuffer.getShort(byteOffset + c * 2).toFloat() * (1.0f / 32768.0f)
                    }
                }
                cap.sliceMono[cap.writeCount++] = (sum / channelCount.toFloat()).coerceIn(-1.0f, 1.0f)
                frame += decimateStep
            }
            if (cap.writeCount >= cap.sliceMono.size) {
                cap.analyzing = true
                analysisSr = (sampleRate / decimateStep).coerceAtLeast(8_000)
                effectiveDur = cap.lastDurationMs.coerceAtLeast(positionMs + 10_000L)
                readySnapshot = cap.sliceMono.copyOf(cap.writeCount)
            }
        }
        val snap = readySnapshot ?: return
        // Free the capture buffer immediately so peak RAM stays well below 2 MB
        ringBuffers.remove(id)
        scope.launch {
            analyzePcmMono(id, snap, analysisSr, effectiveDur, snap, snap)
        }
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
            camelotKey = CamelotWheel.fallbackForTrack(trackId),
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
