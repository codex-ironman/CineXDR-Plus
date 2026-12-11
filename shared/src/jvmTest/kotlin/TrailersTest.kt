package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** Trailers found and made playable: IMDb's first, YouTube's after, and never kept as watched. LIVE_TRAILERS=1 asks the real sites too. */
@OptIn(ExperimentalTestApi::class)
class TrailersTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val asked = mutableListOf<String>()
    /** A page's quiet player, as one that shows at once: what it was given, and whether without sound. */
    private class Quiet : Player {
        var given: Stream? = null; var muted: Boolean? = null; var released = false
        override val positionMs = 0L; override val durationMs = 90_000L; override val bufferedMs = 0L; override val playing get() = given != null
        override val buffering = false; override val ended = false; override val failure: Failure? = null; override val height = 720; override val showing get() = given != null
        override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) { given = stream }
        override fun mute(on: Boolean) { muted = on }
        override fun toggle() {}; override fun pause() {}; override fun seekTo(ms: Long) {}; override fun release() { released = true }
        override val deadSubtitles = emptySet<String>(); override val subtitleTracks = emptyList<Track>(); override val audioTracks = emptyList<Track>()
        override val heights = emptyList<Int>(); override val chosenHeight = 0; override val speed = 1f
        override fun selectSubtitle(id: String?) {}; override fun selectAudio(id: String) {}; override fun selectHeight(height: Int) {}; override fun changeSpeed(to: Float) {}; override fun delaySubtitles(ms: Long) {}; override fun look(prefs: Prefs) {}
    }
    private fun platform(imdb: Boolean = true, quiet: Player? = null, files: MutableMap<String, String> = HashMap()): Platform {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        return object : Platform by real {
            @Composable override fun rememberPreview(): Player? = quiet
            @Composable override fun Video(player: Player, modifier: Modifier) { Box(modifier.background(Brush.linearGradient(listOf(Color(0xFF38506B), Color(0xFFC0884F), Color(0xFF1B2A38))))) }
            override suspend fun read(name: String): String? = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override suspend fun fetch(url: String): String { asked += url; throw java.io.IOException("HTTP 404") }
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
                asked += url + " " + body.orEmpty()
                val text = when {
                    "imdb.com" in url && headers["x-imdb-client-name"] == null -> return Answer(403, ByteArray(0))
                    "imdb.com" in url && "title(id" in body!! -> if (imdb && "tt0000001" in body) """{"data":{"title":{"latestTrailer":null,"primaryVideos":{"edges":[{"node":{"id":"vi9","contentType":{"id":"amzn1.imdb.video.contenttype.clip"}}},{"node":{"id":"vi123","contentType":{"id":"amzn1.imdb.video.contenttype.trailer"}}}]}}}}""" else """{"data":{"title":{"latestTrailer":null}}}"""
                    "imdb.com" in url -> """{"data":{"video":{"playbackURLs":[{"url":"https://v/1080.mp4","videoMimeType":"MP4","videoDefinition":"DEF_1080p"},{"url":"https://v/m.m3u8","videoMimeType":"M3U8","videoDefinition":"DEF_AUTO"},{"url":"https://v/sd.mp4","videoMimeType":"MP4","videoDefinition":"DEF_SD"}]}}}"""
                    "youtubei/v1/player" in url && "\"IOS\"" in body!! -> """{"playabilityStatus":{"status":"OK"},"streamingData":{"adaptiveFormats":[{"itag":137,"url":"https://g/137"}]}}"""
                    "youtubei/v1/player" in url && "ANDROID_VR" in body!! -> """{"playabilityStatus":{"status":"OK"},"streamingData":{"formats":[{"itag":18,"url":"https://g/18"}]}}"""
                    "youtubei/v1/player" in url -> """{"playabilityStatus":{"status":"LOGIN_REQUIRED"}}"""
                    "youtubei/v1/search" in url -> """{"contents":{"a":[{"videoRenderer":{"videoId":"clip0000001","title":{"runs":[{"text":"Queen of Tears | Official Clip"}]},"lengthText":{"simpleText":"4:25"}}},
                        {"videoRenderer":{"videoId":"other000001","title":{"runs":[{"text":"Another Show | Official Trailer"}]},"lengthText":{"simpleText":"1:30"}}},
                        {"videoRenderer":{"videoId":"long0000001","title":{"runs":[{"text":"Queen of Tears trailer reaction"}]},"lengthText":{"simpleText":"22:10"}}},
                        {"videoRenderer":{"videoId":"qgN3YCu8NmU","title":{"runs":[{"text":"Queen of Tears | Official Trailer | Netflix"}]},"lengthText":{"simpleText":"1:27"}}}]}}"""
                    else -> return Answer(404, ByteArray(0))
                }
                return Answer(200, text.encodeToByteArray())
            }
        }
    }

    @Test fun ids() {
        assertEquals("dQw4w9WgXcQ", youTubeId("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", youTubeId("https://youtu.be/dQw4w9WgXcQ?t=3"))
        assertEquals("dQw4w9WgXcQ", youTubeId("https://www.youtube.com/embed/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", youTubeId("https://m.youtube.com/watch?feature=share&v=dQw4w9WgXcQ"))
        assertNull(youTubeId("https://vimeo.com/123"))
    }

    @Test fun made() = runBlocking<Unit> {
        val t = Trailers(platform())
        assertEquals("vi123", t.imdbVideo("tt0000001"), "the first of its videos that is a trailer, not the clip")
        assertNull(t.imdbVideo("not an id"))
        val imdb = t.streams("imdb:vi123").links
        assertEquals(listOf("IMDb 1080p", "IMDb", "IMDb 240p"), imdb.map { it.name })
        assertEquals("M3U8", imdb[1].type); assertEquals(1080, imdb[0].quality)
        // Neither HLS nor a file with its sound from the iPhone's answer: Quest's has the 360p one.
        val yt = t.streams("yt:dQw4w9WgXcQ").links
        assertEquals(listOf("https://g/18"), yt.map { it.url }); assertEquals(360, yt[0].quality)
        assertEquals("qgN3YCu8NmU", t.youTubeSearch("Queen of Tears", 2024, false), "not a clip, another show's, or a long reaction")
        assertNull(t.youTubeSearch("Hidden Love", null, false))
        assertEquals("https://v/a.mp4", t.streams("https://v/a.mp4").links.single().url)
    }

    @Test fun chain() = runBlocking<Unit> {
        val store = Store(platform(), scope); store.start().join()
        val film = Title("Some Film", "u", "Nowhere/Nowhere", type = "Movie", year = 2020)
        // By its IMDb id first.
        val byImdb = store.trailer(film, Details(film, null, null, emptyList(), null, "u", emptyList(), emptyList(), ids = mapOf("imdb" to "tt0000001"), trailers = listOf("https://youtu.be/dQw4w9WgXcQ")))
        // IMDb's is there to play without asking for its files yet.
        assertEquals("imdb:vi123", byImdb.data); assertNull(byImdb.streams)
        // IMDb has none: the source's own on YouTube.
        val other = film.copy(url = "v")
        val own = store.trailer(other, Details(other, null, null, emptyList(), null, "v", emptyList(), emptyList(), ids = mapOf("imdb" to "tt0000002"), trailers = listOf("https://youtu.be/dQw4w9WgXcQ")))
        assertEquals("yt:dQw4w9WgXcQ", own.data)
        // Nothing named anywhere: what YouTube finds for its name.
        val show = Title("Queen of Tears", "w", "Nowhere/Nowhere", type = "TvSeries", year = 2024)
        assertEquals("yt:qgN3YCu8NmU", store.trailer(show, Details(show, null, null, emptyList(), null, null, listOf(Episode(null, 1, 1, "e1", null, null, null)), emptyList())).data)
        // Nothing at all.
        val none = Title("Hidden Love", "z", "Nowhere/Nowhere", type = "TvSeries")
        val nothing = store.trailer(none, null)
        assertNull(nothing.data); assertNull(nothing.page)

        // Played, it is found again from what it was, and kept nowhere.
        val tt = trailerTitle(film).copy(url = byImdb.data!!)
        assertTrue(tt.trailer)
        assertEquals("IMDb 1080p", store.streams(tt, byImdb.data!!).links[0].name)
        val e = Episode("Trailer", null, null, byImdb.data!!, null, null, null)
        store.opened(tt, e); store.watched(tt, e, 60_000, 120_000)
        assertTrue(store.saved.history.isEmpty()); assertTrue(store.keepWatching().isEmpty())
        assertNull(store.watchOf(tt, null, e, true))
        assertNull(store.lastLink(tt, byImdb.data!!))
        assertTrue(store.elsewhere(tt, null, e, true).links.isEmpty())
        // Nor is a live channel looked for in the other sources: theirs by that name is something else.
        val channel = Title("Channel 8", directData("https://tv.example/ch8", null, emptyMap(), "M3U8"), LIVE, null, null, "Live")
        assertTrue(store.elsewhere(channel, null, Episode("Channel 8", null, null, channel.url, null, null, null), true).links.isEmpty())
        assertEquals(tt.name, store.details(tt).title.name)
    }

    /** A title's page plays its trailer without sound in its picture, on a phone and wide; not where the setting is off. */
    @Test fun hero() { for (wide in listOf(false, true)) for (on in listOf(true, false)) runComposeUiTest {
        mainClock.autoAdvance = true
        val quiet = Quiet()
        val store = Store(platform(quiet = quiet), scope); runBlocking { store.start().join() }
        if (!on) store.setPrefs { it.copy(heroTrailers = false) }
        val film = Title("Some Film", "u", "Nowhere/Nowhere", type = "Movie", year = 2020)
        val d = Details(film, "What happens in it.", null, listOf("Drama"), 120, "u", emptyList(), emptyList(), ids = mapOf("imdb" to "tt0000001"))
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides wide) {
            Box(Modifier.size(if (wide) 960.dp else 390.dp, if (wide) 540.dp else 800.dp).background(Ink.base)) { DetailsScreen(remember { Screen.DetailsOf(film).also { it.details = d } }, Nav()) }
        } }
        if (on) {
            waitUntil(timeoutMillis = 10_000) { quiet.given != null }
            // A phone's at most 720p; across a computer's or a television's page, 1080p.
            assertEquals(if (wide) "IMDb 1080p" else "IMDb 240p", quiet.given!!.name); assertEquals(true, quiet.muted)
            repeat(10) { Thread.sleep(100); waitForIdle() }
            System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "hero-trailer-${if (wide) "wide" else "phone"}.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        } else { Thread.sleep(2500); waitForIdle(); assertNull(quiet.given) }
        assertTrue(store.saved.history.isEmpty())
    } }

    /** The button is there for a title that has a trailer, and not for one that has none. */
    @Test fun buttonOnlyWithOne() { for (has in listOf(true, false)) runComposeUiTest {
        mainClock.autoAdvance = true
        val store = Store(platform(), scope); runBlocking { store.start().join() }
        store.setPrefs { it.copy(heroTrailers = false) }
        val film = Title(if (has) "Some Film" else "Hidden Love", if (has) "u" else "z", "Nowhere/Nowhere", type = "Movie", year = 2020)
        val d = Details(film, null, null, emptyList(), null, "u", emptyList(), emptyList(), ids = if (has) mapOf("imdb" to "tt0000001") else emptyMap())
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides true) {
            Box(Modifier.size(960.dp, 540.dp).background(Ink.base)) { DetailsScreen(remember { Screen.DetailsOf(film).also { it.details = d } }, Nav()) }
        } }
        waitUntil(timeoutMillis = 10_000) { store.trailerLooks[film.key]?.isCompleted == true }
        waitForIdle()
        if (has) onNodeWithText("Trailer").assertExists() else onNodeWithText("Trailer").assertDoesNotExist()
        onNodeWithText("My list").assertExists()
    } }

    /** One found is kept on the device: the next time the app opens, its page has it without asking anyone. */
    @Test fun kept() = runBlocking<Unit> {
        val files = HashMap<String, String>()
        val a = Store(platform(files = files), scope); a.start().join()
        val film = Title("Some Film", "u", "Nowhere/Nowhere", type = "Movie", year = 2020)
        assertEquals("imdb:vi123", a.trailerSoon(film, Details(film, null, null, emptyList(), null, "u", emptyList(), emptyList(), ids = mapOf("imdb" to "tt0000001"))).await().data)
        withTimeout(5000) { while ("vi123" !in files["trailers.json"].orEmpty()) delay(20) }
        val b = Store(platform(files = files), scope); b.start().join()
        asked.clear()
        // No details yet, as when its page has only just opened.
        assertEquals("imdb:vi123", b.trailerSoon(film).await().data)
        assertTrue(asked.none { "imdb.com" in it || "youtube" in it }, "asked again: $asked")
    }

    @Test fun live() = runBlocking<Unit> {
        System.getenv("LIVE_TRAILERS") ?: return@runBlocking
        val dir = File(System.getProperty("java.io.tmpdir"), "trailers-live").apply { deleteRecursively(); mkdirs() }
        val s = CoroutineScope(Dispatchers.Default)
        val p = DesktopPlatform(dir, dir, s)
        val store = Store(p, s); store.start().join()
        suspend fun opens(url: String) = p.send(url, mapOf("Range" to "bytes=0-65535"), null).code in 200..299
        for ((t, d) in listOf(
            Title("Inception", "x1", "Nowhere/Nowhere", type = "Movie", year = 2010).let { it to Details(it, null, null, emptyList(), null, "x", emptyList(), emptyList(), ids = mapOf("imdb" to "tt1375666")) },
            Title("Breaking Bad", "x2", "Nowhere/Nowhere", type = "TvSeries", year = 2008).let { it to Details(it, null, null, emptyList(), null, null, listOf(Episode(null, 1, 1, "e", null, null, null)), emptyList()) },
            Title("Frieren: Beyond Journey's End", "x3", "Nowhere/Nowhere", type = "Anime", year = 2023).let { it to Details(it, null, null, emptyList(), null, null, listOf(Episode(null, 1, 1, "e", null, null, null)), emptyList(), ids = mapOf("mal" to "52991")) },
            Title("Queen of Tears", "x4", "Nowhere/Nowhere", type = "TvSeries", year = 2024).let { it to null },
        )) {
            val t0 = System.currentTimeMillis()
            val f = store.trailer(t, d)
            val found = System.currentTimeMillis() - t0
            val links = f.streams?.links ?: f.data?.let { store.trailers.streams(it).links }.orEmpty()
            println("FOUND   %-32s in %d ms".format(t.name, found))
            println("TRAILER %-32s %-22s %s in %d ms".format(t.name, f.data, links.joinToString { it.name }, System.currentTimeMillis() - t0))
            assertTrue(links.isNotEmpty(), "${t.name}: nothing to play")
            assertTrue(opens(ranked(links, 0).first().url), "${t.name}: its video doesn't open")
        }
        // One YouTube gives an HD stream for, and a trailer it gives only the 360p file for.
        for (id in listOf("dQw4w9WgXcQ", "qgN3YCu8NmU")) {
            val yt = Trailers(p).streams("yt:$id").links
            println("YOUTUBE $id " + yt.joinToString { it.name })
            assertTrue(yt.isNotEmpty(), "$id: nothing to play"); assertTrue(yt.all { opens(it.url) }, "$id: one doesn't open")
        }
    }
}
