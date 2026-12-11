package com.cinexdr

import android.content.Context
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.Path.Companion.toOkioPath

/** A little below drawing. Not BACKGROUND: boxes keep that on a sliver of one core, and posters took forever. */
private fun quiet(threads: Int) = java.util.concurrent.Executors.newFixedThreadPool(threads) { r ->
    Thread({ android.os.Process.setThreadPriority(5); r.run() }, "pictures")
}.asCoroutineDispatcher()

/** One per process: a rotated or restored activity finds the same data. */
object Shared {
    private var store: Store? = null
    private lateinit var platform: AndroidPlatform
    fun store(context: Context): Store = store ?: run {
        val app = context.applicationContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        Probe.bits = runCatching { Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, "debug.streamlah") as String }.getOrNull()?.toIntOrNull() ?: 0
        platform = AndroidPlatform(app, scope)
        SingletonImageLoader.setSafe {
            // Pictures wait for drawing, not the other way round: few at once, and below it in priority.
            val decoders = quiet(if (platform.lowMemory) (if (Probe.on(8)) 2 else 3) else 4); val fetchers = quiet(8)
            ImageLoader.Builder(app).components { add(PlexPictureMapper); add(OkHttpNetworkFetcherFactory({ platform.pictures })) }
                .memoryCache { MemoryCache.Builder().maxSizeBytes((if (platform.lowMemory) 28L else 90L) * 1024 * 1024).build() }
                .diskCache { DiskCache.Builder().directory(app.cacheDir.resolve("pictures").toOkioPath()).maxSizeBytes(120L * 1024 * 1024).build() }
                .decoderCoroutineContext(decoders).fetcherCoroutineContext(fetchers).build()
        }
        Store(platform, scope).also { store = it; it.start() }
    }
    fun offer(link: String, type: String? = null) {
        val s = store ?: return
        // A .torrent file handed over: read here, and played as its magnet.
        if ((link.startsWith("content:") || link.startsWith("file:")) && (type == "application/x-bittorrent" || platform.isTorrent(android.net.Uri.parse(link)))) {
            CoroutineScope(Dispatchers.IO).launch { platform.torrentAt(android.net.Uri.parse(link))?.let { (n, b) -> withContext(Dispatchers.Main) { magnetOfTorrent(b)?.let { s.offer(it, n) } ?: run { s.notice = tr("That isn't a torrent file") } } } }
            return
        }
        s.offer(link, if (link.startsWith("content:")) platform.nameOf(android.net.Uri.parse(link)) else null)
    }
    fun settleBars() { if (store != null) platform.settleBars() }
    internal fun floating(on: Boolean) { platform.floating = on }
    internal fun left() = platform.left()
    internal fun back() = platform.back()
    fun attach(activity: ComponentActivity?) = platform.attach(activity)
}

fun ComponentActivity.showCineXDR() {
    val store = Shared.store(this)
    Shared.attach(this)
    addOnPictureInPictureModeChangedListener { Shared.floating(it.isInPictureInPictureMode) }
    addOnUserLeaveHintListener { Shared.left() }
    lifecycle.addObserver(androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) Shared.back() })
    enableEdgeToEdge()
    setContent { App(store) }
    // A mouse pressed outside what has the focus takes it away. An older television then hands it to the first thing on
    // the page, which scrolls there under the mouse and loses the click. There, what is clicked takes it instead (pressable).
    if (store.platform.isTv) composeView(window.decorView)?.autoClearFocusBehavior = androidx.compose.ui.platform.AutoClearFocusBehavior.None
    // The app paints every pixel; the window's own ground would be painted beneath all of them.
    window.setBackgroundDrawable(null)
}

private fun composeView(v: android.view.View): androidx.compose.ui.platform.AbstractComposeView? = when (v) {
    is androidx.compose.ui.platform.AbstractComposeView -> v
    is android.view.ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { composeView(v.getChildAt(it)) }
    else -> null
}
