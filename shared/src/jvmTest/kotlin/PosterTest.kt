package com.cinexdr

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import java.io.File
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class PosterTest {
    /** A window that grows: the picture fills its card all the while, rather than smearing its edge. */
    @Test fun grows() = runComposeUiTest {
        val f = File.createTempFile("poster", ".png")
        java.awt.image.BufferedImage(200, 300, 1).also { for (x in 0 until 200) for (y in 0 until 300) it.setRGB(x, y, if (x < 100) 0xFF0000 else 0x0000FF) }.let { javax.imageio.ImageIO.write(it, "png", f) }
        coil3.SingletonImageLoader.setUnsafe(coil3.ImageLoader.Builder(coil3.PlatformContext.INSTANCE).build())
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val store = Store(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), scope)
        var k by mutableFloatStateOf(1f)
        mainClock.autoAdvance = false
        setContent { CompositionLocalProvider(LocalStore provides store, LocalType provides rememberType(), LocalDensity provides Density(k)) { Box(Modifier.size(400.dp)) { Poster(Title("a", "u", "s", f.toURI().toString()), 200.dp, 300.dp) } } }
        fun at(x: Double, y: Double) = onRoot().captureToImage().toAwtImage().getRGB((200 * k * x).toInt(), (300 * k * y).toInt()) and 0xFFFFFF
        fun rest(ms: Int) { val e = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < e) { mainClock.advanceTimeByFrame(); Thread.sleep(8) } }
        fun right(n: String) { assertEquals(0xFF0000, at(.44, .5), n); assertEquals(0x0000FF, at(.56, .5), n); assertEquals(0xFF0000, at(.44, .95), n) }
        rest(1500); right("first")
        k = 1.5f; repeat(3) { mainClock.advanceTimeByFrame() }; right("as it grows"); rest(1500); right("grown")
        k = .8f; repeat(3) { mainClock.advanceTimeByFrame() }; right("as it shrinks"); rest(1500); right("shrunk")
    }
}
