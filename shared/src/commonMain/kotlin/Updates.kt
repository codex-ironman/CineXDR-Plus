package com.cinexdr

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

/** A newer version on GitHub: its file for this device, if it can put that in place itself. */
@Immutable data class Release(val version: String, val notes: String, val page: String, val url: String?)

/** "0.9.0-beta.2" after "0.9.0-beta.1", "0.9.0" after both. */
fun newerVersion(a: String, b: String): Boolean {
    fun parts(v: String): Pair<List<Int>, List<String>> { val (main, pre) = v.removePrefix("v").split('-', limit = 2).let { it[0] to it.getOrNull(1) }; return main.split('.').map { it.toIntOrNull() ?: 0 } to (pre?.split('.') ?: emptyList()) }
    val (am, ap) = parts(a); val (bm, bp) = parts(b)
    for (i in 0 until maxOf(am.size, bm.size)) { val x = am.getOrElse(i) { 0 }; val y = bm.getOrElse(i) { 0 }; if (x != y) return x > y }
    if (ap.isEmpty() || bp.isEmpty()) return ap.isEmpty() && bp.isNotEmpty()
    for (i in 0 until maxOf(ap.size, bp.size)) {
        val x = ap.getOrNull(i) ?: return false; val y = bp.getOrNull(i) ?: return true
        val xn = x.toIntOrNull(); val yn = y.toIntOrNull()
        val c = if (xn != null && yn != null) xn.compareTo(yn) else x.compareTo(y)
        if (c != 0) return c > 0
    }
    return false
}

/** CineXDR+'s own updates: checked via the portal and put in place by the app where the device allows it. */
class Updates(private val store: Store, private val platform: Platform, private val scope: CoroutineScope) {
    var found by mutableStateOf<Release?>(null); private set
    var checking by mutableStateOf(false); private set
    /** 0 to 1 while it comes down; -1 otherwise. */
    var part by mutableFloatStateOf(-1f); private set
    var said by mutableStateOf<String?>(null); private set
    private var checkedSuccessfully = false
    private val json = Json { ignoreUnknownKeys = true }

