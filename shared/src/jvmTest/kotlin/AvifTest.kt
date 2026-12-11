package com.cinexdr

import coil3.ImageLoader
import coil3.PlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

class AvifTest {
    /** AVIF=<file>[,<file>]: read, as large as asked for, several at once. */
    @Test fun reads() = runBlocking<Unit> {
        val files = (System.getenv("AVIF") ?: return@runBlocking).split(',')
        System.setProperty("streamlah.native", File("../desktopApp/native/macos").canonicalPath)
        System.getenv("NOAPPLE")?.let { System.setProperty("streamlah.noapple", it) }
        val l = ImageLoader.Builder(PlatformContext.INSTANCE).components { add(AvifDecoder.Factory()) }.build()
        withContext(Dispatchers.Default) { files.mapIndexed { i, f -> async {
            for (n in 0..2) {
                val t = System.currentTimeMillis()
                val r = l.execute(ImageRequest.Builder(PlatformContext.INSTANCE).data(File(f)).size(300, 450).scale(coil3.size.Scale.FILL).memoryCachePolicy(coil3.request.CachePolicy.DISABLED).build())
                println("AVIF $f ${(r as? SuccessResult)?.image?.let { "${it.width}x${it.height}" } ?: (r as coil3.request.ErrorResult).throwable} ${System.currentTimeMillis() - t} ms")
                (r as? SuccessResult)?.image?.toBitmap()?.let { b -> File("/tmp/looks/avif$i.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(b).encodeToData()!!.bytes) }
            }
        } }.awaitAll() }
        delay(300)
    }
}
