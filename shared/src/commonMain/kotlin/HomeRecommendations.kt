package com.cinexdr

/** Keep YouTube's order within each group. Never reorder searches or subscriptions. */
internal fun List<YouTubeVideo>.unwatchedFirst(marks: Map<String, Map<String, Float>>): List<YouTubeVideo> =
    sortedBy { video -> marks["$YOUTUBE|yt:${video.id}"]?.values?.any { it >= 1f } == true }

/** Append only new tracks and cards, preserving the order of already visible shelves. */
internal fun musicRecommendations(
    existing: List<MusicShelf>, incoming: List<MusicShelf>, recent: List<Song>, liked: List<Song>
): List<MusicShelf> {
    val tracks = existing.flatMap { it.tracks }.mapTo(hashSetOf()) { it.key }
    val cards = existing.flatMap { it.items }.mapTo(hashSetOf()) { it.key }
    val played = recent.take(20).mapTo(hashSetOf()) { it.key }
    val artists = (recent.take(20) + liked.take(50)).mapNotNull { it.artistId }.toSet()
    return incoming.mapNotNull { shelf ->
        val songs = shelf.tracks.filter { tracks.add(it.key) }.sortedBy {
            when {
                it.key in played -> 2
                it.artistId != null && it.artistId in artists -> 0
                else -> 1
            }
        }
        val items = shelf.items.filter { cards.add(it.key) }
        if (songs.isEmpty() && items.isEmpty()) null else shelf.copy(tracks = songs, items = items)
    }
}
