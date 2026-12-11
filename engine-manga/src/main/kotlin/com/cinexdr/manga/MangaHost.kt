package com.cinexdr.manga

import android.app.Application
import android.content.Context
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.AnimeSourceFactory
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.SourceFactory
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.api.addSingletonFactory
import uy.kohesive.injekt.api.get
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Runs Tachiyomi (Mihon) manga extensions, as Mihon's ExtensionLoader does: the .apk's DEX loaded with the app's
 * classes beside it, its `tachiyomi.extension.class` made, and each of its sources asked as JSON. Aniyomi's anime
 * extensions too (`tachiyomi.animeextension.class`, [Anime]), asked the same, and an episode's videos besides.
 *
 * Asked as `{"method": ..., "params": {...}}`; answers `{"result": ...}` or `{"error": "..."}`.
 */
class MangaHost(private val app: Application, hooks: Map<String, Any>, private val opener: Opener) {
    /** Manga's [Source]s and anime's [AnimeSource]s, by id. */
    private val sources = ConcurrentHashMap<Long, Any>()
    private val bySource = ConcurrentHashMap<String, List<Long>>()
    private val lock = Mutex()
    /** Filters a source last gave, so a search sends back the same objects with their states set. */
    private val filters = ConcurrentHashMap<Long, FilterList>()
    private val animeFilters = ConcurrentHashMap<Long, AnimeFilterList>()

    init { Hooks.take(hooks); started(app) }

    /** For [MangaRuntime], which reaches this through another class loader: on its own thread. */
    fun ask(request: String): String = kotlinx.coroutines.runBlocking { call(request) }

    suspend fun call(request: String): String = withContext(Calls) {
        try {
            val o = Json.parseToJsonElement(request).jsonObject
            val method = o["method"]!!.jsonPrimitive.content
            val p = o["params"]?.jsonObject ?: JsonObject(emptyMap())
            buildJsonObject { put("result", execute(method, p)) }.toString()
        } catch (t: Throwable) {
            if (System.getProperty("debugHost") != null) t.printStackTrace()
            buildJsonObject { put("error", (t.message ?: t.javaClass.simpleName).take(500)); put("kind", t.javaClass.simpleName) }.toString()
        }
    }

