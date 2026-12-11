package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** Music's pages as a window or phone shows them, with a source of stand-ins; in English, Tamil, Chinese and Arabic. Pictures: LOOKS=<folder>. */
@OptIn(ExperimentalTestApi::class)
class MusicLooksTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private fun song(n: Int) = Song("s$n", listOf("Midnight Harbour Lights", "Rain on Tin Roofs", "Kopi at Dawn", "The Long Road Home (Extended Mix)", "Paper Lanterns")[n % 5], "fake", listOf("Nadia Rahman", "The Lantern Collective", "Wei Lun")[n % 3], "a${n % 3}", "Harbour Songs", "al1", null, (150 + n * 17) * 1000L)
    private object Out : AudioOut {
        override var events: AudioEvents? = null
        override fun open(s: MusicStream, startMs: Long, live: Boolean, about: NowPlaying) {}
        override fun follow(s: MusicStream?, about: NowPlaying?) {}
        override fun play() {}; override fun pause() {}; override fun seek(ms: Long) {}; override fun stop() {}
        override val positionMs = 63_000L; override val durationMs = 201_000L; override val playing = true; override val buffering = false
        override fun show(n: NowPlaying?) {}
    }
    private inner class Fake : MusicSource {
        override val id = "fake"; override val name = "Stand-in"
        override suspend fun home() = listOf(
            MusicShelf("Trending this week", (0..8).map(::song)),
            MusicShelf("Top albums", items = (0..6).map { MusicItem(MusicKind.Album, "al$it", "Harbour Songs Vol. ${it + 1}", id, "Nadia Rahman") }),
            MusicShelf("Genres", items = audiusGenres.take(6).map { MusicItem(MusicKind.Genre, it, tr(it), id) }),
        )
        override suspend fun search(query: String) = MusicFound((0..6).map(::song), listOf(MusicItem(MusicKind.Album, "al1", "Harbour Songs", id, "Nadia Rahman")), listOf(MusicItem(MusicKind.Artist, "a0", "Nadia Rahman", id, "12,000 followers")), stations = listOf(Song("r1", "Radio Lantern 98.7", id, "🇸🇬 Singapore · AAC 64 kbps", live = true)))
        override suspend fun page(item: MusicItem) = if (item.kind == MusicKind.Artist) MusicPage(item, (0..9).map(::song), "Singer and songwriter from the harbour town, writing about the sea and the people who wait by it.", null, listOf(MusicItem(MusicKind.Album, "al1", "Harbour Songs", id, "2024")))
            else MusicPage(item.copy(sub = "Nadia Rahman"), (0..11).map(::song), null, 2024)
        override suspend fun stream(t: Song) = MusicStream("about:blank")
        override suspend fun lyrics(t: Song) = (0..30).joinToString("\n") { n -> lrcStamp(n * 4000L) + listOf("Lanterns on the water", "the harbour holds its breath", "and I am walking home again", "past the boats that sleep")[n % 4] }
    }
    private class P(real: Platform) : Platform by real {
        override fun audio(): AudioOut = Out
        override suspend fun read(name: String): String? = null
        override suspend fun write(name: String, text: String) {}
    }

    private fun shot(name: String, lang: String, wide: Boolean, page: @Composable (Nav) -> Unit, more: ComposeUiTest.(Store) -> Unit = {}) = runComposeUiTest {
        val store = Store(P(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)), scope); val nav = Nav()
        runBlocking { store.start().join(); Lang.use(lang); store.music.sources.adding(Fake()); store.music.shown = "fake" }
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides wide, androidx.compose.ui.platform.LocalLayoutDirection provides if (Lang.rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr) {
            Box(Modifier.size(if (wide) 1280.dp else 390.dp, if (wide) 800.dp else 844.dp).background(Ink.base)) { page(nav); if (!store.music.player.open) MiniPlayer(Modifier.align(Alignment.BottomCenter).padding(10.dp)) }
        } }
        repeat(15) { Thread.sleep(100); waitForIdle() }
        more(store)
        repeat(10) { Thread.sleep(100); waitForIdle() }
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        runBlocking { Lang.use("en") }
    }
    private fun ComposeUiTest.playing(store: Store, open: Boolean = false) { runOnIdle { store.music.player.open = open; store.music.player.play((0..5).map(::song), 1, from = MusicItem(MusicKind.Album, "al1", "Harbour Songs", "fake")) } }

    @Test fun home() = shot("music-home", "en", true, { MusicScreen(it) }) { s -> playing(s); onNodeWithText("Trending this week").assertExists() }
    @Test fun homeTamil() = shot("music-home-ta", "ta", false, { MusicScreen(it) }) { s -> playing(s) }
    @Test fun homeChinese() = shot("music-home-zh", "zh", false, { MusicScreen(it) }) { s -> playing(s) }
    @Test fun homeArabic() = shot("music-home-ar", "ar", false, { MusicScreen(it) }) { s -> playing(s) }
    @Test fun search() = shot("music-search", "en", false, { MusicScreen(it) }) { s ->
        runOnIdle { s.music.query.edit { replace(0, length, "harbour") } }; runBlocking { s.music.search() }
        repeat(5) { Thread.sleep(100); waitForIdle() }
        onNodeWithText("Songs").assertExists()
    }
    @Test fun album() = shot("music-album", "en", false, { remember { Screen.MusicOf(MusicItem(MusicKind.Album, "al1", "Harbour Songs", "fake")) }.let { sc -> MusicPageScreen(sc, it) } })
    @Test fun artistTamil() = shot("music-artist-ta", "ta", false, { remember { Screen.MusicOf(MusicItem(MusicKind.Artist, "a0", "Nadia Rahman", "fake")) }.let { sc -> MusicPageScreen(sc, it) } }) { s -> playing(s) }
    @Test fun library() = shot("music-library", "en", false, { MusicScreen(it) }) { s ->
        runOnIdle { s.music.like(song(1)); s.music.like(song(2)); s.music.newList("Road trip", listOf(song(3))); s.music.follow(MusicItem(MusicKind.Artist, "a0", "Nadia Rahman", "fake")); s.music.shown = MusicStore.LIBRARY }
        repeat(5) { Thread.sleep(100); waitForIdle() }
        onNodeWithText("Road trip").assertExists()
    }
    @Test fun nowPlaying() = shot("music-now", "en", false, { NowPlayingScreen() }) { s -> playing(s, true) }
    @Test fun nowPlayingWide() = shot("music-now-wide", "en", true, { NowPlayingScreen() }) { s -> playing(s, true) }
    @Test fun nowPlayingTamil() = shot("music-now-ta", "ta", false, { NowPlayingScreen() }) { s -> playing(s, true) }
    @Test fun nowPlayingArabic() = shot("music-now-ar", "ar", false, { NowPlayingScreen() }) { s -> playing(s, true) }
    @Test fun words() = shot("music-words", "en", false, { NowPlayingScreen() }) { s -> playing(s, true); waitForIdle(); onNodeWithContentDescription("Words").performClick(); repeat(10) { Thread.sleep(100); waitForIdle() }; onAllNodesWithText("past the boats that sleep").onFirst().assertExists() }
    /** A touch on the small player opens Now playing. */
    @Test fun miniOpens() = shot("music-mini", "en", true, { MusicScreen(it) }) { s ->
        playing(s); waitForIdle()
        onAllNodesWithText("The Lantern Collective").onLast().performClick(); waitForIdle()
        assertTrue(s.music.player.open, "Now playing didn't open")
    }
    /** Audius's real answers for a search, as a window shows them: MUSIC=1 LOOKS=<folder>. */
    @Test fun realSearch() { if (System.getenv("MUSIC") != null) shot("music-search-real", "en", true, { MusicScreen(it) }) { s ->
        runOnIdle { s.music.sources.removing("fake"); s.music.query.edit { replace(0, length, "jason mraz") } }; runBlocking { s.music.search() }
        repeat(30) { Thread.sleep(100); waitForIdle() }
        println("ARTISTS " + s.music.found?.artists?.map { it.name + " (" + it.sub + ")" })
        onRoot().performTouchInput { swipeUp(startY = bottom * .8f, endY = bottom * .2f) }
        repeat(20) { Thread.sleep(100); waitForIdle() }
    } }
    /** Real songs and covers from Audius: Music's home, an album, and Now playing. MUSIC=1 LOOKS=<folder>. */
    private fun real(name: String, wide: Boolean, page: @Composable (Nav) -> Unit, open: Boolean, album: Boolean = false) { if (System.getenv("MUSIC") != null) shot(name, "en", wide, page) { s ->
        val rows = runBlocking { s.music.sources.audius.home() }
        runOnIdle { s.music.sources.removing("fake"); s.music.shown = Audius.ID; s.music.player.open = open; s.music.player.play(rows.first().tracks.drop(1), 0, from = rows.first { it.items.isNotEmpty() }.items.first()) }
        repeat(60) { Thread.sleep(100); waitForIdle() }
    } }
    @Test fun realHome() = real("music-real-home", true, { MusicScreen(it) }, false)
    @Test fun realNow() = real("music-real-now", false, { NowPlayingScreen() }, true)
    @Test fun realNowWide() = real("music-real-now-wide", true, { NowPlayingScreen() }, true)
    @Test fun realAlbum() { if (System.getenv("MUSIC") != null) { val a = runBlocking { Audius(P(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope))).home().first { it.items.any { i -> i.kind == MusicKind.Album } }.items.first() }
        real("music-real-album", false, { remember { Screen.MusicOf(a) }.let { sc -> MusicPageScreen(sc, it) } }, false) } }
    @Test fun navigationBar() = shot("settings-tabs", "en", true, { SettingPage(Part.Tabs, it) }) { onNodeWithText("Music").assertExists(); onNodeWithText("Music").performMouseInput { moveTo(center) } }
    @Test fun settingsHover() = shot("settings-hover", "en", true, { SettingsScreen(it) }) { onNodeWithText("Sync").performMouseInput { moveTo(center) } }
    /** On every page of Settings, a line in the middle of a group under the mouse: its ring lies inside it, whole, with the next line close beneath. */
    @Test fun hoverEveryPage() { for (part in Part.entries) shot("hover-${part.name}", "en", true, { SettingPage(part, it) }) {
        onAllNodes(hasClickAction()).fetchSemanticsNodes().size.takeIf { it > 3 }?.let { onAllNodes(hasClickAction())[3].performMouseInput { moveTo(center) } }
    } }
    @Test fun appearance() = shot("settings-appearance", "en", true, { SettingPage(Part.Appearance, it) }) { onNodeWithText("Colour").performMouseInput { moveTo(center) } }
    @Test fun queue() = shot("music-queue", "zh", false, { NowPlayingScreen() }) { s -> playing(s, true); waitForIdle(); onNodeWithContentDescription(tr("Queue")).performClick(); waitForIdle(); onAllNodesWithText("Paper Lanterns").onFirst().assertExists() }
}
