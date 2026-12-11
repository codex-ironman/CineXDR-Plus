package com.cinexdr

import com.sun.jna.*
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.Semaphore

/** libmpv's own functions. */
internal interface LibMpv : Library {
    fun mpv_create(): Pointer?
    fun mpv_initialize(h: Pointer): Int
    fun mpv_terminate_destroy(h: Pointer)
    fun mpv_set_option_string(h: Pointer, name: String, value: String): Int
    fun mpv_set_property_string(h: Pointer, name: String, value: String): Int
    fun mpv_get_property_string(h: Pointer, name: String): Pointer?
    fun mpv_free(p: Pointer)
    fun mpv_command(h: Pointer, args: Array<String?>): Int
    fun mpv_command_async(h: Pointer, id: Long, args: Array<String?>): Int
    fun mpv_wait_event(h: Pointer, timeout: Double): Pointer
    fun mpv_wakeup(h: Pointer)
    fun mpv_hook_add(h: Pointer, id: Long, name: String, priority: Int): Int
    fun mpv_hook_continue(h: Pointer, id: Long): Int
    fun mpv_render_context_create(out: PointerByReference, h: Pointer, params: Pointer): Int
    fun mpv_render_context_set_update_callback(c: Pointer, f: Update?, data: Pointer?)
    fun mpv_render_context_update(c: Pointer): Long
    fun mpv_render_context_render(c: Pointer, params: Pointer): Int
    fun mpv_render_context_free(c: Pointer)
    interface Update : Callback { fun invoke(data: Pointer?) }

    companion object {
        /** Null where the library isn't there. */
        val it: LibMpv? by lazy {
            // mpv only starts with numbers written the C way; on Linux, Java has set them to the system's language.
            if (System.getProperty("os.name").startsWith("Linux")) runCatching { (Native.load("c", CLib::class.java) as CLib).setlocale(1 /* LC_NUMERIC */, "C") }
            val dir = File(System.getProperty("streamlah.native") ?: System.getProperty("compose.application.resources.dir")?.let { "$it/native" } ?: ".")
            val file = listOf("libmpv.dylib", "libmpv-2.dll", "mpv-2.dll", "libmpv.so.2", "libmpv.so.1").map { File(dir, it) }.firstOrNull { it.exists() }
            // Linux: the library bundled with the app (its folder on the library path), or the system's.
            val names = if (file != null) listOf(file.path) else listOf("mpv", "libmpv.so.2", "libmpv.so.1")
            names.firstNotNullOfOrNull { n -> runCatching { Native.load(n, LibMpv::class.java, mapOf(Library.OPTION_STRING_ENCODING to "UTF-8")) as LibMpv }.onFailure { System.err.println("mpv ($n): $it") }.getOrNull() }
        }
    }
}

internal interface CLib : Library { fun setlocale(category: Int, locale: String?): Pointer? }

/** (type, data) pairs for the render calls, ended by a zero. */
private class Params(vararg pairs: Pair<Int, Pointer?>) {
    val at = Memory(16L * (pairs.size + 1)).apply { clear(); pairs.forEachIndexed { i, (t, p) -> setInt(16L * i, t); setPointer(16L * i + 8, p) } }
    private val keep = pairs.map { it.second }
}

