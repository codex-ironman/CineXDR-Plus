package com.cinexdr

import androidx.compose.ui.graphics.drawscope.scale
import kotlin.math.abs
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.ui.graphics.Path
import kotlinx.coroutines.delay
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.draw.scale
import androidx.compose.foundation.*
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.*
import kotlinx.coroutines.sync.withLock
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.animation.core.animateDecay
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.request.SuccessResult
import coil3.size.Scale
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest

val CardShape = RoundedCornerShape(10.dp)

/** A press target whose ring is drawn, never recomposed: moving focus redraws two outlines and nothing else. */
@Composable
fun Modifier.pressable(radius: Dp = 10.dp, ring: Color = Ink.pandan, onFocus: (() -> Unit)? = null, onLong: (() -> Unit)? = null, /** Grows a little under the mouse, or a remote's focus: a poster. */ grows: Boolean = false, /** How far it has grown, 0 to 1, for what is beneath it to make room. */ grown: androidx.compose.animation.core.Animatable<Float, androidx.compose.animation.core.AnimationVector1D>? = null, /** The ring just inside this shape, rather than around it: a line of a group, whose neighbours lie too close for one outside to show whole. */ inside: Shape? = null, /** The faint ring under the mouse; off where the thing lights up its own way. */ hoverRing: Boolean = true, onClick: () -> Unit): Modifier {
    // 0 plain, 1 hovered, 2 focused. Plain state rather than interaction flows: a row builds eight of these in one frame.
    val state = remember { mutableIntStateOf(0) }
    val store = LocalStore.current; val platform = store.platform; val tv = platform.isTv
    val long by rememberUpdatedState(onLong)
    val me = remember { FocusRequester() }; val modes = androidx.compose.ui.platform.LocalInputModeManager.current
    // How it moves (see Motion.kt): pressed, it gives and springs back; a poster grows where it is pointed at. Drawn, never recomposed.
    val motion = store.motion
    val moves = rememberCoroutineScope()
    val push = remember { androidx.compose.animation.core.Animatable(0f) }; val lift = grown ?: remember { androidx.compose.animation.core.Animatable(0f) }
    val growing = grows && (motion == Motion.Full || motion == Motion.Light && tv)
    fun grow(on: Boolean) { if (growing) moves.launch { lift.animateTo(if (on) 1f else 0f, if (tv) androidx.compose.animation.core.tween(150) else androidx.compose.animation.core.spring(dampingRatio = .7f, stiffness = 420f)) } }
    val squish = motion == Motion.Full
    val bounce = androidx.compose.animation.core.spring<Float>(dampingRatio = .42f, stiffness = 520f)
    val layer = if (!squish && !growing) Modifier else Modifier.graphicsLayer {
        // The smaller it is, the more it gives; a whole row, a few points.
        val give = push.value * minOf(.07f, 10.dp.toPx() / maxOf(size.width, size.height, 1f))
        val s = (1f + lift.value * .06f) * (1f - give); scaleX = s; scaleY = s
    }.then(if (!squish) Modifier else Modifier.pointerInput(Unit) {
        // Released: true; taken by a scroll, or gone: false.
        suspend fun AwaitPointerEventScope.held(id: androidx.compose.ui.input.pointer.PointerId): Boolean {
            while (true) { val c = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == id } ?: return false; if (!c.pressed) return true; if (c.isConsumed) return false }
        }
        awaitEachGesture {
            val down = awaitFirstDown(false, PointerEventPass.Final)
            if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
            // A finger may be starting a scroll: a moment's wait. A quick tap still gives, and springs back.
            if (down.type != PointerType.Mouse) when (withTimeoutOrNull(60) { held(down.id) }) {
                false -> return@awaitEachGesture
                true -> { moves.launch { push.animateTo(1f, androidx.compose.animation.core.tween(70)); push.animateTo(0f, bounce) }; return@awaitEachGesture }
                null -> {}
            }
            moves.launch { push.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 1f, stiffness = 900f)) }
            try { held(down.id) } finally { moves.launch { push.animateTo(0f, bounce) } }
        }
    })
    return then(layer).drawWithContent {
        drawContent()
        val now = state.intValue
        if (now == 1 && hoverRing || now == 2 && platform.keyed) {
            val w = 3.dp.toPx(); val gap = 3.dp.toPx(); val color = if (now == 2) ring else ring.copy(alpha = .5f)
            if (inside != null) translate(w / 2, w / 2) { drawOutline(inside.createOutline(Size(size.width - w, size.height - w), layoutDirection, this), color, style = Stroke(w)) }
            else drawRoundRect(color, Offset(-gap, -gap), Size(size.width + gap * 2, size.height + gap * 2), CornerRadius(radius.toPx() + gap), Stroke(w))
        }
    }.onFocusChanged { if (it.isFocused) { state.intValue = 2; onFocus?.invoke(); if (platform.keyed) grow(true) } else if (state.intValue == 2) { state.intValue = 0; grow(false) } }
        .then(if (tv) Modifier.focusRequester(me).pointerInput(Unit) {
            // A mouse on a television: what it clicks takes the focus, as a remote's OK would, and the remote goes on from there.
            awaitEachGesture {
                var press = awaitPointerEvent(PointerEventPass.Initial)
                while (press.type != PointerEventType.Press) press = awaitPointerEvent(PointerEventPass.Initial)
                val down = press.changes.first()
                if (down.type != PointerType.Mouse) return@awaitEachGesture
                // The other button does what holding does.
                if (press.buttons.isSecondaryPressed) { long?.let { press.changes.forEach { c -> c.consume() }; it() }; return@awaitEachGesture }
                val up = waitForUpOrCancellation(PointerEventPass.Initial) ?: return@awaitEachGesture
                if ((up.position - down.position).getDistance() >= viewConfiguration.touchSlop) return@awaitEachGesture
                // A click puts the system in touch mode, where nothing but a text field takes the focus: back to the remote's.
                if (modes.inputMode != androidx.compose.ui.input.InputMode.Keyboard) modes.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
                runCatching { me.requestFocus() }
            }
        }.pointerInput(Unit) {
            // Under the mouse, the faint ring; the remote's stays where it is.
            awaitPointerEventScope {
                while (true) { val e = awaitPointerEvent(); when (e.type) {
                    PointerEventType.Enter -> if (state.intValue == 0 && e.changes.any { it.type == PointerType.Mouse }) state.intValue = 1
                    PointerEventType.Exit -> if (state.intValue == 1) state.intValue = 0
                } }
            }
        } else Modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                // Before the click sees it: Control-click is a Mac's right click, and the click mustn't happen as well.
                while (true) { val e = awaitPointerEvent(PointerEventPass.Initial); when (e.type) {
                    PointerEventType.Press -> if (e.buttons.isSecondaryPressed || e.buttons.isPrimaryPressed && e.keyboardModifiers.isCtrlPressed) long?.let { e.changes.forEach { c -> c.consume() }; it() }
                    PointerEventType.Enter -> if (state.intValue == 0 || !platform.keyed) { state.intValue = 1; onFocus?.invoke(); if (e.changes.any { it.type == PointerType.Mouse }) grow(true) }
                    PointerEventType.Exit -> { if (state.intValue == 1) state.intValue = 0; grow(false) }
                } }
            }
        })
        .then(if (onLong == null) Modifier.clickable(null, indication = null, onClick = onClick) else Modifier.combinedClickable(null, indication = null, onLongClick = onLong, onClick = onClick))
}

