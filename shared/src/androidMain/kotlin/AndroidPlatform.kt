package com.cinexdr

import android.app.ActivityManager
import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.annotation.OptIn
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.setFrom
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.*
import androidx.media3.common.util.Consumer
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.text.TextOutput
import kotlinx.serialization.json.*
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import coil3.Image
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.allowRgb565
import coil3.request.bitmapConfig
import coil3.toBitmap
import dev.akash.cs3engine.android.EngineHost
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import android.net.Uri
import androidx.activity.compose.BackHandler as SystemBack

actual fun cameraPixels(density: Float): Float = density * 160f
actual fun Image.asSoftwareBitmap(): ImageBitmap = toBitmap().asImageBitmap()
actual fun ImageBitmap.uploaded(): ImageBitmap =
    if (android.os.Build.VERSION.SDK_INT >= 26) asAndroidBitmap().copy(Bitmap.Config.HARDWARE, false)?.asImageBitmap() ?: this else this.also { asAndroidBitmap().prepareToDraw() }
actual fun ImageRequest.Builder.software() = allowHardware(false)
actual fun ImageRequest.Builder.lean() = if (Probe.on(4)) bitmapConfig(Bitmap.Config.ARGB_8888).allowHardware(false).allowRgb565(true) else allowRgb565(true)
actual fun pictureShader(bitmap: ImageBitmap, matrix: androidx.compose.ui.graphics.Matrix): androidx.compose.ui.graphics.Shader =
    android.graphics.BitmapShader(bitmap.asAndroidBitmap(), android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP).apply {
        setLocalMatrix(android.graphics.Matrix().apply { setFrom(matrix) })
    }

private const val AGENT = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Mobile Safari/537.36"

