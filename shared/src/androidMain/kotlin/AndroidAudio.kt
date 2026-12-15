package com.cinexdr

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.app.PendingIntent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.*
import androidx.media3.common.Player as Media3Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken

/**
 * Music on Android: its own ExoPlayer, in a media session of a foreground service (MusicService), so it goes on with the
 * app out of sight and shows in the notification, on the lock screen, to headphones' buttons, a watch and a car. Two
 * songs are in the player at once, so one follows the other without a gap. Next and Previous pressed there come to the
 * app's queue. The player is only touched on the main thread; what it says is read there a few times a second.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class AndroidAudio(private val context: Context) : AudioOut {
    override var events: AudioEvents? = null
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var pos = 0L; @Volatile private var dur = 0L; @Volatile private var going = false; @Volatile private var waiting = false
    private var live = false
    private var controller: Any? = null

    private val monitor = PlaybackMonitor("music")
    private val exo: ExoPlayer by lazy {
        val http = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(okhttp3.OkHttpClient())
        // Each file asked with the headers its source gave (YouTube's want the name of the app it was given to).
        val asked = androidx.media3.datasource.ResolvingDataSource.Factory(androidx.media3.datasource.DefaultDataSource.Factory(context, GoogleVideoChunks.Factory(http))) { spec ->
            val u = spec.uri.toString()
            val h = headers[u] ?: youTubeStreamHeaders(u)
            // OkHttpDataSource appends its factory user agent even when a stream supplies one.
            val hasAgent = h.keys.any { it.equals("User-Agent", true) } ||
                spec.httpRequestHeaders.keys.any { it.equals("User-Agent", true) }
            spec.withAdditionalHeaders(if (hasAgent) h else h + ("User-Agent" to "CineXDR/$APP_VERSION"))
        }
        // The sound it decodes goes on, copied, to the hologram's spectrum (no microphone: it is the player's own).
        val renderers = object : androidx.media3.exoplayer.DefaultRenderersFactory(context) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): androidx.media3.exoplayer.audio.AudioSink? =
                androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(androidx.media3.exoplayer.audio.TeeAudioProcessor(SpectrumTee)))
                    .build()
        }
        ExoPlayer.Builder(context, renderers).setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(asked))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true).setWakeMode(C.WAKE_MODE_NETWORK).build().apply {
                addListener(monitor)
                addListener(object : Media3Player.Listener {
                    override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                        if (reason == Media3Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && currentMediaItemIndex > 0) { removeMediaItems(0, currentMediaItemIndex); events?.followed() }
                    }
                    override fun onPlaybackStateChanged(state: Int) { if (state == Media3Player.STATE_ENDED) events?.ended() }
                    override fun onPlayerError(error: PlaybackException) {
                        android.util.Log.w("CineXDR-YT", "music player ${error.errorCodeName}")
                        events?.failed(null)
                    }
                })
            }
    }

    /** What the session shows and is pressed: Next and Previous are the app's queue's. */
    internal val shown: Media3Player by lazy {
        object : ForwardingPlayer(exo) {
            override fun getAvailableCommands(): Media3Player.Commands = super.getAvailableCommands().buildUpon().addAll(Media3Player.COMMAND_SEEK_TO_NEXT, Media3Player.COMMAND_SEEK_TO_PREVIOUS, Media3Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Media3Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM).build()
            override fun isCommandAvailable(command: Int) = command in listOf(Media3Player.COMMAND_SEEK_TO_NEXT, Media3Player.COMMAND_SEEK_TO_PREVIOUS, Media3Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Media3Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM) || super.isCommandAvailable(command)
            override fun seekToNext() { events?.remote(Remote.Next) }
            override fun seekToNextMediaItem() { events?.remote(Remote.Next) }
            override fun seekToPrevious() { events?.remote(Remote.Previous) }
            override fun seekToPreviousMediaItem() { events?.remote(Remote.Previous) }
            override fun stop() { events?.remote(Remote.Stop) }
        }
    }

    init { MusicService.audio = this; tick() }

    private fun tick() {
        main.postDelayed({
            if (MusicService.audio === this) {
                runCatching { pos = exo.currentPosition; dur = exo.duration.takeIf { it != C.TIME_UNSET } ?: 0; going = exo.isPlaying; waiting = exo.playbackState == Media3Player.STATE_BUFFERING || exo.playWhenReady && exo.playbackState == Media3Player.STATE_IDLE }
                if (waiting || going) {
                    val host = exo.currentMediaItem?.localConfiguration?.uri?.host
                    monitor.poll(exo, !live && host?.endsWith(".googlevideo.com") == true)
                }
                tick()
            }
        }, 250)
    }

    private val headers = java.util.concurrent.ConcurrentHashMap<String, Map<String, String>>()
    private fun item(s: MusicStream, n: NowPlaying?) = also { if (s.headers.isNotEmpty()) { if (headers.size > 100) headers.clear(); headers[s.url] = s.headers } }.let { MediaItem.Builder() }.setUri(Uri.parse(s.url)).setMediaMetadata(MediaMetadata.Builder().apply {
        n?.let { setTitle(it.title); setArtist(it.artist); setAlbumTitle(it.album); it.art?.let { a -> setArtworkUri(Uri.parse(a)) }; setIsPlayable(true) }
    }.build()).build()

    /** The service started, by a controller of the session: Media3 keeps it in the foreground while music plays. */
    private fun connect() {
        if (controller != null) return
        controller = runCatching { MediaController.Builder(context, SessionToken(context, ComponentName(context, MusicService::class.java))).buildAsync() }.getOrNull()
    }

    override fun open(s: MusicStream, startMs: Long, live: Boolean, about: NowPlaying) = main.post {
        this.live = live; connect()
        exo.setMediaItem(item(s, about), if (live) 0 else startMs)
        exo.prepare(); exo.play()
        waiting = true; going = false
    }.let {}

    override fun follow(s: MusicStream?, about: NowPlaying?) = main.post {
        val at = exo.currentMediaItemIndex
        if (exo.mediaItemCount > at + 1) exo.removeMediaItems(at + 1, exo.mediaItemCount)
        if (s != null && !live) exo.addMediaItem(item(s, about))
    }.let {}

    override fun play() = main.post { exo.play() }.let {}
    override fun pause() = main.post { exo.pause() }.let {}
    override fun seek(ms: Long) = main.post { if (!live) exo.seekTo(ms) }.let {}
    override fun stop() = main.post { exo.stop(); exo.clearMediaItems() }.let {}
    override val positionMs get() = pos
    override val durationMs get() = dur
    override val playing get() = going
    override val buffering get() = waiting
    /** The session shows what the player has: each song's name, artist and picture went with it. */
    override fun show(n: NowPlaying?) {}
    override fun volume(v: Float) = main.post { exo.volume = v }.let {}
}

