package com.cinexdr

/**
 * What a search in Discover asks for, as a person types it in any language: a language ("Chinese", "中文", "韩剧"), kinds ("movies",
 * "dramas", "アニメ") and the rest ("4K", "football"). "Hindi dramas" is Hindi and dramas, not two words to find somewhere.
 * The words below are data, never shown: what people type for each, in the app's languages; the app's own words for them count too.
 */
object Asking {
    /** A word, and what it says: a language's code, kinds (any of them), or both. */
    class Means(val language: String? = null, val kinds: Set<Purpose>? = null)

    private val drama = setOf(Purpose.Asian, Purpose.Films)
    private val films = setOf(Purpose.Films)

    private val languages: Map<String, List<String>> = mapOf(
        "zh" to "chinese china mandarin cantonese 中文 中国 中國 华语 華語 国语 國語 粤语 粵語 国产 國產 cina tionghoa chino chinês chinois chinesisch китай चीनी சீன จีน trung 중국 中国語 صين".split(' '),
        "en" to "english 英语 英語 英文 inggeris inggris ingles inglés inglês anglais englisch англий अंग्रेज़ अंग्रेजी ஆங்கில อังกฤษ tiếng anh 영어 إنجليز".split(' '),
        "ko" to "korean korea 韩国 韓國 韩语 韓語 韩文 韓文 한국 coreano coréen koreanisch корей कोरिया கொரிய เกาหลี hàn كوري 韓国".split(' '),
        "ja" to "japanese japan 日本 日语 日語 日文 jepun jepang japonés japonês japonais japanisch япон जापान ஜப்பான் ญี่ปุ่น nhật 일본 ياباني".split(' '),
        "hi" to "hindi india indian อินเดีย ấn\u00a0độ 인도 インド индий 印度 印地 हिंदी हिन्दी इंडिया இந்தி ฮินดี хинди هندي ヒンディー 힌디".split(' '),
        "id" to "indonesian indonesia 印尼 インドネシア 인도네시아 indonesio indonésio indonésien indonesisch индонез इंडोनेशि இந்தோனேசி อินโดนีเซีย إندونيسي".split(' '),
        "th" to "thai thailand 泰国 泰國 泰语 泰語 タイ 태국 ไทย tailandés tailandês thaï thailändisch тайск थाई தாய் تايلاند".split(' '),
        "vi" to "vietnamese vietnam 越南 ベトナム 베트남 việt вьетнам".split(' '),
        "ms" to "malay melayu 马来 馬來 マレー 말레이".split(' '),
        "ta" to "tamil தமிழ் तमिल 泰米尔".split(' '),
    )
    /** Words that say a language and a kind at once. */
    private val both = mapOf(
        "韩剧" to Means("ko", drama), "韓劇" to Means("ko", drama), "kdrama" to Means("ko", drama), "k-drama" to Means("ko", drama), "드라마" to Means(null, drama),
        "日剧" to Means("ja", drama), "日劇" to Means("ja", drama), "港剧" to Means("zh", drama), "港劇" to Means("zh", drama), "陆剧" to Means("zh", drama), "陸劇" to Means("zh", drama),
        "cdrama" to Means("zh", drama), "c-drama" to Means("zh", drama), "国漫" to Means("zh", setOf(Purpose.Anime)), "國漫" to Means("zh", setOf(Purpose.Anime)),
        "bollywood" to Means("hi", films), "美剧" to Means("en", films), "美劇" to Means("en", films),
    )
    private val kinds: Map<Set<Purpose>, List<String>> = mapOf(
        films to ("film films filme filmes movie movies cinema pelicul filem pelikula фильм кино फ़िल्म फिल्म படம் படங்கள் หนัง ภาพยนตร์ 电影 電影 影片 映画 영화 أفلام فيلم " +
            "series serie séries serien serial siri serye сериал सीरीज़ सीरीज தொடர் ซีรีส์ 剧集 劇集 影集 シリーズ 시리즈 مسلسل show shows phim").split(' '),
        drama to "drama dramas drame dorama phim\u00a0truyền\u00a0hình நாடக драм дорам 电视剧 電視劇 剧 劇 ドラマ ड्रामा டிராமா ดราม่า ละคร драма دراما kịch".split(' '),
        setOf(Purpose.Anime) to "anime animé animation donghua 动漫 動漫 动画 動畫 番剧 番劇 アニメ 애니 एनिमे अनिमे அனிமே อนิเมะ аниме أنمي".split(' '),
        setOf(Purpose.Live) to ("live tv iptv channel channels sport sports football soccer 直播 体育 體育 足球 ライブ スポーツ サッカー 라이브 스포츠 축구 लाइव खेल फुटबॉल நேரலை விளையாட்டு கால்பந்து " +
            "ทีวีสด กีฬา ฟุตบอล эфир спорт футбол مباشر رياضة كرة langsung sukan olahraga bola vivo directo direct fútbol futebol fußball trực thể bóng").split(' '),
        setOf(Purpose.Manga) to "manga manhwa manhua comic comics webtoon komik 漫画 漫畫 マンガ 만화 웹툰 मंगा மங்கா มังงะ การ์ตูน манга манхва مانغا truyện mangá".split(' '),
        setOf(Purpose.Novels) to "novel novels book books โนเวล 노벨 ノベル नॉवेल 小说 小說 轻小说 輕小說 小説 ラノベ 소설 라노벨 उपन्यास நாவல் นิยาย новелл ранобэ رواية روايات novela nobela tiểu".split(' '),
        setOf(Purpose.Music) to "music song songs radio 音乐 音樂 音楽 음악 संगीत म्यूज़िक இசை เพลง ดนตรี музык موسيقى muzik musik música musique musika nhạc".split(' '),
        setOf(Purpose.Subtitles) to "subtitle subtitles subs sub captions 字幕 자막 सबटाइटल சப்டைட்டில் คำบรรยาย ซับ субтитр ترجمة sari subtítulo legenda sous-titre untertitel phụ".split(' '),
        setOf(Purpose.Torrents) to "torrent torrents magnet debrid 种子 種子 磁力 トレント 토렌트 टॉरेंट டொரன்ட் ทอร์เรนต์ торрент تورنت".split(' '),
    )

