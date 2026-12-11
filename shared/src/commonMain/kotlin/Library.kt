package com.cinexdr

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** What a person's own server is: one with a library of its own (Jellyfin, Emby, Plex), or files in folders (WebDAV, SMB) that the app reads itself. */
@Serializable enum class ServerKind(val word: String) {
    Jellyfin("Jellyfin"), Emby("Emby"), Plex("Plex"), WebDav("WebDAV"), Smb("Shared folder (SMB)"),
    /** A music server (Navidrome and the like): a source of Music's, not of films. */
    Subsonic("Subsonic");
    val label get() = if (this == Smb) tr(word) else word
    /** Its titles are what the app made of its files. */
    val files get() = this == WebDav || this == Smb
    val music get() = this == Subsonic
}

/**
 * A server of the person's, on this network or elsewhere. Its password or key is kept apart, as a secret of this device
 * ([MediaLibrary.secretOf]): what syncs and is backed up never carries it.
 */
@Serializable @Immutable
data class MediaServer(
    val id: String, val kind: ServerKind, val name: String, val address: String, val user: String = "",
    /** Jellyfin's and Emby's number for the person; Plex's machine. */ val userId: String? = null,
    /** The folder its videos are in, on a share. */ val path: String = "",
) { val sourceId get() = "$SERVER_PLUGIN/$name" }

const val SERVER_PLUGIN = "server"

/** What a server gives the app: rows for home, a search, a title's page and its streams. */
interface ServerShelf {
    suspend fun rows(): List<Row>
    suspend fun page(section: String, page: Int): Page
    suspend fun search(query: String): List<Title>
    suspend fun details(t: Title): Details
    suspend fun streams(data: String): Streams
    /** Told how far it was watched (to the end, or where it was left), where the server keeps that for its other apps. */
    suspend fun played(data: String, positionMs: Long, durationMs: Long) {}
}

class ServerError(message: String) : Exception(message)

/** The person's servers, each as a source; and what is asked of them. */
class MediaLibrary(private val platform: Platform, private val lookUp: suspend (String, Int?, Boolean) -> TmdbHit?, private val servers: () -> List<MediaServer>) {
    private val shelves = HashMap<String, Pair<String, ServerShelf>>()

    fun sources(): List<Source> = servers().filter { !it.kind.music }.map { s -> Source(s.name, SERVER_PLUGIN, null, true, emptyList(), null, listOf("Movie", "TvSeries"), server = s.id) }
    fun serverOf(source: Source) = servers().firstOrNull { it.id == source.server } ?: throw ServerError(tr("This server was removed"))

    suspend fun secretOf(s: MediaServer): String? = platform.secret("server-${s.id}")
    suspend fun keepSecret(s: MediaServer, secret: String?) { if (platform.secret("server-${s.id}") != secret) { platform.keepSecret("server-${s.id}", secret); onSecret("server-${s.id}") }; shelves.remove(s.id) }
    /** A server's password changed here: told to sync. */
    var onSecret: (String) -> Unit = {}

    /** Who this app is to a server: the same for as long as it is installed. */
    suspend fun device(): String = platform.secret("server-device") ?: secureRandom().let { r -> (1..20).map { "abcdefghijklmnopqrstuvwxyz0123456789"[r.nextInt(36)] }.joinToString("") }.also { platform.keepSecret("server-device", it) }

