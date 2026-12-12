package com.cinexdr

import kotlin.test.*

class YouTubeSuggestionsTest {
    @Test fun filtersSuggestions() {
        val response = """["odia song",["odia song","Odia Song New","odia song new","  ",42,null,["गीत",1],"third","fourth","fifth","sixth"]]"""
        assertEquals(listOf("Odia Song New", "गीत", "third", "fourth", "fifth"), youtubeSuggestions(response, "odia song"))
    }

    @Test fun ignoresBadResponses() {
        for (response in listOf("", "<html>", "[]", "[null,{}]", "null")) {
            assertTrue(youtubeSuggestions(response, "abc").isEmpty())
        }
    }

    @Test fun encodesQuery() {
        assertTrue(youtubeSuggestionUrl("A & गीत", "hi-IN").endsWith("hl=hi&q=A%20%26%20%E0%A4%97%E0%A5%80%E0%A4%A4"))
    }

    @Test fun matchesCachedPrefixesAndLocalTitles() {
        val cache = SuggestionCache()
        cache.save("ar", listOf("Arijit Singh", "Ariana", "AR Rahman"))
        assertEquals(listOf("Arijit Singh", "Ariana"), cache.matches("ari", emptyList()))
        assertEquals(listOf("Arijit Singh", "Song by Arijit"), cache.matches("arijit", listOf("Song by Arijit", "Arijit Singh")))
        assertTrue(cache.matches("  ", listOf("Song")).isEmpty())
        assertEquals(listOf("गीत नया"), cache.matches("गीत", listOf("गीत", "गीत नया", "गीत नया")))
        assertTrue(cache.exact("AR") != null)
        repeat(32) { cache.save("key$it", listOf("item")) }
        assertTrue(cache.exact("ar") == null)
    }
}
