package com.cinexdr.yt

// Adapted from BitChord (github.com/kushagrasinghx/BitChord, GPL-3.0): its InnerTubeX stream resolver and PO-token
// WebView, which use MetrolistGroup's InnerTubeX (GPL-3.0). CineXDR+ is GPL-3.0 too.

import android.content.Context
import android.util.Log
import android.webkit.CookieManager
import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.InnerTubeLogLevel
import com.metrolist.innertubex.InnerTubeLogger
import com.metrolist.innertubex.cipher.PlayerConfigRepository
import com.metrolist.innertubex.cipher.RemotePlayerConfigStore
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.TokenProvider
import com.metrolist.innertubex.extraction.TokenProviderCapabilities
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.extraction.generateClientPlaybackNonce
import com.metrolist.innertubex.models.YouTubeLocale
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

internal object YtLog {
    private const val TAG = "CineXDR-YT"
    fun d(tag: String, m: String, e: Throwable? = null) { Log.d(TAG, "$tag: $m", e) }
    fun i(tag: String, m: String, e: Throwable? = null) { Log.i(TAG, "$tag: $m", e) }
    fun w(tag: String, m: String, e: Throwable? = null) { Log.w(TAG, "$tag: $m", e) }
    fun e(tag: String, m: String, e: Throwable? = null) { Log.e(TAG, "$tag: $m", e) }
}

internal object YtHttp {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).retryOnConnectionFailure(true).build()
    }
}

/** One stream InnerTubeX found: where it is and what it must be asked with. */
class YtFound(val url: String, val headers: Map<String, String>, val mime: String?, val kbps: Int, val client: String)

/**
 * YouTube's streams as BitChord gets them: InnerTubeX picks the app (client) to ask as, deciphers what it is given, and adds
 * the PO token a WebView's BotGuard mints, so the address it gives is one YouTube's servers will serve.
 */
object YtStreams {
    private const val TAG = "YtStreams"
    private const val PLAYER_CONFIG_URL = "https://raw.githubusercontent.com/ZemerTeam/zemer-cipher/master/library/src/main/assets/player_configs.json"
    @Volatile private var ready = false
    private var prefs: android.content.SharedPreferences? = null
    private var playerDir: File? = null
    private var tokens: TokenProvider? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()

    fun init(context: Context) {
        if (ready) return
        synchronized(this) {
            if (ready) return
            val app = context.applicationContext
            prefs = app.getSharedPreferences("innertubex_player_config", Context.MODE_PRIVATE)
            playerDir = File(app.filesDir, "innertubex_players").apply { mkdirs() }
            val webView by lazy { runCatching { CookieManager.getInstance() }.isSuccess }
            tokens = PoTokenGenerator(createMinter = { PoTokenWebView.getNewPoTokenGenerator(app) }, available = { webView }).asTokenProvider()
            ready = true
            scope.launch {
                runCatching {
                    cipher.setPreprocessedPlayerCache(::readPlayer, ::writePlayer)
                    kotlinx.coroutines.delay(1_500)
                    innerTube.visitorData = innerTube.visitorData ?: innerTube.fetchFreshVisitorData()
                    extractor.prewarm()
                }.onFailure { YtLog.w(TAG, "warm-up failed: ${it.message}") }
            }
        }
    }

    private fun readPlayer(key: String): String? = playerDir?.let { File(it, key) }?.takeIf { it.isFile }?.readText()
    private fun writePlayer(key: String, value: String?) {
        val dir = playerDir ?: return
        val f = File(dir, key)
        if (value == null) { f.delete(); return }
        val tmp = File(dir, "$key.tmp"); tmp.writeText(value); tmp.renameTo(f)
        dir.listFiles()?.filter { !it.name.endsWith(".tmp") }?.sortedByDescending { it.lastModified() }?.drop(3)?.forEach { it.delete() }
    }

    private val tokenProvider = object : TokenProvider {
        override val capabilities: TokenProviderCapabilities get() = tokens?.capabilities ?: TokenProviderCapabilities(providers = emptySet(), usesWebView = false)
        override suspend fun getPoToken(videoId: String, visitorData: String, cookie: String?) = tokens?.getPoToken(videoId, visitorData, cookie)
        override suspend fun close() { tokens?.close() }
    }

