package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*

/** YouTube's videos, played in the app's own player: a title of this source, its data "yt:" and the video's id. */
const val YOUTUBE = "youtube/YouTube"

@Immutable data class YouTubeVideo(
    val id: String, val title: String, val channel: String?, val art: String?, val length: String?, val views: String?, val ago: String?, val live: Boolean,
    val avatar: String? = null, val short: Boolean = false,
)

fun youTubeTitle(v: YouTubeVideo) = Title(v.title, "yt:" + v.id, YOUTUBE, v.art ?: "https://i.ytimg.com/vi/${v.id}/hqdefault.jpg", null, "Movie")

/** The player opened on [v], where it was left. */
fun playYouTube(store: Store, v: YouTubeVideo): Screen {
    val t = youTubeTitle(v); val p = store.progress(t)
    return Screen.Play(t, listOf(Episode(v.title, null, null, t.url, null, null, null)), 0, p?.positionMs ?: 0)
}

/** What a YouTube title plays: NewPipe's streams, each size with its sound beside it; else YouTube's own small ones. */
suspend fun youTubeStreams(platform: Platform, trailers: Trailers, data: String): Streams {
    val id = data.removePrefix("yt:")
    val m = runCatching { platform.youTube(id) }.getOrNull()
    if (m != null && (m.videos.isNotEmpty() || m.live != null)) {
        val links = m.live?.let { listOf(Stream("YouTube " + tr("Live"), it, 1080, if (it.contains(".mpd")) "DASH" else "M3U8", emptyMap(), false, from = "YouTube")) }.orEmpty() + m.videos
        val subs = m.subtitles.map { Subtitle(it.lang ?: "Subtitles", it.url) }
        return Streams(links, subs)
    }
    return trailers.streams(data)
}

private val ytLax = Json { ignoreUnknownKeys = true }
private fun JsonElement?.o(k: String): JsonObject? = (this as? JsonObject)?.get(k) as? JsonObject
private fun JsonElement?.s(k: String): String? = ((this as? JsonObject)?.get(k) as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
private fun JsonObject?.text(): String? = this?.s("simpleText") ?: (this?.get("runs") as? JsonArray)?.joinToString("") { it.s("text").orEmpty() }?.ifEmpty { null }

/** A page of YouTube's search: its videos and Shorts, and the key to the next page. */
class YouTubeFound(val videos: List<YouTubeVideo>, val shorts: List<YouTubeVideo>, val next: String?)

/** YouTube's search, as its web page asks it without signing in. */
class YouTubeVideos(private val platform: Platform) {
    private suspend fun ask(body: JsonObjectBuilder.() -> Unit): JsonElement? = try {
        val b = buildJsonObject {
            body()
            putJsonObject("context") { putJsonObject("client") { put("clientName", "WEB"); put("clientVersion", "2.20250101.00.00"); put("hl", platform.language.substringBefore('-').ifEmpty { "en" }); put("gl", "IN") } }
        }.toString()
        val a = withTimeout(20_000) { platform.send("https://www.youtube.com/youtubei/v1/search?prettyPrint=false", mapOf("Content-Type" to "application/json"), b) }
        if (!a.ok) null else withContext(Dispatchers.Default) { ytLax.parseToJsonElement(a.text) }
    } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }

    suspend fun search(query: String): YouTubeFound = read(ask { put("query", query) })
    suspend fun more(token: String): YouTubeFound = read(ask { put("continuation", token) })

    private fun read(root: JsonElement?): YouTubeFound {
        root ?: return YouTubeFound(emptyList(), emptyList(), null)
        val out = ArrayList<YouTubeVideo>(); val shorts = ArrayList<YouTubeVideo>(); var next: String? = null
        fun biggest(t: JsonElement?) = ((t as? JsonObject)?.get("thumbnails") as? JsonArray)?.mapNotNull { it as? JsonObject }?.maxByOrNull { (it["width"] as? JsonPrimitive)?.intOrNull ?: 0 }?.s("url")
        fun walk(x: JsonElement) {
            when (x) {
                is JsonObject -> {
                    x.o("videoRenderer")?.let { v ->
                        val id = v.s("videoId") ?: return@let
                        val avatar = v.o("channelThumbnailSupportedRenderers").o("channelThumbnailWithLinkRenderer").o("thumbnail").let(::biggest)
                        out += YouTubeVideo(
                            id, v.o("title").text() ?: return@let, v.o("ownerText").text() ?: v.o("longBylineText").text(),
                            biggest(v.o("thumbnail"))?.substringBefore("?") ?: "https://i.ytimg.com/vi/$id/hq720.jpg", v.o("lengthText").text(),
                            v.o("shortViewCountText").text() ?: v.o("viewCountText").text(), v.o("publishedTimeText").text(),
                            "BADGE_STYLE_TYPE_LIVE_NOW" in v.toString(), avatar?.let { if (it.startsWith("//")) "https:$it" else it },
                        )
                        return
                    }
                    // Shorts: as the page lays them out now (a lockup), or as it did (a reel).
                    x.o("shortsLockupViewModel")?.let { sh ->
                        val id = sh.o("onTap").o("innertubeCommand").o("reelWatchEndpoint").s("videoId") ?: return@let
                        val title = sh.o("overlayMetadata").o("primaryText").s("content") ?: return@let
                        shorts += YouTubeVideo(id, title, null, "https://i.ytimg.com/vi/$id/oardefault.jpg", null, sh.o("overlayMetadata").o("secondaryText").s("content"), null, false, short = true)
                        return
                    }
                    x.o("reelItemRenderer")?.let { r ->
                        val id = r.s("videoId") ?: return@let
                        shorts += YouTubeVideo(id, r.o("headline").text() ?: return@let, null, "https://i.ytimg.com/vi/$id/oardefault.jpg", null, r.o("viewCountText").text(), null, false, short = true)
                        return
                    }
                    x.o("continuationItemRenderer")?.o("continuationEndpoint")?.o("continuationCommand")?.s("token")?.let { next = it }
                    x.values.forEach(::walk)
                }
                is JsonArray -> x.forEach(::walk)
                else -> {}
            }
        }
        walk(root)
        return YouTubeFound(out.distinctBy { it.id }, shorts.distinctBy { it.id }, next)
    }
}

