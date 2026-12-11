package com.cinexdr

import kotlin.test.*

class StreamFilterTest {
    /** The languages a name says: by name, by flag, by three capitals, and several ("Multi"); not words that only look like codes. */
    @Test fun languages() {
        assertEquals(setOf("English"), languagesIn("🐧 PenguPlay 4K • 2Peckle • 🇬🇧 English"))
        assertEquals(setOf("Italian", "English"), languagesIn("Torrentio 1080p 👤 12 🇮🇹 / 🇬🇧"))
        assertEquals(setOf(MULTI, "Hindi", "Tamil"), languagesIn("Movie.2026.1080p.WEB-DL.MULTi [Hindi + Tamil] x264"))
        assertEquals(setOf("Hindi", "English"), languagesIn("Movie.2026.720p.HIN-ENG.x264"))
        assertEquals(setOf(MULTI), languagesIn("Dual Audio 1080p"))
        assertEquals(setOf("Spanish"), languagesIn("Película Latino 1080p"))
        assertEquals(setOf("Hindi"), languagesIn("फ़िल्म हिन्दी 1080p"))
        // "the", "and", "pan" and lower-case codes are words, not languages; nor are two letters.
        assertEquals(emptySet(), languagesIn("The.Odyssey.2026.and.Pan.1080p.WEB-DL.mkv en es"))
        assertEquals(emptySet(), languagesIn("Server 2"))
    }
    private fun line(name: String, from: String?, torrent: Boolean = false) = streamLine(name, Stream(name, "https://x/$name", 0, if (torrent) TORRENT else "VIDEO", emptyMap(), false, from = from))
    private val lines = listOf(
        line("PenguPlay 4K REMUX DV HDR10+ 💾 68.4 GB 🇬🇧", "PenguPlay"),
        line("Torrentio 1080p WEB-DL x264 💾 2.1 GB 🇮🇹", "Torrentio", torrent = true),
        line("CNCVerse 4K HDR WEB-DL Multi 💾 8.4 GB", "CNCVerse · Main"),
        line("PenguPlay 720p 💾 900 MB Hindi", "PenguPlay"),
        line("Server 2", "PenguPlay"),
        streamLine("Torrents not shown (3)", null),
    )
    /** By quality, its groups by height, the bigger first; by provider, a group for each in the order they came; a row that isn't a stream always last. */
    @Test fun arranging() {
        fun shape(g: List<StreamGroup>) = g.map { it.name to it.rows }
        assertEquals(listOf("4K" to listOf(0, 2), "1080p" to listOf(1), "720p" to listOf(3), "Quality not given" to listOf(4), null to listOf(5)), shape(arranged(lines, StreamPick())))
        assertEquals(listOf("PenguPlay" to listOf(0, 3, 4), "Torrentio" to listOf(1), "CNCVerse · Main" to listOf(2), null to listOf(5)), shape(arranged(lines, StreamPick(order = StreamOrder.Provider))))
        assertEquals(listOf(null to listOf(0, 2, 1, 3, 4), null to listOf(5)), shape(arranged(lines, StreamPick(order = StreamOrder.Biggest))))
        assertEquals(listOf(null to listOf(3, 1, 2, 0, 4), null to listOf(5)), shape(arranged(lines, StreamPick(order = StreamOrder.Smallest))))
        assertEquals(listOf<Pair<String?, List<Int>>>(null to listOf(5)), shape(arranged(lines, StreamPick(from = "Nobody"))))
    }
    /** What a file was made from, by its name: the first that it says, a camera's before all; and its light range. */
    @Test fun releases() {
        assertEquals("REMUX", releaseOf("4K BluRay REMUX HDR10+"))
        assertEquals("BluRay", releaseOf("The.Odyssey.2026.1080p.BluRay.x265"))
        assertEquals("WEB-DL", releaseOf("2Peckle • WEB-DL • HEVC"))
        assertEquals("WEB-DL", releaseOf("Movie.2026.1080p.WEB.x264"))
        assertEquals("WEBRip", releaseOf("Movie 720p WEBRip"))
        assertEquals("HDTV", releaseOf("Show.S01E01.HDTV.x264"))
        assertEquals("DVD", releaseOf("Old.Film.DVDRip"))
        assertEquals("CAM", releaseOf("New.Film.2026.HDCAM.WEB-DL"))
        assertNull(releaseOf("Server 2")); assertNull(releaseOf("Webster's 1080p"))
        assertEquals(setOf("DV", "HDR10+"), lines[0].lights); assertEquals(setOf("HDR"), lines[2].lights); assertEquals(setOf("SDR"), lines[1].lights)
    }
    /** Each filter, and they together; the tabs are what gave them, in the order they came. */
    @Test fun narrowing() {
        assertEquals(listOf("PenguPlay", "Torrentio", "CNCVerse · Main"), streamSources(lines))
        assertEquals(5, keptOf(lines, StreamPick()))
        assertEquals(3, keptOf(lines, StreamPick(from = "PenguPlay")))
        assertEquals(2, keptOf(lines, StreamPick(quality = 2160)))
        assertEquals(1, keptOf(lines, StreamPick(quality = 0)))
        assertEquals(1, keptOf(lines, StreamPick(torrent = true)))
        assertEquals(4, keptOf(lines, StreamPick(torrent = false)))
        assertEquals(1, keptOf(lines, StreamPick(size = SizeBand.Small)))
        assertEquals(2, keptOf(lines, StreamPick(size = SizeBand.Middle)))
        assertEquals(1, keptOf(lines, StreamPick(size = SizeBand.Big)))
        assertEquals(2, keptOf(lines, StreamPick(langs = setOf("English", "Hindi"))))
        assertEquals(2, keptOf(lines, StreamPick(lights = setOf("DV", "HDR"))))
        assertEquals(3, keptOf(lines, StreamPick(lights = setOf("SDR"))))
        assertEquals(2, keptOf(lines, StreamPick(releases = setOf("WEB-DL"))))
        assertEquals(1, keptOf(lines, StreamPick(releases = setOf("REMUX"))))
        assertEquals(1, keptOf(lines, StreamPick(from = "PenguPlay", quality = 2160, lights = setOf("DV"), langs = setOf("English"))))
        val p = StreamPick(from = "PenguPlay", quality = 720, torrent = false, size = SizeBand.Small, langs = setOf("Hindi"), releases = setOf("WEB-DL"), lights = setOf("HDR"), order = StreamOrder.Biggest)
        assertEquals(6, p.set); assertEquals(StreamPick(from = "PenguPlay", quality = 720), p.cleared())
        // One source alone has no tabs.
        assertEquals(emptyList(), streamSources(lines.filter { it.from == "PenguPlay" }))
    }
}
