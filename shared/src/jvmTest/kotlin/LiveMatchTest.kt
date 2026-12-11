package com.cinexdr

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.Test

class LiveMatchTest {
    /** LIVE=1: which real titles a tracker could be told of. */
    @Test fun matched() = runBlocking<Unit> {
        if (System.getenv("LIVE") == null) return@runBlocking
        val scope = CoroutineScope(Dispatchers.Default)
        val d = DesktopPlatform(File("/tmp/lm"), File("/tmp/none"), scope)
        val on = object : Platform by d { override suspend fun read(name: String): String? = null; override suspend fun write(name: String, text: String) {}; override suspend fun secret(name: String) = """{"Trakt":{"token":"x"},"AniList":{"token":"y"}}"""; override suspend fun keepSecret(name: String, text: String?) {}
            override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = if ("graphql" in url && "mediaListEntry" !in body!! && "mutation" !in body) d.send(url, headers - "Authorization", body, method) else { println("MATCH    would send ${url.substringAfter("//").substringBefore('?')} ${body?.take(200)}"); Answer(200, """{"data":{"Media":{"episodes":12,"mediaListEntry":null}}}""".encodeToByteArray()) } }
        val s = Store(on, scope); s.start().join()
        for ((name, type, year) in listOf(Triple("Revenged Love", "AsianDrama", 2025), Triple("The Remarried Empress (2026)", "AsianDrama", 2026), Triple("Squid Game", "AsianDrama", 2021), Triple("庆余年", "AsianDrama", 2019), Triple("全村禁忌遊戲", "Movie", 2014), Triple("獵頭遊戲", "Movie", 2011), Triple("Spider-Man: Homecoming", "Movie", 2017), Triple("Frieren: Beyond Journey's End", "Anime", 2023), Triple("Jujutsu Kaisen Season 2 (Dub)", "Anime", 2023), Triple("Attack on Titan", "Anime", 2013), Triple("One Piece", "Anime", 1999))) {
            val film = type == "Movie"
            val w = s.watchOf(Title(name, "u$name", "x/y", type = type, year = year), null, Episode(null, if (film) null else 1, if (film) null else 3, "d", null, null, null), film)
            println("MATCH $name -> ${w?.ids}")
            if (w != null) { s.trackers.owe("k$name", w, true, 1f); delay(2500) }
        }
    }
}
