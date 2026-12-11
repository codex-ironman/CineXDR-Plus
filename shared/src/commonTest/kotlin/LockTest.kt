package com.cinexdr

import kotlin.test.*

class LockTest {
    private fun hex(b: ByteArray) = b.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    /** RFC 7914's PBKDF2-HMAC-SHA256 example, and a lock opened only by its password, the same on every system. */
    @Test fun lock() {
        assertEquals("55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc", hex(passwordKey("passwd", "salt".encodeToByteArray(), 1)))
        assertEquals("4ddcd8f60b98be21830cee5ef22701f9641a4418d04c0414aeff08876b34ab56", hex(passwordKey("Password", "NaCl".encodeToByteArray(), 80000)))
        // As backups locked before (Java's PBKDF2WithHmacSHA256, UTF-8) are opened
        assertEquals("cd8016bd458e60b702ea85a564c208a51d34d8fcd605479264713c73fc276211", hex(passwordKey("pässword 中", "salt".encodeToByteArray(), 1000)))
        val text = lockBackup("""{"app":"CineXDR+","saved":{}}""", "pässword 中", rounds = 1000)
        assertTrue(lockedBackup(text)); assertNull(parseBackup(text))
        assertEquals("""{"app":"CineXDR+","saved":{}}""", unlockBackup(text, "pässword 中")); assertNull(unlockBackup(text, "password"))
    }
}
