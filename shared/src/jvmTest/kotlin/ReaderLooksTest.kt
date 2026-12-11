package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The reader as a computer's window shows it, with pages read before (MANGA_PAGES=<folder> with w/ a webtoon's and
 * m/ a book's, as 0.img, 1.img…); without it, pages drawn here for the tests that need none in particular. Pictures: LOOKS=<folder>.
 */
@OptIn(ExperimentalTestApi::class)
class ReaderLooksTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private class Fake(real: Platform) : Platform by real {
        override suspend fun read(name: String): String? = null
        override suspend fun write(name: String, text: String) {}
        override suspend fun download(url: String, name: String) = "p"
        override val reads = true
        override val readsJars = false
        override suspend fun manga(request: String): String {
            val o = Json.parseToJsonElement(request).jsonObject
            val p = o["params"]!!.jsonObject
            val result: JsonElement = when (o["method"]!!.jsonPrimitive.content) {
                "load" -> buildJsonObject { putJsonArray("sources") { addJsonObject { put("id", "9"); put("name", "Asura Scans"); put("lang", "en"); put("latest", true) } } }
                "pages" -> {
                    val dir = File(pagesDir, Json.parseToJsonElement(p["chapter"]!!.jsonObject["url"]!!.jsonPrimitive.content).jsonPrimitive.content)
                    buildJsonArray { dir.listFiles()!!.sortedBy { it.name }.forEachIndexed { i, f -> addJsonObject { put("index", i); put("url", f.path) } } }
                }
                "image" -> JsonPrimitive(p["url"]!!.jsonPrimitive.content)
                else -> JsonObject(emptyMap())
            }
            return buildJsonObject { put("result", result) }.toString()
        }
    }

    private fun shot(name: String, kind: String, reading: Reading, chapters: Int = 1, lang: String = "en", phone: Boolean = false, look: (ReaderLook) -> ReaderLook = { it }, more: ComposeUiTest.(Nav) -> Unit = {}) = runComposeUiTest {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)), scope); val nav = Nav()
        runBlocking {
            Lang.use(lang)
            store.start().join()
            store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga")), Repo("k", "K", manga = true)).join()
            Lang.use(lang)
        }
        val t = Title("Damn Reincarnation", "/s", "asura/Asura Scans", type = "Manga")
        store.setPrefs { it.copy(readingOf = mapOf(t.key to reading), reader = look(it.reader)) }
        val chapters = (1..chapters).map { n -> Episode("Chapter $n", null, n, JsonPrimitive(kind).toString().let { if (n == 1) """{"url":$it}""" else """{"url":$it,"n":$n}""" }, null, null, null) }
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides !phone) { Box(Modifier.size(if (phone) 390.dp else 1440.dp, if (phone) 760.dp else 900.dp).background(Ink.base)) { ReaderScreen(remember { Screen.Read(t, chapters, 0, 0) }, nav) } } }
        repeat(30) { Thread.sleep(100); waitForIdle() }
        more(nav)
        repeat(10) { Thread.sleep(100); waitForIdle() }
        snap(name)
        runBlocking { Lang.use("en") }
    }

    companion object {
        /** Pages to read: MANGA_PAGES, else a book's (a drawing in white margins) and a webtoon's tall slices, drawn once. */
        val pagesDir: File by lazy {
            System.getenv("MANGA_PAGES")?.let(::File) ?: File(System.getProperty("java.io.tmpdir"), "streamlah-reader-pages").also { root ->
                fun draw(dir: String, n: Int, w: Int, h: Int, paint: (java.awt.Graphics2D, Int) -> Unit) {
                    val d = File(root, dir).apply { mkdirs() }
                    for (i in 0 until n) {
                        val img = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB)
                        val g = img.createGraphics(); paint(g, i); g.dispose()
                        javax.imageio.ImageIO.write(img, "png", File(d, "$i.img"))
                    }
                }
                draw("m", 4, 900, 1300) { g, i ->
                    g.color = java.awt.Color.WHITE; g.fillRect(0, 0, 900, 1300)
                    g.color = java.awt.Color(40, 40, 46); g.fillRect(110, 130, 680, 1040)
                    g.color = java.awt.Color(236, 200, 150); g.fillOval(250, 300, 400, 400)
                    g.color = java.awt.Color(200, 60, 60); g.fillRect(180, 800, 540, 260)
                    g.color = java.awt.Color.WHITE; g.font = java.awt.Font("SansSerif", java.awt.Font.BOLD, 120); g.drawString("${i + 1}", 400, 1000)
                }
                draw("w", 4, 800, 2600) { g, i ->
                    for (y in 0 until 2600 step 20) { g.color = java.awt.Color.getHSBColor((i * 2600 + y) / 10400f, .45f, .9f); g.fillRect(0, y, 800, 20) }
                    g.color = java.awt.Color(30, 30, 30); g.font = java.awt.Font("SansSerif", java.awt.Font.BOLD, 140); g.drawString("${i + 1}", 330, 1300)
                }
            }
        }
    }

    /** A trackpad's scroll down a tall page wobbles sideways at its end: no page turns. A clear swipe turns one, each way. */
    @Test fun swipes() { if (System.getenv("MANGA_PAGES") != null) shot("reader-swipes", "w", Reading.Pages) {
        fun at(n: Int) = onNodeWithText("Page $n of 4").assertExists()
        at(1)
        repeat(12) { k -> onRoot().performMouseInput { scroll(2f, ScrollWheel.Vertical); scroll(if (k % 2 == 0) .4f else -.4f, ScrollWheel.Horizontal) }; mainClock.advanceTimeBy(30) }
        repeat(3) { Thread.sleep(100); waitForIdle() }; at(1)
        onRoot().performMouseInput { advanceEventTime(500); repeat(6) { scroll(1.5f, ScrollWheel.Horizontal); advanceEventTime(20) } }
        repeat(10) { Thread.sleep(100); waitForIdle() }; at(2)
        onRoot().performMouseInput { advanceEventTime(500); repeat(6) { scroll(-1.5f, ScrollWheel.Horizontal); advanceEventTime(20) } }
        repeat(10) { Thread.sleep(100); waitForIdle() }; at(1)
    } }
    /** A wheel on a page shown whole turns it, one a notch. */
    @Test fun wheel() { if (System.getenv("MANGA_PAGES") != null) shot("reader-wheel", "m", Reading.Pages) {
        onNodeWithText("Page 1 of 4").assertExists()
        onRoot().performMouseInput { scroll(1f, ScrollWheel.Vertical) }
        repeat(10) { Thread.sleep(100); waitForIdle() }
        onNodeWithText("Page 2 of 4").assertExists()
    } }
    /** The arrow keys: left and right turn, down scrolls a tall page and then turns, up comes back. */
    @Test fun keys() { if (System.getenv("MANGA_PAGES") != null) shot("reader-keys", "m", Reading.Pages) {
        fun at(n: Int) = onNodeWithText("Page $n of 4").assertExists()
        fun press(k: androidx.compose.ui.input.key.Key) { onRoot().performKeyInput { pressKey(k) }; repeat(8) { Thread.sleep(100); waitForIdle() } }
        at(1); press(androidx.compose.ui.input.key.Key.DirectionRight); at(2)
        press(androidx.compose.ui.input.key.Key.DirectionLeft); at(1)
        press(androidx.compose.ui.input.key.Key.DirectionDown); at(2)
        press(androidx.compose.ui.input.key.Key.DirectionUp); at(1)
        // After the settings are opened and closed, the keys still reach the reader.
        onNodeWithContentDescription("Reader settings").performClick(); repeat(5) { Thread.sleep(100); waitForIdle() }
        onNodeWithText("Reader settings").assertExists()
        onNodeWithContentDescription("Close").performClick(); repeat(5) { Thread.sleep(100); waitForIdle() }
        onNodeWithText("Reader settings").assertDoesNotExist()
        press(androidx.compose.ui.input.key.Key.DirectionRight); at(2)
    } }
    /** In the long strip, down and up move it. */
    @Test fun stripKeys() { if (System.getenv("MANGA_PAGES") != null) shot("reader-strip-keys", "w", Reading.Strip) {
        repeat(12) { onRoot().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionDown) }; repeat(4) { Thread.sleep(100); waitForIdle() } }
        onNodeWithText("Page 1 of 4").assertDoesNotExist()
        repeat(20) { onRoot().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionUp) }; repeat(4) { Thread.sleep(100); waitForIdle() } }
        onNodeWithText("Page 1 of 4").assertExists()
    } }
    /** A page chosen from the list, or along the bar, is gone to; Back to returns to where it was read. */
    private fun ComposeUiTest.jumps(nav: Nav) {
        fun at(n: Int) = onNodeWithText("Page $n of 4").assertExists()
        fun idle() = repeat(8) { Thread.sleep(100); waitForIdle() }
        at(1)
        onNodeWithText("Page 1 of 4").performClick(); idle()
        assertEquals(4, nav.sheet!!.actions.size)
        runOnIdle { nav.sheet!!.actions[2].second(); nav.sheet = null }; idle()
        at(3); onNodeWithText("Back to page 1").assertExists()
        onNodeWithText("Back to page 1").performClick(); idle()
        at(1); onNodeWithText("Back to page 1").assertDoesNotExist()
        // Along the bar: its far end is the last page.
        onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(right - 30.dp.toPx(), bottom - 68.dp.toPx())) }; idle()
        at(4); onNodeWithText("Back to page 1").assertExists()
        // Another chapter from the list, and back to the page left in the first.
        onNodeWithText("Chapter 1").performClick(); idle()
        runOnIdle { nav.sheet!!.actions[1].second(); nav.sheet = null }; idle()
        onNodeWithText("Chapter 2").assertExists(); at(1)
        onNodeWithText("Back to Chapter 1, page 1").performClick(); idle()
        // Its bars go, as when a chapter is turned to: a tap brings them back.
        onRoot().performTouchInput { click(center) }; mainClock.advanceTimeBy(400); idle()
        onNodeWithText("Chapter 1").assertExists(); at(1)
    }
    @Test fun jumpPages() { if (System.getenv("MANGA_PAGES") != null) shot("reader-jump-pages", "m", Reading.Pages, 2) { jumps(it) } }
    @Test fun jumpStrip() { if (System.getenv("MANGA_PAGES") != null) shot("reader-jump-strip", "w", Reading.Strip, 2) { jumps(it) } }
    @Test fun webtoonStrip() { if (System.getenv("MANGA_PAGES") != null) shot("reader-webtoon-strip", "w", Reading.Strip) }
    @Test fun webtoonPages() { if (System.getenv("MANGA_PAGES") != null) shot("reader-webtoon-pages", "w", Reading.Pages) }
    @Test fun mangaStrip() { if (System.getenv("MANGA_PAGES") != null) shot("reader-manga-strip", "m", Reading.Strip) }
    @Test fun mangaPages() { if (System.getenv("MANGA_PAGES") != null) shot("reader-manga-pages", "m", Reading.Pages) }

    /** The window as it is (not a mouse's tip over it). */
    private fun ComposeUiTest.snap(name: String) { System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onAllNodes(isRoot()).onFirst().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) } }
    private fun ComposeUiTest.idle() = repeat(8) { Thread.sleep(100); waitForIdle() }
    /** The settings over a phone's pages, in a long language and a short one: the top of them, and the rest scrolled to. */
    @Test fun settingsOnAPhone() { for (lang in listOf("en", "ta", "zh")) shot("reader-settings-$lang", "m", Reading.Right, lang = lang, phone = true) {
        onNodeWithContentDescription(tr("Reader settings")).performClick(); idle()
        onNodeWithText(tr("Automatic ({1})", Reading.Strip.label)).assertDoesNotExist()
        onNodeWithText(tr("Crop borders")).assertExists(); onNodeWithText(tr("Right to left")).assertExists()
        snap("reader-settings-$lang-top")
        onNodeWithText(tr("Crop borders")).performTouchInput { swipeUp(startY = centerY, endY = centerY - 900f) }; idle()
        onNodeWithText(tr("Keep the screen on")).assertExists()
    } }
    /** A wide window's settings at its side; a title's way set back to as its kind is read. */
    @Test fun settingsWide() = shot("reader-settings-wide", "m", Reading.Pages) { nav ->
        onNodeWithContentDescription("Reader settings").performClick(); idle()
        onNodeWithText("Two pages side by side").assertExists()
        onNodeWithText("Pages").performClick(); idle()
        runOnIdle { nav.sheet!!.actions[0].second(); nav.sheet = null }; idle()
        onNodeWithText(tr("Automatic ({1})", Reading.Strip.label)).assertExists()
    }
    /** On white, in sepia, the margins cut; the page's number while the bars are hidden. */
    @Test fun whiteSepiaCropped() = shot("reader-white-sepia-cropped", "m", Reading.Pages, phone = true, look = { it.copy(ground = PageGround.White, filter = PageFilter.Sepia, crop = true, tint = PageTint.Warm) }) {
        onAllNodes(isRoot()).onFirst().performTouchInput { click(center) }; mainClock.advanceTimeBy(400); idle()
        onNodeWithText("1 / 4").assertExists()
    }
    /** Fit to the height, from the right: a page wider than the phone moved across. */
    @Test fun fitHeight() = shot("reader-fit-height", "m", Reading.Right, phone = true, look = { it.copy(fit = PageFit.Height) })
    /** Settings, Manga reader: the same lines as the reader's panel, for every title, on a phone in a long language and a short one. */
    @Test fun settingsPage() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)), scope); val nav = Nav()
        runBlocking { store.start().join(); Lang.use(lang) }
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides false) { Box(Modifier.size(390.dp, 760.dp).background(Ink.base)) { SettingPage(Part.Manga, nav) } } }
        idle()
        onNodeWithText(tr("Crop borders")).assertExists(); onNodeWithText(tr("Scroll by itself")).assertDoesNotExist()
        snap("reader-settings-page-$lang-top")
        onNodeWithText(tr("Crop borders")).performTouchInput { swipeUp(startY = centerY, endY = centerY - 1100f) }; idle()
        onNodeWithText(tr("Speed of scrolling by itself")).assertExists()
        snap("reader-settings-page-$lang")
        runBlocking { Lang.use("en") }
    } }
    /** The mouse on a line of the panel (the first, one in a group's middle, a dial): its ring lies inside it, whole. */
    @Test fun panelHover() { for ((n, line) in listOf("Pages", "Crop borders", "Brightness").withIndex()) shot("reader-panel-hover-$n", "m", Reading.Pages, phone = n < 2) {
        onNodeWithContentDescription("Reader settings").performClick(); idle()
        onNodeWithText(line).performMouseInput { moveTo(center) }; idle()
    } }
    /** The chapter's page or the title's, on the source's own site. */
    @Test fun openInTheBrowser() = shot("reader-browser", "m", Reading.Pages, phone = true) { nav ->
        onNodeWithContentDescription("Open in the browser").performClick(); idle()
        assertEquals(listOf("This chapter", "The title's page"), nav.sheet!!.actions.map { it.first })
    }
}