/** A row with a mouse's way along it: dragged as a finger drags it, and an arrow at each end there is more at while the mouse is over it. */
@Composable
fun Sideways(state: androidx.compose.foundation.lazy.LazyListState, middle: Dp, content: @Composable () -> Unit) {
    val window = LocalStore.current.platform.hasWindow
    var over by remember { mutableStateOf(false) }; val scope = rememberCoroutineScope()
    // A computer's pointer is always a mouse's; elsewhere a finger passes over too, and only a mouse brings the arrows.
    Box(Modifier.mouseDrags(state).pointerInput(window) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(PointerEventPass.Initial); when (e.type) { PointerEventType.Enter, PointerEventType.Move -> over = window || e.changes.any { it.type == PointerType.Mouse }; PointerEventType.Exit -> over = false } } } }) {
        content()
        @Composable fun End(icon: ImageVector, at: Alignment, by: Float) = Box(Modifier.align(at).padding(horizontal = 10.dp).padding(top = middle).offset(y = (-22).dp)) {
            Box(Modifier.size(44.dp).background(Color(0xE6101216), androidx.compose.foundation.shape.CircleShape).pointerInput(Unit) { detectTapGestures { scope.launch { state.animateScrollBy(state.layoutInfo.viewportSize.width * by) } } }, Alignment.Center) { Icon(icon, 18.dp, Color.White) }
        }
        if (over && state.canScrollBackward) End(Icons.back, Alignment.TopStart, -.8f)
        if (over && state.canScrollForward) End(Icons.forward, Alignment.TopEnd, .8f)
    }
}

/** A mouse drags a row along as a finger does. Compose leaves a mouse only its wheel, and few wheels go sideways. */
@Composable
fun Modifier.mouseDrags(state: androidx.compose.foundation.gestures.ScrollableState): Modifier {
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val scope = rememberCoroutineScope()
    return pointerInput(state, rtl) {
        // Right to left, the row's start is at the right: the same pull goes the other way along it.
        val way = if (rtl) 1f else -1f
        awaitEachGesture {
            val down = awaitFirstDown(false)
            if (down.type != PointerType.Mouse) return@awaitEachGesture
            val speed = androidx.compose.ui.input.pointer.util.VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
            var pulled = 0f; var going = false
            while (true) {
                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                // Let go after a drag: it was no click.
                if (!c.pressed) { if (going) c.consume(); break }
                // Something in the row took the drag for itself (a channel being arranged): the row stays where it is.
                if (!going && c.isConsumed) break
                val by = c.position.x - c.previousPosition.x
                speed.addPosition(c.uptimeMillis, c.position)
                if (going) state.dispatchRawDelta(way * by)
                else { pulled += by; if (abs(pulled) > viewConfiguration.touchSlop) { going = true; state.dispatchRawDelta(way * pulled) } }
                if (going) c.consume()
            }
            if (going) {
                val v = way * speed.calculateVelocity().x
                scope.launch { state.scroll { var was = 0f; androidx.compose.animation.core.AnimationState(0f, v).animateDecay(androidx.compose.animation.core.exponentialDecay()) { scrollBy(value - was); was = value } } }
            }
        }
    }
}

/** Keeps [ahead] beyond each edge built, in the spare time between frames. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberAheadState(index: Int = 0, ahead: Dp = 420.dp, behind: Dp = 240.dp) =
    rememberLazyListState(cacheWindow = LazyLayoutCacheWindow(ahead, behind), initialFirstVisibleItemIndex = index)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberAheadGrid() = androidx.compose.foundation.lazy.grid.rememberLazyGridState(LazyLayoutCacheWindow(700.dp, 300.dp))

@Composable
fun Icon(v: ImageVector, size: Dp = 22.dp, tint: Color = Ink.ivory, modifier: Modifier = Modifier) =
    Image(rememberVectorPainter(v), null, (if ((v === Icons.back || v === Icons.forward || v === PlayerIcons.back) && androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl) modifier.scale(-1f, 1f) else modifier).size(size), colorFilter = ColorFilter.tint(tint))

private val arrivals = kotlinx.coroutines.sync.Mutex()

/**
 * A picture with round corners as one GPU operation: a rounded rectangle filled with the picture. Clipping instead costs a
 * layer per card, which is most of a frame on a small box. Loading is read while drawing, so a picture arriving composes nothing.
 */
@Composable
fun Poster(t: Title, w: Dp, h: Dp, modifier: Modifier = Modifier, url: String? = t.poster, radius: Dp = 10.dp, fallbackUrl: String? = null) {
    val context = LocalPlatformContext.current
    val density = LocalDensity.current
    // The picture, and the size it was fitted to.
    val shown = remember(url) { mutableStateOf<Pair<ShaderBrush, Size>?>(null) }
    val fade = remember(url) { mutableFloatStateOf(1f) }
    // No picture to be had (none given, or it wouldn't load twice): our own stands in, with the title's name.
    val missing = remember(url) { mutableStateOf(url == null) }
    val store = LocalStore.current
    val pw = with(density) { w.toPx() }; val ph = with(density) { h.toPx() }
    // A window that grows or shrinks changes them, too.
    LaunchedEffect(url, pw, ph, fallbackUrl) {
        if (url == null) return@LaunchedEffect
        if (shown.value != null) delay(180)
        val request = ImageRequest.Builder(context).poster(t, url).size(pw.toInt(), ph.toInt()).scale(Scale.FILL).lean().build()
        // A site that turns away many pictures at once often gives one a moment later: one more try.
        val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult
            ?: run {
                // An add-on can advertise a still before it has been published.
                val alternative = if (fallbackUrl != null && fallbackUrl != url)
                    ImageRequest.Builder(context).poster(t, fallbackUrl).size(pw.toInt(), ph.toInt()).scale(Scale.FILL).lean().build()
                else { delay(3_000); request }
                SingletonImageLoader.get(context).execute(alternative) as? SuccessResult
            }
            ?: run { if (shown.value == null) missing.value = true; return@LaunchedEffect }
        missing.value = false
        val image = result.image
        val bitmap = image.asSoftwareBitmap()
        val k = maxOf(pw / bitmap.width, ph / bitmap.height)
        val matrix = Matrix().apply { translate((pw - bitmap.width * k) / 2, (ph - bitmap.height * k) / 2); scale(k, k) }
        // One that was kept shows at once; one that comes late eases in, drawn with its own alpha and no layer.
        val late = result.dataSource != coil3.decode.DataSource.MEMORY_CACHE
        // 1: no fade. 2: pictures arrive one to a frame.
        val ease = late && !store.light && !Probe.on(1)
        if (late && Probe.on(2)) arrivals.withLock { withFrameNanos { } }
        if (ease && shown.value == null) fade.floatValue = 0f
        shown.value = ShaderBrush(pictureShader(bitmap, matrix)) to Size(pw, ph)
        if (ease) {
            val start = withFrameNanos { it }
            while (fade.floatValue < 1f) withFrameNanos { fade.floatValue = ((it - start) / 180_000_000f).coerceAtMost(1f) }
        }
    }
    val none = missing.value && shown.value == null
    Box(modifier.size(w, h).drawBehind {
        val r = CornerRadius(radius.toPx())
        val (brush, of) = shown.value ?: (null to size)
        val a = fade.floatValue
        if (none) drawRoundRect(placeholderBrush(t.name, size), cornerRadius = r)
        else if (brush == null || a < 1f) drawRoundRect(if (Ink.light) Ink.line else Ink.raised, cornerRadius = r)
        if (brush == null) {}
        else if (abs(of.width - size.width) < 1.5f && abs(of.height - size.height) < 1.5f) drawRoundRect(brush, cornerRadius = r, alpha = a)
        // Stretched, until it is fitted to this size.
        else { val x = size.width / of.width; val y = size.height / of.height; scale(x, y, Offset.Zero) { drawRoundRect(brush, size = of, cornerRadius = CornerRadius(r.x / x, r.y / y), alpha = a) } }
    }) { if (none) PosterStandIn(t.name, w, h) }
}

/** A soft two-colour wash, its colour picked by [name], so a row of titles without pictures isn't all one colour. */
private fun placeholderBrush(name: String, size: Size): Brush {
    val hue = ((name.hashCode() and 0x7fffffff) % 360).toFloat()
    val light = Ink.light
    val a = Color.hsl(hue, .38f, if (light) .82f else .24f)
    val b = Color.hsl((hue + 40f) % 360f, .42f, if (light) .70f else .14f)
    return Brush.linearGradient(listOf(a, b), Offset.Zero, Offset(size.width, size.height))
}

