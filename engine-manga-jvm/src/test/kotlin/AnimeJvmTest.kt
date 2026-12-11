import com.cinexdr.manga.jvm.JvmHost
import kotlinx.serialization.json.*
import java.io.File
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Real Aniyomi anime extensions, their .apk made JVM classes by the engine's converter, on SkyStream's stand-ins of
 * Android: a list, a title's episodes, an episode's videos. Sites change and go down: what is printed says which.
 */
class AnimeJvmTest {
    private val host = JvmHost(emptyMap())
    private fun ask(method: String, params: JsonObject): JsonElement {
        val a = Json.parseToJsonElement(host.ask(buildJsonObject { put("method", method); put("params", params) }.toString())).jsonObject
        a["error"]?.let { throw AssertionError("$method: $it") }
        return a["result"]!!
    }

    @Test fun playsAnEpisode() {
        val base = "https://raw.githubusercontent.com/yuzono/anime-repo/repo"
        val index = ask("index", buildJsonObject { put("url", "$base/index.min.json") }).jsonObject
        println("ANIME index anime=${index["anime"]} ${index["extensions"]!!.jsonArray.size}")
        assertTrue(index["anime"]?.jsonPrimitive?.boolean == true)
        val pb = Json.parseToJsonElement(host.ask(buildJsonObject { put("method", "index"); putJsonObject("params") { put("url", "$base/index.pb") } }.toString())).jsonObject
        println("ANIME pb ${pb.toString().take(600)}")
        val apks = System.getProperty("apks").ifEmpty { null }?.split(",") ?: listOf(
            "$base/apk/aniyomi-all.animeonsen-v16.12.apk",
            "$base/apk/aniyomi-en.animegg-v14.3.apk",
        )
        val dir = File("build/anime-test").apply { mkdirs() }
        var played = 0
        for (url in apks) {
            val file = if (url.startsWith("/")) File(url) else File(dir, url.substringAfterLast('/')).apply { if (!exists()) URI(url).toURL().openStream().use { i -> outputStream().use { i.copyTo(it) } } }
            try {
                val loaded = ask("load", buildJsonObject { put("path", file.absolutePath) }).jsonObject
                println("ANIME loaded ${loaded.toString().take(300)}")
                assertTrue(loaded["anime"]?.jsonPrimitive?.boolean == true)
                val source = loaded["sources"]!!.jsonArray.first().jsonObject["id"]!!.jsonPrimitive.content
                if (loaded["sources"]!!.jsonArray.first().jsonObject["settings"]!!.jsonPrimitive.boolean)
                    println("ANIME settings ${ask("settings", buildJsonObject { put("source", source) }).toString().take(300)}")
                println("ANIME filters ${ask("filters", buildJsonObject { put("source", source) }).toString().take(200)}")
                val items = ask("popular", buildJsonObject { put("source", source); put("page", 1) }).jsonObject["items"]!!.jsonArray
                println("ANIME popular ${items.size} ${items.firstOrNull()}")
                val found = ask("search", buildJsonObject { put("source", source); put("page", 1); put("query", "one piece") }).jsonObject["items"]!!.jsonArray
                println("ANIME search ${found.size}")
                val first = items.firstOrNull() ?: found.first()
                val details = ask("details", buildJsonObject { put("source", source); put("url", first.jsonObject["url"]!!) }).jsonObject
                val episodes = details["episodes"]?.jsonArray.orEmpty()
                println("ANIME details ${details["anime"].toString().take(200)} episodes ${episodes.size} seasons ${details["seasons"]?.jsonArray?.size}")
                val episode = episodes.lastOrNull() ?: continue
                val videos = ask("videos", buildJsonObject { put("source", source); put("episode", episode) }).jsonArray
                println("ANIME videos ${videos.size} ${videos.take(3)}")
                if (videos.isNotEmpty()) played++
            } catch (t: Throwable) { println("ANIME ${file.name} failed: $t"); t.printStackTrace() }
        }
        assertTrue(played > 0, "no extension gave videos")
    }
}
