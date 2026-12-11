package com.cinexdr

/** What a video's file says it is: a film with its year, or an episode of a show. */
data class Named(val name: String, val year: Int?, val season: Int?, val episode: Int?, /** The episode's own name, where the file has one. */ val title: String? = null) {
    val isEpisode get() = episode != null
}

private val junk = Regex(
    "\\b(2160p|1080p|1080i|720p|576p|480p|4k|uhd|hdr10\\+?|hdr|dv|dolby ?vision|sdr|bluray|blu-ray|bdrip|brrip|bdremux|remux|web-?dl|web-?rip|webrip|web|hdtv|dvdrip|dvd|hdrip|x264|x265|h ?264|h ?265|hevc|avc|av1|xvid|divx|10bit|8bit|aac(2 0|5 1)?|ac3|eac3|dd(p)?5 1|dts(-hd)?|truehd|atmos|flac|opus|mp3|proper|repack|extended|unrated|remastered|imax|internal|limited|multi|dual(-audio)?|subbed|dubbed|hc|nf|amzn|dsnp|hmax|atvp|cr)\\b.*$",
    RegexOption.IGNORE_CASE,
)
private val episodeMarks = listOf(
    Regex("(?i)\\bs(\\d{1,2})[ ._-]?e(\\d{1,4})(?:[ ._-]?e?\\d{1,4})?\\b"),
    Regex("(?i)\\b(\\d{1,2})x(\\d{2,3})\\b"),
    Regex("(?i)\\bseason[ ._-]?(\\d{1,2})[ ._-]*episode[ ._-]?(\\d{1,4})\\b"),
)
private val onlyEpisode = listOf(Regex("(?i)\\b(?:ep|episode|e)[ ._-]?(\\d{1,4})\\b"), Regex("第\\s*(\\d{1,4})\\s*[集话話]"), Regex("^(\\d{1,3})(?:\\b|$)"), Regex("(?i)[ ._-](\\d{2,3})[ ._-]*$"))
private val seasonFolder = Regex("(?i)^(?:season|series|s|staffel|saison|temporada)[ ._-]?(\\d{1,2})$|^第\\s*(\\d{1,2})\\s*季$")
private val year = Regex("(?<![0-9])(19[2-9]\\d|20[0-4]\\d)(?![0-9])")

/** Dots and lines for spaces, release groups and the like gone. */
fun tidyName(raw: String): String {
    var t = raw.replace(Regex("\\[[^\\]]*\\]|【[^】]*】"), " ").replace(Regex("[._]+"), " ")
    t = t.replace(junk, " ").replace(Regex("\\((?:\\s*)\\)"), " ")
    t = t.replace(Regex("\\s+"), " ").trim().trim('-', ' ', '+', ',')
    // A bracket left open by what was taken away.
    return if (t.count { it == '(' } > t.count { it == ')' }) t.trimEnd('(', ' ', '-') else t
}

/** What a file at [path] (folders, then its name) is. */
fun nameOf(path: String): Named {
    val parts = path.trim('/').split('/')
    val file = parts.last().substringBeforeLast('.').ifEmpty { parts.last() }
    val folders = parts.dropLast(1)
    // An episode: SxxEyy in the name, or a number in a season's folder.
    for (r in episodeMarks) {
        val m = r.find(file) ?: continue
        val before = tidyName(file.substring(0, m.range.first)).let { stripYear(it).first }
        val after = tidyName(file.substring(m.range.last + 1)).takeIf { it.length > 1 && !Regex("^\\d+$").matches(it) }
        val show = before.ifEmpty { showFolder(folders) }
        return Named(show.ifEmpty { tidyName(file) }, null, m.groupValues[1].toIntOrNull(), m.groupValues[2].toIntOrNull(), after)
    }
    val seasonAt = folders.indexOfLast { seasonFolder.matches(it.trim()) }
    if (seasonAt >= 0) {
        val season = seasonFolder.find(folders[seasonAt].trim())!!.groupValues.drop(1).firstNotNullOfOrNull { it.toIntOrNull() }
        val n = onlyEpisode.firstNotNullOfOrNull { it.find(file)?.groupValues?.get(1)?.toIntOrNull() }
        if (n != null) return Named(showFolder(folders.take(seasonAt + 1)).ifEmpty { tidyName(file) }, null, season, n)
    }
    // A Chinese or anime folder of numbered files: 第02集, EP02, [02].
    Regex("第\\s*(\\d{1,4})\\s*[集话話]").find(file)?.let { m -> return Named(tidyName(file.substring(0, m.range.first)).ifEmpty { tidyName(folders.lastOrNull().orEmpty()) }, null, 1, m.groupValues[1].toInt()) }
    // A film: its name up to the year, or to what a release adds. A bare name ("movie", "VTS_01_1") takes its folder's.
    val (name, y) = stripYear(tidyName(file))
    val folder = folders.lastOrNull()?.let { stripYear(tidyName(it)) }
    if (name.length < 2 || Regex("(?i)^(movie|film|video|vts \\d+ \\d+|main|feature|title t\\d+|\\d{1,3})$").matches(name)) folder?.let { return Named(it.first, it.second ?: y, null, null) }
    return Named(name, y ?: folder?.second?.takeIf { folder.first.equals(name, true) }, null, null)
}

/** "Name 2019" or "Name (2019)": the name, and the year where there is one that isn't all of it. */
private fun stripYear(t: String): Pair<String, Int?> {
    val m = year.findAll(t).lastOrNull { it.range.first > 0 } ?: return t to null
    return t.substring(0, m.range.first).trim().trim('(', '-', ' ') to m.value.toInt()
}

/** The show's name from its folders: the one above "Season 1", else the nearest. */
private fun showFolder(folders: List<String>): String {
    val named = folders.reversed().firstOrNull { !seasonFolder.matches(it.trim()) && it.isNotBlank() } ?: return ""
    return stripYear(tidyName(named)).first
}

/** A subtitle file beside a video: its language, as the file says after the video's name (".en.srt"). */
fun subtitleLabel(video: String, subtitle: String): String {
    val base = video.substringAfterLast('/').substringBeforeLast('.')
    val rest = subtitle.substringAfterLast('/').substringBeforeLast('.').removePrefix(base).trim('.', ' ', '_', '-')
    val words = mapOf("en" to "English", "eng" to "English", "zh" to "Chinese", "chi" to "Chinese", "chs" to "Chinese", "cht" to "Chinese", "zho" to "Chinese", "ms" to "Malay", "may" to "Malay", "id" to "Indonesian", "ind" to "Indonesian", "ko" to "Korean", "kor" to "Korean", "ja" to "Japanese", "jpn" to "Japanese", "th" to "Thai", "tha" to "Thai", "vi" to "Vietnamese", "vie" to "Vietnamese", "es" to "Spanish", "spa" to "Spanish", "fr" to "French", "fre" to "French", "de" to "German", "ger" to "German", "pt" to "Portuguese", "por" to "Portuguese", "ru" to "Russian", "rus" to "Russian", "ar" to "Arabic", "ara" to "Arabic", "hi" to "Hindi", "hin" to "Hindi", "ta" to "Tamil", "tam" to "Tamil")
    val first = rest.split('.', ' ', '_', '-').firstOrNull { it.isNotBlank() }?.lowercase()
    return first?.let { words[it] } ?: rest.ifEmpty { "Subtitle" }
}
val subtitleEnds = setOf("srt", "ass", "ssa", "vtt", "sub")
