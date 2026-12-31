/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * playback/LoudnessProcessor.kt, playback/AudioRouting.kt, data/NerdStats.kt, and
 * ui/tv/audio/TvSpatialAudioEngine.kt.
 * Integrated for Revera, 2026-11.
 */
package com.music.spotui.di

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.Virtualizer
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateOf
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.music.spotui.data.preferences.BitChordAudioPrefs
import com.music.spotui.data.preferences.EqualizerPref
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Live stereo balance (-1f hard left .. +1f hard right) read on the audio thread. */
object StereoBalance {
    @Volatile var current: Float = 0f
}

/** BitChord v1.11 Karaoke 4-stem identifiers. */
enum class KaraokeStem { Vocals, Drums, Bass, Other }

/**
 * Pure-Kotlin real-time 4-stem Karaoke & Stem Mixer [AudioProcessor] (Vocals, Drums, Bass, Other)
 * using zero-allocation Linkwitz-Riley / 2-stage crossover + Mid/Side center formant dominance +
 * dual-envelope percussive transient separation, with bit-exact zero-copy passthrough when inactive.
 */
@UnstableApi
class KaraokeVocalProcessor : BaseAudioProcessor() {

    private var channels = 0
    private var sampleRate = 0
    private var floatPcm = false

    // Filter coefficients computed from sampleRate.
    private var lowCoeff = 0f
    private var highCoeff = 0f
    private var fastEnvAttack = 0f
    private var fastEnvRelease = 0f
    private var slowEnvCoeff = 0f
    private var domSmoothCoeff = 0f
    private var releaseRate = 0f

    // Per-stream filter & envelope state.
    private var lowM1 = 0f
    private var lowM2 = 0f
    private var lowS1 = 0f
    private var lowS2 = 0f
    private var highM1 = 0f
    private var highM2 = 0f
    private var highS1 = 0f
    private var highS2 = 0f
    private var envFast = 0f
    private var envSlow = 1e-4f
    private var centerDom = 0.5f

    // Smoothed stem gains + soft peak limiter.
    private var gVocals = 1f
    private var gDrums = 1f
    private var gBass = 1f
    private var gOther = 1f
    private var limiterGain = 1f

    // Neural ONNX SCNet 4-stem STFT overlap-add engine when TrackMasks are ready at the playhead.
    private val stemCut = com.music.spotui.karaoke.StemCut(channels = 2)
    private var neuralIn = FloatArray(0)
    private var neuralOut = FloatArray(0)
    private var neuralActiveLastBlock = false

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        if ((enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) ||
            inputAudioFormat.channelCount < 1 || inputAudioFormat.sampleRate <= 0
        ) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        channels = inputAudioFormat.channelCount
        sampleRate = inputAudioFormat.sampleRate
        floatPcm = enc == C.ENCODING_PCM_FLOAT

