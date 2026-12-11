package com.cinexdr

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * Music's sources against the real services, each through to a stream that plays (mpv, sound alone, a few seconds):
 * MUSIC=1 ./gradlew :shared:jvmTest --tests '*MusicLive*'
 * Subsonic: Navidrome's public demo unless SL_SUBSONIC (with SL_USER, SL_PASS) names another.
 */
class MusicLive {
    private fun on() = System.getenv("MUSIC") != null
    private fun platform(): DesktopPlatform {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        return DesktopPlatform(File("/tmp/sl-music").apply { mkdirs() }, File("/tmp/none"), scope)
    }

    /** Plays [s] for a while: true once it has gone past two seconds in. */
    private fun plays(s: MusicStream, live: Boolean): Boolean {
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val m = JvmMpv.make() as? JvmMpv ?: error("no mpv")
        listOf("vid" to "no", "video" to "no", "vo" to "null", "audio-display" to "no", "terminal" to "no", "idle" to "yes", "ytdl" to "no", "volume" to "0").forEach { (k, v) -> m.option(k, v) }
        if (s.headers.isNotEmpty()) m.option("http-header-fields", s.headers.entries.joinToString(",") { "${it.key}: ${it.value}" })
        m.startSound()
        m.command("loadfile", s.url, "replace")
        val until = System.currentTimeMillis() + 25_000
        var at = 0.0
        while (System.currentTimeMillis() < until) {
            Thread.sleep(250)
            at = m.get("time-pos")?.toDoubleOrNull() ?: at
            if (at > 2.0) break
        }
        println("PLAYED ${if (live) "station" else "track"} to ${"%.1f".format(at)} s: codec=${m.get("audio-codec-name")} rate=${m.get("audio-params/samplerate")} duration=${m.get("duration")}")
        m.command("stop"); m.end()
        return at > 2.0
    }

    @Test fun audius() = runBlocking {
        if (!on()) return@runBlocking
        val a = Audius(platform())
        val home = a.home()
        home.forEach { r -> println("ROW    ${r.name}: ${r.tracks.take(3).map { "${it.title} – ${it.artist}" }} ${r.items.take(3).map { "${it.kind} ${it.name}" }}") }
        assertTrue(home.first().tracks.isNotEmpty())
        val found = a.search("lofi")
        println("SEARCH tracks=${found.tracks.size} albums=${found.albums.size} artists=${found.artists.size} playlists=${found.playlists.size}")
        assertTrue(found.tracks.isNotEmpty() && found.artists.isNotEmpty())
        val artist = a.page(found.artists.first())
        println("ARTIST ${artist.item.name}: top ${artist.tracks.take(3).map { it.title }} albums ${artist.albums.map { it.name }}")
        val list = home.first { it.items.any { i -> i.kind == MusicKind.Playlist || i.kind == MusicKind.Album } }.items.first()
        val page = a.page(list)
        println("LIST   ${page.item.kind} ${page.item.name}: ${page.tracks.size} tracks")
        assertTrue(page.tracks.isNotEmpty())
        val genre = a.page(MusicItem(MusicKind.Genre, "Electronic", "Electronic", Audius.ID))
        println("GENRE  ${genre.tracks.size}"); assertTrue(genre.tracks.isNotEmpty())
        val t = home.first().tracks.first()
        assertTrue(plays(a.stream(t), false), "Audius's stream didn't play")
    }

    @Test fun radio() = runBlocking {
        if (!on()) return@runBlocking
        val r = RadioBrowser(platform()) { "SG" }
        val home = r.home()
        home.forEach { row -> println("ROW    ${row.name}: ${row.tracks.take(3).map { "${it.title} (${it.artist})" }} ${row.items.take(3).map { it.name }}") }
        val jazz = r.page(MusicItem(MusicKind.Stations, "tag:jazz", "Jazz", RadioBrowser.ID))
        println("JAZZ   ${jazz.tracks.size}"); assertTrue(jazz.tracks.isNotEmpty())
        val found = r.search("BBC")
        println("SEARCH ${found.stations.take(5).map { it.title }}"); assertTrue(found.stations.isNotEmpty())
        // The most heard: one of the first few plays, as a station may be down this hour.
        val stations = home.first().tracks
        assertTrue(stations.take(5).any { s -> runCatching { r.stream(s) }.getOrNull()?.let { println("STATION ${s.title} ${it.url}"); plays(it, true) } == true }, "No station played")
    }

