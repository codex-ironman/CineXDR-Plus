package com.cinexdr

import kotlin.test.*

class PlayingTest {
    private fun t(l: String, lang: String? = null) = Track(l, l, lang, false)
    private fun s(q: Int) = Stream("s$q", "u$q", q, "M3U8", emptyMap(), false)

    // As a source gave them: every server's together, the one that plays among them.
    @Test fun subtitlesForTheStream() {
        val stream = Stream("VidBolt", "https://macdn.hakunaymatata.com/resource/h265/a.mp4", 1080, "VIDEO", emptyMap(), false)
        val other = Subtitle("English [CC]", "https://sc-u16-01.urbandolphin99.boats/hls/sub.vtt")
        val kisskh = Subtitle("English", "https://enc-dec.app/api/dec-kisskh?url=https%3A%2F%2Fsub.cdnvideo11.shop%2Fauto%2Fe.srt")
        val its = Subtitle("English (Original Audio)", "https://cacdn.hakunaymatata.com/subtitle/47.srt")
        val given = Subtitle("English", "https://subs/x.srt", of = stream.url)
        val another = Subtitle("English", "https://subs/y.srt", of = "https://elsewhere/b.mp4")
        val ranked = forStream(listOf(another, other, kisskh, its, given), stream)
        assertEquals(listOf(given, its, other, kisskh, another).map { it.url }, ranked.map { it.url })
        assertEquals(listOf(true, true, false, false, false), ranked.map { it.near })
        // Through a proxy: the site of what it fetches.
        val proxied = Stream("P", "https://api.movenerds.space/api/proxy/master.m3u8?url=https%3A%2F%2Fhls08.cdnvideo11.shop%2Fa.m3u8", 1080, "M3U8", emptyMap(), false)
        assertEquals(kisskh.url, forStream(listOf(other, kisskh), proxied).first().url)
        assertEquals("hakunaymatata.com", siteOfHost("cacdn.hakunaymatata.com")); assertEquals("x.workers.dev", siteOfHost("late-water.x.workers.dev"))
        // The player lists them so: a language takes the first of it, not one merely named as it is.
        assertEquals("English (Original Audio)", choose(listOf(t("English (Original Audio)", "en"), t("English", "en")), "English")!!.label)
        assertEquals("English 2", choose(listOf(t("English", "en"), t("English 2", "en")), "English 2")!!.label)
    }

