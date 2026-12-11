package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import kotlin.math.abs
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

/** Channels of the person's playlists: played as an address is, with what the playlist says to ask with. */
const val LIVE = "live/Playlist"
/** How many channels Live TV's row on Home has while its group has none; View more has them all. */
const val LIVE_ROW = 15
/** Favourites' id among the groups of channels: [Prefs.liveRowFrom]'s "" from before there were groups. */
const val FAVOURITES = ""
/** How long an extension is waited on for its live channels before Live TV goes on without them. */
const val SOURCE_WAIT = 90_000L
internal const val KEPT = "kept:"
/** Playlists' logos are mostly on Wikimedia, which turns away Java's own name for itself: they are asked for by the app's. */
private val logoHeaders = mapOf("User-Agent" to "CineXDR (https://github.com/codex-ironman/cinexdr)")

/** A playlist (.m3u) of live channels: an address, or a file kept here ("kept:" and its name). */
@Serializable @Immutable data class Playlist(val url: String, val name: String) { val kept get() = url.startsWith(KEPT) }

/** A live channel; [feed] is the playlist's address or the source's id it came from, [from] what that is called. */
/** What Live TV's page shows: the playlists and sources (key and name), the groups, and the channels. */
@Immutable class LivePage(val feeds: List<Pair<String, String>>, val groups: List<String>, val shown: List<Channel>)

/** A group of channels the person made, in their order: by title key. */
@Serializable @Immutable data class LiveGroup(val id: String, val name: String, val keys: List<String> = emptyList())

@Serializable @Immutable data class Channel(val title: Title, val group: String = "", val feed: String, val from: String)

private val liveJson = Json { ignoreUnknownKeys = true }

/** A playlist's channels. #EXTINF's tvg-logo and group-title, #EXTGRP, VLC's and Kodi's ways of giving a referer and user agent. */
fun parseM3u(text: String, feed: String, from: String): List<Channel> {
    val out = ArrayList<Channel>()
    var name: String? = null; var logo: String? = null; var group = ""; var headers = LinkedHashMap<String, String>()
    val attr = Regex("([A-Za-z0-9_-]+)=\"([^\"]*)\"")
    for (raw in text.lineSequence()) {
        val line = raw.trim().removePrefix("﻿")
        if (line.isEmpty()) continue
        when {
            line.startsWith("#EXTINF", true) -> {
                val body = line.substringAfter(':')
                // The name is after the first comma that isn't inside quotes.
                var quoted = false; var at = -1
                for (i in body.indices) { val c = body[i]; if (c == '"') quoted = !quoted else if (c == ',' && !quoted) { at = i; break } }
                val attrs = attr.findAll(if (at >= 0) body.substring(0, at) else body).associate { it.groupValues[1].lowercase() to it.groupValues[2].trim() }
                name = (if (at >= 0) body.substring(at + 1) else "").trim().ifEmpty { attrs["tvg-name"] }
                logo = attrs["tvg-logo"]?.takeIf { it.startsWith("http") }
                group = attrs["group-title"]?.substringBefore(';')?.trim().orEmpty()
                attrs["http-referrer"]?.let { headers["Referer"] = it }; attrs["http-user-agent"]?.let { headers["User-Agent"] = it }
            }
            line.startsWith("#EXTGRP:", true) -> if (group.isEmpty()) group = line.substringAfter(':').trim()
            line.startsWith("#EXTVLCOPT:", true) -> {
                val (k, v) = line.substringAfter(':').split('=', limit = 2).let { it[0].trim().lowercase() to it.getOrElse(1) { "" }.trim() }
                if (k == "http-referrer" || k == "http-referer") headers["Referer"] = v else if (k == "http-user-agent") headers["User-Agent"] = v else if (k == "http-origin") headers["Origin"] = v
            }
            line.startsWith("#") -> {}
            else -> {
                // Kodi's: the address, then | and what to ask with.
                val url = line.substringBefore('|')
                line.substringAfter('|', "").split('&').forEach { p -> val kv = p.split('=', limit = 2); if (kv.size == 2 && kv[0].isNotBlank()) headers[kv[0].trim()] = runCatching { decodeAddress(kv[1]) }.getOrDefault(kv[1]) }
                if (Regex("^(https?|rtmp|rtsp|udp)://.+", RegexOption.IGNORE_CASE).matches(url)) {
                    val referer = headers.remove("Referer")
                    val t = Title(name?.ifBlank { null } ?: nameOfAddress(url), directData(url, referer, headers.toMap(), liveKind(url)), LIVE, logo, null, "Live")
                    out += Channel(t, group.takeIf { !it.equals("undefined", true) }.orEmpty(), feed, from)
                }
                name = null; logo = null; group = ""; headers = LinkedHashMap()
            }
        }
    }
    return out.distinctBy { it.title.url }
}

/** Most live channels are HLS, often at an address that doesn't end in .m3u8. */
private fun liveKind(url: String): String? {
    if (streamKindOf(url) != "VIDEO") return null
    val end = url.substringBefore('?').substringBefore('#').substringAfterLast('/').substringAfterLast('.', "").lowercase()
    return if (end in playableEnds) null else "M3U8"
}

/** iptv-org's lists of free channels, one for each country. */
const val IPTV_ORG = "https://iptv-org.github.io/iptv/countries/"
/** A country as iptv-org lists it: its English name, its two letters and its flag. */
@Serializable @Immutable data class Country(val name: String, val code: String, val flag: String = "") { val url get() = IPTV_ORG + code.lowercase() + ".m3u" }

