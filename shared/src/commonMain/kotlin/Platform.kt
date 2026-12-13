package com.cinexdr

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import coil3.Image
import coil3.request.ImageRequest

/** What each system provides. Everything else is shared. */
interface Platform {
    val isTv: Boolean
    /** Moved about in with keys, so something always has the focus; and whether it shows, as keys were used last. */
    val keys: Boolean get() = isTv || hasWindow
    val keyed: Boolean get() = isTv
    /** What moves the focus for a computer's arrow keys. */
    var onArrow: ((androidx.compose.ui.focus.FocusDirection) -> Unit)?
        get() = null
        set(_) {}
    /** A computer: the keys the window got with nothing focused, for the player while it is open (it takes the focus back). */
    var loose: ((androidx.compose.ui.input.key.KeyEvent) -> Boolean)?
        get() = null
        set(_) {}
    /** Where the window's own buttons lie over the page. */
    val topBar: androidx.compose.ui.unit.Dp get() = androidx.compose.ui.unit.Dp(0f)
    /** Little memory: smaller pictures and fewer kept. */
    val lowMemory: Boolean
    suspend fun engine(request: String): String
    /** Runs Tachiyomi (Mihon) manga extensions: asked and answered as JSON; null where this device has none. */
    suspend fun manga(request: String): String? = null
    /** Manga extensions run here. */
    val reads: Boolean get() = false
    /** They are their .jar builds here (a computer's or an iPhone's JVM), not their .apk. */
    val readsJars: Boolean get() = false
    /**
     * CloudStream extensions' own settings (their SharedPreferences), by store: each key's value with its type before it
     * ("s:", "i:", "l:", "f:", "b:", "S:" for a set joined with U+0000). Null where they can't be read.
     */
    suspend fun extensionPrefs(): Map<String, Map<String, String>>? = null
    /** Sets them in [store] (a null value takes the key away): true when the engine has them now, false when it takes them at its next start. */
    suspend fun setExtensionPrefs(store: String, values: Map<String, String?>): Boolean = false
    suspend fun fetch(url: String): String
    suspend fun fetchSuggestions(url: String): String = fetch(url)
    /** How far this device's clock is from the server's, in milliseconds; null where it can't be told. */
    suspend fun clockOff(url: String): Long? = null
    /** Where the address led, and what was there. */
    suspend fun follow(url: String): Pair<String, String>
    /** Downloads beside the app's data and returns the file's path. */
    suspend fun download(url: String, name: String): String
    suspend fun delete(path: String)
    suspend fun read(name: String): String?
    suspend fun write(name: String, text: String)
    fun now(): Long
    /** Its own, as "zh-TW". */
    val language: String
    /** Of the day here, 0 to 23. */
    val hour: Int
    /** As 2026-12-01. */
    fun today(): String
    /** As 2026-12-01-14-30-05: in a file's name, so two made the same day are named apart (a picker that finds the name taken puts " (1)" after .json). */
    fun todayAt(): String = today()
    /** To the system's own home. */
    fun leave() {}
    /** The system's voices, for reading aloud; null where it has none. */
    val voice: Voice? get() = null
    /** Plays music: sound alone, going on out of sight, with the system's controls; null where it can't. Made once. */
    fun audio(): AudioOut? = null
    /** Told to Discord where it runs beside the app; null clears it. */
    fun showing(s: Showing?) {}
    val tellsDiscord: Boolean get() = false
    /** Which of a release's files this device takes; null where it can't put one in place itself. */
    fun updateFile(names: List<String>): String? = null
    /** Downloads [url] and puts it in this app's place, [told] 0 to 1 on the way. Null when it is done (the app may close); else what went wrong. */
    suspend fun update(url: String, told: (Float) -> Unit): String? = tr("This device can't update by itself")
    /** For testing: where releases are asked of instead of GitHub. */
    val updatesFrom: String? get() = null
    @Composable fun BackHandler(enabled: Boolean, onBack: () -> Unit)
    /** [bufferMb] 0 is what suits the device. */
    @Composable fun rememberPlayer(bufferMb: Int, software: Boolean): Player
    /**
     * A quiet player for a few moments of a video beside the page (a title's trailer): it begins without sound, takes the sound
     * from no other app until [Player.mute] gives it some, and isn't the one a picture in picture or the volume keys follow.
     * Null where there is none.
     */
    @Composable fun rememberPreview(): Player? = null
    /** Sizes this device has the room for. */
    val buffers: List<Int>
    /** On mobile data, or a connection that counts it. */
    val metered: Boolean
    /** Also includes unlimited cellular plans, where round trips can still be expensive. */
    val mobileData: Boolean get() = metered
    /** Network-scoped stream URLs cannot reliably be used after a handoff. */
    val videoNetworkId: Long get() = 0L
    val hasMobile: Boolean
    /** Other apps here that play videos, by id. */
    suspend fun players(): List<Pair<String, String>>
    /** A small window over other apps, where there is one. */
    val canFloat: Boolean
    fun float()
    fun tryFloat(): Boolean { if (!canFloat) return false; float(); return true }
    /** Out of the small window, where the app makes it itself (a computer's). */
    fun unfloat() {}
    /** The small window moved with the mouse: [start] as the drag begins, then each step of it. */
    fun dragWindow(start: Boolean) {}
    /** Edges and corners the small window is made larger or smaller by, where the system gives it none (Windows). */
    @androidx.compose.runtime.Composable fun SmallWindowEdges(modifier: androidx.compose.ui.Modifier) {}
    /** The app is the small window over others. */
    val floating: Boolean get() = false
    /** The small window goes on with the app itself out of sight. */
    val playsUnseen: Boolean get() = false
    /** What the small window needs to know, while a video is up; null when none is. */
    fun floats(f: Floats?) {}
    /** In another player; false when there is none. */
    fun playElsewhere(stream: Stream, subtitles: List<Subtitle>, title: String, atMs: Long, player: String?, onBack: (atMs: Long, ofMs: Long) -> Unit): Boolean
    val hasTouch: Boolean
    /** Pictures kept, in bytes. */
    suspend fun pictureBytes(): Long
    suspend fun clearPictures()
    /** How it reaches out, as set. */
    fun network(prefs: Prefs)
    val hasDns: Boolean
    /** [Prefs.proxy] is put to use here. */
    val hasProxy: Boolean get() = false
    /** Runs a Nuvio scraper; its answer as JSON. */
    suspend fun nuvio(polyfill: String, code: String, id: String, settings: String, tmdbKey: String, call: String, timeoutMs: Long): String
    /** Runs one call of a SkyStream plugin ([ScriptRunner.sky]); its answer as JSON. */
    suspend fun sky(setup: List<String>, code: String, call: String, timeoutMs: Long): String
    /** A file's bytes, by its whole path; null where it isn't there. */
    suspend fun readBytes(path: String): ByteArray?
    /** The system's own signs, dark on a [light] screen, or not there at all. */
    fun bars(light: Boolean, hidden: Boolean)
    /** Sites that wait for a person. */
    val checks: List<Check>
    suspend fun openCheck(check: Check): Boolean
    /** [url]'s page to the person, as an extension's web view with [agent] would load it, until they close it: its cookies then; null where there is no browser. */
    suspend fun visit(url: String, agent: String?): Map<String, String>? = null
    /** A check drawn in CineXDR+'s own window while the person answers it (a Mac's). */
    val inside: PageInside? get() = null
    /** The person waits on what the sources find (a video opening), or no longer does: a site's check is shown to them only meanwhile. */
    fun personWaits(on: Boolean) {}
    suspend fun musicProbe(stream: MusicStream): Int =
        send(stream.url, stream.headers + ("Range" to "bytes=0-1"), null, "GET").code
    /** Asks, with [body] as JSON where there is one. Any answer is an answer. */
    suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String? = null): Answer
    /** A YouTube video's streams, as NewPipe's extractor finds them; null where this platform has no extractor. */
    suspend fun youTube(id: String, audioOnly: Boolean = false): YouTubeMedia? = null
    /** A YouTube video's best sound as BitChord gets it (InnerTubeX, with a PO token); null where this platform can't. */
    suspend fun youTubeAudio(id: String, cookie: String?, region: String?): YouTubeFile? = null
    /** A YouTube video's picture of at most [maxHeight] lines and its sound, the same way; null where this platform can't. */
    suspend fun youTubeVideo(id: String, maxHeight: Int, cookie: String?): Pair<YouTubeFile, YouTubeFile?>? = null
    /** The player was refused this YouTube address: the way it was got is skipped a while. */
    fun youTubeRefused(url: String) {}
    /** A YouTube video's streams asked for ahead (a finger came down on it), so it opens at once. */
    fun youTubeWarm(id: String) {}
    /** Google's own sign-in page, for YouTube Music; the cookies it leaves, or null where there is none (or it was closed). */
    suspend fun googleSignIn(): String? = null
    fun socket(url: String, onText: (String) -> Unit, onEnd: (code: Int) -> Unit): Socket
    /** Kept where other apps can't read it. */
    suspend fun secret(name: String): String?
    suspend fun keepSecret(name: String, text: String?)
    /** Shows a page to sign in on, until it leads to [back]: that address, or null where the person left it. */
    suspend fun signIn(name: String, url: String, back: String): String?
    val canSignIn: Boolean
    /** This device, as the others list it. */
    val deviceName: String
    /** The files of an archive; none where it isn't one. */
    suspend fun unzip(bytes: ByteArray): List<Pair<String, ByteArray>>
    /** Keeps a file for now, and returns its address. */
    suspend fun keep(name: String, bytes: ByteArray): String
    val version: String
    /** What the app has said lately, oldest first. */
    suspend fun logs(): List<String>
    suspend fun shareLogs(lines: List<String>): Boolean = false
    /** Extensions with something to say (by path) and its words: shown when it is time, as they draw it. */
    val notes: Map<String, String>
    fun showNotes(path: String)
    /** The extension's own card about support, where it can be asked for. */
    suspend fun showSupport(path: String): Boolean
    /** Where the maker of the extension at [path] takes tips; empty for nowhere. */
    suspend fun tip(path: String): String
    /** An extension's own settings were closed. */
    var onSettingsClosed: ((path: String) -> Unit)?
    /** Extensions' own screens, drawn here; null where the system shows them as they are. */
    val own: OwnScreens? get() = null
    /** Where a file is now that was kept by its whole path. */
    fun here(path: String): String = path
    val hasWindow: Boolean
    /** Extensions run as on Android itself: their own screens open as they were made, Compose ones too. */
    val androidHost: Boolean get() = false
    /** False where nothing here opens pages. */
    fun openPage(url: String): Boolean
    /** Puts [text] where pasting takes it from; false where there is no such place. */
    fun copy(text: String): Boolean = false
    /** Hands a stream's link to an app that downloads (a magnet to a torrent app), which the person chooses; false where there are none. */
    fun downloadElsewhere(stream: Stream, name: String): Boolean = false
    /** Asks for a file of the person's; false when the device has nothing to choose one with. */
    fun pickSubtitle(onPicked: (Subtitle) -> Unit): Boolean
    /** Asks for a text file (a backup from another app) and gives its text; false when nothing here chooses files. */
    fun pickText(onPicked: (String) -> Unit): Boolean = false
    /** Asks where to keep [text] as a file named [name] (a backup), and keeps it there; [onSaved] once it is. False when nothing here chooses where. */
    fun saveFile(name: String, text: String, onSaved: () -> Unit): Boolean = false
    /** Asks for a video of the person's (on this device, or a share the system's own picker reaches): its name, and an address the player opens. False when nothing here chooses files. */
    fun pickVideo(onPicked: (name: String, url: String) -> Unit): Boolean = false
    /** Asks for a .torrent file of the person's: its name and bytes. False when nothing here chooses files. */
    fun pickTorrent(onPicked: (name: String, bytes: ByteArray) -> Unit): Boolean = false
    /** Asks for a file of another app's (a backup, as Mihon's .tachibk) and gives its bytes; [ends], what its name may end in where the picker filters by it. False when nothing here chooses files. */
    fun pickBytes(ends: Set<String>, onPicked: (bytes: ByteArray) -> Unit): Boolean = false
    /** Asks for a picture from the person's photos (on a computer, a file): its bytes, a GIF as it is. False when nothing here chooses pictures. */
    fun pickPicture(onPicked: (bytes: ByteArray) -> Unit): Boolean = false
    /** Media servers that answer on this network (Jellyfin, Emby, Plex); none where it can't be asked. */
    suspend fun findServers(): List<FoundServer> = emptyList()
    /** A shared folder (SMB) of a NAS or computer, where this device can read one; null where it can't. */
    fun share(address: String, path: String, user: String, password: String): Folders? = null
    /** Hides the system's own bars while a video plays. */
    fun fullScreen(on: Boolean)
    /** A computer's window, filling the screen or not; and how loud this app is, 0 to 1. */
    val full: Boolean get() = false
    fun toggleFull() {}
    val sound: Float get() = 1f
    /** The mouse's arrow, gone while nothing is to be pointed at. */
    fun pointer(hidden: Boolean): Modifier = Modifier
    /** Turns a phone, until null gives it back. */
    fun turn(way: Way?) {}
    /** Both answer the new level, 0 to 1. */
    fun nudgeVolume(by: Float): Float
    fun nudgeBrightness(by: Float): Float
    /** The screen this bright (0 to 1) while it is shown, until null gives it back to the system; false where the app can't set it. */
    fun brightness(level: Float?): Boolean = false
    /** The screen kept from going dark (and the computer from sleeping) until it is let go. */
    fun keepAwake(on: Boolean) {}
    /** Volume keys the app is told of (an Android phone's): they may turn a manga's pages. */
    val volumeKeys: Boolean get() = false
    /** Torrents play here through a server of this device's own (TorrServer). */
    val torrents: Boolean get() = false
    /** That server, started where it isn't running; null where it couldn't be. */
    suspend fun torrentServer(): TorrentServer? = null
    /** Whether a stream's server answers with something to play: a few bytes are asked for. */
    suspend fun reach(stream: Stream): Reach
    @Composable fun Video(player: Player, modifier: Modifier)
    /** The TVs on this Wi-Fi a video can be cast to; null where this device can't cast. */
    val caster: Caster? get() = null
    /** Keeps [stream] in the folder [dir], going on from what is there, and returns the file to play. Throws [SaveError].
     *  A file is named as its source names it, else [name] (the title's). */
    suspend fun save(stream: Stream, dir: String, name: String, most: Int, wants: (type: String, language: String) -> Boolean, told: (bytes: Long, total: Long, part: Float) -> Unit): String
    /** A subtitle's file; false where it couldn't be had. */
    suspend fun saveText(text: Subtitle, of: Stream, path: String): Boolean
    suspend fun deleteTree(dir: String)
    /** Takes away the folder [dir] where nothing is left in it. */
    suspend fun deleteIfEmpty(dir: String) {}
    suspend fun treeBytes(dir: String): Long
    fun fileThere(path: String): Boolean
    fun places(): List<KeepPlace>
    /** Asks to write to [place], where that has to be asked (Android before 10, for its Download folder). */
    fun mayKeep(place: KeepPlace) {}
    /** A stream kept as a list of pieces ([path], its index.m3u8) made one file named [name]: that file's path, or null where it can't be. */
    suspend fun joinSaved(path: String, name: String): String? = null
    /** The files in [dir], their paths. */
    suspend fun filesIn(dir: String): List<String> = emptyList()
    /** Asks for a folder of the person's own to keep downloads in (on a computer), which [places] then has (null: it can't be written to); false where none can be chosen. */
    fun pickFolder(onPicked: (KeepPlace?) -> Unit): Boolean = false
    /** Whether [pickFolder] and [showFolder] can be done here: a computer. */
    val canPickFolder: Boolean get() = false
    /** Opens [path] in the system's file manager; false where it can't be. */
    fun showFolder(path: String): Boolean = false
    /** -1 where it can't be told. */
    fun freeBytes(path: String): Long
    /** What is being downloaded, so the system lets it go on; null for nothing. */
    fun busy(what: String?, part: Float) {}
    /** Asks to show its progress, where that has to be asked. */
    fun mayNotify() {}
}

