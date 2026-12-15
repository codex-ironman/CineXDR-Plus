package com.cinexdr

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Now Playing's hologram, as CineXDR (Mkvplex X) has it: light around (or behind) the cover that moves with the music.
 * Its styles, in the order a touch goes through them.
 */
enum class HoloStyle(val key: String, val label: String) {
    HALO("halo", "Halo"),
    ORB("orb", "Orb"),
    GRID("grid", "Grid"),
    HELIX("helix", "Helix"),
    PILLARS("pillars", "Pillars"),
    SPECTRUM("spectrum", "Spectrum"),
    WAVE("wave", "Wave"),
    STARDUST("stardust", "Stardust"),
    ;

    /** Drawn around a round cover that beats with the bass. */
    val disc: Boolean get() = this == HALO || this == WAVE || this == STARDUST

    companion object {
        fun of(key: String) = entries.firstOrNull { it.key == key } ?: WAVE
    }
}

private val DefaultCyan = Color(0xFF59F6FF)
private val DefaultPink = Color(0xFFFF4FD8)

// The hologram's two colours: they glide to two taken from the cover.
private var HoloCyan = DefaultCyan
private var HoloPink = DefaultPink
private var targetA = DefaultCyan
private var targetB = DefaultPink

private fun hsv(h: Float, s: Float, v: Float): Color {
    val c = v * s; val hh = (h % 360f) / 60f; val x = c * (1 - kotlin.math.abs(hh % 2 - 1)); val m = v - c
    val (r, g, b) = when (hh.toInt()) { 0 -> Triple(c, x, 0f); 1 -> Triple(x, c, 0f); 2 -> Triple(0f, c, x); 3 -> Triple(0f, x, c); 4 -> Triple(x, 0f, c); else -> Triple(c, 0f, x) }
    return Color(r + m, g + m, b + m)
}

/** Two vivid colours of a cover: its strongest hue, and one that stands apart from it (else its opposite); null for a grey one. */
internal fun holoColours(b: ImageBitmap): Pair<Color, Color>? {
    val px = IntArray(b.width * b.height); b.readPixels(px)
    val buckets = FloatArray(12)
    for (p in px) {
        val r = (p shr 16 and 255) / 255f; val g = (p shr 8 and 255) / 255f; val bl = (p and 255) / 255f
        val max = maxOf(r, g, bl); val min = minOf(r, g, bl); val d = max - min
        val s = if (max == 0f) 0f else d / max
        if (s < 0.25f || max < 0.25f) continue
        val h = when (max) { r -> ((g - bl) / d).mod(6f); g -> (bl - r) / d + 2; else -> (r - g) / d + 4 } * 60
        buckets[(h / 30f).toInt().coerceIn(0, 11)] += s * max
    }
    val first = buckets.indices.maxByOrNull { buckets[it] } ?: return null
    val scale = px.size / 1024f
    if (buckets[first] < 4f * scale) return null
    val second = buckets.indices.filter { kotlin.math.abs(((it - first + 18) % 12) - 6) <= 3 }
        .maxByOrNull { buckets[it] }?.takeIf { buckets[it] > 2f * scale } ?: ((first + 6) % 12)
    fun vivid(k: Int) = hsv(k * 30f + 15f, 0.75f, 1f)
    return vivid(first) to vivid(second)
}

/** The spectrum smoothed, and a short history of it, once a frame. */
private class HoloState {
    val bands = FloatArray(AudioSpectrum.BANDS)
    var bass = 0f
    var level = 0f
    val rows = 26
    val cols = 32
    val history = Array(rows) { FloatArray(cols) }
    var lastPush = 0f
    var shock = 0f
    /** Caps that fall slowly (Spectrum). */
    val peaks = FloatArray(AudioSpectrum.BANDS)
    private val prev = FloatArray(AudioSpectrum.BANDS)
    private var fluxAvg = 0.02f
    /** One more on each beat heard. */
    var beats = 0
    private val synth = FloatArray(AudioSpectrum.BANDS)

