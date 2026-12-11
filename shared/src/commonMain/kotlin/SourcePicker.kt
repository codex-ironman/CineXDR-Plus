package com.cinexdr

import androidx.compose.animation.*
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border

import androidx.compose.ui.draw.clip

import androidx.compose.foundation.shape.CircleShape

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.graphicsLayer

private val languages = mapOf(
    "zh" to "中文 Chinese", "en" to "English", "ko" to "한국어 Korean", "ja" to "日本語 Japanese", "th" to "ไทย Thai", "vi" to "Tiếng Việt",
    "id" to "Indonesia", "hi" to "हिन्दी Hindi", "es" to "Español", "fr" to "Français", "ar" to "العربية", "multi" to "Multi-language", "all" to "All languages",
)

/** "zh-CN" is zh; a source that names none is other. */
fun languageOf(s: Source) = s.lang?.split('-', '_')?.firstOrNull()?.lowercase()?.takeIf { it.isNotEmpty() } ?: "other"
fun languageName(code: String) = languages[code]?.let { tr(it) } ?: if (code == "other") tr("Other") else code.uppercase()

/** The broad kinds a person filters by; CloudStream has many more. */
val kinds = listOf(
    "Movies" to setOf("Movie", "AnimeMovie", "Documentary", "Torrent"),
    "Series" to setOf("TvSeries", "AsianDrama", "Cartoon"),
    "Anime" to setOf("Anime", "AnimeMovie", "OVA"),
    "Live" to setOf("Live"),
    "Manga" to setOf("Manga"),
    "Novels" to setOf("Novel"),
)
fun kindsOf(s: Source) = kinds.filter { (_, t) -> s.types.any(t::contains) }.map { it.first }

data class SourceGroup(val language: String?, val sources: List<Source>)

/** Grouped by language, the most common first, unless a search or one language narrows it. */
fun groupSources(all: List<Source>, query: String, kind: String?, language: String?): List<SourceGroup> {
    val q = query.trim().lowercase()
    val shown = all.filter { s -> (kind == null || kind in kindsOf(s)) && (language == null || languageOf(s) == language) && (q.isEmpty() || q in s.name.lowercase()) }
        .sortedBy { it.name.lowercase() }
    if (shown.isEmpty()) return emptyList()
    if (q.isNotEmpty() || language != null) return listOf(SourceGroup(null, shown))
    val by = shown.groupBy(::languageOf)
    return if (by.size == 1) listOf(SourceGroup(null, shown)) else by.entries.sortedByDescending { it.value.size }.map { SourceGroup(it.key, it.value) }
}

@Composable
fun SourcePill(nav: Nav, modifier: Modifier = Modifier, glass: Boolean = false) {
    val store = LocalStore.current; val type = LocalType.current
    val s = store.current ?: return
    val shape = RoundedCornerShape(22.dp)
    // On a phone it lies over the banner's picture: glass, so it reads on any art. There it says the source's name
    // for a moment and a half, when home opens or the source changes, then draws back to its logo, out of the picture's way.
    var named by remember(s.name) { mutableStateOf(true) }
    if (glass) LaunchedEffect(s.name) { kotlinx.coroutines.delay(1500); named = false }
    val open = !glass || named
    val end by animateDpAsState(if (open) (if (glass) 12.dp else 16.dp) else 8.dp, tween(if (open) 420 else 280, easing = FastOutSlowInEasing))
    Row(
        modifier.pressable(22.dp) { nav.push(Screen.PickSource) }.then(if (glass) Modifier.glassy(shape) else Modifier.background(Ink.raised, shape)).height(44.dp).padding(start = 8.dp, end = end),
        Arrangement.Start, Alignment.CenterVertically,
    ) {
        Logo(s.iconUrl, s.name, 28.dp)
        AnimatedVisibility(
            open,
            Modifier.weight(1f, fill = false),
            enter = fadeIn(tween(300, 120)) + expandHorizontally(tween(420, easing = FastOutSlowInEasing), Alignment.Start),
            exit = fadeOut(tween(150)) + shrinkHorizontally(tween(280, easing = FastOutSlowInEasing), Alignment.Start),
        ) {
            Row(Modifier.padding(start = if (glass) 8.dp else 10.dp), Arrangement.spacedBy(if (glass) 8.dp else 10.dp), Alignment.CenterVertically) {
                Txt(s.name, type.label, Modifier.weight(1f, fill = false).widthIn(max = 220.dp))
                Icon(Icons.down, 16.dp, if (glass) Ink.ivory.copy(alpha = .7f) else Ink.mute)
            }
        }
    }
}

