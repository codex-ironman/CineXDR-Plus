package com.cinexdr

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/** One of the person's own playlists. */
@Serializable @Immutable
data class OwnPlaylist(val id: String, val name: String, val songs: List<Song> = emptyList(), val at: Long = 0)

/** A profile's music: liked songs, its own playlists, artists followed, albums and playlists saved, and what was played lately. */
@Serializable @Immutable
data class MusicSaved(
    val liked: List<Song> = emptyList(), val lists: List<OwnPlaylist> = emptyList(),
    val following: List<MusicItem> = emptyList(), val kept: List<MusicItem> = emptyList(),
    val recent: List<Song> = emptyList(),
) {
    fun likes(s: Song) = liked.any { it.key == s.key }
    fun follows(i: MusicItem) = following.any { it.key == i.key } || kept.any { it.key == i.key }
    /** What is here, with what [b] has that isn't (restoring a backup): nothing here is lost. */
    fun merged(b: MusicSaved) = MusicSaved(
        liked + b.liked.filter { x -> liked.none { it.key == x.key } },
        lists.map { l -> b.lists.firstOrNull { it.id == l.id }?.let { o -> l.copy(songs = l.songs + o.songs.filter { x -> l.songs.none { it.key == x.key } }) } ?: l } + b.lists.filter { o -> lists.none { it.id == o.id } },
        following + b.following.filter { x -> following.none { it.key == x.key } },
        kept + b.kept.filter { x -> kept.none { it.key == x.key } },
        (recent + b.recent.filter { x -> recent.none { it.key == x.key } }).take(RECENT),
    )
    companion object { const val RECENT = 50 }
}