/** A country's name in a language (its code as this app has it), from the system's own names. */
expect fun countryName(code: String, lang: String): String?
/** [code]'s name in the app's language; iptv-org says UK for what the systems know as GB. */
fun countryCalled(code: String, or: String): String = countryName(code.uppercase().let { if (it == "UK") "GB" else it }, Lang.code)?.takeIf { it.isNotBlank() && !it.equals(code, true) } ?: or
/** The country of one of iptv-org's lists, by its address. */
fun iptvCountry(url: String): String? = url.takeIf { it.startsWith(IPTV_ORG) && it.endsWith(".m3u") }?.removePrefix(IPTV_ORG)?.removeSuffix(".m3u")?.takeIf { it.length == 2 }
/** What a playlist is called here: a country's, in the app's language. */
val Playlist.label get() = iptvCountry(url)?.let { countryCalled(it, name) } ?: name
/** A country's flag, from its two letters (iptv-org's UK is GB's flag). */
fun flagOf(code: String): String = code.uppercase().let { if (it == "UK") "GB" else it }.takeIf { it.length == 2 && it.all { c -> c in 'A'..'Z' } }?.let { c ->
    buildString { for (ch in c) { val v = 0x1F1E6 + (ch - 'A') - 0x10000; append((0xD800 + (v shr 10)).toChar()); append((0xDC00 + (v and 0x3FF)).toChar()) } }
}.orEmpty()
/** A playlist's name with its country's flag before it, where it is a country's. */
val Playlist.flagged get() = iptvCountry(url)?.let { (flagOf(it) + "  " + label).trim() } ?: label
/** The country this device is in, in two letters: its time zone's, else its language's (as set); null where neither says. */
fun deviceCountry(): String? = (deviceZone()?.let(::zoneCountry) ?: localeCountry())?.uppercase()?.takeIf { it.length == 2 }
/** The country of the language this device is set to; on many a TV left as it came, English (US) wherever it is. */
expect fun localeCountry(): String?
/** This device's time zone, by its name ("Asia/Singapore"). */
expect fun deviceZone(): String?

/** Live TV: the channels of the playlists and of the sources with live channels, kept for showing at once. */
class LiveTv(private val store: Store) {
    var channels by mutableStateOf<List<Channel>>(emptyList()); private set
    var loading by mutableStateOf(false); private set
    /** What a playlist or source failed with, by its key. */
    val failed: SnapshotStateMap<String, String> = mutableStateMapOf()
    private var job: Job? = null
    private var started = false

    /** Each playlist and source, by key, with its name and whether it is used. */
    val feeds get() = store.saved.playlists.map { it.url to it.name } + store.liveSources.map { it.id to it.name }
    val any get() = store.saved.playlists.isNotEmpty() || store.liveSources.isNotEmpty()
    /** Those of the feeds in use. */
    fun shown(all: List<Channel> = channels): List<Channel> { val off = store.prefs.liveOff; val keys = feeds.map { it.first }.toSet(); return all.filter { it.feed !in off && it.feed in keys } }
    /**
     * Home's row: the group chosen for it (Favourites, unless one of the person's own is), all of it in its order; while
     * that has none of the channels there are, the first [LIVE_ROW] of them all, less those taken out.
     */
    fun row(): List<Channel> {
        // A channel in two playlists is in the row once.
        val all = shown().distinctBy { it.title.key }; val p = store.prefs; val by = all.associateBy { it.title.key }
        val kept = rowGroup(p).keys.mapNotNull { by[it] }
        return if (kept.isNotEmpty()) kept else all.filter { it.title.key !in p.liveHidden }.take(LIVE_ROW)
    }
    /**
     * Favourites: the group that is always there, first. It is what was "kept on Home" before ([Prefs.livePinned]), so a
     * row arranged then is the same, and versions before groups read and sync it as they did.
     */
    fun favourites(p: Prefs = store.prefs) = LiveGroup(FAVOURITES, tr("Favourites"), p.livePinned)
    /** Favourites, then the person's own groups. */
    fun allGroups(p: Prefs = store.prefs) = listOf(favourites(p)) + p.liveGroups
    /** The group Home's row shows: the one chosen, while it is there; else Favourites. */
    fun rowGroup(p: Prefs = store.prefs) = p.liveGroups.firstOrNull { it.id == p.liveRowFrom } ?: favourites(p)
    private fun withKeys(p: Prefs, id: String, keys: List<String>) =
        if (id == FAVOURITES) p.copy(livePinned = keys, liveHidden = p.liveHidden - keys.toSet()) else p.copy(liveGroups = p.liveGroups.map { if (it.id == id) it.copy(keys = keys) else it })
    /** Home's row arranged as [keys]: into the group it shows ([out] taken out of the row, should it show the first of them all). */
    fun arrange(keys: List<String>, out: String? = null) { val id = rowGroup().id; store.setPrefs { p -> withKeys(p, id, keys).let { q -> if (out != null) q.copy(liveHidden = q.liveHidden + out) else q } } }

