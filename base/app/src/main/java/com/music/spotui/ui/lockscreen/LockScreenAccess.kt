/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * app/src/main/java/com/music/bitchord/ui/lockscreen/LockScreenAccess.kt (v1.12).
 * Integrated for Revera.
 */
package com.music.spotui.ui.lockscreen

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings

/**
 * Checks and requests the system permissions needed to raise [LockScreenActivity] from a
 * background broadcast while the phone is locked:
 *
 * - Stock Android 10+: `SYSTEM_ALERT_WINDOW` ("Display over other apps").
 * - Xiaomi MIUI / HyperOS: additionally enforces custom AppOps `10020` ("Show on Lock screen")
 *   and `10021` ("Start in background") on its per-app permission screen.
 */
object LockScreenAccess {
    private const val MIUI_OP_SHOW_WHEN_LOCKED = 10020
    private const val MIUI_OP_BACKGROUND_START = 10021

    val isXiaomi: Boolean = Build.MANUFACTURER.lowercase() in setOf("xiaomi", "redmi", "poco")

    fun granted(context: Context): Boolean =
        canDrawOverlays(context) && (!isXiaomi || (miuiShowWhenLocked(context) && miuiBackgroundStart(context)))

    fun canDrawOverlays(context: Context): Boolean =
        Settings.canDrawOverlays(context)

    fun miuiShowWhenLocked(context: Context): Boolean =
        !isXiaomi || checkCustomOp(context, MIUI_OP_SHOW_WHEN_LOCKED)

    fun miuiBackgroundStart(context: Context): Boolean =
        !isXiaomi || checkCustomOp(context, MIUI_OP_BACKGROUND_START)

    /** Opens the exact Settings page for whichever permission is still missing. */
    fun openNextMissing(context: Context) {
        if (!canDrawOverlays(context)) {
            openOverlaySettings(context)
        } else if (isXiaomi) {
            openMiuiPermissions(context)
        }
    }

    fun openOverlaySettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure { openAppDetails(context) }
    }

    fun openMiuiPermissions(context: Context) {
        val candidates = listOf(
            Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                setClassName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.permissions.PermissionsEditorActivity",
                )
                putExtra("extra_pkgname", context.packageName)
            },
            Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                setClassName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.permissions.AppPermissionsEditorActivity",
                )
                putExtra("extra_pkgname", context.packageName)
            },
        )
        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(intent) }.isSuccess) return
        }
        openAppDetails(context)
    }

    private fun openAppDetails(context: Context) {
        val fallback = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(fallback) }
    }

    private fun checkCustomOp(context: Context, op: Int): Boolean = runCatching {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val method = AppOpsManager::class.java.getMethod(
            "checkOpNoThrow",
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            String::class.java,
        )
        method.invoke(ops, op, Process.myUid(), context.packageName) as Int == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(true)
}
