package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

class WebTest {
    /** A page the engine asks for as "hidden" (an extension's own browser, no screen holds it) is never shown, tells the engine what it asks for, and goes in time. */
    @Test fun hiddenPage() = runBlocking {
        class Fake : WebPage {
            override var stopAt: String? = null; override var onGo: ((String) -> Unit)? = null
            override var onAsk: ((String, String) -> Unit)? = null; override var onShut: (() -> Unit)? = null
            var shown = false; var inside = false; var closed = false; var loaded = ""
            override fun load(url: String, headers: Map<String, String>) { loaded = url }
            override suspend fun eval(script: String): String? = null
            override suspend fun cookies(url: String) = emptyMap<String, String>()
            override suspend fun agent() = "a"; override fun agent(name: String) {}
            override fun show(title: String, inside: Boolean) { shown = true; this.inside = inside }; override fun close() { closed = true }
        }
        val made = ArrayList<Fake>()
        val pages = object : WebPages { override suspend fun open() = Fake().also { made += it }; override suspend fun forget(site: String) {} }
        val told = java.util.Collections.synchronizedList(ArrayList<JsonObject>())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val b = Browsing(pages, scope, System::currentTimeMillis, hiddenMs = 400) { m, o -> if (m == "webPage") told += o; null }
        b.event(buildJsonObject { put("rid", 7); put("op", "page"); put("url", "https://player.test/watch/1"); put("hidden", true) })
        b.event(buildJsonObject { put("rid", 8); put("op", "page"); put("url", "https://site.test/login"); put("session", 1); put("node", 2) })
        withTimeout(2000) { while (made.size < 2) delay(10) }
        val (hidden, shown) = made.sortedBy { if (it.loaded.contains("player")) 0 else 1 }
        assertEquals("https://player.test/watch/1", hidden.loaded)
        assertFalse(hidden.shown, "a hidden page is never shown"); assertTrue(shown.shown, "a screen's page is")
        hidden.onAsk!!("https://cdn.test/master.m3u8", "GET"); hidden.onAsk!!("blob:https://player.test/x", "GET")
        withTimeout(2000) { while (told.none { it["type"]?.jsonPrimitive?.content == "request" }) delay(10) }
        val asked = told.filter { it["type"]?.jsonPrimitive?.content == "request" }
        assertEquals(listOf("https://cdn.test/master.m3u8"), asked.map { it["url"]!!.jsonPrimitive.content }, "its requests reach the engine, but a blob's")
        assertEquals(7, asked.single()["rid"]!!.jsonPrimitive.int)
        withTimeout(2000) { while (!hidden.closed) delay(20) }
        withTimeout(2000) { while (told.none { it["type"]?.jsonPrimitive?.content == "closed" && it["rid"]?.jsonPrimitive?.int == 7 }) delay(10) }
        assertFalse(shown.closed, "a shown page stays: the person closes it")
        scope.cancel()
    }

