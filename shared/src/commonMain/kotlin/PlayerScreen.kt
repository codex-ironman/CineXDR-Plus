package com.cinexdr

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.border
import androidx.compose.ui.layout.layout
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import kotlin.math.abs
import kotlin.math.roundToInt

fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0); val h = s / 3600
    fun two(v: Long) = v.toString().padStart(2, '0')
    return if (h > 0) "$h:${two(s / 60 % 60)}:${two(s % 60)}" else "${s / 60}:${two(s % 60)}"
}

/** A YouTube video is playing: its streams are its sizes, so the player calls them Quality. */
private val LocalYouTubePlaying = compositionLocalOf { false }

/** On a remote: left and right seek, OK pauses (or takes the skip that is offered), down goes to the buttons. */
@Composable
fun PlayerScreen(s: Screen.Play, nav: Nav) {
    CompositionLocalProvider(LocalYouTubePlaying provides (s.title.source == YOUTUBE)) { PlayerScreenOwn(s, nav) }
}

@Composable
private fun PlayerScreenOwn(s: Screen.Play, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current
    val local = store.platform.rememberPlayer(store.prefs.buffer, store.prefs.software)
    // This device's player, or a TV's while the video is cast there.
    val player = remember(local) { CastAware(local) }
    val caster = store.platform.caster
    // At the person's speed from the start, and on to the next episodes; a watch party plays at 1.
    LaunchedEffect(player) { val v = store.prefs.speed; if (v != 1f && !store.party.active) player.changeSpeed(v) }
    val index = s.index
    val episode = s.episodes[index]
    var streams by remember { mutableStateOf<Streams?>(null) }
    /** What each stream's server said when asked for its first bytes, by its place in [streams] ([Opening] asks). */
    val reach = remember(streams) { mutableStateMapOf<Int, Reach>() }
    var pick by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var controls by remember { mutableStateOf(true) }
    var touched by remember { mutableIntStateOf(0) }
    var panel by remember { mutableStateOf<Panel?>(null) }
    var quick by remember { mutableStateOf<Quick?>(null) }
    val menu = panel != null || quick != null
    // Opens where it was left.
    var lastPanel by remember { mutableStateOf(Panel.Quality) }
    var inBar by remember { mutableStateOf(false) }
    val bar = remember { FocusRequester() }
    val prefs = store.prefs
    var delayMs by remember { mutableLongStateOf(0L) }
    var details by remember { mutableStateOf(store.known(s.title)) }
    var found by remember { mutableStateOf<List<Skip>>(emptyList()) }
    var skipped by remember { mutableStateOf<Skip?>(null) }
    var noNext by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf<String?>(null) }
    // A choice made here stands until the next episode; what is kept speaks for the others.
    var chosenSubtitle by remember { mutableStateOf(false) }
    var chosenAudio by remember { mutableStateOf(false) }
    val root = remember { FocusRequester() }

    // Not opened from its page (a download, a link): its details are asked for quietly, for the pause's story, rating and logo.
    if (!s.partial && details == null) LaunchedEffect(Unit) {
        details = try { store.details(s.title) } catch (e: CancellationException) { throw e } catch (_: Throwable) { return@LaunchedEffect }
    }
    // From Keep watching: it plays first, and finds its place among the episodes meanwhile.
    if (s.partial) LaunchedEffect(Unit) {
        val d = try { store.details(s.title) } catch (e: CancellationException) { throw e } catch (_: Throwable) { return@LaunchedEffect }
        details = d
        val now = s.episodes[s.index].data
        val at = d.episodes.firstOrNull { it.data == now } ?: s.episodes[s.index].let { e -> d.episodes.firstOrNull { it.number != null && it.number == e.number && (it.season ?: 1) == (e.season ?: 1) } } ?: return@LaunchedEffect
        val group = queue(d.episodes, at)
        androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { s.episodes = group; s.index = group.indexOf(at) }
    }
    // Its episodes' pictures, for the list of them, where TMDB has them.
    LaunchedEffect(s.episodes, details, s.index) { if (s.episodes.size > 1) store.findLooks(s.title, details, s.episodes, s.episodes.subList((s.index - 10).coerceAtLeast(0), (s.index + 30).coerceAtMost(s.episodes.size))) }
    val weak = store.platform.lowMemory
    // Asked once: a connection that changes mid-film doesn't change the film.
    val asked = remember(prefs.quality, prefs.mobileQuality) { if (prefs.mobileQuality >= 0 && store.platform.metered) prefs.mobileQuality else prefs.quality }
    val most = mostFor(asked, weak)
    // Best first: what starts at once, the size set, then what has played from that host here (see Ranking.kt).
    val wanted = remember(prefs.playFirst, prefs.playLast) { Wanted(prefs.playFirst, prefs.playLast).takeIf { !it.none } }
    val sound = remember(prefs.audio, prefs.audioToo) { soundsOf(prefs) }
    fun rank(l: List<Stream>, most: Int) = ranked(l, most, weak, store.worked::hostRecord, wanted, sound)
    /** The addresses whose host has been noted as playing or failing, once each. */
    val judged = remember { HashSet<String>() }
    fun judge(st: Stream?, played: Boolean) { val h = st?.let { streamHost(it.url) } ?: return; if (judged.add(st.url)) store.worked.tried(h, played) }
    var away by remember { mutableStateOf(false) }
    /** The episode whose picture has shown. */
    var loaded by remember { mutableStateOf<String?>(null) }
    var looking by remember { mutableStateOf(false) }
    /** The other sources, still being asked while it plays: what each finds joins the end of the list as it answers. */
    var gathering by remember { mutableStateOf<Job?>(null) }
    /** The episode whose CloudStream plugins were asked from the start, beside its Stremio stream add-ons: not asked again. */
    var pluginsFirst by remember { mutableStateOf<String?>(null) }
    /** Which source each stream found that way came from, by its address: one that plays is noted ([Store.worked]). */
    val origin = remember { HashMap<String, String>() }
    /** Every stream so far failed, this way, while scrapers were still answering: theirs are waited for. */
    var waitingLate by remember { mutableStateOf<Failure?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(prefs, player) { player.look(prefs) }
    var attempt by remember { mutableStateOf(Attempt(0, false)) }
    /** The first stream of this episode that played in another language than those chosen for the sound, and where; how many were passed over so. */
    var spare by remember { mutableStateOf<Attempt?>(null) }
    var spareAt by remember { mutableLongStateOf(0L) }
    var moved by remember { mutableIntStateOf(0) }
    // Turned to the processor by itself (the chip couldn't play it): said once, as it uses more battery and warms the device.
    var toldSoftware by remember { mutableStateOf(false) }
    val tried = remember { mutableStateSetOf<Attempt>() }
    var refresh by remember { mutableIntStateOf(0) }
    /** It began with the link it last played with ([Store.lastLink]); that one failed before the source's own came. */
    var fromLast by remember { mutableStateOf(false) }
    var lastFailed by remember { mutableStateOf(false) }
    var lastAt by remember { mutableLongStateOf(s.startMs) }
    // What the person picked plays at its own size; left to itself, a stream that offers several is held to the size set.
    // A torrent is made playable first (a debrid service's link, or this device's server); one that can't be counts as failed.
    var unopened by remember { mutableIntStateOf(0) }
    /** Each start of a stream, and whether the person picked it. */
    var opens by remember { mutableIntStateOf(0) }
    var picked by remember { mutableStateOf(false) }
    var making by remember { mutableStateOf<Job?>(null) }
    DisposableEffect(Unit) { onDispose { making?.cancel(); store.scope.launch { store.torrents.letGo() } } }
    // A torrent through this device's own server: how it is doing, asked each second while the card is up.
    val torrentLive = store.torrents.live
    val showStats = prefs.torrentStats && torrentLive
    val torrentStats by produceState<TorrentStats?>(null, showStats) { value = null; while (showStats) { value = store.torrents.stats(); delay(1000) } }
    // Made small 5 s after the controls go while all is well; whole again with the controls, or at once when there is trouble.
    val statsTrouble = torrentStats.trouble(player.buffering)
    var statsSmall by remember { mutableStateOf(false) }
    LaunchedEffect(controls, statsTrouble, showStats) { statsSmall = false; if (showStats && !controls && !statsTrouble) { delay(5000); statsSmall = true } }
    val toggleStats: (() -> Unit)? = if (torrentLive) { { store.setPrefs { it.copy(torrentStats = !it.torrentStats) } } } else null
    fun start(got: Streams, a: Attempt, at: Long, chosen: Boolean = false) {
        attempt = a; pick = a.stream; lastAt = at; opens++; picked = chosen
        chosenSubtitle = false; chosenAudio = false
        making?.cancel(); making = null
        val s0 = got.links[a.stream]
        // Those made for this stream first: the first of the language is put on.
        val subs = forStream(got.subtitles, s0)
        if (!s0.torrent) { player.open(s0, subs, at, a.software, if (!chosen) most else 0, got.links); return }
        player.pause()
        making = scope.launch {
            val ready = try { store.torrents.playable(s0) } catch (e: CancellationException) { throw e } catch (t: Throwable) { store.notice = t.message ?: tr("That one didn't play. Trying the next"); unopened++; return@launch }
            // A pack opened as a magnet: its episodes are known now, and listed.
            store.torrents.listed?.let { unpack(s, s0.url, it) }
            player.open(ready, subs, at, a.software, if (!chosen) most else 0, got.links)
        }
    }
    // 0: the source's own. 1: what it knows elsewhere. 2: the other sources installed.
    var stage by remember { mutableIntStateOf(0) }
    val film = s.episodes.size == 1 && episode.number == null
    /**
     * The other sources installed, asked in the background: true as soon as one has something new, false when none had. The rest
     * go on answering, into the end of the list, until all have, the person picks a stream, or it moves on.
     */
    /** The other sources are looked in, as the person chose: not for a live channel, which is its own ([Store.elsewhere]). */
    val lookAround = store.prefs.elsewhere && s.title.source != LIVE && s.title.type != "Live"
    suspend fun gather(e: Episode): Boolean {
        val first = CompletableDeferred<Boolean>()
        gathering?.cancel()
        val job = scope.launch {
            try {
                store.elsewhere(s.title, details, e, film) { from, got ->
                    if (s.episodes[s.index].data != e.data) return@elsewhere
                    val had = streams ?: Streams(emptyList(), emptyList())
                    val known = had.links.map { it.url }.toSet()
                    val new = rank(kept(got.links.filter { it.url !in known }, asked, prefs.hide), most)
                    new.forEach { origin[it.url] = from.id }
                    streams = had.copy(links = had.links + new, subtitles = (had.subtitles + got.subtitles).distinctBy { it.url }, more = false)
                    if (new.isEmpty()) return@elsewhere
                    if (!first.isCompleted) first.complete(true)
                    // All before them failed while these were still being asked: the first of them plays.
                    else if (waitingLate != null) { waitingLate = null; start(streams!!, Attempt(had.links.size, prefs.software), lastAt) }
                }
            } catch (x: CancellationException) { throw x } catch (_: Throwable) {
            } finally { first.complete(false) }
        }
        gathering = job
        job.invokeOnCompletion { if (gathering === job) gathering = null }
        return first.await()
    }
    /** Its own didn't do, or the person asks: what others have joins the list. True when there was something new. */
    suspend fun lookElsewhere(): Boolean {
        if (looking) return false
        looking = true
        try {
            val e = s.episodes[s.index]
            while (stage < 2) {
                val had = streams ?: Streams(emptyList(), emptyList())
                stage++
                if (if (stage == 1) !had.more else !lookAround) continue
                if (stage == 2) return if (pluginsFirst == e.data) false else gather(e)
                val got = try { store.others(s.title, e.data) } catch (x: CancellationException) { throw x } catch (_: Throwable) { Streams(emptyList(), emptyList()) }
                if (s.episodes[s.index].data != e.data) return false
                val known = had.links.map { it.url }.toSet()
                // Its own come along again, by the names they had.
                val named = had.links.map { it.name }.toSet()
                val new = rank(kept(got.links.filter { it.url !in known && it.name !in named }, asked, prefs.hide), most)
                streams = had.copy(links = had.links + new, subtitles = (had.subtitles + got.subtitles).distinctBy { it.url }, more = false)
                if (new.isNotEmpty()) return true
            }
            return false
        } finally { looking = false }
    }
    // Scrapers that answer once it has started join the end of the list, where nothing already in it moves.
    LaunchedEffect(store.lateScrapers, streams != null) {
        val (where, late) = store.lateScrapers ?: return@LaunchedEffect
        val had = streams ?: return@LaunchedEffect
        if (where != episode.data) return@LaunchedEffect
        val known = had.links.map { it.url }.toSet()
        val new = rank(kept(late.links.filter { it.url !in known }, asked, prefs.hide), most)
        val subs = (had.subtitles + late.subtitles).distinctBy { it.url }
        // Whether it has others to look in is known once it has finished.
        if (new.isNotEmpty() || subs.size != had.subtitles.size || (had.more && !late.more)) streams = had.copy(links = had.links + new, subtitles = subs, more = had.more && late.more)
        // All before them failed while they were still asking: the first of them plays.
        if (waitingLate != null && new.isNotEmpty()) { waitingLate = null; streams?.let { start(it, Attempt(had.links.size, prefs.software), lastAt) } }
    }
    // They have all answered with nothing that plays: as when there were none to wait for.
    LaunchedEffect(waitingLate) {
        val why = waitingLate ?: return@LaunchedEffect
        snapshotFlow { store.lateAsking == null && gathering == null }.first { it }
        if (waitingLate == null) return@LaunchedEffect
        waitingLate = null
        val list = streams ?: return@LaunchedEffect
        if (stage < 2 && (list.more || lookAround)) { if (lookElsewhere()) streams?.let { start(it, Attempt(list.links.size, prefs.software), lastAt) } else error = tr("None of the streams would play, here or in your other sources.") }
        else error = if (why == Failure.Decode) tr("This device can't decode this video. Another source may work.") else if (stage == 2 && lookAround) tr("None of the streams would play, here or in your other sources.") else tr("None of the streams would play.")
    }
    DisposableEffect(episode.data) { onDispose { store.stopScrapers(); gathering?.cancel() } }
    // Low on memory, the other sources stop being asked once a picture shows.
    LaunchedEffect(loaded) { if (weak && loaded != null) gathering?.cancel() }
    var skipRejectedClient by remember(episode.data) { mutableStateOf(false) }
    LaunchedEffect(episode.data, refresh) {
        gathering?.cancel(); origin.clear(); judged.clear()
        lastFailed = false
        error = null; streams = null; stage = 0; waitingLate = null; pick = 0; tried.clear(); spare = null; moved = 0; player.pause(); skipped = null; noNext = false; pluginsFirst = null
        try {
            // Picked before it opened: what was listed then, and that one first.
            val given = s.chosen?.takeIf { episode.data == s.opening && refresh == 0 }
            // The link it last played with plays at once; the source's own are asked for meanwhile, to choose from and to go on to.
            val last = if (given == null && refresh == 0 && prefs.player == null) store.lastLink(s.title, episode.data) else null
            if (last != null) {
                fromLast = true; streams = last
                start(last, Attempt(0, prefs.software), if (episode.data == s.opening) s.startMs else 0)
                val got = try { store.streams(s.title, episode.data) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                fromLast = false
                val had = streams ?: return@LaunchedEffect
                // Nothing shown yet: the kept link may have aged and be waiting out its time, so the source's own, fresh, play now.
                val fresh = got?.let { rank(kept(it.links, asked, prefs.hide), most) }.orEmpty()
                if (fresh.isNotEmpty() && loaded != s.episodes[s.index].id) {
                    val again = !lastFailed && fresh[0] == had.links[0]
                    lastFailed = false; tried.clear()
                    streams = got!!.copy(links = fresh, subtitles = (got.subtitles + had.subtitles).distinctBy { it.url })
                    if (again) { attempt = Attempt(0, attempt.software); pick = 0 } else start(streams!!, Attempt(0, prefs.software), lastAt)
                    return@LaunchedEffect
                }
                val known = had.links.map { it.url }.toSet()
                val new = rank(kept(got?.links.orEmpty().filter { it.url !in known }, asked, prefs.hide), most)
                if (got != null) streams = had.copy(links = had.links + new, subtitles = (had.subtitles + got.subtitles).distinctBy { it.url }, more = got.more)
                // It failed while they were asked for: the first of them, else as though it had never been kept.
                if (lastFailed) { lastFailed = false; if (new.isNotEmpty()) start(streams!!, Attempt(had.links.size, prefs.software), lastAt) else refresh++ }
                return@LaunchedEffect
            }
            fromLast = false
            // A title from a Stremio catalog (Xperience, Cinemeta…) has its streams from the stream add-ons, and the CloudStream
            // plugins are asked beside them from the start, not only once the add-ons' have failed. Theirs join the list as they come.
            val plugins = if (given == null && lookAround && store.source(s.title.source)?.addon != null) { pluginsFirst = episode.data; async { gather(episode) } } else null
            val fetched = given?.first ?: if (s.title.source == YOUTUBE && skipRejectedClient) {
                skipRejectedClient = false
                youTubeStreams(store.platform, store.trailers, episode.data, prefs.youtubeLimit(store.platform.mobileData).coerceIn(360, 1080),
                    { store.music.sources.youtube.cookieNow() })
            } else store.streams(s.title, episode.data)
            if (given == null && fetched.links.isNotEmpty()) store.used(s.title.source, null)
            val ownList = rank(kept(fetched.links, asked, prefs.hide), most).let { l -> if (given == null) l else listOf(given.second) + l.filter { it.url != given.second.url } }
                .let { l -> if (s.title.source == YOUTUBE && given == null) youTubeOrder(l, prefs.youtubeLimit(store.platform.mobileData)) else l }
            // What the plugins found meanwhile, after the add-ons' own.
            val meanwhile = streams
            val list = ownList + meanwhile?.links.orEmpty().filter { x -> ownList.none { it.url == x.url } }
            val got = if (meanwhile == null) fetched else fetched.copy(subtitles = (fetched.subtitles + meanwhile.subtitles).distinctBy { it.url })
            if (list.isEmpty() && plugins != null) {
                streams = got
                // The add-ons had none: the plugins' first, as it comes; then the add-ons' scrapers, if there are any.
                val heard = run { looking = true; try { plugins.await() } finally { looking = false } }
                if (heard || lookElsewhere()) streams?.let { start(it, Attempt(0, prefs.software), if (episode.data == s.opening) s.startMs else 0) } else error = store.onlyTorrents(episode.data) ?: tr("No streams found, here or in your other sources.")
            }
            else if (list.isEmpty()) { streams = got; if (lookElsewhere()) streams?.let { start(it, Attempt(0, prefs.software), if (episode.data == s.opening) s.startMs else 0) } else error = store.onlyTorrents(episode.data) ?: tr("No streams found, here or in your other sources.") }
            else {
                // Where its own server says it was left, in another of its apps, unless it was watched here.
                val at = if (refresh > 0) lastAt else if (episode.data == s.opening && s.startMs > 0) s.startMs else if (got.resumeMs > 0 && store.progress(s.title)?.data != episode.data) got.resumeMs else if (episode.data == s.opening) s.startMs else 0
                streams = got.copy(links = list)
                val other = prefs.player
                // Another app is handed a link it can open: a torrent's, once made.
                val first = if (other != null && list[0].torrent) try { store.torrents.playable(list[0]) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } else list[0]
                away = other != null && first != null && store.platform.playElsewhere(first, got.subtitles, s.title.name, at, other) { stopped, of -> if (stopped > 0 && of > 0) store.watched(s.title, episode, stopped, of); nav.pop() }
                if (other != null && first != null && !away) store.notice = tr("Your player isn't here any more, so it plays here")
                if (!away) start(got.copy(links = list), Attempt(0, prefs.software), at, chosen = given != null)
            }
        } catch (e: CancellationException) { throw e } catch (t: Throwable) {
            store.checkClock(); store.used(s.title.source, t)
            // It can't be reached, or gave up: another source may have it.
            if (streams == null && lookElsewhere()) streams?.let { start(it, Attempt(0, prefs.software), if (episode.data == s.opening) s.startMs else 0) }
            // Ours are said in every language; a source's own failure (an empty address, a page it no longer reads) isn't shown as it is.
            else error = if (t.message?.contains("resolve host") == true) tr("There is no connection, or the source's site can't be found.") else (t as? EngineError)?.message ?: tr("Could not find streams")
        }
    }
    // One that never shows (a server that stalls, which the player asks again and again) gives way to the next, as a failure does
    // ([giveUp]): soon where its own server doesn't answer, or nothing has come while another's does; else after 90 s, for slow
    // proxies; or as the person set ([Prefs.streamWait]). Not one the person picked, a torrent, or the only one.
    LaunchedEffect(opens) {
        if (opens == 0 || picked) return@LaunchedEffect
        val list = streams ?: return@LaunchedEffect
        if (list.links.size < 2 || list.links.getOrNull(attempt.stream)?.torrent != false) return@LaunchedEffect
        val began = store.platform.now(); val on = attempt.stream
        val configured = store.prefs.streamWait * 1000L
        val limit = if (configured == 0L && s.title.source == YOUTUBE && store.platform.mobileData) 15_000L else configured
        while (!player.showing) {
            delay(if (limit in 1..4000) 250 else 1000)
            if (player.failure != null) return@LaunchedEffect
            val others = reach.any { (i, r) -> i != on && r == Reach.Yes && tried.none { it.stream == i } }
            if (giveUp(store.platform.now() - began, player.durationMs > 0 || player.bufferedMs > 0, reach[on], others, limit)) { unopened++; return@LaunchedEffect }
        }
    }
    // Its sound in neither language the person chose (Settings → Player → Sound), all its tracks saying another: the next stream
    // whose name doesn't say another is tried, as when one fails, up to five times an episode; this one is kept to come back to
    // ([spare]) should none of them play. Not one the person picked, nor in a watch party.
    LaunchedEffect(opens) {
        if (opens == 0 || picked || store.party.followsOnly) return@LaunchedEffect
        val want = soundsOf(store.prefs).ifEmpty { return@LaunchedEffect }
        val fits = snapshotFlow { if (player.showing) soundFits(player.audioTracks, want) else null }.filterNotNull().first()
        val list = streams ?: return@LaunchedEffect
        if (fits || moved >= 5) return@LaunchedEffect
        val tongues = want.mapNotNull(::languageOf)
        val on = attempt.stream
        val next = ((on + 1 until list.links.size) + (0 until on)).firstOrNull { i -> tried.none { it.stream == i } && soundRank(list.links[i].name, tongues) <= tongues.size }
        if (next == null) { if (moved == 0) store.notice = tr("None of the streams had the sound in a language you chose"); return@LaunchedEffect }
        if (spare == null) { spare = attempt; spareAt = player.positionMs }
        moved++; tried += attempt
        store.notice = tr("Not in a language you chose for the sound. Trying the next stream")
        start(list, Attempt(next, attempt.software), lastAt)
    }
    // A stream that fails gives way to the next way of playing, where it stopped; links may also have gone stale once.
    LaunchedEffect(player) {
        var heard = unopened
        snapshotFlow { player.failure to unopened }.collect { (failed, u) ->
            val why = failed ?: if (u != heard) Failure.Other else null
            heard = u
            val list = streams ?: return@collect
            if (why == null) return@collect
            val at = if (s.title.source == YOUTUBE) youtubeResumeAt(player.showing, player.liveMs, lastAt) else maxOf(player.positionMs, lastAt)
            if (s.title.source == YOUTUBE && local.refusedHttp && list.links.getOrNull(attempt.stream)?.youtubeClient == "visionOS") {
                store.music.sources.youtube.forgetVideo(s.title.url.removePrefix("yt:"))
                if (refresh <= 1) {
                    skipRejectedClient = refresh == 1
                    lastAt = at
                    refresh++
                    return@collect
                }
            }
            // The host didn't play it; one this device can't decode, or a kept link that has aged, says nothing of the host.
            if (why != Failure.Decode && !fromLast) judge(list.links.getOrNull(attempt.stream), false)
            tried += attempt
            val next = nextAttempt(list.links, attempt, why, tried, weak)
            // The link it last played with no longer plays: forgotten, and the source's own are waited for.
            if (fromLast && attempt.stream == 0 && why != Failure.Decode) store.lastLinks.forget(s.title.source + "|" + s.episodes[s.index].data)
            when {
                next != null -> start(list, next, at)
                // One played, but in another language: better than none.
                spare != null -> { val back = spare!!; spare = null; store.notice = tr("None of the others played. Back to the one in another language"); start(list, back, maxOf(lastAt, spareAt)) }
                fromLast && refresh == 0 && list.links.size == 1 -> { lastAt = at; lastFailed = true }
                // It played before: its links may only have aged.
                why == Failure.Other && refresh == 0 && loaded != null && loaded == s.episodes[s.index].id -> { lastAt = at; refresh++ }
                // Scrapers or other sources still answering: theirs are waited for before anything else.
                store.lateAsking != null || gathering != null -> { lastAt = at; waitingLate = why }
                stage < 2 && (list.more || lookAround) -> {
                    lastAt = at
                    if (lookElsewhere()) streams?.let { start(it, Attempt(list.links.size, prefs.software), at) }
                    else error = tr("None of the streams would play, here or in your other sources.")
                }
                why == Failure.Other && refresh == 0 -> { lastAt = at; refresh++ }
                else -> error = if (why == Failure.Decode) tr("This device can't decode this video. Another source may work.") else tr("None of the streams would play.")
            }
        }
    }
    fun wantedSubtitle() = nav.subtitle ?: if (store.prefs.showSubtitles) store.prefs.subtitleLang else ""
    // One whose file isn't there gives way to another of its language.
    LaunchedEffect(player) {
        snapshotFlow { player.deadSubtitles }.collect { dead ->
            val on = player.subtitleTracks.firstOrNull { it.on || it.id in dead } ?: return@collect
            if (on.id !in dead) return@collect
            val next = another(player.subtitleTracks, dead, languagesOf.keys.firstOrNull { l -> choose(listOf(on), l, or = false) != null } ?: on.label)
            if (next != null) player.selectSubtitle(next.id)
            store.notice = if (next != null) tr("That subtitle wasn't there. Showing {1}", next.label) else tr("That subtitle isn't there any more. Try Find online")
        }
    }
    // Tracks as this person likes them.
    LaunchedEffect(player) {
        snapshotFlow { player.subtitleTracks.map { it.id to it.label } }.collect {
            if (it.isNotEmpty() && !chosenSubtitle) { chosenSubtitle = true; player.selectSubtitle(choose(player.subtitleTracks, wantedSubtitle())?.id) }
        }
    }
    LaunchedEffect(player) {
        snapshotFlow { player.audioTracks.map { it.id to it.label } }.collect {
            val want = soundsOf(store.prefs)
            if (it.size > 1 && !chosenAudio) { chosenAudio = true; (if (want.isNotEmpty()) chooseSound(player.audioTracks, want) else original(player.audioTracks))?.let { t -> if (!t.on) player.selectAudio(t.id) } }
        }
    }
    // Asked for while the stream is still being found: an intro often starts with the first second.
    LaunchedEffect(episode.data, details, store.match(s.title), prefs.skips) {
        found = emptyList()
        if (!prefs.skips || episode.number == null || (details == null && s.partial)) return@LaunchedEffect
        val ids = store.idsOf(s.title, details, false)
        if (ids.isNotEmpty()) found = store.skips(ids, episode, 0)
    }
    val length = player.durationMs
    val skips = remember(found, length) { tidy(found, length) }
    val skip by remember(skips) { derivedStateOf { skips.firstOrNull { player.positionMs in it.fromMs until it.toMs - 1000 && it != skipped } } }
    val hasNext = s.index + 1 < s.episodes.size
    fun go(i: Int) { panel = null; refresh = 0; lastAt = 0; s.index = i }
    // The last seconds count down; before them, the credits offer Next for those who want it sooner.
    val upNext by remember { derivedStateOf {
        s.index + 1 < s.episodes.size && !noNext && !store.party.followsOnly && store.prefs.autoNext && player.showing && player.durationMs > 120_000 && player.durationMs - player.positionMs in 1..20_000
    } }
    fun finish() { store.watched(s.title, s.episodes[s.index], player.durationMs, player.durationMs); val gone = s.episodes[s.index].data; go(s.index + 1); store.downloads.watched(s.title, gone) }
    val nearEnd by remember { derivedStateOf { player.showing && player.durationMs > 120_000 && player.durationMs - player.positionMs < 60_000 } }
    LaunchedEffect(nearEnd, s.index) { if (nearEnd && store.prefs.autoNext) s.episodes.getOrNull(s.index + 1)?.let { store.prepare(s.title, it.data) } }
    var countdown by remember { mutableIntStateOf(10) }
    LaunchedEffect(upNext, player.playing) { if (upNext && player.playing) { countdown = 10; while (countdown > 0) { delay(1000); countdown-- }; finish() } }
    LaunchedEffect(player) { snapshotFlow { player.ended }.collect { if (it && store.party.followsOnly) store.watched(s.title, s.episodes[s.index], player.durationMs, player.durationMs) else if (it) { store.watched(s.title, s.episodes[s.index], player.durationMs, player.durationMs); store.downloads.watched(s.title, s.episodes[s.index].data); if (s.index + 1 < s.episodes.size && store.prefs.autoNext && !noNext) go(s.index + 1) else nav.pop() } } }
    // In Keep watching once it has loaded: one that won't play never is. Until then the time is the last video's.
    LaunchedEffect(player) { snapshotFlow { player.showing }.collect { if (it) { val e = s.episodes[s.index]; loaded = e.id; store.opened(s.title, e); streams?.let { l -> l.links.getOrNull(attempt.stream)?.let { store.playedWith(s.title, e.data, it, l.subtitles); judge(it, true); origin.remove(it.url)?.let { from -> store.worked.played(from, kindOf(s.title.type ?: details?.title?.type)) } } } } } }
    LaunchedEffect(Unit) { while (true) { delay(10_000); if (player.playing && loaded == s.episodes[s.index].id) store.watched(s.title, s.episodes[s.index], player.positionMs, player.durationMs) } }
    // Time spent watching, for the profile's page: added a minute at a time, and what is left of it on leaving.
    val seen = remember { longArrayOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(10_000); if (player.playing) { seen[0] += 10_000; if (seen[0] >= 60_000) { store.addWatched(seen[0]); seen[0] = 0 } } } }
    DisposableEffect(Unit) { onDispose { store.addWatched(seen[0]); seen[0] = 0 } }
    // Told to the trackers of this profile, a sitting at a time.
    DisposableEffect(episode.data) {
        val e = s.episodes[s.index]
        val sitting = Viewing(store.trackers, store.scope, "${store.platform.now()}-${e.id}") { store.watchOf(s.title, details ?: store.known(s.title), s.episodes[s.index].takeIf { it.data == e.data } ?: e, s.episodes.size == 1 && s.episodes.firstOrNull()?.number == null && e.number == null) }
        val job = scope.launch { while (true) { delay(1000); if (loaded == e.id && player.showing) { if (player.playing) sitting.playing(player.positionMs, player.durationMs) else if (!player.buffering && !player.ended) sitting.paused() } } }
        onDispose { job.cancel(); sitting.finish() }
    }
    // Shown on Discord, where it runs beside the app.
    if (store.platform.tellsDiscord) DisposableEffect(episode.data, prefs.discord) {
        val e = s.episodes[s.index]; val one = s.episodes.size == 1 && e.number == null
        val job = scope.launch { while (true) {
            store.platform.showing(if (prefs.discord && !s.title.trailer && loaded == e.id && player.showing && !player.ended) showing(s.title, e.takeUnless { one }, player.playing || player.buffering, player.positionMs, player.durationMs, store.platform.now()) else null)
            delay(1000)
        } }
        onDispose { job.cancel(); store.platform.showing(null) }
    }
    DisposableEffect(Unit) { store.platform.fullScreen(true); onDispose { store.platform.fullScreen(false) } }
    DisposableEffect(Unit) { onDispose {
        if (!away && player.showing && loaded == s.episodes[s.index].id) store.watched(s.title, s.episodes[s.index], player.positionMs, player.durationMs); player.release()
        // Played and kept: where it waits, if that is another category.
        if (loaded != null) store.scope.launch { delay(400); store.leftPlayer(s.title) }
    } }
    // Keyed on going, not playing: a seek's loading (playing a moment false) mustn't bring the controls up.
    // A stream starting to play (after the streams were asked for, or the next one tried) does so without the controls coming up, as a person asked:
    // until anything is touched, the first going of what is shown keeps them away. Paused or stopped, they come up as before.
    var fresh by remember { mutableStateOf(true) }
    LaunchedEffect(player.showing) { if (!player.showing) fresh = true }
    LaunchedEffect(Unit) { snapshotFlow { touched to menu }.drop(1).collect { fresh = false } }
    LaunchedEffect(touched, player.going, player.ended, player.showing, menu, store.platform.floating) {
        if (fresh && player.showing && player.going && !player.ended && !menu) { fresh = false; controls = false; return@LaunchedEffect }
        controls = !store.platform.floating; if (player.going && !player.ended && !menu) { delay(if (inBar) 6000 else 3200); controls = false }
    }
    // On a computer a click gives its button the focus, which goes with the controls as they hide: the keys back to the player.
    LaunchedEffect(controls) { if (!controls && !menu && (inBar || store.platform.hasWindow && error == null && nav.party == null)) { inBar = false; root.take() } }
    LaunchedEffect(hint) { if (hint != null) { delay(if (hint == tr("The host controls playback")) 2200 else 900); hint = null } }
    LaunchedEffect(menu, error, nav.party) { if (!menu && error == null && nav.party == null) root.take() }
    // A phone lies down for a wide video, and stands for a tall one or where it is told to.
    var way by remember { mutableStateOf(if (s.title.key in nav.tall) Way.Tall else Way.Wide) }
    var held by remember { mutableStateOf(false) }
    if (store.platform.hasTouch) {
        LaunchedEffect(way, prefs.turn, held) { store.platform.turn(if (prefs.turn || held) way else null) }
        LaunchedEffect(player) { snapshotFlow { if (player.showing) player.shape else null }.collect { x -> if (x != null) { if (x == Way.Tall) nav.tall += s.title.key else nav.tall -= s.title.key; if (!held) way = x } } }
        DisposableEffect(Unit) { onDispose { store.platform.turn(null) } }
    }
    // A mouse and keys rather than fingers or a remote.
    val desk = store.platform.hasWindow
    fun louder(by: Float) { hint = tr("Volume {1}%", (store.platform.nudgeVolume(by) * 100).roundToInt()) }
    var before by remember { mutableFloatStateOf(1f) }
    fun mute() { val s = store.platform.sound; if (s > 0f) { before = s; louder(-s) } else louder(before) }
    if (desk) DisposableEffect(Unit) { onDispose { store.platform.unfloat(); if (store.platform.full && !store.prefs.fullScreen) store.platform.toggleFull() } }
    var locked by remember { mutableStateOf(false) }
    // Casting: the TVs on this Wi-Fi are looked for while the page is open; the list of them, where the person chooses one.
    var castList by remember { mutableStateOf(false) }
    fun castAbout() = s.episodes[s.index].let { e -> CastAbout(s.title.name, if (e.number != null) e.full() else null, s.art ?: details?.background ?: s.title.poster, player.subtitleTracks.firstOrNull { it.on }?.lang) }
    DisposableEffect(caster) { caster?.look(true); onDispose { caster?.look(false) } }
    LaunchedEffect(player) { player.about = { castAbout() } }
    // The TV gone (switched off, another app took it, or none chosen): playing comes back here, where it was.
    LaunchedEffect(player) { snapshotFlow { player.remote?.lost == true }.collect { if (it) { player.stopCasting(); store.notice = tr("The TV is gone. Playing here again") } } }
    LaunchedEffect(player) { snapshotFlow { player.remote?.dismissed == true }.collect { if (it) player.stopCasting(goOn = true) } }
    store.platform.BackHandler(castList) { castList = false }
    var fast by remember { mutableStateOf(false) }
    store.platform.BackHandler(menu || upNext || (controls && player.playing && player.showing)) { if (quick != null) { quick = null; touched++ } else if (menu) panel = null else if (upNext) noNext = true else controls = false }

    // Locked, only its own button opens it.
    store.platform.BackHandler(locked) { touched++ }

    val youtube = s.title.source == YOUTUBE
    val toMini = youtube && store.platform.androidHost && !store.platform.isTv &&
        nav.stack.getOrNull(nav.stack.lastIndex - 1) is Screen.YouTubeWatch
    val canMinimize = canPipOnBack(toMini || (!youtube && store.platform.canFloat), store.platform.floating, player.ended,
        away || player.casting || castList || menu || upNext || locked || nav.sheet != null || error != null ||
            (!youtube && (!player.showing || (controls && player.playing))))
    fun backFromPlayer() {
        if (canMinimize) {
            controls = false
            if (toMini) {
                if (player.showing) (nav.stack.getOrNull(nav.stack.lastIndex - 1) as? Screen.YouTubeWatch)?.returnPosition = player.liveMs.coerceAtLeast(0)
                nav.pop()
                nav.minimizeWatch()
                return
            }
            if (store.platform.tryFloat()) return
        }
        nav.pop()
    }
    store.platform.BackHandler(canMinimize) { backFromPlayer() }

    LaunchedEffect(opens, player.showing, player.buffering, player.going, prefs.ytAuto) {
        if (!youtube || !player.showing || !prefs.ytAuto || !player.going || !player.buffering || player.casting) return@LaunchedEffect
        delay(6500)
        val list = streams ?: return@LaunchedEffect
        if (player.failure != null || error != null || !player.buffering || player.casting) return@LaunchedEffect
        val lower = lowerYouTubeQuality(list.links, attempt.stream) ?: return@LaunchedEffect
        start(list, Attempt(lower, attempt.software), youtubeResumeAt(player.showing, player.liveMs, lastAt))
    }

    // Presses add up, and the video moves once they stop: a jump for each would drop one download after another.
    var aim by remember { mutableLongStateOf(-1L) }
    val party = store.party
    // A guest who only follows is told so.
    fun mine(): Boolean { if (party.followsOnly) hint = tr("The host controls playback"); return !party.followsOnly }
    fun toggle() { if (mine()) player.toggle() }
    fun seek(ms: Long) { if (mine()) { player.seekTo(ms); party.seekBegan(ms / 1000.0) } }
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val inParty = remember { object : PartyPlayer {
        val went = LinkedHashMap<Int, Double>(); var wanted: Pair<PartyCut, Streams?>? = null
        fun film() = s.episodes.size == 1 && s.episodes[s.index].number == null
        override val media get() = store.partyMedia(s.title, s.episodes[s.index], film())
        override val local get() = PartyLocal((if (aim >= 0) aim else player.liveMs) / 1000.0, player.going && !player.ended, streams == null || !player.showing || error != null || player.buffering && player.going, aim >= 0 && player.going, player.ended, player.speed)
        override val foreground get() = life.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) || store.platform.playsUnseen
        override val cut get() = streams?.links?.getOrNull(attempt.stream)?.takeIf { player.showing && player.durationMs > 0 }?.let { PartyCut(it.name.take(80).trim(), kotlin.math.round(player.durationMs / 1000.0)) }
        override fun attempt(wanted: PartyCut): Boolean {
            val list = streams ?: return false; val now = cut ?: return false
            if (this.wanted != wanted to list) { this.wanted = wanted to list; went.clear() }
            went[attempt.stream] = now.length
            val left = list.links.indices.filter { it !in went }; val names = went.keys.map { list.links[it].name }.toSet()
            val next = left.firstOrNull { list.links[it].name.take(80).trim() == wanted.stream } ?: left.firstOrNull { list.links[it].name !in names } ?: left.firstOrNull()
            if (next != null && went.size <= 5) { start(list, Attempt(next, store.prefs.software), player.liveMs, true); return true }
            // None has it: the nearest of what there is.
            val best = went.minBy { kotlin.math.abs(it.value - wanted.length) }
            if (best.key != attempt.stream && kotlin.math.abs(now.length - wanted.length) - kotlin.math.abs(best.value - wanted.length) > 1) start(list, Attempt(best.key, store.prefs.software), player.liveMs, true)
            return false
        }
        override fun play(on: Boolean) { if (player.going != on) player.toggle() }
        override fun seek(seconds: Double) { aim = -1; val to = (seconds * 1000).toLong().let { if (player.durationMs > 0) it.coerceAtMost(player.durationMs) else it }; player.seekExactly(to); party.seekBegan(to / 1000.0) }
        override fun speed(to: Float) = player.changeSpeed(to)
        override fun open(m: PartyMedia): Boolean {
            if (m.movie || s.partial && s.episodes.size == 1 || normalTitle(s.title.name) != normalTitle(m.title)) return false
            val e = s.episodes.firstOrNull { token(it.data) == m.videoUrl } ?: partyEpisode(s.episodes, m) ?: return false
            party.openedFor(m, token(e.data)); go(s.episodes.indexOf(e)); return true
        }
    } }
    DisposableEffect(inParty) { party.attach(inParty); onDispose { party.detach(inParty) } }
    LaunchedEffect(player) { snapshotFlow { player.going to player.showing }.collect { (g, shown) -> if (shown) party.playingChanged(g) } }
    var partyOn by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(episode.data) { if (partyOn != null && partyOn != episode.data) party.mediaChanged(); partyOn = episode.data }
    // A seek with the controls away: the line of time alone, a moment, on no shade; where they are up, they stay.
    var glance by remember { mutableIntStateOf(0) }
    var glancing by remember { mutableStateOf(false) }
    var sliding by remember { mutableLongStateOf(-1L) }
    LaunchedEffect(glance) { if (glance > 0) { glancing = true; delay(1100); glancing = false } }
    fun seen() { if (controls) touched++ else glance++ }
    fun step(ms: Long) { if (player.durationMs > 0 && mine()) { aim = ((if (aim >= 0) aim else player.positionMs) + ms).coerceIn(0, player.durationMs); seen() } }
    // The small window over other apps: the video alone, with the system's own buttons.
    val small = store.platform.floating
    LaunchedEffect(attempt.software, player.showing) {
        if (attempt.software && !store.prefs.software && player.showing && !toldSoftware) { toldSoftware = true; store.notice = tr("Playing with software decoding: it uses more battery and can warm the device") }
    }
    LaunchedEffect(small) { if (small) { panel = null; quick = null; nav.party = null; controls = false; hint = null } }
    if (store.platform.canFloat) {
        LaunchedEffect(player) {
            snapshotFlow { val up = player.showing && error == null && !away; Floats(up && player.going && store.prefs.floatAway, player.going, player.ratio, !store.party.followsOnly, { toggle(); touched++ }, { step(it * prefs.step * 1000L) }) }
                .distinctUntilChanged { a, b -> a.auto == b.auto && a.going == b.going && a.ratio == b.ratio && a.mine == b.mine }.collect { store.platform.floats(it) }
        }
        DisposableEffect(Unit) { onDispose { store.platform.floats(null) } }
    }
    // Out of sight, window and all: nothing goes on unseen. The party goes on without this one until it is back.
    if (!desk) DisposableEffect(life) {
        val o = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP && !away && !store.platform.playsUnseen) player.pause() }
        life.addObserver(o); onDispose { life.removeObserver(o) }
    }

    // A step goes exactly that far: to the nearest picture that shows at once, where those are far apart, +10 s came back to where it was.
    LaunchedEffect(aim) { if (aim >= 0) { delay(350); player.seekExactly(aim); party.seekBegan(aim / 1000.0); aim = -1 } }
    LaunchedEffect(episode.data, attempt) { aim = -1 }
    val isFilm = s.episodes.size == 1 && episode.number == null
    // Joins the others, and the video goes on where it was with it chosen.
    fun add(o: Subtitle, how: String) {
        val got = streams ?: return
        val label = "${o.lang} ($how)"
        val with = got.copy(subtitles = listOf(o.copy(lang = label)) + got.subtitles.filter { it.url != o.url })
        streams = with; panel = null
        nav.subtitle = label
        start(with, attempt, player.positionMs, true)
    }
    fun take(x: Skip) { if (x.kind == SkipKind.Credits && s.index + 1 < s.episodes.size) finish() else if (mine()) { skipped = x; aim = -1; seek(x.toMs) } }
    // Kinds chosen to skip without asking: once each, as playing reaches it; one gone back into stays. Credits go on to the next episode only where it plays by itself. Not for those following a party's host.
    LaunchedEffect(skip, player.playing) {
        val x = skip ?: return@LaunchedEffect
        if (!player.playing || party.followsOnly || !skipsItself(x, player.positionMs, store.prefs.autoSkip, skipped)) return@LaunchedEffect
        skipped = x
        if (x.kind == SkipKind.Credits && hasNext && store.prefs.autoNext && !noNext) finish()
        else { aim = -1; seek(x.toMs); hint = when (x.kind) { SkipKind.Intro -> tr("Intro skipped"); SkipKind.Recap -> tr("Recap skipped"); SkipKind.Credits -> tr("Credits skipped") } }
    }
    // Its age rating and logo, for its start and a pause: the source's, else TMDB's by the ids it goes by.
    val rated by produceState<Pair<String?, String?>>(null to null, details) {
        val d = details ?: return@produceState
        value = d.rating to d.logo
        if (d.rating == null || d.logo == null) value = store.ratingOf(s.title, d, try { store.idsOf(s.title, d, isFilm) } catch (e: CancellationException) { throw e } catch (_: Throwable) { d.ids })
    }
    // The rating a moment as each episode starts; not where it came too late for its start.
    var ratedFor by remember { mutableStateOf<String?>(null) }
    var ratingUp by remember { mutableStateOf(false) }
    var showingAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(episode.data, player.showing) { if (player.showing) showingAt = store.platform.now() }
    LaunchedEffect(episode.data, player.showing, rated.first, prefs.startRating) {
        if (!prefs.startRating || !player.showing || rated.first == null || ratedFor == episode.data || store.platform.now() - showingAt > 20_000) return@LaunchedEffect
        ratedFor = episode.data
        try { delay(800); ratingUp = true; delay(5500) } finally { ratingUp = false }
    }
    // Paused a while, untouched: what it is, over the picture, in place of the controls. A touch, the mouse or a key brings them back.
    var resting by remember { mutableStateOf(false) }
    LaunchedEffect(player.playing, player.buffering, player.showing, player.ended, touched, glance, menu, error, locked, small, upNext, prefs.pauseDetails) {
        resting = false
        if (!prefs.pauseDetails || player.playing || player.buffering || !player.showing || player.ended || menu || error != null || locked || small || upNext) return@LaunchedEffect
        delay(5000); resting = true; controls = false; inBar = false
    }
    // The player's keys: from its focus, or from the window where a key found nothing focused (desktop, platform.loose).
    fun keys(e: KeyEvent): Boolean =
        if (menu || error != null || e.type != KeyEventType.KeyDown) false
        // Locked on a computer: L opens it, other keys only show its button (the system's own, with a modifier, still go through).
        else if (desk && e.key == Key.L && !e.isMetaPressed && !e.isCtrlPressed && !e.isAltPressed) { locked = !locked; touched++; true }
        else if (locked && desk) { if (e.isMetaPressed || e.isCtrlPressed || e.isAltPressed) false else { touched++; true } }
        else if (inBar) { if (e.key == Key.DirectionUp) { inBar = false; root.requestFocus(); true } else false }
        else if (desk && e.key == Key.F) { store.platform.toggleFull(); true }
        else if (desk && e.key == Key.M) { mute(); true }
        else if (desk && (e.key == Key.DirectionUp || e.key == Key.DirectionDown)) { louder(if (e.key == Key.DirectionUp) .05f else -.05f); true }
        else if (desk && e.key == Key.N) { if (hasNext && mine()) go(s.index + 1); true }
        else if (!player.showing && e.key != Key.DirectionDown && e.key != Key.Menu) false else when (e.key) {
            Key.DirectionLeft, Key.MediaRewind -> { step(-prefs.step * 1000L); true }
            Key.DirectionRight, Key.MediaFastForward -> { step(prefs.step * 1000L); true }
            Key.DirectionCenter, Key.Enter -> {
                val x = skip
                if (upNext) finish() else if (x != null && !controls) take(x) else { toggle(); touched++ }
                true
            }
            Key.Spacebar, Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause -> { toggle(); touched++; true }
            Key.MediaNext -> { if (hasNext && mine()) go(s.index + 1); true }
            Key.DirectionDown -> { if (!player.showing) panel = Panel.Quality else { touched++; controls = true; inBar = true }; true }
            Key.Menu -> { panel = lastPanel; true }
            Key.DirectionUp -> { touched++; true }
            else -> false
        }
    if (desk) {
        val now by rememberUpdatedState<(KeyEvent) -> Boolean>(::keys)
        DisposableEffect(Unit) {
            val fallback: (KeyEvent) -> Boolean = { e -> now(e).also { if (it) runCatching { root.requestFocus() } } }
            store.platform.loose = fallback; onDispose { if (store.platform.loose === fallback) store.platform.loose = null }
        }
    }
    // While it opens, the wheel and a finger go through the streams being tried, not the sound or the light (as two people asked).
    val openingNow by rememberUpdatedState(error == null && (streams == null || !player.showing))
    Box(
        // Black beside a picture that doesn't fill the screen: the window has no ground of its own.
        Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent { e ->
            // Resting: a key only wakes it, but for those that play (and go on as they would), Back, and a seek (it goes on, the line of time alone).
            if (resting && e.type == KeyEventType.KeyDown && e.key in setOf(Key.DirectionLeft, Key.DirectionRight, Key.MediaRewind, Key.MediaFastForward) && !inBar && !locked) resting = false
            else if (resting && e.type == KeyEventType.KeyDown && e.key !in setOf(Key.Back, Key.Spacebar, Key.MediaPlayPause, Key.MediaPlay, Key.DirectionCenter, Key.Enter)) { resting = false; touched++; return@onPreviewKeyEvent true }
            if (e.type == KeyEventType.KeyDown) party.touched(); if (inBar && !menu && e.type == KeyEventType.KeyDown && e.key != Key.Back) touched++
            // A computer's space plays and pauses, whatever button a click left the focus on (it would press that one).
            if (desk && e.key == Key.Spacebar && e.type == KeyEventType.KeyDown && !menu && error == null && !locked && player.showing) { toggle(); touched++; true } else false }.focusRequester(root).onKeyEvent { keys(it) }
        .focusable().pointerInput(prefs.doubleTap, prefs.holdFast, locked) {
            detectTapGestures(
                onDoubleTap = if (desk && locked) null else if (desk) { _ -> if (small) store.platform.unfloat() else store.platform.toggleFull() } else if (!store.prefs.doubleTap || locked) null else { o -> val by = (if (o.x < size.width / 2) -1L else 1L) * store.prefs.step; step(by * 1000); if (player.durationMs > 0) hint = if (by < 0) "$by s" else "+$by s" },
                // Held for twice the speed: a finger, or a television's mouse (its only presses here: a remote's are keys).
                onLongPress = if (!store.prefs.holdFast || locked || !(store.platform.hasTouch || store.platform.isTv)) null else { _ -> if (player.playing && !store.party.active) { fast = true; player.changeSpeed(2f) } },
                onPress = { val before = player.speed; tryAwaitRelease(); if (fast) { fast = false; player.changeSpeed(before) } },
            ) { if (panel != null) panel = null else if (desk && locked) touched++ else if (desk) { if (player.showing) { toggle(); touched++ } } else if (controls) controls = false else touched++ }
        }.then(store.platform.pointer(desk && !small && !controls && !menu && nav.party == null && player.showing)).then(if (!desk && !store.platform.isTv) Modifier else Modifier.pointerInput(Unit) {
            // On a computer a mouse moving keeps the controls up; on a television it lies anywhere (a bed), so only its click shows and hides them. Its wheel is the sound on both, but not while a menu is open (that wheel scrolls it): the panels are read as they are now, as this listens as long as the player is open.
            // A move counts where the mouse did move: the window sends one of its own when what is under a still mouse changes (the line of time of a seek appearing).
            var was: Offset? = null
            awaitPointerEventScope { while (true) { val e = awaitPointerEvent(); if (!desk && e.changes.none { it.type == androidx.compose.ui.input.pointer.PointerType.Mouse }) continue; when (e.type) {
                androidx.compose.ui.input.pointer.PointerEventType.Move -> if (desk) { val at = e.changes.firstOrNull()?.position; if (at != was) { was = at; touched++ } }
                androidx.compose.ui.input.pointer.PointerEventType.Scroll -> { val y = e.changes.firstOrNull()?.scrollDelta?.y ?: 0f; if (panel == null && quick == null && nav.party == null && !locked && !openingNow && y != 0f) louder(if (y < 0) .05f else -.05f) }
            } } }
        }).then(if (!desk || !small) Modifier else Modifier.pointerInput(Unit) {
            // The small window over the others is moved by any part of it, as such windows are.
            detectDragGestures(onDragStart = { store.platform.dragWindow(true) }) { c, _ -> c.consume(); store.platform.dragWindow(false) }
        }).then(if (!store.platform.hasTouch || locked) Modifier else Modifier.pointerInput(Unit) {
            // A phone: up and down for light (left) and sound (right), sideways to seek.
            // Which it is waits for the finger to have gone a little way (the first step alone can lean either way, and a swipe for the light then seeked):
            // sideways only when plainly sideways, the steps until then counted in.
            var mode = 0; var from = 0L; var to = 0L; var left = false; var moved = Offset.Zero
            detectDragGestures({ mode = if (openingNow || it.y < 36.dp.toPx() || it.y > size.height - 36.dp.toPx()) -1 else 0; left = it.x < size.width / 2; from = player.positionMs; to = from; moved = Offset.Zero }, { if (mode == 2 && store.prefs.swipeSeek && player.showing) { seek(to); seen() }; sliding = -1; hint = null }, { sliding = -1 }) { _, step ->
                var by = step
                if (mode == 0) { moved += step; if (moved.getDistance() < 16.dp.toPx()) return@detectDragGestures; mode = if (abs(moved.x) > 2 * abs(moved.y)) 2 else 1; by = moved }
                val q = store.prefs
                if (mode == 1) { val k = -by.y / size.height; when (if (left) q.leftSwipe else q.rightSwipe) {
                    Swipe.Brightness -> hint = tr("Brightness {1}%", (store.platform.nudgeBrightness(k) * 100).toInt())
                    Swipe.Volume -> hint = tr("Volume {1}%", (store.platform.nudgeVolume(k) * 100).toInt())
                    Swipe.None -> {}
                } }
                else if (mode == 2 && q.swipeSeek && player.durationMs > 0) { to = (to + (by.x / size.width * 120_000).toLong()).coerceIn(0, player.durationMs); sliding = to; if (!controls) glance++; hint = "${clock(to)}   ${if (to < from) "−" else "+"}${clock(abs(to - from))}" }
            }
        }),
    ) {
        store.platform.Video(player.local, Modifier.fillMaxSize())
        player.remote?.let { CastShown(it, s.art ?: details?.background) }
        val castButton: (() -> Unit)? = if (caster != null && !small && player.ready && (player.casting || caster.targets.isNotEmpty())) { {
            touched++
            if (player.casting) player.stopCasting() else if (caster.picksItself) player.cast(caster, Caster.anywhere, castAbout()) else castList = true
        } } else null
        val fitNext: () -> Unit = { val f = Fit.entries[(store.prefs.fit.ordinal + 1) % Fit.entries.size]; store.setPrefs { it.copy(fit = f) }; hint = f.label; touched++ }
        androidx.compose.animation.AnimatedVisibility(resting && !small && !menu, Modifier.matchParentSize(), enter = androidx.compose.animation.fadeIn(tween(700)), exit = androidx.compose.animation.fadeOut(tween(250))) {
            Resting(s.title, episode, details, rated, store.looks(s.title)?.of(episode), isFilm)
        }
        // Nothing is composed over the video while it plays, so it can go straight to the screen.
        if (small) { if (desk) SmallControls(player, onToggle = { toggle() }, onBack = { store.platform.unfloat() }, onClose = { store.platform.unfloat(); nav.pop() }) } else if (locked) { if (controls) Box(Modifier.align(Alignment.TopCenter).padding(top = store.platform.topBar).safeDrawingPadding().padding(top = 24.dp).pressable(24.dp) { locked = false; touched++ }.background(Color(0xE6101216), RoundedCornerShape(24.dp)).height(48.dp).padding(horizontal = 20.dp), Alignment.Center) { Row(Modifier, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Icon(PlayerIcons.unlock, 18.dp, Color.White); Txt(tr("Unlock"), type.label.copy(color = Color.White)) } } }
        else if ((store.platform.hasTouch || desk) && player.showing && controls && (!menu || (quick != null && panel == null)) && error == null) TouchControls(
            s.title, episode, player, { if (aim >= 0) aim else player.positionMs }, skips, s.index > 0, hasNext, prefs.step,
            onBack = { if (youtube) backFromPlayer() else nav.pop() }, onSeek = { aim = -1; seek(it); touched++ }, onStep = { step(it) }, onToggle = { toggle(); touched++ }, onTurn = { if (mine()) go(s.index + it) }, onHold = { touched++ },
            onParty = { nav.partyPlay = null; nav.party = it }, onFloat = { controls = false; store.platform.float() }, onRotate = { held = true; way = if (way == Way.Wide) Way.Tall else Way.Wide; touched++ }, onLock = { locked = true; touched++ }, desk = desk, statsOn = showStats, onStats = toggleStats, onQuick = { quick = it }, onFit = fitNext, episodes = s.episodes.size > 1, onCast = castButton, casting = player.casting,
        ) { panel = it; lastPanel = it }
        else if (!store.platform.hasTouch && !desk && player.showing && (controls || menu || error != null)) Controls(
            s.title, episode, player, { if (aim >= 0) aim else player.positionMs }, skips, s.index > 0, hasNext, bar, { if (it) inBar = true }, onSeek = { aim = -1; seek(it); touched++ }, onToggle = { toggle(); touched++ }, onTurn = { if (mine()) go(s.index + it) }, onParty = { nav.partyPlay = null; nav.party = it },
            statsOn = showStats, onStats = toggleStats, episodes = s.episodes.size > 1, onFit = fitNext,
        ) { panel = it; lastPanel = it }
        if (glancing && !controls && !menu && !locked && !small && !resting && player.showing && error == null) SeekGlance(player, { if (sliding >= 0) sliding else if (aim >= 0) aim else player.positionMs }, skips)
        LaunchedEffect(inBar, controls) { if (inBar && controls) bar.take() }
        val opening = error == null && (streams == null || !player.showing)
        // The person waits on what the sources find: only now may a site's check that wants a person be shown to them.
        if (opening) DisposableEffect(Unit) { store.platform.personWaits(true); onDispose { store.platform.personWaits(false) } }
        // The small window (the next episode coming, say): the dots alone, not the page made for a whole screen.
        if (opening && small) Busy(Modifier.align(Alignment.Center)) else if (opening) Opening(s, episode, streams, reach, attempt, tried, menu, away, looking || waitingLate != null, player, s.art ?: details?.background, store.found(s.title)?.imdb ?: details?.ids?.get("imdb"),
            // With a mouse or a touch, any of them is played at once; a television chooses below.
            if (store.platform.hasTouch || desk) { i -> if (i != attempt.stream) { error = null; tried.clear(); streams?.let { start(it, Attempt(i, false), maxOf(player.positionMs, lastAt), true) } } } else null) else if (error == null && player.buffering) Busy(Modifier.align(Alignment.Center))
        if ((store.platform.hasTouch || desk) && (opening || error != null) && !menu && !small) Box(Modifier.align(Alignment.TopStart).padding(top = store.platform.topBar).safeDrawingPadding().padding(start = 16.dp, top = 12.dp, end = 12.dp, bottom = 12.dp).pressable(25.dp) { if (youtube) backFromPlayer() else nav.pop() }.background(Color(0x80101216), RoundedCornerShape(25.dp)).size(50.dp), Alignment.Center) { Icon(PlayerIcons.back, 24.dp, Color.White) }
        if (showStats && !small && !opening && error == null && !menu) {
            val seen = if (desk) Seen.Desk else if (store.platform.isTv || !store.platform.hasTouch) Seen.Tv else Seen.Phone
            // Below the top bar on a phone and a computer, where it doesn't move as the controls come and go; a television's top corner.
            val at = if (seen == Seen.Tv) Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(top = 32.dp, end = 40.dp)
                else Modifier.align(Alignment.TopStart).padding(top = store.platform.topBar).safeDrawingPadding().padding(start = 16.dp, top = 70.dp)
            TorrentCard(torrentStats, player.buffering, seen, small = statsSmall, modifier = at)
        }
        androidx.compose.animation.AnimatedVisibility(ratingUp && !small && error == null, Modifier.align(Alignment.TopStart).padding(top = store.platform.topBar).safeDrawingPadding().padding(start = if (LocalWide.current) 48.dp else 24.dp, top = 84.dp),
            enter = androidx.compose.animation.fadeIn(tween(400)) + androidx.compose.animation.slideInHorizontally(tween(400)) { -it / 4 }, exit = androidx.compose.animation.fadeOut(tween(400))) {
            rated.first?.let { RatingMark(it) }
        }
        if (fast) Txt("2x", type.row.copy(color = Color.White), Modifier.align(Alignment.TopCenter).padding(top = 60.dp).background(Color(0xCC000000), RoundedCornerShape(16.dp)).padding(horizontal = 18.dp, vertical = 10.dp))
        if (!menu && !opening && error == null && !locked && !small) {
            val lift = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 40.dp, bottom = if (store.platform.hasTouch || desk) (if (controls) 104.dp else 40.dp) else if (controls) 190.dp else 56.dp)
            val x = skip
            if (upNext) UpNext(s.episodes[s.index + 1], details, countdown, lift, ::finish) { noNext = true }
            else if (x != null) Row(lift.pressable(24.dp) { take(x) }.background(Ink.ivory, RoundedCornerShape(24.dp)).height(46.dp).padding(horizontal = 20.dp), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
                val on = x.kind == SkipKind.Credits && hasNext
                Icon(if (on) Icons.next else Icons.ahead, 18.dp, Ink.base); Txt(if (on) tr("Next") else x.kind.label, type.label.copy(color = Ink.base))
            }
            // Marking skip times: its start, then its end, pressed on the video as it plays; then the panel to send it. × stops.
            s.marked?.takeIf { it.episode == episode.data && store.prefs.sendSkips }?.let { m ->
                Row(Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(start = 40.dp, bottom = if (store.platform.hasTouch || desk) (if (controls) 104.dp else 40.dp) else if (controls) 190.dp else 56.dp)
                    .background(Color(0xCC000000), RoundedCornerShape(24.dp)).padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Txt(m.kind.part() + "  " + (if (m.from >= 0) clock(m.from) else "…") + " – " + (if (m.to >= 0) clock(m.to) else "…"), type.label.copy(color = Color.White))
                    if (m.from < 0 || m.to < 0) Button(if (m.from < 0) tr("It starts here") else tr("It ends here"), null, Look.Primary) {
                        val at = player.positionMs; s.marked = if (m.from < 0) m.copy(from = at) else m.copy(to = at)
                    } else Button(tr("Send skip times"), Icons.forward, Look.Primary) { panel = Panel.More }
                    Box(Modifier.pressable(18.dp) { s.marked = null }.size(36.dp), Alignment.Center) { Icon(Icons.close, 18.dp, Color.White) }
                }
            }
        }
        if (!small) PartyOverlay(nav.party != null)
        hint?.takeIf { !small }?.let { Txt(it, type.row, Modifier.align(Alignment.TopCenter).padding(top = 60.dp).background(Color(0xCC000000), RoundedCornerShape(16.dp)).padding(horizontal = 18.dp, vertical = 10.dp)) }
        error?.takeIf { !small }?.let { why ->
            val again = remember { FocusRequester() }
            if (!menu) LaunchedEffect(Unit) { again.take() }
            Column(Modifier.align(Alignment.Center).background(Ink.base, RoundedCornerShape(18.dp)).padding(26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Txt(why, type.row, Modifier.widthIn(max = 460.dp), 3)
                Row(Modifier.padding(top = 20.dp), Arrangement.spacedBy(12.dp)) {
                    Button(tr("Try again"), null, Look.Primary, Modifier.focusRequester(again)) { lastAt = maxOf(lastAt, player.positionMs); refresh++ }
                    CheckButton { lastAt = maxOf(lastAt, player.positionMs); refresh++ }
                    Button(tr("Streams and episodes")) { panel = Panel.Quality }
                }
            }
        }
        var lastQuick by remember { mutableStateOf(Quick.Volume) }
        quick?.let { lastQuick = it }
        androidx.compose.animation.AnimatedVisibility(quick != null && !small, Modifier.matchParentSize(), enter = androidx.compose.animation.fadeIn(tween(180)) + androidx.compose.animation.slideInVertically(tween(220)) { it / 8 }, exit = androidx.compose.animation.fadeOut(tween(150)) + androidx.compose.animation.slideOutVertically(tween(150)) { it / 8 }) {
            QuickPanel(lastQuick, player) { quick = null; touched++ }
        }
        if (castList && caster != null) CastList(caster.targets, { castList = false }) { t -> castList = false; player.cast(caster, t, castAbout()) }
        Slides(panel) { tab, slide ->
            PlayerPanel(
                tab, { panel = it; lastPanel = it }, s, player, looking || gathering != null, stage < 2, streams, pick, attempt.software, delayMs, store.found(s.title) ?: details?.ids?.get("imdb")?.let { Match(it, "", null, isFilm) }, isFilm,
                PanelActions(
                    onSubtitle = { t -> chosenSubtitle = true; player.selectSubtitle(t?.id); nav.subtitle = t?.label ?: "" },
                    onOnline = { add(it, "online") },
                    onFile = { if (!store.platform.pickSubtitle { f -> add(f, "file") }) store.notice = tr("This device has nothing to choose a file with") },
                    onAudio = { t -> chosenAudio = true; player.selectAudio(t.id); store.setPrefs { it.copy(audio = t.label) } },
                    onDelay = { delayMs = it.coerceIn(-30_000, 30_000); player.delaySubtitles(delayMs) },
                    onAuto = {
                        store.setPrefs { it.copy(ytAuto = true) }
                        panel = null
                        streams?.let { list ->
                            val preferred = youTubeOrder(list.links, store.prefs.youtubeLimit(store.platform.mobileData)).firstOrNull()
                            val index = list.links.indexOfFirst { it == preferred }
                            if (index >= 0 && index != pick) {
                                tried.clear()
                                start(list, Attempt(index, attempt.software), player.liveMs.coerceAtLeast(0))
                            }
                        }
                    },
                    onStream = { i -> if (s.title.source == YOUTUBE) streams?.links?.getOrNull(i)?.quality?.takeIf { it in 100..4400 }?.let { q -> store.setPrefs { it.copy(ytQuality = q, ytAuto = false) } }
                        val at = player.positionMs; error = null; panel = null; tried.clear(); gathering?.cancel(); streams?.let { start(it, Attempt(i, false), at, true) } },
                    onSoftware = { val at = player.positionMs; error = null; panel = null; tried.clear(); streams?.let { start(it, Attempt(pick, !attempt.software), at, true) } },
                    onEpisode = { if (mine()) go(it) },
                    onElsewhere = { streams?.links?.getOrNull(pick)?.let { l -> player.pause(); if (!store.platform.playElsewhere(l, streams?.subtitles.orEmpty(), s.title.name, player.positionMs, null) { at, of -> if (at > 0 && of > 0) player.seekTo(at) }) store.notice = tr("There is no other player here") } },
                    onMore = { scope.launch { if (!lookElsewhere()) store.notice = tr("Nothing else was found") } },
                    onFloat = { panel = null; controls = false; store.platform.float() },
                    onSkipSent = { x -> found = found.filter { it.kind != x.kind } + x },
                ), panel(380.dp, .62f).then(slide),
            )
        }
    }
}