    fun update(playing: Boolean, t: Float) {
        val heard = playing && AudioSpectrum.hears
        // Where the player can't hand over its sound (mpv on computers and iPhones), it moves by itself, gently.
        val src = if (heard) AudioSpectrum.bands else if (playing) imagined(t) else null
        for (i in bands.indices) {
            val target = src?.get(i) ?: 0f
            bands[i] += (target - bands[i]) * (if (target > bands[i]) 0.55f else 0.12f)
        }
        val tb = if (heard) AudioSpectrum.bass else if (playing) (synth[0] + synth[2] + synth[4]) / 3f else 0f
        bass += (tb - bass) * (if (tb > bass) 0.5f else 0.1f)
        val tl = if (heard) AudioSpectrum.level else if (playing) synth.average().toFloat() else 0f
        level += (tl - level) * 0.15f
        // Beats: the rise of the low bands against its own running mean (for quiet and loud songs alike).
        var flux = 0f
        for (i in 0 until 10) flux += (bands[i] - prev[i]).coerceAtLeast(0f)
        for (i in bands.indices) {
            prev[i] = bands[i]
            peaks[i] = if (bands[i] > peaks[i]) bands[i] else (peaks[i] - 0.008f).coerceAtLeast(0f)
        }
        if (flux > fluxAvg * 2.2f && flux > 0.12f && shock < 0.6f) { shock = 1f; beats++ }
        fluxAvg += (flux - fluxAvg) * 0.08f
        shock = (shock - 0.025f).coerceAtLeast(0f)
        if (t - lastPush > 0.06f) {
            lastPush = t
            for (r in rows - 1 downTo 1) history[r] = history[r - 1]
            history[0] = FloatArray(cols) { c -> bands[(c * bands.size / cols).coerceAtMost(bands.size - 1)] }
        }
    }

    private fun imagined(t: Float): FloatArray {
        val beat = (1f - (t * 2f) % 1f).let { it * it }
        for (i in synth.indices) {
            val f = i / synth.size.toFloat()
            val wave = 0.5f + 0.25f * sin(t * (1.3f + f * 2.1f) + i * 0.7f) + 0.15f * sin(t * 3.7f - i * 0.31f)
            synth[i] = ((wave * (0.75f - f * 0.35f)) + beat * 0.35f * (1f - f)).coerceIn(0f, 1f)
        }
        return synth
    }

    fun band(i: Int) = bands[((i % bands.size) + bands.size) % bands.size]
}

/**
 * The square stage of Now Playing: a hologram around (or behind) the cover, moving with the music. A touch goes to the
 * next style.
 */
