package com.cinexdr.manga

import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilter
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.FetchType
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.HttpServer
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.animesource.online.ParsedAnimeHttpSource
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*

/**
 * Aniyomi's anime extensions, as its app runs them (Apache-2.0): titles and episodes as the manga host gives chapters,
 * and an episode's videos as its EpisodeLoader finds them, through the hosters of extensions-lib 16 and later or the
 * videos of 14. Answered in the same shapes as manga, with "anime" in them.
 */
internal object Anime {
    fun page(m: AnimesPage) = buildJsonObject {
        putJsonArray("items") { m.animes.forEach { add(anime(it)) } }
        put("more", m.hasNextPage)
    }

    fun anime(a: SAnime) = buildJsonObject {
        put("url", runCatching { a.url }.getOrNull()); put("title", runCatching { a.title }.getOrNull()); put("cover", a.thumbnail_url)
        runCatching { a.background_url }.getOrNull()?.let { put("background", it) }
        if (a.initialized || a.description != null) {
            put("author", a.author); put("artist", a.artist); put("description", a.description)
            put("genres", JsonArray(a.getGenres().orEmpty().map(::JsonPrimitive)))
            put("status", a.status)
        }
        if (runCatching { a.fetch_type }.getOrNull() == FetchType.Seasons) put("seasons", true)
        if (a.memo.isNotEmpty()) put("memo", a.memo)
    }

    private fun start(url: String, memo: JsonObject?, seasons: Boolean) = SAnime.create().also {
        it.url = url; it.title = ""
        if (memo != null) it.memo = memo
        if (seasons) it.fetch_type = FetchType.Seasons
    }

    /** Its details with its episodes, or, for one in seasons, the seasons as titles of their own. */
    suspend fun details(s: AnimeSource, url: String, memo: JsonObject?, seasons: Boolean): JsonElement {
        val first = start(url, memo, seasons)
        if (seasons) {
            val update = s.getAnimeSeasonUpdate(first, emptyList(), fetchDetails = true, fetchSeasons = true)
            val a = update.anime.also { it.fill(url, first); it.initialized = true }
            return buildJsonObject {
                put("anime", anime(a)); web(s, a)
                putJsonArray("seasons") { update.seasons.forEach { add(anime(it)) } }
                headers(s)
            }
        }
        val update = s.getAnimeEpisodeUpdate(first, emptyList(), fetchDetails = true, fetchEpisodes = true)
        val a = update.anime.also { it.fill(url, first); it.initialized = true }
        // The details may say only now that it is in seasons.
        if (runCatching { a.fetch_type }.getOrNull() == FetchType.Seasons && update.episodes.isEmpty()) return details(s, url, memo, true)
        return buildJsonObject {
            put("anime", anime(a)); web(s, a)
            putJsonArray("episodes") { update.episodes.forEach { add(episode(it)) } }
            headers(s)
        }
    }

    /** What the details left unset (extensions-lib 14 makes a new one without its address), as it was asked. */
    private fun SAnime.fill(url: String, from: SAnime) {
        if (runCatching { this.url }.getOrNull().isNullOrEmpty()) this.url = url
        if (runCatching { title }.getOrNull() == null) title = runCatching { from.title }.getOrNull() ?: ""
    }

    private fun JsonObjectBuilder.web(s: AnimeSource, a: SAnime) { put("web", runCatching { (s as? AnimeHttpSource)?.getAnimeUrl(a) }.getOrNull()) }
    private fun JsonObjectBuilder.headers(s: AnimeSource) {
        if (s is AnimeHttpSource) putJsonObject("headers") { runCatching { s.headers }.getOrNull()?.forEach { (k, v) -> put(k, v) } }
    }

    private fun episode(e: SEpisode) = buildJsonObject {
        put("url", e.url); put("name", runCatching { e.name }.getOrNull()); put("number", e.episode_number.toDouble())
        put("scanlator", e.scanlator); put("date", e.date_upload)
        runCatching { e.summary }.getOrNull()?.let { put("summary", it) }
        runCatching { e.preview_url }.getOrNull()?.let { put("preview", it) }
        if (runCatching { e.fillermark }.getOrNull() == true) put("filler", true)
        if (e.memo.isNotEmpty()) put("memo", e.memo)
    }

