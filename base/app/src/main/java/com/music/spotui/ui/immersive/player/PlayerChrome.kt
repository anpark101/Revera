/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/player/PlayerChrome.kt.
 * Integrated for Revera.
 */
package com.music.spotui.ui.immersive.player

import android.os.Build
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.music.spotui.data.preferences.BitChordPlayerPrefs
import com.music.spotui.data.preferences.PlayerBackdropStyle

/** BitChord neutral inks designed for `BlendMode.ColorDodge` / `BlendMode.Plus` over blurred cover art. */
internal val VibrantChromeInk = Color(0xFF999999)
internal val BrightChromeInk = Color(0xFFAAAAAA)
internal val SliderChromeInk = Color(0xFFB0B0B0)

internal const val CHROME_FULL_ALPHA = 0.73f
private const val COLOR_DODGE_FLOOR_ALPHA = 0.14f

@Composable
internal fun rememberChromeBlendEnabled(): Boolean =
    !BitChordPlayerPrefs.disableBlendEffects &&
        BitChordPlayerPrefs.playerBackdropStyle != PlayerBackdropStyle.AMOLED_BLACK

/**
 * BitChord's `vibrantChrome`: records controls into hardware `GraphicsLayer`s with
 * `BlendMode.ColorDodge` plus a soft `BlendMode.Plus` floor so glyphs, tracks, and pills pick up
 * luminous colour per pixel from the cover art directly beneath them without vanishing over black.
 */
internal fun Modifier.vibrantChrome(enabled: Boolean = true): Modifier =
    if (!enabled) {
        this
    } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        additiveChrome(true)
    } else {
        this.then(VibrantChromeElement)
    }

private object VibrantChromeElement : ModifierNodeElement<VibrantChromeNode>() {
    override fun create(): VibrantChromeNode = VibrantChromeNode()
    override fun update(node: VibrantChromeNode) = Unit
    override fun equals(other: Any?): Boolean = other === this
    override fun hashCode(): Int = 0x56434852
    override fun InspectorInfo.inspectableProperties() {
        name = "vibrantChrome"
    }
}

private class VibrantChromeNode : Modifier.Node(), DrawModifierNode {
    private var floorLayer: GraphicsLayer? = null
    private var dodgeLayer: GraphicsLayer? = null

    override fun onAttach() {
        val ctx = requireGraphicsContext()
        floorLayer = ctx.createGraphicsLayer().apply {
            blendMode = BlendMode.Plus
            alpha = COLOR_DODGE_FLOOR_ALPHA
        }
        dodgeLayer = ctx.createGraphicsLayer().apply {
            blendMode = BlendMode.ColorDodge
        }
    }

    override fun onDetach() {
        val ctx = requireGraphicsContext()
        floorLayer?.let(ctx::releaseGraphicsLayer)
        dodgeLayer?.let(ctx::releaseGraphicsLayer)
        floorLayer = null
        dodgeLayer = null
    }

    override fun ContentDrawScope.draw() {
        val floor = floorLayer
        val dodge = dodgeLayer
        if (floor == null || dodge == null) {
            drawContent()
            return
        }
        floor.record { this@draw.drawContent() }
        dodge.record { this@draw.drawContent() }
        drawLayer(floor)
        drawLayer(dodge)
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
