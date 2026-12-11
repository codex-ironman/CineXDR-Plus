package com.cinexdr

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * Live, on a copy of the app's data (never the app's own): SPEED=<folder> times, for the same titles, the streams found as
 * before (every add-on, or a source's whole search, waited for) and as Play now asks for them (from the first that starts at
 * once, the rest joining later), and prints the five it would try first. SPEEDIMDB: Stremio ids ("movie|tt0816692",
 * "series|tt0903747:1:1"); SPEEDCS: CloudStream sources and a title to look for in each ("StreamPlay=Interstellar|Kisskh=Queen of Tears").
 */
class StreamsLive {
    @Test fun speed() {
        val dir = File(System.getenv("SPEED") ?: return)
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val platform = DesktopPlatform(dir, File("../engine-desktop/lib").canonicalFile, scope); val store = Store(platform, scope)
        fun <T> main(f: suspend () -> T) = runBlocking(Dispatchers.Main) { f() }
        main { store.start().join() }
        val most = mostFor(0, false)
        fun show(label: String, s: Streams, ms: Long) {
            println("SPEED $label: ${s.links.size} streams in ${"%.1f".format(ms / 1000.0)} s")
            ranked(s.links, most, false, store.worked::hostRecord).take(5).forEachIndexed { i, l ->
                println("SPEED     ${i + 1}. ${l.name.replace(Regex("\\s+"), " ").take(90)}  [${if (l.quality > 0) "${l.quality}p" else "size unknown"}, ${if (playsAtOnce(l)) "starts at once" else "fetched first"}]")
            }
        }
        fun timed(f: suspend () -> Streams): Pair<Streams?, Long> {
            val t = System.currentTimeMillis()
            val s = try { main { f() } } catch (e: Throwable) { println("SPEED     failed: ${e.message}"); null }
            return s to System.currentTimeMillis() - t
        }
        fun compare(label: String, t: Title, data: String) {
            println("SPEED ===== $label")
            val (all, allMs) = timed { store.links(t, data) }
            all?.let { show("waiting for all (before)", it, allMs) }
            val (first, firstMs) = timed { store.streams(t, data) }
            first?.let { show("Play now", it, firstMs) }
            val from = System.currentTimeMillis()
            while (store.lateAsking != null && System.currentTimeMillis() - from < 90_000) Thread.sleep(100)
            if (first != null) println("SPEED     the rest joined by ${"%.1f".format((firstMs + System.currentTimeMillis() - from) / 1000.0)} s: ${store.lateScrapers?.takeIf { it.first == data }?.second?.links?.size ?: 0} more")
            main { store.stopScrapers() }
        }
        val stremio = store.sources.firstOrNull { it.addon == ADDON_STREAMS }
        println("SPEED add-ons ${store.saved.addons.filter { !it.off }.map { it.name }}, sources ${store.sources.size}")
        if (stremio != null) for (id in (System.getenv("SPEEDIMDB") ?: "movie|tt0816692").split(',').map { it.trim() }.filter { it.isNotEmpty() }) compare("Stremio add-ons, $id", Title(id, id, stremio.id), id)
        for (pair in (System.getenv("SPEEDCS") ?: "StreamPlay=Interstellar").split('|').filter { '=' in it }) {
            val (name, find) = pair.split('=', limit = 2)
            val src = store.sources.firstOrNull { it.name.equals(name, true) } ?: store.sources.firstOrNull { it.name.contains(name, true) && it.addon == null }
            if (src == null) { println("SPEED ===== $name: not installed"); continue }
            val t = try { main { store.search(src, find)?.items?.firstOrNull() } } catch (e: Throwable) { println("SPEED ===== ${src.name}: search failed, ${e.message}"); null } ?: continue
            val d = try { main { store.details(t) } } catch (e: Throwable) { println("SPEED ===== ${src.name}: ${t.name} failed, ${e.message}"); continue }
            val data = d.movieData ?: d.episodes.firstOrNull()?.data ?: continue
            compare("${src.name}, ${t.name}", t, data)
        }
    }
}
