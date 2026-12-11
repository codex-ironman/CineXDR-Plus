package com.cinexdr

import kotlin.test.*

class ZonesTest {
    /** A device's time zone says its country, older names too; one that is no country's says nothing. */
    @Test fun countries() {
        assertEquals("SG", zoneCountry("Asia/Singapore")); assertEquals("SG", zoneCountry("Singapore"))
        assertEquals("MY", zoneCountry("Asia/Kuala_Lumpur")); assertEquals("IN", zoneCountry("Asia/Kolkata")); assertEquals("IN", zoneCountry("Asia/Calcutta"))
        assertEquals("US", zoneCountry("America/New_York")); assertEquals("GB", zoneCountry("Europe/London")); assertEquals("VN", zoneCountry("Asia/Saigon"))
        assertNull(zoneCountry("UTC")); assertNull(zoneCountry("Etc/GMT+8"))
    }

    /** A TV left in English (US) in Singapore is in Singapore. */
    @Test fun zoneBeforeLanguage() {
        val zone = java.util.TimeZone.getDefault(); val locale = java.util.Locale.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Singapore")); java.util.Locale.setDefault(java.util.Locale.US)
            assertEquals("SG", deviceCountry())
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"))
            assertEquals("US", deviceCountry())
        } finally { java.util.TimeZone.setDefault(zone); java.util.Locale.setDefault(locale) }
    }
}
