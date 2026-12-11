package com.cinexdr

import kotlinx.serialization.json.*

/** Signed in to a Jellyfin or Emby server: its token, and who the person is there. */
class JellyfinLogin(val token: String, val userId: String, val serverName: String?)

private fun jellyfinAuth(device: String, token: String?) =
    "MediaBrowser Client=\"CineXDR\", Device=\"CineXDR\", DeviceId=\"$device\", Version=\"$APP_VERSION\"" + (token?.let { ", Token=\"$it\"" } ?: "")

/** Signs in with a name and password; throws [ServerError] in words where it can't. */
suspend fun jellyfinSignIn(platform: Platform, address: String, user: String, password: String, device: String): JellyfinLogin {
    val headers = mapOf("X-Emby-Authorization" to jellyfinAuth(device, null), "Authorization" to jellyfinAuth(device, null), "Content-Type" to "application/json", "Accept" to "application/json")
    val body = buildJsonObject { put("Username", user); put("Pw", password); put("Password", password) }.toString()
    val a = try { platform.send("$address/Users/AuthenticateByName", headers, body, "POST") } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { throw ServerError(tr("{1} can't be reached. Is the address right, and is this device on the same network?", address)) }
    if (a.code == 401 || a.code == 403) throw ServerError(tr("The name or password isn't right"))
    if (!a.ok) throw ServerError(tr("{1} answered with an error ({2})", address, a.code))
    val o = runCatching { Json.parseToJsonElement(a.text).jsonObject }.getOrNull() ?: throw ServerError(tr("That isn't a Jellyfin or Emby server"))
    val token = o.jStr("AccessToken") ?: throw ServerError(tr("That isn't a Jellyfin or Emby server"))
    val id = o.jObj("User")?.jStr("Id") ?: throw ServerError(tr("That isn't a Jellyfin or Emby server"))
    val name = runCatching { Json.parseToJsonElement(platform.send("$address/System/Info/Public", mapOf("Accept" to "application/json"), null, "GET").text).jsonObject.jStr("ServerName") }.getOrNull()
    return JellyfinLogin(token, id, name)
}

/**
 * A Jellyfin or Emby server's library, which it has already named and pictured: its own rows (Recently added, then each
 * library), its search, and each title's page and file. The file is played as it is, the server converting nothing.
 */
class JellyfinShelf(private val platform: Platform, private val s: MediaServer, private val token: String, private val device: String) : ServerShelf {
    private val base = s.address.trimEnd('/')
    private val user = s.userId.orEmpty()
    /** Jellyfin 12 reads only Authorization; Emby, X-Emby-Token. */
    private val own get() = mapOf("Authorization" to jellyfinAuth(device, token), "X-Emby-Token" to token)
    private val headers get() = own + ("Accept" to "application/json")
    private val fields = "PrimaryImageAspectRatio,ProductionYear,CommunityRating,Overview,Genres,ProviderIds,RunTimeTicks,Status,ImageTags,BackdropImageTags"

    private suspend fun ask(path: String, method: String = "GET"): JsonElement {
        if (token.isEmpty()) throw ServerError(tr("Sign in to {1} again in Settings, Media servers", s.name))
        val a = try { platform.send(base + path, headers, null, method) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { throw ServerError(tr("{1} can't be reached. Is this device on the same network?", s.name)) }
        if (a.code == 401) throw ServerError(tr("Sign in to {1} again in Settings, Media servers", s.name))
        if (!a.ok) throw ServerError(tr("{1} answered with an error ({2})", s.name, a.code))
        return if (a.bytes.isEmpty()) JsonNull else Json.parseToJsonElement(a.text)
    }
    private fun picture(id: String, tag: String?, kind: String = "Primary", width: Int = 400) = tag?.let { "$base/Items/$id/Images/$kind?maxWidth=$width&tag=$it&quality=90" }

    private fun title(o: JsonObject): Title? {
        val id = o.jStr("Id") ?: return null
        val kind = when (o.jStr("Type")) { "Movie", "Video", "MusicVideo" -> "Movie"; "Series" -> "TvSeries"; "BoxSet", "Folder", "CollectionFolder" -> return null; "Episode" -> "TvSeries"; else -> "Movie" }
        // An episode found by a search opens its series.
        if (o.jStr("Type") == "Episode") { val series = o.jStr("SeriesId") ?: return null; return Title(o.jStr("SeriesName") ?: return null, series, s.sourceId, picture(series, o.jStr("SeriesPrimaryImageTag")), type = kind) }
        return Title(o.jStr("Name") ?: return null, id, s.sourceId, picture(id, o.jObj("ImageTags")?.jStr("Primary")), type = kind, year = o.jInt("ProductionYear"), score = o.jNum("CommunityRating"))
    }
    private fun titles(e: JsonElement) = ((e as? JsonObject)?.get("Items") as? JsonArray ?: e as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::title) }.distinctBy { it.url }

