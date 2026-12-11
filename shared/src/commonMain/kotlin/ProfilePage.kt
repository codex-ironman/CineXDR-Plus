package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.graphicsLayer

/** The picture at the top: with one profile, its page; with more, a choice of its page or another profile. */
fun Nav.openProfile(store: Store) { if (store.profiles.size < 2) push(Screen.Me) else profileMenu = Unit }

/** Off the page to another tab. */
private fun Nav.toTab(t: Tab) { stack.clear(); tab = t }

/**
 * What the picture at the top offers: the profile's own page, the others to switch to (a locked one asks its PIN here),
 * and managing them. Beside the rail where there is one; up from the bottom of a phone.
 */
@Composable
fun BoxScope.ProfileMenu(nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    fun close() { if (nav.profileMenu != null) { nav.profileMenu = null; nav.closedSheet++ } }
    var asking by remember { mutableStateOf<Profile?>(null) }
    store.platform.BackHandler(nav.profileMenu != null && asking == null, ::close)
    val first = remember { FocusRequester() }
    LaunchedEffect(asking) { if (asking == null) first.take() }
    val me = store.profile; val others = store.profiles.filter { it.id != me.id }
    fun go(p: Profile) { close(); store.enter(p.id) }
    // Where things move freely: the panel springs out of the picture, the row of the one in use slides in, and the others' faces pop up one after another.
    val fancy = store.motion == Motion.Full
    val pop = remember { androidx.compose.animation.core.Animatable(if (fancy) 0f else 1f) }
    val closing = nav.profileMenu == null
    if (fancy) LaunchedEffect(closing) {
        if (!closing) pop.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = .62f, stiffness = 420f))
        else { kotlinx.coroutines.delay(40); pop.animateTo(0f, androidx.compose.animation.core.tween(170, easing = androidx.compose.animation.core.FastOutSlowInEasing)) }
    }
    val content: @Composable ColumnScope.() -> Unit = {
        Row(Modifier.graphicsLayer { translationX = (1f - pop.value) * -18.dp.toPx() }.focusRequester(first).fillMaxWidth().pressable(16.dp) { close(); nav.push(Screen.Me) }.background(Ink.pandan.copy(alpha = .13f), RoundedCornerShape(16.dp)).padding(12.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Avatar(me, 48.dp)
            Column(Modifier.weight(1f)) { Txt(me.label, type.row); Txt(tr("View my profile"), type.small.copy(color = Ink.pandan)) }
            Icon(Icons.forward, 18.dp, Ink.pandan)
        }
        if (others.isNotEmpty()) {
            Txt(tr("Switch profile"), type.small, Modifier.padding(start = 4.dp, top = 8.dp))
            // The ring under the mouse lies outside a face: the row scrolls over a little more than it shows, so the first's and last's aren't cut.
            Row(Modifier.layout { m, c -> val out = 8.dp.roundToPx(); val p = m.measure(c.copy(maxWidth = if (c.hasBoundedWidth) c.maxWidth + out * 2 else c.maxWidth)); layout(p.width - out * 2, p.height) { p.place(-out, 0) } }
                .horizontalScroll(rememberScrollState()).focusGroup().padding(8.dp), Arrangement.spacedBy(10.dp)) {
                for ((i, p) in others.withIndex()) Column(Modifier.faceComes(i, others.size, closing, fancy).width(72.dp).pressable(14.dp) { if (p.locked) asking = p else go(p) }.padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Avatar(p, 56.dp, p.locked)
                    Txt(p.label, type.small.copy(textAlign = TextAlign.Center), Modifier.padding(top = 6.dp).fillMaxWidth())
                }
            }
        }
        Row(Modifier.fillMaxWidth().pressable(14.dp) { close(); nav.push(Screen.Profiles) }.padding(horizontal = 6.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Icon(Icons.people, 18.dp, Ink.mute); Txt(tr("Manage profiles"), type.label)
        }
    }
    // While a locked profile asks for its PIN or password the menu steps aside: it keeps the focus in itself, and so
    // kept it from the pad, where typed digits go. Cancelled, it is back.
    if (asking != null) Unit
    else if (wide) {
        Box(Modifier.fillMaxSize().background(Color(0x66000000)).clickable(null, null) { close() }.focusProperties { canFocus = false })
        val shape = RoundedCornerShape(20.dp)
        Column(Modifier.align(Alignment.TopStart).clearOfTop().padding(start = 96.dp, top = 12.dp).width(300.dp)
            .graphicsLayer { val k = pop.value; scaleX = .55f + .45f * k; scaleY = scaleX; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f); alpha = k.coerceIn(0f, 1f) }.background(Ink.panel, shape).border(1.dp, Ink.line, shape)
            .clickable(null, null) {}.padding(10.dp).keepsFocus(), Arrangement.spacedBy(6.dp), content = content)
    } else Drawer(::close, slide, 360.dp, .85f, fit = true, modifier = Modifier.padding(start = 18.dp, end = 18.dp, bottom = 24.dp), arrangement = Arrangement.spacedBy(8.dp), content = content)
    asking?.let { p ->
        if (p.password) PasswordPad(tr("Enter the password for {1}", p.label), p.avatar, { p.opens(it) }, { asking = null; go(p) }, { asking = null }, photo = p.photo)
        else PinPad(tr("Enter the PIN for {1}", p.label), p.avatar, { p.opens(it) }, { asking = null; go(p) }, { asking = null }, photo = p.photo)
    }
}

