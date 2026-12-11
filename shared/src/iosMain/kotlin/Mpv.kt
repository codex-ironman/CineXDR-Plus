@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
package com.cinexdr

import cnames.structs.mpv_handle
import cnames.structs.mpv_render_context
import com.cinexdr.mpv.*
import kotlinx.cinterop.*
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import platform.AVFoundation.*
import platform.CoreFoundation.*
import platform.CoreMedia.*
import platform.CoreVideo.*
import platform.Foundation.*
import platform.UIKit.UIView

private class OnPicture(val f: () -> Unit)

/** OpenGL ES, for mpv to find its calls in. */
private val gles = platform.posix.dlopen("/System/Library/Frameworks/OpenGLES.framework/OpenGLES", platform.posix.RTLD_LAZY)

/**
 * [shown]: its pictures go to the system's [layer]; otherwise each is handed back, as the small ones of other moments are.
 * Shown, they are made on the graphics chip: VideoToolbox's pictures turned into colours and sized there, into the layer's own buffers.
 * Made on the processor instead, every picture was copied out, turned and sized by it, and a phone grew hot as it played.
 * iOS ends an app that draws with OpenGL ES out of sight, so there (in the small window over other apps) they are made on the processor as before.
 */
internal class IosMpv private constructor(private val h: CPointer<mpv_handle>, private val shown: Boolean) : MpvCore {
    companion object { fun make(shown: Boolean = true): IosMpv? = mpv_create()?.let { IosMpv(it, shown) } }
    override fun option(name: String, value: String) { mpv_set_option_string(h, name, value) }
    override fun get(name: String): String? { val p = mpv_get_property_string(h, name) ?: return null; return try { p.toKString() } finally { mpv_free(p) } }
    override fun set(name: String, value: String) { mpv_set_property_string(h, name, value) }
    override fun command(vararg a: String): Int = memScoped { val all = allocArray<CPointerVar<ByteVar>>(a.size + 1); a.forEachIndexed { i, s -> all[i] = (if (a[0] == "loadfile" && i == 1) hereNow(s) else s).cstr.getPointer(this) }; all[a.size] = null; mpv_command(h, all.reinterpret()) }
    private var render: CPointer<mpv_render_context>? = null
    private var told: StableRef<OnPicture>? = null
    private var gl: platform.EAGL.EAGLContext? = if (shown) platform.EAGL.EAGLContext(platform.EAGL.kEAGLRenderingAPIOpenGLES3) else null
    /** Whether pictures are made on the graphics chip now; the app on the screen, so that they may be. Both change only with [use] held. */
    @kotlin.concurrent.Volatile private var onChip = false
    private var front = platform.UIKit.UIApplication.sharedApplication.applicationState != platform.UIKit.UIApplicationState.UIApplicationStateBackground
    /** Held by whatever speaks to the render context: the thread that draws, and the app's own as it goes out of sight and comes back. */
    private val use = NSRecursiveLock()
    private inline fun <T> held(f: () -> T): T { use.lock(); try { return f() } finally { use.unlock() } }
    override val hwdec get() = if (onChip) "videotoolbox" else "auto-copy"

