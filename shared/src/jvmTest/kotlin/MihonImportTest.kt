package com.cinexdr

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Deflater
import java.util.zip.GZIPOutputStream
import kotlin.test.*

/** A Mihon backup (.tachibk), written here as Mihon writes it: gzipped protobuf, its numbers as Mihon's `Backup`. */
class MihonImportTest {
    /** A protobuf message, field by field. */
    private class Msg {
        val out = ByteArrayOutputStream()
        private fun varint(v: Long) { var x = v; while (x and 0x7fL.inv() != 0L) { out.write(((x and 0x7f) or 0x80).toInt()); x = x ushr 7 }; out.write(x.toInt()) }
        fun num(n: Int, v: Long) = apply { varint((n shl 3).toLong()); varint(v) }
        fun bool(n: Int, v: Boolean) = num(n, if (v) 1 else 0)
        fun float(n: Int, v: Float) = apply { varint(((n shl 3) or 5).toLong()); val b = v.toRawBits(); for (k in 0 until 4) out.write((b ushr (8 * k)) and 0xff) }
        fun bytes(n: Int, b: ByteArray) = apply { varint(((n shl 3) or 2).toLong()); varint(b.size.toLong()); out.write(b) }
        fun str(n: Int, s: String) = bytes(n, s.encodeToByteArray())
        fun msg(n: Int, m: Msg) = bytes(n, m.out.toByteArray())
    }
    private fun gzip(b: ByteArray, level: Int = Deflater.DEFAULT_COMPRESSION): ByteArray {
        val o = ByteArrayOutputStream()
        object : GZIPOutputStream(o) { init { def.setLevel(level) } }.use { it.write(b) }
        return o.toByteArray()
    }
    private fun chapter(url: String, n: Float, read: Boolean, page: Long = 0) = Msg().str(1, url).str(2, "Chapter ${n.toString().removeSuffix(".0")}").bool(4, read).num(6, page).float(9, n)

    private val backup: ByteArray = Msg()
        .msg(1, Msg().num(1, 9).str(2, "/series/damn").str(3, "Damn Reincarnation").str(9, "https://x/d.jpg")
            .msg(16, chapter("/c/1", 1f, true)).msg(16, chapter("/c/2", 2f, true)).msg(16, chapter("/c/2.5", 2.5f, true)).msg(16, chapter("/c/3", 3f, false, 6))
            .num(13, 2000).num(17, 1).num(17, 4)
            .msg(104, Msg().str(1, "/c/1").num(2, 100)).msg(104, Msg().str(1, "/c/3").num(2, 5000)))
        // Not installed here: its source is named, its extension looked for.
        .msg(1, Msg().num(1, 77).str(2, "/m/solo").str(3, "Solo Leveling").num(13, 1000).num(17, 1))
        // Not in the library: kept for its history only.
        .msg(1, Msg().num(1, 9).str(2, "/series/old").str(3, "Old One").bool(100, false).msg(16, chapter("/o/1", 1f, true)))
        .msg(2, Msg().str(1, "Reading").num(2, 1)).msg(2, Msg().str(1, "Later").num(2, 4))
        .msg(101, Msg().str(1, "Asura Scans").num(2, 9)).msg(101, Msg().str(1, "MangaDex").num(2, 77))
        .msg(106, Msg().str(1, "https://raw.githubusercontent.com/keiyoushi/extensions/repo/"))
        .out.toByteArray()

    @Test fun reads() {
        val b = parseMihonBackup(gzip(backup))!!
        assertEquals(listOf("Reading", "Later"), b.categories)
        val damn = b.manga.first { it.title == "Damn Reincarnation" }
        assertEquals("9", damn.source); assertEquals("/series/damn", damn.url); assertTrue(damn.favorite)
        assertEquals(listOf("Reading", "Later"), damn.categories)
        assertEquals(listOf(true, true, true, false), damn.chapters.map { it.read })
        assertEquals(2.5f, damn.chapters[2].number); assertEquals(6, damn.chapters[3].lastPage)
        assertEquals(5000L, damn.history["/c/3"])
        assertFalse(b.manga.first { it.title == "Old One" }.favorite)
        assertEquals("MangaDex", b.sources["77"])
        assertEquals(listOf("https://raw.githubusercontent.com/keiyoushi/extensions/repo"), b.repos)
        // Not gzipped (some forks), as well.
        assertNotNull(parseMihonBackup(backup))
    }

