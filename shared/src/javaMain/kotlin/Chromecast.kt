package com.cinexdr

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.security.cert.X509Certificate
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * Chromecast's own way of being spoken to (CASTV2): one TLS connection on its port 8009, messages of a few fields (protobuf), each
 * carrying JSON. Its standard player (the Default Media Receiver, CC1AD845) is started on the TV and given the video's address.
 * Google's Cast library isn't used: it isn't free software.
 */
internal object CastV2 {
    const val receiver = "receiver-0"
    const val app = "CC1AD845"
    const val connection = "urn:x-cast:com.google.cast.tp.connection"
    const val heartbeat = "urn:x-cast:com.google.cast.tp.heartbeat"
    const val receiverNs = "urn:x-cast:com.google.cast.receiver"
    const val media = "urn:x-cast:com.google.cast.media"

    class Message(val source: String, val destination: String, val namespace: String, val payload: String)

    private fun varint(out: ByteArrayOutputStream, v: Long) { var x = v; while (true) { if (x and 0x7FL.inv() == 0L) { out.write(x.toInt()); return }; out.write(((x and 0x7F) or 0x80).toInt()); x = x ushr 7 } }
    private fun text(out: ByteArrayOutputStream, field: Int, s: String) { val b = s.toByteArray(); varint(out, (field shl 3 or 2).toLong()); varint(out, b.size.toLong()); out.write(b) }

    fun encode(m: Message): ByteArray = ByteArrayOutputStream().also { o ->
        varint(o, (1 shl 3).toLong()); varint(o, 0)  // protocol_version CASTV2_1_0
        text(o, 2, m.source); text(o, 3, m.destination); text(o, 4, m.namespace)
        varint(o, (5 shl 3).toLong()); varint(o, 0)  // payload_type STRING
        text(o, 6, m.payload)
    }.toByteArray()

    fun decode(b: ByteArray): Message {
        var at = 0
        fun varint(): Long { var r = 0L; var shift = 0; while (true) { val c = b[at++].toInt() and 0xFF; r = r or ((c and 0x7F).toLong() shl shift); if (c and 0x80 == 0) return r; shift += 7 } }
        val got = HashMap<Int, String>()
        while (at < b.size) {
            val key = varint(); val field = (key ushr 3).toInt()
            when ((key and 7).toInt()) {
                0 -> varint()
                2 -> { val n = varint().toInt(); got[field] = String(b, at, n); at += n }
                5 -> at += 4
                1 -> at += 8
                else -> break
            }
        }
        return Message(got[2].orEmpty(), got[3].orEmpty(), got[4].orEmpty(), got[6].orEmpty())
    }

    /** The video's kind, as the TV's player is told it. */
    fun contentType(stream: Stream, address: String): String {
        val name = stream.url.substringBefore('?').substringAfterLast('.').lowercase()
        return when {
            stream.type.equals("M3U8", true) || name == "m3u8" || address.substringBefore('?').endsWith(".m3u8") -> "application/x-mpegURL"
            stream.type.equals("DASH", true) || name == "mpd" -> "application/dash+xml"
            name == "mkv" -> "video/x-matroska"
            name == "webm" -> "video/webm"
            else -> "video/mp4"
        }
    }