    private fun make(chip: Boolean): Boolean = memScoped {
        val out = alloc<CPointerVar<mpv_render_context>>()
        val p = allocArray<mpv_render_param>(3)
        p[0].type = MPV_RENDER_PARAM_API_TYPE; p[0].data = (if (chip) MPV_RENDER_API_TYPE_OPENGL else "sw").cstr.getPointer(this)
        if (chip) {
            val init = alloc<mpv_opengl_init_params>(); init.get_proc_address = staticCFunction { _, name -> platform.posix.dlsym(gles, name?.toKString() ?: "") }; init.get_proc_address_ctx = null
            p[1].type = MPV_RENDER_PARAM_OPENGL_INIT_PARAMS; p[1].data = init.ptr; p[2].type = MPV_RENDER_PARAM_INVALID
            platform.EAGL.EAGLContext.setCurrentContext(gl)
        } else p[1].type = MPV_RENDER_PARAM_INVALID
        val ok = mpv_render_context_create(out.ptr, h, p) == 0
        if (chip) platform.EAGL.EAGLContext.setCurrentContext(null)
        if (!ok) return false
        render = out.value; onChip = chip
        mpv_render_context_set_update_callback(out.value, staticCFunction { d -> d!!.asStableRef<OnPicture>().get().f() }, told!!.asCPointer())
        true
    }
    /** Let go of the render context, and what the graphics chip kept for it. */
    private fun drop() {
        val r = render ?: return
        if (onChip) platform.EAGL.EAGLContext.setCurrentContext(gl)
        mpv_render_context_set_update_callback(r, null, null); mpv_render_context_free(r); render = null
        if (onChip) {
            if (fbo != 0u) memScoped { val f = alloc<UIntVar>(); f.value = fbo; platform.gles3.glDeleteFramebuffers(1, f.ptr) }; fbo = 0u
            textures?.let { CFRelease(it) }; textures = null
            platform.EAGL.EAGLContext.setCurrentContext(null)
        }
        onChip = false
    }
    /** To the graphics chip or away from it, as the player goes on: a render context let go takes the video with it, which is asked back. */
    private fun turnTo(chip: Boolean) = held { front = chip; moveTo(chip) }
    private fun moveTo(chip: Boolean) {
        if (render == null || gl == null || onChip == chip) return
        val vid = get("vid"); val decoding = get("hwdec")
        if (decoding != null && decoding != "no") set("hwdec", if (chip) "videotoolbox" else "auto-copy")
        drop()
        if (!make(chip)) { if (chip) { gl = null; make(false) } }
        if (vid != null && vid != "no") set("vid", vid)
    }
    private val watching = if (gl == null) emptyList() else listOf(
        // Out of sight: OpenGL ES may still be spoken to until this returns, and never after.
        NSNotificationCenter.defaultCenter.addObserverForName(platform.UIKit.UIApplicationDidEnterBackgroundNotification, null, null) { turnTo(false) },
        NSNotificationCenter.defaultCenter.addObserverForName(platform.UIKit.UIApplicationDidBecomeActiveNotification, null, null) { turnTo(true) },
    )

