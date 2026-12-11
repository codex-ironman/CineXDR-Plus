package com.cinexdr
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*
/** Asks the real services; only with LIVE=1. */
class LiveTest {
    @Test fun remarried() = runBlocking {
        if (System.getenv("LIVE") == null) return@runBlocking
        val scope = CoroutineScope(Dispatchers.Default); val pf = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope); val store = Store(pf, scope)
        for (year in listOf(2026, null)) {
            val t = Title("The Remarried Empress", "u", "Kisskh/Kisskh", type = "AsianDrama", year = year)
            println("LIVE matches " + runCatching { store.matches(t.name, false) })
            val ids = store.idsOf(t, null, false); println("LIVE ids $year $ids")
            println("LIVE skips " + store.skips(ids, Episode("Episode 2", null, 2, "d", null, null, null), 3540_000))
        }
    }
    @Test fun chinese() = runBlocking {
        if (System.getenv("LIVE") == null) return@runBlocking
        val scope = CoroutineScope(Dispatchers.Default); val pf = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope); val store = Store(pf, scope)
        for ((n, y, f) in listOf(Triple("色戒", 2007, true), Triple("哪吒之魔童降世", 2019, true), Triple("庆余年", 2019, false), Triple("尚公主", 2026, false), Triple("难哄", 2025, false), Triple("繁花", 2023, false), Triple("高危假日", 2026, true), Triple("庆余年", 2021, false)))
            println("LIVE $n $y " + store.idsOf(Title(n, "u$n$y", "K/K", year = y), null, f) + " " + store.found(Title(n, "u$n$y", "K/K", year = y))?.name)
    }
    @Test fun lists() = runBlocking {
        if (System.getenv("LIVE") == null) return@runBlocking
        val scope = CoroutineScope(Dispatchers.Default); val dir = java.nio.file.Files.createTempDirectory("sl").toFile(); val store = Store(DesktopPlatform(dir, dir, scope), scope); store.start().join()
        for (c in listOf("csasian", "Csasian", "megarepo", "cloudstreamrepo://cutt.ly/cspr", "nosuchcodeatall123")) { store.addRepo(c).join(); println("LIVE $c -> ${store.notice}") }
        store.addAddon("stremio://v3-cinemeta.strem.io/manifest.json").join(); println("LIVE ${store.notice}")
        val src = store.homeSources.first { it.addon != null }
        val got = store.search(src, "breaking bad")!!; println("LIVE search " + got.items.take(3).map { it.name + " " + it.url })
        val d = store.details(got.items.first { it.name == "Breaking Bad" }); println("LIVE ${d.title.name} ${d.episodes.size} ${d.ids} ${d.episodes.first()}")
        println("LIVE streams " + runCatching { store.streams(d.title, d.episodes.first().data) }.exceptionOrNull()?.message)
    }
    @Test fun resolvers() {
        if (System.getenv("LIVE") == null) return
        for (r in Resolver.entries.filter { it.url.isNotEmpty() }) for (type in listOf(1, 28)) {
            val c = okhttp3.OkHttpClient.Builder().callTimeout(6, java.util.concurrent.TimeUnit.SECONDS).dns(object : okhttp3.Dns { override fun lookup(hostname: String) = r.at.map { java.net.InetAddress.getByName(it) }.ifEmpty { okhttp3.Dns.SYSTEM.lookup(hostname) } }).build()
            println("LIVE ${r.label} $type " + runCatching { c.newCall(okhttp3.Request.Builder().url(r.url + "?dns=" + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(dnsQuestion("kisskh.co", type))).header("Accept", "application/dns-message").build()).execute().use { x -> "${x.code} " + dnsAnswer(x.body.bytes(), type)?.let { a -> a.addresses.map { java.net.InetAddress.getByAddress(it).hostAddress }.toString() + " ${a.seconds}s" } } })
        }
    }
    @Test fun byMirror() = runBlocking {
        if (System.getenv("LIVE") == null) return@runBlocking
        val scope = CoroutineScope(Dispatchers.Default); val dir = java.nio.file.Files.createTempDirectory("sl").toFile(); val store = Store(DesktopPlatform(dir, dir, scope), scope); store.start().join()
        store.setPrefs { it.copy(mirror = true) }; store.addRepo("https://raw.githubusercontent.com/codex-ironman/cloudstream-asian/main/repo.json").join(); println("LIVE mirror ${store.notice} ${store.saved.repos.map { it.url }}")
    }
    @Test fun wrongKeys() = runBlocking {
        if (System.getenv("LIVE") == null) return@runBlocking
        val scope = CoroutineScope(Dispatchers.Default); val dir = java.nio.file.Files.createTempDirectory("sl").toFile(); val s = SubtitleServices(DesktopPlatform(dir, dir, scope)) { Keys("wrong", "", "", "wrong", "wrong") }
        for (x in listOf("os", "subdl", "subsource")) println("LIVE key $x " + s.check(x))
    }
}
