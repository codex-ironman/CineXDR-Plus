package com.cinexdr

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * Music between two devices through the real sync server, end to end: SYNC_LIVE=1 ./gradlew :shared:jvmTest --tests '*MusicSyncLive*'
 * Two apps on this computer, each with its own folder. A likes songs, makes a playlist, follows an artist, adds docs/music's
 * list (served here) and turns its source on; B joins with A's code and gets all of it, fetches the source itself and plays
 * from it; what B changes comes back to A. Both stop syncing at the end.
 */
class MusicSyncLive {
    @Test fun twoDevices() {
        if (System.getenv("SYNC_LIVE") == null) return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val dir = File("../docs/music").canonicalFile
        val web = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        web.createContext("/") { x -> val f = File(dir, x.requestURI.path.trimStart('/')); val b = if (f.isFile) f.readBytes() else ByteArray(0); x.sendResponseHeaders(if (f.isFile) 200 else 404, b.size.toLong().coerceAtLeast(-1)); x.responseBody.use { it.write(b) } }
        web.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        fun app(name: String) = Store(DesktopPlatform(File("/tmp/sl-sync-$name").apply { deleteRecursively(); mkdirs() }, File("/tmp/none"), scope), scope)
        val a = app("a"); val b = app("b")
        fun song(n: Int) = Song("s$n", "Song $n", Audius.ID, "Artist $n", "a$n", art = "https://example.org/$n.jpg", ms = 180_000)
        suspend fun until(what: String, ms: Long = 60_000, ok: suspend () -> Boolean) { val end = System.currentTimeMillis() + ms; while (!ok() && System.currentTimeMillis() < end) { b.sync.run(); a.sync.run(); runCatching { a.takeKit() }; runCatching { b.takeKit() }; delay(1500) }; println("SYNC   $what: ${ok()}"); assertTrue(ok(), what) }
        try { runBlocking(scope.coroutineContext) {
            a.start().join(); b.start().join()
            a.music.like(song(1)); a.music.like(song(2))
            val road = a.music.newList("Road trip", listOf(song(3), song(4), song(5)))
            a.music.follow(MusicItem(MusicKind.Artist, "a9", "Artist 9", Audius.ID))
            assertNull(a.music.addList("http://127.0.0.1:${web.address.port}/list.json"))
            val l = a.saved.musicLists.single(); a.music.install(l.sources.single(), l)
            assertNull(a.sync.create(), "A couldn't make a sync space"); val code = a.sync.state.code!!
            println("SYNC   space made: ${code.take(4)}…")
            a.sync.run()
            assertNull(b.sync.join(code), "B couldn't join")
            until("liked songs on B") { b.saved.music.liked.map { it.id }.toSet() == setOf("s1", "s2") }
            until("playlist on B, in order") { b.saved.music.lists.firstOrNull { it.id == road }?.songs?.map { it.id } == listOf("s3", "s4", "s5") }
            until("artist followed on B") { b.saved.music.following.any { it.id == "a9" } }
            until("music list on B") { b.saved.musicLists.any { it.url == l.url } }
            until("its source turned on by B itself") { b.saved.musicPlugins.any { it.info.id == "archive" } }
            val src = b.music.sources.all().single { it.id.startsWith("plugin:") }
            val home = src.home(); val album = home.first { it.items.isNotEmpty() }.items.first(); val songs = src.page(album).tracks
            val stream = src.stream(songs.first()); println("SYNC   B plays ${songs.first().title} from ${stream.url.take(60)}")
            assertTrue(stream.url.startsWith("https://archive.org/download/"))
            // Back the other way.
            b.music.like(song(1), false); b.music.removeFrom(road, 0); b.music.uninstall(b.saved.musicPlugins.single())
            until("unliked on A") { a.saved.music.liked.map { it.id } == listOf("s2") }
            until("song taken out on A") { a.saved.music.lists.firstOrNull { it.id == road }?.songs?.map { it.id } == listOf("s4", "s5") }
            until("source turned off on A") { a.saved.musicPlugins.isEmpty() }
            a.sync.stop(); b.sync.stop()
        } } finally { web.stop(0); scope.cancel() }
    }
}
