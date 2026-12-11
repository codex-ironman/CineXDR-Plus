package com.cinexdr

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * A profile's music between CineXDR+ devices, in sealed entries of CineXDR+'s own, as its collections are: a liked
 * song, an artist followed (or an album or playlist saved), a playlist's name, each of its songs and where in it, and
 * what was played lately (one entry, the latest few). SkyStream Dev passes over them.
 */

private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
@Serializable private data class Placed(val song: Song, val at: Int)
private const val SENT_RECENT = 25

fun isMusicKey(key: String) = key.startsWith("SLm") && !key.startsWith("SLm|")
/** Whose a music entry is. */
fun musicProfile(key: String) = key.split('|').getOrNull(1)

/** Every entry of [m], by key (without its "k|"), as plain text. */
fun musicEntries(profile: String, m: MusicSaved): Map<String, String> {
    val out = LinkedHashMap<String, String>()
    for (s in m.liked) out["SLmL|$profile|" + md5(s.key)] = json.encodeToString(Song.serializer(), s)
    for (i in m.following + m.kept) out["SLmA|$profile|" + md5(i.key)] = json.encodeToString(MusicItem.serializer(), i)
    for (l in m.lists) {
        out["SLmP|$profile|${l.id}"] = l.name
        l.songs.forEachIndexed { n, s -> out["SLmS|$profile|${l.id}|" + md5(s.key)] = json.encodeToString(Placed.serializer(), Placed(s, n)) }
    }
    if (m.recent.isNotEmpty()) out["SLmR|$profile"] = json.encodeToString(kotlinx.serialization.builtins.ListSerializer(Song.serializer()), m.recent.take(SENT_RECENT))
    return out
}

/** What changed from [old] to [now]: new or changed entries with their text, gone ones with null. */
fun musicChanges(profile: String, old: MusicSaved, now: MusicSaved): Map<String, String?> {
    val was = musicEntries(profile, old); val is_ = musicEntries(profile, now)
    return is_.filter { (k, v) -> was[k] != v } + (was.keys - is_.keys).associateWith { null }
}

/** [m] with what came from other devices: entries by key, null for gone. */
fun MusicSaved.taking(came: Map<String, String?>): MusicSaved {
    var liked = liked; var following = following; var kept = kept; var recent = recent
    val lists = LinkedHashMap<String, OwnPlaylist>(); this.lists.forEach { lists[it.id] = it }
    val songs = LinkedHashMap<String, LinkedHashMap<String, Placed?>>()
    for ((key, v) in came) {
        val p = key.split('|')
        when (p[0]) {
            "SLmL" -> { liked = liked.filter { md5(it.key) != p.getOrNull(2) }; if (v != null) runCatching { json.decodeFromString(Song.serializer(), v) }.getOrNull()?.let { liked = listOf(it) + liked } }
            "SLmA" -> {
                following = following.filter { md5(it.key) != p.getOrNull(2) }; kept = kept.filter { md5(it.key) != p.getOrNull(2) }
                if (v != null) runCatching { json.decodeFromString(MusicItem.serializer(), v) }.getOrNull()?.let { if (it.kind == MusicKind.Artist) following = listOf(it) + following else kept = listOf(it) + kept }
            }
            "SLmP" -> { val id = p.getOrNull(2) ?: continue; if (v == null) lists.remove(id) else lists[id] = lists[id]?.copy(name = v) ?: OwnPlaylist(id, v) }
            "SLmS" -> { val id = p.getOrNull(2) ?: continue; val k = p.getOrNull(3) ?: continue; songs.getOrPut(id) { LinkedHashMap() }[k] = v?.let { runCatching { json.decodeFromString(Placed.serializer(), it) }.getOrNull() } }
            "SLmR" -> if (v != null) runCatching { json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(Song.serializer()), v) }.getOrNull()?.let { theirs ->
                recent = (theirs + recent.filter { r -> theirs.none { it.key == r.key } }).take(MusicSaved.RECENT)
            }
        }
    }
    // A playlist gone takes its songs with it.
    val gone = came.filter { it.key.startsWith("SLmP|") && it.value == null }.keys.mapNotNull { it.split('|').getOrNull(2) }.toSet()
    for ((id, changed) in songs) {
        if (id in gone) continue
        val l = lists[id] ?: OwnPlaylist(id, "")
        val placed = l.songs.mapIndexed { n, s -> md5(s.key) to Placed(s, n) }.toMap(LinkedHashMap())
        for ((k, x) in changed) if (x == null) placed.remove(k) else placed[k] = x
        lists[id] = l.copy(songs = placed.values.sortedBy { it.at }.map { it.song })
    }
    return copy(liked = liked.distinctBy { it.key }, following = following.distinctBy { it.key }, kept = kept.distinctBy { it.key }, lists = lists.values.toList(), recent = recent)
}
