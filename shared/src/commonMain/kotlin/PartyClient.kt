package com.cinexdr

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.serialization.json.*

/** A line to a server that stays open. */
interface Socket { fun send(text: String); fun close() }
enum class PartyLine { Connecting, Connected, Lost, Ended }
enum class PartyProblem(val said: String) { Unknown("That code wasn't found. Check it and try again"), Full("That party is full"), Over("The party is over"), Replaced("This device joined the party elsewhere"), Offline("The watch party server can't be reached. Try again"), Removed("The host kicked you out of this party"); val words get() = tr(said) }

/** The connection to one room: keeps the room as it was last told and the two clocks' difference, and comes back by itself. */
class PartyClient(private val platform: Platform, private val scope: CoroutineScope, val code: String, val name: String, val avatar: Int, val hostKey: String? = null, secret: String? = null, private val server: String = PARTY_SERVER) {
    /** Proves that this is the same device after a dropped line; the others only see a hash of it. */
    val secret = secret ?: newSecret()
    var room by mutableStateOf<PartyRoom?>(null); private set
    var line by mutableStateOf(PartyLine.Connecting); private set
    var problem: PartyProblem? = null; private set
    var log by mutableStateOf<List<PartyChat>>(emptyList()); private set
    val chats = MutableSharedFlow<PartyChat>(extraBufferCapacity = 64)
    /** Who, and with what. */
    val reacted = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 64)
    var onRoom: () -> Unit = {}; var onLine: () -> Unit = {}
    private var socket: Socket? = null; private var beat: Job? = null; private var again: Job? = null
    private var attempts = 0; private var lostAt: Long? = null; private var closed = false
    private var offset = 0L; private var bestTrip = Long.MAX_VALUE / 2
    val serverNow get() = platform.now() + offset

    fun open() {
        if (closed) return
        line = PartyLine.Connecting
        var mine: Socket? = null
        val s = platform.socket(server.replaceFirst("http", "ws") + "/v1/rooms/$code/ws", { t -> scope.launch { if (socket === mine) took(t) } }, { c -> scope.launch { if (socket === mine && mine != null) dropped(c) } })
        mine = s; socket = s
        s.send(buildJsonObject { put("t", "hello"); put("secret", secret); put("name", name); put("avatar", avatar); hostKey?.let { put("hostKey", it) } }.toString())
        scope.launch { repeat(4) { ping(); delay(250) } }
        beat?.cancel()
        // Answered without waking the room; the clock now and then.
        beat = scope.launch { var n = 0; while (isActive) { delay(15_000); if (n++ % 8 == 7) ping() else socket?.send(".") } }
    }
    private fun ping() = say { put("t", "ping"); put("c", platform.now()) }
    private fun took(data: String) {
        if (data == "." || closed) return
        val o = runCatching { Json.parseToJsonElement(data) as? JsonObject }.getOrNull() ?: return
        fun long(k: String) = (o[k] as? JsonPrimitive)?.longOrNull
        when ((o["t"] as? JsonPrimitive)?.contentOrNull) {
            "room" -> { val r = PartyRoom.of(o) ?: return; attempts = 0; lostAt = null; val was = line; line = PartyLine.Connected; room = r; if (was != PartyLine.Connected) onLine(); onRoom() }
            "pong" -> {
                val sent = long("c") ?: return; val at = long("s") ?: return
                val trip = platform.now() - sent
                // A slower answer says less; an old quick one fades.
                if (trip <= bestTrip + 5) { bestTrip = trip; offset = at - (sent + trip / 2) } else bestTrip += 20
            }
            "chat" -> { val c = PartyChat.of(o) ?: return; if (log.any { it.n == c.n }) return; kept(listOf(c)); chats.tryEmit(c) }
            "chats" -> kept((o["list"] as? JsonArray).orEmpty().mapNotNull { PartyChat.of(it) })
            // Put out by the host, now or on coming back: not tried again.
            "error" -> if ((o["code"] as? JsonPrimitive)?.contentOrNull == "removed") end(PartyProblem.Removed)
            "react" -> { val from = (o["from"] as? JsonPrimitive)?.contentOrNull; val e = (o["e"] as? JsonPrimitive)?.contentOrNull; if (from != null && e in reactions) reacted.tryEmit(from to e!!) }
        }
    }
    private fun kept(more: List<PartyChat>) { log = (log + more).associateBy { it.n }.values.sortedBy { it.n }.takeLast(50) }
    private fun dropped(code: Int) {
        socket = null; beat?.cancel()
        if (closed) return
        when (code) { 4001 -> end(PartyProblem.Full); 4002 -> end(PartyProblem.Replaced); 4003 -> end(PartyProblem.Over); 4005 -> end(PartyProblem.Removed); else -> retry() }
    }
    private fun retry() {
        val since = lostAt ?: platform.now().also { lostAt = it }
        if (platform.now() - since > 180_000) return end(PartyProblem.Offline)
        line = PartyLine.Lost; onLine()
        val wait = minOf(15, 1 shl minOf(attempts++, 4))
        again?.cancel()
        again = scope.launch {
            delay(wait * 1000L)
            // A room that is gone can't be told apart by the line alone.
            if (exists(platform, code, server) == false) end(PartyProblem.Over) else open()
        }
    }
    private fun end(why: PartyProblem) { problem = why; shut(); line = PartyLine.Ended; onLine() }
    private fun shut() { closed = true; again?.cancel(); beat?.cancel(); val s = socket; socket = null; s?.close() }
    private fun say(f: JsonObjectBuilder.() -> Unit) { socket?.send(buildJsonObject(f).toString()) }
    private fun sayM(t: String, f: JsonObjectBuilder.() -> Unit = {}) = say { put("t", t); put("m", room?.m ?: 0); f() }

    fun state(position: Double, playing: Boolean) = sayM("state") { put("pos", position); put("playing", playing) }
    fun media(m: PartyMedia, position: Double, ready: Boolean) = say { put("t", "media"); put("media", m.json()); put("pos", position); put("playing", true); put("ready", ready) }
    fun cut(c: PartyCut) = sayM("cut") { put("stream", c.stream); put("length", c.length) }
    fun ready() = sayM("ready")
    fun hold() = sayM("wait")
    fun away(on: Boolean) = say { put("t", "away"); put("on", on) }
    fun watching(on: Boolean) = say { put("t", "watching"); put("on", on) }
    fun everyone(on: Boolean) = say { put("t", "control"); put("everyone", on) }
    fun chat(text: String) = say { put("t", "chat"); put("x", text) }
    fun react(e: String) = say { put("t", "react"); put("e", e) }
    /** The host puts [id] out of the room for good. */
    fun kick(id: String) = say { put("t", "kick"); put("id", id) }
    /** For good. */
    fun leave() { if (closed) return; say { put("t", "bye") }; val s = socket; socket = null; closed = true; again?.cancel(); beat?.cancel(); scope.launch { delay(300); s?.close() } }

    companion object {
        fun newSecret() = secureRandom().let { r -> (1..24).map { "abcdefghjkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"[r.nextInt(55)] }.joinToString("") }
        /** A new room's code, and the key that makes this device its host. */
        suspend fun create(platform: Platform, server: String = PARTY_SERVER): Pair<String, String>? = try {
            val a = withTimeout(10_000) { platform.send("$server/v1/rooms", emptyMap(), "") }
            if (!a.ok) null else Json.parseToJsonElement(a.text).jsonObject.let { it["code"]!!.jsonPrimitive.content to it["hostKey"]!!.jsonPrimitive.content }
        } catch (e: TimeoutCancellationException) { null } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        /** What is asked of the Assistant to announce [code] on Discord: who, and what plays (no source, nothing of the device). */
        fun announcement(code: String, name: String, media: PartyMedia?) = buildJsonObject {
            put("code", code); put("name", name)
            if (media != null) { put("title", media.title); if (!media.movie) media.label.removePrefix(media.title).removePrefix("  ·  ").ifEmpty { null }?.let { put("episode", it) }; media.poster?.let { put("poster", it) } }
        }.toString()
        /** The party [code] announced in the watch party channel of CineXDR+'s Discord: null when it was, else why not. */
        suspend fun announce(platform: Platform, code: String, name: String, media: PartyMedia?, server: String = ASSISTANT): String? = try {
            val a = withTimeout(15_000) { platform.send("$server/party", mapOf("content-type" to "application/json"), announcement(code, name, media)) }
            // Posted only when it says so: anything else at that address (an older Assistant, a page in between) is not.
            val o = runCatching { Json.parseToJsonElement(a.text).jsonObject }.getOrNull()
            if (a.ok && o?.get("ok")?.jsonPrimitive?.booleanOrNull == true) null else when (o?.get("error")?.jsonPrimitive?.contentOrNull) {
                "soon" -> tr("This party was announced a few minutes ago")
                "many" -> tr("Too many announcements from here. Try again in an hour")
                "gone", "code" -> PartyProblem.Over.words
                else -> tr("Discord can't be reached. Try again")
            }
        } catch (e: TimeoutCancellationException) { tr("Discord can't be reached. Try again") } catch (e: CancellationException) { throw e } catch (_: Throwable) { tr("Discord can't be reached. Try again") }
        /** Null where it can't be told. */
        suspend fun exists(platform: Platform, code: String, server: String = PARTY_SERVER): Boolean? = try { when (withTimeout(10_000) { platform.send("$server/v1/rooms/$code", emptyMap(), null) }.code) { 200 -> true; 404 -> false; else -> null } } catch (e: TimeoutCancellationException) { null } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
    }
}
