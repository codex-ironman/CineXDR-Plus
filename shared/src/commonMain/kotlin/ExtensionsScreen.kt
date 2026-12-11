package com.cinexdr

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*


enum class Kind(private val name_: String) {
    CloudStream("CloudStream"), Stremio("Stremio"), Nuvio("Nuvio"), SkyStream("SkyStream"), Manga("Manga"), Aniyomi("Aniyomi"), Novels("Novels"), Music("Music");
    /** The others are names; Manga, Novels and Music are words. */
    val label get() = if (this == Manga) tr("Manga") else if (this == Novels) tr("Novels") else if (this == Music) tr("Music") else name_
}

/** Lists as cards, each opening on a page of its own: with several, one long page would be no use. */
@Composable
fun ExtensionsScreen(s: Screen.Extensions, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 56.dp else 20.dp
    val first = remember { FocusRequester() }
    val back = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { if (s.opened == null || !back.take()) first.take() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { store.findTips() }
    if (store.platform.keys) { var seen by remember { mutableIntStateOf(nav.closedSheet) }; LaunchedEffect(nav.closedSheet) { if (nav.closedSheet != seen) { seen = nav.closedSheet; if (s.opened != null) back.take() } } }
    // Adding and removing take away what was in focus: on to the new one, or the tab.
    val count = Triple(store.saved.repos.size, store.saved.addons.size, store.saved.nuvio.size)
    var was by remember { mutableStateOf(count) }
    if (store.platform.keys) LaunchedEffect(count) {
        if (count == was) return@LaunchedEffect
        val (repos, addons, lists) = was; was = count
        if (count.first > repos) s.opened = store.saved.repos.last().url else if (count.second > addons) s.opened = store.saved.addons.last().base else if (count.third > lists) s.opened = store.saved.nuvio.last().url
        if (count.first < repos || count.second < addons || count.third < lists || !back.take()) first.take()
    }
    LaunchedEffect(Unit) { if (store.saved.repos.isNotEmpty() && store.platform.now() - store.saved.checkedAt > 60_000) store.refreshRepos(quiet = true) }
    val discoverShut = store.portal.discoverPassword.isNotEmpty() && !store.portal.discoverOpen
    if (s.tab == Pane.Discover && !discoverShut) LaunchedEffect(store.prefs.directory) { store.discovery.open() }
    // Taken to another tab by a button (Add by address): Back, or Esc, goes back to where it was.
    store.platform.BackHandler(s.came != null) { s.came?.let { s.tab = it }; s.came = null }
    val shown = if (s.tab == Pane.Discover) discoverShown(s.find) else emptyList()
    val rows = if (s.tab == Pane.Discover) discoverRows(s.find, shown) else emptyList()
    val columns = if (wide) 2 else 1
    Box(Modifier.fillMaxSize()) {
    Margins(150.dp, 70.dp) { val barred = rememberLazyListState(); LazyColumn(Modifier.fillMaxSize().ground().scrollBar(barred), barred, contentPadding = PaddingValues(edge, 28.dp + barHeight(), edge, 100.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { PageName(tr("Extensions"), nav, onBack = { val c = s.came; if (c != null) { s.tab = c; s.came = null } else nav.pop() }) }
                // However many there are, it is at hand: at the top.
                // A phone has room for its sign alone: the words pushed the page's name onto two lines.
                // Those found not working, as they were used or checked, are counted on it: there they can be removed.
                if (s.tab == Pane.Installed && s.kind == Kind.CloudStream && store.checkable.isNotEmpty()) {
                    LaunchedEffect(Unit) { store.readChecks() }
                    val broken = store.checkable.count { store.checks[it.id]?.let { c -> c.health == Store.Health.Broken && !c.running } == true }
                    if (LocalWide.current) Button(if (broken > 0) tr("{1} not working", counted(broken, "source")) else tr("Check sources"), if (broken > 0) Icons.pulse else Icons.forward) { nav.push(Screen.CheckSources) }
                    else Box { Box(Modifier.pressable(22.dp) { nav.push(Screen.CheckSources) }.size(44.dp).background(Ink.raised, RoundedCornerShape(22.dp)), Alignment.Center) { Icon(Icons.pulse, 22.dp, if (broken > 0) Ink.chili else Ink.pandan) }
                        if (broken > 0) Box(Modifier.align(Alignment.TopEnd).size(18.dp).background(Ink.chili, RoundedCornerShape(9.dp)), Alignment.Center) { Txt(if (broken > 9) "9+" else broken.toString(), type.small.copy(color = Color.White, fontSize = 10.sp)) }
                    }
                }
            }
        }
        item { Box(Modifier.padding(top = 12.dp)) { PaneTabs(s, first) } }
        if (s.tab == Pane.Discover && discoverShut) item { DiscoverLock(store.portal) }
        else if (s.tab == Pane.Discover) discover(s, nav, shown, rows, columns)
        if (s.tab == Pane.Updates) updates(nav)
        if (s.tab == Pane.Installed) item {
            Margins(24.dp, 24.dp) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).padding(top = 4.dp, bottom = 8.dp).focusGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(6.dp)) {
                items(Kind.entries.filter { it != Kind.Manga && it != Kind.Aniyomi || store.platform.reads }) { k -> Chip(k.label, s.kind == k) { s.kind = k } }
            } }
        }
        if (s.tab == Pane.Installed) when (s.kind) {
            Kind.CloudStream, Kind.Manga, Kind.Aniyomi, Kind.SkyStream, Kind.Novels -> {
                val manga = s.kind == Kind.Manga; val anime = s.kind == Kind.Aniyomi; val sky = s.kind == Kind.SkyStream; val novel = s.kind == Kind.Novels
                item { AddField(if (manga) tr("Address of a Mihon list") else if (anime) tr("Address of an Aniyomi list") else if (novel) tr("Address of an LNReader list of plugins") else if (sky) tr("Address or short code of a SkyStream list") else tr("Address or short code, such as csasian"), "repo") {
                    // A Stremio add-on, a Nuvio list, or a list of the other kind given here is added there: on to its tab.
                    val before = Triple(store.saved.addons, store.saved.nuvio, store.saved.repos.map { it.url })
                    val took = store.addRepo(it, sky).await()
                    val added = store.saved.repos.lastOrNull()?.takeIf { r -> r.url !in before.third }
                    if (store.saved.addons != before.first) s.kind = Kind.Stremio else if (store.saved.nuvio != before.second) s.kind = Kind.Nuvio
                    else if (added != null) s.kind = if (added.anime) Kind.Aniyomi else if (added.manga) Kind.Manga else if (added.novel) Kind.Novels else if (added.sky) Kind.SkyStream else Kind.CloudStream
                    took
                } }
                val repos = store.saved.repos.filter { it.manga == (manga || anime) && it.anime == anime && it.sky == sky && it.novel == novel }
                // LNReader's own list, a tap away: the one nearly everyone wants.
                if (novel && repos.none { it.url == NovelParts.LIST }) item { Wide(null, "LNReader", tr("LNReader's own list: hundreds of sites of light novels and web novels, in many languages"), Modifier) { scope.launch { store.addRepo(NovelParts.LIST).await() } } }
                if (repos.isEmpty()) item { Txt(if (manga) tr("Add a list of manga extensions made for Mihon or Tachiyomi, then choose the sources you want from it.") else if (anime) tr("Add a list of anime extensions made for Aniyomi, then choose the sources you want from it.") else if (novel) tr("Add a list of LNReader's plugins, then choose the sites you want to read from.") else if (sky) tr("Add a list of SkyStream plugins, then choose the ones you want from it.") else tr("Add a list, then choose the extensions you want from it."), type.body, Modifier.padding(top = 10.dp), 3) }
                else item {
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        Txt(tr("Lists"), type.row, Modifier.weight(1f))
                        if (store.busy["refresh"] == true) Busy() else Button(tr("Check for updates")) { store.refreshRepos() }
                        if (store.updates > 0) Button(tr("Update {1}", store.updates), null, Look.Primary) { store.updateAll() }
                    }
                }
                items(repos, key = { it.url }) { r ->
                    val mine = store.installedOf(r); val newer = mine.count { store.newer(it, r) != null }
                    val tip = store.tipOf(r)
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { Wide(
                        r.iconUrl, r.name, listOfNotNull(counted(r.plugins.size, "extension"), tr("{1} added", mine.size), if (newer > 0) tr("{1} to update", newer) else null).joinToString("  ·  "),
                        Modifier.weight(1f).then(if (s.opened == r.url) Modifier.focusRequester(back) else Modifier), r.description,
                    ) { s.opened = r.url; nav.push(Screen.InList(r.url)) }
                    // One cup for who keeps the list, however many of its extensions are in.
                    if (tip != null) { val id = r.url + " tip"; TipButton(Modifier.then(if (s.opened == id) Modifier.focusRequester(back) else Modifier), 74.dp) { s.opened = id; scope.launch { if (!store.showSupport(r)) nav.tip = tr("Buy the creator of {1} a coffee", r.name) to tip } } } }
                }
                if (manga || anime) item { val on = store.prefs.adult; Pick(tr("Show extensions for adults"), on, value = if (on) tr("On") else tr("Off"), note = tr("Those marked 18+ by their list")) { store.setPrefs { it.copy(adult = !it.adult) } } }
                if (repos.isNotEmpty()) item { val on = store.prefs.autoUpdate; Pick(tr("Update extensions by themselves"), on, value = if (on) tr("On") else tr("Off"), note = tr("Each time the app starts, and when a list is opened")) { store.setPrefs { it.copy(autoUpdate = !it.autoUpdate) } } }
                // Their list went; they still work.
                val lone = store.saved.installed.filter { i -> (i.info.tvTypes == listOf(MangaParts.KIND)) == manga && i.info.anime == anime && i.sources.any { it.sky } == sky && i.sources.any { it.novel } == novel && store.saved.repos.none { r -> store.installedOf(r).any { it.key == i.key } } }
                if (lone.isNotEmpty()) item { Txt(tr("Without a list"), type.row, Modifier.padding(top = 14.dp)) }
                items(lone, key = { "lone" + it.key }) { i -> Wide(i.info.iconUrl?.replace("%size%", "128"), i.info.name, tr("Its list was removed, so it isn't updated"), Modifier) {
                    nav.sheet = Sheet(i.info.name, null, listOf(tr("Keep it") to {}, tr("Remove it") to { store.forgetExtension(i) }))
                } }
            }
            Kind.Music -> {
                val m = store.music
                item { AddField(tr("Address of a list of music sources"), "music") { a -> m.addList(a)?.let { store.notice = it; false } ?: true } }
                if (store.saved.musicLists.isEmpty()) item { Txt(tr("Add a list of music sources by its address, then turn on the ones you want: they show beside Audius and radio in Music. CineXDR+ doesn't make or check these sources: what they play is their makers' to answer for."), type.body, Modifier.padding(top = 10.dp), 4) }
                else item {
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        Txt(tr("Lists"), type.row, Modifier.weight(1f))
                        if (store.busy["music lists"] == true) Busy() else Button(tr("Check for updates")) { scope.launch { store.busy["music lists"] = true; try { m.refreshLists() } finally { store.busy["music lists"] = false } } }
                    }
                }
                for (l in store.saved.musicLists) {
                    item(key = "ml" + l.url) {
                        Row(Modifier.fillMaxWidth().padding(top = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) { Txt(l.name, type.row); Txt(l.url, type.small) }
                            Button(tr("Remove it")) { nav.sheet = Sheet(l.name, l.url, listOf(tr("Keep it") to {}, tr("Remove it") to { m.removeList(l) })) }
                        }
                    }
                    items(l.sources, key = { "ms" + l.url + it.id }) { info ->
                        val on = m.pluginOf(l, info) != null
                        val working = store.busy["music:" + l.url + info.id] == true
                        Wide(info.icon, info.name, listOfNotNull(info.about, info.lang?.uppercase(), if (on) tr("Added") else null).joinToString("  ·  "), Modifier, end = { if (working) Busy() else Box(Modifier.padding(8.dp)) { Toggle(on) } }) {
                            if (working) return@Wide
                            val p = m.pluginOf(l, info)
                            if (p != null) m.uninstall(p) else scope.launch {
                                store.busy["music:" + l.url + info.id] = true
                                try { m.install(info, l); store.notice = tr("{1} is in Music", info.name) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { store.notice = e.message }
                                finally { store.busy["music:" + l.url + info.id] = false }
                            }
                        }
                    }
                }
            }
            Kind.Nuvio -> {
                item { AddField(tr("List address, or a nuvio:// link"), "nuvio") { store.addNuvio(it).await() } }
                if (store.saved.addons.none { "cinemeta" in it.base }) item { Wide(null, "Cinemeta", tr("Films and series by name. Scrapers find streams for its titles"), Modifier) { store.addAddon("https://v3-cinemeta.strem.io") } }
                if (store.saved.nuvio.isNotEmpty()) item { Txt(tr("Lists"), type.row, Modifier.padding(top = 10.dp)) }
                items(store.saved.nuvio, key = { it.url }) { l ->
                    Wide(null, l.name, listOfNotNull(counted(l.scrapers.size, "scraper"), tr("{1} on", l.scrapers.count { l.on(it) }), l.version.ifEmpty { null }).joinToString("  ·  "), if (s.opened == l.url) Modifier.focusRequester(back) else Modifier) { s.opened = l.url; nav.push(Screen.InNuvio(l.url)) }
                }
                item { Txt(tr("Scrapers find streams for Cinemeta's titles. Every one that is on is asked at each Play, so the fewer, the sooner. Some need a TMDB key of your own."), type.small, Modifier.padding(top = 12.dp), 3) }
                item { Wide(null, tr("TMDB key"), tr("In Services and keys"), Modifier) { nav.push(Screen.Setting(Part.Services)) } }
            }
            Kind.Stremio -> {
                item { AddField(tr("Add-on address, or a stremio:// link"), "addon") { store.addAddon(it).await() } }
                if (store.saved.addons.none { "cinemeta" in it.base }) item { Wide(null, "Cinemeta", tr("Films and series by name. Add-ons with streams need it or one like it"), Modifier) { store.addAddon("https://v3-cinemeta.strem.io") } }
                if (store.saved.addons.isNotEmpty()) item { Txt(tr("Added"), type.row, Modifier.padding(top = 10.dp)) }
                items(store.saved.addons, key = { it.base }) { a ->
                    val gives = listOfNotNull(if (a.catalogs.isNotEmpty()) counted(a.catalogs.size, "catalog") else null, if (a.resources.any { it.name == "stream" }) "streams" else null, if (a.resources.any { it.name == "subtitles" }) "subtitles" else null)
                    // Off, it is kept as it is but not asked for anything: its switch is beside it.
                    Wide(a.logo, a.name, (listOfNotNull(if (a.off) tr("Off") else null) + gives + listOfNotNull(a.version.ifEmpty { null })).joinToString("  ·  "), if (s.opened == a.base) Modifier.focusRequester(back) else Modifier, dim = a.off, end = {
                        Box(Modifier.pressable(16.dp) { store.turnAddon(a) }.padding(8.dp)) { Toggle(!a.off) }
                    }) {
                        nav.sheet = Sheet(a.name, a.about, listOf(tr("Keep it") to {}, (if (a.off) tr("Turn on") else tr("Turn off")) to { store.turnAddon(a) }, tr("Look for changes") to { store.addAddon(a.base) }, tr("Remove it") to { store.removeAddon(a) }))
                    }
                }
                item { Txt(tr("Torrents play through a debrid service, or with peers once that is on: both under Settings, Services and keys."), type.small, Modifier.padding(top = 12.dp), 2) }
            }
        }
    } }
    // Just installed from Discover: what now.
    DoneNote(nav, Modifier.align(Alignment.BottomCenter).padding(16.dp))
    }
}