    private suspend fun execute(method: String, p: JsonObject): JsonElement = when (method) {
        "index" -> Index.read(Injekt.get<NetworkHelper>().client, p.s("url"))
        "load" -> load(File(p.s("path")))
        "unload" -> { unload(File(p.s("path"))); JsonNull }
        "popular" -> anime(p)?.let { a -> Anime.page(timed { a.getPopularAnime(p.i("page")) }) } ?: page(timed { catalogue(p).getPopularManga(p.i("page")) })
        "latest" -> anime(p)?.let { a -> Anime.page(timed { a.getLatestUpdates(p.i("page")) }) } ?: page(timed { catalogue(p).getLatestUpdates(p.i("page")) })
        "search" -> anime(p)?.let { a ->
            val list = a.getFilterList().also { Anime.set(it, p["filters"] as? JsonArray, p["set"] as? JsonObject) }
            Anime.page(timed { a.getSearchAnime(p.i("page"), p.s("query"), list) })
        } ?: run {
            val s = catalogue(p)
            // Fresh each time, set as asked: by their place ("3", "5.12" in a group), or as [described] gave them.
            val list = s.getFilterList().also { set(it, p["filters"] as? JsonArray); setPaths(it, p["set"] as? JsonObject) }
            page(timed { s.getSearchManga(p.i("page"), p.s("query"), list) })
        }
        "filters" -> anime(p)?.let { a -> animeFilters.remove(a.id); Anime.described(animeFilters.getOrPut(a.id) { a.getFilterList() }) } ?: run { val s = catalogue(p); filters.remove(s.id); described(filtersOf(s)) }
        "details" -> anime(p)?.let { a -> timed { Anime.details(a, p.s("url"), p["memo"] as? JsonObject, p["seasons"]?.jsonPrimitive?.booleanOrNull == true) } } ?: details(source(p), p.s("url"), p["memo"] as? JsonObject)
        "videos" -> { val a = anime(p) ?: error("Not an anime source"); timed { Anime.videos(a, Anime.episodeOf(p["episode"] as? JsonObject ?: buildJsonObject { put("url", p.s("url")) }), HOSTER_MS) } }
        "pages" -> pages(source(p), p["chapter"] as? JsonObject ?: buildJsonObject { put("url", p.s("url")) })
        "image" -> image(source(p), p)
        // A chapter's own page on the source's site, as the extension makes it (for its comments): null where it can't.
        "web" -> JsonPrimitive(runCatching { (source(p) as? HttpSource)?.getChapterUrl(chapterOf(p["chapter"] as? JsonObject ?: buildJsonObject { put("url", p.s("url")) })) }.getOrNull())
        // A title's own page on the source's site (the site's, with no url), to open in the app's browser: one the
        // extension asks to be opened in a web view first (a check of its own, as BatCave's).
        "site" -> JsonPrimitive(runCatching {
            val url = p.s("url")
            when (val s = any(p)) {
                is HttpSource -> if (url.isEmpty()) s.baseUrl else s.getMangaUrl(SManga.create().also { it.url = url; it.title = "" })
                is AnimeHttpSource -> if (url.isEmpty()) s.baseUrl else s.getAnimeUrl(eu.kanade.tachiyomi.animesource.model.SAnime.create().also { it.url = url; it.title = "" })
                else -> null
            }
        }.getOrNull())
        // What that page left (its cookies), for the site's requests from now on: where the browser keeps others than the extensions' jar.
        "cookies" -> {
            val at = p.s("url").toHttpUrlOrNull() ?: error("No address")
            val jar = Injekt.get<NetworkHelper>().cookieJar
            val kept = (p["cookies"] as? JsonObject).orEmpty().mapNotNull { (k, v) ->
                runCatching { okhttp3.Cookie.Builder().name(k).value(v.jsonPrimitive.content).domain(at.host).path("/").build() }.getOrNull()
            }
            jar.saveFromResponse(at, kept)
            JsonPrimitive(kept.size)
        }
        "settings" -> settings(configurable(p) ?: error("No settings"))
        "setting" -> { val c = configurable(p) ?: error("No settings"); setting(c, p.s("key"), p["value"] ?: JsonNull); settings(c) }
        else -> throw IllegalArgumentException("unknown method '$method'")
    }

    // ---- Extensions ----

