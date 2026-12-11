package com.cinexdr

import kotlin.test.*

class WatchingTest {
    private val t = Title("Show", "u", "s")
    private fun e(n: Int, s: Int? = 1, dub: String? = null) = Episode("Ep $n", s, n, "d$s-$n$dub", null, null, dub)
    private fun d(eps: List<Episode>, status: String? = "Ongoing", airs: Boolean = false) = Details(t, null, null, emptyList(), null, null, eps, emptyList(), emptyList(), status, airs)
    private fun p(x: Episode, pos: Long = 95) = Progress(t, x.data, x.name, pos, 100, 1000, x.season, x.number)

    @Test fun halfwayStays() = assertEquals(50, settle(p(e(3), 50), d((1..13).map { e(it) }))!!.positionMs)
    @Test fun finishedMovesToTheNext() { val q = settle(p(e(3)), d((1..13).map { e(it) }))!!; assertEquals(4, q.number); assertEquals(0, q.positionMs); assertFalse(q.caughtUp) }
    @Test fun lastOfACompletedShowLeaves() = assertNull(settle(p(e(13)), d((1..13).map { e(it) }, "Completed")))
    @Test fun completedButAnotherIsAnnouncedStays() = assertTrue(settle(p(e(13)), d((1..13).map { e(it) }, "Completed", true))!!.caughtUp)
    @Test fun lastOfAnAiringShowIsCaughtUp() { val q = settle(p(e(13)), d((1..13).map { e(it) }))!!; assertTrue(q.caughtUp); assertEquals(13, q.number) }
    @Test fun unknownStatusIsCaughtUpToo() { val q = settle(p(e(13)), d((1..13).map { e(it) }, null))!!; assertTrue(q.caughtUp); assertFalse(q.statusKnown) }
    @Test fun goesOnToTheNextSeason() { val q = settle(p(e(2)), d(listOf(e(1), e(2), e(1, 2))))!!; assertEquals(2 to 1, q.season to q.number) }
    @Test fun newestFirstListsPlayForward() = assertEquals(4, settle(p(e(3)), d((13 downTo 1).map { e(it) }))!!.number)
    @Test fun staysOnItsDub() { val q = settle(p(e(1, 1, "Dub")), d(listOf(e(1, 1, "Sub"), e(2, 1, "Sub"), e(1, 1, "Dub"), e(2, 1, "Dub"))))!!; assertEquals("d1-2Dub", q.data) }
    @Test fun aFilmLeaves() = assertNull(settle(Progress(t, "x", null, 95, 100, 1), d(emptyList())))
    @Test fun withoutDetailsItWaits() { val q = settle(p(e(13)), null)!!; assertFalse(q.caughtUp); assertTrue(due(q, CHECK_EVERY_MS)) }

    @Test fun newEpisodeComesBackMarked() { val q = recheck(p(e(13)).copy(caughtUp = true), d((1..14).map { e(it) }), emptySet(), 9)!!; assertEquals(14, q.number); assertTrue(q.newEpisode); assertFalse(q.caughtUp); assertEquals(9, q.at) }
    @Test fun oneSeenElsewhereIsSkipped() = assertEquals(15, recheck(p(e(13)).copy(caughtUp = true), d((1..15).map { e(it) }), setOf("1:14"), 9)!!.number)
    @Test fun endedSinceLeaves() = assertNull(recheck(p(e(13)).copy(caughtUp = true), d((1..13).map { e(it) }, "Completed"), emptySet(), 9))
    @Test fun changedAddressesAreFoundByNumber() { val q = recheck(p(e(13)).copy(caughtUp = true, data = "old"), d((1..14).map { e(it) }), emptySet(), 9)!!; assertEquals(14, q.number) }
    @Test fun hidesAfterAMonthOnlyIfUnknown() {
        val old = p(e(13)).copy(caughtUp = true, at = 0); val now = 31L * 24 * 3600 * 1000
        assertFalse(shows(old, now)); assertTrue(shows(old.copy(statusKnown = true), now)); assertTrue(shows(old.copy(caughtUp = false), now))
    }
    // Cinemeta lists The Mentalist's specials as season 0: Play began there, where no add-on has streams.
    @Test fun extrasAreNotTheStory() {
        val all = listOf(e(1, 0), e(2, 0), e(1), e(2), e(1, 2))
        assertEquals(listOf("d1-1null", "d1-2null", "d2-1null"), queue(all, all[2]).map { it.data })
        assertEquals(listOf("d1-1null", "d1-2null", "d2-1null", "d0-1null", "d0-2null"), queue(all, all[0]).map { it.data })
        assertNull(settle(p(e(1, 2)), d(all, "Completed")))
        assertEquals(listOf("d0-1null"), queue(listOf(e(1, 0)), e(1, 0)).map { it.data })
    }
    @Test fun places() { assertEquals("S2 E13", place(2, 13)); assertEquals("E13", place(null, 13)); assertNull(place(1, null)) }
}