    private var built: Pair<Map<String, String>, List<Pair<String, Means>>>? = null
    /** Every word, longest first, with what it says: the lists above, the languages' names, and the app's own words in its language. */
    private fun vocabulary(): List<Pair<String, Means>> {
        built?.takeIf { it.first === Lang.words }?.let { return it.second }
        val out = ArrayList<Pair<String, Means>>()
        for ((code, words) in languages) for (w in words) out += w to Means(code)
        for ((code, name) in spokenLanguages) { out += name to Means(code); out += tr(name) to Means(code) }
        for ((w, m) in both) out += w to m
        for ((k, words) in kinds) for (w in words) out += w to Means(kinds = k)
        for (p in Purpose.entries) if (p != Purpose.All) out += tr(p.word) to Means(kinds = if (p == Purpose.Asian) drama else setOf(p))
        for ((w, k) in listOf("Films" to films, "Movie" to films, "Movies" to films, "Series" to films, "Anime" to setOf(Purpose.Anime), "Manga" to setOf(Purpose.Manga),
            "Novel" to setOf(Purpose.Novels), "Novels" to setOf(Purpose.Novels), "Music" to setOf(Purpose.Music), "Subtitles" to setOf(Purpose.Subtitles), "Torrents" to setOf(Purpose.Torrents),
            "Live TV" to setOf(Purpose.Live))) out += tr(w) to Means(kinds = k)
        val all = out.map { it.first.lowercase().replace(' ', ' ').trim() to it.second }.filter { it.first.isNotEmpty() }.distinctBy { it.first }.sortedByDescending { it.first.length }
        built = Lang.words to all
        return all
    }

    /** Scripts written without spaces between words: a word is found anywhere in them. */
    private fun unspaced(c: Char) = c in '฀'..'๿' || c in '぀'..'ヿ' || c in '㐀'..'鿿' || c in '豈'..'﫿' || c in '가'..'힯'
    /** Long words are found by their start, so "фильмы" is found by "фильм", "películas" by "pelicul". */
    private fun stem(w: String) = if (w.length >= 6 && !unspaced(w[0]) && ' ' !in w) w.dropLast(2) else w

