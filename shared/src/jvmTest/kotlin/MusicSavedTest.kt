package com.cinexdr

import kotlin.test.*

/** A profile's music as it goes between devices and into a backup. */
class MusicSavedTest {
    private fun song(n: Int) = Song("$n", "Song $n", "audius")

    @Test fun entries() {
        val a = MusicSaved(recent = listOf(song(1), song(2)))
        val b = MusicSaved().taking(musicChanges("p", MusicSaved(), a))
        assertEquals(listOf("1", "2"), b.recent.map { it.id })
        // Played on another device: first here, the rest after it.
        val c = b.taking(musicChanges("p", a, a.copy(recent = listOf(song(3), song(1), song(2)))))
        assertEquals(listOf("3", "1", "2"), c.recent.map { it.id })
        // Nothing changed, nothing sent.
        assertTrue(musicChanges("p", a, a).isEmpty())
    }

    @Test fun backup() {
        val here = Saved(music = MusicSaved(liked = listOf(song(1)), lists = listOf(OwnPlaylist("x", "Mine", listOf(song(2))))))
        val text = kotlinx.serialization.json.Json.encodeToString(Backup.serializer(), Backup(saved = Saved(music = MusicSaved(liked = listOf(song(5)), lists = listOf(OwnPlaylist("x", "Mine", listOf(song(3))), OwnPlaylist("y", "Theirs")), following = listOf(MusicItem(MusicKind.Artist, "a", "A", "audius"))))))
        val b = parseBackup(text)!!
        val merged = here.shelf().merged(b.saved.shelf()).music
        assertEquals(listOf("1", "5"), merged.liked.map { it.id })
        assertEquals(listOf("2", "3"), merged.lists.single { it.id == "x" }.songs.map { it.id }); assertTrue(merged.lists.any { it.id == "y" })
        assertEquals(1, merged.following.size)
    }
}
