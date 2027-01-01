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
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.tan

/**
 * Per-deck real-time DJ Stem, Bass-Swap, Resonant Filter, and De-Zippered Gain `AudioProcessor`.
 * Sits in each deck's Media3 `AudioSink` pipeline (`Media3DrmPlayer` Deck A / Deck B and `LocalPlayer`).
 */
@OptIn(UnstableApi::class)
class StemMixerController(
    val deckName: String = "Deck",
) : BaseAudioProcessor() {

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
    private var targetBassStem: Float = 1.0f

    @Volatile
    private var targetVocalsStem: Float = 1.0f

    @Volatile
    private var targetDrumsStem: Float = 1.0f

    @Volatile
    private var targetMelodyStem: Float = 1.0f

    private var curVolume: Float = 1.0f
    private var curFilter: Float = 0.5f
    private var curBassStem: Float = 1.0f
    private var curVocalsStem: Float = 1.0f
    private var curDrumsStem: Float = 1.0f
    private var curMelodyStem: Float = 1.0f

    private var dezipperCoeff: Float = 0.001f
    private var processedFramesSinceAnchor: Long = 0L
    private var stemEngine: StemSeparationEngine? = null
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

    /** Applies evaluated `TransitionCurveFrame` targets for either Deck A (`isDeckA = true`) or Deck B. */
    fun applyFrame(frame: TransitionCurveFrame, isDeckA: Boolean) {
        activeMixing = true
        if (isDeckA) {
            targetVolume = frame.deckAVolume.coerceIn(0.0f, 1.25f)
            targetFilter = frame.deckAFilter.coerceIn(0.0f, 1.0f)
            targetBassStem = (frame.deckAStems[StemType.BASS] ?: frame.deckABass).coerceIn(0.0f, 1.25f)
            targetVocalsStem = (frame.deckAStems[StemType.VOCALS] ?: frame.deckAMidHigh).coerceIn(0.0f, 1.25f)
            targetDrumsStem = (frame.deckAStems[StemType.DRUMS] ?: frame.deckAMidHigh).coerceIn(0.0f, 1.25f)
            targetMelodyStem = (frame.deckAStems[StemType.MELODY] ?: frame.deckAMidHigh).coerceIn(0.0f, 1.25f)
        } else {
            targetVolume = frame.deckBVolume.coerceIn(0.0f, 1.25f)
            targetFilter = frame.deckBFilter.coerceIn(0.0f, 1.0f)
            targetBassStem = (frame.deckBStems[StemType.BASS] ?: frame.deckBBass).coerceIn(0.0f, 1.25f)
            targetVocalsStem = (frame.deckBStems[StemType.VOCALS] ?: frame.deckBMidHigh).coerceIn(0.0f, 1.25f)
            targetDrumsStem = (frame.deckBStems[StemType.DRUMS] ?: frame.deckBMidHigh).coerceIn(0.0f, 1.25f)
            targetMelodyStem = (frame.deckBStems[StemType.MELODY] ?: frame.deckBMidHigh).coerceIn(0.0f, 1.25f)
        }
    }

    /** Resets all stem, filter, and volume targets to transparent bypass (`1.0f` / `0.5f`). */
    fun resetToUnity(snapImmediately: Boolean = false) {
        activeMixing = false
        targetVolume = 1.0f
        targetFilter = 0.5f
        targetBassStem = 1.0f
        targetVocalsStem = 1.0f
        targetDrumsStem = 1.0f
        targetMelodyStem = 1.0f
        if (snapImmediately) {
            curVolume = 1.0f
            curFilter = 0.5f
            curBassStem = 1.0f
            curVocalsStem = 1.0f
            curDrumsStem = 1.0f
            curMelodyStem = 1.0f
            svfLeft.reset()
            svfRight.reset()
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
        // 40ms de-zipper time constant (`tau = 13.3ms` -> 95% settled in 40ms) eliminates clicks/pops
        dezipperCoeff = (1.0 - exp(-1.0 / (0.0133 * sr.toDouble()))).toFloat().coerceIn(0.0001f, 0.05f)
        val existing = stemEngine
        if (existing == null) {
            stemEngine = StemSeparationEngine(sr)
        } else if (existing.sampleRate != sr) {
            existing.configureSampleRate(sr)
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val sr = inputAudioFormat.sampleRate
        val ch = inputAudioFormat.channelCount
        val enc = inputAudioFormat.encoding
        val approxPosMs = trackPositionAnchorMs + (processedFramesSinceAnchor * 1_000L) / max(1, sr)

        if (trackUri.isNotEmpty()) {
            BeatGridAnalyzer.observePcmChunk(
                trackUriOrId = trackUri,
                positionMs = approxPosMs,
                durationMs = trackDurationMs,
                pcmBuffer = inputBuffer,
                sampleRate = sr,
                channelCount = ch,
                pcmEncoding = enc,
            )
        }

        val bytesPerSample = if (enc == C.ENCODING_PCM_FLOAT) 4 else 2
        val bytesPerFrame = bytesPerSample * ch
        val frameCount = inputBuffer.remaining() / bytesPerFrame
        processedFramesSinceAnchor += frameCount.toLong()

        // Fast zero-allocation bypass when completely at unity and not in an active transition
        if (!activeMixing && isSettledAtUnity()) {
            val out = replaceOutputBuffer(inputBuffer.remaining())
            out.put(inputBuffer)
            out.flip()
            return
        }

        val engine = stemEngine ?: StemSeparationEngine(sr).also { stemEngine = it }
        val prebuffered = if (trackUri.isNotEmpty()) {
            StemSeparationEngine.getPrebufferedWindow(trackUri, "outro")
                ?: StemSeparationEngine.getPrebufferedWindow(trackUri, "intro")
        } else {
            null
        }
        val out = replaceOutputBuffer(frameCount * bytesPerFrame).order(ByteOrder.LITTLE_ENDIAN)
        inputBuffer.order(ByteOrder.LITTLE_ENDIAN)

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

            // Smooth all parameters with 40ms de-zipper ramp
            val c = dezipperCoeff
            curVolume += (targetVolume - curVolume) * c
            curFilter += (targetFilter - curFilter) * c
            curBassStem += (targetBassStem - curBassStem) * c
            curVocalsStem += (targetVocalsStem - curVocalsStem) * c
            curDrumsStem += (targetDrumsStem - curDrumsStem) * c
            curMelodyStem += (targetMelodyStem - curMelodyStem) * c

            val stemsAllUnity = abs(curBassStem - 1.0f) < 1e-3f &&
                abs(curVocalsStem - 1.0f) < 1e-3f &&
                abs(curDrumsStem - 1.0f) < 1e-3f &&
                abs(curMelodyStem - 1.0f) < 1e-3f

            var procL: Float
            var procR: Float
            if (stemsAllUnity) {
                procL = inL
                procR = inR
            } else {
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
            }

            // Resonant DJ Low-Pass / High-Pass State-Variable Filter (`0.0` LP .. `0.5` flat .. `1.0` HP)
            if (abs(curFilter - 0.5f) > 0.015f) {
                if (f == 0 || (f and 31) == 0) {
                    updateSvfCoefficients(curFilter, sr)
                }
                val isHighPass = curFilter > 0.5f
                procL = svfLeft.process(procL, isHighPass)
                procR = svfRight.process(procR, isHighPass)
            }

            // Master deck volume + transparent -0.2 dBFS soft-knee headroom limiter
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

    override fun onFlush() {
        if (!activeMixing) {
            stemEngine?.reset()
            svfLeft.reset()
            svfRight.reset()
        }
    }

    override fun onReset() {
        resetToUnity(snapImmediately = true)
        stemEngine?.reset()
    }

    private fun isSettledAtUnity(): Boolean =
        abs(curVolume - 1.0f) < 1e-3f &&
            abs(curFilter - 0.5f) < 0.015f &&
            abs(curBassStem - 1.0f) < 1e-3f &&
            abs(curVocalsStem - 1.0f) < 1e-3f &&
            abs(curDrumsStem - 1.0f) < 1e-3f &&
            abs(curMelodyStem - 1.0f) < 1e-3f

    private fun updateSvfCoefficients(filterPos: Float, sr: Int) {
        val cutoffHz = if (filterPos < 0.5f) {
            // 0.0 -> 220Hz muffled LP, 0.5 -> 18,000Hz open
            val norm = (filterPos / 0.5f).coerceIn(0.0f, 1.0f)
            (220.0 * (18_000.0 / 220.0).pow(norm.toDouble())).toFloat()
        } else {
            // 0.5 -> 20Hz open, 1.0 -> 4,200Hz airy HP
            val norm = ((filterPos - 0.5f) / 0.5f).coerceIn(0.0f, 1.0f)
            (20.0 * (4_200.0 / 20.0).pow(norm.toDouble())).toFloat()
        }
        svfLeft.setCutoff(cutoffHz, 0.82f, sr)
        svfRight.setCutoff(cutoffHz, 0.82f, sr)
    }

    companion object {
        /** Soft-knee rational limiter preventing dual-deck summation from clipping past +-0.98f (-0.17 dBFS). */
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

    /** Zero-delay-feedback Cytomic State-Variable Filter (12 dB/oct LP & HP, click-free modulation). */
    private class CytomicSvf {
        private var a1 = 0.0f
        private var a2 = 0.0f
        private var a3 = 0.0f
        private var k = 1.2f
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
