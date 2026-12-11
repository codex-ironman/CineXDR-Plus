package com.cinexdr

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/**
 * Discover: every extension that could be installed, from every ecosystem's own public list, in one place. Where they come from is
 * a directory, a list of lists ([DirList]); by default the ecosystems' own indexes and their communities' ([Directory.usual]), so CineXDR+ picks no sources itself, but for CS Asian, its maker's own.
 * Installing one adds its list quietly and goes the usual way ([Store.toggleInstall], [Store.addAddon]): updates, removal, sync and backup
 * are as for any other.
 */
object Directory {
    /** CloudStream's community index: recloudstream's list of lists. */
    /** CS Asian, by CineXDR+'s maker: first, as no index names it. */
    const val CSASIAN = "https://raw.githubusercontent.com/Latrixz/cloudstream-asian/main/repo.json"
    /** Nuvio's own list of scrapers, by its makers (tapframe). */
    const val NUVIO = "https://raw.githubusercontent.com/tapframe/nuvio-providers/main/manifest.json"
    /**
     * Nuvio's community page of lists (wolf knight's, nuvio-plugin-library.vercel.app), as its site reads it: a Notion page whose table
     * names each list (Arabic, Spanish, Turkish, Portuguese and more). After Nuvio's own; read by [nuvioLists].
     */
    const val NUVIO_COMMUNITY = "https://nuvio-plugin-library.vercel.app/api/notion/326981dcb87e80f6b9f6f23469a00fd3"
    const val CLOUDSTREAM = "https://raw.githubusercontent.com/recloudstream/cs-repos/master/repos-db.json"
    /** Stremio's own collection of add-ons, as its apps show it. */
    const val STREMIO = "https://api.strem.io/addonscollection.json"
    /**
     * stremio-addons.net's community list of add-ons, in Stremio's own form (an add-on catalog): what Stremio's collection leaves
     * out, Torrentio, Comet and MediaFusion among them. After Stremio's, so one in both is taken from Stremio's.
     */
    const val STREMIO_COMMUNITY = "https://stremio-addons.net/api/addon_catalog/all/stremio-addons.net.json"
    /** keiyoushi's list of Mihon (Tachiyomi) extensions. */
    const val MIHON = "https://raw.githubusercontent.com/keiyoushi/extensions/repo/index.pb"
    /** yuzono's list of Aniyomi's anime extensions: Aniyomi publishes none of its own, so the owner chose this one. */
    const val ANIYOMI = "https://raw.githubusercontent.com/yuzono/anime-repo/repo/index.min.json"
    /** The lists read where the person has chosen no directory of their own. */
    val usual = listOf(DirList("cloudstream", CSASIAN), DirList("cloudstream", CLOUDSTREAM), DirList("stremio", STREMIO), DirList("stremio", STREMIO_COMMUNITY), DirList("mihon", MIHON), DirList("aniyomi", ANIYOMI), DirList("nuvio", NUVIO), DirList("nuvio", NUVIO_COMMUNITY), DirList("lnreader", NovelParts.LIST))

    private val lax = Json { ignoreUnknownKeys = true; isLenient = true }
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.trim()?.ifEmpty { null }

    /**
     * What an address the person gave as a directory names: a directory's lists ({"lists":[{"kind","url"}]}), or, where it is one of the
     * ecosystems' own indexes or lists, that one alone. Null where it is none of those.
     */
    fun read(url: String, text: String): List<DirList>? {
        if (url.substringBefore('?').endsWith(".pb")) return listOf(DirList("mihon", url))
        val whole = runCatching { lax.parseToJsonElement(text) }.getOrNull() ?: return null
        if (whole is JsonObject) {
            (whole["lists"] as? JsonArray)?.let { all ->
                return all.mapNotNull { e ->
                    when (e) {
                        is JsonObject -> e.s("url")?.let { u -> DirList(e.s("kind")?.lowercase() ?: kindAt(u), u) }
                        is JsonPrimitive -> e.contentOrNull?.let { u -> DirList(kindAt(u), u) }
                        else -> null
                    }
                }.filter { it.url.startsWith("https://") || it.url.startsWith("http://") }.distinctBy { it.url }
            }
            if (whole["pluginLists"] is JsonArray) return listOf(DirList("cloudstream", url))
            if (whole["resources"] is JsonArray && whole["id"] != null) return listOf(DirList("stremio", url))
            if (whole["scrapers"] is JsonArray) return listOf(DirList("nuvio", url))
            if ((whole["addons"] as? JsonArray)?.any { (it as? JsonObject)?.get("transportUrl") != null } == true) return listOf(DirList("stremio", url))
            if (nuvioLists(text).isNotEmpty()) return listOf(DirList("nuvio", url))
            return null
        }
        val items = (whole as? JsonArray) ?: return null
        val objects = items.mapNotNull { it as? JsonObject }
        return when {
            objects.isNotEmpty() && objects.all { it["transportUrl"] != null } -> listOf(DirList("stremio", url))
            objects.isNotEmpty() && NovelParts.isList(objects) -> listOf(DirList("lnreader", url))
            objects.isNotEmpty() && objects.all { it["pkg"] != null && it["apk"] != null } -> listOf(DirList("mihon", url))
            items.isNotEmpty() && items.all { it is JsonPrimitive || (it as? JsonObject)?.get("url") != null } -> listOf(DirList("cloudstream", url))
            else -> null
        }
    }
    /** A list's kind by its address, where a directory doesn't say. */
    fun kindAt(u: String) = when {
        isMangaList(u) -> "mihon"
        "lnreader" in u.lowercase() -> "lnreader"
        "nuvio" in u.lowercase() -> "nuvio"
        u.endsWith("manifest.json") || "addonscollection" in u || "/addon_catalog/" in u -> "stremio"
        else -> "cloudstream"
    }

