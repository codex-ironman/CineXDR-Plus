package com.cinexdr

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** The link an episode last played with plays again while it is young enough, and is forgotten once it fails. */
class LastLinksTest {
    private val files = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val dir = File.createTempFile("links", "").let { it.delete(); it.mkdirs(); it }
    private var clock = 1_000_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @AfterTest fun done() { scope.cancel() }
    private fun links(): LastLinks {
        val real = DesktopPlatform(dir, dir, scope)
        val p = object : Platform by real {
            override suspend fun read(name: String) = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override fun now() = clock
        }
        return LastLinks(p, scope)
    }
    private val a = Stream("Server A", "http://a/v.m3u8", 1080, "M3U8", mapOf("Referer" to "http://a/"), false)

    @Test fun keptForgottenAndAged() = runBlocking<Unit> {
        val l = links()
        assertNull(l.of("S|/ep1", 24))
        l.keep("S|/ep1", a, listOf(Subtitle("English", "http://a/en.vtt"))).join()
        assertEquals(listOf(a), l.of("S|/ep1", 24)!!.links); assertEquals("English", l.of("S|/ep1", 24)!!.subtitles.single().lang)
        // Read again as the app opens anew.
        val again = links(); assertEquals(a, again.of("S|/ep1", 24)!!.links.single())
        clock += 25 * 3_600_000L; assertNull(again.of("S|/ep1", 24)); assertNotNull(again.of("S|/ep1", 72))
        again.forget("S|/ep1").join(); assertNull(again.of("S|/ep1", 72)); assertNull(links().of("S|/ep1", 72))
    }

    @Test fun onlyTheLatest() = runBlocking<Unit> {
        val l = links()
        repeat(LastLinks.MOST + 5) { l.keep("S|/e$it", a.copy(url = "http://a/$it"), emptyList()).join() }
        assertNull(l.of("S|/e0", 24)); assertNull(l.of("S|/e4", 24)); assertEquals("http://a/5", l.of("S|/e5", 24)!!.links.single().url)
        // Played again, it is the newest.
        l.keep("S|/e5", a, emptyList()).join(); l.keep("S|/new", a, emptyList()).join(); assertNotNull(l.of("S|/e5", 24)); assertNull(l.of("S|/e6", 24))
    }
}