    /** A new group, holding [c] if there is one; its id. */
    fun newGroup(name: String, c: Channel? = null): String {
        val id = "g" + store.platform.now().toString(36) + (0..999).random()
        store.setPrefs { it.copy(liveGroups = it.liveGroups + LiveGroup(id, name.take(40), listOfNotNull(c?.title?.key))) }
        return id
    }
    fun setGroup(id: String, f: (LiveGroup) -> LiveGroup) = store.setPrefs { p ->
        if (id == FAVOURITES) withKeys(p, id, f(favourites(p)).keys) else p.copy(liveGroups = p.liveGroups.map { if (it.id == id) f(it) else it })
    }
    /** [c] put in group [id] (Favourites too), at its end, or taken out of it. */
    fun toggleIn(id: String, c: Channel) { val k = c.title.key; setGroup(id) { g -> g.copy(keys = if (k in g.keys) g.keys - k else g.keys + k) } }
    /** Gone, and Home's row back to Favourites where it showed it. */
    fun deleteGroup(id: String) { if (id != FAVOURITES) store.setPrefs { p -> p.copy(liveGroups = p.liveGroups.filter { it.id != id }, liveRowFrom = if (p.liveRowFrom == id) FAVOURITES else p.liveRowFrom) } }
    /** What a group can do: show on Home (Favourites, instead of one of the person's own), and theirs be renamed or deleted. */
    fun heldGroup(g: LiveGroup, nav: Nav) {
        val onHome = rowGroup().id == g.id; val mine = g.id != FAVOURITES
        val can = listOfNotNull(
            if (!onHome) tr("Show this group on Home") to { store.setPrefs { it.copy(liveRowFrom = g.id, liveHome = true) } } else if (mine) tr("Show Favourites on Home") to { store.setPrefs { it.copy(liveRowFrom = FAVOURITES) } } else null,
            if (mine) tr("Rename") to { nav.naming = Naming(g.id, group = true) } else null,
            if (mine) tr("Delete") to { nav.sheet = Sheet(tr("Delete {1}?", g.name), tr("Only the group goes. Its channels stay in their playlists."), listOf(tr("Keep it") to {}, tr("Delete it") to { deleteGroup(g.id) })) } else null,
        )
        if (can.isNotEmpty()) nav.sheet = Sheet(g.name, counted(g.keys.size, "channel"), can)
    }

    /**
     * Live TV's page: its playlists and sources, the groups of the one chosen (or of them all), and the channels of the group
     * chosen that have [query] in their name. A source's rows are its own words, said in this language, each once rather than
     * once a channel; a playlist's groups stay as written. Away from the screen's thread: it is over a thousand channels.
     */
    fun page(feed: String?, group: String?, query: String, own: LiveGroup? = null): LivePage {
        val all = shown()
        val names = HashMap<Pair<String, String>, String>()
        fun groupOf(c: Channel) = names.getOrPut(c.feed to c.group) { if (c.title.source == LIVE) c.group.ifEmpty { nameOf(c.feed, c.from) } else said(c.group.ifEmpty { c.from }) }
        val from = LinkedHashMap<String, String>(); for (c in all) from.getOrPut(c.feed) { c.from }
        val mine = if (feed == null) all else all.filter { it.feed == feed }
        // One of the person's own groups: its channels in its order, once each, from whichever playlist.
        val kept = own?.let { g -> val by = all.distinctBy { it.title.key }.associateBy { it.title.key }; g.keys.mapNotNull { by[it] } }
        return LivePage(from.map { (f, by) -> f to flaggedOf(f, by) }, mine.mapTo(LinkedHashSet(), ::groupOf).toList(),
            kept?.filter { query.isEmpty() || it.title.name.contains(query, true) }
                ?: mine.filter { (group == null || groupOf(it) == group) && (query.isEmpty() || it.title.name.contains(query, true)) })
    }

    /** What a playlist or source is called, by its key. */
    fun nameOf(feed: String, or: String = feed) = store.saved.playlists.firstOrNull { it.url == feed }?.label ?: store.liveSources.firstOrNull { it.id == feed }?.name ?: or
    /** The same, with a country's flag before it. */
    fun flaggedOf(feed: String, or: String = feed) = store.saved.playlists.firstOrNull { it.url == feed }?.flagged ?: nameOf(feed, or)

    init {
        // Once the app has started: on a new install, the free channels of the country it is in.
        store.scope.launch { while (!store.ready) delay(200); firstCountry() }
    }
    /**
     * On the first start of a new install (nothing added yet, no history), iptv-org's list for the device's country is added,
     * so Live TV has channels without asking. Done once: a note of it is kept, and an install in use is only noted.
     */
    private suspend fun firstCountry() {
        val note = "live-country.txt"
        if (store.platform.read(note) != null) return
        val s = store.saved
        val used = s.installed.isNotEmpty() || s.addons.isNotEmpty() || s.history.isNotEmpty() || s.library.isNotEmpty() || s.playlists.isNotEmpty() || s.servers.isNotEmpty() || s.repos.isNotEmpty()
        val code = deviceCountry()?.uppercase()?.takeIf { it.length == 2 && it.all { c -> c in 'A'..'Z' } }
        if (used || code == null) { store.platform.write(note, "-"); return }
        val iptv = if (code == "GB") "UK" else code
        val url = IPTV_ORG + iptv.lowercase() + ".m3u"
        val text = try { store.platform.fetch(url) } catch (e: CancellationException) { throw e } catch (t: Throwable) {
            // None for that country: nothing to add. Anything else (no connection): asked again at the next start.
            if ("404" in (t.message ?: "")) store.platform.write(note, code); return
        }
        val found = withContext(Dispatchers.Default) { parseM3u(text, url, countryName(code, "en") ?: code) }
        if (found.isNotEmpty() && store.saved.playlists.none { it.url == url }) { store.setPlaylists { it + Playlist(url, countryName(code, "en") ?: code) }; load() }
        store.platform.write(note, code)
    }

