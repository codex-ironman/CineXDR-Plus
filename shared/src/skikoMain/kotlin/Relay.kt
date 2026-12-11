package com.cinexdr

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*

/** The engine fetches it, with what the source does to its requests; null where it does nothing. */
internal suspend fun engineRelay(engine: suspend (String) -> String, url: String, headers: Map<String, String>, of: String, always: Boolean = false): String? = if (!url.startsWith("http")) null else withTimeoutOrNull(15_000) { runCatching {
    val ask = buildJsonObject { put("id", 1); put("method", "relay"); putJsonObject("params") { put("url", url); put("of", of); if (always) put("always", true); putJsonObject("headers") { headers.forEach { (k, v) -> put(k, v) } } } }
    ((Json.parseToJsonElement(engine(ask.toString())).jsonObject["result"] as? JsonObject)?.get("url") as? JsonPrimitive)?.takeIf { it.isString }?.content
}.getOrNull() }
