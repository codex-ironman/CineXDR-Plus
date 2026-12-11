package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File
import kotlin.test.Test

/** LOOKS=<dir>: the torrent's card over a playing video, as a phone, a computer and a television show it, in English and Tamil. */
@OptIn(ExperimentalTestApi::class)
class TorrentCardLooks {
    private fun o(t: String) = Json.parseToJsonElement(t) as JsonObject
    private val stats = statsOf(
        o("""{"stat":3,"download_speed":5290000,"connected_seeders":22,"active_peers":25,"loaded_size":77000000}"""),
        o("""{"Readers":[{"Start":0,"End":9,"Reader":0}],"Pieces":{${(0..6).joinToString(",") { "\"$it\":{\"Completed\":true}" }}}}"""), 2_956_400_000,
    )

    @Test fun looks() {
        val dir = System.getenv("LOOKS") ?: return
        for (lang in listOf("en", "ta")) {
            kotlinx.coroutines.runBlocking { Lang.use(lang) }
            for (small in listOf(false, true)) {
                val end = if (small) "-small" else ""
                shot(dir, "torrent-phone-$lang$end", 844.dp, 390.dp, Seen.Phone, small)
                shot(dir, "torrent-desk-$lang$end", 1088.dp, 680.dp, Seen.Desk, small)
                shot(dir, "torrent-tv-$lang$end", 960.dp, 540.dp, Seen.Tv, small)
            }
        }
        Lang.words = emptyMap()
    }

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob())
    private val store by lazy { Store(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), scope) }
    private fun shot(dir: String, name: String, w: Dp, h: Dp, seen: Seen, small: Boolean) = runComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalStore provides store, LocalDensity provides Density(2f), LocalType provides rememberType(seen == Seen.Tv)) {
                // A dim scene stands for the video.
                Box(Modifier.size(w, h).background(Brush.linearGradient(listOf(Color(0xFF3B4A5C), Color(0xFF1B2230), Color(0xFF5A4636))))) {
                    val at = if (seen == Seen.Tv) Modifier.align(Alignment.TopEnd).padding(top = 32.dp, end = 40.dp) else Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 70.dp)
                    TorrentCard(stats, false, seen, small, at)
                    // The key that shows and hides it, lit while it is up.
                    Row(Modifier.align(if (seen == Seen.Tv) Alignment.BottomStart else Alignment.BottomEnd).padding(24.dp)) {
                        KeyPill { PlayerKey(Icons.info, tr("Torrent details"), 40, Ink.pandan) {}; PlayerKey(Icons.options, "", 40) {}; PlayerKey(Icons.speed, "", 40) {} }
                    }
                }
            }
        }
        waitForIdle()
        File(dir).mkdirs()
        File(dir, "$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes)
    }
}
