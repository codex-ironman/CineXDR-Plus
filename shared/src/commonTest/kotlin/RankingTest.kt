package com.cinexdr

import kotlin.test.*

class RankingTest {
    private fun s(name: String, q: Int, url: String = "https://x.example/$name", type: String = "VIDEO") = Stream(name, url, q, type, emptyMap(), false)

    /** "What suits this device" starts at 1080p (720p on a weak one), before a 4K one; "Best there is" and a size chosen stay. */
    @Test fun suitsTheDevice() {
        assertEquals(1080, mostFor(0, false)); assertEquals(720, mostFor(0, true)); assertEquals(2160, mostFor(2160, false)); assertEquals(480, mostFor(480, true))
        val uhd = s("4K", 2160); val fhd = s("1080p", 1080); val hd = s("720p", 720)
        assertEquals(listOf(fhd, hd, uhd), ranked(listOf(uhd, hd, fhd), mostFor(0, false)))
        assertEquals(listOf(uhd, fhd, hd), ranked(listOf(hd, uhd, fhd), mostFor(2160, false)))
    }

    @Test fun readyBeforeSize() {
        // A debrid copy ready to play comes before one the service must fetch first, even a larger one, and before a torrent;
        // between those two, as between torrents, the one with more seeders.
        val ready = s("[RD+] Torrentio 1080p", 1080); val fetch = s("[RD download] Torrentio 2160p", 2160); val torrent = s("Torrentio 2160p 👤 900", 2160, "magnet:?xt=urn:btih:a", TORRENT)
        assertEquals(listOf(ready, torrent, fetch), ranked(listOf(fetch, torrent, ready), 0))
        assertEquals(0, readiness(s("[RD⚡] Comet", 1080))); assertEquals(2, readiness(s("[RD⬇️] Comet", 1080))); assertEquals(2, readiness(s("MediaFusion ⏳ 4k", 2160)))
        assertEquals(1, readiness(s("Vidcloud", 1080))); assertEquals(2, readiness(s("1080p uncached", 1080)))
        // Within one size, a ready copy before a plain address.
        assertEquals("[TB+] 1080p", ranked(listOf(s("Server 1080p", 1080), s("[TB+] 1080p", 1080)), 0).first().name)
    }

    /** As StreamPlay named them for Interstellar (StreamsLive): "Instant(Download)" is a plain download, not a debrid copy ready. */
    @Test fun streamPlaysNames() {
        val remux = s("UHDMovies Driveseed[Instant(Download)] [BLURAY REMUX TS AVC X264 DDP 5.1 DTS-HD] [33.74GB]", 1080)
        val uhd = s("UHDMovies Driveseed[Instant(Download)] [UHD BLURAY X265 DDP5.1 PROPER] [25.54GB]", 1080)
        val hub = s("Hblinks HubCloud [Instant Download] BLURAY X264 [3.68 GB]", 1080); val vidy = s("Vidy [Miami]", 1080)
        assertEquals(1, readiness(remux)); assertEquals(1, readiness(hub)); assertTrue(playsAtOnce(remux))
        // Tens of GB go after the rest of their size; as they came otherwise.
        assertEquals(listOf(hub, vidy, remux, uhd), ranked(listOf(remux, uhd, hub, vidy), 1080))
        assertEquals(33.74, gigabytesIn(remux.name)); assertEquals(3.68, gigabytesIn(hub.name)); assertEquals(0.5, gigabytesIn("x 512 MB")); assertNull(gigabytesIn("Vidy [Miami] 1080p"))
        assertEquals(1.5, gigabytesIn("💾 1,5 GiB")); assertTrue(isHuge(s("x [9 GB]", 1080), weak = true)); assertFalse(isHuge(s("x [9 GB]", 1080), weak = false))
    }

    @Test fun camsLast() {
        val cam = s("Movie 2025 HDCAM 1080p", 1080); val web = s("Movie 2025 WEB-DL 480p", 480)
        assertEquals(listOf(web, cam), ranked(listOf(cam, web), 0))
        assertFalse(playsAtOnce(cam)); assertTrue(playsAtOnce(web)); assertFalse(isJunk(s("Camera Obscura 1080p", 1080)))
    }

