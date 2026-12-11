package com.cinexdr.manga.boot

import android.content.Context
import android.os.Build
import dalvik.system.BaseDexClassLoader
import dev.akash.cs3engine.host.HostHooks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.File

/**
 * The manga host, made for Android 8 and later (see build.gradle.kts): loaded from the app's assets beside the app,
 * its own classes first. Null before Android 8, where there is no manga.
 */
class MangaRuntime private constructor(private val host: Any) {
    private val ask = host.javaClass.getMethod("ask", String::class.java)

    /** As MangaHost.call: JSON in, JSON out. */
    suspend fun call(request: String): String = runInterruptible(Dispatchers.IO) {
        try { ask.invoke(host, request) as String }
        catch (e: java.lang.reflect.InvocationTargetException) { throw e.targetException }
    }

    companion object {
        private const val ASSET = "manga-runtime.jar"
        @Volatile private var made: MangaRuntime? = null
        val supported get() = Build.VERSION.SDK_INT >= 26

        fun of(context: Context): MangaRuntime? {
            if (!supported) return null
            made?.let { return it }
            return synchronized(this) {
                made ?: start(context.applicationContext).also { made = it }
            }
        }

        private fun start(app: Context): MangaRuntime {
            val stamp = app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime
            val dir = File(app.codeCacheDir, "manga").apply { mkdirs() }
            val file = File(dir, "runtime-$stamp.jar")
            if (!file.exists()) {
                dir.listFiles()?.forEach { it.setWritable(true); it.delete() }
                val part = File(dir, "part")
                app.assets.open(ASSET).use { i -> part.outputStream().use { i.copyTo(it) } }
                part.renameTo(file)
            }
            // Android 14+ refuses to load dex code from a writable file.
            file.setReadOnly()
            val loader = OwnFirst(file.absolutePath, app.classLoader)
            val host = loader.loadClass("com.cinexdr.manga.android.AndroidHost").getConstructor(Context::class.java, Map::class.java).newInstance(app, hooks(runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull() ?: ""))
            return MangaRuntime(host)
        }
    }

    /** Its own classes before the app's, for what it carries; the rest (Android, Kotlin, OkHttp...) is the app's. */
    private class OwnFirst(path: String, private val app: ClassLoader) : BaseDexClassLoader(path, null, null, app) {
        override fun loadClass(name: String, resolve: Boolean): Class<*> {
            if (OWN.none(name::startsWith) || name.startsWith("com.cinexdr.manga.boot.")) return super.loadClass(name, resolve)
            synchronized(this) {
                findLoadedClass(name)?.let { return it }
                return try { findClass(name) } catch (_: ClassNotFoundException) { super.loadClass(name, resolve) }
            }
        }
        // Native libraries its own carry (zstd) are in the app.
        override fun findLibrary(name: String): String? = (app as? BaseDexClassLoader)?.findLibrary(name)

        companion object {
            val OWN = listOf("eu.kanade.tachiyomi.", "tachiyomi.", "mihon.", "com.cinexdr.manga.", "kotlinx.serialization.", "rx.", "uy.kohesive.", "kotlinx.coroutines.", "okhttp3.", "okio.", "org.jsoup.", "com.squareup.zstd.", "org.brotli.", "fi.iki.elonen.", "aniyomi.")
        }
    }
}

/** What the host asks of the app, in Java's own types: it has its own Kotlin coroutines and OkHttp. */
private fun hooks(version: String): Map<String, Any> = mapOf(
    "solve" to java.util.function.Function<String, Map<String, String>?> { url ->
        HostHooks.webView?.solveCloudflare(url)?.let { c -> c.cookies + ("\u0000agent" to c.userAgent) }
    },
    "dns" to java.util.function.Function<String, List<java.net.InetAddress>> { host -> HostHooks.dns.lookup(host) },
    "agent" to java.util.function.Supplier<String?> { HostHooks.browserAgent() },
    "log" to java.util.function.Consumer<String> { HostHooks.log(it) },
    "version" to version,
)

