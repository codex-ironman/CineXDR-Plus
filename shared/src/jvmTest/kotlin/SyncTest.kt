package com.cinexdr

import androidx.compose.runtime.Composable
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

class SyncTest {
    /** As sync-worker/worker.js does it. */
    private class Server {
        class E(val kind: String, val key: String, val at: Long, val deleted: Boolean, val data: JsonElement?, val seq: Long)
        val spaces = HashMap<String, LinkedHashMap<String, E>>(); val seqs = HashMap<String, Long>(); val pins = HashMap<String, String?>(); var down = false; var asked = 0
        fun answer(url: String, h: Map<String, String>, body: String?): Answer {
            asked++; if (down) throw java.io.IOException("down")
            val code = h["authorization"]?.removePrefix("Bearer "); val path = url.substringAfter("workers.dev")
            fun a(s: String, c: Int = 200) = Answer(c, s.encodeToByteArray())
            if (path == "/v1/spaces") { spaces.getOrPut(code!!) { LinkedHashMap() }; seqs.putIfAbsent(code, 0); return a("{}") }
            if (path == "/v1/pair") { pins["123456"] = null; return a("""{"pin":"123456"}""") }
            if (path.startsWith("/v1/pair/")) { val p = path.substringAfterLast('/'); if (p !in pins) return a("{}", 404); if (body != null) { pins[p] = code; return a("{}") }; return a(pins[p]?.let { """{"code":"$it"}""" } ?: """{"waiting":true}""") }
            val space = spaces[code] ?: return a("{}", 404)
            if (path.startsWith("/v1/changes")) { val since = path.substringAfter("since=").toLong(); return a(buildJsonObject { put("seq", seqs[code]!!); put("entries", buildJsonArray { for (e in space.values.filter { it.seq > since }.sortedBy { it.seq }) add(buildJsonObject { put("kind", e.kind); put("key", e.key); put("updatedAt", e.at); put("deleted", e.deleted); put("data", e.data ?: JsonNull) }) }) }.toString()) }
            if (path == "/v1/push") { val seq = seqs[code]!! + 1; seqs[code!!] = seq; for (x in Json.parseToJsonElement(body!!).jsonObject["entries"]!!.jsonArray.map { it.jsonObject }) put(code, x["kind"]!!.jsonPrimitive.content, x["key"]!!.jsonPrimitive.content, x["updatedAt"]!!.jsonPrimitive.long, x["data"].takeIf { x["deleted"]!!.jsonPrimitive.boolean.not() }, seq); return a("{}") }
            return a("{}", 404)
        }
        fun put(code: String, kind: String, key: String, at: Long, data: JsonElement?, seq: Long = (seqs[code]!! + 1).also { seqs[code] = it }) { val s = spaces[code]!!; if ((s["$kind|$key"]?.at ?: 0) < at) s["$kind|$key"] = E(kind, key, at, data == null, data, seq) }
        fun get(code: String, id: String) = spaces[code]!![id]
    }
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private class Device(real: Platform, val server: Server, val files: HashMap<String, String> = HashMap()) : Platform by real {
        /** What the web answers. */
        val pages = HashMap(web)
        override suspend fun read(name: String) = files[name]
        override suspend fun write(name: String, text: String) { files[name] = text }
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = server.answer(url, headers, body)
        override suspend fun fetch(url: String) = pages[url] ?: "{}"
        override suspend fun follow(url: String) = url to fetch(url)
        val secrets = HashMap<String, String>()
        override suspend fun secret(name: String) = secrets[name]
        override suspend fun keepSecret(name: String, text: String?) { if (text == null) secrets.remove(name) else secrets[name] = text }
        override suspend fun engine(request: String) = """{"id":1,"result":{"providers":[{"name":"Kisskh Asia","hasMainPage":true,"sections":[]}]}}"""
        override suspend fun download(url: String, name: String) = if (url.startsWith("https://m/")) "m:$url" else if (url == anime) anime else "p"
        /** A music source's file: docs/music's example, whatever its address. */
        override suspend fun readBytes(path: String) = if (path.startsWith("m:")) java.io.File("../docs/music/archive.js").readBytes() else null
        override suspend fun delete(path: String) {}
        override suspend fun tip(path: String) = ""
        // A manga extension with one source.
        var canRead = true
        override val reads get() = canRead
        val mangaAsked = ArrayList<String>()
        /** What the host answers: an Aniyomi extension's sources where the request names one ([anime]'s path). */
        var anime = "o.apk"
        override suspend fun manga(request: String): String { mangaAsked += request
            if ("\"index\"" in request && "/y/" in request) return """{"result":{"name":"Y","anime":true,"extensions":[{"package":"eu.kanade.tachiyomi.animeextension.all.onsen","name":"Onsen","apk":"o.apk","version":0,"lang":"all"}]}}"""
            return if (anime in request) """{"result":{"name":"Onsen","anime":true,"sources":[{"id":"7","name":"AnimeOnsen","lang":"all","anime":true,"latest":false,"settings":true}]}}"""
            else """{"result":{"name":"Asura","sources":[{"id":"9","name":"Asura Scans","lang":"en","latest":true}]}}""" }
        /** The engine's stores of preferences; [running]: what is set waits for its next start, as on a computer. */
        val prefs = HashMap<String, Map<String, String>>(); var running = false; val waiting = HashMap<String, Map<String, String?>>()
        override suspend fun extensionPrefs() = prefs.mapValues { (s, m) -> m.toMutableMap().also { n -> waiting[s]?.forEach { (k, v) -> if (v == null) n.remove(k) else n[k] = v } } }
        override suspend fun setExtensionPrefs(store: String, values: Map<String, String?>): Boolean {
            if (running) { waiting[store] = waiting[store].orEmpty() + values; return false }
            prefs[store] = prefs[store].orEmpty().toMutableMap().also { n -> values.forEach { (k, v) -> if (v == null) n.remove(k) else n[k] = v } }; return true
        }
        var clock = 1_000_000L
        override fun now() = clock
    }
    private val list = Repo("https://l/repo.json", "L")
    companion object {
        val web = mapOf("https://l/repo.json" to """{"name":"L","pluginLists":["https://l/plugins.json"]}""", "https://l/plugins.json" to """[{"internalName":"Kisskh","name":"Kisskh","url":"u","version":1}]""",
            "https://add.on/manifest.json" to """{"id":"a","name":"Add","version":"1","resources":["stream"],"types":["movie"]}""", "https://n/list.json" to """{"name":"N","scrapers":[{"id":"x","name":"X","filename":"x.js"},{"id":"y","name":"Y","filename":"y.js"}]}""",
            "https://m/list.json" to """{"name":"M","music":[{"id":"archive","name":"Internet Archive","url":"archive.js","version":1}]}""")
    }
    private suspend fun device(server: Server, files: HashMap<String, String> = HashMap(), install: Boolean = true): Pair<Store, Device> {
        val d = Device(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), server, files); val s = Store(d, scope); s.start().join()
        if (install) s.toggleInstall(PluginInfo("Kisskh", "Kisskh", "u"), list).join()
        return s to d
    }
    private val t = Title("A drama", "https://k/1", "Kisskh/Kisskh Asia", poster = "p.jpg", type = "AsianDrama")
    private fun ep(n: Int) = Episode("Ep $n", 1, n, """{"id":$n}""", null, null, null)
    private val provider = "cs3:" + sha1("https://l/repo.json").take(10) + "/Kisskh/Kisskh Asia"

    /** Music's lists and the sources turned on from them: added on one device, fetched and turned on by the other; taken away there, here too. */
    @Test fun musicLists() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        assertNull(a.music.addList("https://m/list.json")); val l = a.saved.musicLists.single()
        a.music.install(l.sources.single(), l)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        // What B fetches by itself, after the entries came.
        repeat(20) { if (b.saved.musicPlugins.isEmpty()) { b.takeKit(); delay(50) } }
        assertEquals(listOf("https://m/list.json"), b.saved.musicLists.map { it.url })
        assertEquals(listOf("archive"), b.saved.musicPlugins.map { it.info.id })
        assertTrue(b.music.sources.all().any { it.name == "Internet Archive" })
        // Turned off on B: off on A too; the list taken away on A: gone from B.
        db.clock += 5000; b.music.uninstall(b.saved.musicPlugins.single()); b.sync.run(); a.sync.run(); a.takeKit()
        assertTrue(a.saved.musicPlugins.isEmpty()); assertEquals(1, a.saved.musicLists.size)
        da.clock += 9000; a.music.removeList(a.saved.musicLists.single()); a.sync.run(); b.sync.run(); b.takeKit()
        assertTrue(b.saved.musicLists.isEmpty())
    }

    /** Liked songs, playlists (their order, a song taken out, one deleted), artists followed and what was played lately go both ways. */
    @Test fun music() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        fun song(n: Int) = Song("$n", "Song $n", "audius", "Artist", "a1")
        a.music.like(song(1)); a.music.like(song(2))
        val road = a.music.newList("Road trip", listOf(song(3), song(4), song(5)))
        a.music.follow(MusicItem(MusicKind.Artist, "a1", "Artist", "audius")); a.music.follow(MusicItem(MusicKind.Album, "al", "An album", "audius"))
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        // Nothing readable on the server.
        assertTrue(server.spaces.values.single().values.none { "Road trip" in it.data.toString() || "Song 1" in it.data.toString() })
        assertEquals(listOf("1", "2").toSet(), b.saved.music.liked.map { it.id }.toSet())
        assertEquals(listOf("3", "4", "5"), b.saved.music.lists.single { it.id == road }.songs.map { it.id }); assertEquals("Road trip", b.saved.music.lists.single().name)
        assertEquals(1, b.saved.music.following.size); assertEquals(1, b.saved.music.kept.size)
        // Changed on b: a song out, two moved, renamed, one unliked, a new list; back on a.
        db.clock += 5000; b.music.removeFrom(road, 0); b.music.moveIn(road, 1, 0); b.music.rename(road, "Long drive"); b.music.like(song(1), false); val other = b.music.newList("Gym"); b.sync.run(); a.sync.run()
        assertEquals(listOf("5", "4"), a.saved.music.lists.single { it.id == road }.songs.map { it.id }); assertEquals("Long drive", a.saved.music.lists.single { it.id == road }.name)
        assertEquals(listOf("2"), a.saved.music.liked.map { it.id }); assertTrue(a.saved.music.lists.any { it.id == other })
        // Deleted on a, gone on b; played on a, there on b.
        da.clock += 9000; a.music.deleteList(road); a.music.player.play(listOf(song(9))); a.sync.run(); b.sync.run()
        assertFalse(b.saved.music.lists.any { it.id == road })
    }

    @Test fun twoDevices() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        a.watched(t, ep(3), 300_000, 1_000_000); a.toggleSaved(t); a.saveProfile(null, "Ann", 5, Room.Pink, Accent.Pink, "1234", true); a.setKeys { it.copy(subdl = "secret-key") }
        assertNull(a.sync.create()); val code = a.sync.state.code!!; assertEquals(20, code.length)
        // Nothing readable of a key is on the server, nor the code.
        assertFalse(server.get(code, "k|player_subdl_key")!!.data.toString().contains("secret"))
        assertEquals("That code wasn't found. Check it and try again", b.sync.join("AAAA-AAAA-AAAA-AAAA-AAAA")); assertFalse(b.sync.on)
        assertNull(b.sync.join(prettyCode(code).lowercase()))
        assertEquals(listOf(300_000L), b.saved.history.map { it.positionMs }); assertEquals(3, b.saved.history[0].number); assertEquals("""{"id":3}""", b.saved.history[0].data); assertTrue(b.isSaved(t)); assertEquals(.3f, b.marks(t)["1:3"]!!, .02f)
        assertEquals("secret-key", b.saved.keys.subdl); val ann = b.profiles[1]; assertEquals("Ann", ann.name); assertTrue(ann.opens("1234")); assertEquals(Room.Pink, ann.room)
        // On from there, and back.
        db.clock += 5000; b.watched(t, ep(4), 100_000, 1_000_000); b.sync.run(); da.clock += 6000; a.sync.run()
        assertEquals(4, a.saved.history.single().number); assertEquals(setOf("1:3", "1:4"), a.marks(t).keys)
        // The older of two changes gives way.
        server.down = true; db.clock += 1000; b.watched(t, ep(5), 10_000, 1_000_000); b.sync.run(); assertNotNull(b.sync.error); server.down = false
        da.clock = db.clock + 1000; a.watched(t, ep(6), 20_000, 1_000_000); a.sync.run(); b.sync.run(); a.sync.run(); assertNull(b.sync.error)
        assertEquals(6, a.saved.history.single().number); assertEquals(6, b.saved.history.single().number)
        // Removed on one, gone on both; nothing sent for nothing.
        db.clock = da.clock + 1000; b.forget(t); b.toggleSaved(t); b.sync.run(); a.sync.run(); assertTrue(a.saved.history.isEmpty()); assertFalse(a.isSaved(t))
        val asked = server.asked; a.sync.run(); assertEquals(asked + 1, server.asked)
        // While the app is open: a minute apart when there is nothing to send, at once when there is.
        a.sync.turn(); val turned = server.asked; da.clock += 20_000; a.sync.turn(); assertEquals(turned, server.asked)
        a.watched(t, ep(2), 10_000, 1_000_000); a.sync.turn(); assertTrue(server.asked > turned); assertTrue(a.sync.state.pending.isEmpty())
        val sent = server.asked; da.clock += 61_000; a.sync.turn(); assertEquals(sent + 1, server.asked)
        a.forget(t); a.sync.run()
        // Another profile's things go to that profile.
        db.clock += 1000; b.enter(ann.id); withTimeout(3000) { while (b.profile.id != ann.id) delay(5) }
        b.watched(t, ep(1), 50_000, 1_000_000); b.sync.run(); a.sync.run(); assertTrue(a.saved.history.isEmpty()); assertEquals(1, a.shelfOf(ann.id).history.single().number)
        db.clock += 1000; b.setPrefs { it.copy(room = Room.Forest) }; b.sync.run(); a.sync.run(); assertEquals(Room.Forest, a.profiles[1].room)
        db.clock += 1000; b.removeProfile(ann.id); withTimeout(3000) { while (b.profiles.size > 1) delay(5) }; b.sync.run(); a.sync.run(); assertEquals(1, a.profiles.size)
        // Started again it goes on where it was.
        delay(100); val (c, _) = device(server, db.files, install = false); assertTrue(c.sync.on); assertEquals(b.sync.state.cursor, c.sync.state.cursor)
        // Stopped, it keeps what it has.
        a.watched(t, ep(2), 10_000, 1_000_000); a.sync.stop(); assertEquals(1, a.saved.history.size); a.forget(t); b.sync.run()
    }
    /** Manga goes between CineXDR+ devices in entries of their own, sealed, whole: SkyStream Dev never sees it. */
    @Test fun manga() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        val books = Repo("https://k/index.pb", "K", manga = true); val ext = PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga"), jar = "a.jar")
        a.toggleInstall(ext, books).join(); b.toggleInstall(ext, books).join()
        val m = Title("Overgeared", "/series/overgeared", "asura/Asura Scans", "c.jpg", type = "Manga")
        val ch = Episode("Chapter 3", null, 3, """{"url":"/c/3"}""", null, null, null)
        a.watched(m, ch, 5, 13); a.toggleSaved(m)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        // Nothing of it in SkyStream Dev's entries, nor readable anywhere.
        assertFalse(server.spaces[code]!!.values.any { "overgeared" in it.data.toString().lowercase() })
        assertNull(b.sync.join(code))
        val p = b.saved.history.single(); assertEquals("Manga", p.title.type); assertEquals(5L to 13L, p.positionMs to p.durationMs); assertEquals(ch.data, p.data)
        assertTrue(b.isSaved(m)); assertEquals(5 / 13f, b.marks(m)["1:3"]!!, .02f)
        // Read on, and back; removed on one, gone on both.
        db.clock += 5000; b.watched(m, ch, 9, 13); b.sync.run(); da.clock += 6000; a.sync.run(); assertEquals(9L, a.saved.history.single().positionMs)
        db.clock = da.clock + 1000; b.forget(m); b.toggleSaved(m); b.sync.run(); a.sync.run(); assertTrue(a.saved.history.isEmpty()); assertFalse(a.isSaved(m))
    }
    /** Collections of one's own go between CineXDR+ devices, sealed: names, titles in and out, renamed, deleted. */
    @Test fun collections() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        val t2 = t.copy(name = "A film", url = "https://k/2", type = "Movie")
        val id = a.newCollection("Weekend", t); a.toggleIn(id, t2)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertFalse(server.spaces[code]!!.values.any { "Weekend" in it.data.toString() })
        assertNull(b.sync.join(code))
        assertEquals(listOf("Weekend"), b.saved.collections.map { it.name }); assertEquals(setOf(t.key, t2.key), b.saved.collections[0].items.map { it.key }.toSet())
        // Out, renamed, a new one, on the other.
        db.clock += 1000; b.toggleIn(id, t); b.renameCollection(id, "Films"); val id2 = b.newCollection("Later", t2); b.sync.run(); a.sync.run()
        assertEquals(listOf("Films" to listOf(t2.key), "Later" to listOf(t2.key)), a.saved.collections.map { it.name to it.items.map { x -> x.key } })
        // Deleted on one, gone on both.
        da.clock = db.clock + 1000; a.deleteCollection(id); a.sync.run(); b.sync.run()
        assertEquals(listOf(id2), b.saved.collections.map { it.id })
        // What was only in it stays saved, on both.
        db.clock += 1000; val id3 = b.newCollection("Only", t); if (b.isSaved(t)) b.toggleSaved(t); assertFalse(b.isSaved(t)); b.deleteCollection(id3); assertTrue(b.isSaved(t)); b.sync.run(); a.sync.run(); assertTrue(a.isSaved(t))
    }
    /** What brings titles goes between CineXDR+ devices: lists, the extensions installed from them, add-ons, Nuvio lists, playlists and keys; added, changed and taken away. */
    @Test fun extensions() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        assertTrue(a.addRepo("https://l/repo.json").await()); val repo = a.saved.repos.single(); a.toggleInstall(repo.plugins.single(), repo).join()
        assertTrue(a.addAddon("https://add.on").await()); assertTrue(a.addNuvio("https://n/list.json").await()); a.turn(a.saved.nuvio.single(), a.saved.nuvio.single().scrapers[1])
        a.setPlaylists { it + Playlist("https://tv/x.m3u", "TV") }; a.setKeys { it.copy(rd = "rd-secret") }
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertFalse(server.spaces[code]!!.values.any { "add.on" in it.data.toString() || "rd-secret" in it.data.toString() })
        // B had a list of its own: both end with both.
        db.pages["https://m/repo.json"] = """{"name":"M","pluginLists":["https://m/p.json"]}"""; db.pages["https://m/p.json"] = "[]"; da.pages["https://m/repo.json"] = db.pages["https://m/repo.json"]!!; da.pages["https://m/p.json"] = "[]"
        assertTrue(b.addRepo("https://m/repo.json").await())
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(setOf("https://l/repo.json", "https://m/repo.json"), b.saved.repos.map { it.url }.toSet()); assertEquals(listOf("Kisskh"), b.saved.installed.map { it.info.internalName }); assertEquals("https://l/repo.json", b.saved.installed[0].repo)
        assertEquals(listOf("https://add.on"), b.saved.addons.map { it.base }); assertEquals(listOf("y"), b.saved.nuvio.single().turned); assertEquals(listOf("TV"), b.saved.playlists.map { it.name }); assertEquals("rd-secret", b.saved.keys.rd)
        assertTrue(b.sources.any { it.name == "Kisskh Asia" })
        a.sync.run(); a.takeKit(); assertEquals(2, a.saved.repos.size)
        // Changed on one, the same on the other; nothing comes back that wasn't changed.
        db.clock += 1000; b.turnAddon(b.saved.addons.single()); b.turn(b.saved.nuvio.single(), b.saved.nuvio.single().scrapers[0]); b.setPlaylists { l -> l.map { it.copy(name = "Telly") } }; b.sync.run(); a.sync.run(); a.takeKit()
        assertTrue(a.saved.addons.single().off); assertEquals(setOf("x", "y"), a.saved.nuvio.single().turned.toSet()); assertEquals("Telly", a.saved.playlists.single().name)
        val pending = a.sync.state.pending.size; a.takeKit(); assertEquals(pending, a.sync.state.pending.size)
        // Taken away on one, gone from the other.
        da.clock = db.clock + 1000; a.forgetExtension(a.saved.installed.single()).join(); a.removeRepo(a.saved.repos.first { it.url == "https://m/repo.json" }, false).join(); a.removeAddon(a.saved.addons.single()); a.removeNuvio(a.saved.nuvio.single()); a.setPlaylists { emptyList() }
        a.sync.run(); b.sync.run(); b.takeKit()
        assertTrue(b.saved.installed.isEmpty()); assertEquals(listOf("https://l/repo.json"), b.saved.repos.map { it.url }); assertTrue(b.saved.addons.isEmpty()); assertTrue(b.saved.nuvio.isEmpty()); assertTrue(b.saved.playlists.isEmpty())
        // Put back on the other, back here too.
        db.clock = da.clock + 1000; val r = b.saved.repos.single(); b.toggleInstall(r.plugins.single(), r).join(); b.sync.run(); a.sync.run(); a.takeKit(); assertEquals(listOf("Kisskh"), a.saved.installed.map { it.info.internalName })
    }
    /** Live TV: a playlist kept from a file goes in pieces and is put together whole; the row on Home, its order and what is left out, as last set. */
    @Test fun live() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        val m3u = "#EXTM3U\n" + (1..900).joinToString("") { "#EXTINF:-1 group-title=\"News\",Channel $it 中文\nhttp://tv.example/$it.m3u8\n" }
        assertTrue(m3u.length > 50_000)
        assertEquals("900 channels", a.live.addFile(m3u)); val kept = a.saved.playlists.single()
        a.setPrefs { it.copy(livePinned = listOf("live|http://tv.example/3.m3u8", "live|http://tv.example/1.m3u8"), liveHidden = setOf("live|http://tv.example/2.m3u8"), liveOff = setOf("x/y")) }
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertTrue(server.spaces[code]!!.keys.count { it.startsWith("k|SLf|") } >= 3); assertFalse(server.spaces[code]!!.values.any { "Channel 5" in it.data.toString() })
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(listOf(kept), b.saved.playlists); assertEquals(m3u, db.files[kept.url.removePrefix("kept:")])
        assertEquals(a.prefs.livePinned, b.prefs.livePinned); assertEquals(setOf("live|http://tv.example/2.m3u8"), b.prefs.liveHidden); assertEquals(setOf("x/y"), b.prefs.liveOff)
        assertTrue(db.files.filterKeys { it.startsWith("syncpart-") }.values.all { it.isEmpty() })
        // Its pieces don't go up again from there.
        val asked = server.asked; b.sync.run(); assertEquals(asked + 1, server.asked)
        // Moved on one, the same on the other.
        db.clock += 1000; b.setPrefs { it.copy(livePinned = it.livePinned.reversed(), liveHome = false) }; b.sync.run(); a.sync.run(); a.takeKit()
        assertEquals(listOf("live|http://tv.example/1.m3u8", "live|http://tv.example/3.m3u8"), a.prefs.livePinned); assertFalse(a.prefs.liveHome)
        // Round channels are the person's look: chosen on one, the same on the other, and in a backup.
        db.clock += 1000; b.setPrefs { it.copy(liveRound = true) }; b.sync.run(); a.sync.run(); a.takeKit()
        assertTrue(a.prefs.liveRound); assertTrue(parseBackup(b.backup())!!.saved.prefs.liveRound)
        // A group of the person's own, chosen for the row: there on the other, the row its channels in its order.
        da.clock = db.clock + 1000; a.live.start(); while (a.live.channels.isEmpty() || a.live.loading) delay(20)
        val ch = a.live.channels.first { it.title.name == "Channel 7 中文" }; val id = a.live.newGroup("My fave channels", ch)
        a.live.toggleIn(id, a.live.channels.first { it.title.name == "Channel 2 中文" }); a.setPrefs { it.copy(liveRowFrom = id) }
        assertEquals(listOf("Channel 7 中文", "Channel 2 中文"), a.live.row().map { it.title.name })
        a.sync.run(); b.sync.run(); b.takeKit()
        assertEquals(a.prefs.liveGroups, b.prefs.liveGroups); assertEquals(id, b.prefs.liveRowFrom)
        assertFalse(server.spaces[code]!!.values.any { "My fave channels" in it.data.toString() })
        // Arranged on the other: the group's order, not what is kept on Home.
        db.clock = da.clock + 1000; b.live.arrange(b.prefs.liveGroups.single().keys.reversed()); b.sync.run(); a.sync.run(); a.takeKit()
        assertEquals(listOf("Channel 2 中文", "Channel 7 中文"), a.live.row().map { it.title.name }); assertEquals(listOf("live|http://tv.example/1.m3u8", "live|http://tv.example/3.m3u8"), a.prefs.livePinned)
        // An entry from a version without groups leaves them be.
        assertNull(liveGroupsOf(Json.parseToJsonElement("{\"home\":true,\"pinned\":[]}").jsonObject)); assertEquals(a.prefs.liveGroups, liveGroupsOf(Json.parseToJsonElement(liveEntry(a.prefs)).jsonObject))
        // Deleted on one: gone from the other, and its row back to what is kept on Home.
        da.clock = db.clock + 1000; a.live.deleteGroup(id); a.sync.run(); b.sync.run(); b.takeKit()
        assertTrue(b.prefs.liveGroups.isEmpty()); assertEquals("", b.prefs.liveRowFrom)
        // Taken away on one: gone from the other, its file and pieces with it.
        da.clock = db.clock + 1000; a.live.remove(kept); a.sync.run(); b.sync.run(); b.takeKit()
        assertTrue(b.saved.playlists.isEmpty()); assertEquals("", db.files[kept.url.removePrefix("kept:")]); assertTrue(server.spaces[code]!!.values.filter { it.key.startsWith("SLf|") }.all { it.deleted })
    }
    /**
     * A profile's own picture: its file goes in sealed pieces and is put together whole on the other device; changed on one, the
     * other's too, the old one's file and pieces gone; taken away, the built-in picture again. A backup carries it.
     */
    @Test fun photos() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        fun Store.wear(photo: String?) { val p = profile; val (r, c) = lookOf(p); saveProfile(p, "Sam", 7, r, c, null, p.pin != null, p.password, null, photo) }
        // As large as a moving GIF may be: in many pieces.
        val gif = kotlin.io.encoding.Base64.encode(ByteArray(GIF_MOST) { (it * 31 % 251).toByte() })
        val first = a.keepPhoto(gif)!!; a.wear(first)
        assertEquals(first, a.profile.photo); assertEquals(gif, da.files[photoFile(first)])
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        // Pieces go one at a time.
        repeat(30) { a.sync.run() }
        assertTrue(server.spaces[code]!!.keys.count { it.startsWith("k|SLf|") } >= 10); assertFalse(server.spaces[code]!!.values.any { gif.take(40) in it.data.toString() })
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(first, b.profile.photo); assertEquals(gif, db.files[photoFile(first)]); assertEquals("Sam", b.profile.name)
        assertTrue(db.files.filterKeys { it.startsWith("syncpart-") }.values.all { it.isEmpty() })
        // Its pieces don't go up again from there.
        val asked = server.asked; b.sync.run(); assertEquals(asked + 1, server.asked)
        // Another chosen there: here too, and the first's file and pieces go.
        db.clock = da.clock + 1000; val second = b.keepPhoto("c21hbGw=")!!; b.wear(second); b.sync.run(); b.sync.run()
        a.sync.run(); a.takeKit()
        assertEquals(second, a.profile.photo); assertEquals("c21hbGw=", da.files[photoFile(second)])
        delay(100); assertEquals("", da.files[photoFile(first)]); assertEquals("", db.files[photoFile(first)])
        assertTrue(server.spaces[code]!!.values.filter { it.key.startsWith("SLf|" + md5(photoUrl(first))) }.all { it.deleted })
        // Taken away here: the picture of its number there.
        da.clock = db.clock + 1000; a.wear(null); a.sync.run(); b.sync.run(); b.takeKit()
        assertNull(b.profile.photo); assertEquals(7, b.profile.avatar)
        // A backup carries it, with its file.
        a.wear(a.keepPhoto(gif)); val (c, dc) = device(server, install = false)
        c.restore(c.planRestore(a.backup())!!, false)
        assertEquals(gif, dc.files[photoFile(first)]); assertEquals(first, c.profile.photo)
    }
    /** Time watched: each device counts its own under its own name, so neither overwrites the other; the profile's page adds them up. A backup carries it. */
    @Test fun watchTime() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        a.addWatched(60_000); assertEquals(60_000, a.watchedMs(MAIN))
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(60_000, b.watchedMs(MAIN))
        // Both watch at once: each count goes, and both have the sum.
        db.clock = da.clock + 1000; b.addWatched(120_000); a.addWatched(30_000)
        b.sync.run(); a.sync.run(); a.takeKit(); b.sync.run(); b.takeKit()
        assertEquals(210_000, a.watchedMs(MAIN)); assertEquals(210_000, b.watchedMs(MAIN))
        assertNotEquals(a.saved.here, b.saved.here)
        // An older count of its own coming back doesn't take any away.
        a.addWatched(10_000); a.takeKit(); assertEquals(220_000, a.watchedMs(MAIN))
        // Another profile's time is its own, and goes with it.
        a.saveProfile(null, "Kid", 7, Room.Ink, Accent.Lime, null, false); withTimeout(3000) { while (a.profiles.none { it.name == "Kid" }) delay(5) }; val kid = a.profiles.first { it.name == "Kid" }
        a.enter(kid.id); withTimeout(3000) { while (a.saved.profile != kid.id) delay(5) }; a.addWatched(5_000)
        assertEquals(5_000, a.watchedMs(kid.id)); assertEquals(220_000, a.watchedMs(MAIN))
        a.sync.run(); b.sync.run(); b.takeKit(); assertEquals(5_000, b.watchedMs(kid.id))
        // Not counted while history is off.
        a.setPrefs { it.copy(history = false) }; a.addWatched(9_000); assertEquals(5_000, a.watchedMs(kid.id)); a.setPrefs { it.copy(history = true) }
        a.enter(MAIN); withTimeout(3000) { while (a.saved.profile != MAIN) delay(5) }
        da.clock += 1000; a.removeProfile(kid.id); withTimeout(3000) { while (a.profiles.any { it.id == kid.id }) delay(5) }
        assertEquals(0, a.watchedMs(kid.id)); a.sync.run(); b.sync.run(); b.takeKit(); assertEquals(0, b.watchedMs(kid.id))
        // A backup: the counts come, the device's own name doesn't.
        val (c, _) = device(server, install = false)
        c.restore(c.planRestore(a.backup())!!, false)
        assertEquals(220_000, c.watchedMs(MAIN)); assertNotEquals(a.saved.here, c.saved.here)
        c.addWatched(1_000); assertEquals(221_000, c.watchedMs(MAIN)); assertEquals(220_000, a.watchedMs(MAIN))
    }
    /** A backup carries a playlist kept from a file with its text, and the row on Home as it was. */
    @Test fun backup() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server, install = false); val (c, dc) = device(server, install = false)
        val m3u = "#EXTM3U\n#EXTINF:-1,One\nhttp://tv.example/1.m3u8\n"
        a.live.addFile(m3u); val kept = a.saved.playlists.single(); a.setPrefs { it.copy(livePinned = listOf("live|http://tv.example/1.m3u8"), liveGroups = listOf(LiveGroup("g1", "News", listOf("live|http://tv.example/1.m3u8"))), liveRowFrom = "g1", autoSkip = setOf(SkipKind.Recap)) }
        val plan = c.planRestore(a.backup())!!; c.restore(plan, false)
        assertEquals(listOf(kept), c.saved.playlists); assertEquals(m3u, dc.files[kept.url.removePrefix("kept:")]); assertEquals(listOf("live|http://tv.example/1.m3u8"), c.prefs.livePinned)
        assertEquals(a.prefs.liveGroups, c.prefs.liveGroups); assertEquals("g1", c.prefs.liveRowFrom); assertEquals(setOf(SkipKind.Recap), c.prefs.autoSkip)
    }
    /** Locked with a password: nothing readable in it, the sign-ins inside, and another profile's own extensions installed into its file. */
    @Test fun lockedBackup() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (c, dc) = device(server, install = false)
        da.secrets["trackers-main"] = "trakt-token"
        a.saveProfile(null, "Kid", 7, Room.Ink, Accent.Lime, null, false, kits = Kits.Fresh); withTimeout(3000) { while (a.profiles.none { it.name == "Kid" }) delay(5) }; val kid = a.profiles.first { it.name == "Kid" }
        a.enter(kid.id); withTimeout(3000) { while (a.profile.id != kid.id) delay(5) }
        assertTrue(a.addRepo("https://l/repo.json").await()); val r = a.saved.repos.single(); a.toggleInstall(r.plugins.single(), r).join()
        a.enter(MAIN); withTimeout(3000) { while (a.profile.id != MAIN) delay(5) }
        assertTrue(a.saved.installed.isEmpty())
        val keys = Keys("os-key", "os-me", "os-pw", "subdl-key", "subsource-key", "tmdb-key", "rd-key", "ad-key", "torbox-key", "idb-key"); a.setKeys { keys }
        // Without a password, no sign-ins, and of the keys only TMDB's.
        val open = a.backup(); assertTrue(parseBackup(open)!!.secrets.isEmpty()); assertEquals(Keys(tmdb = "tmdb-key"), parseBackup(open)!!.saved.keys)
        assertFalse(listOf("os-key", "os-me", "os-pw", "subdl-key", "subsource-key", "rd-key", "ad-key", "torbox-key", "idb-key").any { it in open }); assertTrue(a.signedIn())
        assertEquals(keys, a.saved.keys)
        val text = a.backup("hunter2")
        assertTrue(lockedBackup(text)); assertNull(parseBackup(text)); assertFalse("trakt-token" in text || "Kisskh" in text || "os-pw" in text)
        assertNull(unlockBackup(text, "wrong"))
        val plan = c.planRestore(unlockBackup(text, "hunter2")!!)!!; assertEquals(listOf("Kisskh"), plan.elsewhere)
        c.restore(plan, true)
        assertEquals("trakt-token", dc.secrets["trackers-main"]); assertEquals(keys, c.saved.keys)
        val theirs = c.profiles.first { it.name == "Kid" }; assertTrue(theirs.ownExtensions); assertTrue(c.saved.installed.isEmpty())
        c.enter(theirs.id); withTimeout(3000) { while (c.profile.id != theirs.id) delay(5) }
        assertEquals(listOf("Kisskh"), c.saved.installed.map { it.info.internalName })
    }
    /** Titles of what SkyStream Dev has no name for (a Stremio add-on, a media server) go whole in CineXDR+'s own entries: where it was left, My list, episodes' marks. */
    @Test fun otherSources() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        val film = Title("A film", "movie|tt0133093", "stremio/Cinemeta", "p.jpg", type = "Movie")
        val show = Title("A show", "/items/9", "server-abc/Home", type = "TvSeries")
        a.watched(film, Episode(null, null, null, "tt0133093", null, null, null), 60_000, 600_000); a.watched(show, ep(2), 30_000, 1_000_000); a.toggleSaved(film)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertFalse(server.spaces[code]!!.values.any { "A film" in it.data.toString() || "tt0133093" in it.data.toString() })
        assertNull(b.sync.join(code))
        assertEquals(setOf(film.key, show.key), b.saved.history.map { it.title.key }.toSet()); assertEquals(60_000L, b.progress(film)!!.positionMs); assertTrue(b.isSaved(film)); assertEquals(.03f, b.marks(show)["1:2"]!!, .01f)
        // Gone on one, gone on the other.
        db.clock += 1000; b.forget(film); b.toggleSaved(film); b.sync.run(); a.sync.run()
        assertNull(a.progress(film)); assertFalse(a.isSaved(film)); assertNotNull(a.progress(show))
    }
    /** The rest goes between CineXDR+ devices too: media servers and their passwords, sign-ins, the person's settings, extensions' own, searches, matches, own extensions. */
    @Test fun pauseDetailsAndRating() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        a.setPrefs { it.copy(pauseDetails = false, openingStreams = false, startRating = false, heroTrailers = false, trailerSound = true, trailerWait = 5) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertFalse(b.prefs.pauseDetails); assertFalse(b.prefs.openingStreams); assertFalse(b.prefs.startRating); assertFalse(b.prefs.heroTrailers); assertTrue(b.prefs.trailerSound); assertEquals(5, b.prefs.trailerWait)
        val kept = parseBackup(a.backup())!!.saved.prefs
        assertFalse(kept.pauseDetails); assertFalse(kept.openingStreams); assertFalse(kept.startRating); assertFalse(kept.heroTrailers); assertTrue(kept.trailerSound); assertEquals(5, kept.trailerWait)
    }
    /** How manga are read (fit, background, filters, margins cut, volume keys, brightness…) is the person's: it goes to their other devices, and into a backup. */
    @Test fun readerLook() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server); val (c, _) = device(server, install = false)
        val look = ReaderLook(fit = PageFit.Whole, ground = PageGround.Gray, filter = PageFilter.Invert, tint = PageTint.Blue, tintStrength = 60, crop = true, stripWhenLong = true,
            pageNumber = false, pull = false, speed = 7, volumeKeys = true, volumeInverted = true, awake = false, fullScreen = false, light = 30)
        a.setPrefs { it.copy(reader = look) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertEquals(look, b.prefs.reader)
        db.clock += 1000; b.setPrefs { it.copy(reader = it.reader.copy(crop = false)) }; b.sync.run(); a.sync.run(); a.takeKit()
        assertFalse(a.prefs.reader.crop)
        assertEquals(a.prefs.reader, parseBackup(a.backup())!!.saved.prefs.reader)
        c.restore(c.planRestore(a.backup())!!, false); assertEquals(a.prefs.reader, c.prefs.reader)
    }
    /** The novel reader's own: how fast it scrolls by itself, the screen kept on, the volume keys, its tint. Synced and backed up. */
    @Test fun novelReading() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server); val (c, _) = device(server, install = false)
        a.setPrefs { it.copy(bookSpeed = 8, bookAwake = false, bookVolumeKeys = true, bookVolumeInverted = true, bookTint = PageTint.Red, bookTintStrength = 50) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertEquals(listOf(8, 50), listOf(b.prefs.bookSpeed, b.prefs.bookTintStrength)); assertEquals(PageTint.Red, b.prefs.bookTint)
        assertFalse(b.prefs.bookAwake); assertTrue(b.prefs.bookVolumeKeys && b.prefs.bookVolumeInverted)
        c.restore(c.planRestore(a.backup())!!, false); assertEquals(PageTint.Red, c.prefs.bookTint); assertEquals(8, c.prefs.bookSpeed)
    }
    /** The words for streams to play first and last are the person's: they go to their other devices, and into a backup. */
    @Test fun playFirstAndLast() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server); val (c, _) = device(server, install = false)
        a.setPrefs { it.copy(playFirst = "RD+, /\\b2160p\\b/", playLast = "CAM") }
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertFalse(server.spaces[code]!!.values.any { "RD+" in it.data.toString() })
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals("RD+, /\\b2160p\\b/", b.prefs.playFirst); assertEquals("CAM", b.prefs.playLast)
        // Cleared on one, cleared on the other.
        db.clock += 1000; b.setPrefs { it.copy(playLast = "") }; b.sync.run(); a.sync.run(); a.takeKit()
        assertEquals("", a.prefs.playLast); assertEquals("RD+, /\\b2160p\\b/", a.prefs.playFirst)
        c.restore(c.planRestore(a.backup())!!, false); assertEquals("RD+, /\\b2160p\\b/", c.prefs.playFirst)
    }
    /** The speed videos start at is the person's: it goes to their other devices, and into a backup. */
    @Test fun startSpeed() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        a.setPrefs { it.copy(speed = 1.5f) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertEquals(1.5f, b.prefs.speed)
        assertEquals(1.5f, parseBackup(a.backup())!!.saved.prefs.speed)
        assertEquals(1f, withPersonal(Prefs(), "{}").speed)
    }
    /** Discover's directory is the person's choice: it goes to their other devices, and into a backup. */
    @Test fun directory() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server); val (c, _) = device(server, install = false)
        a.setPrefs { it.copy(directory = "https://dir.example/lists.json", picksClosed = picksMark) }
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertFalse(server.spaces[code]!!.values.any { "dir.example" in it.data.toString() })
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals("https://dir.example/lists.json", b.prefs.directory); assertEquals(picksMark, b.prefs.picksClosed)
        // Back to the usual on one, the usual on the other.
        db.clock += 1000; b.setPrefs { it.copy(directory = "") }; b.sync.run(); a.sync.run(); a.takeKit()
        assertEquals("", a.prefs.directory)
        a.setPrefs { it.copy(directory = "https://dir.example/other.json") }
        assertEquals("https://dir.example/other.json", parseBackup(a.backup())!!.saved.prefs.directory)
        c.restore(c.planRestore(a.backup())!!, false); assertEquals("https://dir.example/other.json", c.prefs.directory)
    }
    /** The two languages for the sound are the person's: on every device and in a backup. */
    @Test fun soundLanguages() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server); val (c, _) = device(server)
        a.setPrefs { it.copy(audio = "Hindi", audioToo = "English") }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertEquals("Hindi", b.prefs.audio); assertEquals("English", b.prefs.audioToo)
        assertEquals(listOf("Hindi", "English"), soundsOf(b.prefs))
        c.restore(c.planRestore(a.backup())!!, false); assertEquals("English", c.prefs.audioToo)
    }
    /** Keep watching as posters is the device's, as its screen is: not synced, so a television keeps wide cards while a phone has posters; a backup keeps it. */
    @Test fun watchCards() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        a.setPrefs { it.copy(watchCards = WatchCards.Posters) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertNull(b.prefs.watchCards)
        assertFalse("watchCards" in personal(a.prefs))
        // The title's own picture is kept beside the episode's.
        val p = Progress(Title("T", "u", "s"), "d", null, 5, 10, 1, 1, 1, "still", backdrop = "wide")
        assertEquals(p, Json.decodeFromString(Progress.serializer(), Json.encodeToString(Progress.serializer(), p)))
        assertEquals(WatchCards.Posters, parseBackup(a.backup())!!.saved.prefs.watchCards)
        assertNull(withPersonal(Prefs(), "{}").watchCards)
        // Not chosen: posters on a phone or tablet, the episode's picture on a computer (or television); chosen, as chosen.
        val phone = object : Platform by a.platform { override val isTv = false; override val hasWindow = false }
        assertEquals(WatchCards.Posters, Prefs().cards(phone)); assertEquals(WatchCards.Wide, Prefs().cards(a.platform))
        assertEquals(WatchCards.Wide, Prefs(watchCards = WatchCards.Wide).cards(phone))
    }
    /** The category in use, those put away, each one's source, where a source shows and which come first: the person's, on every device and in a backup. */
    @Test fun categories() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        a.setPrefs { it.copy(media = Media.Anime, hiddenMedia = setOf(Media.Novels), mediaSource = mapOf("Anime" to "x/HiAnime", "Films" to "x/Kisskh"),
            placed = mapOf("x/Kisskh" to listOf("Anime", "Films")), mediaOrder = mapOf("Anime" to listOf("x/Gogo", "x/HiAnime"))) }
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(Media.Anime, b.prefs.media); assertEquals(setOf(Media.Novels), b.prefs.hiddenMedia)
        assertEquals(a.prefs.mediaSource, b.prefs.mediaSource); assertEquals(a.prefs.placed, b.prefs.placed); assertEquals(a.prefs.mediaOrder, b.prefs.mediaOrder)
        val back = parseBackup(a.backup())!!.saved.prefs
        assertEquals(Media.Anime, back.media); assertEquals(a.prefs.placed, back.placed); assertEquals(a.prefs.mediaOrder, back.mediaOrder)
    }
    /** A source's poster size beside the others' is the person's, on every device; how big posters are on this screen stays here. Both in a backup. */
    @Test fun posterSizes() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        a.setPrefs { it.copy(posterSize = 130, posterSizes = mapOf("x/Asura" to 80)) }
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(mapOf("x/Asura" to 80), b.prefs.posterSizes); assertEquals(100, b.prefs.posterSize)
        val back = parseBackup(a.backup())!!.saved.prefs
        assertEquals(130, back.posterSize); assertEquals(mapOf("x/Asura" to 80), back.posterSizes)
    }
    @Test fun everythingElse() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        val jelly = MediaServer("abc", ServerKind.entries.first(), "Home", "http://192.168.1.5:8096", "me")
        a.keepServer(jelly, "pa55"); da.secrets["trackers-main"] = "{\"trakt\":1}"
        a.setPrefs { it.copy(subtitleLang = "Malay", size = 130, bookSize = 22, hiddenTabs = setOf(Tab.Explore), readingOf = mapOf("asura|/x" to Reading.entries.last()), quality = 720, reuseLinks = false, reuseHours = 168, streamWait = 3, sendSkips = true, autoSkip = setOf(SkipKind.Intro, SkipKind.Credits)).exploring(Exploring.Manga) }
        a.sky.keep("Kisskh", mapOf("domain" to "kisskh.co")); a.searched("Moving"); a.setMatch(t, Match("tt123", "A drama"))
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertFalse(server.spaces[code]!!.values.any { "pa55" in it.data.toString() || "Malay" in it.data.toString() || "192.168" in it.data.toString() })
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(listOf(jelly), b.saved.servers); assertEquals("pa55", db.secrets["server-abc"]); assertEquals("{\"trakt\":1}", db.secrets["trackers-main"])
        assertEquals("Malay", b.prefs.subtitleLang); assertEquals(130, b.prefs.size); assertEquals(22, b.prefs.bookSize); assertEquals(setOf(Tab.Explore), b.prefs.hiddenTabs); assertEquals(a.prefs.readingOf, b.prefs.readingOf)
        assertFalse(b.prefs.reuseLinks); assertEquals(168, b.prefs.reuseHours); assertEquals(3, b.prefs.streamWait); assertEquals(Exploring.Manga, b.prefs.exploring); assertTrue(b.prefs.sendSkips); assertEquals(setOf(SkipKind.Intro, SkipKind.Credits), b.prefs.autoSkip)
        assertEquals(Exploring.Manga, parseBackup(a.backup())!!.saved.prefs.exploring)
        assertEquals(0, b.prefs.quality)
        assertEquals(mapOf("domain" to "kisskh.co"), b.saved.installed.single().prefs); assertEquals(listOf("Moving"), b.saved.searches); assertEquals("tt123", b.saved.matches[t.key]?.imdb)
        // Changed and taken away on the other, the same here.
        db.clock += 1000; b.setPrefs { it.copy(subtitleLang = "English") }; b.removeServer(jelly).join(); b.clearSearches()
        db.secrets.remove("trackers-main"); b.trackers.onSecret("trackers-main"); delay(50)
        b.sync.run(); a.sync.run(); a.takeKit()
        assertEquals("English", a.prefs.subtitleLang); assertEquals(720, a.prefs.quality); assertTrue(a.saved.servers.isEmpty()); assertTrue(a.saved.searches.isEmpty()); assertNull(da.secrets["trackers-main"])
        // A profile given extensions of its own on one has them on the other.
        da.clock = db.clock + 1000; a.saveProfile(null, "Kid", 7, Room.Ink, Accent.Lime, null, false, kits = Kits.Fresh); withTimeout(3000) { while (a.profiles.none { it.name == "Kid" }) delay(5) }
        a.sync.run(); b.sync.run(); b.takeKit(); withTimeout(3000) { while (b.profiles.firstOrNull { it.name == "Kid" }?.ownExtensions != true) { delay(20); b.takeKit() } }
    }
    /** A person's own IntroDB key, for the skip times they send: sealed, on every device, and taken away from all. */
    @Test fun introDbKey() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        assertNull(a.sync.create()); val code = a.sync.state.code!!; assertNull(b.sync.join(code))
        da.clock += 1000; a.setKeys { it.copy(introDb = "idb_mine") }; a.sync.run()
        assertFalse(server.spaces[code]!!.values.any { "idb_mine" in it.data.toString() })
        b.sync.run(); assertEquals("idb_mine", b.saved.keys.introDb)
        db.clock = da.clock + 1000; b.setKeys { it.copy(introDb = "") }; b.sync.run(); a.sync.run()
        assertEquals("", a.saved.keys.introDb)
    }
    /**
     * A device in sync from before the debrid keys and OpenSubtitles' account went with it: kept, never sent. After the update
     * they go up once, as older than anything, so the others get what they lack and keep a key of their own changed since.
     */
    @Test fun keysFromBefore() = runBlocking<Unit> {
        val server = Server(); val fa = HashMap<String, String>(); val (a, da) = device(server, fa); val (b, db) = device(server)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        db.clock += 1000; b.setKeys { it.copy(torbox = "B-TORBOX") }; b.sync.run()
        a.sync.run(); delay(100)
        // What the app before wrote: the keys in its file, sync on, and nothing said of keysSent.
        fa["saved.json"] = Json.parseToJsonElement(fa["saved.json"]!!).jsonObject.let { o -> JsonObject(o + ("keys" to JsonObject(mapOf(
            "rd" to JsonPrimitive("A-RD"), "osName" to JsonPrimitive("me"), "osPassword" to JsonPrimitive("pw"), "torbox" to JsonPrimitive("A-OLD"))))) }.toString()
        fa["sync.json"] = Json.parseToJsonElement(fa["sync.json"]!!).jsonObject.let { o -> JsonObject(o - "keysSent") }.toString()
        val a2 = Store(da, scope); a2.start().join()
        assertEquals("A-RD", a2.saved.keys.rd)
        a2.sync.run(); b.sync.run()
        assertEquals("A-RD", b.saved.keys.rd); assertEquals("me", b.saved.keys.osName); assertEquals("pw", b.saved.keys.osPassword)
        // B's own, changed since, stands on both.
        assertEquals("B-TORBOX", b.saved.keys.torbox); assertEquals("B-TORBOX", a2.saved.keys.torbox)
        // Sent once: not again at the next sync.
        val code = a2.sync.state.code!!; val seq = server.seqs[code]; a2.sync.run(); assertEquals(seq, server.seqs[code])
    }
    /** Extensions' own settings: only what the person changed in a CloudStream extension's screen goes, not what it keeps by itself; a Mihon source's as set. */
    @Test fun extensionSettings() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        val books = Repo("https://k/index.pb", "K", manga = true); val ext = PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga"), jar = "a.jar")
        a.toggleInstall(ext, books).join(); b.toggleInstall(ext, books).join()
        da.prefs["StreamPlay"] = mapOf("show_providers_v1" to "s:[1]", "provider_stats_v3" to "s:{}"); db.prefs["StreamPlay"] = mapOf("show_providers_v1" to "s:[1]", "provider_stats_v3" to "s:{other}")
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        // Nothing of theirs goes before it is changed: what each has stays.
        b.takeKit(); assertEquals("s:{other}", db.prefs["StreamPlay"]!!["provider_stats_v3"])
        // Changed in its screen on one; what changed by itself meanwhile isn't the person's... unless the screen changed it.
        val i = a.saved.installed.first { it.info.internalName == "Kisskh" }
        a.openSettings(i).join(); da.prefs["StreamPlay"] = mapOf("show_providers_v1" to "s:[1,2]", "provider_concurrency" to "i:4", "provider_stats_v3" to "s:{}"); da.onSettingsClosed!!.invoke(i.path); delay(50)
        a.sync.run(); db.running = true; b.sync.run(); b.takeKit()
        // A computer's engine takes them at its next start; until then they show as set.
        assertEquals("s:[1]", db.prefs["StreamPlay"]!!["show_providers_v1"]); assertEquals(mapOf("show_providers_v1" to "s:[1,2]", "provider_concurrency" to "i:4"), db.waiting["StreamPlay"])
        assertEquals("s:{other}", b.platform.extensionPrefs()!!["StreamPlay"]!!["provider_stats_v3"])
        // Not done again at the next sync.
        db.waiting.clear(); b.sync.run(); b.takeKit(); assertTrue(db.waiting.isEmpty())
        // A Mihon source's setting, set on the other through the source.
        val asura = a.sources.first { it.manga == "9" }
        a.setMangaSetting(asura, "quality", JsonPrimitive("high")); a.sync.run(); db.mangaAsked.clear(); b.sync.run(); b.takeKit()
        assertTrue(db.mangaAsked.any { "\"setting\"" in it && "quality" in it && "high" in it })
    }
    /**
     * Aniyomi's anime extensions go as manga's do: its list and the extension, installed by the other device itself;
     * what was watched, whole in CineXDR+'s own sealed entries (SkyStream Dev can't name its source); a source's own
     * setting, set on the other through it. Where the host doesn't run (Android 6 and 7), kept and not shown.
     */
    @Test fun anime() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server); val (c, dc) = device(server)
        dc.canRead = false
        val shows = Repo("https://y/index.min.json", "Y", manga = true, anime = true)
        val ext = PluginInfo("eu.kanade.tachiyomi.animeextension.all.onsen", "Onsen", "o.apk", tvTypes = listOf("Anime"), anime = true)
        a.toggleInstall(ext, shows).join()
        val onsen = a.sources.first { it.manga == "7" }; assertTrue(onsen.anime)
        val f = Title("Frieren", "/f", onsen.id, "f.jpg", type = "Anime")
        val ep = Episode("Episode 3", null, 3, """{"url":"/f/3","name":"Episode 3","number":3.0}""", null, null, null)
        a.watched(f, ep, 60_000, 1_400_000); a.toggleSaved(f)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertFalse(server.spaces[code]!!.values.any { "frieren" in it.data.toString().lowercase() })
        assertNull(b.sync.join(code)); b.takeKit()
        val got = b.saved.installed.single { it.info.internalName == ext.internalName }
        assertTrue(got.info.anime); assertTrue(got.sources.single().anime)
        val p = b.saved.history.single(); assertEquals("Anime", p.title.type); assertEquals(ep.data, p.data); assertEquals(60_000L, p.positionMs)
        assertTrue(b.isSaved(f)); assertTrue(b.opensHere(f))
        // A setting of the source's own.
        a.setMangaSetting(onsen, "preferred_subLang", JsonPrimitive("fr")); a.sync.run(); db.mangaAsked.clear(); b.sync.run(); b.takeKit()
        assertTrue(db.mangaAsked.any { "\"setting\"" in it && "preferred_subLang" in it && "fr" in it })
        // Where it can't run: neither installed nor shown, and not taken away from the others.
        assertNull(c.sync.join(code)); c.takeKit()
        assertTrue(c.saved.installed.none { it.info.anime }); assertFalse(c.opensHere(f)); assertTrue(c.keepWatching().isEmpty())
        c.sync.run(); a.sync.run(); a.takeKit(); assertTrue(a.saved.installed.any { it.info.anime })
    }
    /** Android 6 and 7 read no manga: what comes of it is left as it is (not installed, not taken away elsewhere), and its titles kept but not shown. */
    @Test fun noManga() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server)
        db.canRead = false
        val books = Repo("https://k/index.pb", "K", manga = true); val ext = PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga"), jar = "a.jar")
        a.toggleInstall(ext, books).join()
        val m = Title("Overgeared", "/series/overgeared", "asura/Asura Scans", "c.jpg", type = "Manga")
        a.watched(m, Episode("Chapter 3", null, 3, """{"url":"/c/3"}""", null, null, null), 5, 13); a.toggleSaved(m)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertTrue(b.saved.installed.none { it.info.internalName == "asura" }); assertTrue(db.mangaAsked.isEmpty())
        assertEquals(listOf(m.key), b.saved.history.map { it.title.key }); assertTrue(b.keepWatching().isEmpty()); assertFalse(b.opensHere(m))
        // Nothing of it goes away from the first.
        b.sync.run(); a.sync.run(); a.takeKit(); assertTrue(a.saved.installed.any { it.info.internalName == "asura" }); assertEquals(listOf(m.key), a.keepWatching().map { it.title.key })
    }
    /** Entries as SkyStream Dev writes them. */
    @Test fun skystream() = runBlocking<Unit> {
        val server = Server(); val code = newCode(); server.answer("https://workers.dev/v1/spaces", mapOf("authorization" to "Bearer $code"), "{}")
        fun main(ep: Int, at: Long, vararg more: Pair<String, JsonElement>) = JsonObject(mapOf("title" to JsonPrimitive("A drama"), "url" to JsonPrimitive("https://k/1"), "posterUrl" to JsonPrimitive("p.jpg"), "bannerUrl" to JsonPrimitive("b.jpg"), "description" to JsonPrimitive("Story"), "contentType" to JsonPrimitive("series"), "provider" to JsonPrimitive("cs3:0123456789/Kisskh/Kisskh Asia"), "tmdbId" to JsonPrimitive(77), "imdbId" to JsonNull, "source" to JsonNull, "position" to JsonPrimitive(200_000), "duration" to JsonPrimitive(1_000_000),
            "lastStreamUrl" to JsonPrimitive("https://old"), "lastEpisodeUrl" to JsonPrimitive(token("""{"id":$ep}""")), "season" to JsonPrimitive(1), "episode" to JsonPrimitive(ep), "episodeTitle" to JsonPrimitive("Ep $ep"), "timestamp" to JsonPrimitive(at), "status" to JsonPrimitive("ongoing"), "caughtUp" to JsonPrimitive(false)) + more)
        server.put(code, "h", "https://k/1", 500, main(7, 500)); server.put(code, "h", "EP_" + token("""{"id":6}"""), 400, main(6, 400, "position" to JsonPrimitive(990_000)))
        server.put(code, "h", "https://other/9", 450, main(1, 450, "provider" to JsonPrimitive("cs3:0123456789/Other/Other"), "url" to JsonPrimitive("https://other/9"))); server.put(code, "h", "nuvio:1", 460, main(1, 460, "provider" to JsonPrimitive("nuvio")))
        server.put(code, "b", "https://k/2", 300, buildJsonObject { put("title", "Liked"); put("url", "https://k/2"); put("posterUrl", ""); put("type", "movie"); put("provider", "cs3:0123456789/Kisskh/Kisskh Asia") })
        server.put(code, "p", "main", 600, buildJsonObject { put("id", "main"); put("name", "Sam"); put("avatar", 33); put("createdAt", 0); put("updatedAt", 600) })
        server.put(code, "p", "abc", 610, buildJsonObject { put("id", "abc"); put("name", "Kid"); put("avatar", 40); put("pin", pinHash("abc", "0000")); put("createdAt", 5); put("updatedAt", 610) })
        val (s, d) = device(server); s.setPrefs { it.copy(room = Room.Plum) }; d.clock = 700_000
        s.watched(Title("Mine", "https://k/3", "Kisskh/Kisskh Asia", type = "Movie"), Episode(null, null, null, "m3", null, null, null), 1000, 5000)
        assertNull(s.sync.join(code))
        val p = s.saved.history.first { it.title.url == "https://k/1" }
        assertEquals(listOf<Any?>(7, 1, 200_000L, "Ep 7", "Kisskh/Kisskh Asia", "b.jpg"), listOf(p.number, p.season, p.positionMs, p.episode, p.title.source, p.art)); assertEquals(1f, s.marks(p.title)["1:6"])
        assertEquals(setOf("https://k/1", "https://k/3"), s.saved.history.map { it.title.url }.toSet()); assertEquals(listOf("Liked"), s.saved.library.map { it.name })
        // Its profile's name and picture, with the colours chosen here.
        assertEquals("Sam", s.profile.name); assertEquals(33, s.profile.avatar); assertEquals(Room.Plum, s.prefs.room); assertTrue(s.profiles[1].opens("0000"))
        // What goes back is what SkyStream Dev reads, with what is only its own left as it was, under its own name for the source.
        d.clock = 800_000; s.watched(p.title, ep(8), 111_000, 1_000_000); s.sync.run()
        val o = server.get(code, "h|https://k/1")!!.data!!.jsonObject
        assertEquals("cs3:0123456789/Kisskh/Kisskh Asia", o.text("provider")); assertEquals(77, o["tmdbId"]!!.jsonPrimitive.int); assertEquals("Story", o.text("description")); assertEquals("ongoing", o.text("status")); assertEquals("series", o.text("contentType"))
        assertEquals(token("""{"id":8}"""), o.text("lastEpisodeUrl")); assertEquals(JsonNull, o["lastStreamUrl"]); assertEquals(8, o["episode"]!!.jsonPrimitive.int); assertEquals(800_000L, o["timestamp"]!!.jsonPrimitive.long)
        for (k in listOf("position", "duration", "season", "episode", "timestamp")) assertTrue(Regex("\\d+").matches(o[k].toString()), k)
        assertEquals(111_000, server.get(code, "h|EP_" + token("""{"id":8}"""))!!.data!!.jsonObject["position"]!!.jsonPrimitive.int)
        // Every entry of the main list has the time SkyStream Dev sorts by.
        for (e in server.spaces[code]!!.values.filter { it.kind == "h" && !it.deleted && !it.key.startsWith("EP_") }) assertNotNull(e.data!!.jsonObject["timestamp"])
        // What is another app's alone is left alone.
        assertEquals(460, server.get(code, "h|nuvio:1")!!.at); assertEquals(450, server.get(code, "h|https://other/9")!!.at)
        // A source that comes later brings its titles.
        assertTrue(s.saved.history.none { it.title.url == "https://other/9" })
        // A film seen to the end doesn't come back.
        server.put(code, "h", "https://k/4", 900_000, main(1, 900_000, "url" to JsonPrimitive("https://k/4"), "contentType" to JsonPrimitive("movie"), "position" to JsonPrimitive(990_000))); s.sync.run(); assertTrue(s.saved.history.none { it.title.url == "https://k/4" })
    }
    /** LIVE_SYNC=new starts one on the real server, LIVE_SYNC=<code> joins it. */
    @Test fun real() = runBlocking<Unit> {
        val code = System.getenv("LIVE_SYNC") ?: return@runBlocking
        val desktop = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        class Real(val d: Device) : Platform by d { override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = desktop.send(url, headers, body, method); override val deviceName get() = "Test"; override fun now() = System.currentTimeMillis() }
        suspend fun one(): Store { val s = Store(Real(Device(desktop, Server())), scope); s.start().join(); s.toggleInstall(PluginInfo("Kisskh", "Kisskh", "u"), list).join(); return s }
        val a = one()
        if (code == "new") { a.watched(t, ep(3), 300_000, 1_000_000); assertNull(a.sync.create()) } else assertNull(a.sync.join(code))
        println("LIVE code ${prettyCode(a.sync.state.code!!)} devices ${a.sync.devices().map { it.name }} history ${a.saved.history.map { it.title.name + " " + it.number }} list ${a.saved.library.map { it.name }} profiles ${a.profiles.map { it.label + " " + it.room }}")
        val b = one(); val pin = b.sync.pin()!!; assertEquals(false, b.sync.checkPin(pin)); assertTrue(a.sync.approve(pin)); assertEquals(true, b.sync.checkPin(pin))
        println("LIVE second history ${b.saved.history.map { it.title.name + " " + it.number }} devices ${b.sync.devices().size}"); b.watched(t, ep(4), 100_000, 1_000_000); b.sync.run(); assertNull(b.sync.error); a.sync.run(); println("LIVE first now ${a.saved.history.map { it.title.name + " " + it.number }}"); assertEquals(4, a.saved.history.first { it.title.url == t.url }.number)
    }
    @Test fun pins() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (tv, _) = device(server); a.sync.create()
        val pin = tv.sync.pin()!!; assertEquals(false, tv.sync.checkPin(pin)); assertTrue(a.sync.approve("123 456")); assertEquals(true, tv.sync.checkPin(pin)); assertEquals(a.sync.state.code, tv.sync.state.code); assertNull(tv.sync.checkPin("999999"))
    }
    /** The device that syncs shows six digits; the new one types them, and has the code. */
    /** A device renamed on one is so on all of them, and says so itself; empty gives back its own; forgotten, its name goes. */
    @Test fun renamed() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        val tv = b.sync.state.device; a.sync.rename(tv, "  Living room TV  "); a.sync.run(); b.sync.run(); b.takeKit()
        assertEquals("Living room TV", b.sync.nameOf(tv, "Android TV")); assertEquals("Android TV", b.sync.nameOf("other", "Android TV"))
        assertEquals("Living room TV", parseBackup(a.backup())!!.saved.prefs.deviceNames[tv])
        a.sync.rename(tv, ""); assertEquals("Android", a.sync.nameOf(tv, "Android"))
        a.sync.rename(tv, "TV"); a.sync.forget(tv); assertTrue(a.prefs.deviceNames.isEmpty())
    }
    @Test fun offered() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server); val (c, _) = device(server)
        assertNull(c.sync.offer()); a.sync.create()
        val six = a.sync.offer()!!; assertEquals(6, six.length)
        assertNotNull(b.sync.join("999 999")); assertFalse(b.sync.on)
        assertNull(b.sync.join(six.take(3) + " " + six.drop(3))); assertEquals(a.sync.state.code, b.sync.state.code)
        assertEquals("A code has 6 digits, or 20 letters and digits", c.sync.join("12345"))
    }
    @Test fun sealing() {
        val c = newCode(); assertEquals("héllo", unseal(c, seal(c, "héllo"))); assertNull(unseal(newCode(), seal(c, "x")))
        assertEquals("h", syncKey("h")); assertEquals(32, syncKey("x".repeat(251)).length); assertEquals("""{"a":"中"}""", untoken(token("""{"a":"中"}"""))); assertNull(untoken("https://x")); assertEquals("a" to "https://x/y", split("@a/https://x/y")); assertEquals(MAIN to "https://x", split("https://x"))
        assertEquals("ABCD2345", plainCode("https://skystream-sync.airroom.workers.dev/join#abcd-2345")); assertEquals("a9993e3647", sha1("abc").take(10))
    }
}
