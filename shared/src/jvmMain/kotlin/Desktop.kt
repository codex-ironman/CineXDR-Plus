package com.cinexdr

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.asComposeShader
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.input.pointer.pointerHoverIcon
import coil3.Image
import coil3.request.ImageRequest
import coil3.toBitmap
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

actual fun Image.asSoftwareBitmap(): ImageBitmap = toBitmap().asComposeImageBitmap()
actual fun ImageBitmap.uploaded() = this
actual fun ImageRequest.Builder.software() = this
actual fun ImageRequest.Builder.lean() = this
actual fun pictureShader(bitmap: ImageBitmap, matrix: androidx.compose.ui.graphics.Matrix): androidx.compose.ui.graphics.Shader {
    val v = matrix.values
    return org.jetbrains.skia.Image.makeFromBitmap(bitmap.asSkiaBitmap()).makeShader(
        org.jetbrains.skia.FilterTileMode.CLAMP, org.jetbrains.skia.FilterTileMode.CLAMP, org.jetbrains.skia.SamplingMode.MITCHELL,
        org.jetbrains.skia.Matrix33(v[0], 0f, v[12], 0f, v[5], v[13], 0f, 0f, 1f),
    ).asComposeShader()
}

/** The app's own Compose jars: extensions' screens made with Compose run on them, in the engine ([EngineLoader]). */
fun composeJars(): List<File> = System.getProperty("java.class.path").orEmpty().split(File.pathSeparator).map(::File)
    .filter { f -> f.extension == "jar" && Regex("^(runtime|ui|foundation|animation|skiko-awt|collection|material-ripple|savedstate|lifecycle|navigationevent)-").containsMatchIn(f.name) }

