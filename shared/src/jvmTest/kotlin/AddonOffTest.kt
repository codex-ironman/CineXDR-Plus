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

@OptIn(ExperimentalTestApi::class)
/** An add-on turned off is kept, with its switch, but gives no source, and stays off and in its place when looked at again. */
class AddonOffTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    @Test fun off() = runComposeUiTest {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        val p = object : Platform by real {
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            override suspend fun fetch(url: String): String = if ("meta" in url) """{"id":"meta","name":"AIOMetadata | ElfHosted","version":"4.2.3","resources":["catalog","meta"],"types":["movie"],"catalogs":[{"type":"movie","id":"top","name":"Top"}]}""" else """{"id":"tor","name":"Torrentio","version":"0.0.15","resources":["stream"],"types":["movie"],"catalogs":[]}"""
        }
        val s = Store(p, scope); val nav = Nav()
        runBlocking { s.start().join(); assertTrue(s.addAddon("https://meta.x").await()); assertTrue(s.addAddon("https://tor.x").await()) }
        assertTrue(s.sources.any { it.addon == "https://meta.x" })
        s.turnAddon(s.saved.addons[0])
        assertTrue(s.saved.addons[0].off); assertTrue(s.sources.none { it.addon == "https://meta.x" })
        // Looked at again, it stays off.
        runBlocking { s.addAddon("https://meta.x").await() }; assertTrue(s.saved.addons[0].off); assertEquals("https://meta.x", s.saved.addons[0].base)
        setContent { CompositionLocalProvider(LocalStore provides s, LocalType provides rememberType(), LocalWide provides false) { Box(Modifier.size(390.dp, 700.dp).background(Ink.base)) { ExtensionsScreen(remember { Screen.Extensions(Kind.Stremio) }, nav) } } }
        waitForIdle()
        onNodeWithText("Off  ·  1 catalog  ·  4.2.3").assertExists()
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "addon-off.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        s.turnAddon(s.saved.addons[0]); assertTrue(s.sources.any { it.addon == "https://meta.x" })
    }
}
