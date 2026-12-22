package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * Stremio, where Explore was for films: every catalog of the add-ons that are on (from the portal, or added here behind the
 * password), a row each. A title opens on its page, and Play asks every add-on with streams for its links.
 */
@Composable
fun StremioScreen(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 28.dp else 20.dp; val cardW = cardWidth(true)
    val on = store.saved.addons.filter { !it.off }
    var again by remember { mutableIntStateOf(0) }
    val rows = remember(on, again) { store.stremioRows() }
    LaunchedEffect(rows) { rows.forEach { it.pager.next() } }
    val list = rememberLazyListState(); val scope = rememberCoroutineScope()
    val query = remember { TextFieldState() }
    var searching by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<Title>?>(null) }
    var asked by remember { mutableStateOf("") }
    var looking by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun search() {
        val q = query.text.toString().trim(); if (q.isEmpty()) return
        asked = q; found = null
        // Only the last one asked for shows: a slow answer to the one before isn't put over it.
        looking?.cancel(); looking = scope.launch { found = store.stremioSearch(q) }
    }
    val open: (Title) -> Unit = { nav.push(Screen.DetailsOf(it)) }
    val shown = rows.filter { it.pager.items.isNotEmpty() }
    val loading = rows.any { it.pager.loading }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = 110.dp)) {
            item(key = "top") { Spacer(Modifier.clearOfTop().height(if (searching) 124.dp else 70.dp)) }
            if (searching && asked.isNotEmpty()) {
                val f = found
                item(key = "found") {
                    if (f == null) Busy(Modifier.padding(edge))
                    else if (f.isEmpty()) Txt(tr("Nothing found for {1}", asked), type.body, Modifier.padding(horizontal = edge, vertical = 12.dp), 2)
                    else TitleRow(tr("Results for {1}", asked), f, cardW, edge, {}) { open(it) }
                }
            }
            if (on.isEmpty()) item(key = "none") {
                Column(Modifier.padding(horizontal = edge, vertical = 30.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Txt(tr("No Stremio add-ons yet"), type.row)
                    Txt(tr("Add-ons come from the portal. One who knows the password can add them here too: Settings, Stremio."), type.body, maxLines = 4)
                    Box { Button(tr("Stremio settings"), Icons.puzzle, Look.Primary) { nav.push(Screen.StremioAddons) } }
                }
            } else if (shown.isEmpty()) item(key = "bones") {
                // Until each has answered: one that has, with nothing in it, isn't waited for any more.
                if (loading || rows.any { it.pager.more && it.pager.failed == null }) Column(Modifier.padding(horizontal = edge)) {
                    repeat(3) { Bone(Modifier.padding(top = 18.dp, bottom = 10.dp).size(150.dp, 20.dp)); Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { repeat(if (wide) 7 else 3) { Bone(Modifier.size(cardW, cardW * 1.5f), 10.dp) } } }
                } else Column(Modifier.padding(horizontal = edge, vertical = 30.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Txt(if (rows.isEmpty()) tr("The add-ons that are on have no catalogs: they give streams to titles from others, such as Cinemeta.") else tr("The add-ons didn't answer"), type.body, maxLines = 4)
                    Box { Button(tr("Try again"), null, Look.Primary) { again++ } }
                }
            }
            // By its catalog, not its name: two of one name (an add-on added twice, set up differently) closed the app.
            items(shown.size, key = { "r" + shown[it].key }) { i ->
                val r = shown[i]
                TitleRow(r.name, r.pager.items, cardW, edge, {}, pager = r.pager, onAll = { nav.push(Screen.Listing(r.name, STREMIO, r.pager)) }) { open(it) }
            }
        }
        HeadBar(list, edge) {
            Row(Modifier.weight(1f).padding(start = 4.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Icon(Icons.puzzle, 20.dp, Media.Films.color)
                Txt(STREMIO, type.row, Modifier.weight(1f, fill = false))
            }
            Box(Modifier.pressable(22.dp) { searching = !searching; if (!searching) { asked = ""; found = null; query.clearText() } }.size(44.dp).background(if (searching) Ink.pandan else Ink.raised, RoundedCornerShape(22.dp)), Alignment.Center) { Icon(if (searching) Icons.close else Icons.search, 19.dp, if (searching) Ink.on else Ink.ivory) }
            Box(Modifier.pressable(22.dp) { nav.push(Screen.StremioAddons) }.size(44.dp).background(Ink.raised, RoundedCornerShape(22.dp)), Alignment.Center) { Icon(Icons.settings, 19.dp) }
        }
        if (searching) Box(Modifier.fillMaxWidth().clearOfTop().padding(start = edge, end = edge, top = 66.dp)) {
            Field(query, tr("Search movies & series"), Modifier.fillMaxWidth(), ImeAction.Search) { search() }
        }
    }
}

/** Settings, Stremio: the add-ons, behind the same password as Discover; without it they are the portal's to set. */
@Composable
fun StremioAddonsScreen(nav: Nav) {
    val store = LocalStore.current; val wide = LocalWide.current
    val edge = if (wide) 56.dp else 20.dp
    val shut = store.portal.discoverPassword.isNotEmpty() && !store.portal.discoverOpen
    LazyColumn(Modifier.fillMaxSize().ground(), contentPadding = PaddingValues(edge, 28.dp + barHeight(), edge, 100.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Box(Modifier.clearOfTop()) { PageName(STREMIO, nav) } }
        if (shut) item { DiscoverLock(store.portal, STREMIO) }
        else stremioAddonItems(store, nav)
    }
}

/** The add-ons: one added by address (or Cinemeta's, a press away), each with its switch; a sheet to update or remove it. */
internal fun LazyListScope.stremioAddonItems(store: Store, nav: Nav, mark: (String) -> Modifier = { Modifier }) {
    item { AddField(tr("Add-on address, or a stremio:// link"), "addon") { a -> store.addAddon(a).await().also { if (it) store.portal.ownAddon(addonBase(a), true) } } }
    if (store.saved.addons.none { "cinemeta" in it.base }) item { Wide(null, "Cinemeta", tr("Films and series by name. Add-ons with streams need it or one like it"), Modifier) { store.addAddon("https://v3-cinemeta.strem.io"); store.portal.ownAddon("https://v3-cinemeta.strem.io", true) } }
    if (store.saved.addons.isNotEmpty()) item { Txt(tr("Added"), LocalType.current.row, Modifier.padding(top = 10.dp)) }
    items(store.saved.addons, key = { it.base }) { a ->
        val gives = listOfNotNull(if (a.catalogs.isNotEmpty()) counted(a.catalogs.size, "catalog") else null, if (a.resources.any { it.name == "stream" }) "streams" else null, if (a.resources.any { it.name == "subtitles" }) "subtitles" else null)
        Wide(a.logo, a.name, (listOfNotNull(if (a.off) tr("Off") else null) + gives + listOfNotNull(a.version.ifEmpty { null })).joinToString("  ·  "), mark(a.base), dim = a.off, end = {
            Box(Modifier.pressable(16.dp) { store.turnAddon(a) }.padding(8.dp)) { Toggle(!a.off) }
        }) {
            nav.sheet = Sheet(a.name, a.about, listOf(tr("Keep it") to {}, (if (a.off) tr("Turn on") else tr("Turn off")) to { store.turnAddon(a) }, tr("Look for changes") to { store.addAddon(a.base) }, tr("Remove it") to { store.removeAddon(a); store.portal.ownAddon(a.base, false) }))
        }
    }
    item { Txt(tr("Catalogs show in Stremio, on the navigation bar. Torrents play through a debrid service, or with peers once that is on: both under Settings, Services and keys."), LocalType.current.small, Modifier.padding(top = 12.dp), 3) }
}
