package com.cinexdr

import java.awt.Rectangle
import kotlin.test.*

class SmallWindowTest {
    private val was = Rectangle(1000, 600, 480, 270)
    private val r = 16.0 / 9

    @Test fun rightEdgeGrowsRightKeepingShape() = assertEquals(Rectangle(1000, 600 + (270 - 360) / 2, 640, 360), smallResized(was, 160, 0, 1, 0, r))
    @Test fun leftEdgeKeepsTheRightSide() { val n = smallResized(was, -160, 0, -1, 0, r); assertEquals(was.x + was.width, n.x + n.width); assertEquals(640, n.width); assertEquals(360, n.height) }
    @Test fun bottomEdgeLeadsWithHeight() { val n = smallResized(was, 0, 90, 0, 1, r); assertEquals(was.y, n.y); assertEquals(360, n.height); assertEquals(640, n.width) }
    @Test fun topLeftKeepsTheBottomRight() { val n = smallResized(was, -160, -90, -1, -1, r); assertEquals(was.x + was.width, n.x + n.width); assertEquals(was.y + was.height, n.y + n.height); assertEquals(640, n.width) }
    @Test fun cornerFollowsTheFurtherWay() { val n = smallResized(was, 10, 180, 1, 1, r); assertEquals(450, n.height); assertEquals(800, n.width) }
    @Test fun neverTooSmall() = assertEquals(240, smallResized(was, -1000, 0, 1, 0, r).width)
    @Test fun alwaysInShape() { for (dx in listOf(-200, -37, 0, 51, 300)) for ((x, y) in listOf(1 to 0, -1 to 1, 0 to -1, 1 to 1)) { val n = smallResized(was, dx, dx / 2, x, y, r); assertTrue(kotlin.math.abs(n.width / n.height.toDouble() - r) < .02, "$dx $x $y $n") } }
}
