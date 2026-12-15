package com.cinexdr

import androidx.compose.foundation.border

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween

import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.input.clearText
import kotlinx.coroutines.CancellationException

/** Focus lands on [this] once it exists: list items are composed after the first layout. */
suspend fun FocusRequester.take(): Boolean { repeat(20) { delay(50); if (runCatching { requestFocus() }.getOrDefault(false) == true) return true }; return false }

@Composable
fun HomeScreen(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val rows = store.rows
    val saved = store.saved.history
    val tracked = store.trackers.lists
    // Its own first, then what the trackers say is partway through, newest first; a title once.
    // Only the category's: films and dramas, anime, manga or novels.
    val media = store.prefs.mediaNow
    // Live TV is a film and drama thing: its row only there.
    val liveHere = store.prefs.liveHome && media == Media.Films
    val watching = remember(saved, tracked.all, tracked.hidden, media, store.prefs.placed) {
        fun ours(t: Title) = store.prefs.mediaOfTitle(t, store.source(t.source)) == media
        val own = store.keepWatching().filter { ours(it.title) }.take(20)
        val more = tracked.upNext(saved.map { it.title }, store.platform.now() - 90 * 24 * 3_600_000L).filter { ours(it.second.asProgress().title) }.take(12)
        (own.map { it to null } + more.map { (t, x) -> x.asProgress() to (t to x) }).sortedByDescending { it.first.at }.distinctBy { it.first.title.key }.take(24)
    }
    // What waits in the other categories (an anime watched from a source in Movies too): a card for each, at the row's end.
    val away = remember(saved, media, store.prefs.placed, store.prefs.hiddenMedia) {
        val kept = store.prefs.mediaShown()
        store.keepWatching().groupBy { store.mediaOf(it.title) }.filter { (m, _) -> m != media && m in kept }.toList()
    }
    if (store.homeSources.isEmpty()) return Welcome(nav)
    if (store.mediaSources.isEmpty()) return NoneHere(nav, media)
    // Another category, or its source, chosen elsewhere (Settings, another device): its rows come.
    LaunchedEffect(store.current?.id) { if (store.current != null && store.rowsOf != store.current?.id) store.showHome() }
    val first = nav.entry
    val edge = if (wide) 28.dp else 20.dp
    val cardW = cardWidth(true)
    val open: (Title) -> Unit = { nav.push(Screen.DetailsOf(it)) }
    val back = remember { FocusRequester() }
    val shown = remember(rows, store.prefs.banner) { if (store.prefs.banner) featured(rows) else emptyList() }
    // Once Home has settled: new episodes of shows that were caught up.
    LaunchedEffect(store.ready) { delay(12_000); store.checkNew(); store.keepUpdated() }
    if (liveHere) LaunchedEffect(store.ready, store.saved.playlists.size) { if (store.ready) store.live.start() }
    if (store.platform.keys) LaunchedEffect(nav.closedSheet) { if (nav.closedSheet > 0 && nav.stack.isEmpty() && !back.take()) first.take() }
    // Down from the wide banner comes to the start of the row below, not to what lies under its middle.
    val starts = remember { List(3) { FocusRequester() } }
    val clear = remember { FocusRequester() }
    fun clearWatching() { nav.sheet = Sheet(tr("Clear Keep watching?"), tr("Where you stopped goes for all of them. The marks on watched episodes and My list stay."), listOf(tr("Keep it") to {}, tr("Clear all") to { nav.opened = null; store.clearWatching(); store.notice = tr("Cleared") })) }
    val list = rememberAheadState()
    val scope = rememberCoroutineScope()
    val top by remember { derivedStateOf { list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset < 260 } }
    // Without a banner there is no art to show sharp: the card in focus lights the room, the first one to begin with.
    val bannered = shown.isNotEmpty() || (rows.isEmpty() && store.prefs.banner && store.homeError == null)
    LaunchedEffect(top, bannered) { nav.stage = top && bannered; if (!bannered) nav.art = null }
    LaunchedEffect(bannered, store.current?.id, rows.isEmpty()) { if (!bannered) rows.firstOrNull()?.items?.firstOrNull()?.let { nav.lead = it } }
    // Rows below the banner light the room with the card in focus.
    val onFocus = remember { { t: Title -> if (!nav.stage) nav.lead = t } }
    var homeTop by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(nav.homeTop) }
    LaunchedEffect(nav.homeTop) { if (homeTop != nav.homeTop) { homeTop = nav.homeTop; list.scrollToItem(0) } }
    if (store.platform.keys) LaunchedEffect(rows.isNotEmpty(), store.current?.id) { if (rows.isNotEmpty()) { if (nav.opened == null || !back.take()) first.take() } }
    // Back climbs to the top before it leaves.
    store.platform.BackHandler(!top) { scope.launch { list.scrollToItem(0); first.take() } }
    val round = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)
    val buttons: @Composable RowScope.() -> Unit = {
        // To join one, or see the one this is in.
        val party = store.party.active
        val toParty = { nav.partyPlay = null; nav.party = PartyView.Room }
        // A remote and a mouse can't pull the list down: this asks the source again.
        @Composable fun Refresh(m: Modifier) {
            // While Home is asked again, the blob where the arrow was.
            Box(m.pressable(22.dp) { store.showHome(); store.trackers.lists.pull(true); if (liveHere) store.live.load() }, Alignment.Center) { if (store.homeLoading) Busy(width = 22.dp, blob = 22.dp) else Icon(Icons.refresh, 19.dp) } }
        if (wide) Row(Modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            SourcePill(nav, if (shown.isEmpty()) Modifier.focusRequester(first) else Modifier)
            // Searches this source; a phone has Search in its bar below.
            Box(Modifier.pressable(22.dp) { nav.searchHere = true; nav.tab = Tab.Search }.size(44.dp).background(Ink.raised, round), Alignment.Center) { Icon(Icons.search, 19.dp) }
            if (store.platform.keys) Refresh(Modifier.size(44.dp).background(Ink.raised, round))
            Box(Modifier.pressable(22.dp) { toParty() }.size(44.dp).background(if (party) Ink.pandan else Ink.raised, round), Alignment.Center) { Icon(Icons.people, 20.dp, if (party) Ink.on else Ink.ivory) }
        } else {
            // A phone: the source as a pill that says which it is, and the party and the profile together in one.
            Box(Modifier.weight(1f)) { SourcePill(nav, if (shown.isEmpty()) Modifier.focusRequester(first) else Modifier, glass = true) }
            Row(Modifier.glassy(round).padding(3.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
                if (store.platform.keys) Refresh(Modifier.size(38.dp))
                Box(Modifier.pressable(19.dp) { toParty() }.size(38.dp).background(if (party) Ink.pandan else Color.Transparent, CircleShape), Alignment.Center) {
                    Icon(Icons.people, 20.dp, if (party) Ink.on else Ink.pandan)
                }
                Box(Modifier.padding(horizontal = 4.dp).size(1.dp, 20.dp).background(Ink.ivory.copy(alpha = .22f)))
                // A phone has no rail to carry the picture.
                Box(Modifier.pressable(19.dp) { nav.openProfile(store) }.avatarSpot(nav.flight, false).clip(CircleShape)) { Avatar(store.profile, 38.dp) }
            }
        }
    }
    // Up and down keep a row's header above it and its titles below.
    // The trackers' lists too, for what they add to Keep watching.
    val (pulls, pullMark) = rememberPull(store.homeLoading) { store.showHome(); store.trackers.lists.pull(true); if (liveHere) store.live.load() }
    Box { Margins(60.dp, 64.dp) { LazyColumn(Modifier.fillMaxSize().then(pulls).scrollBar(list), list, contentPadding = PaddingValues(bottom = 110.dp)) {
        item(key = "banner", contentType = 1) {
            Column {
                if (wide) Row(Modifier.clearOfTop().padding(start = edge, end = edge, top = 18.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { buttons() }
                // On a phone they stay at the top, over the picture.
                else if (!bannered) Spacer(Modifier.clearOfTop().height(68.dp))
                Box(if (wide) Modifier else Modifier.fadesAway(list, 420.dp)) { if (shown.isNotEmpty()) Banner(shown, nav, edge, Modifier.focusRequester(first), open) else if (bannered) BannerBones(edge) }
                Spacer(Modifier.height(if (!bannered) 26.dp else if (wide) 4.dp else 22.dp))
            }
        }
        // Live TV under the banner, where there are channels and it is wanted.
        if (liveHere && store.live.any) item(key = " live", contentType = 9) { LiveRow(nav, edge) }
        // Keep watching, the categories, then the source's own rows.
        if (watching.isNotEmpty() || away.isNotEmpty()) item(key = " watching", contentType = 4) {
            Column(Modifier.padding(bottom = 22.dp)) {
                Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, bottom = 10.dp).height(32.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Txt(if (media == Media.Manga || media == Media.Novels) tr("Keep reading") else tr("Keep watching"), type.row, Modifier.weight(1f))
                    // Right from the last card comes here; down goes back.
                    if (watching.isNotEmpty()) Row(Modifier.focusRequester(clear).focusProperties { down = starts[0] }.pressable(16.dp) { clearWatching() }.padding(horizontal = 10.dp, vertical = 6.dp)) { Txt(tr("Clear all"), type.small) }
                }
                // As posters where the person chose them, unless the source's posters are wide themselves (as any row's, by its first);
                // manga and novels always so, as their covers are.
                val reading = media == Media.Manga || media == Media.Novels
                val cards = store.prefs.cards(store.platform); val posters = reading || cards == WatchCards.Posters && watching.firstOrNull()?.let { !Shapes.of(it.first.title) } != false
                val wideW = if (posters) cardW else if (store.platform.hasWindow && wide) 296.dp else if (wide) 206.dp else 190.dp
                val along = rememberAheadState(); Sideways(along, 82.dp) { Margins(edge, edge) { LazyRow(Modifier.focusRestorer(starts[0]).focusGroup(), along, PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(watching.size, key = { watching[it].first.title.key }, contentType = { 0 }) { i ->
                        val (p, from) = watching[i]; val t = p.title; val id = " watching" + t.key
                        fun play() { nav.opened = id; if (from != null) nav.openListed(store, t) else if (p.caughtUp) open(t) else nav.push(resume(p)) }
                        WatchCard(p, wideW, 0, (if (i == 0) Modifier.focusRequester(starts[0]) else Modifier).then(if (i == watching.lastIndex && away.isEmpty()) Modifier.focusProperties { right = clear } else Modifier).then(if (nav.opened == id) Modifier.focusRequester(back) else Modifier), { onFocus(t) }, {
                            nav.opened = id
                            if (from != null) nav.sheet = Sheet(t.name, listOfNotNull(place(p.season, p.number), tr("From {1}", from.first.label)).joinToString("  ·  "), listOf(
                                (if (t.explored) tr("Open its page") else tr("Search")) to { play() },
                                tr("Remove from Keep watching") to { tracked.hide(from.first, from.second) },
                            ))
                            else nav.sheet = Sheet(t.name, listOfNotNull(place(p.season, p.number), t.source.substringAfter('/')).joinToString("  ·  "), listOfNotNull(
                                if (p.caughtUp) null else tr("Play") to { play() },
                                tr("Open its page") to { open(t) },
                                tr("Remove from Keep watching") to { store.forget(t) },
                                if (watching.size > 1) tr("Clear all of Keep watching") to { clearWatching() } else null,
                            ))
                        }, posters, !reading && cards == WatchCards.Backdrops) { play() }
                    }
                    items(away.size, key = { " away" + away[it].first.name }, contentType = { 1 }) { i ->
                        val (m, l) = away[i]
                        AwayCard(m, l, if (posters) wideW * .8f else wideW * .75f, if (posters) wideW * 1.5f else wideW * .5625f,
                            (if (i == 0 && watching.isEmpty()) Modifier.focusRequester(starts[0]) else Modifier).then(if (i == away.lastIndex && watching.isNotEmpty()) Modifier.focusProperties { right = clear } else Modifier)) { nav.goTo(store, m, l.first().title) }
                    }
                } } }
            }
        }
        val categories = store.current?.let { store.categories[it.id] }.orEmpty()
        // Its place is held where the source is known to have them.
        if (store.homeError == null && store.current?.let { it.id in store.saved.categorised && it.id !in store.silent && (rows.isEmpty() || store.categories[it.id] == null) } == true) item(key = "categories to come", contentType = 8) {
            Column(Modifier.padding(start = edge, bottom = 26.dp)) { Txt(tr("Categories"), type.row, Modifier.padding(bottom = 12.dp)); Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { repeat(if (wide) 5 else 3) { Bone(Modifier.size(140.dp, 56.dp), 16.dp) } } }
        }
        if (categories.isNotEmpty() && rows.isNotEmpty()) item(key = "categories", contentType = 3) {
            Column(Modifier.padding(bottom = 26.dp)) {
                Txt(tr("Categories"), type.row, Modifier.padding(start = edge, bottom = 12.dp))
                val names = remember(categories, Labels.called, Labels.meant, Labels.on) { saidAll(categories.map { it.name }) }
                Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).focusRestorer(starts[1]).focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(categories.size, key = { categories[it].id }, contentType = { 0 }) { i ->
                        CategoryTile(names[i], categories[i].name, if (i == 0) Modifier.focusRequester(starts[1]) else Modifier) { store.current?.let { nav.push(Screen.InCategory(it, categories[i])) } }
                    }
                } }
            }
        }
        items(rows.size, key = { rows[it].name }, contentType = { 0 }) { i ->
            val row = rows[i]; val pager = store.pages(row)
            TitleRow(row.name, pager?.items ?: row.items, cardW, edge, onFocus, if (i == 0) starts[2] else null, null, nav.opened to back, pager,
                onAll = if (pager == null) null else ({ nav.push(Screen.Listing(row.name, store.current?.name.orEmpty(), pager)) }),
            ) { t -> nav.opened = row.name + t.key; open(t) }
        }
        if (rows.isEmpty()) {
            if (store.homeError != null) item(key = "error") {
                Column(Modifier.fillMaxWidth().padding(edge, 60.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Txt(store.homeError!!, type.body, maxLines = 3); Spacer(Modifier.height(14.dp)); CheckButton(Modifier.padding(bottom = 12.dp)) { store.showHome() }; SiteButton(store.homeError, store.current?.id, null, Modifier.padding(bottom = 12.dp)) { store.showHome() }; if (store.downloads.all.any { it.state == Saved2.Done }) { Button(tr("Watch what is downloaded"), Icons.download, Look.Primary) { nav.showDownloads() }; Spacer(Modifier.height(10.dp)) }; Button(tr("Try again")) { store.showHome() }
                }
            } else item(key = "bones") {
                Column(Modifier.padding(horizontal = edge)) {
                    Bone(Modifier.padding(bottom = 10.dp).size(150.dp, 20.dp)); Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(14.dp)) { repeat(if (wide) 7 else 3) { Bone(Modifier.size(cardW, cardW * 1.5f), 10.dp) } }
                }
            }
        }
    } }
    if (!wide) HeadBar(list, edge, buttons)
    pullMark() }
}

