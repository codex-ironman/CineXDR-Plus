@file:OptIn(ExperimentalForeignApi::class)
package com.cinexdr

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionPortAirPlay
import platform.AVFAudio.AVAudioSessionPortDescription
import platform.AVFAudio.currentRoute
import platform.AVFoundation.*
import platform.AVKit.AVRoutePickerView
import platform.AVKit.AVRoutePickerViewDelegateProtocol
import platform.CoreGraphics.CGRectMake
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIButton
import platform.UIKit.UIControlEventTouchUpInside
import platform.UIKit.UIView
import platform.UIKit.UIWindow
import platform.darwin.NSObject

/** AirPlay: the system's own list of TVs (Apple TV, a TV with AirPlay) is shown; Apple's player sends the video there and the TV fetches it. */
internal class IosCaster : Caster {
    private val detector = AVRouteDetector()
    private var seen by mutableStateOf(false)
    private var watching: Job? = null
    override val targets: List<CastTarget> get() = if (seen) listOf(Caster.anywhere) else emptyList()
    override val picksItself get() = true
    override fun look(on: Boolean) {
        detector.routeDetectionEnabled = on
        watching?.cancel(); watching = null
        if (on) watching = MainScope().launch { while (true) { seen = detector.multipleRoutesDetected; delay(1500) } }
    }
    override fun player(target: CastTarget): CastPlayer = AirPlayer(target)
}

/** Apple's player, set to play on the AirPlay TV the person chooses; nothing plays here meanwhile. */
internal class AirPlayer(override val target: CastTarget) : CastPlayer {
    private val av = AVPlayer().apply { allowsExternalPlayback = true; usesExternalPlaybackWhileExternalScreenIsActive = true }
    private val scope = MainScope()
    private var picker: AVRoutePickerView? = null
    private var chosen = false
    private var away = 0
    override var about: CastAbout? = null
    override var lost by mutableStateOf(false); private set
    override var dismissed by mutableStateOf(false); private set
    override var failure by mutableStateOf<Failure?>(null); private set
    override var positionMs by mutableLongStateOf(0L); private set
    override var durationMs by mutableLongStateOf(0L); private set
    override var bufferedMs by mutableLongStateOf(0L); private set
    override var playing by mutableStateOf(false); private set
    override var buffering by mutableStateOf(true); private set
    override var ended by mutableStateOf(false); private set
    override var showing by mutableStateOf(false); private set
    override var name by mutableStateOf(""); private set
    private var wants = true
    override val going get() = wants
    override val height get() = 0
    override val subtitleTracks get() = emptyList<Track>()
    override val deadSubtitles get() = emptySet<String>()
    override val audioTracks get() = emptyList<Track>()
    override val heights get() = emptyList<Int>()
    override val chosenHeight get() = 0
    override val speed get() = av.rate.takeIf { it > 0f } ?: 1f

    private val told = object : NSObject(), AVRoutePickerViewDelegateProtocol {
        override fun routePickerViewDidEndPresentingRoutes(routePickerView: AVRoutePickerView) {
            // Chosen or not: the system's route says soon whether a TV was picked (the player itself goes to the TV only once the
            // source has loaded, which can take long). A moment for it to change; none chosen, it was only closed: what played here plays on, quietly.
            scope.launch {
                repeat(6) { if (chosen || av.externalPlaybackActive || route() != null) return@launch; delay(250) }
                if (!chosen && !av.externalPlaybackActive && route() == null) dismissed = true
            }
        }
    }

