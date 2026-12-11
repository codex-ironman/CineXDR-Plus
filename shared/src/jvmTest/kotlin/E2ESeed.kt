package com.cinexdr

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * Sets up a Mac app's folder for a sync test across devices, and makes the sync code: E2E_HOME=<folder> E2E_LIST=<list address>
 * ./gradlew :shared:jvmTest --tests '*E2ESeed*'. The code goes to <folder>/code.txt; the Mac app is then opened on that folder
 * (JAVA_TOOL_OPTIONS=-Duser.home=<folder>), and the other devices join with the code.
 */
class E2ESeed {
    @Test fun seed() {
        val home = System.getenv("E2E_HOME") ?: return
        val dir = File(home, "Library/Application Support/CineXDR+").apply { mkdirs() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val s = Store(DesktopPlatform(dir, File("/tmp/none"), scope), scope)
        runBlocking(scope.coroutineContext) {
            s.start().join()
            fun song(n: Int, t: String, a: String) = Song("s$n", t, Audius.ID, a, "a$n", ms = 200_000)
            s.music.like(song(1, "Sync test: first liked", "Mac")); s.music.like(song(2, "Sync test: second liked", "Mac"))
            s.music.newList("Made on the Mac", listOf(song(3, "Road one", "Mac"), song(4, "Road two", "Mac"), song(5, "Road three", "Mac")))
            s.music.follow(MusicItem(MusicKind.Artist, "a9", "Artist from the Mac", Audius.ID))
            System.getenv("E2E_LIST")?.let { assertNull(s.music.addList(it)); val l = s.saved.musicLists.single(); s.music.install(l.sources.single(), l) }
            s.addAddon("https://v3-cinemeta.strem.io").await()
            println("SEED   live: " + s.live.add("https://iptv-org.github.io/iptv/countries/sg.m3u", "Singapore (sync test)"))
            assertNull(s.sync.create()); s.sync.run()
            File(home, "code.txt").writeText(s.sync.state.code!!)
            println("SEED   code ${prettyCode(s.sync.state.code!!)} addons=${s.saved.addons.map { it.name }} playlists=${s.saved.playlists.map { it.name }} music=${s.saved.musicPlugins.map { it.info.name }}")
            delay(3000); s.sync.run()
        }
        scope.cancel()
    }
}
