/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * shared/playback/smart/{MixStyles,MixStrategy,MixPlanner,TransitionPlan}.kt and
 * data/settings/{AutomixPerformanceMode,MixTransitionView}.kt (v1.12).
 * Integrated with Revera's TrackAnalysis + SeguePlan real-time DJ audio engine.
 */
package com.music.spotui.automix

import app.myspoti.automix.TrackAnalysis
import app.myspoti.automix.segue.Clock
import app.myspoti.automix.segue.KnotForm
import app.myspoti.automix.segue.LaneCurve
import app.myspoti.automix.segue.LaneSide
import app.myspoti.automix.segue.PulseState
import app.myspoti.automix.segue.SegueFormat
import app.myspoti.automix.segue.SeguePlan
import app.myspoti.automix.segue.SegueUnit
import app.myspoti.automix.segue.Target
import app.myspoti.automix.segue.UnitKind
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** BitChord v1.12 AutoMix background CPU & ONNX BeatThis thread budget. */
enum class AutomixPerformanceMode(
    val id: String,
    val label: String,
    val description: String,
    val onnxThreads: Int,
) {
    EFFICIENT(
        id = "efficient",
        label = "Efficient",
        description = "1 thread · yields during track start to save battery & thermals",
        onnxThreads = 1,
    ),
    BALANCED(
        id = "balanced",
        label = "Balanced",
        description = "2 threads · recommended balance of DJ preparation speed and battery",
        onnxThreads = 2,
    ),
    PERFORMANCE(
        id = "performance",
        label = "Performance",
        description = "4 threads · prepares beat grids & neural stems as fast as possible",
        onnxThreads = 4,
    );

    companion object {
        fun fromId(id: String?): AutomixPerformanceMode =
            entries.firstOrNull { it.id == id } ?: BALANCED
    }
}

/** BitChord v1.12's 10 named DJ transition styles. */
enum class MixStyleId(
    val id: String,
    val title: String,
    val subtitle: String,
    val defaultBars: Int,
    val bassSwapFraction: Float?,
) {
    BASS_SWAP(
        id = "bass_swap",
        title = "Bass Swap",
        subtitle = "8-bar club blend with crisp isolator low-end swap at the midpoint",
        defaultBars = 8,
        bassSwapFraction = 0.50f,
    ),
    FILTER_SWEEP(
        id = "filter_sweep",
        title = "Filter Sweep",
        subtitle = "8-bar resonant filter sweep with midpoint bass handover",
        defaultBars = 8,
        bassSwapFraction = 0.50f,
    ),
    FILTER_HANDOVER(
        id = "filter_handover",
        title = "Filter Handover",
        subtitle = "Smooth low-pass exit while incoming highs & mids open up",
        defaultBars = 8,
        bassSwapFraction = 0.45f,
    ),
    EARLY_HANDOVER(
        id = "early_handover",
        title = "Early Handover",
        subtitle = "Tight 4-bar vocal-safe handover avoiding sung-lyric clashes",
        defaultBars = 4,
        bassSwapFraction = 0.38f,
    ),
    QUICK_SWAP(
        id = "quick_swap",
        title = "Quick Swap",
        subtitle = "Punchy 2-bar energetic cut on the downbeat",
        defaultBars = 2,
        bassSwapFraction = 0.50f,
    ),
    BEAT_ECHO_OUT(
        id = "beat_echo_out",
        title = "Beat Echo Out",
        subtitle = "4-bar tempo-locked 3/4-beat dub echo tail into the incoming drop",
        defaultBars = 4,
        bassSwapFraction = 0.35f,
    ),
    ECHO_OUT(
        id = "echo_out",
        title = "Echo Out",
        subtitle = "6-bar atmospheric echo wash when tempos or keys sit far apart",
        defaultBars = 6,
        bassSwapFraction = null,
    ),
    SOFT_LANDING(
        id = "soft_landing",
        title = "Soft Landing",
        subtitle = "Gentle 6-bar equal-power acoustic & ballad transition",
        defaultBars = 6,
        bassSwapFraction = null,
    ),
    CROSSFADE(
        id = "crossfade",
        title = "Classic Crossfade",
        subtitle = "8-bar smooth studio level blend",
        defaultBars = 8,
        bassSwapFraction = null,
    ),
    SEAM(
        id = "seam",
        title = "Gapless Seam",
        subtitle = "Album-order or beatless instant butt-join at the content boundary",
        defaultBars = 0,
        bassSwapFraction = null,
    );

    companion object {
        fun fromId(id: String?): MixStyleId? = entries.firstOrNull { it.id == id }
    }
}

