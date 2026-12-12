package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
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

@Immutable data class YouTubeVideo(val id: String, val title: String, val channel: String?, val art: String?, val length: String?, val views: String?, val ago: String?, val live: Boolean)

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

/** YouTube's search, as its web page asks it without signing in. */
class YouTubeVideos(private val platform: Platform) {
    suspend fun search(query: String): List<YouTubeVideo> = try {
        val body = buildJsonObject {
            put("query", query)
            putJsonObject("context") { putJsonObject("client") { put("clientName", "WEB"); put("clientVersion", "2.20250101.00.00"); put("hl", platform.language.substringBefore('-').ifEmpty { "en" }) } }
        }.toString()
        val a = withTimeout(20_000) { platform.send("https://www.youtube.com/youtubei/v1/search?prettyPrint=false", mapOf("Content-Type" to "application/json"), body) }
        if (!a.ok) emptyList() else withContext(Dispatchers.Default) { videosIn(ytLax.parseToJsonElement(a.text)) }
    } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() }

    private fun videosIn(root: JsonElement): List<YouTubeVideo> {
        val out = ArrayList<YouTubeVideo>()
        fun walk(x: JsonElement) {
            when (x) {
                is JsonObject -> {
                    val v = x.o("videoRenderer")
                    if (v != null) {
                        val id = v.s("videoId") ?: return
                        val badges = v.toString()
                        out += YouTubeVideo(
                            id, v.o("title").text() ?: return, v.o("ownerText").text() ?: v.o("longBylineText").text(),
                            "https://i.ytimg.com/vi/$id/hqdefault.jpg", v.o("lengthText").text(), v.o("shortViewCountText").text() ?: v.o("viewCountText").text(),
                            v.o("publishedTimeText").text(), "BADGE_STYLE_TYPE_LIVE_NOW" in badges,
                        )
                    } else x.values.forEach(::walk)
                }
                is JsonArray -> x.forEach(::walk)
                else -> {}
            }
        }
        walk(root)
        return out.distinctBy { it.id }
    }
}

/** What YouTube's page opens on: a row of subjects to look through, as YouTube shows none to someone not signed in. */
private val youTubeTopics = listOf("Trending" to "trending today", "Music" to "new music video", "Movies" to "official trailer 2026", "Comedy" to "comedy", "Gaming" to "gaming", "News" to "news today live", "Cricket" to "cricket highlights", "Podcasts" to "podcast full episode", "Kids" to "kids cartoon", "Learning" to "explained")

/** YouTube, in the app: search, subjects, and each video played in the app's own player. */
@Composable
fun YouTubeScreen(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val yt = remember { YouTubeVideos(store.platform) }
    val query = remember { TextFieldState() }
    var asked by rememberSaveable { mutableStateOf(youTubeTopics.first().second) }
    var topic by rememberSaveable { mutableStateOf(youTubeTopics.first().first) }
    var videos by remember { mutableStateOf<List<YouTubeVideo>?>(null) }
    LaunchedEffect(asked) { videos = null; videos = yt.search(asked) }
    val edge = if (wide) 28.dp else 16.dp
    val grid = rememberLazyGridState()
    fun go() { val q = query.text.toString().trim(); if (q.isNotEmpty()) { topic = ""; asked = q } }
    LazyVerticalGrid(GridCells.Adaptive(if (wide) 300.dp else 280.dp), Modifier.fillMaxSize().ground(), grid,
        contentPadding = PaddingValues(start = edge, end = edge, bottom = 140.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.clearOfTop().padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(34.dp).background(Color(0xFFFF3B30), RoundedCornerShape(9.dp)), Alignment.Center) { Icon(Icons.play, 18.dp, Color.White) }
                    Txt("YouTube", type.hero.copy(fontSize = 30.sp))
                }
                Field(query, tr("Search YouTube"), Modifier.fillMaxWidth(), ImeAction.Search) { go() }
                androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(youTubeTopics.size) { i -> val (name, q) = youTubeTopics[i]; Chip(tr(name), topic == name) { topic = name; asked = q } }
                }
            }
        }
        val list = videos
        if (list == null) items(8) { Box(Modifier.fillMaxWidth().aspectRatio(16 / 9f).background(Ink.raised, RoundedCornerShape(14.dp))) }
        else if (list.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Txt(tr("Nothing came. Check the internet, or search for something else."), type.body, Modifier.padding(top = 30.dp), 3) }
        else items(list, key = { it.id }) { v -> VideoCard(v) { nav.push(playYouTube(store, v)) } }
    }
}

@Composable
private fun VideoCard(v: YouTubeVideo, onClick: () -> Unit) {
    val type = LocalType.current
    Column(Modifier.fillMaxWidth().pressable(14.dp, onClick = onClick), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16 / 9f)) {
            BoxWithConstraints(Modifier.fillMaxSize()) { Poster(youTubeTitle(v), maxWidth, maxHeight, Modifier, v.art, 14.dp) }
            val tag = if (v.live) tr("LIVE") else v.length
            if (tag != null) Txt(tag, type.small.copy(color = Color.White, fontSize = 11.sp), Modifier.align(Alignment.BottomEnd).padding(8.dp)
                .background(if (v.live) Color(0xFFFF3B30) else Color.Black.copy(alpha = .75f), RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
        }
        Txt(v.title, type.label, maxLines = 2)
        Txt(listOfNotNull(v.channel, v.views, v.ago).joinToString(" · "), type.small.copy(color = Ink.mute), maxLines = 1)
    }
}