@Composable
private fun UpNext(e: Episode, d: Details?, left: Int, modifier: Modifier, onPlay: () -> Unit, onHide: () -> Unit) {
    val type = LocalType.current
    Column(modifier.width(300.dp).background(Ink.base, RoundedCornerShape(18.dp)).padding(18.dp)) {
        Txt(tr("Next in {1} s", left), type.small.copy(color = Ink.pandan))
        Txt(e.full(), type.row, Modifier.padding(top = 4.dp, bottom = 14.dp), 2)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Button(tr("Play now"), Icons.play, Look.Primary, onClick = onPlay); Button(tr("Hide"), onClick = onHide) }
    }
}

/** Paused a while: what is playing, on a shade from the left. A show's logo where it has one, else its name; the episode and what happens in it. */
@Composable
private fun Resting(t: Title, e: Episode, d: Details?, rated: Pair<String?, String?>, look: EpisodeLook?, film: Boolean) {
    val type = LocalType.current; val wide = LocalWide.current
    val dark = remember { androidx.compose.ui.graphics.Shadow(Color(0xCC000000), Offset(0f, 1f), 8f) }
    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color(0xE6000000), .5f to Color(0x99000000), 1f to Color(0x26000000)))) {
        Column(Modifier.align(Alignment.CenterStart).safeDrawingPadding().padding(start = if (wide) 72.dp else 32.dp, end = 32.dp).widthIn(max = if (wide) 640.dp else 480.dp)) {
            Txt(tr("You're watching"), type.label.copy(color = Color.White.copy(alpha = .75f), shadow = dark))
            val logo = rated.second
            var noLogo by remember(logo) { mutableStateOf(logo == null) }
            if (!noLogo) coil3.compose.AsyncImage(logo, t.name, Modifier.padding(top = 16.dp).height(if (wide) 88.dp else 60.dp).widthIn(max = if (wide) 380.dp else 260.dp),
                alignment = Alignment.CenterStart, contentScale = androidx.compose.ui.layout.ContentScale.Fit, onError = { noLogo = true })
            else Txt(t.name, (if (wide) type.hero else type.title).copy(color = Color.White, shadow = dark), Modifier.padding(top = 12.dp), 2)
            if (film) Meta(d?.title ?: t, d?.minutes, Modifier.padding(top = 18.dp), rated.first)
            else {
                place(e.season, e.number)?.let { Txt(it, type.label.copy(color = Color.White.copy(alpha = .85f), shadow = dark), Modifier.padding(top = 20.dp)) }
                (ownTitle(e.name, e.number) ?: look?.name)?.takeIf { it != t.name }?.let { Txt(it, (if (wide) type.title else type.row).copy(color = Color.White, shadow = dark), Modifier.padding(top = 6.dp), 2) }
            }
            // An episode's own story, else TMDB's for it, else the show's: most Asian dramas' episodes have none of their own.
            listOfNotNull(if (film) null else e.plot, if (film) null else look?.plot, d?.plot).firstOrNull { it.isNotBlank() }?.let { Txt(it, type.body.copy(color = Color.White.copy(alpha = .85f), shadow = dark), Modifier.padding(top = 12.dp), if (wide) 4 else 3) }
        }
    }
}

