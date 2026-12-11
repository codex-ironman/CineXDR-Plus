package com.cinexdr

import java.io.File
import java.util.zip.ZipFile

/** Where an extension's maker takes tips, from its file; empty where it names no place. */
fun tipIn(path: String): String = runCatching {
    ZipFile(File(path)).use { z ->
        z.entries().asSequence().filter { it.name.endsWith(".dex") && it.size < 60L shl 20 }.firstNotNullOfOrNull { e -> tipLink(z.getInputStream(e).use { it.readBytes() }.toString(Charsets.ISO_8859_1)) }
    }
}.getOrNull().orEmpty()