/** Before there is a source: what there is to watch, going by. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Welcome(nav: Nav) {
    val type = LocalType.current; val first = nav.entry; val wide = LocalWide.current
    val store = LocalStore.current; val x = store.explore
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    LaunchedEffect(Unit) { x.load(if (x.hasKey && store.prefs.exploring == Exploring.Films) Exploring.Films else Exploring.Anime, Seek()) }
    val titles = remember(x.rows) { x.rows.flatMap { it.pager.items }.filter { it.poster != null }.distinctBy { it.poster } }
    Box(Modifier.fillMaxSize().ground().clipToBounds()) {
        if (titles.size >= 12) Wall(titles, if (wide) Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(.66f) else Modifier.align(Alignment.TopCenter).fillMaxWidth().fillMaxHeight(.62f))
        // Gone by where the words are.
        Box(Modifier.fillMaxSize().drawBehind {
            if (wide) { val rtl = Lang.rtl; drawRect(Brush.horizontalGradient(0f to Ink.base, .36f to Ink.base, .62f to Ink.base.copy(alpha = .55f), 1f to Ink.base.copy(alpha = .12f), startX = if (rtl) size.width else 0f, endX = if (rtl) 0f else size.width)); drawRect(Brush.verticalGradient(0f to Ink.base.copy(alpha = .7f), .2f to Color.Transparent, .75f to Color.Transparent, 1f to Ink.base)) }
            else drawRect(Brush.verticalGradient(0f to Ink.base.copy(alpha = .45f), .16f to Color.Transparent, .28f to Ink.base.copy(alpha = .15f), .44f to Ink.base.copy(alpha = .72f), .55f to Ink.base))
        })
        Column(if (wide) Modifier.align(Alignment.CenterStart).padding(start = 48.dp).widthIn(max = 460.dp) else Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 120.dp)) {
            Logo(30.dp, Modifier.padding(bottom = 26.dp))
            Txt(if (store.platform.hour in 5..16) tr("What are you\nwatching today?") else tr("What are you\nwatching tonight?"), type.hero, maxLines = 3)
            Txt(tr("Add extensions to fill this screen."), type.body, Modifier.padding(top = 14.dp, bottom = 24.dp), 2)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(tr("Add extensions"), Icons.plus, Look.Primary, Modifier.focusRequester(first)) { nav.push(Screen.Extensions()) }
                Button(tr("Explore"), Icons.compass) { nav.tab = Tab.Explore }
            }
        }
    }
}

/** A category with no source in it: where to get one, or the sources that could be shown here. */
@Composable
private fun NoneHere(nav: Nav, media: Media) {
    val type = LocalType.current; val first = nav.entry; val wide = LocalWide.current
    val store = LocalStore.current
    if (store.platform.keys) LaunchedEffect(media) { first.take() }
    val hidden = store.prefs.hiddenIn(store.homeSources, media)
    Box(Modifier.fillMaxSize().ground().drawBehind { drawRect(Brush.radialGradient(listOf(media.color.copy(alpha = .22f), Color.Transparent), androidx.compose.ui.geometry.Offset(size.width * .7f, 0f), size.width * .9f)) }) {
        Column(if (wide) Modifier.align(Alignment.CenterStart).padding(start = 48.dp).widthIn(max = 480.dp) else Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 130.dp)) {
            Box(Modifier.padding(bottom = 22.dp).size(64.dp).background(media.color.copy(alpha = .18f), RoundedCornerShape(20.dp)), Alignment.Center) { Icon(media.icon, 30.dp, media.color) }
            Txt(tr("Nothing in {1} yet", media.label), type.hero, maxLines = 3)
            Txt(if (hidden.isNotEmpty()) tr("{1} could show here. Show them in Sources, or add extensions.", counted(hidden.size, "source")) else tr("Add extensions that have it to fill this screen."), type.body, Modifier.padding(top = 14.dp, bottom = 24.dp), 3)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(tr("Add extensions"), Icons.plus, Look.Primary, Modifier.focusRequester(first)) { nav.push(Screen.Extensions()) }
                if (hidden.isNotEmpty()) Button(tr("Sources"), Icons.sources) { nav.push(Screen.PickSource) }
            }
        }
    }
}

