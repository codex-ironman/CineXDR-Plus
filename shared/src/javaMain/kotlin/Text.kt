package com.cinexdr

/** A subtitle file as text; [encoding] for one that isn't in UTF-8, where the person set it. */
fun readText(b: ByteArray, encoding: String?): String = when {
    b.size > 2 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte() -> String(b, 3, b.size - 3, Charsets.UTF_8)
    b.size > 1 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() -> String(b, 2, b.size - 2, Charsets.UTF_16LE)
    b.size > 1 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() -> String(b, 2, b.size - 2, Charsets.UTF_16BE)
    else -> runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(b)).toString() }.getOrElse {
        encoding?.let { e -> runCatching { String(b, java.nio.charset.Charset.forName(e)) }.getOrNull() }?.let { return it }
        // Chinese files from before UTF-8, or else western ones.
        runCatching { java.nio.charset.Charset.forName("GB18030").newDecoder().decode(java.nio.ByteBuffer.wrap(b)).toString() }.getOrElse { String(b, java.nio.charset.Charset.forName("windows-1252")) }
    }
}
