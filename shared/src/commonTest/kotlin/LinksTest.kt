package com.cinexdr

import kotlin.test.*

class LinksTest {
    @Test fun read() {
        assertEquals(Link(Gives.List, "cloudstreamrepo://a.b/repo.json"), parseLink("cloudstreamrepo://a.b/repo.json"))
        assertEquals(Link(Gives.List, "https://a.b/r.json"), parseLink("cinexdr://repo?url=https%3A%2F%2Fa.b%2Fr.json"))
        assertEquals(Link(Gives.List, "csasian"), parseLink("cinexdr://repo/?url=csasian"))
        assertEquals(Link(Gives.List, "https://a.b/r.json", listOf("Kisskh", "KokoTV")), parseLink("CineXDR+://install?repo=https://a.b/r.json&plugin=Kisskh,%20KokoTV"))
        assertTrue(parseLink("cinexdr://install?repo=csasian&plugin=all")!!.all)
        assertEquals(Link(Gives.Sync, "393770"), parseLink("cinexdr://sync?code=393770")); assertEquals(Link(Gives.Pair, "123456"), parseLink("cinexdr://pair?pin=123%20456"))
        assertNull(parseLink("cinexdr://sync?code=12345")); assertNull(parseLink("cinexdr://pair?pin=abcdef"))
        assertEquals(Gives.Addon, parseLink("stremio://a.b/manifest.json")!!.gives); assertEquals(Gives.Nuvio, parseLink("nuvio://a.b")!!.gives); assertEquals(Gives.List, parseLink("https://cs.repo/?a.b/r.json")!!.gives)
        assertEquals("中", parseLink("cinexdr://install?repo=a&plugin=%E4%B8%AD")!!.plugins[0])
        for (bad in listOf("", "https://a.b/r.json", "cinexdr://", "cinexdr://install?plugin=a", "cinexdr://repo?url=", "cinexdr://delete?url=a", "cinexdr://repo?url=file:///etc/x", "cinexdr://repo?url=javascript:x", "cinexdr://repo?url=a%20b", "intent://x")) assertNull(parseLink(bad), bad)
    }
    @Test fun tips() {
        assertEquals("https://buymeacoffee.com/latrixz", tipLink("\u0000\u0018buymeacoffee.com/latrixz\u0000x")); assertEquals("https://ko-fi.com/ann_b", tipLink("see https://www.ko-fi.com/ann_b."))
        assertEquals("https://github.com/sponsors/x1", tipLink("https://github.com/sponsors/x1\u0000")); assertNull(tipLink("https://github.com/Latrixz")); assertNull(tipLink("https://ko-fi.com/widget\u0000 patreon.com/ "))
    }
    @Test fun named() {
        val all = listOf(PluginInfo("Kisskh", "Kisskh Asia", "u"), PluginInfo("KokoTvProvider", "KokoTV", "u"), PluginInfo("Off", "Off", "u", status = 0))
        fun of(vararg n: String) = named(all, Link(Gives.List, "", n.toList())).map { it.internalName }
        assertEquals(listOf("Kisskh"), of("kisskh")); assertEquals(listOf("KokoTvProvider"), of("koko tv")); assertEquals(listOf("Kisskh"), of("Kisskh", "kisskh asia")); assertEquals(emptyList(), of("no")); assertEquals(listOf("Kisskh", "KokoTvProvider"), of("all"))
    }
    @Test fun music() {
        val l = parseLink("cinexdr://music?url=https%3A%2F%2Fexample.org%2Fmusic%2Flist.json&source=archive,Free%20Radio")!!
        assertEquals(Gives.Music, l.gives); assertEquals("https://example.org/music/list.json", l.address); assertEquals(listOf("archive", "Free Radio"), l.plugins)
        assertEquals(emptyList(), parseLink("cinexdr://music?url=https://example.org/l.json")!!.plugins)
        assertNull(parseLink("cinexdr://music?url=javascript:alert(1)"))
    }
}
