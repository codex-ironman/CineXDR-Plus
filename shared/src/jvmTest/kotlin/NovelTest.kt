package com.cinexdr

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/** LNReader's plugins, run as LNReader runs them: on lnreader.js over nuvio.js. */
class NovelTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dir = File("/tmp/sl-novel").apply { mkdirs() }
    private val platform = DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope)
    private val kept = HashMap<String, Map<String, String>>()
    private val plugins = NovelPlugins(platform) { k, p -> kept[k] = p }

    private fun plugin(name: String, js: String): Installed {
        val f = File(dir, "$name.js"); f.writeText(js); plugins.forget(f.path)
        return Installed(PluginInfo(name, name, "u", tvTypes = listOf(NovelParts.KIND)), f.path, emptyList(), null, name)
    }
    private fun call(i: Installed, fn: String, vararg args: JsonElement) = runBlocking { plugins.call(i, fn, JsonArray(args.toList()), 60_000) }

    // As a plugin is written in TypeScript and built: CommonJS, its class the default export.
    private val made = """
        "use strict";
        var __awaiter = function (t, a, P, g) { return new (P || (P = Promise))(function (res, rej) { var it = g.apply(t, a || []); function step(r) { r.done ? res(r.value) : Promise.resolve(r.value).then(function (v) { step(it.next(v)); }, rej); } step(it.next()); }); };
        Object.defineProperty(exports, "__esModule", { value: true });
        var cheerio_1 = require("cheerio"); var fetch_1 = require("@libs/fetch"); var storage_1 = require("@libs/storage");
        var novelStatus_1 = require("@libs/novelStatus"); var dayjs = require("dayjs"); var htmlparser2_1 = require("htmlparser2");
        var P = (function () {
          function P() { this.id = "made"; this.name = "Made"; this.site = "https://example.com/"; this.version = "1.0.0"; this.filters = { sort: { type: "Picker", value: "new", label: "Sort", options: [] } }; }
          P.prototype.popularNovels = function (page, o) { return Promise.resolve([{ name: "A &amp; B " + page + " " + o.showLatestNovels + " " + o.filters.sort.value, path: "/n/a", cover: "https://example.com/a.jpg" }]); };
          P.prototype.searchNovels = function (q, page) { return Promise.resolve([{ name: q, path: "/n/" + q }]); };
          P.prototype.parseNovel = function (path) {
            var ${'$'} = cheerio_1.load('<div class="s"><p>One</p><p>Two &amp; three</p></div><ul><li><a href="/c/1">Chapter 1</a></li><li><a href="/c/2">Chapter 2</a></li></ul>');
            var chapters = ${'$'}('li a').map(function (i, e) { return { name: ${'$'}(e).text(), path: ${'$'}(e).attr('href'), releaseTime: dayjs('2024-01-02').format('YYYY-MM-DD') }; }).get();
            storage_1.storage.set('seen', path);
            return Promise.resolve({ name: "Made", path: path, summary: ${'$'}('.s').html(), status: novelStatus_1.NovelStatus.Completed, genres: "Action, Fantasy", totalPages: 2, chapters: chapters });
          };
          P.prototype.parsePage = function (path, page) { return Promise.resolve({ chapters: [{ name: "Chapter " + page + "0", path: "/c/" + page + "0" }] }); };
          P.prototype.parseChapter = function (path) {
            var texts = []; var p = new htmlparser2_1.Parser({ ontext: function (t) { texts.push(t); } }); p.write("<b>Hi</b> there"); p.end();
            var ${'$'} = cheerio_1.load('<div id="c"><p>' + texts.join('') + '</p><script>x()</script><p class="ad">Ad</p></div>');
            ${'$'}('.ad, script').remove(); ${'$'}('p').removeAttr('class');
            return Promise.resolve(${'$'}('#c').html() + '<p>' + (storage_1.storage.get('seen') || '') + '</p>');
          };
          return P;
        }());
        exports.default = new P();
    """

    @Test fun made() {
        val i = plugin("made", made)
        val source = NovelParts.source(PluginInfo("made", "Made", "u", tvTypes = listOf(NovelParts.KIND)), "made")
        val home = NovelParts.page(call(i, "popular", JsonPrimitive(1), JsonPrimitive(true), JsonObject(emptyMap())), source)
        assertEquals("A & B 1 true new", home.items.single().name)
        assertEquals("/n/x", NovelParts.page(call(i, "search", JsonPrimitive("x"), JsonPrimitive(1)), source).items.single().url)
        val d = NovelParts.details(call(i, "novel", JsonPrimitive("/n/a")), Title("Made", "/n/a", source.id), source)
        assertEquals(listOf("Chapter 1", "Chapter 2", "Chapter 20"), d.episodes.map { it.name })
        assertEquals("2024-01-02", d.episodes[0].plot)
        assertEquals("One  Two & three", d.plot)
        assertEquals("Completed", d.status); assertEquals(listOf("Action", "Fantasy"), d.tags)
        assertEquals("""{"created"""", kept["made"]?.get("seen")?.take(10))
        val i2 = i.copy(prefs = kept["made"].orEmpty())
        val html = (call(i2, "chapter", JsonPrimitive("/c/1")) as JsonPrimitive).content
        assertEquals(listOf(Passage.Text("Hi there"), Passage.Text("/n/a")), passages(html))
    }

    @Test fun sentencesOfAParagraph() {
        fun said(t: String) = sentences(t).map { t.substring(it.first, it.last + 1).trim() }
        assertEquals(listOf("“Run!” he said.", "Mr. Lin didn't move…", "Why?"), said("“Run!” he said. Mr. Lin didn't move… Why?"))
        assertEquals(listOf("他来了。", "你呢？", "好"), said("他来了。你呢？好"))
        assertEquals(listOf("No stop at the end"), said("No stop at the end"))
    }

    /** The Mac's own voice says a sentence and is stopped in the middle of another: `NOVEL_SAY=1`. */
    @Test fun macSays() {
        if (System.getenv("NOVEL_SAY") == null) return
        val v = desktopVoice() ?: error("no voice")
        runBlocking {
            val english = voicesFor(v.voices(), "en", "en-US")
            println("english voices: " + english.joinToString { "${it.name} ${it.language} ${it.female} q${it.quality}" })
            println("chosen: " + voiceFor(v.voices(), null, "en", "en-US"))
            assertTrue(english.isNotEmpty())
            // A voice as it comes tells its words (a premium one tells none: its sentence alone is lit).
            val plain = english.first { it.quality == 0 }.id
            val t = System.currentTimeMillis()
            val said = "Reading aloud works."; val words = mutableListOf<String>()
            v.say(said, "en", 1.2f, plain) { a, b -> words += said.substring(a, b) }
            val took = System.currentTimeMillis() - t
            println("said in $took ms, words $words"); assertTrue(took in 300..8000)
            assertEquals(listOf("Reading", "aloud", "works"), words.distinct().map { it.trimEnd('.') })
            val best = mutableListOf<String>()
            v.say(said, "en", 1.2f, null) { a, b -> best += said.substring(a, b) }
            println("best voice's words: $best"); assertTrue(best.none { ' ' in it })
            // Longer than its line of 80: the places it tells start over, the words found here only go on.
            val long = "This is a rather long sentence that goes on and on, well past the width of any ordinary terminal window, to the end."
            val at = mutableListOf<Int>()
            v.say(long, "en", 2f, plain) { a, _ -> at += a }
            println("long: ${at.size} words at $at")
            assertTrue(at.size > 15 && at == at.sorted() && at.last() > 80, at.toString())
            val s = System.currentTimeMillis()
            withTimeoutOrNull(700) { v.say("This one is a long sentence that is stopped well before it can come to its end, as a pause would stop it.", "en", 1f, null) { _, _ -> } }
            println("stopped after ${System.currentTimeMillis() - s} ms"); assertTrue(System.currentTimeMillis() - s < 1500)
        }
    }

    /** The same stamps edge-tts's drm.py makes for these times. */
    @Test fun edgeStamp() {
        assertEquals("B538F7BBB3CD8361-E46801D7149FAB338E06D8EE425515989069F4E177D2D6E7B0E7B586BD9F1D86", EdgeToken.at(1765000000.0))
        assertEquals("D1ED396B9DB4DDE0-F2FEAFF428358223F6D93535AF40369B3C231351F8CF92942DF5E0B51DF5F8A3", EdgeToken.at(1765123456.7))
        assertEquals("99E54519B490BE5C-E162DB0977FBDCB9B86DD8148BF1BCDC3C0303176CE39852A42B415935C20654", EdgeToken.at(1800000000.0))
        assertEquals("2CD23A2CA0B2595A-F3C846C370E05F9CC83ACC5F995C5F5D87A4D0F14CE8936A0F902E64099E38A2", EdgeToken.at(1700000000.0))
    }

    /** Microsoft's online voices, asked as Edge asks: `NOVEL_ONLINE=1`. */
    @Test fun online() {
        if (System.getenv("NOVEL_ONLINE") == null) return
        runBlocking {
            val all = OnlineVoices.voices()
            println("online voices: ${all.size}; en-SG: " + all.filter { it.language == "en-SG" }.joinToString { "${it.name} ${it.female}" })
            val said = "Reading aloud, online, works."
            for (f in listOf("audio-24khz-48kbitrate-mono-mp3", "raw-24khz-16bit-mono-pcm", "riff-24khz-16bit-mono-pcm")) {
                val r = runCatching { OnlineVoices.say(said, "edge:en-US-AvaNeural", 1f, f) }
                println("$f: " + r.fold({ "${it.sound.size} bytes, words " + it.words.joinToString { (ms, a, b) -> "${said.substring(a, b)}@$ms" } }, { "FAILED ${it.message}" }))
            }
        }
    }

    /** An online voice through the app's own mpv, its words lit as it says them; then off, nothing online: `NOVEL_ONLINE=1`. */
    @Test fun onlineSays() {
        if (System.getenv("NOVEL_ONLINE") == null) return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val v = OnlineVoice(desktopVoice(), DesktopSound(), File(dir, "voice")) { "en-SG" }
        runBlocking {
            v.online = true
            val best = voiceFor(v.voices(), null, "en", "en-SG")
            println("automatic, online on: $best")
            val said = "This is an online voice, reading a novel aloud for you."
            val lit = mutableListOf<Pair<String, Long>>(); val t = System.currentTimeMillis()
            v.prepare(said, "en", 1f, "edge:en-US-AvaNeural")
            v.say(said, "en", 1f, "edge:en-US-AvaNeural") { a, b -> lit += said.substring(a, b) to System.currentTimeMillis() - t }
            println("said in ${System.currentTimeMillis() - t} ms; lit " + lit.joinToString { "${it.first}@${it.second}" })
            assertTrue(lit.size >= 8 && lit.last().second - lit.first().second > 1500, lit.toString())
            v.online = false
            assertTrue(v.voices().none { it.id.startsWith(OnlineVoices.PREFIX) })
        }
    }

    @Test fun passagesOfAPage() {
        val got = passages("""<h2>Chapter 3</h2><p>First&nbsp;line<br>second</p><div><img data-src="//img.example/a.png"></div><script>no()</script><p> </p><p>Last</p>""")
        assertEquals(listOf(Passage.Text("Chapter 3", true), Passage.Text("First line"), Passage.Text("second"), Passage.Picture("https://img.example/a.png"), Passage.Text("Last")), got)
    }

    @Test fun list() {
        val entries = Json.parseToJsonElement("""[{"id":"royalroad","name":"Royal Road","site":"https://www.royalroad.com/","lang":"English","version":"2.3.5","url":"https://x/royalroad.js","iconUrl":"https://x/i.png"},{"id":"ar","name":"Ar","site":"https://ar/","lang":"‎العربية","version":"10.0.1","url":"https://x/ar.js"}]""").jsonArray.map { it.jsonObject }
        assertTrue(NovelParts.isList(entries))
        val r = NovelParts.repo(NovelParts.LIST, entries)
        assertTrue(r.novel); assertEquals("LNReader", r.name)
        assertEquals(listOf("en", "ar"), r.plugins.map { it.language })
        assertEquals(2_003_005, r.plugins[0].version); assertEquals(10_000_001, r.plugins[1].version)
    }

    /** Through the app's own Store, as a person would: `NOVEL_STORE=webnovel ./gradlew :shared:jvmTest --tests '*NovelTest.store*'`. */
    @Test fun store() {
        val id = System.getenv("NOVEL_STORE") ?: return
        val home = File("/tmp/sl-novel-store").apply { deleteRecursively(); mkdirs() }
        val s = Store(DesktopPlatform(home, File("../engine-desktop/lib").canonicalFile, scope), scope)
        runBlocking {
            s.start().join()
            assertTrue(s.addRepo("lnreader://repo/add?url=" + NovelParts.LIST).await(), s.notice)
            val repo = s.saved.repos.single { it.novel }
            println("list: ${repo.name}, ${repo.plugins.size} plugins")
            s.toggleInstall(repo.plugins.first { it.internalName == id }, repo).join()
            val source = s.homeSources.single { it.novel }
            println("installed: ${source.id}; notice ${s.notice}")
            s.choose(source)
            withTimeout(90_000) { while (s.rows.isEmpty() && s.homeError == null) delay(200) }
            assertEquals(null, s.homeError)
            println("home: " + s.rows.joinToString { "${it.name} (${it.items.size})" })
            val more = s.pages(s.rows[0])!!
            val t = s.rows[0].items[0]
            val d = s.details(t)
            println("title: ${d.title.name}, ${d.episodes.size} chapters, ${d.tags.take(4)}, ${d.status}, plot ${d.plot?.take(60)}")
            val text = s.novelChapter(d.title, d.episodes[0])
            println("chapter 1: ${text.size} passages, ${text.filterIsInstance<Passage.Text>().take(2).map { it.text.take(50) }}")
            assertTrue(text.isNotEmpty())
            s.opened(t, d.episodes[0]); s.watched(t, d.episodes[0], 400, 1000, .4f)
            val p = s.progress(t)!!
            assertEquals(.4f, p.within); assertTrue(resume(p) is Screen.Novel)
            val found = s.search(source, t.name.split(' ').first())
            println("search: ${found?.items?.size}")
            more.next()?.join(); println("row after its next page: ${more.items.size}")
        }
    }

    /**
     * A data folder ready to try novels in, as a person would set it up: LNReader's list, Webnovel and Novel Cool, Webnovel
     * on Home, some well-known novels in My list and one begun. `NOVEL_PREPARE=/tmp/sl-novels-mac`.
     */
    @Test fun prepare() {
        val at = System.getenv("NOVEL_PREPARE") ?: return
        val s = Store(DesktopPlatform(File(at).apply { mkdirs() }, File("../engine-desktop/lib").canonicalFile, scope), scope)
        runBlocking {
            s.start().join()
            if (s.saved.repos.none { it.url == NovelParts.LIST }) assertTrue(s.addRepo(NovelParts.LIST).await(), s.notice)
            val repo = s.saved.repos.single { it.url == NovelParts.LIST }
            for (id in listOf("webnovel", "novelcool")) { val p = repo.plugins.first { it.internalName == id }; if (s.installed(repo, p) == null) s.toggleInstall(p, repo).join() }
            val web = s.homeSources.first { it.novel && it.plugin == "webnovel" }
            s.choose(web)
            val wanted = listOf("Shadow Slave", "Solo Leveling", "Omniscient Reader", "Re:Zero", "Reverend Insanity")
            for (q in wanted.reversed()) {
                val t = s.search(web, q)?.items?.firstOrNull { it.name.contains(q, true) } ?: run { println("not found: $q"); continue }
                if (!s.isSaved(t)) s.toggleSaved(t)
                println("in My list: ${t.name}")
                if (q == "Shadow Slave") { val d = s.details(t); s.opened(t, d.episodes[0]); s.watched(t, d.episodes[0], 400, 1000, .4f); println("begun: chapter 1 at 40%") }
            }
            delay(3000)
        }
        println("installed: " + s.saved.installed.joinToString { it.info.name })
    }

    /** Which well-known titles a site finds and opens: `NOVEL_FIND=webnovel NOVEL_TITLES="Shadow Slave;Lord of the Mysteries"`. */
    @Test fun find() {
        val id = System.getenv("NOVEL_FIND") ?: return
        val titles = System.getenv("NOVEL_TITLES").orEmpty().split(';').map { it.trim() }.filter { it.isNotEmpty() }
        val list = Json.parseToJsonElement(runBlocking { platform.fetch(NovelParts.LIST) }).jsonArray.map { it.jsonObject }
        val info = NovelParts.repo(NovelParts.LIST, list).plugins.first { it.internalName == id }
        val path = runBlocking { platform.download(info.url, "$id.js") }; plugins.forget(path)
        val i = Installed(info, path, emptyList(), null, id); val source = NovelParts.source(info, id)
        val out = StringBuilder()
        for (q in titles) {
            val line = try {
                val hit = NovelParts.page(call(i, "search", JsonPrimitive(q), JsonPrimitive(1)), source).items.firstOrNull { it.name.contains(q, true) } ?: throw Exception("not found")
                val d = NovelParts.details(call(i, "novel", JsonPrimitive(hit.url)), hit, source)
                val text = passages((call(i, "chapter", JsonPrimitive(d.episodes.first().data)) as JsonPrimitive).content)
                "$id | $q | OK “${d.title.name}” ${d.episodes.size} chapters, chapter 1 ${text.size} passages"
            } catch (e: Throwable) { "$id | $q | FAILED ${e.message?.take(80)}" }
            out.appendLine(line); println(line)
        }
        File(dir, "find-$id.txt").writeText(out.toString())
    }

    /** Real plugins against their real sites: `NOVELS=royalroad,novelbin ./gradlew :shared:jvmTest --tests '*NovelTest.live*'`. */
    @Test fun live() {
        val want = System.getenv("NOVELS")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: return
        val list = Json.parseToJsonElement(runBlocking { platform.fetch(NovelParts.LIST) }).jsonArray.map { it.jsonObject }
        val infos = NovelParts.repo(NovelParts.LIST, list).plugins
        val report = StringBuilder()
        for (id in (if (want == listOf("all")) infos.map { it.internalName } else want)) {
            val info = infos.firstOrNull { it.internalName == id } ?: run { report.appendLine("$id: not in the list"); continue }
            val line = StringBuilder("$id: ")
            try {
                val path = runBlocking { platform.download(info.url, "$id.js") }
                plugins.forget(path)
                val i = Installed(info, path, emptyList(), null, id)
                val source = NovelParts.source(info, id)
                val home = NovelParts.page(call(i, "popular", JsonPrimitive(1), JsonPrimitive(false), JsonObject(emptyMap())), source)
                line.append("popular ${home.items.size}")
                val t = home.items.firstOrNull() ?: throw Exception("nothing on its home")
                val d = NovelParts.details(call(i, "novel", JsonPrimitive(t.url)), t, source)
                line.append(", “${d.title.name}” ${d.episodes.size} chapters")
                val c = d.episodes.firstOrNull() ?: throw Exception("no chapters")
                val text = passages((call(i, "chapter", JsonPrimitive(c.data)) as JsonPrimitive).content, info.description)
                line.append(", chapter ${text.size} passages: ${text.filterIsInstance<Passage.Text>().firstOrNull()?.text?.take(60)}")
                val found = NovelParts.page(call(i, "search", JsonPrimitive(t.name.split(' ').first()), JsonPrimitive(1)), source)
                line.append(", search ${found.items.size}")
            } catch (e: Throwable) { line.append("  FAILED: ${e.message?.take(160)}") }
            report.appendLine(line); println(line)
        }
        File(dir, "report.txt").writeText(report.toString())
    }
}
