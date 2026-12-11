package com.cinexdr

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

/**
 * A video and its subtitles, given to a TV on this Wi-Fi from this device: what a TV can't ask for itself (a site's headers, this device's
 * torrent server or files) it is passed through here, with the leave a TV's player wants (CORS). Each address has a secret word;
 * an HLS list's own addresses are made this relay's too. It listens while something is cast, on this network's address.
 */
class CastRelay(private val client: (String) -> OkHttpClient) {
    private val word = java.util.UUID.randomUUID().toString().replace("-", "")
    private class Item(val url: String, val headers: Map<String, String>, val text: Boolean = false)
    private val items = ConcurrentHashMap<String, Item>()
    private var server: ServerSocket? = null

    /** This device's address on its Wi-Fi (or wired network): the first private IPv4 of a working interface. */
    fun here(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.isVirtual && !it.name.startsWith("rmnet") && !it.name.startsWith("tun") && !it.name.startsWith("utun") }
            .sortedBy { n -> listOf("wlan", "en", "eth").indexOfFirst { n.name.startsWith(it) }.let { if (it < 0) 9 else it } }
            .flatMap { it.inetAddresses.toList() }.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
    }.getOrNull()

    @Synchronized private fun port(): Int = (server ?: ServerSocket(0, 32, InetAddress.getByName("0.0.0.0")).also { s ->
        server = s
        Thread({ while (!s.isClosed) runCatching { val c = s.accept(); Thread({ serve(c) }, "cast-relay").apply { isDaemon = true; start() } } }, "cast-relay").apply { isDaemon = true; start() }
    }).localPort

    /** Stops listening, and forgets what it gave. */
    @Synchronized fun close() { runCatching { server?.close() }; server = null; items.clear() }

    private fun keep(item: Item): String {
        val id = java.util.UUID.nameUUIDFromBytes((item.url + item.headers + item.text).toByteArray()).toString().replace("-", "")
        items[id] = item
        return id
    }

    /** [url] (with its [headers]) at an address the TV reaches; null where this device has no address on a network. */
    fun video(url: String, headers: Map<String, String>): String? {
        val host = here() ?: return null
        val name = url.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "").lowercase().takeIf { it.length in 2..4 && it.all(Char::isLetterOrDigit) }
        return "http://$host:${port()}/$word/v/${keep(Item(url, headers))}" + (name?.let { ".$it" } ?: "")
    }

    /** A subtitle as WebVTT, at an address the TV reaches. */
    fun subtitle(url: String, headers: Map<String, String>): String? {
        val host = here() ?: return null
        return "http://$host:${port()}/$word/t/${keep(Item(url, headers, true))}.vtt"
    }

    private fun serve(c: Socket): Unit = c.use { k ->
        k.soTimeout = 60_000
        val input = k.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val line = input.readLine() ?: return
        val asked = generateSequence { input.readLine()?.takeIf { it.isNotEmpty() } }.associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
        val (method, target) = line.split(' ').let { it.getOrNull(0).orEmpty() to it.getOrNull(1).orEmpty() }
        val bits = target.substringBefore('?').trimStart('/').split('/')
        val out = java.io.BufferedOutputStream(k.getOutputStream(), 256 * 1024)
        fun answer(code: String, head: List<String>, body: ByteArray? = null) {
            val all = head + listOf("Access-Control-Allow-Origin: *", "Access-Control-Allow-Headers: *", "Access-Control-Expose-Headers: *", "Connection: close") +
                (if (body != null) listOf("Content-Length: ${body.size}") else emptyList())
            out.write(("HTTP/1.1 $code\r\n" + all.joinToString("") { "$it\r\n" } + "\r\n").toByteArray()); if (body != null && method != "HEAD") out.write(body); out.flush()
        }
        if (method == "OPTIONS") return answer("204 No Content", listOf("Access-Control-Allow-Methods: GET, HEAD, OPTIONS"), ByteArray(0))
        val item = if (bits.getOrNull(0) == word) items[bits.getOrNull(2)?.substringBefore('.')] else null
        if (item == null || (method != "GET" && method != "HEAD")) return answer("404 Not Found", emptyList(), ByteArray(0))
        try {
            if (item.text) {
                val text = read(item) ?: return answer("502 Bad Gateway", emptyList(), ByteArray(0))
                val vtt = asVtt(text) ?: return answer("415 Unsupported Media Type", emptyList(), ByteArray(0))
                return answer("200 OK", listOf("Content-Type: text/vtt; charset=utf-8"), vtt.toByteArray())
            }
            if (item.url.startsWith("file://")) return file(File(item.url.removePrefix("file://")), asked["range"], method, out, ::answer)
            val req = Request.Builder().url(item.url).apply { item.headers.forEach { (k, v) -> header(k, v) }; asked["range"]?.let { header("Range", it) } }.build()
            client(item.url).newCall(req).execute().use { r ->
                val type = r.header("Content-Type").orEmpty()
                val list = type.contains("mpegurl", true) || r.request.url.encodedPath.endsWith(".m3u8") || item.url.substringBefore('?').endsWith(".m3u8")
                if (list) {
                    val text = r.body.string()
                    if (text.trimStart().startsWith("#EXTM3U")) return answer("${r.code} ${r.message.ifEmpty { "OK" }}", listOf("Content-Type: application/vnd.apple.mpegurl"), hls(text, r.request.url.toString(), item.headers).toByteArray())
                    return answer("${r.code} OK", listOf("Content-Type: ${type.ifEmpty { "application/octet-stream" }}"), text.toByteArray())
                }
                val head = listOfNotNull(
                    "Content-Type: ${videoType(type, item.url)}",
                    r.header("Content-Length")?.let { "Content-Length: $it" },
                    r.header("Content-Range")?.let { "Content-Range: $it" },
                    "Accept-Ranges: bytes",
                )
                answer("${r.code} ${r.message.ifEmpty { if (r.code == 206) "Partial Content" else "OK" }}", head)
                if (method == "GET") r.body.byteStream().copyTo(out, 256 * 1024)
                out.flush()
            }
        } catch (_: Throwable) { runCatching { answer("502 Bad Gateway", emptyList(), ByteArray(0)) } }
    }

    private fun read(item: Item): String? =
        if (item.url.startsWith("file://")) runCatching { File(item.url.removePrefix("file://")).readText() }.getOrNull()
        else runCatching { client(item.url).newCall(Request.Builder().url(item.url).apply { item.headers.forEach { (k, v) -> header(k, v) } }.build()).execute().use { if (it.isSuccessful) it.body.string() else null } }.getOrNull()

    /** An HLS list with each address it names made this relay's, as the TV can't ask its server itself. */
    internal fun hls(text: String, base: String, headers: Map<String, String>): String {
        val from = base.toHttpUrlOrNull()
        fun mine(u: String): String { val whole = from?.resolve(u)?.toString() ?: u; return video(whole, headers) ?: whole }
        return text.lines().joinToString("\n") { l ->
            val t = l.trim()
            when {
                t.isEmpty() -> l
                t.startsWith("#") -> Regex("URI=\"([^\"]+)\"").replace(l) { m -> "URI=\"${mine(m.groupValues[1])}\"" }
                else -> mine(t)
            }
        }
    }

    private fun file(f: File, range: String?, method: String, out: OutputStream, answer: (String, List<String>, ByteArray?) -> Unit) {
        if (!f.isFile) return answer("404 Not Found", emptyList(), ByteArray(0))
        if (f.name.endsWith(".m3u8")) return answer("200 OK", listOf("Content-Type: application/vnd.apple.mpegurl"), hlsFile(f).toByteArray())
        val size = f.length()
        val r = range?.let { Regex("bytes=(\\d*)-(\\d*)").find(it) }
        val from = r?.groupValues?.get(1)?.toLongOrNull() ?: r?.groupValues?.get(2)?.toLongOrNull()?.let { size - it } ?: 0L
        val to = (r?.groupValues?.get(2)?.takeIf { r.groupValues[1].isNotEmpty() }?.toLongOrNull() ?: (size - 1)).coerceAtMost(size - 1)
        if (from >= size && size > 0) return answer("416 Range Not Satisfiable", listOf("Content-Range: bytes */$size"), ByteArray(0))
        answer(if (r != null) "206 Partial Content" else "200 OK", listOfNotNull("Content-Type: ${videoType("", f.name)}", "Accept-Ranges: bytes", "Content-Length: ${to - from + 1}", r?.let { "Content-Range: bytes $from-$to/$size" }), null)
        if (method != "GET") return
        f.inputStream().use { s -> s.skip(from); var left = to - from + 1; val buf = ByteArray(256 * 1024); while (left > 0) { val n = s.read(buf, 0, minOf(buf.size.toLong(), left).toInt()); if (n <= 0) break; out.write(buf, 0, n); left -= n } }
        out.flush()
    }

    /** A downloaded HLS list: its pieces are files beside it. */
    private fun hlsFile(f: File): String = f.readText().lines().joinToString("\n") { l ->
        val t = l.trim()
        fun mine(u: String) = if (u.startsWith("http")) video(u, emptyMap()) ?: u else video("file://" + File(f.parentFile, u).path, emptyMap()) ?: u
        when { t.isEmpty() -> l; t.startsWith("#") -> Regex("URI=\"([^\"]+)\"").replace(l) { m -> "URI=\"${mine(m.groupValues[1])}\"" }; else -> mine(t) }
    }

    private fun videoType(said: String, name: String): String = said.takeIf { it.startsWith("video/") || it.startsWith("audio/") } ?: when (name.substringBefore('?').substringAfterLast('.').lowercase()) {
        "mp4", "m4v" -> "video/mp4"; "mkv" -> "video/x-matroska"; "webm" -> "video/webm"; "ts" -> "video/mp2t"; "m4s" -> "video/iso.segment"; "aac" -> "audio/aac"; "mov" -> "video/quicktime"
        else -> said.ifEmpty { "video/mp4" }
    }
}
