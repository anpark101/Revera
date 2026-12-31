/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * tv/src/main/java/com/music/bitchord/ui/tv/theme/TvTheme.kt and TvMotion.kt.
 * Modified for Revera, 2026-11.
 */
package com.music.spotui.ui.tv

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.music.spotui.ui.look.LocalReduceMotion
import com.music.spotui.ui.look.rememberReduceMotion
import com.music.spotui.ui.theme.BitChordDisplayFont

// ─────────────────────────────────────────────────────────────────────────────
// BitChord TV Motion Tokens (TvMotion.kt)
// ─────────────────────────────────────────────────────────────────────────────

internal object TvMotion {
    val StandardEasing: Easing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1.0f)
    val DecelerateEasing: Easing = CubicBezierEasing(0.16f, 1.0f, 0.30f, 1.0f)
    val AccelerateEasing: Easing = CubicBezierEasing(0.55f, 0.0f, 0.85f, 0.35f)
    val GentleEasing: Easing = CubicBezierEasing(0.4f, 0.0f, 0.2f, 1.0f)

    val FocusEnter = tween<Float>(durationMillis = 160, easing = DecelerateEasing)
    val FocusExit = tween<Float>(durationMillis = 120, easing = StandardEasing)
    val ScreenEnter = tween<Float>(durationMillis = 240, easing = DecelerateEasing)
    val ScreenExit = tween<Float>(durationMillis = 160, easing = AccelerateEasing)
    val SlideIn = tween<IntOffset>(durationMillis = 240, easing = DecelerateEasing)
    val SlideOut = tween<IntOffset>(durationMillis = 160, easing = AccelerateEasing)
}

// ─────────────────────────────────────────────────────────────────────────────
// BitChord TV Color Palettes (TvTheme.kt)
// ─────────────────────────────────────────────────────────────────────────────

@Immutable
internal data class TvColorPalette(
    val isDark: Boolean,
    val accentRed: Color,
    val accentPink: Color,
    val background: Color,
    val backgroundDeep: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val surfaceFocused: Color,
    val surfaceSelected: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val borderSubtle: Color,
    val borderFocused: Color,
    val borderFocusedWhite: Color,
    val scrimDark: Color,
    val glassOverlay: Color,
    val glassOverlayFocused: Color,
    val backgroundGradient: Brush,
)

internal val TvDarkPalette = TvColorPalette(
    isDark = true,
    accentRed = Color(0xFFFA2D48),
    accentPink = Color(0xFFFF375F),
    background = Color(0xFF141416),
    backgroundDeep = Color(0xFF0C0C0E),
    surface = Color(0xFF232326),
    surfaceVariant = Color(0xFF2D2D32),
    surfaceFocused = Color(0xFF3A3A40),
    surfaceSelected = Color(0xFF2E1519),
    textPrimary = Color(0xFFF5F5F7),
    textSecondary = Color(0xFFA1A1A6),
    textMuted = Color(0xFF636368),
    borderSubtle = Color(0x28FFFFFF),
    borderFocused = Color(0xFFFA2D48),
    borderFocusedWhite = Color(0xFFFFFFFF),
    scrimDark = Color(0xCC0A0A0C),
    glassOverlay = Color(0x30FFFFFF),
    glassOverlayFocused = Color(0x48FFFFFF),
    backgroundGradient = Brush.verticalGradient(
        colors = listOf(Color(0xFF1C1C20), Color(0xFF141416), Color(0xFF0E0E10)),
    ),
)

internal val TvOledPalette = TvColorPalette(
    isDark = true,
    accentRed = Color(0xFFFA2D48),
    accentPink = Color(0xFFFF375F),
    background = Color(0xFF000000),
    backgroundDeep = Color(0xFF000000),
    surface = Color(0xFF121214),
    surfaceVariant = Color(0xFF1C1C20),
    surfaceFocused = Color(0xFF2C2C32),
    surfaceSelected = Color(0xFF240C10),
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFF98989F),
    textMuted = Color(0xFF58585E),
    borderSubtle = Color(0x1FFFFFFF),
    borderFocused = Color(0xFFFA2D48),
    borderFocusedWhite = Color(0xFFFFFFFF),
    scrimDark = Color(0xE6000000),
    glassOverlay = Color(0x24FFFFFF),
    glassOverlayFocused = Color(0x3DFFFFFF),
    backgroundGradient = Brush.verticalGradient(
        colors = listOf(Color(0xFF050506), Color(0xFF000000), Color(0xFF000000)),
    ),
)

