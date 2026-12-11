package com.cinexdr

private val quoted = Regex("""([A-Z0-9-]+)=("[^"]*"|[^,]*)""")
internal fun attributes(line: String): Map<String, String> = quoted.findAll(line.substringAfter(':')).associate { it.groupValues[1] to it.groupValues[2].trim('"') }
internal class Variant(val url: String, val height: Int, val bits: Long, val audio: String?, val subs: String?, val line: String)
internal class Rendition(val type: String, val group: String, val url: String, val language: String, val default: Boolean, val line: String)

internal fun variants(text: String): List<Variant> {
    val lines = text.lines().map { it.trim() }
    return lines.indices.filter { lines[it].startsWith("#EXT-X-STREAM-INF") }.mapNotNull { i ->
        val url = lines.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: return@mapNotNull null
        val a = attributes(lines[i])
        Variant(url, a["RESOLUTION"]?.substringAfter('x')?.toIntOrNull() ?: 0, a["BANDWIDTH"]?.toLongOrNull() ?: 0, a["AUDIO"], a["SUBTITLES"], lines[i])
    }
}
internal fun renditions(text: String): List<Rendition> = text.lines().map { it.trim() }.filter { it.startsWith("#EXT-X-MEDIA:") }.mapNotNull { l ->
    val a = attributes(l)
    Rendition(a["TYPE"] ?: return@mapNotNull null, a["GROUP-ID"].orEmpty(), a["URI"] ?: return@mapNotNull null, (a["LANGUAGE"] ?: a["NAME"]).orEmpty(), a["DEFAULT"] == "YES", l)
}
/** The largest within [most]; the smallest where all are over it. */
internal fun fit(all: List<Variant>, most: Int): Variant? {
    if (most <= 0 || all.all { it.height == 0 }) return all.maxWithOrNull(compareBy({ it.height }, { it.bits }))
    // A tall picture's size is told by its height, too; a little over is the same size cut otherwise.
    return all.filter { it.height in 1..most + most / 12 }.maxWithOrNull(compareBy({ it.height }, { it.bits })) ?: all.filter { it.height > 0 }.minByOrNull { it.height }
}
internal class HlsPiece(val url: String, val from: Long, val length: Long, val name: String)
/** A list of pieces made to be read from a folder: its text with [prefix]ed names in place of addresses, and what to fetch. */
internal class HlsPieces(val text: String, val all: List<HlsPiece>, val seconds: Double)
internal fun hlsPieces(text: String, prefix: String, resolve: (String) -> String?): HlsPieces {
    if (!text.contains("#EXTINF")) throw SaveError(tr("This stream has nothing in it"))
    if (!text.contains("#EXT-X-ENDLIST")) throw SaveError(tr("This is a live broadcast, which can't be saved"))
    val out = StringBuilder(); val all = ArrayList<HlsPiece>(); var n = 0; var range: Pair<Long, Long>? = null; var end = 0L; var seconds = 0.0
    val made = HashMap<String, String>()
    fun at(u: String) = resolve(u) ?: throw SaveError(tr("This stream has an address that can't be read"))
    fun given(u: String, kind: String, r: Pair<Long, Long>?): String = made.getOrPut("$u|$r") { val name = "$prefix$kind${made.size}"; all += HlsPiece(at(u), r?.first ?: 0, r?.second ?: -1, name); name }
    for (raw in text.lines()) {
        val l = raw.trim()
        when {
            l.isEmpty() -> {}
            l.startsWith("#EXT-X-KEY") || l.startsWith("#EXT-X-SESSION-KEY") -> {
                val a = attributes(l)
                if (a["METHOD"] == "NONE") out.appendLine(l)
                else if (a["METHOD"] != "AES-128" || a["KEYFORMAT"] != null && a["KEYFORMAT"] != "identity") throw SaveError(tr("This video is copy protected, so it can't be saved"))
                else out.appendLine(l.replace(a.getValue("URI"), given(a.getValue("URI"), "k", null)))
            }
            l.startsWith("#EXT-X-MAP") -> {
                val a = attributes(l); val r = a["BYTERANGE"]?.split('@')?.let { (it.getOrNull(1)?.toLongOrNull() ?: 0L) to it[0].toLong() }
                out.appendLine("#EXT-X-MAP:URI=\"${given(a["URI"].orEmpty(), "i", r)}\"")
            }
            l.startsWith("#EXT-X-BYTERANGE") -> { val p = l.substringAfter(':').split('@'); val len = p[0].trim().toLong(); val from = p.getOrNull(1)?.trim()?.toLong() ?: end; range = from to len; end = from + len }
            l.startsWith("#EXTINF") -> { seconds += l.substringAfter(':').substringBefore(',').trim().toDoubleOrNull() ?: 0.0; out.appendLine(l) }
            l.startsWith("#") -> out.appendLine(l)
            else -> { val r = range; range = null; val name = "${prefix}s${n++}"; all += HlsPiece(at(l), r?.first ?: 0, r?.second ?: -1, name); out.appendLine(name) }
        }
    }
    return HlsPieces(out.toString(), all, seconds)
}

