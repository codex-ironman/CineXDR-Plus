package com.cinexdr

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/*
 * Music sources from lists added by address, as LNReader's lists are for novels. A list is JSON:
 *   { "name": "…", "music": [ { "id": "…", "name": "…", "url": "source.js", "version": 1, "lang": "en", "icon": "…", "about": "…" } ] }
 * (a source's url may be relative to the list's). A source is a CommonJS script, run in an engine of its own per call
 * over nuvio.js (fetch and the rest) and music.js, whose exports answer, each as a promise or a value:
 *   home() → [ { name, tracks: [Song], items: [Item] } ]
 *   search(query) → { tracks, albums, artists, playlists, stations }
 *   page(item) → { item, tracks, about, year, albums, playlists, banner }
 *   stream(song) → { url, headers }
 *   lyrics(song) → an LRC or plain lines, or null (may be left out)
 * where a Song is { id, title, artist, artistId, album, albumId, art, ms, live, keepable, genre } and an Item is
 * { kind: "Album" | "Artist" | "Playlist" | "Genre" | "Stations", id, name, sub, art }. What is on a list is the list's
 * maker's to answer for: CineXDR+ carries none of them.
 */

@Serializable @Immutable data class MusicSourceInfo(val id: String, val name: String, val url: String, val version: Int = 0, val lang: String? = null, val icon: String? = null, val about: String? = null)
@Serializable @Immutable data class MusicList(val url: String, val name: String, val sources: List<MusicSourceInfo> = emptyList())
/** A source turned on: its file, and the list it came from. */
@Serializable @Immutable data class MusicPlugin(val info: MusicSourceInfo, val list: String, val path: String) { val id get() = "plugin:" + md5(list + "|" + info.id).take(12) }

object MusicLists {
    /** [text] as a music list at [url], or null where it isn't one. */
    fun parse(url: String, text: String): MusicList? {
        val o = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        val all = (o["music"] as? JsonArray) ?: return null
        val base = url.substringBefore('?').substringBeforeLast('/') + "/"
        val sources = all.mapNotNull { it as? JsonObject }.mapNotNull { s ->
            val id = s.musicText("id") ?: return@mapNotNull null; val at = s.musicText("url") ?: return@mapNotNull null
            MusicSourceInfo(id, s.musicText("name") ?: id, if ("://" in at) at else base + at.removePrefix("./"), s.jInt("version") ?: 0, s.musicText("lang"), s.musicText("icon"), s.musicText("about"))
        }.distinctBy { it.id }
        return MusicList(url, o.musicText("name") ?: url.substringAfter("://").substringBefore('/'), sources)
    }
}

/** Runs music sources' scripts: a few calls at once, each in an engine of its own ([Platform.sky]). */
class MusicPlugins(private val platform: Platform) {
    private var nuvioJs: String? = null; private var env: String? = null
    private val code = HashMap<String, String>()
    private val room = kotlinx.coroutines.sync.Semaphore(if (platform.lowMemory) 2 else 4)
    private val lock = Mutex()
    private val lax = Json { ignoreUnknownKeys = true; isLenient = true }

    fun forget(path: String) { code.remove(path) }
    private suspend fun codeOf(path: String): String = lock.withLock {
        code[path] ?: (platform.readBytes(path)?.decodeToString()?.takeIf { it.isNotBlank() } ?: throw MusicError(tr("Its extension is not installed"))).also { code[path] = it }
    }

