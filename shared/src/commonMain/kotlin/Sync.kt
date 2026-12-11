package com.cinexdr

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** CineXDR+'s sync (sync/). Before it moved it was skystream-sync, on the same database, kept for apps from before. */
const val SYNC_SERVER = "https://streamlah-sync.airroom.workers.dev"
/** How long a code to add a device is shown, counted down. */
const val OFFER_MS = 180_000L

/** What waits to be sent; null [data] is gone. */
@Serializable data class Out(val at: Long, val data: JsonObject? = null)
/** Ids are "kind|key". [at]: when each was last changed, here or elsewhere; the newest stands. */
@Serializable
data class SyncState(
    val code: String? = null, val cursor: Long = 0, val device: String = "", val lastAt: Long = 0,
    val at: Map<String, Long> = emptyMap(), val pending: Map<String, Out> = emptyMap(),
    /** Entries as they stand on the server, for what is only another app's, and for sources that aren't here yet. */
    val raw: Map<String, JsonObject> = emptyMap(),
    /** What other devices call a source. */
    val names: Map<String, String> = emptyMap(),
    /** Seen to the end here: nothing to go on with, though the entry stands. */
    val done: Set<String> = emptySet(),
    /** What brings titles, as every device last said it ([kitEntries], [playlistEntries]): by entry key, its plain text; "" is taken away. */
    val kits: Map<String, String> = emptyMap(),
    /** What brings titles here has gone up once: before, sync carried none of it. */
    val kitSent: Boolean = false,
    /** The keys here (TMDB, subtitles', OpenSubtitles' account, debrid) have gone up once: those added to sync later weren't sent by those already in it. */
    val keysSent: Boolean = false,
    /** Extensions' own settings from elsewhere, done here ([settingKey]): not done again. */
    val taken: Map<String, String> = emptyMap(),
    /** Playlists kept from a file whose text has gone up in pieces (or came that way), by address: how many pieces. */
    val files: Map<String, Int> = emptyMap(),
)
@Serializable data class SyncDevice(val id: String, val name: String, val lastSeen: Long)
/** What came from other devices, for one profile. */
/** Collections that came: their names (null is deleted) and the titles in and out of them (null is out), by collection. */
class Lists { val names = LinkedHashMap<String, String?>(); val items = LinkedHashMap<String, LinkedHashMap<String, Title?>>() }
/** CineXDR+'s own collections ride with the sealed keys: SkyStream Dev passes over keys it doesn't know, and the server takes no new kind. */
fun listKey(profile: String, id: String) = "SLc|$profile|$id"
fun itemKey(profile: String, id: String, t: Title) = "SLi|$profile|$id|" + md5(t.key)
class Arrived {
    val history = LinkedHashMap<String, JsonObject?>(); val library = LinkedHashMap<String, JsonObject?>(); val marks = ArrayList<JsonObject>()
    /** Manga, CineXDR+'s own, by md5 of its title's key: where it was read to, in My list, and its chapters' marks. */
    val readings = LinkedHashMap<String, Progress?>(); val books = LinkedHashMap<String, Title?>(); val pages = LinkedHashMap<String, Map<String, Float>>()
}
/** A manga's place, its being in My list, and its chapters read: entries of CineXDR+'s own, which SkyStream Dev passes over. */
fun readKey(profile: String, t: Title) = "SLh|$profile|" + md5(t.key)
fun bookKey(profile: String, t: Title) = "SLb|$profile|" + md5(t.key)
fun pagesKey(profile: String, key: String) = "SLm|$profile|" + md5(key)

private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

/**
 * What brings titles goes between CineXDR+ devices as sealed entries of its own (SkyStream Dev passes over them): the lists of extensions,
 * the extensions installed from them, Stremio add-ons and Nuvio lists, each of a kit ("s" for what profiles share, else the profile's id);
 * Live TV's playlists for all. Only what says which one it is goes: each device fetches and installs it itself.
 */
fun kitId(p: Profile) = if (p.ownExtensions) p.id else "s"
fun Saved.kitId() = kitId(ordered(profiles).firstOrNull { it.id == profile } ?: Profile(MAIN))
private val kitKinds = setOf("SLr", "SLe", "SLa", "SLn", "SLl", "SLv", "SLs", "SLx", "SLq", "SLw", "SLt", "SLo", "SLg", "SLu", "SLy", "SLp", "SLz")
fun repoKey(kit: String, url: String) = "SLr|$kit|" + md5(url.trimEnd('/'))
fun extKey(kit: String, repo: String, name: String) = "SLe|$kit|" + md5(repo.trimEnd('/') + "|" + name)
fun addonKey(kit: String, base: String) = "SLa|$kit|" + md5(base.trimEnd('/'))
fun nuvioKey(kit: String, url: String) = "SLn|$kit|" + md5(url)
fun playlistKey(url: String) = "SLl|" + md5(url)
/** Music's lists of sources, and the sources turned on from them: the same on every device, as Live TV's playlists are. */
fun musicListKey(url: String) = "SLu|" + md5(url.trimEnd('/'))
fun musicSourceKey(list: String, id: String) = "SLy|" + md5(list.trimEnd('/') + "|" + id)
fun musicListEntries(lists: List<MusicList>, on: List<MusicPlugin>): Map<String, String> =
    lists.associate { musicListKey(it.url) to JsonObject(mapOf("url" to JsonPrimitive(it.url))).toString() } +
        on.associate { musicSourceKey(it.list, it.info.id) to JsonObject(mapOf("list" to JsonPrimitive(it.list), "id" to JsonPrimitive(it.info.id))).toString() }