/** What stands in for a picture: the CineXDR+ mark, faint, and the title's name where there is room for it. */
@Composable
private fun PosterStandIn(name: String, w: Dp, h: Dp) {
    val light = Ink.light
    val ink = if (light) Color(0xFF0B0C0F) else Color(0xFFF5F1E8)
    val mark = remember(light) { markVector(ink.copy(alpha = .16f)) }
    val small = minOf(w, h)
    Box(Modifier.size(w, h)) {
        Image(rememberVectorPainter(mark), null, Modifier.align(if (h >= 90.dp) Alignment.TopStart else Alignment.Center)
            .padding(if (h >= 90.dp) small * .1f else 0.dp).size(small * if (h >= 90.dp) .32f else .5f))
        if (h >= 90.dp && w >= 60.dp && name.isNotBlank()) Txt(
            name, LocalType.current.label.copy(color = ink.copy(alpha = .9f), fontWeight = FontWeight.Bold),
            Modifier.align(Alignment.BottomStart).padding(horizontal = small * .09f, vertical = small * .1f), if (h >= 180.dp) 4 else 3,
        )
    }
}

/** The Cinema design's posters have a fine light edge, so a dark one stands clear of a dark page. */
private fun Modifier.posterEdge(): Modifier = if (!Ink.cinema) this else drawWithContent {
    drawContent()
    val w = 1.dp.toPx()
    drawRoundRect((if (Ink.light) Color.Black else Color.White).copy(alpha = .11f), Offset(w / 2, w / 2), Size(size.width - w, size.height - w), CornerRadius(Ink.round.toPx()), Stroke(w))
}

/** What a row is called; in the Cinema design a mark of the accent stands before it. */
@Composable
fun RowName(name: String, modifier: Modifier = Modifier) {
    val type = LocalType.current
    if (!Ink.cinema) Txt(name, type.row, modifier)
    else Row(modifier, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Box(Modifier.size(4.dp, 18.dp).background(Ink.pandan, androidx.compose.foundation.shape.CircleShape))
        Txt(name, type.row.copy(fontSize = type.row.fontSize * 1.12f), Modifier.weight(1f, fill = false))
    }
}

/** A word on a picture's corner; amber for a copy filmed in a cinema. */
@Composable
private fun Tag(text: String, modifier: Modifier, warn: Boolean = false) = Txt(
    text, LocalType.current.small.copy(color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = .4.sp),
    modifier.padding(6.dp).drawBehind { drawRoundRect(if (warn) Color(0xE6B26A00) else Color(0xBF000000), cornerRadius = CornerRadius(6.dp.toPx())) }.padding(horizontal = 6.dp, vertical = 2.dp),
)

@Composable
fun PosterCard(t: Title, w: Dp, modifier: Modifier = Modifier, progress: Float? = null, onFocus: (() -> Unit)? = null, onLong: (() -> Unit)? = null, note: String? = null, /** Height over width. */ tall: Float = 1.5f, /** Whether a held one offers My list and Save to. */ keep: Boolean = true, onClick: () -> Unit) {
    val type = LocalType.current
    val store = LocalStore.current; val prefs = store.prefs; val names = prefs.names
    // Held, it lifts out of its row (see Lift.kt), unless the page has something else for a long press.
    val lifter = LocalLifter.current
    val at = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
    val back = remember { FocusRequester() }
    val open by rememberUpdatedState(onClick)
    val hold = onLong ?: lifter?.let { l -> { at[0]?.takeIf { it.isAttached }?.let { c -> l.now = Lift(t, c.boundsInRoot(), { open() }, keep, back, at) }; Unit } }
    // Pressed, it gives (see pressable); under the mouse or a remote, it grows a little, and its name beneath moves down with it.
    val grown = remember { androidx.compose.animation.core.Animatable(0f) }
    Column(modifier.arrives().width(w)) {
        Box(Modifier.onPlaced { at[0] = it }.graphicsLayer { alpha = if (lifter?.now?.token === at) 0f else 1f }
            .pointerInput(t.key) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false); store.warm(t) } }
            .focusRequester(back).pressable(Ink.round, onFocus = onFocus, onLong = hold, grows = true, grown = grown, onClick = onClick).posterEdge()) {
            Poster(t, w, w * tall, radius = Ink.round)
            if (prefs.tags) {
                dubTag(t.dub)?.let { Tag(it, Modifier.align(Alignment.TopStart)) }
                qualityTag(t.quality)?.let { Tag(it, Modifier.align(Alignment.TopEnd), warn = "CAM" in it) }
            }
            if (names == Names.On) Txt(t.name, type.small.copy(color = Color.White), Modifier.align(Alignment.BottomStart).width(w).drawBehind {
                drawRoundRect(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))), Offset(0f, -18.dp.toPx()), Size(size.width, size.height + 18.dp.toPx()), CornerRadius(Ink.round.toPx()))
            }.padding(start = 9.dp, end = 9.dp, top = 6.dp, bottom = 9.dp), 2)
            if (progress != null) Box(Modifier.align(Alignment.BottomStart).padding(8.dp).width(w - 16.dp).height(4.dp).drawWithContent {
                val r = CornerRadius(size.height / 2)
                drawRoundRect(Color(0xCC000000), cornerRadius = r)
                drawRoundRect(Ink.pandan, size = Size(size.width * progress, size.height), cornerRadius = r)
            })
        }
        if (names == Names.Below || note != null) Column(Modifier.graphicsLayer {
            // The poster grows from its middle: half its growth below it, and a little more for the ring.
            translationY = grown.value * ((w * tall).toPx() * .03f + 4.dp.toPx())
        }) {
            if (names == Names.Below) Txt(t.name, type.small.copy(color = Ink.ivory), Modifier.padding(top = 9.dp))
            if (note != null) Txt(note, type.small)
        }
    }
}

enum class Look { Primary, Plain, Quiet }

@Composable
fun Button(text: String, icon: ImageVector? = null, look: Look = Look.Plain, modifier: Modifier = Modifier, enabled: Boolean = true, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val type = LocalType.current
    // Disabled keeps the focus: a remote waiting on it is not thrown elsewhere when it wakes.
    val fg = if (!enabled) Ink.mute else if (look == Look.Primary) Ink.on else Ink.ivory
    Row(
        modifier.pressable(24.dp, if (look == Look.Primary) Ink.ivory else Ink.pandan, onLong = onLong?.let { l -> { if (enabled) l() } }, onClick = { if (enabled) onClick() })
            .background(if (!enabled) Ink.line else when (look) { Look.Primary -> Ink.pandan; Look.Plain -> Ink.raised; Look.Quiet -> Color.Transparent }, RoundedCornerShape(24.dp))
            .height(46.dp).padding(horizontal = 20.dp),
        Arrangement.spacedBy(9.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, 18.dp, fg)
        if (text.isNotEmpty()) Txt(text, type.label.copy(color = fg))
    }
}

/** Beside the page; on a phone held upright, up from its edge. */
@Composable
fun BoxScope.panel(width: Dp, tall: Float): Modifier = if (LocalWide.current) Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(width) else Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(tall)

