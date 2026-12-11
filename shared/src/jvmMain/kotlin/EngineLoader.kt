package com.cinexdr

import java.io.File
import java.net.URL
import java.net.URLClassLoader

/**
 * The engine's classes, as it is started (the packaged app's `--engine`, or `java -cp … com.cinexdr.EngineLoader` while
 * developing). Extensions' screens made with Compose run on the app's own Compose jars, beside the engine's: Compose has
 * a loader of its own, where Android's lifecycle classes are the real ones it needs, while the engine and its extensions
 * keep their stand-ins of them. Whatever asks the engine for a Compose class is given Compose's.
 */
object EngineLoader {
    /** Classes that are Compose's world: asked of the engine, they come from Compose's loader. */
    private val COMPOSE = listOf("androidx.compose.", "androidx.activity.compose.", "com.cinexdr.compose.", "org.jetbrains.skia.", "org.jetbrains.skiko.")
    /** And these too, but only for Compose's own classes: the engine has stand-ins of them. */
    private val OWN = COMPOSE + listOf("androidx.lifecycle.", "androidx.savedstate.", "androidx.collection.", "androidx.navigationevent.", "androidx.annotation.")

    private class Compose(urls: Array<URL>, private val engine: ClassLoader) : URLClassLoader(urls, engine) {
        fun own(name: String): Class<*>? = synchronized(getClassLoadingLock(name)) { findLoadedClass(name) ?: runCatching { findClass(name) }.getOrNull() }
        override fun loadClass(name: String, resolve: Boolean): Class<*> {
            if (OWN.any { name.startsWith(it) }) own(name)?.let { return it }
            return engine.loadClass(name)
        }
        override fun getResource(name: String): URL? = findResource(name) ?: engine.getResource(name)
    }
    private class Engine(urls: Array<URL>) : URLClassLoader(urls, ClassLoader.getPlatformClassLoader()) {
        var compose: Compose? = null
        override fun loadClass(name: String, resolve: Boolean): Class<*> {
            if (COMPOSE.any { name.startsWith(it) }) compose?.own(name)?.let { return it }
            return super.loadClass(name, resolve)
        }
    }

    /** [lib]'s jars, and Compose's: the app's own jars of it ([composeJars]) and lib/compose's (material3, the bridge). */
    fun load(lib: File): ClassLoader {
        val engine = Engine(lib.listFiles { f -> f.isFile && (f.extension == "jar" || f.extension == "part") }!!.map { it.toURI().toURL() }.toTypedArray())
        val compose = File(lib, "compose").listFiles { f -> f.extension == "jar" || f.extension == "part" }.orEmpty().toList() + composeJars()
        engine.compose = Compose(compose.map { it.toURI().toURL() }.toTypedArray(), engine)
        return engine
    }

    /** Runs the engine over stdin and stdout, its data in [data]. Manga ([Manga]) is answered beside it, on the same lines. */
    fun run(lib: File, data: String) {
        // The proxy set in the app, before the engine makes its first client.
        Proxies.follow(File(data, "proxy.txt"))
        val loader = load(lib)
        Thread.currentThread().contextClassLoader = loader
        val manga = Manga(lib, loader)
        if (manga.here) manga.between()
        loader.loadClass("dev.akash.cs3engine.jvm.MainKt").getMethod("main", Array<String>::class.java).invoke(null, arrayOf("--stdio", data))
    }

    /** Manga (engine-manga-jvm, in lib/manga), answered on the engine's stdout by its way in (com.cinexdr.manga.entry.Entry). */
    private class Manga(lib: File, private val engine: ClassLoader) {
        private val jars = File(lib, "manga").listFiles { f -> f.isFile && (f.extension == "jar" || f.extension == "part") }.orEmpty()
        val here = jars.isNotEmpty()
        // The way in is on the engine's class path (manga-entry.jar), shared with the iPhone's Engine.m.
        private val entry by lazy { engine.loadClass("com.cinexdr.manga.entry.Entry").getMethod("answer", String::class.java, String::class.java) }
        private val dir = File(lib, "manga").path

        /** Stands between stdin and the engine: manga lines are answered here, the rest go on to it as they came. */
        fun between() {
            val realIn = System.`in`; val realOut = System.out
            val lock = Any()
            fun say(line: String) = synchronized(lock) { realOut.write((line + "\n").toByteArray(Charsets.UTF_8)); realOut.flush() }
            val toEngine = java.util.concurrent.LinkedBlockingQueue<ByteArray>()
            System.setIn(Lines(toEngine))
            System.setOut(java.io.PrintStream(Said(::say), true, "UTF-8"))
            val pool = java.util.concurrent.Executors.newFixedThreadPool(6) { r -> Thread(r, "manga").apply { isDaemon = true } }
            Thread({
                realIn.bufferedReader(Charsets.UTF_8).forEachLine { line ->
                    if (line.contains("\"method\":\"manga\"")) pool.execute { say(answer(line)) }
                    else toEngine.put((line + "\n").toByteArray(Charsets.UTF_8))
                }
                toEngine.put(ByteArray(0))
            }, "manga-stdin").apply { isDaemon = true }.start()
        }
        private fun answer(line: String): String = try { entry.invoke(null, dir, line) as String } catch (t: Throwable) {
            val id = Regex("\"id\":(\\d+)").find(line)?.groupValues?.get(1) ?: "0"
            """{"id":$id,"result":{"error":${kotlinx.serialization.json.JsonPrimitive((t.cause ?: t).message ?: t.javaClass.simpleName)}}}"""
        }
    }
    /** What the engine reads: what [between] lets through. An empty piece is the end. */
    private class Lines(private val q: java.util.concurrent.BlockingQueue<ByteArray>) : java.io.InputStream() {
        private var now = ByteArray(0); private var at = 0; private var over = false
        private fun fill(): Boolean { while (at >= now.size) { if (over) return false; now = q.take(); at = 0; if (now.isEmpty()) { over = true; return false } }; return true }
        override fun read(): Int = if (!fill()) -1 else now[at++].toInt() and 0xff
        override fun read(b: ByteArray, off: Int, len: Int): Int { if (len == 0) return 0; if (!fill()) return -1; val n = minOf(len, now.size - at); System.arraycopy(now, at, b, off, n); at += n; return n }
        override fun available() = now.size - at
    }
    /** What the engine writes, line by line, said whole so it never runs into a manga answer. */
    private class Said(private val say: (String) -> Unit) : java.io.OutputStream() {
        private val line = java.io.ByteArrayOutputStream()
        @Synchronized override fun write(b: Int) { if (b == '\n'.code) { say(line.toString(Charsets.UTF_8)); line.reset() } else line.write(b) }
        @Synchronized override fun write(b: ByteArray, off: Int, len: Int) { for (i in off until off + len) write(b[i].toInt()) }
    }

    /** `java -cp <the app's classpath> com.cinexdr.EngineLoader <lib> <data>`. */
    @JvmStatic fun main(args: Array<String>) = run(File(args[0]), args[1])
}