/** Columns of posters, drifting by turns up and down; still on a small box. */
@Composable
private fun Wall(titles: List<Title>, modifier: Modifier) = BoxWithConstraints(modifier) {
    val store = LocalStore.current; val still = store.light
    val w = if (maxWidth < 500.dp) 112.dp else 150.dp; val h = w * 1.5f; val gap = 14.dp
    val columns = (maxWidth / (w + gap)).toInt() + 2; val each = (maxHeight / (h + gap)).toInt() + 2
    val drift = if (still) null else androidx.compose.animation.core.rememberInfiniteTransition().animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(each * 9000, easing = androidx.compose.animation.core.LinearEasing)))
    val come = remember { androidx.compose.animation.core.Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) { come.animateTo(1f, androidx.compose.animation.core.tween(900)) }
    Row(Modifier.align(Alignment.Center).requiredWidth((w + gap) * columns).graphicsLayer { rotationZ = -7f; scaleX = 1.12f; scaleY = 1.12f; alpha = come.value }, Arrangement.spacedBy(gap)) {
        for (c in 0 until columns) Column(Modifier.requiredHeight((h + gap) * each).wrapContentHeight(Alignment.Top, unbounded = true).graphicsLayer {
            val whole = (h + gap).toPx() * each; val p = drift?.value ?: .3f
            translationY = if (c % 2 == 0) -whole * p else -whole * (1 - p)
        }, Arrangement.spacedBy(gap)) {
            // Twice over, so that its end meets its beginning.
            repeat(2) { for (r in 0 until each) Poster(titles[(c * each + r) % titles.size], w, h, radius = 14.dp) }
        }
    }
}

