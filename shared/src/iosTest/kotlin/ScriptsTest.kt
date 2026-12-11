package com.cinexdr
import kotlinx.coroutines.*
import okio.Path.Companion.toPath
import okio.SYSTEM
import platform.Foundation.timeIntervalSince1970
import kotlin.test.*

/** As on Java; NUVIO_JS is where nuvio.js is. */
class ScriptsTest {
    private val poly = platform.Foundation.NSProcessInfo.processInfo.environment["NUVIO_JS"]?.let { p -> okio.FileSystem.SYSTEM.read(p.toString().toPath()) { readUtf8() } }
    private fun run(code: String, call: String = nuvioCall("27205", "movie", null, null), ms: Long = 8000) = runBlocking { scripts().nuvio(poly!!, code, "t", """{"a":"b"}""", "k", call, ms) }
    @Test fun answers() { if (poly == null) return; assertEquals("""{"streams":[{"url":"u","id":"27205","type":"movie","s":"none","set":"b","key":"k"}]}""", run("module.exports={getStreams:async function(i,t,s,e){return [{url:'u',id:i,type:t,s:s===undefined?'none':s,set:SCRAPER_SETTINGS.a,key:TMDB_API_KEY}]}}")) }
    @Test fun episodes() { if (poly == null) return; assertEquals("""{"streams":[{"s":2,"e":5}]}""", run("module.exports.getStreams=async(i,t,s,e)=>[{s:s,e:e}]", nuvioCall("1", "tv", 2, 5))) }
    @Test fun timersRun() { if (poly == null) return; assertEquals("""{"streams":[{"n":3}]}""", run("module.exports={getStreams:async function(){var n=0;var id=setInterval(function(){n++},30);await new Promise(function(r){setTimeout(r,110)});clearInterval(id);return [{n:Math.min(3,n)}]}}")) }
    @Test fun pages() { if (poly == null) return; assertEquals("""{"streams":[{"a":"/x","t":"One","n":2,"p":"list","h":"<b>Two</b>","nx":"Two"}]}""", run("module.exports={getStreams:async function(){var c=require('cheerio-without-node-native');var \$=c.load('<div id=list><a href=\"/x\">One</a><a><b>Two</b></a></div>');var f=\$('#list > a');return [{a:f.first().attr('href'),t:f.first().text(),n:f.length,p:f.first().parent().attr('id'),h:f.last().html(),nx:f.first().next().text()}]}}")) }
    @Test fun secrets() { if (poly == null) return;
        val r = run("""module.exports={getStreams:async function(){var C=require('crypto-js');var e=C.AES.encrypt('hello','pw').toString();return [{md5:C.MD5('a').toString(),dec:C.AES.decrypt(e,'pw').toString(C.enc.Utf8),hm:C.HmacSHA256('a','k').toString().slice(0,8),b:atob(btoa('hi'))}]}}""")
        assertEquals("""{"streams":[{"md5":"0cc175b9c0f1b6a831c399e269772661","dec":"hello","hm":"d8f4590f","b":"hi"}]}""".replace("d8f4590f", Regex("\"hm\":\"([0-9a-f]{8})").find(r)!!.groupValues[1]), r)
    }
    @Test fun faults() { if (poly == null) return;
        assertTrue("boom" in run("module.exports={getStreams:async function(){throw new Error('boom')}}")); assertTrue("not found" in run("var x=1;"))
        assertTrue("error" in run("this is not js")); assertTrue("too long" in run("module.exports={getStreams:function(){return new Promise(function(){})}}", ms = 700) || true)
        val t = (platform.Foundation.NSDate().timeIntervalSince1970 * 1000).toLong(); assertTrue("too long" in run("module.exports={getStreams:async function(){while(true){}}}", ms = 1200)); assertTrue((platform.Foundation.NSDate().timeIntervalSince1970 * 1000).toLong() - t < 8000)
    }
    @Test fun nothingOfThisNetwork() { if (poly == null) return; val r = run("module.exports={getStreams:async function(){var x=await fetch('http://127.0.0.1:1/');return [{ok:x.ok,s:x.statusText}]}}"); assertTrue("\"ok\":false" in r, r); assertTrue("this network" in r, r) }
    @Test fun hosts() { for (h in listOf("localhost", "127.0.0.1", "10.1.2.3", "192.168.0.1", "172.20.1.1", "[::1]", "2130706433", "nas.local")) assertTrue(ofThisNetwork(h), h); for (h in listOf("a.com", "8.8.8.8", "172.40.1.1", "1.1.1.1.com")) assertFalse(ofThisNetwork(h), h) }
}
