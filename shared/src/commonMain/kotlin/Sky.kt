package com.cinexdr

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.*

/** SkyStream's plugins: lists of .sky files (a zip of plugin.js and plugin.json), run by [ScriptRunner.sky]. */
object SkyParts {
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString || it.contentOrNull != null }?.contentOrNull?.trim()?.ifEmpty { null }
    private fun JsonObject.n(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
    private fun JsonObject.words(vararg keys: String): List<String> {
        for (k in keys) when (val v = this[k]) {
            is JsonArray -> return v.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null } }
            is JsonPrimitive -> v.contentOrNull?.trim()?.ifEmpty { null }?.let { return listOf(it) }
            else -> {}
        }
        return emptyList()
    }
    private fun JsonObject.texts(k: String) = (this[k] as? JsonObject)?.mapNotNull { (n, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { n to it } }?.toMap().orEmpty()
    private fun JsonElement?.objects() = (this as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

    /** A list of SkyStream's: its entries name a packageName, CloudStream's an internalName. */
    fun isList(entries: List<JsonObject>) = entries.isNotEmpty() && entries.all { it["packageName"] != null && it["internalName"] == null }

    /** Its kinds, as CloudStream names them, which is how sources are sorted here. */
    fun kinds(categories: List<String>) = categories.map { c ->
        when (c.lowercase().replace(Regex("[^a-z]"), "")) {
            "movie", "movies", "film", "films" -> "Movie"
            "tv", "series", "tvseries", "tvshow", "tvshows", "show", "shows" -> "TvSeries"
            "anime" -> "Anime"
            "animemovie" -> "AnimeMovie"
            "cartoon", "cartoons" -> "Cartoon"
            "documentary", "documentaries" -> "Documentary"
            "asiandrama", "kdrama", "drama" -> "AsianDrama"
            "livetv", "iptv", "livestream", "live" -> "Live"
            "torrent", "torrents" -> "Torrent"
            else -> "Others"
        }
    }.distinct()

    fun plugin(o: JsonObject): PluginInfo? {
        val id = o.s("packageName") ?: return null
        return PluginInfo(id, o.s("name") ?: id, o.s("url") ?: return null, o.n("version")?.toInt() ?: 1, o.n("status")?.toInt() ?: 1,
            o.s("description"), o.words("languages", "language", "lang").firstOrNull(), o.s("iconUrl"), kinds(o.words("categories", "types", "tvTypes")).ifEmpty { listOf("Movie") })
    }

    /** What a source of this plugin is called and shows. */
    fun source(info: PluginInfo, key: String, manifest: JsonObject) = Source(
        info.name, key, manifest.words("languages", "language", "lang").firstOrNull() ?: info.language, true, emptyList(), info.iconUrl,
        kinds(manifest.words("categories", "types", "tvTypes")).ifEmpty { info.tvTypes.orEmpty() }, sky = true,
    )

    /** SkyStream's types, as titles here are typed. */
    private fun kind(type: String?) = when (type?.lowercase()?.replace(Regex("[^a-z]"), "")) {
        null, "" -> null
        "movie", "movies" -> "Movie"
        "series", "tv", "tvseries" -> "TvSeries"
        "anime" -> "Anime"
        "animemovie" -> "AnimeMovie"
        "livestream", "live", "livetv" -> "Live"
        "cartoon" -> "Cartoon"
        "documentary" -> "Documentary"
        "asiandrama", "drama" -> "AsianDrama"
        else -> "Others"
    }
    private fun dub(x: String?) = when (x?.lowercase()?.trim()) { "dub", "dubbed" -> "Dubbed"; "sub", "subbed" -> "Subbed"; else -> null }

    fun title(o: JsonObject, source: Source): Title? {
        val url = o.s("url") ?: return null
        return Title(plainLabel(o.s("title") ?: o.s("name") ?: return null), url, source.id, o.s("posterUrl"), o.texts("headers").ifEmpty { null }, kind(o.s("type") ?: o.s("contentType")),
            o.n("year")?.toInt()?.takeIf { it > 0 }, o.n("score")?.takeIf { it > 0 }, o.s("quality"), dub(o.s("dubStatus"))?.let { listOf(it) })
    }

    /** getHome: its rows, as it ordered them. */
    fun rows(value: JsonElement?, source: Source): List<Row> = (value as? JsonObject).orEmpty().mapNotNull { (name, items) ->
        val got = items.objects().mapNotNull { title(it, source) }.distinctBy { it.url }
        if (got.isEmpty()) null else Row(plainLabel(name), got, null, false)
    }

    fun titles(value: JsonElement?, source: Source) = value.objects().mapNotNull { title(it, source) }.distinctBy { it.url }

    private fun status(x: String?): String? {
        val s = x?.lowercase() ?: return null
        return when {
            listOf("complet", "ended", "finish", "cancel").any { it in s } -> "Completed"
            listOf("ongoing", "airing", "releasing", "returning", "continuing").any { it in s } -> "Ongoing"
            else -> null
        }
    }

    /** load. A film is one episode in SkyStream ("Full Movie"); here it is played as itself. */
    fun details(value: JsonElement?, t: Title, source: Source): Details {
        val o = value as? JsonObject ?: throw EngineError(tr("The source gave nothing for this title"))
        val type = kind(o.s("type") ?: o.s("contentType")) ?: t.type
        val episodes = o["episodes"].objects().mapNotNull { e ->
            Episode(e.s("name")?.let(::plainLabel), e.n("season")?.toInt()?.takeIf { it > 0 }, e.n("episode")?.toInt()?.takeIf { it > 0 }, e.s("url") ?: return@mapNotNull null,
                e.s("posterUrl"), e.s("description")?.let(::plainLabel), dub(e.s("dubStatus")))
        }
        val film = type == "Movie" || type == "AnimeMovie" || type == null && episodes.size <= 1
        val movie = if (film && episodes.size <= 1) episodes.firstOrNull()?.data ?: o.s("url") ?: t.url else null
        val ids = LinkedHashMap<String, String>()
        o.texts("syncData").forEach { (k, v) -> ids[k.lowercase().removeSuffix("id").removeSuffix("_")] = v }
        o.s("imdbId")?.let { ids["imdb"] = it }; o.n("tmdbId")?.toLong()?.let { ids["tmdb"] = it.toString() }
        return Details(
            t.copy(name = o.s("title")?.let(::plainLabel) ?: t.name, poster = o.s("posterUrl") ?: t.poster, posterHeaders = o.texts("headers").ifEmpty { null } ?: t.posterHeaders,
                year = o.n("year")?.toInt()?.takeIf { it > 0 } ?: t.year, score = o.n("score")?.takeIf { it > 0 } ?: t.score, type = type),
            o.s("description")?.let(::plainLabel), o.s("backgroundPosterUrl") ?: o.s("bannerUrl"), o.words("tags").map(::plainLabel), o.n("duration")?.toInt()?.takeIf { it > 0 },
            movie, if (movie != null) emptyList() else episodes,
            o["recommendations"].objects().mapNotNull { title(it, source) }.distinctBy { it.url },
            (o["cast"] ?: o["actors"]).objects().mapNotNull { a -> Person(a.s("name")?.let(::plainLabel) ?: return@mapNotNull null, a.s("image")?.takeIf { it.startsWith("http") }, a.s("role") ?: a.s("roleString")) }.distinctBy { it.name }.take(30),
            status(o.s("status") ?: o.s("showStatus")), o["nextAiring"] is JsonObject, ids,
            trailers = o["trailers"].objects().mapNotNull { it.s("url") ?: it.s("extractorUrl") }.filter { it.startsWith("http") }.distinct(),
        )
    }

    /** Streams a plugin put in its answer to load, to be played without asking it again; by what they play. */
    fun ready(value: JsonElement?): Map<String, JsonArray> {
        val o = value as? JsonObject ?: return emptyMap()
        val out = HashMap<String, JsonArray>()
        (o["streams"] as? JsonArray)?.takeIf { it.isNotEmpty() }?.let { s -> o.s("url")?.let { out[it] = s } }
        o["episodes"].objects().forEach { e -> (e["streams"] as? JsonArray)?.takeIf { it.isNotEmpty() }?.let { s -> e.s("url")?.let { out[it] = s } } }
        return out
    }

    @OptIn(ExperimentalEncodingApi::class)
    private fun decoded(b64: String) = runCatching { Base64.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL).decode(b64.filter { !it.isWhitespace() }.replace('-', '+').replace('_', '/')) }.getOrNull()

    /** Its height, where it says one: "1080p", 720, "4K"; 0 where it doesn't. */
    fun height(q: JsonElement?): Int {
        val p = q as? JsonPrimitive ?: return 0
        p.contentOrNull?.toDoubleOrNull()?.let { n -> val h = n.toInt(); return if (h == 400 || h !in 144..4320) 0 else h }
        val t = p.contentOrNull?.trim()?.lowercase() ?: return 0
        if (t == "4k" || t == "uhd") return 2160
        if (t == "2k") return 1440
        return Regex("^(\\d{3,4})\\s*p?$").find(t)?.groupValues?.get(1)?.toInt()?.takeIf { it in 144..4320 } ?: qualityIn(t)
    }

    /**
     * loadStreams. SkyStream's own addresses are read here: MAGIC_PROXY_v1 (a base64 address, played with its
     * headers), MAGIC_PROXY_v2 (base64 JSON with url and headers), magic_m3u8: (a playlist itself, kept as a file
     * by [keep]). Protected (DRM) ones are left out; torrents only where they play here.
     */
    suspend fun streams(value: JsonElement?, plugin: String, torrents: Boolean, keep: suspend (String) -> String?): Streams {
        val links = ArrayList<Stream>(); val subs = ArrayList<Subtitle>()
        suspend fun address(url: String, headers: Map<String, String>): Pair<String, Map<String, String>>? = when {
            url.startsWith("MAGIC_PROXY_v1") || url.startsWith("MAGIC_PROXY:") -> decoded(url.removePrefix("MAGIC_PROXY_v1").removePrefix("MAGIC_PROXY:"))?.decodeToString()?.let { it to headers }
            url.startsWith("MAGIC_PROXY_v2") -> decoded(url.removePrefix("MAGIC_PROXY_v2"))?.decodeToString()?.let { t ->
                val c = runCatching { Json.parseToJsonElement(t).jsonObject }.getOrNull() ?: return@let null
                (c.s("url") ?: return@let null) to (c.texts("headers").ifEmpty { headers })
            }
            url.startsWith("magic_m3u8:") -> decoded(url.removePrefix("magic_m3u8:"))?.decodeToString()?.let { keep(it) }?.let { it to headers }
            else -> url to headers
        }
        for (s in value.objects().take(200)) {
            if (s.s("drmKid") != null || s.s("drmKey") != null || s.s("licenseUrl") != null) continue
            val given = s.texts("headers")
            val (url, headers) = address(s.s("url") ?: continue, given) ?: continue
            val name = plainLabel(s.s("source") ?: s.s("name") ?: plugin).let { if (it == "Auto") plugin else it }
            val path = url.substringBefore('?').substringBefore('#').lowercase()
            val type = when {
                url.startsWith("magnet:") || path.endsWith(".torrent") -> TORRENT
                path.endsWith(".m3u8") || "/m3u8" in path || ".m3u8" in url.lowercase() && !path.endsWith(".mp4") || url.startsWith("/") && path.endsWith(".m3u8") -> "M3U8"
                path.endsWith(".mpd") -> "DASH"
                else -> "VIDEO"
            }
            if (type == TORRENT && !torrents) continue
            if (!url.startsWith("http") && !url.startsWith("magnet:") && !url.startsWith("/") && !url.startsWith("file:")) continue
            links += Stream(name, url, height(s["quality"]).takeIf { it > 0 } ?: qualityIn(name), type, headers, false)
            s["subtitles"].objects().forEach { x ->
                val u = x.s("url") ?: return@forEach
                val (su, sh) = address(u, given) ?: return@forEach
                subs += Subtitle(plainLabel(x.s("label") ?: x.s("lang")?.let(::languageNamed) ?: tr("Subtitle")), su, sh)
            }
        }
        return Streams(links.distinctBy { it.url }, subs.distinctBy { it.url })
    }
}