@Composable
fun DetailsScreen(screen: Screen.DetailsOf, nav: Nav) {
    val start = screen.title
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }
    val first = remember { FocusRequester() }
    LaunchedEffect(attempt) {
        error = null
        if (screen.details == null) screen.details = store.known(start)
        if (screen.details == null) try { screen.details = store.details(start) } catch (e: CancellationException) { throw e } catch (t: Throwable) { store.checkClock(); error = t.message ?: tr("Could not open this title") }
    }
    val d = screen.details
    val stremioSeries = remember(start.key) { start.url.startsWith("series|") && store.source(start.source)?.addon != null }
    LaunchedEffect(d, stremioSeries) {
        if (stremioSeries && d != null && d.tvMazeUrl == null && d.episodes.isNotEmpty() &&
            (d.cast.any { it.picture == null } || d.episodes.any { it.rating == null || it.poster == null || it.plot == null || it.aired == null || it.minutes == null })) {
            val filled = d.moreEpisodeInfo(store.platform)
            if (screen.details === d) screen.details = filled
        }
    }
    // Which title it is, ready for the player's skips.
    val reading = start.read; val novel = start.type == NovelParts.KIND
    // Its trailer, looked for at once rather than once its details are there.
    LaunchedEffect(Unit) { if (!reading && !novel && start.type != "Live" && start.source != DIRECT && start.source != LIVE && start.source != YOUTUBE) store.trailerSoon(start) }
    LaunchedEffect(d) { if (d != null && d.episodes.isNotEmpty() && store.prefs.skips && !reading) store.idsOf(start, d, false) }
    val tile = remember { FocusRequester() }
    // Which button's choices are open: the focus goes back to it.
    val tools = remember { List(3) { FocusRequester() } }
    var tool by remember { mutableIntStateOf(-1) }
    if (store.platform.keys) {
        LaunchedEffect(error != null) { first.take() }
        LaunchedEffect(nav.closedSheet) { if (nav.closedSheet > 0 && nav.sheet == null && nav.stack.lastOrNull() === screen) { if (tool >= 0) tools[tool].take() else tile.take(); tool = -1 } }
        LaunchedEffect(d != null) { if (d != null && screen.opened != null) tile.take() }
    }
    val t = d?.title ?: start
    // Wide, its trailer plays behind the page where its art was: the art goes meanwhile.
    val hero = remember(start.key) { Hero(!store.prefs.trailerSound) }
    val picture = rememberAmbient { val art = d?.background ?: t.poster; if (art != null) Light(t, art, wide && !hero.showing) else null }
    val edge = if (wide) 56.dp else 20.dp
    val groups = remember(d) { d?.episodes.orEmpty().groupBy { Pair(it.season, it.dub) } }
    val progress = store.progress(start)
    val group = screen.group ?: remember(d) { d?.episodes?.firstOrNull { it.data == progress?.data }?.let { Pair(it.season, it.dub) } ?: groups.keys.firstOrNull() }
    val episodes = groups[group].orEmpty()
    val looks = store.looks(start)
    val pictured = stremioSeries || remember(episodes, looks) { looks != null && episodes.any { looks.of(it)?.picture != null } }
    val dense = remember(episodes, pictured) { !pictured && numbersOnly(episodes) }
    val columns = if (dense) (if (wide) 10 else 5) else if (wide && stremioSeries) 2 else if (wide) 3 else 1
    val ordered = remember(episodes, screen.newest) { if (screen.newest) episodes.asReversed() else episodes }
    val pages = remember(ordered, dense) { pagesOf(ordered, if (!dense) 30 else if (ordered.size > 500) 100 else 50) }
    val page = (if (screen.page >= 0) screen.page else remember(pages) { pages.indexOfFirst { p -> p.any { it.data == progress?.data } } }).coerceIn(0, pages.size - 1)
    // Searched: those whose number begins so, or whose name says it, all of them rather than a range.
    val q = screen.find.text.toString().trim()
    val found = remember(ordered, q) { if (q.isEmpty()) null else ordered.filter { e -> e.number?.toString()?.startsWith(q) == true || e.full().contains(q, ignoreCase = true) } }
    val lines = remember(pages, page, columns, found) { (found ?: pages[page]).chunked(columns) }
    // Its episodes' pictures where they can be had (anime's a page at a time).
    LaunchedEffect(d, pages[page]) { if (d != null && d.episodes.isNotEmpty() && !reading) store.findLooks(start, d, d.episodes, pages[page]) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val marks = store.marks(start)
    // A manga's chapters are kept as they are: no stream or size to choose.
    fun keep(own: Title, list: List<Episode>, film: Boolean, art: String?) { if (reading) store.downloads.add(own, list, false, art, 0) else askDownload(store, nav, scope, own, list, film, art) }
    fun playAt(e: Episode, chosen: Pair<Streams, Stream>? = null) {
        screen.opened = e.data
        if (novel) { val all = d!!.episodes; val left = progress?.takeIf { it.data == e.data && !finished(it.positionMs, it.durationMs) }; nav.push(Screen.Novel(t.copy(url = start.url), all, all.indexOf(e), left?.within ?: 0f)); return }
        if (reading) { val all = d!!.episodes; val left = progress?.takeIf { it.data == e.data && !finished(it.positionMs, it.durationMs) }; nav.push(Screen.Read(t.copy(url = start.url), all, all.indexOf(e), left?.positionMs?.toInt() ?: 0, startWithin = left?.within ?: 0f)); return }
        val line = queue(d!!.episodes, e); nav.push(Screen.Play(t.copy(url = start.url), line, line.indexOf(e), progress?.takeIf { it.data == e.data }?.positionMs ?: 0, d?.background, chosen = chosen)) }
    val hasTools = episodes.size > 1 || groups.size > 6
    // What comes before the episodes.
    val before = 1 + (if (d?.cast.isNullOrEmpty()) 0 else 1) + (if (groups.size in 2..6) 1 else 0) + (if (hasTools) 1 else 0)
    // Where the lines of episodes really begin in the list: [before] is a guess, as the page above them changes with the title.
    val lineKeys by rememberUpdatedState(lines.map { it[0].data })
    suspend fun toLine(line: Int, offset: Int = 0) {
        list.scrollToItem((before + line).coerceAtLeast(0), offset)
        repeat(3) {
            withFrameNanos { }
            val seen = list.layoutInfo.visibleItemsInfo
            val hit = seen.firstOrNull { it.key in lineKeys }
            if (hit == null) { list.scrollToItem((seen.lastOrNull()?.index ?: 0) + 1); return@repeat }
            val first = hit.index - lineKeys.indexOf(hit.key)
            if (seen.none { it.index == first + line } || offset != 0) list.scrollToItem((first + line).coerceAtLeast(0), offset)
            return
        }
    }
    // The one asked for by its number: lit a moment, as a mouse puts no ring on what has the focus.
    var lit by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(lit) { if (lit != null) { kotlinx.coroutines.delay(2200); lit = null } }
    fun reach(e: Episode, line: Int) {
        screen.opened = e.data
        scope.launch {
            if (list.layoutInfo.visibleItemsInfo.none { it.key == lineKeys.getOrNull(line) }) toLine((line - 1).coerceAtLeast(0))
            tile.take()
        }
    }
    /** Where this person is in the show: the episode Play would play. Nothing seen yet, nowhere. */
    val here = progress?.let { p -> episodes.firstOrNull { it.data == p.data } } ?: if (episodes.any { marks[it.id] == 1f }) episodes.firstOrNull { marks[it.id] != 1f } else null
    // Ready for Play: asked for once this person has stayed a moment.
    val likely = if (d == null) null else if (d.episodes.isEmpty()) d.movieData else (here ?: queue(d.episodes, episodes.first()).firstOrNull { marks[it.id] != 1f })?.data
    LaunchedEffect(likely) { if (likely != null) { delay(900); store.prepare(t, likely) } }
    val hereLine = if (here == null) -1 else lines.indexOfFirst { here in it }
    /** [choose]: held (or right-clicked), its streams are listed here first, and the one picked plays. */
    fun play(choose: Boolean = false) {
        if (d == null) return
        // Where it stands, else the first one not seen yet.
        val e = if (d.episodes.isEmpty()) null else d.episodes.firstOrNull { it.data == progress?.data } ?: queue(d.episodes, episodes.first()).let { q -> q.firstOrNull { marks[it.id] != 1f } ?: q.first() }
        val data = e?.data ?: d.movieData ?: return
        fun go(chosen: Pair<Streams, Stream>?) {
            if (e == null) nav.push(Screen.Play(t.copy(url = start.url), listOf(Episode(t.name, null, null, data, null, null, null)), 0, progress?.positionMs ?: 0, d.background, chosen = chosen))
            else { playAt(e, chosen); screen.opened = null }
        }
        if (choose) chooseStream(store, nav, scope, t.copy(url = start.url), data, e ?: Episode(t.name, null, null, data, null, null, null), d, e == null, ::go) else go(null)
    }
    Box(Modifier.fillMaxSize().ambient(picture)) { if (wide) PageTrailer(t.copy(url = start.url), d, hero, list); Margins(200.dp, 110.dp) { LazyColumn(Modifier.fillMaxSize().scrollBar(list), list, contentPadding = PaddingValues(bottom = 60.dp)) {
        item(key = "head") {
            val head = @Composable { m: Modifier ->
                Column(m) {
                    Txt(t.name, type.hero, maxLines = 3)
                    // Its age rating: its source's, else TMDB's by the ids the source gives.
                    val rating by produceState(d?.rating, d) { value = d?.rating ?: d?.let { store.ratingOf(t, it).first } }
                    Meta(t, d?.minutes, Modifier.padding(top = 12.dp), rating)
                    // Down goes to the episode one is at, past what is between.
                    FlowRow((if (wide) Modifier else Modifier.fillMaxWidth()).padding(top = 20.dp).onPreviewKeyEvent { k ->
                        if (k.key != Key.DirectionDown || hereLine < 0) false else { if (k.type == KeyEventType.KeyDown) reach(here!!, hereLine); true }
                    }, Arrangement.spacedBy(12.dp), Arrangement.spacedBy(10.dp)) {
                        if (error != null) { SiteButton(error, start.source, start) { attempt++ }; Button(tr("Try again"), null, if (wantsSite(error)) Look.Plain else Look.Primary, Modifier.focusRequester(first)) { attempt++ }; CheckButton { attempt++ } }
                        else {
                            val playable = d != null && (d.movieData != null || d.episodes.isNotEmpty())
                            Button(
                                if (reading) { if (d != null && !playable) tr("Nothing to read yet") else progress?.let { p -> (if (p.positionMs > 0 && !p.caughtUp) tr("Continue") else tr("Read")) + (p.episode?.let { "  ·  $it" } ?: "") } ?: tr("Read") }
                                else if (d != null && !playable) tr("Nothing to play yet") else progress?.let { p -> (if (p.positionMs > 0 && !p.caughtUp) tr("Resume") else tr("Play")) + (place(p.season, p.number)?.let { "  $it" } ?: "") } ?: tr("Play"),
                                if (reading) Icons.book else Icons.play, Look.Primary, (if (wide) Modifier else Modifier.fillMaxWidth()).focusRequester(first), playable,
                                onLong = if (reading) null else ({ if (playable) play(choose = true) }),
                            ) { play() }
                        }
                        val kept = store.kept(start)
                        Button(if (store.isSaved(start)) tr("In my list") else if (kept) tr("In a collection") else tr("My list"), if (kept) Icons.check else Icons.plus, modifier = if (wide) Modifier else Modifier.weight(1f)) { nav.saveTo = start }
                        // The same title on one of the person's own servers.
                        val owned by produceState<Pair<MediaServer, Title>?>(null, d) { if (d != null && !reading && store.saved.servers.isNotEmpty() && store.source(start.source)?.server == null) value = store.library.owned(d.title.name, d.title.year ?: start.year, d.ids).firstOrNull() }
                        owned?.let { (s, at) -> Button(tr("On {1}", s.name), Icons.library, modifier = if (wide) Modifier else Modifier.weight(1f)) { nav.push(Screen.DetailsOf(at)) } }
                        // Its trailer, played here: found when asked for.
                        if (error == null && d != null && !reading && !novel && t.type != "Live" && start.source != DIRECT && start.source != LIVE) TrailerButton(t.copy(url = start.url), d, nav, round = !wide)
                        // A remote reaches the trailer's sound here, not at the top.
                        if (wide && store.platform.isTv) HeroSound(hero, inRow = true) { first.take() }
                        // Kept for when there is no connection.
                        if (error == null && t.type != "Live" && !novel && d != null && (d.movieData != null || d.episodes.isNotEmpty())) {
                            val film = d.episodes.isEmpty()
                            val state by remember(d) { derivedStateOf { if (film) store.downloads.of(start, d.movieData.orEmpty())?.state else null } }
                            Box(Modifier.focusRequester(tools[2]).pressable(24.dp) {
                                tool = 2
                                val own = t.copy(url = start.url); val art = d.background ?: t.poster
                                if (film) { val k = store.downloads.of(start, d.movieData!!); if (k == null) keep(own, listOf(Episode(t.name, null, null, d.movieData, null, null, null)), true, art) else downloadSheet(store, nav, k) }
                                else {
                                    fun free(l: List<Episode>) = l.filter { store.downloads.of(start, it.data) == null }
                                    val left = free(episodes); val unseen = left.filter { marks[it.id] != 1f }; val next = queue(d.episodes, here ?: episodes.first()).let { q -> q.drop(q.indexOfFirst { it.data == (here ?: episodes.first()).data }.coerceAtLeast(0)) }
                                    nav.sheet = Sheet(tr("Download"), if (reading) tr("Hold a chapter to download just that one") else tr("Hold an episode to download just that one"), listOfNotNull(
                                        free(next).firstOrNull()?.let { e -> (place(e.season, e.number) ?: e.name ?: tr("The next one")) to { keep(own, listOf(e), false, art) } },
                                        free(next).take(5).takeIf { it.size == 5 }?.let { l -> tr("The next 5") to { keep(own, l, false, art) } },
                                        if (unseen.size in 2 until left.size) (if (reading) tr("All not read here ({1})", unseen.size) else tr("All not watched here ({1})", unseen.size)) to { keep(own, unseen, false, art) } else null,
                                        if (left.size > 1) tr("All of these ({1})", left.size) to { keep(own, left, false, art) } else null,
                                        if (store.downloads.all.any { it.title.key == start.key }) tr("See what is downloaded") to { nav.stack.clear(); nav.showDownloads() } else null,
                                    ))
                                }
                            }.size(48.dp).background(Ink.raised, RoundedCornerShape(24.dp)), Alignment.Center) { Icon(Icons.download, 20.dp, if (state == Saved2.Done) Ink.pandan else Ink.ivory) }
                        }
                        // Others in step with this one.
                        if (error == null && t.type != "Live" && !reading && store.source(t.source)?.let { it.addon == null } == true) Box(Modifier.pressable(24.dp) { nav.partyPlay = ::play; nav.party = PartyView.Room }.size(48.dp).background(Ink.raised, androidx.compose.foundation.shape.RoundedCornerShape(24.dp)), Alignment.Center) { Icon(Icons.people, 20.dp, if (store.party.active) Ink.pandan else Ink.ivory) }
                        // Its own page on the source's site, where its comments are: in the browser, or as a code to scan where there is none.
                        d?.ids?.get("web")?.takeIf { it.startsWith("http") }?.let { web -> Box(Modifier.pressable(24.dp) { nav.open(store, t.name, web) }.size(48.dp).background(Ink.raised, RoundedCornerShape(24.dp)), Alignment.Center) { Icon(Icons.globe, 20.dp, Ink.ivory) } }
                    }
                    if (error != null) Said(error!!, false, Modifier.padding(top = 14.dp).widthIn(max = 620.dp))
                    if (d == null && error == null) Column(Modifier.padding(top = 22.dp).widthIn(max = 620.dp), Arrangement.spacedBy(10.dp)) {
                        for (part in listOf(1f, .94f, .6f)) Bone(Modifier.fillMaxWidth(part).height(13.dp))
                    }
                    d?.plot?.let { var all by remember { mutableStateOf(false) }; Txt(it, type.body.copy(color = Ink.ivory.copy(alpha = .8f)), Modifier.padding(top = 18.dp).widthIn(max = 620.dp).then(if (store.platform.isTv) Modifier else Modifier.pointerInput(Unit) { detectTapGestures { all = !all } }), if (all) 60 else if (wide) 5 else 4) }
                    if (!d?.tags.isNullOrEmpty()) Txt(d.tags.take(6).joinToString("   "), type.small, Modifier.padding(top = 12.dp))
                }
            }
            if (wide) WideHero(hero) { poster -> Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 48.dp, bottom = 30.dp), Arrangement.spacedBy(40.dp), Alignment.Top) {
                head(Modifier.weight(1f)); Poster(t, 208.dp, 312.dp, poster)
            } } else BoxWithConstraints {
                // Its picture from edge to edge, gone by where the words are; its trailer in it where one plays.
                val w = maxWidth; val art = d?.background; val h = if (art != null) w * .72f + barHeight() else minOf(w * 1.05f, 440.dp)
                PhoneHero(t.copy(url = start.url), d, w, h, art ?: t.poster, edge)
                Column(Modifier.padding(start = edge, end = edge, top = h - 64.dp, bottom = 20.dp)) { head(Modifier.fillMaxWidth()) }
            }
        }
        if (d == null && error == null) item(key = "bones") {
            Column(Modifier.padding(horizontal = edge), Arrangement.spacedBy(10.dp)) {
                repeat(3) { Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { repeat(if (wide) 3 else 1) { Bone(Modifier.weight(1f).height(58.dp), 14.dp) } } }
            }
        }
        if (!d?.cast.isNullOrEmpty()) item(key = "cast") {
            // Names alone (Cinemeta's) get their faces from TMDB as they come.
            val cast by produceState(d.cast, d) { value = store.castOf(t, d) }
            CastRow(cast, t, edge, store.explore.castOpens(t, d.ids, nav))
        }
        if (groups.size in 2..6) item(key = "groups") {
            Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).padding(bottom = 16.dp).focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(groups.keys.toList()) { g -> Chip(listOfNotNull(g.first?.let { tr("Season {1}", it) }, g.second).joinToString(" · ").ifEmpty { tr("Episodes") }, g == group) { screen.group = g; screen.page = 0 } }
            } }
        }
        if (hasTools) item(key = "tools", contentType = 4) {
            fun name(g: Pair<Int?, String?>) = listOfNotNull(g.first?.let { tr("Season {1}", it) }, g.second).joinToString(" · ").ifEmpty { tr("Episodes") }
            FlowRow(Modifier.fillMaxWidth().padding(start = edge, end = edge, bottom = 14.dp), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Txt(if (reading) tr("{1} chapters", episodes.size) else tr("{1} episodes", episodes.size), type.row, Modifier.padding(end = 6.dp))
                if (groups.size > 6 && group != null) Drop(name(group), Modifier.focusRequester(tools[0])) {
                    tool = 0; val all = groups.keys.toList()
                    nav.sheet = Sheet(tr("Season"), null, all.map { g -> name(g) to { screen.group = g; screen.page = 0 } }, all.indexOf(group))
                }
                if (pages.size > 1 && found == null) Drop(rangeLabel(pages[page], page * pages[0].size), Modifier.focusRequester(tools[1])) {
                    tool = 1
                    nav.sheet = Sheet(tr("Episodes"), null, pages.mapIndexed { i, p -> rangeLabel(p, i * pages[0].size) + (if (p.any { it.data == progress?.data }) "   ·   " + tr("You are here") else "") to { screen.page = i } }, page)
                }
                Button(if (screen.newest) tr("Newest first") else tr("Oldest first")) { screen.newest = !screen.newest; screen.page = 0 }
                // Many of them: searched by number or name as it is typed; a number, entered, goes straight to it.
                if (episodes.size > 12) {
                    val asked = screen.find
                    Field(asked, if (reading) tr("Search chapters") else tr("Search episodes"), Modifier.width(220.dp), ImeAction.Go, icon = Icons.search, onClear = { asked.clearText() }) {
                        val n = asked.text.toString().trim().toIntOrNull() ?: return@Field
                        val e = episodes.firstOrNull { it.number == n } ?: episodes.getOrNull(n - 1)?.takeIf { it.number == null }
                        if (e == null) { store.notice = if (reading) tr("There is no chapter {1} here", n) else tr("There is no episode {1} here", n); return@Field }
                        asked.clearText()
                        val p = pages.indexOfFirst { e in it }; val at = pages[p].indexOf(e) / columns
                        screen.page = p; screen.opened = e.data; lit = e.data
                        scope.launch { withFrameNanos { }; toLine(at, -120); tile.take() }
                    }
                }
            }
        }
        if (episodes.isNotEmpty()) items(lines.size, key = { lines[it][0].data }, contentType = { if (dense) 6 else 5 }) { n ->
            val line = lines[n]
            Row(Modifier.padding(horizontal = edge, vertical = 5.dp), Arrangement.spacedBy(10.dp)) {
                for (e in line) EpisodeTile(start, e, dense, stremioSeries, d?.background ?: t.poster, if (pictured) looks?.of(e) ?: EpisodeLook(null, null, null) else null, if (store.platform.isTv || novel) null else ({ val k = store.downloads.of(start, e.data); if (k == null) keep(t.copy(url = start.url), listOf(e), false, d?.background ?: t.poster) else downloadSheet(store, nav, k) }), progress?.data == e.data, Modifier.weight(1f).then(if (screen.opened == e.data) Modifier.focusRequester(tile) else Modifier).found(lit == e.data), marks[e.id] ?: 0f, {
                    screen.opened = e.data
                    val seen = marks[e.id] == 1f; val line = queue(d!!.episodes, e); val before = line.take(line.indexOf(e) + 1)
                    val plot = e.plot ?: looks?.of(e)?.plot
                    val note = if (stremioSeries) listOfNotNull(e.facts().ifBlank { null }, plot).joinToString("\n\n").ifEmpty { null } else plot
                    nav.sheet = Sheet(e.full(), note, listOfNotNull(
                        (if (reading) tr("Read") else tr("Play")) to { playAt(e) },
                        (if (reading) (if (seen) tr("Mark as not read") else tr("Mark as read")) else if (seen) tr("Mark as not watched") else tr("Mark as watched")) to { store.setWatched(start, listOf(e), !seen) },
                        if (before.size > 1) (if (reading) tr("Mark all up to here as read") else tr("Mark all up to here as watched")) to { store.setWatched(start, before, true) } else null,
                        if (novel) null else store.downloads.of(start, e.data).let { k -> if (k == null) tr("Download") to { keep(t.copy(url = start.url), listOf(e), false, d?.background ?: t.poster) } else tr("Its download") to { downloadSheet(store, nav, k) } },
                    ))
                }) { playAt(e) }
                repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        d?.tvMazeUrl?.let { url ->
            item(key = "episode source") {
                Txt("TVmaze  ·  CC BY-SA", type.small.copy(color = Ink.mute),
                    Modifier.padding(horizontal = edge).pressable(10.dp) { store.platform.openPage(url) }.padding(vertical = 12.dp))
            }
        }
        if (found != null && found.isEmpty()) item(key = "none found") { Txt(tr("Nothing found"), type.small, Modifier.padding(horizontal = edge, vertical = 10.dp)) }
        if (found == null && page < pages.lastIndex) item(key = "next range", contentType = 7) {
            val next = pages[page + 1]
            Row(Modifier.padding(horizontal = edge, vertical = 10.dp)) { Drop(tr("Continue to {1}", rangeLabel(next, (page + 1) * pages[0].size)), Modifier) {
                screen.page = page + 1
                screen.opened = next[0].data
                scope.launch { withFrameNanos { }; toLine(0); tile.take() }
            } }
        }
        if (!d?.related.isNullOrEmpty()) item(key = "related") {
            Spacer(Modifier.height(26.dp))
            TitleRow(tr("More like this"), d.related, cardWidth(), edge, {}) { nav.push(Screen.DetailsOf(it)) }
        }
    } }
    BackBar(nav, list) { m -> if (wide && list.firstVisibleItemIndex == 0) HeroSound(hero, m) } }
}

