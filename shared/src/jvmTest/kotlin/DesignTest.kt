package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** Both designs on a phone, with two add-ons of one name (their rows once closed the app). Pictures: LOOKS=<folder>. */
@OptIn(ExperimentalTestApi::class)
class DesignTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private class P(real: Platform) : Platform by real {
        override val hasWindow = false; override val isTv = false; override val keyed = false
        override suspend fun read(name: String): String? = null
        override suspend fun write(name: String, text: String) {}
        override suspend fun fetch(url: String): String = when {
            url.endsWith("/manifest.json") -> """{"id":"x","name":"Cinemeta","version":"3.0","types":["movie","series"],"resources":["catalog","meta"],"catalogs":[{"type":"movie","id":"top","name":"Popular"},{"type":"series","id":"top","name":"Popular"},{"type":"movie","id":"new","name":"New"}]}"""
            "/catalog/" in url -> (1..9).joinToString(",", """{"metas":[""", "]}") { """{"id":"tt${url.hashCode()}$it","type":"movie","name":"${listOf("Harbour Lights", "The Long Road", "Paper Lanterns", "Monsoon", "Night Train")[it % 5]} $it","releaseInfo":"2026"}""" }
            else -> throw java.io.IOException("offline")
        }
    }
    private fun shot(name: String, design: Design, width: Int = 411, room: Room = Room.Ink, moves: Boolean = false, page: @Composable (Nav) -> Unit, more: ComposeUiTest.(Store, Nav) -> Unit = { _, _ -> }) = runComposeUiTest {
        val store = Store(P(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)), scope); val nav = Nav(); if (moves) mainClock.autoAdvance = false
        runBlocking {
            store.start().join(); store.setPrefs { it.copy(design = design, room = room) }
            store.addAddon("https://one.example/manifest.json").await(); store.addAddon("https://two.example/manifest.json").await()
        }
        Ink.use(store.prefs)
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides false) {
            Box(Modifier.size(width.dp, 880.dp).background(Ink.base)) { page(nav) }
        } }
        repeat(12) { Thread.sleep(100); if (moves) mainClock.advanceTimeByFrame(); waitForIdle() }
        more(store, nav)
        repeat(8) { Thread.sleep(100); if (moves) mainClock.advanceTimeBy(100); waitForIdle() }
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "design-$name-${design.name}-$width${if (room == Room.Ink) "" else room.name}.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        Ink.use(Prefs())
    }
    private val tabs: @Composable (Nav) -> Unit = { nav -> Tabs(nav, false, rememberSaveableStateHolder()) }

    @Test fun home() { for (d in Design.entries) shot("home", d, page = tabs) }
    /** Its clock is moved by hand: the banner turns by itself, and is never at rest. */
    @Test fun banner() { for (d in Design.entries) shot("banner", d, moves = true, page = { nav ->
        androidx.compose.foundation.lazy.LazyColumn {
            item { Banner((1..5).map { Title("Harbour Lights $it", "https://x/$it", "s/p", type = "Movie", year = 2026) }, nav, 20.dp) {} }
            item { RowName("Popular", Modifier.padding(20.dp)) }
        }
    }) }
    @Test fun narrow() = shot("home", Design.Cinema, 360, page = tabs) { _, nav -> nav.tab = Tab.YouTube }
    @Test fun light() = shot("home", Design.Cinema, room = Room.Light, page = tabs)
    @Test fun stremio() { for (d in Design.entries) shot("stremio", d, page = tabs) { _, nav -> nav.tab = Tab.Explore } }
    @Test fun settings() { for (d in Design.entries) shot("settings", d, page = tabs) { _, nav -> nav.tab = Tab.Settings } }
    @Test fun appearance() { for (d in Design.entries) shot("appearance", d, page = { SettingPage(Part.Appearance, it) }) { _, _ -> onAllNodesWithText("Design").assertCountEquals(2) } }
    /** The shade behind the time and battery ends there: it once darkened the whole page, in a box that stretches what it holds. */
    @Test fun shadeEnds() = runComposeUiTest {
        setContent { Box(Modifier.size(400.dp, 800.dp).background(androidx.compose.ui.graphics.Color.White), propagateMinConstraints = true) { BarShade(40.dp) } }
        waitForIdle()
        val img = onRoot().captureToImage().asSkiaBitmap(); fun red(y: Int) = (img.getColor(200, y) shr 16) and 0xFF
        assertTrue(red(20) < 60, "Dark behind the clock: ${red(20)}")
        for (y in listOf(52, 100, 400, 700)) assertEquals(255, red(y), "Clear at $y")
    }
}
