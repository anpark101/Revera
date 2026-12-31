/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * playback/audio/bitperfect/, data/sources/DeviceCodecs.kt, AudioOutputPolicy.kt,
 * and AudioOutputStatus.kt (v1.12).
 * Integrated for Revera (Media3 1.8.0 ForwardingAudioSink + pure-Kotlin USB UAC1/UAC2 control).
 */
package com.music.spotui.di

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.media.AudioAttributes as PlatformAudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.media.AudioTrack
import android.media.MediaCodecList
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Immutable
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import com.music.spotui.data.preferences.BitChordAudioPrefs
import com.music.spotui.data.preferences.BitPerfectMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Hardware codec capability probe for Dolby Atmos (`audio/eac3-joc`, `audio/eac3`).
 * Cached lazily once per process, matching BitChord's `DeviceCodecs`.
 */
object DeviceCodecs {
    private val atmosMimes = listOf("audio/eac3-joc", "audio/eac3")

    val playsDolbyAtmos: Boolean by lazy {
        atmosMimes.any(::hasDecoderFor)
    }

    /** True when hardware decodes Atmos, user enabled Dolby Atmos, and Bit-Perfect is not holding exclusive PCM. */
    val atmosWanted: Boolean
        get() = playsDolbyAtmos && BitChordAudioPrefs.dolbyAtmos && !BitPerfectOutput.status.value.active

    @OptIn(UnstableApi::class)
    private fun hasDecoderFor(mimeType: String): Boolean {
        val viaMedia3 = runCatching {
            MediaCodecUtil.getDecoderInfos(mimeType, /* secure = */ false, /* tunneling = */ false).isNotEmpty()
        }.getOrNull()
        if (viaMedia3 != null) return viaMedia3
        return runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
                !info.isEncoder && info.supportedTypes.any { it.equals(mimeType, ignoreCase = true) }
            }
        }.getOrDefault(false)
    }
}

/**
 * Sample-accurate integer PCM packing & Media3 float-from-24-bit lossless reconstruction.
 */
object BitPerfectPcm {
    private const val FLOAT_FROM_24_STEP = 1.0 / (1 shl 23)
    private const val FLOAT_FROM_24_NEG = 1.0 / 0x80000000L.toDouble()
    private const val FLOAT_FROM_24_POS = 1.0 / 0x7FFFFFFFL.toDouble()

    fun sourceBits(encoding: Int): Int? = when (encoding) {
        C.ENCODING_PCM_16BIT, C.ENCODING_PCM_16BIT_BIG_ENDIAN -> 16
        C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 24
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN -> 32
        C.ENCODING_PCM_FLOAT -> 24
        else -> null
    }

    fun bytesPerSample(encoding: Int): Int = when (encoding) {
        C.ENCODING_PCM_16BIT, C.ENCODING_PCM_16BIT_BIG_ENDIAN -> 2
        C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 3
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN, C.ENCODING_PCM_FLOAT -> 4
        else -> throw IllegalArgumentException("Unsupported PCM encoding: $encoding")
    }

    fun byteOrder(encoding: Int): ByteOrder = when (encoding) {
        C.ENCODING_PCM_16BIT_BIG_ENDIAN,
        C.ENCODING_PCM_24BIT_BIG_ENDIAN,
        C.ENCODING_PCM_32BIT_BIG_ENDIAN,
        -> ByteOrder.BIG_ENDIAN
        else -> ByteOrder.LITTLE_ENDIAN
    }

    /** Reads one sample normalized to `[-1.0, 1.0)`. */
    fun readNormalized(input: ByteBuffer, encoding: Int): Double = when (encoding) {
        C.ENCODING_PCM_16BIT, C.ENCODING_PCM_16BIT_BIG_ENDIAN ->
            input.short.toDouble() / 32768.0
        C.ENCODING_PCM_24BIT -> {
            val b0 = input.get().toInt() and 0xFF
            val b1 = input.get().toInt() and 0xFF
            val b2 = input.get().toInt()
            val v = b0 or (b1 shl 8) or (b2 shl 16)
            v.toDouble() / (1 shl 23).toDouble()
        }
        C.ENCODING_PCM_24BIT_BIG_ENDIAN -> {
            val b2 = input.get().toInt()
            val b1 = input.get().toInt() and 0xFF
            val b0 = input.get().toInt() and 0xFF
            val v = b0 or (b1 shl 8) or (b2 shl 16)
            v.toDouble() / (1 shl 23).toDouble()
        }
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN ->
            input.int.toDouble() / 2147483648.0
        C.ENCODING_PCM_FLOAT ->
            input.float.toDouble().coerceIn(-1.0, 0.99999994)
        else -> 0.0
    }

    /** Writes a MSB-aligned 32-bit signed integer into a 16-, 24-, or 32-bit little-endian container. */
    fun putSample(output: ByteBuffer, sample32: Int, containerBits: Int) {
        when (containerBits) {
            16 -> output.putShort((sample32 shr 16).toShort())
            24 -> {
                val s24 = sample32 shr 8
                output.put((s24 and 0xFF).toByte())
                output.put(((s24 shr 8) and 0xFF).toByte())
                output.put(((s24 shr 16) and 0xFF).toByte())
            }
            else -> output.putInt(sample32)
        }
    }

    /**
     * Converts frames from [input] into [output] at [containerBits] without gain scaling.
     * Returns `true` when every converted sample is mathematically bit-exact.
     */
    fun convert(
        input: ByteBuffer,
        encoding: Int,
        channels: Int,
        containerBits: Int,
        output: ByteBuffer,
    ): Boolean {
        val inBytes = bytesPerSample(encoding) * channels
        val outBytes = (containerBits / 8) * channels
        input.order(byteOrder(encoding))
        output.order(ByteOrder.LITTLE_ENDIAN)
        var allExact = true
        while (input.remaining() >= inBytes && output.remaining() >= outBytes) {
            for (ch in 0 until channels) {
                when (encoding) {
                    C.ENCODING_PCM_16BIT, C.ENCODING_PCM_16BIT_BIG_ENDIAN -> {
                        val s32 = input.short.toInt() shl 16
                        putSample(output, s32, containerBits)
                    }
                    C.ENCODING_PCM_24BIT -> {
                        val b0 = input.get().toInt() and 0xFF
                        val b1 = input.get().toInt() and 0xFF
                        val b2 = input.get().toInt()
                        val s32 = (b0 or (b1 shl 8) or (b2 shl 16)) shl 8
                        if (containerBits < 24) allExact = false
                        putSample(output, s32, containerBits)
                    }
                    C.ENCODING_PCM_24BIT_BIG_ENDIAN -> {
                        val b2 = input.get().toInt()
                        val b1 = input.get().toInt() and 0xFF
                        val b0 = input.get().toInt() and 0xFF
                        val s32 = (b0 or (b1 shl 8) or (b2 shl 16)) shl 8
                        if (containerBits < 24) allExact = false
                        putSample(output, s32, containerBits)
                    }
                    C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN -> {
                        val s32 = input.int
                        if (containerBits < 32 && (s32 and ((1 shl (32 - containerBits)) - 1)) != 0) {
                            allExact = false
                        }
                        putSample(output, s32, containerBits)
                    }
                    C.ENCODING_PCM_FLOAT -> {
                        val f = input.float
                        val reconstructed24 = reconstructInt24FromFloat(f)
                        if (reconstructed24 != null && containerBits >= 24) {
                            putSample(output, reconstructed24 shl 8, containerBits)
                        } else {
                            allExact = false
                            val clamped = f.toDouble().coerceIn(-1.0, 0.9999999)
                            val s32 = (clamped * 2147483647.0).roundToInt()
                            putSample(output, s32, containerBits)
                        }
                    }
                }
            }
        }
        return allExact
    }

