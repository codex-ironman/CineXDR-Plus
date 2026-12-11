package com.cinexdr

import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

/**
 * Java's way to a proxy, for the whole process: OkHttp's clients (the app's, the engines', pictures', the player's on
 * Android) and HttpURLConnection ask it for each connection. With none set, what was there before answers, as it did.
 * Installed before the first client is made, as a client keeps the one there was then.
 */
object Proxies : ProxySelector() {
    private var before: ProxySelector? = null
    @Volatile private var installed = false
    /** The engine's process on a computer: the app writes the proxy here, and it is read again as it changes. */
    @Volatile private var file: File? = null
    @Volatile private var looked = 0L; @Volatile private var stamp = -1L

    @Synchronized fun install() {
        if (installed) return
        before = getDefault()?.takeIf { it !== this }
        setDefault(this); installed = true
    }
    /** Followed from [f], which the app keeps ([write]). */
    fun follow(f: File) { file = f; install(); read() }
    internal fun unfollow() { file = null; stamp = -1 }
    fun write(f: File, to: ProxyAt?) { runCatching { f.parentFile?.mkdirs(); f.writeText(to?.toString().orEmpty()) } }

    private fun read() {
        val f = file ?: return
        val now = System.currentTimeMillis(); if (now - looked < 1000) return
        looked = now
        val at = f.lastModified(); if (at == stamp) return
        stamp = at; Proxying.now = runCatching { proxyAt(f.readText()) }.getOrNull()
    }

    override fun select(uri: URI?): List<Proxy> {
        read()
        val p = Proxying.now
        val scheme = uri?.scheme?.lowercase()
        if (p == null || uri == null || (scheme != "http" && scheme != "https" && scheme != "ws" && scheme != "wss") || nearby(uri.host.orEmpty()))
            return before?.select(uri) ?: listOf(Proxy.NO_PROXY)
        return listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(p.host, p.port)))
    }
    override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) { if (Proxying.now == null) before?.connectFailed(uri, sa, ioe) }
}
