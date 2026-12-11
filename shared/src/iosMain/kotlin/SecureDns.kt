@file:OptIn(ExperimentalForeignApi::class)
package com.cinexdr

import kotlinx.cinterop.*
import platform.Network.*
import platform.posix.RTLD_DEFAULT
import platform.posix.dlsym

/** Addresses over https when that is set: the system is told for the whole app (its connections, the engine's and the player's),
 *  so it asks the chosen server unless the device already has an encrypted one of its own. */
object SecureDns {
    private var url: String? = null
    // The process's own context is a static object Kotlin can't take as one of its own, so it is passed on as it is.
    private val context = dlsym(RTLD_DEFAULT, "_nw_privacy_context_default_context")!!.reinterpret<COpaquePointerVar>().pointed.value
    private val require = dlsym(RTLD_DEFAULT, "nw_privacy_context_require_encrypted_name_resolution")!!.reinterpret<CFunction<(COpaquePointer?, Boolean, COpaquePointer?) -> Unit>>()
    private val flush = dlsym(RTLD_DEFAULT, "nw_privacy_context_flush_cache")!!.reinterpret<CFunction<(COpaquePointer?) -> Unit>>()

    fun use(r: Resolver, custom: String) {
        val to = if (r == Resolver.Custom) custom.trim().takeIf { it.startsWith("https://") && it.length > 8 }.orEmpty() else r.url
        if (to == url) return
        url = to
        if (to.isEmpty()) { require(context, false, null); flush(context); return }
        val config = nw_resolver_config_create_https(nw_endpoint_create_url(to))
        // Its own name is reached by the addresses known for it, so a network that blocks names can't stop the resolver itself.
        for (at in r.at) nw_resolver_config_add_server_address(config, nw_endpoint_create_host(at, "443"))
        require(context, true, config?.objcPtr()?.let { interpretCPointer<CPointed>(it) }?.reinterpret())
        flush(context)
    }
}
