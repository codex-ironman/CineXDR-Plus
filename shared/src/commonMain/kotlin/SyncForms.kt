package com.cinexdr

import kotlin.io.encoding.Base64
import kotlinx.serialization.json.*

expect fun md5(text: String): String
expect fun sha1(text: String): String
/** Kept from the server with a key made from the sync code. */
expect fun seal(code: String, plain: String): String
expect fun unseal(code: String, sealed: String): String?
/** A key of 32 bytes from a person's password: PBKDF2 with HMAC-SHA256. */
expect fun passwordKey(password: String, salt: ByteArray, rounds: Int): ByteArray
/** AES-GCM with [key], as [seal]: the nonce first, in Base64. */
expect fun sealWith(key: ByteArray, plain: String): String
expect fun unsealWith(key: ByteArray, sealed: String): String?
expect fun randomBytes(n: Int): ByteArray
expect fun secureRandom(): kotlin.random.Random

// How SkyStream Dev writes what it syncs, so that either app reads the other's.

/** What an entry is kept by. */
fun syncKey(url: String) = if (url.length <= 250) url else md5(url)
fun prefix(profile: String) = if (profile == MAIN) "" else "@$profile/"
/** The profile an entry belongs to, and its own key. */
fun split(key: String): Pair<String, String> { val cut = key.indexOf('/'); return if (!key.startsWith("@") || cut < 0) MAIN to key else key.substring(1, cut) to key.substring(cut + 1) }
fun token(data: String) = "cs3data:" + Base64.UrlSafe.encode(data.encodeToByteArray())
/** Null for what isn't a CloudStream episode. */
fun untoken(t: String?): String? = t?.takeIf { it.startsWith("cs3data:") }?.let { x -> runCatching { Base64.UrlSafe.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(x.removePrefix("cs3data:")).decodeToString() }.getOrNull() }
fun contentType(type: String?) = when (type) { "TvSeries", "Cartoon", "AsianDrama", "Documentary" -> "series"; "Anime", "OVA" -> "anime"; "Live" -> "livestream"; "Movie", "AnimeMovie", "Torrent", "NSFW" -> "movie"; else -> "other" }
private fun typeOf(content: String?) = when (content) { "series" -> "TvSeries"; "anime" -> "Anime"; "livestream" -> "Live"; "movie" -> "Movie"; else -> null }

internal fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
internal fun JsonObject.long(k: String) = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }

/** Which extension's source a name of SkyStream Dev's is ("cs3:<list>/<extension>/<source>"), and back. */
class SourceNames(private val installed: List<Installed>, private val learned: Map<String, String>) {
    private class Parts(val plugin: String, val source: String)
    private fun parts(id: String): Parts? { val p = id.removePrefix("cs3:").split('/', limit = 3); return if (id.startsWith("cs3:") && p.size == 3) Parts(p[1], p[2]) else null }
    private val all = installed.flatMap { i -> i.sources.map { i to it } }
    fun source(provider: String?): Source? {
        val p = parts(provider ?: return null) ?: return null
        val same = all.filter { it.second.name == p.source }
        return (same.firstOrNull { (i, _) -> i.info.internalName == p.plugin } ?: same.firstOrNull())?.second
    }
    /** As another device wrote it, else as SkyStream Dev would. Null for what isn't a CloudStream source. */
    fun provider(source: String): String? {
        val (i, s) = all.firstOrNull { it.second.id == source } ?: return null
        // Manga isn't SkyStream Dev's: it goes in CineXDR+'s own entries (Sync, "SLh|").
        if (s.manga != null) return null
        val short = i.info.internalName + "/" + s.name
        return learned[short] ?: i.repo?.let { "cs3:" + sha1(it).take(10) + "/" + short }
    }
    companion object { fun short(provider: String?): String? { val p = provider?.takeIf { it.startsWith("cs3:") }?.removePrefix("cs3:")?.split('/', limit = 2); return p?.getOrNull(1)?.takeIf { '/' in it } } }
}