    /**
     * The Nuvio lists a Notion page's table links ([NUVIO_COMMUNITY]): each row's link, as its site reads it (an address ending in "/"
     * is its manifest's folder). Only https to a host of the web: anyone can add a row, and one there was a computer's own (127.0.0.1).
     */
    fun nuvioLists(text: String): List<String> = runCatching {
        val out = LinkedHashSet<String>()
        fun links(e: JsonElement) {
            when (e) {
                is JsonArray -> if (e.size >= 2 && (e[0] as? JsonPrimitive)?.contentOrNull == "a") (e[1] as? JsonPrimitive)?.contentOrNull?.let { out += it.trim() } else e.forEach(::links)
                is JsonObject -> e.values.forEach(::links)
                else -> {}
            }
        }
        fun walk(e: JsonElement) {
            when (e) {
                is JsonObject -> if ((e["type"] as? JsonPrimitive)?.contentOrNull == "table_row") e["properties"]?.let(::links) else e.values.forEach(::walk)
                is JsonArray -> e.forEach(::walk)
                else -> {}
            }
        }
        walk(lax.parseToJsonElement(text))
        out.map { if (it.endsWith("/")) it + "manifest.json" else it }.filter { u ->
            val host = u.removePrefix("https://").substringBefore('/').substringBefore(':').lowercase()
            u.startsWith("https://") && "." in host && host != "localhost" && !host.startsWith("127.") && !host.startsWith("10.") && !host.startsWith("192.168.")
        }.distinct()
    }.getOrDefault(emptyList())

    /** The lists a CloudStream index names (recloudstream's repos-db: addresses, or {"url"}). */
    fun lists(text: String): List<String> = runCatching {
        (lax.parseToJsonElement(text) as JsonArray).mapNotNull { e -> (e as? JsonPrimitive)?.contentOrNull ?: (e as? JsonObject)?.s("url") }
            .map { it.trim() }.filter { it.startsWith("https://") }.distinct()
    }.getOrDefault(emptyList())

