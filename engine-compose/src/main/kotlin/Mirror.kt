package com.cinexdr.compose

import android.app.Dialog
import android.graphics.Typeface
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedCallback
import androidx.activity.OnBackPressedDispatcher
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnitType
import dev.akash.cs3engine.stubs.MainThread
import dev.akash.cs3engine.stubs.Ui
import kotlinx.coroutines.Dispatchers
import java.util.concurrent.Future
import kotlin.math.roundToInt

/** The mirror a Compose screen draws in, for the stand-ins inside it (BackHandler, AlertDialog). */
val LocalMirror = staticCompositionLocalOf<Mirror?> { null }

/** A classic view placed among a Compose screen's parts (AndroidView): shown as itself. */
val Embedded = SemanticsPropertyKey<View>("CineXDREmbedded")

/**
 * A Compose screen of an extension's, composed on desktop Compose out of sight, and shown as the engine's stand-in views
 * inside [host]: what Compose tells of it for screen readers (its semantics) is what the engine reads, and the person's
 * taps and words go back as those same actions. Main thread only, as the engine's views are. The screen is let go once
 * its window has gone.
 */
class Mirror(private val host: ComposeView) {
    /** Back for the screen's own BackHandlers. */
    val backs = OnBackPressedDispatcher()
    /** What takes the dialogs over the screen away, the last first. */
    val dismissers = ArrayList<() -> Unit>()
    private var scene: ImageComposeScene? = null
    private val nodes = HashMap<Int, SemanticsNode>()
    private val views = HashMap<String, View>()
    private var last = ""
    private var tick: Future<*>? = null
    private var awake = 0L
    private val made = now()
    private var seen = false
    private var goneAt = 0L
    private var over = 0
    private var proxy: OnBackPressedCallback? = null
    private var closed = false

    fun setContent(content: @Composable () -> Unit) {
        val s = scene ?: ImageComposeScene(WIDE, TALL, Density(1f), Dispatchers.Main) {}.also { scene = it }
        s.setContent { CompositionLocalProvider(LocalContext provides host.context, LocalView provides host, LocalMirror provides this) { content() } }
        wake(); frame()
        if (tick == null) loop()
    }

    fun close() {
        if (closed) return
        closed = true
        tick?.cancel(false)
        proxy?.remove()
        runCatching { scene?.close() }
        scene = null
        host.forget(this)
    }

    private fun now() = System.currentTimeMillis()
    private fun wake() { awake = now() + AWAKE_MS }
    private fun loop() { tick = MainThread.schedule({ step() }, TICK_MS) }

    private fun step() {
        if (closed) return
        val showing = Ui.isShowing(host.rootView)
        if (showing) { seen = true; goneAt = 0 }
        else if (seen) { if (goneAt == 0L) goneAt = now(); if (now() - goneAt > GONE_MS) { close(); return } }
        else if (now() - made > NEVER_MS) { close(); return }
        val s = scene ?: return
        if (s.hasInvalidations() || now() < awake) frame()
        hookBack()
        loop()
    }

    private fun frame() {
        val s = scene ?: return
        s.render(System.nanoTime())
        read(s)
    }

    /** The screen as it is now, the topmost layer of it (a dialog or a menu over the rest) shown alone. */
    private fun read(s: ImageComposeScene) {
        val owners = s.semanticsOwners.toList()
        nodes.clear()
        owners.forEach { index(it.unmergedRootSemanticsNode) }
        over = owners.size - 1
        hookBack()
        val top = owners.lastOrNull()?.unmergedRootSemanticsNode ?: return
        val said = StringBuilder().also { sign(top, it) }.toString()
        if (said == last) return
        last = said
        if (DEBUG) owners.forEachIndexed { i, o -> System.err.println("[compose] layer $i"); dump(o.unmergedRootSemanticsNode, "") }
        for (v in views.values) if (v is ViewGroup && v !is ComposeView) v.removeAllViews()
        host.removeAllViews()
        val used = HashSet<String>()
        build(top, used)?.let { host.addView(it, LinearLayout.LayoutParams(-1, -2)) }
        views.keys.retainAll(used)
        Ui.changed()
    }