/** What YouTube's page opens on: subjects to look through, as YouTube shows none to someone not signed in. */
private val youTubeTopics = listOf("All" to "trending india today", "Music" to "new hindi songs video", "Movies" to "official trailer 2026", "Live" to "live now", "Comedy" to "comedy video", "Gaming" to "gaming live", "News" to "news today", "Cricket" to "cricket highlights", "Podcasts" to "podcast full episode", "Tech" to "tech review", "Kids" to "kids cartoon")

/** YouTube, in the app, laid out as YouTube's own app: wide pictures edge to edge, the channel's face beside the name, Shorts in a row. */
@Composable
fun YouTubeScreen(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val yt = remember { YouTubeVideos(store.platform) }
    val query = remember { TextFieldState() }
    var asked by rememberSaveable { mutableStateOf(youTubeTopics.first().second) }
    var topic by rememberSaveable { mutableStateOf(youTubeTopics.first().first) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var videos by remember { mutableStateOf<List<YouTubeVideo>?>(null) }
    var shorts by remember { mutableStateOf<List<YouTubeVideo>>(emptyList()) }
    var next by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    LaunchedEffect(asked) { videos = null; shorts = emptyList(); val f = yt.search(asked); videos = f.videos; shorts = f.shorts; next = f.next }
    val grid = rememberLazyGridState()
    LaunchedEffect(grid, asked) {
        snapshotFlow { grid.layoutInfo.let { (it.visibleItemsInfo.lastOrNull()?.index ?: 0) >= it.totalItemsCount - 4 } }.collect { end ->
            val token = next
            if (end && token != null && !loading && videos != null) { loading = true; val f = yt.more(token); videos = (videos.orEmpty() + f.videos).distinctBy { it.id }; next = f.next; loading = false }
        }
    }
    fun go() { val q = query.text.toString().trim(); if (q.isNotEmpty()) { topic = ""; asked = q } }
    val edge = if (wide) 24.dp else 0.dp
    LazyVerticalGrid(GridCells.Adaptive(if (wide) 340.dp else 600.dp), Modifier.fillMaxSize().ground(), grid,
        contentPadding = PaddingValues(start = edge, end = edge, bottom = 140.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(if (wide) 28.dp else 22.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.clearOfTop().padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(width = 34.dp, height = 24.dp).background(Color(0xFFFF0033), RoundedCornerShape(7.dp)), Alignment.Center) { Icon(Icons.play, 14.dp, Color.White) }
                    Txt("YouTube", type.hero.copy(fontSize = 24.sp, letterSpacing = (-1).sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), Modifier.weight(1f))
                    Box(Modifier.size(42.dp).pressable(21.dp) { searching = !searching }, Alignment.Center) { Icon(if (searching) Icons.close else Icons.search, 22.dp, Ink.ivory) }
                }
                if (searching) Field(query, tr("Search YouTube"), Modifier.padding(horizontal = 16.dp).fillMaxWidth(), ImeAction.Search) { go() }
                androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(youTubeTopics.size) { i ->
                        val (name, q) = youTubeTopics[i]; val on = topic == name
                        Box(Modifier.pressable(8.dp) { topic = name; asked = q }.background(if (on) Ink.ivory else Ink.raised, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 7.dp)) {
                            Txt(tr(name), type.label.copy(fontSize = 14.sp, color = if (on) Ink.base else Ink.ivory))
                        }
                    }
                }
            }
        }
        val list = videos
        if (list == null) items(6) { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(16 / 9f).background(Ink.raised, RoundedCornerShape(if (wide) 14.dp else 0.dp)))
            Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { Box(Modifier.size(36.dp).background(Ink.raised, CircleShape)); Box(Modifier.weight(1f).height(36.dp).background(Ink.raised, RoundedCornerShape(6.dp))) }
        } }
        else if (list.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Txt(tr("Nothing came. Check the internet, or search for something else."), type.body, Modifier.padding(30.dp), 3) }
        else list.forEachIndexed { i, v ->
            item(key = v.id) { VideoCard(v, wide) { nav.push(playYouTube(store, v)) } }
            // Shorts after the second video, as YouTube puts them.
            if (i == 1 && shorts.isNotEmpty()) item(key = "shorts", span = { GridItemSpan(maxLineSpan) }) { ShortsRow(shorts) { nav.push(playYouTube(store, it)) } }
        }
        if (loading) item(span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.fillMaxWidth().padding(20.dp), Alignment.Center) { Busy() } }
    }
}

