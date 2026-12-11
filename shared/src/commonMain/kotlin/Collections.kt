package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.serialization.Serializable

/** A list of the person's own, besides My list. */
@Serializable @Immutable data class OwnList(val id: String, val name: String, val items: List<Title> = emptyList()) { val label get() = name.ifBlank { tr("New collection") } }

/** A collection to name: a new one (holding [title] if there is one), or [id] renamed. [group]: Live TV's own group of channels, holding [channel]. */
@Immutable data class Naming(val id: String? = null, val title: Title? = null, val group: Boolean = false, val channel: Channel? = null, /** A device that syncs, by its id, and its own name. */ val device: Pair<String, String>? = null)

/** Beside the page, or up from the bottom of a phone; Back closes it. */
@Composable
private fun BoxScope.Panel(close: () -> Unit, slide: Modifier, here: Boolean, content: @Composable ColumnScope.() -> Unit) {
    LocalStore.current.platform.BackHandler(here, close)
    Drawer(close, slide, 360.dp, .85f, fit = true, modifier = Modifier.padding(bottom = 24.dp), arrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically), content = content)
}

/** Where a title goes: My list, the person's own collections, or a new one. Each line is in or out at once. */
@Composable
fun BoxScope.SaveToPanel(t: Title, nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    fun close() { if (nav.saveTo == t) { nav.saveTo = null; nav.closedSheet++ } }
    val first = remember { FocusRequester() }
    // One press saves, as My list always did: where it goes by itself is ticked, and can be unticked for a collection alone.
    LaunchedEffect(Unit) { if (!store.kept(t)) store.toggleSaved(t); first.take() }
    val name = remember { TextFieldState() }
    fun create() { val n = name.text.toString().trim(); if (n.isNotEmpty()) { store.newCollection(n, t); name.clearText() } }
    Panel(::close, slide, nav.saveTo == t) {
        Txt(tr("Save to"), type.title, Modifier.padding(horizontal = 24.dp))
        Margins(60.dp, 60.dp) { val barred = androidx.compose.foundation.lazy.rememberLazyListState(); LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().scrollBar(barred), barred, contentPadding = PaddingValues(24.dp, 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // My list goes by what a title is: under Movies, Series, Anime or Live by itself.
            val kind = kinds.firstOrNull { t.type in it.second }
            item(key = " mine") { Choice(kind?.let { tr(it.first) } ?: tr("My list"), kind?.let { k -> store.saved.library.count { it.type in k.second } } ?: store.saved.library.size, store.isSaved(t), Modifier.focusRequester(first), if (kind != null) tr("Automatic") else null) { store.toggleSaved(t) } }
            items(store.saved.collections, key = { it.id }) { c -> Choice(c.label, c.items.size, c.items.any { it.key == t.key }) { store.toggleIn(c.id, t) } }
        } }
        Row(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Field(name, tr("New collection"), Modifier.weight(1f), ImeAction.Done, ground = Ink.line) { create() }
            Button("", Icons.plus, Look.Primary) { create() }
        }
        // A name typed and left: Done makes that collection too, rather than letting it go.
        Button(tr("Done"), null, Look.Primary, Modifier.padding(horizontal = 24.dp).fillMaxWidth()) { create(); close() }
    }
}

@Composable
private fun Choice(name: String, count: Int, on: Boolean, modifier: Modifier = Modifier, note: String? = null, word: String = "title", onClick: () -> Unit) {
    val type = LocalType.current
    Row(modifier.fillMaxWidth().pressable(14.dp, onClick = onClick).background(Ink.line, RoundedCornerShape(14.dp)).padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Txt(name, type.label, maxLines = 2); Txt(listOfNotNull(note, counted(count, word)).joinToString("  ·  "), type.small, Modifier.padding(top = 2.dp)) }
        Box(Modifier.size(24.dp).then(if (on) Modifier.background(Ink.pandan, RoundedCornerShape(7.dp)) else Modifier.border(2.dp, Ink.mute, RoundedCornerShape(7.dp))), Alignment.Center) { if (on) Icon(Icons.check, 15.dp, Ink.on) }
    }
}

