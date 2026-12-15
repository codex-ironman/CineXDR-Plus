package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

/** A song's words: each line with when it is sung ([atMs] null where they aren't timed). */
data class Lyrics(val lines: List<Pair<Long?, String>>) { val timed get() = lines.any { it.first != null } }

/** An LRC's lines ("[01:02.34]words", several stamps to a line), in time; plain lines as they are. */
fun parseLyrics(text: String): Lyrics? {
    val stamp = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    val timed = ArrayList<Pair<Long, String>>(); val plain = ArrayList<String>()
    for (raw in text.lines()) {
        val stamps = stamp.findAll(raw).toList()
        if (stamps.isEmpty()) { val l = raw.trim(); if (l.isNotEmpty() && !Regex("""^\[[a-z]+:.*]$""").matches(l)) plain += l; continue }
        val words = raw.substring(stamps.last().range.last + 1).trim()
        for (m in stamps) {
            val frac = m.groupValues[3]; val ms = when (frac.length) { 0 -> 0; 1 -> frac.toInt() * 100; 2 -> frac.toInt() * 10; else -> frac.take(3).toInt() }
            timed += (m.groupValues[1].toLong() * 60_000 + m.groupValues[2].toLong() * 1000 + ms) to words
        }
    }
    return if (timed.isNotEmpty()) Lyrics(timed.sortedBy { it.first }.map { it.first to it.second }) else if (plain.isNotEmpty()) Lyrics(plain.map { null to it }) else null
}

/** A song's bare name, as lyrics sites know it: without "(From \"Film\")", "- From Film", "(Official Video)", "[Lyrics]", "(feat. Someone)". */
fun lyricsTitle(t: String): String {
    var n = t
    n = n.replace(Regex("""\s*[(\[]\s*(from|feat\.?|ft\.?|featuring|official|lyric|lyrics|audio|video|full song|remaster)[^)\]]*[)\]]""", RegexOption.IGNORE_CASE), "")
    n = n.replace(Regex("""\s+[-–|]\s+(from|feat\.?|ft\.?|official|lyric|lyrics).*$""", RegexOption.IGNORE_CASE), "")
    return n.trim().ifEmpty { t }
}

/** The first of several artists ("A, B & C" → "A"). */
fun lyricsArtist(a: String): String = a.split(Regex("""\s*(,|&|\bx\b|\bfeat\.?|\bft\.?|\band\b)\s*""", RegexOption.IGNORE_CASE)).firstOrNull { it.isNotBlank() }?.trim() ?: a

/** Which line is sung at [ms]: the last begun; -1 before the first. */
fun Lyrics.lineAt(ms: Long): Int = lines.indexOfLast { (at, _) -> at != null && at <= ms }

/**
 * Words for songs: the source's own first (the person's server), then LRCLIB (lrclib.net: open, no key; asked by name,
 * artist, album and length, and as it asks, with the app's name). What was found, or not, is kept while the app runs.
 */
class MusicLyrics(private val platform: Platform, private val source: suspend (String) -> MusicSource?) {
    private val known = HashMap<String, Lyrics?>()
    /** Where each one's words came from ("lrclib" for LRCLIB's). */
    val from = HashMap<String, String>()
    private val one = Mutex()
    private val agent = mapOf("User-Agent" to "CineXDR v$APP_VERSION (https://github.com/codex-ironman/cinexdr)", "Accept" to "application/json")

    suspend fun of(s: Song): Lyrics? = one.withLock {
        if (s.live) return null
        if (known.containsKey(s.key)) return known[s.key]
        val own = runCatching { source(s.source)?.lyrics(s) }.getOrNull()?.let(::parseLyrics)
        // A source's words that aren't timed (YouTube Music's never are) can't follow the song: LRCLIB's timed ones first, where it has them.
        val got = own?.takeIf { it.timed } ?: runCatching { lrclib(s) }.getOrNull()?.takeIf { it.timed || own == null }?.also { from[s.key] = "lrclib" } ?: own
        known[s.key] = got
        got
    }

