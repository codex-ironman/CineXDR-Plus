package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*

/** What YouTube's watch page says beside the video: its channel, counts and words, and what plays next. */
class YouTubeAbout(val related: List<YouTubeVideo>, val avatar: String?, val subs: String?, val about: String?, val views: String?, val date: String?, val channel: YouTubeChannel? = null, val ownerName: String? = null)

/**
 * A YouTube video as YouTube's own app shows it: playing in a picture at the top, its name, channel and words under it and
 * what to watch next below. On Android the same video surface expands to fullscreen.
 */
@Composable
fun YouTubeWatchScreen(s: Screen.YouTubeWatch, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val v = s.video
    val began = remember(s) { s.tappedAt ?: kotlin.time.TimeSource.Monotonic.markNow() }
    val t = remember(v.id) { youTubeTitle(v) }
    val episode = remember(v.id) { Episode(v.title, null, null, t.url, null, null, null) }
    val player = key(v.id) { store.platform.rememberPlayer(store.prefs.buffer, store.prefs.software) }
    val google = store.music.sources.youtube
    val yt = remember { YouTubeVideos(store.platform) { google.youTubeAuth() } }
    val channelScope = rememberCoroutineScope()
    var subscribing by remember(v.id) { mutableStateOf(false) }
    var confirmed by remember(v.id, google.sessionRevision) { mutableStateOf(false) }
    var about by remember(v.id, google.sessionRevision) { mutableStateOf<YouTubeAbout?>(null) }
    var aboutFailed by remember(v.id, google.sessionRevision) { mutableStateOf(false) }
    var aboutAgain by remember(v.id) { mutableIntStateOf(0) }
    var streams by remember(v.id) { mutableStateOf<Streams?>(null) }
    var at by remember(v.id) { mutableIntStateOf(0) }
    var error by remember(v.id) { mutableStateOf<String?>(null) }
    var controls by remember { mutableStateOf(true) }
    var touched by remember { mutableIntStateOf(0) }
    var more by remember(v.id) { mutableStateOf(false) }

    // Each opening counted, so a failure (or a start that never comes) is answered once for each.
    var seq by remember(v.id) { mutableIntStateOf(0) }
    var resumeAt by remember(v.id) { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf(false) }
    /** The light or the sound being set by a swipe, and how far it is: its bar shows meanwhile. */
    var level by remember { mutableStateOf<Pair<Swipe, Float>?>(null) }
    var levelLeft by remember { mutableStateOf(true) }
    var openedAt by remember(v.id) { mutableLongStateOf(0L) }
    fun open(list: Streams, i: Int, fromMs: Long) {
        val l = list.links.getOrNull(i) ?: run { error = tr("This video can't be played now"); return }
        resumeAt = fromMs
        at = i; error = null; seq++; openedAt = store.platform.now()
        player.open(l, list.subtitles, fromMs, store.prefs.software, 0, list.links)
    }
    // Give the player the first network turn. Keep related videos available even on a slow start.
    LaunchedEffect(v.id, google.sessionRevision) {
        withTimeoutOrNull(3_000L) { snapshotFlow { player.showing || error != null }.first { it } }
        while (true) {
            aboutFailed = false
            about = try { yt.watch(v.id) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { null }
            // It didn't come, or came with nothing: said so, rather than grey boxes for ever, and asked again when pressed.
            aboutFailed = about?.related.isNullOrEmpty()
            if (!aboutFailed) break
            val asked = aboutAgain
            snapshotFlow { aboutAgain }.first { it != asked }
        }
    }
    LaunchedEffect(about, player.playing, player.showing) {
        val next = about?.related?.firstOrNull { !it.live } ?: return@LaunchedEffect
        if (player.showing && player.playing && store.prefs.early && !store.platform.mobileData) {
            delay(1000)
            google.warmVideo(next.id, idle = true)
        }
    }
    // How long each step took, in the Logs, to find what is slow.
    fun wayOf(x: Stream?) = x?.youtubeClient ?: "trailers"
    LaunchedEffect(s) {
        snapshotFlow { player.showing }.first { it }
        val total = began.elapsedNow().inWholeMilliseconds
        val start = if (s.tappedAt == null) "return" else "tap"
        val stream = streams?.links?.getOrNull(at)
        println("CineXDR-YT ${v.id}: ${start}ToFrame=${total}ms openToFrame=${store.platform.now() - openedAt}ms mobile=${store.platform.mobileData} ${wayOf(stream)} ${stream?.quality}p")
    }
    LaunchedEffect(v.id) {
        val got = try {
            store.streams(t, t.url)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
        println("CineXDR-YT ${v.id}: streams after ${began.elapsedNow().inWholeMilliseconds} ms (${wayOf(got?.links?.firstOrNull())})")
        if (got == null || got.links.isEmpty()) { error = tr("This video can't be played now"); return@LaunchedEffect }
        val list = got.copy(links = youTubeOrder(got.links, store.prefs.youtubeLimit(store.platform.mobileData)))
        streams = list
        open(list, 0, s.returnPosition ?: store.progress(t)?.positionMs?.takeIf { it > 0 } ?: 0)
        s.returnPosition = null
    }
    // One that won't play, or doesn't start in 15 seconds: YouTube refused that way for this video (each of its sizes alike), so
    // the next way is asked: visionOS, NewPipe, InnerTubeX. A picture
    // this phone can't decode tries the next size of the same way first.
    val tried = remember(v.id) { mutableSetOf<String>() }
    LaunchedEffect(v.id) {
        var handled = -1
        var refreshed = false
        while (true) {
            delay(300)
            val l = streams ?: continue
            if (handled == seq || error != null) continue
            val failed = player.failure
            val stalled = failed == null && !player.showing && store.platform.now() - openedAt > 15_000
            if (failed == null && !stalled) continue
            handled = seq
            val from = youtubeResumeAt(player.showing, player.liveMs, resumeAt)
            val current = l.links.getOrNull(at)
            val way = wayOf(current)
            // Extraction already exhausted earlier clients before the initial stream was opened.
            if (tried.isEmpty()) tried.addAll(youtubeClients.takeWhile { it != way })
            tried += way
            println("CineXDR-YT ${v.id}: ${if (stalled) "no start" else "failed ($failed)"} by $way at ${l.links.getOrNull(at)?.quality}p")
            if (way == "visionOS" && failed != Failure.Decode) google.forgetVideo(v.id)
            if (failed == Failure.Decode && at + 1 < l.links.size && wayOf(l.links[at + 1]) == way) { open(l, at + 1, from); continue }
            error = null
            var next: Streams? = null
            // Renew an expired direct link once, at the actual playback position.
            if (way == "visionOS" && player.refusedHttp && !refreshed) {
                refreshed = true
                next = withTimeoutOrNull(4000L) { google.quickVideo(v.id) }?.let { fresh ->
                    fresh.copy(links = fresh.links.filter { it.url != current?.url || it.audio != current?.audio }
                        .map { it.copy(youtubeClient = way) })
                }?.takeIf { it.links.isNotEmpty() }
                if (handled != seq) continue
            }
            if (next == null) for (w in youtubeClients.filter { it !in tried }) {
                tried += w
                next = youtubeAttempt(store.platform, v.id, w, store.prefs.youtubeLimit(store.platform.mobileData).coerceIn(360, 1080),
                    { google.cookieNow() }, { google.quickVideo(it) })
                if (next != null) break
            }
            // A quality selection may have opened a new stream while extraction was running.
            if (handled != seq) continue
            if (next != null) {
                val n = next.copy(links = youTubeOrder(next.links, store.prefs.youtubeLimit(store.platform.mobileData)))
                streams = n
                open(n, 0, from)
            }
            else if (at + 1 < l.links.size) open(l, at + 1, from)
            else error = tr("This video can't be played now")
        }
    }
    LaunchedEffect(seq, player.showing, player.buffering, player.going, store.prefs.ytAuto) {
        if (!player.showing || !store.prefs.ytAuto || !player.buffering || !player.going) return@LaunchedEffect
        delay(6500)
        val list = streams ?: return@LaunchedEffect
        if (!player.buffering || player.failure != null || error != null) return@LaunchedEffect
        val lower = lowerYouTubeQuality(list.links, at) ?: return@LaunchedEffect
        open(list, lower, youtubeResumeAt(player.showing, player.liveMs, resumeAt))
    }
    val inlineFull = store.platform.androidHost && !store.platform.isTv
    var expanded by remember(s) { mutableStateOf(false) }
    val mini = nav.mini === s && !store.platform.floating
    val small = mini || store.platform.floating
    val fullscreen = expanded && !small
    if (fullscreen) {
        DisposableEffect(Unit) {
            store.platform.fullScreen(true)
            onDispose {
                store.platform.turn(null)
                store.platform.brightness(null)
                store.platform.fullScreen(false)
            }
        }
        LaunchedEffect(player.shape, store.prefs.turn) {
            store.platform.turn(if (store.prefs.turn) player.shape ?: Way.Wide else null)
        }
    }
    val canMinimize = canPipOnBack(store.platform.androidHost && !store.platform.isTv, small, player.ended,
        error != null || nav.sheet != null || nav.stack.lastOrNull() !== s)
    fun back() {
        if (fullscreen) {
            expanded = false
            controls = true
            touched++
        } else if (canMinimize) {
            controls = false
            nav.minimizeWatch()
            println("CineXDR-YT in-app mini player")
        } else nav.pop()
    }
    store.platform.BackHandler(canMinimize || (fullscreen && nav.sheet == null)) { back() }
    if (store.platform.androidHost && store.platform.canFloat) {
        DisposableEffect(player, player.going, player.ratio, player.showing, store.prefs.floatAway, error) {
            store.platform.floats(Floats(store.prefs.floatAway && player.going && player.showing && error == null,
                player.going, player.ratio, true, { player.toggle() }, { direction ->
                    player.seekTo((player.liveMs + direction * 10000L).coerceIn(0L, player.durationMs.coerceAtLeast(0L)))
                }))
            onDispose { store.platform.floats(null) }
        }
    }
    // The buttons go after a little while it plays.
    LaunchedEffect(touched, player.playing, dragging) { if (player.playing && !dragging) { delay(3_000); controls = false } }
    DisposableEffect(v.id) { onDispose {
        s.tappedAt = null
        if (player.durationMs > 0) store.watched(t, episode, player.positionMs, player.durationMs)
        player.release()
    } }

    fun advancedPlayer() {
        if (player.durationMs > 0) store.watched(t, episode, player.positionMs, player.durationMs)
        player.pause()
        nav.push(playYouTube(store, v))
    }
    fun full() {
        if (!inlineFull) return advancedPlayer()
        expanded = !expanded
        controls = true
        touched++
    }
    val ownerName = about?.ownerName ?: v.channel
    val channel = about?.channel ?: v.channelId?.let { YouTubeChannel(it, null, null) }
    val subscribed = confirmed || about?.channel?.subscribed == true
    fun subscribe() {
        if (subscribing || subscribed) return
        subscribing = true
        channelScope.launch {
            try {
                if (google.cookieNow() == null) {
                    player.pause()
                    if (google.signIn()) store.notice = tr("Signed in. Tap Subscribe to continue.")
                    return@launch
                }
                val target = channel ?: yt.watch(v.id).also { about = it }.channel
                if (target?.subscribed == true) return@launch
                if (target != null && !(about?.ownerName ?: v.channel).isNullOrBlank() && yt.subscribe(target, v.id)) {
                    confirmed = true
                    nav.subscriptionsRevision++
                    store.notice = tr("Subscribed")
                } else {
                    val link = target?.let { "https://www.youtube.com/channel/${it.id}" }
                        ?: "https://www.youtube.com/watch?v=${v.id}"
                    nav.sheet = Sheet(tr("Couldn't confirm subscription"), ownerName, listOf(
                        tr("Open in YouTube") to { player.pause(); store.platform.openPage(link); Unit },
                        tr("Sign in again") to { player.pause(); channelScope.launch { google.signIn() }; Unit }
                    ))
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { store.notice = tr("Couldn't confirm subscription") }
            finally { subscribing = false }
        }
    }
    fun choices() {
        val list = streams ?: return
        val heights = list.links.withIndex().filter { it.value.type == "VIDEO" && it.value.quality in 100..4400 }
        val automatic = store.prefs.ytAuto
        val label = heights.firstOrNull { it.index == at }?.let { "${it.value.quality}p" }
        val selected = if (automatic) listOfNotNull(tr("Auto"), label).joinToString(" · ") else label ?: tr("Auto")
        nav.sheet = Sheet(tr("Video settings"), null, listOfNotNull(
            (tr("Quality") + "  ·  " + selected) to {
                val options = buildList<Pair<String, () -> Unit>> {
                    add(tr("Auto") to {
                        store.setPrefs { it.copy(ytAuto = true) }
                        val best = youTubeOrder(list.links, store.prefs.youtubeLimit(store.platform.mobileData)).first()
                        val index = list.links.indexOf(best)
                        if (index != at) open(list, index, player.liveMs.coerceAtLeast(0))
                    })
                    for ((i, l) in heights) add("${l.quality}p" to {
                        store.setPrefs { it.copy(ytQuality = l.quality, ytAuto = false) }
                        if (i != at) open(list, i, player.liveMs.coerceAtLeast(0))
                    })
                }
                nav.sheet = Sheet(tr("Quality"), null, options, if (automatic) 0 else 1 + heights.indexOfFirst { it.index == at })
            },
            player.audioTracks.takeIf { it.size > 1 }?.let { tracks -> (tr("Audio") + "  ·  " + (tracks.firstOrNull { it.on }?.label ?: "")) to {
                nav.sheet = Sheet(tr("Audio"), null, tracks.map { tr0 -> tr0.label to { player.selectAudio(tr0.id) } }, tracks.indexOfFirst { it.on })
            } },
            player.subtitleTracks.takeIf { it.isNotEmpty() }?.let { subs -> tr("Captions") to {
                nav.sheet = Sheet(tr("Captions"), null, listOf(tr("Off") to { player.selectSubtitle(null) }) + subs.map { c -> c.label to { player.selectSubtitle(c.id) } }, subs.indexOfFirst { it.on }.let { if (it < 0) 0 else it + 1 })
            } },
            (tr("Speed") + "  ·  " + "${player.speed}x") to {
                val speeds = listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f)
                nav.sheet = Sheet(tr("Speed"), null, speeds.map { sp -> "${sp}x" to { player.changeSpeed(sp) } }, speeds.indexOf(player.speed))
            },
            tr(if (fullscreen) "Exit full screen" else "Full screen") to { full() },
            if (inlineFull) tr("Advanced player") to { advancedPlayer() } else null,
        ))
    }

    // Clear of the status bar even where it is hidden, as YouTube's app keeps it.
    val bar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(Modifier.fillMaxSize()) {
    val frame = if (mini) Modifier.align(Alignment.BottomEnd).navigationBarsPadding()
        .padding(end = 10.dp, bottom = 86.dp).widthIn(max = 460.dp).fillMaxWidth(.56f)
        .aspectRatio(16f / 9f).clip(RoundedCornerShape(13.dp)) else Modifier.fillMaxSize()
    Column(frame.ground().pointerInput(Unit) { detectTapGestures { } }) {
        // The picture: the video, and its buttons over it while they show.
        Box((if (small || fullscreen) Modifier.fillMaxSize().background(Color.Black) else Modifier.padding(top = maxOf(bar, 30.dp) + 6.dp).fillMaxWidth().background(Color.Black).then(if (wide) Modifier.heightIn(max = 520.dp) else Modifier).aspectRatio(16 / 9f))
            .pointerInput(mini, fullscreen, canMinimize, inlineFull) {
                if (mini || !inlineFull) return@pointerInput
                var distance = 0f
                var slides = Swipe.None
                val threshold = 56.dp.toPx()
                detectVerticalDragGestures(
                    onDragStart = { distance = 0f; levelLeft = it.x < size.width / 2; slides = if (fullscreen) sideSwipe(it.x, size.width, store.prefs.leftSwipe, store.prefs.rightSwipe) else Swipe.None },
                    onDragCancel = { distance = 0f; level = null },
                    onDragEnd = {
                        level = null
                        if (slides == Swipe.None) when (watchSwipe(distance, threshold, fullscreen, canMinimize)) {
                            WatchSwipe.ToggleFull -> full()
                            WatchSwipe.Minimize -> back()
                            WatchSwipe.None -> Unit
                        }
                    }
                ) { change, dy ->
                    change.consume(); distance += dy
                    // Full screen, the sides are light and sound, as in the app's other player (which side is which, in Settings, Player).
                    val by = -dy / size.height.coerceAtLeast(1)
                    when (slides) {
                        Swipe.Brightness -> level = slides to store.platform.nudgeBrightness(by)
                        Swipe.Volume -> level = slides to store.platform.nudgeVolume(by)
                        Swipe.None -> Unit
                    }
                }
            }
            .pointerInput(mini) { detectTapGestures(
                onTap = { if (mini) nav.push(s) else controls = !controls; touched++ },
                onDoubleTap = { o -> val back = o.x < size.width / 2; player.seekTo((player.positionMs + if (back) -10_000 else 10_000).coerceAtLeast(0)); controls = true; touched++ },
            ) }) {
            store.platform.Video(player, Modifier.fillMaxSize())
            if (!player.showing || player.buffering) {
                if (!player.showing) BoxWithConstraints(Modifier.fillMaxSize()) { Poster(t, maxWidth, maxHeight, Modifier, v.art, 0.dp) }
                if (error == null) Busy(Modifier.align(Alignment.Center))
            }
            error?.let { Txt(it, type.label.copy(color = Color.White), Modifier.align(Alignment.Center).background(Color(0xCC000000), RoundedCornerShape(10.dp)).padding(12.dp), 2) }
            level?.let { (what, part) -> LevelBar(what, part, Modifier.align(if (levelLeft) Alignment.CenterStart else Alignment.CenterEnd)) }
            if (mini) {
                Box(Modifier.align(Alignment.TopStart).size(44.dp).pressable(22.dp) { player.toggle() }
                    .background(Color.Black.copy(alpha = .5f), CircleShape), Alignment.Center) {
                    Icon(if (player.going) PlayerIcons.pause else PlayerIcons.play, 20.dp, Color.White)
                }
                Box(Modifier.align(Alignment.TopEnd).size(44.dp).pressable(22.dp) { nav.mini = null }
                    .background(Color.Black.copy(alpha = .5f), CircleShape), Alignment.Center) {
                    Icon(Icons.close, 20.dp, Color.White)
                }
            }
            if (!small && controls && error == null) {
                Box(Modifier.fillMaxSize().background(Color(0x66000000)))
                Box(Modifier.align(Alignment.TopStart).padding(8.dp).size(40.dp).pressable(20.dp) { back() }, Alignment.Center) { Icon(PlayerIcons.back, 22.dp, Color.White) }
                Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(40.dp).pressable(20.dp) { touched++; choices() }, Alignment.Center) { Icon(Icons.settings, 22.dp, Color.White) }
                Row(Modifier.align(Alignment.Center), Arrangement.spacedBy(36.dp), Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).pressable(22.dp) { touched++; player.seekTo((player.positionMs - 10_000).coerceAtLeast(0)) }, Alignment.Center) { Icon(PlayerIcons.replay, 26.dp, Color.White) }
                    Box(Modifier.size(58.dp).background(Color(0x88000000), CircleShape).pressable(29.dp) { touched++; player.toggle() }, Alignment.Center) { Icon(if (player.playing) PlayerIcons.pause else PlayerIcons.play, 30.dp, Color.White) }
                    Box(Modifier.size(44.dp).pressable(22.dp) { touched++; player.seekTo(player.positionMs + 10_000) }, Alignment.Center) { Icon(PlayerIcons.ahead, 26.dp, Color.White) }
                }
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        WatchClock(player, Modifier.weight(1f))
                        Box(Modifier.size(36.dp).pressable(18.dp) { full() }, Alignment.Center) { Icon(if (fullscreen) PlayerIcons.unfull else PlayerIcons.full, 22.dp, Color.White) }
                    }
                    SeekLine(player, onDrag = { dragging = it }) { touched++; player.seekExactly(it) }
                }
            } else if (!small && player.durationMs > 0) SeekLine(player, Modifier.align(Alignment.BottomCenter), thin = true,
                onDrag = { dragging = it }) { touched++; player.seekExactly(it) }
        }
        if (!small && !fullscreen) LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 40.dp)) {
            item {
                Column(Modifier.fillMaxWidth().pressable(0.dp) { more = !more }.padding(horizontal = 14.dp, vertical = 12.dp)) {
                    Txt(v.title, type.label.copy(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold), maxLines = if (more) 6 else 2)
                    Txt(listOfNotNull(about?.views ?: v.views, about?.date ?: v.ago).joinToString("  ·  ") + "  " + tr(if (more) "less" else "...more"), type.small.copy(color = Ink.mute, fontSize = 12.sp), Modifier.padding(top = 6.dp), 1)
                    if (more) about?.about?.let { Txt(it, type.body.copy(fontSize = 14.sp), Modifier.padding(top = 10.dp), 40) }
                }
            }
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val pic = about?.avatar ?: v.avatar
                    Row(Modifier.weight(1f).pressable(16.dp) {
                        player.pause()
                        nav.push(Screen.ChannelOf(YouTubeCreator(channel?.id, ownerName.orEmpty(), pic, about?.subs), v.id))
                    }, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        ChannelAvatar(ownerName.orEmpty(), pic, 38.dp)
                        Column(Modifier.weight(1f)) {
                            Txt(ownerName ?: tr("Channel"), type.label.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium))
                            about?.subs?.let { Txt(it, type.small.copy(color = Ink.mute, fontSize = 12.sp)) }
                        }
                    }
                    Box(Modifier.pressable(18.dp) { subscribe() }
                        .background(if (subscribed) Ink.raised else Ink.pandan, RoundedCornerShape(18.dp))
                        .padding(horizontal = 14.dp, vertical = 9.dp)) {
                        Txt(if (subscribing) "…" else tr(if (subscribed) "Subscribed" else "Subscribe"),
                            type.label.copy(color = if (subscribed) Ink.ivory else Ink.on, fontSize = 13.sp))
                    }
                    Box(Modifier.size(36.dp).pressable(18.dp) { full() }.background(Ink.raised, CircleShape), Alignment.Center) {
                        Icon(PlayerIcons.full, 17.dp, Ink.ivory)
                    }
                }
            }
            item { Box(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(1.dp).background(Ink.raised)) }
            val next = about?.related
            if (aboutFailed) item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Txt(tr("The next videos didn't load"), type.body, Modifier.weight(1f), 2)
                    Button(tr("Try again"), Icons.refresh) { aboutAgain++ }
                }
            }
            else if (next == null) items(5) { Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.width(168.dp).aspectRatio(16 / 9f).background(Ink.raised, RoundedCornerShape(10.dp)))
                Box(Modifier.weight(1f).height(40.dp).background(Ink.raised, RoundedCornerShape(6.dp)))
            } }
            else items(next, key = { it.id }) { r -> NextRow(r) { nav.pop(); nav.push(Screen.YouTubeWatch(r)) } }
        }
    }
    }
}

