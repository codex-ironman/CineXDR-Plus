package com.cinexdr

import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player as MediaPlayer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Some devices fill logcat with surface events. Keep a short process-local history without media URLs or titles. */
internal object PlaybackHistory {
    private val lines = ArrayDeque<String>()
    private val clock = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    @Synchronized fun add(event: String) {
        if (lines.size >= 120) lines.removeFirst()
        lines.addLast("${clock.format(Date())} I CineXDR-YT: $event")
    }
    @Synchronized fun snapshot() = lines.toList()
}

internal class PlaybackMonitor(private val kind: String) : MediaPlayer.Listener {
    private val stall = PlaybackStall()
    private var reason = ""
    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        stall.reset()
    }
    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        this.reason = when (reason) {
            MediaPlayer.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST -> "app-or-user"
            MediaPlayer.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> "audio-focus-loss"
            MediaPlayer.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> "audio-output-disconnected"
            MediaPlayer.PLAY_WHEN_READY_CHANGE_REASON_REMOTE -> "remote"
            else -> "reason-$reason"
        }
    }
    override fun onPlayerError(error: PlaybackException) {
        PlaybackHistory.add("$kind error=${error.errorCodeName} cause=${error.cause?.javaClass?.simpleName}")
    }
    override fun onEvents(player: MediaPlayer, events: MediaPlayer.Events) {
        if (!events.containsAny(MediaPlayer.EVENT_PLAYBACK_STATE_CHANGED, MediaPlayer.EVENT_PLAY_WHEN_READY_CHANGED,
                MediaPlayer.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED, MediaPlayer.EVENT_IS_PLAYING_CHANGED)) return
        val state = when (player.playbackState) {
            MediaPlayer.STATE_BUFFERING -> "buffering"
            MediaPlayer.STATE_READY -> "ready"
            MediaPlayer.STATE_ENDED -> "ended"
            else -> "idle"
        }
        PlaybackHistory.add("$kind $state pos=${player.currentPosition}ms ahead=${player.totalBufferedDuration}ms play=${player.playWhenReady} playing=${player.isPlaying} suppression=${player.playbackSuppressionReason} $reason")
        reason = ""
    }

    fun poll(player: MediaPlayer, youtube: Boolean) {
        if (!youtube) return
        val waiting = player.playWhenReady && player.playbackState == MediaPlayer.STATE_BUFFERING &&
            player.playbackSuppressionReason == MediaPlayer.PLAYBACK_SUPPRESSION_REASON_NONE &&
            player.playerError == null && !player.isCurrentMediaItemLive && player.isCurrentMediaItemSeekable
        val position = player.currentPosition
        if (stall.retry(SystemClock.elapsedRealtime(), player.isPlaying, waiting, position, player.bufferedPosition)) {
            PlaybackHistory.add("$kind stalled for 12s, retry at ${position}ms")
            player.stop()
            player.seekTo(position)
            player.prepare()
        }
    }
}
