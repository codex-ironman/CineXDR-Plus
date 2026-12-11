package com.cinexdr

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

class DownloadsTest {
    private val files = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + pool)
    private val gates = java.util.concurrent.ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val begun = java.util.Collections.synchronizedList(ArrayList<String>())
    @Volatile private var fail: Throwable? = null
    @Volatile private var metered2 = false
    @Volatile private var shared = false
    @Volatile private var links = """[{"name":"A","url":"http://a/v.mp4","quality":1080,"type":"VIDEO"},{"name":"B","url":"http://b/v.m3u8","quality":720,"type":"M3U8"}]"""
    private val names = java.util.Collections.synchronizedList(ArrayList<String>())
    private val dir = File.createTempFile("down", "").let { it.delete(); it.mkdirs(); it }
    private fun store(): Store {
        val real = DesktopPlatform(dir, dir, scope)
        val p = object : Platform by real {
            override suspend fun read(name: String) = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
            override val metered get() = metered2
            override fun places() = listOf(KeepPlace(dir.path, "Here", shared))
            override suspend fun engine(request: String) = when {
                "loadLinks" in request -> """{"id":1,"result":{"links":$links,"subtitles":[]}}"""
                "loadPlugin" in request -> """{"id":1,"result":{"providers":[{"name":"S","hasMainPage":true,"sections":[]}]}}"""
                else -> """{"id":1,"result":{}}"""
            }
            override suspend fun download(url: String, name: String) = "p"
            override suspend fun save(stream: Stream, dir: String, name: String, most: Int, wants: (String, String) -> Boolean, told: (Long, Long, Float) -> Unit): String {
                begun += "${stream.name} ${dir.takeLast(4)}"; names += name; fail?.let { throw it }
                told(5, 10, .5f); gates.getOrPut(dir) { CompletableDeferred() }.await()
                val f = File(dir).also { it.mkdirs() }.resolve(if (dir.endsWith("/audio")) "$name.m4a" else "video.mp4"); f.writeText(stream.url); return f.path
            }
        }
        return Store(p, scope)
    }
    private fun on(f: suspend () -> Unit) = runBlocking { withContext(pool) { f() } }
    private suspend fun until(why: String, f: () -> Boolean) { withTimeoutOrNull(5000) { while (!f()) delay(10) } ?: fail(why) }
    private val t = Title("A show", "t", "P/S")
    private fun e(n: Int) = Episode("Ep", 1, n, "d$n", null, null, null)
    private suspend fun ready(): Store { val s = store(); s.start().join(); if (s.saved.installed.isEmpty()) s.toggleInstall(PluginInfo("P", "P", "u"), Repo("r", "R")).join(); return s }
    @AfterTest fun end() { scope.cancel(); dir.deleteRecursively() }

    @Test fun queue() = on {
        val s = ready(); val src = s.sources[0].id; val mine = t.copy(source = src); val d = s.downloads
        d.add(mine, listOf(e(1), e(2), e(3)), false, null, 720)
        until("two at once") { begun.size == 2 }; assertEquals(Saved2.Waiting, d.all[2].state); assertTrue(begun.all { it.startsWith("B") }, "$begun")
        // Asked for twice, it is there once.
        d.add(mine, listOf(e(1)), false, null, 720); assertEquals(3, d.all.size)
        d.pause(d.all[0].id); until("the third takes its place") { d.all[2].state == Saved2.Running }
        gates.getValue(d.all[1].dir).complete(Unit); until("done") { d.all[1].state == Saved2.Done }
        assertEquals("Downloaded", d.local(mine, "d2")!!.links[0].name); assertNull(d.local(mine, "d1")); assertTrue(s.streams(mine, "d2").links[0].url.startsWith("file://"))
        // As it is after a restart: the paused one stays so, the running one waits its turn.
        d.pauseAll(); delay(200)
        val again = ready().downloads; assertEquals(listOf(Saved2.Paused, Saved2.Done, Saved2.Paused), again.all.map { it.state })
        val file = d.all[1].path!!; d.remove(listOf(d.all[1].id)); until("gone") { !File(file).exists() }; assertEquals(2, d.all.size)
    }
    /** A picture without its sound (Bilibili's: the sound in a file of its own) is kept with it, and plays with it. */
    @Test fun soundOfItsOwn() = on {
        links = """[{"name":"A","url":"http://a/v.m4s","quality":720,"type":"VIDEO","audio":[{"url":"http://a/hi.m4s"},{"url":"http://a/lo.m4s"}]}]"""
        val s = ready(); val mine = t.copy(source = s.sources[0].id); val d = s.downloads
        d.add(mine, listOf(e(1)), false, null, 0)
        until("the picture begun") { begun.size == 1 }; gates.getValue(d.all[0].dir).complete(Unit)
        until("its sound begun") { begun.size == 2 }; gates.getValue(d.all[0].dir + "/audio").complete(Unit)
        until("done") { d.all[0].state == Saved2.Done }
        val sound = File(d.all[0].dir, "audio/A show S01E01 Ep audio.m4a")
        assertEquals(listOf(sound.path), d.all[0].audio); assertEquals("http://a/hi.m4s", sound.readText())
        val here = d.local(mine, "d1")!!.links.single()
        assertTrue(here.url.endsWith("video.mp4")); assertEquals(listOf("file://${sound.path}"), here.audio.map { it.url })
        // Its sound gone, it doesn't play mute from here.
        sound.delete(); assertNull(d.local(mine, "d1"))
    }
    @Test fun others() = on {
        val s = ready(); val mine = t.copy(source = s.sources[0].id); val d = s.downloads
        fail = SaveError("copy protected"); d.add(mine, listOf(e(1)), false, null, 0); until("failed") { d.all[0].state == Saved2.Failed }
        assertEquals(listOf("A", "B"), begun.map { it.take(1) }); assertEquals("copy protected", d.all[0].why)
        fail = null; begun.clear(); metered2 = true; d.resume(d.all[0].id); delay(150); assertTrue(begun.isEmpty()); assertEquals("Waiting for Wi-Fi", d.all[0].why)
    }
    /** Kept by a version before as a list of pieces: made one file as the app starts, its stream's subtitles found beside it, those it had kept. */
    @Test fun joinsOld() = on {
        val kept = File(dir, "old").apply { mkdirs() }
        File(kept, "index.m3u8").writeText("#EXTM3U\n#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID=\"s\",LANGUAGE=\"en\",URI=\"r0.m3u8\"\n#EXT-X-STREAM-INF:BANDWIDTH=1,SUBTITLES=\"s\"\nv.m3u8\n")
        File(kept, "v.m3u8").writeText("#EXTM3U\n#EXTINF:4,\nvs0\n#EXT-X-ENDLIST\n"); File(kept, "vs0").writeBytes(ByteArray(188) { if (it == 0) 0x47 else 1 })
        File(kept, "r0.m3u8").writeText("#EXTM3U\n#EXTINF:4,\nr0s0\n#EXT-X-ENDLIST\n"); File(kept, "r0s0").writeText("WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nHi\n")
        val own = File(kept, "A show S01E01 Ep.0.fr.srt").apply { writeText("1") }
        val old = Download("x", t, "Ep", 1, 1, "d1", null, null, state = Saved2.Done, dir = kept.path, path = File(kept, "index.m3u8").path, texts = listOf(SavedText("fr", own.path, "srt")))
        files["downloads.json"] = kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(Download.serializer()), listOf(old))
        val d = ready().downloads
        until("made one file") { d.all[0].path?.endsWith(".ts") == true }
        assertEquals("A show S01E01 Ep.ts", File(d.all[0].path!!).name); assertTrue(File(d.all[0].path!!).isFile)
        assertEquals(listOf("en" to "A show S01E01 Ep.en.vtt", "fr" to own.name), d.all[0].texts.map { it.lang to File(it.path).name })
        assertEquals(listOf("A show S01E01 Ep.0.fr.srt", "A show S01E01 Ep.en.vtt", "A show S01E01 Ep.ts"), kept.list()!!.sorted())
    }
    // In a place others see, as people would name them; a film of the same name not over the show's.
    @Test fun folders() = on {
        shared = true
        val s = ready(); val mine = t.copy(source = s.sources[0].id); val d = s.downloads
        d.add(mine, listOf(e(1), e(2)), false, null, 720)
        assertEquals(listOf("$dir/A show/S01E01 Ep", "$dir/A show/S01E02 Ep"), d.all.map { it.dir })
        d.add(Title("A show", "f", mine.source), listOf(Episode("A show", null, null, "f", null, null, null)), true, null, 720)
        assertEquals("$dir/A show (2)", d.all[2].dir)
        until("begun") { names.size >= 2 }; assertTrue("A show S01E01 Ep" in names, "$names")
        // The title's folder goes with its last episode, and not before.
        d.remove(listOf(d.all[0].id)); until("one gone") { !File("$dir/A show/S01E01 Ep").exists() }; assertTrue(File("$dir/A show").isDirectory)
        d.remove(listOf(d.all[0].id)); until("the title's folder gone") { !File("$dir/A show").exists() }
    }
}
