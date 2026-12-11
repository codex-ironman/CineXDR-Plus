package com.cinexdr

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/** An extension whose file is gone (another copy of the app on the same folder updated it) is fetched again, once, and loads. */
class PluginFileTest {
    private val files = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + pool)
    private val dir = File.createTempFile("plugins", "").let { it.delete(); it.mkdirs(); it }
    private val fetched = java.util.Collections.synchronizedList(ArrayList<String>())
    @Volatile private var reachable = true
    private fun store(): Store {
        val real = DesktopPlatform(dir, dir, scope)
        val p = object : Platform by real {
            override suspend fun read(name: String) = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override suspend fun engine(request: String): String {
                val path = Regex("\"path\":\"([^\"]+)\"").find(request)?.groupValues?.get(1)
                return when {
                    "loadPlugin" in request && path != null && !File(path).exists() -> """{"id":1,"error":{"message":"$path (No such file or directory)"}}"""
                    "loadPlugin" in request -> """{"id":1,"result":{"providers":[{"name":"S","hasMainPage":true,"sections":[]}]}}"""
                    "loadLinks" in request -> """{"id":1,"result":{"links":[{"name":"A","url":"http://a/v.mp4","quality":1080,"type":"VIDEO","audio":[{"url":"http://a/a.m4s","headers":null}]}],"subtitles":[]}}"""
                    else -> """{"id":1,"result":{}}"""
                }
            }
            override suspend fun download(url: String, name: String): String {
                fetched += name
                if (!reachable) throw java.io.IOException("offline")
                return File(dir, name).apply { writeText("dex") }.path
            }
        }
        return Store(p, scope)
    }
    /** The list is written a moment after a change. */
    private suspend fun kept() { withTimeoutOrNull(5000) { while (files.values.none { "\"internalName\":\"P\"" in it }) delay(10) } ?: fail("not saved") }
    private fun on(f: suspend () -> Unit) = runBlocking { withContext(pool) { f() } }
    @AfterTest fun end() { scope.cancel(); dir.deleteRecursively() }

    @Test fun fetchedAgain() = on {
        val s = store(); s.start().join(); s.toggleInstall(PluginInfo("P", "P", "u", 742), Repo("r", "R")).join(); kept()
        val path = s.saved.installed.single().path
        File(path).delete(); fetched.clear()
        val again = store(); again.start().join()
        val t = Title("A show", "t", again.sources[0].id)
        val link = again.links(t, "d1").links.single()
        assertEquals("A", link.name)
        // Its sound in a file of its own (CloudStream's audioTracks, as Bilibili's): without it, it plays mute.
        assertEquals(listOf("http://a/a.m4s"), link.audio.map { it.url })
        assertEquals(listOf(File(path).name), fetched); assertTrue(File(path).exists())
    }

    @Test fun onceInARun() = on {
        val s = store(); s.start().join(); s.toggleInstall(PluginInfo("P", "P", "u", 742), Repo("r", "R")).join(); kept()
        File(s.saved.installed.single().path).delete(); fetched.clear(); reachable = false
        val again = store(); again.start().join()
        val t = Title("A show", "t", again.sources[0].id)
        repeat(2) { assertFails { again.links(t, "d1") } }
        assertEquals(1, fetched.size)
    }
}
