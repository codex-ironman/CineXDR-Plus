package com.cinexdr

import kotlinx.serialization.json.*

/**
 * What a CloudStream backup (Settings → Updates and Backup → Back up data, a CS3_Backup_….txt) holds for
 * watching. The file is JSON: `datastore._String` maps keys to values that are themselves JSON text.
 * Keys of the account in use start with its number ("0/…"):
 *  - result_watch_state/{id}        the list a title is on: 0 Watching, 1 Completed, 2 On hold, 3 Dropped, 4 Plan to watch
 *  - result_watch_state_data/{id}   that title: name, url, apiName (the source), type, posterUrl, bookmarkedTime
 *  - result_resume_watching_2/{id}  Keep watching: parentId, episodeId, season, episode, updateTime
 *  - video_pos_dur/{episode id}     how far into an episode: position, duration (ms)
 *  - download_header_cache/{id}     (no account) a title seen: name, url, apiName, type, poster
 *  - REPOSITORIES_KEY               (no account) the lists of extensions added
 * An episode's id is its title's id + season × 100 000 + episode + 1.
 */
class CloudStreamBackup(val bookmarks: List<Bookmark>, val resume: List<Resume>, val seen: List<Seen>, val repos: List<String>) {
    class Item(val id: Long, val name: String, val url: String, val source: String, val type: String?, val poster: String?)
    class Bookmark(val item: Item, val list: Int, val at: Long)
    class Resume(val item: Item, val season: Int?, val episode: Int?, val positionMs: Long, val durationMs: Long, val at: Long)
    /** How far into an episode of a title, from the positions it keeps. */
    class Seen(val title: Long, val season: Int?, val episode: Int, val positionMs: Long, val durationMs: Long)

    companion object {
        const val WATCHING = 0; const val COMPLETED = 1; const val ON_HOLD = 2; const val DROPPED = 3; const val PLAN_TO_WATCH = 4
    }
}

/** Null when [text] isn't a CloudStream backup. */
fun parseCloudStreamBackup(text: String): CloudStreamBackup? {
    val root = runCatching { Json.parseToJsonElement(text.trim()).jsonObject }.getOrNull() ?: return null
    val store = (root["datastore"] as? JsonObject)?.get("_String") as? JsonObject ?: return null
    fun value(key: String): JsonElement? = (store[key] as? JsonPrimitive)?.contentOrNull?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
    fun obj(key: String) = value(key) as? JsonObject
    fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }
    fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }
    val account = (value("data_store_helper/account_key_index") as? JsonPrimitive)?.intOrNull ?: 0
    val mine = "$account/"
    fun ids(part: String) = store.keys.filter { it.startsWith("$mine$part/") }.mapNotNull { it.substringAfterLast('/').toLongOrNull() }

    fun item(id: Long, o: JsonObject?): CloudStreamBackup.Item? {
        o ?: return null
        val url = o.str("url") ?: return null
        val source = o.str("apiName") ?: return null
        return CloudStreamBackup.Item(id, o.str("name") ?: url, url, source, o.str("type"), o.str("posterUrl") ?: o.str("poster"))
    }
    fun about(id: Long) = item(id, obj("${mine}result_watch_state_data/$id")) ?: item(id, obj("download_header_cache/$id"))

    val bookmarks = ids("result_watch_state").mapNotNull { id ->
        val list = (value("${mine}result_watch_state/$id") as? JsonPrimitive)?.intOrNull?.takeIf { it in 0..4 } ?: return@mapNotNull null
        val data = obj("${mine}result_watch_state_data/$id")
        val i = item(id, data) ?: return@mapNotNull null
        CloudStreamBackup.Bookmark(i, list, data?.num("bookmarkedTime") ?: 0)
    }
    fun position(episodeId: Long) = obj("${mine}video_pos_dur/$episodeId")?.let { (it.num("position") ?: 0) to (it.num("duration") ?: 0) }
    val resume = ids("result_resume_watching_2").mapNotNull { id ->
        val r = obj("${mine}result_resume_watching_2/$id") ?: return@mapNotNull null
        val i = about(r.num("parentId") ?: id) ?: return@mapNotNull null
        val (pos, dur) = r.num("episodeId")?.let { position(it) } ?: (0L to 0L)
        CloudStreamBackup.Resume(i, r.num("season")?.toInt()?.takeIf { it > 0 }, r.num("episode")?.toInt(), pos, dur, r.num("updateTime") ?: 0)
    }
    // Positions in episodes of the titles above (an episode's id says which).
    val titles = (bookmarks.map { it.item.id } + resume.map { it.item.id }).toSet()
    val seen = ids("video_pos_dur").mapNotNull { epId ->
        val (pos, dur) = position(epId) ?: return@mapNotNull null
        if (pos <= 0 || dur <= 0) return@mapNotNull null
        val parent = titles.firstOrNull { (epId - it) in 1..9_999_999 } ?: return@mapNotNull null
        val d = epId - parent
        val episode = (d % 100_000 - 1).toInt().takeIf { it >= 0 } ?: return@mapNotNull null
        CloudStreamBackup.Seen(parent, (d / 100_000).toInt().takeIf { it > 0 }, episode, pos, dur)
    }
    val repos = (value("REPOSITORIES_KEY") as? JsonArray)?.mapNotNull { (it as? JsonObject)?.str("url") }.orEmpty()
    if (bookmarks.isEmpty() && resume.isEmpty() && repos.isEmpty()) return null
    return CloudStreamBackup(bookmarks, resume, seen, repos)
}