/** How far [list]'s first thing has gone, between [from] and [to] of it: 0 to 1. */
private fun gone(list: androidx.compose.foundation.lazy.LazyListState, from: Float, to: Float) = if (list.firstVisibleItemIndex > 0) 1f else ((list.firstVisibleItemScrollOffset - from) / (to - from)).coerceIn(0f, 1f)
/** Beneath what stays at the top: what scrolls goes dark there, the further the darker, and softly at its edge. */
fun Modifier.headShade(list: androidx.compose.foundation.lazy.LazyListState, from: Dp, to: Dp) = drawBehind {
    val a = gone(list, from.toPx(), to.toPx())
    if (a > 0f) { val h = size.height + 26.dp.toPx(); drawRect(Brush.verticalGradient(0f to Ink.base.copy(alpha = .98f * a), size.height / h to Ink.base.copy(alpha = .96f * a), 1f to Ink.base.copy(alpha = 0f), endY = h), size = Size(size.width, h)) }
}
/** Goes as it is scrolled away. */
fun Modifier.fadesAway(list: androidx.compose.foundation.lazy.LazyListState, by: Dp) = graphicsLayer { alpha = 1f - gone(list, 0f, by.toPx()) }
/** What stays at the top of a list on a phone. Once it is dark, what lies beneath isn't pressed through it. */
@Composable
fun HeadBar(list: androidx.compose.foundation.lazy.LazyListState, edge: Dp, content: @Composable RowScope.() -> Unit) {
    val solid by remember(list) { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 300 } }
    Row(Modifier.fillMaxWidth().headShade(list, 30.dp, 300.dp).then(if (solid) Modifier.pointerInput(Unit) { detectTapGestures { } } else Modifier).clearOfTop().padding(start = edge, end = edge, top = 10.dp, bottom = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically, content)
}
/** The way back, staying where it is over [list]; [end] (given its modifier) across from it, at its height. */
@Composable
fun BackBar(nav: Nav, list: androidx.compose.foundation.lazy.LazyListState, end: @Composable (Modifier) -> Unit = {}) {
    if (LocalStore.current.platform.isTv) return
    val side = if (LocalWide.current) 8.dp else 14.dp
    Box(Modifier.fillMaxWidth().headShade(list, 20.dp, 200.dp)) {
        BackKey(nav, Modifier.clearOfTop().padding(start = side, top = 12.dp, bottom = 4.dp))
        end(Modifier.align(Alignment.TopEnd).clearOfTop().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End)).padding(end = side, top = 12.dp, bottom = 4.dp))
    }
}

/** Back, where there is no remote or key for it. Clear of the side a phone on its side has its camera and rounded corner on:
 *  there, it sat half off the glass, and was hard to press. */
@Composable
fun BackKey(nav: Nav, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    if (!LocalStore.current.platform.isTv) Box(modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start)).pressable(20.dp) { onBack?.invoke() ?: nav.pop() }.size(40.dp).background(Ink.raised, RoundedCornerShape(20.dp)), Alignment.Center) { Icon(Icons.back, 18.dp, Ink.ivory) }
}

/** What a page is called, with the way back. */
@Composable
fun PageName(text: String, nav: Nav, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) =
    Row(modifier, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { BackKey(nav, onBack = onBack); Txt(text, LocalType.current.hero, maxLines = 2) }

@Composable
fun Chip(text: String, selected: Boolean, modifier: Modifier = Modifier, onLong: (() -> Unit)? = null, icon: ImageVector? = null, iconTint: Color? = null, onClick: () -> Unit) {
    val type = LocalType.current
    Row(
        modifier.pressable(18.dp, onLong = onLong, onClick = onClick).background(if (selected) Ink.ivory else Ink.raised, RoundedCornerShape(18.dp)).height(36.dp).padding(start = if (icon != null) 12.dp else 15.dp, end = 15.dp),
        Arrangement.spacedBy(7.dp), Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, 15.dp, iconTint ?: if (selected) Ink.base else Ink.ivory)
        Txt(text, type.small.copy(color = if (selected) Ink.base else Ink.ivory))
    }
}

