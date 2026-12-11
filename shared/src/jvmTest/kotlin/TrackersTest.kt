package com.cinexdr

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

class TrackersTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private class Net(real: Platform) : Platform by real {
        val files = HashMap<String, String>(); val secrets = HashMap<String, String>(); val sent = ArrayList<String>(); var clock = 10_000_000L; var down = false
        /** Answers by what the address holds. */
        val answers = LinkedHashMap<String, (String) -> Answer>()
        override fun now() = clock
        override val version = "1"
        override suspend fun read(name: String) = files[name]; override suspend fun write(name: String, text: String) { files[name] = text }
        override suspend fun secret(name: String) = secrets[name]; override suspend fun keepSecret(name: String, text: String?) { if (text == null) secrets.remove(name) else secrets[name] = text }
        var back: (String) -> String? = { null }
        override suspend fun signIn(name: String, url: String, back: String) = this.back(url)
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            if (down) throw java.io.IOException("down")
            sent += "${method ?: if (body == null) "GET" else "POST"} ${url.substringBefore("?client_id")} ${headers["Authorization"] ?: "-"} ${body ?: ""}"
            return answers.entries.lastOrNull { it.key in url + " " + body }?.value?.invoke(body.orEmpty()) ?: Answer(200, "{}".encodeToByteArray())
        }
        fun on(key: String, code: Int = 200, text: () -> String) { answers.remove(key); answers[key] = { Answer(code, text().encodeToByteArray()) } }
    }
    private fun net() = Net(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope))
    private suspend fun made(n: Net, vararg on: Tracker, who: String = MAIN): Trackers { n.secrets["trackers-$who"] = buildJsonObject { for (t in on) put(t.name, buildJsonObject { put("token", "T-${t.id}"); put("refresh", "R") }) }.toString(); return Trackers(n, scope) { who }.also { it.start() } }
    private val film = Watch("A film", true, false, 2020, null, null, mapOf("imdb" to "tt1", "tmdb" to "5"))
    private val ep = Watch("A show", false, false, 2020, 2, 7, mapOf("imdb" to "tt2"))
    private val ani = Watch("An anime", false, true, 2020, 1, 5, mapOf("mal" to "10", "anilist" to "20"))
    private fun Net.list(status: String?, at: Int, total: Int?) { on("graphql.anilist.co") { """{"data":{"Media":{"id":20,"idMal":10,"episodes":$total,"mediaListEntry":${if (status == null) "null" else """{"status":"$status","progress":$at}"""}}}}""" } }

    @Test fun trakt() = runBlocking<Unit> {
        val n = net(); val t = made(n, Tracker.Trakt)
        t.now(ep, "start", .1f); t.owe("k1", ep, true, 1f); delay(50)
        assertTrue(n.sent[0].startsWith("POST https://api.trakt.tv/scrobble/start Bearer T-trakt")); assertTrue(""""episode":{"season":2,"number":7}""" in n.sent[0] && """"imdb":"tt2"""" in n.sent[0] && """"progress":10""" in n.sent[0])
        assertTrue("scrobble/stop" in n.sent[1] && """"progress":100""" in n.sent[1]); assertEquals(0, t.waiting)
        // Without a title it can name, nothing is said.
        t.owe("k2", ep.copy(ids = mapOf("mal" to "1")), true, 1f); delay(30); assertEquals(2, n.sent.size); assertEquals(0, t.waiting)
        // Lost on the way, it is told later, and once.
        n.down = true; t.owe("k3", film, true, 1f); delay(30); assertEquals(1, t.waiting); t.owe("k3", film, true, 1f); assertEquals(1, t.waiting)
        n.down = false; t.send(); assertEquals(1, t.waiting); n.clock += 40_000; t.send(); assertEquals(0, t.waiting); assertEquals(3, n.sent.size); assertTrue(""""movie"""" in n.sent[2])
        // A place is worth an hour, what was seen a week.
        n.down = true; t.owe("a", film, false, .5f); t.owe("b", film, true, 1f); delay(30); n.down = false; n.clock += 3_700_000; t.send(); delay(20); assertEquals(4, n.sent.size); assertEquals(0, t.waiting)
        // Kept over a start.
        n.down = true; t.owe("c", film, true, 1f); delay(50); val again = made(n, Tracker.Trakt); assertEquals(1, again.waiting); n.down = false; n.clock += 60_000; again.send(); assertEquals(0, again.waiting)
    }
    @Test fun kinds() = runBlocking<Unit> {
        val n = net(); val t = made(n, Tracker.Trakt, Tracker.AniList); n.list(null, 0, 12)
        val both = ani.copy(ids = ani.ids + ("imdb" to "tt9"))
        suspend fun told(w: Watch): List<String> { n.sent.clear(); t.owe("k${System.nanoTime()}", w, true, 1f); delay(60); assertEquals(0, t.waiting); return listOfNotNull("trakt".takeIf { n.sent.any { "scrobble" in it } }, "anilist".takeIf { n.sent.any { "SaveMedia" in it } }) }
        assertEquals(listOf("trakt", "anilist"), told(both))
        // Anime to AniList and not to Trakt; a source that calls it a series changes nothing.
        t.choose(Tracker.Trakt, Kindof.Anime).join(); assertEquals(listOf("anilist"), told(both)); assertEquals(listOf("anilist"), told(both.copy(anime = false))); assertEquals(listOf("trakt"), told(ep)); assertEquals(listOf("trakt"), told(film))
        // A source's "series" with only an IMDb number: Trakt's genres say it is anime, so Trakt isn't told; a drama still is.
        val shown = ep.copy(ids = mapOf("imdb" to "tt5")); n.on("search/imdb/tt5") { """[{"type":"show","show":{"title":"A show","genres":["anime","action"]}}]""" }; assertEquals(emptyList(), told(shown))
        n.on("search/imdb/tt5") { """[{"type":"show","show":{"title":"A show","genres":["drama"]}}]""" }; assertEquals(emptyList(), told(shown)) // kept: asked once per title
        n.on("search/imdb/tt3") { """[{"type":"show","show":{"title":"Another","genres":["drama"]}}]""" }; assertEquals(listOf("trakt"), told(ep.copy(ids = mapOf("imdb" to "tt3"))))
        // Unsure (Trakt didn't answer): not told yet, kept for later.
        n.on("search/imdb/tt4", 503) { "" }; n.sent.clear(); t.owe("unsure", ep.copy(ids = mapOf("imdb" to "tt4")), true, 1f); delay(60); assertEquals(1, t.waiting); assertTrue(n.sent.none { "scrobble" in it })
        n.on("search/imdb/tt4") { "[]" }; n.clock += 60_000; t.send(); delay(30); assertEquals(0, t.waiting); assertTrue(n.sent.any { "scrobble" in it })
        t.choose(Tracker.Trakt, Kindof.Films).join(); assertEquals(emptyList(), told(film)); t.choose(Tracker.Trakt, Kindof.Films).join(); assertEquals(listOf("trakt"), told(film))
        // Kept over a start, and over a new token.
        assertEquals(setOf(Kindof.Anime), Trackers(n, scope) { MAIN }.also { it.start() }.logins.getValue(Tracker.Trakt).not)
        var first = true; n.answers["scrobble"] = { if (first) { first = false; Answer(401, ByteArray(0)) } else Answer(201, "{}".encodeToByteArray()) }; n.on("auth.trakt.tv/oauth/token") { """{"access_token":"NEW","refresh_token":"R2"}""" }
        told(film); assertEquals("NEW", t.logins.getValue(Tracker.Trakt).token); assertEquals(setOf(Kindof.Anime), t.logins.getValue(Tracker.Trakt).not)
    }
    @Test fun renews() = runBlocking<Unit> {
        val n = net(); val t = made(n, Tracker.Trakt); var first = true
        n.answers["scrobble"] = { if (first) { first = false; Answer(401, ByteArray(0)) } else Answer(201, "{}".encodeToByteArray()) }
        n.on("auth.trakt.tv/oauth/token") { """{"access_token":"NEW","refresh_token":"R2","expires_in":604800}""" }
        t.owe("k", film, true, 1f); delay(50); assertEquals(0, t.waiting); assertTrue(n.sent.last().contains("Bearer NEW")); assertTrue("NEW" in n.secrets["trackers-main"]!! && "R2" in n.secrets["trackers-main"]!!)
        // A bad moment doesn't sign anyone out; a refusal does.
        n.on("scrobble", 401) { "" }; n.on("auth.trakt.tv/oauth/token", 503) { "" }; t.owe("k2", film, true, 1f); delay(50); assertTrue(t.any)
        n.on("auth.trakt.tv/oauth/token", 400) { "{}" }; n.clock += 60_000; t.send(); assertFalse(t.any); assertNull(n.secrets["trackers-main"])
    }
    @Test fun anime() = runBlocking<Unit> {
        val n = net(); val t = made(n, Tracker.AniList)
        suspend fun says(status: String?, at: Int, total: Int?, w: Watch = ani, watched: Boolean = true): String? { n.sent.clear(); n.list(status, at, total); if (watched) t.owe("x${n.sent.hashCode()}${System.nanoTime()}", w, true, 1f) else t.now(w, "start", .1f); delay(40); return n.sent.firstOrNull { "SaveMediaListEntry" in it }?.substringAfter("\"variables\":") }
        assertEquals("""{"mediaId":20,"status":"CURRENT","progress":5}}""", says(null, 0, 12)); assertEquals("""{"mediaId":20,"status":"COMPLETED","progress":5}}""", says("CURRENT", 4, 5)); assertEquals("""{"mediaId":20,"status":"REPEATING","progress":5}}""", says("REPEATING", 2, 12))
        // Never back, never past the end, never over what a person chose.
        assertNull(says("CURRENT", 9, 12)); assertNull(says("COMPLETED", 12, 12)); assertNull(says("CURRENT", 1, 3)); assertNull(says(null, 0, 12, ani.copy(number = 0))); assertNull(says("DROPPED", 2, 12, watched = false)); assertNull(says("COMPLETED", 12, 12, watched = false))
        assertEquals("""{"mediaId":20,"status":"CURRENT"}}""", says("PLANNING", 0, 12, watched = false)); assertEquals("""{"mediaId":20,"status":"COMPLETED"}}""", says("CURRENT", 0, 1, ani.copy(film = true, number = null)))
        // It says no in an answer that looks like yes: told again later.
        n.on("SaveMediaListEntry") { """{"errors":[{"message":"x"}]}""" }; n.list(null, 0, 12); n.on("SaveMediaListEntry") { """{"errors":[{"message":"x"}]}""" }; t.owe("e", ani, true, 1f); delay(40); assertEquals(1, t.waiting)
    }
    @Test fun mal() = runBlocking<Unit> {
        val n = net(); val t = made(n, Tracker.Mal)
        n.on("api.myanimelist.net/v2/anime/10?") { """{"num_episodes":12,"my_list_status":{"status":"watching","num_episodes_watched":4}}""" }
        t.owe("k", ani, true, 1f); delay(50); assertEquals("PATCH https://api.myanimelist.net/v2/anime/10/my_list_status Bearer T-mal status=watching&num_watched_episodes=5", n.sent.last())
        // By its name, where that is beyond doubt; not otherwise.
        fun found(vararg m: String) = n.on("query(\$search") { """{"data":{"Page":{"media":[${m.joinToString(",")}]}}}""" }
        fun m(id: Int, name: String, year: Int, format: String = "TV") = """{"id":$id,"idMal":${id + 100},"format":"$format","seasonYear":$year,"title":{"romaji":"$name"}}"""
        n.on("v2/anime/131?") { """{"num_episodes":0}""" }
        found(m(31, "My Show 2nd Season", 2021), m(32, "My Show", 2020)); n.sent.clear(); t.owe("n", Watch("My Show Season 2 (Dub)", false, true, 2021, 1, 3, emptyMap()), true, 1f); delay(50); assertTrue(n.sent.last().startsWith("PATCH https://api.myanimelist.net/v2/anime/131/"))
        found(m(31, "Same", 2021), m(33, "Same", 2021)); n.sent.clear(); t.owe("o", Watch("Same", false, true, 2021, 1, 3, emptyMap()), true, 1f); delay(50); assertTrue(n.sent.none { "PATCH" in it }); assertEquals(0, t.waiting)
        // AniList can't be asked: it may yet be found.
        n.on("query(\$search", 500) { "" }; t.owe("p", Watch("Other", false, true, 2021, 1, 3, emptyMap()), true, 1f); delay(50); assertEquals(1, t.waiting)
    }
    /** A manga, found by its name (not its light novel), its chapters told to MyAnimeList's manga list and AniList's. */
    @Test fun manga() = runBlocking<Unit> {
        val n = net(); val t = made(n, Tracker.Mal, Tracker.AniList)
        n.on("query(\$search") { """{"data":{"Page":{"media":[{"id":40,"idMal":140,"format":"NOVEL","title":{"romaji":"Overgeared"}},{"id":41,"idMal":141,"format":"MANGA","title":{"romaji":"Overgeared"}}]}}}""" }
        n.on("Media(id:") { """{"data":{"Media":{"chapters":null,"mediaListEntry":{"status":"CURRENT","progress":2}}}}""" }
        n.on("api.myanimelist.net/v2/manga/141?") { """{"num_chapters":0,"my_list_status":{"status":"plan_to_read","num_chapters_read":0}}""" }
        t.owe("m", Watch("Overgeared", false, false, null, null, 3, emptyMap(), manga = true), true, 1f); delay(80)
        assertTrue(n.sent.any { it == "PATCH https://api.myanimelist.net/v2/manga/141/my_list_status Bearer T-mal status=reading&num_chapters_read=3" }, n.sent.joinToString("\n"))
        assertTrue(n.sent.any { "SaveMediaListEntry" in it && "\"mediaId\":41,\"status\":\"CURRENT\",\"progress\":3" in it }, n.sent.joinToString("\n"))
        assertTrue(n.sent.none { "/v2/anime/" in it || "Simkl" in it })
    }
    @Test fun simkl() = runBlocking<Unit> {
        val n = net(); val t = made(n, Tracker.Simkl, Tracker.AniList)
        n.on("/search/id") { """[{"type":"anime","ids":{"simkl":77}}]""" }; n.on("/anime/77") { """{"ids":{"simkl":77,"mal":10,"anilist":20}}""" }; n.list(null, 0, 12)
        // The show's number is its first season's: a second season's episode isn't written to AniList by it.
        t.owe("k", ep.copy(anime = false), true, 1f); delay(80); assertTrue(n.sent.any { "sync/history" in it && """"simkl":"77"""" in it && """"number":7""" in it }); assertTrue(n.sent.none { "SaveMediaListEntry" in it }); assertEquals(0, t.waiting)
        n.sent.clear(); t.owe("l", ep.copy(title = "Another", season = 1), true, 1f); delay(80); assertTrue(n.sent.any { "SaveMediaListEntry" in it })
    }
    @Test fun signsIn() = runBlocking<Unit> {
        val n = net(); val t = Trackers(n, scope) { "p1" }; t.start()
        n.on("oauth/device/code") { """{"device_code":"D","user_code":"ABCD1234","verification_url":"https://trakt.tv/activate","interval":0,"expires_in":600}""" }; var asked = 0
        n.answers["oauth/device/token"] = { if (asked++ < 2) Answer(400, ByteArray(0)) else Answer(200, """{"access_token":"A","refresh_token":"B","expires_in":604800,"created_at":10000}""".encodeToByteArray()) }
        var seen: Invite? = null; assertNull(t.byCode(Tracker.Trakt) { seen = it }); assertEquals("ABCD1234", seen!!.code); assertTrue(Tracker.Trakt in t.logins); assertNull(n.secrets["trackers-main"]); assertNotNull(n.secrets["trackers-p1"])
        n.on("oauth2/device") { """{"device_code":"D","user_code":"XY12","verification_uri":"https://simkl.com/pin","interval":0}""" }; n.on("oauth2/token", 400) { """{"error":"access_denied"}""" }; assertEquals("It was declined there", t.byCode(Tracker.Simkl) {})
        n.back = { "http://localhost/#access_token=TOK&token_type=Bearer&expires_in=31536000" }; assertNull(t.byPage(Tracker.AniList)); assertEquals("TOK", t.logins[Tracker.AniList]!!.token)
        n.on("oauth2/token") { """{"access_token":"M","refresh_token":"N","expires_in":2678400}""" }
        n.back = { u -> "http://localhost/?code=C&state=" + u.substringAfter("state=") }; assertNull(t.byPage(Tracker.Mal)); assertTrue(n.sent.last().contains("code=C") && n.sent.last().contains("code_verifier="))
        // An answer meant for another sign-in, and a page that was left.
        n.back = { "http://localhost/?code=C&state=x" }; assertNotNull(t.byPage(Tracker.Mal)); n.back = { null }; assertEquals("Not signed in", t.byPage(Tracker.AniList))
        t.signOut(Tracker.Mal).join(); assertFalse(Tracker.Mal in t.logins)
        // Another profile has its own.
        val other = Trackers(n, scope) { MAIN }; other.start(); assertFalse(other.any)
    }
    @Test fun sitting() = runBlocking<Unit> {
        val n = net(); val t = made(n, Tracker.Trakt)
        fun did() = n.sent.map { it.substringAfter("scrobble/").substringBefore(' ') }
        val a = Viewing(t, scope, "a") { film }; a.playing(0, 1000); a.playing(950, 1000); a.playing(100, 100_000); repeat(4) { a.playing(50_000L + it, 100_000) }; a.paused(); a.paused(); a.playing(60_000, 100_000); a.finish(); a.finish(); delay(60)
        assertEquals(listOf("start", "pause", "start", "stop"), did())
        n.sent.clear(); val b = Viewing(t, scope, "b") { film }; repeat(5) { b.playing(95_000L + it, 100_000) }; b.paused(); b.finish(); delay(60); assertEquals(listOf("start", "stop"), did()); assertTrue(""""progress":100""" in n.sent.last())
        n.sent.clear(); Viewing(t, scope, "c") { film }.finish(); val d = Viewing(t, scope, "d") { null }; d.playing(10, 100); d.finish(); delay(40); assertTrue(n.sent.isEmpty())
    }
}
