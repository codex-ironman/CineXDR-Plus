package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
internal fun ChannelAvatar(name: String, avatar: String?, size: Dp) {
    if (avatar != null) Poster(Title(name, avatar, YOUTUBE, avatar), size, size, radius = size / 2)
    else Box(Modifier.size(size).background(Ink.raised, CircleShape), Alignment.Center) {
        Txt(name.take(1), LocalType.current.label)
    }
}

@Composable
internal fun CreatorRow(creator: YouTubeCreator, open: () -> Unit) {
    val type = LocalType.current
    Row(Modifier.padding(horizontal = 14.dp).fillMaxWidth().pressable(16.dp, onClick = open)
        .background(Ink.raised, androidx.compose.foundation.shape.RoundedCornerShape(16.dp)).padding(14.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        ChannelAvatar(creator.name, creator.avatar, 52.dp)
        Column(Modifier.weight(1f)) {
            Txt(creator.name, type.row)
            Txt(creator.subtitle ?: tr("Channel"), type.small.copy(color = Ink.mute))
        }
        Icon(Icons.forward, 18.dp, Ink.mute)
    }
}

@Composable
fun YouTubeChannelScreen(screen: Screen.ChannelOf, nav: Nav) {
    val store = LocalStore.current
    val google = store.music.sources.youtube
    val api = remember { YouTubeVideos(store.platform) { google.youTubeAuth() } }
    val scope = rememberCoroutineScope()
    val wide = LocalWide.current
    val type = LocalType.current
    val grid = rememberLazyGridState()
    val session = google.sessionRevision
    val section = screen.section
    var owner by remember(screen) { mutableStateOf(screen.page?.creator ?: screen.creator) }
    var busy by remember { mutableStateOf(screen.page == null) }
    var failed by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf(false) }
    var subscribed by remember(session) { mutableStateOf(false) }
    var request by remember { mutableIntStateOf(0) }
    var more by remember { mutableStateOf<String?>(null) }
    fun reload(token: String? = null) {
        more = token
        request++
    }
    val (pull, indicator) = rememberPull(busy) { if (!busy) reload() }
    LaunchedEffect(session, section, request) {
        if (screen.revision != session) {
            screen.page = null
            screen.revision = session
        }
        if (request == 0 && screen.page != null) return@LaunchedEffect
        busy = true
        failed = false
        try {
            if (owner.id == null && screen.fromVideo != null) {
                val about = api.watch(screen.fromVideo)
                owner = YouTubeCreator(about.channel?.id, about.ownerName ?: owner.name, about.avatar ?: owner.avatar, about.subs)
            }
            val previous = screen.page
            val token = more?.takeIf { previous?.feed?.next == it }
            val result = api.uploads(owner, section, token)
            if (result == null) {
                failed = true
                return@LaunchedEffect
            }
            owner = result.creator
            screen.page = if (token == null || previous == null) result else {
                val videos = (previous.feed.videos + result.feed.videos).distinctBy { it.id }
                previous.copy(feed = YouTubeFound(videos, emptyList(), result.feed.next?.takeUnless { it == token }, "browse"))
            }
        } finally { busy = false }
    }
    val page = screen.page
    val videos = page?.feed?.videos.orEmpty()
    val following = subscribed || page?.subscription?.subscribed == true
    fun follow() {
        val id = owner.id ?: return
        if (pending || following) return
        pending = true
        scope.launch {
            try {
                if (google.cookieNow() == null) {
                    if (google.signIn()) store.notice = tr("Signed in. Tap Subscribe to continue.")
                } else if (api.subscribe(page?.subscription ?: YouTubeChannel(id, null, null), null)) {
                    subscribed = true
                    nav.subscriptionsRevision++
                    screen.page = screen.page?.copy(subscription = YouTubeChannel(id, true, null))
                    store.notice = tr("Subscribed")
                } else store.notice = tr("Couldn't confirm subscription")
            } finally { pending = false }
        }
    }
    Column(Modifier.fillMaxSize().ground().clearOfTop()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            BackKey(nav)
            Txt(owner.name.ifBlank { tr("Channel") }, type.row, Modifier.weight(1f))
        }
        Box(Modifier.weight(1f)) {
            LazyVerticalGrid(GridCells.Adaptive(if (wide) 340.dp else 600.dp), Modifier.fillMaxSize().then(pull), grid,
                contentPadding = PaddingValues(horizontal = if (wide) 24.dp else 0.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        ChannelAvatar(owner.name, owner.avatar, 60.dp)
                        Column(Modifier.weight(1f)) {
                            Txt(owner.name.ifBlank { tr("YouTube") }, type.label.copy(fontSize = 17.sp), maxLines = 2)
                            owner.subtitle?.let { Txt(it, type.small.copy(color = Ink.mute)) }
                        }
                        if (owner.id != null) Button(if (pending) "…" else tr(if (following) "Subscribed" else "Subscribe"),
                            look = if (following) Look.Plain else Look.Primary, enabled = !pending && !following) { follow() }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
                        for (tab in UploadSection.entries) Chip(tr(tab.label), tab == section) {
                            if (section != tab) {
                                screen.page = null
                                screen.section = tab
                                reload()
                            }
                        }
                    }
                }
                items(videos.size, key = { videos[it].id }) { index ->
                    val video = videos[index]
                    VideoCard(video, wide) { nav.push(Screen.YouTubeWatch(video)) }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 120.dp),
                        Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                        when {
                            busy -> Busy()
                            failed -> Button(tr("Try again"), Icons.refresh) { reload(more) }
                            page?.feed?.next != null -> Button(tr("Load more")) { reload(page.feed.next) }
                            videos.isEmpty() -> Txt(tr("No uploads here yet."), type.body)
                        }
                        if (!busy && (failed || videos.isEmpty())) {
                            val link = owner.id?.let { "https://www.youtube.com/channel/$it/${section.path}" }
                                ?: screen.fromVideo?.let { "https://www.youtube.com/watch?v=$it" }
                            if (link != null) Button(tr("Open in YouTube")) { store.platform.openPage(link) }
                        }
                    }
                }
            }
            indicator()
        }
    }
}

