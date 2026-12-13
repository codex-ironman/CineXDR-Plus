package com.cinexdr

import kotlin.test.*

class DiscoverGrantTest {
    @Test fun grantScope() {
        val saved = discoverGrant("session", "user", "one", "pass")
        assertEquals(saved, discoverGrant("session", "user", "one", "pass"))
        assertNotEquals(saved, discoverGrant("new", "user", "one", "pass"))
        assertNotEquals(saved, discoverGrant("session", "other", "one", "pass"))
        assertNotEquals(saved, discoverGrant("session", "user", "two", "pass"))
        assertNotEquals(saved, discoverGrant("session", "user", "one", "changed"))
        assertNotEquals(saved, discoverGrant("session", "usero", "ne", "pass"))
    }
}
