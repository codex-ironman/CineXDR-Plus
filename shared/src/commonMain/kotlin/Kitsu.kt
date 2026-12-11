package com.cinexdr

import kotlinx.coroutines.*
import kotlinx.serialization.json.*

/**
 * Anime's episodes on Kitsu: a picture and a name for each. Kitsu keeps a show's seasons apart as MyAnimeList does, so a
 * source's anime (known by its MyAnimeList or AniList id) is found there with its episodes counted as the source counts them,
 * which TMDB, with every season under one show, doesn't. No key is needed.
 */
class Kitsu(private val platform: Platform) {
    private val base = "https://kitsu.io/api/edge"
    private val loose = Json { ignoreUnknownKeys = true }
    private fun JsonElement?.o() = this as? JsonObject
    private fun JsonElement?.s() = (this as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
    // Its [] written out: not every system's requests take them as they are.
    private suspend fun get(url: String): JsonObject = withContext(Dispatchers.Default) { withTimeout(15_000) { loose.parseToJsonElement(platform.fetch(url.replace("[", "%5B").replace("]", "%5D"))).jsonObject } }

    private val ids = HashMap<String, String?>()
    /**
     * Kitsu's anime for a MyAnimeList id, else an AniList one; null where it has none. A new show is often linked on Kitsu
     * to AniList alone: where only a MyAnimeList id is known and Kitsu doesn't have it, AniList is asked which of its own that is.
     */
    suspend fun animeOf(mal: String?, anilist: String?): String? {
        for ((site, id) in listOf("myanimelist/anime" to mal, "anilist/anime" to anilist)) {
            if (id.isNullOrBlank()) continue
            mapped(site, id)?.let { return it }
        }
        if (mal.isNullOrBlank() || !anilist.isNullOrBlank()) return null
        val other = anilistOf(mal) ?: return null
        return mapped("anilist/anime", other)
    }
    private suspend fun mapped(site: String, id: String): String? {
        val k = "$site/$id"
        if (k in ids) return ids[k]
        val found = (get("$base/mappings?filter[externalSite]=$site&filter[externalId]=$id&include=item")["included"] as? JsonArray).orEmpty()
            .firstOrNull { it.o()?.get("type").s() == "anime" }.o()?.get("id").s()
        ids[k] = found
        return found
    }
    private val anilists = HashMap<String, String?>()
    /** AniList's id for a MyAnimeList one; null where it has none or doesn't answer (asked again next time then). */
    private suspend fun anilistOf(mal: String): String? {
        if (mal in anilists) return anilists[mal]
        val id = mal.toIntOrNull() ?: return null
        val a = withContext(Dispatchers.Default) { withTimeout(15_000) { platform.send("https://graphql.anilist.co", mapOf("Content-Type" to "application/json", "Accept" to "application/json"),
            buildJsonObject { put("query", "{Media(idMal:$id,type:ANIME){id}}") }.toString()) } }
        if (!a.ok && a.code != 404) return null
        return runCatching { loose.parseToJsonElement(a.text).jsonObject["data"].o()?.get("Media").o()?.get("id").s() }.getOrNull().also { anilists[mal] = it }
    }

    private val about = HashMap<String, AnimeAbout?>()
    /** When [anime] began, its names and whether it is a film: what TMDB is asked by, so AniList, which allows few asks a minute, needn't be. */
    suspend fun about(anime: String): AnimeAbout? {
        if (anime in about) return about[anime]
        val a = get("$base/anime/$anime?fields[anime]=startDate,titles,canonicalTitle,subtype")["data"].o()?.get("attributes").o()
        val start = a?.get("startDate").s()?.split('-')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 3 }
        val names = listOfNotNull(a?.get("titles").o()?.get("en").s(), a?.get("titles").o()?.get("en_us").s(), a?.get("canonicalTitle").s(), a?.get("titles").o()?.get("en_jp").s()).distinct()
        return start?.let { (y, m, d) -> AnimeAbout(y, m, d, names, a?.get("subtype").s() == "movie") }.also { about[anime] = it }
    }

    private val pages = HashMap<String, Map<Int, EpisodeLook>>()
    /** Its episodes in Kitsu's pages of 20 that hold [numbers], by number; the pages already asked for aren't asked again. */
    suspend fun episodesOf(anime: String, numbers: Collection<Int>): Map<Int, EpisodeLook> = coroutineScope {
        val wanted = numbers.filter { it > 0 }.map { (it - 1) / 20 }.distinct()
        val asked = wanted.filter { "$anime/$it" !in pages }.take(8).map { p -> async { p to runCatching { page(anime, p) }.getOrNull() } }.awaitAll()
        for ((p, got) in asked) if (got != null) pages["$anime/$p"] = got
        wanted.flatMap { pages["$anime/$it"].orEmpty().entries }.associate { it.key to it.value }
    }
    private suspend fun page(anime: String, p: Int): Map<Int, EpisodeLook> {
        val o = get("$base/anime/$anime/episodes?page[limit]=20&page[offset]=${p * 20}&sort=number&fields[episodes]=number,canonicalTitle,thumbnail,synopsis")
        return (o["data"] as? JsonArray).orEmpty().mapNotNull { it.o()?.get("attributes").o() }.mapNotNull { a ->
            val n = (a["number"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
            // Older ones have only the original (up to 1920 wide): drawn at the size shown, as the others are.
            val pic = a["thumbnail"].o()?.let { t -> (if (platform.lowMemory) listOf("small", "medium", "original") else listOf("medium", "large", "small", "original")).firstNotNullOfOrNull { t[it].s() } }
            val name = a["canonicalTitle"].s()?.takeUnless { Regex("(?i)^(episode|ep\\.?)\\s*\\d+$").matches(it) }
            n to EpisodeLook(name, pic, a["synopsis"].s())
        }.toMap()
    }
}

/** An anime's first day and its names (English first), as Kitsu or AniList has them. */
class AnimeAbout(val year: Int, val month: Int, val day: Int, val names: List<String>, val film: Boolean)
