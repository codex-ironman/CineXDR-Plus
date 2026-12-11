package com.cinexdr

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/** Manga on a computer: the engine's process answers it beside the engine (EngineLoader), keiyoushi's .jar builds. Live. */
class MangaDesktopTest {
    @Test fun live() = runBlocking<Unit> {
        if (System.getenv("MANGA") == null) return@runBlocking
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val dir = File("/tmp/sl-manga").apply { mkdirs() }
        // MANGA_ENGINE: another engine's folder (a packaged app's resources/engine); MANGA_EXT: which extension, by its package's end.
        val p = DesktopPlatform(dir, File(System.getenv("MANGA_ENGINE") ?: "../engine-desktop/lib").canonicalFile, scope)
        assertTrue(p.reads)
        suspend fun ask(method: String, params: JsonObjectBuilder.() -> Unit): JsonElement {
            val a = Json.parseToJsonElement(p.manga(buildJsonObject { put("method", method); put("params", buildJsonObject(params)) }.toString())!!).jsonObject
            a["error"]?.let { throw AssertionError("$method: $a") }
            return a["result"]!!
        }
        // The CloudStream engine still answers beside it.
        assertTrue(p.engine("""{"id":1,"method":"hello","params":{}}""").contains("result"))
        val repo = MangaParts.repo("https://raw.githubusercontent.com/keiyoushi/extensions/repo/index.pb", ask("index") { put("url", "https://raw.githubusercontent.com/keiyoushi/extensions/repo/index.pb") }.jsonObject)
        val asura = repo.plugins.first { it.internalName.endsWith("." + (System.getenv("MANGA_EXT") ?: "asurascans")) }
        println("MANGA ${repo.plugins.size} extensions, Asura's jar ${asura.jar}")
        val path = p.download(asura.jar!!, "asura.jar")
        val loaded = ask("load") { put("path", path) }.jsonObject
        val source = loaded["sources"]!!.jsonArray[0].jsonObject["id"]!!.jsonPrimitive.content
        val items = ask("popular") { put("source", source); put("page", 1) }.jsonObject["items"]!!.jsonArray
        println("MANGA popular ${items.size}: ${items.firstOrNull()}")
        assertTrue(items.isNotEmpty())
        // A page's picture, as the reader asks for it (through the extension's own client: it may put a cut-up page together).
        val details = ask("details") { put("source", source); put("url", items[0].jsonObject["url"]!!) }.jsonObject
        val chapters = details["chapters"]!!.jsonArray
        // The title's and a chapter's own pages on the site, for their comments (Open in the browser).
        val web = details["web"]!!.jsonPrimitive.content; val chapterWeb = ask("web") { put("source", source); put("chapter", chapters.last()) }.jsonPrimitive.content
        println("MANGA web $web, chapter $chapterWeb")
        assertTrue(web.startsWith("http") && chapterWeb.startsWith("http") && chapterWeb != web)
        // A source asking to be opened in a web view first (BatCave's): the title's page, the site's with none, and what the page left kept for its requests.
        val site = ask("site") { put("source", source); put("url", items[0].jsonObject["url"]!!) }.jsonPrimitive.content
        assertEquals(siteOf(web), siteOf(site)); assertTrue(site.length > web.substringBefore("/comics").length + 1)
        assertTrue(ask("site") { put("source", source) }.jsonPrimitive.content.startsWith("http"))
        assertEquals(1, ask("cookies") { put("url", site); putJsonObject("cookies") { put("__guard_trust", "t1") } }.jsonPrimitive.int)
        val page = ask("pages") { put("source", source); put("chapter", chapters.last()) }.jsonArray[0].jsonObject
        val image = ask("image") { put("source", source); put("index", page["index"]!!); put("url", page["url"]!!); page["image"]?.let { put("image", it) }; put("dir", File(dir, "pages").path) }.jsonPrimitive.content
        println("MANGA image $image ${File(image).length()}")
        assertTrue(File(image).length() > 1000)
        scope.cancel()
    }
}
