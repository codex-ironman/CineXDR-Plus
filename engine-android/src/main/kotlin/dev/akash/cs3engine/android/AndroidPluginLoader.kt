package dev.akash.cs3engine.android

import android.content.Context
import android.content.res.AssetManager
import android.content.res.Resources
import android.os.Build
import dalvik.system.PathClassLoader
import dev.akash.cs3engine.PluginLoader
import dev.akash.cs3engine.PreparedPlugin
import java.io.File

/**
 * Android runs the plugin's DEX directly, as CloudStream does; before 8.0 as [OldJava] rewrote it where it calls what
 * Java 8 added. [sdk] is the Android version it is made for (another only in tests).
 */
class AndroidPluginLoader(private val context: Context, private val sdk: Int = Build.VERSION.SDK_INT) : PluginLoader {
    private fun code(file: File) = OldJava.prepare(file, File(context.codeCacheDir, "old-java"), sdk)

    override fun convert(file: File) { code(file) }

    override fun prepare(file: File): PreparedPlugin {
        // Android 14+ refuses to load dex code from a writable file.
        file.setReadOnly()
        return PreparedPlugin(PathClassLoader(code(file).absolutePath, context.classLoader))
    }

    /**
     * As CloudStream's PluginManager: an AssetManager with the .cs3 added, wrapped in Resources with the
     * app's display and configuration. `addAssetPath` is on Android's "unsupported" hidden-API list,
     * allowed at targetSdk 37.
     */
    override fun resources(file: File, classLoader: ClassLoader): Resources {
        val assets = AssetManager::class.java.getDeclaredConstructor().newInstance()
        AssetManager::class.java.getMethod("addAssetPath", String::class.java).invoke(assets, file.absolutePath)
        @Suppress("DEPRECATION")
        return Resources(assets, context.resources.displayMetrics, context.resources.configuration)
    }
}
