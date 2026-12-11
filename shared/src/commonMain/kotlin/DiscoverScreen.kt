package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** The Extensions page's tabs: Discover, Installed, Updates, each with how many where that says something. */
@Composable
fun PaneTabs(s: Screen.Extensions, first: FocusRequester) {
    val store = LocalStore.current; val type = LocalType.current
    val counts = mapOf(Pane.Installed to store.saved.installed.size + store.saved.addons.size, Pane.Updates to store.updates)
    Margins(24.dp, 24.dp) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(6.dp), verticalAlignment = Alignment.CenterVertically) {
        items(Pane.entries) { p ->
            val on = s.tab == p
            Row(
                Modifier.then(if (on) Modifier.focusRequester(first) else Modifier).pressable(20.dp) { s.tab = p; s.came = null }
                    .background(if (on) Ink.ivory else Ink.raised, RoundedCornerShape(20.dp)).height(40.dp).padding(horizontal = 16.dp),
                Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
            ) {
                Txt(p.label, type.label.copy(color = if (on) Ink.base else Ink.ivory))
                val n = counts[p] ?: 0
                if (n > 0) Box(Modifier.background(if (p == Pane.Updates) Ink.pandan else if (on) Ink.base.copy(alpha = .14f) else Ink.base, RoundedCornerShape(10.dp)).padding(horizontal = 7.dp, vertical = 1.dp)) {
                    Txt(n.toString(), type.small.copy(color = if (p == Pane.Updates) Ink.on else if (on) Ink.base else Ink.mute))
                }
            }
        }
    } }
}

/** The app's language, as Discover's languages are coded: "zh-Hant" is zh. */
fun appLanguage() = languageCodeOf(Lang.code) ?: "en"
/** The language chosen, as said on its chip: one, all, or the app's own with English. */
fun Finding.languageSaid() = language?.let(::spokenLanguage) ?: if (!mine) tr("All languages") else if (appLanguage() == "en") spokenLanguage("en") else tr("{1} and English", spokenLanguage(appLanguage()))

/** Discover's extensions, as narrowed: most recently changed first, or by name; searched for, the best answers first. */
@Composable
fun discoverShown(f: Finding): List<Offer> {
    val store = LocalStore.current; val d = store.discovery
    LaunchedEffect(store.saved.repos, store.saved.nuvio, store.saved.addons.size) { d.ownChanged() }
    val q = f.text.text.toString().trim()
    val adult = store.prefs.adult
    return remember(d.offers, d.seen, q, f.purpose, f.language, f.mine, f.from, f.working, f.order, adult, Lang.code) {
        val how = scorer(q)
        // A search that names a language is that language's, whatever the filter says.
        val asksLanguage = q.isNotEmpty() && Asking.asked(q).languages.isNotEmpty()
        val mine = setOf(appLanguage(), "en")
        val scored = d.offers.filter { o -> (adult || !o.nsfw) && (f.purpose == Purpose.All || f.purpose in o.purposes) && (f.from == null || o.eco == f.from) && (!f.working || o.working != false) &&
            (asksLanguage || if (f.language != null) o.language == f.language else !f.mine || o.language == null || o.language in mine) }
            .map { it to (if (q.isEmpty()) 1 else how(it)) }.filter { it.second > 0 }
        val ordered = if (f.order == Order.Name) scored.sortedBy { it.first.name.lowercase() } else scored.sortedByDescending { d.seen[it.first.key]?.second ?: 0L }
        (if (q.isEmpty()) ordered else ordered.sortedByDescending { it.second }).map { it.first }
    }
}

/** A row on Discover's front: its name, its extensions, how many it has in all, what See all picks. */
class OfferRow(val key: String, val title: String, val offers: List<Offer>, val count: Int, val purpose: Purpose? = null, val start: Boolean = false, val why: Map<String, String> = emptyMap())

/**
 * Discover's front, while nothing is searched or narrowed but by language: Start here (the picks, first while the person is new),
 * their own lists, then a row for each thing a person comes for. Each row's best first: working, with a picture, not to be set up first.
 */
@Composable
fun discoverRows(f: Finding, shown: List<Offer>): List<OfferRow> {
    val store = LocalStore.current; val d = store.discovery
    val front = f.text.text.isEmpty() && f.purpose == Purpose.All && f.from == null
    val newcomer = store.saved.installed.size + store.saved.addons.size + store.saved.nuvio.sumOf { l -> l.scrapers.count(l::on) } < 3
    val closed = store.prefs.picksClosed == picksMark
    return remember(shown, front, newcomer, closed, d.own, store.saved.installed.size, store.saved.addons.size, Lang.words) {
        if (!front || shown.isEmpty()) return@remember emptyList()
        fun best(l: List<Offer>) = l.sortedByDescending { (if (it.working == true) 4 else 0) + (if (it.icon != null) 2 else 0) - (if (it.setup) 6 else 0) - (if (d.installed(it)) 1 else 0) }
        val pickedHere = if (closed) emptyList() else picked(shown).filter { !d.installed(it.first) }
        val start = pickedHere.takeIf { it.isNotEmpty() }?.let { p -> OfferRow("start", if (newcomer) tr("Start here") else tr("Picked by CineXDR+"), p.map { it.first }, p.size, start = newcomer, why = p.associate { it.first.key to it.second }) }
        val mineRow = shown.filter { it.list in d.own }.takeIf { it.isNotEmpty() }?.let { l -> OfferRow("own", tr("From your lists"), best(l).take(12), l.size) }
        val kinds = listOf(Purpose.Asian, Purpose.Anime, Purpose.Live, Purpose.Films, Purpose.Manga, Purpose.Novels, Purpose.Subtitles, Purpose.Torrents, Purpose.Music).mapNotNull { p ->
            val l = shown.filter { p in it.purposes }
            if (l.size < 3) null else OfferRow("p" + p.name, p.named, best(l).take(10), l.size, p)
        }
        // New to it: the picks first. Settled in: they come after what the person came for.
        listOfNotNull(start?.takeIf { it.start }, mineRow) + kinds + listOfNotNull(start?.takeIf { !it.start })
    }
}