    @Test fun subsonic() = runBlocking {
        if (!on()) return@runBlocking
        val address = System.getenv("SL_SUBSONIC") ?: "https://demo.navidrome.org"
        val s = Subsonic(platform(), "Navidrome", address, System.getenv("SL_USER") ?: "demo", System.getenv("SL_PASS") ?: "demo", "subsonic:test")
        println("SERVER ${s.check()}")
        assertFailsWith<MusicError> { Subsonic(platform(), "x", address, "demo", "wrong", "x").check() }.also { println("WRONG  ${it.message}") }
        val home = s.home()
        home.forEach { r -> println("ROW    ${r.name}: ${r.tracks.take(3).map { it.title }} ${r.items.take(3).map { it.name }}") }
        val album = s.page(home.first { it.items.isNotEmpty() }.items.first())
        println("ALBUM  ${album.item.name} ${album.year}: ${album.tracks.map { it.title }.take(5)} art=${album.item.art != null}")
        assertTrue(album.tracks.isNotEmpty())
        val found = s.search("the")
        println("SEARCH tracks=${found.tracks.size} albums=${found.albums.size} artists=${found.artists.size}")
        found.artists.firstOrNull()?.let { a -> val p = s.page(a); println("ARTIST ${p.item.name}: top ${p.tracks.take(3).map { it.title }} albums ${p.albums.size}") }
        val t = album.tracks.first()
        println("LYRICS ${s.lyrics(t)?.lines()?.take(2)}")
        assertTrue(plays(s.stream(t), false), "Subsonic's stream didn't play")
    }
}

/** A song kept through Downloads from Navidrome's demo, then played from its file: MUSIC=1 ./gradlew :shared:jvmTest --tests '*MusicKeepLive*' */
class MusicKeepLive {
    @Test fun kept() {
        if (System.getenv("MUSIC") == null) return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val dir = File("/tmp/sl-music-keep").apply { deleteRecursively(); mkdirs() }
        val platform = DesktopPlatform(dir, File("/tmp/none"), scope); val store = Store(platform, scope)
        runBlocking(scope.coroutineContext) {
            store.start().join()
            val (server, secret) = checkServer(store, ServerKind.Subsonic, "nd", "https://demo.navidrome.org", "demo", "demo", "")
            store.keepServer(server, secret)
            val source = store.music.sources.all().first { it.id.startsWith("subsonic:") }
            val album = source.page(source.home().first { it.items.isNotEmpty() }.items.first())
            val song = album.tracks.first()
            store.downloads.addSongs(listOf(song))
            val until = System.currentTimeMillis() + 90_000
            while (store.downloads.song(song)?.state.let { it != Saved2.Done && it != Saved2.Failed } && System.currentTimeMillis() < until) delay(500)
            val d = store.downloads.song(song)!!
            println("KEPT   ${d.state} ${d.path} ${d.bytes} bytes ${d.why ?: ""}")
            assertEquals(Saved2.Done, d.state)
            assertTrue(File(d.path!!).length() > 100_000)
            platform.audio()!!.volume(0f)
            store.music.player.play(listOf(song))
            val t0 = System.currentTimeMillis(); while (store.music.player.positionMs < 2000 && System.currentTimeMillis() - t0 < 15_000) delay(200)
            println("PLAYED from its file to ${store.music.player.positionMs} ms")
            assertTrue(store.music.player.positionMs >= 2000)
            store.music.player.stop()
        }
        scope.cancel()
    }
}

