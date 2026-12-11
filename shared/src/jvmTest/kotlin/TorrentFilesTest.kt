package com.cinexdr

import java.io.File
import kotlin.test.*

class TorrentFilesTest {
    /** Made here: one file, with trackers; and its info hash worked out apart from the reader. */
    @Test fun made() {
        val info = "d6:lengthi1234e4:name9:Film .mkv12:piece lengthi16384e6:pieces20:${"a".repeat(20)}e"
        val t = "d8:announce30:udp://tracker.example.org:133713:announce-listll30:udp://tracker.example.org:1337el25:https://t.example.com/annee4:info${info}e".encodeToByteArray()
        val m = magnetOfTorrent(t)!!
        val hash = java.security.MessageDigest.getInstance("SHA-1").digest(info.encodeToByteArray()).joinToString("") { "%02x".format(it) }
        assertEquals("magnet:?xt=urn:btih:$hash&dn=Film%20.mkv&tr=udp%3A%2F%2Ftracker.example.org%3A1337&tr=https%3A%2F%2Ft.example.com%2Fann", m)
        assertEquals("Film .mkv", nameOfMagnet(m))
        assertNull(magnetOfTorrent("not a torrent".encodeToByteArray())); assertNull(magnetOfTorrent(ByteArray(0)))
    }
    /** Real ones, where they were fetched (/tmp/tt), against their published hashes. */
    @Test fun real() {
        for ((f, hash) in listOf("bbb" to "dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c", "sintel" to "08ada5a7a6183aae1e09d831df6748d566095a10")) {
            val file = File("/tmp/tt/$f.torrent").takeIf { it.isFile } ?: continue
            val m = magnetOfTorrent(file.readBytes())!!
            println("MAGNET $m".take(200))
            assertTrue(m.startsWith("magnet:?xt=urn:btih:$hash"), m)
        }
    }
    /** A pack: its files read from the .torrent, its episodes in order, and the first of them played, not the largest. */
    @Test fun pack() {
        fun f(path: String) = "d6:lengthi${100 + path.length}e4:pathl${path.split('/').joinToString("") { "${it.encodeToByteArray().size}:$it" }}ee"
        val paths = listOf("Season 2/The.Show.S02E01.mkv", "Season 1/The.Show.S01E10.mkv", "Season 1/The.Show.S01E02.mkv", "Season 1/The.Show.S01E01.Sample.mkv",
            "Season 1/The.Show.S01E01.mkv", "Season 1/The.Show.S01E01.srt", "Extras/Behind the scenes.mkv")
        val info = "d5:filesl${paths.joinToString("") { f(it) }}e4:name8:The Show12:piece lengthi16384e6:pieces20:${"a".repeat(20)}e"
        val bytes = "d4:info${info}e".encodeToByteArray()
        val files = filesOfTorrent(bytes)
        assertEquals(paths.map { "The Show/$it" }, files.map { it.path })
        val magnet = magnetOfTorrent(bytes)!!
        val eps = torrentEpisodes(magnet, files)
        assertEquals(listOf("The Show S01E01", "The Show S01E02", "The Show S01E10", "The Show S02E01", "Behind the scenes"), eps.map { it.name })
        assertEquals(listOf(1 to 1, 1 to 2, 1 to 10, 2 to 1, null to null), eps.map { it.season to it.number })
        val first = directStreams(eps[0].data).links.single()
        assertEquals("The.Show.S01E01.mkv", first.file); assertEquals(4, soOf(first.url)); assertEquals(TORRENT, first.type)
        assertEquals("The Show/Season 1/The.Show.S01E01.mkv", pickFile(files, null, null)!!.path)
        assertEquals("The Show/Season 1/The.Show.S01E02.mkv", pickFile(files, first.file?.replace("01.mkv", "02.mkv"), null)!!.path)
        assertEquals("The Show/Season 2/The.Show.S02E01.mkv", pickFile(files, null, 0)!!.path)
        // A film with its extras still plays the film.
        assertEquals("Film.mkv", pickFile(listOf(TorrentFile("0", "Trailer.mkv", 10), TorrentFile("1", "Film.mkv", 1000)), null, null)!!.path)
        // One file: no list.
        assertTrue(torrentEpisodes(magnet, files.take(1)).isEmpty())
    }
    @Test fun places() {
        assertEquals(3 to 7, placeOfFile("Show/Show.S03E07.1080p.WEB.x265.mkv"))
        assertEquals(2 to 5, placeOfFile("Show 2x05 Name.mkv"))
        assertEquals(null to null, placeOfFile("Film.2019.1920x1080.H.264.mkv"))
        assertEquals(4 to 12, placeOfFile("Show/Season 4/Episode 12.mkv"))
        assertEquals(null to 5, placeOfFile("[Group] Anime - 05 [1080p].mkv"))
        assertEquals(1 to 3, placeOfFile("Show/S01/03 - Name.mp4"))
        assertEquals(2 to 9, placeOfFile("剧/第2季/第09集.mp4"))
    }
    /** A source's parts ("Episode 29.1", counted 30) take no picture, and what comes after them takes its own by its name. */
    @Test fun parts() {
        assertEquals("29.1", numberInName("Episode 29.1")); assertEquals("29", numberInName("29")); assertEquals("9", numberInName("第09集")); assertEquals("5", numberInName("EP 05"))
        assertNull(numberInName("Episode 5: The end")); assertNull(numberInName("Pilot"))
        val looks = Store.Looks(1, (1..31).associate { (1 to it) to EpisodeLook(null, "p$it", null) })
        fun e(name: String?, n: Int) = Episode(name, null, n, "$n", null, null, null)
        assertEquals("p29", looks.of(e("Episode 29", 29))?.picture); assertNull(looks.of(e("Episode 29.1", 30)))
        assertEquals("p30", looks.of(e("Episode 30", 31))?.picture); assertEquals("p31", looks.of(e(null, 31))?.picture)
        val t = Title("A drama", "u", "P/S")
        assertEquals("Episode 29.1", lookName(t, e("Episode 29.1", 30), null)); assertNull(lookTitle(t, e("Episode 29.1", 30), null)); assertEquals("29.1", shownNumber(e("Episode 29.1", 30)))
        assertEquals("Red Tide", lookName(t, e("Episode 3", 3), EpisodeLook("Red Tide", null, null)))
    }
    @Test fun names() {
        assertEquals("The Mentalist" to null, showOfPack("The.Mentalist.S01-S07.COMPLETE.1080p.WEB-DL.x265"))
        assertEquals("Queen of Tears" to 2024, showOfPack("Queen.of.Tears.2024.S01.1080p.NF.WEB-DL"))
        assertEquals("Hidden Love" to null, showOfPack("[Group] Hidden Love (Complete) 1080p"))
        assertEquals("Moving" to null, showOfPack("Moving Season 1 Complete"))
        assertEquals(2, seasonInName("Moving Season 2")); assertEquals(2, seasonInName("Squid Game S2")); assertEquals(3, seasonInName("Love Like the Galaxy 第3季"))
        assertEquals(2, seasonInName("Attack on Titan 2nd Season")); assertNull(seasonInName("Queen of Tears")); assertNull(seasonInName("Sisters"))
    }
    @Test fun played() {
        assertTrue(isPlayable("magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c&dn=Big+Buck+Bunny"))
        val s = directStreams("magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c&dn=Big+Buck+Bunny").links.single()
        assertEquals(TORRENT, s.type); assertEquals("Big Buck Bunny", s.name)
        // CineStream writes the file meant as "index", not BEP 53's "so".
        assertEquals(3, soOf("magnet:?xt=urn:btih:dd82&dn=dd82&tr=udp%3A%2F%2Ft&index=3")); assertEquals(2, soOf("magnet:?xt=urn:btih:dd82&so=2")); assertNull(soOf("magnet:?xt=urn:btih:dd82"))
        assertEquals("Big Buck Bunny", directTitle("magnet:?xt=urn:btih:dd82&dn=Big+Buck+Bunny", null).name)
    }
}