/** "1-100" by the episodes' own numbers, where they have them. */
fun rangeLabel(page: List<Episode>, start: Int): String {
    val a = page.first().number ?: (start + 1); val b = page.last().number ?: (start + page.size)
    return if (a == b) "$a" else "$a–$b"
}

/** Lit with the colour, fading in and out: the episode just gone to. */
@Composable
private fun Modifier.found(on: Boolean): Modifier {
    val a by androidx.compose.animation.core.animateFloatAsState(if (on) 1f else 0f, androidx.compose.animation.core.tween(if (on) 200 else 600))
    return if (a == 0f) this else drawWithContent {
        drawContent()
        val w = 2.5.dp.toPx()
        drawRoundRect(Ink.pandan.copy(alpha = a), androidx.compose.ui.geometry.Offset(-w, -w), androidx.compose.ui.geometry.Size(size.width + 2 * w, size.height + 2 * w), androidx.compose.ui.geometry.CornerRadius(14.dp.toPx() + w), androidx.compose.ui.graphics.drawscope.Stroke(w))
    }
}

@Composable
private fun EpisodeTile(of: Title, e: Episode, dense: Boolean, rich: Boolean, seriesArt: String?, /** Its picture and name from TMDB, where the list has pictures. */ look: EpisodeLook?, onKeep: (() -> Unit)?, current: Boolean, modifier: Modifier, mark: Float, onLong: () -> Unit, onClick: () -> Unit) {
    val type = LocalType.current
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)
    val seen = mark >= 1f
    // A thin line for how far; watched ones step back and carry a tick.
    val far = if (mark > 0f && !seen) Modifier.drawBehind { drawRoundRect(Ink.pandan, androidx.compose.ui.geometry.Offset(14.dp.toPx(), size.height - 7.dp.toPx()), androidx.compose.ui.geometry.Size((size.width - 28.dp.toPx()) * mark, 3.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(2.dp.toPx())) } else Modifier
    if (rich) {
        val image = e.poster ?: look?.picture
        val plot = e.plot ?: look?.plot
        Column(modifier.pressable(14.dp, onLong = onLong, onClick = onClick).background(Ink.raised, shape).then(far).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Box {
                    Poster(of.copy(name = e.label, posterHeaders = null), 110.dp, 62.dp, url = image ?: seriesArt,
                        fallbackUrl = look?.picture?.takeUnless { it == image } ?: seriesArt)
                    if (current || seen) Box(Modifier.align(Alignment.BottomStart).padding(4.dp).size(21.dp).background(Ink.pandan, CircleShape),
                        Alignment.Center) { Icon(if (current) Icons.play else Icons.check, 12.dp, Ink.on) }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Txt(e.code(), type.small.copy(color = Ink.mute, fontSize = 12.sp))
                        e.rating?.let { Txt("★ " + it.oneDecimal(), type.small.copy(color = Ink.pandan, fontSize = 12.sp)) }
                    }
                    Txt(lookName(of, e, look), type.label.copy(color = if (seen) Ink.mute else Ink.ivory), maxLines = 2)
                    val info = e.dateAndTime()
                    if (info.isNotEmpty()) Txt(info, type.small.copy(color = Ink.mute, fontSize = 12.sp), maxLines = 2)
                }
                if (onKeep == null) KeptMark(of, e) else Box(Modifier.size(40.dp).pressable(20.dp, onClick = onKeep), Alignment.Center) {
                    if (LocalStore.current.downloads.of(of, e.data) != null) KeptMark(of, e) else Icon(Icons.download, 17.dp, Ink.mute)
                }
            }
            if (!plot.isNullOrBlank()) Txt(plot, type.small.copy(color = Ink.ivory.copy(alpha = .75f), fontSize = 13.sp, lineHeight = 18.sp),
                Modifier.padding(horizontal = 2.dp, vertical = 2.dp), maxLines = 3)
        }
        return
    }
    if (dense) Box(modifier.pressable(14.dp, onLong = onLong, onClick = onClick).background(if (current) Ink.pandan else Ink.raised, shape).then(far).height(50.dp), Alignment.Center) {
        Txt("${e.number}", type.row.copy(color = if (current) Ink.on else if (seen) Ink.mute else Ink.ivory))
        if (seen && !current) Icon(Icons.check, 12.dp, Ink.pandan, Modifier.align(Alignment.TopEnd).padding(5.dp))
        if (!current) Box(Modifier.align(Alignment.BottomEnd).padding(5.dp)) { KeptMark(of, e) }
    } else Row(modifier.pressable(14.dp, onLong = onLong, onClick = onClick).background(Ink.raised, shape).then(far).height(if (look != null) 84.dp else 58.dp).padding(start = if (look != null) 6.dp else 16.dp, end = 16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        if (look != null) {
            EpisodePicture(of, look, 128.dp)
            // The number above its name; alone where it has none.
            val named = lookTitle(of, e, look)
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                if (named != null) shownNumber(e)?.let { Txt(tr("Episode {1}", it), type.small.copy(color = if (current) Ink.pandan else Ink.mute)) }
                Txt(lookName(of, e, look), if (seen) type.label.copy(color = Ink.mute) else type.label, maxLines = 2)
            }
        } else {
            // The number once: beside a title, or within "Episode 5" when there is none.
            val title = ownTitle(e.name, e.number)
            if (title != null) Txt(e.number?.toString() ?: "•", type.row.copy(color = if (current) Ink.pandan else Ink.mute))
            Txt(title ?: e.number?.let { tr("Episode {1}", it) } ?: e.label, if (seen) type.label.copy(color = Ink.mute) else type.label, Modifier.weight(1f))
        }
        if (current) Icon(Icons.play, 16.dp, Ink.pandan) else if (seen) Icon(Icons.check, 16.dp, Ink.pandan)
        if (onKeep == null) KeptMark(of, e) else Box(Modifier.offset(x = 10.dp).pressable(20.dp, onClick = onKeep).size(40.dp), Alignment.Center) {
            val store = LocalStore.current
            val there by remember(of.key, e.data) { derivedStateOf { store.downloads.of(of, e.data) != null } }
            if (there) KeptMark(of, e) else Icon(Icons.download, 17.dp, Ink.mute)
        }
    }
}