/** UI model for one deck in BitChord v1.12's Dual-Deck DJ Mix View popup. */
data class MixDeckUi(
    val title: String,
    val artist: String,
    val artworkUrl: String?,
    val bpm: Double?,
    val camelotKey: String?,
    val anchorSeconds: Double,
    val lowWave: FloatArray,
    val midWave: FloatArray,
    val highWave: FloatArray,
    val faderCurve: FloatArray,
)

/** Complete live snapshot rendered by `MixViewPopup`. */
data class MixTransitionViewUi(
    val engineLabel: String,
    val styleTitle: String,
    val strategyReason: String,
    val durationSeconds: Double,
    val bars: Int?,
    val bassSwapFraction: Float?,
    val progress: Float,
    val activeNow: Boolean,
    val deckA: MixDeckUi,
    val deckB: MixDeckUi,
)

/**
 * BitChord v1.12's smart DJ transition selector (`MixStrategy`) + `SeguePlan` compiler.
 */
object BitChordMixEngine {
    const val ENGINE_ID = "bitchord-1.12"
    private const val MAX_STRETCH_RATIO = 0.06 // ±6% tempo lock window

    data class ChosenStrategy(
        val style: MixStyleId,
        val family: String,
        val beatLocked: Boolean,
        val harmonicCompatible: Boolean,
    )

    /** Formats Revera's `0..23` key index (`0..11` major, `12..23` minor) as Camelot notation (`1A..12B`). */
    fun camelotLabel(key: Int): String? {
        if (key !in 0..23) return null
        val majorCodes = arrayOf("8B", "3B", "10B", "5B", "12B", "7B", "2B", "9B", "4B", "11B", "6B", "1B")
        val minorCodes = arrayOf("5A", "12A", "7A", "2A", "9A", "4A", "11A", "6A", "1A", "8A", "3A", "10A")
        return if (key < 12) majorCodes[key] else minorCodes[key - 12]
    }

    /** Deterministic FNV-1a pair hash matching BitChord's `MixStrategy.pairHash` so style variety stays stable per song pair. */
    fun pairHash(outKey: String, inKey: String): Int {
        var h = -0x7ee3623b
        for (ch in "$outKey|$inKey") {
            h = (h xor ch.code) * 0x01000193
        }
        return h and 0x7fffffff
    }

    /** Selects the optimal BitChord v1.12 [MixStyleId] for `(outTrack, inTrack)` unless overridden by the user. */
    fun selectStrategy(
        outTrack: TrackAnalysis,
        inTrack: TrackAnalysis,
        overrideStyleId: String? = null,
        harmonicGate: Boolean = true,
    ): ChosenStrategy {
        val outGrid = outTrack.tail
        val inGrid = inTrack.head
        val outBpm = outGrid?.let { 60.0 / it.period } ?: outTrack.bpm
        val inBpm = inGrid?.let { 60.0 / it.period } ?: inTrack.bpm
        val tempoRatio = if (outBpm > 30.0 && inBpm > 30.0) bestTempoRatio(outBpm, inBpm) else Double.POSITIVE_INFINITY
        val beatLocked = outGrid != null && inGrid != null && abs(tempoRatio - 1.0) <= MAX_STRETCH_RATIO

        val hScore = if (outTrack.key in 0..23 && inTrack.key in 0..23) {
            camelotCompatibility(outTrack.key, outTrack.keyStrength, inTrack.key, inTrack.keyStrength)
        } else 0.65
        val harmonicOk = !harmonicGate || hScore >= 0.42

        MixStyleId.fromId(overrideStyleId)?.let { pinned ->
            return ChosenStrategy(pinned, "pinned", beatLocked && pinned != MixStyleId.SEAM, harmonicOk)
        }

        val tailVocal = tailVocalDensity(outTrack)
        val headVocal = headVocalDensity(inTrack)
        val vocalClash = tailVocal > 0.55 && headVocal > 0.55
        val pick = pairHash(outTrack.audioKey.ifEmpty { "${outTrack.duration}" }, inTrack.audioKey.ifEmpty { "${inTrack.duration}" })

        if (outTrack.duration < 35.0 || inTrack.duration < 35.0) {
            return ChosenStrategy(MixStyleId.SEAM, "short-form", false, harmonicOk)
        }

        if (beatLocked && harmonicOk && !vocalClash) {
            val groovePool = arrayOf(
                MixStyleId.BASS_SWAP,
                MixStyleId.FILTER_SWEEP,
                MixStyleId.FILTER_HANDOVER,
                MixStyleId.EARLY_HANDOVER,
            )
            return ChosenStrategy(groovePool[pick % groovePool.size], "groove", true, true)
        }

        if (beatLocked && (!harmonicOk || vocalClash)) {
            val clashPool = arrayOf(
                MixStyleId.EARLY_HANDOVER,
                MixStyleId.BEAT_ECHO_OUT,
                MixStyleId.QUICK_SWAP,
            )
            return ChosenStrategy(clashPool[pick % clashPool.size], "groove-clash", true, harmonicOk)
        }

        if (outBpm > 40.0 && inBpm > 40.0 && abs(outBpm - inBpm) <= 18.0) {
            val phrasePool = arrayOf(
                MixStyleId.FILTER_HANDOVER,
                MixStyleId.ECHO_OUT,
                MixStyleId.SOFT_LANDING,
            )
            return ChosenStrategy(phrasePool[pick % phrasePool.size], "phrase", false, harmonicOk)
        }

        val softPool = arrayOf(MixStyleId.SOFT_LANDING, MixStyleId.ECHO_OUT, MixStyleId.CROSSFADE)
        return ChosenStrategy(softPool[pick % softPool.size], "soft", false, harmonicOk)
    }

