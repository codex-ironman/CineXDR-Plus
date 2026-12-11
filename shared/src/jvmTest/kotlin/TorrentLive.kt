package com.cinexdr

import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.Test

class TorrentLive {
    /** MAGNET=<magnet>: how long this computer's TorrServer takes to make it playable, and how soon a player's first ask is then answered. */
    @Test fun opens() {
        val magnet = System.getenv("MAGNET") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        runBlocking {
            val platform = DesktopPlatform(File("/tmp/sltorrent"), File("../engine-desktop/lib").canonicalFile, this)
            val torrents = Torrents(platform, { Keys() }, { true })
            val t = System.currentTimeMillis()
            val watch = launch { var said: String? = null; while (isActive) { if (torrents.doing != said) { said = torrents.doing; println("${System.currentTimeMillis() - t} ms: $said") }; delay(100) } }
            val s = torrents.playable(Stream("T", magnet, 0, TORRENT, emptyMap(), false))
            watch.cancel()
            println("playable after ${System.currentTimeMillis() - t} ms: ${s.url}")
            // As a player asks, with Android's player's wait.
            val p = System.currentTimeMillis()
            val code = withContext(Dispatchers.IO) { OkHttpClient.Builder().readTimeout(8, TimeUnit.SECONDS).build().newCall(Request.Builder().url(s.url).build()).execute().use { it.body.source().request(1); it.code } }
            println("the player's first ask answered $code in ${System.currentTimeMillis() - p} ms")
            torrents.letGo()
            coroutineContext.cancelChildren()
        }
    }
}
