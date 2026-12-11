package com.cinexdr

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import kotlin.concurrent.Volatile

/** mpv itself. Its calls may come from any thread. */
interface MpvCore {
    fun option(name: String, value: String)
    fun get(name: String): String?
    fun set(name: String, value: String)
    fun command(vararg a: String): Int
    /** Once its options are set; [onPicture] is told that there may be one. False where no pictures can be had. */
    fun start(onPicture: () -> Unit): Boolean
    /** Started for sound alone (music, a voice reading aloud): no pictures to draw. */
    fun startSound()
    class Heard(val id: Int, val reason: Int = 0, val error: Int = 0, val hook: Long = 0)
    fun wait(seconds: Double): Heard
    fun wakeup()
    fun goOn(hook: Long)
    fun fresh(): Boolean
    /** Null where it shows them itself. */
    fun picture(w: Int, h: Int): org.jetbrains.skia.Image?
    fun stopPictures()
    fun end()
    /** The hardware decoding whose pictures it takes as they are. */
    val hwdec: String get() = "auto-copy"
}
/** What the player asks of where it runs. */
interface MpvHost {
    val agent: String
    val log: String? get() = null
    /** In MB, where the person set none. */
    val buffer: Int get() = 160
    val plain: String get() = "sans-serif"
    val options: Map<String, String> get() = emptyMap()
    fun now(): Long
    /** Where it led and what was there; null where it couldn't be had. */
    suspend fun load(url: String, headers: Map<String, String>, most: Int): Pair<String, ByteArray>?
    /** What the server answers to the first byte: its HTTP code, 0 where nothing came. */
    suspend fun status(url: String, headers: Map<String, String>): Int = 0
    fun resolve(base: String, url: String): String?
    /** A file beside the others of the player's; its path. */
    fun keep(name: String, text: String): String
    /** A file:// address as a path, and what is there. */
    fun path(url: String): String
    fun local(url: String): ByteArray
    fun text(bytes: ByteArray, encoding: String?): String
    fun language(code: String): String
}
/** Wakes whoever waits, once for any number of times. */
expect class Signal() { fun wake(); fun await() }
interface Running { fun join(ms: Long) }
expect fun inThread(name: String, f: () -> Unit): Running

/** A video in this app's own window: mpv decodes and lays subtitles in, the picture is handed over as it comes. */
class MpvVideo(private val host: MpvHost, private val mpv: MpvCore?, private val bufferMb: Int, private var software: Boolean, private val sound: () -> Float = { 1f }, /** Where a source changes its requests: the address, its headers and whose link it belongs to; the address to ask instead, or null; always, if it is to come that way regardless. */ private val relay: suspend (String, Map<String, String>, String, Boolean) -> String? = { _, _, _, _ -> null }) : Player, Previews {
    override var positionMs by mutableLongStateOf(0L); private set
    override var durationMs by mutableLongStateOf(0L); private set
    override var bufferedMs by mutableLongStateOf(0L); private set
    override var playing by mutableStateOf(false); private set
    override var buffering by mutableStateOf(false); private set
    override var ended by mutableStateOf(false); private set
    override var failure by mutableStateOf<Failure?>(null); private set
    override var height by mutableIntStateOf(0); private set
    override var shape by mutableStateOf<Way?>(null); private set
    override var ratio by mutableFloatStateOf(16f / 9f); private set
    override var going by mutableStateOf(false); private set
    /** As it was last told, and when: it goes on between two times it is asked. */
    @Volatile private var toldAt = 0L
    override val liveMs get() = if (playing && toldAt > 0 && seekTo < 0) positionMs + ((host.now() - toldAt).coerceIn(0, 400) * speed).toLong() else positionMs
    override var showing by mutableStateOf(false); private set
    override var subtitleTracks by mutableStateOf<List<Track>>(emptyList()); private set
    override var deadSubtitles by mutableStateOf<Set<String>>(emptySet()); private set
    override var audioTracks by mutableStateOf<List<Track>>(emptyList()); private set
    override var heights by mutableStateOf<List<Int>>(emptyList()); private set
    override var chosenHeight by mutableIntStateOf(0); private set
    override var speed by mutableFloatStateOf(1f); private set
    var looks by mutableStateOf(Prefs()); private set
    /** The picture to draw now. */
    var frame by mutableStateOf<org.jetbrains.skia.Image?>(null); private set