/** Enter opens the keyboard's action; up and down leave the field on a remote. */
@Composable
fun Field(text: TextFieldState, hint: String, modifier: Modifier = Modifier, action: ImeAction = ImeAction.Search, numeric: Boolean = false, most: Int = 5, hidden: Boolean = false, icon: ImageVector? = null, onClear: (() -> Unit)? = null, onPress: (() -> Unit)? = null, ground: Color = Ink.raised, /** Examples the empty field goes through after its hint, one at a time, as a ticker. */ ticker: List<String> = emptyList(),
    /** Where Down goes, where the next row's place isn't found by looking below (a row of chips that scrolls). */ down: FocusRequester? = null, onSubmit: () -> Unit) {
    val type = LocalType.current
    val focus = LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    // On a remote, passing over a field must not bring the keyboard: OK does.
    val tv = LocalStore.current.platform.isTv
    var on by remember { mutableStateOf(false) }
    // The field owns its text: a slow box can't put an older text back over newer keystrokes.
    // The system's keyboard comes to a field that takes text in: on a remote that begins with OK.
    var wanted by remember { mutableStateOf(false) }; var found by remember { mutableStateOf("") }
    val up = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    fun open() { onPress?.invoke(); wanted = true; keyboard?.show() }
    val me = remember { FocusRequester() }; val cross = remember { FocusRequester() }
    // Right after the last letter goes on, to the cross where there is one, and nothing else does: it isn't a stop on the way down.
    var reach by remember { mutableStateOf(false) }; var onCross by remember { mutableStateOf(false) }
    BasicTextField(
        text,
        modifier.focusRequester(me).then(if (!tv) Modifier else Modifier.pointerInput(Unit) {
            // A click on a television: the keyboard, as OK brings it. A remote's passing over brings none.
            awaitEachGesture { awaitFirstDown(false, PointerEventPass.Initial); if (waitForUpOrCancellation(PointerEventPass.Initial) != null) { runCatching { me.requestFocus() }; open() } }
        }).then(if (onPress != null) Modifier.pointerInput(Unit) { awaitEachGesture { awaitFirstDown(false, PointerEventPass.Initial); onPress() } } else Modifier).onFocusChanged { if (it.isFocused && !on) found = text.text.toString(); if (!it.isFocused) wanted = false; on = it.isFocused }.onPreviewKeyEvent { e ->
            if (onCross && (e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter)) false
            else if (e.type != KeyEventType.KeyDown) false else when (e.key) {
                Key.DirectionLeft -> if (onCross) { me.requestFocus(); true } else false
                Key.DirectionRight -> if (onCross) true else if (text.selection.end < text.text.length) false else if (onClear != null && text.text.isNotEmpty()) { reach = true; cross.requestFocus(); true } else focus.moveFocus(FocusDirection.Right)
                // Taken even where there is nowhere to go: the cursor would jump to the start.
                Key.DirectionDown -> { if (down == null || !runCatching { down.requestFocus() }.getOrDefault(false)) focus.moveFocus(FocusDirection.Down); true }
                Key.DirectionUp -> { focus.moveFocus(FocusDirection.Up); true }
                Key.DirectionCenter, Key.ButtonA -> { open(); true }
                // Many remotes' OK is an Enter. One pressed on a box as it was found opens the keyboard; after typing it is done.
                Key.Enter, Key.NumPadEnter -> { if (tv && !up && text.text.toString() == found) open() else { found = text.text.toString(); onSubmit() }; true }
                else -> false
            }
        },
        inputTransformation = if (numeric) InputTransformation.maxLength(most).then { if (!asCharSequence().all { it.isDigit() }) revertAllChanges() } else null,
        // Dots, but for while it is typed into.
        outputTransformation = if (hidden && !on) OutputTransformation { replace(0, length, "•".repeat(length)) } else null,
        textStyle = type.label.copy(fontSize = type.row.fontSize), lineLimits = TextFieldLineLimits.SingleLine, cursorBrush = SolidColor(Ink.pandan),
        keyboardOptions = KeyboardOptions(keyboardType = if (numeric) androidx.compose.ui.text.input.KeyboardType.Number else androidx.compose.ui.text.input.KeyboardType.Text, imeAction = action, showKeyboardOnFocus = !tv || wanted),
        onKeyboardAction = { keyboard?.hide(); onSubmit() },
        decorator = { inner ->
            Row(Modifier.height(54.dp).background(ground, RoundedCornerShape(27.dp)).border(2.dp, if (on) Ink.pandan else if (icon != null) Ink.line else Color.Transparent, RoundedCornerShape(27.dp)).padding(horizontal = 22.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                if (icon != null) Icon(icon, 20.dp, Ink.mute)
                Box(Modifier.weight(1f), Alignment.CenterStart) {
                    if (text.text.isEmpty()) { if (ticker.isEmpty()) Txt(hint, type.label.copy(color = Ink.mute)) else Ticker(listOf(hint) + ticker) }
                    inner()
                }
                if (onClear != null && text.text.isNotEmpty()) Box(
                    Modifier.focusRequester(cross).onFocusChanged { onCross = it.isFocused; if (!it.isFocused) reach = false }.focusProperties { canFocus = reach }.pressable(18.dp) { me.requestFocus(); onClear() }.size(36.dp), Alignment.Center,
                ) { Icon(Icons.close, 17.dp, Ink.mute) }
            }
        },
    )
}

@Composable
fun Meta(t: Title, minutes: Int? = null, modifier: Modifier = Modifier, /** Its age rating, in a box of its own. */ rating: String? = null) {
    val type = LocalType.current
    val parts = listOfNotNull(
        t.year?.toString(), t.type?.let { typeName(it) }, minutes?.takeIf { it > 0 }?.let { if (it >= 60) "${it / 60}h ${it % 60}m" else "${it}m" },
        qualityTag(t.quality), dubTag(t.dub), t.source.substringAfter('/').takeUnless { t.explored },
    )
    Row(modifier, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        t.score?.let { Txt("★ ${(it * 10).toInt() / 10.0}", type.small.copy(color = Ink.pandan)) }
        rating?.let { Txt(it, type.small.copy(color = Ink.ivory.copy(alpha = .86f)), Modifier.border(1.dp, Ink.ivory.copy(alpha = .45f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp)) }
        Txt(parts.joinToString("   "), type.small.copy(color = Ink.ivory.copy(alpha = .72f)))
    }
}

fun typeName(t: String) = when (t) {
    "TvSeries" -> tr("Series"); "AsianDrama" -> tr("Drama"); "AnimeMovie" -> tr("Anime film"); "OVA" -> "OVA"; "Live" -> tr("Live"); "Anime" -> tr("Anime"); "Movie" -> tr("Movie"); "Cartoon" -> tr("Cartoon"); "Documentary" -> tr("Documentary"); "Manga" -> tr("Manga"); "Novel" -> tr("Novel"); else -> t
}

/** How wide a poster is: a computer is looked at from nearer than a TV, but its window is measured in more and smaller points. */
@Composable
fun cardWidth(row: Boolean = false, /** The one source whose titles these are, for its own size. */ source: String? = null): Dp =
    (if (LocalStore.current.platform.hasWindow) (if (LocalWide.current) 180.dp else 136.dp) else if (row && !LocalWide.current) 118.dp else 112.dp) * (LocalStore.current.prefs.posterSize / 100f) * sourceScale(source)

/** How big a source's posters are beside the others' ([Prefs.posterSizes]). */
@Composable
fun sourceScale(source: String?): Float = source?.let { LocalStore.current.prefs.posterSizes[it] }?.let { it / 100f } ?: 1f

/** The sizes posters can be, in hundredths. */
val posterSizes = listOf(70, 80, 90, 100, 115, 130, 150)

/** Whether a picture is wider than tall, by its address: once known, a row is laid out right from its first frame. */
object Shapes {
    val wide = androidx.compose.runtime.snapshots.SnapshotStateMap<String, Boolean>()
    /** A row's pictures are as wide as its first one is, as SkyStream has it; a channel's are wide until it is known. */
    @Composable fun of(first: Title?): Boolean {
        val url = first?.poster ?: return false
        val context = LocalPlatformContext.current
        LaunchedEffect(url) {
            if (url in wide) return@LaunchedEffect
            val r = SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).poster(first, url).size(64, 64).scale(Scale.FIT).memoryCacheKey("shape:$url").build()) as? SuccessResult ?: return@LaunchedEffect
            if (wide.size > 3000) wide.clear()
            wide[url] = r.image.width > r.image.height * 1.05f
        }
        return wide[url] ?: (first.type == "Live")
    }
}
/** As wide as a poster is tall, near enough. */
fun wideCard(w: Dp) = w * 1.55f

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TitleRow(name: String, items: List<Title>, cardW: Dp, edge: Dp, onFocus: (Title) -> Unit, first: FocusRequester? = null, progress: ((Title) -> Float?)? = null, back: Pair<String?, FocusRequester>? = null, pager: Pager? = null, note: ((Title) -> String?)? = null, onLong: ((Title) -> Unit)? = null, onAll: (() -> Unit)? = null, onOpen: (Title) -> Unit) {
    val type = LocalType.current
    val state = rememberAheadState()
    // The next page is asked for before the end comes into view.
    if (pager != null) LaunchedEffect(state, pager) {
        snapshotFlow { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) to pager.items.size }.collect { (last, size) -> if (pager.failed == null && last >= size - 5) pager.next() }
    }
    // A row seen for the first time on its page comes in as a wave of its own.
    Arrives(on = { it?.first(name) == true }) {
    Column(Modifier.padding(bottom = 22.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, bottom = 10.dp).height(32.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            RowName(said(name), Modifier.weight(1f))
            // At the right edge, so a remote moving up and down the rows passes it by.
            if (onAll != null && Ink.cinema) { val more = tr("View more"); Box(Modifier.semantics { contentDescription = more }.pressable(16.dp, onClick = onAll).size(32.dp).background(Ink.raised, androidx.compose.foundation.shape.CircleShape), Alignment.Center) { Icon(Icons.forward, 15.dp) } }
            else if (onAll != null) Row(Modifier.pressable(16.dp, onClick = onAll).padding(horizontal = 10.dp, vertical = 6.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) { Txt(tr("View more"), type.small); Icon(Icons.forward, 14.dp, Ink.mute) }
        }
        // A row of one source's titles is as big as that source's are.
        val one = items.firstOrNull()?.source?.takeIf { s -> items.all { it.source == s } }; val cardW = cardW * sourceScale(one)
        val across = Shapes.of(items.firstOrNull()); val w = if (across) wideCard(cardW) else cardW; val tall = if (across) .5625f else 1.5f
        Sideways(state, cardW * .75f) { Margins(edge, edge) { LazyRow(
            Modifier.focusRestorer(first ?: FocusRequester.Default).focusGroup(), state,
            contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(items.size, key = { items[it].url }, contentType = { 0 }) { i ->
                val t = items[i]
                PosterCard(t, w, (if (i == 0 && first != null) Modifier.focusRequester(first) else Modifier).then(if (back != null && back.first == name + t.key) Modifier.focusRequester(back.second) else Modifier), progress?.invoke(t), { onFocus(t) }, onLong?.let { { it(t) } }, note?.invoke(t), tall) { onOpen(t) }
            }
            if (pager != null && pager.more) item(key = " more", contentType = 1) { Bone(Modifier.size(w, w * tall), Ink.round) }
        } } }
    }
    }
}

@Composable
fun Busy(modifier: Modifier = Modifier, on: Color = Ink.pandan, width: Dp = 54.dp, blob: Dp = 26.dp) {
    // A blob that turns and changes shape, one to the next; the only animation that runs while waiting.
    // Drawn as big as the smaller side of its box allows, so a caller's size(18.dp) makes it small.
    val phase = androidx.compose.animation.core.rememberInfiniteTransition().animateFloat(
        0f, BLOBS.size.toFloat(), androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(BLOBS.size * 700, easing = androidx.compose.animation.core.LinearEasing)),
    )
    val path = remember { Path() }
    Canvas(modifier.size(width, blob)) {
        val p = phase.value; val k = p.toInt() % BLOBS.size; val f = p - p.toInt()
        // Each shape holds a moment, then turns into the next, easing in and out.
        val m = ((f - .35f) / .65f).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
        val from = BLOBS[k]; val to = BLOBS[(k + 1) % BLOBS.size]
        val turn = (p * 40f + (k + m) * 90f) * (PI / 180).toFloat()
        val r = minOf(size.width, size.height) / 2; val c = center
        path.reset()
        val steps = 96
        for (i in 0..steps) {
            val a = i * 2 * PI.toFloat() / steps
            val d = from.at(a) * (1 - m) + to.at(a) * m
            val x = c.x + r * d * cos(a + turn); val y = c.y + r * d * sin(a + turn)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        drawPath(path, on)
    }
}