/** Its age rating as it starts, top left: a mark of the accent's colour beside it. */
@Composable
private fun RatingMark(rating: String) {
    val type = LocalType.current
    val dark = remember { androidx.compose.ui.graphics.Shadow(Color(0xCC000000), Offset(0f, 1f), 8f) }
    Row(Modifier.height(IntrinsicSize.Min)) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(Ink.pandan, RoundedCornerShape(2.dp)))
        Column(Modifier.padding(start = 12.dp)) {
            Txt(tr("Age rating"), type.small.copy(color = Color.White.copy(alpha = .8f), shadow = dark))
            Txt(rating, type.title.copy(color = Color.White, shadow = dark))
        }
    }
}

/** Before the picture: the title's own art from edge to edge, and each stream with what is known of it (or the art alone, [Prefs.openingStreams]). Covers the video until it shows. */
@Composable
private fun Opening(s: Screen.Play, e: Episode, streams: Streams?, reach: MutableMap<Int, Reach>, attempt: Attempt, tried: Set<Attempt>, menu: Boolean, away: Boolean, looking: Boolean, player: Player, art: String?, imdb: String?, onPick: ((Int) -> Unit)? = null) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    // A wide picture: the source's own, else the one known by the title's id; the poster where there is neither.
    val poster = s.title.poster
    val known = imdb?.takeIf { it.startsWith("tt") }?.let { "https://images.metahub.space/background/medium/$it/img" }
    val first = remember { art ?: known ?: poster }
    val light = rememberAmbient { first?.let { Light(s.title, it, wide = true, full = true, or = if (first == known) poster ?: known else null) } }
    val source = s.title.source.substringAfter('/')
    val links = streams?.links.orEmpty()
    // The one that opens tells by itself, as its playlist or first bytes come; it is asked too, first, and the others meanwhile, three
    // at a time. Its server answering says only that it is there: until bytes come it is still being checked.
    val answered by remember(attempt) { derivedStateOf { player.durationMs > 0 || player.bufferedMs > 0 } }
    LaunchedEffect(streams) {
        // YouTube links here are alternate qualities. Don't probe up to nine URLs during cellular startup.
        if (links.size < 2 || away || (s.title.source == YOUTUBE && store.platform.mobileData)) return@LaunchedEffect
        delay(150)
        val turn = kotlinx.coroutines.sync.Semaphore(3)
        for (i in links.indices.filter { !links[it].torrent }.sortedBy { if (it == attempt.stream) 0 else 1 }.take(9)) launch { turn.withPermit { reach[i] = Reach.Asking; reach[i] = store.platform.reach(links[i]) } }
    }
    val rows = if (wide) 4 else 5
    val dark = remember { androidx.compose.ui.graphics.Shadow(Color(0xCC000000), Offset(0f, 1f), 8f) }
    Box(Modifier.fillMaxSize().ground().ambient(light)) {
        // Only the picture, as the person chose (Settings → Player): the dots low down say it is still coming.
        if (!store.prefs.openingStreams || s.title.source == YOUTUBE) { Busy(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 32.dp), width = 36.dp, blob = 36.dp); return@Box }
        // The words end at the middle and the streams start there: nothing moves as they come.
        Column(Modifier.align(Alignment.Center).fillMaxHeight().widthIn(max = 620.dp).fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.weight(1f), Arrangement.Bottom, Alignment.CenterHorizontally) {
            Busy(Modifier.padding(bottom = 22.dp), width = 44.dp, blob = 44.dp)
            Txt(s.title.name, type.title.copy(textAlign = TextAlign.Center, shadow = dark), maxLines = 2)
            if (s.episodes.size > 1 || e.number != null) Txt(e.full(), type.label.copy(color = Ink.ivory.copy(alpha = .9f), textAlign = TextAlign.Center, shadow = dark), Modifier.padding(top = 6.dp))
            Txt(
                when {
                    away -> tr("Playing in another app")
                    store.torrents.doing != null -> store.torrents.doing!!
                    looking -> store.asking ?: store.lateAsking ?: tr("Its own didn't play. Looking in other sources")
                    streams == null && store.source(s.title.source)?.addon != null -> tr("Asking your stream add-ons and CloudStream plugins")
                    streams == null -> store.asking ?: tr("Asking {1} for streams", source)
                    attempt.software -> tr("Switching to software decoding")
                    tried.isNotEmpty() -> tr("That one didn't play. Trying the next")
                    links.size == 1 -> tr("Opening the stream")
                    else -> tr("Opening the best of {1} streams", links.size)
                }, type.small.copy(color = Ink.ivory.copy(alpha = .9f), textAlign = TextAlign.Center, shadow = dark), Modifier.padding(top = 10.dp),
            )
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            // As many as fit are seen, the one opening with the one before it at the top; the wheel or a finger goes through the rest.
            // A little room around them, so the ring of the one under the mouse shows whole.
            val list = rememberLazyListState((attempt.stream - 1).coerceAtLeast(0))
            // The next one tried is brought into sight when it isn't wholly there (scrolled away, or the last one cut).
            LaunchedEffect(attempt.stream) {
                val info = list.layoutInfo; val it = info.visibleItemsInfo.firstOrNull { it.index == attempt.stream }
                if (it == null || it.offset < 0 || it.offset + it.size > info.viewportEndOffset) list.animateScrollToItem((attempt.stream - 1).coerceAtLeast(0))
            }
            LazyColumn(Modifier.padding(top = 18.dp).heightIn(max = (42 * rows + 6 * (rows - 1) + 8).dp), list, PaddingValues(4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(links.size) { i -> StreamLine(links[i], i == attempt.stream, i != attempt.stream && tried.any { it.stream == i }, if (i == attempt.stream) (if (answered) Reach.Yes else reach[i]?.takeIf { it != Reach.Yes } ?: Reach.Asking) else reach[i], onPick?.let { p -> { p(i) } }) }
            }
            Txt(if (links.size > 1 && !menu) listOfNotNull(tr("{1} of {2}", attempt.stream + 1, links.size), if (store.platform.isTv) tr("Press down to choose") else null).joinToString("  ·  ") else "", type.small.copy(color = Ink.ivory.copy(alpha = .6f)), Modifier.padding(top = 8.dp))
            }
        }
    }
}

