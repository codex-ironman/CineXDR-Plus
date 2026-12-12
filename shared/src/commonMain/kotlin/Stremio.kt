package com.cinexdr

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** The one source that stands for every add-on with streams ([Source.addon]), by its name. */
const val ADDON_STREAMS = "*"; const val STREMIO = "Stremio"

/** A Stremio add-on: a web address that answers with catalogs, titles, streams and subtitles. */
@Serializable @Immutable
data class Addon(
    val base: String, val name: String, val version: String = "", val about: String? = null, val logo: String? = null,
    val catalogs: List<AddonCatalog> = emptyList(), val resources: List<AddonResource> = emptyList(),
    /** Turned off: kept, but not asked for catalogs, streams or subtitles. */
    val off: Boolean = false,
) {
    fun gives(resource: String, type: String, id: String) = resources.any { r ->
        r.name == resource && (r.types.isEmpty() || type in r.types) && (r.prefixes.isEmpty() || r.prefixes.any(id::startsWith))
    }
}
@Serializable @Immutable data class AddonCatalog(val type: String, val id: String, val name: String, val search: Boolean = false, val skip: Boolean = false, /** Only with something asked for. */ val needs: Boolean = false)
@Serializable @Immutable data class AddonResource(val name: String, val types: List<String> = emptyList(), val prefixes: List<String> = emptyList())

