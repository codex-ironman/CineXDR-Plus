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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import kotlinx.serialization.json.*

/** YouTube's videos, played in the app's own player: a title of this source, its data "yt:" and the video's id. */
const val YOUTUBE = "youtube/YouTube"

@Immutable data class YouTubeVideo(
    val id: String, val title: String, val channel: String?, val art: String?, val length: String?, val views: String?, val ago: String?, val live: Boolean,
    val avatar: String? = null, val short: Boolean = false, val channelId: String? = null,
)

fun youTubeTitle(v: YouTubeVideo) = Title(v.title, "yt:" + v.id, YOUTUBE, v.art ?: "https://i.ytimg.com/vi/${v.id}/hqdefault.jpg", null, "Movie")

/** The player opened on [v], where it was left. */
fun playYouTube(store: Store, v: YouTubeVideo): Screen {
    val t = youTubeTitle(v); val p = store.progress(t)
    return Screen.Play(t, listOf(Episode(v.title, null, null, t.url, null, null, null)), 0, p?.positionMs ?: 0)
}

/** Bound each extraction independently so an unavailable client cannot block the next one. */
internal suspend fun youtubeAttempt(platform: Platform, id: String, client: String, height: Int,
    cookie: suspend () -> String?, quick: suspend (String) -> Streams?): Streams? {
    val start = platform.now()
    val result = try {
        kotlinx.coroutines.withTimeoutOrNull(if (client == "visionOS") 14000L else 26000L) {
            when (client) {
                "InnerTubeX" -> platform.youTubeVideo(id, height, cookie())?.let { (v, a) ->
                    val audio = a?.takeIf { it.url != v.url }?.let { listOf(AudioFile(tr("Original"), it.url)) }.orEmpty()
                    Streams(listOf(Stream("YouTube HD", v.url, height, "VIDEO", v.headers, false, audio = audio, from = "YouTube")), emptyList())
                }
                "visionOS" -> quick(id)
                else -> platform.youTube(id)?.let { m ->
                    val live = m.live?.let { Stream("YouTube " + tr("Live"), it, 1080, if (it.contains(".mpd")) "DASH" else "M3U8", emptyMap(), false, from = "YouTube") }
                    Streams(listOfNotNull(live) + m.videos, m.subtitles.map { Subtitle(it.lang ?: "Subtitles", it.url) })
                }
            }
        }
    } catch (e: CancellationException) {
        // A cancelled prefetch can fail independently of the screen that awaited it.
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        null
    } catch (e: Exception) {
        println("CineXDR-YT $id $client extraction failed: ${e::class.simpleName}")
        null
    }
    println("CineXDR-YT $id $client extraction=${platform.now() - start}ms links=${result?.links?.size ?: 0}")
    return result?.takeIf { it.links.isNotEmpty() }?.let { r -> r.copy(links = r.links.map { it.copy(youtubeClient = client) }) }
}

internal val youtubeClients = listOf("visionOS", "NewPipe", "InnerTubeX")

suspend fun youTubeStreams(platform: Platform, trailers: Trailers, data: String, height: Int = 1080,
    cookie: suspend () -> String? = { null }, quick: suspend (String) -> Streams? = { null }): Streams {
    val id = data.removePrefix("yt:")
    for (client in youtubeClients) youtubeAttempt(platform, id, client, height, cookie, quick)?.let { return it }
    return trailers.streams(data)
}