@Composable
fun HologramStage(style: HoloStyle, playing: Boolean, title: String, art: String?, onNext: () -> Unit, modifier: Modifier = Modifier) {
    val type = LocalType.current
    val state = remember { HoloState() }
    val stars = remember { Stardust() }
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing) {
        val start = withFrameNanos { it }
        val base = t
        while (true) {
            withFrameNanos { now ->
                t = base + (now - start) / 1_000_000_000f
                state.update(playing, t)
                HoloCyan = lerp(HoloCyan, targetA, 0.04f)
                HoloPink = lerp(HoloPink, targetB, 0.04f)
            }
        }
    }
    val context = coil3.compose.LocalPlatformContext.current
    LaunchedEffect(art) {
        val pair = art?.let { a ->
            runCatching {
                val image = (coil3.SingletonImageLoader.get(context).execute(coil3.request.ImageRequest.Builder(context).data(a).size(32, 32).software().memoryCacheKey("holo:$a").build()) as? coil3.request.SuccessResult)?.image
                image?.let { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { holoColours(it.asSoftwareBitmap()) } }
            }.getOrNull()
        }
        targetA = pair?.first ?: DefaultCyan
        targetB = pair?.second ?: DefaultPink
    }
    var labelVisible by remember { mutableStateOf(false) }
    LaunchedEffect(style) { labelVisible = true; delay(1400); labelVisible = false }
    BoxWithConstraints(modifier.pointerInput(Unit) { detectTapGestures { onNext() } }, contentAlignment = Alignment.Center) {
        val side = min(maxWidth.value, maxHeight.value).dp
        // The cover: a disc that beats in the middle, or a faint plate behind the rest.
        Box(
            Modifier.graphicsLayer {
                @Suppress("UNUSED_VARIABLE") val tick = t // read each frame
                val s = if (style.disc) 1f + state.bass * 0.07f + state.shock * 0.03f else 1f
                scaleX = s; scaleY = s
                alpha = if (style.disc) 1f else 0.13f
            },
        ) {
            Art(title, art, if (style.disc) side * 0.5f else side * 0.9f, round = style.disc, radius = 34.dp)
        }
        Canvas(Modifier.fillMaxSize()) {
            val tt = t // read each frame, so it is drawn again
            val flicker = 0.93f + 0.07f * sin(tt * 41f) * sin(tt * 7f)
            when (style) {
                HoloStyle.HALO -> drawHalo(state, tt, HoloPink, flicker)
                HoloStyle.ORB -> drawOrb(state, tt, flicker)
                HoloStyle.GRID -> drawGrid(state, tt, flicker)
                HoloStyle.HELIX -> drawHelix(state, tt, flicker)
                HoloStyle.PILLARS -> drawPillars(state, tt, flicker)
                HoloStyle.SPECTRUM -> drawSpectrum(state, flicker)
                HoloStyle.WAVE -> drawWave(state, tt, flicker)
                HoloStyle.STARDUST -> drawStardust(state, stars, tt, flicker)
            }
            drawScanlines(tt)
        }
        AnimatedVisibility(labelVisible, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp)) {
            Txt(
                tr("HOLOGRAM · {1}  ·  tap to change", style.label.uppercase()),
                type.small.copy(color = HoloCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp),
                Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 12.dp, vertical = 5.dp),
            )
        }
    }
}

private fun holoColor(v: Float) = lerp(HoloCyan, HoloPink, v.coerceIn(0f, 1f))

/** A line drawn twice: a wide soft pass for the glow, then a thin bright core. */
private fun DrawScope.glowLine(color: Color, a: Offset, b: Offset, width: Float, alpha: Float) {
    drawLine(color.copy(alpha = alpha * 0.22f), a, b, width * 3.2f, StrokeCap.Round, blendMode = BlendMode.Plus)
    drawLine(color.copy(alpha = alpha), a, b, width, StrokeCap.Round, blendMode = BlendMode.Plus)
}

private fun DrawScope.glowDot(color: Color, p: Offset, r: Float, alpha: Float) {
    drawCircle(color.copy(alpha = alpha * 0.25f), r * 2.6f, p, blendMode = BlendMode.Plus)
    drawCircle(color.copy(alpha = alpha), r, p, blendMode = BlendMode.Plus)
}

private fun DrawScope.drawScanlines(t: Float) {
    val step = 3.dp.toPx()
    var y = (t * 18f) % step
    while (y < size.height) {
        drawLine(Color.Black.copy(alpha = 0.16f), Offset(0f, y), Offset(size.width, y), 1f)
        y += step
    }
    // A slow bright band rolling down, like an old projector.
    val bandY = (t * 0.25f % 1f) * size.height * 1.4f - size.height * 0.2f
    drawRect(
        Brush.verticalGradient(
            listOf(Color.Transparent, HoloCyan.copy(alpha = 0.06f), Color.Transparent),
            startY = bandY - 40f,
            endY = bandY + 40f,
        ),
        blendMode = BlendMode.Plus,
    )
}