    val core get() = mpv
    /** A second mpv for pictures of other moments; null where there are none. */
    var previewCore: (() -> MpvCore?)? = null
    /** A page's quiet one ([Platform.rememberPreview]): no picture in picture. */
    var quiet = false
    /** Its sound is off: no sound track is played at all. */
    @Volatile private var muted = false
    /** Told as its sound comes on (an iPhone readies its own). */
    var onSound: () -> Unit = {}
    override fun mute(on: Boolean) { muted = on; if (!on) onSound(); go { set("aid", if (on) "no" else "auto") } }
    private var thumbs: MpvThumbs? = null
    /** What the pictures of other moments are made from: the stream as it is played, its smallest size where it has several. */
    @Volatile private var aside: MpvThumbs.Source? = null
    override val previewPicture get() = thumbs?.picture
    override val previewMs get() = thumbs?.pictureMs ?: -1L
    override val previewExact get() = thumbs?.exact == true
    override fun preview(ms: Long) {
        if (over || !showing) return
        val s = aside ?: return
        val t = thumbs ?: previewCore?.invoke()?.let(::MpvThumbs)?.also { thumbs = it } ?: run { previewCore = null; return }
        t.shape(ratio)
        // Near enough: a pixel of the line of time on a long film, and the gap between whole pictures on most streams.
        t.near = maxOf(10_000L, durationMs / 200)
        if (t.source != s) t.open(s)
        t.want(ms)
    }
    private val scope = MainScope()
    @Volatile private var over = false
    private val wake = Signal()
    private var drawing: Running? = null
    private var listening: Running? = null
    @Volatile private var width = 1280
    @Volatile private var tall = 720
    @Volatile private var resized = false
    /** One command at a time, away from the window's own thread. */
    @OptIn(ExperimentalCoroutinesApi::class) private val work = Dispatchers.Default.limitedParallelism(1)

    init {
        if (mpv != null) {
            fun opt(k: String, v: String) { mpv.option(k, v) }
            opt("config", "no"); opt("terminal", "no"); host.log?.let { opt("log-file", it) }; opt("vo", "libmpv"); opt("osc", "no"); opt("input-default-bindings", "no"); opt("ytdl", "no"); opt("load-scripts", "no"); opt("osd-level", "0")
            opt("hwdec", if (software) "no" else mpv.hwdec)
            opt("keep-open", "no"); opt("idle", "yes"); opt("sub-auto", "no"); opt("audio-file-auto", "no"); opt("sid", "no"); opt("volume-max", "200")
            opt("cache", "yes"); opt("demuxer-max-bytes", "${if (bufferMb > 0) bufferMb else host.buffer}MiB"); opt("demuxer-max-back-bytes", "48MiB"); opt("demuxer-readahead-secs", if (bufferMb > 0) "600" else "60")
            opt("network-timeout", "20"); opt("user-agent", host.agent); opt("hls-bitrate", "max"); opt("force-seekable", "yes"); opt("hr-seek", "no")
            // Servers name the pieces of a video anything: newer FFmpeg (the iPhone's) also turns away a piece of HLS whose name isn't a video's
            // (extension_picky; a live channel's "/api/ch8/5977315"), even where the pieces are allowed any name; older ones lack it and pass it by.
            opt("demuxer-lavf-o", "allowed_extensions=ALL,extension_picky=0,http_persistent=0,protocol_whitelist=[file,http,https,tcp,tls,crypto,data]")
            opt("stream-lavf-o", "reconnect=1,reconnect_streamed=1,reconnect_delay_max=5")
            // An ASS file's lines take the person's style as any other's (force); libass leaves a sign it places itself (\pos, \move, \clip, a drawing) as the file drew it.
            opt("sub-ass-override", "force"); opt("sub-visibility", "yes"); opt("blend-subtitles", "no")
            host.options.forEach { (k, v) -> opt(k, v) }
            // Between a stream being read and its tracks being chosen, a hook: one chosen later begins with its next piece.
            if (mpv.start { wake.wake() }) drawing = inThread("video", ::draw)
            listening = inThread("mpv", ::listen)
        }
    }