/** Where a computer may keep downloads, as its system has them: CineXDR+'s own folder, a folder of CineXDR+'s in the Downloads folder and in Videos (Movies on a Mac), and folders the person chose ([chosen], the last first). Those but the first are named for each title, as people would. */
internal fun computerPlaces(os: String, home: File, own: File, chosen: List<String>, env: (String) -> String? = System::getenv): List<KeepPlace> {
    // Linux: the desktop's own folders (named in its language), from user-dirs.dirs.
    fun xdg(key: String, usual: String): File {
        val conf = File(env("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() } ?: File(home, ".config").path, "user-dirs.dirs")
        val line = runCatching { conf.readLines() }.getOrDefault(emptyList()).firstOrNull { it.trim().startsWith("$key=") }
        val v = line?.substringAfter('=')?.trim()?.trim('"')?.replace("\$HOME", home.path)?.takeIf { it.startsWith("/") && it.trimEnd('/') != home.path.trimEnd('/') }
        return v?.let(::File) ?: File(home, usual)
    }
    val system = when {
        os.startsWith("Mac") -> listOf(File(home, "Downloads") to Folder.Downloads.label, File(home, "Movies") to Folder.Movies.label)
        os.startsWith("Win") -> listOf(File(env("USERPROFILE") ?: home.path, "Downloads") to Folder.Downloads.label, File(env("USERPROFILE") ?: home.path, "Videos") to Folder.Videos.label)
        else -> listOf(xdg("XDG_DOWNLOAD_DIR", "Downloads") to Folder.Downloads.label, xdg("XDG_VIDEOS_DIR", "Videos") to Folder.Videos.label)
    }.filter { it.first.isDirectory }.map { (f, name) -> KeepPlace(File(f, "CineXDR+").path, name, shared = true) }
    val mine = chosen.map(::File).filter { it.isDirectory }.map { KeepPlace(it.path, it.name.ifEmpty { it.path }, shared = true) }
    return (listOf(KeepPlace(own.path, Folder.Own.label)) + system + mine).distinctBy { it.path }
}

/** The engine runs beside the app, as its own java process, so a source can't freeze the window. */
class DesktopPlatform(private val dir: File, private val engineJars: File, private val scope: CoroutineScope) : Platform {
    override suspend fun youTube(id: String, audioOnly: Boolean): YouTubeMedia? = NewPipeYouTube.media(id, audioOnly)
    override val isTv = false
    override val lowMemory = false
    // Before the first client is made: each keeps the way to a proxy there was then.
    init { Proxies.install() }
    private val http = OkHttpClient()
    private var mirror = false
    private fun by(url: String) = if (mirror) mirrored(url) else url
    override fun network(prefs: Prefs) {
        mirror = prefs.mirror
        val to = proxyAt(prefs.proxy)
        if (proxyTold && to == Proxying.now) return
        val was = proxyTold; proxyTold = true; Proxying.now = to
        // The engine follows the file as it changes; the browser is started again with it, where it runs.
        Proxies.write(File(dir, "engine/proxy.txt"), to)
        if (was) web.proxyChanged()
    }
    private var proxyTold = false
    override val hasDns = false
    override val hasProxy = true
    internal val scripts by lazy { Scripts(http).also { it.clearance = browsing::clear; it.captcha = browsing::captcha } }
    override suspend fun sky(setup: List<String>, code: String, call: String, timeoutMs: Long) = scripts.sky(setup, code, call, timeoutMs)
    override suspend fun readBytes(path: String) = withContext(Dispatchers.IO) { File(path).takeIf { it.isFile }?.readBytes() }
    override suspend fun nuvio(polyfill: String, code: String, id: String, settings: String, tmdbKey: String, call: String, timeoutMs: Long) = scripts.nuvio(polyfill, code, id, settings, tmdbKey, call, timeoutMs)
    override fun bars(light: Boolean, hidden: Boolean) {}
    private val web = WebHelper(scope, dir)
    private val browsing = Browsing(web, scope, ::now) { method, params -> runCatching { Json.parseToJsonElement(engine(buildJsonObject { put("id", 1); put("method", method); put("params", params) }.toString())).jsonObject }.getOrNull() }
    override val checks: List<Check> get() = browsing.waiting
    override suspend fun openCheck(check: Check) = browsing.show(check)
    override suspend fun visit(url: String, agent: String?) = browsing.visit(url, agent)
    override val inside get() = web.inside
    override fun personWaits(on: Boolean) = browsing.personWaits(on)
    override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = withContext(Dispatchers.IO) {
        val r = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) }; val b = body?.let { okhttp3.RequestBody.create(null, it.encodeToByteArray()) }; if (method != null) method(method, b) else if (b != null) post(b) }.build()
        http.newCall(r).execute().use { Answer(it.code, it.body.bytes()) }
    }
    override suspend fun secret(name: String) = withContext(Dispatchers.IO) { File(dir, "$name.secret").takeIf { it.exists() }?.readText() }
    override suspend fun keepSecret(name: String, text: String?) { withContext(Dispatchers.IO) { val f = File(dir, "$name.secret"); if (text == null) f.delete() else { dir.mkdirs(); f.createNewFile(); f.setReadable(false, false); f.setReadable(true, true); f.writeText(text) } } }
    override val canSignIn get() = web.there
    override suspend fun signIn(name: String, url: String, back: String) = browsing.signIn(name, url, back)
    override fun socket(url: String, onText: (String) -> Unit, onEnd: (Int) -> Unit) = openSocket(http, url, onText, onEnd)
    override val deviceName = System.getProperty("os.name").let { if (it.startsWith("Mac")) "Mac" else if (it.startsWith("Win")) "Windows" else "Linux" } + " · CineXDR+"
    override suspend fun unzip(bytes: ByteArray) = withContext(Dispatchers.IO) {
        val out = ArrayList<Pair<String, ByteArray>>()
        runCatching { java.util.zip.ZipInputStream(bytes.inputStream()).use { z ->
            // Subtitles are small: nothing here may grow without end.
            while (out.size < 200) { val e = z.nextEntry ?: break; if (!e.isDirectory) { val b = java.io.ByteArrayOutputStream(); val part = ByteArray(16384); while (b.size() < 8 shl 20) { val n = z.read(part); if (n < 0) break; b.write(part, 0, n) }; out += e.name to b.toByteArray() } }
        } }
        out.toList()
    }
    override suspend fun keep(name: String, bytes: ByteArray) = withContext(Dispatchers.IO) { val f = File(dir, "subtitles").apply { mkdirs() }.resolve("${System.currentTimeMillis()}-$name"); f.writeBytes(bytes); f.toURI().toString() }
    private val ids = AtomicInteger(1)
    private val waiting = ConcurrentHashMap<Int, CompletableDeferred<String>>()
    private var process: Process? = null

    /** CloudStream extensions' settings, as the engine keeps them; what comes from elsewhere goes in before it starts. */
    private val prefFiles by lazy {
        val at = File(dir, "engine/shared_prefs")
        PrefFiles({ at.list()?.toList().orEmpty() }, { n -> File(if ('/' in n) dir else at, n.substringAfterLast('/')).takeIf { it.isFile }?.readText(Charsets.ISO_8859_1) },
            { n, t -> val f = File(if ('/' in n) dir else at, n.substringAfterLast('/')); f.parentFile.mkdirs(); f.writeText(t, Charsets.ISO_8859_1) }, "/engine-prefs-waiting.json")
    }
    override suspend fun extensionPrefs() = withContext(Dispatchers.IO) { runCatching { prefFiles.all() }.getOrNull() }
    override suspend fun setExtensionPrefs(store: String, values: Map<String, String?>): Boolean {
        // The engine running sets them itself, so the extension has them at once; else they go into its files before it starts.
        if (process?.isAlive == true && prefsTaken(runCatching { engine(setPrefsCall(store, values)) }.getOrDefault(""))) {
            withContext(Dispatchers.IO) { synchronized(this@DesktopPlatform) { runCatching { prefFiles.applied(store, values.keys) } } }; return true
        }
        return withContext(Dispatchers.IO) { synchronized(this@DesktopPlatform) { prefFiles.set(store, values, process?.isAlive == true) } }
    }
    @Synchronized private fun process(): Process = process?.takeIf { it.isAlive } ?: run {
        runCatching { prefFiles.beforeStart() }
        // A packaged app has no java of its own to call: it starts itself as the engine.
        val java = File(System.getProperty("java.home"), if (System.getProperty("os.name").startsWith("Win")) "bin/java.exe" else "bin/java")
        // The launcher itself: on Linux the process says it is java, and the launcher is bin/CineXDR+ beside lib/app/resources.
        val linuxLauncher = System.getProperty("compose.application.resources.dir")?.let { File(it, "../../../bin/CineXDR+").canonicalFile }?.takeIf { onLinux && it.canExecute() }
        val self = linuxLauncher?.path ?: ProcessHandle.current().info().command().orElse("")
        val heap = engineHeapMb(computerMemory())
        val line = if (java.exists() && engineJars.listFiles().orEmpty().any { it.extension == "jar" }) listOf(java.path, "-Xmx${heap}m", "-Dfile.encoding=UTF-8", "-cp", System.getProperty("java.class.path"), EngineLoader::class.java.name, engineJars.path, File(dir, "engine").path) else listOf(self, "--engine", File(dir, "engine").path)
        ProcessBuilder(line).apply {
            fresh()
            // Started as itself, the engine has the app's -Xmx700m from its launcher: _JAVA_OPTIONS comes after it, and wins.
            environment()["_JAVA_OPTIONS"] = listOfNotNull(environment()["_JAVA_OPTIONS"], "-Xmx${heap}m -XX:G1PeriodicGCInterval=60000").joinToString(" ")
        }
            .redirectError(System.getenv("CINEXDR_ENGINE_LOG")?.let { ProcessBuilder.Redirect.appendTo(File(it)) } ?: ProcessBuilder.Redirect.DISCARD).start().also { p ->
                process = p
                Runtime.getRuntime().addShutdownHook(Thread { p.destroy() })
                Thread { p.inputStream.bufferedReader(Charsets.UTF_8).forEachLine(::onLine); waiting.values.forEach { it.completeExceptionally(IOException("The engine stopped")) }; waiting.clear() }.apply { isDaemon = true }.start()
            }
    }
    private val idAt = Regex("\"id\":(\\d+)")
    private fun onLine(line: String) {
        if (line.startsWith("{\"event\"")) {
            val o = runCatching { Json.parseToJsonElement(line).jsonObject }.getOrNull() ?: return
            scope.launch { if (line.contains("\"webRequest\"")) browsing.event(o) else own.event(o) }
            return
        }
        val id = idAt.find(line.take(40))?.groupValues?.get(1)?.toInt() ?: return
        waiting.remove(id)?.complete(line)
    }
    override suspend fun engine(request: String): String = withContext(Dispatchers.IO) {
        val id = ids.getAndIncrement(); val done = CompletableDeferred<String>(); waiting[id] = done
        val p = process()
        synchronized(p) { p.outputStream.write((request.replaceFirst("\"id\":1", "\"id\":$id") + "\n").toByteArray(Charsets.UTF_8)); p.outputStream.flush() }
        done.await()
    }
    /** Manga extensions run in the engine's process, where the engine's folder has the manga host (lib/manga). */
    override val reads get() = File(engineJars, "manga").isDirectory
    override val readsJars = true
    override suspend fun manga(request: String): String? {
        if (!reads) return null
        val line = engine(buildJsonObject { put("id", 1); put("method", "manga"); putJsonObject("params") { put("request", request) } }.toString())
        val o = Json.parseToJsonElement(line).jsonObject
        return (o["result"] ?: o["error"]?.let { e -> buildJsonObject { put("error", (e as? JsonObject)?.get("message") ?: e) } })?.toString()
    }
    private val saver by lazy { Saver(http) { null } }
    override val caster: Caster? by lazy { DesktopCaster(CastRelay { saver.clientFor(it) }) }
    private suspend fun relay(url: String, headers: Map<String, String>, of: String, always: Boolean = false) = engineRelay(::engine, url, headers, of, always)
    override suspend fun save(stream: Stream, dir: String, name: String, most: Int, wants: (String, String) -> Boolean, told: (Long, Long, Float) -> Unit) =
        saver.save(relay(stream.url, requestHeaders(stream.headers, emptyMap(), AGENT), stream.url) ?: stream.url, stream.type == "M3U8", requestHeaders(stream.headers, emptyMap(), AGENT), java.io.File(dir), name, most, 4, wants, told).path
    override suspend fun saveText(text: Subtitle, of: Stream, path: String) = withContext(Dispatchers.IO) {
        // A source may keep its subtitles unreadable, and make them out as they come.
        val client = saver.clientFor(of.url); val by = relay(text.url, requestHeaders(subtitleHeaders(text.headers, of.headers, emptyList()).first(), emptyMap(), AGENT), of.url) ?: text.url
        subtitleHeaders(text.headers, of.headers, emptyList()).any { h -> runCatching {
            client.newCall(Request.Builder().url(by).apply { requestHeaders(h, emptyMap(), AGENT).forEach { (k, v) -> header(k, v) } }.build()).execute().use { r -> if (!r.isSuccessful) false else { val b = r.body.bytes(); if (b.isEmpty() || b.size > 8_000_000) false else { java.io.File(path).writeBytes(b); true } } }
        }.getOrDefault(false) }
    }
    override suspend fun deleteTree(dir: String) { withContext(Dispatchers.IO) { java.io.File(dir).deleteRecursively() } }
    override suspend fun joinSaved(path: String, name: String) = withContext(Dispatchers.IO) { joinKept(java.io.File(path).parentFile, name)?.path }
    override suspend fun filesIn(dir: String) = withContext(Dispatchers.IO) { java.io.File(dir).listFiles().orEmpty().filter { it.isFile }.map { it.path } }
    override suspend fun deleteIfEmpty(dir: String) { withContext(Dispatchers.IO) { java.io.File(dir).let { if (it.isDirectory && it.list().isNullOrEmpty()) it.delete() } } }
    override suspend fun treeBytes(dir: String) = withContext(Dispatchers.IO) { java.io.File(dir).listFiles()?.sumOf { it.length() } ?: 0L }
    override fun fileThere(path: String) = java.io.File(path).let { it.isFile && it.length() > 0 }
    // A download's folder is made as it begins; a place only offered (in Downloads, Videos) isn't until something is kept in it: the nearest folder there is tells.
    override fun freeBytes(path: String) = runCatching { File(path).let { f -> if (places().none { it.path == path }) f.mkdirs(); generateSequence(f.absoluteFile) { it.parentFile }.first { it.isDirectory }.usableSpace } }.getOrDefault(-1L)
    /** The folders of the person's own that were chosen, the last first. */
    private val chosenFile get() = File(dir, "folders.txt")
    private fun chosen() = runCatching { chosenFile.readLines().filter { it.isNotBlank() } }.getOrDefault(emptyList())
    override fun places() = computerPlaces(System.getProperty("os.name").orEmpty(), File(System.getProperty("user.home")), File(dir, "downloads"), chosen())
    override fun mayKeep(place: KeepPlace) { runCatching { File(place.path).mkdirs() } }
    override val canPickFolder get() = true
    override fun pickFolder(onPicked: (KeepPlace?) -> Unit): Boolean {
        javax.swing.SwingUtilities.invokeLater {
            val f = if (System.getProperty("os.name").orEmpty().startsWith("Mac")) {
                // A Mac's own panel, choosing folders rather than files.
                System.setProperty("apple.awt.fileDialogForDirectories", "true")
                try { val d = java.awt.FileDialog(null as java.awt.Frame?, tr("Choose another folder"), java.awt.FileDialog.LOAD); d.isVisible = true; d.file?.let { File(d.directory, it) } }
                finally { System.setProperty("apple.awt.fileDialogForDirectories", "false") }
            } else {
                val c = javax.swing.JFileChooser(File(System.getProperty("user.home"))).apply { fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY; dialogTitle = tr("Choose another folder") }
                if (c.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) c.selectedFile else null
            }
            if (f != null) scope.launch {
                val ok = withContext(Dispatchers.IO) { f.isDirectory && f.canWrite() && runCatching { chosenFile.writeText((listOf(f.path) + chosen().filter { it != f.path }).take(4).joinToString("\n")) }.isSuccess }
                onPicked(if (ok) places().firstOrNull { it.path == f.path } else null)
            }
        }
        return true
    }
    override fun showFolder(path: String) = runCatching {
        val f = File(path).apply { mkdirs() }
        val os = System.getProperty("os.name").orEmpty()
        ProcessBuilder(when { os.startsWith("Mac") -> listOf("open", f.path); os.startsWith("Win") -> listOf("explorer", f.path); else -> listOf("xdg-open", f.path) }).start(); true
    }.getOrDefault(false)
    override suspend fun clockOff(url: String) = withContext(Dispatchers.IO) {
        runCatching { http.newBuilder().cache(null).callTimeout(10, java.util.concurrent.TimeUnit.SECONDS).build().newCall(Request.Builder().url(by(url)).head().build()).execute().use { r -> r.headers.getDate("Date")?.let { now() - it.time } } }.getOrNull()
    }
    override suspend fun fetch(url: String) = withContext(Dispatchers.IO) { http.newCall(Request.Builder().url(by(url)).build()).execute().use { if (!it.isSuccessful) throw IOException("HTTP ${it.code}"); it.body.string() } }
    override suspend fun follow(url: String) = withContext(Dispatchers.IO) {
        val client = http.newBuilder().callTimeout(12, java.util.concurrent.TimeUnit.SECONDS).followRedirects(false).build()
        var at = url
        // Step by step, so a step that leads to GitHub can go by its mirror; the address stays GitHub's.
        repeat(8) {
            // Short-link sites leave what isn't a browser waiting.
            client.newCall(Request.Builder().url(by(at)).header("User-Agent", "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Safari/537.36").build()).execute().use { r ->
                if (!r.isRedirect) { if (!r.isSuccessful) throw IOException("HTTP ${r.code}"); return@withContext at to r.body.string() }
                val next = r.header("Location")?.let { r.request.url.resolve(it) }?.toString() ?: throw IOException("HTTP ${r.code}")
                at = next
            }
        }
        throw IOException("HTTP 310")
    }
    override suspend fun download(url: String, name: String) = withContext(Dispatchers.IO) {
        val out = File(File(dir, "plugins").apply { mkdirs() }, name)
        http.newCall(Request.Builder().url(by(url)).build()).execute().use { r -> if (!r.isSuccessful) throw IOException("HTTP ${r.code}"); out.outputStream().use { r.body.byteStream().copyTo(it) } }
        out.path
    }
    override suspend fun delete(path: String) { withContext(Dispatchers.IO) { File(path).delete() } }
    override suspend fun read(name: String) = withContext(Dispatchers.IO) { File(dir, name).takeIf { it.exists() }?.readText() }
    override suspend fun write(name: String, text: String) = withContext(Dispatchers.IO) { synchronized(writing) {
        dir.mkdirs(); val t = File(dir, "$name.tmp"); t.writeText(text)
        // Renaming can't replace a file on Windows, and something there may be looking at it for a moment.
        for (n in 1..6) try { java.nio.file.Files.move(t.toPath(), File(dir, name).toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE); break } catch (e: IOException) { if (n == 6) System.err.println("Not saved: $name: $e") else Thread.sleep(60L * n) }
    } }
    private val writing = Any()
    override fun now() = System.currentTimeMillis()
    override fun today() = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
    override fun todayAt() = java.text.SimpleDateFormat("yyyy-MM-dd-HH-mm-ss", java.util.Locale.US).format(java.util.Date())
    override val language: String get() = java.util.Locale.getDefault().toLanguageTag()
    override val voice: Voice? by lazy { OnlineVoice(desktopVoice(), DesktopSound(), File(System.getProperty("java.io.tmpdir"), "cinexdr-voice")) { java.util.Locale.getDefault().toLanguageTag() } }
    override val hour get() = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    private val backs = mutableStateListOf<() -> Unit>()
    fun back() { backs.lastOrNull()?.invoke() }
    @Composable override fun BackHandler(enabled: Boolean, onBack: () -> Unit) {
        val latest by rememberUpdatedState(onBack)
        if (enabled) DisposableEffect(Unit) { val f = { latest() }; backs += f; onDispose { backs -= f } }
    }
    // The window itself becomes the small one, over the others: Main.kt makes it so.
    override val canFloat = true
    override var floating by mutableStateOf(false)
    override fun float() { floating = true }
    override fun unfloat() { floating = false }
    /** The app's window, for moving it from within (Main.kt sets it). */
    var window: java.awt.Window? = null
    private var dragFrom: Pair<java.awt.Point, java.awt.Point>? = null
    /** Windows' small window has no frame, so no edges of the system's: these are drawn in it (CINEXDR_EDGES=1 tries them elsewhere). */
    private val ownEdges = System.getProperty("os.name").startsWith("Win") || System.getenv("CINEXDR_EDGES") == "1"
    @Composable override fun SmallWindowEdges(modifier: Modifier) {
        if (!ownEdges) return
        val w = window ?: return
        androidx.compose.foundation.layout.Box(modifier) {
            // Where it is held: which sides follow the mouse (-1 the left or top, 1 the right or bottom, 0 neither).
            for ((x, y) in listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1, -1 to -1, 1 to -1, -1 to 1, 1 to 1)) {
                val cursor = java.awt.Cursor(when (x to y) { -1 to 0 -> java.awt.Cursor.W_RESIZE_CURSOR; 1 to 0 -> java.awt.Cursor.E_RESIZE_CURSOR; 0 to -1 -> java.awt.Cursor.N_RESIZE_CURSOR; 0 to 1 -> java.awt.Cursor.S_RESIZE_CURSOR
                    -1 to -1 -> java.awt.Cursor.NW_RESIZE_CURSOR; 1 to -1 -> java.awt.Cursor.NE_RESIZE_CURSOR; -1 to 1 -> java.awt.Cursor.SW_RESIZE_CURSOR; else -> java.awt.Cursor.SE_RESIZE_CURSOR })
                val thick = 8.dp; val corner = 16.dp
                val place = when { x != 0 && y != 0 -> Modifier.size(corner); x != 0 -> Modifier.width(thick).fillMaxHeight().padding(vertical = corner); else -> Modifier.height(thick).fillMaxWidth().padding(horizontal = corner) }
                val at = when (x to y) { -1 to 0 -> Alignment.CenterStart; 1 to 0 -> Alignment.CenterEnd; 0 to -1 -> Alignment.TopCenter; 0 to 1 -> Alignment.BottomCenter
                    -1 to -1 -> Alignment.TopStart; 1 to -1 -> Alignment.TopEnd; -1 to 1 -> Alignment.BottomStart; else -> Alignment.BottomEnd }
                var from by remember { mutableStateOf<Pair<java.awt.Point, java.awt.Rectangle>?>(null) }
                androidx.compose.foundation.layout.Box(Modifier.align(at).then(place).pointerHoverIcon(androidx.compose.ui.input.pointer.PointerIcon(cursor)).pointerInput(x, y) {
                    detectDragGestures(onDragStart = { from = (java.awt.MouseInfo.getPointerInfo()?.location ?: return@detectDragGestures) to w.bounds }, onDragEnd = { from = null }) { c, _ ->
                        c.consume()
                        val (mouse, was) = from ?: return@detectDragGestures
                        val now = java.awt.MouseInfo.getPointerInfo()?.location ?: return@detectDragGestures
                        w.bounds = smallResized(was, now.x - mouse.x, now.y - mouse.y, x, y, (shown?.ratio ?: (16f / 9f)).toDouble())
                    }
                })
            }
        }
    }
    // By where the mouse is on the screen, so the screen's own scale doesn't matter.
    override fun dragWindow(start: Boolean) {
        val w = window ?: return; val at = java.awt.MouseInfo.getPointerInfo()?.location ?: return
        if (start) { dragFrom = at to w.location; return }
        val (mouse, was) = dragFrom ?: return
        w.setLocation(was.x + at.x - mouse.x, was.y + at.y - mouse.y)
    }
    override fun playElsewhere(stream: Stream, subtitles: List<Subtitle>, title: String, atMs: Long, player: String?, onBack: (Long, Long) -> Unit) = false
    private val music by lazy { MpvAudio({ JvmMpv.make() }, "CineXDR/$APP_VERSION", desktopControls()) }
    override fun audio(): AudioOut? = music
    override val buffers = listOf(100, 200, 400, 800)
    override val metered = false
    // TorrServer, beside the app as a program of its own (tools/torrserver.sh puts it in native/): on a free port of this
    // computer's own, with a key made anew each time, handed over in its environment where other programs don't see it.
    private val torrServer: File? by lazy {
        val d = File(System.getProperty("cinexdr.native") ?: System.getProperty("compose.application.resources.dir")?.let { "$it/native" } ?: ".")
        File(d, if (System.getProperty("os.name").startsWith("Win")) "torrserver.exe" else "torrserver").takeIf { it.exists() }?.also { if (!it.canExecute()) it.setExecutable(true) }
    }
    override val torrents get() = torrServer != null
    private var torr: Pair<Process, TorrentServer>? = null
    private val torrLock = kotlinx.coroutines.sync.Mutex()
    override suspend fun torrentServer(): TorrentServer? = torrLock.withLock { withContext(Dispatchers.IO) {
        torr?.takeIf { it.first.isAlive }?.let { return@withContext it.second }
        val program = torrServer ?: return@withContext null
        val port = java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()).use { it.localPort }
        val token = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val keep = File(dir, "torrents").apply { mkdirs() }
        val p = ProcessBuilder(program.path, "-p", "$port", "-d", keep.path).directory(keep).redirectErrorStream(true).redirectOutput(File(keep, "server.log"))
            .apply { environment()["TORRSERVER_AUTH_TOKEN"] = token }.start()
        Runtime.getRuntime().addShutdownHook(Thread { p.destroy() })
        val server = TorrentServer("http://127.0.0.1:$port", token)
        // It answers once it is up.
        repeat(50) {
            if (!p.isAlive) return@withContext null
            if (runCatching { http.newCall(Request.Builder().url("${server.url}/echo").build()).execute().use { it.isSuccessful } }.getOrDefault(false)) { torr = p to server; return@withContext server }
            delay(200)
        }
        p.destroy(); null
    } }
    override suspend fun reach(stream: Stream): Reach = withContext(Dispatchers.IO) {
        try {
            val ask = Request.Builder().url(stream.url).apply { requestHeaders(stream.headers, emptyMap(), AGENT).forEach { (k, v) -> header(k, v) }; if (stream.type != "M3U8" && stream.type != "DASH") header("Range", "bytes=0-1023") }.build()
            val call = asking.newCall(ask)
            runInterruptible { call.execute() }.use { reachOf(it.code, it.header("Content-Type")) }
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { Reach.No }
    }
    private val asking by lazy { http.newBuilder().callTimeout(8, java.util.concurrent.TimeUnit.SECONDS).build() }
    override val hasMobile = false
    override suspend fun players() = emptyList<Pair<String, String>>()
    override val hasTouch = false
    override suspend fun pictureBytes() = withContext(Dispatchers.IO) { coil3.SingletonImageLoader.get(coil3.PlatformContext.INSTANCE).diskCache?.size ?: 0L }
    override suspend fun clearPictures() { withContext(Dispatchers.IO) { coil3.SingletonImageLoader.get(coil3.PlatformContext.INSTANCE).let { it.diskCache?.clear(); it.memoryCache?.clear() } } }
    override val version = APP_VERSION
    override val updatesFrom: String? get() = System.getProperty("cinexdr.updates")
    private val onMac = System.getProperty("os.name").startsWith("Mac")
    private val onLinux = System.getProperty("os.name").startsWith("Linux")
    /** The AppImage this runs from, if it does: the one file a Linux update replaces. */
    private val appImage get() = System.getenv("APPIMAGE")?.let { java.io.File(it) }?.takeIf { it.isFile }
    private val linuxArch = if (System.getProperty("os.arch").let { it == "aarch64" || it == "arm64" }) "arm64" else "x64"
    override fun updateFile(names: List<String>) = names.firstOrNull {
        if (onMac) Regex("cinexdr-macos-.*\\.zip").matches(it)
        else if (onLinux) appImage != null && Regex("cinexdr-linux-$linuxArch-.*\\.AppImage").matches(it)
        else Regex("cinexdr-windows-x64-.*\\.zip").matches(it)
    }
    /** The new one comes down beside the app; once this one has closed, a small script puts it in its place and opens it. */
    /** Linux: the new AppImage beside the old one, then in its place (a running file can be replaced there), and opened. */
    private fun updateAppImage(url: String, told: (Float) -> Unit): String? {
        val now = appImage ?: return cantUpdateHere()
        val dir = now.parentFile ?: return cantUpdateHere()
        if (!dir.canWrite()) return cantWriteHere()
        val next = java.io.File(dir, ".${now.name}.new")
        http.newCall(okhttp3.Request.Builder().url(url).header("User-Agent", "CineXDR/$APP_VERSION").build()).execute().use { r ->
            if (!r.isSuccessful) return tr("The update didn't download")
            val total = r.body.contentLength(); var got = 0L
            r.body.byteStream().use { i -> next.outputStream().use { o -> val b = ByteArray(256 * 1024); while (true) { val n = i.read(b); if (n < 0) break; o.write(b, 0, n); got += n; if (total > 0) told(got.toFloat() / total) } } }
        }
        next.setExecutable(true, false)
        if (!next.renameTo(now)) { next.delete(); return cantWriteHere() }
        // The engine and the web helper go first; the new version starts once this one is gone (else it would hand itself to it).
        ProcessHandle.current().descendants().forEach { it.destroy() }
        ProcessBuilder("/bin/sh", "-c", "while kill -0 ${ProcessHandle.current().pid()} 2>/dev/null; do sleep 0.2; done; exec \"$0\"", now.path).apply { fresh() }.inheritIO().start()
        Thread { Thread.sleep(2500); Runtime.getRuntime().halt(0) }.apply { isDaemon = true }.start()
        kotlin.system.exitProcess(0)
    }

    override suspend fun update(url: String, told: (Float) -> Unit): String? = withContext(Dispatchers.IO) {
        if (onLinux) return@withContext updateAppImage(url, told)
        val self = ProcessHandle.current().info().command().orElse("")
        // Windows: only a folder that is CineXDR+'s own as it was unpacked (its exe, app\CineXDR.cfg and runtime) is updated.
        val home = if (onMac) self.substringBefore("/Contents/MacOS/", "").takeIf { it.endsWith(".app") }
            else java.io.File(self).parentFile?.takeIf { java.io.File(it, "CineXDR.exe").isFile && java.io.File(it, "app/CineXDR.cfg").isFile && java.io.File(it, "runtime").isDirectory }?.path
        if (home.isNullOrEmpty()) return@withContext cantUpdateHere()
        if (!java.io.File(home).parentFile.canWrite()) return@withContext cantWriteHere()
        val work = java.io.File(System.getProperty("java.io.tmpdir"), "cinexdr-update").apply { deleteRecursively(); mkdirs() }
        val zip = java.io.File(work, "new.zip")
        http.newCall(okhttp3.Request.Builder().url(url).header("User-Agent", "CineXDR/$APP_VERSION").build()).execute().use { r ->
            if (!r.isSuccessful) return@withContext tr("The update didn't download")
            val total = r.body.contentLength(); var got = 0L
            r.body.byteStream().use { i -> zip.outputStream().use { o -> val b = ByteArray(256 * 1024); while (true) { val n = i.read(b); if (n < 0) break; o.write(b, 0, n); got += n; if (total > 0) told(got.toFloat() / total) } } }
        }
        val out = java.io.File(work, "new").apply { mkdirs() }
        if (onMac) { if (ProcessBuilder("/usr/bin/ditto", "-x", "-k", zip.path, out.path).start().waitFor() != 0) return@withContext tr("The update didn't download") }
        else java.util.zip.ZipInputStream(zip.inputStream()).use { z -> while (true) { val e = z.nextEntry ?: break; val f = java.io.File(out, e.name); if (!f.canonicalPath.startsWith(out.canonicalPath)) continue; if (e.isDirectory) f.mkdirs() else { f.parentFile.mkdirs(); f.outputStream().use { z.copyTo(it) } } } }
        val pid = ProcessHandle.current().pid()
        if (onMac) {
            val app = out.listFiles()?.firstOrNull { it.name.endsWith(".app") } ?: return@withContext tr("The update didn't download")
            val script = java.io.File(work, "swap.sh")
            script.writeText("""#!/bin/sh
while /usr/bin/pgrep -f "$home/Contents/MacOS/" >/dev/null; do sleep 0.3; done
rm -rf "$home.old"
mv "$home" "$home.old" && /usr/bin/ditto "${app.path}" "$home" && rm -rf "$home.old" || { rm -rf "$home"; mv "$home.old" "$home"; }
/usr/bin/xattr -cr "$home"
/usr/bin/open "$home"
""")
            ProcessBuilder("/bin/sh", "-c", "nohup /bin/sh '${script.path}' >/dev/null 2>&1 &").start().waitFor()
        } else {
            val app = out.listFiles()?.firstOrNull { java.io.File(it, "CineXDR.exe").exists() } ?: return@withContext tr("The update didn't download")
            val script = java.io.File(work, "swap.cmd")
            // Only the app's own parts are replaced (app, runtime, the exe): never the folder as a whole, which a person may
            // have unpacked into one holding other things (their downloads, AppData, CineXDR+'s own data), and a mirror of it
            // would delete all of those.
            val copy = "/MIR /R:20 /W:1 /NFL /NDL /NJH /NJS /NP >nul"
            script.writeText("@echo off\r\n:wait\r\ntasklist /FI \"PID eq $pid\" | find \"$pid\" >nul && (timeout /t 1 /nobreak >nul & goto wait)\r\n" +
                "robocopy \"${app.path}\\app\" \"$home\\app\" $copy\r\n" +
                "robocopy \"${app.path}\\runtime\" \"$home\\runtime\" $copy\r\n" +
                "copy /y \"${app.path}\\CineXDR.exe\" \"$home\\CineXDR.exe\" >nul\r\n" +
                "start \"\" \"$home\\CineXDR.exe\"\r\n")
            ProcessBuilder("cmd", "/c", "start", "\"\"", "/min", script.path).start()
        }
        delay(400)
        // Its engine and player go with it; should anything hold the way out, it goes regardless.
        ProcessHandle.current().descendants().forEach { it.destroy() }
        Thread { Thread.sleep(2500); Runtime.getRuntime().halt(0) }.apply { isDaemon = true }.start()
        kotlin.system.exitProcess(0)
    }
    // A window that stops answering is written down, with what each thread was doing, so a freeze can be found from its report.
    private val hangs get() = File(dir, "hangs")
    override suspend fun logs() = withContext(Dispatchers.IO) {
        hangs.listFiles().orEmpty().sortedBy { it.name }.takeLast(3).flatMap { f -> runCatching { f.readLines() }.getOrDefault(emptyList()) }.takeLast(1500)
    }
    private fun watchWindow() {
        if (java.awt.GraphicsEnvironment.isHeadless()) return
        // The app as packaged, or asked for (its own test): not in tests, whose window is held on purpose.
        if (System.getProperty("compose.application.resources.dir") == null && System.getProperty("cinexdr.watchWindow") != "1") return
        val answered = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
        Thread({
            var written = false
            while (true) {
                runCatching { Thread.sleep(1000) }
                java.awt.EventQueue.invokeLater { answered.set(System.currentTimeMillis()) }
                val held = System.currentTimeMillis() - answered.get()
                if (held < 6000) { written = false; continue }
                if (written) continue
                written = true
                runCatching {
                    hangs.mkdirs()
                    hangs.listFiles().orEmpty().sortedBy { it.name }.dropLast(4).forEach { it.delete() }
                    val all = Thread.getAllStackTraces().entries.sortedByDescending { it.key.name.startsWith("AWT-EventQueue") }
                    val text = buildString {
                        appendLine("CineXDR+ $APP_VERSION on ${System.getProperty("os.name")} ${System.getProperty("os.version")}: the window didn't answer for ${held / 1000} s, ${java.time.LocalDateTime.now().withNano(0)}")
                        for ((t, at) in all) { appendLine("${t.name} (${t.state})"); at.take(40).forEach { appendLine("    at $it") } }
                    }
                    File(hangs, "hang-${System.currentTimeMillis()}.txt").writeText(text)
                    System.err.println(text)
                }
            }
        }, "window-watch").apply { isDaemon = true; start() }
    }
    private suspend fun engineAsk(method: String, params: JsonObject): JsonObject = Json.parseToJsonElement(engine(buildJsonObject { put("id", 1); put("method", method); put("params", params) }.toString())).jsonObject
    override val own = OwnScreens(scope, ::engineAsk)
    init { watchWindow() }
    init { own.onCopy = { copy(it) } }
    override fun copy(text: String) = runCatching { java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(text), null) }.isSuccess
    override val notes: Map<String, String> get() = own.notes
    override fun showNotes(path: String) { own.notes.remove(path); own.open(path) }
    override suspend fun showSupport(path: String) = (path in own.notes).also { if (it) showNotes(path) }
    override var onSettingsClosed: ((String) -> Unit)?
        get() = own.onClosed
        set(v) { own.onClosed = v }
    override suspend fun tip(path: String) = withContext(Dispatchers.IO) { tipIn(path) }
    override val hasWindow = true
    // Tests (cinexdr.discord=off, set by Gradle for them) never reach the Discord running on this computer: a fake song would show as the owner's.
    private val discord = Discord(if (System.getProperty("cinexdr.discord") == "off") "" else TrackerIds.discord, scope)
    override fun showing(s: Showing?) = discord.show(s)
    override val tellsDiscord = TrackerIds.discord.isNotEmpty()
    override fun openPage(url: String) = runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)); true }.getOrDefault(false)
    override fun pickSubtitle(onPicked: (Subtitle) -> Unit): Boolean {
        javax.swing.SwingUtilities.invokeLater {
            val d = java.awt.FileDialog(null as java.awt.Frame?, "", java.awt.FileDialog.LOAD)
            d.setFilenameFilter { _, n -> n.substringAfterLast('.').lowercase() in setOf("srt", "ass", "ssa", "vtt", "ttml", "sub") }
            d.isVisible = true
            val f = d.file?.let { File(d.directory, it) }
            if (f != null && f.isFile) onPicked(Subtitle(f.nameWithoutExtension.take(40), f.toURI().toString(), emptyMap(), f.extension.lowercase()))
        }
        return true
    }
    override suspend fun findServers() = withContext(Dispatchers.IO) { discoverServers() }
    override fun share(address: String, path: String, user: String, password: String): Folders = SmbFolders(address, path, user, password)
    override fun pickTorrent(onPicked: (String, ByteArray) -> Unit): Boolean {
        javax.swing.SwingUtilities.invokeLater {
            val d = java.awt.FileDialog(null as java.awt.Frame?, "", java.awt.FileDialog.LOAD)
            d.setFilenameFilter { _, n -> n.endsWith(".torrent", true) }
            d.isVisible = true
            val f = d.file?.let { File(d.directory, it) }
            if (f != null && f.isFile && f.length() < 20_000_000) { val b = f.readBytes(); scope.launch { onPicked(f.nameWithoutExtension, b) } }
        }
        return true
    }
    override fun pickBytes(ends: Set<String>, onPicked: (ByteArray) -> Unit): Boolean {
        javax.swing.SwingUtilities.invokeLater {
            val d = java.awt.FileDialog(null as java.awt.Frame?, "", java.awt.FileDialog.LOAD)
            if (ends.isNotEmpty()) d.setFilenameFilter { _, n -> ends.any { n.endsWith(it, true) } }
            d.isVisible = true
            val f = d.file?.let { File(d.directory, it) }
            if (f != null && f.isFile && f.length() in 1 until 200_000_000) { val b = f.readBytes(); scope.launch { onPicked(b) } }
        }
        return true
    }
    override fun pickPicture(onPicked: (ByteArray) -> Unit): Boolean {
        javax.swing.SwingUtilities.invokeLater {
            val d = java.awt.FileDialog(null as java.awt.Frame?, "", java.awt.FileDialog.LOAD)
            File(System.getProperty("user.home"), "Pictures").takeIf { it.isDirectory }?.let { d.directory = it.path }
            d.setFilenameFilter { _, n -> n.substringAfterLast('.').lowercase() in setOf("jpg", "jpeg", "png", "gif", "webp", "bmp") }
            d.isVisible = true
            val f = d.file?.let { File(d.directory, it) }
            if (f != null && f.isFile && f.length() < 60_000_000) { val b = f.readBytes(); scope.launch { onPicked(b) } }
        }
        return true
    }
    override fun pickVideo(onPicked: (String, String) -> Unit): Boolean {
        javax.swing.SwingUtilities.invokeLater {
            val d = java.awt.FileDialog(null as java.awt.Frame?, "", java.awt.FileDialog.LOAD)
            d.setFilenameFilter { _, n -> n.substringAfterLast('.').lowercase() in playableEnds }
            d.isVisible = true
            val f = d.file?.let { File(d.directory, it) }
            if (f != null && f.isFile) scope.launch { onPicked(f.nameWithoutExtension, f.toURI().toString()) }
        }
        return true
    }
    override fun saveFile(name: String, text: String, onSaved: () -> Unit): Boolean {
        javax.swing.SwingUtilities.invokeLater {
            val d = java.awt.FileDialog(null as java.awt.Frame?, "", java.awt.FileDialog.SAVE)
            File(System.getProperty("user.home"), "Downloads").takeIf { it.isDirectory }?.let { d.directory = it.path }
            d.file = name
            d.isVisible = true
            val f = d.file?.let { File(d.directory, it) }
            if (f != null && runCatching { f.writeText(text) }.isSuccess) scope.launch { onSaved() }
        }
        return true
    }
    override fun pickText(onPicked: (String) -> Unit): Boolean {
        javax.swing.SwingUtilities.invokeLater {
            val d = java.awt.FileDialog(null as java.awt.Frame?, "", java.awt.FileDialog.LOAD)
            d.isVisible = true
            val f = d.file?.let { File(d.directory, it) }
            if (f != null && f.isFile && f.length() < 20_000_000) { val text = f.readText(); scope.launch { onPicked(text) } }
        }
        return true
    }
    override fun fullScreen(on: Boolean) {}
    /** What keeps the screen on while a manga is read: a Mac's caffeinate, Linux's systemd-inhibit; on Windows, a thread that told the system so. */
    private var awake: Any? = null
    override fun keepAwake(on: Boolean) {
        when (val a = awake) { is Process -> a.destroy(); is Thread -> a.interrupt() }
        awake = null
        if (!on) return
        val pid = ProcessHandle.current().pid().toString()
        awake = when {
            onMac -> runCatching { ProcessBuilder("caffeinate", "-d", "-i", "-w", pid).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start() }.getOrNull()
            onLinux -> runCatching { ProcessBuilder("systemd-inhibit", "--what=idle", "--who=CineXDR+", "--why=Reading", "tail", "--pid=$pid", "-f", "/dev/null").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start() }.getOrNull()
            else -> Thread({
                // ES_CONTINUOUS | ES_DISPLAY_REQUIRED | ES_SYSTEM_REQUIRED, held by this thread until it is let go.
                val k = runCatching { com.sun.jna.NativeLibrary.getInstance("kernel32").getFunction("SetThreadExecutionState") }.getOrNull() ?: return@Thread
                k.invokeInt(arrayOf(0x80000003.toInt()))
                try { Thread.sleep(Long.MAX_VALUE) } catch (_: InterruptedException) {}
                k.invokeInt(arrayOf(0x80000000.toInt()))
            }, "awake").apply { isDaemon = true; start() }
        }
    }
    override var full by mutableStateOf(false)
    override fun toggleFull() { full = !full }
    override var keyed by mutableStateOf(false)
    override var onArrow: ((androidx.compose.ui.focus.FocusDirection) -> Unit)? = null
    override var loose: ((androidx.compose.ui.input.key.KeyEvent) -> Boolean)? = null
    override var topBar by mutableStateOf(androidx.compose.ui.unit.Dp(0f))
    private val soundFile get() = File(dir, "sound")
    private var loudness by mutableFloatStateOf(runCatching { File(dir, "sound").readText().toFloat() }.getOrDefault(1f).coerceIn(0f, 1f))
    override val sound get() = loudness
    private var shown: MpvVideo? = null
    fun shownNow() = shown
    override fun nudgeVolume(by: Float): Float {
        loudness = ((loudness + by).coerceIn(0f, 1f) * 100).toInt() / 100f
        shown?.loud(); scope.launch(Dispatchers.IO) { runCatching { dir.mkdirs(); soundFile.writeText("$loudness") } }
        return loudness
    }
    private val noArrow by lazy { androidx.compose.ui.input.pointer.PointerIcon(java.awt.Toolkit.getDefaultToolkit().createCustomCursor(java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB), java.awt.Point(0, 0), "none")) }
    override fun pointer(hidden: Boolean): Modifier = if (hidden) Modifier.pointerHoverIcon(noArrow) else Modifier
    override fun nudgeBrightness(by: Float) = 1f
    @Composable override fun rememberPlayer(bufferMb: Int, software: Boolean): Player = remember { mpvVideo(http, File(dir, "subtitles"), bufferMb, software, { loudness }, ::relay).also { shown = it } }
    @Composable override fun rememberPreview(): Player? = remember { mpvVideo(http, File(dir, "subtitles"), 16, false, { loudness }, ::relay, previews = false).also { it.quiet = true; it.mute(true) } }
    @Composable override fun Video(player: Player, modifier: Modifier) {
        val p = player as MpvVideo
        MpvPicture(p, modifier, fill = floating)
        val playing = p.playing
        DisposableEffect(playing) { val awake = if (playing) stayAwake() else null; onDispose { awake?.descendants()?.forEach { it.destroy() }; awake?.destroy() } }
    }
    /** The screen stays on while a video plays. */
    private fun stayAwake(): Process? {
        val pid = ProcessHandle.current().pid().toString()
        if (System.getProperty("os.name").startsWith("Mac")) return runCatching { ProcessBuilder("/usr/bin/caffeinate", "-d", "-w", pid).start() }.getOrNull()
        if (!System.getProperty("os.name").startsWith("Linux")) return null
        // GNOME's own, else systemd's (KDE and most others), held for as long as the app lives or until stopped.
        val hold = arrayOf("tail", "--pid=$pid", "-f", "/dev/null")
        return listOf(listOf("gnome-session-inhibit", "--inhibit", "idle", "--reason", "Playing a video", *hold), listOf("systemd-inhibit", "--what=idle", "--who=CineXDR+", "--why=Playing a video", *hold))
            .firstNotNullOfOrNull { c -> runCatching { ProcessBuilder(c).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().takeIf { p -> !p.waitFor(400, java.util.concurrent.TimeUnit.MILLISECONDS) } }.getOrNull() }
    }
}

