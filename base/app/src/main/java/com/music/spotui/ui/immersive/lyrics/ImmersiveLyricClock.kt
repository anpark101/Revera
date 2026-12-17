/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/player/PlayerLyrics.kt at v1.11 (2e7d9d37).
 * Integrated for Revera.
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
import com.music.spotui.ui.look.LyricClockReading
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.abs

private const val NANOS_PER_MS = 1_000_000L

/** A frame time this close to [System.nanoTime] is on the same clock. */
private const val SAME_CLOCK_NANOS = 250_000_000L

/** How often the position is observed while paused, for a seek or sync-offset tweak. */
private const val PAUSED_POLL_MS = 100L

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
 * steered by Media3's live hardware AudioTrack playout clock through BitChord v1.11's [LyricClock].
 */
internal class LyricsPlayhead(startMs: Long) {
    val clock: MutableLongState = mutableLongStateOf(startMs)
    internal val engine = LyricClock().also { it.hold(startMs, System.nanoTime() / NANOS_PER_MS, 0L) }

    /** Changes whenever the lyrics are meant to jump: a seek, or a tap on a line. */
    var discontinuity: Long = 0L
        private set

    /** The panel is about to seek: the next reading snaps cleanly to where the song landed. */
    fun announceJump() {
        discontinuity++
    }
}

@Composable
internal fun rememberLyricsPlayhead(
    trackKey: Any,
    playing: Boolean,
    fps: Int = LYRICS_WORD_FPS,
): LyricsPlayhead {
    val context = LocalContext.current
    fun initialAdjusted(): Long {
        val customBlend = lyricsPosition !== ::defaultPlayerPosition
        val sample = if (customBlend) null else SongPlayer.lyricSample()
        val raw = if (!customBlend && sample != null) sample.rawPositionMs else lyricsPosition()
        val lag = effectiveLyricsOutputLagMs(sample)
        val userOffset = LyricsAppearancePrefs.offsetMs(context)
        return adjustedLyricsPositionMs(raw, lag, userOffset)
    }

    val head = remember(trackKey) { LyricsPlayhead(initialAdjusted()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val energy by app.myspoti.power.EnergySettings.state.collectAsStateWithLifecycle()
    // Run at full native display vsync (60 / 90 / 120 Hz) like BitChord unless low-power battery saver explicitly caps FPS < 60.
    val lowPowerCap = energy.policy.lyricsFps.takeIf { it in 1..59 }
    val minFrameIntervalNanos = if (lowPowerCap != null) (1_000_000_000L / lowPowerCap) - 1_500_000L else 0L

    LaunchedEffect(head, playing, lifecycle, minFrameIntervalNanos) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            fun readAt(nowNanos: Long): Pair<LyricClockReading, Float> {
                val nowMs = nowNanos / NANOS_PER_MS
                val userOffset = LyricsAppearancePrefs.offsetMs(context)
                val customBlend = lyricsPosition !== ::defaultPlayerPosition
                if (customBlend) {
                    val lag = OutputLag.ms()
                    val pos = adjustedLyricsPositionMs(lyricsPosition(), lag, userOffset)
                    val disc = (head.discontinuity shl 36) xor ((lag - userOffset.toLong()) and 0xFFFFFL)
                    return LyricClockReading(
                        positionMs = pos,
                        sampledAtMs = nowMs,
                        discontinuity = disc,
                        isPlaying = playing && SongPlayer.positionMoving(),
                    ) to 1f
                }
                val sample = SongPlayer.lyricSample()
                val lag = effectiveLyricsOutputLagMs(sample)
                val adjusted = adjustedLyricsPositionMs(sample.rawPositionMs, lag, userOffset)
                val sampledAtMs = if (sample.hasNanosAnchor && sample.sampledAtNanos != 0L) {
                    (sample.sampledAtNanos / NANOS_PER_MS).coerceAtMost(nowMs)
                } else {
                    nowMs
                }
                val disc = (head.discontinuity shl 36) xor
                    (sample.discontinuity shl 16) xor
                    ((lag - userOffset.toLong()) and 0xFFFFL)
                return LyricClockReading(
                    positionMs = adjusted,
                    sampledAtMs = sampledAtMs,
                    discontinuity = disc,
                    isPlaying = playing && sample.playing,
                ) to sample.rate
            }

            if (!playing) {
                while (isActive) {
                    val nowNanos = System.nanoTime()
                    val (reading, _) = readAt(nowNanos)
                    head.clock.longValue = head.engine.observe(
                        reading = reading,
                        nowMs = nowNanos / NANOS_PER_MS,
                        active = false,
                    )
                    delay(PAUSED_POLL_MS)
                }
            } else {
                var lastTickNanos = 0L
                var lastDisc = Long.MIN_VALUE
                while (isActive) {
                    withFrameNanos { frameNanos ->
                        val system = System.nanoTime()
                        val alignedNanos = if (abs(system - frameNanos) < SAME_CLOCK_NANOS) frameNanos else system
                        val (reading, rate) = readAt(alignedNanos)
                        if (minFrameIntervalNanos > 0L &&
                            reading.discontinuity == lastDisc &&
                            alignedNanos - lastTickNanos < minFrameIntervalNanos
                        ) {
                            return@withFrameNanos
                        }
                        lastTickNanos = alignedNanos
                        lastDisc = reading.discontinuity
                        head.clock.longValue = head.engine.frame(
                            nowMs = alignedNanos / NANOS_PER_MS,
                            reading = reading,
                            rate = rate,
                        )
                    }
                }
            }
        }
    }
    return head
}