private fun DrawScope.drawHalo(s: HoloState, t: Float, accent: Color, flicker: Float) {
    val c = center
    val r = size.minDimension / 2f
    val inner = r * 0.56f
    val bars = 96
    val w = (2f * PI.toFloat() * inner / bars) * 0.45f
    for (i in 0 until bars) {
        // Mirror the spectrum so lows meet at the top and bottom.
        val bi = if (i < bars / 2) i else bars - 1 - i
        val v = s.band(bi * AudioSpectrum.BANDS / (bars / 2))
        val ang = i / bars.toFloat() * 2f * PI.toFloat() - PI.toFloat() / 2f + t * 0.15f
        val len = r * 0.06f + r * 0.36f * v
        val a = Offset(c.x + cos(ang) * inner, c.y + sin(ang) * inner)
        val b = Offset(c.x + cos(ang) * (inner + len), c.y + sin(ang) * (inner + len))
        glowLine(holoColor(v), a, b, w, (0.45f + 0.55f * v) * flicker)
    }
    // Rotating dashed rings.
    for ((k, rr) in listOf(r * 0.97f, r * 0.53f).withIndex()) {
        val segs = 36
        val dir = if (k == 0) 1f else -1.6f
        for (j in 0 until segs step 2) {
            drawArc(
                color = (if (k == 0) HoloCyan else accent).copy(alpha = (0.25f + s.level * 0.6f) * flicker),
                startAngle = j * 360f / segs + t * 20f * dir,
                sweepAngle = 360f / segs * 0.7f,
                useCenter = false,
                topLeft = Offset(c.x - rr, c.y - rr),
                size = Size(rr * 2, rr * 2),
                style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round),
                blendMode = BlendMode.Plus,
            )
        }
    }
    // Kick drum shock wave.
    if (s.shock > 0f) {
        val rr = inner + (1f - s.shock) * r * 0.5f
        drawCircle(HoloPink.copy(alpha = s.shock * 0.6f), rr, c, style = Stroke(3.dp.toPx() * s.shock + 1f), blendMode = BlendMode.Plus)
    }
}

private fun DrawScope.drawOrb(s: HoloState, t: Float, flicker: Float) {
    val c = Offset(center.x, size.height * 0.44f)
    val r = size.minDimension * 0.30f * (1f + s.bass * 0.12f)
    // Projector beam from the base.
    val baseY = size.height * 0.94f
    val beam = Path().apply {
        moveTo(c.x - size.width * 0.06f, baseY)
        lineTo(c.x + size.width * 0.06f, baseY)
        lineTo(c.x + r * 1.05f, c.y + r * 0.2f)
        lineTo(c.x - r * 1.05f, c.y + r * 0.2f)
        close()
    }
    drawPath(beam, Brush.verticalGradient(listOf(HoloCyan.copy(alpha = 0.10f * flicker), HoloCyan.copy(alpha = 0.02f)), startY = baseY, endY = c.y), blendMode = BlendMode.Plus)
    drawOval(HoloCyan.copy(alpha = 0.5f * flicker), Offset(c.x - size.width * 0.09f, baseY - 6f), Size(size.width * 0.18f, 12f), style = Stroke(2f), blendMode = BlendMode.Plus)
    // Fibonacci sphere of points, pushed out by their band.
    val n = 380
    val golden = PI.toFloat() * (3f - sqrt(5f))
    val ry = t * 0.6f
    val rx = 0.35f + sin(t * 0.3f) * 0.15f
    val cyr = cos(ry); val syr = sin(ry); val cxr = cos(rx); val sxr = sin(rx)
    for (i in 0 until n) {
        val y = 1f - (i / (n - 1f)) * 2f
        val rad = sqrt(1f - y * y)
        val th = golden * i
        var x = cos(th) * rad
        var z = sin(th) * rad
        var yy = y
        val v = s.band(i * 7)
        val push = 1f + v * 0.38f
        x *= push; yy *= push; z *= push
        // rotate Y then X
        val x1 = x * cyr + z * syr
        val z1 = -x * syr + z * cyr
        val y2 = yy * cxr - z1 * sxr
        val z2 = yy * sxr + z1 * cxr
        val f = 2.8f / (2.8f - z2)
        val p = Offset(c.x + x1 * r * f, c.y + y2 * r * f)
        val depth = (z2 + 1.4f) / 2.8f
        glowDot(holoColor(v), p, (0.9f + 1.8f * v).dp.toPx() * f * 0.6f, (0.15f + 0.85f * depth) * flicker)
    }
    // Equator ring.
    drawOval(
        HoloPink.copy(alpha = (0.2f + s.level) .coerceAtMost(0.8f) * flicker),
        Offset(c.x - r * 1.35f, c.y - r * 0.22f),
        Size(r * 2.7f, r * 0.44f),
        style = Stroke(1.5.dp.toPx()),
        blendMode = BlendMode.Plus,
    )
}

