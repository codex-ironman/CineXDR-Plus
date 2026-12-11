package com.cinexdr

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

enum class Tracker(val label: String, val more: String, val id: String, /** A page of its own to sign in on, instead of a code. */ val page: Boolean) {
    Trakt("Trakt", "Films and series", "trakt", false), Simkl("Simkl", "Films, series and anime", "simkl", false),
    AniList("AniList", "Anime and manga", "anilist", true), Mal("MyAnimeList", "Anime and manga", "mal", true);
    /** It knows more than anime: what it hears is the person's choice. */
    val choices get() = this == Trakt || this == Simkl
    val note get() = tr(more)
    val client get() = when (this) { Trakt -> TrackerIds.trakt; Simkl -> TrackerIds.simkl; AniList -> TrackerIds.anilist; Mal -> TrackerIds.mal }
}
enum class Kindof(val word: String) { Films("Films"), Series("Series"), Anime("Anime"); val label get() = tr(word) }
/** [not]: what it isn't told of. */
@Serializable data class Login(val token: String, val refresh: String? = null, val until: Long? = null, val not: Set<Kindof> = emptySet())
/** What is being watched, as a tracker knows it. [ids]: imdb, tmdb, mal, anilist, simkl. */
@Serializable data class Watch(val title: String, val film: Boolean, val anime: Boolean, val year: Int?, val season: Int?, val number: Int?, val ids: Map<String, String>,
    /** Read, not watched: [number] is the chapter. AniList and MyAnimeList only. */ val manga: Boolean = false) {
    /** Sources list anime as series, too: an anime list's number tells. */
    val kind get() = if (anime || "mal" in ids || "anilist" in ids) Kindof.Anime else if (film) Kindof.Films else Kindof.Series
}
/** One thing to tell them that mustn't be lost; [done] have it already, as Trakt counts a second telling as a second play. */
@Serializable data class Due(val key: String, val watched: Boolean, val what: Watch, val progress: Float, val at: Long, val profile: String, val tries: Int = 0, val next: Long = 0, val done: Set<String> = emptySet())
/** Where to type which code. */
class Invite(val page: String, val code: String, val until: Long)
private enum class Told { Yes, No, NotTheirs }

const val SIGN_IN_AT = "http://localhost"
private const val DAY = 24L * 3_600_000
private val lax = Json { ignoreUnknownKeys = true; explicitNulls = false }
private fun JsonElement?.o() = this as? JsonObject
private fun JsonObject?.s(k: String) = (this?.get(k) as? JsonPrimitive)?.contentOrNull
private fun JsonObject?.n(k: String) = (this?.get(k) as? JsonPrimitive)?.doubleOrNull?.toLong()
private fun form(vararg p: Pair<String, String?>) = p.filter { it.second != null }.joinToString("&") { (k, v) -> k + "=" + webEnc(v!!) }
internal fun webEnc(x: String) = x.encodeToByteArray().joinToString("") { b -> val c = b.toInt() and 0xff; if (c < 128 && (c.toChar().isLetterOrDigit() || c.toChar() in "-_.~")) c.toChar().toString() else "%" + c.toString(16).uppercase().padStart(2, '0') }
private val FORM = "Content-Type" to "application/x-www-form-urlencoded"
private val JSON = "Content-Type" to "application/json"

/** Tells Trakt, Simkl, AniList and MyAnimeList what is watched. Each profile has its own logins, on this device alone. */
class Trackers(private val platform: Platform, private val scope: CoroutineScope, private val profile: () -> String) {
    var logins by mutableStateOf<Map<Tracker, Login>>(emptyMap()); private set
    private var of = MAIN
    private var queue = listOf<Due>()
    private val refreshing = Mutex(); private val sending = Mutex(); private val saving = Mutex()
    val any get() = logins.isNotEmpty()
    /** Their lists, read back. */
    val lists = TrackerLists(this, platform, scope)

