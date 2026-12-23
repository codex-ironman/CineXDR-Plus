package com.cinexdr

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable

/** What the system shows of what plays (lock screen, notification, a computer's now playing), and is told to do from there. */
@Immutable data class NowPlaying(val title: String, val artist: String?, val album: String?, val art: String?, val durationMs: Long, val positionMs: Long, val playing: Boolean, val live: Boolean, val hasNext: Boolean, val hasPrevious: Boolean)

/** Pressed elsewhere: on headphones, a lock screen, a notification, a keyboard's media keys. */
sealed interface Remote {
    data object Play : Remote; data object Pause : Remote; data object Toggle : Remote
    data object Next : Remote; data object Previous : Remote; data object Stop : Remote
    data class SeekTo(val ms: Long) : Remote
}

/** What an [AudioOut] tells, from any thread. */
interface AudioEvents {
    /** The song played to its end, with nothing to follow it. */
    fun ended()
    /** The one readied by [AudioOut.follow] began, without a gap. */
    fun followed()
    fun failed(why: String?)
    fun remote(r: Remote)
}

/**
 * Sound alone, played on: mpv on computers and iPhones, Android's own player in a media session of its own; and the
 * system's controls for it (lock screen, notification, headphones, media keys) where it has them.
 */
interface AudioOut {
    var events: AudioEvents?
    /** Plays [s] from [startMs]. A [live] one has no end and can't be sought in. */
    fun open(s: MusicStream, startMs: Long, live: Boolean, about: NowPlaying)
    /** Readies [s] to follow what plays without a gap, where it can; null for nothing. */
    fun follow(s: MusicStream?, about: NowPlaying?)
    fun play()
    fun pause()
    fun seek(ms: Long)
    fun stop()
    val positionMs: Long
    val durationMs: Long
    val playing: Boolean
    val buffering: Boolean
    /** Tells the system what plays; null takes it away. */
    fun show(n: NowPlaying?)
    /** 0 to 1. */
    fun volume(v: Float) {}
}

@Serializable enum class Repeat(val word: String) { Off("Repeat off"), All("Repeat all"), One("Repeat one"); val label get() = tr(word) }

/**
 * What is to be played, in order: [at] is the song playing. Shuffled, the songs after it are put in a new order, and the
 * old one is kept to go back to. A song may be in it more than once.
 */
class MusicQueue(private val random: kotlin.random.Random = kotlin.random.Random) {
    val songs = mutableStateListOf<Song>()
    var at by mutableIntStateOf(-1); private set
    var shuffled by mutableStateOf(false); private set
    var repeat by mutableStateOf(Repeat.Off)
    /** The order before shuffling. */
    private var before: List<Song>? = null
    /** Where it came from: the album, playlist or list it was started from. */
    var from by mutableStateOf<MusicItem?>(null)

    val now: Song? get() = songs.getOrNull(at)

    fun set(list: List<Song>, start: Int, shuffle: Boolean, from: MusicItem? = null) {
        songs.clear(); songs.addAll(list); at = start.coerceIn(0, (list.size - 1).coerceAtLeast(0)).takeIf { list.isNotEmpty() } ?: -1
        this.from = from; before = null; shuffled = false
        if (shuffle) { if (list.size > 1) at = random.nextInt(list.size); shuffle(true) }
    }
    fun go(i: Int) { if (i in songs.indices) at = i }
    /** After the one playing; the first where nothing plays. */
    fun playNext(list: List<Song>) {
        if (list.isEmpty()) return
        if (at < 0) { set(list, 0, false); return }
        songs.addAll(at + 1, list); before = before?.let { b -> b + list }
    }
    fun add(list: List<Song>) { if (at < 0) set(list, 0, false) else { songs.addAll(list); before = before?.let { it + list } } }
    fun move(from: Int, to: Int) {
        if (from !in songs.indices || to !in songs.indices || from == to) return
        val s = songs.removeAt(from); songs.add(to, s)
        at = when { at == from -> to; from < at && to >= at -> at - 1; from > at && to <= at -> at + 1; else -> at }
    }
    /** Takes away the song at [i]; true where that was the one playing. */
    fun remove(i: Int): Boolean {
        if (i !in songs.indices) return false
        val s = songs.removeAt(i); before = before?.let { b -> b.toMutableList().also { it.remove(s) } }
        return when { i < at -> { at--; false }; i == at -> { if (at >= songs.size) at = songs.size - 1; true }; else -> false }
    }
    fun clearAfter() { while (songs.size > at + 1) songs.removeAt(songs.size - 1) }
    fun shuffle(on: Boolean) {
        if (on == shuffled) return
        val now = now
        if (on) {
            before = songs.toList()
            val rest = songs.filterIndexed { i, _ -> i != at }.shuffled(random)
            songs.clear(); if (now != null) songs.add(now); songs.addAll(rest); at = if (now != null) 0 else -1
        } else {
            val b = before ?: songs.toList()
            // Where the one playing was, counting the same song twice as the first of them.
            val i = if (now == null) -1 else b.indexOf(now)
            songs.clear(); songs.addAll(b); at = i
        }
        shuffled = on
    }
    /** What follows by itself (or by [asked], the next button, which passes over repeating one song). */
    fun nextIndex(asked: Boolean): Int? = when {
        at < 0 -> null
        repeat == Repeat.One && !asked -> at
        at + 1 < songs.size -> at + 1
        repeat != Repeat.Off -> 0
        else -> null
    }
    fun previousIndex(): Int = when { at > 0 -> at - 1; repeat != Repeat.Off -> songs.size - 1; else -> 0 }
}

