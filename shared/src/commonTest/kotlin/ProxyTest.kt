package com.cinexdr

import kotlin.test.*

class ProxyTest {
    @Test fun written() {
        assertEquals(ProxyAt("127.0.0.1", 10000), proxyAt("127.0.0.1:10000"))
        assertEquals(ProxyAt("127.0.0.1", 10000), proxyAt(" http://127.0.0.1:10000/ "))
        assertEquals(ProxyAt("proxy.example.com", 8080), proxyAt("proxy.example.com:8080"))
        assertEquals(ProxyAt("::1", 8080), proxyAt("[::1]:8080"))
        assertEquals("[::1]:8080", proxyAt("[::1]:8080").toString())
        assertEquals("http://127.0.0.1:10000", proxyAt("127.0.0.1:10000")!!.url)
        for (bad in listOf("", "127.0.0.1", "127.0.0.1:0", "127.0.0.1:70000", "socks5://127.0.0.1:1080", "a b:80", "user:pass@h:80")) assertNull(proxyAt(bad), bad)
    }

    @Test fun nearbyGoesStraight() {
        for (h in listOf("localhost", "127.0.0.1", "127.8.0.1", "10.0.0.5", "192.168.1.20", "172.16.0.1", "172.31.255.1", "169.254.1.1", "[::1]", "::1", "fd00::1", "nas.local", "tv.lan", "nas", "router.home.arpa"))
            assertTrue(nearby(h), h)
        for (h in listOf("example.com", "8.8.8.8", "172.32.0.1", "192.169.1.1", "2606:4700::1111", "localhost.example.com"))
            assertFalse(nearby(h), h)
    }

    @Test fun byAddress() {
        val was = Proxying.now
        try {
            Proxying.now = null
            assertNull(Proxying.forUrl("https://example.com/a.m3u8"))
            Proxying.now = ProxyAt("127.0.0.1", 10000)
            assertEquals(ProxyAt("127.0.0.1", 10000), Proxying.forUrl("https://example.com:8443/a.m3u8"))
            assertEquals(ProxyAt("127.0.0.1", 10000), Proxying.forUrl("http://user@example.com/x"))
            // The engine's relay and TorrServer, a server at home, a file.
            assertNull(Proxying.forUrl("http://127.0.0.1:41234/relay/1"))
            assertNull(Proxying.forUrl("http://[::1]:8090/stream"))
            assertNull(Proxying.forUrl("http://192.168.1.5:8096/Videos/1"))
            assertNull(Proxying.forUrl("file:///tmp/a.mkv"))
        } finally { Proxying.now = was }
    }
}
