package com.cinexdr

import kotlin.test.*

/** Which category a source and a title belong to, as the sources say and as the person changes it. */
class MediaTest {
    private val drama = Source("Kisskh", "x", types = listOf("AsianDrama", "Anime"))
    private val anime = Source("HiAnime", "x", types = listOf("Anime", "AnimeMovie"))
    private val films = Source("SuperStream", "x", types = listOf("Movie", "TvSeries"))
    private val untold = Source("Plain", "x")
    private val manga = Source("MangaDex", "x", manga = "123", types = listOf("Manga"))
    private val aniyomi = Source("AnimePahe", "x", manga = "456", anime = true)
    private val novel = Source("NovelBin", "x", novel = true)
    private val all = listOf(drama, anime, films, untold, manga, aniyomi, novel)

    @Test fun byWhatTheySay() {
        assertEquals(setOf(Media.Films, Media.Anime), drama.mediaDefault())
        assertEquals(setOf(Media.Anime), anime.mediaDefault()); assertEquals(setOf(Media.Films), films.mediaDefault()); assertEquals(setOf(Media.Films), untold.mediaDefault())
        assertEquals(setOf(Media.Manga), manga.mediaDefault()); assertEquals(setOf(Media.Anime), aniyomi.mediaDefault()); assertEquals(setOf(Media.Novels), novel.mediaDefault())
        val p = Prefs()
        assertEquals(listOf(drama, films, untold), p.sourcesIn(all, Media.Films)); assertEquals(listOf(drama, anime, aniyomi), p.sourcesIn(all, Media.Anime))
        assertEquals(listOf(manga), p.sourcesIn(all, Media.Manga)); assertEquals(listOf(novel), p.sourcesIn(all, Media.Novels)); assertEquals(emptyList(), p.sourcesIn(all, Media.Music))
    }

    @Test fun asThePersonSays() {
        // Kisskh out of Anime, SuperStream into it; what is as its own again is forgotten.
        var p = Prefs().showIn(drama, Media.Anime, false).showIn(films, Media.Anime, true)
        assertEquals(listOf(anime, films, aniyomi), p.sourcesIn(all, Media.Anime)); assertEquals(listOf(drama), p.hiddenIn(all, Media.Anime))
        p = p.showIn(drama, Media.Anime, true); assertFalse(drama.id in p.placed)
        // A manga's source can't be put among the videos.
        assertEquals(listOf(manga), Prefs().showIn(manga, Media.Films, true).sourcesIn(all, Media.Manga))
        assertFalse(manga in Prefs().showIn(manga, Media.Films, true).sourcesIn(all, Media.Films))
        // First where it was put first, the rest as they were.
        p = Prefs().toTop(aniyomi, Media.Anime).toTop(anime, Media.Anime)
        assertEquals(listOf(anime, aniyomi, drama), p.sourcesIn(all, Media.Anime))
    }

    @Test fun titles() {
        val p = Prefs()
        fun t(type: String?, s: Source) = Title("A", "/a", s.id, type = type)
        assertEquals(Media.Anime, p.mediaOfTitle(t("TvSeries", anime), anime))
        assertEquals(Media.Films, p.mediaOfTitle(t("AsianDrama", drama), drama)); assertEquals(Media.Anime, p.mediaOfTitle(t("Anime", drama), drama))
        assertEquals(Media.Films, p.mediaOfTitle(t(null, drama), drama)); assertEquals(Media.Manga, p.mediaOfTitle(t(MangaParts.KIND, manga), manga))
        assertEquals(Media.Novels, p.mediaOfTitle(t(NovelParts.KIND, novel), novel)); assertEquals(Media.Films, p.mediaOfTitle(t("Movie", films), null))
        // Held aside only where a source has both.
        assertTrue(p.aside(t("Anime", drama), drama, Media.Films)); assertFalse(p.aside(t("AsianDrama", drama), drama, Media.Films))
        assertTrue(p.aside(t("AsianDrama", drama), drama, Media.Anime)); assertFalse(p.aside(t(null, drama), drama, Media.Anime))
        assertFalse(p.aside(t("TvSeries", anime), anime, Media.Anime))
    }

    /** AniList's light novels are novels, read on the novel extensions; its manga, manga. */
    @Test fun novelsExplored() {
        fun o(format: String) = kotlinx.serialization.json.Json.parseToJsonElement("{\"id\":1,\"type\":\"MANGA\",\"format\":\"$format\",\"title\":{\"english\":\"Spice & Wolf\"}}") as kotlinx.serialization.json.JsonObject
        assertEquals(NovelParts.KIND, animeTitle(o("NOVEL"))!!.type); assertEquals(MangaParts.KIND, animeTitle(o("MANGA"))!!.type)
        assertEquals(Exploring.Novels, Media.Novels.exploring); assertNull(Media.Music.exploring)
        assertEquals(Media.Novels, Prefs().mediaOfTitle(animeTitle(o("NOVEL"))!!, null))
    }

    @Test fun putAway() {
        assertEquals(Media.Films, Prefs(media = Media.Music, hiddenTabs = setOf(Tab.Music)).mediaNow)
        assertEquals(Media.Anime, Prefs(media = Media.Films, hiddenMedia = setOf(Media.Films)).mediaNow)
        assertEquals(listOf(Media.Films), Prefs(hiddenMedia = Media.entries.toSet()).mediaShown())
        assertFalse(Tab.Music in Prefs().tabs(true)); assertTrue(Tab.Home in Prefs().tabs(false))
    }
}