/** Whether what it is packed with works: the engine answers, and the player shows [video]. */
suspend fun selfCheck(platform: DesktopPlatform, video: String, dir: File): String = withContext(Dispatchers.Main) {
    val engine = withTimeoutOrNull(20_000) { runCatching { platform.engine("""{"id":1,"method":"hello"}""").take(160) }.getOrElse { it.toString() } } ?: "no answer"
    val p = mpvVideo(OkHttpClient(), File(dir, "check"), 0, false)
    var frames = 0; var last: Any? = null; val from = System.currentTimeMillis(); var first = 0L
    p.size(1280, 720); p.look(Prefs(volume = 0))
    p.open(Stream("check", video, 0, if (".m3u8" in video) "M3U8" else "VIDEO", emptyMap(), false), emptyList(), 0, false, 720)
    while (System.currentTimeMillis() - from < 25_000) { delay(5); if (p.frame !== last) { last = p.frame; frames++; if (first == 0L) first = System.currentTimeMillis() - from }; if (first > 0 && System.currentTimeMillis() - from > first + 5000) break }
    val out = "engine: $engine\nplayer: ${if (LibMpv.it == null) "its library isn't there" else "showing ${p.showing}, first picture after $first ms, $frames pictures, at ${p.positionMs} of ${p.durationMs}, failure ${p.failure}"}"
    p.release(); delay(1200); out
}

