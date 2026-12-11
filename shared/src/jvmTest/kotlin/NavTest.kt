package com.cinexdr

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class NavTest {
    /** A list removed from its own page: the removal pops the page, and its own "gone, so leave" takes nothing more (a tester landed in Settings). */
    @Test fun leavingTwiceTakesOnlyItself() {
        val nav = Nav(); val extensions = Screen.Extensions(Kind.CloudStream); val list = Screen.InList("https://example.com/repo.json")
        nav.push(extensions); nav.push(list)
        nav.pop()
        nav.leave(list)
        assertSame(extensions, nav.stack.last())
        nav.leave(extensions)
        assertEquals(0, nav.stack.size)
    }
}
