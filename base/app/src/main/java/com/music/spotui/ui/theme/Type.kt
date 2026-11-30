package com.music.spotui.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R

/**
 * BitChord's SF Pro Display typeface (adapted from kushagrasinghx/BitChord Theme.kt, GPL-3.0-or-later):
 * UI copy shifts one weight lighter so Regular/Medium/Semibold/Bold match BitChord's exact hierarchy.
 */
val BitChordFont = FontFamily(
    Font(R.font.sf_pro_display_regular, FontWeight.W400),
    Font(R.font.sf_pro_display_regular, FontWeight.W500),
    Font(R.font.sf_pro_display_medium, FontWeight.W600),
    Font(R.font.sf_pro_display_semibold, FontWeight.W700),
    Font(R.font.sf_pro_display_bold, FontWeight.W800),
    Font(R.font.sf_pro_display_heavy, FontWeight.W900),
)

/**
 * Full-weight SF Pro Display family used by BitChord's TV 10-foot UI and display/lyric headers.
 */
val BitChordDisplayFont = FontFamily(
    Font(R.font.sf_pro_display_regular, FontWeight.W400),
    Font(R.font.sf_pro_display_medium, FontWeight.W500),
    Font(R.font.sf_pro_display_semibold, FontWeight.W600),
    Font(R.font.sf_pro_display_bold, FontWeight.W700),
    Font(R.font.sf_pro_display_heavy, FontWeight.W800),
    Font(R.font.sf_pro_display_heavy, FontWeight.W900),
)

/** The app's font: BitChord's SF Pro Display, or the system font when chosen in Settings (AppFontPref). */
val AppSans: FontFamily get() = if (com.music.spotui.data.preferences.AppFontPref.system) FontFamily.Default else BitChordFont

// Kept as an alias so existing references (Theme.kt etc.) don't break.
val Montserrat: FontFamily get() = AppSans

private fun typography(family: FontFamily): Typography = Typography(
    displayLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.W800, fontSize = 34.sp, letterSpacing = (-0.5).sp),
    displayMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.W800, fontSize = 31.sp, letterSpacing = (-0.45).sp),
    displaySmall = TextStyle(fontFamily = family, fontWeight = FontWeight.W700, fontSize = 26.sp, letterSpacing = (-0.3).sp),
    headlineLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.W800, fontSize = 30.sp, letterSpacing = (-0.4).sp),
    headlineMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.W700, fontSize = 22.sp, letterSpacing = (-0.25).sp),
    headlineSmall = TextStyle(fontFamily = family, fontWeight = FontWeight.W700, fontSize = 18.sp, letterSpacing = (-0.15).sp),
    titleLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.W700, fontSize = 20.sp, letterSpacing = (-0.2).sp),
    titleMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.W600, fontSize = 16.sp, letterSpacing = 0.05.sp),
    titleSmall = TextStyle(fontFamily = family, fontWeight = FontWeight.W600, fontSize = 14.sp, letterSpacing = 0.1.sp),
    bodyLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.W400, fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.2.sp),
    bodyMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.W400, fontSize = 14.sp, letterSpacing = 0.3.sp),
    bodySmall = TextStyle(fontFamily = family, fontWeight = FontWeight.W400, fontSize = 12.sp, letterSpacing = 0.25.sp),
    labelLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.W600, fontSize = 14.sp, letterSpacing = 0.15.sp),
    labelMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.W600, fontSize = 12.sp, letterSpacing = 0.25.sp),
    labelSmall = TextStyle(fontFamily = family, fontWeight = FontWeight.W600, fontSize = 11.sp, letterSpacing = 0.3.sp),
)

private val ownTypography by lazy { typography(BitChordFont) }
private val systemTypography by lazy { typography(FontFamily.Default) }

val Typography: Typography get() = if (com.music.spotui.data.preferences.AppFontPref.system) systemTypography else ownTypography