    /** iptv-org's countries, once asked for; kept for the next time. */
    var countries by mutableStateOf<List<Country>>(emptyList()); private set
    suspend fun loadCountries() {
        if (countries.isNotEmpty()) return
        countries = withContext(Dispatchers.Default) { store.platform.read("countries.json")?.let { runCatching { liveJson.decodeFromString<List<Country>>(it) }.getOrNull() }.orEmpty() }
        val text = runCatching { store.platform.fetch("https://iptv-org.github.io/api/countries.json") }.getOrNull() ?: return
        val got = withContext(Dispatchers.Default) { runCatching { liveJson.decodeFromString<List<Country>>(text) }.getOrNull().orEmpty().filter { it.code.length == 2 } }
        if (got.isNotEmpty()) { countries = got; withContext(Dispatchers.Default) { store.platform.write("countries.json", liveJson.encodeToString(got)) } }
    }
    /** A country's free channels, added; what is said is how many, or that it has none. */
    suspend fun addCountry(c: Country): String {
        val said = add(c.url, c.name)
        return if (store.saved.playlists.any { it.url == c.url }) said else tr("No free channels for {1}", countryCalled(c.code, c.name))
    }

    fun start() { if (!started) { started = true; load() } }
    fun load() {
        job?.cancel()
        job = store.scope.launch {
            if (channels.isEmpty()) channels = withContext(Dispatchers.Default) { store.platform.read("live.json")?.let { runCatching { liveJson.decodeFromString<List<Channel>>(it) }.getOrNull() }.orEmpty() }
            val lists = store.saved.playlists; val sources = store.liveSources
            if (lists.isEmpty() && sources.isEmpty()) return@launch
            loading = true
            try {
                // Each shows as it comes, in the order of the feeds: one slow source (an extension that never answers on this
                // device) doesn't keep the playlists' channels back, and is given up on after a while. One that failed keeps what it had.
                val order = (lists.map { it.url } + sources.map { it.id })
                val by = HashMap(channels.filter { it.feed in order }.groupBy { it.feed })
                fun show() { channels = order.flatMap { by[it].orEmpty() } }
                show()
                suspend fun take(key: String, name: String, ask: suspend () -> List<Channel>) {
                    try { by[key] = ask(); failed.remove(key) }
                    catch (e: CancellationException) { currentCoroutineContext().ensureActive(); failed[key] = tr("Could not load {1}", name) }
                    catch (t: Throwable) { failed[key] = t.message ?: tr("Could not load {1}", name) }
                    show()
                }
                coroutineScope {
                    for (p in lists) launch { take(p.url, p.name) { channelsOf(p) } }
                    for (s in sources) launch { take(s.id, s.name) { withTimeout(SOURCE_WAIT) { store.liveChannels(s).map { (g, t) -> Channel(t, g, s.id, s.name) } } } }
                }
                val fresh = channels
                withContext(Dispatchers.Default) { store.platform.write("live.json", liveJson.encodeToString(fresh)) }
            } finally { loading = false }
        }
    }

    private suspend fun channelsOf(p: Playlist): List<Channel> {
        val text = if (p.kept) store.platform.read(p.url.removePrefix(KEPT)) ?: throw EngineError(tr("That isn't a playlist")) else store.platform.fetch(p.url)
        return withContext(Dispatchers.Default) { parseM3u(text, p.url, p.name) }
    }

    /** A playlist by its address: looked at first, kept only where it has channels. */
    suspend fun add(url: String, called: String? = null): String {
        val u = url.trim()
        if (!Regex("^https?://.+", RegexOption.IGNORE_CASE).matches(u)) return tr("That isn't an address. It begins with http:// or https://")
        if (store.saved.playlists.any { it.url == u }) return tr("It's already there")
        val name = called ?: nameOfAddress(u)
        val found = try { channelsOf(Playlist(u, name)) } catch (e: CancellationException) { throw e } catch (t: Throwable) { return t.message ?: tr("That isn't a playlist") }
        if (found.isEmpty()) return tr("That isn't a playlist")
        store.setPlaylists { it + Playlist(u, name) }
        load()
        return counted(found.size, "channel")
    }

    /** A playlist from a file, kept here. */
    suspend fun addFile(text: String): String {
        val name = tr("Playlist") + " " + (store.saved.playlists.count { it.kept } + 1)
        val file = "playlist-${text.hashCode().toUInt().toString(16)}.m3u"
        val found = withContext(Dispatchers.Default) { parseM3u(text, KEPT + file, name) }
        if (found.isEmpty()) return tr("That isn't a playlist")
        if (store.saved.playlists.any { it.url == KEPT + file }) return tr("It's already there")
        store.platform.write(file, text)
        store.setPlaylists { it + Playlist(KEPT + file, name) }
        load()
        return counted(found.size, "channel")
    }

    fun remove(p: Playlist) {
        store.setPlaylists { l -> l.filter { it.url != p.url } }
        channels = channels.filter { it.feed != p.url }; failed.remove(p.url)
        if (p.kept) store.scope.launch { runCatching { store.platform.write(p.url.removePrefix(KEPT), "") } }
    }

    /** What a channel does: a playlist's plays at once, a source's opens its page. */
    fun open(c: Channel, nav: Nav) {
        val t = c.title
        if (t.source == LIVE) nav.push(Screen.Play(t, listOf(Episode(t.name, null, null, t.url, null, null, null)), 0, 0))
        else nav.push(Screen.DetailsOf(t))
    }

    /** Held on Live TV's page: played, in Favourites or out, put in the person's groups. (Home's row is arranged where it is.) */
    fun held(c: Channel, nav: Nav) {
        val fav = c.title.key in store.prefs.livePinned
        nav.sheet = Sheet(c.title.name, nameOf(c.feed, c.from), listOf(
            tr("Play") to { open(c, nav) },
            (if (fav) tr("Remove from Favourites") else tr("Add to Favourites")) to { toggleIn(FAVOURITES, c) },
            tr("Add to a group") to { nav.groupFor = c },
        ))
    }
}

