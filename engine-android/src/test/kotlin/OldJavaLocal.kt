package dev.akash.cs3engine.android

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** OLD_JAVA=<a .cs3, or a file listing them> writes them rewritten for Android 6 to OLD_JAVA_OUT (by hand, with real extensions). */
class OldJavaLocal {
    @Test fun rewrite() {
        val path = System.getenv("OLD_JAVA"); assumeTrue(path != null)
        val files = File(path!!).let { if (it.extension == "cs3") listOf(it) else it.readLines().filter(String::isNotBlank).map(::File) }
        for (f in files) println("OLD_JAVA ${f.name} -> " + OldJava.prepare(f, File(System.getenv("OLD_JAVA_OUT") ?: "build/tmp/old-java-local"), 23).name)
    }
}
