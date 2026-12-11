package com.cinexdr

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import java.io.File

private val resources = System.getProperty("compose.application.resources.dir")?.let(::File)
private val engineJars get() = System.getProperty("streamlah.engine")?.let(::File) ?: File(resources, "engine")

/** Where this system keeps an app's things. */
private fun home(): File = System.getProperty("streamlah.data")?.let(::File) ?: when {
    System.getProperty("os.name").startsWith("Win") -> File(System.getenv("APPDATA") ?: (System.getProperty("user.home") + "/AppData/Roaming"), "CineXDR")
    System.getProperty("os.name").startsWith("Mac") -> File(System.getProperty("user.home"), "Library/Application Support/CineXDR")
    // Linux: where the desktop says (a Flatpak has its own, in ~/.var/app), else the usual place.
    else -> File(System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }?.let(::File) ?: File(System.getProperty("user.home"), ".local/share"), "CineXDR")
}

/** The engine, in a process of its own: its own classes, and of the app's only Compose, for extensions' screens made with it. */
private fun engine(data: String) = EngineLoader.run(engineJars, data)

private fun titleAction(): String = runCatching { ProcessBuilder("defaults", "read", "-g", "AppleActionOnDoubleClick").start().inputStream.bufferedReader().readText().trim() }.getOrDefault("")

/** Two clicks in one place, seen before the dragging has them; done as the second is let go. */
private fun Modifier.doubleClick(act: () -> Unit) = pointerInput(Unit) {
    awaitPointerEventScope {
        var at = 0L; var where = androidx.compose.ui.geometry.Offset.Unspecified; var second = false
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial); val c = e.changes.first()
            when (e.type) {
                PointerEventType.Press -> { second = c.uptimeMillis - at < 450 && where.isSpecified && (c.position - where).getDistance() < 6.dp.toPx(); at = c.uptimeMillis; where = c.position }
                PointerEventType.Move -> if (where.isSpecified && c.pressed && (c.position - where).getDistance() > 6.dp.toPx()) { second = false; at = 0 }
                PointerEventType.Release -> if (second) { second = false; at = 0; act() }
            }
        }
    }
}

/** Opens `streamlah:` links with this app, wherever it has been unpacked. Written only when it has changed. */
private fun takeLinks() {
    if (System.getProperty("os.name").startsWith("Linux")) return linuxLinks()
    val exe = ProcessHandle.current().info().command().orElse(null)?.takeIf { it.endsWith("CineXDR.exe", true) } ?: return
    val key = "HKCU\\Software\\Classes\\streamlah"; val opens = "\"$exe\" \"%1\""
    fun reg(vararg a: String): String { val p = ProcessBuilder("reg", *a).redirectErrorStream(true).start(); p.outputStream.close(); return p.inputStream.bufferedReader().readText() }
    runCatching {
        if (exe in reg("query", "$key\\shell\\open\\command", "/ve")) return
        reg("add", key, "/ve", "/d", "URL:CineXDR", "/f"); reg("add", key, "/v", "URL Protocol", "/d", "", "/f")
        // reg's own quoting of quotes inside an argument.
        reg("add", "$key\\shell\\open\\command", "/ve", "/d", opens.replace("\"", "\\\""), "/f")
    }
}

/** Linux: a desktop entry for this AppImage (or program), so the app is in the menu and opens `streamlah:` links. */
private fun linuxLinks() {
    // A Flatpak brings its own entry and link, and can't write the desktop's.
    if (System.getenv("FLATPAK_ID") != null) return
    val exe = System.getenv("APPIMAGE") ?: ProcessHandle.current().info().command().orElse(null) ?: return
    val home = System.getenv("XDG_DATA_HOME")?.let(::File) ?: File(System.getProperty("user.home"), ".local/share")
    val apps = File(home, "applications"); val entry = File(apps, "streamlah.desktop")
    val icon = File(home, "icons/hicolor/256x256/apps/streamlah.png")
    val text = "[Desktop Entry]\nType=Application\nName=CineXDR\nComment=Films, series and anime from the sources you add\nExec=\"$exe\" %u\nIcon=${icon.path}\nTerminal=false\nCategories=AudioVideo;Video;Player;\nMimeType=x-scheme-handler/streamlah;\nStartupWMClass=CineXDR\n"
    runCatching {
        if (entry.isFile && entry.readText() == text) return
        apps.mkdirs(); entry.writeText(text)
        icon.parentFile.mkdirs(); Store::class.java.getResourceAsStream("/icon.png")?.use { i -> icon.outputStream().use { i.copyTo(it) } }
        ProcessBuilder("xdg-mime", "default", "streamlah.desktop", "x-scheme-handler/streamlah").redirectErrorStream(true).start().waitFor()
        ProcessBuilder("update-desktop-database", apps.path).redirectErrorStream(true).start().waitFor()
    }
}

