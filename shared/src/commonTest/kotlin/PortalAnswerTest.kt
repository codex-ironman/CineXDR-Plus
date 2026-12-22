package com.cinexdr

import kotlinx.serialization.json.*
import kotlin.test.*

class PortalAnswerTest {
    private fun o(s: String) = Json.parseToJsonElement(s).jsonObject
    @Test fun onlyThePortalSignsOut() {
        assertTrue(portalRefused(403, o("""{"ok":false,"error":"This ID is blocked"}""")))
        assertTrue(portalRefused(401, o("""{"error":"You were signed out"}""")))
        // A Wi-Fi's own page, a busy server, something else in between.
        assertFalse(portalRefused(200, null)); assertFalse(portalRefused(403, null)); assertFalse(portalRefused(429, o("""{"error":"slow down"}""")))
        assertFalse(portalRefused(403, o("{}"))); assertFalse(portalRefused(404, o("""{"error":"Not found"}""")))
    }
    @Test fun offline() {
        val day = 86_400_000L; val now = 100 * day
        assertTrue(portalAllowsOffline("a", 0, now - day, now)); assertTrue(portalAllowsOffline("a", now + 1, now - day, now))
        assertFalse(portalAllowsOffline("a", now - 1, now - day, now)); assertFalse(portalAllowsOffline("a", 0, now - 4 * day, now)); assertFalse(portalAllowsOffline("", 0, now, now))
    }
    @Test fun sides() {
        assertEquals(Swipe.Brightness, sideSwipe(100f, 900, Swipe.Brightness, Swipe.Volume))
        assertEquals(Swipe.Volume, sideSwipe(700f, 900, Swipe.Brightness, Swipe.Volume))
        assertEquals(Swipe.None, sideSwipe(450f, 900, Swipe.Brightness, Swipe.Volume))
    }
}
