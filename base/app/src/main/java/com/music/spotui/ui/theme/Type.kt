package com.music.spotui.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import java.util.Locale

/**
 * BitChord's SF Pro Display typeface (adapted 1:1 from kushagrasinghx/BitChord Theme.kt, GPL-3.0-or-later):
 * UI copy shifts one weight lighter (`W400/W500 -> Regular`, `W600 -> Medium`, `W700 -> Semibold`,
 * `W800 -> Bold`) so headings, body text, and lyrics match BitChord's exact visual hierarchy.
 */
val SFProDisplay = FontFamily(
    Font(R.font.sf_pro_display_regular, FontWeight.W400),
    Font(R.font.sf_pro_display_regular, FontWeight.W500),
    Font(R.font.sf_pro_display_medium, FontWeight.W600),
    Font(R.font.sf_pro_display_semibold, FontWeight.W700),
    Font(R.font.sf_pro_display_bold, FontWeight.W800),
)

val BitChordFont: FontFamily = SFProDisplay

/**
 * BitChord's 10-foot Android TV SF Pro Display weight ramp (adapted 1:1 from BitChord TvTheme.kt).
 */
val TvSFProDisplay = FontFamily(
    Font(R.font.sf_pro_display_regular, FontWeight.W400),
    Font(R.font.sf_pro_display_medium, FontWeight.W500),
    Font(R.font.sf_pro_display_semibold, FontWeight.W600),
    Font(R.font.sf_pro_display_bold, FontWeight.W700),
    Font(R.font.sf_pro_display_heavy, FontWeight.W800),
)

val BitChordDisplayFont: FontFamily = TvSFProDisplay

/**
 * BitChord's Vazirmatn typeface (SIL Open Font License 1.1) for Persian / Arabic UI and lyric lines.
 */
val Vazirmatn = FontFamily(
    Font(R.font.vazirmatn_regular, FontWeight.W400),
    Font(R.font.vazirmatn_medium, FontWeight.W500),
    Font(R.font.vazirmatn_semibold, FontWeight.W600),
    Font(R.font.vazirmatn_bold, FontWeight.W700),
    Font(R.font.vazirmatn_extrabold, FontWeight.W800),
)

private val ARABIC_SCRIPT_LANGUAGES = setOf("fa", "ar", "ur", "ps", "ckb")

/** True when the active locale uses Arabic/Persian script where BitChord selects [Vazirmatn]. */
fun isArabicScriptLocale(locale: Locale = Locale.getDefault()): Boolean =
    locale.language.lowercase(Locale.ROOT) in ARABIC_SCRIPT_LANGUAGES

/** Whether [text] carries Arabic-script letters (Persian, Arabic, Urdu…), matching BitChord PlayerLyrics.kt. */
fun usesArabicScript(text: String): Boolean = text.any { ch ->
    val code = ch.code
    code in 0x0600..0x06FF || code in 0x0750..0x077F ||
        code in 0x08A0..0x08FF || code in 0xFB50..0xFDFF ||
        code in 0xFE70..0xFEFF
}

/**
 * The app's font: BitChord's SF Pro Display ([Vazirmatn] on Persian/Arabic locales), or the
 * system font when chosen in Settings (`AppFontPref`).
 */
val AppSans: FontFamily
    get() = when {
        com.music.spotui.data.preferences.AppFontPref.system -> FontFamily.Default
        isArabicScriptLocale() -> Vazirmatn
        else -> SFProDisplay
    }

// Kept as an alias so existing references (Theme.kt etc.) stay source-compatible.
val Montserrat: FontFamily get() = AppSans

/** Exact 15-slot Material3 type ramp from BitChord `Theme.kt` (`BitChordTypography`). */
fun bitChordTypography(family: FontFamily, zeroTracking: Boolean = family === Vazirmatn): Typography = Typography(
    displayLarge = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.W800,
        fontSize = 34.sp,
        lineHeight = 40.sp,
        letterSpacing = if (zeroTracking) 0.sp else (-0.5).sp,
    ),
    displayMedium = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.W700,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = if (zeroTracking) 0.sp else (-0.3).sp,
    ),
    displaySmall = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.W700,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = if (zeroTracking) 0.sp else (-0.2).sp,
    ),
    headlineLarge = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.W800,
        fontSize = 30.sp,
        lineHeight = 36.sp,
        letterSpacing = if (zeroTracking) 0.sp else (-0.4).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.W700,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = if (zeroTracking) 0.sp else (-0.25).sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.W600,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = if (zeroTracking) 0.sp else (-0.15).sp,
    ),
    titleLarge = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.W700,
        fontSize = 20.sp,
        lineHeight = 25.sp,
        letterSpacing = if (zeroTracking) 0.sp else (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.W600,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = if (zeroTracking) 0.sp else 0.05.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.W600,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = if (zeroTracking) 0.sp else 0.1.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.W400,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = if (zeroTracking) 0.sp else 0.2.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.W400,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = if (zeroTracking) 0.sp else 0.3.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.W400,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = if (zeroTracking) 0.sp else 0.4.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.W600,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = if (zeroTracking) 0.sp else 0.1.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.W600,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = if (zeroTracking) 0.sp else 0.25.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.W600,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = if (zeroTracking) 0.sp else 0.3.sp,
    ),
)

private val ownTypography by lazy { bitChordTypography(SFProDisplay) }
private val vazirTypography by lazy { bitChordTypography(Vazirmatn, zeroTracking = true) }
private val systemTypography by lazy { bitChordTypography(FontFamily.Default) }

val Typography: Typography
    get() = when {
        com.music.spotui.data.preferences.AppFontPref.system -> systemTypography
        isArabicScriptLocale() -> vazirTypography
        else -> ownTypography
    }
