package com.cinexdr

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext


fun ImageRequest.Builder.poster(t: Title, url: String? = t.poster) = apply {
    data(url)
    t.posterHeaders?.takeIf { it.isNotEmpty() }?.let { h ->
        httpHeaders(NetworkHeaders.Builder().apply { h.forEach { (k, v) -> set(k, v) } }.build())
    }
}

/**
 * The room's light: the title's poster, shrunk to a blur and shaded into the ink, baked once into one tiny opaque picture.
 * Drawing it is a single stretched quad: no blur, no gradient and no layer per frame.
 */
/** What lights the room: the title (for its request headers), the picture, and whether the picture itself shows. */
@Immutable data class Light(val title: Title, val art: String, val wide: Boolean, /** Over the whole screen, dark enough to read on. */ val full: Boolean = false, /** Where [art] isn't there. */ val or: String? = null)

/** [light] is read outside composition: a new one swaps the picture and rebuilds nothing. */
@Composable
fun rememberAmbient(light: () -> Light?): State<ImageBitmap?> {
    val context = LocalPlatformContext.current
    val out = remember { mutableStateOf<ImageBitmap?>(null) }
    val latest by rememberUpdatedState(light)
    // A computer's window is large and near.
    val sharp = LocalStore.current.platform.hasWindow
    // A remote passes over many on its way; a hand or a mouse means the one it turned to.
    val wait = if (LocalStore.current.platform.isTv) 240L else 140L
    LaunchedEffect(Unit) {
        snapshotFlow { latest() }.collectLatest { l ->
            if (l == null) return@collectLatest
            delay(if (out.value == null) 0 else if (l.full) wait else 420) // the person is still moving
            // The plain light is a blur of five by four: a small picture is enough of it.
            val px = if (l.full) (if (sharp) 1600 else 960) else if (l.wide) (if (sharp) 1000 else 440) else 96
            suspend fun get(art: String) = (SingletonImageLoader.get(context).execute(
                // A poster's own request headers are for its site alone.
                ImageRequest.Builder(context).apply { if (art == l.or || l.or == null) poster(l.title, art) else data(art) }.size(px, px).scale(coil3.size.Scale.FILL).software().memoryCacheKey("ambient$px:$art").build(),
            ) as? SuccessResult)?.image
            val image = get(l.art) ?: l.or?.let { get(it) } ?: return@collectLatest
            out.value = withContext(Dispatchers.Default) { image.asSoftwareBitmap().let { if (l.full) cover(it, px) else bake(it, l.wide, sharp) }.uploaded() }
        }
    }
    return out
}

@Composable
fun rememberAmbient(title: Title?, wide: Boolean, art: String? = title?.poster): State<ImageBitmap?> =
    rememberAmbient { if (title != null && art != null) Light(title, art, wide) else null }

/** The art from edge to edge, shaded where the words are. Of a poster, the part a little below its top, where faces are. */
private fun cover(src: ImageBitmap, W: Int): ImageBitmap {
    val H = W * 9 / 16
    val out = ImageBitmap(W, H); val c = Canvas(out); val size = Size(W.toFloat(), H.toFloat()); val all = Rect(0f, 0f, size.width, size.height)
    val k = maxOf(W.toFloat() / src.width, H.toFloat() / src.height)
    val sw = (W / k).toInt().coerceIn(1, src.width); val sh = (H / k).toInt().coerceIn(1, src.height)
    c.drawRect(all, Paint().apply { color = Ink.base })
    c.drawImageRect(src, IntOffset((src.width - sw) / 2, ((src.height - sh) * .24f).toInt()), IntSize(sw, sh), IntOffset.Zero, IntSize(W, H), Paint().apply { filterQuality = FilterQuality.High; isAntiAlias = true })
    fun fill(b: Brush) = c.drawRect(all, Paint().apply { shader = (b as ShaderBrush).createShader(size) })
    c.drawRect(all, Paint().apply { color = Ink.base.copy(alpha = .38f) })
    fill(Brush.radialGradient(0f to Ink.base.copy(alpha = .42f), .6f to Ink.base.copy(alpha = .2f), 1f to Color.Transparent, center = androidx.compose.ui.geometry.Offset(W / 2f, H * .5f), radius = W * .42f))
    fill(Brush.verticalGradient(0f to Color.Transparent, .55f to Color.Transparent, 1f to Ink.base.copy(alpha = .5f), startY = 0f, endY = size.height))
    return out
}