class AndroidPlatform(private val context: Context, scope: CoroutineScope) : Platform {
    override suspend fun youTube(id: String, audioOnly: Boolean): YouTubeMedia? = NewPipeYouTube.media(id, audioOnly)
    private val yt by lazy { com.cinexdr.yt.YtStreams.also { it.init(context) } }
    private fun ytLang() = java.util.Locale.getDefault().language.ifEmpty { "en" }
    private fun ytRegion() = java.util.Locale.getDefault().country.takeIf { it.length == 2 }
    private fun ytFile(f: com.cinexdr.yt.YtFound) = YouTubeFile(f.url, f.headers.ifEmpty { youTubeStreamHeaders(f.url) }, f.mime)
    override suspend fun youTubeAudio(id: String, cookie: String?, region: String?): YouTubeFile? =
        yt.audio(id, cookie, region ?: ytRegion(), ytLang())?.let(::ytFile)
    override suspend fun youTubeVideo(id: String, maxHeight: Int, cookie: String?): Pair<YouTubeFile, YouTubeFile?>? =
        yt.video(id, maxHeight, cookie, ytRegion(), ytLang())?.let { (v, a) -> ytFile(v) to a?.let(::ytFile) }
    override fun youTubeWarm(id: String) = NewPipeYouTube.warm(id)
    override fun youTubeRefused(url: String) { if ("googlevideo.com" in url) yt.refusedUrl(url) }
    override suspend fun googleSignIn(): String? {
        GoogleSignIn.waiting?.complete(null)
        val wait = kotlinx.coroutines.CompletableDeferred<String?>().also { GoogleSignIn.waiting = it }
        context.startActivity(android.content.Intent().setClassName(context.packageName, "com.cinexdr.app.GoogleLoginActivity").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        return wait.await()
    }
    // Before the first client is made: each keeps the way to a proxy there was then.
    init { Proxies.install() }
    override val isTv = Probe.on(16) || context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
        (context.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    override val lowMemory: Boolean = (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).let { m ->
        val info = ActivityManager.MemoryInfo().also(m::getMemoryInfo)
        m.isLowRamDevice || info.totalMem < 2_300L * 1024 * 1024
    }
    private val dns = SecureDns()
    @Volatile private var mirror = false
    private fun by(url: String) = if (mirror) mirrored(url) else url
    override val hasDns = true
    private val scripts by lazy { Scripts(http).also { it.clearance = browser::clear; it.captcha = browser::captcha } }
    override suspend fun sky(setup: List<String>, code: String, call: String, timeoutMs: Long) = scripts.sky(setup, code, call, timeoutMs)
    override suspend fun readBytes(path: String) = withContext(Dispatchers.IO) { File(path).takeIf { it.isFile }?.readBytes() }
    override suspend fun nuvio(polyfill: String, code: String, id: String, settings: String, tmdbKey: String, call: String, timeoutMs: Long) = scripts.nuvio(polyfill, code, id, settings, tmdbKey, call, timeoutMs)
    private var hidden = true
    private var playing = false
    override fun bars(light: Boolean, hidden: Boolean) {
        this.hidden = hidden
        activity?.get()?.window?.let { w -> androidx.core.view.WindowCompat.getInsetsController(w, w.decorView).apply { isAppearanceLightStatusBars = light; isAppearanceLightNavigationBars = light } }
        settleBars()
    }
    /** Also when the window comes back: a keyboard or another window brings them out. */
    fun settleBars() {
        val w = activity?.get()?.window ?: return
        androidx.core.view.WindowCompat.getInsetsController(w, w.decorView).apply {
            systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            val status = androidx.core.view.WindowInsetsCompat.Type.statusBars(); val under = androidx.core.view.WindowInsetsCompat.Type.navigationBars()
            if (playing || hidden) hide(status) else show(status)
            if (playing) hide(under) else show(under)
        }
    }
    override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = withContext(Dispatchers.IO) {
        val r = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) }; val b = body?.let { okhttp3.RequestBody.create(null, it.encodeToByteArray()) }; if (method != null) method(method, b) else if (b != null) post(b) }.build()
        val call = http.newCall(r)
        if (url.startsWith("https://www.youtube.com/youtubei/v1/")) {
            call.awaitBody { Answer(it.code, it.body.bytes()) }
        } else call.execute().use { Answer(it.code, it.body.bytes()) }
    }

    // Read only the first bytes even if a server ignores Range and offers the entire song.
    override suspend fun musicProbe(stream: MusicStream): Int {
        val request = Request.Builder().url(stream.url).apply {
            stream.headers.forEach { (k, v) -> header(k, v) }
            header("Range", "bytes=0-1")
        }.build()
        return http.newCall(request).awaitBody { response ->
            if (response.isSuccessful && !response.body.source().request(1L)) 0 else response.code
        }
    }

    // Let swiping away from a video or cancelling a feed request stop its network work too.
    private suspend fun <T> okhttp3.Call.awaitBody(read: (okhttp3.Response) -> T): T =
        suspendCancellableCoroutine { pending ->
            pending.invokeOnCancellation { this@awaitBody.cancel() }
            enqueue(object : okhttp3.Callback {
                override fun onFailure(call: okhttp3.Call, e: IOException) = pending.resumeWith(Result.failure(e))
                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                    pending.resumeWith(runCatching { response.use(read) })
                }
            })
        }

    // With a key the system keeps and doesn't hand out; where there is none, the app's own folder has to do.
    private fun vault() = runCatching {
        val store = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("cinexdr", null) as? javax.crypto.SecretKey) ?: javax.crypto.KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
            init(android.security.keystore.KeyGenParameterSpec.Builder("cinexdr", android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT).setBlockModes("GCM").setEncryptionPaddings("NoPadding").build())
        }.generateKey()
    }.getOrNull()
    override suspend fun secret(name: String) = withContext(Dispatchers.IO) {
        val f = java.io.File(context.filesDir, "$name.secret"); if (!f.exists()) return@withContext null
        runCatching {
            val b = f.readBytes()
            if (b[0] == 0.toByte()) String(b, 1, b.size - 1, Charsets.UTF_8)
            else { val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding"); c.init(javax.crypto.Cipher.DECRYPT_MODE, vault()!!, javax.crypto.spec.GCMParameterSpec(128, b, 1, 12)); String(c.doFinal(b, 13, b.size - 13), Charsets.UTF_8) }
        }.getOrNull()
    }
    override suspend fun keepSecret(name: String, text: String?) { withContext(Dispatchers.IO) {
        val f = java.io.File(context.filesDir, "$name.secret")
        if (text == null) { f.delete(); return@withContext }
        val bytes = runCatching { val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding"); c.init(javax.crypto.Cipher.ENCRYPT_MODE, vault()!!); byteArrayOf(1) + c.iv + c.doFinal(text.encodeToByteArray()) }.getOrElse { byteArrayOf(0) + text.encodeToByteArray() }
        val t = java.io.File(context.filesDir, "$name.secret.tmp"); t.writeBytes(bytes); t.renameTo(f)
    } }
    override val canSignIn = true
    override suspend fun signIn(name: String, url: String, back: String) = browser.signIn(name, url, back)
    override fun socket(url: String, onText: (String) -> Unit, onEnd: (Int) -> Unit) = openSocket(http, url, onText, onEnd)
    override val deviceName by lazy { (if (isTv) "Android TV" else "Android") + " · CineXDR+ · " + listOf(android.os.Build.MANUFACTURER, android.os.Build.MODEL).filter { !it.isNullOrBlank() }.joinToString(" ").take(30) }
    override suspend fun unzip(bytes: ByteArray) = withContext(Dispatchers.IO) {
        val out = ArrayList<Pair<String, ByteArray>>()
        runCatching { java.util.zip.ZipInputStream(bytes.inputStream()).use { z ->
            // Subtitles are small: nothing here may grow without end.
            while (out.size < 200) { val e = z.nextEntry ?: break; if (!e.isDirectory) { val b = java.io.ByteArrayOutputStream(); val part = ByteArray(16384); while (b.size() < 8 shl 20) { val n = z.read(part); if (n < 0) break; b.write(part, 0, n) }; out += e.name to b.toByteArray() } }
        } }
        out.toList()
    }
    override suspend fun keep(name: String, bytes: ByteArray) = withContext(Dispatchers.IO) { val f = File(File(context.cacheDir, "subtitles").apply { mkdirs(); listFiles()?.forEach { if (it.lastModified() < System.currentTimeMillis() - 86_400_000) it.delete() } }, "${System.currentTimeMillis()}-$name"); f.writeBytes(bytes); Uri.fromFile(f).toString() }
    override fun network(prefs: Prefs) {
        mirror = prefs.mirror; dns.use(prefs.dns, prefs.dnsUrl)
        val to = proxyAt(prefs.proxy)
        if (proxyTold && to == Proxying.now) return
        proxyTold = true; Proxying.now = to
        // The browser (bot checks, sign-ins) goes the same way, or a check it clears would be for another address.
        runCatching { if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.PROXY_OVERRIDE)) {
            val c = androidx.webkit.ProxyController.getInstance()
            if (to == null) c.clearProxyOverride({ it.run() }, {})
            else c.setProxyOverride(androidx.webkit.ProxyConfig.Builder().addProxyRule(to.url).apply { NEARBY_RULES.forEach(::addBypassRule) }.build(), { it.run() }, {})
        } }.onFailure { android.util.Log.w("CineXDR+", "The browser keeps its way to the network", it) }
    }
    @Volatile private var proxyTold = false
    override val hasProxy = true
    val http = OkHttpClient.Builder().dns(dns).apply { oldAndroidTrust(context)?.let { (f, t) -> sslSocketFactory(f, t) } }.build()
    /** A page of posters mostly comes from one host, where OkHttp allows five at a time. */
    val pictures = http.newBuilder().dispatcher(okhttp3.Dispatcher().apply { maxRequests = 32; maxRequestsPerHost = if (Probe.on(8)) 6 else 14 }).callTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build()
    override val notes = androidx.compose.runtime.mutableStateMapOf<String, String>()
    override suspend fun showSupport(path: String) = host.showSupport(path)
    override suspend fun tip(path: String) = withContext(Dispatchers.IO) { tipIn(path) }
    override fun showNotes(path: String) { engineScope.launch(Dispatchers.Main) { host.showNotes(path) } }
    private val host = EngineHost(context, { path, words -> engineScope.launch(Dispatchers.Main) { if (words.isEmpty()) notes.remove(path) else notes[path] = words.joinToString(" ") } }, ::onEvent).also { dev.akash.cs3engine.host.HostHooks.dns = dns }
    private val engineScope = scope
    private var activity: java.lang.ref.WeakReference<android.app.Activity>? = null
    fun attach(activity: android.app.Activity?) { this.activity = activity?.let { java.lang.ref.WeakReference(it) }; host.attach(activity) }

    override val hasTouch = !isTv && context.packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
    override suspend fun pictureBytes() = withContext(Dispatchers.IO) { coil3.SingletonImageLoader.get(context).diskCache?.size ?: 0L }
    override suspend fun clearPictures() = withContext(Dispatchers.IO) { coil3.SingletonImageLoader.get(context).let { it.diskCache?.clear(); it.memoryCache?.clear() }; Unit }
    override val hasWindow = false
    override val androidHost = true
    // A television's own stand-in for a browser only says that there is none.
    override fun openPage(url: String) = runCatching {
        val view = android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url))
        if (context.packageManager.queryIntentActivities(view, 0).none { it.activityInfo.packageName != "com.android.tv.frameworkpackagestubs" && it.activityInfo.exported }) return@runCatching false
         context.startActivity(view.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); true }.getOrDefault(false)
    override suspend fun logs() = withContext(Dispatchers.IO) {
        runCatching {
            val pid = android.os.Process.myPid()
            val args = mutableListOf("logcat", "-d", "-v", "threadtime")
            if (android.os.Build.VERSION.SDK_INT >= 24) args += "--pid=$pid"
            val own = Regex("""^\S+\s+\S+\s+$pid\s+""")
            val process = ProcessBuilder(args).redirectErrorStream(true).start()
            try {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.filter { own.containsMatchIn(it) }.map(::safeLogLine).toList()
                }
            } finally { process.destroy() }
        }.getOrDefault(emptyList()) + PlaybackHistory.snapshot()
    }

    override suspend fun shareLogs(lines: List<String>): Boolean {
        if (lines.isEmpty()) return false
        return try {
            val uri = withContext(Dispatchers.IO) {
                val dir = File(context.cacheDir, "shared-logs").apply { mkdirs() }
                val now = System.currentTimeMillis()
                dir.listFiles()?.filter { now - it.lastModified() > 86_400_000L }?.forEach { it.delete() }
                val file = File.createTempFile("CineXDR-logs-", ".txt", dir)
                file.bufferedWriter().use { out ->
                    out.appendLine("CineXDR+ $version | Android ${android.os.Build.VERSION.RELEASE}")
                    lines.forEach { out.appendLine(it) }
                }
                androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.logs", file)
            }
            val host = activity?.get() ?: return false
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                clipData = android.content.ClipData.newRawUri("CineXDR logs", uri)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            host.startActivity(android.content.Intent.createChooser(send, tr("Share logs")))
            true
        } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
    }
    override val version: String = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: ""
    override fun pickSubtitle(onPicked: (Subtitle) -> Unit): Boolean = runCatching {
        val a = activity!!.get() as androidx.activity.ComponentActivity
        var launcher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
        launcher = a.activityResultRegistry.register("subtitle${System.nanoTime()}", androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
            launcher?.unregister()
            if (uri != null) {
                val name = runCatching { context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: tr("File")
                val ext = name.substringAfterLast('.', "").lowercase()
                onPicked(Subtitle(name.substringBeforeLast('.'), uri.toString(), kind = if (ext in setOf("srt", "ass", "ssa", "vtt", "ttml")) ext else "srt"))
            }
        }
        launcher.launch(arrayOf("*/*"))
    }.isSuccess
    override fun pickText(onPicked: (String) -> Unit): Boolean = runCatching {
        val a = activity!!.get() as androidx.activity.ComponentActivity
        var launcher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
        // Opens in Downloads, where apps such as CloudStream keep their backups.
        val inDownloads = object : androidx.activity.result.contract.ActivityResultContracts.OpenDocument() {
            override fun createIntent(context: Context, input: Array<String>) = super.createIntent(context, input).apply {
                if (android.os.Build.VERSION.SDK_INT >= 26) putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                    android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download"))
            }
        }
        launcher = a.activityResultRegistry.register("text${System.nanoTime()}", inDownloads) { uri ->
            launcher?.unregister()
            if (uri != null) CoroutineScope(Dispatchers.IO).launch {
                val text = runCatching { context.contentResolver.openInputStream(uri)?.use { s -> s.readBytes().takeIf { it.size < 20_000_000 }?.decodeToString() } }.getOrNull()
                if (text != null) withContext(Dispatchers.Main) { onPicked(text) }
            }
        }
        launcher.launch(arrayOf("*/*"))
    }.isSuccess
    override fun saveFile(name: String, text: String, onSaved: () -> Unit): Boolean = runCatching {
        val a = activity!!.get() as androidx.activity.ComponentActivity
        var launcher: androidx.activity.result.ActivityResultLauncher<String>? = null
        // Offered in Downloads, where it is found again after the app is installed anew.
        val inDownloads = object : androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json") {
            override fun createIntent(context: Context, input: String) = super.createIntent(context, input).apply {
                if (android.os.Build.VERSION.SDK_INT >= 26) putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                    android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download"))
            }
        }
        launcher = a.activityResultRegistry.register("save${System.nanoTime()}", inDownloads) { uri ->
            launcher?.unregister()
            if (uri != null) CoroutineScope(Dispatchers.IO).launch {
                val done = runCatching { context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.encodeToByteArray()) } != null }.getOrDefault(false)
                if (done) withContext(Dispatchers.Main) { onSaved() }
            }
        }
        launcher.launch(name)
    }.isSuccess
    override fun pickVideo(onPicked: (String, String) -> Unit): Boolean = runCatching {
        val a = activity!!.get() as androidx.activity.ComponentActivity
        var launcher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
        launcher = a.activityResultRegistry.register("video${System.nanoTime()}", androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
            launcher?.unregister()
            if (uri != null) {
                // Kept, so Keep watching opens it again after the app was closed.
                runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                onPicked(nameOf(uri) ?: tr("Video"), uri.toString())
            }
        }
        launcher.launch(arrayOf("video/*", "application/x-mpegURL", "application/vnd.apple.mpegurl"))
    }.isSuccess
    override fun pickTorrent(onPicked: (String, ByteArray) -> Unit): Boolean = runCatching {
        val a = activity!!.get() as androidx.activity.ComponentActivity
        var launcher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
        launcher = a.activityResultRegistry.register("torrent${System.nanoTime()}", androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
            launcher?.unregister()
            if (uri != null) CoroutineScope(Dispatchers.IO).launch { torrentAt(uri)?.let { (n, b) -> withContext(Dispatchers.Main) { onPicked(n, b) } } }
        }
        // Many file managers don't know a torrent's type: any file, and its contents decide.
        launcher.launch(arrayOf("application/x-bittorrent", "*/*"))
    }.isSuccess
    override fun pickBytes(ends: Set<String>, onPicked: (ByteArray) -> Unit): Boolean = runCatching {
        val a = activity!!.get() as androidx.activity.ComponentActivity
        var launcher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
        launcher = a.activityResultRegistry.register("file${System.nanoTime()}", androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
            launcher?.unregister()
            if (uri != null) CoroutineScope(Dispatchers.IO).launch {
                val b = runCatching { context.contentResolver.openInputStream(uri)?.use { s -> s.readBytes().takeIf { it.size < 200_000_000 } } }.getOrNull()
                if (b != null && b.isNotEmpty()) withContext(Dispatchers.Main) { onPicked(b) }
            }
        }
        // A backup's type is known to no file manager: any file, and its contents decide.
        launcher.launch(arrayOf("*/*"))
    }.isSuccess
    override fun pickPicture(onPicked: (ByteArray) -> Unit): Boolean = runCatching {
        val a = activity!!.get() as androidx.activity.ComponentActivity
        var launcher: androidx.activity.result.ActivityResultLauncher<androidx.activity.result.PickVisualMediaRequest>? = null
        // The system's photo picker, which asks for no permission; before it, the files' own.
        launcher = a.activityResultRegistry.register("picture${System.nanoTime()}", androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { uri ->
            launcher?.unregister()
            if (uri != null) CoroutineScope(Dispatchers.IO).launch {
                val b = runCatching { context.contentResolver.openInputStream(uri)?.use { s -> s.readBytes().takeIf { it.size < 60_000_000 } } }.getOrNull()
                if (b != null) withContext(Dispatchers.Main) { onPicked(b) }
            }
        }
        launcher.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
    }.isSuccess
    /** A file that says it is a torrent: by its type, or its name's end. */
    fun isTorrent(uri: android.net.Uri): Boolean = uri.path.orEmpty().endsWith(".torrent", true) || runCatching { context.contentResolver.getType(uri) == "application/x-bittorrent" || context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { it.moveToFirst() && it.getString(0).orEmpty().endsWith(".torrent", true) } == true }.getOrDefault(false)
    /** A torrent file's name and bytes, where it is one of a sensible size. */
    fun torrentAt(uri: android.net.Uri): Pair<String, ByteArray>? = runCatching {
        val bytes = context.contentResolver.openInputStream(uri)?.use { s -> s.readBytes().takeIf { it.size < 20_000_000 } } ?: return null
        (nameOf(uri) ?: "") to bytes
    }.getOrNull()
    /** A file's name, as the app that has it says; without what it ends in. */
    fun nameOf(uri: android.net.Uri): String? = runCatching { context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()?.let { n -> n.substringBeforeLast('.').ifBlank { n } }
    override suspend fun findServers() = withContext(Dispatchers.IO) { discoverServers() }
    override fun share(address: String, path: String, user: String, password: String): Folders = SmbFolders(address, path, user, password)
    override fun fullScreen(on: Boolean) { playing = on; settleBars() }
    /** The way the player asked to be held; let go of while it floats. */
    private var way: Way? = null
    override fun turn(way: Way?) { this.way = way; hold(if (floating) null else way) }
    private fun hold(way: Way?) {
        val a = activity?.get() ?: return
        // A tablet is wide enough as it is held.
        if (isTv || a.resources.configuration.smallestScreenWidthDp >= 600) return
        a.requestedOrientation = when (way) { Way.Wide -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE; Way.Tall -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT; null -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    override val canFloat = !isTv && android.os.Build.VERSION.SDK_INT >= 26 && context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    override fun float() { tryFloat() }
    override fun tryFloat(): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 26 || !canFloat) return false
        hold(null)
        val entered = runCatching { activity?.get()?.enterPictureInPictureMode(window(floats)) }.getOrNull() == true
        if (!entered) hold(way)
        android.util.Log.i("CineXDR+", "PiP request accepted=$entered")
        return entered
    }
    // A floating window held wide kept the phone turned for it: the home screen spun between wide and tall and went
    // black. It floats free, and is held as it was when it fills the screen again.
    private var floatingNow by mutableStateOf(false)
    override var floating: Boolean
        get() = floatingNow
        set(on) { floatingNow = on; hold(if (on) null else way) }
    private var floats: Floats? = null
    override fun floats(f: Floats?) {
        floats = f
        if (android.os.Build.VERSION.SDK_INT >= 26 && canFloat) runCatching { activity?.get()?.setPictureInPictureParams(window(f)) }
    }
    /** Before Android 12 the app makes the window itself, as it is left. */
    fun left() {
        if (floats?.auto != true || !canFloat) return
        // From Android 12 the system makes it: let go before it does, so it never floats held wide.
        if (android.os.Build.VERSION.SDK_INT >= 31) hold(null) else float()
    }
    /** Back in the app without it having floated (Android said no): held as the player asked again. */
    fun back() { if (!floating) hold(way) }
    @androidx.annotation.RequiresApi(26)
    private fun window(f: Floats?): android.app.PictureInPictureParams = android.app.PictureInPictureParams.Builder().apply {
        // The system takes no others.
        val ratio = (f?.ratio ?: (16f / 9f)).coerceIn(.42f, 2.38f)
        setAspectRatio(android.util.Rational((ratio * 1000).toInt(), 1000))
        // Where the picture is now, for the window to shrink from.
        activity?.get()?.window?.decorView?.let { v -> if (v.width > 0 && v.height > 0) {
            val w = minOf(v.width.toFloat(), v.height * ratio); val h = w / ratio
            setSourceRectHint(android.graphics.Rect(((v.width - w) / 2).toInt(), ((v.height - h) / 2).toInt(), ((v.width + w) / 2).toInt(), ((v.height + h) / 2).toInt()))
        } }
        setActions(if (f == null || !f.mine) emptyList() else listOf(act(1, tr("Back"), f.going), act(2, if (f.going) tr("Pause") else tr("Play"), f.going), act(3, tr("Forward"), f.going)))
        if (android.os.Build.VERSION.SDK_INT >= 31) { setAutoEnterEnabled(f?.auto == true); setSeamlessResizeEnabled(true) }
    }.build()
    private val acts = context.packageName + ".FLOAT"
    @androidx.annotation.RequiresApi(26)
    private fun act(n: Int, name: String, going: Boolean) = android.app.RemoteAction(
        android.graphics.drawable.Icon.createWithBitmap(sign(n, going)), name, name,
        android.app.PendingIntent.getBroadcast(context, 900 + n, android.content.Intent(acts).setPackage(context.packageName).putExtra("n", n), android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT),
    )
    private fun sign(n: Int, going: Boolean): android.graphics.Bitmap {
        val b = android.graphics.Bitmap.createBitmap(96, 96, android.graphics.Bitmap.Config.ARGB_8888); val k = android.graphics.Canvas(b)
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
        fun wedge(x: Float, w: Float) = k.drawPath(android.graphics.Path().apply { moveTo(x, 24f); lineTo(x + w, 48f); lineTo(x, 72f); close() }, p)
        when {
            n == 1 -> { wedge(46f, -30f); wedge(80f, -30f) }
            n == 3 -> { wedge(16f, 30f); wedge(50f, 30f) }
            going -> { k.drawRoundRect(28f, 22f, 42f, 74f, 4f, 4f, p); k.drawRoundRect(54f, 22f, 68f, 74f, 4f, 4f, p) }
            else -> wedge(32f, 42f)
        }
        return b
    }
    init {
        if (canFloat) androidx.core.content.ContextCompat.registerReceiver(context, object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, i: android.content.Intent) { val f = floats ?: return; when (i.getIntExtra("n", 0)) { 1 -> f.onStep(-1); 2 -> f.onToggle(); 3 -> f.onStep(1) } }
        }, android.content.IntentFilter(acts), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
    }
    private val music by lazy { AndroidAudio(context) }
    override fun audio(): AudioOut? = music
    override val buffers: List<Int> = (Runtime.getRuntime().maxMemory() / 1_048_576).let { heap -> listOf(16, 32, 64, 128, 256, 512).filter { it <= heap / 2 } }
    private val asking = http.newBuilder().callTimeout(7, java.util.concurrent.TimeUnit.SECONDS).build()
    // TorrServer's Android build (gomobile), in the app where tools/torrserver.sh put it: reached by name, so the app builds
    // without it. It listens on 8090 of this device's own; any app may knock there, so what matters is asked with a key.
    private val torrClass by lazy { runCatching { Class.forName("torrServer.TorrServer") }.getOrNull() }
    override val torrents get() = torrClass != null
    private var torr: TorrentServer? = null
    private val torrLock = kotlinx.coroutines.sync.Mutex()
    private fun echoes(url: String) = runCatching { http.newCall(Request.Builder().url("$url/echo").build()).execute().use { it.isSuccessful } }.getOrDefault(false)
    override suspend fun torrentServer(): TorrentServer? = torrLock.withLock { withContext(Dispatchers.IO) {
        val c = torrClass ?: return@withContext null
        val url = "http://127.0.0.1:8090"
        torr?.let { if (echoes(url)) return@withContext it }
        // Another app's server there would be found instead of this one, and started over it would end this app.
        if (runCatching { java.net.ServerSocket(8090, 1, java.net.InetAddress.getByName("127.0.0.1")).close() }.isFailure) throw EngineError(tr("Another app's torrent server is in the way. Close that app and try again"))
        val token = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val keep = File(context.cacheDir, "torrents").apply { mkdirs() }
        c.getMethod("startTorrentServer", String::class.java, String::class.java).invoke(null, keep.path, token)
        repeat(50) { if (echoes(url)) return@withContext TorrentServer(url, token).also { torr = it }; delay(200) }
        null
    } }
    override suspend fun reach(stream: Stream): Reach = withContext(Dispatchers.IO) {
        try {
            val own = host.videoInterceptor(stream.url)
            val client = if (own == null) asking else asking.newBuilder().addInterceptor { c -> try { own.intercept(c) } catch (e: IOException) { throw e } catch (t: Throwable) { throw IOException(t) } }.build()
            val ask = Request.Builder().url(stream.url).apply { requestHeaders(stream.headers, emptyMap(), AGENT).forEach { (k, v) -> header(k, v) }; if (stream.type != "M3U8" && stream.type != "DASH") header("Range", "bytes=0-1023") }.build()
            val call = client.newCall(ask)
            runInterruptible { call.execute() }.use { reachOf(it.code, it.header("Content-Type")) }
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { Reach.No }
    }
    private val links = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
    override val metered get() = runCatching { links.isActiveNetworkMetered }.getOrDefault(false)
    override val mobileData get() = metered || runCatching {
        links.activeNetwork?.let { links.getNetworkCapabilities(it) }
            ?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) == true
    }.getOrDefault(false)
    override val videoNetworkId get() = runCatching { links.activeNetwork?.networkHandle ?: 0L }.getOrDefault(0L)
    override val hasMobile = !isTv && context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
    // They say they open videos, and don't play streams.
    private val notPlayers = setOf("com.google.android.apps.photos", "com.android.tv.frameworkpackagestubs", "com.android.chrome", "com.google.android.apps.docs")
    override suspend fun players() = withContext(Dispatchers.IO) {
        runCatching {
            val m = context.packageManager
            m.queryIntentActivities(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(Uri.parse("https://a.b/c.mp4"), "video/mp4"), 0)
                .map { it.activityInfo.packageName to it.loadLabel(m).toString() }.filter { it.first != context.packageName && it.first !in notPlayers }.distinctBy { it.first }.sortedBy { it.second }
        }.getOrDefault(emptyList())
    }
    override fun copy(text: String) = runCatching {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("CineXDR+", text))
    }.isSuccess
    // 1DM, ADM, FDM and their kind take a shared link; a magnet opens in a torrent app.
    override fun downloadElsewhere(stream: Stream, name: String): Boolean = runCatching {
        val send = if (stream.url.startsWith("magnet:")) android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(stream.url))
            else android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, stream.url).putExtra(android.content.Intent.EXTRA_SUBJECT, name)
        val apps = context.packageManager.queryIntentActivities(send, 0).filter { it.activityInfo.exported }
        if (apps.none { it.activityInfo.packageName != context.packageName }) return@runCatching false
        // This app opens magnets too: not to itself.
        val mine = apps.filter { it.activityInfo.packageName == context.packageName }.map { android.content.ComponentName(it.activityInfo.packageName, it.activityInfo.name) }
        val chooser = android.content.Intent.createChooser(send, tr("Download in another app")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        if (mine.isNotEmpty()) chooser.putExtra(android.content.Intent.EXTRA_EXCLUDE_COMPONENTS, mine.toTypedArray())
        context.startActivity(chooser); true
    }.getOrDefault(false)
    override fun playElsewhere(stream: Stream, subtitles: List<Subtitle>, title: String, atMs: Long, player: String?, onBack: (Long, Long) -> Unit): Boolean = runCatching {
        val a = activity!!.get() as androidx.activity.ComponentActivity
        var launcher: androidx.activity.result.ActivityResultLauncher<android.content.Intent>? = null
        launcher = a.activityResultRegistry.register("play${System.nanoTime()}", androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { r ->
            launcher?.unregister()
            // MX and its kind, then VLC: each says where it stopped in its own words, or not at all.
            fun of(vararg names: String): Long { val x = r.data?.extras ?: return 0; for (n in names) { @Suppress("DEPRECATION") (x.get(n) as? Number)?.toLong()?.takeIf { it > 0 }?.let { return it } }; return 0 }
            onBack(of("position", "extra_position"), of("duration", "extra_duration"))
        }
        val view = android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(Uri.parse(stream.url), if (stream.type == "M3U8") "application/x-mpegURL" else "video/*")
            .putExtra("title", title).putExtra("position", atMs.toInt()).putExtra("return_result", true)
            .putExtra("headers", stream.headers.flatMap { listOf(it.key, it.value) }.toTypedArray())
        if (subtitles.isNotEmpty()) view.putExtra("subs", subtitles.map { Uri.parse(it.url) as android.os.Parcelable }.toTypedArray()).putExtra("subs.name", subtitles.map { it.lang }.toTypedArray()).putExtra("subtitles_location", subtitles[0].url)
        view.putExtra("from_start", atMs <= 0)
        launcher.launch(if (player != null && player != "ask") view.setPackage(player) else android.content.Intent.createChooser(view, tr("Play in")))
    }.isSuccess
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
    private var volume = -1f
    override fun nudgeVolume(by: Float): Float {
        val most = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).toFloat()
        if (volume < 0 || kotlin.math.abs(volume - audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) / most) > 1.5f / most) volume = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) / most
        volume = (volume + by).coerceIn(0f, 1f)
        runCatching { audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, Math.round(volume * most), 0) }
        return volume
    }
    override fun brightness(level: Float?): Boolean {
        val w = activity?.get()?.window ?: return false
        w.attributes = w.attributes.apply { screenBrightness = level?.coerceIn(.01f, 1f) ?: android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        return true
    }
    override fun keepAwake(on: Boolean) {
        val w = activity?.get()?.window ?: return
        if (on) w.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else w.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    override val volumeKeys get() = !isTv
    override fun nudgeBrightness(by: Float): Float {
        val w = activity?.get()?.window ?: return 1f
        val now = w.attributes.screenBrightness.takeIf { it >= 0 } ?: .5f
        val next = (now + by).coerceIn(.01f, 1f)
        w.attributes = w.attributes.apply { screenBrightness = next }
        return next
    }

    private val browser = Browser(context, { activity?.get() }, lowMemory) { method, params ->
        runCatching { org.json.JSONObject(host.call(org.json.JSONObject().put("id", 0).put("method", method).put("params", params).toString())) }.getOrNull()
    }
    override val checks: List<Check> get() = browser.waiting
    override suspend fun openCheck(check: Check) = browser.show(check)
    override suspend fun visit(url: String, agent: String?) = browser.visit(url, agent)
    override fun personWaits(on: Boolean) = browser.personWaits(on)
    override var onSettingsClosed: ((String) -> Unit)? = null
    private fun onEvent(event: String) {
        if (event.contains("\"uiClosed\"")) runCatching { org.json.JSONObject(event) }.getOrNull()?.let { o -> engineScope.launch(Dispatchers.Main) { onSettingsClosed?.invoke(o.optString("plugin")) } }
        // A list an extension added (a "mega repository" adds many): the store takes them up.
        if (event.contains("\"repositoryAdded\"")) runCatching { org.json.JSONObject(event) }.getOrNull()?.optString("url")?.takeIf { it.isNotBlank() }?.let { u -> engineScope.launch(Dispatchers.Main) { EngineEvents.onRepository?.invoke(u) } }
        // A link found while the rest are looked for: the list being chosen from fills.
        if (event.contains("\"linkFound\"")) { runCatching { kotlinx.serialization.json.Json.parseToJsonElement(event) as? kotlinx.serialization.json.JsonObject }.getOrNull()?.let { o -> EngineEvents.onLink?.invoke(o) }; return }
        if (!event.contains("\"webRequest\"")) return
        val o = runCatching { org.json.JSONObject(event) }.getOrNull() ?: return
        engineScope.launch { browser.event(o) }
    }

    override suspend fun engine(request: String) = host.call(request)
    override suspend fun extensionPrefs(): Map<String, Map<String, String>>? = runCatching {
        val o = Json.parseToJsonElement(host.call("""{"id":1,"method":"prefs","params":{}}""")).jsonObject["result"]!!.jsonObject
        o.mapValues { (_, m) -> m.jsonObject.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.toMap() }
    }.getOrNull()
    override suspend fun setExtensionPrefs(store: String, values: Map<String, String?>): Boolean = runCatching {
        val call = buildJsonObject { put("id", 1); put("method", "setPrefs"); putJsonObject("params") { put("store", store); putJsonObject("values") { values.forEach { (k, v) -> put(k, v) } } } }
        (Json.parseToJsonElement(host.call(call.toString())).jsonObject["result"] as? JsonPrimitive)?.booleanOrNull == true
    }.getOrDefault(false)
    /** Android 8 and later: the manga host is made for those (see engine-manga). */
    override suspend fun manga(request: String): String? = com.cinexdr.manga.boot.MangaRuntime.of(context)?.call(request)
    override val reads get() = com.cinexdr.manga.boot.MangaRuntime.supported
    private val saver by lazy { Saver(http) { url -> host.videoInterceptor(url) } }
    override val caster: Caster? by lazy { if (isTv) null else AndroidCaster(context, CastRelay { saver.clientFor(it) }) }
    override suspend fun save(stream: Stream, dir: String, name: String, most: Int, wants: (String, String) -> Boolean, told: (Long, Long, Float) -> Unit) =
        saver.save(stream.url, stream.type == "M3U8", requestHeaders(stream.headers, emptyMap(), AGENT), java.io.File(dir), name, most, if (lowMemory) 2 else 4, wants, told).path
            // In the Download folder, other apps find it at once.
            .also { if (it.startsWith(publicDownloads.path + "/")) runCatching { android.media.MediaScannerConnection.scanFile(context, arrayOf(it), null, null) } }
    override suspend fun saveText(text: Subtitle, of: Stream, path: String) = withContext(Dispatchers.IO) {
        // A source may keep its subtitles unreadable, and make them out as they come.
        val client = saver.clientFor(of.url)
        subtitleHeaders(text.headers, of.headers, emptyList()).any { h -> runCatching {
            client.newCall(Request.Builder().url(text.url).apply { requestHeaders(h, emptyMap(), AGENT).forEach { (k, v) -> header(k, v) } }.build()).execute().use { r -> if (!r.isSuccessful) false else { val b = r.body.bytes(); if (b.isEmpty() || b.size > 8_000_000) false else { java.io.File(path).writeBytes(b); true } } }
        }.getOrDefault(false) }
    }
    override suspend fun deleteTree(dir: String) { withContext(Dispatchers.IO) { java.io.File(dir).deleteRecursively() } }
    override suspend fun joinSaved(path: String, name: String) = withContext(Dispatchers.IO) { joinKept(java.io.File(path).parentFile, name)?.path }
    override suspend fun filesIn(dir: String) = withContext(Dispatchers.IO) { java.io.File(dir).listFiles().orEmpty().filter { it.isFile }.map { it.path } }
    override suspend fun deleteIfEmpty(dir: String) { withContext(Dispatchers.IO) { java.io.File(dir).let { if (it.isDirectory && it.list().isNullOrEmpty()) it.delete() } } }
    override suspend fun treeBytes(dir: String) = withContext(Dispatchers.IO) { java.io.File(dir).listFiles()?.sumOf { it.length() } ?: 0L }
    override fun fileThere(path: String) = java.io.File(path).let { it.isFile && it.length() > 0 }
    // Told by the nearest folder that is there: the Download folder's may not be, before it is written to.
    override fun freeBytes(path: String) = runCatching { generateSequence(java.io.File(path)) { it.parentFile }.firstOrNull { it.exists() }?.usableSpace ?: -1L }.getOrDefault(-1L)
    /** The Download folder everyone sees (where a file manager opens), and ours in it. */
    private val publicDownloads by lazy { java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "CineXDR+") }
    override fun places(): List<KeepPlace> = runCatching { context.getExternalFilesDirs("downloads").filterNotNull().filter { android.os.Environment.getExternalStorageState(it) == android.os.Environment.MEDIA_MOUNTED } }.getOrDefault(emptyList())
        .mapIndexed { i, f -> KeepPlace(f.path, if (i == 0) tr("This device") else runCatching { (context.getSystemService(Context.STORAGE_SERVICE) as android.os.storage.StorageManager).getStorageVolume(f)?.getDescription(context) }.getOrNull() ?: tr("Card or drive")) }
        .ifEmpty { listOf(KeepPlace(java.io.File(context.filesDir, "downloads").path, tr("This device"))) } +
        // Where other apps and a computer find them, and they stay when the app goes.
        listOfNotNull(runCatching { KeepPlace(publicDownloads.path, tr("Download folder"), shared = true) }.getOrNull()?.takeIf { android.os.Environment.getExternalStorageState() == android.os.Environment.MEDIA_MOUNTED })
    // Android 11 and later let an app write in the Download folder unasked; before that, it is asked for.
    override fun mayKeep(place: KeepPlace) {
        if (!place.shared || android.os.Build.VERSION.SDK_INT >= 30) return
        val a = activity?.get() ?: return
        if (a.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) a.requestPermissions(arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 72)
    }
    override fun busy(what: String?, part: Float) = SaveService.tell(context, what, part)
    override fun mayNotify() {
        val a = activity?.get() ?: return
        if (!isTv && android.os.Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) a.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 71)
    }
    override suspend fun clockOff(url: String) = withContext(Dispatchers.IO) {
        runCatching { http.newBuilder().cache(null).callTimeout(10, java.util.concurrent.TimeUnit.SECONDS).build().newCall(Request.Builder().url(by(url)).head().build()).execute().use { r -> r.headers.getDate("Date")?.let { now() - it.time } } }.getOrNull()
    }
    override suspend fun fetchSuggestions(url: String): String =
        http.newCall(Request.Builder().url(url).build()).awaitBody {
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            it.body.string()
        }

    override suspend fun fetch(url: String) = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(by(url)).build()).execute().use { if (!it.isSuccessful) throw IOException("HTTP ${it.code}"); it.body.string() }
    }
    override suspend fun follow(url: String) = withContext(Dispatchers.IO) {
        val client = http.newBuilder().callTimeout(12, java.util.concurrent.TimeUnit.SECONDS).followRedirects(false).build()
        var at = url
        // Step by step, so a step that leads to GitHub can go by its mirror; the address stays GitHub's.
        repeat(8) {
            // Short-link sites leave what isn't a browser waiting.
            client.newCall(Request.Builder().url(by(at)).header("User-Agent", AGENT).build()).execute().use { r ->
                if (!r.isRedirect) { if (!r.isSuccessful) throw IOException("HTTP ${r.code}"); return@withContext at to r.body.string() }
                val next = r.header("Location")?.let { r.request.url.resolve(it) }?.toString() ?: throw IOException("HTTP ${r.code}")
                at = next
            }
        }
        throw IOException("HTTP 310")
    }
    override suspend fun download(url: String, name: String) = withContext(Dispatchers.IO) {
        val out = File(File(context.filesDir, "plugins").apply { mkdirs() }, name)
        out.delete()
        http.newCall(Request.Builder().url(by(url)).build()).execute().use { r -> if (!r.isSuccessful) throw IOException("HTTP ${r.code}"); out.outputStream().use { r.body.byteStream().copyTo(it) } }
        out.path
    }
    override suspend fun delete(path: String) { withContext(Dispatchers.IO) { File(path).delete() } }
    override suspend fun read(name: String) = withContext(Dispatchers.IO) { File(context.filesDir, name).takeIf { it.exists() }?.readText() }
    override suspend fun write(name: String, text: String) = withContext(Dispatchers.IO) {
        val tmp = File(context.filesDir, "$name.tmp"); tmp.writeText(text); tmp.renameTo(File(context.filesDir, name)); Unit
    }
    override fun now() = System.currentTimeMillis()
    override fun today() = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
    override fun todayAt() = java.text.SimpleDateFormat("yyyy-MM-dd-HH-mm-ss", java.util.Locale.US).format(java.util.Date())
    override val language: String get() = java.util.Locale.getDefault().toLanguageTag()
    override val voice: Voice by lazy { OnlineVoice(AndroidVoice(context), AndroidSound(), java.io.File(context.cacheDir, "voice")) { java.util.Locale.getDefault().toLanguageTag() } }
    override val hour get() = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    /** Closed, as Back closes any other app: the next start begins at Home, not where it was left. */
    override fun leave() { activity?.get()?.finish() }
    override val updatesFrom: String? get() = runCatching { Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, "debug.cinexdr.updates") as String }.getOrNull()?.ifEmpty { null }
    /** This device's own chip family: a 32-bit TV takes the 32-bit one. */
    override fun updateFile(names: List<String>): String? {
        val wide = android.os.Build.SUPPORTED_64_BIT_ABIS.contains("arm64-v8a")
        return names.firstOrNull { it.endsWith(".apk") && (if (wide) "arm64-v8a" in it else "armeabi-v7a" in it) } ?: names.firstOrNull { it.endsWith(".apk") && "armeabi-v7a" in it }
    }
    /** Android's own installer puts it in place, asking the person as it always does. */
    override suspend fun update(url: String, told: (Float) -> Unit): String? = withContext(Dispatchers.IO) {
        val apk = File(context.cacheDir, "update.apk")
        http.newCall(Request.Builder().url(url).header("User-Agent", "CineXDR/${version}").build()).execute().use { r ->
            if (!r.isSuccessful) return@withContext tr("The update didn't download")
            val total = r.body.contentLength(); var got = 0L
            r.body.byteStream().use { i -> apk.outputStream().use { o -> val b = ByteArray(256 * 1024); while (true) { val n = i.read(b); if (n < 0) break; o.write(b, 0, n); got += n; if (total > 0) told(got.toFloat() / total) } } }
        }
        val installer = context.packageManager.packageInstaller
        val params = android.content.pm.PackageInstaller.SessionParams(android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (android.os.Build.VERSION.SDK_INT >= 31) setRequireUserAction(android.content.pm.PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("cinexdr.apk", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out) }; session.fsync(out) }
            val flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT or (if (android.os.Build.VERSION.SDK_INT >= 31) android.app.PendingIntent.FLAG_MUTABLE else 0)
            session.commit(android.app.PendingIntent.getBroadcast(context, id, android.content.Intent(context, UpdateResult::class.java), flags).intentSender)
        }
        null
    }
    @Composable override fun BackHandler(enabled: Boolean, onBack: () -> Unit) = SystemBack(enabled, onBack)
    @Composable override fun rememberPlayer(bufferMb: Int, software: Boolean): Player { val c = LocalContext.current; return remember { ExoVideo(c, http, if (bufferMb > 0) bufferMb.coerceAtMost(buffers.lastOrNull() ?: 16) else if (lowMemory) 24 else 96, bufferMb > 0, software, host::videoInterceptor, mobile = { mobileData }) } }
    @Composable override fun rememberPreview(): Player? { val c = LocalContext.current; return remember { ExoVideo(c, http, 16, false, false, host::videoInterceptor, preview = true) } }

    @OptIn(UnstableApi::class)
    @Composable override fun Video(player: Player, modifier: Modifier) {
        val exo = (player as ExoVideo).exo
        // A page's quiet one draws as the page does, so that it fades in under a picture (a SurfaceView is a black hole until its first frame).
        if (player.preview) { AndroidView({ c -> android.view.TextureView(c) }, modifier, onRelease = { exo.clearVideoTextureView(it) }) { v -> exo.setVideoTextureView(v) }; return }
        val p = player.looks
        AndroidView({ c -> PlayerView(c).apply { useController = false; isFocusable = false; keepScreenOn = true } }, modifier, onRelease = { it.player = null }) { v ->
            v.player = exo
            v.resizeMode = when (p.fit) { Fit.Fit -> AspectRatioFrameLayout.RESIZE_MODE_FIT; Fit.Zoom -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM; Fit.Stretch -> AspectRatioFrameLayout.RESIZE_MODE_FILL }
            v.subtitleView?.apply {
                setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * p.size / 100f)
                setBottomPaddingFraction(p.raise / 100f)
                setApplyEmbeddedFontSizes(false)
                val letters = when (p.font) { Letters.Plain -> android.graphics.Typeface.SANS_SERIF; Letters.Serif -> android.graphics.Typeface.SERIF; Letters.Mono -> android.graphics.Typeface.MONOSPACE }
                setStyle(CaptionStyleCompat(
                    p.text.at(p.textSolid), p.boxTint.at(p.boxSolid), 0,
                    when (p.edge) { Edge.None -> CaptionStyleCompat.EDGE_TYPE_NONE; Edge.Outline -> CaptionStyleCompat.EDGE_TYPE_OUTLINE; Edge.Shadow -> CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW },
                    if (p.text == Tint.Black) -1 else 0xFF000000.toInt(), android.graphics.Typeface.create(letters, if (p.bold) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL),
                ))
                outlineWidth(this, 2f * resources.displayMetrics.density * p.outline / 100)
            }
        }
    }
}