    fun episodeOf(c: JsonObject) = SEpisode.create().also {
        it.url = c.s("url"); it.name = c.s("name")
        c["number"]?.jsonPrimitive?.floatOrNull?.let { n -> it.episode_number = n }
        it.scanlator = c["scanlator"]?.jsonPrimitive?.contentOrNull
        c["date"]?.jsonPrimitive?.longOrNull?.let { d -> it.date_upload = d }
        (c["memo"] as? JsonObject)?.let { m -> it.memo = m }
    }

    /**
     * An episode's videos, each hoster's in turn: those it holds, else asked of it (the lazy ones too, as there is no
     * sheet to choose them from here), each within [ms]. What fails is left out.
     */
    suspend fun videos(s: AnimeSource, episode: SEpisode, ms: Long): JsonElement {
        val http = s as? AnimeHttpSource
        val hosters: List<Hoster> = if (http != null && hasHosters(http)) {
            http.getHosterList(episode).let { with(http) { it.sortHosters() } }
        } else {
            val list = s.getVideoList(episode)
            listOf(Hoster(hosterUrl = "", hosterName = Hoster.NO_HOSTER_LIST, videoList = if (http != null) with(http) { list.sortVideos() } else list))
        }
        val found = coroutineScope {
            hosters.map { h ->
                async {
                    withTimeoutOrNull(ms) {
                        runCatching {
                            val list = h.videoList ?: s.getVideoList(h)
                            val urls = list.map { v -> if (v.videoUrl != "null" && v.videoUrl.isNotEmpty() || http == null) v else v.copy(videoUrl = http.getVideoUrl(v)) }
                            val resolved = urls.mapNotNull { v -> if (http == null) v else runCatching { http.resolveVideo(v) }.getOrDefault(v) }
                                // Served by the extension itself (http://localhost:1, its own server's place): its server started, the address its port.
                                .mapNotNull { v -> if (!v.usesHttpServer()) v else serverOf(http)?.let { v.copyHttpServer(it) } }
                            h to (if (http != null) with(http) { resolved.sortVideos() } else resolved)
                        }.onFailure { Hooks.log("anime: ${h.hosterName}: $it") }.getOrNull()
                    }
                }
            }.awaitAll().filterNotNull()
        }
        return buildJsonArray {
            for ((h, list) in found) for (v in list) {
                if (v.videoUrl.isEmpty() || v.videoUrl == "null") continue
                addJsonObject {
                    put("url", v.videoUrl)
                    val title = v.videoTitle.ifEmpty { runCatching { @Suppress("DEPRECATION") v.quality }.getOrDefault("") }
                    put("name", if (h.hosterName == Hoster.NO_HOSTER_LIST || title.contains(h.hosterName, ignoreCase = true)) title else listOf(h.hosterName, title).filter { it.isNotBlank() }.joinToString(" · "))
                    v.resolution?.let { put("quality", it) } ?: qualityIn(title)?.let { put("quality", it) }
                    if (v.preferred) put("preferred", true)
                    putJsonObject("headers") { (v.headers ?: http?.headers)?.forEach { (k, value) -> put(k, value) } }
                    putJsonArray("subtitles") { v.subtitleTracks.forEach { t -> addJsonObject { put("url", t.url); put("lang", t.lang) } } }
                    putJsonArray("audio") { v.audioTracks.forEach { t -> addJsonObject { put("url", t.url); put("lang", t.lang) } } }
                }
            }
        }
    }

    /** Each source's own server (Aniyomi's HttpServer), started the first time a video of it is served there; kept while the host runs. */
    private val servers = java.util.concurrent.ConcurrentHashMap<Long, HttpServer>()

    /** Its port, or null where the source has no server or it wouldn't start (the video is then left out). */
    private fun serverOf(s: AnimeHttpSource?): Int? {
        s ?: return null
        val server = synchronized(servers) {
            servers[s.id]?.takeIf { it.isRunning() } ?: runCatching { s.createHttpServer() }.getOrNull()?.also { it.start(); servers[s.id] = it }
        } ?: return null
        return server.listeningPort.takeIf { server.isRunning() && it > 0 }
    }

    /** "1080p", "720", "FHD" in a video's name, as its height. */
    fun qualityIn(name: String): Int? =
        Regex("(\\d{3,4})[pP]").find(name)?.groupValues?.get(1)?.toIntOrNull()
            ?: when { Regex("\\b(4K|2160)\\b", RegexOption.IGNORE_CASE).containsMatchIn(name) -> 2160; Regex("\\bFHD\\b").containsMatchIn(name) -> 1080; else -> null }

