package com.cinexdr

import kotlinx.coroutines.runBlocking
import kotlin.test.*

/** An AirPlay TV is given a site's video through this iPhone, with the headers the site wants. RELAY_ORIGIN: a server that turns away those without its Referer. */
class AirRelayTest {
    private val origin = platform.Foundation.NSProcessInfo.processInfo.environment["RELAY_ORIGIN"]?.toString()
    private val wants = mapOf("Referer" to "https://site.example/")

    @Test fun passesHeaders() = runBlocking {
        val o = origin ?: return@runBlocking
        try {
            assertEquals(403, Net.ask(Net.request("$o/v.mp4")).code)
            val v = AirRelay.video("$o/v.mp4", wants)!!
            assertTrue(v.endsWith(".mp4") && !v.contains("127.0.0.1"), v)
            val whole = Net.ask(Net.request(v)); assertEquals(200, whole.code); assertEquals(1024, whole.data.toBytes().size)
            val part = Net.ask(Net.request(v, mapOf("Range" to "bytes=10-19")))
            assertEquals(206, part.code); assertEquals("bytes 10-19/1024", part.header("content-range"))
            assertContentEquals(ByteArray(10) { (10 + it).toByte() }, part.data.toBytes())
            assertEquals(404, Net.ask(Net.request(v.replaceAfterLast('/', "nothing.mp4"))).code)
        } finally { AirRelay.close() }
    }

    @Test fun hlsListsAreRelayed() = runBlocking {
        val o = origin ?: return@runBlocking
        try {
            val list = Net.ask(Net.request(AirRelay.video("$o/list.m3u8", wants)!!)).text
            assertTrue(list.startsWith("#EXTM3U") && "seg1.ts" !in list.lines().filter { !it.startsWith("#") }.joinToString() && "127.0.0.1" !in list, list)
            val seg = list.lines().first { it.isNotBlank() && !it.startsWith("#") }
            assertEquals("SEGMENT", Net.ask(Net.request(seg)).text)
            val key = Regex("URI=\"([^\"]+)\"").find(list)!!.groupValues[1]
            assertTrue(key.endsWith(".bin") && "127.0.0.1" !in key, key)
        } finally { AirRelay.close() }
    }
}
