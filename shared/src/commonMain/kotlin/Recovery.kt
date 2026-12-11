package com.cinexdr

enum class Failure { Decode, Other }

/** What a stream's server says before it is played. [Page]: a web page, where a video should be. */
enum class Reach(val word: String) { Asking("Checking"), Yes("Reachable"), No("No answer"), Gone("Gone"), Page("Not a video"); val label get() = tr(word) }
fun reachOf(code: Int, kind: String?): Reach = when {
    code in 200..299 -> if (kind?.startsWith("text/html", true) == true) Reach.Page else Reach.Yes
    // Past the end of a small playlist: it is there.
    code == 416 -> Reach.Yes
    code == 404 || code == 410 -> Reach.Gone
    else -> Reach.No
}

/**
 * Whether to go on from a stream whose picture hasn't shown after [waitedMs], as a failure does. Its own server didn't answer,
 * is gone or gave a page, and nothing has come ([answered]: a length or bytes in hand): after 8 s. Nothing at all has come while
 * another stream's server is known to answer ([othersAnswer]): after 20 s. Otherwise after 90 s, as a slow proxy's playlists
 * come one at a time and can take most of a minute. Where the person set a time for each stream ([limitMs], over 0), one that has
 * sent nothing by then gives way, whatever else is known.
 */
fun giveUp(waitedMs: Long, answered: Boolean, own: Reach?, othersAnswer: Boolean, limitMs: Long = 0): Boolean = when {
    waitedMs >= 90_000 -> true
    answered -> false
    limitMs > 0 -> waitedMs >= limitMs
    own == Reach.No || own == Reach.Gone || own == Reach.Page -> waitedMs >= 8_000
    othersAnswer -> waitedMs >= 20_000
    else -> false
}

/** One way to play: a stream, and whether the processor decodes it instead of the video chip. */
data class Attempt(val stream: Int, val software: Boolean)

/**
 * What to try after a stream fails. A decode failure is about the encoding, so another server of the same quality fails the
 * same way: weak boxes try a lower quality on the chip first, everyone then lets the processor decode. Anything else is about
 * the server: the next one, the same way.
 */
fun nextAttempt(streams: List<Stream>, failed: Attempt, why: Failure, tried: Set<Attempt>, weak: Boolean): Attempt? {
    fun fresh(a: Attempt) = a !in tried && a != failed
    fun quality(i: Int) = streams[i].quality
    if (why == Failure.Decode) {
        if (!failed.software) {
            if (weak) streams.indices.filter { quality(it) in 1 until quality(failed.stream) }.sortedByDescending { quality(it) }
                .map { Attempt(it, false) }.firstOrNull(::fresh)?.let { return it }
            // The processor is asked for no more than 1080p where the list has one: a larger picture works it hard and warms the phone.
            if (quality(failed.stream) > 1080) streams.indices.filter { quality(it) in 1..1080 }.sortedByDescending { quality(it) }
                .map { Attempt(it, true) }.firstOrNull(::fresh)?.let { return it }
            Attempt(failed.stream, true).takeIf(::fresh)?.let { return it }
        }
        // The processor couldn't either: smaller ones it may manage.
        streams.indices.sortedBy { if (quality(it) == 0) Int.MAX_VALUE else quality(it) }.map { Attempt(it, true) }.firstOrNull(::fresh)?.let { return it }
        return streams.indices.map { Attempt(it, false) }.firstOrNull(::fresh)
    }
    val after = (failed.stream + 1 until streams.size) + (0 until failed.stream)
    // A server that failed fails its other streams too (StreamPlay's FrameX: eleven on one that answers 503): those of
    // another go first, and its own are tried only when nothing else is left.
    val down = (tried + failed).mapNotNull { streams.getOrNull(it.stream)?.url?.let(::hostOf) }.filter { it.isNotEmpty() }.toSet()
    val untried = after.map { Attempt(it, failed.software) }.filter { a -> fresh(a) && tried.none { it.stream == a.stream } }
    return untried.firstOrNull { hostOf(streams[it.stream].url) !in down } ?: untried.firstOrNull()
}

/** Episodes in pages a person can step through: 1-100, 101-200 … */
fun <T> pagesOf(items: List<T>, size: Int): List<List<T>> = if (items.size <= size + size / 4) listOf(items) else items.chunked(size)

/** "Episode 5: Title", "S1E5 Title", "5. Title", "第5集 Title": the number, and what may part it from the title. */
private val lead = Regex("^(?:(?:s(?:eason)?\\s*\\d+\\s*[-:.,]?\\s*)?(?:episode|epi|eps|ep|e)\\.?\\s*#?\\s*0*(\\d+)|第\\s*0*(\\d+)\\s*[集话話回期]|#?0*(\\d+)(?=\\s*(?:$|[-–—:.|·])))\\s*(?:[-–—:.|·]\\s*)*", RegexOption.IGNORE_CASE)

/** An episode's own title, without the number shown beside it; null when its name says only that. */
fun ownTitle(name: String?, number: Int?): String? {
    val n = name?.trim().orEmpty()
    if (n.isEmpty() || number == null) return n.ifEmpty { null }
    val m = lead.find(n) ?: return n
    if (m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.toIntOrNull() != number) return n
    return n.substring(m.range.last + 1).trim().ifEmpty { null }
}

/** A name that is only a number, as the source writes it ("Episode 29.1", "29", "第29集"): that number ("29.1"); else null. */
fun numberInName(name: String?): String? =
    Regex("^(?:(?:episode|epi|eps|ep|e)\\.?\\s*#?\\s*|第\\s*)?0*(\\d+(?:\\.\\d+)?)\\s*[集话話回期]?$", RegexOption.IGNORE_CASE).find(name?.trim().orEmpty())?.groupValues?.get(1)

/** "S1 E5  ·  Title", each part only when there is one. */
fun Episode.full(): String = listOfNotNull(place(season, number), ownTitle(name, number)).joinToString("  ·  ").ifEmpty { label }

/** A show's episode names say nothing beyond their numbers, so numbers alone are shown. */
fun numbersOnly(episodes: List<Episode>): Boolean =
    episodes.size > 12 && episodes.count { it.number != null && ownTitle(it.name, it.number) == null } > episodes.size * 9 / 10