    /** Stremio's collection, or an add-on catalog ({"addons":[…]}): each add-on's address and what its manifest says. Those set up on their own site first are marked so. */
    fun addons(text: String): List<Collected> = runCatching {
        val whole = lax.parseToJsonElement(text)
        ((whole as? JsonObject)?.get("addons") ?: whole).let { it as JsonArray }.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val url = o.s("transportUrl")?.takeIf { it.startsWith("https://") } ?: return@mapNotNull null
            val m = o["manifest"] as? JsonObject ?: return@mapNotNull null
            val base = addonBase(url)
            val a = parseAddon(base, m.toString()) ?: return@mapNotNull null
            val hints = m["behaviorHints"] as? JsonObject
            val setup = (hints?.get("configurationRequired") as? JsonPrimitive)?.booleanOrNull == true
            val adult = (hints?.get("adult") as? JsonPrimitive)?.booleanOrNull == true
            val types = (m["types"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            Collected(url, a, setup, types, adult)
        }.distinctBy { it.addon.base }
    }.getOrDefault(emptyList())
}

/** One list a directory names, by its kind: cloudstream (a list, or an index of lists), stremio, mihon or lnreader. */
@Serializable data class DirList(val kind: String, val url: String)

/** A Stremio add-on as a collection lists it. */
@Serializable data class Collected(val url: String, val addon: Addon, val setup: Boolean = false, val types: List<String> = emptyList(), val adult: Boolean = false)

/** One list as Discover read it: a list of extensions, or a collection of add-ons. */
@Serializable data class ListRead(val url: String, val name: String, val repo: Repo? = null, val addons: List<Collected> = emptyList(), /** A Nuvio list of scrapers. */ val nuvio: NuvioList? = null)

/** What a person looks for: by what it's for, not by which app's extension it is. */
enum class Purpose(val word: String) {
    All("All"), Films("Films and series"), Anime("Anime"), Asian("Asian dramas"), Live("Live TV and sport"), Manga("Manga"), Novels("Novels"),
    Music("Music"), Subtitles("Subtitles"), Torrents("Torrents");
    val label get() = tr(word)
    /** Its sign beside its name, on a chip or a row. */
    val icon get() = when (this) { All -> ""; Films -> "🎬"; Anime -> "🌸"; Asian -> "🎭"; Live -> "📺"; Manga -> "📖"; Novels -> "📚"; Music -> "🎵"; Subtitles -> "💬"; Torrents -> "🧲" }
    /** Its name with its sign. */
    val named get() = if (this == All) label else "$icon $label"
    /** Words a search may use for it, besides its name in the app's language. */
    val hints get() = when (this) {
        All -> ""
        Films -> "film films movie movies series tv show shows cinema cartoon documentary"
        Anime -> "anime animation donghua ova"
        Asian -> "asian drama dramas kdrama k-drama korean chinese cdrama c-drama thai japanese jdrama taiwanese"
        Live -> "live tv channel channels sport sports football soccer iptv news"
        Manga -> "manga manhwa manhua comic comics webtoon"
        Novels -> "novel novels light book books"
        Music -> "music song songs radio audio podcast"
        Subtitles -> "subtitle subtitles subs captions"
        Torrents -> "torrent torrents magnet debrid"
    }
}

/** Which app's extension it is: a name, shown small. */
enum class Ecosystem(val tag: String) { CloudStream("CloudStream"), Stremio("Stremio"), Nuvio("Nuvio"), Aniyomi("Aniyomi"), Mihon("Mihon"), LNReader("LNReader") }

/** One extension that may be installed, from whichever list. */
@Immutable data class Offer(
    val eco: Ecosystem, /** Its list's address: a list of extensions, or a collection of add-ons. */ val list: String, val listName: String,
    val id: String, val name: String, /** What its maker says it is. */ val about: String?, val icon: String?,
    /** A language's code; null for several or none said. */ val language: String?, val version: String,
    /** False where its list marks it down; null where lists don't say. */ val working: Boolean?,
    val purposes: List<Purpose>, /** Kinds as its list names them (CloudStream's tvTypes, Stremio's types). */ val types: List<String>,
    val nsfw: Boolean = false,
    /** Set up on its own site before it is added (a Stremio add-on that asks for it). */ val setup: Boolean = false,
    val plugin: PluginInfo? = null, /** A Stremio add-on's address and what its manifest says. */ val addon: Collected? = null,
    /** A Nuvio scraper, of the list at [list]. */ val scraper: Scraper? = null,
) {
    val key get() = eco.name + "|" + list + "|" + id
}

/** CloudStream's kinds (and Stremio's), as what a person looks for. */
fun purposesOf(types: List<String>): List<Purpose> {
    val t = types.map { it.lowercase().replace(" ", "") }
    val out = LinkedHashSet<Purpose>()
    for (x in t) when (x) {
        "anime", "animemovie", "animemovies", "ova", "ona" -> out += Purpose.Anime
        "asiandrama", "drama" -> out += Purpose.Asian
        "live", "tvchannel", "tv", "channel", "sport", "sports" -> out += Purpose.Live
        "torrent" -> out += Purpose.Torrents
        "manga" -> out += Purpose.Manga
        "novel" -> out += Purpose.Novels
        "music", "audio", "audiobook", "podcast" -> out += Purpose.Music
        "subtitles" -> out += Purpose.Subtitles
        "movie", "movies", "tvseries", "series", "cartoon", "cartoons", "documentary" -> out += Purpose.Films
    }
    return Purpose.entries.filter { it in out }
}

/** A language's code, as lists write them: "zh-CN" is zh; "all", "multi" and none are null. */
fun languageCodeOf(l: String?): String? = l?.split('-', '_')?.firstOrNull()?.lowercase()?.trim()?.takeIf { it.isNotEmpty() && it != "all" && it != "multi" && it != "mul" && it != "xx" }
    ?.let { if (it == "tl") "fil" else if (it == "in") "id" else it }

/** Languages by code, as Discover names them in its sentences and its filter. */
val spokenLanguages = linkedMapOf(
    "en" to "English", "zh" to "Chinese", "ms" to "Malay", "ta" to "Tamil", "id" to "Indonesian", "ja" to "Japanese", "ko" to "Korean", "th" to "Thai", "vi" to "Vietnamese",
    "hi" to "Hindi", "es" to "Spanish", "fr" to "French", "ar" to "Arabic", "pt" to "Portuguese", "ru" to "Russian", "de" to "German", "it" to "Italian", "tr" to "Turkish",
    "fil" to "Filipino", "bn" to "Bengali", "pl" to "Polish", "uk" to "Ukrainian", "nl" to "Dutch",
)
/** A language's name in the app's language; its code where it has none. */
fun spokenLanguage(code: String) = spokenLanguages[code]?.let { tr(it) } ?: code.uppercase()

/**
 * Everything the lists offer, as one: the same extension in a list twice once. A device that can't read manga
 * ([Platform.reads]) has none of Mihon's.
 */
fun offersOf(found: List<ListRead>, reads: Boolean = true): List<Offer> {
    val out = ArrayList<Offer>()
    for (f in found) {
        val r = f.repo
        if (r != null) {
            if (r.manga && !reads) continue
            // Aniyomi's lists are of the manga host too ([Repo.manga]), told apart by [Repo.anime].
            val eco = if (r.anime) Ecosystem.Aniyomi else if (r.manga) Ecosystem.Mihon else if (r.novel) Ecosystem.LNReader else Ecosystem.CloudStream
            for (p in r.plugins) {
                val types = p.tvTypes.orEmpty()
                out += Offer(
                    eco, r.url, r.name, p.internalName, p.name,
                    // Mihon's lists put the version's name where a description would be.
                    if (r.manga || r.novel) null else p.description?.let(::plainLabel)?.takeIf { it.length > 3 },
                    p.iconUrl?.replace("%size%", "128"), languageCodeOf(p.language),
                    if (r.manga) p.description ?: p.version.toString() else if (r.novel) versionName(p.version) else p.version.toString(),
                    if (eco == Ecosystem.CloudStream) p.status != 0 else null,
                    purposesOf(types), types, p.nsfw || types.any { it.equals("NSFW", true) }, plugin = p,
                )
            }
        }
        for (l in f.addons) {
            val a = l.addon
            val types = (l.types + a.catalogs.map { it.type } + a.resources.flatMap { it.types }).distinct()
            val purposes = purposesOf(types + listOfNotNull("subtitles".takeIf { a.resources.any { it.name == "subtitles" } })).let { p ->
                // An add-on whose streams are torrents says so in its words only.
                if (a.resources.any { it.name == "stream" } && Regex("(?i)torrent|magnet|debrid").containsMatchIn(a.name + " " + a.about.orEmpty())) (p + Purpose.Torrents).distinct().sortedBy { it.ordinal } else p
            }
            out += Offer(Ecosystem.Stremio, f.url, f.name, a.base, a.name, a.about?.let(::plainLabel)?.ifEmpty { null }, a.logo?.takeIf { it.startsWith("https://") }, null, a.version, null,
                purposes, types, l.adult, l.setup, addon = l)
        }
        // A Nuvio scraper finds streams for films and series ("tv" is a series there, not a channel); one its list has off is taken as down.
        f.nuvio?.let { n -> for (x in n.scrapers) out += Offer(Ecosystem.Nuvio, n.url, n.name, x.id, x.name, x.about?.let(::plainLabel)?.ifEmpty { null }, x.logo,
            x.languages.singleOrNull()?.let(::languageCodeOf), x.version, if (x.enabled) null else false,
            // Nuvio says films and series only; an anime one says so in its words.
            if (Regex("(?i)anime").containsMatchIn(x.name + " " + x.about.orEmpty())) listOf(Purpose.Films, Purpose.Anime) else listOf(Purpose.Films),
            x.types.map { if (it == "tv") "TvSeries" else if (it == "movie") "Movie" else it }, scraper = x) }
    }
    return out.distinctBy { it.eco.name + "|" + it.id + "|" + (it.plugin?.url ?: it.id) }
}
/** A Stremio list's name: one add-on's own; Stremio's collection "Stremio"; another collection the site it is on (stremio-addons.net). */
fun collectionName(url: String, all: List<Collected>) = when {
    "addonscollection" in url -> "Stremio"
    all.size == 1 -> all[0].addon.name
    else -> url.substringAfter("://").substringBefore('/').removePrefix("www.").removePrefix("api.").ifEmpty { "Stremio" }
}
private fun versionName(v: Int) = "${v / 1_000_000}.${v / 1_000 % 1_000}.${v % 1_000}"

/** The one it is mostly for: the more particular first. */
private val first = listOf(Purpose.Torrents, Purpose.Subtitles, Purpose.Live, Purpose.Asian, Purpose.Anime, Purpose.Manga, Purpose.Novels, Purpose.Music, Purpose.Films)

/** What it's for, in one sentence: its maker's words where there are any, else made from what its list says. */
fun whatFor(o: Offer): String = o.about?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim() ?: madeFor(o.purposes, o.language, o.eco)

/** A sentence from what it's for and in which language. */
fun madeFor(purposes: List<Purpose>, language: String?, eco: Ecosystem): String {
    val l = language?.let { spokenLanguages[it] }?.let { tr(it) }
    val p = if (Purpose.Anime in purposes && Purpose.Films in purposes && purposes.none { it in listOf(Purpose.Torrents, Purpose.Subtitles, Purpose.Live, Purpose.Asian) }) null
        else first.firstOrNull { it in purposes } ?: when (eco) { Ecosystem.Mihon -> Purpose.Manga; Ecosystem.Aniyomi -> Purpose.Anime; Ecosystem.LNReader -> Purpose.Novels; else -> null }
    if (p == null && Purpose.Anime in purposes) return if (l == null) tr("Anime and films") else tr("Anime and films, in {1}", l)
    return when (p) {
        Purpose.Films -> if (l == null) tr("Films and series to watch") else tr("Films and series, in {1}", l)
        Purpose.Anime -> if (l == null) tr("Anime series and films") else tr("Anime series and films, in {1}", l)
        Purpose.Asian -> if (l == null) tr("Asian dramas and shows") else tr("Asian dramas and shows, in {1}", l)
        Purpose.Live -> if (l == null) tr("Live TV channels and sport") else tr("Live TV channels and sport, in {1}", l)
        Purpose.Manga -> if (l == null) tr("Manga, manhwa and comics to read") else tr("Manga to read, in {1}", l)
        Purpose.Novels -> if (l == null) tr("Light novels and web novels to read") else tr("Novels to read, in {1}", l)
        Purpose.Music -> if (l == null) tr("Music to listen to") else tr("Music, in {1}", l)
        Purpose.Subtitles -> if (l == null) tr("Subtitles for what you play") else tr("Subtitles, in {1}", l)
        Purpose.Torrents -> if (l == null) tr("Torrent streams for films and series") else tr("Torrent streams, in {1}", l)
        else -> if (eco == Ecosystem.Stremio) tr("Catalogs and details of titles") else if (l == null) tr("Titles to watch") else tr("Titles to watch, in {1}", l)
    }
}

/** Whether [o] is what a search for [query] means. */
fun matches(o: Offer, query: String): Boolean = score(o, query) > 0
fun score(o: Offer, query: String): Int = scorer(query)(o)

/**
 * How well each extension answers [query]; 0 where it doesn't. A search that names a language or a kind ("Hindi dramas", "中文电影")
 * is read as that ([Asking]); any other, each word must be found somewhere: in its name it counts most, then in its maker's words
 * or its language, then in the words of what it's for. Empty, everything answers.
 */
fun scorer(query: String): (Offer) -> Int {
    // A site or a link to one ("readcomicsonline.ru/comic/x") is looked for as it is, not read for kinds and languages.
    val t = query.trim()
    if (' ' !in t && ("://" in t || Regex("^[\\w-]+(\\.[\\w-]+)+(/.*)?$").matches(t))) return { o -> plainScore(o, t) }
    val a = Asking.asked(query)
    return if (a.any) { o -> Asking.score(o, a) } else { o -> plainScore(o, query) }
}

private fun plainScore(o: Offer, query: String): Int {
    val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty()) return 1
    val name = o.name.lowercase()
    val said = (o.about.orEmpty() + " " + whatFor(o) + " " + (o.language?.let { spokenLanguages[it].orEmpty() + " " + spokenLanguage(it) }.orEmpty())).lowercase()
    val rest = buildString {
        append(o.listName); append(' '); append(o.eco.tag); append(' ')
        o.types.forEach { append(it); append(' ') }
        o.purposes.forEach { append(it.word); append(' '); append(it.label); append(' '); append(it.hints); append(' ') }
    }.lowercase()
    var total = 0
    for (w in words) total += when { w in name || o.named(w) -> 4; o.atSite(w) -> 3; w in said -> 2; w in rest -> 1; else -> return 0 }
    return total
}

