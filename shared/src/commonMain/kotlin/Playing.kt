package com.cinexdr

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Immutable data class Track(val id: String, val label: String, val lang: String?, val on: Boolean, /** Announced inside the picture, often with nothing in it: never chosen for a person. */ val maybe: Boolean = false) {
    /** The source doesn't say its language ([named]). */
    val unnamed get() = Regex("Other(?: \\d+)?").matches(label)
}

enum class Fit(val word: String) { Fit("Fit"), Zoom("Fill the screen"), Stretch("Stretch"); val label get() = tr(word) }

/** What a person chose in the player, kept for every video. */
@Serializable @Immutable
data class Prefs(
    val showSubtitles: Boolean = true, val subtitleLang: String = "English",
    val audio: String? = null,
    /** A second language for the sound, when [audio]'s isn't there (Settings → Player → Sound). */
    val audioToo: String? = null,
    val size: Int = 100, val ground: Boolean = false, val raise: Int = 8,
    val boost: Boolean = false, val fit: Fit = Fit.Fit,
    /** 0: what suits the device. */
    val quality: Int = 0,
    val autoNext: Boolean = true,
    /** Intro, recap and credits are looked up and offered. */
    val skips: Boolean = true,
    val aniSkip: Boolean = true, val introDb: Boolean = true, val matchNames: Boolean = true,
    /** The player offers to mark an intro, recap or credits and send them to AniSkip or IntroDB, for everyone. */
    val sendSkips: Boolean = false,
    /** Kinds skipped as soon as they start, with no button pressed: none unless chosen. */
    val autoSkip: Set<SkipKind> = emptySet(),
    /** 100 is as the video is; more is louder than it. */
    val volume: Int = 100,
    /** What plays, or is read, shows on Discord where it runs on the computer. */
    val discord: Boolean = true,
    /** A torrent's speed, peers and how much is in, over the video while it plays. */
    val torrentStats: Boolean = false,
    val history: Boolean = true, val checkNew: Boolean = true, val banner: Boolean = true,
    /** A title's trailer plays without sound in the picture at the top of its page, once found (not on mobile data). */
    val heroTrailers: Boolean = true,
    /** It begins with its sound on; and how many seconds after the page opens. */
    val trailerSound: Boolean = false, val trailerWait: Int = 1,
    val autoUpdate: Boolean = true,
    /** Where Discover finds extensions: a directory's address; empty for the ecosystems' own lists ([Directory.usual]). */
    val directory: String = "",
    /** Discover's Start here, closed for these picks ([picksMark]); new picks show it again. */
    val picksClosed: String = "",
    /** Seconds that left and right move by. */
    val step: Int = 10,
    /** Megabytes read ahead; 0 is what suits the device. */
    val buffer: Int = 0,
    val software: Boolean = false,
    /** Streams are asked for before Play is pressed. */
    val early: Boolean = true,
    /** Titles are suggested as a search is typed. */
    val hints: Boolean = true,
    /** Where none of a source's own plays, the other sources are searched for the title. */
    val elsewhere: Boolean = true,
    /** Seconds a stream that has sent nothing is given before the next is tried; 0 is as it needs ([giveUp]). */
    val streamWait: Int = 0,
    /** An episode plays again with the link it last played with, while it is younger than [reuseHours]; new ones are found where it no longer plays. */
    val reuseLinks: Boolean = true, val reuseHours: Int = 24,
    /** Over mobile data; -1 is as elsewhere. */
    val mobileQuality: Int = -1,
    val hide: Hide = Hide.None,
    /** Streams whose names say these are played first, and last: words separated by commas, or /patterns/ ([Wanted]). */
    val playFirst: String = "", val playLast: String = "",
    /** Torrents are played with peers, through this device's own server. */
    val torrents: Boolean = false,
    /** Another app to play in: null is here, "ask" asks each time. */
    val player: String? = null,
    val turnButtons: Boolean = true, val sizeMark: Boolean = true,
    /** Pictures of other moments over the timeline, as the mouse or a finger goes along it. */
    val previews: Boolean = true,
    /** After a while paused, the title, the episode and its story over the picture. */
    val pauseDetails: Boolean = true,
    /** While a video opens, the streams being tried and what is being done; off, only the title's picture. */
    val openingStreams: Boolean = true,
    /** The size YouTube's videos open at, as last chosen in the player's Streams. */
    val ytQuality: Int = 1080,
    val ytAuto: Boolean = true,
    /** Its age rating a moment as a video starts, where it has one. */
    val startRating: Boolean = true,
    /** The speed every video starts at; a watch party plays at 1. */
    val speed: Float = 1f,
    val leftSwipe: Swipe = Swipe.Brightness, val rightSwipe: Swipe = Swipe.Volume, val doubleTap: Boolean = true, val swipeSeek: Boolean = true, val turn: Boolean = true, val holdFast: Boolean = true,
    /** Leaving the app in the middle of a video leaves it in a small window. */
    val floatAway: Boolean = true,
    val text: Tint = Tint.White, val textSolid: Int = 100, val edge: Edge = Edge.Outline, /** How thick the outline is, in hundredths of the usual. */ val outline: Int = 100, val bold: Boolean = true, val font: Letters = Letters.Plain,
    /** How dark the box behind is; -1 is from before it could be set. */
    val box: Int = -1, val boxTint: Tint = Tint.Black,
    val graphics: Graphics = Graphics.Auto, val room: Room = Room.Ink, val accent: Accent = Accent.Lime, val start: Tab = Tab.Home, val names: Names = Names.Below,
    /** A phone's tabs at the bottom. */
    val dock: Dock = Dock.Classic,
    /** How the app is laid out and drawn; its colours are [room] and [accent] in either. */
    val design: Design = Design.Classic,
    /** The tabs slide away while the page scrolls, either way, and back once it stops (not [Dock.Adaptive], which grows small instead). */
    val dockHides: Boolean = true,
    /** Tabs left out of the navigation bar: only those [Tab.optional] where it is. */
    val hiddenTabs: Set<Tab> = emptySet(),
    /** The category Home, Explore and Search are about ([Media]), and those put away. */
    val media: Media = Media.Films, val hiddenMedia: Set<Media> = emptySet(),
    /** Each category's source on Home, by the category's name. */
    val mediaSource: Map<String, String> = emptyMap(),
    /** Where a source shows, where the person chose otherwise than it says ([mediaOf]): by source id, the categories' names. */
    val placed: Map<String, List<String>> = emptyMap(),
    /** Sources a person put first in a category, in their order: by the category's name. */
    val mediaOrder: Map<String, List<String>> = emptyMap(),
    /** Live TV's row on Home, and the playlists and sources left out of it (by address or source id). */
    val liveHome: Boolean = true, val liveOff: Set<String> = emptySet(),
    /** Favourites (channels kept on Home before there were groups), in their order, and those taken out of the row: by title key. */
    val livePinned: List<String> = emptyList(), val liveHidden: Set<String> = emptySet(),
    /** The person's own groups of channels, and the one Live TV's row on Home shows (its id; "" is Favourites). */
    val liveGroups: List<LiveGroup> = emptyList(), val liveRowFrom: String = "",
    /** Channels drawn in circles rather than rounded squares, on Home and on Live TV's page. */
    val liveRound: Boolean = false,
    /** HD, 4K, DUB and the like on posters. */
    val tags: Boolean = true,
    /** How big posters are, in hundredths of what suits the device. This device's, as its screen is: not synced. */
    val posterSize: Int = 100,
    /** A source's posters beside the others' (a manga's smaller than a film's), in hundredths: by source id. */
    val posterSizes: Map<String, Int> = emptyMap(),
    /** Keep watching's cards: the episode's own wide picture, the title's (its page's background), or its poster; null is what suits the device ([cards]).
     *  This device's, as its screen is: not synced (wide on a television, posters on a phone). */
    val watchCards: WatchCards? = null,
    val dns: Resolver = Resolver.Off, val dnsUrl: String = "", val mirror: Boolean = false,
    /** An http proxy for everything but this device and its own network ([proxyAt]): "" for none. This device's, as its network is: not synced. */
    val proxy: String = "",
    /** Null: the first there is. [downloadSize] 0: the best. */
    val downloadPlace: String? = null, val downloadWifi: Boolean = true, val downloadsAtOnce: Int = 2, val downloadSize: Int = 0, val downloadsGo: Boolean = false,
    /** Null: the device's. */
    val language: String? = null,
    /** Sources' categories and rows in the app's language. */
    val sayLabels: Boolean = true,
    /** Explore's tab ([exploring]): anime, manga where [exploreManga], else films and shows. */
    val exploreAnime: Boolean = false, val exploreManga: Boolean = false, val exploreLanguage: String? = null,
    /** A party's messages cross the video: 0, 1, 2 for small to large, and slow to fast. */
    val bullets: Boolean = true, val bulletSize: Int = 1, val bulletSpeed: Int = 1,
    /** The system's line of time and battery is out of the way. */
    val hideStatusBar: Boolean = false,
    /** Computers: the window fills the screen. */
    val fullScreen: Boolean = false,
    /** For files that aren't in UTF-8; null is found out. */
    val encoding: String? = null,
    /** Computers: lists' scroll bars stay in sight, faint, rather than only while they move or the mouse is near. */
    val scrollBars: Boolean = false,
    /** Manga: how each title's pages are laid out where the person chose (else [readingFor] guesses), and whether extensions for adults are shown. */
    val readingOf: Map<String, Reading> = emptyMap(), val adult: Boolean = false,
    /** Manga read page by page, in a window wider than high: two pages side by side, as an open book. This screen's, not synced. */
    val twoPages: Boolean = true,
    /** Manga: how every title's pages look and are read ([ReaderLook]). */
    val reader: ReaderLook = ReaderLook(),
    /** Novels: the size of their words (sp), the room between lines, the page they are on, and their letters. */
    val bookSize: Int = 19, val bookLines: Float = 1.7f, val paper: Paper = Paper.Night, val bookSerif: Boolean = true, val bookWide: Int = 680,
    /** Novels: how fast they scroll by themselves (1 to 10), the screen kept on, the volume keys scrolling them (down goes on, or the other way round), and a colour over the page. */
    val bookSpeed: Int = 4, val bookAwake: Boolean = true, val bookVolumeKeys: Boolean = false, val bookVolumeInverted: Boolean = false,
    val bookTint: PageTint = PageTint.None, val bookTintStrength: Int = 30,
    /** How fast a novel is read aloud: 1 is the voice's own pace. */
    val bookRate: Float = 1f,
    /** The voice chosen for each language a novel is in ("en" → its id); none is the best there is. */
    val bookVoices: Map<String, String> = emptyMap(),
    /** Names the person gave their devices that sync, by each one's sync id: shown in Sync's list on all of them, and sent by that device as its own. */
    val deviceNames: Map<String, String> = emptyMap(),
    /** Microsoft's online voices for reading aloud: off until the person turns them on, as what is read is sent there. */
    val onlineVoices: Boolean = false,
    /** Music: Now Playing shows a hologram around the cover that moves with the music, and which of its styles ([HoloStyle]). */
    val hologram: Boolean = true, val hologramStyle: String = "wave",
) {
    val boxSolid get() = if (box >= 0) box else if (ground) 70 else 0
    /** Subtitles as they first look. */
    fun plainText() = Prefs().let { d -> copy(size = d.size, raise = d.raise, ground = d.ground, text = d.text, textSolid = d.textSolid, edge = d.edge, bold = d.bold, font = d.font, box = d.box, boxTint = d.boxTint, encoding = d.encoding) }
}