/** How bright or how loud it is, beside the side the finger is on, while it is being set. */
@Composable
private fun LevelBar(what: Swipe, part: Float, modifier: Modifier) {
    Column(modifier.padding(horizontal = 28.dp).background(Color.Black.copy(alpha = .6f), RoundedCornerShape(22.dp)).padding(horizontal = 12.dp, vertical = 14.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
        Txt("${(part * 100).toInt()}", LocalType.current.small.copy(color = Color.White))
        Box(Modifier.size(6.dp, 110.dp).background(Color.White.copy(alpha = .28f), CircleShape), Alignment.BottomCenter) {
            Box(Modifier.fillMaxWidth().fillMaxHeight(part.coerceIn(0f, 1f)).background(Ink.pandan, CircleShape))
        }
        Icon(if (what == Swipe.Volume) Icons.sound else Icons.sparkle, 18.dp, Color.White)
    }
}

@Composable
private fun WatchClock(p: Player, modifier: Modifier) {
    var now by remember { mutableLongStateOf(p.positionMs) }
    LaunchedEffect(p) { while (true) { now = p.positionMs; delay(500) } }
    Txt(if (p.durationMs > 0) "${clock(now)} / ${clock(p.durationMs)}" else "", LocalType.current.small.copy(color = Color.White, fontSize = 12.sp), modifier)
}

/** How far it has played, and a finger along it to go elsewhere. */
@Composable
private fun SeekLine(p: Player, modifier: Modifier = Modifier, thin: Boolean = false, onDrag: (Boolean) -> Unit, onSeek: (Long) -> Unit) {
    var held by remember(p) { mutableLongStateOf(-1L) }
    val seek by rememberUpdatedState(onSeek)
    val drag by rememberUpdatedState(onDrag)
    val red = Color(0xFFFF0033)
    DisposableEffect(p) { onDispose { drag(false) } }
    Box(modifier.fillMaxWidth().height(48.dp).pointerInput(p) {
        detectTapGestures { if (p.durationMs > 0) seek(seekTarget(it.x, size.width, p.durationMs)) }
    }.pointerInput(p) {
        detectHorizontalDragGestures(
            onDragStart = { drag(true); held = seekTarget(it.x, size.width, p.durationMs) },
            onDragEnd = { if (p.durationMs > 0 && held >= 0) seek(held); held = -1; drag(false) },
            onDragCancel = { held = -1; drag(false) }
        ) { change, _ -> change.consume(); held = seekTarget(change.position.x, size.width, p.durationMs) }
    }) {
        Canvas(Modifier.fillMaxSize()) {
            val active = held >= 0
            val fraction = (if (active) held else p.positionMs).toFloat() / p.durationMs.coerceAtLeast(1)
            val x = size.width * fraction.coerceIn(0f, 1f)
            val y = if (thin && !active) size.height - 2.dp.toPx() else size.height / 2
            val h = (if (active) 10.dp else if (thin) 4.dp else 7.dp).toPx()
            drawLine(Color.White.copy(alpha = .34f), Offset(0f,y), Offset(size.width,y), h, StrokeCap.Round)
            drawLine(red, Offset(0f,y), Offset(x,y), h, StrokeCap.Round)
            if (!thin || active) drawCircle(red, (if (active) 13.dp else 10.dp).toPx(), Offset(x,y))
        }
        if (held >= 0) Txt(clock(held), LocalType.current.small.copy(color = Color.White),
            Modifier.align(Alignment.TopCenter).offset(y = (-16).dp).background(Color.Black, CircleShape).padding(horizontal = 10.dp, vertical = 3.dp))
    }
}

/** One of what plays next: its picture beside its name, channel and views, as YouTube lists them. */
@Composable
private fun NextRow(v: YouTubeVideo, onClick: () -> Unit) {
    val type = LocalType.current
    Row(Modifier.fillMaxWidth().warmsYouTube(v.id).pressable(10.dp, onClick = onClick).padding(horizontal = 14.dp, vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.width(168.dp).aspectRatio(16 / 9f)) {
            BoxWithConstraints(Modifier.fillMaxSize()) { Poster(youTubeTitle(v), maxWidth, maxHeight, Modifier, v.art, 10.dp) }
            val tag = if (v.live) tr("LIVE") else v.length
            if (tag != null) Txt(tag, type.small.copy(color = Color.White, fontSize = 11.sp), Modifier.align(Alignment.BottomEnd).padding(5.dp)
                .background(if (v.live) Color(0xFFCC0000) else Color.Black.copy(alpha = .8f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp))
        }
        Column(Modifier.weight(1f)) {
            Txt(v.title, type.label.copy(fontSize = 14.sp, lineHeight = 19.sp), maxLines = 2)
            Txt(listOfNotNull(v.channel, v.views, v.ago).joinToString(" · "), type.small.copy(color = Ink.mute, fontSize = 12.sp), Modifier.padding(top = 4.dp), 2)
        }
    }
}