/** Channel membership is independent of the latest uploads. Keep the two requests separate. */
@Composable
internal fun SubscriptionChannels(nav: Nav, refresh: Int, session: Int, uploads: List<YouTubeVideo>) {
    val store = LocalStore.current
    val google = store.music.sources.youtube
    val api = remember(google) { YouTubeVideos(store.platform) { google.youTubeAuth() } }
    key(session, store.saved.profile, nav.subscriptionsRevision, refresh) {
        var channels by remember { mutableStateOf(emptyList<YouTubeCreator>()) }
        var token by remember { mutableStateOf<String?>(null) }
        var request by remember { mutableIntStateOf(0) }
        var loading by remember { mutableStateOf(true) }
        var signedOut by remember { mutableStateOf(false) }
        LaunchedEffect(request) {
            loading = true
            try {
                val cursor = token
                val page = if (cursor == null) api.feed("FEchannels") else api.more(cursor, "browse")
                signedOut = page.loggedOut == true
                if (!signedOut) {
                    channels = (channels + page.channels).distinctBy { it.id }
                    if (api.lastError == null) token = page.next?.takeUnless { it == cursor }
                }
            } finally { loading = false }
        }
        val visible = if (signedOut) emptyList() else channels.ifEmpty {
            uploads.mapNotNull { v ->
                val id = v.channelId?.takeIf { it.validChannelId() } ?: return@mapNotNull null
                YouTubeCreator(id, v.channel ?: return@mapNotNull null, v.avatar)
            }.distinctBy { it.id }
        }
        androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            items(visible.size, key = { visible[it].id!! }) { index ->
                val creator = visible[index]
                Column(Modifier.width(84.dp).pressable(14.dp) { nav.push(Screen.ChannelOf(creator)) }.padding(5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ChannelAvatar(creator.name, creator.avatar, 56.dp)
                    Txt(creator.name, LocalType.current.small, Modifier, 1)
                }
            }
            if (loading) item { Txt(tr("Loading channels…"), LocalType.current.small, Modifier.padding(12.dp)) }
            else if (!signedOut && (token != null || api.lastError != null)) item {
                Button(if (api.lastError != null) tr("Try again") else tr("More")) { request++ }
            }
        }
    }
}
