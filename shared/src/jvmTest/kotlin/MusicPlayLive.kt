package com.cinexdr

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * Music's player on a computer, with real songs: MUSIC=1 ./gradlew :shared:jvmTest --tests '*MusicPlayLive*'
 * Two of Audius's trending songs, the first sought to its last seconds: the second follows by itself, without a gap
 * (mpv's playlist), and the queue moves on; then pause, seek, next and previous; a Mac's Now Playing is told.
 */
class MusicPlayLive {
    @Test fun gapless() {
        if (System.getenv("MUSIC") == null) return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val platform = DesktopPlatform(File("/tmp/sl-music").apply { mkdirs() }, File("/tmp/none"), scope)
        val audius = Audius(platform)
        val songs = runBlocking { audius.home().first().tracks.filter { it.ms in 60_000..600_000 }.take(3) }
        val started = ArrayList<String>()
        val p = MusicPlayer(scope, { platform.audio() }, { audius }, { null }, { started += it.title }, { println("NOTICE $it") })
        fun wait(what: String, ms: Long, ok: () -> Boolean) { val until = System.currentTimeMillis() + ms; while (!ok() && System.currentTimeMillis() < until) Thread.sleep(100); println("$what: ${ok()} at ${p.positionMs} of ${p.durationMs} playing=${p.playing} now=${p.now?.title}"); assertTrue(ok(), what) }
        runBlocking(scope.coroutineContext) { platform.audio()!!.volume(0f); p.play(songs) }
        wait("plays", 25_000) { p.positionMs > 1_500 }
        p.seek(p.durationMs - 4_000)
        wait("followed by itself", 30_000) { p.queue.at == 1 && p.positionMs in 1..6_000 }
        assertEquals(songs.take(2).map { it.title }, started)
        p.pause(); Thread.sleep(1500); val at = p.positionMs; Thread.sleep(1000)
        wait("paused", 2_000) { !p.playing && kotlin.math.abs(p.positionMs - at) < 300 }
        p.resume(); wait("goes on", 5_000) { p.positionMs > at + 500 }
        p.seek(30_000); wait("sought", 10_000) { p.positionMs in 29_000..40_000 }
        p.next(); wait("next", 25_000) { p.queue.at == 2 && p.positionMs > 500 }
        Thread.sleep(4000); p.previous(); wait("back to its start", 10_000) { p.queue.at == 2 && p.positionMs < 3_000 }
        p.previous(); wait("previous", 25_000) { p.queue.at == 1 && p.positionMs > 500 }
        p.repeat(Repeat.One); p.seek(p.durationMs - 3_000)
        wait("repeats one", 30_000) { p.queue.at == 1 && p.positionMs in 1..6_000 }
        p.stop(); Thread.sleep(500); scope.cancel()
    }
}

/** A Mac's Now Playing is told what plays, and gives it back: MUSIC=1 ./gradlew :shared:jvmTest --tests '*MacNowPlayingTest*' */
class MacNowPlayingTest {
    @Test fun told() {
        if (System.getenv("MUSIC") == null || !System.getProperty("os.name").lowercase().contains("mac")) return
        val c = MacControls()
        c.show(NowPlaying("Canals", "Joakim Karud", "Chillhop Essentials", null, 192_000, 12_000, true, false, true, true))
        val objc = com.sun.jna.Native.load("objc", ObjC::class.java); val send = com.sun.jna.Function.getFunction("objc", "objc_msgSend")
        fun msg(o: com.sun.jna.Pointer?, s: String, vararg a: Any?) = send.invokePointer(arrayOf(o, objc.sel_registerName(s), *a))
        val info = msg(msg(objc.objc_getClass("MPNowPlayingInfoCenter"), "defaultCenter"), "nowPlayingInfo")
        val title = msg(msg(info, "objectForKey:", msg(objc.objc_getClass("NSString"), "stringWithUTF8String:", "title")), "UTF8String")?.getString(0)
        val state = send.invokeLong(arrayOf(msg(objc.objc_getClass("MPNowPlayingInfoCenter"), "defaultCenter"), objc.sel_registerName("playbackState")))
        println("NOW PLAYING title=$title state=$state")
        assertEquals("Canals", title); assertEquals(1L, state)
        c.show(null)
    }
}