/** The kinds a profile watches most, from its list and Keep watching: each kind's share. */
fun tasteOf(titles: List<Title>): List<Pair<String, Float>> {
    val kinds = titles.distinctBy { it.key }.mapNotNull { it.type?.takeIf { t -> t.isNotBlank() && t != "Live" } }
    if (kinds.isEmpty()) return emptyList()
    return kinds.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(5).map { it.key to it.value.toFloat() / kinds.size }
}

/** Manga and novels: read rather than watched. */
private fun Title.reads() = type == MangaParts.KIND || type == NovelParts.KIND

/** Titles with an episode (or the film) seen to the end. */
fun titlesWatched(marks: Map<String, Map<String, Float>>) = marks.count { (_, m) -> m.values.any { it >= 1f } }

/** The profile in use: its picture and name, how much it has watched, what it is watching, its lists, what it leans to, and what it is signed in to. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfilePage(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val me = store.profile; val s = store.saved
    val edge = if (wide) 40.dp else 20.dp
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    // Videos apart from what is read (manga and novels), which has a row of its own.
    val going = remember(s.history) { store.keepWatching() }
    val watching = remember(going) { going.filter { !it.title.reads() }.take(20) }
    val reading = remember(going) { going.filter { it.title.reads() }.take(20) }
    // The trackers' lists, as Library has them: what is being watched on each one signed in to.
    val lists = store.trackers.lists
    LaunchedEffect(Unit) { if (store.trackers.any) lists.pull() }
    val music = Media.Music in store.prefs.mediaShown()
    val kept = store.downloads.all.filter { it.state == Saved2.Done }
    val taste = remember(s.library, s.history) { tasteOf(s.library + s.history.map { it.title }) }
    val ms = store.watchedMs(me.id)
    val glow = Ink.pandan
    Box(Modifier.fillMaxSize().ground()) {
        Column(Modifier.fillMaxSize().scrolls().drawBehind {
            drawRect(Brush.radialGradient(listOf(glow.copy(alpha = .2f), Color.Transparent), Offset(size.width * (if (wide) .2f else .5f), 0f), size.width * (if (wide) .55f else .9f)), size = size.copy(height = minOf(size.height, 900f)))
        }.clearOfTop().padding(top = 16.dp, bottom = 120.dp)) {
            BackKey(nav, Modifier.padding(start = edge))
            // Who it is, and what can be done with it.
            val buttons: @Composable () -> Unit = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp, if (wide) Alignment.Start else Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(tr("Edit profile"), Icons.edit, Look.Primary, Modifier.focusRequester(first)) { nav.push(Screen.EditProfile(me.id)) }
                    Button(if (store.profiles.size > 1) tr("Switch profile") else tr("Manage profiles"), Icons.people) { nav.push(Screen.Profiles) }
                    Button(Tab.Settings.label, Icons.settings) { nav.toTab(Tab.Settings) }
                }
            }
            if (wide) Row(Modifier.padding(start = edge, end = edge, top = 8.dp), Arrangement.spacedBy(28.dp), Alignment.CenterVertically) {
                Avatar(me, 132.dp)
                Column(Modifier.weight(1f), Arrangement.spacedBy(16.dp)) { Txt(me.label, type.hero, maxLines = 2); buttons() }
            } else Column(Modifier.fillMaxWidth().padding(horizontal = edge), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
                Avatar(me, 104.dp)
                Txt(me.label, type.hero.copy(textAlign = TextAlign.Center), maxLines = 2)
                buttons()
            }
            Spacer(Modifier.height(28.dp))
            // How much: time watched (on every device), titles seen to the end, Keep watching, My list.
            val hours = ms >= 3_600_000L
            val stats = listOf(
                (if (hours) tr("{1} h {2} min", ms / 3_600_000L, ms / 60_000L % 60) else (ms / 60_000L).toString()) to (if (hours) tr("Time watched") else tr("Minutes watched")),
                titlesWatched(s.marks).toString() to tr("Titles watched"),
                watching.size.toString() to tr("Watching now"),
                s.library.size.toString() to tr("In My list"),
            )
            Row(Modifier.padding(horizontal = edge).widthIn(max = 980.dp).height(IntrinsicSize.Min), Arrangement.spacedBy(if (wide) 12.dp else 8.dp)) {
                stats.forEachIndexed { i, (n, label) -> Stat(n, label, i == 0, Modifier.weight(1f).fillMaxHeight(), wide) }
            }
            Spacer(Modifier.height(28.dp))
            val rows: @Composable () -> Unit = {
                if (watching.isNotEmpty()) {
                    Txt(tr("Keep watching"), type.row, Modifier.padding(start = edge, bottom = 10.dp))
                    Margins(edge, edge) { LazyRow(Modifier.focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(watching.size, key = { watching[it].title.key }) { i ->
                            val p = watching[i]
                            WatchCard(p, if (wide) 260.dp else 200.dp, 0, onFocus = {}, onLong = { nav.push(Screen.DetailsOf(p.title)) }) { if (p.caughtUp) nav.push(Screen.DetailsOf(p.title)) else nav.push(resume(p)) }
                        }
                    } }
                    Spacer(Modifier.height(26.dp))
                }
                if (reading.isNotEmpty()) {
                    Txt(tr("Reading"), type.row, Modifier.padding(start = edge, bottom = 10.dp))
                    Margins(edge, edge) { LazyRow(Modifier.focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(reading.size, key = { reading[it].title.key }) { i ->
                            val p = reading[i]
                            WatchCard(p, cardWidth(true), 0, onFocus = {}, onLong = { nav.push(Screen.DetailsOf(p.title)) }, posters = true) { if (p.caughtUp) nav.push(Screen.DetailsOf(p.title)) else nav.push(resume(p)) }
                        }
                    } }
                    Spacer(Modifier.height(26.dp))
                }
                if (s.library.isNotEmpty()) {
                    TitleRow(tr("My list"), s.library.filter(store::opensHere).take(20), cardWidth(true), edge, {}, onAll = { nav.shelf = null; nav.downloadsPart = false; nav.toTab(Tab.Library) }) { nav.push(Screen.DetailsOf(it)) }
                    Spacer(Modifier.height(26.dp))
                }
                // The person's own collections, each a row.
                for (c in s.collections) { val items = c.items.filter(store::opensHere); if (items.isEmpty()) continue
                    TitleRow(c.label, items.take(20), cardWidth(true), edge, {}, onAll = { nav.shelf = c.id; nav.downloadsPart = false; nav.toTab(Tab.Library) }) { nav.push(Screen.DetailsOf(it)) }
                    Spacer(Modifier.height(26.dp))
                }
                // What each tracker says is being watched.
                for (t in store.trackers.logins.keys.sortedBy { it.ordinal }) {
                    val on = lists.all[t].orEmpty().filter { it.shelf == OnList.Watching && !it.manga }.sortedByDescending { it.at }
                    if (on.isEmpty()) continue
                    val of = on.associateBy { it.title.key }
                    TitleRow(tr("Watching on {1}", t.label), on.take(20).map { it.title }, cardWidth(true), edge, {},
                        progress = { x -> of[x.key]?.let { if (it.total != null && it.seen != null) (it.seen.toFloat() / it.total).coerceIn(0f, 1f) else null } },
                        note = { x -> of[x.key]?.line }, onAll = { nav.shelf = "tracker:" + t.id; nav.downloadsPart = false; nav.toTab(Tab.Library) }) { nav.openListed(store, it) }
                    Spacer(Modifier.height(26.dp))
                }
                // Music: played lately, the person's playlists, the artists followed.
                if (music) {
                    val m = s.music
                    if (m.recent.isNotEmpty()) MusicRow(MusicShelf(tr("Played lately"), tracks = m.recent.take(20)), edge, nav)
                    if (m.lists.isNotEmpty()) Column(Modifier.padding(top = 6.dp, bottom = 28.dp)) {
                        Txt(tr("Your playlists"), type.row, Modifier.padding(start = edge, end = edge, bottom = 12.dp))
                        Margins(edge, edge) { LazyRow(Modifier.focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            items(m.lists.size, key = { m.lists[it].id }) { i -> val l = m.lists[i]
                                MusicCard(l.name, counted(l.songs.size, "track"), l.songs.firstOrNull { it.art != null }?.art, if (wide) 168.dp else 136.dp, false) { nav.push(Screen.OwnMusic(l.id)) }
                            }
                        } }
                    }
                    if (m.following.isNotEmpty()) MusicRow(MusicShelf(tr("Artists you follow"), items = m.following), edge, nav)
                }
            }
            val panels: @Composable (Modifier) -> Unit = { m ->
                Column(m, Arrangement.spacedBy(14.dp)) {
                    if (taste.isNotEmpty()) Section(tr("Your taste")) {
                        for ((kind, share) in taste) Column(Modifier.padding(vertical = 5.dp), Arrangement.spacedBy(6.dp)) {
                            Txt(typeName(kind), type.label)
                            Box(Modifier.fillMaxWidth().height(6.dp).background(Ink.line, RoundedCornerShape(3.dp))) {
                                Box(Modifier.fillMaxWidth(share.coerceIn(.04f, 1f)).fillMaxHeight().background(Ink.pandan, RoundedCornerShape(3.dp)))
                            }
                        }
                    }
                    Section(tr("Lists")) {
                        ProfileLine(Icons.heart, tr("My list"), s.library.size.toString()) { nav.shelf = null; nav.downloadsPart = false; nav.toTab(Tab.Library) }
                        for (c in s.collections) ProfileLine(Icons.library, c.label, c.items.size.toString()) { nav.shelf = c.id; nav.downloadsPart = false; nav.toTab(Tab.Library) }
                        if (s.music.liked.isNotEmpty() && music) ProfileLine(MusicIcons.note, tr("Liked songs"), s.music.liked.size.toString()) { nav.push(Screen.OwnMusic(LIKED)) }
                        // What is kept on this device to watch, read or play without a connection, and the room it takes.
                        if (kept.isNotEmpty()) ProfileLine(Icons.download, Tab.Downloads.label, tr("{1} saved, {2}", kept.size, sizeText(kept.sumOf { maxOf(it.bytes, it.total) }))) { nav.stack.clear(); nav.showDownloads() }
                    }
                    Section(tr("Connected")) {
                        for (t in Tracker.entries) {
                            val on = t in store.trackers.logins
                            ProfileLine(null, t.label, if (on) tr("Signed in") else tr("Connect"), if (on) Ink.ivory else Ink.pandan) { nav.push(Screen.Setting(Part.Trackers)) }
                        }
                        // The debrid services with a key.
                        for (d in SubtitlePlace.entries) if (d.debrid != null && d.key(s.keys).isNotBlank()) ProfileLine(null, d.label, tr("Signed in")) { nav.push(Screen.Setting(Part.Services)) }
                    }
                }
            }
            if (wide) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) { rows() }
                panels(Modifier.padding(end = edge).width(340.dp))
            } else { rows(); panels(Modifier.padding(horizontal = edge)) }
        }
    }
}

@Composable
private fun Stat(n: String, label: String, lit: Boolean, modifier: Modifier, wide: Boolean) {
    val type = LocalType.current
    Column(modifier.background(Ink.raised, RoundedCornerShape(16.dp)).border(1.dp, Ink.line, RoundedCornerShape(16.dp)).padding(horizontal = if (wide) 18.dp else 8.dp, vertical = 14.dp),
        Arrangement.spacedBy(2.dp), if (wide) Alignment.Start else Alignment.CenterHorizontally) {
        Txt(n, (if (wide) type.title else type.row).copy(color = if (lit) Ink.pandan else Ink.ivory, textAlign = if (wide) TextAlign.Start else TextAlign.Center), maxLines = 2)
        Txt(label, type.small.copy(textAlign = if (wide) TextAlign.Start else TextAlign.Center), maxLines = 2)
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    val type = LocalType.current
    Column(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(20.dp)).border(1.dp, Ink.line, RoundedCornerShape(20.dp)).padding(horizontal = 18.dp, vertical = 16.dp)) {
        Txt(title, type.row, Modifier.padding(bottom = 8.dp)); content()
    }
}

@Composable
private fun ProfileLine(icon: ImageVector?, name: String, value: String, tint: Color = Ink.mute, onClick: () -> Unit) {
    val type = LocalType.current
    Row(Modifier.fillMaxWidth().pressable(12.dp, onClick = onClick).padding(vertical = 10.dp, horizontal = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        if (icon != null) Box(Modifier.size(32.dp).background(Ink.pandan.copy(alpha = .14f), RoundedCornerShape(10.dp)), Alignment.Center) { Icon(icon, 16.dp, Ink.pandan) }
        Txt(name, type.label, Modifier.weight(1f))
        Txt(value, type.small.copy(color = tint))
    }
}


/** A face in the profile's menu: up after the one before, turned a little, springing straight (where things move freely). */
@Composable
private fun Modifier.faceComes(i: Int, count: Int, closing: Boolean, fancy: Boolean): Modifier {
    val k = remember { androidx.compose.animation.core.Animatable(if (fancy) 0f else 1f) }
    if (fancy) LaunchedEffect(closing) {
        if (!closing) { kotlinx.coroutines.delay(90L + i * 55L); k.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = .5f, stiffness = 380f)) }
        else { kotlinx.coroutines.delay((count - 1 - i) * 25L); k.animateTo(0f, androidx.compose.animation.core.tween(120)) }
    }
    val tilt = if (i % 2 == 0) -8f else 7f
    return graphicsLayer { val p = k.value; alpha = p.coerceIn(0f, 1f); scaleX = .6f + .4f * p; scaleY = scaleX; rotationZ = tilt * (1f - p); translationY = (1f - p) * 14.dp.toPx() }
}
