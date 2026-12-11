package com.cinexdr

import kotlin.test.*

class MusicQueueTest {
    private fun songs(n: Int) = (1..n).map { Song("$it", "Song $it", "test") }
    private fun MusicQueue.ids() = songs.map { it.id }

    @Test fun order() {
        val q = MusicQueue(kotlin.random.Random(1))
        q.set(songs(4), 1, false)
        assertEquals("2", q.now?.id); assertEquals(2, q.nextIndex(false))
        q.playNext(listOf(Song("x", "X", "test")))
        assertEquals(listOf("1", "2", "x", "3", "4"), q.ids()); assertEquals("2", q.now?.id)
        q.add(listOf(Song("y", "Y", "test"))); assertEquals("y", q.songs.last().id)
        q.move(0, 4); assertEquals(listOf("2", "x", "3", "4", "1", "y"), q.ids()); assertEquals("2", q.now?.id)
        q.move(3, 0); assertEquals(listOf("4", "2", "x", "3", "1", "y"), q.ids()); assertEquals("2", q.now?.id)
        assertTrue(q.remove(1)); assertEquals("x", q.now?.id)
        assertFalse(q.remove(0)); assertEquals("x", q.now?.id)
    }

    @Test fun repeats() {
        val q = MusicQueue(); q.set(songs(3), 2, false)
        assertNull(q.nextIndex(false)); assertEquals(1, q.previousIndex())
        q.repeat = Repeat.All; assertEquals(0, q.nextIndex(false))
        q.repeat = Repeat.One; assertEquals(2, q.nextIndex(false)); assertEquals(0, q.nextIndex(true))
        q.go(0); q.repeat = Repeat.Off; assertEquals(0, q.previousIndex())
        q.repeat = Repeat.All; assertEquals(2, q.previousIndex())
    }

    @Test fun shuffles() {
        val q = MusicQueue(kotlin.random.Random(7)); q.set(songs(10), 3, false)
        q.shuffle(true)
        assertEquals("4", q.now?.id); assertEquals(0, q.at); assertEquals(songs(10).map { it.id }.toSet(), q.ids().toSet()); assertTrue(q.shuffled)
        q.go(5); val on = q.now
        q.shuffle(false)
        assertEquals((1..10).map { "$it" }, q.ids()); assertEquals(on, q.now)
        // Started shuffled: any one first, all there.
        q.set(songs(5), 0, true); assertEquals(0, q.at); assertEquals(5, q.songs.size)
    }
}