/** An episode's picture from TMDB, 16:9 and [w] wide; a plain tile where it has none. Its source's headers aren't sent there. */
@Composable
fun EpisodePicture(of: Title, look: EpisodeLook?, w: Dp) {
    val h = w * 9 / 16
    val pic = look?.picture
    if (pic == null) Box(Modifier.size(w, h).background(Ink.ivory.copy(alpha = .07f), androidx.compose.foundation.shape.RoundedCornerShape(10.dp)), Alignment.Center) { Icon(Icons.play, 18.dp, Ink.mute) }
    else Poster(of.copy(posterHeaders = null, name = ""), w, h, url = pic, radius = 10.dp)
}

/** An episode's own name beside its picture: its source's, else TMDB's (a pack's file names give way to TMDB's); null where it has only a number. */
fun lookTitle(of: Title, e: Episode, look: EpisodeLook?): String? {
    val own = if (numberInName(e.name) != null) null else ownTitle(e.name, e.number)
    return if (of.source == DIRECT) look?.name ?: own else own ?: look?.name
}
/** Its number as its name has it ("29.1"), else as the source counts it. */
fun shownNumber(e: Episode): String? = numberInName(e.name) ?: e.number?.toString()
/** What an episode is called beside its picture: its own name, else "Episode 29.1" by the number it is shown with. */
fun lookName(of: Title, e: Episode, look: EpisodeLook?): String = lookTitle(of, e, look) ?: shownNumber(e)?.let { tr("Episode {1}", it) } ?: e.label

