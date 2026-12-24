/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * wearos/src/main/java/com/music/bitchord/wear/ui/{Ambient,MeshBackground,WearHaptics}.kt (v1.12).
 * Integrated with Revera's Wear OS companion & standalone extension player.
 */
package app.myspoti.wear

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import kotlinx.coroutines.delay

internal val WearBrandMesh = listOf(
    Color(0xFFFA2D48),
    Color(0xFF7B2FF7),
    Color(0xFFFF7A45),
    Color(0xFF2E1A8A),
)

private const val MESH_FADE_MS = 900

private val MESH_ANCHORS = listOf(
    Offset(0.20f, 0.25f),
    Offset(0.80f, 0.20f),
    Offset(0.75f, 0.80f),
    Offset(0.25f, 0.75f),
)

/**
 * BitChord's 4-anchor radial mesh backdrop for Wear OS: drawn from a cached draw layer
 * without expensive blur passes so round OLED watch faces stay at full frame rate.
 */
@Composable
internal fun WearMeshBackground(
    colors: List<Color> = WearBrandMesh,
    modifier: Modifier = Modifier,
) {
    val tuned = remember(colors) {
        (colors.ifEmpty { WearBrandMesh } + WearBrandMesh).take(4).map(::tuneWatchColor)
    }
    val c0 by animateColorAsState(tuned[0], tween(MESH_FADE_MS), label = "mesh0")
    val c1 by animateColorAsState(tuned[1], tween(MESH_FADE_MS), label = "mesh1")
    val c2 by animateColorAsState(tuned[2], tween(MESH_FADE_MS), label = "mesh2")
    val c3 by animateColorAsState(tuned[3], tween(MESH_FADE_MS), label = "mesh3")
    val base by animateColorAsState(dimWatchColor(tuned[0]), tween(MESH_FADE_MS), label = "meshBase")

    Spacer(
        modifier
            .fillMaxSize()
            .drawWithCache {
                val radius = size.maxDimension * 0.62f
                val blobs = listOf(c0, c1, c2, c3).mapIndexed { i, color ->
                    val center = Offset(MESH_ANCHORS[i].x * size.width, MESH_ANCHORS[i].y * size.height)
                    center to Brush.radialGradient(
                        colors = listOf(color.copy(alpha = 0.80f), color.copy(alpha = 0f)),
                        center = center,
                        radius = radius,
                    )
                }
                val scrim = Brush.verticalGradient(
                    listOf(
                        Color.Black.copy(alpha = 0.32f),
                        Color.Black.copy(alpha = 0.20f),
                        Color.Black.copy(alpha = 0.58f),
                    ),
                )
                onDrawBehind {
                    drawRect(base)
                    blobs.forEach { (center, brush) -> drawCircle(brush, radius, center) }
                    drawRect(scrim)
                }
            },
    )
}

private fun tuneWatchColor(c: Color): Color = Color(
    red = (c.red * 0.85f + 0.08f).coerceIn(0.10f, 0.72f),
    green = (c.green * 0.85f + 0.06f).coerceIn(0.08f, 0.68f),
    blue = (c.blue * 0.85f + 0.10f).coerceIn(0.10f, 0.76f),
    alpha = 1f,
)

private fun dimWatchColor(c: Color): Color = Color(
    red = (c.red * 0.18f).coerceIn(0.03f, 0.16f),
    green = (c.green * 0.18f).coerceIn(0.03f, 0.15f),
    blue = (c.blue * 0.20f).coerceIn(0.04f, 0.18f),
    alpha = 1f,
)

/**
 * BitChord's brief wrist-motor waveforms for pause and resume events.
 */
internal class WearHaptics(context: Context) {
    private val app = context.applicationContext

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    private val pauseEffect = VibrationEffect.createWaveform(
        longArrayOf(0L, 22L, 38L, 16L),
        intArrayOf(0, 200, 0, 120),
        -1,
    )
    private val resumeEffect = VibrationEffect.createWaveform(
        longArrayOf(0L, 14L, 22L, 20L),
        intArrayOf(0, 120, 0, 200),
        -1,
    )

