package com.cinexdr

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

@Serializable @Immutable
data class Repo(val url: String, val name: String, val iconUrl: String? = null, val plugins: List<PluginInfo> = emptyList(), /** What the list says it is. */ val description: String? = null,
    /** Of Tachiyomi (Mihon) manga extensions, or Aniyomi's anime ones ([anime]): the manga host runs both. */ val manga: Boolean = false, /** Of SkyStream's plugins. */ val sky: Boolean = false, /** Of LNReader's plugins (novels). */ val novel: Boolean = false,
    /** Of Aniyomi's anime extensions. */ val anime: Boolean = false)

@Serializable @Immutable
data class PluginInfo(
    val internalName: String, val name: String = internalName, val url: String, val version: Int = 0, val status: Int = 1,
    val description: String? = null, val language: String? = null, val iconUrl: String? = null, val tvTypes: List<String>? = null,
    /** For adults, as its list says (manga extensions). */ val nsfw: Boolean = false,
    /** A manga extension's build for computers and iPhones (keiyoushi's .jar). */ val jar: String? = null,
    /** One of Aniyomi's anime extensions: an .apk the manga host runs everywhere (made JVM classes on computers and iPhones). */ val anime: Boolean = false,
    /** The sites it reads, as its list says (manga, anime and novel extensions): Discover finds it by them. */ val sites: List<String> = emptyList(),
)

/** A provider of an installed plugin, as last seen: shown before the engine runs. */
@Serializable @Immutable
data class Source(val name: String, val plugin: String, val lang: String? = null, val hasMainPage: Boolean = false, val sections: List<String> = emptyList(), val iconUrl: String? = null, val types: List<String> = emptyList(), /** A Stremio add-on's address. */ val addon: String? = null,
    /** A Tachiyomi (Mihon) source's id, or an Aniyomi one's ([anime]). */ val manga: String? = null, /** What its pictures are asked with. */ val headers: Map<String, String>? = null,
    /** A SkyStream plugin's. */ val sky: Boolean = false, /** One of the person's own media servers, by its id. */ val server: String? = null, /** An LNReader plugin's (novels). */ val novel: Boolean = false,
    /** An Aniyomi source's: its titles are played, not read. */ val anime: Boolean = false) {
    val id get() = "$plugin/$name"
}

@Serializable data class Installed(val info: PluginInfo, val path: String, val sources: List<Source> = emptyList(), /** The list it came from; null for ones from before lists were kept apart. */ val repo: String? = null, val key: String = info.internalName, /** It has a settings screen of its own. */ val hasSettings: Boolean = false,
    /** Where its maker takes tips: empty for nowhere, null until it was looked for. */ val tip: String? = null,
    /** What a SkyStream plugin keeps of its own (its getPreference and setPreference). */ val prefs: Map<String, String> = emptyMap())

/**
 * Where a list may be: an address, a cloudstreamrepo:// or cs.repo link, or a CloudStream code (cutt.ly, or py.md with "!").
 * Where it is to be a SkyStream list ([sky]), a code is SkyStream's first (cutt.ly/sky-…), and skystream:// is an address.
 */
fun listAddresses(input: String, sky: Boolean = false): List<String> {
    val t = input.trim()
    if (t.isEmpty()) return emptyList()
    fun home(u: String) = Regex("^https?://(localhost|10\\.|127\\.|192\\.168\\.|172\\.(1[6-9]|2\\d|3[01])\\.|[^/]+\\.local[:/])").containsMatchIn(u)
    // A list is code the app runs: never over plain http, but for one's own network.
    fun safe(u: String) = (if ("://" in u) u else if (home("http://$u")) "http://$u" else "https://$u").let { if (it.startsWith("http://") && !home(it)) "https://" + it.removePrefix("http://") else it }
    // Mihon's and Tachiyomi's links to a list of manga extensions, and Aniyomi's (and its forks') to one of anime extensions.
    // LNReader's link to a list of its plugins.
    Regex("^lnreader://repo/add\\?url=(.+)$", RegexOption.IGNORE_CASE).find(t)?.let { m -> return listAddresses(m.groupValues[1].replace("%3A", ":").replace("%2F", "/")) }
    Regex("^(tachiyomi|mihon|aniyomi|animetail|anikku)://add-repo\\?url=(.+)$").find(t)?.let { m -> return listAddresses(m.groupValues[2].replace("%3A", ":").replace("%2F", "/")) }
    Regex("^skystream://(.+)$", RegexOption.IGNORE_CASE).find(t)?.let { m -> return listAddresses("https://" + m.groupValues[1].removePrefix("https://").removePrefix("http://")) }
    val link = Regex("^(cloudstreamrepo://|https?://cs\\.repo/\\??)").find(t)
    if (link != null) return listOf(safe(t.substring(link.range.last + 1)))
    if (Regex("^!?[A-Za-z0-9_-]+$").matches(t)) {
        fun short(c: String) = if (c.startsWith("!")) "https://py.md/${c.drop(1)}" else "https://cutt.ly/$c"
        // Codes mind their capitals; keyboards add one at the start.
        val own = listOf(short(t), short(t.lowercase()))
        return (if (sky && !t.startsWith("!")) listOf("https://cutt.ly/sky-$t", "https://cutt.ly/sky-${t.lowercase()}") + own else own).distinct()
    }
    // The old list of manga extensions, beside which the new one is.
    if (t.endsWith("/index.min.json")) return listOf(safe(t.removeSuffix("index.min.json") + "index.pb"), safe(t))
    return listOf(safe(t))
}

