package com.cinexdr

import kotlinx.serialization.json.*

private fun plexHeaders(device: String, token: String?) = mapOf(
    "Accept" to "application/json", "X-Plex-Product" to "CineXDR", "X-Plex-Version" to APP_VERSION, "X-Plex-Client-Identifier" to device,
    "X-Plex-Platform" to "CineXDR", "X-Plex-Device-Name" to "CineXDR",
) + (token?.let { mapOf("X-Plex-Token" to it) } ?: emptyMap())

/** A sign-in begun on plex.tv: the page to open, and what to ask until it is done. */
class PlexPin(val id: Long, val code: String, val page: String)

suspend fun plexPin(platform: Platform, device: String): PlexPin {
    val a = try { platform.send("https://plex.tv/api/v2/pins?strong=true", plexHeaders(device, null), "", "POST") } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { throw ServerError(tr("{1} can't be reached. Is this device on the same network?", "plex.tv")) }
    val o = runCatching { Json.parseToJsonElement(a.text).jsonObject }.getOrNull() ?: throw ServerError(tr("{1} answered with an error ({2})", "plex.tv", a.code))
    val id = o.jLong("id") ?: throw ServerError(tr("{1} answered with an error ({2})", "plex.tv", a.code)); val code = o.jStr("code")!!
    return PlexPin(id, code, "https://app.plex.tv/auth#?clientID=$device&code=$code&context%5Bdevice%5D%5Bproduct%5D=CineXDR+")
}
/** The account's key once the person signed in on the page; null while they haven't. */
suspend fun plexToken(platform: Platform, device: String, pin: PlexPin): String? =
    runCatching { Json.parseToJsonElement(platform.send("https://plex.tv/api/v2/pins/${pin.id}", plexHeaders(device, null), null, "GET").text).jsonObject.jStr("authToken") }.getOrNull()?.takeIf { it.isNotEmpty() }

/** The account's servers, each by the first of its addresses that answers here (this network's first); and each one's own key. */
suspend fun plexServers(platform: Platform, device: String, account: String, id: (String) -> String): List<Pair<MediaServer, String>> {
    val a = platform.send("https://plex.tv/api/v2/resources?includeHttps=1&includeRelay=1", plexHeaders(device, account), null, "GET")
    if (a.code == 401) throw ServerError(tr("The name or password isn't right"))
    val all = runCatching { Json.parseToJsonElement(a.text).jsonArray.mapNotNull { it as? JsonObject } }.getOrDefault(emptyList())
    return all.filter { it.jStr("provides").orEmpty().split(',').contains("server") }.mapNotNull { r ->
        val token = r.jStr("accessToken") ?: account
        val ways = r.jObjs("connections").sortedBy { c -> if ((c["local"] as? JsonPrimitive)?.booleanOrNull == true) 0 else if ((c["relay"] as? JsonPrimitive)?.booleanOrNull == true) 2 else 1 }
        val base = ways.firstNotNullOfOrNull { c -> val uri = c.jStr("uri")?.trimEnd('/') ?: return@firstNotNullOfOrNull null; runCatching { kotlinx.coroutines.withTimeout(4000) { platform.send("$uri/identity", plexHeaders(device, token), null, "GET") } }.getOrNull()?.takeIf { it.ok }?.let { uri } } ?: return@mapNotNull null
        MediaServer(id(r.jStr("clientIdentifier") ?: base), ServerKind.Plex, r.jStr("name") ?: "Plex", base, "", r.jStr("clientIdentifier")) to token
    }
}

/**
 * Pictures of a Plex server need its key. Titles keep "plexpic:<server id>/<path>", never the key itself (they are kept
 * and synced); the address with the key is made only as a picture is loaded.
 */
