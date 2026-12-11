package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** How many streams a list has before it can be narrowed (see [StreamBar]). */
const val STREAMS_TO_NARROW = 2

/** A remote can't wander out of it; Back closes it. */
fun Modifier.keepsFocus() = focusProperties { onExit = { cancelFocusChange() } }.focusGroup()

val KeyEvent.isOk get() = key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter

@Composable
fun BoxScope.SheetPanel(sheet: Sheet, nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    val first = remember { FocusRequester() }
    // Opened by holding OK: letting go of it, and its repeats, choose nothing.
    val held = remember { booleanArrayOf(nav.okAt != null) }
    val last = remember { arrayOf(nav.okAt) }
    // Still going away: it is no longer the one to answer.
    val here = nav.sheet == sheet
    fun close() { if (nav.sheet == sheet) { nav.sheet = null; nav.closedSheet++ } }
    // A stream's own actions, in the list's place: Back goes to the list, which goes on filling meanwhile.
    var opened by remember(sheet) { mutableStateOf<Held?>(null) }
    var about by remember(sheet) { mutableStateOf(false) }
    val heldFirst = remember { FocusRequester() }
    // The list of streams is put away while one's actions or details are open: where it was scrolled to, and which one
    // a remote was on, stay for Back to come back to.
    val scrolled = remember(sheet) { androidx.compose.foundation.lazy.LazyListState() }
    var heldAt by remember(sheet) { mutableStateOf(-1) }
    val again = remember { FocusRequester() }
    fun backTo() = if (heldAt >= 0 && runCatching { again.requestFocus() }.getOrDefault(false)) true else runCatching { first.requestFocus() }.getOrDefault(false)
    fun unhold() { opened = null; about = false }
    // A long list of streams narrowed: what it is narrowed to, and the panel of filters open in its place.
    var pick by remember(sheet) { mutableStateOf(StreamPick()) }
    var filtering by remember(sheet) { mutableStateOf(false) }
    val filtersFirst = remember { FocusRequester() }
    // Each row read once, as they come: a source that answers late adds to them.
    val read = remember(sheet) { ArrayList<StreamLine>() }
    val count = if (sheet.streams) sheet.actions.size else 0
    val lines = remember(sheet, count) {
        if (read.size > count) read.clear()
        while (read.size < count) { val i = read.size; read += streamLine(sheet.actions[i].first, sheet.stream?.invoke(i), sheet.stream == null || sheet.stream.invoke(i) != null) }
        read.toList()
    }
    val streamsIn = remember(lines) { lines.count { it.stream } }
    val faces = remember(lines) { lines.map { it.face } }
    // Narrowed where there are enough to look through, and their streams are known.
    val barred = sheet.stream != null && streamsIn >= STREAMS_TO_NARROW
    val groups = remember(lines, pick, barred) { arranged(lines, if (barred) pick else StreamPick()) }
    store.platform.BackHandler(here) { if (about) about = false else if (opened != null) unhold() else if (filtering) { filtering = false } else close() }
    // The panel open, a remote starts on its first choice; closed, back on the list.
    val wasFiltering = remember(sheet) { booleanArrayOf(false) }
    LaunchedEffect(filtering) {
        if (filtering) { wasFiltering[0] = true; kotlinx.coroutines.delay(30); filtersFirst.take() }
        else if (wasFiltering[0] && store.platform.keys) { wasFiltering[0] = false; kotlinx.coroutines.delay(30); backTo() }
    }
    LaunchedEffect(opened, about) {
        if (opened != null) { kotlinx.coroutines.delay(30); heldFirst.take() }
        else if (heldAt >= 0 && store.platform.keys) repeat(20) { kotlinx.coroutines.delay(50); if (runCatching { again.requestFocus() }.getOrDefault(false)) return@LaunchedEffect }
    }
    LaunchedEffect(sheet) { first.take() }
    // A page that finishes loading beneath it takes the focus for itself: it comes back here.
    var has by remember { mutableStateOf(false) }
    if (store.platform.keys) LaunchedEffect(sheet, has, here) { while (!has && here) { kotlinx.coroutines.delay(120); backTo() } }
    val line = @Composable { i: Int ->
        val (label, run) = sheet.actions[i]
        Row(
            Modifier.fillMaxWidth().then(if (i == sheet.chosen.coerceAtLeast(0)) Modifier.focusRequester(first) else Modifier).pressable(14.dp) { if (nav.sheet == sheet) { close(); run() } }
                .background(Ink.line, RoundedCornerShape(14.dp)).padding(16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically,
        ) { Txt(label, type.label, Modifier.weight(1f), 2); if (i == sheet.chosen) Icon(Icons.check, 16.dp, Ink.pandan) }
    }
    Drawer(::close, slide, if (sheet.notes != null) 420.dp else 340.dp, fit = true, modifier = Modifier.padding(bottom = 24.dp).onPreviewKeyEvent { k ->
        if (!held[0] || !k.isOk) false
        // Repeats come many times a second: after a gap it is a press of its own.
        else if (k.type == KeyEventType.KeyDown && last[0]?.let { it.elapsedNow().inWholeMilliseconds > 900 } == true) { held[0] = false; false }
        else { last[0] = kotlin.time.TimeSource.Monotonic.markNow(); if (k.type == KeyEventType.KeyUp) held[0] = false; true }
    }.onFocusChanged { has = it.hasFocus }, arrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
        val h = opened
        if (h != null) {
            Row(Modifier.padding(horizontal = 18.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).pressable(20.dp) { if (about) about = false else unhold() }, Alignment.Center) { Icon(Icons.back, 20.dp) }
                Txt(if (about) tr("Details") else h.stream.name, type.title.copy(fontSize = 18.sp, lineHeight = 23.sp), Modifier.weight(1f), maxLines = 4)
            }
            Margins(60.dp, 60.dp) { val barred = rememberLazyListState(); LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().scrollBar(barred), barred, PaddingValues(24.dp, 10.dp, 24.dp, 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val details = if (about) streamDetails(h.stream) else emptyList()
                if (about) items(details.size) { i ->
                    val (label, value) = details[i]
                    Column(Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(heldFirst).focusable() else Modifier).background(Ink.line, RoundedCornerShape(14.dp)).padding(14.dp), Arrangement.spacedBy(4.dp)) {
                        Txt(label, type.small)
                        if (store.platform.keyed) Txt(value, type.label, maxLines = 40)
                        else androidx.compose.foundation.text.selection.SelectionContainer { Txt(value, type.label, maxLines = 40) }
                    }
                }
                else {
                    val all = h.actions + (tr("Details") to { about = true })
                    items(all.size) { i ->
                        val (label, run) = all[i]
                        Row(Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(heldFirst) else Modifier).pressable(14.dp) { if (nav.sheet == sheet) run() }
                            .background(Ink.line, RoundedCornerShape(14.dp)).padding(16.dp), verticalAlignment = Alignment.CenterVertically) { Txt(label, type.label, Modifier.weight(1f), 2) }
                    }
                }
            } }
        } else if (filtering) StreamFilters(lines, pick, filtersFirst, { pick = it }) { filtering = false }
        else {
        // Filters beside the title, where the switch beneath can't push it out of sight.
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Txt(sheet.title, type.title, Modifier.weight(1f), maxLines = 3)
            if (barred) FiltersKey(pick) { filtering = true }
        }
        if (sheet.notes != null) {
            NotesList(sheet.notes, Modifier.weight(1f, fill = false))
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 6.dp), Arrangement.spacedBy(8.dp)) {
                sheet.actions.forEachIndexed { i, (label, run) ->
                    val main = i == 0
                    Box(Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(first) else Modifier).pressable(14.dp, ring = if (main) Ink.ivory else Ink.pandan) { if (nav.sheet == sheet) { close(); run() } }
                        .background(if (main) Ink.pandan else Ink.line, RoundedCornerShape(14.dp)).padding(15.dp), Alignment.Center) {
                        Txt(label, type.label.copy(color = if (main) Ink.on else Ink.ivory, fontWeight = if (main) FontWeight.Bold else FontWeight.SemiBold), maxLines = 2)
                    }
                }
            }
        } else {
        // Still asking: the blob beside it, as everywhere something is waited for.
        sheet.note?.takeIf { sheet.coming?.invoke() != false }?.let { Row(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            if (sheet.coming != null) Busy(width = 18.dp, blob = 18.dp)
            Txt(it, type.small, Modifier.weight(1f, fill = false), 4)
        } }
        // A remote has no dots to see: it is told what holding does, as everywhere holding does something.
        if (sheet.streams && sheet.held != null && store.platform.keyed) Txt(tr("Hold OK on a stream to copy its link, play it in another app or see its details"), type.small, Modifier.padding(horizontal = 24.dp), 3)
        if (barred) {
            val kept = keptOf(lines, pick)
            if (kept < streamsIn) Txt(tr("Streams shown: {1} of {2}", kept, streamsIn), type.small, Modifier.padding(horizontal = 24.dp), 2)
            StreamBar(lines, pick, { pick = it })
            if (kept == 0) Column(Modifier.fillMaxWidth().padding(24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                Txt(tr("No stream is left with these filters"), type.small, maxLines = 3)
                Box(Modifier.pressable(18.dp) { pick = StreamPick() }.background(Ink.line, RoundedCornerShape(18.dp)).padding(horizontal = 18.dp, vertical = 10.dp)) { Txt(tr("Clear all"), type.label) }
            }
        }
        if (sheet.streams) StreamChoices(faces, groups, first, Modifier.weight(1f, fill = false), scrolled, heldAt, again, sheet.held?.let { of -> { i: Int -> of(i)?.let {
            // Held with OK: letting go of it doesn't choose the first of its actions.
            if (nav.okAt != null) { held[0] = true; last[0] = nav.okAt }
            heldAt = i; opened = it
        } } }) { i -> if (nav.sheet == sheet) { close(); sheet.actions[i].second() } }
        else {
            // Narrowed as it is typed in: a number finds those with it, a word those named so.
            val asked = remember(sheet) { androidx.compose.foundation.text.input.TextFieldState() }
            val q = asked.text.toString().trim()
            val shown = remember(sheet, q) { if (q.isEmpty()) sheet.actions.indices.toList() else sheet.actions.indices.filter { sheet.actions[it].first.contains(q, ignoreCase = true) } }
            if (sheet.find != null) Field(asked, sheet.find, Modifier.padding(horizontal = 24.dp).fillMaxWidth(), icon = Icons.search, onClear = { asked.setTextAndPlaceCursorAtEnd("") }) {
                shown.singleOrNull()?.let { i -> if (nav.sheet == sheet) { close(); sheet.actions[i].second() } }
            }
            if (sheet.find != null && shown.isEmpty()) Txt(tr("Nothing found"), type.small, Modifier.padding(horizontal = 24.dp, vertical = 10.dp))
            Margins(60.dp, 60.dp) { val barred = rememberLazyListState((sheet.chosen - 2).coerceAtLeast(0)); LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().scrollBar(barred), barred, PaddingValues(24.dp, 10.dp, 24.dp, 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(shown.size, key = { shown[it] }) { line(shown[it]) }
            } }
        }
        }
        }
    }
}

