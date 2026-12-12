package com.cinexdr

import kotlinx.coroutines.*
import kotlinx.serialization.json.*

private fun JsonObject.obj(key: String) = this[key] as? JsonObject
private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.ifBlank { null }

internal fun JsonObject.episodeScore(): Double? =
    listOf(str("imdbRating"), str("rating"), str("vote_average"), obj("rating")?.str("average"))
        .firstNotNullOfOrNull { it?.toDoubleOrNull()?.takeIf { n -> n > 0 && n <= 10 } }

internal fun episodeDate(value: String) = value.take(10).takeIf { it.matches(Regex("""\d{4}-\d{2}-\d{2}""")) }
internal fun episodeMinutes(value: String?): Int? {
    val text = value?.lowercase()?.trim() ?: return null
    val hours = Regex("""(\d+)\s*h""").find(text)?.groupValues?.get(1)?.toIntOrNull()
    val minutes = Regex("""(\d+)\s*m""").find(text)?.groupValues?.get(1)?.toIntOrNull()
    return ((hours ?: 0) * 60 + (minutes ?: text.toIntOrNull() ?: 0)).takeIf { it in 1..1440 }
}

/** Fill missing data without changing any add-on stream IDs, ordering or season numbering. */
internal fun Details.withTvMaze(show: JsonObject): Details {
    val imdb = ids["imdb"] ?: return this
    if (show.obj("externals")?.str("imdb") != imdb) return this
    val id = show.str("id")?.toIntOrNull() ?: return this
    val embedded = show.obj("_embedded") ?: return this
    fun records(key: String) = (embedded[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
    val byNumber = records("episodes").associateBy { it.str("season")?.toIntOrNull() to it.str("number")?.toIntOrNull() }
    fun picture(row: JsonObject) = row.obj("image")?.str("medium")?.takeIf { it.startsWith("https://static.tvmaze.com/") }
    fun normalized(name: String) = name.lowercase().filter { it.isLetterOrDigit() }
    val enriched = episodes.map { episode ->
        val season = episode.season ?: return@map episode
        val number = episode.number ?: return@map episode
        val row = byNumber[season to number] ?: return@map episode
        val title = row.str("name")
        // Specials, split episodes and reordered broadcasts may have the same numbers.
        val named = episode.name?.takeUnless { it.matches(Regex("""(?i)(episode\s*)?\d+""")) }
        if (named != null && title != null && normalized(named) != normalized(title)) return@map episode
        episode.copy(name = named ?: title ?: episode.name, poster = episode.poster ?: picture(row),
            plot = episode.plot ?: row.str("summary")?.let(::plainLabel),
            aired = episode.aired ?: row.str("airdate")?.let(::episodeDate),
            rating = episode.rating ?: row.episodeScore(),
            minutes = episode.minutes ?: episodeMinutes(row.str("runtime")))
    }
    val people = records("cast").mapNotNull { row ->
        val person = row.obj("person") ?: return@mapNotNull null
        Person(person.str("name") ?: return@mapNotNull null, picture(person), row.obj("character")?.str("name"))
    }
    val faces = people.associateBy { normalized(it.name) }
    val filled = cast.map { actor ->
        val match = faces[normalized(actor.name)] ?: return@map actor
        actor.copy(picture = actor.picture ?: match.picture, role = actor.role ?: match.role)
    }.ifEmpty { people.take(20) }
    return copy(episodes = enriched, cast = filled, tvMazeUrl = "https://www.tvmaze.com/shows/$id")
}

/** Run after rendering the add-on data. No add-on URL, key or account information is sent. */
internal suspend fun Details.moreEpisodeInfo(platform: Platform): Details = withContext(Dispatchers.Default) {
    val imdb = ids["imdb"]?.takeIf { it.matches(Regex("tt[0-9]+")) } ?: return@withContext this@moreEpisodeInfo
    try {
        withTimeoutOrNull(12000L) {
            suspend fun read(path: String) = Json.parseToJsonElement(platform.fetch("https://api.tvmaze.com/$path")).jsonObject
            val match = read("lookup/shows?imdb=$imdb")
            val id = match.str("id")?.toIntOrNull() ?: return@withTimeoutOrNull null
            if (match.obj("externals")?.str("imdb") != imdb) return@withTimeoutOrNull null
            withTvMaze(read("shows/$id?embed%5B%5D=episodes&embed%5B%5D=cast"))
        } ?: this@moreEpisodeInfo
    } catch (e: CancellationException) { throw e } catch (_: Exception) { this@moreEpisodeInfo }
}

internal fun Double.oneDecimal() = ((this * 10 + 0.5).toInt() / 10.0).toString()
internal fun Episode.code() = listOfNotNull(season?.let { "S$it" }, number?.let { "E$it" }).joinToString(" ")
internal fun Episode.dateAndTime() = listOfNotNull(aired, minutes?.let { "${it}m" }).joinToString("  ·  ")
internal fun Episode.facts() = listOfNotNull(rating?.let { "★ " + it.oneDecimal() }, dateAndTime().ifEmpty { null }).joinToString("  ·  ")
