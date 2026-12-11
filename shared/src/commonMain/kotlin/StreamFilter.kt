package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * A long list of streams narrowed, as a user asked when add-ons gave hundreds: by what gave them (tabs, with how many
 * each), by quality, and in a panel of its own by kind, size, language, release and light range, and put in another order.
 */

/**
 * How the streams are put in order: by quality (grouped by height, the bigger files first in each), by what gave them
 * (grouped so, in the order the tabs have, each one's own order kept), or all in one list by size.
 */
enum class StreamOrder(val word: String) {
    Quality("By quality"), Provider("By provider"), Biggest("Biggest first"), Smallest("Smallest first");
    val label get() = tr(word)
}

/** The sizes of file a list is narrowed to. */
enum class SizeBand(val word: String, val least: Double, val most: Double) {
    Small("Under 2 GB", 0.0, 2e9), Middle("2 to 10 GB", 2e9, 1e10), Big("Over 10 GB", 1e10, Double.MAX_VALUE);
    val label get() = tr(word)
}

/** What a name says of its sound in several languages ("Multi", "Dual audio"): one choice among the languages. */
const val MULTI = "Multi-language"

/** What a file was made from, as releases are named (not translated: these are their names): the first that a name says, in this order. */
private val releases = listOf(
    "CAM" to Regex("""(?i)(?<![a-z0-9])(cam|camrip|hdcam|hd-?ts|telesync|hd-?tc|telecine|tsrip|screener|dvdscr)(?![a-z0-9])"""),
    "REMUX" to Regex("""(?i)remux"""),
    "BluRay" to Regex("""(?i)(?<![a-z0-9])(blu-?ray|bd-?rip|br-?rip|bdmv|uhd-?bd)(?![a-z0-9])"""),
    "WEBRip" to Regex("""(?i)(?<![a-z0-9])web-?rip(?![a-z0-9])"""),
    "WEB-DL" to Regex("""(?i)(?<![a-z0-9])(web-?dl|web)(?![a-z0-9])"""),
    "HDTV" to Regex("""(?i)(?<![a-z0-9])(hdtv|pdtv|tv-?rip)(?![a-z0-9])"""),
    "DVD" to Regex("""(?i)(?<![a-z0-9])(dvd-?rip|dvd(?:5|9)?)(?![a-z0-9])"""),
)
/** The releases in the order they are offered. */
val releaseKinds = releases.map { it.first }
fun releaseOf(name: String): String? = plainLetters(name).let { n -> releases.firstOrNull { it.second.containsMatchIn(n) }?.first }

/** Its light range, as its tags say: Dolby Vision, HDR10+, HDR; SDR where none of them. */
fun lightsOf(f: StreamFace): Set<String> = f.tags.filter { it == "DV" || it == "HDR10+" || it == "HDR" }.toSet().ifEmpty { setOf("SDR") }
/** The light ranges in the order they are offered. */
val lightKinds = listOf("DV", "HDR10+", "HDR", "SDR")
/** A light range as it is shown: Dolby Vision whole, the others as they are. */
fun lightName(l: String) = if (l == "DV") "Dolby Vision" else l

/**
 * One row of the list as it is narrowed: how it is shown, what gave it, whether it is a torrent, the languages its name
 * says, what its file was made from and its light range. Not a [stream] ("Torrents not shown"): always kept, and last.
 */
@Immutable class StreamLine(val face: StreamFace, val from: String?, val torrent: Boolean, val langs: Set<String>, val stream: Boolean, val release: String?, val lights: Set<String>)

fun streamLine(label: String, s: Stream?, stream: Boolean = s != null) = streamFace(label).let { f ->
    StreamLine(f, s?.from?.trim()?.ifEmpty { null }, s?.torrent == true, languagesIn(s?.name ?: label), stream, releaseOf(s?.name ?: label), lightsOf(f))
}

