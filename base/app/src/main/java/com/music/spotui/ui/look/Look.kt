package com.music.spotui.ui.look

import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import com.music.spotui.data.preferences.Look
import com.music.spotui.data.preferences.LookPref
import com.music.spotui.ui.theme.AppSans

/** The look the screens below are drawn in; see [Look]. */
val LocalLook = compositionLocalOf { Look.CLASSIC }

/** Hands the chosen look ([LookPref.look]) to everything inside. */
@Composable
fun ProvideLook(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLook provides LookPref.look, content = content)
}

/** Body text, captions, buttons (BitChord's SF Pro Display / Vazirmatn, or the system font via AppFontPref). */
val ImmersiveSans: FontFamily get() = AppSans

/** Titles, the player's title and the lyrics (matching BitChord's SF Pro Display / Vazirmatn across Mobile & Tablet). */
val ImmersiveDisplay: FontFamily get() = AppSans

/**
 * The phone's "Remove animations" setting, read once at the root (see App) for both looks.
 * Null where nothing provides it: [rememberReduceMotion] then reads the setting itself.
 */
val LocalReduceMotion = compositionLocalOf<Boolean?> { null }

/**
 * True when the user enabled Reduce Motion in Revera or the system animator duration
 * scale is 0 ("Remove animations").
 */
@Composable
fun rememberReduceMotion(): Boolean =
    com.music.spotui.data.preferences.BitChordPlayerPrefs.reduceMotionOverride ||
        (LocalReduceMotion.current ?: rememberReduceMotionSetting())

@Composable
private fun rememberReduceMotionSetting(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
}
