package com.cinexdr

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** Discover: directories and indexes read, lists merged, what each is for said, and one installed as from its list. */
class DiscoverTest {
    private val cs = Repo("https://cs/repo.json", "Asian list", plugins = listOf(
        PluginInfo("Kisskh", "Kisskh", "https://cs/k.cs3", 3, 1, null, "en", null, listOf("AsianDrama", "TvSeries")),
        PluginInfo("Otaku", "Otaku", "https://cs/o.cs3", 1, 1, "Anime from Otaku, subbed and dubbed.", "id", null, listOf("Anime", "AnimeMovie", "Movie")),
        PluginInfo("Gone", "Gone", "https://cs/g.cs3", 1, 0, null, "en", null, listOf("Movie")),
        PluginInfo("Late", "Late", "https://cs/l.cs3", 1, 1, null, "en", null, listOf("Movie", "NSFW")),
    ))
    private val manga = Repo("https://m/index.pb", "Keiyoushi", plugins = listOf(PluginInfo("eu.mangadex", "MangaDex", "a.apk", 5, 1, "1.4.5", "ja", null, listOf("Manga"), jar = "a.jar")), manga = true)
    private val novels = Repo(NovelParts.LIST, "LNReader", plugins = listOf(PluginInfo("royal", "Royal Road", "r.js", 2_001_000, 1, null, "en", null, listOf("Novel"))), novel = true)
    private val subs = Collected("https://subs.example/manifest.json", Addon("https://subs.example", "Subs", "1.0", resources = listOf(AddonResource("subtitles", listOf("movie", "series")))), types = listOf("movie", "series"))

    /** Nuvio's community page as its site gets it from Notion: a table's rows, and a link outside them. */
    private val NOTION = """{"p":{"value":{"value":{"type":"text","properties":{"title":[["here",[["a","https://www.google.com"]]]]}}}},
        "h":{"value":{"value":{"type":"table_row","properties":{"@J":[["Repo",[["b"]]]],"Xz":[["Language",[["b"]]]]}}}},
        "a":{"value":{"value":{"type":"table_row","properties":{"@J":[["Arabic sources",[["a","https://ar.example/nuvio/"]]]],"Xz":[["Arabic"]]}}}},
        "n":{"value":{"value":{"type":"table_row","properties":{"@J":[["Nuvio",[["a","${Directory.NUVIO}"]]]]}}}},
        "l":{"value":{"value":{"type":"table_row","properties":{"@J":[["Mine",[["a","http://127.0.0.1:17410/saved/manifest.json"]]]]}}}}}"""

