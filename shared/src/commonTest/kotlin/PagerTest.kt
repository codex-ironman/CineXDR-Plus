package com.cinexdr

import kotlinx.coroutines.runBlocking
import kotlin.test.*

class PagerTest {
    private fun t(n: Int) = Title("t$n", "u$n", "s")
    private fun p(r: IntRange, more: Boolean = true) = Page(r.map(::t), more)

    @Test fun pagesAppendWithoutRepeats() = runBlocking {
        val asked = mutableListOf<Int>()
        val pager = Pager(this, p(1..3)) { asked += it; if (it == 2) p(3..5) else p(6..6, false) }
        pager.next()!!.join(); assertEquals(5, pager.items.size)
        pager.next()!!.join(); assertEquals(6, pager.items.size); assertFalse(pager.more)
        pager.next(); assertEquals(listOf(2, 3), asked)
    }
    @Test fun aPageOfTheSameEndsIt() = runBlocking {
        val pager = Pager(this, p(1..3)) { p(1..3) }
        pager.next()!!.join(); assertEquals(3, pager.items.size); assertFalse(pager.more)
    }
    @Test fun aFailedPageIsAskedAgain() = runBlocking {
        var fail = true; val asked = mutableListOf<Int>()
        val pager = Pager(this, null) { asked += it; if (fail) error("down") else p(1..2, false) }
        pager.next()!!.join(); assertEquals("down", pager.failed); assertTrue(pager.more)
        fail = false; pager.next()!!.join(); assertEquals(2, pager.items.size); assertEquals(listOf(1, 1), asked)
    }
}