/** What keeping a list comes to: the pieces to fetch, the lists to write, and the one to play. */
internal class HlsPlan(val todo: List<HlsPiece>, val writes: Map<String, String>) {
    val sign get() = "${todo.size} ${todo.map { it.name + it.length }.hashCode()}"
}
/** [text] fetches a list: where it led, and the list. */
internal suspend fun hlsPlan(url: String, most: Int, wants: (String, String) -> Boolean, resolve: (String, String) -> String?, text: suspend (String) -> Pair<String, String>): HlsPlan {
    val (at, top) = text(url)
    val todo = ArrayList<HlsPiece>(); val writes = LinkedHashMap<String, String>()
    if ("#EXT-X-STREAM-INF" !in top) { val p = hlsPieces(top, "v") { resolve(at, it) }; return HlsPlan(p.all, mapOf("index.m3u8" to p.text)) }
    val v = fit(variants(top), most) ?: throw SaveError(tr("This stream has nothing in it"))
    val (vUrl, vText) = text(resolve(at, v.url) ?: throw SaveError(tr("This stream has an address that can't be read")))
    val p = hlsPieces(vText, "v") { resolve(vUrl, it) }; todo += p.all; writes["v.m3u8"] = p.text
    val all = renditions(top).filter { it.type == "AUDIO" && it.group == v.audio || it.type == "SUBTITLES" && it.group == v.subs }
    // The sound that goes with the picture always; other languages as they are wanted.
    val sound = all.filter { it.type == "AUDIO" }
    val main = sound.firstOrNull { wants("AUDIO", it.language) } ?: sound.firstOrNull { it.default } ?: sound.firstOrNull()
    val kept = all.filter { it === main || wants(it.type, it.language) }.distinctBy { it.type + it.language }.take(6)
    val lines = ArrayList<String>()
    for ((i, r) in kept.withIndex()) {
        val got = try { val (u, t) = text(resolve(at, r.url)!!); hlsPieces(t, "r$i") { resolve(u, it) } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { if (r === main) throw e else null } ?: continue
        todo += got.all; writes["r$i.m3u8"] = got.text
        lines += r.line.replace(Regex("URI=\"[^\"]*\""), "URI=\"r$i.m3u8\"").let { if (r === main) it.replace("DEFAULT=NO", "DEFAULT=YES") else it }
    }
    fun has(type: String) = lines.any { "TYPE=$type" in it }
    var inf = v.line
    if (!has("SUBTITLES")) inf = inf.replace(Regex(",?SUBTITLES=\"[^\"]*\""), "")
    if (!has("AUDIO")) inf = inf.replace(Regex(",?AUDIO=\"[^\"]*\""), "")
    inf = inf.replace(Regex(",?(CLOSED-CAPTIONS|VIDEO)=(\"[^\"]*\"|NONE)"), "")
    writes["index.m3u8"] = "#EXTM3U\n" + lines.joinToString("") { "$it\n" } + inf + "\nv.m3u8\n"
    return HlsPlan(todo, writes)
}

/** A piece of a kept list, and how it is opened: the key's file and the IV, where it is locked (AES-128). */
internal class JoinPiece(val name: String, val key: String?, val iv: ByteArray?)
/** What a list kept in a folder comes to as one file: where its picture begins ([init], fMP4's), its pieces in order, and its subtitles' pieces by language. */
internal class HlsJoin(val init: JoinPiece?, val pieces: List<JoinPiece>, val texts: List<Pair<String, List<String>>>)
/** Its pieces' names: a list's ("v", "r0"…), their kind (s, k, i) and number. */
internal val pieceName = Regex("^(v|r\\d+)[ski]\\d+$")
/** How a list kept here ([read]: a list's text by its name) becomes one file; null where it can't without a muxer: its sound kept apart from its picture, or its picture beginning more than once. */
internal fun hlsJoin(read: (String) -> String?): HlsJoin? {
    val index = read("index.m3u8") ?: return null
    val video: String; val texts: List<Pair<String, List<String>>>
    if ("#EXT-X-STREAM-INF" in index) {
        val r = renditions(index)
        if (r.any { it.type == "AUDIO" }) return null
        video = read(variants(index).firstOrNull()?.url ?: return null) ?: return null
        texts = r.filter { it.type == "SUBTITLES" }.mapNotNull { x -> read(x.url)?.let { t -> x.language.ifEmpty { "text" } to t.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") } } }
    } else { video = index; texts = emptyList() }
    var seq = 0L; var n = 0L; var key: String? = null; var iv: ByteArray? = null; var init: JoinPiece? = null
    val pieces = ArrayList<JoinPiece>()
    // Where no IV is given, a piece's is its number in the list (big-endian, 16 bytes).
    fun numbered(x: Long) = ByteArray(16) { i -> if (i < 8) 0 else (x shr (8 * (15 - i))).toByte() }
    fun hex(s: String) = s.removePrefix("0x").removePrefix("0X").padStart(32, '0').takeLast(32).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    for (raw in video.lines()) {
        val l = raw.trim()
        when {
            l.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> seq = l.substringAfter(':').trim().toLongOrNull() ?: 0
            l.startsWith("#EXT-X-KEY") -> { val a = attributes(l); if (a["METHOD"] == "NONE") { key = null; iv = null } else { key = a["URI"] ?: return null; iv = a["IV"]?.let { runCatching { hex(it) }.getOrNull() ?: return null } } }
            l.startsWith("#EXT-X-MAP") -> { val u = attributes(l)["URI"] ?: return null; if (init != null && init.name != u) return null; if (init == null) init = JoinPiece(u, key, iv ?: numbered(seq + n)) }
            l.isEmpty() || l.startsWith("#") -> {}
            else -> { pieces += JoinPiece(l, key, iv ?: numbered(seq + n)); n++ }
        }
    }
    return if (pieces.isEmpty()) null else HlsJoin(init, pieces, texts)
}
/** WebVTT pieces as one file: each one's header (WEBVTT, X-TIMESTAMP-MAP) left out but the first's word. */
internal fun joinVtt(parts: List<String>): String = buildString {
    append("WEBVTT\n\n")
    for (t in parts) {
        val s = t.replace("\r\n", "\n").trimStart('﻿')
        val body = if (s.startsWith("WEBVTT")) s.substringAfter("\n\n", "") else s
        if (body.isNotBlank()) append(body.trim('\n')).append("\n\n")
    }
}