    /**
     * Media3's FLAC/ALAC decoders emit 24-bit integer audio as float (`n / 2^23` or `n / 0x7FFFFFFF`).
     * Reconstructs the exact original 24-bit signed integer when [f] sits on either lattice.
     */
    internal fun reconstructInt24FromFloat(f: Float): Int? {
        if (!f.isFinite()) return null
        if (f == 0f) return 0
        val d = f.toDouble()
        if (d < -1.0 || d > 1.0) return null
        val candPow2 = (d * (1 shl 23)).roundToInt()
        if (candPow2 in -8_388_608..8_388_607 && (candPow2 * FLOAT_FROM_24_STEP).toFloat() == f) {
            return candPow2
        }
        val scale = if (f < 0f) 0x80000000L.toDouble() else 0x7FFFFFFFL.toDouble()
        val cand32 = ((d * scale) / 256.0).roundToInt()
        if (cand32 in -8_388_608..8_388_607) {
            val step = if (cand32 < 0) FLOAT_FROM_24_NEG else FLOAT_FROM_24_POS
            if (((cand32 shl 8).toDouble() * step).toFloat() == f) return cand32
        }
        return null
    }
}

/**
 * Polyphase 64-zero-crossing Kaiser-windowed sinc resampler + deterministic TPDF dither
 * for fitting high-rate/high-depth tracks to limited DACs without Android's system mixer.
 */
class DacFormatConverter(
    private val encoding: Int,
    private val channels: Int,
    inputRate: Int,
    outputRate: Int,
    validBits: Int,
    private val containerBits: Int,
) {
    private val inFrameBytes = BitPerfectPcm.bytesPerSample(encoding) * channels
    private val outFrameBytes = (containerBits / 8) * channels
    private val resampler = if (inputRate != outputRate) Resampler(inputRate, outputRate, channels) else null
    private val frame = DoubleArray(channels)
    private val random = Random(0)
    private val scale = (1L shl (validBits - 1)).toDouble()
    private val leftShift = 32 - validBits

    fun process(input: ByteBuffer, output: ByteBuffer) {
        input.order(BitPerfectPcm.byteOrder(encoding))
        output.order(ByteOrder.LITTLE_ENDIAN)
        val r = resampler
        if (r == null) {
            while (input.remaining() >= inFrameBytes && output.remaining() >= outFrameBytes) {
                readFrame(input)
                writeFrame(output)
            }
            return
        }
        while (true) {
            while (r.ready) {
                if (output.remaining() < outFrameBytes) return
                r.pull(frame)
                writeFrame(output)
            }
            if (input.remaining() < inFrameBytes) return
            readFrame(input)
            r.push(frame)
        }
    }

    fun drain(output: ByteBuffer): Boolean {
        val r = resampler ?: return true
        output.order(ByteOrder.LITTLE_ENDIAN)
        while (!r.drained) {
            while (!r.ready) r.pushSilence()
            if (output.remaining() < outFrameBytes) return false
            r.pull(frame)
            writeFrame(output)
        }
        return true
    }

    fun reset() {
        resampler?.reset()
    }

    private fun readFrame(input: ByteBuffer) {
        for (c in 0 until channels) frame[c] = BitPerfectPcm.readNormalized(input, encoding)
    }

    private fun writeFrame(output: ByteBuffer) {
        for (c in 0 until channels) {
            val s = frame[c]
            val scaled = if (s == 0.0) 0.0 else s * scale + random.nextDouble() - random.nextDouble()
            val rounded = floor(scaled + 0.5).coerceIn(-scale, scale - 1.0)
            BitPerfectPcm.putSample(output, (rounded.toLong() shl leftShift).toInt(), containerBits)
        }
    }

    private class Resampler(inputRate: Int, outputRate: Int, private val channels: Int) {
        private val div = gcd(inputRate, outputRate)
        private val up = outputRate / div
        private val down = inputRate / div
        private val halfTaps = ceil(ZERO_CROSSINGS * maxOf(1.0, down.toDouble() / up)).toInt()
        private val taps = halfTaps * 2
        private val table = buildTable()
        private val history = DoubleArray(taps * 2 * channels)
        private var filled = 0
        private var start = 0
        private var phase = 0
        private var pushed = 0L
        private var pulled = 0L

        init {
            reset()
        }

        val ready: Boolean get() = start + taps <= filled
        val drained: Boolean get() = pulled >= (pushed * up + down - 1) / down

        fun push(frame: DoubleArray) {
            pushed++
            makeRoom()
            frame.copyInto(history, filled * channels)
            filled++
        }

        fun pushSilence() {
            makeRoom()
            history.fill(0.0, filled * channels, (filled + 1) * channels)
            filled++
        }

        fun pull(into: DoubleArray) {
            val row = phase * taps
            for (c in 0 until channels) {
                var sum = 0.0
                var at = start * channels + c
                for (tap in 0 until taps) {
                    sum += table[row + tap] * history[at]
                    at += channels
                }
                into[c] = sum * HEADROOM
            }
            phase += down
            start += phase / up
            phase %= up
            pulled++
        }

        fun reset() {
            history.fill(0.0)
            filled = halfTaps - 1
            start = 0
            phase = 0
            pushed = 0L
            pulled = 0L
        }

        private fun makeRoom() {
            if ((filled + 1) * channels <= history.size) return
            history.copyInto(history, 0, start * channels, filled * channels)
            filled -= start
            start = 0
        }

        private fun buildTable(): DoubleArray {
            val res = DoubleArray(up * taps)
            val cutoff = 0.5 * CUTOFF * min(1.0, up.toDouble() / down)
            val winDiv = besselI0(KAISER_BETA)
            for (row in 0 until up) {
                val offset = row.toDouble() / up
                var sum = 0.0
                for (tap in 0 until taps) {
                    val dist = offset - (tap - (halfTaps - 1))
                    val pos = dist / halfTaps
                    val win = besselI0(KAISER_BETA * sqrt(maxOf(0.0, 1.0 - pos * pos))) / winDiv
                    val v = sinc(2.0 * cutoff * dist) * win
                    res[row * taps + tap] = v
                    sum += v
                }
                for (tap in 0 until taps) res[row * taps + tap] /= sum
            }
            return res
        }

        private fun sinc(x: Double): Double = if (x == 0.0) 1.0 else sin(PI * x) / (PI * x)

        private fun besselI0(x: Double): Double {
            var sum = 1.0
            var term = 1.0
            var k = 1
            while (term > sum * 1e-12) {
                term *= (x / (2 * k)) * (x / (2 * k))
                sum += term
                k++
            }
            return sum
        }
    }

    companion object {
        private const val ZERO_CROSSINGS = 64
        private const val CUTOFF = 0.96
        private const val KAISER_BETA = 10.06
        private const val HEADROOM = 0.891
        private const val MAX_FILTER_PHASES = 4096

        fun canResample(inputRate: Int, outputRate: Int): Boolean =
            inputRate > 0 && outputRate > 0 && outputRate / gcd(inputRate, outputRate) <= MAX_FILTER_PHASES

        private tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
    }
}

