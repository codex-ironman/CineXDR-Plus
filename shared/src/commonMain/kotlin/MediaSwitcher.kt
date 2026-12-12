package com.cinexdr

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** A tab's icon; Home's is the category in use, and turns round as another comes (where things move freely). */
@Composable
fun TabIcon(t: Tab, size: Dp, tint: Color) {
    if (t != Tab.Home) return Icon(tabIcon(t), size, tint)
    val store = LocalStore.current
    val m = store.prefs.mediaNow
    val turn = remember { Animatable(0f) }
    var was by remember { mutableStateOf(m) }
    LaunchedEffect(m) {
        if (m == was) return@LaunchedEffect
        val way = if (m.ordinal > was.ordinal) 1f else -1f; was = m
        if (store.motion == Motion.Full) { turn.snapTo(-way * 360f); turn.animateTo(0f, spring(dampingRatio = .55f, stiffness = 220f)) }
    }
    Icon(m.icon, size, tint, Modifier.graphicsLayer { rotationZ = turn.value })
}

/** A tab's name; Home's is the category in use. */
@Composable
fun tabLabel(t: Tab) = if (t == Tab.Home) LocalStore.current.prefs.mediaNow.shortLabel else if (t == Tab.Explore && LocalStore.current.prefs.mediaNow == Media.Films) STREMIO else t.label

/** Home's button pulled sideways goes to the next category, or back to the one before. */
@Composable
fun Modifier.mediaSwipe(): Modifier {
    val store = LocalStore.current
    return pointerInput(store) {
        var pulled = 0f
        detectHorizontalDragGestures(onDragStart = { pulled = 0f }, onDragEnd = {
            if (kotlin.math.abs(pulled) > 36.dp.toPx()) {
                val all = store.prefs.mediaShown(); val i = all.indexOf(store.prefs.mediaNow)
                val way = if (pulled < 0) 1 else -1
                store.useMedia(all[(i + (if (Lang.rtl) -way else way) + all.size) % all.size])
            }
        }) { c, d -> c.consume(); pulled += d }
    }
}

/**
 * The categories, open over the page as the profile's menu is: a solid panel, the five side by side as tabs, and under
 * them the one in focus, with its posters, its source and what is waiting in it, and the way to its sources. Where
 * things move freely the panel springs out of Home's button, the tabs come one after another, the preview slides with
 * the focus and the one chosen washes the screen in its colour; on a television, or with light graphics, they only fade.
 */
