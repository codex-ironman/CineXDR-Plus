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