/** A button that opens choices, and says which is set. */
@Composable
private fun Drop(text: String, modifier: Modifier, onClick: () -> Unit) {
    val type = LocalType.current
    Row(modifier.pressable(24.dp, onClick = onClick).background(Ink.raised, androidx.compose.foundation.shape.RoundedCornerShape(24.dp)).height(46.dp).padding(start = 20.dp, end = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Txt(text, type.label); Icon(Icons.down, 16.dp, Ink.mute)
    }
}

@Composable
fun SearchScreen(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val finder = store.finder
    val here = store.current.takeIf { nav.searchHere }
    // The category's sources, unless every one is asked; Music has none of its own here.
    val media = store.prefs.mediaNow
    val all = nav.searchAll || media == Media.Music
    val scope = here?.id ?: if (all) "*" else media.name
    var aside by remember { mutableStateOf(false) }
    val first = nav.entry
    val found = remember { FocusRequester() }
    val back = remember { FocusRequester() }
    // Coming back, the field stays out of the way until the title has the focus again.
    var settled by remember { mutableStateOf(nav.foundOpened == null) }
    LaunchedEffect(Unit) {
        if (nav.foundOpened != null) { if (!back.take()) found.take(); settled = true; nav.foundOpened = null }
        else if (finder.results.isEmpty() || nav.query.text.isBlank()) first.take()
        else if (store.platform.keys) found.take()
    }
    // It searches once typing rests: people also put the keyboard away without pressing its search key.
    // Read outside composition: typing redraws the field and nothing else.
    val asked = remember { mutableStateOf(nav.query.text.toString() to scope) }
    fun go(other: String? = null) { val q = nav.query.text.toString(); asked.value = q to scope; aside = false; store.find(q, here, other, all) }
    val hint = remember { FocusRequester() }
    val where = remember { FocusRequester() }
    // What is suggested shows while typing, and until a search is made.
    var typed by remember { mutableStateOf(nav.query.text.toString()) }
    var open by remember { mutableStateOf(nav.query.text.isBlank()) }
    var known by remember { mutableStateOf<List<Hint>>(emptyList()) }
    var made by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        snapshotFlow { nav.query.text.toString() }.collectLatest { q ->
            if (q == typed) return@collectLatest
            typed = q; open = q != asked.value.first || q.isBlank(); if (q.isBlank()) known = emptyList()
            delay(350); known = store.known(q)
        }
    }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val keys = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    // Moved to with the arrows, the box shows what it has to suggest; put there by the app itself, it doesn't.
    var quiet by remember { mutableStateOf(true) }
    var entered by remember { mutableStateOf(false) }; var inBox by remember { mutableStateOf(false) }; var inCard by remember { mutableStateOf(false) }
    // Moved away from both, the card goes. A moment's wait: between two of its lines neither has the focus.
    LaunchedEffect(inBox || inCard, nav.sheet == null) {
        if (inBox || inCard || nav.sheet != null) { entered = true; return@LaunchedEffect }
        if (entered) { delay(120); open = false; entered = false }
    }
    fun make(q: String, other: String? = null) {
        if (q.isBlank()) return
        quiet = true
        if (nav.query.text.toString() != q) nav.query.setTextAndPlaceCursorAtEnd(q)
        typed = q; open = false; store.searched(q); go(other); made++
        // A computer's box keeps the focus: cleared, the window gave it back, and its coming back opened the card again.
        keys?.hide(); if (store.platform.isTv) first.requestFocus() else if (!store.platform.hasWindow) focus.clearFocus()
    }
    fun close() { open = false; keys?.hide(); focus.clearFocus() }
    // Asked for again by pressing the box: the text may be older than what is known.
    var pressed by remember { mutableIntStateOf(0) }
    LaunchedEffect(pressed) { if (pressed > 0 && typed.isNotBlank()) known = store.known(typed) }
    // On a remote the first title found takes the focus, once.
    if (store.platform.keys) LaunchedEffect(made) { if (made > 0) { snapshotFlow { finder.results.isNotEmpty() }.first { it }; found.take() } }
    val lines = remember(typed, known, open, store.saved.searches) { if (open && settled) hints(typed, store.saved.searches, store.saved.history.map { it.title }, store.saved.library, known) else emptyList() }
    // Gone with the focus in it, it has nothing left to tell that by.
    LaunchedEffect(lines.isEmpty()) { if (lines.isEmpty()) inCard = false }
    LaunchedEffect(scope) {
        snapshotFlow { nav.query.text.toString() }.collectLatest { q ->
            if (asked.value == (q to scope)) return@collectLatest
            // Suggestions are quicker to choose from than to search past.
            delay(if (asked.value.second != scope) 0 else if (store.prefs.hints) 1400 else 900)
            if (q.trim().length >= 2 || q.isBlank()) go()
        }
    }
    val edge = if (wide) 28.dp else 20.dp
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Searched in one source, its own size.
        val cardW = cardWidth(source = here?.id)
        val columns = ((maxWidth - edge * 2 + 14.dp) / (cardW + 14.dp)).toInt().coerceAtLeast(2)
        // Pressing anywhere else puts the card away.
        Column(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { close() } }.clearOfTop().padding(top = 28.dp)) {
            Field(nav.query, if (here != null) tr("Search {1}", here.name) else if (all) tr("Search every source") else tr("Search {1}", media.label), Modifier.padding(horizontal = edge).widthIn(max = 760.dp).fillMaxWidth().focusRequester(first).onFocusChanged { inBox = it.hasFocus; if (!it.isFocused) quiet = false else if (quiet) quiet = false else if (!open && settled) { open = true; pressed++ } }.focusProperties { canFocus = settled; if (lines.isNotEmpty()) down = hint }, icon = Icons.search, onClear = { nav.query.setTextAndPlaceCursorAtEnd("") }, onPress = { if (!open) { open = true; pressed++ } }) { make(nav.query.text.toString().trim()) }
            val list = rememberAheadState()
            val results = finder.results
            val blank = typed.isBlank()
            Box(Modifier.weight(1f).fillMaxWidth()) {
            // With nothing typed the card has its own room; after that it lies over what is found, which waits until it goes.
            Margins(56.dp, 64.dp) { LazyColumn(
                Modifier.fillMaxSize().padding(top = 4.dp).focusProperties { if (lines.isNotEmpty() && !blank) canFocus = false }.focusProperties { onEnter = { if (lines.isNotEmpty() && !blank) cancelFocusChange() } }.focusGroup().scrollBar(list), list,
                contentPadding = PaddingValues(top = if (lines.isNotEmpty() && blank) hintsHeight(lines.size, true) + 22.dp else 10.dp, bottom = 110.dp),
            ) {
            // Searched in a category, what a source that has both films and anime sends of the other is held aside.
            val held = if (here != null || all) 0 else results.sumOf { r -> r.pager.items.count { store.prefs.aside(it, r.source, media) } }
            item(key = " where") { FlowRow(Modifier.padding(start = edge, end = edge, top = 6.dp, bottom = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (media != Media.Music) Chip(media.label, here == null && !all, Modifier.focusRequester(where).focusProperties { if (lines.isNotEmpty()) up = hint }) { nav.searchHere = false; nav.searchAll = false }
                store.current?.let { Chip(it.name, here != null, Modifier.focusProperties { if (lines.isNotEmpty()) up = hint }) { nav.searchHere = true } }
                Chip(tr("Everywhere"), here == null && all, if (media == Media.Music) Modifier.focusRequester(where) else Modifier) { nav.searchHere = false; nav.searchAll = true }
                if (finder.query.isNotEmpty()) Txt(
                    if (finder.busy) tr("Searching  {1} of {2}", finder.answered, finder.total) else if (finder.total > 1) if (finder.failed > 0) tr("Searched {1} sources, {2} didn't answer", finder.total, finder.failed) else tr("Searched {1} sources", finder.total) else "",
                    type.small, Modifier.align(Alignment.CenterVertically).padding(start = 8.dp),
                )
                if (held > 0) Chip(if (aside) tr("Hide them again") else tr("Show {1} held aside", held), aside) { aside = !aside }
            } }
                if (here != null && results.size == 1) {
                    // One source: all of it, as a page.
                    val pager = results[0].pager
                    items(pager.items.chunked(columns), key = { it[0].url }, contentType = { 1 }) { line ->
                        Row(Modifier.padding(start = edge, end = edge, bottom = 20.dp), Arrangement.spacedBy(14.dp)) {
                            for (t in line) {
                                val id = results[0].source.id + t.key
                                PosterCard(t, cardW, if (nav.foundOpened == id) Modifier.focusRequester(back) else if (t === pager.items[0]) Modifier.focusRequester(found) else Modifier) { store.searched(finder.query); nav.foundOpened = id; nav.push(Screen.DetailsOf(t)) }
                            }
                        }
                    }
                    if (pager.more) item(key = " more") { LaunchedEffect(pager.items.size) { pager.next() }; Box(Modifier.fillMaxWidth().padding(20.dp), Alignment.Center) { Busy() } }
                } else items(results.size, key = { results[it].source.id }, contentType = { 0 }) { i ->
                    val r = results[i]
                    val mine = if (aside || held == 0) r.pager.items else r.pager.items.filterNot { store.prefs.aside(it, r.source, media) }
                    if (mine.isEmpty()) return@items
                    TitleRow(r.source.name, mine, cardW, edge, {}, if (i == 0) found else null, back = nav.foundOpened?.removePrefix(r.source.id)?.let { r.source.name + it } to back, pager = r.pager,
                        onAll = { nav.push(Screen.Listing(r.source.name, "“${finder.query}”", r.pager)) }) { store.searched(finder.query); nav.foundOpened = r.source.id + it.key; nav.push(Screen.DetailsOf(it)) }
                }
                if (finder.busy && results.isEmpty()) item(key = " busy") { Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(14.dp)) { repeat(if (wide) 7 else 3) { Bone(Modifier.size(cardW, cardW * 1.5f), 10.dp) } } }
                else if (finder.query.isNotEmpty() && results.isEmpty()) item(key = " none") {
                    Txt(if (finder.total == 0) tr("Add a source first, then search.") else if (finder.failed == finder.total) tr("{1} didn't answer. Try again in a moment.", if (here != null) here.name else tr("The sources")) else tr("Nothing found for “{1}”.", finder.query), type.body, Modifier.padding(horizontal = edge), 2)
                }
            } }
            if (lines.isNotEmpty() && !blank) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { close() } })
            if (lines.isNotEmpty()) HintPanel(
                lines, hint, where, { if (store.platform.isTv) first.requestFocus() }, Modifier.onFocusChanged { inCard = it.hasFocus }.padding(start = edge, end = edge, top = 10.dp).widthIn(max = 760.dp).fillMaxWidth(), if (blank) ({ store.clearSearches(); first.requestFocus(); Unit }) else null,
                onFill = { nav.query.setTextAndPlaceCursorAtEnd(it.text); first.requestFocus() }, onRemove = { store.forgetSearch(it.text) },
                onLong = { h ->
                    if (h.kind == HintKind.Known) { nav.query.setTextAndPlaceCursorAtEnd(h.text); first.requestFocus() }
                    else nav.sheet = Sheet(h.text, null, listOf(tr("Search for it") to { make(h.text) }, tr("Put it in the box") to { nav.query.setTextAndPlaceCursorAtEnd(h.text); first.requestFocus(); Unit }, tr("Remove it") to { store.forgetSearch(h.text) }, tr("Remove all searches") to { store.clearSearches() }))
                },
            ) { h -> if (h.title != null) { store.searched(h.text); nav.push(Screen.DetailsOf(h.title)) } else make(h.text, if (h.kind == HintKind.Known && foreign(typed)) typed.trim() else null) }
            }
        }
    }
    store.platform.BackHandler(lines.isNotEmpty() && typed.isNotBlank()) { quiet = true; open = false; first.requestFocus() }
}

@Composable
fun LibraryScreen(nav: Nav, under: Boolean = false) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 28.dp else 20.dp
    val mine = store.saved.collections
    val shown = nav.shelf?.let { id -> mine.firstOrNull { it.id == id } }
    // Everything saved anywhere, and My list by category ([Media]): it opens on the one in use, All beside it.
    val all = remember(store.saved.library, mine) { (store.saved.library + mine.flatMap { it.items }).distinctBy { it.key }.filter(store::opensHere) }
    val sorted = remember(store.saved.library, store.prefs.placed) {
        val by = store.saved.library.filter(store::opensHere).groupBy { store.prefs.mediaOfTitle(it, store.source(it.source)) }
        Media.entries.mapNotNull { m -> by[m]?.let { m to it } }
    }
    val media = store.prefs.mediaNow
    remember(media) { if (nav.libraryFor != media) { nav.libraryFor = media; if (nav.shelf == null || nav.shelf!!.startsWith("media:")) nav.shelf = if (sorted.any { it.first == media }) "media:" + media.name else null } }
    val kind = nav.shelf?.takeIf { it.startsWith("media:") }?.let { Media.of(it.removePrefix("media:")) }
    val list = shown?.items?.filter(store::opensHere) ?: kind?.let { k -> sorted.firstOrNull { it.first == k }?.second } ?: all
    // A tracker's lists: "tracker:<id>", then which kind and which shelf.
    val lists = store.trackers.lists
    val on = nav.shelf?.takeIf { it.startsWith("tracker:") }?.split(':')?.let { p -> Tracker.entries.firstOrNull { it.id == p.getOrNull(1) }?.takeIf { it in store.trackers.logins }?.let { t -> Triple(t, p.getOrNull(2), p.getOrNull(3)) } }
    val onAll = shown == null && on == null && (kind == null || sorted.none { it.first == kind })
    Column(if (under) Modifier.fillMaxSize() else Modifier.fillMaxSize().clearOfTop().padding(top = 28.dp)) {
        Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).focusGroup(), contentPadding = PaddingValues(start = edge, end = edge, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            item(key = " all") { Chip(tr("All"), onAll, if (onAll && list.isEmpty()) Modifier.focusRequester(nav.entry) else Modifier) { nav.shelf = null } }
            items(sorted, key = { "media:" + it.first.name }) { (k, _) -> Chip(k.label, on == null && kind == k, icon = k.icon) { nav.shelf = "media:" + k.name } }
            items(store.trackers.logins.keys.sortedBy { it.ordinal }, key = { "tracker:" + it.id }) { t -> Chip(t.label, on?.first == t) { if (on?.first == t) lists.pull(true) else { nav.shelf = "tracker:" + t.id; lists.pull() } } }
            items(mine, key = { it.id }) { c ->
                Chip(c.label, shown?.id == c.id, if (shown?.id == c.id && list.isEmpty()) Modifier.focusRequester(nav.entry) else Modifier, onLong = {
                    nav.sheet = Sheet(c.label, counted(c.items.size, "title"), listOf(tr("Rename") to { nav.naming = Naming(c.id) }, tr("Delete") to {
                        nav.sheet = Sheet(tr("Delete {1}?", c.label), tr("Only the collection goes. The titles stay in your other lists."), listOf(tr("Keep it") to {}, tr("Delete it") to { if (nav.shelf == c.id) nav.shelf = null; store.deleteCollection(c.id) }))
                    }))
                }) { nav.shelf = c.id }
            }
            item(key = " new") { Chip("+  " + tr("New collection"), false) { nav.naming = Naming() } }
        } }
        if (on != null) return@Column TrackerShelves(nav, on.first, on.second, on.third, edge)
        if (list.isEmpty()) Txt(if (shown != null) tr("Titles you save to {1} show up here.", shown.label) else tr("Titles you save show up here."), type.body, Modifier.padding(horizontal = edge), 3)
        else Margins(14.dp, 70.dp) { val barred = androidx.compose.foundation.lazy.grid.rememberLazyGridState(); LazyVerticalGrid(GridCells.Adaptive(cardWidth()), Modifier.scrollBar(barred), barred, contentPadding = PaddingValues(edge, 12.dp, edge, 110.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            items(list, key = { it.key }) { t -> PosterCard(t, cardWidth(), if (t === list[0]) Modifier.focusRequester(nav.entry) else Modifier) { nav.push(Screen.DetailsOf(t)) } }
        } }
    }
}

