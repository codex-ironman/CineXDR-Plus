package com.cinexdr

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.Json

/** The languages the app speaks, each by its own name. English is what the code says. */
val appLanguages = linkedMapOf(
    "en" to "English", "zh" to "简体中文", "zh-Hant" to "繁體中文", "ms" to "Bahasa Melayu", "id" to "Bahasa Indonesia", "fil" to "Filipino", "th" to "ไทย", "vi" to "Tiếng Việt", "ko" to "한국어", "ja" to "日本語", "ta" to "தமிழ்", "hi" to "हिन्दी",
    "es" to "Español", "pt" to "Português (Brasil)", "fr" to "Français", "de" to "Deutsch", "ru" to "Русский", "ar" to "العربية",
)

/** What a device's own language comes to here: "zh-TW" is traditional Chinese, and one that isn't there is English. */
fun appLanguage(tag: String): String {
    val p = tag.replace('_', '-').split('-'); val l = p[0].lowercase()
    return when {
        l == "zh" || l == "yue" -> if (p.any { it.equals("Hant", true) } || p.none { it.equals("Hans", true) } && (l == "yue" || p.any { it.uppercase() in setOf("TW", "HK", "MO") })) "zh-Hant" else "zh"
        l == "tl" -> "fil"; l == "in" -> "id"
        else -> l.takeIf { it in appLanguages } ?: "en"
    }
}

object Lang {
    var code by mutableStateOf("en"); private set
    /** Read and laid out from the right. */
    val rtl get() = code == "ar"
    internal var words by mutableStateOf<Map<String, String>>(emptyMap())
    suspend fun use(code: String) {
        Labels.use(code)
        if (code == this.code) return
        words = if (code == "en") emptyMap() else runCatching { Json.decodeFromString<Map<String, String>>(com.cinexdr.res.Res.readBytes("files/lang/$code.json").decodeToString()) }.getOrDefault(emptyMap())
        this.code = code
    }
}

/** [s] as it is said in another language than the app's ("ta"): to be read aloud in that language's voice. */
suspend fun phraseIn(code: String, s: String): String {
    val c = code.substringBefore('-').lowercase().let { if (it == "zh" && code.contains("hant", true)) "zh-Hant" else it }
    if (c == "en") return s
    return runCatching { Json.decodeFromString<Map<String, String>>(com.cinexdr.res.Res.readBytes("files/lang/$c.json").decodeToString())[s] }.getOrNull() ?: s
}

/** [s] in the language of the app; {1}, {2} are what is put in it. */
fun tr(s: String, vararg a: Any?): String {
    val t = Lang.words[s] ?: s
    return if (a.isEmpty()) t else Regex("\\{(\\d)\\}").replace(t) { m -> a.getOrNull(m.groupValues[1].toInt() - 1)?.toString().orEmpty() }
}
/** "1 episode", "2 episodes". */
fun counted(n: Int, what: String) = if (n == 1) tr("{1} $what", n) else tr("{1} ${what}s", n)

/** Words that are data in the code and are said on the screen: the languages have these, too. */
fun spokenData(): Set<String> = genres.keys + animeGenres + exploreLanguages.values + languagesOf.keys + encodings.keys + kinds.map { it.first } + phrases +
    listOf("episode", "chapter", "extension", "source", "scraper", "catalog", "title", "stream", "list", "channel", "album", "track", "follower", "device").flatMap { listOf("{1} $it", "{1} ${it}s") } + listOf("Completed", "Ongoing", "Released", "Ended", "Returning Series", "Not out yet", "Canceled", "In Production", "Post Production", "Planned", "Live", "Anime", "Me", "The system's", "Another address", "Multi-language", "All languages", "Other") +
    Tab.entries.map { it.word } + Panel.entries.map { it.word } + Fit.entries.map { it.word } + Graphics.entries.map { it.word } + Reading.entries.map { it.word } + PageFit.entries.map { it.word } + PageGround.entries.map { it.word } + PageFilter.entries.map { it.word } + PageTint.entries.map { it.word } + Paper.entries.map { it.word } + Names.entries.map { it.word } + WatchCards.entries.map { it.word } + Dock.entries.map { it.word } + Room.entries.map { it.word } + Accent.entries.map { it.word } +
    Hide.entries.flatMap { listOf(it.word, it.more) } + Swipe.entries.map { it.word } + Tint.entries.map { it.word } + Edge.entries.map { it.word } + Letters.entries.map { it.word } + SkipKind.entries.map { it.word } + Reach.entries.map { it.word } + Part.entries.map { it.word } +
    Kindof.entries.map { it.word } + StreamOrder.entries.map { it.word } + SizeBand.entries.map { it.word } + listOf("This is how your novels will sound.") + PartyProblem.entries.map { it.said } + SubtitlePlace.entries.map { it.more } + Tracker.entries.map { it.more } + OnList.entries.map { it.word } + ServerKind.Smb.word + TorrentStage.entries.map { it.word } + Folder.entries.map { it.word } + playerGroups() +
    MusicKind.entries.map { it.word } + Repeat.entries.map { it.word } + audiusGenres + radioTags.map(::radioTagWord) + Media.entries.flatMap { listOf(it.word, it.short) } +
    Purpose.entries.map { it.word } + Order.entries.map { it.word } + Pane.entries.map { it.word } + spokenLanguages.values + searchExamples + picks.map { it.why }
