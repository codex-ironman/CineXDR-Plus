package com.cinexdr

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

/*
 * YouTube Music, built in: its home, search, albums, artists and playlists, read from music.youtube.com's own
 * InnerTube answers (as the web player asks, without signing in), and each song's sound from YouTube (NewPipe's
 * extractor where the platform has it, else the VR app's audio). How the answers are read follows BitChord
 * (github.com/kushagrasinghx/BitChord, GPL-3.0), written again for CineXDR+.
 */

private val ytLax = Json { ignoreUnknownKeys = true }
private fun JsonElement?.o(k: String): JsonObject? = (this as? JsonObject)?.get(k) as? JsonObject
private fun JsonElement?.a(k: String): JsonArray? = (this as? JsonObject)?.get(k) as? JsonArray
private fun JsonElement?.s(k: String): String? = ((this as? JsonObject)?.get(k) as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
/** The words of a "runs" text, joined. */
private fun JsonObject?.runs(): String = this?.a("runs")?.joinToString("") { it.s("text").orEmpty() }?.trim() ?: this.s("simpleText").orEmpty()
/** The largest of a list of pictures, asked a size up where Google's address lets it. */
private fun JsonArray?.best(): String? {
    val t = this?.mapNotNull { it as? JsonObject }?.maxByOrNull { (it["width"] as? JsonPrimitive)?.intOrNull ?: 0 } ?: return null
    val url = t.s("url") ?: return null
    return url.replace(Regex("=w\\d+-h\\d+"), "=w544-h544")
}
private fun JsonArray?.square(): Boolean {
    val t = this?.mapNotNull { it as? JsonObject }?.lastOrNull() ?: return true
    val w = (t["width"] as? JsonPrimitive)?.intOrNull ?: return true; val h = (t["height"] as? JsonPrimitive)?.intOrNull ?: return true
    return w == h
}
/** Every object under [name] anywhere in [root]. */
private fun collect(root: JsonElement?, name: String, out: MutableList<JsonObject> = ArrayList()): List<JsonObject> {
    when (root) {
        is JsonObject -> { (root[name] as? JsonObject)?.let(out::add); root.values.forEach { collect(it, name, out) } }
        is JsonArray -> root.forEach { collect(it, name, out) }
        else -> {}
    }
    return out
}
private val clock = Regex("^\\d{1,2}(:\\d{2}){1,2}$")
private fun msOf(text: String?): Long = text?.takeIf { clock.matches(it) }?.split(':')?.fold(0L) { a, b -> a * 60 + (b.toLongOrNull() ?: 0) }?.times(1000) ?: 0L
private val kindWords = setOf("song", "video", "album", "single", "ep", "playlist", "artist", "episode", "podcast", "profile", "station")
private val tally = Regex("(?i)^[\\d.,]+[KMB]? (plays|views|subscribers|monthly audience)$")

class YouTubeMusic(private val platform: Platform, private val region: () -> String? = { null }) : MusicSource {
    override val id = "ytmusic"
    override val name = "YouTube Music"
    override suspend fun onYouTube(t: Song) = this to t

    private var visitor: String? = null

    // ---- the person's Google account (YouTube Music signed in) ----
    private var cookie by androidx.compose.runtime.mutableStateOf<String?>(null)
    private var cookieRead = false
    private suspend fun cookie(): String? { if (!cookieRead) { cookie = platform.secret("ytm-cookie"); cookieRead = true }; return cookie }
    var account by androidx.compose.runtime.mutableStateOf<Pair<String, String?>?>(null); private set
    var sessionRevision by androidx.compose.runtime.mutableIntStateOf(0)
        private set
    val signedIn get() = cookie != null
    /** Google's own sign-in page (on Android); what it leaves is kept, and Music is the person's own after it. */
    suspend fun signIn(): Boolean {
        val c = platform.googleSignIn() ?: return false
        if (sapisid(c) == null) return false
        changeSession(c)
        runCatching { loadAccount() }
        return signedIn
    }

    suspend fun signOut() = changeSession(null)

    private suspend fun changeSession(value: String?) {
        sessionLock.withLock {
            platform.keepSecret("ytm-cookie", value)
            sessions.clear()
            cookie = value
            cookieRead = true
            account = null
            visitorRequest?.cancel()
            visitorRequest = null
            visitor = null
            homeToken = null
            sessionRevision++
        }
    }

    suspend fun loadAccount() {
        if (cookie() == null) return
        val o = post("account/account_menu") {}
        val h = collect(o, "activeAccountHeaderRenderer").firstOrNull()
        account = h?.let { (it.o("accountName").runs().ifBlank { null } ?: return@let null) to it.o("accountPhoto").a("thumbnails").best() }
    }
    private fun sapisid(c: String): String? = c.split(';').map { it.trim() }.firstNotNullOfOrNull { kv ->
        val n = kv.substringBefore('='); if (n == "SAPISID" || n == "__Secure-3PAPISID") kv.substringAfter('=').ifEmpty { null } else null
    }
    /** The Google sign-in's cookie, if any (read once). */
    suspend fun cookieNow(): String? = cookie()
    /** What YouTube's own site is asked with for the same Google account (its feed of recommendations); null when not signed in. */
    suspend fun youTubeAuth(): Map<String, String>? {
        return signedHeaders("https://www.youtube.com")
    }

    private val sessionLock = kotlinx.coroutines.sync.Mutex()
    private val sessions = mutableMapOf<String, Pair<Long, YouTubeSession>>()
    private suspend fun signedHeaders(origin: String): Map<String, String>? {
        val c = cookie() ?: return null
        val session = sessionLock.withLock {
            sessions[origin]?.takeIf { platform.now() - it.first < 900_000 }?.second ?: run {
                val html = try {
                    kotlinx.coroutines.withTimeoutOrNull(5000L) {
                        platform.send("$origin/", mapOf("Cookie" to c, "User-Agent" to "Mozilla/5.0 Chrome/141.0.0.0 Safari/537.36"), null)
                            .takeIf { it.ok }?.text
                    }
                } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                val parsed = withContext(Dispatchers.Default) { YouTubeSession.parse(html.orEmpty()) }
                val timestamp1 = "__Secure-1PSIDTS=" in c
                val timestamp3 = "__Secure-3PSIDTS=" in c
                println("CineXDR-YT $origin visitor=${parsed.visitor != null} user=${parsed.user != null} 1PSIDTS=$timestamp1 3PSIDTS=$timestamp3")
                if (cookie == c && html != null) sessions[origin] = platform.now() to parsed
                parsed
            }
        }
        if (cookie != c) return null
        val auth = authHeader(c, origin, session.user) ?: return null
        return buildMap {
            put("Cookie", c)
            put("Authorization", auth)
            put("X-Goog-AuthUser", session.index)
            put("X-Origin", origin)
            put("X-Youtube-Bootstrap-Logged-In", "true")
            session.visitor?.let { put("X-Goog-Visitor-Id", it) }
            session.page?.let { put("X-Goog-PageId", it) }
        }
    }
    /** As Google's own pages sign each ask now: a hash for each of its three sign-in cookies that is there (yt-dlp does the same). */
    private fun authHeader(c: String, origin: String, user: String?): String? {
        val jar = c.split(';').map { it.trim() }.associate { it.substringBefore('=') to it.substringAfter('=') }
        val t = platform.now() / 1000
        val parts = listOf("SAPISIDHASH" to (jar["SAPISID"] ?: jar["__Secure-3PAPISID"]), "SAPISID1PHASH" to jar["__Secure-1PAPISID"], "SAPISID3PHASH" to jar["__Secure-3PAPISID"])
            .mapNotNull { (name, v) -> v?.ifEmpty { null }?.let { "$name " + youtubeSignature(t, it, origin, user) } }
        return parts.joinToString(" ").ifEmpty { null }
    }

    private suspend fun post(endpoint: String, extra: JsonObjectBuilder.() -> Unit): JsonObject {
        val signed = signedHeaders("https://music.youtube.com")
        val feedVisitor = signed?.get("X-Goog-Visitor-Id") ?: visitor
        val body = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", "WEB_REMIX"); put("clientVersion", "1.20250101.01.00")
                    put("hl", lang()); country()?.let { put("gl", it) }
                    feedVisitor?.let { put("visitorData", it) }
                }
                putJsonObject("user") { put("lockedSafetyMode", false) }
            }
            extra()
        }.toString()
        val headers = buildMap {
            put("Content-Type", "application/json"); put("Origin", "https://music.youtube.com"); put("Referer", "https://music.youtube.com/")
            put("X-YouTube-Client-Name", "67"); put("X-YouTube-Client-Version", "1.20250101.01.00")
            put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36")
            feedVisitor?.let { put("X-Goog-Visitor-Id", it) }
            signed?.let { putAll(it) }
        }
        val a = kotlinx.coroutines.withTimeoutOrNull(20_000) { platform.send("https://music.youtube.com/youtubei/v1/$endpoint?prettyPrint=false", headers, body) }
            ?: throw MusicError(tr("The source failed"))
        if (a.code == 401 && signed != null && signed["Cookie"] == cookie) { signOut(); throw MusicError(tr("Your Google sign-in ended. Sign in again")) }
        if (!a.ok) throw MusicError(tr("YouTube Music answered {1}", a.code))
        val o = withContext(Dispatchers.Default) { ytLax.parseToJsonElement(a.text).jsonObject }
        if (visitor == null) visitor = o.o("responseContext").s("visitorData")
        return o
    }
    private fun lang() = platform.language.substringBefore('-').ifEmpty { "en" }
    private fun country() = region()?.uppercase()?.takeIf { it.length == 2 }

    // ---- reading the answers ----

    private fun kindOf(browseId: String, pageType: String?): MusicKind? = when {
        pageType?.contains("ALBUM") == true || browseId.startsWith("MPRE") -> MusicKind.Album
        pageType?.contains("ARTIST") == true || browseId.startsWith("UC") -> MusicKind.Artist
        pageType?.contains("PLAYLIST") == true || browseId.startsWith("VL") || browseId.startsWith("PL") || browseId.startsWith("RD") -> MusicKind.Playlist
        else -> null
    }

    /** The artist (and their page) and album in a row's lines. */
    private class Credits(var artist: String? = null, var artistId: String? = null, var album: String? = null, var albumId: String? = null, val names: MutableList<String> = ArrayList())
    private fun credits(runs: List<JsonElement>): Credits {
        val c = Credits()
        for (r in runs) {
            val b = r.o("navigationEndpoint").o("browseEndpoint") ?: continue
            val id = b.s("browseId") ?: continue
            val type = b.o("browseEndpointContextSupportedConfigs").o("browseEndpointContextMusicConfig").s("pageType")
            val text = r.s("text") ?: continue
            when (kindOf(id, type)) {
                MusicKind.Artist -> { c.names += text; if (c.artistId == null) { c.artist = text; c.artistId = id } }
                MusicKind.Album -> if (c.albumId == null) { c.album = text; c.albumId = id }
                else -> {}
            }
        }
        return c
    }

    /** A song's row (search, an album, a playlist, a shelf), or null where it isn't one that plays. */
    private fun rowSong(r: JsonObject?, page: Credits? = null): Song? {
        r ?: return null
        val videoId = r.o("playlistItemData").s("videoId")
            ?: r.o("overlay").o("musicItemThumbnailOverlayRenderer").o("content").o("musicPlayButtonRenderer").o("playNavigationEndpoint").o("watchEndpoint").s("videoId")
            ?: return null
        val columns = r.a("flexColumns").orEmpty()
        val title = columns.getOrNull(0).o("musicResponsiveListItemFlexColumnRenderer").o("text").runs()
        if (title.isBlank()) return null
        val subRuns = columns.getOrNull(1).o("musicResponsiveListItemFlexColumnRenderer").o("text").a("runs").orEmpty()
        val parts = subRuns.joinToString("") { it.s("text").orEmpty() }.split(" • ").map { it.trim() }.filter { it.isNotEmpty() }
        val time = parts.lastOrNull { clock.matches(it) }
            ?: r.a("fixedColumns").orEmpty().firstNotNullOfOrNull { it.o("musicResponsiveListItemFixedColumnRenderer").o("text").runs().takeIf { t -> clock.matches(t) } }
        val c = credits(columns.flatMap { it.o("musicResponsiveListItemFlexColumnRenderer").o("text").a("runs").orEmpty() })
        val plainArtist = parts.firstOrNull { !clock.matches(it) && it.lowercase() !in kindWords && !tally.matches(it) }
        val art = r.o("thumbnail").o("musicThumbnailRenderer").o("thumbnail").a("thumbnails")
        val isVideo = parts.firstOrNull()?.lowercase() == "video"
        return Song(
            id = videoId, title = title, source = id,
            artist = c.names.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: plainArtist ?: page?.artist,
            artistId = c.artistId ?: page?.artistId, album = c.album ?: page?.album, albumId = c.albumId ?: page?.albumId,
            art = art.best(), ms = msOf(time), keepable = true,
            genre = if (isVideo || !art.square()) "video" else null,
        )
    }

    /** A card: an album, artist or playlist to open, or a song to play. */
    private fun card(r: JsonObject?): Pair<MusicItem?, Song?>? {
        r ?: return null
        val title = r.o("title").runs().ifBlank { return null }
        val nav = r.o("navigationEndpoint")
        val browse = nav.o("browseEndpoint")
        val browseId = browse.s("browseId")
        val art = r.o("thumbnailRenderer").o("musicThumbnailRenderer").o("thumbnail").a("thumbnails").best()
        val sub = r.o("subtitle").runs().ifBlank { null }
        val videoId = nav.o("watchEndpoint").s("videoId") ?: browseId?.takeIf { it.startsWith("MPED") }?.removePrefix("MPED")
        if (browseId != null && !browseId.startsWith("MPED")) {
            val kind = kindOf(browseId, browse.o("browseEndpointContextSupportedConfigs").o("browseEndpointContextMusicConfig").s("pageType")) ?: return null
            return MusicItem(kind, browseId, title, id, sub, art) to null
        }
        if (videoId != null) {
            val c = credits(r.o("subtitle").a("runs").orEmpty())
            val artist = c.names.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: sub?.split(" • ")?.firstOrNull { it.lowercase() !in kindWords && !tally.matches(it) }
            return null to Song(videoId, title, id, artist, c.artistId, c.album, c.albumId, art, keepable = true)
        }
        return null
    }

    /** An artist with no song beside them (a chart's "Top artists"). */
    private fun artistRow(r: JsonObject?): MusicItem? {
        val b = r?.o("navigationEndpoint").o("browseEndpoint") ?: return null
        val idd = b.s("browseId")?.takeIf { it.startsWith("UC") } ?: return null
        val name = r.a("flexColumns")?.getOrNull(0).o("musicResponsiveListItemFlexColumnRenderer").o("text").runs().ifBlank { return null }
        return MusicItem(MusicKind.Artist, idd, name, id, r.a("flexColumns")?.getOrNull(1).o("musicResponsiveListItemFlexColumnRenderer").o("text").runs().ifBlank { null },
            r.o("thumbnail").o("musicThumbnailRenderer").o("thumbnail").a("thumbnails").best())
    }

    private fun shelvesOf(sections: List<JsonElement>): List<MusicShelf> = sections.mapNotNull { section ->
        section.o("musicCarouselShelfRenderer")?.let { car ->
            val title = car.o("header").o("musicCarouselShelfBasicHeaderRenderer").o("title").runs().ifBlank { tr("For you") }
            val songs = ArrayList<Song>(); val items = ArrayList<MusicItem>()
            for (c in car.a("contents").orEmpty()) {
                card(c.o("musicTwoRowItemRenderer"))?.let { (i, s) -> i?.let(items::add); s?.let(songs::add) }
                    ?: rowSong(c.o("musicResponsiveListItemRenderer"))?.let(songs::add)
                    ?: artistRow(c.o("musicResponsiveListItemRenderer"))?.let(items::add)
            }
            if (songs.isEmpty() && items.isEmpty()) null
            else MusicShelf(title, songs, items, round = items.isNotEmpty() && items.all { it.kind == MusicKind.Artist })
        } ?: section.o("musicShelfRenderer")?.let { shelf ->
            val songs = shelf.a("contents").orEmpty().mapNotNull { rowSong(it.o("musicResponsiveListItemRenderer")) }
            if (songs.isEmpty()) null else MusicShelf(shelf.o("title").runs().ifBlank { tr("For you") }, songs)
        }
    }

    private fun sectionList(o: JsonObject): JsonObject? {
        val tabs = o.o("contents").o("singleColumnBrowseResultsRenderer").a("tabs").orEmpty()
        val selected = tabs.firstOrNull { it.o("tabRenderer").s("selected") == "true" } ?: tabs.firstOrNull()
        return selected.o("tabRenderer").o("content").o("sectionListRenderer")
    }

    private fun tabSections(o: JsonObject) = sectionList(o).a("contents").orEmpty()

    private fun continuation(section: JsonObject?): String? =
        section.a("continuations")?.firstOrNull().o("nextContinuationData").s("continuation")
            ?: section.a("contents")?.lastOrNull().o("continuationItemRenderer")
                .o("continuationEndpoint").o("continuationCommand").s("token")

    internal var homeToken: String? = null
        private set
    private var homeRevision = 0
    override suspend fun home() = personalizedHome(emptyList(), emptyList())

    internal suspend fun personalizedHome(recent: List<Song>, liked: List<Song>, shown: Set<String> = emptySet()): List<MusicShelf> = kotlinx.coroutines.coroutineScope {
        val revision = ++homeRevision
        val session = sessionRevision
        homeToken = null
        val mine = async { if (cookie() != null) runCatching { library() }.getOrDefault(emptyList()) else emptyList() }
        val moods = async { runCatching { moods() }.getOrNull() }
        if (cookie() != null && account == null) launch { runCatching { loadAccount() } }
        val o = post("browse") { put("browseId", "FEmusic_home") }
        val loggedOut = o.o("responseContext").o("mainAppWebResponseContext").s("loggedOut")?.toBooleanStrictOrNull()
        println("CineXDR-YT music home signed=$signedIn loggedOut=$loggedOut")
        if (signedIn && loggedOut == true) throw MusicError(tr("Your Google sign-in ended. Sign in again"))
        val sections = tabSections(o)
        val shelves = shelvesOf(sections)
        val m = moods.await()
        val library = mine.await()
        if (revision == homeRevision && session == sessionRevision) homeToken = continuation(sectionList(o))
        // Keep history and likes in the order returned by Music.
        val picks = musicRecommendations(library, shelves, recent, liked, shown)
        picks.take(1) + library + listOfNotNull(m) + picks.drop(1)
    }

    /** The next part of home, as YouTube Music gives it on scrolling; empty at its end. */
    suspend fun more(): List<MusicShelf> {
        val token = homeToken ?: return emptyList()
        val revision = homeRevision
        val o = post("browse") { put("continuation", token) }
        val c = o.o("continuationContents").o("sectionListContinuation")
        if (homeToken != token || revision != homeRevision) return emptyList()
        homeToken = continuation(c)?.takeUnless { it == token }
        return shelvesOf(c.a("contents").orEmpty())
    }

    /** The person's own: songs they liked, their playlists, what they played lately. */
    private suspend fun library(): List<MusicShelf> = kotlinx.coroutines.coroutineScope {
        val liked = async { runCatching { collect(post("browse") { put("browseId", "FEmusic_liked_videos") }, "musicResponsiveListItemRenderer").mapNotNull { rowSong(it) } }.getOrDefault(emptyList()) }
        val lists = async { runCatching { collect(post("browse") { put("browseId", "FEmusic_liked_playlists") }, "musicTwoRowItemRenderer").mapNotNull { card(it)?.first } }.getOrDefault(emptyList()) }
        val history = async { runCatching { collect(post("browse") { put("browseId", "FEmusic_history") }, "musicResponsiveListItemRenderer").mapNotNull { rowSong(it) } }.getOrDefault(emptyList()) }
        listOfNotNull(
            history.await().distinctBy { it.id }.take(40).takeIf { it.isNotEmpty() }?.let { MusicShelf(tr("Recently played"), it) },
            liked.await().take(40).takeIf { it.isNotEmpty() }?.let { MusicShelf(tr("Your likes"), it) },
            lists.await().distinctBy { it.key }.takeIf { it.isNotEmpty() }?.let { MusicShelf(tr("Your playlists"), items = it) },
        )
    }

    /** Moods and genres, as coloured tiles: their colour rides in [MusicItem.sub]. */
    private suspend fun moods(): MusicShelf? {
        val o = post("browse") { put("browseId", "FEmusic_moods_and_genres") }
        val tiles = collect(o, "musicNavigationButtonRenderer").mapNotNull { b ->
            val name = b.o("buttonText").runs().ifBlank { return@mapNotNull null }
            val e = b.o("clickCommand").o("browseEndpoint") ?: return@mapNotNull null
            val colour = (b.o("solid")?.get("leftStripeColor") as? JsonPrimitive)?.longOrNull
            MusicItem(MusicKind.Genre, (e.s("browseId") ?: return@mapNotNull null) + "|" + e.s("params").orEmpty(), name, id, colour?.let { "#" + (it and 0xFFFFFF).toString(16).padStart(6, '0') })
        }.distinctBy { it.name }.take(24)
        return if (tiles.isEmpty()) null else MusicShelf(tr("Find your mood"), items = tiles)
    }

    override suspend fun search(query: String): MusicFound {
        val o = post("search") { put("query", query) }
        val tracks = ArrayList<Song>(); val albums = ArrayList<MusicItem>(); val artists = ArrayList<MusicItem>(); val playlists = ArrayList<MusicItem>()
        // The top result's card first.
        for (top in collect(o, "musicCardShelfRenderer")) {
            val title = top.o("title").runs()
            val nav = top.o("title").a("runs")?.firstOrNull().o("navigationEndpoint")
            val browse = nav.o("browseEndpoint")
            val art = top.o("thumbnail").o("musicThumbnailRenderer").o("thumbnail").a("thumbnails").best()
            val sub = top.o("subtitle").runs().ifBlank { null }
            val vid = nav.o("watchEndpoint").s("videoId")
            if (vid != null) tracks += Song(vid, title, id, credits(top.o("subtitle").a("runs").orEmpty()).artist ?: sub?.split(" • ")?.getOrNull(1), art = art, keepable = true)
            browse?.s("browseId")?.let { b ->
                when (kindOf(b, browse.o("browseEndpointContextSupportedConfigs").o("browseEndpointContextMusicConfig").s("pageType"))) {
                    MusicKind.Artist -> artists += MusicItem(MusicKind.Artist, b, title, id, sub, art)
                    MusicKind.Album -> albums += MusicItem(MusicKind.Album, b, title, id, sub, art)
                    MusicKind.Playlist -> playlists += MusicItem(MusicKind.Playlist, b, title, id, sub, art)
                    else -> {}
                }
            }
            collect(top.a("contents"), "musicResponsiveListItemRenderer").mapNotNullTo(tracks) { rowSong(it) }
        }
        for (shelf in collect(o, "musicShelfRenderer")) for (row in shelf.a("contents").orEmpty()) {
            val r = row.o("musicResponsiveListItemRenderer") ?: continue
            rowSong(r)?.let { if (it.genre != "video" || tracks.size < 3) tracks += it; continue }
            val b = r.o("navigationEndpoint").o("browseEndpoint") ?: continue
            val bid = b.s("browseId") ?: continue
            val name = r.a("flexColumns")?.getOrNull(0).o("musicResponsiveListItemFlexColumnRenderer").o("text").runs().ifBlank { continue }
            val sub = r.a("flexColumns")?.getOrNull(1).o("musicResponsiveListItemFlexColumnRenderer").o("text").runs().ifBlank { null }
            val art = r.o("thumbnail").o("musicThumbnailRenderer").o("thumbnail").a("thumbnails").best()
            when (kindOf(bid, b.o("browseEndpointContextSupportedConfigs").o("browseEndpointContextMusicConfig").s("pageType"))) {
                MusicKind.Artist -> artists += MusicItem(MusicKind.Artist, bid, name, id, sub, art)
                MusicKind.Album -> albums += MusicItem(MusicKind.Album, bid, name, id, sub, art)
                MusicKind.Playlist -> playlists += MusicItem(MusicKind.Playlist, bid, name, id, sub, art)
                else -> {}
            }
        }
        return MusicFound(tracks.distinctBy { it.id }, albums.distinctBy { it.id }, artists.distinctBy { it.id }, playlists.distinctBy { it.id })
    }

    override suspend fun page(item: MusicItem): MusicPage {
        if (item.kind == MusicKind.Genre && '|' in item.id) {
            val (b, params) = item.id.split('|', limit = 2)
            val o = post("browse") { put("browseId", b); if (params.isNotEmpty()) put("params", params) }
            val lists = collect(o, "musicTwoRowItemRenderer").mapNotNull { card(it)?.first }.distinctBy { it.id }
            val songs = collect(o, "musicResponsiveListItemRenderer").mapNotNull { rowSong(it) }
            return MusicPage(item, songs, null, null, lists.filter { it.kind == MusicKind.Album }, lists.filter { it.kind != MusicKind.Album })
        }
        val browseId = if (item.kind == MusicKind.Playlist && !item.id.startsWith("VL") && !item.id.startsWith("RD")) "VL" + item.id else item.id
        val o = post("browse") { put("browseId", browseId) }
        return when (item.kind) {
            MusicKind.Artist -> artistPage(item, o)
            else -> listPage(item, o)
        }
    }

    private fun headerOf(o: JsonObject): JsonObject? = o.o("header").let { h -> h.o("musicImmersiveHeaderRenderer") ?: h.o("musicVisualHeaderRenderer") ?: h.o("musicDetailHeaderRenderer") ?: h.o("musicResponsiveHeaderRenderer") }
        ?: collect(o.o("contents"), "musicResponsiveHeaderRenderer").firstOrNull()

    private fun artistPage(item: MusicItem, o: JsonObject): MusicPage {
        val h = headerOf(o)
        val name = h.o("title").runs().ifBlank { item.name }
        val credit = Credits(artist = name, artistId = item.id)
        val sections = tabSections(o)
        val songs = sections.flatMap { s -> s.o("musicShelfRenderer")?.a("contents").orEmpty().mapNotNull { rowSong(it.o("musicResponsiveListItemRenderer"), credit) } }
        val albums = ArrayList<MusicItem>(); val playlists = ArrayList<MusicItem>()
        for (s in sections) {
            val car = s.o("musicCarouselShelfRenderer") ?: continue
            for (c in car.a("contents").orEmpty()) card(c.o("musicTwoRowItemRenderer"))?.first?.let { if (it.kind == MusicKind.Album) albums += it else if (it.kind == MusicKind.Playlist) playlists += it }
        }
        val banner = h.o("thumbnail").o("musicThumbnailRenderer").o("thumbnail").a("thumbnails").best()
            ?: h.o("foregroundThumbnail").o("musicThumbnailRenderer").o("thumbnail").a("thumbnails").best()
        val about = h.o("description").runs().ifBlank { null }
        return MusicPage(item.copy(name = name, art = item.art ?: banner), songs, about, null, albums.distinctBy { it.id }, playlists.distinctBy { it.id }, banner)
    }

    private suspend fun listPage(item: MusicItem, o: JsonObject): MusicPage {
        val h = headerOf(o)
        val title = h.o("title").runs().ifBlank { item.name }
        val subRuns = (h.o("straplineTextOne").a("runs") ?: h.o("subtitle").a("runs")).orEmpty()
        val c = credits(subRuns)
        val page = Credits(artist = c.names.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: h.o("straplineTextOne").runs().ifBlank { null }, artistId = c.artistId,
            album = if (item.kind == MusicKind.Album) title else null, albumId = if (item.kind == MusicKind.Album) item.id else null)
        val art = (h.o("thumbnail").o("musicThumbnailRenderer").o("thumbnail").a("thumbnails")
            ?: h.o("thumbnail").o("croppedSquareThumbnailRenderer").o("thumbnail").a("thumbnails")).best() ?: item.art
        val rows = collect(o.o("contents"), "musicResponsiveListItemRenderer").toMutableList()
        // Long playlists come in parts.
        var token = collect(o.o("contents"), "continuationItemRenderer").firstOrNull().o("continuationEndpoint").o("continuationCommand").s("token")
        var rounds = 0
        while (token != null && rounds++ < 6) {
            val more = runCatching { post("browse") { put("continuation", token) } }.getOrNull() ?: break
            rows += collect(more, "musicResponsiveListItemRenderer")
            token = collect(more, "continuationItemRenderer").firstOrNull().o("continuationEndpoint").o("continuationCommand").s("token")
        }
        val songs = rows.mapNotNull { rowSong(it, page) }.map { if (it.art == null && item.kind == MusicKind.Album) it.copy(art = art) else it }.distinctBy { it.id }
        val year = subRuns.joinToString("") { it.s("text").orEmpty() }.let { Regex("\\b(19|20)\\d{2}\\b").find(it)?.value?.toIntOrNull() }
        val about = h.o("description").o("musicDescriptionShelfRenderer").o("description").runs().ifBlank { null } ?: h.o("description").runs().ifBlank { null }
        return MusicPage(item.copy(name = title, art = art, sub = page.artist ?: item.sub), songs, about, year, banner = art)
    }

    private data class AudioLink(val at: Long, val stream: MusicStream, val route: Int, val network: Long)
    private val streams = LinkedHashMap<String, AudioLink>()
    private enum class AudioRoute { Vision, InnerTubeX, VR, NewPipe, IOS }
    private suspend fun resolve(id: String, route: AudioRoute): MusicStream? = when (route) {
        AudioRoute.Vision -> fast(id, VISION)
        AudioRoute.InnerTubeX -> platform.youTubeAudio(id, cookie(), country())?.let { MusicStream(it.url, it.headers.ifEmpty { youTubeStreamHeaders(it.url) }) }
        AudioRoute.VR -> fast(id, VR)
        AudioRoute.NewPipe -> platform.youTube(id, audioOnly = true)?.audio?.let { MusicStream(it.url, it.headers.ifEmpty { youTubeStreamHeaders(it.url) }) }
        AudioRoute.IOS -> fast(id, IOS)
    }
    override suspend fun stream(t: Song): MusicStream = streamFrom(t, 0) ?: throw MusicError(tr("This song can't be played now"))
    private suspend fun streamFrom(t: Song, first: Int): MusicStream? {
        val network = platform.videoNetworkId
        streams[t.id]?.takeIf { it.network == network && platform.now() - it.at in 0L until 4 * 3_600_000L && it.route >= first }?.let { return it.stream }
        for (route in AudioRoute.entries.drop(first)) {
            val start = platform.now()
            val got = musicAttempt(if (route == AudioRoute.Vision) 6000L else 12000L) { resolve(t.id, route) }
            val status = got?.let { musicAttempt(5000L) { platform.musicProbe(it) } }
            println("CineXDR-YT music ${t.id} $route ${platform.now() - start}ms HTTP=${status ?: if (got == null) "no_link" else "probe_failed"}")
            if (got == null || status !in listOf(200, 206)) continue
            streams[t.id] = AudioLink(platform.now(), got, route.ordinal, network)
            while (streams.size > 60) streams.remove(streams.keys.first())
            return got
        }
        return null
    }
    /** Continue with the next route unless the connection changed since the link was issued. */
    suspend fun fallback(t: Song): MusicStream? {
        val last = streams.remove(t.id)
        if (last != null && last.network != platform.videoNetworkId) return streamFrom(t, 0)
        if (last?.route == AudioRoute.InnerTubeX.ordinal) platform.youTubeRefused(last.stream.url)
        return streamFrom(t, (last?.route ?: 0) + 1)
    }
    /** The next song's address, asked while this one plays. */
    suspend fun warm(t: Song) { runCatching { stream(t) } }

    override suspend fun keep(t: Song): MusicStream? = runCatching { stream(t) }.getOrNull()

    private class App(val name: String, val version: String, val agent: String, val extra: JsonObjectBuilder.() -> Unit)
    private val VR = App("ANDROID_VR", "1.65.10", "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip") { put("deviceMake", "Oculus"); put("deviceModel", "Quest 3"); put("androidSdkVersion", 32); put("osName", "Android"); put("osVersion", "12L") }
    private val IOS = App("IOS", "21.26.4", "com.google.ios.youtube/21.26.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)") { put("deviceMake", "Apple"); put("deviceModel", "iPhone16,2"); put("osName", "iPhone"); put("osVersion", "18.3.2.22D82") }

    /** The best sound file one of YouTube's apps is given for [videoId]; null where it is refused one. */
    private suspend fun fast(videoId: String, app: App): MusicStream? = try {
        val vid = if (app === VISION) withContext(Dispatchers.Main.immediate) {
            warmYouTube()
            visitor ?: withTimeoutOrNull(350L) { visitorRequest?.await() }
        } else visitor
        val body = buildJsonObject {
            put("videoId", videoId); put("contentCheckOk", true); put("racyCheckOk", true)
            putJsonObject("context") { putJsonObject("client") { put("clientName", app.name); put("clientVersion", app.version); put("hl", "en"); vid?.let { put("visitorData", it) }; app.extra(this) } }
        }.toString()
        val headers = buildMap {
            put("Content-Type", "application/json")
            put("User-Agent", app.agent)
            if (app === VISION) {
                put("X-Youtube-Client-Name", "101")
                put("X-Youtube-Client-Version", app.version)
                vid?.let { put("X-Goog-Visitor-Id", it) }
            }
        }
        val a = platform.send("https://www.youtube.com/youtubei/v1/player?prettyPrint=false", headers, body)
        val o = ytLax.parseToJsonElement(a.text).jsonObject
        if (o.o("playabilityStatus").s("status") != "OK") null
        else o.o("streamingData").a("adaptiveFormats").orEmpty().mapNotNull { it as? JsonObject }
            .filter { it.s("mimeType")?.startsWith("audio/") == true && it.s("url") != null }
            .filter { it.o("audioTrack")?.get("audioIsDefault")?.jsonPrimitive?.booleanOrNull != false }
            .maxByOrNull { ((it["bitrate"] as? JsonPrimitive)?.intOrNull ?: 0) + if (it.s("mimeType")?.contains("mp4") == true) 0 else 10_000 }
            ?.s("url")?.let { MusicStream(it, youTubeStreamHeaders(it)) }
    } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }

    private val quickScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main.immediate)
    private val quick = YouTubeStreamCache(quickScope, platform::now, { platform.videoNetworkId }, ::askQuick)
    private var visitorRequest: Deferred<String?>? = null

    suspend fun quickVideo(videoId: String): Streams? = withContext(Dispatchers.Main.immediate) { quick.play(videoId) }
    fun warmVideo(videoId: String, idle: Boolean = false) = quick.warm(videoId, idle)
    fun cancelWarmVideo(videoId: String) = quick.cancelWarm(videoId)
    fun forgetVideo(videoId: String) = quick.forget(videoId)

    /** The home screen and a fast first tap share one visitor lookup. */
    fun warmYouTube() {
        if (visitor == null && visitorRequest?.isActive != true) visitorRequest = quickScope.async { visitorId() }
    }

    /** YouTube's visionOS app, as OpenTubeX asks (AGPL-3.0, its idea, our code): direct files, no PO token, no player script. */
    private val VISION = App("VISIONOS", "1.02", "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15") {
        put("deviceMake", "Apple"); put("deviceModel", "RealityDevice17,1"); put("platform", "MOBILE"); put("osName", "visionOS"); put("osVersion", "26.5.23O471")
        put("userAgent", "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15")
    }
    /** A visitor's id, as YouTube gives one: some of its apps want one with each ask. */
    private suspend fun visitorId(): String? {
        visitor?.let { return it }
        return try {
            val body = buildJsonObject { putJsonObject("context") { putJsonObject("client") { put("clientName", "WEB"); put("clientVersion", "2.20250101.00.00"); put("hl", "en") } } }.toString()
            val a = withTimeoutOrNull(6_000) { platform.send("https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false", mapOf("Content-Type" to "application/json"), body) } ?: return null
            ytLax.parseToJsonElement(a.text).jsonObject.o("responseContext").s("visitorData")?.also { visitor = it }
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
    }
    private suspend fun askQuick(videoId: String): Streams? {
        val began = platform.now()
        warmYouTube()
        val lookup = visitorRequest
        val vid = visitor ?: withTimeoutOrNull(150L) { lookup?.await() }
        val waited = platform.now() - began
        return try {
            val result = withContext(Dispatchers.Default) { askQuickIn(videoId, vid) }
            // If a cold request needed the visitor, use the same lookup before falling back.
            if (result == null && vid == null) {
                val late = visitor ?: withTimeoutOrNull(800L) { lookup?.await() }
                if (late != null) withContext(Dispatchers.Default) { askQuickIn(videoId, late) } else null
            } else result
        } finally {
            println("CineXDR-YT visionOS $videoId visitorWait=${waited}ms total=${platform.now() - began}ms")
        }
    }

    private suspend fun askQuickIn(videoId: String, vid: String?): Streams? {
        val app = VISION
        val body = buildJsonObject {
            put("videoId", videoId); put("contentCheckOk", true); put("racyCheckOk", true)
            putJsonObject("context") { putJsonObject("client") { put("clientName", app.name); put("clientVersion", app.version); put("hl", platform.language.substringBefore('-').ifEmpty { "en" }); vid?.let { put("visitorData", it) }; app.extra(this) } }
        }.toString()
        val heads = buildMap { put("Content-Type", "application/json"); put("User-Agent", app.agent); put("X-Youtube-Client-Name", "101"); put("X-Youtube-Client-Version", app.version); vid?.let { put("X-Goog-Visitor-Id", it) } }
        val a = withTimeout(10_000) { platform.send("https://www.youtube.com/youtubei/v1/player?prettyPrint=false", heads, body) }
        val o = ytLax.parseToJsonElement(a.text).jsonObject
        if (o.o("playabilityStatus").s("status") != "OK") return null
        // Live and upcoming ones, and any without plain files, are NewPipe's.
        if (o.o("videoDetails")?.let { d -> listOf("isLive", "isUpcoming", "isPostLiveDvr").any { (d[it] as? JsonPrimitive)?.booleanOrNull == true } } == true) return null
        val data = o.o("streamingData") ?: return null
        val subs = o.o("captions").o("playerCaptionsTracklistRenderer").a("captionTracks").orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { c ->
            val u = c.s("baseUrl") ?: return@mapNotNull null
            Subtitle((c.o("name")?.let { n -> n.s("simpleText") ?: n.a("runs")?.joinToString("") { (it as? JsonObject)?.s("text").orEmpty() } } ?: c.s("languageCode") ?: "Subtitles"), (if (u.startsWith("/")) "https://www.youtube.com$u" else u) + "&fmt=vtt")
        }
        val formats = data.a("adaptiveFormats").orEmpty().mapNotNull { it as? JsonObject }.filter { it.s("url") != null }
        fun int(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.intOrNull ?: 0
        // Each language's sound (dubbed videos), its own first; the best of each, m4a before webm.
        val sounds = formats.filter { it.s("mimeType")?.startsWith("audio/") == true }
            .groupBy { it.o("audioTrack").s("id") ?: "" }
            .mapNotNull { (_, l) -> l.maxByOrNull { int(it, "bitrate") + if (it.s("mimeType")?.contains("mp4") == true) 1_000_000 else 0 } }
            .filter { it.o("audioTrack").s("displayName")?.contains("descri", true) != true }
            .map { f ->
                val t = f.o("audioTrack"); val own = t?.let { (it["audioIsDefault"] as? JsonPrimitive)?.booleanOrNull } ?: true
                Triple(own, t.s("displayName")?.replace(Regex("\\s*\\(?original\\)?", RegexOption.IGNORE_CASE), "")?.trim()?.let { if (own) "$it (Original)" else it } ?: tr("Original"), f.s("url")!!)
            }.sortedWith(compareBy({ !it.first }, { it.second }))
        if (sounds.isEmpty()) return null
        // Keep the original and up to three dubs in the audio menu.
        val audio = sounds.take(4).map { AudioFile(it.second, it.third) }
        // One file a size: the steadiest (mp4) where there is one, the most frames.
        val videos = formats.filter { it.s("mimeType")?.startsWith("video/") == true && int(it, "height") > 0 }
            .groupBy { minOf(int(it, "height"), int(it, "width").takeIf { w -> w > 0 } ?: int(it, "height")) }
            .mapNotNull { (h, l) -> l.maxByOrNull { (if (it.s("mimeType")?.contains("avc1") == true) 2_000_000_000 else if (it.s("mimeType")?.contains("vp9") == true) 1_000_000_000 else 0) + int(it, "fps") * 1_000_000 + int(it, "bitrate") / 1000 }?.let { h to it } }
            .sortedByDescending { it.first }
            .map { (h, f) -> Stream("YouTube ${h}p" + if (int(f, "fps") > 30) "${int(f, "fps")}" else "", f.s("url")!!, h, "VIDEO", youTubeStreamHeaders(f.s("url")!!), false, audio = audio, from = "YouTube") }
        if (videos.isEmpty()) return null
        // Not checked first (that cost a round trip): one the player can't play is asked again another way.
        return Streams(videos, subs)
    }

    /** The song's words: YouTube Music's own lyrics tab, else none (the app's lyrics finder looks elsewhere). */
    override suspend fun lyrics(t: Song): String? = try {
        val next = post("next") { put("videoId", t.id); put("isAudioOnly", true) }
        val tab = collect(next, "tabRenderer").firstNotNullOfOrNull { tr -> tr.o("endpoint").o("browseEndpoint").s("browseId")?.takeIf { it.startsWith("MPLY") } }
        tab?.let { b -> collect(post("browse") { put("browseId", b) }, "musicDescriptionShelfRenderer").firstOrNull().o("description").runs().ifBlank { null } }
    } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }

    /** What plays after [t], as YouTube Music's radio gives it ("up next"). */
    suspend fun upNext(t: Song): List<Song> = try {
        val next = post("next") { put("videoId", t.id); put("playlistId", "RDAMVM" + t.id); put("isAudioOnly", true) }
        collect(next, "playlistPanelVideoRenderer").mapNotNull { r ->
            val vid = r.s("videoId") ?: return@mapNotNull null
            val c = credits(r.o("longBylineText").a("runs").orEmpty())
            Song(vid, r.o("title").runs(), id, c.names.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: r.o("shortBylineText").runs().ifBlank { null }, c.artistId, c.album, c.albumId,
                r.o("thumbnail").a("thumbnails").best(), msOf(r.o("lengthText").runs()), keepable = true)
        }.filter { it.id != t.id }
    } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() }
}

