package com.cinexdr

import kotlin.test.*

class LogPrivacyTest {
    @Test fun hidesCredentials() {
        for (line in listOf("Cookie: SID=private; a=b", "Authorization: Bearer private",
            "SAPISIDHASH private", "https://test.invalid/track?sig=private", "private@example.com",
            """{"access_token":"private"}""", "__Secure-3PSID=private", "X-Goog-Visitor-Id: private",
            "signed https%3A%2F%2Fsite%2Fprivate", "poToken=private")) {
            assertFalse("private" in safeLogLine(line))
        }
    }

    @Test fun keepsUsefulDetails() {
        val line = "12-13 03:26:56.475 14775 14776 W CineXDR-YT: music abc Vision 403ms HTTP=403"
        assertEquals(line, safeLogLine(line))
        assertEquals("EJS request kind=sig failed", safeLogLine("EJS request kind=sig failed"))
    }
}
