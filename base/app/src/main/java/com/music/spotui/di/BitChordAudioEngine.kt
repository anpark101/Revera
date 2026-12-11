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
        am.registerAudioDeviceCallback(
            object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                    LoudnessSpeakerGate.updateFromAudioManager(context)
                    updateUsbDevice(am)
                    refresh()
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

    fun activeDspSummary(): String {
        val stages = mutableListOf<String>()
        if (Equalizer.current?.flat == false) stages += "EQ"
        if ((Spatial.current ?: 1f) > 1f) stages += "Spatial"
        if (LoudnessSpeakerGate.effectiveNormalizationActive()) stages += "Sound Check"
        if (abs(StereoBalance.current) >= 0.01f) stages += "Balance"
        if (runCatching { com.music.spotui.automix.AutoMix.on }.getOrDefault(false)) stages += "AutoMix"
        return if (stages.isEmpty()) "Bit-exact" else stages.joinToString("+")
    }
}
