package com.cinexdr

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.*

/**
 * The person's own Subsonic or OpenSubsonic server (Navidrome, Airsonic, Gonic and the like), signed in with a name and
 * password as Jellyfin is. Each ask carries the name and a token (md5 of the password and a salt), not the password; a
 * server that can't check tokens (one signing in through LDAP) is asked with the password in hex instead, as the API says.
 * One whose songs are YouTube Music's (ytmusic-subsonic) gives their names and lists; their sound is asked of YouTube by this device ([youtube]).
 */
class Subsonic(private val platform: Platform, override val name: String, address: String, private val user: String, private val password: String, override val id: String, private val youtube: YouTubeMusic? = null) : MusicSource {
    private val base = address.trimEnd('/').let { if ("://" in it) it else "https://$it" }
    private var plain = false
    /** What the server calls itself, once it has answered. */
    private var type: String? = null
    companion object {
        const val VERSION = "1.16.1"
        fun idOf(s: MediaServer) = "subsonic:${s.id}"
        /** The server that is YouTube Music, and how it names a video's song. */
        private const val YOUTUBE_SERVER = "ytmusic-subsonic"
        private val youTubeSong = Regex("tr-([A-Za-z0-9_-]{11})")
    }

    private fun auth(): String {
        val who = "u=${encodePart(user)}&v=$VERSION&c=CineXDR&f=json"
        if (plain) return "$who&p=enc:" + password.encodeToByteArray().joinToString("") { b -> (b.toInt() and 0xff).toString(16).padStart(2, '0') }
        val salt = secureRandom().let { r -> (1..12).map { "abcdefghijklmnopqrstuvwxyz0123456789"[r.nextInt(36)] }.joinToString("") }
        return "$who&t=${md5(password + salt)}&s=$salt"
    }
    private fun address(method: String, query: String = "") = "$base/rest/$method?" + auth() + (if (query.isEmpty()) "" else "&$query")

    private suspend fun ask(method: String, query: String = ""): JsonObject {
        val a = try { platform.send(address(method, query), mapOf("Accept" to "application/json"), null, "GET") } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { throw MusicError(tr("{1} can't be reached. Is the address right, and is this device on the same network?", base)) }
        if (!a.ok) throw MusicError(tr("{1} answered with an error ({2})", name, a.code))
        val o = runCatching { Json.parseToJsonElement(a.text).jsonObject["subsonic-response"] as JsonObject }.getOrNull() ?: throw MusicError(tr("That isn't a Subsonic server"))
        o.musicText("type")?.let { type = it }
        if (o.musicText("status") != "ok") {
            val code = o.jObj("error")?.jInt("code")
            // Tokens not taken here: the password in hex instead, once.
            if ((code == 41 || code == 42) && !plain) { plain = true; return ask(method, query) }
            throw MusicError(if (code == 40) tr("The name or password isn't right") else o.jObj("error")?.musicText("message") ?: tr("The source failed"))
        }
        return o
    }

    /** Signs in: what the server calls itself, or a [MusicError] in words. */
    suspend fun check(): String { val o = ask("ping"); return listOfNotNull(o.musicText("type")?.replaceFirstChar { it.uppercase() }, o.musicText("serverVersion")).joinToString(" ").ifEmpty { "Subsonic" } }

    private fun cover(id: String?, size: Int = 480) = id?.let { address("getCoverArt", "id=${encodePart(it)}&size=$size") }

