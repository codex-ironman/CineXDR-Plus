package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun SearchSuggestions(term: String, local: List<String>, cache: SuggestionCache, edge: Dp, select: (String) -> Unit) {
    if (term.isBlank()) return
    val platform = LocalStore.current.platform
    var suggestions by remember(term, local, cache) { mutableStateOf(cache.matches(term, local)) }
    LaunchedEffect(term, local, cache) {
        if (cache.exact(term) != null) return@LaunchedEffect
        delay(90)
        val values = try {
            withTimeoutOrNull(3500L) {
                val response = platform.fetchSuggestions(youtubeSuggestionUrl(term, platform.language))
                youtubeSuggestions(response, term)
            }.orEmpty()
        } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
        cache.save(term, values)
        suggestions = cache.matches(term, local)
    }
    if (suggestions.isEmpty()) return
    Column(Modifier.padding(horizontal = edge).background(Ink.raised, RoundedCornerShape(18.dp))) {
        for (suggestion in suggestions) Row(Modifier.fillMaxWidth().pressable(12.dp) { select(suggestion) }
            .padding(horizontal = 16.dp).heightIn(min = 46.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.search, 16.dp, Ink.mute)
            Txt(suggestion, LocalType.current.label, Modifier.weight(1f), 1)
        }
    }
}
