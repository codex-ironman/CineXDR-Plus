package com.cinexdr

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A stream that played, with the subtitles it came with, and when. */
@Serializable data class KeptLink(val stream: Stream, val subtitles: List<Subtitle> = emptyList(), val at: Long)

/**
 * The link each episode last played with, so it plays again at once instead of being looked for anew: on this device only,
 * as a source's links are often for one address and a while. The latest [MOST] are kept, in links.json.
 */
class LastLinks(private val platform: Platform, private val scope: CoroutineScope) {
    private val json = Json { ignoreUnknownKeys = true }
    private var all: MutableMap<String, KeptLink>? = null
    private val writing = Mutex()

    private suspend fun read(): MutableMap<String, KeptLink> = all ?: (platform.read(FILE)?.takeIf { it.isNotEmpty() }
        ?.let { runCatching { json.decodeFromString<Map<String, KeptLink>>(it) }.getOrNull() }.orEmpty().toMutableMap()).also { all = it }

    /** The one [key] played with, while it is younger than [hours]. */
    suspend fun of(key: String, hours: Int): Streams? = withContext(Dispatchers.Default) {
        val k = writing.withLock { read()[key] }?.takeIf { platform.now() - it.at < hours * 3_600_000L } ?: return@withContext null
        Streams(listOf(k.stream), k.subtitles)
    }

    fun keep(key: String, stream: Stream, subtitles: List<Subtitle>) = scope.launch(Dispatchers.Default) {
        writing.withLock {
            val m = read()
            m.remove(key); m[key] = KeptLink(stream, subtitles, platform.now())
            m.keys.toList().dropLast(MOST).forEach(m::remove)
            runCatching { platform.write(FILE, json.encodeToString(m.toMap())) }
        }
    }

    /** It didn't play: looked for anew next time too. */
    fun forget(key: String) = scope.launch(Dispatchers.Default) {
        writing.withLock { val m = read(); if (m.remove(key) != null) runCatching { platform.write(FILE, json.encodeToString(m.toMap())) } }
    }

    companion object { const val FILE = "links.json"; const val MOST = 300 }
}