/** A file of a YouTube video, and how it is asked for. */
data class YouTubeFile(val url: String, val headers: Map<String, String> = emptyMap(), val mime: String? = null, val lang: String? = null)
/** What NewPipe's extractor finds for a YouTube video: its sound, each size of its picture, a live stream's address. */
data class YouTubeMedia(
    val title: String?, val channel: String?, val art: String?, val ms: Long,
    val audio: YouTubeFile?, val videos: List<Stream>, val live: String?, val subtitles: List<YouTubeFile> = emptyList(),
)


/** SHA-1 of [text], in hex: Google's signature of a signed-in request asks for it. */
fun sha1Hex(text: String): String {
    val msg = text.encodeToByteArray()
    val ml = msg.size.toLong() * 8
    val padded = ByteArray(((msg.size + 9 + 63) / 64) * 64)
    msg.copyInto(padded); padded[msg.size] = 0x80.toByte()
    for (i in 0 until 8) padded[padded.size - 1 - i] = (ml ushr (8 * i)).toByte()
    var h0 = 0x67452301; var h1 = 0xEFCDAB89.toInt(); var h2 = 0x98BADCFE.toInt(); var h3 = 0x10325476; var h4 = 0xC3D2E1F0.toInt()
    val w = IntArray(80)
    for (chunk in padded.indices step 64) {
        for (i in 0 until 16) w[i] = ((padded[chunk + 4 * i].toInt() and 0xff) shl 24) or ((padded[chunk + 4 * i + 1].toInt() and 0xff) shl 16) or ((padded[chunk + 4 * i + 2].toInt() and 0xff) shl 8) or (padded[chunk + 4 * i + 3].toInt() and 0xff)
        for (i in 16 until 80) w[i] = (w[i - 3] xor w[i - 8] xor w[i - 14] xor w[i - 16]).rotateLeft(1)
        var a = h0; var b = h1; var c = h2; var d = h3; var e = h4
        for (i in 0 until 80) {
            val (f, k) = when (i) { in 0..19 -> ((b and c) or (b.inv() and d)) to 0x5A827999; in 20..39 -> (b xor c xor d) to 0x6ED9EBA1; in 40..59 -> ((b and c) or (b and d) or (c and d)) to 0x8F1BBCDC.toInt(); else -> (b xor c xor d) to 0xCA62C1D6.toInt() }
            val t = a.rotateLeft(5) + f + e + k + w[i]
            e = d; d = c; c = b.rotateLeft(30); b = a; a = t
        }
        h0 += a; h1 += b; h2 += c; h3 += d; h4 += e
    }
    return intArrayOf(h0, h1, h2, h3, h4).joinToString("") { it.toUInt().toString(16).padStart(8, '0') }
}

/** What YouTube's servers want to be asked with for a file one of its apps was given: that app's own name, else a browser's. */
fun youTubeStreamHeaders(url: String): Map<String, String> {
    if (!url.contains("googlevideo.com") && !url.contains("youtube.com")) return emptyMap()
    val c = Regex("[?&]c=([A-Z_0-9]+)").find(url)?.groupValues?.get(1).orEmpty()
    return when {
        c == "ANDROID_VR" -> mapOf("User-Agent" to "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip")
        c == "VISIONOS" -> mapOf("User-Agent" to "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
            "Origin" to "https://www.youtube.com", "Referer" to "https://www.youtube.com/")
        c == "IOS" -> mapOf("User-Agent" to "com.google.ios.youtube/21.26.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)")
        c.startsWith("ANDROID") -> mapOf("User-Agent" to "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip")
        else -> mapOf("User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36",
            "Origin" to "https://www.youtube.com", "Referer" to "https://www.youtube.com/")
    }
}
