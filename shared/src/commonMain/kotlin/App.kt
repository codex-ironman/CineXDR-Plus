package com.cinexdr

import androidx.compose.ui.layout.positionInRoot

import androidx.compose.ui.layout.onGloballyPositioned

import androidx.compose.foundation.border
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.animation.togetherWith
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Velocity

import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged

/** Where a person stopped, to play at once. */
fun resume(p: Progress): Screen = if (p.title.type == NovelParts.KIND) Screen.Novel(p.title, listOf(Episode(p.episode, p.season, p.number, p.data, null, null, null)), 0, p.within, partial = true) else if (p.title.type == MangaParts.KIND) Screen.Read(p.title, listOf(Episode(p.episode, p.season, p.number, p.data, null, null, null)), 0, p.positionMs.toInt(), partial = true, startWithin = p.within) else Screen.Play(p.title, listOf(Episode(p.episode, p.season, p.number, p.data, null, null, null)), 0, if (p.title.type == "Live") 0 else p.positionMs, p.art, partial = true)

/** A few things to do with what was long pressed. */
@Immutable data class Sheet(val title: String, val note: String?, val actions: List<Pair<String, () -> Unit>>, /** One of several, and this is the one that is set. */ val chosen: Int = -1, /** Its [actions] still come (a list in state, added to): [note] shows while this says so. */ val coming: (() -> Boolean)? = null, /** Its [actions] are streams: grouped by their height, each name whole, sizes side by side. */ val streams: Boolean = false,
    /** What else the stream of each of [actions] can do, held or from its dots: shown in its place, the list kept beneath. */ val held: ((Int) -> Held?)? = null,
    /** A new version's notes: shown above [actions], which stay in sight beneath them. */ val notes: ReleaseNotes? = null,
    /** A field above [actions] that narrows them to those whose names have what is typed: its hint. */ val find: String? = null,
    /** The stream each of [actions] is, where they are streams: a long list of them is narrowed by what they are (see [StreamBar]). Null for a row that isn't one. */ val stream: ((Int) -> Stream?)? = null)
/** One stream's own actions: copied, played or downloaded in another app; its [stream] is shown whole in its details. */
@Immutable class Held(val stream: Stream, val actions: List<Pair<String, () -> Unit>>)

sealed interface Screen {
    /** One row in full. */
    class Listing(val name: String, val from: String, val pager: Pager, /** A person's name, as it is written. */ val named: Boolean = false) : Screen { var opened by mutableStateOf<String?>(null) }
    /** One of a title's cast: who they are, and what else they were in. */
    class PersonOf(val person: Person, val works: Pager, val about: suspend () -> About?) : Screen { var opened by mutableStateOf<String?>(null); var open by mutableStateOf(false) }
    /** Without a kind, Discover; with one, what is installed of that kind. */
    class Extensions(kind: Kind? = null) : Screen { var kind by mutableStateOf(kind ?: Kind.CloudStream); var tab by mutableStateOf(if (kind == null) Pane.Discover else Pane.Installed); var opened by mutableStateOf<String?>(null); val find = Finding()
        /** The tab a button on another took the person from (Add by address): Back goes there, not out of the page. */
        var came by mutableStateOf<Pane?>(null) }
    /** One extension Discover offers, in full. */
    class Offered(val key: String) : Screen
    class InList(val url: String) : Screen
    class InNuvio(val url: String) : Screen
    class InScraper(val url: String, val id: String) : Screen
    class Setting(val page: Part) : Screen
    class InCategory(val source: Source, val category: Category) : Screen {
        var filters by mutableStateOf(mapOf<String, String>())
        val query = androidx.compose.foundation.text.input.TextFieldState()
        var pager by mutableStateOf<Pager?>(null)
        var opened by mutableStateOf<String?>(null)
    }
    /** One title's downloads. */
    class Downloaded(val title: Title) : Screen { var opened by mutableStateOf<String?>(null) }
    data object PickSource : Screen
    /** Each source tried: home page, a title, its links. */
    data object CheckSources : Screen
    data object Profiles : Screen
    /** The profile in use, its own page. */
    data object Me : Screen
    /** An address to play, typed in. */
    data object PlayLink : Screen
    /** Settings, Stremio: the add-ons, behind the password. */
    data object StremioAddons : Screen
    /** Preserve loaded channel pages while a video is open. */
    class ChannelOf(val creator: YouTubeCreator, val fromVideo: String? = null) : Screen {
        var section by mutableStateOf(UploadSection.Videos)
        var page by mutableStateOf<ChannelUploadPage?>(null)
        var revision = -1
    }
    class YouTubeWatch(val video: YouTubeVideo) : Screen {
        // Include navigation and player construction. Returning from fullscreen is a separate start.
        var returnPosition: Long? = null
        var tappedAt: kotlin.time.TimeMark? = kotlin.time.TimeSource.Monotonic.markNow()
    }
    /** Every live channel. */
    /** iptv-org's free channels, by country. */
    /** Explore's own search: TMDB's titles, or AniList's for [anime]. */
    class ExploreFind(val what: Exploring, seek: Seek = Seek()) : Screen {
        val query = androidx.compose.foundation.text.input.TextFieldState()
        /** Its own filters, none to start with; [kind] "movie" or "tv", or both. */
        var seek by mutableStateOf(seek); var kind by mutableStateOf<String?>(null)
        /** What [pager] was asked with: the words and the filters. */
        var askedFor: Any? = null
        var pager by mutableStateOf<Pager?>(null); var asked by mutableStateOf(""); var failed by mutableStateOf<String?>(null); var busy by mutableStateOf(false); var opened by mutableStateOf<String?>(null)
    }
    class LiveCountries : Screen { val query = androidx.compose.foundation.text.input.TextFieldState() }
    class LiveChannels : Screen { var feed by mutableStateOf<String?>(null); var group by mutableStateOf<String?>(null); /** One of the person's own groups, by id. */ var own by mutableStateOf<String?>(null); val query = androidx.compose.foundation.text.input.TextFieldState() }
    class EditProfile(val id: String?) : Screen
    /** Keeps what it loaded and where the person was, for coming back from the player. */
    class DetailsOf(val title: Title) : Screen {
        var details by mutableStateOf<Details?>(null)
        var group by mutableStateOf<Pair<Int?, String?>?>(null)
        var page by mutableIntStateOf(-1)
        var newest by mutableStateOf(false)
        /** What its chapters or episodes are narrowed to: a number or a word in their names. */
        val find = androidx.compose.foundation.text.input.TextFieldState()
        var seeker: Seeker? = null
        var opened by mutableStateOf<String?>(null)
    }
    /** A manga extension's own settings, by its key; [source] is which of its sources. */
    class SourceSettings(val key: String) : Screen { var source by mutableStateOf<String?>(null) }
    /** A manga's chapter, read from [startPage] (where it was left: pages read, so one before it), [startWithin] down it. */
    class Read(val title: Title, chapters: List<Episode>, index: Int, val startPage: Int, /** The other chapters are still to be asked for. */ val partial: Boolean = false, val startWithin: Float = 0f) : Screen {
        var chapters by mutableStateOf(chapters)
        var index by mutableIntStateOf(index)
    }
    /** A novel's chapter, read from [startWithin] (0 to 1) down it. */
    class Novel(val title: Title, chapters: List<Episode>, index: Int, val startWithin: Float = 0f, /** The other chapters are still to be asked for. */ val partial: Boolean = false) : Screen {
        var chapters by mutableStateOf(chapters)
        var index by mutableIntStateOf(index)
    }
    /** An album, artist, playlist, genre or list of stations of Music's; what it loaded is kept for coming back. */
    class MusicOf(val item: MusicItem) : Screen { var page by mutableStateOf<MusicPage?>(null); var error by mutableStateOf<String?>(null); var all by mutableStateOf(false) }
    /** One of the person's own playlists, or Liked songs ([LIKED]). */
    class OwnMusic(val id: String) : Screen
    class Play(val title: Title, episodes: List<Episode>, index: Int, val startMs: Long, val art: String? = null, /** The other episodes are still to be asked for. */ val partial: Boolean = false, /** Picked from its streams before it opened: they, and the one that plays first. */ val chosen: Pair<Streams, Stream>? = null) : Screen {
        var episodes by mutableStateOf(episodes)
        var index by mutableIntStateOf(index)
        /** What it opened on, which starts at [startMs]. */
        val opening = episodes[index].data
        /** Skip times being marked to send: kept while the panel is closed to play on to where it ends. */
        var marked by mutableStateOf<Marked?>(null)
    }
}