/** A new version's notes: what they begin with, then each part (New, Fixed) and its points, the name of each in bold. */
@Composable
private fun NotesList(notes: ReleaseNotes, modifier: Modifier) {
    val type = LocalType.current; val keys = LocalStore.current.platform.keys
    Margins(40.dp, 40.dp) { val barred = rememberLazyListState(); LazyColumn(modifier.fillMaxWidth().scrollBar(barred), barred, PaddingValues(24.dp, 4.dp, 24.dp, 8.dp)) {
        notes.lead?.let { item("lead") { Txt(it, type.body.copy(color = Ink.ivory.copy(alpha = .85f)), Modifier.padding(bottom = 6.dp), 8) } }
        notes.parts.forEachIndexed { p, part ->
            item("h$p") {
                Txt(notesHeading(part.heading).uppercase(), type.small.copy(color = Ink.pandan, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp), Modifier.padding(top = 14.dp, bottom = 8.dp), 2)
            }
            items(part.points.size, key = { "p$p-$it" }) { i ->
                val point = part.points[i]
                // A remote goes through them one by one, and the list scrolls with it.
                var lit by remember { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).then(if (keys) Modifier.onFocusChanged { lit = it.isFocused }.focusable() else Modifier)
                    .background(if (lit) Ink.line else Ink.line.copy(alpha = .45f), RoundedCornerShape(12.dp))
                    .then(if (lit) Modifier.border(2.dp, Ink.pandan, RoundedCornerShape(12.dp)) else Modifier).padding(12.dp, 11.dp), Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.padding(top = 6.dp).size(6.dp).background(Ink.pandan, RoundedCornerShape(3.dp)))
                    Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                        when {
                            point.name == null -> Txt(point.text, type.body.copy(color = Ink.ivory), maxLines = 30)
                            point.runsOn -> BasicText(androidx.compose.ui.text.buildAnnotatedString {
                                pushStyle(androidx.compose.ui.text.SpanStyle(color = Ink.ivory, fontWeight = FontWeight.SemiBold)); append(point.name); pop(); append(" "); append(point.text)
                            }, style = type.body)
                            else -> { Txt(point.name, type.label, maxLines = 3); Txt(point.text, type.body, maxLines = 30) }
                        }
                    }
                }
            }
        }
    } }
}