@Composable
private fun VideoCard(v: YouTubeVideo, wide: Boolean, onClick: () -> Unit) {
    val type = LocalType.current
    Column(Modifier.fillMaxWidth().pressable(if (wide) 14.dp else 0.dp, onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16 / 9f)) {
            BoxWithConstraints(Modifier.fillMaxSize()) { Poster(youTubeTitle(v), maxWidth, maxHeight, Modifier, v.art, if (wide) 14.dp else 0.dp) }
            val tag = if (v.live) tr("LIVE") else v.length
            if (tag != null) Txt(tag, type.small.copy(color = Color.White, fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), Modifier.align(Alignment.BottomEnd).padding(8.dp)
                .background(if (v.live) Color(0xFFCC0000) else Color.Black.copy(alpha = .8f), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
        }
        Row(Modifier.fillMaxWidth().padding(start = if (wide) 0.dp else 12.dp, end = 12.dp, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (v.avatar != null) Poster(Title(v.channel ?: "", v.avatar, YOUTUBE, v.avatar), 36.dp, 36.dp, Modifier, v.avatar, 18.dp)
            else Box(Modifier.size(36.dp).background(Ink.raised, CircleShape), Alignment.Center) { Txt(v.channel?.take(1).orEmpty(), type.label) }
            Column(Modifier.weight(1f)) {
                Txt(v.title, type.label.copy(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), maxLines = 2)
                Txt(listOfNotNull(v.channel, v.views, v.ago).joinToString(" · "), type.small.copy(color = Ink.mute, fontSize = 12.sp), Modifier.padding(top = 3.dp), maxLines = 2)
            }
        }
    }
}

/** Shorts: tall pictures in a row, their names over them. */
@Composable
private fun ShortsRow(shorts: List<YouTubeVideo>, play: (YouTubeVideo) -> Unit) {
    val type = LocalType.current
    Column(Modifier.padding(vertical = 4.dp)) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(22.dp).background(Color(0xFFFF0033), RoundedCornerShape(6.dp)), Alignment.Center) { Icon(Icons.play, 11.dp, Color.White) }
            Txt("Shorts", type.row.copy(fontSize = 19.sp))
        }
        androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(shorts.size) { i ->
                val v = shorts[i]
                Box(Modifier.width(160.dp).height(284.dp).pressable(12.dp) { play(v) }) {
                    Poster(youTubeTitle(v), 160.dp, 284.dp, Modifier, v.art, 12.dp)
                    Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(0f to Color.Transparent, .6f to Color.Transparent, 1f to Color.Black.copy(alpha = .8f)), RoundedCornerShape(12.dp)))
                    Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
                        Txt(v.title, type.label.copy(color = Color.White, fontSize = 14.sp), maxLines = 2)
                        v.views?.let { Txt(it, type.small.copy(color = Color.White.copy(alpha = .8f), fontSize = 12.sp), maxLines = 1) }
                    }
                }
            }
        }
    }
}
