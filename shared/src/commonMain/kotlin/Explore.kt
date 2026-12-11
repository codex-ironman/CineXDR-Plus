package com.cinexdr

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.*

/** Titles that aren't a source's: known by TMDB, or AniList for anime and manga. */
const val TMDB = "tmdb"; const val ANILIST = "anilist"
/** Latin letters with accents, and the letters they are written on. */
private val unaccented: Map<Char, String> = listOf(
    "àáâãäåāăą" to "a", "çćĉċč" to "c", "ďđ" to "d", "èéêëēĕėęě" to "e", "ĝğġģ" to "g", "ĥħ" to "h", "ìíîïĩīĭįı" to "i", "ĵ" to "j", "ķ" to "k",
    "ĺļľŀł" to "l", "ñńņňŉ" to "n", "òóôõöøōŏő" to "o", "ŕŗř" to "r", "śŝşšș" to "s", "ţťŧț" to "t", "ùúûüũūŭůűų" to "u", "ŵ" to "w", "ýÿŷ" to "y", "źżž" to "z",
    "ß" to "ss", "æ" to "ae", "œ" to "oe", "þ" to "th", "ð" to "d",
).flatMap { (from, to) -> from.map { it to to } }.toMap()
val Title.explored get() = source == TMDB || source == ANILIST
val Title.isFilm get() = type == "Movie" || type == "AnimeMovie"

/** What Explore shows: films and shows (TMDB's), anime, manga or light novels (AniList's). */
enum class Exploring { Films, Anime, Manga, Novels }
val Prefs.exploring get() = if (exploreManga) Exploring.Manga else if (exploreAnime) Exploring.Anime else Exploring.Films
fun Prefs.exploring(k: Exploring) = copy(exploreAnime = k == Exploring.Anime, exploreManga = k == Exploring.Manga)

@Immutable data class Seek(val genre: String? = null, val year: Int? = null, val rating: Int? = null, val language: String? = null) { val any get() = this != Seek() }
class ExploreRow(val name: String, val pager: Pager)
/** Who one of a title's cast is, as TMDB has it: their picture, what they are known for (TMDB's word), born and died, where they were born, and their story. */
@Immutable class About(val picture: String?, val known: String?, /** As TMDB writes them: "1977-10-11", or a year alone. */ val born: String?, val died: String?, val place: String?, val story: String?,
    /** Their pages: TMDB's and IMDb's, where TMDB knows it. */ val tmdb: String? = null, val imdb: String? = null,
    /** A wide picture of what they are best known for, behind their name. */ val backdrop: String? = null)
/** More than a source tells: every name it goes by, where its trailer is, and how many seasons. */
class Found2(val names: List<String>, val trailer: String?, val seasons: String?, val line: String?)

/** TMDB's numbers for a genre, among films and among shows; none where it has none. */
val genres = linkedMapOf(
    "Action" to (28 to 10759), "Adventure" to (12 to 10759), "Animation" to (16 to 16), "Comedy" to (35 to 35), "Crime" to (80 to 80), "Documentary" to (99 to 99), "Drama" to (18 to 18),
    "Family" to (10751 to 10751), "Fantasy" to (14 to 10765), "History" to (36 to null), "Horror" to (27 to null), "Kids" to (null to 10762), "Music" to (10402 to null), "Mystery" to (9648 to 9648),
    "Reality" to (null to 10764), "Romance" to (10749 to null), "Sci-Fi" to (878 to 10765), "Thriller" to (53 to null), "War" to (10752 to 10768), "Western" to (37 to 37),
)
val animeGenres = listOf("Action", "Adventure", "Comedy", "Drama", "Fantasy", "Horror", "Mahou Shoujo", "Mecha", "Music", "Mystery", "Psychological", "Romance", "Sci-Fi", "Slice of Life", "Sports", "Supernatural", "Thriller")
/** As they were first made in. */
val exploreLanguages = linkedMapOf(
    "en" to "English", "zh" to "Chinese", "cn" to "Cantonese", "ko" to "Korean", "ja" to "Japanese", "hi" to "Hindi", "kn" to "Kannada", "ta" to "Tamil", "te" to "Telugu", "ml" to "Malayalam", "bn" to "Bengali", "mr" to "Marathi", "pa" to "Punjabi",
    "th" to "Thai", "vi" to "Vietnamese", "id" to "Indonesian", "ms" to "Malay", "tl" to "Filipino", "es" to "Spanish", "fr" to "French", "de" to "German", "it" to "Italian", "pt" to "Portuguese", "tr" to "Turkish", "ru" to "Russian", "ar" to "Arabic",
)

