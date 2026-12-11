@file:OptIn(ExperimentalForeignApi::class, UnsafeNumber::class)
package com.cinexdr

import kotlinx.cinterop.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import platform.Foundation.NSLock
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.posix.*
import platform.darwin.freeifaddrs
import platform.darwin.getifaddrs
import platform.darwin.ifaddrs

/**
 * A video given to an AirPlay TV from this iPhone: the TV asks the site itself, without the headers a site wants (its Referer, its
 * cookies), and gets nothing. So such a video is passed through here, on this Wi-Fi's address, with its headers; an HLS list's own
 * addresses are made this relay's too. Each address has a secret word. It listens while something is AirPlayed. (CastRelay is Chromecast's.)
 */
object AirRelay {
    private val word = NSUUID().UUIDString.replace("-", "").lowercase()
    private class Item(val url: String, val headers: Map<String, String>)
    private val items = HashMap<String, Item>()
    private val ids = HashMap<String, String>()
    private val lock = NSLock()
    private var server = -1
    private var port = 0
    private var scope: CoroutineScope? = null

    private inline fun <T> locked(f: () -> T): T { lock.lock(); try { return f() } finally { lock.unlock() } }

    /** This iPhone's IPv4 address on its Wi-Fi (or wired network). */
    fun here(): String? = memScoped {
        val list = alloc<CPointerVar<ifaddrs>>()
        if (getifaddrs(list.ptr) != 0) return null
        try {
            val found = ArrayList<Pair<String, String>>()
            var p = list.value
            while (p != null) {
                val a = p.pointed
                val name = a.ifa_name?.toKString().orEmpty()
                val addr = a.ifa_addr
                if (addr != null && addr.pointed.sa_family.toInt() == AF_INET && (a.ifa_flags.toInt() and IFF_UP) != 0 && (a.ifa_flags.toInt() and IFF_LOOPBACK) == 0) {
                    val n = addr.reinterpret<sockaddr_in>().pointed.sin_addr.s_addr.toLong()  // In the network's order: its first byte is the address's first.
                    val ip = (0..3).joinToString(".") { ((n shr (8 * it)) and 0xff).toString() }
                    if (ip.startsWith("10.") || ip.startsWith("192.168.") || Regex("^172\\.(1[6-9]|2\\d|3[01])\\.").containsMatchIn(ip)) found += name to ip
                }
                p = a.ifa_next
            }
            found.sortedBy { (n, _) -> if (n == "en0") 0 else if (n.startsWith("en")) 1 else 9 }.firstOrNull { !it.first.startsWith("utun") && !it.first.startsWith("pdp_ip") }?.second
        } finally { freeifaddrs(list.value) }
    }

