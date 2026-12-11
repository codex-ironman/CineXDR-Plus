package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.*

/** A line under the search box: a search made before, a title of this person's own, or one that is known. */
@Immutable data class Hint(val text: String, val kind: HintKind, val note: String? = null, val title: Title? = null)
enum class HintKind { Typed, Recent, Mine, Known }

private val lax = Json { ignoreUnknownKeys = true }

/** Films and series among IMDb's suggestions; people, games and clips are left out. */
fun parseHints(text: String): List<Hint> = runCatching {
    lax.parseToJsonElement(text).jsonObject["d"]!!.jsonArray.mapNotNull { it as? JsonObject }.mapNotNull { o ->
        fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
        val film = when (s("qid")) { "movie", "tvMovie" -> true; "tvSeries", "tvMiniSeries" -> false; else -> return@mapNotNull null }
        if (s("id")?.startsWith("tt") != true) return@mapNotNull null
        Hint(s("l")?.trim()?.ifEmpty { null } ?: return@mapNotNull null, HintKind.Known, listOfNotNull(s("y"), if (film) tr("Film") else tr("Series")).joinToString("  ·  "))
    }.distinctBy { it.text.lowercase() }.take(8)
}.getOrDefault(emptyList())

/** Earlier searches for what is typed: those that begin with it, then those that hold it. */
fun earlier(all: List<String>, typed: String, most: Int): List<String> {
    val t = typed.trim().lowercase()
    if (t.isEmpty()) return all.take(most)
    return (all.filter { it.lowercase().startsWith(t) } + all.filter { it.lowercase().let { x -> t in x && !x.startsWith(t) } }).filter { it.lowercase() != t }.take(most)
}
/** Newest first, each once, as it was typed last. */
fun remembered(all: List<String>, q: String): List<String> = q.trim().let { if (it.isEmpty()) all else (listOf(it) + all.filter { x -> !x.equals(it, true) }).take(50) }

/** What to show for [typed], each title once. */
fun hints(typed: String, searches: List<String>, watching: List<Title>, library: List<Title>, known: List<Hint>): List<Hint> {
    val t = typed.trim(); val low = t.lowercase()
    val recent = earlier(searches, t, if (t.isEmpty()) 10 else 4).map { Hint(it, HintKind.Recent) }
    if (t.isEmpty()) return recent
    fun fits(x: Title) = x.name.lowercase().let { n -> n.startsWith(low) || " $low" in n || foreign(t) && low in n }
    val mine = (watching.filter(::fits).map { Hint(it.name, HintKind.Mine, tr("Keep watching"), it) } + library.filter(::fits).map { Hint(it.name, HintKind.Mine, tr("My list"), it) }).distinctBy { it.text.lowercase() }.take(3)
    val said = (mine + recent).map { it.text.lowercase() }.toSet()
    return listOf(Hint(t, HintKind.Typed)) + mine + recent.filter { r -> mine.none { it.text.equals(r.text, true) } } + known.filter { it.text.lowercase() !in said && it.text.lowercase() != low }
}

private val ROW = 46.dp
/** As tall as its lines, up to what leaves something of the page in view. */
fun hintsHeight(lines: Int, footer: Boolean): Dp = minOf(ROW * lines + (if (footer) 46.dp else 0.dp) + 16.dp, 372.dp)

/** One card under the box, over what is found. */
@Composable
fun HintPanel(lines: List<Hint>, first: FocusRequester, below: FocusRequester, leave: () -> Unit, modifier: Modifier, onClear: (() -> Unit)?, onFill: (Hint) -> Unit, onRemove: (Hint) -> Unit, onLong: (Hint) -> Unit, onPick: (Hint) -> Unit) {
    val type = LocalType.current
    val shape = RoundedCornerShape(24.dp)
    val sides = remember { HashMap<String, FocusRequester>() }
    Margins(10.dp, 10.dp) { val barred = androidx.compose.foundation.lazy.rememberLazyListState(); LazyColumn(
        modifier.height(hintsHeight(lines.size, onClear != null)).background(Ink.panel, shape).border(1.5.dp, Ink.line, shape).clip(shape).focusGroup().scrollBar(barred), barred, contentPadding = PaddingValues(8.dp),
    ) {
        items(lines.size, key = { lines[it].kind.name + lines[it].text }, contentType = { 1 }) { i ->
            val h = lines[i]
            Row(Modifier.fillMaxWidth().padding(2.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Row(
                    (if (i == 0) Modifier.focusRequester(first) else Modifier).weight(1f).pressable(14.dp, onLong = if (h.kind == HintKind.Recent || h.kind == HintKind.Known) ({ onLong(h) }) else null) { onPick(h) }.height(ROW - 4.dp).padding(start = 12.dp, end = 12.dp),
                    Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
                ) {
                    Icon(when (h.kind) { HintKind.Recent -> Icons.clock; HintKind.Mine -> if (h.note == "My list") Icons.library else Icons.play; else -> Icons.search }, 18.dp, if (h.kind == HintKind.Mine) Ink.pandan else Ink.mute)
                    Txt(if (h.kind == HintKind.Typed) tr("Search “{1}”", h.text) else h.text, type.label, Modifier.weight(1f))
                    if (h.note != null) Txt(h.note, type.small)
                }
                if (h.kind == HintKind.Recent || h.kind == HintKind.Known) {
                    val side = remember { FocusRequester() }
                    sides[h.text] = side
                    Box(Modifier.focusRequester(side).pressable(14.dp) {
                        if (h.kind == HintKind.Known) onFill(h) else {
                            // The focus goes to the next cross first: the line it is on is about to go.
                            val next = lines.getOrNull(i + 1)?.takeIf { it.kind == HintKind.Recent } ?: lines.getOrNull(i - 1)?.takeIf { it.kind == HintKind.Recent }
                            if (next == null || runCatching { sides[next.text]?.requestFocus() }.getOrNull() != true) leave()
                            onRemove(h)
                        }
                    }.size(ROW - 4.dp), Alignment.Center) { if (h.kind == HintKind.Recent) Icon(Icons.close, 16.dp, Ink.mute) else Icon(Icons.fill, 16.dp, Ink.mute) }
                } else Spacer(Modifier.size(ROW - 4.dp))
            }
        }
        // The page lies behind the card and not under it, so the way down to it is spelled out.
        if (onClear != null) item(key = " clear") { Row(Modifier.padding(2.dp).focusProperties { down = below }.pressable(14.dp, onClick = onClear).height(ROW - 4.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) { Txt(tr("Clear all"), type.small) } }
    } }
}