    @Test fun directories() {
        assertEquals(listOf(DirList("cloudstream", "https://a/r.json"), DirList("mihon", "https://m/index.pb"), DirList("stremio", "https://s/manifest.json")),
            Directory.read("https://d/x.json", """{"lists":[{"kind":"cloudstream","url":"https://a/r.json"},{"url":"https://m/index.pb"},"https://s/manifest.json",{"kind":"x","url":"ftp://no"}]}"""))
        // An ecosystem's own index given as the directory is that one alone.
        assertEquals(listOf(DirList("cloudstream", Directory.CLOUDSTREAM)), Directory.read(Directory.CLOUDSTREAM, """[{"url":"https://a/repo.json","verified":true},"https://b/repo.json"]"""))
        assertEquals(listOf(DirList("stremio", Directory.STREMIO)), Directory.read(Directory.STREMIO, """[{"transportUrl":"https://a/manifest.json","manifest":{}}]"""))
        assertEquals(listOf(DirList("stremio", Directory.STREMIO_COMMUNITY)), Directory.read(Directory.STREMIO_COMMUNITY, """{"addons":[{"transportUrl":"https://a/manifest.json","manifest":{}}]}"""))
        assertEquals("stremio", Directory.kindAt(Directory.STREMIO_COMMUNITY))
        assertEquals(listOf("https://b/manifest.json"), Directory.addons("""{"addons":[{"transportUrl":"https://b/manifest.json","manifest":{"id":"b","name":"B","version":"1","resources":["stream"],"types":["movie"]}}]}""").map { it.url })
        assertEquals(listOf(DirList("nuvio", Directory.NUVIO)), Directory.read(Directory.NUVIO, """{"name":"N","scrapers":[]}"""))
        // Nuvio's community page: its table's links, a folder's as its manifest, none to a computer's own or outside the table.
        assertEquals(listOf("https://ar.example/nuvio/manifest.json", Directory.NUVIO), Directory.nuvioLists(NOTION))
        assertEquals(listOf(DirList("nuvio", Directory.NUVIO_COMMUNITY)), Directory.read(Directory.NUVIO_COMMUNITY, NOTION))
        assertEquals("nuvio", Directory.kindAt(Directory.NUVIO_COMMUNITY)); assertEquals(emptyList(), Directory.nuvioLists("<html>"))
        assertEquals(listOf(DirList("lnreader", NovelParts.LIST)), Directory.read(NovelParts.LIST, """[{"id":"a","site":"https://a","url":"https://a.js","name":"A"}]"""))
        assertEquals(listOf(DirList("mihon", Directory.MIHON)), Directory.read(Directory.MIHON, "\u0000binary"))
        assertEquals(listOf(DirList("cloudstream", "https://a/repo.json")), Directory.read("https://a/repo.json", """{"name":"A","pluginLists":[]}"""))
        assertNull(Directory.read("https://a/page", "<html>")); assertNull(Directory.read("https://a/x.json", """{"name":"A"}"""))
        assertEquals(listOf("https://a/repo.json", "https://b/repo.json"), Directory.lists("""[{"url":"https://a/repo.json","verified":true},"https://b/repo.json","http://plain/no.json","https://b/repo.json"]"""))
        val addons = Directory.addons("""[{"transportUrl":"https://t.example/manifest.json","manifest":{"id":"t","name":"Torrents here","version":"2","description":"Streams from torrents","resources":["stream"],"types":["movie"],"behaviorHints":{"configurable":true,"configurationRequired":true}}},
            {"transportUrl":"http://127.0.0.1:11470/manifest.json","manifest":{"id":"l","name":"Local","resources":["stream"],"types":["movie"]}}]""")
        assertEquals(listOf("Torrents here"), addons.map { it.addon.name }); assertTrue(addons.single().setup)
    }

    @Test fun merged() {
        val all = offersOf(listOf(ListRead(cs.url, cs.name, cs), ListRead(manga.url, manga.name, manga), ListRead(novels.url, novels.name, novels), ListRead("https://api/c.json", "Stremio", addons = listOf(subs)),
            // The same list twice, as a directory may name it: once.
            ListRead(cs.url, cs.name, cs)))
        assertEquals(listOf("Kisskh", "Otaku", "Gone", "Late", "MangaDex", "Royal Road", "Subs"), all.map { it.name })
        fun of(n: String) = all.first { it.name == n }
        assertEquals(listOf(Purpose.Films, Purpose.Asian), of("Kisskh").purposes); assertEquals(Ecosystem.CloudStream, of("Kisskh").eco)
        assertEquals(false, of("Gone").working); assertEquals(true, of("Kisskh").working); assertNull(of("MangaDex").working)
        assertTrue(of("Late").nsfw); assertEquals(listOf(Purpose.Manga), of("MangaDex").purposes); assertEquals("1.4.5", of("MangaDex").version); assertNull(of("MangaDex").about)
        assertEquals("2.1.0", of("Royal Road").version); assertEquals(listOf(Purpose.Subtitles, Purpose.Films).toSet(), of("Subs").purposes.toSet())
        // Where manga can't be read, there is none of it.
        assertFalse(offersOf(listOf(ListRead(manga.url, manga.name, manga)), reads = false).any())
    }