private val loose = Json { ignoreUnknownKeys = true }
private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
private fun JsonObject.d(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
private fun JsonObject.i(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
private fun JsonObject.o(k: String) = this[k] as? JsonObject
private fun JsonObject.all(k: String) = (this[k] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
private fun enc(x: String) = x.encodeToByteArray().joinToString("") { b -> val c = (b.toInt() and 0xff).toChar(); if (c.code < 128 && (c.isLetterOrDigit() || c in "-_.~")) c.toString() else "%" + c.code.toString(16).uppercase().padStart(2, '0') }
/** AniList writes its stories with a page's marks. */
fun unmarked(t: String?) = t?.replace(Regex("<[^>]+>"), " ")?.replace("&amp;", "&")?.replace("&quot;", "\"")?.replace("&#039;", "'")?.replace("&mdash;", "—")?.replace("&rsquo;", "’")?.replace(Regex("\\s+"), " ")?.trim()?.ifEmpty { null }

private const val ART = "https://image.tmdb.org/t/p/"

/** One of TMDB's; null for people and what has no name. */
fun tmdbTitle(o: JsonObject, kind: String?): Title? {
    val k = o.s("media_type") ?: kind ?: return null
    if (k != "movie" && k != "tv") return null
    val name = o.s("title") ?: o.s("name") ?: return null
    return Title(name, "$k/${o.i("id") ?: return null}", TMDB, o.s("poster_path")?.let { ART + "w342" + it }, null, if (k == "movie") "Movie" else "TvSeries", (o.s("release_date") ?: o.s("first_air_date"))?.take(4)?.toIntOrNull(), o.d("vote_average")?.takeIf { it > 0 })
}
/** Where an age rating is read first: this device's country, then the US (which TMDB has most of). */
private fun ratingPlaces() = listOfNotNull(deviceCountry()?.uppercase()?.takeIf { it.length == 2 }, "US").distinct()
/** An age rating in TMDB's answer with release_dates (a film) or content_ratings (a show) in it; none where it isn't rated. */
fun tmdbRating(o: JsonObject): String? {
    val films = o.o("release_dates")?.all("results").orEmpty(); val shows = o.o("content_ratings")?.all("results").orEmpty()
    fun ok(r: String?) = r?.takeUnless { it.uppercase() in setOf("NR", "UNRATED", "NOT RATED") }
    for (c in ratingPlaces()) {
        // As it came out in cinemas, else however it came out there.
        films.firstOrNull { it.s("iso_3166_1") == c }?.all("release_dates")?.sortedBy { if (it.i("type") == 3) 0 else 1 }?.firstNotNullOfOrNull { ok(it.s("certification")) }?.let { return it }
        shows.firstOrNull { it.s("iso_3166_1") == c }?.s("rating")?.let(::ok)?.let { return it }
    }
    return null
}
/** Its logo in TMDB's answer with images in it: in English or no language, a picture (TMDB keeps some as SVG drawings, which aren't shown). */
fun tmdbLogo(o: JsonObject): String? = o.o("images")?.all("logos").orEmpty()
    .filter { it.s("file_path")?.endsWith(".png") == true && it.s("iso_639_1").let { l -> l == null || l == "en" } }
    .minByOrNull { if (it.s("iso_639_1") == "en") 0 else 1 }?.s("file_path")?.let { ART + "w500" + it }
private fun animeNames(o: JsonObject) = o.o("title").let { t -> listOf("english", "romaji", "native").mapNotNull { t?.s(it) } }
/** One of AniList's: an anime, or a manga where its type is MANGA. */
fun animeTitle(o: JsonObject): Title? {
    val c = o.o("coverImage"); val manga = o.s("type") == "MANGA"
    return Title(animeNames(o).firstOrNull() ?: return null, "${o.i("id") ?: return null}", ANILIST, c?.s("extraLarge") ?: c?.s("large"), null, if (manga && o.s("format") == "NOVEL") NovelParts.KIND else if (manga) MangaParts.KIND else if (o.s("format") == "MOVIE") "AnimeMovie" else "Anime", (if (manga) null else o.i("seasonYear")) ?: o.o("startDate")?.i("year"), o.d("averageScore")?.let { it / 10 })
}

class Explore(private val platform: Platform, private val scope: CoroutineScope, private val ownKey: () -> String) {
    var rows by mutableStateOf<List<ExploreRow>>(emptyList()); private set
    /** What its banner shows. */
    var lead by mutableStateOf<List<Title>>(emptyList()); private set
    var failed by mutableStateOf<String?>(null); private set
    /** Asking for them now. */
    var busy by mutableStateOf(false); private set
    private var said = ""; private var of: Pair<Exploring, Seek>? = null; private var at = 0L; private var job: Job? = null
    private val more = HashMap<String, Found2>()
    private val key get() = ownKey().ifEmpty { TrackerIds.tmdb }
    val hasKey get() = key.isNotEmpty()

    private suspend fun tmdb(path: String, vararg q: Pair<String, Any?>): JsonObject = withContext(Dispatchers.Default) {
        val text = withTimeout(15_000) { platform.fetch("https://api.themoviedb.org/3$path?api_key=$key" + q.filter { it.second != null }.joinToString("") { "&${it.first}=${enc(it.second.toString())}" }) }
        loose.parseToJsonElement(text).jsonObject
    }
    private suspend fun anilist(query: String): JsonObject = withContext(Dispatchers.Default) {
        val a = withTimeout(15_000) { platform.send("https://graphql.anilist.co", mapOf("Content-Type" to "application/json", "Accept" to "application/json"), buildJsonObject { put("query", query) }.toString()) }
        if (!a.ok) throw EngineError(if (a.code == 429) tr("AniList asks to wait a minute") else tr("AniList isn't reachable"))
        loose.parseToJsonElement(a.text).jsonObject.o("data") ?: throw EngineError(tr("AniList had no answer"))
    }

    /** What a file's name is on TMDB: the best of its search, near the year where one is known. Null without a key or a match. */
    suspend fun lookUp(name: String, year: Int?, show: Boolean): TmdbHit? {
        if (!hasKey || name.isBlank()) return null
        val kind = if (show) "tv" else "movie"
        suspend fun search(y: Int?) = tmdb("/search/$kind", "query" to name, (if (show) "first_air_date_year" else "year") to y, "language" to "en-US").all("results")
        val hits = search(year).ifEmpty { if (year != null) search(null) else emptyList() }
        val plain = name.replace("&", "and").lowercase().filter { it.isLetterOrDigit() }
        // Only the same name, and a year near it where both have one: a wrong picture is worse than none.
        fun yearOf(o: JsonObject) = (o.s("release_date") ?: o.s("first_air_date"))?.take(4)?.toIntOrNull()
        val o = hits.firstOrNull { o -> listOf(o.s("title") ?: o.s("name"), o.s("original_title") ?: o.s("original_name")).any { it.orEmpty().replace("&", "and").lowercase().filter { c -> c.isLetterOrDigit() } == plain } && (year == null || yearOf(o) == null || kotlin.math.abs(yearOf(o)!! - year) <= 1) } ?: return null
        val id = o.i("id") ?: return null
        val imdb = runCatching { tmdb("/$kind/$id/external_ids").s("imdb_id") }.getOrNull()
        val names = (o["genre_ids"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.intOrNull }.mapNotNull { g -> genres.entries.firstOrNull { (if (show) it.value.second else it.value.first) == g }?.key }
        return TmdbHit(id.toString(), o.s("title") ?: o.s("name") ?: name, (o.s("release_date") ?: o.s("first_air_date"))?.take(4)?.toIntOrNull(), o.s("poster_path")?.let { ART + "w342" + it }, o.s("backdrop_path")?.let { ART + "w1280" + it }, o.s("overview"), o.d("vote_average")?.takeIf { it > 0 }, imdb, names)
    }

    /** Fills the page for [kind] and [seek], unless it holds just that and not for long. */
    fun load(kind: Exploring, seek: Seek, again: Boolean = false) {
        val again = again || said != Lang.code; said = Lang.code
        if (!again && of == kind to seek && rows.isNotEmpty() && platform.now() - at < 30 * 60_000) return
        if (!again && of == kind to seek && job?.isActive == true) return
        job?.cancel()
        if (of != kind to seek) { rows = emptyList(); lead = emptyList() }
        of = kind to seek; failed = null
        job = scope.launch {
            busy = true
            try {
                try { when (kind) { Exploring.Films -> films(seek); Exploring.Anime -> anime(seek); Exploring.Manga -> manga(seek); Exploring.Novels -> manga(seek, novels = true) }; at = platform.now() } catch (e: TimeoutCancellationException) { failed = tr("It took too long to answer") } catch (e: CancellationException) { throw e } catch (t: Throwable) { if (rows.isEmpty()) failed = if (t.message?.contains("resolve host") == true) tr("There is no connection") else if (kind == Exploring.Films && t.message == "HTTP 401") tr("TMDB didn't accept your key. See Settings, Services and keys") else t.message ?: tr("Couldn't be reached") }
            } finally { if (job === coroutineContext[Job]) busy = false }
        }
    }
    private class Def(val name: String, val kind: String, val path: String, vararg val q: Pair<String, Any?>)
    private suspend fun films(s: Seek) = coroutineScope {
        if (!hasKey) throw EngineError(tr("Films and shows need a TMDB key: add one in Settings, under Services and keys"))
        val today = platform.today()
        val defs = if (!s.any) listOf(
            Def(tr("Trending films"), "movie", "/trending/movie/week"), Def(tr("Trending shows"), "tv", "/trending/tv/week"), Def(tr("In cinemas"), "movie", "/movie/now_playing"), Def(tr("New episodes today"), "tv", "/tv/airing_today"),
            Def(tr("Popular films"), "movie", "/movie/popular"), Def(tr("Popular shows"), "tv", "/tv/popular"), Def(tr("Coming soon"), "movie", "/movie/upcoming"), Def(tr("Best films"), "movie", "/movie/top_rated"), Def(tr("Best shows"), "tv", "/tv/top_rated"),
        ) else {
            val (movie, tv) = s.genre?.let { genres[it] } ?: (null to null)
            fun of(name: String, kind: String, vararg q: Pair<String, Any?>) = Def(name, kind, "/discover/$kind", "with_genres" to (if (kind == "movie") movie else tv), (if (kind == "movie") "primary_release_year" else "first_air_date_year") to s.year, "vote_average.gte" to s.rating, "with_original_language" to s.language, "vote_count.gte" to (if (s.rating != null) (if (s.language != null && s.language != "en") 20 else 150) else null), *q)
            listOf(
                of(tr("Popular films"), "movie", "sort_by" to "popularity.desc"), of(tr("Popular shows"), "tv", "sort_by" to "popularity.desc"),
                of(tr("New films"), "movie", "sort_by" to "primary_release_date.desc", "primary_release_date.lte" to today, "vote_count.gte" to 3), of(tr("New shows"), "tv", "sort_by" to "first_air_date.desc", "first_air_date.lte" to today, "vote_count.gte" to 3),
                of(tr("Best films"), "movie", "sort_by" to "vote_average.desc", "vote_count.gte" to 100), of(tr("Best shows"), "tv", "sort_by" to "vote_average.desc", "vote_count.gte" to 50),
                // One kind may not have the genre.
            ).filter { s.genre == null || (if (it.kind == "movie") movie else tv) != null }
        }
        suspend fun page(d: Def, n: Int): Page { val q = d.q.associate { it }.toList().toTypedArray(); val o = tmdb(d.path, *q, "page" to n, "language" to "en-US"); return Page(o.all("results").mapNotNull { tmdbTitle(it, d.kind) }.filter { it.poster != null }, n < (o.i("total_pages") ?: 0)) }
        val firsts = defs.map { d -> async { runCatching { page(d, 1) } } }
        val out = ArrayList<ExploreRow>()
        var wrong: Throwable? = null
        for ((i, f) in firsts.withIndex()) {
            val p = f.await().getOrElse { if (it is CancellationException && it !is TimeoutCancellationException) throw it; wrong = it; null } ?: continue
            if (p.items.isEmpty()) continue
            out += ExploreRow(defs[i].name, Pager(scope, p) { n -> page(defs[i], n) })
            rows = out.toList()
            if (out.size <= 2) lead = out.flatMap { it.pager.items.take(if (out.size == 1) 5 else 3) }.let { l -> if (out.size == 1) l else out[0].pager.items.take(3) + out[1].pager.items.take(3) }
        }
        if (out.isEmpty()) wrong?.let { throw it } ?: run { failed = tr("Nothing matches these choices") }
    }
    private val fields = "id type title{romaji english native} coverImage{extraLarge large} bannerImage format averageScore seasonYear startDate{year}"
    private suspend fun anime(s: Seek) {
        val (y, m) = platform.today().split("-").let { it[0].toInt() to it[1].toInt() }
        val seasons = listOf("WINTER", "SPRING", "SUMMER", "FALL"); val now = (m - 1) / 3
        val last = if (now == 0) seasons[3] to y - 1 else seasons[now - 1] to y
        val limit = listOfNotNull(s.genre?.let { "genre:\"$it\"" }, s.rating?.let { "averageScore_greater:${it * 10 - 1}" }).joinToString(",").let { if (it.isEmpty()) "" else ",$it" }
        val year = s.year?.let { ",seasonYear:$it" }.orEmpty()
        val defs = listOfNotNull(
            tr("Trending") to "sort:TRENDING_DESC$year",
            if (s.year == null) tr("Airing now") to "status:RELEASING,sort:POPULARITY_DESC" else null,
            if (s.year == null) tr("Best of this season") to "season:${seasons[now]},seasonYear:$y,sort:SCORE_DESC" else null,
            if (s.year == null) tr("Best of last season") to "season:${last.first},seasonYear:${last.second},sort:SCORE_DESC" else null,
            tr("Popular") to "sort:POPULARITY_DESC$year", tr("Films") to "format:MOVIE,sort:POPULARITY_DESC$year",
            if (s.year == null) tr("Coming soon") to "status:NOT_YET_RELEASED,sort:POPULARITY_DESC" else null,
            tr("Best rated") to "sort:SCORE_DESC$year",
        )
        fun ask(d: Pair<String, String>, n: Int) = "Page(page:$n,perPage:24){pageInfo{hasNextPage} media(type:ANIME,isAdult:false,${d.second}$limit){$fields}}"
        fun page(o: JsonObject?): Page = Page(o?.all("media").orEmpty().mapNotNull { a -> animeTitle(a)?.also { t -> more[t.key] = Found2(animeNames(a), null, null, null) } }, (o?.o("pageInfo")?.get("hasNextPage") as? JsonPrimitive)?.booleanOrNull == true)
        // All in one question: it answers only so many a minute.
        val got = anilist("{" + defs.withIndex().joinToString(" ") { (i, d) -> "r$i:" + ask(d, 1) } + "}")
        rows = defs.mapIndexedNotNull { i, d -> page(got.o("r$i")).takeIf { it.items.isNotEmpty() }?.let { p -> ExploreRow(d.first, Pager(scope, p) { n -> page(anilist("{" + ask(d, n) + "}").o("Page")) }) } }
        lead = rows.firstOrNull()?.pager?.items?.take(6).orEmpty()
        if (rows.isEmpty()) failed = tr("Nothing matches these choices")
    }
    /** AniList's manga: its light novels aside, as they aren't read in a manga reader; or only those ([novels]). A year is the one it began in. */
    private fun mangaLimit(s: Seek, novels: Boolean = false) = listOfNotNull(if (novels) "format:NOVEL" else "format_not:NOVEL", s.genre?.let { "genre:${JsonPrimitive(it)}" }, s.rating?.let { "averageScore_greater:${it * 10 - 1}" }, s.year?.let { "startDate_like:\"$it%\"" }).joinToString("") { ",$it" }
    private suspend fun manga(s: Seek, novels: Boolean = false) {
        val limit = mangaLimit(s, novels)
        val defs = listOfNotNull(
            tr("Trending") to "sort:TRENDING_DESC",
            if (s.year == null) tr("Publishing now") to "status:RELEASING,sort:POPULARITY_DESC" else null,
            tr("Popular") to "sort:POPULARITY_DESC",
            if (novels) tr("From Japan") to "countryOfOrigin:\"JP\",sort:POPULARITY_DESC" else tr("Manhwa") to "countryOfOrigin:\"KR\",sort:POPULARITY_DESC",
            if (novels) tr("From Korea") to "countryOfOrigin:\"KR\",sort:POPULARITY_DESC" else tr("Manhua") to "countryOfOrigin:\"CN\",sort:POPULARITY_DESC",
            if (novels) tr("From China") to "countryOfOrigin:\"CN\",sort:POPULARITY_DESC" else null,
            tr("Best rated") to "sort:SCORE_DESC",
            if (s.year == null) tr("Coming soon") to "status:NOT_YET_RELEASED,sort:POPULARITY_DESC" else null,
        )
        fun ask(d: Pair<String, String>, n: Int) = "Page(page:$n,perPage:24){pageInfo{hasNextPage} media(type:MANGA,isAdult:false,${d.second}$limit){$fields}}"
        fun page(o: JsonObject?): Page = Page(o?.all("media").orEmpty().mapNotNull { a -> animeTitle(a)?.also { t -> more[t.key] = Found2(animeNames(a), null, null, null) } }, (o?.o("pageInfo")?.get("hasNextPage") as? JsonPrimitive)?.booleanOrNull == true)
        val got = anilist("{" + defs.withIndex().joinToString(" ") { (i, d) -> "r$i:" + ask(d, 1) } + "}")
        rows = defs.mapIndexedNotNull { i, d -> page(got.o("r$i")).takeIf { it.items.isNotEmpty() }?.let { p -> ExploreRow(d.first, Pager(scope, p) { n -> page(anilist("{" + ask(d, n) + "}").o("Page")) }) } }
        lead = rows.firstOrNull()?.pager?.items?.take(6).orEmpty()
        if (rows.isEmpty()) failed = tr("Nothing matches these choices")
    }

    /** What TMDB has by the name [query], films and shows together, or only [kind]'s; or AniList, for anime and manga ([what]). Narrowed by [seek]. A page at a time.
     *  A person's name gives what they are known for, as SkyStream Dev's. TMDB's search has no filters: its pages are sifted here, and read on until something is left. */
    suspend fun find(what: Exploring, query: String, seek: Seek = Seek(), kind: String? = null): Pager {
        val anime = what != Exploring.Films
        if (!anime && !hasKey) throw EngineError(tr("Films and shows need a TMDB key: add one in Settings, under Services and keys"))
        if (anime) {
            val manga = what == Exploring.Manga || what == Exploring.Novels
            val limit = if (manga) mangaLimit(seek, what == Exploring.Novels) else listOfNotNull(seek.genre?.let { "genre:${JsonPrimitive(it)}" }, seek.rating?.let { "averageScore_greater:${it * 10 - 1}" }, seek.year?.let { "seasonYear:$it" }).joinToString("") { ",$it" }
            suspend fun page(n: Int): Page {
                val o = anilist("{Page(page:$n,perPage:24){pageInfo{hasNextPage} media(type:${if (manga) "MANGA" else "ANIME"},isAdult:false,search:${JsonPrimitive(query)},sort:SEARCH_MATCH$limit){$fields}}}").o("Page")
                return Page(o?.all("media").orEmpty().mapNotNull { a -> animeTitle(a)?.also { t -> more[t.key] = Found2(animeNames(a), null, null, null) } }, (o?.o("pageInfo")?.get("hasNextPage") as? JsonPrimitive)?.booleanOrNull == true)
            }
            return Pager(scope, page(1), ::page)
        }
        val (movie, tv) = seek.genre?.let { genres[it] } ?: (null to null)
        fun fits(o: JsonObject): Boolean {
            val k = o.s("media_type") ?: return false
            if (k != "movie" && k != "tv" || kind != null && k != kind) return false
            if (seek.genre != null) { val g = if (k == "movie") movie else tv; if (g == null || (o["genre_ids"] as? JsonArray).orEmpty().none { (it as? JsonPrimitive)?.intOrNull == g }) return false }
            if (seek.year != null && (o.s("release_date") ?: o.s("first_air_date"))?.take(4)?.toIntOrNull() != seek.year) return false
            if (seek.rating != null && (o.d("vote_average") ?: 0.0) < seek.rating) return false
            if (seek.language != null && o.s("original_language") != seek.language) return false
            return true
        }
        var next = 1; var last = Int.MAX_VALUE
        suspend fun page(@Suppress("UNUSED_PARAMETER") n: Int): Page {
            val got = ArrayList<Title>()
            // Sifted, a page may keep nothing: up to five are read for one that keeps something.
            repeat(5) {
                if (next > last || got.isNotEmpty()) return@repeat
                val o = tmdb("/search/multi", "query" to query, "page" to next, "include_adult" to false, "language" to "en-US")
                last = o.i("total_pages") ?: 0; next++
                val all = o.all("results").flatMap { r -> if (r.s("media_type") == "person") r.all("known_for").map { k -> if (k.s("media_type") != null) k else JsonObject(k + ("media_type" to JsonPrimitive("movie"))) } else listOf(r) }
                got += all.filter(::fits).mapNotNull { tmdbTitle(it, null) }
            }
            return Page(got.distinctBy { it.url }, next <= last)
        }
        return Pager(scope, page(1), ::page)
    }

    fun about(t: Title): Found2? = more[t.key]
    /** The YouTube trailer TMDB has for its film or show [id]: a trailer before a teaser, before anything else. */
    suspend fun youTubeOf(id: String, film: Boolean): String? {
        if (!hasKey || id.toIntOrNull() == null) return null
        val key = tmdb("/${if (film) "movie" else "tv"}/$id/videos").all("results").filter { it.s("site") == "YouTube" }
            .sortedBy { if (it.s("type") == "Trailer") 0 else if (it.s("type") == "Teaser") 1 else 2 }.firstOrNull()?.s("key") ?: return null
        return "https://www.youtube.com/watch?v=$key"
    }
    /** The YouTube trailer AniList has for an anime, by its AniList or MyAnimeList id. */
    suspend fun animeTrailer(anilist: String?, mal: String?): String? {
        val by = anilist?.toIntOrNull()?.let { "id:$it" } ?: mal?.toIntOrNull()?.let { "idMal:$it" } ?: return null
        val id = anilist("{Media($by,type:ANIME){trailer{id site}}}").o("Media")?.o("trailer")?.takeIf { it.s("site") == "youtube" }?.s("id") ?: return null
        return "https://www.youtube.com/watch?v=$id"
    }
    suspend fun details(t: Title): Details = if (t.source == TMDB) ofTmdb(t) else ofAnime(t)
    private suspend fun ofTmdb(t: Title): Details {
        val kind = t.url.substringBefore('/')
        val o = tmdb("/" + t.url, "language" to "en-US", "append_to_response" to "credits,videos,external_ids,alternative_titles,translations,recommendations,images," + if (kind == "movie") "release_dates" else "content_ratings", "include_image_language" to "en,null")
        val people = o.o("credits")?.all("cast").orEmpty().take(24).mapNotNull { p -> p.s("name")?.let { Person(it, p.s("profile_path")?.let { x -> ART + "w185" + x }, p.s("character"), p.i("id")?.toString()) } }.distinctBy { it.name }
        val own = o.s("title") ?: o.s("name") ?: t.name
        // Its first name, and those it goes by where the sources are from.
        val others = o.o("alternative_titles").let { a -> a?.all("titles").orEmpty() + a?.all("results").orEmpty() }.filter { it.s("iso_3166_1") in setOf("US", "GB", "CN", "TW", "HK", "KR", "JP", "IN", "TH", "SG") }.mapNotNull { it.s("title") }
        val told = o.o("translations")?.all("translations").orEmpty().filter { it.s("iso_639_1") in setOf("zh", "ko", "ja", "en", "hi") }.mapNotNull { it.o("data")?.let { d -> d.s("title") ?: d.s("name") } }
        val video = o.o("videos")?.all("results").orEmpty().filter { it.s("site") == "YouTube" }.sortedBy { if (it.s("type") == "Trailer") 0 else if (it.s("type") == "Teaser") 1 else 2 }.firstOrNull()?.s("key")
        val n = o.i("number_of_seasons"); val e = o.i("number_of_episodes")
        more[t.key] = Found2((listOf(own) + listOfNotNull(o.s("original_title") ?: o.s("original_name")) + told + others).distinct(), video?.let { "https://www.youtube.com/watch?v=$it" }, if (kind == "tv" && n != null) listOfNotNull(if (n == 1) tr("1 season") else tr("{1} seasons", n), e?.let { counted(it, "episode") }).joinToString("  ·  ") else null, o.s("tagline"))
        return Details(
            (tmdbTitle(o, kind) ?: t).copy(poster = o.s("poster_path")?.let { ART + "w342" + it } ?: t.poster), o.s("overview"), o.s("backdrop_path")?.let { ART + (if (platform.lowMemory) "w780" else "w1280") + it },
            o.all("genres").mapNotNull { it.s("name") }, o.i("runtime")?.takeIf { it > 0 } ?: (o["episode_run_time"] as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.intOrNull }, null, emptyList(),
            o.o("recommendations")?.all("results").orEmpty().mapNotNull { tmdbTitle(it, kind) }.filter { it.poster != null }, people, o.s("status"), false, listOfNotNull(o.o("external_ids")?.s("imdb_id")?.let { "imdb" to it }, "tmdb" to t.url.substringAfter('/')).toMap(),
            tmdbRating(o), tmdbLogo(o),
        )
    }
    /**
     * What else [p] was in, as TMDB has it, best known first: one of the cast of a title with [ids] (its "tmdb" and "imdb",
     * where its source says), a show's where [show]. Read as a list a page long.
     */
    fun worksOf(p: Person, show: Boolean, ids: Map<String, String>): Pager = worksOf(idOf(p, show, ids))
    private fun idOf(p: Person, show: Boolean, ids: Map<String, String>) = scope.async(start = CoroutineStart.LAZY) { p.id ?: personOf(p.actor, show, ids) }
    private fun worksOf(who: Deferred<String?>): Pager = Pager(scope, null) { n -> if (n > 1) Page(emptyList(), false) else {
        val id = who.await() ?: throw EngineError(tr("Nothing found"))
        val o = tmdb("/person/$id/combined_credits", "language" to "en-US")
        // As themselves (talk shows, the news, awards) isn't their work; where they acted in nothing, what they made;
        // where they made nothing either (one in a documentary about them), where they were seen as themselves, and all of it last.
        fun talk(c: JsonObject) = (c["genre_ids"] as? JsonArray).orEmpty().any { (it as? JsonPrimitive)?.intOrNull in setOf(10763, 10767) }
        fun self(c: JsonObject) = c.s("character").orEmpty().let { Regex("(?i)\\b(self|himself|herself|themselves)\\b").containsMatchIn(it) }
        val all = o.all("cast").filterNot { talk(it) || self(it) }.ifEmpty { o.all("crew").filterNot { talk(it) } }.ifEmpty { o.all("cast").filterNot { talk(it) } }.ifEmpty { o.all("cast") }
        Page(all.sortedByDescending { it.i("vote_count") ?: 0 }.mapNotNull { tmdbTitle(it, null) }.filter { it.poster != null }.distinctBy { it.url }, false)
    } }
    /** Who [id] is, as TMDB has it: their story in the app's language where TMDB has it told so, else in English. */
    private suspend fun aboutOf(id: String): About {
        val o = tmdb("/person/$id", "language" to "en-US", "append_to_response" to "translations,combined_credits")
        val (lang, place) = when (val c = Lang.code) { "zh" -> "zh" to "CN"; "zh-Hant" -> "zh" to "TW"; "pt" -> "pt" to "BR"; "fil" -> "tl" to null; else -> c to null }
        val told = if (lang == "en") null else o.o("translations")?.all("translations").orEmpty().filter { it.s("iso_639_1") == lang }
            .sortedBy { if (place == null || it.s("iso_3166_1") == place) 0 else 1 }.firstNotNullOfOrNull { it.o("data")?.s("biography")?.takeIf { b -> b.isNotBlank() } }
        return About(o.s("profile_path")?.let { ART + "h632" + it }, o.s("known_for_department"), o.s("birthday")?.takeIf { it.isNotBlank() }, o.s("deathday")?.takeIf { it.isNotBlank() }, o.s("place_of_birth")?.takeIf { it.isNotBlank() },
            (told ?: o.s("biography"))?.trim()?.takeIf { it.isNotEmpty() },
            "https://www.themoviedb.org/person/$id", o.s("imdb_id")?.takeIf { it.startsWith("nm") }?.let { "https://www.imdb.com/name/$it/" },
            backdropOf(o.o("combined_credits")))
    }
    /** The wide picture of the best known of what they acted in (else made, else were seen in); a talk show's isn't theirs. */
    private fun backdropOf(c: JsonObject?): String? {
        if (c == null) return null
        fun talk(x: JsonObject) = (x["genre_ids"] as? JsonArray).orEmpty().any { (it as? JsonPrimitive)?.intOrNull in setOf(10763, 10767) }
        fun self(x: JsonObject) = x.s("character").orEmpty().let { Regex("(?i)\\b(self|himself|herself|themselves)\\b").containsMatchIn(it) }
        fun best(l: List<JsonObject>) = l.filter { it.s("backdrop_path") != null && !talk(it) }.maxByOrNull { it.i("vote_count") ?: 0 }
        // Theirs: near the top of a film's cast, or in a good part of a show; not a voice in one episode of something famous.
        fun lead(x: JsonObject) = (x.i("order")?.let { it <= 4 } ?: false) || (x.i("episode_count") ?: 0) >= 4
        val acted = c.all("cast").filterNot { self(it) }
        val pick = best(acted.filter { lead(it) }) ?: best(acted) ?: best(c.all("crew")) ?: best(c.all("cast")) ?: return null
        return ART + (if (platform.lowMemory) "w780" else "w1280") + pick.s("backdrop_path")
    }
    /** What else one of [of]'s cast was in and who they are, on a page of their own; null where TMDB can't be asked, or the cast are characters or writers. */
    fun castOpens(of: Title, ids: Map<String, String>, nav: Nav): ((Person) -> Unit)? =
        if (!hasKey || of.read || of.source == ANILIST) null else ({ p ->
            val who = idOf(p, !of.isFilm, ids)
            nav.push(Screen.PersonOf(p, worksOf(who)) { who.await()?.let { aboutOf(it) } })
        })
    /** TMDB's id of [name]: as one of the title's own cast there, else the best known of that very name (one who acts before others). */
    private suspend fun personOf(name: String, show: Boolean, ids: Map<String, String>): String? {
        if (!hasKey) return null
        val plain = plainName(name)
        val at = ids["tmdb"]?.toIntOrNull()?.let { (if (show) "tv/" else "movie/") + it } ?: ids["imdb"]?.takeIf { it.startsWith("tt") }?.let { imdb ->
            runCatching { tmdb("/find/$imdb", "external_source" to "imdb_id") }.getOrNull()?.let { f ->
                val films = f.all("movie_results").firstOrNull()?.i("id")?.let { "movie/$it" }; val shows = f.all("tv_results").firstOrNull()?.i("id")?.let { "tv/$it" }
                if (show) shows ?: films else films ?: shows
            }
        }
        if (at != null) runCatching { tmdb("/$at/" + if (at.startsWith("tv")) "aggregate_credits" else "credits") }.getOrNull()?.let { c ->
            // Among the title's own few, a middle name more or less is the same person (the source's "Naomi Todd", TMDB's "Naomi Joy Todd").
            val people = c.all("cast") + c.all("crew")
            (people.firstOrNull { plainName(it.s("name")) == plain || plainName(it.s("original_name")) == plain }
                ?: ends(name)?.let { e -> people.firstOrNull { ends(it.s("name")) == e || ends(it.s("original_name")) == e } })?.i("id")?.let { return it.toString() }
        }
        return named(name)?.i("id")?.toString()
    }
    /** The best known on TMDB of that very name (one who acts before others); null where none has it. */
    private suspend fun named(name: String): JsonObject? {
        val plain = plainName(name)
        if (plain.isEmpty()) return null
        val hits = tmdb("/search/person", "query" to name, "include_adult" to false, "language" to "en-US").all("results")
        // Only that very name: someone else's films are worse than none.
        val order = compareBy<JsonObject> { if (it.s("known_for_department") == "Acting") 0 else 1 }.thenByDescending { it.d("popularity") ?: 0.0 }
        hits.filter { plainName(it.s("name")) == plain || plainName(it.s("original_name")) == plain }.sortedWith(order).firstOrNull()?.let { return it }
        // Else one TMDB found by another of their names (秦天宇 is "Qin Tianyu" there, 王泽轩 "王澤軒"): only where that very name is among them.
        return hits.sortedWith(order).take(3).firstOrNull { h ->
            h.i("id")?.let { id -> runCatching { (tmdb("/person/$id")["also_known_as"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull } }.getOrNull() }.orEmpty().any { plainName(it) == plain }
        }
    }
    private val namedFaces = HashMap<String, Person?>()
    /**
     * [cast] with the pictures TMDB has of each by name alone, for a title TMDB doesn't know (a Chinese short drama): the one
     * its page opens, as [personOf] finds them. The first 16 without one, a few at a time; as it was without a key.
     */
    suspend fun facesByName(cast: List<Person>): List<Person> {
        if (!hasKey) return cast
        val want = cast.filter { it.picture == null }.map { it.actor }.distinct().take(16)
        val gate = Semaphore(4)
        coroutineScope {
            want.filter { it !in namedFaces }.map { n ->
                async { gate.withPermit { n to runCatching { named(n)?.let { o -> o.s("profile_path")?.let { x -> Person(n, ART + "w185" + x, null, o.i("id")?.toString()) } } }.getOrNull() } }
            }.awaitAll().forEach { (n, p) -> namedFaces[n] = p }
        }
        if (namedFaces.size > 400) namedFaces.keys.take(200).toList().forEach { namedFaces.remove(it) }
        return withFaces(cast, want.mapNotNull { namedFaces[it] })
    }
    /** [cast] with the pictures of those of the same name in [theirs], and their role and id where [cast] doesn't say. */
    fun withFaces(cast: List<Person>, theirs: List<Person>): List<Person> {
        val by = theirs.filter { it.picture != null }.associateBy { plainName(it.name) }
        return cast.map { p -> if (p.picture != null) p else by[plainName(p.actor)]?.let { o -> p.copy(picture = o.picture, role = p.role ?: o.role?.ifEmpty { null }, id = p.id ?: o.id) } ?: p }
    }
    /** A name to compare: its letters and digits alone, small and without their accents (the source's "Máiréad" is TMDB's "Mairéad"). */
    /** A name's first and last words, plain: none where it has only one. */
    private fun ends(n: String?): Pair<String, String>? = n.orEmpty().split(Regex("[\\s.\\-]+")).map { plainName(it) }.filter { it.isNotEmpty() }.takeIf { it.size >= 2 }?.let { it.first() to it.last() }
    private fun plainName(n: String?) = n.orEmpty().lowercase().filter { it.isLetterOrDigit() }.map { c -> unaccented[c] ?: c.toString() }.joinToString("")

    private val rated = HashMap<String, Pair<String?, String?>>()
    /**
     * A title's age rating and logo on TMDB, for what its source doesn't say: by its TMDB id (a film's or a show's as [film] says),
     * else its IMDb id. Nulls without a key or where TMDB doesn't know it.
     */
    suspend fun ratingOf(imdb: String?, tmdbId: String?, film: Boolean): Pair<String?, String?> {
        if (!hasKey || imdb == null && tmdbId == null) return null to null
        val key = "$imdb|$tmdbId|$film"
        rated[key]?.let { return it }
        val at = tmdbId?.let { (if (film) "movie/" else "tv/") + it } ?: tmdb("/find/$imdb", "external_source" to "imdb_id").let { f ->
            val films = f.all("movie_results").firstOrNull()?.i("id")?.let { "movie/$it" }; val shows = f.all("tv_results").firstOrNull()?.i("id")?.let { "tv/$it" }
            if (film) films ?: shows else shows ?: films
        }
        val out = if (at == null) null to null else tmdb("/$at", "append_to_response" to "images," + if (at.startsWith("movie")) "release_dates" else "content_ratings", "include_image_language" to "en,null").let { tmdbRating(it) to tmdbLogo(it) }
        return out.also { rated[key] = it }
    }
    private val faces = HashMap<String, List<Person>>()
    /**
     * [cast] with TMDB's pictures, for a source that names them alone (Cinemeta): each one TMDB has in the title's cast by
     * that name gets its picture, and its role and TMDB id where the source didn't say. The title by its TMDB id, else its
     * IMDb id; [cast] as it was without a key, or where TMDB doesn't know it.
     */
    suspend fun facesOf(cast: List<Person>, imdb: String?, tmdbId: String?, film: Boolean): List<Person> {
        if (!hasKey || cast.all { it.picture != null }) return cast
        if (imdb == null && tmdbId == null) return facesByName(cast)
        val key = "$imdb|$tmdbId|$film"
        val theirs = faces[key] ?: run {
            val at = tmdbId?.let { (if (film) "movie/" else "tv/") + it } ?: tmdb("/find/$imdb", "external_source" to "imdb_id").let { f ->
                val films = f.all("movie_results").firstOrNull()?.i("id")?.let { "movie/$it" }; val shows = f.all("tv_results").firstOrNull()?.i("id")?.let { "tv/$it" }
                if (film) films ?: shows else shows ?: films
            }
            // A show's cast of every season, each with the role they played most.
            val c = if (at == null) emptyList() else tmdb("/$at/" + if (at.startsWith("tv")) "aggregate_credits" else "credits", "language" to "en-US").all("cast")
            c.mapNotNull { p -> p.s("name")?.let { Person(it, p.s("profile_path")?.let { x -> ART + "w185" + x }, p.s("character") ?: p.all("roles").firstOrNull()?.s("character"), p.i("id")?.toString()) } }
                .also { faces[key] = it; if (faces.size > 40) faces.remove(faces.keys.first()) }
        }
        // Those the title's cast there lacks (a source's cast of more), by name.
        return withFaces(cast, theirs).let { if (it.any { p -> p.picture == null }) facesByName(it) else it }
    }
    /**
     * The show a title of one season is ("Samurai Jack Season 3", 2002): by the name without its season, the same name on
     * TMDB, and only where TMDB's season [season] began in [year] (a year either way). Null where it isn't that sure.
     */
    suspend fun showOfSeason(name: String, season: Int, year: Int): String? {
        val hit = lookUp(name, null, true) ?: return null
        val began = tmdb("/tv/${hit.tmdb}").all("seasons").firstOrNull { it.i("season_number") == season }?.s("air_date")?.take(4)?.toIntOrNull() ?: return null
        return hit.tmdb.takeIf { kotlin.math.abs(began - year) <= 1 }
    }
    /** The show TMDB knows by an IMDb id; null where it knows none. */
    suspend fun showOfImdb(imdb: String): String? = if (!hasKey) null else tmdb("/find/$imdb", "external_source" to "imdb_id").all("tv_results").firstOrNull()?.i("id")?.toString()

    private val looked = HashMap<String, Map<Pair<Int, Int>, EpisodeLook>>()
    /**
     * A show's episodes on TMDB in [seasons], by season and number: their pictures, and their own names where they have one
     * ("Episode 3" isn't). Twenty seasons are asked for at a time, as TMDB allows.
     */
    suspend fun episodesOf(show: String, seasons: List<Int>): Map<Pair<Int, Int>, EpisodeLook> {
        if (!hasKey || seasons.isEmpty()) return emptyMap()
        val k = show + "/" + seasons.sorted().joinToString(",")
        looked[k]?.let { return it }
        val out = HashMap<Pair<Int, Int>, EpisodeLook>()
        for (part in seasons.distinct().sorted().chunked(20)) {
            val o = tmdb("/tv/$show", "language" to "en-US", "append_to_response" to part.joinToString(",") { "season/$it" })
            for (n in part) for (e in o.o("season/$n")?.all("episodes").orEmpty()) {
                val number = e.i("episode_number") ?: continue
                val name = e.s("name")?.takeUnless { Regex("(?i)^(episode|ep\\.?)\\s*\\d+$").matches(it) }
                out[n to number] = EpisodeLook(name, e.s("still_path")?.let { ART + (if (platform.lowMemory) "w185" else "w300") + it }, e.s("overview"))
            }
        }
        return out.also { looked[k] = it }
    }

    private val animeLooked = HashMap<String, Map<Int, EpisodeLook>>()
    /**
     * An anime's episodes on TMDB, counted as a source counts them: from 1 at its first, as MyAnimeList and AniList have a
     * season (or a part of one) a title. TMDB often runs parts and seasons on under one season of its own, so the show is
     * found by name (with and without "Season 2" and the like) and the place by its first episode: the one aired the day the
     * anime began (a day either way), on from there into the seasons after it. None where no episode aired then: a wrong
     * picture is worse than none. Also by the names a source gives it ([alsoNamed]: Kitsu may have only its Japanese one).
     * When it began and its names are Kitsu's where it has the anime ([known]), else AniList's
     * (which allows few asks a minute). For what Kitsu has no pictures of, which is most of what is new. Throws where it
     * couldn't ask, so that it is asked again.
     */
    suspend fun animeEpisodes(mal: String?, anilist: String?, known: AnimeAbout? = null, alsoNamed: List<String> = emptyList()): Map<Int, EpisodeLook> {
        if (!hasKey) return emptyMap()
        val by = anilist?.toIntOrNull()?.let { "id:$it" } ?: mal?.toIntOrNull()?.let { "idMal:$it" } ?: return emptyMap()
        animeLooked[by]?.let { return it }
        val about = known ?: anilist("{Media($by,type:ANIME){title{english romaji} startDate{year month day} format}}").o("Media")?.let { m ->
            val d = m.o("startDate"); val y = d?.i("year"); val mo = d?.i("month"); val da = d?.i("day")
            if (y == null || mo == null || da == null) null
            else AnimeAbout(y, mo, da, listOfNotNull(m.o("title")?.s("english"), m.o("title")?.s("romaji")), m.s("format") == "MOVIE")
        }
        if (about == null || about.film) return emptyMap<Int, EpisodeLook>().also { animeLooked[by] = it }
        val start = dayOf(about.year, about.month, about.day)
        val names = (about.names + alsoNamed + (about.names + alsoNamed).map(::seasonless)).filter { it.isNotBlank() }.distinct()
        val shows = LinkedHashSet<Int>()
        for (n in names) {
            for (o in tmdb("/search/tv", "query" to n, "language" to "en-US").all("results").take(3))
                if ((o["genre_ids"] as? JsonArray).orEmpty().any { (it as? JsonPrimitive)?.intOrNull == 16 }) o.i("id")?.let { shows += it }
            if (shows.size >= 4) break
        }
        var out = emptyMap<Int, EpisodeLook>()
        for (show in shows.take(4)) { out = fromStart(show, start); if (out.isNotEmpty()) break }
        return out.also { animeLooked[by] = it }
    }
    /** A name without the season or part it says ("Hotel Inhumans 2nd Season", "Blue Box Season 2", "… Part 2"): TMDB has the show by it. */
    private fun seasonless(n: String) = n.replace(Regex("(?i)[\\s:\\-–]*(\\b(season|part|cour)\\s*\\d+|\\b\\d+(st|nd|rd|th)\\s+(season|part|cour)|\\bfinal season)\\b.*$"), "").trim()
    /** [show]'s episodes from the one aired on [start] (a day either way), numbered on from 1; empty where none was. */
    private suspend fun fromStart(show: Int, start: Long): Map<Int, EpisodeLook> {
        val seasons = tmdb("/tv/$show").all("seasons").mapNotNull { s -> s.i("season_number")?.takeIf { it > 0 } }.sorted()
        if (seasons.isEmpty()) return emptyMap()
        val all = ArrayList<Triple<Long?, Int?, EpisodeLook>>()
        for (part in seasons.chunked(20)) {
            val o = tmdb("/tv/$show", "language" to "en-US", "append_to_response" to part.joinToString(",") { "season/$it" })
            for (n in part) for (e in o.o("season/$n")?.all("episodes").orEmpty().sortedBy { it.i("episode_number") ?: 0 }) {
                val aired = e.s("air_date")?.split('-')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 3 }?.let { (y, mo, da) -> dayOf(y, mo, da) }
                val name = e.s("name")?.takeUnless { Regex("(?i)^(episode|ep\\.?)\\s*\\d+$").matches(it) }
                all += Triple(aired, e.i("episode_number"), EpisodeLook(name, e.s("still_path")?.let { ART + (if (platform.lowMemory) "w185" else "w300") + it }, e.s("overview")))
            }
        }
        // The day it began, a day either way; else a season's first episode within a week of it (one put out online first,
        // aired on television days later): a week can't take one season's first for another's.
        fun off(aired: Long?) = aired?.let { kotlin.math.abs(it - start) }
        val first = all.indexOfFirst { (aired) -> (off(aired) ?: 99) <= 1 }.takeIf { it >= 0 }
            ?: all.withIndex().filter { (_, e) -> e.second == 1 && (off(e.first) ?: 99) <= 7 }.minByOrNull { off(it.value.first)!! }?.index ?: return emptyMap()
        return all.drop(first).withIndex().associate { (i, e) -> i + 1 to e.third }
    }
    /** Days since 1970 of a date: enough to tell one day from the next. */
    private fun dayOf(y: Int, m: Int, d: Int): Long {
        val a = (14 - m) / 12; val yy = y + 4800 - a; val mm = m + 12 * a - 3
        return (d + (153 * mm + 2) / 5 + 365L * yy + yy / 4 - yy / 100 + yy / 400 - 32045) - 2440588
    }

    /** An anime's or a manga's, as AniList has it. */
    private suspend fun ofAnime(t: Title): Details {
        val manga = t.read
        val o = anilist("{Media(id:${t.url.toInt()},type:${if (manga) "MANGA" else "ANIME"}){$fields description(asHtml:false) genres duration episodes chapters volumes status synonyms idMal trailer{id site} characters(sort:ROLE,perPage:20){edges{role node{name{full} image{medium}}}} recommendations(sort:RATING_DESC,perPage:15){nodes{mediaRecommendation{$fields}}}}}").o("Media") ?: throw EngineError(tr("It isn't there any more"))
        val names = animeNames(o) + (o["synonyms"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val video = o.o("trailer")?.takeIf { it.s("site") == "youtube" }?.s("id")
        val count = if (manga) o.i("chapters")?.let { counted(it, "chapter") } else o.i("episodes")?.takeIf { o.s("format") != "MOVIE" }?.let { counted(it, "episode") }
        more[t.key] = Found2(names.distinct(), video?.let { "https://www.youtube.com/watch?v=$it" }, count, null)
        return Details(
            animeTitle(o) ?: t, unmarked(o.s("description")), o.s("bannerImage"), (o["genres"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }, o.i("duration"), null, emptyList(),
            o.o("recommendations")?.all("nodes").orEmpty().mapNotNull { it.o("mediaRecommendation") }.mapNotNull { animeTitle(it) },
            o.o("characters")?.all("edges").orEmpty().mapNotNull { e -> val n = e.o("node"); n?.o("name")?.s("full")?.let { Person(it, n.o("image")?.s("medium"), e.s("role")?.lowercase()?.replaceFirstChar { c -> c.uppercase() }) } }.distinctBy { it.name },
            when (o.s("status")) { "FINISHED" -> "Completed"; "RELEASING" -> "Ongoing"; "NOT_YET_RELEASED" -> "Not out yet"; "CANCELLED" -> "Canceled"; else -> null }, false, listOfNotNull("anilist" to t.url, o.i("idMal")?.let { "mal" to "$it" }).toMap(),
        )
    }
}

/** Which sources have a title: asked a few at a time, and taken up again where it was left. */
class Seeker(private val store: Store, val title: Title) {
    var found by mutableStateOf<List<Pair<Source, Title>>>(emptyList()); private set
    var left by mutableIntStateOf(-1); private set
    private val asked = HashSet<String>()
    val done get() = left == 0
    suspend fun run(names: List<String>, year: Int?) = coroutineScope {
        val film = title.isFilm; val novel = title.type == NovelParts.KIND; val manga = title.read && !novel; val anime = !title.read && title.source == ANILIST
        val at = store.order()
        // Anime is looked for in what has it, manga in the manga extensions.
        val all = store.sources.filter { it.hasMainPage || it.addon == null }.filter { s -> val k = kindsOf(s); if (novel) s.novel || "Novels" in k else if (manga) "Manga" in k || s.manga != null && !s.anime else !(s.manga != null && !s.anime) && !s.novel && "Manga" !in k && "Novels" !in k && (k.isEmpty() || if (anime) "Anime" in k else k.any { it != "Live" && it != "Anime" }) }.sortedBy { at[it.id] ?: 999 }
        left = all.count { it.id !in asked }
        val foreignOnes = names.filter { foreign(it) }; val plain = names.filter { !foreign(it) }
        val room = Semaphore(if (store.platform.lowMemory) 2 else 5)
        for (s in all) if (s.id !in asked) launch {
            room.withPermit {
                val ways = (if (s.lang?.startsWith("zh") == true || s.lang?.startsWith("ja") == true || s.lang?.startsWith("ko") == true) foreignOnes.take(2) + plain.take(1) else plain.take(2) + foreignOnes.take(1))
                val hit = try { withTimeout(20_000) { var h: Title? = null; for (n in ways) { h = store.search(s, n)?.items?.firstOrNull { same(names, year, film, it) }; if (h != null) break }; h } } catch (e: TimeoutCancellationException) { null } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                asked += s.id; left--
                if (hit != null) found = (found + (s to hit)).sortedBy { at[it.first.id] ?: 999 }
            }
        }
    }
}

/** An episode as TMDB shows it: its picture, its own name (none where it is only numbered), what happens in it. */
@androidx.compose.runtime.Immutable
class EpisodeLook(val name: String?, val picture: String?, val plot: String?)