    /** The LOAD that sets the video going on the TV. */
    fun load(id: Int, address: String, type: String, about: CastAbout?, startMs: Long, subtitles: List<Pair<Subtitle, String>>, on: Int?): JsonObject = buildJsonObject {
        put("type", "LOAD"); put("requestId", id); put("autoplay", true); put("currentTime", startMs / 1000.0)
        putJsonObject("media") {
            put("contentId", address); put("contentUrl", address); put("contentType", type); put("streamType", "BUFFERED")
            putJsonObject("metadata") {
                put("metadataType", 0)
                about?.let { a ->
                    put("title", a.title); a.subtitle?.let { put("subtitle", it) }
                    a.image?.let { i -> putJsonArray("images") { add(buildJsonObject { put("url", i) }) } }
                }
            }
            if (subtitles.isNotEmpty()) {
                putJsonArray("tracks") {
                    subtitles.forEachIndexed { i, (s, url) -> add(buildJsonObject {
                        put("trackId", i + 1); put("type", "TEXT"); put("subtype", "SUBTITLES"); put("trackContentId", url); put("trackContentType", "text/vtt")
                        put("name", s.lang); put("language", s.lang)
                    }) }
                }
                putJsonObject("textTrackStyle") { put("backgroundColor", "#00000000"); put("edgeType", "OUTLINE"); put("edgeColor", "#000000FF"); put("fontScale", 1.0) }
            }
        }
        if (on != null) putJsonArray("activeTrackIds") { add(kotlinx.serialization.json.JsonPrimitive(on)) }
    }
}

/** A video on a Chromecast or Google TV at [host]:[port], driven from here. */
class ChromecastPlayer(override val target: CastTarget, private val host: String, private val port: Int, private val relay: CastRelay) : CastPlayer {
    private val json = Json { ignoreUnknownKeys = true }
    private val work = Executors.newSingleThreadScheduledExecutor { Thread(it, "chromecast").apply { isDaemon = true } }
    private var socket: SSLSocket? = null
    private var out: DataOutputStream? = null
    private var transport: String? = null
    private var session: String? = null
    private var mediaSession: Int? = null
    private var next = 1
    private var closed = false
    private var waitingApp: ((String) -> Unit)? = null
    private var subtitleIds: List<Pair<String, Subtitle>> = emptyList()

    override var lost by mutableStateOf(false); private set
    override var failure by mutableStateOf<Failure?>(null); private set
    private var state by mutableStateOf("IDLE")
    private var atMs by mutableLongStateOf(0L)
    private var atTime = 0L
    private var rate by mutableFloatStateOf(1f)
    override var durationMs by mutableLongStateOf(0L); private set
    override var showing by mutableStateOf(false); private set
    override var ended by mutableStateOf(false); private set
    private var loading by mutableStateOf(false)
    private var activeTrack by mutableStateOf<Int?>(null)
    override var about: CastAbout? = null

    override val positionMs: Long get() = if (state == "PLAYING") (atMs + ((System.currentTimeMillis() - atTime) * rate).toLong()).coerceAtMost(durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE) else atMs
    override val bufferedMs get() = positionMs
    override val playing get() = state == "PLAYING"
    override val going get() = state == "PLAYING" || state == "BUFFERING" || loading
    override val buffering get() = state == "BUFFERING" || loading
    override val height get() = 0
    override val subtitleTracks get() = subtitleIds.mapIndexed { i, (_, s) -> Track((i + 1).toString(), s.lang, s.lang, activeTrack == i + 1) }
    override val deadSubtitles get() = emptySet<String>()
    override val audioTracks get() = emptyList<Track>()
    override val heights get() = emptyList<Int>()
    override val chosenHeight get() = 0
    override val speed get() = rate