internal val TvMidnightPalette = TvColorPalette(
    isDark = true,
    accentRed = Color(0xFFFF3B5C),
    accentPink = Color(0xFF64D2FF),
    background = Color(0xFF0B101B),
    backgroundDeep = Color(0xFF070A12),
    surface = Color(0xFF151E30),
    surfaceVariant = Color(0xFF1E2A42),
    surfaceFocused = Color(0xFF2A3958),
    surfaceSelected = Color(0xFF281524),
    textPrimary = Color(0xFFF2F6FF),
    textSecondary = Color(0xFF9BA8C2),
    textMuted = Color(0xFF5D6B86),
    borderSubtle = Color(0x26A6C4FF),
    borderFocused = Color(0xFFFF3B5C),
    borderFocusedWhite = Color(0xFFFFFFFF),
    scrimDark = Color(0xCC060911),
    glassOverlay = Color(0x2EC4D8FF),
    glassOverlayFocused = Color(0x47C4D8FF),
    backgroundGradient = Brush.verticalGradient(
        colors = listOf(Color(0xFF131D31), Color(0xFF0B101B), Color(0xFF070A12)),
    ),
)

internal val LocalTvColors = staticCompositionLocalOf { TvDarkPalette }
internal val LocalTvReduceTransparency = staticCompositionLocalOf { false }

internal object TvColors {
    val Background: Color
        @Composable @ReadOnlyComposable get() = LocalTvColors.current.background
    val Surface: Color
        @Composable @ReadOnlyComposable get() = LocalTvColors.current.surface
    val SurfaceVariant: Color
        @Composable @ReadOnlyComposable get() = LocalTvColors.current.surfaceVariant
    val TextPrimary: Color
        @Composable @ReadOnlyComposable get() = LocalTvColors.current.textPrimary
    val TextSecondary: Color
        @Composable @ReadOnlyComposable get() = LocalTvColors.current.textSecondary
    val TextMuted: Color
        @Composable @ReadOnlyComposable get() = LocalTvColors.current.textMuted
}

// ─────────────────────────────────────────────────────────────────────────────
// BitChord Dimensions & Glass Materials
// ─────────────────────────────────────────────────────────────────────────────

internal object TvDimensions {
    val SafeMarginHorizontal = 38.dp
    val SafeMarginVertical = 22.dp
    val CardSpacing = 16.dp
    val ShelfSpacing = 24.dp
    val TopNavBarHeight = 51.dp
    /** Where scrolling content starts so its first row clears the floating tab bar. */
    val ContentTop = 69.dp
}

/**
 * tvOS "materials" on a dark canvas. Everything is white at an alpha so the same
 * values read correctly on every theme.
 */
internal object TvGlass {
    val Fill = Color.White.copy(alpha = 0.10f)
    val FillStrong = Color.White.copy(alpha = 0.18f)
    val FillSelected = Color.White.copy(alpha = 0.28f)
    val Bar = Color.White.copy(alpha = 0.10f)
    val BarSolid = Color(0xFF222226)
    val Placeholder = Color(0xFF2E2F33)
    val Hairline = Color.White.copy(alpha = 0.10f)

    val Platter = Color.White
    val OnPlatter = Color(0xFF0C0C0E)
    val OnPlatterSecondary = Color(0xFF0C0C0E).copy(alpha = 0.60f)

    val TextPrimary = Color.White
    val TextSecondary = Color.White.copy(alpha = 0.60f)
    val Secondary = TextSecondary
    val TextTertiary = Color.White.copy(alpha = 0.38f)

    val AppleRed = Color(0xFFFA2D48)
    val Destructive = Color(0xFFFF453A)
}

internal val TvBg = Color(0xFF141416)
internal val TvAccent = TvGlass.AppleRed
internal val TvTitle = Color(0xFFF5F5F7)
internal val TvSubtle = Color(0xFFA1A1A6)
internal val TvFocusBorder = 3.dp
internal val TvOnSurface = Color.White
internal val TvInverseOnSurface = Color(0xFF0C0C0E)
internal val TvBarHeight = TvDimensions.ContentTop