    suspend fun start() {
        load()
        queue = withContext(Dispatchers.Default) { platform.read("tracks.json")?.let { runCatching { lax.decodeFromString<List<Due>>(it) }.getOrNull() }.orEmpty() }
    }
    /** The logins of the profile in use. */
    suspend fun load() { of = profile(); val who = of; val got = withContext(Dispatchers.Default) { platform.secret("trackers-$who")?.let { runCatching { lax.decodeFromString<Map<Tracker, Login>>(it) }.getOrNull() }.orEmpty() }; if (of == who) { logins = got; lists.load(who) } }
    private suspend fun keep(t: Tracker, l: Login?) {
        val new = l != null && t !in logins
        logins = if (l == null) logins - t else logins + (t to l)
        if (l == null) lists.forget(t) else if (new) lists.stale()
        val now = logins; val who = of
        withContext(Dispatchers.Default) { platform.keepSecret("trackers-$who", if (now.isEmpty()) null else lax.encodeToString(now)) }
        onSecret("trackers-$who")
    }
    suspend fun forgetProfile(id: String) { platform.keepSecret("trackers-$id", null); lists.forgetProfile(id); onSecret("trackers-$id") }
    /** A profile's sign-ins changed here: told to sync. */
    var onSecret: (String) -> Unit = {}
    fun choose(t: Tracker, k: Kindof) = scope.launch { logins[t]?.let { l -> keep(t, l.copy(not = if (k in l.not) l.not - k else l.not + k)) } }
    fun signOut(t: Tracker) = scope.launch { keep(t, null) }

    // Signing in

    private suspend fun post(url: String, body: String, vararg head: Pair<String, String>, method: String? = null): Pair<Int, JsonObject?> { val a = withTimeout(20_000) { platform.send(url, mapOf(*head), body, method) }; return a.code to runCatching { lax.parseToJsonElement(a.text) as? JsonObject }.getOrNull() }
    private val agent get() = "User-Agent" to "CineXDR/${platform.version}"
    internal val simklName get() = form("client_id" to TrackerIds.simkl, "app-name" to "streamlah", "app-version" to platform.version)

