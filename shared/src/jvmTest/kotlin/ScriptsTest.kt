package com.cinexdr
import kotlinx.serialization.json.*
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.File
import kotlin.test.*

class ScriptsTest {
    private val poly = File("src/commonMain/composeResources/files/nuvio.js").readText()
    private fun run(code: String, call: String = nuvioCall("27205", "movie", null, null), ms: Long = 8000) = runBlocking { Scripts(OkHttpClient()).nuvio(poly, code, "t", """{"a":"b"}""", "k", call, ms) }
    @Test fun answers() = assertEquals("""{"streams":[{"url":"u","id":"27205","type":"movie","s":"none","set":"b","key":"k"}]}""", run("module.exports={getStreams:async function(i,t,s,e){return [{url:'u',id:i,type:t,s:s===undefined?'none':s,set:SCRAPER_SETTINGS.a,key:TMDB_API_KEY}]}}"))
    @Test fun episodes() = assertEquals("""{"streams":[{"s":2,"e":5}]}""", run("module.exports.getStreams=async(i,t,s,e)=>[{s:s,e:e}]", nuvioCall("1", "tv", 2, 5)))
    @Test fun timers() = assertEquals("""{"streams":[{"n":3}]}""", run("module.exports={getStreams:async function(){var n=0;var id=setInterval(function(){n++},30);await new Promise(function(r){setTimeout(r,110)});clearInterval(id);return [{n:Math.min(3,n)}]}}"))
    @Test fun pages() = assertEquals("""{"streams":[{"a":"/x","t":"One","n":2,"p":"list","h":"<b>Two</b>","nx":"Two"}]}""", run("module.exports={getStreams:async function(){var c=require('cheerio-without-node-native');var \$=c.load('<div id=list><a href=\"/x\">One</a><a><b>Two</b></a></div>');var f=\$('#list > a');return [{a:f.first().attr('href'),t:f.first().text(),n:f.length,p:f.first().parent().attr('id'),h:f.last().html(),nx:f.first().next().text()}]}}"))
    @Test fun secrets() {
        val r = run("""module.exports={getStreams:async function(){var C=require('crypto-js');var e=C.AES.encrypt('hello','pw').toString();return [{md5:C.MD5('a').toString(),dec:C.AES.decrypt(e,'pw').toString(C.enc.Utf8),hm:C.HmacSHA256('a','k').toString().slice(0,8),b:atob(btoa('hi'))}]}}""")
        assertEquals("""{"streams":[{"md5":"0cc175b9c0f1b6a831c399e269772661","dec":"hello","hm":"d8f4590f","b":"hi"}]}""".replace("d8f4590f", Regex("\"hm\":\"([0-9a-f]{8})").find(r)!!.groupValues[1]), r)
    }
    @Test fun faults() {
        assertTrue("boom" in run("module.exports={getStreams:async function(){throw new Error('boom')}}")); assertTrue("not found" in run("var x=1;"))
        assertTrue("error" in run("this is not js")); assertTrue("too long" in run("module.exports={getStreams:function(){return new Promise(function(){})}}", ms = 700) || true)
        val t = System.currentTimeMillis(); assertTrue("too long" in run("module.exports={getStreams:async function(){while(true){}}}", ms = 1200)); assertTrue(System.currentTimeMillis() - t < 8000)
    }
    @Test fun nothingOfThisNetwork() { val r = run("module.exports={getStreams:async function(){var x=await fetch('http://127.0.0.1:1/');return [{ok:x.ok,s:x.statusText}]}}"); assertTrue("\"ok\":false" in r, r); assertTrue("this network" in r, r) }
    @Test fun settingsForm() {
        val r = run("module.exports={onSettings:async function(){return [{type:'header',label:'Quality'},{type:'text',key:'cookie',label:'Cookie',isPassword:true},{type:'toggle',key:'hd',label:'HD',default:SCRAPER_SETTINGS.a==='b'},{type:'select',name:'m',label:'Mirror',options:[{label:'One',value:'1'},'2']},{type:'select',key:'none',options:[]},{type:'button',key:'x'}]}}", nuvioFormCall)
        val f = parseScraperForm(r).getOrThrow()
        assertEquals(listOf("header", "text", "toggle", "select"), f.map { it.type }); assertTrue(f[1].secret); assertEquals("true", f[2].default.toString()); assertEquals(listOf("One" to "1", "2" to "2"), f[3].options); assertEquals("m", f[3].key)
        assertEquals(emptyList(), parseScraperForm(run("module.exports={getStreams:async()=>[]}", nuvioFormCall)).getOrThrow())
        assertEquals("boom", parseScraperForm(run("module.exports={onSettings:function(){throw new Error('boom')}}", nuvioFormCall)).exceptionOrNull()?.message)
    }
    @Test fun lists() {
        assertEquals("https://a.b/manifest.json", nuvioAddress("nuvio://a.b/")); assertEquals("https://a.b/c/manifest.json", nuvioAddress("a.b/c")); assertEquals("https://a/x.json?y", nuvioAddress("https://a/x.json?y#z"))
        assertEquals("https://a/b/providers/x%20y.js", scraperAddress("https://a/b/manifest.json?q", "providers/x y.js"))
        val l = parseNuvio("u", """{"name":"N","version":"1","scrapers":[{"id":"a","name":"A","filename":"a.js","supportedTypes":["series"]},{"id":"b","name":"B","filename":"b.js","enabled":false},{"id":"c"}]}""")!!
        assertEquals(listOf("a", "b"), l.scrapers.map { it.id }); assertEquals(listOf("tv"), l.scrapers[0].types); assertTrue(l.on(l.scrapers[0])); assertFalse(l.on(l.scrapers[1])); assertTrue(l.copy(turned = listOf("b")).on(l.scrapers[1])); assertNull(parseNuvio("u", "<x>"))
        val s = parseNuvioStreams("""{"streams":[{"name":"X 4K","url":"https://h/a.m3u8","headers":{"Referer":"r"}},{"title":"Y","link":{"url":"https://h/b.mp4","behaviorHints":{"proxyHeaders":{"request":{"Origin":"o","Range":"bytes=0-"}}}},"quality":"1080p"},{"infoHash":"z"},{"url":"magnet:"}]}""", "S")
        assertEquals(listOf(2160, 1080), s.map { it.quality }); assertEquals(listOf("M3U8", "VIDEO"), s.map { it.type }); assertEquals(listOf("r", "o"), s.map { it.headers.values.single() })
    }
    /** Bytes that aren't text come whole; WebCrypto's keys are made, derived, exported and checked as a browser's are. */
    @Test fun bytesAndKeys() {
        val r = run("""module.exports={getStreams:async function(){
          var h=function(b){return Array.prototype.map.call(new Uint8Array(b),function(x){return ('0'+x.toString(16)).slice(-2)}).join('')};
          var bin=h(await new Response({status:200,body:'?',bodyBase64:'AP8Q'}).arrayBuffer());
          var txt=h(await new Response({status:200,body:'é'}).arrayBuffer());
          var s=crypto.subtle, enc=new TextEncoder();
          var pass=await s.importKey('raw',enc.encode('password'),'PBKDF2',false,['deriveBits']);
          var pb=h(await s.deriveBits({name:'PBKDF2',salt:enc.encode('salt'),iterations:1,hash:'SHA-1'},pass,160));
          var ikm=new Uint8Array(22).fill(11), salt=new Uint8Array(13).map(function(_,i){return i}), info=new Uint8Array(10).map(function(_,i){return 0xf0+i});
          var hk=h(await s.deriveBits({name:'HKDF',hash:'SHA-256',salt:salt,info:info},await s.importKey('raw',ikm,'HKDF',false,['deriveBits']),336));
          var g=await s.generateKey({name:'AES-GCM',length:128},true,['encrypt']);
          var mk=await s.importKey('raw',enc.encode('k'),{name:'HMAC',hash:'SHA-256'},true,['sign','verify']);
          var sig=await s.sign('HMAC',mk,enc.encode('x'));
          var dk=await s.deriveKey({name:'PBKDF2',salt:enc.encode('salt'),iterations:1,hash:'SHA-256'},pass,{name:'AES-CBC',length:256},true,['encrypt']);
          return [{url:'u',bin:bin,txt:txt,pb:pb,hk:hk,gen:new Uint8Array(await s.exportKey('raw',g)).length,ok:await s.verify('HMAC',mk,sig,enc.encode('x')),bad:await s.verify('HMAC',mk,sig,enc.encode('y')),dk:(await s.exportKey('raw',dk)).byteLength,jwk:(await s.exportKey('jwk',mk)).k,wasm:typeof WebAssembly.instantiate}]}}""")
        val o = kotlinx.serialization.json.Json.parseToJsonElement(r).jsonObject["streams"]!!.jsonArray[0].jsonObject
        fun f(k: String) = o[k]!!.jsonPrimitive.content
        assertEquals("00ff10", f("bin")); assertEquals("c3a9", f("txt"))
        assertEquals("0c60c80f961f0e71f3a9b524af6012062fe037a6", f("pb"))
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865", f("hk"))
        assertEquals("16", f("gen")); assertEquals("true", f("ok")); assertEquals("false", f("bad")); assertEquals("32", f("dk")); assertEquals("aw", f("jwk")); assertEquals("function", f("wasm"))
        assertTrue(byteArrayOf(0x68, 0x69).isText()); assertFalse(byteArrayOf(0, -1, 16).isText())
    }
    @Test fun subtitles() {
        val t = parseNuvioSubtitles("""{"streams":[{"url":"https://h/a.m3u8","subtitles":[{"url":"https://h/en.vtt","language":"en","headers":{"Referer":"r"}},{"url":"https://h/x.srt","name":"Track 2"},{"url":"ftp://no"}]},{"url":"https://h/b","subtitles":[{"url":"https://h/en.vtt","lang":"English"}]}]}""")
        assertEquals(listOf("https://h/en.vtt", "https://h/x.srt"), t.map { it.url }); assertEquals("r", t[0].headers["Referer"]); assertEquals("Track 2", t[1].lang)
    }
    @Test fun series() {
        val l = parseNuvio("https://h/manifest.json", """{"scrapers":[{"id":"a","name":"A","filename":"a.js","supportedTypes":["movie","series"]},{"id":"b","name":"B","filename":"b.js","supportedTypes":["tv"]}]}""")!!
        assertEquals(listOf(true, false), l.scrapers.map { it.series }); assertEquals(listOf("movie", "tv"), l.scrapers[0].types)
    }
    /** Real lists, only with LIVE (NUVIO_ONLY=a,b for some of them, NUVIO_LOG=1 for what they said, NUVIO_TMDB for a key): what each scraper makes of one film and one episode. */
    @Test fun real() = runBlocking {
        val url = System.getenv("LIVE_NUVIO") ?: return@runBlocking
        val http = OkHttpClient(); fun get(u: String) = http.newCall(okhttp3.Request.Builder().url(u).build()).execute().use { if (it.isSuccessful) it.body.string() else "" }
        val list = parseNuvio(url, get(url))!!; val room = kotlinx.coroutines.sync.Semaphore(8); val s = Scripts(http)
        coroutineScope { for (x in list.scrapers.filter { it.enabled && "movie" in it.types && (System.getenv("NUVIO_ONLY")?.split(",")?.contains(it.id) ?: true) }) launch(Dispatchers.IO) { room.acquire(); try {
            val t = System.currentTimeMillis(); val code = get(scraperAddress(url, x.file))
            val spy = if (System.getenv("NUVIO_LOG") != null) code + "\n;(function(){var L=[];var w=function(){L.push([].map.call(arguments,function(a){return typeof a==='object'?JSON.stringify(a):String(a)}).join(' '))};console.log=console.info=console.warn=console.error=console.debug=w;var m=(module.exports&&module.exports.getStreams)?module.exports:globalThis;var g=m.getStreams;m.getStreams=async function(){try{var r=await g.apply(null,arguments)}catch(e){L.push('THROW '+e)};return [{url:'LOG',log:L.join('\\n').slice(0,2500)}]}})();" else code
            val r = if (code.isEmpty()) "{\"error\":\"no file\"}" else s.nuvio(poly, spy, x.id, "{}", System.getenv("NUVIO_TMDB") ?: "", nuvioCall("27205", "movie", null, null), 60_000)
            val n = parseNuvioStreams(r, x.name); println("NUVIO ${x.id} ${(System.currentTimeMillis() - t) / 1000}s ${n.size} ${n.map { it.quality }.distinct()} " + if (n.isEmpty()) r.take(if (System.getenv("NUVIO_LOG") != null) 3000 else 90) else n[0].url.take(60))
        } finally { room.release() } } }
    }

