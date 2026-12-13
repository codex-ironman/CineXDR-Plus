package com.cinexdr

/** Only retry an interrupted track, never a slow first start. Allow one retry per item. */
internal class PlaybackStall {
    private var played = false
    private var retried = false
    private var since: Long? = null
    private var lastPosition = 0L
    private var lastBuffered = 0L

    fun reset() {
        played = false
        retried = false
        since = null
    }

    fun retry(now: Long, playing: Boolean, waitingForData: Boolean, position: Long, buffered: Long): Boolean {
        if (playing) played = true
        if (playing || !played || retried || !waitingForData) {
            since = null
            return false
        }
        if (since == null || position != lastPosition || buffered != lastBuffered) {
            since = now
            lastPosition = position
            lastBuffered = buffered
            return false
        }
        if (now - (since ?: now) < 12_000L) return false
        retried = true
        return true
    }
}