/**
 * Runs installed SkyStream plugins: each call in an engine of its own ([Platform.sky]), with nuvio.js and sky.js
 * beneath it. What a plugin keeps of its own is handed back to [keep] by its key.
 */
class SkyPlugins(private val platform: Platform, internal val keep: (key: String, prefs: Map<String, String>) -> Unit) {
    private val lax = Json { ignoreUnknownKeys = true; isLenient = true }
    private var nuvioJs: String? = null; private var skyJs: String? = null
    private val files = HashMap<String, Pair<String, JsonObject>>()
    private val room = kotlinx.coroutines.sync.Semaphore(if (platform.lowMemory) 2 else 4)
    private val lock = kotlinx.coroutines.sync.Mutex()

    /** Its code and its plugin.json, from a .sky file's bytes; null where it isn't one. */
    fun open(entries: List<Pair<String, ByteArray>>): Pair<String, JsonObject>? {
        fun named(n: String) = entries.filter { (p, _) -> p.substringAfterLast('/') == n && ".." !in p }.minByOrNull { it.first.length }?.second
        val js = named("plugin.js")?.decodeToString()?.takeIf { it.isNotBlank() } ?: return null
        val manifest = named("plugin.json")?.let { runCatching { lax.parseToJsonElement(it.decodeToString()).jsonObject }.getOrNull() } ?: return null
        return js to manifest
    }

