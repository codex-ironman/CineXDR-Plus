package com.cinexdr.manga.jvm

import android.app.Application
import com.cinexdr.manga.MangaHost
import com.cinexdr.manga.Opened
import com.cinexdr.manga.Opener
import java.io.File
import java.net.URLClassLoader
import java.util.zip.ZipFile

/**
 * The host on the JVM the engine runs on (a computer's engine process, an iPhone's embedded Java), made by CineXDR+'s
 * EngineLoader. Manga extensions are keiyoushi's .jar builds of them; Android is SkyStream's stand-ins of it. Aniyomi's
 * anime extensions come only as .apk: their DEX is made JVM classes by the engine's own converter (as a CloudStream
 * extension's), and their manifest read as the engine reads an extension's compiled XML.
 */
class JvmHost(hooks: Map<String, Any>) {
    private val host = MangaHost(Application(), hooks, Opener { file, parent -> open(file, parent) })

    fun ask(request: String): String = host.ask(request)

    private fun open(file: File, parent: ClassLoader): Opened {
        if (file.extension == "apk") return Apk.open(file, parent)
        val manifest = ZipFile(file).use { z -> z.getEntry("AndroidManifest.xml")?.let { e -> z.getInputStream(e).readBytes() } } ?: error("Not an extension")
        val text = manifest.decodeToString()
        if (!text.trimStart().startsWith("<")) error("Not an extension made for computers")
        fun attr(tag: String, name: String) = Regex("<$tag\\b[^>]*?android:$name=\"([^\"]*)\"", RegexOption.DOT_MATCHES_ALL).find(text)?.groupValues?.get(1)
        val pkg = Regex("<manifest\\b[^>]*?package=\"([^\"]*)\"", RegexOption.DOT_MATCHES_ALL).find(text)?.groupValues?.get(1) ?: error("Not an extension")
        val meta = Regex("<meta-data\\b([^>]*)/?>", RegexOption.DOT_MATCHES_ALL).findAll(text).mapNotNull { m ->
            val a = m.groupValues[1]
            val n = Regex("android:name=\"([^\"]*)\"").find(a)?.groupValues?.get(1) ?: return@mapNotNull null
            val v = Regex("android:value=\"([^\"]*)\"").find(a)?.groupValues?.get(1) ?: return@mapNotNull null
            n to v
        }.toMap()
        return Opened(URLClassLoader(arrayOf(file.toURI().toURL()), parent), pkg, attr("manifest", "versionName"), meta, attr("application", "label"))
    }
}
