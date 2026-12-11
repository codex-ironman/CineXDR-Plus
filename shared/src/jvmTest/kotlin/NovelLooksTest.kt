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
import kotlin.test.assertTrue

/** A novel's chapter as a window shows it, and its text's looks opened over it. Pictures: LOOKS=<folder>. */
@OptIn(ExperimentalTestApi::class)
class NovelLooksTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val words = (1..40).joinToString("") { n -> "<p>Paragraph $n. The wind came down from the mountains, and the lanterns of the old town swayed as Lin Feng walked the long road home, thinking of the sect he had left.</p>" }
    /** Says nothing, slowly: each sentence takes a while, its third word said. */
    private object Quiet : Voice {
        val heard = mutableListOf<String>()
        override suspend fun say(text: String, language: String?, rate: Float, voice: String?, onWord: (Int, Int) -> Unit) {
            heard += text
            val w = Regex("\\S+").findAll(text).drop(2).firstOrNull(); if (w != null) onWord(w.range.first, w.range.last + 1)
            delay(60_000)
        }
        override fun stop() {}
        override suspend fun voices() = listOf(VoiceChoice("a", "Ava", "en-US", true, 2), VoiceChoice("e", "Evan", "en-US", false, 1), VoiceChoice("s", "Samantha", "en-US", true, 0))
    }
    private class Fake(real: Platform, val html: String) : Platform by real {
        override val voice: Voice = Quiet
        override suspend fun read(name: String): String? = null
        override suspend fun write(name: String, text: String) {}
        override suspend fun download(url: String, name: String) = "/tmp/none/p.js"
        override suspend fun readBytes(path: String) = "exports.default = {}".encodeToByteArray()
        override suspend fun sky(setup: List<String>, code: String, call: String, timeoutMs: Long): String {
            val v: JsonElement = when {
                "\"about\"" in call -> buildJsonObject { put("id", "lnr") }
                "\"chapter\"" in call -> JsonPrimitive("<h3>Chapter 1: The Road Home</h3>$html")
                else -> JsonArray(emptyList())
            }
            return buildJsonObject { put("value", v) }.toString()
        }
    }

    private fun shot(name: String, lang: String, wide: Boolean, more: ComposeUiTest.() -> Unit = {}) = runComposeUiTest {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), words), scope); val nav = Nav()
        runBlocking {
            store.start().join()
            store.toggleInstall(PluginInfo("lnr", "Novel Bin", "u", language = "en", tvTypes = listOf(NovelParts.KIND)), Repo("k", "LNReader", novel = true)).join()
            Lang.use(lang)
        }
        val t = Title("Martial Peak", "/n/peak", "lnr/Novel Bin", type = NovelParts.KIND)
        val chapters = (1..3).map { n -> Episode("Chapter $n", null, n, "/c/$n", null, null, null) }
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides wide) { Box(Modifier.size(if (wide) 1440.dp else 400.dp, if (wide) 900.dp else 860.dp).background(Ink.base)) { NovelReaderScreen(remember { Screen.Novel(t, chapters, 0) }, nav) } } }
        repeat(20) { Thread.sleep(100); waitForIdle() }
        more()
        repeat(10) { Thread.sleep(100); waitForIdle() }
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        runBlocking { Lang.use("en") }
    }

    @Test fun chapter() = shot("novel", "en", true) {
        assertTrue(onAllNodesWithText("Paragraph 1.", substring = true).fetchSemanticsNodes().isNotEmpty())
    }
    /** Read aloud from a paragraph tapped: its sentence and word lit, its own small bar. */
    @Test fun aloud() = shot("novel-aloud", "en", true) {
        // Read aloud is the key just before Text.
        val b = onNodeWithText("Text").fetchSemanticsNode().boundsInRoot
        onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(b.left - 30.dp.toPx(), b.center.y)) }
        repeat(10) { Thread.sleep(100); waitForIdle() }
        onAllNodesWithText("Paragraph 2.", substring = true).onFirst().performClick()
        repeat(10) { Thread.sleep(100); waitForIdle() }
        assertTrue(Quiet.heard.last().startsWith("Paragraph 2."), Quiet.heard.toString())
    }
    @Test fun looks() = shot("novel-looks", "en", true) { onNodeWithText("Text").performClick() }
    @Test fun phoneTamil() = shot("novel-ta", "ta", false) { onNodeWithText(tr("Text")).performClick() }
    @Test fun extensions() = runComposeUiTest {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), words), scope); val nav = Nav()
        runBlocking { store.start().join() }
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides false) { Box(Modifier.size(400.dp, 860.dp).background(Ink.base)) { ExtensionsScreen(remember { Screen.Extensions(Kind.Novels) }, nav) } } }
        repeat(10) { Thread.sleep(100); waitForIdle() }
        onNodeWithText("LNReader").assertExists()
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "novel-extensions.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
    }
    @Test fun settings() = runComposeUiTest {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), words), scope); val nav = Nav()
        runBlocking { store.start().join(); store.toggleInstall(PluginInfo("lnr", "Novel Bin", "u", language = "en", tvTypes = listOf(NovelParts.KIND)), Repo("k", "LNReader", novel = true)).join() }
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides false) { Box(Modifier.size(400.dp, 860.dp).background(Ink.base)) { SettingPage(Part.Novels, nav) } } }
        repeat(10) { Thread.sleep(100); waitForIdle() }
        onNodeWithText("Ava", substring = true).assertExists()
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "novel-settings.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
    }
    @Test fun phoneChinese() = shot("novel-zh", "zh", false) { onNodeWithText(tr("Text")).performClick() }
    /** The night tint and its strength, scrolling by itself and the screen kept on, in the Text panel; turned on, it scrolls and says how to stop. */
    @Test fun tintAndScrolling() { for (lang in listOf("ta", "zh")) shot("novel-tint-$lang", lang, false) {
        onNodeWithText(tr("Text")).performClick(); repeat(5) { Thread.sleep(100); waitForIdle() }
        onNodeWithText(PageTint.Warm.label).performClick(); repeat(5) { Thread.sleep(100); waitForIdle() }
        onNodeWithText(tr("Tint strength")).assertExists(); onNodeWithText(tr("Keep the screen on")).assertExists(); onNodeWithText(tr("Speed of scrolling by itself")).assertExists()
    } }
}