/** Windows' own title bar as dark as the app. */
/**
 * The small window [was], held by the side or corner [x],[y] (-1 left or top, 1 right or bottom, 0 neither) and moved by
 * [dx],[dy]: larger or smaller in the video's shape [ratio], the side across from the one held staying where it was.
 */
fun smallResized(was: java.awt.Rectangle, dx: Int, dy: Int, x: Int, y: Int, ratio: Double): java.awt.Rectangle {
    val byWidth = if (x != 0) was.width + x * dx else ((was.height + y * dy) * ratio).toInt()
    val wide = byWidth.coerceIn(240, 3840)
    // From a corner, whichever way the mouse went further leads.
    val w = if (x != 0 && y != 0) maxOf(wide, ((was.height + y * dy) * ratio).toInt()).coerceIn(240, 3840) else wide
    val h = (w / ratio).toInt()
    val left = if (x < 0) was.x + was.width - w else if (x == 0) was.x + (was.width - w) / 2 else was.x
    val top = if (y < 0) was.y + was.height - h else if (y == 0) was.y + (was.height - h) / 2 else was.y
    return java.awt.Rectangle(left, top, w, h)
}

/** How a Windows window was before it filled the screen. */
private class Framed(val style: Long, val x: Int, val y: Int, val w: Int, val h: Int, val zoomed: Boolean)
private var framed: Framed? = null
/**
 * Windows: the screen filled as its browsers and players fill it, the window without its frame over the whole monitor,
 * rather than Java's own full screen. That one takes the display for itself: keys could stop reaching the app and,
 * with the taskbar gone, a stalled video left only Task Manager to get out (reported twice). False elsewhere.
 */