/** What a novel's page looks like: its ground and its ink. */
enum class Paper(val word: String, val ground: Long, val ink: Long) {
    Night("Night", 0xFF0E0F11, 0xFFD9D6CF), Black("Black", 0xFF000000, 0xFFB8B8B8), Sepia("Sepia", 0xFFF3E9D2, 0xFF4A3B28), Day("Day", 0xFFFAFAF7, 0xFF1D1D1F);
    val label get() = tr(word)
}

enum class Reading(val word: String) { Strip("Long strip"), Pages("Page by page"), Right("Right to left"); val label get() = tr(word) }

/** The manga reader's settings, for every title: the person's, synced. */
@Serializable @Immutable
data class ReaderLook(
    /** A page at a time: how it fits the screen. */
    val fit: PageFit = PageFit.Auto,
    /** What is around the pages. */
    val ground: PageGround = PageGround.Black,
    val filter: PageFilter = PageFilter.None,
    /** A colour over the pages, and how strong it is (percent). */
    val tint: PageTint = PageTint.None, val tintStrength: Int = 30,
    /** The plain margins a scan has around its drawing (white or black) are cut away. */
    val crop: Boolean = false,
    /** Pages that are a webtoon's tall slices are read as a long strip, however the title is read otherwise. */
    val stripWhenLong: Boolean = false,
    /** The page's number at the bottom, while the bars are hidden. */
    val pageNumber: Boolean = true,
    /** Pulled on past the last page (or the first), the next chapter (or the one before) opens. */
    val pull: Boolean = true,
    /** How fast it scrolls by itself, 1 to 10. */
    val speed: Int = 4,
    /** Android: the volume keys turn pages (down is the next), or the other way round. */
    val volumeKeys: Boolean = false, val volumeInverted: Boolean = false,
    /** The screen doesn't go dark while reading. */
    val awake: Boolean = true,
    /** Phones: the system's bars are hidden while reading. */
    val fullScreen: Boolean = true,
    /** The screen's brightness while reading, 5 to 100; -1 is the system's. */
    val light: Int = -1,
    /** Every page of a chapter is fetched as it opens, not only those near. */
    val loadAll: Boolean = false,
    /** How wide a long strip's pages are, in points: 0 as suits the window ([readingColumn]), -1 the window's whole width. */
    val width: Int = 0,
)