    /** Asks for a code, shows it through [show], and waits until it was entered. Null once signed in, else what went wrong. */
    suspend fun byCode(t: Tracker, show: (Invite) -> Unit): String? = try {
        val (code, o) = if (t == Tracker.Trakt) post("https://auth.trakt.tv/oauth/device/code", buildJsonObject { put("client_id", TrackerIds.trakt) }.toString(), JSON, agent)
            else post("https://api.simkl.com/oauth2/device?$simklName", form("client_id" to TrackerIds.simkl, "scope" to "media:read media:write"), FORM, agent)
        val device = o.s("device_code"); val user = o.s("user_code")
        if (device == null || user == null) tr("{1} gave no code ({2})", t.label, code)
        else {
            val until = platform.now() + (o.n("expires_in") ?: 600) * 1000
            show(Invite(o.s("verification_uri") ?: o.s("verification_url") ?: if (t == Tracker.Trakt) "https://trakt.tv/activate" else "https://simkl.com/pin", user, until))
            var every = (o.n("interval") ?: 5) * 1000
            var said: String? = tr("The code is over. Ask for a new one")
            while (platform.now() < until) {
                delay(every)
                val (c, r) = try {
                    if (t == Tracker.Trakt) post("https://auth.trakt.tv/oauth/device/token", buildJsonObject { put("code", device); put("client_id", TrackerIds.trakt) }.toString(), JSON, agent)
                    else post("https://api.simkl.com/oauth2/token?$simklName", form("grant_type" to "urn:ietf:params:oauth:grant-type:device_code", "device_code" to device, "client_id" to TrackerIds.simkl), FORM, agent)
                } catch (e: TimeoutCancellationException) { continue } catch (e: CancellationException) { throw e } catch (_: Throwable) { continue }
                if (r.s("access_token") != null) { keep(t, login(r!!, null)); said = null; break }
                if (t == Tracker.Trakt && c in setOf(404, 409, 410, 418) || r.s("error") in setOf("expired_token", "access_denied", "invalid_grant", "invalid_client", "unauthorized_client")) { said = if (c == 418 || r.s("error") == "access_denied") tr("It was declined there") else said; break }
                if (c == 429 || r.s("error") == "slow_down") every += 5000
            }
            said
        }
    } catch (e: TimeoutCancellationException) { tr("{1} didn't answer", t.label) } catch (e: CancellationException) { throw e } catch (_: Throwable) { tr("{1} can't be reached", t.label) }
    private fun login(o: JsonObject, old: Login?): Login {
        val from = o.n("created_at")?.let { it * 1000 } ?: platform.now()
        return Login(o.s("access_token")!!, o.s("refresh_token")?.ifEmpty { null } ?: old?.refresh, o.n("expires_in")?.takeIf { it > 0 }?.let { from + it * 1000 }, old?.not.orEmpty())
    }
    /** On the service's own page, shown in the app. */
    suspend fun byPage(t: Tracker): String? = try {
        val r = secureRandom(); fun word(n: Int) = (1..n).map { "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"[r.nextInt(62)] }.joinToString("")
        val verifier = word(64); val state = word(24)
        val url = if (t == Tracker.AniList) "https://anilist.co/api/v2/oauth/authorize?" + form("client_id" to TrackerIds.anilist, "response_type" to "token")
            else "https://myanimelist.net/v1/oauth2/authorize?" + form("response_type" to "code", "client_id" to TrackerIds.mal, "code_challenge" to verifier, "code_challenge_method" to "plain", "redirect_uri" to SIGN_IN_AT, "state" to state)
        val back = platform.signIn(t.label, url, SIGN_IN_AT)
        if (back == null) tr("Not signed in")
        else if (t == Tracker.AniList) { val v = values(back.substringAfter('#', "")); val token = v["access_token"]; if (token.isNullOrEmpty()) tr("AniList didn't let it through") else { keep(t, Login(token, null, v["expires_in"]?.toLongOrNull()?.let { platform.now() + it * 1000 })); null } }
        else {
            val v = values(back.substringAfter('?', "").substringBefore('#'))
            if (v["state"] != state || v["code"].isNullOrEmpty()) tr("MyAnimeList didn't let it through")
            else { val (c, o) = post("https://myanimelist.net/v1/oauth2/token", form("client_id" to TrackerIds.mal, "grant_type" to "authorization_code", "code" to v["code"], "code_verifier" to verifier, "redirect_uri" to SIGN_IN_AT), FORM, agent); if (o.s("access_token") == null) tr("MyAnimeList refused ({1})", c) else { keep(t, login(o!!, null)); null } }
        }
    } catch (e: TimeoutCancellationException) { tr("{1} didn't answer", t.label) } catch (e: CancellationException) { throw e } catch (_: Throwable) { tr("{1} can't be reached", t.label) }

    private suspend fun renew(t: Tracker, spent: String): Boolean = refreshing.withLock {
        val l = logins[t] ?: return false
        if (l.token != spent) return true
        val r = l.refresh ?: run { keep(t, null); return false }
        val (c, o) = try { when (t) {
            Tracker.Trakt -> post("https://auth.trakt.tv/oauth/token", buildJsonObject { put("refresh_token", r); put("client_id", TrackerIds.trakt); put("redirect_uri", "urn:ietf:wg:oauth:2.0:oob"); put("grant_type", "refresh_token") }.toString(), JSON, agent)
            Tracker.Simkl -> post("https://api.simkl.com/oauth2/token?$simklName", form("grant_type" to "refresh_token", "refresh_token" to r, "client_id" to TrackerIds.simkl), FORM, agent)
            Tracker.Mal -> post("https://myanimelist.net/v1/oauth2/token", form("client_id" to TrackerIds.mal, "grant_type" to "refresh_token", "refresh_token" to r), FORM, agent)
            Tracker.AniList -> return false
        } } catch (e: TimeoutCancellationException) { return false } catch (e: CancellationException) { throw e } catch (_: Throwable) { return false }
        if (o.s("access_token") != null) { keep(t, login(o!!, l)); return true }
        // Only a plain refusal ends it: a bad connection or a busy server spends nothing.
        if (c == 400 || c == 401) keep(t, null)
        false
    }
    /** In the person's name; asked once more with a new token where the old one is refused. */
    internal suspend fun ask(t: Tracker, url: String, body: String?, vararg head: Pair<String, String>, method: String? = null): Answer? {
        val l = logins[t] ?: return null
        if (l.refresh != null && l.until != null && l.until - DAY < platform.now() && !renew(t, l.token) && l.until < platform.now()) return null
        for (go in 0..1) {
            val token = logins[t]?.token ?: return null
            val own = when (t) { Tracker.Trakt -> arrayOf("trakt-api-version" to "2", "trakt-api-key" to TrackerIds.trakt); Tracker.Simkl -> arrayOf("simkl-api-key" to TrackerIds.simkl); else -> emptyArray() }
            val a = try { withTimeout(20_000) { platform.send(url, mapOf(*own, *head, agent, "Authorization" to "Bearer $token"), body, method) } } catch (e: TimeoutCancellationException) { return null } catch (e: CancellationException) { throw e } catch (_: Throwable) { return null }
            if (a.code == 401 && go == 0 && t != Tracker.AniList) { if (!renew(t, token)) return null; continue }
            if (t == Tracker.AniList && (a.code == 401 || a.code == 403)) { keep(t, null); return null }
            return a
        }
        return null
    }

