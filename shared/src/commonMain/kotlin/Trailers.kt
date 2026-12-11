package com.cinexdr

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.lazy.LazyListState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*

/**
 * A trailer, played as a title of its own (never in Keep watching, told to no tracker). Its data says where it is:
 * "imdb:vi…" (IMDb's video), "yt:…" (YouTube's), or a video's address.
 */
const val TRAILER = "trailer/Trailer"
val Title.trailer get() = source == TRAILER

/** The title [t]'s trailer, as a title to play. */
fun trailerTitle(t: Title): Title = Title(t.name, t.url, TRAILER, t.poster, t.posterHeaders, t.type, t.year)

/** The 11 letters of a YouTube video in its address, however it is written. */
fun youTubeId(url: String): String? =
    Regex("(?:youtu\\.be/|youtube(?:-nocookie)?\\.com/(?:.*[?&]v=|v/|embed/|shorts/|live/))([\\w-]{11})").find(url)?.groupValues?.get(1)

private val lax = Json { ignoreUnknownKeys = true }
private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
private fun JsonObject.o(k: String) = this[k] as? JsonObject
private fun JsonObject.all(k: String) = (this[k] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

/** Trailers' videos: IMDb's (up to 1080p) and YouTube's (an HD stream where it gives one, else 360p), found and made playable. */
class Trailers(private val platform: Platform) {
    private suspend fun post(url: String, headers: Map<String, String>, body: String): JsonObject? = try {
        val a = withTimeout(15_000) { platform.send(url, headers + ("Content-Type" to "application/json"), body) }
        if (a.ok) withContext(Dispatchers.Default) { lax.parseToJsonElement(a.text).jsonObject } else null
    } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }

    private suspend fun imdb(query: String) = post("https://caching.graphql.imdb.com/", mapOf("x-imdb-client-name" to "imdb-web-next-localized"), buildJsonObject { put("query", query) }.toString())?.o("data")

    /** The IMDb video of [imdb]'s trailer: its latest, else the first of its videos that is one. */
    suspend fun imdbVideo(imdb: String): String? {
        if (!Regex("tt\\d+").matches(imdb)) return null
        val t = imdb("{ title(id: \"$imdb\") { latestTrailer { id } primaryVideos(first: 10) { edges { node { id contentType { id } } } } } }")?.o("title") ?: return null
        return t.o("latestTrailer")?.s("id") ?: t.o("primaryVideos")?.all("edges")?.mapNotNull { it.o("node") }?.firstOrNull { it.o("contentType")?.s("id")?.endsWith(".trailer") == true }?.s("id")
    }

    /** An IMDb video's files: each size of it, and the stream that changes size with the connection. */
    private suspend fun imdbStreams(video: String): List<Stream> {
        if (!Regex("vi\\d+").matches(video)) return emptyList()
        return imdb("{ video(id: \"$video\") { playbackURLs { url videoMimeType videoDefinition } } }")?.o("video")?.all("playbackURLs").orEmpty().mapNotNull { p ->
            val url = p.s("url") ?: return@mapNotNull null
            val size = p.s("videoDefinition")?.let { Regex("\\d+").find(it)?.value?.toIntOrNull() ?: if (it == "DEF_SD") 240 else 0 } ?: 0
            if (p.s("videoMimeType") == "M3U8") Stream("IMDb", url, 0, "M3U8", emptyMap(), false) else Stream(if (size > 0) "IMDb ${size}p" else "IMDb", url, size, "VIDEO", emptyMap(), false)
        }
    }

    private suspend fun youTubePlayer(id: String, client: JsonObject, agent: String) =
        post("https://www.youtube.com/youtubei/v1/player?prettyPrint=false", mapOf("User-Agent" to agent), buildJsonObject { put("videoId", id); putJsonObject("context") { put("client", client) } }.toString())

    /**
     * A YouTube video as it plays without signing in: the HD stream its iPhone app is given where there is one, and the
     * 360p file with its sound (the larger files come without sound, and stop after their first part).
     */
    private suspend fun youTubeStreams(id: String): List<Stream> {
        if (!Regex("[\\w-]{11}").matches(id)) return emptyList()
        val out = ArrayList<Stream>()
        val ios = youTubePlayer(id, buildJsonObject { put("clientName", "IOS"); put("clientVersion", "20.10.4"); put("deviceModel", "iPhone16,2"); put("osName", "iPhone"); put("osVersion", "18.3.2.22D82"); put("hl", "en") },
            "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)")?.o("streamingData")
        // Counted as 1080 so that it comes before the small file; the player holds it to the size set.
        ios?.s("hlsManifestUrl")?.let { out += Stream("YouTube", it, 1080, "M3U8", emptyMap(), false) }
        fun small(o: JsonObject?) = o?.o("streamingData")?.all("formats")?.firstOrNull { (it["itag"] as? JsonPrimitive)?.intOrNull == 18 && it.s("url") != null }?.s("url")
        val file = small(ios?.let { JsonObject(mapOf("streamingData" to it)) })
            ?: small(youTubePlayer(id, buildJsonObject { put("clientName", "ANDROID_VR"); put("clientVersion", "1.62.27"); put("deviceModel", "Quest 3"); put("androidSdkVersion", 32); put("osName", "Android"); put("osVersion", "12L"); put("hl", "en") },
                "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"))
            ?: small(youTubePlayer(id, buildJsonObject { put("clientName", "ANDROID"); put("clientVersion", "20.10.38"); put("androidSdkVersion", 34); put("osName", "Android"); put("osVersion", "14"); put("hl", "en") },
                "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip"))
        file?.let { out += Stream("YouTube 360p", it, 360, "VIDEO", emptyMap(), false) }
        return out
    }

    /**
     * The trailer YouTube finds for [name]: the first of its answers whose name has the title's and says it is a trailer or
     * a teaser, no longer than five minutes. None where nothing is that sure.
     */
    suspend fun youTubeSearch(name: String, year: Int?, anime: Boolean): String? {
        val words = listOfNotNull(name, year?.toString(), if (anime) "PV" else "trailer").joinToString(" ")
        val o = post("https://www.youtube.com/youtubei/v1/search?prettyPrint=false", emptyMap(), buildJsonObject {
            put("query", words); putJsonObject("context") { putJsonObject("client") { put("clientName", "WEB"); put("clientVersion", "2.20250101.00.00"); put("hl", "en") } }
        }.toString()) ?: return null
        val plain = plainName(name)
        if (plain.isEmpty()) return null
        return videosIn(o).firstOrNull { (_, title, seconds) -> plainName(title).contains(plain) && trailerWords.containsMatchIn(title) && (seconds == null || seconds in 15..300) }?.first
    }
    private val trailerWords = Regex("(?i)trailer|teaser|\\bpv\\b|\\bcm\\b|preview|予告|预告|預告|예고|ตัวอย่าง|tráiler|bande[- ]annonce|fragman|трейлер")
    private fun plainName(x: String) = x.lowercase().replace("&", "and").filter { it.isLetterOrDigit() }
    /** Each video in a search's answer: its id, name and length in seconds. */
    private fun videosIn(e: JsonElement): List<Triple<String, String, Int?>> {
        val out = ArrayList<Triple<String, String, Int?>>()
        fun walk(x: JsonElement, depth: Int) {
            if (depth > 30 || out.size >= 20) return
            when (x) {
                is JsonObject -> {
                    val v = x.o("videoRenderer")
                    if (v != null) {
                        val id = v.s("videoId"); val title = v.o("title")?.all("runs")?.joinToString("") { it.s("text").orEmpty() }
                        val length = v.o("lengthText")?.s("simpleText")?.split(':')?.mapNotNull { it.toIntOrNull() }?.fold(0) { a, b -> a * 60 + b }
                        if (id != null && title != null) out += Triple(id, title, length)
                    } else x.values.forEach { walk(it, depth + 1) }
                }
                is JsonArray -> x.forEach { walk(it, depth + 1) }
                else -> {}
            }
        }
        walk(e, 0)
        return out
    }

    /** What a trailer's data plays. */
    suspend fun streams(data: String): Streams = when {
        data.startsWith("imdb:") -> Streams(imdbStreams(data.removePrefix("imdb:")), emptyList())
        data.startsWith("yt:") -> Streams(youTubeStreams(data.removePrefix("yt:")), emptyList())
        else -> directStreams(data)
    }
}

