package com.cinexdr

/** Direct YouTube files have one fixed height. Start conservatively on cellular. */
internal fun Prefs.youtubeLimit(mobile: Boolean): Int =
    if (!ytAuto) ytQuality else if (mobile) 720 else 1080

internal fun lowerYouTubeQuality(links: List<Stream>, at: Int): Int? {
    val current = links.getOrNull(at)?.takeIf { it.type == "VIDEO" } ?: return null
    return links.indices.filter { links[it].type == "VIDEO" && links[it].quality in 240 until current.quality }
        .maxByOrNull { links[it].quality }
}

internal fun seekTarget(x: Float, width: Int, duration: Long): Long =
    if (width <= 0 || duration <= 0) 0 else ((x.toDouble() / width).coerceIn(0.0, 1.0) * duration).toLong()

internal fun canPipOnBack(supported: Boolean, floating: Boolean, ended: Boolean, blocked: Boolean) =
    supported && !floating && !ended && !blocked

// A replacement stream may fail before rendering anything and report zero.
internal fun youtubeResumeAt(showing: Boolean, position: Long, requested: Long): Long =
    (if (showing) position else requested).coerceAtLeast(0L)