fun windowsFull(window: java.awt.Window, on: Boolean): Boolean {
    if (!System.getProperty("os.name").startsWith("Win")) return false
    return runCatching {
        val u = com.sun.jna.NativeLibrary.getInstance("user32"); val h = com.sun.jna.Native.getComponentPointer(window)
        fun f(name: String) = u.getFunction(name)
        val styleAt = -16; val frame = 0x00C00000L or 0x00040000L  // GWL_STYLE; WS_CAPTION | WS_THICKFRAME
        val changed = 0x0020; val noOwner = 0x0200; val show = 0x0040  // SWP_FRAMECHANGED, SWP_NOOWNERZORDER, SWP_SHOWWINDOW
        if (on) {
            // Already filled: only made to cover its monitor again (Windows can still move a window that has just been shown).
            val style = framed?.style ?: f("GetWindowLongPtrW").invokeLong(arrayOf(h, styleAt))
            if (framed == null) {
                val r = com.sun.jna.Memory(16); f("GetWindowRect").invokeInt(arrayOf(h, r))
                framed = Framed(style, r.getInt(0), r.getInt(4), r.getInt(8) - r.getInt(0), r.getInt(12) - r.getInt(4), f("IsZoomed").invokeInt(arrayOf(h)) != 0)
            }
            val monitor = f("MonitorFromWindow").invokePointer(arrayOf(h, 2))  // the nearest
            val m = com.sun.jna.Memory(40); m.clear(); m.setInt(0, 40); f("GetMonitorInfoW").invokeInt(arrayOf(monitor, m))
            f("SetWindowLongPtrW").invokeLong(arrayOf(h, styleAt, style and frame.inv()))
            f("SetWindowPos").invokeInt(arrayOf(h, com.sun.jna.Pointer.NULL, m.getInt(4), m.getInt(8), m.getInt(12) - m.getInt(4), m.getInt(16) - m.getInt(8), changed or noOwner or show))
        } else {
            val b = framed ?: return@runCatching
            framed = null
            f("SetWindowLongPtrW").invokeLong(arrayOf(h, styleAt, b.style))
            if (b.zoomed) { f("ShowWindow").invokeInt(arrayOf(h, 9)); f("ShowWindow").invokeInt(arrayOf(h, 3)) }  // restored, then maximized again
            else f("SetWindowPos").invokeInt(arrayOf(h, com.sun.jna.Pointer.NULL, b.x, b.y, b.w, b.h, changed or noOwner or show))
        }
    }.isSuccess
}

