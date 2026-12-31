/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * tv/src/main/java/com/music/bitchord/ui/tv/components/TvKit.kt, TvComponents.kt,
 * TvMiniEqualizer.kt, and TvApp.kt (TvTopBar, TvAppMark).
 * Modified for Revera, 2026-11.
 */
package com.music.spotui.ui.tv

import android.graphics.Bitmap
import android.util.LruCache
import android.view.KeyEvent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import com.bumptech.glide.Glide
import com.music.spotui.ui.look.LocalReduceMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.myspoti.engine.R
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.music.spotui.data.entity.SongsModel
import kotlinx.coroutines.delay
import kotlin.math.floor

/** The destinations in BitChord's tvOS top bar, plus Extensions for Revera. */
internal enum class TvTab { Home, Explore, Library, Extensions, NowPlaying, Search, Settings }

// ─────────────────────────────────────────────────────────────────────────────
// BitChord tvOS Focus & Platter Primitives (TvKit.kt)
// ─────────────────────────────────────────────────────────────────────────────

internal val LiftSpring = spring<Float>(dampingRatio = 0.72f, stiffness = 420f)
internal val LiftDpSpring = spring<Dp>(dampingRatio = 1f, stiffness = 420f)

@Composable
internal fun Modifier.tvTrackFocus(interactionSource: MutableInteractionSource): Modifier {
    val focused by interactionSource.collectIsFocusedAsState()
    val chrome = LocalTvChrome.current
    val requester = remember { FocusRequester() }
    LaunchedEffect(focused) { if (focused) chrome.lastFocused = requester }
    return this.focusRequester(requester)
}

@Composable
internal fun Modifier.tvLiftVisual(
    interactionSource: MutableInteractionSource,
    shape: Shape,
    focusedScale: Float = 1.08f,
    elevation: Dp = 14.dp,
): Modifier {
    val focused by interactionSource.collectIsFocusedAsState()
    val pressed by interactionSource.collectIsPressedAsState()
    val scale = animateFloatAsState(
        targetValue = when {
            pressed -> 1f + (focusedScale - 1f) * 0.35f
            focused -> focusedScale
            else -> 1f
        },
        animationSpec = LiftSpring,
        label = "tvLiftScale",
    )
    val shadow = animateDpAsState(
        targetValue = if (focused && !pressed) elevation else 0.dp,
        animationSpec = LiftDpSpring,
        label = "tvLiftShadow",
    )
    return this
        .zIndex(if (focused) 1f else 0f)
        .graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
            shadowElevation = shadow.value.toPx()
            this.shape = shape
            clip = true
            ambientShadowColor = Color.Black
            spotShadowColor = Color.Black
        }
}

/**
 * tvOS focus: the focused element lifts towards the viewer — grows and casts a soft shadow —
 * and is never outlined.
 */
@Composable
internal fun Modifier.tvLift(
    interactionSource: MutableInteractionSource,
    shape: Shape,
    focusedScale: Float = 1.08f,
    elevation: Dp = 14.dp,
): Modifier = this
    .tvTrackFocus(interactionSource)
    .tvLiftVisual(interactionSource, shape, focusedScale, elevation)

/** Click (and optional long-press) with no ripple; single focus node on TV. */
@OptIn(ExperimentalFoundationApi::class)
internal fun Modifier.tvClick(
    interactionSource: MutableInteractionSource,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier = combinedClickable(
    interactionSource = interactionSource,
    indication = null,
    enabled = enabled,
    onLongClick = onLongClick,
    onClick = onClick,
)

/** Fills the layer behind the content with [resting], or the white platter while focused. */
@Composable
internal fun Modifier.tvPlatter(
    interactionSource: MutableInteractionSource,
    resting: Color,
    focused: Color = TvGlass.Platter,
): Modifier {
    val isFocused by interactionSource.collectIsFocusedAsState()
    val color = animateColorAsState(
        targetValue = if (isFocused) focused else resting,
        animationSpec = tween(140),
        label = "tvPlatter",
    )
    return drawBehind { drawRect(color.value) }
}

/** Puts focus here once when first entering composition. */
@Composable
internal fun Modifier.tvInitialFocus(enabled: Boolean = true): Modifier {
    if (!enabled) return this
    val requester = remember { FocusRequester() }
    LaunchedEffect(requester) { delay(50); runCatching { requester.requestFocus() } }
    return focusRequester(requester)
}

/** Borderless tvOS focus lift kept for TvNowPlaying Up Next cards. */
@Composable
internal fun Modifier.tvFocusLook(
    focused: Boolean,
    shape: RoundedCornerShape,
    @Suppress("UNUSED_PARAMETER") corner: Dp,
    focusedScale: Float = 1.07f,
): Modifier {
    val scale = animateFloatAsState(if (focused) focusedScale else 1f, LiftSpring, label = "cardFocus")
    val shadow = animateDpAsState(if (focused) 14.dp else 0.dp, LiftDpSpring, label = "cardShadow")
    return this
        .zIndex(if (focused) 1f else 0f)
        .graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
            shadowElevation = shadow.value.toPx()
            this.shape = shape
            clip = true
            ambientShadowColor = Color.Black
            spotShadowColor = Color.Black
        }
}

@Composable
internal fun Modifier.tvPill(
    shape: RoundedCornerShape = RoundedCornerShape(50),
    base: Color = Color.Transparent,
    focusedFill: Color = TvGlass.Platter,
    focusedScale: Float = 1.08f,
    onClick: () -> Unit,
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    return this
        .tvLift(interaction, shape, focusedScale = focusedScale, elevation = 10.dp)
        .tvPlatter(interaction, resting = base, focused = focusedFill)
        .tvClick(interaction, onClick = onClick)
}

// ─────────────────────────────────────────────────────────────────────────────
// Chrome: Floating Tab Bar Scroll Coordination (TvKit.kt)
// ─────────────────────────────────────────────────────────────────────────────

