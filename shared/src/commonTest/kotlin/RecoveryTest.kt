package com.cinexdr

import kotlin.test.*

class RecoveryTest {
    private fun s(q: Int) = Stream("s", "u$q", q, "M3U8", emptyMap(), false)
    private fun e(n: Int, name: String?) = Episode(name, null, n, "d$n", null, null, null)

    private fun run(streams: List<Stream>, weak: Boolean, why: (Attempt) -> Failure): List<Attempt> {
        val out = mutableListOf(Attempt(0, false)); val tried = mutableSetOf<Attempt>()
        while (out.size < 50) { val a = out.last(); tried += a; out += nextAttempt(streams, a, why(a), tried, weak) ?: break }
        assertTrue(out.size < 50, "never ends"); assertEquals(out.size, out.toSet().size, "repeats"); return out
    }

    @Test fun onlyStreamGoesToSoftware() = assertEquals(listOf(Attempt(0, false), Attempt(0, true)), run(listOf(s(1080)), true) { Failure.Decode })
    @Test fun weakTriesLowerOnTheChipFirst() = assertEquals(listOf(Attempt(0, false), Attempt(1, false), Attempt(1, true)), run(listOf(s(1080), s(720)), true) { Failure.Decode }.take(3))
    @Test fun strongKeepsItsQuality() = assertEquals(Attempt(0, true), run(listOf(s(1080), s(720)), false) { Failure.Decode }[1])
    @Test fun softwareTakesAtMost1080Where() = assertEquals(listOf(Attempt(0, false), Attempt(1, true)), run(listOf(s(2160), s(1080), s(720)), false) { Failure.Decode }.take(2))
    @Test fun everyWayIsTriedOnce() = assertEquals(6, run(listOf(s(1080), s(1080), s(0)), true) { Failure.Decode }.size)
    @Test fun deadServersAreSkippedInOrder() = assertEquals(listOf(0, 1, 2), run(listOf(s(1080), s(720), s(480)), true) { Failure.Other }.map { it.stream })
    /** A server that failed: its other streams wait until every other server's have been tried. */
    @Test fun deadServersOthersWait() {
        fun at(host: String, n: Int) = Stream("s", "https://$host/v$n.m3u8", 0, "M3U8", emptyMap(), false)
        val list = listOf(at("a.cx", 1), at("a.cx", 2), at("b.dev", 1), at("a.cx", 3), at("b.dev", 2), at("c.top", 1))
        assertEquals(listOf(0, 2, 5, 1, 3, 4), run(list, false) { Failure.Other }.map { it.stream })
        // One that plays: the first of another server is the one after the first failure.
        assertEquals(Attempt(2, false), nextAttempt(list, Attempt(0, false), Failure.Other, setOf(Attempt(0, false)), false))
    }
    /** The one opening, seen as in a person's report: its server answers nothing while the next ones' do. */
    @Test fun givingUp() {
        // Nothing come of it, another known to answer: 20 s, not 90.
        assertFalse(giveUp(19_000, false, Reach.Asking, true)); assertTrue(giveUp(20_000, false, Reach.Asking, true)); assertTrue(giveUp(20_000, false, Reach.Yes, true))
        // Its own server doesn't answer, is gone, or gives a page: 8 s, whatever the others do.
        assertTrue(giveUp(8_000, false, Reach.No, false)); assertTrue(giveUp(8_000, false, Reach.Gone, false)); assertTrue(giveUp(8_000, false, Reach.Page, false)); assertFalse(giveUp(7_000, false, Reach.No, true))
        // Bytes have come (a slow proxy's playlists), or none of the others is known to answer: 90 s, as before.
        assertFalse(giveUp(60_000, true, Reach.No, true)); assertFalse(giveUp(60_000, false, Reach.Asking, false)); assertTrue(giveUp(90_000, true, Reach.Yes, true))
        // A time the person set: nothing by then gives way, whatever is known; bytes that came still wait.
        assertFalse(giveUp(2_900, false, Reach.Asking, false, 3_000)); assertTrue(giveUp(3_000, false, Reach.Asking, false, 3_000)); assertTrue(giveUp(1_000, false, Reach.Yes, false, 1_000))
        assertFalse(giveUp(60_000, true, Reach.No, true, 1_000))
    }
    @Test fun emptyEnds() = assertNull(nextAttempt(listOf(s(0)), Attempt(0, true), Failure.Other, setOf(Attempt(0, true)), true))

    @Test fun pages() {
        assertEquals(12, pagesOf((1..1150).toList(), 100).size)
        assertEquals(1, pagesOf((1..120).toList(), 100).size)
        assertEquals((1..1150).toList(), pagesOf((1..1150).toList(), 100).flatten())
        assertEquals(listOf(emptyList<Int>()), pagesOf(emptyList<Int>(), 100))
    }
    @Test fun ownTitles() {
        for (n in listOf("Episode 5", "episode 05", "Ep. 5", "E5", "S1E5", "S1 E05", "Season 1 Episode 5", "第5集", "第 5 集", "5", "#5", "Episode 5 -", " ", null)) assertNull(ownTitle(n, 5), "$n")
        for (n in listOf("Episode 5: Home", "5. Home", "E5 - Home", "S01E05 · Home", "第5集 Home", "Episode 5 Home")) assertEquals("Home", ownTitle(n, 5), n)
        // Not its number, or not a number at all: left alone.
        for (n in listOf("Episode 6", "100 Days", "5 Seconds", "Epilogue", "Everyone", "7. Home")) assertEquals(n, ownTitle(n, 5))
        assertEquals("Special", ownTitle("Special", null))
        assertEquals("S1 E5", Episode("Episode 5", 1, 5, "d", null, null, null).full())
        assertEquals("E5  ·  Home", Episode("5. Home", null, 5, "d", null, null, null).full())
    }
    @Test fun numbers() {
        assertTrue(numbersOnly((1..100).map { e(it, "Episode $it") }))
        assertTrue(numbersOnly((1..100).map { e(it, "第${it}集") }))
        assertFalse(numbersOnly((1..100).map { e(it, "I'm Luffy! $it") }))
        assertFalse(numbersOnly((1..12).map { e(it, null) }))
    }
}
