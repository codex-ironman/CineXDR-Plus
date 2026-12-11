package com.cinexdr.manga

import java.net.InetAddress
import java.util.function.Function
import java.util.function.Supplier

/**
 * What the app does for the host. The host runs in a class loader of its own, with its own OkHttp, so these pass
 * only Java's own types (see MangaRuntime).
 */
object Hooks {
    /** A site's clearance from the app's browser: its cookies and the agent they are bound to; null where it failed. */
    @Volatile var solve: (url: String) -> Pair<Map<String, String>, String>? = { null }
    @Volatile var dns: (host: String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() }
    @Volatile var agent: () -> String? = { null }
    @Volatile var log: (String) -> Unit = {}

    @Suppress("UNCHECKED_CAST")
    fun take(from: Map<String, Any>) {
        (from["solve"] as? Function<String, Map<String, String>?>)?.let { f ->
            solve = { url -> f.apply(url)?.let { m -> m.filterKeys { it != "\u0000agent" } to (m["\u0000agent"] ?: "") } }
        }
        (from["dns"] as? Function<String, List<InetAddress>>)?.let { f -> dns = { f.apply(it) } }
        (from["agent"] as? Supplier<String?>)?.let { f -> agent = { f.get() } }
        (from["version"] as? String)?.let { eu.kanade.tachiyomi.AppInfo.name = it }
        (from["log"] as? java.util.function.Consumer<String>)?.let { f -> log = { f.accept(it) } }
    }
}
