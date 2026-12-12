package com.cinexdr

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** Music's side of the app: its sources, which one Music shows, the person's music, and the player. */
class MusicStore(private val store: Store) {
    /** Runs the sources of lists added by address. */
    val runner = MusicPlugins(store.platform)
    private val made = HashMap<String, Pair<MusicPlugin, ScriptSource>>()
    private fun plugins(): List<MusicSource> = store.saved.musicPlugins.map { p -> made[p.id]?.takeIf { it.first == p }?.second ?: ScriptSource(runner, p).also { made[p.id] = p to it } }
    val sources = MusicSources(store.platform, { store.saved.servers }, { deviceCountry() }, ::plugins)
    /** The source Music's home shows, by id; [LIBRARY] for the person's own music. */
    var shown by mutableStateOf("ytmusic")
    /** Each source's rows, once loaded. */
    val rows = mutableStateMapOf<String, List<MusicShelf>>()
    val errors = mutableStateMapOf<String, String>()
    /** Music's search: what was asked, and what came, by kind. */
    val query = androidx.compose.foundation.text.input.TextFieldState()
    var found by mutableStateOf<MusicFound?>(null); private set
    var searching by mutableStateOf(false); private set
    /** The queue, and what plays. */
    val player = MusicPlayer(store.scope, { store.platform.audio() }, { sources.of(it) }, { store.downloads.songFile(it) }, ::played, { store.notice = it }, ::toDiscord)

    /** Songs' words: their source's, else LRCLIB's. */
    val lyrics = MusicLyrics(store.platform) { sources.of(it) }
    fun lyricsFrom(s: Song) = lyrics.from[s.key]
    /** What a source didn't say of a song (its album, its picture), from MusicBrainz and the Cover Art Archive. */
    val facts = MusicFacts(store.platform)

    companion object { const val LIBRARY = "library" }

    /** A computer's Discord, where it is on: Listening to what plays. A video playing has it instead. */
    private var shownToDiscord = false
    private fun toDiscord(n: NowPlaying?) {
        val video = NavHolder.nav?.stack?.lastOrNull() is Screen.Play
        if (n == null || !store.prefs.discord) { if (shownToDiscord && !video) store.platform.showing(null); shownToDiscord = false; return }
        if (video && !n.playing) return
        store.platform.showing(listening(n, store.platform.now())); shownToDiscord = true
    }

    val saved get() = store.saved.music

    /** Music opened on one of the person's servers. */
    fun open(s: MediaServer) { shown = Subsonic.idOf(s) }

    suspend fun source(id: String = shown): MusicSource = sources.of(id) ?: sources.audius.also { shown = it.id }

    private val shelfJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    private val freshened = HashSet<String>()
    private var musicSession = -1
    private var musicProfile: String? = null
    private var homeRequest = 0
    private val seenTokens = mutableSetOf<String>()
    private val impressions = RecentImpressions()
    private var duplicatePages = 0
    internal fun displayed(shelf: MusicShelf) {
        if (shown == sources.youtube.id && store.prefs.history) {
            shelf.tracks.take(4).forEach { impressions.record(it.key) }
        }
    }
    private fun shownTracks() = if (store.prefs.history) impressions.snapshot() else emptySet()
    var nextPage by mutableStateOf<String?>(null)
        private set

    private fun recommendations(previous: List<MusicShelf>, page: List<MusicShelf>): List<MusicShelf> =
        musicRecommendations(previous, page, saved.recent, saved.liked, shownTracks())