internal object TvSpace {
    val start = TvDimensions.SafeMarginHorizontal
    val detailStart = TvDimensions.SafeMarginHorizontal
    val tiny = 4.dp
    val small = 8.dp
    val default = 16.dp
    val medium = 20.dp
    val large = 40.dp
    val section = TvDimensions.ShelfSpacing
    val item = TvDimensions.CardSpacing
    val twoColumn = 32.dp
    val cardLarge = 232.dp
    val cardMedium = 163.dp
    val cardSmall = 128.dp
    val thumbnail = 232.dp
}

private val ActiveTvFont: androidx.compose.ui.text.font.FontFamily
    get() = when {
        com.music.spotui.data.preferences.AppFontPref.system -> androidx.compose.ui.text.font.FontFamily.Default
        com.music.spotui.ui.theme.isArabicScriptLocale() -> com.music.spotui.ui.theme.Vazirmatn
        else -> BitChordDisplayFont
    }

private val isTvZeroTrack: Boolean
    get() = ActiveTvFont === com.music.spotui.ui.theme.Vazirmatn

/** BitChord's 10-foot SF Pro Display type ramp (960 × 540 dp 1080p TV canvas). */
internal object TvType {
    val LargeTitle: TextStyle get() = TextStyle(fontFamily = ActiveTvFont, fontWeight = FontWeight.W700, fontSize = 29.sp, lineHeight = 34.sp, letterSpacing = if (isTvZeroTrack) 0.sp else (-0.3).sp, color = TvGlass.TextPrimary)
    val Title: TextStyle get() = TextStyle(fontFamily = ActiveTvFont, fontWeight = FontWeight.W700, fontSize = 22.sp, lineHeight = 27.sp, letterSpacing = if (isTvZeroTrack) 0.sp else (-0.3).sp, color = TvGlass.TextPrimary)
    val Headline: TextStyle get() = TextStyle(fontFamily = ActiveTvFont, fontWeight = FontWeight.W600, fontSize = 16.sp, lineHeight = 20.sp, color = TvGlass.TextPrimary)
    val Body: TextStyle get() = TextStyle(fontFamily = ActiveTvFont, fontWeight = FontWeight.W500, fontSize = 14.sp, lineHeight = 18.sp, color = TvGlass.TextPrimary)
    val Callout: TextStyle get() = TextStyle(fontFamily = ActiveTvFont, fontWeight = FontWeight.W400, fontSize = 13.sp, lineHeight = 18.sp, color = TvGlass.TextPrimary)
    val CardTitle: TextStyle get() = TextStyle(fontFamily = ActiveTvFont, fontWeight = FontWeight.W500, fontSize = 12.sp, lineHeight = 15.sp, color = TvGlass.TextPrimary)
    val Caption: TextStyle get() = TextStyle(fontFamily = ActiveTvFont, fontWeight = FontWeight.W400, fontSize = 11.sp, lineHeight = 14.sp, color = TvGlass.TextSecondary)
    val Tab: TextStyle get() = TextStyle(fontFamily = ActiveTvFont, fontWeight = FontWeight.W600, fontSize = 13.sp, lineHeight = 17.sp, color = TvGlass.TextPrimary)

    // Material/legacy aliases kept for TvNowPlaying & TvShow compatibility
    val displayMedium: TextStyle get() = TextStyle(fontFamily = ActiveTvFont, fontSize = 37.sp, lineHeight = 44.sp, fontWeight = FontWeight.W800, letterSpacing = if (isTvZeroTrack) 0.sp else (-0.7).sp, color = TvTitle)
    val headlineLarge: TextStyle get() = TextStyle(fontFamily = ActiveTvFont, fontSize = 31.sp, lineHeight = 37.sp, fontWeight = FontWeight.W800, letterSpacing = if (isTvZeroTrack) 0.sp else (-0.5).sp, color = TvTitle)
    val headlineSmall: TextStyle get() = TextStyle(fontFamily = ActiveTvFont, fontSize = 24.sp, lineHeight = 31.sp, fontWeight = FontWeight.W700, letterSpacing = if (isTvZeroTrack) 0.sp else (-0.3).sp, color = TvTitle)
    val titleLarge: TextStyle get() = Title
    val titleMedium: TextStyle get() = Headline
    val titleSmall: TextStyle get() = Body
    val bodyLarge: TextStyle get() = Body
    val bodyMedium: TextStyle get() = Callout
    val bodySmall: TextStyle get() = Caption
    val overImage = Shadow(Color.Black.copy(alpha = 0.5f), Offset(2f, 4f), 2f)
}