    /** How large it is shown: pictures are made no larger than that, nor than the video needs. */
    fun size(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val most = if (height > 1200) 2560 else 1920
        val k = minOf(1f, most.toFloat() / w)
        val nw = (w * k).toInt() / 2 * 2; val nh = (h * k).toInt() / 2 * 2
        if (nw != width || nh != tall) { width = nw.coerceAtLeast(2); tall = nh.coerceAtLeast(2); resized = true; wake.wake() }
    }

    private fun draw() {
        val mpv = mpv!!
        while (!over) {
            wake.await()
            if (over) break
            val fresh = mpv.fresh()
            if (!fresh && !resized) continue
            resized = false
            val image = mpv.picture(width, tall) ?: continue
            scope.launch { val old = frame; frame = image; old?.close() }
        }
        mpv.stopPictures()
        listening?.join(3000)
        mpv.end()
    }

    private fun get(name: String): String? = mpv?.get(name)
    private fun set(name: String, value: String) { if (!over) mpv?.set(name, value) }
    private fun command(vararg a: String) = if (over || mpv == null) -1 else mpv.command(*a)
    private fun go(f: suspend () -> Unit) { scope.launch(work) { if (!over) runCatching { f() } } }

    // What was opened last: what mpv says of the one before is let go.
    @Volatile private var opened = 0
    @Volatile private var begun = -1
    private fun listen() {
        val mpv = mpv!!
        var told = 0L
        while (!over) {
            val e = mpv.wait(.2)
            val id = e.id
            if (over) break
            val mine = opened
            when (id) {
                1 -> break
                // Not while it waits for the relay: what mpv still tries meanwhile (the entries it made of a list it didn't read as HLS) is let go.
                6 -> if (!relaying) begun = mine
                25 -> { runCatching { pickSize() }; mpv.goOn(e.hook) }
                8 -> readTracks()
                7 -> {
                    val reason = e.reason; val error = e.error
                    val at = positionMs; val of = durationMs
                    scope.launch {
                        if (mine != opened || begun != mine) return@launch
                        when (reason) {
                            // A server that stops halfway also "ends" the video.
                            0 -> if (carryOn(mine, of)) Unit else if (showing && (of <= 0 || at > of - 60_000)) { playing = false; ended = true } else failed(mine)
                            4 -> { println("mpv: $error"); if (!carryOn(mine, of)) failed(mine) }
                        }
                    }
                }
                21 -> { readTracks(); scope.launch { if (mine == opened && failure == null) showing = true } }
                17, 9 -> readTracks()
            }
            val now = host.now()
            if (now - told > 200 || id == 21) {
                told = now
                fun ms(name: String) = ((get(name)?.toDoubleOrNull() ?: 0.0) * 1000).toLong()
                val pos = ms("time-pos"); val dur = ms("duration"); val ahead = ms("demuxer-cache-time")
                val paused = get("pause") == "yes"; val idle = get("core-idle") == "yes"; val waits = get("paused-for-cache") == "yes" || get("seeking") == "yes"
                val tall = get("video-params/h")?.toIntOrNull() ?: 0; val aspect = get("video-params/aspect")?.toDoubleOrNull()
                val asked = host.now()
                scope.launch {
                    if (mine != opened) return@launch
                    if (!ended) { if (seekTo < 0) { positionMs = pos; toldAt = asked }; if (dur > 0) durationMs = dur }
                    bufferedMs = maxOf(ahead, pos)
                    playing = !paused && !idle; going = !paused && !ended; if (aspect != null && aspect > 0) ratio = aspect.toFloat(); if (aspect != null && aspect > 0) shape = if (aspect >= 1) Way.Wide else Way.Tall; buffering = waits && !paused
                    if (tall > 0) height = tall
                    // Played on steadily for half a minute: a live channel's next hiccup is forgiven afresh.
                    if (!playing) steadySince = 0 else if (steadySince == 0L) steadySince = asked else if (asked - steadySince > 30_000) reopened = 0
                }
            }
        }
    }

