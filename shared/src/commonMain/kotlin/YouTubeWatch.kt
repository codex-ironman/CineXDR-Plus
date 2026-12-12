package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*

/** What YouTube's watch page says beside the video: its channel, counts and words, and what plays next. */
class YouTubeAbout(val related: List<YouTubeVideo>, val avatar: String?, val subs: String?, val about: String?, val views: String?, val date: String?)

/**
 * A YouTube video as YouTube's own app shows it: playing in a picture at the top, its name, channel and words under it and
 * what to watch next below. Full screen is a button away (the app's whole player, every choice in it), and back comes here.
 */
@Composable
fun YouTubeWatchScreen(s: Screen.YouTubeWatch, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val v = s.video
    val t = remember(v.id) { youTubeTitle(v) }
    val episode = remember(v.id) { Episode(v.title, null, null, t.url, null, null, null) }
    val player = store.platform.rememberPlayer(store.prefs.buffer, store.prefs.software)
    val google = store.music.sources.youtube
    val yt = remember { YouTubeVideos(store.platform) { google.youTubeAuth() } }
    var about by remember(v.id) { mutableStateOf<YouTubeAbout?>(null) }
    var streams by remember(v.id) { mutableStateOf<Streams?>(null) }
    var at by remember(v.id) { mutableIntStateOf(0) }
    var error by remember(v.id) { mutableStateOf<String?>(null) }
    var controls by remember { mutableStateOf(true) }
    var touched by remember { mutableIntStateOf(0) }
    var more by remember(v.id) { mutableStateOf(false) }

    fun open(list: Streams, i: Int, fromMs: Long) {
        val l = list.links.getOrNull(i) ?: run { error = tr("This video can't be played now"); return }
        at = i; error = null
        player.open(l, list.subtitles, fromMs, store.prefs.software, 0, list.links)
    }
    LaunchedEffect(v.id) { about = runCatching { yt.watch(v.id) }.getOrNull() }
    // What plays next is asked for while this one plays: it opens at once.
    LaunchedEffect(about, player.playing) { if (player.playing) about?.related?.take(2)?.forEach { google.warmVideo(it.id) } }
    // How long each step took, in the Logs, to find what is slow.
    val began = remember(v.id) { store.platform.now() }
    LaunchedEffect(player.showing) { if (player.showing) println("CineXDR-YT ${v.id}: picture after ${store.platform.now() - began} ms (${streams?.links?.getOrNull(at)?.url?.let { Regex("[?&]c=([A-Z_]+)").find(it)?.groupValues?.get(1) }})") }
    LaunchedEffect(v.id) {
        val got = runCatching { store.streams(t, t.url) }.getOrNull()
        println("CineXDR-YT ${v.id}: streams after ${store.platform.now() - began} ms")
        if (got == null || got.links.isEmpty()) { error = tr("This video can't be played now"); return@LaunchedEffect }
        val list = got.copy(links = youTubeOrder(got.links, store.prefs.ytQuality))
        streams = list
        open(list, 0, store.progress(t)?.positionMs?.takeIf { it > 0 } ?: 0)
    }
    // One that won't play: the next size.
    // One that won't play: YouTube refused that way for this video (each size of it alike), so after two the other ways are
    // asked: the VR app's answer, then BitChord's (InnerTubeX with a PO token); then the next size.
    var fails by remember(v.id) { mutableIntStateOf(0) }
    var others by remember(v.id) { mutableStateOf(false) }
    LaunchedEffect(player.failure) {
        player.failure ?: return@LaunchedEffect
        val l = streams ?: return@LaunchedEffect
        val from = player.positionMs
        fails++
        if (!others && (fails >= 1 || at + 1 >= l.links.size)) {
            others = true; error = null
            val more = buildList {
                // The other way to the one that failed: NewPipe's where visionOS's failed, else visionOS's.
                val vision = l.links.getOrNull(at)?.url?.contains("c=VISIONOS") == true
                if (vision) runCatching { store.platform.youTube(v.id) }.getOrNull()?.videos?.let { addAll(youTubeOrder(it, store.prefs.ytQuality)) }
                else runCatching { google.quickVideo(v.id) }.getOrNull()?.links?.let { addAll(youTubeOrder(it, store.prefs.ytQuality)) }
                runCatching { store.platform.youTubeVideo(v.id, store.prefs.ytQuality.coerceAtLeast(360), google.cookieNow()) }.getOrNull()?.let { (vid, a) ->
                    add(Stream("YouTube " + tr("HD (other way)"), vid.url, store.prefs.ytQuality, "VIDEO", vid.headers, false, audio = a?.let { listOf(AudioFile(tr("Original"), it.url)) }.orEmpty(), from = "YouTube"))
                }
            }
            if (more.isNotEmpty()) { val n = l.copy(links = more + l.links.drop(at + 1)); streams = n; open(n, 0, from); return@LaunchedEffect }
        }
        open(l, at + 1, from)
    }
    // The buttons go after a little while it plays.
    LaunchedEffect(touched, player.playing) { if (player.playing) { delay(3_000); controls = false } }
    DisposableEffect(v.id) { onDispose {
        if (player.durationMs > 0) store.watched(t, episode, player.positionMs, player.durationMs)
        player.release()
    } }

    fun full() {
        if (player.durationMs > 0) store.watched(t, episode, player.positionMs, player.durationMs)
        player.pause()
        nav.push(playYouTube(store, v))
    }
    fun choices() {
        val list = streams ?: return
        val heights = list.links.withIndex().filter { it.value.quality in 100..4400 }
        nav.sheet = Sheet(tr("Video settings"), null, listOfNotNull(
            (tr("Quality") + "  ·  " + (list.links.getOrNull(at)?.quality?.takeIf { it in 100..4400 }?.let { "${it}p" } ?: tr("Auto"))) to {
                nav.sheet = Sheet(tr("Quality"), null, heights.map { (i, l) -> "${l.quality}p" + (if (l.name.contains("other way")) "  (2)" else "") to {
                    store.setPrefs { it.copy(ytQuality = l.quality) }; open(list, i, player.positionMs)
                } }, heights.indexOfFirst { it.index == at })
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
            tr("Full screen") to { full() },
        ))
    }

    // Clear of the status bar even where it is hidden, as YouTube's app keeps it.
    val bar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Column(Modifier.fillMaxSize().ground()) {
        // The picture: the video, and its buttons over it while they show.
        Box(Modifier.padding(top = maxOf(bar, 30.dp) + 6.dp).fillMaxWidth().background(Color.Black).then(if (wide) Modifier.heightIn(max = 520.dp) else Modifier).aspectRatio(16 / 9f)
            .pointerInput(Unit) { detectTapGestures(
                onTap = { controls = !controls; touched++ },
                onDoubleTap = { o -> val back = o.x < size.width / 2; player.seekTo((player.positionMs + if (back) -10_000 else 10_000).coerceAtLeast(0)); controls = true; touched++ },
            ) }) {
            store.platform.Video(player, Modifier.fillMaxSize())
            if (!player.showing || player.buffering) {
                if (!player.showing) BoxWithConstraints(Modifier.fillMaxSize()) { Poster(t, maxWidth, maxHeight, Modifier, v.art, 0.dp) }
                if (error == null) Busy(Modifier.align(Alignment.Center))
            }
            error?.let { Txt(it, type.label.copy(color = Color.White), Modifier.align(Alignment.Center).background(Color(0xCC000000), RoundedCornerShape(10.dp)).padding(12.dp), 2) }
            if (controls && error == null) {
                Box(Modifier.fillMaxSize().background(Color(0x66000000)))
                Box(Modifier.align(Alignment.TopStart).padding(8.dp).size(40.dp).pressable(20.dp) { nav.pop() }, Alignment.Center) { Icon(PlayerIcons.back, 22.dp, Color.White) }
                Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(40.dp).pressable(20.dp) { touched++; choices() }, Alignment.Center) { Icon(Icons.settings, 22.dp, Color.White) }
                Row(Modifier.align(Alignment.Center), Arrangement.spacedBy(36.dp), Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).pressable(22.dp) { touched++; player.seekTo((player.positionMs - 10_000).coerceAtLeast(0)) }, Alignment.Center) { Icon(PlayerIcons.replay, 26.dp, Color.White) }
                    Box(Modifier.size(58.dp).background(Color(0x88000000), CircleShape).pressable(29.dp) { touched++; player.toggle() }, Alignment.Center) { Icon(if (player.playing) PlayerIcons.pause else PlayerIcons.play, 30.dp, Color.White) }
                    Box(Modifier.size(44.dp).pressable(22.dp) { touched++; player.seekTo(player.positionMs + 10_000) }, Alignment.Center) { Icon(PlayerIcons.ahead, 26.dp, Color.White) }
                }
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        WatchClock(player, Modifier.weight(1f))
                        Box(Modifier.size(36.dp).pressable(18.dp) { full() }, Alignment.Center) { Icon(PlayerIcons.full, 22.dp, Color.White) }
                    }
                    SeekLine(player) { touched++; player.seekTo(it) }
                }
            } else if (player.durationMs > 0) SeekLine(player, Modifier.align(Alignment.BottomCenter), thin = true) {}
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 40.dp)) {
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
                    if (pic != null) Poster(Title(v.channel ?: "", pic, YOUTUBE, pic), 38.dp, 38.dp, Modifier, pic, 19.dp)
                    else Box(Modifier.size(38.dp).background(Ink.raised, CircleShape), Alignment.Center) { Txt(v.channel?.take(1).orEmpty(), type.label) }
                    Column(Modifier.weight(1f)) {
                        Txt(v.channel.orEmpty(), type.label.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium))
                        about?.subs?.let { Txt(it, type.small.copy(color = Ink.mute, fontSize = 12.sp)) }
                    }
                    Box(Modifier.pressable(18.dp) { full() }.background(Ink.ivory, RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Icon(PlayerIcons.full, 16.dp, Ink.base); Txt(tr("Full screen"), type.label.copy(color = Ink.base, fontSize = 13.sp)) }
                    }
                }
            }
            item { Box(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(1.dp).background(Ink.raised)) }
            val next = about?.related
            if (next == null) items(5) { Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.width(168.dp).aspectRatio(16 / 9f).background(Ink.raised, RoundedCornerShape(10.dp)))
                Box(Modifier.weight(1f).height(40.dp).background(Ink.raised, RoundedCornerShape(6.dp)))
            } }
            else items(next, key = { it.id }) { r -> NextRow(r) { nav.pop(); nav.push(Screen.YouTubeWatch(r)) } }
        }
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
private fun SeekLine(p: Player, modifier: Modifier = Modifier, thin: Boolean = false, onSeek: (Long) -> Unit) {
    var now by remember { mutableLongStateOf(p.positionMs) }
    LaunchedEffect(p) { while (true) { now = p.positionMs; delay(250) } }
    var w by remember { mutableIntStateOf(1) }
    val part = if (p.durationMs > 0) (now.toFloat() / p.durationMs).coerceIn(0f, 1f) else 0f
    val red = Color(0xFFFF0033)
    Box(modifier.fillMaxWidth().height(if (thin) 3.dp else 22.dp).onSizeChanged { w = it.width }
        .then(if (thin) Modifier else Modifier.pointerInput(p) { detectTapGestures { o -> if (p.durationMs > 0) onSeek((o.x / w * p.durationMs).toLong()) } }), Alignment.CenterStart) {
        Box(Modifier.fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = .3f)))
        Box(Modifier.fillMaxWidth(part).height(3.dp).background(red))
        if (!thin) Box(Modifier.fillMaxWidth(part).wrapContentWidth(Alignment.End)) { Box(Modifier.size(12.dp).background(red, CircleShape)) }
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