private fun JsonObjectBuilder.about(t: Title, raw: JsonObject?, provider: String) {
    raw?.forEach { (k, v) -> put(k, v) }
    put("title", t.name); put("url", t.url); put("posterUrl", t.poster ?: raw?.text("posterUrl") ?: ""); put("provider", provider)
    for (k in listOf("bannerUrl", "description")) if (raw?.containsKey(k) != true) put(k, JsonNull)
}
/** [raw] is what stood there: what is only SkyStream Dev's stays. */
fun form(p: Progress, raw: JsonObject?, names: SourceNames): JsonObject? {
    val provider = names.provider(p.title.source) ?: return null
    val url = token(p.data); val sameEpisode = raw?.text("lastEpisodeUrl") == url
    return buildJsonObject {
        about(p.title, raw, provider)
        if (raw?.text("bannerUrl") == null && (p.backdrop ?: p.art) != null) put("bannerUrl", p.backdrop ?: p.art)
        put("contentType", raw?.text("contentType") ?: contentType(p.title.type)); put("position", p.positionMs); put("duration", p.durationMs); put("lastEpisodeUrl", url)
        if (!sameEpisode) { put("lastStreamUrl", JsonNull); put("episodePosterUrl", JsonNull) }
        put("season", p.season?.let(::JsonPrimitive) ?: JsonNull); put("episode", p.number?.let(::JsonPrimitive) ?: JsonNull); put("episodeTitle", p.episode?.let(::JsonPrimitive) ?: JsonNull)
        put("timestamp", p.at); put("status", raw?.text("status") ?: "unknown"); put("caughtUp", p.caughtUp); put("newEpisode", p.newEpisode)
    }
}
fun form(t: Title, raw: JsonObject?, names: SourceNames): JsonObject? { val provider = names.provider(t.source) ?: return null; return buildJsonObject { about(t, raw, provider); put("type", raw?.text("type") ?: contentType(t.type)) } }
/** One of CineXDR+'s own, beside SkyStream Dev's: every mark of a title. SkyStream Dev passes over keys that begin so. */
fun marksKey(url: String) = "EP_SL_" + syncKey(url)
fun marksForm(url: String, provider: String, marks: Map<String, Float>, now: Long): JsonObject? = buildJsonObject {
    put("title", ""); put("url", url); put("posterUrl", ""); put("provider", provider); put("position", 0); put("duration", 0); put("timestamp", now)
    put("marks", buildJsonObject { marks.forEach { (k, v) -> put(k, (v * 100).toInt() / 100.0) } })
}.takeIf { it.toString().length < 15_000 }
fun form(p: Profile): JsonObject = buildJsonObject {
    put("id", p.id); put("name", p.name); put("avatar", p.avatar); p.pin?.let { put("pin", it) }; put("createdAt", p.createdAt); put("updatedAt", p.updatedAt)
    if (p.room != null && p.accent != null || p.password) put("streamlah", buildJsonObject { p.room?.let { put("room", it.name) }; p.accent?.let { put("accent", it.name) }; if (p.password) put("password", true) })
}

private fun title(o: JsonObject, names: SourceNames): Title? = names.source(o.text("provider"))?.let { s -> Title(o.text("title") ?: return null, o.text("url") ?: return null, s.id, o.text("posterUrl")?.ifEmpty { null }, null, typeOf(o.text("contentType") ?: o.text("type"))) }
/** Null where its source isn't here, or it is nothing to go on with. */
fun progress(o: JsonObject, names: SourceNames): Progress? {
    val t = title(o, names) ?: return null
    val p = Progress(
        t, untoken(o.text("lastEpisodeUrl")) ?: return null, o.text("episodeTitle"), o.long("position") ?: 0, o.long("duration") ?: 0, o.long("timestamp") ?: 0, o.long("season")?.toInt(), o.long("episode")?.toInt(),
        o.text("episodePosterUrl") ?: o.text("bannerUrl"), backdrop = o.text("bannerUrl"), caughtUp = (o["caughtUp"] as? JsonPrimitive)?.booleanOrNull == true, newEpisode = (o["newEpisode"] as? JsonPrimitive)?.booleanOrNull == true,
    )
    return p.takeIf { !(o.text("contentType") == "movie" && finished(p.positionMs, p.durationMs)) }?.let { if (o.text("contentType") == "movie") it.copy(season = null, number = null, episode = null) else it }
}
fun bookmark(o: JsonObject, names: SourceNames): Title? = title(o, names)
/** The title's key, with the marks an entry holds: one episode's place, or all of them in CineXDR+'s own. */
fun marks(o: JsonObject, names: SourceNames): Pair<String, Map<String, Float>>? {
    val url = o.text("url") ?: return null; val s = names.source(o.text("provider")) ?: return null
    (o["marks"] as? JsonObject)?.let { m -> return "${s.id}|$url" to m.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.floatOrNull?.let { k to it.coerceIn(0f, 1f) } }.toMap() }
    val number = o.long("episode") ?: return null; val of = o.long("duration") ?: 0; val at = o.long("position") ?: 0
    if (of <= 0 || at <= 0) return null
    return "${s.id}|$url" to mapOf("${o.long("season") ?: 1}:$number" to if (finished(at, of)) 1f else (at.toFloat() / of).coerceAtLeast(.01f))
}
/** [old] keeps its colours where the other side says none. */
fun profile(o: JsonObject, old: Profile?): Profile? {
    val look = o["streamlah"] as? JsonObject
    val untouched = o.long("updatedAt") == 1L && o.text("id") == MAIN
    val avatar = o.long("avatar")?.toInt() ?: 0
    return Profile(
        o.text("id") ?: return null, o.text("name").orEmpty(), if (untouched && avatar == 0) ROBOT else avatar, o.text("pin"), o.long("createdAt") ?: 0, o.long("updatedAt") ?: 1,
        Room.entries.firstOrNull { it.name == look?.text("room") } ?: old?.room, Accent.entries.firstOrNull { it.name == look?.text("accent") } ?: old?.accent,
        // SkyStream Dev knows only PINs and says nothing of a password: one it hasn't changed stays one.
        password = (look?.get("password") as? JsonPrimitive)?.booleanOrNull ?: (old?.password == true && old.pin == o.text("pin")),
        ownExtensions = old?.ownExtensions == true,
        // Its own picture goes apart ([photoKey]).
        photo = old?.photo,
    )
}

private const val LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
fun newCode(random: kotlin.random.Random = secureRandom()) = (1..20).map { LETTERS[random.nextInt(LETTERS.length)] }.joinToString("")
fun plainCode(code: String) = code.substringAfter("/join#").uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }
fun prettyCode(code: String) = code.chunked(4).joinToString("-")