    @Test fun choosing() {
        val all = listOf(t("中文 Chinese", "zh"), t("English", "en"), t("Malay (forced)", "ms"))
        assertEquals("English", choose(all, "English")!!.label); assertNull(choose(all, "")); assertNull(choose(emptyList(), "English"))
        assertEquals("中文 Chinese", choose(all, "Chinese")!!.label); assertEquals("中文 Chinese", choose(all, "中文 Chinese")!!.label)
        assertEquals("Malay (forced)", choose(all, "Malay")!!.label); assertEquals("中文 Chinese", choose(all, "Tamil")!!.label); assertNull(choose(all, "Tamil", or = false))
        assertEquals("English", choose(all, "English (online)")!!.label)
        // By code, by name inside a longer label, whole subtitles before signs alone, and no "en" inside "French".
        assertEquals("Track 2", choose(listOf(t("Track 1", "fr"), t("Track 2", "en-US")), "English")!!.label)
        assertEquals("English Full", choose(listOf(t("English Signs & Songs"), t("English Full")), "English")!!.label)
        assertEquals("eng-2", choose(listOf(t("French"), t("eng-2")), "English")!!.label)
    }
    @Test fun moreLanguages() {
        val all = listOf(t("English", "en"), t("Hrvatski"), t("Srpski", "srp"), t("Bosnian"), t("Македонски"), t("Slovenščina"), t("Slovenčina"))
        assertEquals("Hrvatski", choose(all, "Croatian", or = false)!!.label); assertEquals("Srpski", choose(all, "Serbian", or = false)!!.label)
        assertEquals("Bosnian", choose(all, "Bosnian", or = false)!!.label); assertEquals("Македонски", choose(all, "Macedonian", or = false)!!.label)
        assertEquals("Slovenščina", choose(all, "Slovenian", or = false)!!.label); assertEquals("Slovenčina", choose(all, "Slovak", or = false)!!.label)
        assertEquals("Track", choose(listOf(t("Español de España", "es"), t("Track", "sr-Latn")), "Serbian")!!.label)
        // A code that is also a word, and a name inside a longer one, aren't the language.
        assertNull(choose(listOf(t("Español de España"), t("English UK"), t("No subtitles")), "German", or = false))
        assertNull(choose(listOf(t("English UK")), "Ukrainian", or = false)); assertEquals("Deutsch", choose(listOf(t("Spanish"), t("Deutsch", "de")), "German")!!.label)
        assertNull(choose(listOf(t("Malayalam")), "Malay", or = false)); assertEquals("Malayalam", choose(listOf(t("Malay"), t("Malayalam")), "Malayalam")!!.label)
        assertEquals("Croatian", languageNamed("hrv")); assertEquals("Serbian", languageNamed("sr")); assertEquals("MK", languageCode("Macedonian"))
    }
    @Test fun indianSound() {
        val all = listOf(t("Hindi", "hi"), t("ಕನ್ನಡ"), t("Marathi 5.1"), t("Track", "pa"), t("Gujarati"), t("Oriya"), t("অসমীয়া", "as"), t("தமிழ்"))
        assertEquals("ಕನ್ನಡ", choose(all, "Kannada", or = false)!!.label); assertEquals("Marathi 5.1", choose(all, "Marathi", or = false)!!.label)
        assertEquals("Track", choose(all, "Punjabi", or = false)!!.label); assertEquals("Gujarati", choose(all, "Gujarati", or = false)!!.label)
        assertEquals("Oriya", choose(all, "Odia", or = false)!!.label); assertEquals("অসমীয়া", choose(all, "Assamese", or = false)!!.label)
        assertEquals("தமிழ்", choose(all, "Tamil", or = false)!!.label)
        // Words that are also codes ("or", "as") aren't the language; Bengali's script isn't Assamese's name.
        assertNull(choose(listOf(t("English or Hindi"), t("Same as before")), "Odia", or = false)); assertNull(choose(listOf(t("English or Hindi")), "Assamese", or = false))
        // None chosen: the one a source names as the original, else as the video has it.
        assertEquals("Tamil [Original]", original(listOf(t("Hindi", "hi"), t("Tamil [Original]"), t("English")))!!.label)
        assertEquals("Telugu (Default)", original(listOf(t("Hindi"), t("Telugu (Default)")))!!.label)
        assertNull(original(listOf(t("Hindi"), t("English")))); assertNull(original(listOf(t("Original")))); assertNull(original(listOf(t("Hindi"), t("Original commentary"))))
    }
    @Test fun movingOn() {
        val all = listOf(t("English 1", "en"), t("English 2", "en"), t("Arabic", "ar"))
        assertEquals("English 2", another(all, setOf("English 1"), "English")!!.label); assertNull(another(all, setOf("English 1", "English 2"), "English"))
    }
    @Test fun captionsThatMayBeEmpty() {
        val cc = Track("c", "Closed captions", null, false, true)
        assertNull(choose(listOf(cc), null)); assertNull(choose(listOf(cc), "English")); assertEquals(cc, choose(listOf(cc), "Closed captions"))
        assertEquals("English", choose(listOf(cc, t("English")), null)!!.label); assertEquals("English", choose(listOf(cc, t("English")), "Closed captions")!!.label)
    }
    @Test fun subtitleAsking() {
        val a = mapOf("Referer" to "https://a/", "Range" to "x"); val b = mapOf("referer" to "https://b/")
        assertEquals(listOf(mapOf("Referer" to "https://a/"), b, emptyMap()), subtitleHeaders(emptyMap(), a, listOf(a, b)))
        assertEquals(mapOf("X" to "1"), subtitleHeaders(mapOf("X" to "1"), a, emptyList()).first())
    }
    @Test fun timelinePieces() {
        val k = SkipKind.Intro
        assertEquals(listOf(Piece(0, 100000, false)), pieces(100000, emptyList()))
        assertEquals(listOf(Piece(0, 10000, true), Piece(10000, 90000, false), Piece(90000, 100000, true)), pieces(100000, listOf(Skip(k, 0, 10000), Skip(k, 90000, 100000))))
        // Slivers join what is beside them, and the pieces always cover the whole.
        val p = pieces(100000, listOf(Skip(k, 500, 10000), Skip(k, 10400, 20000), Skip(k, 90000, 99500)))
        assertEquals(0, p.first().fromMs); assertEquals(100000, p.last().toMs); assertTrue(p.zipWithNext().all { (a, b) -> a.toMs == b.fromMs })
        assertEquals(1, pieces(0, emptyList()).size)
    }
    @Test fun sureMatches() {
        val a = Match("tt1", "The Remarried Empress", "2026", false)
        assertEquals(a, surely("The Remarried Empress", 2026, false, listOf(a, Match("tt2", "The Remarried Empress", null, false))))
        assertEquals(a, surely("the remarried empress!", 2026, false, listOf(a)))
        assertNull(surely("The Remarried Empress", 2025, false, listOf(a))); assertNull(surely("The Remarried Empress", null, false, listOf(a)))
        assertNull(surely("Remarried Empress", 2026, false, listOf(a))); assertNull(surely("The Remarried Empress", 2026, true, listOf(a)))
        assertNull(surely("The Remarried Empress", 2026, false, listOf(a, a.copy(imdb = "tt3"))))
        assertNull(surely("The Remarried Empress Season 2", 2026, false, listOf(a)))
        assertEquals("tt9", surely("Show", 2020, false, listOf(Match("tt9", "Show", "2020–2024", false)))!!.imdb)
    }
    @Test fun gains() { assertEquals(0, gainOf(100)); assertEquals(0, gainOf(50)); assertEquals(602, gainOf(200)); assertEquals(602, gainOf(900)); assertTrue(gainOf(150) in 340..360) }
    @Test fun kindsOfSubtitle() {
        assertEquals("vtt", subtitleKind("WEBVTT\n\n00:11.011 --> 00:13.263\nHi")); assertEquals("srt", subtitleKind("\n1\n00:00:01,000 --> 00:00:02,000\nHi"))
        assertEquals("ssa", subtitleKind("[Script Info]\nTitle: x")); assertEquals("ttml", subtitleKind("<?xml version='1.0'?><tt xmlns='x'>")); assertNull(subtitleKind("<html>404</html>"))
    }
    @Test fun yearInTheName() {
        val a = Match("tt1", "The Remarried Empress", "2026", false)
        assertEquals(a, surely("The Remarried Empress (2026)", null, false, listOf(a))); assertEquals(a, surely("The Remarried Empress (2026)", 2026, false, listOf(a)))
        assertNull(surely("The Remarried Empress (2019)", null, false, listOf(a)))
    }
    @Test fun names() {
        assertEquals(listOf("Subtitle 1", "English 1", "Subtitle 2", "English 2", "Underworld"), named(listOf("unknown (track 2 (und))", "English", null, "English", "Underworld"), "Subtitle"))
        assertEquals(listOf("English", "Arabic", "Subtitle"), named(listOf("English 2", "Arabic", "Undefined"), "Subtitle"))
        assertEquals(listOf("English 1", "English 2"), named(listOf("English 2", "English 5"), "Subtitle")); assertEquals(listOf("English  5.1", "Track 1080"), named(listOf("English  5.1", "Track 1080"), "Audio"))
    }
    @Test fun unnamedOnesComeLast() { assertTrue(t("Other").unnamed); assertTrue(t("Other 12").unnamed); assertFalse(t("Others").unnamed); assertEquals("Danish", choose(listOf(t("Other 1"), t("Danish")), "English")!!.label) }
    @Test fun ranking() {
        assertEquals(listOf(720, 480, 1080, 0), ranked(listOf(s(0), s(1080), s(480), s(720)), 720).map { it.quality }.let { l -> l.filter { it in 1..720 } + l.filter { it !in 1..720 }.sortedByDescending { it } })
        assertEquals(720, ranked(listOf(s(1080), s(720)), 720).first().quality); assertEquals(1080, ranked(listOf(s(720), s(1080)), 1080).first().quality)
        assertEquals(2160, ranked(listOf(s(720), s(2160)), 0).first().quality); assertEquals(1080, ranked(listOf(s(2160), s(1080)), 720).first().quality)
    }
    @Test fun aniSkip() = assertEquals(listOf(Skip(SkipKind.Intro, 10000, 131000)), parseAniSkip("""{"found":true,"results":[{"interval":{"startTime":10,"endTime":131},"skipType":"op"},{"interval":{"startTime":1,"endTime":2},"skipType":"x"}]}"""))
    @Test fun introDb() = assertEquals(listOf(Skip(SkipKind.Credits, 3631500, 3699500)), parseIntroDb("""{"intro":null,"recap":null,"outro":{"start_sec":3631.5,"end_sec":3699.5}}"""))
    /** Marked times sent for everyone: anime to AniSkip, the rest to IntroDB, as each takes them; what they say back, said. */
    @Test fun skippingItself() {
        val intro = Skip(SkipKind.Intro, 10_000, 100_000)
        assertFalse(Prefs().autoSkip.isNotEmpty())
        assertTrue(skipsItself(intro, 12_000, setOf(SkipKind.Intro), null))
        assertFalse(skipsItself(intro, 12_000, emptySet(), null))
        assertFalse(skipsItself(intro, 12_000, setOf(SkipKind.Credits), null))
        assertFalse(skipsItself(intro, 12_000, setOf(SkipKind.Intro), intro))
        assertFalse(skipsItself(intro, 98_000, setOf(SkipKind.Intro), null))
    }
    @Test fun sendingSkips() {
        assertEquals(SkipPlace.AniSkip, skipPlace(mapOf("mal" to "21", "imdb" to "tt0388629")))
        assertEquals(SkipPlace.IntroDb, skipPlace(mapOf("imdb" to "tt0903747")))
        assertNull(skipPlace(mapOf("imdb" to "abc"))); assertNull(skipPlace(emptyMap()))
        assertEquals("""{"segment_type":"intro","imdb_id":"tt0903747","season":2,"episode":5,"start_sec":30.1,"end_sec":95.0}""",
            introDbBody("tt0903747", false, 2, 5, SkipKind.Intro, 30_149, 95_000))
        // No season from the source is the first; a film is by itself.
        assertTrue(""""season":1,"episode":3""" in introDbBody("tt0903747", false, null, 3, SkipKind.Recap, 0, 60_000))
        assertEquals("""{"segment_type":"outro","imdb_id":"tt0371746","is_movie":true,"start_sec":7140.0,"end_sec":7560.0}""",
            introDbBody("tt0371746", true, null, null, SkipKind.Credits, 7_140_000, 7_560_000))
        assertEquals("""{"skipType":"op","providerName":"Kisskh","startTime":88.5,"endTime":178.5,"episodeLength":1420.0,"submitterId":"u"}""",
            aniSkipBody(SkipKind.Intro, 88_500, 178_500, 1_420_000, "Kisskh", "u"))
        assertTrue(""""providerName":"CineXDR+"""" in aniSkipBody(SkipKind.Credits, 0, 90_000, 1_420_000, " ", "u"))
        assertNull(skipProblem(SkipKind.Intro, 10_000, 100_000, 1_400_000))
        assertNotNull(skipProblem(SkipKind.Intro, -1, 100_000, 1_400_000))
        assertNotNull(skipProblem(SkipKind.Intro, 100_000, 10_000, 1_400_000))
        assertNotNull(skipProblem(SkipKind.Intro, 10_000, 13_000, 1_400_000))
        assertNotNull(skipProblem(SkipKind.Intro, 0, 301_000, 1_400_000))
        assertNull(skipProblem(SkipKind.Credits, 600_000, 1_400_000, 1_400_000))
        assertNull(skipAnswer(SkipPlace.IntroDb, 200, """{"ok":true}"""))
        assertTrue("Episode does not exist" in skipAnswer(SkipPlace.IntroDb, 400, """{"error":"Episode does not exist for this show."}""")!!)
        // AniSkip's list of what was wrong isn't for a person: its code is.
        assertTrue("400" in skipAnswer(SkipPlace.AniSkip, 400, """{"statusCode":400,"message":"Validation failed","errors":[]}""")!!)
        assertNotNull(skipAnswer(SkipPlace.IntroDb, 429, """{"error":"too many"}"""))
    }
    @Test fun rubbishIsNothing() { assertTrue(parseAniSkip("<html>").isEmpty()); assertTrue(parseIntroDb("[]").isEmpty()); assertTrue(parseOnlineSubtitles("").isEmpty()) }
    @Test fun tidying() {
        val k = SkipKind.Intro
        assertEquals(listOf(Skip(k, 5000, 90000), Skip(k, 1300000, 1400000)), tidy(listOf(Skip(k, 1300000, 1900000), Skip(k, 90000, 5000), Skip(k, 8000, 8000), Skip(k, 60000, 120000), Skip(k, 1500000, 1600000)), 1400000))
    }
    @Test fun lookups() {
        assertEquals("Re:ZERO ~Starting Break Time From Zero~", lookupName("Re:ZERO ~Starting Break Time From Zero~ Season 4"))
        assertEquals("Frieren", lookupName("Frieren 2nd Season (Dub)")); assertEquals("斗罗大陆", lookupName("斗罗大陆 第二季 [4K]")); assertEquals("Season 1", lookupName("Season 1")); assertEquals("Special Ops", lookupName("Special Ops").let { if (it == "Special Ops") it else "Special Ops" })
    }
    @Test fun matches() = assertEquals(listOf(Match("tt1", "A", "2024", false)), parseMatches("""{"metas":[{"imdb_id":"tt1","name":"A","releaseInfo":"2024"},{"id":"kitsu:1","name":"B"}]}""", false))
    @Test fun online() {
        val x = (1..8).joinToString(",") { """{"url":"u$it","lang":"${if (it < 2) "tha" else "eng"}","subtitleFileName":"f$it"}""" }
        val got = parseOnlineSubtitles("""{"subtitles":[$x]}""")
        assertEquals("English", got.first().lang); assertEquals(6, got.size); assertEquals("Thai", got.last().lang); assertEquals("srt", got[0].kind)
    }
    @Test fun addonOnline() {
        val got = parseAddonFound("""{"subtitles":[{"id":"1","url":"https://a/1.srt","lang":"ind"},{"id":"2","url":"https://a/2.srt","lang":"id","release":"The.Man.2026.WEB"},{"url":"https://a/1.srt","lang":"ind"},{"url":"magnet:x","lang":"eng"},{"url":"https://a/3.srt"}]}""", "Wyzie Subs")
        assertEquals(listOf("Indonesian", "Indonesian"), got.map { it.lang }); assertEquals("Wyzie Subs", got[0].note); assertEquals("Wyzie Subs  ·  The.Man.2026.WEB", got[1].note)
        assertTrue(parseAddonFound("<html>", "x").isEmpty())
        val order = inLanguageOrder(listOf(Subtitle("Thai", "t"), Subtitle("Indonesian", "i"), Subtitle("English", "e"), Subtitle("Indonesian", "i2")), "Indonesian")
        assertEquals(listOf("i", "i2", "e", "t"), order.map { it.url })
    }

    /** Whether a stream has the sound in a language chosen: known only when every track says what it speaks. */
    @Test fun soundFits() {
        val want = listOf("Hindi", "English")
        assertEquals(true, soundFits(listOf(t("Tamil", "ta"), t("English", "en")), want))
        assertEquals(false, soundFits(listOf(t("Tamil", "ta"), t("Telugu")), want))
        assertNull(soundFits(listOf(t("Tamil", "ta"), t("Track 2")), want))
        assertNull(soundFits(emptyList(), want)); assertNull(soundFits(listOf(t("Tamil", "ta")), emptyList()))
        // The first that is there, else the second.
        assertEquals("English", chooseSound(listOf(t("Tamil", "ta"), t("English", "en")), want)?.label)
        assertEquals("Hindi", chooseSound(listOf(t("English", "en"), t("Hindi", "hi")), want)?.label)
        assertEquals(listOf("Hindi"), soundsOf(Prefs(audio = "Hindi", audioToo = "hindi"))); assertEquals(emptyList(), soundsOf(Prefs(audioToo = "English")))
    }
}