/** A height as the quality switch has it: 8K, 4K, 1080p, 720p, or the rest (0). */
fun qualityStep(h: Int) = when { h >= 4320 -> 4320; h >= 2160 -> 2160; h >= 1080 -> 1080; h >= 720 -> 720; else -> 0 }

/** What the list of streams is narrowed to, and its order. Nothing chosen keeps them all, by quality. */
@Immutable data class StreamPick(
    val from: String? = null, val quality: Int? = null, val torrent: Boolean? = null, val size: SizeBand? = null,
    val langs: Set<String> = emptySet(), val releases: Set<String> = emptySet(), val lights: Set<String> = emptySet(), val order: StreamOrder = StreamOrder.Quality,
) {
    /** How many of the Filters panel's are set: its button says so. */
    val set get() = listOf(torrent != null, size != null, langs.isNotEmpty(), releases.isNotEmpty(), lights.isNotEmpty(), order != StreamOrder.Quality).count { it }
    fun keeps(l: StreamLine) = !l.stream || (
        (from == null || l.from == from) && (quality == null || qualityStep(l.face.height) == quality) && (torrent == null || l.torrent == torrent) &&
        (size == null || (l.face.bytes > 0 && l.face.bytes >= size.least && l.face.bytes < size.most)) && (langs.isEmpty() || l.langs.any { it in langs }) &&
        (releases.isEmpty() || l.release in releases) && (lights.isEmpty() || l.lights.any { it in lights }))
    /** Only what the Filters panel sets, taken away; the tab and quality stay. */
    fun cleared() = StreamPick(from = from, quality = quality)
}

/** A group of the list: its [name] above it (none: no name shown), its rows in their order. */
@Immutable data class StreamGroup(val key: String, val name: String?, val rows: List<Int>)

/**
 * The rows [pick] keeps, as they are shown: by quality, in groups by height under their names; by provider, in a group
 * for each, in the order of the tabs; else in one group without a name. Rows that aren't streams come last.
 */
fun arranged(lines: List<StreamLine>, pick: StreamPick): List<StreamGroup> {
    val kept = lines.indices.filter { lines[it].stream && pick.keeps(lines[it]) }
    val others = lines.indices.filter { !lines[it].stream }
    fun bytes(i: Int) = lines[i].face.bytes
    val groups = when (pick.order) {
        StreamOrder.Quality -> kept.groupBy { lines[it].face.height }.toList().sortedWith(compareBy({ it.first <= 0 }, { -it.first }))
            .map { (h, all) -> StreamGroup("h$h", heightName(h) ?: tr("Quality not given"), all.sortedByDescending(::bytes)) }
        // In the order each first came, as the tabs are; those that say nothing of where they are from last.
        StreamOrder.Provider -> kept.groupBy { lines[it].from }.toList().sortedBy { it.first == null }
            .map { (from, all) -> StreamGroup("p$from", from ?: tr("Other"), all) }
        // Those that don't say their size last, either way.
        StreamOrder.Biggest -> listOf(StreamGroup("all", null, kept.sortedWith(compareBy({ bytes(it) <= 0 }, { -bytes(it) }))))
        StreamOrder.Smallest -> listOf(StreamGroup("all", null, kept.sortedWith(compareBy({ bytes(it) <= 0 }, { bytes(it) }))))
    }.filter { it.rows.isNotEmpty() }
    return if (others.isEmpty()) groups else groups + StreamGroup("rest", null, others)
}

/** What gave the streams, in the order they came, where more than one did. */
fun streamSources(lines: List<StreamLine>): List<String> = lines.filter { it.stream }.mapNotNull { it.from }.distinct().takeIf { it.size > 1 }.orEmpty()

/** How many streams [pick] keeps. */
fun keptOf(lines: List<StreamLine>, pick: StreamPick) = lines.count { it.stream && pick.keeps(it) }