    suspend fun home(again: Boolean = false) {
        val id = shown
        val youtube = id == sources.youtube.id
        val revision = sources.youtube.sessionRevision
        val profile = store.saved.profile
        if (youtube && (revision != musicSession || musicProfile != profile)) {
            impressions.clear()
            musicProfile = profile
            nextPage = null
            rows.remove(id)
            freshened.remove(id)
            musicSession = revision
        }
        if (id == LIBRARY || !again && rows[id] != null && id in freshened) return
        val request = if (youtube) ++homeRequest else 0
        if (youtube) {
            nextPage = null
            seenTokens.clear()
            duplicatePages = 0
            loadingMore = false
        }
        fun stale() = youtube && (revision != sources.youtube.sessionRevision || request != homeRequest || profile != store.saved.profile)
        errors.remove(id)
        // What was there last time shows at once; the new home takes its place when it comes.
        val file = "music-home-" + id.filter { it.isLetterOrDigit() } + ".json"
        if (!youtube && rows[id] == null) runCatching { store.platform.read(file)?.let { rows[id] = shelfJson.decodeFromString(kotlinx.serialization.builtins.ListSerializer(MusicShelf.serializer()), it) } }
        try {
            val fresh = if (youtube) sources.youtube.personalizedHome(saved.recent, saved.liked, shownTracks()) else source(id).home()
            if (stale()) return
            if (again && fresh.isEmpty() && !rows[id].isNullOrEmpty()) {
                errors[id] = tr("The source failed")
                return
            }
            rows[id] = fresh
            if (youtube) nextPage = sources.youtube.homeToken
            freshened += id
            if (!youtube) runCatching { store.platform.write(file, shelfJson.encodeToString(kotlinx.serialization.builtins.ListSerializer(MusicShelf.serializer()), fresh)) }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) {
            if (!stale() && (youtube || rows[id] == null)) errors[id] = e.message ?: tr("The source failed")
        }
    }
    /** More of YouTube Music's home, at the end of what shows. */
    var loadingMore by mutableStateOf(false); private set
    suspend fun more() {
        val yt = sources.youtube
        val token = nextPage ?: return
        if (shown != yt.id || loadingMore || !seenTokens.add(token)) return
        val request = homeRequest
        loadingMore = true
        try {
            val page = yt.more()
            if (request != homeRequest || musicSession != yt.sessionRevision || musicProfile != store.saved.profile) return
            val previous = rows[yt.id].orEmpty()
            val added = recommendations(previous, page)
            if (added.isNotEmpty()) rows[yt.id] = previous + added
            duplicatePages = if (added.isEmpty()) duplicatePages + 1 else 0
            nextPage = yt.homeToken?.takeIf { duplicatePages < 3 && it !in seenTokens }
        } catch (e: kotlinx.coroutines.CancellationException) {
            if (request == homeRequest) seenTokens.remove(token)
            throw e
        } catch (_: Exception) {
            if (request == homeRequest) seenTokens.remove(token)
        } finally {
            if (request == homeRequest) loadingMore = false
        }
    }

    /** Every source asked at once; what each found, kind by kind, the person's own server first. */
    suspend fun search() {
        val q = query.text.toString().trim()
        if (q.isEmpty()) { found = null; return }
        searching = true
        try {
            val all = sources.all().sortedBy { if (it.id.startsWith("subsonic:")) 0 else if (it.id == RadioBrowser.ID) 2 else 1 }
            val got = coroutineScope { all.map { s -> async { runCatching { s.search(q) }.getOrNull() ?: MusicFound() } }.awaitAll() }
            if (query.text.toString().trim() == q) found = got.fold(MusicFound()) { a, b -> a + b }
        } finally { searching = false }
    }
    fun clearSearch() { found = null }

    // Lists of sources, by address

    /** Adds the list at [input] (an address); what went wrong in words, or null. */
    suspend fun addList(input: String): String? {
        val addresses = listAddresses(input)
        if (addresses.isEmpty()) return tr("Enter the list's address")
        for (a in addresses) {
            val text = runCatching { store.platform.fetch(a) }.getOrNull() ?: continue
            val l = MusicLists.parse(a, text) ?: return tr("That isn't a list of music sources")
            store.changeMusicSources { s -> s.copy(musicLists = s.musicLists.filter { it.url != l.url } + l) }
            return null
        }
        return tr("The list can't be reached")
    }
    /** A link to a list of music sources: the list added, and the sources it names turned on (by id or name, or all). */
    suspend fun accept(l: Link) {
        addList(l.address)?.let { store.notice = it; return }
        val list = store.saved.musicLists.lastOrNull { it.url in listAddresses(l.address) } ?: store.saved.musicLists.lastOrNull() ?: return
        fun letters(x: String) = x.lowercase().filter { it.isLetterOrDigit() }
        val want = if (l.all) list.sources else l.plugins.mapNotNull { n -> list.sources.firstOrNull { it.id.equals(n, true) || letters(it.name) == letters(n) } }
        var got = 0
        for (info in want) if (pluginOf(list, info) == null) runCatching { install(info, list); got++ }
        store.notice = if (want.isEmpty()) tr("{1} is added", list.name) else if (got == 1) tr("{1} is in Music", want.first().name) else tr("{1} added", counted(got, "source"))
    }

