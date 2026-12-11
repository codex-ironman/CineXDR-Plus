package com.cinexdr.manga.entry

import org.json.JSONObject
import java.io.File
import java.net.URL
import java.net.URLClassLoader

/**
 * Where the engine's JVM is asked about manga: on a computer by CineXDR+'s EngineLoader, on an iPhone by Engine.m. On
 * the engine's class path (manga-entry.jar); the host itself is in the engine's manga folder, loaded on its own, its
 * libraries before the engine's (it has newer ones). Android's stand-ins and Kotlin are the engine's.
 *
 * Asked a line `{"id":…,"method":"manga","params":{"request":…}}`, it answers `{"id":…,"result":<the host's answer>}`.
 */
object Entry {
    @Volatile private var ask: ((String) -> String)? = null

    @JvmStatic fun answer(mangaDir: String, line: String): String {
        val o = runCatching { JSONObject(line) }.getOrNull()
        val id = o?.opt("id")?.let { JSONObject.wrap(it) } ?: JSONObject.NULL
        val reply = try {
            host(mangaDir)(o?.optJSONObject("params")?.optString("request") ?: error("No request"))
        } catch (t: Throwable) {
            JSONObject().put("error", ((t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t).let { it.message ?: it.javaClass.simpleName }).toString()
        }
        return "{\"id\":$id,\"result\":$reply}"
    }

    private class Own(urls: Array<URL>, parent: ClassLoader) : URLClassLoader(urls, parent) {
        override fun loadClass(name: String, resolve: Boolean): Class<*> {
            if (name.startsWith("kotlin.") || name.startsWith("java")) return super.loadClass(name, resolve)
            synchronized(getClassLoadingLock(name)) {
                findLoadedClass(name)?.let { return it }
                return try { findClass(name) } catch (_: ClassNotFoundException) { super.loadClass(name, resolve) }
            }
        }
        // kotlinx.coroutines' services (its Main dispatcher) only from the host's own jars: the engine's are for its own copy, which this one can't take.
        override fun getResources(name: String): java.util.Enumeration<URL> =
            if (name.startsWith("META-INF/services/kotlinx.coroutines.")) findResources(name) else super.getResources(name)
    }

    /** Made on the first ask: by then the engine has set up its stand-ins of Android (their folders, its cookies). */
    @Synchronized private fun host(dir: String): (String) -> String = ask ?: run {
        val jars = File(dir).listFiles { f -> f.isFile && (f.extension == "jar" || f.extension == "part") }.orEmpty()
        if (jars.isEmpty()) error("Manga isn't in this engine")
        val engine = Entry::class.java.classLoader
        val loader = Own(jars.map { it.toURI().toURL() }.toTypedArray(), engine)
        val host = loader.loadClass("com.cinexdr.manga.jvm.JvmHost").getConstructor(Map::class.java).newInstance(hooks(engine))
        val m = host.javaClass.getMethod("ask", String::class.java)
        val f = { r: String -> m.invoke(host, r) as String }
        ask = f; f
    }

    /** The engine's own browser solves a site's bot check; reached by name, as the engine's classes are its own. */
    private fun hooks(engine: ClassLoader): Map<String, Any> = mapOf(
        "solve" to java.util.function.Function<String, Map<String, String>?> { url ->
            runCatching {
                val hooks = engine.loadClass("dev.akash.cs3engine.host.HostHooks").getField("INSTANCE").get(null)
                val web = hooks.javaClass.getMethod("getWebView").invoke(hooks) ?: return@runCatching null
                val c = web.javaClass.methods.first { it.name == "solveCloudflare" && it.parameterCount == 2 }.invoke(web, url, null) ?: return@runCatching null
                @Suppress("UNCHECKED_CAST") val cookies = c.javaClass.getMethod("getCookies").invoke(c) as Map<String, String>
                cookies + ("\u0000agent" to (c.javaClass.getMethod("getUserAgent").invoke(c) as String))
            }.getOrNull()
        },
    )
}
