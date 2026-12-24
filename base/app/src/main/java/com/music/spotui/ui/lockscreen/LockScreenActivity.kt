/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * app/src/main/java/com/music/bitchord/ui/lockscreen/LockScreenActivity.kt (v1.12).
 * Integrated for Revera.
 */
package com.music.spotui.ui.lockscreen

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.myspoti.MainActivity
import com.music.spotui.data.preferences.LockScreenPrefs
import com.music.spotui.di.AppForeground
import com.music.spotui.ui.components.CanvasPlayer
import com.music.spotui.ui.immersive.ImmersiveTheme
import com.music.spotui.ui.look.ProvideLook
import com.music.spotui.ui.theme.SpotuiTheme

/**
 * Full-screen music player displayed over Android's keyguard (`setShowWhenLocked(true)`).
 *
 * Runs in an isolated task (`taskAffinity=""`, `excludeFromRecents="true"`, `singleInstance`) so
 * locking/unlocking never pulls [MainActivity]'s task over the keyguard or exposes private pages.
 * Automatically closes as soon as the user unlocks (`ACTION_USER_PRESENT`).
 */
class LockScreenActivity : ComponentActivity() {

    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_USER_PRESENT) closeQuietly()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setShowWhenLocked(true)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)

        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.navigationBars())
        }

        val filter = IntentFilter(Intent.ACTION_USER_PRESENT)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(unlockReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(unlockReceiver, filter)
        }

        val cameraManager = getSystemService(CameraManager::class.java)
        val torchCameraId = findTorchCamera(cameraManager)

        setContent {
            val keepAwake = LockScreenPrefs.keepAwake
            LaunchedEffect(keepAwake) {
                if (keepAwake) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            var torchOn by remember { mutableStateOf(false) }
            var resetKey by remember { mutableIntStateOf(0) }

            DisposableEffect(cameraManager, torchCameraId) {
                if (cameraManager == null || torchCameraId == null) {
                    return@DisposableEffect onDispose {}
                }
                val callback = object : CameraManager.TorchCallback() {
                    override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                        if (cameraId == torchCameraId) torchOn = enabled
                    }
                }
                cameraManager.registerTorchCallback(callback, null)
                onDispose { cameraManager.unregisterTorchCallback(callback) }
            }

            BackHandler {
                LockScreenController.onDismissedByUser()
                closeQuietly()
            }

            SpotuiTheme {
                ProvideLook {
                    ImmersiveTheme(dark = true) {
                        LockScreenPlayer(
                            resetKey = resetKey,
                            onUnlock = {
                                requestUnlock(
                                    onSucceeded = { closeQuietly() },
                                    onCancelled = { resetKey++ },
                                )
                            },
                            onOpenApp = {
                                requestUnlock(
                                    onSucceeded = {
                                        startActivity(
                                            Intent(this@LockScreenActivity, MainActivity::class.java)
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                                        )
                                        closeQuietly()
                                    },
                                    onCancelled = { resetKey++ },
                                )
                            },
                            onOpenCamera = { openCameraOverLockScreen() },
                            torchAvailable = torchCameraId != null,
                            torchOn = torchOn,
                            onToggleTorch = {
                                val id = torchCameraId ?: return@LockScreenPlayer
                                runCatching { cameraManager?.setTorchMode(id, !torchOn) }
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val isPreview = intent?.getBooleanExtra(EXTRA_PREVIEW, false) == true
        val keyguard = getSystemService(KeyguardManager::class.java)
        val pm = getSystemService(android.os.PowerManager::class.java)
        // If already unlocked while screen is interactive (and not an explicit Settings preview), close immediately.
        if (!isPreview && keyguard?.isKeyguardLocked == false && pm?.isInteractive == true) {
            closeQuietly()
            return
        }
        LockScreenController.isVisible = true
        if (LockScreenPrefs.animatedArtwork) {
            CanvasPlayer.onForeground()
        }
    }

    override fun onStop() {
        LockScreenController.isVisible = false
        if (!AppForeground.inForeground) {
            CanvasPlayer.onBackground()
        }
        super.onStop()
    }

    override fun onDestroy() {
        LockScreenController.isVisible = false
        runCatching { unregisterReceiver(unlockReceiver) }
        super.onDestroy()
    }

    private fun requestUnlock(onSucceeded: () -> Unit, onCancelled: () -> Unit = {}) {
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard == null || !keyguard.isKeyguardLocked) {
            onSucceeded()
            return
        }
        keyguard.requestDismissKeyguard(
            this,
            object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() = onSucceeded()
                override fun onDismissCancelled() = onCancelled()
                override fun onDismissError() = onCancelled()
            },
        )
    }

    private fun openCameraOverLockScreen() {
        val secure = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { startActivity(secure) }.isSuccess) return
        val fallback = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(fallback) }
    }

    private fun closeQuietly() {
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    private fun findTorchCamera(manager: CameraManager?): String? = runCatching {
        manager?.cameraIdList?.firstOrNull { id ->
            val chars = manager.getCameraCharacteristics(id)
            chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: manager?.cameraIdList?.firstOrNull { id ->
            manager.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
    }.getOrNull()

    companion object {
        const val EXTRA_PREVIEW = "extra_lock_screen_preview"
    }
}
