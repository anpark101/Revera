package com.music.spotui.di

import androidx.media3.common.C
import com.music.spotui.data.preferences.BitPerfectMode
import com.music.spotui.data.preferences.OutputPcmMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class BitPerfectAndSmartBufferTest {

    @Test
    fun smartBufferProtocolParsesVerifiedRangesAndRejectsMalformed() {
        val valid = SmartBufferProtocol.parseContentRange("bytes 0-1048575/8388608")
        assertNotNull(valid)
        assertEquals(0L, valid!!.start)
        assertEquals(1048575L, valid.end)
        assertEquals(8388608L, valid.total)

        assertNull(SmartBufferProtocol.parseContentRange("bytes 100-50/1000"))
        assertNull(SmartBufferProtocol.parseContentRange("bytes 0-1000/1000"))
        assertNull(SmartBufferProtocol.parseContentRange("bytes 0-100/*"))
        assertEquals(4_500_000L, SmartBufferProtocol.parseContentRangeTotal("bytes */4500000"))
        assertEquals(9_123_456L, SmartBufferProtocol.contentLengthFromQuery("https://cdn.example/audio?itag=251&clen=9123456&mime=audio"))
    }

    @Test
    fun smartBufferHandoverServesPrefixThenSwitchesToUpstreamOnGap() {
        val fullTrack = ByteArray(1024) { (it and 0x7F).toByte() }
        var prefixAvailable = 512L

        val localView = object : BufferedPlayback {
            override val totalBytes: Long get() = fullTrack.size.toLong()
            override val availablePrefix: Long get() = prefixAvailable
            override val complete: Boolean get() = prefixAvailable >= totalBytes

            override fun availableFrom(position: Long): Long =
                (prefixAvailable - position).coerceAtLeast(0L)

            override fun readAt(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
                val avail = availableFrom(position)
                if (avail <= 0L) return if (complete) -1 else 0
                val n = minOf(length.toLong(), avail).toInt()
                System.arraycopy(fullTrack, position.toInt(), buffer, offset, n)
                return n
            }

            override fun close() = Unit
        }

        val engine = HandoverEngine<String>(
            createUpstream = {
                object : HandoverChannel<String> {
                    private var pos = 0
                    override fun open(payload: String, position: Long, length: Long): Long {
                        pos = position.toInt()
                        return (fullTrack.size - pos).toLong()
                    }

                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                        if (pos >= fullTrack.size) return -1
                        val n = minOf(length, fullTrack.size - pos)
                        System.arraycopy(fullTrack, pos, buffer, offset, n)
                        pos += n
                        return n
                    }

                    override fun close() = Unit
                }
            },
            acquirePlayback = { localView },
            checkEveryBytes = 128L,
        )

        val opened = engine.open(HandoverRequest("https://example/track.flac", 0L, -1L, "payload"))
        assertEquals(1024L, opened)
        assertTrue(engine.readingFromBuffer)

        val readAll = ByteArray(1024)
        var cursor = 0
        while (cursor < readAll.size) {
            val n = engine.read(readAll, cursor, 256)
            if (n < 0) break
            cursor += n
            // Simulate background copy finishing while upstream reads the second half.
            if (cursor == 768) prefixAvailable = 1024L
        }
        assertEquals(1024, cursor)
        assertTrue(fullTrack.contentEquals(readAll))
        engine.close()
    }

    @Test
    fun handoverFallsBackToLocalWhenUpstreamFailsOffline() {
        val data = ByteArray(256) { (it + 3).toByte() }
        val localView = object : BufferedPlayback {
            override val totalBytes: Long = 256L
            override val availablePrefix: Long = 256L
            override val complete: Boolean = true
            override fun availableFrom(position: Long): Long = (256L - position).coerceAtLeast(0L)
            override fun readAt(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
                if (position >= 256L) return -1
                val n = minOf(length, (256L - position).toInt())
                System.arraycopy(data, position.toInt(), buffer, offset, n)
                return n
            }
            override fun close() = Unit
        }
        val engine = HandoverEngine<String>(
            createUpstream = {
                object : HandoverChannel<String> {
                    override fun open(payload: String, position: Long, length: Long): Long =
                        throw IOException("offline")
                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = -1
                    override fun close() = Unit
                }
            },
            acquirePlayback = { localView },
        )
        assertEquals(192L, engine.open(HandoverRequest("https://example/song.flac", 64L, -1L, "p")))
        val out = ByteArray(192)
        assertEquals(192, engine.read(out, 0, 192))
        assertEquals(data[64], out[0])
        engine.close()
    }

    @Test
    fun bitPerfectPcmReconstructs24BitFromMedia3FloatLosslessly() {
        val samples24 = intArrayOf(0, 1, -1, 123_456, -654_321, 8_388_607, -8_388_608)
        val inBuf = ByteBuffer.allocate(samples24.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples24) {
            inBuf.putFloat((s.toDouble() / (1 shl 23).toDouble()).toFloat())
        }
        inBuf.flip()

        val outBuf = ByteBuffer.allocate(samples24.size * 3).order(ByteOrder.LITTLE_ENDIAN)
        val exact = BitPerfectPcm.convert(inBuf, C.ENCODING_PCM_FLOAT, channels = 1, containerBits = 24, output = outBuf)
        assertTrue(exact)
        outBuf.flip()

        for (expected in samples24) {
            val b0 = outBuf.get().toInt() and 0xFF
            val b1 = outBuf.get().toInt() and 0xFF
            val b2 = outBuf.get().toInt()
            val got = b0 or (b1 shl 8) or (b2 shl 16)
            assertEquals(expected, got)
        }
    }

    @Test
    fun dacFormatConverterPreservesSilenceAndResamples96kTo48k() {
        assertTrue(DacFormatConverter.canResample(96_000, 48_000))
        assertTrue(DacFormatConverter.canResample(44_100, 48_000))

        // Digital silence stays exact digital zeros (no dither noise injected into pure silence).
        val silentConv = DacFormatConverter(
            encoding = C.ENCODING_PCM_16BIT,
            channels = 2,
            inputRate = 96_000,
            outputRate = 48_000,
            validBits = 16,
            containerBits = 16,
        )
        val silenceIn = ByteBuffer.allocate(400 * 4).order(ByteOrder.LITTLE_ENDIAN)
        val silenceOut = ByteBuffer.allocate(400 * 4).order(ByteOrder.LITTLE_ENDIAN)
        silentConv.process(silenceIn, silenceOut)
        silentConv.drain(silenceOut)
        silenceOut.flip()
        while (silenceOut.hasRemaining()) {
            assertEquals(0, silenceOut.short.toInt())
        }

        // 1 kHz sine wave at 96 kHz resampled to 48 kHz keeps energy and expected frame count.
        val toneConv = DacFormatConverter(
            encoding = C.ENCODING_PCM_16BIT,
            channels = 1,
            inputRate = 96_000,
            outputRate = 48_000,
            validBits = 16,
            containerBits = 16,
        )
        val inFrames = 960
        val toneIn = ByteBuffer.allocate(inFrames * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until inFrames) {
            val s = (sin(2.0 * PI * 1000.0 * i / 96_000.0) * 16_000.0).toInt().toShort()
            toneIn.putShort(s)
        }
        toneIn.flip()
        val toneOut = ByteBuffer.allocate(inFrames * 2).order(ByteOrder.LITTLE_ENDIAN)
        toneConv.process(toneIn, toneOut)
        assertTrue(toneConv.drain(toneOut))
        toneOut.flip()
        val outFrames = toneOut.remaining() / 2
        assertEquals(480, outFrames)
        var maxAbs = 0
        while (toneOut.hasRemaining()) {
            maxAbs = maxOf(maxAbs, abs(toneOut.short.toInt()))
        }
        assertTrue("Resampled sine retained amplitude: $maxAbs", maxAbs > 10_000)
    }

    @Test
    fun dacVolumeAndBitExactVerdictBehaveDeterministically() {
        assertNull(DacVolume.stableSerialKey("   "))
        assertEquals("serial:DAC-9038Q2M", DacVolume.stableSerialKey(" DAC-9038Q2M "))
        assertEquals(-60.0, DacVolume.dbForFraction(0f, -60.0, 0.0), 0.001)
        assertEquals(0.0, DacVolume.dbForFraction(1f, -60.0, 0.0), 0.001)
        assertEquals(0.5f, DacVolume.fractionForDb(-30.0, -60.0, 0.0), 0.001f)

        val verified = bitExactVerdict(
            bitPerfectActive = true,
            bitPerfectExact = true,
            bitPerfectVerified = true,
            dacLimited = false,
            resampledBySystem = false,
            activeDspStages = emptyList(),
        )
        assertTrue(verified.first)
        assertTrue(verified.second.contains("Verified"))

        val dspMod = bitExactVerdict(
            bitPerfectActive = false,
            bitPerfectExact = false,
            bitPerfectVerified = false,
            dacLimited = false,
            resampledBySystem = false,
            activeDspStages = listOf("EQ", "Spatial+Crossfeed"),
        )
        assertFalse(dspMod.first)
        assertTrue(dspMod.second.contains("EQ"))

        assertFalse(
            LocalOffload.allowed(
                eqFlat = true,
                spatialWidth = null,
                autoMix = false,
                crossfadeSeconds = 0,
                speed = 1f,
                skipSilence = false,
                bitPerfectRequested = true,
            ),
        )
        assertEquals(BitPerfectMode.USB_DIRECT, BitPerfectMode.fromId("usb_direct"))
        assertEquals(OutputPcmMode.FLOAT_32, OutputPcmMode.fromId("float_32"))
    }
}
