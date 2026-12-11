package com.cinexdr

import kotlinx.serialization.json.*

/**
 * Tachiyomi (Mihon) manga extensions, as the manga host (engine-manga) answers about them: their lists, sources,
 * titles and chapters, made into the app's own kinds. A chapter's [Episode.data] is the chapter as the host gave it.
 * Aniyomi's anime extensions alike: their titles are [ANIME], played, and an episode's data is the episode.
 */
internal object MangaParts {
    const val KIND = "Manga"
    const val ANIME = "Anime"
    /** What Aniyomi's packages, and so its sources' ids here, begin with. */
    const val ANIYOMI = "eu.kanade.tachiyomi.animeextension."
    const val POPULAR = "popular"
    const val LATEST = "latest"

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }

    fun repo(url: String, o: JsonObject): Repo {
        val anime = (o["anime"] as? JsonPrimitive)?.booleanOrNull == true
        return Repo(
            url, o.s("name") ?: url, o.s("icon"),
            (o["extensions"] as? JsonArray).orEmpty().mapNotNull { e ->
                val x = e as? JsonObject ?: return@mapNotNull null
                PluginInfo(
                    x.s("package") ?: return@mapNotNull null, x.s("name") ?: x.s("package")!!, x.s("apk") ?: return@mapNotNull null,
                    (x["version"] as? JsonPrimitive)?.longOrNull?.toInt() ?: 0, 1, x.s("versionName"), x.s("lang"), x.s("icon"), listOf(if (anime) ANIME else KIND),
                    (x["nsfw"] as? JsonPrimitive)?.booleanOrNull == true, if (anime) null else x.s("jar"), anime = anime,
                    sites = (x["sites"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null } },
                )
            },
            o.s("website"), manga = true, anime = anime,
        )
    }

    /** The sources of a loaded extension: those in the languages read here, else all of them; names told apart by language. */
    fun sources(o: JsonObject, key: String, icon: String?, reads: Set<String>): List<Source> {
        val all = (o["sources"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val wanted = all.filter { (it.s("lang") ?: "all").substringBefore('-').lowercase() in reads + "all" }.ifEmpty { all }
        val names = wanted.groupingBy { it.s("name") }.eachCount()
        return wanted.mapNotNull { x ->
            val name = x.s("name") ?: return@mapNotNull null
            val lang = x.s("lang")
            val anime = (x["anime"] as? JsonPrimitive)?.booleanOrNull == true
            Source(
                if ((names[name] ?: 0) > 1 && lang != null) "$name (${lang.uppercase()})" else name, key, lang, true,
                listOfNotNull(POPULAR, if ((x["latest"] as? JsonPrimitive)?.booleanOrNull == true) LATEST else null),
                icon, listOf(if (anime) ANIME else KIND), manga = x.s("id"), headers = (x["headers"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap(),
                anime = anime,
            )
        }
    }

    fun title(o: JsonObject, source: Source): Title? =
        Title(o.s("title") ?: return null, o.s("url") ?: return null, source.id, o.s("cover"), source.headers, if (source.anime) ANIME else KIND)

    fun page(o: JsonObject, source: Source) = Page((o["items"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { m -> title(m, source) } }.distinctBy { it.url }, (o["more"] as? JsonPrimitive)?.booleanOrNull == true)

    fun details(t: Title, o: JsonObject, source: Source): Details {
        val m = o["manga"] as? JsonObject ?: JsonObject(emptyMap())
        val chapters = (o["chapters"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val people = listOfNotNull(m.s("author")?.let { Person(it, null, tr("Story")) }, m.s("artist")?.takeIf { it != m.s("author") }?.let { Person(it, null, tr("Art")) })
        return Details(
            t.copy(name = m.s("title") ?: t.name, poster = m.s("cover") ?: t.poster, type = KIND),
            m.s("description")?.replace(Regex("\\s*\\n\\s*"), "  "), null,
            (m["genres"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
            null, null,
            // The source lists the newest first.
            chapters.reversed().map { c ->
                val n = (c["number"] as? JsonPrimitive)?.doubleOrNull
                Episode(c.s("name") ?: n?.let { tr("Chapter {1}", number(it)) }, null, n?.takeIf { it >= 0 && it == kotlin.math.floor(it) }?.toInt(), c.toString(), null, c.s("scanlator"), null)
            },
            emptyList(), people,
            when ((m["status"] as? JsonPrimitive)?.intOrNull) { 1 -> "Ongoing"; 2, 4 -> "Completed"; else -> null },
            // Its own page on the source's site, as the extension makes it.
            ids = listOfNotNull(o.s("web")?.let { "web" to it }).toMap(),
        )
    }

    /**
     * An anime's details and its episodes (an episode's data is the episode as the host gave it, which it is asked its
     * videos with), or, for one in seasons, the seasons as titles of their own beneath it.
     */
    fun animeDetails(t: Title, o: JsonObject, source: Source): Details {
        val a = o["anime"] as? JsonObject ?: JsonObject(emptyMap())
        val episodes = (o["episodes"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val seasons = (o["seasons"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { s -> title(s, source) } }
        val people = listOfNotNull(a.s("author"), a.s("artist")).distinct().map { Person(it, null, null) }
        return Details(
            t.copy(name = a.s("title") ?: t.name, poster = a.s("cover") ?: t.poster, type = ANIME),
            a.s("description")?.replace(Regex("\\s*\\n\\s*"), "  "), a.s("background"),
            (a["genres"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
            null, null,
            // The source lists the newest first.
            episodes.reversed().map { c ->
                val n = (c["number"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it >= 0 }
                Episode(c.s("name") ?: n?.let { tr("Episode {1}", number(it)) }, null, n?.takeIf { it == kotlin.math.floor(it) }?.toInt(), c.toString(), c.s("preview"), c.s("summary"), null)
            },
            seasons, people,
            when ((a["status"] as? JsonPrimitive)?.intOrNull) { 1 -> "Ongoing"; 2, 4 -> "Completed"; else -> null },
            ids = listOfNotNull(o.s("web")?.let { "web" to it }).toMap(),
        )
    }

    /** An episode's videos, as the host found them: each with what it is asked with, its subtitles beside it. */
    fun streams(a: JsonArray): Streams {
        val all = a.mapNotNull { it as? JsonObject }
        val links = all.mapNotNull { v ->
            val url = v.s("url") ?: return@mapNotNull null
            val type = when {
                url.startsWith("magnet:") -> "MAGNET"
                url.substringBefore('?').endsWith(".torrent") -> "MAGNET"
                url.substringBefore('?').lowercase().endsWith(".m3u8") || "m3u8" in url.lowercase() -> "M3U8"
                url.substringBefore('?').lowercase().endsWith(".mpd") -> "DASH"
                else -> "VIDEO"
            }
            val headers = (v["headers"] as? JsonObject)?.mapNotNull { (k, x) -> (x as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap().orEmpty()
            val audio = (v["audio"] as? JsonArray).orEmpty().mapNotNull { a -> (a as? JsonObject)?.let { o -> AudioFile(o.s("lang") ?: "", o.s("url") ?: return@mapNotNull null) } }
            Stream(plainLabel(v.s("name") ?: "").ifEmpty { tr("Stream") }, url, (v["quality"] as? JsonPrimitive)?.intOrNull ?: 0, type, headers, false, audio = audio) to headers
        }
        val subtitles = all.zip(links.map { it.second }).flatMap { (v, headers) ->
            (v["subtitles"] as? JsonArray).orEmpty().mapNotNull { s -> (s as? JsonObject)?.let { o -> Subtitle(plainLabel(o.s("lang") ?: "").ifEmpty { tr("Subtitle") }, o.s("url") ?: return@mapNotNull null, headers) } }
        }.distinctBy { it.url }
        // The source's own choice first, as Aniyomi plays it.
        val preferred = all.mapIndexedNotNull { i, v -> i.takeIf { (v["preferred"] as? JsonPrimitive)?.booleanOrNull == true } }.toSet()
        val ordered = links.withIndex().sortedBy { if (it.index in preferred) 0 else 1 }.map { it.value.first }
        return Streams(ordered.distinctBy { it.url }, subtitles)
    }

    /**
     * A source's filters as one category the app's category page shows: a filter's key is its place ("3", or "5.12" in a
     * group), which the host sets back ("set"). Text filters are the page's own search; sorts are its sort.
     */
    fun category(filters: JsonArray): Category? {
        val out = ArrayList<CategoryFilter>(); var sorts = emptyList<Choice>()
        fun add(o: JsonObject, path: String) {
            val name = o.s("name") ?: ""
            when (o.s("type")) {
                // The first is the source's own default ("All", "Any"): the page's All, which leaves it be.
                "select" -> out += CategoryFilter(path, name, (o["values"] as? JsonArray).orEmpty().mapIndexedNotNull { i, v -> (v as? JsonPrimitive)?.contentOrNull?.takeIf { i > 0 }?.let { Choice("$i", it) } })
                "check" -> out += CategoryFilter(path, name, listOf(Choice("1", tr("On"))))
                "tri" -> out += CategoryFilter(path, name, listOf(Choice("1", tr("Include")), Choice("2", tr("Exclude"))))
                "sort" -> if (sorts.isEmpty()) sorts = (o["values"] as? JsonArray).orEmpty().mapIndexedNotNull { i, v -> (v as? JsonPrimitive)?.contentOrNull }.flatMapIndexed { i, label ->
                    listOf(Choice("$path|$i|desc", "$label ↓"), Choice("$path|$i|asc", "$label ↑"))
                }
                "group" -> (o["items"] as? JsonArray).orEmpty().forEachIndexed { i, x -> (x as? JsonObject)?.let { add(it, "$path.$i") } }
            }
        }
        filters.forEachIndexed { i, x -> (x as? JsonObject)?.let { add(it, "$i") } }
        if (out.isEmpty() && sorts.isEmpty()) return null
        return Category("filters", tr("Filters"), out, sorts)
    }

    fun number(n: Double) = if (n == kotlin.math.floor(n)) n.toLong().toString() else n.toString()
}

/** One of a manga source's own settings, as the host reads them off its screen; a group's are in [items]. */
@androidx.compose.runtime.Immutable data class MangaSetting(
    val key: String?, val type: String, val title: String?, val summary: String?, val enabled: Boolean, val value: JsonElement?,
    val entries: List<String>, val values: List<String>, val message: String?, val items: List<MangaSetting>,
) {
    companion object {
        private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
        private fun JsonObject.words(k: String) = (this[k] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        fun of(a: JsonArray): List<MangaSetting> = a.mapNotNull { x -> (x as? JsonObject)?.let { o ->
            MangaSetting(o.s("key"), o.s("type") ?: "info", o.s("title"), o.s("summary"), (o["enabled"] as? JsonPrimitive)?.booleanOrNull != false, o["value"],
                o.words("entries"), o.words("values"), o.s("message"), (o["items"] as? JsonArray)?.let { of(it) }.orEmpty())
        } }
    }
}

/** One page of a chapter, as the source gives it: its picture is asked for separately (MangaHost "image"). */
data class MangaPage(val index: Int, val url: String, val image: String?)
