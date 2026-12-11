package com.cinexdr

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Against a real Chromecast or Google TV on this network: CAST_HOST=192.168.0.22 ./gradlew :shared:jvmTest --tests '*CastingLive*'.
 * A short film (Blender's, Mux's HLS copy) plays there from 0:30 through this device's relay, with a SubRip file as subtitles; it is
 * paused, moved, played, and the TV let go. Skipped without CAST_HOST.
 */
class CastingLive {
    /** A computer finds the Chromecasts on its network: CAST_FIND=1. */
    @Test fun findsTheTvs() {
        System.getenv("CAST_FIND") ?: return
        val c = DesktopCaster(CastRelay { okhttp3.OkHttpClient() })
        c.look(true)
        val end = System.currentTimeMillis() + 10_000
        while (c.targets.isEmpty() && System.currentTimeMillis() < end) Thread.sleep(250)
        Thread.sleep(2000)
        println("found: " + c.targets.joinToString { it.name })
        c.look(false)
        assertTrue(c.targets.isNotEmpty())
    }

    @Test fun playsOnTheTv() {
        val host = System.getenv("CAST_HOST") ?: return
        val srt = File.createTempFile("cast", ".srt").apply { writeText("1\n00:00:29,000 --> 00:00:45,000\nCineXDR cast test\n"); deleteOnExit() }
        val p = ChromecastPlayer(CastTarget("live", "TV", CastKind.Chromecast), host, 8009, CastRelay { okhttp3.OkHttpClient() })
        p.about = CastAbout("CineXDR+ cast test", "Big Buck Bunny", null, "English")
        fun waitFor(what: String, ms: Long, ok: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (!ok()) { assertTrue(System.currentTimeMillis() < end, "$what: state ${p.playing} ${p.positionMs} lost=${p.lost} failure=${p.failure}"); Thread.sleep(250) } }
        try {
            p.open(Stream("test", "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8", 0, "M3U8", emptyMap(), false), listOf(Subtitle("English", "file://${srt.path}")), 30_000, false, 0)
            waitFor("playing", 45_000) { p.playing && p.showing }
            println("playing at ${p.positionMs} of ${p.durationMs}, subtitles ${p.subtitleTracks}")
            assertTrue(p.durationMs > 500_000, "duration ${p.durationMs}")
            Thread.sleep(4000)
            assertTrue(p.positionMs in 31_000..45_000, "position ${p.positionMs}")
            p.pause(); Thread.sleep(2500); val held = p.positionMs; Thread.sleep(2000)
            assertTrue(!p.playing && kotlin.math.abs(p.positionMs - held) < 1500, "paused at ${p.positionMs} / $held")
            p.seekTo(120_000); p.toggle()
            waitFor("on from 2:00", 20_000) { p.playing && p.positionMs in 120_000..140_000 }
            println("after seek ${p.positionMs}")
        } finally { p.release(); Thread.sleep(1500) }
        assertTrue(p.failure == null && !p.lost)
    }
}