    private val http = HttpClient(OkHttp) {
        engine { preconfigured = YtHttp.client }
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }) }
        install(HttpTimeout) { requestTimeoutMillis = 30_000; connectTimeoutMillis = 15_000; socketTimeoutMillis = 20_000 }
        expectSuccess = false
    }
    private val logger = InnerTubeLogger { ev ->
        if (ev.level == InnerTubeLogLevel.DEBUG) return@InnerTubeLogger
        val line = "ITX ${ev.tag}: ${ev.message}" + if (ev.details.isEmpty()) "" else ev.details.entries.joinToString(prefix = " [", postfix = "]") { "${it.key}=${it.value}" }
        if (ev.level == InnerTubeLogLevel.INFO) YtLog.d(TAG, line) else YtLog.w(TAG, line)
    }
    private val repository = object : PlayerConfigRepository {
        override val enabled: Boolean get() = prefs != null
        override val sourceUrl: String = PLAYER_CONFIG_URL
        override val defaultSourceUrl: String = PLAYER_CONFIG_URL
        override var cachedJson: String
            get() = prefs?.getString("json", null).orEmpty()
            set(v) { prefs?.edit()?.putString("json", v)?.apply() }
        override var cachedAtMs: Long
            get() = prefs?.getLong("cached_at_ms", 0L) ?: 0L
            set(v) { prefs?.edit()?.putLong("cached_at_ms", v)?.apply() }
        override var cachedSourceUrl: String
            get() = prefs?.getString("source_url", null).orEmpty()
            set(v) { prefs?.edit()?.putString("source_url", v)?.apply() }
        override var cachedEtag: String
            get() = prefs?.getString("etag", null).orEmpty()
            set(v) { prefs?.edit()?.putString("etag", v)?.apply() }
    }
    private val innerTube = InnerTube(http, logger = logger)
    private val remoteStore = RemotePlayerConfigStore(http, repository, logger)
    private val cipher = YouTubeCipherService(http, remoteStore, logger)
    private val extractor = InnerTubeExtractor(
        configParser = YtConfigParserImpl(http, innerTube, remoteStore, logger),
        cipherService = cipher, innerTube = innerTube, tokenProvider = tokenProvider, logger = logger,
    )

    /** The apps that gave an address YouTube's servers then refused, per video, for ten minutes. */
    private val refused = ConcurrentHashMap<String, ConcurrentHashMap<String, Long>>()
    private val minted = ConcurrentHashMap<String, Pair<String, String>>()

    private suspend fun session(cookie: String?, region: String?, language: String) = lock.withLock {
        if (innerTube.cookie != cookie) innerTube.cookie = cookie
        innerTube.locale = YouTubeLocale(gl = region?.uppercase() ?: "IN", hl = language)
        if (innerTube.visitorData.isNullOrBlank()) innerTube.visitorData = runCatching { innerTube.fetchFreshVisitorData() }.getOrNull()
    }

    private fun skipped(id: String): Set<String> {
        val m = refused[id] ?: return emptySet()
        val now = System.currentTimeMillis(); m.entries.removeAll { it.value <= now }
        return m.keys.toSet()
    }

    /** The best sound of video [id], or null where InnerTubeX finds none. */
    suspend fun audio(id: String, cookie: String?, region: String?, language: String): YtFound? = try {
        session(cookie, region, language)
        val s = withTimeout(25_000) {
            extractor.extract(
                videoId = id,
                hints = ContentHints().withStreamCapabilities(allowHls = false, allowSabr = false, allowBoundedRange = true),
                excludedClients = skipped(id), audioQuality = AudioQuality.AUTO, clientPlaybackNonce = generateClientPlaybackNonce(),
            )
        }
        if (s == null || s.sabrBootstrap != null) null else {
            minted[s.audioUrl] = id to s.profileId
            if (minted.size > 64) minted.clear()
            YtFound(s.audioUrl, s.headers, s.mimeType, (s.bitrate ?: 0) / 1000, s.clientName)
        }
    } catch (e: CancellationException) { throw e } catch (e: Throwable) { YtLog.w(TAG, "audio $id failed: ${e.message}"); null }

    /** A video's picture of at most [maxHeight] lines and its sound, or null. */
    suspend fun video(id: String, maxHeight: Int, cookie: String?, region: String?, language: String): Pair<YtFound, YtFound?>? = try {
        session(cookie, region, language)
        val s = withTimeout(25_000) {
            extractor.extract(
                videoId = id,
                hints = ContentHints(wantVideo = true, maxVideoHeight = maxHeight).withStreamCapabilities(allowHls = false, allowSabr = false, allowBoundedRange = true),
                excludedClients = skipped(id), audioQuality = AudioQuality.AUTO, clientPlaybackNonce = generateClientPlaybackNonce(),
            )
        }
        val v = s?.videoUrl
        if (s == null || v == null || s.sabrBootstrap != null) null
        else YtFound(v, s.headers, s.videoMimeType, s.videoHeight ?: 0, s.clientName) to YtFound(s.audioUrl, s.headers, s.mimeType, (s.bitrate ?: 0) / 1000, s.clientName)
    } catch (e: CancellationException) { throw e } catch (e: Throwable) { YtLog.w(TAG, "video $id failed: ${e.message}"); null }

    /** The player was refused [url]: the app that gave it isn't asked again for that video a while. */
    fun refusedUrl(url: String) {
        val (id, profile) = minted.remove(url) ?: return
        refused.getOrPut(id) { ConcurrentHashMap() }[profile] = System.currentTimeMillis() + 10 * 60_000L
        scope.launch { runCatching { cipher.refreshAfterStreamRejection() } }
    }
}