/** The shapes [Busy] goes through: [lobes] bumps around it, [depth] how deep. Never more than 1 from the middle. */
private class Blob(val lobes: Int, val depth: Float) {
    fun at(a: Float) = (1 + depth * cos(lobes * a)) / (1 + abs(depth))
}
private val BLOBS = listOf(Blob(10, .09f), Blob(9, .12f), Blob(5, .07f), Blob(2, .28f), Blob(8, .06f), Blob(4, .16f), Blob(2, .14f))

/** A placeholder where something will be. Still on small boxes; elsewhere it breathes, redrawn and never recomposed. */
@Composable
fun Bone(modifier: Modifier, radius: Dp = 8.dp) {
    val still = LocalStore.current.light
    val glow = if (still) null else androidx.compose.animation.core.rememberInfiniteTransition().animateFloat(
        .55f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(900), androidx.compose.animation.core.RepeatMode.Reverse),
    )
    Box(modifier.drawBehind { drawRoundRect(Ink.line.copy(alpha = .75f * (glow?.value ?: .8f)), cornerRadius = CornerRadius(radius.toPx())) })
}

@Composable
/** A title's cast; [onPerson], where given, opens what else one of them was in. */
fun CastRow(people: List<Person>, of: Title, edge: Dp, onPerson: ((Person) -> Unit)? = null) {
    val type = LocalType.current
    Column(Modifier.padding(bottom = 26.dp)) {
        Txt(if (of.source == ANILIST) tr("Characters") else if (of.read) tr("Made by") else tr("Cast"), type.row, Modifier.padding(start = edge, bottom = 14.dp))
        Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            items(people.size, key = { people[it].name }, contentType = { 0 }) { i ->
                val p = people[i]
                Column(Modifier.width(84.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(if (onPerson != null) Modifier.pressable(42.dp, grows = true) { onPerson(p) } else Modifier, Alignment.Center) {
                        Poster(of, 84.dp, 84.dp, url = p.picture, radius = 42.dp)
                        if (p.picture == null) Txt(p.name.take(1).uppercase(), type.title.copy(color = Ink.mute))
                    }
                    Txt(p.name, type.small.copy(color = Ink.ivory), Modifier.padding(top = 9.dp))
                    p.role?.let { Txt(it, type.small, Modifier.padding(top = 2.dp)) }
                }
            }
        } }
    }
}

/** A source's logo, or its first letter. */
@Composable
fun Logo(url: String?, name: String, size: Dp) {
    val blank = remember(name) { Title(name, "", "") }
    Box(contentAlignment = Alignment.Center) {
        Poster(blank, size, size, url = url, radius = size / 4)
        if (url == null) Txt(name.take(1).uppercase(), LocalType.current.row.copy(color = Ink.pandan))
    }
}

/** Where a person stopped: the episode's own picture (or, [posters], the title's poster), how far, and what is next. */
@Composable
fun WatchCard(p: Progress, w: Dp, now: Long, modifier: Modifier = Modifier, onFocus: () -> Unit, onLong: () -> Unit, posters: Boolean = false, /** Wide, the title's own picture before the episode's. */ backdrops: Boolean = false, onClick: () -> Unit) {
    val type = LocalType.current
    val h = if (posters) w * 1.5f else w * .5625f
    // A channel has no place to come back to: it is on now.
    val live = p.title.type == "Live"
    val part = if (!live && p.durationMs > 0) (p.positionMs.toFloat() / p.durationMs).coerceIn(0f, 1f) else 0f
    // Under the mouse or a remote it grows a little, as a poster does, and the words beneath move down with it.
    val grown = remember { androidx.compose.animation.core.Animatable(0f) }
    Column(modifier.width(w)) {
        Box(Modifier.pressable(if (Ink.cinema) Ink.round else 12.dp, onFocus = onFocus, onLong = onLong, grows = true, grown = grown, onClick = onClick).posterEdge()) {
            // A poster is tall: the episode's wide picture would be cut to a strip of it.
            Poster(p.title, w, h, url = if (posters) p.title.poster ?: p.art else if (backdrops) p.backdrop ?: p.art ?: p.title.poster else p.art ?: p.title.poster, radius = if (Ink.cinema) Ink.round else if (posters) 10.dp else 12.dp)
            // On a narrow poster it keeps within it, a long word cut rather than over the edge.
            if (p.newEpisode || p.caughtUp) Box(
                Modifier.align(Alignment.TopStart).padding(if (posters) 6.dp else 8.dp).widthIn(max = w - if (posters) 12.dp else 16.dp).background(if (p.newEpisode) Ink.pandan else Color(0xD9000000), RoundedCornerShape(9.dp)).padding(horizontal = if (posters) 7.dp else 9.dp, vertical = 4.dp),
            ) { Txt(if (p.newEpisode) tr("New episode") else tr("Caught up"), type.small.copy(color = if (p.newEpisode) Ink.on else Color.White)) }
            if (part > 0f && !p.caughtUp) Box(Modifier.align(Alignment.BottomStart).padding(9.dp).size(w - 18.dp, 4.dp).drawBehind {
                val r = CornerRadius(size.height / 2)
                drawRoundRect(Color(0xB3000000), cornerRadius = r); drawRoundRect(Ink.pandan, size = Size(size.width * part, size.height), cornerRadius = r)
            })
        }
        Column(Modifier.graphicsLayer { translationY = grown.value * (h.toPx() * .03f + 4.dp.toPx()) }) {
        Txt(p.title.name, type.small.copy(color = Ink.ivory), Modifier.padding(top = 9.dp))
        val left = (p.durationMs - p.positionMs) / 60_000
        // A manga's place is in pages read, of pages.
        val reading = p.title.read
        // A manga's place: its chapter by number (names run long), and the page; the page first where the chapter has only a name.
        // A novel's: how much of the chapter is read.
        val page = if (reading && part > 0f && !p.caughtUp && p.positionMs < p.durationMs) (if (p.title.type == NovelParts.KIND) tr("{1}% read", p.positionMs * 100 / p.durationMs) else tr("Page {1} of {2}", p.positionMs, p.durationMs)) else null
        val line = if (reading) (p.number?.let { listOfNotNull(tr("Chapter {1}", it), page) } ?: listOfNotNull(page, p.episode?.takeIf { it != p.title.name }))
            .ifEmpty { listOfNotNull(if (!p.caughtUp && !p.newEpisode) tr("Up next") else null) }
            else listOfNotNull(place(p.season, p.number) ?: p.episode?.takeIf { it != p.title.name }, if (part > 0f && !p.caughtUp && left > 0) tr("{1} min left", left) else if (!p.caughtUp && !p.newEpisode && part == 0f) tr("Up next") else null)
        if (live) Box(Modifier.padding(top = 4.dp).background(Color(0x33FF3B30), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp)) { Txt(tr("Live").uppercase(), type.small.copy(color = Color(0xFFFF453A), fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, letterSpacing = androidx.compose.ui.unit.TextUnit(.5f, androidx.compose.ui.unit.TextUnitType.Sp))) }
        // Under a poster there is room for little across: where it is, then how much is left, each a line.
        else if (posters) line.forEach { Txt(it, type.small, Modifier.padding(top = 1.dp)) }
        else Txt(line.joinToString("  ·  "), type.small, Modifier.padding(top = 1.dp))
        }
    }
}