@Composable
fun BoxScope.MediaSwitcher(nav: Nav, wide: Boolean) {
    val store = LocalStore.current; val type = LocalType.current
    val fancy = store.motion == Motion.Full
    val still = store.motion == Motion.None
    var flash by remember { mutableStateOf<Media?>(null) }
    var editing by remember { mutableStateOf(false) }
    LaunchedEffect(nav.mediaOpen) { if (!nav.mediaOpen) editing = false }
    fun choose(m: Media) {
        nav.mediaOpen = false
        if (m != store.prefs.mediaNow) { if (fancy) flash = m; nav.banner = 0; nav.opened = null; nav.lead = null; nav.stage = true; nav.homeTop++; store.useMedia(m) }
    }
    // Behind: darker, as under the profile's menu, and a touch away closes.
    AnimatedVisibility(nav.mediaOpen, Modifier.matchParentSize(), enter = fadeIn(tween(if (still) 0 else if (fancy) 220 else 120)), exit = fadeOut(tween(if (still) 0 else 140))) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = if (wide) .55f else .62f)).pointerInput(Unit) { detectTapGestures { nav.mediaOpen = false } })
    }
    val origin = if (wide) TransformOrigin(0f, 0f) else TransformOrigin(.12f, 1f)
    val enter = when {
        still -> EnterTransition.None
        fancy -> scaleIn(spring(dampingRatio = .66f, stiffness = 420f), initialScale = .5f, transformOrigin = origin) + fadeIn(tween(140))
        else -> fadeIn(tween(140)) + slideInVertically(tween(140)) { if (wide) -it / 16 else it / 16 }
    }
    val exit = when {
        still -> ExitTransition.None
        fancy -> scaleOut(tween(240, easing = FastOutSlowInEasing), targetScale = .4f, transformOrigin = origin) + fadeOut(tween(180, 60))
        else -> fadeOut(tween(100))
    }
    // Beside Home's button in the rail, level with it, and inside the window however short it is.
    val at = nav.mediaAt
    val place = if (wide) Modifier.align(Alignment.TopStart).padding(start = 96.dp).width(440.dp).layout { m, c ->
            val p = m.measure(c.copy(minHeight = 0))
            val edge = 12.dp.roundToPx(); val room = if (c.hasBoundedHeight) c.maxHeight else p.height
            val y = ((at ?: 76.dp.toPx()) - 10.dp.toPx()).toInt().coerceAtMost(room - p.height - edge).coerceAtLeast(edge)
            layout(p.width, p.height) { p.place(0, y) }
        }
        else Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.statusBars).navigationBarsPadding().padding(start = 14.dp, end = 14.dp, top = 24.dp, bottom = 88.dp).widthIn(max = 440.dp).fillMaxWidth()
    // On a phone: a card over the tabs, sprung out of Home's button, the categories one under another as rows a finger
    // finds, the one in use lit in its colour.
    // On a phone: the bar of tabs grows up into the categories.
    if (!wide) {
        val grow = when {
            still -> EnterTransition.None
            fancy -> expandVertically(spring(dampingRatio = .78f, stiffness = 420f), expandFrom = Alignment.Bottom) + fadeIn(tween(120))
            else -> fadeIn(tween(140))
        }
        val shrink = when {
            still -> ExitTransition.None
            fancy -> shrinkVertically(tween(220, easing = FastOutSlowInEasing), shrinkTowards = Alignment.Bottom) + fadeOut(tween(160, 80))
            else -> fadeOut(tween(100))
        }
        AnimatedVisibility(nav.mediaOpen, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 12.dp).widthIn(max = 520.dp).fillMaxWidth(), enter = grow, exit = shrink) {
            GrownBar(nav, editing, { editing = it }, fancy, ::choose)
        }
    }
    if (wide) AnimatedVisibility(nav.mediaOpen, place, enter = enter, exit = exit) {
        val shape = RoundedCornerShape(20.dp)
        val now = store.prefs.mediaNow
        val shown = store.prefs.mediaShown()
        val list = if (editing) Media.entries else shown
        var looked by remember { mutableStateOf(now) }
        var way by remember { mutableIntStateOf(1) }
        val first = remember { FocusRequester() }
        LaunchedEffect(Unit) { if (store.platform.keys) first.take() }
        Column(Modifier.background(Ink.panel, shape).border(1.dp, Ink.line, shape).pointerInput(Unit) { detectTapGestures { } }.padding(10.dp), Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt(tr("Media"), type.small, Modifier.weight(1f))
                Box(Modifier.pressable(14.dp) { editing = !editing }.padding(horizontal = 10.dp, vertical = 6.dp)) { Txt(if (editing) tr("Done") else tr("Edit"), type.label.copy(color = if (editing) Ink.pandan else Ink.mute)) }
            }
            // The five, side by side: the one in use raised, the one under the mouse or the remote shown below.
            val strip = RoundedCornerShape(16.dp)
            Row(Modifier.fillMaxWidth().background(Ink.base.copy(alpha = .55f), strip).border(1.dp, Ink.line, strip).padding(5.dp), Arrangement.spacedBy(4.dp)) {
                for ((i, m) in list.withIndex()) MediaTab(m, m == now && !editing, m == looked && !editing, m !in shown, editing, i, list.size, !nav.mediaOpen, fancy,
                    Modifier.weight(1f).then(if (m == now) Modifier.focusRequester(first) else Modifier), onLook = { if (m != looked) { way = if (m.ordinal > looked.ordinal) 1 else -1; looked = m } }) {
                    if (editing) { if (!(m in shown && shown.size == 1)) store.hideMedia(m, m in shown) } else { choose(m); nav.stack.clear(); nav.tab = Tab.Home }
                }
            }
            if (editing) Txt(tr("Touch one to put it away, or to bring it back"), type.small, Modifier.padding(horizontal = 6.dp, vertical = 4.dp), 2)
            else {
                androidx.compose.animation.AnimatedContent(looked, transitionSpec = {
                    if (fancy) (slideInHorizontally(spring(dampingRatio = .8f, stiffness = 500f)) { way * it / 5 } + fadeIn(tween(160))) togetherWith (slideOutHorizontally(tween(140)) { -way * it / 5 } + fadeOut(tween(100)))
                    else fadeIn(tween(if (still) 0 else 100)) togetherWith fadeOut(tween(if (still) 0 else 80))
                }) { m -> MediaPreview(m, fancy) { choose(m); nav.stack.clear(); nav.tab = Tab.Home } }
                if (!looked.ownPage) {
                    val count = remember(looked, store.prefs.placed, store.saved.installed) { store.prefs.sourcesIn(store.homeSources, looked).size }
                    Row(Modifier.fillMaxWidth().pressable(14.dp) { choose(looked); nav.push(Screen.PickSource) }.padding(horizontal = 8.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        Icon(Icons.options, 18.dp, Ink.mute); Txt(tr("Sources"), type.label, Modifier.weight(1f)); Txt("$count", type.small)
                    }
                }
            }
        }
    }
    // The one chosen washes the screen in its colour a moment, and fades.
    flash?.let { m ->
        val k = remember(m) { Animatable(0f) }
        LaunchedEffect(m) { k.animateTo(1f, tween(520, easing = FastOutSlowInEasing)); flash = null }
        Box(Modifier.matchParentSize().graphicsLayer {
            val grow = (k.value / .45f).coerceAtMost(1f)
            scaleX = .2f + .9f * grow; scaleY = scaleX
            transformOrigin = origin
            alpha = if (k.value < .45f) .6f else .6f * (1f - (k.value - .45f) / .55f)
        }.background(Brush.radialGradient(listOf(m.color.copy(alpha = .8f), m.color.copy(alpha = .25f), Color.Transparent)), RoundedCornerShape(48.dp)))
    }
}