/** Page by page: [Auto] shows a book's page whole in a wide window and as wide as the screen on a phone, scrolling down. */
enum class PageFit(val word: String) { Auto("Automatic"), Whole("Whole page"), Width("Fit width"), Height("Fit height"); val label get() = tr(word) }
/** [Theme]: the app's own ground, as chosen in Appearance. */
enum class PageGround(val word: String, val colour: Long) { Black("Black", 0xFF000000), Gray("Grey", 0xFF3A3B3E), White("White", 0xFFFFFFFF), Theme("As the app", 0); val label get() = tr(word) }
enum class PageFilter(val word: String) { None("None"), Gray("Black and white"), Sepia("Sepia"), Invert("Inverted"); val label get() = tr(word) }
enum class PageTint(val word: String, val colour: Long) { None("None", 0), Warm("Warm", 0xFFFF9A3C), Red("Red", 0xFFE0342B), Green("Green", 0xFF3FAE5A), Blue("Blue", 0xFF3A7BE0); val label get() = tr(word) }

/**
 * How a title is read where the person hasn't said: Korean and Chinese webtoons as a long strip, Japanese manga page by
 * page from the right, other comics page by page; most sites that say nothing carry webtoons.
 */
fun readingFor(tags: List<String>, lang: String?): Reading {
    val t = tags.map { it.lowercase() }
    fun any(vararg w: String) = t.any { tag -> w.any { it in tag } }
    return when {
        any("manhwa", "manhua", "webtoon", "long strip", "full color", "full colour") -> Reading.Strip
        any("manga") || lang?.startsWith("ja") == true -> Reading.Right
        any("comic", "western") -> Reading.Pages
        else -> Reading.Strip
    }
}
enum class Graphics(val word: String) { Auto("What suits this device"), Light("Lighter"), Full("Full"); val label get() = tr(word) }
/** [Cinema]: rounder posters, the banner a card, names with a mark of the accent, the open tab named, settings in capsules. */
enum class Design { Classic, Cinema; val label get() = when (this) { Classic -> tr("Classic"); Cinema -> tr("Cinema") } }
/** Classic: solid. The others are frosted glass: icons only; icons only and small while scrolling down; icons with their names. */
enum class Dock(val word: String) { Classic("Classic"), Compact("Compact"), Adaptive("Adaptive"), Expanded("Always expanded"); val label get() = tr(word) }
/** Keep watching's cards as chosen, else posters on a phone or tablet and the episode's picture on a television or computer. */
fun Prefs.cards(platform: Platform) = watchCards ?: if (platform.mobile) WatchCards.Posters else WatchCards.Wide
enum class WatchCards(val word: String) { Wide("Episode pictures"), Backdrops("Title pictures"), Posters("Posters"); val label get() = tr(word) }
enum class Names(val word: String) { Below("Below the picture"), On("On the picture"), Hidden("Hidden"); val label get() = tr(word) }
/** [panel]: what lies over a page (sheets, menus), where [raised] would let the page show through. [glass]: see [Modifier.ground]. */
enum class Room(val word: String, val base: Long, val raised: Long, val line: Long, val text: Long = 0xFFF5F1E8, val mute: Long = 0xFFA4A59F, val light: Boolean = false, val panel: Long = raised, val glass: Boolean = false) {
    /** Light or dark, as the device is. */
    System("As this device", 0, 0, 0),
    Light("Light", 0xFFF5F4F0, 0xFFFFFFFF, 0xFFE3E1DA, 0xFF17181C, 0xFF66676C, true), Pink("Pink", 0xFFFDECF3, 0xFFFFFAFC, 0xFFF4CFDF, 0xFF2B1621, 0xFF86606F, true),
    Ink("Dark", 0xFF0B0C0F, 0xFF17191E, 0xFF2A2D34), Black("Pure black", 0xFF000000, 0xFF101113, 0xFF232528), Navy("Navy", 0xFF090E1A, 0xFF141B2C, 0xFF263149),
    Plum("Plum", 0xFF140A14, 0xFF231523, 0xFF3A273A), Forest("Forest", 0xFF08110D, 0xFF131F19, 0xFF25352C), Coffee("Coffee", 0xFF120D0A, 0xFF201813, 0xFF362A22),
    /** Frosted: cards and rows let the colours of the ground through. */
    Glass("Glass", 0xFF0B0D1A, 0x1CFFFFFF, 0x38FFFFFF, 0xFFF5F6FA, 0xFFB3B6C6, panel = 0xFF1A1D30, glass = true);
    fun resolved(dark: Boolean) = if (this == System) (if (dark) Ink else Light) else this
    val label get() = tr(word)
}
/** [deep] on light backgrounds, where the bright one couldn't be read. */
enum class Accent(val word: String, val argb: Long, val deep: Long) {
    Lime("Lime", 0xFFC7F24A, 0xFF4E7A00), Pink("Pink", 0xFFFF7EB6, 0xFFC2337A), Blue("Blue", 0xFF6CB8FF, 0xFF1B67B8), Orange("Orange", 0xFFFFB14A, 0xFFA85F00), Violet("Violet", 0xFFB79CFF, 0xFF6846C4), Red("Red", 0xFFFF7A70, 0xFFC0352A), Mint("Mint", 0xFF5FE3B5, 0xFF0B7A57), White("Black or white", 0xFFF5F1E8, 0xFF1B1C20);
    val label get() = tr(word)
}

