package com.cinexdr

/** Who to ask for addresses over https, and where they are without asking anyone. */
enum class Resolver(val word: String, val url: String, val at: List<String>) {
    Off("The system's", "", emptyList()),
    Cloudflare("Cloudflare", "https://cloudflare-dns.com/dns-query", listOf("1.1.1.1", "1.0.0.1")),
    Google("Google", "https://dns.google/dns-query", listOf("8.8.8.8", "8.8.4.4")),
    AdGuard("AdGuard", "https://dns.adguard-dns.com/dns-query", listOf("94.140.14.14", "94.140.15.15")),
    Quad9("Quad9", "https://dns.quad9.net/dns-query", listOf("9.9.9.9", "149.112.112.112")),
    Custom("Another address", "", emptyList());
    val label get() = tr(word)
}

/** A question about [host], as it goes over the wire (RFC 1035): type 1 for IPv4, 28 for IPv6. */
fun dnsQuestion(host: String, type: Int): ByteArray {
    val out = ArrayList<Byte>()
    for (b in listOf(0, 0, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0)) out += b.toByte()
    for (l in host.trim('.').split('.')) { val raw = l.encodeToByteArray(); require(raw.size in 1..63) { "Not a host" }; out += raw.size.toByte(); out += raw.toList() }
    for (b in listOf(0, 0, type, 0, 1)) out += b.toByte()
    return out.toByteArray()
}

/** The addresses in an answer, and for how many seconds they hold. Null where it isn't an answer. */
class DnsAnswer(val addresses: List<ByteArray>, val seconds: Int)
fun dnsAnswer(b: ByteArray, type: Int): DnsAnswer? = try {
    fun u8(i: Int) = b[i].toInt() and 0xff
    fun u16(i: Int) = u8(i) shl 8 or u8(i + 1)
    // After a name, which may end in a pointer back.
    fun past(start: Int): Int { var i = start; while (true) { val n = u8(i); if (n == 0) return i + 1; if (n and 0xC0 == 0xC0) return i + 2; i += n + 1 } }
    val code = u8(3) and 15
    if (u8(2) and 0x80 == 0 || code != 0 && code != 3) null
    else {
        var i = 12
        repeat(u16(4)) { i = past(i) + 4 }
        val found = ArrayList<ByteArray>(); var least = 3600
        repeat(u16(6)) {
            i = past(i)
            val t = u16(i); val ttl = (u16(i + 4).toLong() shl 16 or u16(i + 6).toLong()).coerceAtMost(86_400).toInt(); val n = u16(i + 8)
            if (t == type && n == (if (type == 1) 4 else 16)) { found += b.copyOfRange(i + 10, i + 10 + n); least = minOf(least, ttl) }
            i += 10 + n
        }
        DnsAnswer(found, least.coerceIn(60, 3600))
    }
} catch (_: IndexOutOfBoundsException) { null }

/** GitHub's files by way of jsDelivr, for networks that block them. Lists there can be half a day old. */
fun mirrored(url: String): String {
    val m = Regex("^https://raw\\.githubusercontent\\.com/([^/]+)/([^/]+)/(?:refs/heads/)?([^/]+)/([^?#]+)").find(url) ?: return url
    val (user, repo, branch, path) = m.destructured
    return "https://cdn.jsdelivr.net/gh/$user/$repo@$branch/$path"
}