/** One category in the strip: its icon in its colour where it is the one in use, its short name; the mouse or a remote's focus on it shows it below. */
@Composable
private fun MediaTab(m: Media, on: Boolean, looked: Boolean, hidden: Boolean, editing: Boolean, i: Int, count: Int, closing: Boolean, fancy: Boolean, modifier: Modifier, onLook: () -> Unit, onClick: () -> Unit) {
    val type = LocalType.current
    val k = remember { Animatable(if (fancy) 0f else 1f) }
    // In one after another as it opens; out the other way round as it closes.
    if (fancy) LaunchedEffect(closing) {
        if (!closing) { delay(30L + i * 40L); k.animateTo(1f, spring(dampingRatio = .5f, stiffness = 420f)) }
        else { delay((count - 1 - i) * 25L); k.animateTo(0f, tween(140, easing = FastOutSlowInEasing)) }
    }
    val tilt = listOf(-8f, 6f, -5f, 7f, -4f)[i % 5]
    val round = RoundedCornerShape(12.dp)
    val ink = when { hidden -> Ink.mute.copy(alpha = .5f); on -> m.color; looked -> Ink.ivory; else -> Ink.mute }
    Column(
        modifier.graphicsLayer {
            val p = k.value
            alpha = p.coerceIn(0f, 1f); scaleX = .7f + .3f * p; scaleY = scaleX; rotationZ = tilt * (1f - p); translationY = (1f - p) * 16.dp.toPx()
        }.pointerInput(Unit) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(); if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Enter) onLook() } } }
            .pressable(12.dp, onFocus = onLook, onClick = onClick).height(70.dp)
            .then(if (on) Modifier.background(Ink.raised, round).border(1.dp, Ink.line, round) else if (looked) Modifier.background(Ink.raised.copy(alpha = .45f), round) else Modifier)
            .padding(horizontal = 2.dp),
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        Icon(m.icon, 22.dp, ink)
        Txt(m.shortLabel, type.small.copy(color = if (on || looked) Ink.ivory else Ink.mute, fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center), Modifier.padding(top = 6.dp))
        if (editing) Txt(if (hidden) tr("Hidden") else tr("Shown"), type.small.copy(fontSize = 10.sp, color = if (hidden) Ink.mute else Ink.pandan), Modifier.padding(top = 2.dp))
    }
}

/** What a category holds, as its row and its preview say: posters of what is in it (Keep watching, then My list, then its Home), and a line with its source, how many there are and what waits. */
private class MediaFace(val posters: List<Title>, val line: String)

