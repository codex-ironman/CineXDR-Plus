package com.cinexdr

import androidx.compose.ui.unit.sp

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * What the source puts first. On a remote it is one stop: left and right turn its pages, OK opens. Its picture is the
 * window's backdrop (Ambient), so turning a page swaps one picture.
 */
@Composable
fun Banner(titles: List<Title>, nav: Nav, edge: Dp, modifier: Modifier = Modifier, onOpen: (Title) -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val page = nav.banner.coerceIn(0, titles.size - 1)
    // What is said follows what is shown: the words go out, then the next ones come.
    var told by remember { mutableIntStateOf(page) }
    val seen = if (store.light) page else told.coerceIn(0, titles.size - 1)
    val t = titles[seen]
    var details by remember(t.key) { mutableStateOf(store.known(t)) }
    val touch = remember { MutableInteractionSource() }
    val focused = touch.collectIsFocusedAsState()
    // By where it is now: what hears a swipe outlives the page it began on.
    var way by remember { mutableFloatStateOf(1f) }; var from by remember { mutableFloatStateOf(0f) }
    fun turn(by: Int) { way = if ((by > 0) != Lang.rtl) 1f else -1f; from = 0f; nav.banner = (nav.banner.coerceIn(0, titles.size - 1) + by + titles.size) % titles.size }
    val scope = rememberCoroutineScope(); val slide = remember { Animatable(0f) }; val faint = remember { Animatable(1f) }; val words = remember { Animatable(1f) }
    var sliding by remember { mutableStateOf<Job?>(null) }
    /** On from where the hand left it. */
    fun swipe(by: Int) {
        if (titles.size < 2) return
        sliding?.cancel(); val at = slide.value
        sliding = scope.launch { slide.snapTo(0f) }
        turn(by); from = at
    }
    fun back() { sliding?.cancel(); sliding = scope.launch { slide.animateTo(0f, tween(200)) } }
    val was = remember { intArrayOf(page) }
    val past = remember(page) { was[0].also { was[0] = page } }
    val come = remember(page) { Animatable(if (past == page || store.light) 1f else 0f) }
    val landed by remember(page) { derivedStateOf { come.value >= 1f } }
    LaunchedEffect(page) {
        if (store.light) { told = page; words.snapTo(1f); faint.snapTo(1f); return@LaunchedEffect }
        launch { if (from != 0f) come.animateTo(1f, tween(360, easing = LinearOutSlowInEasing)) else come.animateTo(1f, tween(460, easing = FastOutSlowInEasing)) }
        if (told != page) { faint.animateTo(0f, tween(90)); words.snapTo(0f); told = page }
        faint.snapTo(1f); words.animateTo(1f, tween(400, easing = LinearEasing))
    }
    // Its real backdrop and story, once the person has stayed: asked of the source one title at a time.
    LaunchedEffect(t.key) {
        if (details != null) return@LaunchedEffect
        delay(900)
        try { details = store.details(t) } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
    }
    // AniList's wide ones are too low for a tall banner.
    fun pic(x: Title, d: Details?) = if (!wide && x.source == ANILIST) x.poster else d?.background ?: x.poster
    val art = pic(t, details)
    LaunchedEffect(t.key, art, nav.stage) { if (nav.stage) { nav.lead = t; nav.art = art } }
    // How far it is through its wait to turn, for the bar that fills.
    val waited = remember { Animatable(0f) }
    LaunchedEffect(page, nav.stage, focused.value) {
        waited.snapTo(0f)
        if (nav.stage && titles.size > 1) { val ms = if (focused.value) 12_000 else 8_000; if (store.light) delay(ms.toLong()) else waited.animateTo(1f, tween(ms, easing = LinearEasing)); turn(1) }
    }
    // On a phone the picture drifts in a little while it stays; the one going keeps where it had got to.
    val drift = remember { Animatable(1f) }
    val drifted = remember(page) { drift.value }
    if (!wide) LaunchedEffect(page) { drift.snapTo(1f); if (!store.light) drift.animateTo(1.07f, tween(9_000, easing = LinearEasing)) }

    val keys = Modifier.onPreviewKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown) false else when (e.key) {
            if (Lang.rtl) Key.DirectionLeft else Key.DirectionRight -> { turn(1); true }
            if (Lang.rtl) Key.DirectionRight else Key.DirectionLeft -> if (page > 0) { turn(-1); true } else false
            else -> false
        }
    }.pointerInput(titles) {
        var moved = 0f
        detectHorizontalDragGestures({ moved = 0f; sliding?.cancel() }, {
            val far = minOf(size.width * .14f, 70.dp.toPx())
            if (abs(moved) > far) swipe(if ((moved < 0) != Lang.rtl) 1 else -1) else back()
        }, { back() }) { e, by -> e.consume(); moved += by; scope.launch { slide.snapTo(if (wide) moved * .55f else moved) } }
    }.pointerInput(titles) {
        // Two fingers on a trackpad, or a wheel that goes sideways: one page for each push, however long it rolls on.
        var sum = 0f; var down = 0f; var last = 0L; var done = false
        awaitPointerEventScope { while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            if (e.type != PointerEventType.Scroll) continue
            val c = e.changes.first(); val d = c.scrollDelta
            if (c.uptimeMillis - last > 180) { sum = 0f; down = 0f; done = false }
            last = c.uptimeMillis; sum += d.x; down += abs(d.y)
            // The page's own scrolling, if not quite straight.
            if (abs(d.x) <= abs(d.y) || abs(sum) < down * 2) continue
            c.consume()
            if (!done && abs(sum) >= 1f) { done = true; swipe(if ((sum > 0) != Lang.rtl) 1 else -1) }
        } }
    }.clickable(touch, null) { onOpen(titles[page]) }

    val dots = @Composable { m: Modifier ->
        // Small to look at, with room around each to be pressed. No stop for a remote: left and right turn the pages there.
        Row(m.offset(x = (-3).dp)) {
            for (i in titles.indices) Box(Modifier.semantics { contentDescription = "${i + 1} / ${titles.size}" }.pointerInput(titles) { detectTapGestures { if (i != nav.banner) turn(i - nav.banner.coerceIn(0, titles.size - 1)) } }.height(40.dp).padding(horizontal = 3.dp), Alignment.Center) {
                Box(Modifier.size(if (i == page) 22.dp else 8.dp, 8.dp).background(if (i == page) Ink.pandan else Ink.ivory.copy(alpha = .4f), RoundedCornerShape(4.dp)))
            }
        }
    }
    // On a phone, bars: the one shown fills as it waits to turn. Small, each with room around it to be pressed.
    val bars = @Composable { m: Modifier ->
        val narrow = if (titles.size > 7) 10.dp else 14.dp
        Row(m, verticalAlignment = Alignment.CenterVertically) {
            for (i in titles.indices) Box(Modifier.semantics { contentDescription = "${i + 1} / ${titles.size}" }.pointerInput(titles) { detectTapGestures { if (i != nav.banner) turn(i - nav.banner.coerceIn(0, titles.size - 1)) } }.height(40.dp).padding(horizontal = 2.dp), Alignment.Center) {
                Box(Modifier.size(if (i == page) 28.dp else narrow, 4.dp).clip(RoundedCornerShape(2.dp)).background(Ink.ivory.copy(alpha = .32f)).drawBehind {
                    if (i == page) drawRect(Ink.pandan, size = Size(size.width * (if (nav.stage && titles.size > 1 && !store.light) waited.value else 1f), size.height))
                })
            }
        }
    }
    val story = details?.plot
    // The pictures to either side, ready before they are turned to.
    val context = coil3.compose.LocalPlatformContext.current; val density = androidx.compose.ui.platform.LocalDensity.current
    var room by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    if (!wide) LaunchedEffect(page, room, titles) {
        if (room.width == 0) return@LaunchedEffect
        delay(500)
        for (n in listOf(1, -1)) { val o = titles[(page + n + titles.size) % titles.size]; val u = o.poster ?: continue; coil3.SingletonImageLoader.get(context).execute(coil3.request.ImageRequest.Builder(context).poster(o, u).size(room.width, room.height).scale(coil3.size.Scale.FILL).lean().build()) }
    }
    // Each line a little after the one above it. Drawn lighter, not through a layer of its own: a TV's chip has little to spare.
    val shift = with(density) { 30.dp.toPx() }
    fun line(i: Int) = Modifier.graphicsLayer {
        compositingStrategy = CompositingStrategy.ModulateAlpha
        val q = FastOutSlowInEasing.transform(((words.value - i * .16f) / .68f).coerceIn(0f, 1f))
        val out = 1f - faint.value
        alpha = q * faint.value; translationX = slide.value + (if (told != page) from else 0f) + way * shift * ((1f - q) - out * .6f)
    }
    if (wide) Column(modifier.then(keys).fillMaxWidth().height(if (LocalStore.current.platform.hasWindow) 356.dp else 268.dp).padding(start = edge, end = edge, bottom = 22.dp), Arrangement.Bottom) {
        Txt(t.name, type.hero, line(0).fillMaxWidth(.6f), 2)
        Meta(details?.title ?: t, details?.minutes, line(1).padding(top = 10.dp), details?.rating)
        // Room for it while it is asked for: the name stays where it is.
        if (details == null || story != null) Box(line(2).padding(top = 10.dp).fillMaxWidth(.5f).height(44.dp)) { if (story != null) Txt(story, type.body.copy(color = Ink.ivory.copy(alpha = .78f)), maxLines = 2) }
        Row(Modifier.padding(top = 16.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
            Row(
                Modifier.drawWithContent {
                    if (focused.value && store.platform.keyed) drawRoundRect(Ink.ivory, Offset(-6.dp.toPx(), -6.dp.toPx()), Size(size.width + 12.dp.toPx(), size.height + 12.dp.toPx()), CornerRadius(30.dp.toPx()), Stroke(3.dp.toPx()))
                    drawContent()
                }.background(Ink.pandan, RoundedCornerShape(24.dp)).height(46.dp).padding(horizontal = 20.dp),
                Arrangement.spacedBy(9.dp), Alignment.CenterVertically,
            ) { val read = t.read; Icon(if (read) Icons.book else Icons.play, 18.dp, Ink.on); Txt(if (read) tr("Read") else tr("Watch"), type.label.copy(color = Ink.on)) }
            dots(Modifier)
        }
    } else BoxWithConstraints(bannerFrame(edge).then(modifier).then(keys).fillMaxWidth()) {
        // From the very top, edge to edge, and gone by where the rows begin; in the Cinema design a card under the buttons.
        val card = Ink.cinema
        val w = maxWidth; val h = if (card) cardHeight(w) else bannerHeight(w)
        SideEffect { room = with(density) { androidx.compose.ui.unit.IntSize(w.toPx().toInt(), h.toPx().toInt()) } }
        Box(if (card) Modifier else Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent { drawContent(); drawRect(Brush.verticalGradient(.5f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn) }) {
            val far = with(density) { w.toPx() }
            // A push goes on as a strip does, with the next one beside it; by itself one settles over the other.
            val side by remember(page) { derivedStateOf { if (slide.value < 0f) 1 else if (slide.value > 0f) -1 else 0 } }
            val peek = if (side == 0 || titles.size < 2) -1 else (page + (if (Lang.rtl) -side else side) + titles.size) % titles.size
            val under = if (past != page && past in titles.indices && !landed) past else -1
            for (i in listOf(under, page, peek).filter { it >= 0 }.distinct()) key(titles[i].key) {
                Box(Modifier.graphicsLayer {
                    val c = come.value; val pushed = from != 0f
                    when (i) {
                        page -> {
                            translationX = slide.value + if (pushed) (way * far + from) * (1f - c) else way * far * .06f * (1f - c)
                            val k = (if (pushed) 1f else 1f + .12f * (1f - c)) * drift.value; scaleX = k; scaleY = k
                            if (!pushed) alpha = c
                        }
                        peek -> translationX = slide.value + side * far
                        else -> { translationX = if (pushed) from + (-way * far - from) * c else -way * far * .07f * c; scaleX = drifted; scaleY = drifted }
                    }
                }) { Poster(titles[i], w, h, url = pic(titles[i], if (i == seen) details else store.known(titles[i])), radius = 0.dp) }
            }
        }
        // For what lies over it.
        if (card) Box(Modifier.size(w, h).drawBehind { drawRect(Brush.verticalGradient(.38f to Color.Transparent, .72f to Ink.base.copy(alpha = .72f), 1f to Ink.base.copy(alpha = .96f))) })
        else Box(Modifier.size(w, h).drawBehind { drawRect(Brush.verticalGradient(0f to Ink.base.copy(alpha = .55f), .22f to Color.Transparent, .5f to Color.Transparent, .88f to Ink.base.copy(alpha = .6f), 1f to Color.Transparent)) })
        Column(Modifier.size(w, h).padding(start = if (card) 18.dp else edge, end = if (card) 18.dp else edge, bottom = if (card) 18.dp else 10.dp), Arrangement.Bottom) {
            // A phone's screen is narrow: the name smaller, so a long one keeps to two lines and leaves the picture seen.
            Txt(t.name, type.hero.copy(fontSize = 30.sp, lineHeight = 33.sp, letterSpacing = (-0.5).sp), line(0), 2)
            // What it is: its genres as the source says them, in the reader's words, and its year. The pill above says the source.
            val about = (details?.tags?.filter { it.isNotBlank() }?.take(3)?.map { said(it) }?.takeIf { it.isNotEmpty() } ?: listOfNotNull(t.type?.let { typeName(it) })) + listOfNotNull(t.year?.toString())
            Row(line(1).padding(top = 9.dp), Arrangement.spacedBy(6.dp)) {
                for (a in about) Txt(a, type.small.copy(color = Ink.ivory.copy(alpha = .88f)), Modifier.background(Ink.ivory.copy(alpha = .12f), RoundedCornerShape(10.dp)).border(1.dp, Ink.ivory.copy(alpha = .14f), RoundedCornerShape(10.dp)).padding(horizontal = 9.dp, vertical = 3.dp))
            }
            Row(Modifier.padding(top = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Row(Modifier.background(Ink.pandan, RoundedCornerShape(23.dp)).height(46.dp).padding(horizontal = 20.dp), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) { val read = t.read; Icon(if (read) Icons.book else Icons.play, 18.dp, Ink.on); Txt(if (read) tr("Read") else tr("Watch"), type.label.copy(color = Ink.on)) }
                // Saves as the title's own page does: My list at once, and the person's collections offered.
                val kept = store.kept(t)
                Box(Modifier.pressable(23.dp) { nav.saveTo = t }.size(46.dp).glassy(CircleShape), Alignment.Center) { Icon(if (kept) Icons.check else Icons.plus, 18.dp, if (kept) Ink.pandan else Ink.ivory) }
                Spacer(Modifier.weight(1f))
                bars(Modifier)
            }
        }
    }
}

/** On a phone, with the system's signs above it. */
@Composable
private fun bannerHeight(w: Dp): Dp = minOf(w * 1.08f, 470.dp) + barHeight()

/** The Cinema design's banner: a card with round corners, clear of the buttons above it. */
@Composable
private fun bannerFrame(edge: Dp): Modifier {
    if (!Ink.cinema) return Modifier
    val shape = RoundedCornerShape(28.dp)
    return Modifier.padding(start = edge - 4.dp, end = edge - 4.dp, top = barHeight() + 68.dp).clip(shape).border(1.dp, (if (Ink.light) Color.Black else Color.White).copy(alpha = .1f), shape)
}
private fun cardHeight(w: Dp): Dp = minOf(w * 1.2f, 470.dp)

/** Where the banner will be, of its very size: nothing below moves when it comes. */
@Composable
fun BannerBones(edge: Dp) {
    if (LocalWide.current) Column(Modifier.fillMaxWidth().height(if (LocalStore.current.platform.hasWindow) 356.dp else 268.dp).padding(start = edge, end = edge, bottom = 22.dp), Arrangement.Bottom) {
        Bone(Modifier.fillMaxWidth(.42f).height(40.dp)); Spacer(Modifier.height(14.dp)); Bone(Modifier.width(190.dp).height(13.dp)); Spacer(Modifier.height(14.dp))
        Bone(Modifier.fillMaxWidth(.5f).height(13.dp)); Spacer(Modifier.height(9.dp)); Bone(Modifier.fillMaxWidth(.4f).height(13.dp)); Spacer(Modifier.height(16.dp))
        Bone(Modifier.size(118.dp, 46.dp), 23.dp)
    } else if (Ink.cinema) BoxWithConstraints(bannerFrame(edge).fillMaxWidth()) { Bone(Modifier.size(maxWidth, cardHeight(maxWidth)), 28.dp) }
    else BoxWithConstraints(Modifier.fillMaxWidth()) {
        val w = maxWidth; val h = bannerHeight(w)
        Box(Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent { drawContent(); drawRect(Brush.verticalGradient(.3f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn) }) { Bone(Modifier.size(w, h), 0.dp) }
        Column(Modifier.size(w, h).padding(start = edge, end = edge, bottom = 10.dp), Arrangement.Bottom) { Bone(Modifier.fillMaxWidth(.7f).height(34.dp)); Spacer(Modifier.height(12.dp)); Bone(Modifier.fillMaxWidth(.4f).height(13.dp)); Spacer(Modifier.height(16.dp)); Bone(Modifier.size(118.dp, 46.dp), 23.dp) }
    }
}