/** Discover: a search, what it's for, a few filters, then rows on its front, and every extension as cards. */
fun LazyListScope.discover(s: Screen.Extensions, nav: Nav, shown: List<Offer>, rows: List<OfferRow>, columns: Int) {
    val f = s.find
    item(key = "find") {
        val d = LocalStore.current.discovery
        // Searches people make, of a language and a kind, as a ticker; those Discover has nothing for are left out.
        val ticker = remember(d.offers, Lang.words) { searchExamples.map { tr(it) }.filter { e -> val how = scorer(e); d.offers.isEmpty() || d.offers.any { how(it) > 0 } }.map { tr("Try “{1}”", it) } }
        Field(f.text, tr("What do you want to watch or read?"), Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(top = 6.dp), icon = Icons.search, ticker = ticker, down = f.chips) {}
    }
    item(key = "purposes") {
        val store = LocalStore.current
        val have = remember(store.discovery.offers) { store.discovery.offers.flatMap { it.purposes }.toSet() }
        Margins(24.dp, 24.dp) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(6.dp)) {
            items(Purpose.entries.filter { it == Purpose.All || it in have || f.purpose == it }) { p -> Chip(p.named, f.purpose == p, if (f.purpose == p) Modifier.focusRequester(f.chips) else Modifier) { f.purpose = p } }
        } }
    }
    item(key = "address") { Address(f) }
    item(key = "filters") { Filters(f, nav, shown.size) { s.came = s.tab; s.kind = Kind.CloudStream; s.tab = Pane.Installed } }
    if (f.changing) item(key = "directory") { DirectoryPanel(f) }
    item(key = "state") { Reading(shown.isEmpty(), f) { k -> s.came = s.tab; s.kind = k; s.tab = Pane.Installed } }
    for (r in rows) item(key = "row " + r.key) { Shelf(r, f, nav) }
    if (rows.isNotEmpty()) item(key = "all") {
        Row(Modifier.padding(top = 26.dp, bottom = 4.dp), Arrangement.spacedBy(12.dp), Alignment.Bottom) { Txt(tr("All extensions"), LocalType.current.row); Txt(counted(shown.size, "extension"), LocalType.current.small, Modifier.padding(bottom = 2.dp)) }
    }
    items(shown.chunked(columns), key = { "o" + it[0].key }, contentType = { 1 }) { line ->
        Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(10.dp)) {
            for (o in line) OfferCard(o, Modifier.weight(1f).fillMaxHeight(), f) { f.opened = o.key; nav.push(Screen.Offered(o.key)) }
            if (line.size < columns) Spacer(Modifier.weight(1f))
        }
    }
}

/** A row of the front: its name and how many, See all, and its extensions side by side. Start here stands out, and can be closed. */
@Composable
private fun Shelf(r: OfferRow, f: Finding, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val w = if (wide) 262.dp else 230.dp
    val box = if (r.start) Modifier.padding(top = 18.dp).background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Ink.pandan.copy(alpha = .14f), Ink.raised.copy(alpha = .6f))), RoundedCornerShape(22.dp)).padding(vertical = 16.dp)
        else Modifier.padding(top = 22.dp)
    Column(box) {
        Row(Modifier.fillMaxWidth().padding(horizontal = if (r.start) 16.dp else 0.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Txt(if (r.start) "✨ " + r.title else r.title, type.row, maxLines = 1)
            if (r.start) Box(Modifier.background(Ink.pandan, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp)) { Txt(tr("Picked by CineXDR+"), type.small.copy(color = Ink.on, fontSize = TextUnit(11f, TextUnitType.Sp))) }
            else Txt(counted(r.count, "extension"), type.small)
            Spacer(Modifier.weight(1f))
            if (r.purpose != null) Box(Modifier.pressable(14.dp) { f.purpose = r.purpose }.padding(horizontal = 8.dp, vertical = 6.dp)) { Txt(tr("See all"), type.label.copy(color = Ink.pandan)) }
            if (r.start) Box(Modifier.pressable(16.dp) { store.setPrefs { it.copy(picksClosed = picksMark) } }.size(32.dp), Alignment.Center) { Icon(Icons.close, 16.dp, Ink.mute) }
        }
        if (r.start) Txt(tr("A few good ones to begin with"), type.small, Modifier.padding(start = 16.dp, top = 2.dp))
        Margins(24.dp, 24.dp) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).padding(top = 10.dp).then(if (r.start) Modifier else Modifier.bleed(RING)).focusGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(horizontal = if (r.start) 16.dp else RING)) {
            items(r.offers, key = { it.key }) { o -> OfferTile(o, w, r.why[o.key], f) { f.opened = o.key; nav.push(Screen.Offered(o.key)) } }
        } }
    }
}