private val ytLax = Json { ignoreUnknownKeys = true }
private fun JsonElement?.o(k: String): JsonObject? = (this as? JsonObject)?.get(k) as? JsonObject
private fun JsonElement?.s(k: String): String? = ((this as? JsonObject)?.get(k) as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
private fun JsonObject?.text(): String? = this?.s("simpleText") ?: (this?.get("runs") as? JsonArray)?.joinToString("") { it.s("text").orEmpty() }?.ifEmpty { null }

/** A page of YouTube's search: its videos and Shorts, and the key to the next page. */
class YouTubeFound(val videos: List<YouTubeVideo>, val shorts: List<YouTubeVideo>, val next: String?, val endpoint: String = "search",
    /** YouTube's own word on whether it took the asker as signed in; null where it didn't say. */ val loggedOut: Boolean? = null,
    val channels: List<YouTubeCreator> = emptyList())

/** YouTube's search and, signed in with Google (in Music), the person's own feed and subscriptions, as YouTube's web page asks them. */
class YouTubeVideos(private val platform: Platform, private val auth: suspend () -> Map<String, String>? = { null }) {
    /** Why the last ask brought nothing: its HTTP code, or what went wrong. */
    var lastError: String? = null; private set
    private suspend fun ask(endpoint: String, signed: Boolean, publicChannel: Boolean = false, body: JsonObjectBuilder.() -> Unit): JsonElement? = try {
        val mine = if (signed) auth() else null
        val subscription = endpoint == "subscription/subscribe"
        if (((endpoint == "browse" && !publicChannel) || subscription) && mine == null) throw IllegalStateException(tr("Sign in again"))
        val b = buildJsonObject {
            body()
            putJsonObject("context") { putJsonObject("client") { put("clientName", "WEB"); put("clientVersion", "2.20251208.01.00"); put("hl", platform.language.substringBefore('-').ifEmpty { "en" }); mine?.get("X-Goog-Visitor-Id")?.let { put("visitorData", it) } } }
        }.toString()
        val headers = buildMap {
            put("Content-Type", "application/json"); put("Origin", "https://www.youtube.com"); put("Referer", "https://www.youtube.com/")
            put("X-YouTube-Client-Name", "1"); put("X-YouTube-Client-Version", "2.20251208.01.00")
            put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36")
            mine?.let { putAll(it) }
        }
        val a = withTimeout(20_000) { platform.send("https://www.youtube.com/youtubei/v1/$endpoint?prettyPrint=false", headers, b) }
        lastError = if (a.ok) null else "HTTP ${a.code}"
        println("CineXDR-YT $endpoint signed=${mine != null} -> ${a.code}")
        // The sign-in refused (ended, say): asked again as anyone, so something comes.
        if (!a.ok && mine != null && (endpoint != "browse" || publicChannel) && !subscription) ask(endpoint, false, publicChannel, body)
        else if (!a.ok) null else withContext(Dispatchers.Default) { ytLax.parseToJsonElement(a.text) }
    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        lastError = "Timeout"
        null
    } catch (e: CancellationException) { throw e } catch (t: Throwable) { lastError = t.message ?: t::class.simpleName; null }

    /** Only called on a user tap. Never replay this request signed out. */
    suspend fun subscribe(channel: YouTubeChannel, videoId: String?): Boolean {
        if (!channel.id.validChannelId()) return false
        val result = ask("subscription/subscribe", true) {
            putJsonArray("channelIds") { add(channel.id) }
            channel.params?.let { put("params", it) }
        } ?: return false
        if (subscriptionConfirmed(result, channel.id)) return true
        // Some responses acknowledge the request without returning the new button state.
        if (videoId == null) {
            val response = ask("browse", true, publicChannel = true) { put("browseId", channel.id) }
            return channelButton(response.o("header"), channel.id)?.subscribed == true
        }
        return watch(videoId).channel?.let { it.id == channel.id && it.subscribed == true } == true
    }

    /** Channel uploads are public even when personalized feeds require signing in. */
    suspend fun uploads(creator: YouTubeCreator, section: UploadSection, token: String? = null): ChannelUploadPage? {
        val id = creator.id?.takeIf { it.validChannelId() } ?: return null
        val root = ask("browse", true, publicChannel = true) {
            if (token == null) { put("browseId", id); put("params", section.params) }
            else put("continuation", token)
        } as? JsonObject ?: return null
        if ("error" in root) return null
        return withContext(Dispatchers.Default) {
            val meta = root.o("metadata").o("channelMetadataRenderer")
            if (meta.s("externalId")?.let { it != id } == true) return@withContext null
            val avatar = (meta.o("avatar")?.get("thumbnails") as? JsonArray)?.lastOrNull().s("url")
            val owner = creator.copy(name = meta.s("title") ?: creator.name,
                avatar = avatar?.let { if (it.startsWith("//")) "https:$it" else it } ?: creator.avatar)
            val content = if (token == null) channelContent(root) else root
            val raw = parseVideos(content, "browse")
            val chosen = if (section == UploadSection.Shorts) raw.shorts + raw.videos else raw.videos
            val uploads = chosen.distinctBy { it.id }.filter { it.channelId == null || it.channelId == id }.map {
                it.copy(channelId = id, channel = owner.name, avatar = owner.avatar)
            }
            ChannelUploadPage(owner, YouTubeFound(uploads, emptyList(), raw.next, "browse"), channelButton(root["header"], id))
        }
    }

    suspend fun search(query: String): YouTubeFound = read(ask("search", true) { put("query", query) }, "search")
    /** The person's own: YouTube's home (recommended for them) or their subscriptions' newest; empty when not signed in. */
    suspend fun feed(browseId: String): YouTubeFound = read(ask("browse", true) { put("browseId", browseId) }, "browse")
    /** The watch page's own: what plays next, the channel's face and following, the video's words and counts. */
    suspend fun watch(id: String): YouTubeAbout {
        val root = ask("next", true) { put("videoId", id) }
        return withContext(Dispatchers.Default) { parseWatch(root, id) }
    }
    private fun parseWatch(root: JsonElement?, id: String): YouTubeAbout {
        fun find(x: JsonElement?, key: String): JsonObject? = when (x) {
            is JsonObject -> x[key] as? JsonObject ?: x.values.firstNotNullOfOrNull { find(it, key) }
            is JsonArray -> x.firstNotNullOfOrNull { find(it, key) }
            else -> null
        }
        val secondary = find(root, "videoSecondaryInfoRenderer")
        val owner = find(secondary, "videoOwnerRenderer")
        val avatar = ((owner?.o("thumbnail")?.get("thumbnails")) as? JsonArray)?.mapNotNull { it as? JsonObject }?.maxByOrNull { (it["width"] as? JsonPrimitive)?.intOrNull ?: 0 }?.s("url")
        val primary = find(root, "videoPrimaryInfoRenderer")
        val views = primary.o("viewCount").o("videoViewCountRenderer").let { it.o("shortViewCount").text() ?: it.o("viewCount").text() }
        val date = primary.o("relativeDateText").text() ?: primary.o("dateText").text()
        val words = secondary.o("attributedDescription").s("content")
        val next = parseVideos(root?.let { find(it, "secondaryResults") ?: it }, "next").videos.filter { it.id != id }
        return YouTubeAbout(next, avatar?.let { if (it.startsWith("//")) "https:$it" else it }, owner.o("subscriberCountText").text(), words, views, date, watchChannel(secondary), owner.o("title").text())
    }
    suspend fun more(token: String, endpoint: String = "search"): YouTubeFound = read(ask(endpoint, true) { put("continuation", token) }, endpoint)

    private suspend fun read(root: JsonElement?, endpoint: String): YouTubeFound =
        withContext(Dispatchers.Default) { parseVideos(root, endpoint) }

    private fun parseVideos(root: JsonElement?, endpoint: String): YouTubeFound {
        root ?: return YouTubeFound(emptyList(), emptyList(), null, endpoint)
        val channels = ArrayList<YouTubeCreator>()
        val out = ArrayList<YouTubeVideo>(); val shorts = ArrayList<YouTubeVideo>(); var next: String? = null
        fun biggest(t: JsonElement?) = ((t as? JsonObject)?.get("thumbnails") as? JsonArray)?.mapNotNull { it as? JsonObject }?.maxByOrNull { (it["width"] as? JsonPrimitive)?.intOrNull ?: 0 }?.s("url")
        fun walk(x: JsonElement) {
            when (x) {
                is JsonObject -> {
                    (x.o("channelRenderer") ?: x.o("gridChannelRenderer"))?.let { c ->
                        val id = (c.s("channelId") ?: uploaderId(c.o("navigationEndpoint")))?.takeIf { it.validChannelId() } ?: return
                        val avatar = biggest(c.o("thumbnail"))?.let { if (it.startsWith("//")) "https:$it" else it }
                        channels += YouTubeCreator(id, c.o("title").text() ?: return, avatar, c.o("subscriberCountText").text())
                        return
                    }
                    (x.o("videoRenderer") ?: x.o("gridVideoRenderer"))?.let { v ->
                        val id = v.s("videoId") ?: return@let
                        val avatar = v.o("channelThumbnailSupportedRenderers").o("channelThumbnailWithLinkRenderer").o("thumbnail").let(::biggest)
                        out += YouTubeVideo(
                            id, v.o("title").text() ?: return@let, v.o("ownerText").text() ?: v.o("longBylineText").text() ?: v.o("shortBylineText").text(),
                            biggest(v.o("thumbnail"))?.substringBefore("?") ?: "https://i.ytimg.com/vi/$id/hq720.jpg", v.o("lengthText").text(),
                            v.o("shortViewCountText").text() ?: v.o("viewCountText").text(), v.o("publishedTimeText").text(),
                            "BADGE_STYLE_TYPE_LIVE_NOW" in v.toString(), avatar?.let { if (it.startsWith("//")) "https:$it" else it },
                            channelId = uploaderId(v["ownerText"] ?: v["longBylineText"] ?: v["shortBylineText"]),
                        )
                        return
                    }
                    // What plays next, as the watch page listed it.
                    x.o("compactVideoRenderer")?.let { v ->
                        val id = v.s("videoId") ?: return@let
                        val avatar = biggest(v.o("channelThumbnail"))
                        out += YouTubeVideo(id, v.o("title").text() ?: return@let, v.o("longBylineText").text() ?: v.o("shortBylineText").text(),
                            biggest(v.o("thumbnail"))?.substringBefore("?") ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg", v.o("lengthText").text(),
                            v.o("shortViewCountText").text() ?: v.o("viewCountText").text(), v.o("publishedTimeText").text(), "LIVE" in (v["badges"]?.toString() ?: ""),
                            avatar?.let { if (it.startsWith("//")) "https:$it" else it }, channelId = uploaderId(v["longBylineText"] ?: v["shortBylineText"]))
                        return
                    }
                    // A video as YouTube's home lays them out now (a lockup): its picture, its channel's face, its lines.
                    x.o("lockupViewModel")?.let { l ->
                        val id = l.s("contentId") ?: return
                        val meta = l.o("metadata").o("lockupMetadataViewModel") ?: l.o("metadata").o("lockupMetadataViewModelV2")
                        val title = meta.o("title").s("content") ?: return
                        val rows = ((meta.o("metadata").o("contentMetadataViewModel")?.get("metadataRows")) as? JsonArray).orEmpty().map { row ->
                            ((row as? JsonObject)?.get("metadataParts") as? JsonArray).orEmpty().mapNotNull { it.o("text").s("content") }
                        }
                        if (id.validChannelId() && l.s("contentType") in listOf(null, "LOCKUP_CONTENT_TYPE_CHANNEL")) {
                            val images = l.o("contentImage").o("avatarViewModel").o("image")?.get("sources") as? JsonArray
                            channels += YouTubeCreator(id, title, images?.lastOrNull().s("url")?.let { if (it.startsWith("//")) "https:$it" else it }, rows.firstOrNull()?.firstOrNull())
                            return
                        }
                        if (l.s("contentType") != "LOCKUP_CONTENT_TYPE_VIDEO") return
                        val img = l.o("contentImage").o("thumbnailViewModel")
                        val badges = ArrayList<Pair<String, String?>>()
                        fun badge(e: JsonElement) { when (e) { is JsonObject -> { e.o("thumbnailBadgeViewModel")?.let { b -> b.s("text")?.let { badges += it to b.s("badgeStyle") } }; e.values.forEach(::badge) }; is JsonArray -> e.forEach(::badge); else -> {} } }
                        img?.get("overlays")?.let(::badge)
                        fun src(o: JsonObject?) = ((o?.get("sources")) as? JsonArray)?.mapNotNull { it as? JsonObject }?.maxByOrNull { (it["width"] as? JsonPrimitive)?.intOrNull ?: 0 }?.s("url")
                        val avatar = src(meta.o("image").o("decoratedAvatarViewModel").o("avatar").o("avatarViewModel").o("image"))
                        val live = badges.any { it.second?.contains("LIVE") == true || it.first.equals("LIVE", true) }
                        val views = rows.getOrNull(1)?.getOrNull(0); val ago = rows.getOrNull(1)?.getOrNull(1)
                        out += YouTubeVideo(id, title, rows.getOrNull(0)?.getOrNull(0), src(img.o("image"))?.substringBefore("?") ?: "https://i.ytimg.com/vi/$id/hq720.jpg",
                            badges.firstOrNull { Regex("^\\d+(:\\d+)+$").matches(it.first) }?.first, views, ago, live, avatar?.let { if (it.startsWith("//")) "https:$it" else it }, channelId = uploaderId(meta))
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
        val gone = ((root.o("responseContext").o("mainAppWebResponseContext"))?.get("loggedOut") as? JsonPrimitive)?.booleanOrNull
        println("CineXDR-YT $endpoint: ${out.size} videos, ${channels.size} channels, loggedOut=$gone")
        return YouTubeFound(out.distinctBy { it.id }, shorts.distinctBy { it.id }, next, endpoint, gone, channels.distinctBy { it.id })
    }
}

/** What YouTube's page opens on: subjects to look through, as YouTube shows none to someone not signed in. */
private val youTubeTopics = listOf("All" to "trending india today", "Music" to "new hindi songs video", "Movies" to "official trailer 2026", "Live" to "live now", "Comedy" to "comedy video", "Gaming" to "gaming live", "News" to "news today", "Cricket" to "cricket highlights", "Podcasts" to "podcast full episode", "Tech" to "tech review", "Kids" to "kids cartoon")

/** YouTube, in the app, laid out as YouTube's own app: wide pictures edge to edge, the channel's face beside the name, Shorts in a row. */
@Composable
fun YouTubeScreen(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val google = store.music.sources.youtube
    val yt = remember { YouTubeVideos(store.platform) { google.youTubeAuth() } }
    val scope = rememberCoroutineScope()
    val query = remember { TextFieldState() }
    val suggestionCache = remember(google.sessionRevision, store.saved.profile) { SuggestionCache() }
    val mine = google.signedIn
    val topics = if (mine) listOf("For you" to "@home", "Subscriptions" to "@subs") + youTubeTopics.drop(1) else youTubeTopics
    var asked by rememberSaveable { mutableStateOf(topics.first().second) }
    var topic by rememberSaveable { mutableStateOf(topics.first().first) }
    LaunchedEffect(mine) {
        if ((mine && topic == youTubeTopics.first().first) || (!mine && asked in listOf("@home", "@subs"))) {
            topic = topics.first().first
            asked = topics.first().second
        }
    }
    var endpoint by remember(asked, google.sessionRevision, store.saved.profile) { mutableStateOf("search") }
    var feedNote by remember(asked, google.sessionRevision, store.saved.profile) { mutableStateOf<String?>(null) }
    var feedSignedOut by remember(asked, google.sessionRevision, store.saved.profile) { mutableStateOf(false) }
    var again by remember { mutableIntStateOf(0) }
    // Reads whether the person is signed in, and their picture.
    LaunchedEffect(Unit) { runCatching { google.loadAccount() } }
    LaunchedEffect(Unit) { google.warmYouTube() }
    var searching by rememberSaveable { mutableStateOf(false) }
    var videos by remember(asked, google.sessionRevision, store.saved.profile) { mutableStateOf<List<YouTubeVideo>?>(null) }
    var creators by remember(asked, google.sessionRevision, store.saved.profile) { mutableStateOf(emptyList<YouTubeCreator>()) }
    var shorts by remember(asked, google.sessionRevision, store.saved.profile) { mutableStateOf<List<YouTubeVideo>>(emptyList()) }
    var next by remember(asked, google.sessionRevision, store.saved.profile) { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    val impressions = store.videoImpressions.forAccount(store.saved.profile, google.sessionRevision)
    val home = asked == "@home" || (asked == youTubeTopics.first().second && topic == youTubeTopics.first().first)
    fun homeOrder(page: List<YouTubeVideo>): List<YouTubeVideo> =
        if (store.prefs.history && home) page.unwatchedFirst(store.saved.marks, impressions.snapshot()) else page
    var refreshing by remember(asked, again, google.sessionRevision, store.saved.profile) { mutableStateOf(true) }
    val (pulls, pullMark) = rememberPull(refreshing) { if (!refreshing) again++ }
    LaunchedEffect(asked, again, google.sessionRevision, store.saved.profile) {
        loading = false
        try {
            var f = when (asked) {
                "@home" -> yt.feed("FEwhat_to_watch")
                "@subs" -> yt.feed("FEsubscriptions")
                else -> yt.search(asked)
            }
            val personal = asked == "@home" || asked == "@subs"
            if (asked == "@subs" && f.loggedOut != true && f.videos.isEmpty() && f.shorts.isEmpty()) {
                f.next?.let { f = yt.more(it, f.endpoint) }
            }
            if (asked != "@subs" && f.videos.isEmpty() && !videos.isNullOrEmpty()) {
                store.notice = tr("Your feed couldn't be read ({1})", yt.lastError ?: tr("empty"))
                return@LaunchedEffect
            }
            feedSignedOut = personal && f.loggedOut == true
            feedNote = when {
                !personal -> null
                f.loggedOut == true -> tr("YouTube didn't accept your Google sign-in, so this isn't your own feed. Sign out and sign in again.")
                asked == "@subs" && f.videos.isEmpty() && f.shorts.isEmpty() ->
                    if (yt.lastError != null) tr("Couldn't load subscriptions. Pull down to retry.") else tr("No recent subscription videos found.")
                f.videos.isEmpty() && asked != "@subs" -> tr("Your feed couldn't be read ({1}): popular videos instead.", yt.lastError ?: tr("empty"))
                else -> null
            }
            if (asked == "@subs" && f.loggedOut == true) f = YouTubeFound(emptyList(), emptyList(), null, "browse", true)
            if (f.videos.isEmpty() && asked == "@home") f = yt.search(youTubeTopics.first().second)

            // Some home requests return the very same page. Try one continuation on manual refresh.
            val token = f.next
            if (home && token != null && !videos.isNullOrEmpty()) {
                val previous = videos.orEmpty().mapTo(hashSetOf()) { it.id }
                if (f.videos.all { it.id in previous }) {
                    val more = yt.more(token, f.endpoint)
                    val fresh = more.videos.filterNot { it.id in previous }
                    if (fresh.isNotEmpty()) {
                        f = YouTubeFound(fresh + f.videos, (more.shorts + f.shorts).distinctBy { it.id },
                            more.next, f.endpoint, f.loggedOut)
                    }
                }
            }
            creators = if (personal) emptyList() else f.channels
            videos = homeOrder(f.videos)
            shorts = homeOrder(f.shorts)
            next = f.next
            endpoint = f.endpoint
        } finally {
            refreshing = false
        }
    }
    val grid = rememberLazyGridState()
    // Preload just the most visible video's URLs after scrolling settles, never its media bytes.
    if (store.prefs.early) LaunchedEffect(grid, asked, again, google.sessionRevision, store.saved.profile) {
        snapshotFlow {
            if (searching || refreshing || grid.isScrollInProgress || nav.stack.isNotEmpty() || nav.mini != null) null
            else {
                val layout = grid.layoutInfo
                val item = layout.visibleItemsInfo.filter { (it.key as? String)?.startsWith("video:") == true }
                    .maxByOrNull { minOf(it.offset.y + it.size.height, layout.viewportEndOffset) -
                        maxOf(it.offset.y, layout.viewportStartOffset) }
                (item?.key as? String)?.removePrefix("video:")
            }
        }.collectLatest { id ->
            if (id == null) return@collectLatest
            kotlinx.coroutines.delay(if (store.platform.mobileData) 650L else 300L)
            if (videos?.any { it.id == id && !it.live } == true) {
                google.warmVideo(id, idle = true)
            }
        }
    }
    if (home && store.prefs.history) LaunchedEffect(grid, asked, again, google.sessionRevision, store.saved.profile) {
        snapshotFlow {
            if (videos == null) emptyList() else grid.layoutInfo.visibleItemsInfo.mapNotNull { item ->
                (item.key as? String)?.takeIf { it.startsWith("video:") }?.removePrefix("video:")
            }
        }.collect { ids -> ids.forEach(impressions::record) }
    }
    LaunchedEffect(grid, asked, again, google.sessionRevision, store.saved.profile) {
        val seen = mutableSetOf<String>()
        var duplicatePages = 0
        snapshotFlow {
            val layout = grid.layoutInfo
            val last = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
            next?.takeIf { !refreshing && videos != null && last >= 0 && last >= layout.totalItemsCount - 4 }
        }.collect { token ->
            if (token == null || !seen.add(token)) return@collect
            loading = true
            try {
                val f = yt.more(token, endpoint)
                val before = videos.orEmpty()
                val combined = (before + homeOrder(f.videos)).distinctBy { it.id }
                videos = combined
                if (asked != "@home" && asked != "@subs") creators = (creators + f.channels).distinctBy { it.id }
                shorts = (shorts + f.shorts).distinctBy { it.id }
                duplicatePages = if (combined.size == before.size) duplicatePages + 1 else 0
                next = f.next?.takeIf { duplicatePages < 3 && it !in seen }
            } finally { loading = false }
        }
    }
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    var focusSearch by remember { mutableStateOf(false) }
    val threshold = with(androidx.compose.ui.platform.LocalDensity.current) { 64.dp.roundToPx() }
    val scrolled by remember(grid, threshold) { derivedStateOf {
        grid.firstVisibleItemIndex > 0 || grid.firstVisibleItemScrollOffset >= threshold
    } }
    val edge = if (wide) 24.dp else 0.dp
    fun go(value: String) {
        val q = value.trim()
        if (q.isEmpty()) return
        query.edit { replace(0, length, q) }
        focus.clearFocus()
        searching = false
        topic = ""
        asked = q
        scope.launch { grid.scrollToItem(0) }
    }
    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(GridCells.Adaptive(if (wide) 340.dp else 600.dp), Modifier.fillMaxSize().ground().then(pulls), grid,
            contentPadding = PaddingValues(start = edge, end = edge, bottom = 140.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(if (wide) 28.dp else 22.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.clearOfTop().padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(width = 34.dp, height = 24.dp).background(Color(0xFFFF0033), RoundedCornerShape(7.dp)), Alignment.Center) { Icon(Icons.play, 14.dp, Color.White) }
                        Txt("YouTube", type.hero.copy(fontSize = 24.sp, letterSpacing = (-1).sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), Modifier.weight(1f))
                        if (!mine) Box(Modifier.pressable(16.dp) { scope.launch { if (!google.signIn()) store.notice = tr("Not signed in") } }.background(Ink.raised, RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 6.dp)) {
                            Txt(tr("Sign in"), type.label.copy(fontSize = 13.sp))
                        }
                        google.account?.second?.takeIf { mine }?.let { pic -> Poster(Title("", pic, YOUTUBE, pic), 30.dp, 30.dp, Modifier, pic, 15.dp) }
                        Box(Modifier.size(42.dp).pressable(21.dp) { searching = !searching; focusSearch = searching }, Alignment.Center) { Icon(if (searching) Icons.close else Icons.search, 22.dp, Ink.ivory) }
                    }
                    if (searching) {
                        Field(query, tr("Search YouTube"), Modifier.padding(horizontal = 16.dp).fillMaxWidth().focusRequester(requester),
                            ImeAction.Search, icon = Icons.search, onClear = { query.edit { replace(0, length, "") } }) { go(query.text.toString()) }
                        LaunchedEffect(focusSearch) {
                            if (focusSearch) { requester.requestFocus(); focusSearch = false }
                        }
                        val history = store.saved.history
                        val local = remember(history, videos, store.prefs.history) {
                            buildList<String> {
                                if (store.prefs.history) history.filter { it.title.source == YOUTUBE }.forEach { add(it.title.name) }
                                videos.orEmpty().take(80).forEach { video ->
                                    add(video.title)
                                    video.channel?.let { add(it) }
                                }
                            }
                        }
                        SearchSuggestions(query.text.toString().trim(), local, suggestionCache, 16.dp) { go(it) }
                    }
                    androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(topics.size) { i ->
                            val (name, q) = topics[i]; val on = topic == name
                            Box(Modifier.pressable(8.dp) {
                                focus.clearFocus()
                                searching = false
                                if (asked == q) again++
                                topic = name
                                asked = q
                            }.background(if (on) Ink.ivory else Ink.raised, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 7.dp)) {
                                Txt(tr(name), type.label.copy(fontSize = 14.sp, color = if (on) Ink.base else Ink.ivory))
                            }
                        }
                    }
                }
            }
            val list = videos
            if (asked == "@subs" && mine) item(key = "subscriptions", span = { GridItemSpan(maxLineSpan) }) {
                SubscriptionChannels(nav, again, google.sessionRevision, videos.orEmpty() + shorts)
            }
            for (creator in creators) item(key = "creator:${creator.id}", span = { GridItemSpan(maxLineSpan) }) {
                CreatorRow(creator) { nav.push(Screen.ChannelOf(creator)) }
            }
            feedNote?.let { n -> item(key = "note", span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.padding(horizontal = 12.dp).background(Ink.raised, RoundedCornerShape(12.dp)).padding(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Txt(n, type.small, Modifier.weight(1f), 3)
                    if (feedSignedOut || (asked == "@subs" && yt.lastError in listOf("HTTP 401", "HTTP 403", tr("Sign in again")))) Box(Modifier.pressable(14.dp) { scope.launch { google.signOut(); if (google.signIn()) again++ } }.background(Ink.pandan, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 6.dp)) { Txt(tr("Sign in again"), type.small.copy(color = Ink.on)) }
                }
            } }
            if (list == null) items(6) { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.fillMaxWidth().aspectRatio(16 / 9f).background(Ink.raised, RoundedCornerShape(if (wide) 14.dp else 0.dp)))
                Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { Box(Modifier.size(36.dp).background(Ink.raised, CircleShape)); Box(Modifier.weight(1f).height(36.dp).background(Ink.raised, RoundedCornerShape(6.dp))) }
            } }
            else if (list.isEmpty() && asked == "@subs") {
                if (shorts.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { ShortsRow(shorts) { nav.push(Screen.YouTubeWatch(it)) } }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth(), Alignment.Center) {
                        Button(tr("Open subscriptions in YouTube")) { store.platform.openPage("https://www.youtube.com/feed/subscriptions") }
                    }
                }
            }
            else if (list.isEmpty() && creators.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Txt(tr("Nothing came. Check the internet, or search for something else."), type.body, Modifier.padding(30.dp), 3) }
            else list.forEachIndexed { i, v ->
                item(key = "video:${v.id}") { VideoCard(v, wide, { nav.push(Screen.ChannelOf(YouTubeCreator(v.channelId, v.channel.orEmpty(), v.avatar), v.id)) }) { nav.push(Screen.YouTubeWatch(v)) } }
                // Shorts after the second video, as YouTube puts them.
                if (i == minOf(1, list.lastIndex) && shorts.isNotEmpty()) item(key = "shorts", span = { GridItemSpan(maxLineSpan) }) { ShortsRow(shorts) { nav.push(Screen.YouTubeWatch(it)) } }
            }
            if (loading) item(span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.fillMaxWidth().padding(20.dp), Alignment.Center) { Busy() } }
        }
        pullMark()
        if (scrolled) FeedCapsule(
            home = {
                focus.clearFocus()
                focusSearch = false
                searching = false
                query.edit { replace(0, length, "") }
                if (asked == topics.first().second) again++
                topic = topics.first().first
                asked = topics.first().second
                scope.launch { grid.scrollToItem(0) }
            },
            search = {
                scope.launch {
                    grid.scrollToItem(0)
                    searching = true
                    focusSearch = true
                }
            }
        )
    }
}