private fun plain(vararg x: Pair<String, JsonElement>) = JsonObject(mapOf(*x)).toString()
/** The list an installed extension came from; those from before lists were kept apart, the first that has it. */
fun Kit.repoOf(i: Installed) = i.repo ?: repos.firstOrNull { r -> r.plugins.any { it.internalName == i.info.internalName } }?.url
/** What an extension keeps of its own (a SkyStream plugin's preferences, an LNReader plugin's storage): bigger ones stay on their device. */
fun pluginKey(kit: String, repo: String, name: String) = "SLq|$kit|" + md5(repo.trimEnd('/') + "|" + name)
private const val PLUGIN_MOST = 32_000
fun kitEntries(kit: String, k: Kit): Map<String, String> {
    val out = LinkedHashMap<String, String>()
    for (i in k.installed) { val r = k.repoOf(i) ?: continue; if (i.prefs.isEmpty()) continue
        plain("prefs" to JsonObject(i.prefs.entries.sortedBy { it.key }.associate { it.key to JsonPrimitive(it.value) })).takeIf { it.length <= PLUGIN_MOST }?.let { out[pluginKey(kit, r, i.info.internalName)] = it } }
    for (r in k.repos) out[repoKey(kit, r.url)] = plain("url" to JsonPrimitive(r.url))
    for (i in k.installed) { val r = k.repoOf(i) ?: continue; out[extKey(kit, r, i.info.internalName)] = plain("repo" to JsonPrimitive(r), "name" to JsonPrimitive(i.info.internalName)) }
    for (a in k.addons) out[addonKey(kit, a.base)] = plain("base" to JsonPrimitive(a.base), "off" to JsonPrimitive(a.off))
    for (l in k.nuvio) out[nuvioKey(kit, l.url)] = plain("url" to JsonPrimitive(l.url), "turned" to JsonArray(l.turned.sorted().map(::JsonPrimitive)), "values" to JsonObject(l.values.entries.sortedBy { it.key }.associate { it.key to it.value }))
    return out
}
/** A playlist kept from a file goes too: its text follows in pieces ([partKey]). */
fun playlistEntries(all: List<Playlist>) = all.associate { playlistKey(it.url) to plain("url" to JsonPrimitive(it.url), "name" to JsonPrimitive(it.name)) }
/**
 * Live TV's row on Home: on or not, the channels put first in their order, those taken out, the playlists and sources left out;
 * the person's own groups of channels, and the one the row shows.
 */
const val LIVE_ENTRY = "SLv|live"
fun liveEntry(p: Prefs) = plain("home" to JsonPrimitive(p.liveHome), "pinned" to JsonArray(p.livePinned.map(::JsonPrimitive)),
    "hidden" to JsonArray(p.liveHidden.sorted().map(::JsonPrimitive)), "off" to JsonArray(p.liveOff.sorted().map(::JsonPrimitive)),
    "groups" to JsonArray(p.liveGroups.map { g -> JsonObject(mapOf("id" to JsonPrimitive(g.id), "name" to JsonPrimitive(g.name), "keys" to JsonArray(g.keys.map(::JsonPrimitive)))) }),
    "row" to JsonPrimitive(p.liveRowFrom))
