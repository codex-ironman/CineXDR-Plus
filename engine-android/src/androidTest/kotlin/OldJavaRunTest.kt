package dev.akash.cs3engine

import androidx.test.platform.app.InstrumentationRegistry
import dalvik.system.PathClassLoader
import dev.akash.cs3engine.android.AndroidPluginLoader
import dev.akash.cs3engine.android.OldJava
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.io.File

/**
 * Code rewritten for Android 6 (OldJava) runs as it did: here on a newer Android, where Java 8's own calls are there to
 * compare with. Extensions pushed to /data/local/tmp/old-java (by hand) are loaded so rewritten and their first page asked.
 */
class OldJavaRunTest {
    private val c = InstrumentationRegistry.getInstrumentation().targetContext
    private val tests = InstrumentationRegistry.getInstrumentation().context

    private fun run(jar: File): String {
        val loader = PathClassLoader(jar.absolutePath, c.classLoader)
        return loader.loadClass("oldjava.Old").getMethod("run").invoke(null) as String
    }

    @Test fun runsAsItDid() {
        val jar = File(c.codeCacheDir, "old-java-test.jar")
        jar.delete()
        tests.assets.open("old-java.jar").use { input -> jar.outputStream().use { input.copyTo(it) } }
        jar.setReadOnly()
        val made = OldJava.prepare(jar, File(c.codeCacheDir, "old-java-test"), 23)
        assertNotEquals(jar, made)
        val expected = run(jar)
        println("OldJavaRunTest: $expected")
        assertEquals(expected, run(made))
    }

    @Test fun realExtensions() = runBlocking {
        val files = File("/data/local/tmp/old-java").listFiles { f -> f.extension == "cs3" }.orEmpty()
        val engine = Engine(AndroidPluginLoader(c, 23), { c }, "android")
        suspend fun names() = (engine.execute("providers", Json.mapper.createObjectNode()) as List<*>).map { (it as Map<*, *>)["name"].toString() }.toSet()
        for (pushed in files) {
            val before = names()
            val file = File(c.filesDir, "old-java/${pushed.name}").apply { parentFile!!.mkdirs(); delete() }
            pushed.copyTo(file)
            val loaded = runCatching { engine.execute("loadPlugin", Json.mapper.createObjectNode().put("path", file.absolutePath)) }
            println("OldJavaRunTest ${file.name}: load ${loaded.exceptionOrNull() ?: "ok"}")
            assertFalse("${file.name}: ${loaded.exceptionOrNull()}", loaded.isFailure)
            for (name in (names() - before).take(3)) {
                val page = runCatching { engine.execute("mainPage", Json.mapper.createObjectNode().put("provider", name)) }
                val said = page.exceptionOrNull()?.let { "${it.javaClass.simpleName}: ${it.message}" } ?: page.getOrNull().toString().take(160)
                println("OldJavaRunTest ${file.name} $name: $said")
                assertFalse(said, said.contains("No virtual method") || said.contains("No static method") || said.contains("NoClassDefFound") || said.contains("NoSuchMethod"))
            }
        }
    }
}