    private suspend fun lrclib(s: Song): Lyrics? {
        val artist = s.artist ?: return null
        val named = lrclibAs(s, s.title, artist, s.album)
        if (named?.timed == true) return named
        // As YouTube names them ("Aeroplane (From \"Scene\")", several artists): asked again by the bare name and the first artist.
        val title = lyricsTitle(s.title); val first = lyricsArtist(artist)
        if (title == s.title && first == artist) return named
        val bare = lrclibAs(s, title, first, null)
        return if (bare?.timed == true) bare else named ?: bare
    }

    private suspend fun lrclibAs(s: Song, title: String, artist: String, album: String?): Lyrics? {
        fun pick(o: JsonObject?) = o?.let { (it["syncedLyrics"] as? JsonPrimitive)?.contentOrNull ?: (it["plainLyrics"] as? JsonPrimitive)?.contentOrNull }?.let(::parseLyrics)
        val q = "track_name=${encodePart(title)}&artist_name=${encodePart(artist)}" + (album?.let { "&album_name=${encodePart(it)}" } ?: "") + (if (s.ms > 0) "&duration=${s.ms / 1000}" else "")
        val a = platform.send("https://lrclib.net/api/get?$q", agent, null, "GET")
        if (a.ok) pick(runCatching { Json.parseToJsonElement(a.text) as JsonObject }.getOrNull())?.let { return it }
        // Not found as it is named: a search by its name and artist, the timed ones first.
        val b = platform.send("https://lrclib.net/api/search?track_name=${encodePart(title)}&artist_name=${encodePart(artist)}", agent, null, "GET")
        if (!b.ok) return null
        val all = runCatching { Json.parseToJsonElement(b.text) as JsonArray }.getOrNull().orEmpty().mapNotNull { it as? JsonObject }
        val near = all.filter { o -> s.ms <= 0 || ((o["duration"] as? JsonPrimitive)?.doubleOrNull?.let { kotlin.math.abs(it * 1000 - s.ms) < 4000 } ?: false) }
        return pick(near.firstOrNull { it["syncedLyrics"] is JsonPrimitive && it["syncedLyrics"] !is JsonNull } ?: near.firstOrNull())
    }
}

/**
 * What a source doesn't say of a song, from MusicBrainz (its album) and the Cover Art Archive (the album's picture):
 * asked once a second at most, as MusicBrainz asks, with the app's name; what was found kept while the app runs.
 */
class MusicFacts(private val platform: Platform) {
    private val known = HashMap<String, Song?>()
    private val one = Mutex()
    private var last = 0L
    private val agent = mapOf("User-Agent" to "CineXDR/$APP_VERSION ( https://github.com/codex-ironman/cinexdr )", "Accept" to "application/json")

    /** [s] with an album and its picture where it had none; null where nothing was found. */
    suspend fun fill(s: Song): Song? = one.withLock {
        if (s.live || s.art != null && s.album != null || s.artist == null) return null
        if (known.containsKey(s.key)) return known[s.key]
        val wait = 1100 - (platform.now() - last); if (wait > 0) kotlinx.coroutines.delay(wait)
        last = platform.now()
        val got = runCatching {
            val q = encodePart("recording:\"${s.title.replace("\"", "")}\" AND artist:\"${s.artist.replace("\"", "")}\"")
            val a = platform.send("https://musicbrainz.org/ws/2/recording/?query=$q&fmt=json&limit=15", agent, null, "GET")
            if (!a.ok) return@runCatching null
            val recordings = (Json.parseToJsonElement(a.text) as JsonObject)["recordings"] as? JsonArray ?: return@runCatching null
            // By this very artist and of this very name, not another of the same words.
            fun JsonObject.by() = (this["artist-credit"] as? JsonArray)?.firstOrNull()?.let { it as? JsonObject }?.musicText("name")
            val same = recordings.mapNotNull { it as? JsonObject }.filter { ((it["score"] as? JsonPrimitive)?.intOrNull ?: 0) >= 90 && it.by().equals(s.artist, true) && it.musicText("title").equals(s.title, true) }
            // A live or other version says so in its disambiguation: the plain one first.
            val releases = same.filter { it.musicText("disambiguation") == null }.ifEmpty { same }
                .flatMap { r -> (r["releases"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject } }
            // The album it first came out on: official, an album, not a compilation or a live one; the earliest.
            fun JsonObject.group() = this["release-group"] as? JsonObject
            fun JsonObject.plain() = musicText("status") == "Official" && group()?.musicText("primary-type") == "Album" && (group()?.get("secondary-types") as? JsonArray).isNullOrEmpty()
            val release = (releases.filter { it.plain() }.ifEmpty { releases.filter { it.musicText("status") == "Official" } }.ifEmpty { releases })
                .minByOrNull { it.musicText("date")?.takeIf { d -> d.length >= 4 } ?: "9999" } ?: return@runCatching null
            val group = (release["release-group"] as? JsonObject)?.musicText("id")
            val art = s.art ?: group?.let { "https://coverartarchive.org/release-group/$it/front-500" }
            s.copy(album = s.album ?: release.musicText("title"), art = art)
        }.getOrNull()
        // Busy (it says so to those who ask too often): asked again another time.
        if (got != null) known[s.key] = got
        got
    }
}