/** The status bar where it shows, and a camera's notch, as room inside a list: what scrolls slides under rather than being cut. */
@Composable
fun barHeight(): Dp = LocalStore.current.platform.topBar + WindowInsets.statusBars.union(WindowInsets.displayCutout).asPaddingValues().calculateTopPadding()
@Composable
fun Modifier.clearOfTop() = padding(top = LocalStore.current.platform.topBar).windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top))

/** Scrolls what takes the focus to inside the page's margins, not only just onto the screen. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Margins(before: Dp, after: Dp, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val spec = remember(before, after, density) {
        val a = with(density) { before.toPx() }; val b = with(density) { after.toPx() }
        object : androidx.compose.foundation.gestures.BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = when {
                // Bigger than the room between the margins: its start matters.
                size > containerSize - a - b -> if (offset in 0f..a) 0f else offset - minOf(a, maxOf(0f, containerSize - size))
                offset < a -> offset - a
                offset + size > containerSize - b -> offset + size - (containerSize - b)
                else -> 0f
            }
        }
    }
    CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides spec, content = content)
}

/** A category of a source: what it is about as a small coloured picture, its name beside it. [label] is the source's own word, for the picture. */
@Composable
fun CategoryTile(name: String, label: String = name, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val type = LocalType.current
    val mark = remember(label, Labels.meant) { markOf(label) }
    val round = RoundedCornerShape(if (Ink.cinema) 28.dp else 16.dp); val badge = RoundedCornerShape(if (Ink.cinema) 19.dp else 11.dp)
    // As wide as its name: names run from two characters to three words.
    Row(modifier.pressable(16.dp, onClick = onClick).height(56.dp).widthIn(min = 120.dp)
        .background(Ink.raised, round)
        .background(Brush.horizontalGradient(listOf(mark.hue.copy(alpha = if (Ink.light) .10f else .16f), Color.Transparent)), round)
        .border(1.dp, Ink.line, round).padding(start = 9.dp, end = 20.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Box(Modifier.size(38.dp).background(Brush.linearGradient(listOf(lerp(mark.hue, Color.White, .18f), lerp(mark.hue, Color.Black, .28f))), badge)
            .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = .32f), Color.White.copy(alpha = .04f))), badge), Alignment.Center) {
            Icon(mark.icon, 20.dp, Color.White)
        }
        Txt(name, type.label)
    }
}

/** A panel that comes in from the side, or from below on a phone held upright, and goes back the same way; what is behind it darkens softly. [content] puts the slide on the panel itself. */
@Composable
fun <T : Any> BoxScope.Slides(value: T?, content: @Composable BoxScope.(T, Modifier) -> Unit) {
    // What it showed stays while it goes.
    var last by remember { mutableStateOf(value) }
    if (value != null) last = value
    val wide = LocalWide.current
    androidx.compose.animation.AnimatedVisibility(value != null, Modifier.matchParentSize(), enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)), exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(200))) {
        val slide = Modifier.animateEnterExit(
            enter = if (wide) androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(260, easing = androidx.compose.animation.core.FastOutSlowInEasing)) { it } else androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(280, easing = androidx.compose.animation.core.FastOutSlowInEasing)) { it },
            exit = if (wide) androidx.compose.animation.slideOutHorizontally(androidx.compose.animation.core.tween(200)) { it } else androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(220)) { it },
        )
        Box(Modifier.fillMaxSize()) { last?.let { content(it, slide) } }
    }
}

/**
 * A drawer: beside the page, or up from the bottom of a phone held upright. Put it in [Slides] and give it the slide.
 * On a phone it has a handle: held by it, it follows the finger exactly; let go, it springs back, or goes on down from
 * there and only then closes (closing at once while it sprang back jerked it). With [grows] it also goes up to the whole
 * screen, as it does for the keyboard. [fit]: only as tall as what it holds, up to [tall] of the screen.
 */
@Composable
fun BoxScope.Drawer(
    close: () -> Unit, slide: Modifier, width: Dp, tall: Float = .8f, fit: Boolean = false, grows: Boolean = false,
    ground: Color = Ink.panel, edge: Color? = null, scrim: Color = Color(0x99000000), outside: (() -> Unit)? = close, modifier: Modifier = Modifier, arrangement: Arrangement.Vertical = Arrangement.Top,
    content: @Composable ColumnScope.() -> Unit,
) {
    val wide = LocalWide.current
    Box(Modifier.fillMaxSize().background(scrim).clickable(null, null) { outside?.invoke() }.focusProperties { canFocus = false })
    val shape = if (wide) RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp) else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    var full by remember { mutableStateOf(false) }
    val typing = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
    val pull = remember { androidx.compose.animation.core.Animatable(0f) }
    val moves = rememberCoroutineScope()
    var tallPx by remember { mutableIntStateOf(0) }
    val high by androidx.compose.animation.core.animateFloatAsState(if (grows && (full || typing)) 1f else tall)
    val place = if (wide) Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(width)
        else Modifier.align(Alignment.BottomCenter).fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top)).padding(top = 36.dp).fillMaxHeight(high)
            .then(if (fit) Modifier.wrapContentHeight(Alignment.Bottom) else Modifier).onSizeChanged { tallPx = it.height }.offset { androidx.compose.ui.unit.IntOffset(0, pull.value.coerceAtLeast(0f).toInt()) }
    Column(
        place.then(slide).background(ground, shape).then(if (edge != null) Modifier.border(1.dp, edge, shape) else Modifier).pointerInput(Unit) { detectTapGestures { } }
            .then(if (wide) Modifier.clearOfTop().padding(top = 20.dp) else Modifier).navigationBarsPadding().imePadding().then(modifier).keepsFocus(), arrangement,
    ) {
        if (!wide) Box(Modifier.fillMaxWidth().height(28.dp).pointerInput(Unit) {
            val far = 110.dp.toPx(); val up = 60.dp.toPx()
            detectVerticalDragGestures(
                onDragEnd = {
                    val at = pull.value
                    moves.launch {
                        if (at > far) { pull.animateTo(tallPx.toFloat().coerceAtLeast(at), androidx.compose.animation.core.tween(160)); close(); return@launch }
                        if (grows) { if (at < -up) full = true else if (full && at > up) full = false }
                        pull.animateTo(0f, androidx.compose.animation.core.spring())
                    }
                },
                onDragCancel = { moves.launch { pull.animateTo(0f, androidx.compose.animation.core.spring()) } },
            ) { c, by -> c.consume(); moves.launch { pull.snapTo(pull.value + by) } }
        }, Alignment.Center) { Box(Modifier.size(40.dp, 5.dp).background(Color(0x59FFFFFF), RoundedCornerShape(3.dp))) }
        content()
    }
}

/** How much of a list, a grid or a page is in view (0..1), how far along it is (0..1), and how many pixels it goes past its window; null where it all fits. */
internal class Along(val seen: Float, val at: Float, val past: Float)

/** Rows may differ in height, so a list's or a grid's whole is reckoned from those in view. */
internal fun reachOf(state: androidx.compose.foundation.gestures.ScrollableState): Along? {
    if (!(state.canScrollForward || state.canScrollBackward)) return null
    fun of(view: Float, whole: Float, done: Float) = (whole - view).takeIf { view > 0f && it > 1f }?.let { Along((view / whole).coerceIn(.06f, 1f), (done / it).coerceIn(0f, 1f), it) }
    return when (state) {
        is ScrollState -> of(state.viewportSize.toFloat(), (state.maxValue + state.viewportSize).toFloat(), state.value.toFloat())
        is LazyListState -> { val info = state.layoutInfo; val seen = info.visibleItemsInfo
            if (seen.isEmpty()) null else { val each = seen.sumOf { it.size }.toFloat() / seen.size
                of((info.viewportEndOffset - info.viewportStartOffset).toFloat(), each * info.totalItemsCount + info.beforeContentPadding + info.afterContentPadding, state.firstVisibleItemIndex * each + state.firstVisibleItemScrollOffset) } }
        is androidx.compose.foundation.lazy.grid.LazyGridState -> { val info = state.layoutInfo; val seen = info.visibleItemsInfo
            if (seen.isEmpty()) null else {
                val rows = seen.groupBy { it.row }; val across = rows.values.maxOf { it.size }.coerceAtLeast(1)
                val each = (seen.maxOf { it.offset.y + it.size.height } - seen.minOf { it.offset.y }).toFloat() / rows.size
                val lines = (info.totalItemsCount + across - 1) / across
                of((info.viewportEndOffset - info.viewportStartOffset).toFloat(), each * lines + info.beforeContentPadding + info.afterContentPadding, state.firstVisibleItemIndex / across * each + state.firstVisibleItemScrollOffset) } }
        else -> null
    }
}

