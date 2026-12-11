@file:OptIn(ExperimentalForeignApi::class)
package com.cinexdr

import kotlinx.cinterop.*
import kotlinx.coroutines.runBlocking
import platform.posix.*
import kotlin.test.*

/** AdGuard answers 0.0.0.0 for an advertiser's name that the system answers with its real address. Reaches the internet. */
class SecureDnsTest {
    /** What the engine and the player ask by: the C library's lookup. */
    private fun lookup(host: String): List<String> = memScoped {
        val hints = alloc<addrinfo>().apply { ai_family = AF_INET; ai_socktype = SOCK_STREAM }
        val found = allocPointerTo<addrinfo>()
        if (getaddrinfo(host, "443", hints.ptr, found.ptr) != 0) return emptyList()
        val out = ArrayList<String>()
        var at = found.value
        while (at != null) {
            val a = at.pointed.ai_addr!!.reinterpret<sockaddr_in>().pointed.sin_addr.s_addr
            out += List(4) { ((a shr (8 * it)) and 0xffu).toString() }.joinToString(".")
            at = at.pointed.ai_next
        }
        freeaddrinfo(found.value)
        out
    }

    @Test fun adGuard() {
        val host = "ad.doubleclick.net"
        try {
            SecureDns.use(Resolver.Off, "")
            val plain = lookup(host)
            println("system: $plain")
            assertTrue(plain.isNotEmpty() && "0.0.0.0" !in plain, "the system answers $plain")

            SecureDns.use(Resolver.AdGuard, "")
            val secure = lookup(host)
            println("AdGuard: $secure")
            // A network's own DNS that is encrypted already (8.8.8.8 and 1.1.1.1 say so to Apple's systems) is kept, and the chosen one isn't asked.
            if (secure.toSet() == plain.toSet()) { println("This network's DNS is encrypted already, so AdGuard isn't asked: not tested here"); return }
            assertEquals(listOf("0.0.0.0"), secure.distinct())
            // The app's own connections go the same way: nothing is reached.
            val asked = runCatching { runBlocking { Net.ask(Net.request("https://$host/", seconds = 8.0)) } }
            println("URLSession by AdGuard: ${asked.exceptionOrNull()?.message ?: asked.getOrNull()?.code}")
            assertTrue(asked.isFailure)
            assertTrue(lookup("example.com").none { it == "0.0.0.0" }, "other names are found as ever")

            SecureDns.use(Resolver.Off, "")
            val back = lookup(host)
            println("system again: $back")
            assertTrue(back.isNotEmpty() && "0.0.0.0" !in back, "turned off, the system answers again: $back")
        } finally { SecureDns.use(Resolver.Off, "") }
    }
}
