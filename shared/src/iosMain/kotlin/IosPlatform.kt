@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
package com.cinexdr

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import com.cinexdr.engine.engine_ask
import com.cinexdr.engine.engine_listen
import kotlinx.cinterop.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.SYSTEM
import okio.openZip
import platform.Foundation.*
import platform.AVFAudio.*
import platform.UIKit.*
import platform.MediaPlayer.MPVolumeView
import platform.darwin.NSObject

internal const val AGENT = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"

/** What the window itself is to do; the app's own controller listens. */
object Window {
    var lightBars = false; private set
    var hideBars = false; private set
    /** 0 as it is held, 1 standing, 2 lying. */
    var way = 0; private set
    var onChange: (() -> Unit)? = null
    internal fun bars(light: Boolean, hide: Boolean) { lightBars = light; hideBars = hide; onChange?.invoke() }
    internal fun turn(w: Int) { way = w; onChange?.invoke() }
}

/** What the engine answers, by the number it was asked with. It calls from threads of its own. */
private object Asked {
    private val lock = NSLock(); private var last = 0L
    private val waiting = HashMap<Long, CompletableDeferred<String>>()
    var onEvent: ((String) -> Unit)? = null
    private inline fun <T> locked(f: () -> T): T { lock.lock(); try { return f() } finally { lock.unlock() } }
    fun add(d: CompletableDeferred<String>) = locked { (++last).also { waiting[it] = d } }
    fun done(n: Long, text: String) { locked { waiting.remove(n) }?.complete(text) }
    fun drop(n: Long) { locked { waiting.remove(n) } }
    val listening by lazy { engine_listen(staticCFunction { n, t -> done(n, t?.toKString().orEmpty()) }, staticCFunction { t -> onEvent?.invoke(t?.toKString().orEmpty()) }) }
}

/** An update moves the app's folder: what was kept by its whole path is found where it is now. */
private val moved = Regex("/[^\"\\\\]*?/Containers/Data/Application/[0-9A-Fa-f-]{36}")
internal fun hereNow(path: String) = moved.replace(path, Regex.escapeReplacement(NSHomeDirectory()))

