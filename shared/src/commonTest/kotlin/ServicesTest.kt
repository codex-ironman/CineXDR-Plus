package com.cinexdr

import kotlin.test.*

class ServicesTest {
    @Test fun openSubtitles() {
        val l = parseOs("""{"data":[{"id":"1","attributes":{"release":"X.S01E02","files":[{"file_id":77}]}},{"attributes":{"files":[]}}]}""", "Korean")
        assertEquals(listOf("os:77"), l.map { it.url }); assertEquals("Korean", l[0].lang); assertTrue("X.S01E02" in l[0].note!!); assertTrue(parseOs("<html>", "x").isEmpty())
    }
    @Test fun subdl() {
        val l = parseSubdl("""{"status":true,"subtitles":[{"release_name":"pack","url":"/subtitle/a.zip?api_key=q"},{"release_name":"other","url":"/b.zip","episode":3},{"release_name":"mine","url":"/subtitle/c.zip","episode":5},{"release_name":"range","url":"/d.zip","episode_from":1,"episode_end":6},{"release_name":"far","url":"/e.zip","episode_from":7,"episode_end":9}]}""", "English", 5)
        assertEquals(listOf("subdl:https://dl.subdl.com/subtitle/c.zip", "subdl:https://dl.subdl.com/subtitle/a.zip", "subdl:https://dl.subdl.com/d.zip"), l.map { it.url })
        assertTrue(parseSubdl("""{"status":false}""", "English", 5).isEmpty())
    }
    @Test fun subSource() {
        val t = """{"data":[{"movieId":1,"title":"Show","season":1},{"movieId":9,"title":"Other","season":2},{"movieId":2,"title":"Show","season":2}]}"""
        assertEquals("2", sourceTitle(t, 2)); assertEquals("1", sourceTitle(t, null)); assertEquals("1", sourceTitle(t, 7)); assertNull(sourceTitle("{}", 1))
        val l = parseSource("""{"data":[{"subtitleId":5,"releaseInfo":["Show.S02E04","Show.S02E05.WEB"]},{"subtitleId":6,"releaseInfo":["Show.S01E05"]},{"subtitleId":7,"releaseInfo":["Show.S02"]}]}""", "English", 2, 5)
        assertEquals(listOf("subsource:5"), l.map { it.url }); assertTrue("S02E05" in l[0].note!!)
    }
    @Test fun files() {
        val n = listOf("__MACOSX/._a.srt", "read.txt", "Show.S01E04.srt", "Show.S01E05.ass"); assertEquals("Show.S01E05.ass", pickFile(n, 1, 5)); assertNull(pickFile(n, 1, 9)); assertEquals("a.srt", pickFile(listOf("a.srt"), 1, 9)); assertEquals("Show.S01E04.srt", pickFile(n, null, null))
        assertTrue(namesEpisode("Show - Episode 05", 1, 5)); assertTrue(namesEpisode("x.s2.e5.mkv", 2, 5)); assertFalse(namesEpisode("x.s1e5", 2, 5)); assertFalse(namesEpisode("Show.1080p", 1, 5))
    }
    @Test fun mineFirst() { assertEquals(listOf("Korean", "English"), parseOnlineSubtitles("""{"subtitles":[{"lang":"eng","url":"a"},{"lang":"kor","url":"b"}]}""", "Korean").map { it.lang }) }
}
