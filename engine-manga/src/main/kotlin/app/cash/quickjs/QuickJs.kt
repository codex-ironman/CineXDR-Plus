// What Mihon's app gives extensions as app.cash.quickjs (QuickJS), which they call by name (Comix, MangaHere, Mangago,
// Keyoapp's sites, keiyoushi's synchrony): the same calls, run by Rhino, the app's (Android) or the engine's (computers, iPhone).
package app.cash.quickjs

import org.mozilla.javascript.Context
import org.mozilla.javascript.Function
import org.mozilla.javascript.NativeArray
import org.mozilla.javascript.RhinoException
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import java.io.Closeable
import java.lang.reflect.Proxy

class QuickJsException @JvmOverloads constructor(message: String?, val jsStackTrace: String? = null) : RuntimeException(message)

@Suppress("UNUSED", "unused_parameter")
class QuickJs private constructor() : Closeable {
    companion object {
        @JvmStatic fun create(): QuickJs = QuickJs()
        /** What [compile] gives: the script itself, behind this mark, as Rhino has no bytecode to keep. */
        private val MARK = "rhino:".encodeToByteArray()
    }

    // Rhino's Context belongs to a thread: entered for each call, the scope kept between them.
    private val scope: ScriptableObject = within { it.initStandardObjects() }

    private fun <T> within(work: (Context) -> T): T {
        val cx = Context.enter()
        try {
            cx.isInterpretedMode = true
            cx.languageVersion = Context.VERSION_ES6
            // A Java string handed back is a JavaScript string, as QuickJS's.
            cx.wrapFactory.isJavaPrimitiveWrap = false
            return work(cx)
        } catch (e: RhinoException) {
            throw QuickJsException(e.details() ?: e.message, e.scriptStackTrace)
        } finally { Context.exit() }
    }

    /** As QuickJS gives them: null, Boolean, Integer for whole numbers, Double, String, an array as Object[]. */
    private fun plain(v: Any?): Any? = when (v) {
        null, is Undefined -> null
        is Boolean, is String -> v
        is Number -> v.toDouble().let { d -> if (d == Math.floor(d) && d >= Int.MIN_VALUE && d <= Int.MAX_VALUE && !(d == 0.0 && 1 / d < 0)) d.toInt() else d }
        is CharSequence -> v.toString()
        is NativeArray -> Array(v.length.toInt()) { i -> plain(v.get(i, v)) }
        is org.mozilla.javascript.Wrapper -> plain(v.unwrap())
        is Function -> null
        is Scriptable -> null
        else -> v
    }

    fun evaluate(script: String): Any? = evaluate(script, "?")
    fun evaluate(script: String, fileName: String): Any? = within { cx -> plain(cx.evaluateString(scope, script, fileName, 1, null)) }

    fun compile(sourceCode: String, fileName: String): ByteArray {
        within { cx -> cx.compileString(sourceCode, fileName, 1, null) }
        return MARK + "$fileName\u0000$sourceCode".encodeToByteArray()
    }

    fun execute(bytecode: ByteArray): Any? {
        if (bytecode.size < MARK.size || !bytecode.copyOfRange(0, MARK.size).contentEquals(MARK)) throw QuickJsException("Not compiled here")
        val (file, source) = bytecode.copyOfRange(MARK.size, bytecode.size).decodeToString().split('\u0000', limit = 2)
        return evaluate(source, file)
    }

    /** [obj]'s methods of [type] as a global of JavaScript's. */
    fun <T> set(name: String, type: Class<T>, obj: T) {
        require(type.isInterface) { "Only interfaces can be bound. Received: $type" }
        within { ScriptableObject.putProperty(scope, name, Context.javaToJS(obj, scope)) }
    }

    /** A global object of JavaScript's, as [type]: its methods call the object's functions of the same names. */
    fun <T> get(name: String, type: Class<T>): T {
        require(type.isInterface) { "Only interfaces can be proxied. Received: $type" }
        val target = within { ScriptableObject.getProperty(scope, name) as? Scriptable } ?: throw IllegalArgumentException("A global JavaScript object called $name was not found")
        return type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
            when {
                method.declaringClass == Any::class.java -> when (method.name) {
                    "equals" -> proxy === args?.get(0); "hashCode" -> System.identityHashCode(proxy); else -> "$name as ${type.name}"
                }
                else -> within { cx ->
                    val f = ScriptableObject.getProperty(target, method.name) as? Function ?: throw QuickJsException("$name.${method.name} is not a function")
                    val result = f.call(cx, scope, target, (args ?: emptyArray()).map { Context.javaToJS(it, scope) }.toTypedArray())
                    val back = plain(result)
                    when (method.returnType) {
                        Void.TYPE -> null
                        Int::class.javaPrimitiveType, Int::class.javaObjectType -> (back as? Number)?.toInt()
                        Long::class.javaPrimitiveType, Long::class.javaObjectType -> (back as? Number)?.toLong()
                        Double::class.javaPrimitiveType, Double::class.javaObjectType -> (back as? Number)?.toDouble()
                        Float::class.javaPrimitiveType, Float::class.javaObjectType -> (back as? Number)?.toFloat()
                        String::class.java -> back?.toString()
                        else -> back
                    }
                }
            }
        })
    }

    // QuickJS's limits: Rhino keeps none of its own.
    fun setMemoryLimit(limit: Long) {}
    fun setGcThreshold(gcThreshold: Long) {}
    fun setMaxStackSize(stackSize: Long) {}
    override fun close() {}
}