/** Words from LRCLIB, and an album's picture from MusicBrainz and the Cover Art Archive: MUSIC=1 ./gradlew :shared:jvmTest --tests '*MusicExtrasLive*' */
class MusicExtrasLive {
    private fun platform() = DesktopPlatform(File("/tmp/sl-music").apply { mkdirs() }, File("/tmp/none"), CoroutineScope(Dispatchers.Default + SupervisorJob()))
    @Test fun lyrics() = runBlocking {
        if (System.getenv("MUSIC") == null) return@runBlocking
        val l = MusicLyrics(platform()) { null }.of(Song("x", "Bohemian Rhapsody", "audius", "Queen", ms = 355_000))
        println("LYRICS timed=${l?.timed} ${l?.lines?.take(3)}")
        assertNotNull(l); assertTrue(l.lines.size > 20)
    }
    @Test fun facts() = runBlocking {
        if (System.getenv("MUSIC") == null) return@runBlocking
        val f = MusicFacts(platform()); val s = Song("y", "Bohemian Rhapsody", "audius", "Queen")
        // MusicBrainz turns away those who ask too often, and sometimes everyone when it is busy: a few tries.
        var got: Song? = null
        repeat(6) { if (got == null) { got = f.fill(s); if (got == null) delay(5000) } }
        println("FACTS album=${got?.album} art=${got?.art}")
        val art = got?.art ?: return@runBlocking println("FACTS MusicBrainz busy, not checked")
        val a = platform().send(art, emptyMap(), null, "GET")
        println("ART    ${a.code} ${a.bytes.size} bytes"); assertTrue(a.ok && a.bytes.size > 5000)
    }
}

/**
 * A list of music sources added by address, as a person adds one: docs/music's example list (an Internet Archive
 * source), served here, added, its source turned on and asked through to a song that plays. MUSIC=1 ./gradlew :shared:jvmTest --tests '*MusicListLive*'
 */
class MusicListLive {
    @Test fun list() {
        if (System.getenv("MUSIC") == null) return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val dir = File("../docs/music").canonicalFile
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { x -> val f = File(dir, x.requestURI.path.trimStart('/')); val b = if (f.isFile) f.readBytes() else ByteArray(0); x.sendResponseHeaders(if (f.isFile) 200 else 404, b.size.toLong().coerceAtLeast(-1)); x.responseBody.use { it.write(b) } }
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val platform = DesktopPlatform(File("/tmp/sl-music-list").apply { deleteRecursively(); mkdirs() }, File("/tmp/none"), scope); val store = Store(platform, scope)
        try { runBlocking(scope.coroutineContext) {
            store.start().join()
            assertEquals("That isn't a list of music sources", store.music.addList("http://127.0.0.1:${server.address.port}/archive.js"))
            assertNull(store.music.addList("http://127.0.0.1:${server.address.port}/list.json"))
            val l = store.saved.musicLists.single(); println("LIST   ${l.name}: ${l.sources.map { it.name }}")
            store.music.install(l.sources.single(), l)
            val src = store.music.sources.all().single { it.id.startsWith("plugin:") }
            val home = src.home(); home.forEach { r -> println("ROW    ${r.name}: ${r.items.take(3).map { it.name }}") }
            assertTrue(home.isNotEmpty() && home.first().items.isNotEmpty())
            val found = src.search("jazz"); println("SEARCH ${found.albums.take(3).map { it.name }}"); assertTrue(found.albums.isNotEmpty())
            val album = home.first { it.name == "78 RPM records" }.items.first()
            val page = src.page(album); println("ALBUM  ${page.item.name} ${page.year}: ${page.tracks.take(3).map { "${it.title} (${it.ms / 1000}s)" }}")
            assertTrue(page.tracks.isNotEmpty())
            platform.audio()!!.volume(0f)
            store.music.player.play(page.tracks)
            val t0 = System.currentTimeMillis(); while (store.music.player.positionMs < 2000 && System.currentTimeMillis() - t0 < 30_000) delay(200)
            println("PLAYED ${page.tracks.first().title} to ${store.music.player.positionMs} ms ${store.music.player.failed ?: ""}")
            assertTrue(store.music.player.positionMs >= 2000)
            store.music.player.stop()
            store.music.removeList(l); assertTrue(store.saved.musicPlugins.isEmpty())
        } } finally { server.stop(0); scope.cancel() }
    }
}
