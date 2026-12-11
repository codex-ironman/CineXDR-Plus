package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * Aniyomi on a computer, the whole way, unseen: ANIME=<extension's package end> [FIND=<title>] adds Yūzōnō's list,
 * installs it (its .apk made JVM classes in the engine's process), searches, opens a title and plays its first episode
 * in mpv. Live.
 */
@OptIn(ExperimentalTestApi::class)
class AnimeDesktopLive {
    @Test fun plays() {
        val ext = System.getenv("ANIME") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val dir = File("/tmp/sl-anime").apply { deleteRecursively(); mkdirs() }
        val platform = DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        fun <T> main(f: suspend () -> T) = runBlocking(Dispatchers.Main) { f() }
        main { store.start().join() }
        assertTrue(main { store.addRepo("aniyomi://add-repo?url=https%3A%2F%2Fraw.githubusercontent.com%2Fyuzono%2Fanime-repo%2Frepo%2Findex.min.json").await() }, "list: ${store.notice}")
        val repo = store.saved.repos.first { it.anime }
        println("ANIME list ${repo.name} ${repo.url} manga=${repo.manga} anime=${repo.anime} ${repo.plugins.size}")
        val info = repo.plugins.first { it.internalName.endsWith(".$ext") }
        main { store.toggleInstall(info, repo).join() }
        val installed = store.saved.installed.first { it.info.internalName == info.internalName }
        println("ANIME installed ${installed.path} ${installed.sources}")
        val src = store.sources.first { it in installed.sources }
        assertTrue(src.anime)
        val t = try { main { (store.search(src, System.getenv("FIND") ?: "love")?.items ?: error("nothing")).first() } }
            catch (e: EngineError) { println("ANIME stopped by ${e.message}; checks for the person: ${platform.checks}"); scope.cancel(); assertTrue(platform.checks.isNotEmpty(), "no check offered"); return }
        println("ANIME found ${t.name} ${t.type}")
        assertEquals(MangaParts.ANIME, t.type)
        val d = main { store.details(t) }; println("ANIME ${d.title.name} episodes ${d.episodes.size} ${d.episodes.firstOrNull()?.label}")
        val links = main { store.links(t, d.episodes.first().data) }
        println("ANIME links ${links.links.map { it.name + " " + it.type + " " + it.quality + " audio " + it.audio.size }} subtitles ${links.subtitles.size} first ${links.links.firstOrNull()?.url?.take(90)}")
        assertTrue(links.links.isNotEmpty())
        val play = Screen.Play(t, queue(d.episodes, d.episodes[0]), 0, 0, d.background)
        var shown = 0L
        runComposeUiTest {
            setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalWide provides true) { Box(Modifier.size(1240.dp, 780.dp).background(Ink.base)) { PlayerScreen(play, Nav()) } } }
            mainClock.autoAdvance = false
            val from = System.currentTimeMillis()
            for (i in 0 until 900) { mainClock.advanceTimeByFrame(); Thread.sleep(50); val p = platform.shownNow(); if (p?.showing == true && shown == 0L) { shown = System.currentTimeMillis() - from; println("ANIME showing after $shown ms at ${p.positionMs} of ${p.durationMs}, ${p.height}p") }; if (shown > 0 && System.currentTimeMillis() - from > shown + 4000) { println("ANIME audio tracks ${p?.audioTracks?.map { it.label }} at ${p?.positionMs}"); break }; if (p?.failure != null) { println("ANIME failed ${p.failure}"); break } }

            platform.shownNow()?.release()
        }
        scope.cancel()
        assertTrue(shown > 0, "it didn't play")
    }
}
