package com.cinexdr

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import kotlin.test.*

class DiscordTest {
    private fun SocketChannel.frame(): Pair<Int, JsonObject>? {
        val h = ByteBuffer.allocate(8); while (h.hasRemaining()) if (read(h) < 0) return null
        h.flip().order(ByteOrder.LITTLE_ENDIAN); val op = h.int; val b = ByteBuffer.allocate(h.int)
        while (b.hasRemaining()) if (read(b) < 0) return null
        return op to Json.parseToJsonElement(b.array().decodeToString()).jsonObject
    }
    private fun SocketChannel.answer(o: JsonObject) { val b = o.toString().encodeToByteArray(); val f = ByteBuffer.allocate(8 + b.size).order(ByteOrder.LITTLE_ENDIAN).putInt(1).putInt(b.size).put(b).flip(); while (f.hasRemaining()) write(f) }

    @Test fun watched() = runBlocking {
        val dir = Files.createTempDirectory("ipc").toFile(); val path = dir.resolve("discord-ipc-0").toPath()
        val server = ServerSocketChannel.open(StandardProtocolFamily.UNIX).apply { bind(UnixDomainSocketAddress.of(path)) }
        val got = java.util.concurrent.LinkedBlockingQueue<Pair<Int, JsonObject>>()
        val t = Thread { runCatching { server.accept().use { c -> while (true) { val f = c.frame() ?: break; got += f; c.answer(if (f.first == 0) buildJsonObject { put("evt", "READY") } else buildJsonObject { put("cmd", "SET_ACTIVITY") }) } } } }.apply { isDaemon = true; start() }
        val scope = CoroutineScope(Dispatchers.IO)
        val d = Discord("123", scope, listOf(dir.path), gap = 10)
        val t0 = 1_000_000L
        val title = Title("Frieren", "u", "s", poster = "https://img.example/p.jpg")
        val e = Episode(null, 1, 5, "d", null, null, null)
        d.show(showing(title, e, true, 60_000, 1_440_000, t0))
        fun next() = assertNotNull(got.poll(3, java.util.concurrent.TimeUnit.SECONDS))
        val hello = next(); assertEquals(0, hello.first); assertEquals("123", hello.second["client_id"]!!.jsonPrimitive.content)
        val a = next().second["args"]!!.jsonObject["activity"]!!.jsonObject
        assertEquals(3, a["type"]!!.jsonPrimitive.int); assertEquals("Frieren", a["details"]!!.jsonPrimitive.content)
        assertEquals(t0 - 60_000, a["timestamps"]!!.jsonObject["start"]!!.jsonPrimitive.long)
        assertEquals("https://img.example/p.jpg", a["assets"]!!.jsonObject["large_image"]!!.jsonPrimitive.content)
        // A second later, the same: nothing is sent. Paused: it is, without the time.
        d.show(showing(title, e, true, 61_000, 1_440_000, t0 + 1000)); delay(100); assertTrue(got.isEmpty())
        d.show(showing(title, e, false, 61_000, 1_440_000, t0 + 1000))
        val p = next().second["args"]!!.jsonObject["activity"]!!.jsonObject; assertNull(p["timestamps"])
        d.show(null); assertNull(next().second["args"]!!.jsonObject["activity"])
        scope.cancel(); server.close(); t.interrupt(); dir.deleteRecursively(); Unit
    }

    @Test fun manga() {
        val a = activity(reading(Title("Frieren", "u", "s", poster = "https://img.example/c.jpg"), Episode(null, null, 12, "d", null, null, null), 5000))
        assertEquals(0, a["type"]!!.jsonPrimitive.int); assertEquals("Frieren", a["details"]!!.jsonPrimitive.content); assertEquals("Chapter 12", a["state"]!!.jsonPrimitive.content)
        val t = a["timestamps"]!!.jsonObject; assertEquals(5000, t["start"]!!.jsonPrimitive.long); assertNull(t["end"])
        // A cover that needs headers of its own: the logo instead.
        val b = activity(reading(Title("X", "u", "s", poster = "https://img.example/c.jpg", posterHeaders = mapOf("Referer" to "y")), Episode("Oneshot", null, null, "d", null, null, null), 0))
        assertEquals("logo", b["assets"]!!.jsonObject["large_image"]!!.jsonPrimitive.content); assertEquals("Oneshot", b["state"]!!.jsonPrimitive.content)
    }

    @Test fun noDiscord() = runBlocking {
        val scope = CoroutineScope(Dispatchers.IO)
        val d = Discord("123", scope, listOf(Files.createTempDirectory("none").toString()), gap = 10)
        d.show(showing(Title("A", "u", "s"), null, true, 0, 1000, 0)); delay(100); scope.cancel(); Unit
    }
}

class DiscordMusicTest {
    @Test fun listening() {
        val n = NowPlaying("Canals", "Joakim Karud", "Chillhop Essentials", "https://img.example/a.jpg", 192_000, 12_000, true, false, true, true)
        val a = activity(listening(n, 100_000))
        kotlin.test.assertEquals(2, a["type"]!!.jsonPrimitive.int)
        kotlin.test.assertEquals("Canals", a["details"]!!.jsonPrimitive.content); kotlin.test.assertEquals("Joakim Karud", a["state"]!!.jsonPrimitive.content)
        kotlin.test.assertEquals(88_000L, a["timestamps"]!!.jsonObject["start"]!!.jsonPrimitive.long); kotlin.test.assertEquals(280_000L, a["timestamps"]!!.jsonObject["end"]!!.jsonPrimitive.long)
        kotlin.test.assertEquals("Chillhop Essentials", a["assets"]!!.jsonObject["large_text"]!!.jsonPrimitive.content)
        // A station: no end; paused: no time.
        kotlin.test.assertNull(activity(listening(n.copy(live = true), 100_000))["timestamps"]!!.jsonObject["end"])
        kotlin.test.assertNull(activity(listening(n.copy(playing = false), 100_000))["timestamps"])
    }
}

/** Real Discord on this computer: DISCORD_LIVE=<trackers.local.json> ./gradlew :shared:jvmTest --tests '*DiscordLive*'. Shows Listening for ten seconds, then clears it. */
class DiscordLive {
    @Test fun listening() = runBlocking {
        val file = System.getenv("DISCORD_LIVE") ?: return@runBlocking
        val id = Regex("\"discord\"\\s*:\\s*\"([0-9]+)\"").find(java.io.File(file).readText())?.groupValues?.get(1) ?: return@runBlocking
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val d = Discord(id, scope, gap = 500)
        fun told() = Discord::class.java.getDeclaredField("told").apply { isAccessible = true }.get(d) as Showing?
        val n = NowPlaying("leftover szn x 2KEV2KRAY - Entlassen", "Phuture Collective", "Issue Twenty One", "https://audius-content-13.figment.io/content/baeaaaiqsea5gvcy5cvhjj6xvzhsd7dbbugjrpkawlzbzerfvqtx4q2xqx4/480x480.jpg", 149_000, 20_000, true, false, true, true)
        d.show(listening(n, System.currentTimeMillis()))
        val until = System.currentTimeMillis() + 15_000; while (told() == null && System.currentTimeMillis() < until) delay(200)
        println("DISCORD accepted: ${told()?.listening} ${told()?.title}")
        assertTrue(told()?.listening == true, "Discord didn't take it")
        delay(10_000); d.show(null); delay(1500)
        println("DISCORD cleared: ${told() == null}")
        scope.cancel()
    }
}
