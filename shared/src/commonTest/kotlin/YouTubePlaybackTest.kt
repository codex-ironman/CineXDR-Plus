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

    @Test fun segmentIndex() {
        fun box(name: String, size: Int) = byteArrayOf(0, 0, 0, size.toByte()) + name.encodeToByteArray() + ByteArray(size - 8)
        val prefix = box("ftyp", 12) + box("moov", 20) + box("sidx", 44)
        assertEquals(32..75, sidxRange(prefix))
        assertNull(sidxRange(prefix.copyOf(75)))
        assertNull(sidxRange(ByteArray(20)))
        assertNull(sidxRange(box("sidx", 44)))
        val video = YouTubeFile("https://example.org/v?a=1&b=2", mime = """video/mp4; codecs="avc1.640028"""")
        val xml = assertNotNull(dashTrack(video, "video", 32..75))
        assertTrue("a=1&amp;b=2" in xml)
        assertTrue("""indexRange="32-75"""" in xml)
        assertTrue("""range="0-31"""" in xml)
        assertNull(dashTrack(video, "audio", 32..75))
    }
}