/** A channel: its logo whole on a square, its name below. */
@Composable
fun ChannelTile(c: Channel, size: Dp, modifier: Modifier = Modifier, pinned: Boolean = false, ring: Boolean = false, onFocus: (() -> Unit)? = null, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val type = LocalType.current
    // Round where the person chose it (Settings, Live TV): the logo kept inside the circle, the name under it centred.
    val round = LocalStore.current.prefs.liveRound
    val shape = if (round) CircleShape else RoundedCornerShape(18.dp); val corner = if (round) size / 2 else 18.dp
    // Under the mouse or a remote it grows a little, as a poster does; not the one being moved, which is lifted already.
    val grown = remember { androidx.compose.animation.core.Animatable(0f) }
    Column(modifier.width(size)) {
        Box(Modifier.pressable(corner, onFocus = onFocus, onLong = onLong, grows = !ring, grown = grown, onClick = onClick).size(size).background(Ink.raised, shape).border(if (ring) 2.dp else 1.dp, if (ring) Ink.pandan else Ink.line.copy(alpha = .6f), shape), Alignment.Center) {
            val logo = c.title.poster
            var failed by remember(logo) { mutableStateOf(logo == null) }
            val context = coil3.compose.LocalPlatformContext.current
            val request = remember(logo) { logo?.let { coil3.request.ImageRequest.Builder(context).poster(if (c.title.source == LIVE && c.title.posterHeaders == null) c.title.copy(posterHeaders = logoHeaders) else c.title, it).build() } }
            if (!failed) AsyncImage(request, null, Modifier.fillMaxSize().padding(size * if (round) .22f else .16f), contentScale = ContentScale.Fit, onError = { failed = true })
            else Txt(c.title.name.split(' ', '-', '_').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }, type.title.copy(color = Ink.mute))
            // In Favourites: a small heart in its corner.
            if (pinned) Icon(Icons.heart, 13.dp, Ink.chili, Modifier.align(Alignment.TopEnd).padding(if (round) size * .12f else 7.dp))
        }
        Txt(c.title.name, if (round) type.small.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center) else type.small, Modifier.fillMaxWidth().graphicsLayer { translationY = grown.value * (size.toPx() * .03f + 4.dp.toPx()) }.padding(top = 8.dp, start = 2.dp, end = 2.dp))
    }
}

/** The red mark that says it is on now. */
@Composable
fun LiveMark() {
    val type = LocalType.current
    Row(Modifier.background(Color(0xFFE5383B), RoundedCornerShape(12.dp)).padding(horizontal = 9.dp, vertical = 3.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).background(Color.White, CircleShape))
        Txt(tr("Live").uppercase(), type.small.copy(color = Color.White, fontWeight = FontWeight.Bold))
    }
}