enum class Hide(val word: String, val more: String) { None("None", "The nearest to your quality is tried first"), Below("Lower than my quality", "Unless nothing else is left"), Above("Higher than my quality", "Saves data. Unless nothing else is left"); val label get() = tr(word); val note get() = tr(more) }
enum class Swipe(val word: String) { Brightness("Brightness"), Volume("Volume"), None("Nothing"); val label get() = tr(word) }
enum class Tint(val word: String, val argb: Long) {
    White("White", 0xFFFFFFFF), Yellow("Yellow", 0xFFFFEB3B), Cyan("Cyan", 0xFF4DD0E1), Green("Green", 0xFF81C784), Pink("Pink", 0xFFE040FB), Red("Red", 0xFFEF5350), Grey("Dark grey", 0xFF303030), Black("Black", 0xFF000000);
    fun at(percent: Int): Int = ((argb and 0xFFFFFF) or ((percent.coerceIn(0, 100) * 255L / 100) shl 24)).toInt()
    val label get() = tr(word)
}
enum class Edge(val word: String) { None("None"), Outline("Outline"), Shadow("Shadow"); val label get() = tr(word) }
enum class Letters(val word: String) { Plain("Plain"), Serif("Serif"), Mono("Typewriter"); val label get() = tr(word) }
val encodings: Map<String, String> = linkedMapOf(
    "Chinese, simplified" to "GB18030", "Chinese, traditional" to "Big5", "Japanese" to "Shift_JIS", "Korean" to "EUC-KR", "Thai" to "windows-874", "Vietnamese" to "windows-1258", "Western European" to "windows-1252",
    "Central European" to "windows-1250", "Cyrillic" to "windows-1251", "Greek" to "windows-1253", "Turkish" to "windows-1254", "Hebrew" to "windows-1255", "Arabic" to "windows-1256", "Baltic" to "windows-1257",
)

/** Streams of a size the person asked to see; all of them when none is left. One that doesn't say its size stays. */
fun kept(streams: List<Stream>, most: Int, hide: Hide): List<Stream> = if (most <= 0) streams else when (hide) {
    Hide.None -> streams
    Hide.Below -> streams.filter { it.quality <= 0 || it.quality >= most }
    Hide.Above -> streams.filter { it.quality <= most }
}.ifEmpty { streams }

/** Names a person can tell apart: "unknown (und)" says nothing, and two of the same are numbered. */
fun named(labels: List<String?>, what: String): List<String> {
    val vague = Regex("unknown|undetermined|^undefined(?:\\s*\\d+)?$|\\(und\\)|^und$", RegexOption.IGNORE_CASE)
    // A source's own count ("English 2") says nothing once there is one English.
    val clean = labels.map { l -> l?.trim()?.takeIf { it.isNotEmpty() && !vague.containsMatchIn(it) }?.let { Regex("^(\\p{L}[\\p{L} ]*?)\\s+\\d{1,2}$").find(it)?.groupValues?.get(1) ?: it } ?: what }
    return clean.mapIndexed { i, l -> if (clean.count { it == l } > 1) "$l ${clean.take(i + 1).count { it == l }}" else l }
}

private fun same(a: String?, b: String?) = a != null && b != null && a.trim().equals(b.trim(), true)

/** Languages a person can set, with the codes and names tracks go by. */
val languagesOf: Map<String, List<String>> = linkedMapOf(
    "English" to listOf("en", "eng", "english"), "Chinese" to listOf("zh", "zho", "chi", "cmn", "yue", "chinese", "mandarin", "cantonese", "中文", "简体", "繁体", "繁體", "國語", "国语", "粤语"),
    "Malay" to listOf("ms", "may", "msa", "malay", "melayu"), "Tamil" to listOf("ta", "tam", "tamil", "தமிழ்"), "Indonesian" to listOf("id", "ind", "indonesian"), "Japanese" to listOf("ja", "jpn", "japanese", "日本語"),
    "Korean" to listOf("ko", "kor", "korean", "한국어"), "Thai" to listOf("th", "tha", "thai"), "Vietnamese" to listOf("vi", "vie", "vietnamese"), "Hindi" to listOf("hi", "hin", "hindi", "हिन्दी", "हिंदी"),
    "Spanish" to listOf("es", "spa", "spanish", "español"), "French" to listOf("fr", "fre", "fra", "french", "français"), "Arabic" to listOf("ar", "ara", "arabic", "العربية"),
    "Filipino" to listOf("tl", "fil", "tgl", "filipino", "tagalog"), "Portuguese" to listOf("pt", "por", "pob", "pb", "portuguese", "português"), "German" to listOf("de", "ger", "deu", "german", "deutsch"),
    "Italian" to listOf("it", "ita", "italian", "italiano"), "Dutch" to listOf("nl", "dut", "nld", "dutch", "nederlands"), "Russian" to listOf("ru", "rus", "russian", "русский"),
    "Ukrainian" to listOf("uk", "ukr", "ukrainian", "українська"), "Polish" to listOf("pl", "pol", "polish", "polski"), "Czech" to listOf("cs", "cze", "ces", "czech", "čeština"),
    "Slovak" to listOf("sk", "slo", "slk", "slovak", "slovenčina", "slovenský"), "Hungarian" to listOf("hu", "hun", "hungarian", "magyar"), "Romanian" to listOf("ro", "rum", "ron", "romanian", "română"),
    "Croatian" to listOf("hr", "hrv", "scr", "croatian", "hrvatski"), "Serbian" to listOf("sr", "srp", "scc", "serbian", "srpski", "српски"), "Bosnian" to listOf("bs", "bos", "bosnian", "bosanski"),
    "Macedonian" to listOf("mk", "mac", "mkd", "macedonian", "македонски"), "Slovenian" to listOf("sl", "slv", "slovenian", "slovene", "slovenščina", "slovenski"),
    "Bulgarian" to listOf("bg", "bul", "bulgarian", "български"), "Albanian" to listOf("sq", "alb", "sqi", "albanian", "shqip"), "Greek" to listOf("el", "gre", "ell", "greek", "ελληνικά"),
    "Turkish" to listOf("tr", "tur", "turkish", "türkçe"), "Hebrew" to listOf("he", "heb", "iw", "hebrew", "עברית"), "Persian" to listOf("fa", "per", "fas", "persian", "farsi", "فارسی"),
    "Swedish" to listOf("sv", "swe", "swedish", "svenska"), "Norwegian" to listOf("no", "nor", "nob", "nb", "nno", "nn", "norwegian", "norsk"), "Danish" to listOf("da", "dan", "danish", "dansk"),
    "Finnish" to listOf("fi", "fin", "finnish", "suomi"), "Bengali" to listOf("bn", "ben", "bengali", "bangla", "বাংলা"), "Urdu" to listOf("ur", "urd", "urdu", "اردو"),
    "Telugu" to listOf("te", "tel", "telugu", "తెలుగు"), "Malayalam" to listOf("ml", "mal", "malayalam", "മലയാളം"),
    "Kannada" to listOf("kn", "kan", "kannada", "ಕನ್ನಡ"), "Marathi" to listOf("mr", "mar", "marathi", "मराठी"), "Punjabi" to listOf("pa", "pan", "punjabi", "panjabi", "ਪੰਜਾਬੀ"),
    "Gujarati" to listOf("gu", "guj", "gujarati", "ગુજરાતી"), "Odia" to listOf("or", "ori", "ory", "odia", "oriya", "ଓଡ଼ିଆ"), "Assamese" to listOf("as", "asm", "assamese", "অসমীয়া"),
)

