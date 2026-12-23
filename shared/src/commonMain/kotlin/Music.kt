package com.cinexdr

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/*
 * Music: a fourth kind beside films, manga and novels. A music source answers rows for home, a search, the page of an
 * album, artist, playlist or list of stations, and where a track plays from. Built in: Audius (open, no key), Radio
 * Browser (internet radio) and the person's own Subsonic or OpenSubsonic server (Navidrome and the like). Sources from
 * lists added by address (as LNReader's are for novels) are a [MusicSource] too: [MusicSources.adding] takes them.
 */

/** One song, or a station (which plays without end). [key] is the same on every device. */
@Serializable @Immutable
data class Song(
    val id: String, val title: String, val source: String,
    val artist: String? = null, val artistId: String? = null,
    val album: String? = null, val albumId: String? = null,
    val art: String? = null, val ms: Long = 0,
    /** A station: live, no end, no seeking. */ val live: Boolean = false,
    /** May be kept to play offline, as its maker or the person's own server lets it. */ val keepable: Boolean = false,
    /** Its genre, as the source says it. */ val genre: String? = null,
) { val key get() = "$source|$id" }

@Serializable enum class MusicKind(val word: String) {
    Album("Album"), Artist("Artist"), Playlist("Playlist"), Genre("Genre"), Stations("Stations");
    val label get() = tr(word)
}

/** An album, artist, playlist, genre or list of stations, as a card. */
@Serializable @Immutable
data class MusicItem(val kind: MusicKind, val id: String, val name: String, val source: String, val sub: String? = null, val art: String? = null) {
    val key get() = "$source|${kind.name}|$id"
}

/** A row on Music's home: tracks, or cards. */
@Serializable @Immutable data class MusicShelf(val name: String, val tracks: List<Song> = emptyList(), val items: List<MusicItem> = emptyList(), /** Stations: shown round, as a radio's dial. */ val round: Boolean = false)

@Immutable data class MusicFound(
    val tracks: List<Song> = emptyList(), val albums: List<MusicItem> = emptyList(), val artists: List<MusicItem> = emptyList(),
    val playlists: List<MusicItem> = emptyList(), val stations: List<Song> = emptyList(),
) {
    val empty get() = tracks.isEmpty() && albums.isEmpty() && artists.isEmpty() && playlists.isEmpty() && stations.isEmpty()
    operator fun plus(o: MusicFound) = MusicFound(tracks + o.tracks, albums + o.albums, artists + o.artists, playlists + o.playlists, stations + o.stations)
}

/** An album's, playlist's or list's tracks; an artist's top tracks and their albums. */
@Immutable data class MusicPage(
    val item: MusicItem, val tracks: List<Song>, val about: String? = null, val year: Int? = null,
    val albums: List<MusicItem> = emptyList(), val playlists: List<MusicItem> = emptyList(), /** A bigger picture, for the top of the page. */ val banner: String? = null,
)

/** Where a track plays from. */
@Immutable data class MusicStream(val url: String, val headers: Map<String, String> = emptyMap())

class MusicError(message: String) : Exception(message)

/** A title's type for what Music keeps (its downloads). */
const val MUSIC = "Music"

interface MusicSource {
    /** As tracks and items name it: the same on every device. */
    val id: String
    val name: String
    suspend fun home(): List<MusicShelf>
    suspend fun search(query: String): MusicFound
    suspend fun page(item: MusicItem): MusicPage
    suspend fun stream(t: Song): MusicStream
    /** What is kept for offline, where the track may be ([Song.keepable]); null where it may not. */
    suspend fun keep(t: Song): MusicStream? = null
    /** Told a track was heard (a station's click, a server's play count). */
    suspend fun played(t: Song) {}
    /** Its words, as the source has them (an LRC, or plain lines); null where it has none. */
    suspend fun lyrics(t: Song): String? = null
    /** Where [t]'s sound is YouTube Music's, asked for by this device: who to ask, and the song as it knows it. Null for all else. */
    suspend fun onYouTube(t: Song): Pair<YouTubeMusic, Song>? = null
    /** A song YouTube Music gave (its radio), as this source names it. */
    fun ofYouTube(t: Song): Song = t
}

/** The sources there are: the built-in ones, the person's servers, and any added from a list. */
class MusicSources(private val platform: Platform, private val servers: () -> List<MediaServer>, private val country: () -> String?, private val plugins: () -> List<MusicSource> = { emptyList() }) {
    val youtube = YouTubeMusic(platform, country)
    val audius = Audius(platform)
    val radio = RadioBrowser(platform, country)
    private val made = HashMap<String, Pair<String, Subsonic>>()
    /** Sources from lists added by address, by id. */
    private val added = LinkedHashMap<String, MusicSource>()

    fun adding(s: MusicSource) { added[s.id] = s }
    fun removing(id: String) { added.remove(id) }

    suspend fun all(): List<MusicSource> = listOf(youtube, audius, radio) + servers().filter { it.kind == ServerKind.Subsonic }.map { subsonic(it) } + added.values + plugins()

    suspend fun of(id: String): MusicSource? = when (id) {
        youtube.id -> youtube; audius.id -> audius; radio.id -> radio
        else -> added[id] ?: plugins().firstOrNull { it.id == id } ?: servers().firstOrNull { it.kind == ServerKind.Subsonic && Subsonic.idOf(it) == id }?.let { subsonic(it) }
    }

    private suspend fun subsonic(s: MediaServer): Subsonic {
        val secret = platform.secret("server-${s.id}").orEmpty()
        made[s.id]?.takeIf { it.first == secret + s.hashCode() }?.let { return it.second }
        return Subsonic(platform, s.name, s.address, s.user, secret, Subsonic.idOf(s), youtube).also { made[s.id] = (secret + s.hashCode()) to it }
    }
}

internal fun JsonElement?.musicObj() = this as? JsonObject
internal fun JsonObject.musicText(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.trim()?.ifEmpty { null }
internal fun JsonObject.musicList(k: String) = (this[k] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

/** Genres that Audius knows, as it writes them: asked for as they are, shown in the app's language. */
val audiusGenres = listOf("Electronic", "Hip-Hop/Rap", "Pop", "Alternative", "R&B/Soul", "Rock", "Lo-Fi", "House", "Techno", "Ambient", "Jazz", "Classical", "Acoustic", "Country", "Latin", "Reggae", "Folk", "Metal", "Dubstep", "Drum & Bass", "Soundtrack", "World", "Experimental", "Punk", "Funk", "Blues", "Trap", "Kids", "Devotional", "Spoken Word")

/** What a radio is listed under, as Radio Browser's tags are written; shown in the app's language. */
val radioTags = listOf("pop", "rock", "jazz", "classical", "news", "talk", "dance", "hits", "chillout", "lounge", "electronic", "hip-hop", "country", "oldies", "80s", "90s", "christian", "sports", "kpop", "anime")

/** A tag as it is said here: "hip-hop" as "Hip-hop", "80s" as it is. */
fun radioTagWord(tag: String) = tag.replaceFirstChar { it.uppercase() }
