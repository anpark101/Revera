/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/player/PlayerChrome.kt.
 * Integrated for Revera.
 */
package com.music.spotui.ui.immersive.player

import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.music.spotui.data.preferences.BitChordPlayerPrefs
import com.music.spotui.data.preferences.PlayerBackdropStyle

/** BitChord neutral inks designed for `BlendMode.ColorDodge` / `BlendMode.Plus` over blurred cover art. */
internal val VibrantChromeInk = Color(0xFF999999)
internal val BrightChromeInk = Color(0xFFAAAAAA)
internal val SliderChromeInk = Color(0xFFB0B0B0)

internal const val CHROME_FULL_ALPHA = 0.73f
private const val COLOR_DODGE_FLOOR_ALPHA = 0.16f

@Composable
internal fun rememberChromeBlendEnabled(): Boolean =
    !BitChordPlayerPrefs.disableBlendEffects &&
        BitChordPlayerPrefs.playerBackdropStyle != PlayerBackdropStyle.AMOLED_BLACK

/**
 * BitChord's `vibrantChrome`: composites controls into an offscreen layer with `BlendMode.ColorDodge`
 * plus a soft `BlendMode.Plus` floor so glyphs, tracks, and pills pick up luminous colour per pixel
 * from the cover art directly beneath them without ever disappearing over dark cover regions.
 */
internal fun Modifier.vibrantChrome(enabled: Boolean = true): Modifier =
    if (!enabled) {
        this
    } else {
        this.drawWithContent {
            val bounds = Rect(Offset.Zero, size)
            val canvas = drawContext.canvas
            // Subtle additive floor so controls remain legible even over pure-black cover areas.
            val floorPaint = Paint().apply {
                blendMode = BlendMode.Plus
                alpha = COLOR_DODGE_FLOOR_ALPHA
            }
            canvas.saveLayer(bounds, floorPaint)
            try {
                drawContent()
            } finally {
                canvas.restore()
            }
            val dodgePaint = Paint().apply {
                blendMode = BlendMode.ColorDodge
            }
            canvas.saveLayer(bounds, dodgePaint)
            try {
                drawContent()
            } finally {
                canvas.restore()
            }
        }
    }

/**
 * BitChord's `additiveChrome`: composites secondary labels, timestamps, badges, and frosted discs
 * with `BlendMode.Plus` so they take on the hue of the backdrop beneath them.
 */
internal fun Modifier.additiveChrome(enabled: Boolean = true): Modifier =
    if (!enabled) {
        this
    } else {
        this.graphicsLayer {
            compositingStrategy = CompositingStrategy.Offscreen
            blendMode = BlendMode.Plus
        }
    }

/**
 * BitChord's specular glass rim on circular/capsule player controls (`CircleGlyph`, `Pill`, `QueueToggle`).
 */
internal fun Modifier.chromeRim(shape: Shape = CircleShape, width: Dp = 0.75.dp): Modifier =
    this.border(
        width = width,
        brush = Brush.linearGradient(
            0.0f to Color.White.copy(alpha = 0.28f),
            0.5f to Color.White.copy(alpha = 0.06f),
            1.0f to Color.White.copy(alpha = 0.18f),
        ),
        shape = shape,
    )
