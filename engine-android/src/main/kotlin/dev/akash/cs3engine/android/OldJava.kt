package dev.akash.cs3engine.android

import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.ReferenceType
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction35c
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction3rc
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction35c
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction3rc
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import com.android.tools.smali.dexlib2.rewriter.DexRewriter
import com.android.tools.smali.dexlib2.rewriter.InstructionRewriter
import com.android.tools.smali.dexlib2.rewriter.Rewriter
import com.android.tools.smali.dexlib2.rewriter.RewriterModule
import com.android.tools.smali.dexlib2.rewriter.Rewriters
import com.android.tools.smali.dexlib2.rewriter.TypeRewriter
import com.android.tools.smali.dexlib2.writer.io.MemoryDataStore
import com.android.tools.smali.dexlib2.writer.pool.DexPool
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * An extension's code made to run on Android before 7.0, or 8.0. Extensions are built for today's Android and call
 * what Java 8 added to Java's own classes (`ConcurrentHashMap.compute`, `Map.getOrDefault`, lambdas as
 * `java.util.function.Function`, `java.util.Base64`), which Android has only from 7.0 (API 24) or 8.0 (26); the app's own
 * code has them through desugaring, but an extension's DEX is loaded as it was downloaded, and on Android 6 it failed
 * with "No virtual method compute(…) in class ConcurrentHashMap" (Eclipsia). Before such an extension loads there, its
 * DEX is rewritten as D8's desugaring would have done: those calls go to the stand-ins in `dev.akash.cs3engine.java8`
 * ([J8][dev.akash.cs3engine.java8.J8]) and those types are renamed to theirs. Nothing is done from 8.0 on, or to an
 * extension that calls none of them.
 */
object OldJava {
    private const val OWN = "Ldev/akash/cs3engine/java8/"
    private const val J8 = "${OWN}J8;"
    private const val KEY_SET_VIEW = "Ljava/util/concurrent/ConcurrentHashMap\$KeySetView;"
    private const val PRIORITY_QUEUE = "Ljava/util/PriorityQueue;"

    /** Whether code on Android [sdk] may need rewriting at all. */
    fun needed(sdk: Int) = sdk < 26

    /** java.util.function's 43 interfaces, which are `Fn`'s. */
    val FUNCTIONS = setOf(
        "BiConsumer", "BiFunction", "BinaryOperator", "BiPredicate", "BooleanSupplier", "Consumer", "DoubleBinaryOperator",
        "DoubleConsumer", "DoubleFunction", "DoublePredicate", "DoubleSupplier", "DoubleToIntFunction", "DoubleToLongFunction",
        "DoubleUnaryOperator", "Function", "IntBinaryOperator", "IntConsumer", "IntFunction", "IntPredicate", "IntSupplier",
        "IntToDoubleFunction", "IntToLongFunction", "IntUnaryOperator", "LongBinaryOperator", "LongConsumer", "LongFunction",
        "LongPredicate", "LongSupplier", "LongToDoubleFunction", "LongToIntFunction", "LongUnaryOperator", "ObjDoubleConsumer",
        "ObjIntConsumer", "ObjLongConsumer", "Predicate", "Supplier", "ToDoubleBiFunction", "ToDoubleFunction",
        "ToIntBiFunction", "ToIntFunction", "ToLongBiFunction", "ToLongFunction", "UnaryOperator",
    )