/** Titles for the banner: what a source calls trending, or its first row. */
fun featured(rows: List<Row>): List<Title> {
    val words = listOf("trending", "hot", "popular", "recommend", "热", "熱", "推荐", "推薦")
    val row = rows.firstOrNull { r -> words.any { r.name.contains(it, true) } && r.items.count { it.poster != null } >= 3 } ?: rows.firstOrNull()
    return row?.items.orEmpty().filter { it.poster != null }.take(7)
}

enum class Tab(val word: String) { Home("Home"), Explore("Explore"), Music("Music"), YouTube("YouTube"), Search("Search"), Library("Library"), Downloads("Downloads"), Settings("Settings"); val label get() = tr(word)
    /** Those a person may leave out of the navigation bar; Home, Library and Settings stay, and on a phone or tablet Search too. Elsewhere Search is still on Home's button.
     *  Music is a category now ([Media]), on Home's button: its tab is left for settings from before. */
    fun optional(mobile: Boolean) = this == Explore || this == Search && !mobile }
/** A phone or tablet: not a television, not a computer. */
val Platform.mobile get() = !isTv && !hasWindow
/** The tabs the navigation bar shows. */
fun Prefs.tabs(mobile: Boolean) = Tab.entries.filter { it != Tab.Downloads && !(it.optional(mobile) && it in hiddenTabs) }

class Nav {
    var tab by mutableStateOf(Tab.Home)
    /** The categories, open over the page to choose from ([MediaSwitcher]). */
    var mediaOpen by mutableStateOf(false)
    /** Where Home's button lies in the rail (its top, in the window), for the categories to open beside it. */
    var mediaAt by mutableStateOf<Float?>(null)
    /** Home's button: Home, or where it is already, the categories; held, the categories from anywhere. */
    fun homeButton(held: Boolean = false) { if (held || tab == Tab.Home && stack.isEmpty()) mediaOpen = !mediaOpen else { mediaOpen = false; tab = Tab.Home } }
    /** Home in category [m], from its top, with [t]'s source picked where it shows there: what waits elsewhere, gone to. */
    fun goTo(store: Store, m: Media, t: Title?) {
        mediaOpen = false; stack.clear(); tab = Tab.Home
        if (m != store.prefs.mediaNow) { banner = 0; lead = null; stage = true; homeTop++ }
        opened = null; store.goTo(m, t)
    }
    /** A poster held, lifted over the page. */
    val lifter = Lifter()
    /** What the person is on at home: lights the room. */
    var lead by mutableStateOf<Title?>(null)
    /** The banner's art shows, rather than only the light of the card in focus. */
    var stage by mutableStateOf(true)
    var art by mutableStateOf<String?>(null)
    var banner by mutableIntStateOf(0)
    /** Counts the times Home should start from its top again. */
    var homeTop by mutableIntStateOf(0)
    /** A subtitle picked while watching, until the app closes: empty is off, null is as set. */
    var subtitle by mutableStateOf<String?>(null)
    var sheet by mutableStateOf<Sheet?>(null)
    /** What the picture at the top offers: the profile's page, or another profile. */
    var profileMenu by mutableStateOf<Unit?>(null)
    /** A page to open elsewhere: its name and address. */
    var link by mutableStateOf<Pair<String, String>?>(null)
    /** The same, where it can also be opened here. */
    var tip by mutableStateOf<Pair<String, String>?>(null)
    /** The developer and where they are found. */
    var developer by mutableStateOf(false)
    /** The watch party's panel, and what it would start. */
    var party by mutableStateOf<PartyView?>(null)
    var partyPlay by mutableStateOf<(() -> Unit)?>(null)
    /** The collection Library shows; null is My list. */
    var shelf by mutableStateOf<String?>(null)
    /** The category the Library last opened on: another one, and it opens on that one's titles. */
    var libraryFor: Media? = null
    /** The Library's downloads rather than My list: kept while a video plays, so back is where it was. */
    var downloadsPart by mutableStateOf(false)
    /** Downloads, in the Library. */
    fun showDownloads() { tab = Tab.Library; downloadsPart = true }
    /** A title being saved somewhere, and a collection being named. */
    var saveTo by mutableStateOf<Title?>(null)
    /** A channel being put in the person's groups, or taken out. */
    var groupFor by mutableStateOf<Channel?>(null)
    var naming by mutableStateOf<Naming?>(null)
    val flight = Flight()
    /** What Explore is narrowed to. */
    var seek by mutableStateOf(Seek())
    /** Titles whose picture is taller than wide. */
    val tall = HashSet<String>()
    /** Counts closed sheets: the card it was opened from takes the focus back. */
    var closedSheet by mutableIntStateOf(0)
    /** The colours of a profile that is looked at, before it is chosen. */
    var peek by mutableStateOf<Pair<Room, Accent>?>(null)
    /** When OK was last seen going down or held; null once it is let go. */
    var okAt: kotlin.time.TimeMark? = null
    /** Where a remote lands when it comes into the page from the rail. */
    /** The settings line last opened. */
    var setting by mutableStateOf<String?>(null)
    val settings = androidx.compose.foundation.lazy.LazyListState()
    val entry = FocusRequester()
    val query = androidx.compose.foundation.text.input.TextFieldState()
    /** Search in the source in use, rather than in all of them. */
    var searchHere by mutableStateOf(false)
    /** Search in every source, rather than the category's. */
    var searchAll by mutableStateOf(false)
    /** The result last opened (source and title). */
    var foundOpened by mutableStateOf<String?>(null)
    /** The card last opened (row and title), which takes the focus on coming back. */
    var opened by mutableStateOf<String?>(null)
    val stack = mutableStateListOf<Screen>()
    var subscriptionsRevision by mutableIntStateOf(0)
    var mini by mutableStateOf<Screen.YouTubeWatch?>(null)
    fun minimizeWatch() {
        val watch = stack.lastOrNull() as? Screen.YouTubeWatch ?: return
        pop()
        mini = watch
    }
    fun push(s: Screen) {
        if (s is Screen.YouTubeWatch || s is Screen.Play) mini = null
        stack.add(s)
    }
    fun pop() { stack.removeLastOrNull() }
    /**
     * [s] goes, where it is the top: a page whose list or extension is gone leaves, once. One still drawn as it fades out
     * (popped already by what removed it) takes nothing else with it.
     */
    fun leave(s: Screen) { if (stack.lastOrNull() === s) stack.removeLast() }
}

/** The app's Nav, for tests and pictures of it. */
internal var shownNav: Nav? = null