/**
 * A stream's name as one picks by it: the name its source gives it, its size (as streams are compared by it), what kind
 * of picture and file it is, and the rest of what it says. Every part of the name is in one of these, once.
 * Names of sources' streams aren't translated: none of this is either.
 */
@Immutable data class StreamFace(val head: String, val size: String?, val tags: List<String>, val rest: List<String>, /** Its picture's height, 0 where it doesn't say. */ val height: Int = 0) {
    /** Its height as it is said: 4K, 1080p. */
    val quality get() = heightName(height)
    /** Its size in bytes, roughly, to compare by: 0 where it doesn't say. */
    val bytes get() = size?.split(' ')?.let { (n, u) -> (n.toDoubleOrNull() ?: 0.0) * when (u) { "TB" -> 1e12; "GB" -> 1e9; else -> 1e6 } } ?: 0.0
    val lit get() = tags.any { it == "DV" || it.startsWith("HDR") }
}
fun heightName(h: Int) = when { h <= 0 -> null; h >= 4320 -> "8K"; h >= 2160 -> "4K"; else -> "${h}p" }

private val sizeIn = Regex("""(?<![\w.])(\d{1,4}(?:[.,]\d{1,2})?)\s?(TB|GB|MB|TiB|GiB|MiB)(?![a-z])""", RegexOption.IGNORE_CASE)
/** What is said of the file and its sound, on its own between marks: a tag. */
private val techWord = Regex("""(hls|m3u8|mkv|mp4|avi|webm|blu-?ray|bdrip|brrip|remux|web-?dl|web-?rip|web|hdtv|hdrip|dvdrip|10 ?-?bit|8 ?-?bit|12 ?-?bit|atmos|truehd|dts(-?hd)?( ?ma)?|dts-?x|ddp?\+? ?\d\.\d|dd\+|eac3|ac3|aac( ?\d\.\d)?|opus|flac|imax|sdr|hlg|multi|dual audio)""", RegexOption.IGNORE_CASE)

