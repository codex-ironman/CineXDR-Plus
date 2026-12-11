package com.cinexdr

import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.*

private val spokenSources = listOf("commonMain", "javaMain", "androidMain").flatMap { File("src/$it/kotlin").listFiles().orEmpty().toList() }.filter { it.extension == "kt" && it.name != "Lang.kt" }
/** All the app says. */
internal val spoken by lazy {  (spokenSources.flatMap { f -> Regex("""(?<![A-Za-z])tr\("((?:[^"\\]|\\.)*)"""").findAll(f.readText()).map { it.groupValues[1].replace("\\n", "\n").replace("\\\"", "\"") } }.toSet() + spokenData()).toSortedSet() }

/** Every language says all the app says. KEYS=<file> writes what there is to say. */
class LangTest {
    private val keys get() = spoken
    private fun holes(s: String) = Regex("\\{\\d\\}").findAll(s).map { it.value }.sorted().toList()
    @Test fun complete() {
        assertTrue(keys.size > 600, "${keys.size}"); assertTrue(keys.none { "$" in it }, "${keys.filter { "$" in it }}")
        System.getenv("KEYS")?.let { File(it).writeText(Json.encodeToString(keys.toList())) }
        val wrong = ArrayList<String>()
        for (l in appLanguages.keys - "en") {
            val f = File("src/commonMain/composeResources/files/lang/$l.json")
            val m = if (f.exists()) Json.decodeFromString<Map<String, String>>(f.readText()) else emptyMap()
            (keys - m.keys).let { if (it.isNotEmpty()) wrong += "$l lacks ${it.size}: ${it.take(5)}" }
            (m.keys - keys).let { if (it.isNotEmpty()) wrong += "$l has ${it.size} no longer said: ${it.take(5)}" }
            // A count of one need not be said as a number.
            m.forEach { (k, v) -> if (v.isBlank() || holes(k) != holes(v).distinct() && !(k.startsWith("{1} ") && holes(v).isEmpty() && counted(1, k.drop(4)) == "1 " + k.drop(4))) wrong += "$l: \"$k\" is \"$v\"" }
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }
    private fun labels(n: String) = Json.decodeFromString<Map<String, String>>(File("src/commonMain/composeResources/files/labels/$n.json").readText())
    @Test fun labelled() {
        val means = labels("meant").values.toSet()
        for (l in appLanguages.keys - "en") assertEquals(means, labels(l).filter { it.value.isNotBlank() }.keys, l)
        Labels.meant = labels("meant")
        try {
            assertEquals("Movies · Popular", said("电影 · 热播")); assertEquals("Latest Update", said("Latest Update")); assertEquals("ReelShort", said("ReelShort")); assertEquals("🌏 Japan", said("🌏 日本")); assertEquals("Movies", said("电影 Movies"))
            val two = saidAll(listOf("恋爱", "爱情", "动作")); assertEquals(3, two.toSet().size); assertEquals("Action", two[2])
        } finally { Labels.meant = emptyMap(); Labels.called = emptyMap() }
    }
    @Test fun chosen() {
        assertEquals(listOf("zh", "zh-Hant", "zh-Hant", "zh", "fil", "en", "ms", "id"), listOf("zh-CN", "zh-TW", "zh-Hant-HK", "zh-Hans-SG", "tl-PH", "sw", "ms-MY", "in_ID").map { appLanguage(it) })
        assertEquals("2 episodes", counted(2, "episode")); assertEquals("1 source", counted(1, "source"))
    }
}