    private class Own(val id: String, val subtitle: Subtitle, val asks: List<Map<String, String>>, var sid: String? = null)
    private var own = emptyList<Own>()
    @Volatile private var from = ""
    private var wanted = 0
    private fun tracks(): List<JsonObject> = runCatching { Json.parseToJsonElement(get("track-list") ?: "[]").jsonArray.map { it.jsonObject } }.getOrDefault(emptyList())
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    /** Where a stream holds several sizes, the one to begin with. */
    private fun pickSize() {
        val videos = tracks().filter { it.str("type") == "video" && it.str("albumart") != "true" }
        val tall = videos.mapNotNull { v -> v.str("demux-h")?.toIntOrNull()?.let { it to v } }
        if (tall.map { it.first }.distinct().size < 2) return
        val want = if (chosenHeight > 0) chosenHeight else wanted
        val pick = (if (want > 0) tall.filter { it.first <= want }.maxByOrNull { it.first } ?: tall.minByOrNull { it.first } else tall.maxByOrNull { it.first }) ?: return
        take(pick.second)
    }
    /** With the sound that belongs to it, or both sizes would be downloaded. */
    private fun take(video: JsonObject) {
        set("vid", video.str("id") ?: return)
        val program = video.str("program-id") ?: return
        val sounds = tracks().filter { it.str("type") == "audio" }
        if (sounds.firstOrNull { it.str("selected") == "true" }?.str("program-id") != program) sounds.firstOrNull { it.str("program-id") == program }?.str("id")?.let { set("aid", it) }
    }
    private fun language(code: String?) = code?.takeIf { it.isNotBlank() && it != "und" }?.let { host.language(it).ifBlank { it } }
    /** The stream's sound in files of its own, named by it: mpv would call each by its address. */
    @Volatile private var sides: List<AudioFile> = emptyList()
    private fun readTracks() {
        val all = tracks(); val mine = opened
        val videos = all.filter { it.str("type") == "video" }
        val program = videos.firstOrNull { it.str("selected") == "true" }?.str("program-id")
        val sounds = all.filter { it.str("type") == "audio" }.let { a -> a.filter { program == null || it.str("program-id") == null || it.str("program-id") == program }.ifEmpty { a } }
        val inside = all.filter { it.str("type") == "sub" && it.str("external") != "true" }
        val mineNow = own
        val on = all.firstOrNull { it.str("type") == "sub" && it.str("selected") == "true" }?.str("id")
        val soundNames = named(sounds.map { s -> (sides.firstOrNull { it.url == s.str("external-filename") }.let { side -> if (side != null) side.lang.ifBlank { null } ?: language(s.str("lang")) /* its file's name is no track's */ else s.str("title") ?: language(s.str("lang")) })?.let { it + when (s.str("demux-channel-count")) { "6" -> "  5.1"; "8" -> "  7.1"; else -> "" } } }, "Audio")
        // The files made for this stream, then the stream's own tracks (timed for it), then the source's others, timed for other copies.
        val (near, far) = mineNow.partition { it.subtitle.near }
        val given = near.map { it.subtitle.lang }
        val real = inside.filter { (it.str("title") ?: language(it.str("lang"))) !in given }
        val names = named(near.map { it.subtitle.lang } + real.map { it.str("title") ?: language(it.str("lang")) } + far.map { it.subtitle.lang }, "Other")
        fun file(o: Own, i: Int) = Track(o.id, names[i], o.subtitle.lang, o.sid != null && o.sid == on)
        val subs = near.mapIndexed { i, o -> file(o, i) } + real.mapIndexed { i, t -> Track("m" + t.str("id"), names[near.size + i], t.str("lang"), t.str("id") == on, t.str("codec") == "eia_608") } +
            far.mapIndexed { i, o -> file(o, near.size + real.size + i) }
        val audio = sounds.mapIndexed { i, t -> Track(t.str("id")!!, soundNames[i], t.str("lang"), t.str("selected") == "true") }
        val tall = videos.mapNotNull { it.str("demux-h")?.toIntOrNull() }.filter { it > 0 }.distinct().sortedDescending()
        scope.launch { if (mine == opened) { if (subtitleTracks != subs) subtitleTracks = subs; if (audioTracks != audio) audioTracks = audio; if (master == null) heights = if (tall.size > 1) tall else emptyList() } }
    }