/** An emoji, a flag or a symbol drawn as one: how add-ons mark the parts of a name. */
private fun isMark(c: Char) = c.isSurrogate() || c.code in 0x2190..0x2BFF || c.code == 0xFE0F || c.code == 0x200D || c.code == 0x20E3

/**
 * Letters and digits written in Unicode's mathematical styles (bold, italic, sans-serif: "𝗧𝗼𝗿𝗿𝗲𝗻𝘁𝗶𝗼", as CineStream
 * names its providers) as the plain ones they stand for: otherwise, outside the basic plane, they read as marks.
 */
fun plainLetters(s: String): String {
    if (s.none { it.isSurrogate() }) return s
    val out = StringBuilder(s.length); var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) {
            val cp = 0x10000 + ((c.code - 0xD800) shl 10) + (s[i + 1].code - 0xDC00)
            val plain = when (cp) {
                in 0x1D400..0x1D6A3 -> ((cp - 0x1D400) % 52).let { n -> if (n < 26) 'A' + n else 'a' + (n - 26) }
                in 0x1D7CE..0x1D7FF -> '0' + (cp - 0x1D7CE) % 10
                else -> null
            }
            if (plain != null) out.append(plain) else out.append(c).append(s[i + 1])
            i += 2
        } else { out.append(c); i++ }
    }
    return out.toString()
}