private var unframed: Long? = null
/** Windows: the window without its title bar and border where it stays put (the small one over the others), or with them again. */
fun windowsFrame(window: java.awt.Window, shown: Boolean) {
    if (!System.getProperty("os.name").startsWith("Win")) return
    runCatching {
        val u = com.sun.jna.NativeLibrary.getInstance("user32"); val h = com.sun.jna.Native.getComponentPointer(window)
        val styleAt = -16; val frame = 0x00C00000L or 0x00040000L  // GWL_STYLE; WS_CAPTION | WS_THICKFRAME
        if (!shown) {
            if (unframed != null) return@runCatching
            val style = u.getFunction("GetWindowLongPtrW").invokeLong(arrayOf(h, styleAt)); unframed = style
            u.getFunction("SetWindowLongPtrW").invokeLong(arrayOf(h, styleAt, style and frame.inv()))
        } else {
            val style = unframed ?: return@runCatching; unframed = null
            u.getFunction("SetWindowLongPtrW").invokeLong(arrayOf(h, styleAt, style))
        }
        // SWP_NOMOVE | SWP_NOSIZE | SWP_NOZORDER | SWP_FRAMECHANGED: the same place and size, drawn anew.
        u.getFunction("SetWindowPos").invokeInt(arrayOf(h, com.sun.jna.Pointer.NULL, 0, 0, 0, 0, 0x0002 or 0x0001 or 0x0004 or 0x0020))
    }
}