@Composable
fun App(store: Store) {
    // Another profile starts afresh.
    val nav = remember(store.saved.profile) { Nav() }
    SideEffect { shownNav = nav; NavHolder.nav = nav }
    if (store.ready) remember(nav) { nav.tab = store.prefs.start.takeIf { it in store.prefs.tabs(store.platform.mobile) } ?: Tab.Home; if (store.prefs.start == Tab.Music) store.useMedia(Media.Music) }
    if (store.ready) LaunchedEffect(store.language) { Lang.use(store.language) }
    Labels.on = store.prefs.sayLabels
    // While it is on the screen; once more as it leaves.
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(store.ready, life) {
        if (store.ready) life.currentStateFlow.collectLatest { st -> if (st.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) while (true) { store.sync.turn(); store.trackers.send(); store.trackers.lists.pull(); delay(10_000) } else if (store.sync.on) store.scope.launch { store.sync.run() } }
    }
    // The player is dark: its words lie on the video.
    val dark = androidx.compose.foundation.isSystemInDarkTheme(); val night = nav.stack.lastOrNull() is Screen.Play
    val look = nav.peek?.let { (r, a) -> store.prefs.copy(room = r, accent = a) } ?: store.prefs
    remember(look.room, look.accent, look.design, dark, night, store.prefs.hideStatusBar) { Ink.use(look, dark, night); store.platform.bars(Ink.light, store.prefs.hideStatusBar) }
    CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(store.platform.hasWindow), LocalLifter provides nav.lifter) {
        // One opaque layer per screen: each paints its own ground, and nothing is painted beneath it.
        BoxWithConstraints((if (store.ready) Modifier.fillMaxSize() else Modifier.fillMaxSize().ground()).onPreviewKeyEvent { k ->
            if (k.isOk) nav.okAt = if (k.type == KeyEventType.KeyDown) kotlin.time.TimeSource.Monotonic.markNow() else null
            // Cmd+R or Ctrl+R: Home or Explore asked for again.
            if (k.type == KeyEventType.KeyDown && k.key == Key.R && (k.isMetaPressed || k.isCtrlPressed) && nav.stack.isEmpty() && store.entered) {
                when (nav.tab) { Tab.Home -> { store.showHome(); true }; Tab.Explore -> { store.prefs.mediaNow.takeIf { it != Media.Films }?.exploring?.let { k -> store.explore.load(k, nav.seek.copy(language = if (k != Exploring.Films) null else store.prefs.exploreLanguage), again = true) }; true }; else -> false }
            } else false
        }) {
            val moves = androidx.compose.ui.platform.LocalFocusManager.current
            DisposableEffect(moves) { store.platform.onArrow = { d -> if (!moves.moveFocus(d)) Unit }; onDispose { store.platform.onArrow = null } }
            val wide = store.platform.isTv || maxWidth >= 720.dp
            val across = if (Lang.rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr
            CompositionLocalProvider(LocalWide provides wide, androidx.compose.ui.platform.LocalLayoutDirection provides across) {
                val watch = nav.stack.lastOrNull() as? Screen.YouTubeWatch
                val top = nav.stack.getOrNull(nav.stack.lastIndex - if (watch == null) 0 else 1)
                // A remote's Back is pressed often, and once too many: not out of the app by accident.
                store.platform.BackHandler(store.platform.isTv && store.entered && top == null && nav.tab == Tab.Home) { nav.sheet = Sheet(tr("Leave CineXDR+?"), null, listOf(tr("Stay") to {}, tr("Leave") to { store.platform.leave() })) }
                store.platform.BackHandler(store.entered && nav.mediaOpen) { nav.mediaOpen = false }
                store.platform.BackHandler(store.entered && (nav.stack.isNotEmpty() || nav.tab != Tab.Home)) { if (nav.stack.isNotEmpty()) nav.pop() else nav.tab = Tab.Home }
                val kept = key(nav) { rememberSaveableStateHolder() }
                // Soft behind a poster that is held.
                Box(Modifier.fillMaxSize().underLift(nav.lifter, store.motion == Motion.Full)) {
                // Who's watching, then the app: one fades into the other, the app growing in a little, with the ground beneath both.
                if (store.ready && store.portal.state != Portal.State.In) PortalLogin(store.portal)
                else if (store.ready) Entering(store.entered, store.motion == Motion.Full) { entered -> if (!entered) ProfilesScreen(nav, gate = true) else key(nav) {
                // A page opened fades in growing a little, and one left fades back to what was under it; not on a television, with light graphics, or to or from a video.
                val deep = nav.stack.size - if (watch == null) 0 else 1
                val swap = store.motion == Motion.Full
                val page = @Composable { top: Screen?, d: Int -> when (top) {
                    // Time goes to the right, whatever is read.
                    is Screen.Play -> CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) { PlayerScreen(top, nav) }
                    is Screen.Read -> ReaderScreen(top, nav)
                    is Screen.Novel -> NovelReaderScreen(top, nav)
                    is Screen.MusicOf -> kept.SaveableStateProvider("music:$d:${top.item.key}") { MusicPageScreen(top, nav) }
                    is Screen.OwnMusic -> kept.SaveableStateProvider("own music:$d:${top.id}") { OwnMusicScreen(top, nav) }
                    is Screen.SourceSettings -> kept.SaveableStateProvider("source settings:" + top.key) { SourceSettingsScreen(top, nav) }
                    is Screen.DetailsOf -> kept.SaveableStateProvider("title:$d:${top.title.key}") { if (top.title.explored) ExploredScreen(top, nav) else DetailsScreen(top, nav) }
                    is Screen.Extensions -> kept.SaveableStateProvider("extensions") { ExtensionsScreen(top, nav) }
                    is Screen.InList -> kept.SaveableStateProvider("list:" + top.url) { ListScreen(top, nav) }
                    is Screen.Offered -> kept.SaveableStateProvider("offered:" + top.key) { OfferScreen(top, nav) }
                    is Screen.InNuvio -> kept.SaveableStateProvider("nuvio:" + top.url) { NuvioScreen(top, nav) }
                    is Screen.InScraper -> kept.SaveableStateProvider("scraper:" + top.url + "|" + top.id) { ScraperScreen(top, nav) }
                    is Screen.Setting -> kept.SaveableStateProvider("setting:" + top.page) { SettingPage(top.page, nav) }
                    is Screen.Downloaded -> kept.SaveableStateProvider("downloaded:" + top.title.key) { DownloadedScreen(top, nav) }
                    Screen.PickSource -> SourcePicker(nav)
                    Screen.CheckSources -> SourceCheckScreen(nav)
                    is Screen.Listing -> kept.SaveableStateProvider("list:$d:${top.name}") { ListingScreen(top, nav) }
                    is Screen.PersonOf -> kept.SaveableStateProvider("person:$d:${top.person.actor}") { PersonScreen(top, nav) }
                    is Screen.InCategory -> kept.SaveableStateProvider("category:$d:${top.category.id}") { CategoryScreen(top, nav) }
                    Screen.Profiles -> ProfilesScreen(nav)
                    Screen.Me -> ProfilePage(nav)
                    Screen.PlayLink -> PlayLinkPage(nav)
                    Screen.StremioAddons -> StremioAddonsScreen(nav)
                    is Screen.ChannelOf -> kept.SaveableStateProvider("channel:$d:${top.creator.id ?: top.fromVideo}") { YouTubeChannelScreen(top, nav) }
                    is Screen.YouTubeWatch -> Unit // drawn above the browsing page
                    is Screen.LiveChannels -> kept.SaveableStateProvider("live") { LiveScreen(top, nav) }
                    is Screen.ExploreFind -> kept.SaveableStateProvider("explore find:${top.what}") { ExploreFindScreen(top, nav) }
                    is Screen.LiveCountries -> kept.SaveableStateProvider("live countries") { LiveCountriesScreen(top, nav) }
                    is Screen.EditProfile -> EditProfile(top.id, nav)
                    null -> Tabs(nav, wide, kept)
                } }
                if (!swap) page(top, deep)
                else {
                    var was by remember { mutableIntStateOf(deep) }
                    val deeper = deep >= was
                    SideEffect { was = deep }
                    // Known by how deep it is and what it is, so a page that changes in itself isn't taken for another.
                    // The ground beneath both while one fades into the other: nothing of the window's own shows through (a white flash on a Mac).
                    androidx.compose.animation.AnimatedContent(top to deep, Modifier.fillMaxSize().ground(), transitionSpec = {
                        if (initialState.first is Screen.Play || targetState.first is Screen.Play) androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                        else {
                            val grow = androidx.compose.animation.core.tween<Float>(260, easing = androidx.compose.animation.core.FastOutSlowInEasing)
                            (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220, 40)) + androidx.compose.animation.scaleIn(grow, if (deeper) .94f else 1.04f)) togetherWith
                                (androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160)) + androidx.compose.animation.scaleOut(grow, if (deeper) 1.03f else .96f))
                        }.apply { targetContentZIndex = if (deeper) 1f else 0f }
                    }, contentKey = { (t, d) -> "$d:" + (t?.let { it::class.simpleName } ?: "tabs") }) { Arrives(on = { deeper }) { page(it.first, it.second) } }
                }
                // What scrolls under the time and battery goes dark there, on the pages with nothing of their own at the top.
                if (!store.prefs.hideStatusBar && (if (top == null) nav.tab == Tab.Settings || nav.tab == Tab.Search || nav.tab == Tab.Music || nav.tab == Tab.YouTube || nav.tab == Tab.Home && store.prefs.mediaNow.ownPage
                        else top is Screen.Setting || top is Screen.Extensions || top is Screen.StremioAddons || top is Screen.InList || top is Screen.SourceSettings || top is Screen.PlayLink)) BarShade()
                // Keep one player and one surface while the watch page shrinks over the feed.
                (watch ?: nav.mini)?.let { video ->
                    key(video) {
                        CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
                            YouTubeWatchScreen(video, nav)
                        }
                    }
                }
                } }
                }
            }
            CompositionLocalProvider(LocalWide provides wide, androidx.compose.ui.platform.LocalLayoutDirection provides across) {
            // A link to a list, from a page or a message: asked about first, as a list is code.
            store.offered?.takeIf { store.entered }?.let { link -> LaunchedEffect(link) {
                nav.sheet = Sheet(link.question, link.address, listOf(tr("Not now") to { store.offered = null }, link.yes to {
                    store.accept(link)
                    if (link.gives == Gives.Party) { nav.partyPlay = null; nav.party = PartyView.Room }
                    else if (link.gives == Gives.Sync || link.gives == Gives.Pair) { if ((nav.stack.lastOrNull() as? Screen.Setting)?.page != Part.Sync) nav.push(Screen.Setting(Part.Sync)) } else {
                    val kind = when (link.gives) { Gives.List, Gives.Party, Gives.Sync, Gives.Pair -> Kind.CloudStream; Gives.Addon -> Kind.Stremio; Gives.Nuvio -> Kind.Nuvio; Gives.Music -> Kind.Music }
                    if (nav.stack.lastOrNull() !is Screen.Extensions) nav.push(Screen.Extensions(kind)) else (nav.stack.last() as Screen.Extensions).let { it.kind = kind; it.tab = Pane.Installed }
                    }
                }))
            } }
            // A video another app handed over: played at once, over whatever was playing.
            store.opening?.takeIf { store.entered }?.let { play -> LaunchedEffect(play) {
                store.opening = null
                if (nav.stack.lastOrNull() is Screen.Play) { nav.pop(); delay(300) }
                nav.push(play)
            } }
            LaunchedEffect(store.entered, life) {
                if (!store.entered) return@LaunchedEffect
                if (store.platform.androidHost) {
                    life.currentStateFlow.map { it == androidx.lifecycle.Lifecycle.State.RESUMED }
                        .distinctUntilChanged().collectLatest { active -> if (active) store.selfUpdate.foreground() }
                } else store.selfUpdate.quietly { r -> nav.sheet = updateSheet(store, r) }
            }
            val top = nav.stack.lastOrNull()
            val video = top is Screen.Play || top is Screen.YouTubeWatch
            // An extension's word about support, as it draws it: not over a video, nor over a question.
            val quiet = store.entered && !store.card && store.platform.own?.shown == null && !video && nav.sheet == null && nav.party == null && nav.link == null && nav.tip == null && !nav.developer
            if (quiet && store.platform.androidHost && store.portal.state == Portal.State.In &&
                top == null && nav.tab == Tab.Home && nav.mini == null && !nav.mediaOpen && !store.music.player.open) {
                store.selfUpdate.found?.let { release ->
                    val musicVisible = store.music.player.now != null && (store.music.player.playing || store.prefs.mediaNow == Media.Music)
                    UpdateCapsule(store.selfUpdate, release, Modifier.align(Alignment.BottomCenter)
                        .navigationBarsPadding().padding(bottom = (if (wide) 16.dp else 78.dp) + if (musicVisible) 78.dp else 0.dp))
                }
            }
            val due = if (quiet) store.noteDue else null
            LaunchedEffect(due) { if (due != null) { delay(1200); store.showNote(due) } }
            store.platform.own?.let { own -> Slides(own.shown) { sh, slide -> OwnScreen(own, sh, slide) } }
            // A site's check that wants a person, drawn here.
            store.platform.inside?.let { InsidePanel(it) }
            // CS Asian's card waits while a video plays: it shows when the player is left.
            if (store.card && !video) SupportCard { store.card = false; nav.closedSheet++ }
            // Music: the small player while it plays, over every page but a video or a reader; paused, on Music's own pages
            // only, so it doesn't lie over the rest; Now Playing over all.
            val quietPage = video || top is Screen.Read || top is Screen.Novel || top is Screen.PickSource || top is Screen.Profiles || top is Screen.EditProfile
            val musicPage = top == null && (nav.tab == Tab.Music || nav.tab == Tab.Home && store.prefs.mediaNow == Media.Music) || top is Screen.MusicOf || top is Screen.OwnMusic
            if (store.entered && store.music.player.now != null && !quietPage && !store.music.player.open && (store.music.player.playing || musicPage)) {
                val tabs = top == null
                val wideTabs = tabs && wide
                MiniPlayer(Modifier.align(Alignment.BottomCenter).then(if (tabs && !wide) Modifier.navigationBarsPadding().padding(bottom = 62.dp) else Modifier.navigationBarsPadding().padding(bottom = 12.dp))
                    .padding(start = if (wideTabs) 88.dp else 10.dp, end = 10.dp))
            }
            if (store.entered && store.music.player.open && !video) NowPlayingScreen()
            // A film or episode starting pauses the music, until it is played again; a manga or a novel being read doesn't.
            LaunchedEffect(video) { if (video && store.music.player.playing) { store.music.player.pause(); store.music.player.open = false } }
            LiftLayer(nav.lifter, nav)
            Slides(nav.saveTo) { t, slide -> key(t) { SaveToPanel(t, nav, slide) } }
            Slides(nav.groupFor) { c, slide -> key(c) { GroupPanel(c, nav, slide) } }
            Slides(nav.naming) { n, slide -> key(n) { NamePanel(n, nav, slide) } }
            Slides(nav.profileMenu) { _, slide -> ProfileMenu(nav, slide) }
            if (nav.developer) DeveloperPanel(nav)
            // A party plays here what the room does.
            val scope = rememberCoroutineScope()
            DisposableEffect(nav) {
                store.party.opener = { m -> scope.launch {
                    store.party.looking(m)
                    val found = try { store.findForParty(m) } finally { if (store.party.finding == m.key) store.party.looking(null) }
                    // Moved on, or left, meanwhile.
                    if (store.party.room?.media?.key != m.key) return@launch
                    if (found == null) { store.party.notFound(m); store.notice = tr("{1} isn't on your sources. Add {2} to watch along", m.label, m.source); return@launch }
                    if (nav.stack.lastOrNull() is Screen.Play) { nav.pop(); delay(500) }
                    store.party.openedFor(m, token(found.episodes[found.index].data))
                    nav.party = null; nav.sheet = null; nav.push(found)
                } }
                onDispose { store.party.opener = null }
            }
            LaunchedEffect(store.entered) {
                if (!store.entered || store.party.active) return@LaunchedEffect
                val m = store.party.recall() ?: return@LaunchedEffect
                if (PartyClient.exists(store.platform, m.code) == false) { store.party.forget(); return@LaunchedEffect }
                if (!store.party.active) nav.sheet = Sheet(tr("Back to the watch party?"), tr("You were in {1}.", prettyParty(m.code)), listOf(tr("Rejoin") to { store.party.enter(m.code, store.profile.name, store.profile.avatar, m.hostKey, m.secret) }, tr("Leave it") to { store.party.forget() }))
            }
            if (store.entered && nav.stack.lastOrNull() !is Screen.Play && nav.party == null) lobby(store.party)?.let { words -> // Not a place for a remote to go: the rail has the way in.
                Row((if (wide) Modifier.align(Alignment.TopEnd).clearOfTop().padding(top = 20.dp, start = 20.dp, end = 24.dp) else Modifier.align(Alignment.BottomCenter).padding(start = 20.dp, end = 20.dp, bottom = 96.dp)).widthIn(max = 420.dp).pointerInput(Unit) { detectTapGestures { nav.partyPlay = null; nav.party = PartyView.Room } }.background(Color(0xF2101319), RoundedCornerShape(24.dp)).padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Icon(Icons.people, 18.dp, Color(0xFFC7F24A)); Txt(words, LocalType.current.label.copy(color = Color(0xFFF5F1E8)), maxLines = 2) } }
            Slides(nav.party) { v, slide -> PartyDrawer(nav, v, slide) }
            // Over the party's panel too: a question asked from it (Kick …?) is answered there, not hidden under it.
            Slides(nav.sheet) { s, slide -> key(s) { SheetPanel(s, nav, slide) } }
            nav.tip?.let { (name, url) -> LinkPanel(name, url, { store.platform.openPage(url) }) { nav.tip = null; nav.closedSheet++ } }
            nav.link?.let { (name, url) -> LinkPanel(name, url) { nav.link = null; nav.closedSheet++ } }
            if (!video) Elsewhere(store, nav, Modifier.align(Alignment.BottomCenter))
            Notice(store, Modifier.align(Alignment.BottomCenter))
            if (store.party.active) PartyToasts()
            }
        }
    }
}

