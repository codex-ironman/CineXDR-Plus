package com.cinexdr

import kotlin.test.*

class LyricsTest {
    @Test fun timed() {
        val l = parseLyrics("[ar:Someone]\n[ti:A song]\n[00:12.50]First line\n[00:15.3]Second\n[00:20.123][01:05.00]Chorus\n[00:30.00]\n")!!
        assertTrue(l.timed)
        assertEquals(listOf(12_500L, 15_300L, 20_123L, 30_000L, 65_000L), l.lines.map { it.first })
        assertEquals("Chorus", l.lines[4].second); assertEquals("", l.lines[3].second)
        assertEquals(-1, l.lineAt(1_000)); assertEquals(0, l.lineAt(12_500)); assertEquals(2, l.lineAt(25_000)); assertEquals(4, l.lineAt(99_000))
    }
    @Test fun plain() {
        val l = parseLyrics("Is this the real life?\n\nIs this just fantasy?")!!
        assertFalse(l.timed); assertEquals(2, l.lines.size); assertEquals(-1, l.lineAt(5000))
        assertNull(parseLyrics("  \n"))
        assertEquals("[01:02.34]", lrcStamp(62_340))
    }
    @Test fun names() {
        assertEquals("Aeroplane", lyricsTitle("Aeroplane (From \"Scene\")"))
        assertEquals("Song", lyricsTitle("Song - From \"X\""))
        assertEquals("Kesariya", lyricsTitle("Kesariya [Official Video]"))
        assertEquals("Hello", lyricsTitle("Hello (feat. Bob)"))
        assertEquals("Normal Song", lyricsTitle("Normal Song"))
        assertEquals("Sushin Shyam", lyricsArtist("Sushin Shyam, Gana Bala"))
        assertEquals("Apocalyptica", lyricsArtist("Apocalyptica"))
    }
}
