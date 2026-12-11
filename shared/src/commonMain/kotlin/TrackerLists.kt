package com.cinexdr

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** Where a title stands on a person's list there. */
enum class OnList(val word: String) {
    Watching("Watching"), Planning("Plan to watch"), Paused("On hold"), Completed("Completed"), Dropped("Dropped");
    fun label(manga: Boolean) = if (manga && this == Watching) tr("Reading") else if (manga && this == Planning) tr("Plan to read") else tr(word)
}
/** A title on a tracker's list. [number]: the episode or chapter next, if there is one to go on to; [part]: how far into it, where it was stopped there. */
@Serializable data class Listed(val title: Title, val shelf: OnList, val manga: Boolean = false, val season: Int? = null, val number: Int? = null,
    val seen: Int? = null, val total: Int? = null, val part: Float? = null, val minutes: Int? = null, val at: Long = 0, val art: String? = null) {
    /** As Keep watching shows one: no source yet, so nothing to play straight away. */
    fun asProgress(): Progress {
        val length = if (part == null) 0L else (minutes ?: 0).takeIf { it > 0 }?.let { it * 60_000L } ?: 100_000L
        return Progress(title, "", null, kotlin.math.round((part ?: 0f).toDouble() * length).toLong(), length, at, season, number, art, backdrop = art)
    }
    /** What a card says under it. */
    val line get() = if (manga) seen?.takeIf { it > 0 }?.let { tr("Chapter {1}", it) } else if (seen != null && total != null) tr("{1} of {2}", seen, total) else place(season, number)
}
/** A title Explore can't open: looked for by its name. */
const val TRACKED = "tracked"

