package com.cinexdr

import java.io.File
import java.net.URLClassLoader
import java.util.zip.ZipFile
import kotlin.test.*

/**
 * Android's thicker outline reaches into Media3 by name (outlineWidth in AndroidPlatform.kt). Media3's own classes,
 * as the app is built with them, still have what it uses: else an update has turned the setting off without a word.
 */
class OutlineTest {
    @Test fun media3StillHasThem() {
        val version = Regex("""media3-ui:([\w.-]+)""").find(File("build.gradle.kts").readText())!!.groupValues[1]
        val aar = File(System.getProperty("user.home"), ".gradle/caches/modules-2/files-2.1/androidx.media3/media3-ui/$version").walk().firstOrNull { it.name == "media3-ui-$version.aar" }
            ?: return println("OutlineTest: media3-ui $version is not in the Gradle cache; build for Android first")
        val sdk = File("../local.properties").takeIf { it.exists() }?.readLines()?.firstOrNull { it.startsWith("sdk.dir=") }?.substringAfter('=') ?: System.getenv("ANDROID_HOME")
        val android = sdk?.let { File(it, "platforms").listFiles()?.mapNotNull { p -> File(p, "android.jar").takeIf { it.exists() } }?.maxByOrNull { it.parentFile.name } }
            ?: return println("OutlineTest: no Android SDK")
        val jar = File.createTempFile("media3-ui", ".jar").apply { deleteOnExit() }
        ZipFile(aar).use { z -> z.getInputStream(z.getEntry("classes.jar")).use { i -> jar.outputStream().use { i.copyTo(it) } } }
        val loader = URLClassLoader(arrayOf(jar.toURI().toURL(), android.toURI().toURL()), null)
        fun c(n: String) = Class.forName("androidx.media3.ui.$n", false, loader)
        val output = c("SubtitleView").getDeclaredField("output")
        assertEquals("androidx.media3.ui.SubtitleView\$Output", output.type.name)
        assertEquals(List::class.java.name, c("CanvasSubtitleOutput").getDeclaredField("painters").type.name)
        val painter = c("SubtitlePainter")
        assertEquals(java.lang.Float.TYPE, painter.getDeclaredField("outlineWidth").type)
        painter.getDeclaredConstructor(Class.forName("android.content.Context", false, loader))
    }
}
