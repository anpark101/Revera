/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.automix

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
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Real-time per-deck DJ DSP stage combining:
 * 1. Hardware `DynamicsProcessing` / `Equalizer` on `ExoPlayer.audioSessionId` ([DeckHardwareDsp])
 *    for `< 10ms` zero-buffer-lag Bass Swap (`20–180 Hz`, `0 dB <-> -30 dB`) and Filter Sweep
 *    (`400 Hz LP <-> 20 kHz Flat <-> 2,500 Hz HP`).
 * 2. Sample-accurate PCM fallback (4th-order Linkwitz-Riley `180 Hz` isolator + Cytomic SVF +
 *    optional lazy 4-Stem engine) when a device refuses hardware session effects.
 */
@OptIn(UnstableApi::class)
class StemMixerController(
    val deckName: String = "Deck",
    private val bypassPipelineWhenIdle: Boolean = false,
) : BaseAudioProcessor() {

    private val hardwareDsp = DeckHardwareDsp(deckName)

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

    private var dezipperCoeff: Float = 0.003f
    private var processedFramesSinceAnchor: Long = 0L

    @Volatile
    private var stemEngine: StemSeparationEngine? = null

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

    /** Attaches real Android `DynamicsProcessing` (API 28+) or `Equalizer` to `audioSessionId`. */
    fun attachHardwareSession(audioSessionId: Int) {
        hardwareDsp.attach(audioSessionId)
    }

    fun releaseResources() {
        stemEngine = null
        hardwareDsp.release()
    }

    /**
     * Applies evaluated `TransitionCurveFrame` targets for Deck A or Deck B.
     * When [externalHardwareVolume] is `true`, Deck volume (`0.0f..1.0f`) is driven directly on
     * `ExoPlayer.volume` (`AudioTrack` gain) so volume changes have `0ms` latency without double-scaling.
     */
    fun applyFrame(
        frame: TransitionCurveFrame,
        isDeckA: Boolean,
        externalHardwareVolume: Boolean = true,
    ) {
        activeMixing = true
        val bassCurve = if (isDeckA) frame.deckABass else frame.deckBBass
        val filterCurve = if (isDeckA) frame.deckAFilter else frame.deckBFilter
        hardwareDsp.updateFromCurves(bassCurve, filterCurve)
        val hwHandled = hardwareDsp.isAttached
        val bassLinear = if (hwHandled) 1.0f else DeckHardwareDsp.bassCurveToLinearGain(bassCurve)
        val pcmFilter = if (hwHandled) 0.5f else filterCurve.coerceIn(0.0f, 1.0f)

        if (isDeckA) {
            targetVolume = if (externalHardwareVolume) 1.0f else frame.deckAVolume.coerceIn(0.0f, 1.25f)
            targetFilter = pcmFilter
            targetLowEq = bassLinear
            targetMidEq = frame.deckAMidHigh.coerceIn(0.0f, 1.25f)
            targetHighEq = frame.deckAHigh.coerceIn(0.0f, 1.25f)
            targetBassStem = if (hwHandled) 1.0f else bassLinear
            targetVocalsStem = (frame.deckAStems[StemType.VOCALS] ?: frame.deckAMidHigh).coerceIn(0.0f, 1.25f)
            targetDrumsStem = (frame.deckAStems[StemType.DRUMS] ?: frame.deckAHigh).coerceIn(0.0f, 1.25f)
            targetMelodyStem = (frame.deckAStems[StemType.MELODY] ?: frame.deckAMidHigh).coerceIn(0.0f, 1.25f)
        } else {
            targetVolume = if (externalHardwareVolume) 1.0f else frame.deckBVolume.coerceIn(0.0f, 1.25f)
            targetFilter = pcmFilter
            targetLowEq = bassLinear
            targetMidEq = frame.deckBMidHigh.coerceIn(0.0f, 1.25f)
            targetHighEq = frame.deckBHigh.coerceIn(0.0f, 1.25f)
            targetBassStem = if (hwHandled) 1.0f else bassLinear
            targetVocalsStem = (frame.deckBStems[StemType.VOCALS] ?: frame.deckBMidHigh).coerceIn(0.0f, 1.25f)
            targetDrumsStem = (frame.deckBStems[StemType.DRUMS] ?: frame.deckBHigh).coerceIn(0.0f, 1.25f)
            targetMelodyStem = (frame.deckBStems[StemType.MELODY] ?: frame.deckBMidHigh).coerceIn(0.0f, 1.25f)
        }
    }

    /** Immediately applies live slider/curve Bass (`0..1`) and Filter (`0..1`) to hardware & PCM fallback. */
    fun applyDirectLiveDsp(bassCurveValue: Float, filterValue: Float) {
        activeMixing = true
        hardwareDsp.updateFromCurves(bassCurveValue, filterValue)
        val hwHandled = hardwareDsp.isAttached
        val bassLinear = if (hwHandled) 1.0f else DeckHardwareDsp.bassCurveToLinearGain(bassCurveValue)
        targetVolume = 1.0f
        targetFilter = if (hwHandled) 0.5f else filterValue.coerceIn(0.0f, 1.0f)
        targetLowEq = bassLinear
        targetMidEq = 1.0f
        targetHighEq = 1.0f
        targetBassStem = bassLinear
        targetVocalsStem = 1.0f
        targetDrumsStem = 1.0f
        targetMelodyStem = 1.0f
    }

    fun resetToUnity(snapImmediately: Boolean = false) {
        activeMixing = false
        hardwareDsp.resetFlat()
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
        dezipperCoeff = (1.0 - exp(-1.0 / (0.0067 * sr.toDouble()))).toFloat().coerceIn(0.0002f, 0.08f)
        configureCrossoverBiquads(sr)
        stemEngine?.let { existing ->
            if (existing.sampleRate != sr) existing.configureSampleRate(sr)
        }
        return inputAudioFormat
    }

    private fun configureCrossoverBiquads(sr: Int) {
        lrLow1L.configureButterworth(DeckHardwareDsp.BASS_CROSSOVER_HZ, sr, highPass = false)
        lrLow2L.configureButterworth(DeckHardwareDsp.BASS_CROSSOVER_HZ, sr, highPass = false)
        lrLow1R.configureButterworth(DeckHardwareDsp.BASS_CROSSOVER_HZ, sr, highPass = false)
        lrLow2R.configureButterworth(DeckHardwareDsp.BASS_CROSSOVER_HZ, sr, highPass = false)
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

        // Bit-exact pass-through when idle (preserves EqualizerAudioSinkTest while staying in Media3's active pipeline)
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
        if (!bypassPipelineWhenIdle || !super.isActive() || pipelineActive || refreshPending || !wantsProcessing()) return false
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
        val cutoffHz = DeckHardwareDsp.filterValueToCutoffHz(filterPos)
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
