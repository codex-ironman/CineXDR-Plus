package com.cinexdr

/** Bounded to the current app session. Never write impressions to the watch history. */
internal class RecentImpressions {
    private val ids = linkedSetOf<String>()
    private var profile: String? = null
    private var session = -1

    fun forAccount(profile: String, session: Int): RecentImpressions {
        if (this.profile != profile || this.session != session) {
            clear()
            this.profile = profile
            this.session = session
        }
        return this
    }

    fun record(id: String) {
        ids.remove(id)
        ids.add(id)
        if (ids.size > 160) ids.remove(ids.first())
    }

    fun snapshot(): Set<String> = ids.toSet()
    fun clear() = ids.clear()
}

/** Prefer new recommendations without leaving a short feed empty. */
internal fun List<YouTubeVideo>.unwatchedFirst(
    marks: Map<String, Map<String, Float>>, shown: Set<String> = emptySet()
): List<YouTubeVideo> {
    fun watched(video: YouTubeVideo) = marks["$YOUTUBE|yt:${video.id}"]?.values?.any { it >= 1f } == true
    val fresh = filterNot { it.id in shown || watched(it) }
    if (fresh.size >= 6) return fresh
    return sortedBy { video ->
        when {
            watched(video) -> 2
            video.id in shown -> 1
            else -> 0
        }
    }
}

private fun Song.recording(): String? {
    val performer = artist?.trim()?.lowercase()?.ifBlank { null } ?: return null
    return "$performer|${title.trim().lowercase()}"
}

/** Append only new tracks and cards, preserving the order of already visible shelves. */
internal fun musicRecommendations(
    existing: List<MusicShelf>, incoming: List<MusicShelf>, recent: List<Song>, liked: List<Song>,
    shown: Set<String> = emptySet()
): List<MusicShelf> {
    val previous = existing.flatMap { it.tracks }
    val tracks = previous.mapTo(hashSetOf()) { it.key }
    val recordings = previous.mapNotNullTo(hashSetOf()) { it.recording() }
    val cards = existing.flatMap { it.items }.mapTo(hashSetOf()) { it.key }
    val played = recent.take(20).mapTo(hashSetOf()) { it.key }
    val artists = (recent.take(20) + liked.take(50)).mapNotNull { it.artistId }.toSet()
    return incoming.mapNotNull { shelf ->
        val songs = shelf.tracks.filter { song ->
            tracks.add(song.key) && song.recording()?.let { recordings.add(it) } != false
        }.sortedBy {
            when {
                it.key in played -> 3
                it.key in shown -> 2
                it.artistId != null && it.artistId in artists -> 0
                else -> 1
            }
        }
        val fresh = songs.filterNot { it.key in played || it.key in shown }
        val items = shelf.items.filter { cards.add(it.key) }
        if (songs.isEmpty() && items.isEmpty()) null
        else shelf.copy(tracks = if (fresh.size >= 4) fresh else songs, items = items)
    }
}