/** Run on the Mac's own main thread, where its windows must be touched. */
private interface OnMain : com.sun.jna.Callback { fun invoke(context: com.sun.jna.Pointer?) }
private val onMain = java.util.Collections.synchronizedList(ArrayList<OnMain>())
/**
 * The Mac's three window buttons (close, minimize, zoom), shown or not: the small window over the others is the video
 * alone, with buttons of its own. The window is found by its title, CineXDR+.
 */
fun macButtons(shown: Boolean) {
    if (!System.getProperty("os.name").startsWith("Mac")) return
    runCatching {
        val objc = com.sun.jna.NativeLibrary.getInstance("objc"); val send = objc.getFunction("objc_msgSend")
        fun sel(n: String) = objc.getFunction("sel_registerName").invokePointer(arrayOf(n))
        fun cls(n: String) = objc.getFunction("objc_getClass").invokePointer(arrayOf(n))
        fun p(to: com.sun.jna.Pointer?, s: String, vararg a: Any?) = send.invokePointer(arrayOf(to, sel(s), *a))
        val job = object : OnMain {
            override fun invoke(context: com.sun.jna.Pointer?) {
                runCatching {
                    val windows = p(p(cls("NSApplication"), "sharedApplication"), "windows")
                    val count = send.invokeLong(arrayOf(windows, sel("count")))
                    for (i in 0 until count) {
                        val w = p(windows, "objectAtIndex:", i)
                        val title = p(p(w, "title"), "UTF8String")?.getString(0) ?: continue
                        if (title != "CineXDR+") continue
                        for (b in 0..2) p(w, "standardWindowButton:", b.toLong())?.let { send.invokeVoid(arrayOf(it, sel("setHidden:"), if (shown) 0.toByte() else 1.toByte())) }
                    }
                }
                onMain.remove(this)
            }
        }
        onMain.add(job)
        val system = com.sun.jna.NativeLibrary.getInstance("System")
        system.getFunction("dispatch_async_f").invokeVoid(arrayOf(system.getGlobalVariableAddress("_dispatch_main_q"), com.sun.jna.Pointer.NULL, job))
    }
}