    /**
     * Compiles a BitChord v1.12 [SeguePlan] ready for execution by Revera's `SegueProcessor`.
     */
    fun plan(
        outTrack: TrackAnalysis,
        inTrack: TrackAnalysis,
        overrideStyleId: String? = null,
        minSeconds: Double = 3.0,
        maxSeconds: Double = 16.0,
        harmonicGate: Boolean = true,
    ): SeguePlan? {
        val chosen = selectStrategy(outTrack, inTrack, overrideStyleId, harmonicGate)
        val style = chosen.style

        val outBpm = outTrack.tail?.let { 60.0 / it.period } ?: outTrack.bpm.takeIf { it > 35.0 } ?: 120.0
        val inBpm = inTrack.head?.let { 60.0 / it.period } ?: inTrack.bpm.takeIf { it > 35.0 } ?: outBpm
        val barSec = (4.0 * 60.0 / outBpm).coerceIn(1.2, 4.0)

        val rawSpanSec = if (style == MixStyleId.SEAM) {
            0.35
        } else {
            (style.defaultBars * barSec).coerceIn(minSeconds, maxSeconds)
        }
        val maxAllowed = min(
            (outTrack.contentEnd - outTrack.contentStart) * 0.40,
            (inTrack.contentEnd - inTrack.contentStart) * 0.40,
        )
        if (maxAllowed < 0.30) return null
        val spanSec = min(rawSpanSec, maxAllowed).coerceAtLeast(0.30)
        val spanUs = (spanSec * 1_000_000.0).roundToLong()

        val outAnchorSec = chooseOutgoingAnchor(outTrack, spanSec * 1.08)
        val inAnchorSec = chooseIncomingAnchor(inTrack)

        val sharedRatePpm = if (chosen.beatLocked && inBpm > 35.0) {
            val targetBpm = (outBpm + adjustedIncomingBpm(outBpm, inBpm)) * 0.5
            ((targetBpm / outBpm) * SegueFormat.RATE_NOMINAL).roundToLong()
                .coerceIn(940_000L, 1_060_000L)
        } else SegueFormat.RATE_NOMINAL

        val inRatePpm = if (chosen.beatLocked && inBpm > 35.0) {
            val adjIn = adjustedIncomingBpm(outBpm, inBpm)
            val targetBpm = (outBpm + adjIn) * 0.5
            ((targetBpm / adjIn) * SegueFormat.RATE_NOMINAL).roundToLong()
                .coerceIn(940_000L, 1_060_000L)
        } else SegueFormat.RATE_NOMINAL

        val echoDelayUs = if (style == MixStyleId.BEAT_ECHO_OUT || style == MixStyleId.ECHO_OUT) {
            ((60.0 / outBpm) * 0.75 * 1_000_000.0).roundToLong().coerceIn(180_000L, 650_000L)
        } else null

        val lanes = buildLanesForStyle(style)
        val barsCount = if (style == MixStyleId.SEAM) 0 else (spanSec / barSec).roundToInt().coerceAtLeast(1)
        val lockedPulse = chosen.beatLocked && !outTrack.tailGridKey.isNullOrBlank() && !inTrack.headGridKey.isNullOrBlank()

        return SeguePlan(
            origin = SeguePlan.Origin(engine = ENGINE_ID, corpus = "${chosen.family}:${style.id}"),
            outgoing = SeguePlan.Side(
                audioKey = outTrack.audioKey.ifBlank { "track-out" },
                gridKey = if (lockedPulse) outTrack.tailGridKey else null,
                anchorUs = (outAnchorSec * 1_000_000.0).roundToLong().coerceAtLeast(0L),
                ratePpm = sharedRatePpm,
            ),
            incoming = SeguePlan.Side(
                audioKey = inTrack.audioKey.ifBlank { "track-in" },
                gridKey = if (lockedPulse) inTrack.headGridKey else null,
                anchorUs = (inAnchorSec * 1_000_000.0).roundToLong().coerceAtLeast(0L),
                ratePpm = inRatePpm,
            ),
            span = SeguePlan.Span(
                lengthUs = spanUs,
                musicalUnits = barsCount.takeIf { it > 0 },
                unitKind = UnitKind.BAR,
                clock = Clock.ELAPSED,
            ),
            pulse = SeguePlan.Pulse(
                state = if (lockedPulse) PulseState.LOCKED else PulseState.FREE,
                tempoMicroPerMinute = if (lockedPulse) (outBpm * 1_000_000.0).roundToLong() else null,
                residualUs = if (lockedPulse) 8_000L else null,
            ),
            lanes = lanes,
            echoUs = echoDelayUs,
        )
    }