    /** As Aniyomi's EpisodeLoader: whether the source's own classes speak of hosters (extensions-lib 16 and later). */
    private fun hasHosters(source: AnimeHttpSource): Boolean {
        var c: Class<*> = source.javaClass
        while (true) {
            if (c == ParsedAnimeHttpSource::class.java || c == AnimeHttpSource::class.java || c == AnimeSource::class.java) return false
            if (c.declaredMethods.any { it.name in listOf("getHosterList", "hosterListRequest", "hosterListParse") }) return true
            c = c.superclass ?: return false
        }
    }

    // ---- Filters, as the manga host's ----

    fun described(list: AnimeFilterList): JsonElement = buildJsonArray { list.forEach { add(describe(it)) } }

    private fun describe(f: AnimeFilter<*>): JsonObject = buildJsonObject {
        put("name", f.name)
        when (f) {
            is AnimeFilter.Header -> put("type", "header")
            is AnimeFilter.Separator -> put("type", "separator")
            is AnimeFilter.Select<*> -> { put("type", "select"); put("values", JsonArray(f.values.map { JsonPrimitive(it.toString()) })); put("state", f.state) }
            is AnimeFilter.Text -> { put("type", "text"); put("state", f.state) }
            is AnimeFilter.CheckBox -> { put("type", "check"); put("state", f.state) }
            is AnimeFilter.TriState -> { put("type", "tri"); put("state", f.state) }
            is AnimeFilter.Sort -> {
                put("type", "sort"); put("values", JsonArray(f.values.map(::JsonPrimitive)))
                f.state?.let { put("index", it.index); put("ascending", it.ascending) }
            }
            is AnimeFilter.Group<*> -> { put("type", "group"); put("items", JsonArray(f.state.filterIsInstance<AnimeFilter<*>>().map(::describe))) }
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun set(list: AnimeFilterList, states: JsonArray?, paths: JsonObject?) {
        states?.let { list.zip(it).forEach { (f, j) -> setOne(f, j) } }
        paths ?: return
        for ((path, v) in paths) {
            val value = v.jsonPrimitive.contentOrNull ?: continue
            val at = path.split('.').mapNotNull { it.toIntOrNull() }
            var f: AnimeFilter<*> = list.getOrNull(at.firstOrNull() ?: continue) ?: continue
            for (i in at.drop(1)) f = (f as? AnimeFilter.Group<*>)?.state?.getOrNull(i) as? AnimeFilter<*> ?: break
            when (f) {
                is AnimeFilter.Select<*> -> value.toIntOrNull()?.let { (f as AnimeFilter<Int>).state = it }
                is AnimeFilter.CheckBox -> f.state = value == "1"
                is AnimeFilter.TriState -> value.toIntOrNull()?.let { f.state = it }
                is AnimeFilter.Text -> f.state = value
                is AnimeFilter.Sort -> f.state = value.split('|').let { s2 -> s2[0].toIntOrNull()?.let { AnimeFilter.Sort.Selection(it, s2.getOrNull(1) != "desc") } }
                else -> {}
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun setOne(f: AnimeFilter<*>, j: JsonElement) {
        val o = j as? JsonObject ?: return
        fun int(k: String) = o[k]?.jsonPrimitive?.intOrNull
        when (f) {
            is AnimeFilter.Select<*> -> int("state")?.let { (f as AnimeFilter<Int>).state = it }
            is AnimeFilter.Text -> o["state"]?.jsonPrimitive?.contentOrNull?.let { f.state = it }
            is AnimeFilter.CheckBox -> o["state"]?.jsonPrimitive?.booleanOrNull?.let { f.state = it }
            is AnimeFilter.TriState -> int("state")?.let { f.state = it }
            is AnimeFilter.Sort -> f.state = int("index")?.let { AnimeFilter.Sort.Selection(it, o["ascending"]?.jsonPrimitive?.booleanOrNull ?: true) }
            is AnimeFilter.Group<*> -> (o["items"] as? JsonArray)?.let { items -> f.state.filterIsInstance<AnimeFilter<*>>().zip(items).forEach { (a, b) -> setOne(a, b) } }
            else -> {}
        }
    }

    fun catalogue(s: AnimeSource) = s as? AnimeCatalogueSource

    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull ?: ""
}
