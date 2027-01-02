/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.automix

import androidx.compose.ui.geometry.Offset
import com.music.spotui.data.preferences.PreloadMode
import com.music.spotui.data.preferences.PreloadModePref
import com.music.spotui.ui.mix.EditorCurveTab
import com.music.spotui.ui.mix.dragCurveHandle
import com.music.spotui.ui.mix.hitTestCurveHandle
import com.music.spotui.ui.mix.insertCurveControlPoint
import java.nio.ByteBuffer
import java.nio.ByteOrder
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

    @Test
    fun preloadModeGatesStartupAndTransitionsDeterministically() {
        val prevMode = PreloadModePref.current
        try {
            PlaylistMixRepository.setMixEnabled(null, "spotify:playlist:pm_test", true)

            // 1. LATE_30S_STANDARD: disables Mix transitions and waits until <= 30_000ms remaining
            PreloadModePref.setForTesting(PreloadMode.LATE_30S_STANDARD)
            assertFalse(PreloadMode.LATE_30S_STANDARD.allowsPlaylistMixTransitions)
            assertFalse(BassSwapTransitionEngine.shouldPreloadNativeTrack(10_000L, 180_000L, "tA", "tB"))
            assertTrue(BassSwapTransitionEngine.shouldPreloadNativeTrack(152_000L, 180_000L, "tA", "tB"))
            assertFalse(BassSwapTransitionEngine.shouldPrepareLocalDeckNow(160_000L, 165_000L))
            assertNull(
                BassSwapTransitionEngine.resolveLocalPlayerMixPlan(
                    contextUri = "spotify:playlist:pm_test",
                    fromTrackId = "tA",
                    toTrackId = "tB",
                    durationAMs = 180_000L,
                    durationBMs = 180_000L,
                    bpmA = 124f,
                    bpmB = 124f,
                ),
            )

            // 2. INSTANT_NO_PRELOAD: zero startup preload, arms only in late transition window
            PreloadModePref.setForTesting(PreloadMode.INSTANT_NO_PRELOAD)
            assertTrue(PreloadMode.INSTANT_NO_PRELOAD.allowsPlaylistMixTransitions)
            assertFalse(PreloadMode.INSTANT_NO_PRELOAD.allowsBackgroundAnalysis)
            assertFalse(BassSwapTransitionEngine.shouldPreloadNativeTrack(1_000L, 180_000L, "tA", "tB"))
            assertFalse(BassSwapTransitionEngine.shouldPreloadNativeTrack(50_000L, 180_000L, "tA", "tB"))
            assertTrue(BassSwapTransitionEngine.shouldPreloadNativeTrack(162_000L, 180_000L, "tA", "tB"))

            // 3. PRE_ARMED_MIX: waits 3 seconds after song start before pre-arming standby deck
            PreloadModePref.setForTesting(PreloadMode.PRE_ARMED_MIX)
            assertFalse(BassSwapTransitionEngine.shouldPreloadNativeTrack(1_500L, 180_000L, "tA", "tB"))
            assertTrue(BassSwapTransitionEngine.shouldPreloadNativeTrack(3_200L, 180_000L, "tA", "tB"))
            assertNotNull(
                BassSwapTransitionEngine.resolveLocalPlayerMixPlan(
                    contextUri = "spotify:playlist:pm_test",
                    fromTrackId = "tA",
                    toTrackId = "tB",
                    durationAMs = 180_000L,
                    durationBMs = 180_000L,
                    bpmA = 124f,
                    bpmB = 124f,
                ),
            )
        } finally {
            PreloadModePref.setForTesting(prevMode)
            PlaylistMixRepository.setMixEnabled(null, "spotify:playlist:pm_test", false)
            PlaylistMixRepository.activePlaylistId = null
        }
    }

    @Test
    fun deckHardwareDspAndStemMixerOrthogonalAudioMath() {
        // Bass Swap hardware dB curve: 0.0 -> -30 dB, 0.5 -> -15 dB, 1.0 -> 0 dB
        assertEquals(-30.0f, DeckHardwareDsp.bassCutDbFor(0.0f), 1e-4f)
        assertEquals(-15.0f, DeckHardwareDsp.bassCutDbFor(0.5f), 1e-4f)
        assertEquals(0.0f, DeckHardwareDsp.bassCutDbFor(1.0f), 1e-4f)

        // Filter Sweep cutoff curve: 0.0 -> 400 Hz LP, 0.5 -> null (Flat), 1.0 -> 2,500 Hz HP
        assertEquals(400.0f, DeckHardwareDsp.lowPassCutoffHz(0.0f) ?: 0f, 1.0f)
        assertNull(DeckHardwareDsp.lowPassCutoffHz(0.5f))
        assertNull(DeckHardwareDsp.highPassCutoffHz(0.5f))
        assertEquals(2_500.0f, DeckHardwareDsp.highPassCutoffHz(1.0f) ?: 0f, 1.0f)

        // Idle bit-exact pass-through in PCM fallback processor
        val controller = StemMixerController("TestDeck")
        controller.configure(androidx.media3.common.audio.AudioProcessor.AudioFormat(44_100, 2, androidx.media3.common.C.ENCODING_PCM_16BIT))
        controller.flush()
        val pcmIn = ByteBuffer.allocateDirect(512).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 256) {
            pcmIn.putShort(((i * 97) % 16_000 - 8_000).toShort())
        }
        pcmIn.flip()
        val expected = ByteArray(512)
        pcmIn.duplicate().get(expected)
        controller.queueInput(pcmIn)
        val out = controller.output
        val actual = ByteArray(out.remaining())
        out.get(actual)
        org.junit.Assert.assertArrayEquals(expected, actual)
    }

    @Test
    fun strictTabIsolationNeverBleedsBetweenVolumeBassAndFilter() {
        val base = TransitionPresets.applyStyle(
            TrackTransitionConfig.defaultFor("pl_iso", "a", "b", 124f, 124f),
            TransitionStyle.BASS_SWAP,
        )

        // FULL_PREVIEW is strictly read-only
        assertNull(hitTestCurveHandle(Offset(50f, 50f), 0f, 200f, 200f, base, EditorCurveTab.FULL_PREVIEW, 30f))
        assertEquals(base, dragCurveHandle(base, EditorCurveTab.FULL_PREVIEW, 0, 1, 0.4f, 0.3f))
        assertEquals(base, insertCurveControlPoint(base, EditorCurveTab.FULL_PREVIEW, true, 0.4f, 0.3f))

        // Dragging Volume never mutates Bass or Filter curves
        val volEdited = dragCurveHandle(base, EditorCurveTab.VOLUME, 0, 1, 0.35f, 0.62f)
        assertEquals(base.deckABassCurve, volEdited.deckABassCurve)
        assertEquals(base.deckBBassCurve, volEdited.deckBBassCurve)
        assertEquals(base.deckAFilterCurve, volEdited.deckAFilterCurve)
        assertEquals(base.deckBFilterCurve, volEdited.deckBFilterCurve)

        // Dragging Bass never mutates Volume or Filter curves
        val bassEdited = dragCurveHandle(base, EditorCurveTab.BASS, 0, 1, 0.42f, 0.15f)
        assertEquals(base.deckAVolumeCurve, bassEdited.deckAVolumeCurve)
        assertEquals(base.deckBVolumeCurve, bassEdited.deckBVolumeCurve)
        assertEquals(base.deckAFilterCurve, bassEdited.deckAFilterCurve)
        assertEquals(base.deckBFilterCurve, bassEdited.deckBFilterCurve)

        // Dragging Filter never mutates Volume or Bass curves
        val filterInserted = insertCurveControlPoint(base, EditorCurveTab.FILTER, true, 0.5f, 0.85f)
        assertEquals(base.deckAVolumeCurve, filterInserted.deckAVolumeCurve)
        assertEquals(base.deckBVolumeCurve, filterInserted.deckBVolumeCurve)
        assertEquals(base.deckABassCurve, filterInserted.deckABassCurve)
        assertEquals(base.deckBBassCurve, filterInserted.deckBBassCurve)
    }

    @Test
    fun saveAndReloadCustomPairTransitionRoundTrip() {
        val prevMode = PreloadModePref.current
        try {
            PreloadModePref.setForTesting(PreloadMode.PRE_ARMED_MIX)
            PlaylistMixRepository.setMixEnabled(null, "spotify:playlist:save_pl", true)
            val custom = TrackTransitionConfig.defaultFor("save_pl", "song_1", "song_2", 122f, 124f).copy(
                transitionStyle = TransitionStyle.CUSTOM,
                overlapBars = 4,
                overlapDurationMs = 7_869L,
                deckACueOutMs = 11_500L,
                deckBCueInMs = 3_200L,
                deckAVolumeCurve = listOf(AutomationPoint(0f, 1f), AutomationPoint(0.5f, 0.42f), AutomationPoint(1f, 0f)),
                deckAFilterCurve = listOf(AutomationPoint(0f, 0.5f), AutomationPoint(1f, 0.92f)),
                customEdited = true,
            )
            PlaylistMixRepository.saveConfig(null, custom)

            val reloaded = PlaylistMixRepository.getOrDefaultConfig("spotify:playlist:save_pl", "spotify:track:song_1", "spotify:track:song_2", 122f, 124f)
            assertEquals(TransitionStyle.CUSTOM, reloaded.transitionStyle)
            assertEquals(11_500L, reloaded.deckACueOutMs)
            assertEquals(3_200L, reloaded.deckBCueInMs)
            assertEquals(0.42f, TransitionCurveEvaluator.evaluate(reloaded.deckAVolumeCurve, 0.5f, 1f), 1e-3f)
            assertEquals(0.92f, TransitionCurveEvaluator.evaluate(reloaded.deckAFilterCurve, 1.0f, 0.5f), 1e-3f)
        } finally {
            PreloadModePref.setForTesting(prevMode)
            PlaylistMixRepository.resetConfig(null, "save_pl", "song_1", "song_2")
            PlaylistMixRepository.setMixEnabled(null, "spotify:playlist:save_pl", false)
            PlaylistMixRepository.activePlaylistId = null
        }
    }
}
