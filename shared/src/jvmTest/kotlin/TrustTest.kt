package com.cinexdr

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import kotlin.test.*

class TrustTest {
    private val pem = File("../androidApp/src/main/assets/cacert.pem").readText()

    /** Mozilla's list alone, as an Android 6 that knows none of today's authorities would have it: GitHub's downloads and its API are reached. */
    @Test fun listAloneReachesGitHub() {
        val (f, t) = trustWith(emptyList(), pem)
        assertTrue(t.acceptedIssuers.size > 100, "${t.acceptedIssuers.size}")
        val c = OkHttpClient.Builder().sslSocketFactory(f, t).build()
        for (u in listOf("https://release-assets.githubusercontent.com/", "https://api.github.com/", "https://streamlah-assistant.airroom.workers.dev/")) {
            runCatching { c.newCall(Request.Builder().url(u).head().build()).execute().close() }.onFailure { fail("$u: $it") }
        }
    }
    /** And with nothing trusted, the same is refused: the check above is not passed by chance. */
    @Test fun nothingTrustedIsRefused() {
        val (f, t) = trustWith(emptyList(), "")
        val c = OkHttpClient.Builder().sslSocketFactory(f, t).build()
        assertFailsWith<javax.net.ssl.SSLException> { c.newCall(Request.Builder().url("https://release-assets.githubusercontent.com/").head().build()).execute().close() }
    }
}
