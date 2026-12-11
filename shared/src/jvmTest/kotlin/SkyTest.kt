package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.*

/** SkyStream's plugins: run as SkyStream runs them, on top of nuvio.js. */
class SkyTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dir = File("/tmp/sl-sky").apply { mkdirs() }
    private val platform = DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope)
    private val kept = HashMap<String, Map<String, String>>()
    private val plugins = SkyPlugins(platform) { k, p -> kept[k] = p }

    private fun sky(name: String, js: String, manifest: String = """{"packageName":"t.$name","name":"$name","version":1,"baseUrl":"https://example.com"}"""): String {
        val f = File(dir, "$name.sky")
        ZipOutputStream(f.outputStream()).use { z -> z.putNextEntry(ZipEntry("plugin.json")); z.write(manifest.toByteArray()); z.putNextEntry(ZipEntry("plugin.js")); z.write(js.toByteArray()) }
        plugins.forget(f.path)
        return f.path
    }
    private fun installed(path: String, prefs: Map<String, String> = emptyMap()) = Installed(PluginInfo("t", "T", "u"), path, emptyList(), null, "t", prefs = prefs)
    private fun call(path: String, fn: String, vararg args: String, prefs: Map<String, String> = emptyMap()) = runBlocking { plugins.call(installed(path, prefs), fn, args.toList(), 10_000) }

    private val template = """
        (function() {
          async function getHome(cb) { cb({ success: true, data: { "Trending": [new MultimediaItem({ title: "A &amp; B", url: manifest.baseUrl + "/a", posterUrl: "p", type: "series" })] } }); }
          async function search(query, cb) { cb({ success: true, data: [new MultimediaItem({ title: query, url: "u/" + query, posterUrl: "", type: "movie", year: 2001 })] }); }
          async function load(url, cb) {
            cb({ success: true, data: new MultimediaItem({ title: "T", url: url, type: "movie", description: "D", episodes: [new Episode({ name: "Full Movie", url: url + "/play", season: 1, episode: 1 })] }) });
          }
          async function loadStreams(url, cb) {
            cb({ success: true, data: [
              new StreamResult({ url: "https://h/x.m3u8", source: "One", quality: "1080p", headers: { Referer: "r" }, subtitles: [{ url: "https://h/e.vtt", label: "English", lang: "en" }] }),
              new StreamResult({ url: "MAGIC_PROXY_v1" + btoa("https://h/y.mp4"), source: "Two", quality: 720, headers: { Origin: "o" } }),
              new StreamResult({ url: "https://h/drm.mpd", source: "Locked", drmKey: "k" })
            ] });
          }
          globalThis.getHome = getHome; globalThis.search = search; globalThis.load = load; globalThis.loadStreams = loadStreams;
        })();
    """

    @Test fun template() = runBlocking {
        val p = sky("template", template)
        val source = Source("T", "t", sky = true)
        val rows = SkyParts.rows(call(p, "getHome"), source)
        assertEquals(listOf("Trending"), rows.map { it.name }); assertEquals("A & B", rows[0].items[0].name); assertEquals("https://example.com/a", rows[0].items[0].url); assertEquals("TvSeries", rows[0].items[0].type)
        assertEquals(listOf(2001), SkyParts.titles(call(p, "search", "dune"), source).map { it.year })
        val d = SkyParts.details(call(p, "load", "https://example.com/m"), Title("T", "https://example.com/m", source.id), source)
        // A film is one episode in SkyStream: played as itself here.
        assertEquals("https://example.com/m/play", d.movieData); assertTrue(d.episodes.isEmpty()); assertEquals("D", d.plot)
        val s = SkyParts.streams(call(p, "loadStreams", "x"), "T", false) { null }
        assertEquals(listOf("https://h/x.m3u8", "https://h/y.mp4"), s.links.map { it.url }); assertEquals(listOf(1080, 720), s.links.map { it.quality })
        assertEquals(listOf("M3U8", "VIDEO"), s.links.map { it.type }); assertEquals(mapOf("Origin" to "o"), s.links[1].headers); assertEquals(listOf("English"), s.subtitles.map { it.lang })
    }

    @Test fun environment() {
        val p = sky("env", """
            async function getHome(cb) {
              var doc = await parseHtml('<div id="x" class="a b" data-film-id="7"><a href="/one">One</a><a href="/two"><b>Two</b></a></div>');
              var links = doc.querySelectorAll('#x a');
              var picked = await parse_html('<p class=q>1</p><p class=q>2</p>', 'p.q', 'class');
              var dom = new JSDOM('<span>s</span>'); await dom.waitForInit();
              var packed = "eval(function(p,a,c,k,e,d){return p}('0 1=\"2\"',3,3,'var|file|https://h/v.m3u8'.split('|'),0,{}))";
              setPreference('seen', 'yes');
              var r = { n: links.length, href: links[1].getAttribute('href'), none: links[0].getAttribute('nope'), text: links[1].textContent, outer: links[1].outerHTML,
                cls: doc.querySelector('#x').className, data: doc.querySelector('#x').dataset.filmId, tag: links[0].tagName, picked: picked.map(function (x) { return x.text + x.attr; }),
                span: dom.window.document.querySelector('span').textContent, re: nativeRegex('a1b22', '\\d+', 0), unpacked: getAndUnpack(packed), same: getAndUnpack('plain'),
                md5: nativeMd5('a'), b64: atob(btoa('hi')), url: new URL('/p?q=1', 'https://h.x/a/b').href, json: nativeJsonExtract('{"a":{"b":[{"c":1},{"c":2}]}}', ['a.b[*].c']),
                kept: getPreference('old'), extract: await nativeExtract('<i>1</i><i>2</i>', { all: { query: 'i' }, one: { query: 'i', first: true } }) };
              var waited = await new Promise(function (ok) { setTimeout(function () { ok(1); }, 50); });
              r.waited = waited;
              return r;
            }
        """)
        val r = call(p, "getHome", prefs = mapOf("old" to "1"))!!.jsonObject
        fun s(k: String) = r[k]!!.let { if (it is JsonPrimitive) it.content else it.toString() }
        assertEquals("2", s("n")); assertEquals("/two", s("href")); assertEquals("null", r["none"].toString()); assertEquals("Two", s("text")); assertEquals("<a href=\"/two\"><b>Two</b></a>", s("outer"))
        assertEquals("a b", s("cls")); assertEquals("7", s("data")); assertEquals("a", s("tag")); assertEquals("""["1q","2q"]""", s("picked")); assertEquals("s", s("span")); assertEquals("""["1","22"]""", s("re"))
        assertEquals("var file=\"https://h/v.m3u8\"", s("unpacked")); assertEquals("plain", s("same")); assertEquals("0cc175b9c0f1b6a831c399e269772661", s("md5")); assertEquals("hi", s("b64"))
        assertEquals("https://h.x/p?q=1", s("url")); assertEquals("""{"a.b[*].c":[1,2]}""", s("json")); assertEquals("1", s("kept")); assertEquals("""{"all":["1","2"],"one":"1"}""", s("extract")); assertEquals("1", s("waited"))
        assertEquals(mapOf("old" to "1", "seen" to "yes"), kept["t"])
    }

    @Test fun faults() {
        val p = sky("faults", """
            function getHome(cb) { cb({ success: false, errorCode: "SITE_OFFLINE", message: "It is down" }); }
            async function search(q, cb) { throw new Error("boom"); }
            function load(url, cb) { setTimeout(function () { cb({ success: true, data: { title: "late", url: url } }); }, 30); }
        """)
        assertEquals("It is down", assertFailsWith<EngineError> { call(p, "getHome") }.message)
        assertEquals("boom", assertFailsWith<EngineError> { call(p, "search", "x") }.message)
        // A callback after a promise that gave nothing is still the answer.
        assertEquals("late", call(p, "load", "u")!!.jsonObject["title"]!!.jsonPrimitive.content)
        assertTrue("loadStreams" in assertFailsWith<EngineError> { call(p, "loadStreams", "u") }.message!!)
    }

    @Test fun lists() {
        val e = listOf(buildJsonObject { put("packageName", "a.b"); put("name", "B"); put("url", "https://x/b.sky"); put("version", 3); putJsonArray("categories") { add("Movies"); add("tvseries"); add("Anime") }; putJsonArray("languages") { add("hi") } })
        assertTrue(SkyParts.isList(e)); assertFalse(SkyParts.isList(listOf(buildJsonObject { put("internalName", "x"); put("url", "u") })))
        val i = SkyParts.plugin(e[0])!!
        assertEquals(listOf("Movie", "TvSeries", "Anime"), i.tvTypes); assertEquals("hi", i.language); assertEquals(3, i.version); assertEquals("a.b", i.internalName)
        assertEquals(listOf("https://cutt.ly/sky-Abc", "https://cutt.ly/sky-abc", "https://cutt.ly/Abc", "https://cutt.ly/abc"), listAddresses("Abc", sky = true))
        assertEquals(listOf("https://x.y/repo.json"), listAddresses("skystream://x.y/repo.json"))
        assertEquals(1080, SkyParts.height(JsonPrimitive("1080p"))); assertEquals(0, SkyParts.height(JsonPrimitive(400))); assertEquals(2160, SkyParts.height(JsonPrimitive("4K")))
    }

    /** Real plugins from SkyStream's lists, only with SKY=1 (SKY_ONLY: by the end of their package name). */
    @Test fun live() = runBlocking {
        if (System.getenv("SKY") == null) return@runBlocking
        val lists = listOf(
            "https://raw.githubusercontent.com/akashdh11/skystream-plugins/main/repo.json",
            "https://raw.githubusercontent.com/arranoust/MiraiExt-SkyStream/main/repo.json",
            "https://raw.githubusercontent.com/Gowaru/kaisen_repo/main/repo.json",
            "https://raw.githubusercontent.com/Niloy-Sarker/skystream-bdix-plugins/main/repo.json",
        )
        val only = System.getenv("SKY_ONLY")
        if (System.getenv("SKY_LOG") != null) platform.scripts.heard = { println("LOG " + it.take(400)) }
        val report = ArrayList<String>()
        for (l in lists) {
            val repo = Json.parseToJsonElement(platform.fetch(l)).jsonObject
            val entries = repo["pluginLists"]!!.jsonArray.flatMap { Json.parseToJsonElement(platform.fetch(it.jsonPrimitive.content)).jsonArray.map { e -> e.jsonObject } }
            assertTrue(SkyParts.isList(entries), l)
            for (info in entries.mapNotNull(SkyParts::plugin).filter { only == null || it.internalName.endsWith(only) }) {
                val line = StringBuilder(info.name.padEnd(16))
                try {
                    // SKY_CODE: a plugin.js of one's own in its place (to look inside one).
                    val path = System.getenv("SKY_CODE")?.let { c -> val got = platform.unzip(java.net.URI(info.url).toURL().readBytes()); sky(info.internalName, File(c).readText(), got.first { it.first.endsWith("plugin.json") }.second.decodeToString()) }
                        ?: platform.download(info.url, info.internalName + ".sky").also { plugins.forget(it) }
                    val source = SkyParts.source(info, info.internalName, plugins.manifestOf(path))
                    val i = Installed(info, path, listOf(source), l, info.internalName)
                    val rows = withTimeout(60_000) { SkyParts.rows(plugins.call(i, "getHome", emptyList(), 45_000), source) }
                    line.append(" home ${rows.size} rows ${rows.sumOf { it.items.size }} titles")
                    val first = rows.flatMap { it.items }.firstOrNull() ?: error("nothing at home")
                    val found = runCatching { SkyParts.titles(plugins.call(i, "search", listOf(first.name.take(12)), 45_000), source) }
                    line.append(" | search ${found.map { it.size.toString() }.getOrElse { "failed: " + it.message?.take(60) }}")
                    val d = SkyParts.details(plugins.call(i, "load", listOf(first.url), 45_000), first, source)
                    line.append(" | load \"${d.title.name.take(20)}\" ${if (d.movieData != null) "film" else "${d.episodes.size} episodes"}")
                    val data = d.movieData ?: d.episodes.first().data
                    val s = SkyParts.streams(plugins.call(i, "loadStreams", listOf(data), 60_000), info.name, true, plugins::keepPlaylist)
                    line.append(" | streams ${s.links.size}: ${s.links.take(2).joinToString { it.type + " " + it.url.take(50) }}")
                } catch (t: Throwable) { line.append(" | FAILED ${t.message?.take(120)}") }
                println("SKY $line"); report += line.toString()
            }
        }
        File(dir, "report.txt").writeText(report.joinToString("\n"))
    }

    /**
     * Through the app itself, only with SKY=1: the list added on the SkyStream tab by its address, two plugins
     * installed, then home, search, a title and its streams as Store asks them. SKY_SHOTS=<dir>: the tab, drawn.
     */
    @OptIn(ExperimentalTestApi::class)
    @Test fun store() {
        if (System.getenv("SKY") == null) return
        val data = File("/tmp/sl-sky-store").apply { deleteRecursively(); mkdirs() }
        val store = Store(DesktopPlatform(data, File("../engine-desktop/lib").canonicalFile, scope), scope)
        runBlocking {
            store.start().join()
            assertTrue(store.addRepo("skystream://raw.githubusercontent.com/akashdh11/skystream-plugins/main/repo.json", sky = true).await(), store.notice)
            val repo = store.saved.repos.single(); assertTrue(repo.sky); assertEquals("Stars", repo.name)
            for (id in listOf("dev.akash.stars.yts", "dev.akash.stars.4khd")) store.toggleInstall(repo.plugins.first { it.internalName == id }, repo).join()
            assertEquals(2, store.saved.installed.size, store.notice)
            val source = store.sources.first { it.name == "4K HD" }; assertTrue(source.sky)
            store.choose(source)
            withTimeout(60_000) { while (store.homeLoading || store.rows.isEmpty()) delay(200) }
            println("STORE home ${store.rows.map { it.name + " " + it.items.size }}")
            val hit = store.search(source, store.rows[0].items[0].name)?.items.orEmpty(); println("STORE search ${hit.size}")
            val d = store.details(store.rows[0].items[0])
            val data = d.movieData ?: d.episodes.first().data
            val s = store.links(d.title, data)
            println("STORE ${d.title.name}: ${d.episodes.size} episodes, ${s.links.size} streams, first ${s.links.firstOrNull()}")
            assertTrue(s.links.isNotEmpty())
        }
        val shots = System.getenv("SKY_SHOTS") ?: return
        File(shots).mkdirs()
        for (lang in listOf("en", "ta", "zh")) {
            runBlocking { Lang.use(lang) }
            for ((name, screen) in listOf<Pair<String, @androidx.compose.runtime.Composable (Nav) -> Unit>>(
                "tab" to { nav -> ExtensionsScreen(remember { Screen.Extensions(Kind.SkyStream) }, nav) },
                "list" to { nav -> ListScreen(remember { Screen.InList(store.saved.repos[0].url) }, nav) },
                "settings" to { nav -> SettingsScreen(nav) },
            )) runComposeUiTest {
                val nav = Nav()
                setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides true) { Box(Modifier.size(960.dp, 540.dp).background(Ink.base)) { screen(nav) } } }
                waitForIdle(); Thread.sleep(1500); waitForIdle()
                val png = org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes
                File(shots, "sky-$name-$lang.png").writeBytes(png)
            }
        }
        runBlocking { Lang.use("en") }
    }

    /** solveCaptcha(siteKey, url): the token the app's browser got for the site's captcha, or a rejection with why. */
    @Test fun captcha() = runBlocking {
        var asked = ""
        val js = """(function(){ async function search(q, cb) { var t; try { t = await solveCaptcha("0x4AAAAAAA", "https://example.com/p"); } catch (e) { t = "no: " + e; } cb({ success: true, data: [new MultimediaItem({ title: t, url: "u", posterUrl: "", type: "movie" })] }); } globalThis.search = search; })();"""
        val p = sky("captcha", js); val source = Source("T", "t", sky = true)
        platform.scripts.captcha = { k, u -> asked = "$k $u"; "tok" }
        assertEquals(listOf("tok"), SkyParts.titles(call(p, "search", "x"), source).map { it.name }); assertEquals("0x4AAAAAAA https://example.com/p", asked)
        platform.scripts.captcha = { _, _ -> null }
        assertEquals(listOf("no: The captcha was not answered"), SkyParts.titles(call(p, "search", "x"), source).map { it.name })
        // The box is the key's kind: Turnstile, hCaptcha, reCAPTCHA.
        assertTrue("turnstile.render" in captchaScript("0x4AAAAAAA")); assertTrue("hcaptcha.render" in captchaScript("10000000-ffff-ffff-ffff-000000000001")); assertTrue("grecaptcha.render" in captchaScript("6LeIxAcTAAAAAJcZVRqyHh71UMIEGNQ_MXjiZKhI"))
    }
}