@Composable
private fun mediaFace(m: Media): MediaFace {
    val store = LocalStore.current
    val going = remember(m, store.saved.history) { store.keepWatching().filter { store.prefs.mediaOfTitle(it.title, store.source(it.title.source)) == m } }
    val posters = remember(m, going, store.saved.library, store.rows) {
        (going.map { it.title } + store.saved.library.filter { store.prefs.mediaOfTitle(it, store.source(it.source)) == m } + (if (m == store.prefs.mediaNow) store.rows.flatMap { it.items } else emptyList()))
            .filter { it.poster != null }.distinctBy { it.poster }.take(3)
    }
    val sources = remember(m, store.prefs.placed, store.prefs.mediaOrder, store.saved.installed) { if (m.ownPage) emptyList() else store.prefs.sourcesIn(store.homeSources, m) }
    val source = sources.firstOrNull { it.id == store.prefs.mediaSource[m.name] } ?: sources.firstOrNull()
    val line = when {
        m == Media.Music -> tr("Songs, artists, albums, radio")
        m == Media.YouTube -> tr("Videos, channels and music videos")
        source == null -> tr("No sources yet")
        else -> listOfNotNull(source.name, counted(sources.size, "source"), going.size.takeIf { it > 0 }?.let { tr("{1} to continue", it) }).joinToString("  ·  ")
    }
    return MediaFace(posters, line)
}