@Composable
fun SourcePicker(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    // The category's own: those shown in it, in the person's order; and those that could be and were taken out.
    val media = store.prefs.mediaNow
    val all = store.mediaSources
    val hidden = store.prefs.hiddenIn(store.homeSources, media)
    val pinned = store.prefs.mediaOrder[media.name].orEmpty()
    val typed = remember { androidx.compose.foundation.text.input.TextFieldState() }
    val query = typed.text.toString()
    var kind by remember { mutableStateOf<String?>(null) }
    var language by remember { mutableStateOf<String?>(null) }
    val codes = remember(all) { all.groupingBy(::languageOf).eachCount().entries.sortedByDescending { it.value }.map { it.key } }
    val present = remember(all) { kinds.map { it.first }.filter { k -> all.any { k in kindsOf(it) } } }
    val groups = remember(all, query, kind, language, pinned) {
        val first = if (query.isBlank() && kind == null && language == null) pinned.mapNotNull { id -> all.firstOrNull { it.id == id } } else emptyList()
        (if (first.isEmpty()) emptyList() else listOf(SourceGroup(null, first))) + groupSources(all - first.toSet(), query, kind, language)
    }
    val edge: Dp = if (wide) 56.dp else 20.dp
    val list = rememberLazyListState()
    val on = remember { FocusRequester() }
    BoxWithConstraints(Modifier.fillMaxSize().ground().clearOfTop()) {
        val columns = ((maxWidth - edge * 2) / 230.dp).toInt().coerceIn(1, 4)
        // Opens on the source in use.
        LaunchedEffect(Unit) {
            var at = 0
            for (g in groups) {
                if (g.language != null) at++
                val i = g.sources.indexOfFirst { it.id == store.current?.id }
                if (i >= 0) { list.scrollToItem((at + i / columns - 2).coerceAtLeast(0)); break }
                at += (g.sources.size + columns - 1) / columns
            }
            if (store.platform.keys) on.take()
        }
        Column(Modifier.fillMaxSize().padding(top = 28.dp)) {
            val search = @Composable { m: Modifier -> Field(typed, tr("Find a source"), m, ImeAction.Search) {} }
            if (wide) Row(Modifier.fillMaxWidth().padding(horizontal = edge), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                PageName(tr("Sources"), nav); search(Modifier.width(320.dp))
            } else Column(Modifier.padding(horizontal = edge)) { PageName(tr("Sources"), nav, Modifier.padding(bottom = 14.dp)); search(Modifier.fillMaxWidth()) }
            Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).padding(top = 16.dp, bottom = 8.dp).focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                item { Chip(tr("All"), kind == null && language == null) { kind = null; language = null } }
                items(present) { k -> Chip(tr(k), kind == k) { kind = if (kind == k) null else k } }
                if (codes.size > 1) {
                    item { Box(Modifier.padding(horizontal = 4.dp, vertical = 6.dp).size(1.dp, 24.dp).background(Ink.line)) }
                    items(codes) { c -> Chip(languageName(c), language == c) { language = if (language == c) null else c } }
                }
            } }
            // Those found not working (as they were used, or checked), asked about together: as on Check sources.
            LaunchedEffect(Unit) { store.readChecks() }
            val broken = all.filter { x -> store.checks[x.id]?.let { it.health == Store.Health.Broken && !it.running } == true }
            if (broken.isNotEmpty()) {
                val said = @Composable { m: Modifier -> Column(m) {
                    Txt(tr("{1} not working", counted(broken.size, "source")), type.label)
                    Txt(tr("They are left out when other sources are looked in. Remove them to keep only those that work."), type.small, Modifier.padding(top = 2.dp), 4)
                } }
                val remove = @Composable { Button(tr("Remove them"), Icons.bin) { askRemoval(broken, store, nav) } }
                val card = Modifier.padding(start = edge, end = edge, top = 4.dp, bottom = 6.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(12.dp)).padding(12.dp)
                if (wide) Row(card, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { said(Modifier.weight(1f)); remove() }
                else Column(card, Arrangement.spacedBy(8.dp)) { said(Modifier); remove() }
            }
            val twins = store.twins
            if (groups.isEmpty()) Txt(tr("No source matches."), type.body, Modifier.padding(horizontal = edge, vertical = 20.dp))
            Margins(24.dp, 64.dp) { LazyColumn(Modifier.weight(1f).fillMaxWidth().scrollBar(list), list, PaddingValues(edge, 10.dp, edge, 40.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (g in groups) {
                    if (g.language != null) item(key = "lang:${g.language}", contentType = 0) {
                        Row(Modifier.padding(top = 12.dp, bottom = 2.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Txt(languageName(g.language), type.row); Txt("${g.sources.size}", type.small) }
                    }
                    items(g.sources.chunked(columns), key = { it[0].id }, contentType = { 1 }) { line ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            for (s in line) SourceCard(s, s.id == store.current?.id, Modifier.weight(1f).then(if (s.id == store.current?.id) Modifier.focusRequester(on) else Modifier),
                                if (s in broken) tr("Not working") else if (s.id in twins) tr("Added twice") else null, onLong = { offerPlaces(s, media, store, nav) }) {
                                nav.pop(); if (s.id != store.current?.id) { nav.banner = 0; nav.opened = null; nav.lead = null; nav.stage = true; nav.homeTop++; store.choose(s) }
                            }
                            repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                // Taken out of this category: a touch shows one here again.
                val away = hidden.filter { query.isBlank() || query.trim().lowercase() in it.name.lowercase() }
                if (away.isNotEmpty()) {
                    item(key = " hidden", contentType = 0) {
                        Column(Modifier.padding(top = 18.dp, bottom = 2.dp)) { Txt(tr("Hidden here"), type.row); Txt(tr("Touch one to show it here again"), type.small, Modifier.padding(top = 2.dp)) }
                    }
                    items(away.chunked(columns), key = { " h" + it[0].id }, contentType = { 1 }) { line ->
                        Row(Modifier.graphicsLayer { alpha = .6f }, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            for (s in line) SourceCard(s, false, Modifier.weight(1f), null, onLong = { offerPlaces(s, media, store, nav) }) { store.showIn(s, media, true) }
                            repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            } }
        }
    }
}

/** Held: where it shows (the other categories it can be in, first here, or not here), or removed as below. */
private fun offerPlaces(s: Source, here: Media, store: Store, nav: Nav) {
    val now = store.prefs.mediaOf(s)
    val others = (s.mediaCan() - here).sortedBy { it.ordinal }
    nav.sheet = Sheet(s.name, null, buildList {
        for (m in others) add((if (m in now) tr("Hide in {1}", m.label) else tr("Also show in {1}", m.label)) to { store.showIn(s, m, m !in now) })
        if (here in now) {
            add(tr("Move to top") to { store.toTop(s, here) })
            add(tr("Hide here") to { store.showIn(s, here, false) })
        } else add(tr("Show it here") to { store.showIn(s, here, true) })
        add(tr("Poster size") to { offerSize(s, store, nav) })
        add(tr("Remove it") to { offerRemoval(s, store, nav) })
    })
}

/** How big its posters are beside the others' ([Prefs.posterSizes]): a manga's smaller than a film's. */
private fun offerSize(s: Source, store: Store, nav: Nav) {
    val now = store.prefs.posterSizes[s.id] ?: 100
    nav.sheet = Sheet(tr("Poster size"), s.name, posterSizes.map { n ->
        (if (n == 100) tr("As the others") else tr("{1}%", n)) to { store.setPrefs { p -> p.copy(posterSizes = if (n == 100) p.posterSizes - s.id else p.posterSizes + (s.id to n)) } }
    }, posterSizes.indexOf(now).coerceAtLeast(0))
}

/** Held: it can be removed here, as in Settings. What goes is its extension (or add-on), so the other sources in it go too. */
private fun offerRemoval(s: Source, store: Store, nav: Nav) {
    val ext = store.saved.installed.firstOrNull { i -> i.sources.any { it.id == s.id } }
    val addon = if (ext == null) s.addon?.let { a -> store.saved.addons.firstOrNull { it.base == a } } else null
    if (ext == null && addon == null) return
    val others = ext?.sources.orEmpty().map { it.name }.distinct().filter { it != s.name }
    val note = if (ext != null && others.isNotEmpty()) tr("It comes in {1}, which is removed with {2}", ext.info.name, others.joinToString(", ")) else null
    nav.sheet = Sheet(tr("Remove {1}?", s.name), note, listOf(tr("Keep it") to {}, tr("Remove it") to {
        val wasOn = store.current?.id == s.id || ext?.sources?.any { it.id == store.current?.id } == true
        if (ext != null) store.forgetExtension(ext) else if (addon != null) store.removeAddon(addon)
        // Home starts again on whichever source is now first.
        if (wasOn) { nav.banner = 0; nav.opened = null; nav.lead = null; nav.stage = true; nav.homeTop++ }
    }))
}

@Composable
private fun SourceCard(s: Source, on: Boolean, modifier: Modifier, /** Not working, or there twice: said in red, with a bin. */ trouble: String?, onLong: () -> Unit, onClick: () -> Unit) {
    val type = LocalType.current
    Row(
        modifier.pressable(14.dp, onLong = onLong, onClick = onClick).background(if (on) Ink.line else Ink.raised, RoundedCornerShape(14.dp)).height(64.dp).padding(horizontal = 12.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Logo(s.iconUrl, s.name, 40.dp)
        Column(Modifier.weight(1f)) {
            Txt(s.name, type.label)
            if (trouble != null) Txt(trouble, type.small.copy(color = Ink.chili), Modifier.padding(top = 2.dp))
            else kindsOf(s).takeIf { it.isNotEmpty() }?.let { Txt(it.joinToString(" · ") { k -> tr(k) }, type.small, Modifier.padding(top = 2.dp)) }
        }
        if (on) Icon(Icons.check, 18.dp, Ink.pandan)
        // Removed from here as when held, asked first.
        if (trouble != null) Box(Modifier.background(Ink.base, RoundedCornerShape(18.dp))) { PlayerKey(Icons.bin, tr("Remove it"), 36, Ink.ivory, onLong) }
    }
}
