package com.cinexdr

import com.sun.jna.*

actual fun sleepMs(ms: Long) = Thread.sleep(ms)
actual fun nowMs(): Long = System.currentTimeMillis()

/** A computer's controls for music: a Mac's Now Playing and its keys, Windows' media keys; none on Linux yet. */
internal fun desktopControls(): SystemControls? = made

/** One for the whole app: the system has one Now Playing, and its commands one target. */
private val made: SystemControls? by lazy {
    val os = System.getProperty("os.name").lowercase()
    runCatching { when { "mac" in os -> MacControls(); "win" in os -> WindowsKeys(); else -> null } }.onFailure { System.err.println("music controls: $it") }.getOrNull()
}

/** The Objective-C runtime's own functions. */
internal interface ObjC : Library {
    fun objc_getClass(name: String): Pointer?
    fun sel_registerName(name: String): Pointer
    fun objc_allocateClassPair(superclass: Pointer, name: String, extra: Long): Pointer?
    fun objc_registerClassPair(cls: Pointer)
    fun class_addMethod(cls: Pointer, sel: Pointer, imp: Callback, types: String): Boolean
}

/** A handler of a remote command: told the command's event, answers MPRemoteCommandHandlerStatus (0 is done). */
internal interface Handler : Callback { fun invoke(self: Pointer?, sel: Pointer?, event: Pointer?): Long }

/**
 * A Mac's Now Playing (Control Centre, the menu bar, the keyboard's play and skip keys, AirPods): MediaPlayer's
 * MPNowPlayingInfoCenter is told what plays and MPRemoteCommandCenter's commands are heard, through the runtime as
 * the app is Java. The picture of the album isn't shown there yet.
 */
internal class MacControls : SystemControls {
    override var onRemote: ((Remote) -> Unit)? = null
    private val objc = Native.load("objc", ObjC::class.java)
    private val send = com.sun.jna.Function.getFunction("objc", "objc_msgSend")
    private val media = NativeLibrary.getInstance("/System/Library/Frameworks/MediaPlayer.framework/MediaPlayer")
    private val keep = ArrayList<Any>()
    private val pending = ArrayList<Triple<String, String, Pointer?>>()

    private fun cls(n: String) = objc.objc_getClass(n) ?: error("no $n")
    private fun sel(n: String) = objc.sel_registerName(n)
    private fun msg(o: Pointer?, s: String, vararg a: Any?): Pointer? = send.invokePointer(arrayOf(o, sel(s), *a))
    private fun msgVoid(o: Pointer?, s: String, vararg a: Any?) { send.invokeVoid(arrayOf(o, sel(s), *a)) }
    private fun string(s: String) = msg(cls("NSString"), "stringWithUTF8String:", s)
    private fun number(d: Double) = msg(cls("NSNumber"), "numberWithDouble:", d)
    private fun key(n: String): Pointer = media.getGlobalVariableAddress(n).getPointer(0)

    init {
        // A target of our own, a method for each command.
        val target = objc.objc_allocateClassPair(cls("NSObject"), "CineXDRRemote", 0) ?: cls("CineXDRRemote")
        val center = msg(cls("MPRemoteCommandCenter"), "sharedCommandCenter")
        fun on(command: String, method: String, r: (Pointer?) -> Remote?) {
            val h = object : Handler { override fun invoke(self: Pointer?, sel: Pointer?, event: Pointer?): Long { r(event)?.let { x -> onRemote?.invoke(x) }; return 0 } }
            keep += h
            objc.class_addMethod(target, sel(method), h, "q@:@")
            pending += Triple(command, method, center)
        }
        on("playCommand", "play:") { Remote.Play }; on("pauseCommand", "pause:") { Remote.Pause }; on("togglePlayPauseCommand", "toggle:") { Remote.Toggle }
        on("nextTrackCommand", "next:") { Remote.Next }; on("previousTrackCommand", "previous:") { Remote.Previous }; on("stopCommand", "stop:") { Remote.Stop }
        on("changePlaybackPositionCommand", "seek:") { e -> e?.let { Remote.SeekTo((send.invokeDouble(arrayOf(it, sel("positionTime"))) * 1000).toLong()) } }
        objc.objc_registerClassPair(target)
        val me = msg(msg(target, "alloc"), "init")
        for ((command, method, c) in pending) { val cmd = msg(c, command); msgVoid(cmd, "setEnabled:", true); msg(cmd, "addTarget:action:", me, sel(method)) }
    }
    override fun show(n: NowPlaying?) {
        val center = msg(cls("MPNowPlayingInfoCenter"), "defaultCenter")
        if (n == null) { msgVoid(center, "setNowPlayingInfo:", null as Pointer?); msgVoid(center, "setPlaybackState:", 3L); return }
        val d = msg(cls("NSMutableDictionary"), "dictionary")
        fun put(k: String, v: Pointer?) { if (v != null) msgVoid(d, "setObject:forKey:", v, key(k)) }
        put("MPMediaItemPropertyTitle", string(n.title))
        n.artist?.let { put("MPMediaItemPropertyArtist", string(it)) }
        n.album?.let { put("MPMediaItemPropertyAlbumTitle", string(it)) }
        if (!n.live && n.durationMs > 0) put("MPMediaItemPropertyPlaybackDuration", number(n.durationMs / 1000.0))
        put("MPNowPlayingInfoPropertyElapsedPlaybackTime", number(n.positionMs / 1000.0))
        put("MPNowPlayingInfoPropertyPlaybackRate", number(if (n.playing) 1.0 else 0.0))
        put("MPNowPlayingInfoPropertyIsLiveStream", number(if (n.live) 1.0 else 0.0))
        msgVoid(center, "setNowPlayingInfo:", d)
        msgVoid(center, "setPlaybackState:", if (n.playing) 1L else 2L)
    }
}

/** Windows' user32: the media keys, taken as keys of the whole system while music plays. */
internal interface User32 : Library {
    fun RegisterHotKey(hWnd: Pointer?, id: Int, modifiers: Int, vk: Int): Boolean
    fun GetMessageW(msg: Pointer, hWnd: Pointer?, min: Int, max: Int): Int
}

/** The keyboard's play, next, previous and stop keys on Windows (its own Now Playing card isn't told yet). */
internal class WindowsKeys : SystemControls {
    override var onRemote: ((Remote) -> Unit)? = null
    init {
        inThread("media keys") {
            val u = Native.load("user32", User32::class.java)
            val keys = mapOf(1 to (0xB3 to Remote.Toggle), 2 to (0xB0 to Remote.Next), 3 to (0xB1 to Remote.Previous), 4 to (0xB2 to Remote.Stop))
            for ((id, k) in keys) u.RegisterHotKey(null, id, 0x4000 /* MOD_NOREPEAT */, k.first)
            val m = Memory(64)
            while (u.GetMessageW(m, null, 0, 0) > 0) if (m.getInt(8) == 0x0312) keys[m.getLong(16).toInt()]?.let { onRemote?.invoke(it.second) }
        }
    }
    override fun show(n: NowPlaying?) {}
}