/**
 * Hardware USB Audio Class (UAC1 / UAC2) Feature Unit volume control in signed 1/256 dB,
 * keeping digital audio samples completely unscaled on USB DACs.
 */
object DacVolume {
    const val FLOOR_DB = -80.0
    const val STEPS = 16

    fun usableFloor(minDb: Double, maxDb: Double): Double =
        minDb.coerceAtLeast(FLOOR_DB).coerceAtMost(maxDb)

    fun dbForFraction(fraction: Float, minDb: Double, maxDb: Double): Double {
        val f = fraction.coerceIn(0f, 1f).toDouble()
        val lo = usableFloor(minDb, maxDb)
        return lo + (maxDb - lo) * f
    }

    fun fractionForDb(db: Double, minDb: Double, maxDb: Double): Float {
        val lo = usableFloor(minDb, maxDb)
        val span = maxDb - lo
        if (span <= 0.0) return 1f
        return ((db - lo) / span).toFloat().coerceIn(0f, 1f)
    }

    fun stableSerialKey(serialNumber: String?): String? =
        serialNumber?.trim()?.takeIf { it.isNotEmpty() }?.let { "serial:$it" }
}

internal object UsbHardwareVolume {
    data class FeatureUnit(
        val unitId: Int,
        val interfaceNumber: Int,
        val uac2: Boolean,
        val channels: List<Int>,
    )

    data class Range(
        val minDb: Double,
        val maxDb: Double,
        val currentDb: Double,
    )

    /** Inspects raw USB descriptors for a playback Feature Unit supporting hardware volume. */
    fun findPlaybackFeatureUnit(raw: ByteArray?): FeatureUnit? {
        val bytes = raw ?: return null
        var activeAudioControl = false
        var ifaceNum = 0
        var uac2 = false
        var offset = 0
        while (offset + 2 <= bytes.size) {
            val len = bytes[offset].toInt() and 0xFF
            if (len < 2 || offset + len > bytes.size) break
            val type = bytes[offset + 1].toInt() and 0xFF
            if (type == 0x04 && len >= 9) {
                // Interface descriptor: class 1 = Audio, subclass 1 = AudioControl
                ifaceNum = bytes[offset + 2].toInt() and 0xFF
                val cls = bytes[offset + 5].toInt() and 0xFF
                val sub = bytes[offset + 6].toInt() and 0xFF
                val proto = bytes[offset + 7].toInt() and 0xFF
                activeAudioControl = (cls == UsbConstants.USB_CLASS_AUDIO && sub == 0x01)
                uac2 = proto == 0x20
            } else if (activeAudioControl && type == 0x24 && len >= 6) {
                val subtype = bytes[offset + 2].toInt() and 0xFF
                if (subtype == 0x06) {
                    // Feature Unit descriptor
                    val unitId = bytes[offset + 3].toInt() and 0xFF
                    if (uac2 && len >= 10) {
                        val ch = mutableListOf<Int>()
                        val count = (len - 6) / 4
                        for (i in 0 until count) {
                            val bma = readLe32(bytes, offset + 6 + i * 4)
                            // UAC2 bits 2..3 = Volume Control (0b11 = host programmable)
                            if (((bma shr 2) and 0x03) == 0x03) ch += i
                        }
                        if (ch.isNotEmpty()) return FeatureUnit(unitId, ifaceNum, true, ch)
                    } else if (!uac2 && len >= 7) {
                        val controlSize = (bytes[offset + 5].toInt() and 0xFF).coerceAtLeast(1)
                        val count = (len - 7) / controlSize
                        val ch = mutableListOf<Int>()
                        for (i in 0 until count) {
                            val bma = bytes[offset + 6 + i * controlSize].toInt() and 0xFF
                            // UAC1 bit 1 = Volume Control
                            if ((bma and 0x02) != 0) ch += i
                        }
                        if (ch.isNotEmpty()) return FeatureUnit(unitId, ifaceNum, false, ch)
                    }
                }
            }
            offset += len
        }
        return null
    }

    fun readRange(conn: UsbDeviceConnection, fu: FeatureUnit): Range? = runCatching {
        val ch = fu.channels.firstOrNull() ?: 0
        val wValue = (0x02 shl 8) or ch // VOLUME_CONTROL = 0x02
        val wIndex = (fu.unitId shl 8) or fu.interfaceNumber
        if (fu.uac2) {
            // UAC2 GET_RANGE (bRequest = 0x02), returns wNumSubRanges + (wMIN, wMAX, wRES)
            val rangeBuf = ByteArray(8)
            val r = conn.controlTransfer(0xA1, 0x02, wValue, wIndex, rangeBuf, rangeBuf.size, 500)
            if (r < 6) return null
            val minRaw = readSignedLe16(rangeBuf, 2)
            val maxRaw = readSignedLe16(rangeBuf, 4)
            val curBuf = ByteArray(2)
            val rc = conn.controlTransfer(0xA1, 0x01, wValue, wIndex, curBuf, 2, 500)
            val curRaw = if (rc >= 2) readSignedLe16(curBuf, 0) else maxRaw
            Range(minRaw / 256.0, maxRaw / 256.0, curRaw / 256.0)
        } else {
            // UAC1 GET_MIN (0x82), GET_MAX (0x83), GET_CUR (0x81)
            val buf = ByteArray(2)
            if (conn.controlTransfer(0xA1, 0x82, wValue, wIndex, buf, 2, 500) < 2) return null
            val minRaw = readSignedLe16(buf, 0)
            if (conn.controlTransfer(0xA1, 0x83, wValue, wIndex, buf, 2, 500) < 2) return null
            val maxRaw = readSignedLe16(buf, 0)
            val curRaw = if (conn.controlTransfer(0xA1, 0x81, wValue, wIndex, buf, 2, 500) >= 2) {
                readSignedLe16(buf, 0)
            } else {
                maxRaw
            }
            Range(minRaw / 256.0, maxRaw / 256.0, curRaw / 256.0)
        }
    }.getOrNull()

