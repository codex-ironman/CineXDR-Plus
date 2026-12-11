package com.cinexdr

import kotlin.test.*

class UpdatesTest {
    /** Betas in order, the final after its betas, the next version after both. */
    @Test fun order() {
        assertTrue(newerVersion("0.9.0-beta.2", "0.9.0-beta.1")); assertFalse(newerVersion("0.9.0-beta.1", "0.9.0-beta.2"))
        assertTrue(newerVersion("0.9.0-beta.10", "0.9.0-beta.9")); assertTrue(newerVersion("0.9.0", "0.9.0-beta.3")); assertFalse(newerVersion("0.9.0-beta.3", "0.9.0"))
        assertTrue(newerVersion("v0.9.1-beta.1", "0.9.0")); assertTrue(newerVersion("1.0.0", "0.9.9")); assertFalse(newerVersion("0.9.0", "0.9.0")); assertFalse(newerVersion("0.9.0-beta.1", "0.9.0-beta.1"))
    }

    /** The notes as the app shows them: what changed, without the downloads, links or marks, and every release's NOTES.md reads. */
    @Test fun notes() {
        val n = releaseNotes(java.io.File("../dist/v0.9.0-beta.6/NOTES.md").takeIf { it.exists() }?.readText() ?: SIX)
        assertEquals("Your Trakt, AniList, MyAnimeList and Simkl lists inside CineXDR+, a Glass theme, and profiles with extensions and passwords of their own.", n.lead)
        assertEquals(listOf("New", "Fixed", "Profiles in detail"), n.parts.map { it.heading })
        val glass = n.parts[0].points.first { it.name == "Glass theme" }
        assertEquals("Pages lie on soft colour and cards are frosted. Settings › Appearance › Theme", glass.text); assertFalse(glass.runsOn)
        val runs = n.parts[0].points.last()
        assertEquals("A Stremio add-on or Nuvio list pasted as a CloudStream list", runs.name); assertTrue(runs.runsOn); assertTrue(runs.text.startsWith("is now added"))
        assertTrue(n.parts.flatMap { it.points }.none { "**" in it.text || "`" in it.text || "streamlah-" in it.text })
        val ten = releaseNotes("A quick fix.\n\n**Fixed**\n- **Live TV on Home** shows again, see [Settings](https://x)\n- Plain `one`\n\n**Which file?**\n- Android: `a.apk`\n\n**Privacy:** none.")
        assertEquals("A quick fix.", ten.lead)
        assertEquals(listOf(NotePoint("Live TV on Home", "shows again, see Settings", true), NotePoint(null, "Plain one")), ten.parts.single().points)
        java.io.File("../dist").listFiles().orEmpty().mapNotNull { java.io.File(it, "NOTES.md").takeIf { f -> f.exists() } }.forEach { f ->
            val r = releaseNotes(f.readText()); assertTrue(r.parts.isNotEmpty(), f.path); assertTrue(r.parts.none { it.heading.lowercase() == "which file?" }, f.path)
        }
    }
}

internal const val SIX = """Your Trakt, AniList, MyAnimeList and Simkl lists inside CineXDR+, a Glass theme, and profiles with extensions and passwords of their own. Already on beta 5? CineXDR+ offers this update by itself.

**New**
- **Glass theme:** pages lie on soft colour and cards are frosted. Settings › Appearance › Theme
- **A Stremio add-on or Nuvio list pasted as a CloudStream list** is now added where it belongs

**Fixed**
- **The profile picture** no longer stays stuck

**Profiles in detail**
- **Shared** (the default): the same

**Which file?**
- Android: `streamlah-android.apk`
"""
