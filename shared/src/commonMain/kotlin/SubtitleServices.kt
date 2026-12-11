package com.cinexdr

import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** A person's own accounts with subtitle services. They stay on this device. */
@Serializable data class Keys(val osKey: String = "", val osName: String = "", val osPassword: String = "", val subdl: String = "", val subsource: String = "", val tmdb: String = "",
    /** Debrid services: Real-Debrid, AllDebrid, TorBox. */ val rd: String = "", val ad: String = "", val torbox: String = "",
    /** A person's own IntroDB key, for skip times sent in their name; without it they go with CineXDR+'s. */ val introDb: String = "")

class Answer(val code: Int, val bytes: ByteArray) { val ok get() = code in 200..299; val text get() = bytes.decodeToString() }

private val lax = Json { ignoreUnknownKeys = true }
private fun JsonElement?.obj() = this as? JsonObject
private fun JsonElement?.list() = (this as? JsonArray).orEmpty()
private fun JsonElement?.str() = (this as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
private fun JsonElement?.int() = (this as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt()
private fun parse(text: String): JsonElement? = runCatching { lax.parseToJsonElement(text) }.getOrNull()
private fun enc(x: String) = x.encodeToByteArray().joinToString("") { b -> val c = (b.toInt() and 0xff).toChar(); if (c.code < 128 && (c.isLetterOrDigit() || c in "-_.~")) c.toString() else "%" + c.code.toString(16).uppercase().padStart(2, '0') }

/** A language as each service files it. */
private fun code(language: String) = languagesOf[language]?.first() ?: "en"
private fun osLanguages(l: String) = when (code(l)) { "zh" -> "ze,zh-cn,zh-tw"; "pt" -> "pt-br,pt-pt"; else -> code(l) }
private fun subdlLanguages(l: String) = when (code(l)) { "zh" -> "zh,zh_bg"; "pt" -> "pt,br_pt"; else -> code(l) }
private fun sourceLanguages(l: String) = when (code(l)) {
    "zh" -> "chinese,chinese_simplified,chinese_traditional,chinese_bg_code,big_5_code,chinese_bilingual"
    "pt" -> "portuguese,brazillian_portuguese"; "fa" -> "farsi_persian"; else -> l.lowercase()
}

/** What a search finds is kept as an address of its own kind ("os:123"); the file is fetched when it is chosen. */
fun parseOs(text: String, language: String): List<Subtitle> = parse(text).obj()?.get("data").list().mapNotNull { e ->
    val a = e.obj()?.get("attributes").obj() ?: return@mapNotNull null
    val file = a["files"].list().firstOrNull().obj()?.get("file_id").int() ?: return@mapNotNull null
    Subtitle(language, "os:$file", kind = "srt", note = listOfNotNull("OpenSubtitles", a["release"].str() ?: a["feature_details"].obj()?.get("movie_name").str()).joinToString("  ·  "))
}

/** SubDL lists a season's other episodes too: one that names an episode must name this one, and a pack comes after. */
fun parseSubdl(text: String, language: String, episode: Int?): List<Subtitle> {
    val o = parse(text).obj() ?: return emptyList()
    if ((o["status"] as? JsonPrimitive)?.booleanOrNull != true) return emptyList()
    return o["subtitles"].list().mapNotNull { it.obj() }.mapNotNull { s ->
        val own = s["episode"].int() ?: 0; val from = s["episode_from"].int() ?: 0; val to = s["episode_end"].int() ?: 0
        val fit = if (episode == null || own == 0 && from == 0) 1 else if (own > 0) (if (own == episode) 0 else return@mapNotNull null) else if (episode in from..to) 1 else return@mapNotNull null
        val url = s["url"].str() ?: return@mapNotNull null
        fit to Subtitle(language, "subdl:https://dl.subdl.com/" + url.substringBefore('?').removePrefix("/"), kind = "srt", note = listOfNotNull("SubDL", s["release_name"].str() ?: s["name"].str()).joinToString("  ·  "))
    }.sortedBy { it.first }.map { it.second }
}

/** SubSource lists each season as a title of its own. */
fun sourceTitle(text: String, season: Int?): String? {
    val all = parse(text).obj()?.get("data").list().mapNotNull { it.obj() }
    val first = all.firstOrNull() ?: return null
    val it = if (season == null) first else all.firstOrNull { x -> x["title"].str().equals(first["title"].str(), true) && x["season"].int() == season } ?: first
    return it["movieId"].str() ?: it["id"].str()
}
fun namesEpisode(name: String, season: Int?, episode: Int?): Boolean {
    if (episode == null) return true
    Regex("(?i)\\bs(\\d{1,2})[\\s._-]*e(\\d{1,3})\\b").find(name)?.let { return it.groupValues[2].toInt() == episode && (season == null || it.groupValues[1].toInt() == season) }
    return Regex("(?i)\\b(?:e|ep|episode)[\\s._-]*0*(\\d{1,3})\\b").find(name)?.let { it.groupValues[1].toInt() == episode } ?: false
}
fun parseSource(text: String, language: String, season: Int?, episode: Int?): List<Subtitle> {
    val data = parse(text).obj()?.get("data")
    return (data.obj()?.get("results") ?: data).list().mapNotNull { it.obj() }.mapNotNull { s ->
        val names = when (val r = s["releaseInfo"] ?: s["release_name"]) { is JsonArray -> r.mapNotNull { it.str() }; else -> listOfNotNull(r.str()) }
        val name = names.firstOrNull { namesEpisode(it, season, episode) } ?: if (episode == null) "" else return@mapNotNull null
        Subtitle(language, "subsource:" + (s["subtitleId"].str() ?: s["id"].str() ?: return@mapNotNull null), kind = "srt", note = listOfNotNull("SubSource", name.ifEmpty { null }).joinToString("  ·  "))
    }
}

/** The file of an archive that is for this episode: the one that names it, else the only one, else the first. */
fun pickFile(names: List<String>, season: Int?, episode: Int?): String? {
    val real = names.filter { n -> n.substringAfterLast('.').lowercase() in setOf("srt", "ass", "ssa", "vtt") && !n.substringAfterLast('/').startsWith('.') && "__MACOSX" !in n }
    return if (episode == null) real.firstOrNull() else real.firstOrNull { namesEpisode(it.substringAfterLast('/'), season, episode) } ?: real.singleOrNull()
}

class SubtitleServices(private val platform: Platform, private val keys: () -> Keys) {
    private var token: Pair<String, String>? = null
    private var base = "https://api.opensubtitles.com/api/v1"
    private fun osHead() = mapOf("Api-Key" to keys().osKey, "User-Agent" to "CineXDR v0.1", "Accept" to "application/json", "Content-Type" to "application/json")
    private suspend fun login(): Map<String, String> {
        val k = keys()
        if (k.osName.isEmpty() || k.osPassword.isEmpty()) return osHead()
        val who = k.osName + "\n" + k.osPassword
        if (token?.first != who) {
            val a = platform.send("https://api.opensubtitles.com/api/v1/login", osHead(), buildJsonObject { put("username", k.osName); put("password", k.osPassword) }.toString())
            val o = parse(a.text).obj()
            token = o?.get("token").str()?.let { who to it }
            o?.get("base_url").str()?.let { base = "https://" + it.removePrefix("https://").substringBefore('/') + "/api/v1" }
        }
        return osHead() + listOfNotNull(token?.let { "Authorization" to "Bearer ${it.second}" })
    }

    val any get() = keys().let { it.osKey.isNotEmpty() || it.subdl.isNotEmpty() || it.subsource.isNotEmpty() }

    /** From every service that has a key; one that fails is left out. */
    suspend fun search(m: Match, season: Int, episode: Int, language: String): List<Subtitle> = coroutineScope {
        val s = season.takeIf { !m.film }; val e = episode.takeIf { !m.film }; val k = keys()
        suspend fun safe(block: suspend () -> List<Subtitle>) = try { withTimeout(15_000) { block() } } catch (x: TimeoutCancellationException) { emptyList() } catch (x: CancellationException) { throw x } catch (_: Throwable) { emptyList() }
        listOfNotNull(
            if (k.osKey.isEmpty()) null else async { safe {
                val id = m.imdb.removePrefix("tt").trimStart('0')
                // In the alphabet's order, as they ask.
                val q = if (e == null) "imdb_id=$id&languages=${osLanguages(language)}" else "episode_number=$e&languages=${osLanguages(language)}&parent_imdb_id=$id&season_number=$s"
                parseOs(platform.send("$base/subtitles?$q", login(), null).text, language)
            } },
            if (k.subdl.isEmpty()) null else async { safe {
                parseSubdl(platform.send("https://api.subdl.com/api/v1/subtitles?api_key=${enc(k.subdl)}&imdb_id=${m.imdb}&languages=${subdlLanguages(language)}&subs_per_page=30" + (if (e != null) "&season_number=$s&episode_number=$e" else ""), emptyMap(), null).text, language, e)
            } },
            if (k.subsource.isEmpty()) null else async { safe {
                val head = mapOf("X-API-Key" to k.subsource)
                val id = sourceTitle(platform.send("https://api.subsource.net/api/v1/movies/search?searchType=imdb&imdb=${m.imdb}", head, null).text, s) ?: return@safe emptyList()
                parseSource(platform.send("https://api.subsource.net/api/v1/subtitles?movieId=${enc(id)}&limit=100&language=${enc(sourceLanguages(language))}", head, null).text, language, s, e)
            } },
        ).awaitAll().flatMap { it.take(12) }
    }

    /** The file behind what a search found. */
    suspend fun fetch(o: Subtitle, season: Int?, episode: Int?): Subtitle = withTimeout(25_000) {
        val k = keys()
        when {
            o.url.startsWith("os:") -> {
                val a = platform.send("$base/download", login(), buildJsonObject { put("file_id", o.url.removePrefix("os:").toInt()) }.toString())
                val x = parse(a.text).obj()
                o.copy(url = x?.get("link").str() ?: throw EngineError(x?.get("message").str() ?: tr("OpenSubtitles gave no file")))
            }
            o.url.startsWith("subdl:") || o.url.startsWith("subsource:") -> {
                val a = if (o.url.startsWith("subdl:")) platform.send(o.url.removePrefix("subdl:"), emptyMap(), null)
                    else platform.send("https://api.subsource.net/api/v1/subtitles/${enc(o.url.removePrefix("subsource:"))}/download", mapOf("X-API-Key" to k.subsource), null)
                if (!a.ok) throw EngineError(tr("It gave no file ({1})", a.code))
                val files = platform.unzip(a.bytes)
                // Not an archive: the file itself.
                val name = if (files.isEmpty()) null else pickFile(files.map { it.first }, season, episode) ?: throw EngineError(tr("That archive has no file for this episode"))
                val bytes = files.firstOrNull { it.first == name }?.second ?: a.bytes
                val kind = name?.substringAfterLast('.')?.lowercase() ?: "srt"
                o.copy(url = platform.keep("subtitle.$kind", bytes), kind = kind)
            }
            else -> o
        }
    }

    /** Null is well; otherwise what is wrong. */
    suspend fun check(service: String): String? = try {
        withTimeout(15_000) {
            val k = keys()
            when (service) {
                "os" -> if (k.osName.isEmpty()) platform.send("$base/subtitles?imdb_id=1375666&languages=en", osHead(), null).let { if (it.ok) null else tr("That key wasn't accepted ({1})", it.code) }
                    else { token = null; login(); if (token != null) null else tr("The key, name or password wasn't accepted") }
                "subdl" -> { val a = platform.send("https://api.subdl.com/api/v1/subtitles?api_key=${enc(k.subdl)}&film_name=Inception&languages=en", emptyMap(), null); if ((parse(a.text).obj()?.get("status") as? JsonPrimitive)?.booleanOrNull == true) null else tr("That key wasn't accepted ({1})", a.code) }
                // Nothing to send: a key it knows is asked for what to submit, one it doesn't is turned away first.
                "introdb" -> platform.send("https://api.introdb.app/submit", mapOf("X-API-Key" to k.introDb, "Content-Type" to "application/json"), "{}", "POST").let { if (it.code == 401 || it.code == 403) tr("That key wasn't accepted") else if (it.code == 400 || it.ok) null else tr("It didn't answer") }
                "tmdb" -> platform.send("https://api.themoviedb.org/3/configuration?api_key=${enc(k.tmdb)}", emptyMap(), null).let { if (it.ok) null else if (k.tmdb.length > 60) tr("That is the read access token. Use the API key, the shorter one") else tr("That key wasn't accepted") }
                else -> platform.send("https://api.subsource.net/api/v1/movies/search?searchType=text&q=Inception", mapOf("X-API-Key" to k.subsource), null).let { if (it.ok) null else tr("That key wasn't accepted ({1})", it.code) }
            }
        }
    } catch (x: TimeoutCancellationException) { tr("It didn't answer") } catch (x: CancellationException) { throw x } catch (_: Throwable) { tr("It didn't answer") }
}
