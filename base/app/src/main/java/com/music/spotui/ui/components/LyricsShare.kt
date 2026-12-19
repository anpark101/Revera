package com.music.spotui.ui.components

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.FileProvider
import app.myspoti.engine.R
import com.bumptech.glide.Glide
import com.music.spotui.data.entity.Lyrics
import com.music.spotui.di.Graph
import com.music.spotui.di.SongPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val lyricShareScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + kotlinx.coroutines.CoroutineExceptionHandler { _, t -> app.myspoti.host.android.AppLog.d("lyric-share: ${t.javaClass.simpleName}: ${t.message}") })

/**
 * Renders BitChord's Apple Music-style Lyric Quote Card PNG (artwork-tinted gradient platter,
 * rounded album sleeve, title & artist header, bold lyric lines, and Revera wordmark) and shares
 * it alongside the plain-text quote & Spotify link.
 */
fun shareLyricLines(context: Context, lyrics: Lyrics, range: IntRange, title: String, artist: String) {
    val lines = range.mapNotNull { lyrics.lines.getOrNull(it)?.text?.trim() }
        .filter { it.isNotEmpty() && it != "♪" }
        .take(6)
    if (lines.isEmpty()) return
    val id = SongPlayer.currentTrackId
    val text = buildString {
        append(lines.joinToString("\n"))
        append("\n\n— ").append(title).append(" · ").append(artist)
        if (id.isNotBlank()) append('\n').append("https://open.spotify.com/track/").append(id)
    }
    val coverUri = runCatching { Graph.currentSongState.coverUri.value }.getOrDefault("")

    lyricShareScope.launch {
        val imageUri = withContext(Dispatchers.IO) {
            runCatching {
                val cover = loadQuoteCover(context, coverUri)
                val bmp = renderLyricQuoteCard(title, artist, lines, cover)
                val dir = File(context.cacheDir, "shared").apply { mkdirs() }
                val file = File(dir, "revera_lyrics_quote.png")
                file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            }.getOrNull()
        }

        val send = Intent(Intent.ACTION_SEND).apply {
            if (imageUri != null) {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, imageUri)
                putExtra(Intent.EXTRA_TEXT, text)
                clipData = ClipData.newRawUri(title, imageUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } else {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
        }
        val chooser = Intent.createChooser(send, context.getString(R.string.lyrics_share)).apply {
            if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}

private fun loadQuoteCover(context: Context, uri: String): Bitmap? {
    if (uri.isBlank()) return null
    val bmp = runCatching {
        Glide.with(context.applicationContext)
            .asBitmap()
            .load(app.myspoti.host.android.Covers.large(uri))
            .submit(512, 512)
            .get()
    }.getOrNull() ?: return null
    return if (bmp.config == Bitmap.Config.HARDWARE) bmp.copy(Bitmap.Config.ARGB_8888, false) else bmp
}

private fun resolveShareTypeface(fontRes: Int, fallbackFamily: String, fallbackStyle: Int): Typeface =
    runCatching {
        if (com.music.spotui.data.preferences.AppFontPref.system) null
        else androidx.core.content.res.ResourcesCompat.getFont(Graph.context, fontRes)
    }.getOrNull() ?: Typeface.create(fallbackFamily, fallbackStyle)

internal fun renderLyricQuoteCard(
    title: String,
    artist: String,
    lines: List<String>,
    cover: Bitmap?,
): Bitmap {
    val w = 1080
    val pad = 84f
    val innerW = (w - pad * 2).toInt()
    val joinedLyrics = lines.joinToString("\n\n")
    val arabicLyrics = com.music.spotui.ui.theme.usesArabicScript(joinedLyrics)
    val arabicHeader = com.music.spotui.ui.theme.usesArabicScript(title) || com.music.spotui.ui.theme.usesArabicScript(artist)

    val lyricPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = if (lines.sumOf { it.length } > 140) 52f else 62f
        letterSpacing = if (arabicLyrics) 0f else -0.012f
        typeface = resolveShareTypeface(
            if (arabicLyrics) R.font.vazirmatn_extrabold else R.font.sf_pro_display_bold,
            "sans-serif",
            Typeface.BOLD,
        )
    }
    val lyricLayout = StaticLayout.Builder
        .obtain(joinedLyrics, 0, joinedLyrics.length, lyricPaint, innerW)
        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
        .setLineSpacing(6f, 1.12f)
        .setIncludePad(false)
        .build()

    val headerH = 156f
    val footerH = 110f
    val h = (pad + headerH + 56f + lyricLayout.height + 64f + footerH + pad).toInt().coerceIn(960, 1920)

    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    val (topCol, botCol) = sampleCardGradient(cover)
    paint.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), topCol, botCol, Shader.TileMode.CLAMP)
    c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
    paint.shader = null

    if (cover != null) {
        val tiny = Bitmap.createScaledBitmap(cover, 20, 20, true)
        paint.alpha = 88
        c.drawBitmap(tiny, null, RectF(-120f, -120f, w + 120f, h + 120f), paint)
        paint.alpha = 255
    }

    paint.color = Color.argb(92, 8, 8, 12)
    c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)

    // Header: rounded cover art + Title + Artist
    val artSize = 132f
    val artRect = RectF(pad, pad, pad + artSize, pad + artSize)
    if (cover != null) {
        val shader = BitmapShader(cover, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val matrix = Matrix()
        val scale = maxOf(artSize / cover.width, artSize / cover.height)
        matrix.setScale(scale, scale)
        matrix.postTranslate(artRect.left, artRect.top)
        shader.setLocalMatrix(matrix)
        val artPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader }
        c.drawRoundRect(artRect, 24f, 24f, artPaint)
    } else {
        paint.color = Color.argb(60, 255, 255, 255)
        c.drawRoundRect(artRect, 24f, 24f, paint)
    }

    val textX = pad + artSize + 32f
    val maxTitleW = w - pad - textX
    val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 40f
        letterSpacing = if (arabicHeader) 0f else -0.01f
        typeface = resolveShareTypeface(
            if (arabicHeader) R.font.vazirmatn_bold else R.font.sf_pro_display_semibold,
            "sans-serif",
            Typeface.BOLD,
        )
    }
    val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(196, 255, 255, 255)
        textSize = 32f
        typeface = resolveShareTypeface(
            if (arabicHeader) R.font.vazirmatn_medium else R.font.sf_pro_display_regular,
            "sans-serif-medium",
            Typeface.NORMAL,
        )
    }
    val clippedTitle = TextUtils.ellipsize(title, titlePaint, maxTitleW, TextUtils.TruncateAt.END).toString()
    val clippedArtist = TextUtils.ellipsize(artist, subPaint, maxTitleW, TextUtils.TruncateAt.END).toString()
    c.drawText(clippedTitle, textX, pad + 60f, titlePaint)
    c.drawText(clippedArtist, textX, pad + 108f, subPaint)

    // Lyric lines
    c.save()
    c.translate(pad, pad + headerH + 48f)
    lyricLayout.draw(c)
    c.restore()

    // Footer brand mark
    val brandPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(180, 255, 255, 255)
        textSize = 30f
        letterSpacing = 0.04f
        typeface = resolveShareTypeface(R.font.sf_pro_display_semibold, "sans-serif", Typeface.BOLD)
    }
    c.drawText("Revera", pad, h - pad, brandPaint)
    return out
}

private fun sampleCardGradient(cover: Bitmap?): Pair<Int, Int> {
    if (cover == null || cover.width <= 0 || cover.height <= 0) {
        return Color.rgb(46, 18, 28) to Color.rgb(16, 16, 22)
    }
    val small = Bitmap.createScaledBitmap(cover, 12, 12, true)
    val px = IntArray(144)
    small.getPixels(px, 0, 12, 0, 0, 12, 12)
    var r = 0L; var g = 0L; var b = 0L; var n = 0L
    for (p in px) {
        r += (p ushr 16) and 0xFF
        g += (p ushr 8) and 0xFF
        b += p and 0xFF
        n++
    }
    val ar = ((r / n) * 0.55).toInt().coerceIn(18, 150)
    val ag = ((g / n) * 0.55).toInt().coerceIn(18, 150)
    val ab = ((b / n) * 0.55).toInt().coerceIn(18, 150)
    val top = Color.rgb(ar, ag, ab)
    val bot = Color.rgb((ar * 0.35).toInt(), (ag * 0.35).toInt(), (ab * 0.38).toInt())
    return top to bot
}