@Stable
internal class TvChrome {
    var contentScrolled by mutableStateOf(false)
    var scrollToTopRequests by mutableIntStateOf(0)
    var epoch by mutableIntStateOf(0)
    var lastFocused: FocusRequester? = null
}

internal val LocalTvChrome = staticCompositionLocalOf { TvChrome() }

@Composable
internal fun TvChromeScrollEffect(state: LazyListState) {
    val chrome = LocalTvChrome.current
    val scrolled by remember(state) {
        derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 32 }
    }
    LaunchedEffect(scrolled, chrome.epoch) { chrome.contentScrolled = scrolled }
    val seen = remember { chrome.scrollToTopRequests }
    val requests = chrome.scrollToTopRequests
    LaunchedEffect(requests) { if (requests != seen) state.animateScrollToItem(0) }
}

@Composable
internal fun TvChromeScrollEffect(state: LazyGridState) {
    val chrome = LocalTvChrome.current
    val scrolled by remember(state) {
        derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 32 }
    }
    LaunchedEffect(scrolled, chrome.epoch) { chrome.contentScrolled = scrolled }
    val seen = remember { chrome.scrollToTopRequests }
    val requests = chrome.scrollToTopRequests
    LaunchedEffect(requests) { if (requests != seen) state.animateScrollToItem(0) }
}

@Composable
internal fun TvChromePinned() {
    val chrome = LocalTvChrome.current
    LaunchedEffect(chrome.epoch) { chrome.contentScrolled = false }
}

// ─────────────────────────────────────────────────────────────────────────────
// BitChord Scrolling Primitives (TvRow, TvFeedScrollSpec, TvComfortScrollSpec)
// ─────────────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalFoundationApi::class)
private object TvRowNoScrollSpec : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

@OptIn(ExperimentalFoundationApi::class)
private class TvFeedScrollSpec(private val anchor: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
        offset - anchor
}

