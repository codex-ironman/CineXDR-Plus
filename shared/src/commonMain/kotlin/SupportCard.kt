package com.cinexdr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.*

private const val LINK = "buymeacoffee.com/latrixz"
private const val STATS = "https://csasian-support.airroom.workers.dev/stats"
private const val PLUGINS = "https://raw.githubusercontent.com/Latrixz/cloudstream-asian/main/plugins.json"
private val accent = Color(0xFFFF4D57); private val dim = Color(0xFFB9B3E6)
private val box = Color(0x14FFFFFF); private val line = Color(0x26FFFFFF)

/** Whether a note, or where its maker takes tips, is CS Asian's. */
fun ofCsAsian(words: String) = "CS ASIAN" in words.uppercase() || LINK in words

/** CS Asian's own word about support, as its extensions draw it on Android: nothing else here can draw theirs. */
@Composable
fun BoxScope.SupportCard(onClose: () -> Unit) {
    val store = LocalStore.current; val body = LocalType.current.body
    var goal by remember { mutableStateOf<JsonObject?>(null) }; var sources by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(Unit) { coroutineScope {
        async { try { goal = Json.parseToJsonElement(store.platform.fetch(STATS)) as? JsonObject } catch (e: CancellationException) { throw e } catch (_: Throwable) {} }
        // Its home screen isn't a source.
        async { try { sources = (Json.parseToJsonElement(store.platform.fetch(PLUGINS)) as? JsonArray)?.count { ((it as? JsonObject)?.get("internalName") as? JsonPrimitive)?.contentOrNull != "AsianHome" }?.takeIf { it > 0 } } catch (e: CancellationException) { throw e } catch (_: Throwable) {} }
    } }
    val later = remember { FocusRequester() }
    store.platform.BackHandler(true, onClose)
    if (store.platform.keys) LaunchedEffect(Unit) { later.take() }
    fun style(size: Float, colour: Color, bold: Boolean = false, at: TextAlign = TextAlign.Start) = TextStyle(colour, size.sp, if (bold) FontWeight.Bold else FontWeight.Normal, fontFamily = body.fontFamily, lineHeight = (size * 1.3f).sp, textAlign = at)
    @Composable fun say(s: String, size: Float, colour: Color, bold: Boolean = false, at: TextAlign = TextAlign.Start, modifier: Modifier = Modifier) = Txt(s, style(size, colour, bold, at), modifier, 6)
    @Composable fun Press(s: String, main: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) = Box(
        modifier.pressable(22.dp, Color.White, onClick = onClick).background(if (main) accent else Color.Transparent, RoundedCornerShape(22.dp)).then(if (main) Modifier else Modifier.border(1.5.dp, Color(0x66B9B3E6), RoundedCornerShape(22.dp))).height(44.dp).padding(horizontal = 20.dp), Alignment.Center,
    ) { Txt(s, style(14f, Color.White, true)) }
    Box(Modifier.fillMaxSize().background(Color(0x99000000)).clickable(null, null) { onClose() }.focusProperties { canFocus = false })
    BoxWithConstraints(Modifier.align(Alignment.Center).safeDrawingPadding().padding(20.dp)) {
        val wide = maxWidth > 640.dp
        val left: @Composable (Modifier) -> Unit = { m ->
            Column(m) {
                say("💗  支持 CS ASIAN · SUPPORT THE REPO", 11f, Color(0xFFFFB3B8), true, modifier = Modifier.background(Color(0x33FF4D57), RoundedCornerShape(14.dp)).border(1.dp, Color(0x66FF4D57), RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 6.dp))
                say("让 CS Asian 继续免费", 22f, Color.White, true, modifier = Modifier.padding(top = 14.dp))
                say("Keep CS Asian free ☕", 16f, Color.White, true, modifier = Modifier.padding(top = 4.dp))
                say("没有广告，没有付费墙。你的支持让每个片源保持更新。\nNo ads, no paywalls. Your support keeps every source working and up to date.", 12.5f, dim, modifier = Modifier.padding(top = 10.dp))
                Row(Modifier.padding(top = 16.dp).fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
                    for ((sign, word) in listOf("🎬" to "${sources ?: "40+"} 片源 Sources", "🚫" to "零广告 No ads", "🆓" to "100% 免费 Free")) Column(Modifier.weight(1f).fillMaxHeight().background(box, RoundedCornerShape(12.dp)).border(1.dp, line, RoundedCornerShape(12.dp)).padding(horizontal = 6.dp, vertical = 10.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                        say(sign, 18f, Color.White); say(word, 11.5f, Color.White, true, TextAlign.Center, Modifier.padding(top = 6.dp))
                    }
                }
                goal?.let { g ->
                    fun n(k: String) = (g[k] as? JsonPrimitive)?.doubleOrNull
                    fun money(v: Double) = if (v % 1.0 == 0.0) "${v.toLong()}" else "${v.toLong()}.${((v * 100).toLong() % 100).toString().padStart(2, '0')}"
                    val part = ((n("percent") ?: 0.0) / 100).coerceIn(0.0, 1.0).toFloat(); val people = n("supporters")?.toInt() ?: 0
                    Column(Modifier.padding(top = 14.dp).fillMaxWidth().background(box, RoundedCornerShape(14.dp)).border(1.dp, line, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp)) {
                        Row { say("${(g["month"] as? JsonPrimitive)?.contentOrNull.orEmpty()} 目标 Goal", 13f, Color.White, true, modifier = Modifier.weight(1f)); say("$${money(n("raised") ?: 0.0)} / $${money(n("goal") ?: 100.0)}", 13f, Color.White, true) }
                        Box(Modifier.padding(vertical = 9.dp).fillMaxWidth().height(10.dp).drawBehind {
                            val r = CornerRadius(6.dp.toPx()); drawRoundRect(line, cornerRadius = r)
                            if (part > 0f) { val w = maxOf(size.height, size.width * part); drawRoundRect(Brush.horizontalGradient(listOf(accent, Color(0xFFFF8A65)), endX = w), size = Size(w, size.height), cornerRadius = r) }
                        })
                        Row { say(if (people == 0) "成为本月第一位支持者 · Be this month's first supporter" else "👥 $people 位支持者 supporters", 11.5f, dim, modifier = Modifier.weight(1f)); say("${(part * 100).toInt()}%", 11.5f, Color.White, true) }
                    }
                }
                say("✈️  Telegram: t.me/csasian", 12f, dim, modifier = Modifier.padding(top = 14.dp))
                // Side by side when both fit whole, else one above the other across the card: never one squeezed beside the other.
                Layout({
                    Press("☕ 打开支持页面 Open support page", true) { if (!store.platform.openPage("https://$LINK")) onClose() }
                    Press("稍后 Later", false, Modifier.focusRequester(later), onClose)
                }, Modifier.padding(top = 18.dp).fillMaxWidth()) { (open, then), c ->
                    val gap = 10.dp.roundToPx(); val h = 44.dp.roundToPx()
                    val a = open.maxIntrinsicWidth(h); val b = then.maxIntrinsicWidth(h)
                    if (a + gap + b <= c.maxWidth) {
                        val p = open.measure(Constraints.fixed(a, h)); val q = then.measure(Constraints.fixed(b, h))
                        layout(c.maxWidth, h) { p.place(0, 0); q.place(a + gap, 0) }
                    } else {
                        val p = open.measure(Constraints.fixed(c.maxWidth, h)); val q = then.measure(Constraints.fixed(c.maxWidth, h))
                        layout(c.maxWidth, h * 2 + gap) { p.place(0, 0); q.place(0, h + gap) }
                    }
                }
            }
        }
        val scan = @Composable {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                QrPicture("https://$LINK", if (wide) 170.dp else 148.dp)
                say("用手机扫码 Scan with your phone", 12f, Color.White, true, TextAlign.Center, Modifier.padding(top = 10.dp)); say("☕ $LINK", 11.5f, dim, at = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
            }
        }
        val shape = RoundedCornerShape(22.dp)
        Box(Modifier.widthIn(max = if (wide) 700.dp else 440.dp).background(Brush.linearGradient(listOf(Color(0xFF1A1546), Color(0xFF0E0B24))), shape).border(1.dp, Color(0x4DFF4D57), shape).pointerInput(Unit) { detectTapGestures { } }.scrolls().padding(horizontal = if (wide) 26.dp else 22.dp, vertical = 22.dp).keepsFocus()) {
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) { left(Modifier.weight(1f)); scan() }
            else Column(horizontalAlignment = Alignment.CenterHorizontally) { left(Modifier.fillMaxWidth()); Spacer(Modifier.height(18.dp)); scan() }
        }
    }
}
