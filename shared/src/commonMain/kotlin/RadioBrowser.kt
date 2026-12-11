package com.cinexdr

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.*

/**
 * Radio Browser: internet radio stations the world over, listed by its community; free, no key. Its servers are asked
 * for first (all.api.radio-browser.info), one taken at random and the next on failure, as it asks. Stations are known
 * by their uuid, the same on every server; each one played is counted with it (/json/url), which gives its address.
 */
class RadioBrowser(private val platform: Platform, private val country: () -> String?) : MusicSource {
    override val id = ID
    override val name = "Radio Browser"
    companion object { const val ID = "radio"; private val FALLBACK = listOf("https://de1.api.radio-browser.info", "https://de2.api.radio-browser.info", "https://fi1.api.radio-browser.info") }

    private val agent get() = mapOf("User-Agent" to "CineXDR/$APP_VERSION", "Accept" to "application/json")
    private var servers: List<String>? = null

    private suspend fun servers(): List<String> = servers ?: runCatching {
        val a = platform.send("https://all.api.radio-browser.info/json/servers", agent, null, "GET")
        Json.parseToJsonElement(a.text).jsonArray.mapNotNull { (it as? JsonObject)?.musicText("name") }.distinct().map { "https://$it" }.shuffled()
    }.getOrNull()?.takeIf { it.isNotEmpty() }?.also { servers = it } ?: FALLBACK.shuffled()

    private suspend fun ask(path: String): JsonElement {
        for (s in (servers() + FALLBACK).distinct()) {
            val a = try { platform.send(s + path, agent, null, "GET") } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { null }
            if (a != null && a.ok) runCatching { return Json.parseToJsonElement(a.text) }
            // That server let us down: the next one, and it goes to the end of the list.
            servers = servers?.let { it - s + s }
        }
        throw MusicError(tr("{1} can't be reached", name))
    }

    fun station(o: JsonObject): Song? {
        val id = o.musicText("stationuuid") ?: return null
        if (o.jInt("lastcheckok") == 0) return null
        val where = o.musicText("countrycode")?.let { c -> listOfNotNull(flagOf(c).ifEmpty { null }, countryName(c, Lang.code) ?: o.musicText("country")).joinToString(" ") } ?: o.musicText("country")
        val how = listOfNotNull(o.musicText("codec")?.takeIf { it != "UNKNOWN" }, o.jInt("bitrate")?.takeIf { it > 0 }?.let { tr("{1} kbps", it) }).joinToString(" ").ifEmpty { null }
        return Song(id, plainLabel(o.musicText("name") ?: return null), ID, listOfNotNull(where, how).joinToString(" · ").ifEmpty { null }, null, null, null,
            o.musicText("favicon")?.takeIf { it.startsWith("http") }, 0, live = true, genre = o.musicText("tags")?.substringBefore(','))
    }
    private suspend fun stations(path: String) = (ask(path) as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::station) }.distinctBy { it.title.lowercase() }

    private fun near() = country()?.uppercase()?.takeIf { it.length == 2 }
    private val order = "hidebroken=true&order=clickcount&reverse=true"

    override suspend fun home(): List<MusicShelf> = coroutineScope {
        val here = near()
        val local = here?.let { c -> async { runCatching { stations("/json/stations/search?countrycode=$c&limit=30&$order") }.getOrNull() } }
        val top = async { runCatching { stations("/json/stations/topclick/30?hidebroken=true") }.getOrNull() }
        val voted = async { runCatching { stations("/json/stations/topvote/30?hidebroken=true") }.getOrNull() }
        val out = listOfNotNull(
            local?.await()?.takeIf { it.isNotEmpty() }?.let { MusicShelf(tr("Radio in {1}", listOfNotNull(flagOf(here).ifEmpty { null }, countryName(here, Lang.code) ?: here).joinToString(" ")), it, round = true) },
            top.await()?.takeIf { it.isNotEmpty() }?.let { MusicShelf(tr("Radio heard most"), it, round = true) },
            voted.await()?.takeIf { it.isNotEmpty() }?.let { MusicShelf(tr("Radio liked most"), it, round = true) },
            MusicShelf(tr("Radio by kind"), items = radioTags.map { MusicItem(MusicKind.Stations, "tag:$it", tr(radioTagWord(it)), ID) }),
        )
        if (out.size == 1) throw MusicError(tr("{1} can't be reached", name))
        out
    }

    override suspend fun search(query: String) = MusicFound(stations = stations("/json/stations/search?name=${encodePart(query.trim())}&limit=40&$order"))

    /** [item]'s id is "tag:jazz", "country:SG" or "language:tamil". */
    override suspend fun page(item: MusicItem): MusicPage {
        val (by, what) = item.id.substringBefore(':') to encodePart(item.id.substringAfter(':'))
        val path = when (by) { "country" -> "/json/stations/search?countrycode=$what&limit=100&$order"; "language" -> "/json/stations/search?language=$what&limit=100&$order"; else -> "/json/stations/search?tag=$what&tagExact=true&limit=100&$order" }
        return MusicPage(item, stations(path))
    }

    override suspend fun stream(t: Song): MusicStream {
        val o = ask("/json/url/${encodePart(t.id)}") as? JsonObject
        return MusicStream(o?.musicText("url") ?: throw MusicError(tr("This station isn't there any more")), mapOf("User-Agent" to "CineXDR/$APP_VERSION"))
    }
}
