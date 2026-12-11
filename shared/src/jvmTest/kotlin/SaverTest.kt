package com.cinexdr

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.*

class SaverTest {
    private val asked = java.util.Collections.synchronizedList(ArrayList<String>())
    private val bytes = ByteArray(300_000) { (it % 251).toByte() }
    private val texts = mutableMapOf(
        "/m.m3u8" to "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"Korean\",LANGUAGE=\"ko\",DEFAULT=YES,URI=\"au/ko.m3u8\"\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"English\",LANGUAGE=\"en\",DEFAULT=NO,URI=\"au/en.m3u8\"\n#EXT-X-STREAM-INF:BANDWIDTH=900,RESOLUTION=1920x1080,AUDIO=\"a\"\nhi.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=500,RESOLUTION=1280x720,AUDIO=\"a\",CLOSED-CAPTIONS=NONE\nlo.m3u8\n",
        "/lo.m3u8" to "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:3\n#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\"\n#EXTINF:4.0,\ns/1.ts?x=1\n#EXTINF:4.0,\n/s/2.ts\n#EXT-X-BYTERANGE:100@50\n#EXTINF:2,\nbig\n#EXT-X-BYTERANGE:70\n#EXTINF:2,\nbig\n#EXT-X-ENDLIST\n",
        "/au/ko.m3u8" to "#EXTM3U\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:4,\n1.m4s\n#EXT-X-ENDLIST\n", "/au/en.m3u8" to "#EXTM3U\n#EXTINF:4,\n1.aac\n#EXT-X-ENDLIST\n",
        "/live.m3u8" to "#EXTM3U\n#EXTINF:4,\n1.ts\n", "/drm.m3u8" to "#EXTM3U\n#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"skd://x\"\n#EXTINF:4,\n1.ts\n#EXT-X-ENDLIST\n",
    )
    @Volatile private var cut = 0
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = java.util.concurrent.Executors.newCachedThreadPool()
        createContext("/") { x ->
            val path = x.requestURI.path; val range = x.requestHeaders.getFirst("Range"); asked += path + (range?.let { " $it" } ?: "")
            val t = texts[path]
            if (path == "/gone.mp4") x.sendResponseHeaders(403, -1)
            else if (path == "/page") { x.responseHeaders.set("Content-Type", "text/html"); val b = "<html>".toByteArray(); x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.write(b) }
            else if (t != null) { val b = t.toByteArray(); x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.write(b) }
            else {
                val all = if (path == "/movie.mp4" || path == "/big") bytes else path.toByteArray()
                val (from, to) = range?.removePrefix("bytes=")?.split('-')?.let { it[0].toInt() to (it[1].toIntOrNull() ?: (all.size - 1)) } ?: (0 to all.size - 1)
                if (range != null) x.responseHeaders.set("Content-Range", "bytes $from-$to/${all.size}")
                x.sendResponseHeaders(if (range != null) 206 else 200, (to - from + 1).toLong())
                // Drops the line halfway, the first time.
                if (path == "/movie.mp4" && cut-- > 0) { x.responseBody.write(all, from, 100_000); x.responseBody.flush() } else x.responseBody.write(all, from, to - from + 1)
            }
            runCatching { x.close() }
        }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"
    private val dir = File.createTempFile("save", "").let { it.delete(); File(it.path) }
    private fun get(path: String, hls: Boolean, most: Int = 720, wants: (String, String) -> Boolean = { _, _ -> false }) = runBlocking { Saver(OkHttpClient()) { null }.save(base + path, hls, mapOf("Referer" to "r"), dir, "A show S01E02", most, 3, wants) { _, _, p -> assertTrue(p in 0f..1f) } }
    @AfterTest fun end() { server.stop(0); dir.deleteRecursively() }

