package com.music.spotui.ui.immersive.lyrics

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicExternalOn
import androidx.compose.material.icons.rounded.Piano
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.PopupProperties
import com.music.spotui.data.preferences.BitChordAudioPrefs
import com.music.spotui.data.preferences.KaraokePrefs
import com.music.spotui.data.preferences.KaraokeStem
import com.music.spotui.karaoke.KaraokeModelStore
import com.music.spotui.karaoke.KaraokeNeuralCoordinator
import com.music.spotui.karaoke.KaraokeStatus
import com.music.spotui.ui.immersive.components.immersiveClickable
import com.music.spotui.ui.immersive.glass
import com.music.spotui.ui.look.ThinSlider
import kotlin.math.roundToInt

/**
 * BitChord v1.12 Karaoke 4-stem mic button, Beta confirmation dialog, live `KaraokeStatus` pill,
 * and 4-stem mixer popup (Vocals, Drums, Bass, Instruments) powered by SCNet ONNX + Live DSP.
 */
@Composable
internal fun ImmersiveKaraokeButton(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val on = KaraokePrefs.sessionEnabled
    var popupOpen by remember { mutableStateOf(false) }
    var showBetaConfirm by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val status by KaraokeNeuralCoordinator.status.collectAsState()
    val modelState by KaraokeModelStore.state.collectAsState()

    LaunchedEffect(on) {
        popupOpen = on
        KaraokeNeuralCoordinator.refreshStatus()
    }

    if (showBetaConfirm) {
        AlertDialog(
            onDismissRequest = { showBetaConfirm = false },
            title = { Text("Enable Karaoke 4-Stem Mixer?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Karaoke separates Vocals, Drums, Bass, and Instruments in real time. " +
                        "Live 4-Stem DSP starts immediately on any stream, and BitChord's SCNet Neural AI (26.8 MB) " +
                        "activates on local & downloaded tracks for studio-grade isolation. Neural separation uses extra battery while active.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        BitChordAudioPrefs.setKaraokeBetaConfirmed(context, true)
                        showBetaConfirm = false
                        KaraokePrefs.setSessionEnabled(true)
                        popupOpen = true
                    },
                ) {
                    Text("Sing Along", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBetaConfirm = false }) {
                    Text("Not Now")
                }
            },
        )
    }

    val lit = on || focused
    val description = if (on) "Stop karaoke" else "Sing along: lower vocals"

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(36.dp)
            .graphicsLayer {
                val s = if (focused) 1.12f else 1f
                scaleX = s
                scaleY = s
            }
            .clip(CircleShape)
            .background(if (lit) Color.White else Color.White.copy(alpha = 0.14f))
            .border(
                width = if (focused) 2.dp else 0.dp,
                color = if (focused) Color.White else Color.Transparent,
                shape = CircleShape,
            )
            .onFocusChanged { focused = it.isFocused }
            .immersiveClickable(
                onClick = {
                    if (!on && !BitChordAudioPrefs.karaokeBetaConfirmed) {
                        showBetaConfirm = true
                    } else {
                        val next = !on
                        KaraokePrefs.setSessionEnabled(next)
                        popupOpen = next
                    }
                },
                pressedScale = 0.9f,
            )
            .semantics { contentDescription = description },
    ) {
        Icon(
            imageVector = Icons.Rounded.MicExternalOn,
            contentDescription = null,
            tint = if (lit) Color.Black else Color.White,
            modifier = Modifier.size(20.dp),
        )

        val shown = remember { MutableTransitionState(false) }
        shown.targetState = on && popupOpen
        if (shown.currentState || shown.targetState) {
            Popup(
                popupPositionProvider = remember { StemPopupAnchor() },
                onDismissRequest = { popupOpen = false },
                properties = PopupProperties(focusable = false, clippingEnabled = false),
            ) {
                AnimatedVisibility(visibleState = shown, enter = fadeIn(), exit = fadeOut()) {
                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .glass(RoundedCornerShape(20.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        val neuralReady = KaraokeNeuralCoordinator.activeMasks?.readyAtPlayhead == true &&
                            BitChordAudioPrefs.karaokeNeuralEngine
                        val badgeLabel = when {
                            status == KaraokeStatus.NotOnThisOutput -> "Bit-Perfect Bypass"
                            modelState is KaraokeModelStore.State.Downloading ->
                                "AI Model ${(modelState as KaraokeModelStore.State.Downloading).percent}%"
                            neuralReady -> "Neural AI · 4 Stems"
                            BitChordAudioPrefs.karaokeNeuralEngine && modelState is KaraokeModelStore.State.NotDownloaded ->
                                "Live DSP · Tap for AI"
                            else -> "Live 4-Stem DSP"
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.White.copy(alpha = 0.14f))
                                .clickable(
                                    enabled = modelState is KaraokeModelStore.State.NotDownloaded ||
                                        modelState is KaraokeModelStore.State.Failed,
                                ) {
                                    KaraokeModelStore.startDownload(context)
                                }
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = badgeLabel,
                                color = Color.White.copy(alpha = 0.90f),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        for (stem in KaraokeStem.entries) {
                            KaraokeStemRow(
                                stem = stem,
                                saved = KaraokePrefs.stemLevel(stem),
                                onChange = { KaraokePrefs.setStemLevel(context, stem, it) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KaraokeStemRow(
    stem: KaraokeStem,
    saved: Float,
    onChange: (Float) -> Unit,
) {
    var level by remember { mutableFloatStateOf(saved) }
    LaunchedEffect(saved) { level = saved }
    var beforeMute by remember { mutableFloatStateOf(if (saved > 0.001f) saved else 1f) }
    val label = stem.displayLabel
    val set = { value: Float ->
        level = value.coerceIn(0f, 1f)
        onChange(level)
    }
    val muted = level <= 0.001f
    val discAlpha by animateFloatAsState(if (muted) 0.12f else 0.26f, label = "stemDisc")

    Row(verticalAlignment = Alignment.CenterVertically) {
        ThinSlider(
            value = level,
            onValueChange = set,
            idleHeight = 6.dp,
            activeHeight = 10.dp,
            modifier = Modifier
                .width(128.dp)
                .padding(end = 10.dp)
                .semantics {
                    contentDescription = label
                    stateDescription = "${(level * 100).roundToInt()}%"
                    progressBarRangeInfo = ProgressBarRangeInfo(level, 0f..1f)
                    setProgress { set(it); true }
                },
        )
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = discAlpha))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {
                        if (muted) {
                            set(beforeMute.takeIf { it > 0.001f } ?: 1f)
                        } else {
                            beforeMute = level
                            set(0f)
                        }
                    },
                )
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = stem.icon,
                contentDescription = null,
                tint = Color.White.copy(alpha = if (muted) 0.45f else 1f),
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

private val KaraokeStem.displayLabel: String
    get() = when (this) {
        KaraokeStem.Vocals -> "Vocals"
        KaraokeStem.Drums -> "Drums"
        KaraokeStem.Bass -> "Bass"
        KaraokeStem.Other -> "Instruments"
    }

private val KaraokeStem.icon: ImageVector
    get() = when (this) {
        KaraokeStem.Vocals -> Icons.Rounded.Mic
        KaraokeStem.Drums -> KaraokeDrumIcon
        KaraokeStem.Bass -> KaraokeBassIcon
        KaraokeStem.Other -> Icons.Rounded.Piano
    }

private val KaraokeDrumIcon: ImageVector by lazy {
    ImageVector.Builder("KaraokeDrum", 24.dp, 24.dp, 24f, 24f).path(
        stroke = SolidColor(Color.White),
        strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ) {
        moveTo(6f, 3f); lineTo(10.5f, 8.2f)
        moveTo(18f, 3f); lineTo(13.5f, 8.2f)
        moveTo(4f, 11f)
        arcTo(8f, 2.8f, 0f, isMoreThanHalf = true, isPositiveArc = true, 20f, 11f)
        arcTo(8f, 2.8f, 0f, isMoreThanHalf = true, isPositiveArc = true, 4f, 11f)
        moveTo(4f, 11f); lineTo(4f, 17f)
        arcTo(8f, 2.8f, 0f, isMoreThanHalf = false, isPositiveArc = false, 20f, 17f)
        lineTo(20f, 11f)
    }.build()
}

private val KaraokeBassIcon: ImageVector by lazy {
    ImageVector.Builder("KaraokeBass", 24.dp, 24.dp, 24f, 24f)
        .path(fill = SolidColor(Color.White), pathFillType = PathFillType.EvenOdd) {
            moveTo(11.29f, 16.69f)
            arcTo(4.1f, 4.1f, 0f, isMoreThanHalf = true, isPositiveArc = true, 7.51f, 12.91f)
            arcTo(2.8f, 2.8f, 0f, isMoreThanHalf = true, isPositiveArc = true, 11.29f, 16.69f)
            close()
            moveTo(6.48f, 14.89f); lineTo(9.31f, 17.72f); lineTo(9.90f, 17.13f); lineTo(7.07f, 14.30f); close()
            moveTo(4.85f, 16.24f); lineTo(7.96f, 19.35f); lineTo(8.56f, 18.75f); lineTo(5.45f, 15.64f); close()
        }
        .path(stroke = SolidColor(Color.White), strokeLineWidth = 1.6f, strokeLineCap = StrokeCap.Round) {
            moveTo(10f, 14.2f); lineTo(19f, 5.2f)
        }
        .path(stroke = SolidColor(Color.White), strokeLineWidth = 2.4f, strokeLineCap = StrokeCap.Round) {
            moveTo(18.9f, 5.3f); lineTo(21.3f, 2.9f)
        }
        .path(fill = SolidColor(Color.White)) {
            stemCircle(20.24f, 6.44f, 0.5f)
            stemCircle(20.86f, 5.82f, 0.5f)
            stemCircle(21.48f, 5.2f, 0.5f)
            stemCircle(22.1f, 4.58f, 0.5f)
        }
        .build()
}

private fun PathBuilder.stemCircle(cx: Float, cy: Float, r: Float) {
    moveTo(cx - r, cy)
    arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, cx + r, cy)
    arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, cx - r, cy)
    close()
}

private class StemPopupAnchor : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val gap = (anchorBounds.height * 0.25f).roundToInt()
        val left = anchorBounds.left - gap - popupContentSize.width
        val x = if (left >= 8) {
            left
        } else {
            (anchorBounds.right - popupContentSize.width)
                .coerceIn(8, (windowSize.width - popupContentSize.width - 8).coerceAtLeast(8))
        }
        val y = anchorBounds.top.coerceIn(8, (windowSize.height - popupContentSize.height - 8).coerceAtLeast(8))
        return IntOffset(x, y)
    }
}
