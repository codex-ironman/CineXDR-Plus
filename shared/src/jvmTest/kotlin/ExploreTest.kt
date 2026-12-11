package com.cinexdr

import kotlinx.serialization.json.*
import kotlin.test.*

class ExploreTest {
    private fun o(s: String) = Json.parseToJsonElement(s).jsonObject
    @Test fun titles() {
        val a = tmdbTitle(o("""{"id":7,"title":"A film","release_date":"2026-01-02","poster_path":"/p.jpg","vote_average":6.4}"""), "movie")!!
        assertEquals("movie/7", a.url); assertEquals(2026, a.year); assertTrue(a.isFilm); assertTrue(a.explored); assertTrue(a.poster!!.endsWith("w342/p.jpg"))
        assertEquals("tv/8", tmdbTitle(o("""{"id":8,"media_type":"tv","name":"A show","first_air_date":"","vote_average":0}"""), null)!!.let { assertNull(it.year); assertNull(it.score); it.url })
        assertNull(tmdbTitle(o("""{"id":9,"media_type":"person","name":"Someone"}"""), null))
        val b = animeTitle(o("""{"id":1,"title":{"english":null,"romaji":"Fune","native":"船"},"coverImage":{"large":"c"},"format":"TV","averageScore":78,"startDate":{"year":2025}}"""))!!
        assertEquals("Fune", b.name); assertEquals(7.8, b.score); assertEquals(2025, b.year); assertFalse(b.isFilm)
        // A manga is read, from the year it began; an anime isn't.
        val m = animeTitle(o("""{"id":105398,"type":"MANGA","title":{"english":"Solo Leveling","romaji":"Na Honjaman Level Up"},"coverImage":{"extraLarge":"x"},"format":"MANGA","averageScore":84,"seasonYear":null,"startDate":{"year":2018}}"""))!!
        assertEquals("Solo Leveling", m.name); assertEquals(2018, m.year); assertTrue(m.read); assertTrue(m.explored); assertFalse(m.isFilm); assertFalse(b.read)
        assertEquals(Exploring.Manga, Prefs().exploring(Exploring.Manga).exploring); assertEquals(Exploring.Anime, Prefs().exploring(Exploring.Anime).exploring); assertEquals(Exploring.Films, Prefs().exploring)
        assertEquals("One & two", unmarked("One<br><br> &amp; <i>two</i>"))
    }
}
