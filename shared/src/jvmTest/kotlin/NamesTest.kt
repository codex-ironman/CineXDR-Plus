package com.cinexdr

import kotlin.test.*

class NamesTest {
    private fun check(path: String, name: String, year: Int? = null, season: Int? = null, episode: Int? = null) {
        val n = nameOf(path)
        assertEquals(Named(name, year, season, episode).let { listOf(it.name, it.year, it.season, it.episode) }, listOf(n.name, n.year, n.season, n.episode), path)
    }
    @Test fun films() {
        check("Films/Big Test (2019)/Big.Test.2019.1080p.BluRay.x264.mkv", "Big Test", 2019)
        check("Movies/The.Matrix.1999.2160p.UHD.BluRay.REMUX.HDR.HEVC-GROUP.mkv", "The Matrix", 1999)
        check("Movies/Inception (2010) [1080p].mp4", "Inception", 2010)
        check("Movies/Blade Runner 2049 (2017)/Blade Runner 2049 (2017).mkv", "Blade Runner 2049", 2017)
        check("Movies/2001 A Space Odyssey (1968).mkv", "2001 A Space Odyssey", 1968)
        check("Films/Parasite (2019)/movie.mkv", "Parasite", 2019)
        check("Films/Amelie/Amelie.avi", "Amelie")
        check("电影/让子弹飞 (2010).mkv", "让子弹飞", 2010)
        check("Movies/1917.2019.1080p.WEB-DL.mkv", "1917", 2019)
    }
    @Test fun episodes() {
        check("Shows/Breaking Bad/Season 01/Breaking.Bad.S01E02.720p.mkv", "Breaking Bad", null, 1, 2)
        check("Shows/The Office (US)/Season 2/S02E05.mkv", "The Office (US)", null, 2, 5)
        check("TV/Dark/Season 1/Dark - 1x03 - Past and Present.mkv", "Dark", null, 1, 3)
        check("TV/Friends/Season 03/05.mkv", "Friends", null, 3, 5)
        check("TV/Friends/Season 03/Episode 06.mkv", "Friends", null, 3, 6)
        check("Anime/[SubsPlease] Frieren - S01E10 (1080p) [ABCD].mkv", "Frieren", null, 1, 10)
        check("剧集/三体/三体 第02集.mp4", "三体", null, 1, 2)
        check("Shows/Doctor Who 2005/Doctor.Who.2005.S01E01.mkv", "Doctor Who", null, 1, 1)
    }
    @Test fun subtitles() {
        assertEquals("English", subtitleLabel("a/Big.Test.2019.mkv", "a/Big.Test.2019.en.srt"))
        assertEquals("Chinese", subtitleLabel("a/x.mkv", "a/x.chi.ass"))
        assertEquals("Subtitle", subtitleLabel("a/x.mkv", "a/x.srt"))
    }
    @Test fun dates() {
        assertEquals(1796446155000, httpDate("Sat, 05 Dec 2026 04:49:15 GMT"))
        assertEquals(0L, httpDate("Thu, 01 Jan 1970 00:00:00 GMT"))
    }
}