/** Torrentio's and others' flags for a stream's languages, by country. */
private val flagLanguages = mapOf(
    "GB" to "English", "US" to "English", "IN" to "Hindi", "IT" to "Italian", "ES" to "Spanish", "MX" to "Spanish", "FR" to "French", "DE" to "German",
    "RU" to "Russian", "JP" to "Japanese", "KR" to "Korean", "CN" to "Chinese", "TW" to "Chinese", "HK" to "Chinese", "PT" to "Portuguese", "BR" to "Portuguese",
    "NL" to "Dutch", "PL" to "Polish", "TR" to "Turkish", "UA" to "Ukrainian", "SA" to "Arabic", "AE" to "Arabic", "TH" to "Thai", "VN" to "Vietnamese",
    "ID" to "Indonesian", "MY" to "Malay", "PH" to "Filipino", "SE" to "Swedish", "DK" to "Danish", "NO" to "Norwegian", "FI" to "Finnish", "GR" to "Greek",
    "IL" to "Hebrew", "IR" to "Persian", "CZ" to "Czech", "HU" to "Hungarian", "RO" to "Romanian",
)
/** Three letters that name a language in a release's name (written in capitals there): not those that are words too. */
private val codeLanguages = mapOf(
    "ENG" to "English", "HIN" to "Hindi", "TAM" to "Tamil", "TEL" to "Telugu", "MAL" to "Malayalam", "KAN" to "Kannada", "BEN" to "Bengali", "ITA" to "Italian",
    "SPA" to "Spanish", "ESP" to "Spanish", "FRE" to "French", "FRA" to "French", "GER" to "German", "DEU" to "German", "RUS" to "Russian", "JPN" to "Japanese",
    "KOR" to "Korean", "CHI" to "Chinese", "POR" to "Portuguese", "ARA" to "Arabic", "TUR" to "Turkish", "POL" to "Polish", "UKR" to "Ukrainian", "THA" to "Thai",
    "VIE" to "Vietnamese", "IND" to "Indonesian",
)
/** Words for a language that aren't its name. */
private val otherWords = mapOf("latino" to "Spanish", "castellano" to "Spanish", "truefrench" to "French", "vff" to "French", "dublado" to "Portuguese", "multi" to MULTI, "dual" to MULTI)

/** The languages a stream's name says, by their English names ([languagesOf]'s), with [MULTI] for several. */
fun languagesIn(name: String): Set<String> {
    val out = LinkedHashSet<String>()
    // Flags: two regional letters, each outside the basic plane.
    val cps = ArrayList<Int>(); var i = 0
    while (i < name.length) { val c = name[i]; if (c.isHighSurrogate() && i + 1 < name.length) { cps += 0x10000 + ((c.code - 0xD800) shl 10) + (name[i + 1].code - 0xDC00); i += 2 } else { cps += c.code; i++ } }
    for (j in 0 until cps.size - 1) if (cps[j] in 0x1F1E6..0x1F1FF && cps[j + 1] in 0x1F1E6..0x1F1FF) {
        flagLanguages["${'A' + (cps[j] - 0x1F1E6)}${'A' + (cps[j + 1] - 0x1F1E6)}"]?.let { out += it }
    }
    for (w in Regex("[\\p{L}\\p{M}]+").findAll(plainLetters(name)).map { it.value }) {
        val low = w.lowercase()
        otherWords[low]?.let { out += it; continue }
        if (w.length == 3 && w.all { it.isUpperCase() }) codeLanguages[w]?.let { out += it; continue }
        if (w.length >= 4 || w.any { it.code > 0x2FF }) languagesOf.entries.firstOrNull { (_, v) -> low in v }?.let { out += it.key }
    }
    return out
}

/** A language as it is chosen by: its name in the app's language. */
fun languageWord(l: String) = tr(l)