    /**
     * A source that asks to be opened in a web view first (BatCave's "Open in WebView to bypass site protection"): its page is shown to the
     * person, loaded with the extension's own User-Agent, until they close it; what it left then is given back, and the page goes.
     */
    @Test fun visit() = runBlocking {
        assertTrue(wantsSite("Open in WebView to bypass site protection")); assertTrue(wantsSite("Log in via webview")); assertFalse(wantsSite("HTTP 404")); assertFalse(wantsSite(null))
        var agent = ""; var loaded = ""; var shown = ""; var closed = false; var page: WebPage? = null
        val pages = object : WebPages {
            override suspend fun open() = object : WebPage {
                override var stopAt: String? = null; override var onGo: ((String) -> Unit)? = null
                override var onAsk: ((String, String) -> Unit)? = null; override var onShut: (() -> Unit)? = null
                override fun load(url: String, headers: Map<String, String>) { loaded = url }
                override suspend fun eval(script: String): String? = null
                override suspend fun cookies(url: String) = if (closed) emptyMap() else mapOf("__guard_trust" to "t1")
                override suspend fun agent() = agent; override fun agent(name: String) { agent = name }
                override fun show(title: String, inside: Boolean) { shown = title }; override fun close() { closed = true }
            }.also { page = it }
            override suspend fun forget(site: String) {}
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val b = Browsing(pages, scope, System::currentTimeMillis) { _, _ -> null }
        val got = scope.async { b.visit("https://batcave.biz/1-invincible.html", "Mozilla/5.0 Ext") }
        withTimeout(2000) { while (shown.isEmpty()) delay(10) }
        assertEquals("https://batcave.biz/1-invincible.html", loaded); assertEquals("Mozilla/5.0 Ext", agent); assertEquals("batcave.biz", shown)
        delay(100); assertFalse(got.isCompleted, "it stays until the person closes it")
        page!!.onShut!!()
        assertEquals(mapOf("__guard_trust" to "t1"), withTimeout(2000) { got.await() }); assertTrue(closed)
        scope.cancel()
    }

    /** A check that wants a person asks to be drawn in CineXDR+'s own window, where a computer can (a Mac); the person closing it ends it. */
    @Test fun checkInside() = runBlocking {
        var page: WebPage? = null
        var asked: Pair<Boolean, Boolean>? = null
        val pages = object : WebPages {
            override suspend fun open() = object : WebPage {
                override var stopAt: String? = null; override var onGo: ((String) -> Unit)? = null
                override var onAsk: ((String, String) -> Unit)? = null; override var onShut: (() -> Unit)? = null
                override fun load(url: String, headers: Map<String, String>) {}
                override suspend fun eval(script: String): String? = null
                override suspend fun cookies(url: String) = emptyMap<String, String>()
                override suspend fun agent() = "a"; override fun agent(name: String) {}
                override fun show(title: String, inside: Boolean) { asked = (title.isNotEmpty()) to inside }
                override fun close() {}
            }.also { page = it }
            override suspend fun forget(site: String) {}
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val b = Browsing(pages, scope, System::currentTimeMillis) { _, _ -> null }
        val shown = scope.async { b.show(Check("site.test", "https://site.test/")) }
        withTimeout(2000) { while (asked == null) delay(10) }
        assertEquals(true to true, asked, "shown inside")
        page!!.onShut!!()
        assertEquals(false, withTimeout(2000) { shown.await() }, "closed by the person: not through")
        scope.cancel()
    }

    /**
     * A page an extension resolves shows its check only while the person waits on what the sources find (a video opening);
     * it goes when they stop waiting, and a site whose check they closed isn't shown again a while.
     */
    @Test fun checkOnlyWhileWaited() = runBlocking {
        val made = java.util.Collections.synchronizedList(ArrayList<Triple<String, BooleanArray, WebPage>>())
        val pages = object : WebPages {
            override suspend fun open(): WebPage {
                val state = booleanArrayOf(false, false) // shown, closed
                val p = object : WebPage {
                    override var stopAt: String? = null; override var onGo: ((String) -> Unit)? = null
                    override var onAsk: ((String, String) -> Unit)? = null; override var onShut: (() -> Unit)? = null
                    var url = ""
                    override fun load(url: String, headers: Map<String, String>) { this.url = url; made += Triple(url, state, this) }
                    // Its Cloudflare box is in sight.
                    override suspend fun eval(script: String): String? = "true"
                    override suspend fun cookies(url: String) = emptyMap<String, String>()
                    override suspend fun agent() = "a"; override fun agent(name: String) {}
                    override fun show(title: String, inside: Boolean) { state[0] = true }
                    override fun close() { state[1] = true }
                }
                return p
            }
            override suspend fun forget(site: String) {}
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val ended = java.util.Collections.synchronizedSet(HashSet<Int>())
        val b = Browsing(pages, scope, System::currentTimeMillis, personAfterMs = 100) { m, o -> if (m == "webReply") ended += o["rid"]!!.jsonPrimitive.int; null }
        fun resolve(rid: Int, url: String) = b.event(buildJsonObject { put("rid", rid); put("op", "resolve"); put("url", url); put("timeoutMs", 60000) })
        fun page(url: String) = made.last { it.first == url }.second
        resolve(1, "https://a.test/1")
        withTimeout(2000) { while (made.isEmpty()) delay(10) }
        delay(1500)
        assertFalse(page("https://a.test/1")[0], "nobody waits on it: not shown")
        b.personWaits(true)
        withTimeout(3000) { while (!page("https://a.test/1")[0]) delay(10) }
        b.personWaits(false)
        withTimeout(3000) { while (1 !in ended) delay(10) }
        assertTrue(page("https://a.test/1")[1], "they stopped waiting: it goes")
        b.personWaits(true)
        resolve(2, "https://a.test/2")
        withTimeout(3000) { while (made.none { it.first == "https://a.test/2" } || !page("https://a.test/2")[0]) delay(10) }
        made.last { it.first == "https://a.test/2" }.third.onShut!!()
        withTimeout(3000) { while (2 !in ended) delay(10) }
        resolve(3, "https://a.test/3")
        withTimeout(2000) { while (made.none { it.first == "https://a.test/3" }) delay(10) }
        delay(1500)
        assertFalse(page("https://a.test/3")[0], "the person closed a.test's check: not shown again for a while")
        resolve(4, "https://b.test/1")
        withTimeout(3000) { while (made.none { it.first == "https://b.test/1" } || !page("https://b.test/1")[0]) delay(10) }
        b.personWaits(false)
        scope.cancel()
    }

    /** INSIDE=<a page with a Cloudflare check that wants a tick, which fetches /passed once through>: drawn in CineXDR+'s window, ticked there with the pointer. */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun inside() {
        val url = System.getenv("INSIDE") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        File("/tmp/looks").mkdirs()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val platform = DesktopPlatform(File("/tmp/slinside"), File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        val web = WebHelper(scope, File("/tmp/slinside"))
        var passed = false
        val browsing = Browsing(web, scope, System::currentTimeMillis) { m, o -> if (m == "webCaptured" && "/passed" in o.toString()) { passed = true; buildJsonObject { put("result", true) } } else null }
        androidx.compose.ui.test.runComposeUiTest {
            setContent { androidx.compose.runtime.CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(true), LocalWide provides true) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.size(1100.dp, 820.dp).background(Ink.base)) { web.inside?.let { InsidePanel(it) } }
            } }
            fun shot(n: String) = runCatching { javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File("/tmp/looks/inside-$n.png")) }
            browsing.personWaits(true)
            browsing.event(buildJsonObject { put("rid", 1); put("op", "resolve"); put("url", url); put("timeoutMs", 90000) })
            waitUntil(timeoutMillis = 40_000) { web.inside != null }
            waitUntil(timeoutMillis = 10_000) { web.inside?.frame != null }
            Thread.sleep(3000); waitForIdle(); shot("1")
            // Where Cloudflare's box is ticked, on a page that puts it first.
            onNodeWithTag("inside page").performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(30f * density, 96f * density)); press(); release() }
            waitUntil(timeoutMillis = 20_000) { passed }
            waitUntil(timeoutMillis = 5_000) { web.inside == null }
            shot("2")
        }
        scope.cancel()
    }

    /** WEB=1: the system's browser, out of sight, with real pages. */
    @Test fun pages() {
        if (System.getenv("WEB") == null) return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        runBlocking(Dispatchers.Main) {
            val h = WebHelper(scope, File("/tmp/slweb")); assertTrue(h.there)
            val p = h.open()!!; val asked = ArrayList<String>(); p.onAsk = { u, m -> asked += "$m $u" }
            p.load("https://myanimelist.net/login.php", emptyMap()); delay(7000)
            println("WEB title ${p.eval("document.title")} agent ${p.agent().take(40)} cookies ${p.cookies("https://myanimelist.net/").keys} asked ${asked.size} ${asked.take(2)}")
            assertEquals("[1,\"a\"]", p.eval("[1,'a']"))
            p.stopAt = "http://localhost"; var went = ""; p.onGo = { if (under(it, "http://localhost")) went = it }
            p.eval("location.href='http://localhost/?code=5#x'"); delay(1500); assertEquals("http://localhost/?code=5#x", went)
            p.close()
            val b = Browsing(h, scope, System::currentTimeMillis) { m, o -> println("WEB $m ${o.toString().take(200)}"); buildJsonObject { put("result", "m3u8" in o.toString()) } }
            b.event(Json.parseToJsonElement("""{"event":"webRequest","rid":1,"op":"fetch","url":"https://myanimelist.net/robots.txt","method":"GET","headers":{"X-A":"b"}}""").jsonObject); delay(9000)
            b.event(Json.parseToJsonElement("""{"event":"webRequest","rid":2,"op":"solve","url":"https://myanimelist.net/"}""").jsonObject); delay(9000)
            b.event(Json.parseToJsonElement("""{"event":"webRequest","rid":3,"op":"resolve","url":"https://hlsjs.video-dev.org/demo/","timeoutMs":15000}""").jsonObject); delay(16000)
        }
        scope.cancel()
    }

    /** WATCH=<page>: what a page asks for, hidden. WATCHJS runs in it after a while. */
    @Test fun watch() {
        val url = System.getenv("WATCH") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        runBlocking(Dispatchers.Main) {
            val p = WebHelper(scope, File("/tmp/slweb")).open()!!; p.onAsk = { u, m -> println("ASK $m $u") }
            p.load(url, emptyMap()); delay(14000); System.getenv("WATCHJS")?.let { println("JS " + p.eval(it)) }; delay(14000)
            println("END ${p.eval("[document.title, location.href, [...document.querySelectorAll('video')].map(v=>[v.currentSrc,v.currentTime,v.readyState,v.error&&v.error.code])]")}")
            p.close()
        }
        scope.cancel()
    }
}
