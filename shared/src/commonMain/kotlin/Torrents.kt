package com.cinexdr

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

/** A stream that is a torrent: its url is a magnet (or a .torrent's address), made playable only as it is chosen. */
const val TORRENT = "TORRENT"
val Stream.torrent get() = type == TORRENT

/** A torrent server running on this device (TorrServer): where it answers, and the key it was started with. */
class TorrentServer(val url: String, val token: String)

/** The services that hold torrents for their members and hand them out as plain links. */
enum class Debrid(val label: String, val id: String) { RealDebrid("Real-Debrid", "rd"), AllDebrid("AllDebrid", "ad"), TorBox("TorBox", "torbox") }

private val lax = Json { ignoreUnknownKeys = true }
private fun JsonElement?.obj() = this as? JsonObject
private fun JsonElement?.list() = (this as? JsonArray).orEmpty()
private fun JsonElement?.str() = (this as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
private fun JsonElement?.long() = (this as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toLong()
private fun parse(text: String): JsonElement? = runCatching { lax.parseToJsonElement(text) }.getOrNull()
private fun enc(x: String) = x.encodeToByteArray().joinToString("") { b -> val c = (b.toInt() and 0xff).toChar(); if (c.code < 128 && (c.isLetterOrDigit() || c in "-_.~")) c.toString() else "%" + c.code.toString(16).uppercase().padStart(2, '0') }

/** Stremio's infoHash as a magnet: the trackers its "sources" name, and the file meant (fileIdx) as BEP 53's "so". */
fun magnetOf(hash: String, name: String?, sources: List<String>, file: Int?): String =
    "magnet:?xt=urn:btih:" + hash.lowercase() + (name?.let { "&dn=" + enc(it) } ?: "") +
        sources.filter { it.startsWith("tracker:") }.map { it.removePrefix("tracker:") }.distinct().joinToString("") { "&tr=" + enc(it) } +
        (file?.let { "&so=$it" } ?: "")

/** The file a magnet means, where it says: BEP 53's "so", or "index" as some CloudStream extensions write it (CineStream). */
fun soOf(magnet: String): Int? = Regex("[?&](?:so|index)=(\\d+)").find(magnet)?.groupValues?.get(1)?.toIntOrNull()
fun hashOf(magnet: String): String? = Regex("(?i)urn:btih:([a-z0-9]{32,40})").find(magnet)?.groupValues?.get(1)?.lowercase()

/** How many share it, where an add-on says ("👤 12", "Seeders: 12"): of two as good, the one more share starts sooner. */
fun seedsIn(words: String): Int = Regex("(?:👤|👥|[Ss]eed(?:er)?s?:?)\\s*(\\d+)").find(words)?.groupValues?.get(1)?.toIntOrNull() ?: 0

/** One of a torrent's files, as a service or the server lists it. */
class TorrentFile(val id: String, val path: String, val bytes: Long)
/**
 * Which of a torrent's files to play: the one the add-on named, else the one at the place it gave ([index], counted in the
 * torrent's own order); else, of a pack of episodes, the first; else the largest video that isn't a sample.
 */
fun pickFile(files: List<TorrentFile>, name: String?, index: Int?): TorrentFile? {
    if (files.isEmpty()) return null
    name?.lowercase()?.let { n -> files.firstOrNull { it.path.lowercase().substringAfterLast('/') == n }?.let { return it } }
    index?.let { i -> files.getOrNull(i)?.takeIf { isVideoFile(it.path) }?.let { return it } }
    val order = packOrder(files).map { it.value }
    order.filter { placeOfFile(it.path).second != null }.takeIf { it.size >= 2 }?.let { return it.first() }
    return order.maxByOrNull { it.bytes } ?: files.maxByOrNull { it.bytes }
}

/** Torrents made playable: through a debrid service where there is a key for one, else through this device's own server with peers. */
class Torrents(private val platform: Platform, private val keys: () -> Keys, private val peers: () -> Boolean) {
    /** What it is doing, for the player's waiting screen. */
    var doing by mutableStateOf<String?>(null); private set
    /** The torrent the server plays now; it is let go when another begins or the player closes. */
    private var playing by mutableStateOf<String?>(null)
    /** Its file that plays. */
    private var playingFile: TorrentFile? = null
    /** The files of the torrent made playable last, and the one of them chosen: a pack's other episodes, for the player to list. */
    var listed: Listed? = null; private set
    class Listed(val hash: String, val files: List<TorrentFile>, val chosen: TorrentFile)
    private fun list(s: Stream, files: List<TorrentFile>, chosen: TorrentFile?) { val h = hashOf(s.url); if (h != null && chosen != null) listed = Listed(h, files, chosen) }
    /** A torrent plays through this device's own server: there is something to tell of it ([stats]). */
    val live get() = playing != null

    val debrid: Pair<Debrid, String>? get() = keys().let { k -> listOf(Debrid.RealDebrid to k.rd, Debrid.AllDebrid to k.ad, Debrid.TorBox to k.torbox).firstOrNull { it.second.isNotEmpty() } }
    /** Peers are asked here: it is on, and this device runs a server. */
    val withPeers get() = peers() && platform.torrents
    /** Torrents can be played here, one way or another. */
    val can get() = debrid != null || withPeers

    /** A torrent [s] as a stream the player opens. Throws [EngineError] with what went wrong. */
    suspend fun playable(s: Stream): Stream {
        if (!s.torrent) return s
        listed = null
        try {
            val d = debrid
            val magnet = s.url.startsWith("magnet:")
            if (d != null && magnet) {
                doing = tr("Asking {1}", d.first.label)
                val url = try { withTimeout(45_000) { viaDebrid(d.first, d.second, s) } } catch (e: TimeoutCancellationException) { null }
                if (url != null) return s.copy(url = url, type = typeOf(url), headers = emptyMap())
                if (!withPeers) throw EngineError(tr("{1} doesn't have this one ready. Try another", d.first.label))
            }
            if (!withPeers) throw EngineError(if (platform.torrents) tr("Torrents are off. Turn them on in Settings, under Services and keys") else tr("This device plays torrents only through a debrid service"))
            doing = tr("Finding peers")
            return viaServer(s)
        } finally { doing = null }
    }

    /** [s] can be downloaded: not a torrent, or a magnet a debrid service hands over as a link (peers are asked only while one plays). */
    fun saveable(s: Stream) = !s.torrent || debrid != null && s.url.startsWith("magnet:")
    /** Why a torrent isn't downloaded here. */
    fun unsaveable() = tr("Torrents are downloaded only through a debrid service. Add one in Settings, under Services and keys")
    /** A torrent [s] as a link to download, through the debrid service. Throws [EngineError] with what went wrong. */
    suspend fun forSaving(s: Stream): Stream {
        if (!s.torrent) return s
        val d = debrid?.takeIf { s.url.startsWith("magnet:") } ?: throw EngineError(unsaveable())
        val url = try { withTimeout(45_000) { viaDebrid(d.first, d.second, s) } } catch (e: TimeoutCancellationException) { null }
        return s.copy(url = url ?: throw EngineError(tr("{1} doesn't have this one ready. Try another", d.first.label)), type = typeOf(url), headers = emptyMap())
    }

    private fun typeOf(url: String) = url.substringBefore('?').lowercase().let { if (it.endsWith(".m3u8")) "M3U8" else "VIDEO" }

    private suspend fun viaServer(s: Stream): Stream {
        val server = platform.torrentServer() ?: throw EngineError(tr("The torrent server didn't start"))
        val head = mapOf("X-TorrServer-Token" to server.token, "Content-Type" to "application/json")
        // It answers once it knows the torrent's files, and peers have to be found for that: longer than a request is waited for.
        // A magnet's torrent is then asked after by its hash until they are known.
        val a = try { platform.send("${server.url}/torrents", head, buildJsonObject { put("action", "add"); put("link", s.url) }.toString()) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        if (a != null && !a.ok) throw EngineError(tr("The torrent server couldn't open this torrent ({1})", a.code))
        var o = a?.let { parse(it.text).obj() }
        val hash = o?.get("hash").str() ?: hashOf(s.url) ?: throw EngineError(tr("The torrent server couldn't open this torrent ({1})", a?.code ?: 0))
        val until = platform.now() + 90_000
        while (o?.get("file_stats").list().isEmpty()) {
            if (platform.now() > until) { drop(server, hash); throw EngineError(tr("No peers answered for this torrent. Try another")) }
            delay(1000)
            o = try { parse(platform.send("${server.url}/torrents", head, buildJsonObject { put("action", "get"); put("hash", hash) }.toString()).text).obj() } catch (e: CancellationException) { throw e } catch (_: Throwable) { o }
        }
        val files = o!!["file_stats"].list().mapNotNull { f -> f.obj()?.let { TorrentFile(it["id"].long()?.toString() ?: "0", it["path"].str() ?: return@mapNotNull null, it["length"].long() ?: 0) } }
        // The server counts its files from 0 or 1, as it was built: the place in its list is what the add-on means.
        val file = pickFile(files, s.file, soOf(s.url)) ?: throw EngineError(tr("This torrent has nothing to play"))
        playing?.takeIf { it != hash }?.let { old -> drop(server, old) }
        playing = hash; playingFile = file
        listed = Listed(hash, files, file)
        val url = "${server.url}/stream/${enc(file.path.substringAfterLast('/'))}?link=$hash&index=${file.id}&play"
        // The server says nothing, not even that it heard, until the file's first piece is in: from a few seconds to half a
        // minute. A player stops waiting long before (Android's after 8 s) and asks again, or gives up on it. So the start
        // is fetched here, with how many share it said meanwhile, and the player opens what is already there.
        coroutineScope {
            val told = launch { while (true) { delay(1500); peersOf(server, hash)?.let { doing = if (it > 0) tr("Getting the start from {1} peers", it) else tr("Finding peers") } } }
            try { if (!fetched(server, url, 0, 65_535, platform.now() + 60_000)) { drop(server, hash); playing = null; throw EngineError(tr("This torrent is too slow. Try another")) } }
            finally { told.cancel() }
        }
        // Android's player reads a film's index (at the end of an .mkv, often of an .mp4) before its first picture: asked for
        // now, it comes while the player reads the start.
        ending?.cancel()
        if (file.bytes > 4L shl 20) ending = warming.launch { fetched(server, url, file.bytes - (1L shl 20), file.bytes - 1, platform.now() + 60_000) }
        return s.copy(url = url, type = "VIDEO", headers = emptyMap())
    }

    private val warming = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var ending: Job? = null
    /** Whether the bytes [from] to [to] of [url] were there before [until]: each ask may time out on its own, and is asked again. */
    private suspend fun fetched(server: TorrentServer, url: String, from: Long, to: Long, until: Long): Boolean {
        while (platform.now() < until) {
            val a = try { platform.send(url, mapOf("X-TorrServer-Token" to server.token, "Range" to "bytes=$from-$to"), null, "GET") } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
            // Any answer but the server's own failure: the player is told the rest.
            if (a != null && a.code !in 500..599) return true
            delay(300)
        }
        return false
    }
    private suspend fun peersOf(server: TorrentServer, hash: String): Int? = try {
        parse(platform.send("${server.url}/torrents", mapOf("X-TorrServer-Token" to server.token, "Content-Type" to "application/json"), buildJsonObject { put("action", "get"); put("hash", hash) }.toString()).text).obj()?.get("active_peers").long()?.toInt()
    } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }

    /** How the torrent that plays is doing, from the server; null when none plays through it, or it doesn't answer. */
    suspend fun stats(): TorrentStats? {
        val hash = playing ?: return null; val file = playingFile ?: return null
        if (!platform.torrents) return null
        return try {
            val server = platform.torrentServer() ?: return null
            val head = mapOf("X-TorrServer-Token" to server.token, "Content-Type" to "application/json")
            fun ask(path: String) = buildJsonObject { put("action", "get"); put("hash", hash) }.toString().let { path to it }
            val (t, c) = coroutineScope {
                val t = async { ask("torrents").let { (p, b) -> parse(platform.send("${server.url}/$p", head, b).text).obj() } }
                val c = async { ask("cache").let { (p, b) -> runCatching { parse(platform.send("${server.url}/$p", head, b).text).obj() }.getOrNull() } }
                t.await() to c.await()
            }
            if (t == null || playing != hash) null else statsOf(t, c, file.bytes)
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
    }

    private suspend fun drop(server: TorrentServer, hash: String) {
        runCatching { platform.send("${server.url}/torrents", mapOf("X-TorrServer-Token" to server.token, "Content-Type" to "application/json"), buildJsonObject { put("action", "drop"); put("hash", hash) }.toString()) }
    }
    /** The player closed: the torrent stops downloading and sharing. */
    suspend fun letGo() {
        ending?.cancel()
        val hash = playing ?: return
        playing = null; playingFile = null
        // The server keeps a torrent while the player still reads it, and the player lets go a moment after it closes: asked again.
        if (platform.torrents) try { platform.torrentServer()?.let { for (wait in listOf(0L, 2_000L, 6_000L)) { delay(wait); if (playing == hash) return; drop(it, hash) } } } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
    }

    // ---- Debrid services. Each takes the magnet, has the file chosen, and hands back a link once it holds it; one it would first have to fetch is not waited for.

    private suspend fun viaDebrid(d: Debrid, key: String, s: Stream): String? = when (d) {
        Debrid.RealDebrid -> realDebrid(key, s)
        Debrid.AllDebrid -> allDebrid(key, s)
        Debrid.TorBox -> torBox(key, s)
    }
    private val form = "application/x-www-form-urlencoded"
    private suspend fun ask(url: String, key: String, body: String? = null, method: String? = null, type: String = form): JsonElement? {
        val a = platform.send(url, mapOf("Authorization" to "Bearer $key", "Accept" to "application/json") + (if (body != null) mapOf("Content-Type" to type) else emptyMap()), body, method)
        if (a.code == 401 || a.code == 403) throw EngineError(tr("That key wasn't accepted"))
        return parse(a.text)
    }

    private val rd = "https://api.real-debrid.com/rest/1.0"
    private suspend fun realDebrid(key: String, s: Stream): String? {
        val id = ask("$rd/torrents/addMagnet", key, "magnet=" + enc(s.url)).obj()?.get("id").str() ?: throw EngineError(tr("{1} didn't take this torrent", "Real-Debrid"))
        var done = false
        try {
            val files = ask("$rd/torrents/info/$id", key).obj()?.get("files").list().mapNotNull { f -> f.obj()?.let { TorrentFile(it["id"].str() ?: return@mapNotNull null, it["path"].str() ?: "", it["bytes"].long() ?: 0) } }
            val file = pickFile(files, s.file, soOf(s.url))
            list(s, files, file)
            ask("$rd/torrents/selectFiles/$id", key, "files=" + (file?.id ?: "all"))
            repeat(8) { i ->
                if (i > 0) delay(1500)
                val o = ask("$rd/torrents/info/$id", key).obj()
                when (o?.get("status").str()) {
                    "downloaded" -> {
                        val link = o!!["links"].list().firstOrNull().str() ?: return null
                        done = true
                        return ask("$rd/unrestrict/link", key, "link=" + enc(link)).obj()?.get("download").str()
                    }
                    "magnet_error", "error", "virus", "dead" -> throw EngineError(tr("{1} couldn't fetch this torrent", "Real-Debrid"))
                }
            }
            return null
        } finally { if (!done) withContext(NonCancellable) { runCatching { platform.send("$rd/torrents/delete/$id", mapOf("Authorization" to "Bearer $key"), null, "DELETE") } } }
    }

    private val ad = "https://api.alldebrid.com"
    private suspend fun allDebrid(key: String, s: Stream): String? {
        fun data(e: JsonElement?): JsonObject? = e.obj()?.let { o -> if (o["status"].str() == "success") o["data"].obj() else throw EngineError(o["error"].obj()?.get("message").str() ?: tr("{1} didn't take this torrent", "AllDebrid")) }
        val m = data(ask("$ad/v4/magnet/upload?agent=streamlah", key, "magnets[]=" + enc(s.url)))?.get("magnets").list().firstOrNull().obj() ?: return null
        val id = m["id"].str() ?: return null
        var ready = (m["ready"] as? JsonPrimitive)?.booleanOrNull == true
        var done = false
        try {
            repeat(6) { i -> if (!ready) { if (i > 0) delay(1500); ready = data(ask("$ad/v4.1/magnet/status?agent=streamlah", key, "id=$id"))?.get("magnets")?.let { it.obj() ?: it.list().firstOrNull().obj() }?.get("statusCode").long() == 4L } }
            if (!ready) return null
            val files = ArrayList<Pair<TorrentFile, String>>()
            fun walk(nodes: List<JsonElement>, at: String) { for (n in nodes) { val o = n.obj() ?: continue; val name = o["n"].str() ?: continue
                if ("e" in o) walk(o["e"].list(), "$at$name/") else o["l"].str()?.let { files += TorrentFile("${files.size}", at + name, o["s"].long() ?: 0) to it } } }
            walk(data(ask("$ad/v4/magnet/files?agent=streamlah", key, "id[]=$id"))?.get("magnets").list().firstOrNull().obj()?.get("files").list(), "")
            val file = pickFile(files.map { it.first }, s.file, soOf(s.url)) ?: return null
            list(s, files.map { it.first }, file)
            val link = files.first { it.first === file }.second
            return data(ask("$ad/v4/link/unlock?agent=streamlah", key, "link=" + enc(link)))?.get("link").str()?.also { done = true }
        } finally { if (!done && !ready) withContext(NonCancellable) { runCatching { ask("$ad/v4/magnet/delete?agent=streamlah", key, "id=$id") } } }
    }

    private val tb = "https://api.torbox.app/v1/api"
    private suspend fun torBox(key: String, s: Stream): String? {
        val bound = "streamlah" + platform.now()
        val body = "--$bound\r\nContent-Disposition: form-data; name=\"magnet\"\r\n\r\n${s.url}\r\n--$bound\r\nContent-Disposition: form-data; name=\"add_only_if_cached\"\r\n\r\ntrue\r\n--$bound--\r\n"
        val made = ask("$tb/torrents/createtorrent", key, body, type = "multipart/form-data; boundary=$bound").obj()
        val id = made?.get("data").obj()?.get("torrent_id").str() ?: return null
        repeat(6) { i ->
            if (i > 0) delay(1500)
            val o = ask("$tb/torrents/mylist?id=$id&bypass_cache=true", key).obj()?.get("data").obj()
            if (o?.get("download_present")?.let { (it as? JsonPrimitive)?.booleanOrNull } == true) {
                val files = o["files"].list().mapNotNull { f -> f.obj()?.let { TorrentFile(it["id"].str() ?: return@mapNotNull null, it["name"].str() ?: "", it["size"].long() ?: 0) } }
                val file = pickFile(files, s.file, soOf(s.url)) ?: return null
                list(s, files, file)
                return ask("$tb/torrents/requestdl?token=${enc(key)}&torrent_id=$id&file_id=${file.id}", key).obj()?.get("data").str()
            }
        }
        return null
    }

    /** Null is well; otherwise what is wrong with the key. */
    suspend fun check(d: Debrid, key: String): String? = try {
        withTimeout(15_000) {
            val a = when (d) {
                Debrid.RealDebrid -> platform.send("$rd/user", mapOf("Authorization" to "Bearer $key"), null)
                Debrid.AllDebrid -> platform.send("$ad/v4/user?agent=streamlah", mapOf("Authorization" to "Bearer $key"), null)
                Debrid.TorBox -> platform.send("$tb/user/me", mapOf("Authorization" to "Bearer $key"), null)
            }
            val o = parse(a.text).obj()
            val ok = a.ok && when (d) { Debrid.RealDebrid -> o?.get("username") != null; Debrid.AllDebrid -> o?.get("status").str() == "success"; Debrid.TorBox -> (o?.get("success") as? JsonPrimitive)?.booleanOrNull == true }
            if (ok) null else tr("That key wasn't accepted ({1})", a.code)
        }
    } catch (x: TimeoutCancellationException) { tr("It didn't answer") } catch (x: CancellationException) { throw x } catch (_: Throwable) { tr("It didn't answer") }
}

/** What a torrent is doing as it plays, by the server's own word. */
enum class TorrentStage(val word: String) {
    Details("Finding peers"), Starting("Getting the start"), Working("Downloading"), Waiting("Waiting for peers"), Done("All downloaded"), Stopped("Stopped");
    val label get() = tr(word)
}

/**
 * The torrent that plays: bytes a second coming in, the seeds and all the peers it is joined to, what of its file is here of
 * how large it is, and how much of what the server reads ahead of the player is in ([buffer], 0-100; -1 where it doesn't say).
 */
@androidx.compose.runtime.Immutable
class TorrentStats(val speed: Long, val seeds: Int, val peers: Int, val got: Long, val size: Long, val buffer: Int, val stage: TorrentStage) {
    val part get() = if (size > 0) (got.toFloat() / size).coerceIn(0f, 1f) else 0f
}

/** TorrServer's answers about one torrent ([t]) and its cache ([c]), for its file of [size] bytes. */
fun statsOf(t: JsonObject, c: JsonObject?, size: Long): TorrentStats {
    val speed = t["download_speed"].long() ?: 0
    val seeds = t["connected_seeders"].long()?.toInt() ?: 0; val peers = t["active_peers"].long()?.toInt() ?: 0
    // All that came of use since it was added: what is in its cache (loaded_size) goes down as old pieces are let go.
    val got = (t["bytes_read_useful_data"].long() ?: t["loaded_size"].long() ?: 0).coerceAtMost(size.takeIf { it > 0 } ?: Long.MAX_VALUE)
    // Of the pieces from where the player reads to the end of what is read ahead, the share already in.
    val buffer = c?.let { o ->
        val r = o["Readers"].list().firstOrNull().obj() ?: return@let null
        val at = r["Reader"].long() ?: return@let null; val end = r["End"].long() ?: return@let null
        if (end < at) return@let null
        val pieces = o["Pieces"].obj().orEmpty()
        val done = (at..end).count { pieces[it.toString()].obj()?.get("Completed")?.let { b -> (b as? JsonPrimitive)?.booleanOrNull } == true }
        done * 100 / (end - at + 1).toInt()
    } ?: -1
    val stage = when {
        size > 0 && got >= size -> TorrentStage.Done
        else -> when (t["stat"].long()?.toInt()) {
            0, 1 -> TorrentStage.Details
            2 -> TorrentStage.Starting
            3 -> if (peers == 0 && speed < 1024) TorrentStage.Waiting else TorrentStage.Working
            4 -> TorrentStage.Stopped
            else -> TorrentStage.Working
        }
    }
    return TorrentStats(speed, seeds, peers, got, size, buffer, stage)
}