/** What [t] holds for this profile, by shelf, anime and manga apart; a title opens its page, or a search where Explore doesn't know it. */
@Composable
private fun TrackerShelves(nav: Nav, t: Tracker, kindWord: String?, shelfWord: String?, edge: androidx.compose.ui.unit.Dp) {
    val store = LocalStore.current; val type = LocalType.current
    val lists = store.trackers.lists
    val all = lists.all[t].orEmpty()
    val kinds = remember(all) { listOfNotNull("Anime".takeIf { all.any { !it.manga } }, "Manga".takeIf { all.any { it.manga } }) }
    val kind = kindWord?.takeIf { it in kinds } ?: kinds.firstOrNull()
    val ofKind = remember(all, kind) { all.filter { it.manga == (kind == "Manga") } }
    val shelves = remember(ofKind) { OnList.entries.filter { s -> ofKind.any { it.shelf == s } } }
    val shelf = shelves.firstOrNull { it.name == shelfWord } ?: shelves.firstOrNull()
    val shown = remember(ofKind, shelf) { ofKind.filter { it.shelf == shelf }.sortedByDescending { it.at } }
    fun go(k: String?, s: OnList?) { nav.shelf = "tracker:${t.id}:${k.orEmpty()}:${s?.name.orEmpty()}" }
    Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).focusGroup(), contentPadding = PaddingValues(start = edge, end = edge, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        // Trakt and Simkl hold films and series, which aren't anime here: one kind, no choice.
        if (t == Tracker.AniList || t == Tracker.Mal) if (kinds.size > 1) items(kinds, key = { "k$it" }) { k -> Chip(tr(k), k == kind) { go(k, null) } }
        items(shelves, key = { "s" + it.name }) { s -> Chip(s.label(kind == "Manga") + "  " + ofKind.count { it.shelf == s }, s == shelf) { go(kind, s) } }
    } }
    val busy = t in lists.busy
    // Pulled down, or its chip pressed again: asked now.
    val (pulls, pullMark) = rememberPull(busy) { lists.pull(true) }
    if (shown.isEmpty()) Txt(if (busy) tr("One moment") else if (t in lists.failed) tr("{1} can't be reached", t.label) else tr("Nothing is on your {1} lists yet.", t.label), type.body, Modifier.padding(horizontal = edge), 3)
    else Box { Margins(14.dp, 70.dp) { val barred = androidx.compose.foundation.lazy.grid.rememberLazyGridState(); LazyVerticalGrid(GridCells.Adaptive(cardWidth()), Modifier.then(pulls).scrollBar(barred), barred, contentPadding = PaddingValues(edge, 12.dp, edge, 110.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        items(shown, key = { it.title.key }) { x ->
            PosterCard(x.title, cardWidth(), if (x === shown[0]) Modifier.focusRequester(nav.entry) else Modifier, progress = if (x.total != null && x.seen != null && x.shelf != OnList.Completed) (x.seen.toFloat() / x.total).coerceIn(0f, 1f) else null,
                note = x.line, keep = x.title.explored) { nav.openListed(store, x.title) }
        }
    } }; pullMark() }
}

/**
 * What one stream of [t]'s can do besides playing here: its link or name copied, played or downloaded in another app.
 * A torrent is made a link first where it is played elsewhere; its magnet is what is copied and downloaded.
 */
fun heldStream(store: Store, scope: kotlinx.coroutines.CoroutineScope, t: Title, episode: Episode, l: Stream, subtitles: List<Subtitle>): Held {
    val p = store.platform
    fun copied(text: String, said: String) { store.notice = if (p.copy(text)) said else tr("This device can't copy") }
    return Held(l, listOfNotNull(
        tr("Copy the link") to { copied(l.url, tr("Link copied")) },
        tr("Copy the name") to { copied(l.name, tr("Name copied")) },
        if (p.androidHost && !l.drm) tr("Play in another app") to {
            scope.launch {
                val s = try { store.torrents.playable(l) } catch (e: CancellationException) { throw e } catch (e: Throwable) { store.notice = e.message ?: tr("Could not play it"); null }
                if (s != null && !p.playElsewhere(s, subtitles.distinctBy { it.url }, t.name, store.progress(t)?.takeIf { it.data == episode.data }?.positionMs ?: 0, null) { at, of -> if (at > 0 && of > 0) store.watched(t, episode, at, of) })
                    store.notice = tr("There is no other player here")
            }
        } else null,
        if (p.androidHost && !l.drm) tr("Download in another app") to { if (!p.downloadElsewhere(l, t.name)) store.notice = tr("There is no app here to download with") } else null,
    ))
}

/** A title from a tracker: its page where Explore knows it, else a search of the sources by its name. */
fun Nav.openListed(store: Store, t: Title) {
    if (t.explored) { push(Screen.DetailsOf(t)); return }
    stack.clear(); query.setTextAndPlaceCursorAtEnd(t.name); foundOpened = null; searchHere = false; tab = Tab.Search; store.find(t.name, null)
}

/**
 * Its streams, listed to pick one from before anything plays. They show as they are found (a source that looks in many
 * places takes up to a minute), and one may be picked meanwhile; closing the list stops the search.
 */
private fun chooseStream(store: Store, nav: Nav, scope: kotlinx.coroutines.CoroutineScope, t: Title, data: String, episode: Episode, details: Details?, film: Boolean, go: (Pair<Streams, Stream>) -> Unit) {
    val rows = mutableStateListOf<Pair<String, () -> Unit>>()
    val found = ArrayList<Stream>(); val subtitles = ArrayList<Subtitle>()
    var more = false
    val asking = mutableStateOf(true)
    val sheet = Sheet(tr("Which stream?"), tr("Asking for its streams"), rows, coming = { asking.value }, streams = true, held = { i -> found.getOrNull(i)?.let { heldStream(store, scope, t, episode, it, subtitles) } }, stream = { found.getOrNull(it) })
    fun add(l: Stream) {
        if (found.any { it.url == l.url }) return
        found += l
        rows += listOfNotNull(l.name, l.quality.takeIf { it > 0 && !l.name.contains("${it}p", true) }?.let { "${it}p" }).joinToString("  ·  ") to { go(Streams(found.toList(), subtitles.distinctBy { it.url }, more) to l) }
    }
    nav.sheet = sheet
    val job = scope.launch {
        // Why there are none, where it is ours to say (only torrents, which this device can't play now; an add-on that refused).
        var why: String? = null
        // A title from a Stremio catalog: the CloudStream plugins are asked beside its stream add-ons, each listed (by its
        // own tab) as it answers, as the player asks them.
        val plugins = if (store.prefs.elsewhere && store.source(t.source)?.addon != null) launch {
            try { store.elsewhere(t, details, episode, film) { _, g -> g.subtitles.forEach { subtitles += it }; g.links.forEach(::add) } } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
        } else null
        val got = try { store.linksAsFound(t, data) { l, s -> l?.let(::add); s?.let { subtitles += it } } } catch (e: CancellationException) { throw e } catch (e: Throwable) { why = (e as? EngineError)?.message; null }
        got?.let { g -> more = g.more; g.subtitles.forEach { subtitles += it }; g.links.forEach(::add) }
        plugins?.join()
        asking.value = false
        if (found.isEmpty() && nav.sheet === sheet) { nav.sheet = null; nav.closedSheet++; store.notice = why ?: store.onlyTorrents(data) ?: tr("Could not find streams") }
        // Torrents it gave that can't play here: said last, so that they aren't thought missing.
        else store.leftOutOf(data).takeIf { it > 0 }?.let { n -> rows += tr("Torrents not shown ({1})", n) to { store.notice = store.leftOutWhy() } }
    }
    // Closed, or one picked: what is still being looked for isn't wanted.
    scope.launch { snapshotFlow { nav.sheet === sheet }.first { !it }; job.cancel() }
}

/** The end of Keep watching: what waits in category [m] ([l], newest first), and the way there. */
@Composable
internal fun AwayCard(m: Media, l: List<Progress>, w: Dp, h: Dp, modifier: Modifier, onClick: () -> Unit) {
    val type = LocalType.current; val round = RoundedCornerShape(14.dp)
    Box(modifier.pressable(14.dp, onClick = onClick).size(w, h).clip(round)
        .background(Brush.linearGradient(listOf(m.color.copy(alpha = .30f), m.color.copy(alpha = .08f))))
        .border(1.5.dp, m.color.copy(alpha = .55f), round).padding(12.dp)) {
        Row(Modifier.align(Alignment.TopStart)) {
            l.filter { it.title.poster != null }.take(3).forEachIndexed { i, p -> Poster(p.title, 26.dp, 38.dp, Modifier.offset(x = (-8 * i).dp), radius = 5.dp) }
        }
        Column(Modifier.align(Alignment.BottomStart)) {
            Txt(tr("{1} more in {2}", l.size, m.label), type.label.copy(color = Ink.ivory), maxLines = 2)
            Txt(tr("Open {1}", m.label), type.small.copy(color = m.color), maxLines = 1)
        }
    }
}
