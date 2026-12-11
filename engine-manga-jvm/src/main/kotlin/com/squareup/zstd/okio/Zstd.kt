// Stands in for zstd-kmp's, whose decoder is native code an iPhone's Java can't load: aircompressor's, in Java.
@file:JvmName("OkioZstd")
package com.squareup.zstd.okio

import io.airlift.compress.zstd.ZstdInputStream
import io.airlift.compress.zstd.ZstdOutputStream
import okio.sink
import okio.Sink
import okio.Source
import okio.buffer
import okio.source

fun Source.zstdDecompress(): Source = ZstdInputStream(buffer().inputStream()).source()

fun Sink.zstdCompress(): Sink = ZstdOutputStream(buffer().outputStream()).sink()

val emptyByteArray = ByteArray(0)