    /** Builds a 3-band colored waveform & fader snapshot for `MixViewPopup` from any `SeguePlan` (Orpheon, Compact, or BitChord 1.12!). */
    fun buildTransitionView(
        plan: SeguePlan?,
        outAnalysis: TrackAnalysis?,
        inAnalysis: TrackAnalysis?,
        outTitle: String,
        outArtist: String,
        outArt: String?,
        inTitle: String,
        inArtist: String,
        inArt: String?,
        progress: Float,
        activeNow: Boolean,
    ): MixTransitionViewUi {
        val styleFromCorpus = plan?.origin?.corpus?.substringAfterLast(':')?.let(MixStyleId::fromId)
        val engineLabel = when {
            plan == null -> "AutoMix Ready"
            plan.origin.engine == ENGINE_ID -> "BitChord 1.12 DJ"
            plan.origin.engine.contains("orpheon", ignoreCase = true) -> "Orpheon DJ"
            else -> plan.origin.engine.replaceFirstChar { it.uppercase() }
        }
        val styleTitle = when {
            styleFromCorpus != null -> styleFromCorpus.title
            plan != null -> describePlanLanes(plan)
            else -> "Smart Beat Blend"
        }
        val reason = when {
            styleFromCorpus != null -> styleFromCorpus.subtitle
            plan?.pulse?.state == PulseState.LOCKED -> "Beat-locked phrase transition with automatic EQ sculpting"
            plan != null -> "Smooth loudness-matched transition"
            else -> "Waiting for next track in queue to prepare transition"
        }
        val spanSec = (plan?.span?.lengthUs ?: 8_000_000L) / 1_000_000.0
        val outAnchor = (plan?.outgoing?.anchorUs ?: (((outAnalysis?.contentEnd ?: 180.0) - spanSec) * 1_000_000.0).toLong()) / 1_000_000.0
        val inAnchor = (plan?.incoming?.anchorUs ?: ((inAnalysis?.contentStart ?: 0.0) * 1_000_000.0).toLong()) / 1_000_000.0

        val points = 64
        val (outLow, outMid, outHigh) = sampleThreeBandWave(outAnalysis, outAnchor, spanSec, points, seed = outTitle.hashCode())
        val (inLow, inMid, inHigh) = sampleThreeBandWave(inAnalysis, inAnchor, spanSec, points, seed = inTitle.hashCode())
        val outFader = sampleLevelFader(plan, LaneSide.OUTGOING, points, defaultOut = true)
        val inFader = sampleLevelFader(plan, LaneSide.INCOMING, points, defaultOut = false)

        val bassSwap = styleFromCorpus?.bassSwapFraction ?: detectBassSwapFraction(plan)

        return MixTransitionViewUi(
            engineLabel = engineLabel,
            styleTitle = styleTitle,
            strategyReason = reason,
            durationSeconds = spanSec,
            bars = plan?.span?.musicalUnits,
            bassSwapFraction = bassSwap,
            progress = progress.coerceIn(0f, 1f),
            activeNow = activeNow,
            deckA = MixDeckUi(
                title = outTitle.ifBlank { "Current Track" },
                artist = outArtist,
                artworkUrl = outArt,
                bpm = outAnalysis?.bpm?.takeIf { it > 30.0 },
                camelotKey = outAnalysis?.let { camelotLabel(it.key) },
                anchorSeconds = outAnchor,
                lowWave = outLow,
                midWave = outMid,
                highWave = outHigh,
                faderCurve = outFader,
            ),
            deckB = MixDeckUi(
                title = inTitle.ifBlank { "Up Next" },
                artist = inArtist,
                artworkUrl = inArt,
                bpm = inAnalysis?.bpm?.takeIf { it > 30.0 },
                camelotKey = inAnalysis?.let { camelotLabel(it.key) },
                anchorSeconds = inAnchor,
                lowWave = inLow,
                midWave = inMid,
                highWave = inHigh,
                faderCurve = inFader,
            ),
        )
    }

