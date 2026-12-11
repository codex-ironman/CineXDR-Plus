package com.cinexdr

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** Where a computer offers to keep downloads: only the folders its own system has, and the person's own. */
class DesktopPlacesTest {
    private fun home() = kotlin.io.path.createTempDirectory("sl-home").toFile()
    private fun names(p: List<KeepPlace>) = p.map { it.label }

    @Test fun mac() {
        val h = home(); File(h, "Downloads").mkdirs(); File(h, "Movies").mkdirs(); File(h, "Videos").mkdirs()
        val p = computerPlaces("Mac OS X", h, File(h, "app/downloads"), emptyList()) { null }
        assertEquals(listOf("CineXDR+'s own folder", "Download folder", "Movies folder"), names(p))
        assertEquals(File(h, "Movies/CineXDR+").path, p[2].path)
        assertFalse(p[0].shared); assert(p[1].shared && p[2].shared)
        // Offered, not made: nothing is put in Downloads until something is kept there.
        assertFalse(File(h, "Downloads/CineXDR+").exists())
    }

    @Test fun windows() {
        val h = home(); File(h, "Downloads").mkdirs(); File(h, "Videos").mkdirs(); File(h, "Movies").mkdirs()
        val p = computerPlaces("Windows 11", File("/nowhere"), File(h, "app"), emptyList()) { if (it == "USERPROFILE") h.path else null }
        assertEquals(listOf("CineXDR+'s own folder", "Download folder", "Videos folder"), names(p))
    }

    @Test fun linuxFollowsUserDirs() {
        val h = home(); File(h, "Téléchargements").mkdirs(); File(h, "Vidéos").mkdirs(); File(h, "Videos").mkdirs(); File(h, ".config").mkdirs()
        File(h, ".config/user-dirs.dirs").writeText("# from xdg-user-dirs-update\nXDG_DOWNLOAD_DIR=\"\$HOME/Téléchargements\"\nXDG_VIDEOS_DIR=\"\$HOME/Vidéos\"\n")
        val p = computerPlaces("Linux", h, File(h, ".local/share/CineXDR/downloads"), emptyList()) { null }
        assertEquals(listOf(File(h, "Téléchargements/CineXDR+").path, File(h, "Vidéos/CineXDR+").path), p.drop(1).map { it.path })
        // Without them (or a folder that isn't there), only what there is.
        val bare = home(); File(bare, "Downloads").mkdirs()
        assertEquals(listOf("CineXDR+'s own folder", "Download folder"), names(computerPlaces("Linux", bare, File(bare, "own"), emptyList()) { null }))
    }

    @Test fun chosenFolders() {
        val h = home(); val films = File(h, "Films").apply { mkdirs() }
        val p = computerPlaces("Linux", h, File(h, "own"), listOf(films.path, File(h, "gone").path)) { null }
        assertEquals(listOf("CineXDR+'s own folder", "Films"), names(p))
        assertEquals(films.path, p.last().path); assert(p.last().shared)
    }
}
