package com.cinexdr

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.*

/** mpv's player (Mac, Windows, iPhone) with a live channel: broken off while it plays, it is opened again at its edge, as a TV channel carries on. */
class MpvLiveTest {
    /** mpv as far as the player sees it: what it is told to open, and what it says, as the test says it. */
    private class Core : MpvCore {
        val said = LinkedBlockingQueue<MpvCore.Heard>()
        val opened = CopyOnWriteArrayList<String>()
        override fun option(name: String, value: String) {}
        override fun get(name: String): String? = null
        override fun set(name: String, value: String) {}
        override fun command(vararg a: String): Int { if (a.firstOrNull() == "loadfile") opened += a[1]; return 0 }
        override fun start(onPicture: () -> Unit) = true
        override fun startSound() {}
        override fun wait(seconds: Double) = said.poll((seconds * 1000).toLong(), TimeUnit.MILLISECONDS) ?: MpvCore.Heard(0)
        override fun wakeup() {}
        override fun goOn(hook: Long) {}
        override fun fresh() = false
        override fun picture(w: Int, h: Int): org.jetbrains.skia.Image? = null
        override fun stopPictures() {}
        override fun end() {}
    }
    private object Host : MpvHost {
        override val agent = "test"
        override fun now() = System.currentTimeMillis()
        override suspend fun load(url: String, headers: Map<String, String>, most: Int): Pair<String, ByteArray>? = null
        override fun resolve(base: String, url: String) = url
        override fun keep(name: String, text: String) = name
        override fun path(url: String) = url
        override fun local(url: String) = ByteArray(0)
        override fun text(bytes: ByteArray, encoding: String?) = ""
        override fun language(code: String) = code
    }
    private fun until(what: String, ms: Long = 5000, ok: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (!ok()) { assertTrue(System.currentTimeMillis() < end, what); Thread.sleep(20) } }
    /** Opened, begun and showing a picture. */
    private fun playing(type: String): Pair<Core, MpvVideo> {
        val core = Core(); val video = MpvVideo(Host, core, 64, false)
        video.open(Stream("Channel 8", "https://tv.example/ch8", 0, type, emptyMap(), false), emptyList(), 0, false, 0, emptyList())
        until("opened") { core.opened.size == 1 }
        core.said.put(MpvCore.Heard(6)); core.said.put(MpvCore.Heard(21))
        until("showing") { video.showing }
        return core to video
    }

    @Test fun liveCarriesOn() {
        val (core, video) = playing("M3U8")
        try {
            // Its server broke off (an error), then it ran out (an end): opened again each time, the same address, never a failure.
            core.said.put(MpvCore.Heard(7, reason = 4))
            until("opened again after an error") { core.opened.size == 2 }
            assertNull(video.failure); assertFalse(video.ended); assertEquals(core.opened[0], core.opened[1])
            core.said.put(MpvCore.Heard(7, reason = 0))
            until("opened again after an end") { core.opened.size == 3 }
            assertNull(video.failure); assertFalse(video.ended)
        } finally { video.release() }
    }

    /**
     * HLS at an address that doesn't say so (as the iPhone's FFmpeg turns away): mpv reads it as a list of files and fails each in
     * turn. The first failure goes to the relay; mpv is stopped and what it still says is let go until the relay's address is opened.
     */
    @Test fun relayOutlastsTheFailures() {
        val core = Core()
        val video = MpvVideo(Host, core, 64, false) { _, _, _, always -> if (!always) null else { kotlinx.coroutines.delay(600); "http://127.0.0.1:1/w/ch8?u=x" } }
        try {
            video.open(Stream("Channel 8", "https://tv.example/ch8", 0, "M3U8", emptyMap(), false), emptyList(), 0, false, 0, emptyList())
            until("opened") { core.opened.size == 1 }
            // The list read as files: each begins and fails, faster than the relay answers.
            repeat(4) { core.said.put(MpvCore.Heard(6)); core.said.put(MpvCore.Heard(7, reason = 4)) }
            until("the relay's address opened") { core.opened.size == 2 }
            assertNull(video.failure); assertEquals("http://127.0.0.1:1/w/ch8?u=x", core.opened[1])
            core.said.put(MpvCore.Heard(6)); core.said.put(MpvCore.Heard(21))
            until("showing") { video.showing }
            assertNull(video.failure)
        } finally { video.release() }
    }

    @Test fun aRecordingStillFails() {
        val (core, video) = playing("VIDEO")
        try {
            core.said.put(MpvCore.Heard(7, reason = 4))
            until("failed") { video.failure != null }
            assertEquals(Failure.Other, video.failure); assertEquals(1, core.opened.size)
        } finally { video.release() }
    }
}
