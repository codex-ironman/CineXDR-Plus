package com.cinexdr

import kotlin.test.*

class HomeRecommendationsTest {
    @Test fun finishedVideosMoveDown() {
        fun video(id: String) = YouTubeVideo(id, id, null, null, null, null, null, false)
        val page = listOf(video("watched"), video("partial"), video("fresh"))
        val marks = mapOf("$YOUTUBE|yt:watched" to mapOf("x" to 1f), "$YOUTUBE|yt:partial" to mapOf("x" to .2f))
        assertEquals(listOf("partial", "fresh", "watched"), page.unwatchedFirst(marks).map { it.id })
        assertEquals(page, page.unwatchedFirst(emptyMap()))
    }

    @Test fun musicPrefersFreshTracksAndSkipsDuplicates() {
        fun song(id: String, artist: String) = Song(id, id, "ytmusic", artistId = artist)
        val old = song("old", "artist")
        val favorite = song("fav", "liked")
        val extra = song("new", "liked")
        val pick = song("pick", "artist")
        val other = song("other", "random")
        val first = MusicShelf("Library", listOf(favorite))
        val row = MusicShelf("For you", listOf(old, other, pick, extra, extra, favorite))
        val result = musicRecommendations(listOf(first), listOf(row, row), listOf(old), listOf(favorite))
        assertEquals(listOf(pick, extra, other, old), result.single().tracks)
        assertTrue(musicRecommendations(result + first, listOf(row), emptyList(), emptyList()).isEmpty())
    }

    @Test fun impressionsAreBoundedAndPrivate() {
        val recent = RecentImpressions().forAccount("p", 1)
        repeat(161) { recent.record(it.toString()) }
        assertEquals(160, recent.snapshot().size)
        assertTrue("0" !in recent.snapshot())
        assertTrue(recent.forAccount("p", 2).snapshot().isEmpty())
        recent.record("secret")
        assertTrue(recent.forAccount("another", 2).snapshot().isEmpty())
    }

    @Test fun refreshFavorsUnseenVideosWithoutEmptyingThePage() {
        val page = (0..8).map { YouTubeVideo(it.toString(), "test", null, null, null, null, null, false) }
        val seen = setOf("0", "1")
        assertEquals(page.drop(2), page.unwatchedFirst(emptyMap(), seen))
        assertEquals(page.take(2), page.take(2).unwatchedFirst(emptyMap(), seen))
    }

    @Test fun repeatedRecordingsAndRecentPicksGiveWayToNewSongs() {
        val row = (0..8).map { Song("$it", "Title $it", "ytmusic", artist = "Artist") }
        val duplicate = row[4].copy(id = "another", artist = " artist ", title = "TITLE 4")
        val page = listOf(MusicShelf("Mix", row + duplicate))
        val picks = musicRecommendations(emptyList(), page, listOf(row[3]), emptyList(), row.take(3).map { it.key }.toSet())
        assertEquals(row.drop(4), picks.single().tracks)
    }
}