    suspend fun call(path: String, id: String, fn: String, args: JsonArray, timeoutMs: Long = 45_000): JsonElement? {
        val js = codeOf(path)
        val nuvio = nuvioJs ?: com.cinexdr.res.Res.readBytes("files/nuvio.js").decodeToString().also { nuvioJs = it }
        val music = env ?: com.cinexdr.res.Res.readBytes("files/music.js").decodeToString().also { env = it }
        val setup = listOf(nuvio.replace("__NUVIO_SCRAPER_ID__", JsonPrimitive(id).toString()).replace("__NUVIO_SETTINGS__", "{}").replace("__NUVIO_TMDB_KEY__", "\"\""), music)
        val module = "globalThis.__music_module = { exports: {} };\n(function (module, exports) {\n$js\n}).call(globalThis, globalThis.__music_module, globalThis.__music_module.exports);"
        val text = room.withPermit { platform.sky(setup, module, "__music_call(${JsonPrimitive(fn)}, $args);", timeoutMs) }
        val o = runCatching { lax.parseToJsonElement(text).jsonObject }.getOrNull() ?: throw MusicError(tr("The source failed"))
        (o["error"] as? JsonPrimitive)?.contentOrNull?.let { throw MusicError(it.lineSequence().first().take(200)) }
        return o["value"]?.takeIf { it !is JsonNull }
    }
}

/** One source of a list, as Music asks of any source. */
class ScriptSource(private val runner: MusicPlugins, private val p: MusicPlugin) : MusicSource {
    override val id = p.id
    override val name = p.info.name
    private val lax = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

    private fun song(e: JsonElement?): Song? { val o = e as? JsonObject ?: return null; if (o.musicText("id") == null || o.musicText("title") == null) return null
        return runCatching { lax.decodeFromJsonElement(Song.serializer(), JsonObject(o + ("source" to JsonPrimitive(id)))) }.getOrNull() }
    private fun item(e: JsonElement?): MusicItem? { val o = e as? JsonObject ?: return null
        val kind = MusicKind.entries.firstOrNull { it.name.equals(o.musicText("kind"), true) } ?: return null
        return MusicItem(kind, o.musicText("id") ?: return null, o.musicText("name") ?: return null, id, o.musicText("sub"), o.musicText("art")) }
    private fun songs(e: JsonElement?) = (e as? JsonArray).orEmpty().mapNotNull(::song).distinctBy { it.key }
    private fun items(e: JsonElement?) = (e as? JsonArray).orEmpty().mapNotNull(::item).distinctBy { it.key }
    private fun songJson(s: Song) = Json.encodeToJsonElement(Song.serializer(), s)
    private suspend fun ask(fn: String, vararg args: JsonElement) = runner.call(p.path, p.info.id, fn, JsonArray(args.toList()))

    override suspend fun home() = (ask("home") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { r ->
        MusicShelf(r.musicText("name") ?: return@mapNotNull null, songs(r["tracks"]), items(r["items"]), (r["round"] as? JsonPrimitive)?.booleanOrNull == true).takeIf { it.tracks.isNotEmpty() || it.items.isNotEmpty() }
    }
    override suspend fun search(query: String): MusicFound {
        val o = ask("search", JsonPrimitive(query)) as? JsonObject ?: return MusicFound()
        return MusicFound(songs(o["tracks"]), items(o["albums"]), items(o["artists"]), items(o["playlists"]), songs(o["stations"]))
    }
    override suspend fun page(item: MusicItem): MusicPage {
        val o = ask("page", Json.encodeToJsonElement(MusicItem.serializer(), item)) as? JsonObject ?: throw MusicError(tr("The source failed"))
        return MusicPage(item(o["item"]) ?: item, songs(o["tracks"]), o.musicText("about"), o.jInt("year"), items(o["albums"]), items(o["playlists"]), o.musicText("banner"))
    }
    override suspend fun stream(t: Song): MusicStream {
        val o = ask("stream", songJson(t)) as? JsonObject ?: throw MusicError(tr("This song can't be played"))
        val headers = (o["headers"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap().orEmpty()
        return MusicStream(o.musicText("url") ?: throw MusicError(tr("This song can't be played")), headers)
    }
    override suspend fun keep(t: Song) = if (t.keepable) stream(t) else null
    override suspend fun lyrics(t: Song) = (ask("lyrics", songJson(t)) as? JsonPrimitive)?.contentOrNull
}