/**
 * Media3 draws every outline 2dp wide and has no setting for it. It keeps a painter for each line on the screen and makes
 * one only when there are more lines than painters: here they are made ahead, and all of them set to [px].
 * Should Media3 change inside (OutlineTest says so), outlines stay as they were. Kept by name in androidApp/proguard-rules.pro.
 */
@OptIn(UnstableApi::class)
private fun outlineWidth(v: SubtitleView, px: Float) = runCatching {
    val output = SubtitleView::class.java.getDeclaredField("output").apply { isAccessible = true }.get(v) as? android.view.View ?: return@runCatching
    @Suppress("UNCHECKED_CAST") val painters = output.javaClass.getDeclaredField("painters").apply { isAccessible = true }.get(output) as MutableList<Any?>
    val painter = Class.forName("androidx.media3.ui.SubtitlePainter")
    val width = painter.getDeclaredField("outlineWidth").apply { isAccessible = true }
    val make = painter.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }
    while (painters.size < 8) painters += make.newInstance(v.context)
    if (painters.all { width.getFloat(it) == px }) return@runCatching
    painters.forEach { width.setFloat(it, px) }
    output.invalidate()
}

@OptIn(UnstableApi::class)
private class ExoVideo(private val context: Context, http: OkHttpClient, private val bufferMb: Int, private val long: Boolean, private var software: Boolean, private val hook: (String) -> okhttp3.Interceptor?,
    /** A page's quiet one ([Platform.rememberPreview]): without sound, and so without taking it from other apps, until it is given some. */ val preview: Boolean = false, private val mobile: () -> Boolean = { false }) : Player {
    private var muted = preview
    private val heard = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()
    override fun mute(on: Boolean) { muted = on; exo.volume = if (on) 0f else 1f; if (preview) exo.setAudioAttributes(heard, !on) }
    override var positionMs by mutableLongStateOf(0L); private set
    override var durationMs by mutableLongStateOf(0L); private set
    override var bufferedMs by mutableLongStateOf(0L); private set
    override var playing by mutableStateOf(false); private set
    override var buffering by mutableStateOf(false); private set
    override var going by mutableStateOf(true); private set
    override val liveMs get() = exo.currentPosition
    override var ended by mutableStateOf(false); private set
    override var failure by mutableStateOf<Failure?>(null); private set
    override var refusedHttp = false
        private set
    private var youtubeFile = false
    override var height by mutableIntStateOf(0); private set
    override var shape by mutableStateOf<Way?>(null); private set
    override var showing by mutableStateOf(false); private set
    override var ratio by mutableFloatStateOf(16f / 9f); private set
    private val scope = MainScope()
    /** A refused subtitle is asked for again as from another of the sites it may belong to. */
    private val client = http.newBuilder().readTimeout(8, java.util.concurrent.TimeUnit.SECONDS).addInterceptor { chain ->
        // The torrent server answers once the piece asked for is in, which can be half a minute: it is waited for.
        val r = chain.request()
        if (r.url.host == "127.0.0.1" && r.url.port == 8090) chain.withReadTimeout(60, java.util.concurrent.TimeUnit.SECONDS).proceed(r) else chain.proceed(r)
    }.addInterceptor { chain ->
        // Some servers turn browsers away (403, 428) and let players in, as Nuvio's player finds: asked again as one, and so from then on.
        val r = chain.request()
        if (r.header("User-Agent") != AGENT) return@addInterceptor chain.proceed(r)
        val player = r.newBuilder().header("User-Agent", PLAYER_AGENT).build()
        if (synchronized(playerHosts) { r.url.host in playerHosts }) return@addInterceptor chain.proceed(player)
        val a = chain.proceed(r)
        if (a.code != 403 && a.code != 428) return@addInterceptor a
        a.close()
        chain.proceed(player).also { if (it.isSuccessful) synchronized(playerHosts) { playerHosts += r.url.host } }
    }.addInterceptor { chain ->
        // What the source itself does to its requests and answers, such as decoding its subtitles.
        val own = sourceHook?.value ?: return@addInterceptor chain.proceed(chain.request())
        try { own.intercept(chain) } catch (t: Throwable) {
            if (chain.call().isCanceled()) throw t as? IOException ?: IOException(t)
            android.util.Log.w("CineXDR+", "The source's own hook failed", t)
            chain.proceed(chain.request())
        }
    }.addInterceptor { chain ->
        val request = chain.request()
        val ways = subtitleAsks[request.url.toString()] ?: subtitleAsks.entries.firstOrNull { it.key.toHttpUrlOrNull() == request.url }?.value ?: return@addInterceptor chain.proceed(request)
        var answer: okhttp3.Response? = null
        for (way in ways) {
            answer?.close()
            answer = chain.proceed(request.newBuilder().apply { way.forEach { (k, v) -> header(k, v) } }.build())
            if (answer.isSuccessful) break
        }
        answer ?: chain.proceed(request)
    }.build()
    private val web = OkHttpDataSource.Factory(client)
    private var headers: Map<String, String> = emptyMap()
    @Volatile private var sourceHook: Lazy<okhttp3.Interceptor?>? = null
    @Volatile private var subtitleAsks: Map<String, List<Map<String, String>>> = emptyMap()
    /** Each address gets its own headers: a subtitle's server refuses the video's. */
    private val source = ResolvingDataSource.Factory(GoogleVideoChunks.Factory(web)) { spec ->
        val own = if (spec.uri.toString() in subtitleAsks) emptyMap() else headers
        spec.buildUpon().setHttpRequestHeaders(requestHeaders(own, spec.httpRequestHeaders, AGENT)).build()
    }
    /**
     * A stream of several sizes begins at the largest allowed, as mpv does on computers, rather than at Media3's guess of the
     * country's speed (a few Mbit/s): that began at 360p and only reached the size set after a while. A slow connection still
     * steps down once pieces are timed. One for every player made, so what was timed stays.
     * Before [exo]: its build uses this, and a lazy declared after it is still null then (every player made crashed).
     */
    private val meter by lazy { androidx.media3.exoplayer.upstream.DefaultBandwidthMeter.Builder(context).setInitialBitrateEstimate(50_000_000L).build() }
    /** As the player's own (build), for what is put together here. */
    private val sources by lazy { DefaultMediaSourceFactory(DefaultDataSource.Factory(context, source)).setSubtitleParserFactory(ReadingFactory) }
    /** A chip's decoder can also trip mid-film; the same stream is opened once more there before anything else. */
    private var mayRepeat = true
    private val monitor = PlaybackMonitor("video")
    var exo by mutableStateOf(build(software)); private set
    private fun build(soft: Boolean): ExoPlayer {
        val renderers = object : NextRenderersFactory(context) {
            // Subtitles see a clock of their own, shifted by what the person set.
            override fun buildTextRenderers(context: Context, output: TextOutput, outputLooper: android.os.Looper, extensionRendererMode: Int, out: java.util.ArrayList<Renderer>) {
                // Media3's own and no other: the add-on's second drawer cleared what this one showed.
                out += object : ForwardingRenderer(TextRenderer(output, outputLooper)) {
                    override fun render(positionUs: Long, elapsedRealtimeUs: Long) = super.render(positionUs - delayUs, elapsedRealtimeUs)
                }
            }
        }.apply {
            setEnableDecoderFallback(true)
            setExtensionRendererMode(if (soft) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        }
        return ExoPlayer.Builder(context, renderers)
            .setBandwidthMeter(meter)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(context, source)).setSubtitleParserFactory(ReadingFactory))
            // A size the person set is there to be filled; otherwise under a minute is plenty.
            .setLoadControl(DefaultLoadControl.Builder().setTargetBufferBytes(bufferMb * 1024 * 1024).setPrioritizeTimeOverSizeThresholds(false)
                // It starts once a second is in (not two and a half), as YouTube's own app does.
                .apply { if (long) setBufferDurationsMs(50_000, 600_000, 1_000, 2_500) else setBufferDurationsMs(DefaultLoadControl.DEFAULT_MIN_BUFFER_MS, DefaultLoadControl.DEFAULT_MAX_BUFFER_MS, 1_000, 2_500) }.build())
            .setAudioAttributes(heard, !muted)
            .setSeekParameters(androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC).build().also { made ->
                if (!preview) made.addListener(monitor)
                made.addListener(Listener(made)); if (muted) made.volume = 0f
                made.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
                    override fun onLoadCompleted(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, l: androidx.media3.exoplayer.source.LoadEventInfo, m: androidx.media3.exoplayer.source.MediaLoadData) {
                        if (made === exo && !showing) step(when (m.dataType) { C.DATA_TYPE_MANIFEST -> "playlist"; C.DATA_TYPE_MEDIA -> "piece of ${l.bytesLoaded / 1024}K"; else -> "other" })
                    }
                    override fun onVideoDecoderInitialized(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, name: String, at: Long, took: Long) { if (made === exo) step("decoder") }
                    override fun onLoadError(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, load: androidx.media3.exoplayer.source.LoadEventInfo, media: androidx.media3.exoplayer.source.MediaLoadData, error: java.io.IOException, wasCanceled: Boolean) {
                        if (made !== exo || wasCanceled || media.trackType != C.TRACK_TYPE_TEXT && media.trackFormat?.sampleMimeType != MimeTypes.APPLICATION_MEDIA3_CUES) return
                        subtitleTracks.firstOrNull { it.on }?.let { deadSubtitles = deadSubtitles + it.id }
                    }
                })
            }
    }

    private inner class Listener(private val of: ExoPlayer) : androidx.media3.common.Player.Listener {
        private val current get() = of === exo
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { if (current) going = playWhenReady }
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!current) return
            playing = isPlaying
            if (isPlaying) playedSince = System.currentTimeMillis() else if (playedSince > 0 && System.currentTimeMillis() - playedSince > 20_000) quiet = 0
            // Sound alone has no first picture to wait for.
            if (isPlaying && of.videoFormat == null && !of.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) showing = true
        }
        override fun onPlaybackStateChanged(state: Int) {
            if (!current) return
            buffering = state == androidx.media3.common.Player.STATE_BUFFERING; ended = state == androidx.media3.common.Player.STATE_ENDED
        }
        override fun onEvents(player: androidx.media3.common.Player, events: androidx.media3.common.Player.Events) { if (current) readTime() }
        override fun onTracksChanged(tracks: Tracks) { if (current) readTracks(tracks) }
        override fun onAudioSessionIdChanged(audioSessionId: Int) { if (current) applyBoost() }
        override fun onVideoSizeChanged(v: VideoSize) { if (current) { height = v.height; if (v.width > 0 && v.height > 0) { ratio = v.width * v.pixelWidthHeightRatio / v.height; shape = if (v.width * v.pixelWidthHeightRatio >= v.height) Way.Wide else Way.Tall } } }
        override fun onPlayerError(e: PlaybackException) {
            if (!current) return
            android.util.Log.w("CineXDR+", "${e.errorCodeName} software=$software at ${of.currentPosition}", e)
            val decode = e.errorCode in 4000..4999
            if (decode && mayRepeat && startedAt > 0 && System.currentTimeMillis() - startedAt > 15_000) { mayRepeat = false; of.prepare(); return }
            // Live, fallen behind what the playlist still has (paused, or slow to fetch): back to its edge, as a TV channel does.
            if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW && quiet < 5) { quiet++; buffering = true; of.seekToDefaultPosition(); of.prepare(); return }
            // A live playlist names a piece its server hasn't got yet, or no longer has (403, 404, 5xx): asked again, a little later.
            val live = of.isCurrentMediaItemLive && e.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
            // A server that stopped answering is asked again from the same place, the picture staying; then the next way of playing.
            if (showing && quiet < 5 && (live || e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED || e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT)) {
                quiet++; buffering = true
                val wait = longArrayOf(400, 1500, 3000, 5000, 8000)[quiet - 1]
                scope.launch { delay(wait); if (of === exo) of.prepare() }
                return
            }
            // A live channel that was playing, stopped by anything else in reading it (a piece cut short or garbled, a connection that
            // broke some other way): back to its edge, a little later, as a TV channel carries on, rather than the next stream or an
            // end; a channel has no other. Five times, counted again once it has played on for a while.
            if (showing && quiet < 5 && of.isCurrentMediaItemLive && e.errorCode in 2000..3999) {
                quiet++; buffering = true
                val wait = longArrayOf(400, 1500, 3000, 5000, 8000)[quiet - 1]
                scope.launch { delay(wait); if (of === exo) { of.seekToDefaultPosition(); of.prepare() } }
                return
            }
            // A playlist behind an address that doesn't say so (an add-on's own proxy): opened once more as one, as other players find by looking.
            if (!youtubeFile && !showing && !asList && e.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED && of.currentMediaItem?.localConfiguration?.mimeType == null) {
                asList = true
                of.currentMediaItem?.let { of.setMediaItem(it.buildUpon().setMimeType(MimeTypes.APPLICATION_M3U8).build(), of.currentPosition); of.prepare(); return }
            }
            refusedHttp = youtubeFile && generateSequence<Throwable>(e) { it.cause }.take(10).any {
                it is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException && it.responseCode in listOf(403, 410)
            }
            if (refusedHttp) readTime()
            failure = if (decode) Failure.Decode else Failure.Other
        }
        override fun onRenderedFirstFrame() { if (current) { if (!showing) android.util.Log.w("CineXDR+", "Picture ${System.currentTimeMillis() - openedAt} ms after opening: $steps"); startedAt = System.currentTimeMillis(); showing = true } }
    }
    private var startedAt = 0L
    /** It was opened again as a playlist. */
    private var asList = false
    /** Times it was asked again; forgotten once it has played on for a while. */
    private var quiet = 0
    private var playedSince = 0L
    private var openedAt = 0L
    private var steps = ""
    private fun step(what: String) { if (!showing && steps.length < 120) steps += "$what ${System.currentTimeMillis() - openedAt}  " }

    private fun readTime() { positionMs = exo.currentPosition; durationMs = exo.duration.coerceAtLeast(0); bufferedMs = exo.bufferedPosition }
    /** Since when a live stream has been waiting, once it had played. */
    private var stuckSince = 0L
    /**
     * A live stream that waits on and on without an error (its playlist stopped moving, a piece that never comes) starts again
     * at its edge, as a TV channel does; five times, then it is left as it is.
     */
    private fun unstick() {
        val now = System.currentTimeMillis()
        if (!(showing && going && buffering && exo.isCurrentMediaItemLive)) { stuckSince = 0; return }
        if (stuckSince == 0L) stuckSince = now
        else if (now - stuckSince > 12_000 && quiet < 5) { quiet++; stuckSince = now; exo.seekToDefaultPosition(); exo.prepare() }
    }
    // Once everything above exists.
    init { scope.launch { while (isActive) { readTime(); unstick(); if (!preview) monitor.poll(exo, youtubeFile); delay(500) } } }

    @Volatile private var delayUs = 0L
    /** The ids of the files made for this stream ([Subtitle.near]). */
    private var nearSubtitles: Set<String> = emptySet()
    override var subtitleTracks by mutableStateOf<List<Track>>(emptyList()); private set
    override var deadSubtitles by mutableStateOf<Set<String>>(emptySet()); private set
    // One dub at a time on cellular. The menu still lists the other available files.
    private var mobileAudio: Pair<MediaItem, YouTubeAudio>? = null
    override var audioTracks by mutableStateOf<List<Track>>(emptyList()); private set
    override var heights by mutableStateOf<List<Int>>(emptyList()); private set
    override var chosenHeight by mutableIntStateOf(0); private set
    override var speed by mutableFloatStateOf(1f); private set
    var looks by mutableStateOf(Prefs()); private set

    private fun readTracks(tracks: Tracks) {
        fun language(code: String?) = code?.takeIf { it != "und" }?.let { java.util.Locale.forLanguageTag(it).getDisplayLanguage(java.util.Locale.ENGLISH).ifBlank { it } }
        fun list(type: Int, what: String, name: (Format) -> String?): List<Track> {
            val all = tracks.groups.withIndex().filter { it.value.type == type }.flatMap { (g, group) ->
                (0 until group.length).filter { group.isTrackSupported(it, true) }.map { i -> Triple("$g:$i", group.getTrackFormat(i), group.isTrackSelected(i)) }
            }
            // Streams announce captions in the picture whether or not there are any: listed last, and never on by themselves.
            fun caption(f: Format) = f.sampleMimeType in setOf(MimeTypes.APPLICATION_CEA608, MimeTypes.APPLICATION_CEA708) || f.codecs?.contains("cea") == true
            val (captions, found) = all.partition { caption(it.second) }
            // The files made for this stream come first, then those the stream names itself (timed for it, though often gone: one
            // that fails gives way), then the source's others, timed for other copies of the video; the same one once.
            val (files, inside) = found.partition { (_, f, _) -> Regex("(^|:)s[0-9]+$").containsMatchIn(f.id.orEmpty()) }
            val (near, far) = files.partition { (_, f, _) -> f.id.orEmpty().substringAfterLast(':') in nearSubtitles }
            val given = near.mapNotNull { name(it.second) }.toSet()
            val real = near + inside.filter { name(it.second)?.let { n -> n !in given } ?: true } + far
            val labels = named(real.map { name(it.second) }, what); val ccLabels = named(captions.map { "Closed captions" }, what)
            return real.mapIndexed { n, (id, f, on) -> Track(id, labels[n], f.language, on) } + captions.mapIndexed { n, (id, f, on) -> Track(id, ccLabels[n], f.language, on, true) }
        }
        // CineXDR+: the language first (Hindi, English…); a file's own title only when it says something, not a site's name.
        val junk = Regex("""(\.[a-z]{2,5}(\b|$))|www|https?:|t\.me|@|hub|mkv|org""", RegexOption.IGNORE_CASE)
        fun trackName(f: Format): String? {
            val lang = language(f.language)
            val label = f.label?.trim()?.takeUnless { it.isEmpty() || junk.containsMatchIn(it) }
            return listOfNotNull(lang, label?.takeIf { lang == null || !it.contains(lang, true) }).joinToString(" · ").ifEmpty { null }
        }
        subtitleTracks = list(C.TRACK_TYPE_TEXT, tr("Other")) { f -> trackName(f) }
        audioTracks = mobileAudio?.second?.tracks() ?: list(C.TRACK_TYPE_AUDIO, tr("Audio")) { f -> trackName(f)?.let { l -> l + when (f.channelCount) { 6 -> "  5.1"; 8 -> "  7.1"; else -> "" } } }
        val video = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO }
        heights = video?.let { g -> (0 until g.length).filter { g.isTrackSupported(it, true) }.map { g.getTrackFormat(it).height }.filter { it > 0 }.distinct().sortedDescending() }.orEmpty().let { if (it.size > 1) it else emptyList() }
    }
    private fun override(id: String, type: Int) {
        val (g, i) = id.split(':').map { it.toInt() }
        val group = exo.currentTracks.groups.getOrNull(g) ?: return
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().setTrackTypeDisabled(type, false).setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i)).build()
    }
    override fun selectSubtitle(id: String?) {
        if (id == null) exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build() else override(id, C.TRACK_TYPE_TEXT)
    }
    override fun selectAudio(id: String) {
        val choice = mobileAudio
        if (choice == null) {
            if (!id.startsWith("yt:")) override(id, C.TRACK_TYPE_AUDIO)
            return
        }
        val (item, audio) = choice
        if (!audio.select(id)) return
        audioTracks = audio.tracks()
        val position = exo.currentPosition.coerceAtLeast(0)
        exo.setMediaSource(mergeAudio(item, listOf(audio.current)), position)
        exo.prepare()
    }
    private fun mergeAudio(item: MediaItem, audio: List<AudioFile>) =
        androidx.media3.exoplayer.source.MergingMediaSource(true, true, sources.createMediaSource(item),
            *audio.map { file -> sources.createMediaSource(MediaItem.fromUri(file.url)) }.toTypedArray())
    override fun selectHeight(height: Int) {
        chosenHeight = height
        val b = exo.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO).clearVideoSizeConstraints()
        val group = exo.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO }
        if (height > 0 && group != null) {
            val picks = (0 until group.length).filter { group.getTrackFormat(it).height == height }
            if (picks.isNotEmpty()) b.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, picks))
        }
        exo.trackSelectionParameters = b.build()
    }
    override fun changeSpeed(to: Float) { speed = to; exo.setPlaybackSpeed(to) }
    override fun delaySubtitles(ms: Long) { delayUs = ms * 1000 }
    override fun look(prefs: Prefs) { encoding = prefs.encoding; val sound = prefs.volume != looks.volume || prefs.boost != looks.boost; looks = prefs; if (sound) applyBoost() }
    private var enhancer: android.media.audiofx.LoudnessEnhancer? = null
    private var leveller: android.media.audiofx.AudioEffect? = null
    private fun dropEffects() { runCatching { enhancer?.release() }; runCatching { leveller?.release() }; enhancer = null; leveller = null }
    /** Louder than the video is, and quiet speech brought up beside loud scenes. Boxes without these effects play as they are. */
    private fun applyBoost() {
        dropEffects()
        val session = exo.audioSessionId
        if (session == C.AUDIO_SESSION_ID_UNSET) return
        if (looks.volume > 100) runCatching { enhancer = android.media.audiofx.LoudnessEnhancer(session).apply { setTargetGain(gainOf(looks.volume)); enabled = true } }
        if (looks.boost) runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                val channels = 2
                val config = android.media.audiofx.DynamicsProcessing.Config.Builder(android.media.audiofx.DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, channels, false, 0, true, 1, false, 0, true).build()
                leveller = android.media.audiofx.DynamicsProcessing(0, session, config).apply {
                    setMbcBandAllChannelsTo(0, android.media.audiofx.DynamicsProcessing.MbcBand(true, 20000f, 8f, 250f, 4f, -32f, 8f, -90f, 1f, 0f, 9f))
                    setLimiterAllChannelsTo(android.media.audiofx.DynamicsProcessing.Limiter(true, true, 0, 1f, 80f, 10f, -1.5f, 0f))
                    enabled = true
                }
            }
        }
    }
    override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {
        openedAt = System.currentTimeMillis(); steps = ""; android.util.Log.w("CineXDR+", "Opening ${stream.type} ${stream.quality}")
        refusedHttp = false
        youtubeFile = stream.youtubeClient != null && stream.type == "VIDEO"
        quiet = 0; stuckSince = 0; playedSince = 0; failure = null; ended = false; showing = false; startedAt = 0; mayRepeat = true; height = 0; asList = false
        if (software != this.software) { val old = exo; this.software = software; exo = build(software); old.release(); exo.setPlaybackSpeed(speed); applyBoost() }
        mobileAudio = null
        chosenHeight = 0; deadSubtitles = emptySet(); subtitleTracks = emptyList(); audioTracks = emptyList(); heights = emptyList()
        sourceHook = lazy { hook(stream.url) }
        nearSubtitles = subtitles.withIndex().filter { it.value.near }.map { "s${it.index}" }.toSet()
        headers = stream.headers; subtitleAsks = subtitles.associate { it.url to subtitleHeaders(it.headers, stream.headers, others.map { o -> o.headers }) }
        // Decoded by the processor, no more than 1080p of a stream that has several: a larger one works it hard and warms the phone.
        val most = if (software) (if (maxHeight in 1..1080) maxHeight else 1080) else maxHeight
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().clearOverrides()
            .setMaxVideoSize(if (most > 0) most * 16 / 9 else Int.MAX_VALUE, if (most > 0) most else Int.MAX_VALUE).build()
        val item = MediaItem.Builder().setUri(stream.url).setMimeType(when (stream.type) { "M3U8" -> MimeTypes.APPLICATION_M3U8; "DASH" -> MimeTypes.APPLICATION_MPD; else -> null })
            .setSubtitleConfigurations(subtitles.mapIndexed { i, s ->
                val path = s.url.substringBefore('?').lowercase()
                MediaItem.SubtitleConfiguration.Builder(Uri.parse(s.url)).setLabel(s.lang).setLanguage(s.lang)
                    .setId("s$i")
                    .setMimeType(when { s.kind == "srt" || path.endsWith(".srt") -> MimeTypes.APPLICATION_SUBRIP; s.kind == "ass" || s.kind == "ssa" || path.endsWith(".ass") || path.endsWith(".ssa") -> MimeTypes.TEXT_SSA; path.endsWith(".ttml") -> MimeTypes.APPLICATION_TTML; else -> MimeTypes.TEXT_VTT })
                    .build()
            }).build()
        // Its sound in files of their own (Aniyomi's audio tracks): played together with the picture, each a track to choose.
        // From the start, a stream's own beginning: for a live one its edge, not the oldest piece its playlist still has, which falls behind at once.
        if (stream.audio.isEmpty()) { if (startMs > 0) exo.setMediaItem(item, startMs) else exo.setMediaItem(item) }
        else {
            val files = if (stream.youtubeClient != null && stream.audio.size > 1 && mobile()) {
                val choice = YouTubeAudio(stream.audio)
                chooseSound(choice.tracks(), soundsOf(looks))?.let { choice.select(it.id) }
                mobileAudio = item to choice
                android.util.Log.d("CineXDR-YT", "Mobile startup: opening 1 of ${stream.audio.size} audio tracks")
                listOf(choice.current)
            } else stream.audio
            val merged = mergeAudio(item, files)
            if (startMs > 0) exo.setMediaSource(merged, startMs) else exo.setMediaSource(merged)
        }
        exo.prepare(); exo.playWhenReady = true; going = true
    }
    override fun toggle() { if (exo.playWhenReady) exo.pause() else exo.play() }
    override fun pause() = exo.pause()
    override fun seekTo(ms: Long) { exo.seekTo(ms); positionMs = ms }
    override fun seekExactly(ms: Long) { val usual = exo.seekParameters; exo.setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT); exo.seekTo(ms); exo.setSeekParameters(usual); positionMs = ms }
    override fun release() { scope.cancel(); dropEffects(); exo.release() }
}

