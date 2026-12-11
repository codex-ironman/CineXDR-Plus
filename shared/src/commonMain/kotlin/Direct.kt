package com.cinexdr

import kotlinx.serialization.json.*

/** What plays with no source: an address or a file of the person's, picked, typed or handed over by another app. */
const val DIRECT = "direct/Link"

/** The kind of stream an address is, by its end. */
fun streamKindOf(url: String): String {
    val path = url.substringBefore('?').substringBefore('#').lowercase()
    return when { path.endsWith(".m3u8") || path.endsWith(".m3u") -> "M3U8"; path.endsWith(".mpd") -> "DASH"; else -> "VIDEO" }
}

/** A name for an address or file: its last part, read, without what it ends in. */
fun nameOfAddress(url: String): String {
    val last = url.substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')
    val read = runCatching { decodeAddress(last) }.getOrDefault(last)
    return read.substringBeforeLast('.').ifBlank { read }.ifBlank { url.substringAfter("://").substringBefore('/') }.take(80)
}

/** %20 and the like, read. */
fun decodeAddress(x: String): String {
    val out = ArrayList<Byte>(); var i = 0
    while (i < x.length) {
        val c = x[i]
        val hex = if (c == '%' && i + 2 < x.length) x.substring(i + 1, i + 3).toIntOrNull(16) else null
        if (hex != null) { out += hex.toByte(); i += 3 } else { out += c.toString().encodeToByteArray().toList(); i++ }
    }
    return out.toByteArray().decodeToString()
}

/** What videos' files end in. */
val playableEnds = setOf("mp4", "mkv", "webm", "avi", "mov", "m4v", "ts", "m2ts", "wmv", "flv", "3gp", "mpg", "mpeg", "m3u8", "mpd", "iso", "vob", "ogv", "rmvb")

/** Addresses the app plays when another app hands them over, rather than links it knows. */
fun isPlayable(link: String): Boolean {
    val t = link.trim(); val scheme = t.substringBefore("://", "").lowercase()
    if (t.startsWith("magnet:?", true)) return true
    if (scheme == "content" || scheme == "file") return true
    if (scheme != "http" && scheme != "https") return false
    val path = t.substringBefore('?').substringBefore('#').lowercase()
    return path.substringAfterLast('/').substringAfterLast('.', "") in playableEnds
}

/** An episode's data: the address alone, or with the page it was found on and what else its server is to be asked with ([file]: a torrent's file, by its name). */
fun directData(url: String, referer: String?, headers: Map<String, String> = emptyMap(), kind: String? = null, file: String? = null): String =
    if (referer.isNullOrBlank() && headers.isEmpty() && kind == null && file == null) url else buildJsonObject {
        put("url", url); if (!referer.isNullOrBlank()) put("referer", referer.trim()); if (kind != null) put("kind", kind); if (file != null) put("file", file)
        if (headers.isNotEmpty()) put("headers", buildJsonObject { headers.forEach { (k, v) -> put(k, v) } })
    }.toString()

fun directTitle(url: String, name: String?): Title = Title(name?.trim()?.takeIf { it.isNotEmpty() } ?: (if (url.startsWith("magnet:", true)) nameOfMagnet(url) ?: tr("Torrent") else nameOfAddress(url)), url, DIRECT, type = "Movie")

fun directStreams(data: String): Streams {
    val o = if (data.startsWith("{")) runCatching { Json.parseToJsonElement(data).jsonObject }.getOrNull() else null
    val url = (o?.get("url") as? JsonPrimitive)?.contentOrNull ?: data
    val referer = (o?.get("referer") as? JsonPrimitive)?.contentOrNull
    val kind = (o?.get("kind") as? JsonPrimitive)?.contentOrNull ?: streamKindOf(url)
    val file = (o?.get("file") as? JsonPrimitive)?.contentOrNull
    val headers = (o?.get("headers") as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap().orEmpty()
    // A magnet plays as the torrents of sources do: through a debrid service, or this device's torrent server.
    if (url.startsWith("magnet:", true)) return Streams(listOf(Stream(file ?: nameOfMagnet(url) ?: tr("Torrent"), url, 0, TORRENT, emptyMap(), false, file)), emptyList())
    return Streams(listOf(Stream(nameOfAddress(url), url, 0, kind, headers + (if (referer != null) mapOf("Referer" to referer) else emptyMap()), false)), emptyList())
}

/** The address an episode's data plays. */
fun directUrl(data: String): String =
    if (data.startsWith("{")) runCatching { (Json.parseToJsonElement(data).jsonObject["url"] as? JsonPrimitive)?.contentOrNull }.getOrNull() ?: data else data

/**
 * A .torrent file to play, as its magnet; null with the reason told where it isn't one. A pack of episodes opens on the first,
 * or on the one left off at, with the others in the player's list of episodes.
 */
fun playTorrentFile(store: Store, bytes: ByteArray, name: String?): Screen? {
    val magnet = magnetOfTorrent(bytes) ?: run { store.notice = tr("That isn't a torrent file"); return null }
    val list = torrentEpisodes(magnet, filesOfTorrent(bytes))
    if (list.isEmpty()) return playDirect(store, magnet, nameOfMagnet(magnet) ?: name)
    val t = directTitle(magnet, nameOfMagnet(magnet) ?: name)
    val p = store.progress(t)
    val at = p?.let { p -> list.indexOfFirst { it.data == p.data }.takeIf { it >= 0 } ?: list.indexOfFirst { it.number != null && it.number == p.number && it.season == p.season } } ?: -1
    return Screen.Play(t, list, at.coerceAtLeast(0), if (at >= 0) p!!.positionMs else 0)
}

/** To play at once, from where it was left: a torrent's, in the episode of it watched last. */
fun playDirect(store: Store, url: String, name: String?, referer: String? = null): Screen {
    val t = directTitle(url, name); val data = directData(url, referer)
    val p = store.progress(t)
    val torrent = url.startsWith("magnet:", true) && p != null && p.data != data && hashOf(directUrl(p.data))?.let { it == hashOf(url) } == true
    if (torrent) return Screen.Play(t, listOf(Episode(p!!.episode, p.season, p.number, p.data, null, null, null)), 0, p.positionMs)
    return Screen.Play(t, listOf(Episode(t.name, null, null, data, null, null, null)), 0, p?.takeIf { it.data == data }?.positionMs ?: 0)
}

/**
 * A torrent of [s] opened, a pack of episodes as one: the others join the player's list, the one that plays where it falls in
 * it (as it is, so it doesn't start again). Only for what plays without a source, and only once.
 */
fun unpack(s: Screen.Play, magnet: String, l: Torrents.Listed) {
    if (s.title.source != DIRECT || s.episodes.size != 1 || hashOf(magnet) != l.hash) return
    val list = torrentEpisodes(magnet, l.files)
    val order = packOrder(l.files)
    val here = order.indexOfFirst { it.value.path == l.chosen.path }
    if (list.size < 2 || here < 0) return
    val now = s.episodes[0]
    androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { s.episodes = list.toMutableList().also { it[here] = it[here].copy(data = now.data) }; s.index = here }
}
