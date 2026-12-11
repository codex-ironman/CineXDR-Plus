package com.cinexdr

import kotlinx.serialization.json.Json
import kotlin.test.*

class BackupTest {
    private fun t(n: String) = Title(n, "/$n", "src")
    private fun p(n: String, at: Long) = Progress(t(n), "d", positionMs = 1, durationMs = 2, at = at)

    @Test fun readsItsOwn() {
        val b = Backup(version = "1", made = 5, saved = Saved(library = listOf(t("a")), profiles = listOf(Profile(MAIN, "Me"), Profile("x", "Kid"))), shelves = mapOf("x" to Shelf(library = listOf(t("k")))))
        val back = parseBackup(Json.encodeToString(b))!!
        assertEquals(listOf("a"), back.shelfOf(MAIN)!!.library.map { it.name })
        assertEquals(listOf("k"), back.shelfOf("x")!!.library.map { it.name })
        assertNull(parseBackup("""{"datastore":{"_String":{}}}"""))
        assertNull(parseBackup("""{"app":"Other"}"""))
        assertNull(parseBackup("not json"))
    }

    @Test fun nothingIsLost() {
        val here = Shelf(library = listOf(t("a"), t("b")), history = listOf(p("a", 10), p("b", 30)), marks = mapOf("src|/a" to mapOf("e1" to 1f, "e2" to .3f)),
            collections = listOf(OwnList("c1", "Later", listOf(t("a")))))
        val theirs = Shelf(library = listOf(t("b"), t("c")), history = listOf(p("a", 20), p("b", 5), p("c", 1)), marks = mapOf("src|/a" to mapOf("e1" to .5f, "e2" to .8f), "src|/c" to mapOf("e1" to 1f)),
            collections = listOf(OwnList("c1", "Later", listOf(t("a"), t("c"))), OwnList("c2", "Dropped", listOf(t("d")))))
        val m = here.merged(theirs)
        assertEquals(listOf("a", "b", "c"), m.library.map { it.name })
        // The newer place of each, newest first.
        assertEquals(listOf("b" to 30L, "a" to 20L, "c" to 1L), m.history.map { it.title.name to it.at })
        assertEquals(mapOf("e1" to 1f, "e2" to .8f), m.marks["src|/a"])
        assertEquals(listOf("a", "c"), m.collections.first { it.id == "c1" }.items.map { it.name })
        assertEquals(2, m.collections.size)
        assertEquals(Triple(1, 1, 2), gained(here, m))
        // Again changes nothing.
        assertEquals(m, m.merged(theirs))
    }

    @Test fun keysAndLists() {
        assertEquals(Keys(tmdb = "mine", rd = "theirs"), Keys(tmdb = "mine").filled(Keys(tmdb = "other", rd = "theirs")))
        assertEquals(Keys(tmdb = "t"), Keys("os", "me", "pw", "sd", "ss", "t", "rd", "ad", "tb").unlocked())
        val k = Kit(repos = listOf(Repo("https://a/", "A"))).merged(Kit(repos = listOf(Repo("https://a", "A"), Repo("https://b", "B")), installed = listOf(Installed(PluginInfo("x", url = "u"), "/p"))))
        assertEquals(listOf("A", "B"), k.repos.map { it.name })
        assertTrue(k.installed.isEmpty())
    }
}