/** As a finger comes down on a video its streams are asked for, so its page plays at once. */
@Composable
internal fun Modifier.warmsYouTube(id: String): Modifier {
    val yt = LocalStore.current.music.sources.youtube
    return pointerInput(id) {
        awaitEachGesture {
            val down = awaitFirstDown(false, androidx.compose.ui.input.pointer.PointerEventPass.Initial)
            yt.warmVideo(id)
            while (true) {
                val change = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Final)
                    .changes.firstOrNull { it.id == down.id } ?: break
                if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                    yt.cancelWarmVideo(id)
                    break
                }
                if (!change.pressed) break
            }
        }
    }
}

@Composable
internal fun VideoCard(v: YouTubeVideo, wide: Boolean, onChannel: (() -> Unit)? = null, onClick: () -> Unit) {
    val type = LocalType.current
    // Edge to edge on a phone, as YouTube's own; a card in the Cinema design.
    val card = Ink.cinema && !wide; val round = if (card) Ink.round else if (wide) 14.dp else 0.dp
    Column(Modifier.fillMaxWidth().warmsYouTube(v.id).pressable(round, onClick = onClick)) {
        Box(Modifier.padding(horizontal = if (card) 12.dp else 0.dp).fillMaxWidth().aspectRatio(16 / 9f)) {
            BoxWithConstraints(Modifier.fillMaxSize()) { Poster(youTubeTitle(v), maxWidth, maxHeight, Modifier, v.art, round) }
            val tag = if (v.live) tr("LIVE") else v.length
            if (tag != null) Txt(tag, type.small.copy(color = Color.White, fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), Modifier.align(Alignment.BottomEnd).padding(8.dp)
                .background(if (v.live) Color(0xFFCC0000) else Color.Black.copy(alpha = .8f), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
        }
        Row(Modifier.fillMaxWidth().padding(start = if (wide) 0.dp else 12.dp, end = 12.dp, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val link = if (onChannel != null) Modifier.pressable(18.dp, onClick = onChannel) else Modifier
            Box(link) { ChannelAvatar(v.channel.orEmpty(), v.avatar, 36.dp) }
            Column(Modifier.weight(1f)) {
                Txt(v.title, type.label.copy(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), maxLines = 2)
                Txt(listOfNotNull(v.channel, v.views, v.ago).joinToString(" · "), type.small.copy(color = Ink.mute, fontSize = 12.sp), Modifier.then(if (onChannel != null) Modifier.pressable(6.dp, onClick = onChannel) else Modifier).padding(top = 3.dp, bottom = 5.dp), maxLines = 2)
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
                Box(Modifier.width(160.dp).height(284.dp).warmsYouTube(v.id).pressable(12.dp) { play(v) }) {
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