    suspend fun manifestOf(path: String) = filesOf(path).second

    private suspend fun filesOf(path: String): Pair<String, JsonObject> = lock.withLock {
        files[path] ?: (open(platform.unzip(platform.readBytes(path) ?: throw EngineError(tr("Its extension is not installed")))) ?: throw EngineError(tr("{1} isn't a SkyStream plugin", path.substringAfterLast('/'))))
            .also { files[path] = it }
    }
    fun forget(path: String) { files.remove(path) }

    /** What the plugin answered: SkyStream's {success, data}, as its data; its {success: false} as an error. */
    suspend fun call(i: Installed, fn: String, args: List<String>, timeoutMs: Long): JsonElement? {
        val (code, manifest) = filesOf(i.path)
        val nuvio = nuvioJs ?: com.cinexdr.res.Res.readBytes("files/nuvio.js").decodeToString().also { nuvioJs = it }
        val sky = skyJs ?: com.cinexdr.res.Res.readBytes("files/sky.js").decodeToString().also { skyJs = it }
        val setup = listOf(
            nuvio.replace("__NUVIO_SCRAPER_ID__", JsonPrimitive(i.info.internalName).toString()).replace("__NUVIO_SETTINGS__", "{}").replace("__NUVIO_TMDB_KEY__", "\"\""),
            sky.replace("__SKY_PREFS__", JsonObject(i.prefs.mapValues { JsonPrimitive(it.value) }).toString()).replace("__SKY_MANIFEST__", manifest.toString()),
        )
        val call = "__sky_call(${JsonPrimitive(fn)}, ${JsonArray(args.map(::JsonPrimitive))});"
        val text = room.withPermit { platform.sky(setup, code, call, timeoutMs) }
        val o = runCatching { lax.parseToJsonElement(text).jsonObject }.getOrNull() ?: throw EngineError(tr("The source failed"))
        (o["prefs"] as? JsonObject)?.takeIf { it.isNotEmpty() }?.let { set ->
            val now = LinkedHashMap(i.prefs)
            set.forEach { (k, v) -> val t = (v as? JsonPrimitive)?.contentOrNull; if (t == null) now.remove(k) else now[k] = t }
            keep(i.key, now)
        }
        (o["error"] as? JsonPrimitive)?.contentOrNull?.let { throw EngineError(it.lineSequence().first().take(200)) }
        val v = o["value"]
        if (v is JsonObject && "success" in v) {
            if ((v["success"] as? JsonPrimitive)?.booleanOrNull == true) return v["data"]
            val why = listOf("message", "error", "errorCode").firstNotNullOfOrNull { k -> (v[k] as? JsonPrimitive)?.contentOrNull?.lineSequence()?.firstOrNull()?.trim()?.take(200)?.ifEmpty { null } }
            throw EngineError(why ?: tr("The source failed"))
        }
        return v?.takeIf { it !is JsonNull }
    }

    /** A playlist given as itself, kept as a file to be played. */
    suspend fun keepPlaylist(text: String): String? = runCatching { platform.keep("sky-${text.hashCode().toUInt().toString(16)}.m3u8", text.encodeToByteArray()) }.getOrNull()
}
