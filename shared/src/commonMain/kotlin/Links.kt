package com.cinexdr

enum class Gives { List, Addon, Nuvio, Party, Music, Sync, Pair }
/** What a link asks for: a list (and extensions of it, "all" for every one), an add-on, or a list of scrapers. */
data class Link(val gives: Gives, val address: String, val plugins: List<String> = emptyList()) {
    val all get() = plugins.any { it.equals("all", true) }
    val question get() = when (gives) {
        Gives.Party -> tr("Join this watch party?")
        Gives.Sync -> tr("Sync this device with your others?")
        Gives.Pair -> tr("Let that device sync with this one?")
        Gives.Addon -> tr("Add this Stremio add-on?")
        Gives.Nuvio -> tr("Add this Nuvio list?")
        Gives.Music -> if (plugins.isEmpty()) tr("Add this list of music sources?") else tr("Add {1} to Music?", plugins.joinToString(", "))
        Gives.List -> if (all) tr("Install everything in this list?") else if (plugins.isEmpty()) tr("Add this list?") else tr("Install {1}?", plugins.joinToString(", "))
    }
    val yes get() = if (gives == Gives.Party || gives == Gives.Sync) tr("Join") else if (gives == Gives.Pair) tr("Add") else if (plugins.isEmpty()) tr("Add it") else tr("Install")
}

private fun plain(x: String): String {
    val out = ArrayList<Byte>(); var i = 0
    while (i < x.length) {
        val c = x[i]
        val hex = if (c == '%' && i + 2 < x.length) x.substring(i + 1, i + 3).toIntOrNull(16) else null
        if (hex != null) { out += hex.toByte(); i += 3 } else { out += (if (c == '+') " " else c.toString()).encodeToByteArray().toList(); i++ }
    }
    return out.toByteArray().decodeToString()
}

/**
 * cinexdr://repo?url=…, cinexdr://install?repo=…&plugin=A,B (or all), cinexdr://addon?url=…, cinexdr://nuvio?url=…,
 * cinexdr://music?url=…&source=A,B (a list of music sources, and those to turn on: by id or name, or all),
 * cinexdr://sync?code=123456 (a code a device that syncs shows, for this one to join with), cinexdr://pair?pin=123456 (a device asking to be let in),
 * and the links of others: cloudstreamrepo://, https://cs.repo/, stremio://, nuvio://. Null for anything else.
 */
fun parseLink(raw: String): Link? {
    val t = raw.trim()
    val scheme = t.substringBefore("://", "").lowercase()
    when {
        scheme == "cloudstreamrepo" || Regex("^https?://cs\\.repo/.+", RegexOption.IGNORE_CASE).matches(t) -> return if (listAddresses(t).isEmpty()) null else Link(Gives.List, t)
        // Mihon's and Tachiyomi's links to a list of manga extensions.
        scheme in listOf("mihon", "tachiyomi", "aniyomi", "animetail", "anikku") && t.contains("add-repo", true) -> return listAddresses(t).firstOrNull()?.let { Link(Gives.List, it) }
        scheme == "stremio" -> return Link(Gives.Addon, t)
        scheme == "nuvio" -> return Link(Gives.Nuvio, t)
        "/p#" in t && (t.startsWith(PARTY_SERVER) || t.startsWith(OLD_PARTY_SERVER)) || t.startsWith("$ASSISTANT/party/") -> return partyCode(t)?.let { Link(Gives.Party, it) }
        scheme != "cinexdr" -> return null
    }
    val rest = t.substringAfter("://")
    val what = rest.substringBefore('?').trim('/').lowercase()
    val values = rest.substringAfter('?', "").split('&').filter { '=' in it }.associate { it.substringBefore('=').lowercase() to plain(it.substringAfter('=')).trim() }
    if (what == "party") return partyCode(values["code"])?.let { Link(Gives.Party, it) }
    if (what == "sync" || what == "pair") return (values["code"] ?: values["pin"])?.filter { it.isDigit() }?.takeIf { it.length == 6 }?.let { Link(if (what == "sync") Gives.Sync else Gives.Pair, it) }
    val address = (values["url"] ?: values["repo"])?.takeIf { it.isNotEmpty() } ?: return null
    // Only what can be a list's place: an address or a short code.
    if (Regex("\\s").containsMatchIn(address) || Regex("^(?!https?:|cloudstreamrepo:|stremio:|nuvio:)[a-z][a-z0-9+.-]*:(?!\\d)", RegexOption.IGNORE_CASE).containsMatchIn(address)) return null
    return when (what) {
        "repo", "list" -> Link(Gives.List, address)
        "install" -> Link(Gives.List, address, (values["plugin"] ?: values["plugins"]).orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(40))
        "addon" -> Link(Gives.Addon, address)
        "nuvio" -> Link(Gives.Nuvio, address)
        "music" -> Link(Gives.Music, address, (values["source"] ?: values["sources"]).orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(40))
        else -> null
    }
}

private fun letters(x: String) = x.lowercase().filter { it.isLetterOrDigit() }
/** The extensions a link names, by their file's name or the one shown. */
fun named(plugins: List<PluginInfo>, link: Link): List<PluginInfo> =
    if (link.all) plugins.filter { it.status != 0 } else link.plugins.mapNotNull { n -> plugins.firstOrNull { it.internalName.equals(n, true) } ?: plugins.firstOrNull { letters(it.name) == letters(n) && letters(n).isNotEmpty() } }.distinctBy { it.internalName }

private val tipPlace = Regex("(?:https?://)?(?:www\\.)?((?:buymeacoffee\\.com|ko-fi\\.com|patreon\\.com|paypal\\.me|buymeacoff\\.ee|saweria\\.co|trakteer\\.id|github\\.com/sponsors)/[A-Za-z0-9_.-]{2,40})")
/** A person's page for tips named in [text], as an address; null where there is none. */
fun tipLink(text: String): String? = tipPlace.findAll(text).map { it.groupValues[1].trimEnd('.', '-') }.firstOrNull { it.substringAfterLast('/').lowercase() !in setOf("www", "api", "widget", "button", "assets", "buttons", "js", "img", "posts", "join", "oauth2") }?.let { "https://$it" }
