package com.cinexdr

import kotlin.test.Test
import kotlin.test.assertEquals

class PlaylistTest {
    @Test fun reads() {
        val text = """
            #EXTM3U x-tvg-url="http://e.pg"
            #EXTINF:-1 tvg-id="cnn" tvg-logo="https://l.png" group-title="News;World",CNN, Headlines
            #EXTVLCOPT:http-user-agent=Box/1
            #EXTVLCOPT:http-referrer=https://site/
            https://a.example/live/cnn/index.m3u8
            #EXTINF:-1 group-title="Undefined",Bare
            http://b.example/live/123|User-Agent=Kodi%2F20&Referer=https://r/
            #EXTINF:-1,Not a stream
            notes.txt
            http://c.example/film.ts
        """.trimIndent()
        val c = parseM3u(text, "u", "List")
        assertEquals(listOf("CNN, Headlines", "Bare", "film"), c.map { it.title.name })
        assertEquals("News", c[0].group); assertEquals("https://l.png", c[0].title.poster); assertEquals("", c[1].group)
        val s0 = directStreams(c[0].title.url).links[0]
        assertEquals("M3U8", s0.type); assertEquals("Box/1", s0.headers["User-Agent"]); assertEquals("https://site/", s0.headers["Referer"])
        val s1 = directStreams(c[1].title.url).links[0]
        assertEquals("http://b.example/live/123", s1.url); assertEquals("M3U8", s1.type); assertEquals("Kodi/20", s1.headers["User-Agent"]); assertEquals("https://r/", s1.headers["Referer"])
        assertEquals("VIDEO", directStreams(c[2].title.url).links[0].type)
        assertEquals(LIVE, c[0].title.source); assertEquals("Live", c[0].title.type)
    }

    @Test fun flags() {
        assertEquals("\uD83C\uDDF8\uD83C\uDDEC", flagOf("sg")); assertEquals(flagOf("GB"), flagOf("uk")); assertEquals("", flagOf("x1"))
        assertEquals("sg", iptvCountry(IPTV_ORG + "sg.m3u")); assertEquals(null, iptvCountry("https://a/b.m3u"))
    }
}
