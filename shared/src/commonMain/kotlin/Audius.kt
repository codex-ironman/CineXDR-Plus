package com.cinexdr

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.*

/**
 * Audius: music its artists put up themselves, open to any app that says its name (app_name), with no key. Only what
 * is free to stream is shown; a track is kept for offline only where its artist lets it be downloaded, as Audius's
 * terms keep what is streamed to the session.
 */
class Audius(private val platform: Platform, private val base: String = "https://api.audius.co/v1") : MusicSource {
    override val id = ID
    override val name = "Audius"
    companion object { const val ID = "audius"; const val APP = "CineXDR" }

    private fun address(path: String) = base + path + (if ('?' in path) "&" else "?") + "app_name=$APP"
    private suspend fun ask(path: String): JsonElement? {
        val a = try { platform.send(address(path), mapOf("Accept" to "application/json"), null, "GET") } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { throw MusicError(tr("{1} can't be reached", name)) }
        if (a.code == 404) return null
        if (!a.ok) throw MusicError(tr("{1} answered with an error ({2})", name, a.code))
        return runCatching { Json.parseToJsonElement(a.text).jsonObject["data"] }.getOrNull()
    }
    private suspend fun list(path: String) = (ask(path) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

    private fun picture(o: JsonObject?, big: Boolean = false) = o?.musicText(if (big) "1000x1000" else "480x480") ?: o?.musicText("150x150") ?: o?.musicText(if (big) "2000x" else "640x")

    fun track(o: JsonObject): Song? {
        val id = o.musicText("id") ?: return null
        val free = (o["is_streamable"] as? JsonPrimitive)?.booleanOrNull != false && (o["is_stream_gated"] as? JsonPrimitive)?.booleanOrNull != true &&
            (o.jObj("access")?.get("stream") as? JsonPrimitive)?.booleanOrNull != false && (o["is_delete"] as? JsonPrimitive)?.booleanOrNull != true
        if (!free) return null
        val user = o.jObj("user")
        val keep = (o["is_downloadable"] as? JsonPrimitive)?.booleanOrNull == true && (o["is_download_gated"] as? JsonPrimitive)?.booleanOrNull != true
        return Song(id, plainLabel(o.musicText("title") ?: return null), ID, user?.musicText("name"), user?.musicText("id"), null, null,
            picture(o.jObj("artwork")) ?: picture(user?.jObj("profile_picture")), (o.jLong("duration") ?: 0) * 1000, keepable = keep, genre = o.musicText("genre"))
    }
    private fun tracks(all: List<JsonObject>) = all.mapNotNull(::track).distinctBy { it.id }

    private fun playlist(o: JsonObject): MusicItem? {
        if ((o["is_private"] as? JsonPrimitive)?.booleanOrNull == true || (o["is_stream_gated"] as? JsonPrimitive)?.booleanOrNull == true) return null
        val album = (o["is_album"] as? JsonPrimitive)?.booleanOrNull == true
        return MusicItem(if (album) MusicKind.Album else MusicKind.Playlist, o.musicText("id") ?: return null, plainLabel(o.musicText("playlist_name") ?: return null), ID,
            o.jObj("user")?.musicText("name"), picture(o.jObj("artwork")))
    }
    private fun artist(o: JsonObject): MusicItem? {
        val followers = o.jInt("follower_count") ?: 0; val tracks = o.jInt("track_count") ?: 0
        val sub = if (followers > 0) counted(followers, "follower") else if (tracks > 0) counted(tracks, "track") else null
        return MusicItem(MusicKind.Artist, o.musicText("id") ?: return null, o.musicText("name") ?: return null, ID, sub, picture(o.jObj("profile_picture")))
    }
    /** Artists found: those with music of their own, the most followed first, one of each name. */
    private fun artists(all: List<JsonObject>) = all.filter { (it.jInt("track_count") ?: 0) > 0 || (it.jInt("album_count") ?: 0) > 0 }
        .sortedByDescending { it.jInt("follower_count") ?: 0 }.distinctBy { it.musicText("name")?.lowercase() }.mapNotNull(::artist)

    override suspend fun home(): List<MusicShelf> = coroutineScope {
        val trending = async { runCatching { tracks(list("/tracks/trending?time=week&limit=30")) }.getOrNull() }
        val underground = async { runCatching { tracks(list("/tracks/trending/underground?limit=30")) }.getOrNull() }
        val albums = async { runCatching { list("/playlists/top?type=album&limit=20").mapNotNull(::playlist) }.getOrNull() }
        val playlists = async { runCatching { list("/playlists/trending?time=week&limit=20").mapNotNull(::playlist) }.getOrNull() }
        val out = listOfNotNull(
            trending.await()?.takeIf { it.isNotEmpty() }?.let { MusicShelf(tr("Trending this week"), it) },
            albums.await()?.takeIf { it.isNotEmpty() }?.let { MusicShelf(tr("Top albums"), items = it) },
            underground.await()?.takeIf { it.isNotEmpty() }?.let { MusicShelf(tr("Rising artists"), it) },
            playlists.await()?.takeIf { it.isNotEmpty() }?.let { MusicShelf(tr("Trending playlists"), items = it) },
            MusicShelf(tr("Genres"), items = audiusGenres.map { MusicItem(MusicKind.Genre, it, it, ID) }),
        )
        if (out.size == 1) throw MusicError(tr("{1} can't be reached", name))
        out
    }

    override suspend fun search(query: String): MusicFound = coroutineScope {
        val q = encodePart(query.trim())
        val t = async { runCatching { list("/tracks/search?query=$q&limit=30") }.getOrDefault(emptyList()) }
        val u = async { runCatching { artists(list("/users/search?query=$q&limit=30")) }.getOrDefault(emptyList()) }
        val p = async { runCatching { list("/playlists/search?query=$q&limit=20").mapNotNull(::playlist) }.getOrDefault(emptyList()) }
        val lists = p.await(); val found = t.await()
        // Accounts by that name with music of their own, then those who put up the songs found: a search by a song's name finds its makers.
        val makers = artists(found.mapNotNull { it.jObj("user") })
        val who = (u.await() + makers).distinctBy { it.id }.distinctBy { it.name.lowercase() }.take(12)
        MusicFound(tracks(found), lists.filter { it.kind == MusicKind.Album }, who, lists.filter { it.kind == MusicKind.Playlist })
    }

    override suspend fun page(item: MusicItem): MusicPage = when (item.kind) {
        MusicKind.Album, MusicKind.Playlist -> coroutineScope {
            val about = async { runCatching { (ask("/playlists/${encodePart(item.id)}") as? JsonArray)?.firstOrNull() as? JsonObject }.getOrNull() }
            val songs = tracks(list("/playlists/${encodePart(item.id)}/tracks"))
            val o = about.await()
            val made = o?.let(::playlist) ?: item
            MusicPage(made.copy(kind = item.kind), songs.map { if (item.kind == MusicKind.Album) it.copy(album = made.name, albumId = made.id) else it },
                o?.musicText("description"), o?.musicText("release_date")?.take(4)?.toIntOrNull(), banner = picture(o?.jObj("artwork"), true))
        }
        MusicKind.Artist -> coroutineScope {
            val about = async { runCatching { ask("/users/${encodePart(item.id)}") as? JsonObject }.getOrNull() }
            val albums = async { runCatching { list("/users/${encodePart(item.id)}/albums?limit=30").mapNotNull(::playlist) }.getOrDefault(emptyList()) }
            val lists = async { runCatching { list("/users/${encodePart(item.id)}/playlists?limit=30").mapNotNull(::playlist) }.getOrDefault(emptyList()) }
            val top = tracks(list("/users/${encodePart(item.id)}/tracks?sort_method=plays&sort_direction=desc&limit=20"))
            val o = about.await()
            MusicPage(o?.let(::artist) ?: item, top, o?.musicText("bio"), null, albums.await(), lists.await(), picture(o?.jObj("cover_photo"), true) ?: picture(o?.jObj("profile_picture"), true))
        }
        MusicKind.Genre -> MusicPage(item, tracks(list("/tracks/trending?genre=${encodePart(item.id)}&time=month&limit=50")))
        MusicKind.Stations -> throw MusicError(tr("The source failed"))
    }

    override suspend fun stream(t: Song) = MusicStream(address("/tracks/${encodePart(t.id)}/stream"))
    override suspend fun keep(t: Song) = if (t.keepable) MusicStream(address("/tracks/${encodePart(t.id)}/download")) else null
}
