package com.cinexdr

/** SHA-1 of bytes, as hex. */
expect fun sha1Of(bytes: ByteArray): String

/** A .torrent read: what it holds at its top, and where its "info" is written (its hash is of those bytes). */
private class Bencoded(val top: Map<String, Any?>, val info: ByteArray)

private fun bencoded(bytes: ByteArray): Bencoded? = runCatching {
    var at = 0
    var infoFrom = -1; var infoTo = -1
    fun int(end: Char): Long { val start = at; while (bytes[at].toInt().toChar() != end) at++; return bytes.decodeToString(start, at++).toLong() }
    // Reads one value; [key] is the dictionary key it is under at the top, where "info" is marked.
    fun value(depth: Int, key: String?): Any? {
        val c = bytes[at].toInt().toChar()
        val from = at
        val v: Any? = when {
            c == 'i' -> { at++; int('e') }
            c == 'l' -> { at++; val l = ArrayList<Any?>(); while (bytes[at].toInt().toChar() != 'e') l += value(depth + 1, null); at++; l }
            c == 'd' -> { at++; val m = LinkedHashMap<String, Any?>(); while (bytes[at].toInt().toChar() != 'e') { val k = (value(depth + 1, null) as ByteArray).decodeToString(); m[k] = value(depth + 1, if (depth == 0) k else null) }; at++; m }
            c.isDigit() -> { val n = int(':').toInt(); val s = bytes.copyOfRange(at, at + n); at += n; s }
            else -> error("not bencode")
        }
        if (key == "info" && depth == 1) { infoFrom = from; infoTo = at }
        return v
    }
    @Suppress("UNCHECKED_CAST") val top = value(0, null) as Map<String, Any?>
    if (infoFrom < 0) null else Bencoded(top, bytes.copyOfRange(infoFrom, infoTo))
}.getOrNull()

/**
 * A .torrent file as a magnet: its info hash (SHA-1 of its "info" as it is written), its name, and its trackers.
 * Debrid services and TorrServer then get the rest from peers, as for any magnet. Null for what isn't a torrent.
 */
fun magnetOfTorrent(bytes: ByteArray): String? {
    val b = bencoded(bytes) ?: return null
    val top = b.top
    val hash = sha1Of(b.info)
    @Suppress("UNCHECKED_CAST") val info = top["info"] as? Map<String, Any?>
    val name = ((info?.get("name.utf-8") ?: info?.get("name")) as? ByteArray)?.decodeToString()
    val trackers = (listOfNotNull(top["announce"] as? ByteArray) + (top["announce-list"] as? List<*>).orEmpty().flatMap { (it as? List<*>).orEmpty() }.filterIsInstance<ByteArray>())
        .map { it.decodeToString() }.filter { it.startsWith("http") || it.startsWith("udp") }.distinct().take(20)
    return "magnet:?xt=urn:btih:$hash" + (name?.let { "&dn=" + encodePart(it) } ?: "") + trackers.joinToString("") { "&tr=" + encodePart(it) }
}

/** A .torrent's files, in its own order (the place a magnet's "so" counts), each under the torrent's name as TorrServer lists them. */
fun filesOfTorrent(bytes: ByteArray): List<TorrentFile> {
    @Suppress("UNCHECKED_CAST") val info = bencoded(bytes)?.top?.get("info") as? Map<String, Any?> ?: return emptyList()
    val name = ((info["name.utf-8"] ?: info["name"]) as? ByteArray)?.decodeToString().orEmpty()
    val files = info["files"] as? List<*> ?: return listOf(TorrentFile("0", name, info["length"] as? Long ?: 0))
    return files.mapIndexedNotNull { i, f ->
        @Suppress("UNCHECKED_CAST") val m = f as? Map<String, Any?> ?: return@mapIndexedNotNull null
        val parts = ((m["path.utf-8"] ?: m["path"]) as? List<*>).orEmpty().filterIsInstance<ByteArray>().map { it.decodeToString() }
        if (parts.isEmpty()) null else TorrentFile("$i", (listOf(name).filter { it.isNotEmpty() } + parts).joinToString("/"), m["length"] as? Long ?: 0)
    }
}

private val fullPlace = Regex("(?i)(?<![a-z0-9])s(\\d{1,2})[ ._-]?e(\\d{1,4})(?![0-9])")
private val crossPlace = Regex("(?i)(?<![a-z0-9])(\\d{1,2})x(\\d{2,3})(?![0-9])")
private val seasonWord = Regex("(?i)(?:season|series|saison|staffel|temporada|stagione|сезон)[ ._-]*(\\d{1,2})(?![0-9])|(?<![a-z0-9])s(\\d{1,2})(?![0-9a-z])|第(\\d{1,2})季")
private val episodeWord = Regex("(?i)(?:(?<![a-z])(?:episode|ep|e)[ ._-]?(\\d{1,4})(?![0-9])|第(\\d{1,4})[集话話]|(?<![0-9])[ _]-[ _](\\d{1,4})(?:v\\d)?(?=[ _.\\[(]|$)|^(\\d{1,3})(?=[ ._-]))")
private fun MatchResult.n() = groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.toIntOrNull()