    override fun start(onPicture: () -> Unit): Boolean = held {
        mpv_initialize(h); mpv_hook_add(h, 0u, "on_preloaded", 50)
        told = StableRef.create(OnPicture(onPicture))
        if (gl != null && front && make(true)) { if (get("hwdec").let { it != null && it != "no" }) set("hwdec", "videotoolbox"); return@held true }
        gl = null
        make(false)
    }
    override fun wait(seconds: Double): MpvCore.Heard {
        val e = mpv_wait_event(h, seconds)!!.pointed; val id = e.event_id.toInt()
        return when (id) {
            7 -> e.data!!.reinterpret<mpv_event_end_file>().pointed.let { MpvCore.Heard(id, it.reason.toInt(), it.error) }
            25 -> MpvCore.Heard(id, hook = e.data!!.reinterpret<mpv_event_hook>().pointed.id.toLong())
            else -> MpvCore.Heard(id)
        }
    }
    override fun startSound() { mpv_initialize(h) }
    override fun wakeup() = mpv_wakeup(h)
    override fun goOn(hook: Long) { mpv_hook_continue(h, hook.toULong()) }
    override fun fresh() = held { render?.let { mpv_render_context_update(it) and 1uL != 0uL } ?: false }
    /** Where the system shows them: pictures go to it as they are, past the app's own drawing. */
    val layer = AVSampleBufferDisplayLayer().apply { videoGravity = AVLayerVideoGravityResizeAspect }
    fun stretch(on: Boolean) { layer.videoGravity = if (on) AVLayerVideoGravityResize else AVLayerVideoGravityResizeAspect }
    private var pool: CVPixelBufferPoolRef? = null; private var bw = 0; private var bh = 0
    private fun clear() { pool?.let { CVPixelBufferPoolRelease(it) }; pool = null }
    private fun pool(w: Int, h: Int): CVPixelBufferPoolRef? {
        if (bw == w && bh == h && pool != null) return pool
        clear(); bw = w; bh = h
        return memScoped {
            val about = CFBridgingRetain(mapOf<Any?, Any?>(
                CFBridgingRelease(CFRetain(kCVPixelBufferPixelFormatTypeKey)) to NSNumber(unsignedInt = kCVPixelFormatType_32BGRA), CFBridgingRelease(CFRetain(kCVPixelBufferWidthKey)) to NSNumber(int = w), CFBridgingRelease(CFRetain(kCVPixelBufferHeightKey)) to NSNumber(int = h),
                CFBridgingRelease(CFRetain(kCVPixelBufferIOSurfacePropertiesKey)) to emptyMap<Any?, Any?>(), CFBridgingRelease(CFRetain(kCVPixelBufferMetalCompatibilityKey)) to NSNumber(bool = true),
                CFBridgingRelease(CFRetain(kCVPixelBufferOpenGLESCompatibilityKey)) to NSNumber(bool = true),
                CFBridgingRelease(CFRetain(kCVPixelBufferOpenGLESTextureCacheCompatibilityKey)) to NSNumber(bool = true),
            ))
            val out = alloc<CVPixelBufferPoolRefVar>()
            @Suppress("UNCHECKED_CAST") CVPixelBufferPoolCreate(null, null, about as CFDictionaryRef?, out.ptr); CFRelease(about)
            pool = out.value; pool
        }
    }
    /** The graphics chip couldn't draw into the layer's buffers: the processor does, from then on. */
    private var broke = false
    override fun picture(w: Int, h: Int): org.jetbrains.skia.Image? = held {
        if (render == null) null else if (!shown) small(w, h) else if (onChip) chip(w, h).also { if (broke) { moveTo(false); gl = null } } else toLayer(w, h)
    }
    /** Into memory of its own, and from there a picture Skia keeps a copy of. */
    private fun small(w: Int, h: Int): org.jetbrains.skia.Image? = memScoped {
        val line = w * 4
        val bytes = ByteArray(line * h)
        val size = allocArray<IntVar>(2); size[0] = w; size[1] = h
        val stride = alloc<ULongVar>(); stride.value = line.toULong(); val block = alloc<IntVar>(); block.value = 0
        bytes.usePinned { pin ->
            val p = allocArray<mpv_render_param>(6)
            fun put(i: Int, t: UInt, d: CPointer<*>?) { p[i].type = t; p[i].data = d?.reinterpret() }
            put(0, MPV_RENDER_PARAM_SW_SIZE, size); put(1, MPV_RENDER_PARAM_SW_FORMAT, "bgr0".cstr.getPointer(this)); put(2, MPV_RENDER_PARAM_SW_STRIDE, stride.ptr); put(3, MPV_RENDER_PARAM_SW_POINTER, pin.addressOf(0)); put(4, MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME, block.ptr); put(5, MPV_RENDER_PARAM_INVALID, null)
            if (mpv_render_context_render(render, p) < 0) return null
        }
        org.jetbrains.skia.Image.makeRaster(org.jetbrains.skia.ImageInfo(w, h, org.jetbrains.skia.ColorType.BGRA_8888, org.jetbrains.skia.ColorAlphaType.OPAQUE), bytes, line)
    }
    private fun toLayer(w: Int, h: Int): org.jetbrains.skia.Image? = memScoped {
        val from = pool(w, h) ?: return null
        val made = alloc<CVPixelBufferRefVar>(); if (CVPixelBufferPoolCreatePixelBuffer(null, from, made.ptr) != kCVReturnSuccess) return null
        val b = made.value ?: return null
        CVPixelBufferLockBaseAddress(b, 0uL)
        val size = allocArray<IntVar>(2); size[0] = w; size[1] = h
        val stride = alloc<ULongVar>(); stride.value = CVPixelBufferGetBytesPerRow(b); val block = alloc<IntVar>(); block.value = 0
        val p = allocArray<mpv_render_param>(6)
        fun put(i: Int, t: UInt, d: CPointer<*>?) { p[i].type = t; p[i].data = d?.reinterpret() }
        put(0, MPV_RENDER_PARAM_SW_SIZE, size); put(1, MPV_RENDER_PARAM_SW_FORMAT, "bgr0".cstr.getPointer(this)); put(2, MPV_RENDER_PARAM_SW_STRIDE, stride.ptr); put(3, MPV_RENDER_PARAM_SW_POINTER, CVPixelBufferGetBaseAddress(b)); put(4, MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME, block.ptr); put(5, MPV_RENDER_PARAM_INVALID, null)
        val ok = mpv_render_context_render(render, p) >= 0
        CVPixelBufferUnlockBaseAddress(b, 0uL)
        if (ok) show(b)
        CVPixelBufferRelease(b)
        null
    }
    private var textures: CVOpenGLESTextureCacheRef? = null
    private var fbo = 0u
    /** On the graphics chip, into a buffer of the layer's that OpenGL ES draws into as a texture. */
    private fun chip(w: Int, h: Int): org.jetbrains.skia.Image? = memScoped {
        platform.EAGL.EAGLContext.setCurrentContext(gl)
        try {
            if (textures == null) { val c = alloc<CVOpenGLESTextureCacheRefVar>(); if (CVOpenGLESTextureCacheCreate(null, null, gl?.objcPtr()?.let { interpretObjCPointer<objcnames.classes.EAGLContext>(it) }, null, c.ptr) != kCVReturnSuccess) return null; textures = c.value }
            if (fbo == 0u) { val f = alloc<UIntVar>(); platform.gles3.glGenFramebuffers(1, f.ptr); fbo = f.value }
            val from = pool(w, h) ?: return null
            val made = alloc<CVPixelBufferRefVar>(); if (CVPixelBufferPoolCreatePixelBuffer(null, from, made.ptr) != kCVReturnSuccess) return null
            val b = made.value ?: return null
            try {
                val tex = alloc<CVOpenGLESTextureRefVar>()
                if (CVOpenGLESTextureCacheCreateTextureFromImage(null, textures, b, null, platform.gles3.GL_TEXTURE_2D.toUInt(), platform.gles3.GL_RGBA, w, h, 0x80E1u /* GL_BGRA */, platform.gles3.GL_UNSIGNED_BYTE.toUInt(), 0uL, tex.ptr) != kCVReturnSuccess) { broke = true; return null }
                val t = tex.value ?: return null
                platform.gles3.glBindFramebuffer(platform.gles3.GL_FRAMEBUFFER.toUInt(), fbo)
                platform.gles3.glFramebufferTexture2D(platform.gles3.GL_FRAMEBUFFER.toUInt(), platform.gles3.GL_COLOR_ATTACHMENT0.toUInt(), CVOpenGLESTextureGetTarget(t), CVOpenGLESTextureGetName(t), 0)
                val target = alloc<mpv_opengl_fbo>(); target.fbo = fbo.toInt(); target.w = w; target.h = h; target.internal_format = 0
                val flip = alloc<IntVar>(); flip.value = 0; val block = alloc<IntVar>(); block.value = 0
                val p = allocArray<mpv_render_param>(4)
                fun put(i: Int, k: UInt, d: CPointer<*>?) { p[i].type = k; p[i].data = d?.reinterpret() }
                put(0, MPV_RENDER_PARAM_OPENGL_FBO, target.ptr); put(1, MPV_RENDER_PARAM_FLIP_Y, flip.ptr); put(2, MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME, block.ptr); put(3, MPV_RENDER_PARAM_INVALID, null)
                val ok = mpv_render_context_render(render, p) >= 0
                // Drawn to the end before the layer reads it.
                platform.gles3.glFinish()
                platform.gles3.glBindFramebuffer(platform.gles3.GL_FRAMEBUFFER.toUInt(), 0u)
                CFRelease(t); CVOpenGLESTextureCacheFlush(textures, 0uL)
                if (ok) show(b)
            } finally { CVPixelBufferRelease(b) }
            null
        } finally { platform.EAGL.EAGLContext.setCurrentContext(null) }
    }
    private fun MemScope.show(b: CVPixelBufferRef) {
        val about = alloc<CMVideoFormatDescriptionRefVar>(); if (CMVideoFormatDescriptionCreateForImageBuffer(null, b, about.ptr) != 0) return
        val timing = alloc<CMSampleTimingInfo>()
        CMTimeMake(0, 0).place(timing.duration.ptr); CMTimeMake(0, 0).place(timing.decodeTimeStamp.ptr); (layer.controlTimebase?.let { CMTimebaseGetTime(it) } ?: CMClockGetTime(CMClockGetHostTimeClock())).place(timing.presentationTimeStamp.ptr)
        val out = alloc<CMSampleBufferRefVar>()
        if (CMSampleBufferCreateReadyWithImageBuffer(null, b, about.value, timing.ptr, out.ptr) == 0) out.value?.let { s ->
            // Now: mpv has waited for its time.
            CMSampleBufferGetSampleAttachmentsArray(s, true)?.let { a -> CFDictionarySetValue(CFArrayGetValueAtIndex(a, 0)?.reinterpret(), kCMSampleAttachmentKey_DisplayImmediately, kCFBooleanTrue) }
            if (layer.status == AVQueuedSampleBufferRenderingStatusFailed) layer.flush()
            layer.enqueueSampleBuffer(s); CFRelease(s)
        }
        about.value?.let { CFRelease(it) }
    }
    override fun stopPictures() { watching.forEach { NSNotificationCenter.defaultCenter.removeObserver(it) }; held { drop(); told?.dispose(); told = null; clear() } }
    override fun end() { mpv_terminate_destroy(h) }
}