object PlexPictures {
    private val servers = HashMap<String, Pair<String, String>>()
    fun know(id: String, base: String, token: String) { servers[id] = base to token }
    fun of(id: String, path: String?, width: Int = 400) = path?.let { "plexpic:$id/$width$it" }
    /** The address to load, for one of [of]'s; null for anything else. */
    fun address(x: String): String? {
        if (!x.startsWith("plexpic:")) return null
        val id = x.removePrefix("plexpic:").substringBefore('/'); val rest = x.removePrefix("plexpic:$id/")
        val (base, token) = servers[id] ?: return null
        val width = rest.substringBefore('/').toIntOrNull() ?: 400; val path = "/" + rest.substringAfter('/')
        return "$base/photo/:/transcode?width=$width&height=${width * 3 / 2}&minSize=1&upscale=1&url=${encodePart(path)}&X-Plex-Token=$token"
    }
}

/** A Plex server's library: its own rows, search, titles, episodes, and each file played as it is. */
class PlexShelf(private val platform: Platform, private val s: MediaServer, private val token: String, private val device: String) : ServerShelf {
    private val base = s.address.trimEnd('/')
    init { PlexPictures.know(s.id, base, token) }
    private suspend fun ask(path: String, method: String = "GET"): JsonObject {
        if (token.isEmpty()) throw ServerError(tr("Sign in to {1} again in Settings, Media servers", s.name))
        val a = try { platform.send(base + path, plexHeaders(device, token), null, method) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { throw ServerError(tr("{1} can't be reached. Is this device on the same network?", s.name)) }
        if (a.code == 401) throw ServerError(tr("Sign in to {1} again in Settings, Media servers", s.name))
        if (!a.ok) throw ServerError(tr("{1} answered with an error ({2})", s.name, a.code))
        return (runCatching { Json.parseToJsonElement(a.text).jsonObject }.getOrNull() ?: JsonObject(emptyMap())).jObj("MediaContainer") ?: JsonObject(emptyMap())
    }
    private fun title(o: JsonObject): Title? {
        val type = o.jStr("type")
        // An episode found by a search opens its show.
        if (type == "episode") return Title(o.jStr("grandparentTitle") ?: return null, o.jStr("grandparentRatingKey") ?: return null, s.sourceId, PlexPictures.of(s.id, o.jStr("grandparentThumb")), type = "TvSeries")
        if (type != "movie" && type != "show") return null
        return Title(o.jStr("title") ?: return null, o.jStr("ratingKey") ?: return null, s.sourceId, PlexPictures.of(s.id, o.jStr("thumb")), type = if (type == "show") "TvSeries" else "Movie", year = o.jInt("year"), score = o.jNum("audienceRating") ?: o.jNum("rating"))
    }
    private val size = 40
    override suspend fun rows(): List<Row> {
        val out = ArrayList<Row>()
        runCatching { ask("/library/recentlyAdded?X-Plex-Container-Start=0&X-Plex-Container-Size=$size").jObjs("Metadata").mapNotNull(::title).distinctBy { it.url } }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { out += Row(tr("Recently added"), it, "latest", false) }
        for (d in ask("/library/sections").jObjs("Directory").filter { it.jStr("type") == "movie" || it.jStr("type") == "show" }) {
            val key = d.jStr("key") ?: continue
            val p = runCatching { page("section:$key", 1) }.getOrNull() ?: continue
            if (p.items.isNotEmpty()) out += Row(d.jStr("title") ?: tr("Titles"), p.items, "section:$key", p.more)
        }
        return out
    }
    override suspend fun page(section: String, page: Int): Page {
        if (section == "latest") return Page(emptyList(), false)
        val start = (page - 1) * size
        val c = ask("/library/sections/${encodePart(section.removePrefix("section:"))}/all?sort=addedAt:desc&X-Plex-Container-Start=$start&X-Plex-Container-Size=$size")
        return Page(c.jObjs("Metadata").mapNotNull(::title), start + size < (c.jInt("totalSize") ?: 0))
    }
    override suspend fun search(query: String): List<Title> =
        ask("/hubs/search?query=${encodePart(query.trim())}&limit=30").jObjs("Hub").flatMap { it.jObjs("Metadata") }.mapNotNull(::title).distinctBy { it.url }

    override suspend fun details(t: Title): Details {
        val o = ask("/library/metadata/${encodePart(t.url)}").jObjs("Metadata").firstOrNull() ?: throw ServerError(tr("{1} doesn't have this any more", s.name))
        val show = o.jStr("type") == "show"
        val episodes = if (!show) emptyList() else ask("/library/metadata/${encodePart(t.url)}/allLeaves").jObjs("Metadata").mapNotNull { e ->
            Episode(e.jStr("title"), e.jInt("parentIndex"), e.jInt("index"), e.jStr("ratingKey") ?: return@mapNotNull null, PlexPictures.of(s.id, e.jStr("thumb")), e.jStr("summary"), null)
        }
        val ids = o.jObjs("Guid").mapNotNull { g -> g.jStr("id")?.split("://")?.takeIf { it.size == 2 } }.associate { (k, v) -> k to v }
        return Details(
            (title(o) ?: t).copy(source = t.source), o.jStr("summary"), PlexPictures.of(s.id, o.jStr("art"), 1280), o.jObjs("Genre").mapNotNull { it.jStr("tag") },
            o.jLong("duration")?.let { (it / 60_000).toInt() }?.takeIf { it > 0 }, if (show) null else t.url, episodes, emptyList(),
            o.jObjs("Role").mapNotNull { r -> Person(r.jStr("tag") ?: return@mapNotNull null, r.jStr("thumb")?.takeIf { it.startsWith("http") }, r.jStr("role")) }.take(30),
            null, false, ids, o.jStr("contentRating")?.substringAfterLast('/')?.takeIf { it.isNotBlank() },
        )
    }
    override suspend fun streams(data: String): Streams {
        val o = ask("/library/metadata/${encodePart(data)}").jObjs("Metadata").firstOrNull() ?: throw ServerError(tr("{1} doesn't have this any more", s.name))
        val headers = mapOf("X-Plex-Token" to token, "X-Plex-Client-Identifier" to device, "X-Plex-Product" to "CineXDR")
        val media = o.jObjs("Media")
        val links = media.flatMap { m -> m.jObjs("Part").mapNotNull { p ->
            val key = p.jStr("key") ?: return@mapNotNull null
            Stream(listOfNotNull(s.name, m.jStr("videoResolution")?.let { if (it.all(Char::isDigit)) "${it}p" else it.uppercase() }, m.jStr("container")?.uppercase()).joinToString(" · "), base + key, m.jInt("height") ?: 0, "VIDEO", headers, false)
        } }
        val subtitles = media.firstOrNull()?.jObjs("Part")?.firstOrNull()?.jObjs("Stream").orEmpty().filter { it.jInt("streamType") == 3 && it.jStr("key") != null }.map { st ->
            val kind = when (st.jStr("codec")?.lowercase()) { "ass", "ssa" -> "ass"; "vtt", "webvtt" -> "vtt"; else -> "srt" }
            Subtitle(st.jStr("displayTitle") ?: st.jStr("language") ?: tr("Subtitle"), base + st.jStr("key"), headers, kind)
        }
        return Streams(links, subtitles, resumeMs = o.jLong("viewOffset") ?: 0)
    }
    override suspend fun played(data: String, positionMs: Long, durationMs: Long) {
        runCatching {
            if (finished(positionMs, durationMs)) ask("/:/scrobble?identifier=com.plexapp.plugins.library&key=${encodePart(data)}")
            else ask("/:/progress?identifier=com.plexapp.plugins.library&key=${encodePart(data)}&time=$positionMs&state=stopped", "PUT")
        }
    }
}

/** Plex's pictures, with their server's key put in as they load. */
object PlexPictureMapper : coil3.map.Mapper<String, String> {
    override fun map(data: String, options: coil3.request.Options): String? = PlexPictures.address(data)
}
