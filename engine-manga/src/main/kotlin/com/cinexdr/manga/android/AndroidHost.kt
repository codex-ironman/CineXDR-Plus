package com.cinexdr.manga.android

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.cinexdr.manga.MangaHost
import com.cinexdr.manga.Opened
import com.cinexdr.manga.Opener
import dalvik.system.PathClassLoader

/** The host on Android, where the boot class (MangaRuntime) makes it: extensions are .apk files, run as Mihon runs them. */
class AndroidHost(context: Context, hooks: Map<String, Any>) {
    private val app = context.applicationContext as Application
    private val host = MangaHost(app, hooks, Opener { file, parent -> open(file, parent) })

    fun ask(request: String): String = host.ask(request)

    private fun open(file: java.io.File, parent: ClassLoader): Opened {
        val pm = app.packageManager
        @Suppress("DEPRECATION")
        val info = pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_META_DATA or PackageManager.GET_CONFIGURATIONS) ?: error("Not an extension")
        val ai = info.applicationInfo ?: error("Not an extension")
        ai.sourceDir = file.absolutePath; ai.publicSourceDir = file.absolutePath
        val bundle = ai.metaData ?: error("Not a Tachiyomi extension")
        val meta = bundle.keySet().associateWith { bundle.get(it).toString() }
        // Android 14+ refuses to load dex code from a writable file.
        file.setReadOnly()
        // Beside the host's own classes (the runtime DEX), which come before the app's.
        val loader = if (Build.VERSION.SDK_INT >= 27) dalvik.system.DelegateLastClassLoader(file.absolutePath, null, parent) else PathClassLoader(file.absolutePath, null, parent)
        return Opened(loader, info.packageName, info.versionName, meta, runCatching { pm.getApplicationLabel(ai).toString() }.getOrNull())
    }
}