    fun pause() = vibrate(pauseEffect)
    fun resume() = vibrate(resumeEffect)

    private fun vibrate(effect: VibrationEffect) {
        val motor = vibrator ?: return
        if (!motor.hasVibrator()) return
        val enabled = runCatching {
            Settings.System.getInt(app.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0
        }.getOrDefault(true)
        if (!enabled) return
        runCatching { motor.vibrate(effect) }
    }
}

@Composable
internal fun WatchPlaybackHapticsEffect(playing: WatchPlaying?, ambientActive: Boolean) {
    val context = LocalContext.current
    val haptics = remember(context) { WearHaptics(context) }
    var lastTitle by remember { mutableStateOf<String?>(null) }
    var lastPlaying by remember { mutableStateOf<Boolean?>(null) }

    LaunchedEffect(playing?.name, playing?.playing, ambientActive) {
        val prevTitle = lastTitle
        val prevPlaying = lastPlaying
        lastTitle = playing?.name
        lastPlaying = playing?.playing
        if (ambientActive || prevTitle == null || prevPlaying == null || playing == null) {
            return@LaunchedEffect
        }
        if (prevTitle == playing.name && prevPlaying != playing.playing) {
            if (playing.playing) haptics.resume() else haptics.pause()
        }
    }
}

internal data class WearAmbientState(
    val active: Boolean = false,
    val tick: Int = 0,
    val burnInProtection: Boolean = true,
)

@Composable
internal fun rememberWearAmbientState(): WearAmbientState {
    val context = LocalContext.current
    val pm = remember(context) { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }
    var active by remember { mutableStateOf(pm?.isInteractive == false) }
    var tick by remember { mutableIntStateOf(0) }

    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> active = true
                    Intent.ACTION_SCREEN_ON -> active = false
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        runCatching { context.registerReceiver(receiver, filter) }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    LaunchedEffect(active) {
        while (active) {
            delay(60_000L)
            tick = (tick + 1) % 8
        }
    }
    return WearAmbientState(active = active, tick = tick)
}

/**
 * BitChord's Always-On Display (AOD) watch player with 8-step circular burn-in orbit (±6dp).
 */
@Composable
internal fun WatchAmbientOverlay(playing: WatchPlaying?, ambient: WearAmbientState) {
    val shift = remember(ambient.tick, ambient.burnInProtection) {
        if (!ambient.burnInProtection) {
            Offset.Zero
        } else {
            val step = ambient.tick % 8
            val dx = intArrayOf(0, 4, 6, 4, 0, -4, -6, -4)[step]
            val dy = intArrayOf(-6, -4, 0, 4, 6, 4, 0, -4)[step]
            Offset(dx.toFloat(), dy.toFloat())
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        val w = maxWidth
        val h = maxHeight
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .align(Alignment.Center)
                .offset(shift.x.dp, shift.y.dp),
        ) {
            Text(
                text = playing?.name ?: "Revera",
                style = MaterialTheme.typography.titleMedium,
                color = Color.White.copy(alpha = 0.90f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = w * 0.76f),
            )
            val sub = playing?.artists?.takeIf { it.isNotBlank() } ?: "Paused"
            Text(
                text = sub,
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.55f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = w * 0.68f),
            )
        }
        Text(
            text = "REVERA",
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.38f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .offset(shift.x.dp, shift.y.dp)
                .padding(bottom = h * 0.09f),
        )
    }
}

internal object WatchAudioOutput {
    fun openPicker(context: Context) {
        val mediaPanel = Intent("com.android.settings.panel.action.MEDIA_OUTPUT")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val btSettings = Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(mediaPanel) }.isFailure) {
            runCatching { context.startActivity(btSettings) }
        }
    }
}