/** The groups in Live TV's entry; null where it came from a version without them. */
fun liveGroupsOf(x: JsonObject): List<LiveGroup>? = (x["groups"] as? JsonArray)?.mapNotNull { e ->
    val o = e as? JsonObject ?: return@mapNotNull null
    fun text(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
    LiveGroup(text("id") ?: return@mapNotNull null, text("name").orEmpty(), (o["keys"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull })
}
private val LIVE_DEFAULT = liveEntry(Prefs())
/** The person's own servers (Jellyfin, Emby, Plex, shares), as they are kept: their passwords go apart, as [secretKey]. */
fun serverKey(id: String) = "SLs|" + md5(id)
private val whole = Json { encodeDefaults = true; ignoreUnknownKeys = true; explicitNulls = false }
fun serverEntries(all: List<MediaServer>) = all.associate { serverKey(it.id) to whole.encodeToString(MediaServer.serializer(), it) }
fun serverOf(plain: String) = runCatching { whole.decodeFromString(MediaServer.serializer(), plain) }.getOrNull()
/** A secret of this device's: a profile's sign-ins to trackers ("trackers-<profile>"), a server's password ("server-<id>"). */
fun secretKey(name: String) = "SLx|" + md5(name)
fun secretEntry(name: String, v: String) = plain("name" to JsonPrimitive(name), "v" to JsonPrimitive(v))
fun secretNames(profiles: List<Profile>, servers: List<MediaServer>) = profiles.map { "trackers-${it.id}" } + servers.map { "server-${it.id}" }
/** Settings that are the person's rather than the device's: subtitles and how they look, what plays next, history, searching, labels, the readers. */
private val PERSONAL = listOf("showSubtitles", "subtitleLang", "audio", "audioToo", "size", "ground", "raise", "boost", "autoNext", "speed", "skips", "aniSkip", "introDb", "sendSkips", "autoSkip", "matchNames",
    "history", "checkNew", "banner", "autoUpdate", "step", "early", "hints", "elsewhere", "streamWait", "reuseLinks", "reuseHours", "hide", "playFirst", "playLast", "text", "textSolid", "edge", "outline", "bold", "font", "box", "boxTint",
    "names", "tags", "posterSizes", "hiddenTabs", "media", "hiddenMedia", "mediaSource", "placed", "mediaOrder", "language", "sayLabels", "exploreAnime", "exploreManga", "exploreLanguage", "bullets", "bulletSize", "bulletSpeed", "encoding", "readingOf", "reader", "adult",
    "bookSize", "bookLines", "paper", "bookSerif", "bookWide", "bookRate", "bookSpeed", "bookAwake", "bookVolumeKeys", "bookVolumeInverted", "bookTint", "bookTintStrength", "onlineVoices", "pauseDetails", "openingStreams", "startRating", "directory", "picksClosed", "heroTrailers", "trailerSound", "trailerWait", "deviceNames", "liveRound")
const val PREFS_ENTRY = "SLv|prefs"
fun personal(p: Prefs): String { val o = whole.encodeToJsonElement(Prefs.serializer(), p).jsonObject; return JsonObject(PERSONAL.mapNotNull { k -> o[k]?.let { k to it } }.toMap()).toString() }
private val PERSONAL_DEFAULT by lazy { personal(Prefs()) }
/** [p] with the person's settings of [plain] (from [personal]); what it doesn't say stays. */
fun withPersonal(p: Prefs, plain: String): Prefs = runCatching {
    val got = Json.parseToJsonElement(plain).jsonObject.filterKeys { it in PERSONAL }
    whole.decodeFromJsonElement(Prefs.serializer(), JsonObject(whole.encodeToJsonElement(Prefs.serializer(), p).jsonObject + got))
}.getOrDefault(p)
/** A profile's searches, newest first. */
fun searchKey(profile: String) = "SLw|$profile"
fun searchEntry(all: List<String>) = JsonArray(all.map(::JsonPrimitive)).toString()
/** Which title a person said a video is, for its subtitles and skips. */
fun matchKey(title: String) = "SLt|" + md5(title)
fun matchEntries(all: Map<String, Match>) = all.entries.associate { (k, m) -> matchKey(k) to plain("key" to JsonPrimitive(k), "match" to whole.encodeToJsonElement(Match.serializer(), m)) }
fun matchOf(plain: String) = runCatching { val o = Json.parseToJsonElement(plain).jsonObject; o.text("key")!! to whole.decodeFromJsonElement(Match.serializer(), o["match"]!!) }.getOrNull()
/**
 * One of an extension's own settings: a CloudStream extension's ([kind] "c", by its store of preferences) or a Mihon source's
 * ("m", by the source's id). Only those the person changed go: they are told apart from what an extension keeps by itself.
 */
fun settingKey(kind: String, store: String, key: String) = "SLg|$kind|" + md5("$store|$key")
fun settingEntry(of: String, store: String, key: String, value: JsonElement) = plain("of" to JsonPrimitive(of), "store" to JsonPrimitive(store), "key" to JsonPrimitive(key), "value" to value)
/** What a CloudStream extension's settings screen changed, from [before] to [after]: by [settingKey]. */
fun settingsChanged(of: String, before: Map<String, Map<String, String>>, after: Map<String, Map<String, String>>): Map<String, String> {
    val out = LinkedHashMap<String, String>()
    for (store in before.keys + after.keys) {
        val b = before[store].orEmpty(); val a = after[store].orEmpty()
        for (k in b.keys + a.keys) if (b[k] != a[k] && (a[k]?.length ?: 0) <= 16_000) out[settingKey("c", store, k)] = settingEntry(of, store, k, a[k]?.let(::JsonPrimitive) ?: JsonNull)
    }
    return out
}
/** Whether a profile has extensions of its own. */
fun ownKey(profile: String) = "SLo|$profile"
fun ownEntries(all: List<Profile>) = all.associate { ownKey(it.id) to if (it.ownExtensions) "1" else "0" }
/** A profile's own picture: its name ([Profile.photo]); its text goes in pieces, as a playlist file's does ([photoUrl]). */
fun photoKey(profile: String) = "SLp|$profile"
fun photoEntries(all: List<Profile>) = all.mapNotNull { p -> p.photo?.let { photoKey(p.id) to it } }.toMap()
/** How long a profile has watched on one device ([Saved.watched], by "profile|device"): each device sends only its own count, which only grows. */
fun watchKey(key: String) = "SLz|$key"
fun watchEntries(all: Map<String, Long>) = all.entries.associate { (k, v) -> watchKey(k) to v.toString() }
/** [here]'s counts with those of [came] (sync's entries, or a backup's): the larger of each stands; a count taken away elsewhere ("") goes. */
fun watchedWith(here: Map<String, Long>, came: Map<String, String>): Map<String, Long> {
    val out = LinkedHashMap(here)
    for ((k, v) in came) { if (!k.startsWith("SLz|")) continue; val key = k.removePrefix("SLz|")
        if (v.isEmpty()) out.remove(key) else v.toLongOrNull()?.let { n -> out[key] = maxOf(n, out[key] ?: 0) } }
    return out
}
/** A piece of a playlist file's text; what a device keeps of it while the rest comes. */
fun partKey(url: String, i: Int) = "SLf|" + md5(url) + "|" + i
fun partFile(url: String, i: Int) = "syncpart-" + md5(url) + "-" + i + ".txt"
/** Bigger files stay on their device. A piece is small enough for any one entry. */
const val FILE_MOST = 400_000; private const val PIECE = 24_000

/** Keep watching, My list, profiles and keys, the same on every device with the code. */
class Sync(private val store: Store, private val server: String = SYNC_SERVER) {
    private val platform get() = store.platform
    var state by mutableStateOf(SyncState()); private set
    var error by mutableStateOf<String?>(null); private set
    var busy by mutableStateOf(false); private set
    val on get() = state.code != null
    private val one = Mutex()
    private val saving = Mutex()

    suspend fun start() {
        state = withContext(Dispatchers.Default) { platform.read("sync.json")?.let { runCatching { json.decodeFromString<SyncState>(it) }.getOrNull() } ?: SyncState() }
    }
    private fun set(s: SyncState) { state = s; store.scope.launch { saving.withLock { val now = state; withContext(Dispatchers.Default) { platform.write("sync.json", json.encodeToString(now)) } } } }
    private fun names() = SourceNames(store.saved.installed, state.names)

    // Changes made here

    private fun put(id: String, data: JsonObject?, at: Long = platform.now()) = put(mapOf(id to Out(at, data)))
    private fun put(all: Map<String, Out>) {
        if (all.isEmpty()) return
        val s = state
        set(s.copy(at = s.at + all.mapValues { it.value.at }, pending = s.pending + all, raw = s.raw - all.keys + all.mapNotNull { (id, o) -> o.data?.takeIf { keeps(id) }?.let { id to it } }, done = s.done - all.keys))
    }
    private fun keeps(id: String) = (id.startsWith("h|") || id.startsWith("b|")) && !split(id.substring(2)).second.startsWith("EP_")
    /** What is new in [now] goes out. What is missing is not taken for removed: the list is only so long. */
    fun noticed(old: Saved, now: Saved) {
        if (!on) return
        val pre = prefix(now.profile)
        if (old.profile == now.profile) {
            val n by lazy { names() }
            if (old.history !== now.history) { val had = old.history.toHashSet(); for (p in now.history) if (p !in had && own(p.title, n)) put(mapOf("k|" + readKey(now.profile, p.title) to Out(p.at.coerceAtLeast(1), sealed(json.encodeToString(Progress.serializer(), p))))) else if (p !in had) { val id = "h|$pre${syncKey(p.title.url)}"; form(p, state.raw[id], n)?.let { put(id, it) } } }
            if (old.library !== now.library) { val had = old.library.map { it.key }.toHashSet(); for (t in now.library) if (t.key !in had && own(t, n)) put("k|" + bookKey(now.profile, t), sealed(json.encodeToString(Title.serializer(), t))) else if (t.key !in had) { val id = "b|$pre${syncKey(t.url)}"; form(t, state.raw[id], n)?.let { put(id, it) } } }
            if (old.marks !== now.marks) for ((key, m) in now.marks) if (old.marks[key] != m && n.provider(key.substringBefore('|')) == null) put("k|" + pagesKey(now.profile, key), sealed(buildJsonObject { put("key", key); put("marks", buildJsonObject { m.forEach { (e, v) -> put(e, v) } }) }.toString())) else if (old.marks[key] != m) { val url = key.substringAfter('|'); n.provider(key.substringBefore('|'))?.let { by -> marksForm(url, by, m, platform.now())?.let { put("h|$pre${marksKey(url)}", it) } } }
        }
        if (old.profiles !== now.profiles) { val had = old.profiles.associateBy { it.id }; for (p in now.profiles) if (had[p.id] != p && (had[p.id]?.updatedAt ?: 0) != p.updatedAt) put("p|${p.id}", form(p), p.updatedAt) }
        if (old.profile == now.profile && old.collections !== now.collections) lists(now.profile, old.collections, now.collections)
        if (old.profile == now.profile && old.music !== now.music) { val at = platform.now(); put(musicChanges(now.profile, old.music, now.music).map { (k, v) -> "k|$k" to Out(at, v?.let { sealed(it) }) }.toMap()) }
        if (old.profile == now.profile && (old.repos !== now.repos || old.installed !== now.installed || old.addons !== now.addons || old.nuvio !== now.nuvio || old.profiles !== now.profiles)) {
            // A profile that takes extensions of its own (or gives them up) sends what it has now, under its own name.
            val was = old.kitId(); val is_ = now.kitId()
            kitChanged(if (was == is_) kitEntries(was, old.kit()) else emptyMap(), kitEntries(is_, now.kit()))
        }
        if (old.playlists !== now.playlists) kitChanged(playlistEntries(old.playlists), playlistEntries(now.playlists))
        if (old.musicLists !== now.musicLists || old.musicPlugins !== now.musicPlugins) kitChanged(musicListEntries(old.musicLists, old.musicPlugins), musicListEntries(now.musicLists, now.musicPlugins))
        if (old.servers !== now.servers) kitChanged(serverEntries(old.servers), serverEntries(now.servers))
        if (old.matches !== now.matches) kitChanged(matchEntries(old.matches), matchEntries(now.matches))
        if (old.profiles !== now.profiles) kitChanged(ownEntries(old.profiles) + photoEntries(old.profiles), ownEntries(now.profiles) + photoEntries(now.profiles))
        if (old.prefs !== now.prefs) personal(now.prefs).let { p -> if (p != personal(old.prefs)) kitChanged(mapOf(PREFS_ENTRY to personal(old.prefs)), mapOf(PREFS_ENTRY to p)) }
        if (old.watched !== now.watched) kitChanged(watchEntries(old.watched), watchEntries(now.watched))
        if (old.profile == now.profile && old.searches != now.searches) kitChanged(mapOf(searchKey(now.profile) to searchEntry(old.searches)), mapOf(searchKey(now.profile) to searchEntry(now.searches)))
        if (old.prefs.liveHome != now.prefs.liveHome || old.prefs.livePinned != now.prefs.livePinned || old.prefs.liveHidden != now.prefs.liveHidden || old.prefs.liveOff != now.prefs.liveOff
            || old.prefs.liveGroups != now.prefs.liveGroups || old.prefs.liveRowFrom != now.prefs.liveRowFrom)
            kitChanged(mapOf(LIVE_ENTRY to liveEntry(old.prefs)), mapOf(LIVE_ENTRY to liveEntry(now.prefs)))
        if (old.keys != now.keys) sealedKeys(now.keys).forEach { (k, v) -> if (sealedKeys(old.keys)[k] != v) put("k|$k", if (v.isEmpty()) null else sealed(v)) }
    }
    /** Each collection's name, and each title in it, as an entry of its own: one entry holds only so much. */
    private fun lists(profile: String, old: List<OwnList>, now: List<OwnList>, all: MutableMap<String, Out>? = null) {
        val out = all ?: LinkedHashMap(); val at = platform.now()
        fun send(key: String, plain: String?) { out["k|$key"] = Out(if (all != null) 1 else at, plain?.let { sealed(it) }) }
        val was = old.associateBy { it.id }
        for (c in now) {
            val o = was[c.id]
            if (o?.name != c.name) send(listKey(profile, c.id), c.name)
            val had = o?.items.orEmpty().map { it.key }.toHashSet(); val has = c.items.map { it.key }.toHashSet()
            for (t in c.items) if (t.key !in had) send(itemKey(profile, c.id, t), json.encodeToString(Title.serializer(), t))
            for (t in o?.items.orEmpty()) if (t.key !in has) send(itemKey(profile, c.id, t), null)
        }
        val still = now.map { it.id }.toHashSet()
        for (o in old) if (o.id !in still) { send(listKey(profile, o.id), null); for (t in o.items) send(itemKey(profile, o.id, t), null) }
        if (all == null) put(out)
    }
    /** SkyStream Dev's four, then CineXDR+'s own (which it passes over): OpenSubtitles' account and the debrid services. */
    /** The keys sync carried later than the others (OpenSubtitles' account, debrid): an app before them passed over them. */
    private val LATER_KEYS = listOf("SLk|os_name", "SLk|os_password", "SLk|rd", "SLk|ad", "SLk|torbox").map { "k|$it" }.toSet()
    private fun sealedKeys(k: Keys) = mapOf("tmdb_api_key" to k.tmdb, "player_os_key" to k.osKey, "player_subdl_key" to k.subdl, "player_ss_key" to k.subsource,
        "SLk|os_name" to k.osName, "SLk|os_password" to k.osPassword, "SLk|rd" to k.rd, "SLk|ad" to k.ad, "SLk|torbox" to k.torbox, "SLk|introdb" to k.introDb)
    /** What changed from [was] to [now] goes, unless it is what the others said already (it came from them). */
    private fun kitChanged(was: Map<String, String>, now: Map<String, String>) {
        if (!on) return
        val known = state.kits; val out = LinkedHashMap<String, String?>()
        for ((id, v) in now) if (was[id] != v && known[id] != v) out[id] = v
        for (id in was.keys - now.keys) if (known[id] != "") out[id] = null
        sendKit(out, platform.now())
    }
    /** What is here and the others haven't heard of at all: the older of the two, so that what they did since stands. */
    fun kitUnsent(here: Map<String, String>) { if (on) sendKit(here.filterKeys { it !in state.kits }.filter { (id, v) -> !(id == LIVE_ENTRY && v == LIVE_DEFAULT || id == PREFS_ENTRY && v == PERSONAL_DEFAULT || id.startsWith("SLo|") && v == "0" || id.startsWith("SLw|") && v == "[]") }, 1) }
    /** The keys here the others haven't heard of at all: the older of the two, so a key changed on another device stands. */
    private fun keysUnsent() = put(sealedKeys(store.saved.keys).filter { (k, v) -> v.isNotEmpty() && "k|$k" !in state.at }.entries.associate { (k, v) -> "k|$k" to Out(1, sealed(v)) })
    /** Extensions' own settings changed here: they go, and aren't done here again when they come back. */
    fun settings(changed: Map<String, String>) {
        if (!on || changed.isEmpty()) return
        set(state.copy(taken = state.taken + changed)); sendKit(changed.filter { (id, v) -> state.kits[id] != v }, platform.now())
    }
    fun took(done: Map<String, String>) { if (done.isNotEmpty()) set(state.copy(taken = state.taken + done)) }
    /** A secret here changed (a sign-in, a server's password): the others have it too, or lose it. */
    fun secretChanged(name: String) { if (on) store.scope.launch {
        val v = platform.secret(name); val id = secretKey(name)
        if (state.kits[id].orEmpty() != (v?.let { secretEntry(name, it) }).orEmpty()) sendKit(mapOf(id to v?.let { secretEntry(name, it) }), platform.now())
    } }
    /** Playlists kept from a file, and profiles' own pictures: their text goes up once, in pieces; those taken away, their pieces with them. */
    private suspend fun sendFiles() {
        val kept = store.saved.playlists.filter { it.kept }.associate { it.url to it.url.removePrefix(KEPT) } +
            store.profiles.mapNotNull { it.photo }.associate { photoUrl(it) to photoFile(it) }
        for ((url, file) in kept) {
            if (url in state.files) continue
            val text = platform.read(file)?.takeIf { it.isNotEmpty() } ?: continue
            if (text.length > FILE_MOST) { set(state.copy(files = state.files + (url to 0))); continue }
            val pieces = text.chunked(PIECE)
            put(pieces.withIndex().associate { (i, t) -> "k|" + partKey(url, i) to Out(1, sealed(plain("of" to JsonPrimitive(pieces.size), "t" to JsonPrimitive(t)))) })
            set(state.copy(files = state.files + (url to pieces.size)))
        }
        val gone = state.files.filterKeys { it !in kept }
        if (gone.isEmpty()) return
        val now = platform.now()
        put(gone.flatMap { (u, n) -> (0 until n).map { "k|" + partKey(u, it) to Out(now) } }.toMap())
        set(state.copy(files = state.files - gone.keys))
    }
    /** A playlist file put together here from its pieces: they don't go up again. */
    fun fileTaken(url: String, pieces: Int) = set(state.copy(files = state.files + (url to pieces)))
    private fun sendKit(out: Map<String, String?>, at: Long) {
        if (out.isEmpty()) return
        set(state.copy(kits = state.kits + out.mapValues { it.value ?: "" }))
        put(out.entries.associate { (id, v) -> "k|$id" to Out(at, v?.let { sealed(it) }) })
    }
    private fun sealed(v: String) = buildJsonObject { put("v", seal(state.code!!, v)) }
    /** One episode's place, as SkyStream Dev keeps it. */
    fun episode(p: Progress) {
        if (!on || p.number == null) return
        val o = form(p, null, names()) ?: return
        put("h|${prefix(store.saved.profile)}EP_${syncKey(token(p.data))}", o)
    }
    /** Seen to the end: the others hear it, and here it doesn't come back by itself. */
    fun ended(p: Progress) {
        if (!on) return
        if (own(p.title, names())) { put("k|" + readKey(store.saved.profile, p.title), null); return }
        val id = "h|${prefix(store.saved.profile)}${syncKey(p.title.url)}"
        form(p, state.raw[id], names())?.let { put(id, it); set(state.copy(done = state.done + id)) }
    }
    fun gone(kind: String, t: Title) {
        if (!on) return
        // Either way it went up: a source installed since may have changed which.
        val mine = "k|" + (if (kind == "h") readKey(store.saved.profile, t) else bookKey(store.saved.profile, t))
        val theirs = "$kind|${prefix(store.saved.profile)}${syncKey(t.url)}"
        put(listOfNotNull(mine.takeIf { it in state.at || own(t, names()) }, theirs.takeIf { it in state.at || !own(t, names()) }).associateWith { Out(platform.now()) })
    }
    /**
     * Kept whole in CineXDR+'s own sealed entries: manga and novels, and titles of what SkyStream Dev has no name for
     * (Stremio add-ons, Explore's through them, media servers, links). Only CloudStream's sources go in its form.
     */
    private fun own(t: Title, n: SourceNames) = t.read || n.provider(t.source) == null
    fun profileGone(id: String) { if (on) put("p|$id", null) }
    /** Every episode's place in the profile in use. */
    fun placesGone() { if (on) { val pre = "h|${prefix(store.saved.profile)}EP_"; val now = platform.now(); put(state.at.keys.filter { it.startsWith(pre) }.associateWith { Out(now) }) } }

    // Sending and taking

    private fun headers(code: String) = mapOf("x-app" to "streamlah", "authorization" to "Bearer $code", "x-device-id" to state.device, "x-device-name" to enc(nameOf(state.device, platform.deviceName)))
    private fun enc(x: String) = x.encodeToByteArray().joinToString("") { b -> val c = b.toInt() and 0xff; if (c < 128 && (c.toChar().isLetterOrDigit() || c.toChar() in "-_.~")) c.toChar().toString() else "%" + c.toString(16).uppercase().padStart(2, '0') }
    private fun dec(x: String): String { val out = ArrayList<Byte>(); var i = 0; while (i < x.length) { val h = if (x[i] == '%' && i + 2 < x.length) x.substring(i + 1, i + 3).toIntOrNull(16) else null; if (h != null) { out += h.toByte(); i += 3 } else { out += x[i].toString().encodeToByteArray().toList(); i++ } }; return out.toByteArray().decodeToString() }
    private suspend fun ask(path: String, code: String, body: String? = null) = withTimeout(20_000) { platform.send(server + path, headers(code), body) }

    private var lastTurn = 0L
    /** Its turn while the app is open: at once when there is something to send, else a minute apart (asked every few seconds, a phone's radio never rested). */
    suspend fun turn() {
        if (state.pending.isEmpty() && state.kitSent && state.keysSent && platform.now() - lastTurn < 60_000) return
        lastTurn = platform.now(); run()
    }

    /** Sends what changed here, then takes what changed elsewhere. */
    suspend fun run() {
        if (!on || one.isLocked) return
        one.withLock {
            busy = true
            try {
                if (!state.kitSent) { kitUnsent(store.kitEntriesAll()); set(state.copy(kitSent = true)) }
                // Keys an older app heard of but couldn't take (it passed over them): read again from the start, once.
                if (!state.keysSent) { set(state.copy(cursor = 0, at = state.at - LATER_KEYS)); keysUnsent(); set(state.copy(keysSent = true)) }
                sendFiles()
                push(); pull(); set(state.copy(lastAt = platform.now())); error = null }
            catch (e: TimeoutCancellationException) { error = tr("The server didn't answer") }
            catch (e: CancellationException) { throw e }
            catch (e: Throwable) { error = if (e is EngineError) e.message else if (e.message?.contains("resolve host") == true) tr("There is no connection") else tr("The server can't be reached") }
            finally { busy = false }
        }
        // What the others added or took away: brought here, apart from sync's own turn, as it fetches and installs.
        if (on && state.kits.isNotEmpty()) store.scope.launch { runCatching { store.takeKit() } }
    }
    private suspend fun push() {
        while (true) {
            val code = state.code ?: return
            // Pieces of files go one at a time, after the rest: one the server won't take is let go, and sync goes on.
            val small = state.pending.entries.filter { !it.key.startsWith("k|SLf|") }
            val batch = (small.ifEmpty { state.pending.entries.take(1) }).take(300).associate { it.key to it.value }
            if (batch.isEmpty()) return
            val piece = if (small.isEmpty()) batch.keys.single() else null
            val body = withContext(Dispatchers.Default) { buildJsonObject { put("entries", buildJsonArray { for ((id, o) in batch) add(buildJsonObject { put("kind", id.substringBefore('|')); put("key", id.substringAfter('|')); put("updatedAt", o.at); put("deleted", o.data == null); o.data?.let { put("data", it) } }) }) }.toString() }
            val a = ask("/v1/push", code, body)
            if (a.code == 404) { stop(); throw EngineError(tr("That sync isn't there any more")) }
            if (!a.ok && piece != null && a.code in 400..499) { set(state.copy(pending = state.pending - piece)); continue }
            if (!a.ok) throw EngineError(tr("The server answered {1}", a.code))
            // Changed again on its way: it goes once more.
            set(state.copy(pending = state.pending.filter { (id, o) -> batch[id] != o }))
        }
    }
    private suspend fun pull() {
        val code = state.code ?: return
        val a = ask("/v1/changes?since=${state.cursor}", code)
        if (a.code == 404) { stop(); throw EngineError(tr("That sync isn't there any more")) }
        if (!a.ok) throw EngineError(tr("The server answered {1}", a.code))
        val o = withContext(Dispatchers.Default) { json.parseToJsonElement(a.text).jsonObject }
        val seq = o.long("seq") ?: return
        if (state.code != code) return
        val at = HashMap(state.at); val raw = HashMap(state.raw); val learned = HashMap(state.names); val done = HashSet(state.done); val kits = HashMap<String, String>()
        val by = LinkedHashMap<String, Arrived>(); val profiles = LinkedHashMap<String, JsonObject?>(); var keys = store.saved.keys; val lists = LinkedHashMap<String, Lists>(); val music = LinkedHashMap<String, LinkedHashMap<String, String?>>()
        for (e in (o["entries"] as? JsonArray).orEmpty().map { it.jsonObject }) {
            val kind = e.text("kind") ?: continue; val key = e.text("key") ?: continue; val id = "$kind|$key"
            val theirs = e.long("updatedAt") ?: 0
            if (theirs <= (at[id] ?: 0)) continue
            at[id] = theirs
            val data = (e["data"] as? JsonObject)?.takeIf { (e["deleted"] as? JsonPrimitive)?.booleanOrNull != true }
            val provider = data?.text("provider"); SourceNames.short(provider)?.let { learned[it] = provider!! }
            when (kind) {
                "h", "b" -> {
                    val (profile, own) = split(key); val to = by.getOrPut(profile) { Arrived() }
                    if (kind == "h" && own.startsWith("EP_")) { if (data != null) to.marks += data }
                    else { (if (kind == "h") to.history else to.library)[own] = data; if (data != null) raw[id] = data else raw.remove(id); done.remove(id) }
                }
                "p" -> profiles[key] = data
                "k" -> { val v = if (data == null) "" else unseal(code, data.text("v").orEmpty()) ?: continue
                    if (key.substringBefore('|') in kitKinds) { kits[key] = v; continue }
                    // A piece of a playlist file: kept in a file of its own until the rest is here.
                    if (key.startsWith("SLf|")) { val p = key.split('|'); if (p.size == 3) platform.write("syncpart-${p[1]}-${p[2]}.txt", v); continue }
                    if (key.startsWith("SLh|") || key.startsWith("SLb|") || key.startsWith("SLm|")) {
                        val p = key.split('|'); if (p.size < 3) continue
                        val to = by.getOrPut(p[1]) { Arrived() }
                        when (p[0]) {
                            "SLh" -> to.readings[p[2]] = if (data == null) null else runCatching { json.decodeFromString(Progress.serializer(), v) }.getOrNull() ?: continue
                            "SLb" -> to.books[p[2]] = if (data == null) null else runCatching { json.decodeFromString(Title.serializer(), v) }.getOrNull() ?: continue
                            else -> if (data != null) runCatching { json.parseToJsonElement(v).jsonObject }.getOrNull()?.let { o -> val k = o.text("key") ?: return@let
                                to.pages[k] = (o["marks"] as? JsonObject)?.mapNotNull { (e, x) -> (x as? JsonPrimitive)?.floatOrNull?.let { e to it.coerceIn(0f, 1f) } }?.toMap().orEmpty() }
                        }
                        continue
                    }
                    if (isMusicKey(key)) { musicProfile(key)?.let { p -> music.getOrPut(p) { LinkedHashMap() }[key] = v.takeIf { data != null } }; continue }
                    if (key.startsWith("SLc|") || key.startsWith("SLi|")) {
                        val p = key.split('|'); if (p.size < 3) continue
                        val l = lists.getOrPut(p[1]) { Lists() }
                        if (p[0] == "SLc") l.names[p[2]] = v.takeIf { data != null }
                        else if (p.size >= 4) l.items.getOrPut(p[2]) { LinkedHashMap() }[p[3]] = if (data == null) null else runCatching { json.decodeFromString(Title.serializer(), v) }.getOrNull() ?: continue
                        continue
                    }
                    keys = when (key) { "tmdb_api_key" -> keys.copy(tmdb = v); "player_os_key" -> keys.copy(osKey = v); "player_subdl_key" -> keys.copy(subdl = v); "player_ss_key" -> keys.copy(subsource = v)
                        "SLk|os_name" -> keys.copy(osName = v); "SLk|os_password" -> keys.copy(osPassword = v); "SLk|rd" -> keys.copy(rd = v); "SLk|ad" -> keys.copy(ad = v); "SLk|torbox" -> keys.copy(torbox = v); "SLk|introdb" -> keys.copy(introDb = v); else -> keys } }
            }
        }
        val n = SourceNames(store.saved.installed, learned)
        store.arrived(profiles, by, keys, n)
        if (lists.isNotEmpty()) store.arrivedLists(lists)
        if (music.isNotEmpty()) store.arrivedMusic(music)
        set(state.copy(cursor = seq, at = at + state.at.filter { (id, t) -> t > (at[id] ?: 0) }, raw = raw + state.pending.mapNotNull { (id, p) -> p.data?.takeIf { keeps(id) }?.let { id to it } }, names = learned, done = done, kits = state.kits + kits))
    }
    /** What stands for [profile] and isn't shown yet, as its source only came now. */
    fun standing(profile: String): Arrived {
        val out = Arrived()
        if (on) for ((id, o) in state.raw) { val (p, key) = split(id.substring(2)); if (p == profile && id !in state.done) (if (id.startsWith("h|")) out.history else out.library)[key] = o }
        return out
    }

    // Joining

    private fun deviceId() { if (state.device.isEmpty()) set(state.copy(device = newCode().take(16))) }
    suspend fun create(): String? = tried {
        deviceId(); val code = newCode()
        if (!ask("/v1/spaces", code, "{}").ok) return@tried tr("The server didn't take it. Try again")
        enable(code); null
    }
    /** What went wrong, or null. */
    suspend fun join(typed: String): String? = tried {
        deviceId()
        // Six digits: a code a device that syncs shows ([offer]), for the sync code itself.
        val digits = typed.filter { it.isDigit() }
        if (digits.length == 6 && typed.none { it.isLetter() }) {
            val a = withTimeout(20_000) { platform.send("$server/v1/pair/$digits", emptyMap(), null) }
            val got = if (a.ok) runCatching { json.parseToJsonElement(a.text).jsonObject.text("code") }.getOrNull() else null
            return@tried if (got == null) tr("That code wasn't found, or is over. Show a new one on your other device") else join(got)
        }
        val code = plainCode(typed)
        if (code.length != 20) return@tried tr("A code has 6 digits, or 20 letters and digits")
        val a = ask("/v1/changes?since=0", code)
        if (a.code == 404 || a.code == 400) tr("That code wasn't found. Check it and try again") else if (!a.ok) tr("The server answered {1}", a.code) else {
            // What the others call the sources, so that ours are called the same.
            val calls = runCatching { withContext(Dispatchers.Default) { json.parseToJsonElement(a.text).jsonObject["entries"]!!.jsonArray.mapNotNull { e -> (e.jsonObject["data"] as? JsonObject)?.text("provider")?.let { p -> SourceNames.short(p)?.let { it to p } } }.toMap() } }.getOrDefault(emptyMap())
            enable(code, calls); null
        }
    }
    private suspend fun tried(f: suspend () -> String?): String? = try { f() } catch (e: TimeoutCancellationException) { tr("The server didn't answer") } catch (e: CancellationException) { throw e } catch (_: Throwable) { tr("The server can't be reached") }
    private suspend fun enable(code: String, calls: Map<String, String> = emptyMap()) {
        // The keys go up below with the rest: nothing of them is left to send.
        set(SyncState(code = code, device = state.device, names = calls, keysSent = true))
        val all = LinkedHashMap<String, Out>()
        fun add(id: String, data: JsonObject, at: Long) { all[id] = Out(at, data) }
        // Everything here goes up once; the newer of each stands.
        val n = names(); val s = store.saved
        fun shelf(profile: String, x: Shelf) {
            val pre = prefix(profile)
            for (p in x.history) form(p, null, n)?.let { add("h|$pre${syncKey(p.title.url)}", it, p.at.coerceAtLeast(1)) }
            for (t in x.library) form(t, null, n)?.let { add("b|$pre${syncKey(t.url)}", it, 1) }
            for (p in x.history) if (own(p.title, n)) add("k|" + readKey(profile, p.title), sealed(json.encodeToString(Progress.serializer(), p)), p.at.coerceAtLeast(1))
            for (t in x.library) if (own(t, n)) add("k|" + bookKey(profile, t), sealed(json.encodeToString(Title.serializer(), t)), 1)
            for ((key, m) in x.marks) if (n.provider(key.substringBefore('|')) == null) add("k|" + pagesKey(profile, key), sealed(buildJsonObject { put("key", key); put("marks", buildJsonObject { m.forEach { (e, v) -> put(e, v) } }) }.toString()), 1)
            for ((key, m) in x.marks) { val url = key.substringAfter('|'); n.provider(key.substringBefore('|'))?.let { by -> marksForm(url, by, m, 1)?.let { add("h|$pre${marksKey(url)}", it, 1) } } }
        }
        shelf(s.profile, s.shelf())
        lists(s.profile, emptyList(), s.collections, all)
        fun music(profile: String, m: MusicSaved) = musicEntries(profile, m).forEach { (k, v) -> all["k|$k"] = Out(1, sealed(v)) }
        music(s.profile, s.music)
        for (p in store.profiles) if (p.id != s.profile) music(p.id, store.shelfOf(p.id).music)
        for (p in store.profiles) if (p.id != s.profile) lists(p.id, emptyList(), store.shelfOf(p.id).collections, all)
        for (p in store.profiles) { if (p.id != s.profile) shelf(p.id, store.shelfOf(p.id)); add(
                // A first profile with no name or picture of its own gives way to the one the others have, whatever its colours.
                "p|${p.id}", form(p), if (p.id == MAIN && p.name.isBlank() && p.avatar == ROBOT && p.pin == null) 1 else p.updatedAt) }
        sealedKeys(s.keys).forEach { (k, v) -> if (v.isNotEmpty()) add("k|$k", sealed(v), 1) }
        put(all)
        run()
    }
    /** Stops here; what is here stays, and the other devices go on. */
    fun stop() { set(SyncState(device = state.device)); error = null }

    suspend fun devices(): List<SyncDevice> { val code = state.code ?: return emptyList(); val a = ask("/v1/devices", code); return if (!a.ok) emptyList() else runCatching { json.parseToJsonElement(a.text).jsonObject["devices"]!!.jsonArray.map { val o = it.jsonObject; SyncDevice(o.text("id")!!, dec(o.text("name")!!), o.long("lastSeen") ?: 0) } }.getOrDefault(emptyList()) }
    /** The name the person gave a device, else its own. */
    fun nameOf(id: String, own: String) = store.prefs.deviceNames[id] ?: own
    /** A device's new name (on all of them); empty gives it back its own. */
    fun rename(id: String, name: String) { val n = name.trim().take(40); store.setPrefs { it.copy(deviceNames = if (n.isEmpty()) it.deviceNames - id else it.deviceNames + (id to n)) } }
    suspend fun forget(id: String) { rename(id, "")
        state.code?.let { c -> runCatching { platform.send("$server/v1/devices/$id", headers(c), null, "DELETE") } } }
    /** A PIN to show here, for a device that syncs already. */
    suspend fun pin(): String? = runCatching { withTimeout(20_000) { platform.send("$server/v1/pair", emptyMap(), "{}") }.takeIf { it.ok }?.let { json.parseToJsonElement(it.text).jsonObject.text("pin") } }.getOrNull()
    /** True once joined, null when the PIN is over. */
    suspend fun checkPin(pin: String): Boolean? {
        val a = try { withTimeout(20_000) { platform.send("$server/v1/pair/$pin", emptyMap(), null) } } catch (e: TimeoutCancellationException) { return false } catch (e: CancellationException) { throw e } catch (_: Throwable) { return false }
        if (a.code == 404) return null
        val code = if (a.ok) runCatching { json.parseToJsonElement(a.text).jsonObject.text("code") }.getOrNull() else null
        return code != null && join(code) == null
    }
    /** Six digits to show here for a new device to type: it is given the sync code once. Shown for [OFFER_MS] (the server keeps it ten minutes). Null where the server can't be reached. */
    suspend fun offer(): String? { if (state.code == null) return null; val p = pin() ?: return null; return p.takeIf { approve(it) } }
    /** Lets the device that shows [pin] in. */
    suspend fun approve(pin: String): Boolean { val code = state.code ?: return false; return runCatching { ask("/v1/pair/${pin.filter { it.isDigit() }}", code, "{}").ok }.getOrDefault(false) }
}
