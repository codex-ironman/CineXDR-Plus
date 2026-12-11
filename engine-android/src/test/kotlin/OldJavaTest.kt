package dev.akash.cs3engine.android

import com.android.tools.smali.dexlib2.ReferenceType
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import dev.akash.cs3engine.java8.J8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.zip.ZipFile

/** An extension's code rewritten for Android 6 and 7 (OldJava): what it called of Java 8 goes to the app's stand-ins. */
class OldJavaTest {
    private val fixture = File("src/androidTest/assets/old-java.jar")
    private fun dex() = ZipFile(fixture).use { z -> z.getInputStream(z.getEntry("classes.dex")).readBytes() }

    private fun descriptor(c: Class<*>): String = when {
        c.isArray -> "[" + descriptor(c.componentType!!)
        c.isPrimitive -> mapOf(Int::class.javaPrimitiveType to "I", Long::class.javaPrimitiveType to "J", Boolean::class.javaPrimitiveType to "Z",
            Double::class.javaPrimitiveType to "D", Float::class.javaPrimitiveType to "F", Short::class.javaPrimitiveType to "S",
            Byte::class.javaPrimitiveType to "B", Char::class.javaPrimitiveType to "C", Void.TYPE to "V")[c]!!
        else -> "L" + c.name.replace('.', '/') + ";"
    }
    private fun signature(m: Method) = m.name + "(" + m.parameterTypes.joinToString("") { descriptor(it) } + ")" + descriptor(m.returnType)
    private val j8 = J8::class.java.declaredMethods.filter { Modifier.isStatic(it.modifiers) && Modifier.isPublic(it.modifiers) }.map(::signature).toSet()

    @Test fun everyStandInIsThere() {
        for ((sig, self) in OldJava.DEFAULTS) {
            val name = sig.substringBefore('(')
            val params = sig.substringAfter('(').substringBefore(')').replace(Regex("Ljava/util/function/(\\w+);")) { "Ldev/akash/cs3engine/java8/Fn$${it.groupValues[1]};" }
            assertTrue(sig, "$name($self$params)${sig.substringAfter(')')}" in j8)
        }
        for (key in OldJava.STATICS.keys) {
            val owner = key.substringBefore('.').removePrefix("Ljava/lang/").removeSuffix(";").replace("StrictMath", "Math")
            assertTrue(key, "${owner}_${key.substringAfter('.')}" in j8)
        }
        assertTrue("newKeySet()Ljava/util/Set;" in j8)
        assertEquals(43, OldJava.FUNCTIONS.count { runCatching { Class.forName("dev.akash.cs3engine.java8.Fn$$it") }.isSuccess })
    }

    @Test fun android6() {
        val out = DexBackedDexFile(null, OldJava.rewrite(dex(), 23)!!)
        val types = out.getReferences(ReferenceType.TYPE).map { (it as TypeReference).type }
        assertFalse(types.toString(), types.any { it.startsWith("Ljava/util/function/") || it.startsWith("Ljava/util/Base64") || it.contains("KeySetView") || it == "Ljava/util/PriorityQueue;" })
        val methods = out.getReferences(ReferenceType.METHOD).map { it as MethodReference }
        val java = methods.filter { it.definingClass.startsWith("Ljava/") }.map { "${it.definingClass}.${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" }
        for (sig in OldJava.DEFAULTS.keys) assertFalse(sig, java.any { it.substringAfter(".") == sig })
        assertTrue(methods.any { it.definingClass == "Ldev/akash/cs3engine/java8/PriorityQueue8;" && it.name == "<init>" })
        // Everything called on the stand-ins is there.
        for (m in methods.filter { it.definingClass == "Ldev/akash/cs3engine/java8/J8;" }) {
            assertTrue(m.toString(), "${m.name}(${m.parameterTypes.joinToString("")})${m.returnType}" in j8)
        }
    }

    @Test fun android7() {
        val out = DexBackedDexFile(null, OldJava.rewrite(dex(), 24)!!)
        val types = out.getReferences(ReferenceType.TYPE).map { (it as TypeReference).type }
        assertTrue(types.any { it.startsWith("Ljava/util/function/") })
        assertFalse(types.any { it.startsWith("Ljava/util/Base64") })
        assertTrue(types.contains("Ldev/akash/cs3engine/java8/Base64\$Encoder;"))
    }

    @Test fun android8() {
        assertNull(OldJava.rewrite(dex(), 26))
        assertEquals(fixture, OldJava.prepare(fixture, File("build/tmp/old-java"), 26))
    }

    @Test fun keptUntilItChanges() {
        val dir = File("build/tmp/old-java-test").apply { deleteRecursively() }
        val made = OldJava.prepare(fixture, dir, 23)
        assertTrue(made.name, made.parentFile == dir && made.isFile)
        assertEquals(made, OldJava.prepare(fixture, dir, 23))
        assertEquals(1, dir.listFiles()!!.size)
    }
}
