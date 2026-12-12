package com.cinexdr

internal data class YouTubeSession(val visitor: String?, val user: String?, val page: String?, val index: String) {
    companion object {
        fun parse(html: String): YouTubeSession {
            fun field(name: String) = Regex(""""$name"\s*:\s*"?([A-Za-z0-9_%=.|-]+)""")
                .find(html)?.groupValues?.get(1)
            val ids = field("DATASYNC_ID")?.split("||", limit = 2).orEmpty()
            val user = ids.lastOrNull()?.ifEmpty { ids.first() }?.takeIf { it.all(Char::isDigit) }
            val page = ids.firstOrNull()?.takeIf { user != null && it != user && it.isNotEmpty() && it.all(Char::isDigit) }
            return YouTubeSession(field("VISITOR_DATA"), user, page, field("SESSION_INDEX")?.toIntOrNull()?.toString() ?: "0")
        }
    }
}

internal fun youtubeSignature(t: Long, secret: String, origin: String, user: String?): String {
    val input = (user?.let { "$it " } ?: "") + "$t $secret $origin"
    return "${t}_" + sha1Hex(input) + if (user == null) "" else "_u"
}
