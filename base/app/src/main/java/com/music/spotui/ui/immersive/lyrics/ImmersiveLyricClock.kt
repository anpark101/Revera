/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/player/PlayerLyrics.kt at edc1e6f.
 * Modified for Myspoti, 2026-10 / Revera, 2026-11.
 */
package com.music.spotui.ui.immersive.lyrics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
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
import com.music.spotui.ui.look.LyricClock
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
    }

    internal var lastReadMs = startMs
    internal var lastReadAtMs = Double.NaN
}

private fun nanosToMs(nanos: Long): Double = nanos / 1_000_000.0

/** A frame time this close to [System.nanoTime] is on the same clock. */
private const val SAME_CLOCK_NANOS = 250_000_000L

/** Maximum age of a raw [SongPlayer] sample anchor on [System.nanoTime] before falling back. */
private const val MAX_SAMPLE_AGE_NANOS = 30_000_000_000L

/** A reading this far from where the last one carried on to is a seek, not playback. */
private const val SEEK_JUMP_MS = 800L

/** How often the position is looked at while paused, for a seek or sync-offset tweak. */
private const val PAUSED_POLL_MS = 120L

/** The word sweep's top rate (word-synced lyrics); the line-synced ones need far fewer (see [LYRICS_LINE_FPS]). */
internal const val LYRICS_WORD_FPS = 60
/** Line-synced lyrics: 30 fps keeps line handovers crisp without holding 120 Hz. */
internal const val LYRICS_LINE_FPS = 30

internal fun defaultPlayerPosition(): Long = SongPlayer.getCurrentPosition().coerceAtLeast(0L)

/** Where the song whose words are shown is: during the first half of a mix, the song going out. */
internal var lyricsPosition: () -> Long = ::defaultPlayerPosition

@Composable
internal fun rememberLyricsPlayhead(trackKey: Any, playing: Boolean, fps: Int = LYRICS_WORD_FPS): LyricsPlayhead {
    val context = LocalContext.current
    fun currentShiftPair(): Pair<Long, Int> = OutputLag.ms() to LyricsAppearancePrefs.offsetMs(context)
    fun initialAdjusted(): Long {
        val (lag, userOffset) = currentShiftPair()
        return adjustedLyricsPositionMs(lyricsPosition(), lag, userOffset)
    }

    val head = remember(trackKey) { LyricsPlayhead(initialAdjusted()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val energy by app.myspoti.power.EnergySettings.state.collectAsStateWithLifecycle()
    val effectiveFps = minOf(fps, energy.policy.lyricsFps).coerceIn(1, 120)
    val minFrameIntervalNanos = if (effectiveFps >= 60) 14_000_000L else (1_000_000_000L / effectiveFps) - 2_000_000L

    LaunchedEffect(head, playing, lifecycle, minFrameIntervalNanos) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (!playing) {
                while (isActive) {
                    val (lag, userOffset) = currentShiftPair()
                    val position = adjustedLyricsPositionMs(lyricsPosition(), lag, userOffset)
                    head.engine.hold(position, nanosToMs(System.nanoTime()))
                    head.clock.longValue = position
                    head.lastReadMs = position
                    head.lastReadAtMs = Double.NaN
                    delay(PAUSED_POLL_MS)
                }
            } else {
                head.engine.restart()
                head.lastReadAtMs = Double.NaN
                var lastTickNanos = 0L
                var lastDisc = Long.MIN_VALUE
                while (isActive) {
                    withFrameNanos { frameNanos ->
                        val system = System.nanoTime()
                        val alignedNanos = if (abs(system - frameNanos) < SAME_CLOCK_NANOS) frameNanos else system
                        val (lag, userOffset) = currentShiftPair()
                        val customBlend = lyricsPosition !== ::defaultPlayerPosition
                        val sample = if (customBlend) null else SongPlayer.lyricSample()
                        val disc = (head.discontinuity shl 36) xor
                            ((sample?.discontinuity ?: 0L) shl 20) xor
                            ((lag - userOffset.toLong()) and 0xFFFFFL)

                        if (disc == lastDisc && alignedNanos - lastTickNanos < minFrameIntervalNanos) {
                            return@withFrameNanos
                        }
                        lastTickNanos = alignedNanos
                        lastDisc = disc

                        val now = nanosToMs(alignedNanos)
                        val moving = if (customBlend) SongPlayer.positionMoving() else (sample?.playing == true)
                        if (!moving) {
                            val rawHeld = if (!customBlend && sample != null && sample.hasNanosAnchor) sample.rawPositionMs else lyricsPosition()
                            val held = adjustedLyricsPositionMs(rawHeld, lag, userOffset)
                            head.engine.hold(held, now)
                            head.clock.longValue = held
                            head.lastReadMs = held
                            head.lastReadAtMs = Double.NaN
                            return@withFrameNanos
                        }

                        val ageNanos = if (sample != null && sample.hasNanosAnchor) alignedNanos - sample.sampledAtNanos else Long.MAX_VALUE
                        val validAnchor = sample != null && sample.hasNanosAnchor && ageNanos in -SAME_CLOCK_NANOS..MAX_SAMPLE_AGE_NANOS
                        val reportedMs: Long
                        val sampledAtMs: Double
                        if (validAnchor && sample != null) {
                            reportedMs = adjustedLyricsPositionMs(sample.rawPositionMs, lag, userOffset)
                            sampledAtMs = nanosToMs(sample.sampledAtNanos)
                        } else {
                            val extrapolated = adjustedLyricsPositionMs(lyricsPosition(), lag, userOffset)
                            if (!head.lastReadAtMs.isNaN() &&
                                abs(extrapolated - (head.lastReadMs + (now - head.lastReadAtMs))) > SEEK_JUMP_MS
                            ) {
                                head.announceJump()
                            }
                            head.lastReadMs = extrapolated
                            head.lastReadAtMs = now
                            reportedMs = extrapolated
                            sampledAtMs = Double.NaN
                        }

                        head.clock.longValue = head.engine.frame(
                            nowMs = now,
                            reportedMs = reportedMs,
                            sampledAtMs = sampledAtMs,
                            discontinuity = (head.discontinuity shl 36) xor
                                ((sample?.discontinuity ?: 0L) shl 20) xor
                                ((lag - userOffset.toLong()) and 0xFFFFFL),
                        )
                    }
                }
            }
        }
    }
    return head
}