    init {
        scope.launch {
            while (true) {
                val item = av.currentItem
                if (item != null) {
                    val d = CMTimeGetSeconds(item.duration); if (d.isFinite() && d > 0) durationMs = (d * 1000).toLong()
                    val at = CMTimeGetSeconds(av.currentTime()); if (at.isFinite()) positionMs = (at * 1000).toLong()
                    bufferedMs = positionMs
                    if (item.status == AVPlayerItemStatusFailed) failure = Failure.Other
                    val external = av.externalPlaybackActive
                    // The TV is chosen when the system's route goes there, before the player does: while a source loads (or the next
                    // one is tried) the player isn't on the TV yet, which isn't the TV gone.
                    val tv = route()
                    val aired = external || tv != null
                    if (aired) { chosen = true; away = 0; name = tv ?: name; if (wants && av.rate == 0f && av.timeControlStatus != AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate) av.play() }
                    else if (chosen) { if (++away >= 5) lost = true }  // The TV was let go (from Control Centre, or it went off), for two seconds.
                    else if (av.rate != 0f) av.pause()  // Not on the TV yet: nothing plays on the phone.
                    playing = external && av.timeControlStatus == AVPlayerTimeControlStatusPlaying
                    buffering = !external || av.timeControlStatus == AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate
                    if (external && item.status == AVPlayerItemStatusReadyToPlay) showing = true
                    if (durationMs > 0 && positionMs >= durationMs - 500 && external && av.rate == 0f && wants) ended = true
                }
                delay(400)
            }
        }
    }

    private fun route(): String? = (AVAudioSession.sharedInstance().currentRoute.outputs).firstNotNullOfOrNull { (it as? AVAudioSessionPortDescription)?.takeIf { p -> p.portType == AVAudioSessionPortAirPlay }?.portName }

    /** The system's list of TVs, opened as its own button would. */
    private fun choose() {
        val window = UIApplication.sharedApplication.keyWindow ?: (UIApplication.sharedApplication.windows.firstOrNull() as? UIWindow) ?: return
        val p = AVRoutePickerView(CGRectMake(0.0, 0.0, 1.0, 1.0)).apply { prioritizesVideoDevices = true; delegate = told; alpha = 0.01 }
        window.addSubview(p); picker = p
        p.subviews.firstNotNullOfOrNull { it as? UIButton }?.sendActionsForControlEvents(UIControlEventTouchUpInside)
    }

    override fun open(stream: Stream, subtitles: List<Subtitle>, startMs: Long, software: Boolean, maxHeight: Int, others: List<Stream>) {
        failure = null; ended = false; showing = false; wants = true
        // The TV asks for the video itself, without the site's headers (Apple's player doesn't pass them on): such a video goes through
        // this iPhone (AirRelay), which asks with them. One without goes to the TV straight.
        val relayed = if (stream.headers.isNotEmpty() && stream.url.startsWith("http")) AirRelay.video(stream.url, stream.headers) else null
        val url = if (stream.url.startsWith("file://")) NSURL.fileURLWithPath(hereNow(NSURL.URLWithString(stream.url)?.path ?: stream.url.removePrefix("file://")))
            else NSURL.URLWithString(relayed ?: stream.url) ?: run { failure = Failure.Other; return }
        val asset = AVURLAsset(uRL = url, options = if (stream.headers.isEmpty() || relayed != null) null else mapOf<Any?, Any?>("AVURLAssetHTTPHeaderFieldsKey" to stream.headers))
        val item = AVPlayerItem(asset = asset)
        av.replaceCurrentItemWithPlayerItem(item)
        if (startMs > 0) av.seekToTime(CMTimeMakeWithSeconds(startMs / 1000.0, 1000))
        positionMs = startMs
        if (!chosen && picker == null) choose()
    }

    override fun selectSubtitle(id: String?) {}
    override fun selectAudio(id: String) {}
    override fun selectHeight(height: Int) {}
    override fun changeSpeed(to: Float) { if (av.rate != 0f) av.rate = to }
    override fun delaySubtitles(ms: Long) {}
    override fun look(prefs: Prefs) {}
    override fun toggle() { if (wants) pause() else { wants = true; av.play() } }
    override fun pause() { wants = false; av.pause(); playing = false }
    override fun seekTo(ms: Long) { ended = false; positionMs = ms; av.seekToTime(CMTimeMakeWithSeconds(ms / 1000.0, 1000)) }
    override fun mute(on: Boolean) { av.muted = on }
    override fun release() {
        av.pause(); av.replaceCurrentItemWithPlayerItem(null)
        (picker as UIView?)?.removeFromSuperview(); picker = null
        AirRelay.close()
        scope.coroutineContext[Job]?.cancel()
    }
}
