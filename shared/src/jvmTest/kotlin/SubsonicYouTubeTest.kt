package com.cinexdr

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** A music server whose songs are YouTube Music's: named by the server, played from YouTube by this device. */
class SubsonicYouTubeTest {
    private val asked = ArrayList<String>()
    private fun server(type: String, up: Boolean = true): Subsonic {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val p = object : Platform by DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope) {
            override suspend fun musicProbe(stream: MusicStream) = 206
            override suspend fun youTube(id: String, audioOnly: Boolean): YouTubeMedia? = null
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
                asked += url
                val text = when {
                    "/rest/" in url -> if (up) """{"subsonic-response":{"status":"ok","type":"$type"}}""" else error("down")
                    "/player" in url -> """{"playabilityStatus":{"status":"OK"},"streamingData":{"adaptiveFormats":[{"mimeType":"audio/mp4","bitrate":128000,"url":"https://x.googlevideo.com/videoplayback?v=${Regex("\"videoId\":\"([^\"]+)\"").find(body.orEmpty())?.groupValues?.get(1)}"}]}}"""
                    else -> "{}"
                }
                return Answer(200, text.encodeToByteArray())
            }
        }
        return Subsonic(p, "Mine", "https://music.example", "u", "p", "subsonic:1", YouTubeMusic(p))
    }
    private fun song(id: String) = Song(id, "Song", "subsonic:1")

    @Test fun playsFromYouTubeOnThisDevice() = runBlocking<Unit> {
        val s = server("ytmusic-subsonic")
        assertEquals("https://x.googlevideo.com/videoplayback?v=-VT5ynFP32Y", s.stream(song("tr--VT5ynFP32Y")).url)
        assertEquals("https://x.googlevideo.com/videoplayback?v=-VT5ynFP32Y", s.keep(song("tr--VT5ynFP32Y")).url)
        assertEquals(1, asked.count { "/rest/ping" in it }, "The server is asked what it is once")
    }

    @Test fun otherServersPlayAsBefore() = runBlocking<Unit> {
        val s = server("navidrome")
        assertTrue(s.stream(song("tr--VT5ynFP32Y")).url.startsWith("https://music.example/rest/stream?"))
        assertTrue(s.keep(song("abc")).url.startsWith("https://music.example/rest/download?"))
        assertTrue(asked.none { "youtubei" in it })
    }

    @Test fun aServerThatDoesNotAnswerIsStillAskedForItsSound() = runBlocking<Unit> {
        assertTrue(server("ytmusic-subsonic", up = false).stream(song("tr--VT5ynFP32Y")).url.startsWith("https://music.example/rest/stream?"))
    }

    @Test fun radioSongsAreTheServersOwn() = runBlocking<Unit> {
        val s = server("ytmusic-subsonic")
        val r = s.ofYouTube(Song("dQw4w9WgXcQ", "Next", "ytmusic", artistId = "UCx", albumId = "MPREb_x"))
        assertEquals(listOf("tr-dQw4w9WgXcQ", "subsonic:1", "ar-UCx", "al-MPREb_x"), listOf(r.id, r.source, r.artistId, r.albumId))
        assertEquals("dQw4w9WgXcQ", s.onYouTube(r)?.second?.id)
    }
}
