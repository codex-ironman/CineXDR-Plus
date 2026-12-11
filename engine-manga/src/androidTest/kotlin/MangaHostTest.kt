import androidx.test.platform.app.InstrumentationRegistry
import com.cinexdr.manga.boot.MangaRuntime
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URL

/** Real extensions from a real list, through the runtime DEX as the app has it. Addresses: instrumentation argument "apks". */
class MangaHostTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val host = MangaRuntime.of(context)!!
    private fun ask(method: String, params: JSONObject): Any = runBlocking {
        val a = JSONObject(host.call(JSONObject().put("method", method).put("params", params).toString()))
        if (a.has("error")) throw AssertionError("$method: ${a.get("error")}")
        a.get("result")
    }

    @Test fun readsAChapter() {
        val apks = InstrumentationRegistry.getArguments().getString("apks")
            ?: "https://github.com/keiyoushi/extensions/releases/download/b4f9106-1/tachiyomi-en.weebcentral-v1.6.27.apk"
        for (url in apks.split(",")) {
            val file = File(context.filesDir, url.substringAfterLast('/')).apply { if (exists()) setWritable(true); delete() }
            URL(url).openStream().use { i -> file.outputStream().use { i.copyTo(it) } }
            val loaded = ask("load", JSONObject().put("path", file.absolutePath)) as JSONObject
            println("MANGA loaded $loaded")
            val all = loaded.getJSONArray("sources")
            val source = (0 until all.length()).map { all.getJSONObject(it) }.first { it.getString("lang") in listOf("en", "all") }.getString("id")
            if ((0 until all.length()).any { all.getJSONObject(it).optBoolean("settings") }) {
                val set = ask("settings", JSONObject().put("source", source)) as JSONArray
                println("MANGA settings ${set.toString().take(300)}")
                val first = (0 until set.length()).map { set.getJSONObject(it) }.firstOrNull { it.getString("type") == "switch" }
                if (first != null) {
                    val after = ask("setting", JSONObject().put("source", source).put("key", first.getString("key")).put("value", !first.getBoolean("value"))) as JSONArray
                    val now = (0 until after.length()).map { after.getJSONObject(it) }.first { it.optString("key") == first.getString("key") }.getBoolean("value")
                    println("MANGA switch ${first.getString("key")} -> $now"); assertTrue(now != first.getBoolean("value"))
                    ask("setting", JSONObject().put("source", source).put("key", first.getString("key")).put("value", first.getBoolean("value")))
                }
            }
            val filtered = (ask("search", JSONObject().put("source", source).put("page", 1).put("query", "").put("set", JSONObject().put("0", "1"))) as JSONObject).getJSONArray("items")
            println("MANGA filtered ${filtered.length()}")
            val items = (ask("popular", JSONObject().put("source", source).put("page", 1)) as JSONObject).getJSONArray("items")
            println("MANGA popular ${items.length()}: ${items.optJSONObject(0)}")
            assertTrue(items.length() > 0)
            println("MANGA filters ${ask("filters", JSONObject().put("source", source)).toString().take(200)}")
            val found = (ask("search", JSONObject().put("source", source).put("page", 1).put("query", "one piece")) as JSONObject).getJSONArray("items")
            println("MANGA search ${found.length()}")
            val details = ask("details", JSONObject().put("source", source).put("url", items.getJSONObject(0).getString("url"))) as JSONObject
            val chapters = details.getJSONArray("chapters")
            println("MANGA details ${details.getJSONObject("manga").toString().take(200)} chapters ${chapters.length()} first ${chapters.optJSONObject(0)}")
            assertTrue(chapters.length() > 0)
            val pages = ask("pages", JSONObject().put("source", source).put("chapter", chapters.getJSONObject(0))) as JSONArray
            println("MANGA pages ${pages.length()} ${pages.optJSONObject(0)}")
            assertTrue(pages.length() > 0)
            val p = pages.getJSONObject(0)
            val path = ask("image", JSONObject(p.toString()).put("source", source).put("dir", File(context.cacheDir, "manga-test").absolutePath)) as String
            println("MANGA image $path ${File(path).length()}")
            assertTrue(File(path).length() > 1000)
        }
    }
}