/**
 * Above a long list of streams: what gave them as tabs, with how many each; the quality switch; then what is chosen in
 * Filters ([FiltersKey], beside the title), each to take away.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StreamBar(lines: List<StreamLine>, pick: StreamPick, onPick: (StreamPick) -> Unit) {
    val type = LocalType.current
    val sources = remember(lines) { streamSources(lines) }
    // Rows that scroll clip what is drawn outside them: room within for the ring a choice has under the mouse or a remote (6dp out).
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(2.dp)) {
        if (sources.isNotEmpty()) {
            val counts = remember(lines, pick) { (listOf<String?>(null) + sources).associateWith { keptOf(lines, pick.copy(from = it)) } }
            LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                items((listOf<String?>(null) + sources).size) { n ->
                    val s = (listOf<String?>(null) + sources)[n]; val on = pick.from == s; val none = counts[s] == 0 && !on
                    Column(Modifier.pressable(8.dp) { onPick(pick.copy(from = s)) }.padding(horizontal = 6.dp).padding(top = 4.dp), horizontalAlignment = Alignment.Start) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Txt(s ?: tr("All"), type.label.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (on) Ink.ivory else if (none) Ink.mute.copy(alpha = .5f) else Ink.mute))
                            Txt("${counts[s] ?: 0}", type.small.copy(fontSize = 12.sp, color = if (on) Ink.pandan else Ink.mute.copy(alpha = .7f)), Modifier.padding(start = 5.dp, bottom = 1.dp))
                        }
                        Box(Modifier.padding(top = 8.dp).height(2.dp).width(if (on) 28.dp else 0.dp).background(Ink.ivory, RoundedCornerShape(1.dp)))
                    }
                }
            }
        }
        // Each choice as wide as its word: a long language's scrolls rather than being cut. Not there with one quality alone.
        val steps = remember(lines) { lines.filter { it.stream }.map { qualityStep(it.face.height) }.distinct().sortedWith(compareBy({ it == 0 }, { -it })) }
        if (steps.size > 1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Row(Modifier.height(40.dp).background(Ink.line, RoundedCornerShape(12.dp)).padding(3.dp)) {
                for (q in listOf<Int?>(null) + steps) {
                    val on = pick.quality == q
                    // Side by side, touching: the ring within each, not over its neighbours.
                    Box(Modifier.widthIn(min = 52.dp).fillMaxHeight().pressable(9.dp, inside = RoundedCornerShape(9.dp)) { onPick(pick.copy(quality = q)) }.background(if (on) Ink.ivory else Ink.line, RoundedCornerShape(9.dp)).padding(horizontal = 12.dp), Alignment.Center) {
                        Txt(when (q) { null -> tr("Any"); 0 -> tr("Other"); else -> heightName(q)!! }, type.small.copy(fontWeight = FontWeight.Bold, color = if (on) Ink.base else Ink.ivory.copy(alpha = .8f)), maxLines = 1)
                    }
                }
            }
        }
        if (pick.set > 0) FlowRow(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            @Composable fun tag(text: String, off: StreamPick) = Row(Modifier.pressable(8.dp) { onPick(off) }.background(Ink.pandan.copy(alpha = .14f), RoundedCornerShape(8.dp)).padding(start = 10.dp, end = 8.dp, top = 5.dp, bottom = 5.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Txt(text, type.small.copy(fontWeight = FontWeight.Bold, color = Ink.pandan), maxLines = 1); Icon(Icons.close, 11.dp, Ink.pandan)
            }
            if (pick.order != StreamOrder.Quality) tag(pick.order.label, pick.copy(order = StreamOrder.Quality))
            pick.torrent?.let { tag(if (it) tr("Torrent") else tr("Direct"), pick.copy(torrent = null)) }
            pick.size?.let { tag(it.label, pick.copy(size = null)) }
            if (pick.langs.isNotEmpty()) tag(pick.langs.joinToString(", ") { languageWord(it) }, pick.copy(langs = emptySet()))
            if (pick.releases.isNotEmpty()) tag(releaseKinds.filter { it in pick.releases }.joinToString(", "), pick.copy(releases = emptySet()))
            if (pick.lights.isNotEmpty()) tag(lightKinds.filter { it in pick.lights }.joinToString(", ", transform = ::lightName), pick.copy(lights = emptySet()))
            Box(Modifier.pressable(8.dp) { onPick(pick.cleared()) }.padding(horizontal = 8.dp, vertical = 5.dp)) { Txt(tr("Clear all"), type.small.copy(fontWeight = FontWeight.Bold)) }
        }
    }
}

/**
 * The rest of what streams are narrowed by, in the list's place: their order, torrent or not, size, language, release
 * and light range. Each is one row saying what is chosen ("Any" where nothing is); one at a time opens beneath it, each
 * choice with how many it would keep, chosen again to take it away. It applies as it is chosen; the button goes back to the list.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColumnScope.StreamFilters(lines: List<StreamLine>, pick: StreamPick, first: FocusRequester, onPick: (StreamPick) -> Unit, onBack: () -> Unit) {
    val type = LocalType.current
    Row(Modifier.padding(horizontal = 18.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).pressable(20.dp, onClick = onBack), Alignment.Center) { Icon(Icons.back, 20.dp) }
        Txt(tr("Filters"), type.title.copy(fontSize = 20.sp), Modifier.weight(1f), maxLines = 2)
        if (pick.set > 0) Box(Modifier.pressable(10.dp) { onPick(pick.cleared()) }.padding(horizontal = 10.dp, vertical = 6.dp)) { Txt(tr("Reset"), type.small.copy(fontWeight = FontWeight.Bold)) }
    }
    val streams = remember(lines) { lines.filter { it.stream } }
    val langs = remember(lines) { streams.flatMap { it.langs }.groupingBy { it }.eachCount().entries.sortedWith(compareBy({ it.key != MULTI }, { -it.value })).map { it.key } }
    val made = remember(lines) { releaseKinds.filter { r -> streams.any { it.release == r } } }
    val lit = remember(lines) { lightKinds.filter { l -> streams.any { l in it.lights } } }
    // The one open, if any.
    var open by remember { mutableStateOf<String?>(null) }
    // What it says when nothing is chosen there: [none].
    @Composable fun section(key: String, name: String, value: String?, modifier: Modifier = Modifier, none: String = tr("Any"), body: @Composable () -> Unit) {
        val here = open == key
        Column(Modifier.fillMaxWidth().padding(bottom = 8.dp).background(Ink.line, RoundedCornerShape(14.dp))) {
            // Its ring a rounded line of its own a little within the card, open or not: never across the card or outside it.
            Row(modifier.padding(4.dp).fillMaxWidth().pressable(11.dp, inside = RoundedCornerShape(11.dp)) { open = if (here) null else key }.padding(horizontal = 12.dp, vertical = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Txt(name, type.label.copy(fontWeight = FontWeight.Bold), Modifier.weight(1f), maxLines = 2)
                Txt(value ?: none, type.small.copy(fontWeight = if (value != null) FontWeight.Bold else FontWeight.Normal, color = if (value != null) Ink.pandan else Ink.mute), Modifier.widthIn(max = 180.dp), maxLines = 1)
                Icon(Icons.down, 14.dp, Ink.mute, Modifier.graphicsLayer { rotationZ = if (here) 180f else 0f })
            }
            if (here) FlowRow(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { body() }
        }
    }
    @Composable fun choice(text: String, on: Boolean, n: Int?, then: () -> Unit) =
        Row(Modifier.pressable(10.dp, onClick = then).background(if (on) Ink.ivory else Ink.raised, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(5.dp), Alignment.Bottom) {
            Txt(text, type.small.copy(fontWeight = FontWeight.Bold, color = if (on) Ink.base else Ink.ivory), maxLines = 1)
            if (n != null) Txt("$n", type.small.copy(fontSize = 11.sp, color = if (on) Ink.base.copy(alpha = .6f) else Ink.mute))
        }
    fun <T> Set<T>.flip(x: T) = if (x in this) this - x else this + x
    Margins(60.dp, 60.dp) { val barred = rememberLazyListState(); LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().scrollBar(barred), barred, PaddingValues(24.dp, 10.dp, 24.dp, 10.dp)) {
        item("order") { section("order", tr("Sort"), pick.order.takeIf { it != StreamOrder.Quality }?.label, Modifier.focusRequester(first), StreamOrder.Quality.label) {
            for (o in StreamOrder.entries) choice(o.label, pick.order == o, null) { onPick(pick.copy(order = o)) }
        } }
        if (streams.any { it.torrent } && streams.any { !it.torrent }) item("kind") { section("kind", tr("Torrents"), pick.torrent?.let { if (it) tr("Torrent") else tr("Direct") }) {
            choice(tr("Direct"), pick.torrent == false, keptOf(lines, pick.copy(torrent = false))) { onPick(pick.copy(torrent = if (pick.torrent == false) null else false)) }
            choice(tr("Torrent"), pick.torrent == true, keptOf(lines, pick.copy(torrent = true))) { onPick(pick.copy(torrent = if (pick.torrent == true) null else true)) }
        } }
        if (streams.any { it.face.bytes > 0 }) item("size") { section("size", tr("Size"), pick.size?.label) {
            for (b in SizeBand.entries) choice(b.label, pick.size == b, keptOf(lines, pick.copy(size = b))) { onPick(pick.copy(size = if (pick.size == b) null else b)) }
        } }
        if (langs.isNotEmpty()) item("langs") { section("langs", tr("Language"), langs.filter { it in pick.langs }.takeIf { it.isNotEmpty() }?.joinToString(", ") { languageWord(it) }) {
            for (l in langs) choice(languageWord(l), l in pick.langs, keptOf(lines, pick.copy(langs = setOf(l)))) { onPick(pick.copy(langs = pick.langs.flip(l))) }
        } }
        // What a file was made from, and its light range: those the streams have, any number of them.
        if (made.size > 1 || made.isNotEmpty() && streams.any { it.release == null }) item("release") { section("release", tr("Release type"), made.filter { it in pick.releases }.takeIf { it.isNotEmpty() }?.joinToString(", ")) {
            for (r in made) choice(r, r in pick.releases, keptOf(lines, pick.copy(releases = setOf(r)))) { onPick(pick.copy(releases = pick.releases.flip(r))) }
        } }
        if (lit.size > 1) item("lights") { section("lights", tr("Picture"), lit.filter { it in pick.lights }.takeIf { it.isNotEmpty() }?.joinToString(", ", transform = ::lightName)) {
            for (l in lit) choice(lightName(l), l in pick.lights, keptOf(lines, pick.copy(lights = setOf(l)))) { onPick(pick.copy(lights = pick.lights.flip(l))) }
        } }
    } }
    Box(Modifier.padding(horizontal = 24.dp).fillMaxWidth().pressable(14.dp, ring = Ink.ivory, onClick = onBack).background(Ink.pandan, RoundedCornerShape(14.dp)).padding(14.dp), Alignment.Center) {
        Txt(tr("Show streams ({1})", keptOf(lines, pick)), type.label.copy(color = Ink.on, fontWeight = FontWeight.Bold), maxLines = 1)
    }
}

/**
 * Filters, beside the list's title: an icon alone, always in sight however many qualities the switch beneath has; how
 * many of its are set on it.
 */
@Composable
fun FiltersKey(pick: StreamPick, onFilters: () -> Unit) {
    val type = LocalType.current; val said = tr("Filters")
    Box(Modifier.size(44.dp).semantics { contentDescription = said }.pressable(12.dp, onClick = onFilters).background(Ink.line, RoundedCornerShape(12.dp)), Alignment.Center) {
        Icon(Icons.options, 18.dp, Ink.ivory)
        if (pick.set > 0) Txt("${pick.set}", type.small.copy(fontSize = 10.sp, fontWeight = FontWeight.Black, color = Ink.on), Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp).background(Ink.pandan, RoundedCornerShape(9.dp)).padding(horizontal = 5.dp))
    }
}
