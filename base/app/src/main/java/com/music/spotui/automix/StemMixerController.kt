/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.automix

import android.media.audiofx.DynamicsProcessing
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Mobile-optimized, zero-allocation DJ 3-Band EQ, Bass-Swap, Resonant LP/HP Filter, and Lazy 4-Stem
 * `AudioProcessor` (`< 0.5%` CPU in 3-band EQ mode, lazy STFT/ONNX stem engagement only when stems diverge).
 */
@OptIn(UnstableApi::class)
class StemMixerController(
    val deckName: String = "Deck",
    private val bypassPipelineWhenIdle: Boolean = false,
) : BaseAudioProcessor() {

    @Volatile
    private var pipelineActive: Boolean = false

    @Volatile
    private var refreshPending: Boolean = false

    @Volatile
    var trackUri: String = ""

    @Volatile
    var trackDurationMs: Long = 0L

    @Volatile
    var trackPositionAnchorMs: Long = 0L

    @Volatile
    private var activeMixing: Boolean = false

    @Volatile
    private var targetVolume: Float = 1.0f

    @Volatile
    private var targetFilter: Float = 0.5f

    @Volatile
    private var targetLowEq: Float = 1.0f

    @Volatile
    private var targetMidEq: Float = 1.0f

    @Volatile
    private var targetHighEq: Float = 1.0f

    @Volatile
    private var targetBassStem: Float = 1.0f

    @Volatile
    private var targetVocalsStem: Float = 1.0f

    @Volatile
    private var targetDrumsStem: Float = 1.0f

    @Volatile
    private var targetMelodyStem: Float = 1.0f

    private var curVolume: Float = 1.0f
    private var curFilter: Float = 0.5f
    private var curLowEq: Float = 1.0f
    private var curMidEq: Float = 1.0f
    private var curHighEq: Float = 1.0f
    private var curBassStem: Float = 1.0f
    private var curVocalsStem: Float = 1.0f
    private var curDrumsStem: Float = 1.0f
    private var curMelodyStem: Float = 1.0f

    // 20ms de-zippering (`tau = 6.7ms` -> 95% settled in 20ms) for < 20ms click-free Mute/Solo/Curve response
    private var dezipperCoeff: Float = 0.003f
    private var processedFramesSinceAnchor: Long = 0L

    @Volatile
    private var stemEngine: StemSeparationEngine? = null
    private var hardwareLimiter: DynamicsProcessing? = null

    // Pre-allocated 4th-order Linkwitz-Riley 3-band crossover biquads (< 180Hz Low, 180-4500Hz Mid, > 4500Hz High)
    private val lrLow1L = LinkwitzBiquad()
    private val lrLow2L = LinkwitzBiquad()
    private val lrLow1R = LinkwitzBiquad()
    private val lrLow2R = LinkwitzBiquad()
    private val lrHigh1L = LinkwitzBiquad()
    private val lrHigh2L = LinkwitzBiquad()
    private val lrHigh1R = LinkwitzBiquad()
    private val lrHigh2R = LinkwitzBiquad()

    private val svfLeft = CytomicSvf()
    private val svfRight = CytomicSvf()
    private val scratchStereo = FloatArray(2)

    fun bindTrack(uri: String, startPositionMs: Long, durationMs: Long) {
        trackUri = uri
        trackPositionAnchorMs = startPositionMs.coerceAtLeast(0L)
        trackDurationMs = durationMs.coerceAtLeast(0L)
        processedFramesSinceAnchor = 0L
    }

    fun updateAnchorPosition(positionMs: Long, durationMs: Long = trackDurationMs) {
        trackPositionAnchorMs = positionMs.coerceAtLeast(0L)
        if (durationMs > 0L) trackDurationMs = durationMs
        processedFramesSinceAnchor = 0L
    }

    /** Optional Android API 28+ hardware DynamicsProcessing headroom stage on the AudioTrack session. */
    fun attachHardwareSession(audioSessionId: Int) {
        if (audioSessionId <= 0 || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        if (hardwareLimiter != null) return
        hardwareLimiter = runCatching {
            val cfg = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                2,
                false,
                0,
                false,
                0,
                false,
                0,
                true,
            ).build()
            DynamicsProcessing(0, audioSessionId, cfg).apply { enabled = true }
        }.getOrNull()
    }

    /** Releases heavy STFT stem buffers & hardware session effects once a transition finishes. */
    fun releaseResources() {
        stemEngine = null
        runCatching { hardwareLimiter?.release() }
        hardwareLimiter = null
    }

    /** Applies evaluated `TransitionCurveFrame` targets for either Deck A (`isDeckA = true`) or Deck B. */
    fun applyFrame(frame: TransitionCurveFrame, isDeckA: Boolean) {
        activeMixing = true
        if (isDeckA) {
            targetVolume = frame.deckAVolume.coerceIn(0.0f, 1.25f)
            targetFilter = frame.deckAFilter.coerceIn(0.0f, 1.0f)
            targetLowEq = frame.deckABass.coerceIn(0.0f, 1.25f)
            targetMidEq = frame.deckAMidHigh.coerceIn(0.0f, 1.25f)
            targetHighEq = frame.deckAHigh.coerceIn(0.0f, 1.25f)
            targetBassStem = (frame.deckAStems[StemType.BASS] ?: frame.deckABass).coerceIn(0.0f, 1.25f)
            targetVocalsStem = (frame.deckAStems[StemType.VOCALS] ?: frame.deckAMidHigh).coerceIn(0.0f, 1.25f)
            targetDrumsStem = (frame.deckAStems[StemType.DRUMS] ?: frame.deckAHigh).coerceIn(0.0f, 1.25f)
            targetMelodyStem = (frame.deckAStems[StemType.MELODY] ?: frame.deckAMidHigh).coerceIn(0.0f, 1.25f)
        } else {
            targetVolume = frame.deckBVolume.coerceIn(0.0f, 1.25f)
            targetFilter = frame.deckBFilter.coerceIn(0.0f, 1.0f)
            targetLowEq = frame.deckBBass.coerceIn(0.0f, 1.25f)
            targetMidEq = frame.deckBMidHigh.coerceIn(0.0f, 1.25f)
            targetHighEq = frame.deckBHigh.coerceIn(0.0f, 1.25f)
            targetBassStem = (frame.deckBStems[StemType.BASS] ?: frame.deckBBass).coerceIn(0.0f, 1.25f)
            targetVocalsStem = (frame.deckBStems[StemType.VOCALS] ?: frame.deckBMidHigh).coerceIn(0.0f, 1.25f)
            targetDrumsStem = (frame.deckBStems[StemType.DRUMS] ?: frame.deckBHigh).coerceIn(0.0f, 1.25f)
            targetMelodyStem = (frame.deckBStems[StemType.MELODY] ?: frame.deckBMidHigh).coerceIn(0.0f, 1.25f)
        }
    }

    /** Resets all stem, EQ, filter, and volume targets to transparent bypass (`1.0f` / `0.5f`). */
    fun resetToUnity(snapImmediately: Boolean = false) {
        activeMixing = false
        targetVolume = 1.0f
        targetFilter = 0.5f
        targetLowEq = 1.0f
        targetMidEq = 1.0f
        targetHighEq = 1.0f
        targetBassStem = 1.0f
        targetVocalsStem = 1.0f
        targetDrumsStem = 1.0f
        targetMelodyStem = 1.0f
        if (snapImmediately) {
            curVolume = 1.0f
            curFilter = 0.5f
            curLowEq = 1.0f
            curMidEq = 1.0f
            curHighEq = 1.0f
            curBassStem = 1.0f
            curVocalsStem = 1.0f
            curDrumsStem = 1.0f
            curMelodyStem = 1.0f
            resetFilters()
        }
    }

    fun snapMutedForPreroll() {
        activeMixing = true
        targetVolume = 0.0f
        curVolume = 0.0f
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        val ch = inputAudioFormat.channelCount
        if ((enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) || (ch != 1 && ch != 2)) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        val sr = inputAudioFormat.sampleRate.coerceAtLeast(8_000)
        // 20ms de-zippering (`tau = 6.7ms` -> 95% settled in 20ms)
        dezipperCoeff = (1.0 - exp(-1.0 / (0.0067 * sr.toDouble()))).toFloat().coerceIn(0.0002f, 0.08f)
        configureCrossoverBiquads(sr)
        stemEngine?.let { existing ->
            if (existing.sampleRate != sr) existing.configureSampleRate(sr)
        }
        return inputAudioFormat
    }

    private fun configureCrossoverBiquads(sr: Int) {
        lrLow1L.configureButterworth(180.0f, sr, highPass = false)
        lrLow2L.configureButterworth(180.0f, sr, highPass = false)
        lrLow1R.configureButterworth(180.0f, sr, highPass = false)
        lrLow2R.configureButterworth(180.0f, sr, highPass = false)
        val hpCutoff = min(4_500.0f, sr * 0.40f)
        lrHigh1L.configureButterworth(hpCutoff, sr, highPass = true)
        lrHigh2L.configureButterworth(hpCutoff, sr, highPass = true)
        lrHigh1R.configureButterworth(hpCutoff, sr, highPass = true)
        lrHigh2R.configureButterworth(hpCutoff, sr, highPass = true)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val sr = inputAudioFormat.sampleRate
        val ch = inputAudioFormat.channelCount
        val enc = inputAudioFormat.encoding
        val bytesPerSample = if (enc == C.ENCODING_PCM_FLOAT) 4 else 2
        val bytesPerFrame = bytesPerSample * ch
        val frameCount = inputBuffer.remaining() / bytesPerFrame
        val approxPosMs = trackPositionAnchorMs + (processedFramesSinceAnchor * 1_000L) / max(1, sr)
        processedFramesSinceAnchor += frameCount.toLong()

        // Strictly zero startup overhead: capture 10s 11025Hz slice ONLY after 5s of settled playback when Mix is on
        val uri = trackUri
        if (uri.isNotEmpty() && approxPosMs >= 5_000L && PlaylistMixRepository.isMixActiveNow()) {
            BeatGridAnalyzer.observePcmChunk(
                trackUriOrId = uri,
                positionMs = approxPosMs,
                durationMs = trackDurationMs,
                pcmBuffer = inputBuffer,
                sampleRate = sr,
                channelCount = ch,
                pcmEncoding = enc,
            )
        }

        // Fast O(1) zero-allocation pass-through when completely at unity outside transitions
        if (!activeMixing && isSettledAtUnity()) {
            val out = replaceOutputBuffer(inputBuffer.remaining())
            out.put(inputBuffer)
            out.flip()
            return
        }

        val needsFullStems = requiresStemIsolation()
        val engine = if (needsFullStems) {
            stemEngine ?: StemSeparationEngine(sr).also { stemEngine = it }
        } else {
            null
        }
        val prebuffered = if (needsFullStems && uri.isNotEmpty()) {
            StemSeparationEngine.getPrebufferedWindow(uri, "outro")
                ?: StemSeparationEngine.getPrebufferedWindow(uri, "intro")
        } else {
            null
        }

        val out = replaceOutputBuffer(frameCount * bytesPerFrame).order(ByteOrder.LITTLE_ENDIAN)
        inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        val c = dezipperCoeff

        for (f in 0 until frameCount) {
            val inL: Float
            val inR: Float
            if (enc == C.ENCODING_PCM_FLOAT) {
                inL = inputBuffer.float
                inR = if (ch == 2) inputBuffer.float else inL
            } else {
                inL = inputBuffer.short.toFloat() * (1.0f / 32768.0f)
                inR = if (ch == 2) inputBuffer.short.toFloat() * (1.0f / 32768.0f) else inL
            }

            curVolume += (targetVolume - curVolume) * c
            curFilter += (targetFilter - curFilter) * c
            curLowEq += (targetLowEq - curLowEq) * c
            curMidEq += (targetMidEq - curMidEq) * c
            curHighEq += (targetHighEq - curHighEq) * c
            curBassStem += (targetBassStem - curBassStem) * c
            curVocalsStem += (targetVocalsStem - curVocalsStem) * c
            curDrumsStem += (targetDrumsStem - curDrumsStem) * c
            curMelodyStem += (targetMelodyStem - curMelodyStem) * c

            var procL: Float
            var procR: Float
            if (engine != null) {
                val winFrameIdx = if (prebuffered != null) {
                    val frameMs = approxPosMs + (f * 1_000L) / max(1, sr)
                    (((frameMs - prebuffered.startMs) * prebuffered.sampleRate) / 1_000L).toInt()
                } else {
                    -1
                }
                engine.processStereoSample(
                    inL = inL,
                    inR = inR,
                    gBass = curBassStem,
                    gVocals = curVocalsStem,
                    gDrums = curDrumsStem,
                    gMelody = curMelodyStem,
                    outStereo = scratchStereo,
                    prebufferedWindow = prebuffered,
                    windowSampleIndex = winFrameIdx,
                )
                procL = scratchStereo[0]
                procR = scratchStereo[1]
            } else if (isBandsUnity()) {
                procL = inL
                procR = inR
            } else {
                // Lightweight (<0.4% CPU) 4th-order Linkwitz-Riley 3-band DJ Isolator (Low <180Hz, Mid, High >4.5kHz)
                val lowL = lrLow2L.process(lrLow1L.process(inL))
                val highL = lrHigh2L.process(lrHigh1L.process(inL))
                val midL = inL - lowL - highL
                procL = lowL * curBassStem + midL * curVocalsStem + highL * curDrumsStem

                if (ch == 2) {
                    val lowR = lrLow2R.process(lrLow1R.process(inR))
                    val highR = lrHigh2R.process(lrHigh1R.process(inR))
                    val midR = inR - lowR - highR
                    procR = lowR * curBassStem + midR * curVocalsStem + highR * curDrumsStem
                } else {
                    procR = procL
                }
            }

            // Resonant DJ Low-Pass (<0.5) / High-Pass (>0.5) State-Variable Filter (0.5 = zero-CPU bypass)
            if (abs(curFilter - 0.5f) > 0.012f) {
                if (f == 0 || (f and 31) == 0) {
                    updateSvfCoefficients(curFilter, sr)
                }
                val isHighPass = curFilter > 0.5f
                procL = svfLeft.process(procL, isHighPass)
                procR = if (ch == 2) svfRight.process(procR, isHighPass) else procL
            }

            procL = softLimit(procL * curVolume)
            procR = softLimit(procR * curVolume)

            if (enc == C.ENCODING_PCM_FLOAT) {
                if (ch == 2) {
                    out.putFloat(procL)
                    out.putFloat(procR)
                } else {
                    out.putFloat(0.5f * (procL + procR))
                }
            } else {
                if (ch == 2) {
                    out.putShort(floatToPcm16(procL))
                    out.putShort(floatToPcm16(procR))
                } else {
                    out.putShort(floatToPcm16(0.5f * (procL + procR)))
                }
            }
        }
        out.flip()
    }

    private fun wantsProcessing(): Boolean =
        !bypassPipelineWhenIdle || activeMixing || !isSettledAtUnity() || PlaylistMixRepository.isMixActiveNow()

    override fun isActive(): Boolean = super.isActive() && wantsProcessing()

    internal fun consumePipelineRefreshRequest(): Boolean {
        if (!bypassPipelineWhenIdle || !super.isActive() || pipelineActive || refreshPending || !wantsProcessing()) {
            return false
        }
        refreshPending = true
        return true
    }

    override fun onFlush() {
        refreshPending = false
        pipelineActive = outputAudioFormat != AudioProcessor.AudioFormat.NOT_SET && wantsProcessing()
        if (!activeMixing) {
            stemEngine?.reset()
            resetFilters()
        }
    }

    override fun onReset() {
        pipelineActive = false
        refreshPending = false
        resetToUnity(snapImmediately = true)
        releaseResources()
    }

    private fun resetFilters() {
        lrLow1L.reset(); lrLow2L.reset(); lrLow1R.reset(); lrLow2R.reset()
        lrHigh1L.reset(); lrHigh2L.reset(); lrHigh1R.reset(); lrHigh2R.reset()
        svfLeft.reset(); svfRight.reset()
    }

    private fun requiresStemIsolation(): Boolean =
        abs(targetVocalsStem - targetMelodyStem) > 1e-3f ||
            abs(curVocalsStem - curMelodyStem) > 1e-3f ||
            abs(targetDrumsStem - targetHighEq) > 1e-3f ||
            abs(curDrumsStem - curHighEq) > 1e-3f

    private fun isBandsUnity(): Boolean =
        abs(curBassStem - 1.0f) < 1e-3f &&
            abs(curVocalsStem - 1.0f) < 1e-3f &&
            abs(curDrumsStem - 1.0f) < 1e-3f &&
            abs(curMelodyStem - 1.0f) < 1e-3f

    private fun isSettledAtUnity(): Boolean =
        abs(curVolume - 1.0f) < 1e-3f &&
            abs(curFilter - 0.5f) < 0.012f &&
            isBandsUnity()

    private fun updateSvfCoefficients(filterPos: Float, sr: Int) {
        val cutoffHz = if (filterPos < 0.5f) {
            val norm = (filterPos / 0.5f).coerceIn(0.0f, 1.0f)
            (200.0 * (18_000.0 / 200.0).pow(norm.toDouble())).toFloat()
        } else {
            val norm = ((filterPos - 0.5f) / 0.5f).coerceIn(0.0f, 1.0f)
            (20.0 * (4_000.0 / 20.0).pow(norm.toDouble())).toFloat()
        }
        svfLeft.setCutoff(cutoffHz, 0.85f, sr)
        svfRight.setCutoff(cutoffHz, 0.85f, sr)
    }

    companion object {
        fun softLimit(sample: Float): Float {
            val ax = abs(sample)
            if (ax <= 0.82f) return sample
            val excess = ax - 0.82f
            val compressed = 0.82f + (0.16f * excess) / (0.16f + excess)
            return if (sample >= 0.0f) min(0.985f, compressed) else max(-0.985f, -compressed)
        }

        private fun floatToPcm16(v: Float): Short {
            val scaled = (v * 32767.0f).roundToInt().coerceIn(-32768, 32767)
            return scaled.toShort()
        }
    }

    private class LinkwitzBiquad {
        private var b0 = 1.0f
        private var b1 = 0.0f
        private var b2 = 0.0f
        private var a1 = 0.0f
        private var a2 = 0.0f
        private var z1 = 0.0f
        private var z2 = 0.0f

        fun configureButterworth(cutoffHz: Float, sampleRate: Int, highPass: Boolean) {
            val fc = cutoffHz.coerceIn(20.0f, sampleRate * 0.44f)
            val w0 = (2.0 * PI * fc.toDouble() / sampleRate.toDouble())
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val q = sqrt(0.5)
            val alpha = sinW0 / (2.0 * q)
            val a0Inv = 1.0 / (1.0 + alpha)
            if (highPass) {
                b0 = (((1.0 + cosW0) * 0.5) * a0Inv).toFloat()
                b1 = (-(1.0 + cosW0) * a0Inv).toFloat()
                b2 = (((1.0 + cosW0) * 0.5) * a0Inv).toFloat()
            } else {
                b0 = (((1.0 - cosW0) * 0.5) * a0Inv).toFloat()
                b1 = ((1.0 - cosW0) * a0Inv).toFloat()
                b2 = (((1.0 - cosW0) * 0.5) * a0Inv).toFloat()
            }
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

    private class CytomicSvf {
        private var a1 = 0.0f
        private var a2 = 0.0f
        private var a3 = 0.0f
        private var k = 1.18f
        private var ic1eq = 0.0f
        private var ic2eq = 0.0f

        fun setCutoff(cutoffHz: Float, q: Float, sampleRate: Int) {
            val fc = cutoffHz.coerceIn(20.0f, sampleRate * 0.44f)
            val g = tan(PI * fc.toDouble() / sampleRate.toDouble()).toFloat()
            k = 1.0f / q.coerceIn(0.5f, 4.0f)
            a1 = 1.0f / (1.0f + g * (g + k))
            a2 = g * a1
            a3 = g * a2
        }

        fun process(v0: Float, highPass: Boolean): Float {
            val v3 = v0 - ic2eq
            val v1 = a1 * ic1eq + a2 * v3
            val v2 = ic2eq + a2 * ic1eq + a3 * v3
            ic1eq = 2.0f * v1 - ic1eq
            ic2eq = 2.0f * v2 - ic2eq
            return if (highPass) (v0 - k * v1 - v2) else v2
        }

        fun reset() {
            ic1eq = 0.0f
            ic2eq = 0.0f
        }
    }
}
