package com.cinexdr

import kotlin.concurrent.Volatile

/** The system's own controls for what plays (a Mac's or an iPhone's Now Playing, media keys): told what plays, and heard. */
interface SystemControls {
    fun show(n: NowPlaying?)
    var onRemote: ((Remote) -> Unit)?
}

/**
 * Music through an mpv of its own, sound alone. The next song waits in mpv's playlist, fetched ahead, so one runs into
 * the next without a gap (gapless-audio). What happens is heard in a thread of its own from mpv's events; where it is
 * and how long, read a few times a second.
 */
class MpvAudio(private val make: () -> MpvCore?, private val agent: String, private val controls: SystemControls?) : AudioOut {
    override var events: AudioEvents? = null
    private var core: MpvCore? = null
    private var tried = false
    @Volatile private var alive = true
    /** Loads of our own, whose start isn't a song following another. */
    @Volatile private var opening = 0
    @Volatile private var seekTo = -1L
    @Volatile private var endedAt = 0L
    @Volatile private var hasNext = false
    @Volatile private var started = false
    @Volatile private var live = false
    @Volatile private var paused = false
    @Volatile private var pos = 0L; @Volatile private var dur = 0L; @Volatile private var waiting = false

    init { controls?.onRemote = { r -> events?.remote(r) } }

    private fun core(): MpvCore? {
        if (tried) return core
        tried = true
        core = make()?.also { m ->
            listOf("vid" to "no", "video" to "no", "vo" to "null", "audio-display" to "no", "terminal" to "no", "idle" to "yes", "keep-open" to "no", "ytdl" to "no",
                "gapless-audio" to "weak", "prefetch-playlist" to "yes", "user-agent" to agent, "cache" to "yes", "demuxer-max-bytes" to "48MiB", "network-timeout" to "25",
                "input-media-keys" to "no", "audio-client-name" to "CineXDR+").forEach { (k, v) -> m.option(k, v) }
            m.startSound()
            inThread("music events") { listen(m) }
            inThread("music clock") { while (alive) { read(m); sleepMs(200) } }
        }
        return core
    }

    private fun listen(m: MpvCore) {
        while (alive) {
            val e = m.wait(1.0)
            when (e.id) {
                // A file began: ours, or the next one following on.
                6 -> { if (opening > 0) opening-- else if (hasNext) { hasNext = false; runCatching { m.command("playlist-remove", "0") }; started = false; events?.followed() } ; endedAt = 0 }
                8 -> { started = true; if (seekTo > 0) { m.command("seek", (seekTo / 1000.0).toString(), "absolute"); seekTo = -1 } }
                7 -> when (e.reason) {
                    0 -> endedAt = nowMs()
                    4 -> if (opening == 0) events?.failed(null)
                }
            }
        }
    }

    private fun read(m: MpvCore) {
        pos = ((m.get("time-pos")?.toDoubleOrNull() ?: 0.0) * 1000).toLong()
        dur = ((m.get("duration")?.toDoubleOrNull() ?: 0.0) * 1000).toLong()
        waiting = m.get("paused-for-cache") == "yes" || m.get("seeking") == "yes" || (!started && !paused)
        // Over, and nothing came after: the end.
        if (endedAt > 0 && nowMs() - endedAt > 400 && m.get("idle-active") == "yes") { endedAt = 0; started = false; events?.ended() }
    }

    override fun open(s: MusicStream, startMs: Long, live: Boolean, about: NowPlaying) {
        val m = core() ?: return events?.failed(null) ?: Unit
        this.live = live; hasNext = false; started = false; endedAt = 0; paused = false
        seekTo = if (live) -1 else startMs
        m.set("http-header-fields", s.headers.filterKeys { !it.equals("User-Agent", true) }.entries.joinToString(",") { "${it.key}: ${it.value.replace(",", "\\,")}" })
        s.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.let { m.set("user-agent", it.value) } ?: m.set("user-agent", agent)
        opening++
        m.set("pause", "no")
        m.command("loadfile", s.url, "replace")
        controls?.show(about)
    }

    override fun follow(s: MusicStream?, about: NowPlaying?) {
        val m = core ?: return
        m.command("playlist-clear")
        hasNext = s != null && !live
        if (s != null && !live) m.command("loadfile", s.url, "append")
    }

    override fun play() { paused = false; core?.set("pause", "no") }
    override fun pause() { paused = true; core?.set("pause", "yes") }
    override fun seek(ms: Long) { if (!live) core?.command("seek", (ms / 1000.0).toString(), "absolute") }
    override fun stop() { hasNext = false; endedAt = 0; started = false; core?.command("stop"); controls?.show(null) }
    override val positionMs get() = pos
    override val durationMs get() = dur
    override val playing get() = started && !paused
    override val buffering get() = waiting
    override fun show(n: NowPlaying?) { controls?.show(n) }
    override fun volume(v: Float) { core?.set("volume", (v * 100).toInt().toString()) }
}

expect fun sleepMs(ms: Long)
expect fun nowMs(): Long
