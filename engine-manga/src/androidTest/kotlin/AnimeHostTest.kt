import androidx.test.platform.app.InstrumentationRegistry
import com.cinexdr.manga.boot.MangaRuntime
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URL

/** Real Aniyomi anime extensions through the runtime DEX as the app has it: a list, episodes, videos. Addresses: argument "apks". */
class AnimeHostTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val host = MangaRuntime.of(context)!!
    private fun ask(method: String, params: JSONObject): Any = runBlocking {
        val a = JSONObject(host.call(JSONObject().put("method", method).put("params", params).toString()))
        if (a.has("error")) throw AssertionError("$method: ${a.get("error")}")
        a.get("result")
    }

    @Test fun playsAnEpisode() {
        val base = "https://raw.githubusercontent.com/yuzono/anime-repo/repo"
        val apks = InstrumentationRegistry.getArguments().getString("apks") ?: "$base/apk/aniyomi-all.animeonsen-v16.12.apk,$base/apk/aniyomi-en.animegg-v14.3.apk"
        var played = 0
        for (url in apks.split(",")) {
            val file = File(context.filesDir, url.substringAfterLast('/')).apply { if (exists()) setWritable(true); delete() }
            URL(url).openStream().use { i -> file.outputStream().use { i.copyTo(it) } }
            try {
                val loaded = ask("load", JSONObject().put("path", file.absolutePath)) as JSONObject
                println("ANIME loaded ${loaded.toString().take(300)}")
                assertTrue(loaded.optBoolean("anime"))
                val source = loaded.getJSONArray("sources").getJSONObject(0).getString("id")
                println("ANIME settings ${ask("settings", JSONObject().put("source", source)).toString().take(200)}")
                val items = (ask("popular", JSONObject().put("source", source).put("page", 1)) as JSONObject).getJSONArray("items")
                println("ANIME popular ${items.length()}: ${items.optJSONObject(0)}")
                val details = ask("details", JSONObject().put("source", source).put("url", items.getJSONObject(0).getString("url"))) as JSONObject
                val episodes = details.getJSONArray("episodes")
                println("ANIME details episodes ${episodes.length()}")
                val videos = ask("videos", JSONObject().put("source", source).put("episode", episodes.getJSONObject(episodes.length() - 1))) as JSONArray
                println("ANIME videos ${videos.length()} ${videos.optJSONObject(0)}")
                // One the extension serves itself: its server answers here.
                (0 until videos.length()).map { videos.getJSONObject(it) }.firstOrNull { it.getString("url").startsWith("http://localhost") }?.let { v ->
                    val c = URL(v.getString("url")).openConnection() as java.net.HttpURLConnection
                    v.optJSONObject("headers")?.let { h -> h.keys().forEach { k -> c.setRequestProperty(k, h.getString(k)) } }
                    println("ANIME local server ${c.responseCode} ${c.inputStream.use { it.readBytes() }.decodeToString().take(60)} audio ${v.optJSONArray("audio")}".take(400))
                }
                if (videos.length() > 0) played++
            } catch (t: Throwable) { println("ANIME ${file.name} failed: $t") }
        }
        assertTrue("no extension gave videos", played > 0)
    }
}
