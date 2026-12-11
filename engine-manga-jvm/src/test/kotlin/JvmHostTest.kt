import com.cinexdr.manga.jvm.JvmHost
import kotlinx.serialization.json.*
import java.io.File
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertTrue

/** Real extensions, keiyoushi's .jar builds, on the JVM with SkyStream's stand-ins of Android. */
class JvmHostTest {
    private val host = JvmHost(emptyMap())
    private fun ask(method: String, params: JsonObject): JsonElement {
        val a = Json.parseToJsonElement(host.ask(buildJsonObject { put("method", method); put("params", params) }.toString())).jsonObject
        a["error"]?.let { throw AssertionError("$method: $it") }
        return a["result"]!!
    }

    @Test fun readsAChapter() {
        val jars = System.getProperty("apks").ifEmpty { null }?.split(",") ?: listOf(
            "https://github.com/keiyoushi/extensions/releases/download/b4f9106-0/tachiyomi-all.mangadex-v1.6.5.jar",
            "https://github.com/keiyoushi/extensions/releases/download/b4f9106-0/tachiyomi-en.asurascans-v1.6.72.jar",
        )
        val dir = File("build/manga-test").apply { mkdirs() }
        for (url in jars) {
            val file = File(dir, url.substringAfterLast('/')).apply { if (!exists()) URI(url).toURL().openStream().use { i -> outputStream().use { i.copyTo(it) } } }
            val loaded = ask("load", buildJsonObject { put("path", file.absolutePath) }).jsonObject
            println("MANGA loaded ${loaded.toString().take(200)}")
            val source = loaded["sources"]!!.jsonArray.map { it.jsonObject }.first { it["lang"]!!.jsonPrimitive.content in listOf("en", "all") }["id"]!!.jsonPrimitive.content
            if (loaded["sources"]!!.jsonArray.any { it.jsonObject["settings"]!!.jsonPrimitive.boolean }) {
                val set = ask("settings", buildJsonObject { put("source", source) }).jsonArray
                println("MANGA settings ${set.toString().take(300)}")
                fun flat(a: JsonArray): List<JsonObject> = a.flatMap { x -> x.jsonObject.let { o -> if (o["type"]!!.jsonPrimitive.content == "group") flat(o["items"]!!.jsonArray) else listOf(o) } }
                val sw = flat(set).firstOrNull { it["type"]!!.jsonPrimitive.content == "switch" && it["key"] !is JsonNull }
                if (sw != null) {
                    val was = sw["value"]!!.jsonPrimitive.boolean
                    val after = flat(ask("setting", buildJsonObject { put("source", source); put("key", sw["key"]!!); put("value", !was) }).jsonArray).first { it["key"] == sw["key"] }
                    println("MANGA switch ${sw["key"]} $was -> ${after["value"]}"); kotlin.test.assertEquals(!was, after["value"]!!.jsonPrimitive.boolean)
                    ask("setting", buildJsonObject { put("source", source); put("key", sw["key"]!!); put("value", was) })
                }
            }
            val filtered = ask("search", buildJsonObject { put("source", source); put("page", 1); put("query", ""); put("set", buildJsonObject { put("0", "1") }) }).jsonObject["items"]!!.jsonArray
            println("MANGA filtered ${filtered.size}")
            val items = ask("popular", buildJsonObject { put("source", source); put("page", 1) }).jsonObject["items"]!!.jsonArray
            println("MANGA popular ${items.size}"); assertTrue(items.isNotEmpty())
            val details = ask("details", buildJsonObject { put("source", source); put("url", items[0].jsonObject["url"]!!) }).jsonObject
            val chapters = details["chapters"]!!.jsonArray; println("MANGA chapters ${chapters.size}"); assertTrue(chapters.isNotEmpty())
            val pages = ask("pages", buildJsonObject { put("source", source); put("chapter", chapters[0]) }).jsonArray; println("MANGA pages ${pages.size}"); assertTrue(pages.isNotEmpty())
            val p = pages[0].jsonObject
            val path = ask("image", buildJsonObject { put("source", source); put("index", p["index"]!!); put("url", p["url"]!!); p["image"]?.let { put("image", it) }; put("dir", File(dir, "pages").absolutePath) }).jsonPrimitive.content
            println("MANGA image ${File(path).length()}"); assertTrue(File(path).length() > 1000)
        }
    }
}