internal fun createTvTypography(
    palette: TvColorPalette,
    family: androidx.compose.ui.text.font.FontFamily = ActiveTvFont,
): Typography {
    val zeroTrack = family === com.music.spotui.ui.theme.Vazirmatn
    return Typography(
        displayLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.W800, fontSize = 37.sp, lineHeight = 44.sp, letterSpacing = if (zeroTrack) 0.sp else (-0.7).sp, color = palette.textPrimary),
        displayMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.W800, fontSize = 31.sp, lineHeight = 37.sp, letterSpacing = if (zeroTrack) 0.sp else (-0.5).sp, color = palette.textPrimary),
        displaySmall = TextStyle(fontFamily = family, fontWeight = FontWeight.W700, fontSize = 24.sp, lineHeight = 31.sp, letterSpacing = if (zeroTrack) 0.sp else (-0.3).sp, color = palette.textPrimary),
        headlineLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.W700, fontSize = 20.sp, lineHeight = 27.sp, color = palette.textPrimary),
        headlineMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.W700, fontSize = 17.sp, lineHeight = 24.sp, color = palette.textPrimary),
        headlineSmall = TextStyle(fontFamily = family, fontWeight = FontWeight.W600, fontSize = 15.sp, lineHeight = 20.sp, color = palette.textPrimary),
        titleLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.W600, fontSize = 15.sp, lineHeight = 20.sp, color = palette.textPrimary),
        titleMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.W600, fontSize = 14.sp, lineHeight = 19.sp, color = palette.textPrimary),
        titleSmall = TextStyle(fontFamily = family, fontWeight = FontWeight.W500, fontSize = 12.sp, lineHeight = 17.sp, color = palette.textSecondary),
        bodyLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.W400, fontSize = 14.sp, lineHeight = 20.sp, color = palette.textPrimary),
        bodyMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.W400, fontSize = 12.sp, lineHeight = 17.sp, color = palette.textSecondary),
        bodySmall = TextStyle(fontFamily = family, fontWeight = FontWeight.W400, fontSize = 11.sp, lineHeight = 14.sp, color = palette.textMuted),
        labelLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.W600, fontSize = 13.sp, lineHeight = 17.sp, color = palette.textPrimary),
        labelMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.W600, fontSize = 11.sp, lineHeight = 15.sp, color = palette.textSecondary),
        labelSmall = TextStyle(fontFamily = family, fontWeight = FontWeight.W600, fontSize = 11.sp, lineHeight = 14.sp, color = palette.textMuted),
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// TV Display Preferences (BitChord Appearance, Player Style, Interface Zoom, Hz)
// ─────────────────────────────────────────────────────────────────────────────

internal enum class TvAppearanceOption(val id: String, val label: String) {
    DYNAMIC("dynamic", "Dynamic Artwork"),
    MIDNIGHT("midnight", "Midnight"),
    OLED("oled", "Pure Black (OLED)");

    companion object {
        fun fromId(id: String?): TvAppearanceOption =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: DYNAMIC
    }
}

internal enum class TvPlayerBackdropStyle(val id: String, val label: String) {
    MESH("mesh", "Dynamic Artwork"),
    BLUR("blur", "Artwork Blur"),
    OLED("oled", "Pure Black");

    companion object {
        fun fromId(id: String?): TvPlayerBackdropStyle =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: MESH
    }
}

internal data class TvDisplayState(
    val appearance: TvAppearanceOption = TvAppearanceOption.DYNAMIC,
    val playerBackdrop: TvPlayerBackdropStyle = TvPlayerBackdropStyle.MESH,
    val uiScale: Float = 1.0f,
    val reduceMotion: Boolean = false,
    val reduceTransparency: Boolean = false,
    val preferredRefreshHz: Int = 0,
    val showNerdStats: Boolean = false,
    val profilePin: String = "",
)

