package com.cinexdr

import kotlin.test.*

class YouTubePlaybackTest {
    @Test fun session() {
        val parsed = YouTubeSession.parse("""{"DATASYNC_ID":"456||123","SESSION_INDEX":2,"VISITOR_DATA":"abc%3D"}""")
        assertEquals(YouTubeSession("abc%3D", "123", "456", "2"), parsed)
        assertEquals("123", YouTubeSession.parse("""{"DATASYNC_ID":"123||"}""").user)
        assertNull(YouTubeSession.parse("").user)
        assertEquals("1700000000_9362c0a360a5f4a2489938a209306fd20ced68a6_u",
            youtubeSignature(1700000000, "secret", "https://www.youtube.com", "123"))
    }

    @Test fun playbackOrder() {
        assertEquals(listOf("visionOS", "NewPipe", "InnerTubeX"), youtubeClients)
    }
}
