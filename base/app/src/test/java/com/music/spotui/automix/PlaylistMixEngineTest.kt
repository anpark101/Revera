/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.automix

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistMixEngineTest {

    @Test
    fun stemSeparationEngineReconstructsUnitySumWithoutCombFiltering() {
        val sr = 44_100
        val totalFrames = StemSeparationEngine.STFT_LATENCY + 4096
        val inL = FloatArray(totalFrames)
        val inR = FloatArray(totalFrames)
        for (n in 0 until totalFrames) {
            val t = n.toDouble() / sr.toDouble()
            val subBass = 0.35 * sin(2.0 * PI * 65.0 * t)
            val centerVocal = 0.25 * sin(2.0 * PI * 620.0 * t)
            val stereoSynthL = 0.18 * sin(2.0 * PI * 2400.0 * t)
            val stereoSynthR = 0.18 * sin(2.0 * PI * 2400.0 * t + 1.1)
            inL[n] = (subBass + centerVocal + stereoSynthL).toFloat()
            inR[n] = (subBass + centerVocal + stereoSynthR).toFloat()
        }

        val engine = StemSeparationEngine(sr)
        val out = FloatArray(2)
        var maxError = 0.0f
        for (n in 0 until totalFrames) {
            engine.processStereoSample(
                inL = inL[n],
                inR = inR[n],
                gBass = 1.0f,
                gVocals = 1.0f,
                gDrums = 1.0f,
                gMelody = 1.0f,
                outStereo = out,
            )
            if (n >= StemSeparationEngine.STFT_LATENCY) {
                val origIdx = n - StemSeparationEngine.STFT_LATENCY
                val errL = abs(out[0] - inL[origIdx])
                val errR = abs(out[1] - inR[origIdx])
                if (errL > maxError) maxError = errL
                if (errR > maxError) maxError = errR
            }
        }
        assertTrue("Expected bit-accurate unity sum, got maxError=$maxError", maxError < 1e-5f)
    }

    @Test
    fun beatGridAnalyzerDetects124BpmAt11025HzAndExtractsCamelotKey() {
        val sr = 11_025
        val seconds = 12
        val samples = FloatArray(sr * seconds)
        val targetBpm = 124.0
        val beatSec = 60.0 / targetBpm
        // A-minor triad pad (A3=220Hz, C4=261.63Hz, E4=329.63Hz -> Camelot 8A)
        for (i in samples.indices) {
            val t = i.toDouble() / sr.toDouble()
            samples[i] = (
                0.24 * sin(2.0 * PI * 220.0 * t) +
                    0.18 * sin(2.0 * PI * 261.63 * t) +
                    0.18 * sin(2.0 * PI * 329.63 * t)
                ).toFloat()
        }
        var beatIdx = 0
        while (true) {
            val startSec = beatIdx * beatSec
            if (startSec >= seconds - 0.2) break
            val startSample = (startSec * sr).toInt()
            val isDownbeat = (beatIdx % 4) == 0
            val kickAmp = if (isDownbeat) 0.92 else 0.65
            val kickLen = (0.11 * sr).toInt()
            for (k in 0 until kickLen) {
                val idx = startSample + k
                if (idx >= samples.size) break
                val t = k.toDouble() / sr.toDouble()
                samples[idx] += (kickAmp * exp(-t * 28.0) * sin(2.0 * PI * 68.0 * t)).toFloat()
            }
            beatIdx++
        }

        val result = BeatGridAnalyzer.analyzePcmMono(
            trackId = "synthetic_124_am",
            monoSamples = samples,
            sampleRate = sr,
            durationMs = seconds * 1_000L,
        )
        assertTrue("Expected ~124 BPM, got ${result.bpm}", abs(result.bpm - 124.0f) <= 2.5f)
        assertEquals("8A", result.camelotKey)
        assertEquals(64, result.outroWaveform64.size)
        assertEquals(64, result.introWaveform64.size)
        assertTrue(result.beatTimestampsMs.isNotEmpty())
    }

    @Test
    fun camelotWheelMappingAndHarmonicCompatibility() {
        assertEquals("8B", CamelotWheel.fromAutoMixKeyIndex(0)) // C major
        assertEquals("8A", CamelotWheel.fromAutoMixKeyIndex(21)) // A minor (12 + 9)
        assertEquals("5A", CamelotWheel.fromAutoMixKeyIndex(12)) // C minor
        assertTrue(CamelotWheel.isHarmonicallyCompatible("8A", "8A"))
        assertTrue(CamelotWheel.isHarmonicallyCompatible("8A", "9A"))
        assertTrue(CamelotWheel.isHarmonicallyCompatible("8A", "7A"))
        assertTrue(CamelotWheel.isHarmonicallyCompatible("8A", "8B"))
        assertTrue(CamelotWheel.isHarmonicallyCompatible("12A", "1A"))
        assertFalse(CamelotWheel.isHarmonicallyCompatible("8A", "2B"))
    }

    @Test
    fun previewWindowTimingHonorsExactCueMathAndHorizontalDragEdits() {
        val durAMs = 210_000L
        val win = TrackTransitionConfig.computePreviewWindow(
            trackADurationMs = durAMs,
            deckACueOutMs = 18_000L,
            overlapDurationMs = 16_000L,
        )
        assertEquals(192_000L, win.transitionTriggerMs) // 210_000 - 18_000
        assertEquals(189_000L, win.previewStartMs) // (192_000 - 3_000).coerceAtLeast(0)
        assertEquals(210_000L, win.previewEndMs) // (192_000 + 16_000 + 2_000).coerceAtMost(210_000)
        assertEquals(2_000L, win.postRollDurationMs)

        // Horizontal drag shifting Deck A cueOut to 24_000ms
        val draggedWin = TrackTransitionConfig.computePreviewWindow(
            trackADurationMs = durAMs,
            deckACueOutMs = 24_000L,
            overlapDurationMs = 16_000L,
        )
        assertEquals(186_000L, draggedWin.transitionTriggerMs)
        assertEquals(183_000L, draggedWin.previewStartMs)
        assertEquals(204_000L, draggedWin.previewEndMs) // 186_000 + 16_000 + 2_000
    }

    @Test
    fun transitionPresetsAndCurveEvaluatorHonorAllEightStylesEqAndStemSoloMute() {
        val base = TrackTransitionConfig.defaultFor("pl_1", "trk_a", "trk_b", bpmA = 124f, bpmB = 126f)
        assertEquals(
            TransitionStyle.BASS_SWAP,
            TransitionPresets.resolveEffectiveStyle(TransitionStyle.AUTO, 124f, 126f),
        )
        assertEquals(
            TransitionStyle.SMOOTH_BLEND,
            TransitionPresets.resolveEffectiveStyle(TransitionStyle.AUTO, 92f, 128f),
        )
        assertEquals(
            TransitionStyle.BASS_SWAP,
            TransitionPresets.recommendSmartStyle(124f, 126f, "8A", "8A"),
        )

        // BASS_SWAP: Deck A bass holds 1.0 before t=0.50 and drops to 0.0 right after t=0.50
        val bassSwap = TransitionPresets.applyStyle(base, TransitionStyle.BASS_SWAP, 124f, 126f)
        val beforeSwap = TransitionCurveEvaluator.sample(bassSwap, 0.45f)
        val afterSwap = TransitionCurveEvaluator.sample(bassSwap, 0.55f)
        assertEquals(1.0f, beforeSwap.deckABass, 0.01f)
        assertEquals(0.0f, beforeSwap.deckBBass, 0.01f)
        assertEquals(0.0f, afterSwap.deckABass, 0.01f)
        assertEquals(1.0f, afterSwap.deckBBass, 0.01f)

        // Custom Bass Swap crossover at 30% switches TransitionStyle to CUSTOM
        val customCrossover = TransitionPresets.withBassSwapCrossover(bassSwap, 0.30f)
        assertEquals(TransitionStyle.CUSTOM, customCrossover.transitionStyle)
        assertEquals(0.0f, TransitionCurveEvaluator.sample(customCrossover, 0.35f).deckABass, 0.01f)
        assertEquals(1.0f, TransitionCurveEvaluator.sample(customCrossover, 0.35f).deckBBass, 0.01f)

        // SMOOTH_BLEND: Equal-power cos^2 + sin^2 ~= 1.0 at midpoint
        val smooth = TransitionPresets.applyStyle(base, TransitionStyle.SMOOTH_BLEND, 124f, 126f)
        val midSmooth = TransitionCurveEvaluator.sample(smooth, 0.50f)
        val powerSum = midSmooth.deckAVolume * midSmooth.deckAVolume + midSmooth.deckBVolume * midSmooth.deckBVolume
        assertEquals(1.0f, powerSum, 0.03f)

        // HARD_CUT: Holds Deck A at 1.0 until t=0.95, then cuts to Deck B
        val hardCut = TransitionPresets.applyStyle(base, TransitionStyle.HARD_CUT, 124f, 126f)
        assertEquals(1.0f, TransitionCurveEvaluator.sample(hardCut, 0.90f).deckAVolume, 0.01f)
        assertEquals(0.0f, TransitionCurveEvaluator.sample(hardCut, 0.90f).deckBVolume, 0.01f)
        assertEquals(0.0f, TransitionCurveEvaluator.sample(hardCut, 0.99f).deckAVolume, 0.01f)
        assertEquals(1.0f, TransitionCurveEvaluator.sample(hardCut, 0.99f).deckBVolume, 0.01f)

        // Solo Vocals on Deck A mutes Drums/Melody/Bass on Deck A while keeping Vocals audible
        val soloMap = TrackTransitionConfig.defaultStemSettings().toMutableMap()
        soloMap[StemType.VOCALS] = StemChannelConfig(deckAGain = 1.0f, deckASolo = true)
        val soloCfg = TransitionPresets.applyStyle(base.copy(stemSettings = soloMap), TransitionStyle.FADE)
        val frame = TransitionCurveEvaluator.sample(soloCfg, 0.25f)
        assertTrue((frame.deckAStems[StemType.VOCALS] ?: 0f) > 0.9f)
        assertEquals(0.0f, frame.deckAStems[StemType.DRUMS] ?: 1f, 1e-4f)
        assertEquals(0.0f, frame.deckAStems[StemType.BASS] ?: 1f, 1e-4f)
    }

    @Test
    fun repositoryPersistenceAndTempoSyncGuardBandBehaveDeterministically() {
        val (lockedSpeed, locked) = TransitionTimingMath.computeTempoSyncRatio(126f, 120f, syncEnabled = true)
        assertTrue(locked)
        assertEquals(1.05f, lockedSpeed, 0.001f)

        val (wideSpeed, wideLocked) = TransitionTimingMath.computeTempoSyncRatio(128f, 98f, syncEnabled = true)
        assertFalse(wideLocked)
        assertEquals(1.0f, wideSpeed, 0.001f)

        assertTrue(StemMixerController.softLimit(1.65f) < 0.99f)
        assertEquals(0.5f, StemMixerController.softLimit(0.5f), 1e-6f)

        val template = TransitionPresets.applyStyle(
            TrackTransitionConfig.defaultFor("playlist_test", "t1", "t2"),
            TransitionStyle.FILTER_SWEEP,
        )
        try {
            PlaylistMixRepository.setMixEnabled(null, "spotify:playlist:playlist_test", true)
            assertTrue(PlaylistMixRepository.isMixActiveNow())
            BassSwapTransitionEngine.onMixConfigChanged()
            BassSwapTransitionEngine.updateLiveEditorConfig(template)
            TransitionPreviewPlayer.releaseAll()
            PlaylistMixRepository.applyToAllPairs(null, "spotify:playlist:playlist_test", listOf("t1", "t2", "t3"), template)
            assertNotNull(PlaylistMixRepository.getCustomConfig("playlist_test", "t1", "t2"))
            assertNotNull(PlaylistMixRepository.getCustomConfig("playlist_test", "t2", "t3"))
            PlaylistMixRepository.resetConfig(null, "playlist_test", "t1", "t2")
            assertNull(PlaylistMixRepository.getCustomConfig("playlist_test", "t1", "t2"))
        } finally {
            PlaylistMixRepository.setMixEnabled(null, "spotify:playlist:playlist_test", false)
            PlaylistMixRepository.resetConfig(null, "playlist_test", "t2", "t3")
            PlaylistMixRepository.activePlaylistId = null
        }
    }
}