    private suspend fun load(file: File): JsonElement = lock.withLock {
        unload(file)
        val o = opener.open(file, MangaHost::class.java.classLoader!!)
        val meta = o.meta
        val isAnime = meta["tachiyomi.animeextension.class"] != null
        // Aniyomi's lib is its versionName's first part (14, 16, 17) where its manifest doesn't say.
        val lib = if (isAnime) (meta["aniyomix.extensionLib"]?.toDoubleOrNull()?.takeIf { it > 0 } ?: o.versionName?.substringBeforeLast('.')?.toDoubleOrNull())
            else meta["tachiyomix.extensionLib"]?.toDoubleOrNull()
        if (lib == null || (if (isAnime) lib < 12 || lib >= 18 else lib < 1.4 || lib >= 2)) error("Made for another version of the app (lib $lib)")
        val classes = (if (isAnime) meta["tachiyomi.animeextension.class"] else meta["tachiyomi.extension.class"]) ?: error("Not a Tachiyomi extension")
        val made: List<Any> = classes.split(";").map { it.trim() }.filter { it.isNotEmpty() }.flatMap { c ->
            val name = if (c.startsWith(".")) o.packageName + c else c
            when (val x = Class.forName(name, false, o.loader).getDeclaredConstructor().newInstance()) {
                is Source -> listOf(x)
                is SourceFactory -> x.createSources()
                is AnimeSource -> listOf(x)
                is AnimeSourceFactory -> x.createSources()
                else -> error("Unknown source class $name")
            }
        }
        val label = (if (isAnime) meta["aniyomix.name"] else meta["tachiyomix.name"]) ?: o.label?.removePrefix("Tachiyomi: ")?.removePrefix("Aniyomi: ") ?: o.packageName.substringAfterLast('.')
        val warning = if (isAnime) (meta["aniyomix.contentWarning"]?.toIntOrNull() ?: if (meta["tachiyomi.animeextension.nsfw"] == "1") 1 else 0)
            else meta["tachiyomix.contentWarning"]?.toIntOrNull() ?: if (meta["tachiyomi.extension.nsfw"] == "1") 1 else 0
        val info = o
        made.forEach { sources[idOf(it)] = it }
        bySource[file.absolutePath] = made.map(::idOf)
        buildJsonObject {
            put("name", label); put("package", info.packageName); put("version", info.versionName ?: ""); put("lib", lib); put("nsfw", warning != 0)
            if (isAnime) put("anime", true)
            putJsonArray("sources") {
                made.forEach { s ->
                    addJsonObject {
                        when (s) {
                            is Source -> {
                                put("id", s.id.toString()); put("name", s.name); put("lang", s.lang)
                                put("latest", (s as? CatalogueSource)?.supportsLatest ?: false)
                                put("baseUrl", (s as? HttpSource)?.baseUrl)
                                put("settings", s is ConfigurableSource)
                                runCatching { (s as? HttpSource)?.headers }.getOrNull()?.let { h -> putJsonObject("headers") { h.forEach { (k, v) -> put(k, v) } } }
                            }
                            is AnimeSource -> {
                                put("id", s.id.toString()); put("name", s.name); put("lang", s.lang); put("anime", true)
                                put("latest", s.supportsLatest)
                                put("baseUrl", (s as? AnimeHttpSource)?.baseUrl)
                                put("settings", s is ConfigurableAnimeSource)
                                runCatching { (s as? AnimeHttpSource)?.headers }.getOrNull()?.let { h -> putJsonObject("headers") { h.forEach { (k, v) -> put(k, v) } } }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun unload(file: File) {
        bySource.remove(file.absolutePath)?.forEach { sources.remove(it); filters.remove(it); animeFilters.remove(it) }
    }

    private fun idOf(s: Any) = when (s) { is Source -> s.id; is AnimeSource -> s.id; else -> error("Unknown source") }
    private fun any(p: JsonObject): Any = sources[p.s("source").toLong()] ?: throw IllegalStateException("Source not loaded")
    private fun source(p: JsonObject): Source = any(p) as? Source ?: error("Not a manga source")
    private fun anime(p: JsonObject): AnimeSource? = any(p) as? AnimeSource
    /** Its settings screen: the id its preferences are kept by, and what fills the screen. */
    private class Configurable(val id: Long, val setup: (androidx.preference.PreferenceScreen) -> Unit)
    private fun configurable(p: JsonObject): Configurable? = when (val s = any(p)) {
        is ConfigurableSource -> Configurable(s.id, s::setupPreferenceScreen)
        is ConfigurableAnimeSource -> Configurable(s.id, s::setupPreferenceScreen)
        else -> null
    }
    private fun catalogue(p: JsonObject): CatalogueSource = source(p) as? CatalogueSource ?: error("Can't be browsed")

    // ---- Calls ----

    private suspend fun <T> timed(block: suspend () -> T): T = withTimeout(CALL_MS) { block() }

    private fun page(m: MangasPage) = buildJsonObject {
        putJsonArray("items") { m.mangas.forEach { add(manga(it)) } }
        put("more", m.hasNextPage)
    }

    private fun manga(m: SManga) = buildJsonObject {
        put("url", m.url); put("title", m.title); put("cover", m.thumbnail_url)
        if (m.initialized || m.description != null) {
            put("author", m.author); put("artist", m.artist); put("description", m.description)
            put("genres", JsonArray(m.getGenres().orEmpty().map(::JsonPrimitive)))
            put("status", m.status)
        }
        if (m.memo.isNotEmpty()) put("memo", m.memo)
    }

    private suspend fun details(s: Source, url: String, memo: JsonObject?): JsonElement {
        val start = SManga.create().also { it.url = url; it.title = ""; if (memo != null) it.memo = memo }
        val update = timed { s.getMangaUpdate(start, emptyList(), fetchDetails = true, fetchChapters = true) }
        val m = update.manga.also { if (it.url.isEmpty()) it.url = url }
        return buildJsonObject {
            put("manga", manga(m.also { it.initialized = true }))
            put("web", runCatching { (s as? HttpSource)?.getMangaUrl(m) }.getOrNull())
            putJsonArray("chapters") {
                update.chapters.forEach { c ->
                    (s as? HttpSource)?.let { h -> runCatching { h.prepareNewChapter(c, m) } }
                    addJsonObject {
                        put("url", c.url); put("name", c.name); put("number", c.chapter_number.toDouble())
                        put("scanlator", c.scanlator); put("date", c.date_upload)
                        if (c.memo.isNotEmpty()) put("memo", c.memo)
                    }
                }
            }
            if (s is HttpSource) putJsonObject("headers") { s.headers.forEach { (k, v) -> put(k, v) } }
        }
    }

    /** [c] as [details] gave it: some sources need more of the chapter than its address. */
    private suspend fun pages(s: Source, c: JsonObject): JsonElement {
        val list = timed { s.getPageList(chapterOf(c)) }
        return buildJsonArray { list.forEach { pg -> addJsonObject { put("index", pg.index); put("url", pg.url); put("image", pg.imageUrl) } } }
    }

    private fun chapterOf(c: JsonObject) = SChapter.create().also {
        it.url = c.s("url"); it.name = c.s("name")
        c["number"]?.jsonPrimitive?.floatOrNull?.let { n -> it.chapter_number = n }
        it.scanlator = c["scanlator"]?.jsonPrimitive?.contentOrNull
        c["date"]?.jsonPrimitive?.longOrNull?.let { d -> it.date_upload = d }
        (c["memo"] as? JsonObject)?.let { m -> it.memo = m }
    }

    /**
     * A page's picture, kept in [dir]: through the source's own client, which may undo what the site did to it
     * (pictures cut up and shuffled). Its path.
     */
    private suspend fun image(s: Source, p: JsonObject): JsonElement {
        val http = s as? HttpSource ?: error("No pictures here")
        val page = Page(p.i("index"), p.s("url"), p["image"]?.jsonPrimitive?.contentOrNull)
        val dir = (p.s("dir").ifEmpty { null }?.let(::File) ?: File(app.cacheDir, "manga-pages").also(::trim)).apply { mkdirs() }
        val key = md5("${s.id}|${page.url}|${page.imageUrl}")
        dir.listFiles()?.firstOrNull { it.name.startsWith("$key.") && it.length() > 0 }?.let { return JsonPrimitive(it.absolutePath) }
        if (page.imageUrl.isNullOrEmpty()) page.imageUrl = timed { http.getImageUrl(page) }
        val out = File(dir, "$key.part")
        timed {
            http.getImage(page).use { r ->
                if (!r.isSuccessful) error("HTTP ${r.code}")
                r.body.byteStream().use { input -> out.outputStream().use { input.copyTo(it) } }
            }
        }
        val done = File(dir, "$key.img"); out.renameTo(done)
        return JsonPrimitive(done.absolutePath)
    }

    private var trimmed = 0L
    /** Pages kept for a while: the oldest go past 300 MB, looked at once in ten minutes. */
    private fun trim(dir: File) {
        val now = System.currentTimeMillis()
        if (now - trimmed < 600_000) return
        trimmed = now
        val files = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        var total = 0L
        for (f in files) { total += f.length(); if (total > 300L * 1024 * 1024) f.delete() }
    }

    // ---- Filters ----

    private fun filtersOf(s: CatalogueSource) = filters.getOrPut(s.id) { s.getFilterList() }

    private fun described(list: FilterList): JsonElement = buildJsonArray { list.forEach { add(describe(it)) } }

    private fun describe(f: Filter<*>): JsonObject = buildJsonObject {
        put("name", f.name)
        when (f) {
            is Filter.Header -> put("type", "header")
            is Filter.Separator -> put("type", "separator")
            is Filter.Select<*> -> { put("type", "select"); put("values", JsonArray(f.values.map { JsonPrimitive(it.toString()) })); put("state", f.state) }
            is Filter.Text -> { put("type", "text"); put("state", f.state) }
            is Filter.CheckBox -> { put("type", "check"); put("state", f.state) }
            is Filter.TriState -> { put("type", "tri"); put("state", f.state) }
            is Filter.Sort -> {
                put("type", "sort"); put("values", JsonArray(f.values.map(::JsonPrimitive)))
                f.state?.let { put("index", it.index); put("ascending", it.ascending) }
            }
            is Filter.Group<*> -> { put("type", "group"); put("items", JsonArray(f.state.filterIsInstance<Filter<*>>().map(::describe))) }
        }
    }

    /** Sets [list] as [states] says, in the order [described] gave them. */
    @Suppress("UNCHECKED_CAST")
    private fun set(list: FilterList, states: JsonArray?) {
        if (states == null) return
        list.zip(states).forEach { (f, j) -> setOne(f, j) }
    }

    /** [paths]: a filter's place to its value: a Select's choice, "1" for a CheckBox, 1 or 2 for a TriState, "i|asc" for a Sort. */
    @Suppress("UNCHECKED_CAST")
    private fun setPaths(list: FilterList, paths: JsonObject?) {
        paths ?: return
        for ((path, v) in paths) {
            val value = v.jsonPrimitive.contentOrNull ?: continue
            val at = path.split('.').mapNotNull { it.toIntOrNull() }
            var f: Filter<*> = list.getOrNull(at.firstOrNull() ?: continue) ?: continue
            for (i in at.drop(1)) f = (f as? Filter.Group<*>)?.state?.getOrNull(i) as? Filter<*> ?: break
            when (f) {
                is Filter.Select<*> -> value.toIntOrNull()?.let { (f as Filter<Int>).state = it }
                is Filter.CheckBox -> f.state = value == "1"
                is Filter.TriState -> value.toIntOrNull()?.let { f.state = it }
                is Filter.Text -> f.state = value
                is Filter.Sort -> f.state = value.split('|').let { s2 -> s2[0].toIntOrNull()?.let { Filter.Sort.Selection(it, s2.getOrNull(1) != "desc") } }
                else -> {}
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun setOne(f: Filter<*>, j: JsonElement) {
        val o = j as? JsonObject ?: return
        when (f) {
            is Filter.Select<*> -> o.int("state")?.let { (f as Filter<Int>).state = it }
            is Filter.Text -> o["state"]?.jsonPrimitive?.contentOrNull?.let { f.state = it }
            is Filter.CheckBox -> o["state"]?.jsonPrimitive?.booleanOrNull?.let { f.state = it }
            is Filter.TriState -> o.int("state")?.let { f.state = it }
            is Filter.Sort -> f.state = o.int("index")?.let { Filter.Sort.Selection(it, o["ascending"]?.jsonPrimitive?.booleanOrNull ?: true) }
            is Filter.Group<*> -> (o["items"] as? JsonArray)?.let { items -> f.state.filterIsInstance<Filter<*>>().zip(items).forEach { (a, b) -> setOne(a, b) } }
            else -> {}
        }
    }

    // ---- Settings ----

    /** The source's own settings screen, made as Mihon makes it, its preferences kept where the source reads them. */
    private fun screenOf(s: Configurable): androidx.preference.PreferenceScreen {
        val manager = androidx.preference.PreferenceManager(app)
        manager.sharedPreferencesName = "source_${s.id}"
        val screen = manager.createPreferenceScreen(app)
        s.setup(screen)
        return screen
    }

    /** As the app draws them: each preference with its kind, words, choices and value; groups by their titles. */
    private fun settings(s: Configurable): JsonElement {
        val screen = screenOf(s)
        fun text(c: CharSequence?) = c?.toString()?.trim()?.ifEmpty { null }
        fun of(p: androidx.preference.Preference): JsonObject? {
            if (!p.isVisible) return null
            return buildJsonObject {
                put("key", p.key); put("title", text(p.title)); put("summary", runCatching { text(p.summary) }.getOrNull()); put("enabled", p.isEnabled)
                when (p) {
                    is androidx.preference.PreferenceGroup -> { put("type", "group"); putJsonArray("items") { for (i in 0 until p.preferenceCount) of(p.getPreference(i))?.let { add(it) } } }
                    is androidx.preference.TwoStatePreference -> { put("type", "switch"); put("value", p.isChecked) }
                    is androidx.preference.ListPreference -> { put("type", "list"); put("value", p.value)
                        putJsonArray("entries") { p.entries.orEmpty().forEach { add(it.toString()) } }; putJsonArray("values") { p.entryValues.orEmpty().forEach { add(it.toString()) } } }
                    is androidx.preference.MultiSelectListPreference -> { put("type", "multi"); putJsonArray("value") { p.values.orEmpty().forEach { add(it) } }
                        putJsonArray("entries") { p.entries.orEmpty().forEach { add(it.toString()) } }; putJsonArray("values") { p.entryValues.orEmpty().forEach { add(it.toString()) } } }
                    is androidx.preference.EditTextPreference -> { put("type", "text"); put("value", p.text); put("message", text(p.dialogMessage)) }
                    else -> put("type", "info")
                }
            }
        }
        return buildJsonArray { for (i in 0 until screen.preferenceCount) of(screen.getPreference(i))?.let { add(it) } }
    }

    /** Set as the screen sets it: the source's own listener first, which may say no. */
    private fun setting(s: Configurable, key: String, value: JsonElement) {
        val p = screenOf(s).findPreference<androidx.preference.Preference>(key) ?: error("No such setting")
        when (p) {
            is androidx.preference.TwoStatePreference -> { val v = value.jsonPrimitive.boolean; if (p.callChangeListener(v)) p.isChecked = v }
            is androidx.preference.ListPreference -> { val v = value.jsonPrimitive.content; if (p.callChangeListener(v)) p.value = v }
            is androidx.preference.MultiSelectListPreference -> { val v = value.jsonArray.map { it.jsonPrimitive.content }.toSet(); if (p.callChangeListener(v)) p.values = v }
            is androidx.preference.EditTextPreference -> { val v = value.jsonPrimitive.content; if (p.callChangeListener(v)) p.text = v }
            else -> error("Can't be set")
        }
    }


    companion object {
        const val CALL_MS = 60_000L
        /**
         * Where extensions' code runs: threads with a large stack. Java's regular expressions recurse where Android's
         * don't, and an extension's own on a long page (AniZone's) ran out of a usual thread's stack on computers.
         */
        private val Calls = java.util.concurrent.Executors.newCachedThreadPool { r -> Thread(null, r, "extension", 64L shl 20).apply { isDaemon = true } }.asCoroutineDispatcher()
        /** For each of an episode's hosters, asked at once. */
        const val HOSTER_MS = 40_000L
        @Volatile private var ready = false

        /** What extensions take from Injekt: the app, its network and Json. */
        fun started(app: Application) = synchronized(this) {
            if (ready) return@synchronized
            Injekt.addSingleton<Application>(app)
            Injekt.addSingleton<Context>(app)
            Injekt.addSingletonFactory { NetworkHelper(app) }
            Injekt.addSingletonFactory { Json { ignoreUnknownKeys = true; explicitNulls = false } }
            ready = true
        }

        private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
        private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull ?: ""
        private fun JsonObject.i(k: String) = this[k]?.jsonPrimitive?.intOrNull ?: 1
        private fun JsonObject.int(k: String) = this[k]?.jsonPrimitive?.intOrNull
    }
}