@Composable
private fun AddField(hint: String, busy: String, onAdd: suspend (String) -> Boolean) {
    val store = LocalStore.current
    val text = remember { TextFieldState() }
    val scope = rememberCoroutineScope()
    // What was typed stays until it has been taken.
    fun add() { val t = text.text.toString(); if (t.isNotBlank() && store.busy[busy] != true) scope.launch { if (onAdd(t) && text.text.toString() == t) text.clearText() } }
    Row(Modifier.widthIn(max = 760.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Field(text, hint, Modifier.weight(1f), ImeAction.Done) { add() }
        if (store.busy[busy] == true) Busy() else Button(tr("Add"), Icons.plus, Look.Primary) { add() }
    }
}

@Composable
private fun Wide(icon: String?, name: String, note: String, modifier: Modifier, about: String? = null, dim: Boolean = false, end: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val type = LocalType.current
    Row(modifier.fillMaxWidth().pressable(14.dp, onClick = onClick).background(Ink.raised, RoundedCornerShape(14.dp)).padding(14.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Box(if (dim) Modifier.alpha(.4f) else Modifier) { Logo(icon, name, 46.dp) }
        Column(Modifier.weight(1f).then(if (dim) Modifier.alpha(.55f) else Modifier)) {
            Txt(name, type.label); Txt(note, type.small, Modifier.padding(top = 2.dp))
            if (!about.isNullOrBlank()) Txt(about, type.small, Modifier.padding(top = 4.dp), 2)
        }
        if (end != null) end() else Icon(Icons.forward, 18.dp, Ink.mute)
    }
}

@Composable
private fun TipButton(modifier: Modifier, height: androidx.compose.ui.unit.Dp, onClick: () -> Unit) =
    Box(modifier.pressable(14.dp, onClick = onClick).size(64.dp, height).background(Ink.raised, RoundedCornerShape(14.dp)), Alignment.Center) { Icon(Icons.coffee, 24.dp, if (Ink.light) Color(0xFFA86A00) else Color(0xFFFFDD00)) }

/** One list: find in it, by name, language and whether it is added. */
@Composable
fun ListScreen(s: Screen.InList, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val repo = store.saved.repos.firstOrNull { it.url == s.url } ?: return LaunchedEffect(Unit) { nav.leave(s) }
    val edge = if (wide) 56.dp else 20.dp
    val typed = remember { TextFieldState() }
    var language by remember { mutableStateOf<String?>(null) }
    var mine by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    val have = store.installedOf(repo).associateBy { it.info.internalName }
    fun code(p: PluginInfo) = p.language?.split('-', '_')?.firstOrNull()?.lowercase()?.ifEmpty { null } ?: "other"
    val codes = remember(repo) { repo.plugins.groupingBy(::code).eachCount().entries.sortedByDescending { it.value }.map { it.key } }
    val q = typed.text.toString().trim().lowercase()
    val adult = store.prefs.adult
    val shown = repo.plugins.filter { p -> (adult || !p.nsfw || p.internalName in have) && (language == null || code(p) == language) && (!mine || p.internalName in have) && (q.isEmpty() || q in p.name.lowercase() || q in p.internalName.lowercase()) }
    val columns = if (wide) 2 else 1
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { store.findTips() }
    LaunchedEffect(Unit) { store.readChecks() }
    LaunchedEffect(Unit) { store.scope.launch { store.look(repo) } }
    // Closing what one of them opened comes back to it.
    var pressed by remember { mutableStateOf<String?>(null) }
    val back = remember { FocusRequester() }
    if (store.platform.keys) { var seen by remember { mutableIntStateOf(nav.closedSheet) }; LaunchedEffect(nav.closedSheet) { if (nav.closedSheet != seen) { seen = nav.closedSheet; back.take() } } }
    Column(Modifier.fillMaxSize().ground().clearOfTop()) {
        // Stays put: only what is below it scrolls.
            val buttons = @Composable {
                val newer = have.values.count { store.newer(it, repo) != null }
                if (newer > 0) Button(tr("Update {1}", newer), null, Look.Primary) { store.updateAll(repo) }
                // All of those shown: the whole list, or a language's, or what was searched for.
                val adding = store.adding
                val more = store.toAdd(repo, shown)
                val added = shown.filter { it.internalName in have }
                if (adding != null) Row(Modifier.height(46.dp).padding(horizontal = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Busy(); Txt(tr("Adding {1} of {2}", minOf(adding.first + 1, adding.second), adding.second), type.label) }
                else if (more.isNotEmpty()) Button(tr("Add all {1}", more.size), Icons.plus) {
                    nav.sheet = Sheet(tr("Add {1} from {2}?", counted(more.size, "extension"), repo.name), tr("They are added one after another. Those marked down are left out."), listOf(tr("Not now") to {}, tr("Add them") to { store.installAll(repo, more); Unit }))
                }
                if (adding == null && added.size > 1) Button(tr("Remove all {1}", added.size), look = Look.Quiet) {
                    nav.sheet = Sheet(tr("Remove {1}?", counted(added.size, "extension")), null, listOf(tr("Keep them") to {}, tr("Remove them") to { store.removeAll(repo, added); Unit }))
                }
                val tip = store.tipOf(repo)
                if (tip != null) Button(tr("Tip the creator"), Icons.coffee) { scope.launch { if (!store.showSupport(repo)) nav.tip = tr("Buy the creator of {1} a coffee", repo.name) to tip } }
                Button(tr("Remove list"), look = Look.Quiet) {
                    nav.sheet = Sheet(tr("Remove {1}?", repo.name), if (have.isEmpty()) null else tr("{1} of its extensions are added.", have.size), listOfNotNull(
                        tr("Keep it") to {},
                        if (have.isNotEmpty()) tr("Remove it and its extensions") to { nav.pop(); store.removeRepo(repo, true); Unit } else null,
                        (if (have.isEmpty()) tr("Remove it") else tr("Remove only the list")) to { nav.pop(); store.removeRepo(repo, false); Unit },
                    ))
                }
            }
            val named = @Composable { m: Modifier -> Column(m) {
                Txt(repo.name, type.title); Txt(counted(repo.plugins.size, "extension") + tr("  ·  {1} added", have.size), type.small, Modifier.padding(top = 3.dp))
                repo.description?.let { Txt(it, type.small, Modifier.padding(top = 4.dp), 2) }
            } }
            Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 24.dp, bottom = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                BackKey(nav)
                Logo(repo.iconUrl, repo.name, 56.dp)
                named(Modifier.weight(1f))
                if (wide) buttons()
            }
            if (!wide) Row(Modifier.padding(start = edge, end = edge, bottom = 6.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) { buttons() }
        Margins(70.dp, 70.dp) { val barred = rememberLazyListState(); LazyColumn(Modifier.weight(1f).fillMaxWidth().scrollBar(barred), barred, contentPadding = PaddingValues(edge, 8.dp, edge, 100.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Field(typed, tr("Find an extension"), Modifier.widthIn(max = 620.dp).fillMaxWidth().focusRequester(first)) {} }
        item {
            Margins(24.dp, 24.dp) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).padding(vertical = 6.dp).focusGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(6.dp)) {
                item { Chip(tr("All"), language == null && !mine) { language = null; mine = false } }
                item { Chip(tr("Added"), mine) { mine = !mine } }
                if (codes.size > 1) items(codes) { c -> Chip(languageName(c), language == c) { language = if (language == c) null else c } }
            } }
        }
        if (shown.isEmpty()) item { Txt(tr("Nothing matches."), type.body) }
        items(shown.chunked(columns), key = { it[0].internalName }, contentType = { 1 }) { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (p in line) Extension(p, repo, have[p.internalName], nav, Modifier.weight(1f), { id -> if (pressed == id) Modifier.focusRequester(back) else Modifier }) { pressed = it }
                if (line.size < columns) Spacer(Modifier.weight(1f))
            }
        }
        } }
    }
}

