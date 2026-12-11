package com.cinexdr.manga.jvm

import com.cinexdr.manga.Opened
import dev.akash.cs3engine.stubs.Axml
import java.io.File
import java.util.zip.ZipFile

/**
 * An Android extension's .apk opened on the JVM: what its compiled manifest says (Axml, the engine's reader of it), and
 * its DEX made JVM classes by the engine's converter (Dex2Jar, kept by the file's hash), loaded as the engine loads a
 * CloudStream extension's (PluginClassLoader: Android's classes the stand-ins lack made up as placeholders) over this
 * host's own classes. The engine's are reached by name: they are its, not this host's.
 */
internal object Apk {
    fun open(file: File, parent: ClassLoader): Opened {
        val bytes = ZipFile(file).use { z -> z.getEntry("AndroidManifest.xml")?.let { e -> z.getInputStream(e).readBytes() } } ?: error("Not an extension")
        if (bytes.decodeToString(0, minOf(bytes.size, 64)).trimStart().startsWith("<")) error("Not an Android extension")
        val xml = Axml(bytes)
        var pkg: String? = null; var version: String? = null; var label: String? = null
        val meta = LinkedHashMap<String, String>()
        var type = xml.eventType
        while (type != 1 /* END_DOCUMENT */) {
            if (type == 2 /* START_TAG */) {
                fun a(name: String) = xml.attribute(Axml.ANDROID, name)?.value() ?: xml.attributes().firstOrNull { it.name == name }?.value()
                when (xml.name) {
                    "manifest" -> { pkg = xml.attributes().firstOrNull { it.name == "package" }?.value(); version = a("versionName") }
                    "application" -> label = a("label")?.takeIf { !it.startsWith("@") }
                    "meta-data" -> { val n = a("name"); val v = a("value"); if (n != null && v != null) meta[n] = v }
                }
            }
            type = xml.next()
        }
        val engine = parent
        val converted = dex2jar(engine).let { (o, convert) -> convert.invoke(o, file, File(android.app.Application().cacheDir, "anime-classes")) }
        val jar = converted.javaClass.getMethod("getJar").invoke(converted) as File
        @Suppress("UNCHECKED_CAST") val interfaces = converted.javaClass.getMethod("getInterfaces").invoke(converted) as Set<String>
        val loader = Class.forName("dev.akash.cs3engine.jvm.PluginClassLoader", true, engine)
            .getDeclaredConstructor(File::class.java, File::class.java, ClassLoader::class.java, Set::class.java)
            .apply { isAccessible = true }
            .newInstance(jar, file, framework(parent), interfaces) as ClassLoader
        return Opened(loader, pkg ?: error("Not an extension"), version, meta, label)
    }

    private fun dex2jar(engine: ClassLoader): Pair<Any, java.lang.reflect.Method> {
        val c = Class.forName("dev.akash.cs3engine.jvm.Dex2Jar", true, engine)
        return c.getField("INSTANCE").get(null) to c.getMethod("convert", File::class.java, File::class.java)
    }

    @Volatile private var made: ClassLoader? = null

    /**
     * The framework classes extensions mention and the stand-ins lack, made once for all of them over this host's
     * classes (a class two extensions hand to the same host must be one class): the engine's FrameworkClassLoader.
     */
    @Synchronized private fun framework(host: ClassLoader): ClassLoader = made ?: run {
        val index = Class.forName("dev.akash.cs3engine.frameworkgen.FrameworkIndex", true, host)
        val o = index.getField("INSTANCE").get(null)
        val read = index.getMethod("read", ClassLoader::class.java, String::class.java)
        val find: (String) -> Any? = { name -> read.invoke(o, host, name) }
        Class.forName("dev.akash.cs3engine.jvm.FrameworkClassLoader", true, host)
            .getConstructor(ClassLoader::class.java, Function1::class.java)
            .newInstance(host, find) as ClassLoader
    }.also { made = it }
}