        val sr = sampleRate.toFloat()
        lowCoeff = 1f - exp((-2f * Math.PI.toFloat() * 165f) / sr)
        highCoeff = 1f - exp((-2f * Math.PI.toFloat() * 5_600f) / sr)
        fastEnvAttack = 1f - exp(-1f / (0.0025f * sr))
        fastEnvRelease = 1f - exp(-1f / (0.045f * sr))
        slowEnvCoeff = 1f - exp(-1f / (0.180f * sr))
        domSmoothCoeff = 1f - exp(-1f / (0.018f * sr))
        releaseRate = 1f - exp(-1f / (0.20f * sr))
        return inputAudioFormat
    }

    override fun onFlush() {
        lowM1 = 0f; lowM2 = 0f; lowS1 = 0f; lowS2 = 0f
        highM1 = 0f; highM2 = 0f; highS1 = 0f; highS2 = 0f
        envFast = 0f; envSlow = 1e-4f; centerDom = 0.5f
        limiterGain = 1f
        val active = BitChordAudioPrefs.karaokeEnabledVolatile
        gVocals = if (active) BitChordAudioPrefs.karaokeVocalsVolatile else 1f
        gDrums = if (active) BitChordAudioPrefs.karaokeDrumsVolatile else 1f
        gBass = if (active) BitChordAudioPrefs.karaokeBassVolatile else 1f
        gOther = if (active) BitChordAudioPrefs.karaokeOtherVolatile else 1f
        stemCut.levels[com.music.spotui.karaoke.StemSeparator.DRUMS] = gDrums
        stemCut.levels[com.music.spotui.karaoke.StemSeparator.BASS] = gBass
        stemCut.levels[com.music.spotui.karaoke.StemSeparator.OTHER] = gOther
        stemCut.levels[com.music.spotui.karaoke.StemSeparator.VOCALS] = gVocals
        val startSample = if (sampleRate > 0) {
            (LocalPlayer.estimatedPositionMsVolatile * sampleRate) / 1_000L
        } else 0L
        stemCut.reset(startSample)
        neuralActiveLastBlock = false
    }

    override fun onReset() {
        channels = 0
        sampleRate = 0
        onFlush()
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val active = BitChordAudioPrefs.isKaraokeProcessingActive()
        val wantVocals = if (active) BitChordAudioPrefs.karaokeVocalsVolatile else 1f
        val wantDrums = if (active) BitChordAudioPrefs.karaokeDrumsVolatile else 1f
        val wantBass = if (active) BitChordAudioPrefs.karaokeBassVolatile else 1f
        val wantOther = if (active) BitChordAudioPrefs.karaokeOtherVolatile else 1f

        if (!active &&
            abs(gVocals - 1f) < SETTLED &&
            abs(gDrums - 1f) < SETTLED &&
            abs(gBass - 1f) < SETTLED &&
            abs(gOther - 1f) < SETTLED &&
            limiterGain > 1f - SETTLED
        ) {
            gVocals = 1f; gDrums = 1f; gBass = 1f; gOther = 1f; limiterGain = 1f
            val out = replaceOutputBuffer(inputBuffer.remaining())
            out.put(inputBuffer)
            out.flip()
            return
        }

        val sampleBytes = if (floatPcm) 4 else 2
        val frameBytes = sampleBytes * channels
        val frames = inputBuffer.remaining() / frameBytes
        if (frames == 0) return
        val out = replaceOutputBuffer(frames * frameBytes)
        inputBuffer.order(ByteOrder.nativeOrder())

        val masks = if (channels == 2 && BitChordAudioPrefs.karaokeNeuralEngineVolatile) {
            com.music.spotui.karaoke.KaraokeNeuralCoordinator.activeMasks
        } else null
        if (masks != null && masks.readyAtPlayhead) {
            if (!neuralActiveLastBlock) {
                val startSample = (LocalPlayer.estimatedPositionMsVolatile * sampleRate) / 1_000L
                stemCut.reset(startSample)
                neuralActiveLastBlock = true
            }
            stemCut.levels[com.music.spotui.karaoke.StemSeparator.DRUMS] = wantDrums
            stemCut.levels[com.music.spotui.karaoke.StemSeparator.BASS] = wantBass
            stemCut.levels[com.music.spotui.karaoke.StemSeparator.OTHER] = wantOther
            stemCut.levels[com.music.spotui.karaoke.StemSeparator.VOCALS] = wantVocals
            val needed = frames * 2
            if (neuralIn.size < needed) {
                neuralIn = FloatArray(needed)
                neuralOut = FloatArray(needed)
            }
            for (i in 0 until frames) {
                val l = if (floatPcm) inputBuffer.float else inputBuffer.short * (1f / 32768f)
                val r = if (floatPcm) inputBuffer.float else inputBuffer.short * (1f / 32768f)
                neuralIn[i * 2] = l
                neuralIn[i * 2 + 1] = r
            }
            stemCut.process(neuralIn, frames, neuralOut) { centre, ch, into ->
                masks.sharesAt(centre, sampleRate, ch, into)
            }
            for (i in 0 until frames) {
                val finalL = neuralOut[i * 2].coerceIn(-CEILING, CEILING)
                val finalR = neuralOut[i * 2 + 1].coerceIn(-CEILING, CEILING)
                if (floatPcm) {
                    out.putFloat(finalL)
                    out.putFloat(finalR)
                } else {
                    out.putShort((finalL * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
                    out.putShort((finalR * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
                }
            }
            gVocals = wantVocals; gDrums = wantDrums; gBass = wantBass; gOther = wantOther
            out.flip()
            return
        }
        neuralActiveLastBlock = false

        for (i in 0 until frames) {
            gVocals += (wantVocals - gVocals) * GLIDE_RATE
            gDrums += (wantDrums - gDrums) * GLIDE_RATE
            gBass += (wantBass - gBass) * GLIDE_RATE
            gOther += (wantOther - gOther) * GLIDE_RATE

            val lIn = if (floatPcm) inputBuffer.float else inputBuffer.short * (1f / 32768f)
            val rIn = if (channels >= 2) {
                if (floatPcm) inputBuffer.float else inputBuffer.short * (1f / 32768f)
            } else {
                lIn
            }
            for (extra in 2 until channels) {
                if (floatPcm) inputBuffer.float else inputBuffer.short
            }

            val mid = 0.5f * (lIn + rIn)
            val side = if (channels >= 2) 0.5f * (lIn - rIn) else 0f

            // 2-stage low-pass (< 165 Hz) for solid center + stereo bassline/kick.
            lowM1 += (mid - lowM1) * lowCoeff
            lowM2 += (lowM1 - lowM2) * lowCoeff
            lowS1 += (side - lowS1) * lowCoeff
            lowS2 += (lowS1 - lowS2) * lowCoeff

            // 2-stage low-pass (< 5.6 kHz) to split vocal formant band (165 Hz..5.6 kHz) from air (> 5.6 kHz).
            highM1 += (mid - highM1) * highCoeff
            highM2 += (highM1 - highM2) * highCoeff
            highS1 += (side - highS1) * highCoeff
            highS2 += (highS1 - highS2) * highCoeff

            val bassM = lowM2
            val bassS = lowS2
            val midBandM = highM2 - lowM2
            val midBandS = highS2 - lowS2
            val airM = mid - highM2
            val airS = side - highS2

            // Dual-envelope transient detector (percussive hits vs sustained harmonic/vocal energy).
            val fullRect = abs(mid) + abs(side)
            val envCoeff = if (fullRect > envFast) fastEnvAttack else fastEnvRelease
            envFast += (fullRect - envFast) * envCoeff
            envSlow += (fullRect - envSlow) * slowEnvCoeff
            val transientRatio = ((envFast / (envSlow + 1e-5f)) - 1.05f).coerceIn(0f, 1.35f) / 1.35f

            // Center dominance in the vocal formant band (1 when dead-center lead vocal, 0 when wide stereo).
            val mEnergy = midBandM * midBandM
            val sEnergy = midBandS * midBandS
            val instantDom = if (channels >= 2) mEnergy / (mEnergy + sEnergy * 1.45f + 1e-7f) else 0.72f
            centerDom += (instantDom - centerDom) * domSmoothCoeff
            val vocalWeight = (centerDom * (1f - 0.65f * transientRatio)).coerceIn(0f, 1f)

            // Decompose into 4 musical stems that sum back cleanly to (mid, side) when all gains == 1f!
            val drumFracLow = 0.42f * transientRatio
            val drumFracMid = 0.55f * transientRatio
            val drumFracAir = 0.35f + 0.55f * transientRatio

            val outBassM = bassM * (1f - drumFracLow) * gBass + bassM * drumFracLow * gDrums
            val outBassS = bassS * (1f - drumFracLow) * gBass + bassS * drumFracLow * gDrums

            val nonDrumMidM = midBandM * (1f - drumFracMid)
            val vocalPartM = nonDrumMidM * vocalWeight
            val otherPartM = nonDrumMidM - vocalPartM
            val outMidBandM = vocalPartM * gVocals + otherPartM * gOther + (midBandM * drumFracMid) * gDrums
            val outMidBandS = midBandS * (1f - drumFracMid) * gOther + (midBandS * drumFracMid) * gDrums

            val nonDrumAirM = airM * (1f - drumFracAir)
            val vocalAirM = nonDrumAirM * (0.45f * vocalWeight)
            val otherAirM = nonDrumAirM - vocalAirM
            val outAirM = vocalAirM * gVocals + otherAirM * gOther + (airM * drumFracAir) * gDrums
            val outAirS = airS * (1f - drumFracAir) * gOther + (airS * drumFracAir) * gDrums

            // Subtle stereo presence compensation when vocals are cut heavily in stereo karaoke mode.
            val stereoLift = if (channels >= 2) 1f + (1f - gVocals).coerceIn(0f, 1f) * 0.12f * gOther else 1f

            val outMid = outBassM + outMidBandM + outAirM
            val outSide = (outBassS + outMidBandS + outAirS) * stereoLift

            val rawL = if (channels >= 2) outMid + outSide else outMid
            val rawR = if (channels >= 2) outMid - outSide else outMid
            val peak = max(abs(rawL), abs(rawR))
            limiterGain += (1f - limiterGain) * releaseRate
            if (peak * limiterGain > CEILING) limiterGain = CEILING / peak

            val finalL = rawL * limiterGain
            val finalR = rawR * limiterGain
            if (floatPcm) {
                out.putFloat(finalL)
                if (channels >= 2) out.putFloat(finalR)
                for (extra in 2 until channels) out.putFloat(0.5f * (finalL + finalR))
            } else {
                out.putShort((finalL * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
                if (channels >= 2) out.putShort((finalR * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
                val monoShort = ((0.5f * (finalL + finalR)) * 32768f).roundToInt().coerceIn(-32768, 32767).toShort()
                for (extra in 2 until channels) out.putShort(monoShort)
            }
        }
        out.flip()
    }

    companion object {
        private const val GLIDE_RATE = 0.0025f
        private const val SETTLED = 0.002f
        private const val CEILING = 0.9886f
    }
}

/** Creates the full Revera/BitChord PCM DSP chain for Spotify NativeAudio's [Media3DrmPlayer]. */
@UnstableApi
fun createSpotifyDspProcessors(): Array<AudioProcessor> = arrayOf(
    EqualizerProcessor(),
    KaraokeVocalProcessor(),
    SpatialProcessor(crossfeedSource = { BitChordAudioPrefs.spatialCrossfeedVolatile }),
    ReverbProcessor(),
    LoudnessAndBalanceProcessor(),
)

/**
 * Per-player Media3 [AudioProcessor] implementing BitChord's Sound Check (Loudness Normalization)
 * and Left/Right Stereo Balance trim, with bit-exact passthrough when both are inactive and a
 * transparent -0.1 dBFS peak limiter when active.
 */
@UnstableApi
class LoudnessAndBalanceProcessor(
    private val loudnessEnabled: () -> Boolean = { LoudnessSpeakerGate.effectiveNormalizationActive() },
    private val balanceSource: () -> Float = { StereoBalance.current },
) : BaseAudioProcessor() {

    private var channels = 0
    private var sampleRate = 0
    private var floatPcm = false

    private var integratedSq = TARGET_RMS_SQ
    private var currentNormGain = 1f
    private var currentBalL = 1f
    private var currentBalR = 1f
    private var limiterGain = 1f
    private var rmsIntegrationRate = 0f
    private var releaseRate = 0f

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        if ((enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) ||
            inputAudioFormat.channelCount < 1 || inputAudioFormat.sampleRate <= 0
        ) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        channels = inputAudioFormat.channelCount
        sampleRate = inputAudioFormat.sampleRate
        floatPcm = enc == C.ENCODING_PCM_FLOAT
        // ~1.8s gated loudness integration window (per block of 64 frames) and ~200ms limiter release.
        rmsIntegrationRate = 1f - exp(-64f / (1.8f * sampleRate))
        releaseRate = 1f - exp(-1f / (0.2f * sampleRate))
        return inputAudioFormat
    }

    override fun onFlush() {
        integratedSq = TARGET_RMS_SQ
        currentNormGain = 1f
        val bal = balanceSource().coerceIn(-1f, 1f)
        currentBalL = if (bal > 0f) 1f - bal else 1f
        currentBalR = if (bal < 0f) 1f + bal else 1f
        limiterGain = 1f
    }

    override fun onReset() {
        channels = 0
        sampleRate = 0
        integratedSq = TARGET_RMS_SQ
        currentNormGain = 1f
        currentBalL = 1f
        currentBalR = 1f
        limiterGain = 1f
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val normOn = loudnessEnabled()
        val bal = balanceSource().coerceIn(-1f, 1f)
        val wantBalL = if (bal > 0f) 1f - bal else 1f
        val wantBalR = if (bal < 0f) 1f + bal else 1f

        if (!normOn && abs(bal) < 0.005f &&
            abs(currentNormGain - 1f) < SETTLED &&
            abs(currentBalL - 1f) < SETTLED &&
            abs(currentBalR - 1f) < SETTLED &&
            limiterGain > 1f - SETTLED
        ) {
            currentNormGain = 1f
            currentBalL = 1f
            currentBalR = 1f
            limiterGain = 1f
            val out = replaceOutputBuffer(inputBuffer.remaining())
            out.put(inputBuffer)
            out.flip()
            return
        }

        val sampleBytes = if (floatPcm) 4 else 2
        val frameBytes = sampleBytes * channels
        val frames = inputBuffer.remaining() / frameBytes
        if (frames == 0) return
        val out = replaceOutputBuffer(frames * frameBytes)
        inputBuffer.order(ByteOrder.nativeOrder())

        var left = frames
        val frameBuf = FloatArray(channels)
        while (left > 0) {
            val block = min(left, BLOCK_FRAMES)
            val targetNormGain = if (normOn) computeNormGain(integratedSq) else 1f
            currentNormGain += (targetNormGain - currentNormGain) * GLIDE_RATE
            currentBalL += (wantBalL - currentBalL) * GLIDE_RATE
            currentBalR += (wantBalR - currentBalR) * GLIDE_RATE

            var blockEnergy = 0f
            repeat(block) {
                var frameSq = 0f
                var peak = 0f
                for (c in 0 until channels) {
                    val raw = if (floatPcm) inputBuffer.float else inputBuffer.short * (1f / 32768f)
                    frameSq += raw * raw
                    val pan = when {
                        channels < 2 -> 1f
                        c == 0 -> currentBalL
                        c == 1 -> currentBalR
                        else -> 1f
                    }
                    val scaled = raw * currentNormGain * pan
                    frameBuf[c] = scaled
                    val a = abs(scaled)
                    if (a > peak) peak = a
                }
                blockEnergy += frameSq / channels
                limiterGain += (1f - limiterGain) * releaseRate
                if (peak * limiterGain > CEILING) limiterGain = CEILING / peak
                for (c in 0 until channels) {
                    val outSample = frameBuf[c] * limiterGain
                    if (floatPcm) {
                        out.putFloat(outSample)
                    } else {
                        out.putShort((outSample * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
                    }
                }
            }

            if (normOn && block > 0) {
                val meanSq = blockEnergy / block
                if (meanSq > GATE_RMS_SQ) {
                    integratedSq += (meanSq - integratedSq) * rmsIntegrationRate
                }
            }
            left -= block
        }
        out.flip()
    }

    private fun computeNormGain(meanSq: Float): Float {
        if (meanSq <= GATE_RMS_SQ) return currentNormGain
        val currentDb = 10f * (ln(meanSq) / LN_10)
        val deltaDb = (TARGET_LUFS_DB - currentDb).coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
        return 10f.pow(deltaDb / 20f)
    }

    companion object {
        private const val BLOCK_FRAMES = 64
        private const val GLIDE_RATE = 0.04f
        private const val SETTLED = 0.002f
        private const val CEILING = 0.9886f // -0.1 dBFS
        private const val LN_10 = 2.3025851f
        private const val TARGET_LUFS_DB = -14.5f
        private const val TARGET_RMS_SQ = 0.03548134f // 10^(-14.5 / 10)
        private const val GATE_RMS_SQ = 0.00001585f // -48 dBFS silence gate
        private const val MIN_GAIN_DB = -9.0f
        private const val MAX_GAIN_DB = 6.5f
    }
}

/**
 * Tracks whether the active audio output is the device's built-in speaker so
 * [BitChordAudioPrefs.loudnessOffOnSpeaker] can bypass Sound Check without polling on the audio thread.
 */
object LoudnessSpeakerGate {
    @Volatile var onBuiltInSpeaker: Boolean = false
        private set

    fun effectiveNormalizationActive(): Boolean {
        if (!BitChordAudioPrefs.loudnessNormalization) return false
        if (BitChordAudioPrefs.loudnessOffOnSpeaker && onBuiltInSpeaker) return false
        return true
    }

    fun updateFromAudioManager(context: Context) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val externalActive = outs.any {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                it.type == AudioDeviceInfo.TYPE_HDMI ||
                it.type == AudioDeviceInfo.TYPE_HDMI_ARC ||
                it.type == AudioDeviceInfo.TYPE_HDMI_EARC
        }
        onBuiltInSpeaker = !externalActive && outs.any { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
    }
}

/**
 * Watches connected audio outputs for USB DACs / USB headsets and applies
 * [ExoPlayer.setPreferredAudioDevice] when [BitChordAudioPrefs.preferUsbDac] is enabled.
 */
object UsbDacRouter {
    private var initialized = false
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile var attachedUsbName: String? = null
        private set

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        LoudnessSpeakerGate.updateFromAudioManager(context)
        updateUsbDevice(am)
        var initialRegistrationPass = true
        am.registerAudioDeviceCallback(
            object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                    LoudnessSpeakerGate.updateFromAudioManager(context)
                    updateUsbDevice(am)
                    refresh()
                    if (initialRegistrationPass) {
                        initialRegistrationPass = false
                        return
                    }
                    val btConnected = addedDevices.any {
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER
                    }
                    if (btConnected && BitChordAudioPrefs.autoPlayOnBluetooth) {
                        mainHandler.postDelayed({
                            runCatching {
                                if (BitChordAudioPrefs.autoPlayOnBluetooth && !SongPlayer.isPlaying()) {
                                    SongPlayer.play()
                                }
                            }
                        }, 450L)
                    }
                }

                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                    LoudnessSpeakerGate.updateFromAudioManager(context)
                    updateUsbDevice(am)
                    refresh()
                }
            },
            mainHandler,
        )
    }

    private fun updateUsbDevice(am: AudioManager) {
        val usb = findUsbOutput(am)
        attachedUsbName = usb?.productName?.toString()?.takeIf { it.isNotBlank() }
    }

    private fun findUsbOutput(am: AudioManager): AudioDeviceInfo? =
        am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull {
            it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                it.type == AudioDeviceInfo.TYPE_USB_ACCESSORY
        }

    fun applyTo(player: ExoPlayer?) {
        val p = player ?: return
        val app = runCatching { Graph.app }.getOrNull() ?: return
        val am = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val target = if (BitChordAudioPrefs.preferUsbDac) findUsbOutput(am) else null
        runCatching { p.setPreferredAudioDevice(target) }
    }

    fun refresh() {
        mainHandler.post {
            runCatching { LocalPlayer.applyUsbRouting() }
            runCatching { LocalPlayer.applyOffload() }
        }
    }
}

/**
 * BitChord's Android TV hardware Spatial Audio Virtualizer attached to ExoPlayer's audioSessionId,
 * working alongside [SpatialProcessor] on stereo streams.
 */
object TvSpatialAudioEngine {
    private var virtualizer: Virtualizer? = null
    private var boundSessionId: Int = 0

    fun attachSession(audioSessionId: Int, enabled: Boolean) {
        if (audioSessionId <= 0) {
            release()
            return
        }
        if (boundSessionId != audioSessionId || virtualizer == null) {
            release()
            runCatching {
                virtualizer = Virtualizer(0, audioSessionId).apply {
                    if (strengthSupported) setStrength(850.toShort())
                    this.enabled = enabled
                }
                boundSessionId = audioSessionId
            }
        } else {
            runCatching { virtualizer?.enabled = enabled }
        }
    }

    fun syncEnabled(enabled: Boolean) {
        runCatching { virtualizer?.enabled = enabled }
    }

    fun release() {
        runCatching { virtualizer?.release() }
        virtualizer = null
        boundSessionId = 0
    }
}

/**
 * BitChord's "Stats for Nerds" telemetry snapshot for both Mobile and TV Now Playing screens.
 */
@Immutable
data class NerdStatsSnapshot(
    val sourceLabel: String = "",
    val codec: String = "",
    val sampleRateHz: Int = 0,
    val channels: Int = 0,
    val bitDepth: Int = 0,
    val bitrateKbps: Int = 0,
    val offloadActive: Boolean = false,
    val float32Output: Boolean = false,
    val dspSummary: String = "Bit-exact",
    val trackUri: String = "",
) {
    val isLossless: Boolean
        get() = codec.equals("FLAC", ignoreCase = true) ||
            codec.equals("ALAC", ignoreCase = true) ||
            codec.equals("WAV", ignoreCase = true) ||
            codec.equals("PCM", ignoreCase = true)

    val isHiRes: Boolean
        get() = isLossless && (bitDepth > 16 || sampleRateHz > 48_000)

    val qualityBadge: String?
        get() = when {
            isHiRes -> "Hi-Res Lossless"
            isLossless -> "Lossless"
            bitrateKbps >= 256 -> "High Quality"
            else -> null
        }

    fun compactLine(): String = buildList {
        if (sourceLabel.isNotBlank()) add(sourceLabel)
        if (codec.isNotBlank()) add(codec)
        if (bitrateKbps > 0) add("$bitrateKbps kbps")
        if (bitDepth > 0 && sampleRateHz > 0) {
            val khz = if (sampleRateHz % 1000 == 0) "${sampleRateHz / 1000} kHz" else "${sampleRateHz / 1000f} kHz"
            add("${bitDepth}-bit / $khz")
        } else if (sampleRateHz > 0) {
            val khz = if (sampleRateHz % 1000 == 0) "${sampleRateHz / 1000} kHz" else "${sampleRateHz / 1000f} kHz"
            add(khz)
        }
        add(if (offloadActive) "Hardware Offload" else if (float32Output) "32-bit Float" else "PCM")
        if (dspSummary.isNotBlank()) add(dspSummary)
    }.joinToString(" · ")
}

object NerdStats {
    val current = mutableStateOf(NerdStatsSnapshot())

    @UnstableApi
    fun updateFromExo(format: Format?, sourceLabel: String, offload: Boolean, trackUri: String) {
        val mime = format?.sampleMimeType.orEmpty()
        val codec = when {
            mime.contains("flac", true) -> "FLAC"
            mime.contains("alac", true) -> "ALAC"
            mime.contains("opus", true) -> "Opus"
            mime.contains("mp4a", true) || mime.contains("aac", true) -> "AAC"
            mime.contains("mpeg", true) || mime.contains("mp3", true) -> "MP3"
            mime.contains("vorbis", true) -> "Vorbis"
            mime.contains("eac3", true) -> "Dolby E-AC-3"
            mime.contains("ac3", true) -> "AC-3"
            mime.contains("raw", true) || mime.contains("wav", true) -> "PCM"
            mime.isNotBlank() -> mime.substringAfter('/').uppercase()
            else -> ""
        }
        val depth = when (format?.pcmEncoding) {
            C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 24
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN, C.ENCODING_PCM_FLOAT -> 32
            C.ENCODING_PCM_16BIT, C.ENCODING_PCM_16BIT_BIG_ENDIAN -> 16
            else -> if (codec == "FLAC" || codec == "ALAC") 16 else 0
        }
        val rate = (format?.sampleRate ?: 0).coerceAtLeast(0)
        val ch = (format?.channelCount ?: 0).coerceAtLeast(0)
        val br = when {
            (format?.bitrate ?: -1) > 0 -> format!!.bitrate / 1000
            codec == "FLAC" && rate > 0 && depth > 0 && ch > 0 -> (rate * depth * ch * 6) / 10_000
            else -> 0
        }
        current.value = NerdStatsSnapshot(
            sourceLabel = sourceLabel,
            codec = codec,
            sampleRateHz = rate,
            channels = ch,
            bitDepth = depth,
            bitrateKbps = br,
            offloadActive = offload,
            float32Output = BitChordAudioPrefs.outputFloat32,
            dspSummary = activeDspSummary(),
            trackUri = trackUri,
        )
    }

    fun updateWebEngine(sourceLabel: String, trackUri: String) {
        current.value = NerdStatsSnapshot(
            sourceLabel = sourceLabel.ifBlank { "Web Engine" },
            codec = if (sourceLabel.contains("YouTube", true)) "Opus" else "Vorbis / AAC",
            sampleRateHz = 48_000,
            channels = 2,
            bitDepth = 0,
            bitrateKbps = 0,
            offloadActive = false,
            float32Output = false,
            dspSummary = "Account Stream",
            trackUri = trackUri,
        )
    }

    fun activeDspStages(): List<String> {
        if (BitPerfectOutput.status.value.active) return emptyList()
        val stages = mutableListOf<String>()
        if (Equalizer.current?.flat == false) stages += "EQ"
        if (BitChordAudioPrefs.isKaraokeProcessingActive()) stages += "Karaoke"
        if ((Spatial.current ?: 1f) > 1f) {
            stages += if (BitChordAudioPrefs.spatialCrossfeedVolatile) "Spatial+Crossfeed" else "Spatial"
        }
        if (LoudnessSpeakerGate.effectiveNormalizationActive()) stages += "Sound Check"
        if (abs(StereoBalance.current) >= 0.01f) stages += "Balance"
        if (runCatching { com.music.spotui.automix.AutoMix.on }.getOrDefault(false)) stages += "AutoMix"
        return stages
    }

    fun activeDspSummary(): String {
        val bp = BitPerfectOutput.status.value
        if (bp.active) {
            return when {
                bp.verified -> "Bit-Perfect Verified"
                bp.dacLimited -> "Sinc DAC Fit"
                else -> "Bit-Perfect Direct"
            }
        }
        val stages = activeDspStages()
        return if (stages.isEmpty()) "Bit-exact" else stages.joinToString("+")
    }
}