/** The season a title's own name says it is ("Moving Season 2", "S2", "第2季"); null where it says none. */
fun seasonInName(name: String): Int? =
    Regex("(?i)(?:season|saison|staffel|temporada|stagione|сезон)[ ._-]*(\\d{1,2})(?![0-9])|(?<![a-z0-9])s(\\d{1,2})(?![0-9a-z])|第(\\d{1,2})季|(\\d{1,2})(?:st|nd|rd|th) season").find(name)?.n()

/** What show a pack's name says it holds, and its year where it gives one: the words before its seasons, year or tags. */
fun showOfPack(pack: String): Pair<String, Int?> {
    val words = pack.replace('.', ' ').replace('_', ' ').replace(Regex("\\[[^]]*]"), " ").trim()
    val year = Regex("(?<![0-9])(19|20)\\d{2}(?![0-9])").find(words)?.value?.toInt()
    val cut = Regex("(?i)(?<![a-z0-9])(s\\d{1,2}|season|complete|series|(19|20)\\d{2}|\\d{3,4}p|web|bluray|blu-ray|hdtv|dvdrip|x26[45]|hevc)(?![a-z])|\\(").find(words)?.range?.first ?: words.length
    return words.substring(0, cut).trim(' ', '-') to year
}

/** Where a pack's file falls: its season and episode, as its name says (or its folder, for the season); null where it doesn't. */
fun placeOfFile(path: String): Pair<Int?, Int?> {
    val name = path.substringAfterLast('/').substringBeforeLast('.')
    fullPlace.find(name)?.let { return it.groupValues[1].toInt() to it.groupValues[2].toInt() }
    crossPlace.find(name)?.let { return it.groupValues[1].toInt() to it.groupValues[2].toInt() }
    val folders = path.substringBeforeLast('/', "").split('/').reversed()
    val season = seasonWord.find(name)?.n() ?: folders.firstNotNullOfOrNull { seasonWord.find(it)?.n() }
    return season to episodeWord.find(name)?.n()
}

/** Names with their numbers read as numbers: "2" before "10". */
private fun natural(a: String, b: String): Int {
    val x = Regex("\\d+|\\D+").findAll(a.lowercase()).map { it.value }.toList(); val y = Regex("\\d+|\\D+").findAll(b.lowercase()).map { it.value }.toList()
    for (i in 0 until minOf(x.size, y.size)) {
        val p = x[i]; val q = y[i]
        val c = if (p[0].isDigit() && q[0].isDigit()) p.trimStart('0').length.compareTo(q.trimStart('0').length).takeIf { it != 0 } ?: p.trimStart('0').compareTo(q.trimStart('0')) else p.compareTo(q)
        if (c != 0) return c
    }
    return x.size.compareTo(y.size)
}

private val videoEnds = listOf(".mkv", ".mp4", ".avi", ".mov", ".m4v", ".ts", ".webm", ".m2ts", ".wmv")
fun isVideoFile(path: String) = path.lowercase().let { p -> videoEnds.any { p.endsWith(it) } }

/**
 * A pack's videos in the order they are watched, each with its place in the torrent's own list: by season and episode where the
 * names say, else by name; what has no number goes after the numbered of its season, and what has neither (extras) last.
 * Samples are left out.
 */
fun packOrder(files: List<TorrentFile>): List<IndexedValue<TorrentFile>> {
    val videos = files.withIndex().filter { isVideoFile(it.value.path) }
    val kept = videos.filter { "sample" !in it.value.path.lowercase().split('/', '.', ' ', '_', '-') }.ifEmpty { videos }
    val places = kept.associate { it.index to placeOfFile(it.value.path) }
    return kept.sortedWith { a, b ->
        val (sa, ea) = places.getValue(a.index); val (sb, eb) = places.getValue(b.index)
        compareValues(sa ?: if (ea != null) 0 else Int.MAX_VALUE, sb ?: if (eb != null) 0 else Int.MAX_VALUE).takeIf { it != 0 } ?: compareValues(ea == null, eb == null).takeIf { it != 0 } ?: compareValues(ea, eb).takeIf { it != 0 } ?: natural(a.value.path, b.value.path)
    }
}

/** A pack's videos as episodes of the torrent [magnet], each playing its own file (BEP 53's "so", and its name); none for a single video. */
fun torrentEpisodes(magnet: String, files: List<TorrentFile>): List<Episode> {
    val order = packOrder(files)
    if (order.size < 2) return emptyList()
    val bare = magnet.replace(Regex("&so=\\d+"), "")
    return order.map { (i, f) ->
        val file = f.path.substringAfterLast('/')
        val (season, number) = placeOfFile(f.path)
        Episode(file.substringBeforeLast('.').replace('.', ' ').replace('_', ' ').trim(), season, number, directData("$bare&so=$i", null, file = file), null, null, null)
    }
}

/** A magnet's own name for itself ("dn"); null where it has none. */
fun nameOfMagnet(magnet: String): String? = Regex("[?&]dn=([^&]+)").find(magnet)?.groupValues?.get(1)?.let { decodeAddress(it.replace('+', ' ')) }?.takeIf { it.isNotBlank() }