/** How a trailer was looked for: found to play ([data] and its [streams], [at] that time), or only a page to open ([page]), or neither. */
class TrailerFound(val data: String?, val streams: Streams?, val page: String?, val at: Long = 0)

/**
 * Plays the title's trailer here: IMDb's, else the one its source, TMDB, AniList or Cinemeta names on YouTube, else what
 * YouTube finds for its name. One that only YouTube's own page plays opens there (a television shows its address).
 * Looked for as the page opens: there is no button until there is a trailer, and none for a title that has none.
 * [round]: its icon alone in a circle, as the buttons beside it on a phone's title page.
 */
@Composable
fun TrailerButton(t: Title, d: Details?, nav: Nav, modifier: Modifier = Modifier, round: Boolean = false) {
    val store = LocalStore.current
    val found by produceState<TrailerFound?>(null, t.key, d != null) { if (d != null) value = store.trailerSoon(t, d).await() }
    val f = found ?: return
    val data = f.data; val page = f.page
    if (data == null && page == null) return
    fun go() {
        if (data != null) nav.push(Screen.Play(trailerTitle(t).copy(url = data), listOf(Episode(tr("Trailer"), null, null, data, null, null, null)), 0, 0, d?.background))
        else if (page != null && (store.platform.isTv || !store.platform.openPage(page))) nav.link = tr("Trailer") to page
    }
    if (round) androidx.compose.foundation.layout.Box(modifier.pressable(24.dp) { go() }.size(48.dp).background(Ink.raised, RoundedCornerShape(24.dp)), Alignment.Center) { Icon(Icons.film, 20.dp, Ink.ivory) }
    else Button(tr("Trailer"), Icons.film, modifier = modifier) { go() }
}