    fun song(o: JsonObject): Song? = Song(o.musicText("id") ?: return null, o.musicText("title") ?: return null, id, o.musicText("artist"), o.musicText("artistId"),
        o.musicText("album"), o.musicText("albumId"), cover(o.musicText("coverArt")), (o.jLong("duration") ?: 0) * 1000, keepable = true, genre = o.musicText("genre"))
    private fun album(o: JsonObject): MusicItem? = MusicItem(MusicKind.Album, o.musicText("id") ?: return null, o.musicText("name") ?: o.musicText("title") ?: return null, id,
        listOfNotNull(o.musicText("artist"), o.jInt("year")?.toString()).joinToString(" · ").ifEmpty { null }, cover(o.musicText("coverArt")))
    private fun artist(o: JsonObject): MusicItem? = MusicItem(MusicKind.Artist, o.musicText("id") ?: return null, o.musicText("name") ?: return null, id,
        o.jInt("albumCount")?.let { counted(it, "album") }, o.musicText("artistImageUrl")?.takeIf { it.startsWith("http") } ?: cover(o.musicText("coverArt")))
    private fun playlist(o: JsonObject): MusicItem? = MusicItem(MusicKind.Playlist, o.musicText("id") ?: return null, o.musicText("name") ?: return null, id,
        o.jInt("songCount")?.let { counted(it, "track") }, cover(o.musicText("coverArt")))

    private suspend fun albums(type: String, size: Int = 30) = ask("getAlbumList2", "type=$type&size=$size").jObj("albumList2")?.musicList("album").orEmpty().mapNotNull(::album)

    override suspend fun home(): List<MusicShelf> = coroutineScope {
        val newest = async { runCatching { albums("newest") }.getOrNull() }
        val recent = async { runCatching { albums("recent") }.getOrNull() }
        val frequent = async { runCatching { albums("frequent") }.getOrNull() }
        val starred = async { runCatching { albums("starred") }.getOrNull() }
        val random = async { runCatching { ask("getRandomSongs", "size=30").jObj("randomSongs")?.musicList("song").orEmpty().mapNotNull(::song) }.getOrNull() }
        val lists = async { runCatching { ask("getPlaylists").jObj("playlists")?.musicList("playlist").orEmpty().mapNotNull(::playlist) }.getOrNull() }
        val first = newest.await() ?: ask("ping").let { emptyList() }
        listOfNotNull(
            recent.await()?.takeIf { it.isNotEmpty() }?.let { MusicShelf(tr("Played lately"), items = it) },
            first.takeIf { it.isNotEmpty() }?.let { MusicShelf(tr("New albums"), items = it) },
            random.await()?.takeIf { it.isNotEmpty() }?.let { MusicShelf(tr("Something different"), it) },
            frequent.await()?.takeIf { it.isNotEmpty() }?.let { MusicShelf(tr("Played most"), items = it) },
            starred.await()?.takeIf { it.isNotEmpty() }?.let { MusicShelf(tr("Starred"), items = it) },
            lists.await()?.takeIf { it.isNotEmpty() }?.let { MusicShelf(tr("Playlists"), items = it) },
        )
    }

    override suspend fun search(query: String): MusicFound {
        val o = ask("search3", "query=${encodePart(query.trim())}&artistCount=12&albumCount=20&songCount=40").jObj("searchResult3") ?: return MusicFound()
        return MusicFound(o.musicList("song").mapNotNull(::song), o.musicList("album").mapNotNull(::album), o.musicList("artist").mapNotNull(::artist))
    }