fun streamFace(given: String): StreamFace {
    val name = plainLetters(given)
    fun has(r: String) = Regex(r, RegexOption.IGNORE_CASE).containsMatchIn(name)
    val tags = ArrayList<String>()
    val height = when {
        has("""(?<![a-z0-9])(2160p|4k|uhd)(?![a-z0-9])""") -> 2160
        has("""(?<![a-z0-9])1440p(?![a-z0-9])""") -> 1440
        has("""(?<![a-z0-9])(1080p|fhd)(?![a-z0-9])""") -> 1080
        has("""(?<![a-z0-9])720p(?![a-z0-9])""") -> 720
        else -> Regex("""(?<![a-z0-9])(576|480|360|240)p(?![a-z0-9])""", RegexOption.IGNORE_CASE).find(name)?.groupValues?.get(1)?.toInt() ?: 0
    }
    heightName(height)?.let { tags += it }
    if (has("""(?<![a-z0-9])(dv|dovi|dolby ?vision)(?![a-z0-9])""")) tags += "DV"
    when { has("""hdr10\+|hdr10plus""") -> "HDR10+"; has("""(?<![a-z0-9])hdr(10)?(?![a-z0-9+])""") -> "HDR"; else -> null }?.let { tags += it }
    when { has("""(?<![a-z0-9])av1(?![a-z0-9])""") -> "AV1"; has("""(?<![a-z0-9])(hevc|[xh]\.?265)(?![a-z0-9])""") -> "HEVC"; has("""(?<![a-z0-9])(avc|[xh]\.?264)(?![a-z0-9])""") -> "H.264"; else -> null }?.let { tags += it }
    val size = sizeIn.find(name)?.let { m -> "${m.groupValues[1].replace(',', '.')} ${m.groupValues[2].uppercase().replace("I", "")}" }
    // Its parts: between marks and between dots, bars and lines. A number alone keeps its mark (👤 120 is who share it).
    val parts = ArrayList<String>()
    var mark = ""; val part = StringBuilder()
    fun end() {
        for (p in part.split('•', '·', '|', '\n', '\t')) {
            val x = p.trim().trim('-', '–', ',', ':', '~').trim()
            if (x.isNotEmpty()) parts += if (mark.isNotEmpty() && x.all { it.isDigit() || it in ".,%" }) "$mark $x" else x
            mark = ""
        }
        part.clear()
    }
    var i = 0
    while (i < name.length) {
        if (isMark(name[i])) { end(); val from = i; while (i < name.length && (isMark(name[i]) || name[i] == ' ')) i++; mark = name.substring(from, i).trim() }
        else { part.append(name[i]); i++ }
    }
    end()
    val said = HashSet<String>(); val rest = ArrayList<String>()
    fun key(s: String) = s.lowercase().replace(Regex("[^a-z0-9+]"), "")
    tags.forEach { said += key(it) }
    for (p in parts) {
        val k = key(p)
        when {
            k.isEmpty() || k in said -> {}
            size != null && sizeIn.matchEntire(p) != null -> {}
            Regex("""(2160p|4k|uhd|1440p|1080p|fhd|720p|576p|480p|360p|240p|dv|dovi|dolby ?vision|hdr10\+?|hdr|av1|hevc|[xh]\.?265|avc|[xh]\.?264)""", RegexOption.IGNORE_CASE).matches(p) -> {}
            techWord.matches(p) -> { tags += p; said += k }
            else -> { rest += p; said += k }
        }
    }
    // A file's name (The.Odyssey.2026.1080p.WEB-DL) and what is already a tag go from its name to what it says.
    val words = rest.firstOrNull()?.split(' ')?.filter { it.isNotEmpty() }.orEmpty()
    val file = words.filter { w -> w.count { it == '.' } >= 2 && w.length > 12 }
    val head = words.filter { w -> w !in file && key(w) !in tags.map(::key) }.joinToString(" ")
    if (file.isEmpty() || head.isEmpty()) return StreamFace(rest.firstOrNull() ?: name.trim(), size, tags, rest.drop(1), height)
    return StreamFace(head, size, tags, file + rest.drop(1), height)
}