@Composable
private fun UpdateCapsule(updates: Updates, release: Release, modifier: Modifier) {
    val part = updates.part
    val label = if (part < 0f) tr("Update") + "  ·  v" + release.version
        else tr("Downloading") + "  " + (part * 100).toInt() + "%"
    Box(modifier.heightIn(min = 48.dp).pressable(24.dp) {
        if (part < 0f) updates.install(release)
    }, contentAlignment = Alignment.Center) {
        Row(Modifier.background(Ink.pandan, RoundedCornerShape(20.dp)).padding(horizontal = 14.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.download, 15.dp, Ink.on)
            Txt(label, LocalType.current.label.copy(color = Ink.on, fontSize = 12.sp))
        }
    }
}

/** The page's own ground behind the system's signs, gone softly beneath them. */
@Composable
internal fun BarShade(h: androidx.compose.ui.unit.Dp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()) {
    if (h <= 0.dp) return
    // Drawn to its own height, not measured to it: the box it stands in makes whatever is in it as tall as the page.
    Box(Modifier.fillMaxSize().drawBehind {
        val a = if (Ink.glass) .82f else .97f; val bar = h.toPx(); val end = (h + 10.dp).toPx()
        drawRect(Brush.verticalGradient(0f to Ink.base.copy(alpha = a), bar / end to Ink.base.copy(alpha = a), 1f to Ink.base.copy(alpha = 0f), startY = 0f, endY = end), size = androidx.compose.ui.geometry.Size(size.width, end))
    })
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun Tabs(nav: Nav, wide: Boolean, kept: SaveableStateHolder) {
    val store = LocalStore.current
    val light = rememberAmbient {
        val t = if (nav.tab == Tab.Home || nav.tab == Tab.Explore) nav.lead else null
        val art = if (nav.stage) nav.art else t?.poster
        if (t != null && art != null) Light(t, art, wide && nav.stage) else null
    }
    val rail = remember { Tab.entries.associateWith { FocusRequester() } }
    // The picture lies over the same column, so the way between them is spelled out.
    val me = remember { FocusRequester() }
    // Downloads live in the Library: a tab of their own no more.
    LaunchedEffect(nav.tab) { if (nav.tab == Tab.Downloads) nav.showDownloads() }
    // Music has nothing in Explore (its own page browses): no Explore there, and none left open.
    val music = store.prefs.mediaNow.ownPage
    val shownTabs = store.prefs.tabs(store.platform.mobile).filter { !(music && it == Tab.Explore) }
    LaunchedEffect(music, nav.tab) { if (music && nav.tab == Tab.Explore) nav.tab = Tab.Home }
    // A tab opened comes in as a wave; not the one there was, come back to from a page.
    val page = @Composable { tab: Tab -> Arrives(tab, { p -> p == null || p.on || !p.fresh }) { kept.SaveableStateProvider(tab.name) {
        when (tab) {
            Tab.Home -> when (store.prefs.mediaNow) { Media.Music -> MusicScreen(nav); Media.YouTube -> YouTubeScreen(nav); else -> HomeScreen(nav) }
            Tab.Explore -> ExploreScreen(nav)
            Tab.Music -> MusicScreen(nav)
            Tab.YouTube -> YouTubeScreen(nav)
            Tab.Search -> SearchScreen(nav)
            Tab.Library, Tab.Downloads -> LibraryAndDownloads(nav, kept)
            Tab.Settings -> SettingsScreen(nav)
        }
    } } }
    val content = @Composable { page(nav.tab) }
    val root = if (nav.tab == Tab.Home && !store.prefs.mediaNow.ownPage || nav.tab == Tab.Explore) Modifier.fillMaxSize().ambient(light) else Modifier.fillMaxSize().ground()
    Box { if (wide) Row(root) {
        // Clear of the side a phone on its side has its camera and rounded corner on: there, the dock was half under them, and hard to press.
        BoxWithConstraints(Modifier.fillMaxHeight().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))) {
        val low = maxHeight < 460.dp
        // Coming back to the rail lands on the tab that is open.
        // Below the profile's picture, however low the window: a phone on its side has room for little else.
        Column(Modifier.fillMaxHeight().width(76.dp).clearOfTop().padding(top = if (low) 54.dp else 76.dp, bottom = if (low) 4.dp else 0.dp).focusProperties { onEnter = { rail.getValue(nav.tab).requestFocus() } }.focusGroup(), Arrangement.spacedBy(if (low) 2.dp else 12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            RailDock(shownTabs, nav, low, { t -> Modifier.then(if (t == Tab.Home) Modifier.onGloballyPositioned { nav.mediaAt = it.positionInRoot().y } else Modifier).focusRequester(rail.getValue(t)).focusProperties { if (t == Tab.entries[0]) up = me } }) { t -> if (t == Tab.Home) nav.homeButton() else { if (t == Tab.Search && nav.tab != t) nav.searchHere = false; nav.mediaOpen = false; nav.tab = t } }
            // While one is on, the way to it.
            if (store.party.active) Box(Modifier.pressable(24.dp) { nav.partyPlay = null; nav.party = PartyView.Room }.size(48.dp), Alignment.Center) { Icon(Icons.people, 22.dp, Ink.pandan) }
        }
        Box(Modifier.align(Alignment.TopCenter).clearOfTop().padding(top = if (low) 8.dp else 20.dp).focusProperties { canFocus = nav.tab != Tab.Settings }.focusRequester(me).focusProperties { down = rail.getValue(Tab.entries[0]) }.pressable(8.dp) { if (nav.tab != Tab.Settings) nav.openProfile(store) }.avatarSpot(nav.flight, false)) { Avatar(store.profile, 40.dp) }
        }
        Box(Modifier.weight(1f).fillMaxHeight().focusRestorer(nav.entry).focusGroup()) { content() }
    } else {
        val dock = store.prefs.dock
        // Adaptive: small while the page goes down, whole again as it comes back or another tab opens.
        var small by remember { mutableStateOf(false) }
        LaunchedEffect(nav.tab, dock) { small = false }
        val follows = remember(dock) { object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (dock == Dock.Adaptive && kotlin.math.abs(consumed.y) > 1f) small = consumed.y < 0
                return Offset.Zero
            }
        } }
        // Hiding: the tabs slide down out of the way as the page moves, either way, and rise again once it has stopped.
        val hides = dock != Dock.Adaptive && store.prefs.dockHides
        val density = androidx.compose.ui.platform.LocalDensity.current
        val away = with(density) { 130.dp.toPx() } + androidx.compose.foundation.layout.WindowInsets.navigationBars.getBottom(density)
        var off by remember { mutableFloatStateOf(0f) }
        val settle = rememberCoroutineScope(); var going by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
        var bound by remember { mutableFloatStateOf(0f) }
        var back by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
        fun to(target: Float) {
            if (going?.isActive == true && bound == target) return
            bound = target; going?.cancel(); going = settle.launch { androidx.compose.animation.core.animate(off, target, animationSpec = androidx.compose.animation.core.spring(dampingRatio = 1f, stiffness = 500f)) { v, _ -> off = v } }
        }
        // Each move of the page keeps them away; a moment without one, a finger resting or a fling run out, brings them back.
        // A fling keeps them away until it ends, however slow or uneven its steps: a fast one, timed by its steps alone, let them up and down again on the way.
        var flinging by remember { mutableStateOf(false) }
        // An iPhone's fling slows for seconds, a pixel at a time, at the end: once it is slower than a slow drag it counts as stopped,
        // and what is left of it moves the page without keeping the tabs away (each step timed, so that uneven steps of a fast one don't).
        var tail by remember { mutableStateOf(false) }
        var stepAt by remember { mutableStateOf<kotlin.time.TimeSource.Monotonic.ValueTimeMark?>(null) }
        fun later(wait: Long) { back?.cancel(); back = settle.launch { kotlinx.coroutines.delay(wait); flinging = false; to(0f) } }
        fun moved() { to(away); later(if (flinging) 1500 else 450) }
        LaunchedEffect(nav.tab, dock, hides) { going?.cancel(); back?.cancel(); flinging = false; tail = false; off = 0f }
        val hiding = remember(hides, away) { object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                // A finger on the page again: what it does counts, not the fling it stopped.
                if (source == NestedScrollSource.UserInput) { flinging = false; tail = false }
                return Offset.Zero
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (!hides || tail) return Offset.Zero
                val step = kotlin.math.abs(consumed.y)
                val now = kotlin.time.TimeSource.Monotonic.markNow()
                val ms = stepAt?.let { (now - it).inWholeMicroseconds / 1000f } ?: 0f
                stepAt = now
                if (flinging && ms in 4f..100f && step / ms / density.density < .25f) { flinging = false; tail = true; later(350); return Offset.Zero }
                if (step > (if (flinging) 0f else .5f)) moved()
                return Offset.Zero
            }
            override suspend fun onPreFling(available: Velocity): Velocity {
                tail = false; stepAt = null
                if (hides && available.y != 0f && bound == away) { flinging = true; later(1500) }
                return Velocity.Zero
            }
            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (flinging) { flinging = false; later(450) }
                tail = false
                return Velocity.Zero
            }
        } }
        // A mouse's wheel, or two fingers on a trackpad, read as they come: not every list passes those on as a finger's drag.
        val wheel = if (dock != Dock.Adaptive && !hides) Modifier else Modifier.pointerInput(hides) { awaitPointerEventScope { while (true) {
            val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
            if (e.type == androidx.compose.ui.input.pointer.PointerEventType.Scroll) e.changes.firstOrNull()?.scrollDelta?.y?.takeIf { it != 0f }?.let { if (hides) moved() else small = it > 0f }
        } } }
        val still = store.light
        val sunk = Modifier.graphicsLayer { translationY = off }
        Box(root.nestedScroll(follows).nestedScroll(hiding).then(wheel)) {
            // Another tab comes in from the side it lies on in the dock, the one left going the other way.
            androidx.compose.animation.AnimatedContent(nav.tab, Modifier.fillMaxSize(), contentKey = { if (it == Tab.Downloads) Tab.Library else it }, transitionSpec = {
                if (still) androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                else {
                    val way = if (shownTabs.indexOf(if (targetState == Tab.Downloads) Tab.Library else targetState) >= shownTabs.indexOf(if (initialState == Tab.Downloads) Tab.Library else initialState)) 1 else -1
                    val move = androidx.compose.animation.core.tween<androidx.compose.ui.unit.IntOffset>(280, easing = androidx.compose.animation.core.FastOutSlowInEasing)
                    val fade = androidx.compose.animation.core.tween<Float>(220)
                    (androidx.compose.animation.slideInHorizontally(move) { way * it / 5 } + androidx.compose.animation.fadeIn(fade)) togetherWith
                        (androidx.compose.animation.slideOutHorizontally(move) { -way * it / 5 } + androidx.compose.animation.fadeOut(fade))
                }
            }) { t -> page(t) }
            // What scrolls under the tabs goes dark there; under glass, less, so the page shows through it.
            Box(Modifier.align(Alignment.BottomCenter).then(sunk).fillMaxWidth().height(130.dp).background(Brush.verticalGradient(listOf(Ink.base.copy(alpha = 0f), Ink.base.copy(alpha = if (dock == Dock.Classic) .92f else .75f)))))
            // A dock chosen in Settings rises in as the one before sinks away.
            androidx.compose.animation.AnimatedContent(dock, Modifier.align(Alignment.BottomCenter).then(sunk).fillMaxWidth(), transitionSpec = {
                if (still) androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                else (androidx.compose.animation.slideInVertically(spring(dampingRatio = .8f, stiffness = 400f)) { it } + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200, 80))) togetherWith
                    (androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(200)) { it } + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160)))
            }) { d -> Box(Modifier.fillMaxWidth()) { TabDock(d, small, shownTabs, nav) { small = false } } }
        }
    }
    MediaSwitcher(nav, wide)
    FlyingAvatar(nav) }
}

