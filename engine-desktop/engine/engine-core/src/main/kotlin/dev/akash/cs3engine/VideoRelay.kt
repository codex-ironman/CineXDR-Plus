package dev.akash.cs3engine

import com.lagradost.cloudstream3.app
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * A player beside the engine can't run a source's own code on its requests. This does, on this computer alone: an address
 * here stands for one there, and those within a list of pieces for theirs. Each is behind a word nobody else knows.
 */
internal object VideoRelay {
    private class Session(val client: OkHttpClient, val headers: Map<String, String>)
    private val sessions = ConcurrentHashMap<String, Session>()
    /** Plain sockets: an iPhone's Java has no server of its own. */
    private val port: Int by lazy {
        val first = open(0)
        Thread({
            var server = first
            while (true) try {
                val k = server.accept()
                Thread({ try { k.use { it.soTimeout = 30_000; serve(it) } } catch (_: Throwable) {} }, "relay").apply { isDaemon = true }.start()
            } catch (_: Throwable) {
                // An iPhone takes the socket away from an app that was put to sleep.
                runCatching { server.close() }
                Thread.sleep(400)
                runCatching { server = open(first.localPort) }
            }
        }, "relay").apply { isDaemon = true }.start()
        first.localPort
    }
    private fun open(port: Int) = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 32) }

    /** Null where the source does nothing to its requests, unless it is to come this way [always]. */
    fun address(engine: Engine, url: String, of: String, headers: Map<String, String>, always: Boolean): String? {
        val own = engine.videoInterceptor(of) ?: if (always) okhttp3.Interceptor { it.proceed(it.request()) } else return null
        val client = app.baseClient.newBuilder().callTimeout(0, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).addInterceptor { c -> try { own.intercept(c) } catch (e: java.io.IOException) { throw e } catch (t: Throwable) { throw java.io.IOException(t) } }.build()
        val word = UUID.randomUUID().toString().replace("-", "")
        if (sessions.size > 60) sessions.clear()
        sessions[word] = Session(client, headers)
        return at(word, url)
    }
    private val pictures = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "ico", "svg", "tif", "tiff", "avif", "css", "js", "html", "htm", "txt", "json", "woff", "woff2", "ttf", "pdf", "zip", "xml")
    private fun at(word: String, url: String): String {
        // Its last part is kept: players go by what a name ends in.
        val name = url.substringBefore('?').substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "").takeLast(60).ifEmpty { "x" }
        // Pieces of a video that are called pictures, to hide them: an older player would take them for that.
        return "http://127.0.0.1:$port/$word/$name?u=" + URLEncoder.encode(url, "UTF-8") + if (name.substringAfterLast('.', "").lowercase() in pictures) "&x=.ts" else ""
    }
    private fun line(i: java.io.InputStream): String? { val b = java.io.ByteArrayOutputStream(); while (true) { val c = i.read(); if (c < 0) return if (b.size() == 0) null else b.toString("UTF-8"); if (c == 10) return b.toString("UTF-8").trimEnd('\r'); b.write(c); if (b.size() > 32_768) return null } }
    private fun serve(k: Socket) {
        val i = k.getInputStream(); val out = k.getOutputStream().buffered(64 * 1024)
        val ask = (line(i) ?: return).split(' ')
        val method = ask[0]; val target = ask.getOrElse(1) { "/" }
        var range: String? = null
        while (true) { val l = line(i) ?: break; if (l.isEmpty()) break; if (l.startsWith("range:", true)) range = l.substringAfter(':').trim() }
        fun head(code: Int, headers: List<Pair<String, String>>) { out.write(("HTTP/1.1 $code ${if (code in 200..299) "OK" else "No"}\r\n" + headers.joinToString("") { "${it.first}: ${it.second}\r\n" } + "Connection: close\r\n\r\n").toByteArray()) }
        try {
            val word = target.substringBefore('?').trim('/').substringBefore('/')
            val s = sessions[word]; val u = target.substringAfter('?', "").substringAfter("u=", "").substringBefore('&').ifEmpty { null }?.let { URLDecoder.decode(it, "UTF-8") }
            if (s == null || u.isNullOrEmpty()) { head(404, listOf("Content-Length" to "0")); return }
            val r = Request.Builder().url(u)
            s.headers.forEach { (n, v) -> if (!n.equals("range", true)) r.header(n, v) }
            range?.let { r.header("Range", it) }
            s.client.newCall(r.build()).execute().use { a ->
                val type = a.header("Content-Type").orEmpty()
                val body = a.body
                val list = a.isSuccessful && runCatching { a.peekBody(7).string() == "#EXTM3U" }.getOrDefault(false)
                if (list) {
                    val base = a.request.url
                    fun to(p: String) = base.resolve(p.trim())?.toString()?.let { if (it.startsWith("http")) at(word, it) else null } ?: p
                    val text = body.string().lines().joinToString("\n") { l ->
                        if (l.isBlank()) l else if (l.startsWith("#")) Regex("URI=\"([^\"]+)\"").replace(l) { m -> "URI=\"" + to(m.groupValues[1]) + "\"" } else to(l)
                    }.toByteArray()
                    head(200, listOf("Content-Type" to "application/vnd.apple.mpegurl", "Content-Length" to "${text.size}")); if (method != "HEAD") out.write(text); return
                }
                val n = body.contentLength()
                head(a.code, listOfNotNull(if (type.isNotEmpty()) "Content-Type" to type else null) + listOf("Content-Range", "Accept-Ranges").mapNotNull { h -> a.header(h)?.let { h to it } } + (if (n >= 0) listOf("Content-Length" to "$n") else emptyList()))
                if (method != "HEAD") body.byteStream().use { it.copyTo(out, 64 * 1024) }
            }
        } catch (t: java.net.SocketException) { throw t } catch (t: Throwable) { runCatching { head(502, listOf("Content-Length" to "0")) } } finally { runCatching { out.flush() } }
    }
}