private fun DrawScope.drawGrid(s: HoloState, t: Float, flicker: Float) {
    val horizon = size.height * 0.40f
    val bottom = size.height * 1.02f
    // Sun with slices, pulsing on bass.
    val sunR = size.minDimension * (0.16f + s.bass * 0.03f)
    val sunC = Offset(center.x, horizon - sunR * 0.35f)
    drawCircle(
        Brush.verticalGradient(listOf(HoloPink.copy(alpha = 0.85f), HoloCyan.copy(alpha = 0.35f)), startY = sunC.y - sunR, endY = sunC.y + sunR),
        sunR, sunC, blendMode = BlendMode.Plus,
    )
    for (k in 0 until 6) {
        val yy = sunC.y + sunR * (0.1f + k * 0.15f)
        drawRect(Color.Black, Offset(sunC.x - sunR, yy), Size(sunR * 2, (1.5f + k * 1.2f).dp.toPx()))
    }
    drawLine(HoloCyan.copy(alpha = 0.7f * flicker), Offset(0f, horizon), Offset(size.width, horizon), 1.5f, blendMode = BlendMode.Plus)
    // Terrain: newest row in front, older rows recede to the horizon.
    val pts = Array(s.rows) { arrayOfNulls<Offset>(s.cols) }
    for (row in 0 until s.rows) {
        val d = row / (s.rows - 1f)
        val sc = 1f / (1f + d * 4.5f)
        val y0 = horizon + (bottom - horizon) * sc
        for (col in 0 until s.cols) {
            val u = col / (s.cols - 1f) - 0.5f
            // Keep the middle low so the road looks like a valley.
            val edge = (kotlin.math.abs(u) * 2f).coerceIn(0.15f, 1f)
            val h = s.history[row][col] * size.height * 0.32f * edge
            pts[row][col] = Offset(center.x + u * size.width * 2.2f * sc, y0 - h * sc)
        }
    }
    for (row in s.rows - 1 downTo 0) {
        val d = row / (s.rows - 1f)
        val alpha = (1f - d) * 0.9f * flicker
        for (col in 0 until s.cols - 1) {
            val a = pts[row][col]!!
            val b = pts[row][col + 1]!!
            val v = s.history[row][col]
            glowLine(holoColor(v), a, b, 1.3.dp.toPx() * (1f - d * 0.6f), alpha)
            if (row < s.rows - 1) glowLine(HoloCyan, a, pts[row + 1][col]!!, 0.8.dp.toPx(), alpha * 0.5f)
        }
    }
}

private fun DrawScope.drawHelix(s: HoloState, t: Float, flicker: Float) {
    val nodes = 34
    val top = size.height * 0.06f
    val span = size.height * 0.88f
    val amp = size.width * 0.30f
    for (i in 0 until nodes) {
        val y = top + span * i / (nodes - 1f)
        val v = s.band(i * AudioSpectrum.BANDS / nodes)
        val ang = i * 0.42f + t * 1.7f
        val a = amp * (0.55f + 0.45f * v)
        val x1 = center.x + cos(ang) * a
        val x2 = center.x - cos(ang) * a
        val d1 = (sin(ang) + 1f) / 2f
        val d2 = 1f - d1
        if (i % 2 == 0) {
            drawLine(
                Brush.horizontalGradient(listOf(HoloCyan.copy(alpha = 0.6f * flicker), HoloPink.copy(alpha = 0.6f * flicker)), startX = x1, endX = x2),
                Offset(x1, y), Offset(x2, y), (1f + 2f * v).dp.toPx(), blendMode = BlendMode.Plus,
            )
        }
        glowDot(HoloCyan, Offset(x1, y), (2f + 3f * v * d1).dp.toPx(), (0.3f + 0.7f * d1) * flicker)
        glowDot(HoloPink, Offset(x2, y), (2f + 3f * v * d2).dp.toPx(), (0.3f + 0.7f * d2) * flicker)
    }
}