/** A phone's tabs: [Dock.Classic] solid, the others frosted glass. */
@Composable
private fun BoxScope.TabDock(dock: Dock, small: Boolean, tabs: List<Tab>, nav: Nav, grow: () -> Unit) {
    fun on(t: Tab) = nav.tab == t || t == Tab.Library && nav.tab == Tab.Downloads
    fun go(t: Tab) { if (t == Tab.Home) nav.homeButton() else { if (t == Tab.Search && nav.tab != t) nav.searchHere = false; nav.mediaOpen = false; nav.tab = t } }
    val place = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 8.dp)
    val classic = dock == Dock.Classic
    val shape = RoundedCornerShape(if (Ink.cinema) 28.dp else 24.dp)
    val named = dock == Dock.Expanded
    val open = tabs.firstOrNull { on(it) } ?: tabs[0]
    // Where each tab lies in the dock, for the glass under the open one to slide to.
    val spots = remember { mutableStateMapOf<Tab, Pair<Float, Float>>() }
    val x = remember { Animatable(0f) }; val w = remember { Animatable(0f) }; var placed by remember { mutableStateOf(false) }
    val still = LocalStore.current.light
    val spot = spots[open]
    LaunchedEffect(spot) {
        val (to, width) = spot ?: return@LaunchedEffect
        if (!placed || still) { x.snapTo(to); w.snapTo(width); placed = true }
        else { val go = spring<Float>(dampingRatio = .72f, stiffness = 380f); launch { x.animateTo(to, go) }; w.animateTo(width, go) }
    }
    val l = Ink.light
    Row(
        place.then(if (named) Modifier.padding(horizontal = 16.dp).widthIn(max = 520.dp).fillMaxWidth() else Modifier).animateContentSize().then(if (classic) Modifier.background(Ink.panel, shape) else Modifier.glassy(shape)).then(if (classic && Ink.cinema) Modifier.border(1.dp, Color.White.copy(alpha = if (l) .7f else .09f), shape).padding(2.dp) else Modifier).padding(4.dp)
            .drawBehind { if (placed && classic) drawRoundRect(Ink.pandan, Offset(x.value, 0f), Size(w.value, size.height), CornerRadius(minOf(w.value, size.height) / 2))
            else if (placed) {
                val r = CornerRadius(minOf(w.value, size.height) / 2)
                drawRoundRect(Color.White.copy(alpha = if (l) .6f else .15f), Offset(x.value, 0f), Size(w.value, size.height), r)
                drawRoundRect(Color.White.copy(alpha = if (l) .9f else .22f), Offset(x.value, 0f), Size(w.value, size.height), r, Stroke(1.dp.toPx()))
            } },
        Arrangement.spacedBy(2.dp), Alignment.CenterVertically,
    ) {
        val swipe = Modifier.mediaSwipe()
        val at = { t: Tab -> Modifier.onPlaced { c -> spots[t] = c.positionInParent().x to c.size.width.toFloat() }.then(if (t == Tab.Home) swipe else Modifier) }
        val held = { t: Tab -> if (t == Tab.Home) ({ nav.homeButton(held = true) }) else null }
        // Small: the tab that is open, and a touch brings the rest back.
        if (classic && Ink.cinema) for (t in tabs) CapsuleTab(t, on(t), tabs.size, at(t), held(t)) { go(t) }
        else if (classic) for (t in tabs) RailItem(t, on(t), at(t), pill = !placed, onLong = held(t)) { go(t) }
        else if (dock == Dock.Adaptive && small) GlassTab(open, true, false, at(open), held(open)) { grow() }
        else for (t in tabs) GlassTab(t, on(t), named, at(t).then(if (named) Modifier.weight(1f) else Modifier), held(t)) { go(t) }
    }
}

