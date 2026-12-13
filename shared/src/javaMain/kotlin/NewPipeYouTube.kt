package com.cinexdr

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.util.concurrent.TimeUnit

/** YouTube's streams through NewPipe's extractor (it deciphers what YouTube hides), on Android and the desktop. */
object NewPipeYouTube {
    @Volatile private var ready = false
    private fun init() {
        if (ready) return
        synchronized(this) { if (!ready) { NewPipe.init(OkDownloader, Localization("en", "IN")); ready = true } }
    }

    private class Kept(val at: Long, val info: StreamInfo)
    private val kept = object : LinkedHashMap<String, Kept>(16, .75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Kept>?) = size > 40 }

    /** What plays after a video (YouTube's "next" page) is never read here and is the slowest ask of all: answered empty. */
    private val lean = ThreadLocal<Boolean>()
    /** One extraction per video at a time: a second asker (the page opening after a finger came down on it) waits on the first. */
    private val asking = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.CompletableFuture<StreamInfo>>()
    private fun info(id: String): StreamInfo {
        synchronized(kept) { kept[id]?.takeIf { System.currentTimeMillis() - it.at < 3_600_000 }?.let { return it.info } }
        val mine = java.util.concurrent.CompletableFuture<StreamInfo>()
        val running = asking.putIfAbsent(id, mine)
        if (running != null) return try { running.get(40, TimeUnit.SECONDS) } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e }
        try {
            init()
            lean.set(true)
            val i = try { StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$id") } finally { lean.set(false) }
            synchronized(kept) { kept[id] = Kept(System.currentTimeMillis(), i) }
            mine.complete(i)
            return i
        } catch (e: Throwable) { mine.completeExceptionally(e); throw e } finally { asking.remove(id, mine) }
    }

    /** Asked ahead, as a finger comes down on a video: by the time its page opens, its streams are here. */
    fun warm(id: String) {
        synchronized(kept) { if (kept[id] != null) return }
        if (asking.containsKey(id)) return
        Thread { runCatching { info(id) } }.apply { isDaemon = true }.start()
    }

    private fun http(url: String?) = url != null && (url.startsWith("https://") || url.startsWith("http://"))

    suspend fun media(id: String, audioOnly: Boolean): YouTubeMedia? = withContext(Dispatchers.IO) {
        val info = runCatching { info(id) }.getOrNull() ?: return@withContext null
        val audios = info.audioStreams.filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.isUrl && http(it.content) }
        val plain = audios.filter { it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL }.ifEmpty { audios.filter { it.audioTrackType != AudioTrackType.DESCRIPTIVE } }.ifEmpty { audios }
        // Music wants the best sound; a video's picture goes best with AAC, which plays everywhere.
        val audio = (if (audioOnly) plain.maxByOrNull { it.averageBitrate } else plain.maxWithOrNull(compareBy({ if (it.format == MediaFormat.M4A) 1 else 0 }, { it.averageBitrate })))
            ?.let { YouTubeFile(it.content, youTubeStreamHeaders(it.content), it.format?.mimeType) }
        val art = info.thumbnails.maxByOrNull { it.height }?.url
        if (audioOnly) return@withContext YouTubeMedia(info.name, info.uploaderName, art, info.duration * 1000, audio, emptyList(), null)
        // Each language's sound, where the video is dubbed (YouTube's multi-audio): its own first, then the rest by name.
        val tracks = audios.filter { it.audioTrackId != null && it.audioTrackType != AudioTrackType.DESCRIPTIVE }.groupBy { it.audioTrackId }
            .mapNotNull { (_, l) -> l.maxByOrNull { if (it.format == MediaFormat.M4A) it.averageBitrate + 1_000_000 else it.averageBitrate } }
            .map { t ->
                val lang = t.audioLocale?.getDisplayLanguage(java.util.Locale.ENGLISH)?.ifBlank { null } ?: t.audioTrackName?.substringBefore(',')?.trim() ?: "Audio"
                val own = t.audioTrackType == AudioTrackType.ORIGINAL || t.audioTrackName?.contains("original", true) == true
                Triple(own, if (own) "$lang (Original)" else lang, t.content)
            }.sortedWith(compareBy({ !it.first }, { it.second }))
        val sound = when {
            audio == null -> emptyList()
            tracks.size > 1 -> tracks.map { AudioFile(it.second, it.third) }
            else -> listOf(AudioFile(tracks.firstOrNull()?.second ?: tr("Original"), audio.url))
        }
        val direct = { v: org.schabi.newpipe.extractor.stream.VideoStream -> v.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && v.isUrl && http(v.content) }
        val videos = (info.videoStreams.filter(direct) + if (audio != null) info.videoOnlyStreams.filter(direct) else emptyList())
            .groupBy { it.height }.mapNotNull { (h, l) ->
                val best = l.maxWithOrNull(compareBy({ if (it.isVideoOnly == (tracks.size > 1)) 1 else 0 }, { if (it.codec.orEmpty().startsWith("avc")) 1 else 0 }, { it.fps })) ?: return@mapNotNull null
                Stream("YouTube ${h}p" + if (best.fps > 30) "${best.fps}" else "", best.content, h, "VIDEO", youTubeStreamHeaders(best.content), false, audio = if (best.isVideoOnly) sound else emptyList(), from = "YouTube")
            }.sortedByDescending { it.quality }
        val subs = info.subtitles.filter { it.format == MediaFormat.VTT && it.isUrl }.sortedBy { it.isAutoGenerated }.take(10)
            .map { YouTubeFile(it.content, emptyMap(), "text/vtt", it.languageTag + if (it.isAutoGenerated) " (auto)" else "") }
        // VOD also has a manifest, which is not necessarily playable as a live playlist.
        val live = if (videos.isNotEmpty() && info.duration > 0 && !info.streamType.name.contains("LIVE")) null
            else listOf(info.hlsUrl, info.dashMpdUrl).firstOrNull { !it.isNullOrBlank() && http(it) }
        YouTubeMedia(info.name, info.uploaderName, art, info.duration * 1000, audio, videos, live, subs)
    }

    private object OkDownloader : Downloader() {
        private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36"
        private val client = okhttp3.OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        override fun execute(request: Request): Response {
            // What plays after the video (its "next" page) is never read here, and is the slowest ask of them all: answered empty.
            if (lean.get() == true && "/youtubei/v1/next" in request.url()) return Response(200, "OK", emptyMap(), "{\"responseContext\":{},\"contents\":{},\"currentVideoEndpoint\":{},\"trackingParams\":\"\"}", request.url())
            val body = request.dataToSend()?.toRequestBody(null as okhttp3.MediaType?)
            val b = okhttp3.Request.Builder().url(request.url()).method(request.httpMethod(), body).header("User-Agent", UA)
            request.headers().forEach { (name, values) -> b.removeHeader(name); values.forEach { b.addHeader(name, it) } }
            client.newCall(b.build()).execute().use { r ->
                if (r.code == 429) throw org.schabi.newpipe.extractor.exceptions.ReCaptchaException("reCaptcha challenge requested", request.url())
                return Response(r.code, r.message, r.headers.toMultimap(), r.body.string(), r.request.url.toString())
            }
        }
    }
}