internal class JvmMpv private constructor(private val lib: LibMpv, private val h: Pointer) : MpvCore {
    companion object { fun make(): MpvCore? = LibMpv.it?.let { l -> l.mpv_create()?.let { JvmMpv(l, it) } } }
    override fun option(name: String, value: String) { lib.mpv_set_option_string(h, name, value) }
    override fun get(name: String): String? { val p = lib.mpv_get_property_string(h, name) ?: return null; return try { p.getString(0, "UTF-8") } finally { lib.mpv_free(p) } }
    override fun set(name: String, value: String) { lib.mpv_set_property_string(h, name, value) }
    override fun command(vararg a: String) = lib.mpv_command(h, arrayOf(*a, null))
    private var render: Pointer? = null
    // Held here: the library calls it for as long as it lives.
    private var onUpdate: LibMpv.Update? = null
    override fun start(onPicture: () -> Unit): Boolean {
        lib.mpv_initialize(h); lib.mpv_hook_add(h, 0, "on_preloaded", 50)
        val out = PointerByReference(); val api = Memory(3).apply { setString(0, "sw") }
        if (lib.mpv_render_context_create(out, h, Params(1 to api).at) != 0) return false
        render = out.value
        onUpdate = object : LibMpv.Update { override fun invoke(data: Pointer?) = onPicture() }
        lib.mpv_render_context_set_update_callback(out.value, onUpdate, null)
        org.jetbrains.skia.impl.Library.staticLoad()
        return true
    }
    override fun wait(seconds: Double): MpvCore.Heard {
        val e = lib.mpv_wait_event(h, seconds)
        return when (val id = e.getInt(0)) { 7 -> e.getPointer(16).let { MpvCore.Heard(id, it.getInt(0), it.getInt(4)) }; 25 -> MpvCore.Heard(id, hook = e.getPointer(16).getLong(8)); else -> MpvCore.Heard(id) }
    }
    override fun wakeup() = lib.mpv_wakeup(h)
    override fun goOn(hook: Long) { lib.mpv_hook_continue(h, hook) }
    override fun fresh() = lib.mpv_render_context_update(render!!) and 1L != 0L
    // Several in turn: one that is on the screen, or on its way there, isn't written into.
    private val ring = arrayOfNulls<Pointer>(4); private var turn = 0; private var bw = 0; private var bh = 0
    private val size = Memory(8); private val stride = Memory(8); private val format = Memory(8).apply { setString(0, "bgr0") }; private val block = Memory(4).apply { setInt(0, 0) }
    override fun picture(w: Int, h: Int): org.jetbrains.skia.Image? {
        val line = (w * 4 + 63) / 64 * 64
        if (bw != w || bh != h) { ring.fill(null); bw = w; bh = h }
        turn = (turn + 1) % ring.size
        val buffer = ring[turn] ?: Memory(line.toLong() * h + 64).align(64).also { ring[turn] = it }
        size.setInt(0, w); size.setInt(4, h); stride.setLong(0, line.toLong())
        // Size, format, stride, where to; and no waiting for the time a picture is due.
        val p = Params(17 to size, 18 to format, 19 to stride, 20 to buffer, 12 to block)
        if (lib.mpv_render_context_render(render!!, p.at) < 0) return null
        val info = org.jetbrains.skia.ImageInfo(w, h, org.jetbrains.skia.ColorType.BGRA_8888, org.jetbrains.skia.ColorAlphaType.OPAQUE)
        return org.jetbrains.skia.Pixmap.make(info, Pointer.nativeValue(buffer), line).let { m -> org.jetbrains.skia.Image.makeFromPixmap(m).also { m.close() } }
    }
    /** Started for sound alone (a voice reading aloud): no pictures to draw. */
    override fun startSound() { lib.mpv_initialize(h) }
    override fun stopPictures() { render?.let { lib.mpv_render_context_set_update_callback(it, null, null); lib.mpv_render_context_free(it) }; render = null }
    override fun end() { lib.mpv_terminate_destroy(h) }
}
internal class JvmHost(http: OkHttpClient, private val cache: File) : MpvHost {
    private val client = http.newBuilder().callTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build()
    override val agent get() = AGENT
    override val log: String? get() = System.getenv("MPVLOG")
    // How an ASS file's lines are styled may be tried another way (MpvTest's ASSMODE): computers only, as the iPhone has no System.
    override val options get() = System.getProperty("streamlah.assOverride")?.let { mapOf("sub-ass-override" to it) }.orEmpty()
    override fun now() = System.currentTimeMillis()
    override suspend fun load(url: String, headers: Map<String, String>, most: Int) = withContext(Dispatchers.IO) { runCatching {
        client.newCall(Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()).execute().use { if (it.isSuccessful) it.request.url.toString() to (if (most == Int.MAX_VALUE) it.body.bytes() else it.peekBody(most.toLong()).bytes()) else null }
    }.getOrNull() }
    override suspend fun status(url: String, headers: Map<String, String>) = withContext(Dispatchers.IO) { runCatching {
        client.newCall(Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) }; header("Range", "bytes=0-0") }.build()).execute().use { it.code }
    }.getOrDefault(0) }
    override fun resolve(base: String, url: String) = base.toHttpUrlOrNull()?.resolve(url)?.toString()
    override fun keep(name: String, text: String): String = File(cache.apply { mkdirs() }, name).apply { writeText(text) }.path
    // A download's address is "file://" and its path as it is: spaces on a Mac ("Application Support"), backslashes on Windows.
    override fun path(url: String): String = fileOf(url).path
    override fun local(url: String) = fileOf(url).readBytes()
    override fun text(bytes: ByteArray, encoding: String?) = readText(bytes, encoding)
    override fun language(code: String): String = java.util.Locale.forLanguageTag(code).getDisplayLanguage(java.util.Locale.ENGLISH)
}
internal fun fileOf(url: String): File = runCatching { File(java.net.URI(url.replace(" ", "%20"))) }.getOrNull()?.takeIf { it.exists() } ?: File(url.removePrefix("file://"))
internal fun mpvVideo(http: OkHttpClient, cache: File, bufferMb: Int, software: Boolean, sound: () -> Float = { 1f }, relay: suspend (String, Map<String, String>, String, Boolean) -> String? = { _, _, _, _ -> null }, previews: Boolean = true) =
    MpvVideo(JvmHost(http, cache), JvmMpv.make(), bufferMb, software, sound, relay).apply { if (previews) previewCore = { JvmMpv.make() } }

actual class Signal { private val s = Semaphore(0); actual fun wake() { s.release() }; actual fun await() { s.acquire(); s.drainPermits() } }
actual fun inThread(name: String, f: () -> Unit): Running { val t = Thread(f, name).apply { isDaemon = true; start() }; return object : Running { override fun join(ms: Long) = t.join(ms) } }
const val AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Safari/537.36"