/** The Cinema design's tab: the open one opens out into a capsule with its name, the others are their pictures alone. */
@Composable
private fun CapsuleTab(t: Tab, on: Boolean, of: Int, modifier: Modifier, onLong: (() -> Unit)?, onClick: () -> Unit) {
    val ink by androidx.compose.animation.animateColorAsState(if (on) Ink.on else Ink.ivory.copy(alpha = .8f), androidx.compose.animation.core.tween(220))
    // Seven of them have to fit across a narrow phone, name and all.
    val many = of >= 7
    Box(modifier.pressable(22.dp, onLong = onLong, onClick = onClick), Alignment.Center) {
        Row(Modifier.height(44.dp).widthIn(min = if (many) 37.dp else 44.dp).padding(horizontal = if (on) 12.dp else 0.dp), Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            TabIcon(t, 19.dp, ink)
            if (on) Txt(tabLabel(t), LocalType.current.small.copy(color = ink, fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), Modifier.widthIn(max = if (many) 58.dp else 92.dp))
        }
        if (t == Tab.Library && LocalStore.current.downloads.running.isNotEmpty()) Box(Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 6.dp).size(7.dp).background(if (on) Ink.on else Ink.pandan, androidx.compose.foundation.shape.CircleShape))
    }
}

/** A tab on glass: the open one in the colour, and one under a finger gives a little, lit. */
@Composable
private fun GlassTab(t: Tab, on: Boolean, named: Boolean, modifier: Modifier, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    var pressed by remember { mutableStateOf(false) }
    val k by animateFloatAsState(if (pressed) .88f else 1f, spring(dampingRatio = .55f, stiffness = 700f))
    val ink = if (on) Ink.pandan else Ink.ivory
    val round = RoundedCornerShape(if (named) 22.dp else 24.dp)
    Box(
        modifier.pointerInput(Unit) { awaitEachGesture { awaitFirstDown(false, PointerEventPass.Initial); pressed = true; waitForUpOrCancellation(PointerEventPass.Initial); pressed = false } }
            .pressable(if (named) 22.dp else 24.dp, onLong = onLong, onClick = onClick).then(if (named) Modifier.height(48.dp) else Modifier.size(40.dp))
            .background(if (pressed && !on) Color.White.copy(alpha = if (Ink.light) .35f else .1f) else Color.Transparent, round)
            .graphicsLayer { scaleX = k; scaleY = k },
        Alignment.Center,
    ) {
        if (named) Column(horizontalAlignment = Alignment.CenterHorizontally) {
            TabIcon(t, 18.dp, ink)
            Txt(tabLabel(t), LocalType.current.small.copy(color = ink, fontSize = 10.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center), Modifier.padding(top = 3.dp, start = 2.dp, end = 2.dp))
        } else TabIcon(t, 19.dp, ink)
        if (t == Tab.Library && LocalStore.current.downloads.running.isNotEmpty()) Box(Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 10.dp).size(7.dp).background(Ink.pandan, androidx.compose.foundation.shape.CircleShape))
    }
}

