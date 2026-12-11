package dev.akash.cs3engine.jvm

import java.io.File
import java.util.zip.ZipFile
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A plugin with giant methods converts its other methods whole, on the test's small heap (512 MB, less than the
 * apps' 700): StreamPlay's invokeMovieBox and CineCloud.getUrl need about 2 GB each, and loadFresh, converting beside
 * them, was lost too, and others by chance. Opt in with a plugin of the kind and what alone may be lost:
 * CS3=/path/StreamPlay.cs3 LOST='CineCloud;.getUrl,StreamPlayExtractor;.invokeMovieBox'.
 */
class ConvertMemoryTest {
    @Test
    fun giantMethodsTakeOnlyThemselves() {
        val cs3 = System.getenv("CS3")?.let(::File)?.takeIf { it.isFile } ?: return
        val result = Dex2Jar.convert(cs3, createTempDirectory("d2j-memory").toFile())
        val lost = ZipFile(result.jar).use { zip ->
            zip.entries().toList().filter { it.name.endsWith(".class") }.flatMap { entry ->
                val text = zip.getInputStream(entry).use { it.readBytes() }.toString(Charsets.ISO_8859_1)
                Regex("This part of the extension could not be converted: ([^\u0000-\u001f]+)").findAll(text).map { it.groupValues[1] }.toList()
            }
        }
        println("heap ${Runtime.getRuntime().maxMemory() shr 20} MB, ${result.ms} ms, ${result.failedMethods} stood in: $lost")
        val allowed = System.getenv("LOST").orEmpty().split(',').filter { it.isNotBlank() }
        assertTrue(lost.all { name -> allowed.any { name.endsWith("/$it") } }, "lost more than $allowed: $lost")
        assertTrue(result.failedMethods <= lost.size, "${result.failedMethods} failed, ${lost.size} stood in")
    }
}