@Composable
private fun StreamLine(l: Stream, on: Boolean, gone: Boolean, reach: Reach?, onClick: (() -> Unit)? = null) {
    val type = LocalType.current
    val ink = if (on) Ink.ivory else Ink.ivory.copy(alpha = if (gone) .45f else .7f)
    Row(
        Modifier.fillMaxWidth().height(42.dp).then(if (onClick != null) Modifier.pressable(12.dp, onClick = onClick) else Modifier).background(if (on) Color(0xE6222530) else Color(0xB3101216), RoundedCornerShape(12.dp)).padding(horizontal = 16.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        Txt(l.name, type.label.copy(color = ink), Modifier.weight(1f))
        if (l.quality > 0 && !l.name.contains("${l.quality}p", true)) Txt("${l.quality}p", type.small.copy(color = ink))
        // Whether its server answers, then what is being done with it.
        Row(Modifier.width(104.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            if (reach != null && !gone) {
                val tint = when (reach) { Reach.Yes -> Ink.pandan; Reach.Asking -> Ink.mute; else -> Ink.chili }
                if (reach == Reach.Yes) Icon(Icons.check, 13.dp, tint)
                Txt(reach.label, type.small.copy(color = tint))
            }
        }
        Txt(if (on) tr("Opening") else if (gone) tr("Didn't play") else "", type.small.copy(color = if (gone) Ink.chili else Ink.ivory, textAlign = TextAlign.End), Modifier.width(76.dp))
    }
}

@Composable
private fun BoxScope.Controls(
    title: Title, e: Episode, player: Player, at: () -> Long, skips: List<Skip>, hasPrevious: Boolean, hasNext: Boolean, bar: FocusRequester, onBar: (Boolean) -> Unit,
    onSeek: (Long) -> Unit, onToggle: () -> Unit, onTurn: (Int) -> Unit, onParty: (PartyView) -> Unit, statsOn: Boolean = false, onStats: (() -> Unit)? = null, episodes: Boolean, onFit: () -> Unit, onPanel: (Panel) -> Unit,
) {
    val type = LocalType.current; val wide = LocalWide.current
    Box(Modifier.fillMaxWidth().height(250.dp).align(Alignment.BottomCenter).background(remember { Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))) }))
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(horizontal = if (wide) 40.dp else 18.dp, vertical = 22.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), Arrangement.SpaceBetween, Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Txt(title.name, type.title)
                if (e.number != null) Txt(e.full(), type.label.copy(color = Ink.ivory.copy(alpha = .75f)), Modifier.padding(top = 4.dp))
            }
            if (player.height > 0 && LocalStore.current.prefs.sizeMark) Txt("${player.height}p", type.small.copy(color = Ink.pandan))
        }
        Timeline(player, at, skips, onSeek = onSeek)
        // Seeking stays with left and right until a remote comes down here.
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, start = 4.dp, end = 4.dp, bottom = 4.dp).onFocusChanged { if (it.hasFocus) onBar(true) }.focusGroup(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Group { Key(if (player.playing) PlayerIcons.pause else PlayerIcons.play, Modifier.focusRequester(bar), onClick = onToggle) }
            if (LocalStore.current.prefs.turnButtons && (hasPrevious || hasNext)) Group {
                if (hasPrevious) Key(PlayerIcons.previous) { onTurn(-1) }
                if (hasNext) Key(PlayerIcons.next) { onTurn(1) }
            }
            Clock(player, at)
            Spacer(Modifier.weight(1f))
            Group { Key(PlayerIcons.people) { onParty(PartyView.Room) }; if (LocalStore.current.party.active) Key(PlayerIcons.chat) { onParty(PartyView.Chat) } }
            if (onStats != null) Group { Key(PlayerIcons.info, tint = if (statsOn) Ink.pandan else Ink.ivory, onClick = onStats) }
            // Each thing to choose by its name, as the phone has them.
            ChoiceBar(episodes, onFit, onPanel)
        }
    }
    if (!player.playing && !player.buffering) Icon(PlayerIcons.pause, 60.dp, modifier = Modifier.align(Alignment.Center))
}

