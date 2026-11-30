package com.music.spotui.ui.components

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText
import com.music.spotui.ui.theme.tone

private const val PREFS_NAME = "settings_prefs"
private const val KEY_PERCENT = "lyrics_text_percent"
private const val KEY_COLOR = "lyrics_text_color"
private const val KEY_OFFSET_MS = "lyrics_offset_ms"

const val MIN_LYRICS_PERCENT = 70
const val MAX_LYRICS_PERCENT = 200
const val MIN_LYRICS_OFFSET_MS = -2000
const val MAX_LYRICS_OFFSET_MS = 2000

val LYRICS_SIZE_PRESETS = listOf(70, 85, 100, 120, 140, 170, 200)

fun clampLyricsPercent(percent: Int): Int = percent.coerceIn(MIN_LYRICS_PERCENT, MAX_LYRICS_PERCENT)

fun clampLyricsOffsetMs(offsetMs: Int): Int = offsetMs.coerceIn(MIN_LYRICS_OFFSET_MS, MAX_LYRICS_OFFSET_MS)

fun formatLyricsOffsetMs(offsetMs: Int): String = when {
    offsetMs > 0 -> "+${offsetMs} ms"
    offsetMs < 0 -> "${offsetMs} ms"
    else -> "0 ms"
}

/**
 * Shifts raw playback position by hardware output lag (e.g. Bluetooth) and user lyrics sync offset.
 * Positive [userOffsetMs] advances lyrics earlier; negative [userOffsetMs] delays lyrics later.
 */
fun adjustedLyricsPositionMs(rawPositionMs: Long, outputLagMs: Long, userOffsetMs: Int): Long =
    (rawPositionMs - outputLagMs + userOffsetMs.toLong()).coerceAtLeast(0L)

/** Inverse of [adjustedLyricsPositionMs] when tapping a synced lyric line to seek audio. */
fun adjustedLyricsSeekTargetMs(lineTimeMs: Long, outputLagMs: Long, userOffsetMs: Int): Long =
    (lineTimeMs + outputLagMs - userOffsetMs.toLong()).coerceAtLeast(0L)

object LyricsAppearancePrefs {
    @Volatile private var cachedOffsetMs: Int? = null

    fun percent(context: Context): Int =
        clampLyricsPercent(prefs(context).getInt(KEY_PERCENT, 100))

    fun setPercent(context: Context, percent: Int) {
        prefs(context).edit().putInt(KEY_PERCENT, clampLyricsPercent(percent)).apply()
    }

    fun setColor(context: Context, argb: Int) {
        prefs(context).edit().putInt(KEY_COLOR, argb).apply()
    }

    fun offsetMs(context: Context): Int {
        cachedOffsetMs?.let { return it }
        val loaded = clampLyricsOffsetMs(prefs(context).getInt(KEY_OFFSET_MS, 0))
        cachedOffsetMs = loaded
        return loaded
    }

    internal fun syncCachedOffset(offsetMs: Int) {
        cachedOffsetMs = clampLyricsOffsetMs(offsetMs)
    }

    fun setOffsetMs(context: Context, offsetMs: Int) {
        val clamped = clampLyricsOffsetMs(offsetMs)
        cachedOffsetMs = clamped
        prefs(context).edit().putInt(KEY_OFFSET_MS, clamped).apply()
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}

data class LyricsAppearance(
    val percent: Int,
    val argb: Int,
    val offsetMs: Int = 0,
) {
    val scale: Float get() = percent / 100f
    fun color(default: Color): Color = if (argb == 0) default else Color(argb)
}

@Composable
fun rememberLyricsAppearance(): LyricsAppearance {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences(PREFS_NAME, 0) }
    fun read(): LyricsAppearance {
        val offset = clampLyricsOffsetMs(prefs.getInt(KEY_OFFSET_MS, 0))
        LyricsAppearancePrefs.syncCachedOffset(offset)
        return LyricsAppearance(
            percent = clampLyricsPercent(prefs.getInt(KEY_PERCENT, 100)),
            argb = prefs.getInt(KEY_COLOR, 0),
            offsetMs = offset,
        )
    }
    var appearance by remember(prefs) { mutableStateOf(read()) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == KEY_PERCENT || key == KEY_COLOR || key == KEY_OFFSET_MS) {
                appearance = read()
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        appearance = read()
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return appearance
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LyricsAppearanceControls() {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences(PREFS_NAME, 0) }
    val appearance = rememberLyricsAppearance()
    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.extension_detail_size), color = MaterialTheme.colorScheme.onSurface)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (percent in LYRICS_SIZE_PRESETS) {
                val chosen = appearance.percent == percent
                Text(
                    "$percent%",
                    color = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(
                            if (chosen) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
                        )
                        .clickable { prefs.edit().putInt(KEY_PERCENT, percent).apply() }
                        .semantics { selected = chosen }
                        .padding(vertical = 10.dp, horizontal = 12.dp),
                )
            }
        }
        Text(stringResource(R.string.supporter_accent), color = MaterialTheme.colorScheme.onSurface)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.language_auto),
                color = if (appearance.argb == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { prefs.edit().putInt(KEY_COLOR, 0).apply() }
                    .semantics { selected = appearance.argb == 0 }
                    .padding(vertical = 12.dp, horizontal = 6.dp),
            )
            for ((color, label) in listOf(
                0xFF80CBC4.toInt() to R.string.color_green,
                0xFF90CAF9.toInt() to R.string.color_blue,
                0xFFF48FB1.toInt() to R.string.color_pink,
            )) {
                val name = stringResource(label)
                val chosen = appearance.argb == color
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color(color))
                        .border(if (chosen) 2.5.dp else 0.dp, if (chosen) Color.White else Color.Transparent, CircleShape)
                        .clickable { prefs.edit().putInt(KEY_COLOR, color).apply() }
                        .semantics { contentDescription = name; selected = chosen },
                )
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.lyrics_offset_title), color = MaterialTheme.colorScheme.onSurface)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    formatLyricsOffsetMs(appearance.offsetMs),
                    color = if (appearance.offsetMs == 0) AppMuted else MaterialTheme.colorScheme.primary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (appearance.offsetMs != 0) {
                    Text(
                        stringResource(R.string.lyrics_offset_reset),
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { LyricsAppearancePrefs.setOffsetMs(context, 0) }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
        Text(
            stringResource(R.string.lyrics_offset_detail),
            color = AppMuted,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((delta, label) in listOf(-250 to "−250", -100 to "−100", -50 to "−50", 50 to "+50", 100 to "+100", 250 to "+250")) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                        .clickable {
                            LyricsAppearancePrefs.setOffsetMs(context, appearance.offsetMs + delta)
                        },
                ) {
                    Text(label, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
fun LyricsAppearanceDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tone(0xFF1E1E22),
        title = {
            Text(
                stringResource(R.string.lyrics_appearance_title),
                color = AppText,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                LyricsAppearanceControls()
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(android.R.string.ok), color = AppAccent, fontWeight = FontWeight.SemiBold)
            }
        },
    )
}
