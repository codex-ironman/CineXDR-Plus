package com.cinexdr

import androidx.compose.ui.window.ComposeUIViewController
import kotlinx.coroutines.*
import okio.Path.Companion.toPath
import platform.Foundation.*
import platform.UIKit.UIViewController

/** One for the app's life. */
object Shared {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val store by lazy {
        val caches = NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true).first() as String
        @OptIn(coil3.annotation.ExperimentalCoilApi::class)
        coil3.SingletonImageLoader.setSafe { c ->
            coil3.ImageLoader.Builder(c).components { add(PlexPictureMapper); add(coil3.network.NetworkFetcher.Factory({ PictureNet })); add(AvifDecoder.Factory()) }
                .memoryCache { coil3.memory.MemoryCache.Builder().maxSizeBytes(90L * 1024 * 1024).build() }
                .diskCache { coil3.disk.DiskCache.Builder().directory("$caches/pictures".toPath()).maxSizeBytes(150L * 1024 * 1024).build() }.build()
        }
        Store(IosPlatform(scope), scope).also { it.start() }
    }
    fun controller(): UIViewController = ComposeUIViewController(configure = { enforceStrictPlistSanityCheck = false }) { App(store) }
    fun offer(link: String) { scope.launch { store.offer(link) } }
}