/** Where the music plays from while the app is out of sight: its notification, lock screen and buttons are Media3's. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class MusicService : MediaSessionService() {
    companion object { var audio: AndroidAudio? = null }
    private var session: MediaSession? = null
    override fun onCreate() {
        super.onCreate()
        val player = audio?.shown ?: return
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let { PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        session = MediaSession.Builder(this, player).apply { open?.let { setSessionActivity(it) } }.build()
    }
    override fun onGetSession(info: MediaSession.ControllerInfo) = session
    /** The app swiped away: music that isn't playing goes with it. */
    override fun onTaskRemoved(rootIntent: Intent?) { if (session?.player?.playWhenReady != true) stopSelf() }
    override fun onDestroy() { session?.release(); session = null; super.onDestroy() }
}

/** Each buffer the music player decodes, folded to mono for [AudioSpectrum]. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private object SpectrumTee : androidx.media3.exoplayer.audio.TeeAudioProcessor.AudioBufferSink {
    private var channels = 2
    private var encoding = C.ENCODING_PCM_16BIT
    private var mono = FloatArray(4096)

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        channels = channelCount.coerceAtLeast(1); this.encoding = encoding
        AudioSpectrum.reset(sampleRateHz)
    }

    override fun handleBuffer(buffer: java.nio.ByteBuffer) {
        runCatching {
            val b = buffer.duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val bytes = when (encoding) { C.ENCODING_PCM_FLOAT, C.ENCODING_PCM_32BIT -> 4; C.ENCODING_PCM_24BIT -> 3; C.ENCODING_PCM_8BIT -> 1; else -> 2 }
            val frame = bytes * channels
            val frames = (b.limit() - b.position()) / frame
            if (frames <= 0) return
            if (mono.size < frames) mono = FloatArray(frames)
            var pos = b.position()
            for (f in 0 until frames) {
                var sum = 0f
                for (ch in 0 until channels) {
                    val p = pos + ch * bytes
                    sum += when (encoding) {
                        C.ENCODING_PCM_FLOAT -> b.getFloat(p)
                        C.ENCODING_PCM_32BIT -> b.getInt(p) / 2147483648f
                        C.ENCODING_PCM_24BIT -> ((b.get(p).toInt() and 0xff) or ((b.get(p + 1).toInt() and 0xff) shl 8) or (b.get(p + 2).toInt() shl 16)) / 8388608f
                        C.ENCODING_PCM_8BIT -> ((b.get(p).toInt() and 0xff) - 128) / 128f
                        else -> b.getShort(p) / 32768f
                    }
                }
                mono[f] = sum / channels
                pos += frame
            }
            AudioSpectrum.feed(mono, frames)
        }
    }
}
