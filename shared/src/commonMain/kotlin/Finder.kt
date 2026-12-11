package com.cinexdr

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

@Stable class Found(val source: Source, val pager: Pager)

/**
 * A search that outlives its page: opening a title and coming back finds it where it was, still running. Every source has its
 * own time, so one that hangs costs the others nothing.
 */
@Stable
class Finder(private val scope: CoroutineScope, private val atOnce: Int, private val patienceMs: Long = 25_000, private val ask: suspend (Source, String) -> Pager?) {
    var query by mutableStateOf(""); private set
    var results by mutableStateOf<List<Found>>(emptyList()); private set
    var total by mutableIntStateOf(0); private set
    var answered by mutableIntStateOf(0); private set
    var failed by mutableIntStateOf(0); private set
    val busy get() = answered < total
    private var job: Job? = null

    /** [other]: the same title in other letters, for sources that list it so. */
    fun run(text: String, sources: List<Source>, other: String? = null) {
        val q = text.trim()
        job?.cancel()
        query = q; results = emptyList(); answered = 0; failed = 0
        total = if (q.isEmpty()) 0 else sources.size
        if (q.isEmpty()) return
        val place = sources.withIndex().associate { it.value.id to it.index }
        job = scope.launch {
            val gate = Semaphore(atOnce)
            for (s in sources) launch {
                gate.withPermit {
                    try {
                        val o = other?.trim()?.takeIf { it.isNotEmpty() && !it.equals(q, true) }
                        val ways = if (o == null) listOf(q) else if (s.lang?.startsWith("en") == true) listOf(q, o) else listOf(o, q)
                        val pager = withTimeout(patienceMs) { ways.firstNotNullOfOrNull { ask(s, it) } }
                        // In the sources' own order, so rows don't jump about as slower ones come in above.
                        if (pager != null) results = (results + Found(s, pager)).sortedBy { place[it.source.id] }
                    } catch (_: TimeoutCancellationException) { failed++ } catch (e: CancellationException) { throw e } catch (_: Throwable) { failed++ }
                    answered++
                }
            }
        }
    }
}