    fun setVolumeDb(conn: UsbDeviceConnection, fu: FeatureUnit, targetDb: Double): Boolean = runCatching {
        val raw = (targetDb * 256.0).roundToInt().coerceIn(-32768, 32767)
        val payload = byteArrayOf((raw and 0xFF).toByte(), ((raw shr 8) and 0xFF).toByte())
        val req = if (fu.uac2) 0x01 else 0x01 // SET_CUR = 0x01 in both UAC1 & UAC2
        val wIndex = (fu.unitId shl 8) or fu.interfaceNumber
        var ok = false
        for (ch in fu.channels) {
            val wValue = (0x02 shl 8) or ch
            val n = conn.controlTransfer(0x21, req, wValue, wIndex, payload, 2, 400)
            if (n >= 2) ok = true
        }
        ok
    }.getOrDefault(false)

    private fun readSignedLe16(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) or (b[off + 1].toInt() shl 8)).toShort().toInt()

    private fun readLe32(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or
            ((b[off + 3].toInt() and 0xFF) shl 24)
}

/**
 * Pure verdict helper mirrored from BitChord's `AudioPipelineDialog.kt` so UI and unit tests
 * share identical bit-exactness reasoning.
 */
fun bitExactVerdict(
    bitPerfectActive: Boolean,
    bitPerfectExact: Boolean,
    bitPerfectVerified: Boolean,
    dacLimited: Boolean,
    resampledBySystem: Boolean,
    activeDspStages: List<String>,
): Pair<Boolean, String> = when {
    bitPerfectActive && bitPerfectExact && bitPerfectVerified ->
        true to "Bit-Perfect Verified — untouched integer PCM delivered directly to hardware"
    bitPerfectActive && bitPerfectExact ->
        true to "Bit-Exact Direct Path — unscaled native-rate PCM bypassing DSP"
    bitPerfectActive && dacLimited ->
        false to "Kaiser-Windowed Sinc Converted — adapted to DAC's supported rate/depth with TPDF dither"
    activeDspStages.isNotEmpty() ->
        false to "DSP Active (${activeDspStages.joinToString(", ")})"
    resampledBySystem ->
        false to "System Mixer Active — Android may resample to hardware mixer rate"
    else ->
        true to "Clean PCM Path — all software DSP stages bypassed"
}

/**
 * Live Bit-Perfect Output coordinator, USB DAC hardware volume controller, and transport factory.
 */
object BitPerfectOutput {
    private const val TAG = "BitPerfectOutput"
    private const val ACTION_USB_PERMISSION = "app.revera.USB_BIT_PERFECT_PERMISSION"
    private const val PREF_USB_VOL = "revera_usb_dac_volumes"

    @Immutable
    data class Status(
        val mode: BitPerfectMode = BitPerfectMode.OFF,
        val active: Boolean = false,
        val driver: String = "",
        val deviceName: String = "",
        val sampleRateHz: Int = 0,
        val outputBits: Int = 0,
        val sourceRateHz: Int = 0,
        val sourceBits: Int = 0,
        val exact: Boolean = false,
        val verified: Boolean = false,
        val dacLimited: Boolean = false,
        val fallbackReason: String? = null,
        val dacVolumeAvailable: Boolean = false,
        val dacVolumeDb: Double = 0.0,
        val dacMinDb: Double = -60.0,
        val dacMaxDb: Double = 0.0,
    )

    private val _status = MutableStateFlow(Status(mode = BitChordAudioPrefs.bitPerfectModeVolatile))
    val status: StateFlow<Status> = _status.asStateFlow()

    val bypassesSoftwareDsp: Boolean
        get() = _status.value.active

