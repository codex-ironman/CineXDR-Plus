// As Aniyomi's and Mihon's (Apache-2.0), with Rhino (the CloudStream engine's, beside the app) rather than QuickJS.
package eu.kanade.tachiyomi.network

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Suppress("UNUSED", "UNCHECKED_CAST", "unused_parameter")
class JavaScriptEngine(context: Context) {
    /** Evaluates [script], its answer as a primitive (String, Int, Double, Boolean). */
    suspend fun <T> evaluate(script: String): T = withContext(Dispatchers.IO) {
        // Reached by name: Rhino is the app's (Android) or the engine's (computers, iPhone), not this host's.
        val loader = JavaScriptEngine::class.java.classLoader
        val rhino = Class.forName("org.mozilla.javascript.Context", true, loader)
        val cx = rhino.getMethod("enter").invoke(null)
        try {
            rhino.getMethod("setOptimizationLevel", Int::class.javaPrimitiveType).invoke(cx, -1)
            val scope = rhino.getMethod("initStandardObjects").invoke(cx)
            val scriptable = Class.forName("org.mozilla.javascript.Scriptable", true, loader)
            val result = rhino.getMethod("evaluateString", scriptable, String::class.java, String::class.java, Int::class.javaPrimitiveType, Any::class.java)
                .invoke(cx, scope, script, "extension", 1, null)
            val plain = when {
                result == null -> null
                result is String || result is Number || result is Boolean -> result
                result.javaClass.name == "org.mozilla.javascript.ConsString" -> result.toString()
                result.javaClass.name == "org.mozilla.javascript.Undefined" -> null
                else -> rhino.getMethod("toString", Any::class.java).invoke(null, result)
            }
            // QuickJS gives whole numbers as Int.
            (if (plain is Double && plain == Math.floor(plain) && plain in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble()) plain.toInt() else plain) as T
        } finally { rhino.getMethod("exit").invoke(null) }
    }
}