    override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {
        failure = null; ended = false; showing = false; height = 0; buffering = false; positionMs = startMs; durationMs = 0; bufferedMs = 0; seekTo = -1
        chosenHeight = 0; deadSubtitles = emptySet(); subtitleTracks = emptyList(); audioTracks = emptyList(); heights = emptyList()
        own = subtitles.mapIndexed { i, s -> Own("s$i", s, subtitleHeaders(s.headers, stream.headers, others.map { it.headers })) }
        liveKind = stream.type == "M3U8"; relaying = false; reopened = 0; steadySince = 0; loadedUrl = null
        wanted = maxHeight; opened++; begun = -1; shape = null; going = true; master = null; veil = null; aside = null; thumbs?.forget()
        if (mpv == null || drawing == null) { failure = Failure.Other; return }
        this.software = software
        // Ours is a browser's name unless the stream gives one: a server that turned it away before is asked as a player.
        val browser = stream.headers.keys.none { it.equals("User-Agent", true) } && stream.url.startsWith("http")
        val site = hostOf(stream.url)
        val headers = requestHeaders(stream.headers, emptyMap(), if (browser && site in playerHosts) PLAYER_AGENT else host.agent); val mine = opened; from = stream.url
        asPlayer = if (!browser || headers.values.contains(PLAYER_AGENT)) null else suspend {
            val code = host.status(stream.url, headers)
            if (code == 403 || code == 428) { scope.launch { playerHosts += site; if (mine == opened) open(stream, subtitles, startMs, software, maxHeight, others) }; true } else false
        }
        go {
            set("pause", "no"); set("hwdec", if (software) "no" else mpv.hwdec); set("sid", "no"); set("vid", "auto"); set("aid", if (muted) "no" else "auto")
            set("user-agent", headers.entries.first { it.key.equals("User-Agent", true) }.value)
            set("referrer", headers.entries.firstOrNull { it.key.equals("Referer", true) }?.value ?: "")
            command("change-list", "http-header-fields", "clr", "")
            headers.forEach { (k, v) -> if (!k.equals("User-Agent", true) && !k.equals("Referer", true) && !k.equals("Range", true)) command("change-list", "http-header-fields", "append", "$k: $v") }
            set("start", if (startMs > 0) "${startMs / 1000.0}" else "none")
            // Its sound in files of their own (Aniyomi's audio tracks): one by one, as an address holds the list's separator.
            sides = stream.audio
            command("change-list", "audio-files", "clr", "")
            stream.audio.forEach { command("change-list", "audio-files", "append", it.url) }
            val by = relay(stream.url, headers, stream.url, false)
            if (by == null && stream.type == "M3U8" && stream.url.startsWith("http")) veil = { go { relay(stream.url, headers, stream.url, true)?.let { if (mine == opened) load(stream, it, it, headers, mine) else Unit } ?: scope.launch { relaying = false; if (mine == opened) failure = Failure.Other } } }
            load(stream, by, by ?: stream.url, headers, mine)
        }
    }
    /** Nothing was made of it: its pieces may be under a name that isn't theirs, which the relay sees through. Once. */
    @Volatile private var veil: (() -> Unit)? = null
    /** Waiting for the relay's address: mpv is stopped meanwhile, and what it says of what it was doing is let go. */
    @Volatile private var relaying = false
    private fun again(): Boolean {
        val v = veil ?: return false; veil = null; if (showing) return false
        // A list mpv didn't read as HLS it reads as a list of files, and goes on to each (failing each): stopped, or those failures
        // would use up the other ways before the relay's address has come.
        relaying = true; begun = -1; go { command("stop") }; v(); return true
    }
    /** Turned away as a browser: asked whether that was it, and then again as a player. Once, before anything showed. */
    @Volatile private var asPlayer: (suspend () -> Boolean)? = null
    /** The address last given to mpv, to open again. */
    @Volatile private var loadedUrl: String? = null
    /** HLS, as live channels are: it has no length, as a recording always has. */
    private var liveKind = false
    /** Times a live channel was opened again; since when it has played on. */
    private var reopened = 0
    private var steadySince = 0L
    /**
     * A live channel that was playing, ended or broken off (its server dropped the connection, a piece cut short): opened again at its
     * edge, a little later, as a TV channel carries on, rather than the next stream or an end (a channel has only the one). Five times,
     * counted afresh once it has played on for half a minute. True when it is being opened again.
     */
    private fun carryOn(mine: Int, length: Long): Boolean {
        if (!showing || !liveKind || length > 0 || reopened >= 5) return false
        val url = loadedUrl ?: return false
        reopened++; buffering = true; steadySince = 0
        val wait = longArrayOf(400, 1500, 3000, 5000, 8000)[reopened - 1]
        println("mpv: live, opened again ($reopened)")
        scope.launch { delay(wait); if (mine == opened) go { set("start", "none"); command("loadfile", url, "replace") } }
        return true
    }
    private fun failed(mine: Int) {
        if (again()) return
        val p = asPlayer; asPlayer = null
        if (p == null || showing) { failure = Failure.Other; return }
        begun = -1
        go { if (!runCatching { p() }.getOrDefault(false)) scope.launch { if (mine == opened) failure = Failure.Other } }
    }
    private suspend fun load(stream: Stream, by: String?, at: String, headers: Map<String, String>, mine: Int) {
            master = if (stream.type == "M3U8" && at.startsWith("http")) runCatching { master(at, if (by != null) emptyMap() else headers) }.getOrNull() else null
            master?.let { m -> scope.launch { if (mine == opened) heights = m.heights.takeIf { it.size > 1 }.orEmpty() } }
            if (mine != opened) return
            val small = master?.let { m -> m.all.filter { it.height > 0 }.minByOrNull { it.height }?.let { host.resolve(m.base, it.url) } }
            val plain = if (at.startsWith("file:")) host.path(at) else at
            // Asked for as the stream itself is.
            val asked = headers
            aside = MpvThumbs.Source(small ?: plain, asked.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: host.agent, asked.entries.firstOrNull { it.key.equals("Referer", true) }?.value ?: "",
                asked.filter { (k, _) -> !k.equals("User-Agent", true) && !k.equals("Referer", true) && !k.equals("Range", true) }.map { (k, v) -> "$k: $v" })
            // The proxy set, unless it is this device's or its network's (the relay, TorrServer, a server at home).
            set("http-proxy", Proxying.forUrl(plain)?.url ?: "")
            val url = master?.let { one(it) } ?: plain
            loadedUrl = url; relaying = false
            command("loadfile", url, "replace")
    }
    /** A list of sizes: mpv would read each of them before it plays one, so it is given the one. */
    private class Master(val base: String, val all: List<Variant>, val others: List<Rendition>) { val heights = all.map { it.height }.filter { it > 0 }.distinct().sortedDescending() }
    @Volatile private var master: Master? = null
    private suspend fun master(url: String, headers: Map<String, String>): Master? {
        val a = host.load(url, headers.filterKeys { !it.equals("Range", true) }, 600_000) ?: return null
        val text = a.second.decodeToString()
        return if (!text.startsWith("#EXTM3U") || "#EXT-X-STREAM-INF" !in text) null else Master(a.first, variants(text), renditions(text))
    }
    private fun one(m: Master): String? {
        val v = fit(m.all, if (chosenHeight > 0) chosenHeight else wanted) ?: return null
        val url = host.resolve(m.base, v.url) ?: return null
        val with = m.others.filter { it.type == "AUDIO" && it.group == v.audio || it.type == "SUBTITLES" && it.group == v.subs }
        if (with.isEmpty()) return url
        val lines = with.mapNotNull { x -> host.resolve(m.base, x.url)?.let { u -> x.line.replace(Regex("URI=\"[^\"]*\""), "URI=\"" + Regex.escapeReplacement(u) + "\"") } }
        return host.keep("$opened-$chosenHeight.m3u8", "#EXTM3U\n" + lines.joinToString("") { "$it\n" } + v.line + "\n" + url + "\n")
    }
    override fun selectSubtitle(id: String?) {
        val mine = opened
        val o = own.firstOrNull { it.id == id }
        if (o == null || o.sid != null) { go { set("sid", o?.sid ?: id?.removePrefix("m") ?: "no"); readTracks() }; return }
        // Fetched only now, with whichever headers its server takes.
        scope.launch {
            val by = relay(o.subtitle.url, requestHeaders(o.asks.firstOrNull().orEmpty(), emptyMap(), host.agent), from, false)
            val file = withContext(Dispatchers.Default) { runCatching { read(o, by) }.getOrNull() }
            if (mine != opened) return@launch
            if (file == null) { deadSubtitles = deadSubtitles + o.id; return@launch }
            go { if (mine == opened) { command("sub-add", file, "select", o.subtitle.lang); o.sid = get("sid"); readTracks() } }
        }
    }
    private suspend fun read(o: Own, by: String?): String? {
        val bytes = if (o.subtitle.url.startsWith("file:")) host.local(o.subtitle.url) else o.asks.firstNotNullOfOrNull { way -> host.load(by ?: o.subtitle.url, requestHeaders(way, emptyMap(), host.agent), Int.MAX_VALUE)?.second }
        val text = host.text(bytes ?: return null, looks.encoding)
        val kind = subtitleKind(text) ?: o.subtitle.kind ?: o.subtitle.url.substringBefore('?').substringAfterLast('.', "srt").takeIf { it.length in 2..4 } ?: "srt"
        return host.keep("$opened-${o.id}.${if (kind == "ssa") "ass" else kind}", text)
    }
    override fun selectAudio(id: String) = go { set("aid", id); readTracks() }
    override fun selectHeight(height: Int) {
        chosenHeight = height
        val m = master
        if (m != null) {
            val at = positionMs; val on = own.firstOrNull { it.sid != null && it.sid == get("sid") }; val paused = !going
            own.forEach { it.sid = null }; opened++; begun = -1; val mine = opened
            go { set("start", "${at / 1000.0}"); if (mine == opened) command("loadfile", one(m) ?: return@go, "replace"); if (paused) set("pause", "yes") }
            if (on != null) scope.launch { delay(1200); if (mine == opened) selectSubtitle(on.id) }
            return
        }
        go { if (height == 0 && wanted == 0) tracks().filter { it.str("type") == "video" }.maxByOrNull { it.str("demux-h")?.toIntOrNull() ?: 0 }?.let(::take) else pickSize(); readTracks() }
    }
    override fun changeSpeed(to: Float) { speed = to; go { set("speed", "$to") } }
    override fun delaySubtitles(ms: Long) = go { set("sub-delay", "${ms / 1000.0}") }
    override fun look(prefs: Prefs) {
        looks = prefs
        fun colour(t: Tint, solid: Int) = "#" + t.at(solid).toUInt().toString(16).padStart(8, '0')
        go {
            loud()
            set("sub-font", when (prefs.font) { Letters.Plain -> host.plain; Letters.Serif -> "Georgia"; Letters.Mono -> "Courier New" })
            set("sub-font-size", "${40 * prefs.size / 100}"); set("sub-bold", if (prefs.bold) "yes" else "no"); set("sub-color", colour(prefs.text, prefs.textSolid)); set("sub-pos", "${(103 - prefs.raise).coerceIn(0, 100)}"); set("sub-scale", "1")
            set("sub-border-size", if (prefs.edge == Edge.Outline) "${2.6f * prefs.outline / 100}" else "0"); set("sub-border-color", if (prefs.text == Tint.Black) "#FFFFFFFF" else "#FF000000")
            set("sub-shadow-offset", if (prefs.edge == Edge.Shadow) "2" else "0"); set("sub-shadow-color", "#E6000000"); set("sub-back-color", colour(prefs.boxTint, prefs.boxSolid))
            set("keepaspect", if (prefs.fit == Fit.Stretch) "no" else "yes"); set("panscan", if (prefs.fit == Fit.Zoom) "1" else "0")
        }
    }
    /** mpv's volume is by ear: its cube is the loudness asked for. */
    fun loud() = set("volume", "${100 * kotlin.math.cbrt(looks.volume / 100.0 * sound())}")
    @Volatile private var seekTo = -1L
    override fun seekExactly(ms: Long) { positionMs = ms; seekTo = ms; go { command("seek", "${ms / 1000.0}", "absolute+exact") }; scope.launch { delay(600); if (seekTo == ms) seekTo = -1 } }
    override fun toggle() { going = !going; go { command("cycle", "pause") } }
    override fun pause() { going = false; go { set("pause", "yes") } }
    override fun seekTo(ms: Long) {
        positionMs = ms; seekTo = ms
        go { command("seek", "${ms / 1000.0}", "absolute+keyframes") }
        scope.launch { delay(600); if (seekTo == ms) seekTo = -1 }
    }
    override fun release() {
        if (over) return
        over = true
        mpv?.wakeup()
        wake.wake()
        if (drawing == null) mpv?.let { m -> inThread("mpv") { listening?.join(3000); m.end() } }
        frame?.close(); frame = null
        thumbs?.end(); thumbs = null
        scope.cancel()
    }
}