    suspend fun shelf(source: Source): ServerShelf = shelf(serverOf(source))
    suspend fun shelf(s: MediaServer): ServerShelf {
        val secret = secretOf(s).orEmpty()
        shelves[s.id]?.takeIf { it.first == secret + s.hashCode() }?.let { return it.second }
        val made: ServerShelf = when (s.kind) {
            ServerKind.Jellyfin, ServerKind.Emby -> JellyfinShelf(platform, s, secret, device())
            ServerKind.Plex -> PlexShelf(platform, s, secret, device())
            ServerKind.WebDav -> FileShelf(platform, s, WebDavFolders(platform, s.address, s.path, s.user, secret), lookUp)
            ServerKind.Smb -> FileShelf(platform, s, platform.share(s.address, s.path, s.user, secret) ?: throw ServerError(tr("This kind of server can't be read here yet")), lookUp)
            ServerKind.Subsonic -> throw ServerError(tr("This kind of server can't be read here yet"))
            else -> throw ServerError(tr("This kind of server can't be read here yet"))
        }
        shelves[s.id] = (secret + s.hashCode()) to made
        return made
    }
    /** Plex's pictures, ready for the titles kept from before. */
    suspend fun warm() { for (s in servers().filter { it.kind == ServerKind.Plex }) secretOf(s)?.let { PlexPictures.know(s.id, s.address.trimEnd('/'), it) } }
    /** A share's titles, read again from its folders; how many there are. */
    suspend fun scan(s: MediaServer, told: (Int) -> Unit = {}): Int = (shelf(s) as? FileShelf)?.scan(told) ?: 0
    /** All that a server has, for finding a title on it: those of shares at once, the others by a search. */
    suspend fun owned(name: String, year: Int?, ids: Map<String, String>): List<Pair<MediaServer, Title>> {
        val out = ArrayList<Pair<MediaServer, Title>>()
        for (s in servers()) {
            val shelf = runCatching { shelf(s) }.getOrNull() ?: continue
            val found = runCatching { kotlinx.coroutines.withTimeout(8000) { if (shelf is FileShelf) shelf.find(name, year, ids) else shelf.search(name).filter { sameTitle(it, name, year) } } }.getOrDefault(emptyList())
            found.firstOrNull()?.let { out += s to it }
        }
        return out
    }
}

/** Two names of the same title, as people write them: case, marks and "The" aside. */
fun sameName(a: String, b: String): Boolean {
    fun plain(x: String) = x.lowercase().replace("&", "and").replace(Regex("^the\\s+"), "").filter { it.isLetterOrDigit() }
    return plain(a).isNotEmpty() && plain(a) == plain(b)
}
fun sameTitle(t: Title, name: String, year: Int?) = sameName(t.name, name) && (year == null || t.year == null || kotlin.math.abs(t.year - year) <= 1)

internal fun JsonObject.jStr(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.jNum(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
internal fun JsonObject.jInt(k: String) = (this[k] as? JsonPrimitive)?.intOrNull ?: jNum(k)?.toInt()
internal fun JsonObject.jLong(k: String) = (this[k] as? JsonPrimitive)?.longOrNull
internal fun JsonObject.jObjs(k: String) = (this[k] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
internal fun JsonObject.jObj(k: String) = this[k] as? JsonObject

/** Letters as an address carries them. */
fun encodePart(x: String) = x.encodeToByteArray().joinToString("") { b -> val c = (b.toInt() and 0xff).toChar(); if (c < '\u0080' && (c.isLetterOrDigit() || c in "-_.~")) c.toString() else "%" + c.code.toString(16).uppercase().padStart(2, '0') }

/** An address as people type it: a scheme where there is none, no slash at the end. */
fun serverAddress(input: String, kind: ServerKind): String {
    val t = input.trim().trimEnd('/')
    if (t.isEmpty()) return t
    if (kind == ServerKind.Smb) return "smb://" + t.removePrefix("smb://").removePrefix("\\\\").replace('\\', '/').trimEnd('/')
    if ("://" in t) return t
    // A port of its own says which: Jellyfin's, Emby's and Plex's are plain http on a home network.
    return "http://$t" + when { Regex(":\\d+").containsMatchIn(t) -> ""; kind == ServerKind.Jellyfin || kind == ServerKind.Emby -> ":8096"; kind == ServerKind.Plex -> ":32400"; kind == ServerKind.Subsonic -> ":4533"; else -> "" }
}