/** For fingers: the way out on top, playing in the middle, the line of time below. */
@Composable
private fun BoxScope.TouchControls(
    title: Title, e: Episode, player: Player, at: () -> Long, skips: List<Skip>, hasPrevious: Boolean, hasNext: Boolean, step: Int, onBack: () -> Unit, onSeek: (Long) -> Unit, onStep: (Long) -> Unit, onToggle: () -> Unit, onTurn: (Int) -> Unit, onHold: () -> Unit,
    onParty: (PartyView) -> Unit, onFloat: () -> Unit, onRotate: () -> Unit, onLock: () -> Unit, desk: Boolean, statsOn: Boolean, onStats: (() -> Unit)?, onQuick: (Quick) -> Unit, onFit: () -> Unit, episodes: Boolean, onCast: (() -> Unit)?, casting: Boolean, onPanel: (Panel) -> Unit,
) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    Box(Modifier.matchParentSize().background(remember { Brush.verticalGradient(0f to Color(0xB3000000), .3f to Color(0x40000000), .7f to Color(0x40000000), 1f to Color(0xD9000000)) }))
    @Composable fun Round(icon: androidx.compose.ui.graphics.vector.ImageVector, tip: String, size: Int = 42, onClick: () -> Unit) = PlayerKey(icon, tip, size, onClick = onClick)
    var held by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(held) { if (held != null) { delay(700); held = null } }
    Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(top = LocalStore.current.platform.topBar).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).padding(horizontal = 10.dp, vertical = 8.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
        // Larger than the others, and off the edge where the phone's own back swipe is: it was hard to press lying down.
        Box(Modifier.padding(start = 4.dp)) { Round(PlayerIcons.back, tr("Back"), 50, onClick = onBack) }
        Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
            Txt(title.name, type.row.copy(color = Color.White))
            val under = listOfNotNull(if (e.number != null) e.full() else null, if (wide && player.height > 0 && store.prefs.sizeMark) "${player.height}p" else null).joinToString("  ·  ")
            if (under.isNotEmpty()) Txt(under, type.small.copy(color = Color(0xCCFFFFFF)), Modifier.padding(top = 1.dp))
        }
        if (onCast != null) PlayerKey(if (casting) PlayerIcons.casting else PlayerIcons.cast, if (casting) tr("Stop casting") else tr("Cast to a TV"), 42, if (casting) Ink.pandan else Color.White, onClick = onCast)
        Round(PlayerIcons.people, tr("Watch party")) { onParty(PartyView.Room) }
        if (store.party.active) Round(PlayerIcons.chat, tr("Chat")) { onParty(PartyView.Chat) }
        if (store.platform.canFloat && (wide || !store.party.active)) Round(PlayerIcons.float, tr("Picture in picture"), onClick = onFloat)
        if (!desk) Round(PlayerIcons.turn, tr("Turn the screen"), onClick = onRotate)
        Round(PlayerIcons.lock, tr("Lock"), onClick = onLock)
    }
    // With a mouse they are in the bar below, as players on a computer have them; the picture stays clear but for a paused one's sign.
    if (desk) { if (!player.playing && !player.buffering) Box(Modifier.align(Alignment.Center).background(Color(0x66000000), androidx.compose.foundation.shape.CircleShape).size(72.dp), Alignment.Center) { Icon(PlayerIcons.play, 40.dp, Color.White) } }
    else Row(Modifier.align(Alignment.Center), Arrangement.spacedBy(if (wide) 30.dp else 10.dp), Alignment.CenterVertically) {
        val turns = store.prefs.turnButtons
        if (turns) Box(Modifier.alpha(if (hasPrevious) 1f else .25f)) { Round(PlayerIcons.previous, tr("Previous episode"), 48) { if (hasPrevious) onTurn(-1) } }
        Round(PlayerIcons.rewind(step), tr("{1} seconds back", step), 54) { onStep(-step * 1000L) }
        // While it loads, the dots are there.
        Box(Modifier.size(76.dp), Alignment.Center) { if (!player.buffering) Box(Modifier.pressable(36.dp, onClick = onToggle).background(Color(0x66000000), androidx.compose.foundation.shape.CircleShape).size(72.dp), Alignment.Center) { Icon(if (player.playing) PlayerIcons.pause else PlayerIcons.play, 40.dp, Color.White) } }
        Round(PlayerIcons.ahead(step), tr("{1} seconds ahead", step), 54) { onStep(step * 1000L) }
        if (turns) Box(Modifier.alpha(if (hasNext) 1f else .25f)) { Round(PlayerIcons.next, tr("Next episode"), 48) { if (hasNext) onTurn(1) } }
    }
    held?.let { Txt(clock(it), type.title.copy(color = Color.White), Modifier.align(Alignment.Center).offset(y = (-78).dp)) }
    // The phone's own bar (the home line) is room enough below them: their own room is the least, not added to it, so they sit as low as a phone's own player's.
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal).union(WindowInsets(bottom = if (wide) 10.dp else 24.dp))).padding(start = 16.dp, end = 12.dp)) {
        Box(Modifier.fillMaxWidth().padding(start = 4.dp)) { Timeline(player, at, skips, { held = it; onHold() }, onSeek) }
        val time = "${clock(at())}  /  ${clock(player.durationMs)}"
        // A phone: one light line under the time, the choices along it on no ground of their own; the volume is the phone's keys, the speed in More.
        if (!desk) Row(Modifier.fillMaxWidth().padding(top = 2.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Txt(time, type.small.copy(color = Color.White), Modifier.padding(start = 4.dp))
            Box(Modifier.weight(1f), Alignment.CenterEnd) { ChoiceBar(episodes, onFit, onPanel, light = true) }
            if (onStats != null) PlayerKey(PlayerIcons.info, tr("Torrent details"), 36, if (statsOn) Ink.pandan else Color.White, onClick = onStats)
        } else Row(Modifier.fillMaxWidth().padding(top = 2.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
            // A computer: the same one line, as players there have it; playing on the left, choosing on the right, speed in More.
            Round(if (player.playing) PlayerIcons.pause else PlayerIcons.play, if (player.playing) tr("Pause") else tr("Play"), 40, onClick = onToggle)
            if (hasPrevious) Round(PlayerIcons.previous, tr("Previous episode"), 40) { onTurn(-1) }
            Round(PlayerIcons.rewind(step), tr("{1} seconds back", step), 40) { onStep(-step * 1000L) }
            Round(PlayerIcons.ahead(step), tr("{1} seconds ahead", step), 40) { onStep(step * 1000L) }
            if (hasNext) Round(PlayerIcons.next, tr("Next episode"), 40) { onTurn(1) }
            Txt(time, type.small.copy(color = Color.White), Modifier.padding(start = 10.dp, end = 8.dp))
            Box(Modifier.weight(1f), Alignment.CenterEnd) { ChoiceBar(episodes, onFit, onPanel, light = true) }
            if (onStats != null) PlayerKey(PlayerIcons.info, tr("Torrent details"), 40, if (statsOn) Ink.pandan else Color.White, onClick = onStats)
            Round(if (store.platform.sound > 0f) PlayerIcons.sound else PlayerIcons.mute, tr("Volume"), 40) { onQuick(Quick.Volume) }
            Round(if (store.platform.full) PlayerIcons.unfull else PlayerIcons.full, if (store.platform.full) tr("Leave full screen") else tr("Full screen"), 40) { store.platform.toggleFull() }
        }
    }
}

/** Fit, subtitles, sound, streams, episodes and the rest, each a word with its picture.
 *  On one glass ground, or [light]: smaller, on the video's own shade, as a phone and a computer have them; where the words don't fit, the pictures alone, each saying its name under the mouse. */
@Composable
private fun ChoiceBar(episodes: Boolean, onFit: () -> Unit, onPanel: (Panel) -> Unit, light: Boolean = false) {
    val store = LocalStore.current; val type = LocalType.current
    val words = if (light) type.small.copy(color = Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, shadow = androidx.compose.ui.graphics.Shadow(Color(0x99000000), blurRadius = 6f)) else type.label.copy(color = Color.White)
    val choices = buildList<Triple<androidx.compose.ui.graphics.vector.ImageVector, String, () -> Unit>> {
        add(Triple(PlayerIcons.fit, store.prefs.fit.label, onFit))
        add(Triple(PlayerIcons.captions, Panel.Subtitles.label) { onPanel(Panel.Subtitles) })
        add(Triple(PlayerIcons.audio, Panel.Audio.label) { onPanel(Panel.Audio) })
        add(Triple(PlayerIcons.streams, if (LocalYouTubePlaying.current) tr("Quality") else tr("Streams")) { onPanel(Panel.Quality) })
        if (episodes) add(Triple(PlayerIcons.episodes, Panel.Episodes.label) { onPanel(Panel.Episodes) })
        add(Triple(PlayerIcons.more, Panel.More.label) { onPanel(Panel.More) })
    }
    @Composable fun Named() {
        val shape = RoundedCornerShape(26.dp)
        Row(Modifier.then(if (light) Modifier else Modifier.background(Color(0x99101216), shape).border(1.dp, Color(0x33FFFFFF), shape).padding(horizontal = 6.dp, vertical = 2.dp)).focusGroup(), Arrangement.spacedBy(if (light) 0.dp else 2.dp), Alignment.CenterVertically) {
            for ((icon, label, go) in choices) Row(Modifier.pressable(20.dp, onClick = go).height(if (light) 40.dp else 44.dp).padding(horizontal = if (light) 9.dp else 12.dp), Arrangement.spacedBy(if (light) 6.dp else 8.dp), Alignment.CenterVertically) {
                Icon(icon, if (light) 18.dp else 20.dp, Color.White); Txt(label, words)
            }
        }
    }
    @Composable fun Bare() = Row(Modifier.focusGroup(), verticalAlignment = Alignment.CenterVertically) { for ((icon, label, go) in choices) PlayerKey(icon, label, 40, onClick = go) }
    if (!light) Box(Modifier.horizontalScroll(rememberScrollState())) { Named() }
    else androidx.compose.ui.layout.SubcomposeLayout { c ->
        val named = subcompose("named") { Named() }.map { it.measure(androidx.compose.ui.unit.Constraints()) }
        val shown = if (named.maxOf { it.width } <= c.maxWidth) named
            else subcompose("bare") { Box(Modifier.horizontalScroll(rememberScrollState())) { Bare() } }.map { it.measure(c.copy(minWidth = 0)) }
        layout(shown.maxOf { it.width }, shown.maxOf { it.height }) { shown.forEach { it.place(0, 0) } }
    }
}

@Composable
private fun Group(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.background(Color(0xB3101216), RoundedCornerShape(24.dp)).padding(3.dp), verticalAlignment = Alignment.CenterVertically, content = content)

@Composable
private fun Key(icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier, tint: Color? = null, onClick: () -> Unit) =
    Box(modifier.pressable(21.dp, onClick = onClick).size(42.dp), Alignment.Center) { if (tint != null) Icon(icon, 19.dp, tint) else Icon(icon, 19.dp) }

@Composable private fun Clock(p: Player, at: () -> Long) = Txt("${clock(at())}  /  ${clock(p.durationMs)}", LocalType.current.small.copy(color = Ink.ivory))

@Composable
private fun Timeline(p: Player, now: () -> Long, skips: List<Skip>, onHold: ((Long) -> Unit)? = null, onSeek: (Long) -> Unit) {
    // Held, it follows the finger and the video moves as it lets go.
    var held by remember { mutableLongStateOf(-1L) }
    val hold by rememberUpdatedState(onHold)
    // The mouse over it, where there is one: what is there is shown above, as it is while held.
    var over by remember { mutableLongStateOf(-1L) }
    // Each is read from the stream: not where the person turned them off, nor over mobile data.
    val store = LocalStore.current
    val previews = p.previews?.takeIf { store.prefs.previews && !store.platform.metered }
    val look = if (held >= 0) held else over
    LaunchedEffect(look) { if (look >= 0) previews?.preview(look) }
    Box(Modifier.fillMaxWidth()) {
    Box(Modifier.fillMaxWidth().height(48.dp).pointerInput(Unit) { detectTapGestures { onSeek((p.durationMs * it.x / size.width).toLong()) } }.pointerInput(previews) {
        if (previews == null) return@pointerInput
        awaitPointerEventScope { while (true) { val e = awaitPointerEvent(); when (e.type) {
            androidx.compose.ui.input.pointer.PointerEventType.Enter, androidx.compose.ui.input.pointer.PointerEventType.Move -> if (e.changes.firstOrNull()?.type == androidx.compose.ui.input.pointer.PointerType.Mouse && p.durationMs > 0) over = (p.durationMs * (e.changes.first().position.x / size.width).coerceIn(0f, 1f)).toLong()
            androidx.compose.ui.input.pointer.PointerEventType.Exit -> over = -1
        } } }
    }.pointerInput(Unit) {
        detectHorizontalDragGestures({ held = (p.durationMs * it.x / size.width).toLong() }, { if (held >= 0) onSeek(held.coerceIn(0, p.durationMs)); held = -1 }, { held = -1 }) { c, by -> c.consume(); held = (held + (p.durationMs * by / size.width).toLong()).coerceIn(0, p.durationMs); hold?.invoke(held) }
    }.drawBehind { line(p, if (held >= 0) held else now(), skips, 8.dp.toPx(), (if (held >= 0) 13.dp else 10.dp).toPx()) })
    if (previews != null && look >= 0 && p.durationMs > 0) Preview(previews, look, look.toFloat() / p.durationMs, p.ratio)
    }
}

/** Seeking with the controls away: the line of time alone and its time, where the full one is, without its shade. */
@Composable
private fun BoxScope.SeekGlance(p: Player, now: () -> Long, skips: List<Skip>) {
    val wide = LocalWide.current
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal).union(WindowInsets(bottom = if (wide) 10.dp else 24.dp))).padding(start = 20.dp, end = 16.dp)) {
        Txt("${clock(now())}  /  ${clock(p.durationMs)}", LocalType.current.small.copy(color = Color.White), Modifier.padding(start = 4.dp, bottom = 2.dp))
        Box(Modifier.fillMaxWidth().height(22.dp).drawBehind { line(p, now(), skips, 4.dp.toPx(), 6.dp.toPx()) })
    }
}

