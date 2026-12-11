package com.cinexdr

/*
 * Which stream plays first, as Stremio's add-ons and Nuvio order them: one that starts at once before one that must be
 * fetched first, the size the person set, then what has played from that host on this device, then seeders.
 */

/**
 * The largest size to start with, of what the person [asked] for (0: "What suits this device"): 1080p, 720p on a weak one,
 * as SkyStream starts at 1080p. A 4K file (StreamPlay's are many gigabytes on slow hosts) is slow to start; "Best there is"
 * (2160) asks for it.
 */
fun mostFor(asked: Int, weak: Boolean) = if (asked > 0) asked else if (weak) 720 else 1080

/** To play, once a stream that plays at once is found, how long others are given to answer before it starts: one better may come. */
const val STREAM_GRACE = 2500L

/**
 * A debrid service's copy that is ready: Torrentio's "[RD+]", Comet's "[RD⚡]", MediaFusion's "⚡", "cached". Not "Instant": StreamPlay
 * names a plain download link "Instant(Download)", and a 34 GB one went first.
 */
private val cachedMark = Regex("""\[[a-z]{2,4}\s?(?:\+|⚡)]|⚡|\bcached\b""", RegexOption.IGNORE_CASE)
/** One still to be fetched by the service: "[RD download]", "[RD⬇️]", "⏳", "uncached". */
private val uncachedMark = Regex("""\[[a-z]{2,4}\s?(?:⬇|⏳|download)|⏳|\buncached\b|\bnot[ -]cached\b""", RegexOption.IGNORE_CASE)
/** Filmed in a cinema, or a screener: the worst of any size. */
private val junkMark = Regex("""(?i)(?<![a-z0-9])(cam|camrip|hdcam|hd-?ts|telesync|hd-?tc|telecine|tsrip|screener|dvdscr)(?![a-z0-9])""")
/** What a weak device decodes slowly or not at all. */
private val heavyMark = Regex("""(?i)(?<![a-z0-9])(hevc|[xh]\.?265|av1|10.?bit|dv|dovi|dolby ?vision)(?![a-z0-9])""")
private val visionMark = Regex("""(?i)(?<![a-z0-9])(dv|dovi|dolby ?vision)(?![a-z0-9])""")
private val hdrMark = Regex("""(?i)(?<![a-z0-9])hdr""")

/** Plays as soon as it is opened: an address, not a torrent, and not a debrid copy still to be fetched. */
fun playsAtOnce(s: Stream) = !s.torrent && !uncachedMark.containsMatchIn(s.name) && !junkMark.containsMatchIn(s.name)

/** 0 ready (a debrid service's copy), 1 an address, 2 to be fetched first (a torrent, or a debrid copy not ready). */
fun readiness(s: Stream) = when {
    s.torrent || uncachedMark.containsMatchIn(s.name) -> 2
    cachedMark.containsMatchIn(s.name) -> 0
    else -> 1
}

fun isJunk(s: Stream) = junkMark.containsMatchIn(s.name)

private val sizeMark = Regex("""(?i)(?<![\d.])(\d{1,4}(?:[.,]\d{1,2})?)\s?(tb|tib|gb|gib|mb|mib)(?![a-z])""")
/** The file's size its name says ("[33.74GB]", "💾 4.2 GB", "700 MB"), in GB; null where it says none. */
fun gigabytesIn(name: String): Double? = sizeMark.find(name)?.let { m ->
    val n = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
    when (m.groupValues[2].lowercase().first()) { 't' -> n * 1024; 'm' -> n / 1024; else -> n }
}
/** Too large to start soon from most hosts: a remux of tens of GB (over 20 GB; over 8 on a weak device, often on slower Wi-Fi). */
fun isHuge(s: Stream, weak: Boolean) = (gigabytesIn(s.name) ?: 0.0) > if (weak) 8.0 else 20.0

/** Hard on this device: on a weak one, HEVC, AV1, 10-bit and Dolby Vision; on any, Dolby Vision alone (no HDR beside it). */
fun isHeavy(s: Stream, weak: Boolean) = if (weak) heavyMark.containsMatchIn(s.name) else visionMark.containsMatchIn(s.name) && !hdrMark.containsMatchIn(s.name)

/** "cdn3.vidcloud.co.uk:443" → "vidcloud.co.uk": who serves it, whatever its machine's name. Null for a magnet or a file. */
fun streamHost(url: String): String? {
    if (!url.startsWith("http", true)) return null
    val name = url.substringAfter("://").substringBefore('/').substringBefore('?').substringAfterLast('@').substringBefore(':').lowercase()
    if (name.isEmpty()) return null
    if (name.all { it.isDigit() || it == '.' }) return name
    val parts = name.split('.')
    val keep = if (parts.size >= 3 && parts.last().length == 2 && parts[parts.size - 2] in setOf("co", "com", "net", "org", "ac", "gov", "edu", "or", "ne", "go")) 3 else 2
    return parts.takeLast(keep).joinToString(".")
}

