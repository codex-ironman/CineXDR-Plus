package com.cinexdr

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/**
 * Jellyfin and Emby servers on this network, as they answer a broadcast (each to its own question, on port 7359);
 * and Plex's, as they answer its own ("GDM", on 32414). About two seconds.
 */
internal fun discoverServers(): List<FoundServer> {
    val out = java.util.Collections.synchronizedList(ArrayList<FoundServer>())
    fun ask(kind: ServerKind, words: String, to: InetAddress, port: Int, read: (String, InetAddress) -> FoundServer?) = Thread {
        runCatching { DatagramSocket().use { s ->
            s.broadcast = true; s.soTimeout = 500
            val b = words.toByteArray(); s.send(DatagramPacket(b, b.size, to, port))
            val end = System.currentTimeMillis() + 2000; val buf = ByteArray(8192)
            while (System.currentTimeMillis() < end) {
                val p = DatagramPacket(buf, buf.size)
                try { s.receive(p) } catch (_: java.net.SocketTimeoutException) { continue }
                read(String(p.data, 0, p.length), p.address)?.let { f -> if (out.none { it.address == f.address }) out += f }
            }
        } }
    }.apply { isDaemon = true; start() }
    val everyone = InetAddress.getByName("255.255.255.255")
    fun media(kind: ServerKind) = { text: String, _: InetAddress -> runCatching { Json.parseToJsonElement(text).jsonObject.let { o -> FoundServer(kind, o.jStr("Name") ?: kind.word, (o.jStr("Address") ?: return@let null).trimEnd('/')) } }.getOrNull() }
    val asked = listOf(
        ask(ServerKind.Jellyfin, "who is JellyfinServer?", everyone, 7359, media(ServerKind.Jellyfin)),
        ask(ServerKind.Emby, "who is EmbyServer?", everyone, 7359, media(ServerKind.Emby)),
        ask(ServerKind.Plex, "M-SEARCH * HTTP/1.1\r\n\r\n", InetAddress.getByName("239.0.0.250"), 32414) { text, from ->
            val lines = text.lines().associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':', "").trim() }
            FoundServer(ServerKind.Plex, lines["name"] ?: "Plex", "http://${from.hostAddress}:${lines["port"] ?: "32400"}")
        },
    )
    asked.forEach { it.join(2600) }
    return out.toList()
}
