package dev.akash.cs3engine.jvm

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import android.content.SharedPreferences
import dev.akash.cs3engine.Engine
import dev.akash.cs3engine.stubs.FilePreferences
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** CineXDR+: extensions' settings set from elsewhere while the engine runs (prefs, setPrefs), as engine-android's. */
class EnginePrefsTest {
    private val mapper = jacksonObjectMapper()

    private fun Engine.call(method: String, vararg params: Pair<String, Any?>): JsonNode {
        val response = mapper.readTree(runBlocking { respond(mapper.writeValueAsString(mapOf("id" to 1, "method" to method, "params" to mapOf(*params)))) })
        check(response.has("result")) { "$method failed: $response" }
        return response["result"]
    }

    @Test
    fun `what is set reaches the store the extension holds, its listeners and its file, and prefs reads it back typed`() {
        val dataDir = createTempDirectory("engine-prefs").toFile()
        val engine = JvmEngine.create(dataDir, "test")
        val held = FilePreferences.get("streamlah_prefs_test")
        held.edit().putString("gone", "x").putInt("kept", 1).commit()
        val heard = CopyOnWriteArrayList<String>()
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> heard += key }
        held.registerOnSharedPreferenceChangeListener(listener)

        val values = mapOf("on" to "b:true", "count" to "i:7", "big" to "l:9000000000", "ratio" to "f:0.5", "name" to "s:a = b", "set" to "S:x\u0000y", "gone" to null)
        assertTrue(engine.call("setPrefs", "store" to "streamlah_prefs_test", "values" to values).asBoolean())

        assertTrue(held.getBoolean("on", false)); assertEquals(7, held.getInt("count", 0)); assertEquals(9_000_000_000L, held.getLong("big", 0))
        assertEquals(0.5f, held.getFloat("ratio", 0f)); assertEquals("a = b", held.getString("name", null)); assertEquals(setOf("x", "y"), held.getStringSet("set", null))
        assertNull(held.getString("gone", null)); assertEquals(1, held.getInt("kept", 0))
        assertTrue("on" in heard && "gone" in heard)
        assertTrue(File(dataDir, "shared_prefs/streamlah_prefs_test.properties").readText().contains("count=i\\:7"))

        val all = engine.call("prefs")["streamlah_prefs_test"]
        assertEquals(mapOf("on" to "b:true", "count" to "i:7", "big" to "l:9000000000", "ratio" to "f:0.5", "name" to "s:a = b", "set" to "S:x\u0000y", "kept" to "i:1"),
            all.fields().asSequence().associate { it.key to it.value.asText() })
        assertFalse(all.has("gone"))
        held.unregisterOnSharedPreferenceChangeListener(listener)
    }
}
