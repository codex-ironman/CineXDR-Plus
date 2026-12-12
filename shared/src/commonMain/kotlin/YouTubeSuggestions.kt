package com.cinexdr

import kotlinx.serialization.json.*

internal fun youtubeSuggestionUrl(query: String, language: String): String =
    "https://suggestqueries.google.com/complete/search?client=firefox&ds=yt&hl=" +
        encodePart(language.substringBefore('-').ifBlank { "en" }) + "&q=" + encodePart(query)

internal fun youtubeSuggestions(response: String, query: String): List<String> {
    val root = runCatching { Json.parseToJsonElement(response) as? JsonArray }.getOrNull()
    val items = root?.getOrNull(1) as? JsonArray ?: return emptyList()
    return items.mapNotNull { item ->
        val value = if (item is JsonArray) item.firstOrNull() else item
        (value as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
    }.filter { it.isNotEmpty() && !it.equals(query, ignoreCase = true) }
        .distinctBy { it.lowercase() }.take(5)
}

/** Screen-local only. Never persist typed prefixes or send local titles to autocomplete. */
internal class SuggestionCache {
    private val answers = linkedMapOf<String, List<String>>()

    fun save(term: String, values: List<String>) {
        if (values.isEmpty()) return
        answers[term.lowercase()] = values
        if (answers.size > 32) answers.remove(answers.keys.first())
    }

    fun exact(term: String) = answers[term.lowercase()]

    fun matches(term: String, local: List<String>): List<String> {
        if (term.isBlank()) return emptyList()
        val key = term.lowercase()
        val online = exact(term) ?: answers.keys
            .filter { key.startsWith(it) }.maxByOrNull { it.length }
            ?.let { answers[it] }?.filter { it.startsWith(term, ignoreCase = true) }.orEmpty()
        val titles = local.asSequence().map { it.trim() }
            .filter { it.contains(term, ignoreCase = true) && !it.equals(term, ignoreCase = true) }
            .distinctBy { it.lowercase() }.sortedByDescending { it.startsWith(term, ignoreCase = true) }.take(5).toList()
        return (titles.take(2) + online + titles.drop(2))
            .filterNot { it.equals(term, ignoreCase = true) }
            .distinctBy { it.lowercase() }.take(5)
    }
}
