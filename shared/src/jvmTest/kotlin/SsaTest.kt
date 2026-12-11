package com.cinexdr

import kotlin.test.Test
import kotlin.test.assertEquals

/** A sign's drawing in an ASS file isn't read out as words (a person's report: "m 0 0 l 268 0 268 68 0 68" under a sign). */
class SsaTest {
    @Test fun drawingsTakenOut() {
        val file = """
            [Script Info]
            PlayResX: 1920

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:01.00,0:00:03.00,Sign,,0,0,0,,{\an7\pos(820,900)\p1\c&H000000&}m 0 0 l 268 0 268 68 0 68{\p0}
            Dialogue: 1,0:00:01.00,0:00:03.00,Sign,,0,0,0,,{\pos(960,950)}Melva Labyrinth Third Floor
            Dialogue: 0,0:00:04.00,0:00:06.00,Default,,0,0,0,,but that's not {\i1}good{\i0} enough for me.
            Dialogue: 0,0:00:07.00,0:00:08.00,Sign,,0,0,0,,{\p2}m 0 0 b 1 1 2 2 3 3{\p0}Left after it{\p1}m 0 0 l 5 5
            Comment: 0,0:00:07.00,0:00:08.00,Sign,,0,0,0,,{\p1}m 0 0 l 1 1
        """.trimIndent()
        val out = withoutDrawings(file).lines()
        assertEquals("Dialogue: 0,0:00:01.00,0:00:03.00,Sign,,0,0,0,,{\\an7\\pos(820,900)\\p1\\c&H000000&}{\\p0}", out[5])
        assertEquals(file.lines()[6], out[6])
        assertEquals(file.lines()[7], out[7])
        assertEquals("Dialogue: 0,0:00:07.00,0:00:08.00,Sign,,0,0,0,,{\\p2}{\\p0}Left after it{\\p1}", out[8])
        assertEquals(file.lines()[9], out[9])
        assertEquals(file.lines().take(5), out.take(5))
    }

    @Test fun noDrawingsLeftAsTheyAre() {
        val file = "Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,{\\pos(10,10)\\pbo5}Hello\\Nthere"
        assertEquals(file, withoutDrawings(file))
    }
}