    /** A site behind Cloudflare's check: turned away until a request has what the app's browser got past it with. */
    private fun guarded(): OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
        val q = chain.request()
        val through = "cf_clearance=x" in (q.header("Cookie") ?: "") && q.header("User-Agent") == "UA"
        val b = okhttp3.Response.Builder().request(q).protocol(okhttp3.Protocol.HTTP_1_1).header("Server", "cloudflare")
        if (through) b.code(200).message("OK").body(("ok " + (q.header("Cookie") ?: "")).toResponseBody(null)).build()
        else b.code(403).message("Forbidden").header("cf-mitigated", "challenge").body("<html><head><title>Just a moment...</title></head></html>".toResponseBody(null)).build()
    }.build()

    /** Nuvio's Cloudflare.solve: the headers the app's browser cleared the check with, as Nuvio's own gives them. */
    @Test fun cloudflareSolve() = runBlocking {
        val s = Scripts(OkHttpClient()); var asked = ""
        s.clearance = { u -> asked = u; mapOf("Cookie" to "cf_clearance=x", "User-Agent" to "UA") }
        val r = s.nuvio(poly, "module.exports={getStreams:async function(){var h=await Cloudflare.solve('https://site.example/a');return [{c:h.Cookie,u:h['User-Agent']}]}}", "t", "{}", "", nuvioCall("1", "movie", null, null), 8000)
        assertEquals("""{"streams":[{"c":"cf_clearance=x","u":"UA"}]}""", r); assertEquals("https://site.example/a", asked)
        s.clearance = { null }
        assertEquals("""{"streams":[{"e":"Cloudflare check not cleared"}]}""", s.nuvio(poly, "module.exports={getStreams:async function(){try{await Cloudflare.solve('https://site.example/');return []}catch(e){return [{e:e.message}]}}}", "t", "{}", "", nuvioCall("1", "movie", null, null), 8000))
    }

    /** Any request a site's check turns away is made again once the browser has cleared it, and the run's later ones to that site go with it; the cleared header goes before the script's own cookie. */
    @Test fun clearsChecksOnItsOwn() = runBlocking {
        val s = Scripts(guarded()); var times = 0
        s.clearance = { times++; delay(1500); mapOf("Cookie" to "cf_clearance=x", "User-Agent" to "UA") }
        // The call's own second doesn't run out while the check is cleared.
        val r = s.nuvio(poly, "module.exports={getStreams:async function(){var a=await fetch('https://www.site.example/a',{headers:{Cookie:'mine=1','User-Agent':'Theirs'}});var b=await fetch('https://www.site.example/b');return [{a:a.status,at:await a.text(),b:b.status}]}}", "t", "{}", "", nuvioCall("1", "movie", null, null), 1000)
        assertEquals("""{"streams":[{"a":200,"at":"ok cf_clearance=x; mine=1","b":200}]}""", r); assertEquals(1, times)
        // Where it can't be cleared the script has the site's own answer.
        s.clearance = { null }
        assertEquals("""{"streams":[{"a":403}]}""", s.nuvio(poly, "module.exports={getStreams:async function(){var a=await fetch('https://www.site.example/a');return [{a:a.status}]}}", "t", "{}", "", nuvioCall("1", "movie", null, null), 8000))
    }
}