/** Codes that are also words in a track's name ("Español de España", "English UK", "No subtitles"): taken only as its language's code. */
private val wordsToo = setOf("de", "it", "no", "nb", "nn", "he", "uk", "da", "el", "pb", "sl", "fi", "per", "mac", "tel", "mal", "ben", "fin", "dan", "pol", "hun", "bos", "scc", "scr", "slo", "rum", "iw", "por", "or", "as", "mar", "pan", "kan", "ori")

private fun speaks(t: Track, language: String): Boolean {
    val words = languagesOf[language] ?: return same(t.label, language) || same(t.lang, language)
    val code = t.lang?.lowercase()?.substringBefore('-')?.substringBefore('_')
    if (code != null && code in words) return true
    val said = t.label.lowercase()
    val parts = said.split(Regex("[^\\p{L}]+"))
    // "Malay" inside "Malayalam" is the other.
    val longer = languagesOf.filterKeys { it != language }.values.flatten().filter { it in said }
    return words.any { w -> if (w.length <= 3 && w.all { it in 'a'..'z' }) w !in wordsToo && w in parts else w in said && longer.none { o -> o.length > w.length && w in o } }
}

/** Only signs, songs or foreign lines: not what a person who wants subtitles means. */
private fun partly(t: Track) = Regex("forced|signs|songs|commentary", RegexOption.IGNORE_CASE).containsMatchIn(t.label)

/**
 * The track to begin with, or null for none. [wanted] is a track's name as it was picked, or a language; empty is none.
 * Where the language isn't there, the first is better than nothing.
 */
fun choose(tracks: List<Track>, wanted: String?, or: Boolean = true): Track? {
    if (wanted == "") return null
    val real = tracks.filter { !it.maybe }
    if (wanted != null) {
        tracks.firstOrNull { it.maybe && same(it.label, wanted) }?.let { if (real.isEmpty()) return it }
        // A language ("English") is any track in it, the first first, as the nearest to the video come first; a name picked is that one.
        if (languagesOf.keys.none { it.equals(wanted, true) }) real.firstOrNull { same(it.label, wanted) }?.let { return it }
        val own = real.filter { speaks(it, wanted) }
        (own.firstOrNull { !partly(it) } ?: own.firstOrNull())?.let { return it }
        // Picked as "English (online)": the language is enough in the next video.
        languagesOf.keys.firstOrNull { wanted.startsWith(it, true) }?.let { l -> if (l != wanted) real.firstOrNull { speaks(it, l) && !partly(it) }?.let { return it } }
    }
    return if (or || wanted == null) real.firstOrNull { !partly(it) && !it.unnamed } ?: real.firstOrNull { !partly(it) } ?: real.firstOrNull() else null
}

/** What to go on to when [failed] isn't there: another of its language, or null. */
/** The sound a source names as its own ("Hindi (Original)", "Tamil [Default]"), for those who chose none: else null, as the video has it. */
fun original(tracks: List<Track>): Track? = tracks.filter { !it.maybe && !Regex("commentary", RegexOption.IGNORE_CASE).containsMatchIn(it.label) }
    .let { real -> real.firstOrNull { Regex("\\b(original|orig|default)\\b", RegexOption.IGNORE_CASE).containsMatchIn(it.label) }?.takeIf { real.size > 1 } }

/** The languages chosen for the sound, the first first; none when it is as the video has it. */
fun soundsOf(p: Prefs): List<String> = listOfNotNull(p.audio, p.audioToo?.takeIf { p.audio != null && !it.equals(p.audio, true) })

/** [wanted] as [languagesOf] names it ("English 2", picked in the player, is English); null for one it doesn't know. */
fun languageOf(wanted: String): String? = languagesOf.keys.firstOrNull { it.equals(wanted, true) } ?: languagesOf.keys.firstOrNull { wanted.startsWith(it, true) }

/**
 * Whether [tracks] have the sound in one of [wanted]: true when one has, false when every track says another language,
 * null when nothing is known yet or a track doesn't say what it speaks ("Track 2" may be the one).
 */
fun soundFits(tracks: List<Track>, wanted: List<String>): Boolean? {
    val real = tracks.filter { !it.maybe && !partly(it) }
    if (wanted.isEmpty() || real.isEmpty()) return null
    if (wanted.any { w -> choose(real, w, or = false) != null }) return true
    return if (real.all { t -> languagesOf.keys.any { speaks(t, it) } }) false else null
}

/** The first of [wanted] that [tracks] have, as [choose] finds it; null when none. */
fun chooseSound(tracks: List<Track>, wanted: List<String>): Track? = wanted.firstNotNullOfOrNull { choose(tracks, it, or = false) }

fun another(tracks: List<Track>, failed: Set<String>, wanted: String): Track? = choose(tracks.filter { it.id !in failed }, wanted, or = false)

enum class SkipKind(val word: String) { Intro("Skip intro"), Recap("Skip recap"), Credits("Skip credits"); val label get() = tr(word) }
@Immutable data class Skip(val kind: SkipKind, val fromMs: Long, val toMs: Long)
/** Whether [x], playing at [atMs], is skipped by itself: chosen in [auto], not already skipped, and more than 3 s of it left (one about to end is left to end). */
fun skipsItself(x: Skip, atMs: Long, auto: Set<SkipKind>, skipped: Skip?) = x.kind in auto && x != skipped && x.toMs - atMs > 3000

private val lenient = Json { ignoreUnknownKeys = true }
private fun JsonElement?.seconds() = (this as? JsonPrimitive)?.doubleOrNull

/** Submitted by people: some run backwards, past the end, or last no time at all. */
fun tidy(raw: List<Skip>, durationMs: Long): List<Skip> = raw.map { Skip(it.kind, minOf(it.fromMs, it.toMs).coerceAtLeast(0), maxOf(it.fromMs, it.toMs)) }
    .map { if (durationMs > 0) it.copy(toMs = minOf(it.toMs, durationMs)) else it }
    .filter { it.toMs - it.fromMs >= 3000 && (durationMs <= 0 || it.fromMs < durationMs) }
    .sortedBy { it.fromMs }
    .fold(emptyList()) { kept, s -> if (kept.isNotEmpty() && s.fromMs < kept.last().toMs) kept else kept + s }

