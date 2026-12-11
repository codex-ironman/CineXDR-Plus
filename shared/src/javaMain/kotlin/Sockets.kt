package com.cinexdr

import okhttp3.*

fun openSocket(http: OkHttpClient, url: String, onText: (String) -> Unit, onEnd: (Int) -> Unit): Socket {
    val over = java.util.concurrent.atomic.AtomicBoolean()
    fun end(code: Int) { if (over.compareAndSet(false, true)) onEnd(code) }
    val ws = http.newBuilder().readTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS).connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS).build().newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) = onText(text)
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); end(code) }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = end(code)
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = end(-1)
    })
    return object : Socket { override fun send(text: String) { ws.send(text) }; override fun close() { if (!ws.close(1000, null)) ws.cancel() } }
}