/** The line of time at [atMs], [h] thick, its knob [knob] round. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.line(p: Player, atMs: Long, skips: List<Skip>, h: Float, knob: Float) {
        val d = p.durationMs.coerceAtLeast(1).toFloat(); val y = (size.height - h) / 2; val r = CornerRadius(h / 2); val gap = 4.dp.toPx()
        fun x(ms: Long) = size.width * (ms / d).coerceIn(0f, 1f)
        val at = x(atMs); val loaded = x(p.bufferedMs)
        // Gold for what can be skipped, apart from the rest; each piece fills as it is loaded and played.
        val parts = pieces(p.durationMs, skips)
        parts.forEachIndexed { i, part ->
            val from = x(part.fromMs) + if (i > 0) gap / 2 else 0f
            val to = maxOf(from + h, x(part.toMs) - if (i < parts.lastIndex) gap / 2 else 0f)
            fun fill(end: Float, c: Color) { val e = minOf(end, to); if (e > from) drawRoundRect(c, Offset(from, y), Size(maxOf(e - from, minOf(h, to - from)), h), r) }
            fill(to, if (part.skip) Color(0x80D9A21B) else Color(0x40FFFFFF))
            fill(loaded, if (part.skip) Color(0x59F2BE3E) else Color(0x40FFFFFF))
            fill(at, if (part.skip) Color(0xFFF2BE3E) else Ink.pandan)
        }
        drawCircle(Ink.ivory, knob, Offset(at, size.height / 2))
}

/** Above the line of time, over the moment [ms] at [part] of it: its picture, where one has been made, and its time. */
@Composable
private fun BoxScope.Preview(p: Previews, ms: Long, part: Float, ratio: Float) {
    val wide = LocalWide.current; val gap = 10.dp
    val w = if (wide) 208.dp else 160.dp; val r = if (ratio > 0f) ratio.coerceIn(.5f, 2.4f) else 16f / 9f
    val pic = p.previewPicture
    Column(Modifier.align(Alignment.TopStart).layout { m, c ->
        val one = m.measure(androidx.compose.ui.unit.Constraints())
        layout(0, 0) { one.place((c.maxWidth * part.coerceIn(0f, 1f) - one.width / 2f).roundToInt().coerceIn(0, maxOf(0, c.maxWidth - one.width)), -one.height - gap.roundToPx()) }
    }, horizontalAlignment = Alignment.CenterHorizontally) {
        // The nearest made so far, faded, while that moment's own is on its way.
        if (pic != null) androidx.compose.foundation.Image(pic, null, Modifier.graphicsLayer { alpha = if (p.previewExact) 1f else .45f }.width(w).height(w / r).clip(RoundedCornerShape(10.dp)).background(Color.Black).border(1.5.dp, Color(0x59FFFFFF), RoundedCornerShape(10.dp)), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        Txt(clock(ms), LocalType.current.small.copy(color = Color.White), Modifier.padding(top = 6.dp).background(Color(0xB3101216), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp))
    }
}

/** A computer's small window over the others: its buttons while the mouse is over it. */
@Composable
private fun BoxScope.SmallControls(player: Player, onToggle: () -> Unit, onBack: () -> Unit, onClose: () -> Unit) {
    // The buttons are inside what hears the mouse: one that appears under it doesn't count as the mouse leaving (that flickered).
    var over by remember { mutableStateOf(false) }
    var left by remember { mutableIntStateOf(0) }
    LaunchedEffect(left) { if (left > 0) { delay(250); over = false } }
    Box(Modifier.matchParentSize().pointerInput(Unit) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial); when (e.type) {
        androidx.compose.ui.input.pointer.PointerEventType.Enter, androidx.compose.ui.input.pointer.PointerEventType.Move -> { if (!over) over = true; if (left > 0) left = 0 }
        androidx.compose.ui.input.pointer.PointerEventType.Exit -> left++
    } } } }) {
        // Where the system draws none (Windows): edges it is made larger or smaller by, whether the buttons show or not.
        LocalStore.current.platform.SmallWindowEdges(Modifier.matchParentSize())
        if (over) {
            Box(Modifier.matchParentSize().background(Color(0x66000000)))
            // Below a Mac's strip the window is moved by.
            Row(Modifier.align(Alignment.TopEnd).padding(top = LocalStore.current.platform.topBar + 6.dp, end = 6.dp)) {
                PlayerKey(PlayerIcons.full, tr("Back to the app"), 36, onClick = onBack)
                PlayerKey(Icons.close, tr("Close"), 36, onClick = onClose)
            }
            Box(Modifier.align(Alignment.Center).background(Color(0x99000000), androidx.compose.foundation.shape.CircleShape)) {
                PlayerKey(if (player.playing) PlayerIcons.pause else PlayerIcons.play, if (player.playing) tr("Pause") else tr("Play"), 52, onClick = onToggle)
            }
        }
    }
}

