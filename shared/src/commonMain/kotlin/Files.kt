package com.cinexdr

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One thing in a folder of a share; [path] from the share's top, without a slash at either end. */
class FileEntry(val name: String, val path: String, val folder: Boolean, val bytes: Long, /** Milliseconds since 1970; 0 where it isn't said. */ val changed: Long)

/** The folders of a share, however they are reached. */
interface Folders {
    suspend fun list(path: String): List<FileEntry>
    /** What the player opens for the file at [path], with what it is asked with. */
    suspend fun open(path: String): Pair<String, Map<String, String>>
}

/** A share's titles, as the app made them of its files, kept between scans. */
@Serializable @Immutable
data class FileTitle(
    val key: String, val name: String, val year: Int?, val show: Boolean, val added: Long,
    val poster: String? = null, val backdrop: String? = null, val plot: String? = null, val score: Double? = null, val genres: List<String> = emptyList(),
    /** TMDB's and IMDb's numbers, where it was found there. */ val tmdb: String? = null, val imdb: String? = null,
    /** Looked for on TMDB already, found or not. */ val looked: Boolean = false,
    val files: List<FileVideo> = emptyList(),
)
@Serializable @Immutable
data class FileVideo(val path: String, val bytes: Long, val season: Int? = null, val episode: Int? = null, val title: String? = null, val subtitles: List<String> = emptyList())
@Serializable data class FileIndex(val at: Long = 0, val titles: List<FileTitle> = emptyList())

/** What TMDB says a name is: its number, pictures and story. */
class TmdbHit(val tmdb: String, val name: String, val year: Int?, val poster: String?, val backdrop: String?, val plot: String?, val score: Double?, val imdb: String?, val genres: List<String>)

private val indexJson = Json { ignoreUnknownKeys = true; explicitNulls = false }

/**
 * Titles of a share's files (WebDAV, SMB): its folders walked, each video named by its file and folders, episodes put
 * together by show, and each title looked up on TMDB once for its picture and story. Kept in a file between scans.
 */
class FileShelf(private val platform: Platform, private val s: MediaServer, private val folders: Folders, private val lookUp: suspend (String, Int?, Boolean) -> TmdbHit?) : ServerShelf {
    private val file = "server-${s.id}.json"
    private var index: FileIndex? = null
    private val scanning = kotlinx.coroutines.sync.Mutex()

    private suspend fun kept(): FileIndex = index ?: withContext(Dispatchers.Default) { platform.read(file)?.let { runCatching { indexJson.decodeFromString<FileIndex>(it) }.getOrNull() } ?: FileIndex() }.also { index = it }