    // Which title it is, elsewhere

    private class Ids(val all: Map<String, String>, /** Name the show, and not this season of it. */ val loose: Set<String>, val failed: Boolean)
    private var lastIds: Pair<Watch, Ids>? = null
    private suspend fun resolve(w: Watch): Ids {
        val about = w.copy(season = null, number = null)
        lastIds?.let { (of, ids) -> if (of == about) return ids }
        val ids = HashMap(w.ids); var failed = false
        if ((Tracker.AniList in logins || Tracker.Mal in logins) && ("mal" !in ids || "anilist" !in ids)) {
            val found = animeIds(w, ids); if (found == null) failed = true else for ((k, v) in found) if (k !in ids) ids[k] = v
        }
        val loose = HashSet<String>()
        if (Tracker.Simkl in logins && "simkl" !in ids && !w.manga) simklIds(w).forEach { (k, v) -> if (k !in ids) { ids[k] = v; if (k == "mal" || k == "anilist") loose += k } }
        return Ids(ids, loose, failed).also { if (!failed) lastIds = about to it }
    }
    private suspend fun graph(query: String, variables: JsonObject): JsonObject? = try {
        val (_, o) = post("https://graphql.anilist.co", buildJsonObject { put("query", query); put("variables", variables) }.toString(), JSON, "Accept" to "application/json", agent); o?.get("data").o()
    } catch (e: TimeoutCancellationException) { null } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
    private suspend fun animeIds(w: Watch, known: Map<String, String>): Map<String, String>? {
        val mal = known["mal"]?.toIntOrNull(); val ani = known["anilist"]?.toIntOrNull()
        if (mal != null || ani != null) {
            val d = graph("query(\$id:Int,\$idMal:Int){Media(id:\$id,idMal:\$idMal,type:ANIME){id idMal}}", buildJsonObject { if (ani != null) put("id", ani) else put("idMal", mal!!) }) ?: return null
            val m = d["Media"].o() ?: return emptyMap()
            return listOfNotNull(m.n("id")?.let { "anilist" to "$it" }, m.n("idMal")?.let { "mal" to "$it" }).toMap()
        }
        if (w.manga) return mangaIds(w)
        if (!w.anime) return emptyMap()
        val d = graph("query(\$search:String){Page(perPage:15){media(search:\$search,type:ANIME){id idMal format seasonYear startDate{year} title{english romaji native} synonyms}}}", buildJsonObject { put("search", withoutMarkers(w.title)) }) ?: return null
        val m = pickAnime(w.title, w.year, w.film, (d["Page"].o()?.get("media") as? JsonArray).orEmpty().mapNotNull { it.o()?.let(::animeOf) }) ?: return emptyMap()
        return listOfNotNull("anilist" to "${m.id}", m.mal?.let { "mal" to "$it" }).toMap()
    }
    /** Which manga: by its exact name, as for anime; a light novel of the same name isn't it. */
    private suspend fun mangaIds(w: Watch): Map<String, String>? {
        val d = graph("query(\$search:String){Page(perPage:15){media(search:\$search,type:MANGA){id idMal format startDate{year} title{english romaji native} synonyms}}}", buildJsonObject { put("search", withoutMarkers(w.title)) }) ?: return null
        val m = pickAnime(w.title, null, false, (d["Page"].o()?.get("media") as? JsonArray).orEmpty().mapNotNull { it.o()?.let(::animeOf) }.filter { it.format != "NOVEL" }) ?: return emptyMap()
        return listOfNotNull("anilist" to "${m.id}", m.mal?.let { "mal" to "$it" }).toMap()
    }
    private suspend fun simklIds(w: Watch): Map<String, String> {
        val by = w.ids["imdb"]?.let { "imdb" to it } ?: w.ids["tmdb"]?.let { "tmdb" to it } ?: return emptyMap()
        fun read(a: Answer?) = a?.takeIf { it.ok }?.let { runCatching { lax.parseToJsonElement(it.text) }.getOrNull() }
        val first = ((read(ask(Tracker.Simkl, "https://api.simkl.com/search/id?$simklName&${form(by)}", null)) as? JsonArray)?.firstOrNull()).o() ?: return emptyMap()
        val id = first["ids"].o().let { it.s("simkl") ?: it.s("simkl_id") } ?: return emptyMap()
        val kind = when (first.s("type")) { "movie" -> "movies"; "anime" -> "anime"; "tv" -> "tv"; else -> if (w.film) "movies" else "tv" }
        val more = read(ask(Tracker.Simkl, "https://api.simkl.com/$kind/$id?$simklName", null)).o()?.get("ids").o()
        return mapOf("simkl" to id) + listOf("mal", "anilist", "tmdb", "imdb").mapNotNull { k -> more.s(k)?.let { k to it } }
    }

