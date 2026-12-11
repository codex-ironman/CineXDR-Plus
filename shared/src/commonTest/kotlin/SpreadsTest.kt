package com.cinexdr

import kotlin.test.*

class SpreadsTest {
    @Test fun coverAloneThenPairs() =
        assertEquals(listOf(listOf(0), listOf(1, 2), listOf(3, 4), listOf(5)), spreadsOf(6) { false })

    @Test fun aWidePageIsAloneAndThoseAfterItPairAgain() =
        assertEquals(listOf(listOf(0), listOf(1), listOf(2), listOf(3, 4), listOf(5, 6)), spreadsOf(7) { it == 2 })

    @Test fun noneOrOne() {
        assertEquals(emptyList(), spreadsOf(0) { false })
        assertEquals(listOf(listOf(0)), spreadsOf(1) { false })
    }

    @Test fun webtoonSlicesAreToldFromPages() {
        assertTrue(webtoon(listOf(.4f, .3f, .7f)))
        assertFalse(webtoon(listOf(.7f, .68f, 1.4f)))
        assertFalse(webtoon(listOf(.3f)))
    }
}