/** A colour for each thing an extension is for: its tile's band, its letter, its page's head. */
val Purpose.hue get() = androidx.compose.ui.graphics.Color(when (this) {
    Purpose.Films -> 0xFF3B62A8; Purpose.Anime -> 0xFF8A4FB5; Purpose.Asian -> 0xFFB0407E; Purpose.Live -> 0xFF2F8C5E; Purpose.Manga -> 0xFFB5733A
    Purpose.Novels -> 0xFFA08A35; Purpose.Music -> 0xFF2F8A9C; Purpose.Subtitles -> 0xFF6A6F86; Purpose.Torrents -> 0xFF9C4040; Purpose.All -> 0xFF5A6070
})
/** The most particular of what it's for: an Asian drama site is that before it is one of films and series. */
val Offer.mainly get() = listOf(Purpose.Torrents, Purpose.Subtitles, Purpose.Live, Purpose.Asian, Purpose.Anime, Purpose.Manga, Purpose.Novels, Purpose.Music, Purpose.Films).firstOrNull { it in purposes }
    ?: when (eco) { Ecosystem.Mihon -> Purpose.Manga; Ecosystem.Aniyomi -> Purpose.Anime; Ecosystem.LNReader -> Purpose.Novels; else -> null }
/** What an extension's colour is: that of what it's mainly for. */
val Offer.hue get() = (mainly ?: Purpose.All).hue

/** Its picture over its first letter, on its colour: where the picture is missing or doesn't load, the letter shows. */
@Composable
fun OfferLogo(o: Offer, size: androidx.compose.ui.unit.Dp) {
    val shape = RoundedCornerShape(size / 4)
    Box(Modifier.size(size).background(o.hue, shape).clip(shape), Alignment.Center) {
        Txt(o.name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "•", LocalType.current.row.copy(color = androidx.compose.ui.graphics.Color.White, fontSize = TextUnit(size.value * .42f, TextUnitType.Sp)))
        if (o.icon != null) coil3.compose.AsyncImage(o.icon, null, Modifier.matchParentSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
    }
}

/** One extension on a row: a band of its colour, its picture, name, a word, what it's for, and Install. */
@Composable
private fun OfferTile(o: Offer, w: androidx.compose.ui.unit.Dp, why: String?, f: Finding, onOpen: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val back = remember { FocusRequester() }
    if (store.platform.keys && f.opened == o.key) LaunchedEffect(Unit) { back.take(); f.opened = null }
    Box(Modifier.width(w).focusRequester(back).pressable(18.dp, onClick = onOpen).background(Ink.raised, RoundedCornerShape(18.dp))) {
        Box(Modifier.matchParentSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(0f to o.hue.copy(alpha = .38f), .42f to o.hue.copy(alpha = 0f)), RoundedCornerShape(18.dp)))
        Column(Modifier.padding(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                OfferLogo(o, 48.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Txt(o.name, type.label)
                    Tag(o.mainly?.label ?: o.language?.uppercase() ?: o.eco.tag)
                }
            }
            Txt(whatFor(o), type.small.copy(color = Ink.ivory.copy(alpha = .8f)), Modifier.padding(top = 10.dp).height(34.dp), 2)
            if (why != null) Txt(why, type.small.copy(color = Ink.pandan), Modifier.padding(top = 4.dp), 2)
            Row(Modifier.padding(top = 10.dp).height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).clipToBounds(), Arrangement.spacedBy(6.dp)) { Status(o); Tag(o.roleTag, Ink.ivory) }
                Action(o, false)
            }
        }
    }
}

/** Whether it works, or must be set up first; else which app's. */
@Composable
private fun Status(o: Offer) = when {
    o.working == false -> Tag(tr("Down"), Ink.chili)
    o.setup -> Tag("⚙ " + tr("Needs setting up"), androidx.compose.ui.graphics.Color(0xFFE0A84A))
    o.working == true -> Tag("● " + tr("Working"), Ink.pandan)
    else -> Tag(o.eco.tag)
}

