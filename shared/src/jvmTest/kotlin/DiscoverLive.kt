package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * Discover against the real indexes, with the real engine: DISCOVER=<folder for pictures> [DISCOVER_ENGINE=<engine folder, with manga/ for Mihon>].
 * Reads every list, installs a CloudStream extension, an LNReader plugin and a Stremio add-on from it, and sees them under Installed.
 */
@OptIn(ExperimentalTestApi::class)
class DiscoverLive {
    @Test fun real() {
        val out = File(System.getenv("DISCOVER") ?: return).also { it.mkdirs() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val dir = File("/tmp/sldiscover").also { it.deleteRecursively(); it.mkdirs() }
        val engine = System.getenv("DISCOVER_ENGINE")?.let(::File) ?: File("../engine-desktop/lib").canonicalFile
        val platform = DesktopPlatform(dir, engine, scope); val store = Store(platform, scope)
        fun <T> main(f: suspend () -> T) = runBlocking(Dispatchers.Main) { f() }
        main { store.start().join() }
        val d = store.discovery
        val t = System.currentTimeMillis()
        main { d.open() }
        while ((d.loading || d.offers.isEmpty()) && System.currentTimeMillis() - t < 240_000) Thread.sleep(300)
        println("DISCOVER read in ${System.currentTimeMillis() - t} ms: ${d.offers.size} from ${d.lists} lists, ${d.unreached} not reached, manga ${platform.reads}")
        for ((eco, n) in d.offers.groupingBy { it.eco }.eachCount()) println("DISCOVER $eco $n")
        println("DISCOVER by purpose " + Purpose.entries.associateWith { p -> d.offers.count { p in it.purposes } })
        println("DISCOVER korean drama: " + d.offers.filter { matches(it, "korean drama") }.take(8).map { it.name + " — " + whatFor(it) })
        println("DISCOVER generated: " + d.offers.filter { it.about == null }.shuffled(kotlin.random.Random(1)).take(8).map { it.name + " — " + whatFor(it) })
        for (e in searchExamples) { val how = scorer(e); val hits = d.offers.map { it to how(it) }.filter { it.second > 0 }.sortedByDescending { it.second }; println("DISCOVER “$e”: ${hits.size} — " + hits.take(6).joinToString { it.first.name + " (" + (it.first.language ?: "-") + ")" }) }
        assertTrue(d.offers.count { it.eco == Ecosystem.CloudStream } > 100); assertTrue(d.offers.any { it.eco == Ecosystem.Stremio }); assertTrue(d.offers.any { it.eco == Ecosystem.LNReader })

        // Before anything is installed: as a newcomer sees it, wide and on a phone.
        for (phone in listOf(false, true)) runComposeUiTest {
            val nav = Nav(); val ext = Screen.Extensions()
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides !phone) { Box(Modifier.size(if (phone) 390.dp else 1280.dp, if (phone) 844.dp else 820.dp).background(Ink.base)) {
                when (val top = nav.stack.lastOrNull()) { is Screen.Offered -> OfferScreen(top, nav); else -> ExtensionsScreen(ext, nav) }
            } } }
            fun shot(n: String) { repeat(25) { Thread.sleep(100); waitForIdle() }; javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(out, "$n.png")) }
            shot(if (phone) "new-phone" else "new-wide")
            val k = d.offers.firstOrNull { it.name == "Kisskh" } ?: d.offers.first()
            nav.push(Screen.Offered(k.key)); shot(if (phone) "new-details-phone" else "new-details-wide")
            nav.pop(); nav.push(Screen.Offered(d.offers.first { it.eco == Ecosystem.Nuvio }.key)); shot(if (phone) "nuvio-details-phone" else "nuvio-details-wide")
        }

        fun install(o: Offer) {
            main { d.install(o).join() }
            val w = System.currentTimeMillis(); while (!d.installed(o) && System.currentTimeMillis() - w < 90_000) Thread.sleep(300)
            println("DISCOVER installed ${o.eco} ${o.name} from ${o.listName}: ${d.installed(o)}, notice ${store.notice}, sources ${d.mine(o)?.sources?.map { it.name }}")
            assertTrue(d.installed(o), o.name)
        }
        // From recloudstream's own list: the one every CloudStream knows.
        val cs = d.offers.first { it.eco == Ecosystem.CloudStream && it.working == true && "recloudstream" in it.list && it.purposes.isNotEmpty() }
        install(cs)
        assertTrue(store.saved.repos.any { it.url == cs.list }); assertTrue(store.installedOf(store.saved.repos.first { it.url == cs.list }).any { it.info.internalName == cs.id })
        assertTrue(d.mine(cs)!!.sources.isNotEmpty(), "the engine loaded it")
        install(d.offers.first { it.eco == Ecosystem.LNReader && it.language == "en" })
        install(d.offers.first { it.eco == Ecosystem.Stremio && !it.setup && Purpose.Subtitles in it.purposes || it.eco == Ecosystem.Stremio && !it.setup })

        install(d.offers.first { it.eco == Ecosystem.Nuvio && it.working != false })
        println("DISCOVER nuvio on: " + store.saved.nuvio.map { l -> l.name + " " + l.scrapers.filter(l::on).map { it.name } } + " addons " + store.saved.addons.map { it.name })
        runComposeUiTest {
            val nav = Nav(); val ext = Screen.Extensions()
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides true) { Box(Modifier.size(1280.dp, 820.dp).background(Ink.base)) {
                when (val top = nav.stack.lastOrNull()) { is Screen.Offered -> OfferScreen(top, nav); else -> ExtensionsScreen(ext, nav) }
            } } }
            fun shot(n: String) { repeat(20) { Thread.sleep(100); waitForIdle() }; javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(out, "$n.png")) }
            shot("discover-real")
            ext.find.text.edit { replace(0, length, "korean drama") }; shot("discover-real-korean")
            ext.find.text.edit { replace(0, length, "") }; ext.find.purpose = Purpose.Anime; shot("discover-real-anime")
            ext.find.purpose = Purpose.All; ext.find.from = Ecosystem.Nuvio; shot("discover-real-nuvio"); ext.find.from = null
            nav.push(Screen.Offered(cs.key)); shot("discover-real-details"); nav.pop()
            ext.tab = Pane.Installed; shot("discover-real-installed")
        }
        scope.cancel()
    }

    /** ANIYOMI=1 with DISCOVER: an Aniyomi list added as a person would, its extensions in Discover, one installed through the real engine. */
    @Test fun aniyomi() {
        if (System.getenv("ANIYOMI") == null) return
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val dir = File("/tmp/sldiscover-anime").also { it.deleteRecursively(); it.mkdirs() }
        val platform = DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        fun <T> main(f: suspend () -> T) = runBlocking(Dispatchers.Main) { f() }
        main { store.start().join() }
        assertTrue(main { store.addRepo("https://raw.githubusercontent.com/yuzono/anime-repo/repo/index.min.json").await() }, store.notice)
        val d = store.discovery; main { d.open() }
        val t = System.currentTimeMillis(); while ((d.loading || d.offers.none { it.eco == Ecosystem.Aniyomi }) && System.currentTimeMillis() - t < 240_000) Thread.sleep(300)
        val anime = d.offers.filter { it.eco == Ecosystem.Aniyomi }
        println("ANIYOMI ${anime.size} in Discover: " + anime.take(8).map { it.name + " (" + (it.language ?: "-") + ") " + it.roleTag })
        assertTrue(anime.isNotEmpty())
        val o = anime.firstOrNull { it.name.contains("AnimeGG", true) } ?: anime.first { !it.nsfw }
        main { d.install(o).join() }
        val w = System.currentTimeMillis(); while (!d.installed(o) && System.currentTimeMillis() - w < 120_000) Thread.sleep(300)
        println("ANIYOMI installed ${o.name}: ${d.installed(o)}, sources ${d.mine(o)?.sources?.map { it.name }}, notice ${store.notice}, steps ${steps(o)}")
        assertTrue(d.installed(o))
        scope.cancel()
    }
}
