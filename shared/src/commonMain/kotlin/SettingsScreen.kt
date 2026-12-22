package com.cinexdr

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.sp

enum class Part(val word: String) { Player("Player"), Sync("Sync"), Trackers("Trackers"), Watching("Watching and history"), Downloads("Downloads"), Services("Services and keys"), Appearance("Appearance"), Network("Network"), Advanced("Advanced"), Logs("Logs"), Licences("Licences"), Servers("Media servers"), Backup("Backup and restore"), Live("Live TV"), Novels("Novel reader"), Manga("Manga reader"), Tabs("Navigation bar"), TitlePage("Title page"); val label get() = tr(word) }

private val licences = listOf(
    "TMDB" to "This product uses the TMDB API but is not endorsed or certified by TMDB", "AniList" to "Anime titles and pictures",
    "SkyStream's CloudStream engine, by Akash" to "GPL-3.0", "CloudStream" to "GPL-3.0", "NextLib" to "GPL-3.0", "FFmpeg" to "LGPL-2.1", "TorrServer" to "GPL-3.0", "anacrolix/torrent" to "MPL-2.0", "mpv" to "LGPL", "OpenJDK" to "GPL-2.0 WITH Classpath-exception-2.0", "openjdk-mobile ios-tools" to "AGPL-3.0", "libffi" to "MIT", "NewPipeExtractor" to "GPL-3.0", "Media3" to "Apache-2.0", "Compose and Compose Multiplatform" to "Apache-2.0",
    "Kotlin, coroutines, serialization" to "Apache-2.0", "OkHttp and Okio" to "Apache-2.0", "Coil" to "Apache-2.0", "NiceHttp" to "Apache-2.0", "Jackson" to "Apache-2.0", "Gson" to "Apache-2.0", "jsoup" to "MIT", "AndroidX" to "Apache-2.0", "smbj" to "Apache-2.0", "Bouncy Castle" to "MIT",
    "cheerio, htmlparser2, dayjs, noble-ciphers" to "MIT", "edge-tts (its Read aloud stamp, ported)" to "LGPL-3.0",
    "Bricolage Grotesque" to "OFL-1.1", "Figtree" to "OFL-1.1", "Hugeicons (the free set)" to "MIT",
)

/** The first page: where everything is, with what it is set to now, in groups of lines each with its picture. */
@Composable
fun SettingsScreen(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val p = store.prefs
    val edge = if (wide) 28.dp else 20.dp
    var bytes by remember { mutableLongStateOf(-1L) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { bytes = store.platform.pictureBytes() }
    // Back from a page: on the line that led there, which is the way in to this screen from then on.
    if (store.platform.keys) LaunchedEffect(nav.closedSheet) { nav.entry.take() }
    fun mark(name: String, entry: Boolean = false) = if (nav.setting?.let { it == name } ?: entry) Modifier.focusRequester(nav.entry) else Modifier
    fun Lines.go(icon: ImageVector, hue: Color, name: String, value: String?, note: String, entry: Boolean = false, to: () -> Screen) =
        row { e: End -> SettingLine(icon, hue, name, e, value, note, modifier = mark(name, entry)) { nav.setting = name; nav.push(to()) } }
    val open = { name: String, url: String -> nav.setting = name; nav.open(store, name, url) }
    fun Lines.page(icon: ImageVector, hue: Color, name: String, note: String, url: String) = row { e: End -> SettingLine(icon, hue, name, e, note = note, modifier = mark(name)) { open(name, url) } }
    // Room above what is in focus, so the first line brings the header with it.
    Margins(150.dp, 70.dp) { val middle = centred(780.dp, edge); LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(nav.settings), nav.settings, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp)) {
        item { Txt(tr("Settings"), type.hero, Modifier.padding(start = 4.dp, bottom = 6.dp)) }
        group(tr("Account")) {
            row { e: End ->
                val until = store.portal.expires.let { if (it <= 0L) tr("No end date") else tr("Valid till {1}", portalDate(it)) }
                SettingLine(Icons.key, Hue.violet, tr("ID: {1}", store.portal.user), e, tr("Sign out"), until, arrow = false) {
                    nav.sheet = Sheet(tr("Sign out of CineXDR+?"), null, listOf(tr("Stay") to {}, tr("Sign out") to { store.portal.logout(); Unit }))
                }
            }
        }
        group(tr("Update")) {
            row { e: End ->
                val u = store.selfUpdate; val r = u.found
                SettingLine(Icons.info, Ink.pandan, tr("App version"), e, APP_VERSION, if (u.part >= 0f) tr("Downloading the update") + "  ${(u.part * 100).toInt()}%" else if (u.checking) tr("Checking for updates") else u.said ?: tr("Check for updates"), on = r != null, arrow = false) {
                    if (r != null && u.part < 0f) nav.sheet = updateSheet(store, r) else if (!u.checking && u.part < 0f) scope.launch { u.check()?.let { nav.sheet = updateSheet(store, it) } }
                }
            }
            row { e: End -> val r = store.selfUpdate.found; SettingLine(Icons.download, Hue.green, if (r != null) tr("Install {1}", r.version) else tr("Check for updates now"), e, note = if (r != null) tr("A new version is ready") else tr("New versions come from the CineXDR+ portal"), arrow = false) {
                val u = store.selfUpdate
                if (r != null) nav.sheet = updateSheet(store, r) else if (!u.checking && u.part < 0f) scope.launch { u.check()?.let { nav.sheet = updateSheet(store, it) } }
            } }
        }
        group(tr("Profile")) {
            row { e: End ->
                Row(Modifier.lineOf(e).then(mark("Profile", true)).fillMaxWidth().pressable(18.dp, inside = e.shape) { nav.setting = tr("Profile"); nav.push(Screen.Profiles) }.background(Ink.raised, e.shape).padding(horizontal = 14.dp, vertical = 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    Box(Modifier.avatarSpot(nav.flight, true)) { Avatar(store.profile, 52.dp) }
                    Column(Modifier.weight(1f)) { Txt(store.profile.label, type.row, maxLines = 1); Txt(tr("Switch, add or edit profiles"), type.small, Modifier.padding(top = 3.dp)) }
                    Icon(Icons.forward, 16.dp, Ink.mute)
                }
            }
            if (store.profiles.size > 1) row { e: End -> val on = store.saved.askProfile; SettingLine(Icons.people, Hue.violet, tr("Ask who's watching at the start"), e, if (on) tr("On") else tr("Off"), if (on) tr("Pick a profile each time the app starts") else tr("The app opens on the last profile used here"), on = on, arrow = false) { store.askAtStart(!on) } }
            go(Icons.cloud, Hue.blue, tr("Sync"), if (store.sync.error != null) tr("Not now") else if (store.sync.on) tr("On") else tr("Off"), tr("Keep watching, lists, profiles and extensions on all your devices")) { Screen.Setting(Part.Sync) }
            row { e: End -> SettingLine(Icons.chat, Hue.pink, tr("Watch party"), e, store.party.code?.let { prettyParty(it) } ?: tr("Off"), tr("Watch in step with others, each on their own device"), on = store.party.active, modifier = if (nav.setting == "Watch party") Modifier.focusRequester(nav.entry) else Modifier) { nav.setting = tr("Watch party"); nav.partyPlay = null; nav.party = PartyView.Room } }
        }
        group(tr("Extensions")) {
            go(Icons.compass, Hue.green, tr("Discover"), null, tr("Every extension there is, from each kind's own lists, to install with one press")) { Screen.Extensions() }
            // Every kind in one: their chips are on the page itself.
            val added = store.saved.installed.size + store.saved.addons.size + store.saved.nuvio.size
            go(Icons.puzzle, Hue.blue, tr("Installed"), if (store.updates > 0) tr("{1} to update", store.updates) else if (added > 0) tr("{1} added", added) else null, tr("CloudStream, Stremio, Aniyomi, SkyStream, Nuvio, manga and novels")) { Screen.Extensions(if (store.updates > 0) null else Kind.CloudStream).also { if (store.updates > 0) it.tab = Pane.Updates } }
            go(Icons.film, Hue.violet, STREMIO, store.saved.addons.size.let { if (it > 0) tr("{1} added", it) else null }, tr("Add-ons whose catalogs show in Stremio, and their streams. Locked: set from the portal")) { Screen.StremioAddons }
            go(Icons.server, Hue.slate, tr("Media servers"), store.saved.servers.size.let { if (it > 0) tr("{1} added", it) else null }, tr("Your own collection: Jellyfin, Emby, Plex, or folders on your NAS")) { Screen.Setting(Part.Servers) }
        }
        group(tr("Watching and reading")) {
            go(Icons.play, Hue.red, tr("Player"), null, tr("Playing, quality, sound, subtitles and skipping")) { Screen.Setting(Part.Player) }
            go(Icons.picture, Hue.teal, tr("Manga reader"), null, tr("How pages fit and look, and how they turn")) { Screen.Setting(Part.Manga) }
            go(Icons.book, Hue.amber, tr("Novel reader"), null, tr("Text, paper, and the voice that reads aloud")) { Screen.Setting(Part.Novels) }
            go(Icons.tv, Hue.red, tr("Live TV"), if (!p.liveHome) tr("Off") else store.saved.playlists.size.let { if (it > 0) counted(it, "list") else null }, tr("Playlists (.m3u), the live channels of add-ons, and the row on Home")) { Screen.Setting(Part.Live) }
            go(Icons.download, Hue.green, tr("Downloads"), if (store.downloads.open > 0) tr("{1} on the way", store.downloads.open) else null, tr("Where they are kept, how large, and over what")) { Screen.Setting(Part.Downloads) }
            go(Icons.key, Hue.amber, tr("Services and keys"), null, tr("Subtitles, TMDB for Explore, and torrents")) { Screen.Setting(Part.Services) }
            go(Icons.pulse, Hue.pink, tr("Trackers"), store.trackers.logins.keys.joinToString(", ") { it.label }.ifEmpty { tr("Off") }, tr("Trakt, Simkl, AniList and MyAnimeList")) { Screen.Setting(Part.Trackers) }
            go(Icons.clock, Hue.blue, tr("Watching and history"), if (p.history) tr("On") else tr("Off"), tr("What is kept, and the look for new episodes")) { Screen.Setting(Part.Watching) }
        }
        group(tr("App")) {
            go(Icons.palette, Hue.violet, tr("Appearance"), "${p.room.label}, ${p.accent.label}", tr("Colours, the home screen, and how much moves")) { Screen.Setting(Part.Appearance) }
            go(Icons.globe, Hue.blue, tr("Network"), if (p.proxy.isNotEmpty() && store.platform.hasProxy) tr("Proxy") else if (p.dns == Resolver.Off) null else p.dns.label, tr("Secure DNS, a proxy and the GitHub mirror")) { Screen.Setting(Part.Network) }
            row { e: End -> SettingLine(Icons.picture, Hue.orange, tr("Kept pictures"), e, if (bytes < 0) null else "${bytes / 1_048_576} MB", tr("They load again when they are needed"), arrow = false, end = Icons.bin) { scope.launch { store.platform.clearPictures(); bytes = store.platform.pictureBytes(); store.notice = tr("Pictures cleared") } } }
            go(Icons.box, Hue.green, tr("Backup and restore"), null, tr("Your lists, profiles and settings in a file, for another device or after installing again")) { Screen.Setting(Part.Backup) }
            go(Icons.options, Hue.slate, tr("Advanced"), null, tr("Logs and reset")) { Screen.Setting(Part.Advanced) }
        }
        group(tr("About")) {
            go(Icons.paper, Hue.slate, tr("Licences"), null, tr("Free software under the GPL-3.0. It comes without any sources of its own")) { Screen.Setting(Part.Licences) }
        }
        item { Box(Modifier.fillMaxWidth().padding(top = 28.dp), Alignment.Center) { Logo(34.dp) } }
    } }
}

