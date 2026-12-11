package com.cinexdr

import kotlin.test.*

class EngineHeapTest {
    private val gb = 1L shl 30

    /** A quarter of the computer's memory, from 700 MB (as before) to 4 GB. */
    @Test fun quarter() {
        assertEquals(700, engineHeapMb(0))
        assertEquals(700, engineHeapMb(2 * gb))
        assertEquals(2048, engineHeapMb(8 * gb))
        assertEquals(4096, engineHeapMb(16 * gb))
        assertEquals(4096, engineHeapMb(64 * gb))
    }
}
