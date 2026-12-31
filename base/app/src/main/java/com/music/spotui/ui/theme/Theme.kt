package com.music.spotui.ui.theme

import android.app.Activity
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

/**
 * Spotify's dark palette, so the Material components that read the scheme (switches,
 * sliders, dialogs, spinners, text fields, menus) look like the official app: accent
 * green on black, #121212 background, #1F1F1F/#282828 raised surfaces, #B3B3B3
 * secondary text, and no tonal tint on elevated surfaces.
 */
private fun spotifyColorScheme(accent: Color, background: Color) = darkColorScheme(
    primary = accent,
    onPrimary = Color.Black,
    primaryContainer = accent,
    onPrimaryContainer = Color.Black,
    secondary = Color.White,
    onSecondary = Color.Black,
    secondaryContainer = Color(0xFF2A2A2A),
    onSecondaryContainer = Color.White,
    tertiary = accent,
    onTertiary = Color.Black,
    background = background,
    onBackground = Color.White,
    surface = background,
    onSurface = Color.White,
    surfaceVariant = Color(0xFF2A2A2A),
    onSurfaceVariant = Color(0xFFB3B3B3),
    surfaceTint = Color.Transparent,
    surfaceDim = background,
    surfaceBright = Color(0xFF2A2A2A),
    surfaceContainerLowest = background,
    surfaceContainerLow = Color(0xFF181818),
    surfaceContainer = Color(0xFF1F1F1F),
    surfaceContainerHigh = Color(0xFF282828),
    surfaceContainerHighest = Color(0xFF3E3E3E),
    inverseSurface = Color.White,
    inverseOnSurface = Color.Black,
    inversePrimary = accent,
    outline = Color(0xFF727272),
    outlineVariant = Color(0xFF3E3E3E),
    error = Color(0xFFF3727F),
    onError = Color.Black,
    scrim = Color.Black,
)

private class AppliedWindowTheme {
    var chromeSet = false
    var bgArgb = Int.MIN_VALUE
    var refreshCap = Float.NaN
    var preferHighRefresh: Boolean? = null
}

@Composable
fun SpotuiTheme(
    content: @Composable () -> Unit
) {
    val energy by app.myspoti.power.EnergySettings.state.collectAsStateWithLifecycle()
    val policy = energy.policy
    androidx.compose.runtime.LaunchedEffect(policy.videoMaxHeight, policy.allowBackgroundLookups) {
        com.music.spotui.video.MusicVideoController.onEnergyPolicyChanged()
    }
    // A new wallpaper recreates the activity: its accent is read again (Material You, see DynamicColorPref).
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    remember(configuration) { com.music.spotui.data.preferences.DynamicColorPref.refresh() }
    // Dark only, like Spotify: a saved choice from the withdrawn light palette is ignored.
    val accent = AppAccent
    val background = AppBackground
    val visualScheme: ColorScheme = remember(accent, background) { spotifyColorScheme(accent, background) }
    val bgArgb = background.toArgb()
    val refreshCap = policy.displayRefreshCap
    val preferHighRefresh = policy.preferHighRefresh
    val view = LocalView.current
    val isTv = androidx.compose.runtime.remember(view.context) { com.music.spotui.ui.tv.Tv.isTv(view.context) }
    val highRefresh = com.music.spotui.data.preferences.BitChordPlayerPrefs.highRefreshRate
    val preferredHz = com.music.spotui.data.preferences.BitChordPlayerPrefs.preferredRefreshRateHz
    val tvRefreshHz = com.music.spotui.ui.tv.TvDisplayPrefs.preferredRefreshHzState.intValue
    if (!view.isInEditMode) {
        val applied = remember(view) { AppliedWindowTheme() }
        SideEffect {
            val activity = view.context as? Activity ?: return@SideEffect
            val window = activity.window
            val wantedHz = when {
                isTv -> tvRefreshHz.toFloat()
                highRefresh && preferHighRefresh -> if (preferredHz > 0) preferredHz.toFloat() else 120f
                else -> 0f
            }
            if (applied.refreshCap != refreshCap || applied.preferHighRefresh != (wantedHz > 0f)) {
                applied.refreshCap = refreshCap
                applied.preferHighRefresh = wantedHz > 0f
                com.music.spotui.data.preferences.RefreshRateController.applyToWindow(
                    window = window,
                    activity = activity,
                    targetHz = wantedHz,
                    energyCapHz = refreshCap,
                )
            }
            if (!applied.chromeSet) {
                applied.chromeSet = true
                window.statusBarColor = Color.Transparent.toArgb()
                val controller = WindowCompat.getInsetsController(window, view)
                // White icons on the dark palette.
                controller.isAppearanceLightStatusBars = false
                // B19: the navigation bar was left to the system — a white band under the always-dark
                // UI (reported in the modal sheets, where the bar was opaque) with dark icons on it.
                window.navigationBarColor = Color.Transparent.toArgb()
                // Without this Android lays its own translucent scrim on a transparent bar (API 29+),
                // which showed as a differently coloured strip under the full-screen Canvas.
                if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
                controller.isAppearanceLightNavigationBars = false
            }
            // Behind the first frame and under overscroll: the palette's page colour.
            if (applied.bgArgb != bgArgb) {
                applied.bgArgb = bgArgb
                window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(bgArgb))
            }
        }
    }

    MaterialTheme(
        colorScheme = visualScheme,
        typography = Typography,
    ) {
        // Bare Text() uses LocalTextStyle, which MaterialTheme does NOT derive
        // from the typography — so provide Montserrat as the global default so
        // every screen picks it up without touching each Text call.
        // An extension's look may make the text a little smaller or larger (ui.styles.text.scale),
        // and BitChord's Interface Size (UiScalePref) zooms the entire mobile/tablet interface.
        val density = androidx.compose.ui.platform.LocalDensity.current
        val scale = com.music.spotui.extensions.ExtensionLook.textScale
        val uiScale = if (isTv) 1f else com.music.spotui.data.preferences.UiScalePref.scale
        val effectiveDensity = remember(density, scale, uiScale) {
            if (scale == 1f && uiScale == 1f) density
            else androidx.compose.ui.unit.Density(density.density * uiScale, density.fontScale * scale)
        }
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.ui.platform.LocalDensity provides effectiveDensity,
        ) {
            val activeFont = if (isTv && !com.music.spotui.data.preferences.AppFontPref.system && !isArabicScriptLocale()) {
                TvSFProDisplay
            } else {
                AppSans
            }
            val textStyle = remember(activeFont) {
                Typography.bodyLarge.copy(
                    fontFamily = activeFont,
                    letterSpacing = if (activeFont === Vazirmatn) 0.sp else Typography.bodyLarge.letterSpacing,
                )
            }
            androidx.compose.material3.ProvideTextStyle(
                value = textStyle,
                content = content,
            )
        }
    }
}
