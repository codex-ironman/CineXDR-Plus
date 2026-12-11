package com.cinexdr

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

class TrackerListsTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private class Net(real: Platform) : Platform by real {
        val files = HashMap<String, String>(); val secrets = HashMap<String, String>(); val asked = ArrayList<String>()
        val answers = LinkedHashMap<String, String>()
        override fun now() = 1_800_000_000_000L
        override val version = "1"
        override suspend fun read(name: String) = files[name]; override suspend fun write(name: String, text: String) { files[name] = text }
        override suspend fun secret(name: String) = secrets[name]; override suspend fun keepSecret(name: String, text: String?) { if (text == null) secrets.remove(name) else secrets[name] = text }
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer {
            asked += url + " " + body.orEmpty()
            // The longest key that fits: "watched/shows" before "shows/".
            val hit = answers.entries.filter { it.key in url + " " + body }.maxByOrNull { it.key.length }
            return Answer(if (hit == null) 404 else 200, (hit?.value ?: "").encodeToByteArray())
        }
    }
    private fun net() = Net(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope))
    private suspend fun made(n: Net, vararg on: Tracker): Trackers {
        n.secrets["trackers-$MAIN"] = buildJsonObject { for (t in on) put(t.name, buildJsonObject { put("token", "T") }) }.toString()
        return Trackers(n, scope) { MAIN }.also { it.start() }
    }
    private suspend fun Trackers.pulled(): Map<Tracker, List<Listed>> { lists.pull(true).join(); return lists.all }

    @Test fun times() {
        assertEquals(1796386697000, isoTime("2026-12-04T12:18:17.000Z"))
        assertEquals(1510429882000, isoTime("2017-11-11T19:51:22+00:00"))
        assertEquals(1510429882000 - 8 * 3_600_000, isoTime("2017-11-11T19:51:22+08:00"))
        assertEquals(0, isoTime("yesterday"))
    }

    @Test fun trakt() = runBlocking<Unit> {
        val n = net()
        fun show(trakt: Int, tmdb: Int?, name: String) = """{"title":"$name","year":2026,"ids":{"trakt":$trakt,"tmdb":${tmdb ?: "null"}},"images":{"poster":["media.trakt.tv/shows/$trakt/poster.webp"],"fanart":["media.trakt.tv/shows/$trakt/fanart.webp"]}}"""
        n.answers["sync/playback"] = """[{"progress":59,"paused_at":"2026-12-04T12:18:17.000Z","type":"episode","episode":{"season":1,"number":1,"runtime":45},"show":${show(1, 287496, "The Road to Splendor")}},
            {"progress":10.9,"paused_at":"2026-12-01T00:12:06.000Z","type":"movie","movie":{"title":"Avatar","year":2026,"runtime":100,"ids":{"trakt":9,"tmdb":980431}}}]"""
        n.answers["sync/watched/shows"] = """[{"last_watched_at":"2026-11-30T10:36:00.000Z","show":${show(2, 279246, "The Remarried Empress")}},{"last_watched_at":"2026-11-30T02:51:00.000Z","show":${show(3, null, "Changzhou Never Quits")}},{"last_watched_at":"2026-11-01T00:00:00.000Z","show":${show(4, 5, "Gone")}}]"""
        n.answers["users/hidden/progress_watched"] = """[{"show":{"ids":{"trakt":4}}}]"""
        n.answers["shows/2/progress"] = """{"aired":10,"completed":2,"last_watched_at":"2026-11-30T10:36:00.000Z","next_episode":{"season":1,"number":3,"runtime":55}}"""
        n.answers["shows/3/progress"] = """{"aired":12,"completed":12,"last_watched_at":"2026-11-30T02:51:00.000Z","next_episode":null}"""
        n.answers["sync/watchlist"] = """[{"type":"movie","listed_at":"2026-11-28T15:08:27.000Z","movie":{"title":"Later","ids":{"trakt":7,"tmdb":77}}},{"type":"season","season":{}}]"""
        n.answers["sync/watched/movies"] = """[{"last_watched_at":"2026-12-04T12:13:00.000Z","movie":{"title":"Avengers: Doomsday","ids":{"trakt":8,"tmdb":1003596}}}]"""
        val got = made(n, Tracker.Trakt).pulled().getValue(Tracker.Trakt).associateBy { it.title.name }
        val road = got.getValue("The Road to Splendor")
        assertEquals(Title("The Road to Splendor", "tv/287496", TMDB, "https://media.trakt.tv/shows/1/poster.webp", null, "TvSeries", 2026), road.title)
        assertEquals(OnList.Watching, road.shelf); assertEquals(1 to 1, road.season to road.number); assertEquals(.59f, road.part); assertEquals(45, road.minutes)
        // Shown as Keep watching shows its own: 59% of 45 minutes.
        assertEquals(1_593_000L, road.asProgress().positionMs); assertEquals(2_700_000L, road.asProgress().durationMs); assertEquals("", road.asProgress().data)
        val empress = got.getValue("The Remarried Empress"); assertEquals(OnList.Watching, empress.shelf); assertEquals(1 to 3, empress.season to empress.number); assertNull(empress.part); assertEquals(2 to 10, empress.seen to empress.total)
        // Seen to the end; without a TMDB number it is looked for by name.
        val done = got.getValue("Changzhou Never Quits"); assertEquals(OnList.Completed, done.shelf); assertEquals(TRACKED, done.title.source)
        assertNull(got["Gone"]); assertEquals(OnList.Planning, got.getValue("Later").shelf); assertEquals(OnList.Completed, got.getValue("Avengers: Doomsday").shelf)
        assertEquals("movie/980431", got.getValue("Avatar").title.url); assertEquals(OnList.Watching, got.getValue("Avatar").shelf)
    }

    @Test fun anilist() = runBlocking<Unit> {
        val n = net()
        n.answers["Viewer"] = """{"data":{"Viewer":{"id":42}}}"""
        fun m(id: Int, name: String, more: String) = """{"id":$id,"idMal":${id + 1000},"format":"TV","title":{"english":"$name"},"coverImage":{"large":"c$id"},"seasonYear":2025,$more}"""
        n.answers["MediaListCollection"] = """{"data":{"a":{"lists":[{"entries":[
            {"status":"CURRENT","progress":4,"updatedAt":1796000000,"media":${m(1, "Airing", "\"episodes\":12,\"nextAiringEpisode\":{\"episode\":5}")}},
            {"status":"CURRENT","progress":4,"updatedAt":1795000000,"media":${m(2, "Out", "\"episodes\":12,\"nextAiringEpisode\":null")}},
            {"status":"PLANNING","progress":0,"updatedAt":1,"media":${m(3, "Later", "\"episodes\":null")}}]}]},
            "m":{"lists":[{"entries":[{"status":"REPEATING","progress":30,"updatedAt":1796500000,"media":${m(4, "A manga", "\"chapters\":null")}}]}]}}}"""
        val got = made(n, Tracker.AniList).pulled().getValue(Tracker.AniList).associateBy { it.title.name }
        assertTrue(n.asked.any { "\"u\":42" in it })
        // Episode 5 hasn't aired: nothing to go on to.
        assertNull(got.getValue("Airing").number); assertEquals(5, got.getValue("Out").number); assertEquals("2", got.getValue("Out").title.url); assertEquals(ANILIST, got.getValue("Out").title.source)
        assertEquals(OnList.Planning, got.getValue("Later").shelf)
        val manga = got.getValue("A manga"); assertTrue(manga.manga); assertEquals(OnList.Watching, manga.shelf); assertEquals(31, manga.number); assertEquals(MangaParts.KIND, manga.title.type); assertEquals(TRACKED, manga.title.source)
        assertEquals(1796500000000, manga.at)
    }

    @Test fun mal() = runBlocking<Unit> {
        val n = net()
        n.answers["/animelist"] = """{"data":[{"node":{"id":5,"title":"Kimi","alternative_titles":{"en":"You"},"main_picture":{"large":"p5"},"num_episodes":12,"media_type":"tv","start_season":{"year":2024}},"list_status":{"status":"watching","num_episodes_watched":3,"updated_at":"2026-12-01T00:00:00+00:00"}},
            {"node":{"id":6,"title":"Unknown","num_episodes":0},"list_status":{"status":"completed","num_episodes_watched":0}}],"paging":{}}"""
        n.answers["/mangalist"] = """{"data":[{"node":{"id":7,"title":"Book","num_chapters":0},"list_status":{"status":"plan_to_read","num_chapters_read":0}}],"paging":{}}"""
        n.answers["idMal_in"] = """{"data":{"p0":{"media":[{"id":500,"idMal":5}]}}}"""
        val got = made(n, Tracker.Mal).pulled().getValue(Tracker.Mal).associateBy { it.title.name }
        assertEquals(Title("You", "500", ANILIST, "p5", null, "Anime", 2024), got.getValue("You").title); assertEquals(4, got.getValue("You").number)
        assertEquals("mal/6", got.getValue("Unknown").title.url); assertEquals(OnList.Completed, got.getValue("Unknown").shelf)
        assertTrue(got.getValue("Book").manga); assertEquals(OnList.Planning, got.getValue("Book").shelf)
    }

    @Test fun simkl() = runBlocking<Unit> {
        val n = net()
        n.answers["sync/all-items"] = """{"shows":[{"status":"watching","last_watched_at":"2026-12-02T00:00:00Z","next_to_watch":"S02E04","watched_episodes_count":15,"total_episodes_count":20,"show":{"title":"A show","year":2020,"poster":"ab/cd","ids":{"simkl":1,"tmdb":"11"}}}],
            "anime":[{"status":"hold","anime_type":"tv","next_to_watch":"E7","show":{"title":"An anime","ids":{"simkl":2,"anilist":"22","mal":"33"}}}],
            "movies":[{"status":"plantowatch","movie":{"title":"A film","ids":{"simkl":3,"tmdb":"44"}}}]}"""
        val got = made(n, Tracker.Simkl).pulled().getValue(Tracker.Simkl).associateBy { it.title.name }
        val s = got.getValue("A show"); assertEquals("tv/11", s.title.url); assertEquals(2 to 4, s.season to s.number); assertEquals("https://simkl.in/posters/ab/cd_m.jpg", s.title.poster)
        val a = got.getValue("An anime"); assertEquals(ANILIST, a.title.source); assertEquals(OnList.Paused, a.shelf); assertEquals(null to 7, a.season to a.number)
        assertEquals("movie/44", got.getValue("A film").title.url); assertEquals(OnList.Planning, got.getValue("A film").shelf)
    }

    @Test fun upNext() = runBlocking<Unit> {
        val n = net()
        n.answers["Viewer"] = """{"data":{"Viewer":{"id":1}}}"""
        n.answers["MediaListCollection"] = """{"data":{"a":{"lists":[{"entries":[
            {"status":"CURRENT","progress":1,"updatedAt":1796000000,"media":{"id":1,"title":{"english":"Same Name"},"episodes":12}},
            {"status":"CURRENT","progress":1,"updatedAt":1799500000,"media":{"id":2,"title":{"english":"Mine already"},"episodes":12}},
            {"status":"CURRENT","progress":1,"updatedAt":1000000000,"media":{"id":3,"title":{"english":"Long ago"},"episodes":12}},
            {"status":"COMPLETED","progress":12,"updatedAt":1799000000,"media":{"id":4,"title":{"english":"Done"},"episodes":12}}]}]},"m":{"lists":[]}}}"""
        n.answers["sync/playback"] = """[{"progress":20,"paused_at":"2026-12-04T00:00:00Z","type":"episode","episode":{"season":1,"number":2},"show":{"title":"Same name!","ids":{"trakt":1,"tmdb":2}}}]"""
        for (k in listOf("sync/watched/shows", "users/hidden", "sync/watchlist", "sync/watched/movies")) n.answers[k] = "[]"
        val t = made(n, Tracker.Trakt, Tracker.AniList); t.pulled()
        val since = n.now() - 90 * 24 * 3_600_000L
        val next = t.lists.upNext(listOf(Title("Mine Already", "x", "src")), since)
        // A title once, the newest telling of it; none that is in the app's own; none from long ago, none finished.
        assertEquals(listOf("Same name!"), next.map { it.second.title.name }); assertEquals(Tracker.Trakt, next[0].first)
        t.lists.hide(next[0].first, next[0].second)
        assertEquals(listOf("Same Name"), t.lists.upNext(listOf(Title("Mine Already", "x", "src")), since).map { it.second.title.name })
        // Kept for the next start, and gone with the login.
        val again = Trackers(n, scope) { MAIN }.also { it.start() }
        assertEquals(setOf(Tracker.Trakt, Tracker.AniList), again.lists.all.keys); assertEquals(1, again.lists.hidden.size)
        again.signOut(Tracker.AniList).join(); assertEquals(setOf(Tracker.Trakt), again.lists.all.keys)
    }

    /** Against a real account: LIVE_TRACKERS=<a CineXDR+ data folder holding trackers-main.secret>. Reads only. */
    @Test fun live() = runBlocking<Unit> {
        val dir = System.getenv("LIVE_TRACKERS")?.let(::File) ?: return@runBlocking
        val copy = kotlin.io.path.createTempDirectory("lists").toFile(); File(dir, "trackers-main.secret").copyTo(File(copy, "trackers-main.secret"))
        val p = DesktopPlatform(copy, copy, scope)
        val t = Trackers(p, scope) { MAIN }; t.start(); t.lists.pull(true).join()
        for ((k, l) in t.lists.all) { println("== ${k.label}: ${l.size}"); for (x in l.sortedByDescending { it.at }.take(15)) println("  ${x.shelf} ${x.title.name} [${x.title.key}] ${place(x.season, x.number)} part=${x.part} ${x.seen}/${x.total} poster=${x.title.poster != null}") }
        println("failed: ${t.lists.failed}")
        println("up next: " + t.lists.upNext(emptyList(), p.now() - 90 * 24 * 3_600_000L).map { "${it.first.label}: ${it.second.title.name} ${place(it.second.season, it.second.number)}" })
        assertTrue(t.lists.failed.isEmpty())
    }
}
