package com.cinexdr

/** Find a complete top-level SIDX after the initialization boxes in a bounded MP4 prefix. */
internal fun sidxRange(bytes: ByteArray): IntRange? {
    var offset = 0
    var initialized = false
    while (bytes.size - offset >= 8) {
        var size = 0
        for (i in offset until offset + 4) size = (size shl 8) or (bytes[i].toInt() and 255)
        if (size !in 8..(bytes.size - offset)) return null
        when (bytes.decodeToString(offset + 4, offset + 8)) {
            "moov" -> initialized = true
            "sidx" -> return if (initialized && size >= 32) offset until offset + size else null
            "mdat", "moof" -> return null
        }
        offset += size
    }
    return null
}

internal fun dashTrack(file: YouTubeFile, kind: String, index: IntRange): String? {
    val mime = file.mime ?: return null
    if (mime.substringBefore(';') != "$kind/mp4") return null
    val codec = Regex("""codecs="([A-Za-z0-9.-]+)"""").find(mime)?.groupValues?.get(1) ?: return null
    val url = file.url.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    val bandwidth = if (kind == "video") 2000000 else 128000
    return """<AdaptationSet contentType="$kind" mimeType="$kind/mp4">
        <Representation id="$kind" codecs="$codec" bandwidth="$bandwidth">
        <BaseURL>$url</BaseURL>
        <SegmentBase indexRange="${index.first}-${index.last}"><Initialization range="0-${index.first - 1}"/></SegmentBase>
        </Representation></AdaptationSet>"""
}
