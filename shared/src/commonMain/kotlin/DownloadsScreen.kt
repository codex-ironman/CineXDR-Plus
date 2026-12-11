package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val sizes = listOf(0, 1080, 720, 480)
fun sizeName(s: Int) = if (s == 0) tr("The best there is") else "${s}p"

/** Asks how large, and begins. */
fun askDownload(store: Store, nav: Nav, scope: CoroutineScope, t: Title, episodes: List<Episode>, film: Boolean, art: String?) {
    if (episodes.isEmpty()) { store.notice = tr("There is nothing left to download"); return }
    val one = episodes.singleOrNull()
    nav.sheet = Sheet(if (film) tr("Download {1}", t.name) else if (one != null) tr("Download {1}", place(one.season, one.number) ?: one.name.orEmpty()) else tr("Download {1} episodes", episodes.size), tr("A stream of about this size, or the next one under it"), listOfNotNull(
        *sizes.map { s -> sizeName(s) to { store.setPrefs { it.copy(downloadSize = s) }; store.downloads.add(t, episodes, film, art, s) } }.toTypedArray(),
        if (one == null) null else tr("Choose the stream") to {
            // A source that looks in many places takes up to half a minute: the wait is shown, and may be left.
            var job: Job? = null
            val waiting = Sheet(tr("Which stream?"), tr("Asking for its streams"), listOf(tr("Cancel") to { job?.cancel(); Unit }))
            nav.sheet = waiting
            job = scope.launch {
                val all = try { store.linksSoon(t, one.data).links } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() }
                // A torrent through the debrid service only: peers are asked while one plays.
                val links = all.filter { it.type != "DASH" && store.torrents.saveable(it) }
                // Closed meanwhile: not wanted any more.
                if (nav.sheet !== waiting) return@launch
                if (links.isEmpty()) { nav.sheet = null; nav.closedSheet++; store.notice = if (all.any { it.torrent }) store.torrents.unsaveable() else tr("No streams to download") }
                else nav.sheet = links.distinctBy { it.name }.let { named -> Sheet(tr("Which stream?"), null, named.map { l -> listOfNotNull(l.name, l.quality.takeIf { it > 0 && !l.name.contains("${it}p", true) }?.let { "${it}p" }).joinToString("  ·  ") to { store.downloads.add(t, episodes, film, art, 0, l.name) } }, streams = true, stream = { named.getOrNull(it) }) }
            }; Unit
        },
    ), sizes.indexOf(store.prefs.downloadSize))
}

/** What to do with one that is there, or on its way. */
fun downloadSheet(store: Store, nav: Nav, d: Download) {
    val all = store.downloads
    nav.sheet = Sheet(if (d.film) d.title.name else d.label, d.title.name.takeIf { !d.film }, listOfNotNull(
        if (d.state == Saved2.Done) tr("Play") to { all.play(d)?.let { nav.push(it) } } else null,
        if (d.state == Saved2.Running || d.state == Saved2.Waiting) tr("Pause") to { all.pause(d.id) } else null,
        if (d.state == Saved2.Paused) tr("Go on") to { all.resume(d.id) } else null,
        if (d.state == Saved2.Failed) tr("Try again") to { all.resume(d.id) } else null,
        tr("Open its page") to { nav.push(Screen.DetailsOf(d.title)) },
        tr("Remove it") to { all.remove(listOf(d.id)) },
    ))
}

fun said(d: Download): String = when (d.state) {
    Saved2.Waiting -> d.why ?: tr("Waiting")
    Saved2.Running -> listOfNotNull("${(d.part * 100).toInt()}%", if (d.bytes > 0) (if (d.total > 0) "${sizeText(d.bytes)} / ${sizeText(d.total)}" else sizeText(d.bytes)) else tr("Asking for streams")).joinToString("  ·  ")
    Saved2.Paused -> tr("Paused") + if (d.part > 0) "  ·  ${(d.part * 100).toInt()}%" else ""
    Saved2.Failed -> d.why ?: tr("It stopped")
    Saved2.Done -> listOfNotNull(d.quality.takeIf { it > 0 }?.let { "${it}p" }, sizeText(d.bytes)).joinToString("  ·  ")
}