/** Letters and digits only: "Read Comics Online" is "readcomicsonline". */
private fun squeezed(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

/** [w] is its name written without its spaces or dots ("ReadComicsOnline", "mangadex"). */
internal fun Offer.named(w: String) = squeezed(w).let { s -> s.length >= 3 && s in squeezed(name) }

/** The hosts of the sites it reads: "readcomicsonline.ru". */
private val Offer.hosts get() = plugin?.sites.orEmpty().map { it.lowercase().substringAfter("://").substringBefore('/').substringBefore(':').removePrefix("www.") }

/** [w] is one of its sites, or part of one, or a link to one ("readcomicsonline.ru", "https://readcomicsonline.ru/comic/x"). */
internal fun Offer.atSite(w: String): Boolean {
    val bare = w.lowercase().substringAfter("://").removePrefix("www.").trimEnd('/')
    if (bare.length < 3) return false
    val host = bare.substringBefore('/')
    return hosts.any { h -> bare in h || ('.' in host && (host == h || host.endsWith(".$h"))) }
}

/** How Discover is ordered. */
enum class Order(val word: String) { Updated("Recently updated"), Name("Name"); val label get() = tr(word) }

/**
 * When each was last seen at a new version, by [Offer.key]: lists say no dates, so "recently updated" is what this device saw change.
 * What was there the first time is as old as anything.
 */
fun seenAt(before: Map<String, Pair<String, Long>>, offers: List<Offer>, now: Long): Map<String, Pair<String, Long>> {
    val first = before.isEmpty()
    return offers.associate { o ->
        val had = before[o.key]
        o.key to if (had != null && had.first == o.version) had else o.version to if (first) 0L else now
    }
}

/** The Extensions page's parts. */
enum class Pane(val word: String) { Discover("Discover"), Installed("Installed"), Updates("Updates"); val label get() = tr(word) }

/** What Discover is narrowed to: kept while a details page is open, and on coming back. */
class Finding {
    val text = androidx.compose.foundation.text.input.TextFieldState()
    var purpose by androidx.compose.runtime.mutableStateOf(Purpose.All)
    var language by androidx.compose.runtime.mutableStateOf<String?>(null)
    /** With no language chosen: only the app's language and English (and those that say none), as a newcomer would want. */
    var mine by androidx.compose.runtime.mutableStateOf(true)
    var working by androidx.compose.runtime.mutableStateOf(true)
    var order by androidx.compose.runtime.mutableStateOf(Order.Updated)
    /** Which app's only; null for all. */
    var from by androidx.compose.runtime.mutableStateOf<Ecosystem?>(null)
    /** The directory's address, being changed. */
    var changing by androidx.compose.runtime.mutableStateOf(false)
    /** The one whose page was opened, to come back to. */
    var opened by androidx.compose.runtime.mutableStateOf<String?>(null)
    /** The chip of what it's for that is chosen: Down from the search goes there. */
    val chips = androidx.compose.ui.focus.FocusRequester()
}

/** What [Discovery] keeps between runs: the lists as last read, and when each extension was seen new. */
@Serializable class DiscoverCache(val address: String, val at: Long, val found: List<ListRead>, val seen: Map<String, Pair<String, Long>> = emptyMap())

/** Reads the directory's lists (off the screen's thread, a few at once, kept for some hours) and installs from them the usual way. */
class Discovery(private val store: Store) {
    private val platform get() = store.platform
    var found by androidx.compose.runtime.mutableStateOf<List<ListRead>>(emptyList()); private set
    var offers by androidx.compose.runtime.mutableStateOf<List<Offer>>(emptyList()); private set
    var seen by androidx.compose.runtime.mutableStateOf<Map<String, Pair<String, Long>>>(emptyMap()); private set
    var loading by androidx.compose.runtime.mutableStateOf(false); private set
    /** Lists that didn't answer, the last time. */
    var unreached by androidx.compose.runtime.mutableStateOf(0); private set
    private var at = 0L; private var read = false
    /** The directory what is shown came from. */
    private var of: String? = null
    /** How many lists it came from. */
    val lists get() = found.size
    /** The lists the person added themselves, by address: Discover's "From your lists". */
    var own by androidx.compose.runtime.mutableStateOf<Set<String>>(emptySet()); private set
    /** Just installed from Discover: what happens next is said, with a way there. */
    class Done(val offer: Offer, val cinemeta: Boolean = false)
    var done by androidx.compose.runtime.mutableStateOf<Done?>(null)
    private var job: kotlinx.coroutines.Job? = null
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    /** As it was kept, then anew where that is older than some hours or of another directory. */
    fun open() {
        if (job?.isActive == true) return
        job = store.scope.launch {
            if (!read) { read = true; kept()?.let { c -> if (c.address == key()) { take(c.found, c.seen, c.at); of = c.address } } }
            if (offers.isEmpty() || of != key() || platform.now() - at > 6 * 3_600_000L) fetch()
        }
    }
    /** What was read is of: the directory chosen, or the usual lists as they are now (a list added to them is read at once). */
    private fun key() = store.prefs.directory.ifBlank { Directory.usual.joinToString(" ") { it.url } }
    /** Read anew, whatever was kept. */
    fun refresh() { job?.cancel(); job = store.scope.launch { fetch() } }
    /** Another directory: what it has is all as old as anything, the first time. */
    fun reset() { seen = emptyMap(); found = emptyList(); offers = emptyList(); refresh() }

    private suspend fun kept(): DiscoverCache? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        platform.read(FILE)?.takeIf { it.isNotEmpty() }?.let { runCatching { json.decodeFromString<DiscoverCache>(it) }.getOrNull() }
    }
    /** What the directory's lists gave, without the person's own. */
    private var listed: List<ListRead> = emptyList()
    private suspend fun take(f: List<ListRead>, before: Map<String, Pair<String, Long>>, when_: Long) {
        // A list two of them name (Nuvio's own, on its community's page too) is there once, where it came first.
        listed = f.distinctBy { it.url.trimEnd('/') }
        val all = withOwn(listed)
        val o = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { offersOf(all, platform.reads) }
        found = all; offers = o; seen = seenAt(before, o, when_); at = when_
    }
    /**
     * The lists the person added themselves come first, as they are here: a list no index names (CS Asian, a friend's) is in
     * Discover too, and what is installed from it shows so. SkyStream's aren't, as Discover has none of those.
     */
    private fun withOwn(f: List<ListRead>): List<ListRead> {
        fun same(a: String, b: String) = a.trimEnd('/') == b.trimEnd('/')
        val own = store.saved.repos.filter { !it.sky }.map { ListRead(it.url, it.name, it) } + store.saved.nuvio.map { ListRead(it.url, it.name, nuvio = it) } +
            // Add-ons added by address that no collection has (Comet, one's own): theirs too.
            listOfNotNull(store.saved.addons.filter { a -> f.none { l -> l.addons.any { it.addon.base == a.base } } }.takeIf { it.isNotEmpty() }
                ?.let { mine -> ListRead("added:stremio", "Stremio", addons = mine.map { Collected(it.base + "/manifest.json", it.copy(off = false)) }) })
        this.own = own.map { it.url }.toSet()
        return own + f.filter { l -> own.none { same(it.url, l.url) } }
    }
    /** The person's lists changed (one added here, or by sync): Discover has them as they are now. */
    fun ownChanged() { if (listed.isNotEmpty()) store.scope.launch { take(listed, seen, at) } }

    /** The lists the directory names, each read as it comes; what was there stays until the new ones are in. */
    private suspend fun fetch() = kotlinx.coroutines.coroutineScope {
        loading = true
        // New since the last reading: what wasn't seen then. The first time, nothing is.
        val base = seen
        try {
            val address = store.prefs.directory
            val lists = if (address.isBlank()) Directory.usual else {
                val text = try { platform.fetch(address) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { null }
                text?.let { Directory.read(address, it) } ?: run { store.notice = tr("The directory didn't answer. Its lists are as they were"); return@coroutineScope }
            }
            val room = kotlinx.coroutines.sync.Semaphore(6)
            suspend fun <T> one(block: suspend () -> T): T? = room.withPermit {
                try { kotlinx.coroutines.withTimeout(45_000) { block() } } catch (e: kotlinx.coroutines.TimeoutCancellationException) { null } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { null }
            }
            val got = ArrayList<Pair<Int, ListRead?>>(); val gate = kotlinx.coroutines.sync.Mutex()
            suspend fun put(p: Int, f: ListRead?) = gate.withLock { got += p to f }
            suspend fun all() = gate.withLock { got.toList() }
            // Each list's place, so they stay in the directory's order however they come.
            val jobs = ArrayList<kotlinx.coroutines.Deferred<Any?>>()
            var n = 0
            suspend fun repo(place: Int, u: String) { val r = one { store.readList(u) }; put(place, r?.takeIf { !it.sky }?.let { ListRead(it.url, it.name, it) }) }
            for (l in lists) when (l.kind) {
                "mihon", "aniyomi" -> if (platform.reads) { val p = n++; jobs += async { repo(p, l.url) } }
                "lnreader" -> { val p = n++; jobs += async { repo(p, l.url) } }
                // A Nuvio list, or a page of them (its community's): each list read as one.
                "nuvio" -> { val p = n; n += 1000; jobs += async {
                    suspend fun nuvio(place: Int, u: String, text: String?) =
                        put(place, text?.let { t -> one { parseNuvio(u, t) } }?.let { ListRead(it.url, it.name, nuvio = it) })
                    val text = one { platform.fetch(l.url) }
                    val inner = text?.let(Directory::nuvioLists).orEmpty()
                    if (inner.isEmpty()) nuvio(p, l.url, text) else inner.mapIndexed { i, u -> async { nuvio(p + i, u, one { platform.fetch(u) }) } }.awaitAll()
                } }
                "stremio" -> { val p = n++; jobs += async {
                    val text = one { platform.fetch(l.url) }
                    val all = text?.let { t -> Directory.addons(t).ifEmpty { parseAddon(addonBase(l.url), t)?.let { a -> listOf(Collected(l.url, a)) }.orEmpty() } }
                    put(p, all?.takeIf { it.isNotEmpty() }?.let { ListRead(l.url, collectionName(l.url, all), addons = it) })
                } }
                else -> { val p = n; n += 1000; jobs += async {
                    val text = one { platform.fetch(l.url) }
                    val inner = text?.let(Directory::lists).orEmpty()
                    if (inner.isEmpty()) repo(p, l.url) else inner.mapIndexed { i, u -> async { repo(p + i, u) } }.awaitAll()
                } }
            }
            // As lists come in, Discover has them: a slow one doesn't hold the rest.
            val showing = launch { while (true) { kotlinx.coroutines.delay(700); val now = all(); if (now.any { it.second != null }) take(now.sortedBy { it.first }.mapNotNull { it.second }, base, platform.now()) } }
            jobs.awaitAll(); showing.cancel()
            val done = all().sortedBy { it.first }
            unreached = done.count { it.second == null }
            val f = done.mapNotNull { it.second }
            if (f.isEmpty()) { store.notice = tr("The lists didn't answer. Try again in a moment"); return@coroutineScope }
            val now = platform.now()
            take(f, base, now); of = key()
            val keep = DiscoverCache(key(), now, f, seen)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { platform.write(FILE, json.encodeToString(DiscoverCache.serializer(), keep)) }
        } finally { loading = false }
    }

    /** Installed already: from this list, or the add-on at this address. */
    fun installed(o: Offer): Boolean = when {
        o.addon != null -> store.saved.addons.any { it.base == o.addon.addon.base }
        o.scraper != null -> nuvioOf(o)?.let { l -> l.scrapers.firstOrNull { it.id == o.id }?.let(l::on) } == true
        else -> store.saved.installed.any { it.info.internalName == o.id && it.repo?.trimEnd('/') == o.list.trimEnd('/') }
    }
    fun busy(o: Offer) = if (o.addon != null) store.busy["addon"] == true else if (o.scraper != null) store.busy["nuvio"] == true else store.busy[o.list + o.id] == true
    /** The Nuvio list a scraper is of, as it is here. */
    private fun nuvioOf(o: Offer) = store.saved.nuvio.firstOrNull { it.url == o.list }
    /** Where it can't be installed on this device, why. */
    fun not(o: Offer): String? = when {
        o.working == false -> tr("Its makers marked {1} as down", o.name)
        o.eco == Ecosystem.Mihon && platform.readsJars && o.plugin?.jar == null -> tr("{1} isn't made for this device", o.name)
        else -> null
    }
    /** The installed one, where it is. */
    fun mine(o: Offer): Installed? = if (o.plugin == null) null else store.saved.installed.firstOrNull { it.info.internalName == o.id && it.repo?.trimEnd('/') == o.list.trimEnd('/') }
    /** The list it is of, as it is here, or as Discover read it. */
    fun repoOf(o: Offer): Repo? = store.saved.repos.firstOrNull { it.url.trimEnd('/') == o.list.trimEnd('/') } ?: found.firstOrNull { it.repo?.url == o.list }?.repo

    /** Its list is added where it isn't, then it is installed as any other; an add-on that asks to be set up opens its own page first. */
    fun install(o: Offer) = store.scope.launch {
        not(o)?.let { store.notice = it; return@launch }
        val l = o.addon
        if (l != null) {
            if (o.setup) {
                if (platform.openPage(l.addon.base + "/configure")) store.notice = tr("{1} is set up on its own page. Then add it by the address it gives, under Stremio", o.name)
                else store.notice = tr("{1} is set up on its own page first: {2}", o.name, l.addon.base + "/configure")
                return@launch
            }
            if (store.addAddon(l.url).await()) { store.notice = null; done = Done(o) }; return@launch
        }
        // A scraper: its list added with only this one on, or this one turned on in it. They find streams for Cinemeta's titles, so it comes too.
        if (o.scraper != null) {
            val had = nuvioOf(o)
            if (had == null) { if (!store.addNuvio(o.list).await()) return@launch; nuvioOf(o)?.let { store.turnAll(it, false) } }
            nuvioOf(o)?.let { l -> l.scrapers.firstOrNull { it.id == o.id }?.let { x -> if (!l.on(x)) store.turn(l, x) } }
            val films = store.saved.addons.none { "cinemeta" in it.base }
            if (films) store.addAddon("https://v3-cinemeta.strem.io").await()
            if (installed(o)) done = Done(o, films)
            return@launch
        }
        val found = repoOf(o) ?: return@launch
        val repo = store.keepRepo(found)
        val info = repo.plugins.firstOrNull { it.internalName == o.id } ?: o.plugin ?: return@launch
        store.toggleInstall(info, repo).join()
        if (installed(o)) done = Done(o)
    }
    /** Taken out as from its list's page. */
    fun remove(o: Offer) = store.scope.launch {
        val l = o.addon
        if (l != null) { store.saved.addons.firstOrNull { it.base == l.addon.base }?.let { store.removeAddon(it) }; return@launch }
        // A scraper is turned off; its list stays, as the others in it may be on.
        if (o.scraper != null) { nuvioOf(o)?.let { n -> n.scrapers.firstOrNull { it.id == o.id }?.let { x -> if (n.on(x)) store.turn(n, x) } }; return@launch }
        val repo = store.saved.repos.firstOrNull { it.url.trimEnd('/') == o.list.trimEnd('/') } ?: return@launch
        val info = repo.plugins.firstOrNull { it.internalName == o.id } ?: o.plugin ?: return@launch
        store.toggleInstall(info, repo).join()
    }

    companion object { const val FILE = "discover.json" }
}

/** One of the few Discover puts first for a newcomer ("Start here"), with why in a few words. */
class Pick(val eco: Ecosystem, val list: String, val id: String, val why: String)
/** CineXDR+'s picks: a good one for each thing a newcomer comes for. Those a device can't run, or the lists don't have, are left out. */
val picks = listOf(
    Pick(Ecosystem.CloudStream, Directory.CSASIAN, "Kisskh", "Asian dramas the day they air, with subtitles"),
    Pick(Ecosystem.CloudStream, Directory.CSASIAN, "AniKoto", "Most anime, subbed and dubbed"),
    Pick(Ecosystem.CloudStream, Directory.CSASIAN, "StreamPlay", "Films and series from many sites at once"),
    Pick(Ecosystem.CloudStream, Directory.CSASIAN, "LiveTv", "News and sport channels, live"),
    Pick(Ecosystem.Mihon, Directory.MIHON, "eu.kanade.tachiyomi.extension.all.mangadex", "Manga in many languages, free to read"),
    Pick(Ecosystem.LNReader, NovelParts.LIST, "royalroad", "Web novels, free to read"),
)
/** Which picks these are: closing Start here hides these, and new ones show it again. */
val picksMark get() = picks.joinToString(",") { it.id }
/** The picks Discover has, in their order, each with why: from its own list where that is there, else any list that has it. */
fun picked(offers: List<Offer>): List<Pair<Offer, String>> = picks.mapNotNull { p ->
    val same = offers.filter { it.eco == p.eco && it.id == p.id }
    (same.firstOrNull { it.list.trimEnd('/') == p.list.trimEnd('/') } ?: same.firstOrNull())?.let { it to tr(p.why) }
}

/** What kind of thing an extension is, as a person meets it: a source of its own on Home, or one that works behind the others. */
enum class Role { Source, Behind, Subtitles }
val Offer.role: Role get() {
    val a = addon?.addon
    return when {
        a != null -> if (a.catalogs.any { !it.needs }) Role.Source else if (a.resources.any { it.name == "subtitles" } && a.resources.none { it.name == "stream" }) Role.Subtitles else Role.Behind
        scraper != null -> Role.Behind
        else -> Role.Source
    }
}
/** Its kind in a word or two, with its sign: on a card. */
val Offer.roleTag get() = when (role) { Role.Source -> "🏠 " + tr("On Home"); Role.Behind -> "🧩 " + tr("Behind the scenes"); Role.Subtitles -> "💬 " + tr("Subtitles") }
/** Its kind, said plainly: at the head of its page. */
val Offer.roleTitle get() = when (role) { Role.Source -> tr("A source on Home"); Role.Behind -> tr("Works behind the scenes"); Role.Subtitles -> tr("Adds subtitles") }
val Offer.roleSaid get() = when (role) {
    Role.Source -> if (eco == Ecosystem.Mihon || eco == Ecosystem.LNReader) tr("Pick it on Home to browse and search, and read in CineXDR+'s reader.") else tr("Pick it on Home to browse its own rows, search it and play its titles.")
    Role.Behind -> tr("It has no page of its own: when you play a film or series from another source, it finds more streams.")
    Role.Subtitles -> tr("It has no page of its own: it adds subtitles to whatever you play.")
}