    /** What [query] asks for. */
    class Asked(val languages: Set<String>, val kinds: List<Set<Purpose>>, val rest: List<String>, /** The words as typed that said a language or a kind. */ val typed: List<String> = emptyList()) {
        val any get() = languages.isNotEmpty() || kinds.isNotEmpty()
        /** The words that say each kind and each language asked, to find in an extension's own words. */
        internal val kindWords by lazy { kinds.associateWith { k -> vocabulary().filter { (w, m) -> m.kinds == k && w.length > 3 }.map { stem(it.first) } } }
        internal val languageWords by lazy { vocabulary().filter { (w, m) -> m.language in languages && w.length > 2 }.map { stem(it.first) } }
    }
    fun asked(query: String): Asked {
        val q = query.lowercase().trim()
        if (q.isEmpty()) return Asked(emptySet(), emptyList(), emptyList())
        val taken = BooleanArray(q.length)
        val langs = LinkedHashSet<String>(); val ks = ArrayList<Set<Purpose>>(); val typed = ArrayList<String>()
        for ((w, m) in vocabulary()) {
            val s = stem(w)
            var from = 0
            while (true) {
                val i = q.indexOf(s, from); if (i < 0) break
                from = i + 1
                if ((i until i + s.length).any { taken[it] }) continue
                // Written with spaces, a word is found at a word's start, and takes the rest of that word.
                var end = i + s.length
                if (!unspaced(s[0])) {
                    if (i > 0 && q[i - 1].isLetterOrDigit()) continue
                    while (end < q.length && (q[end].isLetterOrDigit() || q[end] == '-') && !unspaced(q[end])) end++
                }
                for (j in i until end) taken[j] = true
                typed += q.substring(i, end)
                m.language?.let { langs += it }; m.kinds?.let { ks += it }
            }
        }
        // "Subtitles" with something else ("anime with English subtitles") is how it is watched, not what it is.
        val kinds = ks.distinct().let { k -> if (k.size > 1) k.filter { it != setOf(Purpose.Subtitles) } else k }
        val rest = q.indices.filter { !taken[it] }.map { q[it] }.joinToString("").split(Regex("[\\s,.;:!?·、，。]+")).filter { it.length > 1 && it !in stop }
        return Asked(langs, kinds, rest, typed)
    }
    private val stop = setOf("in", "with", "and", "the", "of", "for", "from", "on", "an", "en", "de", "la", "le", "et", "con", "y", "mit", "und", "dengan", "dalam", "dan", "sa", "at", "ng", "mga", "với", "và", "на", "с", "и", "в", "में", "और", "के", "मे", "مع", "في", "و")

    /** Asian languages whose dramas are kept by sites in English as well: a Korean drama on an English site is still one. */
    private val dramaLanguages = setOf("ko", "zh", "th", "ja")

    /**
     * How well [o] answers what was [a]sked: 0 where it doesn't. Each kind asked must be one of its kinds (or its own words say it);
     * a language asked must be its language, or said in its words, or one whose dramas (or, Japanese, whose anime) it has.
     * What is left helps it come first, but doesn't keep it out.
     */
    fun score(o: Offer, a: Asked): Int {
        val said = (o.name + " " + o.about.orEmpty()).lowercase()
        var total = 10
        for (k in a.kinds) if (o.purposes.none { it in k }) {
            if (a.kindWords[k].orEmpty().none { it in said }) return 0 else total -= 2
        }
        if (a.languages.isNotEmpty()) {
            val exact = a.languages.any { it == o.language }
            val named = a.languageWords.any { it in said }
            val alike = a.languages.any { c -> c in dramaLanguages && (Purpose.Asian in o.purposes || c == "ja" && Purpose.Anime in o.purposes) }
            val english = "en" in a.languages && o.language == null && o.eco in setOf(Ecosystem.Stremio, Ecosystem.Nuvio)
            if (!exact && !named && !alike && !english) return 0
            total += if (exact) 4 else if (named) 3 else 1
        }
        val name = o.name.lowercase()
        for (w in a.rest) total += when { w in name || o.named(w) -> 4; o.atSite(w) -> 3; w in said -> 2; else -> 0 }
        // A site that says what was asked in its own name or words ("football", "drama") before one that only is of that kind.
        for (w in a.typed) { val x = stem(w); if (x.length > 2) total += when { x in name -> 3; x in said -> 1; else -> 0 } }
        return total
    }
}

/** Searches to show as examples, each of a language and a kind, as people type them: said in the app's language, they ask the same. */
val searchExamples = listOf("Chinese movies", "Hindi dramas", "Anime with English subtitles", "Korean dramas", "Live football", "Japanese manga", "Light novels in English", "Indonesian films")