@Composable
private fun Extension(p: PluginInfo, repo: Repo, have: Installed?, nav: Nav, modifier: Modifier, mark: (String) -> Modifier, onPress: (String) -> Unit) {
    val store = LocalStore.current; val type = LocalType.current
    val newer = have?.let { store.newer(it, repo) }
    Row(
        modifier.then(mark(p.internalName)).pressable(14.dp) {
            onPress(p.internalName)
            if (have == null && p.status == 0) store.notice = tr("Its makers marked {1} as down", p.name)
            else if (have != null) nav.sheet = Sheet(p.name, p.description, listOfNotNull(tr("Keep it") to {}, if (have.hasSettings) tr("Its settings") to { if (repo.manga) nav.push(Screen.SourceSettings(have.key)) else store.openSettings(have); Unit } else null, if (have.path in store.platform.notes) tr("Support") to { store.platform.showNotes(have.path) } else null, if (newer != null) tr("Update it") to { store.updateAll(repo); Unit } else null, tr("Remove it") to { store.toggleInstall(p, repo); Unit }))
            else store.toggleInstall(p, repo)
        }.background(Ink.raised, RoundedCornerShape(14.dp)).height(70.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        Logo(p.iconUrl?.replace("%size%", "128"), p.name, 42.dp)
        Column(Modifier.weight(1f)) {
            Txt(p.name, if (p.status == 0) type.label.copy(color = Ink.mute) else type.label)
            // Added, and one of its sources found not working (Check sources): said first, in red.
            val broken = have != null && have.sources.any { x -> store.checks[x.id]?.let { it.health == Store.Health.Broken && !it.running } == true }
            Txt(listOfNotNull(if (broken) tr("Not working") else null, if (p.status == 0) tr("Down") else if (newer != null) tr("Update") else null, if (p.nsfw) "18+" else null, p.language?.uppercase(), p.tvTypes?.take(3)?.joinToString(", ") { typeName(it) }?.ifEmpty { null }).joinToString("  ·  "), if (broken) type.small.copy(color = Ink.chili) else type.small, Modifier.padding(top = 2.dp))
        }
        // Its settings a press away, and seen to be there; removing stays behind the row's own press.
        if (have?.hasSettings == true) Box(Modifier.background(Ink.base, RoundedCornerShape(20.dp))) { PlayerKey(Icons.settings, tr("Its settings"), 40, Ink.ivory) { onPress(p.internalName); if (repo.manga) nav.push(Screen.SourceSettings(have.key)) else store.openSettings(have) } }
        if (store.busy[repo.url + p.internalName] == true) Busy()
        // Added, it can be taken out from here; asked first, as its settings go with it.
        else if (have != null) Box(Modifier.background(Ink.base, RoundedCornerShape(20.dp))) {
            PlayerKey(Icons.bin, tr("Remove it"), 40, Ink.ivory) { onPress(p.internalName); nav.sheet = Sheet(tr("Remove {1}?", p.name), null, listOf(tr("Keep it") to {}, tr("Remove it") to { store.toggleInstall(p, repo); Unit })) }
        }
        else Icon(Icons.plus, 20.dp, Ink.mute)
    }
}

/** A Nuvio list's scrapers, each on or off. */
@Composable
fun NuvioScreen(s: Screen.InNuvio, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val l = store.saved.nuvio.firstOrNull { it.url == s.url } ?: return LaunchedEffect(Unit) { nav.leave(s) }
    val edge = if (wide) 56.dp else 20.dp
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    Column(Modifier.fillMaxSize().ground().clearOfTop()) {
        Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 24.dp, bottom = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            BackKey(nav)
            Column(Modifier.weight(1f)) { Txt(l.name, type.title); Txt(tr("{1}  ·  {2} on", counted(l.scrapers.size, "scraper"), l.scrapers.count { l.on(it) }), type.small, Modifier.padding(top = 3.dp)) }
            if (wide) {
                Button(tr("All on"), modifier = Modifier.focusRequester(first)) { store.turnAll(l, true) }
                Button(tr("All off")) { store.turnAll(l, false) }
                if (store.busy["nuvio"] == true) Busy() else Button(tr("Refresh")) { store.addNuvio(l.url) }
                Button(tr("Remove list"), look = Look.Quiet) { nav.sheet = Sheet(tr("Remove {1}?", l.name), null, listOf(tr("Keep it") to {}, tr("Remove it") to { nav.pop(); store.removeNuvio(l); Unit })) }
            }
        }
        if (!wide) Row(Modifier.padding(start = edge, end = edge, bottom = 6.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
            Button(tr("All on"), modifier = Modifier.focusRequester(first)) { store.turnAll(l, true) }
            Button(tr("All off")) { store.turnAll(l, false) }
            if (store.busy["nuvio"] == true) Busy() else Button(tr("Refresh")) { store.addNuvio(l.url) }
            Button(tr("Remove list"), look = Look.Quiet) { nav.sheet = Sheet(tr("Remove {1}?", l.name), null, listOf(tr("Keep it") to {}, tr("Remove it") to { nav.pop(); store.removeNuvio(l); Unit })) }
        }
        val columns = if (wide) 2 else 1
        Margins(70.dp, 70.dp) { val barred = rememberLazyListState(); LazyColumn(Modifier.weight(1f).fillMaxWidth().scrollBar(barred), barred, contentPadding = PaddingValues(edge, 8.dp, edge, 100.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(l.scrapers.chunked(columns), key = { it[0].id }, contentType = { 1 }) { line ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (x in line) Row(Modifier.weight(1f).pressable(14.dp) { store.turn(l, x) }.background(Ink.raised, RoundedCornerShape(14.dp)).height(70.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                        Logo(x.logo, x.name, 42.dp)
                        Column(Modifier.weight(1f)) {
                            Txt(x.name, type.label)
                            val tried = store.tested[l.url + "|" + x.id]
                            Txt(tried ?: listOfNotNull(x.types.joinToString(", ") { if (it == "movie") tr("Films") else if (it == "tv") tr("Series") else it }, x.languages.take(3).joinToString(", ").ifEmpty { null }).joinToString("  ·  "), type.small, Modifier.padding(top = 2.dp))
                        }
                        val on = l.on(x); Txt(if (on) tr("On") else tr("Off"), type.small.copy(color = if (on) Ink.pandan else Ink.mute))
                        // Its own settings, and a try of it.
                        Box(Modifier.pressable(20.dp) { nav.push(Screen.InScraper(l.url, x.id)) }.size(40.dp).background(Ink.base, RoundedCornerShape(20.dp)), Alignment.Center) {
                            Icon(Icons.settings, 18.dp, if (x.id in l.values) Ink.pandan else Ink.mute)
                        }
                    }
                    if (line.size < columns) Spacer(Modifier.weight(1f))
                }
            }
        } }
    }
}

/** One scraper: on or off, a try of it on a well known title, and the settings it describes for itself. */
@Composable
fun ScraperScreen(s: Screen.InScraper, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val l = store.saved.nuvio.firstOrNull { it.url == s.url }; val x = l?.scrapers?.firstOrNull { it.id == s.id }
    if (l == null || x == null) return LaunchedEffect(Unit) { nav.leave(s) }
    val edge = if (wide) 56.dp else 20.dp
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    val k = l.url + "|" + x.id
    // What it describes, read once; null while it is asked.
    var form by remember { mutableStateOf<Result<List<ScraperField>>?>(null) }
    var asked by remember { mutableIntStateOf(0) }
    LaunchedEffect(asked) { form = null; form = store.scraperForm(l, x) }
    val fields = form?.getOrNull().orEmpty()
    // What is changed, until it is saved; text in boxes of its own.
    val draft = remember(fields) { mutableStateMapOf<String, JsonElement>().apply { for (f in fields) if (f.key.isNotEmpty()) (l.values[x.id]?.get(f.key) ?: f.default)?.let { put(f.key, it) } } }
    val texts = remember(fields) { mutableMapOf<String, TextFieldState>() }
    fun textOf(f: ScraperField) = texts.getOrPut(f.key) { TextFieldState((draft[f.key] as? JsonPrimitive)?.contentOrNull.orEmpty()) }
    fun save() {
        val out = buildJsonObject {
            for (f in fields) when (f.type) {
                "text" -> put(f.key, textOf(f).text.toString().trim())
                "number" -> textOf(f).text.toString().trim().let { t -> t.toLongOrNull()?.let { put(f.key, it) } ?: t.toDoubleOrNull()?.let { put(f.key, it) } }
                "toggle", "select" -> draft[f.key]?.let { put(f.key, it) }
            }
        }
        store.setScraper(l, x, out); store.notice = tr("Saved")
    }
    val busy = store.busy["test:$k"] == true; val tried = store.tested[k]
    // Its lines in groups, each under the header before it.
    val groups = remember(fields) { fields.fold(mutableListOf<Pair<String?, MutableList<ScraperField>>>()) { a, f -> if (f.type == "header") a += f.label to mutableListOf() else { if (a.isEmpty()) a += null to mutableListOf(); a.last().second += f }; a }.filter { it.second.isNotEmpty() } }
    val settable = fields.any { it.key.isNotEmpty() }
    Column(Modifier.fillMaxSize().ground().clearOfTop()) {
        Margins(70.dp, 70.dp) { val barred = rememberLazyListState(); LazyColumn(Modifier.weight(1f).fillMaxWidth().scrollBar(barred), barred, contentPadding = PaddingValues(edge, 24.dp, edge, 32.dp)) {
            item {
                Row(Modifier.widthIn(max = 760.dp).fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    BackKey(nav)
                    Logo(x.logo, x.name, 52.dp)
                    Column(Modifier.weight(1f)) { Txt(x.name, type.title); Txt(listOfNotNull(l.name, x.version.ifEmpty { null }?.let { "v$it" }).joinToString("  ·  "), type.small, Modifier.padding(top = 3.dp)) }
                }
            }
            if (x.about != null) item { Txt(x.about, type.small, Modifier.widthIn(max = 760.dp).padding(top = 14.dp), 4) }
            item {
                Card(Modifier.padding(top = 20.dp)) {
                    val on = l.on(x)
                    Line(tr("Asked at each Play"), null, Modifier.focusRequester(first), { store.turn(l, x) }) { Knob(on) }
                    Rule()
                    Line(tr("Try it"), tried ?: tr("Looks for streams for The Matrix, or Breaking Bad's first episode, with these settings"), onClick = { if (!busy) store.testScraper(l, x) },
                        noteColour = when (store.testFound[k]) { null -> Ink.mute; true -> Ink.pandan; false -> Ink.chili }) {
                        if (busy) Busy() else Box(Modifier.size(34.dp).background(Ink.pandan, RoundedCornerShape(17.dp)), Alignment.Center) { Icon(Icons.play, 16.dp, Ink.on) }
                    }
                }
            }
            when {
                form == null -> item { Row(Modifier.padding(top = 26.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Busy(); Txt(tr("Asking it for its settings…"), type.small) } }
                form!!.isFailure -> item { Card(Modifier.padding(top = 26.dp)) { Line(tr("It didn't give its settings. Try again"), form!!.exceptionOrNull()?.message, onClick = { asked++ }) { Icon(Icons.refresh, 18.dp, Ink.mute) } } }
                // Its list may say it has settings when its code has none: that is said, so they aren't looked for here.
                !settable -> item { Txt(if (x.settings) tr("{1} lists settings for it, but it has none yet.", l.name) else tr("It has no settings of its own."), type.small, Modifier.padding(top = 26.dp, start = 4.dp), 2) }
                else -> items(groups.size) { g ->
                    val (head, lines) = groups[g]
                    Column(Modifier.padding(top = 26.dp)) {
                        Txt((head ?: tr("Settings")).uppercase(), type.small.copy(color = Ink.mute, letterSpacing = androidx.compose.ui.unit.TextUnit(1.2f, androidx.compose.ui.unit.TextUnitType.Sp)), Modifier.padding(start = 4.dp, bottom = 8.dp))
                        Card {
                            lines.forEachIndexed { i, f ->
                                if (i > 0) Rule()
                                when (f.type) {
                                    "info" -> Txt(listOfNotNull(f.label.ifEmpty { null }, f.about).joinToString("\n"), type.small, Modifier.padding(16.dp), 6)
                                    "toggle" -> { val on = (draft[f.key] as? JsonPrimitive)?.let { it.booleanOrNull ?: (it.contentOrNull == "true") } ?: false
                                        Line(f.label, f.about, onClick = { draft[f.key] = JsonPrimitive(!on) }) { Knob(on) } }
                                    "select" -> { val now = (draft[f.key] as? JsonPrimitive)?.contentOrNull; val at = f.options.indexOfFirst { it.second == now }
                                        Line(f.label, f.about, onClick = { nav.sheet = Sheet(f.label, f.about, f.options.map { o -> o.first to { draft[f.key] = JsonPrimitive(o.second) } }, at) }) {
                                            Txt(f.options.getOrNull(at)?.first ?: "", type.small.copy(color = Ink.pandan)); Icon(Icons.forward, 14.dp, Ink.mute)
                                        } }
                                    else -> Column(Modifier.fillMaxWidth().padding(16.dp)) {
                                        Txt(f.label, type.label, Modifier.padding(bottom = 10.dp))
                                        Field(textOf(f), f.hint ?: "", Modifier.fillMaxWidth(), ImeAction.Done, numeric = f.type == "number", most = 12, hidden = f.secret, ground = Ink.base) { }
                                        if (f.about != null) Txt(f.about, type.small, Modifier.padding(top = 8.dp), 3)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } }
        // Saving stays at hand however long the settings are.
        if (settable && form?.isSuccess == true) Box(Modifier.fillMaxWidth().background(Ink.panel).padding(horizontal = edge, vertical = 12.dp)) {
            Row(Modifier.widthIn(max = 760.dp).fillMaxWidth(), Arrangement.spacedBy(10.dp, Alignment.End), Alignment.CenterVertically) {
                Button(tr("Back to as it came"), look = Look.Quiet) { store.setScraper(l, x, JsonObject(emptyMap())); asked++ }
                Button(tr("Save"), look = Look.Primary) { save() }
            }
        }
    }
}

/** Lines that belong together, in one card. */
@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.widthIn(max = 760.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(16.dp)), content = content)

@Composable
private fun Rule() = Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(1.dp).background(Ink.line))

/** One line of a card: what it is, a word on it, and what it is set to at its end. */
@Composable
private fun Line(name: String, note: String?, modifier: Modifier = Modifier, onClick: () -> Unit, noteColour: Color = Ink.mute, end: @Composable RowScope.() -> Unit) {
    val type = LocalType.current
    Row(modifier.fillMaxWidth().pressable(16.dp, onClick = onClick).heightIn(min = 58.dp).padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Txt(name, type.label); if (note != null) Txt(note, type.small.copy(color = noteColour), Modifier.padding(top = 3.dp), 3) }
        end()
    }
}

/** A switch, as it is set. */
@Composable
private fun Knob(on: Boolean) = Box(Modifier.size(46.dp, 28.dp).background(if (on) Ink.pandan else Ink.line, RoundedCornerShape(14.dp)).padding(3.dp), if (on) Alignment.CenterEnd else Alignment.CenterStart) {
    Box(Modifier.size(22.dp).background(if (on) Ink.on else Ink.mute, RoundedCornerShape(11.dp)))
}