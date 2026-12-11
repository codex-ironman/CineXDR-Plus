package com.cinexdr

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CastingTest {
    private val http = OkHttpClient()

    @Test fun messagesGoAndComeBack() {
        val m = CastV2.Message("sender-0", "receiver-0", CastV2.receiverNs, """{"type":"LAUNCH","appId":"CC1AD845","requestId":1}""" + "é".repeat(100))
        val back = CastV2.decode(CastV2.encode(m))
        assertEquals(m.source, back.source); assertEquals(m.destination, back.destination); assertEquals(m.namespace, back.namespace); assertEquals(m.payload, back.payload)
    }

    @Test fun loadSaysWhatAndWhere() {
        val sub = Subtitle("English", "https://x/en.srt")
        val o = CastV2.load(3, "http://192.168.1.5:4000/w/v/a.m3u8", "application/x-mpegURL", CastAbout("One Piece", "S1 E2", "https://x/p.jpg", "English"), 61_500, listOf(sub to "http://192.168.1.5:4000/w/t/b.vtt"), 1).toString()
        assertTrue("\"currentTime\":61.5" in o, o)
        assertTrue("\"trackContentType\":\"text/vtt\"" in o && "\"activeTrackIds\":[1]" in o && "\"title\":\"One Piece\"" in o, o)
        assertEquals("application/x-mpegURL", CastV2.contentType(Stream("a", "https://x/master.m3u8?t=1", 0, "VIDEO", emptyMap(), false), "http://h/v/a"))
        assertEquals("video/x-matroska", CastV2.contentType(Stream("a", "http://127.0.0.1:8090/stream/Show.mkv?link=x", 0, "VIDEO", emptyMap(), false), "http://h/v/a.mkv"))
    }

    @Test fun subtitlesBecomeWebVtt() {
        val srt = "1\r\n00:00:01,500 --> 00:00:03,000\r\nHello\r\n\r\n2\r\n00:00:04,000 --> 00:00:05,250\r\nWorld\r\n"
        val vtt = asVtt(srt)!!
        assertTrue(vtt.startsWith("WEBVTT\n\n"), vtt)
        assertTrue("00:00:01.500 --> 00:00:03.000\nHello" in vtt, vtt)
        assertTrue(!Regex("(?m)^1$").containsMatchIn(vtt), vtt)
        assertEquals("WEBVTT\n\n00:01.000 --> 00:02.000\nHi", asVtt("WEBVTT\n\n00:01.000 --> 00:02.000\nHi"))
        assertEquals(null, asVtt("[Script Info]\nTitle: x\n[Events]\nDialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Hi"))
    }

    /** A site that wants its Referer, an HLS list whose pieces are relative, and a SubRip file: all through the relay, as a TV asks. */
    @Test fun relayPassesWhatTheTvCantAsk() {
        val site = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val seen = java.util.concurrent.ConcurrentLinkedQueue<String>()
        Thread {
            while (!site.isClosed) runCatching {
                site.accept().use { c ->
                    val r = c.getInputStream().bufferedReader(); val first = r.readLine(); val head = generateSequence { r.readLine()?.takeIf { it.isNotEmpty() } }.toList()
                    seen += first + " | " + head.joinToString(";")
                    val path = first.split(' ')[1]
                    val (type, body) = when {
                        head.none { it.equals("Referer: https://site/", true) } -> "text/plain" to "no"
                        path.startsWith("/list.m3u8") -> "application/vnd.apple.mpegurl" to "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\"\n#EXTINF:4,\nparts/one.ts\n#EXT-X-ENDLIST\n"
                        path.startsWith("/parts/one.ts") -> "video/mp2t" to "TSDATA"
                        path.startsWith("/en.srt") -> "application/x-subrip" to "1\n00:00:01,000 --> 00:00:02,000\nHi\n"
                        else -> "text/plain" to "?"
                    }
                    val code = if (body == "no") "403 Forbidden" else "200 OK"
                    c.getOutputStream().write("HTTP/1.1 $code\r\nContent-Type: $type\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body".toByteArray())
                }
            }
        }.apply { isDaemon = true; start() }
        val relay = CastRelay { http }
        try {
            val headers = mapOf("Referer" to "https://site/")
            val list = assertNotNull(relay.video("http://127.0.0.1:${site.localPort}/list.m3u8", headers))
            assertTrue(list.endsWith(".m3u8") && !list.contains("127.0.0.1:${site.localPort}"), list)
            val (code, type, text) = get(list)
            assertEquals(200, code); assertTrue(type.contains("mpegurl"), type)
            val piece = text.lines().first { it.startsWith("http") }
            assertTrue(piece.contains("/v/") && !piece.contains(":${site.localPort}"), text)
            assertTrue(Regex("URI=\"http://[^\"]+/v/").containsMatchIn(text), text)
            assertEquals("TSDATA", get(piece).third)
            val sub = assertNotNull(relay.subtitle("http://127.0.0.1:${site.localPort}/en.srt", headers))
            val (sc, st, sb) = get(sub)
            assertEquals(200, sc); assertTrue(st.startsWith("text/vtt"), st); assertTrue(sb.startsWith("WEBVTT") && "00:00:01.000 --> 00:00:02.000" in sb, sb)
            assertTrue(seen.all { "Referer: https://site/" in it }, seen.joinToString("\n"))
            // A TV's player asks before it fetches: it is let.
            val pre = http.newCall(Request.Builder().url(piece).method("OPTIONS", null).build()).execute().use { it.code to it.header("Access-Control-Allow-Origin") }
            assertEquals(204 to "*", pre)
            // Another word, another path: nothing.
            assertEquals(404, get(piece.replace(Regex("/[0-9a-f]{32}/"), "/0123456789abcdef0123456789abcdef/")).first)
        } finally { relay.close(); site.close() }
    }

    @Test fun relayGivesFilesInPieces() {
        val f = File.createTempFile("cast", ".mp4").apply { writeBytes(ByteArray(1000) { (it % 251).toByte() }); deleteOnExit() }
        val relay = CastRelay { http }
        try {
            val u = assertNotNull(relay.video("file://${f.path}", emptyMap()))
            http.newCall(Request.Builder().url(u).header("Range", "bytes=100-199").build()).execute().use { r ->
                assertEquals(206, r.code); assertEquals("bytes 100-199/1000", r.header("Content-Range")); assertEquals("video/mp4", r.header("Content-Type"))
                val b = r.body.bytes(); assertEquals(100, b.size); assertEquals((100 % 251).toByte(), b[0])
                assertEquals("*", r.header("Access-Control-Allow-Origin"))
            }
        } finally { relay.close() }
    }

    private fun get(url: String): Triple<Int, String, String> = http.newCall(Request.Builder().url(url).build()).execute().use { Triple(it.code, it.header("Content-Type").orEmpty(), it.body.string()) }
}