/** A line in a group: a little apart from the one above, and over its neighbours while in focus or under the mouse, so the ring around it shows whole. */
@Composable
private fun Modifier.lineOf(e: End): Modifier = padding(top = if (e == End.Middle || e == End.Last) (if (Ink.cinema) 7.dp else 2.dp) else 0.dp).overNeighboursWhenLit()

/** The lines of one group, each told where it lies in it. */
private class Lines { val lines = mutableListOf<@Composable (End) -> Unit>(); fun row(content: @Composable (End) -> Unit) { lines += content } }

private fun LazyListScope.group(name: String, build: Lines.() -> Unit) {
    val g = Lines().apply(build)
    item { Txt(name, LocalType.current.small.copy(fontSize = 13.sp, letterSpacing = .3.sp), Modifier.padding(start = 6.dp, top = 26.dp, bottom = 8.dp)) }
    val n = g.lines.size
    g.lines.forEachIndexed { i, l -> item { l(if (n == 1) End.Only else if (i == 0) End.First else if (i == n - 1) End.Last else End.Middle) } }
}

@Composable
private fun SettingLine(icon: ImageVector, hue: Color, name: String, e: End, value: String? = null, note: String? = null, on: Boolean = false, arrow: Boolean = true, end: ImageVector? = null, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val type = LocalType.current
    Row(Modifier.lineOf(e).then(modifier).fillMaxWidth().pressable(14.dp, inside = e.shape, onClick = onClick).background(Ink.raised, e.shape).padding(start = if (Ink.cinema) 9.dp else 12.dp, end = if (Ink.cinema) 18.dp else 14.dp, top = if (Ink.cinema) 8.dp else 12.dp, bottom = if (Ink.cinema) 8.dp else 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        HueTile(icon, hue)
        Column(Modifier.weight(1f)) { Txt(name, type.label); if (note != null) Txt(note, type.small, Modifier.padding(top = 2.dp), if (LocalWide.current || Ink.cinema) 1 else 2) }
        if (!arrow && end == null && (value == tr("On") || value == tr("Off"))) Toggle(value == tr("On"))
        else if (value != null) Txt(value, type.small.copy(color = if (on) Ink.pandan else Ink.mute), Modifier.widthIn(max = 150.dp), 1)
        if (end != null) Icon(end, 17.dp, Ink.mute) else if (arrow) Icon(Icons.forward, 16.dp, Ink.mute)
    }
}

/** What the player offers while a video plays is set here for every video, and the rest of the app beside it. */
@Composable
fun SettingPage(page: Part, nav: Nav) {
    if (page == Part.Logs && LocalStore.current.platform.androidHost) return AndroidLogsPage(nav)
    if (page == Part.Player) return PlayerSettings(nav)
    if (page == Part.Sync) return SyncPage(nav)
    if (page == Part.Trackers) return TrackersPage(nav)
    if (page == Part.Servers) return ServersPage(nav)
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val p = store.prefs
    val edge = if (wide) 28.dp else 20.dp
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    var place by remember { mutableStateOf<SubtitlePlace?>(null) }
    var opened by remember { mutableStateOf<String?>(null) }
    // Backup and restore: the password a backup is locked with, and one picked that is locked.
    val backupPass = remember { TextFieldState() }; val unlockPass = remember { TextFieldState() }
    var locked by remember { mutableStateOf<String?>(null) }; var opening by remember { mutableStateOf(false) }
    val back = remember { FocusRequester() }
    if (store.platform.keys) { var seen by remember { mutableIntStateOf(nav.closedSheet) }; LaunchedEffect(nav.closedSheet) { if (nav.closedSheet != seen) { seen = nav.closedSheet; if (!back.take()) first.take() } } }
    fun mark(name: String) = if (opened == name) Modifier.focusRequester(back) else Modifier
    fun <T> LazyListScope.choice(name: String, all: List<T>, now: T, label: (T) -> String, modifier: Modifier = Modifier, about: String? = null, key: String = name, f: (T) -> Unit) =
        item(contentType = SettingRow) { Pick(name, false, value = label(now), modifier = modifier.then(mark(key))) { opened = key; nav.sheet = Sheet(name, about, all.map { x -> label(x) to { f(x) } }, all.indexOf(now).coerceAtLeast(0)) } }
    fun save(url: TextFieldState) {
        val u = url.text.toString().trim()
        if (!u.startsWith("https://")) store.notice = tr("That isn't an https address") else { store.setPrefs { it.copy(dnsUrl = u) }; store.notice = tr("Saved") }
    }
    fun useProxy(at: TextFieldState) {
        val t = at.text.toString().trim(); val to = proxyAt(t)
        when {
            t.isEmpty() -> { store.setPrefs { it.copy(proxy = "") }; store.notice = tr("No proxy") }
            to == null -> store.notice = tr("Write it as host:port, as {1}", "127.0.0.1:10000")
            else -> { store.setPrefs { it.copy(proxy = to.toString()) }; at.setTextAndPlaceCursorAtEnd(to.toString()); store.notice = tr("Saved") }
        }
    }
    var looks by remember { mutableIntStateOf(0) }
    var lines by remember { mutableStateOf<List<String>?>(null) }
    if (page == Part.Logs) LaunchedEffect(looks) { lines = store.platform.logs() }
    fun LazyListScope.switch(name: String, on: Boolean, note: String? = null, modifier: Modifier = Modifier, set: (Prefs) -> Prefs) =
        item(contentType = SettingRow) { Pick(name, on, value = if (on) tr("On") else tr("Off"), note = note, modifier = modifier) { store.setPrefs(set) } }
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { Margins(150.dp, 70.dp) { val middle = centred(780.dp, edge); val barred = rememberLazyListState(); LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(barred), barred, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp)) { grouped {
        item { SettingHead(page, nav) }
        when (page) {
            Part.Player, Part.Sync, Part.Trackers, Part.Servers -> {}
            Part.Live -> {
                    val live = store.live
                    switch(tr("Live TV on Home"), p.liveHome, tr("A row of channels under the banner. Hold one to put it first"), Modifier.focusRequester(first)) { it.copy(liveHome = !it.liveHome) }
                    switch(tr("Round channels"), p.liveRound, tr("Channels in circles, on Home and in Live TV")) { it.copy(liveRound = !it.liveRound) }
                    // Which channels the row has: Favourites, or one of the person's own groups, all of it.
                    val groups = p.liveGroups
                    val every = live.allGroups(p)
                    if (p.liveHome && groups.isNotEmpty()) choice(tr("Channels in the row"), every.map { it.id }, live.rowGroup(p).id, { id -> every.firstOrNull { it.id == id }?.name.orEmpty() }) { id -> store.setPrefs { it.copy(liveRowFrom = id) } }
                    heading(tr("Your groups"))
                    for (g in groups) item(contentType = SettingRow) { Pick(g.name, false, value = counted(g.keys.size, "channel"), modifier = mark("group " + g.id)) { opened = "group " + g.id; live.heldGroup(g, nav) } }
                    item(contentType = SettingRow) { Pick(tr("New group"), false, note = if (groups.isEmpty()) tr("Hold a channel to add it to a group, and show the group on Home") else null, icon = Icons.plus, modifier = mark("new group")) { opened = "new group"; nav.naming = Naming(group = true) } }
                    fun feed(key: String, name: String, playlist: Playlist?) = item(contentType = SettingRow) {
                        val on = key !in p.liveOff; val n = live.channels.count { it.feed == key }
                        Pick(name, on, value = if (on) tr("On") else tr("Off"), note = live.failed[key]?.let { tr("It didn't load: {1}", it) } ?: if (n > 0) counted(n, "channel") else playlist?.url?.takeIf { !playlist.kept }, modifier = mark(key)) {
                            opened = key
                            val turn = (if (on) tr("Don't use it") else tr("Use it")) to { store.setPrefs { it.copy(liveOff = if (on) it.liveOff + key else it.liveOff - key) } }
                            if (playlist == null) turn.second() else nav.sheet = Sheet(name, playlist.url.takeIf { !playlist.kept }, listOf(turn, tr("Remove it") to { live.remove(playlist) }, tr("Keep it") to {}))
                        }
                    }
                    heading(tr("Playlists"))
                    item(contentType = SettingRow) { Pick(tr("Free channels by country"), false, note = tr("Choose countries, and their free channels are added"), icon = Icons.forward, modifier = mark("countries")) { opened = "countries"; nav.push(Screen.LiveCountries()) } }
                    for (x in store.saved.playlists) feed(x.url, x.flagged, x)
                    item(contentType = SettingRow) {
                        val url = remember { TextFieldState() }
                        var adding by remember { mutableStateOf(false) }
                        fun add() { if (!adding) scope.launch { adding = true; try { store.notice = live.add(url.text.toString()); if (store.saved.playlists.any { it.url == url.text.toString().trim() }) url.edit { replace(0, length, "") } } finally { adding = false } } }
                        FieldLine {
                            Field(url, tr("Address of a playlist (.m3u)"), Modifier.weight(1f), ImeAction.Done, ground = Ink.base) { add() }
                            Button(if (adding) tr("Checking") else tr("Add"), null, Look.Primary) { add() }
                        }
                    }
                    item(contentType = SettingRow) { Pick(tr("From a file"), false, icon = Icons.forward, modifier = mark("file")) {
                        opened = "file"
                        if (!store.platform.pickText { text -> scope.launch { store.notice = live.addFile(text) } }) store.notice = tr("This device has nothing to choose a file with")
                    } }
                    heading(tr("Add-ons and extensions"))
                    val sources = store.liveSources
                    if (sources.isEmpty()) aside(tr("Those with live channels show here, to use or not."), top = 6.dp)
                    for (x in sources) feed(x.id, x.name, null)
                    aside(tr("Hold a channel on Home to move it or take it off Home, or in View more to add it to Favourites or a group."), top = 14.dp)
            }
            Part.Watching -> {
                    switch(tr("Keep what I watch"), p.history, tr("Keep watching, and the marks on episodes"), Modifier.focusRequester(first)) { it.copy(history = !it.history) }
                    switch(tr("Look for new episodes"), p.checkNew, tr("Of shows you are caught up with, at most every six hours")) { it.copy(checkNew = !it.checkNew) }
                    switch(tr("Suggest titles while I type"), p.hints, tr("Asks IMDb with what is in the search box")) { it.copy(hints = !it.hints) }
                    if (store.platform.tellsDiscord) switch(tr("Show on Discord"), p.discord, tr("Your friends there see what you watch and read, while Discord is open on this computer")) { it.copy(discord = !it.discord) }
                    if (store.saved.searches.isNotEmpty()) item(contentType = SettingRow) { Pick(tr("Clear my searches"), false, value = "${store.saved.searches.size}") { store.clearSearches(); store.notice = tr("Cleared") } }
                    item(contentType = SettingRow) { Pick(tr("Clear what I watched"), false) {
                        nav.sheet = Sheet(tr("Clear what you watched?"), tr("Keep watching and every episode's mark go. My list stays."), listOf(tr("Keep it") to {}, tr("Clear it") to { store.clearHistory(); store.notice = tr("Cleared") }))
                    } }
            }
            Part.Backup -> {
                    item(contentType = SettingRow) { FieldLine { Field(backupPass, tr("Password (optional)"), Modifier.weight(1f), ImeAction.Done, hidden = true, ground = Ink.base) {} } }
                    aside(tr("To keep your sign-ins to trackers, media servers and subtitle sites, and your debrid keys, in the backup, set a password. Without one, you enter them again after restoring."), bottom = 6.dp)
                    item(contentType = SettingRow) { Pick(tr("Back up"), false, note = tr("Saves My list, Keep watching, your lists, profiles, extensions and settings in one file"), modifier = Modifier.focusRequester(first).then(mark("backup"))) {
                        opened = "backup"
                        scope.launch {
                            val password = backupPass.text.toString()
                            if (password.isNotEmpty()) store.notice = tr("Locking it with your password…")
                            val text = store.backup(password)
                            val left = password.isEmpty() && store.signedIn()
                            val asking = store.platform.saveFile("CineXDR-backup-${store.platform.todayAt()}.json", text) { store.notice = if (password.isNotEmpty()) tr("Backed up, locked with your password") else if (left) tr("Backed up without your sign-ins. Set a password to keep them in it") else tr("Backed up") }
                            if (!asking) store.notice = tr("This device has nothing to choose a file with")
                        }
                    } }
                    val restoreFrom = { text: String ->
                        val plan = store.planRestore(text)
                        if (plan == null) nav.sheet = Sheet(tr("Restore"), tr("That isn't a CineXDR+ backup"), listOf(tr("Done") to {}))
                        else {
                            fun finish(install: Boolean) = scope.launch {
                                store.notice = tr("Restoring…")
                                val said = store.restore(plan, install)
                                store.notice = null
                                nav.sheet = Sheet(tr("Restore"), said, listOf(tr("Done") to {}))
                            }
                            val names = (plan.install.map { it.second.name } + plan.elsewhere).distinct()
                            if (names.isEmpty()) finish(false)
                            else nav.sheet = Sheet(tr("Install its extensions too?"), tr("The backup has extensions that aren't installed here: {1}", names.joinToString(", ")),
                                listOf(tr("Install and restore") to { finish(true) }, tr("Restore without them") to { finish(false) }))
                        }
                    }
                    item(contentType = SettingRow) { Pick(tr("Restore"), false, note = tr("From a CineXDR+ backup. What is here stays, and what the backup has is added"), modifier = mark("restore")) {
                        opened = "restore"
                        val picking = store.platform.pickText { text -> if (lockedBackup(text)) { locked = text; unlockPass.clearText() } else { locked = null; restoreFrom(text) } }
                        if (!picking) store.notice = tr("This device has nothing to choose a file with")
                    } }
                    locked?.let { text -> item {
                        fun open() { if (!opening) scope.launch {
                            opening = true
                            try {
                                val plain = withContext(Dispatchers.Default) { unlockBackup(text, unlockPass.text.toString()) }
                                if (plain == null) store.notice = tr("That password doesn't open this backup") else { locked = null; restoreFrom(plain) }
                            } finally { opening = false }
                        } }
                        Column(Modifier.padding(6.dp), Arrangement.spacedBy(8.dp)) {
                            Txt(tr("This backup is locked with a password."), type.small, maxLines = 3)
                            Row(Modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                                Field(unlockPass, tr("Password of the backup"), Modifier.weight(1f), ImeAction.Done, hidden = true) { open() }
                                Button(if (opening) tr("One moment") else tr("Unlock"), null, Look.Primary) { open() }
                            }
                        }
                    } }
                    aside(tr("A password locks the whole backup; a forgotten one can't be got back. Without one, the backup holds your keys for services: keep it to yourself."), bottom = 14.dp)
                    item(contentType = SettingRow) { Pick(tr("Import from CloudStream"), false, modifier = mark("cloudstream"), note = tr("Keep watching and bookmarks from a CloudStream backup. Make one in CloudStream: Settings, Updates and Backup, Back up data")) {
                        opened = "cloudstream"
                        val picking = store.platform.pickText { text ->
                            store.notice = tr("Importing…")
                            scope.launch {
                                val plan = store.planCloudStream(text)
                                if (plan == null) { store.notice = null; nav.sheet = Sheet(tr("Import from CloudStream"), tr("That isn't a CloudStream backup"), listOf(tr("Done") to {})); return@launch }
                                fun finish(install: Boolean) = scope.launch {
                                    if (install) store.installAll(plan.install)
                                    store.notice = tr("Importing…")
                                    val said = store.importCloudStream(plan)
                                    store.notice = null
                                    nav.sheet = Sheet(tr("Import from CloudStream"), said, listOf(tr("Done") to {}))
                                }
                                if (plan.install.isEmpty()) finish(false)
                                else {
                                    store.notice = null
                                    // One question: the extensions its titles come from, from the lists it uses.
                                    nav.sheet = Sheet(tr("Install the sources it needs?"),
                                        tr("Your CloudStream backup uses sources that aren't installed here yet: {1}", plan.install.joinToString(", ") { it.second.name }),
                                        listOf(tr("Install and import") to { finish(true) }, tr("Import without them") to { finish(false) }))
                                }
                            }
                        }
                        if (!picking) store.notice = tr("This device has nothing to choose a file with")
                    } }
                    item(contentType = SettingRow) { Pick(tr("Import from Mihon"), false, modifier = mark("mihon"), note = tr("Your manga library, its categories and chapters read, from a backup of Mihon or an app made from it. Make one in Mihon: Settings, Data and storage, Create backup")) {
                        opened = "mihon"
                        val picking = store.platform.pickBytes(setOf(".tachibk", ".proto.gz")) { bytes ->
                            store.notice = tr("Importing…")
                            scope.launch {
                                val plan = store.planMihon(bytes)
                                if (plan == null) { store.notice = null; nav.sheet = Sheet(tr("Import from Mihon"), tr("That isn't a Mihon backup"), listOf(tr("Done") to {})); return@launch }
                                fun finish(install: Boolean) = scope.launch {
                                    if (install) store.installAll(plan.install)
                                    store.notice = tr("Importing…")
                                    val said = store.importMihon(plan)
                                    store.notice = null
                                    nav.sheet = Sheet(tr("Import from Mihon"), said, listOf(tr("Done") to {}))
                                }
                                if (plan.install.isEmpty()) finish(false)
                                else {
                                    store.notice = null
                                    nav.sheet = Sheet(tr("Install the sources it needs?"),
                                        tr("Your Mihon backup uses sources that aren't installed here yet: {1}", plan.install.joinToString(", ") { it.second.name.removePrefix("Tachiyomi: ") }),
                                        listOf(tr("Install and import") to { finish(true) }, tr("Import without them") to { finish(false) }))
                                }
                            }
                        }
                        if (!picking) store.notice = tr("This device has nothing to choose a file with")
                    } }
            }
            Part.Appearance -> {
                    heading(tr("Design"))
                    choice(tr("Design"), Design.entries, p.design, { it.label }, Modifier.focusRequester(first), about = tr("Cinema has rounder posters, a floating banner, a tab bar that names the open tab, and settings in capsules. Colours stay as chosen.")) { x -> store.setPrefs { it.copy(design = x) } }
                    heading(tr("Colours"))
                    choice(tr("Theme"), Room.entries, p.room, { it.label }) { x -> store.setPrefs { it.copy(room = x, accent = if (x == Room.Pink && it.accent == Accent.Lime) Accent.Pink else it.accent) } }
                    choice(tr("Colour"), Accent.entries, p.accent, { it.label }) { x -> store.setPrefs { it.copy(accent = x) } }
                    // Now Playing's look: the cover edge to edge, or a hologram (in the theme's colours) around it, moving with the music.
                    choice(tr("Music player"), listOf<HoloStyle?>(null) + HoloStyle.entries, if (p.hologram) HoloStyle.of(p.hologramStyle) else null,
                        { it?.let { h -> tr("Hologram: {1}", h.label) } ?: tr("Cover, edge to edge") }, about = tr("Its colours are the theme's")) { x ->
                        store.setPrefs { if (x == null) it.copy(hologram = false) else it.copy(hologram = true, hologramStyle = x.key) }
                    }
                    heading(tr("Language"))
                    choice(tr("Language"), listOf(null) + appLanguages.keys, p.language, key = "language", label = { c -> c?.let { appLanguages[it] } ?: tr("As this device") }) { x -> store.setPrefs { it.copy(language = x) } }
                    switch(tr("Categories in this language"), p.sayLabels, tr("The rows, categories and filters of sources. Off is as they write them")) { it.copy(sayLabels = !it.sayLabels) }
                    heading(tr("Home and titles"))
                    // The bar's own page: where the app starts, how the bar looks, and which tabs are in it.
                    item(contentType = SettingRow) { Pick(tr("Navigation bar"), false, value = p.tabs(store.platform.mobile).filter { it != Tab.Settings }.joinToString(", ") { it.label }, modifier = mark("tabs")) { opened = "tabs"; nav.push(Screen.Setting(Part.Tabs)) } }
                    // Its own page, as the bar's: what a title's page does.
                    item(contentType = SettingRow) { Pick(tr("Title page"), false, value = if (p.heroTrailers) tr("Trailers on") else tr("Trailers off"), modifier = mark("title page")) { opened = "title page"; nav.push(Screen.Setting(Part.TitlePage)) } }
                    choice(tr("Titles"), Names.entries, p.names, { it.label }) { x -> store.setPrefs { it.copy(names = x) } }
                    choice(tr("Keep watching"), WatchCards.entries, p.cards(store.platform), { it.label }) { x -> store.setPrefs { it.copy(watchCards = x) } }
                    choice(tr("Poster size"), posterSizes, p.posterSize, { tr("{1}%", it) }, about = tr("On this device. A source can have its own: hold it where sources are chosen")) { x -> store.setPrefs { it.copy(posterSize = x) } }
                    switch(tr("Tags on posters"), p.tags, tr("HD, 4K, CAM, DUB and SUB, where the source tells")) { it.copy(tags = !it.tags) }
                    switch(tr("Banner"), p.banner, tr("The large pictures at the top of the home screen")) { it.copy(banner = !it.banner) }
                    heading(tr("This device"))
                    choice(tr("Graphics"), Graphics.entries, p.graphics, { it.label }, about = tr("Lighter leaves out fades and moving backgrounds, for slow boxes.")) { x -> store.setPrefs { it.copy(graphics = x) } }
                    if (!store.platform.hasWindow) switch(tr("Hide the status bar"), p.hideStatusBar, tr("The time, battery and signal at the top")) { it.copy(hideStatusBar = !it.hideStatusBar) }
                    if (store.platform.hasWindow) switch(tr("Full screen"), p.fullScreen) { it.copy(fullScreen = !it.fullScreen) }
                    if (store.platform.hasWindow) switch(tr("Always show scroll bars"), p.scrollBars, tr("Off, they show only while you scroll or the mouse is near")) { it.copy(scrollBars = !it.scrollBars) }
            }
            Part.TitlePage -> {
                    heading(tr("Trailers"))
                    switch(tr("Trailer in the picture"), p.heroTrailers, tr("A title's trailer plays in the picture at the top of its page, where one is found. Not on mobile data"), Modifier.focusRequester(first)) { it.copy(heroTrailers = !it.heroTrailers) }
                    if (p.heroTrailers) {
                        switch(tr("Start with sound"), p.trailerSound, tr("Its speaker button still turns the sound off")) { it.copy(trailerSound = !it.trailerSound) }
                        choice(tr("Wait before it starts"), listOf(0, 1, 2, 3, 5, 10), p.trailerWait, { if (it == 0) tr("Right away") else if (it == 1) tr("1 second") else tr("{1} seconds", it) },
                            about = tr("How long after the page opens the trailer begins")) { x -> store.setPrefs { it.copy(trailerWait = x) } }
                    }
            }
            Part.Tabs -> {
                    val mobile = store.platform.mobile; val phone = !wide && !store.platform.isTv && !store.platform.hasWindow
                    choice(tr("Start on"), p.tabs(mobile).filter { it != Tab.Settings }, p.start.takeIf { it in p.tabs(mobile) } ?: Tab.Home, { it.label }, Modifier.focusRequester(first)) { x -> store.setPrefs { it.copy(start = x) } }
                    if (phone) choice(tr("Style"), Dock.entries, p.dock, { it.label }, about = tr("Adaptive gets small while you scroll down and grows back when you scroll up.")) { x -> store.setPrefs { it.copy(dock = x) } }
                    if (phone && p.dock != Dock.Adaptive) switch(tr("Hide while scrolling"), p.dockHides) { it.copy(dockHides = !it.dockHides) }
                    // One switch a tab, by its own name; what always stays, said once below them.
                    for (t in Tab.entries.filter { it.optional(mobile) }) switch(t.label, t !in p.hiddenTabs) { it.copy(hiddenTabs = if (t in it.hiddenTabs) it.hiddenTabs - t else it.hiddenTabs + t) }
                    // The categories on Home's button, as its Edit puts them away; one always stays.
                    for (m in Media.entries) switch(m.label, m in p.mediaShown(), tr("A category on Home's button")) { x ->
                        val on = m in x.mediaShown()
                        if (on && x.mediaShown().size == 1) x else x.copy(hiddenMedia = if (on) x.hiddenMedia + m else x.hiddenMedia - m, hiddenTabs = if (m == Media.Music && !on) x.hiddenTabs - Tab.Music else x.hiddenTabs)
                    }
                    aside(if (mobile) tr("Home, Search, Library and Settings are always there") else tr("Home, Library and Settings are always there"))
            }
            // As the reader's own panel sets them, for every title (a title's own way of reading is set in the reader).
            Part.Manga -> { mangaLook(store, nav, null, true, null, Modifier.focusRequester(first)); aside(tr("A title's own way of reading, from the right or as a long strip, is set in the reader")) }
            Part.Novels -> {
                    // As the reader's own Text sets them: here for every novel at once.
                    choice(tr("Text size"), listOf(14, 16, 17, 18, 19, 20, 22, 24, 26, 28, 32), p.bookSize, { "$it" }, Modifier.focusRequester(first)) { x -> store.setPrefs { it.copy(bookSize = x) } }
                    choice(tr("Line spacing"), listOf(1.3f, 1.5f, 1.7f, 1.9f, 2.1f, 2.4f), p.bookLines, { MangaParts.number((it * 10 + .5f).toInt() / 10.0) }) { x -> store.setPrefs { it.copy(bookLines = x) } }
                    choice(tr("Paper"), Paper.entries, p.paper, { it.label }) { x -> store.setPrefs { it.copy(paper = x) } }
                    choice(tr("Letters"), listOf(true, false), p.bookSerif, { if (it) Letters.Serif.label else Letters.Plain.label }) { x -> store.setPrefs { it.copy(bookSerif = x) } }
                    if (wide) choice(tr("Column width"), listOf(480, 560, 680, 800, 960, 1200), p.bookWide, { "$it" }) { x -> store.setPrefs { it.copy(bookWide = x) } }
                    choice(tr("Tint"), PageTint.entries, p.bookTint, { it.label }, about = tr("A colour over the pages, as a night light")) { x -> store.setPrefs { it.copy(bookTint = x) } }
                    if (p.bookTint != PageTint.None) item(contentType = SettingRow) { NumberDial(tr("Tint strength"), p.bookTintStrength, 10..80, 10) { v -> store.setPrefs { it.copy(bookTintStrength = v) } } }
                    heading(tr("While reading"))
                    item(contentType = SettingRow) { NumberDial(tr("Speed of scrolling by itself"), p.bookSpeed, 1..10, 1, { "$it" }) { v -> store.setPrefs { it.copy(bookSpeed = v) } } }
                    switch(tr("Keep the screen on"), p.bookAwake) { it.copy(bookAwake = !it.bookAwake) }
                    if (store.platform.volumeKeys) {
                        switch(tr("Volume keys turn pages"), p.bookVolumeKeys, tr("Down for the next page")) { it.copy(bookVolumeKeys = !it.bookVolumeKeys) }
                        if (p.bookVolumeKeys) switch(tr("The other way round"), p.bookVolumeInverted, tr("Up for the next page")) { it.copy(bookVolumeInverted = !it.bookVolumeInverted) }
                    }
                    aside(tr("Scrolling by itself is turned on in the reader, under Text"))
                    heading(tr("Read aloud"))
                    val voice = store.voice
                    if (voice == null) aside(tr("This device has no voice to read with"))
                    else {
                        // Asked first: what is read goes to Microsoft.
                        if (voice.canGoOnline) item(contentType = SettingRow) { Pick(tr("Online voices"), p.onlineVoices, value = if (p.onlineVoices) tr("On") else tr("Off"), note = tr("Natural voices in every language, a woman's and a man's, from Microsoft"), modifier = mark("online")) {
                            opened = "online"
                            if (p.onlineVoices) store.setPrefs { it.copy(onlineVoices = false) }
                            else nav.sheet = Sheet(tr("Use online voices?"), tr("What is read aloud is sent to Microsoft, which turns it into speech, as Edge's Read aloud does. It needs a connection; without one, this device's own voice reads."),
                                listOf(tr("Leave it off") to {}, tr("Turn on") to { store.setPrefs { it.copy(onlineVoices = true) } }))
                        } }
                        val rates = listOf(.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
                        choice(tr("Speed"), rates, p.bookRate, ::speedLabel) { x -> store.setPrefs { it.copy(bookRate = x) } }
                        // A voice for each language novels are read in here: the app's, and those of the novel sources added.
                        item(contentType = SettingRow) {
                            val all by produceState(emptyList<VoiceChoice>(), voice, store.prefs.onlineVoices) { value = runCatching { voice.voices() }.getOrDefault(emptyList()) }
                            val langs = (listOf(store.platform.language) + store.homeSources.filter { it.novel }.mapNotNull { it.lang })
                                .map { it.substringBefore('-').lowercase() }.distinct().filter { l -> voicesFor(all, l, store.platform.language).isNotEmpty() }
                            Column {
                                for (l in langs) {
                                    val mine = voicesFor(all, l, store.platform.language)
                                    val chosen = voiceFor(all, p.bookVoices[l], l, store.platform.language)
                                    val label = mine.firstOrNull { it.id == chosen }?.let(::voiceLabel) ?: tr("The system's")
                                    Pick(tr("Voice") + "  ·  " + languageName(l), false, value = label, modifier = mark("voice $l")) {
                                        opened = "voice $l"
                                        chooseVoice(store, nav, voice, l, all, reading = false) {}
                                    }
                                }
                            }
                        }
                        aside(tr("A voice chosen is heard at once, and kept for every novel in its language."), top = 10.dp)
                    }
            }
            Part.Downloads -> {
                    switch(tr("Only over Wi-Fi"), p.downloadWifi, tr("Not over mobile data, or a connection that counts it"), Modifier.focusRequester(first)) { it.copy(downloadWifi = !it.downloadWifi) }
                    choice(tr("Size"), listOf(0, 1080, 720, 480), p.downloadSize, ::sizeName, about = tr("What is chosen to begin with. It is asked each time.")) { x -> store.setPrefs { it.copy(downloadSize = x) } }
                    choice(tr("At once"), listOf(1, 2, 3, 4), p.downloadsAtOnce, { "$it" }) { x -> store.setPrefs { it.copy(downloadsAtOnce = x) }; store.downloads.pump() }
                    switch(tr("Remove what is watched"), p.downloadsGo, tr("As the next episode begins, or at its end")) { it.copy(downloadsGo = !it.downloadsGo) }
                    val places = store.platform.places()
                    val here = places.firstOrNull { it.path == p.downloadPlace } ?: places.firstOrNull()
                    fun keepIn(x: KeepPlace) { store.platform.mayKeep(x); store.setPrefs { it.copy(downloadPlace = x.path) } }
                    // A computer: its folders (Downloads, Videos or Movies), one of the person's own, and where it is, to be opened.
                    fun other() = store.platform.pickFolder { x -> if (x == null) store.notice = tr("The folder can't be written to") else keepIn(x) }
                    val keep = if (store.platform.canPickFolder) tr("Keep them in") else tr("Keep them on")
                    if (here != null && (places.size > 1 || store.platform.canPickFolder)) item(contentType = SettingRow) {
                        Pick(keep, false, value = here.label, modifier = mark("place")) {
                            opened = "place"
                            nav.sheet = Sheet(keep, tr("For those begun from now on."), places.map { x -> (x.label + "  ·  " + sizeText(store.platform.freeBytes(x.path))) to { keepIn(x) } } + listOfNotNull(if (store.platform.canPickFolder) tr("Choose another folder") to { other(); Unit } else null), places.indexOf(here).coerceAtLeast(0))
                        }
                    }
                    if (here != null && store.platform.canPickFolder) item(contentType = SettingRow) { Pick(tr("Open the folder"), false, note = here.path, icon = Icons.forward, modifier = mark("open place")) { opened = "open place"; store.platform.showFolder(here.path) } }
                    item(contentType = SettingRow) { Pick(tr("See what is downloaded"), false, icon = Icons.forward) { nav.stack.clear(); nav.showDownloads() } }
            }
            Part.Services -> {
                    heading(tr("Subtitles"))
                    item(contentType = SettingRow) { Pick(tr("Find online"), false, value = tr("Always on"), note = tr("By title, season and episode. Needs no key"), modifier = Modifier.focusRequester(first)) {} }
                    aside(tr("More places to look, with a key of your own. Keys stay on your devices."), top = 14.dp)
                    for (x in SubtitlePlace.entries) if (x != SubtitlePlace.Tmdb && x != SubtitlePlace.IntroDb && x.debrid == null) item(contentType = SettingRow) { val on = x.key(store.saved.keys).isNotEmpty(); Pick(x.label, on, value = if (on) tr("On") else tr("Off"), note = x.note, icon = Icons.forward, modifier = mark(x.label)) { opened = x.label; place = x } }
                    heading(tr("Films and shows"))
                    item(contentType = SettingRow) { val x = SubtitlePlace.Tmdb; val own = store.saved.keys.tmdb.isNotEmpty(); Pick(x.label, own, value = if (own) tr("Your key") else if (TrackerIds.tmdb.isNotEmpty()) tr("Built in") else tr("Needs a key"), note = tr("For Explore. A key of your own takes the place of the one built in"), icon = Icons.forward, modifier = mark(x.label)) { opened = x.label; place = x } }
                    heading(tr("Torrents"))
                    if (store.platform.torrents) item(contentType = SettingRow) { Pick(tr("Play with peers"), p.torrents, value = if (p.torrents) tr("On") else tr("Off"), note = tr("Through a torrent server on this device"), modifier = mark("peers")) {
                        opened = "peers"
                        if (p.torrents) store.setPrefs { it.copy(torrents = false) }
                        else nav.sheet = Sheet(tr("Play torrents with peers?"), tr("While a torrent plays, this device downloads it from other people and shares the parts it has with them, and they see its address. Where that is against the law or your network's rules, leave it off."), listOf(tr("Leave it off") to {}, tr("Turn on") to { store.setPrefs { it.copy(torrents = true) } }))
                    } }
                    else aside(tr("This device plays torrents only through a debrid service"))
                    aside(tr("A debrid service, with a key of your own, plays the torrents it holds at once, without peers."), top = 14.dp)
                    for (x in SubtitlePlace.entries) if (x.debrid != null) item(contentType = SettingRow) { val on = x.key(store.saved.keys).isNotEmpty(); Pick(x.label, on, value = if (on) tr("On") else tr("Off"), note = x.note, icon = Icons.forward, modifier = mark(x.label)) { opened = x.label; place = x } }
                    heading(tr("Skip times"))
                    item(contentType = SettingRow) { val x = SubtitlePlace.IntroDb; val own = store.saved.keys.introDb.isNotEmpty(); Pick(x.label, own, value = if (own) tr("Your key") else tr("CineXDR+'s key"), note = x.note, icon = Icons.forward, modifier = mark(x.label)) { opened = x.label; place = x } }
            }
            Part.Network -> {
                    if (store.platform.hasDns) {
                        choice(tr("Secure DNS"), Resolver.entries, p.dns, { it.label }, Modifier.focusRequester(first), tr("Looks addresses up over https, where a network blocks sites by name. Whoever you choose sees the names of the sites you reach.")) { x -> store.setPrefs { it.copy(dns = x) } }
                        if (p.dns == Resolver.Custom) item {
                            val url = remember { TextFieldState(p.dnsUrl) }
                            Row(Modifier.padding(6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                                Field(url, "https://…/dns-query", Modifier.weight(1f), ImeAction.Done) { save(url) }
                                Button(tr("Use"), null, Look.Primary) { save(url) }
                            }
                        }
                    }
                    if (store.platform.hasProxy) {
                        heading(tr("HTTP proxy"))
                        item {
                            val at = remember { TextFieldState(p.proxy) }
                            Row(Modifier.padding(6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                                Field(at, "127.0.0.1:10000", Modifier.weight(1f), ImeAction.Done, onClear = { at.clearText(); useProxy(at) }) { useProxy(at) }
                                Button(tr("Use"), null, Look.Primary) { useProxy(at) }
                            }
                        }
                        aside(tr("What the app fetches and plays goes through it: wireproxy's, a VPN's or your network's. This device and your home network are reached without it. Empty for none."))
                    }
                    item(contentType = SettingRow) { Pick(tr("GitHub mirror"), p.mirror, value = if (p.mirror) tr("On") else tr("Off"), note = tr("Lists and extensions by way of jsDelivr, where GitHub is blocked. They can be half a day behind"), modifier = if (store.platform.hasDns) Modifier else Modifier.focusRequester(first)) { store.setPrefs { it.copy(mirror = !it.mirror) } } }
            }
            Part.Advanced -> {
                    item(contentType = SettingRow) { Pick(tr("Logs"), false, note = tr("What the app has said lately, for finding faults"), modifier = Modifier.focusRequester(first)) { nav.push(Screen.Setting(Part.Logs)) } }
                    item(contentType = SettingRow) { Pick(tr("Reset, and keep extensions"), false, note = tr("History, My list and settings go"), modifier = mark("reset")) {
                        opened = "reset"; nav.sheet = Sheet(tr("Reset?"), tr("History, My list and every setting go. Extensions and add-ons stay."), listOf(tr("Keep it") to {}, tr("Reset") to { store.reset(true); Unit }))
                    } }
                    item(contentType = SettingRow) { Pick(tr("Reset everything"), false, note = tr("As on the first day"), modifier = mark("all")) {
                        opened = "all"; nav.sheet = Sheet(tr("Reset everything?"), tr("Extensions and add-ons go too."), listOf(tr("Keep it") to {}, tr("Reset everything") to { store.reset(false); Unit }))
                    } }
            }
            Part.Logs -> {
                    item(contentType = SettingRow) { Pick(tr("Look again"), false, modifier = Modifier.focusRequester(first)) { looks++ } }
                    if (lines != null && lines!!.isEmpty()) item { Txt(tr("Nothing yet."), type.body, Modifier.padding(start = 6.dp, top = 6.dp)) }
                    // The newest first; each can be focused, so a remote can move through them.
                    items(lines.orEmpty().size) { i -> val l = lines!![lines!!.lastIndex - i]; Box(Modifier.fillMaxWidth().pressable(8.dp) {}.padding(vertical = 2.dp)) { Txt(l, type.small, maxLines = 4) } }
            }
            Part.Licences -> {
                    items(licences.size, contentType = { SettingRow }) { i -> val (name, l) = licences[i]; Pick(name, false, value = l.takeIf { it.length <= 16 }, note = l.takeIf { it.length > 16 }, modifier = if (i == 0) Modifier.focusRequester(first) else Modifier) {} }
            }
        }
    } } }
        place?.let { ServicePanel(it) { place = null; nav.closedSheet++ } }
    }
}

enum class SubtitlePlace(val label: String, val id: String, val more: String, val page: String) {
    OpenSubtitles("OpenSubtitles", "os", "The largest. A name and password raise how many a day", "https://www.opensubtitles.com/en/consumers"),
    SubDL("SubDL", "subdl", "Films and series", "https://subdl.com/panel/api"),
    SubSource("SubSource", "subsource", "Films and series", "https://subsource.net/api-docs"),
    Tmdb("TMDB", "tmdb", "Films and shows in Explore, and some Nuvio scrapers. An API key is free", "https://www.themoviedb.org/settings/api"),
    RealDebrid("Real-Debrid", "rd", "Torrents it holds play at once, as plain links", "https://real-debrid.com/apitoken"),
    AllDebrid("AllDebrid", "ad", "Torrents it holds play at once, as plain links", "https://alldebrid.com/apikeys"),
    TorBox("TorBox", "torbox", "Torrents it holds play at once, as plain links", "https://torbox.app/settings"),
    IntroDb("IntroDB", "introdb", "Skip times you send go in your name. Without a key they go as CineXDR+'s", "https://introdb.app/account");
    val note get() = tr(more)
    val debrid get() = Debrid.entries.firstOrNull { it.id == id }
    fun key(k: Keys) = when (this) { OpenSubtitles -> k.osKey; SubDL -> k.subdl; SubSource -> k.subsource; Tmdb -> k.tmdb; RealDebrid -> k.rd; AllDebrid -> k.ad; TorBox -> k.torbox; IntroDb -> k.introDb }
}

/** One service: its key, whether it works, and where a key comes from. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BoxScope.ServicePanel(x: SubtitlePlace, onClose: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val k = store.saved.keys
    val fields = remember { if (x == SubtitlePlace.OpenSubtitles) listOf(TextFieldState(k.osKey), TextFieldState(k.osName), TextFieldState(k.osPassword)) else listOf(TextFieldState(x.key(k))) }
    val hints = listOf(tr("Key"), tr("Name (not needed)"), tr("Password (not needed)"))
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    var busy by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    if (!store.platform.hasTouch) LaunchedEffect(Unit) { first.take() }
    store.platform.BackHandler(true, onClose)
    fun put(v: List<String>) = store.setKeys { when (x) { SubtitlePlace.OpenSubtitles -> it.copy(osKey = v[0], osName = v[1], osPassword = v[2]); SubtitlePlace.SubDL -> it.copy(subdl = v[0]); SubtitlePlace.SubSource -> it.copy(subsource = v[0]); SubtitlePlace.Tmdb -> it.copy(tmdb = v[0]); SubtitlePlace.RealDebrid -> it.copy(rd = v[0]); SubtitlePlace.AllDebrid -> it.copy(ad = v[0]); SubtitlePlace.TorBox -> it.copy(torbox = v[0]); SubtitlePlace.IntroDb -> it.copy(introDb = v[0]) } }
    fun save() {
        val v = fields.map { it.text.toString().trim() }
        if (v[0].isEmpty()) { said = false to tr("It needs a key"); return }
        put(v)
        if (!busy) scope.launch { busy = true; said = null; try { val wrong = x.debrid.let { d -> if (d != null) store.torrents.check(d, v[0]) else store.services.check(x.id) }; said = if (wrong == null) true to tr("{1} works", x.label) else false to wrong } finally { busy = false } }
    }
    Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xB3000000)).clickable(null, null) { onClose() }.focusProperties { canFocus = false })
    Row(Modifier.align(Alignment.Center).imePadding().padding(16.dp).widthIn(max = 680.dp).background(Ink.panel, RoundedCornerShape(26.dp)).clickable(null, null) {}.focusProperties { canFocus = false }.padding(26.dp), Arrangement.spacedBy(28.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f).then(if (store.platform.hasTouch) Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()) else Modifier).focusProperties { canFocus = true }.keepsFocus(), Arrangement.spacedBy(10.dp)) {
            Txt(x.label, type.title)
            Txt(x.note, type.small, Modifier.padding(bottom = 8.dp), 2)
            fields.forEachIndexed { i, t -> Field(t, hints[i], (if (i == 0) Modifier.focusRequester(first) else Modifier).fillMaxWidth(), ImeAction.Done, hidden = i == 2, ground = Ink.base) { save() } }
            said.let { s -> if (busy) Txt(tr("Checking"), type.small.copy(color = Ink.pandan), maxLines = 2) else if (s != null) Said(s.second, s.first) else Txt(" ", type.small) }
            if (!wide) Button(tr("Get a key")) { store.platform.openPage(x.page) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(tr("Save and check"), look = Look.Primary) { save() }
                if (x.key(k).isNotEmpty()) Button(tr("Take it out"), look = Look.Quiet) { put(listOf("", "", "")); fields.forEach { f -> f.edit { replace(0, length, "") } }; said = null; first.requestFocus() }
                Button(tr("Close"), look = Look.Quiet, onClick = onClose)
            }
        }
        if (wide) Column(Modifier.width(176.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
            // Where pages open here (not a television), the code and the address open it too.
            val opens = !store.platform.isTv
            val open = if (opens) Modifier.pointerHoverIcon(PointerIcon.Hand).clickable { store.platform.openPage(x.page) } else Modifier
            QrPicture(x.page, 164.dp, open)
            Txt(tr("Get a key with your phone"), type.label.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center), maxLines = 2)
            Txt(x.page.removePrefix("https://").removePrefix("www."), type.small.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center).let { if (opens) it.copy(color = Ink.pandan, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline) else it }, Modifier.focusProperties { canFocus = false }.then(open), 2)
        }
    }
}


/** Keep log rows outside grouped settings so even a large snapshot is rendered lazily. */
@Composable
private fun AndroidLogsPage(nav: Nav) {
    val store = LocalStore.current
    val type = LocalType.current
    val edge = if (LocalWide.current) 28.dp else 20.dp
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    val list = rememberLazyListState()
    var revision by remember { mutableIntStateOf(0) }
    var lines by remember { mutableStateOf<List<String>?>(null) }
    var sharing by remember { mutableStateOf(false) }
    var youtube by remember { mutableStateOf(false) }
    val visible = remember(lines, youtube) {
        if (youtube) lines?.filter { "CineXDR-YT" in it } else lines
    }
    LaunchedEffect(revision) {
        lines = null
        lines = store.platform.logs()
    }
    LaunchedEffect(youtube, revision) { list.scrollToItem(0) }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) {
        Margins(150.dp, 70.dp) {
            val middle = centred(780.dp, edge)
            LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(list), list,
                contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp)) {
                item { SettingHead(Part.Logs, nav, tr("Recent app activity kept by Android. Review before sharing.")) }
                item {
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(tr("Look again"), Icons.refresh, modifier = Modifier.weight(1f).focusRequester(first), enabled = lines != null) { revision++ }
                        Button(tr("Share logs"), look = Look.Primary, modifier = Modifier.weight(1f), enabled = !visible.isNullOrEmpty() && !sharing) {
                            val snapshot = visible.orEmpty()
                            sharing = true
                            scope.launch {
                                try {
                                    if (!store.platform.shareLogs(snapshot)) store.notice = tr("Couldn't share logs")
                                } finally { sharing = false }
                            }
                        }
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pick(tr("Full logs"), !youtube, modifier = Modifier.weight(1f)) { youtube = false }
                        Pick("YouTube", youtube, modifier = Modifier.weight(1f)) { youtube = true }
                    }
                }
                val rows = visible.orEmpty()
                if (visible == null) item { Busy() }
                else if (rows.isEmpty()) item { Txt(tr("Nothing yet."), type.body) }
                items(rows.size) { i ->
                    val line = rows[rows.lastIndex - i]
                    Box(Modifier.fillMaxWidth().pressable(8.dp) {}.padding(vertical = 5.dp)) {
                        Txt(line, if ("CineXDR-YT" in line) type.small.copy(color = Ink.ivory) else type.small, maxLines = Int.MAX_VALUE)
                    }
                }
            }
        }
    }
}