    private fun start(): Int = locked {
        if (server >= 0) return@locked port
        val fd = socket(AF_INET, SOCK_STREAM, 0); if (fd < 0) return@locked 0
        val p = memScoped {
            val one = alloc<IntVar>().apply { value = 1 }
            setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, one.ptr, sizeOf<IntVar>().convert())
            val a = alloc<sockaddr_in>()
            memset(a.ptr, 0, sizeOf<sockaddr_in>().convert())
            a.sin_len = sizeOf<sockaddr_in>().convert(); a.sin_family = AF_INET.convert(); a.sin_port = 0u; a.sin_addr.s_addr = 0u
            if (bind(fd, a.ptr.reinterpret(), sizeOf<sockaddr_in>().convert()) != 0 || listen(fd, 32) != 0) { close(fd); return@locked 0 }
            val len = alloc<socklen_tVar>().apply { value = sizeOf<sockaddr_in>().convert() }
            getsockname(fd, a.ptr.reinterpret(), len.ptr)
            val n = a.sin_port.toInt(); ((n and 0xff) shl 8) or ((n shr 8) and 0xff)
        }
        server = fd; port = p
        val s = CoroutineScope(SupervisorJob() + Dispatchers.IO); scope = s
        s.launch {
            while (true) {
                val c = accept(fd, null, null)
                if (c < 0) { if (errno == EINTR) continue else break }
                s.launch { try { serve(c) } catch (_: Throwable) {} finally { close(c) } }
            }
        }
        p
    }

    /** Stops listening, and forgets what it gave. */
    fun close() = locked {
        if (server >= 0) { shutdown(server, SHUT_RDWR); close(server) }
        server = -1; port = 0; scope?.cancel(); scope = null; items.clear(); ids.clear()
    }

    private fun keep(item: Item): String = locked {
        val key = item.url + "\n" + item.headers.entries.sortedBy { it.key }.joinToString("\n")
        ids.getOrPut(key) { NSUUID().UUIDString.replace("-", "").lowercase().also { items[it] = item } }
    }

    /** [url] (with its [headers]) at an address the TV reaches; null where this iPhone has no address on a network. */
    fun video(url: String, headers: Map<String, String>): String? {
        val host = here() ?: return null
        val p = start().takeIf { it > 0 } ?: return null
        val name = url.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "").lowercase().takeIf { it.length in 2..4 && it.all(Char::isLetterOrDigit) }
        return "http://$host:$p/$word/v/${keep(Item(url, headers))}" + (name?.let { ".$it" } ?: "")
    }

    private fun sendAll(c: Int, bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return true
        var done = 0
        bytes.usePinned { pin ->
            while (done < bytes.size) {
                val n = send(c, pin.addressOf(done), (bytes.size - done).convert(), 0).toInt()
                if (n <= 0) { if (n < 0 && errno == EINTR) continue; return false }
                done += n
            }
        }
        return true
    }

    /** The asking's first line and headers, up to the empty line. */
    private fun readHead(c: Int): String? {
        val out = StringBuilder()
        memScoped {
            val b = alloc<ByteVar>()
            while (out.length < 16 * 1024) {
                val n = recv(c, b.ptr, 1u, 0).toInt()
                if (n <= 0) { if (n < 0 && errno == EINTR) continue; return null }
                out.append((b.value.toInt() and 0xff).toChar())
                if (out.endsWith("\r\n\r\n")) return out.toString()
            }
        }
        return null
    }

    private suspend fun serve(c: Int) {
        memScoped {
            val one = alloc<IntVar>().apply { value = 1 }
            setsockopt(c, SOL_SOCKET, SO_NOSIGPIPE, one.ptr, sizeOf<IntVar>().convert())  // A TV that hangs up must not end the app.
            val t = alloc<timeval>().apply { tv_sec = 60; tv_usec = 0 }
            setsockopt(c, SOL_SOCKET, SO_RCVTIMEO, t.ptr, sizeOf<timeval>().convert())
        }
        val head = readHead(c) ?: return
        val lines = head.split("\r\n")
        val (method, target) = lines.first().split(' ').let { it.getOrNull(0).orEmpty() to it.getOrNull(1).orEmpty() }
        val asked = lines.drop(1).filter { ':' in it }.associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
        fun answer(code: String, headers: List<String>, body: ByteArray? = null): Boolean {
            val all = headers + listOf("Access-Control-Allow-Origin: *", "Connection: close") + (if (body != null) listOf("Content-Length: ${body.size}") else emptyList())
            return sendAll(c, ("HTTP/1.1 $code\r\n" + all.joinToString("") { "$it\r\n" } + "\r\n").encodeToByteArray()) && (body == null || method == "HEAD" || sendAll(c, body))
        }
        val bits = target.substringBefore('?').trimStart('/').split('/')
        val item = if (bits.getOrNull(0) == word) locked { items[bits.getOrNull(2)?.substringBefore('.')] } else null
        if (item == null || (method != "GET" && method != "HEAD")) { answer("404 Not Found", emptyList(), ByteArray(0)); return }
        try {
            val headers = item.headers + listOfNotNull(asked["range"]?.let { "Range" to it })
            if (isList(item.url)) {
                val got = Net.ask(Net.request(item.url, item.headers))
                if (got.text.trimStart().startsWith("#EXTM3U")) answer("${got.code} OK", listOf("Content-Type: application/vnd.apple.mpegurl"), hls(got.text, got.url, item.headers).encodeToByteArray())
                else answer("${got.code} OK", listOf("Content-Type: ${got.header("content-type") ?: "application/octet-stream"}"), got.data.toBytes())
                return
            }
            var list: StringBuilder? = null
            var listCode = 200
            Net.stream(Net.request(item.url, headers, seconds = 60.0), onHead = { code, h ->
                val type = h["content-type"].orEmpty()
                if (type.contains("mpegurl", true)) { list = StringBuilder(); listCode = code; true }
                else {
                    val out = listOfNotNull(
                        "Content-Type: ${videoType(type, item.url)}",
                        h["content-length"]?.takeIf { h["content-encoding"] == null }?.let { "Content-Length: $it" },
                        h["content-range"]?.let { "Content-Range: $it" },
                        "Accept-Ranges: bytes",
                    )
                    answer("$code ${if (code == 206) "Partial Content" else if (code in 200..299) "OK" else "Error"}", out) && method == "GET"
                }
            }) { bytes -> list?.let { it.append(bytes.decodeToString()); true } ?: sendAll(c, bytes) }
            list?.let { answer("$listCode OK", listOf("Content-Type: application/vnd.apple.mpegurl"), hls(it.toString(), item.url, item.headers).encodeToByteArray()) }
        } catch (_: Throwable) { answer("502 Bad Gateway", emptyList(), ByteArray(0)) }
    }

    private fun isList(url: String) = url.substringBefore('?').endsWith(".m3u8", true)

    /** An HLS list with each address it names made this relay's, as the TV can't ask its server itself. */
    internal fun hls(text: String, base: String, headers: Map<String, String>): String {
        val from = NSURL.URLWithString(base)
        fun mine(u: String): String {
            val whole = (if (from != null) NSURL.URLWithString(u, relativeToURL = from)?.absoluteString else null) ?: u
            return video(whole, headers) ?: whole
        }
        return text.lines().joinToString("\n") { l ->
            val t = l.trim()
            when {
                t.isEmpty() -> l
                t.startsWith("#") -> Regex("URI=\"([^\"]+)\"").replace(l) { m -> "URI=\"${mine(m.groupValues[1])}\"" }
                else -> mine(t)
            }
        }
    }

    private fun videoType(said: String, name: String): String = said.takeIf { it.startsWith("video/") || it.startsWith("audio/") } ?: when (name.substringBefore('?').substringAfterLast('.').lowercase()) {
        "mp4", "m4v" -> "video/mp4"; "ts" -> "video/mp2t"; "m4s" -> "video/iso.segment"; "aac" -> "audio/aac"; "mov" -> "video/quicktime"
        else -> said.ifEmpty { "video/mp4" }
    }
}