private val lax = Json { ignoreUnknownKeys = true; explicitNulls = false }
private fun JsonElement?.o() = this as? JsonObject
private fun JsonElement?.a() = (this as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
private fun JsonObject?.s(k: String) = (this?.get(k) as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
private fun JsonObject?.i(k: String) = (this?.get(k) as? JsonPrimitive)?.doubleOrNull?.toInt()
private fun JsonObject?.d(k: String) = (this?.get(k) as? JsonPrimitive)?.doubleOrNull
private fun JsonObject?.b(k: String) = (this?.get(k) as? JsonPrimitive)?.booleanOrNull == true

/** "2026-12-04T12:18:17.000Z" or "2017-11-11T19:51:22+00:00", in milliseconds; 0 for what can't be read. */
internal fun isoTime(s: String?): Long {
    val m = Regex("^(\\d{4})-(\\d{2})-(\\d{2})[T ](\\d{2}):(\\d{2}):(\\d{2})(?:\\.\\d+)?(Z|[+-]\\d{2}:?\\d{2})?").find(s ?: return 0) ?: return 0
    val g = m.groupValues; val y = g[1].toLong(); val mo = g[2].toLong(); val d = g[3].toLong()
    // Days since 1970 by the civil calendar.
    val yy = if (mo <= 2) y - 1 else y; val era = (if (yy >= 0) yy else yy - 399) / 400; val yoe = yy - era * 400
    val doy = (153 * (if (mo > 2) mo - 3 else mo + 9) + 2) / 5 + d - 1; val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    val days = era * 146097 + doe - 719468
    val off = g[7].takeIf { it.isNotEmpty() && it != "Z" }?.let { o -> val sign = if (o[0] == '-') -1 else 1; val n = o.drop(1).replace(":", ""); sign * (n.take(2).toLong() * 60 + n.drop(2).toLong()) } ?: 0
    return ((days * 24 + g[4].toLong()) * 60 + g[5].toLong() - off) * 60_000 + g[6].toLong() * 1000
}

/**
 * What a person has on Trakt, Simkl, AniList and MyAnimeList, read back: what they are partway through comes to Keep
 * watching, and each list shows in Library. Kept for each profile on this device, and asked again now and then.
 */
class TrackerLists(private val trackers: Trackers, private val platform: Platform, private val scope: CoroutineScope) {
    var all by mutableStateOf<Map<Tracker, List<Listed>>>(emptyMap()); private set
    /** Being asked now, and those that couldn't be. */
    var busy by mutableStateOf<Set<Tracker>>(emptySet()); private set
    var failed by mutableStateOf<Set<Tracker>>(emptySet()); private set
    /** Taken out of Keep watching here, by tracker, title and episode: the next one comes back. */
    var hidden by mutableStateOf<Set<String>>(emptySet()); private set
    @Serializable private class Kept(val all: Map<Tracker, List<Listed>> = emptyMap(), val hidden: Set<String> = emptySet())
    private var of = ""; private val asked = HashMap<Tracker, Long>(); private val pulling = Mutex()
    private fun file(who: String) = "tracked-$who.json"

    suspend fun load(who: String) {
        of = who; asked.clear(); failed = emptySet()
        val got = withContext(Dispatchers.Default) { platform.read(file(who))?.let { runCatching { lax.decodeFromString<Kept>(it) }.getOrNull() } } ?: Kept()
        if (of == who) { all = got.all.filterKeys { it in trackers.logins }; hidden = got.hidden }
    }
    private fun save() { val who = of; val k = Kept(all, hidden); scope.launch(Dispatchers.Default) { platform.write(file(who), lax.encodeToString(k)) } }
    fun forget(t: Tracker) { all = all - t; asked.remove(t); failed = failed - t; save() }
    suspend fun forgetProfile(id: String) { platform.write(file(id), "") }
    /** Something was marked there: asked again at the next chance. */
    fun stale() { asked.clear() }

    /** Asks each tracker that wasn't asked lately; [force] asks all. */
    fun pull(force: Boolean = false) = scope.launch {
        if (pulling.isLocked) return@launch
        pulling.withLock {
            val who = of
            for (t in trackers.logins.keys.toList()) {
                if (!force && platform.now() - (asked[t] ?: 0) < 15 * 60_000) continue
                asked[t] = platform.now(); busy = busy + t
                val got = try { fetch(t) } catch (e: CancellationException) { busy = busy - t; throw e } catch (_: Throwable) { null }
                busy = busy - t
                if (of != who || t !in trackers.logins) continue
                if (got == null) failed = failed + t else { failed = failed - t; all = all + (t to got) }
            }
            if (of == who) save()
        }
    }

    /** What to carry on with, newest first, each title once and none that is in this app's own Keep watching. */
    fun upNext(local: List<Title>, since: Long): List<Pair<Tracker, Listed>> {
        val mine = local.map { plainName(it.name) }.toHashSet()
        val seen = HashSet<String>()
        return all.flatMap { (t, l) -> l.map { t to it } }
            .filter { (t, x) -> x.shelf == OnList.Watching && (x.part != null || x.number != null) && x.at >= since && hideKey(t, x) !in hidden }
            .sortedWith(compareByDescending<Pair<Tracker, Listed>> { it.second.at }.thenBy { it.first.ordinal })
            .filter { (_, x) -> val n = plainName(x.title.name); n !in mine && seen.add(n) }
    }
    private fun hideKey(t: Tracker, x: Listed) = "${t.id}|${x.title.key}|${x.season}|${x.number}"
    fun hide(t: Tracker, x: Listed) { hidden = (hidden + hideKey(t, x)).let { h -> if (h.size > 300) h.drop(h.size - 300).toSet() else h }; save() }

    // Asking

    private suspend fun get(t: Tracker, url: String, body: String? = null): JsonElement {
        val a = trackers.ask(t, url, body, *(if (body != null) arrayOf("Content-Type" to "application/json", "Accept" to "application/json") else emptyArray())) ?: throw EngineError("no answer")
        if (!a.ok) throw EngineError("HTTP ${a.code}")
        return lax.parseToJsonElement(a.text)
    }
    private suspend fun fetch(t: Tracker): List<Listed> = when (t) { Tracker.Trakt -> trakt(); Tracker.Simkl -> simkl(); Tracker.AniList -> anilist(); Tracker.Mal -> mal() }

    private fun traktTitle(o: JsonObject?, film: Boolean): Title? {
        val name = o.s("title") ?: return null; val ids = o?.get("ids").o()
        val poster = (o?.get("images").o()?.get("poster") as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.contentOrNull }?.let { "https://$it" }
        val tmdb = ids.i("tmdb")
        return Title(name, if (tmdb != null) (if (film) "movie/" else "tv/") + tmdb else "trakt/" + (ids.i("trakt") ?: return null), if (tmdb != null) TMDB else TRACKED, poster, null, if (film) "Movie" else "TvSeries", o.i("year"))
    }
    private fun traktArt(o: JsonObject?) = (o?.get("images").o()?.get("fanart") as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.contentOrNull }?.let { "https://$it" }
    private suspend fun trakt(): List<Listed> = coroutineScope {
        val t = Tracker.Trakt; val api = "https://api.trakt.tv"
        val playback = async { get(t, "$api/sync/playback?extended=images&limit=40").a() }
        val shows = async { get(t, "$api/sync/watched/shows?extended=noseasons,images").a() }
        val hidden = async { runCatching { get(t, "$api/users/hidden/progress_watched?type=show&limit=200").a() }.getOrElse { if (it is CancellationException) throw it; emptyList() } }
        val planned = async { get(t, "$api/sync/watchlist?extended=images").a() }
        val films = async { get(t, "$api/sync/watched/movies?extended=images").a() }
        val out = LinkedHashMap<String, Listed>()
        for (p in playback.await()) {
            val film = p.s("type") == "movie"; val of = if (film) p["movie"].o() else p["show"].o(); val ep = p["episode"].o()
            val title = traktTitle(of, film) ?: continue
            if (title.key in out) continue
            out[title.key] = Listed(title, OnList.Watching, false, ep.i("season"), ep.i("number"), part = (p.d("progress") ?: 0.0).toFloat().div(100f).coerceIn(0f, 1f), minutes = (if (film) of else ep).i("runtime"), at = isoTime(p.s("paused_at")), art = traktArt(of))
        }
        // The next episode of shows watched lately, but for those hidden there.
        val gone = hidden.await().mapNotNull { it["show"].o()?.get("ids").o().i("trakt") }.toSet()
        val room = Semaphore(4)
        val recent = shows.await().filter { it["show"].o()?.get("ids").o().i("trakt") !in gone }.sortedByDescending { isoTime(it.s("last_watched_at")) }.take(30)
        suspend fun maybe(url: String) = room.withPermit { runCatching { get(t, url).o() }.getOrElse { if (it is CancellationException) throw it; null } }
        // Its watched shows come without pictures: asked for each that has none from elsewhere.
        val known = out.keys.toSet()
        val progress = recent.map { s -> val id = s["show"].o()?.get("ids").o().i("trakt"); async { maybe("$api/shows/$id/progress/watched?hidden=false&specials=false") to (if (traktTitle(s["show"].o(), false)?.key in known) null else maybe("$api/shows/$id?extended=images")) } }
        for ((s, pr) in recent.zip(progress)) {
            val (p0, pictured) = pr.await(); val of = pictured ?: s["show"].o(); val title = traktTitle(of, false) ?: continue; val p = p0 ?: continue
            val aired = p.i("aired"); val done = p.i("completed"); val next = p["next_episode"].o(); val at = isoTime(p.s("last_watched_at") ?: s.s("last_watched_at"))
            val paused = out[title.key]
            val listed = if (next == null) Listed(title, if (aired != null && done != null && done >= aired) OnList.Completed else OnList.Watching, false, seen = done, total = aired, at = at, art = traktArt(of))
                else Listed(title, OnList.Watching, false, next.i("season"), next.i("number"), done, aired, minutes = next.i("runtime"), at = at, art = traktArt(of))
            // Stopped partway into the episode that is next: that place. Stopped in one before what was watched since: the next.
            out[title.key] = if (paused != null && (paused.season == listed.season && paused.number == listed.number || paused.at > at)) paused.copy(seen = done, total = aired) else listed
        }
        for (w in planned.await()) {
            val film = w.s("type") == "movie"; if (!film && w.s("type") != "show") continue
            val of = if (film) w["movie"].o() else w["show"].o(); val title = traktTitle(of, film) ?: continue
            if (title.key !in out) out[title.key] = Listed(title, OnList.Planning, at = isoTime(w.s("listed_at")), art = traktArt(of))
        }
        for (f in films.await()) { val of = f["movie"].o(); val title = traktTitle(of, true) ?: continue; if (title.key !in out) out[title.key] = Listed(title, OnList.Completed, at = isoTime(f.s("last_watched_at")), art = traktArt(of)) }
        out.values.toList()
    }

    private suspend fun anilist(): List<Listed> {
        val t = Tracker.AniList; val graph = "https://graphql.anilist.co"
        fun ask(q: String, v: JsonObject = JsonObject(emptyMap())) = buildJsonObject { put("query", q); put("variables", v) }.toString()
        val me = get(t, graph, ask("query{Viewer{id}}")).o()?.get("data").o()?.get("Viewer").o().i("id") ?: throw EngineError("no one")
        val media = "id idMal format title{english romaji native} coverImage{extraLarge large} bannerImage seasonYear startDate{year}"
        val d = get(t, graph, ask("query(\$u:Int){a:MediaListCollection(userId:\$u,type:ANIME){lists{entries{status progress updatedAt media{$media episodes nextAiringEpisode{episode}}}}} m:MediaListCollection(userId:\$u,type:MANGA){lists{entries{status progress updatedAt media{$media chapters}}}}}", buildJsonObject { put("u", me) })).o()?.get("data").o()
        fun shelf(s: String?) = when (s) { "CURRENT", "REPEATING" -> OnList.Watching; "PLANNING" -> OnList.Planning; "PAUSED" -> OnList.Paused; "COMPLETED" -> OnList.Completed; "DROPPED" -> OnList.Dropped; else -> null }
        val out = ArrayList<Listed>()
        for (manga in listOf(false, true)) for (e in d?.get(if (manga) "m" else "a").o()?.get("lists").a().orEmpty().flatMap { it["entries"].a() }) {
            val m = e["media"].o() ?: continue; val shelf = shelf(e.s("status")) ?: continue
            val title = (if (manga) mangaTitle(m) else animeTitle(m)) ?: continue
            val at = e.i("progress") ?: 0; val total = m.i(if (manga) "chapters" else "episodes")?.takeIf { it > 0 }
            // Next, where it is out: not past the end, nor an episode still to air.
            val aired = m["nextAiringEpisode"].o().i("episode")?.let { it - 1 }
            val next = (at + 1).takeIf { (total == null || it <= total) && (aired == null || it <= aired) }
            out += Listed(title, shelf, manga, null, next, at, total, at = e.i("updatedAt")?.let { it * 1000L } ?: 0, art = m.s("bannerImage"))
        }
        return out.distinctBy { it.title.key }
    }
    private fun mangaTitle(m: JsonObject): Title? {
        val name = m["title"].o().let { t -> t.s("english") ?: t.s("romaji") ?: t.s("native") } ?: return null
        val c = m["coverImage"].o()
        return Title(name, "anilist-manga/" + (m.i("id") ?: return null), TRACKED, c.s("extraLarge") ?: c.s("large"), null, MangaParts.KIND, m["startDate"].o().i("year"))
    }

    private suspend fun mal(): List<Listed> = coroutineScope {
        val t = Tracker.Mal; val api = "https://api.myanimelist.net/v2/users/@me"
        suspend fun all(first: String): List<JsonObject> { val out = ArrayList<JsonObject>(); var url: String? = first; var n = 0; while (url != null && n++ < 10) { val o = get(t, url).o(); out += o?.get("data").a().orEmpty(); url = o?.get("paging").o().s("next") }; return out }
        val anime = async { all("$api/animelist?fields=list_status,num_episodes,media_type,start_season,alternative_titles&limit=1000&nsfw=true") }
        val manga = async { all("$api/mangalist?fields=list_status,num_chapters,media_type,start_date,alternative_titles&limit=1000&nsfw=true") }
        fun shelf(s: String?) = when (s) { "watching", "reading" -> OnList.Watching; "plan_to_watch", "plan_to_read" -> OnList.Planning; "on_hold" -> OnList.Paused; "completed" -> OnList.Completed; "dropped" -> OnList.Dropped; else -> null }
        val a = anime.await()
        // Explore knows anime by AniList's number.
        val ani = aniIds(a.mapNotNull { it["node"].o().i("id") })
        val out = ArrayList<Listed>()
        for ((manga, list) in listOf(false to a, true to manga.await())) for (x in list) {
            val n = x["node"].o() ?: continue; val st = x["list_status"].o(); val id = n.i("id") ?: continue
            val shelf = (if (st.b(if (manga) "is_rereading" else "is_rewatching")) OnList.Watching else shelf(st.s("status"))) ?: continue
            val name = n["alternative_titles"].o().s("en") ?: n.s("title") ?: continue
            val poster = n["main_picture"].o().let { it.s("large") ?: it.s("medium") }
            val year = n["start_season"].o().i("year") ?: n.s("start_date")?.take(4)?.toIntOrNull()
            val title = if (!manga && ani[id] != null) Title(name, "${ani[id]}", ANILIST, poster, null, if (n.s("media_type") == "movie") "AnimeMovie" else "Anime", year)
                else Title(name, (if (manga) "mal-manga/" else "mal/") + id, TRACKED, poster, null, if (manga) MangaParts.KIND else if (n.s("media_type") == "movie") "AnimeMovie" else "Anime", year)
            val at = st.i(if (manga) "num_chapters_read" else "num_episodes_watched") ?: 0; val total = n.i(if (manga) "num_chapters" else "num_episodes")?.takeIf { it > 0 }
            out += Listed(title, shelf, manga, null, (at + 1).takeIf { total == null || it <= total }, at, total, at = isoTime(st.s("updated_at")))
        }
        out.distinctBy { it.title.key }
    }
    /** AniList's numbers for MyAnimeList's, fifty to a page, all pages in one question. */
    private suspend fun aniIds(mal: List<Int>): Map<Int, Int> {
        if (mal.isEmpty()) return emptyMap()
        val out = HashMap<Int, Int>()
        for (group in mal.distinct().chunked(500)) {
            val q = "{" + group.chunked(50).withIndex().joinToString(" ") { (i, c) -> "p$i:Page(perPage:50){media(idMal_in:[${c.joinToString(",")}],type:ANIME){id idMal}}" } + "}"
            val a = runCatching { withTimeout(20_000) { platform.send("https://graphql.anilist.co", mapOf("Content-Type" to "application/json", "Accept" to "application/json"), buildJsonObject { put("query", q) }.toString()) } }.getOrElse { if (it is CancellationException && it !is TimeoutCancellationException) throw it; null }
            val d = a?.takeIf { it.ok }?.let { runCatching { lax.parseToJsonElement(it.text).o()?.get("data").o() }.getOrNull() } ?: continue
            for (p in d.values) for (m in p.o()?.get("media").a()) { val id = m.i("id"); val idMal = m.i("idMal"); if (id != null && idMal != null) out[idMal] = id }
        }
        return out
    }

    private suspend fun simkl(): List<Listed> {
        val t = Tracker.Simkl
        val d = get(t, "https://api.simkl.com/sync/all-items/?extended=full&${trackers.simklName}").o() ?: return emptyList()
        fun shelf(s: String?) = when (s) { "watching" -> OnList.Watching; "plantowatch" -> OnList.Planning; "hold" -> OnList.Paused; "completed" -> OnList.Completed; "dropped" -> OnList.Dropped; else -> null }
        val out = ArrayList<Listed>()
        for (kind in listOf("shows", "anime", "movies")) for (x in d[kind].a()) {
            val film = kind == "movies"; val of = x[if (film) "movie" else "show"].o() ?: continue
            val shelf = shelf(x.s("status")) ?: continue; val name = of.s("title") ?: continue; val ids = of["ids"].o()
            val poster = of.s("poster")?.let { "https://simkl.in/posters/${it}_m.jpg" }; val year = of.i("year")
            val anime = kind == "anime"; val ani = ids.s("anilist")?.toIntOrNull(); val tmdb = ids.s("tmdb")?.toIntOrNull()
            val title = when {
                anime && ani != null -> Title(name, "$ani", ANILIST, poster, null, if (x.s("anime_type") == "movie") "AnimeMovie" else "Anime", year)
                tmdb != null && !(anime && x.s("anime_type") == "movie") -> Title(name, (if (film) "movie/" else "tv/") + tmdb, TMDB, poster, null, if (film) "Movie" else "TvSeries", year)
                else -> Title(name, "simkl/" + (ids.s("simkl") ?: continue), TRACKED, poster, null, if (film) "Movie" else if (anime) "Anime" else "TvSeries", year)
            }
            // "S01E04", or "E4" where it counts without seasons.
            val next = x.s("next_to_watch")?.let { Regex("(?:S(\\d+))?E(\\d+)", RegexOption.IGNORE_CASE).find(it) }
            out += Listed(title, shelf, false, next?.groupValues?.get(1)?.toIntOrNull(), next?.groupValues?.get(2)?.toIntOrNull(), x.i("watched_episodes_count"), x.i("total_episodes_count")?.takeIf { it > 0 }, at = isoTime(x.s("last_watched_at") ?: x.s("added_to_watchlist_at")))
        }
        return out.distinctBy { it.title.key }
    }
}