/** TORRENT_FILE=<a .torrent> plays it as the app does: its magnet through TorrServer, then mpv, for a few seconds. */
class TorrentFileLive {
    @Test fun plays() {
        val file = System.getenv("TORRENT_FILE")?.let(::File) ?: return
        val native = File("../desktopApp/native/macos").canonicalPath
        System.setProperty("streamlah.native", native)
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        val platform = DesktopPlatform(File("/tmp/tt/data").apply { mkdirs() }, File("/tmp/none"), scope)
        val magnet = magnetOfTorrent(file.readBytes())!!
        val stream = directStreams(magnet).links.single()
        val torrents = Torrents(platform, { Keys() }, { true })
        kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.Main) {
            val t0 = System.currentTimeMillis()
            val ready = torrents.playable(stream)
            println("READY  ${ready.url} in ${System.currentTimeMillis() - t0} ms")
            val p = mpvVideo(okhttp3.OkHttpClient(), File("/tmp/tt/subs"), 0, false)
            p.size(640, 360); p.look(Prefs(volume = 0)); p.open(ready, emptyList(), 0, false, 0)
            val t1 = System.currentTimeMillis()
            while (System.currentTimeMillis() - t1 < 60_000 && !(p.showing && p.positionMs > 3000)) kotlinx.coroutines.delay(100)
            println("MPV    showing=${p.showing} pos=${p.positionMs}/${p.durationMs} h=${p.height} fail=${p.failure}")
            p.frame?.let { File("/tmp/tt/frame.png").writeBytes(it.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes) }
            assertTrue(p.showing && p.positionMs > 0)
            p.release(); kotlinx.coroutines.delay(500)
        }
    }
}
