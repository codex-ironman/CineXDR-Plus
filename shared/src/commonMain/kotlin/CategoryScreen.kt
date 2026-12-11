package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

private const val SORT = "sort"

/** One of a source's categories: search within it, its filters and order, and its titles, paged in as they are reached. */
@Composable
fun CategoryScreen(s: Screen.InCategory, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val c = s.category
    val edge = if (wide) 56.dp else 20.dp
    val cardW = cardWidth(source = s.source.id); val grid = rememberAheadGrid()
    val first = remember { FocusRequester() }
    val back = remember { FocusRequester() }
    var choosing by remember { mutableStateOf<CategoryFilter?>(null) }
    fun reload() { s.pager?.stop(); s.opened = null; s.pager = store.categoryPages(s.source, c, s.filters, s.query.text.toString().trim()).also { it.next() } }
    fun set(key: String, value: String?) { s.filters = if (value == null) s.filters - key else s.filters + (key to value); reload() }
    LaunchedEffect(Unit) { if (s.pager == null) reload() }
    // Typing rests before it searches.
    LaunchedEffect(Unit) {
        var asked = s.query.text.toString()
        snapshotFlow { s.query.text.toString() }.collectLatest { q -> if (q != asked) { delay(600); asked = q; reload() } }
    }
    LaunchedEffect(s.pager) { if (s.opened == null) grid.scrollToItem(0) }
    val pager = s.pager
    if (pager != null) LaunchedEffect(grid, pager) {
        snapshotFlow { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) to pager.items.size }.collect { (last, size) -> if (pager.failed == null && last >= size - 18) pager.next() }
    }
    if (store.platform.keys) LaunchedEffect(choosing == null) { if (choosing == null && (s.opened == null || !back.take())) first.take() }
    store.platform.BackHandler(choosing != null) { choosing = null }
    val sort = c.sorts.firstOrNull { it.value == s.filters[SORT] } ?: c.sorts.firstOrNull()

    Box(Modifier.fillMaxSize().ground().clearOfTop()) {
        Column(Modifier.fillMaxSize().padding(top = 28.dp)) {
            val search = @Composable { m: Modifier -> Field(s.query, tr("Search in {1}", said(c.name)), m) {} }
            val head = @Composable { m: Modifier -> Column(m) { PageName(said(c.name), nav); Txt(s.source.name, type.small, Modifier.padding(top = 4.dp)) } }
            if (wide) Row(Modifier.fillMaxWidth().padding(horizontal = edge), Arrangement.spacedBy(24.dp), Alignment.CenterVertically) { head(Modifier.weight(1f)); search(Modifier.width(320.dp)) }
            else Column(Modifier.padding(horizontal = edge)) { head(Modifier.padding(bottom = 14.dp)); search(Modifier.fillMaxWidth()) }
            Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).padding(top = 16.dp, bottom = 6.dp).focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (sort != null) item { Chip(said(sort.label), SORT in s.filters, Modifier.focusRequester(first)) { choosing = CategoryFilter(SORT, tr("Sort by"), c.sorts) } }
                items(c.filters.size) { i ->
                    val f = c.filters[i]; val on = f.options.firstOrNull { it.value == s.filters[f.key] }
                    Chip("${said(f.name)}: ${on?.label?.let { said(it) } ?: tr("All")}", on != null, if (sort == null && i == 0) Modifier.focusRequester(first) else Modifier) { choosing = f }
                }
                if (s.filters.isNotEmpty()) item { Chip(tr("Reset"), false) { s.filters = emptyMap(); reload() } }
            } }
            if (pager != null && pager.items.isEmpty() && !pager.loading) Column(Modifier.padding(horizontal = edge, vertical = 24.dp)) {
                Txt(pager.failed ?: tr("Nothing matches these choices."), type.body, maxLines = 3)
                if (pager.failed != null) { Spacer(Modifier.height(14.dp)); Button(tr("Try again")) { reload() } }
            }
            Margins(14.dp, 70.dp) { LazyVerticalGrid(
                GridCells.Adaptive(cardW), Modifier.weight(1f).fillMaxWidth().scrollBar(grid), grid, PaddingValues(edge, 10.dp, edge, 60.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                val items = pager?.items.orEmpty()
                items(items.size, key = { items[it].url }, contentType = { 0 }) { i ->
                    val t = items[i]
                    val m = if (s.opened == t.key) Modifier.focusRequester(back) else if (i == 0 && sort == null && c.filters.isEmpty()) Modifier.focusRequester(first) else Modifier
                    PosterCard(t, cardW, m) { s.opened = t.key; nav.push(Screen.DetailsOf(t)) }
                }
                if (pager != null && pager.loading) items(if (items.isEmpty()) 14 else 7, contentType = { 1 }) { Bone(Modifier.size(cardW, cardW * 1.5f), 10.dp) }
            } }
        }
        Slides(choosing) { f, slide -> key(f) { Choices(f, s.filters[f.key] ?: if (f.key == SORT) sort?.value else null, slide, { if (choosing == f) choosing = null }) { v -> if (choosing == f) { choosing = null; set(f.key, v) } } } }
    }
}

@Composable
private fun BoxScope.Choices(f: CategoryFilter, chosen: String?, slide: Modifier, close: () -> Unit, onPick: (String?) -> Unit) {
    val type = LocalType.current
    val on = remember { FocusRequester() }
    val all = remember(f) { if (f.key == SORT) f.options else listOf(Choice("", tr("All"))) + f.options }
    val names = remember(f, Labels.called, Labels.meant, Labels.on) { saidAll(all.map { it.label }) }
    val at = all.indexOfFirst { it.value == (chosen ?: "") }.coerceAtLeast(0)
    val list = rememberLazyListState(at)
    LaunchedEffect(Unit) { on.take() }
    Drawer(close, slide, 320.dp, .7f, fit = true) {
        Txt(said(f.name), type.title, Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        Margins(24.dp, 24.dp) { LazyColumn(Modifier.weight(1f, LocalWide.current).scrollBar(list), list, PaddingValues(20.dp, 8.dp, 20.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(all.size) { i ->
                Row(
                    Modifier.fillMaxWidth().then(if (i == at) Modifier.focusRequester(on) else Modifier).pressable(14.dp) { onPick(all[i].value.ifEmpty { null }) }
                        .background(if (i == at) Ink.line else Ink.raised, RoundedCornerShape(14.dp)).padding(14.dp), Arrangement.SpaceBetween,
                ) { Txt(names[i], type.label); if (i == at) Icon(Icons.check, 16.dp, Ink.pandan) }
            }
        } }
    }
}