/** A wide window's tabs, in a frosted column of their own: the open one's light slides to it, and one under the mouse lights a little and lifts. */
@Composable
private fun RailDock(tabs: List<Tab>, nav: Nav, low: Boolean, at: (Tab) -> Modifier, go: (Tab) -> Unit) {
    fun on(t: Tab) = nav.tab == t || t == Tab.Library && nav.tab == Tab.Downloads
    val open = tabs.firstOrNull { on(it) }
    val still = LocalStore.current.light
    val spots = remember { mutableStateMapOf<Tab, Pair<Float, Float>>() }
    val y = remember { Animatable(0f) }; val h = remember { Animatable(0f) }; var placed by remember { mutableStateOf(false) }
    val spot = open?.let { spots[it] }
    LaunchedEffect(spot) {
        val (to, tall) = spot ?: return@LaunchedEffect
        if (!placed || still) { y.snapTo(to); h.snapTo(tall); placed = true }
        else { val move = spring<Float>(dampingRatio = .72f, stiffness = 380f); launch { y.animateTo(to, move) }; h.animateTo(tall, move) }
    }
    val shape = RoundedCornerShape(30.dp)
    val l = Ink.light
    Column(
        (if (Ink.glass) Modifier.glassy(shape) else Modifier.background(Ink.panel, shape).border(1.dp, Color.White.copy(alpha = if (l) .7f else .07f), shape))
            .padding(if (low) 4.dp else 6.dp)
            .drawBehind { if (placed && open != null) drawRoundRect(Ink.pandan, Offset(0f, y.value), Size(size.width, h.value), CornerRadius(minOf(size.width, h.value) / 2)) },
        Arrangement.spacedBy(if (low) 2.dp else 6.dp), Alignment.CenterHorizontally,
    ) {
        for (t in tabs) RailTab(t, on(t), at(t).onPlaced { c -> spots[t] = c.positionInParent().y to c.size.height.toFloat() }, lit = placed, onLong = if (t == Tab.Home) ({ nav.homeButton(held = true) }) else null) { go(t) }
    }
}

/** A tab of [RailDock]: under the mouse a soft light comes up behind it and the icon lifts; the open one's light is the dock's. */
@Composable
private fun RailTab(t: Tab, on: Boolean, modifier: Modifier, lit: Boolean, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    var over by remember { mutableStateOf(false) }
    val still = LocalStore.current.light
    val ease = androidx.compose.animation.core.tween<Float>(if (still) 0 else 160)
    val glow by animateFloatAsState(if (over && !on) 1f else 0f, ease)
    val lift by animateFloatAsState(if (over && !still) 1f else 0f, spring(dampingRatio = .55f, stiffness = 600f))
    val ink by androidx.compose.animation.animateColorAsState(if (on) Ink.on else if (over) Ink.ivory else Ink.ivory.copy(alpha = .72f), androidx.compose.animation.core.tween(if (still) 0 else 200))
    val round = RoundedCornerShape(24.dp)
    Box(
        modifier.pointerInput(Unit) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(PointerEventPass.Initial); when (e.type) {
            androidx.compose.ui.input.pointer.PointerEventType.Enter -> if (e.changes.any { it.type == androidx.compose.ui.input.pointer.PointerType.Mouse }) over = true
            androidx.compose.ui.input.pointer.PointerEventType.Exit -> over = false
        } } } }
            // The ring a key or remote puts on it lies inside, clear of the dock's edge; on the open one, in the colour of its icon. The mouse has the light instead.
            .pressable(24.dp, ring = if (on) Ink.on else Ink.pandan, inside = round, hoverRing = false, onLong = onLong, onClick = onClick).size(48.dp)
            .drawBehind {
                if (on && !lit) drawRoundRect(Ink.pandan, cornerRadius = CornerRadius(size.minDimension / 2))
                if (glow > 0f) drawRoundRect((if (Ink.light) Ink.ivory.copy(alpha = glow * .07f) else Color.White.copy(alpha = glow * .1f)), cornerRadius = CornerRadius(size.minDimension / 2))
            },
        Alignment.Center,
    ) {
        Box(Modifier.graphicsLayer { val s = 1f + lift * .1f; scaleX = s; scaleY = s; translationY = -lift * 1.5f.dp.toPx() }) { TabIcon(t, 22.dp, ink) }
        if (t == Tab.Library && LocalStore.current.downloads.running.isNotEmpty()) Box(Modifier.align(Alignment.TopEnd).padding(top = 9.dp, end = 9.dp).size(8.dp).background(if (on) Ink.on else Ink.pandan, androidx.compose.foundation.shape.CircleShape))
        RailName(tabLabel(t), over, still)
    }
}

