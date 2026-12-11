package com.cinexdr

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** How a video is sent to a TV. */
enum class CastKind { Chromecast, AirPlay }

/** A TV on this Wi-Fi a video can be sent to. */
@Immutable data class CastTarget(val id: String, val name: String, val kind: CastKind)

/** Finds the TVs on this Wi-Fi and plays on them. */
interface Caster {
    /** Those found so far, while [look] is on. */
    val targets: List<CastTarget>
    /** Looks for TVs while on: only while a video's page is open. */
    fun look(on: Boolean)
    /** The system's own list of TVs is shown, not ours (AirPlay): [player] gets [anywhere]. */
    val picksItself: Boolean get() = false
    /** A player on [target]: it connects as it opens. */
    fun player(target: CastTarget): CastPlayer
    companion object { val anywhere = CastTarget("", "", CastKind.AirPlay) }
}

/** What is cast, as the TV shows it while it loads and when paused; [language]: the subtitles to show there. */
@Immutable data class CastAbout(val title: String, val subtitle: String?, val image: String?, val language: String?)

/** A video on a TV, played from here. */
interface CastPlayer : Player {
    val target: CastTarget
    /** Told before [open]. */
    var about: CastAbout?
    /** The TV's own name, once it is known (AirPlay's, after the person chose it). */
    val name: String get() = target.name
    /** The TV is gone: playing comes back here. */
    val lost: Boolean
    /** The system's list of TVs was closed without one (AirPlay): nothing was cast, and what played here plays on. */
    val dismissed: Boolean get() = false
}

/**
 * This device's player, or a TV's while it is cast: the page asks it as it asks any, and what it asks goes to the one that plays.
 * The last stream opened is kept, so the TV takes it up where it is, and this device again where the TV left it.
 */
class CastAware(val local: Player) : Player {
    var remote by mutableStateOf<CastPlayer?>(null); private set
    private val on: Player get() = remote ?: local
    private class Opened(val stream: Stream, val subtitles: List<Subtitle>, val software: Boolean, val maxHeight: Int, val others: List<Stream>)
    private var last: Opened? = null
    /** What this device has open isn't what plays: another was opened while the TV played. */
    private var stale = false
    /** This device was playing when the TV was chosen. */
    private var wasGoing = false
    /** The subtitle chosen, for the TV to show it too. */
    private var subtitle: String? = null
    val casting get() = remote != null
    /** What a stream opened while it is cast is, for the TV to say (the next episode's name). */
    var about: (() -> CastAbout)? = null
    /** What it plays has been opened (the TV can be offered). */
    val ready get() = last != null

    fun cast(caster: Caster, target: CastTarget, about: CastAbout) {
        val l = last ?: return
        val at = on.positionMs
        remote?.release()
        wasGoing = local.going
        local.pause()
        val r = caster.player(target)
        r.about = about
        remote = r
        r.open(l.stream, l.subtitles, at, false, 0, l.others)
    }

    /** Back to this device, where the TV was; [goOn]: playing again if it played before (no TV was chosen after all). */
    fun stopCasting(goOn: Boolean = false) {
        val r = remote ?: return
        val at = r.positionMs.takeIf { it > 0 } ?: local.positionMs
        remote = null
        r.release()
        val l = last ?: return
        if (stale) { stale = false; local.open(l.stream, l.subtitles, at, l.software, l.maxHeight, l.others); local.pause() } else local.seekTo(at)
        if (goOn && wasGoing && !local.going) local.toggle()
    }

    override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {
        last = Opened(stream, subtitles, software, maxHeight, others)
        val r = remote
        if (r != null) { stale = true; r.about = about?.invoke() ?: r.about; r.open(stream, subtitles, startMs, false, 0, others) } else local.open(stream, subtitles, startMs, software, maxHeight, others)
    }
    override val positionMs get() = on.positionMs
    override val durationMs get() = on.durationMs
    override val bufferedMs get() = on.bufferedMs
    override val playing get() = on.playing
    override val going get() = on.going
    override val liveMs get() = on.liveMs
    override val buffering get() = on.buffering
    override val ended get() = on.ended
    override val failure get() = on.failure
    override val height get() = on.height
    override val shape get() = local.shape
    override val ratio get() = local.ratio
    override val showing get() = on.showing
    override val subtitleTracks get() = on.subtitleTracks
    override val deadSubtitles get() = on.deadSubtitles
    override val audioTracks get() = on.audioTracks
    override val heights get() = on.heights
    override val chosenHeight get() = on.chosenHeight
    override val speed get() = on.speed
    override fun selectSubtitle(id: String?) { subtitle = id; on.selectSubtitle(id) }
    override fun selectAudio(id: String) = on.selectAudio(id)
    override fun selectHeight(height: Int) = on.selectHeight(height)
    override fun changeSpeed(to: Float) = on.changeSpeed(to)
    override fun delaySubtitles(ms: Long) = on.delaySubtitles(ms)
    override fun look(prefs: Prefs) = local.look(prefs)
    override fun toggle() = on.toggle()
    override fun pause() = on.pause()
    override fun seekTo(ms: Long) = on.seekTo(ms)
    override fun seekExactly(ms: Long) = on.seekExactly(ms)
    override fun mute(on: Boolean) = this.on.mute(on)
    override fun release() { remote?.release(); remote = null; local.release() }
}

/** The pictures of moments along the line of time: this device's, while it plays here. */
val Player.previews: Previews? get() = if (this is CastAware) (if (casting) null else local as? Previews) else this as? Previews

/** A subtitle file as WebVTT, which a TV's player reads: SubRip's commas become dots; WebVTT stays; others can't be shown there. */
fun asVtt(text: String): String? = when (subtitleKind(text)) {
    "vtt" -> text
    "srt" -> "WEBVTT\n\n" + text.replace("\r\n", "\n").replace(Regex("(\\d\\d:\\d\\d:\\d\\d),(\\d{1,3})"), "$1.$2")
        .lines().filterNot { it.trim().matches(Regex("\\d+")) }.joinToString("\n")
    null -> if (Regex("\\d\\d:\\d\\d\\.\\d{3}\\s*-->").containsMatchIn(text)) "WEBVTT\n\n$text" else null
    else -> null
}