/** A name for a new collection, or a new name for one. */
@Composable
fun BoxScope.NamePanel(n: Naming, nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    val old = n.id?.takeIf { !n.group }?.let { id -> store.saved.collections.firstOrNull { it.id == id } }
    val oldGroup = n.id?.takeIf { n.group }?.let { id -> store.prefs.liveGroups.firstOrNull { it.id == id } }
    fun close() { if (nav.naming == n) { nav.naming = null; nav.closedSheet++ } }
    val name = remember { TextFieldState().apply { (old?.name ?: oldGroup?.name ?: n.device?.let { (id, own) -> store.sync.nameOf(id, own) })?.let { setTextAndPlaceCursorAtEnd(it) } } }
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { field.take() }
    fun done() {
        val s = name.text.toString().trim()
        n.device?.let { (id, own) -> store.sync.rename(id, if (s == own) "" else s); close(); return }
        if (s.isEmpty()) return
        if (n.group) { if (oldGroup != null) store.live.setGroup(oldGroup.id) { it.copy(name = s.take(40)) } else store.live.newGroup(s, n.channel) }
        else if (old != null) store.renameCollection(old.id, s) else nav.shelf = store.newCollection(s, n.title)
        close()
    }
    Panel(::close, slide, nav.naming == n) {
        Txt(if (old != null || oldGroup != null || n.device != null) tr("Rename") else if (n.group) tr("New group") else tr("New collection"), type.title, Modifier.padding(horizontal = 24.dp))
        if (n.device != null) Txt(tr("Shown on all your devices. Leave it empty for the name it gives itself."), type.small, Modifier.padding(horizontal = 24.dp), 3)
        Field(name, if (n.device != null) tr("Device name") else if (n.group) tr("Group name") else tr("Collection name"), Modifier.padding(horizontal = 24.dp).fillMaxWidth().focusRequester(field), ImeAction.Done, ground = Ink.line) { done() }
        Button(tr("Save"), null, Look.Primary, Modifier.padding(horizontal = 24.dp).fillMaxWidth()) { done() }
    }
}

/** The person's own groups of Live TV's channels, [c] in or out of each at once, and a new one. */
@Composable
fun BoxScope.GroupPanel(c: Channel, nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    fun close() { if (nav.groupFor == c) { nav.groupFor = null; nav.closedSheet++ } }
    val first = remember { FocusRequester() }
    val name = remember { TextFieldState() }
    // Favourites first.
    val groups = store.live.allGroups()
    LaunchedEffect(Unit) { first.take() }
    fun create() { val n = name.text.toString().trim(); if (n.isNotEmpty()) { store.live.newGroup(n, c); name.clearText() } }
    Panel(::close, slide, nav.groupFor == c) {
        Txt(tr("Add to a group"), type.title, Modifier.padding(horizontal = 24.dp))
        Txt(c.title.name, type.small, Modifier.padding(horizontal = 24.dp))
        if (groups.isNotEmpty()) Margins(60.dp, 60.dp) { val barred = androidx.compose.foundation.lazy.rememberLazyListState(); LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().scrollBar(barred), barred, contentPadding = PaddingValues(24.dp, 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(groups, key = { it.id }) { g -> Choice(g.name, g.keys.size, c.title.key in g.keys, if (g === groups[0]) Modifier.focusRequester(first) else Modifier, word = "channel") { store.live.toggleIn(g.id, c) } }
        } }
        Row(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Field(name, tr("New group"), Modifier.weight(1f).then(if (groups.isEmpty()) Modifier.focusRequester(first) else Modifier), ImeAction.Done, ground = Ink.line) { create() }
            Button("", Icons.plus, Look.Primary) { create() }
        }
        // A name typed and left: Done makes that group too, rather than letting it go.
        Button(tr("Done"), null, Look.Primary, Modifier.padding(horizontal = 24.dp).fillMaxWidth()) { create(); close() }
    }
}
