package com.cinexdr

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The manga reader's own reckoning: a scan's margins, its settings as they sync. */
class ReaderTest {
    /** A page [w] by [h], [ground] around a drawing from [l],[t] to [r],[b] (exclusive). */
    private fun page(w: Int, h: Int, ground: Int, ink: Int, l: Int, t: Int, r: Int, b: Int): (Int, Int) -> Int = { x, y -> if (x in l until r && y in t until b) ink else ground }

    @Test fun whiteMargins() {
        val c = bordersOf(400, 600, page(400, 600, 0xFFFFFFFF.toInt(), 0xFF202020.toInt(), 40, 60, 360, 540))
        // What is left is the drawing, with a sliver (1/200) of margin kept.
        assertEquals(38 / 400f, c.left, .003f); assertEquals(57 / 600f, c.top, .003f)
        assertEquals((400 - 362) / 400f, c.right, .003f); assertEquals((600 - 543) / 600f, c.bottom, .003f)
        assertEquals(400f / 600f * (1 - c.left - c.right) / (1 - c.top - c.bottom), c.shape(400f / 600f))
    }
    @Test fun blackMarginsAndStrayDots() {
        val drawing = page(300, 400, 0xFF000000.toInt(), 0xFFE0E0E0.toInt(), 30, 20, 270, 380)
        // A speck in the margin, as scans have: still margin.
        val c = bordersOf(300, 400) { x, y -> if (x == 150 && y == 5) 0xFFFFFFFF.toInt() else drawing(x, y) }
        assertTrue(c.top > .03f && c.left > .08f, "$c")
    }
    @Test fun nothingToCut() {
        // A drawing to its edges, a coloured ground, a page that is all margin, a light drawing that would leave too little.
        assertEquals(Crop.None, bordersOf(200, 300, page(200, 300, 0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0, 0, 200, 300)))
        assertEquals(Crop.None, bordersOf(200, 300, page(200, 300, 0xFF3366CC.toInt(), 0xFF000000.toInt(), 20, 20, 180, 280)))
        assertEquals(Crop.None, bordersOf(200, 300) { _, _ -> 0xFFFFFFFF.toInt() })
        assertEquals(Crop.None, bordersOf(200, 300, page(200, 300, 0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 90, 100, 110, 200)))
    }
    @Test fun wordsOnTheGround() {
        assertEquals(androidx.compose.ui.graphics.Color.White, inkOn(groundOf(PageGround.Black, androidx.compose.ui.graphics.Color.Red)))
        assertEquals(androidx.compose.ui.graphics.Color(0xFF17181C), inkOn(groundOf(PageGround.White, androidx.compose.ui.graphics.Color.Black)))
        assertEquals(androidx.compose.ui.graphics.Color.Red, groundOf(PageGround.Theme, androidx.compose.ui.graphics.Color.Red))
    }
    /** Pulled past the end by a finger: once far enough and let go, the next chapter; a fling's momentum is no pull. */
    @Test fun pull() = kotlinx.coroutines.runBlocking {
        val went = mutableListOf<Int>()
        val p = ChapterPull(true, false, 100f, { true }) { went += it }
        val finger = androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput
        val fling = androidx.compose.ui.input.nestedscroll.NestedScrollSource.SideEffect
        p.held = true
        p.onPostScroll(androidx.compose.ui.geometry.Offset.Zero, androidx.compose.ui.geometry.Offset(0f, -60f), finger)
        p.onPreFling(androidx.compose.ui.unit.Velocity.Zero); assertEquals(emptyList(), went)
        p.onPostScroll(androidx.compose.ui.geometry.Offset.Zero, androidx.compose.ui.geometry.Offset(0f, -500f), fling); assertEquals(0f, p.far)
        repeat(3) { p.onPostScroll(androidx.compose.ui.geometry.Offset.Zero, androidx.compose.ui.geometry.Offset(0f, -50f), finger) }
        // Back a little before letting go: still far enough.
        p.onPreScroll(androidx.compose.ui.geometry.Offset(0f, 20f), finger); assertEquals(130f, p.far)
        p.onPreFling(androidx.compose.ui.unit.Velocity.Zero); assertEquals(listOf(1), went)
        // Before the first page, on a pager read from the right: a finger going left.
        val q = ChapterPull(false, true, 100f, { it < 0 }) { went += it }
        q.held = true; q.onPostScroll(androidx.compose.ui.geometry.Offset.Zero, androidx.compose.ui.geometry.Offset(-150f, 0f), finger); q.onPreFling(androidx.compose.ui.unit.Velocity.Zero)
        assertEquals(listOf(1, -1), went)
        // A wheel isn't let go: twice as far.
        q.held = false; q.onPostScroll(androidx.compose.ui.geometry.Offset.Zero, androidx.compose.ui.geometry.Offset(-150f, 0f), finger); assertEquals(listOf(1, -1), went)
        q.onPostScroll(androidx.compose.ui.geometry.Offset.Zero, androidx.compose.ui.geometry.Offset(-60f, 0f), finger); assertEquals(listOf(1, -1, -1), went)
    }
    /** The reader's settings are the person's: they go with the rest, and a phone's old settings read as the defaults. */
    @Test fun personal() {
        val mine = Prefs(reader = ReaderLook(fit = PageFit.Height, ground = PageGround.White, filter = PageFilter.Sepia, tint = PageTint.Warm, tintStrength = 50, crop = true, volumeKeys = true, light = 40, pageNumber = false))
        assertEquals(mine.reader, withPersonal(Prefs(), personal(mine)).reader)
        assertEquals(ReaderLook(), withPersonal(Prefs(), "{\"bookSize\":20}").reader)
    }
}