    private val size = 40
    override suspend fun rows(): List<Row> {
        val out = ArrayList<Row>()
        runCatching { titles(ask("/Users/$user/Items?SortBy=DateCreated&SortOrder=Descending&IncludeItemTypes=Movie,Series&Recursive=true&Limit=$size&Fields=$fields")) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { out += Row(tr("Recently added"), it, "latest", it.size >= size) }
        val views = (ask("/Users/$user/Views") as? JsonObject)?.jObjs("Items").orEmpty()
        for (v in views) {
            val kind = v.jStr("CollectionType")
            if (kind != null && kind !in setOf("movies", "tvshows", "homevideos", "mixed", "musicvideos")) continue
            val id = v.jStr("Id") ?: continue
            val p = runCatching { page("view:$id", 1) }.getOrNull() ?: continue
            if (p.items.isNotEmpty()) out += Row(v.jStr("Name") ?: tr("Titles"), p.items, "view:$id", p.more)
        }
        return out
    }
    override suspend fun page(section: String, page: Int): Page {
        val start = (page - 1) * size
        val e = if (section == "latest") ask("/Users/$user/Items?SortBy=DateCreated&SortOrder=Descending&IncludeItemTypes=Movie,Series&Recursive=true&StartIndex=$start&Limit=$size&Fields=$fields")
            else ask("/Users/$user/Items?ParentId=${encodePart(section.removePrefix("view:"))}&SortBy=DateCreated,SortName&SortOrder=Descending&IncludeItemTypes=Movie,Series,Video&Recursive=true&StartIndex=$start&Limit=$size&Fields=$fields")
        val total = (e as? JsonObject)?.jInt("TotalRecordCount") ?: 0
        return Page(titles(e), start + size < total)
    }
    override suspend fun search(query: String): List<Title> =
        titles(ask("/Users/$user/Items?SearchTerm=${encodePart(query.trim())}&IncludeItemTypes=Movie,Series&Recursive=true&Limit=60&Fields=$fields"))

    override suspend fun details(t: Title): Details {
        val o = ask("/Users/$user/Items/${encodePart(t.url)}?Fields=$fields,People,MediaSources") as? JsonObject ?: throw ServerError(tr("{1} doesn't have this any more", s.name))
        val series = o.jStr("Type") == "Series"
        val episodes = if (!series) emptyList() else (ask("/Shows/${encodePart(t.url)}/Episodes?UserId=$user&Fields=Overview,ImageTags") as? JsonObject)?.jObjs("Items").orEmpty().mapNotNull { e ->
            Episode(e.jStr("Name"), e.jInt("ParentIndexNumber"), e.jInt("IndexNumber"), e.jStr("Id") ?: return@mapNotNull null, picture(e.jStr("Id")!!, e.jObj("ImageTags")?.jStr("Primary")), e.jStr("Overview"), null)
        }
        val ids = o.jObj("ProviderIds").orEmpty().mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }?.let { k.lowercase() to it } }.toMap()
        val backdrop = (o["BackdropImageTags"] as? JsonArray)?.firstOrNull()?.jsonPrimitive?.contentOrNull
        return Details(
            (title(o) ?: t).copy(source = t.source),
            o.jStr("Overview")?.trim(), picture(t.url, backdrop, "Backdrop", 1280), (o["Genres"] as? JsonArray).orEmpty().mapNotNull { it.jsonPrimitive.contentOrNull }, o.jLong("RunTimeTicks")?.let { (it / 600_000_000).toInt() }?.takeIf { it > 0 },
            if (series) null else t.url, episodes, emptyList(),
            o.jObjs("People").filter { it.jStr("Type") == "Actor" }.mapNotNull { p -> Person(p.jStr("Name") ?: return@mapNotNull null, p.jStr("Id")?.let { picture(it, p.jStr("PrimaryImageTag"), width = 200) }, p.jStr("Role")) }.take(30),
            if (o.jStr("Status") == "Ended") "Completed" else null, false, ids, o.jStr("OfficialRating")?.takeIf { it.isNotBlank() },
        )
    }

    override suspend fun streams(data: String): Streams {
        val o = ask("/Users/$user/Items/${encodePart(data)}?Fields=MediaSources") as? JsonObject ?: throw ServerError(tr("{1} doesn't have this any more", s.name))
        val sources = o.jObjs("MediaSources").ifEmpty { listOf(buildJsonObject { put("Id", data) }) }
        val links = sources.map { m ->
            val id = m.jStr("Id") ?: data
            val video = m.jObjs("MediaStreams").firstOrNull { it.jStr("Type") == "Video" }
            val label = listOfNotNull(s.name, m.jStr("Name")?.takeIf { sources.size > 1 }, m.jStr("Container")?.uppercase()).joinToString(" · ")
            Stream(label, "$base/Videos/${encodePart(data)}/stream?static=true&MediaSourceId=${encodePart(id)}&DeviceId=$device", video?.jInt("Height") ?: 0, "VIDEO", own, false)
        }
        // Subtitles in files of their own beside the video; those inside it the player finds there.
        val first = sources.first(); val sid = first.jStr("Id") ?: data
        val subtitles = first.jObjs("MediaStreams").filter { it.jStr("Type") == "Subtitle" && (it["IsExternal"] as? JsonPrimitive)?.booleanOrNull == true }.mapNotNull { m ->
            val index = m.jInt("Index") ?: return@mapNotNull null
            val kind = when (m.jStr("Codec")?.lowercase()) { "ass", "ssa" -> "ass"; "vtt", "webvtt" -> "vtt"; else -> "srt" }
            Subtitle(m.jStr("DisplayTitle") ?: m.jStr("Language") ?: tr("Subtitle"), "$base/Videos/${encodePart(data)}/${encodePart(sid)}/Subtitles/$index/Stream.$kind", own, kind)
        }
        return Streams(links, subtitles, resumeMs = (o.jObj("UserData")?.jLong("PlaybackPositionTicks") ?: 0) / 10_000)
    }

    override suspend fun played(data: String, positionMs: Long, durationMs: Long) {
        runCatching {
            // At the end, Jellyfin forgets the place by itself, and keeps that it was seen.
            post("/Sessions/Playing/Stopped", buildJsonObject { put("ItemId", data); put("PositionTicks", positionMs * 10_000) })
            if (finished(positionMs, durationMs)) ask("/Users/$user/PlayedItems/${encodePart(data)}", "POST")
        }
    }
    private suspend fun post(path: String, body: JsonObject) { platform.send(base + path, headers + ("Content-Type" to "application/json"), body.toString(), "POST") }
}