private val lax = Json { ignoreUnknownKeys = true }
private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
private fun JsonObject.list(k: String) = (this[k] as? JsonArray).orEmpty()
private fun JsonObject.words(k: String) = list(k).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
private fun JsonObject.whole(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt()

/** What a person pastes: stremio:// or https://, with or without manifest.json. Settings in the path stay. */
fun addonBase(input: String): String {
    val t = input.trim().replace(Regex("^stremio://"), "https://").let { if ("://" in it) it else "https://$it" }
    return t.substringBefore('#').substringBefore("?").removeSuffix("/").removeSuffix("/manifest.json").removeSuffix("/")
}

fun parseAddon(base: String, text: String): Addon? = runCatching {
    val o = lax.parseToJsonElement(text).jsonObject
    val types = o.words("types"); val prefixes = o.words("idPrefixes")
    Addon(
        base, o.s("name") ?: return null, o.s("version") ?: "", o.s("description"), o.s("logo"),
        o.list("catalogs").map { it.jsonObject }.mapNotNull { c ->
            val extra = c.list("extra").map { it.jsonObject }
            val names = extra.mapNotNull { it.s("name") } + c.words("extraSupported")
            val must = extra.filter { (it["isRequired"] as? JsonPrimitive)?.booleanOrNull == true }.mapNotNull { it.s("name") } + c.words("extraRequired")
            AddonCatalog(c.s("type") ?: return@mapNotNull null, c.s("id") ?: return@mapNotNull null, c.s("name") ?: "", "search" in names, "skip" in names, must.isNotEmpty())
        },
        o.list("resources").mapNotNull { r ->
            when (r) {
                is JsonPrimitive -> AddonResource(r.content, types, prefixes)
                is JsonObject -> AddonResource(r.s("name") ?: return@mapNotNull null, r.words("types").ifEmpty { types }, r.words("idPrefixes").ifEmpty { prefixes })
                else -> null
            }
        },
    )
}.getOrNull()

private fun kindOf(type: String) = when (type) { "movie" -> "Movie"; "series" -> "TvSeries"; "anime" -> "Anime"; "tv", "channel" -> "Live"; else -> type.replaceFirstChar { it.uppercase() } }

fun parseMetas(text: String, source: String): List<Title> = runCatching {
    lax.parseToJsonElement(text).jsonObject.list("metas").map { it.jsonObject }.mapNotNull { m ->
        val type = m.s("type") ?: return@mapNotNull null
        Title(m.s("name") ?: return@mapNotNull null, type + "|" + (m.s("id") ?: return@mapNotNull null), source, m.s("poster"), null, kindOf(type), m.s("releaseInfo")?.take(4)?.toIntOrNull(), m.s("imdbRating")?.toDoubleOrNull())
    }
}.getOrDefault(emptyList())

fun parseMeta(text: String, t: Title): Details? = runCatching {
    val m = lax.parseToJsonElement(text).jsonObject["meta"]!!.jsonObject
    val type = t.url.substringBefore('|'); val id = t.url.substringAfter('|')
    val episodes = m.list("videos").filterIsInstance<JsonObject>().mapNotNull { v ->
        val videoId = v.s("id") ?: return@mapNotNull null
        val parts = videoId.takeIf { it.startsWith("$id:") }?.split(':')
        val image = listOf("thumbnail", "still", "image", "poster").firstNotNullOfOrNull { key ->
            (v.s(key) ?: (v[key] as? JsonObject)?.s("url"))?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
        }
        Episode(v.s("title") ?: v.s("name"), v.whole("season") ?: parts?.getOrNull(1)?.toIntOrNull(),
            v.whole("episode") ?: v.whole("number") ?: parts?.getOrNull(2)?.toIntOrNull(), "$type|$videoId",
            image, (v.s("overview") ?: v.s("description") ?: v.s("plot"))?.let(::plainLabel), null,
            v.episodeScore(), (v.s("released") ?: v.s("firstAired") ?: v.s("airDate"))?.let(::episodeDate),
            episodeMinutes(v.s("runtime") ?: v.s("durationMinutes")))
    // Season 0 is the extras: after the story.
    }.sortedWith(compareBy({ if ((it.season ?: 1) == 0) Int.MAX_VALUE else it.season ?: 1 }, { it.number ?: 0 }))
    Details(
        t.copy(name = m.s("name") ?: t.name, poster = m.s("poster") ?: t.poster, year = m.s("releaseInfo")?.take(4)?.toIntOrNull() ?: t.year, score = m.s("imdbRating")?.toDoubleOrNull() ?: t.score),
        m.s("description"), m.s("background"), m.words("genres").ifEmpty { m.words("genre") }, episodeMinutes(m.s("runtime")),
        if (episodes.isEmpty()) t.url else null, episodes, emptyList(), castOf(m),
        when (m.s("status")?.lowercase()) { "ended", "canceled", "cancelled" -> "Completed"; "continuing", "returning series" -> "Ongoing"; else -> null },
        ids = Regex("^tt\\d+").find(m.s("imdb_id") ?: id)?.let { mapOf("imdb" to it.value) }.orEmpty() + listOfNotNull(m.whole("moviedb_id")?.let { "tmdb" to it.toString() }),
        rating = m.s("contentRating") ?: m.s("ageRating"),
        logo = m.s("logo")?.takeIf { it.startsWith("http") },
        trailers = (m.list("trailerStreams").mapNotNull { (it as? JsonObject)?.s("ytId") } + m.list("trailers").mapNotNull { (it as? JsonObject)?.takeIf { t -> t.s("type") != "Clip" }?.s("source") })
            .filter { Regex("[\\w-]{11}").matches(it) }.distinct().map { "https://www.youtube.com/watch?v=$it" },
    )
}.getOrNull()

/**
 * Who plays in it: AIOMetadata's `app_extras.cast` (with pictures and roles), else the plain `cast` names (Cinemeta), else the
 * `links` marked Cast, as Stremio now has them.
 */
private fun castOf(m: JsonObject): List<Person> {
    val extras = (m["app_extras"] as? JsonObject)?.list("cast").orEmpty().mapNotNull { a ->
        (a as? JsonObject)?.let { Person(it.s("name") ?: return@mapNotNull null, it.s("photo")?.takeIf { p -> p.startsWith("http") }, it.s("character")) }
    }
    val names = extras.ifEmpty { m.words("cast").mapNotNull { it.trim().ifEmpty { null } }.map { Person(it, null, null) } }
        .ifEmpty { m.list("links").mapNotNull { (it as? JsonObject)?.takeIf { l -> l.s("category") == "Cast" }?.s("name")?.let { n -> Person(n, null, null) } } }
    return names.distinctBy { it.name }.take(20)
}

private const val SIZES = "(4320|2160|1440|1080|720|576|480|360)"
/**
 * The size a stream's name says: "1080p", "Movie.2020.1080p10bit", "1920x1080", "4K", "FHD"; the largest, as an add-on's name and
 * its file's agree. A number alone ("720") only where nothing else says, as it may be a size in MB.
 */
fun qualityIn(text: String): Int {
    val said = Regex("(?i)(?<![0-9a-z])${SIZES}[pi](?![a-z])").findAll(text) + Regex("(?i)(?<![0-9a-z])\\d{3,4}x$SIZES(?![0-9a-z])").findAll(text)
    said.maxOfOrNull { it.groupValues[1].toInt() }?.let { return it }
    return when {
        Regex("(?i)\\b8k\\b").containsMatchIn(text) -> 4320
        Regex("(?i)\\b(4k|uhd)\\b").containsMatchIn(text) -> 2160
        Regex("(?i)\\b(qhd|2k)\\b").containsMatchIn(text) -> 1440
        Regex("(?i)\\b(fhd|full ?hd)\\b").containsMatchIn(text) -> 1080
        else -> Regex("\\b$SIZES\\b").find(text)?.groupValues?.get(1)?.toInt() ?: 0
    }
}

/** Streams that can be played straight, and [torrents]: played only as they are chosen, where this device can. */
class AddonStreams(val links: List<Stream>, val torrents: List<Stream>, /** Those given with a stream, each knowing which. */ val subtitles: List<Subtitle> = emptyList())
fun parseStreams(text: String, addon: String): AddonStreams = runCatching {
    val all = lax.parseToJsonElement(text).jsonObject.list("streams").map { it.jsonObject }
    // A stream's own subtitles (Stremio's "subtitles" in a stream): made for its file, not for another's.
    val given = ArrayList<Subtitle>()
    fun keepSubtitles(s: JsonObject, of: String) {
        given += s.list("subtitles").mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            Subtitle(plainLabel(languageNamed(o.s("lang") ?: return@mapNotNull null)), o.s("url")?.takeIf { it.startsWith("http") } ?: return@mapNotNull null, of = of)
        }
    }
    fun words(s: JsonObject) = listOfNotNull(s.s("name"), s.s("title") ?: s.s("description")).joinToString(" ").replace(Regex("\\s+"), " ")
    AddonStreams(all.mapNotNull { s ->
        val url = s.s("url")?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
        val words = words(s)
        val hints = s["behaviorHints"] as? JsonObject
        // Where add-ons put what their server asks for: Stremio's proxyHeaders, else the places others read too. A Range of its own would be asked of every piece.
        fun heads(e: JsonElement?) = (e as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap()?.takeIf { it.isNotEmpty() }
        val headers = (heads((hints?.get("proxyHeaders") as? JsonObject)?.get("request")) ?: heads(hints?.get("headers")) ?: heads(s["headers"]) ?: emptyMap()).filterKeys { !it.equals("Range", true) }
        val path = url.substringBefore('?').lowercase()
        keepSubtitles(s, url)
        Stream(words.ifEmpty { addon }, url, qualityIn(words), if (path.endsWith(".m3u8")) "M3U8" else if (path.endsWith(".mpd")) "DASH" else "VIDEO", headers, false, from = addon)
    }.distinctBy { it.url }, all.mapNotNull { s ->
        val magnet = s.s("infoHash")?.takeIf { Regex("(?i)^[a-f0-9]{40}$|^[a-z2-7]{32}$").matches(it) }?.let { magnetOf(it, null, s.words("sources"), s.whole("fileIdx")) }
            ?: s.s("url")?.takeIf { it.startsWith("magnet:") } ?: return@mapNotNull null
        val words = words(s)
        keepSubtitles(s, magnet)
        Stream(words.ifEmpty { addon }, magnet, qualityIn(words), TORRENT, emptyMap(), false, (s["behaviorHints"] as? JsonObject)?.s("filename"), from = addon)
    }.distinctBy { it.url }, given.distinctBy { it.url })
}.getOrDefault(AddonStreams(emptyList(), emptyList()))

fun parseAddonSubtitles(text: String): List<Subtitle> = runCatching {
    lax.parseToJsonElement(text).jsonObject.list("subtitles").map { it.jsonObject }.mapNotNull { s -> Subtitle(plainLabel(languageNamed(s.s("lang") ?: return@mapNotNull null)), s.s("url") ?: return@mapNotNull null) }
        .groupBy { it.lang }.flatMap { it.value.take(2) }
}.getOrDefault(emptyList())

/** What a subtitle add-on has for Find online: every one, named by the add-on and by its release where it says. */
fun parseAddonFound(text: String, addon: String): List<Subtitle> = runCatching {
    lax.parseToJsonElement(text).jsonObject.list("subtitles").map { it.jsonObject }.mapNotNull { s ->
        val url = s.s("url")?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
        val lang = plainLabel(languageNamed(s.s("lang") ?: return@mapNotNull null))
        val release = (s.s("release") ?: s.s("title") ?: s.s("label") ?: s.s("name") ?: s.s("fileName"))?.let(::plainLabel)?.takeIf { !it.equals(lang, true) && !it.equals(addon, true) }
        Subtitle(lang, url, note = listOfNotNull(addon, release).joinToString("  ·  "))
    }.distinctBy { it.url }.groupBy { it.lang }.flatMap { it.value.take(15) }
}.getOrDefault(emptyList())