    @Test fun hostsThatPlay() {
        val a = s("A 1080p", 1080, "https://cdn1.good.example/v.m3u8"); val b = s("B 1080p", 1080, "https://edge.bad.example/v.m3u8"); val c = s("C 720p", 720, "https://cdn.new.example/v")
        val records = mapOf("good.example" to HostRecord(2.0, false), "bad.example" to HostRecord(0.1, true))
        // One that has never played here goes after the others, even a smaller one; between equals, the one that plays more.
        assertEquals(listOf(a, c, b), ranked(listOf(b, c, a), 0, host = { records[it] }))
        assertEquals(listOf(a, b), ranked(listOf(b, a), 0, host = { records[it]?.let { r -> HostRecord(r.score, false) } }))
    }

    @Test fun heavyOnWeak() {
        val hevc = s("1080p HEVC x265", 1080); val avc = s("1080p x264", 1080)
        assertEquals(avc, ranked(listOf(hevc, avc), 0, weak = true).first()); assertEquals(hevc, ranked(listOf(hevc, avc), 0, weak = false).first())
        assertTrue(isHeavy(s("2160p DV", 2160), weak = false)); assertFalse(isHeavy(s("2160p DV HDR10", 2160), weak = false))
    }

    @Test fun seedersBreakTies() {
        val few = s("Torrent 1080p 👤 3", 1080, "magnet:?a", TORRENT); val many = s("Torrent 1080p 👤 400", 1080, "magnet:?b", TORRENT)
        assertEquals(many, ranked(listOf(few, many), 0).first())
    }

    @Test fun personsWords() {
        val rd = s("[RD+] Torrentio 1080p", 1080); val vid = s("Vidcloud 720p", 720); val cam = s("Movie HDCAM 2160p", 2160); val hevc = s("Server 2160p HEVC", 2160)
        // The first word wins over the next, both over the rest; one to play last goes after everything, cams included.
        assertEquals(listOf(vid, rd, cam, hevc), ranked(listOf(rd, vid, cam, hevc), 0, wanted = Wanted("vidcloud, RD+", "hevc")))
        // A pattern between slashes, its comma kept; one that isn't a pattern is taken as written.
        assertEquals(listOf(hevc, rd), ranked(listOf(rd, hevc), 0, wanted = Wanted("/\\b(4k|2160p){1,2}/", "")))
        assertEquals(listOf(vid, rd), ranked(listOf(rd, vid), 0, wanted = Wanted("/[oops/, vidcloud", "")))
        assertEquals(2, Wanted.termsOf(" RD+ , , /a{1,2}/ ").size); assertTrue(Wanted("", " ").none)
        // A torrent's file name counts too.
        val pack = Stream("Torrentio 1080p", "magnet:?c", 1080, TORRENT, emptyMap(), false, "Show.S01E02.REMUX.mkv")
        assertEquals(pack, ranked(listOf(rd, pack), 0, wanted = Wanted("remux", "")).first())
    }

    @Test fun hosts() {
        assertEquals("vidcloud.co.uk", streamHost("https://cdn3.vidcloud.co.uk:443/a/b.m3u8?x=1")); assertEquals("real-debrid.com", streamHost("https://33-4.download.real-debrid.com/d/X/file.mkv"))
        assertEquals("10.0.0.2", streamHost("http://10.0.0.2:8090/stream")); assertNull(streamHost("magnet:?xt=urn:btih:a")); assertNull(streamHost("file:///a.mp4"))
    }

    /** The languages chosen for the sound: the first's before the second's, before one that says none, before one that says only others; cam-filmed still last. */
    @Test fun soundLanguages() {
        val eng = s("Server ENG 1080p", 1080); val hin = s("Hindi 720p", 720); val plain = s("Vidcloud 1080p", 1080); val tam = s("Tamil 1080p", 1080); val multi = s("Multi 1080p", 1080)
        val cam = s("Hindi HDCAM 1080p", 1080)
        assertEquals(listOf(hin, eng, plain, multi, tam, cam), ranked(listOf(tam, plain, cam, eng, multi, hin), 0, sound = listOf("Hindi", "English")))
        assertEquals(listOf(eng, plain, multi, tam, hin), ranked(listOf(eng, hin, plain, tam, multi), 0, sound = listOf("English 2")))
        // None chosen: as before.
        assertEquals(ranked(listOf(tam, plain, eng), 0), ranked(listOf(tam, plain, eng), 0, sound = emptyList()))
    }
}
