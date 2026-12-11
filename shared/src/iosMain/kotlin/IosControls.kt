@file:OptIn(ExperimentalForeignApi::class)
package com.cinexdr

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.setActive
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSURL
import platform.Foundation.dataWithContentsOfURL
import platform.Foundation.timeIntervalSince1970
import platform.MediaPlayer.*
import platform.UIKit.UIImage
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_global_queue
import platform.darwin.dispatch_get_main_queue
import platform.posix.usleep

actual fun sleepMs(ms: Long) { usleep((ms * 1000).toUInt()) }
actual fun nowMs(): Long = (NSDate().timeIntervalSince1970 * 1000).toLong()

/**
 * An iPhone's Now Playing (lock screen, Control Centre, headphones, CarPlay's buttons): the audio session is for
 * playback, so music goes on with the app left; MPNowPlayingInfoCenter is told what plays, with the album's picture,
 * and MPRemoteCommandCenter's commands are heard.
 */
internal class IosControls : SystemControls {
    override var onRemote: ((Remote) -> Unit)? = null
    private var art: Pair<String, MPMediaItemArtwork?>? = null
    private var last: NowPlaying? = null

    init {
        runCatching { AVAudioSession.sharedInstance().setCategory(AVAudioSessionCategoryPlayback, null); AVAudioSession.sharedInstance().setActive(true, null) }
        val c = MPRemoteCommandCenter.sharedCommandCenter()
        fun on(cmd: MPRemoteCommand, r: (MPRemoteCommandEvent?) -> Remote?) { cmd.enabled = true; cmd.addTargetWithHandler { e -> r(e)?.let { x -> onRemote?.invoke(x) }; MPRemoteCommandHandlerStatusSuccess } }
        on(c.playCommand) { Remote.Play }; on(c.pauseCommand) { Remote.Pause }; on(c.togglePlayPauseCommand) { Remote.Toggle }
        on(c.nextTrackCommand) { Remote.Next }; on(c.previousTrackCommand) { Remote.Previous }; on(c.stopCommand) { Remote.Stop }
        on(c.changePlaybackPositionCommand) { e -> (e as? MPChangePlaybackPositionCommandEvent)?.let { Remote.SeekTo((it.positionTime * 1000).toLong()) } }
    }

    override fun show(n: NowPlaying?) {
        last = n
        dispatch_async(dispatch_get_main_queue()) { put(n) }
        val url = n?.art ?: return
        if (art?.first == url) return
        art = url to null
        dispatch_async(dispatch_get_global_queue(0, 0u)) {
            val image = NSURL.URLWithString(url)?.let { NSData.dataWithContentsOfURL(it) }?.let { UIImage(data = it) } ?: return@dispatch_async
            val size = image.size.useContents { platform.CoreGraphics.CGSizeMake(width, height) }
            dispatch_async(dispatch_get_main_queue()) { if (art?.first == url) { art = url to MPMediaItemArtwork(boundsSize = size, requestHandler = { _ -> image }); put(last) } }
        }
    }

    private fun put(n: NowPlaying?) {
        val center = MPNowPlayingInfoCenter.defaultCenter()
        if (n == null) { center.nowPlayingInfo = null; return }
        val info = mutableMapOf<Any?, Any?>(MPMediaItemPropertyTitle to n.title, MPNowPlayingInfoPropertyElapsedPlaybackTime to n.positionMs / 1000.0,
            MPNowPlayingInfoPropertyPlaybackRate to if (n.playing) 1.0 else 0.0, MPNowPlayingInfoPropertyIsLiveStream to n.live)
        n.artist?.let { info[MPMediaItemPropertyArtist] = it }; n.album?.let { info[MPMediaItemPropertyAlbumTitle] = it }
        if (!n.live && n.durationMs > 0) info[MPMediaItemPropertyPlaybackDuration] = n.durationMs / 1000.0
        art?.takeIf { it.first == n.art }?.second?.let { info[MPMediaItemPropertyArtwork] = it }
        center.nowPlayingInfo = info
        val c = MPRemoteCommandCenter.sharedCommandCenter()
        c.nextTrackCommand.enabled = n.hasNext; c.previousTrackCommand.enabled = n.hasPrevious; c.changePlaybackPositionCommand.enabled = !n.live
    }
}
