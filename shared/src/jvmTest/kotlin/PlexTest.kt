package com.cinexdr

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** Plex's answers, as its API documents them, read into rows, a show's episodes and a film's file: no server needed. */
class PlexTest {
    private val asked = ArrayList<String>()
    private fun platform(): Platform {
        val scope = CoroutineScope(Dispatchers.Default)
        val real = DesktopPlatform(File("/tmp/sl-plex"), File("/tmp/none"), scope)
        return object : Platform by real {
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
                asked += "$method $url ${headers["X-Plex-Token"]}"
                val path = url.substringAfter("32400")
                val text = when {
                    path.startsWith("/library/recentlyAdded") -> """{"MediaContainer":{"Metadata":[{"type":"movie","ratingKey":"11","title":"Big Test","year":2019,"thumb":"/library/metadata/11/thumb/1","audienceRating":7.5},{"type":"episode","ratingKey":"31","grandparentRatingKey":"20","grandparentTitle":"Test Show","grandparentThumb":"/library/metadata/20/thumb/2"}]}}"""
                    path.startsWith("/library/sections/1/all") -> """{"MediaContainer":{"totalSize":1,"Metadata":[{"type":"movie","ratingKey":"11","title":"Big Test","year":2019}]}}"""
                    path.startsWith("/library/sections/2/all") -> """{"MediaContainer":{"totalSize":45,"Metadata":[{"type":"show","ratingKey":"20","title":"Test Show","year":2024}]}}"""
                    path.startsWith("/library/sections") -> """{"MediaContainer":{"Directory":[{"key":"1","type":"movie","title":"Films"},{"key":"2","type":"show","title":"TV"},{"key":"3","type":"artist","title":"Music"}]}}"""
                    path == "/library/metadata/20" -> """{"MediaContainer":{"Metadata":[{"type":"show","ratingKey":"20","title":"Test Show","summary":"A show.","art":"/library/metadata/20/art/3","Genre":[{"tag":"Drama"}],"Guid":[{"id":"imdb://tt1234567"},{"id":"tmdb://99"}]}]}}"""
                    path == "/library/metadata/20/allLeaves" -> """{"MediaContainer":{"Metadata":[{"ratingKey":"31","title":"Pilot","parentIndex":1,"index":1},{"ratingKey":"32","title":"Two","parentIndex":1,"index":2}]}}"""
                    path == "/library/metadata/11" -> """{"MediaContainer":{"Metadata":[{"type":"movie","ratingKey":"11","title":"Big Test","year":2019,"viewOffset":65000,"duration":5400000,"Media":[{"videoResolution":"1080","height":1080,"container":"mkv","Part":[{"key":"/library/parts/5/123/file.mkv","Stream":[{"streamType":3,"key":"/library/streams/77","codec":"srt","displayTitle":"English (SRT External)"}]}]}]}]}}"""
                    path.startsWith("/hubs/search") -> """{"MediaContainer":{"Hub":[{"type":"movie","Metadata":[{"type":"movie","ratingKey":"11","title":"Big Test","year":2019}]}]}}"""
                    else -> "{}"
                }
                return Answer(200, text.encodeToByteArray())
            }
        }
    }
    @Test fun reads() = runBlocking {
        val s = MediaServer("plex-abc", ServerKind.Plex, "Home Plex", "http://192.168.1.5:32400", "", "abc")
        val shelf = PlexShelf(platform(), s, "TOKEN", "dev")
        val rows = shelf.rows()
        assertEquals(listOf("Recently added", "Films", "TV"), rows.map { it.name })
        assertEquals(listOf("Big Test", "Test Show"), rows[0].items.map { it.name })
        assertTrue(rows[2].more)
        val poster = rows[0].items[0].poster!!
        assertFalse("TOKEN" in poster, poster)
        assertEquals("http://192.168.1.5:32400/photo/:/transcode?width=400&height=600&minSize=1&upscale=1&url=%2Flibrary%2Fmetadata%2F11%2Fthumb%2F1&X-Plex-Token=TOKEN", PlexPictures.address(poster))
        val show = shelf.details(rows[2].items[0])
        assertEquals(listOf("tt1234567", "99"), listOf(show.ids["imdb"], show.ids["tmdb"]))
        assertEquals(listOf(1 to 1, 1 to 2), show.episodes.map { it.season to it.number })
        val film = shelf.details(rows[1].items[0]); assertEquals("11", film.movieData); assertEquals(90, film.minutes)
        val st = shelf.streams("11")
        assertEquals("http://192.168.1.5:32400/library/parts/5/123/file.mkv", st.links.single().url); assertEquals(1080, st.links[0].quality); assertEquals("TOKEN", st.links[0].headers["X-Plex-Token"])
        assertEquals("http://192.168.1.5:32400/library/streams/77", st.subtitles.single().url); assertEquals(65000, st.resumeMs)
        assertEquals(listOf("Big Test"), shelf.search("big").map { it.name })
        shelf.played("11", 120_000, 5_400_000); shelf.played("11", 5_400_000, 5_400_000)
        assertTrue(asked.any { it.startsWith("PUT http://192.168.1.5:32400/:/progress?identifier=com.plexapp.plugins.library&key=11&time=120000&state=stopped") }, "$asked")
        assertTrue(asked.any { it.startsWith("GET http://192.168.1.5:32400/:/scrobble?identifier=com.plexapp.plugins.library&key=11") }, "$asked")
    }
}
