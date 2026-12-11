package com.cinexdr

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.compose.runtime.mutableStateListOf

/** Chromecasts and Google TVs on this Wi-Fi, found as they announce themselves (mDNS, "_googlecast._tcp") through Android's own finder. */
internal class AndroidCaster(context: Context, private val relay: CastRelay) : Caster {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val found = mutableStateListOf<CastTarget>()
    private val where = HashMap<String, Pair<String, Int>>()
    override val targets: List<CastTarget> get() = found
    private var listener: NsdManager.DiscoveryListener? = null
    /** One is asked about at a time: Android refuses a second while one is being answered. */
    private val queue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    override fun look(on: Boolean) {
        if (on == (listener != null)) return
        if (!on) { listener?.let { runCatching { nsd.stopServiceDiscovery(it) } }; listener = null; return }
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) { listener = null }
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
            override fun onServiceFound(info: NsdServiceInfo) { synchronized(queue) { queue.addLast(info) }; resolveNext() }
            override fun onServiceLost(info: NsdServiceInfo) { val id = info.serviceName; android.os.Handler(android.os.Looper.getMainLooper()).post { found.removeAll { it.id == id } } }
        }
        listener = l
        runCatching { nsd.discoverServices("_googlecast._tcp", NsdManager.PROTOCOL_DNS_SD, l) }.onFailure { listener = null }
    }

    @Suppress("DEPRECATION")
    private fun resolveNext() {
        val info = synchronized(queue) { if (resolving) return; queue.removeFirstOrNull()?.also { resolving = true } } ?: return
        runCatching {
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(i: NsdServiceInfo, code: Int) { done() }
                override fun onServiceResolved(i: NsdServiceInfo) {
                    val host = i.host?.hostAddress
                    if (host != null) {
                        val name = i.attributes["fn"]?.let { String(it) }?.takeIf { it.isNotBlank() } ?: i.serviceName.substringBeforeLast('-').replace('-', ' ')
                        val id = i.serviceName
                        synchronized(where) { where[id] = host to i.port }
                        android.os.Handler(android.os.Looper.getMainLooper()).post { found.removeAll { it.id == id }; found.add(CastTarget(id, name, CastKind.Chromecast)) }
                    }
                    done()
                }
            })
        }.onFailure { done() }
    }
    private fun done() { synchronized(queue) { resolving = false }; resolveNext() }

    override fun player(target: CastTarget): CastPlayer {
        val (host, port) = synchronized(where) { where[target.id] } ?: ("" to 8009)
        return ChromecastPlayer(target, host, port, relay)
    }
}
