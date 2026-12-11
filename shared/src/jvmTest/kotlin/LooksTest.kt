package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*
import kotlin.math.abs

/** Pictures of screens, without a device: LOOKS=<folder> ./gradlew :shared:jvmTest --tests '*LooksTest*' */
@OptIn(ExperimentalTestApi::class)
class LooksTest {
    private class Still(at: Long, val loads: Boolean = true) : Player {
        override var positionMs by mutableLongStateOf(at); override val durationMs = 1_430_000L; override val bufferedMs get() = positionMs + 120_000
        override var playing by mutableStateOf(true); override val buffering = false; override val ended = false; override val failure: Failure? = null; override val height = 1080; override val showing get() = loads
        override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {}
        override fun toggle() { playing = !playing }; override fun pause() {}; override fun seekTo(ms: Long) { positionMs = ms }; override fun release() {}
        override val deadSubtitles = emptySet<String>(); override val subtitleTracks = listOf(Track("1", "English", "en", true), Track("2", "中文 Chinese", "zh", false)); override val audioTracks = listOf(Track("3", "Japanese", "ja", true), Track("4", "English  5.1", "en", false))
        override val heights = listOf(1080, 720, 480); override val chosenHeight = 0; override val speed = 1f
        override fun selectSubtitle(id: String?) {}; override fun selectAudio(id: String) {}; override fun selectHeight(height: Int) {}; override fun changeSpeed(to: Float) {}; override fun delaySubtitles(ms: Long) {}; override fun look(prefs: Prefs) {}
    }
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    /** A phone, where the next [look] is one. */
    private var phone = false
    private class Fake(val real: Platform, val player: Player, tv: Boolean = true, val many: Int = 0) : Platform by real {
        override val isTv = tv
        // As a television's own: a remote's, not the computer's beneath.
        override val keyed get() = isTv
        /** Manga and Aniyomi run here, for the pages that show them. */
        var hosts = false
        override val reads get() = hosts
        /** Only profiles' own pictures are kept: everything else starts anew. */
        private val photos = HashMap<String, String>()
        override suspend fun read(name: String): String? = if (name.startsWith("photo-")) photos[name] else null
        override suspend fun write(name: String, text: String) { if (name.startsWith("photo-")) photos[name] = text }
        var newest = 1
        override suspend fun follow(url: String): Pair<String, String> = if (url.endsWith("none") || "CSasian" in url) throw java.io.IOException("HTTP 404") else "https://lists/" + url.substringAfterLast('/') to """{"name":"${url.substringAfterLast('/').replaceFirstChar { it.uppercase() }} list","pluginLists":["https://lists/plugins"]}"""
        override val deviceName = "Android TV · CineXDR+ · Box"
        override suspend fun secret(name: String) = if (signedIn) """{"Trakt":{"token":"a"},"AniList":{"token":"b"}}""" else null
        override suspend fun keepSecret(name: String, text: String?) {}
        var signedIn = false
        /** How long the party server takes to make a room, to see a button at work. */
        var roomsWait = 0L
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = also { if (url.endsWith("/v1/rooms") && roomsWait > 0) kotlinx.coroutines.delay(roomsWait) }.let { Answer(200, (if ("device/code" in url) """{"device_code":"D","user_code":"5F2A91C8","verification_url":"https://trakt.tv/activate","interval":60,"expires_in":600}""" else if (url.endsWith("/pair")) """{"pin":"482913"}""" else if ("/pair/" in url) """{"waiting":true}""" else if (url.endsWith("/devices")) """{"devices":[{"id":"${headers["x-device-id"]}","name":"Android%20TV%20%C2%B7%20CineXDR%20%C2%B7%20Box","lastSeen":${System.currentTimeMillis()}},{"id":"other123","name":"Mac%20%C2%B7%20SkyStream","lastSeen":${System.currentTimeMillis() - 7_300_000}}]}""" else """{"seq":1,"entries":[]}""").encodeToByteArray()) }
        var hear: (String) -> Unit = {}
        /** What this device said to the party's room. */
        val told = java.util.Collections.synchronizedList(ArrayList<String>())
        override fun socket(url: String, onText: (String) -> Unit, onEnd: (Int) -> Unit): Socket { hear = onText; return object : Socket { override fun send(text: String) { told += text }; override fun close() {} } }
        override suspend fun delete(path: String) {}
        override suspend fun fetch(url: String) = if (url == "https://lists/plugins") listOf("KokoTV:zh", "DramaCool:en", "AniWave:en", "Viki:ko", "NetMirror:hi", "OneTouch:en", "Bilibili:zh", "AsiaFlix:th").joinToString(",", "[", "]") { x -> """{"internalName":"${x.substringBefore(':')}","name":"${x.substringBefore(':')}","url":"u","version":$newest,"status":${if (x.startsWith("Viki")) 0 else 1},"language":"${x.substringAfter(':')}","tvTypes":["TvSeries","Movie"]}""" }
            else if (url.endsWith(".m3u")) "#EXTM3U\n" + listOf("CNN Headlines:News", "Bloomberg TV+:News", "Little Stars Universe:Kids", "Scripps News:News", "NHK World Japan:World", "Al Jazeera English:World").joinToString("\n") { x -> "#EXTINF:-1 group-title=\"${x.substringAfter(':')}\",${x.substringBefore(':')}\nhttps://tv/${x.hashCode()}.m3u8" }
            else if (url.endsWith("/manifest.json") && "n.b" !in url) """{"name":"Cinemeta","version":"3.0","types":["movie"],"resources":["catalog","meta"],"catalogs":[{"type":"movie","id":"top","name":"Popular"}]}"""
            else if (url == "https://n.b/manifest.json") """{"name":"Nuvio one","version":"2","scrapers":[{"id":"a","name":"AllAnime","filename":"a.js","supportedTypes":["tv"],"contentLanguage":["en"]},{"id":"b","name":"UHDMovies","filename":"b.js"},{"id":"c","name":"Off one","filename":"c.js","enabled":false}]}"""
            else if ("/meta/movie/tt1" in url) """{"meta":{"name":"A film","moviedb_id":27205}}"""
            else if ("suggestion/x/" in url) """{"d":[{"id":"tt1","l":"Teach You a Lesson","y":2026,"qid":"tvSeries"},{"id":"tt2","l":"Teachers","y":2016,"qid":"tvSeries"},{"id":"tt3","l":"Teacher's Pet","y":1958,"qid":"movie"}]}"""
            else if ("/catalog/" in url) """{"metas":[{"id":"tt1","type":"movie","name":"A film"}]}"""
            else if ("aniskip" in url) """{"results":[{"interval":{"startTime":10,"endTime":100},"skipType":"op"},{"interval":{"startTime":1290,"endTime":1428},"skipType":"ed"}]}""" else "{}"
        override suspend fun engine(request: String): String = when {
            "loadLinks" in request && many > 0 -> """{"id":1,"result":{"links":[${(1..many).joinToString(",") { """{"name":"Server $it","url":"u$it","quality":1080,"type":"M3U8"}""" }}],"subtitles":[]}}"""
            "loadLinks" in request -> """{"id":1,"result":{"links":[{"name":"VidPlay 1080p","url":"u","quality":1080,"type":"M3U8"},{"name":"VidPlay 720p","url":"v","quality":720,"type":"M3U8"}],"subtitles":[]}}"""
            "\"load\"" in request -> """{"id":1,"result":{"name":"One Piece","url":"t","type":"Anime","episodes":[{"name":"a","season":1,"episode":1,"data":"1"},{"name":"b","season":1,"episode":2,"data":"2"},{"name":"c","season":1,"episode":3,"data":"3"}],"syncIds":{"mal":"21"}}}"""
            "loadPlugin" in request -> """{"id":1,"result":{"providers":[{"name":"S","hasMainPage":true,"sections":[]}]}}"""
            else -> """{"id":1,"result":{}}"""
        }
        override suspend fun download(url: String, name: String) = "p"
        @Composable override fun BackHandler(enabled: Boolean, onBack: () -> Unit) {}
        @Composable override fun rememberPlayer(bufferMb: Int, software: Boolean) = player
        // No page's trailer: those are TrailersTest's.
        @Composable override fun rememberPreview(): Player? = null
        @Composable override fun Video(player: Player, modifier: Modifier) { Box(modifier.background(Brush.linearGradient(listOf(Color(0xFF38506B), Color(0xFF8A6B4F), Color(0xFF1B2A38))))) }
    }
    /** One that has pictures of other moments, as mpv's does: a made one, for whichever is asked. */
    private class Previewed(at: Long, val still: Still = Still(at)) : Player by still, Previews {
        override var previewMs by mutableLongStateOf(-1L)
        override val previewPicture = org.jetbrains.skia.Surface.makeRasterN32Premul(320, 180).run { canvas.clear(0xFF6B3850.toInt()); canvas.drawCircle(220f, 80f, 50f, org.jetbrains.skia.Paint().apply { color = 0xFFF2BE3E.toInt() }); makeImageSnapshot().toComposeImageBitmap() }
        override val previewExact = true
        override fun preview(ms: Long) { previewMs = ms }
    }
    /** How many streams the next [look]'s source gives, where not its two. */
    private var many = 0
    /** The player the next [look] has, where not a still one. */
    private var next: Player? = null
    /** The size of the next [look]. */
    private var area = 960.dp to 540.dp
    private fun ComposeUiTest.look(name: String, at: Long, more: ComposeUiTest.(Store, Nav) -> Unit = { _, _ -> }, content: @Composable (Store, Nav) -> Unit) {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), next ?: Still(at), !phone, many), scope); val nav = Nav(); next = null; many = 0; val area = area; this@LooksTest.area = 960.dp to 540.dp; phone = false
        runBlocking { store.start().join(); store.toggleInstall(PluginInfo("P", "P", "u"), Repo("r", "R")).join(); runCatching { store.details(t) } }
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides true) { Box(Modifier.size(area.first, area.second).background(Ink.base)) { content(store, nav) } } }
        waitForIdle(); more(store, nav); waitForIdle()
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); val png = org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes; File(dir, "$name.png").writeBytes(png) }
    }
    /** The player's controls brought up as a person would, as they stay away when it starts to play: the mouse moving (a computer's, or one on a television). */
    private fun ComposeUiTest.wake() {
        // Once it plays: the controls going away gives the player the keys.
        waitUntil(timeoutMillis = 8000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; Thread.sleep(300); waitForIdle()
        onRoot().performMouseInput { moveTo(center); moveTo(center + androidx.compose.ui.geometry.Offset(4f, 4f)) }
        waitForIdle()
    }
    /** A chip under the mouse in Library's first row, beneath My list and Downloads: its ring, 6dp outside it, shows above it too, not cut where the two slide. */
    @Test fun chipRingWhole() = runComposeUiTest { look("library-chip-hover", 0, { s, _ ->
        runOnIdle { s.toggleSaved(t); s.newCollection("Mine", t) }; waitForIdle()
        onNodeWithText("Mine").performMouseInput { moveTo(center) }; waitForIdle(); mainClock.advanceTimeBy(500); waitForIdle()
        val b = onNodeWithText("Mine").fetchSemanticsNode().boundsInRoot
        val img = onRoot().captureToImage().asSkiaBitmap()
        // The middle of the ring's line above the chip (36dp high): 18dp up from its middle, then 4.5dp.
        val y = (b.center.y - (18 + 4.5f) * density.density).toInt(); val x = b.center.x.toInt()
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "library-chip-ring.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(img).encodeToData()!!.bytes) }
        val c = img.getColor(x, y); val g = (c shr 8) and 0xFF; val bl = c and 0xFF
        assertTrue(g > 50 && g > bl + 25, "No ring above the chip at $x,$y: ${Integer.toHexString(c)}")
    }) { _, nav -> Column { LibraryAndDownloads(nav, androidx.compose.runtime.saveable.rememberSaveableStateHolder()) } } }
    private val t = Title("One Piece", "t", "P/S", type = "Anime", year = 1999)
    private val eps = (1..3).map { Episode(listOf("I'm Luffy!", "Pirate Hunter", "Morgan")[it - 1], 1, it, "$it", null, null, null) }

    @Test fun intro() = runComposeUiTest { mainClock.autoAdvance = true; look("player-intro", 40_000, { _, _ -> waitUntil(timeoutMillis = 8000) { onAllNodesWithText("Skip intro").fetchSemanticsNodes().isNotEmpty() } }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } }
    /** Paused a while, untouched: what is playing over the picture, in place of the controls. */
    @Test fun resting() = runComposeUiTest { mainClock.autoAdvance = true; next = Still(300_000).also { it.playing = false }; look("player-resting", 300_000, { _, _ ->
        waitUntil(timeoutMillis = 15_000) { onAllNodesWithText("You're watching").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Pirate Hunter").assertExists(); onNodeWithText("S1 E2").assertExists()
        if (System.getenv("LOOKS") != null) repeat(10) { Thread.sleep(100); mainClock.advanceTimeBy(100); waitForIdle() }
    }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps.map { it.copy(plot = "Luffy meets Zoro, a swordsman the navy has tied up in its yard, and asks him to join his crew. Captain Morgan's son has other plans.") }, 1, 0) }, nav) } }
    /** Android's player: not playing a moment while it loads where a seek went, though it is to play. */
    private class Loads(val s: Still) : Player by s { override val going = true; override fun seekExactly(ms: Long) = seekTo(ms); override fun seekTo(ms: Long) { s.seekTo(ms); s.playing = false; Thread { Thread.sleep(300); s.playing = true }.start() } }
    /** A seek with the controls away (left or right) shows the line of time alone and its time, not the controls: while playing (the loading after it brings nothing up) and from the paused screen. */
    @Test fun seekGlance() {
        for (paused in listOf(false, true)) runComposeUiTest {
            mainClock.autoAdvance = true; val still = Still(300_000).also { it.playing = !paused }; next = if (paused) still else Loads(still)
            look("player-seek-glance-${if (paused) "paused" else "playing"}", 300_000, { _, _ ->
                fun up() = onAllNodesWithText("One Piece").fetchSemanticsNodes().isNotEmpty()
                if (paused) waitUntil(timeoutMillis = 15_000) { onAllNodesWithText("You're watching").fetchSemanticsNodes().isNotEmpty() }
                else { waitUntil(timeoutMillis = 8000) { still.showing && onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; repeat(5) { Thread.sleep(100); waitForIdle(); assertFalse(up(), "The controls came up as it began to play") } }
                for (i in 1..2) {
                    onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionRight) }
                    waitUntil(timeoutMillis = 3000) { onAllNodesWithText("/  23:50", substring = true).fetchSemanticsNodes().isNotEmpty() }
                    repeat(12) { Thread.sleep(100); waitForIdle(); assertFalse(up(), "The controls came up with seek $i"); assertTrue(onAllNodesWithText("You're watching").fetchSemanticsNodes().isEmpty()) }
                    runCatching { waitUntil(timeoutMillis = 3000) { still.positionMs == 300_000L + i * 10_000 } }.onFailure { fail("Seek $i: at ${still.positionMs}") }
                }
            }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
        }
    }
    /** The mouse over the line of time: a picture of that moment above it, and its time. */
    @Test fun preview() = runComposeUiTest { mainClock.autoAdvance = true; val p = Previewed(600_000); next = p; look("player-preview", 600_000, { s, _ ->
        wake(); waitUntil(timeoutMillis = 8000) { onAllNodesWithText("One Piece").fetchSemanticsNodes().isNotEmpty() }
        onRoot().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(width * .3f, height - 200f)); for (y in (height - 200)..(height - 40) step 4) moveTo(androidx.compose.ui.geometry.Offset(width * .3f, y.toFloat())) }
        waitUntil(timeoutMillis = 4000) { p.previewMs >= 0 }
        onRoot().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(width * .3f, height * 463f / 540)) }
        waitUntil(timeoutMillis = 4000) { abs(p.previewMs - 1_430_000 * .3) < 60_000 }
    }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } }
    @Test fun credits() = runComposeUiTest { look("player-credits", 1_300_000, { _, _ -> waitUntil(timeoutMillis = 8000) { onAllNodesWithText("Next").fetchSemanticsNodes().isNotEmpty() } }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } }
    /** The controls over a playing video: each thing to choose by its name in one bar below, on a phone lying down in a long language and a short one, and on a computer. */
    @Test fun playerBar() { for (lang in listOf("en", "ta", "zh", "desk")) runComposeUiTest {
        mainClock.autoAdvance = true
        val desk = lang == "desk"; val l = if (desk) "en" else lang
        runBlocking { Lang.use(l) }; if (!desk) { area = 844.dp to 390.dp; phone = true }
        look("player-bar-$lang", 300_000, { s, _ -> runBlocking { Lang.use(l) }; wake(); waitUntil(timeoutMillis = 8000) { onAllNodesWithText(tr("Streams")).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText(tr("Subtitles")).assertExists(); onNodeWithText(tr("Episodes")).assertExists()
        }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
    }; runBlocking { Lang.use("en") } }
    /** A computer's space plays and pauses after a click on the controls left the focus on a button, and after the controls hid with it. */
    @Test fun spaceAfterClick() = runComposeUiTest {
        // It begins paused, as the controls stay away when it begins to play.
        mainClock.autoAdvance = true; val still = Still(300_000).also { it.playing = false }; next = still; phone = true  // not a television: a computer's mouse and keys
        look("player-space-after-click", 300_000, { _, _ ->
            fun up() = onAllNodesWithText("One Piece").fetchSemanticsNodes().isNotEmpty()
            fun space() = onAllNodes(isRoot())[0].performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Spacebar) }
            waitUntil(timeoutMillis = 8000) { up() }
            // Played with a click on its button, which keeps the focus; the space pauses, and plays again.
            onNodeWithContentDescription(tr("Play")).performMouseInput { click(center) }; waitForIdle()
            assertTrue(still.playing, "The click didn't play")
            space(); waitForIdle(); assertFalse(still.playing, "Space after a click didn't pause")
            space(); waitForIdle(); assertTrue(still.playing, "Space after a click didn't play")
            // The controls hide as it plays, with the button that had the focus.
            waitUntil(timeoutMillis = 8000) { !up() }
            space(); waitForIdle(); assertFalse(still.playing, "Space with the controls away didn't pause")
        }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
    }
    /** While one opens, with the streams turned off (Settings → Player): the title's picture alone, no streams nor words. */
    @Test fun openingBare() = runComposeUiTest {
        mainClock.autoAdvance = true; next = Still(0, loads = false); phone = true; many = 20
        look("player-opening-bare", 0, { s, _ ->
            s.setPrefs { it.copy(openingStreams = false) }; mainClock.advanceTimeBy(1500); waitForIdle()
            assertTrue(onAllNodesWithText("Server 1").fetchSemanticsNodes().isEmpty(), "The streams showed")
            assertTrue(onAllNodesWithText(t.name).fetchSemanticsNodes().isEmpty(), "The title's name showed")
        }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
    }
    /** Many streams while one opens, on a computer: the wheel goes down the list to the last of them, not the sound (as two users asked); so does a finger on a phone. */
    @Test fun openingScrolls() = runComposeUiTest {
        mainClock.autoAdvance = true; next = Still(0, loads = false); phone = true; many = 20
        look("player-opening-scrolled", 0, { _, _ ->
            waitUntil(timeoutMillis = 8000) { onAllNodesWithText("Server 1").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("Server 20").assertDoesNotExist()
            // Where the list is, wherever it goes as it scrolls.
            val at = onNodeWithText("Server 2").fetchSemanticsNode().boundsInRoot.center
            fun last() = onAllNodesWithText("Server 20").fetchSemanticsNodes().isNotEmpty()
            repeat(40) { if (!last()) { onAllNodes(isRoot())[0].performMouseInput { moveTo(at); scroll(3f) }; waitForIdle() } }
            assertTrue(last(), "The wheel didn't go down the streams")
            assertTrue(onAllNodes(hasText("Volume", substring = true)).fetchSemanticsNodes().isEmpty(), "The wheel changed the sound")
            onAllNodes(isRoot())[0].performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(5f, 5f)) }; waitForIdle(); mainClock.advanceTimeBy(500); waitForIdle()
        }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
    }
    /** The same from the paused screen's details: a click plays (as a user did, on Windows), then the space pauses. */
    @Test fun spaceAfterResting() = runComposeUiTest {
        mainClock.autoAdvance = true; val still = Still(300_000).also { it.playing = false }; next = still; phone = true
        look("player-space-after-resting", 300_000, { _, _ ->
            fun space() = onAllNodes(isRoot())[0].performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Spacebar) }
            waitUntil(timeoutMillis = 15_000) { onAllNodesWithText("You're watching").fetchSemanticsNodes().isNotEmpty() }
            onAllNodes(isRoot())[0].performMouseInput { click(center) }; waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
            assertTrue(still.playing, "The click didn't play")
            space(); waitForIdle(); assertFalse(still.playing, "Space after the paused screen didn't pause")
        }) { store, nav -> if (store.ready && store.sources.isNotEmpty()) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) }
    }
    /** One of the cast on a phone: their picture beside their name, born when (and their age) and where, a few lines of their story (More for the rest), then their films and their shows, a row each. */
    @Test fun personPage() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        area = 390.dp to 844.dp; phone = true
        val works = Page((1..4).map { Title("Film $it", "movie/$it", TMDB, null, null, "Movie", 2000 + it, 7.4) } + (1..3).map { Title("Show $it", "tv/$it", TMDB, null, null, "TvSeries", 2010 + it) }, false)
        val story = "Matthew Paige Damon is an American actor, film producer, and screenwriter. Ranked among Forbes' most bankable stars, the films in which they have appeared have collectively earned over \$3.88 billion at the North American box office. ".repeat(3)
        look("person-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; repeat(3) { Thread.sleep(50); waitForIdle() }
            onNodeWithText(tr("Biography")).assertExists(); onNodeWithText(tr("October"), substring = true).assertExists(); onNodeWithText(tr("More")).assertExists()
            onNodeWithText(said(tr("Movies"))).assertExists(); onNodeWithText("IMDb").assertExists(); onAllNodesWithText("2001  ★ 7.4")[0].assertExists()
            // The shows have a row of their own, beneath the films'.
            onAllNodes(hasScrollToKeyAction())[0].performScrollToKey("shows"); waitForIdle()
            onNodeWithText(said(tr("Shows"))).assertExists(); assertTrue(onAllNodesWithText("Film 1").fetchSemanticsNodes().none { it.boundsInRoot.top > onNodeWithText(said(tr("Shows"))).fetchSemanticsNode().boundsInRoot.top })
        }) { _, n ->
            CompositionLocalProvider(LocalWide provides false) {
                PersonScreen(remember { Screen.PersonOf(Person("Matt Damon", null, null), Pager(CoroutineScope(Dispatchers.Unconfined), works) { works }) { About(null, "Acting", "1970-10-08", null, "Cambridge, Massachusetts, USA", story, "https://www.themoviedb.org/person/1892", "https://www.imdb.com/name/nm0000354/") } }, n)
            }
        }
    }; runBlocking { Lang.use("en") } }
    /** Explore's search on a phone: what was searched before, then what was found, in a long language and a short one. */
    @Test fun exploreFind() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        val found = Page((1..7).map { Title("Interstellar $it", "movie/$it", TMDB, null, null, "Movie", 2014) }, false)
        look("explore-find-$lang", 0, { s, _ -> runBlocking { Lang.use(lang) }; s.searched("frieren"); s.searched("interstellar"); waitForIdle(); onNodeWithText(tr("Searched before")).assertExists(); onNodeWithText("frieren").assertExists() }) { s, n ->
            val f = remember { Screen.ExploreFind(Exploring.Films) }
            ExploreFindScreen(f, n)
        }
        area = 390.dp to 800.dp; phone = true
        look("explore-found-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle(); assertTrue(onAllNodesWithText("Interstellar 1").fetchSemanticsNodes().isNotEmpty()) }) { s, n ->
            val f = remember { Screen.ExploreFind(Exploring.Manga).also { it.query.edit { append("interstellar") }; it.asked = "interstellar"; it.pager = Pager(CoroutineScope(Dispatchers.Unconfined), found) { found } } }
            ExploreFindScreen(f, n)
        }
    }; runBlocking { Lang.use("en") } }
    /** Explore on a phone with Manga chosen: its three tabs at the top in a long language and a short one, the search and filters still beside them. */
    @Test fun exploreTabs() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("explore-tabs-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle()
            // The category is chosen on Home's button: no tabs of its own, its filters first.
            assertTrue(onAllNodesWithText(tr("Films & shows")).fetchSemanticsNodes().isEmpty())
            mainClock.advanceTimeBy(2000); waitForIdle()
            val name = onNodeWithText(Media.Manga.label).fetchSemanticsNode().boundsInRoot
            assertTrue(name.left >= 0f, "$name")
        }) { s, n ->
            LaunchedEffect(Unit) { s.useMedia(Media.Manga) }
            CompositionLocalProvider(LocalWide provides false) { ExploreScreen(n) }
        }
    }; runBlocking { Lang.use("en") } }
    /** Settings, Downloads on a computer: which folder they are kept in, its path, and to open it, in a long language and a short one, narrow. */
    @Test fun downloadFolders() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("download-folders-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle(); onNodeWithText(tr("Keep them in")).assertExists(); onNodeWithText(Folder.Own.label).assertExists(); onNodeWithText("/tmp/none/downloads").assertExists(); onNodeWithText(tr("Open the folder")).assertExists() }) { _, n -> SettingPage(Part.Downloads, n) }
    }; runBlocking { Lang.use("en") } }
    /** Keep watching as posters on a phone: a long badge kept within the poster, where it is and what is left each a line beneath. */
    @Test fun watchPosters() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 430.dp to 360.dp; phone = true
        look("watch-posters-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle(); onNodeWithText(tr("{1} min left", 17L)).assertExists(); onNodeWithText(tr("New episode")).assertExists() }) { _, _ ->
            Row(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) {
                WatchCard(Progress(t, "1", "a", 400_000, 1_430_000, 0, 1, 3, null), 118.dp, 0, Modifier, {}, {}, posters = true) {}
                WatchCard(Progress(t, "1", "a", 0, 0, 0, 1, 4, null, newEpisode = true), 118.dp, 0, Modifier, {}, {}, posters = true) {}
                WatchCard(Progress(t, "1", "a", 9, 10, 0, 1, 4, null, caughtUp = true), 118.dp, 0, Modifier, {}, {}, posters = true) {}
            }
        }
    }; runBlocking { Lang.use("en") } }
    /** Keep watching wide, with the title's own picture where there is one, else the episode's. */
    @Test fun watchBackdrops() = runComposeUiTest {
        area = 700.dp to 260.dp; phone = true
        look("watch-backdrops", 0) { _, _ ->
            Row(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) {
                WatchCard(Progress(t, "1", "a", 400_000, 1_430_000, 0, 1, 3, "still", backdrop = "wide"), 190.dp, 0, Modifier, {}, {}, backdrops = true) {}
                WatchCard(Progress(t, "1", "a", 0, 0, 0, 1, 4, "still", newEpisode = true), 190.dp, 0, Modifier, {}, {}, backdrops = true) {}
                WatchCard(Progress(t, "1", "a", 9, 10, 0, 1, 4, null, caughtUp = true), 190.dp, 0, Modifier, {}, {}, backdrops = true) {}
            }
        }
    }
    /** A new version's sheet: its notes in parts, the buttons beneath them; on a phone from the bottom, wide beside the page. */
    @Test fun updateNotes() { for (lang in listOf("en", "ta", "zh")) for (wide in listOf(true, false)) runComposeUiTest {
        runBlocking { Lang.use(lang) }; if (!wide) { area = 390.dp to 800.dp; phone = true }
        val md = File("../dist/v0.9.0-beta.6/NOTES.md").takeIf { it.exists() }?.readText() ?: SIX
        look("update-notes-$lang-${if (wide) "wide" else "phone"}", 0, { s, n -> runBlocking { Lang.use(lang) }; n.sheet = updateSheet(s, Release("0.9.0-beta.6", md, "https://x", "https://x/a.apk")); waitForIdle()
            onNodeWithText(tr("Update now")).assertExists(); onNodeWithText(tr("Later")).assertExists(); onNodeWithText(tr("New").uppercase()).assertExists(); onNodeWithText("Your Trakt", substring = true).assertExists() }) { _, n ->
            CompositionLocalProvider(LocalWide provides wide) { Box(Modifier.fillMaxSize()) { n.sheet?.let { SheetPanel(it, n, Modifier) } } }
        }
    }; runBlocking { Lang.use("en") } }
    /** Live TV's row and page on a phone; round channels (Settings, Live TV) too, in Tamil and Chinese as well, for their names under the circles. */
    @Test fun liveTv() { for ((lang, round) in listOf("en" to false, "ta" to false, "zh" to false, "en" to true, "ta" to true, "zh" to true)) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("live-$lang" + if (round) "-round" else "", 0, { s, _ -> runBlocking { Lang.use(lang); if (round) s.setPrefs { it.copy(liveRound = true) }; assertEquals(counted(6, "channel"), s.live.add("https://tv/list.m3u")); s.live.load(); repeat(20) { if (!s.live.loading) return@repeat; Thread.sleep(50) } }; waitForIdle(); assertEquals(2, onAllNodesWithText(tr("Live TV")).fetchSemanticsNodes().size)
            // The page, worked out away from the screen's thread, has come: the channel in the row and in the grid, and the groups.
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("CNN Headlines").fetchSemanticsNodes().size == 2 }; onNodeWithText("News").assertExists() }) { _, nav ->
            Column { LiveRow(nav, 20.dp); Box(Modifier.weight(1f)) { LiveScreen(remember { Screen.LiveChannels() }, nav) } }
        }
    }; runBlocking { Lang.use("en") } }
    /** Save to: a new collection's name typed, then Done (not +), makes it, with the title in it. */
    @Test fun saveToDone() = runComposeUiTest {
        area = 390.dp to 800.dp; phone = true
        look("save-to", 0, { s, n ->
            onNodeWithText(tr("New collection")).performTextInput("Weekend"); onNodeWithText(tr("Done")).performClick(); waitForIdle()
            assertEquals(listOf(t.key), s.saved.collections.single { it.name == "Weekend" }.items.map { it.key }); assertNull(n.saveTo)
        }) { _, nav -> remember { nav.saveTo = t }; Box(Modifier.fillMaxSize()) { nav.saveTo?.let { SaveToPanel(it, nav, Modifier) } } }
    }
    /** Words for streams to play first and last, under Player, Quality: kept as typed, on a phone in a long language and a short one. */
    @Test fun playFirst() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("play-first-$lang", 0, { s, _ ->
            runBlocking { Lang.use(lang) }; waitForIdle()
            onNodeWithText(tr("Quality")).performClick(); waitForIdle()
            onNodeWithText(tr("Such as RD+, 1080p, Vidcloud")).performTextInput("RD+, 1080p")
            mainClock.advanceTimeBy(1500); waitForIdle()
            assertEquals("RD+, 1080p", s.prefs.playFirst); assertEquals("", s.prefs.playLast)
        }) { _, nav -> PlayerSettings(nav) }
        runBlocking { Lang.use("en") }
    } }
    /** The person's own group of channels: on Home's row (called by its name), chosen on the page, and a channel put in groups. */
    @Test fun liveGroups() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("live-groups-$lang", 0, { s, n ->
            runBlocking { Lang.use(lang); s.live.add("https://tv/list.m3u"); repeat(40) { if (!s.live.loading && s.live.channels.isNotEmpty()) return@repeat; Thread.sleep(50) } }; waitForIdle()
            val by = s.live.channels.associateBy { it.title.name }
            // Nothing in Favourites: the first of them all. An empty group chosen for the row: the same, rather than no row.
            val firsts = s.live.channels.take(6).map { it.title.name }
            assertEquals(firsts, s.live.row().map { it.title.name }); assertEquals(FAVOURITES, s.live.rowGroup().id)
            runOnIdle { val empty = s.live.newGroup("Empty"); s.setPrefs { it.copy(liveRowFrom = empty) } }
            assertEquals(firsts, s.live.row().map { it.title.name }); runOnIdle { s.live.deleteGroup(s.prefs.liveRowFrom) }; assertEquals(FAVOURITES, s.prefs.liveRowFrom)
            // In Favourites: those alone, kept where Home's row was kept before groups (so older versions and sync read them as ever).
            runOnIdle { s.live.toggleIn(FAVOURITES, by["Scripps News"]!!) }
            assertEquals(listOf("Scripps News"), s.live.row().map { it.title.name }); assertEquals(listOf(by["Scripps News"]!!.title.key), s.prefs.livePinned)
            runOnIdle { val id = s.live.newGroup("My fave channels", by["NHK World Japan"]); s.live.toggleIn(id, by["Bloomberg TV+"]!!); s.setPrefs { it.copy(liveRowFrom = id) } }
            waitForIdle()
            // The row: the group's two, in its order, and its name.
            assertEquals(listOf("NHK World Japan", "Bloomberg TV+"), s.live.row().map { it.title.name })
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("My fave channels").fetchSemanticsNodes().size == 2 }
            onNodeWithText(tr("Favourites")).assertExists()
            // Chosen on the page: only its channels there.
            onAllNodesWithText("My fave channels")[1].performClick(); waitForIdle()
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("CNN Headlines").fetchSemanticsNodes().isEmpty() }
            assertEquals(2, onAllNodesWithText("NHK World Japan").fetchSemanticsNodes().size)
            System.getenv("LOOKS")?.let { dir -> java.io.File(dir).mkdirs(); java.io.File(dir, "live-group-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
            // Held on the page: Add to a group, and the panel with the group ticked.
            onAllNodesWithText("Bloomberg TV+")[1].performTouchInput { longClick(androidx.compose.ui.geometry.Offset(centerX, -60f)) }; waitForIdle()
            onNodeWithText(tr("Add to Favourites")).assertExists(); onNodeWithText(tr("Add to a group")).performClick(); waitForIdle()
            // The panel: Favourites first, then the person's own.
            assertTrue(onAllNodesWithText(tr("Favourites")).fetchSemanticsNodes().size >= 2)
            assertEquals(by["Bloomberg TV+"], n.groupFor)
            // A new name typed, then Done (not +): the group is made, with the channel in it.
            onAllNodesWithText(tr("New group")).filter(hasSetTextAction()).onFirst().performTextInput("News I watch"); onNodeWithText(tr("Done")).performClick(); waitForIdle()
            assertEquals(listOf(by["Bloomberg TV+"]!!.title.key), s.prefs.liveGroups.single { it.name == "News I watch" }.keys); assertNull(n.groupFor)
        }) { _, nav ->
            Box { Column { LiveRow(nav, 20.dp); Box(Modifier.weight(1f)) { LiveScreen(remember { Screen.LiveChannels() }, nav) } }
                nav.sheet?.let { SheetPanel(it, nav, Modifier) }; nav.groupFor?.let { GroupPanel(it, nav, Modifier) } }
        }
    }; runBlocking { Lang.use("en") } }
    /** Held, the row is arranged: dragged and moved along, then kept in that order. */
    @Test fun liveArrange() = runComposeUiTest {
        area = 390.dp to 400.dp; phone = true
        look("live-arrange", 0, { s, _ ->
            runBlocking { s.live.add("https://tv/list.m3u"); repeat(40) { if (!s.live.loading && s.live.channels.isNotEmpty()) return@repeat; Thread.sleep(50) } }; waitForIdle()
            val before = s.live.row().map { it.title.name }
            // Watched, a channel stays out of Keep watching.
            runOnIdle { val t = s.live.row()[0].title; val e = Episode(t.name, null, null, t.url, null, null, null); s.opened(t, e); s.watched(t, e, 60_000, 120_000); assertTrue(s.keepWatching().none { it.title.key == t.key }); assertTrue(s.saved.history.none { it.title.key == t.key }) }
            onNodeWithText(before[0]).performTouchInput { longClick(androidx.compose.ui.geometry.Offset(centerX, -60f)) }; waitForIdle()
            onNodeWithText(tr("Drag it into place, or use the arrows")).assertExists()
            System.getenv("LOOKS")?.let { dir -> java.io.File(dir).mkdirs(); java.io.File(dir, "live-held.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
            // The second is dragged straight away, without holding it: two places along.
            onNodeWithText(before[1]).performTouchInput { down(androidx.compose.ui.geometry.Offset(centerX, -60f)); moveBy(androidx.compose.ui.geometry.Offset(30f, 0f)); repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(26f, 0f)) }; up() }; waitForIdle()
            onNodeWithText(tr("Drag it into place, or use the arrows")).assertExists()
            System.getenv("LOOKS")?.let { dir -> java.io.File(dir).mkdirs(); java.io.File(dir, "live-arranging.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
            onNodeWithText(tr("Done")).performClick(); waitForIdle()
            onNodeWithText(tr("Drag it into place, or use the arrows")).assertDoesNotExist()
            val after = s.prefs.livePinned.map { k -> s.live.channels.first { it.title.key == k }.title.name }
            assertEquals(before.size, after.size); assertNotEquals(before, after); assertEquals(before[0], after[0]); assertTrue(after.indexOf(before[1]) >= 2, after.toString())
        }) { _, nav -> Column { LiveRow(nav, 20.dp) } }
    }
    /** Held at the end of the row, the one dragged goes along to the places out of view. */
    @Test fun liveDragsAlong() = runComposeUiTest {
        area = 390.dp to 400.dp; phone = true
        look("live-along", 0, { s, _ ->
            runBlocking { s.live.add("https://tv/list.m3u"); repeat(40) { if (!s.live.loading && s.live.channels.isNotEmpty()) return@repeat; Thread.sleep(50) } }; waitForIdle()
            val before = s.live.row().map { it.title.name }
            onNodeWithText(before[0]).performTouchInput { longClick(androidx.compose.ui.geometry.Offset(centerX, -60f)) }; waitForIdle()
            onNodeWithText(before[0]).performTouchInput {
                down(androidx.compose.ui.geometry.Offset(centerX, -60f))
                // To the right edge, and held there while the row goes along.
                repeat(12) { moveBy(androidx.compose.ui.geometry.Offset(25f, 0f)) }
                repeat(90) { moveBy(androidx.compose.ui.geometry.Offset(0.01f, 0f), 32) }
                up()
            }
            waitForIdle()
            onNodeWithText(tr("Done")).performClick(); waitForIdle()
            val after = s.prefs.livePinned.map { k -> s.live.channels.first { it.title.key == k }.title.name }
            assertEquals(before[0], after.last(), after.toString())
        }) { _, nav -> Column { LiveRow(nav, 20.dp) } }
    }
    /** Held and dragged on without lifting, as on a phone: the finger carries the channel along (the row doesn't scroll under it), and to the end past the edge. */
    @Test fun liveHoldAndDrag() = runComposeUiTest {
        area = 390.dp to 400.dp; phone = true
        look("live-hold-drag", 0, { s, _ ->
            runBlocking { s.live.add("https://tv/list.m3u"); repeat(40) { if (!s.live.loading && s.live.channels.isNotEmpty()) return@repeat; Thread.sleep(50) } }; waitForIdle()
            val before = s.live.row().map { it.title.name }
            onNodeWithText(before[0]).performTouchInput {
                down(androidx.compose.ui.geometry.Offset(centerX, -60f)); advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
                repeat(12) { moveBy(androidx.compose.ui.geometry.Offset(25f, 0f)) }
                repeat(90) { moveBy(androidx.compose.ui.geometry.Offset(0.01f, 0f), 32) }
                up()
            }
            waitForIdle()
            onNodeWithText(tr("Drag it into place, or use the arrows")).assertExists()
            onNodeWithText(tr("Done")).performClick(); waitForIdle()
            val after = s.prefs.livePinned.map { k -> s.live.channels.first { it.title.key == k }.title.name }
            assertEquals(before[0], after.last(), after.toString())
        }) { _, nav -> Column { LiveRow(nav, 20.dp) } }
    }
    @Test fun settings() = runComposeUiTest { look("settings", 0) { _, nav -> SettingsScreen(nav) } }
    /** The groups of lines on a phone, dark and light. */
    @Test fun settingsPhone() { for (room in listOf(Room.Ink, Room.Light)) runComposeUiTest {
        area = 390.dp to 800.dp; phone = true; Ink.use(Prefs(room = room))
        look("settings-phone-${room.name}", 0) { _, nav -> SettingsScreen(nav) }
    }; Ink.use(Prefs()) }
    @Test fun subtitleServices() = runComposeUiTest { look("services", 0, { _, _ -> onNodeWithText("OpenSubtitles").performClick(); waitForIdle(); onNodeWithText("Save and check").assertExists() }) { _, nav -> SettingPage(Part.Services, nav) } }
    @Test fun trackersPage() = runComposeUiTest { look("trackers", 0, { _, _ -> onNodeWithText("Trakt").performClick(); repeat(6) { Thread.sleep(50); waitForIdle() } }) { _, nav -> TrackersPage(nav) } }
    /** Settings' pages on a phone, in English, Tamil (long) and Chinese: the head with its picture, value pills, Player's groups, and Media servers with two servers added. */
    @Test fun settingPagesPhone() { for (lang in listOf("en", "ta", "zh")) {
        runComposeUiTest { runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
            look("servers-phone-$lang", 0, { s, _ -> runBlocking { Lang.use(lang); s.keepServer(MediaServer("a", ServerKind.Jellyfin, "Living room", "http://192.168.1.10:8096", "sam"), "t"); s.keepServer(MediaServer("b", ServerKind.Smb, "NAS", "smb://192.168.1.20", "sam", path = "Videos"), "p") }; repeat(3) { Thread.sleep(60); waitForIdle() } }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { ServersPage(nav) } } }
        runComposeUiTest { runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
            look("player-settings-phone-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; repeat(3) { Thread.sleep(60); waitForIdle() } }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { PlayerSettings(nav) } } }
        runComposeUiTest { runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
            look("services-phone-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; repeat(3) { Thread.sleep(60); waitForIdle() } }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { SettingPage(Part.Services, nav) } } }
    }; runBlocking { Lang.use("en") } }
    /** The new pages of Settings in the light room: pills, tiles and cards keep their edges on a light ground. */
    @Test fun settingPagesLight() { Ink.use(Prefs(room = Room.Light)); try {
        runComposeUiTest { look("servers-light", 0, { s, _ -> runBlocking { s.keepServer(MediaServer("a", ServerKind.Jellyfin, "Living room", "http://192.168.1.10:8096", "sam"), "t") }; repeat(3) { Thread.sleep(60); waitForIdle() } }) { _, nav -> ServersPage(nav) } }
        runComposeUiTest { look("player-settings-light", 0) { _, nav -> PlayerSettings(nav) } }
        runComposeUiTest { look("trackers-light", 0, { s, _ -> runBlocking { (s.platform as Fake).signedIn = true; s.trackers.load() }; waitForIdle() }) { _, nav -> TrackersPage(nav) } }
        runComposeUiTest { look("sync-off-light", 0) { _, nav -> SyncPage(nav) } }
        runComposeUiTest { look("sync-on-light", 0, { s, _ -> runBlocking { assertNull(s.sync.create()) }; repeat(5) { Thread.sleep(60); waitForIdle() } }) { _, nav -> SyncPage(nav) } }
    } finally { Ink.use(Prefs()) } }
    /** Every page of Settings on a phone. */
    @Test fun everySettingPagePhone() { for (part in Part.entries) runComposeUiTest { area = 390.dp to 800.dp; phone = true
        look("part-${part.name}", 0, { _, _ -> repeat(3) { Thread.sleep(60); waitForIdle() } }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { SettingPage(part, nav) } } } }
    @Test fun trackersOn() = runComposeUiTest { look("trackers-on", 0, { s, _ -> runBlocking { (s.platform as Fake).signedIn = true; s.trackers.load(); s.trackers.choose(Tracker.Trakt, Kindof.Anime).join() }; waitForIdle() }) { _, nav -> TrackersPage(nav) } }
    @Test fun syncPages() {
        runComposeUiTest { look("sync-off", 0) { _, nav -> SyncPage(nav) } }
        runComposeUiTest { look("sync-pin", 0, { _, _ -> onNodeWithText("Show a PIN").performClick(); waitForIdle(); Thread.sleep(200); waitForIdle() }) { _, nav -> SyncPage(nav) } }
        runComposeUiTest { look("sync-on", 0, { s, _ -> runBlocking { assertNull(s.sync.create()) }; repeat(5) { Thread.sleep(60); waitForIdle() } }) { _, nav -> SyncPage(nav) } }
        runComposeUiTest { area = 390.dp to 800.dp; phone = true; look("sync-on-phone", 0, { s, _ -> runBlocking { assertNull(s.sync.create()) }; repeat(5) { Thread.sleep(60); waitForIdle() } }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { SyncPage(nav) } } }
        runComposeUiTest { area = 390.dp to 800.dp; phone = true; look("sync-off-phone-pin", 0, { _, _ -> onNodeWithText("Show a PIN").performClick(); repeat(4) { Thread.sleep(60); waitForIdle() } }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { SyncPage(nav) } } }
    }
    /** Six digits shown on a device that syncs, for a new one to type; and where the new one types them. On a phone, in English, Tamil (long) and Chinese. */
    @Test fun syncOffer() { for (lang in listOf("en", "ta", "zh")) {
        runComposeUiTest { runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
            look("sync-offer-$lang", 0, { s, _ -> runBlocking { Lang.use(lang); assertNull(s.sync.create()) }; repeat(5) { Thread.sleep(60); waitForIdle() }
                onNodeWithText(tr("Add a device")).performClick(); repeat(5) { Thread.sleep(60); waitForIdle() }; onNodeWithText("482 913").assertExists(); onNodeWithText(tr("{1} left", "3:00")).assertExists()
                onNode(hasScrollToNodeAction()).performScrollToNode(hasText(tr("Show a QR code"))); onNodeWithText(tr("Show a QR code")).performClick(); repeat(3) { Thread.sleep(60); waitForIdle() }; onNodeWithText(tr("Hide the QR code")).assertExists() }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { SyncPage(nav) } } }
        runComposeUiTest { runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
            look("sync-join-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; repeat(3) { Thread.sleep(60); waitForIdle() }; onNodeWithText(tr("Code from your other device")).assertExists() }) { _, nav -> CompositionLocalProvider(LocalWide provides false) { SyncPage(nav) } } }
        // Wide (a computer, a television): the QR code beside the code, at all times.
        runComposeUiTest { runBlocking { Lang.use(lang) }; area = 1280.dp to 800.dp
            look("sync-offer-wide-$lang", 0, { s, _ -> runBlocking { Lang.use(lang); assertNull(s.sync.create()) }; repeat(5) { Thread.sleep(60); waitForIdle() }
                onNodeWithText(tr("Add a device")).performClick(); repeat(5) { Thread.sleep(60); waitForIdle() }; onNodeWithText("482 913").assertExists(); onNodeWithText(tr("Show another code")).assertExists() }) { _, nav -> SyncPage(nav) } }
    }; runBlocking { Lang.use("en") } }
    @Test fun about() { runComposeUiTest { look("settings-end", 0, { _, _ -> onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Licences")); waitForIdle() }) { _, nav -> SettingsScreen(nav) } }
        runComposeUiTest { look("developer", 0) { _, nav -> Box(Modifier.fillMaxSize()) { DeveloperPanel(nav) } } }
        runComposeUiTest { look("link", 0) { _, nav -> Box(Modifier.fillMaxSize()) { LinkPanel("Telegram", "https://t.me/csasian") {} } } } }
    @Test fun settingPages() { for (x in Part.entries) runComposeUiTest { look("settings-${x.name}", 0) { _, nav -> SettingPage(x, nav) } } }
    private suspend fun fill(s: Store) { s.addRepo("CSasian").join(); s.addRepo("megarepo").join(); s.addRepo("https://x.y/phisher").join(); for (r in s.saved.repos.take(2)) s.toggleInstall(r.plugins[0], r).join(); s.addAddon("stremio://v3-cinemeta.strem.io/manifest.json").join() }
    /** Check sources with one marked not working as it was used: said at the top with Remove them, which asks first; in a long language and a short one, on a phone too. */
    @Test fun checkRemoves() { for (lang in listOf("en", "ta", "zh")) for (narrow in listOf(false, true)) runComposeUiTest {
        runBlocking { Lang.use(lang) }; if (narrow) { area = 390.dp to 800.dp; phone = true }
        look("check-sources-$lang${if (narrow) "-phone" else ""}", 0, { s, nav ->
            runBlocking { Lang.use(lang) }
            val src = s.checkable.first(); runOnIdle { s.checks[src.id] = Store.SourceCheck(Store.Health.Broken, tr("It failed while in use: {1}", "HTTP 404"), at = s.platform.now()) }; waitForIdle()
            assertTrue(s.resting(src.id))
            onNodeWithText(tr("Remove them")).performClick(); waitForIdle()
            assertEquals(tr("Remove {1}?", src.name), nav.sheet!!.title)
        }) { s, nav -> CompositionLocalProvider(LocalWide provides !narrow) { SourceCheckScreen(nav) } }
    }; runBlocking { Lang.use("en") } }
    @Test fun extensions() = runComposeUiTest { look("extensions", 0, { s, _ -> runBlocking { fill(s) } }) { _, nav -> ExtensionsScreen(remember { Screen.Extensions(Kind.CloudStream) }, nav) } }
    /** Discover, wide and on a phone, in a long language and a short one: the lists read, a card each, Install at hand. */
    @Test fun discover() { for (lang in listOf("en", "ta", "zh")) for (narrow in listOf(false, true)) runComposeUiTest {
        runBlocking { Lang.use(lang) }; if (narrow) { area = 390.dp to 800.dp; phone = true }
        look("discover-$lang${if (narrow) "-phone" else ""}", 0, { s, _ ->
            runBlocking { Lang.use(lang) }; waitUntil(timeoutMillis = 5000) { s.discovery.offers.isNotEmpty() && !s.discovery.loading }; waitForIdle()
            // In the app's language and English at first: DramaCool (English) is there, KokoTV (Chinese) isn't, and nothing down.
            assertTrue(onAllNodesWithText("DramaCool").fetchSemanticsNodes().isNotEmpty()); if (lang != "zh") assertTrue(onAllNodesWithText("KokoTV").fetchSemanticsNodes().isEmpty(), lang); assertTrue(onAllNodesWithText("Viki").fetchSemanticsNodes().isEmpty(), "Down ones are left out at first")
            // Rows on its front: Films and series, with See all.
            assertTrue(onAllNodesWithText(Purpose.Films.named).fetchSemanticsNodes().size >= 2); onAllNodesWithText(tr("See all"))[0].assertExists()
        }) { s, nav -> CompositionLocalProvider(LocalWide provides !narrow) { ExtensionsScreen(remember { Screen.Extensions() }, nav) } }
    }; runBlocking { Lang.use("en") } }
    /** With a remote: the tab first, then down through the search, the filters and on to a card, which opens with OK. */
    /** With a remote: the Discover tab has the focus as the page opens, and each card and its Install can take it. */
    @Test fun discoverKeys() = runComposeUiTest {
        look("discover-keys", 0, { s, nav ->
            waitUntil(timeoutMillis = 5000) { s.discovery.offers.isNotEmpty() && !s.discovery.loading }
            waitUntil(timeoutMillis = 3000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
            onNode(isFocused()).assert(hasText("Discover", substring = true))
            // The empty search goes from its question to examples, as a ticker; each example finds something.
            onNodeWithText("What do you want to watch or read?").assertExists()
            waitUntil(timeoutMillis = 8000) { onAllNodesWithText("Try “", substring = true).fetchSemanticsNodes().isNotEmpty() }
            val example = onAllNodesWithText("Try “", substring = true).fetchSemanticsNodes()[0].config[androidx.compose.ui.semantics.SemanticsProperties.Text][0].text.substringAfter("“").substringBefore("”")
            assertTrue(s.discovery.offers.any { matches(it, example) } || example in listOf("Korean", "Japanese", "Indonesian"), example)
            assertTrue(onAllNodes(hasText("DramaCool") and isFocusable()).fetchSemanticsNodes().isNotEmpty()); assertTrue(onAllNodes(hasText("AniWave") and isFocusable()).fetchSemanticsNodes().isNotEmpty())
        }) { _, nav -> ExtensionsScreen(remember { Screen.Extensions() }, nav) }
    }
    /** Down from Discover's search goes to what it's for (the chips), then to the filters. */
    @Test fun downFromSearch() = runComposeUiTest {
        val ext = Screen.Extensions()
        look("discover-down", 0, { s, _ ->
            waitUntil(timeoutMillis = 5000) { s.discovery.offers.isNotEmpty() && !s.discovery.loading }
            waitUntil(timeoutMillis = 3000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; mainClock.advanceTimeBy(1500); waitForIdle()
            onNode(hasSetTextAction()).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus); waitForIdle()
            fun on() = onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()?.let { n -> n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }?.joinToString { t -> t.text } + " @" + n.boundsInRoot }
            assertTrue(on().orEmpty().startsWith("What do you want"), on())
            onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }; mainClock.advanceTimeBy(500); waitForIdle()
            assertTrue(on().orEmpty().startsWith("All"), on())
        }) { _, nav -> ExtensionsScreen(ext, nav) }
    }
    /** One's own list from Discover: an address pasted in the search is added as what it is; one word that finds nothing, as a short code. */
    @Test fun addFromDiscover() = runComposeUiTest {
        val ext = Screen.Extensions(); phone = true
        look("discover-address", 0, { s, nav ->
            waitUntil(timeoutMillis = 5000) { s.discovery.offers.isNotEmpty() && !s.discovery.loading }
            ext.find.text.edit { replace(0, length, "https://x.y/phisher") }; waitForIdle()
            onNodeWithText("Add this address").assertExists(); onNodeWithText("Add").performClick()
            waitUntil(timeoutMillis = 5000) { s.saved.repos.any { it.url == "https://lists/phisher" } }; waitForIdle()
            assertEquals("", ext.find.text.text.toString())
            ext.find.text.edit { replace(0, length, "megarepo") }; waitForIdle()
            onNodeWithText("Nothing matches.").assertExists(); onNodeWithText("Add “megarepo” as a short code").performClick()
            waitUntil(timeoutMillis = 5000) { s.saved.repos.any { it.url == "https://lists/megarepo" } }
            // One app's that has nothing yet says how to have some, and takes the person to its lists.
            ext.find.text.edit { replace(0, length, "") }; ext.find.from = Ecosystem.Nuvio; waitForIdle()
            onNodeWithText("No Nuvio extensions yet.").assertExists(); assertEquals(2, onAllNodesWithText("Add by address").fetchSemanticsNodes().size)
            onAllNodes(hasText("Add by address") and hasClickAction()).fetchSemanticsNodes().let { assertTrue(it.size == 2) }
            onAllNodes(hasText("Add by address") and hasClickAction()).onLast().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle()
            assertEquals(Pane.Installed, ext.tab); assertEquals(Kind.Nuvio, ext.kind); ext.tab = Pane.Discover; ext.came = null; ext.find.from = null; waitForIdle()
            onNodeWithText("Add by address").performClick(); waitForIdle(); assertEquals(Pane.Installed, ext.tab)
            // Back from there is back to Discover, not out of the page.
            val pages = nav.stack.size
            val keys = onAllNodes(hasClickAction()).fetchSemanticsNodes(); val at = keys.indices.minBy { keys[it].boundsInRoot.top + keys[it].boundsInRoot.left }
            onAllNodes(hasClickAction())[at].performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle()
            assertEquals(Pane.Discover, ext.tab); assertEquals(pages, nav.stack.size); assertNull(ext.came)
        }) { _, nav -> ExtensionsScreen(ext, nav) }
    }
    /** Esc in a field that has the focus still reaches the window, which takes it as Back. */
    @Test fun escapeInField() = runComposeUiTest {
        var reached = false
        look("escape", 0, { _, _ ->
            onNode(hasSetTextAction()).performClick(); waitForIdle()
            onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Escape) }; waitForIdle()
            assertTrue(reached, "Esc in a field reaches the window")
        }) { _, _ -> val t = remember { androidx.compose.foundation.text.input.TextFieldState() }
            Box(Modifier.fillMaxSize().onKeyEvent { if (it.key == androidx.compose.ui.input.key.Key.Escape && it.type == androidx.compose.ui.input.key.KeyEventType.KeyDown) { reached = true; true } else false }) { Field(t, "Find", Modifier.padding(40.dp)) {} } }
    }
    /** From an extension's page to its list, and back again by its back key. */
    @Test fun listAndBack() = runComposeUiTest {
        val ext = Screen.Extensions(); phone = true
        look("list-and-back", 0, { s, nav ->
            waitUntil(timeoutMillis = 5000) { s.discovery.offers.isNotEmpty() && !s.discovery.loading }
            val o = s.discovery.offers.first { it.name == "DramaCool" }
            runBlocking { s.discovery.install(o).join() }; s.discovery.done = null
            nav.push(Screen.Offered(o.key)); waitForIdle()
            onNodeWithText("Its list").performClick(); waitForIdle()
            assertTrue(nav.stack.last() is Screen.InList)
            onAllNodes(hasClickAction())[0].performClick(); waitForIdle()
            assertTrue(nav.stack.last() is Screen.Offered, nav.stack.map { it::class.simpleName }.toString())
        }) { _, nav -> when (val top = nav.stack.lastOrNull()) { is Screen.Offered -> OfferScreen(top, nav); is Screen.InList -> ListScreen(top, nav); else -> ExtensionsScreen(ext, nav) } }
    }
    /** One installed from Discover is under Installed, its list with it; its page says what it's for and what one gets. */
    @Test fun discoverInstalls() = runComposeUiTest {
        val ext = Screen.Extensions()
        look("discover-details", 0, { s, nav ->
            waitUntil(timeoutMillis = 5000) { s.discovery.offers.isNotEmpty() && !s.discovery.loading }; waitForIdle()
            val o = s.discovery.offers.first { it.name == "DramaCool" }
            runBlocking { s.discovery.install(o).join() }; waitUntil(timeoutMillis = 5000) { s.saved.installed.size == 2 }
            val list = o.listName; assertEquals(list, s.saved.repos.single().name); assertTrue(s.discovery.installed(o))
            // What now: it says where it went, and Open it goes there, with it chosen on Home.
            waitForIdle(); onNodeWithText("✓ DramaCool is installed").assertExists(); onNodeWithText("Open it").performClick(); waitForIdle()
            assertEquals(Tab.Home, nav.tab); assertTrue(s.current?.plugin == s.discovery.mine(o)?.key, "${s.current}")
            ext.tab = Pane.Installed; waitForIdle(); onNodeWithText(list).assertExists()
            nav.push(Screen.Offered(s.discovery.offers.first { it.name == "AniWave" }.key)); waitForIdle()
            onNodeWithText("What it's for".uppercase()).assertExists(); onNodeWithText("How it works".uppercase()).assertExists(); onNodeWithText("Android, Mac, Windows and iPhone").assertExists()
        }) { _, nav -> when (val top = nav.stack.lastOrNull()) { is Screen.Offered -> OfferScreen(top, nav); else -> ExtensionsScreen(ext, nav) } }
    }
    /** Aniyomi's tab, its chip among the others, on a phone in English, Tamil and Chinese. */
    @Test fun aniyomi() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("extensions-aniyomi-$lang", 0, { s, _ -> runBlocking { Lang.use(lang) }; waitForIdle(); onNodeWithText(tr("Add a list of anime extensions made for Aniyomi, then choose the sources you want from it.")).assertExists() }) { s, nav ->
            (s.platform as Fake).hosts = true; ExtensionsScreen(remember { Screen.Extensions(Kind.Aniyomi) }, nav) }
    }; runBlocking { Lang.use("en") } }
    @Test fun stremio() = runComposeUiTest { look("extensions-stremio", 0, { s, _ -> runBlocking { fill(s) } }) { _, nav -> ExtensionsScreen(remember { Screen.Extensions(Kind.Stremio) }, nav) } }
    @Test fun list() = runComposeUiTest { look("extensions-list", 0, { s, _ -> runBlocking { fill(s) } }) { s, nav -> if (s.saved.repos.isNotEmpty()) ListScreen(remember { Screen.InList(s.saved.repos[0].url) }, nav) } }

    /** cutt.ly turns away a home that asked much: the example still works, and no other code is said not to be. */
    @Test fun busyShortLinks() = runBlocking<Unit> {
        var asked = 0
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0))
        val s = Store(object : Platform by fake { override suspend fun follow(url: String): Pair<String, String> { if ("cutt.ly" in url) { asked++; throw java.io.IOException("HTTP 429") }; return url to """{"name":"L","pluginLists":[]}""" } }, scope); s.start().join()
        assertTrue(s.addRepo("Csasian").await()); assertEquals(1, asked); assertEquals("L", s.saved.repos.single().name)
        val j = s.addRepo("other"); delay(500); assertTrue("busy" in s.notice!!, s.notice); j.cancel()
    }
    @Test fun listsAnExtensionAdds() = runBlocking<Unit> {
        val s = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0)), scope); s.start().join()
        s.addRepo("csasian").join()
        // As a "mega repository" does when it is loaded: several at once, one already here, one twice.
        for (u in listOf("csasian", "megarepo", "https://x.y/phisher", "megarepo")) EngineEvents.onRepository!!.invoke(u)
        withTimeout(10_000) { while (s.saved.repos.size < 3 || "added" !in s.notice.orEmpty()) delay(50) }
        delay(500)
        assertEquals(listOf("https://lists/csasian", "https://lists/megarepo", "https://lists/phisher"), s.saved.repos.map { it.url })
        assertTrue("2 lists" in s.notice!!, s.notice)
    }
    @Test fun addAll() = runBlocking<Unit> {
        val s = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0)), scope); s.start().join()
        s.addRepo("csasian").join(); val r = s.saved.repos.single()
        s.toggleInstall(r.plugins[0], r).join()
        // Those added already and the one marked down (Viki) are left out.
        assertEquals(6, s.toAdd(r, r.plugins).size); assertFalse(s.toAdd(r, r.plugins).any { it.name == "Viki" })
        s.installAll(r, r.plugins).join(); assertNull(s.adding)
        assertEquals(7, s.installedOf(r).size); assertTrue(s.toAdd(r, r.plugins).isEmpty()); assertTrue("6" in s.notice!!, s.notice)
        // A language's only: what is shown.
        s.removeAll(r, r.plugins.filter { it.language == "en" }).join(); assertEquals(4, s.installedOf(r).size)
        s.removeAll(r, r.plugins).join(); assertEquals(0, s.installedOf(r).size)
    }
    @Test fun lists() = runBlocking<Unit> {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0)); val s = Store(fake, scope); s.start().join()
        s.addRepo("none").join(); assertTrue(s.saved.repos.isEmpty()); assertTrue("No list by the code" in s.notice!!)
        fill(s)
        assertEquals(listOf("https://lists/csasian", "https://lists/megarepo", "https://lists/phisher"), s.saved.repos.map { it.url })
        s.addRepo("csasian").join(); assertEquals(3, s.saved.repos.size)
        // The same extension from two lists: two of them, each its own.
        val (a, b) = s.saved.repos; assertEquals(2, s.saved.installed.map { it.key }.distinct().size); assertEquals(1, s.installedOf(a).size); assertEquals(1, s.installedOf(b).size)
        assertTrue(s.homeSources.any { it.addon != null }); assertEquals(s.sources.size, s.sources.map { it.id }.distinct().size)
        fake.newest = 2; s.refreshRepos().join(); assertEquals(2, s.updates); s.updateAll(a).join(); assertEquals(1, s.updates)
        s.removeRepo(b, true).join(); assertEquals(1, s.saved.installed.size); s.removeRepo(a, false).join(); assertEquals(1, s.saved.installed.size)
        val film = s.sources.first { it.addon != null }
        val found = s.search(film, "film"); assertNull(found)
    }
    @Test fun playerTabs() { for (x in listOf("Quality", "Sound", "Subtitles", "Skipping")) runComposeUiTest { look("player-tab-$x", 0, { _, _ -> onNodeWithText(x).performClick() }) { _, nav -> PlayerSettings(nav) } } }
    @Test fun choices() = runComposeUiTest { look("player-choice", 0, { _, nav -> onNodeWithText("Left and right move by").performClick(); waitForIdle(); assertEquals(1, nav.sheet!!.chosen) }) { _, nav -> PlayerSettings(nav); nav.sheet?.let { s -> Box(Modifier.fillMaxSize()) { SheetPanel(s, nav, Modifier) } } } }
    private fun many(n: Int, seasons: Int = 1) = Details(t.copy(type = "TvSeries"), "A plot that says what it is about.", null, listOf("Drama"), 45, null, (1..seasons).flatMap { k -> (1..n).map { Episode("第${it}集 ${if (it % 2 == 0) "The one with a name" else "Another name"}", if (seasons > 1) k else null, it, "$k-$it", null, null, null) } }, emptyList())
    @Test fun episodes() = runComposeUiTest { look("episodes", 0, { _, nav -> onNodeWithText("1–30").performScrollTo(); waitForIdle(); onNodeWithText("1–30").performClick(); waitForIdle(); assertEquals(listOf("1–30", "31–60", "61–78"), nav.sheet!!.actions.map { it.first }); nav.sheet!!.actions[1].second(); nav.sheet = null; waitForIdle(); onNodeWithText("31–60").assertExists() }) { _, nav ->
        val sc = remember { Screen.DetailsOf(t).also { it.details = many(78) } }; DetailsScreen(sc, nav) } }
    @Test fun seasons() = runComposeUiTest { look("seasons", 0, { _, nav -> onNodeWithText("Season 1").performScrollTo(); waitForIdle(); onNodeWithText("Season 1").performClick(); waitForIdle(); assertEquals(9, nav.sheet!!.actions.size) }) { _, nav ->
        val sc = remember { Screen.DetailsOf(t).also { it.details = many(12, 9) } }; DetailsScreen(sc, nav); nav.sheet?.let { s -> Box(Modifier.fillMaxSize()) { SheetPanel(s, nav, Modifier) } } } }
    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test fun atTheEpisode() = runComposeUiTest { look("at-episode", 0, { store, nav ->
        runBlocking { store.setWatched(t, many(78).episodes.take(64), true) }; waitForIdle()
        waitUntil(timeoutMillis = 5000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }; onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }
        mainClock.advanceTimeBy(3000); waitForIdle(); onNode(isFocused()).assert(hasText("65", substring = true))
    }) { _, nav -> val sc = remember { Screen.DetailsOf(t).also { it.details = many(78); it.page = 2 } }; if (nav.sheet == null) DetailsScreen(sc, nav) } }
    @Test fun nextRange() = runComposeUiTest { look("next-range", 0, { _, nav ->
        onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText("Continue to 31–60")); waitForIdle()
        onNodeWithText("Continue to 31–60").performClick(); mainClock.advanceTimeBy(3000); waitForIdle(); onNodeWithText("31–60").assertExists()
    }) { _, nav -> val sc = remember { Screen.DetailsOf(t).also { it.details = many(78) } }; DetailsScreen(sc, nav) } }
    /** A torrent pack's episodes in the player, a season at a time: the first season's, then the second's. */
    /** A title's page: on a phone its trailer is a round button beside My list's, wide a button that says so; in a long language and a short one. */
    @Test fun trailerButton() { for (lang in listOf("en", "ta", "zh")) for (wide in listOf(false, true)) runComposeUiTest {
        runBlocking { Lang.use(lang) }; if (!wide) { area = 390.dp to 800.dp; phone = true }
        look("trailer-button-$lang${if (wide) "-wide" else ""}", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle(); onNodeWithText(tr("My list")).assertExists(); if (wide) onNodeWithText(tr("Trailer")).assertExists() else onNodeWithText(tr("Trailer")).assertDoesNotExist() }) { s, nav ->
            // It has one: the button is there once that is known.
            remember { s.trailerLooks[t.key] = CompletableDeferred(TrailerFound("imdb:vi1", null, null)) }
            val sc = remember { Screen.DetailsOf(t).also { it.details = many(12) } }; CompositionLocalProvider(LocalWide provides wide) { DetailsScreen(sc, nav) } }
    }; runBlocking { Lang.use("en") } }
    /** Settings, Title page, on a phone in a long language and a short one. */
    @Test fun titlePageSettings() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 800.dp; phone = true
        look("title-page-settings-$lang", 0, { _, _ -> runBlocking { Lang.use(lang) }; waitForIdle(); onNodeWithText(tr("Trailer in the picture")).assertExists(); onNodeWithText(tr("Wait before it starts")).assertExists() }) { _, n -> CompositionLocalProvider(LocalWide provides false) { SettingPage(Part.TitlePage, n) } }
    }; runBlocking { Lang.use("en") } }
    @Test fun torrentPack() {
        val files = (1..3).flatMap { k -> (1..(if (k == 3) 6 else 13)).map { e -> TorrentFile("0", "The Show/Season $k/The.Show.S0${k}E${"%02d".format(e)}.1080p.WEB.x265.mkv", 1) } } + TorrentFile("0", "The Show/Extras/Behind the scenes.mkv", 1)
        val pack = torrentEpisodes("magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c&dn=The+Show", files)
        val play = Screen.Play(directTitle("magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c&dn=The+Show", null), pack, 2, 0)
        val act = PanelActions({}, {}, {}, {}, {}, {}, {}, { play.index = it }, {}, {}, {})
        for ((name, tap) in listOf("torrent-pack" to null, "torrent-pack-season-2" to "Season 2")) runComposeUiTest { look(name, 0, { _, _ -> if (tap != null) { onNodeWithText(tap).performClick(); waitForIdle() } }) { store, _ ->
            Box(Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF38506B), Color(0xFF8A6B4F), Color(0xFF1B2A38)))))
                PlayerPanel(Panel.Episodes, {}, play, Still(0), false, false, null, 0, false, 0, null, false, act, Modifier.align(androidx.compose.ui.Alignment.CenterEnd).fillMaxHeight().width(420.dp)) }
        } }
    }
    /** Episodes with TMDB's pictures: a drama's numbered episodes on its page, and a pack's in the player (pictures fetched only with LOOKS). */
    private val stills = listOf("lzzYcJD84iycMmHNimJCsNmvHNI", "qsf9RRhR3G3YsiE8tPwvvxuyupU", "o8MoUtaLAGvVjCRSwhQQW9V9qDX", "vXOcRm4emzk2G1fz4mxp9tVNr3i", "ev5PLgm0GYT0oBZ6q0yM8yHYcEN").map { "https://image.tmdb.org/t/p/w300/$it.jpg" }
    private fun ComposeUiTest.pictures() { if (System.getenv("LOOKS") != null) repeat(50) { Thread.sleep(100); mainClock.advanceTimeBy(100); waitForIdle() } }
    @Test fun episodePictures() = runComposeUiTest {
        val d = many(16).let { it.copy(episodes = it.episodes.map { e -> e.copy(name = null) }) }
        val looks = Store.Looks(1, (1..16).associate { (1 to it) to EpisodeLook(if (it % 3 == 0) "A name of its own" else null, stills[it % stills.size].takeIf { _ -> it != 4 }, "What happens in it.") })
        look("episode-pictures", 0, { store, _ -> pictures(); onNodeWithText("A name of its own", substring = true).assertExists() }) { store, nav ->
            val sc = remember { store.putLooks(t, looks); Screen.DetailsOf(t).also { it.details = d } }; DetailsScreen(sc, nav) }
    }
    @Test fun packPictures() {
        val files = (1..2).flatMap { k -> (1..8).map { e -> TorrentFile("0", "The Show/Season $k/The.Show.S0${k}E0$e.1080p.WEB.x265.mkv", 1) } }
        val pack = torrentEpisodes("magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c&dn=The+Show", files)
        val play = Screen.Play(directTitle("magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c&dn=The+Show", null), pack, 1, 0)
        val names = listOf("Pilot", "Red Hair and Silver Tape", "Red Tide", "Ladies in Red", "Redwood", null, "Red Brick and Ivy", "Red Handed")
        val looks = Store.Looks(1, (1..2).flatMap { k -> (1..8).map { (k to it) to EpisodeLook(names[it - 1], stills[it % stills.size], null) } }.toMap())
        val act = PanelActions({}, {}, {}, {}, {}, {}, {}, { play.index = it }, {}, {}, {})
        runComposeUiTest { look("pack-pictures", 0, { _, _ -> pictures(); onNodeWithText("Red Tide").assertExists() }) { store, _ ->
            remember { store.putLooks(play.title, looks) }
            Box(Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF38506B), Color(0xFF8A6B4F), Color(0xFF1B2A38)))))
                PlayerPanel(Panel.Episodes, {}, play, Still(0), false, false, null, 0, false, 0, null, false, act, Modifier.align(androidx.compose.ui.Alignment.CenterEnd).fillMaxHeight().width(440.dp)) }
        } }
    }
    @Test fun aLook() = runBlocking<Unit> {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0)); val s = Store(fake, scope); s.start().join()
        s.opened(t, eps[0]); assertEquals(1, s.keepWatching().size); assertEquals(0, s.progress(t)!!.positionMs)
        s.watched(t, eps[0], 1500, 1_430_000); assertEquals(1500, s.progress(t)!!.positionMs)
        // Looking in again keeps the place; another title comes first; another episode starts at its beginning.
        s.watched(t, eps[0], 600_000, 1_430_000); s.opened(t.copy(url = "other"), eps[0]); s.opened(t, eps[0])
        assertEquals(600_000, s.progress(t)!!.positionMs); assertEquals(listOf("t", "other"), s.keepWatching().map { it.title.url })
        s.opened(t, eps[1]); assertEquals(2, s.progress(t)!!.number); assertEquals(0, s.progress(t)!!.positionMs); assertEquals(2, s.keepWatching().size)
        s.setPrefs { it.copy(history = false) }; s.opened(t.copy(url = "third"), eps[0]); assertEquals(2, s.keepWatching().size)
    }
    /** An anime watched while in Movies: the note says where it waits, once; going there turns Home to Anime. A film says nothing. */
    @Test fun elsewhere() = runBlocking<Unit> {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0)); val s = Store(fake, scope); s.start().join()
        val a = t.copy(url = "away", source = "Nowhere/x"); val f = t.copy(url = "film", source = "Nowhere/x", type = "Movie")
        assertEquals(Media.Films, s.prefs.mediaNow)
        s.opened(f, eps[0]); s.leftPlayer(f); assertNull(s.elsewhere)
        s.opened(a, eps[0]); s.leftPlayer(a); assertEquals(Media.Anime, s.elsewhere?.second); assertEquals("away", s.elsewhere?.first?.title?.url)
        // Once a title.
        s.elsewhere = null; s.leftPlayer(a); assertNull(s.elsewhere)
        // Not to a category put away.
        s.hideMedia(Media.Anime, true); s.opened(a.copy(url = "away2"), eps[0]); s.leftPlayer(a.copy(url = "away2")); assertNull(s.elsewhere); s.hideMedia(Media.Anime, false)
        val nav = Nav(); nav.push(Screen.DetailsOf(a)); s.elsewhere = s.keepWatching()[0] to Media.Anime
        nav.goTo(s, Media.Anime, a); assertEquals(Media.Anime, s.prefs.mediaNow); assertTrue(nav.stack.isEmpty()); assertEquals(Tab.Home, nav.tab); assertNull(s.elsewhere)
    }
    /** The note and Keep watching's card for another category, on a phone, in a long language and a short one. */
    @Test fun elsewhereLooks() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        runBlocking { Lang.use(lang) }; area = 390.dp to 420.dp; phone = true
        val p = Progress(t.copy(name = "Frieren"), "1", "a", 400_000, 1_430_000, 0, 1, 4, null)
        look("elsewhere-$lang", 0, { s, _ -> runBlocking { Lang.use(lang) }; s.elsewhere = p to Media.Anime; waitForIdle()
            onNodeWithText(tr("{1} continues in {2}", "Frieren", Media.Anime.label)).assertExists(); onNodeWithText(tr("Go there")).assertExists()
            onNodeWithText(tr("{1} more in {2}", 2, Media.Anime.label)).assertExists() }) { s, n ->
            Box(Modifier.fillMaxSize()) {
                Row(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) { WatchCard(p, 190.dp, 0, Modifier, {}, {}) {}; AwayCard(Media.Anime, listOf(p, p), 142.dp, 107.dp, Modifier) {} }
                Elsewhere(s, n, Modifier.align(androidx.compose.ui.Alignment.BottomCenter))
            }
        }
    }; runBlocking { Lang.use("en") } }
    private fun playing(loads: Boolean): Int { var n = -1; runComposeUiTest {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(40_000, loads)), scope); val nav = Nav()
        runBlocking { store.start().join(); store.toggleInstall(PluginInfo("P", "P", "u"), Repo("r", "R")).join() }
        var on by mutableStateOf(true)
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides true) { Box(Modifier.size(960.dp, 540.dp)) { if (on) PlayerScreen(remember { Screen.Play(t, eps, 1, 0) }, nav) } } }
        mainClock.autoAdvance = false; mainClock.advanceTimeBy(3000); on = false; mainClock.advanceTimeBy(500); n = store.keepWatching().size
    }; return n }
    @Test fun onlyWhatLoaded() { assertEquals(1, playing(true)); assertEquals(0, playing(false)) }
    @Test fun early() = runBlocking<Unit> {
        var asked = 0
        val real = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0))
        val s = Store(object : Platform by real { override suspend fun engine(request: String): String { if ("loadLinks" in request) asked++; return real.engine(request) } }, scope); s.start().join()
        s.toggleInstall(PluginInfo("P", "P", "u"), Repo("r", "R")).join()
        s.prepare(t, "1"); s.prepare(t, "1"); assertEquals(2, s.streams(t, "1").links.size); assertEquals(1, asked)
        // Once: tried again is asked again.
        s.streams(t, "1"); assertEquals(2, asked); s.prepare(t, "2"); withTimeout(5000) { while (asked < 3) delay(5) }; s.streams(t, "3"); assertEquals(4, asked)
        s.setPrefs { it.copy(early = false) }; s.prepare(t, "4"); assertEquals(4, asked)
    }
    @Test fun colours() { for (r in Room.entries) runComposeUiTest { look("room-${r.name}", 0, { s, _ -> s.setPrefs { it.copy(room = r, accent = Accent.entries[r.ordinal % Accent.entries.size]) } }) { s, nav -> remember(s.prefs) { Ink.use(s.prefs) }; Box(Modifier.fillMaxSize().background(Ink.base)) { SettingsScreen(nav) } } }; Ink.use(Prefs()) }
    @Test fun profiles() = runBlocking<Unit> {
        val files = HashMap<String, String>(); val real = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0))
        fun kept() = object : Platform by real { override suspend fun read(name: String) = files[name]; override suspend fun write(name: String, text: String) { files[name] = text } }
        suspend fun settle(f: () -> Boolean) = withTimeout(5000) { while (!f()) delay(10) }
        val s = Store(kept(), scope); s.start().join()
        assertTrue(s.entered); assertEquals(listOf(MAIN), s.profiles.map { it.id }); assertEquals("Me", s.profile.label); assertEquals(ROBOT, s.profile.avatar)
        s.opened(t, eps[0]); s.toggleSaved(t); s.searched("luffy"); s.setPrefs { it.copy(room = Room.Plum, size = 130) }
        s.saveProfile(null, "Ann", 5, Room.Pink, Accent.Pink, "1234", true)
        val ann = s.profiles[1]; assertTrue(ann.opens("1234")); assertFalse(ann.opens("4321")); assertEquals(Room.Plum, s.prefs.room)
        // The same as SkyStream Dev writes, so a PIN set there opens it here.
        assertEquals(64, ann.pin!!.length); assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha256("abc"))
        s.enter(ann.id); settle { s.profile.id == ann.id }
        // Nothing of the first one's, but the colours of its own; the rest of the settings are the device's.
        assertTrue(s.saved.history.isEmpty() && s.saved.library.isEmpty() && s.saved.searches.isEmpty()); assertEquals(Room.Pink to Accent.Pink, s.prefs.room to s.prefs.accent); assertEquals(130, s.prefs.size)
        s.opened(t.copy(url = "hers"), eps[1]); s.setPrefs { it.copy(room = Room.Navy) }
        s.enter(MAIN); settle { s.profile.id == MAIN }
        assertEquals(listOf("t"), s.saved.history.map { it.title.url }); assertEquals(listOf("luffy"), s.saved.searches); assertEquals(Room.Plum, s.prefs.room); assertEquals(Room.Navy, s.lookOf(s.profiles[1]).first)
        delay(200)
        // Started again: asked who is watching, and her own things are where she left them.
        val b = Store(kept(), scope); b.start().join(); assertFalse(b.entered); b.enter(ann.id); settle { b.entered }
        assertEquals(listOf("hers"), b.saved.history.map { it.title.url }); assertEquals(Room.Navy, b.prefs.room)
        b.askAtStart(false); delay(200)
        // Not asked, but for the PIN of the one in use.
        val c = Store(kept(), scope); c.start().join(); assertTrue(c.asked); assertFalse(c.entered); c.enter(ann.id); assertTrue(c.entered)
        c.saveProfile(c.profile, "Ann", 5, Room.Navy, Accent.Pink, null, false); assertFalse(c.profile.locked)
        c.removeProfile(ann.id); settle { c.profiles.size == 1 }; assertEquals(MAIN, c.profile.id); assertEquals(listOf("t"), c.saved.history.map { it.title.url }); assertEquals(Room.Plum, c.prefs.room); delay(100); assertEquals("", files[shelfFile(ann.id)])
        c.removeProfile(MAIN); assertEquals(1, c.profiles.size)
        assertEquals(64, pictureOrder.toSet().size); for (n in 0 until PICTURES) assertTrue(com.cinexdr.res.Res.readBytes(pictureFile(n)).size > 1000)
    }
    @Test fun ownExtensions() = runBlocking<Unit> {
        val files = HashMap<String, String>(); val gone = ArrayList<String>(); val real = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0))
        fun kept() = object : Platform by real {
            override suspend fun read(name: String) = files[name]; override suspend fun write(name: String, text: String) { files[name] = text }
            override suspend fun download(url: String, name: String) = name; override suspend fun delete(path: String) { gone += path }
        }
        suspend fun settle(f: () -> Boolean) = withTimeout(5000) { while (!f()) delay(10) }
        // A turn still finishing takes no other: asked again until it does.
        suspend fun to(id: String) = settle { s0.enter(id); s0.profile.id == id }
        fun has() = s0.saved.installed.map { it.info.internalName }
        s0 = Store(kept(), scope); val s = s0; s.start().join()
        val r = Repo("r", "R"); s.toggleInstall(PluginInfo("P", "P", "u"), r).join()
        s.saveProfile(null, "Kids", 14, Room.Light, Accent.Orange, null, false, kits = Kits.Fresh)
        settle { s.profiles.size == 2 }; val kids = s.profiles[1]; assertTrue(kids.ownExtensions)
        s.saveProfile(null, "Ann", 5, Room.Pink, Accent.Pink, "abcd1", true, password = true, kits = Kits.Copy)
        settle { s.profiles.size == 3 }; val ann = s.profiles[2]
        assertTrue(ann.password && ann.opens("abcd1") && !ann.opens("1234")); assertTrue(form(ann).toString().contains("\"password\":true"))
        s.saveProfile(null, "Dad", 9, Room.Ink, Accent.Blue, null, false); val dad = s.profiles[3]; assertFalse(dad.ownExtensions)
        // The fresh one starts with none, and what it adds is its own.
        to(kids.id); assertEquals(emptyList(), has())
        s.toggleInstall(PluginInfo("Q", "Q", "u"), r).join(); assertEquals(listOf("Q"), has())
        // One who shares has the first one's.
        to(dad.id); assertEquals(listOf("P"), has())
        to(ann.id); assertEquals(listOf("P"), has())
        // Her copy goes, but its file stays: the others still have it.
        s.forgetExtension(s.saved.installed[0]).join(); assertEquals(emptyList(), has()); assertEquals(emptyList(), gone)
        to(MAIN); assertEquals(listOf("P"), has())
        // Kids gone: so is what only it had.
        s.removeProfile(kids.id); settle { s.profiles.size == 3 }; settle { gone.isNotEmpty() }; assertTrue(gone.single().startsWith("Q")); assertEquals("", files[kitFile(kids)])
        // Ann takes the shared ones again, from where she is.
        to(ann.id); assertEquals(emptyList(), has())
        s.saveProfile(s.profile, "Ann", 5, Room.Pink, Accent.Pink, null, true, kits = Kits.Shared); settle { !s.profile.ownExtensions && has() == listOf("P") }
        assertTrue(s.profile.password && s.profile.opens("abcd1"))
        // A new start finds each where it was.
        delay(200); val b = Store(kept(), scope); b.start().join(); assertEquals(listOf("P"), b.saved.installed.map { it.info.internalName })
    }
    private lateinit var s0: Store
    private fun family(s: Store) { s.saveProfile(s.profile, "Sam", 20, Room.Ink, Accent.Lime, null, false); s.saveProfile(null, "Ann", 30, Room.Pink, Accent.Pink, "1234", true); s.saveProfile(null, "Kids", 45, Room.Navy, Accent.Orange, null, false) }
    /** A profile that has watched: My list of three kinds, one in Keep watching, an episode seen to the end, and time. */
    private fun watchedSome(s: Store) {
        for (x in listOf(t, Title("Queen of Tears", "q", "P/S", type = "AsianDrama"), Title("Dune: Part Two", "d", "P/S", type = "Movie"), Title("Frieren", "f", "P/S", type = "Anime"))) s.toggleSaved(x)
        s.watched(t, Episode("The Man Who Will Be King", 1, 3, "e3", null, null, null), 600_000, 1_440_000)
        s.setWatched(t, listOf(Episode("Romance Dawn", 1, 1, "e1", null, null, null)), true)
        s.addWatched(142 * 3_600_000L + 120_000)
        // A collection, a novel being read, and music played lately and a playlist.
        s.newCollection("Weekend", Title("Frieren", "f", "P/S", type = "Anime"))
        s.watched(Title("Lord of the Mysteries", "n", "P/S", type = NovelParts.KIND), Episode("Chapter 12", null, 12, "c12", null, null, null), 5, 10, .4f)
        s.changeMusic { it.copy(recent = listOf(Song("1", "Ocean Eyes", "a", "Billie"), Song("2", "Lovers Rock", "a", "TV Girl")), lists = listOf(OwnPlaylist("p", "Late night", listOf(Song("1", "Ocean Eyes", "a"))))) }
    }
    /** The profile's own page on a phone and in a wide window, in a long language and a short one; what the picture at the top offers, both ways. */
    @Test fun profilePage() {
        fun ComposeUiTest.wait() { repeat(12) { Thread.sleep(60); waitForIdle() } }
        for (code in listOf("en", "ta", "zh")) for (wide in listOf(false, true)) runComposeUiTest {
            if (!wide) { area = 390.dp to 2600.dp; phone = true } else area = 1100.dp to 2000.dp
            look("profile-page-$code-${if (wide) "wide" else "phone"}", 0, { s, _ ->
                runBlocking { Lang.use(code) }; family(s); watchedSome(s); wait()
                assertEquals(142 * 3_600_000L + 120_000, s.watchedMs(s.profile.id))
                onNodeWithText(tr("{1} h {2} min", 142, 2)).assertExists(); onNodeWithText(tr("Time watched")).assertExists(); onNodeWithText(tr("Titles watched")).assertExists()
            }) { _, nav -> CompositionLocalProvider(LocalWide provides wide) { ProfilePage(nav) } }
        }
        // Further down: the collections, what is read, the music.
        for (wide in listOf(false, true)) runComposeUiTest {
            if (!wide) { area = 390.dp to 800.dp; phone = true } else area = 1100.dp to 700.dp
            look("profile-page-en-${if (wide) "wide" else "phone"}-down", 0, { s, _ ->
                family(s); watchedSome(s); wait(); onRoot().performMouseInput { moveTo(center); scroll(if (wide) 60f else 80f) }; wait()
                assertEquals(2, onAllNodesWithText("Weekend").fetchSemanticsNodes().size, "its row, and its line in Lists"); onNodeWithText("Reading").assertExists(); onNodeWithText("Played lately").assertExists()
            }) { _, nav -> CompositionLocalProvider(LocalWide provides wide) { ProfilePage(nav) } }
        }
        runBlocking { Lang.use("en") }
        for (wide in listOf(false, true)) runComposeUiTest {
            if (!wide) { area = 390.dp to 800.dp; phone = true } else area = 1100.dp to 640.dp
            look("profile-menu-${if (wide) "wide" else "phone"}", 0, { s, _ -> family(s); s.enter(s.profile.id); wait(); shownNav!!.openProfile(s); wait()
                onNodeWithText("View my profile").assertExists(); onNodeWithText("Switch profile").assertExists(); onNodeWithText("Kids").assertExists()
            }) { s, _ -> App(s) }
        }
    }
    @Test fun profilePages() {
        fun ComposeUiTest.wait() { repeat(12) { Thread.sleep(60); waitForIdle() } }
        runComposeUiTest { look("profiles", 0, { s, _ -> family(s); wait() }) { _, nav -> ProfilesScreen(nav) } }
        runComposeUiTest { look("profiles-pin", 0, { s, _ -> family(s); wait(); onNodeWithText("Ann").assertExists(); onAllNodes(hasClickAction())[1].performClick(); wait(); onNodeWithText("1").performClick(); onNodeWithText("2").performClick(); wait() }) { s, nav -> if (s.profiles.size > 1) ProfilesScreen(nav) } }
        // A wrong PIN: said in the card every error has, in the room kept for it (the keys don't move).
        runComposeUiTest { look("profiles-pin-wrong", 0, { s, _ -> family(s); wait(); onAllNodes(hasClickAction())[1].performClick(); wait()
            val before = onNodeWithText("1").fetchSemanticsNode().boundsInRoot
            for (k in listOf("9", "9", "9", "9")) onNodeWithText(k).performClick(); wait()
            onNodeWithText(tr("Wrong PIN. Try again.")).assertIsDisplayed(); assertEquals(before, onNodeWithText("1").fetchSemanticsNode().boundsInRoot)
        }) { s, nav -> if (s.profiles.size > 1) ProfilesScreen(nav) } }
        // Typed on a keyboard (a computer's, a remote's numbers): each digit counts, as pressed.
        runComposeUiTest { look("profiles-pin-keys", 0, { s, _ -> family(s); wait(); onAllNodes(hasClickAction())[1].performClick(); wait()
            assertTrue(onAllNodes(isFocused()).fetchSemanticsNodes().all { n -> n.boundsInRoot.top > 230 }, "the focus is still on the profile pressed, not in the pad")
            onRoot().performKeyInput { repeat(4) { pressKey(androidx.compose.ui.input.key.Key.Nine) } }; wait()
            onNodeWithText(tr("Wrong PIN. Try again.")).assertIsDisplayed()
        }) { s, nav -> if (s.profiles.size > 1) ProfilesScreen(nav) } }
        // From the profile menu: a locked profile's PIN, typed on a keyboard (the menu kept the focus from the pad).
        runComposeUiTest { look("profile-menu-pin", 0, { s, _ -> family(s); s.enter(s.profiles[0].id); wait(); NavHolder.nav!!.profileMenu = Unit; wait()
            onNodeWithText("Ann").performClick(); wait()
            onRoot().performKeyInput { repeat(4) { pressKey(androidx.compose.ui.input.key.Key.Nine) } }; wait()
            onNodeWithText(tr("Wrong PIN. Try again.")).assertIsDisplayed()
        }) { s, _ -> App(s) } }
        runComposeUiTest { look("profile-edit", 0, { s, _ -> family(s); wait() }) { s, nav -> if (s.profiles.size > 1) EditProfile(s.profiles[1].id, nav) } }
        runComposeUiTest { Ink.use(Prefs(room = Room.Pink, accent = Accent.Pink)); look("profiles-pink", 0, { s, _ -> family(s); wait() }) { _, nav -> ProfilesScreen(nav) }; Ink.use(Prefs()) }
        runComposeUiTest { look("profiles-whole", 0, { s, _ -> family(s); wait() }) { s, _ -> App(s) } }
    }
    private fun ComposeUiTest.party(name: String, host: Boolean, media: Boolean, at: Long = 60_000, more: ComposeUiTest.(Store, Nav) -> Unit = { _, _ -> }, content: @Composable (Store, Nav) -> Unit) = look(name, at, { s, nav ->
        s.party.enter("ABCD2345", "Sam", 20)
        val fake = s.platform as Fake; val now = System.currentTimeMillis()
        val m = if (media) ""","media":${s.partyMedia(t.copy(source = s.sources[0].id), Episode("Pilot", 1, 2, "2", null, null, null), false)!!.json()}""" else ""
        fake.hear("""{"t":"room","you":"a","host":"${if (host) "a" else "b"}","everyone":false,"hostIdle":false,"m":1,"playing":true,"pos":60,"at":$now,"waiting":${if (media) "[\"c\"]" else "[]"},"members":[{"id":"a","name":"Sam","avatar":20,"ready":true,"watching":true},{"id":"b","name":"Ann","avatar":30,"ready":true,"watching":true},{"id":"c","name":"Lee","avatar":45,"ready":false,"watching":true,"slow":true}]$m}""")
        fake.hear("""{"t":"chats","list":[{"n":1,"from":"b","name":"Ann","avatar":30,"x":"Ready when you are","at":$now},{"n":2,"from":"a","name":"Sam","avatar":20,"x":"Popcorn first, one minute","at":$now}]}""")
        repeat(4) { Thread.sleep(60); waitForIdle() }
        more(s, nav)
    }, content)
    /** What isn't in the languages yet stands out: only names may be without their marks. */
    @Test fun unsaid() {
        Lang.words = spoken.associateWith { "«$it»" }
        try {
            val all = TreeSetOf()
            fun ComposeUiTest.gather() { onAllNodes(hasText("", substring = true), true).fetchSemanticsNodes().forEach { n -> for (x in n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }.orEmpty()) if (!x.text.contains("«") && x.text.any { c -> c.isLetter() }) all.add(x.text) } }
            val parts = Part.entries; val kinds = Kind.entries
            for (c in 0 until 12 + parts.size + kinds.size + 4) runComposeUiTest { look("unsaid", 0, { _, _ -> gather() }) { s, n ->
                when {
                    c == 0 -> SettingsScreen(n); c == 1 -> PlayerSettings(n); c == 2 -> SyncPage(n); c == 3 -> TrackersPage(n); c == 4 -> App(s); c == 5 -> ProfilesScreen(n); c == 6 -> EditProfile(null, n)
                    c == 7 -> ExploreScreen(n); c == 8 -> LibraryScreen(n); c == 9 -> SearchScreen(n); c == 10 -> SourcePicker(n); c == 11 -> ExploreFindScreen(remember { Screen.ExploreFind(Exploring.Films) }, n)
                    c < 12 + parts.size -> SettingPage(parts[c - 12], n)
                    c < 12 + parts.size + kinds.size -> ExtensionsScreen(remember { Screen.Extensions(kinds[c - 12 - parts.size]) }, n)
                    c == 12 + parts.size + kinds.size -> ExtensionsScreen(remember { Screen.Extensions() }, n)
                    c == 13 + parts.size + kinds.size -> ExtensionsScreen(remember { Screen.Extensions().also { it.tab = Pane.Updates } }, n)
                    c == 14 + parts.size + kinds.size -> { LaunchedEffect(Unit) { family(s); watchedSome(s) }; ProfilePage(n) }
                    else -> { LaunchedEffect(Unit) { s.discovery.open() }; s.discovery.offers.firstOrNull()?.let { OfferScreen(remember { Screen.Offered(it.key) }, n) } }
                }
            } }
            val names = "1x AniList Apache-2.0 C L LNReader smbj Cinemeta CloudStream Emby FFmpeg Jellyfin Plex WebDAV Subsonic Audius LRCLIB MusicBrainz GPL-3.0 LGPL-2.1 MPL-2.0 TorrServer anacrolix/torrent mpv LGPL OpenJDK libffi MIT AGPL-3.0 Media3 MyAnimeList NewPipeExtractor NextLib Nuvio OpenSubtitles P S Simkl SkyStream Stremio SubDL SubSource TMDB Trakt".split(" ") + listOf("A", "D", "K", "N", "O", /* a media server's initial */ "J", "E", "KokoTV", "DramaCool", "AniWave", "NetMirror", "OneTouch", "Bilibili", "AsiaFlix", "EN", "ZH", "HI", "TH", "Repos-db.json list", "Repo.json list", "1", "Bouncy Castle", "cheerio, htmlparser2, dayjs, noble-ciphers", "edge-tts (its Read aloud stamp, ported)", "LGPL-3.0", "Anime titles and pictures", "Compose and Compose Multiplatform", "GPL-2.0 WITH Classpath-exception-2.0", "openjdk-mobile ios-tools", "SkyStream's CloudStream engine, by Akash", "This product uses the TMDB API but is not endorsed or certified by TMDB", /* where downloads are kept, as the system writes it */ "/tmp/none/downloads")
            // The profile page's: the person's name and their titles'.
            val theirs = listOf("Sam", "One Piece", "Queen of Tears", "Dune: Part Two", "Frieren", "Weekend", "Lord of the Mysteries", "Ocean Eyes", "Lovers Rock", "Billie", "TV Girl", "Late night")
            assertEquals(emptySet(), all - names.toSet() - theirs.toSet(), "Not in the languages: put these in tr()")
        } finally { Lang.words = emptyMap() }
    }
    private fun TreeSetOf() = java.util.TreeSet<String>()
    @Test fun parties() {
        val drawer: (PartyView) -> @Composable (Store, Nav) -> Unit = { v -> { _, nav -> Box(Modifier.size(960.dp, 540.dp).background(Color(0xFF38506B))) { PartyDrawer(nav, v) } } }
        runComposeUiTest { look("party-start", 0, content = drawer(PartyView.Room)) }
        // Start pressed while the server takes its time: the button says so and shows dots, rather than a line under it.
        for (lang in listOf("en", "ta")) runComposeUiTest { look("party-starting-$lang", 0, { s, _ -> runBlocking { Lang.use(lang) }; (s.platform as Fake).roomsWait = 60_000; waitForIdle()
            onNodeWithText(tr("Start a watch party")).performClick(); repeat(4) { Thread.sleep(60); waitForIdle() } }, content = drawer(PartyView.Room))
            onNodeWithText(tr("Starting the party…")).assertIsDisplayed(); onNodeWithText(tr("One moment")).assertDoesNotExist() }
        runBlocking { Lang.use("en") }
        runComposeUiTest { party("party-host", true, false, content = drawer(PartyView.Room)) }
        runComposeUiTest { party("party-guest", false, true, content = drawer(PartyView.Room)) }
        // Announce on Discord, and what it says, in a long language and a short one.
        for (lang in listOf("ta", "zh")) runComposeUiTest { party("party-guest-$lang", false, true, more = { _, _ -> runBlocking { Lang.use(lang) }; repeat(3) { Thread.sleep(60); waitForIdle() } }, content = drawer(PartyView.Room)); onNodeWithText(tr("Announce on Discord")).assertExists(); onNodeWithText(tr("Copy invite")).assertExists(); assertNotEquals("Announce on Discord", tr("Announce on Discord")) }
        runBlocking { Lang.use("en") }
        // Someone joined, then someone left: a card sliding down from the top, one at a time; in a long language too.
        for (lang in listOf("en", "ta")) runComposeUiTest { party("party-toast-$lang", false, true, more = { s, _ ->
            runBlocking { Lang.use(lang) }; s.party.comings.tryEmit(PartyComing("Danii", 30, true)); s.party.comings.tryEmit(PartyComing("Lee", 40, false)); repeat(6) { Thread.sleep(80); waitForIdle() }
        }) { _, _ -> Box(Modifier.size(960.dp, 540.dp).background(Color(0xFF38506B))) { PartyToasts() } }; onNodeWithText(tr("{1} joined the party", "Danii")).assertIsDisplayed()
            // Then the next, and then neither: each flashes and goes.
            waitUntil(timeoutMillis = 4000) { onAllNodesWithText(tr("{1} left the party", "Lee")).fetchSemanticsNodes().isNotEmpty() }; onNodeWithText(tr("{1} joined the party", "Danii")).assertDoesNotExist()
            waitUntil(timeoutMillis = 4000) { onAllNodesWithText(tr("{1} left the party", "Lee")).fetchSemanticsNodes().isEmpty() } }
        runBlocking { Lang.use("en") }
        // What came of Announce on Discord: a card of its own (here the server isn't the Assistant, so it couldn't be).
        runComposeUiTest { party("party-said", true, true, more = { _, _ -> onNodeWithText(tr("Announce on Discord")).performClick(); repeat(5) { Thread.sleep(80); waitForIdle() } }, content = drawer(PartyView.Room)); onNodeWithText(tr("Discord can't be reached. Try again")).assertExists() }
        // The host's extension isn't here, and the room says where it comes from: one press installs it and plays along.
        for (lang in listOf("en", "ta")) runComposeUiTest { party("party-install-$lang", false, true, more = { s, _ ->
            runBlocking { Lang.use(lang) }
            val m = s.party.room!!.media!!.copy(source = "AniKoto CS", repo = "https://raw.githubusercontent.com/Me/cs-ext/builds/repo.json", plugin = "AniKotoProvider")
            (s.platform as Fake).hear("""{"t":"room","you":"a","host":"b","everyone":false,"hostIdle":false,"m":2,"playing":true,"pos":60,"at":${System.currentTimeMillis()},"waiting":[],"media":${m.json()},"members":[{"id":"a","name":"Sam","avatar":20,"ready":true,"watching":true},{"id":"b","name":"Ann","avatar":30,"ready":true,"watching":true}]}""")
            repeat(3) { Thread.sleep(60); waitForIdle() }; s.party.notFound(s.party.room!!.media!!); repeat(3) { Thread.sleep(60); waitForIdle() }
        }, content = drawer(PartyView.Room)); onNodeWithText(tr("Install {1} and watch", "AniKoto CS")).assertExists(); onNodeWithText(tr("Watch")).assertDoesNotExist() }
        runBlocking { Lang.use("en") }
        runComposeUiTest { party("party-chat", true, true, content = drawer(PartyView.Chat)) }
        // A long chat: past the 50 kept, each new one is still brought into sight, to its end.
        runComposeUiTest { party("party-chat-long", true, true, more = { s, _ -> val f = s.platform as Fake
            for (i in 3..62) { f.hear("""{"t":"chat","n":$i,"from":"b","name":"Ann","avatar":30,"x":"Message $i","at":1}"""); if (i % 10 == 0) repeat(2) { Thread.sleep(40); waitForIdle() } }
            repeat(4) { Thread.sleep(60); waitForIdle() }
            f.hear("""{"t":"chat","n":63,"from":"b","name":"Ann","avatar":30,"x":"The newest one, a long message that goes over more than one line so that its end must be in sight too","at":1}"""); repeat(4) { Thread.sleep(60); waitForIdle() }
        }, content = drawer(PartyView.Chat)); onNodeWithText("The newest one", substring = true).assertIsDisplayed(); onNodeWithText("Message 62").assertIsDisplayed() }
        runComposeUiTest { party("party-over", false, true, more = { s, _ -> mainClock.autoAdvance = false; val f = s.platform as Fake; f.hear("""{"t":"chat","n":3,"from":"b","name":"Ann","avatar":30,"x":"That twist!","at":1}"""); f.hear("""{"t":"chat","n":4,"from":"a","name":"Sam","avatar":20,"x":"Knew it","at":1}"""); f.hear("""{"t":"react","from":"c","e":"${reactions[0]}"}"""); mainClock.advanceTimeBy(1600) }) { s, _ -> Box(Modifier.size(960.dp, 540.dp).background(Color(0xFF38506B))) { PartyOverlay() } } }
        runComposeUiTest { party("party-over-panel", false, true, more = { s, _ -> mainClock.autoAdvance = false; val f = s.platform as Fake; f.hear("""{"t":"chat","n":3,"from":"b","name":"Ann","avatar":30,"x":"That twist!","at":1}"""); f.hear("""{"t":"chat","n":4,"from":"a","name":"Sam","avatar":20,"x":"Knew it","at":1}"""); f.hear("""{"t":"react","from":"c","e":"${reactions[0]}"}"""); mainClock.advanceTimeBy(3500) }) { _, nav -> Box(Modifier.size(960.dp, 540.dp).background(Color(0xFF38506B))) { PartyOverlay(panel = true); PartyDrawer(nav, PartyView.Chat) } }
        // The panel open beside the video: what crosses the video stops at its edge, not under it (it showed through). The chat's own "That twist!" is in the panel, 64 in.
        run { val edge = with(density) { (960.dp - 392.dp).toPx() }; onAllNodesWithText("That twist!").fetchSemanticsNodes().forEach { n -> val b = n.boundsInRoot; if (b.left < edge + 50) assertTrue(b.right <= edge + 1, "crosses under the panel: $b") } } }
        runComposeUiTest { party("party-lobby", false, false) { s, _ -> App(s) } }
        // Kick, asked over the party's panel (it was under it, seen only once the panel closed): seen there, and pressed there, it is done.
        runComposeUiTest { party("party-kick", true, false, more = { _, _ -> NavHolder.nav!!.party = PartyView.Room; repeat(3) { Thread.sleep(60); waitForIdle() }
            onAllNodesWithText(tr("Kick"))[0].performClick(); repeat(3) { Thread.sleep(60); waitForIdle() }
        }) { s, _ -> App(s) }; onNodeWithText(tr("Kick {1} out of the party?", "Ann")).assertIsDisplayed() }
        runComposeUiTest { party("party-kicked", true, false, more = { s, _ -> NavHolder.nav!!.party = PartyView.Room; repeat(3) { Thread.sleep(60); waitForIdle() }
            onAllNodesWithText(tr("Kick"))[0].performClick(); repeat(3) { Thread.sleep(60); waitForIdle() }
            onAllNodesWithText(tr("Kick")).onLast().performClick(); repeat(3) { Thread.sleep(60); waitForIdle() }
            assertTrue((s.platform as Fake).told.any { "\"kick\"" in it }, "the kick wasn't sent")
        }) { s, _ -> App(s) } }
    }
    @Test fun updates() = runBlocking<Unit> {
        val fake = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0)); val s = Store(fake, scope); s.start().join(); fill(s)
        val v = s.saved.installed[0].info.version; fake.newest = v + 1
        // At every start, not again meanwhile; and in a list as it is opened.
        s.keepUpdated(); assertEquals(v + 1, s.saved.installed[0].info.version); assertTrue("pdated" in s.notice!!)
        fake.newest = v + 2; s.keepUpdated(); assertEquals(v + 1, s.saved.installed[0].info.version)
        s.look(s.saved.repos[0]); assertEquals(v + 2, s.saved.installed[0].info.version); assertEquals(v + 1, s.saved.installed[1].info.version)
        s.setPrefs { it.copy(autoUpdate = false) }; s.look(s.saved.repos[1]); assertEquals(v + 1, s.saved.installed[1].info.version); assertEquals(1, s.updates)
    }
    @Test fun reset() = runBlocking<Unit> {
        val s = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0)), scope); s.start().join(); fill(s)
        s.opened(t, eps[0]); s.toggleSaved(t); s.setPrefs { it.copy(room = Room.Plum) }
        s.reset(true).join(); assertTrue(s.saved.history.isEmpty() && s.saved.library.isEmpty()); assertEquals(Prefs(), s.prefs); assertEquals(3, s.saved.repos.size); assertEquals(2, s.saved.installed.size); assertEquals(1, s.saved.addons.size)
        s.reset(false).join(); assertEquals(Saved(), s.saved.copy(currentSource = null))
    }
    @Test fun tags() = runComposeUiTest { look("tags", 0) { _, _ -> Row(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) { PosterCard(t.copy(quality = "HD", dub = listOf("Dubbed", "Subbed")), 112.dp) {}; PosterCard(t.copy(quality = "FourK"), 112.dp) {}; PosterCard(t.copy(quality = "CamRip"), 112.dp) {}; PosterCard(t.copy(quality = "BlueRay", dub = listOf("Subbed")), 112.dp) {}; PosterCard(t, 112.dp) {} } } }
    /** Streams to pick from, grouped by height, the bigger first: each name whole, however long, its size beside the others' and what it is picked out. */
    @Test fun streamSheet() {
        val names = listOf(
            "🐧 PenguPlay ❄️ 4K • 2Peckle 🍿 The Odyssey (2026) 🎞️ 4K • HLS • BluRay • HEVC • HDR • ~8.2 GB • 🇬🇧 English",
            "🐧 PenguPlay ❄️ 4K • 4KHDHub · R2 🍿 The Odyssey (2026) 🎞️ 4K • MKV • REMUX • HDR10+ • DV • 💾 68.4 GiB",
            "Torrentio 1080p The.Odyssey.2026.1080p.WEB-DL.x264 👤 120 💾 2,1 GB",
            "Server 2",
        )
        assertEquals(StreamFace("PenguPlay", "8.2 GB", listOf("4K", "HDR", "HEVC", "HLS", "BluRay"), listOf("2Peckle", "The Odyssey (2026)", "English"), 2160), streamFace(names[0]))
        assertEquals(StreamFace("PenguPlay", "68.4 GB", listOf("4K", "DV", "HDR10+", "MKV", "REMUX"), listOf("4KHDHub", "R2", "The Odyssey (2026)"), 2160), streamFace(names[1]))
        assertEquals(StreamFace("Torrentio", "2.1 GB", listOf("1080p", "H.264"), listOf("The.Odyssey.2026.1080p.WEB-DL.x264", "👤 120"), 1080), streamFace(names[2]))
        assertEquals(StreamFace("Server 2", null, emptyList(), emptyList()), streamFace(names[3]))
        // CineStream's names, in mathematical bold: read as the letters they are, not as marks.
        assertEquals("Torrentio", streamFace("𝗧𝗼𝗿𝗿𝗲𝗻𝘁𝗶𝗼 🧲 | 👤 266 ⬆️ | IMAX 🏟️ | HEVC ⚡ | 𝟭𝟬𝟴𝟬p").head)
        assertEquals("MoviesDrive [Hub-Cloud[FSL Server]]", streamFace("𝗠𝗼𝘃𝗶𝗲𝘀𝗗𝗿𝗶𝘃𝗲 [Hub-Cloud[FSL Server]]\nWEB-DL ☁️ | HEVC ⚡ | Dolby Atmos 🌌").head)
        assertEquals(1080, streamFace("𝗧𝗼𝗿𝗿𝗲𝗻𝘁𝗶𝗼 | 𝟭𝟬𝟴𝟬p").height)
        for (room in listOf(Room.Ink, Room.Light)) runComposeUiTest {
            area = 390.dp to 800.dp; phone = true; Ink.use(Prefs(room = room))
            look("stream-sheet${if (room.light) "-light" else ""}", 0) { _, nav -> val sheet = remember { Sheet("Which stream?", null, names.map { it to {} }, streams = true, held = { null }) }; nav.sheet = sheet; Box(Modifier.fillMaxSize()) { SheetPanel(sheet, nav, Modifier) } }
            onNodeWithText("68.4 GB").assertExists(); onNodeWithText("4KHDHub  ·  R2  ·  The Odyssey (2026)").assertExists(); onNodeWithText("Quality not given").assertExists(); onNodeWithText("2 streams").assertExists()
        }
        // A television: no dots on its rows, the remote holds OK for them.
        runComposeUiTest {
            Ink.use(Prefs())
            look("stream-sheet-tv", 0) { _, nav -> val sheet = remember { Sheet("Which stream?", null, names.map { it to {} }, streams = true, held = { null }) }; nav.sheet = sheet; Box(Modifier.fillMaxSize()) { SheetPanel(sheet, nav, Modifier) } }
            onNodeWithText("68.4 GB").assertExists(); onNodeWithText("Hold OK on a stream to copy its link, play it in another app or see its details").assertExists()
        }
        // Tamil's long words and Chinese, on a phone.
        // The store starts in English: the language is set after it.
        try { for (code in listOf("ta", "zh")) runComposeUiTest {
            area = 390.dp to 800.dp; phone = true; Ink.use(Prefs(room = Room.Light))
            look("stream-sheet-$code", 0, { _, _ -> runBlocking { Lang.use(code) }; waitForIdle(); assertNotEquals("Quality not given", tr("Quality not given")); onNodeWithText(tr("Quality not given")).assertExists() }) { _, nav ->
                val actions = remember { names.map { it to {} } }; Box(Modifier.fillMaxSize()) { SheetPanel(Sheet(tr("Which stream?"), null, actions, streams = true), nav, Modifier) }
            }
        } } finally { runBlocking { Lang.use("en") } }
        Ink.use(Prefs())
    }
    /** A stream held, or its dots pressed: its own actions in the list's place, then all it is; Tamil's and Chinese too. */
    @Test fun streamHeld() {
        val names = listOf("PenguPlay 4K HDR10+ DV REMUX MKV | 4KHDHub | R2 | The Odyssey (2026) 💾 68.4 GB", "Server 2")
        fun of(i: Int) = Stream(names[i], "https://cdn.example.com/v/very/long/path/The.Odyssey.2026.2160p.REMUX.mkv?token=abcdef0123456789", 2160, "VIDEO", mapOf("Referer" to "https://example.com/", "User-Agent" to "Mozilla/5.0"), false)
        // A television's too: no dots there, holding OK opens them.
        try { for (code in listOf("en", "ta", "zh", "tv")) for (details in listOf(false, true)) runComposeUiTest {
            val tv = code == "tv"
            if (!tv) { area = 390.dp to 800.dp; phone = true }
            Ink.use(Prefs(room = if (tv) Room.Ink else Room.Light))
            look("stream-held-$code${if (details) "-details" else ""}", 0, { _, _ ->
                runBlocking { Lang.use(if (tv) "en" else code) }; waitForIdle()
                onNodeWithText("Server 2").performTouchInput { longClick() }; waitForIdle()
                onNodeWithText(tr("Copy the link")).assertExists(); onNodeWithText(tr("Details")).assertExists()
                if (details) { onNodeWithText(tr("Details")).performClick(); waitForIdle(); onNodeWithText("User-Agent: Mozilla/5.0", substring = true).assertExists(); onNodeWithText(tr("Headers")).assertExists() }
            }) { _, nav ->
                val actions = remember { names.map { it to {} } }
                val sheet = remember { Sheet(tr("Which stream?"), null, actions, streams = true, held = { i -> Held(of(i), listOf(tr("Copy the link") to {}, tr("Copy the name") to {}, tr("Play in another app") to {}, tr("Download in another app") to {})) }) }
                nav.sheet = sheet; Box(Modifier.fillMaxSize()) { SheetPanel(sheet, nav, Modifier) }
            }
        } } finally { runBlocking { Lang.use("en") } }
        Ink.use(Prefs())
    }
    /**
     * A long list of streams from several sources: what gave them as tabs with their counts, the quality switch and the
     * Filters button; one quality chosen with filters set, each shown to take away; and the panel of filters. Tamil's and
     * Chinese too, and a television's.
     */
    @Test fun streamBar() {
        val all = listOf(
            "PenguPlay" to "🐧 PenguPlay 4K • 4KHDHub · R2 • MKV • REMUX • HDR10+ • DV • 💾 68.4 GB • 🇬🇧 English",
            "PenguPlay" to "🐧 PenguPlay 4K • 2Peckle • BluRay • HEVC • HDR • 💾 22.0 GB • Hindi",
            "CNCVerse · Main" to "CNCVerse 4K • WEB-DL • HDR10 • DV • Multi • 💾 8.4 GB",
            "CNCVerse · Main" to "CNCVerse 1080p • WEB-DL • x264 • Multi • 💾 2.6 GB",
            "Torrentio" to "Torrentio 1080p The.Odyssey.2026.1080p.WEB-DL.x264 👤 120 💾 2.1 GB 🇬🇧",
            "Torrentio" to "Torrentio 720p The.Odyssey.2026.720p.WEB.x264 👤 44 💾 1.1 GB 🇮🇹",
            "PenguPlay" to "🐧 PenguPlay 1080p • HubCloud • WEB-DL • Hindi • 💾 1.6 GB",
            "Knaben" to "Knaben 1080p The.Odyssey.2026.1080p.BluRay.x265 💾 4.2 GB",
        )
        val streams = all.mapIndexed { i, (from, name) -> Stream(name, "https://x/$i", 0, if (from == "Torrentio") TORRENT else "VIDEO", emptyMap(), false, from = from) }
        try { for (code in listOf("en", "ta", "zh", "tv")) for (step in listOf("bar", "chosen", "filters")) runComposeUiTest {
            val tv = code == "tv"
            if (!tv) { area = 390.dp to 800.dp; phone = true }
            Ink.use(Prefs(room = if (code == "en" || tv) Room.Ink else Room.Light))
            look("stream-bar-$code-$step", 0, { _, _ ->
                runBlocking { Lang.use(if (tv) "en" else code) }; waitForIdle()
                assertTrue(onAllNodesWithText("Torrentio").fetchSemanticsNodes().isNotEmpty()); onNodeWithContentDescription(tr("Filters")).assertExists()
                if (step == "chosen") {
                    onAllNodesWithText("4K")[0].performClick(); waitForIdle()
                    onNodeWithContentDescription(tr("Filters")).performClick(); waitForIdle()
                    // Each row opened, one at a time, and a choice made in it.
                    for ((row, w) in listOf(tr("Sort") to tr("Biggest first"), tr("Language") to tr("Multi-language"), tr("Picture") to "Dolby Vision")) {
                        onAllNodes(hasScrollAction())[0].performScrollToNode(hasText(row)); onNodeWithText(row).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle(); onAllNodes(hasScrollAction())[0].performScrollToNode(hasText(w)); onNodeWithText(w).performClick(); waitForIdle()
                    }
                    onNodeWithText(tr("Show streams ({1})", 1)).assertExists().performClick(); waitForIdle()
                    onNodeWithText(tr("Streams shown: {1} of {2}", 1, 8)).assertExists(); onNodeWithText(tr("Clear all")).assertExists()
                    onNodeWithText("8.4 GB").assertExists(); onNodeWithText("68.4 GB").assertDoesNotExist()
                }
                if (step == "filters") { onNodeWithContentDescription(tr("Filters")).performClick(); waitForIdle(); onNodeWithText(tr("Release type")).assertExists(); onNodeWithText(tr("2 to 10 GB")).assertDoesNotExist(); onNodeWithText(tr("Size")).performClick(); waitForIdle(); onNodeWithText(tr("2 to 10 GB")).assertExists(); onNodeWithText(tr("Size")).performMouseInput { moveTo(center) }; waitForIdle(); mainClock.advanceTimeBy(500); waitForIdle(); onNodeWithText(tr("Show streams ({1})", 8)).assertExists() }
            }) { _, nav ->
                val actions = remember { streams.map { it.name to {} } }
                val sheet = remember { Sheet(tr("Which stream?"), null, actions, streams = true, held = { null }, stream = { streams.getOrNull(it) }) }
                nav.sheet = sheet; Box(Modifier.fillMaxSize()) { SheetPanel(sheet, nav, Modifier) }
            }
        } } finally { runBlocking { Lang.use("en") } }
        Ink.use(Prefs())
    }
    /** Streams still being asked for: the blob beside the words, the two found so far beneath, already narrowed. */
    @Test fun streamAsking() = runComposeUiTest {
        area = 390.dp to 800.dp; phone = true; Ink.use(Prefs())
        val streams = listOf(Stream("PenguPlay 1080p 💾 2.3 GB", "https://x/1", 0, "VIDEO", emptyMap(), false, from = "PenguPlay"), Stream("Torrentio 720p 💾 1.2 GB", "https://x/2", 0, TORRENT, emptyMap(), false, from = "Torrentio"))
        look("stream-asking", 0, { _, _ ->
            onNodeWithText("Asking for its streams").assertExists(); onNodeWithContentDescription("Filters").assertExists(); onNodeWithText("Torrentio").assertExists()
            // A quality under the mouse: its ring whole above it, not cut where the row scrolls.
            val q = onAllNodesWithText("1080p")[0]
            q.performMouseInput { moveTo(center) }; waitForIdle(); mainClock.advanceTimeBy(500); waitForIdle()
            val b = q.fetchSemanticsNode().boundsInRoot
            val img = onRoot().captureToImage().asSkiaBitmap()
            // The option is 34dp high around its word, side by side with the others: its ring within it, 1.5dp in from its top and its left.
            fun green(x: Int, y: Int) = img.getColor(x, y).let { c -> val g = (c shr 8) and 0xFF; val bl = c and 0xFF; g > 50 && g > bl + 25 }
            val top = (b.center.y - (17 - 1.5f) * density.density).toInt(); val x = b.center.x.toInt()
            assertTrue(green(x, top), "No ring above 1080p at $x,$top")
            // Its left side whole, beside "Any": found within a few points left of the word.
            val mid = b.center.y.toInt(); val left = (b.left - 12 * density.density).toInt()
            assertTrue((left..b.left.toInt()).any { green(it, mid) }, "No ring left of 1080p")
        }) { _, nav ->
            val actions = remember { streams.map { it.name to {} } }
            val sheet = remember { Sheet("Which stream?", "Asking for its streams", actions, coming = { true }, streams = true, held = { null }, stream = { streams.getOrNull(it) }) }
            nav.sheet = sheet; Box(Modifier.fillMaxSize()) { SheetPanel(sheet, nav, Modifier) }
        }
        Ink.use(Prefs())
    }
    /** A phone's tabs in each way, on Dark and on Glass; Adaptive once more after the page went down. */
    @Test fun docks() { for (d in Dock.entries) for (glass in listOf(false, true)) runComposeUiTest {
        area = 390.dp to 800.dp; phone = true
        look("dock-${d.name}${if (glass) "-glass" else ""}", 0, { s, _ ->
            runBlocking { fill(s) }; s.setPrefs { it.copy(dock = d, room = if (glass) Room.Glass else Room.Ink) }; waitForIdle()
            // To Settings, the last tab: a long page that goes under the tabs.
            onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset((if (d == Dock.Expanded) 335 else 299).dp.toPx(), 725.dp.toPx())) }; waitForIdle()
            onRoot().performTouchInput { swipeUp(bottom * .8f, bottom * .45f) }; waitForIdle()
        }) { s, _ -> App(s) }
    }; Ink.use(Prefs()) }
    /** Adaptive under a mouse's wheel: small going down, whole going up. */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun dockWheel() { for (back in listOf(false, true)) runComposeUiTest {
        area = 390.dp to 800.dp; phone = true
        look("dock-wheel${if (back) "-back" else ""}", 0, { s, _ ->
            runBlocking { fill(s) }; s.setPrefs { it.copy(dock = Dock.Adaptive, room = Room.Glass) }; waitForIdle()
            onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(299.dp.toPx(), 725.dp.toPx())) }; waitForIdle()
            onRoot().performMouseInput { moveTo(center); scroll(3f) }; waitForIdle()
            if (back) { onRoot().performMouseInput { scroll(-1f) }; waitForIdle() }
        }) { s, _ -> App(s) }
    }; Ink.use(Prefs()) }
    /** A profile's lock and extensions, on a phone, in a long language and a short one. */
    @Test fun profileWords() { for (code in listOf("en", "ta", "zh")) for (new in listOf(true, false)) runComposeUiTest {
        area = 390.dp to 760.dp; phone = true
        look("profile-${if (new) "new" else "edit"}-$code", 0, { s, _ -> family(s); runBlocking { Lang.use(code) }; repeat(12) { Thread.sleep(60); waitForIdle() }; onRoot().performMouseInput { moveTo(center); scroll(12f) }; repeat(4) { Thread.sleep(60); waitForIdle() } }) { s, nav -> if (new) EditProfile(null, nav) else if (s.profiles.size > 1) EditProfile(s.profiles[1].id, nav) }
    }; runBlocking { Lang.use("en") } }
    /** A profile with a GIF of its own: among the others, and where it is chosen, in a long language and a short one. */
    @Test fun profilePhoto() { for (code in listOf("en", "ta", "zh")) for (page in 0..1) runComposeUiTest {
        area = 390.dp to 760.dp; phone = true
        look("profile-photo-$code-$page", 0, { s, _ ->
            family(s); val ann = s.profiles.first { it.name == "Ann" }; val (r, c) = s.lookOf(ann)
            runBlocking { Lang.use(code); s.saveProfile(ann, ann.name, ann.avatar, r, c, null, true, false, null, s.keepPhoto(choosePhoto(gif(picture(300, 200, java.awt.Color.ORANGE), picture(300, 200, java.awt.Color.MAGENTA)))!!.text)) }
            repeat(12) { Thread.sleep(60); waitForIdle() }
            if (page == 1) { onRoot().performMouseInput { moveTo(center); scroll(80f) }; repeat(6) { Thread.sleep(60); waitForIdle() } }
        }) { s, nav -> s.profiles.firstOrNull { it.photo != null }?.let { if (page == 0) ProfilesScreen(nav) else EditProfile(it.id, nav) } }
    }; runBlocking { Lang.use("en") } }
    /** A wide window's tabs in their column, on Dark, Glass and Light, with the mouse over one that isn't open. */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    /** The name of the one under the mouse beside the column, in a long language and one from the right. */
    @Test fun rail() { for ((room, code) in listOf(Room.Ink to "en", Room.Glass to "en", Room.Light to "en", Room.Ink to "ta", Room.Ink to "ar")) runComposeUiTest {
        area = 1100.dp to 640.dp
        look("rail-${room.name}-$code", 0, { s, _ ->
            runBlocking { fill(s) }; s.setPrefs { it.copy(room = room, language = code) }; repeat(6) { Thread.sleep(60); waitForIdle() }
            onRoot().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(if (code == "ar") width - 38.dp.toPx() else 38.dp.toPx(), 320.dp.toPx())) }; repeat(6) { Thread.sleep(60); waitForIdle() }
            onNodeWithText(Tab.Explore.label).assertExists()
            // The name is a window of its own: drawn onto the page where it lies, then the mouse goes so the page is one again.
            System.getenv("LOOKS")?.let { dir ->
                val roots = onAllNodes(isRoot()).fetchSemanticsNodes(); val all = onAllNodes(isRoot())
                val page = all[0].captureToImage().asSkiaBitmap(); val tip = all[1].captureToImage().asSkiaBitmap(); val at = roots[1].boundsInRoot
                val out = java.awt.image.BufferedImage(page.width, page.height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
                fun java.awt.image.BufferedImage.put(b: org.jetbrains.skia.Bitmap, dx: Int, dy: Int) { val g = createGraphics(); g.drawImage(javax.imageio.ImageIO.read(org.jetbrains.skia.Image.makeFromBitmap(b).encodeToData()!!.bytes.inputStream()), dx, dy, null); g.dispose() }
                out.put(page, 0, 0); out.put(tip, at.left.toInt(), at.top.toInt())
                File(dir).mkdirs(); javax.imageio.ImageIO.write(out, "png", File(dir, "rail-${room.name}-$code-name.png"))
            }
            onAllNodes(isRoot())[0].performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(500.dp.toPx(), 600.dp.toPx())) }; repeat(6) { Thread.sleep(60); waitForIdle() }
        }) { s, _ -> App(s) }
    }; runBlocking { Lang.use("en") }; Ink.use(Prefs()) }
    /** The categories over Home: on a phone above its tabs, in a long language too, and beside the rail in a window; Home's button says the one in use. */
    @Test fun mediaSwitcher() { for ((small, code) in listOf(true to "en", true to "ta", false to "en")) runComposeUiTest {
        area = if (small) 390.dp to 800.dp else 1100.dp to 640.dp; phone = small
        look("media-${if (small) "phone" else "wide"}-$code", 0, { s, _ ->
            runBlocking { fill(s) }; s.setPrefs { it.copy(dock = Dock.Expanded, room = Room.Glass, language = code) }; waitForIdle()
            if (small) onNodeWithText(Media.Films.shortLabel).assertExists()
            shownNav!!.mediaOpen = true; repeat(12) { Thread.sleep(80); waitForIdle() }
            onNodeWithText(Media.Anime.label).assertExists(); onNodeWithText(Media.Novels.label).assertExists()
        }) { s, _ -> App(s) }
    }; runBlocking { Lang.use("en") }; Ink.use(Prefs()) }
    /** In Music the bar has no Explore, which has nothing of music; in another category it is back. */
    @Test fun noExploreInMusic() = runComposeUiTest {
        area = 390.dp to 800.dp; phone = true
        look("music-bar", 0, { s, _ ->
            runBlocking { fill(s) }; s.setPrefs { it.copy(dock = Dock.Expanded) }; s.useMedia(Media.Music); repeat(6) { Thread.sleep(60); waitForIdle() }
            assertTrue(onAllNodesWithText(Tab.Explore.label).fetchSemanticsNodes().isEmpty())
            s.useMedia(Media.Anime); repeat(6) { Thread.sleep(60); waitForIdle() }
            assertTrue(onAllNodesWithText(Tab.Explore.label).fetchSemanticsNodes().isNotEmpty())
        }) { s, _ -> App(s) }
    }
    /** My list opens on the category in use, anime alone in Anime; All shows the rest beside it. */
    @Test fun libraryByCategory() = runComposeUiTest {
        look("library-anime", 0, { s, _ ->
            fun seen(name: String) = onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty()
            assertTrue(seen("Frieren")); assertFalse(seen("Moonlit Harbour"))
            onNodeWithText(tr("All")).performClick(); waitForIdle(); assertTrue(seen("Moonlit Harbour"))
        }) { s, n ->
            LaunchedEffect(Unit) {
                s.toggleSaved(Title("Moonlit Harbour", "/m", "x/Kisskh", type = "AsianDrama")); s.toggleSaved(Title("Frieren", "/f", "x/HiAnime", type = "Anime"))
                s.setPrefs { it.copy(media = Media.Anime) }
            }
            if (s.prefs.media == Media.Anime) LibraryScreen(n)
        }
    }
    /** Names on the tabs in a long language and a short one. */
    @Test fun dockWords() { for (code in listOf("ta", "zh")) runComposeUiTest {
        area = 390.dp to 800.dp; phone = true
        look("dock-Expanded-$code", 0, { s, _ -> runBlocking { fill(s) }; s.setPrefs { it.copy(dock = Dock.Expanded, room = Room.Glass, language = code) }; waitForIdle() }) { s, _ -> App(s) }
    }; runBlocking { Lang.use("en") }; Ink.use(Prefs()) }
    @Test fun names() { for (n in Names.entries) runComposeUiTest { look("names-${n.name}", 0, { s, _ -> s.setPrefs { it.copy(names = n) } }) { _, _ -> Row(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) { for (x in listOf("One Piece", "The long name of a show that runs to two lines")) PosterCard(t.copy(name = x), 112.dp) {} } } } }
    @Test fun archives() = runBlocking<Unit> {
        val dir = java.nio.file.Files.createTempDirectory("sl").toFile(); val real = DesktopPlatform(dir, dir, scope)
        val zip = java.io.ByteArrayOutputStream().also { o -> java.util.zip.ZipOutputStream(o).use { z -> for (n in listOf("S.S01E01.srt", "S.S01E02.ass")) { z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(n.encodeToByteArray()); z.closeEntry() } } }.toByteArray()
        val asked = ArrayList<String>()
        val s = SubtitleServices(object : Platform by real { override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer { asked += "$url $headers $body"; return if ("download" in url && "opensub" in url) Answer(200, """{"link":"https://dl/x.srt"}""".encodeToByteArray()) else Answer(200, zip) } }) { Keys("k", "", "", "d", "s") }
        val a = s.fetch(Subtitle("English", "subdl:https://dl.subdl.com/subtitle/c.zip"), 1, 2); assertEquals("ass", a.kind); assertEquals("S.S01E02.ass", File(java.net.URI(a.url)).readText())
        val b = s.fetch(Subtitle("English", "subsource:5"), 1, 1); assertEquals("S.S01E01.srt", File(java.net.URI(b.url)).readText()); assertTrue("X-API-Key=s" in asked.last())
        assertEquals("https://dl/x.srt", s.fetch(Subtitle("English", "os:77"), 1, 1).url); assertTrue("\"file_id\":77" in asked.last())
        assertFailsWith<EngineError> { s.fetch(Subtitle("English", "subsource:5"), 1, 9) }
        assertEquals("u", s.fetch(Subtitle("English", "u"), 1, 1).url)
    }
    @Test fun light() { for ((n, r) in listOf("light" to Room.Light, "pink" to Room.Pink)) for (what in listOf("title", "settings", "cards")) runComposeUiTest {
        Ink.use(Prefs(room = r, accent = if (r == Room.Pink) Accent.Pink else Accent.Lime))
        look("$n-$what", 0) { s, nav -> when (what) { "title" -> DetailsScreen(remember { Screen.DetailsOf(t).also { it.details = many(78) } }, nav); "settings" -> PlayerSettings(nav); else -> Column(Modifier.padding(24.dp), Arrangement.spacedBy(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { CategoryTile("Movies") {}; CategoryTile("电视剧") {}; Chip("All", true) {}; Chip("Korean", false) {}; Button("Watch", Icons.play, Look.Primary) {}; Button("My list", Icons.plus) {} }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { PosterCard(t, 112.dp) {}; WatchCard(Progress(t, "1", "a", 400_000, 1_430_000, 0, null, 3, null), 206.dp, 0, Modifier, {}, {}) {}; WatchCard(Progress(t, "1", "a", 0, 0, 0, null, 4, null, newEpisode = true), 206.dp, 0, Modifier, {}, {}) {}; WatchCard(Progress(t, "1", "a", 9, 10, 0, null, 4, null, caughtUp = true), 206.dp, 0, Modifier, {}, {}) {} } } } } }
        Ink.use(Prefs()) }
    /** Categories: each with the picture of what it is about beside its name, in one row. */
    @Test fun categoryTiles() = runComposeUiTest { look("categories", 0) { _, _ -> Column(Modifier.padding(24.dp), Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { for (n in listOf("Asian Dramas", "Movies", "Anime", "Hollywood", "Short dramas")) CategoryTile(n) {} }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { for (n in listOf("Romance", "Horror", "Trending", "Documentaries", "综艺", "A-Z")) CategoryTile(n) {} }
    } } }
    @Test fun themes() { assertEquals(Room.Ink, Room.System.resolved(true)); assertEquals(Room.Light, Room.System.resolved(false)); Ink.use(Prefs(room = Room.Pink), night = true); assertFalse(Ink.light); Ink.use(Prefs(room = Room.Pink)); assertTrue(Ink.light); Ink.use(Prefs()) }
    @Test fun nuvioScreens() { runComposeUiTest { look("extensions-nuvio", 0, { s, _ -> runBlocking { fill(s); s.addNuvio("nuvio://n.b").join() } }) { _, nav -> ExtensionsScreen(remember { Screen.Extensions(Kind.Nuvio) }, nav) } }
        runComposeUiTest { look("nuvio-list", 0, { s, _ -> runBlocking { s.addNuvio("n.b").join() } }) { s, nav -> if (s.saved.nuvio.isNotEmpty()) NuvioScreen(remember { Screen.InNuvio(s.saved.nuvio[0].url) }, nav) } }
        runComposeUiTest { look("nuvio-scraper", 0, { s, _ -> runBlocking { s.addNuvio("n.b").join() } }) { s, nav -> if (s.saved.nuvio.isNotEmpty()) ScraperScreen(remember { Screen.InScraper(s.saved.nuvio[0].url, "b") }, nav) } } }
    @Test fun nuvioStreams() = runBlocking<Unit> {
        val asked = ArrayList<String>(); val real = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0))
        val s = Store(object : Platform by real { override suspend fun nuvio(polyfill: String, code: String, id: String, settings: String, tmdbKey: String, call: String, timeoutMs: Long): String { synchronized(asked) { asked += if (settings != "{}") "$id $settings" else "$id ${Regex("f\\((.*)\\)").find(call)!!.groupValues[1]}" }; return """{"streams":[{"url":"https://h/$id.m3u8","quality":"1080p"}]}""" } }, scope); s.start().join()
        s.addAddon("v3-cinemeta.strem.io").join(); s.addNuvio("n.b").join()
        val film = s.homeSources.first { it.addon != null }
        val got = s.streams(Title("A film", "movie|tt1", film.id), "movie|tt1")
        assertEquals(listOf("https://h/b.m3u8"), got.links.map { it.url }); assertEquals(listOf("b \"27205\", \"movie\", undefined, undefined"), asked)
        val l = s.saved.nuvio[0]; s.turn(l, l.scrapers[2]); asked.clear(); s.streams(Title("A film", "movie|tt1", film.id), "movie|tt1"); assertEquals(setOf("b", "c"), asked.map { it.take(1) }.toSet())
        s.turnAll(s.saved.nuvio[0], false); assertFailsWith<EngineError> { s.streams(Title("A film", "movie|tt1", film.id), "movie|tt1") }
        s.turnAll(s.saved.nuvio[0], true); assertTrue(s.saved.nuvio[0].scrapers.all { s.saved.nuvio[0].on(it) })
        // A scraper's own settings go with it, and stay when the list is refreshed.
        s.turnAll(s.saved.nuvio[0], false); s.turn(s.saved.nuvio[0], s.saved.nuvio[0].scrapers[1]); s.setScraper(s.saved.nuvio[0], s.saved.nuvio[0].scrapers[1], kotlinx.serialization.json.buildJsonObject { put("hd", kotlinx.serialization.json.JsonPrimitive(true)) })
        s.addNuvio("n.b").join(); asked.clear(); s.streams(Title("A film", "movie|tt1", film.id), "movie|tt1"); assertEquals(listOf("b {\"hd\":true}"), asked)
    }
    @Test fun ownFirst() = runBlocking<Unit> {
        val asked = ArrayList<String>(); val real = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0))
        val s = Store(object : Platform by real {
            override suspend fun engine(request: String): String { if ("loadLinks" !in request) return real.engine(request); val own = "\"backups\":\"later\"" in request; asked += if (own) "own" else "all"
                return if (own) """{"id":1,"result":{"links":[{"name":"O","url":"own","quality":720,"type":"M3U8"}],"subtitles":[],"backups":true}}""" else """{"id":1,"result":{"links":[{"name":"O","url":"own","quality":720,"type":"M3U8"},{"name":"B","url":"other","quality":1080,"type":"M3U8"}],"subtitles":[]}}""" }
            override suspend fun nuvio(polyfill: String, code: String, id: String, settings: String, tmdbKey: String, call: String, timeoutMs: Long): String { asked += "nuvio"; return """{"streams":[{"url":"https://h/$id.m3u8"}]}""" }
            override suspend fun fetch(url: String) = if ("/stream/" in url) """{"streams":[{"url":"https://h/addon.mp4"}]}""" else if (url == "https://s.b/manifest.json") """{"name":"S","types":["movie"],"resources":["stream"],"idPrefixes":["tt"]}""" else real.fetch(url)
        }, scope); s.start().join(); s.toggleInstall(PluginInfo("P", "P", "u"), Repo("r", "R")).join()
        val a = s.streams(t, "1"); assertTrue(a.more); assertEquals(listOf("own"), asked); assertEquals(listOf("own", "other"), s.others(t, "1").links.map { it.url }); assertEquals(listOf("own", "all"), asked)
        // Add-ons before scrapers, which are asked only when wanted.
        s.addAddon("v3-cinemeta.strem.io").join(); s.addNuvio("n.b").join(); s.addAddon("s.b").join(); asked.clear()
        val film = s.homeSources.first { it.addon != null && "Cinemeta" in it.name }; val m = Title("A film", "movie|tt1", film.id)
        val b = s.streams(m, "movie|tt1"); assertEquals(listOf("https://h/addon.mp4"), b.links.map { it.url }); assertTrue(b.more); assertTrue(asked.isEmpty())
        assertEquals(listOf("https://h/b.m3u8"), s.others(m, "movie|tt1").links.map { it.url }); assertEquals(listOf("nuvio"), asked)
    }
    @Test fun inOtherSources() = runBlocking<Unit> {
        val real = Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), Still(0)); val asked = ArrayList<String>()
        val s = Store(object : Platform by real { override suspend fun engine(request: String): String { val who = Regex("\"provider\":\"(\\w+)\"").find(request)?.groupValues?.get(1)
            return when {
                "loadPlugin" in request -> """{"id":1,"result":{"providers":[{"name":"A","hasMainPage":true,"sections":[],"lang":"en"},{"name":"B","hasMainPage":true,"sections":[],"lang":"en"},{"name":"C","hasMainPage":true,"sections":[],"lang":"zh"}]}}"""
                "\"search\"" in request -> { synchronized(asked) { asked += who!! }; """{"id":1,"result":{"items":[{"name":"One Piece Film","url":"no","type":"Movie"},{"name":"One Piece (1999)","url":"$who-op","type":"Anime","year":${if (who == "C") 2023 else 1999}}]}}""" }
                "loadLinks" in request -> """{"id":1,"result":{"links":[{"name":"VidPlay","url":"$who-link","quality":720,"type":"M3U8"}],"subtitles":[]}}"""
                "\"load\"" in request -> """{"id":1,"result":{"name":"One Piece","url":"x","type":"Anime","episodes":[{"name":"a","season":1,"episode":1,"data":"1"},{"name":"b","season":1,"episode":2,"data":"2"}]}}"""
                else -> real.engine(request) } } }, scope); s.start().join(); s.toggleInstall(PluginInfo("P", "P", "u"), Repo("r", "R")).join()
        val here = t.copy(source = "P/A")
        val got = s.elsewhere(here, null, eps[1], false); assertEquals(listOf("B-link"), got.links.map { it.url }); assertEquals("B  VidPlay", got.links[0].name); assertEquals(setOf("B", "C"), asked.toSet()); assertNull(s.asking)
        // No such episode there, and not a film.
        assertTrue(s.elsewhere(here, null, eps[1].copy(number = 99), false).links.isEmpty()); assertTrue(s.elsewhere(here, null, eps[1], true).links.isEmpty())
        // Each one's streams are heard as it answers.
        val heard = ArrayList<String>(); s.elsewhere(here, null, eps[1], false) { from, got -> heard += from.name + ":" + got.links.joinToString { it.url } }; assertEquals(listOf("B:B-link"), heard)
    }
    /** A computer's scroll bar: a hairline, wider under the mouse; its thumb dragged moves the list, a click below it goes a page. */
    @Test fun scrollBar() = runComposeUiTest { mainClock.autoAdvance = true; lateinit var list: androidx.compose.foundation.lazy.LazyListState
        look("scrollbar", 0, { _, _ ->
            onRoot().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(width - 6f, 20f)) }; waitForIdle()
            onRoot().performMouseInput { press(); moveTo(androidx.compose.ui.geometry.Offset(width - 6f, height * .5f)); release() }; waitForIdle()
            val dragged = list.firstVisibleItemIndex; assertTrue(dragged > 20, "dragged to $dragged")
            onRoot().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(width - 6f, height - 4f)); press(); release() }; waitForIdle(); mainClock.advanceTimeBy(1000); waitForIdle()
            assertTrue(list.firstVisibleItemIndex > dragged, "paged from $dragged to ${list.firstVisibleItemIndex}")
            onRoot().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(width - 6f, height * .7f)) }; waitForIdle()
        }) { _, _ -> list = androidx.compose.foundation.lazy.rememberLazyListState()
            androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize().scrollBar(list), list) { items(100) { Txt("Row $it", LocalType.current.body, Modifier.padding(16.dp)) } }
        } }
    /** In a wide window every page's scroll bar is at the window's right edge, not at the side of a column in the middle. */
    @Test fun scrollBarsAtTheEdge() {
        val pages: List<Pair<String, @Composable (Nav) -> Unit>> = listOf<Pair<String, @Composable (Nav) -> Unit>>(
            "Settings" to { SettingsScreen(it) }, "Search" to { SearchScreen(it) }, "Home" to { HomeScreen(it) }, "Library" to { LibraryScreen(it) },
            "Downloads" to { DownloadsScreen(it) }, "Explore" to { ExploreScreen(it) }, "Extensions" to { ExtensionsScreen(Screen.Extensions(), it) },
            "Check sources" to { SourceCheckScreen(it) }, "Pick a source" to { SourcePicker(it) }, "Play a link" to { PlayLinkPage(it) }, "Me" to { ProfilePage(it) },
            "Edit profile" to { EditProfile(null, it) }, "Countries" to { LiveCountriesScreen(Screen.LiveCountries(), it) },
        ) + Part.entries.map { part -> part.word to @Composable { nav: Nav -> SettingPage(part, nav) } }
        val wrong = ArrayList<String>(); val checked = LinkedHashSet<String>()
        for ((name, page) in pages) runComposeUiTest { mainClock.autoAdvance = true
            val seen = HashMap<Any, Pair<androidx.compose.ui.layout.LayoutCoordinates, androidx.compose.foundation.gestures.ScrollableState>>(); scrollBarsAt = seen
            area = 1400.dp to 280.dp
            try { look("edge-" + name, 0, { s, _ -> runBlocking { fill(s) }; waitForIdle(); mainClock.advanceTimeBy(1000); waitForIdle()
                val across = onRoot().fetchSemanticsNode().size.width
                for ((c, st) in seen.values) if (c.isAttached && reachOf(st) != null) { checked += name; val r = c.boundsInWindow(); if (r.right < across - 1) wrong += "$name: ends at ${r.right} of $across" }
            }) { _, nav -> page(nav) } } finally { scrollBarsAt = null }
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n")); println("scroll bars checked on: " + checked.joinToString())
    }
    /** A page that scrolls has one too, and it stays in sight where the person chose. */
    @Test fun scrollBarOfPage() = runComposeUiTest { mainClock.autoAdvance = true; lateinit var page: androidx.compose.foundation.ScrollState
        look("scrollbar-page", 0, { s, _ ->
            s.setPrefs { it.copy(scrollBars = true) }; waitForIdle()
            onRoot().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(width - 6f, 20f)); press(); moveTo(androidx.compose.ui.geometry.Offset(width - 6f, height * .5f)); release() }; waitForIdle()
            assertTrue(page.value > page.maxValue / 4, "dragged to ${page.value} of ${page.maxValue}")
            onRoot().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(width / 2f, height / 2f)) }; mainClock.advanceTimeBy(3000); waitForIdle()
            // At rest: the thumb's line at the right edge, lighter than the ground, only while it is chosen.
            fun seen(): Boolean { val img = onRoot().captureToImage().asSkiaBitmap(); val x = img.width - (4.5f * density.density).toInt()
                return (0 until img.height).any { y -> ((img.getColor(x, y) shr 16) and 0xFF) > ((img.getColor(x - 30, y) shr 16) and 0xFF) + 20 } }
            assertTrue(seen(), "always shown")
            s.setPrefs { it.copy(scrollBars = false) }; mainClock.advanceTimeBy(3000); waitForIdle(); assertFalse(seen(), "hidden at rest")
            s.setPrefs { it.copy(scrollBars = true) }; mainClock.advanceTimeBy(3000); waitForIdle()
        }) { _, _ -> page = androidx.compose.foundation.rememberScrollState()
            Column(Modifier.fillMaxSize().scrolls(page)) { repeat(100) { Txt("Line $it", LocalType.current.body, Modifier.padding(16.dp)) } }
        } }
    /** A computer's Enter in the search: the search is made, and what was suggested goes and stays gone (it came back as the window gave the box its focus again). */
    @Test fun enterSearches() = runComposeUiTest { phone = true; area = 960.dp to 540.dp; look("search-enter", 0, { s, nav ->
        runBlocking { fill(s) }; s.searched("Teachers")
        waitUntil(timeoutMillis = 5000) { onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
        onNode(isFocused()).performTextInput("teach"); mainClock.advanceTimeBy(700); waitForIdle()
        onNodeWithText("Teachers").assertExists()
        onNode(isFocused()).performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Enter) }
        repeat(30) { mainClock.advanceTimeBy(100); waitForIdle() }
        assertEquals("teach", s.finder.query)
        onNodeWithText("Teachers").assertDoesNotExist()
        // The box keeps the focus, so the window has nothing to give back to it; typing on brings the card back.
        onNode(hasSetTextAction() and isFocused()).assertExists()
        onNode(isFocused()).performTextInput("er"); mainClock.advanceTimeBy(700); waitForIdle()
        onNodeWithText("Teachers").assertExists()
    }) { _, nav -> SearchScreen(nav) } }
    @Test fun search() { runComposeUiTest { Ink.use(Prefs(room = Room.Pink, accent = Accent.Pink)); look("search-pink", 0, { s, nav -> runBlocking { fill(s) }; nav.query.edit { replace(0, length, "teach") }; mainClock.advanceTimeBy(700); waitForIdle(); onRoot().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }; waitForIdle() }) { _, nav -> SearchScreen(nav) }; Ink.use(Prefs()) }
        runComposeUiTest { look("search-empty", 0, { s, _ -> runBlocking { fill(s) }; for (x in listOf("庆余年", "Squid Game", "Teach You a Lesson")) s.searched(x) }) { _, nav -> SearchScreen(nav) } }
        runComposeUiTest { look("search-typed", 0, { s, nav -> runBlocking { fill(s) }; s.searched("teacher of the year"); s.opened(t.copy(name = "Teach Me Tonight"), eps[0]); nav.query.edit { replace(0, length, "teach") }; mainClock.advanceTimeBy(700); waitForIdle(); onNodeWithText("Teach You a Lesson").assertExists(); onNodeWithText("Keep watching").assertExists(); onRoot().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }; waitForIdle() }) { _, nav -> SearchScreen(nav) } }
        runComposeUiTest { look("search-made", 0, { s, nav -> runBlocking { fill(s) }; nav.query.edit { replace(0, length, "teach") }; mainClock.advanceTimeBy(700); waitForIdle(); onNodeWithText("Teachers").performClick(); waitForIdle(); assertEquals("Teachers", nav.query.text.toString()); assertEquals("Teachers", s.saved.searches.first()); assertEquals("Teachers", s.finder.query); onNodeWithText("Teacher's Pet").assertDoesNotExist() }) { _, nav -> SearchScreen(nav) } } }
}