@OptIn(ExperimentalFoundationApi::class)
private class TvComfortScrollSpec(private val top: Float, private val bottom: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val end = containerSize - bottom
        return when {
            offset < top -> offset - top
            offset + size > end -> (offset + size - end).coerceAtMost(offset - top)
            else -> 0f
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ProvideTvComfortScrolling(top: Dp, bottom: Dp, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val spec = remember(density, top, bottom) {
        with(density) { TvComfortScrollSpec(top.toPx(), bottom.toPx()) }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ProvideTvFeedScrolling(anchor: Dp, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val spec = remember(density, anchor) { TvFeedScrollSpec(with(density) { anchor.toPx() }) }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
internal fun <T> TvRow(
    items: List<T>,
    key: (T) -> Any,
    modifier: Modifier = Modifier,
    leading: Dp = TvDimensions.SafeMarginHorizontal,
    trailing: Dp = TvDimensions.SafeMarginHorizontal,
    spacing: Dp = TvDimensions.CardSpacing,
    top: Dp = 11.dp,
    bottom: Dp = 14.dp,
    contentType: (T) -> Any? = { null },
    itemContent: @Composable (index: Int, item: T) -> Unit,
) {
    val state = rememberLazyListState()
    var first by remember { mutableIntStateOf(state.firstVisibleItemIndex) }
    var focused by remember { mutableIntStateOf(-1) }
    val entry = remember { FocusRequester() }
    val density = LocalDensity.current

    LaunchedEffect(focused) {
        if (focused < 0) return@LaunchedEffect
        val info = state.layoutInfo
        val itemSize = info.visibleItemsInfo.firstOrNull()?.size ?: return@LaunchedEffect
        val lead = with(density) { leading.toPx() }
        val trail = with(density) { trailing.toPx() }
        val gap = with(density) { spacing.toPx() }
        val slots = ((info.viewportSize.width - lead - trail + gap) / (itemSize + gap)).toInt().coerceAtLeast(1)
        val next = when {
            focused < first -> focused
            focused > first + slots - 1 -> focused - slots + 1
            else -> first
        }
        if (next != first || state.firstVisibleItemIndex != next || state.firstVisibleItemScrollOffset != 0) {
            first = next
            state.animateScrollToItem(next)
        }
    }

    CompositionLocalProvider(LocalBringIntoViewSpec provides TvRowNoScrollSpec) {
        LazyRow(
            state = state,
            contentPadding = PaddingValues(start = leading, end = trailing, top = top, bottom = bottom),
            horizontalArrangement = Arrangement.spacedBy(spacing),
            modifier = modifier
                .fillMaxWidth()
                .focusProperties { enter = { entry } }
                .focusGroup(),
        ) {
            itemsIndexed(
                items = items,
                key = { index, item -> "${key(item)}#$index" },
                contentType = { _, item -> contentType(item) },
            ) { index, item ->
                Box(
                    modifier = Modifier
                        .then(if (index == first) Modifier.focusRequester(entry) else Modifier)
                        .onFocusChanged { if (it.hasFocus) focused = index },
                ) {
                    itemContent(index, item)
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Animated 3-Bar Equalizer (TvMiniEqualizer.kt) — Draw-only Canvas (zero layout invalidation)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
internal fun TvMiniEqualizer(
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    barColor: Color = Color.White,
    maxHeight: Dp = 10.dp,
    barWidth: Dp = 2.dp,
    barSpacing: Dp = 2.dp,
) {
    val reduceMotion = LocalReduceMotion.current
    val totalWidth = barWidth * 3 + barSpacing * 2
    if (!isPlaying || reduceMotion == true) {
        Canvas(modifier = modifier.size(width = totalWidth, height = maxHeight)) {
            val w = barWidth.toPx()
            val gap = barSpacing.toPx()
            val r = CornerRadius(w * 0.5f, w * 0.5f)
            val paused = floatArrayOf(0.40f, 0.72f, 0.45f)
            for (i in 0 until 3) {
                val h = size.height * paused[i]
                drawRoundRect(
                    color = barColor,
                    topLeft = Offset(i * (w + gap), size.height - h),
                    size = Size(w, h),
                    cornerRadius = r,
                )
            }
        }
        return
    }
    val transition = rememberInfiniteTransition(label = "miniEqTransition")
    val bar1 = transition.animateFloat(
        initialValue = 0.35f, targetValue = 0.95f,
        animationSpec = infiniteRepeatable(tween(420, easing = LinearEasing), RepeatMode.Reverse), label = "bar1",
    )
    val bar2 = transition.animateFloat(
        initialValue = 0.85f, targetValue = 0.25f,
        animationSpec = infiniteRepeatable(tween(350, easing = LinearEasing), RepeatMode.Reverse), label = "bar2",
    )
    val bar3 = transition.animateFloat(
        initialValue = 0.40f, targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(480, easing = LinearEasing), RepeatMode.Reverse), label = "bar3",
    )
    Canvas(modifier = modifier.size(width = totalWidth, height = maxHeight)) {
        val w = barWidth.toPx()
        val gap = barSpacing.toPx()
        val r = CornerRadius(w * 0.5f, w * 0.5f)
        val f0 = bar1.value
        val f1 = bar2.value
        val f2 = bar3.value
        val h0 = size.height * f0
        val h1 = size.height * f1
        val h2 = size.height * f2
        drawRoundRect(barColor, Offset(0f, size.height - h0), Size(w, h0), r)
        drawRoundRect(barColor, Offset(w + gap, size.height - h1), Size(w, h1), r)
        drawRoundRect(barColor, Offset(2f * (w + gap), size.height - h2), Size(w, h2), r)
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Artwork, Dominant Color, Cards & Lockups (TvComponents.kt & TvKit.kt)
// ─────────────────────────────────────────────────────────────────────────────

private val dominantCardCache = LruCache<String, Color>(300)

private fun tintCardColor(raw: Color): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(raw.toArgb(), hsv)
    hsv[1] = (hsv[1] * 1.3f).coerceIn(0.30f, 0.80f)
    hsv[2] = 0.38f
    return Color(android.graphics.Color.HSVToColor(hsv))
}

private fun sampleDominantCardColor(bitmap: Bitmap, fallback: Color): Color {
    val src = if (bitmap.config == Bitmap.Config.HARDWARE) {
        bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return fallback
    } else {
        bitmap
    }
    val w = src.width
    val h = src.height
    if (w <= 0 || h <= 0) return fallback
    val pixels = IntArray(w * h)
    src.getPixels(pixels, 0, w, 0, 0, w, h)
    if (src !== bitmap) src.recycle()

    var rSum = 0.0
    var gSum = 0.0
    var bSum = 0.0
    var weightSum = 0.0
    for (px in pixels) {
        val a = (px ushr 24) and 0xFF
        if (a < 128) continue
        val r = (px ushr 16) and 0xFF
        val g = (px ushr 8) and 0xFF
        val b = px and 0xFF
        val maxC = maxOf(r, g, b)
        val minC = minOf(r, g, b)
        if (maxC < 24 || minC > 240) continue
        val chroma = (maxC - minC) / 255.0
        val wgt = 0.25 + chroma * 1.75
        rSum += r * wgt
        gSum += g * wgt
        bSum += b * wgt
        weightSum += wgt
    }
    if (weightSum <= 0.0) return fallback
    val rAvg = (rSum / weightSum).toInt().coerceIn(0, 255)
    val gAvg = (gSum / weightSum).toInt().coerceIn(0, 255)
    val bAvg = (bSum / weightSum).toInt().coerceIn(0, 255)
    return tintCardColor(Color(android.graphics.Color.rgb(rAvg, gAvg, bAvg)))
}

@Composable
internal fun rememberDominantCardColor(
    artworkUrl: String?,
    seed: String = "",
    defaultColor: Color = Color(0xFF2C2D31),
): Color {
    val cleanUrl = artworkUrl?.takeIf { it.isNotBlank() }
    val seedFallback = remember(seed, defaultColor) {
        if (seed.isNotBlank()) tintCardColor(tvSeedColors(seed).first) else defaultColor
    }
    if (cleanUrl == null) return seedFallback

    val context = LocalContext.current
    var color by remember(cleanUrl) {
        mutableStateOf(dominantCardCache.get(cleanUrl) ?: seedFallback)
    }
    LaunchedEffect(cleanUrl) {
        dominantCardCache.get(cleanUrl)?.let { cached ->
            color = cached
            return@LaunchedEffect
        }
        val appContext = context.applicationContext
        val computed = withContext(Dispatchers.Default) {
            val bmp = withContext(Dispatchers.IO) {
                runCatching {
                    Glide.with(appContext).asBitmap().load(cleanUrl).override(24, 24).submit().get()
                }.getOrNull()
            } ?: return@withContext null
            runCatching { sampleDominantCardColor(bmp, seedFallback) }.getOrNull()
        }
        if (computed != null) {
            dominantCardCache.put(cleanUrl, computed)
            color = computed
        }
    }
    return color
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
internal fun TvArtwork(
    url: String?,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(10.dp),
    glyph: ImageVector = Icons.Rounded.MusicNote,
    seed: String = "",
    px: Int = 384,
) {
    val blank = url.isNullOrBlank()
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (blank && seed.isNotEmpty()) tvSeedBrush(seed) else SolidColor(TvGlass.Placeholder)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = glyph,
            contentDescription = null,
            tint = Color.White.copy(alpha = if (blank && seed.isNotEmpty()) 0.34f else 0.22f),
            modifier = Modifier.fillMaxSize(0.34f),
        )
        if (!blank) {
            GlideImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                requestBuilderTransform = { it.override(px, px) },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** Compatibility alias used by TvNowPlaying & TvShow. */
@Composable
internal fun TvCover(
    url: String,
    modifier: Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(10.dp),
    seed: String = "",
    px: Int = 512,
) {
    TvArtwork(url = url, modifier = modifier, shape = shape, seed = seed, px = px)
}

/**
 * BitChord's Apple Music "Top Picks" card: artwork over a dominant-colour footer,
 * centred title & subtitle, and an optional caption above the card.
 */
@Composable
internal fun TvCard(
    title: String,
    subtitle: String?,
    artworkUrl: String?,
    modifier: Modifier = Modifier,
    cardWidth: Dp = 163.dp,
    categoryLabel: String? = null,
    aspectRatio: Float = 1.0f,
    isCircle: Boolean = false,
    isPlaying: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    if (isCircle) {
        TvLockup(
            title = title,
            subtitle = subtitle,
            artworkUrl = artworkUrl,
            onClick = onClick,
            onLongClick = onLongClick,
            width = cardWidth,
            circle = true,
            modifier = modifier,
        )
        return
    }
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val footer = animateColorAsState(
        targetValue = rememberDominantCardColor(artworkUrl, seed = title),
        animationSpec = tween(300),
        label = "cardFooter",
    )

    Column(modifier = modifier.width(cardWidth)) {
        if (!categoryLabel.isNullOrBlank()) {
            Text(
                text = categoryLabel,
                style = TvType.Caption,
                color = if (focused) TvGlass.TextPrimary else TvGlass.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .tvLift(interaction, RoundedCornerShape(11.dp), focusedScale = 1.07f, elevation = 18.dp)
                .tvClick(interaction, onLongClick = onLongClick, onClick = onClick)
                .drawBehind { drawRect(footer.value) },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(aspectRatio),
            ) {
                TvArtwork(url = artworkUrl, shape = RectangleShape, seed = title, modifier = Modifier.fillMaxSize())
                if (isPlaying) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                            .size(21.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.55f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        TvMiniEqualizer(isPlaying = true, barColor = Color.White, maxHeight = 9.dp)
                    }
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (subtitle.isNullOrBlank()) 42.dp else 51.dp)
                    .padding(horizontal = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = title,
                    style = TvType.CardTitle.copy(fontWeight = FontWeight.W600),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = TvType.Caption,
                        color = Color.White.copy(alpha = 0.74f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/**
 * BitChord's tvOS lockup: artwork lifts on focus while its caption below brightens
 * and steps down out of the way of the grown artwork.
 */
@Composable
internal fun TvLockup(
    title: String,
    subtitle: String?,
    artworkUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 131.dp,
    circle: Boolean = false,
    aspectRatio: Float = 1f,
    onLongClick: (() -> Unit)? = null,
    overlay: (@Composable BoxScope.() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = if (circle) CircleShape else RoundedCornerShape(10.dp)
    val captionDrop = animateDpAsState(if (focused) 7.dp else 0.dp, LiftDpSpring, label = "captionDrop")

    Column(
        modifier = modifier
            .then(if (width != Dp.Unspecified) Modifier.width(width) else Modifier.fillMaxWidth())
            .tvTrackFocus(interaction)
            .tvClick(interaction, onLongClick = onLongClick, onClick = onClick),
        horizontalAlignment = if (circle) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspectRatio)
                .tvLiftVisual(interaction, shape),
        ) {
            TvArtwork(
                url = artworkUrl,
                shape = shape,
                seed = title,
                modifier = Modifier.fillMaxSize(),
            )
            overlay?.invoke(this)
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { translationY = captionDrop.value.toPx() }
                .padding(top = 8.dp),
            horizontalAlignment = if (circle) Alignment.CenterHorizontally else Alignment.Start,
        ) {
            Text(
                text = title,
                style = TvType.CardTitle,
                color = if (focused) TvGlass.TextPrimary else TvGlass.TextPrimary.copy(alpha = 0.86f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = if (circle) TextAlign.Center else TextAlign.Start,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = TvType.Caption,
                    color = TvGlass.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = if (circle) TextAlign.Center else TextAlign.Start,
                )
            }
        }
    }
}

@Composable
internal fun TvShelfTitle(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = TvDimensions.SafeMarginHorizontal),
        verticalAlignment = Alignment.Bottom,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = TvType.Headline,
                color = TvGlass.TextPrimary.copy(alpha = 0.88f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = TvType.Caption,
                    color = TvGlass.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing?.invoke(this)
    }
}

@Composable
internal fun <T> TvShelf(
    title: String,
    items: List<T>,
    key: (T) -> Any,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    spacing: Dp = TvDimensions.CardSpacing,
    contentType: (T) -> Any? = { null },
    trailing: (@Composable RowScope.() -> Unit)? = null,
    itemContent: @Composable (T) -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        TvShelfTitle(title = title, subtitle = subtitle, trailing = trailing)
        TvRow(
            items = items,
            key = key,
            spacing = spacing,
            contentType = contentType,
        ) { _, item ->
            itemContent(item)
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Tabs, Segmented Controls, List Rows & Song Rows (TvKit.kt)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
internal fun TvTabPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    leading: (@Composable () -> Unit)? = null,
) {
    val focused by interactionSource.collectIsFocusedAsState()
    Row(
        modifier = modifier
            .height(29.dp)
            .tvLift(interactionSource, CircleShape, focusedScale = 1f, elevation = 0.dp)
            .tvPlatter(interactionSource, resting = if (selected) TvGlass.FillSelected else Color.Transparent)
            .tvClick(interactionSource, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        leading?.invoke()
        Text(
            text = label,
            style = TvType.Tab,
            color = when {
                focused -> TvGlass.OnPlatter
                selected -> TvGlass.TextPrimary
                else -> TvGlass.TextPrimary.copy(alpha = 0.66f)
            },
            maxLines = 1,
        )
    }
}

@Composable
internal fun TvTabIcon(
    icon: ImageVector,
    contentDescription: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    val focused by interactionSource.collectIsFocusedAsState()
    Box(
        modifier = modifier
            .size(29.dp)
            .tvLift(interactionSource, CircleShape, focusedScale = 1f, elevation = 0.dp)
            .tvPlatter(interactionSource, resting = if (selected) TvGlass.FillSelected else Color.Transparent)
            .tvClick(interactionSource, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = when {
                focused -> TvGlass.OnPlatter
                selected -> TvGlass.TextPrimary
                else -> TvGlass.TextPrimary.copy(alpha = 0.66f)
            },
            modifier = Modifier.size(15.dp),
        )
    }
}

@Composable
internal fun TvSegmented(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceTransparency = LocalTvReduceTransparency.current
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(if (reduceTransparency) TvGlass.BarSolid else TvGlass.Bar)
            .horizontalScroll(rememberScrollState())
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, label ->
            TvTabPill(
                label = label,
                selected = index == selectedIndex,
                onClick = { onSelect(index) },
            )
        }
    }
}

@Composable
internal fun TvListRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    subtitle: String? = null,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    destructive: Boolean = false,
    enabled: Boolean = true,
    resting: Color = Color.White.copy(alpha = 0.06f),
    onFocused: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    if (onFocused != null) {
        LaunchedEffect(focused) { if (focused) onFocused() }
    }
    val titleColor = when {
        !enabled -> TvGlass.TextTertiary
        focused && destructive -> TvGlass.Destructive
        focused -> TvGlass.OnPlatter
        destructive -> TvGlass.Destructive
        else -> TvGlass.TextPrimary
    }
    val secondaryColor = if (focused) TvGlass.OnPlatterSecondary else TvGlass.TextSecondary

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .tvLift(interaction, RoundedCornerShape(11.dp), focusedScale = 1.03f, elevation = 11.dp)
            .tvPlatter(interaction, resting = resting)
            .tvClick(interaction, enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = if (focused && !destructive) TvGlass.OnPlatter else titleColor,
                modifier = Modifier.size(18.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = TvType.Body,
                color = titleColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = TvType.Caption,
                    color = secondaryColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!value.isNullOrBlank()) {
            Text(
                text = value,
                style = TvType.Callout,
                color = secondaryColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 180.dp),
            )
        }
        if (trailingIcon != null) {
            Icon(
                imageVector = trailingIcon,
                contentDescription = null,
                tint = secondaryColor,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
internal fun TvListHeader(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title,
        style = TvType.Caption.copy(fontSize = 12.sp),
        color = TvGlass.TextSecondary,
        modifier = modifier.padding(start = 16.dp, top = 14.dp, bottom = 6.dp),
    )
}

@Composable
internal fun TvSongRow(
    song: SongsModel,
    number: Int? = null,
    isCurrent: Boolean = false,
    isPlaying: Boolean = false,
    showArtwork: Boolean = number == null,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val isHidden = com.music.spotui.data.preferences.HiddenSongs.isHidden(song)
    val primary = if (focused) TvGlass.OnPlatter else TvGlass.TextPrimary
    val secondary = if (focused) TvGlass.OnPlatterSecondary else TvGlass.TextSecondary

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(if (showArtwork) 48.dp else 42.dp)
            .graphicsLayer { alpha = if (isHidden && !focused) 0.42f else 1f }
            .tvLift(interaction, RoundedCornerShape(10.dp), focusedScale = 1.025f, elevation = 10.dp)
            .tvPlatter(interaction, resting = Color.Transparent)
            .tvClick(interaction, onLongClick = onLongClick, onClick = onClick)
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        if (showArtwork) {
            Box(modifier = Modifier.size(34.dp)) {
                TvArtwork(
                    url = song.coverUri,
                    shape = RoundedCornerShape(5.dp),
                    seed = song.title,
                    px = 160,
                    modifier = Modifier.fillMaxSize(),
                )
                if (isCurrent) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(5.dp))
                            .background(Color.Black.copy(alpha = 0.50f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        TvMiniEqualizer(isPlaying = isPlaying, barColor = Color.White, maxHeight = 9.dp)
                    }
                }
            }
        } else {
            Box(modifier = Modifier.width(21.dp), contentAlignment = Alignment.CenterStart) {
                if (isCurrent) {
                    TvMiniEqualizer(
                        isPlaying = isPlaying,
                        barColor = if (focused) TvGlass.OnPlatter else TvGlass.AppleRed,
                    )
                } else if (number != null) {
                    Text(text = number.toString(), style = TvType.Callout, color = secondary)
                }
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.title,
                style = TvType.Body.copy(fontSize = 13.sp),
                color = if (isCurrent && !focused) TvGlass.AppleRed else primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (song.singer.isNotBlank()) {
                Text(
                    text = song.singer,
                    style = TvType.Caption,
                    color = secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (isHidden) {
            Icon(
                imageVector = Icons.Rounded.Block,
                contentDescription = null,
                tint = secondary,
                modifier = Modifier.size(15.dp),
            )
        }
        if (song.durationMs > 0) {
            Text(text = formatMs(song.durationMs.toLong()), style = TvType.Caption, color = secondary)
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Status, Placeholders, Buttons, States & Text Field (TvComponents.kt & TvKit.kt)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
internal fun TvActivityIndicator(
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    color: Color = Color.White,
) {
    val transition = rememberInfiniteTransition(label = "tvSpinner")
    val step = transition.animateFloat(
        initialValue = 0f,
        targetValue = 8f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 840, easing = LinearEasing)),
        label = "tvSpinnerStep",
    )
    Canvas(modifier = modifier.size(size)) {
        val head = floor(step.value).toInt() % 8
        val radius = this.size.minDimension / 2f
        val stroke = radius * 0.2f
        for (i in 0 until 8) {
            val distance = (head - i + 8) % 8
            rotate(degrees = i * 45f) {
                drawLine(
                    color = color.copy(alpha = 1f - distance * 0.1f),
                    start = Offset(center.x, center.y - radius * 0.46f),
                    end = Offset(center.x, center.y - radius * 0.94f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

@Composable
internal fun TvShelfPlaceholder(
    modifier: Modifier = Modifier,
    count: Int = 6,
    width: Dp = 128.dp,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .padding(horizontal = TvDimensions.SafeMarginHorizontal)
                .size(width = 144.dp, height = 14.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(Color.White.copy(alpha = 0.06f)),
        )
        Spacer(modifier = Modifier.height(14.dp))
        Row(
            modifier = Modifier.padding(horizontal = TvDimensions.SafeMarginHorizontal),
            horizontalArrangement = Arrangement.spacedBy(TvDimensions.CardSpacing),
        ) {
            repeat(count) {
                Box(
                    modifier = Modifier
                        .width(width)
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White.copy(alpha = 0.06f)),
                )
            }
        }
    }
}

@Composable
internal fun TvShelvesLoading(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(top = TvDimensions.ContentTop + 6.dp),
        verticalArrangement = Arrangement.spacedBy(TvDimensions.ShelfSpacing),
    ) {
        TvShelfPlaceholder(width = 160.dp, count = 5)
        TvShelfPlaceholder()
    }
}

@Composable
internal fun TvButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    isPrimary: Boolean = false,
    enabled: Boolean = true,
    destructive: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val content = when {
        !enabled -> TvGlass.TextTertiary
        destructive -> TvGlass.Destructive
        focused -> TvGlass.OnPlatter
        else -> TvGlass.TextPrimary
    }
    Row(
        modifier = modifier
            .heightIn(min = 37.dp)
            .tvLift(interaction, RoundedCornerShape(10.dp), focusedScale = 1.06f, elevation = 11.dp)
            .tvPlatter(
                interaction,
                resting = when {
                    !enabled -> Color.White.copy(alpha = 0.05f)
                    isPrimary -> TvGlass.FillStrong
                    else -> TvGlass.Fill
                },
            )
            .tvClick(interaction, enabled = enabled, onClick = onClick)
            .padding(horizontal = 21.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(imageVector = icon, contentDescription = null, tint = content, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(7.dp))
        }
        Text(text = text, style = TvType.Body.copy(fontWeight = FontWeight.W600), color = content, maxLines = 1)
    }
}

@Composable
internal fun TvErrorState(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(26.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(text = "Couldn't Load", style = TvType.Title.copy(fontSize = 19.sp), color = TvGlass.TextPrimary)
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = message,
            style = TvType.Callout,
            color = TvGlass.TextSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 416.dp),
        )
        Spacer(modifier = Modifier.height(19.dp))
        TvButton(text = stringResource(R.string.retry_button), onClick = onRetry, modifier = Modifier.tvInitialFocus())
    }
}

@Composable
internal fun TvEmptyState(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(26.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = title,
            style = TvType.Title.copy(fontSize = 19.sp),
            color = TvGlass.TextPrimary,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = message,
            style = TvType.Callout,
            color = TvGlass.TextSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 416.dp),
        )
        if (action != null) {
            Spacer(modifier = Modifier.height(19.dp))
            action()
        }
    }
}

@Composable
internal fun TvTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    imeAction: ImeAction = ImeAction.Done,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.Sentences,
    onImeAction: () -> Unit = {},
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val textColor = if (focused) TvGlass.OnPlatter else TvGlass.TextPrimary
    val focusManager = LocalFocusManager.current
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        interactionSource = interaction,
        textStyle = TvType.Body.copy(fontSize = 14.sp, color = textColor),
        cursorBrush = SolidColor(textColor),
        keyboardOptions = KeyboardOptions(
            capitalization = capitalization,
            autoCorrectEnabled = false,
            imeAction = imeAction,
        ),
        keyboardActions = KeyboardActions(onAny = { onImeAction() }),
        modifier = modifier
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        focusManager.moveFocus(FocusDirection.Up); true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        focusManager.moveFocus(FocusDirection.Down); true
                    }
                    else -> false
                }
            }
            .fillMaxWidth()
            .height(43.dp)
            .tvLift(interaction, RoundedCornerShape(10.dp), focusedScale = 1.03f, elevation = 11.dp)
            .tvPlatter(interaction, resting = TvGlass.Fill),
        decorationBox = { inner ->
            Row(
                modifier = Modifier.padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (leadingIcon != null) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        tint = if (focused) TvGlass.OnPlatterSecondary else TvGlass.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(
                            text = placeholder,
                            style = TvType.Body.copy(fontSize = 14.sp),
                            color = if (focused) TvGlass.OnPlatterSecondary else TvGlass.TextTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                }
            }
        },
    )
}

/**
 * In-window tvOS alert matching BitChord's TvDialog visuals (`Color(0xF2111113)` dim,
 * centered floating column, Back to dismiss) without creating a touch-mode Dialog window.
 */
@Composable
internal fun TvOverlayDialog(
    onDismissRequest: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    message: String? = null,
    width: Dp = 448.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = onDismissRequest)
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val progress by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(220),
        label = "tvDialogIn",
    )
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(20f)
            .graphicsLayer { alpha = progress }
            .background(Color(0xF2111113))
            .focusProperties {
                up = FocusRequester.Cancel
                down = FocusRequester.Cancel
                left = FocusRequester.Cancel
                right = FocusRequester.Cancel
            }
            .focusGroup()
            .pointerInput(Unit) { detectTapGestures { onDismissRequest() } },
        contentAlignment = Alignment.Center,
    ) {
        val clampedWidth = width.coerceAtMost((maxWidth - 36.dp).coerceAtLeast(240.dp))
        val clampedMaxHeight = (maxHeight - 24.dp).coerceAtLeast(180.dp)
        Column(
            modifier = modifier
                .width(clampedWidth)
                .heightIn(max = clampedMaxHeight)
                .graphicsLayer {
                    val s = 0.96f + 0.04f * progress
                    scaleX = s
                    scaleY = s
                }
                .pointerInput(Unit) { detectTapGestures { } }
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = title,
                style = TvType.Title,
                color = TvGlass.TextPrimary,
                textAlign = TextAlign.Center,
            )
            if (!message.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = message,
                    style = TvType.Callout,
                    color = TvGlass.TextSecondary,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(modifier = Modifier.height(18.dp))
            content()
        }
    }
}

@Composable
internal fun TvDialogButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
    enabled: Boolean = true,
    initialFocus: Boolean = false,
) {
    TvButton(
        text = text,
        onClick = onClick,
        destructive = destructive,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .tvInitialFocus(initialFocus),
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// App Mark & Floating tvOS Top Bar (BitChord TvApp.kt)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
internal fun TvAppMark(modifier: Modifier = Modifier, size: Dp = 96.dp) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.225f))
            .background(
                Brush.linearGradient(listOf(Color(0xFFFF5468), Color(0xFFE3173A))),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.msp_ic_notification),
            contentDescription = stringResource(R.string.brand_name),
            tint = Color.White,
            modifier = Modifier.size(size * 0.56f),
        )
    }
}

@Composable
private fun TvAvatarButton(
    imageUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(32.dp)
            .tvLift(interaction, CircleShape, focusedScale = 1.15f, elevation = 8.dp)
            .tvClick(interaction, onClick = onClick)
            .background(TvGlass.Fill),
        contentAlignment = Alignment.Center,
    ) {
        if (imageUrl.isNullOrBlank()) {
            Icon(
                imageVector = Icons.Rounded.Person,
                contentDescription = "Account",
                tint = TvGlass.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
        } else {
            TvArtwork(url = imageUrl, shape = CircleShape, px = 160, modifier = Modifier.fillMaxSize())
        }
    }
}

/**
 * BitChord's Apple Music tvOS floating tab bar: mark at start, translucent capsule
 * centred at top holding Home, Explore, Library, Extensions, Now Playing, Search & Settings,
 * and account avatar at end.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun TvTopBar(
    selected: TvTab,
    labels: Map<TvTab, String>,
    onSelect: (TvTab) -> Unit,
    modifier: Modifier = Modifier,
    onHoverSelect: ((TvTab) -> Unit)? = null,
    tabFocus: FocusRequester? = null,
    tabRequesters: Map<TvTab, FocusRequester> = emptyMap(),
    contentFocus: FocusRequester? = null,
    avatarUrl: String? = null,
    autoSwitchTabs: Boolean = false,
    nowPlayingTitle: String? = null,
    nowPlayingCoverUrl: String? = null,
    nowPlayingIsPlaying: Boolean = false,
    onOpenAccount: (() -> Unit)? = null,
) {
    val reduceTransparency = LocalTvReduceTransparency.current
    val downToContent = if (contentFocus != null) {
        Modifier.focusProperties { down = contentFocus }
    } else {
        Modifier
    }
    val activeRequester = tabRequesters[selected] ?: tabFocus

    fun Modifier.attachTabRequester(tab: TvTab): Modifier {
        val dedicated = tabRequesters[tab]
        return this
            .then(if (dedicated != null) Modifier.focusRequester(dedicated) else Modifier)
            .then(if (tabFocus != null && selected == tab) Modifier.focusRequester(tabFocus) else Modifier)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                top = 18.dp,
                start = TvDimensions.SafeMarginHorizontal,
                end = TvDimensions.SafeMarginHorizontal,
            ),
    ) {
        val showSideChrome = maxWidth >= 820.dp
        val maxBarWidth = if (showSideChrome) {
            (maxWidth - 96.dp).coerceAtLeast(320.dp)
        } else {
            maxWidth
        }

        if (showSideChrome) {
            Icon(
                painter = painterResource(R.drawable.msp_ic_notification),
                contentDescription = stringResource(R.string.brand_name),
                tint = TvGlass.TextPrimary,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .size(24.dp),
            )

            TvAvatarButton(
                imageUrl = avatarUrl,
                onClick = { (onOpenAccount ?: { onSelect(TvTab.Settings) }).invoke() },
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .focusProperties { right = FocusRequester.Cancel }
                    .then(downToContent),
            )
        }

        Row(
            modifier = Modifier
                .align(Alignment.Center)
                .widthIn(max = maxBarWidth)
                .clip(CircleShape)
                .background(if (reduceTransparency) TvGlass.BarSolid else TvGlass.Bar)
                .then(
                    if (activeRequester != null) {
                        Modifier.focusRestorer { activeRequester }
                    } else {
                        Modifier
                    },
                )
                .focusGroup()
                .horizontalScroll(rememberScrollState())
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(TvTab.Home, TvTab.Explore, TvTab.Library, TvTab.Extensions).forEach { tab ->
                val interaction = remember { MutableInteractionSource() }
                val focused by interaction.collectIsFocusedAsState()
                if (autoSwitchTabs && tab != TvTab.Extensions) {
                    LaunchedEffect(focused) {
                        if (focused && selected != tab) {
                            delay(140)
                            (onHoverSelect ?: onSelect)(tab)
                        }
                    }
                }
                TvTabPill(
                    label = labels[tab] ?: tab.name,
                    selected = selected == tab,
                    interactionSource = interaction,
                    onClick = { onSelect(tab) },
                    modifier = downToContent
                        .then(if (tab == TvTab.Home) Modifier.focusProperties { left = FocusRequester.Cancel } else Modifier)
                        .attachTabRequester(tab),
                )
            }

            val npInteraction = remember { MutableInteractionSource() }
            val npFocused by npInteraction.collectIsFocusedAsState()
            val hasNowPlaying = !nowPlayingTitle.isNullOrBlank() || !nowPlayingCoverUrl.isNullOrBlank()
            TvTabPill(
                label = labels[TvTab.NowPlaying] ?: "Now Playing",
                selected = selected == TvTab.NowPlaying,
                interactionSource = npInteraction,
                onClick = { onSelect(TvTab.NowPlaying) },
                leading = if (hasNowPlaying) {
                    {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            if (!nowPlayingCoverUrl.isNullOrBlank()) {
                                TvArtwork(
                                    url = nowPlayingCoverUrl,
                                    shape = RoundedCornerShape(4.dp),
                                    seed = nowPlayingTitle.orEmpty(),
                                    px = 96,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            TvMiniEqualizer(
                                isPlaying = nowPlayingIsPlaying,
                                barColor = if (npFocused) TvGlass.OnPlatter else TvGlass.AppleRed,
                                maxHeight = 9.dp,
                            )
                        }
                    }
                } else {
                    null
                },
                modifier = downToContent.attachTabRequester(TvTab.NowPlaying),
            )

            TvTabIcon(
                icon = Icons.Rounded.Search,
                contentDescription = labels[TvTab.Search] ?: "Search",
                selected = selected == TvTab.Search,
                onClick = { onSelect(TvTab.Search) },
                modifier = downToContent.attachTabRequester(TvTab.Search),
            )

            TvTabIcon(
                icon = Icons.Rounded.Settings,
                contentDescription = labels[TvTab.Settings] ?: "Settings",
                selected = selected == TvTab.Settings,
                onClick = { onSelect(TvTab.Settings) },
                modifier = downToContent
                    .then(if (!showSideChrome) Modifier.focusProperties { right = FocusRequester.Cancel } else Modifier)
                    .attachTabRequester(TvTab.Settings),
            )
        }
    }
}

private val HeroShape = RoundedCornerShape(14.dp)
private val HeroCoverShape = RoundedCornerShape(10.dp)
private val HeroHorizontalVeil = Brush.horizontalGradient(
    0f to Color.Black.copy(alpha = 0.85f),
    0.55f to Color.Black.copy(alpha = 0.3f),
    1f to Color.Transparent,
)
private val HeroVerticalVeil = Brush.verticalGradient(
    listOf(Color.Transparent, Color.Black.copy(alpha = 0.5f)),
)

internal data class TvHeroItem(
    val title: String,
    val subtitle: String,
    val kind: String,
    val imageUrl: String,
)

/**
 * Featured TV carousel banner: left/right remote keys cycle slides, auto-advances while unfocused,
 * and safely retains the outgoing slide's [TvHeroItem] if a feed refresh shortens [items].
 */
@Composable
internal fun TvHero(
    items: List<TvHeroItem>,
    modifier: Modifier = Modifier,
    onOpen: (Int) -> Unit,
) {
    if (items.isEmpty()) return
    var index by remember { mutableIntStateOf(0) }
    val clampedIndex = index.coerceIn(0, items.lastIndex)
    LaunchedEffect(items.size) {
        if (index >= items.size) index = items.lastIndex.coerceAtLeast(0)
    }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(focused, clampedIndex, items.size) {
        if (!focused && items.size > 1) {
            kotlinx.coroutines.delay(8_000)
            index = (clampedIndex + 1) % items.size
        }
    }
    val borderState = animateFloatAsState(if (focused) 1f else 0f, tween(150), label = "heroBorder")
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(300.dp)
            .drawWithContent {
                drawContent()
                val a = borderState.value
                if (a > 0f) {
                    val stroke = TvFocusBorder.toPx()
                    val half = stroke / 2f
                    val r = (14.dp.toPx() - half).coerceAtLeast(0f)
                    drawRoundRect(
                        color = TvOnSurface.copy(alpha = a),
                        topLeft = Offset(half, half),
                        size = Size(size.width - stroke, size.height - stroke),
                        cornerRadius = CornerRadius(r),
                        style = Stroke(width = stroke),
                    )
                }
            }
            .clip(HeroShape)
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { e ->
                if (e.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onKeyEvent false
                when (e.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> if (items.size > 1) {
                        index = (clampedIndex - 1 + items.size) % items.size
                        true
                    } else false
                    KeyEvent.KEYCODE_DPAD_RIGHT -> if (items.size > 1) {
                        index = (clampedIndex + 1) % items.size
                        true
                    } else false
                    else -> false
                }
            }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                onOpen(index.coerceIn(0, items.lastIndex))
            },
    ) {
        Crossfade(items[clampedIndex], animationSpec = tween(1000), label = "hero") { item ->
            TvHeroSlide(item)
        }
        if (items.size > 1) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(24.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.White.copy(alpha = 0.1f))
                    .padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items.indices.forEach { i ->
                    val on = i == clampedIndex
                    Box(
                        Modifier
                            .width(if (on) 18.dp else 6.dp)
                            .height(6.dp)
                            .clip(CircleShape)
                            .background(if (on) Color.White else Color.White.copy(alpha = 0.35f)),
                    )
                }
            }
        }
    }
}

@OptIn(com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi::class)
@Composable
private fun TvHeroSlide(item: TvHeroItem) {
    val tint = rememberTvTint(item.imageUrl, item.title)
    Box(Modifier.fillMaxSize().background(lerp(tint, Color.Black, 0.45f))) {
        if (item.imageUrl.isNotBlank()) {
            com.bumptech.glide.integration.compose.GlideImage(
                model = item.imageUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().alpha(0.6f),
                requestBuilderTransform = { it.override(128, 128) },
            )
        } else {
            val (a, b) = tvSeedColors(item.title)
            Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(b, a))))
        }
        Box(Modifier.fillMaxSize().background(HeroHorizontalVeil))
        Box(Modifier.fillMaxSize().background(HeroVerticalVeil))
        TvCover(
            url = item.imageUrl,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 56.dp)
                .size(212.dp)
                .shadow(24.dp, HeroCoverShape),
            shape = HeroCoverShape,
            seed = item.title,
        )
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth(0.58f)
                .padding(start = 36.dp, bottom = 32.dp, end = 16.dp),
        ) {
            if (item.kind.isNotBlank()) {
                Text(
                    text = item.kind.uppercase(),
                    style = TvType.Caption.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp),
                    color = TvAccent,
                )
            }
            Text(
                text = item.title,
                style = TvType.LargeTitle,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp),
            )
            if (item.subtitle.isNotBlank()) {
                Text(
                    text = item.subtitle,
                    style = TvType.Callout,
                    color = Color.White.copy(alpha = 0.78f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}
