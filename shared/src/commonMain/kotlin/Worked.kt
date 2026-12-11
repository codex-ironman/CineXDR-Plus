package com.cinexdr

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** How a source has done when looked in for another's title: times asked, times it had streams, times one of them played. */
@Serializable data class Tally(val asked: Int = 0, val gave: Int = 0, val played: Int = 0) {
    /** Higher is better; one never asked is 0.5, between one that has never had anything and one that has. */
    val score get() = (gave + 2.0 * played + 1) / (asked + 2)
    /** Lately counts most: past [MOST] asks it is halved, so a site that has changed or gone falls back soon enough. */
    fun halved() = if (asked < MOST) this else Tally(asked / 2, gave / 2, played / 2)
    companion object { const val MOST = 40 }
}

/** The kind of title, as sources differ most by it: anime, Asian drama, or the rest. */
fun kindOf(type: String?) = when (type) {
    "Anime", "AnimeMovie", "OVA" -> "anime"
    "AsianDrama" -> "asian"
    else -> "other"
}

/**
 * Which sources found streams for others' titles, and which of those played, by kind of title: those that do are asked first
 * next time. And which hosts' streams showed their picture and which failed ([tried]), for [ranked] to put first those that play. On this device only (sources-worked.json), as what reaches a site differs by network and country.
 */
class Worked(private val platform: Platform, private val scope: CoroutineScope) {
    private val json = Json { ignoreUnknownKeys = true }
    /** By source id, then kind ("" for every kind). */
    private var all: MutableMap<String, MutableMap<String, Tally>>? = null
    private val writing = Mutex()

    private suspend fun read() = all ?: (platform.read(FILE)?.takeIf { it.isNotEmpty() }
        ?.let { runCatching { json.decodeFromString<Map<String, Map<String, Tally>>>(it) }.getOrNull() }.orEmpty()
        .mapValues { it.value.toMutableMap() }.toMutableMap()).also { all = it }

    /** Each source's score for [kind]: its own of that kind once it has been asked a few times for it, else of every kind. */
    suspend fun scores(ids: List<String>, kind: String): Map<String, Double> = writing.withLock {
        val m = read()
        ids.associateWith { id -> val of = m[id]; (of?.get(kind)?.takeIf { it.asked >= 3 } ?: of?.get("") ?: Tally()).score }
    }

    /** By host, what [hostRecord] reads without waiting: kept up as hosts are tried, once the file has been read. */
    private var hosts: Map<String, Tally> = emptyMap()
    private fun seen(m: Map<String, MutableMap<String, Tally>>) { hosts = m.filterKeys { it.startsWith(HOST) }.mapNotNull { (k, v) -> v[""]?.let { k.removePrefix(HOST) to it } }.toMap() }

    /** Read before streams are ranked, so what was learnt before counts from the first. */
    suspend fun load() { if (all == null) writing.withLock { seen(read()) } }

    /** How streams from [host] have done here: null where none has been tried. */
    fun hostRecord(host: String): HostRecord? = hosts[host]?.let { HostRecord(it.score, it.asked >= 3 && it.played == 0) }

    /** A stream from [host] was tried: [played] whether its picture showed. */
    fun tried(host: String, played: Boolean) = change(HOST + host, "") { val p = if (played) 1 else 0; Tally(it.asked + 1, it.gave + p, it.played + p).halved() }

    /** [id] was asked; [gave] whether it had streams. */
    fun asked(id: String, kind: String, gave: Boolean) = change(id, kind) { Tally(it.asked + 1, it.gave + if (gave) 1 else 0, it.played).halved() }

    /** One of [id]'s streams showed its picture. */
    fun played(id: String, kind: String) = change(id, kind) { it.copy(played = it.played + 1) }

    private fun change(id: String, kind: String, how: (Tally) -> Tally) = scope.launch(Dispatchers.Default) {
        writing.withLock {
            val of = read().getOrPut(id) { mutableMapOf() }
            for (k in listOf(kind, "").distinct()) of[k] = how(of[k] ?: Tally())
            if (id.startsWith(HOST)) seen(all!!)
            runCatching { platform.write(FILE, json.encodeToString(all!!.toMap())) }
        }
    }

    companion object { const val FILE = "sources-worked.json"; /** Hosts are kept beside sources, by this before their name. */ const val HOST = "@" }
}