    /**
     * Default methods of Java's interfaces, by name and descriptor: J8 has each as a static method of the same name
     * that takes the object first, as this type.
     */
    val DEFAULTS = mapOf(
        "getOrDefault(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;" to "Ljava/util/Map;",
        "putIfAbsent(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;" to "Ljava/util/Map;",
        "remove(Ljava/lang/Object;Ljava/lang/Object;)Z" to "Ljava/util/Map;",
        "replace(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;" to "Ljava/util/Map;",
        "replace(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Z" to "Ljava/util/Map;",
        "compute(Ljava/lang/Object;Ljava/util/function/BiFunction;)Ljava/lang/Object;" to "Ljava/util/Map;",
        "computeIfAbsent(Ljava/lang/Object;Ljava/util/function/Function;)Ljava/lang/Object;" to "Ljava/util/Map;",
        "computeIfPresent(Ljava/lang/Object;Ljava/util/function/BiFunction;)Ljava/lang/Object;" to "Ljava/util/Map;",
        "merge(Ljava/lang/Object;Ljava/lang/Object;Ljava/util/function/BiFunction;)Ljava/lang/Object;" to "Ljava/util/Map;",
        "forEach(Ljava/util/function/BiConsumer;)V" to "Ljava/util/Map;",
        "replaceAll(Ljava/util/function/BiFunction;)V" to "Ljava/util/Map;",
        "removeIf(Ljava/util/function/Predicate;)Z" to "Ljava/util/Collection;",
        "forEach(Ljava/util/function/Consumer;)V" to "Ljava/lang/Iterable;",
        "sort(Ljava/util/Comparator;)V" to "Ljava/util/List;",
        "replaceAll(Ljava/util/function/UnaryOperator;)V" to "Ljava/util/List;",
        "forEachRemaining(Ljava/util/function/Consumer;)V" to "Ljava/util/Iterator;",
    )

    /** Static methods by class, name and descriptor, with the Android version that has them: J8's `Class_name`. */
    val STATICS: Map<String, Int> = buildMap {
        fun add(since: Int, owner: String, vararg methods: String) = methods.forEach { put("Ljava/lang/$owner;.$it", since) }
        add(24, "Boolean", "hashCode(Z)I", "logicalAnd(ZZ)Z", "logicalOr(ZZ)Z", "logicalXor(ZZ)Z")
        add(24, "Byte", "hashCode(B)I")
        add(24, "Short", "hashCode(S)I")
        add(24, "Character", "hashCode(C)I")
        add(24, "Integer", "hashCode(I)I", "sum(II)I", "max(II)I", "min(II)I")
        add(24, "Long", "hashCode(J)I", "sum(JJ)J", "max(JJ)J", "min(JJ)J")
        add(24, "Double", "hashCode(D)I", "isFinite(D)Z", "sum(DD)D", "max(DD)D", "min(DD)D")
        add(24, "Float", "hashCode(F)I", "isFinite(F)Z", "sum(FF)F", "max(FF)F", "min(FF)F")
        for (math in listOf("Math", "StrictMath")) add(
            24, math, "floorDiv(II)I", "floorDiv(JJ)J", "floorMod(II)I", "floorMod(JJ)J", "addExact(II)I", "addExact(JJ)J",
            "subtractExact(II)I", "subtractExact(JJ)J", "multiplyExact(II)I", "multiplyExact(JJ)J", "incrementExact(I)I",
            "incrementExact(J)J", "decrementExact(I)I", "decrementExact(J)J", "negateExact(I)I", "negateExact(J)J",
            "toIntExact(J)I", "nextDown(D)D", "nextDown(F)F",
        )
        add(26, "String", "join(Ljava/lang/CharSequence;[Ljava/lang/CharSequence;)Ljava/lang/String;", "join(Ljava/lang/CharSequence;Ljava/lang/Iterable;)Ljava/lang/String;")
        add(
            26, "Integer", "compareUnsigned(II)I", "divideUnsigned(II)I", "remainderUnsigned(II)I", "toUnsignedLong(I)J",
            "toUnsignedString(I)Ljava/lang/String;", "toUnsignedString(II)Ljava/lang/String;",
            "parseUnsignedInt(Ljava/lang/String;)I", "parseUnsignedInt(Ljava/lang/String;I)I",
        )
        add(
            26, "Long", "compareUnsigned(JJ)I", "divideUnsigned(JJ)J", "remainderUnsigned(JJ)J",
            "toUnsignedString(J)Ljava/lang/String;", "toUnsignedString(JI)Ljava/lang/String;",
            "parseUnsignedLong(Ljava/lang/String;)J", "parseUnsignedLong(Ljava/lang/String;I)J",
        )
    }