    private fun buildLanesForStyle(style: MixStyleId): List<SeguePlan.Lane> {
        val T = SegueFormat.T_MAX
        fun db(v: Double) = (v * SegueFormat.VALUE_SCALE).roundToLong()
        fun hz(v: Double) = (v * SegueFormat.VALUE_SCALE).roundToLong()
        fun ratio(v: Double) = (v * SegueFormat.VALUE_SCALE).roundToLong()
        fun knot(frac: Double, milli: Long?, form: KnotForm = KnotForm.Ramp) =
            SeguePlan.Knot((frac * T).roundToInt().coerceIn(0, T), milli, form)

        return when (style) {
            MixStyleId.SEAM -> listOf(
                SeguePlan.Lane(LaneSide.OUTGOING, Target.LEVEL, SegueUnit.DB, listOf(knot(0.0, db(0.0), KnotForm.Step), knot(1.0, null))),
                SeguePlan.Lane(LaneSide.INCOMING, Target.LEVEL, SegueUnit.DB, listOf(knot(0.0, null, KnotForm.Step), knot(0.15, db(0.0)), knot(1.0, db(0.0)))),
            )
            MixStyleId.CROSSFADE -> listOf(
                SeguePlan.Lane(LaneSide.OUTGOING, Target.LEVEL, SegueUnit.DB, listOf(knot(0.0, db(0.0), KnotForm.Step), knot(0.5, db(-3.0)), knot(1.0, null))),
                SeguePlan.Lane(LaneSide.INCOMING, Target.LEVEL, SegueUnit.DB, listOf(knot(0.0, null, KnotForm.Step), knot(0.5, db(-3.0)), knot(1.0, db(0.0)))),
            )
            MixStyleId.SOFT_LANDING -> listOf(
                SeguePlan.Lane(LaneSide.OUTGOING, Target.LEVEL, SegueUnit.DB, listOf(knot(0.0, db(0.0), KnotForm.Step), knot(0.65, db(-4.5)), knot(1.0, null))),
                SeguePlan.Lane(LaneSide.INCOMING, Target.LEVEL, SegueUnit.DB, listOf(knot(0.0, null, KnotForm.Step), knot(0.35, db(-6.0)), knot(1.0, db(0.0)))),
                SeguePlan.Lane(LaneSide.INCOMING, Target.BASS_BAND, SegueUnit.DB, listOf(knot(0.0, db(-9.0), KnotForm.Step), knot(0.60, db(0.0)), knot(1.0, db(0.0)))),
            )
            MixStyleId.BASS_SWAP -> listOf(
                SeguePlan.Lane(LaneSide.OUTGOING, Target.LEVEL, SegueUnit.DB, listOf(knot(0.0, db(0.0), KnotForm.Step), knot(0.55, db(-1.5)), knot(1.0, null))),
                SeguePlan.Lane(LaneSide.INCOMING, Target.LEVEL, SegueUnit.DB, listOf(knot(0.0, null, KnotForm.Step), knot(0.45, db(-1.5)), knot(1.0, db(0.0)))),
                SeguePlan.Lane(LaneSide.OUTGOING, Target.BASS_BAND, SegueUnit.DB, listOf(knot(0.0, db(0.0), KnotForm.Step), knot(0.46, db(0.0)), knot(0.54, db(-24.0)), knot(1.0, db(-24.0)))),
                SeguePlan.Lane(LaneSide.INCOMING, Target.BASS_BAND, SegueUnit.DB, listOf(knot(0.0, db(-24.0), KnotForm.Step), knot(0.46, db(-24.0)), knot(0.54, db(0.0)), knot(1.0, db(0.0)))),
            )
            MixStyleId.FILTER_SWEEP -> listOf(
                SeguePlan.Lane(LaneSide.OUTGOING, Target.LEVEL, SegueUnit.DB, listOf(knot(0.0, db(0.0), KnotForm.Step), knot(0.60, db(-2.0)), knot(1.0, null))),
                SeguePlan.Lane(LaneSide.INCOMING, Target.LEVEL, SegueUnit.DB, listOf(knot(0.0, null, KnotForm.Step), knot(0.35, db(-2.5)), knot(1.0, db(0.0)))),
                SeguePlan.Lane(LaneSide.OUTGOING, Target.RISE_HZ, SegueUnit.HZ, listOf(knot(0.0, hz(25.0), KnotForm.Step), knot(0.50, hz(260.0), KnotForm.Octave), knot(1.0, hz(1400.0), KnotForm.Octave))),
                SeguePlan.Lane(LaneSide.INCOMING, Target.SWEEP_HZ, SegueUnit.HZ, listOf(knot(0.0, hz(650.0), KnotForm.Step), knot(0.50, hz(3200.0), KnotForm.Octave), knot(1.0, null, KnotForm.Octave))),
                SeguePlan.Lane(LaneSide.OUTGOING, Target.BASS_BAND, SegueUnit.DB, listOf(knot(0.0, db(0.0), KnotForm.Step), knot(0.48, db(0.0)), knot(0.54, db(-22.0)), knot(1.0, db(-22.0)))),
                SeguePlan.Lane(LaneSide.INCOMING, Target.BASS_BAND, SegueUnit.DB, listOf(knot(0.0, db(-20.0), KnotForm.Step), knot(0.48, db(-18.0)), knot(0.54, db(0.0)), knot(1.0, db(0.0)))),
            )
            MixStyleId.FILTER_HANDOVER -> listOf(
                SeguePlan.Lane(LaneSide.OUTGOING, Target.LEVEL, SegueUnit.DB, listOf(knot(0.0, db(0.0), KnotForm.Step), knot(0.55, db(-2.5)), knot(1.0, null))),
                SeguePlan.Lane(LaneSide.INCOMING, Target.LEVEL, SegueUnit.DB, listOf(knot(0.0, null, KnotForm.Step), knot(0.45, db(-2.5)), knot(1.0, db(0.0)))),
                SeguePlan.Lane(LaneSide.OUTGOING, Target.SWEEP_HZ, SegueUnit.HZ, listOf(knot(0.0, null, KnotForm.Step), knot(0.45, hz(4200.0), KnotForm.Octave), knot(1.0, hz(480.0), KnotForm.Octave))),
                SeguePlan.Lane(LaneSide.INCOMING, Target.RISE_HZ, SegueUnit.HZ, listOf(knot(0.0, hz(420.0), KnotForm.Step), knot(0.45, hz(120.0), KnotForm.Octave), knot(1.0, null, KnotForm.Octave))),
            )
            MixStyleId.EARLY_HANDOVER -> listOf(
                SeguePlan.Lane(LaneSide.OUTGOING, Target.LEVEL, SegueUnit.DB, listOf(knot(0.0, db(0.0), KnotForm.Step), knot(0.38, db(-3.0)), knot(0.80, db(-14.0)), knot(1.0, null))),
                SeguePlan.Lane(LaneSide.INCOMING, Target.LEVEL, SegueUnit.DB, listOf(knot(0.0, null, KnotForm.Step), knot(0.35, db(-1.5)), knot(1.0, db(0.0)))),
                SeguePlan.Lane(LaneSide.OUTGOING, Target.BAND_CORE, SegueUnit.DB, listOf(knot(0.0, db(0.0), KnotForm.Step), knot(0.35, db(-6.0)), knot(1.0, db(-12.0)))),
                SeguePlan.Lane(LaneSide.OUTGOING, Target.BASS_BAND, SegueUnit.DB, listOf(knot(0.0, db(0.0), KnotForm.Step), knot(0.35, db(0.0)), knot(0.42, db(-22.0)), knot(1.0, db(-22.0)))),
                SeguePlan.Lane(LaneSide.INCOMING, Target.BASS_BAND, SegueUnit.DB, listOf(knot(0.0, db(-22.0), KnotForm.Step), knot(0.35, db(-22.0)), knot(0.42, db(0.0)), knot(1.0, db(0.0)))),
            )
            MixStyleId.QUICK_SWAP -> listOf(
                SeguePlan.Lane(LaneSide.OUTGOING, Target.LEVEL, SegueUnit.DB, listOf(knot(0.0, db(0.0), KnotForm.Step), knot(0.48, db(-1.0)), knot(1.0, null))),
                SeguePlan.Lane(LaneSide.INCOMING, Target.LEVEL, SegueUnit.DB, listOf(knot(0.0, null, KnotForm.Step), knot(0.48, db(-1.0)), knot(1.0, db(0.0)))),
                SeguePlan.Lane(LaneSide.OUTGOING, Target.BASS_BAND, SegueUnit.DB, listOf(knot(0.0, db(0.0), KnotForm.Step), knot(0.48, db(0.0)), knot(0.52, db(-24.0)), knot(1.0, db(-24.0)))),
                SeguePlan.Lane(LaneSide.INCOMING, Target.BASS_BAND, SegueUnit.DB, listOf(knot(0.0, db(-24.0), KnotForm.Step), knot(0.48, db(-24.0)), knot(0.52, db(0.0)), knot(1.0, db(0.0)))),
            )
            MixStyleId.BEAT_ECHO_OUT -> listOf(
                SeguePlan.Lane(LaneSide.OUTGOING, Target.LEVEL, SegueUnit.DB, listOf(knot(0.0, db(0.0), KnotForm.Step), knot(0.35, db(-2.0)), knot(0.75, db(-12.0)), knot(1.0, null))),
                SeguePlan.Lane(LaneSide.INCOMING, Target.LEVEL, SegueUnit.DB, listOf(knot(0.0, null, KnotForm.Step), knot(0.35, db(-1.5)), knot(1.0, db(0.0)))),
                SeguePlan.Lane(LaneSide.OUTGOING, Target.SEND_ECHO, SegueUnit.RATIO, listOf(knot(0.0, ratio(0.0), KnotForm.Step), knot(0.30, ratio(0.55)), knot(0.85, ratio(0.65)), knot(1.0, ratio(0.0)))),
                SeguePlan.Lane(LaneSide.OUTGOING, Target.BASS_BAND, SegueUnit.DB, listOf(knot(0.0, db(0.0), KnotForm.Step), knot(0.32, db(0.0)), knot(0.38, db(-22.0)), knot(1.0, db(-22.0)))),
                SeguePlan.Lane(LaneSide.INCOMING, Target.BASS_BAND, SegueUnit.DB, listOf(knot(0.0, db(-22.0), KnotForm.Step), knot(0.32, db(-22.0)), knot(0.38, db(0.0)), knot(1.0, db(0.0)))),
            )
            MixStyleId.ECHO_OUT -> listOf(
                SeguePlan.Lane(LaneSide.OUTGOING, Target.LEVEL, SegueUnit.DB, listOf(knot(0.0, db(0.0), KnotForm.Step), knot(0.45, db(-4.0)), knot(1.0, null))),
                SeguePlan.Lane(LaneSide.INCOMING, Target.LEVEL, SegueUnit.DB, listOf(knot(0.0, null, KnotForm.Step), knot(0.40, db(-4.0)), knot(1.0, db(0.0)))),
                SeguePlan.Lane(LaneSide.OUTGOING, Target.SEND_ECHO, SegueUnit.RATIO, listOf(knot(0.0, ratio(0.0), KnotForm.Step), knot(0.25, ratio(0.45)), knot(0.85, ratio(0.55)), knot(1.0, ratio(0.0)))),
                SeguePlan.Lane(LaneSide.INCOMING, Target.RISE_HZ, SegueUnit.HZ, listOf(knot(0.0, hz(260.0), KnotForm.Step), knot(0.55, null, KnotForm.Octave), knot(1.0, null, KnotForm.Step))),
            )
        }
    }