/** Reads a subtitle by what is in it: servers name WebVTT, SubRip and SSA files anything, and old ones aren't in UTF-8. */
@OptIn(UnstableApi::class)
private object ReadingFactory : androidx.media3.extractor.text.SubtitleParser.Factory {
    private val real = androidx.media3.extractor.text.DefaultSubtitleParserFactory()
    private val texts = setOf(MimeTypes.TEXT_VTT, MimeTypes.APPLICATION_SUBRIP, MimeTypes.TEXT_SSA, MimeTypes.APPLICATION_TTML)
    override fun supportsFormat(format: Format) = real.supportsFormat(format)
    override fun getCueReplacementBehavior(format: Format) = real.getCueReplacementBehavior(format)
    // Only whole files are read this way: a stream's own come in pieces and say truly what they are.
    override fun create(format: Format): androidx.media3.extractor.text.SubtitleParser =
        if (format.sampleMimeType in texts && format.initializationData.isEmpty() && Regex("(^|:)s[0-9]+$").containsMatchIn(format.id.orEmpty())) Reading(format) else Raised(real.create(format), format.sampleMimeType == MimeTypes.TEXT_SSA)

    /**
     * Lines a file puts "at the bottom" go where the person set the bottom; ones placed elsewhere stay there.
     * An SSA file's own colours and bold give way to the person's style, as everything else in it does (italics stay: they say something),
     * as in CloudStream; and a line left empty, a sign's drawing without its words, isn't shown.
     */
    private fun raised(output: Consumer<androidx.media3.extractor.text.CuesWithTiming>, ssa: Boolean) = Consumer<androidx.media3.extractor.text.CuesWithTiming> { c ->
        output.accept(androidx.media3.extractor.text.CuesWithTiming(
            // Fansubs draw a sign's words twice or more (an outline beneath, the letters above): with their looks gone, once is enough, as CloudStream does.
            c.cues.filter { !ssa || it.bitmap != null || !it.text.isNullOrBlank() }.let { all -> if (ssa) all.distinctBy { listOf(it.text?.toString(), it.position, it.line, it.bitmap) } else all }.map { q ->
                val placed = if (q.lineType == androidx.media3.common.text.Cue.LINE_TYPE_NUMBER && q.line == -1f) q.buildUpon().setLine(androidx.media3.common.text.Cue.DIMEN_UNSET, androidx.media3.common.text.Cue.TYPE_UNSET).build() else q
                if (ssa) ownLooks(placed) else placed
            },
            c.startTimeUs, c.durationUs,
        ))
    }
    private fun ownLooks(q: androidx.media3.common.text.Cue): androidx.media3.common.text.Cue {
        val t = q.text as? android.text.Spanned ?: return q
        val s = android.text.SpannableString(t)
        s.getSpans(0, s.length, Any::class.java).forEach { span ->
            when {
                span is android.text.style.ForegroundColorSpan || span is android.text.style.BackgroundColorSpan -> s.removeSpan(span)
                span is android.text.style.StyleSpan && span.style and android.graphics.Typeface.BOLD != 0 -> {
                    val a = s.getSpanStart(span); val b = s.getSpanEnd(span); val f = s.getSpanFlags(span)
                    s.removeSpan(span)
                    if (span.style and android.graphics.Typeface.ITALIC != 0) s.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.ITALIC), a, b, f)
                }
            }
        }
        return q.buildUpon().setText(s).clearWindowColor().build()
    }
    /** A stream's SSA comes a line at a time ("Dialogue: …"), its drawings taken out as a file's are. */
    private class Raised(val parser: androidx.media3.extractor.text.SubtitleParser, val ssa: Boolean) : androidx.media3.extractor.text.SubtitleParser {
        override fun parse(data: ByteArray, offset: Int, length: Int, options: androidx.media3.extractor.text.SubtitleParser.OutputOptions, output: Consumer<androidx.media3.extractor.text.CuesWithTiming>) {
            if (!ssa) return parser.parse(data, offset, length, options, raised(output, false))
            val clean = withoutDrawings(String(data, offset, length, Charsets.UTF_8)).encodeToByteArray()
            parser.parse(clean, 0, clean.size, options, raised(output, true))
        }
        override fun reset() = parser.reset()
        override fun getCueReplacementBehavior() = parser.cueReplacementBehavior
    }
    private class Reading(val format: Format) : androidx.media3.extractor.text.SubtitleParser {
        private var parser: androidx.media3.extractor.text.SubtitleParser = real.create(format)
        override fun parse(data: ByteArray, offset: Int, length: Int, options: androidx.media3.extractor.text.SubtitleParser.OutputOptions, output: Consumer<androidx.media3.extractor.text.CuesWithTiming>) {
            val bytes = data.copyOfRange(offset, offset + length)
            val text = readText(bytes)
            val mime = when (subtitleKind(text)) { "vtt" -> MimeTypes.TEXT_VTT; "srt" -> MimeTypes.APPLICATION_SUBRIP; "ssa" -> MimeTypes.TEXT_SSA; "ttml" -> MimeTypes.APPLICATION_TTML; else -> null }
            if (mime == null) { parser.parse(data, offset, length, options, raised(output, format.sampleMimeType == MimeTypes.TEXT_SSA)); return }
            if (mime != format.sampleMimeType) parser = real.create(format.buildUpon().setSampleMimeType(mime).build())
            val ssa = mime == MimeTypes.TEXT_SSA
            val clean = (if (ssa) withoutDrawings(text) else text).encodeToByteArray()
            parser.parse(clean, 0, clean.size, options, raised(output, ssa))
        }
        override fun reset() = parser.reset()
        override fun getCueReplacementBehavior() = real.getCueReplacementBehavior(format)
    }
}