/**
 * Plays the queue: each song's stream asked of its source as it comes, the next readied to follow it without a gap,
 * what plays told to the system, and its buttons heard. Songs kept for offline play from their files.
 */
class MusicPlayer(
    private val scope: CoroutineScope,
    private val out: () -> AudioOut?,
    private val source: suspend (String) -> MusicSource?,
    /** A song's file, where it is kept on this device. */
    private val kept: (Song) -> String?,
    private val onStarted: (Song) -> Unit,
    private val notice: (String) -> Unit,
    /** What plays, each time it is told to the system; null once it stops. */
    private val told: (NowPlaying?) -> Unit = {},
) {
    val queue = MusicQueue()
    var playing by mutableStateOf(false); private set
    var buffering by mutableStateOf(false); private set
    var positionMs by mutableLongStateOf(0L); private set
    var durationMs by mutableLongStateOf(0L); private set
    var failed by mutableStateOf<String?>(null); private set
    /** The full player is open. */
    var open by mutableStateOf(false)
    val now get() = queue.now

    private var job: Job? = null
    private var ticker: Job? = null
    private var following: Int? = null
    private var fails = 0
    /** The song (and its place) being asked again after the player couldn't play it. */
    private var retrying: String? = null
    private val audio: AudioOut? by lazy { out()?.also { it.events = events } }

    private val events = object : AudioEvents {
        override fun ended() { scope.launch { onEnd() } }
        override fun followed() { scope.launch { onFollowed() } }
        override fun failed(why: String?) { scope.launch { onFailed(why) } }
        override fun remote(r: Remote) { scope.launch { when (r) {
            Remote.Play -> resume(); Remote.Pause -> pause(); Remote.Toggle -> toggle(); Remote.Stop -> stop()
            Remote.Next -> next(); Remote.Previous -> previous(); is Remote.SeekTo -> seek(r.ms)
        } } }
    }

    fun about(s: Song, at: Long = positionMs, going: Boolean = playing) = NowPlaying(s.title, s.artist, s.album, s.art, s.ms.takeIf { it > 0 } ?: durationMs, at, going, s.live,
        queue.nextIndex(true) != null, queue.at > 0 || queue.repeat != Repeat.Off)

    /** Plays [list] from [start]. */
    fun play(list: List<Song>, start: Int = 0, shuffle: Boolean = false, from: MusicItem? = null) {
        if (list.isEmpty()) return
        queue.set(list, start, shuffle, from)
        start(queue.at, 0)
    }
    fun playAt(i: Int) { queue.go(i); start(queue.at, 0) }
    fun playNext(list: List<Song>) { val was = queue.at; queue.playNext(list); if (was < 0) start(queue.at, 0) else ready() }
    fun add(list: List<Song>) { val was = queue.at; queue.add(list); if (was < 0) start(queue.at, 0) else ready() }
    fun move(from: Int, to: Int) { queue.move(from, to); ready() }
    fun remove(i: Int) { if (queue.remove(i)) { if (queue.now != null) start(queue.at, 0) else stop() } else ready() }
    fun shuffle(on: Boolean = !queue.shuffled) { queue.shuffle(on); ready() }
    fun repeat(r: Repeat = Repeat.entries[(queue.repeat.ordinal + 1) % Repeat.entries.size]) { queue.repeat = r; ready() }

    /** [old] as it is better known now (its album, its picture), wherever it is in the queue. */
    fun replace(old: Song, new: Song) { queue.songs.indices.filter { queue.songs[it].key == old.key }.forEach { queue.songs[it] = new }; tell() }

    fun toggle() { if (playing) pause() else resume() }
    fun pause() { audio?.pause(); playing = false; tell() }
    fun resume() { if (queue.now == null) return; if (audio == null || failed != null && job?.isActive != true) { start(queue.at, positionMs); return }; audio?.play(); playing = true; tell() }
    fun seek(ms: Long) { if (now?.live == true) return; audio?.seek(ms.coerceAtLeast(0)); positionMs = ms.coerceAtLeast(0); tell() }
    fun next() { queue.nextIndex(true)?.let { start(it, 0) } ?: stop() }
    /** Back to its start where it has played a while, else the one before. */
    fun previous() { if (positionMs > 3_000 && now?.live != true) seek(0) else start(queue.previousIndex(), 0) }
    fun stop() {
        job?.cancel(); ticker?.cancel(); audio?.stop(); audio?.show(null); told(null)
        playing = false; buffering = false; positionMs = 0; queue.set(emptyList(), 0, false); open = false
    }

    private suspend fun streamOf(s: Song): MusicStream? {
        kept(s)?.let { return MusicStream(it) }
        return (source(s.source) ?: throw MusicError(tr("Its source is not here"))).stream(s)
    }

    /** YouTube Music's radio: as the last song of the queue starts, what YouTube Music plays after it is added. */
    private var extending: Job? = null
    private fun extend(s: Song) {
        // The song after this one, asked for now, so it starts at once.
        queue.songs.getOrNull(queue.at + 1)?.let { n -> scope.launch { source(n.source)?.onYouTube(n)?.let { (yt, song) -> yt.warm(song) } } }
        if (queue.at < queue.songs.size - 1 || queue.repeat != Repeat.Off || extending?.isActive == true) return
        extending = scope.launch {
            val from = source(s.source) ?: return@launch
            val (yt, song) = from.onYouTube(s) ?: return@launch
            val have = queue.songs.map { it.id }.toSet()
            val more = yt.upNext(song).map(from::ofYouTube).filter { it.id !in have }.take(25)
            if (queue.now == s && more.isNotEmpty()) queue.songs.addAll(more)
        }
    }

    private fun start(i: Int, startMs: Long) {
        queue.go(i)
        val s = queue.now ?: return
        extend(s)
        job?.cancel(); following = null
        failed = null; positionMs = startMs; durationMs = s.ms; buffering = true; playing = true
        val a = audio ?: run { failed = tr("Music can't be played on this device yet"); playing = false; buffering = false; return }
        job = scope.launch {
            val st = try { streamOf(s) } catch (e: CancellationException) { throw e } catch (e: Throwable) { onFailed(e.message); return@launch } ?: return@launch
            a.open(st, startMs, s.live, about(s, startMs, true))
            onStarted(s)
            if (s.live) runCatching { source(s.source)?.played(s) }
            ready()
            if (!s.live) counted(s)
        }
        tick()
    }

    /** The next one readied to follow. */
    private fun ready() {
        val a = audio ?: return
        if (queue.now?.live == true) { following = null; a.follow(null, null); tell(); return }
        val n = queue.nextIndex(false)
        val s = n?.let { queue.songs.getOrNull(it) }
        following = n
        scope.launch {
            val st = s?.takeIf { !it.live }?.let { runCatching { streamOf(it) }.getOrNull() }
            if (following == n) a.follow(st, s?.let { about(it, 0, true) })
        }
        tell()
    }

    private fun onFollowed() {
        val n = following ?: queue.nextIndex(false) ?: return
        queue.go(n); fails = 0
        positionMs = 0; durationMs = queue.now?.ms ?: 0
        queue.now?.let { s -> onStarted(s); counted(s) }
        ready()
    }

    private var counting: Job? = null
    /** Heard for half a minute: told to its source (a server's play count). */
    private fun counted(s: Song) { counting?.cancel(); counting = scope.launch { delay(30_000); if (queue.now == s) runCatching { source(s.source)?.played(s) } } }

    private fun onEnd() {
        val n = queue.nextIndex(false)
        if (n != null) start(n, 0) else { playing = false; positionMs = 0; audio?.pause(); tell() }
    }

    private suspend fun onFailed(why: String?) {
        val s = queue.now
        // The player couldn't play what YouTube gave: asked again another way, from where it stopped, before giving up on it.
        val yt = if (why == null && s != null) source(s.source)?.onYouTube(s) else null
        if (s != null && yt != null && retrying != s.id + ":" + queue.at) {
            retrying = s.id + ":" + queue.at
            val at = positionMs; val a = audio ?: return
            buffering = true
            job?.cancel()
            job = scope.launch {
                val st = yt.first.fallback(yt.second)
                if (st == null || queue.now != s) { if (queue.now == s) { retrying = null; onFailed(tr("This song can't be played now")) }; return@launch }
                a.open(st, at, s.live, about(s, at, true)); retrying = null; ready()
            }
            return
        }
        retrying = null
        failed = why ?: tr("This song can't be played")
        buffering = false
        notice(tr("{1} can't be played: {2}", s?.title.orEmpty(), failed!!))
        // On to the next, a few times; not round and round a queue that fails.
        if (++fails < 4 && queue.nextIndex(true) != null && queue.nextIndex(true) != queue.at) next() else { playing = false; fails = 0 }
    }

    private fun tick() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            var told = 0L
            while (isActive && queue.now != null) {
                audio?.let { a ->
                    positionMs = a.positionMs; a.durationMs.takeIf { it > 0 }?.let { durationMs = it }
                    buffering = a.buffering
                    // Paused or played elsewhere (a notification, headphones) shows here; not while it loads.
                    if (!a.buffering && job?.isActive != true || a.playing) playing = a.playing
                    if (a.playing) fails = 0
                }
                // Now and then, so the lock screen's line stays where it is.
                if (playing && ++told % 20 == 0L) tell()
                delay(250)
            }
        }
    }

    private fun tell() { queue.now?.let { val n = about(it); audio?.show(n); told(n) } }
}
