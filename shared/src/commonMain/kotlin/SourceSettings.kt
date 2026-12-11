package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

/**
 * A manga extension's own settings, drawn here as its screen has them: switches, choices of one or several, words to
 * type. The extension starts anew once they are left, so that they apply.
 */
@Composable
fun SourceSettingsScreen(s: Screen.SourceSettings, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val i = store.saved.installed.firstOrNull { it.key == s.key } ?: return LaunchedEffect(Unit) { nav.leave(s) }
    val source = i.sources.firstOrNull { it.id == s.source } ?: i.sources.firstOrNull() ?: return LaunchedEffect(Unit) { nav.leave(s) }
    var settings by remember(source.id) { mutableStateOf<List<MangaSetting>?>(null) }
    var error by remember(source.id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(source.id) {
        try { settings = store.mangaSettings(source) } catch (e: CancellationException) { throw e } catch (t: Throwable) { error = t.message ?: tr("{1} showed no settings", i.info.name) }
    }
    DisposableEffect(i.key) { onDispose { store.mangaSettingsClosed(i) } }
    fun set(key: String?, value: JsonElement) {
        key ?: return
        scope.launch { try { settings = store.setMangaSetting(source, key, value) } catch (e: CancellationException) { throw e } catch (t: Throwable) { store.notice = t.message } }
    }
    val edge = if (wide) 56.dp else 20.dp
    Column(Modifier.fillMaxSize().ground().clearOfTop()) {
        Column(Modifier.padding(start = edge, end = edge, top = 28.dp, bottom = 10.dp)) {
            PageName(i.info.name, nav)
            Txt(tr("Its settings"), type.small, Modifier.padding(top = 4.dp))
        }
        // An extension with a source for each language has settings for each.
        if (i.sources.size > 1) Margins(edge, edge) { LazyRow(Modifier.padding(vertical = 6.dp).focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(i.sources, key = { it.id }) { x -> Chip(x.name, x.id == source.id) { s.source = x.id } }
        } }
        val all = settings
        when {
            error != null -> Txt(error!!, type.body, Modifier.padding(horizontal = edge, vertical = 20.dp), 3)
            all == null -> Busy(Modifier.padding(horizontal = edge, vertical = 20.dp))
            all.isEmpty() -> Txt(tr("{1} showed no settings", i.info.name), type.body, Modifier.padding(horizontal = edge, vertical = 20.dp))
            else -> Margins(70.dp, 70.dp) { val barred = androidx.compose.foundation.lazy.rememberLazyListState(); LazyColumn(Modifier.fillMaxSize().scrollBar(barred), barred, contentPadding = PaddingValues(edge, 8.dp, edge, 100.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                fun rows(list: List<MangaSetting>) {
                    for (x in list) when (x.type) {
                        "group" -> { x.title?.let { t -> item { Txt(t, type.row, Modifier.padding(top = 14.dp)) } }; rows(x.items) }
                        else -> item(key = x.key ?: x.title) { SettingRow(x, nav) { v -> set(x.key, v) } }
                    }
                }
                rows(all)
            } }
        }
    }
}

@Composable
private fun SettingRow(x: MangaSetting, nav: Nav, onSet: (JsonElement) -> Unit) {
    val type = LocalType.current
    val title = x.title ?: x.key ?: ""
    val faded = if (x.enabled) Modifier else Modifier.background(Ink.base)
    when (x.type) {
        "switch" -> {
            val on = (x.value as? JsonPrimitive)?.booleanOrNull == true
            Pick(title, on, value = if (on) tr("On") else tr("Off"), note = x.summary, modifier = faded) { if (x.enabled) onSet(JsonPrimitive(!on)) }
        }
        "list" -> {
            val now = (x.value as? JsonPrimitive)?.contentOrNull
            val at = x.values.indexOf(now)
            Pick(title, false, value = x.entries.getOrNull(at), note = x.summary?.takeIf { it != x.entries.getOrNull(at) }, modifier = faded) {
                if (x.enabled) nav.sheet = Sheet(title, x.summary, x.entries.mapIndexed { n, e -> e to { onSet(JsonPrimitive(x.values.getOrElse(n) { e })) } }, at)
            }
        }
        "multi" -> {
            val now = (x.value as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
                Txt(title, type.label); x.summary?.let { Txt(it, type.small, maxLines = 3) }
                x.entries.forEachIndexed { n, e ->
                    val v = x.values.getOrElse(n) { e }; val on = v in now
                    Pick(e, on, value = if (on) tr("On") else tr("Off")) { if (x.enabled) onSet(JsonArray((if (on) now - v else now + v).map(::JsonPrimitive))) }
                }
            }
        }
        "text" -> {
            val field = remember(x.key) { TextFieldState((x.value as? JsonPrimitive)?.contentOrNull.orEmpty()) }
            LaunchedEffect(x.value) { val v = (x.value as? JsonPrimitive)?.contentOrNull.orEmpty(); if (field.text.toString() != v) field.setTextAndPlaceCursorAtEnd(v) }
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
                Txt(title, type.label); (x.message ?: x.summary)?.let { Txt(it, type.small, maxLines = 4) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Field(field, title, Modifier.weight(1f), ImeAction.Done) { onSet(JsonPrimitive(field.text.toString())) }
                    Button(tr("Save"), look = Look.Primary) { onSet(JsonPrimitive(field.text.toString())) }
                }
            }
        }
        else -> Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) { Txt(title, type.label); x.summary?.let { Txt(it, type.small, maxLines = 4) } }
    }
}
