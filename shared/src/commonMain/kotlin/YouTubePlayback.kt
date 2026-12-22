package com.cinexdr

/** Direct YouTube files have one fixed height. Start conservatively on cellular. */
internal fun Prefs.youtubeLimit(mobile: Boolean): Int =
    if (!ytAuto) ytQuality else if (mobile) 480 else 720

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

internal enum class WatchSwipe { None, ToggleFull, Minimize }

internal fun watchSwipe(distance: Float, threshold: Float, fullscreen: Boolean, canMinimize: Boolean) = when {
    distance <= -threshold && !fullscreen -> WatchSwipe.ToggleFull
    distance >= threshold && fullscreen -> WatchSwipe.ToggleFull
    distance >= threshold && canMinimize -> WatchSwipe.Minimize
    else -> WatchSwipe.None
}

/** What a swipe up or down sets, full screen: the left third and the right third as chosen in Settings, Player; the middle is the page's own. */
internal fun sideSwipe(x: Float, width: Int, left: Swipe, right: Swipe): Swipe = when {
    x < width / 3f -> left
    x > width * 2 / 3f -> right
    else -> Swipe.None
}