fun parseAniSkip(text: String): List<Skip> = runCatching {
    lenient.parseToJsonElement(text).jsonObject["results"]!!.jsonArray.mapNotNull { e ->
        val o = e.jsonObject; val i = o["interval"]!!.jsonObject
        val kind = when ((o["skipType"] as? JsonPrimitive)?.content) { "op", "mixed-op" -> SkipKind.Intro; "ed", "mixed-ed" -> SkipKind.Credits; "recap" -> SkipKind.Recap; else -> return@mapNotNull null }
        Skip(kind, (i["startTime"].seconds()!! * 1000).toLong(), (i["endTime"].seconds()!! * 1000).toLong())
    }
}.getOrDefault(emptyList())

fun parseIntroDb(text: String): List<Skip> = runCatching {
    val o = lenient.parseToJsonElement(text).jsonObject
    listOf("intro" to SkipKind.Intro, "recap" to SkipKind.Recap, "outro" to SkipKind.Credits).mapNotNull { (key, kind) ->
        val s = o[key] as? JsonObject ?: return@mapNotNull null
        Skip(kind, ((s["start_sec"].seconds() ?: return@mapNotNull null) * 1000).toLong(), ((s["end_sec"].seconds() ?: return@mapNotNull null) * 1000).toLong())
    }
}.getOrDefault(emptyList())

/** Where marked times go: AniSkip for anime (by MyAnimeList id), IntroDB for the rest (by IMDb id); null with neither id. */
enum class SkipPlace(val label: String) { AniSkip("AniSkip"), IntroDb("IntroDB") }
fun skipPlace(ids: Map<String, String>): SkipPlace? =
    if (ids["mal"]?.toIntOrNull() != null) SkipPlace.AniSkip else if (ids["imdb"]?.let { Regex("tt\\d{7,9}").matches(it) } == true) SkipPlace.IntroDb else null

/** What the places take (https://api.introdb.app/submitting/): an intro up to 5 minutes (Arabic ones run long), a recap 8, credits 15. */
fun skipLongest(kind: SkipKind) = when (kind) { SkipKind.Intro -> 300_000L; SkipKind.Recap -> 480_000L; SkipKind.Credits -> 900_000L }
/** Null where [fromMs] to [toMs] can be sent as [kind]; else what is wrong with it. -1 is not marked. */
fun skipProblem(kind: SkipKind, fromMs: Long, toMs: Long, durationMs: Long): String? = when {
    fromMs < 0 || toMs < 0 -> tr("Mark where it starts and where it ends")
    toMs <= fromMs -> tr("It ends before it starts")
    toMs - fromMs < 5000 -> tr("It must last at least 5 seconds")
    toMs - fromMs > skipLongest(kind) -> when (kind) { SkipKind.Intro -> tr("An intro can be up to 5 minutes"); SkipKind.Recap -> tr("A recap can be up to 8 minutes"); SkipKind.Credits -> tr("Credits can be up to 15 minutes") }
    durationMs > 0 && fromMs >= durationMs -> tr("It starts after the video ends")
    else -> null
}

private fun sec(ms: Long) = JsonPrimitive((ms / 100) / 10.0)
/** As IntroDB takes it: a film by itself, an episode by its season (1 where the source gives none) and number. */
fun introDbBody(imdb: String, film: Boolean, season: Int?, episode: Int?, kind: SkipKind, fromMs: Long, toMs: Long): String = JsonObject(buildMap {
    put("segment_type", JsonPrimitive(when (kind) { SkipKind.Intro -> "intro"; SkipKind.Recap -> "recap"; SkipKind.Credits -> "outro" }))
    put("imdb_id", JsonPrimitive(imdb))
    if (film) put("is_movie", JsonPrimitive(true)) else { put("season", JsonPrimitive(season?.takeIf { it > 0 } ?: 1)); put("episode", JsonPrimitive(episode ?: 1)) }
    put("start_sec", sec(fromMs)); put("end_sec", sec(toMs))
}).toString()
/** As AniSkip takes it: [sender] is this device's own random id, which it asks for; [provider] the source it played from. */
fun aniSkipBody(kind: SkipKind, fromMs: Long, toMs: Long, durationMs: Long, provider: String, sender: String): String = JsonObject(mapOf(
    "skipType" to JsonPrimitive(when (kind) { SkipKind.Intro -> "op"; SkipKind.Recap -> "recap"; SkipKind.Credits -> "ed" }),
    "providerName" to JsonPrimitive(provider.ifBlank { "CineXDR+" }.take(60)),
    "startTime" to sec(fromMs), "endTime" to sec(toMs), "episodeLength" to sec(durationMs),
    "submitterId" to JsonPrimitive(sender),
)).toString()
/** What sending was answered: null where it was taken, else what to tell the person; the place's own words where it gave some. */
fun skipAnswer(place: SkipPlace, code: Int, text: String): String? {
    if (code in 200..299) return null
    val said = runCatching { lenient.parseToJsonElement(text).jsonObject }.getOrNull()
    fun words(k: String) = (said?.get(k) as? JsonPrimitive)?.contentOrNull?.takeIf { it.length in 8..200 && ' ' in it }
    val why = words("error") ?: words("message")?.takeIf { it != "Validation failed" }
    return when {
        code == 429 -> tr("Too many sent for now. Try again in an hour")
        code == 401 || code == 403 -> if (place == SkipPlace.IntroDb) tr("IntroDB didn't take the key") else tr("{1} didn't take it ({2})", place.label, code)
        code == 503 -> tr("{1} can't take times just now", place.label)
        why != null -> tr("{1} didn't take it: {2}", place.label, why)
        else -> tr("{1} didn't take it ({2})", place.label, code)
    }
}

private val names = mapOf(
    "eng" to "English", "chi" to "Chinese", "zho" to "Chinese", "zht" to "Chinese (Traditional)", "ze" to "Chinese bilingual", "may" to "Malay", "msa" to "Malay", "ind" to "Indonesian", "tha" to "Thai",
    "vie" to "Vietnamese", "kor" to "Korean", "jpn" to "Japanese", "tam" to "Tamil", "hin" to "Hindi", "spa" to "Spanish", "fre" to "French", "fra" to "French", "ger" to "German", "deu" to "German",
    "por" to "Portuguese", "pob" to "Portuguese (Brazil)", "ita" to "Italian", "rus" to "Russian", "ara" to "Arabic", "tur" to "Turkish", "fil" to "Filipino", "dut" to "Dutch", "pol" to "Polish",
)