/** One window: a second start hands the first its link and goes. Only whoever can read the app's own folder can. */
private object Only {
    private val said = java.util.UUID.randomUUID().toString()
    fun hand(dir: File, link: String): Boolean = runCatching {
        val (port, word) = File(dir, "open").readText().split(" ")
        java.net.Socket().use { k ->
            k.connect(java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), port.toInt()), 700); k.soTimeout = 1500
            k.getOutputStream().write("$word $link\n".toByteArray()); k.getOutputStream().flush()
            k.getInputStream().bufferedReader().readLine() == "ok"
        }
    }.getOrDefault(false)
    fun listen(dir: File, onLink: (String) -> Unit) = runCatching {
        val server = java.net.ServerSocket(0, 8, java.net.InetAddress.getLoopbackAddress())
        dir.mkdirs(); File(dir, "open").writeText("${server.localPort} $said")
        kotlin.concurrent.thread(isDaemon = true) {
            while (true) runCatching { server.accept().use { k ->
                k.soTimeout = 1500
                val line = k.getInputStream().bufferedReader().readLine().orEmpty().take(4096)
                if (line.substringBefore(' ') == said) { k.getOutputStream().write("ok\n".toByteArray()); k.getOutputStream().flush(); onLink(line.substringAfter(' ', "")) }
            } }
        }
    }
}

/** Where the app is drawn and its keys are heard: the window itself hears none. */
private fun page(c: java.awt.Container): java.awt.Component? = c.components.firstNotNullOfOrNull { if (it is java.awt.Canvas) it else if (it is java.awt.Container) page(it) else null }

