package com.cinexdr

import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class MarksTest {
    private fun meant() { Labels.meant = Json.decodeFromString(File("src/commonMain/composeResources/files/labels/meant.json").readText()) }

    @Test fun categories() {
        meant()
        fun icon(label: String) = markOf(label).icon
        assertEquals(Icons.sparkle, icon("Anime")); assertEquals(Icons.sparkle, icon("Popular Japanese anime")); assertEquals(Icons.sparkle, icon("动漫"))
        assertEquals(Icons.clapper, icon("Movies")); assertEquals(Icons.clapper, icon("Hollywood")); assertEquals(Icons.clapper, icon("Latest movies"))
        assertEquals(Icons.tv, icon("Asian Dramas")); assertEquals(Icons.tv, icon("Korean dramas")); assertEquals(Icons.tv, icon("电视剧"))
        assertEquals(Icons.phone, icon("Short dramas")); assertEquals(Icons.mic, icon("Variety shows")); assertEquals(Icons.earth, icon("Documentaries"))
        assertEquals(Icons.heart, icon("Romance")); assertEquals(Icons.heart, icon("Boys' love")); assertEquals(Icons.ghost, icon("Horror"))
        assertEquals(Icons.mask, icon("Crime")); assertEquals(Icons.swords, icon("Action")); assertEquals(Icons.ufo, icon("Sci-fi")); assertEquals(Icons.wand, icon("Fantasy"))
        assertEquals(Icons.fire, icon("Trending")); assertEquals(Icons.star, icon("Top rated")); assertEquals(Icons.clock, icon("Recently updated"))
        assertEquals(Icons.pin, icon("New Zealand")); assertEquals(Icons.pin, icon("South Korea")); assertEquals(Icons.translate, icon("English dub"))
        // What it isn't known to mean: a picture of its own, the same colour each time.
        assertEquals(Icons.tag, icon("Zzyzx")); assertEquals(markOf("Zzyzx").hue, markOf("Zzyzx").hue)
    }

    /** Most of what sources' categories mean finds a picture. */
    @Test fun mostFit() {
        meant()
        val all = Labels.meant.values.toSet()
        val left = all.filter { markOf(it).icon == Icons.tag }
        println("No picture (${left.size} of ${all.size}): $left")
        kotlin.test.assertTrue(left.size < all.size / 5, "$left")
    }
}