/** The category in focus: posters of what is in it, its source, how many there are and what waits. */
@Composable
private fun MediaPreview(m: Media, fancy: Boolean, onClick: () -> Unit) {
    val type = LocalType.current
    val face = mediaFace(m); val posters = face.posters; val line = face.line
    val round = RoundedCornerShape(16.dp)
    // The posters fan out a little as they come.
    val fan = remember(m) { Animatable(if (fancy) 0f else 1f) }
    if (fancy) LaunchedEffect(m) { fan.animateTo(1f, spring(dampingRatio = .55f, stiffness = 300f)) }
    Row(Modifier.fillMaxWidth().pressable(16.dp, onClick = onClick).background(Ink.raised, round).border(1.dp, Ink.line, round).padding(12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Box(Modifier.size(if (posters.isEmpty()) 56.dp else (52 + 28 * (posters.size - 1)).dp, 70.dp), Alignment.CenterStart) {
            if (posters.isEmpty()) Box(Modifier.size(56.dp).background(m.color.copy(alpha = .16f), RoundedCornerShape(16.dp)), Alignment.Center) { Icon(m.icon, 26.dp, m.color) }
            else posters.forEachIndexed { i, t ->
                val at = i - (posters.size - 1) / 2f
                Poster(t, 46.dp, 68.dp, Modifier.graphicsLayer { translationX = (i * 28).dp.toPx() * fan.value; rotationZ = at * 6f * fan.value; shadowElevation = 8.dp.toPx() }, radius = 8.dp)
            }
        }
        Column(Modifier.weight(1f)) {
            Txt(m.label, type.row)
            Txt(line, type.small, Modifier.padding(top = 3.dp), 2)
        }
    }
}

/**
 * The categories on a phone: the bar of tabs grown up into them. On top, the five side by side, big enough for a finger,
 * the one in use lit in its colour; under them what waits in it and the way to its sources; at the bottom the bar's own
 * tabs, Home's button now a cross that closes it.
 */
@Composable
private fun GrownBar(nav: Nav, editing: Boolean, edit: (Boolean) -> Unit, fancy: Boolean, choose: (Media) -> Unit) {
    val store = LocalStore.current; val type = LocalType.current
    val now = store.prefs.mediaNow
    val shown = store.prefs.mediaShown()
    val list = if (editing) Media.entries else shown
    val shape = RoundedCornerShape(30.dp)
    val tint by animateColorAsState(now.color, tween(300))
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (store.platform.keys) first.take() }
    Column(
        Modifier.shadow(28.dp, shape).background(Ink.panel, shape)
            .background(Brush.verticalGradient(listOf(tint.copy(alpha = .14f), Color.Transparent), endY = 360f), shape)
            .border(1.dp, Brush.verticalGradient(listOf(tint.copy(alpha = .4f), Ink.line)), shape)
            .pointerInput(Unit) { detectTapGestures { } }.padding(horizontal = 10.dp).padding(top = 12.dp, bottom = 6.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(tr("Media"), type.small, Modifier.weight(1f))
            Box(Modifier.pressable(14.dp) { edit(!editing) }.padding(horizontal = 10.dp, vertical = 6.dp)) { Txt(if (editing) tr("Done") else tr("Edit"), type.label.copy(color = if (editing) Ink.pandan else Ink.mute)) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.spacedBy(4.dp)) {
            for ((i, m) in list.withIndex()) GrownTab(m, m == now && !editing, m !in shown, editing, i, fancy, Modifier.weight(1f).then(if (m == now) Modifier.focusRequester(first) else Modifier)) {
                if (editing) { if (!(m in shown && shown.size == 1)) store.hideMedia(m, m in shown) } else { choose(m); nav.stack.clear(); nav.tab = Tab.Home }
            }
        }
        if (editing) Txt(tr("Touch one to put it away, or to bring it back"), type.small, Modifier.padding(horizontal = 10.dp, vertical = 12.dp), 2)
        else {
            // What waits in the one in use, and its sources.
            val face = mediaFace(now)
            val round = RoundedCornerShape(20.dp)
            Row(Modifier.padding(top = 10.dp).fillMaxWidth().background(Ink.raised, round).padding(10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                if (face.posters.isEmpty()) Box(Modifier.size(36.dp, 52.dp).background(now.color.copy(alpha = .16f), RoundedCornerShape(8.dp)), Alignment.Center) { Icon(now.icon, 20.dp, now.color) }
                else Box(Modifier.size((36 + 12 * (face.posters.size - 1)).dp, 52.dp), Alignment.CenterStart) {
                    face.posters.forEachIndexed { j, t -> Poster(t, 36.dp, 52.dp, Modifier.graphicsLayer { translationX = (j * 12).dp.toPx(); shadowElevation = 6.dp.toPx() }, radius = 6.dp) }
                }
                Column(Modifier.weight(1f)) {
                    Txt(now.label, type.label, maxLines = 1)
                    Txt(face.line, type.small, Modifier.padding(top = 2.dp), 2)
                }
                if (!now.ownPage) Row(Modifier.pressable(16.dp) { choose(now); nav.push(Screen.PickSource) }.background(Ink.panel, RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 9.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    Icon(Icons.options, 16.dp, Ink.mute); Txt(tr("Sources"), type.small.copy(color = Ink.ivory))
                }
            }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 6.dp).padding(top = 12.dp).height(1.dp).background(Ink.line))
        // The bar's own tabs, where they were: Home's is a cross now.
        val music = now.ownPage
        val tabs = store.prefs.tabs(store.platform.mobile).filter { !(music && it == Tab.Explore) }
        Row(Modifier.fillMaxWidth().height(60.dp), Arrangement.SpaceAround, Alignment.CenterVertically) {
            for (t in tabs) {
                if (t == Tab.Home) Box(Modifier.pressable(24.dp) { nav.mediaOpen = false }.size(48.dp).background(now.color, CircleShape), Alignment.Center) { Icon(Icons.close, 20.dp, Ink.base) }
                else Box(Modifier.pressable(24.dp) { if (t == Tab.Search && nav.tab != t) nav.searchHere = false; nav.mediaOpen = false; nav.tab = t }.size(48.dp), Alignment.Center) { TabIcon(t, 22.dp, Ink.mute) }
            }
        }
    }
}

/** One category, side by side in the grown bar: a tile in its colour, lit and ringed where it is the one in use, and its short name. */
@Composable
private fun GrownTab(m: Media, on: Boolean, hidden: Boolean, editing: Boolean, i: Int, fancy: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val type = LocalType.current
    val k = remember { Animatable(if (fancy) 0f else 1f) }
    if (fancy) LaunchedEffect(Unit) { delay(60L + i * 35L); k.animateTo(1f, spring(dampingRatio = .55f, stiffness = 420f)) }
    val c = if (hidden) Ink.mute else m.color
    val round = RoundedCornerShape(18.dp)
    Column(
        modifier.graphicsLayer { val p = k.value; alpha = p.coerceIn(0f, 1f); translationY = (1f - p) * 14.dp.toPx(); scaleX = .8f + .2f * p; scaleY = scaleX }
            .pressable(18.dp, onClick = onClick)
            .then(if (on) Modifier.background(m.color.copy(alpha = .14f), round).border(1.dp, m.color.copy(alpha = .5f), round) else Modifier)
            .padding(vertical = 10.dp, horizontal = 2.dp),
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(44.dp).background(c.copy(alpha = if (on) .26f else .14f), RoundedCornerShape(14.dp)), Alignment.Center) { Icon(m.icon, 24.dp, c) }
        Txt(m.shortLabel, type.small.copy(color = if (on) Ink.ivory else Ink.mute, fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center), Modifier.padding(top = 6.dp))
        if (editing) Txt(if (hidden) tr("Hidden") else tr("Shown"), type.small.copy(fontSize = 10.sp, color = if (hidden) Ink.mute else Ink.pandan), Modifier.padding(top = 2.dp))
    }
}
