package com.cinexdr

import kotlin.test.*
import kotlinx.serialization.json.*

class StremioEpisodesTest {
    private val title = Title("Show", "series|tt123", "stremio/A")
    private val detail = parseMeta("""{"meta":{"runtime":"1h 35m","videos":[
      {"id":"tt123:1:1","title":"Pilot","thumbnail":"https://cdn/1.jpg","rating":"8.2","released":"2026-02-03T00:00:00Z","overview":"Story"},
      {"id":"tt123:2:1","title":"Return","rating":"0","description":"<p>New season</p>"}
    ]}}""", title)!!
    private val show = Json.parseToJsonElement("""{"id":12,"externals":{"imdb":"tt123"},"_embedded":{"episodes":[
      {"season":1,"number":1,"name":"Pilot","rating":{"average":7.3}},
      {"season":2,"number":1,"name":"Return","rating":{"average":6.7},"runtime":47,"image":{"medium":"https://static.tvmaze.com/test.jpg"}}
    ]}}""").jsonObject

    @Test fun readsAddonMetadataAndIgnoresZeroRatings() {
        val first = detail.episodes.first()
        assertEquals(95, detail.minutes)
        assertEquals("2026-02-03", first.aired)
        assertEquals("https://cdn/1.jpg", first.poster)
        assertEquals("New season", detail.episodes.last().plot)
        assertNull(detail.episodes.last().rating)
    }

    @Test fun fillsOnlyMissingFieldsOnMatchingEpisodes() {
        val result = detail.withTvMaze(show)
        assertEquals(detail.episodes.map { it.data }, result.episodes.map { it.data })
        assertEquals(8.2, result.episodes.first().rating)
        assertEquals(6.7, result.episodes.last().rating)
        assertEquals(47, result.episodes.last().minutes)
        assertEquals("https://static.tvmaze.com/test.jpg", result.episodes.last().poster)
        assertEquals(detail, detail.withTvMaze(Json.parseToJsonElement(show.toString().replace("tt123", "tt999")).jsonObject))
        assertNull(detail.withTvMaze(Json.parseToJsonElement(show.toString().replace("Return", "Other")).jsonObject).episodes.last().rating)
    }
}
