package com.cinexdr

import kotlinx.coroutines.*
import kotlin.test.*

class YouTubeMusicAttemptTest {
    @Test fun extractorTimeoutAllowsAnotherRoute() = runBlocking<Unit> {
        val first = musicAttempt<String>(2000) { withTimeout(10) { awaitCancellation() } }
        assertNull(first)
        assertEquals("next", musicAttempt(2000) { "next" })
    }

    @Test fun rejectedAndStalledProbesAreRecoverable() = runBlocking<Unit> {
        assertNull(musicAttempt<Int>(10) { awaitCancellation() })
        assertNull(musicAttempt<Int>(2000) { error("failed") })
        assertEquals(206, musicAttempt(2000) { 206 })
    }

    @Test fun skippingCancelsTheWholeLookup() = runBlocking<Unit> {
        var continued = false
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            musicAttempt<Int>(2000) { awaitCancellation() }
            continued = true
        }
        job.cancelAndJoin()
        assertFalse(continued)
    }
}