    /** Walks the share again; [told] how many videos so far. Gives how many titles there are. */
    suspend fun scan(told: (Int) -> Unit = {}): Int = scanning.withLock {
        val before = kept()
        val room = Semaphore(4)
        var seen = 0
        suspend fun walk(path: String, depth: Int): List<Pair<FileEntry, List<String>>> = coroutineScope {
            val here = room.withPermit { folders.list(path) }
            val subs = here.filter { !it.folder && it.name.substringAfterLast('.', "").lowercase() in subtitleEnds }
            val mine = here.filter { f -> !f.folder && f.name.substringAfterLast('.', "").lowercase() in playableEnds && !f.name.startsWith("._") && !Regex("(?i)\\bsample\\b").containsMatchIn(f.name) }
                .map { f -> val base = f.name.substringBeforeLast('.'); f to subs.filter { it.name.startsWith(base) }.map { it.path } }
            seen += mine.size; told(seen)
            // Hidden folders and a NAS's own (Synology's @eaDir, #recycle) hold no films.
            val inner = if (depth >= 8 || seen > 30_000) emptyList() else here.filter { it.folder && !it.name.startsWith(".") && !it.name.startsWith("@") && !it.name.startsWith("#") && !it.name.equals("\$RECYCLE.BIN", true) }
            mine + inner.map { async { try { walk(it.path, depth + 1) } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() } } }.awaitAll().flatten()
        }
        val videos = walk("", 0)
        val old = before.titles.associateBy { it.key }
        val made = LinkedHashMap<String, FileTitle>()
        for ((f, subs) in videos.sortedBy { it.first.path }) {
            val n = nameOf(f.path)
            val key = (if (n.isEpisode) "show:" else "film:") + n.name.lowercase().filter { it.isLetterOrDigit() } + (if (!n.isEpisode && n.year != null) ":${n.year}" else "")
            val v = FileVideo(f.path, f.bytes, n.season, n.episode, n.title, subs)
            val t = made[key]
            made[key] = if (t == null) FileTitle(key, n.name, n.year, n.isEpisode, f.changed, files = listOf(v)) else t.copy(added = maxOf(t.added, f.changed), files = t.files + v)
        }
        // What TMDB said before is kept; the rest is asked, a few at a time.
        val looks = Semaphore(4)
        val titles = coroutineScope {
            made.values.map { t ->
                async {
                    val was = old[t.key]
                    if (was != null && was.looked) return@async t.copy(poster = was.poster, backdrop = was.backdrop, plot = was.plot, score = was.score, genres = was.genres, tmdb = was.tmdb, imdb = was.imdb, name = if (was.tmdb != null) was.name else t.name, year = was.year ?: t.year, looked = true)
                    val f = looks.withPermit { runCatching { withTimeout(20_000) { lookUp(t.name, t.year, t.show) } }.getOrNull() }
                    if (f == null) t.copy(looked = true) else t.copy(name = f.name, year = f.year ?: t.year, poster = f.poster, backdrop = f.backdrop, plot = f.plot, score = f.score, genres = f.genres, tmdb = f.tmdb, imdb = f.imdb, looked = true)
                }
            }.awaitAll()
        }
        val next = FileIndex(platform.now(), titles)
        index = next
        withContext(Dispatchers.Default) { platform.write(file, indexJson.encodeToString(FileIndex.serializer(), next)) }
        titles.size
    }

    private suspend fun ready(): FileIndex { val i = kept(); return if (i.at == 0L) { scan(); kept() } else i }
    private fun title(t: FileTitle) = Title(t.name, t.key, s.sourceId, t.poster, null, if (t.show) "TvSeries" else "Movie", t.year, t.score)

    override suspend fun rows(): List<Row> {
        val all = ready().titles
        return listOfNotNull(
            Row(tr("Recently added"), all.sortedByDescending { it.added }.take(40).map(::title), "latest", false),
            all.filter { !it.show }.sortedBy { it.name.lowercase() }.map(::title).takeIf { it.isNotEmpty() }?.let { Row(tr("Films"), it, "films", false) },
            all.filter { it.show }.sortedBy { it.name.lowercase() }.map(::title).takeIf { it.isNotEmpty() }?.let { Row(tr("Shows"), it, "shows", false) },
        ).filter { it.items.isNotEmpty() }
    }
    override suspend fun page(section: String, page: Int) = Page(emptyList(), false)
    override suspend fun search(query: String): List<Title> {
        val q = query.lowercase().filter { it.isLetterOrDigit() }
        if (q.isEmpty()) return emptyList()
        return ready().titles.filter { t -> t.name.lowercase().filter { it.isLetterOrDigit() }.contains(q) || t.files.any { it.path.lowercase().filter { c -> c.isLetterOrDigit() }.contains(q) } }.map(::title)
    }
    /** The same title, by its TMDB or IMDb number where both have one, else by name and year. */
    suspend fun find(name: String, year: Int?, ids: Map<String, String>): List<Title> = ready().titles.filter { t ->
        (ids["tmdb"] != null && t.tmdb == ids["tmdb"]) || (ids["imdb"] != null && t.imdb == ids["imdb"]) || (sameName(t.name, name) && (year == null || t.year == null || kotlin.math.abs(t.year - year) <= 1))
    }.map(::title)

    override suspend fun details(t: Title): Details {
        val f = ready().titles.firstOrNull { it.key == t.url } ?: throw ServerError(tr("{1} doesn't have this any more", s.name))
        val episodes = if (!f.show) emptyList() else f.files.sortedWith(compareBy({ it.season ?: 1 }, { it.episode ?: 0 }, { it.path })).distinctBy { (it.season ?: 1) to it.episode }.map { v ->
            Episode(v.title, v.season ?: 1, v.episode, "${f.key}|${v.season ?: 1}|${v.episode}", null, null, null)
        }
        return Details(title(f), f.plot, f.backdrop, f.genres, null, if (f.show) null else f.key, episodes, emptyList(), emptyList(), null, false,
            listOfNotNull(f.tmdb?.let { "tmdb" to it }, f.imdb?.let { "imdb" to it }).toMap())
    }

    override suspend fun streams(data: String): Streams {
        val key = data.substringBefore('|'); val rest = data.substringAfter('|', "")
        val f = kept().titles.firstOrNull { it.key == key } ?: throw ServerError(tr("{1} doesn't have this any more", s.name))
        val season = rest.substringBefore('|').toIntOrNull(); val episode = rest.substringAfter('|', "").toIntOrNull()
        // A film kept twice (1080p and 4K), or an episode, is each of its files.
        val files = (if (rest.isEmpty()) f.files else f.files.filter { (it.season ?: 1) == season && it.episode == episode }).sortedByDescending { it.bytes }
        if (files.isEmpty()) throw ServerError(tr("{1} doesn't have this any more", s.name))
        val links = files.map { v ->
            val (url, headers) = folders.open(v.path)
            val height = Regex("(?i)(2160|1080|720|576|480)p").find(v.path)?.groupValues?.get(1)?.toIntOrNull() ?: if (Regex("(?i)\\b4k\\b|uhd").containsMatchIn(v.path)) 2160 else 0
            Stream(listOf(s.name, v.path.substringAfterLast('/').substringBeforeLast('.'), if (v.bytes > 0) sizeText(v.bytes) else null).filterNotNull().joinToString(" · "), url, height, streamKindOf(v.path), headers, false)
        }
        val subtitles = files.first().subtitles.map { p -> val (url, headers) = folders.open(p); Subtitle(subtitleLabel(files.first().path, p), url, headers, p.substringAfterLast('.').lowercase().let { if (it == "ssa") "ass" else it }) }
        return Streams(links, subtitles)
    }
}