class IosPlatform(private val scope: CoroutineScope) : Platform {
    private val files = FileSystem.SYSTEM
    private val root: Path = (NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).first() as String).toPath() / "CineXDR+"
    init { files.createDirectories(root) }
    override val isTv = false
    override val lowMemory = NSProcessInfo.processInfo.physicalMemory < 2_900_000_000uL
    private var mirror = false
    private fun by(url: String) = if (mirror) mirrored(url) else url
    override fun network(prefs: Prefs) { mirror = prefs.mirror; SecureDns.use(prefs.dns, prefs.dnsUrl) }
    override val hasDns = true

    /** CloudStream extensions' settings, as the engine keeps them; what comes from elsewhere is set through it once started, else goes in before it starts. */
    private val prefFiles by lazy {
        val at = root / "engine" / "shared_prefs"
        PrefFiles({ runCatching { files.list(at).map { it.name } }.getOrDefault(emptyList()) }, { n -> (if ('/' in n) root / n.substringAfterLast('/') else at / n).takeIf { files.exists(it) }?.let { p -> files.read(p) { readUtf8() } } },
            { n, t -> val p = if ('/' in n) root / n.substringAfterLast('/') else at / n; files.createDirectories(p.parent!!); files.write(p) { writeUtf8(t) } }, "/engine-prefs-waiting.json")
    }
    private var engineStarted = false
    private val starting = kotlinx.coroutines.sync.Mutex()
    override suspend fun extensionPrefs() = withContext(Dispatchers.Default) { runCatching { prefFiles.all() }.getOrNull() }
    override suspend fun setExtensionPrefs(store: String, values: Map<String, String?>): Boolean {
        // The engine started sets them itself, so the extension has them at once; else they go into its files before it starts.
        if (engineStarted && prefsTaken(runCatching { engine(setPrefsCall(store, values)) }.getOrDefault(""))) {
            starting.withLock { withContext(Dispatchers.Default) { runCatching { prefFiles.applied(store, values.keys) } } }; return true
        }
        return starting.withLock { withContext(Dispatchers.Default) { prefFiles.set(store, values, engineStarted) } }
    }
    override suspend fun engine(request: String): String {
        if (!engineStarted) starting.withLock { if (!engineStarted) { withContext(Dispatchers.Default) { runCatching { prefFiles.beforeStart() } }; engineStarted = true } }
        Asked.listening
        Asked.onEvent = { e -> scope.launch { runCatching { val o = Json.parseToJsonElement(e).jsonObject; if ("\"webRequest\"" in e) browsing.event(o) else own.event(o) } } }
        val d = CompletableDeferred<String>(); val n = Asked.add(d)
        engine_ask(n, hereNow(request), (root / "engine").toString())
        try { return d.await() } finally { Asked.drop(n) }
    }
    /** Manga runs in the engine's Java (Engine.m hands it to manga-entry.jar), where the app carries its host. */
    override val reads by lazy { NSFileManager.defaultManager.fileExistsAtPath((NSBundle.mainBundle.resourcePath ?: "") + "/engine/manga") }
    override val readsJars = true
    override suspend fun manga(request: String): String? {
        if (!reads) return null
        val o = Json.parseToJsonElement(engine(buildJsonObject { put("id", 1); put("method", "manga"); putJsonObject("params") { put("request", request) } }.toString())).jsonObject
        return (o["result"] ?: o["error"]?.let { e -> buildJsonObject { put("error", (e as? JsonObject)?.get("message") ?: e) } })?.toString()
    }
    override suspend fun fetch(url: String): String { val g = Net.ask(Net.request(by(url))); if (g.code !in 200..299) throw NetError("HTTP ${g.code}"); return withContext(Dispatchers.Default) { g.text } }
    override suspend fun clockOff(url: String): Long? = runCatching {
        val g = Net.ask(Net.request(by(url), method = "HEAD", seconds = 10.0))
        val f = NSDateFormatter().apply { locale = NSLocale("en_US_POSIX"); dateFormat = "EEE, dd MMM yyyy HH:mm:ss zzz" }
        g.header("date")?.let { f.dateFromString(it) }?.let { now() - (it.timeIntervalSince1970 * 1000).toLong() }
    }.getOrNull()
    override suspend fun follow(url: String): Pair<String, String> {
        var at = url
        repeat(8) {
            val g = Net.ask(Net.request(by(at), mapOf("User-Agent" to AGENT), seconds = 12.0), follow = false)
            if (g.code !in 300..399) { if (g.code !in 200..299) throw NetError("HTTP ${g.code}"); return at to g.text }
            at = g.header("location")?.let { NSURL.URLWithString(it, relativeToURL = NSURL.URLWithString(by(at)))?.absoluteString } ?: throw NetError("HTTP ${g.code}")
        }
        throw NetError("HTTP 310")
    }
    override suspend fun download(url: String, name: String): String {
        val g = Net.ask(Net.request(by(url), seconds = 60.0)); if (g.code !in 200..299) throw NetError("HTTP ${g.code}")
        return withContext(Dispatchers.Default) { val f = root / "plugins" / name; files.createDirectories(f.parent!!); files.write(f) { write(g.data.toBytes()) }; f.toString() }
    }
    override suspend fun delete(path: String) { withContext(Dispatchers.Default) { files.delete(hereNow(path).toPath(), mustExist = false) } }
    override suspend fun read(name: String) = withContext(Dispatchers.Default) { (root / name).takeIf { files.exists(it) }?.let { p -> files.read(p) { readUtf8() } } }
    private val writing = Mutex()
    override suspend fun write(name: String, text: String) { withContext(Dispatchers.Default) { writing.withLock { val t = root / "$name.tmp"; files.write(t) { writeUtf8(text) }; files.atomicMove(t, root / name) } } }
    override suspend fun secret(name: String) = read("$name.secret")
    override suspend fun keepSecret(name: String, text: String?) { if (text == null) delete((root / "$name.secret").toString()) else { write("$name.secret", text); NSFileManager.defaultManager.setAttributes(mapOf<Any?, Any?>(NSFileProtectionKey to NSFileProtectionCompleteUntilFirstUserAuthentication), (root / "$name.secret").toString(), null) } }

    override fun now() = (NSDate().timeIntervalSince1970 * 1000).toLong()
    override val language get() = (NSLocale.preferredLanguages.firstOrNull() as? String) ?: "en"
    override val voice: Voice by lazy { IosVoice() }
    override val hour get() = NSCalendar.currentCalendar.component(NSCalendarUnitHour, NSDate()).toInt()
    override fun today() = NSDateFormatter().apply { locale = NSLocale("en_US_POSIX"); dateFormat = "yyyy-MM-dd" }.stringFromDate(NSDate())
    override fun todayAt() = NSDateFormatter().apply { locale = NSLocale("en_US_POSIX"); dateFormat = "yyyy-MM-dd-HH-mm-ss" }.stringFromDate(NSDate())
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    @Composable override fun BackHandler(enabled: Boolean, onBack: () -> Unit) = androidx.compose.ui.backhandler.BackHandler(enabled, onBack)

    private val music by lazy { MpvAudio({ IosMpv.make(shown = false) }, "CineXDR/$APP_VERSION", IosControls()) }
    override fun audio(): AudioOut? = music
    override val buffers = listOf(50, 100, 200)
    override val metered = false
    override val hasMobile = true
    override suspend fun players() = emptyList<Pair<String, String>>()
    override val canFloat = platform.AVKit.AVPictureInPictureController.isPictureInPictureSupported()
    override var floating by mutableStateOf(false)
    override val playsUnseen get() = floating
    private var pip: Pip? = null
    override fun float() { pip?.tick(); pip?.start() }
    override fun floats(f: Floats?) { pip?.tell(f) }
    override fun playElsewhere(stream: Stream, subtitles: List<Subtitle>, title: String, atMs: Long, player: String?, onBack: (Long, Long) -> Unit) = false
    override val hasTouch = true
    private val pictures get() = coil3.SingletonImageLoader.get(coil3.PlatformContext.INSTANCE)
    override suspend fun pictureBytes() = withContext(Dispatchers.Default) { pictures.diskCache?.size ?: 0L }
    override suspend fun clearPictures() { withContext(Dispatchers.Default) { pictures.diskCache?.clear(); pictures.memoryCache?.clear() } }
    private val scripts by lazy { scripts().also { it.clearance = browsing::clear; it.captcha = browsing::captcha } }
    override suspend fun sky(setup: List<String>, code: String, call: String, timeoutMs: Long) = scripts.sky(setup, code, call, timeoutMs)
    override suspend fun readBytes(path: String) = withContext(Dispatchers.Default) { hereNow(path).toPath().let { p -> if (files.exists(p)) files.read(p) { readByteArray() } else null } }
    override suspend fun nuvio(polyfill: String, code: String, id: String, settings: String, tmdbKey: String, call: String, timeoutMs: Long) = scripts.nuvio(polyfill, code, id, settings, tmdbKey, call, timeoutMs)

    private var playing = false; private var light = false; private var hidden = false
    private fun settle() = Window.bars(light, hidden || playing)
    override fun bars(light: Boolean, hidden: Boolean) { this.light = light; this.hidden = hidden; settle() }
    override fun fullScreen(on: Boolean) { playing = on; settle() }
    override fun turn(way: Way?) = Window.turn(when (way) { null -> 0; Way.Tall -> 1; Way.Wide -> 2 })

    private val browsing = Browsing(IosPages, scope, ::now) { method, params -> runCatching { Json.parseToJsonElement(engine(buildJsonObject { put("id", 1); put("method", method); put("params", params) }.toString())).jsonObject }.getOrNull() }
    override val checks: List<Check> get() = browsing.waiting
    override suspend fun openCheck(check: Check) = browsing.show(check)
    override suspend fun visit(url: String, agent: String?) = browsing.visit(url, agent)
    override fun personWaits(on: Boolean) = browsing.personWaits(on)
    override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer { val g = Net.ask(Net.request(url, headers, method, body?.encodeToByteArray())); return Answer(g.code, g.data.toBytes()) }
    override fun socket(url: String, onText: (String) -> Unit, onEnd: (Int) -> Unit) = Net.socket(url, onText, onEnd)
    override val canSignIn = true
    override suspend fun signIn(name: String, url: String, back: String) = browsing.signIn(name, url, back)
    override val deviceName = (if (UIDevice.currentDevice.userInterfaceIdiom == UIUserInterfaceIdiomPad) "iPad" else "iPhone") + " · CineXDR+"
    private fun inside(zip: Path, most: Int, size: Long, wanted: (Path) -> Boolean): List<Pair<String, ByteArray>> {
        val z = files.openZip(zip)
        return z.listRecursively("/".toPath()).filter { z.metadata(it).isRegularFile && (z.metadata(it).size ?: 0) <= size && wanted(it) }.take(most).map { p -> p.name to z.read(p) { readByteArray() } }.toList()
    }
    override suspend fun unzip(bytes: ByteArray) = withContext(Dispatchers.Default) { runCatching { val t = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "in${NSUUID().UUIDString}.zip"; files.write(t) { write(bytes) }; try { inside(t, 200, 8L shl 20) { true } } finally { files.delete(t, false) } }.getOrDefault(emptyList()) }
    override suspend fun keep(name: String, bytes: ByteArray) = withContext(Dispatchers.Default) { val d = root / "subtitles"; files.createDirectories(d); val f = d / "${now()}-$name"; files.write(f) { write(bytes) }; NSURL.fileURLWithPath(f.toString()).absoluteString!! }
    override val version = APP_VERSION
    override suspend fun logs() = emptyList<String>()
    private suspend fun engineAsk(method: String, params: JsonObject): JsonObject = Json.parseToJsonElement(engine(buildJsonObject { put("id", 1); put("method", method); put("params", params) }.toString())).jsonObject
    override val own = OwnScreens(scope, ::engineAsk)
    init { own.onCopy = { copy(it) } }
    override fun copy(text: String): Boolean { UIPasteboard.generalPasteboard.string = text; return true }
    override val notes: Map<String, String> get() = own.notes
    override fun showNotes(path: String) { own.notes.remove(path); own.open(path) }
    override suspend fun showSupport(path: String) = (path in own.notes).also { if (it) showNotes(path) }
    override var onSettingsClosed: ((String) -> Unit)?
        get() = own.onClosed
        set(v) { own.onClosed = v }
    override suspend fun tip(path: String) = withContext(Dispatchers.Default) { runCatching { inside(hereNow(path).toPath(), 9, 60L shl 20) { it.name.endsWith(".dex") }.firstNotNullOfOrNull { (_, b) -> tipLink(CharArray(b.size) { (b[it].toInt() and 0xff).toChar() }.concatToString()) } }.getOrNull().orEmpty() }
    override fun here(path: String) = hereNow(path)
    override val hasWindow = false
    override fun openPage(url: String): Boolean { val u = NSURL.URLWithString(url) ?: return false; UIApplication.sharedApplication.openURL(u, emptyMap<Any?, Any>(), null); return true }
    private var picking: NSObject? = null
    override fun pickSubtitle(onPicked: (Subtitle) -> Unit): Boolean {
        val from = topController() ?: return false
        val told = object : NSObject(), UIDocumentPickerDelegateProtocol {
            override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
                picking = null
                val u = didPickDocumentsAtURLs.firstOrNull() as? NSURL ?: return
                val open = u.startAccessingSecurityScopedResource(); val b = NSData.dataWithContentsOfURL(u)?.toBytes(); if (open) u.stopAccessingSecurityScopedResource()
                val name = u.lastPathComponent.orEmpty(); val ext = name.substringAfterLast('.', "").lowercase()
                if (b != null && b.isNotEmpty() && b.size < 8_000_000) scope.launch { onPicked(Subtitle(name.substringBeforeLast('.').take(40), keep(name.filter { it.isLetterOrDigit() || it == '.' }.takeLast(40), b), kind = if (ext in setOf("srt", "ass", "ssa", "vtt", "ttml")) ext else "srt")) }
            }
            override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) { picking = null }
        }
        picking = told
        from.presentViewController(UIDocumentPickerViewController(forOpeningContentTypes = listOf(platform.UniformTypeIdentifiers.UTTypeData), asCopy = true).apply { delegate = told }, true, null)
        return true
    }
    override fun pickTorrent(onPicked: (String, ByteArray) -> Unit): Boolean {
        val from = topController() ?: return false
        val told = object : NSObject(), UIDocumentPickerDelegateProtocol {
            override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
                picking = null
                val u = didPickDocumentsAtURLs.firstOrNull() as? NSURL ?: return
                val open = u.startAccessingSecurityScopedResource(); val b = NSData.dataWithContentsOfURL(u)?.toBytes(); if (open) u.stopAccessingSecurityScopedResource()
                val name = u.lastPathComponent.orEmpty().substringBeforeLast('.')
                if (b != null && b.isNotEmpty() && b.size < 20_000_000) scope.launch { onPicked(name, b) }
            }
            override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) { picking = null }
        }
        picking = told
        from.presentViewController(UIDocumentPickerViewController(forOpeningContentTypes = listOf(platform.UniformTypeIdentifiers.UTTypeData), asCopy = true).apply { delegate = told }, true, null)
        return true
    }
    override fun pickBytes(ends: Set<String>, onPicked: (ByteArray) -> Unit): Boolean {
        val from = topController() ?: return false
        val told = object : NSObject(), UIDocumentPickerDelegateProtocol {
            override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
                picking = null
                val u = didPickDocumentsAtURLs.firstOrNull() as? NSURL ?: return
                val open = u.startAccessingSecurityScopedResource(); val b = NSData.dataWithContentsOfURL(u)?.toBytes(); if (open) u.stopAccessingSecurityScopedResource()
                if (b != null && b.isNotEmpty() && b.size < 200_000_000) scope.launch { onPicked(b) }
            }
            override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) { picking = null }
        }
        picking = told
        from.presentViewController(UIDocumentPickerViewController(forOpeningContentTypes = listOf(platform.UniformTypeIdentifiers.UTTypeData), asCopy = true).apply { delegate = told }, true, null)
        return true
    }
    override fun pickPicture(onPicked: (ByteArray) -> Unit): Boolean {
        val from = topController() ?: return false
        val told = object : NSObject(), platform.PhotosUI.PHPickerViewControllerDelegateProtocol {
            override fun picker(picker: platform.PhotosUI.PHPickerViewController, didFinishPicking: List<*>) {
                picker.dismissViewControllerAnimated(true, null); picking = null
                val p = (didFinishPicking.firstOrNull() as? platform.PhotosUI.PHPickerResult)?.itemProvider ?: return
                // A GIF as it is, so it moves; a photo (HEIC as often as not) as a JPEG, which is read everywhere.
                val gif = p.hasItemConformingToTypeIdentifier("com.compuserve.gif")
                p.loadDataRepresentationForTypeIdentifier(if (gif) "com.compuserve.gif" else "public.image") { data, _ ->
                    val b = if (data == null) null else if (gif) data.toBytes() else UIImage.imageWithData(data)?.let { UIImageJPEGRepresentation(it, 0.9)?.toBytes() } ?: data.toBytes()
                    if (b != null && b.isNotEmpty()) scope.launch { onPicked(b) }
                }
            }
        }
        picking = told
        val config = platform.PhotosUI.PHPickerConfiguration().apply { filter = platform.PhotosUI.PHPickerFilter.imagesFilter; selectionLimit = 1 }
        from.presentViewController(platform.PhotosUI.PHPickerViewController(configuration = config).apply { delegate = told }, true, null)
        return true
    }
    override fun pickVideo(onPicked: (String, String) -> Unit): Boolean {
        val from = topController() ?: return false
        val told = object : NSObject(), UIDocumentPickerDelegateProtocol {
            override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
                picking = null
                val u = didPickDocumentsAtURLs.firstOrNull() as? NSURL ?: return
                // Opened where it is, not copied: a film is large. The access stays for as long as the app runs.
                u.startAccessingSecurityScopedResource()
                val name = u.lastPathComponent.orEmpty()
                val path = u.absoluteString ?: return
                scope.launch { onPicked(name.substringBeforeLast('.').ifBlank { name }, path) }
            }
            override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) { picking = null }
        }
        picking = told
        from.presentViewController(UIDocumentPickerViewController(forOpeningContentTypes = listOf(platform.UniformTypeIdentifiers.UTTypeMovie, platform.UniformTypeIdentifiers.UTTypeVideo, platform.UniformTypeIdentifiers.UTTypeData), asCopy = false).apply { delegate = told }, true, null)
        return true
    }
    override fun saveFile(name: String, text: String, onSaved: () -> Unit): Boolean {
        val from = topController() ?: return false
        // Written beside the app first; the picker copies it where the person chooses (Files, iCloud Drive).
        val path = NSTemporaryDirectory().toPath() / name
        if (runCatching { files.write(path) { writeUtf8(text) } }.isFailure) return false
        val told = object : NSObject(), UIDocumentPickerDelegateProtocol {
            override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) { picking = null; scope.launch { onSaved() } }
            override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) { picking = null }
        }
        picking = told
        from.presentViewController(UIDocumentPickerViewController(forExportingURLs = listOf(NSURL.fileURLWithPath(path.toString())), asCopy = true).apply { delegate = told }, true, null)
        return true
    }
    override fun pickText(onPicked: (String) -> Unit): Boolean {
        val from = topController() ?: return false
        val told = object : NSObject(), UIDocumentPickerDelegateProtocol {
            override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
                picking = null
                val u = didPickDocumentsAtURLs.firstOrNull() as? NSURL ?: return
                val open = u.startAccessingSecurityScopedResource(); val b = NSData.dataWithContentsOfURL(u)?.toBytes(); if (open) u.stopAccessingSecurityScopedResource()
                if (b != null && b.isNotEmpty() && b.size < 20_000_000) scope.launch { onPicked(b.decodeToString()) }
            }
            override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) { picking = null }
        }
        picking = told
        from.presentViewController(UIDocumentPickerViewController(forOpeningContentTypes = listOf(platform.UniformTypeIdentifiers.UTTypeData), asCopy = true).apply { delegate = told }, true, null)
        return true
    }
    // The phone's own volume, as Android's swipe sets it (it was the player's alone, under the phone's, so 100% wasn't the phone's loudest).
    // Set through the system's volume slider, an MPVolumeView kept off the screen, which also keeps iOS's volume box away while a finger moves it.
    // Read back late as the brightness is: a swipe's steps add to what it set itself, the phone read again after a pause (its buttons may have changed it).
    private var volumeView: MPVolumeView? = null
    private fun systemSlider(): UISlider? {
        val v = volumeView ?: run {
            val w = UIApplication.sharedApplication.keyWindow ?: (UIApplication.sharedApplication.windows.firstOrNull() as? UIWindow) ?: return null
            MPVolumeView(platform.CoreGraphics.CGRectMake(-2000.0, -2000.0, 10.0, 10.0)).also { w.addSubview(it); volumeView = it }
        }
        return v.subviews.firstOrNull { it is UISlider } as? UISlider
    }
    private var loudness by mutableFloatStateOf(1f)
    private var loudAt = 0L
    override val sound get() = loudness
    override fun nudgeVolume(by: Float): Float {
        val slider = systemSlider()
        if (now() - loudAt > 1500) loudness = AVAudioSession.sharedInstance().outputVolume
        loudness = (loudness + by).coerceIn(0f, 1f); loudAt = now()
        slider?.setValue(loudness, animated = false)
        return loudness
    }
    // The screen's brightness, read back, is still the old one for a while after it is set (iOS sets it slowly): a swipe adding its many small steps
    // to what was read stayed where it began. So a swipe's steps add to what it set itself; the screen is read again only after a pause (Control Centre may have changed it).
    private var swiped = 0.0; private var lightAt = 0L
    override fun nudgeBrightness(by: Float): Float {
        val s = UIScreen.mainScreen
        if (now() - lightAt > 1500) swiped = s.brightness
        swiped = (swiped + by).coerceIn(0.0, 1.0); lightAt = now(); s.brightness = swiped
        return swiped.toFloat()
    }
    /** The system's brightness before the reader set its own: given back as it closes. */
    private var ownLight: Double? = null
    override fun brightness(level: Float?): Boolean {
        val s = UIScreen.mainScreen
        if (level == null) { ownLight?.let { s.brightness = it }; ownLight = null; return true }
        if (ownLight == null) ownLight = s.brightness
        s.brightness = level.toDouble().coerceIn(.01, 1.0)
        return true
    }
    override fun keepAwake(on: Boolean) { UIApplication.sharedApplication.idleTimerDisabled = on }
    override val caster: Caster? by lazy { IosCaster() }
    override suspend fun reach(stream: Stream): Reach = try {
        val h = requestHeaders(stream.headers, emptyMap(), AGENT) + (if (stream.type != "M3U8" && stream.type != "DASH") mapOf("Range" to "bytes=0-1023") else emptyMap())
        val g = Net.ask(Net.request(stream.url, h, seconds = 8.0)); reachOf(g.code, g.header("content-type"))
    } catch (e: CancellationException) { throw e } catch (_: Throwable) { Reach.No }
    private var shown: MpvVideo? = null
    @Composable override fun rememberPlayer(bufferMb: Int, software: Boolean): Player = remember {
        AVAudioSession.sharedInstance().setCategory(AVAudioSessionCategoryPlayback, null); AVAudioSession.sharedInstance().setActive(true, null)
        systemSlider(); loudness = AVAudioSession.sharedInstance().outputVolume
        MpvVideo(IosHost(root / "subtitles"), IosMpv.make(), bufferMb, software, { 1f }) { u, h, of, always -> relay(u, h, of, always) }.also { shown = it; it.previewCore = { IosMpv.make(shown = false) } }
    }
    @Composable override fun Video(player: Player, modifier: Modifier) {
        val p = player as MpvVideo
        // Pictures of the video's own shape, as the small window takes its shape from them.
        var room by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
        val fit = p.looks.fit; val ratio = p.ratio; val tall = p.height
        LaunchedEffect(room, fit, ratio, tall) {
            (p.core as? IosMpv)?.stretch(fit == Fit.Stretch)
            if (room.width > 0 && room.height > 0) {
                val (w, h) = if (fit != Fit.Fit) room.width to room.height else if (room.width > room.height * ratio) (room.height * ratio).toInt() to room.height else room.width to (room.width / ratio).toInt()
                // No larger than the video itself: the layer enlarges it on the graphics chip, where the processor would for every picture.
                val k = if (tall in 1 until h) tall.toFloat() / h else 1f
                p.size((w * k).toInt(), (h * k).toInt())
            }
        }
        @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
        (p.core as? IosMpv)?.let { c -> androidx.compose.ui.viewinterop.UIKitView({ VideoView(c.layer) }, modifier.onSizeChanged { room = it }, properties = androidx.compose.ui.viewinterop.UIKitInteropProperties(interactionMode = null)) }
        val on = p.playing
        // The screen stays on while a video plays.
        if (canFloat && !p.quiet) {
            DisposableEffect(p) { val c = p.core as? IosMpv; val made = c?.let { Pip(it.layer, { shown }) { on -> floating = on } }; pip = made; onDispose { made?.end(); if (pip === made) { pip = null; floating = false } } }
            LaunchedEffect(p) { while (true) { delay(1000); pip?.tick() } }
        }
        DisposableEffect(on) { UIApplication.sharedApplication.idleTimerDisabled = on; onDispose { UIApplication.sharedApplication.idleTimerDisabled = false } }
    }

    private val saver = IosSaver()
    private suspend fun relay(url: String, headers: Map<String, String>, of: String, always: Boolean = false) = engineRelay(::engine, url, headers, of, always)
    override suspend fun save(stream: Stream, dir: String, name: String, most: Int, wants: (String, String) -> Boolean, told: (Long, Long, Float) -> Unit): String {
        val h = requestHeaders(stream.headers, emptyMap(), AGENT)
        return saver.save(relay(stream.url, h, stream.url) ?: stream.url, stream.type == "M3U8", h, hereNow(dir).toPath(), name, most, 4, wants, told).toString()
    }
    override suspend fun saveText(text: Subtitle, of: Stream, path: String): Boolean {
        val ways = subtitleHeaders(text.headers, of.headers, emptyList())
        // A source may keep its subtitles unreadable, and make them out as they come.
        val by = relay(text.url, requestHeaders(ways.first(), emptyMap(), AGENT), of.url) ?: text.url
        return ways.any { h -> try {
            val g = Net.ask(Net.request(by, requestHeaders(h, emptyMap(), AGENT))); val b = g.data.toBytes()
            if (g.code !in 200..299 || b.isEmpty() || b.size > 8_000_000) false else withContext(Dispatchers.Default) { files.write(hereNow(path).toPath()) { write(b) }; true }
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { false } }
    }
    private var task = UIBackgroundTaskInvalid
    /** A little longer after the app is left, as long as the system gives; it goes on when the app is back. */
    override fun busy(what: String?, part: Float) {
        val app = UIApplication.sharedApplication
        if (what != null && task == UIBackgroundTaskInvalid) task = app.beginBackgroundTaskWithName("downloads") { app.endBackgroundTask(task); task = UIBackgroundTaskInvalid }
        else if (what == null && task != UIBackgroundTaskInvalid) { app.endBackgroundTask(task); task = UIBackgroundTaskInvalid }
    }
    override suspend fun deleteTree(dir: String) { withContext(Dispatchers.Default) { files.deleteRecursively(hereNow(dir).toPath(), mustExist = false) } }
    override suspend fun treeBytes(dir: String) = withContext(Dispatchers.Default) { files.listOrNull(hereNow(dir).toPath())?.sumOf { files.metadataOrNull(it)?.size ?: 0L } ?: 0L }
    override fun fileThere(path: String) = (files.metadataOrNull(hereNow(path).toPath())?.size ?: 0L) > 0
    // Not into the person's iCloud backup.
    private val kept by lazy { (root / "downloads").also { files.createDirectories(it); NSURL.fileURLWithPath(it.toString()).setResourceValue(NSNumber(bool = true), NSURLIsExcludedFromBackupKey, null) } }
    override fun places() = listOf(KeepPlace(kept.toString(), tr("This device")))
    override fun freeBytes(path: String) = (NSFileManager.defaultManager.attributesOfFileSystemForPath(NSHomeDirectory(), null)?.get(NSFileSystemFreeSize) as? NSNumber)?.longLongValue ?: -1L
}
