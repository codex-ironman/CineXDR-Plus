package com.cinexdr

import kotlin.test.*

class SourcesTest {
    private fun s(n: String, l: String?, vararg t: String) = Source(n, n, l, true, types = t.toList())
    private val all = listOf(s("Kisskh", "en", "AsianDrama"), s("Gimy", "zh-TW", "Movie", "TvSeries"), s("Duboku", "zh", "TvSeries"), s("AniKoto", "en", "Anime"), s("Kkys", "zh", "Movie"), s("X", null))
    @Test fun groupsByLanguageMostFirst() = assertEquals(listOf("zh" to 3, "en" to 2, "other" to 1), groupSources(all, "", null, null).map { it.language to it.sources.size })
    @Test fun searchIsFlat() = assertEquals(listOf("Kisskh", "Kkys"), groupSources(all, " k", null, null).single().sources.map { it.name }.filter { it.startsWith("K") })
    @Test fun filtersCombine() = assertEquals(listOf("Gimy", "Kkys"), groupSources(all, "", "Movies", "zh").single().sources.map { it.name })
    @Test fun nothing() = assertTrue(groupSources(all, "zzz", null, null).isEmpty())
    @Test fun bannerPrefersTrending() {
        fun t(n: String) = Title(n, n, "s", "p")
        val rows = listOf(Row("New", listOf(t("a"), t("b"), t("c"))), Row("Hot drama", listOf(t("d"), t("e"), t("f"))))
        assertEquals("d", featured(rows).first().name); assertEquals("a", featured(rows.take(1)).first().name); assertTrue(featured(emptyList()).isEmpty())
    }
    /** The same site from two extensions, its name's case and marks aside; one name alone in two of its own isn't. */
    @Test fun twins() {
        val got = twinsOf(listOf("Kisskh" to "a", "KissKH" to "b", "Gimy" to "c", "Duboku" to "d", "Duboku" to "d", "!" to "e", "?" to "f"))
        assertEquals(mapOf("Kisskh" to listOf("a", "b"), "KissKH" to listOf("a", "b")), got)
    }
}