    private fun bestTempoRatio(outBpm: Double, inBpm: Double): Double {
        val candidates = doubleArrayOf(inBpm / outBpm, (inBpm * 2.0) / outBpm, (inBpm * 0.5) / outBpm)
        return candidates.minByOrNull { abs(ln(it)) } ?: (inBpm / outBpm)
    }

    private fun adjustedIncomingBpm(outBpm: Double, inBpm: Double): Double {
        val candidates = doubleArrayOf(inBpm, inBpm * 2.0, inBpm * 0.5)
        return candidates.minByOrNull { abs(ln(it / outBpm)) } ?: inBpm
    }

    private fun tailVocalDensity(t: TrackAnalysis): Double {
        if (t.bars <= 0) return 0.0
        val from = (t.bars - 8).coerceAtLeast(0)
        var sum = 0.0
        var n = 0
        for (i in from until t.bars) {
            sum += t.barVocalRisk.getOrElse(i) { 0f }
            n++
        }
        return if (n > 0) sum / n else 0.0
    }

    private fun headVocalDensity(t: TrackAnalysis): Double {
        if (t.bars <= 0) return 0.0
        val upto = min(8, t.bars)
        var sum = 0.0
        for (i in 0 until upto) sum += t.barVocalRisk.getOrElse(i) { 0f }
        return if (upto > 0) sum / upto else 0.0
    }