/**
 * Streams to pick one from, in [groups] (see [arranged]): by their height (4K, 1080p, then those that don't say) or what
 * gave them, under its name, or in one list without one; every size in one column, with a bar for it
 * beside the biggest of them all. Nothing is cut short. [first] is what a remote starts on.
 */
@Composable
fun StreamChoices(faces: List<StreamFace>, groups: List<StreamGroup>, first: FocusRequester, modifier: Modifier, state: androidx.compose.foundation.lazy.LazyListState, held: Int, again: FocusRequester, hold: ((Int) -> Unit)? = null, pick: (Int) -> Unit) {
    val type = LocalType.current
    val biggest = faces.maxOfOrNull { it.bytes } ?: 0.0
    val top = groups.firstOrNull()?.rows?.firstOrNull()
    Margins(60.dp, 60.dp) { LazyColumn(modifier.fillMaxWidth().scrollBar(state), state, PaddingValues(24.dp, 0.dp, 24.dp, 10.dp)) {
        for (g in groups) {
            if (g.name != null) item(key = "n" + g.key) {
                Row(Modifier.padding(start = 2.dp, top = 14.dp, bottom = 8.dp), Arrangement.spacedBy(8.dp), Alignment.Bottom) {
                    Txt(g.name, type.label.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold), Modifier.weight(1f, fill = false), maxLines = 2)
                    Txt(counted(g.rows.size, "stream"), type.small, Modifier.padding(bottom = 1.dp))
                }
            }
            item(key = "g" + g.key) {
                Column(Modifier.fillMaxWidth().padding(top = if (g.name == null) 12.dp else 0.dp).clip(RoundedCornerShape(16.dp)).background(Ink.line)) {
                    g.rows.forEachIndexed { n, i -> StreamRow(faces[i], biggest, n > 0, (if (i == top) Modifier.focusRequester(first) else Modifier).then(if (i == held) Modifier.focusRequester(again) else Modifier), hold?.let { { it(i) } }) { pick(i) } }
                }
            }
        }
    } }
}

/** One stream: its name, all it says and what it is, and its size with how it stands to the biggest. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StreamRow(f: StreamFace, biggest: Double, ruled: Boolean, modifier: Modifier, onHold: (() -> Unit)?, onClick: () -> Unit) {
    val type = LocalType.current; val rule = Ink.panel; val accent = Ink.pandan; val track = Ink.ivory.copy(alpha = .1f)
    // A remote holds OK for them; a finger or a mouse has the dots too.
    val dots = onHold != null && !LocalStore.current.platform.keyed
    Row(
        modifier.fillMaxWidth().pressable(0.dp, onLong = onHold, onClick = onClick)
            .drawBehind { if (ruled) drawRect(rule, Offset.Zero, Size(size.width, 1.dp.toPx())) }
            .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            Txt(f.head, type.label.copy(fontSize = 14.5.sp, fontWeight = FontWeight.Bold, lineHeight = 19.sp), maxLines = 6)
            if (f.rest.isNotEmpty()) Txt(f.rest.joinToString("  ·  "), type.small.copy(lineHeight = 16.sp), maxLines = 10)
            val tags = f.tags.filter { it != f.quality }
            if (tags.isNotEmpty()) FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                for (t in tags) StreamTag(t)
            }
        }
        if (f.size != null) Column(horizontalAlignment = Alignment.End) {
            Txt(f.size, type.label.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold))
            if (biggest > 0) Box(Modifier.padding(top = 6.dp).width(56.dp).height(4.dp).drawBehind {
                val r = CornerRadius(2.dp.toPx())
                drawRoundRect(track, cornerRadius = r)
                drawRoundRect(accent, size = Size(size.width * (f.bytes / biggest).toFloat().coerceIn(.06f, 1f), size.height), cornerRadius = r)
            })
        }
        if (dots) Box(Modifier.offset(x = 6.dp).size(32.dp).pressable(16.dp, onClick = onHold!!), Alignment.Center) { Icon(Icons.dots, 18.dp, Ink.mute) }
    }
}

/** All a stream is, whole: what it is called, its address, kind, quality, file and the headers it is asked for with. */
fun streamDetails(s: Stream): List<Pair<String, String>> = listOfNotNull(
    tr("Name") to s.name,
    tr("Address") to s.url,
    tr("Type of stream") to s.type,
    heightName(s.quality)?.let { tr("Quality") to it },
    s.file?.let { tr("File") to it },
    s.headers.takeIf { it.isNotEmpty() }?.let { h -> tr("Headers") to h.entries.joinToString("\n") { "${it.key}: ${it.value}" } },
    if (s.drm) tr("Protection") to tr("Copy protected") else null,
)