    @Test fun whatItsFor() {
        val all = offersOf(listOf(ListRead(cs.url, cs.name, cs), ListRead(manga.url, manga.name, manga), ListRead(novels.url, novels.name, novels), ListRead("https://api/c.json", "Stremio", addons = listOf(subs))))
        fun of(n: String) = whatFor(all.first { it.name == n })
        // The maker's words where there are any; else made from what its list says.
        assertEquals("Anime from Otaku, subbed and dubbed.", of("Otaku"))
        assertEquals("Asian dramas and shows, in English", of("Kisskh"))
        assertEquals("Manga to read, in Japanese", of("MangaDex"))
        assertEquals("Novels to read, in English", of("Royal Road"))
        assertEquals("Subtitles for what you play", of("Subs"))
        assertEquals("Anime and films, in Indonesian", madeFor(purposesOf(listOf("Anime", "Movie")), "id", Ecosystem.CloudStream))
        assertEquals("Films and series to watch", madeFor(purposesOf(listOf("Movie")), null, Ecosystem.CloudStream))
        assertEquals("Titles to watch, in German", madeFor(emptyList(), "de", Ecosystem.CloudStream))
        // Said in the app's language.
        Lang.words = mapOf("Asian dramas and shows, in {1}" to "Drama Asia, dalam {1}", "English" to "Inggeris")
        try { assertEquals("Drama Asia, dalam Inggeris", of("Kisskh")) } finally { Lang.words = emptyMap() }
    }

    @Test fun search() {
        val all = offersOf(listOf(ListRead(cs.url, cs.name, cs), ListRead(manga.url, manga.name, manga), ListRead("https://api/c.json", "Stremio", addons = listOf(subs))))
        fun find(q: String) = all.filter { matches(it, q) }.map { it.name }
        assertEquals(listOf("Kisskh"), find("korean drama"))
        assertEquals(listOf("Otaku"), find("anime"))
        assertEquals(listOf("MangaDex"), find("manhwa"))
        assertEquals(listOf("Subs"), find("subtitles"))
        assertEquals(listOf("MangaDex"), find("japanese manga"))
        assertEquals(all.size, find("  ").size)
        // A name or words searched for: its name first, then its maker's words.
        val otaku = all.first { it.name == "Otaku" }; val kisskh = all.first { it.name == "Kisskh" }
        assertTrue(score(otaku, "otaku") > score(otaku, "dubbed")); assertEquals(0, score(kisskh, "otaku"))
        // A language asked: its own first, then a site in another that has that language's dramas.
        assertTrue(score(kisskh, "english drama") > score(kisskh, "korean drama"))
    }

