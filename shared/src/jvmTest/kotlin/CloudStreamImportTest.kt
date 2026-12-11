package com.cinexdr

import kotlin.test.*

/** A CloudStream backup made on an Android TV (CloudStream 4.9.1), trimmed to what is read. */
class CloudStreamImportTest {
    private val backup = javaClass.getResource("/cs3_backup_sample.json")!!.readText()

    @Test fun reads() {
        val b = parseCloudStreamBackup(backup)!!
        val lists = b.bookmarks.associate { it.item.name to it.list }
        assertEquals(CloudStreamBackup.WATCHING, lists["Frieren: Beyond Journey's End"])
        assertEquals(CloudStreamBackup.PLAN_TO_WATCH, lists["Queen of Tears"])
        val frieren = b.resume.first { it.item.source == "Rivestream" }
        assertEquals(1, frieren.season); assertEquals(5, frieren.episode); assertEquals(207879L, frieren.positionMs); assertEquals(1469960L, frieren.durationMs)
        val queen = b.resume.first { it.item.source == "Kisskh Asia" }
        assertNull(queen.season); assertEquals(4, queen.episode); assertEquals("https://kisskh.co/Drama/Queen-of-Tears?id=8714", queen.item.url)
        // Episode ids give season and episode: Frieren S1E5, Queen of Tears E4.
        assertTrue(b.seen.any { it.title == frieren.item.id && it.season == 1 && it.episode == 5 })
        assertTrue(b.seen.any { it.title == queen.item.id && it.season == null && it.episode == 4 })
        assertEquals(listOf("https://raw.githubusercontent.com/codex-ironman/cloudstream-asian/main/repo.json"), b.repos)
    }

    @Test fun refusesOthers() {
        assertNull(parseCloudStreamBackup("not json"))
        assertNull(parseCloudStreamBackup("""{"datastore":{"_String":{}}}"""))
        assertNull(parseCloudStreamBackup("""{"something":"else"}"""))
    }
}