private fun DrawScope.drawPillars(s: HoloState, t: Float, flicker: Float) {
    val n = 28
    val floor = size.height * 0.68f
    val gap = size.width / n
    val w = gap * 0.62f
    val depth = gap * 0.35f
    for (i in 0 until n) {
        // Mirror: bass in the middle.
        val mid = n / 2f
        val bi = (kotlin.math.abs(i + 0.5f - mid) / mid * (AudioSpectrum.BANDS - 1)).toInt()
        val v = s.band(bi)
        val h = size.height * 0.04f + size.height * 0.56f * v
        val x = i * gap + (gap - w) / 2f
        val col = holoColor(v)
        drawRect(
            Brush.verticalGradient(listOf(col.copy(alpha = 0.85f * flicker), col.copy(alpha = 0.15f)), startY = floor - h, endY = floor),
            Offset(x, floor - h), Size(w, h), blendMode = BlendMode.Plus,
        )
        // Top face for a little depth.
        val topFace = Path().apply {
            moveTo(x, floor - h)
            lineTo(x + depth, floor - h - depth * 0.6f)
            lineTo(x + w + depth, floor - h - depth * 0.6f)
            lineTo(x + w, floor - h)
            close()
        }
        drawPath(topFace, col.copy(alpha = 0.9f * flicker), blendMode = BlendMode.Plus)
        // Reflection on the floor.
        drawRect(
            Brush.verticalGradient(listOf(col.copy(alpha = 0.25f), Color.Transparent), startY = floor, endY = floor + h * 0.5f),
            Offset(x, floor + 2f), Size(w, h * 0.5f), blendMode = BlendMode.Plus,
        )
    }
    drawLine(HoloCyan.copy(alpha = 0.8f * flicker), Offset(0f, floor + 1f), Offset(size.width, floor + 1f), 1.5f, blendMode = BlendMode.Plus)
}


/** Mirrored bars across the stage with falling peak caps. */
private fun DrawScope.drawSpectrum(s: HoloState, flicker: Float) {
    val n = AudioSpectrum.BANDS
    val gap = size.width * 0.004f
    val w = (size.width * 0.92f) / n - gap
    val left = size.width * 0.04f
    val mid = size.height * 0.62f
    val maxH = size.height * 0.5f
    for (i in 0 until n) {
        val v = s.band(i)
        val x = left + i * (w + gap) + w / 2
        val h = maxH * (0.03f + v)
        val col = holoColor(i / n.toFloat())
        glowLine(col, Offset(x, mid), Offset(x, mid - h), w, (0.5f + 0.5f * v) * flicker)
        // Reflection below the floor line.
        drawLine(col.copy(alpha = 0.18f * flicker), Offset(x, mid + 4f), Offset(x, mid + 4f + h * 0.35f), w, StrokeCap.Round, blendMode = BlendMode.Plus)
        val py = mid - maxH * (0.03f + s.peaks[i]) - 6f
        drawLine(Color.White.copy(alpha = 0.85f * flicker), Offset(x - w / 2, py), Offset(x + w / 2, py), 2.dp.toPx(), StrokeCap.Round, blendMode = BlendMode.Plus)
    }
    drawLine(HoloCyan.copy(alpha = 0.35f), Offset(left, mid + 2f), Offset(size.width - left, mid + 2f), 1.dp.toPx(), blendMode = BlendMode.Plus)
}

