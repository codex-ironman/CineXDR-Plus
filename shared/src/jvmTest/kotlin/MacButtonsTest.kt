package com.cinexdr

import kotlin.test.*

class MacButtonsTest {
    /** The Mac's three buttons of a window called CineXDR+ go and come back. */
    @Test fun hidden() {
        if (!System.getProperty("os.name").startsWith("Mac") || java.awt.GraphicsEnvironment.isHeadless()) return
        val f = javax.swing.JFrame("CineXDR+").apply { setSize(400, 300); isVisible = true }
        try {
            fun hiddenNow(): List<Boolean> {
                val out = java.util.concurrent.CompletableFuture<List<Boolean>>()
                val objc = com.sun.jna.NativeLibrary.getInstance("objc"); val send = objc.getFunction("objc_msgSend")
                fun sel(n: String) = objc.getFunction("sel_registerName").invokePointer(arrayOf(n))
                fun p(to: com.sun.jna.Pointer?, s: String, vararg a: Any?) = send.invokePointer(arrayOf(to, sel(s), *a))
                val job = object : com.sun.jna.Callback { fun invoke(c: com.sun.jna.Pointer?) {
                    val ws = p(p(objc.getFunction("objc_getClass").invokePointer(arrayOf("NSApplication")), "sharedApplication"), "windows")
                    val all = (0 until send.invokeLong(arrayOf(ws, sel("count")))).map { p(ws, "objectAtIndex:", it) }
                    val w = all.first { p(p(it, "title"), "UTF8String")?.getString(0) == "CineXDR+" }
                    out.complete((0..2).map { b -> send.invokeInt(arrayOf(p(w, "standardWindowButton:", b.toLong()), sel("isHidden"))) and 0xff != 0 })
                } }
                val system = com.sun.jna.NativeLibrary.getInstance("System")
                system.getFunction("dispatch_async_f").invokeVoid(arrayOf(system.getGlobalVariableAddress("_dispatch_main_q"), com.sun.jna.Pointer.NULL, job))
                return out.get(5, java.util.concurrent.TimeUnit.SECONDS)
            }
            Thread.sleep(800)
            assertEquals(listOf(false, false, false), hiddenNow())
            macButtons(false); Thread.sleep(500)
            assertEquals(listOf(true, true, true), hiddenNow())
            macButtons(true); Thread.sleep(500)
            assertEquals(listOf(false, false, false), hiddenNow())
        } finally { f.dispose() }
    }

    /** The shape the Mac keeps a window called CineXDR+ in while it is resized, and none again. */
    @Test fun shape() {
        if (!System.getProperty("os.name").startsWith("Mac") || java.awt.GraphicsEnvironment.isHeadless()) return
        val f = javax.swing.JFrame("CineXDR+").apply { setSize(400, 300); isVisible = true }
        try {
            fun now(what: String): Pair<Double, Double> {
                val out = java.util.concurrent.CompletableFuture<Pair<Double, Double>>()
                val objc = com.sun.jna.NativeLibrary.getInstance("objc"); val send = objc.getFunction("objc_msgSend")
                fun sel(n: String) = objc.getFunction("sel_registerName").invokePointer(arrayOf(n))
                fun p(to: com.sun.jna.Pointer?, s: String, vararg a: Any?) = send.invokePointer(arrayOf(to, sel(s), *a))
                val job = object : com.sun.jna.Callback { fun invoke(c: com.sun.jna.Pointer?) {
                    val ws = p(p(objc.getFunction("objc_getClass").invokePointer(arrayOf("NSApplication")), "sharedApplication"), "windows")
                    val w = (0 until send.invokeLong(arrayOf(ws, sel("count")))).map { p(ws, "objectAtIndex:", it) }.first { p(p(it, "title"), "UTF8String")?.getString(0) == "CineXDR+" }
                    val r = send.invoke(MacSize.ByValue::class.java, arrayOf(w, sel(what))) as MacSize
                    out.complete(r.width to r.height)
                } }
                val system = com.sun.jna.NativeLibrary.getInstance("System")
                system.getFunction("dispatch_async_f").invokeVoid(arrayOf(system.getGlobalVariableAddress("_dispatch_main_q"), com.sun.jna.Pointer.NULL, job))
                return out.get(5, java.util.concurrent.TimeUnit.SECONDS)
            }
            Thread.sleep(800)
            macShape(16.0 / 9); Thread.sleep(500)
            assertEquals(16.0 / 9 to 1.0, now("aspectRatio"))
            macShape(null); Thread.sleep(500)
            assertEquals(1.0 to 1.0, now("resizeIncrements"))
        } finally { f.dispose() }
    }
}