/** The name of a tab of [RailDock] under the mouse, beside the dock on the page's side: it comes in from the dock and fades away. */
@Composable
private fun RailName(name: String, shown: Boolean, still: Boolean) {
    val seen = remember { androidx.compose.animation.core.MutableTransitionState(false) }
    seen.targetState = shown
    if (!seen.currentState && !seen.targetState) return
    // Clear of the dock's edge, level with the tab; on the other side where words go from the right.
    val gap = with(androidx.compose.ui.platform.LocalDensity.current) { 16.dp.roundToPx() }; val slide = with(androidx.compose.ui.platform.LocalDensity.current) { 8.dp.roundToPx() }
    val place = remember(gap) { object : androidx.compose.ui.window.PopupPositionProvider {
        override fun calculatePosition(anchorBounds: androidx.compose.ui.unit.IntRect, windowSize: androidx.compose.ui.unit.IntSize, layoutDirection: androidx.compose.ui.unit.LayoutDirection, popupContentSize: androidx.compose.ui.unit.IntSize): androidx.compose.ui.unit.IntOffset {
            val x = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) anchorBounds.left - gap - popupContentSize.width else anchorBounds.right + gap
            return androidx.compose.ui.unit.IntOffset(x, anchorBounds.center.y - popupContentSize.height / 2)
        }
    } }
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    androidx.compose.ui.window.Popup(popupPositionProvider = place, properties = androidx.compose.ui.window.PopupProperties(focusable = false)) {
        val time = if (still) 0 else 140
        androidx.compose.animation.AnimatedVisibility(seen,
            enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(time)) + androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(if (still) 0 else 180, easing = androidx.compose.animation.core.FastOutSlowInEasing)) { (if (rtl) 1 else -1) * slide },
            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(if (still) 0 else 100))) {
            Txt(name, LocalType.current.label.copy(color = Ink.base), Modifier.background(Ink.ivory, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 7.dp), maxLines = 1)
        }
    }
}

internal fun tabIcon(t: Tab) = when (t) { Tab.Home -> Icons.home; Tab.Explore -> Icons.compass; Tab.Music -> MusicIcons.note; Tab.YouTube -> Icons.play; Tab.Search -> Icons.search; Tab.Library -> Icons.library; Tab.Downloads -> Icons.download; Tab.Settings -> Icons.settings }

@Composable
private fun RailItem(t: Tab, on: Boolean, modifier: Modifier = Modifier, pill: Boolean = true, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    // Without its own light (the Classic dock slides one under it), the icon's colour turns as that light arrives.
    val ink by androidx.compose.animation.animateColorAsState(if (on) Ink.on else Ink.ivory, androidx.compose.animation.core.tween(if (pill) 0 else 220))
    Box(
        modifier.pressable(20.dp, onLong = onLong, onClick = onClick).size(40.dp).background(if (on && pill) Ink.pandan else Color.Transparent, RoundedCornerShape(20.dp)),
        Alignment.Center,
    ) {
        TabIcon(t, 19.dp, ink)
        // Downloads are in the Library: one going is shown on it.
        if (t == Tab.Library && LocalStore.current.downloads.running.isNotEmpty()) Box(Modifier.align(Alignment.TopEnd).padding(top = 9.dp, end = 9.dp).size(8.dp).background(if (on) Ink.on else Ink.pandan, androidx.compose.foundation.shape.CircleShape))
    }
}

/** The Library: My list, or the downloads, the one open kept in [nav] so a video played from it comes back to it. */
@Composable
internal fun LibraryAndDownloads(nav: Nav, kept: androidx.compose.runtime.saveable.SaveableStateHolder) {
    val type = LocalType.current; val edge = if (LocalWide.current) 28.dp else 20.dp
    Column(Modifier.fillMaxSize().clearOfTop().padding(top = 28.dp)) {
        Txt(tr("Library"), type.title, Modifier.padding(start = edge, end = edge, bottom = 14.dp))
        // One switch of two halves, the one open lit as a chosen chip is; apart enough for the ring a key or remote puts on one.
        // The light slides to the half chosen, and the page comes in from that side.
        val at by androidx.compose.animation.core.animateFloatAsState(if (nav.downloadsPart) 1f else 0f, androidx.compose.animation.core.tween(260, easing = androidx.compose.animation.core.FastOutSlowInEasing))
        BoxWithConstraints(Modifier.padding(start = edge, end = edge, bottom = 10.dp).widthIn(max = 420.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(24.dp)).padding(6.dp)) {
            val half = (maxWidth - 10.dp) / 2
            Box(Modifier.offset(x = (half + 10.dp) * at).size(half, 36.dp).background(Ink.ivory, RoundedCornerShape(18.dp)))
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                for ((down, name) in listOf(false to tr("My list"), true to tr("Downloads"))) {
                    val lit = if (down) at else 1f - at
                    Box(Modifier.weight(1f).pressable(18.dp) { nav.downloadsPart = down }.height(36.dp), Alignment.Center) {
                        Txt(name, type.label.copy(color = androidx.compose.ui.graphics.lerp(Ink.ivory, Ink.base, lit)))
                    }
                }
            }
        }
        androidx.compose.animation.AnimatedContent(nav.downloadsPart, Modifier.weight(1f).clipToBounds(), transitionSpec = {
            val way = if (targetState) androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection.Start else androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection.End
            val time = androidx.compose.animation.core.tween<androidx.compose.ui.unit.IntOffset>(300, easing = androidx.compose.animation.core.FastOutSlowInEasing)
            slideIntoContainer(way, time) togetherWith slideOutOfContainer(way, time)
        }) { down ->
            // Room for the ring of a chip in the first row (6dp outside it), which the sliding would cut.
            Box(Modifier.fillMaxSize().padding(top = 6.dp)) { kept.SaveableStateProvider(if (down) "library-downloads" else "library-mine") { if (down) DownloadsScreen(nav, under = true) else LibraryScreen(nav, under = true) } }
        }
    }
}

@Composable
private fun Notice(store: Store, modifier: Modifier) {
    val text = store.notice ?: return
    LaunchedEffect(text) { delay(if (text.length > 60) 8000 else 3500); store.notice = null }
    Row(modifier.padding(bottom = 96.dp).background(Ink.ivory, RoundedCornerShape(22.dp)).padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        // Something still being done (an install) waits with the blob, as everywhere.
        if (text == store.doing) Busy(on = Ink.base, width = 20.dp, blob = 20.dp)
        Txt(text, LocalType.current.label.copy(color = Ink.base), maxLines = 2)
    }
}

/** What was just watched waits in another category: says which, and goes there. Over the bar, a while; it takes no focus. */
@Composable
internal fun Elsewhere(store: Store, nav: Nav, modifier: Modifier) {
    val (p, m) = store.elsewhere ?: return
    val type = LocalType.current
    LaunchedEffect(p.title.key) { delay(9000); store.elsewhere = null }
    val from = store.source(p.title.source)?.name
    Row(modifier.padding(start = 16.dp, end = 16.dp, bottom = 96.dp).widthIn(max = 460.dp).fillMaxWidth().background(Color(0xF71E2027), RoundedCornerShape(20.dp)).border(1.dp, Color.White.copy(alpha = .16f), RoundedCornerShape(20.dp)).padding(10.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Poster(p.title, 40.dp, 56.dp, radius = 8.dp)
        Column(Modifier.weight(1f)) {
            Txt(tr("{1} continues in {2}", p.title.name, m.label), type.label.copy(color = Color(0xFFF5F1E8)), maxLines = 3)
            listOfNotNull(place(p.season, p.number), from?.let { tr("From {1}", it) }).takeIf { it.isNotEmpty() }?.let { Txt(it.joinToString("  ·  "), type.small.copy(color = Color(0xFFA4A59F)), maxLines = 1) }
        }
        Box(Modifier.pressable(18.dp) { nav.goTo(store, m, p.title) }.background(m.color, RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 9.dp)) {
            Txt(tr("Go there"), type.label.copy(color = Color.White), maxLines = 1)
        }
        Box(Modifier.pressable(16.dp) { store.elsewhere = null }.size(32.dp), Alignment.Center) { Icon(Icons.close, 16.dp, Color(0xFFA4A59F)) }
    }
}

/** Who's watching, then the app, as [content] draws each: faded one into the other where things move, at once where they don't. */
@Composable
private fun Entering(entered: Boolean, moves: Boolean, content: @Composable (Boolean) -> Unit) {
    if (!moves) return content(entered)
    androidx.compose.animation.AnimatedContent(entered, Modifier.fillMaxSize().ground(), transitionSpec = {
        val ease = androidx.compose.animation.core.FastOutSlowInEasing
        (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(320, 80, ease)) + androidx.compose.animation.scaleIn(androidx.compose.animation.core.tween(420, 80, ease), .96f)) togetherWith
            (androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(200)) + androidx.compose.animation.scaleOut(androidx.compose.animation.core.tween(260), 1.02f))
    }, label = "entering") { content(it) }
}
