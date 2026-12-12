package com.cinexdr

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.serialization.Serializable

/**
 * What the app is about at the moment: Home, its sources and Keep watching, Explore and Search are each one's own.
 * [word] is its name, [short] what the navigation's button says; [tint] its colour, in the switcher and the room's light.
 */
@Serializable
enum class Media(val word: String, val short: String, val tint: Long) {
    Films("Movies & Dramas", "Movies", 0xFFFF6A4D), Anime("Anime", "Anime", 0xFFB25CFF), Manga("Manga", "Manga", 0xFFFF5D8F),
    Novels("Novels", "Novels", 0xFFFFB84D), Music("Music", "Music", 0xFFC7F24A), YouTube("YouTube", "YouTube", 0xFFFF3B30);
    val label get() = tr(word)
    val shortLabel get() = tr(short)
    val color get() = Color(tint)
    val icon: ImageVector get() = when (this) { Films -> Icons.film; Anime -> Icons.sparkle; Manga -> Icons.book; Novels -> Icons.paper; Music -> MusicIcons.note; YouTube -> Icons.play }
    /** What Explore shows for it; null where Explore has nothing of its own yet. */
    val exploring get() = when (this) { Films -> Exploring.Films; Anime -> Exploring.Anime; Manga -> Exploring.Manga; Novels -> Exploring.Novels; Music, YouTube -> null }
    /** Has a page of its own (Music, YouTube), not sources' rows. */
    val ownPage get() = this == Music || this == YouTube
    companion object { fun of(name: String) = entries.firstOrNull { it.name == name } }
}

/** CloudStream's kinds that are anime. */
private val animeTypes = setOf("Anime", "AnimeMovie", "OVA")

/** Where a source can go at all: a video's source among the videos, a manga's or a novel's where it is read. */
fun Source.mediaCan(): Set<Media> = when {
    manga != null && !anime -> setOf(Media.Manga)
    novel -> setOf(Media.Novels)
    else -> setOf(Media.Films, Media.Anime)
}

/** Where it goes unless the person says otherwise: by the kinds it says it has; one that says none is a film's. */
fun Source.mediaDefault(): Set<Media> {
    val can = mediaCan()
    if (can.size == 1) return can
    if (anime) return setOf(Media.Anime)
    val a = types.any { it in animeTypes }; val f = types.isEmpty() || types.any { it !in animeTypes }
    return buildSet { if (f) add(Media.Films); if (a) add(Media.Anime) }
}

/** Where [s] shows: the person's choice ([Prefs.placed]) where they made one, else its own. */
fun Prefs.mediaOf(s: Source): Set<Media> = placed[s.id]?.mapNotNull(Media::of)?.toSet()?.intersect(s.mediaCan()) ?: s.mediaDefault()

/** [all]'s sources that show in [m]: the person's order first ([Prefs.mediaOrder]), then as they were. */
fun Prefs.sourcesIn(all: List<Source>, m: Media): List<Source> {
    val here = all.filter { m in mediaOf(it) }
    val order = mediaOrder[m.name].orEmpty().withIndex().associate { it.value to it.index }
    return here.sortedBy { order[it.id] ?: Int.MAX_VALUE }
}

/** Those that would show in [m] by what they say, and were taken out of it. */
fun Prefs.hiddenIn(all: List<Source>, m: Media) = all.filter { m in it.mediaDefault() && m !in mediaOf(it) }

/** [s] shown in [m], or not; what is as its own is forgotten, so a source that changes its kinds follows them. */
fun Prefs.showIn(s: Source, m: Media, on: Boolean): Prefs {
    val now = mediaOf(s).let { if (on) it + m else it - m }
    return copy(placed = if (now == s.mediaDefault()) placed - s.id else placed + (s.id to now.map { it.name }.sorted()))
}

/** [s] first among [m]'s sources. */
fun Prefs.toTop(s: Source, m: Media) = copy(mediaOrder = mediaOrder + (m.name to (listOf(s.id) + mediaOrder[m.name].orEmpty().filter { it != s.id })))

/** The categories the person keeps; Music too where its tab was left out before there were categories. */
fun Prefs.mediaShown() = Media.entries.filter { it !in hiddenMedia && !(it == Media.Music && Tab.Music in hiddenTabs) }.ifEmpty { listOf(Media.Films) }
/** The one in use, never one put away. */
val Prefs.mediaNow get() = media.takeIf { it in mediaShown() } ?: mediaShown().first()

/**
 * Which category a title belongs to: a manga or a novel by its kind; else by its source where that is in only one;
 * else by what the title says it is, a film's where it says nothing that is anime.
 */
fun Prefs.mediaOfTitle(t: Title, source: Source?): Media = when {
    t.type == MangaParts.KIND -> Media.Manga
    t.type == NovelParts.KIND -> Media.Novels
    t.source.startsWith(MangaParts.ANIYOMI) -> Media.Anime
    else -> source?.let { mediaOf(it) }?.takeIf { it.size == 1 }?.first()
        ?: if (t.type in animeTypes || t.source == ANILIST) Media.Anime else Media.Films
}

/** A title found in [s] that belongs elsewhere: anime from a source that also has films, searched for films, and the other way. */
fun Prefs.aside(t: Title, s: Source, m: Media): Boolean {
    if (m != Media.Films && m != Media.Anime) return false
    val kinds = mediaOf(s)
    if (Media.Films !in kinds || Media.Anime !in kinds) return false
    val a = t.type in animeTypes
    return if (m == Media.Films) a else t.type != null && !a
}