/** A title page's trailer in its picture: [showing] once its picture is there (the page's own fades), [muted] until its button is pressed. */
@Stable class Hero(val quiet: Boolean = true) { var showing by mutableStateOf(false); var muted by mutableStateOf(quiet) }

/**
 * [t]'s trailer, without sound unless set to start with it, where the setting has it so: found the seconds set after its page opens (not on mobile data, on a
 * device short of memory, or where there is no quiet player), and faded in once its picture shows. It plays each time the page opens, and goes when the page does.
 */
@Composable
fun HeroTrailer(t: Title, d: Details?, hero: Hero, modifier: Modifier, most: Int = 720, seen: () -> Boolean = { true }) {
    val store = LocalStore.current
    val on = store.prefs.heroTrailers && d != null && !t.read && t.type != "Live" && t.source != DIRECT && t.source != LIVE && !store.platform.lowMemory
    var found by remember(t.key) { mutableStateOf<List<Stream>?>(null) }
    LaunchedEffect(t.key, on) {
        if (!on || found != null) return@LaunchedEffect
        delay(store.prefs.trailerWait * 1000L)
        if (store.platform.metered) return@LaunchedEffect
        found = try { store.trailerStreams(t, d)?.links?.takeIf { it.isNotEmpty() } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
    }
    val links = found
    if (!on || links == null) return
    val player = store.platform.rememberPreview() ?: return
    LaunchedEffect(player, links) { player.mute(hero.muted); player.open(ranked(links, most).first(), emptyList(), 0, false, most, links) }
    // Scrolled out of sight, it waits, and goes on from where it was when it is back.
    LaunchedEffect(player) {
        var held = false
        snapshotFlow { seen() }.collect { s -> if (!s) { if (!player.ended) { player.pause(); held = true } } else if (held) { held = false; if (!player.playing && !player.ended) player.toggle() } }
    }
    LaunchedEffect(player, hero.muted) { player.mute(hero.muted) }
    LaunchedEffect(player) { snapshotFlow { player.showing && !player.ended && player.failure == null }.collect { hero.showing = it } }
    DisposableEffect(player) { onDispose { hero.showing = false; hero.muted = hero.quiet; player.release() } }
    val seen by animateFloatAsState(if (hero.showing) 1f else 0f, tween(700))
    store.platform.Video(player, modifier.graphicsLayer { alpha = seen })
}

/**
 * Sound on or off for a page's trailer, while it shows. [inRow]: as the round buttons beside it in a row of a television's
 * page, where a remote reaches it; [gone] is told when it goes as it has the focus, for the focus to go elsewhere.
 */
@Composable
fun HeroSound(hero: Hero, modifier: Modifier = Modifier, inRow: Boolean = false, gone: suspend () -> Unit = {}) {
    if (!hero.showing) return
    var focused by remember { mutableStateOf(false) }
    // Past the page's own scope, which goes with it.
    DisposableEffect(Unit) { onDispose { if (focused) kotlinx.coroutines.MainScope().launch { gone() } } }
    val r = if (inRow) 24.dp else 20.dp
    androidx.compose.foundation.layout.Box(modifier.onFocusChanged { focused = it.hasFocus }.pressable(r) { hero.muted = !hero.muted }.size(r * 2).background(if (inRow) Ink.raised else Ink.base.copy(alpha = .55f), RoundedCornerShape(r)), Alignment.Center) {
        Icon(if (hero.muted) Icons.mute else Icons.sound, if (inRow) 20.dp else 18.dp, Ink.ivory)
    }
}

/**
 * The picture at the top of a title's page on a phone: [art] from edge to edge, gone by where the words are; its trailer, as
 * wide as the screen beneath the status bar, fades in over it where one plays, its sound button at its corner.
 */
@Composable
fun PhoneHero(t: Title, d: Details?, w: Dp, h: Dp, art: String?, edge: Dp) {
    val store = LocalStore.current
    val hero = remember(t.key) { Hero(!store.prefs.trailerSound) }
    val fade by animateFloatAsState(if (hero.showing) 0f else 1f, tween(700))
    val top = barHeight(); val tall = w * 9f / 16f
    Box(Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent { drawContent(); drawRect(Brush.verticalGradient(.45f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn) }) {
        Poster(t, w, h, Modifier.graphicsLayer { alpha = fade }, url = art, radius = 0.dp)
        Box(Modifier.padding(top = top).size(w, tall).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent { drawContent(); drawRect(Brush.verticalGradient(.55f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn) }) {
            HeroTrailer(t, d, hero, Modifier.fillMaxSize())
        }
    }
    HeroSound(hero, Modifier.padding(start = w - edge - 40.dp, top = top + tall - 52.dp))
}

/**
 * A title's page, wide: the poster ([content]'s modifier for it) gone while its trailer plays behind the page
 * ([PageTrailer]); its sound button is across from the way back ([BackBar]), while the page's top is in sight.
 */
@Composable
fun WideHero(hero: Hero, content: @Composable (poster: Modifier) -> Unit) {
    val fade by animateFloatAsState(if (hero.showing) 0f else 1f, tween(700))
    content(Modifier.graphicsLayer { alpha = fade })
}

/**
 * A wide title page's trailer, behind the whole page as its art is: as wide as the page, faded where the words are and
 * downwards, going up with the page's top as it is scrolled; up to 1080p, as the screen is large; waiting while out of sight.
 */
@Composable
fun PageTrailer(t: Title, d: Details?, hero: Hero, page: LazyListState) {
    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).graphicsLayer {
        val top = page.firstVisibleItemIndex == 0
        translationY = if (top) -page.firstVisibleItemScrollOffset.toFloat() else 0f
        alpha = if (top) 1f else 0f
        compositingStrategy = CompositingStrategy.Offscreen
    }.drawWithContent {
        drawContent()
        val rtl = layoutDirection == LayoutDirection.Rtl
        drawRect(Brush.horizontalGradient(0f to Color.Black.copy(alpha = .3f), .6f to Color.Black, startX = if (rtl) size.width else 0f, endX = if (rtl) 0f else size.width), blendMode = BlendMode.DstIn)
        drawRect(Brush.verticalGradient(.5f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
    }) { HeroTrailer(t, d, hero, Modifier.fillMaxSize(), most = 1080, seen = { page.firstVisibleItemIndex == 0 }) }
}