/** What files that aren't in UTF-8 are read as, when the person set it. */
@Volatile private var encoding: String? = null

private fun readText(b: ByteArray) = readText(b, encoding)

/**
 * Android before 7.1 knows only the certificate authorities of its day: GitHub's downloads (Let's Encrypt's ISRG Root X1)
 * and others since were "Trust anchor for certification path not found" there, so a TV on Android 6 couldn't update.
 * There, the system's own authorities and Mozilla's current list (assets/cacert.pem, from curl.se) are trusted together;
 * certificates are checked just as fully. Newer systems keep their own list alone.
 */
private fun oldAndroidTrust(context: Context): Pair<javax.net.ssl.SSLSocketFactory, javax.net.ssl.X509TrustManager>? {
    if (android.os.Build.VERSION.SDK_INT >= 25) return null
    return runCatching {
        val system = javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm()).apply { init(null as java.security.KeyStore?) }
            .trustManagers.filterIsInstance<javax.net.ssl.X509TrustManager>().first()
        trustWith(system.acceptedIssuers.toList(), context.assets.open("cacert.pem").use { it.readBytes().decodeToString() }).also { (f, _) ->
            // What the app reaches by other ways (an extension's own page, say) trusts the same.
            javax.net.ssl.HttpsURLConnection.setDefaultSSLSocketFactory(f)
        }
    }.getOrNull()
}