    private fun chooseOutgoingAnchor(t: TrackAnalysis, spanSec: Double): Double {
        val raw = (t.contentEnd - spanSec).coerceAtLeast(t.contentStart)
        if (t.bars <= 0) return raw
        val barIdx = t.barAt(raw).coerceIn(0, t.bars - 1)
        val snapped = t.barStarts[barIdx]
        return if (abs(snapped - raw) <= 2.5) snapped.coerceAtLeast(t.contentStart) else raw
    }

    private fun chooseIncomingAnchor(t: TrackAnalysis): Double {
        if (t.bars <= 0) return t.contentStart
        val firstBar = t.barStarts.firstOrNull { it >= t.contentStart - 0.15 } ?: t.contentStart
        return if (firstBar - t.contentStart <= 2.5) firstBar else t.contentStart
    }

    private fun describePlanLanes(plan: SeguePlan): String {
        val hasEcho = plan.lanes.any { it.target == Target.SEND_ECHO }
        val hasSweep = plan.lanes.any { it.target == Target.SWEEP_HZ || it.target == Target.RISE_HZ }
        val hasBass = plan.lanes.any { it.target == Target.BASS_BAND }
        return when {
            hasEcho && hasSweep -> "Filter & Echo Blend"
            hasEcho -> "Echo Handover"
            hasSweep && hasBass -> "Filter Sweep & Bass Swap"
            hasSweep -> "Filter Handover"
            hasBass -> "Isolator Bass Swap"
            plan.pulse.state == PulseState.LOCKED -> "Beat-Matched Blend"
            else -> "Smooth Crossfade"
        }
    }

