package com.cinexdr

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

class EngineError(message: String) : Exception(message)

private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }

private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
private fun JsonObject.int(k: String) = num(k)?.toInt()
private fun JsonObject.flag(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull == true
private fun JsonObject.arr(k: String) = (this[k] as? JsonArray).orEmpty()
private fun JsonObject.strings(k: String) = arr(k).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
private fun JsonObject.map(k: String) = (this[k] as? JsonObject)?.mapNotNull { (n, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { n to it } }?.toMap()

/** The app's data and everything that happens to it. Parsing is off the main thread; state changes are on it. */
class Store(val platform: Platform, val scope: CoroutineScope) {
    /** CineXDR+ Portal: sign-in, and the repos and add-ons the admin sets. */
    val portal = Portal(this)
    var ready by mutableStateOf(false); private set
    var saved by mutableStateOf(Saved()); private set
    var rows by mutableStateOf<List<Row>>(emptyList()); private set
    var homeLoading by mutableStateOf(false); private set
    var homeError by mutableStateOf<String?>(null); private set
    val busy = mutableStateMapOf<String, Boolean>()
    var notice by mutableStateOf<String?>(null)
    /** A notice of something still being done (an install): shown with [Busy] while it is the notice. */
    var doing by mutableStateOf<String?>(null)

    val sources get() = saved.installed.flatMap { it.sources }.filter { it.manga == null || platform.reads } + addonSources() + listOfNotNull(streamsSource) + library.sources()
    /** The person's own media servers. */
    val library = MediaLibrary(platform, { n, y, show -> explore.lookUp(n, y, show) }) { saved.servers }.also { it.onSecret = { n -> sync.secretChanged(n) } }
    /** The add-ons that give streams, asked together for a title known by its IMDb id: one with no catalogs is used this way. */
    private val streamsSource get() = if (addonsOn.none { a -> a.resources.any { it.name == "stream" } }) null else Source(STREMIO, "stremio", null, false, emptyList(), addonsOn.firstOrNull { a -> a.catalogs.isEmpty() && a.resources.any { it.name == "stream" } }?.logo, listOf("Movie", "TvSeries"), ADDON_STREAMS)
    /** A title of Explore's, as the stream add-ons know it; null where none gives streams for it. */
    fun viaAddons(t: Title, imdb: String): Pair<Source, Title>? {
        val type = if (t.isFilm) "movie" else "series"
        val s = streamsSource ?: return null
        if (addonsOn.none { it.gives("stream", type, imdb) }) return null
        return s to Title(t.name, "$type|$imdb", s.id, t.poster, null, if (t.isFilm) "Movie" else "TvSeries", t.year, t.score)
    }
    private fun addonSources() = addonsOn.filter { it.catalogs.isNotEmpty() }.map { a -> Source(a.name, "stremio", null, a.catalogs.any { !it.needs }, emptyList(), a.logo, a.catalogs.map { it.type }.distinct().map { t -> when (t) { "movie" -> "Movie"; "series" -> "TvSeries"; "tv", "channel" -> "Live"; else -> "Anime" } }, a.base) }
    /** The add-ons that are on. */
    private val addonsOn get() = saved.addons.filter { !it.off }
    private fun addonOf(s: Source) = saved.addons.first { it.base == s.addon }
    /** SkyStream's plugins; what each keeps of its own is kept with it. */
    val sky = SkyPlugins(platform) { key, prefs -> change { s -> s.copy(installed = s.installed.map { if (it.key == key) it.copy(prefs = prefs) else it }) } }
    private fun skyOf(s: Source) = saved.installed.firstOrNull { it.key == s.plugin } ?: throw EngineError(tr("Its extension is not installed"))
    /** LNReader's plugins (novels); what each keeps (its storage) is kept with it, as a SkyStream plugin's is. */
    val novels = NovelPlugins(platform) { key, prefs -> change { s -> s.copy(installed = s.installed.map { if (it.key == key) it.copy(prefs = prefs) else it }) } }
    private suspend fun novelPage(source: Source, section: String, page: Int): Page =
        NovelParts.page(novels.call(skyOf(source), "popular", JsonArray(listOf(JsonPrimitive(page), JsonPrimitive(section == NovelParts.LATEST), JsonObject(emptyMap()))), 45_000), source)
    /** A few chapters' text, the one being read and those around it, so that turning on is at once. */
    private val chapterText = LinkedHashMap<String, List<Passage>>()
    /** A novel's chapter as passages: [Episode.data] is the chapter's path at its source. */
    suspend fun novelChapter(t: Title, e: Episode): List<Passage> {
        val key = t.source + "|" + e.data
        chapterText[key]?.let { return it }
        val source = source(t.source)?.takeIf { it.novel } ?: throw EngineError(tr("Its source is not installed"))
        val i = skyOf(source)
        val html = (novels.call(i, "chapter", JsonArray(listOf(JsonPrimitive(e.data))), 60_000) as? JsonPrimitive)?.contentOrNull.orEmpty()
        val got = withContext(Dispatchers.Default) { passages(html, i.info.description) }
        chapterText[key] = got
        while (chapterText.size > 6) chapterText.remove(chapterText.keys.first())
        return got
    }
    /** Streams a SkyStream plugin gave with a title, by what they play. */
    private val skyReady = HashMap<String, JsonArray>()
    private suspend fun skyStreams(source: Source, data: String): Streams {
        val i = skyOf(source)
        val value = skyReady[source.id + "|" + data] ?: sky.call(i, "loadStreams", listOf(data), 60_000)
        val got = SkyParts.streams(value, source.name, true, sky::keepPlaylist)
        if (torrents.can) return got
        leftOut(data, got.links.filter { it.torrent }.map { it.url })
        return got.copy(links = got.links.filterNot { it.torrent })
    }
    val homeSources get() = saved.installed.flatMap { i ->
        i.sources.filter { it.hasMainPage && (it.manga == null || platform.reads) }.map { s -> if (s.types.isEmpty()) s.copy(types = i.info.tvTypes.orEmpty()) else s }
    } + addonSources().filter { it.hasMainPage } + library.sources()
    /** Titles already opened or shown in the banner: they open at once. */
    private val known = LinkedHashMap<String, Details>()
    /** Home's sources in the category in use, in the person's order. */
    val mediaSources get() = prefs.sourcesIn(homeSources, prefs.mediaNow)
    val current get() = mediaSources.let { l -> l.firstOrNull { it.id == saved.currentSource } ?: l.firstOrNull { it.id == prefs.mediaSource[prefs.mediaNow.name] } ?: l.firstOrNull() }
    fun source(id: String) = sources.firstOrNull { it.id == id }

    private val loaded = HashSet<String>()
    private val loadLock = Mutex()
    private val saveLock = Mutex()
    private var homeJob: Job? = null

    val language get() = prefs.language ?: appLanguage(platform.language)
    fun start() = scope.launch {
        saved = withContext(Dispatchers.Default) {
            platform.read("saved.json")?.let { text -> runCatching { json.decodeFromString<Saved>(text) }.getOrElse { platform.write("saved.unread.json", text); null } } ?: Saved()
        }
        saved = saved.copy(installed = saved.installed.map { i -> platform.here(i.path).let { if (it == i.path) i else i.copy(path = it) } })
        launch { runCatching { library.warm() } }
        launch { readLooks() }
        platform.own?.let { o -> o.onSay = { notice = it.take(160) }; o.onPage = { platform.openPage(it) }; o.onCard = { card = true } }
        EngineEvents.onRepository = { handed.trySend(it) }
        EngineEvents.onLink = { o -> scope.launch { told[(o["tell"] as? JsonPrimitive)?.contentOrNull]?.invoke(o) } }
        platform.network(prefs)
        Lang.use(language)
        sync.start(); trackers.start(); downloads.start()
        // Decided once, as it starts: a PIN set later, or a profile that comes from elsewhere, asks nothing in the middle of a film.
        asked = !saved.askProfile || profiles.size < 2
        unlocked = !profile.locked
        ready = true
        portal.start()
        showHome()
        checkClock()
    }

    private var clockAsked = 0L
    /** Sites that sign what is asked with the time turn away a device whose clock is wrong, and don't say why. */
    fun checkClock() {
        val asked = platform.now(); val at = saved.repos.firstOrNull()?.url ?: return
        if (kotlin.math.abs(asked - clockAsked) < 300_000) return
        clockAsked = asked
        scope.launch {
            val off = platform.clockOff(at) ?: return@launch
            if (kotlin.math.abs(off) >= 300_000) notice = tr("This device's clock is {1} minutes off, so some sources won't load. Set its time.", kotlin.math.abs(off) / 60_000)
        }
    }

    val sync = Sync(this)
    val party = Party(platform, scope)
    val trackers = Trackers(platform, scope) { saved.profile }.also { it.onSecret = { n -> sync.secretChanged(n) } }
    /** [quiet]: it came from another device, or isn't theirs to hear. */
    private fun change(quiet: Boolean = false, block: (Saved) -> Saved) {
        val old = saved
        saved = block(saved)
        if (!quiet) sync.noticed(old, saved)
        scope.launch {
            // Writes whatever is newest when its turn comes, so a burst ends in one correct file.
            saveLock.withLock { val s = saved; withContext(Dispatchers.Default) { platform.write("saved.json", json.encodeToString(s)) } }
        }
    }

    /** The profile's music changed: liked, playlists, artists, played lately. */
    fun changeMusic(quiet: Boolean = false, block: (MusicSaved) -> MusicSaved) = change(quiet) { s -> s.copy(music = block(s.music)) }
    /** Music's lists of sources, and the sources turned on from them. */
    fun changeMusicSources(quiet: Boolean = false, block: (Saved) -> Saved) = change(quiet) { block(it) }

    private suspend fun call(method: String, params: JsonObjectBuilder.() -> Unit): JsonObject = withContext(Dispatchers.Default) {
        val request = buildJsonObject { put("id", 1); put("method", method); put("params", buildJsonObject(params)) }
        val answer = json.parseToJsonElement(platform.engine(request.toString())).jsonObject
        (answer["error"] as? JsonObject)?.let { throw EngineError(it.str("message") ?: tr("The source failed")) }
        answer["result"] as? JsonObject ?: JsonObject(emptyMap())
    }

    /** The manga host's answer: as [call], for Tachiyomi (Mihon) extensions. */
    private suspend fun mangaCall(method: String, params: JsonObjectBuilder.() -> Unit): JsonElement = withContext(Dispatchers.Default) {
        val request = buildJsonObject { put("method", method); put("params", buildJsonObject(params)) }
        val text = platform.manga(request.toString()) ?: throw EngineError(tr("Manga can't be read on this device"))
        val answer = json.parseToJsonElement(text).jsonObject
        answer.str("error")?.let { e ->
            // A site's bot check the person is to pass (its button beside this): said in their language.
            val check = platform.checks.lastOrNull()?.takeIf { "bot check" in e }
            throw EngineError(if (check != null) tr("{1} asks whether you are a person", check.site) else e)
        }
        answer["result"] ?: JsonNull
    }
    /** Run by the manga host: Mihon's manga extensions and Aniyomi's anime ones. */
    private fun isManga(i: Installed) = i.info.tvTypes == listOf(MangaParts.KIND) || i.info.anime
    /** The languages manga is read in here: the app's and English. */
    private val reads get() = setOf(language.substringBefore('-').lowercase(), "en")

    /**
     * A CloudStream extension that won't load is fetched again from its address, once in a run, and tried again: its file
     * may be gone (another copy of the app on the same folder updated it and took the old file away, keeping its own list).
     */
    private val refetched = HashSet<String>()
    private suspend fun <T> orFetched(plugin: Installed, load: suspend () -> T): T = try { load() } catch (e: CancellationException) { throw e } catch (t: Throwable) {
        if (plugin.info.url.isBlank() || !refetched.add(plugin.path)) throw t
        try { platform.download(plugin.info.url, plugin.path.substringAfterLast('/').substringAfterLast('\\')) } catch (e: CancellationException) { throw e } catch (_: Throwable) { throw t }
        load()
    }

    // One load per plugin at a time; a plugin that hangs while loading holds up only itself.
    private val loads = HashMap<String, Deferred<Unit>>()
    private suspend fun ensure(source: Source): String {
        if (source.sky || source.novel) return skyOf(source).path
        val plugin = (saved.installed.firstOrNull { it.key == source.plugin } ?: throw EngineError(tr("Its extension is not installed")))
        val load = loadLock.withLock {
            if (plugin.path in loaded) return plugin.path
            loads[plugin.path] ?: scope.async {
                try {
                    if (isManga(plugin)) {
                        val o = mangaCall("load") { put("path", plugin.path) }.jsonObject; loaded.add(plugin.path)
                        val configurable = (o["sources"] as? JsonArray).orEmpty().any { ((it as? JsonObject)?.get("settings") as? JsonPrimitive)?.booleanOrNull == true }
                        if (configurable != plugin.hasSettings) change { s -> s.copy(installed = s.installed.map { if (it.key == plugin.key) it.copy(hasSettings = configurable) else it }) }
                        return@async
                    }
                    val o = orFetched(plugin) { call("loadPlugin") { put("path", plugin.path); put("url", plugin.info.url) } }; loaded.add(plugin.path)
                    takeSources(plugin, o)
                    if (o.flag("hasSettings") != plugin.hasSettings) change { s -> s.copy(installed = s.installed.map { if (it.key == plugin.key) it.copy(hasSettings = o.flag("hasSettings")) else it }) }
                } finally { loads.remove(plugin.path) }
            }.also { loads[plugin.path] = it }
        }
        load.await()
        return plugin.path
    }

    private fun title(o: JsonObject, source: Source): Title? {
        val url = o.str("url") ?: return null
        return Title(o.str("name") ?: return null, url, source.id, o.str("posterUrl"), o.map("posterHeaders"), o.str("type"), o.int("year"), o.num("score"), o.str("quality"), o.strings("dub").ifEmpty { null })
    }

    // Home: the last rows show at once from disk, fresh ones replace them section by section.
    fun choose(source: Source) { change { it.copy(currentSource = source.id, prefs = it.prefs.copy(mediaSource = it.prefs.mediaSource + (it.prefs.mediaNow.name to source.id))) }; showHome() }

    /** Home, Explore and Search turn to [m]: its own source comes back, and Explore shows what it has of it. */
    fun useMedia(m: Media) {
        if (m == prefs.media) return
        change { s ->
            val p = s.prefs.copy(media = m).let { p -> m.exploring?.let { p.exploring(it) } ?: p }
            val l = p.sourcesIn(homeSources, m)
            val to = l.firstOrNull { it.id == p.mediaSource[m.name] } ?: l.firstOrNull()
            s.copy(prefs = p, currentSource = to?.id ?: s.currentSource)
        }
        if (!m.ownPage) showHome()
    }
    /** A source shown in a category or taken out of it, and put first in one. */
    fun showIn(source: Source, m: Media, on: Boolean) { val was = current?.id; setPrefs { it.showIn(source, m, on) }; if (current?.id != was) showHome() }
    fun toTop(source: Source, m: Media) = setPrefs { it.toTop(source, m) }
    fun hideMedia(m: Media, hide: Boolean) { setPrefs { it.copy(hiddenMedia = if (hide) it.hiddenMedia + m else it.hiddenMedia - m, hiddenTabs = if (m == Media.Music && !hide) it.hiddenTabs - Tab.Music else it.hiddenTabs) }; if (hide && prefs.media == m) useMedia(prefs.mediaNow) }

    /** The source Home's rows are of. */
    var rowsOf by mutableStateOf<String?>(null); private set
    fun showHome() {
        homeJob?.cancel()
        val source = current ?: run { rows = emptyList(); rowsOf = null; return }
        rowsOf = source.id
        homeJob = scope.launch {
            homeError = null; homeLoading = true
            val file = "home-${source.id.hashCode()}.json"
            rows = withContext(Dispatchers.Default) { platform.read(file)?.let { runCatching { json.decodeFromString<List<Row>>(it) }.getOrNull() }.orEmpty() }
            val fresh = ArrayList<Row>()
            // What a section of an extension's home failed with, said when no section had anything.
            var failed: String? = null
            try {
                if (source.manga != null) {
                    ensure(source)
                    launch { try { loadCategories(source) } catch (e: CancellationException) { throw e } catch (_: Throwable) { silent[source.id] = true } }
                    for (section in source.sections) {
                        val page = try { mangaPage(source, section, 1) } catch (e: CancellationException) { throw e } catch (t: Throwable) { if (section == MangaParts.POPULAR) throw t else continue }
                        if (page.items.isNotEmpty()) { fresh += Row(if (section == MangaParts.LATEST) tr("Latest") else tr("Popular"), page.items, section, page.more); if (rows.size <= fresh.size) publish(fresh) }
                    }
                } else if (source.novel) {
                    for (section in source.sections) {
                        val page = try { novelPage(source, section, 1) } catch (e: CancellationException) { throw e } catch (t: Throwable) { if (section == NovelParts.POPULAR) throw t else continue }
                        if (page.items.isNotEmpty()) { fresh += Row(if (section == NovelParts.LATEST) tr("Latest") else tr("Popular"), page.items, section, page.more); if (rows.size <= fresh.size) publish(fresh) }
                    }
                } else if (source.sky) {
                    fresh += SkyParts.rows(sky.call(skyOf(source), "getHome", emptyList(), 45_000), source)
                    publish(fresh)
                } else if (source.server != null) {
                    fresh += library.shelf(source).rows()
                    publish(fresh)
                } else if (source.addon != null) {
                    for (c in addonOf(source).catalogs.filter { !it.needs }) {
                        val page = try { addonPage(source, c, 1) } catch (e: CancellationException) { throw e } catch (_: Throwable) { continue }
                        val label = c.name.ifEmpty { tr("Titles") }.let { n -> if (fresh.any { it.name == n }) "$n · ${typeName(if (c.type == "movie") tr("Films") else tr("Series"))}" else n }
                        if (page.items.isNotEmpty() && fresh.none { it.name == label }) { fresh += Row(label, page.items, c.type + "|" + c.id, page.more); if (rows.size <= fresh.size) publish(fresh) }
                    }
                } else {
                val path = ensure(source)
                launch { try { loadCategories(source) } catch (e: CancellationException) { throw e } catch (_: Throwable) { silent[source.id] = true } }
                val sections: List<String?> = source.sections.distinct().ifEmpty { listOf(null) }
                for (section in sections) {
                    val got = withContext(Dispatchers.Default) {
                        call("mainPage") { put("provider", source.name); put("plugin", path); put("page", 1); section?.let { put("section", it) } }
                            .arr("sections").mapNotNull { e ->
                                val o = e.jsonObject
                                o.str("error")?.let { failed = failed ?: it }
                                val items = o.arr("items").mapNotNull { title(it.jsonObject, source) }.distinctBy { it.url }
                                if (items.isEmpty()) null else Row(o.str("name") ?: "", items, section, o.flag("hasNext"))
                            }
                    }
                    for (r in got) if (fresh.none { it.name == r.name }) fresh += r
                    // While cached rows show, they are replaced in one go at the end.
                    if (rows.size <= fresh.size) publish(fresh)
                }
                }
                if (fresh.isEmpty()) { checkClock(); if (rows.isEmpty()) homeError = failed ?: tr("{1} has nothing to show right now.", source.name) }
                else { publish(fresh); withContext(Dispatchers.Default) { platform.write(file, json.encodeToString<List<Row>>(fresh)) } }
            } catch (e: CancellationException) { throw e } catch (t: Throwable) {
                checkClock(); if (rows.isEmpty()) homeError = t.message ?: tr("Could not load {1}", source.name)
            } finally { if (coroutineContext.isActive) homeLoading = false }
        }
    }

    /** A home row's pages; a refreshed row starts over. */
    private val rowPages = HashMap<String, Pair<Row, Pager>>()
    fun pages(row: Row): Pager? {
        val source = current ?: return null
        val key = source.id + "|" + row.name
        rowPages[key]?.let { (of, pager) -> if (of === row) return pager else pager.stop() }
        val pager = Pager(scope, Page(row.items, row.more)) { page ->
            if (source.manga != null) return@Pager mangaPage(source, row.section ?: MangaParts.POPULAR, page)
            if (source.novel) return@Pager novelPage(source, row.section ?: NovelParts.POPULAR, page)
            if (source.sky) return@Pager Page(emptyList(), false)
            if (source.server != null) return@Pager library.shelf(source).page(row.section ?: "", page)
            if (source.addon != null) {
                val c = addonOf(source).catalogs.first { it.type + "|" + it.id == row.section }
                return@Pager addonPage(source, c, page)
            }
            val path = ensure(source)
            withContext(Dispatchers.Default) {
                val lists = call("mainPage") { put("provider", source.name); put("plugin", path); put("page", page); row.section?.let { put("section", it) } }.arr("sections").map { it.jsonObject }
                // A section can answer with several lists; a page may also name its list anew when there is one.
                val o = lists.firstOrNull { it.str("name") == row.name } ?: lists.singleOrNull()
                o?.str("error")?.let { throw EngineError(it) }
                Page(o?.arr("items").orEmpty().mapNotNull { title(it.jsonObject, source) }, o?.flag("hasNext") == true)
            }
        }
        rowPages[key] = row to pager
        return pager
    }

    /** Sources with live channels: Live TV's, besides the playlists. */
    val liveSources get() = homeSources.filter { "Live" in it.types && it.manga == null && it.server == null }
    /** A source's live channels, each with the row it was in, from the first page of its home: a source of only live channels gives all of it. */
    suspend fun liveChannels(source: Source): List<Pair<String, Title>> {
        val only = source.types.all { it == "Live" }
        fun mine(t: Title) = only || t.type == "Live"
        val got: List<Pair<String, Title>> = if (source.addon != null) addonOf(source).catalogs.filter { !it.needs && (it.type == "tv" || it.type == "channel") }
            .flatMap { c -> runCatching { addonPage(source, c, 1).items }.getOrDefault(emptyList()).map { c.name to it.copy(type = "Live") } }
        else if (source.sky) SkyParts.rows(sky.call(skyOf(source), "getHome", emptyList(), 45_000), source).flatMap { r -> r.items.filter(::mine).map { r.name to it.copy(type = "Live") } }
        else {
            val path = ensure(source)
            withContext(Dispatchers.Default) {
                source.sections.distinct().ifEmpty { listOf(null) }.flatMap { section ->
                    runCatching { call("mainPage") { put("provider", source.name); put("plugin", path); put("page", 1); section?.let { put("section", it) } } }.getOrNull()
                        ?.arr("sections").orEmpty().flatMap { e -> val o = e.jsonObject; o.arr("items").mapNotNull { title(it.jsonObject, source) }.filter(::mine).map { (o.str("name") ?: "") to it.copy(type = "Live") } }
                }
            }
        }
        return got.distinctBy { it.second.url }
    }
    val live = LiveTv(this)
    /** Music: its sources, the queue and what plays. */
    val music = MusicStore(this)
    internal val videoImpressions = RecentImpressions()
    /** Every extension there is to install, from the directory's lists. */
    val discovery = Discovery(this)
    fun setPlaylists(block: (List<Playlist>) -> List<Playlist>) = change { it.copy(playlists = block(it.playlists)) }

    /** The current source's own categories, by source id. */
    val categories = mutableStateMapOf<String, List<Category>>()
    /** Sources that didn't tell theirs. */
    val silent = mutableStateMapOf<String, Boolean>()

    /** A manga source's own settings, as its screen has them. */
    suspend fun mangaSettings(source: Source): List<MangaSetting> {
        ensure(source)
        return MangaSetting.of(mangaCall("settings") { put("source", source.manga) } as? JsonArray ?: JsonArray(emptyList()))
    }
    /** Set as the source's own screen sets it, which may say no; its settings as they are after. */
    suspend fun setMangaSetting(source: Source, key: String, value: JsonElement): List<MangaSetting> {
        ensure(source)
        val now = MangaSetting.of(mangaCall("setting") { put("source", source.manga); put("key", key); put("value", value) } as? JsonArray ?: JsonArray(emptyList()))
        source.manga?.let { m -> sync.settings(mapOf(settingKey("m", m, key) to settingEntry(source.plugin, m, key, value))) }
        return now
    }
    /** Its settings closed: the extension starts anew so that they apply, as CloudStream's do. */
    fun mangaSettingsClosed(i: Installed) = scope.launch {
        if (loaded.remove(i.path)) runCatching { mangaCall("load") { put("path", i.path) }; loaded.add(i.path) }
        known.keys.removeAll { k -> i.sources.any { k.startsWith(it.id + "|") } }
        categories.keys.removeAll { k -> i.sources.any { it.id == k } }
        if (i.sources.any { it.id == current?.id }) showHome()
    }

    /** A chapter's pages: [Episode.data] is the chapter as its source gave it. */
    suspend fun mangaPages(t: Title, e: Episode, online: Boolean = false): List<MangaPage> {
        // Downloaded: read from this device, no source needed.
        if (!online) downloads.pagesOf(t, e.data)?.let { got -> return got.mapIndexed { i, f -> MangaPage(i, "local:$f", null) } }
        val source = source(t.source)?.takeIf { it.manga != null } ?: throw EngineError(tr("Its source is not installed"))
        ensure(source)
        val chapter = json.parseToJsonElement(e.data)
        return (mangaCall("pages") { put("source", source.manga); put("chapter", chapter) } as? JsonArray).orEmpty().mapNotNull { x ->
            val o = x as? JsonObject ?: return@mapNotNull null
            MangaPage(o.int("index") ?: return@mapNotNull null, o.str("url").orEmpty(), o.str("image")?.ifEmpty { null })
        }
    }
    /**
     * The source's own page for a manga's chapter, or (with no [e]) for the title, where its comments are: as its
     * extension makes it. Null where it has none, or the source isn't here.
     */
    suspend fun mangaWeb(t: Title, e: Episode?): String? {
        if (e == null) return (known(t) ?: runCatching { details(t) }.getOrNull())?.ids?.get("web")?.takeIf { it.startsWith("http") }
        val source = source(t.source)?.takeIf { it.manga != null } ?: return null
        return runCatching { ensure(source); (mangaCall("web") { put("source", source.manga); put("chapter", json.parseToJsonElement(e.data)) } as? JsonPrimitive)?.contentOrNull }
            .getOrNull()?.takeIf { it.startsWith("http") }
    }
    /**
     * A manga or anime source that asks to be opened in a web view first (Mihon's way: "Open in WebView…", a check of
     * the site's own, as BatCave's): [t]'s page on its site (the site's, with none) shown to the person, loaded as its
     * extension loads it, and what it left given to the extension's requests. True once they have been there.
     */
    suspend fun openSite(source: Source, t: Title?): Boolean {
        if (source.manga == null) return false
        val url = runCatching { ensure(source); (mangaCall("site") { put("source", source.manga); put("url", t?.url.orEmpty()) } as? JsonPrimitive)?.contentOrNull }
            .getOrNull()?.takeIf { it.startsWith("http") } ?: return false
        val agent = source.headers?.entries?.firstOrNull { it.key.equals("User-Agent", true) }?.value
        val cookies = platform.visit(url, agent) ?: return false
        // Where the browser's cookies aren't the extensions' own (a computer's, an iPhone's engine).
        if (platform.readsJars && cookies.isNotEmpty()) runCatching { mangaCall("cookies") { put("url", url); putJsonObject("cookies") { cookies.forEach { (k, v) -> put(k, v) } } } }
        return true
    }
    /** A page's picture, kept on this device for a while: its file. */
    suspend fun mangaImage(t: Title, p: MangaPage, dir: String? = null): String {
        if (p.url.startsWith("local:")) return p.url.removePrefix("local:")
        val source = source(t.source)?.takeIf { it.manga != null } ?: throw EngineError(tr("Its source is not installed"))
        ensure(source)
        return (mangaCall("image") { put("source", source.manga); put("index", p.index); put("url", p.url); p.image?.let { put("image", it) }; dir?.let { put("dir", it) } } as JsonPrimitive).content
    }

    private suspend fun mangaPage(source: Source, section: String, page: Int): Page {
        ensure(source)
        val o = mangaCall(if (section == MangaParts.LATEST) "latest" else "popular") { put("source", source.manga); put("page", page) }
        return MangaParts.page(o.jsonObject, source)
    }

    private fun enc(x: String) = x.encodeToByteArray().joinToString("") { b -> val c = (b.toInt() and 0xff).toChar(); if (c < '\u0080' && (c.isLetterOrDigit() || c in "-_.~")) c.toString() else "%" + c.code.toString(16).uppercase().padStart(2, '0') }
    private var skipOf = HashMap<String, Int>()
    private suspend fun addonPage(source: Source, c: AddonCatalog, page: Int): Page = withContext(Dispatchers.Default) {
        val key = source.addon + c.type + c.id
        if (page == 1) skipOf[key] = 0
        val skip = if (page == 1) 0 else skipOf[key] ?: 0
        val got = parseMetas(platform.fetch("${source.addon}/catalog/${enc(c.type)}/${enc(c.id)}" + (if (skip > 0) "/skip=$skip" else "") + ".json"), source.id)
        skipOf[key] = skip + got.size
        Page(got, c.skip && got.isNotEmpty())
    }
    private suspend fun addonSearch(source: Source, query: String): Page = coroutineScope {
        Page(addonOf(source).catalogs.filter { it.search }.map { c -> async(Dispatchers.Default) { runCatching { parseMetas(platform.fetch("${source.addon}/catalog/${enc(c.type)}/${enc(c.id)}/search=${enc(query)}.json"), source.id) }.getOrDefault(emptyList()) } }.awaitAll().let { lists -> (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } } }.distinctBy { it.url }.sortedByDescending { it.name.equals(query.trim(), true) }, false)
    }
    private suspend fun addonDetails(t: Title): Details = withContext(Dispatchers.Default) {
        val type = t.url.substringBefore('|'); val id = t.url.substringAfter('|')
        // The add-on that listed it first; another may know the title better than one that only lists.
        val own = saved.addons.filter { a -> source(t.source)?.addon == a.base }
        val from = (own + addonsOn).distinct().filter { it.gives("meta", type, id) }
        var partial: Details? = null
        for (a in from) {
            val details = try { parseMeta(platform.fetch("${a.base}/meta/${enc(type)}/${enc(id)}.json"), t) }
                catch (e: CancellationException) { throw e } catch (_: Exception) { null } ?: continue
            if (type != "series" || details.episodes.isNotEmpty()) return@withContext details
            // A catalogue may return only the series poster. Another installed metadata add-on can supply the episodes.
            if (partial == null) partial = details
        }
        // An add-on with streams alone knows nothing of the title: Cinemeta does, by its IMDb id.
        if (id.startsWith("tt") && from.none { "cinemeta" in it.base }) runCatching { parseMeta(platform.fetch("https://v3-cinemeta.strem.io/meta/${enc(type)}/${enc(id)}.json"), t) }.getOrNull()?.let { return@withContext it }
        partial ?: Details(t, null, null, emptyList(), null, t.url, emptyList(), emptyList(), ids = Regex("^tt\\d+").find(id)?.let { mapOf("imdb" to it.value) }.orEmpty())
    }
    /** An add-on's answer: its streams, or a subtitle add-on's subtitles; [refused] where it would not answer (401, 403). */
    private class AddonAnswer(val name: String, val got: AddonStreams?, val subtitles: List<Subtitle>, val refused: Boolean)

    /**
     * The add-ons are asked together, each answer taken as it comes, as Stremio shows them. To play ([quick]), once one has
     * a stream that plays at once the others are given [STREAM_GRACE] ms more, and those still asking come as [lateScrapers]: the
     * slowest is no longer waited for. Otherwise (a list to pick from) all are waited for, each told to [heard] as it answers.
     */
    private suspend fun addonStreams(data: String, heard: ((Stream?, Subtitle?) -> Unit)? = null, quick: Boolean = false): Streams {
        val type = data.substringBefore('|'); val id = data.substringAfter('|')
        val scrapers = nuvioFor(type).isNotEmpty()
        val streamsFrom = addonsOn.filter { it.gives("stream", type, id) }
        val subtitlesFrom = addonsOn.filter { it.gives("subtitles", type, id) }
        val canTorrent = torrents.can
        if (quick) stopScrapers()
        val found = kotlinx.coroutines.channels.Channel<AddonAnswer>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val job = scope.launch {
            // One that refuses (401, 403) is usually one still to be set up on its own page, as ElfHosted's Comet is.
            for (a in streamsFrom) launch(Dispatchers.Default) {
                val r = runCatching { withTimeout(25_000) { parseStreams(platform.fetch("${a.base}/stream/${enc(type)}/${enc(id)}.json"), a.name) } }
                found.send(AddonAnswer(a.name, r.getOrNull() ?: AddonStreams(emptyList(), emptyList()), emptyList(), Regex("HTTP 40[13]").containsMatchIn(r.exceptionOrNull()?.message.orEmpty())))
            }
            for (a in subtitlesFrom) launch(Dispatchers.Default) {
                found.send(AddonAnswer(a.name, null, runCatching { withTimeout(9000) { parseAddonSubtitles(platform.fetch("${a.base}/subtitles/${enc(type)}/${enc(id)}.json")) } }.getOrDefault(emptyList()), false))
            }
        }
        if (quick) scraping = job
        val links = ArrayList<Stream>(); val torrentsGot = ArrayList<Stream>(); val subs = ArrayList<Subtitle>(); val refused = ArrayList<String>()
        var left = streamsFrom.size + subtitlesFrom.size
        var streamsLeft = streamsFrom.size
        fun take(a: AddonAnswer) {
            left--; if (a.got != null) streamsLeft--
            a.got?.let { links += it.links; torrentsGot += it.torrents }
            subs += a.subtitles + a.got?.subtitles.orEmpty()
            if (a.refused) refused += a.name
            if (!canTorrent) a.got?.torrents?.let { t -> leftOut(data, t.map { it.url }) }
            heard?.let { h -> a.got?.links?.forEach { h(it, null) }; if (canTorrent) a.got?.torrents?.forEach { h(it, null) }; (a.subtitles + a.got?.subtitles.orEmpty()).forEach { h(null, it) } }
        }
        var ready = 0L
        try {
            val start = platform.now()
            while (left > 0) {
                val wait = if (!quick) 26_000 - (platform.now() - start) else if (ready == 0L) 26_000 - (platform.now() - start) else STREAM_GRACE - (platform.now() - ready)
                val a = withTimeoutOrNull(wait.coerceAtLeast(1)) { found.receive() } ?: break
                take(a)
                if (ready == 0L && a.got?.links?.any(::playsAtOnce) == true) ready = platform.now()
            }
        } catch (e: CancellationException) { job.cancel(); if (scraping === job) stopScrapers(); throw e }
        // Torrents after the links, and only where this device can play them.
        fun gathered(): List<Stream> = (links + (if (canTorrent) torrentsGot.distinctBy { it.url }.sortedByDescending { seedsIn(it.name) } else emptyList())).distinctBy { it.url }
        val own = gathered()
        if (quick && left > 0 && ready != 0L && own.isNotEmpty()) {
            // The rest go on, told as they answer; they are let go once the player is.
            val late = ArrayList<Stream>(); val lateSubs = ArrayList<Subtitle>(); val known = own.map { it.url }.toMutableSet()
            fun told() = tr("{1} of {2} add-ons answered", streamsFrom.size - streamsLeft, streamsFrom.size)
            if (streamsLeft > 0) lateAsking = told()
            val collect = scope.launch {
                try {
                    while (left > 0) {
                        val a = found.receive()
                        left--; if (a.got != null) streamsLeft--
                        if (!canTorrent) a.got?.torrents?.let { t -> leftOut(data, t.map { it.url }) }
                        val new = (a.got?.links.orEmpty() + (if (canTorrent) a.got?.torrents.orEmpty() else emptyList())).filter { known.add(it.url) }
                        val subsToo = a.subtitles + a.got?.subtitles.orEmpty()
                        if (new.isNotEmpty() || subsToo.isNotEmpty()) { late += new; lateSubs += subsToo; lateScrapers = data to Streams(late.toList(), lateSubs.distinctBy { it.url }, more = scrapers) }
                        if (scraping === job) lateAsking = if (streamsLeft > 0) told() else null
                    }
                } finally { if (scraping === job) { scraping = null; lateAsking = null } }
            }
            job.invokeOnCompletion { if (it is CancellationException) collect.cancel() }
            return Streams(own, subs.distinctBy { it.url }, more = scrapers)
        }
        job.cancel(); if (scraping === job) scraping = null
        // The add-ons' own come first; the scrapers are asked when there are none, or none that plays.
        val scraped = if (own.isEmpty() && scrapers) nuvioStreams(type, id, heard) else null
        val got = own.ifEmpty { scraped?.links.orEmpty() }
        if (got.isEmpty() && torrentsGot.isNotEmpty()) throw EngineError(tr("The add-ons only gave torrents ({1}). Turn torrents on, or add a debrid service, in Settings under Services and keys.", torrentsGot.distinctBy { it.url }.size))
        if (got.isEmpty() && refused.isNotEmpty()) throw EngineError(tr("{1} refused to answer. Set it up on its own page first, then add it again by the address that gives you.", refused.joinToString(", ")))
        if (got.isEmpty() && !scrapers && streamsFrom.isEmpty()) throw EngineError(tr("None of your add-ons gives streams for this title."))
        return Streams(got, (subs + scraped?.subtitles.orEmpty()).distinctBy { it.url }, more = own.isNotEmpty() && scrapers)
    }

    /** Scrapers that are on, for films ("movie") or series. */
    private fun nuvioFor(type: String): List<Pair<NuvioList, Scraper>> { val t = if (type == "movie") "movie" else "tv"; return saved.nuvio.flatMap { l -> l.scrapers.filter { l.on(it) && t in it.types && (it.platforms.isEmpty() || "android" in it.platforms) && "android" !in it.not }.map { l to it } } }
    private val tmdb = HashMap<String, String?>()
    /** Cinemeta knows each title's TMDB number. */
    private suspend fun tmdbOf(type: String, imdb: String): String? {
        val kind = if (type == "movie") "movie" else "series"
        tmdb[imdb]?.let { return it }
        val n = try { withTimeout(8000) { parseMeta(platform.fetch("https://v3-cinemeta.strem.io/meta/$kind/$imdb.json"), Title("", "$kind|$imdb", ""))?.ids?.get("tmdb") } } catch (e: TimeoutCancellationException) { null } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        if (n != null) tmdb[imdb] = n
        return n
    }
    /** How a search of many is getting on. */
    var asking by mutableStateOf<String?>(null); private set
    private val scripts = HashMap<String, Pair<Long, String>>()
    private val scriptRoom = kotlinx.coroutines.sync.Semaphore(if (platform.lowMemory) 4 else 10)
    private var polyfill: String? = null
    private suspend fun script(url: String): String = scripts[url]?.takeIf { platform.now() - it.first < 3_600_000 }?.second ?: platform.fetch(url).also { scripts[url] = platform.now() to it }

    /** Scrapers still answering after the player was given what came first, and what they have found since: by "type|id". */
    var lateScrapers by mutableStateOf<Pair<String, Streams>?>(null); private set
    /** How those still asking are getting on, while they are. */
    var lateAsking by mutableStateOf<String?>(null); private set
    private var scraping: Job? = null
    /** The player has gone, or moved to another episode: the scrapers still asking are let go. */
    fun stopScrapers() { if (scraping != null) asking = null; scraping?.cancel(); scraping = null; lateScrapers = null; lateAsking = null }

    /**
     * As many at once as the device bears, each given a minute as Nuvio gives it. What is found by a few seconds after the
     * first stream is answered at once; the rest keep asking and come as [lateScrapers], unless the player lets them go.
     */
    private suspend fun nuvioStreams(type: String, id: String, heard: ((Stream?, Subtitle?) -> Unit)? = null): Streams {
        val none = Streams(emptyList(), emptyList())
        val p = id.split(':')
        val imdb = p[0].takeIf { it.startsWith("tt") } ?: return none
        val number = tmdbOf(type, imdb) ?: return none
        val js = nuvioPolyfill()
        val season = p.getOrNull(1)?.toIntOrNull() ?: 1; val episode = p.getOrNull(2)?.toIntOrNull() ?: 1
        val key = saved.keys.tmdb.ifEmpty { TrackerIds.tmdb }
        val asked = nuvioFor(type)
        stopScrapers()
        val found = kotlinx.coroutines.channels.Channel<Streams>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val out = ArrayList<Stream>(); val subs = ArrayList<Subtitle>(); var left = asked.size
        fun told() = if (left == 0) null else if (out.isEmpty()) tr("{1} of {2} scrapers answered", asked.size - left, asked.size) else tr("{1} of {2} scrapers answered, streams so far: {3}", asked.size - left, asked.size, out.size)
        fun say() { asking = told() }
        val job = scope.launch {
            for ((l, s) in asked) launch(Dispatchers.Default) {
                // A scraper that says it takes "series" is asked for one by that word, as Nuvio asks it.
                val call = if (type == "movie") nuvioCall(number, "movie", null, null) else nuvioCall(number, if (s.series) "series" else "tv", season, episode)
                scriptRoom.acquire()
                val got = try { platform.nuvio(js, script(scraperAddress(l.url, s.file)), s.id, l.settingsOf(s), key, call, 60_000).let { Streams(parseNuvioStreams(it, s.name), parseNuvioSubtitles(it)) } } catch (e: CancellationException) { throw e } catch (_: Throwable) { none } finally { scriptRoom.release() }
                found.send(got)
            }
        }
        scraping = job
        say()
        try {
            val start = platform.now(); var first = 0L
            while (left > 0) {
                // A list that shows each as it comes waits for them all; it can be picked from meanwhile.
                val wait = if (heard != null) Long.MAX_VALUE else if (first == 0L) 40_000 - (platform.now() - start) else minOf(6000 - (platform.now() - first), 40_000 - (platform.now() - start))
                val got = withTimeoutOrNull(wait.coerceAtLeast(1)) { found.receive() } ?: break
                left--; out += got.links; subs += got.subtitles; say()
                heard?.let { h -> got.links.forEach { h(it, null) }; got.subtitles.forEach { h(null, it) } }
                if (first == 0L && out.isNotEmpty()) first = platform.now()
            }
        } catch (e: CancellationException) { if (scraping === job) stopScrapers(); throw e }
        asking = null
        fun gathered() = Streams(out.distinctBy { it.url }, subs.distinctBy { it.url })
        if (left == 0) { if (scraping === job) scraping = null; return gathered() }
        // The rest go on, told as they answer; they are let go once the player is.
        val now = gathered()
        val where = "$type|$id"; val late = ArrayList<Stream>(); val lateSubs = ArrayList<Subtitle>()
        lateAsking = told()
        val collect = scope.launch {
            try {
                while (left > 0) {
                    val got = found.receive()
                    left--; out += got.links
                    if (got.links.isNotEmpty() || got.subtitles.isNotEmpty()) { late += got.links; lateSubs += got.subtitles; lateScrapers = where to Streams(late.toList(), lateSubs.distinctBy { it.url }) }
                    if (scraping === job) lateAsking = told()
                }
            } finally { if (scraping === job) { scraping = null; lateAsking = null } }
        }
        job.invokeOnCompletion { if (it is CancellationException) collect.cancel() }
        return now
    }
    fun addNuvio(input: String) = scope.async {
        if (input.isBlank() || busy["nuvio"] == true) return@async false
        busy["nuvio"] = true
        var took = false
        try {
            // A short code or a page's address, or the list itself.
            val url = nuvioAddress(input)
            val l = withContext(Dispatchers.Default) { parseNuvio(url, platform.fetch(url)) }
            if (l == null) notice = tr("That address is not a Nuvio list")
            else {
                took = true
                val had = saved.nuvio.firstOrNull { it.url == url }
                change { s -> s.copy(nuvio = if (had != null) s.nuvio.map { if (it.url == url) l.copy(turned = had.turned, values = had.values.filterKeys { id -> l.scrapers.any { it.id == id } }) else it } else s.nuvio + l) }
                scripts.clear(); notice = if (had != null) tr("{1} refreshed", l.name) else tr("{1} added, {2} scrapers", l.name, l.scrapers.size)
            }
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { notice = tr("That list didn't answer") } finally { busy.remove("nuvio") }
        took
    }
    private suspend fun nuvioPolyfill() = polyfill ?: com.cinexdr.res.Res.readBytes("files/nuvio.js").decodeToString().also { polyfill = it }

    /** The settings a scraper describes for itself. */
    suspend fun scraperForm(l: NuvioList, s: Scraper): Result<List<ScraperField>> = runCatching {
        withContext(Dispatchers.Default) { platform.nuvio(nuvioPolyfill(), script(scraperAddress(l.url, s.file)), s.id, l.settingsOf(s), saved.keys.tmdb, nuvioFormCall, 15_000) }
    }.mapCatching { parseScraperForm(it).getOrThrow() }
    /** A scraper's settings as set; empty is as it came. */
    fun setScraper(l: NuvioList, s: Scraper, values: JsonObject) {
        change { x -> x.copy(nuvio = x.nuvio.map { if (it.url != l.url) it else it.copy(values = if (values.isEmpty()) it.values - s.id else it.values + (s.id to values)) }) }
        tested.remove(l.url + "|" + s.id); testFound.remove(l.url + "|" + s.id)
    }

    /** What the last try of each scraper found, by list and scraper. */
    val tested = mutableStateMapOf<String, String>()
    /** Whether that try found streams. */
    val testFound = mutableStateMapOf<String, Boolean>()
    /** Asks a scraper for a well known title, as Play would: The Matrix, or Breaking Bad's first episode. */
    fun testScraper(l: NuvioList, s: Scraper) = scope.launch {
        val k = l.url + "|" + s.id
        if (busy["test:$k"] == true) return@launch
        busy["test:$k"] = true; tested.remove(k); testFound.remove(k)
        try {
            val film = "movie" in s.types
            val call = if (film) nuvioCall("603", "movie", null, null) else nuvioCall("1396", "tv", 1, 1)
            val text = withContext(Dispatchers.Default) { platform.nuvio(nuvioPolyfill(), script(scraperAddress(l.url, s.file)), s.id, l.settingsOf(s), saved.keys.tmdb, call, 30_000) }
            val error = runCatching { Json.parseToJsonElement(text).jsonObject["error"]?.jsonPrimitive?.contentOrNull }.getOrNull()
            val found = parseNuvioStreams(text, s.name)
            val name = if (film) "The Matrix" else "Breaking Bad"
            testFound[k] = found.isNotEmpty()
            tested[k] = when {
                found.isNotEmpty() -> found.maxOf { it.quality }.let { q -> if (q > 0) tr("{1} for {2}, best {3}p", counted(found.size, "stream"), name, q) else tr("{1} for {2}", counted(found.size, "stream"), name) }
                error != null -> tr("It failed: {1}", error)
                else -> tr("It found nothing for {1}", name)
            }
        } catch (e: CancellationException) { throw e } catch (t: Throwable) { testFound[k] = false; tested[k] = tr("It failed: {1}", t.message ?: t::class.simpleName.orEmpty()) } finally { busy.remove("test:$k") }
    }

    fun removeNuvio(l: NuvioList) = change { s -> s.copy(nuvio = s.nuvio.filter { it.url != l.url }) }
    fun turn(l: NuvioList, s: Scraper) = change { x -> x.copy(nuvio = x.nuvio.map { if (it.url != l.url) it else it.copy(turned = if (s.id in it.turned) it.turned - s.id else it.turned + s.id) }) }
    fun turnAll(l: NuvioList, on: Boolean) = change { x -> x.copy(nuvio = x.nuvio.map { if (it.url != l.url) it else it.copy(turned = it.scrapers.filter { s -> s.enabled != on }.map { s -> s.id }) }) }

    private suspend fun loadCategories(source: Source) {
        if (categories.containsKey(source.id)) return
        if (source.sky || source.novel) { categories[source.id] = emptyList(); return }
        if (source.manga != null) {
            ensure(source)
            val got = listOfNotNull((mangaCall("filters") { put("source", source.manga) } as? JsonArray)?.let { MangaParts.category(it) })
            categories[source.id] = got
            if ((source.id in saved.categorised) != got.isNotEmpty()) change { it.copy(categorised = if (got.isEmpty()) it.categorised - source.id else it.categorised + source.id) }
            return
        }
        val path = ensure(source)
        val got = withContext(Dispatchers.Default) {
            fun choices(o: JsonObject, k: String) = o.arr(k).map { it.jsonObject }.mapNotNull { c -> Choice(c.str("value") ?: return@mapNotNull null, c.str("label") ?: "") }
            call("categories") { put("provider", source.name); put("plugin", path) }.arr("categories").map { it.jsonObject }.mapNotNull { c ->
                Category(
                    c.str("id") ?: return@mapNotNull null, c.str("name") ?: return@mapNotNull null,
                    c.arr("filters").map { it.jsonObject }.mapNotNull { f -> CategoryFilter(f.str("key") ?: return@mapNotNull null, f.str("name") ?: "", choices(f, "options")) },
                    choices(c, "sorts"),
                )
            }
        }
        categories[source.id] = got
        if ((source.id in saved.categorised) != got.isNotEmpty()) change { it.copy(categorised = if (got.isEmpty()) it.categorised - source.id else it.categorised + source.id) }
    }

    fun categoryPages(source: Source, category: Category, filters: Map<String, String>, query: String) = Pager(scope, null) { page ->
        if (source.sky || source.novel) return@Pager Page(emptyList(), false)
        if (source.manga != null) {
            ensure(source)
            return@Pager MangaParts.page(mangaCall("search") {
                put("source", source.manga); put("page", page); put("query", query)
                // The sort says its own place.
                put("set", buildJsonObject { filters.forEach { (k, v) -> if (k == "sort") put(v.substringBefore('|'), v.substringAfter('|')) else put(k, v) } })
            }.jsonObject, source)
        }
        val path = ensure(source)
        withContext(Dispatchers.Default) {
            val o = call("categoryPage") {
                put("provider", source.name); put("plugin", path); put("category", category.id); put("page", page); put("query", query)
                put("filters", buildJsonObject { filters.forEach { (k, v) -> put(k, v) } })
            }
            Page(o.arr("items").mapNotNull { title(it.jsonObject, source) }, o.flag("hasNext"))
        }
    }

    private fun publish(fresh: List<Row>) { val next = fresh.toList(); if (next != rows) rows = next }

    val finder = Finder(scope, if (platform.lowMemory) 4 else 8) { s, q -> search(s, q) }

    /** Searches [only], or every source with the one in use first. */
    /** [text] looked for in [only], or the category's sources ([everywhere]: all of them), the one in use first. */
    fun find(text: String, only: Source?, other: String? = null, everywhere: Boolean = false) {
        val now = current
        val m = prefs.mediaNow
        val pool = if (everywhere || m == Media.Music) sources else sources.filter { m in prefs.mediaOf(it) }
        finder.run(text, if (only != null) listOf(only) else listOfNotNull(now?.takeIf { n -> pool.any { it.id == n.id } }) + pool.filter { it.id != now?.id }, other)
    }

    /** A source's answer to [query], or null when it has none. */
    suspend fun search(source: Source, query: String): Pager? {
        if (source.manga != null) {
            suspend fun manga(n: Int): Page { ensure(source); return MangaParts.page(mangaCall("search") { put("source", source.manga); put("page", n); put("query", query) }.jsonObject, source) }
            val first = manga(1)
            return if (first.items.isEmpty()) null else Pager(scope, first, ::manga)
        }
        if (source.addon == ADDON_STREAMS) return null
        if (source.novel) {
            suspend fun novel(n: Int) = NovelParts.page(novels.call(skyOf(source), "search", JsonArray(listOf(JsonPrimitive(query), JsonPrimitive(n))), 45_000), source)
            val first = novel(1)
            return if (first.items.isEmpty()) null else Pager(scope, first, ::novel)
        }
        if (source.sky) return SkyParts.titles(sky.call(skyOf(source), "search", listOf(query), 45_000), source).let { got -> if (got.isEmpty()) null else Pager(scope, Page(got, false)) { Page(emptyList(), false) } }
        if (source.addon != null) return addonSearch(source, query).let { p -> if (p.items.isEmpty()) null else Pager(scope, p) { Page(emptyList(), false) } }
        if (source.server != null) return library.shelf(source).search(query).let { l -> if (l.isEmpty()) null else Pager(scope, Page(l, false)) { Page(emptyList(), false) } }
        suspend fun page(n: Int): Page {
            val path = ensure(source)
            return withContext(Dispatchers.Default) {
                val o = call("search") { put("provider", source.name); put("plugin", path); put("query", query); put("page", n) }
                Page(o.arr("items").mapNotNull { title(it.jsonObject, source) }, o.flag("hasNext"))
            }
        }
        val first = page(1)
        return if (first.items.isEmpty()) null else Pager(scope, first, ::page)
    }

    fun known(t: Title) = known[t.key]

    /** Loads under way, shared: a finger's touch starts one ([warm]) and the page that opens waits on the same. */
    private val loading = HashMap<String, Deferred<Details>>()
    /** CineXDR+: begun as a title is touched, so its page is ready sooner. */
    fun warm(t: Title) { if (known[t.key] == null && t.key !in loading) scope.launch { runCatching { details(t) } } }
    suspend fun details(t: Title): Details = known[t.key] ?: try {
        val job = loading.getOrPut(t.key) { scope.async { loadDetails(t) } }
        (try { job.await() } finally { if (loading[t.key] === job && job.isCompleted) loading.remove(t.key) }).also {
            known[t.key] = it
            if (known.size > 60) known.remove(known.keys.first())
            arriving.remove(t.key)?.complete(it)
        }
    } catch (e: Throwable) { arriving.remove(t.key)?.complete(null); throw e }
    /** Those asked for by whoever waits on them ([detailsHere]), without asking the source again. */
    private val arriving = HashMap<String, CompletableDeferred<Details?>>()
    /** [t]'s details once its page has them: none if they couldn't be had, or don't come within a minute. */
    private suspend fun detailsHere(t: Title): Details? = known[t.key] ?: withTimeoutOrNull(60_000) { arriving.getOrPut(t.key) { CompletableDeferred() }.await() }

    val downloads = Downloads(this, platform, scope)
    val selfUpdate = Updates(this, platform, scope)
    val explore = Explore(platform, scope) { saved.keys.tmdb }
    val trailers = Trailers(platform)
    /** Its streams just found, for the player to begin with. */
    private var trailerJust: Triple<String, Long, Streams>? = null
    /**
     * [t]'s trailer, to play here: IMDb's by the IMDb id it has or is found to have (as for skip times); the source's own;
     * TMDB's or AniList's; Cinemeta's; else what YouTube finds for its name. The first that has a video that plays without
     * signing in. A YouTube video that plays only on YouTube's own page is given as [TrailerFound.page].
     */
    suspend fun trailer(t: Title, d: Details?, guess: Deferred<String?>? = null): TrailerFound {
        val film = t.isFilm || d != null && d.episodes.isEmpty() && d.movieData != null
        val anime = t.type == "Anime" || t.type == "OVA" || t.type == "AnimeMovie" || t.source == ANILIST
        var page: String? = null
        suspend fun tryIt(data: String?): TrailerFound? {
            if (data == null) return null
            // IMDb's videos play: its addresses are asked for when it is played, not to show that there is one.
            if (data.startsWith("imdb:")) { keepTrailer(t, data); return TrailerFound(data, null, null) }
            val got = try { trailers.streams(data) } catch (e: CancellationException) { throw e } catch (_: Throwable) { return null }
            if (got.links.isEmpty()) { if (data.startsWith("yt:") && page == null) page = "https://www.youtube.com/watch?v=" + data.removePrefix("yt:"); return null }
            keepTrailer(t, data); trailerJust = Triple(data, platform.now(), got)
            return TrailerFound(data, got, null, platform.now())
        }
        fun yt(url: String?) = url?.let { youTubeId(it) }?.let { "yt:$it" }
        suspend fun quietly(f: suspend () -> String?): String? = try { f() } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        val imdb = d?.ids?.get("imdb")?.takeIf { it.startsWith("tt") } ?: guess?.let { quietly { it.await() } } ?: quietly { if (t.explored && d == null) null else idsOf(t, d, film)["imdb"] }
            // Anime known by its MyAnimeList id isn't matched for skip times; its name is, for this.
            ?: if (anime && prefs.matchNames) quietly { surely(t.name, t.year ?: d?.title?.year, film, matches(lookupName(t.name), film))?.imdb } else null
        imdb?.let { i -> tryIt(quietly { trailers.imdbVideo(i) }?.let { "imdb:$it" }) }?.let { return it }
        for (own in d?.trailers.orEmpty()) tryIt(yt(own) ?: own.takeIf { it.startsWith("http") && youTubeId(it) == null })?.let { return it }
        tryIt(yt(explore.about(t)?.trailer))?.let { return it }
        val tmdb = d?.ids?.get("tmdb") ?: t.url.substringAfter('/').takeIf { t.source == TMDB }
        if (tmdb != null && t.source != TMDB) tryIt(yt(quietly { explore.youTubeOf(tmdb, film) }))?.let { return it }
        val mal = d?.ids?.get("mal"); val anilist = d?.ids?.get("anilist") ?: t.url.takeIf { t.source == ANILIST }
        if ((mal != null || anilist != null) && t.source != ANILIST) tryIt(yt(quietly { explore.animeTrailer(anilist, mal) }))?.let { return it }
        if (imdb != null) tryIt(yt(quietly { cinemetaTrailer(imdb, film) }))?.let { return it }
        tryIt(quietly { trailers.youTubeSearch(d?.title?.name ?: t.name, t.year ?: d?.title?.year, anime) }?.let { "yt:$it" })?.let { return it }
        return TrailerFound(null, null, page)
    }
    /** [trailer], looked for once a title while the app is open, by its page's button and its picture alike. */
    internal val trailerLooks = HashMap<String, Deferred<TrailerFound>>()
    /**
     * Begun as the page opens, before its details are there: one found before (kept on the device) at once; else its name is
     * matched on IMDb while the source is still asked, and the rest once the page has the details.
     */
    fun trailerSoon(t: Title, d: Details? = null): Deferred<TrailerFound> = run { if (d != null) arriving.remove(t.key)?.complete(d) }.let { trailerLooks.getOrPut(t.key) {
        scope.async {
            try {
                trailersKept.await()[t.key]?.let { return@async TrailerFound(it, null, null) }
                val film = t.isFilm
                val guess = if (d == null && !t.explored && prefs.matchNames) async { try { surely(t.name, t.year, film, matches(lookupName(t.name), film))?.imdb } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } } else null
                trailer(t, d ?: detailsHere(t), guess)
            } catch (e: CancellationException) { throw e } catch (_: Throwable) { TrailerFound(null, null, null) }
        }
    } }
    /** Trailers found, by title: the latest 400, on the device (not synced: found again anywhere). */
    private val trailersKept: Deferred<LinkedHashMap<String, String>> = scope.async {
        LinkedHashMap(withContext(Dispatchers.Default) { platform.read("trailers.json")?.let { runCatching { json.decodeFromString<Map<String, String>>(it) }.getOrNull() } }.orEmpty())
    }
    private fun keepTrailer(t: Title, data: String) {
        scope.launch {
            val all = trailersKept.await()
            if (all[t.key] == data) return@launch
            all.remove(t.key); all[t.key] = data
            while (all.size > 400) all.remove(all.keys.first())
            val text = json.encodeToString(all.toMap())
            withContext(Dispatchers.Default) { runCatching { platform.write("trailers.json", text) } }
        }
    }
    /** What [t]'s trailer plays now: as found, else asked again once that is a while ago (its addresses age). */
    suspend fun trailerStreams(t: Title, d: Details?): Streams? {
        val f = trailerSoon(t, d).await(); val data = f.data ?: return null
        return if (platform.now() - f.at < 120_000) f.streams else trailers.streams(data)
    }
    /** The YouTube trailer Cinemeta names for an IMDb id. */
    private suspend fun cinemetaTrailer(imdb: String, film: Boolean): String? {
        for (kind in if (film) listOf("movie", "series") else listOf("series", "movie")) {
            val m = runCatching { Json.parseToJsonElement(platform.fetch("https://v3-cinemeta.strem.io/meta/$kind/$imdb.json")).jsonObject["meta"] as? JsonObject }.getOrNull() ?: continue
            val id = (m["trailerStreams"] as? JsonArray)?.firstNotNullOfOrNull { ((it as? JsonObject)?.get("ytId") as? JsonPrimitive)?.contentOrNull }
                ?: (m["trailers"] as? JsonArray)?.firstNotNullOfOrNull { ((it as? JsonObject)?.get("source") as? JsonPrimitive)?.contentOrNull }
            if (id != null) return "https://www.youtube.com/watch?v=$id"
        }
        return null
    }
    val torrents = Torrents(platform, { saved.keys }, { prefs.torrents })
    /**
     * Torrents a source gave that this device can't play (no debrid key, peers off), by what they play: left out of the
     * list, but told of there (and when they were all it gave), so that they aren't thought missing.
     */
    val leftOut = mutableStateMapOf<String, Set<String>>()
    private fun leftOut(data: String, urls: Collection<String>) {
        if (urls.isEmpty()) return
        if (leftOut.size > 40 && data !in leftOut) leftOut.clear()
        leftOut[data] = leftOut[data].orEmpty() + urls
    }
    /** How many of [data]'s torrents were left out, where they still can't play here. */
    fun leftOutOf(data: String) = if (torrents.can) 0 else leftOut[data]?.size ?: 0
    /** Where a source gave nothing but torrents that can't play here: that, and how they would. */
    fun onlyTorrents(data: String): String? = leftOutOf(data).takeIf { it > 0 }?.let { n ->
        if (platform.torrents) tr("This source only gave torrents ({1}). Turn torrents on, or add a debrid service, in Settings under Services and keys.", n)
        else tr("This source only gave torrents ({1}). Add a debrid service in Settings, under Services and keys.", n)
    }
    /** Why [leftOut]'s torrents aren't listed, and how they would be. */
    fun leftOutWhy() = if (platform.torrents) tr("Torrents play through a debrid service, or with peers once that is on: both under Settings, Services and keys.") else tr("This device plays torrents only through a debrid service")
    /** The sources as this person is likely to want them: the one in use, then those watched lately. */
    fun order(): Map<String, Int> = (listOfNotNull(current?.id) + saved.history.map { it.title.source } + sources.map { it.id }).distinct().withIndex().associate { it.value to it.index }
    private suspend fun loadDetails(t: Title): Details {
        if (t.explored) return explore.details(t)
        if (t.source == DIRECT) return Details(t, null, null, emptyList(), null, directData(t.url, null), emptyList(), emptyList())
        if (t.source == LIVE) return Details(t, null, null, emptyList(), null, t.url, emptyList(), emptyList())
        if (t.source == YOUTUBE) return Details(t, null, null, emptyList(), null, t.url, emptyList(), emptyList())
        if (t.source == TRAILER) return Details(t, null, null, emptyList(), null, t.url, emptyList(), emptyList())
        val source = source(t.source) ?: throw missing(t)
        if (source.addon != null) return addonDetails(t)
        if (source.server != null) return library.shelf(source).details(t)
        if (source.sky) {
            val value = sky.call(skyOf(source), "load", listOf(t.url), 45_000)
            SkyParts.ready(value).forEach { (k, v) -> skyReady[source.id + "|" + k] = v }
            return SkyParts.details(value, t, source)
        }
        if (source.novel) return NovelParts.details(novels.call(skyOf(source), "novel", JsonArray(listOf(JsonPrimitive(t.url))), 90_000), t, source)
        if (source.manga != null) {
            ensure(source)
            val o = mangaCall("details") { put("source", source.manga); put("url", t.url) }.jsonObject
            return if (source.anime) MangaParts.animeDetails(t, o, source) else MangaParts.details(t, o, source)
        }
        val path = ensure(source)
        return withContext(Dispatchers.Default) {
            val o = call("load") { put("provider", source.name); put("plugin", path); put("url", t.url) }
            Details(
                t.copy(name = o.str("name") ?: t.name, poster = o.str("posterUrl") ?: t.poster, posterHeaders = o.map("posterHeaders") ?: t.posterHeaders,
                    year = o.int("year") ?: t.year, score = o.num("score") ?: t.score, type = o.str("type") ?: t.type),
                o.str("plot")?.trim()?.replace(Regex("\\s*\\n\\s*"), "  "), o.str("backgroundPosterUrl"), o.strings("tags"), o.int("duration"), o.str("dataUrl"),
                o.arr("episodes").map { it.jsonObject }.mapNotNull { e ->
                    Episode(e.str("name"), e.int("season"), e.int("episode"), e.str("data") ?: return@mapNotNull null, e.str("posterUrl"), e.str("description"), e.str("dub")?.takeIf { it != "None" })
                },
                o.arr("recommendations").mapNotNull { title(it.jsonObject, source) }.distinctBy { it.url },
                o.arr("actors").mapNotNull { it as? JsonObject }.mapNotNull { a ->
                    Person(a.str("name")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null, a.str("image")?.takeIf { it.startsWith("http") }, a.str("roleString")?.takeIf { it.isNotBlank() } ?: (a["voiceActor"] as? JsonObject)?.str("name")?.let { tr("Voice: {1}", it) } ?: a.str("role"),
                        voice = (a["voiceActor"] as? JsonObject)?.str("name")?.trim()?.takeIf { it.isNotEmpty() })
                }.distinctBy { it.name }.take(30),
                o.str("showStatus"), o["nextAiring"] is JsonObject, o.map("syncIds").orEmpty(),
                o.str("contentRating")?.trim()?.takeIf { it.isNotEmpty() && it.length <= 12 }, o.str("logoUrl")?.takeIf { it.startsWith("http") },
                o.arr("trailers").mapNotNull { (it as? JsonObject)?.str("url")?.takeIf { u -> u.startsWith("http") } }.distinct(),
            )
        }
    }

    /** Why a title can't be opened here: its source isn't installed, or is a media server this device doesn't have (Keep watching from another). */
    private fun missing(t: Title) = EngineError(if (t.source.startsWith("$SERVER_PLUGIN/")) tr("{1} is one of your media servers. Add it on this device in Settings, Media servers", t.source.substringAfter('/')) else tr("Its source is not installed"))

    /** Links asked for before Play is pressed; what they found so far, and who hears the rest as it comes. Main thread. */
    private class Early(val key: String, val at: Long) {
        lateinit var job: Deferred<Streams?>
        val links = mutableListOf<Stream>(); val subtitles = mutableListOf<Subtitle>()
        val hearing = mutableListOf<(Stream?, Subtitle?) -> Unit>()
        fun heard(l: Stream?, s: Subtitle?) { l?.let { links += it }; s?.let { subtitles += it }; hearing.toList().forEach { it(l, s) } }
    }
    private var early: Early? = null
    /** Asks for the streams of what will likely be played next. One at a time: what was asked before is let go. */
    fun prepare(t: Title, data: String) {
        if (!prefs.early || t.read || downloads.local(t, data) != null) return
        // Many scripts for a title that may only be looked at are too much to ask.
        if (source(t.source)?.addon != null && nuvioFor(data.substringBefore('|')).isNotEmpty()) return
        val key = t.source + "|" + data
        if (early?.let { it.key == key && platform.now() - it.at < 150_000 } == true) return
        early?.job?.cancel()
        val e = Early(key, platform.now())
        e.job = scope.async { try { find(t, data, heard = e::heard) } catch (x: CancellationException) { throw x } catch (_: Throwable) { null } }
        early = e
    }
    /** Links age: ones asked for a while ago, or tried once, are asked for anew. */
    suspend fun streams(t: Title, data: String): Streams {
        downloads.local(t, data)?.let { return it }
        val e = early?.takeIf { it.key == t.source + "|" + data && platform.now() - it.at < 180_000 }
        if (e != null) {
            early = null
            val got = try { e.job.await() } catch (x: CancellationException) { currentCoroutineContext().ensureActive(); null }
            if (got != null && got.links.isNotEmpty()) return got
        }
        return find(t, data, quick = true)
    }
    /** Which sources found streams for others' titles, and which played: those that do are asked first. */
    val worked = Worked(platform, scope)
    /**
     * The installed sources, searched for the same title and episode: a few at a time, those that found streams for others
     * before (of this kind of title) first, then those of the same language. Each one's streams are given to [heard] as it
     * answers (on the caller's thread), until all have or two minutes have passed; all of them at the end.
     */
    suspend fun elsewhere(t: Title, d: Details?, e: Episode, film: Boolean, heard: (Source, Streams) -> Unit = { _, _ -> }): Streams = coroutineScope {
        // A trailer is the title's, not one to look for in the sources; nor a live channel, whose name another source has for something
        // else altogether (a channel of its own, a film), as a user found a failed channel playing another's.
        if (t.trailer || t.source == LIVE || t.type == "Live") return@coroutineScope Streams(emptyList(), emptyList())
        val from = source(t.source)
        val names = listOfNotNull(t.name, d?.title?.name, found(t)?.name).distinct()
        val year = t.year ?: d?.title?.year
        val kind = kindOf(t.type ?: d?.title?.type)
        // Those that failed lately as they were used or checked are left out a day: most of a search's waiting was theirs.
        readChecks()
        val them = sources.filter { it.addon == null && it.manga == null && !it.novel && it.id != t.source && !resting(it.id) }
        val score = worked.scores(them.map { it.id }, kind)
        val all = them.withIndex().sortedWith(compareBy({ -(score[it.value.id] ?: 0.0) }, { if (it.value.lang == from?.lang) 0 else 1 }, { it.index }))
            .map { it.value }.take(if (platform.lowMemory) 10 else 24)
        if (all.isEmpty()) return@coroutineScope Streams(emptyList(), emptyList())
        val room = kotlinx.coroutines.sync.Semaphore(if (platform.lowMemory) 2 else 4)
        val found = kotlinx.coroutines.channels.Channel<Pair<Source, Streams?>>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val runs = all.map { s -> launch(Dispatchers.Default) {
            room.acquire()
            val got = try {
                withTimeout(22_000) {
                    var hit: Title? = null
                    for (n in names) { hit = search(s, n)?.items?.firstOrNull { same(names, year, film, it) }; if (hit != null) break }
                    if (hit == null) null else {
                        val o = details(hit)
                        val data = if (film) o.movieData ?: o.episodes.singleOrNull()?.data else sameEpisode(e, o.episodes)?.data
                        if (data == null) null else find(hit, data).let { x -> x.copy(links = x.links.map { l -> (if (l.name.contains(s.name, true)) l else l.copy(name = s.name + "  " + l.name)).copy(from = s.name) }) }
                    }
                }
            } catch (x: TimeoutCancellationException) { null } catch (x: CancellationException) { throw x } catch (x: Throwable) { used(s.id, x); null } finally { room.release() }
            if (!got?.links.isNullOrEmpty()) used(s.id, null)
            worked.asked(s.id, kind, !got?.links.isNullOrEmpty())
            found.send(s to got?.takeIf { it.links.isNotEmpty() })
        } }
        val links = ArrayList<Stream>(); val subs = ArrayList<Subtitle>(); var left = runs.size; val start = platform.now()
        try {
            while (left > 0) {
                asking = tr("Looking in your other sources, {1} of {2}", runs.size - left, runs.size)
                val got = withTimeoutOrNull((120_000 - (platform.now() - start)).coerceAtLeast(1)) { found.receive() } ?: break
                left--
                got.second?.let { links += it.links; subs += it.subtitles; heard(got.first, it) }
            }
        } finally { runs.forEach { it.cancel() }; asking = null }
        Streams(links.distinctBy { it.url }, subs.distinctBy { it.url })
    }
    /** The others: where a source looks for a title elsewhere, or the scrapers beside add-ons. */
    suspend fun others(t: Title, data: String): Streams {
        val source = source(t.source) ?: return Streams(emptyList(), emptyList())
        if (source.addon != null) return nuvioStreams(data.substringBefore('|'), data.substringAfter('|'))
        return find(t, data, own = false)
    }
    /** Its source's, wherever it is kept. */
    suspend fun links(t: Title, data: String) = find(t, data)
    val lastLinks = LastLinks(platform, scope)
    /**
     * The link [data] last played with, to play again at once, where the person wants it so: not for live channels, files and
     * the person's own servers (found at once anyway), nor where a download of it plays.
     */
    suspend fun lastLink(t: Title, data: String): Streams? {
        if (!prefs.reuseLinks || t.source == DIRECT || t.source == LIVE || t.source == YOUTUBE || t.trailer || t.type == "Live" || source(t.source)?.server != null || downloads.local(t, data) != null) return null
        return lastLinks.of(t.source + "|" + data, prefs.reuseHours)
    }
    fun playedWith(t: Title, data: String, stream: Stream, subtitles: List<Subtitle>) {
        if (t.source == DIRECT || t.source == LIVE || t.source == YOUTUBE || t.trailer || t.type == "Live" || stream.url.startsWith("file:")) return
        lastLinks.keep(t.source + "|" + data, stream, subtitles.filter { !it.url.startsWith("file:") })
    }
    /** To choose one to download: those asked for early, while fresh (and left there for Play), else asked for now. */
    suspend fun linksSoon(t: Title, data: String): Streams {
        val e = early?.takeIf { it.key == t.source + "|" + data && platform.now() - it.at < 180_000 }
        if (e != null) {
            val got = try { e.job.await() } catch (x: CancellationException) { currentCoroutineContext().ensureActive(); null }
            if (got != null && got.links.isNotEmpty()) return got
        }
        return find(t, data)
    }
    /**
     * To pick one before anything plays: each link as it is found ([heard]; main thread), and all of them at the end.
     * Those asked for early for Play are used while fresh: what they found already, then the rest as it comes.
     */
    suspend fun linksAsFound(t: Title, data: String, heard: (Stream?, Subtitle?) -> Unit): Streams {
        val e = early?.takeIf { it.key == t.source + "|" + data && platform.now() - it.at < 180_000 }
        if (e != null) {
            e.links.forEach { heard(it, null) }; e.subtitles.forEach { heard(null, it) }
            e.hearing += heard
            val got = try { e.job.await() } catch (x: CancellationException) { currentCoroutineContext().ensureActive(); null } finally { e.hearing -= heard }
            if (got != null && got.links.isNotEmpty()) return got
        }
        return find(t, data, heard = heard)
    }
    /** Searches for links told as they are found, by the word the engine was given. Main thread. */
    private val told = HashMap<String, (JsonObject) -> Unit>()
    private var tells = 0
    private fun streamOf(l: JsonObject, data: String): Stream? {
        val headers = LinkedHashMap(l.map("headers").orEmpty())
        l.str("referer")?.takeIf { it.isNotBlank() }?.let { r -> if (headers.keys.none { it.equals("referer", true) }) headers["Referer"] = r }
        val s = Stream(l.str("name")?.let(::plainLabel)?.ifEmpty { null } ?: tr("Stream"), l.str("url") ?: return null, (l.int("quality") ?: 0).takeIf { it != 400 } ?: 0 /* 400 is CloudStream's "quality unknown", not 400p */, l.str("type") ?: "VIDEO", headers, l["drm"] is JsonObject, from = l.str("source")?.let(::plainLabel)?.ifEmpty { null },
            // Its sound in files of their own (CloudStream's audioTracks: Bilibili's picture comes silent).
            audio = (l["audio"] as? JsonArray).orEmpty().mapNotNull { a -> (a as? JsonObject)?.str("url")?.takeIf { it.isNotBlank() }?.let { AudioFile("", it) } })
        val t = if (s.type == "MAGNET" || s.type == TORRENT) s.copy(type = TORRENT).takeIf { torrents.can } ?: run { if (!s.drm) leftOut(data, listOf(s.url)); null } else s
        return t?.takeIf { !it.drm }
    }
    private fun subtitleOf(s: JsonObject): Subtitle? = Subtitle(s.str("lang")?.let(::plainLabel)?.ifEmpty { null } ?: tr("Subtitle"), s.str("url") ?: return null, s.map("headers").orEmpty())
    /** [quick]: to play, from what comes first (see [addonStreams], [soonest]); else all that is found. */
    private suspend fun find(t: Title, data: String, own: Boolean = true, heard: ((Stream?, Subtitle?) -> Unit)? = null, quick: Boolean = false): Streams {
        if (t.source == YOUTUBE) return youTubeStreams(platform, trailers, data, prefs.youtubeLimit(platform.mobileData).coerceIn(360, 1080), { music.sources.youtube.cookieNow() }) { music.sources.youtube.quickVideo(it) }
        worked.load()
        if (t.source == DIRECT || t.source == LIVE) return directStreams(data)
        if (t.trailer) {
            trailerJust?.takeIf { it.first == data && platform.now() - it.second < 60_000 }?.let { trailerJust = null; return it.third }
            return trailers.streams(data)
        }
        val source = source(t.source) ?: throw missing(t)
        if (source.addon != null) return addonStreams(data, heard, quick && heard == null)
        if (source.server != null) return library.shelf(source).streams(data)
        if (source.sky) return skyStreams(source, data)
        if (source.anime) return animeStreams(source, data)
        if (source.manga != null || source.novel) throw EngineError(tr("This is read, not played"))
        val path = ensure(source)
        if (quick && own && heard == null) return soonest(source, path, data)
        // Each one heard as it is found, where it is wanted so.
        val tell = heard?.let { h -> "t${++tells}".also { told[it] = { o -> (o["link"] as? JsonObject)?.let { streamOf(it, data) }?.let { s -> h(s, null) }; (o["subtitle"] as? JsonObject)?.let(::subtitleOf)?.let { s -> h(null, s) } } } }
        try {
            return withContext(Dispatchers.Default) {
                val o = call("loadLinks") { put("provider", source.name); put("plugin", path); put("data", data); put("timeoutMs", if (own) 30000 else 45000); put("backups", if (own) "later" else "now"); tell?.let { put("tell", it) } }
                Streams(
                    o.arr("links").map { it.jsonObject }.mapNotNull { streamOf(it, data) }.distinctBy { it.url },
                    o.arr("subtitles").map { it.jsonObject }.mapNotNull(::subtitleOf),
                    more = own && (o["backups"] as? JsonPrimitive)?.booleanOrNull == true,
                )
            }
        } finally { tell?.let { told.remove(it) } }
    }

    /**
     * A CloudStream source's links to play: each told as it is found, and once one plays at once the rest are given
     * [STREAM_GRACE] ms more, rather than the whole search's 30 s. What it finds after that comes as [lateScrapers]; whether
     * it has backups to look in is known only at the end, so until then it is said that it may.
     */
    private suspend fun soonest(source: Source, path: String, data: String): Streams {
        stopScrapers()
        val tell = "t${++tells}"
        val links = ArrayList<Stream>(); val subs = ArrayList<Subtitle>()
        val first = CompletableDeferred<Unit>()
        // Main thread, as [told] is; once returned, what comes is sent on as late.
        var after: ((Stream?, Subtitle?) -> Unit)? = null
        told[tell] = { o ->
            val l = (o["link"] as? JsonObject)?.let { streamOf(it, data) }?.takeIf { x -> links.none { it.url == x.url } }
            val sub = (o["subtitle"] as? JsonObject)?.let(::subtitleOf)
            l?.let { links += it; if (playsAtOnce(it)) first.complete(Unit) }; sub?.let { subs += it }
            after?.invoke(l, sub)
        }
        // Its failure is given to whoever awaits it, not to the scope.
        val call = scope.async(Dispatchers.Default) {
            runCatching { call("loadLinks") { put("provider", source.name); put("plugin", path); put("data", data); put("timeoutMs", 30000); put("backups", "later"); put("tell", tell) } }
        }
        fun whole(o: JsonObject) = Streams(
            o.arr("links").map { it.jsonObject }.mapNotNull { streamOf(it, data) }.distinctBy { it.url },
            o.arr("subtitles").map { it.jsonObject }.mapNotNull(::subtitleOf),
            more = (o["backups"] as? JsonPrimitive)?.booleanOrNull == true,
        )
        try {
            val done = kotlinx.coroutines.selects.select<Boolean> { call.onAwait { true }; first.onAwait { false } }
            if (done || withTimeoutOrNull(STREAM_GRACE) { call.join() } != null || links.isEmpty()) { told.remove(tell); return whole(call.await().getOrThrow()) }
        } catch (e: CancellationException) { told.remove(tell); call.cancel(); throw e } catch (e: Throwable) { told.remove(tell); throw e }
        // It plays from these; the rest join the list as they are found.
        val now = Streams(links.toList(), subs.distinctBy { it.url }, more = true)
        val known = now.links.map { it.url }.toMutableSet()
        val late = ArrayList<Stream>(); val lateSubs = ArrayList<Subtitle>()
        fun send(more: Boolean = true) { lateScrapers = data to Streams(late.toList(), lateSubs.distinctBy { it.url }, more) }
        after = { l, sub -> if (l != null && known.add(l.url)) { late += l; send() }; if (sub != null) { lateSubs += sub; send() } }
        lateAsking = tr("Still finding streams")
        val job = scope.launch {
            try {
                call.await().getOrNull()?.let { o -> val w = whole(o); late += w.links.filter { known.add(it.url) }; lateSubs += w.subtitles; send(w.more) }
            } finally { told.remove(tell); call.cancel(); if (scraping === coroutineContext[Job]) { scraping = null; lateAsking = null } }
        }
        scraping = job
        return now
    }

    /** An Aniyomi episode's videos: [data] is the episode as the host gave it. Torrents as the app's own, where it can. */
    private suspend fun animeStreams(source: Source, data: String): Streams {
        ensure(source)
        val episode = runCatching { json.parseToJsonElement(data) as? JsonObject }.getOrNull() ?: buildJsonObject { put("url", data) }
        val got = MangaParts.streams(mangaCall("videos") { put("source", source.manga); put("episode", episode) } as? JsonArray ?: JsonArray(emptyList()))
        return got.copy(links = got.links.mapNotNull { s -> if (s.type == "MAGNET") s.copy(type = TORRENT).takeIf { torrents.can } ?: run { leftOut(data, listOf(s.url)); null } else s })
    }

    // Player
    val prefs get() = saved.prefs
    /** The voices that read novels aloud: the online ones only where the person turned them on. */
    val voice: Voice? get() = platform.voice?.also { it.online = prefs.onlineVoices }
    /** Nothing moves that doesn't need to. */
    val light get() = when (prefs.graphics) { Graphics.Auto -> platform.lowMemory; Graphics.Light -> true; Graphics.Full -> false }
    fun setPrefs(block: (Prefs) -> Prefs) {
        change { s ->
            val p = block(s.prefs)
            // Colours are the profile's own.
            s.copy(prefs = p, profiles = if (p.room == s.prefs.room && p.accent == s.prefs.accent) s.profiles else profiles.map { if (it.id == s.profile) it.copy(room = p.room, accent = p.accent, updatedAt = platform.now()) else it })
        }
        platform.network(prefs)
    }

    // Profiles
    val profiles get() = ordered(saved.profiles)
    val profile get() = profiles.firstOrNull { it.id == saved.profile } ?: profiles.first()
    /** Past "Who's watching?", and past the PIN of the one in use. */
    var asked by mutableStateOf(false); private set
    private var unlocked by mutableStateOf(false)
    val entered get() = asked && unlocked
    fun askAgain() { asked = false }
    fun askAtStart(on: Boolean) = change { it.copy(askProfile = on) }
    fun lookOf(p: Profile): Pair<Room, Accent> = if (p.id == saved.profile) prefs.room to prefs.accent else (p.room ?: Room.Ink) to (p.accent ?: Accent.Lime)
    private var turning: Job? = null
    /** To the profile [id], with what it kept. */
    fun enter(id: String) {
        if (turning?.isActive == true) return
        if (id == saved.profile) { asked = true; unlocked = true; return }
        turning = scope.launch { turnTo(id); asked = true; unlocked = true }
    }
    private suspend fun turnTo(id: String) {
        // Its files are written before the one that says it isn't in use any more.
        val from = saved.profile
        val leaving = profile; val coming = profiles.firstOrNull { it.id == id } ?: return
        val swap = kitFile(leaving) != kitFile(coming)
        val (mine, kit) = withContext(Dispatchers.Default) {
            platform.write(shelfFile(from), json.encodeToString(saved.shelf()))
            if (swap) platform.write(kitFile(leaving), json.encodeToString(saved.kit()))
            (platform.read(shelfFile(id))?.takeIf { it.isNotEmpty() }?.let { runCatching { json.decodeFromString<Shelf>(it) }.getOrNull() } ?: Shelf()) to (if (swap) readKit(kitFile(coming)) else null)
        }
        change { s ->
            val all = profiles.map { if (it.id == from && (it.room == null || it.accent == null)) it.copy(room = s.prefs.room, accent = s.prefs.accent) else it }
            val to = all.first { it.id == id }
            s.with(mine).let { if (kit != null) it.with(kit) else it }.copy(profiles = all, profile = id, prefs = s.prefs.copy(room = to.room ?: s.prefs.room, accent = to.accent ?: s.prefs.accent))
        }
        if (swap) turnedKit()
        takeStanding(); trackers.load()
        // Extensions of its own the others haven't heard of, and what they did with them.
        if (sync.on) { sync.kitUnsent((if (swap) kitEntries(saved.kitId(), saved.kit()) else emptyMap()) + (searchKey(id) to searchEntry(saved.searches))); scope.launch { runCatching { takeKit() } } }
    }
    private suspend fun readKit(file: String): Kit {
        val k = platform.read(file)?.takeIf { it.isNotEmpty() }?.let { runCatching { json.decodeFromString<Kit>(it) }.getOrNull() } ?: return Kit()
        return k.copy(installed = k.installed.map { i -> platform.here(i.path).let { if (it == i.path) i else i.copy(path = it) } })
    }
    /** [p]'s extensions, wherever they are kept now. */
    private suspend fun kitOf(p: Profile): Kit = if (kitFile(p) == kitFile(profile)) saved.kit() else withContext(Dispatchers.Default) { readKit(kitFile(p)) }
    /** Other extensions are in use: what was found and shown with the last ones goes. */
    private fun turnedKit() {
        known.clear()
        val now = saved.installed.map { it.path }.toSet()
        val gone = loaded.filter { it !in now }
        scope.launch { for (path in gone) runCatching { if (loaded.remove(path)) { if (path.endsWith(".apk") || path.endsWith(".jar")) mangaCall("unload") { put("path", path) } else call("unloadPlugin") { put("path", path) } } } }
        showHome()
    }
    /** An extension's file is shared by every profile that has it: it goes only with the last. */
    private suspend fun usedElsewhere(path: String): Boolean {
        // Those that share keep theirs in their file even while nobody does.
        val files = profiles.map { kitFile(it) }.toSet() + SHARED_KIT - kitFile(profile)
        return withContext(Dispatchers.Default) { files.any { f -> readKit(f).installed.any { it.path == path } } }
    }
    /** Takes away a kit that isn't in use, and the files of extensions nobody else has. */
    private suspend fun dropKit(file: String) {
        val k = withContext(Dispatchers.Default) { readKit(file).also { platform.write(file, "") } }
        val still = saved.installed.map { it.path }.toSet()
        for (i in k.installed) if (i.path !in still && !usedElsewhere(i.path)) withContext(Dispatchers.Default) { platform.delete(i.path) }
    }
    suspend fun shelfOf(id: String): Shelf = if (id == saved.profile) saved.shelf() else withContext(Dispatchers.Default) { platform.read(shelfFile(id))?.takeIf { it.isNotEmpty() }?.let { runCatching { json.decodeFromString<Shelf>(it) }.getOrNull() } ?: Shelf() }
    private fun Shelf.taking(a: Arrived, n: SourceNames): Shelf {
        var h = history; var l = library
        for ((key, o) in a.history) {
            val p = o?.let { progress(it, n) }
            h = h.filter { x -> if (p != null) x.title.key != p.title.key else syncKey(x.title.url) != key || o != null && n.source(o.text("provider"))?.id != x.title.source } + listOfNotNull(p?.let { new -> val old = history.firstOrNull { it.title.key == new.title.key }; new.copy(title = old?.title ?: new.title, art = new.art ?: old?.art, backdrop = new.backdrop ?: old?.backdrop) })
        }
        for ((key, o) in a.library) {
            val t = o?.let { bookmark(it, n) }
            if (t != null) { if (l.none { it.key == t.key }) l = listOf(t) + l } else if (o == null) l = l.filter { syncKey(it.url) != key }
        }
        // Manga, which only CineXDR+ keeps: whole, by its title's key.
        for ((k, p) in a.readings) h = if (p == null) h.filter { md5(it.title.key) != k } else if (h.any { it.title.key == p.title.key && it.at >= p.at }) h else h.filter { it.title.key != p.title.key } + p
        for ((k, t) in a.books) l = if (t == null) l.filter { md5(it.key) != k } else if (l.any { it.key == t.key }) l else listOf(t) + l
        val m = LinkedHashMap(marks)
        for ((key, got) in a.pages) { val own = m[key].orEmpty(); m[key] = own + got.mapValues { (k, v) -> maxOf(v, own[k] ?: 0f) } }
        for (o in a.marks) marks(o, n)?.let { (key, got) -> val own = m[key].orEmpty(); m[key] = own + got.mapValues { (k, v) -> maxOf(v, own[k] ?: 0f) } }
        return copy(history = h.sortedByDescending { it.at }.take(80), library = l, marks = m)
    }
    /** From other devices. */
    suspend fun arrived(people: Map<String, JsonObject?>, by: Map<String, Arrived>, keys: Keys, n: SourceNames) {
        if (people.isNotEmpty()) {
            val lost = people.filterValues { it == null }.keys - MAIN
            val ownKits = profiles.filter { it.id in lost && it.ownExtensions }
            val lostPhotos = profiles.filter { it.id in lost }.mapNotNull { it.photo }
            if (saved.profile in lost) turnTo(MAIN)
            change(quiet = true) { s ->
                var all = profiles
                for ((id, o) in people) if (o != null) profile(o, all.firstOrNull { it.id == id })?.let { p -> all = all.filter { it.id != p.id } + p } else if (id != MAIN) all = all.filter { it.id != id }
                val mine = all.firstOrNull { it.id == s.profile }
                s.copy(profiles = ordered(all), prefs = s.prefs.copy(room = mine?.room ?: s.prefs.room, accent = mine?.accent ?: s.prefs.accent))
            }
            for (id in lost) { withContext(Dispatchers.Default) { platform.write(shelfFile(id), "") }; trackers.forgetProfile(id) }
            for (p in ownKits) dropKit(kitFile(p))
            lostPhotos.forEach(::dropPhoto)
        }
        for ((id, a) in by) {
            if (id == saved.profile) change(quiet = true) { s -> s.with(s.shelf().taking(a, n)) }
            else { val s = shelfOf(id); withContext(Dispatchers.Default) { platform.write(shelfFile(id), json.encodeToString(s.taking(a, n))) } }
        }
        if (keys != saved.keys) change(quiet = true) { it.copy(keys = keys) }
    }
    suspend fun arrivedLists(by: Map<String, Lists>) {
        fun apply(cs: List<OwnList>, l: Lists): List<OwnList> {
            val m = LinkedHashMap<String, OwnList>(); cs.forEach { m[it.id] = it }
            for ((id, name) in l.names) if (name == null) m.remove(id) else m[id] = m[id]?.copy(name = name) ?: OwnList(id, name)
            for ((id, items) in l.items) {
                if (id in l.names && l.names[id] == null) continue
                var c = m[id] ?: OwnList(id, "")
                for ((k, t) in items) c = if (t == null) c.copy(items = c.items.filter { md5(it.key) != k }) else if (c.items.any { it.key == t.key }) c else c.copy(items = listOf(t) + c.items)
                m[id] = c
            }
            return m.values.toList()
        }
        for ((id, l) in by) {
            if (id == saved.profile) change(quiet = true) { s -> s.copy(collections = apply(s.collections, l)) }
            else if (profiles.any { it.id == id }) { val s = shelfOf(id); withContext(Dispatchers.Default) { platform.write(shelfFile(id), json.encodeToString(s.copy(collections = apply(s.collections, l)))) } }
        }
    }
    /** Music that came from other devices, by profile: entries by key, null for gone. */
    suspend fun arrivedMusic(by: Map<String, Map<String, String?>>) {
        for ((id, came) in by) {
            if (id == saved.profile) change(quiet = true) { s -> s.copy(music = s.music.taking(came)) }
            else if (profiles.any { it.id == id }) { val s = shelfOf(id); withContext(Dispatchers.Default) { platform.write(shelfFile(id), json.encodeToString(s.copy(music = s.music.taking(came)))) } }
        }
    }
    /** Everything here that brings titles, of every profile, as sync's entries. */
    suspend fun kitEntriesAll(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (p in profiles.distinctBy { kitFile(it) }) out += kitEntries(kitId(p), kitOf(p))
        val s = saved
        val secrets = withContext(Dispatchers.Default) { secretNames(profiles, s.servers).mapNotNull { n -> platform.secret(n)?.let { secretKey(n) to secretEntry(n, it) } } }
        return out + playlistEntries(s.playlists) + musicListEntries(s.musicLists, s.musicPlugins) + (LIVE_ENTRY to liveEntry(prefs)) + serverEntries(s.servers) + secrets + (PREFS_ENTRY to personal(prefs)) +
            matchEntries(s.matches) + ownEntries(profiles) + photoEntries(profiles) + (searchKey(s.profile) to searchEntry(s.searches)) + watchEntries(s.watched)
    }
    private val kitting = kotlinx.coroutines.sync.Mutex()
    private var kitWaits = false
    /** When something from another device last couldn't be had here: asked again after a while, not at every sync. */
    private val kitFailed = HashMap<String, Long>()
    /**
     * What the other devices added to the extensions in use, or took away, done here too: lists first, then their extensions,
     * add-ons, Nuvio lists and playlists, each fetched here. Quiet, as it came from them. Manga extensions where manga can't be read wait.
     */
    suspend fun takeKit() {
        // One at a time, and one more after it for what came meanwhile.
        if (!sync.on || kitWaits) return
        kitWaits = true
        kitting.withLock {
            kitWaits = false
            val want = sync.state.kits
            val kit = saved.kitId(); val now = platform.now()
            fun mine(kind: String) = want.filterKeys { it.startsWith("$kind|$kit|") }.filterValues { it.isNotEmpty() }
            fun due(id: String) = now - (kitFailed[id] ?: Long.MIN_VALUE / 2) > 30 * 60_000L
            fun o(v: String) = runCatching { json.parseToJsonElement(v).jsonObject }.getOrNull()
            var home = false
            // Taken away elsewhere.
            for (i in saved.installed.filter { i -> saved.kit().repoOf(i)?.let { want[extKey(kit, it, i.info.internalName)] == "" } == true }) { remove(i, quiet = true); home = true }
            // Taken away elsewhere; changed elsewhere: an add-on on or off, a Nuvio list's scrapers, a playlist's name.
            val s0 = saved
            val repos = s0.repos.filter { want[repoKey(kit, it.url)] != "" }
            val addons = s0.addons.filter { want[addonKey(kit, it.base)] != "" }.map { a -> want[addonKey(kit, a.base)]?.let(::o)?.let { x -> (x["off"] as? JsonPrimitive)?.booleanOrNull }?.let { a.copy(off = it) } ?: a }
            val nuvio = s0.nuvio.filter { want[nuvioKey(kit, it.url)] != "" }.map { l -> want[nuvioKey(kit, l.url)]?.let(::o)?.let { x -> l.copy(turned = (x["turned"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
                values = (x["values"] as? JsonObject).orEmpty().mapNotNull { (k, v) -> (v as? JsonObject)?.let { k to it } }.toMap()) } ?: l }
            val playlists = s0.playlists.filter { want[playlistKey(it.url)] != "" }.map { p -> want[playlistKey(p.url)]?.let(::o)?.text("name")?.let { p.copy(name = it) } ?: p }
            var relist = playlists != s0.playlists
            for (p in s0.playlists) if (p.kept && playlists.none { it.url == p.url }) withContext(Dispatchers.Default) { platform.write(p.url.removePrefix(KEPT), "") }
            if (repos != s0.repos || addons != s0.addons || nuvio != s0.nuvio || playlists != s0.playlists) {
                if (repos.size != s0.repos.size || addons != s0.addons) home = true
                if (nuvio != s0.nuvio) scripts.clear()
                change(quiet = true) { s -> s.copy(repos = s.repos.filter { r -> repos.any { it.url == r.url } }, addons = s.addons.mapNotNull { a -> addons.firstOrNull { it.base == a.base } },
                    nuvio = s.nuvio.mapNotNull { l -> nuvio.firstOrNull { it.url == l.url } }, playlists = s.playlists.mapNotNull { p -> playlists.firstOrNull { it.url == p.url } }) }
            }
            // Added elsewhere.
            val lists = HashMap<String, Repo?>()
            suspend fun list(url: String): Repo? = saved.repos.firstOrNull { it.url.trimEnd('/') == url.trimEnd('/') } ?: lists.getOrPut(url) {
                if (isMangaList(url) && !platform.reads) null else try { fetchRepo(url).copy(url = url) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } }
            for ((id, v) in mine("SLr")) {
                val url = o(v)?.text("url") ?: continue
                if (saved.repos.any { repoKey(kit, it.url) == id } || !due(id) || isMangaList(url) && !platform.reads) continue
                val r = list(url); if (r == null) { kitFailed[id] = now; continue }
                change(quiet = true) { s -> if (s.repos.any { it.url == r.url }) s else s.copy(repos = s.repos + r) }
            }
            val here = kitEntries(kit, saved.kit()).keys
            val todo = mine("SLe").filter { (id, _) -> id !in here && due(id) }.mapNotNull { (id, v) -> o(v)?.let { x -> Triple(id, x.text("repo") ?: return@mapNotNull null, x.text("name") ?: return@mapNotNull null) } }
            var got = 0; var told = false
            for ((n, t) in todo.withIndex()) {
                val (id, url, name) = t
                if (isMangaList(url) && !platform.reads) continue
                val repo = list(url); val info = repo?.plugins?.firstOrNull { it.internalName == name }
                if (repo == null || info == null) { kitFailed[id] = now; continue }
                val busyId = repo.url + info.internalName
                if (busy[busyId] == true || installed(repo, info) != null) continue
                busy[busyId] = true
                notice = tr("Installing {1}, {2} of {3}", info.name, n + 1, todo.size).also { doing = it }; told = true
                try { val made = fetchPlugin(info, repo, keyFor(info, repo)); change(quiet = true) { s -> s.copy(installed = s.installed + made) }; got++ }
                catch (e: CancellationException) { throw e } catch (_: Throwable) { kitFailed[id] = now } finally { busy.remove(busyId) }
            }
            if (got > 0) { takeStanding(); home = true; notice = tr("{1} added", counted(got, "extension")) } else if (told) notice = null
            for ((id, v) in mine("SLa")) {
                val x = o(v) ?: continue; val base = x.text("base") ?: continue
                if (saved.addons.any { addonKey(kit, it.base) == id } || !due(id)) continue
                val a = try { withContext(Dispatchers.Default) { parseAddon(base, platform.fetch("$base/manifest.json")) } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                if (a == null) { kitFailed[id] = now; continue }
                change(quiet = true) { s -> if (s.addons.any { it.base == a.base }) s else s.copy(addons = s.addons + a.copy(off = (x["off"] as? JsonPrimitive)?.booleanOrNull == true)) }; home = true
            }
            for ((id, v) in mine("SLn")) {
                val x = o(v) ?: continue; val url = x.text("url") ?: continue
                if (saved.nuvio.any { nuvioKey(kit, it.url) == id } || !due(id)) continue
                val l = try { withContext(Dispatchers.Default) { parseNuvio(url, platform.fetch(url)) } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                if (l == null) { kitFailed[id] = now; continue }
                val turned = (x["turned"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                val values = (x["values"] as? JsonObject).orEmpty().mapNotNull { (k, e) -> (e as? JsonObject)?.let { k to it } }.toMap()
                change(quiet = true) { s -> if (s.nuvio.any { it.url == url }) s else s.copy(nuvio = s.nuvio + l.copy(url = url, turned = turned, values = values)) }; scripts.clear()
            }
            val lives = want.filterKeys { it.startsWith("SLl|") }.filterValues { it.isNotEmpty() }.mapNotNull { (id, v) -> o(v)?.let { x -> Playlist(x.text("url") ?: return@mapNotNull null, x.text("name").orEmpty()).takeIf { playlistKey(it.url) == id } } }
                .filter { p -> saved.playlists.none { it.url == p.url } && (!p.kept || keptFile(p.url)) }
            if (lives.isNotEmpty()) { relist = true; change(quiet = true) { s -> s.copy(playlists = s.playlists + lives.filter { p -> s.playlists.none { it.url == p.url } }) } }
            // Live TV's row on Home, as last set on any device.
            want[LIVE_ENTRY]?.takeIf { it.isNotEmpty() && it != liveEntry(prefs) }?.let(::o)?.let { x ->
                fun words(k: String) = (x[k] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                val was = prefs
                val now = was.copy(liveHome = (x["home"] as? JsonPrimitive)?.booleanOrNull ?: was.liveHome, livePinned = words("pinned"), liveHidden = words("hidden").toSet(), liveOff = words("off").toSet(),
                    // From a version without groups: those here stay (and it isn't taken again and again for being without them).
                    liveGroups = liveGroupsOf(x) ?: was.liveGroups, liveRowFrom = (x["row"] as? JsonPrimitive)?.contentOrNull ?: was.liveRowFrom)
                if (now != was) { change(quiet = true) { s -> s.copy(prefs = s.prefs.copy(liveHome = now.liveHome, livePinned = now.livePinned, liveHidden = now.liveHidden, liveOff = now.liveOff, liveGroups = now.liveGroups, liveRowFrom = now.liveRowFrom)) }; relist = true }
            }
            if (relist && (live.channels.isNotEmpty() || prefs.liveHome)) live.load()
            music.takeLists(want, ::due) { kitFailed[it] = now }
            if (takeRest(want)) home = true
            if (home && (rows.isEmpty() || current?.id != saved.currentSource || saved.currentSource == null)) showHome()
        }
    }
    /** Secrets put here from other devices, by entry: each is written once, not read back at every sync. */
    private val secretsTaken = HashMap<String, String>()
    /** Profiles whose extensions are being moved, as the others said: once each. */
    private val ownTaken = HashMap<String, String>()
    /**
     * The rest the others said: media servers and their passwords, sign-ins to trackers, the person's settings, extensions' own,
     * searches, which title a video is, which profiles have extensions of their own. True where the sources changed.
     */
    private suspend fun takeRest(want: Map<String, String>): Boolean {
        fun o(v: String) = runCatching { json.parseToJsonElement(v).jsonObject }.getOrNull()
        var sources = false
        // Servers: added, changed, taken away.
        val s0 = saved
        val servers = s0.servers.filter { want[serverKey(it.id)] != "" }.map { x -> want[serverKey(x.id)]?.takeIf { it.isNotEmpty() }?.let(::serverOf) ?: x } +
            want.filter { (k, v) -> k.startsWith("SLs|") && v.isNotEmpty() && s0.servers.none { serverKey(it.id) == k } }.values.mapNotNull(::serverOf)
        if (servers != s0.servers) { sources = true; change(quiet = true) { s -> s.copy(servers = servers, currentSource = s.currentSource.takeIf { c -> c?.startsWith("$SERVER_PLUGIN/") != true || servers.any { it.sourceId == c } }) } }
        // Secrets: those that came, and those the others took away.
        var signIns = false
        for (n in secretNames(profiles, saved.servers)) {
            val id = secretKey(n); val v = want[id] ?: continue
            if (secretsTaken[id] == v) continue
            val value = if (v.isEmpty()) null else o(v)?.text("v") ?: continue
            if (withContext(Dispatchers.Default) { platform.secret(n) } != value) {
                val server = saved.servers.firstOrNull { "server-${it.id}" == n }
                if (server != null) { library.keepSecret(server, value); sources = true } else { withContext(Dispatchers.Default) { platform.keepSecret(n, value) }; if (n == "trackers-${saved.profile}") signIns = true }
            }
            secretsTaken[id] = v
        }
        if (signIns) trackers.load()
        takeSettings(want)
        // The person's settings.
        want[PREFS_ENTRY]?.takeIf { it.isNotEmpty() && it != personal(prefs) }?.let { p -> change(quiet = true) { s -> s.copy(prefs = withPersonal(s.prefs, p)) } }
        // What extensions keep of their own.
        val kit = saved.kitId(); val k = saved.kit()
        val kept = saved.installed.map { i -> val r = k.repoOf(i); val v = r?.let { want[pluginKey(kit, it, i.info.internalName)] }
            if (v == null) i else { val p = if (v.isEmpty()) emptyMap() else (o(v)?.get("prefs") as? JsonObject)?.mapNotNull { (a, b) -> (b as? JsonPrimitive)?.contentOrNull?.let { a to it } }?.toMap() ?: i.prefs; if (p == i.prefs) i else i.copy(prefs = p).also { sky.forget(i.path); novels.forget(i.path) } } }
        if (kept != saved.installed) change(quiet = true) { s -> s.copy(installed = kept) }
        // Searches of the profile in use.
        want[searchKey(saved.profile)]?.let { v -> runCatching { json.parseToJsonElement(v.ifEmpty { "[]" }).jsonArray.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } }.getOrNull() }
            ?.takeIf { it != saved.searches }?.let { l -> change(quiet = true) { s -> s.copy(searches = l) } }
        // How long each profile has watched, as the other devices count it: only for profiles that are here (one taken away meanwhile stays away).
        fun counts(s: Saved) = watchedWith(s.watched, want).filterKeys { k -> ordered(s.profiles).any { it.id == k.substringBefore('|') } }
        if (counts(saved) != saved.watched) change(quiet = true) { s -> s.copy(watched = counts(s)) }
        // Which title a video is.
        val m0 = saved.matches
        val matches = m0.filterKeys { want[matchKey(it)] != "" } + want.filter { (k, v) -> k.startsWith("SLt|") && v.isNotEmpty() }.values.mapNotNull(::matchOf)
        if (matches != m0) change(quiet = true) { s -> s.copy(matches = matches) }
        // Profiles with extensions of their own: started empty here (the others' come as theirs), or back to those everyone shares.
        for (p in profiles) {
            val own = want[ownKey(p.id)]?.takeIf { it.isNotEmpty() } ?: continue
            if ((own == "1") == p.ownExtensions || ownTaken[p.id] == own) continue
            ownTaken[p.id] = own
            val (room, accent) = lookOf(p)
            saveProfile(p, p.name, p.avatar, room, accent, null, p.pin != null, p.password, if (own == "1") Kits.Fresh else Kits.Shared)
        }
        // Profiles' own pictures: taken away, or put together here once all their pieces have come.
        for (p in profiles) {
            val v = want[photoKey(p.id)] ?: continue
            val id = v.ifEmpty { null }
            if (id == p.photo) continue
            if (id != null && !withContext(Dispatchers.Default) { !platform.read(photoFile(id)).isNullOrEmpty() || pieced(photoUrl(id))?.takeIf { photoId(it) == id }?.let { platform.write(photoFile(id), it) } != null }) continue
            change(quiet = true) { s -> s.copy(profiles = s.profiles.map { if (it.id == p.id) it.copy(photo = id) else it }) }
            dropPhoto(p.photo)
        }
        return sources
    }
    /**
     * Extensions' own settings from elsewhere: a Mihon source's set as its screen sets them, and the extension started anew;
     * a CloudStream extension's into its store (on Android at once, and it starts anew; on computers and iPhone at the engine's next start).
     * Those of extensions not here wait until they are.
     */
    private suspend fun takeSettings(want: Map<String, String>) {
        val todo = want.filter { (id, v) -> id.startsWith("SLg|") && v.isNotEmpty() && sync.state.taken[id] != v }
        if (todo.isEmpty()) return
        fun o(v: String) = runCatching { json.parseToJsonElement(v).jsonObject }.getOrNull()
        val done = HashMap<String, String>(); val restart = LinkedHashSet<Installed>()
        // Mihon's, one by one through the source.
        for ((id, v) in todo.filterKeys { it.startsWith("SLg|m|") }) {
            val x = o(v) ?: continue; val m = x.text("store") ?: continue; val key = x.text("key") ?: continue
            val src = sources.firstOrNull { it.manga == m } ?: continue
            val ok = try { ensure(src); mangaCall("setting") { put("source", m); put("key", key); put("value", x["value"] ?: JsonNull) }; true } catch (e: CancellationException) { throw e } catch (_: Throwable) { false }
            // One the source turns down isn't asked again.
            done[id] = v; if (ok) saved.installed.firstOrNull { it.key == src.plugin }?.let { restart += it }
        }
        for (i in restart) mangaSettingsClosed(i)
        // CloudStream's, by store; only where the extension is here.
        val cs = todo.filterKeys { it.startsWith("SLg|c|") }.mapNotNull { (id, v) -> o(v)?.let { x -> Triple(id, v, x) } }
            .filter { (_, _, x) -> saved.installed.any { it.info.internalName == x.text("of") } }
        for ((store, items) in cs.groupBy { it.third.text("store").orEmpty() }) {
            if (store.isEmpty()) continue
            val now = platform.setExtensionPrefs(store, items.mapNotNull { (_, _, x) -> x.text("key")?.let { k -> k to (x["value"] as? JsonPrimitive)?.contentOrNull } }.toMap())
            items.forEach { (id, v, _) -> done[id] = v }
            if (now) for (name in items.mapNotNull { it.third.text("of") }.toSet()) saved.installed.firstOrNull { it.info.internalName == name && it.path in loaded }?.let { i ->
                runCatching { takeSources(i, call("reloadPlugin") { put("path", i.path); put("url", i.info.url) }) }; known.keys.removeAll { k -> i.sources.any { k.startsWith(it.id + "|") } } }
        }
        sync.took(done)
    }
    /** A playlist kept from a file on another device: here already (the same text has the same name), or put together from its pieces once they are all in. */
    private suspend fun keptFile(url: String): Boolean = withContext(Dispatchers.Default) {
        val file = url.removePrefix(KEPT)
        if (!platform.read(file).isNullOrEmpty()) return@withContext true
        // Its name is made from its text: what was put together is what was sent.
        val text = pieced(url)?.takeIf { file == "playlist-${it.hashCode().toUInt().toString(16)}.m3u" } ?: return@withContext false
        platform.write(file, text); true
    }
    /** A file that came from another device in pieces, once they are all here: they go, and don't go up again from here. */
    private suspend fun pieced(url: String): String? = withContext(Dispatchers.Default) {
        val first = platform.read(partFile(url, 0))?.takeIf { it.isNotEmpty() } ?: return@withContext null
        val of = runCatching { json.parseToJsonElement(first).jsonObject["of"]!!.jsonPrimitive.int }.getOrNull() ?: return@withContext null
        val text = StringBuilder()
        for (i in 0 until of) text.append(platform.read(partFile(url, i))?.takeIf { it.isNotEmpty() }?.let { runCatching { json.parseToJsonElement(it).jsonObject.text("t") }.getOrNull() } ?: return@withContext null)
        for (i in 0 until of) platform.write(partFile(url, i), "")
        sync.fileTaken(url, of)
        text.toString()
    }
    /** Titles of sources that came only now, for the profile in use. */
    private fun takeStanding() {
        if (!sync.on) return
        val a = sync.standing(saved.profile); if (a.history.isEmpty() && a.library.isEmpty()) return
        val n = SourceNames(saved.installed, sync.state.names); val had = saved.history.map { it.title.key }.toSet()
        a.history.entries.removeAll { (_, o) -> o?.let { progress(it, n) }?.title?.key?.let { it in had } ?: true }
        change(quiet = true) { s -> s.with(s.shelf().taking(a, n)) }
    }
    /** What [e] is to a party; null for what others can't have. */
    fun partyMedia(t: Title, e: Episode, film: Boolean): PartyMedia? {
        val s = source(t.source)?.takeIf { it.addon == null && t.type != "Live" } ?: return null
        val from = saved.installed.firstOrNull { it.key == s.plugin }
        return PartyMedia(t.name, s.name, t.url, token(e.data), t.year, t.poster?.takeIf { it.startsWith("http") }, film, if (film) null else e.season, if (film) null else e.number, if (film) null else e.name,
            from?.repo, from?.info?.internalName).let { PartyMedia.of(it.json()) }
    }
    private fun inParty(d: Details, m: PartyMedia): Pair<List<Episode>, Int>? {
        if (m.movie) { val data = d.movieData ?: d.episodes.singleOrNull()?.data ?: return null; return listOf(Episode(d.title.name, null, null, data, null, null, null)) to 0 }
        val e = d.episodes.firstOrNull { token(it.data) == m.videoUrl } ?: partyEpisode(d.episodes, m)
        if (e == null) return if (d.movieData != null && token(d.movieData) == m.videoUrl) listOf(Episode(d.title.name, null, null, d.movieData, null, null, null)) to 0 else null
        val q = queue(d.episodes, e); return q to q.indexOf(e)
    }
    /** The host's extension for what the party plays, from the list it came from (added here where it isn't): null when it is installed, else why not. */
    suspend fun installForParty(m: PartyMedia): String? {
        val url = m.repo ?: return tr("{1} could not be installed", m.source); val name = m.plugin ?: return tr("{1} could not be installed", m.source)
        val fresh = try { readList(url) } catch (e: CancellationException) { throw e } catch (_: Throwable) { return tr("{1} didn't answer. Try again in a moment", host(url)) }
        val info = fresh.plugins.firstOrNull { it.internalName == name } ?: return tr("{1} has no extension called {2}", fresh.name, m.source)
        val repo = keepRepo(fresh)
        if (installed(repo, info) == null) toggleInstall(info, repo).join()
        return if (installed(repo, info) != null) null else tr("{1} could not be installed", info.name)
    }
    /** What a party plays, on one of this device's sources: the same one, else by its name on another. */
    suspend fun findForParty(m: PartyMedia): Screen.Play? = coroutineScope {
        sources.firstOrNull { it.addon == null && it.name == m.source }?.let { s ->
            val t = Title(m.title, m.itemUrl, s.id, m.poster, null, if (m.movie) "Movie" else "TvSeries", m.year)
            val d = withTimeoutOrNull(20_000) { runCatching { details(t) }.getOrNull() }
            if (d != null) inParty(d, m)?.let { (q, i) -> return@coroutineScope Screen.Play(t.copy(name = d.title.name.ifEmpty { m.title }, type = d.title.type ?: t.type), q, i, 0, d.background) }
            // Its page may be down while its video isn't.
            untoken(m.videoUrl)?.let { data -> return@coroutineScope Screen.Play(t, listOf(Episode(m.episodeName, m.season, m.episode, data, null, null, null)), 0, 0) }
        }
        val room = kotlinx.coroutines.sync.Semaphore(if (platform.lowMemory) 2 else 5)
        val found = kotlinx.coroutines.channels.Channel<Screen.Play?>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val all = sources.filter { it.addon == null && it.name != m.source }
        val runs = all.map { s -> launch(Dispatchers.Default) {
            room.acquire()
            val got = try { withTimeout(20_000) {
                var hit: Screen.Play? = null
                for (t in search(s, m.title)?.items.orEmpty().filter { normalTitle(it.name) == normalTitle(m.title) }.take(2)) {
                    val d = details(t); val year = t.year ?: d.title.year
                    if (year != null && m.year != null && year != m.year) continue
                    val (q, i) = inParty(d, m) ?: continue
                    hit = Screen.Play(t, q, i, 0, d.background); break
                }
                hit
            } } catch (x: TimeoutCancellationException) { null } catch (x: CancellationException) { throw x } catch (_: Throwable) { null } finally { room.release() }
            found.send(got)
        } }
        val hit = withTimeoutOrNull(40_000) { var h: Screen.Play? = null; for (i in all.indices) { h = found.receive(); if (h != null) break }; h }
        runs.forEach { it.cancel() }
        hit
    }
    /** What a tracker would know this as; null where it can't be told which title it is. */
    suspend fun watchOf(t: Title, d: Details?, e: Episode, film: Boolean): Watch? {
        if (t.type == "Live" || t.trailer || !trackers.any) return null
        val anime = t.type == "Anime" || t.type == "OVA" || t.type == "AnimeMovie"
        val ids = idsOf(t, d, film)
        return if (ids.keys.none { it in setOf("imdb", "tmdb", "mal", "anilist", "simkl") } && !anime) null else Watch(t.name, film, anime, t.year ?: d?.title?.year, e.season, e.number, ids)
    }
    /** A picture of the person's own, in base64, kept as a file: its name ([Profile.photo]), or null where it couldn't be. */
    suspend fun keepPhoto(text: String): String? = withContext(Dispatchers.Default) {
        val id = photoId(text)
        runCatching { platform.write(photoFile(id), text) }.getOrNull() ?: return@withContext null
        id.takeIf { platform.read(photoFile(id)) == text }
    }
    /** A picture no profile wears any more goes. */
    private fun dropPhoto(id: String?) { if (id != null && profiles.none { it.photo == id }) scope.launch(Dispatchers.Default) { platform.write(photoFile(id), "") } }
    /** [password]: [newPin] is a password rather than four digits. [kits]: how it comes by its extensions; null leaves them as they are. [photo]: its own picture ([keepPhoto]), or none. */
    fun saveProfile(old: Profile?, name: String, avatar: Int, room: Room, accent: Accent, newPin: String?, pinned: Boolean, password: Boolean = false, kits: Kits? = null, photo: String? = old?.photo) {
        val id = old?.id ?: newProfileId()
        val wasOwn = old?.ownExtensions == true
        val own = when (kits) { null -> wasOwn; Kits.Shared -> false; Kits.Fresh, Kits.Copy -> true }
        val p = (old ?: Profile(id, createdAt = platform.now())).copy(
            name = name, avatar = avatar, room = room, accent = accent, updatedAt = platform.now(), ownExtensions = own, photo = photo,
            pin = if (newPin != null) pinHash(id, newPin) else if (pinned) old?.pin else null,
            password = if (newPin != null) password else pinned && old?.password == true,
        )
        fun put() { change { s -> s.copy(profiles = profiles.filter { it.id != id } + p, prefs = if (id == s.profile) s.prefs.copy(room = room, accent = accent) else s.prefs) }; if (old?.photo != photo) dropPhoto(old?.photo) }
        // Starting anew, or from shared to its own or back: its extensions are put where they belong before the profile says they are there.
        if (own == wasOwn && kits != Kits.Fresh) return put()
        val mine = id == saved.profile
        scope.launch {
            val had = saved.installed
            when {
                mine && own -> {
                    // What it had stays with those who share it, or, starting anew from its own, goes.
                    if (!wasOwn) withContext(Dispatchers.Default) { platform.write(SHARED_KIT, json.encodeToString(saved.kit())) }
                    if (kits == Kits.Fresh) change { s -> s.with(Kit()) }
                }
                own -> {
                    if (wasOwn) dropKit(kitFile(p))
                    // A new one copies the profile in use; one that shared keeps what it had.
                    val k = if (kits == Kits.Fresh) Kit() else kitOf(old ?: profile)
                    withContext(Dispatchers.Default) { platform.write(kitFile(p), json.encodeToString(k)) }
                }
                // From its own to those everyone shares: its own go.
                mine -> { val k = withContext(Dispatchers.Default) { readKit(SHARED_KIT) }; change { s -> s.with(k) } }
                else -> dropKit(kitFile(old!!))
            }
            put()
            if (mine) {
                if (wasOwn) withContext(Dispatchers.Default) { platform.write(kitFile(old!!), "") }
                val still = saved.installed.map { it.path }.toSet()
                for (i in had) if (i.path !in still && !usedElsewhere(i.path)) withContext(Dispatchers.Default) { platform.delete(i.path) }
                if (saved.installed != had) turnedKit()
            }
        }
    }
    fun removeProfile(id: String) {
        if (id == MAIN) return
        scope.launch {
            if (saved.profile == id) turnTo(MAIN)
            val gone = profiles.firstOrNull { it.id == id }
            sync.profileGone(id)
            change { s -> s.copy(profiles = s.profiles.filter { it.id != id }, watched = s.watched.filterKeys { it.substringBefore('|') != id }) }
            dropPhoto(gone?.photo)
            withContext(Dispatchers.Default) { platform.write(shelfFile(id), "") }
            if (gone?.ownExtensions == true) dropKit(kitFile(gone))
            trackers.forgetProfile(id)
        }
    }

    /** Intro, recap and credits, from AniSkip (by MyAnimeList id) and IntroDB (by IMDb id); none where the source gives no id. */
    suspend fun skips(ids: Map<String, String>, e: Episode, durationMs: Long): List<Skip> = withContext(Dispatchers.Default) {
        val n = e.number ?: return@withContext emptyList()
        suspend fun ask(url: String) = try { withTimeout(8000) { platform.fetch(url) } } catch (x: TimeoutCancellationException) { "" } catch (x: CancellationException) { throw x } catch (_: Throwable) { "" }
        val anime = ids["mal"]?.takeIf { prefs.aniSkip }?.let { parseAniSkip(ask("https://api.aniskip.com/v2/skip-times/$it/$n?types%5B%5D=op&types%5B%5D=ed&types%5B%5D=recap&episodeLength=0")) }.orEmpty()
        val found = anime.ifEmpty { ids["imdb"]?.takeIf { prefs.introDb }?.let { parseIntroDb(ask("https://api.introdb.app/segments?season=${e.season ?: 1}&episode=$n&imdb_id=$it")) }.orEmpty() }
        tidy(found, durationMs)
    }

    /**
     * Times a person marked, sent for everyone: anime to AniSkip (needs no key), the rest to IntroDB with the person's own key,
     * else through CineXDR+'s sync server with CineXDR+'s (sync/skips.js). Null where it was taken, else what to tell them.
     */
    suspend fun sendSkip(ids: Map<String, String>, e: Episode, film: Boolean, kind: SkipKind, fromMs: Long, toMs: Long, durationMs: Long, provider: String): String? = withContext(Dispatchers.Default) {
        skipProblem(kind, fromMs, toMs, durationMs)?.let { return@withContext it }
        val place = skipPlace(ids) ?: return@withContext tr("It isn't known which title this is. Choose it in Subtitles, Find online, then send")
        try {
            val a = withTimeout(20_000) {
                when (place) {
                    SkipPlace.AniSkip -> {
                        if (e.number == null) return@withTimeout null
                        val sender = platform.secret("skip-sender") ?: newSender().also { platform.keepSecret("skip-sender", it) }
                        platform.send("https://api.aniskip.com/v2/skip-times/${ids["mal"]}/${e.number}", mapOf("Content-Type" to "application/json"), aniSkipBody(kind, fromMs, toMs, durationMs, provider, sender), "POST")
                    }
                    SkipPlace.IntroDb -> {
                        if (!film && e.number == null) return@withTimeout null
                        val body = introDbBody(ids["imdb"]!!, film, e.season, e.number, kind, fromMs, toMs)
                        val own = saved.keys.introDb
                        if (own.isNotEmpty()) platform.send("https://api.introdb.app/submit", mapOf("X-API-Key" to own, "Content-Type" to "application/json"), body, "POST")
                        else platform.send("$SYNC_SERVER/v1/introdb", mapOf("x-app" to "cinexdr", "Content-Type" to "application/json"), body, "POST")
                    }
                }
            } ?: return@withContext tr("This episode has no number to send it by")
            skipAnswer(place, a.code, a.text)
        } catch (x: TimeoutCancellationException) { tr("{1} didn't answer", place.label) } catch (x: CancellationException) { throw x } catch (_: Throwable) { tr("{1} couldn't be reached", place.label) }
    }
    /** AniSkip knows a sender by a random id of its own form: one for this device, kept. */
    private fun newSender() = secureRandom().let { r -> val h = (1..32).map { "0123456789abcdef"[r.nextInt(16)] }.toMutableList(); h[12] = '4'; h[16] = "89ab"[r.nextInt(4)]; h.joinToString("").let { "${it.take(8)}-${it.substring(8, 12)}-${it.substring(12, 16)}-${it.substring(16, 20)}-${it.substring(20)}" } }

    private val sure = HashMap<String, Match?>()
    /** The ids a title's times and subtitles go by: the source's own, what the person said it is, or a match beyond doubt. */
    suspend fun idsOf(t: Title, d: Details?, film: Boolean): Map<String, String> {
        val own = d?.ids.orEmpty()
        match(t)?.let { return own + ("imdb" to it.imdb) }
        if ("imdb" in own || "mal" in own || !prefs.matchNames) return own
        val found = if (t.key in sure) sure[t.key] else try {
            val year = t.year ?: d?.title?.year
            val found = matches(lookupName(t.name), film)
            (surely(t.name, year, film, found) ?: if (foreign(t.name) && year != null) agreed(t.name, year, film, found, firstSuggestion(withTimeoutOrNull(6000) { platform.fetch("https://v3.sg.media-imdb.com/suggestion/x/${enc(t.name.trim())}.json") }.orEmpty())) else null).also { if (it != null || d != null) sure[t.key] = it }
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        return if (found == null) own else own + ("imdb" to found.imdb)
    }

    /**
     * [d]'s age rating and logo: its source's, else TMDB's by the ids [ids] (its own, or those a name was matched to).
     * Nulls where neither has them; never a failure.
     */
    suspend fun ratingOf(t: Title, d: Details, ids: Map<String, String> = d.ids): Pair<String?, String?> {
        if (d.rating != null && d.logo != null || t.explored || t.read || t.type == "Live") return d.rating to d.logo
        val got = try { explore.ratingOf(ids["imdb"]?.takeIf { it.startsWith("tt") }, ids["tmdb"], t.isFilm || d.episodes.isEmpty()) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null to null }
        return (d.rating ?: got.first) to (d.logo ?: got.second)
    }

    /** [d]'s cast with TMDB's pictures where its source names them alone, by its ids or those a name was matched to. As it was where TMDB can't say; never a failure. */
    suspend fun castOf(t: Title, d: Details): List<Person> {
        if (d.cast.all { it.picture != null } || t.explored || t.read || t.source == ANILIST || t.type == "Live") return d.cast
        val film = t.isFilm || d.episodes.isEmpty()
        return try { val ids = idsOf(t, d, film); explore.facesOf(d.cast, ids["imdb"]?.takeIf { it.startsWith("tt") }, ids["tmdb"], film) } catch (e: CancellationException) { throw e } catch (_: Throwable) { d.cast }
    }

    fun searched(q: String) = change { it.copy(searches = remembered(it.searches, q)) }
    fun forgetSearch(q: String) = change { s -> s.copy(searches = s.searches.filter { it != q }) }
    fun clearSearches() = change { it.copy(searches = emptyList()) }
    private val hinted = LinkedHashMap<String, List<Hint>>()
    /** Titles known by what is typed; none where it can't be asked. */
    suspend fun known(typed: String): List<Hint> {
        val q = typed.trim().lowercase()
        if (!prefs.hints || q.length < 2 && !foreign(q)) return emptyList()
        hinted[q]?.let { return it }
        val got = try { withContext(Dispatchers.Default) { withTimeout(5000) { parseHints(platform.fetch("https://v3.sg.media-imdb.com/suggestion/x/${enc(q)}.json")) } } } catch (e: TimeoutCancellationException) { return emptyList() } catch (e: CancellationException) { throw e } catch (_: Throwable) { return emptyList() }
        hinted[q] = got; if (hinted.size > 60) hinted.remove(hinted.keys.first())
        return got
    }
    val services = SubtitleServices(platform) { saved.keys }
    fun setKeys(block: (Keys) -> Keys) = change { it.copy(keys = block(it.keys)) }
    /**
     * Services with a key come first, then the person's Stremio subtitle add-ons, then the open one, which needs none.
     * So a title from any source (a CloudStream extension too) has the add-ons' subtitles. One that fails leaves the others.
     */
    suspend fun onlineSubtitles(m: Match, season: Int, number: Int): List<Subtitle> = coroutineScope {
        val type = if (m.film) "movie" else "series"; val id = if (m.film) m.imdb else "${m.imdb}:$season:$number"
        val openBase = "https://opensubtitles-v3.strem.io"
        val own = async(Dispatchers.Default) { if (services.any) services.search(m, season, number, prefs.subtitleLang) else emptyList() }
        val addons = addonsOn.filter { it.base != openBase && it.gives("subtitles", type, id) }.map { a -> async(Dispatchers.Default) { try { withTimeout(12_000) { parseAddonFound(platform.fetch("${a.base}/subtitles/${enc(type)}/${enc(id)}.json"), a.name) } } catch (e: TimeoutCancellationException) { emptyList() } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() } } }
        val open = async(Dispatchers.Default) { try { Result.success(parseOnlineSubtitles(platform.fetch("$openBase/subtitles/$type/$id.json"), prefs.subtitleLang)) } catch (e: CancellationException) { throw e } catch (t: Throwable) { Result.failure(t) } }
        val a = own.await() + addons.awaitAll().flatten(); val b = open.await()
        if (a.isEmpty() && b.isFailure) throw b.exceptionOrNull()!!
        inLanguageOrder((a + b.getOrDefault(emptyList())).distinctBy { it.url }, prefs.subtitleLang)
    }
    fun match(t: Title) = saved.matches[t.key]
    /** What it was found to be by itself, this time the app is open. */
    fun found(t: Title): Match? = match(t) ?: sure[t.key]
    /**
     * What a title's episodes look like, once found ([findLooks]): by season and number, and the season unnumbered ones are.
     * Of anime (from Kitsu, a season to a title) the season isn't asked.
     */
    class Looks(val unnumbered: Int, val by: Map<Pair<Int, Int>, EpisodeLook>, val seasons: Boolean = true) {
        /**
         * By the number its name says where it says one ("Episode 29.1" is a part that has no picture; after a part, the count
         * a source keeps runs ahead of the episodes), else the one the source gives it.
         */
        fun of(e: Episode): EpisodeLook? {
            val n = numberInName(e.name)?.let { it.toIntOrNull() ?: return null } ?: e.number ?: return null
            return by[(if (seasons) e.season ?: unnumbered else 0) to n]
        }
    }
    private val looks = mutableStateMapOf<String, Looks>()
    private val looking = HashSet<String>()
    private val lookingAnime = Mutex()
    private val kitsu = Kitsu(platform)
    private val kitsuOf = HashMap<String, String?>()
    /** When each title's were last found: those kept are the latest 100, and one with an episode still pictureless is asked again a day on. */
    private val lookedAt = HashMap<String, Long>()
    private val looksRead = CompletableDeferred<Unit>()
    private val looksWrite = Mutex()
    fun looks(t: Title): Looks? = looks[t.key]
    internal fun putLooks(t: Title, l: Looks) { looks[t.key] = l }
    /** The pictures found before, so a title seen already has them (and its page their layout) at once. */
    private suspend fun readLooks() {
        try {
            val kept = withContext(Dispatchers.Default) { platform.read("looks.json")?.takeIf { it.isNotEmpty() }?.let { runCatching { json.decodeFromString<Map<String, KeptLooks>>(it) }.getOrNull() } }.orEmpty()
            for ((k, v) in kept) {
                // Not one picture: asked again as it opens, not a day on (anime Kitsu has none of now come from TMDB too).
                if (k in looks || v.eps.none { it.pic != null }) continue
                looks[k] =Looks(v.unnumbered, v.eps.associate { (it.s to it.n) to EpisodeLook(it.name, it.pic, null) }, v.seasons)
                lookedAt[k] = v.at; if (v.kitsu != null) kitsuOf[k] = v.kitsu
            }
        } finally { looksRead.complete(Unit) }
    }
    private fun keepLooks(t: Title, l: Looks) {
        looks[t.key] = l; lookedAt[t.key] = platform.now()
        val keep = lookedAt.entries.sortedByDescending { it.value }.take(100).mapNotNull { (k, at) -> looks[k]?.let { l -> k to KeptLooks(l.unnumbered, l.seasons, at, kitsuOf[k], l.by.map { (p, e) -> KeptLook(p.first, p.second, e.name, e.picture) }) } }.toMap()
        scope.launch { looksWrite.withLock { withContext(Dispatchers.Default) { runCatching { platform.write("looks.json", json.encodeToString(keep)) } } } }
    }
    /**
     * Whether [e] has no picture yet and may be asked for again: it is numbered, and a day has gone by since the last time;
     * at once where it was never asked for ([unasked]: anime's pages that weren't fetched; TMDB's seasons come whole).
     */
    private fun lacks(t: Title, l: Looks, e: Episode, unasked: Boolean = false): Boolean {
        val n = numberInName(e.name)?.let { it.toIntOrNull() ?: return false } ?: e.number ?: return false
        val k = (if (l.seasons) e.season ?: l.unnumbered else 0) to n
        return l.by[k]?.picture == null && (unasked && k !in l.by || platform.now() - (lookedAt[t.key] ?: 0) > 86_400_000)
    }
    /**
     * Finds pictures for [t]'s [episodes]. Anime known by its MyAnimeList or AniList id: on Kitsu, those [near] what is shown
     * (a long one a page at a time). Otherwise on TMDB, all at once: by its own TMDB id, the IMDb id it goes by (its source's, or
     * a match beyond doubt, as for skip times and subtitles), or for a torrent pack, the show its name says; none without a TMDB
     * key, or where nothing is sure. Unnumbered seasons are the one the title's name says, else the first. What was found
     * before is kept, and asked again only for episodes still without a picture.
     */
    suspend fun findLooks(t: Title, d: Details?, episodes: List<Episode>, near: List<Episode> = episodes) {
        if (t.type == "Live" || t.read || episodes.count { it.number != null } < 2) return
        looksRead.await()
        try {
            val mal = d?.ids?.get("mal"); val anilist = d?.ids?.get("anilist") ?: t.url.takeIf { t.source == ANILIST }
            val had = looks[t.key]
            if (t.key in kitsuOf || had?.seasons == false || (t.source != DIRECT && t.source != TMDB && (mal != null || anilist != null))) return animeLooks(t, mal, anilist, near)
            if (had != null && episodes.none { lacks(t, had, it) }) return
            if (!explore.hasKey || !looking.add(t.key)) return
            try {
                val show = when {
                    t.source == TMDB -> t.url.takeIf { it.startsWith("tv/") }?.substringAfter('/')
                    t.source == DIRECT -> showOfPack(t.name).let { (name, year) -> explore.lookUp(name, year, true)?.tmdb }
                    else -> (d?.ids?.get("tmdb")?.takeIf { d.title.source == TMDB } ?: idsOf(t, d, false)["imdb"]?.let { explore.showOfImdb(it) }
                        // A season as a title of its own, without ids: its show, where TMDB's season began the year it says.
                        ?: seasonInName(t.name)?.let { n -> (t.year ?: d?.title?.year)?.let { y -> explore.showOfSeason(lookupName(t.name), n, y) } })
                } ?: return
                val unnumbered = seasonInName(t.name) ?: 1
                val all = explore.episodesOf(show, episodes.mapNotNull { if (it.number != null) it.season ?: unnumbered else null }.distinct().take(40))
                // A season the source numbers on past TMDB's last episode counts them otherwise (a film in three parts TMDB has
                // as one): from there on each picture would be another episode's, so that season has none.
                val past = episodes.mapNotNull { e -> (numberInName(e.name)?.toIntOrNull() ?: e.number)?.let { (e.season ?: unnumbered) to it } }
                    .groupBy({ it.first }, { it.second }).filter { (s, ns) -> all.keys.any { it.first == s } && ns.max() > all.keys.filter { it.first == s }.maxOf { it.second } }.keys
                val by = all.filterKeys { it.first !in past }
                if (by.isNotEmpty() || past.isNotEmpty() && had != null) keepLooks(t, Looks(unnumbered, had?.by.orEmpty().filterKeys { it.first !in past } + by))
                else if (had != null) lookedAt[t.key] = platform.now()
            } finally { looking.remove(t.key) }
        } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
    }
    private suspend fun animeLooks(t: Title, mal: String?, anilist: String?, near: List<Episode>) = lookingAnime.withLock {
        val had = looks[t.key] ?: Looks(0, emptyMap(), seasons = false)
        val numbers = near.filter { lacks(t, had, it, unasked = true) }.mapNotNull { e -> numberInName(e.name)?.toIntOrNull() ?: e.number }
        if (numbers.isEmpty()) return@withLock
        val anime = if (t.key in kitsuOf) kitsuOf[t.key] else kitsu.animeOf(mal, anilist).also { kitsuOf[t.key] = it }
        val got = HashMap(anime?.let { kitsu.episodesOf(it, numbers) }.orEmpty()); var failed = false
        // What Kitsu has no picture of (most of what is new): TMDB's, its name where Kitsu has none.
        if (numbers.any { got[it]?.picture == null } && (mal != null || anilist != null)) {
            val more = try { explore.animeEpisodes(mal, anilist, anime?.let { runCatching { kitsu.about(it) }.getOrNull() }, listOf(t.name)) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
            for (n in numbers) { val k = got[n]; if (k?.picture != null) continue; val m = more?.get(n) ?: continue; got[n] = EpisodeLook(k?.name ?: m.name, m.picture, k?.plot ?: m.plot) }
            // TMDB couldn't be asked (AniList's limit, no connection): only what has a picture is kept, so the rest is asked again.
            if (more == null) { failed = true; got.entries.removeAll { it.value.picture == null } }
        }
        if (got.isNotEmpty()) keepLooks(t, Looks(0, had.by + got.mapKeys { 0 to it.key }, seasons = false))
        else if (looks[t.key] != null && !failed) lookedAt[t.key] = platform.now()
    }
    fun setMatch(t: Title, m: Match) { looks.remove(t.key); change { it.copy(matches = (it.matches + (t.key to m)).let { all -> if (all.size > 300) all.entries.drop(1).associate { e -> e.key to e.value } else all }) } }

    /** Titles by name, series and films together, the kind asked for first. */
    suspend fun matches(name: String, film: Boolean): List<Match> = coroutineScope {
        val q = name.encodeToByteArray().joinToString("") { b -> val c = b.toInt() and 0xff; if (c.toChar().isLetterOrDigit() && c < 128) c.toChar().toString() else "%" + c.toString(16).uppercase().padStart(2, '0') }
        suspend fun ask(kind: String) = withContext(Dispatchers.Default) { parseMatches(platform.fetch("https://v3-cinemeta.strem.io/catalog/$kind/top/search=$q.json"), kind == "movie") }
        val both = listOf(async { runCatching { ask("series") } }, async { runCatching { ask("movie") } }).awaitAll()
        if (both.all { it.isFailure }) throw EngineError(tr("No answer"))
        val (series, films) = both.map { it.getOrDefault(emptyList()).take(6) }
        if (film) films + series else series + films
    }

    // Library
    fun isSaved(t: Title) = saved.library.any { it.key == t.key }
    fun toggleSaved(t: Title) { if (isSaved(t)) sync.gone("b", t); change { s -> s.copy(library = if (s.library.any { it.key == t.key }) s.library.filter { it.key != t.key } else listOf(t) + s.library) } }
    /** In My list or in one of the person's own. */
    fun kept(t: Title) = isSaved(t) || saved.collections.any { c -> c.items.any { it.key == t.key } }
    fun toggleIn(id: String, t: Title) = change { s -> s.copy(collections = s.collections.map { c -> if (c.id != id) c else c.copy(items = if (c.items.any { it.key == t.key }) c.items.filter { it.key != t.key } else listOf(t) + c.items) }) }
    /** Its id. */
    /**
     * Keep watching, My list and marks from a CloudStream backup (see CloudStreamImport.kt). Its lists of
     * extensions are added; titles of sources not installed here are named in the answer, to add and import
     * again. What is here already stays where it is newer. Returns what to tell.
     */
    // ---- Checking sources: each one's home page, a title on it, and that title's links ----

    enum class Health { Unchecked, Working, Partly, Broken }
    @kotlinx.serialization.Serializable @androidx.compose.runtime.Immutable
    data class SourceCheck(val health: Health, val note: String, val ms: Long = 0, val running: Boolean = false, /** When it was checked. */ val at: Long = 0)
    /** By source id; kept in a file of their own, so they are there after a restart. */
    val checks = androidx.compose.runtime.mutableStateMapOf<String, SourceCheck>()
    private var checksRead = false
    /** How far this device's clock is off, in minutes, as found when sources were last checked. */
    var clockOffMinutes by mutableStateOf(0L)

    suspend fun readChecks() {
        if (checksRead) return
        checksRead = true
        val kept = withContext(Dispatchers.Default) { platform.read("checks.json")?.let { runCatching { json.decodeFromString<Map<String, SourceCheck>>(it) }.getOrNull() } }
        kept?.forEach { (k, v) -> if (k !in checks) checks[k] = v.copy(running = false) }
    }
    private suspend fun keepChecks() {
        val done = checks.filterValues { !it.running }
        withContext(Dispatchers.Default) { platform.write("checks.json", json.encodeToString(done)) }
    }
    /** A clock far off makes many sources answer nothing: told on the page, not taken for broken sources. */
    private suspend fun lookAtClock() {
        val at = saved.repos.firstOrNull()?.url ?: return
        clockOffMinutes = (platform.clockOff(at) ?: return) / 60_000
    }

    /** The sources there are to check: those of CloudStream extensions. */
    val checkable get() = sources.filter { it.addon == null && it.manga == null && !it.sky && !it.novel && it.server == null }

    suspend fun checkSource(s: Source, alone: Boolean = false) {
        if (alone) lookAtClock()
        checks[s.id] = SourceCheck(checks[s.id]?.health ?: Health.Unchecked, tr("Checking…"), running = true)
        val start = platform.now()
        val (health, note) = try {
            withTimeoutOrNull(CHECK_MS) { checkOnce(s) } ?: (Health.Broken to tr("Took too long"))
        } catch (e: CancellationException) { checks.remove(s.id); throw e }
        catch (e: Throwable) { Health.Broken to tr("It failed: {1}", why(e)) }
        checks[s.id] = SourceCheck(health, note, platform.now() - start, at = platform.now())
        keepChecks()
    }

    /** Every source, a few at a time. */
    suspend fun checkAll() = coroutineScope {
        lookAtClock()
        val room = kotlinx.coroutines.sync.Semaphore(3)
        checkable.map { s -> launch { room.acquire(); try { checkSource(s) } finally { room.release() } } }.joinAll()
    }

    private fun why(e: Throwable) = (e.message ?: e::class.simpleName ?: "").lineSequence().first().take(90)

    private suspend fun checkOnce(s: Source): Pair<Health, String> {
        val path = ensure(s)
        // A title to try: the first on its home page, else the first a search finds.
        val first: Title = if (s.hasMainPage) {
            // Up to three of its rows, so that one empty row doesn't count against it.
            var found: Title? = null; var failed: Throwable? = null
            for (section in s.sections.take(3).ifEmpty { listOf(null) }) {
                val home = try {
                    call("mainPage") { put("provider", s.name); put("plugin", path); put("page", 1); section?.let { put("section", it) } }
                } catch (e: CancellationException) { throw e } catch (e: Throwable) { failed = e; continue }
                found = home.arr("sections").asSequence().flatMap { it.jsonObject.arr("items") }.mapNotNull { title(it.jsonObject, s) }.firstOrNull()
                if (found != null) break
            }
            found ?: return Health.Broken to (failed?.let { tr("Home page: {1}", why(it)) } ?: tr("Its home page is empty"))
        } else {
            try { search(s, "love")?.items?.firstOrNull() } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                ?: return Health.Partly to tr("It has no home page, and a search found nothing")
        }
        val d = try { details(first) } catch (e: CancellationException) { throw e } catch (e: Throwable) { return Health.Broken to tr("Opening {1}: {2}", first.name, why(e)) }
        val data = d.episodes.firstOrNull()?.data ?: d.movieData ?: return Health.Partly to tr("{1} has nothing to play", first.name)
        val got = try { find(first, data, own = true) } catch (e: CancellationException) { throw e } catch (e: Throwable) { return Health.Partly to tr("Links for {1}: {2}", first.name, why(e)) }
        return if (got.links.isEmpty()) Health.Partly to tr("No links for {1}", first.name)
            else Health.Working to tr("Links found: {1}", got.links.size)
    }

    /** Whether anything is reached from here, asked at most each minute: a device without a connection doesn't mark its sources. */
    private var reachedAt = 0L to false
    private suspend fun online(): Boolean {
        if (platform.now() - reachedAt.first < 60_000) return reachedAt.second
        val at = saved.repos.firstOrNull()?.url ?: return false
        return (platform.clockOff(at) != null).also { reachedAt = platform.now() to it }
    }
    /**
     * How a source did as it was used (its streams asked for, or looked in for another's title), on the Check page too: one that
     * failed ([failure]: an error, not merely without the title) is marked not working where this device reaches other sites;
     * one marked so that gives links again is marked working. Not one being checked.
     */
    fun used(id: String, failure: Throwable?) {
        if (checkable.none { it.id == id } || checks[id]?.running == true) return
        if (failure == null && checks[id]?.health != Health.Broken && checksRead) return
        scope.launch {
            readChecks()
            if (checks[id]?.running == true) return@launch
            if (failure == null) {
                if (checks[id]?.health != Health.Broken) return@launch
                checks[id] = SourceCheck(Health.Working, tr("It gave links again"), at = platform.now())
            } else {
                if (!online()) return@launch
                checks[id] = SourceCheck(Health.Broken, tr("It failed while in use: {1}", why(failure)), at = platform.now())
            }
            keepChecks()
        }
    }
    /** Marked not working in the last day: left out when other sources are looked in, until it is checked or a day has passed. */
    fun resting(id: String) = checks[id]?.let { it.health == Health.Broken && !it.running && platform.now() - it.at < RESTS } == true

    /** The extension a source comes in: what goes when it is removed, with the other sources in it. */
    fun extensionOf(s: Source) = saved.installed.firstOrNull { i -> i.sources.any { it.id == s.id } }
    /** Of the sources to check, those of the same site added from more than one extension: by id, the extensions of the others. */
    val twins: Map<String, List<Installed>> get() {
        val of = checkable.mapNotNull { s -> extensionOf(s)?.let { s to it } }
        return twinsOf(of.map { (s, i) -> s.name to i.key }).mapValues { (_, keys) -> keys.mapNotNull { k -> saved.installed.firstOrNull { it.key == k } } }
            .let { by -> of.mapNotNull { (s, i) -> by[s.name]?.filter { it.key != i.key }?.takeIf { it.isNotEmpty() }?.let { s.id to it } }.toMap() }
    }
    /** The extensions of [these] sources removed, each once; what is told. */
    fun forgetSources(these: List<Source>) = scope.launch {
        val gone = these.mapNotNull { extensionOf(it) }.distinctBy { it.key }
        for (i in gone) { remove(i); i.sources.forEach { checks.remove(it.id) } }
        keepChecks(); showHome(); notice = tr("{1} removed", counted(gone.size, "extension"))
    }

    /** A backup read, its lists of extensions added, and the extensions that give the sources it uses but are missing here. */
    class CloudStreamPlan(val backup: CloudStreamBackup, val install: List<Pair<Repo, PluginInfo>>, val listsAdded: Int)

    /** Null when [text] isn't a CloudStream backup. */
    suspend fun planCloudStream(text: String): CloudStreamPlan? {
        val b = parseCloudStreamBackup(text) ?: return null
        var lists = 0
        for (r in b.repos) if (saved.repos.none { it.url.trimEnd('/') == r.trimEnd('/') }) {
            if (runCatching { repoAt(r) }.getOrNull() != null) lists++
        }
        val needed = (b.bookmarks.map { it.item.source } + b.resume.map { it.item.source }).distinct()
            .filter { n -> sources.none { it.addon == null && it.name == n } }
        val install = needed.mapNotNull { extensionFor(it) }.filter { (r, p) -> installed(r, p) == null }.distinctBy { it.second.url }
        return CloudStreamPlan(b, install, lists)
    }

    /**
     * The extension, in a list added here, that most likely gives the source called [name]: one whose name is in
     * the source's ("Kisskh" in "Kisskh Asia", "Olevod" in "欧乐影院 Olevod"), else one whose description starts
     * with it ("321Movies (321movies.xyz): …" for "321Movies CS"). The longest match wins.
     */
    private fun extensionFor(name: String): Pair<Repo, PluginInfo>? {
        fun norm(x: String) = x.lowercase().filter { it.isLetterOrDigit() }
        val whole = norm(name)
        val core = norm(name.replace(Regex("""\s+(CS|Asia|Asian)$""", RegexOption.IGNORE_CASE), ""))
        var best: Triple<Repo, PluginInfo, Int>? = null
        for (r in saved.repos) for (p in r.plugins) {
            val byName = listOf(p.internalName, p.name).map(::norm).filter { it.length >= 3 }
                .maxOfOrNull { c -> if (c == whole) 1000 else if (c in whole) c.length else 0 } ?: 0
            val byAbout = if (core.length >= 4 && p.description?.let { norm(it).startsWith(core) } == true) 500 else 0
            val score = maxOf(byName, byAbout)
            if (score > 0 && (best == null || score > best.third)) best = Triple(r, p, score)
        }
        return best?.let { it.first to it.second }
    }

    /** Installs [what] one after the other, saying how far it is. */
    suspend fun installAll(what: List<Pair<Repo, PluginInfo>>) {
        for ((i, rp) in what.withIndex()) {
            notice = tr("Installing {1}, {2} of {3}", rp.second.name, i + 1, what.size).also { doing = it }
            toggleInstall(rp.second, rp.first).join()
        }
    }

    suspend fun importCloudStream(plan: CloudStreamPlan): String {
        val b = plan.backup
        val lists = plan.listsAdded
        val missing = LinkedHashSet<String>()
        fun titleOf(i: CloudStreamBackup.Item): Title? {
            val src = sources.firstOrNull { it.addon == null && it.name == i.source } ?: return null.also { missing += i.source }
            return Title(i.name, i.url, src.id, i.poster, type = i.type)
        }
        // My list (Watching, Plan to watch); Completed, On hold and Dropped each in a list of their own.
        val mine = ArrayList<Title>()
        val others = LinkedHashMap<Int, MutableList<Title>>()
        for (bm in b.bookmarks.sortedByDescending { it.at }) {
            val t = titleOf(bm.item) ?: continue
            if (bm.list == CloudStreamBackup.WATCHING || bm.list == CloudStreamBackup.PLAN_TO_WATCH) mine += t else others.getOrPut(bm.list) { mutableListOf() } += t
        }
        // Keep watching: the episode is found by its number on the title's page, which gives what plays it.
        val progress = ArrayList<Progress>()
        val marked = HashMap<Title, List<Pair<Episode, Float>>>()
        var unopened = 0
        val ids = (b.resume.map { it.item } + b.bookmarks.map { it.item }).associateBy { it.id }
        // (title here, its Keep watching entry or none, its id in the backup)
        val titles = b.resume.mapNotNull { r -> titleOf(r.item)?.let { Triple(it, r, r.item.id) } } +
            b.seen.map { it.title }.distinct().filter { id -> b.resume.none { it.item.id == id } }
                .mapNotNull { id -> ids[id]?.let { i -> titleOf(i)?.let { Triple(it, null, id) } } }
        for ((t, r, id) in titles) {
            val d = runCatching { details(t) }.getOrNull() ?: run { if (r != null) unopened++; null } ?: continue
            fun episode(season: Int?, number: Int?) = if (number == null) null
                else d.episodes.firstOrNull { it.number == number && (it.season ?: 1) == (season ?: 1) } ?: d.episodes.firstOrNull { it.number == number }
            marked[t] = b.seen.filter { it.title == id }.mapNotNull { s ->
                episode(s.season, s.episode)?.let { it to if (finished(s.positionMs, s.durationMs)) 1f else maxOf(s.positionMs.toFloat() / s.durationMs, .01f) }
            }
            if (r == null) continue
            val e = episode(r.season, r.episode)
            val data = e?.data ?: d.movieData ?: continue
            progress += Progress(t, data, e?.name, r.positionMs, r.durationMs, r.at, e?.season, e?.number, e?.poster ?: d.background, backdrop = d.background)
        }
        val listNames = mapOf(CloudStreamBackup.COMPLETED to tr("Finished watching"), CloudStreamBackup.ON_HOLD to tr("On hold"), CloudStreamBackup.DROPPED to tr("Dropped"))
        var intoLists = 0; var newMine = 0; var newWatching = 0
        change { s ->
            var collections = s.collections
            for ((list, items) in others) {
                val name = listNames[list] ?: continue
                val had = collections.firstOrNull { it.name == name }
                val add = items.filter { t -> had?.items?.none { it.key == t.key } ?: true }
                intoLists += add.size
                collections = if (had != null) collections.map { if (it === had) it.copy(items = add + it.items) else it }
                    else collections + OwnList("c" + platform.now().toString(36) + list, name, add)
            }
            val fresh = progress.filter { p -> s.history.none { it.title.key == p.title.key && it.at >= p.at } }
            newWatching = fresh.size
            val addMine = mine.filter { m -> s.library.none { it.key == m.key } }
            newMine = addMine.size
            val history = (fresh +
                s.history.filter { h -> progress.none { it.title.key == h.title.key && it.at > h.at } }).sortedByDescending { it.at }.take(80)
            var marks = s.marks
            // Never less than here already: the further of the two marks stays.
            for ((t, eps) in marked) for ((e, f) in eps) marks = marks.mark(t, listOf(e), maxOf(f, marks[t.key]?.get(e.id) ?: 0f))
            s.copy(library = addMine + s.library, history = history, collections = collections, marks = marks)
        }
        val said = mutableListOf<String>()
        val matched = progress.isNotEmpty() || mine.isNotEmpty() || others.isNotEmpty()
        when {
            newWatching > 0 || newMine > 0 || intoLists > 0 -> said += tr("Added from CloudStream: {1} to Keep watching, {2} to My list.", newWatching, newMine)
            matched -> said += tr("Everything in that backup is here already.")
            else -> said += tr("Nothing could be added from that backup.")
        }
        if (intoLists > 0) said += tr("{1} to the lists Finished watching, On hold and Dropped.", intoLists)
        if (lists > 0) said += tr("Lists of extensions added: {1}.", lists)
        if (missing.isNotEmpty()) said += tr("Not added, as these sources aren't installed here: {1}. Add them in Extensions, then import again.", missing.joinToString(", "))
        if (unopened > 0) said += tr("{1} couldn't be opened just now: import again later.", unopened)
        return said.joinToString("\n\n")
    }

    /** A Mihon backup read, its lists of extensions added, and the extensions that give the sources it uses but are missing here. */
    class MihonPlan(val backup: MihonBackup, val install: List<Pair<Repo, PluginInfo>>, val listsAdded: Int)

    /** The manga source here with Mihon's id [id]. */
    private fun mihonSource(id: String) = sources.firstOrNull { it.manga == id && !it.anime }

    /** Null when [bytes] aren't a Mihon backup. */
    suspend fun planMihon(bytes: ByteArray): MihonPlan? {
        val b = withContext(Dispatchers.Default) { parseMihonBackup(bytes) } ?: return null
        var lists = 0
        // Newer backups say the list's own address (…/index.pb), older ones the folder it is in.
        if (platform.reads) for (r in b.repos) {
            val at = if (isMangaList(r)) r else "$r/index.min.json"
            if (saved.repos.none { it.manga && it.url.substringBeforeLast('/') == at.substringBeforeLast('/') }) { if (runCatching { repoAt(at) }.getOrNull() != null) lists++ }
        }
        val needed = b.manga.map { it.source }.distinct().filter { mihonSource(it) == null }.mapNotNull { b.sources[it]?.ifBlank { null } }
        val install = if (!platform.reads) emptyList() else needed.mapNotNull { mangaExtensionFor(it) }.filter { (r, p) -> installed(r, p) == null }.distinctBy { it.second.url }
        return MihonPlan(b, install, lists)
    }

    /** The manga extension, in a list added here, that gives Mihon's source [name] ("MangaDex" in "Tachiyomi: MangaDex"; "Asura Scans" also as "AsuraScans"). */
    private fun mangaExtensionFor(name: String): Pair<Repo, PluginInfo>? {
        fun norm(x: String) = x.removePrefix("Tachiyomi: ").replace(Regex("""\s*\([A-Za-z-]{2,6}\)$"""), "").lowercase().filter { it.isLetterOrDigit() }
        val want = norm(name).ifEmpty { return null }
        val all = saved.repos.filter { it.manga && !it.anime }.flatMap { r -> r.plugins.filter { !it.anime }.map { r to it } }
        return all.firstOrNull { norm(it.second.name) == want } ?: all.firstOrNull { norm(it.second.name).let { n -> n.length >= 4 && (want.startsWith(n) || n.startsWith(want)) } }
    }

    suspend fun importMihon(plan: MihonPlan): String {
        val b = plan.backup
        val missing = LinkedHashSet<String>()
        fun titleOf(m: MihonBackup.Manga): Title? {
            val src = mihonSource(m.source) ?: return null.also { missing += b.sources[m.source]?.ifBlank { null } ?: m.source }
            return Title(m.title, m.url, src.id, m.cover, src.headers, MangaParts.KIND)
        }
        val titled = b.manga.mapNotNull { m -> titleOf(m)?.let { m to it } }
        // The library is My list, the newest added first; each of its categories a list of its own too.
        val mine = titled.filter { it.first.favorite }.sortedByDescending { it.first.added }
        // Chapters read: by their number, which needs nothing from the source; others once its page is opened below.
        fun readMarks(m: MihonBackup.Manga, episodes: List<Episode>?): List<Episode> {
            val read = m.chapters.filter { it.read }
            if (episodes == null) return read.mapNotNull { c -> c.number.takeIf { it >= 0 && it == kotlin.math.floor(it) }?.let { Episode(c.name, null, it.toInt(), "", null, null, null) } }
            val byUrl = episodes.associateBy { chapterUrl(it) }
            return read.mapNotNull { byUrl[it.url] }
        }
        // Keep reading: the chapter last read of the most recent, found on the title's page, which gives what opens it.
        val recent = titled.mapNotNull { (m, t) -> m.history.maxByOrNull { it.value }?.let { (url, at) -> Triple(m, t, url to at) } }
            .filter { it.third.second > 0 }.sortedByDescending { it.third.second }.take(20)
        val progress = ArrayList<Progress>()
        val opened = HashMap<String, List<Episode>>()
        var unopened = 0
        for ((m, t, last) in recent) {
            val d = runCatching { details(t) }.getOrNull() ?: run { unopened++; null } ?: continue
            opened[t.key] = d.episodes
            val e = d.episodes.firstOrNull { chapterUrl(it) == last.first } ?: continue
            val c = m.chapters.firstOrNull { it.url == last.first }
            val p = if (c?.read == true) Progress(t, e.data, e.name, 1, 1, last.second, e.season, e.number, d.background, backdrop = d.background)
                else Progress(t, e.data, e.name, ((c?.lastPage ?: 0) + 1).toLong(), 0, last.second, e.season, e.number, d.background, backdrop = d.background)
            settle(p, d)?.let { progress += it.copy(at = last.second) }
        }
        val categories = LinkedHashMap<String, MutableList<Title>>()
        for ((m, t) in mine) for (c in m.categories) categories.getOrPut(c) { mutableListOf() } += t
        var newMine = 0; var newReading = 0; var intoLists = 0; var chapters = 0
        change { s ->
            val addMine = mine.map { it.second }.filter { t -> s.library.none { it.key == t.key } }
            newMine = addMine.size
            var collections = s.collections
            for (name in b.categories) {
                val items = categories[name] ?: continue
                val had = collections.firstOrNull { it.name == name.take(40) }
                val add = items.filter { t -> had?.items?.none { it.key == t.key } ?: true }
                intoLists += add.size
                collections = if (had != null) collections.map { if (it === had) it.copy(items = it.items + add) else it }
                    else collections + OwnList("c" + platform.now().toString(36) + collections.size, name.take(40), add)
            }
            val fresh = progress.filter { p -> s.history.none { it.title.key == p.title.key && it.at >= p.at } }
            newReading = fresh.size
            val history = (fresh + s.history.filter { h -> fresh.none { it.title.key == h.title.key } }).sortedByDescending { it.at }.take(80)
            var marks = s.marks
            for ((m, t) in titled) {
                val read = readMarks(m, opened[t.key]).filter { marks[t.key]?.get(it.id) != 1f }
                chapters += read.size
                if (read.isNotEmpty()) marks = marks.mark(t, read, 1f)
            }
            s.copy(library = addMine + s.library, history = history, collections = collections, marks = marks)
        }
        val said = mutableListOf<String>()
        when {
            newMine > 0 || newReading > 0 || intoLists > 0 || chapters > 0 -> said += tr("Added from Mihon: {1} to My list, {2} to Keep watching.", newMine, newReading)
            titled.isNotEmpty() -> said += tr("Everything in that backup is here already.")
            else -> said += tr("Nothing could be added from that backup.")
        }
        if (intoLists > 0) said += tr("{1} to lists named as its categories.", intoLists)
        if (chapters > 0) said += tr("Chapters marked read: {1}.", chapters)
        if (plan.listsAdded > 0) said += tr("Lists of extensions added: {1}.", plan.listsAdded)
        if (!platform.reads) said += tr("Manga can't be read on this device. Import it on another, and sync brings it here.")
        else if (missing.isNotEmpty()) said += tr("Not added, as these sources aren't installed here: {1}. Add them in Extensions, then import again.", missing.joinToString(", "))
        if (unopened > 0) said += tr("{1} couldn't be opened just now: import again later.", unopened)
        return said.joinToString("\n\n")
    }
    /** A manga chapter's address at its source, as the manga host gave it. */
    private fun chapterUrl(e: Episode) = runCatching { (Json.parseToJsonElement(e.data) as? JsonObject)?.get("url")?.let { (it as? JsonPrimitive)?.contentOrNull } }.getOrNull()

    // Backup and restore
    /** Signed in to a tracker or a media server in any profile, or a subtitle site's or debrid service's key set: what only a backup with a password keeps. */
    suspend fun signedIn() = saved.keys != saved.keys.unlocked() ||
        withContext(Dispatchers.Default) { (profiles.map { "trackers-${it.id}" } + saved.servers.map { "server-${it.id}" }).any { platform.secret(it) != null } }
    /** Everything kept here, every profile's, as a backup's text (see Backup.kt). With a [password] it is locked, and holds the sign-ins and the subtitle sites' and debrid services' keys too. */
    suspend fun backup(password: String? = null): String {
        val locked = !password.isNullOrEmpty()
        val s = saved.let { if (locked) it else it.copy(keys = it.keys.unlocked()) }
        val shelves = profiles.filter { it.id != s.profile }.associate { it.id to shelfOf(it.id) }
        val kits = withContext(Dispatchers.Default) { (profiles.map { kitFile(it) }.toSet() - kitFile(profile)).associateWith { readKit(it) }.filterValues { it != Kit() } }
        val files = withContext(Dispatchers.Default) { (s.playlists.filter { it.kept }.map { it.url.removePrefix(KEPT) } + profiles.mapNotNull { it.photo?.let(::photoFile) }).mapNotNull { f -> platform.read(f)?.takeIf { it.isNotEmpty() }?.let { f to it } }.toMap() }
        val secrets = if (!locked) emptyMap() else withContext(Dispatchers.Default) {
            (profiles.map { "trackers-${it.id}" } + s.servers.map { "server-${it.id}" }).mapNotNull { n -> platform.secret(n)?.let { n to it } }.toMap() }
        return withContext(Dispatchers.Default) { json.encodeToString(Backup(version = platform.version, made = platform.now(), saved = s, shelves = shelves, kits = kits, files = files, secrets = secrets)).let { if (locked) lockBackup(it, password!!) else it } }
    }

    /** A backup read; the extensions of the profile in use there (by the same profile, else the one in use then), and those of them not installed here. */
    class RestorePlan(val backup: Backup, val kit: Kit, val install: List<Pair<Repo, PluginInfo>>, /** Other profiles' own extensions the backup has, not here. */ val elsewhere: List<String> = emptyList())

    /** Null when [text] isn't a backup of this app's. */
    fun planRestore(text: String): RestorePlan? {
        val b = parseBackup(text) ?: return null
        val same = ordered(b.saved.profiles).firstOrNull { it.id == profile.id }
        val kit = same?.let { b.kitOf(it) } ?: b.saved.kit()
        val repos = kit.repos + saved.repos
        val install = kit.installed.filter { i -> saved.installed.none { it.info.internalName == i.info.internalName } }.mapNotNull { i ->
            val r = repos.firstOrNull { it.url == i.repo } ?: repos.firstOrNull { r -> r.plugins.any { it.internalName == i.info.internalName } } ?: return@mapNotNull null
            if (r.manga && !platform.reads) return@mapNotNull null
            r to (r.plugins.firstOrNull { it.internalName == i.info.internalName } ?: i.info)
        }.distinctBy { it.second.url }
        return RestorePlan(b, kit, install, otherKits(b).flatMap { (_, theirs) -> installable(theirs).filter { i -> saved.installed.none { it.info.internalName == i.info.internalName } }.map { it.info.name } }.distinct())
    }
    /** Other profiles with extensions of their own, here or coming from the backup: their file here, and their extensions in the backup. */
    private fun otherKits(b: Backup) = (profiles + b.saved.profiles.filter { p -> profiles.none { it.id == p.id } }).filter { it.ownExtensions && kitFile(it) != kitFile(profile) }.distinctBy { kitFile(it) }
        .mapNotNull { p -> val there = ordered(b.saved.profiles).firstOrNull { it.id == p.id } ?: return@mapNotNull null; b.kitOf(there)?.let { kitFile(p) to it } }
    /** What of [k] this device can install. */
    private fun installable(k: Kit) = k.installed.filter { i -> !(k.repos.firstOrNull { it.url == k.repoOf(i) }?.manga == true && !platform.reads) }
    /** Another profile's own extensions, installed into its file: each from its list as the backup has it, with what it kept of its own. */
    private suspend fun installInto(file: String, theirs: Kit): Int {
        val here = withContext(Dispatchers.Default) { readKit(file) }
        val todo = installable(theirs).filter { i -> here.installed.none { it.info.internalName == i.info.internalName } }
        val made = ArrayList<Installed>()
        for ((n, i) in todo.withIndex()) {
            val r = (here.repos + theirs.repos).firstOrNull { it.url == theirs.repoOf(i) } ?: continue
            val info = r.plugins.firstOrNull { it.internalName == i.info.internalName } ?: i.info
            notice = tr("Installing {1}, {2} of {3}", info.name, n + 1, todo.size).also { doing = it }
            try { made += fetchPlugin(info, r, i.key).copy(prefs = i.prefs) } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
        }
        if (made.isNotEmpty()) withContext(Dispatchers.Default) { platform.write(file, json.encodeToString(readKit(file).let { k -> k.copy(installed = k.installed + made) })) }
        notice = null
        return made.size
    }

    /** What the backup has that isn't here is added: profiles, their lists and history, extensions' lists, media servers and keys. Its settings are taken. */
    suspend fun restore(plan: RestorePlan, install: Boolean): String {
        val b = plan.backup
        val before = saved.shelf(); val repos = saved.repos.size; val servers = saved.servers.size
        // The first one is always here: the backup's name and picture for it, where none was given here. Others as there is room.
        val missing = b.saved.profiles.filter { p -> saved.profiles.none { it.id == p.id } }
        val newProfiles = missing.filter { it.id == MAIN } + missing.filter { it.id != MAIN }.take(maxOf(0, MOST_PROFILES - profiles.size))
        val added = newProfiles.count { it.id != MAIN }
        // Playlists kept from a file come with their text; one the backup lacks the text of stays out. So do profiles' own pictures.
        withContext(Dispatchers.Default) { for ((f, text) in b.files) if ((f.startsWith("playlist-") || f.startsWith("photo-")) && '/' !in f && platform.read(f).isNullOrEmpty()) platform.write(f, text) }
        val whole = b.saved.playlists.filter { !it.kept || it.url.removePrefix(KEPT) in b.files || saved.playlists.any { h -> h.url == it.url } }
        change { s ->
            s.with(s.kit().merged(plan.kit)).with(s.shelf().merged(b.shelfOf(s.profile) ?: Shelf())).copy(
                profiles = s.profiles + newProfiles,
                prefs = b.saved.prefs.copy(downloadPlace = s.prefs.downloadPlace),
                keys = s.keys.filled(b.saved.keys),
                servers = s.servers + b.saved.servers.filter { x -> s.servers.none { it.id == x.id } },
                playlists = s.playlists + whole.filter { x -> s.playlists.none { it.url == x.url } },
                matches = b.saved.matches + s.matches,
                // The counts of time watched: the larger of each. The backup's device name isn't this one's.
                watched = watchedWith(s.watched, watchEntries(b.saved.watched.filterKeys { k -> ordered(s.profiles + newProfiles).any { it.id == k.substringBefore('|') } })),
            )
        }
        platform.network(prefs)
        // The other profiles: into their own files, beside what they have here.
        for (p in profiles) if (p.id != saved.profile) {
            val theirs = b.shelfOf(p.id) ?: continue
            val merged = shelfOf(p.id).merged(theirs)
            withContext(Dispatchers.Default) { platform.write(shelfFile(p.id), json.encodeToString(merged)) }
        }
        for (f in profiles.filter { kitFile(it) != kitFile(profile) }.groupBy { kitFile(it) }) {
            val theirs = b.kitOf(ordered(b.saved.profiles).firstOrNull { it.id == f.value[0].id } ?: f.value[0]) ?: continue
            withContext(Dispatchers.Default) { platform.write(f.key, json.encodeToString(readKit(f.key).merged(theirs))) }
        }
        if (install) for ((file, theirs) in otherKits(b)) installInto(file, theirs)
        // Sign-ins, from a locked backup: where there is none here, for profiles and servers that are here.
        var signedIn = 0
        for ((name, v) in b.secrets) {
            val ok = (name.startsWith("trackers-") && profiles.any { "trackers-${it.id}" == name }) || (name.startsWith("server-") && saved.servers.any { "server-${it.id}" == name })
            if (ok && platform.secret(name) == null) { platform.keepSecret(name, v); sync.secretChanged(name); signedIn++ }
        }
        if (install && plan.install.isNotEmpty()) {
            installAll(plan.install)
            // What SkyStream's plugins kept of their own.
            val kept = plan.kit.installed.filter { it.prefs.isNotEmpty() }.associate { it.info.internalName to it.prefs }
            if (kept.isNotEmpty()) change { s -> s.copy(installed = s.installed.map { i -> kept[i.info.internalName]?.takeIf { i.prefs.isEmpty() }?.let { i.copy(prefs = it) } ?: i }) }
            notice = null
        }
        trackers.load(); showHome(); if (saved.playlists.isNotEmpty()) live.load()
        val (mine, watching, lists) = gained(before, saved.shelf())
        val said = mutableListOf<String>()
        said += if (mine > 0 || watching > 0 || lists > 0) tr("Restored: {1} to My list, {2} to Keep watching, {3} to your other lists.", mine, watching, lists) else tr("Your lists here already had everything in the backup.")
        if (added > 0) said += tr("Profiles added: {1}.", added)
        if (saved.repos.size > repos) said += tr("Lists of extensions added: {1}.", saved.repos.size - repos)
        if (!install && (plan.install.isNotEmpty() || plan.elsewhere.isNotEmpty())) said += tr("Its extensions aren't installed: add them in Extensions.")
        val unsigned = saved.servers.drop(servers).count { b.secrets["server-${it.id}"] == null }
        if (unsigned > 0) said += tr("Media servers added: {1}. Sign in to them again in Media servers.", unsigned)
        else if (saved.servers.size > servers) said += tr("Media servers added: {1}.", saved.servers.size - servers)
        if (signedIn > 0) said += tr("Sign-ins restored: {1}.", signedIn)
        said += tr("Settings are as they were in the backup.")
        return said.joinToString("\n\n")
    }

    fun newCollection(name: String, t: Title? = null): String {
        val id = "c" + platform.now().toString(36) + (0..999).random()
        change { s -> s.copy(collections = s.collections + OwnList(id, name.take(40), listOfNotNull(t))) }
        return id
    }
    fun renameCollection(id: String, name: String) = change { s -> s.copy(collections = s.collections.map { if (it.id == id) it.copy(name = name.take(40)) else it }) }
    /** What was only in it stays saved: in My list, under its kind. */
    fun deleteCollection(id: String) = change { s ->
        val rest = s.collections.filter { it.id != id }
        val elsewhere = (s.library + rest.flatMap { it.items }).map { it.key }.toHashSet()
        val alone = s.collections.firstOrNull { it.id == id }?.items.orEmpty().filter { it.key !in elsewhere }
        s.copy(collections = rest, library = alone + s.library)
    }
    fun progress(t: Title) = saved.history.firstOrNull { it.title.key == t.key }
    /** A live channel has no place to come back to: it is never in Keep watching. Nor is a trailer. */
    private fun live(t: Title) = t.type == "Live" || t.source == LIVE || t.trailer
    /** A look is enough to find it again: first in Keep watching, at the place already reached if it is the same episode. */
    fun opened(t: Title, e: Episode) {
        if (!prefs.history || live(t)) return
        val p = progress(t)
        val q = if (p != null && (p.data == e.data || p.number != null && p.number == e.number && (p.season ?: 1) == (e.season ?: 1))) p.copy(at = platform.now(), newEpisode = false)
            else Progress(t, e.data, e.name, 0, 0, platform.now(), e.season, e.number, e.poster ?: known[t.key]?.background ?: p?.art, backdrop = known[t.key]?.background ?: p?.backdrop)
        change { s -> s.copy(history = (listOf(q) + s.history.filter { it.title.key != t.key }).take(80)) }
    }
    /** Time spent watching in the profile in use, counted here under this device's own name; not while history is off. */
    fun addWatched(ms: Long) {
        if (ms <= 0 || !prefs.history) return
        change { s -> val here = s.here.ifEmpty { newCode().take(12) }; val k = "${s.profile}|$here"; s.copy(here = here, watched = s.watched + (k to (s.watched[k] ?: 0) + ms)) }
    }
    /** How long [profile] has watched, on every device. */
    fun watchedMs(profile: String) = saved.watched.filterKeys { it.substringBefore('|') == profile }.values.sum()
    fun watched(t: Title, e: Episode, positionMs: Long, durationMs: Long, within: Float = 0f) {
        if (positionMs <= 0 || durationMs <= 0 || !prefs.history || live(t)) return
        val d = known[t.key]
        val p = Progress(t, e.data, e.name, positionMs, durationMs, platform.now(), e.season, e.number, e.poster ?: d?.background ?: progress(t)?.art, within = within, backdrop = d?.background ?: progress(t)?.backdrop)
        val settled = settle(p, d)
        sync.episode(p); if (settled == null) sync.ended(p)
        // The person's own server keeps how far, for its other apps and devices.
        source(t.source)?.takeIf { it.server != null }?.let { s -> scope.launch { runCatching { library.shelf(s).played(e.data, positionMs, durationMs) } } }
        change { s ->
            s.copy(
                history = (listOfNotNull(settled) + s.history.filter { it.title.key != t.key }).take(80),
                marks = s.marks.mark(t, listOf(e), if (finished(positionMs, durationMs)) 1f else maxOf(positionMs.toFloat() / durationMs, .01f)),
            )
        }
    }
    private fun Map<String, Map<String, Float>>.mark(t: Title, episodes: List<Episode>, to: Float?): Map<String, Map<String, Float>> {
        val own = this[t.key].orEmpty()
        // Watched stays watched when a person looks in again.
        val next = if (to == null) own - episodes.map { it.id }.toSet() else own + episodes.associate { it.id to if (to < 1f && own[it.id] == 1f) 1f else to }
        return if (next.isEmpty()) this - t.key else this + (t.key to next)
    }
    fun marks(t: Title) = saved.marks[t.key].orEmpty()
    fun setWatched(t: Title, episodes: List<Episode>, on: Boolean) = change { s ->
        val marked = s.copy(marks = s.marks.mark(t, episodes, if (on) 1f else null))
        // Keep watching follows when the episode it stands on is marked.
        val p = s.history.firstOrNull { it.title.key == t.key }
        val d = known[t.key]
        if (!on || p == null || d == null || episodes.none { it.data == p.data }) marked
        else { val last = queue(d.episodes, episodes[0]).last { it in episodes }; val q = settle(p.copy(data = last.data, season = last.season, number = last.number, positionMs = 1, durationMs = 1), d)
            marked.copy(history = if (q == null) s.history - p else s.history.map { if (it === p) q else it }) }
    }
    fun forget(t: Title) { sync.gone("h", t); change { s -> s.copy(history = s.history.filter { it.title.key != t.key }) } }
    /** The list alone: the marks on episodes stay, as when one is removed. */
    fun clearWatching() { for (p in saved.history) sync.gone("h", p.title); change { it.copy(history = emptyList()) } }
    /** Everything kept goes, but what brings titles where [extensions] are kept. */
    fun reset(extensions: Boolean) = scope.launch {
        // Only here: the other devices keep theirs.
        sync.stop()
        // Those of the others go with them; their files too, unless everything goes.
        val kits = profiles.map { kitFile(it) }.toSet() + SHARED_KIT - kitFile(profile)
        if (!extensions) { for (f in kits) for (i in withContext(Dispatchers.Default) { readKit(f) }.installed) runCatching { platform.delete(i.path) }; for (i in saved.installed) remove(i) }
        for (f in kits) withContext(Dispatchers.Default) { platform.write(f, "") }
        for (p in profiles) { platform.write(shelfFile(p.id), ""); trackers.forgetProfile(p.id) }
        change { s -> if (extensions) Saved(addons = s.addons, nuvio = s.nuvio, checkedAt = s.checkedAt, repos = s.repos, installed = s.installed, currentSource = s.currentSource, playlists = s.playlists) else Saved() }
        platform.network(prefs)
        platform.clearPictures(); known.clear(); sure.clear()
        trackers.load()
        showHome()
        notice = if (extensions) tr("Reset. Your extensions are kept") else tr("Everything is as on the first day")
    }
    fun clearHistory() { videoImpressions.clear(); for (p in saved.history) sync.gone("h", p.title); sync.placesGone(); change(quiet = true) { it.copy(history = emptyList(), marks = emptyMap()) } }
    fun keepWatching() = platform.now().let { now -> saved.history.filter { !live(it.title) && shows(it, now) && opensHere(it.title) } }
    /** The category [t] is in: its Keep watching is that one's. */
    fun mediaOf(t: Title) = prefs.mediaOfTitle(t, source(t.source))
    /**
     * What was just watched, where it waits in another category than the one in use (an anime from a source in Movies
     * too): the note says where ([Elsewhere]). Once a title while the app runs; after that Home's card says it.
     */
    var elsewhere by mutableStateOf<Pair<Progress, Media>?>(null)
    private val toldElsewhere = HashSet<String>()
    fun leftPlayer(t: Title) {
        val p = keepWatching().firstOrNull { it.title.key == t.key } ?: return
        val m = mediaOf(t)
        if (m != prefs.mediaNow && m in prefs.mediaShown() && toldElsewhere.add(t.key)) elsewhere = p to m
    }
    /** Home turns to [m], with [t]'s source where it shows there. */
    fun goTo(m: Media, t: Title?) {
        elsewhere = null
        val s = t?.let { source(it.source) }?.takeIf { m in prefs.mediaOf(it) }
        useMedia(m)
        if (s != null && s.id != current?.id) choose(s)
    }
    /**
     * Manga from another device where manga can't be read here (Android 6 and 7): kept, and synced on, but not shown. So
     * too what came of Aniyomi's anime extensions (their packages name their sources), which the same host runs.
     */
    fun opensHere(t: Title) = platform.reads || t.type != MangaParts.KIND && !t.source.startsWith(MangaParts.ANIYOMI)

    /** Asks the sources of caught-up shows for new episodes: one at a time, each at most every six hours. */
    suspend fun checkNew() {
        if (!prefs.checkNew) return
        val due = saved.history.filter { due(it, platform.now()) }.take(if (platform.lowMemory) 4 else 12)
        for (p in due) {
            val d = try { loadDetails(p.title) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
            val seen = marks(p.title).filterValues { it == 1f }.keys
            val q = if (d == null) p.copy(checkedAt = platform.now()) else recheck(p, d, seen, platform.now())
            // Watched or removed meanwhile: leave it.
            if (saved.history.none { it === p }) continue
            change { s -> s.copy(history = if (q == null) s.history - p else s.history.map { if (it === p) q else it }.sortedByDescending { it.at }) }
        }
    }

    // Sources
    /** A signed download that works for a short while only (GitHub release files, signed storage links). */
    private fun temporary(url: String) = url.contains("release-assets.githubusercontent.com") || url.contains("objects.githubusercontent.com") ||
        Regex("""[?&](X-Amz-Signature|X-Amz-Expires|se|sig|Expires)=""").containsMatchIn(url)

    private suspend fun fetchRepo(address: String): Repo = withContext(Dispatchers.Default) {
        if (isMangaList(address)) return@withContext MangaParts.repo(address, mangaCall("index") { put("url", address) }.jsonObject)
        val (followed, text) = platform.follow(address)
        // A short link is kept as where it leads (quicker, and short links get slow), but not a download that
        // GitHub signs for minutes only (a release's files): that one stops working, so the address given stays.
        val url = if (temporary(followed) && address.startsWith("http")) address else followed
        val whole = json.parseToJsonElement(text)
        // LNReader's lists are their plugins alone, with no name around them.
        if (whole is JsonArray) whole.mapNotNull { it as? JsonObject }.takeIf(NovelParts::isList)?.let { return@withContext NovelParts.repo(url, it) }
        val o = whole.jsonObject
        // A Stremio add-on or a Nuvio list given here is one of those, not an empty list of extensions.
        // SkyStream's may name other lists of its own instead ("repos"): theirs are read, one step down.
        val inner = if (o["pluginLists"] !is JsonArray && o["repos"] is JsonArray && (o["packageName"] != null || o["id"] != null))
            o.strings("repos").map { r -> async { runCatching { json.parseToJsonElement(platform.fetch(r)).jsonObject.strings("pluginLists") }.getOrDefault(emptyList()) } }.awaitAll().flatten() else null
        if (o["pluginLists"] !is JsonArray && inner == null) throw when {
            o["resources"] is JsonArray && o["id"] != null -> Elsewhere(url, nuvio = false)
            o["scrapers"] is JsonArray -> Elsewhere(url, nuvio = true)
            else -> IllegalArgumentException("not a list")
        }
        val entries = (inner ?: o.strings("pluginLists")).map { list -> async { (json.parseToJsonElement(platform.fetch(list)) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject } } }.awaitAll().flatten()
        // SkyStream's plugins (by packageName), or CloudStream's extensions (by internalName).
        val sky = SkyParts.isList(entries)
        val plugins = if (sky) entries.mapNotNull(SkyParts::plugin) else json.decodeFromJsonElement<List<PluginInfo>>(JsonArray(entries))
        Repo(url, o.str("name") ?: url, o.str("iconUrl"), plugins.distinctBy { it.internalName }, o.str("description")?.trim()?.takeIf { it.isNotEmpty() }, sky = sky)
    }
    /** A list as it is now, for Discover: read as adding it would, but not added. */
    internal suspend fun readList(address: String): Repo = fetchRepo(address)
    /** A list Discover read, added quietly where it isn't here yet: an extension of it is being installed. */
    internal fun keepRepo(r: Repo): Repo = saved.repos.firstOrNull { it.url.trimEnd('/') == r.url.trimEnd('/') } ?: r.also { change { s -> s.copy(repos = s.repos + r) } }
    /** What was given as a list of extensions is a Stremio add-on or a Nuvio list. */
    private class Elsewhere(val url: String, val nuvio: Boolean) : Exception()
    /** Added where it belongs, and said so. */
    private suspend fun rehome(e: Elsewhere): Boolean {
        val took = if (e.nuvio) addNuvio(e.url).await() else addAddon(e.url).await()
        if (took) notice = if (e.nuvio) tr("That is a Nuvio list. It was added under Nuvio") else tr("That is a Stremio add-on. It was added under Stremio")
        return took
    }

    /** Whether it was taken. */
    fun addRepo(input: String, sky: Boolean = false) = scope.async { if (input.trim().startsWith("cinexdr://", true)) { offer(input); true } else repoAt(input, sky) != null }
    /** Takes a link up: it is asked about first, as what it brings is code. */
    fun offer(link: String, name: String? = null) {
        val l = parseLink(link)
        if (l != null) offered = l
        else if (isPlayable(link)) opening = playDirect(this, link.trim(), name)
        else notice = tr("That link isn't one CineXDR+ knows")
    }
    /** To be played at once, handed over by another app. */
    var opening by mutableStateOf<Screen?>(null)
    fun accept(l: Link) = scope.launch {
        offered = null
        when (l.gives) { Gives.Party -> party.join(l.address, profile.name, profile.avatar)?.let { notice = it }
            Gives.Sync -> notice = if (sync.on) tr("This device syncs already") else sync.join(l.address)
            Gives.Pair -> notice = if (!sync.on) tr("Start syncing here first") else if (sync.approve(l.address)) tr("Added. It syncs in a moment") else tr("That PIN wasn't found, or is over"); Gives.Addon -> addAddon(l.address); Gives.Nuvio -> addNuvio(l.address); Gives.Music -> music.accept(l); Gives.List -> {
            val repo = repoAt(l.address) ?: return@launch
            if (l.plugins.isEmpty()) return@launch
            val want = named(repo.plugins, l)
            val missing = if (l.all) emptyList() else l.plugins.filter { n -> want.none { named(listOf(it), Link(Gives.List, "", listOf(n))).isNotEmpty() } }
            val todo = want.filter { installed(repo, it) == null }
            for ((i, p) in todo.withIndex()) { if (todo.size > 1) notice = tr("Installing {1}, {2} of {3}", p.name, i + 1, todo.size).also { doing = it }; toggleInstall(p, repo).join() }
            val got = todo.count { installed(repo, it) != null }
            notice = when {
                missing.isNotEmpty() -> tr("{1} has no extension called {2}", repo.name, missing.joinToString(", "))
                got < todo.size -> if (todo.size == 1) tr("{1} could not be installed", todo[0].name) else tr("{1} of {2} installed", got, todo.size)
                todo.isEmpty() -> if (want.size == 1) tr("{1} is already installed", want[0].name) else tr("They are already installed")
                else -> if (got == 1) tr("{1} is installed", todo[0].name) else tr("{1} extensions installed", got)
            }
        } }
    }
    private val ownCodes = emptyMap<String, String>()
    private fun host(u: String) = u.substringAfter("://").substringBefore('/')
    // Lists an extension adds (a "mega repository" adds tens at once): one after another, those already here left out.
    private val handed = kotlinx.coroutines.channels.Channel<String>(kotlinx.coroutines.channels.Channel.UNLIMITED)
    private val taking = scope.launch {
        var added = 0
        for (u in handed) {
            if (saved.repos.none { it.url == u || it.url.trimEnd('/') == u.trimEnd('/') }) {
                while (busy["repo"] == true) delay(300)
                // Counted only when it is new: one here under another address is refreshed, not added twice.
                val before = saved.repos.size; runCatching { repoAt(u) }; if (saved.repos.size > before) added++
            }
            if (handed.isEmpty && added > 0) { notice = tr("{1} added", counted(added, "list")); added = 0 }
        }
    }
    private suspend fun repoAt(input: String, sky: Boolean = false): Repo? {
        val places = listAddresses(input, sky)
        if (places.isEmpty() || busy["repo"] == true) return null
        busy["repo"] = true
        try {
            var repo: Repo? = null; var unreached = false; var full = false; var waits = 0
            // The one shown as an example is found without its short link where that can't be asked.
            val sure = ownCodes[input.trim().lowercase()]
            for (p in places) {
                var go = 0
                // Short links are sometimes slow to answer: once more before giving up.
                while (go++ < 4) {
                    val why = try { repo = fetchRepo(p); null } catch (e: CancellationException) { throw e } catch (t: Throwable) { t }
                    if (why == null) break
                    if (why is Elsewhere) { busy.remove("repo"); rehome(why); return null }
                    // Turned away after many lookups from one home, which is not the same as no such code.
                    full = why.message == "HTTP 429"
                    val line = !full && why !is IllegalArgumentException && why.message?.startsWith("HTTP ") != true
                    unreached = line
                    if ((full || line) && sure != null) break
                    if (full && waits < 3) { val s = listOf(8, 15, 25)[waits++]; notice = tr("{1} is busy. Trying again in {2} seconds", host(p), s); delay(s * 1000L); go--; continue }
                    if (!line) break
                }
                if (repo != null || full) break
            }
            if (repo == null && sure != null) repo = try { fetchRepo(sure) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
            val r = repo
            if (r == null) notice = if (full) tr("{1} is busy. Try again in a minute", host(places[0])) else if (unreached) tr("{1} didn't answer. Try again in a moment", host(places[0])) else if (places[0].startsWith("https://cutt.ly/") || places[0].startsWith("https://py.md/")) tr("No list by the code “{1}”", input.trim()) else tr("That link is not a list of extensions")
            else {
                val had = saved.repos.any { it.url == r.url }
                change { s -> s.copy(repos = if (had) s.repos.map { if (it.url == r.url) r else it } else s.repos + r) }
                notice = if (had) tr("{1} is already here. Refreshed", r.name) else tr("{1} added, {2}", r.name, counted(r.plugins.size, "extension"))
            }
            return r
        } finally { busy.remove("repo") }
    }

    /** Extensions of [repo] that are installed; ones from before lists were kept apart count for the first that has them. */
    fun installedOf(repo: Repo) = saved.installed.filter { i -> i.repo == repo.url || (i.repo == null && saved.repos.firstOrNull { r -> r.plugins.any { it.internalName == i.info.internalName } }?.url == repo.url) }
    fun installed(repo: Repo, info: PluginInfo) = installedOf(repo).firstOrNull { it.info.internalName == info.internalName }
    fun newer(i: Installed, repo: Repo): PluginInfo? = repo.plugins.firstOrNull { it.internalName == i.info.internalName && it.version > i.info.version && it.status != 0 }
    val updates get() = saved.repos.sumOf { r -> installedOf(r).count { newer(it, r) != null } }

    fun removeRepo(repo: Repo, itsExtensions: Boolean) = scope.launch {
        if (itsExtensions) for (i in installedOf(repo)) remove(i)
        change { s -> s.copy(repos = s.repos.filter { it.url != repo.url }) }
        showHome()
    }

    // What extensions show by themselves
    private val wordsOfSupport = Regex("buy ?me ?a ?coffee|ko-?fi|patreon|paypal|donat|sponsor|support (us|me|the|this|my)|赞助|贊助|支持|打赏", RegexOption.IGNORE_CASE)
    /** A word about support: when and how often is its extension's own choice. Other notes wait in the extension's menu. */
    // CineXDR+: extensions' donation notes are never put in front of the user.
    val noteDue: String? get() = null
    /** CS Asian's card, drawn here. */
    var card by mutableStateOf(false)
    fun showNote(path: String) {
        val own = platform.own
        if (own == null) return platform.showNotes(path)
        val words = platform.notes[path].orEmpty(); own.seen += path
        // Every one of its extensions brings the same word.
        if (ofCsAsian(words)) { own.seen += platform.notes.filter { ofCsAsian(it.value) }.keys; card = true } else platform.showNotes(path)
    }
    /** Where the maker of [repo] takes tips, as its extensions say. */
    @Suppress("UNUSED_PARAMETER") fun tipOf(repo: Repo): String? = null
    /** The maker's own card, with whatever it tells; false where there is none to ask for. */
    suspend fun showSupport(repo: Repo): Boolean {
        if (platform.own != null && tipOf(repo)?.let(::ofCsAsian) == true) { card = true; return true }
        val mine = installedOf(repo).filter { !it.tip.isNullOrEmpty() }
        mine.firstOrNull { it.path in platform.notes }?.let { platform.showNotes(it.path); return true }
        val i = mine.firstOrNull { it.path in loaded } ?: mine.firstOrNull() ?: return false
        if (i.path !in loaded) try { call("loadPlugin") { put("path", i.path); put("url", i.info.url) }; loaded.add(i.path) } catch (e: CancellationException) { throw e } catch (_: Throwable) { return false }
        return platform.showSupport(i.path)
    }
    /** Extensions from before tips were looked for. */
    suspend fun findTips() {
        for (i in saved.installed.filter { it.tip == null }) { val t = platform.tip(i.path); change { s -> s.copy(installed = s.installed.map { if (it.key == i.key && it.path == i.path) it.copy(tip = t) else it }) } }
    }
    /** An extension's own settings; it starts anew once they close, so that they apply. What the person changed there syncs. */
    fun openSettings(i: Installed) = scope.launch {
        val before = if (sync.on) platform.extensionPrefs() else null
        try {
            if (i.path !in loaded) { call("loadPlugin") { put("path", i.path); put("url", i.info.url) }; loaded.add(i.path) }
            platform.onSettingsClosed = { path -> if (path == i.path) {
                platform.onSettingsClosed = null
                if (before != null) scope.launch { platform.extensionPrefs()?.let { after -> sync.settings(settingsChanged(i.info.internalName, before, after)) } }
                scope.launch { runCatching { takeSources(i, call("reloadPlugin") { put("path", i.path); put("url", i.info.url) }) }; known.keys.removeAll { k -> i.sources.any { k.startsWith(it.id + "|") } }; if (i.sources.any { it.id == current?.id }) showHome() }
            } }
            call("openSettings") { put("path", i.path) }
        } catch (e: CancellationException) { throw e } catch (t: Throwable) {
            platform.onSettingsClosed = null
            // Elsewhere only Android's classic screens are drawn: those made with Compose (StreamPlay's) can't open.
            // Android shows them all; a computer those made with Compose too (what fails there shows nothing). Elsewhere, where they do open.
            notice = if (platform.androidHost || platform.hasWindow) tr("{1} showed no settings", i.info.name) else tr("{1}'s settings don't open on this device yet. They open in CineXDR+ on Android, Mac and Windows.", i.info.name)
        }
    }

    private suspend fun unload(i: Installed) {
        if (loaded.remove(i.path)) runCatching { if (isManga(i)) mangaCall("unload") { put("path", i.path) } else call("unloadPlugin") { put("path", i.path) } }
    }

    private suspend fun remove(i: Installed, quiet: Boolean = false) {
        unload(i)
        if (!usedElsewhere(i.path)) platform.delete(i.path)
        change(quiet) { s -> s.copy(installed = s.installed.filter { it.key != i.key }) }
    }

    fun forgetExtension(i: Installed) = scope.launch { remove(i); showHome() }

    private suspend fun fetchPlugin(info: PluginInfo, repo: Repo, key: String): Installed {
        // Lists may share names: each list's file is its own.
        // Aniyomi's come only as .apk, which the host makes JVM classes of there.
        val jar = repo.manga && !info.anime && platform.readsJars
        val file = (info.internalName + "-" + repo.url.hashCode().toUInt().toString(16) + "-" + info.version).filter { it.isLetterOrDigit() || it in "_-" } + if (jar) ".jar" else if (repo.manga) ".apk" else if (repo.sky) ".sky" else if (repo.novel) ".js" else ".cs3"
        if (repo.novel) {
            val path = platform.download(info.url, file)
            novels.forget(path)
            // Run once before it is kept: a file that isn't a plugin goes now, not at its first page.
            val works = try { novels.about(path, info.internalName)["id"] != null } catch (e: CancellationException) { throw e } catch (_: Throwable) { false }
            if (!works) { platform.delete(path); throw EngineError(tr("{1} could not be installed", info.name)) }
            return Installed(info, path, listOf(NovelParts.source(info, key)), repo.url, key, false, "")
        }
        if (repo.sky) {
            val path = platform.download(info.url, file)
            sky.forget(path)
            val manifest = try { sky.manifestOf(path) } catch (e: CancellationException) { throw e } catch (t: Throwable) { platform.delete(path); throw t }
            // The plugin's own say on what it is; the list's where it says nothing.
            val named = manifest["packageName"]?.jsonPrimitive?.contentOrNull
            if (named != null && named != info.internalName) { platform.delete(path); throw EngineError(tr("{1} isn't what its list says it is", info.name)) }
            return Installed(info, path, listOf(SkyParts.source(info, key, manifest)), repo.url, key, false, "")
        }
        val path = platform.download(if (jar) info.jar ?: throw EngineError(tr("{1} isn't made for this device", info.name)) else info.url, file)
        if (repo.manga) {
            val o = mangaCall("load") { put("path", path) }.jsonObject.also { loaded.add(path) }
            val configurable = (o["sources"] as? JsonArray).orEmpty().any { ((it as? JsonObject)?.get("settings") as? JsonPrimitive)?.booleanOrNull == true }
            return Installed(info, path, MangaParts.sources(o, key, info.iconUrl, reads), repo.url, key, configurable, "")
        }
        val o = call("loadPlugin") { put("path", path); put("url", info.url) }.also { loaded.add(path) }
        return Installed(info, path, sourcesOf(o, info, key), repo.url, key, o.flag("hasSettings"), platform.tip(path))
    }

    /** The sources a CloudStream extension's loadPlugin or reloadPlugin answer names. */
    private fun sourcesOf(o: JsonObject, info: PluginInfo, key: String) = o.arr("providers").map { it.jsonObject }.mapNotNull { p ->
        Source(p.str("name") ?: return@mapNotNull null, key, p.str("lang"), (p["hasMainPage"] as? JsonPrimitive)?.booleanOrNull == true, p.strings("sections"), info.iconUrl?.replace("%size%", "128"), p.strings("types"))
    }
    /**
     * An extension's sources as it names them each time it starts, not only as it did when installed: one whose settings
     * add a source for each part turned on (PlayFy: "📺 News", "📺 Bangla") or change a source's sections has them once
     * it starts anew after its settings close, and at every start after.
     */
    private fun takeSources(i: Installed, o: JsonObject) {
        val now = sourcesOf(o, i.info, i.key)
        if (now.isEmpty()) return
        val had = saved.installed.firstOrNull { it.key == i.key && it.path == i.path } ?: return
        if (now != had.sources) change(quiet = true) { s -> s.copy(installed = s.installed.map { if (it.key == i.key && it.path == i.path) it.copy(sources = now) else it }) }
    }

    fun toggleInstall(info: PluginInfo, repo: Repo) = scope.launch {
        val id = repo.url + info.internalName
        if (busy[id] == true) return@launch
        busy[id] = true
        try {
            val had = installed(repo, info)
            if (had != null) remove(had)
            else {
                val made = fetchPlugin(info, repo, keyFor(info, repo))
                change { s -> s.copy(installed = s.installed + made) }
                takeStanding()
            }
            if (rows.isEmpty() || current?.id != saved.currentSource) showHome()
        } catch (e: CancellationException) { throw e } catch (t: Throwable) { notice = t.message ?: tr("Could not install {1}", info.name) } finally { busy.remove(id) }
    }

    // Lists may share names: a second one is told apart by its list.
    private fun keyFor(info: PluginInfo, repo: Repo) = if (saved.installed.none { it.key == info.internalName }) info.internalName else info.internalName + "~" + repo.url.hashCode().toUInt().toString(16)

    /** How far adding several has come: done, of how many; null when nothing is being added. */
    var adding by mutableStateOf<Pair<Int, Int>?>(null); private set
    /** Those of [these] that are not added yet and not marked down: what "Install all" would add. */
    fun toAdd(repo: Repo, these: List<PluginInfo>) = these.filter { it.status != 0 && installed(repo, it) == null }
    /** Adds them one after another, so one slow site doesn't hold up the rest; those that fail are left out and counted. */
    fun installAll(repo: Repo, these: List<PluginInfo>) = scope.launch {
        if (adding != null) return@launch
        val todo = toAdd(repo, these)
        if (todo.isEmpty()) return@launch
        var failed = 0
        adding = 0 to todo.size
        try {
            todo.forEachIndexed { n, info ->
                val id = repo.url + info.internalName
                if (busy[id] != true && installed(repo, info) == null) {
                    busy[id] = true
                    try { val made = fetchPlugin(info, repo, keyFor(info, repo)); change { s -> s.copy(installed = s.installed + made) } }
                    catch (e: CancellationException) { throw e } catch (_: Throwable) { failed++ } finally { busy.remove(id) }
                }
                adding = n + 1 to todo.size
            }
            takeStanding()
            if (rows.isEmpty() || current?.id != saved.currentSource) showHome()
            notice = if (failed == 0) tr("{1} added", counted(todo.size, "extension")) else tr("{1} added, {2} could not be", counted(todo.size - failed, "extension"), failed)
        } finally { adding = null }
    }
    /** Takes out those of [these] that are added. */
    fun removeAll(repo: Repo, these: List<PluginInfo>) = scope.launch {
        val gone = these.mapNotNull { installed(repo, it) }
        for (i in gone) remove(i)
        showHome(); notice = tr("{1} removed", counted(gone.size, "extension"))
    }

    private suspend fun update(i: Installed, repo: Repo) {
        val info = newer(i, repo) ?: return
        val id = repo.url + info.internalName
        busy[id] = true
        try {
            unload(i)
            val made = fetchPlugin(info, repo, i.key).copy(prefs = i.prefs)
            change { s -> s.copy(installed = s.installed.map { if (it.key == i.key) made else it }) }
            sky.forget(i.path); novels.forget(i.path)
            if (made.path != i.path && !usedElsewhere(i.path)) platform.delete(i.path)
            known.keys.removeAll { k -> i.sources.any { k.startsWith(it.id + "|") } }
        } catch (e: CancellationException) { throw e } catch (t: Throwable) { notice = tr("{1} could not be updated", info.name) } finally { busy.remove(id) }
    }
    fun updateOne(i: Installed, repo: Repo) = scope.launch { update(i, repo) }
    fun updateAll(only: Repo? = null) = scope.launch { for (r in saved.repos.filter { only == null || it.url == only.url }) for (i in installedOf(r)) update(i, r) }

    /** The lists as they are now; a list that can't be reached keeps what it had. */
    fun refreshRepos(quiet: Boolean = false) = scope.launch {
        if (busy["refresh"] == true) return@launch
        busy["refresh"] = true
        try {
            val got = saved.repos.map { r -> async { r.url to try { fetchRepo(r.url) } catch (e: CancellationException) { throw e } catch (e: Elsewhere) { e } catch (_: Throwable) { null } } }.awaitAll()
            val fresh = got.mapNotNull { it.second as? Repo }.associateBy { it.url }
            // Taken as a list before such were told apart: moved to where it belongs.
            for ((at, e) in got) if (e is Elsewhere && rehome(e)) change { s -> s.copy(repos = s.repos.filter { it.url != at }) }
            change { s -> s.copy(repos = s.repos.map { fresh[it.url] ?: it }, checkedAt = platform.now()) }
            if (!quiet && got.none { it.second is Elsewhere }) notice = if (updates > 0) tr("{1} to update", updates) else tr("Everything is up to date")
        } finally { busy.remove("refresh") }
    }
    private var looked = false
    /** A little after every start, as sites change under their extensions; an app left running looks again in some hours. */
    suspend fun keepUpdated() {
        if (!prefs.autoUpdate || saved.repos.isEmpty() || looked && platform.now() - saved.checkedAt < 6L * 3_600_000) return
        looked = true
        refreshRepos(quiet = true).join(); bring(saved.repos)
    }
    private val lookedIn = HashMap<String, Long>()
    /** A list that is opened is as it is now, and its extensions with it where they update by themselves. */
    suspend fun look(repo: Repo) {
        val now = platform.now()
        if (now - (lookedIn[repo.url] ?: 0) < 60_000) return
        lookedIn[repo.url] = now
        val fresh = try { fetchRepo(repo.url) } catch (e: CancellationException) { throw e } catch (e: Elsewhere) { if (rehome(e)) change { s -> s.copy(repos = s.repos.filter { it.url != repo.url }) }; return } catch (_: Throwable) { lookedIn.remove(repo.url); return }
        change { s -> s.copy(repos = s.repos.map { if (it.url == repo.url) fresh else it }) }
        if (prefs.autoUpdate) bring(listOf(fresh))
    }
    private suspend fun bring(repos: List<Repo>) {
        val got = ArrayList<String>()
        for (r in repos) for (i in installedOf(r)) { val newer = newer(i, r) ?: continue; update(i, r); if (saved.installed.any { it.key == i.key && it.info.version == newer.version }) got += newer.name }
        if (got.isNotEmpty()) notice = if (got.size <= 3) tr("Updated {1}", got.joinToString(", ")) else tr("{1} extensions updated", got.size)
    }

    fun addAddon(input: String) = scope.async {
        if (input.isBlank() || busy["addon"] == true) return@async false
        busy["addon"] = true
        var took = false
        try {
            val base = addonBase(input)
            val a = withContext(Dispatchers.Default) { parseAddon(base, platform.fetch("$base/manifest.json")) }
            if (a == null) notice = tr("That address is not a Stremio add-on")
            else {
                took = true
                // One already here is changed where it is, and stays on or off.
                change { s -> s.copy(addons = if (s.addons.none { it.base == base }) s.addons + a else s.addons.map { if (it.base == base) a.copy(off = it.off) else it }) }
                notice = tr("{1} added", a.name); if (rows.isEmpty()) showHome()
            }
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { notice = tr("That add-on didn't answer") } finally { busy.remove("addon") }
        took
    }
    /** Adds a server, or puts one in its place by the same id; its password or key is kept apart. */
    suspend fun keepServer(s: MediaServer, secret: String?) {
        library.keepSecret(s, secret)
        change { x -> x.copy(servers = x.servers.filter { it.id != s.id } + s) }
    }
    fun removeServer(s: MediaServer) = scope.launch {
        library.keepSecret(s, null)
        change { x -> x.copy(servers = x.servers.filter { it.id != s.id }, currentSource = x.currentSource.takeIf { it != s.sourceId }) }
        showHome()
    }
    /** The Stremio page's rows: every catalog of every add-on that is on, each loading its own pages as it is shown. */
    class StremioRow(val key: String, val name: String, val addon: String, val pager: Pager)
    fun stremioRows(): List<StremioRow> = addonSources().flatMap { src ->
        val a = addonOf(src)
        val cs = a.catalogs.filter { !it.needs }
        cs.mapIndexed { i, c ->
            val kind = when (c.type) { "movie" -> tr("Movies"); "series" -> tr("Series"); "tv", "channel" -> tr("Live TV"); "anime" -> tr("Anime"); else -> c.type.replaceFirstChar { it.uppercase() } }
            val name = c.name.ifEmpty { a.name }.let { n -> if (cs.count { it.name == c.name } > 1 || !n.contains(kind, true)) "$n · $kind" else n }
            StremioRow("${a.base} $i ${c.type} ${c.id}", name, a.name, Pager(scope, null) { page -> addonPage(src, c, page) })
        }
    }
    /** Titles by name from every add-on that is on and can search. */
    suspend fun stremioSearch(query: String): List<Title> = coroutineScope {
        addonSources().filter { s -> addonOf(s).catalogs.any { it.search } }.map { s -> async { runCatching { addonSearch(s, query).items }.getOrDefault(emptyList()) } }.awaitAll()
            .let { lists -> (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } } }.distinctBy { it.name.lowercase() + it.year }.distinctBy { it.url }
    }
    fun turnAddon(a: Addon) { change { s -> s.copy(addons = s.addons.map { if (it.base == a.base) it.copy(off = !it.off) else it }) }; showHome() }
    fun removeAddon(a: Addon) { change { s -> s.copy(addons = s.addons.filter { it.base != a.base }) }; showHome() }

    /** A list someone's link offers: asked about before it is added. */
    var offered by mutableStateOf<Link?>(null)
}

/** How long one source may take to be checked. */
private const val CHECK_MS = 90_000L
/** How long a source marked not working is left out of the search of other sources. */
private const val RESTS = 86_400_000L

/** A title's episode pictures as kept between runs: the season unnumbered ones are, whether seasons count, when found, its Kitsu anime. */
@Serializable class KeptLooks(val unnumbered: Int, val seasons: Boolean, val at: Long, val kitsu: String? = null, val eps: List<KeptLook>)
@Serializable class KeptLook(val s: Int, val n: Int, val name: String? = null, val pic: String? = null)