/** Live TV's row on Home: what is pinned first, then the rest, and View more for them all. */
@Composable
fun LiveRow(nav: Nav, edge: Dp, first: FocusRequester? = null) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val live = store.live
    val row = remember(live.channels, store.prefs.liveOff, store.prefs.livePinned, store.prefs.liveHidden, store.prefs.liveGroups, store.prefs.liveRowFrom, store.saved.playlists, store.homeSources) { live.row() }
    // One of the person's own groups in the row: its name for the row's. (No heart on Favourites here: the row is a group's, all alike.)
    val group = live.rowGroup().takeIf { g -> g.id != FAVOURITES && row.any { it.title.key in g.keys } }
    if (row.isEmpty() && !(live.loading && live.channels.isEmpty())) return
    val size = if (store.platform.hasWindow && wide) 132.dp else if (wide) 118.dp else 96.dp
    // Held, the row is arranged as a television's home is: the one held lifts, and goes where it is dragged or the arrows take it.
    var moving by remember { mutableStateOf<String?>(null) }
    var order by remember { mutableStateOf<List<String>>(emptyList()) }
    val shown = if (moving == null) row else row.associateBy { it.title.key }.let { by -> order.mapNotNull { by[it] } }
    val along = rememberAheadState(); val scope = rememberCoroutineScope()
    val held = remember { FocusRequester() }
    fun done() { if (moving != null) { live.arrange(order); moving = null } }
    fun hold(c: Channel) { if (moving == null) order = row.map { it.title.key }; moving = c.title.key }
    fun step(by: Int) {
        val k = moving ?: return; val l = order.toMutableList(); val i = l.indexOf(k); val j = (i + by).coerceIn(0, l.lastIndex)
        if (i == j) return
        l.removeAt(i); l.add(j, k); order = l
        scope.launch { val seen = along.layoutInfo.visibleItemsInfo; if (seen.none { it.index == j } || j <= (seen.firstOrNull()?.index ?: 0) || j >= (seen.lastOrNull()?.index ?: 0)) along.animateScrollToItem((j - 1).coerceAtLeast(0)) }
    }
    fun takeOff() {
        val k = moving ?: return; val i = order.indexOf(k); order = order - k
        live.arrange(order, k)
        if (order.isEmpty()) moving = null else moving = order[i.coerceAtMost(order.lastIndex)]
    }
    store.platform.BackHandler(moving != null) { done() }
    // Left mid-way (another page, another tab): what was arranged stays.
    DisposableEffect(Unit) { onDispose { done() } }
    LaunchedEffect(moving) { if (moving != null) runCatching { held.requestFocus() } }
    // Left and right are the other way round where the page reads from the right.
    val ahead = if (Lang.rtl) -1 else 1
    // A drag: the one dragged follows the pointer, and takes each place it passes, the others gliding out of its way.
    // Near an end of the row, the row goes along under it, to the places out of view.
    val gap = with(androidx.compose.ui.platform.LocalDensity.current) { (size + 14.dp).toPx() }
    var dragKey by remember { mutableStateOf<String?>(null) }
    var dragging by remember { mutableStateOf(false) }
    /** How far it is drawn from its place, along the screen. */
    var dragDx by remember { mutableFloatStateOf(0f) }
    var settling by remember { mutableStateOf<Job?>(null) }
    var pushing by remember { mutableStateOf(false) }
    fun dragStep(by: Int) {
        val k = dragKey ?: return; val i = order.indexOf(k); val j = i + by
        if (i < 0 || j !in order.indices) return
        // The row keeps its place by its first item: when that is the one moving, it is held where it was.
        val fi = along.firstVisibleItemIndex; val fo = along.firstVisibleItemScrollOffset
        if (i == fi || j == fi) along.requestScrollToItem(fi, fo)
        order = order.toMutableList().also { l -> l.removeAt(i); l.add(j, k) }
        dragDx -= by * gap * ahead
    }
    /** Into each place it is more than half over. */
    fun follow() {
        while (dragDx * ahead > gap / 2 && order.indexOf(dragKey) < order.lastIndex) dragStep(1)
        while (dragDx * ahead < -gap / 2 && order.indexOf(dragKey) > 0) dragStep(-1)
    }
    fun dragStart(k: String) { settling?.cancel(); moving = k; dragKey = k; dragDx = 0f; dragging = true }
    fun dragEnd() {
        if (!dragging) return
        dragging = false; pushing = false; val rest = dragDx
        settling = scope.launch {
            try { androidx.compose.animation.core.animate(rest, 0f, animationSpec = androidx.compose.animation.core.spring(.8f, androidx.compose.animation.core.Spring.StiffnessMedium)) { v, _ -> dragDx = v } }
            finally { if (!dragging) { dragKey = null; dragDx = 0f } }
        }
    }
    /** How fast the row is to go along under it, in places a second: only while it is at an end, and there is more that way;
     *  slowly at the zone's start, faster the further in (eased, so it doesn't leap), never more than about three places a second. */
    fun edge(): Float {
        val info = along.layoutInfo
        val it = info.visibleItemsInfo.firstOrNull { it.key == dragKey } ?: return 0f
        // Where it is drawn, along the row (from its start, whichever side that is).
        val at = it.offset + dragDx * ahead; val zone = gap * .6f; val most = gap * 3f
        fun eased(depth: Float) = depth.coerceIn(.12f, 1f).let { d -> d * d }
        return when {
            at < info.viewportStartOffset + zone && along.canScrollBackward -> -most * eased(1 - (at - info.viewportStartOffset) / zone)
            at + it.size > info.viewportEndOffset - zone && along.canScrollForward -> most * eased(1 - (info.viewportEndOffset - at - it.size) / zone)
            else -> 0f
        }
    }
    LaunchedEffect(pushing) {
        // By the time between frames, so a 120 Hz phone goes as fast as a 60 Hz one.
        var last = withFrameNanos { it }
        while (pushing && dragging) {
            val now = withFrameNanos { it }; val dt = ((now - last) / 1e9f).coerceAtMost(.05f); last = now
            // Slowest, it is under a pixel a frame: the row takes it in on the next, so nothing gone along isn't an end.
            val went = along.scrollBy((edge().takeIf { it != 0f } ?: break) * dt)
            // The row went along under it: it stays under the pointer, and takes the places it now passes.
            dragDx += went * ahead; follow()
        }
        pushing = false
    }
    Column(Modifier.padding(bottom = 22.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, bottom = 10.dp).height(36.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Icon(Icons.tv, 22.dp)
            // A group's row is called by its name.
            Row(Modifier.weight(1f), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Txt(group?.name ?: tr("Live TV"), type.row, Modifier.weight(1f, fill = false), 1); LiveMark() }
            if (moving == null) Row(Modifier.pressable(16.dp) { nav.push(Screen.LiveChannels()) }.padding(horizontal = 10.dp, vertical = 6.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) { Txt(tr("View more"), type.small); Icon(Icons.forward, 14.dp, Ink.mute) }
        }
        // Arranging: its own line, so a phone's narrow header keeps Done in reach.
        if (moving != null) {
            val round = RoundedCornerShape(18.dp)
            Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, bottom = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                if (wide) Button(tr("Take off Home"), Icons.close) { takeOff() } else Box(Modifier.pressable(18.dp) { takeOff() }.size(36.dp).background(Ink.raised, round), Alignment.Center) { Icon(Icons.close, 16.dp) }
                Spacer(Modifier.weight(1f))
                Button(tr("Done"), Icons.check, Look.Primary) { done() }
            }
            Txt(tr("Drag it into place, or use the arrows"), type.small, Modifier.padding(start = edge, end = edge, bottom = 6.dp), 2)
        }
        if (shown.isEmpty()) Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(14.dp)) { repeat(if (wide) 7 else 4) { Bone(Modifier.size(size), if (store.prefs.liveRound) size / 2 else 18.dp) } }
        else Sideways(along, size / 2 + 8.dp) { Margins(edge, edge) { LazyRow(Modifier.focusRestorer(first ?: FocusRequester.Default).focusGroup(), along, PaddingValues(horizontal = edge, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(shown.size, key = { shown[it].title.key }, contentType = { 0 }) { i ->
                val c = shown[i]; val me = c.title.key == moving
                val lift by androidx.compose.animation.core.animateFloatAsState(if (me) 1.1f else 1f)
                val carried = c.title.key == dragKey
                val look = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = if (carried) null else androidx.compose.animation.core.spring(stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow))
                    .zIndex(if (carried) 2f else if (me) 1f else 0f)
                    .graphicsLayer { scaleX = lift; scaleY = lift; translationX = if (carried) dragDx else 0f; }
                    .then(if (!me) Modifier else Modifier.focusRequester(held)
                        .onPreviewKeyEvent { e ->
                            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent e.key == Key.DirectionLeft || e.key == Key.DirectionRight || e.key == Key.Enter || e.key == Key.DirectionCenter
                            when (e.key) { Key.DirectionLeft -> { step(-ahead); true }; Key.DirectionRight -> { step(ahead); true }; Key.Enter, Key.NumPadEnter, Key.DirectionCenter, Key.Escape -> { done(); true }; else -> false }
                        })
                    // Held and dragged in one go, as a television's home is on a phone: the finger that held it carries it on, rather than the row
                    // scrolling under it. While arranging, any of them is dragged at once: one after another, without holding each.
                    .pointerInput(c.title.key, row) { awaitEachGesture {
                        // Seen before the tile's own press (Initial): after a hold that one keeps every touch to itself until the finger lifts.
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val slop = viewConfiguration.touchSlop
                        // Held now: this finger carries it, whichever way it goes, and the page doesn't scroll under it.
                        var heldNow = false
                        if (moving == null) {
                            // Not held long enough (lifted, or moved: the row scrolls as ever): not an arranging.
                            var gone = false
                            withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                while (!gone) { val ch = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                                    gone = ch == null || !ch.pressed || (ch.position - down.position).getDistance() > slop }
                            }
                            if (gone) return@awaitEachGesture
                            hold(c); heldNow = true
                        }
                        var started = false
                        while (true) {
                            val ch = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) { if (heldNow) ch.consume(); break }
                            if (!started) {
                                val d = ch.position - down.position
                                if (abs(d.x) > slop) { started = true; dragStart(c.title.key); dragDx += d.x; follow() }
                                // Up or down first, when it wasn't just held: the page scrolls, or it is a tap.
                                else if (!heldNow && abs(d.y) > slop) break
                            } else { dragDx += ch.position.x - ch.previousPosition.x; follow(); if (!pushing && edge() != 0f) pushing = true }
                            if (started || heldNow) ch.consume()
                        }
                        if (started) dragEnd()
                    } }
                Box(look) {
                    ChannelTile(c, size, if (i == 0 && first != null && moving == null) Modifier.focusRequester(first) else Modifier, ring = me,
                        onLong = { hold(c) }) { if (moving == null) live.open(c, nav) else if (me) done() else moving = c.title.key }
                    // Over it: the arrows that move it, beside it as a television's home has them.
                    if (me && !dragging) {
                        @Composable fun Side(icon: androidx.compose.ui.graphics.vector.ImageVector, at: Alignment, by: Int, x: Dp) =
                            Box(Modifier.align(at).offset(x = x, y = -(14.dp)).zIndex(3f).pressable(15.dp) { step(by) }.size(30.dp).background(Ink.pandan, CircleShape), Alignment.Center) { Icon(icon, 15.dp, Ink.on) }
                        if (order.indexOf(c.title.key) > 0) Side(Icons.back, Alignment.CenterStart, -1, (-6).dp)
                        if (order.indexOf(c.title.key) < order.lastIndex) Side(Icons.forward, Alignment.CenterEnd, 1, 6.dp)
                    }
                }
            }
        } } }
    }
}