    // Telling them

    private fun theirs(t: Tracker, w: Watch, ids: Ids): Boolean {
        val western = "imdb" in w.ids || "tmdb" in w.ids
        return when (t) { Tracker.Trakt -> western; Tracker.Simkl -> western || "simkl" in ids.all
            // A show's number names its first season: a later one's episode there would overwrite the wrong place.
            else -> t.id in ids.all && !(t.id in ids.loose && (w.season ?: 1) > 1) }
    }
    private fun JsonObjectBuilder.western(w: Watch) = put("ids", buildJsonObject { w.ids["imdb"]?.let { put("imdb", it) }; w.ids["tmdb"]?.toIntOrNull()?.let { put("tmdb", it) } })
    private suspend fun trakt(action: String, w: Watch, progress: Float): Boolean {
        val body = buildJsonObject { put("progress", (progress * 1000).toInt() / 10.0); put("app_version", platform.version); if (w.film) put("movie", buildJsonObject { western(w) }) else { put("show", buildJsonObject { western(w) }); if (w.number != null) put("episode", buildJsonObject { put("season", w.season ?: 1); put("number", w.number) }) } }
        // Told already: 409.
        return ask(Tracker.Trakt, "https://api.trakt.tv/scrobble/$action", body.toString(), JSON)?.let { it.ok || it.code == 409 } == true
    }
    private suspend fun simkl(path: String, w: Watch, ids: Ids, list: String?): Boolean {
        val body = buildJsonObject { put(if (w.film) "movies" else "shows", buildJsonArray { add(buildJsonObject {
            if (list != null) put("to", list)
            val own = ids.all["simkl"]; if (own != null) put("ids", buildJsonObject { put("simkl", own) }) else western(w)
            if (list == null && !w.film) put("episodes", buildJsonArray { add(buildJsonObject { put("season", w.season ?: 1); put("number", w.number) }) })
        }) }) }
        return ask(Tracker.Simkl, "https://api.simkl.com/sync/$path?$simklName", body.toString(), JSON)?.ok == true
    }
    private class Place(val total: Int?, val status: String?, val at: Int?)
    /** [read]: a manga's place, in chapters. */
    private suspend fun place(t: Tracker, id: String, read: Boolean = false): Place? = if (t == Tracker.AniList) {
        val a = ask(t, "https://graphql.anilist.co", buildJsonObject { put("query", "query(\$id:Int){Media(id:\$id,type:${if (read) "MANGA" else "ANIME"}){episodes chapters mediaListEntry{status progress}}}"); put("variables", buildJsonObject { put("id", id.toInt()) }) }.toString(), JSON, "Accept" to "application/json")
        val m = a?.takeIf { it.ok }?.let { runCatching { lax.parseToJsonElement(it.text).jsonObject["data"].o()?.get("Media").o() }.getOrNull() }
        m?.let { val e = it["mediaListEntry"].o(); Place(it.n(if (read) "chapters" else "episodes")?.toInt()?.takeIf { n -> n > 0 }, e.s("status"), e.n("progress")?.toInt()) }
    } else {
        val m = ask(t, if (read) "https://api.myanimelist.net/v2/manga/$id?fields=num_chapters,my_list_status" else "https://api.myanimelist.net/v2/anime/$id?fields=num_episodes,my_list_status", null)?.takeIf { it.ok }?.let { runCatching { lax.parseToJsonElement(it.text).jsonObject }.getOrNull() }
        m?.let { val e = it["my_list_status"].o(); Place(it.n(if (read) "num_chapters" else "num_episodes")?.toInt()?.takeIf { n -> n > 0 }, e.s("status"), e.n(if (read) "num_chapters_read" else "num_episodes_watched")?.toInt()) }
    }
    private suspend fun write(t: Tracker, id: String, status: String, at: Int?, read: Boolean = false): Boolean = if (t == Tracker.AniList) {
        val a = ask(t, "https://graphql.anilist.co", buildJsonObject { put("query", "mutation(\$mediaId:Int,\$status:MediaListStatus,\$progress:Int){SaveMediaListEntry(mediaId:\$mediaId,status:\$status,progress:\$progress){id}}"); put("variables", buildJsonObject { put("mediaId", id.toInt()); put("status", status); at?.let { put("progress", it) } }) }.toString(), JSON, "Accept" to "application/json")
        // It answers well and says in the text that it didn't.
        a != null && a.ok && (runCatching { lax.parseToJsonElement(a.text).jsonObject["errors"] as? JsonArray }.getOrNull()).isNullOrEmpty()
    } else if (read) ask(t, "https://api.myanimelist.net/v2/manga/$id/my_list_status", form("status" to status, "num_chapters_read" to at?.toString()), FORM, method = "PATCH")?.ok == true
    else ask(t, "https://api.myanimelist.net/v2/anime/$id/my_list_status", form("status" to status, "num_watched_episodes" to at?.toString()), FORM, method = "PATCH")?.ok == true
    private suspend fun anime(t: Tracker, w: Watch, ids: Ids, watched: Boolean): Boolean {
        val id = ids.all[t.id]?.takeIf { it.toIntOrNull() != null } ?: return true
        val read = w.manga
        val p = place(t, id, read) ?: return false
        val ani = t == Tracker.AniList
        val planned = if (ani) "PLANNING" else if (read) "plan_to_read" else "plan_to_watch"; val held = if (ani) "PAUSED" else "on_hold"; val current = if (ani) "CURRENT" else if (read) "reading" else "watching"; val done = if (ani) "COMPLETED" else "completed"
        suspend fun set(status: String, at: Int?) = write(t, id, status, at, read)
        // Never over a place a person chose: a second look at a finished show doesn't make it unfinished.
        if (!watched) return if (p.status == null || p.status == planned || p.status == held) set(current, null) else true
        if (w.film) return if (p.status == done) true else set(done, null)
        val n = w.number?.takeIf { it > 0 } ?: return true
        // Counted on across seasons: not this entry's episode.
        if (p.total != null && n > p.total) return true
        if (p.status != null && p.status != planned && (p.at ?: 0) >= n) return true
        return set(if (p.total != null && n >= p.total) done else if (p.status == "REPEATING") "REPEATING" else current, n)
    }
    /** Trakt's own word on whether a title is anime (its genres), kept by title; null where it didn't answer. */
    private val traktSays = HashMap<String, Boolean>()
    private suspend fun traktAnime(w: Watch): Boolean? {
        val (by, id) = w.ids["imdb"]?.let { "imdb" to it } ?: w.ids["tmdb"]?.let { "tmdb" to it } ?: return false
        val kind = if (w.film) "movie" else "show"; val key = "$by/$id/$kind"
        traktSays[key]?.let { return it }
        val a = ask(Tracker.Trakt, "https://api.trakt.tv/search/$by/$id?type=$kind&extended=full", null)?.takeIf { it.ok } ?: return null
        val found = runCatching { (lax.parseToJsonElement(a.text) as? JsonArray)?.firstOrNull()?.o()?.get(kind).o() }.getOrNull()
        return ((found?.get("genres") as? JsonArray).orEmpty().any { (it as? JsonPrimitive)?.contentOrNull == "anime" }).also { traktSays[key] = it }
    }
    private suspend fun tell(t: Tracker, w: Watch, ids: Ids, what: String, progress: Float): Told {
        if (t.choices) {
            val not = logins[t]?.not.orEmpty()
            // Sources often list anime as a series, with no anime list's number: what the numbers found say, and Trakt's own genres, tell.
            val kind = if ("mal" in ids.all || "anilist" in ids.all) Kindof.Anime else w.kind
            if (kind in not) return Told.NotTheirs
            if (Kindof.Anime in not && kind != Kindof.Anime && t == Tracker.Trakt && !w.manga) when (traktAnime(w)) { true -> return Told.NotTheirs; null -> return Told.No; false -> {} }
        }
        if (!theirs(t, w, ids)) return if (ids.failed && (t == Tracker.AniList || t == Tracker.Mal) && t.id !in ids.all) Told.No else Told.NotTheirs
        val ok = when (t) {
            Tracker.Trakt -> trakt(if (what == "watched") "stop" else what, w, if (what == "watched") 1f else progress)
            Tracker.Simkl -> when (what) { "start" -> simkl("add-to-list", w, ids, "watching"); "watched" -> if (!w.film && w.number == null) true else simkl("history", w, ids, null); else -> true }
            else -> when (what) { "start" -> anime(t, w, ids, false); "watched" -> anime(t, w, ids, true); else -> true }
        }
        return if (ok) Told.Yes else Told.No
    }
    /** What is true now and worth nothing later: it begins, or it rests. */
    fun now(w: Watch, what: String, progress: Float) { if (any) scope.launch { val ids = resolve(w); for (t in logins.keys.toList()) runCatching { tell(t, w, ids, what, progress) }.onFailure { if (it is CancellationException) throw it } } }
    /** What mustn't be lost: kept until each has it. */
    fun owe(key: String, w: Watch, watched: Boolean, progress: Float) {
        if (!any || queue.any { it.key == key }) return
        queue = (queue + Due(key, watched, w, progress, platform.now(), profile())).takeLast(200); save()
        scope.launch { send() }
    }
    private fun save() { scope.launch { saving.withLock { val q = queue; withContext(Dispatchers.Default) { platform.write("tracks.json", lax.encodeToString(q)) } } } }
    suspend fun send() {
        if (queue.isEmpty() || sending.isLocked) return
        sending.withLock {
            val now = platform.now()
            // A place told an hour late would lie over a newer one; what was seen stays seen.
            queue = queue.filter { now - it.at < (if (it.watched) 7 * DAY else 3_600_000) && it.tries < 20 }
            for (d in queue.filter { it.profile == of && it.next <= now }) {
                val ids = resolve(d.what); var done = d.done; var failed = false
                for (t in logins.keys.toList()) if (t.id !in done) when (try { tell(t, d.what, ids, if (d.watched) "watched" else "stop", d.progress) } catch (e: CancellationException) { throw e } catch (_: Throwable) { Told.No }) { Told.Yes -> { done = done + t.id; if (d.watched) lists.stale() }; Told.No -> failed = true; Told.NotTheirs -> {} }
                queue = if (!failed) queue.filter { it.key != d.key } else queue.map { if (it.key == d.key) it.copy(done = done, tries = it.tries + 1, next = now + minOf(30_000L shl minOf(it.tries, 8), 2 * 3_600_000L)) else it }
            }
            save()
        }
    }
    internal val waiting get() = queue.size
}