/** While the video plays on a TV: its picture behind, dark, and where it plays. */
@Composable
private fun BoxScope.CastShown(r: CastPlayer, art: String?) {
    val type = LocalType.current
    Box(Modifier.matchParentSize().background(Color.Black)) {
        if (art != null) coil3.compose.AsyncImage(art, null, Modifier.matchParentSize().graphicsLayer { alpha = .35f }, contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(PlayerIcons.tv, 56.dp, Color.White)
            Txt(if (r.name.isNotBlank()) tr("Playing on {1}", r.name) else tr("Playing on your TV"), type.title.copy(color = Color.White), Modifier.padding(top = 14.dp))
        }
    }
}

/** The TVs on this Wi-Fi, to choose the one it plays on. */
@Composable
private fun BoxScope.CastList(targets: List<CastTarget>, onClose: () -> Unit, onPick: (CastTarget) -> Unit) {
    val type = LocalType.current
    Box(Modifier.matchParentSize().background(Color(0x99000000)).pointerInput(Unit) { detectTapGestures { onClose() } }, Alignment.Center) {
        Column(Modifier.widthIn(max = 380.dp).fillMaxWidth().padding(24.dp).background(Ink.base, RoundedCornerShape(24.dp)).pointerInput(Unit) { detectTapGestures { } }.padding(vertical = 18.dp)) {
            Txt(tr("Cast to a TV"), type.title, Modifier.padding(horizontal = 22.dp, vertical = 6.dp))
            if (targets.isEmpty()) Row(Modifier.padding(horizontal = 22.dp, vertical = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Busy(); Txt(tr("Looking for TVs on this Wi-Fi"), type.body.copy(color = Ink.mute), maxLines = 2)
            }
            for (t in targets) Row(Modifier.fillMaxWidth().pressable(14.dp) { onPick(t) }.padding(horizontal = 22.dp, vertical = 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Icon(PlayerIcons.tv, 22.dp, Ink.ivory); Txt(t.name, type.row)
            }
            Txt(tr("The video goes from this device to the TV: keep it on this Wi-Fi meanwhile."), type.small.copy(color = Ink.mute), Modifier.padding(horizontal = 22.dp, vertical = 10.dp), maxLines = 3)
        }
    }
}

/** YouTube's sizes, the one last chosen (or the nearest under it) first: then the smaller, then the bigger; a live stream before them all. */
internal fun youTubeOrder(links: List<Stream>, want: Int): List<Stream> {
    val live = links.filter { it.quality !in 100..4400 || it.type != "VIDEO" }
    val sized = links - live.toSet()
    return live + sized.filter { it.quality <= want }.sortedByDescending { it.quality } + sized.filter { it.quality > want }.sortedBy { it.quality }
}