/** A language's short code to show, as "ID" for Indonesian. */
fun languageCode(name: String): String = (languagesOf[name]?.first() ?: names.entries.firstOrNull { it.value == name }?.key?.take(2) ?: name.take(2)).uppercase()

fun languageNamed(code: String): String = names[code.lowercase()] ?: languagesOf.entries.firstOrNull { code.lowercase() in it.value }?.key ?: code

fun parseOnlineSubtitles(text: String, mine: String = "English"): List<Subtitle> = runCatching {
    val all = lenient.parseToJsonElement(text).jsonObject["subtitles"]!!.jsonArray.mapNotNull { e ->
        val o = e.jsonObject
        val lang = (o["lang"] as? JsonPrimitive)?.content ?: return@mapNotNull null
        val file = (o["subtitleFileName"] as? JsonPrimitive)?.content ?: (o["movieReleaseName"] as? JsonPrimitive)?.content
        Subtitle((names[lang] ?: lang), (o["url"] as? JsonPrimitive)?.content ?: return@mapNotNull null, kind = "srt", note = listOfNotNull("OpenSubtitles", file).joinToString("  ·  "))
    }
    // A few of each, as the rest are the same lines timed anew.
    inLanguageOrder(all.groupBy { it.lang }.flatMap { it.value.take(5) }, mine)
}.getOrDefault(emptyList())

/** A person's own language first, then English and Chinese, then the others by name; within one, as they came. */
fun inLanguageOrder(subs: List<Subtitle>, mine: String): List<Subtitle> {
    val first = listOf(mine) + (if (mine == "Chinese") listOf("Chinese (Traditional)", "Chinese bilingual", "English") else listOf("English", "Chinese", "Chinese (Traditional)", "Chinese bilingual"))
    return subs.groupBy { it.lang }.entries.sortedWith(compareBy({ first.indexOf(it.key).let { i -> if (i < 0) 99 else i } }, { it.key })).flatMap { it.value }
}

/** Addresses many sites share, where the site is the name before them ("x.workers.dev"). */
private val sharedHosts = setOf("workers.dev", "pages.dev", "github.io", "netlify.app", "vercel.app", "herokuapp.com", "r2.dev", "appspot.com", "cloudfront.net",
    "b-cdn.net", "googleusercontent.com", "googleapis.com", "akamaized.net", "web.app", "firebaseapp.com", "onrender.com", "fly.dev", "glitch.me", "blogspot.com")

/** The site a server belongs to, as [siteOf] says; on a host many share, the name before it. */
fun siteOfHost(host: String): String {
    val h = host.lowercase().trim('.')
    val site = siteOf("https://$h") ?: h
    return if (site in sharedHosts) h.split('.').takeLast(3).joinToString(".") else site
}

/** The sites an address is of: its own, and those of addresses inside it, as a proxy carries the one it fetches ("…/proxy?url=https%3A%2F%2F…"). */
fun sitesIn(url: String): Set<String> = Regex("https?(?::|%3A)(?://|%2F%2F)([a-z0-9.-]+)", RegexOption.IGNORE_CASE).findAll(url).map { siteOfHost(it.groupValues[1]) }.toSet()

/**
 * [subs] in the order to try them with [stream]: those given with it first, then those from its own site (the same server
 * gave both); then the title's at large, as a source gathers every server's together and a subtitle add-on knows only the title;
 * those given with another stream last. Another server's are timed for its own copy, which may be cut otherwise.
 * The first two are [Subtitle.near]: the player puts the video's own tracks after them and before the rest.
 */
fun forStream(subs: List<Subtitle>, stream: Stream): List<Subtitle> {
    val sites = sitesIn(stream.url)
    fun rank(s: Subtitle) = when {
        s.of == stream.url -> 0
        s.of == null && sitesIn(s.url).any { it in sites } -> 1
        s.of == null -> 2
        else -> 3
    }
    return subs.map { it to rank(it) }.sortedBy { it.second }.map { (s, r) -> if ((r <= 1) != s.near) s.copy(near = r <= 1) else s }
}

/** A title as the film and series list knows it, to look its subtitles up by. */
@Serializable @Immutable data class Match(val imdb: String, val name: String, val year: String? = null, val film: Boolean = false)

