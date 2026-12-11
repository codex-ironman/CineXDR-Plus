@file:OptIn(ExperimentalForeignApi::class)
package com.cinexdr

import kotlinx.cinterop.*
import platform.AVFoundation.AVSampleBufferDisplayLayer
import platform.AVKit.*
import platform.CoreMedia.*
import platform.Foundation.NSError
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationState
import platform.darwin.NSObject

/** The small window over other apps, as the system has it. */
internal class Pip(private val layer: AVSampleBufferDisplayLayer, private val player: () -> Player?, private val onFloat: (Boolean) -> Unit) {
    private var floats: Floats? = null
    private val clock: CMTimebaseRef? = memScoped { val t = alloc<CMTimebaseRefVar>(); CMTimebaseCreateWithSourceClock(null, CMClockGetHostTimeClock(), t.ptr); t.value }
    private fun at(ms: Long) = CMTimeMake(ms, 1000)

    private val plays = object : NSObject(), AVPictureInPictureSampleBufferPlaybackDelegateProtocol {
        @ObjCSignatureOverride override fun pictureInPictureController(pictureInPictureController: AVPictureInPictureController, setPlaying: Boolean) { val f = floats ?: return; if (f.mine && f.going != setPlaying) f.onToggle() }
        override fun pictureInPictureControllerTimeRangeForPlayback(pictureInPictureController: AVPictureInPictureController): CValue<CMTimeRange> = CMTimeRangeMake(at(0), at((player()?.durationMs ?: 0).coerceAtLeast(1000)))
        override fun pictureInPictureControllerIsPlaybackPaused(pictureInPictureController: AVPictureInPictureController) = floats?.going != true
        @ObjCSignatureOverride override fun pictureInPictureController(pictureInPictureController: AVPictureInPictureController, didTransitionToRenderSize: CValue<CMVideoDimensions>) {}
        override fun pictureInPictureController(pictureInPictureController: AVPictureInPictureController, skipByInterval: CValue<CMTime>, completionHandler: () -> Unit) { floats?.takeIf { it.mine }?.onStep(if (CMTimeGetSeconds(skipByInterval) < 0) -1 else 1); completionHandler() }
    }
    private val told = object : NSObject(), AVPictureInPictureControllerDelegateProtocol {
        override fun pictureInPictureControllerWillStartPictureInPicture(pictureInPictureController: AVPictureInPictureController) = onFloat(true)
        override fun pictureInPictureController(pictureInPictureController: AVPictureInPictureController, failedToStartPictureInPictureWithError: NSError) = onFloat(false)
        override fun pictureInPictureControllerDidStopPictureInPicture(pictureInPictureController: AVPictureInPictureController) {
            onFloat(false)
            // Closed rather than opened again: nothing goes on unseen.
            if (UIApplication.sharedApplication.applicationState == UIApplicationState.UIApplicationStateBackground) player()?.pause()
        }
        override fun pictureInPictureController(pictureInPictureController: AVPictureInPictureController, restoreUserInterfaceForPictureInPictureStopWithCompletionHandler: (Boolean) -> Unit) = restoreUserInterfaceForPictureInPictureStopWithCompletionHandler(true)
    }
    private val window = AVPictureInPictureController(AVPictureInPictureControllerContentSource.create(sampleBufferDisplayLayer = layer, playbackDelegate = plays)).apply { delegate = told }

    // Back in the app, it goes back into it.
    private val back = platform.Foundation.NSNotificationCenter.defaultCenter.addObserverForName(platform.UIKit.UIApplicationDidBecomeActiveNotification, null, null) { if (window.pictureInPictureActive) window.stopPictureInPicture() }
    init { layer.controlTimebase = clock }
    fun tell(f: Floats?) {
        floats = f
        window.canStartPictureInPictureAutomaticallyFromInline = f?.auto == true
        window.requiresLinearPlayback = f?.mine == false
        tick(); window.invalidatePlaybackState()
    }
    /** Its line of time goes by this clock. */
    fun tick() { clock?.let { CMTimebaseSetTime(it, at(player()?.liveMs ?: 0)); CMTimebaseSetRate(it, if (floats?.going == true) (player()?.speed ?: 1f).toDouble() else 0.0) } }
    fun start() = window.startPictureInPicture()
    fun end() { platform.Foundation.NSNotificationCenter.defaultCenter.removeObserver(back); floats = null; window.canStartPictureInPictureAutomaticallyFromInline = false; if (window.pictureInPictureActive) window.stopPictureInPicture() }
}