internal object TvDisplayPrefs {
    private const val PREFS = "tv_display_prefs"
    private const val KEY_THEME = "tv_theme"
    private const val KEY_PLAYER_STYLE = "tv_player_style"
    private const val KEY_UI_SCALE = "tv_ui_scale"
    private const val KEY_REDUCE_MOTION = "tv_reduce_motion"
    private const val KEY_REDUCE_TRANSPARENCY = "tv_reduce_transparency"
    private const val KEY_REFRESH_HZ = "tv_refresh_hz"
    private const val KEY_NERD_STATS = "tv_nerd_stats"
    private const val KEY_PROFILE_PIN = "tv_profile_pin"

    val SCALE_STEPS = listOf(0.80f, 0.90f, 1.00f, 1.10f, 1.20f, 1.30f, 1.40f, 1.50f)
    val REFRESH_STEPS = listOf(0, 50, 60, 120)

    /** Observed by SpotuiTheme so TV display refresh rate updates apply immediately. */
    val preferredRefreshHzState = mutableIntStateOf(
        runCatching { prefs(com.music.spotui.di.Graph.app).getInt(KEY_REFRESH_HZ, 0) }.getOrDefault(0),
    )

    fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun read(context: Context): TvDisplayState {
        val p = prefs(context)
        return TvDisplayState(
            appearance = TvAppearanceOption.fromId(p.getString(KEY_THEME, TvAppearanceOption.DYNAMIC.id)),
            playerBackdrop = TvPlayerBackdropStyle.fromId(p.getString(KEY_PLAYER_STYLE, TvPlayerBackdropStyle.MESH.id)),
            uiScale = p.getFloat(KEY_UI_SCALE, 1.0f).coerceIn(0.80f, 1.50f),
            reduceMotion = p.getBoolean(KEY_REDUCE_MOTION, false),
            reduceTransparency = p.getBoolean(KEY_REDUCE_TRANSPARENCY, false),
            preferredRefreshHz = p.getInt(KEY_REFRESH_HZ, 0),
            showNerdStats = p.getBoolean(KEY_NERD_STATS, false),
            profilePin = p.getString(KEY_PROFILE_PIN, "").orEmpty(),
        )
    }

    fun setAppearance(context: Context, option: TvAppearanceOption) {
        prefs(context).edit().putString(KEY_THEME, option.id).apply()
    }

    fun setPlayerBackdrop(context: Context, style: TvPlayerBackdropStyle) {
        prefs(context).edit().putString(KEY_PLAYER_STYLE, style.id).apply()
    }

    fun setUiScale(context: Context, scale: Float) {
        prefs(context).edit().putFloat(KEY_UI_SCALE, scale.coerceIn(0.80f, 1.50f)).apply()
    }

    fun setReduceMotion(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_REDUCE_MOTION, on).apply()
    }

    fun setReduceTransparency(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_REDUCE_TRANSPARENCY, on).apply()
    }

    fun setPreferredRefreshHz(context: Context, hz: Int) {
        val clean = hz.coerceAtLeast(0)
        preferredRefreshHzState.intValue = clean
        prefs(context).edit().putInt(KEY_REFRESH_HZ, clean).apply()
    }

    fun setShowNerdStats(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_NERD_STATS, on).apply()
    }

    fun setProfilePin(context: Context, pin: String) {
        prefs(context).edit().putString(KEY_PROFILE_PIN, pin.filter { it.isDigit() }.take(4)).apply()
    }
}

