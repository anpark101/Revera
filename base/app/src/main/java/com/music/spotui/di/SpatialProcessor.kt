package com.music.spotui.di

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The stereo width the local player's spatial stage follows; null: off (see EqualizerPref). Read on the audio thread. */
object Spatial {
    /** 1 is the song as it came; above, the sides are brought out. */
    const val MIN_WIDTH = 1.1f
    const val MAX_WIDTH = 2.5f
    const val DEFAULT_WIDTH = 1.6f
    @Volatile var current: Float? = null
}

/**
 * Spatial audio for the local player (extensions' streams, downloads, the phone's files): the
 * stereo image widened by mid/side processing, after the equalizer in ExoPlayer's chain. Each
 * player has its own (the fading-out copy of a crossfade too), all following [source].
 *
 * The mid (L+R)/2 stays as it is, the side (L-R)/2 is raised by the width, and the whole is turned
 * down a little so a wider song does not sound louder. A peak the wider image would push past
 * full scale is caught by a limiter at -0.1 dBFS rather than clipped. Off, or once a change back to
 * width 1 has glided there, it copies its input as it came, bit for bit. Stereo 16-bit and float
 * PCM only: mono and multichannel pass untouched (the processor is then inactive).
 */
@UnstableApi
class SpatialProcessor(
    private val crossfeedSource: () -> Boolean = { false },
    private val source: () -> Float? = { Spatial.current },
) : BaseAudioProcessor() {
    private var float = false
    private var width = 1f
    private var cachedWidth = 1f
    private var cachedGain = 1f
    private var limiterGain = 1f
    private var release = 0f

    // BitChord 15 ms low-passed opposite-channel acoustic crossfeed ring buffer.
    private var delayLeft = FloatArray(0)
    private var delayRight = FloatArray(0)
    private var delayIndex = 0
    private var lpLeft = 0f
    private var lpRight = 0f

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        if ((enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) || inputAudioFormat.channelCount != 2 || inputAudioFormat.sampleRate <= 0)
            return AudioProcessor.AudioFormat.NOT_SET
        float = enc == C.ENCODING_PCM_FLOAT
        // Back up in about 200 ms once a peak has passed.
        release = 1f - exp(-1f / (0.2f * inputAudioFormat.sampleRate))
        val delayFrames = (0.015f * inputAudioFormat.sampleRate).toInt().coerceAtLeast(1)
        delayLeft = FloatArray(delayFrames)
        delayRight = FloatArray(delayFrames)
        delayIndex = 0
        lpLeft = 0f
        lpRight = 0f
        return inputAudioFormat
    }

    override fun onFlush() {
        // A new stream (or a seek) starts at the width, not gliding to it.
        width = target()
        limiterGain = 1f
        if (delayLeft.isNotEmpty()) delayLeft.fill(0f)
        if (delayRight.isNotEmpty()) delayRight.fill(0f)
        delayIndex = 0
        lpLeft = 0f
        lpRight = 0f
    }

    override fun onReset() {
        width = 1f; cachedWidth = 1f; cachedGain = 1f; limiterGain = 1f
        delayLeft = FloatArray(0)
        delayRight = FloatArray(0)
        delayIndex = 0
        lpLeft = 0f
        lpRight = 0f
    }

    private fun target(): Float = source()?.coerceIn(1f, Spatial.MAX_WIDTH) ?: 1f

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val target = target()
        if (target == 1f && abs(width - 1f) < SETTLED && limiterGain > 1f - SETTLED) {
            // The exact copy: nothing heard is changed, nothing computed.
            width = 1f; limiterGain = 1f
            val out = replaceOutputBuffer(inputBuffer.remaining())
            out.put(inputBuffer)
            out.flip()
            return
        }
        val useCrossfeed = crossfeedSource() && delayLeft.isNotEmpty()
        val frameBytes = if (float) 8 else 4
        val frames = inputBuffer.remaining() / frameBytes
        if (frames == 0) return
        val out = replaceOutputBuffer(frames * frameBytes)
        inputBuffer.order(ByteOrder.nativeOrder())
        var left = frames
        while (left > 0) {
            val block = min(left, GLIDE_FRAMES)
            if (width != target) {
                width += (target - width) * GLIDE_RATE
                if (abs(target - width) < SETTLED) width = target
            }
            // Back at width 1, nothing can go past full scale any more: the limiter lets go as fast
            // as a width glides, and the copy takes over once it has.
            val unwinding = width == 1f
            if (unwinding) limiterGain += (1f - limiterGain) * GLIDE_RATE
            if (width != cachedWidth) {
                cachedWidth = width
                cachedGain = makeup(width)
            }
            val gain = cachedGain
            val cSame = 0.5f * (1f + width) * gain
            val cCross = 0.5f * (1f - width) * gain
            val xfeedGain = if (useCrossfeed && !unwinding && delayLeft.isNotEmpty()) {
                CROSSFEED_GAIN * ((width - 1f) / 0.5f).coerceIn(0f, 1f)
            } else {
                0f
            }
            var lim = limiterGain
            val rel = release
            if (float) {
                for (f in 0 until block) {
                    val l = inputBuffer.float
                    val r = inputBuffer.float
                    var outL = l * cSame + r * cCross
                    var outR = r * cSame + l * cCross
                    if (xfeedGain > 0f) {
                        val dl = delayLeft[delayIndex]
                        val dr = delayRight[delayIndex]
                        lpLeft = LOWPASS_COEFF * dr + (1f - LOWPASS_COEFF) * lpLeft
                        lpRight = LOWPASS_COEFF * dl + (1f - LOWPASS_COEFF) * lpRight
                        delayLeft[delayIndex] = l
                        delayRight[delayIndex] = r
                        delayIndex = (delayIndex + 1) % delayLeft.size
                        outL += lpLeft * xfeedGain
                        outR += lpRight * xfeedGain
                    }
                    if (!unwinding) {
                        val peak = max(abs(outL), abs(outR))
                        lim += (1f - lim) * rel
                        if (peak * lim > CEILING) lim = CEILING / peak
                    }
                    outL *= lim
                    outR *= lim
                    out.putFloat(outL)
                    out.putFloat(outR)
                }
            } else {
                for (f in 0 until block) {
                    val l = inputBuffer.short * (1f / 32768f)
                    val r = inputBuffer.short * (1f / 32768f)
                    var outL = l * cSame + r * cCross
                    var outR = r * cSame + l * cCross
                    if (xfeedGain > 0f) {
                        val dl = delayLeft[delayIndex]
                        val dr = delayRight[delayIndex]
                        lpLeft = LOWPASS_COEFF * dr + (1f - LOWPASS_COEFF) * lpLeft
                        lpRight = LOWPASS_COEFF * dl + (1f - LOWPASS_COEFF) * lpRight
                        delayLeft[delayIndex] = l
                        delayRight[delayIndex] = r
                        delayIndex = (delayIndex + 1) % delayLeft.size
                        outL += lpLeft * xfeedGain
                        outR += lpRight * xfeedGain
                    }
                    if (!unwinding) {
                        val peak = max(abs(outL), abs(outR))
                        lim += (1f - lim) * rel
                        if (peak * lim > CEILING) lim = CEILING / peak
                    }
                    outL *= lim
                    outR *= lim
                    out.putShort((outL * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
                    out.putShort((outR * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
                }
            }
            limiterGain = lim
            left -= block
        }
        out.flip()
    }

    companion object {
        /**
         * The level the whole is turned down to at [width]: a quarter of what the side gained, so a
         * centred voice stays close to where it was (0.8, -1.9 dB, at width 2) and the limiter is
         * left the rare peaks of a hard-panned sound.
         */
        internal fun makeup(width: Float): Float = 1f / (1f + (width - 1f) * 0.25f)

        /** Frames between two steps of a glide (about 1.5 ms at 44.1 kHz). */
        private const val GLIDE_FRAMES = 64
        /** The part of what is left of a change made at each step (about 18 ms to get most of the way). */
        private const val GLIDE_RATE = 0.08f
        private const val SETTLED = 0.001f
        /** -0.1 dBFS. */
        private const val CEILING = 0.9886f
        private const val CROSSFEED_GAIN = 0.20f
        private const val LOWPASS_COEFF = 0.30f
    }
}