/** What is downloaded, by title: a series is one line, opened to its episodes; what is on its way is on top. */
@Composable
fun DownloadsList(nav: Nav, edge: androidx.compose.ui.unit.Dp, entry: Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val all = store.downloads; val wide = LocalWide.current
    val list = all.all
    val groups = remember(list) { list.groupBy { it.title.key }.values.sortedByDescending { g -> g.maxOf { it.at } }.map { g -> g.sortedWith(compareBy({ it.season ?: 1 }, { it.number ?: 0 })) } }
    val coming = remember(list) { list.filter { it.state != Saved2.Done }.sortedBy { it.at } }
    val kept = remember(groups) { groups.mapNotNull { g -> g.filter { it.state == Saved2.Done }.ifEmpty { null } } }
    val sorts = remember(kept) { kinds.filter { (_, types) -> kept.any { it[0].title.type in types } } }
    var kind by remember { mutableStateOf<String?>(null) }; var more by remember { mutableStateOf(false) }
    val shown = kind?.let { k -> kinds.firstOrNull { it.first == k }?.second }?.let { types -> kept.filter { it[0].title.type in types } } ?: kept
    var free by remember { mutableLongStateOf(-1L) }
    LaunchedEffect(list.count { it.state == Saved2.Done }) { free = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { store.platform.places().firstOrNull { it.path == store.prefs.downloadPlace }.let { it ?: store.platform.places().firstOrNull() }?.let { store.platform.freeBytes(it.path) } ?: -1 } }
    val back = remember { FocusRequester() }; var opened by remember { mutableStateOf<String?>(null) }
    if (store.platform.keys) { var seen by remember { mutableIntStateOf(nav.closedSheet) }; LaunchedEffect(nav.closedSheet) { if (nav.closedSheet != seen) { seen = nav.closedSheet; delay(60); if (!back.take()) nav.entry.take() } } }
    if (list.isEmpty()) { Txt(tr("Press the arrow on a title's page, or hold an episode, to keep it for when there is no connection."), type.body, Modifier.padding(horizontal = edge).widthIn(max = 520.dp), 4); return }
    val firstKey = coming.firstOrNull()?.id ?: shown.firstOrNull()?.get(0)?.title?.key
    fun Modifier.mark(key: String) = then(if (opened == key) Modifier.focusRequester(back) else Modifier).then(if (key == firstKey) entry else Modifier)
    Margins(60.dp, 110.dp) { val barred = androidx.compose.foundation.lazy.grid.rememberLazyGridState(); androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
        androidx.compose.foundation.lazy.grid.GridCells.Adaptive(if (wide) 360.dp else 420.dp), Modifier.fillMaxSize().focusGroup().scrollBar(barred), barred,
        contentPadding = PaddingValues(edge, 4.dp, edge, 120.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        fun whole(key: String, f: @Composable () -> Unit) = item(key = key, span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { f() }
        whole(" top") {
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Txt(listOfNotNull(tr("Used: {1}", sizeText(list.sumOf { it.bytes })), if (free >= 0) tr("Free: {1}", sizeText(free)) else null).joinToString("  ·  "), type.small, Modifier.weight(1f))
                if (list.any { it.state == Saved2.Running || it.state == Saved2.Waiting }) Chip(tr("Pause all"), false) { all.pauseAll() }
                else if (list.any { it.state == Saved2.Paused || it.state == Saved2.Failed }) Chip(tr("Go on with all"), false) { all.resumeAll() }
            }
        }
        if (coming.isNotEmpty()) {
            whole(" coming") { Txt(tr("Downloading"), type.row, Modifier.padding(top = 6.dp)) }
            // A whole season queued would push everything else far down: the first few, and the rest when asked for.
            val few = if (wide) 4 else 3
            items(if (more || coming.size <= few + 1) coming else coming.take(few), key = { it.id }) { d -> DownloadRow(d, true, nav, Modifier.mark(d.id)) { opened = d.id } }
            if (coming.size > few + 1) whole(" more") { Box(Modifier.fillMaxWidth(), Alignment.CenterStart) { Chip(if (more) tr("Show fewer") else tr("{1} more", coming.size - few), false) { more = !more } } }
        }
        if (kept.isNotEmpty()) {
            whole(" kept") {
                Column(Modifier.padding(top = if (coming.isNotEmpty()) 14.dp else 0.dp), Arrangement.spacedBy(10.dp)) {
                    if (coming.isNotEmpty()) Txt(tr("Downloaded"), type.row)
                    if (sorts.size > 1) Row(Modifier.focusGroup(), Arrangement.spacedBy(10.dp)) {
                        Chip(tr("All"), kind == null) { kind = null }
                        for ((k, _) in sorts) Chip(tr(k), kind == k) { kind = k }
                    }
                }
            }
            items(shown, key = { it[0].title.key }) { g ->
                val t = g[0].title; val film = g[0].film && g.size == 1
                Row(Modifier.mark(t.key).fillMaxWidth().pressable(14.dp, onLong = { opened = t.key; titleSheet(store, nav, t, g.map { it.id }) }) {
                    opened = t.key; if (film) all.play(g[0])?.let { nav.push(it) } else nav.push(Screen.Downloaded(t))
                }.background(Ink.raised, RoundedCornerShape(14.dp)).padding(10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    Poster(t, 56.dp, 84.dp, radius = 8.dp)
                    Column(Modifier.weight(1f)) {
                        Txt(t.name, type.label, maxLines = 2)
                        val watched = g.count { store.marks(t)[it.episode.id] == 1f }
                        val manga = t.type == MangaParts.KIND
                        Txt(listOfNotNull(if (film) tr("Film") else counted(g.size, if (manga) "chapter" else "episode"), if (!film && watched > 0) (if (manga) tr("{1} read", watched) else tr("{1} watched", watched)) else null, sizeText(g.sumOf { it.bytes })).joinToString("  ·  "), type.small, Modifier.padding(top = 4.dp), 2)
                        Txt(t.source.substringAfter('/'), type.small, Modifier.padding(top = 2.dp))
                    }
                    Icon(if (film) Icons.play else Icons.forward, 18.dp, if (film) Ink.pandan else Ink.mute)
                }
            }
        }
    } }
}

/** What to do with all of a title's. */
private fun titleSheet(store: Store, nav: Nav, t: Title, ids: List<String>) {
    val all = store.downloads; val mine = all.all.filter { it.id in ids }
    nav.sheet = Sheet(t.name, null, listOfNotNull(
        tr("Open its page") to { nav.push(Screen.DetailsOf(t)) },
        mine.filter { d -> d.state == Saved2.Done && store.marks(t)[d.episode.id] == 1f }.takeIf { it.isNotEmpty() && it.size < mine.size }?.let { w -> tr("Remove what I watched ({1})", w.size) to { all.remove(w.map { it.id }) } },
        (if (mine.size > 1) tr("Remove all {1}", mine.size) else tr("Remove it")) to { all.remove(ids) },
    ))
}

/** One episode or film: pressed it plays, or pauses and goes on while it comes. */
@Composable
fun DownloadRow(d: Download, named: Boolean, nav: Nav, modifier: Modifier = Modifier, onPress: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val all = store.downloads; val t = d.title
    val done = d.state == Saved2.Done; val seen = store.marks(t)[d.episode.id] == 1f
    fun press() { onPress(); when (d.state) { Saved2.Done -> all.play(d)?.let { nav.push(it) }; Saved2.Running, Saved2.Waiting -> if (store.platform.isTv) downloadSheet(store, nav, d) else all.pause(d.id); else -> all.resume(d.id) } }
    Row(modifier.fillMaxWidth().pressable(14.dp, onLong = { onPress(); downloadSheet(store, nav, d) }) { press() }.background(Ink.raised, RoundedCornerShape(14.dp)).drawBehind {
        if (!done && d.part > 0f) drawRoundRect(if (d.state == Saved2.Running) Ink.pandan else Ink.mute, Offset(14.dp.toPx(), size.height - 6.dp.toPx()), Size((size.width - 28.dp.toPx()) * d.part, 3.dp.toPx()), CornerRadius(2.dp.toPx()))
    }.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(if (done) (if (seen) Icons.check else Icons.play) else if (d.state == Saved2.Running) Icons.download else if (d.state == Saved2.Failed) Icons.close else Icons.pause, 17.dp, if (d.state == Saved2.Failed) Ink.chili else if (done || d.state == Saved2.Running) Ink.pandan else Ink.mute)
        Column(Modifier.weight(1f)) {
            if (named && !d.film) Txt(t.name, type.small, maxLines = 1)
            Txt(if (d.film) t.name else d.label, if (seen) type.label.copy(color = Ink.mute) else type.label)
            Txt(said(d), type.small.copy(color = if (d.state == Saved2.Failed) Ink.chili else Ink.mute), Modifier.padding(top = 2.dp), 2)
        }
        if (!store.platform.isTv) {
            if (!done) Box(Modifier.pressable(20.dp) { if (d.state == Saved2.Running || d.state == Saved2.Waiting) all.pause(d.id) else all.resume(d.id) }.size(40.dp), Alignment.Center) { Icon(if (d.state == Saved2.Running || d.state == Saved2.Waiting) Icons.pause else Icons.play, 16.dp, Ink.ivory) }
            Box(Modifier.pressable(20.dp) { nav.sheet = Sheet(tr("Remove {1}?", if (d.film) t.name else d.label), null, listOf(tr("Keep it") to {}, tr("Remove it") to { all.remove(listOf(d.id)) })) }.size(40.dp), Alignment.Center) { Icon(Icons.bin, 17.dp, Ink.mute) }
        }
    }
}

/** One title's downloaded episodes. */
@Composable
fun DownloadedScreen(s: Screen.Downloaded, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 56.dp else 20.dp
    val mine = store.downloads.all.filter { it.title.key == s.title.key }.sortedWith(compareBy({ it.season ?: 1 }, { it.number ?: 0 }))
    LaunchedEffect(mine.isEmpty()) { if (mine.isEmpty()) nav.pop() }
    val first = remember { FocusRequester() }; val back = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { if (s.opened == null || !back.take()) first.take() }
    Column(Modifier.fillMaxSize().ground().clearOfTop().padding(top = 28.dp)) {
        PageName(s.title.name, nav, Modifier.padding(horizontal = edge))
        Txt(listOf(counted(mine.size, if (s.title.type == MangaParts.KIND) "chapter" else "episode"), sizeText(mine.sumOf { it.bytes }), s.title.source.substringAfter('/')).joinToString("  ·  "), type.small, Modifier.padding(start = edge, end = edge, top = 6.dp))
        Row(Modifier.padding(start = edge, end = edge, top = 12.dp, bottom = 12.dp).focusGroup(), Arrangement.spacedBy(10.dp)) {
            Chip(tr("Open its page"), false) { nav.push(Screen.DetailsOf(s.title)) }
            Chip(if (mine.size > 1) tr("Remove all {1}", mine.size) else tr("Remove it"), false) { titleSheet(store, nav, s.title, mine.map { it.id }) }
        }
        Margins(60.dp, 110.dp) { val barred = androidx.compose.foundation.lazy.grid.rememberLazyGridState(); androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
            androidx.compose.foundation.lazy.grid.GridCells.Adaptive(if (wide) 360.dp else 420.dp), Modifier.fillMaxSize().focusGroup().scrollBar(barred), barred,
            contentPadding = PaddingValues(edge, 4.dp, edge, 120.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(mine, key = { it.id }) { d -> DownloadRow(d, false, nav, (if (s.opened == d.id) Modifier.focusRequester(back) else if (d === mine[0]) Modifier.focusRequester(first) else Modifier)) { s.opened = d.id } }
        } }
    }
}

/** Beside an episode: how its download is doing. */
@Composable
fun KeptMark(t: Title, e: Episode) {
    val store = LocalStore.current
    val now by remember(t.key, e.data) { derivedStateOf { store.downloads.of(t, e.data)?.let { it.state to (it.part * 100).toInt() } } }
    when (now?.first) {
        null -> {}
        Saved2.Done -> Icon(Icons.download, 14.dp, Ink.pandan)
        Saved2.Failed -> Icon(Icons.download, 14.dp, Ink.chili)
        Saved2.Paused, Saved2.Waiting -> Icon(Icons.download, 14.dp, Ink.mute)
        Saved2.Running -> Txt("${now!!.second}%", LocalType.current.small.copy(color = Ink.pandan))
    }
}

/** Downloads, a tab of its own. */
@Composable
fun DownloadsScreen(nav: Nav, under: Boolean = false) {
    val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 28.dp else 20.dp
    androidx.compose.foundation.layout.Column(if (under) Modifier.fillMaxSize() else Modifier.fillMaxSize().clearOfTop().padding(top = 28.dp)) {
        if (!under) Txt(tr("Downloads"), type.title, Modifier.padding(start = edge, end = edge, bottom = 14.dp))
        DirectRow(nav, edge)
        DownloadsList(nav, edge, Modifier.focusRequester(nav.entry))
    }
}
