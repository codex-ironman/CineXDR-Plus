package com.cinexdr

import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import java.io.File
import kotlin.test.Test

class SlowStreamTest {
    /** SLOW=<address that never answers>: how long the window's thread is held while it loads and as it is left. */
    @Test fun slow() {
        val url = System.getenv("SLOW") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        runBlocking(Dispatchers.Main) {
            var worst = 0L; var last = System.nanoTime()
            val tick = launch { while (isActive) { delay(20); val n = System.nanoTime(); worst = maxOf(worst, (n - last) / 1_000_000); last = n } }
            fun timed(what: String, f: () -> Unit) { val t = System.nanoTime(); f(); println("$what took ${(System.nanoTime() - t) / 1_000_000} ms") }
            for (type in listOf("M3U8", "VIDEO")) {
                worst = 0
                val p = mpvVideo(OkHttpClient(), File("/tmp/looks/subs"), 0, false)
                timed("$type open") { p.size(1280, 720); p.look(Prefs(volume = 0)); p.open(Stream("a", url + "/" + type, 0, type, emptyMap(), false), emptyList(), 0, false, 0) }
                delay(6000)
                timed("$type pause") { p.pause() }
                timed("$type selectHeight") { p.selectHeight(0) }
                timed("$type release") { p.release() }
                val again = mpvVideo(OkHttpClient(), File("/tmp/looks/subs"), 0, false)
                timed("$type a new player") { again.open(Stream("b", url + "/b" + type, 0, type, emptyMap(), false), emptyList(), 0, false, 0) }
                delay(4000); timed("$type release new") { again.release() }; delay(2000)
                println("$type: window thread held at most $worst ms")
            }
            tick.cancel()
        }
    }
}