/** How a host has done here: its score (higher plays more often), and whether it has failed every time of a few. */
class HostRecord(val score: Double, val failing: Boolean)

/**
 * The person's words for streams to play first and last (Settings → Player → Quality), as Nuvio's "Auto-play regex match":
 * separated by commas, any case, each a word or words a stream's name says ("RD+", "1080p", "Vidcloud"), or between slashes a
 * pattern ("/\b(4k|2160p)\b/"). Of [first], the earlier word wins. A pattern that isn't one is taken as written.
 */
class Wanted(first: String, last: String) {
    private val first = termsOf(first); private val last = termsOf(last)
    val none get() = first.isEmpty() && last.isEmpty()
    /** Which of the first words [s] says: 0 for the first, and one past them all where it says none. */
    fun rank(s: Stream): Int { val t = textOf(s); return first.indexOfFirst { it.containsMatchIn(t) }.let { if (it < 0) first.size else it } }
    fun isLast(s: Stream) = textOf(s).let { t -> last.any { it.containsMatchIn(t) } }
    companion object {
        private fun textOf(s: Stream) = if (s.file == null) s.name else s.name + " " + s.file
        /** By the commas, but not those inside a /pattern/. */
        private fun split(words: String): List<String> {
            val out = ArrayList<String>(); val now = StringBuilder(); var pattern = false
            for (c in words) {
                if (c == ',' && !pattern) { out += now.toString(); now.clear(); continue }
                if (c == '/') { if (now.isBlank()) pattern = true else if (pattern) pattern = false }
                now.append(c)
            }
            out += now.toString()
            return out
        }
        fun termsOf(words: String): List<Regex> = split(words).map { it.trim() }.filter { it.isNotEmpty() }.map { w ->
            (if (w.length > 2 && w.startsWith('/') && w.endsWith('/')) runCatching { Regex(w.substring(1, w.length - 1), RegexOption.IGNORE_CASE) }.getOrNull() else null)
                ?: Regex(Regex.escape(w), RegexOption.IGNORE_CASE)
        }
    }
}

/**
 * Where a stream's name puts it for the languages chosen for its sound, [wanted] ([languagesOf]'s names, the first first):
 * 0 for the first, 1 for the second; then one whose name says none, or only "Multi"; last one that names only others.
 */
fun soundRank(name: String, wanted: List<String>): Int {
    if (wanted.isEmpty()) return 0
    val says = languagesIn(name) - MULTI
    wanted.indexOfFirst { it in says }.let { if (it >= 0) return it }
    return if (says.isEmpty()) wanted.size else wanted.size + 1
}

/**
 * Which of [streams] to begin with. [most]: the size the person set, or what the device is given (0 for no limit); within
 * it the largest first, then the smallest beyond it, unknown sizes last. Before size: one cam-filmed goes last, then one
 * from a host that has never played here, then one that must be fetched first. Within a size: a debrid service's ready
 * copy, one this device decodes easily, one not of tens of GB, the host that has played most, then most seeders; else as they came. Before all of
 * that, the person's own words ([wanted]): those it says to play last go last, and those to play first, first. After them and
 * the cam-filmed, the languages chosen for the sound ([sound], see [soundRank]).
 */
fun ranked(streams: List<Stream>, most: Int, weak: Boolean = false, host: (String) -> HostRecord? = { null }, wanted: Wanted? = null, sound: List<String> = emptyList()): List<Stream> {
    val tongues = sound.mapNotNull(::languageOf).distinct()
    val hosts = HashMap<String, HostRecord?>()
    fun record(s: Stream) = streamHost(s.url)?.let { h -> hosts.getOrPut(h) { host(h) } }
    return streams.withIndex().sortedWith(
        compareBy<IndexedValue<Stream>>(
            { if (wanted?.isLast(it.value) == true) 1 else 0 },
            { wanted?.rank(it.value) ?: 0 },
            { if (isJunk(it.value)) 1 else 0 },
            { soundRank(it.value.name, tongues) },
            { if (record(it.value)?.failing == true) 1 else 0 },
            { if (readiness(it.value) == 2) 1 else 0 },
            { if (most <= 0 || it.value.quality in 1..most) 0 else 1 },
        ).thenByDescending { val q = it.value.quality; if (most <= 0 || q <= most) q else -q }
            .thenBy { readiness(it.value) }
            .thenBy { if (isHeavy(it.value, weak)) 1 else 0 }
            .thenBy { if (isHuge(it.value, weak)) 1 else 0 }
            .thenByDescending { record(it.value)?.score ?: 0.5 }
            .thenByDescending { seedsIn(it.value.name) }
            .thenBy { it.index },
    ).map { it.value }
}
