package com.cinexdr

import java.io.StringReader
import java.io.StringWriter
import java.util.Properties
import kotlin.test.*

class PrefFilesTest {
    private val tricky = mapOf("plain" to "s:abc", "with space" to "s: leading and = : # ! signs", "uni" to "s:中文 é", "set" to "S:a\u0000b", "lines" to "s:one\ntwo\\three", "i" to "i:42", "empty" to "s:")
    /** What is written here, Java reads the same; what Java writes (as the engine's FilePreferences does), is read here the same. */
    @Test fun asJavaReadsThem() {
        val p = Properties().apply { load(StringReader(writeProperties(tricky))) }
        assertEquals(tricky, p.stringPropertyNames().associateWith { p.getProperty(it) })
        val w = StringWriter(); Properties().apply { tricky.forEach { (k, v) -> setProperty(k, v) } }.store(w, null)
        assertEquals(tricky, parseProperties(w.toString()))
        assertEquals(mapOf("a" to "b c", "d" to "e", "f" to "gh"), parseProperties("# note\n! note\na = b c\nd:e\nf g\\\n   h\n"))
    }
    /** Set while the engine runs, it waits and shows as set; it goes into the file just before the next start, beside what was there. */
    @Test fun waitsForTheEngine() {
        val files = HashMap<String, String>()
        val f = PrefFiles({ files.keys.filter { '/' !in it } }, { files[it] }, { n, t -> files[n] = t }, "/waiting.json")
        files["StreamPlay.properties"] = writeProperties(mapOf("show_providers_v1" to "s:[1]", "provider_stats_v3" to "s:{big}"))
        assertTrue(f.set("StreamPlay", mapOf("provider_concurrency" to "i:4"), running = false))
        assertEquals("i:4", parseProperties(files["StreamPlay.properties"]!!)["provider_concurrency"])
        assertFalse(f.set("StreamPlay", mapOf("show_providers_v1" to "s:[2]", "provider_concurrency" to null), running = true))
        assertEquals("s:[1]", parseProperties(files["StreamPlay.properties"]!!)["show_providers_v1"])
        assertEquals(mapOf("show_providers_v1" to "s:[2]", "provider_stats_v3" to "s:{big}"), f.all()["StreamPlay"])
        f.beforeStart()
        assertEquals(mapOf("show_providers_v1" to "s:[2]", "provider_stats_v3" to "s:{big}"), parseProperties(files["StreamPlay.properties"]!!)); assertEquals("", files["/waiting.json"])
    }
    /** The running engine took a value itself: what waited for that key is older and doesn't go in at the next start; the rest still does. */
    @Test fun takenByTheEngine() {
        val files = HashMap<String, String>()
        val f = PrefFiles({ files.keys.filter { '/' !in it } }, { files[it] }, { n, t -> files[n] = t }, "/waiting.json")
        assertFalse(f.set("StreamPlay", mapOf("a" to "i:1", "b" to "i:2"), running = true))
        files["StreamPlay.properties"] = writeProperties(mapOf("a" to "i:9"))
        f.applied("StreamPlay", setOf("a"))
        f.beforeStart()
        assertEquals(mapOf("a" to "i:9", "b" to "i:2"), parseProperties(files["StreamPlay.properties"]!!))
        f.applied("Other", setOf("x")); assertEquals("", files["/waiting.json"])
    }
    @Test fun theCall() {
        val c = kotlinx.serialization.json.Json.parseToJsonElement(setPrefsCall("S", mapOf("k" to "b:true", "gone" to null))).toString()
        assertTrue(c.startsWith("{\"id\":1,\"method\":\"setPrefs\""), c); assertTrue("\"gone\":null" in c)
        assertTrue(prefsTaken("""{"id":3,"result":true}""")); assertFalse(prefsTaken("""{"id":3,"error":{"message":"unknown method 'setPrefs'"}}""")); assertFalse(prefsTaken(""))
    }
}