/** A list of Tachiyomi (Mihon) manga extensions, or of Aniyomi's anime ones (named alike), by its address. */
fun isMangaList(url: String) = url.substringBefore('?').let { it.endsWith(".pb") || it.endsWith("/index.min.json") }

@Serializable @Immutable
data class Title(
    val name: String, val url: String, val source: String, val poster: String? = null, val posterHeaders: Map<String, String>? = null,
    val type: String? = null, val year: Int? = null, val score: Double? = null, val quality: String? = null,
    /** "Dubbed", "Subbed" or both. */
    val dub: List<String>? = null,
) { val key get() = "$source|$url" }

/** CloudStream's names for how good a copy is, as short as it shows them. */
fun qualityTag(q: String?): String? = when (q) {
    null, "" -> null
    "FourK", "UHD" -> "4K"; "HD", "HQ" -> "HD"; "BlueRay" -> "BLURAY"; "WebRip" -> "WEB"; "HdCam" -> "HDCAM"
    "Cam", "CamRip", "Telesync", "Telecine", "WorkPrint" -> "CAM"
    else -> q.uppercase()
}
fun dubTag(dub: List<String>?): String? = listOfNotNull("DUB".takeIf { dub?.contains("Dubbed") == true }, "SUB".takeIf { dub?.contains("Subbed") == true }).joinToString(" · ").ifEmpty { null }

@Serializable @Immutable data class Row(val name: String, val items: List<Title>, val section: String? = null, val more: Boolean = false)

@Immutable data class Episode(val name: String?, val season: Int?, val number: Int?, val data: String, val poster: String?, val plot: String?, val dub: String?,
    val rating: Double? = null, val aired: String? = null, val minutes: Int? = null) {
    val label get() = name?.takeIf { it.isNotBlank() } ?: number?.let { tr("Episode {1}", it) } ?: tr("Play")
}

/** One of a title's cast; [id] is TMDB's, where the title is TMDB's; [voice], who speaks for [name] where that is a character. */
@Immutable data class Person(val name: String, val picture: String?, val role: String?, val id: String? = null, val voice: String? = null) {
    /** The one who played it. */
    val actor get() = voice ?: name
}

@Immutable data class Details(
    val title: Title, val plot: String?, val background: String?, val tags: List<String>, val minutes: Int?,
    val movieData: String?, val episodes: List<Episode>, val related: List<Title>, val cast: List<Person> = emptyList(),
    val status: String? = null, val airsNext: Boolean = false, val ids: Map<String, String> = emptyMap(),
    /** Who it is for, as its country rates it ("TV-MA", "M18", "PG-13"); its logo, the name as drawn for it. Where the source says. */
    val rating: String? = null, val logo: String? = null,
    /** Its trailers where its source names them: YouTube's pages, or videos' own addresses. */
    val trailers: List<String> = emptyList(),
    val tvMazeUrl: String? = null,
) {
    /** The source says it is over, and announces nothing more. */
    val ended get() = status == "Completed" && !airsNext
}

@Serializable @Immutable data class Stream(val name: String, val url: String, val quality: Int, val type: String, val headers: Map<String, String>, val drm: Boolean,
    /** A torrent's file, by its name, where the add-on says which. */ val file: String? = null,
    /** Its sound in files of their own, beside the picture (Aniyomi's audio tracks, CloudStream's audioTracks), asked with the same headers. */ val audio: List<AudioFile> = emptyList(),
    /** What gave it, as the list of streams is narrowed by: an add-on, a scraper, an extension's server; null where none says. */ val from: String? = null,
    val youtubeClient: String? = null)