/** What happens now that one is installed, with the way there: Home with it chosen, or Explore to play a film. Goes by itself. */
@Composable
fun DoneNote(nav: Nav, modifier: Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val d = store.discovery
    val done = d.done ?: return
    LaunchedEffect(done) { kotlinx.coroutines.delay(12_000); if (d.done === done) d.done = null }
    val o = done.offer
    val addon = o.addon?.addon
    val source: Source? = when {
        o.plugin != null -> d.mine(o)?.sources?.firstOrNull()
        addon != null && addon.catalogs.any { !it.needs } -> store.sources.firstOrNull { it.addon == addon.base }
        else -> null
    }
    val title = when { o.scraper != null -> tr("{1} is on", o.name); addon != null -> tr("{1} added", o.name); else -> tr("{1} is installed", o.name) }
    val note = when {
        o.eco == Ecosystem.Mihon -> tr("It's a source on Home: its manga open in the reader.")
        o.eco == Ecosystem.LNReader -> tr("It's a source on Home: its novels open in the reader.")
        o.plugin != null -> tr("It's a source on Home: its rows and its search are there.")
        source != null -> tr("Its rows are on Home, as a source of their own.")
        done.cinemeta -> tr("It's asked when you play a film or series. Cinemeta was added for its titles.")
        else -> tr("It's asked when you play a film or series.")
    }
    val go = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(done) { go.take() }
    Row(modifier.widthIn(max = 720.dp).fillMaxWidth().background(Ink.panel, RoundedCornerShape(18.dp)).background(Ink.pandan.copy(alpha = .1f), RoundedCornerShape(18.dp)).padding(14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        OfferLogo(o, 44.dp)
        Column(Modifier.weight(1f)) { Txt("✓ " + title, type.label); Txt(note, type.small, Modifier.padding(top = 2.dp), 2) }
        Button(if (source != null) tr("Open it") else tr("Find a film"), look = Look.Primary, modifier = Modifier.focusRequester(go)) {
            d.done = null
            if (source != null) store.choose(source)
            nav.stack.clear(); nav.tab = if (source != null) Tab.Home else Tab.Explore
        }
        Box(Modifier.pressable(16.dp) { d.done = null }.size(32.dp), Alignment.Center) { Icon(Icons.close, 16.dp, Ink.mute) }
    }
}

@Composable
private fun Filters(f: Finding, nav: Nav, count: Int, byAddress: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val d = store.discovery
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Margins(24.dp, 24.dp) { Row(Modifier.horizontalScroll(rememberScrollState()).focusGroup().padding(6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Chip(tr("Language: {1}", f.languageSaid()), f.language != null || f.mine) {
                val codes = d.offers.mapNotNull { it.language }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
                val yours = if (appLanguage() == "en") spokenLanguage("en") else tr("{1} and English", spokenLanguage(appLanguage()))
                nav.sheet = Sheet(tr("Language"), null, listOf(yours to { f.language = null; f.mine = true }, tr("All languages") to { f.language = null; f.mine = false }) + codes.map { c -> spokenLanguage(c) to { f.language = c } },
                    if (f.language != null) codes.indexOf(f.language) + 2 else if (f.mine) 0 else 1)
            }
            // Which app's: a quiet filter, for one who knows what they are after.
            Chip(tr("From: {1}", f.from?.tag ?: tr("All")), f.from != null) {
                // Every kind this device runs, those with nothing yet too: choosing one says how to add its lists.
                val ecos = Ecosystem.entries.filter { e -> store.platform.reads || (e != Ecosystem.Mihon && e != Ecosystem.Aniyomi) }
                nav.sheet = Sheet(tr("Extensions"), null, listOf(tr("All") to { f.from = null }) + ecos.map { e -> e.tag to { f.from = e } }, if (f.from == null) 0 else ecos.indexOf(f.from) + 1)
            }
            Chip(tr("Working only"), f.working) { f.working = !f.working }
            Chip(tr("Sort: {1}", f.order.label), false) { nav.sheet = Sheet(tr("Sort"), null, Order.entries.map { o -> o.label to { f.order = o } }, f.order.ordinal) }
        } }
        // On a phone the counts get a line of their own, above the buttons: beside them they were squeezed to a word a line.
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
            val narrow = maxWidth < 560.dp
            @Composable fun Counts(m: Modifier) = Row(m, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                if (d.loading) Busy(Modifier.size(18.dp))
                Column(Modifier.weight(1f)) {
                    if (d.offers.isNotEmpty()) Txt(tr("{1} from {2}", counted(count, "extension"), counted(d.lists, "list")), type.small, maxLines = 2)
                    if (d.unreached > 0 && !d.loading) Txt(tr("Not reached this time: {1}", counted(d.unreached, "list")), type.small.copy(color = Ink.mute), maxLines = 2)
                }
            }
            // One's own list, add-on or Nuvio list by its address: where the Installed tab takes it.
            @Composable fun Buttons() {
                Button(tr("Add by address"), Icons.plus, Look.Quiet) { byAddress() }
                Button(tr("Change directory"), look = Look.Quiet) { f.changing = !f.changing }
            }
            if (narrow) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Counts(Modifier.fillMaxWidth())
                Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Buttons() }
            } else Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Counts(Modifier.weight(1f)); Buttons()
            }
        }
    }
}