private fun bake(src: ImageBitmap, wide: Boolean, sharp: Boolean): ImageBitmap {
    val W = if (!wide) 128 else if (sharp) 1440 else 640; val H = W * 9 / 16
    val smooth = Paint().apply { filterQuality = FilterQuality.Medium; isAntiAlias = true }
    // Down in steps: straight to 5x4 would sample single pixels.
    fun shrink(from: ImageBitmap, w: Int, h: Int) = ImageBitmap(w, h).also {
        Canvas(it).drawImageRect(from, IntOffset.Zero, IntSize(from.width, from.height), IntOffset.Zero, IntSize(w, h), smooth)
    }
    val tiny = listOf(96 to 96, 24 to 24, 5 to 4).fold(src) { b, (w, h) -> shrink(b, w, h) }
    val out = ImageBitmap(W, H)
    val c = Canvas(out)
    val size = Size(W.toFloat(), H.toFloat())
    fun fill(area: Rect, b: Brush) = c.drawRect(area, Paint().apply { shader = (b as ShaderBrush).createShader(size) })
    val all = Rect(0f, 0f, size.width, size.height)
    c.drawRect(all, Paint().apply { color = Ink.base })
    c.drawImageRect(tiny, IntOffset.Zero, IntSize(5, 4), IntOffset(-W / 8, -H / 3), IntSize(W * 5 / 4, H * 4 / 3), Paint().apply { filterQuality = FilterQuality.High; alpha = .5f })
    if (wide) {
        // The art itself on the right, its top third first (faces), melting into the light.
        val rtl = Lang.rtl; val from = W * 42 / 100; val left = if (rtl) 0 else from; val w = W - from; val h = H * 74 / 100
        val k = maxOf(w.toFloat() / src.width, h.toFloat() / src.height)
        val sw = (w / k).toInt().coerceAtMost(src.width); val sh = (h / k).toInt().coerceAtMost(src.height)
        val area = Rect(left.toFloat(), 0f, (left + w).toFloat(), h.toFloat())
        c.saveLayer(area, Paint())
        c.drawImageRect(src, IntOffset((src.width - sw) / 2, ((src.height - sh) * .22f).toInt()), IntSize(sw, sh), IntOffset(left, 0), IntSize(w, h), smooth)
        fun melt(b: Brush) = c.drawRect(area, Paint().apply { shader = (b as ShaderBrush).createShader(size); blendMode = BlendMode.DstIn })
        melt(Brush.horizontalGradient(0f to Color.Transparent, .35f to Color.Black.copy(alpha = .35f), .8f to Color.Black.copy(alpha = .9f), startX = if (rtl) w.toFloat() else left.toFloat(), endX = if (rtl) 0f else W.toFloat()))
        melt(Brush.verticalGradient(0f to Color.Black, .45f to Color.Black, 1f to Color.Transparent, startY = 0f, endY = h.toFloat()))
        c.restore()
    }
    fill(all, Brush.verticalGradient(0f to Color.Transparent, .5f to Ink.base.copy(alpha = .5f), .82f to Ink.base, startY = 0f, endY = size.height))
    fill(all, Brush.horizontalGradient(0f to Ink.base.copy(alpha = .8f), .4f to Ink.base.copy(alpha = .4f), .75f to Color.Transparent, startX = if (Lang.rtl) size.width else 0f, endX = if (Lang.rtl) 0f else size.width))
    return out
}

@Composable
fun Modifier.ambient(picture: State<ImageBitmap?>): Modifier {
    val still = LocalStore.current.light
    val time = if (LocalStore.current.platform.isTv) 420 else 620
    val shown = remember { mutableStateOf<ImageBitmap?>(null) }
    val before = remember { mutableStateOf<ImageBitmap?>(null) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(picture) {
        snapshotFlow { picture.value }.collect { next ->
            if (next == null) return@collect
            before.value = shown.value; shown.value = next
            if (still) before.value = null else { fade.snapTo(0f); fade.animateTo(1f, tween(time)); before.value = null }
        }
    }
    return drawBehind {
        val size = IntSize(this.size.width.toInt(), this.size.height.toInt())
        val a = fade.value
        val old = before.value; val new = shown.value
        if (old == null && (new == null || a < 1f)) { if (Ink.glass) glassLight() else drawRect(Ink.base) }
        old?.let { drawImage(it, dstSize = size, filterQuality = FilterQuality.Low) }
        // A picture settles as it comes; a plain light only comes.
        new?.let {
            val k = if (old != null && it.width >= 640) (1f - a) * (1f - a) * .035f else 0f
            val w = (size.width * (1f + k)).toInt(); val h = (size.height * (1f + k)).toInt()
            drawImage(it, dstOffset = IntOffset((size.width - w) / 2, (size.height - h) / 2), dstSize = IntSize(w, h), alpha = a, filterQuality = FilterQuality.Low)
        }
    }
}
