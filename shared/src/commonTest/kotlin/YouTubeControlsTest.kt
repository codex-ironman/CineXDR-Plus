package com.cinexdr

import kotlin.test.*

class YouTubeControlsTest {
    @Test fun autoAndManual() {
        assertEquals(480, Prefs(ytQuality = 1080).youtubeLimit(true))
        assertEquals(720, Prefs().youtubeLimit(false))
        assertEquals(480, Prefs(ytQuality = 480, ytAuto = false).youtubeLimit(false))
        val choices = listOf(1080, 360, 720, 480).map { Stream("", "$it", it, "VIDEO", emptyMap(), false) }
        assertEquals(2, lowerYouTubeQuality(choices, 0))
        assertEquals(3, lowerYouTubeQuality(choices, 2))
        assertNull(lowerYouTubeQuality(choices, 1))
        assertNull(lowerYouTubeQuality(choices, 42))
        assertNull(lowerYouTubeQuality(listOf(choices[0].copy(type = "M3U8")) + choices, 0))
    }

    @Test fun seekClampsDragAndHandlesUnknownDuration() {
        assertEquals(0L, seekTarget(-10f, 100, 60000))
        assertEquals(30000L, seekTarget(50f, 100, 60000))
        assertEquals(60000L, seekTarget(101f, 100, 60000))
        assertEquals(0L, seekTarget(10f, 0, 100))
        assertEquals(0L, seekTarget(10f, 100, -1))
    }

    @Test fun verticalSwipes() {
        assertEquals(WatchSwipe.ToggleFull, watchSwipe(-70f, 56f, false, true))
        assertEquals(WatchSwipe.ToggleFull, watchSwipe(60f, 56f, true, true))
        assertEquals(WatchSwipe.Minimize, watchSwipe(60f, 56f, false, true))
        assertEquals(WatchSwipe.None, watchSwipe(35f, 56f, false, true))
        assertEquals(WatchSwipe.None, watchSwipe(60f, 56f, false, false))
        assertEquals(WatchSwipe.None, watchSwipe(-80f, 56f, true, true))
    }

    @Test fun pipWithoutFirstFrame() {
        assertEquals(1461366L, youtubeResumeAt(false, 0L, 1461366L))
        assertEquals(23000L, youtubeResumeAt(true, 23000L, 1461366L))
        assertTrue(canPipOnBack(true, false, false, false))
        assertFalse(canPipOnBack(false, false, false, false))
        assertFalse(canPipOnBack(true, true, false, false))
        assertFalse(canPipOnBack(true, false, true, false))
        assertFalse(canPipOnBack(true, false, false, true))
    }
}