/** The layer, as large as its place. */
internal class VideoView(private val video: AVSampleBufferDisplayLayer) : UIView(platform.CoreGraphics.CGRectZero.readValue()) {
    init { layer.addSublayer(video); userInteractionEnabled = false; backgroundColor = platform.UIKit.UIColor.blackColor }
    override fun layoutSubviews() { super.layoutSubviews(); platform.QuartzCore.CATransaction.begin(); platform.QuartzCore.CATransaction.setDisableActions(true); video.frame = bounds; platform.QuartzCore.CATransaction.commit() }
}

internal class IosHost(private val cache: Path) : MpvHost {
    private val files = FileSystem.SYSTEM
    override val agent get() = AGENT
    override val buffer get() = 96
    override val plain get() = "Helvetica Neue"
    /** mpv's "fast" profile: colours turned and pictures sized the cheapest way, on the graphics chip and on the processor (sws), for a phone's battery. */
    override val options get() = mapOf("ao" to "audiounit", "profile" to "fast")
    override fun now() = (NSDate().timeIntervalSince1970 * 1000).toLong()
    override suspend fun load(url: String, headers: Map<String, String>, most: Int): Pair<String, ByteArray>? = try { val g = Net.ask(Net.request(url, headers, seconds = 20.0)); if (g.code in 200..299) g.url to g.data.toBytes().let { if (it.size > most) it.copyOf(most) else it } else null } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { null }
    override suspend fun status(url: String, headers: Map<String, String>): Int = try { Net.ask(Net.request(url, headers + ("Range" to "bytes=0-0"), seconds = 15.0)).code } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { 0 }
    override fun resolve(base: String, url: String) = NSURL.URLWithString(url, relativeToURL = NSURL.URLWithString(base))?.absoluteString
    override fun keep(name: String, text: String): String { files.createDirectories(cache); val f = cache / name; files.write(f) { writeUtf8(text) }; return f.toString() }
    override fun path(url: String) = hereNow(NSURL.URLWithString(url)?.path ?: url.removePrefix("file://"))
    override fun local(url: String): ByteArray = NSFileManager.defaultManager.contentsAtPath(path(url))?.toBytes() ?: ByteArray(0)
    override fun text(bytes: ByteArray, encoding: String?) = textOf(bytes, encoding)
    override fun language(code: String) = NSLocale("en").localizedStringForLanguageCode(code).orEmpty()
}

