package com.cinexdr

import kotlin.test.*

class YouTubeMiniTest {
    private fun watch(id: String) = Screen.YouTubeWatch(YouTubeVideo(id, id, null, null, null, null, null, false))

    @Test fun minimizingPreservesPageAndRestoresSameWatch() {
        val nav = Nav()
        val video = watch("one")
        nav.push(Screen.Me)
        nav.push(video)
        nav.minimizeWatch()
        assertSame(Screen.Me, nav.stack.single())
        assertSame(video, nav.mini)
        nav.push(video)
        assertNull(nav.mini)
        assertSame(video, nav.stack.last())
        nav.minimizeWatch()
        nav.push(watch("two"))
        assertNull(nav.mini)
        assertEquals(2, nav.stack.size)
    }
}