    private fun dump(n: SemanticsNode, at: String) { System.err.println("$at${n.id} ${n.boundsInRoot} ${n.config}"); n.children.forEach { dump(it, "$at  ") } }

    private fun index(n: SemanticsNode) { nodes[n.id] = n; n.children.forEach(::index) }

    /** What the views would show: they are made again only when it changes. */
    private fun sign(n: SemanticsNode, to: StringBuilder) {
        val c = n.config
        to.append(n.id).append('{')
        for (k in SIGNED) c.getOrNull(k)?.let { to.append(k.name).append('=').append(it).append(';') }
        if (c.contains(SemanticsActions.OnClick)) to.append("click;")
        to.append(n.boundsInRoot.let { "${it.left.toInt()},${it.top.toInt()},${it.right.toInt()}" })
        n.children.forEach { sign(it, to) }
        to.append('}')
    }

    private fun hidden(n: SemanticsNode) = n.config.contains(SemanticsProperties.InvisibleToUser) || n.config.contains(SemanticsProperties.HideFromAccessibility)

    /** The words in [n] and below, in reading order. */
    private fun words(n: SemanticsNode, skip: SemanticsNode? = null): List<String> {
        val out = ArrayList<String>()
        fun walk(x: SemanticsNode) {
            if (hidden(x)) return
            if (x !== skip) x.config.getOrNull(SemanticsProperties.Text)?.forEach { if (it.text.isNotBlank()) out += it.text }
            x.children.forEach(::walk)
        }
        walk(n)
        return out
    }
    private fun described(n: SemanticsNode): String? {
        n.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()?.let { return it }
        for (c in n.children) described(c)?.let { return it }
        return null
    }

    /** Whether anything below [n] is a control of its own. */
    private fun controls(n: SemanticsNode): Boolean = n.children.any { c ->
        val k = c.config
        !hidden(c) && (k.contains(SemanticsActions.OnClick) || k.contains(SemanticsProperties.EditableText) || k.contains(SemanticsProperties.ToggleableState) || k.contains(SemanticsActions.SetProgress) || k.contains(Embedded) || controls(c))
    }

    private inline fun <reified T : View> view(n: SemanticsNode, kind: String, used: MutableSet<String>, make: () -> T): T {
        val key = "${n.id}:$kind"; used += key
        return (views[key] as? T) ?: make().also { views[key] = it }
    }

    /** Runs [action] of node [id] as it is now; the screen is read again after. */
    internal fun act(id: Int, action: (SemanticsNode) -> Unit) {
        val n = nodes[id] ?: return
        action(n)
        wake()
        MainThread.post { if (!closed) frame() }
    }
    private fun click(id: Int) = act(id) { it.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() }