/** Every channel: by group, and found by name. */
@Composable
fun LiveScreen(s: Screen.LiveChannels, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val live = store.live
    LaunchedEffect(Unit) { live.start() }
    val edge = if (wide) 56.dp else 20.dp
    val size = if (store.platform.hasWindow && wide) 132.dp else if (wide) 118.dp else 96.dp
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    val query = s.query.text.toString().trim()
    // Worked out away from the screen's thread: a country's playlist is over a thousand channels (the US's 1,500), and sorting
    // them there, again as each feed came, held the page on a phone or a TV box. What was shown stays until the new one is ready.
    val feed = s.feed; val group = s.group
    // The person's own groups; one gone (deleted on another device) is let go of.
    val mine = live.allGroups(); val own = mine.firstOrNull { it.id == s.own }
    LaunchedEffect(own) { if (own == null) s.own = null }
    val page by produceState<LivePage?>(null, live.channels, store.prefs.liveOff, store.saved.playlists, store.homeSources, Lang.code, Labels.called, feed, group, query, own) {
        value = withContext(Dispatchers.Default) { live.page(feed, group, query, own) }
    }
    val feeds = page?.feeds.orEmpty(); val groups = page?.groups.orEmpty(); val shown = page?.shown.orEmpty()
    Column(Modifier.fillMaxSize().ground().clearOfTop().padding(top = 28.dp)) {
        Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Box(Modifier.weight(1f)) { PageName(tr("Live TV"), nav) }; LiveMark() }
        if (!live.any) {
            Column(Modifier.padding(edge, 30.dp), Arrangement.spacedBy(16.dp)) {
                Txt(tr("Add a playlist (.m3u), or an extension or add-on with live channels."), type.body, maxLines = 3)
                Button(tr("Live TV settings"), Icons.settings, Look.Primary, Modifier.focusRequester(first)) { nav.push(Screen.Setting(Part.Live)) }
            }
            return@Column
        }
        Field(s.query, tr("Find a channel"), Modifier.padding(start = edge, end = edge, top = 14.dp).fillMaxWidth().focusRequester(first), ImeAction.Search, icon = Icons.search, onClear = { s.query.edit { replace(0, length, "") } }) {}
        // Where the channels come from: all, Favourites and the person's own groups (held: shown on Home, renamed, deleted), a new one, each playlist and source.
        // A group can hold channels of any of them, so it is chosen here rather than among a playlist's groups.
        Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(Modifier.padding(top = 12.dp).mouseDrags(drag).focusGroup(), drag, PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            item(key = " all") { Chip(tr("All"), s.feed == null && own == null) { s.feed = null; s.group = null; s.own = null } }
            items(mine.size, key = { "own " + mine[it].id }) { i -> val g = mine[i]
                // Favourites a heart (red), the person's own a folder.
                Chip(g.name, own?.id == g.id, onLong = { live.heldGroup(g, nav) }, icon = if (g.id == FAVOURITES) Icons.heart else Icons.folder, iconTint = if (g.id == FAVOURITES) Ink.chili else null) { s.own = if (own?.id == g.id) null else g.id; s.feed = null; s.group = null } }
            item(key = " new") { Chip(tr("New group"), false, icon = Icons.plus) { nav.naming = Naming(group = true) } }
            if (feeds.size > 1) items(feeds.size, key = { "feed " + feeds[it].first }) { i -> val (key, name) = feeds[i]; Chip(name, s.feed == key && own == null) { s.feed = if (s.feed == key && own == null) null else key; s.group = null; s.own = null } }
        } }
        // The groups of the playlist chosen (or of them all); none while one of the person's own is.
        if (own == null && groups.size > 1) { val drag = rememberLazyListState(); Margins(edge, edge) { LazyRow(Modifier.padding(top = 12.dp).mouseDrags(drag).focusGroup(), drag, PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Chip(tr("All"), s.group == null) { s.group = null } }
            items(groups.size) { i -> Chip(groups[i], s.group == groups[i]) { s.group = if (s.group == groups[i]) null else groups[i] } }
        } } }
        if (shown.isEmpty()) {
            if (live.loading || page == null) Row(Modifier.padding(edge, 24.dp), Arrangement.spacedBy(14.dp)) { repeat(if (wide) 7 else 3) { Bone(Modifier.size(size), if (store.prefs.liveRound) size / 2 else 18.dp) } }
            else if (own != null && own.keys.isEmpty()) Txt(tr("Hold a channel to add it to this group."), type.body, Modifier.padding(edge, 24.dp), 3)
            else Txt(tr("Nothing matches."), type.body, Modifier.padding(edge, 24.dp))
        }
        else Margins(14.dp, 70.dp) { val barred = rememberAheadGrid(); LazyVerticalGrid(GridCells.Adaptive(size), Modifier.weight(1f).fillMaxWidth().scrollBar(barred), barred, PaddingValues(edge, 16.dp, edge, 60.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            items(shown.size, key = { shown[it].feed + "|" + shown[it].title.key }, contentType = { 0 }) { i ->
                val c = shown[i]
                ChannelTile(c, size, pinned = c.title.key in store.prefs.livePinned, onLong = { live.held(c, nav) }) { live.open(c, nav) }
            }
        } }
    }
}