    private var initialized = false
    private var usbConn: UsbDeviceConnection? = null
    private var usbFeatureUnit: UsbHardwareVolume.FeatureUnit? = null
    private var usbSerialKey: String? = null

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        val app = context.applicationContext
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(ACTION_USB_PERMISSION)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                when (intent.action) {
                    UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                        closeUsbControl()
                        refreshProbe(app)
                        runCatching { LocalPlayer.rebuildForOutputMode() }
                    }
                    UsbManager.ACTION_USB_DEVICE_ATTACHED, ACTION_USB_PERMISSION -> {
                        refreshProbe(app)
                        if (BitChordAudioPrefs.bitPerfectModeVolatile != BitPerfectMode.OFF) {
                            runCatching { LocalPlayer.rebuildForOutputMode() }
                        }
                    }
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            app.registerReceiver(receiver, filter)
        }
        refreshProbe(app)
    }

    fun onModeChanged(context: Context, mode: BitPerfectMode) {
        init(context)
        if (mode == BitPerfectMode.OFF) {
            closeUsbControl()
            _status.value = Status(mode = BitPerfectMode.OFF)
            return
        }
        if (mode == BitPerfectMode.USB_DIRECT) {
            requestUsbPermissionIfNeeded(context.applicationContext)
        }
        refreshProbe(context.applicationContext)
    }

    fun setHardwareVolumeFraction(context: Context, fraction: Float) {
        val cur = _status.value
        val conn = usbConn ?: return
        val fu = usbFeatureUnit ?: return
        if (!cur.dacVolumeAvailable) return
        val db = DacVolume.dbForFraction(fraction, cur.dacMinDb, cur.dacMaxDb)
        if (UsbHardwareVolume.setVolumeDb(conn, fu, db)) {
            _status.value = cur.copy(dacVolumeDb = db)
            usbSerialKey?.let { key ->
                context.applicationContext.getSharedPreferences(PREF_USB_VOL, Context.MODE_PRIVATE)
                    .edit().putFloat(key, db.toFloat()).apply()
            }
        }
    }

    fun stepHardwareVolume(context: Context, deltaSteps: Int) {
        val cur = _status.value
        if (!cur.dacVolumeAvailable) return
        val curFrac = DacVolume.fractionForDb(cur.dacVolumeDb, cur.dacMinDb, cur.dacMaxDb)
        val nextFrac = (curFrac + deltaSteps.toFloat() / DacVolume.STEPS.toFloat()).coerceIn(0f, 1f)
        setHardwareVolumeFraction(context, nextFrac)
    }

    private fun closeUsbControl() {
        runCatching { usbConn?.close() }
        usbConn = null
        usbFeatureUnit = null
        usbSerialKey = null
    }

    private fun findUsbAudioHardware(usbManager: UsbManager): UsbDevice? =
        usbManager.deviceList.values.firstOrNull { dev ->
            (0 until dev.interfaceCount).any { idx ->
                dev.getInterface(idx).interfaceClass == UsbConstants.USB_CLASS_AUDIO
            }
        }

    private fun requestUsbPermissionIfNeeded(context: Context) {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return
        val device = findUsbAudioHardware(usbManager) ?: return
        if (usbManager.hasPermission(device)) return
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
        val pi = PendingIntent.getBroadcast(context, 0, Intent(ACTION_USB_PERMISSION).setPackage(context.packageName), flags)
        runCatching { usbManager.requestPermission(device, pi) }
    }

    internal fun refreshProbe(context: Context) {
        val mode = BitChordAudioPrefs.bitPerfectModeVolatile
        if (mode == BitPerfectMode.OFF) {
            _status.value = Status(mode = BitPerfectMode.OFF)
            return
        }
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val target = selectOutputDevice(am, mode)
        if (target == null) {
            val need = when (mode) {
                BitPerfectMode.DAP_EXCLUSIVE -> "Connect wired headphones / line-out DAC"
                BitPerfectMode.USB_DIRECT, BitPerfectMode.USB_ANDROID -> "Connect a USB DAC"
                BitPerfectMode.OFF -> null
            }
            _status.value = Status(mode = mode, active = false, fallbackReason = need)
            return
        }

        var volAvail = false
        var minDb = -60.0
        var maxDb = 0.0
        var curDb = 0.0

        if (mode == BitPerfectMode.USB_DIRECT) {
            val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager
            val usbDev = usbManager?.let(::findUsbAudioHardware)
            if (usbManager != null && usbDev != null) {
                if (!usbManager.hasPermission(usbDev)) {
                    requestUsbPermissionIfNeeded(context)
                } else {
                    closeUsbControl()
                    val conn = runCatching { usbManager.openDevice(usbDev) }.getOrNull()
                    if (conn != null) {
                        val fu = UsbHardwareVolume.findPlaybackFeatureUnit(conn.rawDescriptors)
                        val range = fu?.let { UsbHardwareVolume.readRange(conn, it) }
                        if (fu != null && range != null && range.maxDb > range.minDb) {
                            usbConn = conn
                            usbFeatureUnit = fu
                            val serial = runCatching { usbDev.serialNumber }.getOrNull()
                            usbSerialKey = DacVolume.stableSerialKey(serial)
                            val saved = usbSerialKey?.let { key ->
                                val p = context.getSharedPreferences(PREF_USB_VOL, Context.MODE_PRIVATE)
                                if (p.contains(key)) p.getFloat(key, range.currentDb.toFloat()).toDouble() else null
                            }
                            val safeInitial = (saved ?: range.currentDb).coerceIn(range.minDb, minOf(range.maxDb, -6.0))
                            UsbHardwareVolume.setVolumeDb(conn, fu, safeInitial)
                            volAvail = true
                            minDb = range.minDb
                            maxDb = range.maxDb
                            curDb = safeInitial
                        } else {
                            conn.close()
                        }
                    }
                }
            }
        }

        _status.value = _status.value.copy(
            mode = mode,
            deviceName = target.productName?.toString().orEmpty().ifBlank { defaultDeviceLabel(target) },
            dacVolumeAvailable = volAvail,
            dacMinDb = minDb,
            dacMaxDb = maxDb,
            dacVolumeDb = curDb,
            fallbackReason = if (mode == BitPerfectMode.USB_DIRECT && !volAvail && !BitChordAudioPrefs.usbAllowFixedVolumeVolatile) {
                "USB DAC lacks hardware volume — enable Fixed-Volume USB DACs if using an external amp"
            } else {
                null
            },
        )
    }

    internal fun publishActive(next: Status) {
        val cur = _status.value
        _status.value = next.copy(
            dacVolumeAvailable = cur.dacVolumeAvailable,
            dacVolumeDb = cur.dacVolumeDb,
            dacMinDb = cur.dacMinDb,
            dacMaxDb = cur.dacMaxDb,
        )
    }

    internal fun publishInactive(reason: String? = null) {
        val cur = _status.value
        _status.value = cur.copy(
            mode = BitChordAudioPrefs.bitPerfectModeVolatile,
            active = false,
            driver = "",
            sampleRateHz = 0,
            outputBits = 0,
            sourceRateHz = 0,
            sourceBits = 0,
            exact = false,
            verified = false,
            dacLimited = false,
            fallbackReason = reason,
        )
    }

    internal fun selectOutputDevice(am: AudioManager, mode: BitPerfectMode): AudioDeviceInfo? {
        val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        return when (mode) {
            BitPerfectMode.OFF -> null
            BitPerfectMode.USB_DIRECT, BitPerfectMode.USB_ANDROID -> outputs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                    it.type == AudioDeviceInfo.TYPE_USB_ACCESSORY
            }
            BitPerfectMode.DAP_EXCLUSIVE -> outputs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_LINE_ANALOG ||
                    it.type == AudioDeviceInfo.TYPE_LINE_DIGITAL
            }
        }
    }

    internal fun defaultDeviceLabel(device: AudioDeviceInfo): String = when (device.type) {
        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "USB DAC"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired Headphones"
        AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL -> "Line Out DAC"
        else -> "Audio Output"
    }
}

internal class BitPerfectTransportHandle(
    val track: AudioTrack,
    val driverLabel: String,
    val deviceName: String,
    val sampleRate: Int,
    val channels: Int,
    val containerBits: Int,
    val validBits: Int,
    val verifiedBitPerfect: Boolean,
    private val cleanupMixer: (() -> Unit)? = null,
) {
    private var wrapCount = 0L
    private var lastRawHead = 0L

    fun play() {
        track.play()
    }

    fun pause() {
        track.pause()
    }

    fun stop() {
        runCatching { track.stop() }
    }

    fun write(buffer: ByteBuffer): Int {
        if (!buffer.hasRemaining()) return 0
        val n = track.write(buffer, buffer.remaining(), AudioTrack.WRITE_NON_BLOCKING)
        if (n < 0) throw IllegalStateException("AudioTrack write error: $n")
        return n
    }

    fun playedFrames(): Long {
        val raw = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
        if (raw < lastRawHead) wrapCount++
        lastRawHead = raw
        return (wrapCount shl 32) + raw
    }

    fun release() {
        runCatching { track.pause() }
        runCatching { track.flush() }
        runCatching { track.release() }
        runCatching { cleanupMixer?.invoke() }
    }
}