/** A list as wide as its room whose rows are at most [max] wide in the middle, [edge] in from their sides: put [side] at either side of its content, [modifier] on it. Its scroll bar is at the window's edge, and it scrolls from the room at its sides. */
class Centred(val modifier: Modifier, val side: Dp)
@Composable
fun centred(max: Dp, edge: Dp): Centred {
    val density = LocalDensity.current
    // Until it is measured, as wide as the window.
    var width by remember { mutableIntStateOf(0) }
    val room = with(density) { (if (width > 0) width else androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width).toDp() }
    return Centred(Modifier.onSizeChanged { width = it.width }, maxOf(edge, (room - max) / 2 + edge))
}

/** A page that scrolls, with its [scrollBar]. */
@Composable
fun Modifier.scrolls(state: ScrollState = rememberScrollState()): Modifier = scrollBar(state).verticalScroll(state)

/**
 * A computer's scroll bar at the right of a list, a grid or a page ([state] is a [LazyListState], a grid's or a [ScrollState];
 * on a scrolled Column it goes before verticalScroll). Its thumb shows where it is and how much is in view, and is dragged
 * to move along it; a click above or below it goes a page. Slim and out of the way: a hairline while it moves or the mouse
 * is near, a little wider under the mouse, gone a moment after; or always there, faint, where [Prefs.scrollBars] says so.
 * Only where there is a window (Mac, Windows, Linux), and only while there is more than fits.
 */
/** Tests: each scroll bar's list as last laid out, and what it scrolls. */
internal var scrollBarsAt: MutableMap<Any, Pair<androidx.compose.ui.layout.LayoutCoordinates, androidx.compose.foundation.gestures.ScrollableState>>? = null

fun Modifier.scrollBar(state: androidx.compose.foundation.gestures.ScrollableState): Modifier = composed {
    val store = LocalStore.current
    if (!store.platform.hasWindow) return@composed this
    val reach by remember(state) { derivedStateOf { reachOf(state) } }
    val always = store.prefs.scrollBars
    var over by remember { mutableStateOf(false) }; var dragging by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val moving = state.isScrollInProgress
    var awake by remember { mutableStateOf(false) }
    LaunchedEffect(moving, over, dragging) { if (moving || over || dragging) awake = true else { delay(1200); awake = false } }
    val wide by androidx.compose.animation.core.animateDpAsState(if (over || dragging) 6.dp else 3.dp, androidx.compose.animation.core.tween(160))
    val shade by androidx.compose.animation.core.animateFloatAsState(if (over || dragging) .5f else if (awake) .26f else if (always) .16f else 0f, androidx.compose.animation.core.tween(if (awake) 140 else 420))
    val color = Ink.ivory
    val told = scrollBarsAt; val me = remember { Any() }
    // Where its track is: the window's height but for a little at either end.
    fun track(h: Float, inset: Float) = (h - 2 * inset).coerceAtLeast(1f)
    this.then(if (told == null) Modifier else Modifier.onGloballyPositioned { told[me] = it to state }).drawWithContent {
        drawContent()
        val r = reach ?: return@drawWithContent
        if (shade <= 0f) return@drawWithContent
        val inset = 6.dp.toPx(); val t = track(size.height, inset); val thumb = t * r.seen; val w = wide.toPx()
        drawRoundRect(color.copy(alpha = shade), Offset(size.width - 3.dp.toPx() - w, inset + (t - thumb) * r.at), Size(w, thumb), CornerRadius(w / 2))
    }.pointerInput(state) {
        // Before the list sees it: the mouse near the right edge, and a press there.
        val strip = 14.dp.toPx(); val inset = 6.dp.toPx()
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                val p = e.changes.firstOrNull() ?: continue
                if (p.type != PointerType.Mouse) continue
                val near = e.type != PointerEventType.Exit && p.position.x >= size.width - strip && p.position.x <= size.width
                over = near && reach != null
                val r = reach
                if (e.type != PointerEventType.Press || !near || r == null || !e.buttons.isPrimaryPressed) continue
                p.consume()
                val t = track(size.height.toFloat(), inset); val thumb = t * r.seen; val top = inset + (t - thumb) * r.at
                val y = p.position.y
                if (y < top || y > top + thumb) {
                    // Pressed above or below the thumb: a page that way.
                    scope.launch { state.animateScrollBy((if (y < top) -1 else 1) * size.height * .9f) }
                    while (true) { val m = awaitPointerEvent(PointerEventPass.Initial); m.changes.forEach { it.consume() }; if (m.changes.none { it.pressed }) break }
                    continue
                }
                dragging = true
                try {
                    while (true) {
                        val m = awaitPointerEvent(PointerEventPass.Initial)
                        val c = m.changes.firstOrNull { it.id == p.id } ?: break
                        if (!c.pressed) { c.consume(); break }
                        val past = reach?.past; val room = t * (1 - r.seen)
                        if (past != null && room > 0) state.dispatchRawDelta((c.position.y - c.previousPosition.y) * past / room)
                        c.consume()
                    }
                } finally { dragging = false; over = false }
            }
        }
    }
}

/** A field's hint, then each example in turn, each sliding up in the place of the one before; the hint stays longer. Still where nothing moves. */
@Composable
private fun Ticker(lines: List<String>) {
    val type = LocalType.current; val still = LocalStore.current.motion == Motion.None
    var at by remember(lines) { mutableIntStateOf(0) }
    LaunchedEffect(lines) { while (true) { kotlinx.coroutines.delay(if (at == 0) 4000 else 2600); at = (at + 1) % lines.size } }
    androidx.compose.animation.AnimatedContent(at, transitionSpec = {
        if (still) androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
        else (androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(380)) { it } + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(380))) togetherWith
            (androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(380)) { -it } + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(250)))
    }, contentAlignment = Alignment.CenterStart) { i -> Txt(lines[i % lines.size], type.label.copy(color = Ink.mute)) }
}


/** What came of something just done: it went well ([ok]) or it didn't. Shown by [Said]. */
@androidx.compose.runtime.Immutable data class Outcome(val text: String, val ok: Boolean)
fun good(text: String) = Outcome(text, true)
fun bad(text: String) = Outcome(text, false)

/** What came of something just done, as a card of its own: green with a tick when it went well, red with a cross when it didn't. The same everywhere. */
@Composable
fun Said(told: Outcome, modifier: Modifier = Modifier) = Said(told.text, told.ok, modifier)

@Composable
fun Said(text: String, ok: Boolean, modifier: Modifier = Modifier) {
    val tone = if (ok) Ink.pandan else Ink.chili
    Row(modifier.fillMaxWidth().background(tone.copy(alpha = .12f), RoundedCornerShape(14.dp)).border(1.dp, tone.copy(alpha = .35f), RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 11.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Box(Modifier.size(22.dp).background(tone, CircleShape), Alignment.Center) { Icon(if (ok) Icons.check else Icons.close, 14.dp, Color(0xFF0B0C0F)) }
        Txt(text, LocalType.current.small.copy(color = Ink.ivory), Modifier.weight(1f), 4)
    }
}
