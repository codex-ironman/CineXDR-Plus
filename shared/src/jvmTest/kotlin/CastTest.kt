package com.cinexdr

import kotlinx.coroutines.*
import kotlin.test.*

/** One of the cast, chosen: what else that very person was in, as TMDB has it. */
class CastTest {
    private val credits = """{"cast":[
        {"id":1,"media_type":"movie","title":"Small","poster_path":"/a.jpg","vote_count":10},
        {"id":2,"media_type":"tv","name":"Big","poster_path":"/b.jpg","vote_count":900},
        {"id":3,"media_type":"tv","name":"A talk show","poster_path":"/c.jpg","vote_count":5000,"genre_ids":[10767]},
        {"id":4,"media_type":"movie","title":"Awards night","poster_path":"/d.jpg","vote_count":4000,"character":"Himself"},
        {"id":5,"media_type":"movie","title":"No poster","vote_count":3000},
        {"id":2,"media_type":"tv","name":"Big","poster_path":"/b.jpg","vote_count":900}]}"""

    private fun explore(asked: MutableList<String>, answers: Map<String, String>, scope: CoroutineScope): Explore {
        val dir = kotlin.io.path.createTempDirectory("cast").toFile()
        val platform = object : Platform by DesktopPlatform(dir, dir, scope) {
            override suspend fun fetch(url: String): String {
                asked += url
                val path = url.substringAfter("/3").substringBefore('?')
                return answers[path] ?: error("not asked for: $path")
            }
        }
        return Explore(platform, scope) { "k" }
    }
    private fun works(p: Person, show: Boolean, ids: Map<String, String>, answers: Map<String, String>): Pair<Pager, List<String>> {
        // A scope of its own: the platform keeps work of its own going in it.
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
        val pager = explore(asked, answers, scope).worksOf(p, show, ids)
        runBlocking { withTimeout(10_000) { pager.next()!!.join() } }
        scope.cancel()
        return pager to asked.toList()
    }

    @Test fun byTmdbsOwnId() {
        val (pager, asked) = works(Person("Ann Lee", null, null, id = "77"), false, emptyMap(), mapOf("/person/77/combined_credits" to credits))
        // Best known first; not as themselves, nor without a poster, nor twice.
        assertEquals(listOf("tv/2", "movie/1"), pager.items.map { it.url })
        assertFalse(pager.more); assertEquals(1, asked.size)
    }

    @Test fun amongTheTitlesOwnCast() {
        val (pager, asked) = works(Person("Ann Lee", null, null), true, mapOf("imdb" to "tt9"), mapOf(
            "/find/tt9" to """{"movie_results":[],"tv_results":[{"id":40}]}""",
            "/tv/40/aggregate_credits" to """{"cast":[{"id":5,"name":"Bo Chan"},{"id":77,"name":"ANN LEE"}]}""",
            "/person/77/combined_credits" to credits,
        ))
        assertEquals(2, pager.items.size); assertTrue(asked.none { "/search/person" in it })
    }

    /** One seen only as themselves (a documentary about them) is shown there, not with nothing; talk shows still aren't theirs. */
    @Test fun onlyAsThemselves() {
        val (pager, _) = works(Person("Billy Evans", null, null, id = "9"), false, emptyMap(), mapOf("/person/9/combined_credits" to """{"cast":[
            {"id":7,"media_type":"movie","title":"You Can See Everything","poster_path":"/y.jpg","vote_count":20,"character":"Self","genre_ids":[99]},
            {"id":8,"media_type":"tv","name":"Late Night","poster_path":"/l.jpg","vote_count":900,"character":"Self","genre_ids":[10767]}],"crew":[]}"""))
        assertEquals(listOf("movie/7"), pager.items.map { it.url })
    }

    /** Among the title's own cast, a middle name more is still them: the source's "Naomi Todd" is TMDB's "Naomi Joy Todd", not asked for by name. */
    @Test fun aMiddleNameMore() {
        val (pager, asked) = works(Person("Naomi Todd", null, null), false, mapOf("tmdb" to "12"), mapOf(
            "/movie/12/credits" to """{"cast":[{"id":5,"name":"Naomi Ackie"},{"id":1967592,"name":"Naomi Joy Todd"}]}""",
            "/person/1967592/combined_credits" to credits,
        ))
        assertEquals(2, pager.items.size); assertTrue(asked.none { "/search/person" in it })
    }

    @Test fun byNameTheOneWhoActs() {
        val (pager, asked) = works(Person("Kim Min", null, null), false, emptyMap(), mapOf(
            "/search/person" to """{"results":[
                {"id":1,"name":"Kim Mina","known_for_department":"Acting","popularity":90},
                {"id":2,"name":"Kim Min","known_for_department":"Directing","popularity":50},
                {"id":3,"name":"Kim Min","known_for_department":"Acting","popularity":20}]}""",
            "/person/3/combined_credits" to credits,
        ))
        assertEquals(2, pager.items.size); assertTrue(asked.last().contains("/person/3/"))
    }

    @Test fun aCharactersVoice() {
        val (_, asked) = works(Person("Luffy", null, "Voice: Mayumi Tanaka", voice = "Mayumi Tanaka"), true, emptyMap(), mapOf(
            "/search/person" to """{"results":[{"id":9,"name":"Mayumi Tanaka","known_for_department":"Acting"}]}""",
            "/person/9/combined_credits" to credits,
        ))
        assertTrue(asked.first().contains("query=Mayumi%20Tanaka"))
    }

    @Test fun noOneOfThatName() {
        val (pager, _) = works(Person("Nobody Here", null, null), false, emptyMap(), mapOf("/search/person" to """{"results":[{"id":1,"name":"Nobody Hereford"}]}"""))
        assertTrue(pager.items.isEmpty()); assertNotNull(pager.failed); assertFalse(pager.loading)
    }

    @Test fun whoseCastOpens() {
        val dir = kotlin.io.path.createTempDirectory("cast").toFile()
        val scope = CoroutineScope(Dispatchers.Default)
        val e = Explore(DesktopPlatform(dir, dir, scope), scope) { "k" }
        val nav = Nav()
        assertNotNull(e.castOpens(Title("A film", "movie/1", TMDB, type = "Movie"), emptyMap(), nav))
        assertNull(e.castOpens(Title("An anime", "1", ANILIST), emptyMap(), nav))
        assertNull(e.castOpens(Title("A book", "x", "src", type = NovelParts.KIND), emptyMap(), nav))
        scope.cancel()
    }
}