/** A Mac's size of two numbers, handed as it is (not as a pointer). */
@com.sun.jna.Structure.FieldOrder("width", "height")
open class MacSize(@JvmField var width: Double = 0.0, @JvmField var height: Double = 0.0) : com.sun.jna.Structure() { class ByValue(w: Double = 0.0, h: Double = 0.0) : MacSize(w, h), com.sun.jna.Structure.ByValue }
/**
 * The Mac keeps the window named CineXDR+ in the shape [ratio] (width over height) while it is made larger or smaller,
 * as its own picture in picture does; null lets it take any shape again.
 */
fun macShape(ratio: Double?) {
    if (!System.getProperty("os.name").startsWith("Mac")) return
    runCatching {
        val objc = com.sun.jna.NativeLibrary.getInstance("objc"); val send = objc.getFunction("objc_msgSend")
        fun sel(n: String) = objc.getFunction("sel_registerName").invokePointer(arrayOf(n))
        fun p(to: com.sun.jna.Pointer?, s: String, vararg a: Any?) = send.invokePointer(arrayOf(to, sel(s), *a))
        val job = object : OnMain {
            override fun invoke(context: com.sun.jna.Pointer?) {
                runCatching {
                    val windows = p(p(objc.getFunction("objc_getClass").invokePointer(arrayOf("NSApplication")), "sharedApplication"), "windows")
                    for (i in 0 until send.invokeLong(arrayOf(windows, sel("count")))) {
                        val w = p(windows, "objectAtIndex:", i)
                        if (p(p(w, "title"), "UTF8String")?.getString(0) != "CineXDR+") continue
                        // Any shape again is the same as growing a point at a time.
                        if (ratio != null) send.invokeVoid(arrayOf(w, sel("setAspectRatio:"), MacSize.ByValue(ratio, 1.0)))
                        else send.invokeVoid(arrayOf(w, sel("setResizeIncrements:"), MacSize.ByValue(1.0, 1.0)))
                    }
                }
                onMain.remove(this)
            }
        }
        onMain.add(job)
        val system = com.sun.jna.NativeLibrary.getInstance("System")
        system.getFunction("dispatch_async_f").invokeVoid(arrayOf(system.getGlobalVariableAddress("_dispatch_main_q"), com.sun.jna.Pointer.NULL, job))
    }
}

fun darkTitle(window: java.awt.Window) {
    if (!System.getProperty("os.name").startsWith("Win")) return
    runCatching {
        val at = com.sun.jna.Native.getComponentPointer(window); val set = com.sun.jna.NativeLibrary.getInstance("dwmapi").getFunction("DwmSetWindowAttribute")
        fun put(what: Int, v: Int) = set.invoke(Int::class.java, arrayOf(at, what, com.sun.jna.ptr.IntByReference(v), 4))
        put(20, 1); put(35, 0x000F0C0B); put(36, 0x00E8F1F5)
    }
}

/** A launcher started by the app is a launcher of its own: told otherwise (Linux), it runs as plain java and ignores its settings. */
/**
 * The CloudStream engine's heap on a computer: a quarter of its memory, from 700 MB to 4 GB. Converting the biggest
 * methods takes about 2 GB (StreamPlay's invokeMovieBox, Dex2Jar.Memory: within 60% of the heap), and extensions judge
 * the device by it (StreamPlay, at 700 MB, a weak one that looks in fewer places at once). Idle, it gives memory back.
 */
internal fun engineHeapMb(computer: Long): Long = (computer / 4 shr 20).coerceIn(700, 4096)

/** The computer's memory in bytes; 0 where the JVM doesn't tell. */
private fun computerMemory(): Long = (java.lang.management.ManagementFactory.getOperatingSystemMXBean() as? com.sun.management.OperatingSystemMXBean)?.totalMemorySize ?: 0

internal fun ProcessBuilder.fresh() { environment().remove("_JPACKAGE_LAUNCHER") }
