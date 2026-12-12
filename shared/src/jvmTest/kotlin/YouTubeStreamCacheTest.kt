package com.cinexdr

import kotlinx.coroutines.*
import kotlin.test.*

class YouTubeStreamCacheTest {
    private fun streams(id: String) = Streams(listOf(Stream(id, id, 720, "VIDEO", emptyMap(), false)), emptyList())

    @Test fun pressWatchAndFullscreenShareOneRequest() = runBlocking<Unit> {
        var calls = 0
        val answer = CompletableDeferred<Streams>()
        val cache = YouTubeStreamCache(this, { 0L }) { calls++; answer.await() }
        cache.warm("v", idle = true)
        cache.warm("v")
        val watch = async(start = CoroutineStart.UNDISPATCHED) { cache.play("v") }
        val full = async(start = CoroutineStart.UNDISPATCHED) { cache.play("v") }
        cache.cancelWarm("v")
        watch.cancelAndJoin()
        answer.complete(streams("v"))
        assertEquals(streams("v"), full.await())
        assertEquals(streams("v"), cache.play("v"))
        assertEquals(1, calls)
    }

    @Test fun tappingCancelsOnlyUnrelatedSpeculation() = runBlocking<Unit> {
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        val cache = YouTubeStreamCache(this, { 0L }) { id ->
            calls += id
            if (id == "old") {
                started.complete(Unit)
                try { awaitCancellation() } finally { stopped.complete(Unit) }
            }
            streams(id)
        }
        cache.warm("old")
        withTimeout(2000) { started.await() }
        cache.warm("idle", idle = true)
        assertEquals(streams("chosen"), cache.play("chosen"))
        withTimeout(2000) { stopped.await() }
        assertEquals(listOf("old", "chosen"), calls)
    }

    @Test fun cancelThenImmediatelyOpenSameId() = runBlocking<Unit> {
        val started = CompletableDeferred<Unit>()
        var calls = 0
        val cache = YouTubeStreamCache(this, { 0L }) { id ->
            if (++calls == 1) {
                started.complete(Unit)
                awaitCancellation()
            }
            streams(id)
        }
        cache.warm("v")
        withTimeout(2000) { started.await() }
        cache.cancelWarm("v")
        assertEquals(streams("v"), cache.play("v"))
        assertEquals(2, calls)
    }

    @Test fun leavingStopsAnUnsharedLoad() = runBlocking<Unit> {
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val cache = YouTubeStreamCache(this, { 0L }) {
            started.complete(Unit)
            try { awaitCancellation() } finally { stopped.complete(Unit) }
        }
        val watch = launch { cache.play("v") }
        withTimeout(2000) { started.await() }
        watch.cancelAndJoin()
        withTimeout(2000) { stopped.await() }
    }

    @Test fun switchingNetworksDropsCachedAndSpeculativeUrls() = runBlocking<Unit> {
        var network = 1L
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val cache = YouTubeStreamCache(this, { 0L }, { network }) { id ->
            if (network == 1L && id == "next") {
                started.complete(Unit)
                try { awaitCancellation() } finally { stopped.complete(Unit) }
            }
            streams("$id-$network")
        }
        assertEquals(streams("v-1"), cache.play("v"))
        cache.warm("next")
        withTimeout(2000) { started.await() }
        network = 2L
        assertEquals(streams("next-2"), cache.play("next"))
        withTimeout(2000) { stopped.await() }
        assertEquals(streams("v-2"), cache.play("v"))
    }

    @Test fun mobileAudioChoosesOneFileAndKeepsTheLanguageMenu() {
        val files = listOf(AudioFile("Original", "1"), AudioFile("Hindi", "2"), AudioFile("Odia", "3"))
        val audio = YouTubeAudio(files)
        assertEquals(files.first(), audio.current)
        assertEquals(files.map { it.lang }, audio.tracks().map { it.label })
        val hindi = audio.tracks()[1].id
        assertEquals(true, audio.select(hindi))
        assertEquals(hindi, audio.tracks().single { it.on }.id)
        assertEquals(false, audio.select(hindi))
        assertEquals(false, audio.select("yt:42"))
        assertEquals(false, audio.select("0:1"))
        assertEquals(files[1], audio.current)
    }

    @Test fun lateWifiResponseCannotReplaceMobileUrls() = runBlocking<Unit> {
        var network = 1L
        val started = CompletableDeferred<Unit>()
        val wifiResponse = CompletableDeferred<Streams>()
        val cache = YouTubeStreamCache(this, { 0L }, { network }) {
            if (network == 1L) {
                started.complete(Unit)
                wifiResponse.await()
            } else streams("mobile")
        }
        val wifi = async { cache.play("v") }
        withTimeout(2000) { started.await() }
        network = 2L
        assertEquals(streams("mobile"), withTimeout(2000) { cache.play("v") })
        wifiResponse.complete(streams("wifi"))
        assertEquals(streams("wifi"), wifi.await())
        assertEquals(streams("mobile"), cache.play("v"))
    }

    @Test fun failedExpiredAndRefusedStreamsAreReloaded() = runBlocking<Unit> {
        var now = 0L
        var calls = 0
        val cache = YouTubeStreamCache(this, { now }) { id -> if (++calls == 1) null else streams(id) }
        assertNull(cache.play("v"))
        assertEquals(streams("v"), cache.play("v"))
        assertEquals(streams("v"), cache.play("v"))
        now = 3 * 3_600_000L
        assertEquals(streams("v"), cache.play("v"))
        cache.forget("v")
        assertEquals(streams("v"), cache.play("v"))
        assertEquals(4, calls)
    }
}
