package com.cinexdr

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Immutable data class Page(val items: List<Title>, val more: Boolean)

/** Titles that arrive a page at a time. It ends when the source says so, or when a page brings nothing new. */
@Stable
class Pager(private val scope: CoroutineScope, first: Page?, private val load: suspend (Int) -> Page) {
    var items by mutableStateOf(first?.items.orEmpty().distinctBy { it.url }); private set
    var loading by mutableStateOf(false); private set
    var more by mutableStateOf(first?.more ?: true); private set
    var failed by mutableStateOf<String?>(null); private set
    private var page = if (first == null) 0 else 1
    private var job: Job? = null

    fun next(): Job? {
        if (loading || !more) return job
        loading = true; failed = null
        return scope.launch {
            try {
                val got = load(page + 1)
                page++
                val have = items.mapTo(HashSet()) { it.url }
                val fresh = got.items.filter { have.add(it.url) }
                items = items + fresh
                more = got.more && fresh.isNotEmpty()
            } catch (e: CancellationException) { throw e } catch (t: Throwable) { failed = t.message ?: tr("Could not load more") } finally { loading = false }
        }.also { job = it }
    }
    fun stop() { job?.cancel(); more = false }
}

@Immutable data class Choice(val value: String, val label: String)
@Immutable data class CategoryFilter(val key: String, val name: String, val options: List<Choice>)
@Immutable data class Category(val id: String, val name: String, val filters: List<CategoryFilter>, val sorts: List<Choice>)