/** A subtitle file as text; [encoding] for one that isn't in UTF-8, where the person set it. */
fun textOf(b: ByteArray, encoding: String?): String {
    fun by(name: String) = CFStringConvertIANACharSetNameToEncoding(CFBridgingRetain(name as NSString)?.reinterpret()).takeIf { it != kCFStringEncodingInvalidId }?.let { NSString.create(b.data(), CFStringConvertEncodingToNSStringEncoding(it))?.toString() }
    return when {
        b.size > 2 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte() -> b.decodeToString(3)
        b.size > 1 && (b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() || b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) -> by("utf-16").orEmpty().removePrefix("﻿")
        else -> runCatching { b.decodeToString(throwOnInvalidSequence = true) }.getOrNull() ?: encoding?.let(::by) ?: by("gb18030") ?: by("windows-1252") ?: b.decodeToString()
    }
}

actual class Signal { private val c = NSCondition(); private var on = false; actual fun wake() { c.lock(); on = true; c.signal(); c.unlock() }; actual fun await() { c.lock(); while (!on) c.wait(); on = false; c.unlock() } }
actual fun inThread(name: String, f: () -> Unit): Running {
    val over = NSCondition(); var done = false
    val t = NSThread { f(); over.lock(); done = true; over.broadcast(); over.unlock() }
    t.name = name; t.stackSize = 2uL shl 20; t.start()
    return object : Running { override fun join(ms: Long) { val end = NSDate.dateWithTimeIntervalSinceNow(ms / 1000.0); over.lock(); while (!done && over.waitUntilDate(end)) {}; over.unlock() } }
}
