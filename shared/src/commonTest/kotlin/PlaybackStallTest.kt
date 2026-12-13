package com.cinexdr

import kotlin.test.*

class PlaybackStallTest {
    @Test fun waitsForRealPlaybackAndStopsAfterOneRetry() {
        val guard = PlaybackStall()
        assertFalse(guard.retry(0, false, true, 0, 0))
        assertFalse(guard.retry(15000, false, true, 0, 0))
        assertFalse(guard.retry(16000, true, false, 5000, 6000))
        assertFalse(guard.retry(17000, false, true, 6000, 6000))
        assertFalse(guard.retry(28000, false, true, 6000, 6250))
        assertFalse(guard.retry(39000, false, true, 6000, 6250))
        assertTrue(guard.retry(40000, false, true, 6000, 6250))
        assertFalse(guard.retry(60000, false, true, 6000, 6250))
        guard.reset()
        assertFalse(guard.retry(81000, false, true, 6000, 6250))
    }

    @Test fun pauseOrAudioInterruptionCancelsTimer() {
        val guard = PlaybackStall()
        guard.retry(0, true, false, 100, 200)
        guard.retry(10, false, true, 200, 200)
        assertFalse(guard.retry(15000, false, false, 200, 200))
        assertFalse(guard.retry(30000, false, true, 200, 200))
        assertFalse(guard.retry(42000, false, true, 900, 900))
    }
}
