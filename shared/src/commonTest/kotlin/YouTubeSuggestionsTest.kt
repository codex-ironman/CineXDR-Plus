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
}