    /** Every list read again: sources gone from it stay, newer ones are fetched anew. */
    suspend fun refreshLists() {
        for (l in store.saved.musicLists) {
            val fresh = runCatching { MusicLists.parse(l.url, store.platform.fetch(l.url)) }.getOrNull() ?: continue
            store.changeMusicSources { s -> s.copy(musicLists = s.musicLists.map { if (it.url == l.url) fresh else it }) }
            for (p in store.saved.musicPlugins.filter { it.list == l.url }) fresh.sources.firstOrNull { it.id == p.info.id && it.version > p.info.version }?.let { runCatching { install(it, fresh) } }
        }
    }
    fun removeList(l: MusicList) { for (p in store.saved.musicPlugins.filter { it.list == l.url }) uninstall(p); store.changeMusicSources { s -> s.copy(musicLists = s.musicLists.filter { it.url != l.url }) } }
    fun pluginOf(l: MusicList, info: MusicSourceInfo) = store.saved.musicPlugins.firstOrNull { it.list == l.url && it.info.id == info.id }

    /** Fetches a source and runs it once before it is kept: a file that isn't one goes now, not at its first page. */
    suspend fun install(info: MusicSourceInfo, l: MusicList, quiet: Boolean = false) {
        val file = ("music-" + info.id + "-" + l.url.hashCode().toUInt().toString(16) + "-" + info.version).filter { it.isLetterOrDigit() || it in "_-" } + ".js"
        val path = store.platform.download(info.url, file)
        runner.forget(path)
        val works = try { runner.call(path, info.id, "about", kotlinx.serialization.json.JsonArray(emptyList()), 30_000); true } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { false }
        if (!works) { store.platform.delete(path); throw MusicError(tr("{1} could not be installed", info.name)) }
        val p = MusicPlugin(info, l.url, path)
        val old = pluginOf(l, info)
        store.changeMusicSources(quiet) { s -> s.copy(musicPlugins = s.musicPlugins.filter { !(it.list == l.url && it.info.id == info.id) } + p) }
        old?.takeIf { it.path != path }?.let { store.scope.launch { store.platform.delete(it.path) } }
        rows.remove(p.id)
    }
    fun uninstall(p: MusicPlugin, quiet: Boolean = false) {
        store.changeMusicSources(quiet) { s -> s.copy(musicPlugins = s.musicPlugins.filter { it.id != p.id }) }
        if (shown == p.id) shown = Audius.ID
        store.scope.launch { store.platform.delete(p.path) }
    }