    private fun detectBassSwapFraction(plan: SeguePlan?): Float? {
        val bassLane = plan?.lanes?.firstOrNull { it.side == LaneSide.OUTGOING && it.target == Target.BASS_BAND } ?: return null
        val drop = bassLane.knots.firstOrNull { (it.valueMilli ?: 0L) <= -12_000L } ?: return null
        return (drop.t.toFloat() / SegueFormat.T_MAX.toFloat()).coerceIn(0.05f, 0.95f)
    }

    private fun sampleLevelFader(plan: SeguePlan?, side: LaneSide, points: Int, defaultOut: Boolean): FloatArray {
        val lane = plan?.lanes?.firstOrNull { it.side == side && it.target == Target.LEVEL }
        if (lane == null) {
            return FloatArray(points) { i ->
                val u = i.toFloat() / (points - 1).coerceAtLeast(1)
                if (defaultOut) (1f - u).coerceIn(0f, 1f) else u.coerceIn(0f, 1f)
            }
        }
        val curve = LaneCurve(lane)
        return FloatArray(points) { i ->
            val t = (i.toDouble() / (points - 1).coerceAtLeast(1)) * SegueFormat.T_MAX
            if (curve.isNull(t)) 0f
            else 10.0.pow(curve.value(t) / 20.0).toFloat().coerceIn(0f, 1f)
        }
    }

    private fun sampleThreeBandWave(
        analysis: TrackAnalysis?,
        anchorSec: Double,
        spanSec: Double,
        points: Int,
        seed: Int,
    ): Triple<FloatArray, FloatArray, FloatArray> {
        val low = FloatArray(points)
        val mid = FloatArray(points)
        val high = FloatArray(points)
        if (analysis != null && analysis.bars > 0) {
            for (i in 0 until points) {
                val sec = anchorSec + (i.toDouble() / (points - 1).coerceAtLeast(1)) * spanSec
                val bar = analysis.barAt(sec).coerceIn(0, analysis.bars - 1)
                fun normDb(db: Float): Float = ((db + 48f) / 44f).coerceIn(0.08f, 1f)
                low[i] = normDb(analysis.barLowDb.getOrElse(bar) { -24f })
                mid[i] = normDb(analysis.barDb.getOrElse(bar) { -20f }) * 0.82f
                high[i] = normDb(analysis.barHighDb.getOrElse(bar) { -28f }) * 0.62f
            }
        } else {
            var s = seed xor 0x5bd1e995
            for (i in 0 until points) {
                s = s xor (s shl 13)
                s = s xor (s ushr 17)
                s = s xor (s shl 5)
                val base = 0.38f + ((s and 0xff) / 255f) * 0.48f
                low[i] = base.coerceIn(0.15f, 0.95f)
                mid[i] = (base * 0.76f).coerceIn(0.10f, 0.80f)
                high[i] = (base * 0.50f).coerceIn(0.06f, 0.58f)
            }
        }
        return Triple(low, mid, high)
    }

    internal fun camelotCompatibility(
        keyA: Int,
        strengthA: Double,
        keyB: Int,
        strengthB: Double,
    ): Double {
        if (keyA !in 0..23 || keyB !in 0..23 || strengthA < 0.35 || strengthB < 0.35) return 0.65
        fun camelot(k: Int): Pair<Int, Boolean> {
            val major = k < 12
            val tonic = if (major) k else Math.floorMod(k - 12 + 3, 12)
            return (Math.floorMod(tonic * 7 + 7, 12) + 1) to major
        }
        val (na, la) = camelot(keyA)
        val (nb, lb) = camelot(keyB)
        val dist = min(Math.floorMod(na - nb, 12), Math.floorMod(nb - na, 12)) + if (la != lb) 1 else 0
        return when {
            dist == 0 -> 1.0
            dist == 1 -> 0.88
            dist == 2 -> 0.52
            else -> 0.22
        }
    }
}
