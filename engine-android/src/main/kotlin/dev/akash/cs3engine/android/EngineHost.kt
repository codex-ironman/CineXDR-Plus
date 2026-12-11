package dev.akash.cs3engine.android

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import com.lagradost.cloudstream3.CloudStreamApp
import com.lagradost.cloudstream3.CommonActivity
import dev.akash.cs3engine.Engine
import dev.akash.cs3engine.Json
import dev.akash.cs3engine.android.ui.AndroidUiHost
import dev.akash.cs3engine.android.ui.WindowHook
import dev.akash.cs3engine.android.ui.WindowOwners
import dev.akash.cs3engine.host.HostHooks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One engine per process, started by the first call and never on the main thread. */
class EngineHost(context: Context, private val onNotes: (path: String, words: List<String>) -> Unit, private val onEvent: (String) -> Unit) {
    private val app = context.applicationContext

    init {
        HostHooks.log = { Log.i("cs3", it) }
        HostHooks.toast = { m -> Handler(Looper.getMainLooper()).post { Toast.makeText(app, m, Toast.LENGTH_SHORT).show() } }
        HostHooks.event = { onEvent(it) }
        HostHooks.browserAgent = { browserAgent(app) }
    }

    fun attach(activity: android.app.Activity?) {
        CommonActivity.setActivityInstance(activity)
        val host = activity as? androidx.fragment.app.FragmentActivity ?: return
        if (!WindowHook.installed) ui?.watchFragments(host)
    }

    suspend fun call(request: String): String = withContext(Dispatchers.IO) {
        try { engine().respond(request) } catch (t: Throwable) { Json.error(null, t) }
    }

    /** What the extension at [path] has to say shows now. Main thread. */
    fun showNotes(path: String) = ui?.showKept(java.io.File(path)) == true

    /** The CS Asian extensions' own card about support, now and not when it is next due; false for an extension without it. */
    suspend fun showSupport(path: String): Boolean = withContext(Dispatchers.IO) {
        val file = java.io.File(path)
        try {
            val type = engine?.pluginClasses(file)?.loadClass("com.csasian.shared.CsSupport") ?: return@withContext false
            val one = type.getField("INSTANCE").get(null)
            fun ask(name: String) = runCatching { type.getDeclaredMethod(name).apply { isAccessible = true }.invoke(one) }.getOrNull()
            val goal = ask("fetchGoal"); val count = ask("fetchSourceCount")
            val show = type.declaredMethods.first { it.name == "show" && it.parameterCount == 3 }.apply { isAccessible = true }
            withContext(Dispatchers.Main) {
                val activity = CommonActivity.activity ?: return@withContext false
                val host = ui ?: return@withContext false
                host.direct(file) { show.invoke(one, activity, goal, count) }
                true
            }
        } catch (t: Throwable) { if (t is kotlinx.coroutines.CancellationException) throw t; false }
    }

    fun videoInterceptor(url: String): okhttp3.Interceptor? = engine?.videoInterceptor(url)

    @Synchronized
    private fun engine(): Engine = engine ?: run {
        CloudStreamApp.installContext(app)
        val host = AndroidUiHost(
            WindowOwners(
                pluginIn = { e -> engine?.pluginFileIn(e) },
                pluginOf = { t -> engine?.pluginFileOf(t) },
                activity = { CommonActivity.activity },
            ),
            resourcesOf = { f -> engine?.pluginResources(f) },
            onKept = { f, words -> onNotes(f.absolutePath, words) },
        )
        ui = host
        Engine(AndroidPluginLoader(app), { CommonActivity.activity ?: app }, "android", host).also { made ->
            engine = made
            PluginCrashGuard.install(made::pluginIn)
            RestartGuard.start(extensionCalling = { made.pluginFileIn(Throwable()) != null })
            WindowHook.install(host)
        }
    }

    companion object {
        @Volatile private var engine: Engine? = null
        @Volatile private var ui: AndroidUiHost? = null
    }
}