enum class Way { Wide, Tall }

/** [auto]: leaving the app makes the window. [mine]: what plays is theirs to change. */
class Floats(val auto: Boolean, val going: Boolean, val ratio: Float, val mine: Boolean, val onToggle: () -> Unit, val onStep: (Int) -> Unit)

/** Read each from its own scope: position changes must not redraw the title. */
interface Player {
    val positionMs: Long
    val durationMs: Long
    val bufferedMs: Long
    val playing: Boolean
    /** It is to play, though it may be loading. */
    val going: Boolean get() = playing
    /** Where it is this moment, where that is known better. */
    val liveMs: Long get() = positionMs
    val buffering: Boolean
    val ended: Boolean
    /** Set when the stream can't go on; null again once another opens. */
    val failure: Failure?
    val refusedHttp: Boolean get() = false
    val height: Int
    /** The picture's, once it is known. */
    val shape: Way? get() = null
    /** Its width for each of its height. */
    val ratio: Float get() = 16f / 9f
    /** The stream that is open has shown a picture (or plays sound alone). */
    val showing: Boolean
    /** [software]: the processor decodes. [maxHeight]: 0 for no limit, where a stream offers several sizes. */
    fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream> = emptyList())
    val subtitleTracks: List<Track>
    /** Subtitles whose file wasn't there, by track. */
    val deadSubtitles: Set<String>
    val audioTracks: List<Track>
    /** The sizes one stream offers, where it offers several; [chosenHeight] 0 is by itself. */
    val heights: List<Int>
    val chosenHeight: Int
    val speed: Float
    fun selectSubtitle(id: String?)
    fun selectAudio(id: String)
    fun selectHeight(height: Int)
    fun changeSpeed(to: Float)
    /** Later is positive. */
    fun delaySubtitles(ms: Long)
    fun look(prefs: Prefs)
    fun toggle()
    fun pause()
    fun seekTo(ms: Long)
    /** To this very place, where [seekTo] may go to the nearest one that shows at once. */
    fun seekExactly(ms: Long) = seekTo(ms)
    /** Without sound, or with it again. */
    fun mute(on: Boolean) {}
    fun release()
}

expect fun Image.asSoftwareBitmap(): ImageBitmap
/** Moved to the GPU here, off the drawing thread. */
expect fun ImageBitmap.uploaded(): ImageBitmap
expect fun ImageRequest.Builder.software(): ImageRequest.Builder
expect fun ImageRequest.Builder.lean(): ImageRequest.Builder

/** Pixels in one of a graphics layer's camera-distance units: Android counts in its screen's dots, Skia in 72 a unit. */
expect fun cameraPixels(density: Float): Float

expect fun pictureShader(bitmap: ImageBitmap, matrix: androidx.compose.ui.graphics.Matrix): androidx.compose.ui.graphics.Shader

object Probe { var bits = 0; fun on(b: Int) = bits and b != 0 }

/** Why something couldn't be kept, in words. [stale]: its links may only have aged. */
class SaveError(message: String, val stale: Boolean = false, /** There is no room. */ val full: Boolean = false) : Exception(message)