    @Test fun refusesOthers() {
        assertNull(parseMihonBackup("not a backup".encodeToByteArray()))
        assertNull(parseMihonBackup(gzip("""{"datastore":{}}""".encodeToByteArray())))
        assertNull(parseMihonBackup(ByteArray(0)))
        assertNull(parseMihonBackup(gzip(backup).copyOf(40)))
    }

    @Test fun gunzipsAsJavaDoes() {
        val r = java.util.Random(7)
        val text = buildString { repeat(40_000) { append(listOf("chapter ", "manga ", "/series/", "Asura ", "\n")[r.nextInt(5)]); append(r.nextInt(300)) } }.encodeToByteArray()
        val noise = ByteArray(300_000).also { r.nextBytes(it) }
        for (b in listOf(text, noise, ByteArray(0), "a".encodeToByteArray())) for (level in listOf(0, 1, 6, 9))
            assertContentEquals(b, gunzip(gzip(b, level)))
        // Two members one after the other, as concatenated gzip files are.
        assertContentEquals(text + noise, gunzip(gzip(text) + gzip(noise)))
    }

    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private class Fake(real: Platform) : Platform by real {
        override suspend fun read(name: String): String? = null
        override suspend fun write(name: String, text: String) {}
        override suspend fun download(url: String, name: String) = "p"
        override val reads = true
        override val readsJars = false
        override suspend fun manga(request: String): String {
            val o = Json.parseToJsonElement(request).jsonObject
            val result: JsonElement = when (o["method"]!!.jsonPrimitive.content) {
                "load" -> buildJsonObject { putJsonArray("sources") { addJsonObject { put("id", "9"); put("name", "Asura Scans"); put("lang", "en") } } }
                "details" -> buildJsonObject {
                    putJsonObject("manga") { put("title", "Damn Reincarnation"); put("status", 1) }
                    // Newest first, as sources list them.
                    putJsonArray("chapters") { for ((u, n) in listOf("/c/3" to 3.0, "/c/2.5" to 2.5, "/c/2" to 2.0, "/c/1" to 1.0)) addJsonObject { put("url", u); put("name", "Chapter $n"); put("number", n) } }
                }
                else -> JsonObject(emptyMap())
            }
            return buildJsonObject { put("result", result) }.toString()
        }
    }

    @Test fun imports() = runBlocking {
        val store = Store(Fake(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)), scope)
        store.start().join()
        store.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga")), Repo("k", "K", manga = true)).join()
        val plan = Store.MihonPlan(parseMihonBackup(gzip(backup))!!, emptyList(), 0)
        val said = store.importMihon(plan)
        val s = store.saved
        // In the library: the one whose source is here; the other is said to be missing.
        assertEquals(listOf("Damn Reincarnation"), s.library.map { it.name })
        val t = s.library[0]
        assertEquals("asura/Asura Scans", t.source); assertEquals("/series/damn", t.url); assertEquals(MangaParts.KIND, t.type)
        assertEquals(setOf("Reading", "Later"), s.collections.map { it.name }.toSet())
        assertTrue(s.collections.all { c -> c.items.map { it.key } == listOf(t.key) })
        // Chapters 1, 2 and 2.5 read (2.5 by its place on the page); 3 is where reading goes on, at its 7th page.
        val marks = s.marks[t.key].orEmpty()
        assertEquals(3, marks.values.count { it == 1f }); assertEquals(1f, marks["1:2"])
        val p = s.history.first { it.title.key == t.key }
        assertEquals(3, p.number); assertEquals(7L, p.positionMs); assertEquals(5000L, p.at)
        assertEquals(1f, s.marks["asura/Asura Scans|/series/old"]?.get("1:1"))
        assertTrue("MangaDex" in said, said)
        // Again: nothing new.
        assertTrue("already" in store.importMihon(plan))
        assertEquals(2, store.saved.collections.size)
    }
}