/** Where Discover finds extensions, as the person chose; the ecosystems' own lists where they chose none. */
@Composable
private fun DirectoryPanel(f: Finding) {
    val store = LocalStore.current; val type = LocalType.current; val d = store.discovery
    val text = remember { TextFieldState(store.prefs.directory) }
    val scope = rememberCoroutineScope()
    var trying by remember { mutableStateOf(false) }
    fun use() {
        val a = listAddresses(text.text.toString()).firstOrNull() ?: return
        if (trying) return
        trying = true
        scope.launch {
            try {
                val got = try { Directory.read(a, store.platform.fetch(a)) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { null }
                if (got.isNullOrEmpty()) store.notice = tr("That address is not a directory or a list")
                else { store.setPrefs { it.copy(directory = a) }; d.reset(); f.changing = false; text.setTextAndPlaceCursorAtEnd(a) }
            } finally { trying = false }
        }
    }
    Column(Modifier.widthIn(max = 760.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(16.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Txt(tr("Directory"), type.label)
        Txt(tr("Discover reads the lists a directory names. Without one, it reads CS Asian and each kind's own: CloudStream's community lists, Stremio's add-on collection, keiyoushi's for Mihon, yuzono's for Aniyomi, Nuvio's scrapers and its community's lists, and LNReader's."), type.small, maxLines = 4)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Field(text, tr("Address of a directory or a list"), Modifier.weight(1f), ImeAction.Done, ground = Ink.base) { use() }
            if (trying) Busy() else Button(tr("Use it"), look = Look.Primary) { use() }
        }
        if (store.prefs.directory.isNotBlank()) Button(tr("Back to each kind's own lists"), look = Look.Quiet) { store.setPrefs { it.copy(directory = "") }; d.reset(); text.setTextAndPlaceCursorAtEnd(""); f.changing = false }
    }
}

/** While the lists are read, and when nothing is left after the filters. */
@Composable
private fun Reading(empty: Boolean, f: Finding, addList: (Kind) -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val d = store.discovery
    when {
        d.offers.isEmpty() && d.loading -> Row(Modifier.padding(top = 20.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Busy(); Txt(tr("Reading the lists…"), type.body) }
        d.offers.isEmpty() -> Row(Modifier.padding(top = 20.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Txt(tr("The lists didn't answer. Try again in a moment"), type.body, Modifier.weight(1f, false), 2); Button(tr("Try again"), Icons.refresh) { d.refresh() }
        }
        // One app's chosen that has nothing yet (no list of it added): how to have some.
        empty && f.from != null && d.offers.none { it.eco == f.from } && !d.loading -> Column(Modifier.widthIn(max = 760.dp).padding(top = 20.dp).background(Ink.raised, RoundedCornerShape(16.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Txt(tr("No {1} extensions yet.", f.from!!.tag), type.label)
            Txt(tr("Add one of its lists by its address, and its extensions show here."), type.small, maxLines = 3)
            Button(tr("Add by address"), Icons.plus, Look.Primary) { addList(f.from!!.kind) }
        }
        empty -> Column(Modifier.padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Txt(tr("Nothing matches."), type.body)
            // One word that finds nothing may be a list's short code (csasian).
            val word = f.text.text.toString().trim()
            if (Regex("^!?[A-Za-z0-9_-]{3,40}$").matches(word) && !looksLikeAddress(word)) {
                val scope = rememberCoroutineScope()
                if (store.busy["repo"] == true) Busy() else Button(tr("Add “{1}” as a short code", word), Icons.plus) { scope.launch { if (store.addRepo(word).await()) f.text.setTextAndPlaceCursorAtEnd("") } }
            }
        }
    }
}

/** A small word on a card: what it's for, which app's, whether it works. */
@Composable
private fun Tag(text: String, color: androidx.compose.ui.graphics.Color = Ink.mute) =
    Box(Modifier.background(Ink.base, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp)) { Txt(text, LocalType.current.small.copy(color = color, fontSize = TextUnit(11.5f, TextUnitType.Sp))) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Tags(o: Offer) = FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    if (o.working == false) Tag(tr("Down"), Ink.chili)
    if (o.setup) Tag("⚙ " + tr("Needs setting up"), androidx.compose.ui.graphics.Color(0xFFE0A84A))
    // A sentence made from what it's for says that and its language already: only the maker's own words need them beside.
    if (o.about != null) { o.purposes.take(2).forEach { Tag(it.label) }; o.language?.let { Tag(it.uppercase()) } }
    if (o.nsfw) Tag("18+", Ink.chili)
    Tag(o.roleTag, Ink.ivory)
    Tag(o.eco.tag)
}

/** One extension: its picture, its name, what it's for in a sentence, a few words, and Install. */
@Composable
private fun OfferCard(o: Offer, modifier: Modifier, f: Finding, onOpen: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val back = remember { FocusRequester() }
    if (store.platform.keys && f.opened == o.key) LaunchedEffect(Unit) { back.take(); f.opened = null }
    Row(
        modifier.focusRequester(back).pressable(16.dp, onClick = onOpen).background(Ink.raised, RoundedCornerShape(16.dp)).padding(14.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        OfferLogo(o, 48.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Txt(o.name, if (o.working == false) type.label.copy(color = Ink.mute) else type.label)
            Txt(whatFor(o), type.small.copy(color = Ink.ivory.copy(alpha = .8f)), maxLines = 2)
            Box(Modifier.padding(top = 2.dp)) { Tags(o) }
        }
        Action(o, wide)
    }
}

/** Install, or that it is: on a narrow screen, or a tile, as a sign alone. One to set up first says so, plainly. */
@Composable
private fun Action(o: Offer, wide: Boolean) {
    val store = LocalStore.current; val type = LocalType.current; val d = store.discovery
    when {
        d.busy(o) -> Busy()
        d.installed(o) -> Row(Modifier.padding(horizontal = 6.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) { Icon(Icons.check, 18.dp, Ink.pandan); if (wide) Txt(tr("Installed"), type.small.copy(color = Ink.pandan)) }
        d.not(o) != null -> Unit
        o.setup -> if (wide) Button(tr("Set up")) { d.install(o) } else Box(Modifier.pressable(22.dp) { d.install(o) }.size(44.dp).background(Ink.line, RoundedCornerShape(22.dp)), Alignment.Center) { Icon(Icons.settings, 20.dp, Ink.ivory) }
        wide -> Button(tr("Install"), look = Look.Primary) { d.install(o) }
        else -> Box(Modifier.pressable(22.dp) { d.install(o) }.size(44.dp).background(Ink.pandan, RoundedCornerShape(22.dp)), Alignment.Center) { Icon(Icons.plus, 20.dp, Ink.on) }
    }
}

/** What there is to update, each on its own or all at once. */
fun LazyListScope.updates(nav: Nav) {
    item(key = "updates head") {
        val store = LocalStore.current; val type = LocalType.current
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Txt(if (store.updates > 0) tr("{1} to update", store.updates) else tr("Everything is up to date"), type.row, Modifier.weight(1f))
            if (store.busy["refresh"] == true) Busy() else Button(tr("Check for updates"), Icons.refresh) { store.refreshRepos() }
            if (store.updates > 1) Button(tr("Update {1}", store.updates), null, Look.Primary) { store.updateAll() }
        }
    }
    item(key = "updates list") {
        val store = LocalStore.current; val type = LocalType.current
        val due = store.saved.repos.flatMap { r -> store.installedOf(r).mapNotNull { i -> store.newer(i, r)?.let { Triple(r, i, it) } } }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for ((r, i, newer) in due) Row(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(16.dp)).padding(14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Logo(i.info.iconUrl?.replace("%size%", "128"), i.info.name, 44.dp)
                Column(Modifier.weight(1f)) { Txt(i.info.name, type.label); Txt(r.name + "  ·  " + tr("Version {1}", newer.version), type.small, Modifier.padding(top = 2.dp)) }
                if (store.busy[r.url + newer.internalName] == true) Busy() else Button(tr("Update it")) { store.updateOne(i, r) }
            }
            if (due.isEmpty()) Txt(tr("Extensions update by themselves when that is on, under Installed."), type.small, Modifier.padding(top = 6.dp), 2)
        }
    }
}

/**
 * One extension in full, as VS Code shows one: a head in its colour with what can be done, then what it's for, how it works,
 * what one gets, and what is good to know beside (below, on a phone).
 */
@Composable
fun OfferScreen(s: Screen.Offered, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current; val d = store.discovery
    val o = d.offers.firstOrNull { it.key == s.key } ?: return LaunchedEffect(Unit) { nav.leave(s) }
    val edge = if (wide) 56.dp else 20.dp
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    val mine = d.mine(o); val installed = d.installed(o)
    val buttons = @Composable {
        when {
            d.busy(o) -> Busy()
            !installed && d.not(o) == null -> if (o.setup) Button(tr("Set up"), Icons.settings, modifier = Modifier.focusRequester(first)) { d.install(o) } else Button(tr("Install"), Icons.plus, Look.Primary, Modifier.focusRequester(first)) { d.install(o) }
            installed -> {
                val settings = mine?.hasSettings == true || o.scraper != null
                if (settings) Button(tr("Its settings"), Icons.settings, modifier = Modifier.focusRequester(first)) { if (o.scraper != null) nav.push(Screen.InScraper(o.list, o.id)) else if (o.eco == Ecosystem.Mihon) nav.push(Screen.SourceSettings(mine!!.key)) else store.openSettings(mine!!) }
                Button(tr("Remove it"), look = if (settings) Look.Quiet else Look.Plain, modifier = if (settings) Modifier else Modifier.focusRequester(first)) {
                    nav.sheet = Sheet(tr("Remove {1}?", o.name), null, listOf(tr("Keep it") to {}, tr("Remove it") to { d.remove(o); Unit }))
                }
            }
            else -> Box(Modifier.focusRequester(first).pressable(16.dp) { store.notice = d.not(o) }.padding(8.dp)) { Txt(tr("Down"), type.label.copy(color = Ink.chili)) }
        }
        store.saved.repos.firstOrNull { it.url.trimEnd('/') == o.list.trimEnd('/') }?.let { r -> Button(tr("Its list"), look = Look.Quiet) { nav.push(Screen.InList(r.url)) } }
        store.saved.nuvio.firstOrNull { it.url == o.list }?.let { l -> Button(tr("Its list"), look = Look.Quiet) { nav.push(Screen.InNuvio(l.url)) } }
    }
    val about = @Composable {
        Column {
            Heading(tr("What it's for"))
            Txt(o.about ?: whatFor(o), type.body, Modifier.widthIn(max = 760.dp), 8)
            Heading(tr("How it works"))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                steps(o).forEachIndexed { i, step ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.size(26.dp).background(o.hue.copy(alpha = .35f), RoundedCornerShape(13.dp)), Alignment.Center) { Txt((i + 1).toString(), type.small.copy(color = Ink.pandan)) }
                        Txt(step, type.body, Modifier.weight(1f).padding(top = 2.dp), 4)
                    }
                }
            }
            Heading(tr("What you get"))
            val gives = gives(o, mine); val cols = if (wide) 2 else 1
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (line in gives.chunked(cols)) Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(10.dp)) {
                    for ((icon, name, note) in line) Row(Modifier.weight(1f).fillMaxHeight().background(Ink.raised, RoundedCornerShape(14.dp)).padding(14.dp), Arrangement.spacedBy(12.dp)) {
                        Icon(icon, 20.dp, Ink.pandan)
                        Column { Txt(name, type.label); Txt(note, type.small, Modifier.padding(top = 2.dp), 3) }
                    }
                    if (line.size < cols) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
    val panel = @Composable { m: Modifier ->
        Column(m.background(Ink.raised, RoundedCornerShape(16.dp)).padding(vertical = 4.dp)) {
            facts(o, mine, d.not(o)).forEachIndexed { i, (name, value, open) ->
                if (i > 0) Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(1.dp).background(Ink.line))
                Row(Modifier.fillMaxWidth().then(if (open != null) Modifier.pressable(12.dp) { store.platform.openPage(open) } else Modifier).padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(14.dp)) {
                    Txt(name, type.small, Modifier.width(if (wide) 96.dp else 88.dp))
                    Txt(value, type.small.copy(color = if (open != null) Ink.pandan else Ink.ivory), Modifier.weight(1f), 4)
                }
            }
        }
    }
    Box(Modifier.fillMaxSize().ground()) {
        Margins(70.dp, 70.dp) { val barred = rememberLazyListState(); LazyColumn(Modifier.fillMaxSize().scrollBar(barred), barred, contentPadding = PaddingValues(bottom = 90.dp)) {
            item {
                // Its head, in its colour.
                Column(Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(o.hue.copy(alpha = .5f), o.hue.copy(alpha = .12f), Ink.base.copy(alpha = 0f)))).clearOfTop().padding(start = edge, end = edge, top = 20.dp, bottom = 18.dp)) {
                    BackKey(nav)
                    Row(Modifier.fillMaxWidth().padding(top = 18.dp), Arrangement.spacedBy(18.dp), Alignment.CenterVertically) {
                        OfferLogo(o, if (wide) 80.dp else 64.dp)
                        Column(Modifier.weight(1f)) {
                            Txt(o.name, type.title, maxLines = 2)
                            Txt(listOf(o.eco.tag, o.version.takeIf { it.isNotBlank() }?.let { tr("Version {1}", it) }).filterNotNull().joinToString("  ·  "), type.small, Modifier.padding(top = 4.dp))
                            Box(Modifier.padding(top = 8.dp)) { Tags(o) }
                        }
                        if (wide) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { buttons() }
                    }
                    if (!wide) Row(Modifier.padding(top = 16.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { buttons() }
                }
            }
            item { RoleCard(o, Modifier.padding(horizontal = edge).padding(top = 4.dp)) }
            item {
                if (wide) Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(28.dp)) {
                    Box(Modifier.weight(1.25f)) { about() }
                    Column(Modifier.weight(1f).padding(top = 56.dp)) { panel(Modifier.fillMaxWidth()) }
                } else Column(Modifier.padding(horizontal = edge)) { about(); Heading(tr("Good to know")); panel(Modifier.fillMaxWidth()) }
            }
        } }
        DoneNote(nav, Modifier.align(Alignment.BottomCenter).padding(16.dp))
    }
}

/** What kind of thing it is, first and plainly: a source of its own on Home, or one that works behind the others. */
@Composable
private fun RoleCard(o: Offer, modifier: Modifier) {
    val type = LocalType.current
    val icon = when (o.role) { Role.Source -> Icons.home; Role.Behind -> Icons.puzzle; Role.Subtitles -> Icons.captions }
    Row(modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(18.dp)).background(o.hue.copy(alpha = .16f), RoundedCornerShape(18.dp)).padding(16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).background(o.hue.copy(alpha = .45f), RoundedCornerShape(24.dp)), Alignment.Center) { Icon(icon, 24.dp, Ink.ivory) }
        Column(Modifier.weight(1f)) { Txt(o.roleTitle, type.row, maxLines = 2); Txt(o.roleSaid, type.body.copy(color = Ink.ivory.copy(alpha = .85f)), Modifier.padding(top = 3.dp), 3) }
    }
}

@Composable
private fun Heading(text: String) = Txt(text.uppercase(), LocalType.current.small.copy(color = Ink.mute, letterSpacing = TextUnit(1.2f, TextUnitType.Sp)), Modifier.padding(top = 26.dp, bottom = 10.dp, start = 2.dp))

/** How it works, in a few plain steps: by kind, and for a Stremio add-on by what it gives. */
fun steps(o: Offer): List<String> {
    val a = o.addon?.addon
    return when {
        o.scraper != null -> listOf(tr("You open a film or series from Cinemeta, Explore or another catalog."), tr("Press Play: your Stremio add-ons are asked first."), tr("If they have nothing that plays, {1} is asked, and its links show under its name.", o.name))
        a != null -> listOfNotNull(
            if (o.setup) tr("Set it up on its own page first: Set up opens it.") else null,
            if (a.catalogs.any { !it.needs }) tr("Its rows show on Home, as a source of their own.") else null,
            if (a.catalogs.any { it.search }) tr("Search looks in it too.") else null,
            if (a.resources.any { it.name == "stream" }) tr("When you press Play on a film or series, it's asked for links.") else null,
            if (Purpose.Torrents in o.purposes) tr("Its links are torrents: they play with a debrid key, or with peers turned on, in Settings.") else null,
            if (a.resources.any { it.name == "subtitles" }) tr("It adds subtitles to whatever you play, and to Find online.") else null,
            if (a.resources.any { it.name == "meta" }) tr("It gives stories, cast and episodes of titles.") else null,
        )
        o.eco == Ecosystem.Mihon -> listOf(tr("Pick it as the source on Home."), tr("Browse or search its manga."), tr("Chapters open in CineXDR+'s reader, where you left off."))
        o.eco == Ecosystem.LNReader -> listOf(tr("Pick it as the source on Home."), tr("Browse or search its novels."), tr("Chapters open in CineXDR+'s reader, where you left off."))
        else -> listOf(tr("Pick it as the source on Home, with the button at the top."), tr("Its rows show there, and Search looks in it."), tr("Press Play: it finds the links, and they play in CineXDR+."))
    }
}

/** Good to know, as name and value: its site (a link), its list, version, devices, what it needs, the sources inside it. */
private fun facts(o: Offer, mine: Installed?, not: String?): List<Triple<String, String, String?>> {
    val site = when {
        o.eco == Ecosystem.LNReader -> o.plugin?.description?.takeIf { it.startsWith("http") }
        o.addon != null -> o.addon.addon.base
        else -> null
    }
    val needs = when {
        o.scraper != null -> tr("Cinemeta, added with it")
        o.setup -> tr("Setting up on its own page")
        o.eco == Ecosystem.Stremio && Purpose.Torrents in o.purposes -> tr("A debrid key, or peers turned on")
        else -> null
    }
    return listOfNotNull(
        site?.let { Triple(tr("Its site"), it.substringAfter("://").removeSuffix("/"), it) },
        Triple(tr("From"), o.listName, null),
        o.version.takeIf { it.isNotBlank() }?.let { Triple(tr("Version"), it, null) },
        Triple(tr("Runs on"), devices(o), null),
        needs?.let { Triple(tr("Needs"), it, null) },
        mine?.sources?.takeIf { it.isNotEmpty() }?.let { s -> Triple(tr("Inside it"), s.joinToString(", ") { it.name }, null) },
        not?.let { Triple(tr("Status"), it, null) },
        if (o.nsfw) Triple(tr("Note"), tr("For adults, as its list says"), null) else null,
    )
}

/** Where it runs: manga extensions on Android 8 and newer, and on computers and iPhones where their list has a build for them. */
private fun devices(o: Offer) = when {
    o.eco == Ecosystem.Mihon && o.plugin?.jar != null -> tr("Android 8 and newer, Mac, Windows and iPhone")
    // Aniyomi's .apk is made the computers' and iPhone's own by their engine, as Android 8 and newer runs it.
    o.eco == Ecosystem.Aniyomi -> tr("Android 8 and newer, Mac, Windows and iPhone")
    o.eco == Ecosystem.Mihon -> tr("Android 8 and newer")
    else -> tr("Android, Mac, Windows and iPhone")
}

/** What one gets, as its list says before it is installed, and as it says of itself once it is. */
private fun gives(o: Offer, mine: Installed?): List<Triple<ImageVector, String, String>> {
    val out = ArrayList<Triple<ImageVector, String, String>>()
    val a = o.addon?.addon
    when {
        a != null -> {
            val rows = a.catalogs.count { !it.needs }
            if (rows > 0) out += Triple(Icons.home, tr("Rows on Home"), counted(rows, "catalog"))
            if (a.catalogs.any { it.search }) out += Triple(Icons.search, tr("Search"), tr("Find titles by name"))
            if (a.resources.any { it.name == "stream" }) out += Triple(Icons.play, tr("Streams"), tr("Plays inside CineXDR+"))
            if (a.resources.any { it.name == "subtitles" }) out += Triple(Icons.captions, tr("Subtitles"), tr("Subtitles for what you play"))
            if (a.resources.any { it.name == "meta" }) out += Triple(Icons.info, tr("Details"), tr("Stories, cast and episodes of titles"))
        }
        o.scraper != null -> {
            out += Triple(Icons.play, tr("Streams"), tr("Finds streams for Cinemeta's films and series, at each Play"))
            if (o.scraper.languages.isNotEmpty()) out += Triple(Icons.globe, tr("Language"), o.scraper.languages.joinToString(", ") { spokenLanguage(languageCodeOf(it) ?: it) })
        }
        o.eco == Ecosystem.Mihon || o.eco == Ecosystem.LNReader -> {
            out += Triple(Icons.book, tr("Read"), tr("Chapters open in CineXDR+'s reader"))
            out += Triple(Icons.search, tr("Search"), tr("Find titles by name"))
        }
        else -> {
            if (o.types.isNotEmpty()) out += Triple(Icons.tv, tr("Kinds"), o.types.filter { !it.equals("NSFW", true) }.take(5).joinToString(", ") { typeName(it) })
            out += Triple(Icons.search, tr("Search"), tr("Find titles by name"))
            out += Triple(Icons.play, tr("Streams"), tr("Plays inside CineXDR+"))
        }
    }
    if (mine != null) {
        if (mine.sources.isNotEmpty()) out += Triple(Icons.sources, tr("Sources"), counted(mine.sources.size, "source"))
        if (mine.hasSettings) out += Triple(Icons.settings, tr("Its settings"), tr("It has settings of its own"))
        if (!mine.tip.isNullOrEmpty()) out += Triple(Icons.coffee, tr("Tips"), tr("Its maker takes tips"))
    }
    return out
}

/** What a person pasted is an address rather than a search: a link of the apps', or the web's. */
fun looksLikeAddress(t: String) = Regex("(?i)^(https?|cloudstreamrepo|stremio|nuvio|lnreader|tachiyomi|mihon|skystream)://\\S+$").matches(t.trim()) ||
    Regex("(?i)^[a-z0-9-]+(\\.[a-z0-9-]+)+/\\S*$").matches(t.trim())

/** An address in the search: added as what it is (a list of extensions, a Stremio add-on, a Nuvio list), not searched for. */
@Composable
private fun Address(f: Finding) {
    val store = LocalStore.current; val type = LocalType.current
    val text = f.text.text.toString().trim()
    if (!looksLikeAddress(text)) return
    val scope = rememberCoroutineScope()
    Row(Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(top = 10.dp).background(Ink.raised, RoundedCornerShape(16.dp)).background(Ink.pandan.copy(alpha = .1f), RoundedCornerShape(16.dp)).padding(14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).background(Ink.pandan.copy(alpha = .25f), RoundedCornerShape(22.dp)), Alignment.Center) { Icon(Icons.plus, 22.dp, Ink.pandan) }
        Column(Modifier.weight(1f)) {
            Txt(tr("Add this address"), type.label)
            Txt(tr("A list of extensions, a Stremio add-on or a Nuvio list: added as what it is."), type.small, Modifier.padding(top = 2.dp), 2)
        }
        if (store.busy["repo"] == true || store.busy["addon"] == true || store.busy["nuvio"] == true) Busy()
        else Button(tr("Add"), look = Look.Primary) { scope.launch { if (store.addRepo(text).await()) f.text.setTextAndPlaceCursorAtEnd("") } }
    }
}

/** Room beside a row for the ring a tile in focus has around it, which a row would cut off at its ends. */
private val RING = 10.dp
/** Wider than its place by [by] on each side, the extra drawn past its edges: what is in it stays in line with what is above it. */
private fun Modifier.bleed(by: androidx.compose.ui.unit.Dp) = layout { m, c ->
    val px = by.roundToPx()
    val wide = if (c.hasBoundedWidth) c.copy(minWidth = c.minWidth + px * 2, maxWidth = c.maxWidth + px * 2) else c
    val p = m.measure(wide)
    layout(p.width - px * 2, p.height) { p.place(-px, 0) }
}

/** Where an app's lists are added, on the Installed tab. */
val Ecosystem.kind get() = when (this) { Ecosystem.CloudStream -> Kind.CloudStream; Ecosystem.Stremio -> Kind.Stremio; Ecosystem.Nuvio -> Kind.Nuvio; Ecosystem.Aniyomi -> Kind.Aniyomi; Ecosystem.Mihon -> Kind.Manga; Ecosystem.LNReader -> Kind.Novels }
