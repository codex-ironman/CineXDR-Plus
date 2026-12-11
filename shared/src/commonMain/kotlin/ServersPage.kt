package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** A server that answered on this network. */
class FoundServer(val kind: ServerKind, val name: String, val address: String)

/** The kinds that can be added on this device. */
fun serverKinds(platform: Platform): List<ServerKind> = listOfNotNull(ServerKind.Jellyfin, ServerKind.Emby, ServerKind.Plex, ServerKind.WebDav, ServerKind.Smb.takeIf { platform.share("smb://x", "x", "", "") != null }, ServerKind.Subsonic)

/** A server's name as a source: its own, with a number where another source has it already. */
fun serverName(store: Store, id: String, base: String): String {
    val taken = store.saved.servers.filter { it.id != id }.map { it.name }.toSet() + store.sources.filter { it.server == null }.map { it.name }
    return if (base !in taken) base else (2..99).map { "$base $it" }.first { it !in taken }
}

/** Signs in on plex.tv's page (opened here, or shown to open elsewhere), then keeps each of the account's servers that answers. Gives their names. */
suspend fun signInPlex(store: Store, show: (String?) -> Unit): List<String> {
    val device = store.library.device()
    val pin = plexPin(store.platform, device)
    show(pin.page)
    var token: String? = null; val until = store.platform.now() + 5 * 60_000
    try { while (token == null && store.platform.now() < until) { kotlinx.coroutines.delay(2500); token = plexToken(store.platform, device, pin) } } finally { show(null) }
    if (token == null) throw ServerError(tr("The Plex sign-in wasn't finished. Try again"))
    val found = plexServers(store.platform, device, token) { "plex-" + it.take(16) }
    if (found.isEmpty()) throw ServerError(tr("Your Plex account has no server this device can reach"))
    return found.map { (s, key) -> val named = s.copy(name = serverName(store, s.id, s.name)); store.keepServer(named, key); named.name }
}

/** Signs in or looks, and gives the server to keep with its secret; throws [ServerError] in words. */
suspend fun checkServer(store: Store, kind: ServerKind, id: String, addressIn: String, user: String, password: String, folder: String): Pair<MediaServer, String> {
    val address = serverAddress(addressIn, kind)
    if (address.isEmpty()) throw ServerError(tr("Enter the server's address"))
    fun named(n: String?) = serverName(store, id, n?.trim()?.takeIf { it.isNotEmpty() } ?: address.substringAfter("://").substringBefore('/').substringBefore(':'))
    return when (kind) {
        ServerKind.Jellyfin, ServerKind.Emby -> {
            if (user.isBlank()) throw ServerError(tr("Enter your name on the server"))
            val login = jellyfinSignIn(store.platform, address, user.trim(), password, store.library.device())
            MediaServer(id, kind, named(login.serverName), address, user.trim(), login.userId) to login.token
        }
        ServerKind.WebDav -> {
            if (!address.startsWith("http")) throw ServerError(tr("That isn't an address. It begins with http:// or https://"))
            WebDavFolders(store.platform, address, folder, user.trim(), password).list("")
            MediaServer(id, kind, named(null), address, user.trim(), null, folder.trim().trim('/')) to password
        }
        ServerKind.Smb -> {
            if (folder.isBlank()) throw ServerError(tr("Enter the shared folder, such as Videos"))
            val share = store.platform.share(address, folder.trim(), user.trim(), password) ?: throw ServerError(tr("This kind of server can't be read here yet"))
            share.list("")
            MediaServer(id, kind, named(null), address, user.trim(), null, folder.trim().trim('/')) to password
        }
        ServerKind.Subsonic -> {
            if (user.isBlank()) throw ServerError(tr("Enter your name on the server"))
            try { Subsonic(store.platform, "", address, user.trim(), password, "").check() } catch (e: MusicError) { throw ServerError(e.message.orEmpty()) }
            MediaServer(id, kind, named(null), address, user.trim()) to password
        }
        else -> throw ServerError(tr("This kind of server can't be read here yet"))
    }
}