fun main(args: Array<String>) {
    if (args.firstOrNull() == "--engine") return engine(args[1])
    // Linux files the window under this name, which ties it to the menu entry and its icon (else "java-lang-Thread").
    if (System.getProperty("os.name").startsWith("Linux")) runCatching { val t = java.awt.Toolkit.getDefaultToolkit(); t.javaClass.getDeclaredField("awtAppClassName").apply { isAccessible = true }.set(t, "CineXDR") }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val dir = home()
    val platform = DesktopPlatform(dir, engineJars, scope)
    if (args.firstOrNull() == "--check") { runBlocking(Dispatchers.Default) { val t = selfCheck(platform, args.getOrNull(1) ?: "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8", dir); println(t); args.getOrNull(2)?.let { File(it).writeText(t) } }; kotlin.system.exitProcess(0) }
    val mac = System.getProperty("os.name").startsWith("Mac")
    val linux = System.getProperty("os.name").startsWith("Linux")
    // A video opened with the app (Windows' and Linux's "Open with") comes as its path: played as a file's address.
    // A .torrent file the same way: as its magnet.
    val link = args.firstOrNull { "://" in it || it.startsWith("magnet:") } ?: args.firstOrNull { !it.startsWith("--") && File(it).isFile && File(it).extension.lowercase() in com.cinexdr.playableEnds }?.let { File(it).absoluteFile.toURI().toString() }
        ?: args.firstOrNull { !it.startsWith("--") && File(it).isFile && File(it).extension.equals("torrent", true) && File(it).length() < 20_000_000 }?.let { com.cinexdr.magnetOfTorrent(File(it).readBytes()) }.orEmpty()
    if (!mac && Only.hand(dir, link)) return
    val store = Store(platform, scope)
    val called = kotlinx.coroutines.flow.MutableStateFlow(0)
    if (!mac) { Only.listen(dir) { l -> scope.launch { called.value++; if ("://" in l || l.startsWith("magnet:")) store.offer(l) } }; scope.launch(Dispatchers.IO) { takeLinks() } }
    coil3.SingletonImageLoader.setSafe { c -> coil3.ImageLoader.Builder(c).components { add(com.cinexdr.PlexPictureMapper); add(AvifDecoder.Factory()) }.memoryCache { coil3.memory.MemoryCache.Builder().maxSizeBytes(160L * 1024 * 1024).build() }.diskCache { coil3.disk.DiskCache.Builder().directory(okio.Path.Companion.run { File(dir, "pictures").toOkioPath() }).maxSizeBytes(200L * 1024 * 1024).build() }.build() }
    store.start()
    // Links to lists and parties: the Mac hands them over, Windows starts the app with them.
    runCatching { java.awt.Desktop.getDesktop().setOpenURIHandler { e -> scope.launch { called.value++; store.offer(e.uri.toString()) } } }
    // A video dropped on the Mac's icon, or opened with the app in Finder.
    runCatching { java.awt.Desktop.getDesktop().setOpenFileHandler { e ->
        e.files.firstOrNull { it.extension.lowercase() in com.cinexdr.playableEnds }?.let { f -> scope.launch { called.value++; store.offer(f.toURI().toString(), f.nameWithoutExtension) } }
            ?: e.files.firstOrNull { it.extension.equals("torrent", true) && it.length() < 20_000_000 }?.let { f -> com.cinexdr.magnetOfTorrent(f.readBytes())?.let { m -> scope.launch { called.value++; store.offer(m, f.nameWithoutExtension) } } }
    } }
    // On a Mac the red button puts the window away, as Mac apps do: the dock or Cmd+Tab brings it back, Cmd+Q quits.
    val showing = androidx.compose.runtime.mutableStateOf(true)
    // The dock's icon, or Cmd+Tab (which only brings the app forward): either way its window comes back.
    if (mac) runCatching {
        java.awt.Desktop.getDesktop().addAppEventListener(java.awt.desktop.AppReopenedListener { scope.launch { called.value++ } })
        java.awt.Desktop.getDesktop().addAppEventListener(object : java.awt.desktop.AppForegroundListener {
            override fun appRaisedToForeground(e: java.awt.desktop.AppForegroundEvent) { if (!showing.value) scope.launch { called.value++ } }
            override fun appMovedToBackground(e: java.awt.desktop.AppForegroundEvent) {}
        })
    }
    if (link.isNotEmpty()) store.offer(link)
    // Windows' title bar and taskbar; the Mac dock takes its icon from the app bundle.
    val icon = BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(Store::class.java.getResourceAsStream("/icon.png")!!.readBytes()).toComposeImageBitmap())
    val picture = javax.imageio.ImageIO.read(Store::class.java.getResourceAsStream("/icon.png"))
    val sized = File(dir, "window")
    val last = runCatching { sized.readText().split("x").map { it.toFloat() } }.getOrNull()?.takeIf { it.size == 2 && it.all { v -> v in 500f..6000f } }
    application {
        val window = rememberWindowState(width = (last?.get(0) ?: 1240f).dp, height = (last?.get(1) ?: 780f).dp)
        // Out of the full screen it goes back to what it was: filling the screen, or a window.
        val before = remember { arrayOf(WindowPlacement.Floating) }
        LaunchedEffect(store.prefs.fullScreen, platform.full, platform.floating) {
            if (platform.floating) return@LaunchedEffect
            // Windows fills the screen its own way (windowsFull, in the window below).
            if (!mac && !linux) return@LaunchedEffect
            if (store.prefs.fullScreen || platform.full) { if (window.placement != WindowPlacement.Fullscreen) before[0] = window.placement; window.placement = WindowPlacement.Fullscreen }
            else window.placement = before[0]
        }
        LaunchedEffect(window) { snapshotFlow { window.size to window.placement }.collectLatest { (s, p) -> delay(800); if (p == WindowPlacement.Floating && s.width.value > 0 && !platform.full && !store.prefs.fullScreen && !platform.floating) withContext(Dispatchers.IO) { runCatching { dir.mkdirs(); sized.writeText("${s.width.value}x${s.height.value}") } } } }
        Window({ if (mac) { platform.shownNow()?.pause(); showing.value = false } else exitApplication() }, window, visible = showing.value, title = "CineXDR", icon = icon, onPreviewKeyEvent = { e ->
            if (e.type == KeyEventType.KeyDown && e.key in setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight, Key.Tab)) platform.keyed = true
            false
        }, onKeyEvent = { e ->
            if (e.type != KeyEventType.KeyDown) false
            // Nothing had the focus (the button a click left it on went with the player's controls): the player's keys still work.
            else if (e.key != Key.Escape && platform.loose?.invoke(e) == true) true
            else if (e.key == Key.Escape && platform.floating) { platform.unfloat(); true }
            else if (e.key == Key.Escape) { if (platform.full && !store.prefs.fullScreen) platform.toggleFull() else platform.back(); true }
            else {
                val d = when (e.key) { Key.DirectionUp -> FocusDirection.Up; Key.DirectionDown -> FocusDirection.Down; Key.DirectionLeft -> FocusDirection.Left; Key.DirectionRight -> FocusDirection.Right; else -> null }
                if (d != null) { platform.onArrow?.invoke(d); true } else false
            }
        }) {
            val w = this.window
            LaunchedEffect(Unit) {
                w.minimumSize = java.awt.Dimension(420, 560); w.background = java.awt.Color(0x0B, 0x0C, 0x0F)
                // The page goes up under the Mac's own buttons.
                if (mac) { w.rootPane.putClientProperty("apple.awt.fullWindowContent", true); w.rootPane.putClientProperty("apple.awt.transparentTitleBar", true); w.rootPane.putClientProperty("apple.awt.windowTitleVisible", false) }
                darkTitle(w)
            }
            // Windows: the screen filled without Java's own full screen (see windowsFull).
            // Not before Windows has put the window where it goes: at the start (Full screen in Settings) it was put back
            // in its usual place and size, without its title bar (reported). Then once more, in case it moved it after.
            if (!mac && !linux) LaunchedEffect(store.prefs.fullScreen, platform.full, platform.floating) {
                val on = !platform.floating && (store.prefs.fullScreen || platform.full)
                while (!w.isShowing) delay(50)
                if (on) delay(300)
                windowsFull(w, on)
                if (on) { delay(1500); windowsFull(w, true) }
                // Its frame changed under Java: the keys to the page again, the window in front (a user's keys reached nothing, the taskbar over it).
                if (w.isActive || on) { w.toFront(); page(w)?.requestFocusInWindow() }
            }
            // A click on the window while nothing in it hears the keys (Windows, after its frame changed): the page hears them again.
            DisposableEffect(w) {
                val back = java.awt.event.AWTEventListener { e ->
                    if (e.id == java.awt.event.MouseEvent.MOUSE_PRESSED && javax.swing.SwingUtilities.getWindowAncestor(e.source as? java.awt.Component ?: return@AWTEventListener) === w) {
                        val owner = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner
                        if (owner == null || javax.swing.SwingUtilities.getWindowAncestor(owner) !== w) { if (!w.isActive) w.toFront(); page(w)?.requestFocusInWindow() }
                    }
                }
                java.awt.Toolkit.getDefaultToolkit().addAWTEventListener(back, java.awt.AWTEvent.MOUSE_EVENT_MASK)
                onDispose { java.awt.Toolkit.getDefaultToolkit().removeAWTEventListener(back) }
            }
            platform.window = w
            // Picture in picture: the window itself, small and over the others in a corner, then back as it was.
            val was = remember { arrayOfNulls<Any>(3) }
            LaunchedEffect(platform.floating) {
                if (platform.floating) {
                    if (!mac && !linux) { windowsFull(w, false); delay(200) }
                    was[0] = window.placement; was[1] = window.size; was[2] = window.position
                    if (window.placement != WindowPlacement.Floating) { window.placement = WindowPlacement.Floating; delay(400) }
                    w.minimumSize = java.awt.Dimension(240, 135)
                    val area = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
                    // The video's own shape, so there is no black above and below it.
                    fun ratio() = (platform.shownNow()?.ratio ?: (16f / 9f)).takeIf { it in .3f..4f } ?: (16f / 9f)
                    val small = androidx.compose.ui.unit.DpSize(480.dp, (480f / ratio()).dp)
                    window.size = small
                    window.position = androidx.compose.ui.window.WindowPosition((area.x + area.width).dp - small.width - 24.dp, (area.y + area.height).dp - small.height - 24.dp)
                    w.isAlwaysOnTop = true
                    macButtons(false); windowsFrame(w, false)
                    // A Mac keeps the shape itself while it is made larger or smaller, as its own picture in picture does;
                    // only a video of another shape (the next episode, say) changes the window's.
                    if (mac) {
                        snapshotFlow { ratio() }.collectLatest { r ->
                            macShape(r.toDouble())
                            val height = (window.size.width.value / r).dp
                            if (kotlin.math.abs(window.size.height.value - height.value) > 2f) window.size = androidx.compose.ui.unit.DpSize(window.size.width, height)
                        }
                        return@LaunchedEffect
                    }
                    // Elsewhere, once it settles from being made larger or smaller, the other side follows the one changed most.
                    var last = window.size
                    snapshotFlow { window.size to ratio() }.collectLatest { (now, r) ->
                        delay(250)
                        // The side changed the most leads (from a corner, mostly downwards is the height), so it isn't put back.
                        val byHeight = kotlin.math.abs(now.height.value - last.height.value) / last.height.value.coerceAtLeast(1f) > kotlin.math.abs(now.width.value - last.width.value) / last.width.value.coerceAtLeast(1f)
                        val fit = if (byHeight) androidx.compose.ui.unit.DpSize((now.height.value * r).dp, now.height) else androidx.compose.ui.unit.DpSize(now.width, (now.width.value / r).dp)
                        last = fit
                        if (kotlin.math.abs(now.width.value - fit.width.value) > 2f || kotlin.math.abs(now.height.value - fit.height.value) > 2f) window.size = fit
                    }
                } else if (was[1] != null) {
                    w.isAlwaysOnTop = false
                    macButtons(true); macShape(null); windowsFrame(w, true)
                    w.minimumSize = java.awt.Dimension(420, 560)
                    window.size = was[1] as androidx.compose.ui.unit.DpSize; window.position = was[2] as androidx.compose.ui.window.WindowPosition
                    (was[0] as? WindowPlacement)?.let { if (it != WindowPlacement.Floating) window.placement = it }
                    if (store.prefs.fullScreen || platform.full) window.placement = WindowPlacement.Fullscreen
                    was[1] = null; w.toFront()
                }
            }
            // Asked for again: to the front.
            LaunchedEffect(Unit) { called.collect { if (it > 0) { showing.value = true; window.isMinimized = false; w.toFront(); page(w)?.requestFocusInWindow() } } }
            // Windows drops the title bar's picture with the bar.
            if (!mac) LaunchedEffect(window.placement) { if (window.placement != WindowPlacement.Fullscreen) { delay(300); w.iconImages = listOf(16, 32, 48, 256).map { n -> picture.getScaledInstance(n, n, java.awt.Image.SCALE_SMOOTH) }; darkTitle(w) } }
            // As large as the window has room for.
            val k = minOf(window.size.width.value / 1080f, window.size.height.value / 680f).takeIf { it.isFinite() }?.coerceIn(1f, 1.7f) ?: 1f
            // A Mac's window is moved by its top, under its buttons. Not the small one: it has none, and is moved by any part of it.
            platform.topBar = if (mac && window.placement != WindowPlacement.Fullscreen && !platform.floating) (28 / k).dp else 0.dp
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density * k, d.fontScale)) {
                Box(Modifier.fillMaxSize().pointerInput(Unit) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(PointerEventPass.Initial); if (e.type == PointerEventType.Press || e.type == PointerEventType.Move && e.changes.any { c -> (c.position - c.previousPosition).getDistance() > 2f }) platform.keyed = false } } }) {
                    App(store)
                    if (platform.topBar > 0.dp) WindowDraggableArea(Modifier.fillMaxWidth().height(platform.topBar).doubleClick {
                        // Two clicks on the small window's strip bring the app back, as two clicks on its video do.
                        if (platform.floating) { platform.unfloat(); return@doubleClick }
                        // What the Mac's own settings say two clicks on a title bar do.
                        scope.launch {
                            when (withContext(Dispatchers.IO) { titleAction() }) {
                                "None" -> {}
                                "Minimize" -> window.isMinimized = true
                                else -> window.placement = if (window.placement == WindowPlacement.Maximized) WindowPlacement.Floating else WindowPlacement.Maximized
                            }
                        }
                    }) { Box(Modifier.fillMaxSize()) }
                }
            }
        }
    }
}