internal fun values(q: String) = q.split('&').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=').let { v -> val out = ArrayList<Byte>(); var i = 0; while (i < v.length) { val h = if (v[i] == '%' && i + 2 < v.length) v.substring(i + 1, i + 3).toIntOrNull(16) else null; if (h != null) { out += h.toByte(); i += 3 } else { out += v[i].toString().encodeToByteArray().toList(); i++ } }; out.toByteArray().decodeToString() } }

// Which anime a title is: only an exact name counts, as what is picked gets written to someone's list.
class Anime(val id: Int, val mal: Int?, val format: String?, val year: Int?, val names: List<String>)
private fun animeOf(o: JsonObject): Anime? { val t = o["title"].o(); return Anime(o.n("id")?.toInt() ?: return null, o.n("idMal")?.toInt(), o.s("format"), (o.n("seasonYear") ?: o["startDate"].o().n("year"))?.toInt(), listOfNotNull(t.s("english"), t.s("romaji"), t.s("native")) + (o["synonyms"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }) }
private val marker = Regex("[\\s\\-–:]*[(\\[]?\\s*(?:english\\s+|eng\\s+)?(?:dub|dubbed|sub|subbed|bd|uncensored)\\s*[)\\]]?\\s*$", RegexOption.IGNORE_CASE)
fun withoutMarkers(title: String): String { var s = title.trim(); while (true) { val n = s.replaceFirst(marker, "").trim(); if (n == s || n.isEmpty()) return s; s = n } }
internal fun plainName(x: String) = withoutMarkers(x).lowercase().replace(Regex("['’‘`´]"), "").replace("&", " and ").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim().replace(Regex("\\b(\\d+)(?:st|nd|rd|th) season\\b"), "season $1").replace(Regex("\\s+"), " ")
fun pickAnime(title: String, year: Int?, film: Boolean, all: List<Anime>): Anime? {
    val want = plainName(title); if (want.isEmpty()) return null
    var pool = all.filter { a -> a.names.any { plainName(it) == want } }
    if (year != null) pool = pool.filter { it.year == year }.ifEmpty { pool.filter { it.year != null && kotlin.math.abs(it.year - year) == 1 } }
    return if (pool.size <= 1) pool.singleOrNull() else pool.filter { (it.format == "MOVIE") == film }.singleOrNull()
}

/** One sitting: begins once, rests, and ends as seen or as left, never both. */
class Viewing(private val to: Trackers, private val scope: CoroutineScope, private val key: String, what: suspend () -> Watch?) {
    private val it = scope.async(start = CoroutineStart.LAZY) { runCatching { what() }.getOrNull() }
    private var begun = false; private var rested = false; private var ended = false
    var seen = false; private set
    private var at = 0f; private var length = 0L; private var same = 0
    private fun go(f: (Watch) -> Unit) { scope.launch { it.await()?.let(f) } }
    /** While it plays. */
    fun playing(positionMs: Long, durationMs: Long) {
        if (ended || positionMs <= 0 || durationMs <= 0) return
        at = (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
        // A stream's length is revised as it opens: nine tenths of the first guess is nothing.
        if (durationMs == length) same++ else { length = durationMs; same = 0 }
        val p = at
        if (!begun || rested) { begun = true; rested = false; if (!seen) go { w -> to.now(w, "start", p) } }
        if (!seen && same >= 2 && finished(positionMs, durationMs)) { seen = true; go { w -> to.owe(key, w, true, 1f) } }
    }
    fun paused() { if (begun && !seen && !ended && !rested) { rested = true; val p = at; go { w -> to.now(w, "pause", p) } } }
    fun finish() { if (ended) return; ended = true; val p = at; if (begun && !seen) go { w -> to.owe(key, w, false, p) } }
}