    /** Null when there is nothing newer; what went wrong comes as [said]. */
    suspend fun check(): Release? {
        if (checking || part >= 0f) return found
        checking = true; checkedSuccessfully = false; said = null
        try {
            val a = withTimeoutOrNull(20_000) { platform.send(platform.updatesFrom ?: "${PORTAL_URL.trimEnd('/')}/api/app/releases", mapOf("Accept" to "application/vnd.github+json", "User-Agent" to "CineXDR/$APP_VERSION"), null) }
                ?: run { said = tr("The update server can't be reached"); return null }
            if (a.code == 404) { found = null; said = tr("You have the newest version"); return null }
            if (a.code !in 200..299) { said = tr("The update server answered {1}", a.code); return null }
            val all = json.parseToJsonElement(a.text).jsonArray.map { it.jsonObject }.filter { it["draft"]?.jsonPrimitive?.booleanOrNull != true }
            val best = all.mapNotNull { o -> o["tag_name"]?.jsonPrimitive?.contentOrNull?.removePrefix("v")?.let { it to o } }.filter { newerVersion(it.first, APP_VERSION) }.maxWithOrNull { x, y -> if (newerVersion(x.first, y.first)) 1 else if (newerVersion(y.first, x.first)) -1 else 0 }
            if (best == null) { checkedSuccessfully = true; found = null; said = tr("You have the newest version"); return null }
            val (v, o) = best
            val files = o["assets"]?.jsonArray.orEmpty().mapNotNull { x -> x.jsonObject.let { (it["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null) to (it["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null) } }.toMap()
            val mine = platform.updateFile(files.keys.toList())
            // A release can appear while Actions is still uploading the APKs.
            if (platform.androidHost && mine == null) {
                said = tr("Waiting for the Android update file")
                return null
            }
            val r = Release(v, o["body"]?.jsonPrimitive?.contentOrNull.orEmpty(), o["html_url"]?.jsonPrimitive?.contentOrNull ?: "https://github.com/$APP_REPO/releases", mine?.let { files[it] })
            checkedSuccessfully = true; found = r; said = tr("CineXDR+ {1} is out", v)
            return r
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { said = tr("The update server can't be reached"); return null } finally { checking = false }
    }

    /** Each foreground session checks immediately. Retry a failed or incomplete response once. */
    suspend fun foreground() {
        while (currentCoroutineContext().isActive) {
            if (!checking && part < 0f && check() == null && !checkedSuccessfully) {
                delay(30_000)
                check()
            }
            delay(15 * 60_000L)
        }
    }

    /** Downloads it and puts it in place; where that can't be done here, its page. */
    fun install(r: Release) {
        val url = r.url ?: run { platform.openPage(r.page); return }
        if (part >= 0f) return
        part = 0f; said = tr("Downloading the update")
        scope.launch {
            val error = try { platform.update(url) { p -> scope.launch { if (part >= 0f) part = p.coerceIn(0f, 1f) } } } catch (e: CancellationException) { throw e } catch (t: Throwable) { t.message ?: tr("The update didn't download") }
            part = -1f
            if (error != null) { said = error; store.notice = error } else said = tr("CineXDR+ {1} is out", r.version)
        }
    }

    /** At most once a day, a while after the app opens; each version is offered once, then waits in Settings. */
    fun quietly(offer: (Release) -> Unit) = scope.launch {
        delay(15_000)
        val last = platform.read("updates.txt")?.lines().orEmpty()
        val at = last.getOrNull(0)?.toLongOrNull() ?: 0L; val offered = last.getOrNull(1).orEmpty()
        if (platform.now() - at < 20 * 3600_000L && platform.updatesFrom == null) { if (offered.isNotEmpty() && newerVersion(offered, APP_VERSION)) check(); return@launch }
        val r = check()
        platform.write("updates.txt", "${platform.now()}\n${r?.version ?: offered}")
        if (r != null && r.version != offered) offer(r)
    }
}

/** What a release's notes say of it, as the update sheet shows them: their first lines, then each part's points. */
@Immutable data class ReleaseNotes(val lead: String?, val parts: List<NotesPart>)
@Immutable data class NotesPart(val heading: String, val points: List<NotePoint>)
/** "- **Name:** what it does": [name] is null for a point without one; [runsOn] where the name begins its sentence ("**Live TV on Home** shows again"). */
@Immutable data class NotePoint(val name: String?, val text: String, val runsOn: Boolean = false)

/** Parts of a release's notes that are for the download page, not for an app already installed. */
private val notForTheApp = setOf("which file?", "licences", "licenses", "privacy")

/**
 * A release's notes (dist/v…/NOTES.md, as GitHub has them) read for the app: links, code marks and bold marks taken
 * out, the line on updating by itself left off (this is that), and only the parts that say what changed.
 */
fun releaseNotes(md: String): ReleaseNotes {
    fun plain(s: String) = s.replace(Regex("""\[([^\]]+)]\([^)]*\)"""), "$1").replace("`", "").replace("**", "").replace("__", "").trim()
    var lead: String? = null
    val parts = ArrayList<NotesPart>()
    var heading: String? = null; var points = ArrayList<NotePoint>()
    fun end() { heading?.let { h -> if (points.isNotEmpty() && h.lowercase() !in notForTheApp) parts += NotesPart(h, points) }; points = ArrayList() }
    for (raw in md.lines()) {
        val line = raw.trim()
        if (line.isEmpty()) continue
        val whole = Regex("""^(?:#{1,6}\s+(.+?)|\*\*([^*]+?)\*\*:?)$""").find(line)
        when {
            whole != null -> { end(); heading = plain(whole.groupValues[1].ifEmpty { whole.groupValues[2] }).trimEnd(':') }
            line.startsWith("- ") || line.startsWith("* ") -> if (heading != null) {
                val b = line.drop(2).trim()
                val named = Regex("""^\*\*(.+?)\*\*(:?)\s*(.*)$""").find(b)
                val name = named?.groupValues?.get(1)?.let(::plain)?.trim()
                val rest = named?.groupValues?.get(3)?.let(::plain)
                val colon = named != null && (named.groupValues[2] == ":" || name!!.endsWith(":"))
                points += when {
                    name == null || rest.isNullOrEmpty() -> NotePoint(null, plain(b))
                    colon -> NotePoint(name.trimEnd(':').trim(), rest.replaceFirstChar { it.uppercaseChar() })
                    else -> NotePoint(name, rest, runsOn = true)
                }
            }
            heading == null && lead == null -> lead = plain(line).let { l -> Regex("""\s*Already on [^?]*\?.*$""").replace(l, "") }.trim().ifEmpty { null }
        }
    }
    end()
    return ReleaseNotes(lead, parts)
}

/** A part's heading in the person's language where it is one the notes always have. */
fun notesHeading(h: String) = when (h.lowercase()) { "new" -> tr("New"); "fixed" -> tr("Fixed"); else -> h }

/** What a new version brings, and the way to it. */
fun updateSheet(store: Store, r: Release): Sheet {
    val notes = releaseNotes(r.notes).takeIf { it.lead != null || it.parts.isNotEmpty() }
    return Sheet(tr("CineXDR+ {1} is out", r.version), null, listOf(
        (if (r.url != null) tr("Update now") else tr("Open the download page")) to { store.selfUpdate.install(r) },
        tr("Later") to {},
    ), notes = notes)
}

/** Said by a computer that can't put the new one in its place. */
fun cantUpdateHere() = tr("This copy of CineXDR+ can't update itself. Download the new one from GitHub")
fun cantWriteHere() = tr("CineXDR+ can't write where it is kept. Download the new one from GitHub")
/** On Android, once the new version is in place. */
fun updatedNote() = tr("Updated. Tap to open")
