package com.cinexdr

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.serialization.json.Json
import kotlin.math.abs

/** The player, as a party needs it. */
interface PartyPlayer {
    /** Null when it can't be shared. */
    val media: PartyMedia?
    val local: PartyLocal
    /** The app shows: in the background nobody watches. */
    val foreground: Boolean
    /** The version playing, once its length is known. */
    val cut: PartyCut?
    /** Opens another link that may be [wanted]; false when none is left. */
    fun attempt(wanted: PartyCut): Boolean
    fun play(on: Boolean)
    fun seek(seconds: Double)
    fun speed(to: Float)
    /** Opens what the room plays; false when this player can't. */
    fun open(m: PartyMedia): Boolean
}

/** The watch party this device is in, if any. */
class Party(private val platform: Platform, private val scope: CoroutineScope, private val server: String = PARTY_SERVER) {
    private var client by mutableStateOf<PartyClient?>(null)
    private var player by mutableStateOf<PartyPlayer?>(null)
    var room by mutableStateOf<PartyRoom?>(null); private set
    var problem by mutableStateOf<PartyProblem?>(null); private set
    /** The room's title being looked for here, and one that no source here has. */
    var finding by mutableStateOf<String?>(null); private set
    var missing by mutableStateOf<String?>(null); private set
    var muted by mutableStateOf<Set<String>>(emptySet()); private set
    val chats = MutableSharedFlow<PartyChat>(extraBufferCapacity = 64)
    val reacted = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 64)
    /** Someone came into the room or left it, to be said for a moment. */
    val comings = MutableSharedFlow<PartyComing>(extraBufferCapacity = 16)
    /** Those who dropped out, not said yet: one back within [BACK_MS] (a connection that dropped) is said neither gone nor come. */
    private val going = HashMap<String, Job>()
    val active get() = client != null
    val code get() = client?.code
    val line get() = client?.line
    val hasPlayer get() = player != null
    val log get() = client?.log.orEmpty().filter { it.from !in muted }
    /** A guest who only follows: what plays isn't theirs to change. */
    val followsOnly get() = active && room?.mayControl == false
    /** Opens the room's title when no player is up, or the one up can't. */
    var opener: ((PartyMedia) -> Unit)? = null

    private var follow = PartyFollow()
    private var ticking: Job? = null; private var hearing: Job? = null
    private var openedM = -1; private var movedAt: Long? = null; private var fresh = false
    private var loadingSince: Long? = null; private var waitTold = false; private var awayTold = false; private var leftTold = false
    private var untouched = 0
    /** When the party pauses unless someone shows they are there. */
    var stillUntil by mutableStateOf<Long?>(null); private set
    var asleep by mutableStateOf(false); private set
    private var quietUntil = 0L
    private var cutFor: Pair<Int, PartyCut>? = null; private var cutDone = false; private var cutSince: Long? = null; private var cutSaid: PartyCut? = null
    /** Opening other links to find the host's version; this one's, when it isn't that and can't be; and seconds this plays ahead for it. */
    var matching by mutableStateOf(false); private set
    var otherCut by mutableStateOf<PartyCut?>(null); private set
    var shift by mutableDoubleStateOf(0.0); private set
    /** The name of the host's last link: its next episode is likely from there. */
    var lastStream: String? = null; private set
    private var toldPlaying: Boolean? = null; private var toldAt = 0L; private var toldSeek: Double? = null; private var wasPlaying: Boolean? = null
    private var clockAt = 0L
    /** Titles opened here for the room, by their own token: a source may name one otherwise. */
    private val openedFor = HashMap<String, String>()
    private fun now() = platform.now()

    // In and out

    fun enter(code: String, name: String, avatar: Int, hostKey: String? = null, secret: String? = null) {
        leave()
        problem = null; openedM = -1; openedFor.clear(); follow = PartyFollow(); forgetCut(); lastStream = null; finding = null; missing = null; awayTold = false; leftTold = false
        val c = PartyClient(platform, scope, code, name, avatar, hostKey, secret, server)
        client = c
        c.onRoom = { if (client === c) { val was = room; room = c.room; came(was, c.room); step() } }
        c.onLine = { if (client === c) lineChanged(c) }
        hearing = scope.launch { launch { c.reacted.collect { touched(); reacted.tryEmit(it) } }; launch { c.chats.collect { touched(); chats.tryEmit(it) } } }
        touched()
        remember(PartyMemory(c.code, c.secret, c.hostKey, now()))
        ticking = scope.launch { while (isActive) { delay(500); step() } }
        c.open()
    }
    /** Who came and went between [was] and [now]; nothing the first time, as all of them were there already. */
    private fun came(was: PartyRoom?, now: PartyRoom?) {
        if (was == null || now == null) return
        val before = was.members.associateBy { it.id }; val after = now.members.associateBy { it.id }
        for ((id, m) in after) if (id !in before && id != now.you) { val back = going.remove(id); if (back != null) back.cancel() else comings.tryEmit(PartyComing(m.name, m.avatar, true)) }
        for ((id, m) in before) if (id !in after && id != now.you && id !in going) going[id] = scope.launch {
            delay(BACK_MS); going.remove(id)
            if (room?.members?.none { it.id == id } == true) comings.tryEmit(PartyComing(m.name, m.avatar, false))
        }
    }
    private fun remember(m: PartyMemory?) { scope.launch(Dispatchers.Default) { platform.write("party.json", if (m == null) "" else Json.encodeToString(m)) } }
    /** The party left without meaning to, if it can still be on. */
    suspend fun recall(): PartyMemory? { val m = withContext(Dispatchers.Default) { platform.read("party.json")?.ifEmpty { null }?.let { runCatching { Json.decodeFromString<PartyMemory>(it) }.getOrNull() } } ?: return null; if (now() - m.at >= 12L * 3_600_000) { remember(null); return null }; return m }
    fun forget() = remember(null)
    fun leave(forget: Boolean = true) {
        val c = client ?: return
        client = null; room = null; going.values.forEach { it.cancel() }; going.clear(); ticking?.cancel(); hearing?.cancel(); muted = emptySet(); stillUntil = null; asleep = false; matching = false; otherCut = null
        if (forget) remember(null)
        c.leave()
        player?.let { if (it.local.speed != 1f) it.speed(1f) }
    }
    /** What went wrong, or null. */
    suspend fun start(name: String, avatar: Int): String? { val (c, k) = PartyClient.create(platform, server) ?: return PartyProblem.Offline.words; enter(c, name, avatar, k); return null }
    suspend fun join(raw: String, name: String, avatar: Int): String? { val c = partyCode(raw) ?: return PartyProblem.Unknown.words; if (c == code) return null; return when (PartyClient.exists(platform, c, server)) { true -> { enter(c, name, avatar, secret = secretFor(c)); null }; false -> PartyProblem.Unknown.words; null -> PartyProblem.Offline.words } }
    /**
     * The same secret for the same room each time this device comes into it (the last 30 rooms): the room knows a device by it,
     * so one the host put out stays out, rather than coming back as someone new by entering the code again.
     */
    private suspend fun secretFor(code: String): String = withContext(Dispatchers.Default) {
        val all = platform.read("party-secrets.json")?.let { runCatching { Json.decodeFromString<Map<String, String>>(it) }.getOrNull() }.orEmpty()
        all[code] ?: PartyClient.newSecret().also { s -> platform.write("party-secrets.json", Json.encodeToString((all - code).entries.toList().takeLast(29).associate { it.key to it.value } + (code to s))) }
    }
    private fun lineChanged(c: PartyClient) {
        if (c.line == PartyLine.Ended) { problem = c.problem; leave(forget = problem != PartyProblem.Offline) }
        else if (c.line != PartyLine.Connected) awayTold = false
    }

    fun attach(p: PartyPlayer) { player = p; forgetCut(); fresh = true; wasPlaying = null; loadingSince = null; follow = PartyFollow(); if (active && leftTold) client!!.watching(true); leftTold = false }
    fun detach(p: PartyPlayer) { if (player !== p) return; player = null; if (active) { client!!.watching(false); leftTold = true; awayTold = false } }

    fun looking(m: PartyMedia?) { finding = m?.key; if (m != null) missing = null }
    fun notFound(m: PartyMedia) { finding = null; missing = m.key }
    /** Back to what the room plays. */
    fun reopen() { openedM = -1; missing = null; step() }
    fun openedFor(m: PartyMedia, videoUrl: String) { openedFor[videoUrl] = m.key }

    fun say(text: String) { client?.chat(text.trim().take(CHAT_LENGTH)) }
    fun react(e: String) { client?.react(e) }
    fun mute(id: String, on: Boolean) { muted = if (on) muted + id else muted - id }
    fun everyone(on: Boolean) { client?.everyone(on) }
    /** Puts [id] out of the party, for good (the host's to do). */
    fun kick(id: String) { client?.kick(id) }
    fun shiftTo(s: Double) { shift = s.coerceIn(-600.0, 600.0); step() }

    // Whether anyone is there

    fun touched() { untouched = 0; if (stillUntil != null || asleep) { stillUntil = null; asleep = false } }
    private fun checkAsleep(r: PartyRoom, p: PartyPlayer) {
        val until = stillUntil ?: return
        if (now() < until) return
        stillUntil = null
        if (!r.isHost || !r.playing) return
        asleep = true; tell(p, false); tellRoom(p.local.position, false)
    }

    // What the viewer does here

    /** Playing to paused or back, by whatever hand. */
    fun playingChanged(on: Boolean) {
        val was = wasPlaying; wasPlaying = on
        if (was == null || was == on) return
        val r = room ?: return; val p = player ?: return
        if (r.media == null || !p.foreground) return
        if (toldPlaying == on && now() - toldAt < 2000 || p.local.ended) return
        // Still coming in: what its player does then is nobody's wish.
        if (r.me?.ready != true || on == r.running) return
        if (!onIt(r, p) || !r.mayControl) return
        tellRoom(p.local.position, on)
    }
    fun seekBegan(seconds: Double) {
        val r = room ?: return; val p = player ?: return
        if (r.media == null) return
        toldSeek?.let { if (abs(it - seconds) < 1) { toldSeek = null; return } }
        if (!p.foreground || r.me?.ready != true || !onIt(r, p) || !r.mayControl) return
        tellRoom(seconds, r.playing)
    }
    /** On to another title or episode. */
    fun mediaChanged() {
        val r = room ?: return; val p = player ?: return; val m = p.media ?: return
        loadingSince = null
        if (onIt(r, p) || !r.mayControl) return
        move(r, m)
        if (r.isHost && ++untouched >= 3) stillUntil = now() + 60_000
    }
    private fun move(r: PartyRoom, m: PartyMedia, position: Double = 0.0, ready: Boolean = false) { openedM = r.m + 1; movedAt = now(); client!!.media(m, position, ready) }
    private fun onIt(r: PartyRoom, p: PartyPlayer): Boolean { val a = p.media ?: return false; val b = r.media ?: return false; return a.key == b.key || a.source == b.source && a.videoUrl == b.videoUrl || openedFor[a.videoUrl] == b.key }
    private fun tellRoom(local: Double, playing: Boolean) {
        val position = (local - shift).coerceAtLeast(0.0); val c = client ?: return
        c.state(position, playing)
        // As if it had been said back already, so nothing is undone meanwhile.
        room = room?.copy(position = position, playing = playing, at = c.serverNow)
        quietUntil = now() + 700
    }
    private fun tell(p: PartyPlayer, play: Boolean) { toldPlaying = play; toldAt = now(); p.play(play) }

    private fun forgetCut() { cutFor = null; cutDone = false; cutSince = null; cutSaid = null; matching = false; otherCut = null; shift = 0.0 }
    /** Sees to it that all have the host's version; whether this device still looks for it. */
    private fun checkCut(r: PartyRoom, p: PartyPlayer, now: Long): Boolean {
        val mine = if (p.local.loading) null else p.cut
        if (r.isHost) {
            otherCut = null; shift = 0.0
            if (mine == null || mine == r.cut) cutSince = null
            else if (mine != cutSaid || r.cut == null) { val since = cutSince ?: now.also { cutSince = it }; if (now - since >= 1500) { cutSince = null; cutSaid = mine; client!!.cut(mine) } }
            return false
        }
        val want = r.cut ?: run { if (cutFor != null) forgetCut(); return false }
        lastStream = want.stream
        if (cutFor != r.m to want) { forgetCut(); cutFor = r.m to want }
        if (mine == null) { cutSince = null; return !cutDone }
        if (mine.matches(want)) { cutSince = null; cutDone = true; otherCut = null; shift = 0.0; return false }
        // A player opening a link tells the last one's length for a moment.
        val since = cutSince ?: now.also { cutSince = it }
        if (now - since < 1500) return !cutDone
        if (cutDone) { otherCut = mine; return false }
        matching = true; cutSince = null
        if (!p.attempt(want)) cutDone = true
        return true
    }

    // Keeping in step

    fun step() {
        val c = client ?: return; val r = room ?: return
        val p = player
        if (p == null && awayTold) { awayTold = false; c.away(false) }
        val media = r.media
        if (media == null) { if (r.isHost) offer(r, p); return }
        if (p == null) { if (openedM != r.m) { openedM = r.m; opener?.invoke(media) }; return }
        if (!onIt(r, p)) {
            if (openedM > r.m && r.mayControl) { if (movedAt.let { it == null || now() - it > 5000 }) p.media?.let { move(r, it) }; return }
            if (openedM == r.m) {
                val mine = p.media
                if (fresh && r.isHost && mine != null && !p.local.loading && !p.local.seeking) { fresh = false; move(r, mine, p.local.position, true) }
                return
            }
            openedM = r.m; fresh = false
            if (!p.open(media)) opener?.invoke(media)
            return
        }
        openedM = r.m; fresh = false
        val now = now()
        val away = !p.foreground
        if (away != awayTold) { awayTold = away; c.away(away) }
        if (away) { loadingSince = null; return }
        checkAsleep(r, p)
        val looking = checkCut(r, p, now)
        if (cutDone && matching) matching = false
        val local = p.local
        val ready = r.me?.ready == true
        if (local.loading) {
            val since = loadingSince ?: now.also { loadingSince = it }
            if (ready && !looking && !waitTold && r.playing && now - since >= 4000 && r.you !in r.waiting) { waitTold = true; c.hold() }
        } else { loadingSince = null; waitTold = false }
        if (now < quietUntil) return
        val target = (r.positionAt(c.serverNow) + shift).coerceAtLeast(0.0)
        val drift = abs(local.position - target)
        // The host's player is what the party goes by: the clock is set by it.
        if (r.isHost && ready && r.running && local.playing && !local.loading && !local.seeking && !local.ended && drift > PartyFollow.OFF && drift <= PartyFollow.LONGEST) {
            if (now - clockAt >= 3000) { clockAt = now; tellRoom(local.position, true) }
            if (local.speed != 1f) p.speed(1f)
            return
        }
        val s = follow.step(local, target, r.running, now)
        s.speed?.let { p.speed(it) }
        s.seekTo?.let { val to = it.coerceAtLeast(0.0); toldSeek = to; p.seek(to) }
        s.play?.let { tell(p, it) }
        // Showing, and close enough to start with the rest.
        if (!local.loading && !local.seeking && s.seekTo == null && !looking && drift < PartyFollow.FAR && (!ready || r.you in r.waiting)) c.ready()
    }
    /** The host offers what plays to a room with nothing yet, once it shows. */
    private fun offer(r: PartyRoom, p: PartyPlayer?) {
        val m = p?.media ?: return
        if (p.local.loading || p.local.seeking) return
        openedM = r.m + 1; client!!.media(m, p.local.position, true)
    }
}
