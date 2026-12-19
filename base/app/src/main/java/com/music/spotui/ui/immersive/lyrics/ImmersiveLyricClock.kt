/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/player/PlayerLyrics.kt.
 * Integrated for Revera.
 */
package com.music.spotui.ui.immersive.lyrics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.music.spotui.di.OutputLag
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.components.LyricsAppearancePrefs
import com.music.spotui.ui.components.adjustedLyricsPositionMs
import com.music.spotui.ui.components.rememberLyricsAppearance
import com.music.spotui.ui.look.LyricClock
import com.music.spotui.ui.look.LyricClockReading
import com.music.spotui.ui.look.nanosToMs
import kotlinx.coroutines.isActive
import kotlin.math.abs

/** A frame time this close to [System.nanoTime] is on the same clock. */
private const val SAME_CLOCK_NANOS = 250_000_000L

/** Unthrottled native display vsync (60–120 Hz) matching BitChord v1.11. */
internal const val LYRICS_WORD_FPS = 120
internal const val LYRICS_LINE_FPS = 60

internal fun defaultPlayerPosition(): Long = SongPlayer.getCurrentPosition().coerceAtLeast(0L)

/** Where the song whose words are shown is: during the first half of a mix, the song going out. */
internal var lyricsPosition: () -> Long = ::defaultPlayerPosition

/**
 * Output latency not already compensated by the active audio player:
 * Media3's DefaultAudioSink (used by both [com.music.spotui.di.LocalPlayer] and
 * [com.music.spotui.di.NativeAudio]) already subtracts AudioTrack / Bluetooth A2DP latency from
 * `currentPosition`, just like BitChord's ExoPlayer. Only the non-Media3 WebView/Connect fallback
 * needs manual Bluetooth latency compensation.
 */
internal fun effectiveLyricsOutputLagMs(sample: SongPlayer.LyricSample? = SongPlayer.lyricSample()): Long =
    if (sample?.fromHardwareClock == true) 0L else OutputLag.ms()

/**
 * The lyric playhead of one track: [clock] is the song position in milliseconds, ticking smoothly
 * on every display vsync frame while playing (read it in draw lambdas, never in composition),
 * steered by discrete dated player snapshots through BitChord's [LyricClock].
 */
internal class LyricsPlayhead(startMs: Long) {
    val clock: MutableLongState = mutableLongStateOf(startMs)
    internal val engine = LyricClock(startMs)

    private val jumpState = mutableLongStateOf(0L)

    /** Changes whenever the lyrics are meant to jump: a seek, or a tap on a line. */
    val discontinuity: Long get() = jumpState.longValue

    /** The panel is about to seek: the next reading snaps cleanly to where the song landed. */
    fun announceJump() {
        jumpState.longValue++
    }
}

@Composable
internal fun rememberLyricsPlayhead(
    trackKey: Any,
    playing: Boolean,
    fps: Int = LYRICS_WORD_FPS,
    active: Boolean = true,
): LyricsPlayhead {
    val context = LocalContext.current
    val appearance = rememberLyricsAppearance()

    fun currentReading(isPlaying: Boolean): LyricClockReading {
        val userOffset = appearance.offsetMs.takeIf { it != 0 } ?: LyricsAppearancePrefs.offsetMs(context)
        val customBlend = lyricsPosition !== ::defaultPlayerPosition
        if (customBlend) {
            val lag = OutputLag.ms()
            val pos = adjustedLyricsPositionMs(lyricsPosition(), lag, userOffset)
            val totalShift = lag - userOffset.toLong()
            val disc = (SongPlayer.lyricReportTick.value shl 32) xor (totalShift and 0xFFFF_FFFFL)
            return LyricClockReading(
                positionMs = pos,
                sampledAtMs = Double.NaN,
                discontinuity = disc,
                isPlaying = isPlaying && SongPlayer.positionMoving(),
            )
        }
        val sample = SongPlayer.lyricSample()
        val lag = effectiveLyricsOutputLagMs(sample)
        val adjusted = adjustedLyricsPositionMs(sample.rawPositionMs, lag, userOffset)
        val sampledAtMs = if (sample.hasNanosAnchor && sample.sampledAtNanos > 0L) {
            nanosToMs(sample.sampledAtNanos)
        } else {
            Double.NaN
        }
        val totalShift = lag - userOffset.toLong()
        val disc = (sample.discontinuity shl 32) or (totalShift and 0xFFFF_FFFFL)
        return LyricClockReading(
            positionMs = adjusted,
            sampledAtMs = sampledAtMs,
            discontinuity = disc,
            isPlaying = isPlaying && sample.playing,
        )
    }

    val head = remember(trackKey) {
        LyricsPlayhead(Snapshot.withoutReadObservation { currentReading(playing).positionMs })
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val energy by app.myspoti.power.EnergySettings.state.collectAsStateWithLifecycle()
    val lowPowerCap = energy.policy.lyricsFps.takeIf { it in 1..59 }
    val minFrameIntervalNanos = if (lowPowerCap != null) (1_000_000_000L / lowPowerCap) - 1_500_000L else 0L

    // BitChord observer: reacts immediately to discrete player reports, pauses, seeks, and offset tweaks.
    LaunchedEffect(head, playing, active, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            snapshotFlow {
                SongPlayer.lyricReportTick.value
                val r = currentReading(playing)
                r.copy(discontinuity = r.discontinuity xor (head.discontinuity shl 48))
            }.collect { reading ->
                head.engine.observe(reading, nanosToMs(System.nanoTime()), active)?.let {
                    head.clock.longValue = it
                }
            }
        }
    }

    // BitChord vsync frame loop: one continuous loop per active run, steered in Double ms.
    LaunchedEffect(head, playing, active, lifecycle, minFrameIntervalNanos) {
        if (!playing || !active) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            head.engine.restart()
            var lastTickNanos = 0L
            var lastDisc = Long.MIN_VALUE
            while (isActive) {
                withFrameNanos { frameNanos ->
                    val system = System.nanoTime()
                    val now = if (abs(system - frameNanos) < SAME_CLOCK_NANOS) frameNanos else system
                    val rawReading = Snapshot.withoutReadObservation { currentReading(playing) }
                    val reading = rawReading.copy(
                        discontinuity = rawReading.discontinuity xor
                            (Snapshot.withoutReadObservation { head.discontinuity } shl 48),
                    )
                    if (minFrameIntervalNanos > 0L &&
                        reading.discontinuity == lastDisc &&
                        now - lastTickNanos < minFrameIntervalNanos
                    ) {
                        return@withFrameNanos
                    }
                    lastTickNanos = now
                    lastDisc = reading.discontinuity
                    head.clock.longValue = head.engine.frame(nanosToMs(now), reading)
                }
            }
        }
    }
    return head
}
