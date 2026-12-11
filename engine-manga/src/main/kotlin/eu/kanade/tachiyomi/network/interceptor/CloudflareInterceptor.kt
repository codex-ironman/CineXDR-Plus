package eu.kanade.tachiyomi.network.interceptor

import com.cinexdr.manga.Hooks
import okhttp3.Interceptor
import okhttp3.Response
import java.util.concurrent.ConcurrentHashMap

/**
 * Mihon's name for it, which extensions look for in the client (they put their own before it). A bot check is solved
 * in the app's browser (the CloudStream engine's), and its cookies and agent go with that site's requests after.
 */
class CloudflareInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val asked = chain.request()
        val host = asked.url.host
        val response = chain.proceed(cleared[host]?.let { with(asked, it) } ?: asked)
        if (!isCheck(response)) return response
        response.close()
        val clearance = Hooks.solve(asked.url.toString()) ?: throw java.io.IOException("The site's bot check wasn't passed: open it in the app's browser")
        cleared[host] = clearance
        return chain.proceed(with(asked, clearance))
    }

    private fun with(r: okhttp3.Request, c: Pair<Map<String, String>, String>): okhttp3.Request {
        val own = r.header("Cookie")?.split(";")?.map { it.trim() }?.filter { it.isNotEmpty() && it.substringBefore('=') !in c.first }.orEmpty()
        return r.newBuilder()
            .header("Cookie", (own + c.first.map { (k, v) -> "$k=$v" }).joinToString("; "))
            .apply { if (c.second.isNotBlank()) header("User-Agent", c.second) }
            .build()
    }

    private fun isCheck(r: Response): Boolean {
        if (r.header("cf-mitigated").equals("challenge", ignoreCase = true)) return true
        val server = r.header("Server")?.lowercase() ?: return false
        if (r.code !in setOf(403, 429, 503) || !(server.contains("cloudflare") || server.contains("ddos-guard"))) return false
        val body = runCatching { r.peekBody(64 * 1024).string() }.getOrDefault("")
        if ("Sorry, you have been blocked" in body || "cf-error-details" in body) return false
        return "challenge-platform" in body || "cf_chl_" in body || "Just a moment" in body || "ddos-guard" in body.lowercase()
    }

    companion object {
        private val cleared = ConcurrentHashMap<String, Pair<Map<String, String>, String>>()
    }
}
