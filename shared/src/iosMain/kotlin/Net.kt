@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
package com.cinexdr

import coil3.annotation.ExperimentalCoilApi
import coil3.network.*
import kotlinx.cinterop.*
import kotlinx.coroutines.suspendCancellableCoroutine
import okio.Buffer
import platform.Foundation.*
import platform.darwin.NSObject
import platform.posix.memcpy
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

fun NSData.toBytes(): ByteArray { val n = length.toInt(); val out = ByteArray(n); if (n > 0) out.usePinned { memcpy(it.addressOf(0), bytes, length) }; return out }
fun ByteArray.data(): NSData = if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.convert()) }

class NetError(message: String) : Exception(message)
class Got(val code: Int, val data: NSData, val url: String, val headers: Map<String, String>) { val text get() = data.toBytes().decodeToString(); fun header(n: String) = headers[n.lowercase()] }

/** Asks over the system's own connections: no cookies or pages kept, as each source minds its own. */
object Net {
    private val config get() = NSURLSessionConfiguration.ephemeralSessionConfiguration.apply { HTTPShouldSetCookies = false; HTTPCookieStorage = null; URLCache = null; HTTPMaximumConnectionsPerHost = 12; timeoutIntervalForRequest = 30.0 }
    private class Stay : NSObject(), NSURLSessionTaskDelegateProtocol {
        override fun URLSession(session: NSURLSession, task: NSURLSessionTask, willPerformHTTPRedirection: NSHTTPURLResponse, newRequest: NSURLRequest, completionHandler: (NSURLRequest?) -> Unit) = completionHandler(null)
    }
    private val following = NSURLSession.sessionWithConfiguration(config)
    private val staying = NSURLSession.sessionWithConfiguration(config, Stay(), null)
    fun request(url: String, headers: Map<String, String> = emptyMap(), method: String? = null, body: ByteArray? = null, seconds: Double = 30.0): NSMutableURLRequest {
        val u = NSURL.URLWithString(url) ?: throw NetError("Not an address: $url")
        return NSMutableURLRequest.requestWithURL(u).apply {
            setTimeoutInterval(seconds); setHTTPMethod(method ?: if (body != null) "POST" else "GET"); setHTTPShouldHandleCookies(false)
            headers.forEach { (k, v) -> setValue(v, forHTTPHeaderField = k) }
            if (body != null) setHTTPBody(body.data())
        }
    }
    suspend fun ask(r: NSURLRequest, follow: Boolean = true): Got = suspendCancellableCoroutine { go ->
        val task = (if (follow) following else staying).dataTaskWithRequest(r) { data, answer, error ->
            val a = answer as? NSHTTPURLResponse
            if (!go.isActive) {} else if (a == null) go.resumeWithException(NetError(error?.localizedDescription ?: "No answer"))
            else go.resume(Got(a.statusCode.toInt(), data ?: NSData(), a.URL?.absoluteString ?: r.URL?.absoluteString.orEmpty(), a.allHeaderFields.entries.associate { (it.key as? String).orEmpty().lowercase() to it.value.toString() }))
        }
        go.invokeOnCancellation { task.cancel() }
        task.resume()
    }
    /** As it comes, on one thread of its own. [onHead] and [onData] say whether to go on; stopped by them, it just ends. */
    private class Flow(val onHead: (Int, Map<String, String>) -> Boolean, val onData: (ByteArray) -> Boolean, val follow: Boolean, val onEnd: (NSError?) -> Unit) : NSObject(), NSURLSessionDataDelegateProtocol {
        override fun URLSession(session: NSURLSession, task: NSURLSessionTask, willPerformHTTPRedirection: NSHTTPURLResponse, newRequest: NSURLRequest, completionHandler: (NSURLRequest?) -> Unit) = completionHandler(if (follow) newRequest else null)
        private var stopped = false
        override fun URLSession(session: NSURLSession, dataTask: NSURLSessionDataTask, didReceiveResponse: NSURLResponse, completionHandler: (NSURLSessionResponseDisposition) -> Unit) {
            val a = didReceiveResponse as? NSHTTPURLResponse
            val go = a != null && onHead(a.statusCode.toInt(), a.allHeaderFields.entries.associate { (it.key as? String).orEmpty().lowercase() to it.value.toString() })
            if (!go) stopped = true
            completionHandler(if (go) NSURLSessionResponseAllow else NSURLSessionResponseCancel)
        }
        override fun URLSession(session: NSURLSession, dataTask: NSURLSessionDataTask, didReceiveData: NSData) { if (!stopped && !onData(didReceiveData.toBytes())) { stopped = true; dataTask.cancel() } }
        override fun URLSession(session: NSURLSession, task: NSURLSessionTask, didCompleteWithError: NSError?) { session.finishTasksAndInvalidate(); onEnd(if (stopped) null else didCompleteWithError) }
    }
    suspend fun stream(r: NSURLRequest, onHead: (Int, Map<String, String>) -> Boolean, follow: Boolean = true, onData: (ByteArray) -> Boolean): Unit = suspendCancellableCoroutine { go ->
        val queue = NSOperationQueue().apply { maxConcurrentOperationCount = 1 }
        val s = NSURLSession.sessionWithConfiguration(config, Flow(onHead, onData, follow) { e -> if (go.isActive) { if (e == null) go.resume(Unit) else go.resumeWithException(NetError(e.localizedDescription)) } }, queue)
        val task = s.dataTaskWithRequest(r)
        go.invokeOnCancellation { task.cancel() }
        task.resume()
    }
    fun socket(url: String, onText: (String) -> Unit, onEnd: (Int) -> Unit): Socket {
        val task = following.webSocketTaskWithURL(NSURL.URLWithString(url)!!); var over = false
        fun end(code: Int) { if (!over) { over = true; onEnd(code) } }
        fun listen() { task.receiveMessageWithCompletionHandler { m, e ->
            if (m != null) { m.string?.let(onText); if (!over) listen() }
            else end(task.closeCode.toInt().takeIf { it > 0 } ?: -1)
            if (m == null && e == null) end(-1)
        } }
        task.resume(); listen()
        return object : Socket {
            override fun send(text: String) { task.sendMessage(NSURLSessionWebSocketMessage(string = text)) { e -> if (e != null) end(-1) } }
            override fun close() { task.cancelWithCloseCode(NSURLSessionWebSocketCloseCodeNormalClosure, null); end(1000) }
        }
    }
}

/** Pictures by the same way. */
@OptIn(ExperimentalCoilApi::class)
object PictureNet : NetworkClient {
    override suspend fun <T> executeRequest(request: NetworkRequest, block: suspend (NetworkResponse) -> T): T {
        val body = request.body?.let { b -> Buffer().also { b.writeTo(it) }.readByteArray() }
        val r = Net.request(request.url, request.headers.asMap().mapValues { it.value.joinToString(", ") }, request.method, body)
        val from = (NSDate().timeIntervalSince1970 * 1000).toLong(); val got = Net.ask(r)
        val headers = NetworkHeaders.Builder().apply { got.headers.forEach { (k, v) -> if (k != "content-encoding") this[k] = v } }.build()
        return block(NetworkResponse(got.code, from, (NSDate().timeIntervalSince1970 * 1000).toLong(), headers, NetworkResponseBody(Buffer().write(got.data.toBytes()))))
    }
}