@Composable
internal fun rememberTvDisplayState(): TvDisplayState {
    val context = LocalContext.current
    var state by remember(context) { mutableStateOf(TvDisplayPrefs.read(context)) }
    DisposableEffect(context) {
        val p = TvDisplayPrefs.prefs(context)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            state = TvDisplayPrefs.read(context)
        }
        p.registerOnSharedPreferenceChangeListener(listener)
        onDispose { p.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return state
}

@Composable
internal fun BitChordTvTheme(content: @Composable () -> Unit) {
    val display = rememberTvDisplayState()
    val palette = when (display.appearance) {
        TvAppearanceOption.OLED -> TvOledPalette
        TvAppearanceOption.MIDNIGHT -> TvMidnightPalette
        TvAppearanceOption.DYNAMIC -> TvDarkPalette
    }
    val colorScheme = remember(palette) {
        darkColorScheme(
            primary = palette.accentRed,
            onPrimary = Color.Black,
            primaryContainer = palette.surfaceVariant,
            onPrimaryContainer = palette.textPrimary,
            secondary = palette.accentPink,
            onSecondary = Color.Black,
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceVariant,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.borderSubtle,
        )
    }
    val tvFont = ActiveTvFont
    val typography = remember(palette, tvFont) { createTvTypography(palette, tvFont) }
    val baseDensity = LocalDensity.current
    // Note: sp already multiplies by density * fontScale, so scaling density alone zooms both dp and sp uniformly!
    val scaledDensity = remember(baseDensity, display.uiScale) {
        Density(density = baseDensity.density * display.uiScale, fontScale = baseDensity.fontScale)
    }
    val systemReduce = rememberReduceMotion()

    CompositionLocalProvider(
        LocalTvColors provides palette,
        LocalTvReduceTransparency provides display.reduceTransparency,
        LocalReduceMotion provides (display.reduceMotion || systemReduce),
        LocalDensity provides scaledDensity,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
        ) {
            androidx.compose.material3.ProvideTextStyle(
                value = typography.bodyLarge,
                content = content,
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Seeded Cover Fallback & Legacy Backdrop Helpers
// ─────────────────────────────────────────────────────────────────────────────

private val GradientPairs = listOf(
    Color(0xFFF3A397) to Color(0xFFF8EE94),
    Color(0xFFE57373) to Color(0xFF90A4AE),
    Color(0xFFF06292) to Color(0xFFE0E0E0),
    Color(0xFFBA68C8) to Color(0xFFA1887F),
    Color(0xFF9575CD) to Color(0xFFFF8A65),
    Color(0xFF7986CB) to Color(0xFFFFB74D),
    Color(0xFF64B5F6) to Color(0xFFFFD54F),
    Color(0xFF4FC3F7) to Color(0xFFFFF176),
    Color(0xFF4DD0E1) to Color(0xFFDCE775),
    Color(0xFF4DB6AC) to Color(0xFFAED581),
    Color(0xFF81C784) to Color(0xFFF3A397),
)

private val DarkGradientPairs = GradientPairs.map { (a, b) ->
    lerp(a, Color.Black, 0.35f) to lerp(b, Color.Black, 0.62f)
}
private val SeedBrushes = DarkGradientPairs.map { (a, b) -> Brush.linearGradient(listOf(a, b)) }

internal fun tvSeedColors(seed: String): Pair<Color, Color> =
    DarkGradientPairs[(seed.hashCode() and 0x7fffffff) % DarkGradientPairs.size]

internal fun tvSeedBrush(seed: String): Brush =
    SeedBrushes[(seed.hashCode() and 0x7fffffff) % SeedBrushes.size]

@Composable
internal fun rememberTvTint(url: String, seed: String): Color =
    rememberDominantCardColor(url.ifBlank { null }, seed = seed, defaultColor = TvAccent)

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
internal fun TvBackdrop(imageUrl: String, seed: String, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val tint = rememberTvTint(imageUrl, seed)
    Box(modifier) {
        Box(Modifier.fillMaxSize().bleedUp(TvBarHeight).background(TvColors.Background)) {
            if (imageUrl.isNotBlank()) {
                GlideImage(
                    model = imageUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    requestBuilderTransform = { it.override(128, 128) },
                    modifier = Modifier.fillMaxSize().alpha(0.28f),
                )
            }
            Box(
                Modifier.fillMaxSize().drawWithCache {
                    val wash = Brush.radialGradient(
                        listOf(tint.copy(alpha = 0.45f), tint.copy(alpha = 0.14f), Color.Transparent),
                        center = Offset(size.width, 0f), radius = size.width * 0.9f,
                    )
                    val scrim = Brush.linearGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f)),
                        start = Offset(size.width * 0.6f, 0f), end = Offset(0f, size.height),
                    )
                    onDrawBehind {
                        drawRect(wash)
                        drawRect(scrim)
                    }
                },
            )
        }
        content()
    }
}

private fun Modifier.bleedUp(extra: Dp): Modifier = layout { measurable, constraints ->
    val px = extra.roundToPx()
    val tall = if (constraints.hasBoundedHeight) constraints.copy(minHeight = constraints.minHeight + px, maxHeight = constraints.maxHeight + px) else constraints
    val placeable = measurable.measure(tall)
    layout(placeable.width, (placeable.height - px).coerceAtLeast(0)) { placeable.place(0, -px) }
}