/** iptv-org's free channels, a country at a time: added to Live TV, or taken out, with a touch. */
@Composable
fun LiveCountriesScreen(s: Screen.LiveCountries, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val live = store.live; val scope = rememberCoroutineScope()
    val edge = if (wide) 28.dp else 20.dp
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    LaunchedEffect(Unit) { live.loadCountries() }
    val added = store.saved.playlists.map { it.url }.toSet()
    val query = s.query.text.toString().trim()
    // In the app's language, by that name; those added first.
    val named = remember(live.countries, Lang.code) { live.countries.map { it to countryCalled(it.code, it.name) }.sortedBy { it.second.lowercase() } }
    val shown = remember(named, query, added) { named.filter { (c, n) -> query.isEmpty() || n.contains(query, true) || c.name.contains(query, true) || c.code.equals(query, true) }.sortedBy { (c, _) -> c.url !in added } }
    val busy = remember { mutableStateMapOf<String, Boolean>() }
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { Margins(150.dp, 70.dp) { val middle = centred(780.dp, edge); val barred = androidx.compose.foundation.lazy.rememberLazyListState(); androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(barred), barred, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item { Column { PageName(tr("Free channels by country"), nav); Txt(tr("Public lists of free channels, from iptv-org. Some may not play where you are."), type.body, Modifier.padding(top = 8.dp, bottom = 10.dp), 3) } }
        item { Field(s.query, tr("Find a country"), Modifier.fillMaxWidth().padding(bottom = 6.dp).focusRequester(first), ImeAction.Search, icon = Icons.search, onClear = { s.query.edit { replace(0, length, "") } }) {} }
        if (live.countries.isEmpty()) item { Row(Modifier.padding(top = 20.dp), Arrangement.Center) { Busy() } }
        else if (shown.isEmpty()) item { Txt(tr("Nothing matches."), type.body, Modifier.padding(top = 14.dp)) }
        items(shown.size, key = { shown[it].first.code }) { i ->
            val (c, name) = shown[i]; val on = c.url in added; val going = busy[c.code] == true
            Pick((c.flag + "  " + name).trim(), on, value = if (going) tr("Checking") else if (on) tr("Added") else null, icon = if (on) Icons.check else Icons.plus) {
                if (going) return@Pick
                if (on) store.saved.playlists.firstOrNull { it.url == c.url }?.let { live.remove(it) }
                else scope.launch { busy[c.code] = true; try { store.notice = live.addCountry(c) } finally { busy.remove(c.code) } }
            }
        }
    } } }
}
