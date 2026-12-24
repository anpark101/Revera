package com.music.spotui.karaoke

import app.myspoti.automix.Grid
import app.myspoti.automix.TrackAnalysis
import app.myspoti.automix.segue.SegueDeck
import app.myspoti.automix.segue.SegueSideFacts
import app.myspoti.automix.segue.SegueValidator
import com.music.spotui.automix.BitChordMixEngine
import com.music.spotui.automix.MixStyleId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class KaraokeAndMixEngineTest {

    @Test
    fun karaokeFftRoundtripReconstructsSignalWithinFloatPrecision() {
        val original = FloatArray(KaraokeFft.SIZE) { i ->
            (0.55 * sin(2.0 * PI * 7.0 * i / KaraokeFft.SIZE) +
                0.30 * cos(2.0 * PI * 43.0 * i / KaraokeFft.SIZE) -
                0.15 * sin(2.0 * PI * 311.0 * i / KaraokeFft.SIZE)).toFloat()
        }
        val re = original.copyOf()
        val im = FloatArray(KaraokeFft.SIZE)
        KaraokeFft.transform(re, im, inverse = false)
        KaraokeFft.transform(re, im, inverse = true)

        for (i in original.indices) {
            assertTrue("FFT roundtrip error at $i: ${abs(original[i] - re[i])}", abs(original[i] - re[i]) < 1e-4f)
            assertTrue("Imaginary residual at $i: ${abs(im[i])}", abs(im[i]) < 1e-4f)
        }
    }

    @Test
    fun stemCutNeutralLevelsProduceDelayedBitExactSignalAndZeroingVocalsAttenuatesVocalBins() {
        val frames = StemCut.LATENCY * 3
        val input = FloatArray(frames * 2) { idx ->
            val frame = idx / 2
            val s = (0.6 * sin(2.0 * PI * 440.0 * frame / 44_100.0)).toFloat()
            if (idx % 2 == 0) s else -s
        }
        val outNeutral = FloatArray(frames * 2)
        val cut = StemCut(channels = 2)
        cut.reset(0L)
        cut.process(input, frames, outNeutral) { _, _, _ -> false }

        // After LATENCY samples, output equals input delayed by LATENCY frames.
        for (f in StemCut.LATENCY until frames) {
            val expectedL = input[(f - StemCut.LATENCY) * 2]
            val actualL = outNeutral[f * 2]
            assertEquals(expectedL, actualL, 1e-5f)
        }

        // Now mute VOCALS when 100% of bin power belongs to VOCALS -> output energy drops near zero.
        cut.levels[StemSeparator.VOCALS] = 0f
        cut.reset(0L)
        val outMuted = FloatArray(frames * 2)
        cut.process(input, frames, outMuted) { _, _, into ->
            into.fill(0f)
            for (b in 0 until StemSeparator.BINS) {
                into[StemSeparator.VOCALS * StemSeparator.BINS + b] = 1f
            }
            true
        }
        var rmsMuted = 0.0
        var count = 0
        for (f in (StemCut.LATENCY * 2) until frames) {
            val v = outMuted[f * 2].toDouble()
            rmsMuted += v * v
            count++
        }
        rmsMuted = sqrt(rmsMuted / count)
        assertTrue("Expected vocal-only signal to be silenced when vocals=0, got rms=$rmsMuted", rmsMuted < 0.02)
    }

    @Test
    fun trackMasksStepsAheadAndInterpolatesWindowShares() {
        val frames = 340
        val values = ByteArray(StemSeparator.STEMS * StemSeparator.CHANNELS * StemSeparator.BINS * frames)
        // Assign 200/255 share to VOCALS and 55/255 to OTHER across all bins & frames.
        for (ch in 0 until StemSeparator.CHANNELS) {
            for (bin in 0 until StemSeparator.BINS) {
                for (f in 0 until frames) {
                    values[((StemSeparator.VOCALS * 2 + ch) * StemSeparator.BINS + bin) * frames + f] = 200.toByte()
                    values[((StemSeparator.OTHER * 2 + ch) * StemSeparator.BINS + bin) * frames + f] = 55.toByte()
                }
            }
        }
        val stems = StemSeparator.Stems(values, frames)
        val masks = TrackMasks { idx ->
            if (idx > 1) TrackMasks.Result.PastEnd
            else TrackMasks.Result.Ready(TrackMasks.Window(idx * TrackMasks.STEP_SECONDS, stems))
        }
        assertFalse(masks.readyAtPlayhead)
        assertTrue(masks.step())
        assertTrue(masks.readyAtPlayhead)

        val into = FloatArray(StemSeparator.STEMS * StemSeparator.BINS)
        assertTrue(masks.sharesAt(44_100L, 44_100, 0, into))
        assertEquals(200f / 255f, into[StemSeparator.VOCALS * StemSeparator.BINS + 10], 1e-4f)
        assertEquals(55f / 255f, into[StemSeparator.OTHER * StemSeparator.BINS + 10], 1e-4f)
    }

    @Test
    fun allTenBitChordMixStylesCompileStructurallyValidPlayableSeguePlans() {
        val trackA = syntheticTrack(bpm = 124.0, key = 0, audioKey = "sha-track-a", vocalRisk = 0.15f)
        val trackB = syntheticTrack(bpm = 126.0, key = 7, audioKey = "sha-track-b", vocalRisk = 0.15f)
        val factsA = SegueSideFacts(trackA.audioKey, trackA.tailGridKey, (trackA.duration * 1_000_000).toLong())
        val factsB = SegueSideFacts(trackB.audioKey, trackB.headGridKey, (trackB.duration * 1_000_000).toLong())

        for (style in MixStyleId.entries) {
            val plan = BitChordMixEngine.plan(
                outTrack = trackA,
                inTrack = trackB,
                overrideStyleId = style.id,
            )
            assertNotNull("Expected plan for ${style.id}", plan)
            assertTrue("Expected SegueDeck.playable for ${style.id}", SegueDeck.playable(plan!!))
            val violations = SegueValidator.against(plan, factsA, factsB)
            assertTrue("Unexpected violations for ${style.id}: $violations", violations.isEmpty())
        }
    }

    @Test
    fun bitChordStrategySelectsGrooveClashAndSoftFamiliesDeterministically() {
        val grooveA = syntheticTrack(bpm = 125.0, key = 0, audioKey = "groove-a", vocalRisk = 0.10f)
        val grooveB = syntheticTrack(bpm = 126.0, key = 0, audioKey = "groove-b", vocalRisk = 0.10f)
        val chosenGroove = BitChordMixEngine.selectStrategy(grooveA, grooveB)
        assertEquals("groove", chosenGroove.family)
        assertTrue(chosenGroove.beatLocked)

        val vocalA = syntheticTrack(bpm = 125.0, key = 0, audioKey = "vocal-a", vocalRisk = 0.85f)
        val vocalB = syntheticTrack(bpm = 125.0, key = 0, audioKey = "vocal-b", vocalRisk = 0.85f)
        val chosenClash = BitChordMixEngine.selectStrategy(vocalA, vocalB)
        assertEquals("groove-clash", chosenClash.family)

        val ballad = syntheticTrack(bpm = 74.0, key = 21, audioKey = "ballad", vocalRisk = 0.40f)
        val dnb = syntheticTrack(bpm = 174.0, key = 5, audioKey = "dnb", vocalRisk = 0.20f)
        val chosenSoft = BitChordMixEngine.selectStrategy(ballad, dnb)
        assertEquals("soft", chosenSoft.family)
        assertFalse(chosenSoft.beatLocked)

        assertEquals("8B", BitChordMixEngine.camelotLabel(0))
        assertEquals("8A", BitChordMixEngine.camelotLabel(21))

        val plan = BitChordMixEngine.plan(grooveA, grooveB)
        val view = BitChordMixEngine.buildTransitionView(
            plan = plan,
            outAnalysis = grooveA,
            inAnalysis = grooveB,
            outTitle = "Deck A Song",
            outArtist = "Artist A",
            outArt = null,
            inTitle = "Deck B Song",
            outArt2 = null,
            progress = 0.5f,
            activeNow = true,
        )
        assertEquals(64, view.deckA.lowWave.size)
        assertEquals(64, view.deckB.faderCurve.size)
    }

    private fun BitChordMixEngine.buildTransitionView(
        plan: app.myspoti.automix.segue.SeguePlan?,
        outAnalysis: TrackAnalysis?,
        inAnalysis: TrackAnalysis?,
        outTitle: String,
        outArtist: String,
        outArt: String?,
        inTitle: String,
        outArt2: String?,
        progress: Float,
        activeNow: Boolean,
    ) = buildTransitionView(
        plan = plan,
        outAnalysis = outAnalysis,
        inAnalysis = inAnalysis,
        outTitle = outTitle,
        outArtist = outArtist,
        outArt = outArt,
        inTitle = inTitle,
        inArtist = "Artist B",
        inArt = outArt2,
        progress = progress,
        activeNow = activeNow,
    )

    private fun syntheticTrack(
        bpm: Double,
        key: Int,
        audioKey: String,
        vocalRisk: Float,
    ): TrackAnalysis {
        val period = 60.0 / bpm
        val barSec = period * 4.0
        val bars = 64
        val duration = bars * barSec + 4.0
        val grid = Grid(first = 0.5, period = period, count = bars * 4, steadiness = 0.96, driftMs = 4.0, contrast = 2.4)
        val barStarts = DoubleArray(bars) { i -> 0.5 + i * barSec }
        val beats = DoubleArray(bars * 4) { i -> 0.5 + i * period }
        val db = FloatArray(bars) { -14f }
        val low = FloatArray(bars) { -16f }
        val high = FloatArray(bars) { -22f }
        val centre = FloatArray(bars) { 0f }
        val novelty = FloatArray(bars) { if (it % 8 == 0) 0.8f else 0.1f }
        val vocal = FloatArray(bars) { vocalRisk }
        return TrackAnalysis(
            duration = duration,
            contentStart = 0.5,
            contentEnd = duration - 1.5,
            loudnessDb = -14.0,
            key = key,
            keyStrength = 0.82,
            bpm = bpm,
            steady = true,
            head = grid,
            tail = grid,
            beats = beats,
            barStarts = barStarts,
            barDb = db,
            barLowDb = low,
            barHighDb = high,
            barCentre = centre,
            barNovelty = novelty,
            phraseOffset = 0,
            stereo = true,
            headDown = 0.5,
            tailDown = 0.5,
            barVocalRisk = vocal,
            audioKey = audioKey,
        )
    }
}
