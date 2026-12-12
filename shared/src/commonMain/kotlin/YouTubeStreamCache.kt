package com.cinexdr

import kotlinx.coroutines.*

/**
 * One request per video, shared by a press, the watch page and fullscreen.
 * All state belongs to the UI thread. Only the stream URLs are prefetched.
 */
internal class YouTubeStreamCache(
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val network: () -> Long = { 0L },
    private val load: suspend (String) -> Streams?,
) {
    private class Request {
        lateinit var job: Deferred<Streams?>
        var viewers = 0
    }

    private val ready = linkedMapOf<String, Pair<Long, Streams>>()
    private val active = mutableMapOf<String, Request>()
    private var warming: String? = null
    private var networkId = 0L

    private fun checkNetwork() {
        val current = network()
        if (current == networkId) return
        networkId = current
        ready.clear()
        warming?.let(::cancelWarm)
        // Existing viewers can finish, but new viewers need URLs for the current network.
        active.clear()
    }

    private fun cached(id: String): Streams? {
        val entry = ready[id] ?: return null
        if (now() - entry.first in 0L until 3 * 3_600_000L) return entry.second
        ready.remove(id)
        return null
    }

    private fun request(id: String): Request {
        val requestedOn = networkId
        val request = Request()
        active[id] = request
        request.job = scope.async(start = CoroutineStart.LAZY) {
            try {
                val streams = load(id)
                ensureActive()
                if (requestedOn == networkId && active[id] === request && streams != null && streams.links.isNotEmpty()) {
                    ready[id] = now() to streams
                    if (ready.size > 40) ready.remove(ready.keys.first())
                }
                streams
            } catch (e: CancellationException) {
                ensureActive()
                null
            } catch (e: Exception) {
                println("CineXDR-YT $id visionOS request failed: ${e::class.simpleName}")
                null
            } finally {
                if (active[id] === request) {
                    active.remove(id)
                    if (warming == id) warming = null
                }
            }
        }
        return request
    }

    fun warm(id: String, idle: Boolean = false) {
        checkNetwork()
        if (id in active || cached(id) != null || (idle && active.isNotEmpty())) return
        warming?.let(::cancelWarm)
        warming = id
        request(id).job.start()
    }

    fun cancelWarm(id: String) {
        if (warming != id) return
        warming = null
        active.remove(id)?.job?.cancel()
    }

    fun forget(id: String) { ready.remove(id) }

    suspend fun play(id: String): Streams? {
        checkNetwork()
        if (warming == id) warming = null else warming?.let(::cancelWarm)
        cached(id)?.let {
            println("CineXDR-YT $id visionOS cache hit")
            return it
        }
        val request = active[id] ?: request(id)
        request.viewers++
        return try {
            request.job.await()
        } finally {
            request.viewers--
            if (request.viewers == 0) {
                if (active[id] === request) active.remove(id)
                request.job.cancel()
            }
        }
    }
}
