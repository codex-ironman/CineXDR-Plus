package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * Each source tried in turn: its home page, a title on it, and that title's links. Those that failed as they were used are marked
 * here too ([Store.used]). One not working, or added twice from two lists, can be removed from its row; all those not working at
 * once; or several chosen.
 */
@Composable
fun SourceCheckScreen(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 28.dp else 20.dp
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    LaunchedEffect(Unit) { store.readChecks() }
    val sources = store.checkable
    val checks = store.checks
    val twins = store.twins
    val running = sources.any { checks[it.id]?.running == true }
    fun health(s: Source) = checks[s.id]?.takeIf { !it.running }?.health ?: Store.Health.Unchecked
    fun count(h: Store.Health) = sources.count { health(it) == h && checks[it.id]?.running != true }
    val broken = sources.filter { health(it) == Store.Health.Broken }
    // Several chosen to remove at once.
    var choosing by remember { mutableStateOf(false) }
    val chosen = remember { mutableStateListOf<String>() }
    LaunchedEffect(sources.map { it.id }) { chosen.retainAll(sources.map { it.id }.toSet()); if (sources.isEmpty()) choosing = false }
    store.platform.BackHandler(choosing) { choosing = false; chosen.clear() }
    Column(Modifier.fillMaxSize().ground().clearOfTop()) {
        val buttons = @Composable {
            if (choosing) {
                Button(tr("Remove {1}", counted(chosen.size, "source")), Icons.bin, Look.Primary, enabled = chosen.isNotEmpty()) {
                    askRemoval(sources.filter { it.id in chosen }, store, nav) { choosing = false; chosen.clear() }
                }
                Button(tr("Cancel"), look = Look.Quiet) { choosing = false; chosen.clear() }
            } else {
                if (running) Busy() else Button(tr("Check all"), null, Look.Primary, Modifier.focusRequester(first)) { scope.launch { store.checkAll() } }
                if (sources.size > 1) Button(tr("Choose several"), look = Look.Quiet) { choosing = true }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 24.dp, bottom = 6.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            BackKey(nav)
            Column(Modifier.weight(1f)) {
                Txt(tr("Check sources"), type.title)
                Txt(tr("Each source's home page, a title on it, and that title's links"), type.small, Modifier.padding(top = 3.dp), 2)
            }
            if (wide) buttons()
        }
        if (!wide) Row(Modifier.padding(start = edge, end = edge, bottom = 6.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { buttons() }
        // How they stand, at a glance.
        Row(Modifier.padding(start = edge, end = edge, bottom = 8.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(18.dp)) {
            for ((h, label) in listOf(Store.Health.Working to tr("Working"), Store.Health.Partly to tr("Partly working"), Store.Health.Broken to tr("Not working"), Store.Health.Unchecked to tr("Not checked"))) {
                Row(verticalAlignment = Alignment.CenterVertically) { Dot(h); Txt("$label ${count(h)}", type.small, Modifier.padding(start = 6.dp)) }
            }
        }
        val off = kotlin.math.abs(store.clockOffMinutes)
        if (off >= 5) Txt(tr("This device's clock is {1} minutes off, so some sources won't load. Set its time.", off), type.body,
            Modifier.padding(start = edge, end = edge, bottom = 8.dp).background(Ink.raised, RoundedCornerShape(12.dp)).padding(12.dp), 3)
        // Those not working, asked about together: the search of other sources is quicker without them.
        // Beside the words where there is room; beneath them on a phone, so they are read whole.
        if (broken.isNotEmpty() && !choosing && !running && off < 5) {
            val said = @Composable { m: Modifier -> Column(m) {
                Txt(tr("{1} not working", counted(broken.size, "source")), type.label)
                Txt(tr("They are left out when other sources are looked in. Remove them to keep only those that work."), type.small, Modifier.padding(top = 2.dp), 4)
            } }
            val remove = @Composable { Button(tr("Remove them"), Icons.bin) { askRemoval(broken, store, nav) } }
            val card = Modifier.padding(start = edge, end = edge, bottom = 8.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(12.dp)).padding(12.dp)
            if (wide) Row(card, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { said(Modifier.weight(1f)); remove() }
            else Column(card, Arrangement.spacedBy(8.dp)) { said(Modifier); remove() }
        }
        Margins(70.dp, 70.dp) { val barred = androidx.compose.foundation.lazy.rememberLazyListState(); LazyColumn(Modifier.weight(1f).fillMaxWidth().scrollBar(barred), barred, contentPadding = PaddingValues(edge, 8.dp, edge, 100.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (sources.isEmpty()) item { Txt(tr("Add extensions first, then check them here."), type.body, maxLines = 2) }
            items(sources, key = { it.id }) { s ->
                val c = checks[s.id]
                val twin = twins[s.id]
                val on = s.id in chosen
                Row(Modifier.fillMaxWidth().pressable(14.dp) {
                    if (choosing) { if (on) chosen.remove(s.id) else chosen.add(s.id) }
                    else if (c?.running != true) scope.launch { store.checkSource(s, alone = true) }
                }.background(if (on) Ink.line else Ink.raised, RoundedCornerShape(14.dp)).padding(14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    Logo(s.iconUrl, s.name, 40.dp)
                    Column(Modifier.weight(1f)) {
                        Txt(s.name, type.label)
                        Txt(c?.note ?: tr("Press to check it"), type.small, Modifier.padding(top = 2.dp), 2)
                        if (twin != null) Txt(tr("From {1}, and also added from {2}", listName(store, store.extensionOf(s)), twin.joinToString(", ") { listName(store, it) }),
                            type.small.copy(color = Ink.chili), Modifier.padding(top = 2.dp), 2)
                        if (c != null && !c.running && c.at > 0) Txt(tr("Checked {1}", ago(store.platform.now() - c.at)), type.small, Modifier.padding(top = 2.dp))
                    }
                    if (choosing) Box(Modifier.size(24.dp).background(if (on) Ink.pandan else Ink.base, CircleShape), Alignment.Center) { if (on) Icon(Icons.check, 14.dp, Ink.base) }
                    else if (c?.running == true) Busy()
                    else {
                        if (c != null && c.ms > 0) Txt(tr("{1} s", ((c.ms + 500) / 1000).toInt()), type.small)
                        Dot(c?.health ?: Store.Health.Unchecked)
                        // Not working, or there twice: removed from here, asked first.
                        if (c?.health == Store.Health.Broken || twin != null) Box(Modifier.background(Ink.base, RoundedCornerShape(20.dp))) {
                            PlayerKey(Icons.bin, tr("Remove it"), 40, Ink.ivory) { askRemoval(listOf(s), store, nav) }
                        }
                    }
                }
            }
        } }
    }
}

/** The list an extension came from, by its name; the extension's own where the list is gone. */
private fun listName(store: Store, i: Installed?): String =
    i?.repo?.let { r -> store.saved.repos.firstOrNull { it.url == r }?.name } ?: i?.info?.name ?: ""

/**
 * Asked before [these] go: what goes is each one's extension, with the other sources in it, which are named. Where the source
 * Home shows goes, Home starts again on whichever is now first.
 */
fun askRemoval(these: List<Source>, store: Store, nav: Nav, then: () -> Unit = {}) {
    val exts = these.mapNotNull { store.extensionOf(it) }.distinctBy { it.key }
    if (exts.isEmpty()) return
    val names = these.map { it.name }.toSet()
    val others = exts.flatMap { e -> e.sources.map { it.name } }.distinct().filter { it !in names }
    val one = these.singleOrNull()
    val title = if (one != null) tr("Remove {1}?", one.name) else tr("Remove {1}?", counted(these.size, "source"))
    val note = listOfNotNull(
        if (one == null) these.joinToString(", ") { it.name } else null,
        if (others.isEmpty()) null else if (one != null) tr("It comes in {1}, which is removed with {2}", exts[0].info.name, others.joinToString(", "))
            else tr("Also removed, as they come in the same extensions: {1}", others.joinToString(", ")),
    ).joinToString("\n\n").ifEmpty { null }
    nav.sheet = Sheet(title, note, listOf((if (one != null) tr("Keep it") else tr("Keep them")) to {}, (if (one != null) tr("Remove it") else tr("Remove them")) to {
        val wasOn = exts.any { e -> e.sources.any { it.id == store.current?.id } }
        store.forgetSources(these); then()
        if (wasOn) { nav.banner = 0; nav.opened = null; nav.lead = null; nav.stage = true; nav.homeTop++ }
    }))
}

@Composable
private fun Dot(h: Store.Health) {
    val colour = when (h) {
        Store.Health.Working -> Color(0xFF3DBA6B)
        Store.Health.Partly -> Color(0xFFE5A50A)
        Store.Health.Broken -> Color(0xFFE5484D)
        Store.Health.Unchecked -> Ink.mute
    }
    Box(Modifier.size(12.dp).background(colour, CircleShape))
}

/**
 * Of sources by name and the key of the extension each comes in, those of the same site in more than one extension ("Kisskh"
 * and "KissKH", the case and marks aside): by each such name, the keys of all the extensions it is in.
 */
fun twinsOf(sources: List<Pair<String, String>>): Map<String, List<String>> {
    fun norm(x: String) = x.lowercase().filter { it.isLetterOrDigit() }
    val groups = sources.filter { norm(it.first).isNotEmpty() }.groupBy { norm(it.first) }.mapValues { (_, v) -> v.map { it.second }.distinct() }.filterValues { it.size > 1 }
    return sources.mapNotNull { (name, _) -> groups[norm(name)]?.let { name to it } }.toMap()
}