fun parseMatches(text: String, film: Boolean): List<Match> = runCatching {
    lenient.parseToJsonElement(text).jsonObject["metas"]!!.jsonArray.mapNotNull { e ->
        val o = e.jsonObject; fun str(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
        val id = (str("imdb_id") ?: str("id"))?.takeIf { it.startsWith("tt") } ?: return@mapNotNull null
        Match(id, str("name") ?: return@mapNotNull null, str("releaseInfo"), film)
    }
}.getOrDefault(emptyList())

/** What to look a title up by: without the season, the dub and the quality sources add. */
fun lookupName(name: String): String = name
    .replace(Regex("[\\[(【（].*?[\\])】）]"), " ")
    .replace(Regex("(?i)\\b(?:season\\s*\\d+|s\\d{1,2}|part\\s*\\d+|\\d+(?:st|nd|rd|th)\\s+season|dub(?:bed)?|sub(?:bed)?|uncensored|specials?)\\b.*$"), " ")
    .replace(Regex("第[一二三四五六七八九十\\d]+[季部].*$"), " ")
    .replace(Regex("\\s+"), " ").trim().ifEmpty { name.trim() }

/**
 * The headers to ask for a subtitle with, in turn. Its own if it has any; otherwise its server may want the site of the video
 * that plays, of another of the streams, or none at all.
 */
/** What the player says it is where a browser is turned away (403, 428): some servers let players in, as Nuvio's player finds. */
const val PLAYER_AGENT = "CineXDRPlayer/1.0"
/** Where that was so, this time the app is open. */
val playerHosts: MutableSet<String> = HashSet()
fun hostOf(url: String) = url.substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@').lowercase()

/** One of each, whatever its capitals: servers refuse two browsers' names. The source's own comes before ours. */
fun requestHeaders(own: Map<String, String>, asked: Map<String, String>, agent: String): Map<String, String> {
    val out = LinkedHashMap<String, String>()
    fun put(k: String, v: String) { out.keys.firstOrNull { it.equals(k, true) }?.let(out::remove); out[k] = v }
    own.forEach { (k, v) -> put(k, v) }; asked.forEach { (k, v) -> put(k, v) }
    if (out.keys.none { it.equals("User-Agent", true) }) put("User-Agent", agent)
    return out
}

fun subtitleHeaders(own: Map<String, String>, playing: Map<String, String>, others: List<Map<String, String>>): List<Map<String, String>> {
    fun site(h: Map<String, String>) = h.filterKeys { it.equals("referer", true) || it.equals("origin", true) || it.equals("user-agent", true) }
    return (listOf(own).filter { it.isNotEmpty() } + (listOf(playing) + others).map(::site) + listOf(emptyMap())).distinct().take(6)
}

@Immutable data class Piece(val fromMs: Long, val toMs: Long, val skip: Boolean)

/** The timeline in pieces: what can be skipped stands apart from what is between. [skips] are in order and apart ([tidy]). */
fun pieces(durationMs: Long, skips: List<Skip>): List<Piece> {
    if (durationMs <= 0) return listOf(Piece(0, 1, false))
    // Too short to see as a piece of its own.
    val least = maxOf(1000, durationMs / 100)
    val out = mutableListOf<Piece>(); var at = 0L
    for (x in skips) {
        val from = x.fromMs.coerceIn(at, durationMs); val to = x.toMs.coerceIn(from, durationMs)
        if (to <= from) continue
        // A sliver between two would only be a speck.
        if (from - at >= least) out += Piece(at, from, false)
        out += Piece(if (from - at < least) at else from, to, true); at = to
    }
    if (durationMs - at >= least || out.isEmpty()) out += Piece(at, durationMs, false)
    else out[out.lastIndex] = out.last().copy(toMs = durationMs)
    return out
}

private fun plain(name: String) = name.lowercase().filter { it.isLetterOrDigit() }

/**
 * The title [name] surely is, or null. Only an exact name and year of a single title count: a wrong show's times would skip
 * the story. A later season is left alone, as its episodes are counted differently there.
 */
fun surely(named: String, given: Int?, film: Boolean, found: List<Match>): Match? {
    // Sources write the year into the name, too: "The Remarried Empress (2026)".
    val inName = Regex("\\s*[(\\[（]((?:19|20)\\d\\d)[)\\]）]\\s*$").find(named)
    val name = (if (inName != null) named.removeRange(inName.range) else named).trim()
    val year = given ?: inName?.groupValues?.get(1)?.toInt()
    if (year == null || plain(name).isEmpty() || lookupName(name) != name.trim()) return null
    return found.filter { it.film == film && plain(it.name) == plain(name) && it.year?.take(4)?.toIntOrNull() == year }.distinctBy { it.imdb }.singleOrNull()
}

private fun bare(name: String) = plain(name.replace(Regex("\\s*[(\\[（](?:19|20)\\d\\d[)\\]）]\\s*$"), "").replace(Regex("(?i)[\\s(\\[]*(?:sub(?:bed)?|dub(?:bed)?)[)\\]]*$"), ""))
/** Whether what another source lists is the same: one of its [names], the year where both tell it, and a film for a film. */
fun same(names: List<String>, year: Int?, film: Boolean, other: Title): Boolean {
    val n = bare(other.name)
    if (n.isEmpty() || names.none { bare(it) == n }) return false
    if (year != null && other.year != null && kotlin.math.abs(year - other.year) > 1) return false
    val isFilm = when (other.type) { "Movie", "AnimeMovie" -> true; "TvSeries", "Anime", "OVA", "AsianDrama", "Cartoon" -> false; else -> null }
    return isFilm == null || isFilm == film
}
/** The same episode among another source's: by its season and number, dubbed as this one where that is told. */
fun sameEpisode(e: Episode, others: List<Episode>): Episode? {
    val fit = others.filter { e.number != null && it.number == e.number && (it.season ?: 1) == (e.season ?: 1) }
    return fit.firstOrNull { it.dub == e.dub } ?: fit.firstOrNull()
}

/** Written in other letters than ours: its English name is another, so only whether services agree can tell. */
fun foreign(name: String): Boolean = name.filter { it.isLetter() }.let { l -> l.isNotEmpty() && l.count { it.code > 0x24F } * 2 > l.length }

/** The title a name in other letters surely is: both services' first answer, of the right year and kind. */
fun agreed(named: String, year: Int?, film: Boolean, found: List<Match>, other: String?): Match? {
    if (year == null || other == null || !foreign(named) || lookupName(named) != named.trim()) return null
    return found.firstOrNull { it.film == film }?.takeIf { it.imdb == other && it.year?.take(4)?.toIntOrNull() == year }
}
/** IMDb's suggestions: the first that is a title. */
fun firstSuggestion(text: String): String? = runCatching {
    lenient.parseToJsonElement(text).jsonObject["d"]!!.jsonArray.firstNotNullOfOrNull { e -> (e.jsonObject["id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("tt") } }
}.getOrNull()

/** How much louder, in hundredths of a decibel, for a volume in percent. */
fun gainOf(percent: Int): Int = if (percent <= 100) 0 else (2000 * kotlin.math.log10(percent.coerceAtMost(200) / 100.0)).toInt()

/**
 * SSA/ASS lines without their drawings: what follows {\p1} (up to {\p0}) is a shape's outline, "m 0 0 l 268 0 268 68 0 68",
 * drawn by libass behind a sign. A player that reads only text (Media3) would show those numbers as words.
 */
fun withoutDrawings(ssa: String): String {
    if (!ssa.contains("\\p")) return ssa
    val block = Regex("\\{[^}]*\\}")
    val pen = Regex("\\\\p(\\d+)")
    return ssa.lines().joinToString("\n") { line ->
        if (!line.startsWith("Dialogue:")) return@joinToString line
        val out = StringBuilder(); var drawing = false; var at = 0
        block.findAll(line).forEach { b ->
            if (!drawing) out.append(line, at, b.range.first)
            out.append(b.value)
            pen.findAll(b.value).lastOrNull()?.let { drawing = it.groupValues[1].toInt() > 0 }
            at = b.range.last + 1
        }
        if (!drawing) out.append(line, at, line.length)
        out.toString()
    }
}

/** What a subtitle file is, by what is in it. */
fun subtitleKind(text: String): String? {
    val start = text.trimStart().take(4000)
    return when {
        start.startsWith("WEBVTT") -> "vtt"
        start.contains("[Script Info]", true) || Regex("(?m)^Dialogue:").containsMatchIn(start) -> "ssa"
        Regex("<tt[\\s>:]").containsMatchIn(start) -> "ttml"
        Regex("\\d\\d:\\d\\d:\\d\\d,\\d{1,3}\\s*-->").containsMatchIn(start) -> "srt"
        // WebVTT that lost its first line.
        Regex("\\d\\d:\\d\\d\\.\\d{3}\\s*-->").containsMatchIn(start) -> null
        else -> null
    }
}
