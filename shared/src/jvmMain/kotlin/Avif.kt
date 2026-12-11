package com.cinexdr

import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.decode.ImageSource
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.size.Dimension
import com.sun.jna.Memory
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.Structure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Pictures in AVIF, which what draws here can't read: the player can. */
class AvifDecoder private constructor(private val source: ImageSource, private val options: Options) : Decoder {
    override suspend fun decode(): DecodeResult = withContext(Dispatchers.IO) {
        val file = File.createTempFile("picture", ".avif")
        try {
            file.writeBytes(source.source().readByteArray())
            fun px(d: Dimension) = (d as? Dimension.Pixels)?.px
            val bitmap = (ApplePictures.read(file.readBytes(), px(options.size.width), px(options.size.height)) ?: AvifPlayer.read(file.path, px(options.size.width), px(options.size.height))) ?: error("This picture can't be read")
            DecodeResult(bitmap.asImage(), true)
        } finally { file.delete() }
    }
    class Factory : Decoder.Factory {
        override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? = if (isAvif(result.source.source().peek())) AvifDecoder(result.source, options) else null
        private fun isAvif(s: okio.BufferedSource): Boolean = runCatching { s.request(12) && s.readByteArray(12).let { String(it, 4, 4, Charsets.ISO_8859_1) == "ftyp" && String(it, 8, 4, Charsets.ISO_8859_1) in setOf("avif", "avis", "mif1") } }.getOrDefault(false)
    }
}

private fun fill(iw: Int, ih: Int, w: Int?, h: Int?): Pair<Int, Int> {
    val k = minOf(1f, maxOf(w?.let { it.toFloat() / iw } ?: 0f, h?.let { it.toFloat() / ih } ?: 0f).let { if (it == 0f) 1f else it })
    return (iw * k).toInt().coerceAtLeast(2) to (ih * k).toInt().coerceAtLeast(2)
}

/** A Mac's own reading of pictures, from macOS 13 for these. */
private object ApplePictures {
    @Structure.FieldOrder("x", "y", "w", "h") class Rect(@JvmField var x: Double = 0.0, @JvmField var y: Double = 0.0, @JvmField var w: Double = 0.0, @JvmField var h: Double = 0.0) : Structure(), Structure.ByValue
    private fun lib(n: String) = NativeLibrary.getInstance("/System/Library/Frameworks/$n.framework/$n")
    private val mac = System.getProperty("streamlah.noapple") == null && System.getProperty("os.name").startsWith("Mac")
    private val cf by lazy { lib("CoreFoundation") }; private val cg by lazy { lib("CoreGraphics") }; private val io by lazy { lib("ImageIO") }
    private fun ptr(l: NativeLibrary, f: String, vararg a: Any?): Pointer? = l.getFunction(f).invoke(Pointer::class.java, a) as Pointer?
    private fun long(l: NativeLibrary, f: String, vararg a: Any?): Long = l.getFunction(f).invokeLong(a)
    private fun run(l: NativeLibrary, f: String, vararg a: Any?) = l.getFunction(f).invokeVoid(a)
    fun read(bytes: ByteArray, w: Int?, h: Int?): org.jetbrains.skia.Bitmap? = if (!mac) null else runCatching {
        val data = ptr(cf, "CFDataCreate", null, bytes, bytes.size.toLong()) ?: return null
        val from = ptr(io, "CGImageSourceCreateWithData", data, null); run(cf, "CFRelease", data); if (from == null) return null
        val image = ptr(io, "CGImageSourceCreateImageAtIndex", from, 0L, null); run(cf, "CFRelease", from); if (image == null) return null
        try {
            val (pw, ph) = fill(long(cg, "CGImageGetWidth", image).toInt(), long(cg, "CGImageGetHeight", image).toInt(), w, h)
            val pixels = Memory(pw * ph * 4L).apply { clear() }
            val space = ptr(cg, "CGColorSpaceCreateDeviceRGB"); val c = ptr(cg, "CGBitmapContextCreate", pixels, pw.toLong(), ph.toLong(), 8L, pw * 4L, space, 1); run(cf, "CFRelease", space)
            if (c == null) return null
            run(cg, "CGContextSetInterpolationQuality", c, 3); run(cg, "CGContextDrawImage", c, Rect(0.0, 0.0, pw.toDouble(), ph.toDouble()), image); run(cf, "CFRelease", c)
            org.jetbrains.skia.Bitmap().apply { installPixels(org.jetbrains.skia.ImageInfo(pw, ph, org.jetbrains.skia.ColorType.RGBA_8888, org.jetbrains.skia.ColorAlphaType.PREMUL), pixels.getByteArray(0, pw * ph * 4), pw * 4); setImmutable() }
        } finally { run(cf, "CFRelease", image) }
    }.getOrNull()
}

/** One of its own, kept: it plays nothing but such files, one at a time. */
private object AvifPlayer {
    private val turn = Mutex()
    private val mpv: MpvCore? by lazy {
        JvmMpv.make()?.also { m ->
            for ((k, v) in listOf("config" to "no", "terminal" to "no", "vo" to "libmpv", "ao" to "null", "audio" to "no", "sid" to "no", "osd-level" to "0", "ytdl" to "no", "load-scripts" to "no", "idle" to "yes", "pause" to "yes", "keep-open" to "yes", "image-display-duration" to "inf", "hwdec" to "no", "network-timeout" to "5", "input-default-bindings" to "no", "autoload-files" to "no")) m.option(k, v)
        }?.takeIf { it.start {} }
    }
    /** As large as [w] by [h] needs, filled; its own size where they aren't told. */
    suspend fun read(path: String, w: Int?, h: Int?): org.jetbrains.skia.Bitmap? = turn.withLock {
        val m = mpv ?: return null
        if (m.command("loadfile", path, "replace") < 0) return null
        var begun = false; var ready = false
        val end = System.currentTimeMillis() + 2500
        // Its picture is asked for as soon as there is one: it isn't said to be shown before that.
        while (!ready && System.currentTimeMillis() < end) {
            val e = m.wait(.01)
            when (e.id) { 25 -> m.goOn(e.hook); 6 -> begun = true; 7 -> if (begun && e.reason == 4) return null }
            if (begun && m.fresh() && m.get("video-params/dw") != null) ready = true
        }
        if (!ready) return null
        val iw = m.get("video-params/dw")?.toIntOrNull() ?: return null; val ih = m.get("video-params/dh")?.toIntOrNull() ?: return null
        val (pw, ph) = fill(iw, ih, w, h)
        val image = m.picture(pw, ph) ?: return null
        // Its own copy: what it is drawn in is used again.
        val out = org.jetbrains.skia.Bitmap().apply { allocPixels(org.jetbrains.skia.ImageInfo(pw, ph, org.jetbrains.skia.ColorType.BGRA_8888, org.jetbrains.skia.ColorAlphaType.OPAQUE)) }
        val ok = image.readPixels(out); image.close()
        if (!ok) null else out.also { it.setImmutable() }
    }
}