    private fun build(n: SemanticsNode, used: MutableSet<String>): View? {
        if (hidden(n)) return null
        val c = n.config
        val ctx = host.context
        val id = n.id
        val enabled = !c.contains(SemanticsProperties.Disabled)
        c.getOrNull(Embedded)?.let { v -> (v.parent as? ViewGroup)?.removeView(v); return v }
        val clicks = c.contains(SemanticsActions.OnClick)
        val role = c.getOrNull(SemanticsProperties.Role)
        val v: View = when {
            c.contains(SemanticsProperties.EditableText) -> view(n, "field", used) { Field(ctx, this, id) }.apply {
                val text = c[SemanticsProperties.EditableText].text
                hold { if (getText().toString() != text) setText(text) }
                hint = words(n).firstOrNull { it != text }
                inputType = if (c.contains(SemanticsProperties.Password)) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT
            }
            c.contains(SemanticsProperties.ToggleableState) || (clicks && c.contains(SemanticsProperties.Selected) && role != Role.Tab) -> {
                val on = c.getOrNull(SemanticsProperties.ToggleableState)?.let { it == ToggleableState.On } ?: (c.getOrNull(SemanticsProperties.Selected) == true)
                val t = when {
                    role == Role.Switch -> view(n, "switch", used) { Turn(ctx, this, id) }
                    role == Role.RadioButton || !c.contains(SemanticsProperties.ToggleableState) -> view(n, "radio", used) { One(ctx, this, id) }
                    else -> view(n, "check", used) { Tick(ctx, this, id) }
                }
                t.apply { setText(words(n).joinToString("  ·  ")); isChecked = on }
            }
            c.contains(SemanticsProperties.ProgressBarRangeInfo) -> {
                val r = c[SemanticsProperties.ProgressBarRangeInfo]
                val span = (r.range.endInclusive - r.range.start).takeIf { it > 0f } ?: 1f
                // Whole numbers (a count, seconds) as themselves, so the number shown is the extension's; else a hundredth of the way.
                val whole = r.range.start >= 0f && r.range.start % 1f == 0f && r.range.endInclusive % 1f == 0f && r.range.endInclusive <= 100_000f
                val most = if (whole) r.range.endInclusive.toInt() else if (r.steps > 0) r.steps + 1 else 100
                val at = if (whole) r.current.roundToInt() else ((r.current - r.range.start) / span * most).roundToInt()
                if (c.contains(SemanticsActions.SetProgress)) view(n, "slider", used) { Slide(ctx, this, id) }.apply { from = r.range.start; size = span; exact = whole; hold { max = most; progress = at } }
                else view(n, "progress", used) { ProgressBar(ctx) }.apply { isIndeterminate = span == 1f && r.current == 0f && r.steps == 0 && r == androidx.compose.ui.semantics.ProgressBarRangeInfo.Indeterminate; max = most; progress = at }
            }
            clicks && !controls(n) && (role == Role.Button || words(n).size <= 1) -> {
                val w = words(n)
                if (w.isEmpty()) view(n, "icon", used) { ImageButton(ctx).apply { setOnClickListener { click(id) } } }.apply { contentDescription = c.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull() ?: described(n) }
                else view(n, "button", used) { Button(ctx).apply { setOnClickListener { click(id) } } }.apply { text = w[0] }
            }
            clicks -> group(n, used, true) ?: return null
            c.contains(SemanticsProperties.Text) -> view(n, "text", used) { TextView(ctx) }.apply {
                text = c[SemanticsProperties.Text].joinToString(" ") { it.text }
                val laid = ArrayList<TextLayoutResult>().also { c.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(it) }.firstOrNull()?.layoutInput?.style
                val sp = laid?.fontSize?.takeIf { it.type == TextUnitType.Sp }?.value ?: 14f
                textSize = sp
                val bold = c.contains(SemanticsProperties.Heading) || (laid?.fontWeight ?: FontWeight.Normal) >= FontWeight.SemiBold
                typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
            else -> return group(n, used, false)
        }
        v.isEnabled = enabled
        if (c.contains(SemanticsActions.OnLongClick)) v.setOnLongClickListener { act(id) { it.config.getOrNull(SemanticsActions.OnLongClick)?.action?.invoke() }; true }
        return v
    }

    /** [n]'s parts, a row where they stand side by side; a lone part gives way to itself unless it is pressed as a whole. */
    private fun group(n: SemanticsNode, used: MutableSet<String>, pressed: Boolean): View? {
        val all = n.children.mapNotNull { c -> build(c, used)?.let { c to it } }
        // Glyphs and arrows ("🔐", "›") beside words or a control: an arrow that only points on goes, a glyph stays with the
        // words after it. (Not a large one: "–" where a figure will be.)
        fun plain(v: View) = v.javaClass == TextView::class.java && (v as TextView).text.none { it.isLetterOrDigit() } && v.typeface?.isBold != true && v.textSize / v.resources.displayMetrics.density < 18f
        val first = if (all.size > 1 && all.any { !plain(it.second) }) {
            val kept = ArrayList<Pair<SemanticsNode, View>>(); var held: String? = null
            for (x in all) {
                val v = x.second
                if (plain(v)) { val t = (v as TextView).text.toString().trim(); if (t !in ARROWS && t.isNotEmpty()) held = (held?.let { "$it " } ?: "") + t; continue }
                if (held != null && v.javaClass == TextView::class.java) { (v as TextView).text = "$held ${v.text}"; held = null }
                kept += x
            }
            kept
        } else all
        // A slider among words: the first names it, and its figure written beside it is the slider's own.
        val shown = first.singleOrNull { it.second is Slide }?.let { (_, bar) ->
            bar as Slide
            val texts = first.filter { it.second.javaClass == TextView::class.java }.map { it.second as TextView }
            val figure = texts.lastOrNull { it.text.toString().trim() == bar.progress.toString() }
            val name = texts.firstOrNull { it !== figure && it.text.length <= 60 }
            if (name != null) bar.contentDescription = name.text
            first.filterNot { it.second === figure || it.second === name }
        } ?: first
        // A switch or box with no words of its own (Material's beside a Text) is named by the words beside it.
        val bare = shown.singleOrNull { (it.second as? android.widget.CompoundButton)?.text.isNullOrEmpty() && it.second is android.widget.CompoundButton }
        val named = shown.filter { it.second.javaClass == TextView::class.java }
        val parts = if (bare != null && named.isNotEmpty() && shown.count { it.second is android.widget.CompoundButton } == 1) {
            (bare.second as TextView).text = named.joinToString("  ·  ") { (it.second as TextView).text }
            shown - named.toSet()
        } else shown
        if (parts.isEmpty() && !pressed) return null
        if (parts.size == 1 && !pressed) return parts[0].second
        val across = parts.size > 1 && parts.zipWithNext().all { (a, b) ->
            val x = a.first.boundsInRoot; val y = b.first.boundsInRoot
            y.left >= x.right - 2f && y.top < x.bottom && x.top < y.bottom
        }
        val g = view(n, if (across) "row" else "column", used) { LinearLayout(host.context) }
        g.orientation = if (across) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        if (pressed) {
            g.setOnClickListener { click(n.id) }
            if (parts.isEmpty()) words(n).forEach { w -> g.addView(view(n, "words$w", used) { TextView(host.context) }.apply { text = w }) }
            (n.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull())?.let { g.contentDescription = it }
        } else g.setOnClickListener(null)
        if (across || pressed) { for ((_, v) in parts) g.addView(v); return g }
        // Parts side by side on one line (a Row, which tells nothing of itself): a row of their own, as a bar at the top is.
        var i = 0
        while (i < parts.size) {
            var j = i + 1
            while (j < parts.size && beside(parts[j - 1].first, parts[j].first)) j++
            if (j - i >= 2) {
                val band = view(parts[i].first, "band", used) { LinearLayout(host.context) }
                band.removeAllViews(); band.orientation = LinearLayout.HORIZONTAL
                for (k in i until j) band.addView(parts[k].second)
                g.addView(band)
            } else g.addView(parts[i].second)
            i = j
        }
        return g
    }
    private fun beside(a: SemanticsNode, b: SemanticsNode): Boolean {
        val x = a.boundsInRoot; val y = b.boundsInRoot
        return y.left >= x.right - 2f && y.top < x.bottom && x.top < y.bottom
    }

    /** Back on the screen's dialog: a dialog or menu over the screen goes first, then the screen's own BackHandlers. */
    private fun hookBack() {
        val want = over > 0 || backs.hasEnabledCallbacks()
        proxy?.let { it.isEnabled = want; return }
        val dialog = Ui.windows().firstOrNull { it.root === host.rootView }?.owner as? Dialog ?: return
        val dispatcher = (dialog as? ComponentDialog)?.onBackPressedDispatcher ?: return
        proxy = object : OnBackPressedCallback(want) {
            override fun handleOnBackPressed() {
                when {
                    dismissers.isNotEmpty() -> dismissers[dismissers.size - 1].invoke()
                    over > 0 -> escape()
                    else -> backs.onBackPressed()
                }
                wake(); MainThread.post { if (!closed) frame() }
            }
        }.also { dispatcher.addCallback(it) }
    }

    /** Escape, as a desktop's popup and menu go away by it. */
    private fun escape() {
        val s = scene ?: return
        runCatching {
            val src = java.awt.Canvas()
            for (type in listOf(java.awt.event.KeyEvent.KEY_PRESSED, java.awt.event.KeyEvent.KEY_RELEASED))
                s.sendKeyEvent(androidx.compose.ui.input.key.KeyEvent(java.awt.event.KeyEvent(src, type, System.currentTimeMillis(), 0, java.awt.event.KeyEvent.VK_ESCAPE, java.awt.event.KeyEvent.CHAR_UNDEFINED)))
        }
    }

    private companion object {
        /** The size it is laid out in: as wide as the app's panel, and tall, so that a list makes all of its rows. */
        /** CINEXDR_SEMANTICS=1: what Compose tells of each screen goes to the engine's log. */
        val DEBUG = System.getenv("CINEXDR_SEMANTICS") != null
        const val WIDE = 440
        const val TALL = 6000
        const val TICK_MS = 40L
        const val AWAKE_MS = 1500L
        const val GONE_MS = 2000L
        const val NEVER_MS = 60_000L
        /** Arrows that only point on (a card's "›"). */
        val ARROWS = setOf("›", ">", "→", "❯", "»", "〉", "⟩", "▸", "▶")
        val SIGNED = listOf(
            SemanticsProperties.Text, SemanticsProperties.EditableText, SemanticsProperties.ToggleableState, SemanticsProperties.Selected,
            SemanticsProperties.ProgressBarRangeInfo, SemanticsProperties.Role, SemanticsProperties.ContentDescription, SemanticsProperties.Disabled,
            SemanticsProperties.Password, SemanticsProperties.Heading, SemanticsProperties.InvisibleToUser, Embedded,
        )
    }
}

/** A stand-in the mirror sets itself: what it sets isn't the person's. (Android's constructors set them too, before [m] is.) */
private interface Held { var holding: Boolean }
private inline fun <T : Held> T.hold(f: T.() -> Unit) { holding = true; try { f() } finally { holding = false } }

private class Field(c: android.content.Context, val m: Mirror?, val node: Int) : EditText(c), Held {
    override var holding = false
    override fun setText(text: CharSequence?, type: BufferType?) {
        super.setText(text, type)
        if (!holding) { val t = text?.toString().orEmpty(); m?.act(node) { it.config.getOrNull(SemanticsActions.SetText)?.action?.invoke(AnnotatedString(t)) } }
    }
    override fun onEditorAction(actionCode: Int) {
        super.onEditorAction(actionCode)
        m?.act(node) { it.config.getOrNull(SemanticsActions.OnImeAction)?.action?.invoke() }
    }
}
private class Turn(c: android.content.Context, val m: Mirror, val node: Int) : Switch(c) {
    override fun performClick(): Boolean { m.act(node) { it.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() }; return true }
}
private class Tick(c: android.content.Context, val m: Mirror, val node: Int) : CheckBox(c) {
    override fun performClick(): Boolean { m.act(node) { it.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() }; return true }
}
private class One(c: android.content.Context, val m: Mirror, val node: Int) : RadioButton(c) {
    override fun performClick(): Boolean { m.act(node) { it.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() }; return true }
}
private class Slide(c: android.content.Context, val m: Mirror?, val node: Int) : SeekBar(c), Held {
    override var holding = false
    var from = 0f
    var size = 1f
    var exact = false
    override fun setProgress(progress: Int) {
        super.setProgress(progress)
        if (!holding) { val v = if (exact) progress.toFloat().coerceIn(from, from + size) else from + progress.toFloat() / max.coerceAtLeast(1) * size; m?.act(node) { it.config.getOrNull(SemanticsActions.SetProgress)?.action?.invoke(v) } }
    }
}