    private fun send(destination: String, namespace: String, payload: JsonObject) {
        val o = out ?: return
        val b = CastV2.encode(CastV2.Message("sender-0", destination, namespace, payload.toString()))
        synchronized(o) { o.writeInt(b.size); o.write(b); o.flush() }
    }
    private fun ask(type: String, extra: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}): Int = next++.also { id ->
        val t = transport ?: return@also
        send(t, CastV2.media, buildJsonObject { put("type", type); put("requestId", id); mediaSession?.let { put("mediaSessionId", it) }; extra() })
    }

    /** Connects, starts the TV's player, and gives back its transport; null where it couldn't. */
    private fun ready(): String? {
        transport?.let { return it }
        if (socket == null) {
            val trust = object : X509TrustManager {
                // A Chromecast's certificate is its own, signed by no one a device knows; it is on this network, asked by its address.
                override fun checkClientTrusted(c: Array<out X509Certificate>?, a: String?) {}
                override fun checkServerTrusted(c: Array<out X509Certificate>?, a: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
            val tv = InetSocketAddress(host, port)
            val s = (ctx.socketFactory.createSocket() as SSLSocket).apply { connect(tv, 8000); soTimeout = 0; startHandshake() }
            socket = s; out = DataOutputStream(s.outputStream)
            Thread({ listen(DataInputStream(s.inputStream)) }, "chromecast-in").apply { isDaemon = true; start() }
            send(CastV2.receiver, CastV2.connection, buildJsonObject { put("type", "CONNECT") })
            work.scheduleWithFixedDelay({ runCatching { send(CastV2.receiver, CastV2.heartbeat, buildJsonObject { put("type", "PING") }) } }, 5, 5, TimeUnit.SECONDS)
            work.scheduleWithFixedDelay({ runCatching { if (mediaSession != null && state != "IDLE") ask("GET_STATUS") } }, 3, 3, TimeUnit.SECONDS)
        }
        val got = java.util.concurrent.CompletableFuture<String>()
        waitingApp = { got.complete(it) }
        send(CastV2.receiver, CastV2.receiverNs, buildJsonObject { put("type", "LAUNCH"); put("appId", CastV2.app); put("requestId", next++) })
        val t = runCatching { got.get(20, TimeUnit.SECONDS) }.getOrNull() ?: return null
        transport = t
        send(t, CastV2.connection, buildJsonObject { put("type", "CONNECT") })
        return t
    }

    private fun listen(input: DataInputStream) {
        try {
            while (!closed) {
                val n = input.readInt(); if (n <= 0 || n > 1 shl 20) break
                val b = ByteArray(n); input.readFully(b)
                val m = CastV2.decode(b)
                val o = runCatching { json.parseToJsonElement(m.payload).jsonObject }.getOrNull() ?: continue
                heard(m, o)
            }
        } catch (_: Throwable) {}
        if (!closed) lost = true
    }

    private fun JsonElement?.str() = runCatching { this?.jsonPrimitive?.contentOrNull }.getOrNull()

    private fun heard(m: CastV2.Message, o: JsonObject) {
        when (o["type"].str()) {
            "PING" -> send(m.source, CastV2.heartbeat, buildJsonObject { put("type", "PONG") })
            "CLOSE" -> if (m.source == CastV2.receiver || m.source == transport) { if (!closed) lost = true }
            "RECEIVER_STATUS" -> {
                val apps = runCatching { o["status"]!!.jsonObject["applications"]?.jsonArray }.getOrNull()
                val ours = apps?.firstOrNull { it.jsonObject["appId"].str() == CastV2.app }?.jsonObject
                if (ours != null) { session = ours["sessionId"].str(); ours["transportId"].str()?.let { t -> waitingApp?.invoke(t); waitingApp = null } }
                else if (transport != null && apps != null) lost = true  // Another app took the TV.
            }
            "MEDIA_STATUS" -> runCatching { o["status"]?.jsonArray?.firstOrNull()?.jsonObject }.getOrNull()?.let { status(it) }
            "LOAD_FAILED", "LOAD_CANCELLED", "INVALID_REQUEST" -> { loading = false; if (o["type"].str() == "LOAD_FAILED") failure = Failure.Other }
        }
    }

    private fun status(s: JsonObject) {
        s["mediaSessionId"]?.jsonPrimitive?.intOrNull?.let { mediaSession = it }
        val now = s["playerState"].str() ?: state
        s["currentTime"]?.jsonPrimitive?.doubleOrNull?.let { atMs = (it * 1000).toLong(); atTime = System.currentTimeMillis() }
        s["playbackRate"]?.jsonPrimitive?.doubleOrNull?.let { rate = it.toFloat() }
        runCatching { s["media"]?.jsonObject?.get("duration")?.jsonPrimitive?.doubleOrNull }.getOrNull()?.let { durationMs = (it * 1000).toLong() }
        activeTrack = runCatching { (s["activeTrackIds"] as? JsonArray)?.firstOrNull()?.jsonPrimitive?.intOrNull }.getOrNull() ?: activeTrack.takeIf { s["activeTrackIds"] == null }
        if (now == "IDLE") when (s["idleReason"].str()) {
            "FINISHED" -> ended = true
            "ERROR" -> failure = Failure.Other
        }
        if (now != "IDLE") { loading = false; showing = true }
        state = now
    }

    override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {
        failure = null; ended = false; showing = false; loading = true; mediaSession = null; atMs = startMs; atTime = System.currentTimeMillis(); state = "IDLE"
        work.execute {
            try {
                val t = ready() ?: run { lost = true; return@execute }
                if (stream.drm) { failure = Failure.Other; loading = false; return@execute }
                val address = relay.video(stream.url, stream.headers) ?: run { lost = true; return@execute }
                val subs = subtitles.mapNotNull { s -> relay.subtitle(s.url, s.headers)?.let { s to it } }
                subtitleIds = subs.map { it.second to it.first }
                val pick = subs.indexOfFirst { it.first.lang.equals(about?.language, true) }.takeIf { it >= 0 }?.plus(1)
                activeTrack = pick
                send(t, CastV2.media, CastV2.load(next++, address, CastV2.contentType(stream, address), about, startMs, subs, pick))
            } catch (_: Throwable) { lost = true }
        }
    }

    override fun selectSubtitle(id: String?) {
        val n = id?.toIntOrNull(); activeTrack = n
        work.execute { runCatching { ask("EDIT_TRACKS_INFO") { putJsonArray("activeTrackIds") { if (n != null) add(kotlinx.serialization.json.JsonPrimitive(n)) } } } }
    }
    override fun selectAudio(id: String) {}
    override fun selectHeight(height: Int) {}
    override fun changeSpeed(to: Float) { rate = to; work.execute { runCatching { ask("SET_PLAYBACK_RATE") { put("playbackRate", to.toDouble()) } } } }
    override fun delaySubtitles(ms: Long) {}
    override fun look(prefs: Prefs) {}
    override fun toggle() { if (playing || state == "BUFFERING") pause() else play() }
    private fun play() { atTime = System.currentTimeMillis(); state = "PLAYING"; work.execute { runCatching { ask("PLAY") } } }
    override fun pause() { atMs = positionMs; atTime = System.currentTimeMillis(); state = "PAUSED"; work.execute { runCatching { ask("PAUSE") } } }
    override fun seekTo(ms: Long) { atMs = ms; atTime = System.currentTimeMillis(); ended = false; work.execute { runCatching { ask("SEEK") { put("currentTime", ms / 1000.0); put("resumeState", if (state == "PAUSED") "PLAYBACK_PAUSE" else "PLAYBACK_START") } } } }
    override fun mute(on: Boolean) { work.execute { runCatching { send(CastV2.receiver, CastV2.receiverNs, buildJsonObject { put("type", "SET_VOLUME"); put("requestId", next++); putJsonObject("volume") { put("muted", on) } }) } } }
    /** The TV's own loudness, 0 to 1. */
    fun volume(level: Float) { work.execute { runCatching { send(CastV2.receiver, CastV2.receiverNs, buildJsonObject { put("type", "SET_VOLUME"); put("requestId", next++); putJsonObject("volume") { put("level", level.coerceIn(0f, 1f).toDouble()) } }) } } }
    override fun release() {
        if (closed) return
        closed = true
        work.execute {
            runCatching { session?.let { send(CastV2.receiver, CastV2.receiverNs, buildJsonObject { put("type", "STOP"); put("requestId", next++); put("sessionId", it) }) } }
            runCatching { send(CastV2.receiver, CastV2.connection, buildJsonObject { put("type", "CLOSE") }) }
            runCatching { socket?.close() }
            work.shutdown()
        }
    }
}