    /** Where J8 has a static method in place of [ref], with its owner's simple name ("StrictMath" is Math's). */
    private fun staticName(ref: MethodReference) =
        "${ref.definingClass.removePrefix("Ljava/lang/").removeSuffix(";").replace("StrictMath", "Math")}_${ref.name}"

    private fun signature(ref: MethodReference) = "${ref.name}(${ref.parameterTypes.joinToString("")})${ref.returnType}"

    /** An owner Java's default methods may be called on: a class or interface of java.util, or Iterable. */
    private fun javaCollection(type: String) =
        type == "Ljava/lang/Iterable;" || Regex("Ljava/util/(concurrent/)?[A-Za-z]+(\\$[A-Za-z]+)?;").matches(type)

    private class Plan(val sdk: Int, val priorityQueue: Boolean) {
        fun type(t: String): String = when {
            sdk < 24 && t.startsWith("Ljava/util/function/") && t.removePrefix("Ljava/util/function/").removeSuffix(";") in FUNCTIONS ->
                "${OWN}Fn\$" + t.removePrefix("Ljava/util/function/")
            sdk < 24 && t == KEY_SET_VIEW -> "Ljava/util/Set;"
            sdk < 24 && priorityQueue && t == PRIORITY_QUEUE -> "${OWN}PriorityQueue8;"
            sdk < 26 && (t == "Ljava/util/Base64;" || t.startsWith("Ljava/util/Base64$")) -> OWN + t.removePrefix("Ljava/util/")
            else -> t
        }

        /** The call [ref] becomes, as a static method of J8 taking the same registers, or null. */
        fun retarget(ref: MethodReference, opcode: Opcode): MethodReference? {
            val owner = ref.definingClass
            val sig = signature(ref)
            return when (opcode) {
                Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE, Opcode.INVOKE_INTERFACE, Opcode.INVOKE_INTERFACE_RANGE,
                Opcode.INVOKE_SUPER, Opcode.INVOKE_SUPER_RANGE -> {
                    val self = DEFAULTS[sig]?.takeIf { sdk < 24 && javaCollection(owner) } ?: return null
                    ImmutableMethodReference(J8, ref.name, listOf(self) + ref.parameterTypes.map { type(it.toString()) }, type(ref.returnType))
                }
                Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE -> when {
                    owner == "Ljava/util/concurrent/ConcurrentHashMap;" && ref.name == "newKeySet" && sdk < 24 ->
                        ImmutableMethodReference(J8, "newKeySet", ref.parameterTypes, "Ljava/util/Set;")
                    (STATICS["$owner.$sig"] ?: 0) > sdk ->
                        ImmutableMethodReference(J8, staticName(ref), ref.parameterTypes, ref.returnType)
                    else -> null
                }
                else -> null
            }
        }
    }