    /** "Hindi dramas", "中文电影", "Anime with English subtitles": a language and a kind, whatever else is said with them. */
    @Test fun asked() {
        val more = Repo("https://x/repo.json", "X", plugins = listOf(
            PluginInfo("Bolly", "Bolly", "u", 1, 1, null, "hi", null, listOf("Movie", "TvSeries")),
            PluginInfo("Youku", "Youku", "u", 1, 1, null, "zh", null, listOf("Movie")),
            PluginInfo("HiAnime", "HiAnime", "u", 1, 1, null, "en", null, listOf("Anime")),
            PluginInfo("Sports", "Sports", "u", 1, 1, "Football and more, live", "en", null, listOf("Live")),
        ))
        val all = offersOf(listOf(ListRead(cs.url, cs.name, cs), ListRead(more.url, more.name, more), ListRead(manga.url, manga.name, manga)))
        fun find(q: String) = scorer(q).let { how -> all.map { it to how(it) }.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first.name } }
        assertEquals(listOf("Bolly"), find("Hindi dramas"))
        assertEquals(listOf("Youku", "Kisskh"), find("中文电影"))
        assertEquals(listOf("Youku", "Kisskh"), find("Chinese movies"))
        assertEquals(listOf("HiAnime"), find("Anime with English subtitles"))
        assertEquals(listOf("Kisskh"), find("韩剧"))
        assertEquals(listOf("Sports"), find("Live football"))
        assertEquals(listOf("MangaDex"), find("日本のマンガ"))
        assertEquals(listOf("Bolly"), find("bollywood"))
        // What isn't a language or a kind still helps one come first, but keeps none out.
        assertEquals(listOf("Youku", "Kisskh"), find("4k chinese movies"))
        // The examples Discover shows, in every language the app has, ask what they ask in English.
        val lang = java.io.File("src/commonMain/composeResources/files/lang")
        val english = searchExamples.associateWith { Asking.asked(it).let { a -> a.languages to a.kinds.toSet() } }
        for (f in lang.listFiles()!!.filter { it.extension == "json" }) {
            Lang.words = kotlinx.serialization.json.Json.decodeFromString<Map<String, String>>(f.readText())
            try { for (e in searchExamples) assertEquals(english[e], Asking.asked(tr(e)).let { a -> a.languages to a.kinds.toSet() }, "${f.name}: ${tr(e)}") }
            finally { Lang.words = emptyMap() }
        }
    }

    /** An extension is found by its name written without spaces, and by the sites it reads, as typed or as a link. */
    @Test fun bySite() {
        val list = MangaParts.repo("https://m/index.pb", kotlinx.serialization.json.Json.parseToJsonElement("""{"name":"Keiyoushi","extensions":[
            {"name":"Read Comics Online","package":"eu.kanade.tachiyomi.extension.en.readcomicsonline","apk":"r.apk","lang":"en","versionName":"1.6.5","sites":["https://readcomicsonline.ru"]},
            {"name":"ReadComicsOnline.lol","package":"eu.kanade.tachiyomi.extension.en.readcomicsonlinelol","apk":"l.apk","lang":"en","versionName":"1.6.1","sites":["https://readcomicsonline.lol"]},
            {"name":"MangaDex","package":"eu.kanade.tachiyomi.extension.all.mangadex","apk":"d.apk","lang":"all","versionName":"1.4.5","sites":["https://mangadex.org"]}]}""") as kotlinx.serialization.json.JsonObject)
        assertEquals(listOf("https://readcomicsonline.ru"), list.plugins[0].sites)
        val all = offersOf(listOf(ListRead(list.url, list.name, list), ListRead(novels.url, novels.name, novels.copy(plugins = novels.plugins.map { it.copy(sites = listOf("https://www.royalroad.com")) }))))
        fun find(q: String) = scorer(q).let { how -> all.map { it to how(it) }.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first.name } }
        assertEquals(listOf("Read Comics Online"), find("ReadComicsOnline.ru"))
        assertEquals(listOf("Read Comics Online"), find("https://readcomicsonline.ru/comic/batman-2016"))
        assertEquals(listOf("Read Comics Online", "ReadComicsOnline.lol"), find("ReadComicsOnline").sorted())
        assertEquals(listOf("ReadComicsOnline.lol"), find("readcomicsonline.lol"))
        assertEquals(listOf("MangaDex"), find("mangadex.org"))
        assertEquals(listOf("Royal Road"), find("royalroad.com"))
        assertEquals(listOf("Royal Road"), find("royalroad"))
        assertEquals(emptyList(), find("readcomicsonline.com"))
    }

    /** Start here: CineXDR+'s picks as the lists have them, from their own list first, why with each; those no list has are left out. */
    @Test fun picks() {
        val csa = Repo(Directory.CSASIAN, "CS Asian", plugins = listOf(PluginInfo("Kisskh", "Kisskh", "https://a/k.cs3", 1, 1, null, "en", null, listOf("AsianDrama"))))
        val other = Repo("https://o/repo.json", "Other", plugins = listOf(PluginInfo("Kisskh", "Kisskh", "https://o/k.cs3", 1, 1, null, "en", null, listOf("AsianDrama")), PluginInfo("AniKoto", "AniKoto", "u", 1, 1, null, "en", null, listOf("Anime"))))
        val got = picked(offersOf(listOf(ListRead(other.url, other.name, other), ListRead(csa.url, csa.name, csa))))
        assertEquals(listOf("Kisskh", "AniKoto"), got.map { it.first.name })
        assertEquals(Directory.CSASIAN, got[0].first.list); assertEquals("https://o/repo.json", got[1].first.list)
        assertEquals("Asian dramas the day they air, with subtitles", got[0].second)
    }

    /** What kind each is, said first on its page: a source of its own on Home, or one that works behind the others. */
    @Test fun roles() {
        val cat = Collected("https://c/manifest.json", Addon("https://c", "Catalogs", catalogs = listOf(AddonCatalog("movie", "top", "Top")), resources = listOf(AddonResource("catalog"))))
        val streams = Collected("https://t/manifest.json", Addon("https://t", "Streams", resources = listOf(AddonResource("stream", listOf("movie")))))
        val nuvio = NuvioList("https://n/manifest.json", "N", "1", listOf(Scraper("x", "X", "x.js")))
        val all = offersOf(listOf(ListRead(cs.url, cs.name, cs), ListRead(manga.url, manga.name, manga), ListRead("s", "Stremio", addons = listOf(cat, streams, subs)), ListRead(nuvio.url, nuvio.name, nuvio = nuvio)))
        fun of(n: String) = all.first { it.name == n }.role
        assertEquals(Role.Source, of("Kisskh")); assertEquals(Role.Source, of("MangaDex")); assertEquals(Role.Source, of("Catalogs"))
        assertEquals(Role.Behind, of("Streams")); assertEquals(Role.Behind, of("X")); assertEquals(Role.Subtitles, of("Subs"))
        assertEquals("A source on Home", all.first { it.name == "Kisskh" }.roleTitle); assertEquals("Works behind the scenes", all.first { it.name == "X" }.roleTitle)
    }

    @Test fun addresses() {
        for (t in listOf("https://raw.githubusercontent.com/x/y/repo.json", "cloudstreamrepo://a.b/repo.json", "stremio://torrentio.strem.fun/manifest.json", "nuvio://n.b", "github.com/x/y/raw/repo.json")) assertTrue(looksLikeAddress(t), t)
        for (t in listOf("korean drama", "csasian", "4k", "anime with english subtitles", "中文电影")) assertFalse(looksLikeAddress(t), t)
    }

    /** Aniyomi's anime extensions: of their own kind, for anime, a source on Home; where the manga host can't run, none of them. */
    @Test fun aniyomi() {
        val anime = Repo("https://a/index.min.json", "Anime repo", plugins = listOf(PluginInfo("eu.kanade.tachiyomi.animeextension.en.gg", "AnimeGG", "gg.apk", 14, 1, "14.1", "en", null, listOf(MangaParts.ANIME), anime = true)), manga = true, anime = true)
        val all = offersOf(listOf(ListRead(anime.url, anime.name, anime), ListRead(manga.url, manga.name, manga)))
        val gg = all.first { it.name == "AnimeGG" }
        assertEquals(Ecosystem.Aniyomi, gg.eco); assertEquals(listOf(Purpose.Anime), gg.purposes); assertEquals(Role.Source, gg.role); assertEquals("14.1", gg.version)
        assertEquals(Ecosystem.Mihon, all.first { it.name == "MangaDex" }.eco)
        assertEquals("Anime series and films, in English", whatFor(gg))
        assertTrue(matches(gg, "anime")); assertTrue(matches(gg, "Anime with English subtitles"))
        assertFalse(offersOf(listOf(ListRead(anime.url, anime.name, anime)), reads = false).any())
        // Read by default, as the owner chose: Aniyomi publishes no list of its own.
        assertTrue(Directory.usual.contains(DirList("aniyomi", Directory.ANIYOMI)))
        assertEquals(listOf(DirList("aniyomi", "https://a/index.min.json")), Directory.read("https://d/x.json", """{"lists":[{"kind":"aniyomi","url":"https://a/index.min.json"}]}"""))
    }

    @Test fun recentlyUpdated() {
        val a = offersOf(listOf(ListRead(cs.url, cs.name, cs)))
        val first = seenAt(emptyMap(), a, 100)
        assertTrue(first.values.all { it.second == 0L })
        val newer = cs.copy(plugins = cs.plugins.map { if (it.name == "Otaku") it.copy(version = 2) else it })
        val then = seenAt(first, offersOf(listOf(ListRead(cs.url, cs.name, newer))), 200)
        assertEquals(200L, then.values.first { it.first == "2" }.second); assertEquals(3, then.values.count { it.second == 0L })
    }

    /** Installed from Discover: its list is added quietly, and it is installed as from the list, so Installed has both. */
    @Test fun installs() = runBlocking<Unit> {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val web = mapOf(
            // CS Asian, first of the usual lists.
            Directory.CSASIAN to """{"name":"CS Asian","pluginLists":["https://csa/plugins.json"]}""",
            "https://csa/plugins.json" to """[{"internalName":"Dramacool","name":"Dramacool","url":"https://csa/d.cs3","version":1,"tvTypes":["AsianDrama"],"language":"en"}]""",
            Directory.CLOUDSTREAM to """["https://cs/repo.json","https://dead/repo.json"]""",
            "https://cs/repo.json" to """{"name":"Asian list","pluginLists":["https://cs/plugins.json"]}""",
            "https://cs/plugins.json" to """[{"internalName":"Kisskh","name":"Kisskh","url":"https://cs/k.cs3","version":3,"tvTypes":["AsianDrama"],"language":"en"}]""",
            Directory.STREMIO to """[{"transportUrl":"https://subs.example/manifest.json","manifest":{"id":"s","name":"Subs","version":"1","resources":["subtitles"],"types":["movie"]}}]""",
            // The community's list, an add-on catalog: Subs again (taken from Stremio's) and Torrentio, which Stremio's leaves out.
            Directory.STREMIO_COMMUNITY to """{"addons":[{"transportUrl":"https://subs.example/manifest.json","manifest":{"id":"s","name":"Subs","version":"1","resources":["subtitles"],"types":["movie"]}},{"transportUrl":"https://torrentio.example/manifest.json","manifest":{"id":"t","name":"Torrentio","version":"0.0.15","description":"Provides torrent streams","resources":["stream"],"types":["movie","series"]}}]}""",
            "https://subs.example/manifest.json" to """{"id":"s","name":"Subs","version":"1","resources":["subtitles"],"types":["movie"]}""",
            "https://own/repo.json" to """{"name":"CS Asian","pluginLists":["https://own/plugins.json"]}""",
            "https://own/plugins.json" to """[{"internalName":"Kissasian","name":"Kissasian","url":"https://own/k.cs3","version":1,"tvTypes":["AsianDrama"],"language":"en"}]""",
            Directory.NUVIO to """{"name":"Nuvio providers","version":"1","scrapers":[{"id":"uhd","name":"UHDMovies","filename":"uhd.js","description":"4K films","supportedTypes":["movie"],"contentLanguage":["en"]},{"id":"old","name":"Old one","filename":"old.js","enabled":false}]}""",
            // Nuvio's community page: a list of its own, and Nuvio's again (there once).
            Directory.NUVIO_COMMUNITY to NOTION,
            "https://ar.example/nuvio/manifest.json" to """{"name":"Arabic sources","version":"1","scrapers":[{"id":"cima","name":"Cima","filename":"cima.js","supportedTypes":["movie","tv"],"contentLanguage":["ar"]}]}""",
            "https://v3-cinemeta.strem.io/manifest.json" to """{"id":"c","name":"Cinemeta","version":"3","resources":["catalog","meta"],"types":["movie","series"],"catalogs":[{"type":"movie","id":"top","name":"Popular"}]}""",
            NovelParts.LIST to """[{"id":"royal","name":"Royal Road","site":"https://rr","url":"https://rr.js","version":"1.0.0","lang":"English"}]""",
        )
        val files = HashMap<String, String>()
        val p = object : Platform by DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope) {
            override suspend fun fetch(url: String) = web[url] ?: throw java.io.IOException("HTTP 404")
            override suspend fun follow(url: String) = url to fetch(url)
            override suspend fun read(name: String) = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override suspend fun engine(request: String) = """{"id":1,"result":{"providers":[{"name":"Kisskh","hasMainPage":true,"sections":[]}]}}"""
            override suspend fun download(url: String, name: String) = "p"
            override suspend fun delete(path: String) {}
            override suspend fun tip(path: String) = ""
            override val reads = false
        }
        val s = Store(p, scope); s.start().join()
        val d = s.discovery
        // A list the person added, which no index names: theirs, first.
        assertTrue(s.addRepo("https://own/repo.json").await())
        d.open(); withTimeout(10_000) { while (d.loading || d.offers.isEmpty()) delay(20) }
        assertEquals(listOf("Kissasian", "Dramacool", "Kisskh", "Subs", "Torrentio", "UHDMovies", "Old one", "Cima", "Royal Road"), d.offers.map { it.name }); assertEquals(1, d.unreached)
        assertNotNull(files[Discovery.FILE])
        val k = d.offers.first { it.name == "Kisskh" }
        assertFalse(d.installed(k)); assertEquals(1, s.saved.repos.size)
        d.install(k).join()
        assertTrue(d.installed(k)); assertEquals(listOf("https://own/repo.json", "https://cs/repo.json"), s.saved.repos.map { it.url }); assertEquals(listOf("Kisskh"), s.installedOf(s.saved.repos[1]).map { it.info.name })
        assertEquals(Directory.STREMIO, d.offers.first { it.name == "Subs" }.list)
        d.offers.first { it.name == "Torrentio" }.let { t -> assertEquals("stremio-addons.net", t.listName); assertTrue(Purpose.Torrents in t.purposes) }
        val a = d.offers.first { it.name == "Subs" }; d.install(a).join(); assertTrue(d.installed(a)); assertEquals(listOf("Subs"), s.saved.addons.map { it.name })
        d.remove(k).join(); assertFalse(d.installed(k)); assertEquals(2, s.saved.repos.size)
        // Its list taken away here, it goes from Discover's own; added again, it is back.
        s.removeRepo(s.saved.repos[0], false).join(); d.ownChanged(); withTimeout(5000) { while (d.offers.any { it.name == "Kissasian" }) delay(20) }
        s.addRepo("https://own/repo.json").await(); d.ownChanged(); withTimeout(5000) { while (d.offers.none { it.name == "Kissasian" }) delay(20) }
        // A Nuvio scraper: its list added with it alone on, and Cinemeta for its titles; one its list has off is down.
        val uhd = d.offers.first { it.name == "UHDMovies" }; assertEquals(listOf(Purpose.Films), uhd.purposes); assertEquals("en", uhd.language)
        assertNotNull(d.not(d.offers.first { it.name == "Old one" }))
        d.install(uhd).join(); assertTrue(d.installed(uhd))
        val l = s.saved.nuvio.single(); assertEquals(listOf("uhd"), l.scrapers.filter(l::on).map { it.id }); assertTrue(s.saved.addons.any { it.name == "Cinemeta" })
        // An add-on added that no collection has is in Discover too.
        d.ownChanged(); withTimeout(5000) { while (d.offers.none { it.name == "Cinemeta" }) delay(20) }; assertTrue(d.installed(d.offers.first { it.name == "Cinemeta" }))
        d.remove(uhd).join(); assertFalse(d.installed(uhd)); assertEquals(1, s.saved.nuvio.size); d.install(uhd).join()
        // Read again on another start, from what was kept.
        val again = Store(p, scope); again.start().join(); again.discovery.open(); withTimeout(10_000) { while (again.discovery.offers.isEmpty()) delay(20) }
        assertEquals(10, again.discovery.offers.size)
    }
}