/** Three smooth rings around the art that bend with the spectrum. */
private fun DrawScope.drawWave(s: HoloState, t: Float, flicker: Float) {
    val c = center
    val r = size.minDimension / 2f
    val base = r * 0.6f
    val points = 120
    for (layer in 0 until 3) {
        val path = Path()
        val rot = t * (0.2f + layer * 0.13f) * (if (layer % 2 == 0) 1f else -1f)
        val amp = r * (0.22f - layer * 0.05f)
        for (k in 0..points) {
            val f = k / points.toFloat()
            // Mirror so the ring closes smoothly.
            val bf = if (f < 0.5f) f * 2f else (1f - f) * 2f
            val idx = (bf * (AudioSpectrum.BANDS - 1)).toInt()
            val v = s.band(idx + layer * 3)
            val ang = f * 2f * PI.toFloat() + rot
            val rr = base + layer * r * 0.07f + amp * v + s.shock * r * 0.03f
            val p = Offset(c.x + cos(ang) * rr, c.y + sin(ang) * rr)
            if (k == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        path.close()
        val col = holoColor(layer / 2f)
        drawPath(path, col.copy(alpha = 0.18f * flicker), style = Stroke(9.dp.toPx()), blendMode = BlendMode.Plus)
        drawPath(path, col.copy(alpha = (0.55f + s.level * 0.4f) * flicker), style = Stroke(1.8.dp.toPx()), blendMode = BlendMode.Plus)
    }
}

/** Particles flung out from the art on each beat. */
private class Stardust {
    val x = FloatArray(220)
    val y = FloatArray(220)
    val vx = FloatArray(220)
    val vy = FloatArray(220)
    val life = FloatArray(220)
    val hue = FloatArray(220)
    var next = 0
    var seenBeats = 0
    var lastT = 0f
    private val rnd = kotlin.random.Random(7)

    fun step(s: HoloState, t: Float, radius: Float) {
        val dt = (t - lastT).coerceIn(0f, 0.05f)
        lastT = t
        val burst = if (s.beats != seenBeats) 26 else 0
        seenBeats = s.beats
        // A steady trickle with the music, a burst on beats.
        val count = burst + (s.level * 3f).toInt()
        repeat(count) {
            val i = next
            next = (next + 1) % x.size
            val a = rnd.nextFloat() * 2f * PI.toFloat()
            val speed = radius * (0.35f + rnd.nextFloat() * 0.9f) * (0.6f + s.bass)
            x[i] = cos(a) * radius * 0.52f
            y[i] = sin(a) * radius * 0.52f
            vx[i] = cos(a) * speed
            vy[i] = sin(a) * speed
            life[i] = 1f
            hue[i] = rnd.nextFloat()
        }
        for (i in x.indices) {
            if (life[i] <= 0f) continue
            x[i] += vx[i] * dt
            y[i] += vy[i] * dt
            vx[i] *= 0.985f
            vy[i] *= 0.985f
            life[i] -= dt * 0.7f
        }
    }
}

private fun DrawScope.drawStardust(s: HoloState, d: Stardust, t: Float, flicker: Float) {
    val c = center
    val r = size.minDimension / 2f
    d.step(s, t, r)
    for (i in d.x.indices) {
        val l = d.life[i]
        if (l <= 0f) continue
        glowDot(holoColor(d.hue[i]), Offset(c.x + d.x[i], c.y + d.y[i]), (1.2f + 2.2f * l).dp.toPx(), l * flicker)
    }
    drawCircle(HoloCyan.copy(alpha = (0.3f + s.level * 0.5f) * flicker), r * 0.53f, c, style = Stroke(1.5.dp.toPx()), blendMode = BlendMode.Plus)
    if (s.shock > 0f) {
        drawCircle(HoloPink.copy(alpha = s.shock * 0.5f), r * (0.53f + (1f - s.shock) * 0.4f), c, style = Stroke(2.dp.toPx()), blendMode = BlendMode.Plus)
    }
}
