package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** The whole app as on a computer, unseen: DESK=<source> [FIND=<title>] plays it and leaves pictures in /tmp/looks. */
@OptIn(ExperimentalTestApi::class)
class DesktopLive {
    @Test fun plays() {
        val plugin = System.getenv("DESK") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val dir = File("/tmp/sldesk")
        val platform = DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        fun <T> main(f: suspend () -> T) = runBlocking(Dispatchers.Main) { f() }
        main { store.start().join() }
        if (store.saved.installed.none { it.info.internalName == plugin }) { main { store.accept(parseLink("cinexdr://install?repo=https%3A%2F%2Fraw.githubusercontent.com%2FLatrixz%2Fcloudstream-asian%2Fmain%2Frepo.json&plugin=$plugin")!!) }; val t = System.currentTimeMillis(); while (store.saved.installed.none { it.info.internalName == plugin } && System.currentTimeMillis() - t < 60_000) Thread.sleep(200) }
        println("DESK installed ${store.saved.installed.map { it.info.internalName }} notice ${store.notice}")
        val src = store.sources.first { s -> store.saved.installed.any { it.info.internalName == plugin && s in it.sources } }
        val t = main { (store.search(src, System.getenv("FIND") ?: "love")?.items ?: error("nothing")).first() }
        val d = main { store.details(t) }; println("DESK ${t.name} episodes ${d.episodes.size}")
        val play = if (d.episodes.isEmpty()) Screen.Play(t, listOf(Episode(t.name, null, null, d.movieData!!, null, null, null)), 0, 0, d.background) else Screen.Play(t, queue(d.episodes, d.episodes[0]), 0, 60_000, d.background)
        runComposeUiTest {
            val nav = Nav()
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides true) { Box(Modifier.size(1240.dp, 780.dp).background(Ink.base)) { PlayerScreen(play, nav) } } }
            fun shot(n: String) = runCatching { javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File("/tmp/looks/$n.png")) }
            mainClock.autoAdvance = false
            val from = System.currentTimeMillis(); var shown = 0L; var last = ""
            fun player() = platform.shownNow()
            for (i in 0 until 600) { mainClock.advanceTimeByFrame(); Thread.sleep(50); val p = player(); if (shown == 0L && p?.showing == true) { shown = System.currentTimeMillis() - from; println("DESK showing after $shown ms") }; val now = "${p?.failure} ${p?.subtitleTracks?.map { it.label + it.on }}"; if (now != last) { last = now; println("DESK $now dead ${p?.deadSubtitles}") }; if (i == 100) shot("desk0"); if (shown > 0 && System.currentTimeMillis() - from > shown + 6000) break }
            shot("desk1"); player()?.let { println("DESK at ${it.positionMs} of ${it.durationMs} going ${it.going} h ${it.height} heights ${it.heights} shape ${it.shape}"); it.frame?.let { f -> File("/tmp/looks/deskframe.png").writeBytes(f.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes) } }
            onRoot().performMouseInput { moveTo(center); moveBy(androidx.compose.ui.geometry.Offset(5f, 5f)) }
            repeat(10) { mainClock.advanceTimeByFrame(); Thread.sleep(30) }; shot("desk2")
            fun run(ms: Int) { val t = System.currentTimeMillis(); while (System.currentTimeMillis() - t < ms) { mainClock.advanceTimeByFrame(); Thread.sleep(20) } }
            val p = player()!!; fun state(n: String) = println("DESK $n: going ${p.going} playing ${p.playing} at ${p.positionMs} sound ${platform.sound} full ${platform.full}")
            fun key(k: androidx.compose.ui.input.key.Key, n: String, ms: Int = 1200) { onRoot().performKeyInput { pressKey(k) }; run(ms); state(n) }
            state("before"); key(androidx.compose.ui.input.key.Key.Spacebar, "space"); key(androidx.compose.ui.input.key.Key.Spacebar, "space"); key(androidx.compose.ui.input.key.Key.DirectionRight, "right", 2500); key(androidx.compose.ui.input.key.Key.M, "m"); key(androidx.compose.ui.input.key.Key.M, "m"); key(androidx.compose.ui.input.key.Key.DirectionDown, "down"); key(androidx.compose.ui.input.key.Key.F, "f"); key(androidx.compose.ui.input.key.Key.F, "f")
            onRoot().performMouseInput { click(androidx.compose.ui.geometry.Offset(width * .3f, height * .35f)) }; run(1500); state("click"); onRoot().performMouseInput { click(androidx.compose.ui.geometry.Offset(width * .3f, height * .35f)) }; run(1500); state("click")
            onRoot().performMouseInput { doubleClick(androidx.compose.ui.geometry.Offset(width * .3f, height * .35f)) }; run(1500); state("double"); run(5000); shot("desk3")
            onRoot().performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(300f, 300f)); scroll(-3f) }; run(700); state("wheel"); shot("desk4")
            // Another size, where there are several.
            if (p.heights.isNotEmpty()) { p.selectHeight(p.heights.last()); run(5000); println("DESK size ${p.height} of ${p.heights} at ${p.positionMs}") }
            player()?.release()
        }
        scope.cancel()
    }

    /** PARTYHOST=<file>: plays a KissKH title with a party open, its code and place written to the file; does what PARTYHOST.do says. */
    @Test fun hosts() {
        val out = File(System.getenv("PARTYHOST") ?: return); val todo = File(out.path + ".do"); todo.delete()
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val platform = DesktopPlatform(File("/tmp/sldesk"), File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        fun <T> main(f: suspend () -> T) = runBlocking(Dispatchers.Main) { f() }
        main { store.start().join() }
        val src = store.sources.first { s -> store.saved.installed.any { it.info.internalName == "Kisskh" && s in it.sources } }
        val t = main { store.search(src, System.getenv("FIND") ?: "Ang Mutya ng Section E - The Muse")!!.items.first() }
        val d = main { store.details(t) }
        main { store.party.start("Mac", 20) }
        val play = Screen.Play(t, queue(d.episodes, d.episodes[0]), 0, 60_000, d.background)
        runComposeUiTest {
            val nav = Nav()
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(true), LocalWide provides true) { Box(Modifier.size(1000.dp, 700.dp).background(Ink.base)) { PlayerScreen(play, nav) } } }
            mainClock.autoAdvance = false
            val end = System.currentTimeMillis() + 280_000; var tell = 0L
            while (System.currentTimeMillis() < end) {
                mainClock.advanceTimeByFrame(); Thread.sleep(16)
                if (todo.exists()) { val w = todo.readText().trim(); todo.delete(); val p = platform.shownNow(); when { w == "end" -> break; w == "right" -> onRoot().performKeyInput { pressKey(androidx.compose.ui.input.key.Key.DirectionRight) }; w == "pause" -> p?.pause(); w == "play" -> if (p?.going == false) p.toggle(); w.startsWith("seek") -> p?.seekTo(w.substringAfter(' ').toLong()); w.startsWith("say") -> store.party.say(w.substringAfter(' ')) } }
                if (System.currentTimeMillis() - tell > 500) { tell = System.currentTimeMillis(); val p = platform.shownNow(); out.writeText("${store.party.code} at ${p?.positionMs} going ${p?.going} t ${System.currentTimeMillis()} media ${store.party.room?.media?.label} members ${store.party.room?.members?.map { it.name + " " + it.watching + " " + it.ready }} chat ${store.party.log.map { it.toString() }}") }
            }
            main { store.party.leave() }; platform.shownNow()?.release()
        }
        scope.cancel()
    }

    /** OWN=<an extension's file>: its own settings, as they are drawn and pressed. */
    @Test fun ownSettings() {
        val file = System.getenv("OWN") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val platform = DesktopPlatform(File("/tmp/slown"), File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        fun ask(m: String, p: String) = runBlocking { platform.engine("""{"id":1,"method":"$m","params":$p}""") }
        println("OWN " + ask("loadPlugin", """{"path":"$file"}""").take(300)); println("OWN " + ask("openSettings", """{"path":"$file"}""").take(200))
        runComposeUiTest {
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(true), LocalWide provides true) { Box(Modifier.size(1000.dp, 700.dp).background(Ink.base)) { platform.own.shown?.let { OwnScreen(platform.own, it, Modifier) } } } }
            fun run(ms: Int) { mainClock.autoAdvance = false; val t = System.currentTimeMillis(); while (System.currentTimeMillis() - t < ms) { mainClock.advanceTimeByFrame(); Thread.sleep(16) } }
            fun shot(x: String) = javax.imageio.ImageIO.write(onAllNodes(isRoot())[0].captureToImage().toAwtImage(), "png", File("/tmp/looks/own-$x.png"))
            fun tree(x: String) = File("/tmp/looks/own-$x.json").writeText(platform.own.shown?.windows?.lastOrNull().toString())
            run(2500); println("OWN tree ${platform.own.shown?.windows?.lastOrNull().toString().take(3000)}"); shot("1"); tree("1")
            System.getenv("OWNPRESS")?.split('|')?.forEachIndexed { i, w -> if (w.startsWith("<wait:")) run(w.removePrefix("<wait:").removeSuffix(">").toInt()) else if (w.startsWith("<off:")) { platform.own.act(switchBy(platform.own.shown!!.windows.last()["root"] as kotlinx.serialization.json.JsonObject, w.removePrefix("<off:").removeSuffix(">"))!!, "check", kotlinx.serialization.json.JsonPrimitive(false)) } else if (w.startsWith("<type:")) { val root = platform.own.shown!!.windows.last()["root"].toString(); val id = Regex("\\{\"id\":(\\d+),\"kind\":\"field\"").find(root)!!.groupValues[1].toInt(); platform.own.act(id, "text", kotlinx.serialization.json.JsonPrimitive(w.removePrefix("<type:").removeSuffix(">"))) } else if (w == "<back>") platform.own.close() else runCatching { platform.own.act(pressable(platform.own.shown!!.windows.last()["root"] as kotlinx.serialization.json.JsonObject, w)!!, "click") }.onFailure { println("OWN no $w") }; run(1500); shot("${i + 2}"); tree("${i + 2}"); println("OWN after $w: ${platform.own.shown?.windows?.size} ${store.notice}") }
            platform.own.close(); run(3500); println("OWN closed ${platform.own.shown == null}")
        }
        scope.cancel()
    }

    /**
     * PREFS=<extension file> [PREFSPRESS=a|b, what to press to reach a switch] [PREFSSAVE=what saves]: its settings as sync
     * sets them while the engine runs. The first switch of its own screen is turned, which says in what store and key it keeps it; that is set back as sync does (setExtensionPrefs, then
     * reloadPlugin), and the screen opened again shows it so.
     */
    @Test fun syncedPrefs() {
        val file = System.getenv("PREFS") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val dir = File("/tmp/slprefs").apply { deleteRecursively() }
        val platform = DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        fun ask(m: String, p: String) = runBlocking { platform.engine("""{"id":1,"method":"$m","params":$p}""") }
        fun all(x: kotlinx.serialization.json.JsonObject): List<kotlinx.serialization.json.JsonObject> = listOf(x) + (x["children"] as? kotlinx.serialization.json.JsonArray).orEmpty().flatMap { all(it as kotlinx.serialization.json.JsonObject) }
        fun switches() = platform.own.shown?.windows.orEmpty().flatMap { all(it["root"] as kotlinx.serialization.json.JsonObject) }.filter { (it["kind"] as? kotlinx.serialization.json.JsonPrimitive)?.content in setOf("switch", "checkbox") }
        fun checked(o: kotlinx.serialization.json.JsonObject) = (o["checked"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "true"
        fun id(o: kotlinx.serialization.json.JsonObject) = (o["id"] as kotlinx.serialization.json.JsonPrimitive).content.toInt()
        println("PREFS " + ask("loadPlugin", """{"path":"$file"}""").take(200))
        runComposeUiTest {
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(true)) { Box(Modifier.size(1000.dp, 700.dp)) { platform.own.shown?.let { OwnScreen(platform.own, it, Modifier) } } } }
            fun run(ms: Int) { mainClock.autoAdvance = false; val t = System.currentTimeMillis(); while (System.currentTimeMillis() - t < ms) { mainClock.advanceTimeByFrame(); Thread.sleep(16) } }
            fun press(w: String) { var t = 0; while (t++ < 200 && platform.own.shown?.windows?.lastOrNull()?.let { pressable(it["root"] as kotlinx.serialization.json.JsonObject, w) } == null) run(50); platform.own.act(pressable(platform.own.shown!!.windows.last()["root"] as kotlinx.serialization.json.JsonObject, w)!!, "click"); run(1500) }
            fun open() { println("PREFS " + ask("openSettings", """{"path":"$file"}""").take(120)); run(1500); System.getenv("PREFSPRESS")?.split('|')?.forEach(::press); var t = 0; while (t++ < 300 && switches().isEmpty()) run(50); File("/tmp/looks").mkdirs(); File("/tmp/looks/prefs-tree.json").writeText(platform.own.shown?.windows.toString()) }
            open()
            val first = switches().first(); val was = checked(first)
            val before = runBlocking { platform.extensionPrefs() }!!
            platform.own.act(id(first), "check", kotlinx.serialization.json.JsonPrimitive(!was)); run(1500)
            println("PREFS turned: ${checked(switches().first())}")
            System.getenv("PREFSSAVE")?.let { while ((platform.own.shown?.windows?.size ?: 0) > 1 && platform.own.shown?.windows?.last()?.let { w -> pressable(w["root"] as kotlinx.serialization.json.JsonObject, it) } == null) { platform.own.close(); run(1200) }; press(it) }
            platform.own.close(); run(2500)
            val after = runBlocking { platform.extensionPrefs() }!!
            val changed = after.flatMap { (store, m) -> m.filter { (k, v) -> before[store]?.get(k) != v }.map { (k, v) -> Triple(store, k, v) } }
            println("PREFS switch was $was; changed $changed")
            // A screen may save all it shows at once: the switch is the one that now holds the other value.
            val (store, key, _) = changed.single { it.third == "b:${!was}" }
            val back = "b:$was"
            assertTrue(runBlocking { platform.setExtensionPrefs(store, mapOf(key to back)) }, "the running engine took it")
            assertEquals(back, runBlocking { platform.extensionPrefs() }!![store]?.get(key))
            assertFalse(File(dir, "engine-prefs-waiting.json").let { it.exists() && it.readText().isNotEmpty() }, "nothing waits for a start")
            println("PREFS reload " + ask("reloadPlugin", """{"path":"$file"}""").take(120))
            open()
            val now = checked(switches().first())
            println("PREFS reopened: switch $now")
            assertEquals(was, now)
            platform.own.close(); run(1500)
        }
        scope.cancel()
    }

    /** The switch in the smallest part that holds [words] and a switch. */
    private fun switchBy(o: kotlinx.serialization.json.JsonObject, words: String): Int? {
        fun kids(x: kotlinx.serialization.json.JsonObject) = (x["children"] as? kotlinx.serialization.json.JsonArray).orEmpty().map { it as kotlinx.serialization.json.JsonObject }
        fun all(x: kotlinx.serialization.json.JsonObject): List<kotlinx.serialization.json.JsonObject> = listOf(x) + kids(x).flatMap(::all)
        fun kind(x: kotlinx.serialization.json.JsonObject) = (x["kind"] as? kotlinx.serialization.json.JsonPrimitive)?.content
        fun find(x: kotlinx.serialization.json.JsonObject): Int? {
            kids(x).forEach { c -> find(c)?.let { return it } }
            val below = all(x)
            val sw = below.firstOrNull { kind(it) in setOf("switch", "checkbox") } ?: return null
            return if (below.any { (it["text"] as? kotlinx.serialization.json.JsonPrimitive)?.content == words }) (sw["id"] as kotlinx.serialization.json.JsonPrimitive).content.toInt() else null
        }
        return find(o)
    }

    /** The first node one presses for [words]: one that can be tapped, with them in or under it. */
    private fun pressable(o: kotlinx.serialization.json.JsonObject, words: String): Int? {
        fun has(x: kotlinx.serialization.json.JsonObject): Boolean = listOf("text", "label").any { (x[it] as? kotlinx.serialization.json.JsonPrimitive)?.content?.contains(words) == true } || (x["children"] as? kotlinx.serialization.json.JsonArray).orEmpty().any { has(it as kotlinx.serialization.json.JsonObject) }
        fun find(x: kotlinx.serialization.json.JsonObject): Int? {
            (x["children"] as? kotlinx.serialization.json.JsonArray).orEmpty().forEach { c -> find(c as kotlinx.serialization.json.JsonObject)?.let { return it } }
            return if ((x["tappable"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "true" && has(x)) (x["id"] as kotlinx.serialization.json.JsonPrimitive).content.toInt() else null
        }
        return find(o)
    }

    /** LINKS=<source> FIND=a|b: what its links are, and what their servers say. */
    @Test fun links() {
        val plugin = System.getenv("LINKS") ?: return
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main); val platform = DesktopPlatform(File("/tmp/sldesk"), File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        runBlocking(Dispatchers.Main) {
            store.start().join(); val src = store.sources.first { s -> store.saved.installed.any { it.info.internalName == plugin && s in it.sources } }
            for (q in System.getenv("FIND").split('|')) runCatching {
                val t = store.search(src, q)!!.items.let { a -> a.firstOrNull { it.name == q } ?: a.first() }; val d = store.details(t); println("LINKS == ${t.name} ${d.episodes.size} ${t.url} ${d.episodes.map { e -> "${e.number}:${e.name}" }.let { l -> l.take(12) + "…" + l.drop(96).take(6) + "…" + l.drop(264).take(6) + "…" + l.takeLast(6) }}")
                val t0 = System.currentTimeMillis(); val got = store.links(t, if (d.episodes.isEmpty()) d.movieData!! else d.episodes[0].data); println("LINKS took ${System.currentTimeMillis() - t0}")
                for (l in got.links) { println("LINKS ${l.name} ${l.quality} ${l.type} ${l.url} ${l.headers} ${platform.reach(l)}") }
            }.onFailure { println("LINKS failed $q $it") }
        }
        scope.cancel()
    }

    /** CARD=1: CS Asian's card, on a phone and in a window. */
    @Test fun card() {
        if (System.getenv("CARD") == null) return
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val platform = DesktopPlatform(File("/tmp/slown"), File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        for ((n, w, h) in listOf(Triple("phone", 402, 874), Triple("small", 360, 780), Triple("low", 800, 380), Triple("wide", 1100, 720))) runComposeUiTest {
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides (n != "phone")) { Box(Modifier.size(w.dp, h.dp).background(Ink.base)) { SupportCard { } } } }
            mainClock.autoAdvance = false; val t = System.currentTimeMillis(); while (System.currentTimeMillis() - t < 4000) { mainClock.advanceTimeByFrame(); Thread.sleep(16) }
            javax.imageio.ImageIO.write(onAllNodes(isRoot())[0].captureToImage().toAwtImage(), "png", File("/tmp/looks/card-$n.png"))
        }
        scope.cancel()
    }

    /** DESKLOOK=1: the first screen, and moving about a home with the arrows. */
    @Test fun looks() {
        if (System.getenv("DESKLOOK") == null) return
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        coil3.SingletonImageLoader.setSafe { c -> coil3.ImageLoader.Builder(c).build() }
        for ((n, dir) in listOf("new" to File("/tmp/sldesk-new").also { it.deleteRecursively() }, "home" to File("/tmp/sldesk"))) {
            val platform = DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
            runBlocking(Dispatchers.Main) { store.start().join() }
            runComposeUiTest {
                setContent { androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(1.4f)) { Box(Modifier.size(1230.dp, 720.dp)) { App(store) } } }
                fun run(ms: Int) { mainClock.autoAdvance = false; val t = System.currentTimeMillis(); while (System.currentTimeMillis() - t < ms) { mainClock.advanceTimeByFrame(); Thread.sleep(16) } }
                fun shot(x: String) = javax.imageio.ImageIO.write(onAllNodes(isRoot())[0].captureToImage().toAwtImage(), "png", File("/tmp/looks/mac-$n-$x.png"))
                fun focused() = onAllNodes(isFocused()).fetchSemanticsNodes().joinToString { it.boundsInRoot.toString() }
                run(9000); shot("0"); println("LOOK $n ${focused()}")
                platform.keyed = true
                for ((k, d) in listOf("down" to androidx.compose.ui.focus.FocusDirection.Down, "down" to androidx.compose.ui.focus.FocusDirection.Down, "right" to androidx.compose.ui.focus.FocusDirection.Right, "left" to androidx.compose.ui.focus.FocusDirection.Left, "left" to androidx.compose.ui.focus.FocusDirection.Left, "down" to androidx.compose.ui.focus.FocusDirection.Down)) { runOnIdle { platform.onArrow?.invoke(d) }; run(500); println("LOOK $n $k ${focused()}") }
                shot("1")
            }
        }
        scope.cancel()
    }
}
