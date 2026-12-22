package com.cinexdr

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/**
 * CineXDR+ Portal: the app is used only with an ID and password the admin gave, and takes its CloudStream repos,
 * Stremio add-ons and keys from the portal (see portal/ in this repo). PORTAL_URL is in AppVersion.kt.
 */
class Portal(private val store: Store) {
    enum class State { Checking, Out, In }
    var state by mutableStateOf(State.Checking); private set
    var message by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false); private set
    /** Who is signed in, and until when (milliseconds; 0 for no end). */
    var user by mutableStateOf(""); private set
    var expires by mutableStateOf(0L); private set
    /** Discover is behind this password (set in the portal); empty for no lock. Shared with the Stremio add-on settings. */
    var discoverPassword by mutableStateOf("Harshit300"); private set
    private val grantWrites = Mutex()
    private var session by mutableStateOf("")
    private var grants by mutableStateOf(emptySet<String>())
    private fun currentGrant() = discoverGrant(session, user, store.saved.profile, discoverPassword)
    val discoverOpen by derivedStateOf { state == State.In && session.isNotEmpty() && currentGrant() in grants }

    fun openDiscover(typed: String): Boolean {
        if (state != State.In || session.isEmpty() || (discoverPassword.isNotEmpty() && typed != discoverPassword)) return false
        grants = grants + currentGrant()
        store.scope.launch { saveGrants() }
        return true
    }

    private suspend fun saveGrants() = grantWrites.withLock {
        try {
            platform.keepSecret("portal-discover", grants.takeIf { it.isNotEmpty() }?.joinToString("\n"))
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { store.notice = tr("Couldn't save access on this device") }
    }

    private suspend fun clearGrants() {
        grants = emptySet()
        saveGrants()
    }

    private val platform get() = store.platform
    private val lax = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** What the portal put here, so that what it takes away goes too: portal's address -> the address the app keeps it under. */
    @Serializable private class Kept(val user: String = "", val expires: Long = 0, val checked: Long = 0,
        val repos: Map<String, String> = emptyMap(), val addons: Map<String, String> = emptyMap(), val discover: String = "Harshit300",
        /** Stremio add-ons added on this phone, by one who knew the password: they stay though the portal didn't give them. */
        val mine: Set<String> = emptySet())
    private var kept = Kept()

    private suspend fun device(): String = platform.secret("portal-device") ?: buildString { repeat(24) { append("abcdefghijkmnpqrstuvwxyz23456789".random()) } }.also { platform.keepSecret("portal-device", it) }
    /** An add-on added (or removed) here behind the password: kept beside the portal's. */
    fun ownAddon(base: String, on: Boolean) = store.scope.launch { keep(Kept(kept.user, kept.expires, kept.checked, kept.repos, kept.addons, kept.discover, if (on) kept.mine + base else kept.mine - base)) }
    private suspend fun keep(k: Kept) { kept = k; platform.write("portal.json", lax.encodeToString(Kept.serializer(), k)) }

    /** Once, as the app starts; then again every so often while it runs. */
    fun start() = store.scope.launch {
        kept = platform.read("portal.json")?.let { runCatching { lax.decodeFromString(Kept.serializer(), it) }.getOrNull() } ?: Kept()
        discoverPassword = kept.discover
        while (!store.ready) delay(50)
        val token = platform.secret("portal-token")
        if (token.isNullOrEmpty()) state = State.Out
        else {
            session = sha256(token)
            grants = platform.secret("portal-discover").orEmpty().lineSequence().filter { it.length == 64 }.toSet()
            // Signed in before: the app opens at once, and the account is checked behind it.
            if (kept.user.isNotEmpty()) { user = kept.user; expires = kept.expires; state = State.In }
            check()
        }
        // One who signs in only now is looked at every so often too. Shut out for want of an answer, sooner: it opens again by itself.
        while (true) {
            delay(if (unanswered) 60_000L else 15 * 60_000L)
            if (state == State.In || unanswered) check()
        }
    }
    /** Shut because the portal couldn't be asked, not because it said no: the sign-in is kept. */
    private var unanswered = false

    private fun url(path: String) = PORTAL_URL.trimEnd('/') + path

    fun login(id: String, password: String) = store.scope.launch {
        if (id.isBlank() || password.isBlank()) { message = tr("Enter your ID and password"); return@launch }
        busy = true; message = null
        try {
            val body = buildJsonObject { put("user", id.trim()); put("password", password); put("device", device()); put("name", platform.deviceName); put("version", APP_VERSION) }.toString()
            val a = withTimeout(25_000) { platform.send(url("/api/app/login"), mapOf("Content-Type" to "application/json"), body, "POST") }
            val o = runCatching { lax.parseToJsonElement(a.text).jsonObject }.getOrNull()
            val token = o?.get("token")?.jsonPrimitive?.contentOrNull
            if (!a.ok || token == null) { message = o?.get("error")?.jsonPrimitive?.contentOrNull ?: tr("Couldn't sign in ({1})", a.code); return@launch }
            clearGrants()
            session = sha256(token)
            platform.keepSecret("portal-token", token)
            unanswered = false
            o["config"]?.jsonObject?.let { apply(it) }
            state = State.In
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { message = tr("The server didn't answer. Check the internet and try again") }
        finally { busy = false }
    }

    fun logout(why: String? = null) = store.scope.launch {
        unanswered = false
        session = ""
        platform.keepSecret("portal-token", null)
        clearGrants()
        message = why; state = State.Out
    }

    /** Asks the portal whether this ID may still be used, and for what it should have. */
    suspend fun check() {
        val token = platform.secret("portal-token") ?: return run { state = State.Out }
        val a = try { withTimeout(25_000) { platform.send(url("/api/app/config"), mapOf("Authorization" to "Bearer $token", "X-Device" to device()), null) } }
            catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        val o = a?.let { runCatching { lax.parseToJsonElement(it.text).jsonObject }.getOrNull() }
        // Signed out only by the portal's own word. A Wi-Fi's sign-in page, a busy server or a page of someone else's in
        // its place says nothing about the ID.
        if (a != null && portalRefused(a.code, o)) { logout(o?.str("error") ?: tr("Signed out")); return }
        if (a == null || !a.ok || o == null || o["user"] !is JsonObject) {
            // Offline: allowed while the ID's time lasts, for up to three days since it was last checked.
            if (portalAllowsOffline(kept.user, kept.expires, kept.checked, platform.now())) { user = kept.user; expires = kept.expires; unanswered = false; state = State.In }
            else { unanswered = true; message = tr("The server didn't answer. Check the internet and try again"); state = State.Out }
            return
        }
        // Signed out while it was asked: stays so.
        if (platform.secret("portal-token") != token) return
        unanswered = false
        apply(o)
        state = State.In
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
    private fun JsonObject.bool(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull ?: false

    /** Puts here what the portal names, and takes away what it no longer does. */
    private suspend fun apply(o: JsonObject) {
        val oldUser = user
        val oldPassword = discoverPassword
        val u = o["user"] as? JsonObject
        user = u?.str("id") ?: kept.user; expires = (u?.get("expires") as? JsonPrimitive)?.longOrNull ?: 0L
        val settings = o["settings"] as? JsonObject ?: JsonObject(emptyMap())
        val locked = (settings["locked"] as? JsonPrimitive)?.booleanOrNull ?: true
        (settings["discoverPassword"] as? JsonPrimitive)?.contentOrNull?.let { discoverPassword = it.trim() }
        if (oldUser != user || oldPassword != discoverPassword) clearGrants()
        val repos = (o["repos"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val addons = (o["addons"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val repoMap = kept.repos.toMutableMap(); val addonMap = kept.addons.toMutableMap()
        run {
            // CloudStream repos.
            val wantRepos = repos.mapNotNull { it.str("url") }
            for (gone in repoMap.keys - wantRepos.toSet()) { store.saved.repos.firstOrNull { it.url == repoMap[gone] }?.let { store.removeRepo(it, true).join() }; repoMap.remove(gone) }
            for (r in repos) {
                val address = r.str("url") ?: continue
                val plugins = (r["plugins"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.let { if (r.bool("installAll")) listOf("all") else it }
                var here = store.saved.repos.firstOrNull { it.url.trimEnd('/') == (repoMap[address] ?: address).trimEnd('/') }
                if (here == null) {
                    val before = store.saved.repos.map { it.url }.toSet()
                    runCatching { store.addRepo(address).await() }
                    here = store.saved.repos.firstOrNull { it.url !in before } ?: store.saved.repos.firstOrNull { it.url.trimEnd('/') == address.trimEnd('/') }
                }
                val repo: Repo = here ?: continue
                repoMap[address] = repo.url
                if (plugins.isNotEmpty()) {
                    val all = plugins.any { it.equals("all", true) }
                    val missing = repo.plugins.filter { p -> (all || plugins.any { it.equals(p.internalName, true) || it.equals(p.name, true) }) && p.status != 0 && store.installed(repo, p) == null }
                    if (missing.isNotEmpty()) store.accept(Link(Gives.List, repo.url, plugins)).join()
                }
                // Only what is approved stays: the others of this repo are taken away.
                if (locked && !r.bool("installAll")) for (i in store.installedOf(repo).filter { i -> plugins.none { it.equals(i.info.internalName, true) || it.equals(i.info.name, true) } }) store.forgetExtension(i).join()
            }
            if (locked) {
                for (r in store.saved.repos.filter { it.url !in repoMap.values }) store.removeRepo(r, true).join()
                // Extensions from no approved repo (added by a link or a file) go too.
                val approved = store.saved.repos.filter { it.url in repoMap.values }
                for (i in store.saved.installed.filter { i -> approved.none { r -> store.installedOf(r).any { it.key == i.key } } }) store.forgetExtension(i).join()
            }

            // Stremio add-ons.
            val wantAddons = addons.mapNotNull { it.str("url") }
            for (gone in addonMap.keys - wantAddons.toSet()) { store.saved.addons.firstOrNull { it.base == addonMap[gone] }?.let { store.removeAddon(it) }; addonMap.remove(gone) }
            for (a in addons) {
                val address = a.str("url") ?: continue
                val base = addonBase(address)
                if (store.saved.addons.none { it.base == base }) runCatching { store.addAddon(address).await() }
                val here = store.saved.addons.firstOrNull { it.base == base } ?: continue
                addonMap[address] = here.base
                val off = a.bool("off")
                if (here.off != off) store.turnAddon(here)
            }
            if (locked) for (a in store.saved.addons.filter { it.base !in addonMap.values && it.base !in kept.mine }) store.removeAddon(a)

            // Keys the admin sets for everyone (debrid, TMDB, subtitles); empty ones are left as they are here.
            val k = settings["keys"] as? JsonObject
            if (k != null) store.setKeys { x -> x.copy(
                rd = k.str("realDebrid") ?: x.rd, ad = k.str("allDebrid") ?: x.ad, torbox = k.str("torbox") ?: x.torbox,
                tmdb = k.str("tmdb") ?: x.tmdb, osKey = k.str("openSubtitles") ?: x.osKey, subdl = k.str("subdl") ?: x.subdl) }
            settings.str("notice")?.let { store.notice = it }
        }
        keep(Kept(user, expires, platform.now(), repoMap, addonMap, discoverPassword, kept.mine))
    }
}

/** Whether the portal itself says this sign-in is over: its own answer, with its own error in it. */
internal fun portalRefused(code: Int, answer: JsonObject?): Boolean =
    (code == 401 || code == 403) && (answer?.get("error") as? JsonPrimitive)?.contentOrNull?.isNotBlank() == true

/** Without an answer: while the ID's time lasts, for three days since it was last checked. */
internal fun portalAllowsOffline(user: String, expires: Long, checked: Long, now: Long): Boolean =
    user.isNotEmpty() && (expires == 0L || expires > now) && now - checked < 3 * 86_400_000L

/** Sign in with the ID and password the admin gave: nothing else of the app opens before. */
@Composable
fun PortalLogin(portal: Portal) {
    val store = LocalStore.current; val type = LocalType.current
    val id = remember { TextFieldState() }; val pass = remember { TextFieldState() }
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    fun go() = portal.login(id.text.toString(), pass.text.toString())
    Box(Modifier.fillMaxSize().ground(), Alignment.Center) {
        if (portal.state != Portal.State.Checking) Column(Modifier.widthIn(max = 420.dp).fillMaxWidth().padding(24.dp).focusGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Txt("CineXDR+", type.hero)
            Txt(tr("Sign in with the ID and password you were given."), type.body, maxLines = 3)
            portal.message?.let { Said(it, false) }
            Field(id, tr("User ID"), Modifier.fillMaxWidth().focusRequester(first), ImeAction.Next) {}
            Field(pass, tr("Password"), Modifier.fillMaxWidth(), ImeAction.Go, hidden = true) { go() }
            Box(Modifier.padding(top = 4.dp)) { Button(if (portal.busy) tr("Signing in…") else tr("Sign in"), Icons.lock, Look.Primary, enabled = !portal.busy) { go() } }
        }
    }
}

/** As 11 Dec 2026, from milliseconds since 1970 (UTC). */
fun portalDate(ms: Long): String {
    var days = ms / 86_400_000L
    // Civil date from days (Howard Hinnant's algorithm).
    days += 719_468; val era = (if (days >= 0) days else days - 146_096) / 146_097; val doe = days - era * 146_097
    val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365; val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153; val d = doy - (153 * mp + 2) / 5 + 1; val m = if (mp < 10) mp + 3 else mp - 9; val y = yoe + era * 400 + (if (m <= 2) 1 else 0)
    return "$d ${listOf("Jan","Feb","Mar","Apr","May","Jun","Jul","Aug","Sep","Oct","Nov","Dec")[(m - 1).toInt()]} $y"
}

/** Discover, behind the portal's password. */
@Composable
fun DiscoverLock(portal: Portal, what: String = tr("Discover")) {
    val type = LocalType.current
    val pass = remember { TextFieldState() }
    var wrong by remember { mutableStateOf(false) }
    fun go() { wrong = !portal.openDiscover(pass.text.toString()) }
    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Txt(tr("{1} is locked", what), type.row)
        Txt(tr("Enter the password to open {1}. Otherwise it is set from the portal.", what), type.body, maxLines = 3)
        if (wrong) Said(tr("Wrong password"), false)
        Field(pass, tr("Password"), Modifier.widthIn(max = 420.dp).fillMaxWidth(), ImeAction.Go, hidden = true) { go() }
        Box { Button(tr("Open"), Icons.unlock, Look.Primary) { go() } }
    }
}
