package com.cinexdr

import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.math.abs
import androidx.compose.ui.graphics.asSkiaBitmap

class MpvTest {
    /** VIDEO=<address> plays it for a while and leaves the last picture in /tmp/looks. */
    @Test fun plays() {
        val url = System.getenv("VIDEO") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val p = mpvVideo(OkHttpClient(), File("/tmp/looks/subs"), 0, false)
        val srt = File("/tmp/looks/t.srt").apply { writeText("1\n00:00:00,000 --> 00:10:00,000\nHello from a subtitle 中文字幕\n") }
        runBlocking(Dispatchers.Main) {
            p.size(1920, 1080); p.look(Prefs(volume = 0))
            p.open(Stream("a", url, 0, "M3U8", mapOf("X-Test" to "a,b"), false), listOf(Subtitle("English", srt.toURI().toString())), 60_000, false, 0)
            var frames = 0; var last: Any? = null; val t0 = System.currentTimeMillis()
            while (System.currentTimeMillis() - t0 < 12_000) {
                delay(8); if (p.frame !== last) { last = p.frame; frames++ }
                if (!p.showing) continue
                if (frames == 30) p.selectSubtitle("s0")
                if (frames % 60 == 0 && frames > 0) { println("t=${System.currentTimeMillis() - t0} pos=${p.positionMs}/${p.durationMs} ahead=${p.bufferedMs} playing=${p.playing} h=${p.height} heights=${p.heights} subs=${p.subtitleTracks} audio=${p.audioTracks} frames=$frames fail=${p.failure}"); frames++ }
            }
            p.frame?.let { File("/tmp/looks/video.png").writeBytes(it.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes) }
            p.seekTo(300_000); delay(4000); println("after seek ${p.positionMs}")
            assertTrue(p.positionMs > 290_000)
            p.release(); delay(1500)
        }
    }
    /** LIVEVIDEO=<address>: a live channel (as a playlist names it: HLS, perhaps at an address that doesn't say so) shows a picture and plays on. */
    @Test fun live() {
        val url = System.getenv("LIVEVIDEO") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val p = mpvVideo(OkHttpClient(), File("/tmp/looks/subs"), 0, false)
        runBlocking(Dispatchers.Main) {
            p.size(1280, 720); p.look(Prefs(volume = 0))
            p.open(Stream("live", url, 0, "M3U8", emptyMap(), false), emptyList(), 0, false, 0)
            val t0 = System.currentTimeMillis()
            while (!p.showing && p.failure == null && System.currentTimeMillis() - t0 < 25_000) delay(50)
            println("live: showing=${p.showing} failure=${p.failure} after ${System.currentTimeMillis() - t0} ms")
            assertTrue(p.showing, "no picture: ${p.failure}")
            val at = p.positionMs; delay(10_000)
            println("live: ${at} -> ${p.positionMs} ms, failure=${p.failure}")
            assertTrue(p.failure == null && p.positionMs > at + 5_000)
            p.release(); delay(1500)
        }
    }
    /** ASSLOOKS=1: an ASS file's dialogue in the person's style, its placed sign (and the shape behind it) as the file drew it; pictures in /tmp/looks/ass-<mode>.png. */
    @Test fun assLooks() {
        System.getenv("ASSLOOKS") ?: return
        System.getenv("ASSMODE")?.let { System.setProperty("streamlah.assOverride", it) }
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        File("/tmp/looks").mkdirs()
        val video = File("/tmp/looks/grey.mp4")
        if (!video.exists()) ProcessBuilder("ffmpeg", "-y", "-f", "lavfi", "-i", "color=c=0x406080:s=1280x720:d=30", "-c:v", "libx264", "-pix_fmt", "yuv420p", video.path).inheritIO().start().waitFor()
        val ass = File("/tmp/looks/t.ass").apply { writeText("""
            [Script Info]
            ScriptType: v4.00+
            PlayResX: 1920
            PlayResY: 1080

            [V4+ Styles]
            Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
            Style: Default,Comic Sans MS,90,&H0000FFFF,&H000000FF,&H00FF0000,&H00000000,-1,0,0,0,100,100,0,0,1,6,0,2,10,10,40,1
            Style: Sign,Times New Roman,60,&H00202020,&H000000FF,&H00FFFFFF,&H00000000,-1,0,0,0,100,100,0,0,1,2,0,7,10,10,10,1

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:00.00,0:00:30.00,Sign,,0,0,0,,{\pos(700,250)\p1\c&HEEEEEE&}m 0 0 l 520 0 520 120 0 120{\p0}
            Dialogue: 1,0:00:00.00,0:00:30.00,Sign,,0,0,0,,{\pos(720,280)}Melva Labyrinth
            Dialogue: 0,0:00:00.00,0:00:30.00,Default,,0,0,0,,but that's not good enough for me.
        """.trimIndent()) }
        runBlocking(Dispatchers.Main) {
            val p = mpvVideo(OkHttpClient(), File("/tmp/looks/subs"), 0, false)
            p.size(1280, 720); p.look(Prefs(volume = 0))
            p.open(Stream("a", video.toURI().toString(), 0, "MP4", emptyMap(), false), listOf(Subtitle("English", ass.toURI().toString(), kind = "ass")), 2_000, false, 0)
            var shown = 0; val t0 = System.currentTimeMillis()
            while (System.currentTimeMillis() - t0 < 6_000) { delay(50); if (p.showing && p.subtitleTracks.isNotEmpty() && shown++ == 0) p.selectSubtitle(p.subtitleTracks.first().id) }
            p.frame?.let { File("/tmp/looks/ass-${System.getProperty("streamlah.assOverride") ?: "force"}.png").writeBytes(it.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes) }
            p.release(); delay(1500)
        }
    }
    /** PREVIEWS=<address> asks for pictures of other moments while it plays, and leaves them in /tmp/looks. */
    @Test fun previews() {
        val url = System.getenv("PREVIEWS") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val p = mpvVideo(OkHttpClient(), File("/tmp/looks/subs"), 0, false)
        runBlocking(Dispatchers.Main) {
            p.size(1280, 720); p.look(Prefs(volume = 0))
            p.open(Stream("a", url, 0, if (".m3u8" in url) "M3U8" else "VIDEO", emptyMap(), false), emptyList(), 0, false, 0)
            withTimeout(20_000) { while (!p.showing || p.durationMs <= 0) delay(20) }
            for (part in listOf(.2, .5, .8)) {
                val ms = (p.durationMs * part).toLong(); val t0 = System.currentTimeMillis()
                p.preview(ms)
                withTimeout(15_000) { while (p.previewPicture == null || abs(p.previewMs - ms) > 15_000) delay(10) }
                val pic = p.previewPicture!!
                println("preview of $ms: at ${p.previewMs}, ${pic.width}x${pic.height}, in ${System.currentTimeMillis() - t0} ms; playing at ${p.positionMs}")
                File("/tmp/looks/preview-${(part * 100).toInt()}.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(pic.asSkiaBitmap()).encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes)
            }
            // Swept along, as a mouse does: the last asked is the one shown.
            for (i in 0..40) { p.preview(p.durationMs * i / 50); delay(15) }
            val last = p.durationMs * 40 / 50
            withTimeout(15_000) { while (abs(p.previewMs - last) > 15_000) delay(10) }
            println("after a sweep: ${p.previewMs} for $last")
            // Moved steadily along it, as a mouse is: pictures keep coming on the way, each of where the mouse is then.
            val onTheWay = mutableSetOf<Long>(); val t1 = System.currentTimeMillis()
            for (i in 0 until 200) {
                val ms = p.durationMs * i / 200; p.preview(ms); delay(40)
                if (p.previewExact) onTheWay += p.previewMs
            }
            println("moving for ${System.currentTimeMillis() - t1} ms: ${onTheWay.size} pictures of where the mouse was")
            assertTrue(onTheWay.size >= 3, "the same picture all along the way")
            // Rested at each place a while: its own picture.
            val rests = (1..6).map { p.durationMs * (2 * it - 1) / 13 }
            val shown = mutableSetOf<Int>()
            for (ms in rests) {
                p.preview(ms); val t0 = System.currentTimeMillis()
                withTimeout(15_000) { while (!p.previewExact) delay(10) }
                println("rested at $ms: picture at ${p.previewMs} in ${System.currentTimeMillis() - t0} ms")
                shown += p.previewPicture!!.asSkiaBitmap().readPixels()!!.contentHashCode()
            }
            assertTrue(shown.size == rests.size, "the same pictures again and again: ${shown.size} of ${rests.size}")
            // Back to one: there at once.
            p.preview(rests[1]); delay(50); assertTrue(p.previewExact && abs(p.previewMs - rests[1]) <= 15_000, "a place gone back to is made again")
            assertTrue(p.positionMs < p.durationMs * .2, "what plays didn't move")
            p.release(); delay(1500)
        }
    }
    /**
     * STEPS=<file> with pictures that show at once far apart (ffmpeg's `-g 1500` at 25 a second: one a minute):
     * a step of 10 s forward goes there, where the nearest such picture is back where it was.
     */
    @Test fun steps() {
        val url = System.getenv("STEPS") ?: return
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val p = mpvVideo(OkHttpClient(), File("/tmp/looks/subs"), 0, false)
        runBlocking(Dispatchers.Main) {
            p.size(640, 360); p.look(Prefs(volume = 0))
            p.open(Stream("a", url, 0, "VIDEO", emptyMap(), false), emptyList(), 0, false, 0)
            withTimeout(20_000) { while (!p.showing || p.positionMs < 3_000) delay(20) }
            suspend fun settled(): Long { delay(2500); return p.positionMs }
            val from = p.positionMs
            p.seekTo(from + 10_000); val nearest = settled()
            println("the nearest picture: +10 s from $from came to $nearest")
            val before = p.positionMs
            p.seekExactly(before + 10_000); val exact = settled()
            println("exactly: +10 s from $before came to $exact")
            assertTrue(exact - before in 10_000..13_000, "a step of 10 s went from $before to $exact")
            p.release(); delay(1500)
        }
    }
    /** A downloaded subtitle is read where it lies, whatever is in its path. */
    @Test fun localFiles() {
        val d = java.io.File("/tmp/sl test/Application Support").apply { mkdirs() }; val f = java.io.File(d, "text0"); f.writeText("1\n00:00:01,000 --> 00:00:02,000\nHi\n")
        kotlin.test.assertEquals(f.path, fileOf("file://" + f.path).path)
        kotlin.test.assertEquals(f.readText(), String(fileOf("file://" + f.path).readBytes()))
        kotlin.test.assertEquals("C:\\Users\\a b\\text0", fileOf("file://C:\\Users\\a b\\text0").path)
    }
}
