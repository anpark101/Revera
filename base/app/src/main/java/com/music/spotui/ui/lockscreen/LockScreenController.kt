/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * app/src/main/java/com/music/bitchord/ui/lockscreen/LockScreenController.kt (v1.12).
 * Integrated for Revera.
 */
package com.music.spotui.ui.lockscreen

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.util.Log
import com.music.spotui.data.preferences.LockScreenPrefs
import com.music.spotui.di.Graph
import com.music.spotui.di.SongPlayer

/**
 * Coordinates the full-screen lock screen player ([LockScreenActivity]) with Android's screen
 * lifecycle (`ACTION_SCREEN_OFF`, `ACTION_SCREEN_ON`, `ACTION_USER_PRESENT`) and live playback.
 *
 * When the screen turns off while audio is playing (or paused with a loaded track when
 * [LockScreenPrefs.whenPaused] is enabled), pre-launching [LockScreenActivity] places it at the
 * top of the lock-screen window stack so waking the phone reveals the music player immediately
 * with zero flash of the system lock screen.
 */
object LockScreenController {
    private const val TAG = "LockScreen"

    @Volatile
    var isVisible: Boolean = false
        internal set

    /**
     * Set when the user explicitly dismisses the lock screen player (back gesture) while the
     * phone remains locked so subsequent screen-on wakes do not re-launch it until unlocked or
     * until the screen goes off again.
     */
    @Volatile
    private var dismissedWhileLocked: Boolean = false

    /** Preserves open/closed state of the lock screen lyrics sheet across screen-off cycles. */
    @Volatile
    var lyricsOpen: Boolean = false

    @Volatile
    private var receiverRegistered: Boolean = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    val active = isPlaybackActiveForLockScreen()
                    onScreenOff(context, active = active)
                }
                Intent.ACTION_SCREEN_ON -> {
                    val active = isPlaybackActiveForLockScreen()
                    onScreenOn(context, active = active)
                }
                Intent.ACTION_USER_PRESENT -> onUserPresent()
            }
        }
    }

    /** Registers the process-wide screen state receiver once from [app.myspoti.MyspotiApplication]. */
    fun register(context: Context) {
        if (receiverRegistered) return
        if (com.music.spotui.ui.tv.Tv.isTv(context)) return
        val app = context.applicationContext
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                app.registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                app.registerReceiver(screenReceiver, filter)
            }
            receiverRegistered = true
        }.onFailure { err ->
            Log.w(TAG, "Could not register lock screen receiver", err)
        }
    }

    private fun isPlaybackActiveForLockScreen(): Boolean {
        val playing = runCatching { SongPlayer.isPlaying() || SongPlayer.isBuffering }.getOrDefault(false)
        if (playing) return true
        if (!LockScreenPrefs.whenPausedVolatile) return false
        val hasTrack = runCatching { Graph.currentSongState.title.value.isNotBlank() }.getOrDefault(false)
        return hasTrack
    }

    fun onScreenOff(context: Context, active: Boolean) {
        dismissedWhileLocked = false
        if (active) show(context)
    }

    fun onScreenOn(context: Context, active: Boolean) {
        if (!active || dismissedWhileLocked || isVisible) return
        show(context)
    }

    fun onUserPresent() {
        dismissedWhileLocked = false
    }

    internal fun onDismissedByUser() {
        dismissedWhileLocked = true
    }

    fun show(context: Context) {
        if (!LockScreenPrefs.enabledVolatile) return
        if (!LockScreenAccess.canDrawOverlays(context)) return
        val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        // Only launch when the phone is locked OR the screen is off (about to lock).
        if (keyguard != null && !keyguard.isKeyguardLocked && isScreenInteractive(context)) return
        runCatching {
            context.startActivity(
                Intent(context, LockScreenActivity::class.java).apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_NO_ANIMATION or
                            Intent.FLAG_ACTIVITY_NO_USER_ACTION,
                    )
                },
            )
        }.onFailure { err ->
            Log.w(TAG, "Could not show lock screen player", err)
        }
    }

    private fun isScreenInteractive(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        return pm?.isInteractive ?: true
    }
}
