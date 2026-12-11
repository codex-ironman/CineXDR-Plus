package com.cinexdr

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

class HangWatchTest {
    /** A window held for 8 s is written down, with the window's thread first; Logs shows it. */
    @Test fun written() {
        if (java.awt.GraphicsEnvironment.isHeadless()) return
        System.setProperty("streamlah.watchWindow", "1")
        val dir = File(System.getProperty("java.io.tmpdir"), "sl-hang-" + System.nanoTime()).apply { mkdirs() }
        val p = DesktopPlatform(dir, File(dir, "jars"), CoroutineScope(Dispatchers.Default))
        java.awt.EventQueue.invokeAndWait { Thread.sleep(8500) }
        Thread.sleep(500)
        val lines = runBlocking { p.logs() }
        assertTrue(lines.firstOrNull().orEmpty().contains("didn't answer"), lines.take(3).toString())
        assertTrue(lines.any { "HangWatchTest" in it }, "the held thread's own place is in it")
        dir.deleteRecursively()
    }
}
