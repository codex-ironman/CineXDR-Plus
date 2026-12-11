package com.cinexdr

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector

/** What a category is about, drawn: its picture and its colour. The same meaning looks the same on every source. */
class CategoryMark(val icon: ImageVector, val hue: Color)

private class Topic(val icon: () -> ImageVector, hue: Long, vararg val words: String) { val hue = Color(hue) }

// First that fits: what it is (anime, films, a show), then what it is about, how it is ranked, its language or place, and last how new it is.
// A word fits the start of a word of the meaning ("anim" fits "animated"); one ending in a space is a whole word.
private val topics = listOf(
    Topic({ Icons.sparkle }, 0xFF6C6CF0, "anime", "donghua", "ova", "ona", "shounen", "shoujo", "seinen", "josei", "mecha", "magical girl", "webtoon", "motion comic", "bishoujo", "ecchi"),
    Topic({ Icons.rainbow }, 0xFF22B5A3, "animat", "cartoon", "kid", "nursery", "toy", "learn"),
    Topic({ Icons.phone }, 0xFFFF7A59, "short drama", "feel-good short", "web series", "web movie", "web variety"),
    Topic({ Icons.mic }, 0xFFD058C8, "variety", "talk show", "reality", "talent", "gala", "interview", "crosstalk", "public speaking"),
    Topic({ Icons.musicNote }, 0xFF9B6CF0, "music", "concert", "dance", "idol", "poetry"),
    Topic({ Icons.earth }, 0xFF2FA3D6, "documentar", "nature", "biograph", "culture", "exploration", "travel", "educational", "general knowledge", "news", "society", "science", "technology", "food", "craft", "folk art", "based on a true"),
    Topic({ Icons.ball }, 0xFF35B266, "sport", "racing", "football", "competition", "cars"),
    Topic({ Icons.game }, 0xFF5D7CF0, "game"),
    Topic({ Icons.clapper }, 0xFFE5566F, "movie", "film", "cinema", "theater", "hollywood", "bollywood", "oscar"),
    Topic({ Icons.tv }, 0xFF2FAE86, "drama", "series", "melodrama", "tragedy", "tearjerker", "melancholy", "slice of life", "healing", "stories", "novel", "sitcom", "soap", "show", "tv ", "episode", "on air"),
    Topic({ Icons.heart }, 0xFFF0628F, "romance", "love", "marriage", "sweet", "ceo", "billionaire", "tycoon", "harem", "otome", "wives", "consort", "divorce", "relationship", "pampered", "lovers", "lgbt", "reunion"),
    Topic({ Icons.laugh }, 0xFFE3A92F, "comedy", "parody", "funny", "humor"),
    Topic({ Icons.ghost }, 0xFF7B5CD6, "horror", "zombie", "vampire", "gore", "ghost", "demon", "monster", "supernatural", "werewol"),
    Topic({ Icons.mask }, 0xFF5878C8, "crime", "mystery", "thriller", "suspense", "detective", "police", "spy", "mafia", "investigation", "mind-bending", "psycholog", "plot twist", "secret", "hidden identity", "law "),
    Topic({ Icons.swords }, 0xFFE8613A, "action", "battle", "fight", "war ", "military", "gunfight", "martial", "wuxia", "jianghu", "samurai", "hot-blooded", "superpower", "hero", "adventure", "survival", "disaster", "apocalypse", "assassin", "revenge", "tokusatsu", "western", "underdog", "strong women"),
    Topic({ Icons.ufo }, 0xFF3D8FE0, "sci-fi", "space", "science fiction"),
    Topic({ Icons.wand }, 0xFFA35CE0, "fantasy", "magic", "xianxia", "isekai", "mytholog", "dragon", "rebirth", "time travel", "beast", "otherworld"),
    Topic({ Icons.crown }, 0xFFCF9B32, "costume", "palace", "royal", "princ", "classic", "period", "histor", "villainess", "rich famil"),
    Topic({ Icons.school }, 0xFF4BA3E3, "school", "youth", "coming of age", "campus", "teen", "clubs"),
    Topic({ Icons.baby }, 0xFFE08A4B, "family", "parent", "mother", "baby", "pregnan", "sons-in-law"),
    Topic({ Icons.fire }, 0xFFF07A2E, "popular", "trending", "hot", "most viewed", "hit"),
    Topic({ Icons.star }, 0xFFE8B53A, "top", "rated", "award", "best", "recommend", "featured", "imdb", "douban", "chart", "originals", "overall"),
    Topic({ Icons.translate }, 0xFF5AA0A8, "dub", "sub", "language", "cantonese", "mandarin", "hokkien", "english", "french", "german", "hindi", "italian", "japanese", "korean", "russian", "spanish", "swedish", "thai", "turkish", "filipino", "chinese", "raw"),
    Topic({ Icons.pin }, 0xFF6F8BB0, "china", "taiwan", "hong kong", "korea", "japan", "thailand", "india", "indonesia", "malaysia", "singapore", "philippine", "vietnam", "cambodia", "laos", "myanmar",
        "united states", "us ", "united kingdom", "uk ", "europe", "america", "asia", "overseas", "foreign", "country", "region", "australia", "new zealand", "canada", "mexico", "brazil", "france", "germany",
        "spain", "italy", "russia", "ukraine", "poland", "sweden", "denmark", "belgium", "ireland", "switzerland", "turkey"),
    Topic({ Icons.clock }, 0xFF4C8DF0, "latest", "new", "recent", "updated", "ongoing", "airing", "upcoming", "release", "season", "year", "earlier", "completed", "hiatus", "spring", "summer", "autumn", "winter"),
)

/** For names that fit no kind: their own colour, always the same for the same name. */
private val spare = listOf(0xFF5B7FA8, 0xFF8A6CC8, 0xFF3F9E8C, 0xFFB07A45, 0xFFB0587A, 0xFF5E8F4E).map { Color(it) }

/** [label] as the source writes it: what it means in English if that is known, else the label itself. */
fun markOf(label: String): CategoryMark {
    val plain = Labels.plain(label)
    val meant = Labels.meant[plain] ?: Labels.meant[plain.trimStart { !it.isLetterOrDigit() }] ?: plain
    val words = " " + meant.lowercase().replace(Regex("[^\\p{L}\\p{N}+'-]+"), " ").trim() + " "
    topics.firstOrNull { k -> k.words.any { " $it" in words } }?.let { return CategoryMark(it.icon(), it.hue) }
    return CategoryMark(Icons.tag, spare[(meant.hashCode() and Int.MAX_VALUE) % spare.size])
}