/** WebDAV, as NASes share over the web (Synology, QNAP, TrueNAS, Nextcloud): folders asked with PROPFIND. */
class WebDavFolders(private val platform: Platform, address: String, private val root: String, user: String, password: String) : Folders {
    private val base = address.trimEnd('/') + root.trim('/').let { if (it.isEmpty()) "" else "/" + it.split('/').joinToString("/") { p -> encodePart(p) } }
    @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
    private val auth = if (user.isEmpty()) emptyMap() else mapOf("Authorization" to "Basic " + kotlin.io.encoding.Base64.encode("$user:$password".encodeToByteArray()))
    private fun at(path: String) = base + path.trim('/').let { if (it.isEmpty()) "" else "/" + it.split('/').joinToString("/") { p -> encodePart(p) } }
    private val ask = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:getcontentlength/><d:getlastmodified/></d:prop></d:propfind>"""

    override suspend fun list(path: String): List<FileEntry> {
        val url = at(path) + "/"
        val a = try { platform.send(url, auth + mapOf("Depth" to "1", "Content-Type" to "application/xml; charset=utf-8"), ask, "PROPFIND") } catch (e: CancellationException) { throw e } catch (_: Throwable) { throw ServerError(tr("{1} can't be reached. Is the address right, and is this device on the same network?", base.substringAfter("://").substringBefore('/'))) }
        if (a.code == 401 || a.code == 403) throw ServerError(tr("The name or password isn't right"))
        if (a.code == 404) throw ServerError(tr("There is no folder {1} there", (root.trim('/') + "/" + path.trim('/')).trim('/').ifEmpty { "/" }))
        if (a.code != 207 && !a.ok) throw ServerError(tr("{1} answered with an error ({2})", base.substringAfter("://").substringBefore('/'), a.code))
        val self = decodeAddress(url.substringAfter("://").substringAfter('/', "")).trim('/')
        return Regex("<(?:[A-Za-z0-9]+:)?response\\b[\\s\\S]*?</(?:[A-Za-z0-9]+:)?response>").findAll(a.text).mapNotNull { m ->
            val r = m.value
            fun tag(t: String) = Regex("<(?:[A-Za-z0-9]+:)?$t\\b[^>]*>([\\s\\S]*?)</(?:[A-Za-z0-9]+:)?$t>").find(r)?.groupValues?.get(1)?.trim()
            val href = tag("href")?.replace("&amp;", "&") ?: return@mapNotNull null
            val whole = decodeAddress(if ("://" in href) href.substringAfter("://").substringAfter('/', "") else href.trimStart('/')).trim('/')
            if (whole == self || whole.isEmpty()) return@mapNotNull null
            val name = whole.substringAfterLast('/')
            val folder = Regex("<(?:[A-Za-z0-9]+:)?collection\\b[^>]*>").containsMatchIn(r)
            FileEntry(name, (path.trim('/') + "/" + name).trim('/'), folder, tag("getcontentlength")?.toLongOrNull() ?: 0, tag("getlastmodified")?.let(::httpDate) ?: 0)
        }.toList()
    }
    override suspend fun open(path: String) = at(path) to auth
}

/** "Wed, 03 Dec 2025 10:00:00 GMT", in milliseconds since 1970; null where it isn't one. */
fun httpDate(t: String): Long? {
    val m = Regex("(\\d{1,2}) (\\w{3}) (\\d{4}) (\\d{2}):(\\d{2}):(\\d{2})").find(t) ?: return null
    val month = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec").indexOf(m.groupValues[2].lowercase()) + 1
    if (month == 0) return null
    val (d, y) = m.groupValues[1].toInt() to m.groupValues[3].toInt()
    // Days from 1970 to the date, by the civil calendar.
    val yy = if (month <= 2) y - 1 else y; val era = (if (yy >= 0) yy else yy - 399) / 400; val yoe = yy - era * 400
    val doy = (153 * (month + (if (month > 2) -3 else 9)) + 2) / 5 + d - 1; val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    val days = era * 146097L + doe - 719468
    return ((days * 24 + m.groupValues[4].toInt()) * 60 + m.groupValues[5].toInt()) * 60_000L + m.groupValues[6].toInt() * 1000L
}