    /**
     * Music's lists and sources as the other devices have them ([want]: entries by key, "" for gone): what went there goes
     * here, what came there is fetched and turned on here. Quiet, as it came from them. [due]: not tried lately; [failed]: try later.
     */
    internal suspend fun takeLists(want: Map<String, String>, due: (String) -> Boolean, failed: (String) -> Unit) {
        fun o(v: String) = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(v) as kotlinx.serialization.json.JsonObject }.getOrNull()
        val s0 = store.saved
        for (p in s0.musicPlugins) if (want[musicSourceKey(p.list, p.info.id)] == "" || want[musicListKey(p.list)] == "") uninstall(p, quiet = true)
        if (s0.musicLists.any { want[musicListKey(it.url)] == "" }) store.changeMusicSources(quiet = true) { s -> s.copy(musicLists = s.musicLists.filter { want[musicListKey(it.url)] != "" }) }
        for ((id, v) in want) {
            if (!id.startsWith("SLu|") || v.isEmpty() || !due(id)) continue
            val url = o(v)?.musicText("url") ?: continue
            if (store.saved.musicLists.any { musicListKey(it.url) == id }) continue
            val l = runCatching { MusicLists.parse(url, store.platform.fetch(url)) }.getOrNull()
            if (l == null) { failed(id); continue }
            store.changeMusicSources(quiet = true) { s -> if (s.musicLists.any { it.url == l.url }) s else s.copy(musicLists = s.musicLists + l) }
        }
        for ((id, v) in want) {
            if (!id.startsWith("SLy|") || v.isEmpty() || !due(id)) continue
            val x = o(v) ?: continue; val list = x.musicText("list") ?: continue; val sid = x.musicText("id") ?: continue
            if (store.saved.musicPlugins.any { musicSourceKey(it.list, it.info.id) == id }) continue
            val l = store.saved.musicLists.firstOrNull { it.url == list }; val info = l?.sources?.firstOrNull { it.id == sid }
            if (l == null || info == null) { failed(id); continue }
            try { install(info, l, quiet = true) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { failed(id) }
        }
    }

    // The person's own music

    private fun played(s: Song) {
        addRecent(s)
        if (s.art == null || s.album == null) store.scope.launch { facts.fill(s)?.let { better -> player.replace(s, better); store.changeMusic(quiet = true) { m -> m.copy(recent = m.recent.map { if (it.key == s.key) better else it }) } } }
        // Its words asked for ahead, so they are there when looked for.
        store.scope.launch { lyrics.of(s) }
    }
    private fun addRecent(s: Song) = store.changeMusic { m -> m.copy(recent = (listOf(s) + m.recent.filter { it.key != s.key }).take(MusicSaved.RECENT)) }
    fun like(s: Song, on: Boolean = !saved.likes(s)) = store.changeMusic { m -> m.copy(liked = if (on) listOf(s) + m.liked.filter { it.key != s.key } else m.liked.filter { it.key != s.key }) }
    /** An artist followed, or an album or playlist saved. */
    fun follow(i: MusicItem, on: Boolean = !saved.follows(i)) = store.changeMusic { m ->
        val artist = i.kind == MusicKind.Artist
        val has = (if (artist) m.following else m.kept).filter { it.key != i.key }
        val now = if (on) listOf(i) + has else has
        if (artist) m.copy(following = now) else m.copy(kept = now)
    }
    fun newList(name: String, songs: List<Song> = emptyList()): String {
        val id = "pl" + store.platform.now().toString(36) + secureRandom().nextInt(1296).toString(36)
        store.changeMusic { m -> m.copy(lists = listOf(OwnPlaylist(id, name.trim().ifEmpty { tr("My playlist") }, songs, store.platform.now())) + m.lists) }
        return id
    }
    fun addTo(id: String, songs: List<Song>) = store.changeMusic { m -> m.copy(lists = m.lists.map { l -> if (l.id == id) l.copy(songs = l.songs + songs.filter { s -> l.songs.none { it.key == s.key } }, at = store.platform.now()) else l }) }
    fun removeFrom(id: String, at: Int) = store.changeMusic { m -> m.copy(lists = m.lists.map { l -> if (l.id == id) l.copy(songs = l.songs.filterIndexed { i, _ -> i != at }, at = store.platform.now()) else l }) }
    fun moveIn(id: String, from: Int, to: Int) = store.changeMusic { m -> m.copy(lists = m.lists.map { l -> if (l.id == id && from in l.songs.indices && to in l.songs.indices) l.copy(songs = l.songs.toMutableList().apply { add(to, removeAt(from)) }, at = store.platform.now()) else l }) }
    fun rename(id: String, name: String) = store.changeMusic { m -> m.copy(lists = m.lists.map { if (it.id == id) it.copy(name = name.trim().ifEmpty { it.name }, at = store.platform.now()) else it }) }
    fun deleteList(id: String) = store.changeMusic { m -> m.copy(lists = m.lists.filter { it.id != id }) }
    fun clearRecent() {
        impressions.clear()
        store.changeMusic { it.copy(recent = emptyList()) }
    }
}