@Serializable @Immutable data class AudioFile(val lang: String, val url: String)
/**
 * A name as a site wrote it for its own page: "English &nbsp; <i class="fa fa-check"></i> 5" becomes "English 5".
 * Tags go, the commonest entities are read, and spaces are tidied.
 */
fun plainLabel(s: String): String {
    if ('<' !in s && '&' !in s) return s.trim()
    val text = s.replace(Regex("<[^>]*>"), " ")
        .replace(Regex("&(nbsp|#160|#xa0);", RegexOption.IGNORE_CASE), " ")
        .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">")
        .replace(Regex("&#(\\d+);")) { m -> m.groupValues[1].toIntOrNull()?.takeIf { it in 32..0xFFFF }?.toChar()?.toString() ?: "" }
    return text.replace(Regex("\\s+"), " ").trim().ifEmpty { s.trim() }
}

@Serializable @Immutable data class Subtitle(val lang: String, val url: String, val headers: Map<String, String> = emptyMap(), val kind: String? = null, val note: String? = null,
    /** The stream it was given with, where an add-on says so: made for that file. */ val of: String? = null,
    /** Made for the stream about to play, as [forStream] judges: before the video's own tracks, which come before the rest. */ @kotlinx.serialization.Transient val near: Boolean = false)
@Immutable data class Streams(val links: List<Stream>, val subtitles: List<Subtitle>, /** There are others to look in, not asked yet. */ val more: Boolean = false,
    /** Where the person's own server says it was left (in its other apps); 0 for the start. */ val resumeMs: Long = 0)

@Serializable @Immutable
data class Progress(val title: Title, val data: String, val episode: String? = null, val positionMs: Long, val durationMs: Long, val at: Long,
    val season: Int? = null, val number: Int? = null, val art: String? = null,
    val caughtUp: Boolean = false, val newEpisode: Boolean = false, val statusKnown: Boolean = false, val checkedAt: Long = 0,
    /** A manga's page taller than the screen: how far down it (0 to 1) it was left. */
    val within: Float = 0f,
    /** The title's own wide picture (its page's background), beside [art], the episode's, which comes first where there is one. */
    val backdrop: String? = null)

@Serializable
data class Saved(
    val addons: List<Addon> = emptyList(), val nuvio: List<NuvioList> = emptyList(),
    val checkedAt: Long = 0,
    val repos: List<Repo> = emptyList(), val installed: List<Installed> = emptyList(), val currentSource: String? = null,
    val library: List<Title> = emptyList(), val history: List<Progress> = emptyList(),
    /** The person's own lists, besides My list. */
    val collections: List<OwnList> = emptyList(),
    /** How far into each episode, by title and episode: 1 is watched. */
    val marks: Map<String, Map<String, Float>> = emptyMap(),
    /** What was searched for, newest first. */
    val searches: List<String> = emptyList(),
    /** Sources known to have categories. */
    val categorised: Set<String> = emptySet(),
    /** Whose the list and history here are; the others' are in files of their own. */
    val profiles: List<Profile> = emptyList(), val profile: String = MAIN, val askProfile: Boolean = true,
    val prefs: Prefs = Prefs(), val keys: Keys = Keys(),
    /** Which title a person said this is, by title key: for its subtitles and skips. */
    val matches: Map<String, Match> = emptyMap(),
    /** The person's own media servers (Jellyfin, Emby, Plex, shares): each a source. Their passwords are kept apart. */
    val servers: List<MediaServer> = emptyList(),
    /** Live TV's playlists (.m3u), by address or kept from a file. */
    val playlists: List<Playlist> = emptyList(),
    /** The profile's music: liked songs, playlists, artists, played lately. */
    val music: MusicSaved = MusicSaved(),
    /** Lists of music sources added by address, and the sources turned on from them. */
    val musicLists: List<MusicList> = emptyList(), val musicPlugins: List<MusicPlugin> = emptyList(),
    /** This device's own name for what it counts of watching ([watched]): made here, never taken from a backup. */
    val here: String = "",
    /** How long each profile has watched, in milliseconds, by "profile|device": each device counts its own, so none overwrites another's. */
    val watched: Map<String, Long> = emptyMap(),
)