/** What a stream is, as its name says it: its light range coloured, its codec filled, its file and sound only outlined. */
@Composable
private fun StreamTag(t: String) {
    val type = LocalType.current; val shape = RoundedCornerShape(5.dp)
    val style = type.small.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Bold, letterSpacing = .3.sp)
    when {
        t == "DV" -> Txt(t, style.copy(color = Ink.base), Modifier.background(Ink.ivory, shape).padding(horizontal = 6.dp, vertical = 2.dp))
        t.startsWith("HDR") -> Txt(t, style.copy(color = Color(0xFF3A1D00)), Modifier.background(Brush.horizontalGradient(listOf(Color(0xFFF6D365), Color(0xFFFDA085))), shape).padding(horizontal = 6.dp, vertical = 2.dp))
        techWord.matches(t) -> Txt(t, style.copy(color = Ink.mute), Modifier.border(1.dp, Ink.mute.copy(alpha = .45f), shape).padding(horizontal = 6.dp, vertical = 2.dp))
        else -> Txt(t, style.copy(color = Ink.ivory), Modifier.background(Ink.ivory.copy(alpha = .1f), shape).padding(horizontal = 6.dp, vertical = 2.dp))
    }
}

@Composable
fun ListingScreen(s: Screen.Listing, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 56.dp else 20.dp
    val cardW = cardWidth(source = s.pager.items.firstOrNull()?.source); val grid = rememberAheadGrid()
    val across = Shapes.of(s.pager.items.firstOrNull()); val least = if (across) wideCard(cardW) else cardW; val tall = if (across) .5625f else 1.5f
    val first = remember { FocusRequester() }; val back = remember { FocusRequester() }
    LaunchedEffect(grid, s.pager) {
        snapshotFlow { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) to s.pager.items.size }.collect { (last, size) -> if (s.pager.failed == null && last >= size - 18) s.pager.next() }
    }
    if (store.platform.keys) LaunchedEffect(Unit) { if (s.opened == null || !back.take()) first.take() }
    Column(Modifier.fillMaxSize().ground().clearOfTop().padding(top = 28.dp)) {
        PageName(if (s.named) s.name else said(s.name), nav, Modifier.padding(horizontal = edge)); Txt(s.from, type.small, Modifier.padding(start = edge, top = 4.dp, bottom = 8.dp))
        // As many across as fit, each widened to fill the row: no gap left at its end.
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) { val (cols, w) = filling(maxWidth - edge * 2, least, 14.dp, if (wide || across) 1 else 3)
        Margins(14.dp, 70.dp) { LazyVerticalGrid(
            GridCells.Fixed(cols), Modifier.fillMaxSize().scrollBar(grid), grid, PaddingValues(edge, 10.dp, edge, 60.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            val items = s.pager.items
            items(items.size, key = { items[it].url }, contentType = { 0 }) { i ->
                val t = items[i]
                PosterCard(t, w, if (s.opened == t.key) Modifier.focusRequester(back) else if (i == 0) Modifier.focusRequester(first) else Modifier, tall = tall) { s.opened = t.key; nav.push(Screen.DetailsOf(t)) }
            }
            if (s.pager.more && s.pager.failed == null) items(7, contentType = { 1 }) { Bone(Modifier.size(w, w * tall), 10.dp) }
            else if (items.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, contentType = { 2 }) { Txt(s.pager.failed ?: tr("Nothing found"), type.small, Modifier.padding(top = 20.dp)) }
        } } }
    }
}