    override suspend fun page(item: MusicItem): MusicPage = when (item.kind) {
        MusicKind.Album -> {
            val o = ask("getAlbum", "id=${encodePart(item.id)}").jObj("album") ?: throw MusicError(tr("{1} doesn't have this any more", name))
            MusicPage(album(o) ?: item, o.musicList("song").mapNotNull(::song), null, o.jInt("year"), banner = cover(o.musicText("coverArt"), 1200))
        }
        MusicKind.Playlist -> {
            val o = ask("getPlaylist", "id=${encodePart(item.id)}").jObj("playlist") ?: throw MusicError(tr("{1} doesn't have this any more", name))
            MusicPage(playlist(o) ?: item, o.musicList("entry").mapNotNull(::song), o.musicText("comment"), banner = cover(o.musicText("coverArt"), 1200))
        }
        MusicKind.Artist -> coroutineScope {
            val o = ask("getArtist", "id=${encodePart(item.id)}").jObj("artist") ?: throw MusicError(tr("{1} doesn't have this any more", name))
            val about = async { runCatching { ask("getArtistInfo2", "id=${encodePart(item.id)}").jObj("artistInfo2") }.getOrNull() }
            val albums = o.musicList("album").mapNotNull(::album)
            // Its top tracks where the server knows them (from Last.fm), else its first albums' songs.
            val top = runCatching { ask("getTopSongs", "artist=${encodePart(o.musicText("name") ?: item.name)}&count=20").jObj("topSongs")?.musicList("song").orEmpty().mapNotNull(::song) }.getOrDefault(emptyList())
                .ifEmpty { albums.take(3).flatMap { a -> runCatching { page(a).tracks }.getOrDefault(emptyList()) }.take(20) }
            val info = about.await()
            MusicPage(artist(o) ?: item, top, info?.musicText("biography")?.let { plainLabel(it) }, null, albums, banner = info?.musicText("largeImageUrl")?.takeIf { it.startsWith("http") } ?: cover(o.musicText("coverArt"), 1200))
        }
        MusicKind.Genre -> MusicPage(item, ask("getSongsByGenre", "genre=${encodePart(item.id)}&count=100").jObj("songsByGenre")?.musicList("song").orEmpty().mapNotNull(::song))
        MusicKind.Stations -> throw MusicError(tr("The source failed"))
    }

    override suspend fun onYouTube(t: Song): Pair<YouTubeMusic, Song>? {
        val yt = youtube ?: return null
        val video = youTubeSong.matchEntire(t.id)?.groupValues?.get(1) ?: return null
        // A queue kept from before: the server hasn't said what it is yet.
        if (type == null) try { ask("ping") } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) {}
        return if (type == YOUTUBE_SERVER) yt to t.copy(id = video, source = yt.id) else null
    }
    override fun ofYouTube(t: Song) = t.copy(id = "tr-" + t.id, source = id, artistId = t.artistId?.let { "ar-$it" }, albumId = t.albumId?.let { "al-$it" })

    override suspend fun stream(t: Song) = onYouTube(t)?.let { (yt, s) -> yt.stream(s) } ?: MusicStream(address("stream", "id=${encodePart(t.id)}"))
    override suspend fun keep(t: Song) = onYouTube(t)?.let { (yt, s) -> yt.stream(s) } ?: MusicStream(address("download", "id=${encodePart(t.id)}"))
    override suspend fun played(t: Song) { runCatching { ask("scrobble", "id=${encodePart(t.id)}&submission=true") } }

    /** OpenSubsonic's lyrics by song, timed where the server has them; else the old getLyrics by name. As LRC, or plain lines. */
    override suspend fun lyrics(t: Song): String? {
        runCatching {
            val list = ask("getLyricsBySongId", "id=${encodePart(t.id)}").jObj("lyricsList")?.musicList("structuredLyrics").orEmpty()
            val best = list.firstOrNull { (it["synced"] as? JsonPrimitive)?.booleanOrNull == true } ?: list.firstOrNull()
            if (best != null) {
                val synced = (best["synced"] as? JsonPrimitive)?.booleanOrNull == true
                val lines = best.musicList("line")
                if (lines.isNotEmpty()) return lines.joinToString("\n") { l -> val text = l.musicText("value").orEmpty(); if (synced) lrcStamp(l.jLong("start") ?: 0) + text else text }
            }
        }
        return runCatching { ask("getLyrics", "artist=${encodePart(t.artist.orEmpty())}&title=${encodePart(t.title)}").jObj("lyrics")?.musicText("value") }.getOrNull()
    }
}

/** [ms] as an LRC line's stamp: "[01:02.34]". */
fun lrcStamp(ms: Long): String { val cs = ms / 10; return "[" + (cs / 6000).toString().padStart(2, '0') + ":" + (cs / 100 % 60).toString().padStart(2, '0') + "." + (cs % 100).toString().padStart(2, '0') + "]" }