    /** [dex] rewritten for Android [sdk], or null where nothing in it needs to be. */
    fun rewrite(dex: ByteArray, sdk: Int): ByteArray? {
        if (!needed(sdk)) return null
        val file = DexBackedDexFile(null, dex)
        val methods = file.getReferences(ReferenceType.METHOD).filterIsInstance<MethodReference>()
        val priorityQueue = methods.any { it.definingClass == PRIORITY_QUEUE && it.name == "<init>" && it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/util/Comparator;") }
        val plan = Plan(sdk, priorityQueue)
        val types = file.getReferences(ReferenceType.TYPE).map { (it as TypeReference).type }
        val anyType = types.any { plan.type(it) != it }
        val anyCall = methods.any { ref -> listOf(Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_STATIC).any { plan.retarget(ref, it) != null } }
        if (!anyType && !anyCall) return null

        val rewriter = DexRewriter(object : RewriterModule() {
            override fun getTypeRewriter(rewriters: Rewriters): Rewriter<String> = object : TypeRewriter() {
                override fun rewriteUnwrappedType(value: String) = plan.type(value)
            }

            override fun getInstructionRewriter(rewriters: Rewriters): Rewriter<Instruction> {
                val plain = InstructionRewriter(rewriters)
                return Rewriter { insn ->
                    val ref = (insn as? ReferenceInstruction)?.reference as? MethodReference
                    val target = ref?.let { plan.retarget(it, insn.opcode) }
                    val opcode = insn.opcode
                    when {
                        target != null && insn is Instruction35c -> ImmutableInstruction35c(
                            Opcode.INVOKE_STATIC, insn.registerCount, insn.registerC, insn.registerD, insn.registerE, insn.registerF, insn.registerG, target,
                        )
                        target != null && insn is Instruction3rc -> ImmutableInstruction3rc(Opcode.INVOKE_STATIC_RANGE, insn.startRegister, insn.registerCount, target)
                        // A KeySetView is a Set here: what is called on it is called on an interface.
                        ref?.definingClass == KEY_SET_VIEW && sdk < 24 && (opcode == Opcode.INVOKE_VIRTUAL || opcode == Opcode.INVOKE_VIRTUAL_RANGE) -> {
                            val moved = rewriters.methodReferenceRewriter.rewrite(ref)
                            if (insn is Instruction35c) ImmutableInstruction35c(Opcode.INVOKE_INTERFACE, insn.registerCount, insn.registerC, insn.registerD, insn.registerE, insn.registerF, insn.registerG, moved)
                            else ImmutableInstruction3rc(Opcode.INVOKE_INTERFACE_RANGE, (insn as Instruction3rc).startRegister, insn.registerCount, moved)
                        }
                        else -> plain.rewrite(insn)
                    }
                }
            }
        })
        val out = MemoryDataStore()
        DexPool.writeTo(out, rewriter.dexFileRewriter.rewrite(file))
        return out.data
    }

    /**
     * [plugin] (a .cs3) as a jar of its rewritten DEX for Android [sdk], made once into [dir] and kept there until the
     * plugin changes; [plugin] itself where nothing needed rewriting, or rewriting failed.
     */
    fun prepare(plugin: File, dir: File, sdk: Int): File {
        if (!needed(sdk)) return plugin
        val stem = plugin.nameWithoutExtension + "~"
        // The same plugin may be converted and loaded at once.
        return synchronized(stem.intern()) { made(plugin, dir, sdk, stem) }
    }

    private fun made(plugin: File, dir: File, sdk: Int, stem: String): File {
        val made = File(dir, "$stem${plugin.length()}~${plugin.lastModified()}~$sdk.jar")
        val same = File(dir, made.name.removeSuffix(".jar") + ".same")
        if (made.isFile) return made
        if (same.isFile) return plugin
        dir.mkdirs()
        dir.listFiles()?.filter { it.name.startsWith(stem) }?.forEach { it.delete() }
        return try {
            val dexes = ZipFile(plugin).use { zip ->
                zip.entries().toList().filter { Regex("classes\\d*\\.dex").matches(it.name) }.map { it.name to zip.getInputStream(it).use { s -> s.readBytes() } }
            }
            val rewritten = dexes.map { (name, bytes) -> Triple(name, bytes, rewrite(bytes, sdk)) }
            if (rewritten.all { it.third == null }) {
                same.writeText("")
                plugin
            } else {
                val part = File(dir, made.name + ".part")
                ZipOutputStream(part.outputStream()).use { zip ->
                    for ((name, bytes, changed) in rewritten) {
                        zip.putNextEntry(ZipEntry(name)); zip.write(changed ?: bytes); zip.closeEntry()
                    }
                }
                part.setReadOnly()
                if (!part.renameTo(made)) error("couldn't keep ${made.name}")
                made
            }
        } catch (t: Throwable) {
            System.err.println("OldJava: ${plugin.name} loads as it is: $t")
            plugin
        }
    }
}
