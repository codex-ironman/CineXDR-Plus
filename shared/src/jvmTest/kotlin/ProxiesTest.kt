package com.cinexdr

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.*

class ProxiesTest {
    /** A proxy on this computer that answers every request itself, and tells what was asked of it. */
    private class Proxy {
        val server = ServerSocket(0)
        val asked = LinkedBlockingQueue<String>()
        init { thread(isDaemon = true) { while (!server.isClosed) runCatching { server.accept().use { s ->
            val line = s.getInputStream().bufferedReader().readLine().orEmpty(); asked.put(line)
            s.getOutputStream().write(if (line.startsWith("CONNECT")) "HTTP/1.1 403 No\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray() else "HTTP/1.1 200 OK\r\nContent-Length: 9\r\nConnection: close\r\n\r\nvia proxy".toByteArray())
        } } } }
        val at get() = ProxyAt("127.0.0.1", server.localPort)
    }

    @Test fun everyRequestGoesThroughIt() {
        val p = Proxy(); val was = Proxying.now
        try {
            Proxies.install()
            Proxying.now = p.at
            // Made after it was installed, as the app's clients are: with nothing of the proxy of its own.
            val c = OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build()
            c.newCall(Request.Builder().url("http://films.example/list").build()).execute().use { assertEquals("via proxy", it.body.string()) }
            assertEquals("GET http://films.example/list HTTP/1.1", p.asked.poll(2, TimeUnit.SECONDS))
            // https is a tunnel the proxy is asked for; the name goes to it unresolved.
            runCatching { c.newCall(Request.Builder().url("https://films.example/list").build()).execute().close() }
            assertEquals("CONNECT films.example:443 HTTP/1.1", p.asked.poll(2, TimeUnit.SECONDS))
            Thread.sleep(200); p.asked.clear()
            // Its own computer goes straight: this one answers, the proxy hears nothing.
            val here = ServerSocket(0)
            thread(isDaemon = true) { here.accept().use { s -> s.getInputStream().bufferedReader().readLine(); s.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 8\r\nConnection: close\r\n\r\nstraight".toByteArray()) } }
            c.newCall(Request.Builder().url("http://127.0.0.1:${here.localPort}/").build()).execute().use { assertEquals("straight", it.body.string()) }
            assertNull(p.asked.poll(300, TimeUnit.MILLISECONDS))
            // Turned off: as before.
            Proxying.now = null
            assertEquals(listOf(java.net.Proxy.NO_PROXY), java.net.ProxySelector.getDefault().select(java.net.URI("https://films.example/")))
        } finally { Proxying.now = was; p.server.close() }
    }

    @Test fun theEngineFollowsTheApp() {
        val was = Proxying.now
        val f = File.createTempFile("proxy", ".txt").apply { deleteOnExit() }
        try {
            Proxies.write(f, ProxyAt("127.0.0.1", 10000))
            Proxies.follow(f)
            assertEquals(ProxyAt("127.0.0.1", 10000), Proxying.now)
            val selected = java.net.ProxySelector.getDefault().select(java.net.URI("https://films.example/")).single()
            assertEquals("127.0.0.1:10000", (selected.address() as java.net.InetSocketAddress).let { "${it.hostString}:${it.port}" })
            // Changed in the app: read again within a second or so.
            Proxies.write(f, null); f.setLastModified(System.currentTimeMillis() + 5000)
            Thread.sleep(1100)
            assertEquals(listOf(java.net.Proxy.NO_PROXY), java.net.ProxySelector.getDefault().select(java.net.URI("https://films.example/")))
            assertNull(Proxying.now)
        } finally { Proxies.unfollow(); Proxying.now = was }
    }
}