/** The person's own servers: added, signed in to again, read again, and taken away. */
@Composable
fun ServersPage(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 28.dp else 20.dp
    val scope = rememberCoroutineScope()
    val kinds = remember { serverKinds(store.platform) }
    var kind by remember { mutableStateOf(kinds.first()) }
    var editing by remember { mutableStateOf<MediaServer?>(null) }
    val address = remember { TextFieldState() }; val user = remember { TextFieldState() }; val password = remember { TextFieldState() }; val folder = remember { TextFieldState() }
    var working by remember { mutableStateOf<String?>(null) }
    var said by remember { mutableStateOf<Outcome?>(null) }
    var found by remember { mutableStateOf<List<FoundServer>?>(null) }
    val first = remember { FocusRequester() }; val form = remember { FocusRequester() }
    val list = rememberLazyListState()
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    // The keyboard's Next goes on to the field below.
    val next = { focus.moveFocus(androidx.compose.ui.focus.FocusDirection.Down); Unit }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    fun go(what: String, f: suspend () -> Unit) { if (working == null) scope.launch { working = what; said = null; try { f() } catch (e: CancellationException) { throw e } catch (e: Throwable) { said = bad(e.message ?: tr("That didn't work")) } finally { working = null } } }
    fun clear() { editing = null; listOf(address, user, password, folder).forEach { it.setTextAndPlaceCursorAtEnd("") } }
    fun edit(s: MediaServer) {
        editing = s; kind = s.kind
        address.setTextAndPlaceCursorAtEnd(s.address); user.setTextAndPlaceCursorAtEnd(s.user); password.setTextAndPlaceCursorAtEnd(""); folder.setTextAndPlaceCursorAtEnd(s.path)
        scope.launch { list.animateScrollToItem(list.layoutInfo.totalItemsCount - 1); if (store.platform.keys) form.take() }
    }
    fun add() = go(tr("Signing in")) {
        if (kind == ServerKind.Plex) {
            working = tr("Waiting for Plex")
            val names = signInPlex(store) { page -> if (page == null) { if (nav.link?.second?.contains("plex.tv") == true) nav.link = null } else if (store.platform.isTv || !store.platform.openPage(page)) nav.link = tr("Sign in with Plex") to page }
            clear(); said = good(tr("{1} is added. Choose it as the source on Home", names.joinToString(", "))); return@go
        }
        val was = editing
        val (s, secret) = checkServer(store, kind, was?.id ?: store.library.device().take(4) + store.platform.now().toString(36), address.text.toString(), user.text.toString(), password.text.toString(), folder.text.toString())
        store.keepServer(s, secret)
        clear()
        if (s.kind.files) { working = tr("Reading its folders"); val n = store.library.scan(s) { working = tr("Reading its folders: {1} videos", it) }; store.showHome(); said = good(tr("{1} has {2}", s.name, counted(n, "title"))); return@go }
        said = good(if (was != null) tr("{1} is signed in again", s.name) else tr("{1} is added. Choose it as the source on Home", s.name))
    }
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { Margins(150.dp, 110.dp) { val middle = centred(780.dp, edge); LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(list), list, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp)) { grouped(10.dp) {
        fun head(name: String) = heading(name)
        item { SettingHead(Part.Servers, nav, tr("Play your own collection: from a Jellyfin, Emby or Plex server, or from folders shared on your NAS.")) }
        said?.let { s -> item { Said(s) } }
        val servers = store.saved.servers
        if (servers.isNotEmpty()) head(tr("Your servers"))
        // A card each, two side by side where there is room.
        servers.chunked(if (wide) 2 else 1).forEachIndexed { i, row -> item(key = "servers $i") { Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) { for (s in row) {
            Row(Modifier.weight(1f).then(if (s == servers.first()) Modifier.focusRequester(first) else Modifier).pressable(18.dp) {
                nav.sheet = Sheet(s.name, s.address, listOfNotNull(
                    if (s.kind.music) tr("Open it in Music") to { store.music.open(s); nav.stack.clear(); nav.tab = Tab.Home }
                    else tr("Open it on Home") to { store.choose(store.library.sources().first { it.server == s.id }); nav.stack.clear(); nav.tab = Tab.Home },
                    if (s.kind.files) tr("Read its folders again") to { go(tr("Reading its folders")) { val n = store.library.scan(s) { working = tr("Reading its folders: {1} videos", it) }; store.showHome(); said = good(tr("{1} has {2}", s.name, counted(n, "title"))) } } else null,
                    tr("Sign in again") to { edit(s) },
                    tr("Remove it") to { store.removeServer(s); Unit },
                ))
            }.background(Ink.raised, RoundedCornerShape(18.dp)).padding(14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                KindMark(s.kind, 42.dp)
                Column(Modifier.weight(1f)) {
                    Txt(s.name, type.label); Txt(s.address.substringAfter("://") + s.path.takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty(), type.small, Modifier.padding(top = 2.dp))
                    // Its kind: beside it where there is room, under it on a phone.
                    if (!wide) Txt(s.kind.label, type.small.copy(color = Ink.mute), Modifier.padding(top = 2.dp))
                }
                if (wide) ValuePill(s.kind.label, false)
            }
        }; if (row.size == 1 && wide) Spacer(Modifier.weight(1f)) } } }
        head(if (editing != null) tr("Sign in to {1} again", editing!!.name) else tr("Add a server"))
        // The kinds as tiles: three to a row on a phone, all in one where there is room.
        kinds.chunked(if (wide) kinds.size else 3).forEachIndexed { i, row -> item(key = "kinds $i") { Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
            for (k in row) { val on = k == kind; val shape = RoundedCornerShape(16.dp)
                Column(Modifier.weight(1f).fillMaxHeight().then(if (servers.isEmpty() && k == kinds.first()) Modifier.focusRequester(first) else Modifier).pressable(16.dp) { kind = k; said = null }
                    .background(Ink.raised, shape).then(if (on) Modifier.border(1.5.dp, Ink.pandan, shape) else Modifier).padding(horizontal = 6.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                    KindMark(k, 34.dp)
                    Txt(k.label, type.small.copy(color = if (on) Ink.ivory else Ink.mute, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center), maxLines = 2)
                }
            }
            repeat((if (wide) kinds.size else 3) - row.size) { Spacer(Modifier.weight(1f)) }
        } } }
        // What to type for it, its fields and its buttons: one card.
        item(key = "form") { Column(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(20.dp)).padding(16.dp), Arrangement.spacedBy(10.dp)) {
            Txt(when (kind) {
                ServerKind.Jellyfin, ServerKind.Emby -> tr("Its address, as in its own app: often http://192.168.1.10:8096. Then your name and password on it.")
                ServerKind.Plex -> tr("Sign in with your Plex account. Your servers are found by themselves.")
                ServerKind.WebDav -> tr("Your NAS's WebDAV address, such as http://192.168.1.10:5005, then the folder with your videos. The app names them from their files.")
                ServerKind.Smb -> tr("Your NAS's name or address, such as 192.168.1.10, and the shared folder with your videos (Videos, or Videos/Films). The app names them from their files.")
                ServerKind.Subsonic -> tr("Your music server's address (Navidrome, Airsonic, Gonic or another Subsonic server), such as http://192.168.1.10:4533. Then your name and password on it. Its music is under Music.")
            }, type.small, Modifier.padding(start = 2.dp, bottom = 2.dp), maxLines = 4)
            if (kind != ServerKind.Plex) {
                Field(address, if (kind == ServerKind.Smb) tr("NAS name or address") else tr("Address"), Modifier.fillMaxWidth().focusRequester(form), ImeAction.Next, ground = Ink.base) { next() }
                if (kind.files) Field(folder, tr("Folder"), Modifier.fillMaxWidth(), ImeAction.Next, ground = Ink.base) { next() }
                val name = @Composable { m: Modifier -> Field(user, tr("Name"), m, ImeAction.Next, ground = Ink.base) { next() } }
                val pass = @Composable { m: Modifier -> Field(password, tr("Password"), m, ImeAction.Done, hidden = true, ground = Ink.base) { add() } }
                if (wide) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) { name(Modifier.weight(1f)); pass(Modifier.weight(1f)) } else { name(Modifier.fillMaxWidth()); pass(Modifier.fillMaxWidth()) }
            }
            Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Button(working ?: if (kind == ServerKind.Plex) tr("Sign in with Plex") else if (editing != null) tr("Sign in") else tr("Add"), null, Look.Primary) { add() }
                if (editing != null) Button(tr("Cancel")) { clear() }
                else if (kind == ServerKind.Jellyfin || kind == ServerKind.Emby) Button(tr("Look on this network"), Icons.search) {
                    go(tr("Looking")) { found = store.platform.findServers().filter { it.kind == ServerKind.Jellyfin || it.kind == ServerKind.Emby }; if (found.isNullOrEmpty()) said = bad(tr("No server answered. Type its address instead")) }
                }
            }
        } }
        found?.let { f -> items(f, key = { "found " + it.address }, contentType = { SettingRow }) { s -> Pick(s.name, false, value = s.kind.label, note = s.address) { kind = s.kind; address.setTextAndPlaceCursorAtEnd(s.address); found = null; scope.launch { if (store.platform.keys) form.take() } } } }
    } } } }
}

/** A kind of server at a glance: the first letter of a brand in its colour, or a picture for the rest. */
@Composable
private fun KindMark(kind: ServerKind, size: Dp) {
    val hue = when (kind) { ServerKind.Jellyfin -> Hue.violet; ServerKind.Emby -> Hue.green; ServerKind.Plex -> Hue.amber; ServerKind.WebDav -> Hue.blue; ServerKind.Smb -> Hue.teal; ServerKind.Subsonic -> Hue.pink }
    val icon = when (kind) { ServerKind.WebDav -> Icons.cloud; ServerKind.Smb -> Icons.folder; ServerKind.Subsonic -> Icons.sound; else -> null }
    if (icon != null) HueTile(icon, hue, size)
    else Box(Modifier.size(size).background(hue.copy(alpha = if (Ink.light) .14f else .2f), RoundedCornerShape(size * .32f)), Alignment.Center) {
        Txt(kind.label.take(1), LocalType.current.label.copy(color = hue, fontWeight = FontWeight.ExtraBold, fontSize = (size.value * .45f).sp))
    }
}
