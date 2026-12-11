package dev.akash.cs3engine

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import dev.akash.cs3engine.android.AndroidPluginLoader
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** An extension's settings read and set as the desktop engine's files have them, so that sync carries them between the two. */
class PrefsTest {
    @Test fun readAndSet() = runBlocking {
        val c = InstrumentationRegistry.getInstrumentation().targetContext
        c.getSharedPreferences("SyncTry", Context.MODE_PRIVATE).edit().clear().putString("show", "[1]").putInt("n", 3).putStringSet("set", setOf("a")).putBoolean("gone", true).commit()
        val engine = Engine(AndroidPluginLoader(c), { c }, "android")
        @Suppress("UNCHECKED_CAST") val all = engine.execute("prefs", Json.mapper.createObjectNode()) as Map<String, Map<String, String>>
        assertEquals(mapOf("show" to "s:[1]", "n" to "i:3", "set" to "S:a", "gone" to "b:true"), all["SyncTry"])
        val values = Json.mapper.readTree("""{"show":"s:[1,2]","n":"i:4","set":"S:a\u0000b","l":"l:9","gone":null}""")
        engine.execute("setPrefs", Json.mapper.createObjectNode().put("store", "SyncTry").set<com.fasterxml.jackson.databind.JsonNode>("values", values))
        val p = c.getSharedPreferences("SyncTry", Context.MODE_PRIVATE)
        assertEquals("[1,2]", p.getString("show", null)); assertEquals(4, p.getInt("n", 0)); assertEquals(setOf("a", "b"), p.getStringSet("set", null)); assertEquals(9L, p.getLong("l", 0)); assertFalse(p.contains("gone"))
    }
}
