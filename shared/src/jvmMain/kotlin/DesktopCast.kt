package com.cinexdr

import androidx.compose.runtime.mutableStateListOf
import java.net.Inet4Address
import java.net.InetAddress
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceListener

/** Chromecasts and Google TVs on this Wi-Fi, found on a computer as they announce themselves (mDNS, "_googlecast._tcp"), with JmDNS (Apache-2.0). */
internal class DesktopCaster(private val relay: CastRelay) : Caster {
    private val found = mutableStateListOf<CastTarget>()
    private val where = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Int>>()
    override val targets: List<CastTarget> get() = found
    @Volatile private var dns: JmDNS? = null
    private var wanted = false
    private val type = "_googlecast._tcp.local."

    private val heard = object : ServiceListener {
        override fun serviceAdded(e: ServiceEvent) { dns?.requestServiceInfo(e.type, e.name, 3000) }
        override fun serviceRemoved(e: ServiceEvent) { val id = e.name; where.remove(id); javax.swing.SwingUtilities.invokeLater { found.removeAll { it.id == id } } }
        override fun serviceResolved(e: ServiceEvent) {
            val info = e.info ?: return
            val host = info.inet4Addresses.firstOrNull()?.hostAddress ?: info.inetAddresses.firstOrNull { it is Inet4Address }?.hostAddress ?: return
            val id = e.name
            val name = info.getPropertyString("fn")?.takeIf { it.isNotBlank() } ?: id.substringBeforeLast('-').replace('-', ' ')
            where[id] = host to info.port
            javax.swing.SwingUtilities.invokeLater { found.removeAll { it.id == id }; found.add(CastTarget(id, name, CastKind.Chromecast)) }
        }
    }

    @Synchronized override fun look(on: Boolean) {
        if (on == wanted) return
        wanted = on
        // Started and stopped away from the window's thread: either takes a moment.
        Thread({
            synchronized(this) {
                if (wanted && dns == null) runCatching {
                    val here = relay.here()?.let { InetAddress.getByName(it) }
                    dns = (if (here != null) JmDNS.create(here) else JmDNS.create()).also { it.addServiceListener(type, heard) }
                }
                else if (!wanted && dns != null) { val d = dns; dns = null; runCatching { d?.close() } }
            }
        }, "cast-look").apply { isDaemon = true; start() }
    }

    override fun player(target: CastTarget): CastPlayer {
        val (host, port) = where[target.id] ?: ("" to 8009)
        return ChromecastPlayer(target, host, port, relay)
    }
}