/** The song's words as it plays: the line sung lit and kept in the middle, as the novel reader's sentence read aloud is; a line touched is gone to. */
@Composable
fun LyricsView(s: Song) {
    val store = LocalStore.current; val type = LocalType.current; val p = store.music.player
    var lyrics by remember(s.key) { mutableStateOf<Lyrics?>(null) }
    var looked by remember(s.key) { mutableStateOf(false) }
    LaunchedEffect(s.key) { lyrics = store.music.lyrics.of(s); looked = true }
    val l = lyrics
    if (l == null) { Box(Modifier.fillMaxSize(), Alignment.Center) { if (!looked) Busy() else Txt(if (s.live) tr("A station has no words to show") else tr("No words for this song"), type.body) }; return }
    val now = if (l.timed) l.lineAt(p.positionMs + 300) else -1
    // Untimed words still go along with the song, as far through them as it is through itself (no line lit).
    val about = if (!l.timed && p.durationMs > 0) ((p.positionMs.toFloat() / p.durationMs) * l.lines.size).toInt().coerceIn(0, l.lines.size - 1) else -1
    val follow = if (now >= 0) now else about
    val list = rememberLazyListState()
    // Scrolled by hand, it stays there a few seconds before it follows the song again.
    val dragged by list.interactionSource.collectIsDraggedAsState()
    var touched by remember { mutableStateOf(false) }
    LaunchedEffect(dragged) { if (dragged) touched = true else if (touched) { kotlinx.coroutines.delay(4000); touched = false } }
    var placed by remember(s.key) { mutableStateOf(false) }
    LaunchedEffect(follow, touched, dragged) {
        if (follow < 0 || touched || dragged) return@LaunchedEffect
        // Its height is known once it is laid out: the line sung a third of the way down.
        val tall = androidx.compose.runtime.snapshotFlow { list.layoutInfo.viewportSize.height }.first { it > 0 }
        if (!placed) { list.scrollToItem(follow, -tall / 3); placed = true } else list.animateScrollToItem(follow, -tall / 3)
    }
    LazyColumn(Modifier.fillMaxSize().scrollBar(list), list, contentPadding = PaddingValues(vertical = 40.dp)) {
        itemsIndexed(l.lines) { i, (at, words) ->
            val lit = i == now; val past = l.timed && i < now
            // The line sung in full ink, the rest faint; no box around it.
            Txt(words.ifEmpty { "♪" }, type.title.copy(fontSize = if (LocalWide.current) 34.sp else 30.sp, lineHeight = if (LocalWide.current) 42.sp else 37.sp, fontWeight = FontWeight.Bold, color = if (lit || !l.timed) Ink.ivory else Ink.ivory.copy(alpha = if (past) .3f else .42f)),
                Modifier.fillMaxWidth().then(if (at != null) Modifier.pressable(8.dp) { p.seek(at) } else Modifier).padding(vertical = 8.dp), maxLines = 6)
        }
        if (store.music.lyricsFrom(s) == "lrclib") item { Txt(tr("Words from LRCLIB"), type.small, Modifier.padding(10.dp)) }
    }
}