/**
 * Media3 1.8.0 [ForwardingAudioSink] that routes eligible lossless/PCM streams directly to
 * [BitPerfectTransportHandle] untouched (no float conversion, no 20 ms ramp, no software DSP),
 * and seamlessly falls back to [normal] (`DefaultAudioSink`) whenever Bit-Perfect is off,
 * unavailable for the current route, or unplugged mid-stream.
 */
@OptIn(UnstableApi::class)
class BitPerfectRoutingSink(
    private val context: Context,
    normal: AudioSink,
) : ForwardingAudioSink(normal) {

    private var listener: AudioSink.Listener? = null
    private var configuredFormat: Format? = null
    private var activeBitPerfect = false
    private var handle: BitPerfectTransportHandle? = null
    private var converter: DacFormatConverter? = null
    private var outputBuf: ByteBuffer = ByteBuffer.allocateDirect(0)

    private var playing = false
    private var playbackParams = PlaybackParameters.DEFAULT
    private var startMediaTimeUs = C.TIME_UNSET
    private var submittedInputFrames = 0L
    private var writtenOutputFrames = 0L
    private var endOfStream = false
    private var exactStream = true

    override fun setListener(listener: AudioSink.Listener) {
        this.listener = listener
        super.setListener(listener)
    }

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        playbackParams = playbackParameters
        super.setPlaybackParameters(playbackParameters)
    }

    private fun eligibleFormat(format: Format, outputChannelConfig: IntArray?): Boolean {
        val mode = BitChordAudioPrefs.bitPerfectModeVolatile
        if (mode == BitPerfectMode.OFF) return false
        if (com.music.spotui.automix.AutoMix.on || com.music.spotui.data.preferences.CrossfadePref.seconds > 0) return false
        if (playbackParams.speed != 1f || playbackParams.pitch != 1f) return false
        if (format.sampleMimeType != MimeTypes.AUDIO_RAW) return false
        if (format.encoderDelay > 0 || format.encoderPadding > 0) return false
        if (format.channelCount !in 1..2 || format.sampleRate <= 0) return false
        if (BitPerfectPcm.sourceBits(format.pcmEncoding) == null) return false
        if (outputChannelConfig != null && outputChannelConfig.withIndex().any { (i, v) -> i != v }) return false
        if (mode == BitPerfectMode.USB_ANDROID && Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return false
        }
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        val device = BitPerfectOutput.selectOutputDevice(am, mode) ?: return false
        if (mode == BitPerfectMode.USB_DIRECT &&
            !BitPerfectOutput.status.value.dacVolumeAvailable &&
            !BitChordAudioPrefs.usbAllowFixedVolumeVolatile
        ) {
            return false
        }
        return canNegotiateDevice(am, device, mode, format.sampleRate, format.channelCount, BitPerfectPcm.sourceBits(format.pcmEncoding) ?: 16)
    }

    override fun supportsFormat(format: Format): Boolean =
        eligibleFormat(format, null) || super.supportsFormat(format)

    override fun getFormatSupport(format: Format): Int =
        if (eligibleFormat(format, null)) AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY else super.getFormatSupport(format)

    override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannelConfig: IntArray?) {
        closeBitPerfect()
        configuredFormat = inputFormat
        if (eligibleFormat(inputFormat, outputChannelConfig)) {
            activeBitPerfect = true
            resetStreamState()
        } else {
            activeBitPerfect = false
            if (BitChordAudioPrefs.bitPerfectModeVolatile != BitPerfectMode.OFF) {
                BitPerfectOutput.refreshProbe(context)
            } else {
                BitPerfectOutput.publishInactive()
            }
            super.configure(inputFormat, specifiedBufferSize, outputChannelConfig)
        }
    }

    override fun play() {
        playing = true
        if (activeBitPerfect) {
            runCatching { handle?.play() }
        } else {
            super.play()
        }
    }

    override fun pause() {
        playing = false
        if (activeBitPerfect) {
            runCatching { handle?.pause() }
        } else {
            super.pause()
        }
    }

    override fun handleDiscontinuity() {
        if (activeBitPerfect) {
            startMediaTimeUs = C.TIME_UNSET
        } else {
            super.handleDiscontinuity()
        }
    }

    override fun handleBuffer(
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int,
    ): Boolean {
        if (!activeBitPerfect) {
            return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        }
        val fmt = configuredFormat ?: return true
        val opened = handle ?: runCatching { openTransport(fmt) }.getOrElse { err ->
            Log.w(TAG, "Bit-perfect open failed (${err.message}); falling back to DefaultAudioSink")
            fallbackToNormal(fmt)
            return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        }

        if (startMediaTimeUs == C.TIME_UNSET) {
            startMediaTimeUs = presentationTimeUs
        }

        try {
            if (outputBuf.hasRemaining()) {
                val w = opened.write(outputBuf)
                if (w > 0) writtenOutputFrames += w / ((opened.containerBits / 8) * opened.channels)
                if (playing) opened.play()
                if (outputBuf.hasRemaining()) return false
            }

            val inFrameBytes = BitPerfectPcm.bytesPerSample(fmt.pcmEncoding) * fmt.channelCount
            val outFrameBytes = (opened.containerBits / 8) * opened.channels
            while (buffer.remaining() >= inFrameBytes) {
                outputBuf.clear()
                val before = buffer.position()
                val conv = converter
                if (conv != null) {
                    conv.process(buffer, outputBuf)
                } else {
                    val ok = BitPerfectPcm.convert(
                        input = buffer,
                        encoding = fmt.pcmEncoding,
                        channels = fmt.channelCount,
                        containerBits = opened.containerBits,
                        output = outputBuf,
                    )
                    if (!ok && exactStream) {
                        exactStream = false
                        publishCurrentStatus(fmt, opened)
                    }
                }
                submittedInputFrames += (buffer.position() - before) / inFrameBytes
                outputBuf.flip()
                val written = opened.write(outputBuf)
                if (written > 0) writtenOutputFrames += written / outFrameBytes
                if (playing) opened.play()
                if (outputBuf.hasRemaining()) return false
            }
            return !buffer.hasRemaining()
        } catch (err: Throwable) {
            Log.w(TAG, "Bit-perfect write failed (${err.message}); falling back to DefaultAudioSink")
            fallbackToNormal(fmt)
            return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        }
    }

    override fun playToEndOfStream() {
        if (!activeBitPerfect) {
            super.playToEndOfStream()
            return
        }
        val opened = handle
        if (opened != null) {
            val conv = converter
            if (conv != null && !outputBuf.hasRemaining()) {
                outputBuf.clear()
                conv.drain(outputBuf)
                outputBuf.flip()
            }
            if (outputBuf.hasRemaining()) {
                val w = runCatching { opened.write(outputBuf) }.getOrDefault(0)
                if (w > 0) writtenOutputFrames += w / ((opened.containerBits / 8) * opened.channels)
            }
            if (!outputBuf.hasRemaining()) {
                opened.stop()
                endOfStream = true
            }
        } else {
            endOfStream = true
        }
    }

    override fun isEnded(): Boolean {
        if (!activeBitPerfect) return super.isEnded()
        val opened = handle ?: return endOfStream
        return endOfStream && !outputBuf.hasRemaining() && opened.playedFrames() >= writtenOutputFrames
    }

    override fun hasPendingData(): Boolean {
        if (!activeBitPerfect) return super.hasPendingData()
        val opened = handle ?: return false
        return outputBuf.hasRemaining() || opened.playedFrames() < writtenOutputFrames
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        if (!activeBitPerfect) return super.getCurrentPositionUs(sourceEnded)
        if (startMediaTimeUs == C.TIME_UNSET) return AudioSink.CURRENT_POSITION_NOT_SET
        val opened = handle ?: return startMediaTimeUs
        val playedUs = Util.sampleCountToDurationUs(opened.playedFrames(), opened.sampleRate)
        return startMediaTimeUs + playedUs
    }

    override fun flush() {
        if (activeBitPerfect) {
            runCatching { handle?.pause() }
            runCatching { handle?.track?.flush() }
            resetStreamState()
        } else {
            super.flush()
        }
    }

    override fun reset() {
        closeBitPerfect()
        activeBitPerfect = false
        configuredFormat = null
        BitPerfectOutput.publishInactive()
        super.reset()
    }

    override fun release() {
        closeBitPerfect()
        activeBitPerfect = false
        BitPerfectOutput.publishInactive()
        super.release()
    }

    private fun fallbackToNormal(fmt: Format) {
        closeBitPerfect()
        activeBitPerfect = false
        BitPerfectOutput.publishInactive("Direct DAC route unavailable; playing via Android AudioSink")
        super.configure(fmt, 0, null)
        if (playing) super.play()
    }

    private fun resetStreamState() {
        converter?.reset()
        outputBuf.clear().limit(0)
        startMediaTimeUs = C.TIME_UNSET
        submittedInputFrames = 0L
        writtenOutputFrames = 0L
        endOfStream = false
        exactStream = true
    }

    private fun closeBitPerfect() {
        handle?.release()
        handle = null
        converter = null
        outputBuf = ByteBuffer.allocateDirect(0)
    }

    private data class NegotiatedWire(
        val sampleRate: Int,
        val encoding: Int,
        val containerBits: Int,
        val validBits: Int,
        val verifiedMixerBypass: Boolean,
        val driverLabel: String,
        val mixerAttributes: Any? = null,
    )

    private fun canNegotiateDevice(
        am: AudioManager,
        device: AudioDeviceInfo,
        mode: BitPerfectMode,
        sourceRate: Int,
        channels: Int,
        sourceBits: Int,
    ): Boolean = negotiateWire(am, device, mode, sourceRate, channels, sourceBits) != null

    private fun negotiateWire(
        am: AudioManager,
        device: AudioDeviceInfo,
        mode: BitPerfectMode,
        sourceRate: Int,
        channels: Int,
        sourceBits: Int,
    ): NegotiatedWire? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            (mode == BitPerfectMode.USB_ANDROID || mode == BitPerfectMode.USB_DIRECT)
        ) {
            negotiateAndroid14BitPerfect(am, device, sourceRate, channels, sourceBits)?.let { return it }
            if (mode == BitPerfectMode.USB_ANDROID) return null
        }

        val devRates = device.sampleRates.filter { it > 0 }.sorted()
        val chosenRate = when {
            devRates.isEmpty() || sourceRate in devRates -> sourceRate
            BitChordAudioPrefs.convertForLimitedDacVolatile -> {
                val best = devRates.filter { DacFormatConverter.canResample(sourceRate, it) }
                    .maxByOrNull { rateScore(sourceRate, it) }
                best ?: return null
            }
            else -> return null
        }

        val encCandidates = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (sourceBits >= 32) add(Triple(AudioFormat.ENCODING_PCM_32BIT, 32, 32))
                if (sourceBits >= 24) {
                    add(Triple(AudioFormat.ENCODING_PCM_24BIT_PACKED, 24, 24))
                    add(Triple(AudioFormat.ENCODING_PCM_32BIT, 32, 24))
                }
            } else if (sourceBits >= 24) {
                add(Triple(AudioFormat.ENCODING_PCM_FLOAT, 32, sourceBits.coerceAtMost(32)))
            }
            add(Triple(AudioFormat.ENCODING_PCM_16BIT, 16, 16))
        }
        val devEncs = device.encodings.toSet()
        val chosenEnc = encCandidates.firstOrNull { (enc, _, _) ->
            devEncs.isEmpty() || enc in devEncs
        } ?: if (BitChordAudioPrefs.convertForLimitedDacVolatile) {
            Triple(AudioFormat.ENCODING_PCM_16BIT, 16, 16)
        } else {
            return null
        }

        if ((chosenRate != sourceRate || chosenEnc.third < sourceBits) && !BitChordAudioPrefs.convertForLimitedDacVolatile) {
            return null
        }

        val driver = when (mode) {
            BitPerfectMode.USB_DIRECT -> "USB Direct Track"
            BitPerfectMode.DAP_EXCLUSIVE -> "DAP Hi-Res Direct"
            BitPerfectMode.USB_ANDROID -> "Android 14 Bit-Perfect"
            BitPerfectMode.OFF -> "Standard"
        }
        return NegotiatedWire(
            sampleRate = chosenRate,
            encoding = chosenEnc.first,
            containerBits = chosenEnc.second,
            validBits = chosenEnc.third,
            verifiedMixerBypass = false,
            driverLabel = driver,
        )
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun negotiateAndroid14BitPerfect(
        am: AudioManager,
        device: AudioDeviceInfo,
        sourceRate: Int,
        channels: Int,
        sourceBits: Int,
    ): NegotiatedWire? {
        val mask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val bitPerfectMixers = runCatching {
            am.getSupportedMixerAttributes(device).filter {
                it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT &&
                    it.format.channelMask == mask
            }
        }.getOrDefault(emptyList())
        if (bitPerfectMixers.isEmpty()) return null

        fun bitsOf(enc: Int): Pair<Int, Int>? = when (enc) {
            AudioFormat.ENCODING_PCM_16BIT -> 16 to 16
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24 to 24
            AudioFormat.ENCODING_PCM_32BIT -> 32 to 32
            else -> null
        }

        val exactMatch = bitPerfectMixers
            .mapNotNull { attr ->
                val (cBits, vBits) = bitsOf(attr.format.encoding) ?: return@mapNotNull null
                if (attr.format.sampleRate == sourceRate && vBits >= sourceBits) {
                    Triple(attr, cBits, vBits)
                } else {
                    null
                }
            }
            .minByOrNull { it.second }

        if (exactMatch != null) {
            val (attr, cBits, vBits) = exactMatch
            return NegotiatedWire(
                sampleRate = attr.format.sampleRate,
                encoding = attr.format.encoding,
                containerBits = cBits,
                validBits = minOf(vBits, sourceBits.coerceAtLeast(16)),
                verifiedMixerBypass = true,
                driverLabel = "Android 14 Bit-Perfect USB",
                mixerAttributes = attr,
            )
        }

        if (!BitChordAudioPrefs.convertForLimitedDacVolatile) return null
        val fallback = bitPerfectMixers
            .mapNotNull { attr ->
                val (cBits, vBits) = bitsOf(attr.format.encoding) ?: return@mapNotNull null
                if (!DacFormatConverter.canResample(sourceRate, attr.format.sampleRate)) return@mapNotNull null
                Triple(attr, cBits, vBits)
            }
            .maxWithOrNull(compareBy({ rateScore(sourceRate, it.first.format.sampleRate) }, { it.third }))
            ?: return null

        return NegotiatedWire(
            sampleRate = fallback.first.format.sampleRate,
            encoding = fallback.first.format.encoding,
            containerBits = fallback.second,
            validBits = fallback.third,
            verifiedMixerBypass = true,
            driverLabel = "Android 14 Bit-Perfect USB",
            mixerAttributes = fallback.first,
        )
    }

    private fun rateScore(sourceRate: Int, candidate: Int): Int = when {
        candidate == sourceRate -> 1_000_000
        candidate > sourceRate && candidate % sourceRate == 0 -> 800_000 - candidate
        sourceRate % candidate == 0 -> 500_000 + candidate
        else -> candidate
    }

    private fun openTransport(fmt: Format): BitPerfectTransportHandle {
        val mode = BitChordAudioPrefs.bitPerfectModeVolatile
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: error("AudioManager unavailable")
        BitPerfectOutput.refreshProbe(context)
        val device = BitPerfectOutput.selectOutputDevice(am, mode)
            ?: error("Target DAC not connected")
        val srcBits = BitPerfectPcm.sourceBits(fmt.pcmEncoding) ?: error("Unsupported PCM encoding")
        val wire = negotiateWire(am, device, mode, fmt.sampleRate, fmt.channelCount, srcBits)
            ?: error("DAC does not support ${fmt.sampleRate} Hz / ${srcBits}-bit")

        val attrs = PlatformAudioAttributes.Builder()
            .setUsage(PlatformAudioAttributes.USAGE_MEDIA)
            .setContentType(PlatformAudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val channelMask = if (fmt.channelCount == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val outFormat = AudioFormat.Builder()
            .setSampleRate(wire.sampleRate)
            .setChannelMask(channelMask)
            .setEncoding(wire.encoding)
            .build()

        var cleanupMixer: (() -> Unit)? = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && wire.mixerAttributes is AudioMixerAttributes) {
            val ok = am.setPreferredMixerAttributes(attrs, device, wire.mixerAttributes)
            if (!ok) error("System refused MIXER_BEHAVIOR_BIT_PERFECT")
            cleanupMixer = { am.clearPreferredMixerAttributes(attrs, device) }
        }

        val minBuf = AudioTrack.getMinBufferSize(wire.sampleRate, channelMask, wire.encoding)
        if (minBuf <= 0) {
            cleanupMixer?.invoke()
            error("Invalid AudioTrack minBufferSize: $minBuf")
        }
        val frameBytes = (wire.containerBits / 8) * fmt.channelCount
        val targetBuf = maxOf(minBuf * 4, (wire.sampleRate / 5) * frameBytes)

        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(outFormat)
                .setBufferSizeInBytes(targetBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (t: Throwable) {
            cleanupMixer?.invoke()
            throw t
        }

        track.setPreferredDevice(device)
        track.setVolume(1.0f)

        val needsConv = wire.sampleRate != fmt.sampleRate || wire.validBits < srcBits
        converter = if (needsConv) {
            DacFormatConverter(
                encoding = fmt.pcmEncoding,
                channels = fmt.channelCount,
                inputRate = fmt.sampleRate,
                outputRate = wire.sampleRate,
                validBits = wire.validBits,
                containerBits = wire.containerBits,
            )
        } else {
            null
        }
        outputBuf = ByteBuffer.allocateDirect(4096 * frameBytes).order(ByteOrder.LITTLE_ENDIAN)
        outputBuf.limit(0)

        val devName = device.productName?.toString().orEmpty().ifBlank { BitPerfectOutput.defaultDeviceLabel(device) }
        val opened = BitPerfectTransportHandle(
            track = track,
            driverLabel = wire.driverLabel,
            deviceName = devName,
            sampleRate = wire.sampleRate,
            channels = fmt.channelCount,
            containerBits = wire.containerBits,
            validBits = wire.validBits,
            verifiedBitPerfect = wire.verifiedMixerBypass,
            cleanupMixer = cleanupMixer,
        )
        handle = opened
        publishCurrentStatus(fmt, opened)
        return opened
    }

    private fun publishCurrentStatus(fmt: Format, opened: BitPerfectTransportHandle) {
        val srcBits = BitPerfectPcm.sourceBits(fmt.pcmEncoding) ?: 16
        BitPerfectOutput.publishActive(
            BitPerfectOutput.Status(
                mode = BitChordAudioPrefs.bitPerfectModeVolatile,
                active = true,
                driver = opened.driverLabel,
                deviceName = opened.deviceName,
                sampleRateHz = opened.sampleRate,
                outputBits = opened.validBits,
                sourceRateHz = fmt.sampleRate,
                sourceBits = srcBits,
                exact = exactStream && converter == null,
                verified = opened.verifiedBitPerfect && exactStream && converter == null,
                dacLimited = converter != null,
                fallbackReason = null,
            ),
        )
    }

    companion object {
        private const val TAG = "BitPerfectRoutingSink"
    }
}
