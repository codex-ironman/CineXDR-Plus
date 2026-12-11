package com.cinexdr

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** A list of Nuvio scrapers: scripts that find streams for a film or an episode by its TMDB number. */
@Serializable @Immutable data class NuvioList(val url: String, val name: String, val version: String, val scrapers: List<Scraper>, /** Turned the other way than the list has them. */ val turned: List<String> = emptyList(),
    /** What was set in each scraper's own settings, by its id: handed to it as SCRAPER_SETTINGS. */ val values: Map<String, JsonObject> = emptyMap()) {
    fun on(s: Scraper) = s.enabled != (s.id in turned)
    fun settingsOf(s: Scraper) = values[s.id]?.toString() ?: "{}"
}

/** One line of a scraper's own settings, as its onSettings() describes it: a header, a note, text, a number, a choice or a switch. */
@Immutable data class ScraperField(val type: String, val key: String, val label: String, val about: String?, val hint: String?, val secret: Boolean, val default: JsonElement?, val options: List<Pair<String, String>>)

/** The settings a scraper describes, or why there are none: {"layout":[…]} or {"error":…}. */
fun parseScraperForm(text: String): Result<List<ScraperField>> = runCatching {
    val o = lax.parseToJsonElement(text).jsonObject
    o.s("error")?.let { throw IllegalStateException(it) }
    (o["layout"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { f ->
        val type = f.s("type")?.lowercase() ?: "info"
        if (type !in setOf("header", "info", "text", "select", "toggle", "number")) return@mapNotNull null
        val key = f.s("key") ?: f.s("name") ?: ""
        if (type in setOf("text", "select", "toggle", "number") && key.isEmpty()) return@mapNotNull null
        val options = (f["options"] as? JsonArray).orEmpty().mapNotNull { e -> when (e) {
            is JsonObject -> e.s("value")?.let { v -> (e.s("label") ?: v) to v }
            is JsonPrimitive -> e.contentOrNull?.takeIf { it.isNotBlank() }?.let { it to it }
            else -> null
        } }
        if (type == "select" && options.isEmpty()) return@mapNotNull null
        ScraperField(type, key, f.s("label") ?: f.s("title") ?: key, f.s("description"), f.s("placeholder"), (f["isPassword"] as? JsonPrimitive)?.booleanOrNull ?: false, f["defaultValue"] ?: f["default"], options)
    }
}

/** The call that asks a scraper for its settings. */
const val nuvioFormCall = """(async function () {
  try {
    var f = (module.exports && module.exports.onSettings) || globalThis.onSettings;
    if (typeof f !== 'function') { __nuvio_result(JSON.stringify({ layout: [] })); return; }
    var out = await f();
    __nuvio_result(JSON.stringify({ layout: out || [] }));
  } catch (e) { __nuvio_result(JSON.stringify({ error: (e && e.message) ? e.message : String(e) })); }
})();"""
@Serializable @Immutable data class Scraper(val id: String, val name: String, val file: String, val version: String = "", val about: String? = null, val logo: String? = null, val types: List<String> = listOf("movie", "tv"), val languages: List<String> = emptyList(), val enabled: Boolean = true, val settings: Boolean = false, val platforms: List<String> = emptyList(), val not: List<String> = emptyList(),
    /** It says it takes "series": asked for an episode by that word, not "tv", as Nuvio asks it. */ val series: Boolean = false)

private val lax = Json { ignoreUnknownKeys = true }
private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
private fun JsonObject.words(k: String) = (this[k] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

fun nuvioAddress(input: String): String {
    val t = input.trim().let { if (it.startsWith("nuvio://")) "https://" + it.removePrefix("nuvio://") else if ("://" in it) it else "https://$it" }.substringBefore('#')
    return if (t.substringBefore('?').endsWith(".json", true)) t else t.substringBefore('?').trimEnd('/') + "/manifest.json"
}
fun parseNuvio(url: String, text: String): NuvioList? = runCatching {
    val o = lax.parseToJsonElement(text).jsonObject
    val scrapers = (o["scrapers"] as JsonArray).map { it.jsonObject }.mapNotNull { s ->
        val not = s.words("disabledPlatforms").map { it.lowercase() }; val only = s.words("supportedPlatforms").map { it.lowercase() }
        Scraper(
            s.s("id") ?: return@mapNotNull null, s.s("name") ?: return@mapNotNull null, s.s("filename") ?: return@mapNotNull null, s.s("version").orEmpty(), s.s("description"), s.s("logo")?.takeIf { it.startsWith("http") },
            s.words("supportedTypes").map { when (val t = it.lowercase()) { "series", "show", "anime" -> "tv"; "film" -> "movie"; else -> t } }.distinct().ifEmpty { listOf("movie", "tv") },
            s.words("contentLanguage"), (s["enabled"] as? JsonPrimitive)?.booleanOrNull ?: true, (s["hasSettings"] as? JsonPrimitive)?.booleanOrNull ?: false, only, not,
            s.words("supportedTypes").any { it.equals("series", true) },
        )
    }
    if (scrapers.isEmpty()) null else NuvioList(url, o.s("name") ?: url, o.s("version").orEmpty(), scrapers.distinctBy { it.id })
}.getOrNull()

/** A scraper's file, beside its list. */
fun scraperAddress(list: String, file: String): String = if ("://" in file) file else list.substringBefore('?').substringBeforeLast('/') + "/" + file.split('/').joinToString("/") { p ->
    p.encodeToByteArray().joinToString("") { b -> val c = (b.toInt() and 0xff).toChar(); if (c.code < 128 && (c.isLetterOrDigit() || c in "-_.~")) c.toString() else "%" + c.code.toString(16).uppercase().padStart(2, '0') }
}

/** Streams a scraper found, each under one of several names; torrents are left out, and so is a Range of its own (it would be asked of every piece). */
fun parseNuvioStreams(text: String, scraper: String): List<Stream> = runCatching {
    (lax.parseToJsonElement(text).jsonObject["streams"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { o ->
        val inner = listOf("url", "link", "stream", "file").firstNotNullOfOrNull { o[it] as? JsonObject }
        val s = inner ?: o
        fun any(k: String) = s.s(k) ?: o.s(k)
        val hints = (s["behaviorHints"] ?: o["behaviorHints"]) as? JsonObject
        val url = (listOf("url", "link", "stream", "file", "externalUrl").firstNotNullOfOrNull { s.s(it) } ?: hints?.s("directUrl") ?: hints?.s("url"))?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
        fun heads(e: JsonElement?) = (e as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap()?.takeIf { it.isNotEmpty() }
        val headers = (heads(s["headers"] ?: o["headers"]) ?: heads((hints?.get("proxyHeaders") as? JsonObject)?.get("request")) ?: heads(hints?.get("headers")) ?: heads(s["requestHeaders"] ?: o["requestHeaders"]) ?: emptyMap()).filterKeys { !it.equals("Range", true) }
        val label = listOfNotNull(any("name"), any("title")).distinct().joinToString(" ").replace(Regex("\\s+"), " ").ifEmpty { scraper }
        val path = url.substringBefore('?').lowercase(); val type = any("type")?.lowercase()
        Stream(if (label.contains(scraper, true)) label else "$scraper  $label", url, qualityIn(listOfNotNull(any("quality"), label).joinToString(" ")), if (path.endsWith(".m3u8") || type == "hls" || type == "m3u8") "M3U8" else if (path.endsWith(".mpd") || type == "dash") "DASH" else "VIDEO", headers, false, from = scraper)
    }.distinctBy { it.url }
}.getOrDefault(emptyList())

/** The subtitles a scraper's streams come with, each named by its language; one with nothing to say what it is in is just a subtitle. */
fun parseNuvioSubtitles(text: String): List<Subtitle> = runCatching {
    (lax.parseToJsonElement(text).jsonObject["streams"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.flatMap { o -> (o["subtitles"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject } }.mapNotNull { t ->
        val url = t.s("url")?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
        val lang = (t.s("language") ?: t.s("lang") ?: t.s("label") ?: t.s("name"))?.let { plainLabel(languageNamed(it)) }?.ifEmpty { null } ?: tr("Subtitle")
        val headers = (t["headers"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap().orEmpty()
        Subtitle(lang, url, headers, note = t.s("name")?.takeIf { !it.equals(lang, true) })
    }.distinctBy { it.url }
}.getOrDefault(emptyList())

/** The call a run makes: numbers as they are, and nothing where there is none. */
fun nuvioCall(tmdb: String, type: String, season: Int?, episode: Int?): String = """(async function () {
  try {
    var f = (module.exports && module.exports.getStreams) || globalThis.getStreams;
    if (!f) { __nuvio_result(JSON.stringify({ error: 'getStreams not found' })); return; }
    var out = await f(${JsonPrimitive(tmdb)}, ${JsonPrimitive(type)}, ${season ?: "undefined"}, ${episode ?: "undefined"});
    __nuvio_result(JSON.stringify({ streams: out || [] }));
  } catch (e) { __nuvio_result(JSON.stringify({ error: (e && e.message) ? e.message : String(e) })); }
})();"""
