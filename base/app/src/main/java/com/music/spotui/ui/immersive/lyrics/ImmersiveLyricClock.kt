/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/player/PlayerLyrics.kt at edc1e6f.
 * Modified for Myspoti, 2026-10; TV VSYNC & engine-timestamp sync enhancements for Revera, 2026-11.
 *
 * Changes: BitChord's LyricPlayhead / rememberLyricClock, fed by stamped engine readings from
 * SongPlayer.getLyricsEngineSample() (or 200 ms player samples for LocalPlayer / mixes) so
 * LyricClock's multi-second rate window and monotonic drift glide work as designed, plus optional
 * user sync offset for HDMI / Bluetooth audio latency.
 */
package com.music.spotui.ui.immersive.lyrics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.components.rememberLyricsOffsetMs
import com.music.spotui.ui.look.LyricClock
import com.music.spotui.ui.tv.Tv
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.abs

/**
 * The lyric playhead of one track: [clock] is the song position in milliseconds, ticking on
 * every frame while playing (read it in draw lambdas, never in composition), steered by the
 * player's own position through a [LyricClock].
 */
internal class LyricsPlayhead(startMs: Long) {
    val clock: MutableLongState = mutableLongStateOf(startMs)
    internal val engine = LyricClock(startMs)

    /** Changes whenever the lyrics are meant to jump: a seek, or a tap on a line. */
    var discontinuity: Long = 0L
        private set

    /** The panel is about to seek: the next reading is where the song landed, not a bad one. */
    fun announceJump() {
        discontinuity++
        sampledAtMs = Double.NaN
    }

    internal var lastReadMs = startMs
    internal var lastReadAtMs = Double.NaN
    internal var sampledMs = startMs
    internal var sampledAtMs = Double.NaN
}

private fun nanosToMs(nanos: Long): Double = nanos / 1_000_000.0

/** A frame time this close to [System.nanoTime] is on the same clock. */
private const val SAME_CLOCK_NANOS = 250_000_000L

/** A reading this far from where the last one carried on to is a seek, not playback. */
private const val SEEK_JUMP_MS = 800L

/** Spacing between synthetic/local player readings so LyricClock's 8-sample ring spans ~1.6 s. */
private const val SAMPLE_WINDOW_STEP_MS = 200.0

/** How often the position is looked at while paused, for a seek made from elsewhere. */
private const val PAUSED_POLL_MS = 200L

/** The word sweep's top rate (word-synced lyrics); the line-synced ones need far fewer (see [LYRICS_LINE_FPS]). */
internal const val LYRICS_WORD_FPS = 60
/** Line-synced lyrics: fast enough that line cues land within a single 30 Hz frame. */
internal const val LYRICS_LINE_FPS = 30

/** A frame's own time within the period (see rememberFrameClock). */
private const val FRAME_SLACK_MS = 4L

private fun playerPosition(): Long = SongPlayer.getCurrentPosition().coerceAtLeast(0L)
private val DEFAULT_LYRICS_POSITION: () -> Long = ::playerPosition

/** Where the song whose words are shown is: during the first half of a mix, the song going out. */
internal var lyricsPosition: () -> Long = DEFAULT_LYRICS_POSITION

/**
 * The song position, ticking while [playing]: [fps] frames a second at most, VSYNC-locked on TV
 * and 60 Hz displays so frame work never causes missed-VSYNC judder, while still letting phone
 * LTPO screens step down at lower rates.
 */
@Composable
internal fun rememberLyricsPlayhead(trackKey: Any, playing: Boolean, fps: Int = LYRICS_WORD_FPS): LyricsPlayhead {
    val context = LocalContext.current
    val isTv = remember(context) { Tv.isTv(context) }
    val offsetMs by rememberUpdatedState(rememberLyricsOffsetMs())
    val head = remember(trackKey) { LyricsPlayhead((lyricsPosition() + offsetMs).coerceAtLeast(0L)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val energy by app.myspoti.power.EnergySettings.state.collectAsStateWithLifecycle()
    // TVs run on mains power with 60 Hz panels (TvCaps turns saver on only to skip heavy phone effects).
    val targetFps = if (isTv) fps.coerceIn(1, 60) else minOf(fps, energy.policy.lyricsFps).coerceIn(1, 120)
    val periodMs = 1000L / targetFps
    LaunchedEffect(head, playing, lifecycle, targetFps, isTv) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (!playing) {
                while (isActive) {
                    val position = lyricsPosition()
                    head.engine.hold(position, nanosToMs(System.nanoTime()))
                    head.clock.longValue = (position + offsetMs).coerceAtLeast(0L)
                    head.lastReadMs = position
                    head.lastReadAtMs = Double.NaN
                    head.sampledAtMs = Double.NaN
                    delay(PAUSED_POLL_MS)
                }
            } else {
                head.engine.restart()
                head.lastReadAtMs = Double.NaN
                head.sampledAtMs = Double.NaN
                var lastEmitNanos = 0L
                val minStepNanos = if (targetFps >= 60) 0L else (1_000_000_000L / targetFps) - 2_500_000L
                while (isActive) {
                    withFrameNanos { frameNanos ->
                        if (minStepNanos > 0L && lastEmitNanos != 0L && frameNanos - lastEmitNanos < minStepNanos) {
                            return@withFrameNanos
                        }
                        lastEmitNanos = frameNanos
                        val system = System.nanoTime()
                        val now = nanosToMs(if (abs(system - frameNanos) < SAME_CLOCK_NANOS) frameNanos else system)
                        val position = lyricsPosition()
                        if (!SongPlayer.positionMoving()) {
                            head.engine.hold(position, now)
                            head.clock.longValue = (position + offsetMs).coerceAtLeast(0L)
                            head.lastReadMs = position
                            head.lastReadAtMs = Double.NaN
                            head.sampledAtMs = Double.NaN
                            return@withFrameNanos
                        }
                        val jumped = !head.lastReadAtMs.isNaN() &&
                            abs(position - (head.lastReadMs + (now - head.lastReadAtMs))) > SEEK_JUMP_MS
                        if (jumped) {
                            head.announceJump()
                        }
                        head.lastReadMs = position
                        head.lastReadAtMs = now

                        val engineSample = if (lyricsPosition === DEFAULT_LYRICS_POSITION) SongPlayer.getLyricsEngineSample() else null
                        val reportMs: Long
                        val reportAtMs: Double
                        if (engineSample != null) {
                            reportMs = engineSample.first
                            reportAtMs = engineSample.second
                        } else {
                            if (head.sampledAtMs.isNaN() || jumped || now - head.sampledAtMs >= SAMPLE_WINDOW_STEP_MS) {
                                head.sampledMs = position
                                head.sampledAtMs = now
                            }
                            reportMs = head.sampledMs
                            reportAtMs = head.sampledAtMs
                        }

                        val raw = head.engine.frame(
                            nowMs = now,
                            reportedMs = reportMs,
                            sampledAtMs = reportAtMs,
                            discontinuity = head.discontinuity,
                        )
                        head.clock.longValue = (raw + offsetMs).coerceAtLeast(0L)
                    }
                    // On phones at reduced FPS, sleep between frames so 120 Hz LTPO panels step down;
                    // on TV / 60 fps, stay strictly VSYNC-paced with zero sleep-induced missed frames.
                    if (!isTv && targetFps < 60) {
                        delay((periodMs - FRAME_SLACK_MS).coerceAtLeast(0))
                    }
                }
            }
        }
    }
    return head
}