    /** A list whose sound is in its picture is kept as one file, named for the episode, its subtitles beside it; once made, it isn't fetched again. */
    @Test fun joined() {
        texts["/j.m3u8"] = "#EXTM3U\n#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID=\"s\",NAME=\"English\",LANGUAGE=\"en\",URI=\"sub/en.m3u8\"\n#EXT-X-STREAM-INF:BANDWIDTH=500,RESOLUTION=1280x720,SUBTITLES=\"s\"\nj/720.m3u8\n"
        texts["/j/720.m3u8"] = "#EXTM3U\n#EXTINF:4,\nt1.ts\n#EXTINF:4,\nt2.ts\n#EXT-X-ENDLIST\n"; texts["/j/t1.ts"] = "G-one "; texts["/j/t2.ts"] = "G-two"
        texts["/sub/en.m3u8"] = "#EXTM3U\n#EXTINF:4,\n1.vtt\n#EXTINF:4,\n2.vtt\n#EXT-X-ENDLIST\n"
        texts["/sub/1.vtt"] = "WEBVTT\nX-TIMESTAMP-MAP=MPEGTS:900000,LOCAL:00:00:00.000\n\n00:00:01.000 --> 00:00:02.000\nHello\n"; texts["/sub/2.vtt"] = "WEBVTT\n\n00:00:05.000 --> 00:00:06.000\nAgain\n"
        val f = get("/j.m3u8", true) { t, l -> t == "SUBTITLES" && l == "en" }
        assertEquals("A show S01E02.ts", f.name); assertEquals("G-one G-two", f.readText())
        assertEquals(listOf("A show S01E02.en.vtt", "A show S01E02.ts"), dir.list()!!.sorted())
        assertEquals("WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nHello\n\n00:00:05.000 --> 00:00:06.000\nAgain\n\n", File(dir, "A show S01E02.en.vtt").readText())
        asked.clear(); assertEquals(f, get("/j.m3u8", true)); assertEquals(emptyList(), asked.toList())
    }
    @Test fun lists() {
        val f = get("/m.m3u8", true) { _, l -> l == "en" }
        val top = f.readText(); assertTrue("1280x720" in top); assertFalse("1080" in top); assertFalse("CLOSED" in top); assertTrue("URI=\"r0.m3u8\"" in top)
        val v = File(dir, "v.m3u8").readText(); assertTrue("MEDIA-SEQUENCE:3" in v); assertTrue("URI=\"vk0\"" in v); assertTrue("\nvs0\n" in v); assertFalse("BYTERANGE" in v)
        assertEquals("/s/1.ts", File(dir, "vs0").readText()); assertContentEquals(bytes.copyOfRange(50, 150), File(dir, "vs2").readBytes()); assertContentEquals(bytes.copyOfRange(150, 220), File(dir, "vs3").readBytes())
        // Run again, nothing is fetched anew but the lists; with a piece gone, only that.
        asked.clear(); File(dir, "vs1").delete(); get("/m.m3u8", true) { _, l -> l == "en" }
        assertEquals(listOf("/s/2.ts"), asked.filter { !it.endsWith(".m3u8") })
        // Another size begins afresh.
        texts["/hi.m3u8"] = "#EXTM3U\n#EXTINF:4,\nh/1.ts\n#EXT-X-ENDLIST\n"
        get("/m.m3u8", true, 0); assertEquals("/h/1.ts", File(dir, "vs0").readText()); assertFalse(File(dir, "vs1").exists())
    }
    @Test fun files() {
        cut = 1
        val f = get("/movie.mp4", false); assertContentEquals(bytes, f.readBytes()); assertEquals("movie.mp4", f.name)
        assertTrue(asked.any { "bytes=100000-" in it }, "$asked")
        asked.clear(); get("/movie.mp4", false); assertTrue(asked.isEmpty())
    }
    // The source's own name where it gives one, else the title's.
    @Test fun named() {
        texts["/v/9f2a"] = "x"; texts["/Some Film (2020) 1080p.mkv"] = "y"
        assertEquals("A show S01E02.mp4", get("/v/9f2a", false).name); dir.deleteRecursively()
        assertEquals("Some Film (2020) 1080p.mkv", get("/Some%20Film%20(2020)%201080p.mkv?token=1", false).name)
        assertEquals("Lost S01E01.mkv", sourceName("https://x/dl/abc", "attachment; filename=\"Lost S01E01.mkv\""))
        assertEquals("Café 100.mp4", sourceName("https://x/dl", "attachment; filename*=UTF-8''Caf%C3%A9%20100%25%20.mp4"))
        assertEquals("a b.mp4", sourceName("https://x/a%3Ab.mp4", null))
        assertNull(sourceName("https://x/stream?id=4", null)); assertNull(sourceName("https://x/.mp4", null))
        assertTrue(sourceName("https://x/" + "a".repeat(300) + ".mp4", null)!!.endsWith(".mp4"))
    }
    @Test fun typed() { texts["/x"] = texts.getValue("/au/en.m3u8"); assertEquals("index.m3u8", get("/x", false).name) }
    @Test fun refused() {
        assertTrue(assertFailsWith<SaveError> { get("/gone.mp4", false) }.stale); assertTrue("page" in assertFailsWith<SaveError> { get("/page", false) }.message!!)
        assertTrue("live" in assertFailsWith<SaveError> { get("/live.m3u8", true) }.message!!); assertTrue("protected" in assertFailsWith<SaveError> { get("/drm.m3u8", true) }.message!!)
    }
    @Test fun sizes() { val v = variants(texts.getValue("/m.m3u8")); assertEquals(1080, fit(v, 0)!!.height); assertEquals(720, fit(v, 720)!!.height); assertEquals(720, fit(v, 480)!!.height); assertEquals(1080, fit(v, 1000)!!.height) }
    @Test fun stops() = runBlocking<Unit> {
        val job = launch(Dispatchers.Default) { try { Saver(OkHttpClient()) { null }.save("$base/movie.mp4", false, emptyMap(), dir, "A film", 0, 2, { _, _ -> false }) { _, _, _ -> } } catch (e: CancellationException) { throw e } }
        delay(20); withTimeout(3000) { job.cancelAndJoin() }
    }
}
