@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
package com.cinexdr

import kotlinx.cinterop.*
import kotlinx.coroutines.*
import platform.CoreGraphics.CGRectMake
import platform.Foundation.*
import platform.UIKit.*
import platform.WebKit.*
import platform.darwin.NSObject
import kotlin.coroutines.resume

internal fun topController(): UIViewController? {
    val scene = UIApplication.sharedApplication.connectedScenes.firstOrNull { it is UIWindowScene } as? UIWindowScene
    var c = scene?.windows?.firstNotNullOfOrNull { (it as? UIWindow)?.takeIf { w -> w.keyWindow }?.rootViewController } ?: return null
    while (true) c = c.presentedViewController ?: return c
}

internal class IosPage : WebPage {
    override var stopAt: String? = null
    override var onGo: ((String) -> Unit)? = null
    override var onAsk: ((String, String) -> Unit)? = null
    override var onShut: (() -> Unit)? = null
    private val told = object : NSObject(), WKScriptMessageHandlerProtocol {
        override fun userContentController(userContentController: WKUserContentController, didReceiveScriptMessage: WKScriptMessage) { val a = didReceiveScriptMessage.body as? List<*> ?: return; onAsk?.invoke(a.getOrNull(0).toString(), a.getOrNull(1)?.toString() ?: "GET") }
    }
    private val goes = object : NSObject(), WKNavigationDelegateProtocol {
        override fun webView(webView: WKWebView, decidePolicyForNavigationAction: WKNavigationAction, decisionHandler: (WKNavigationActionPolicy) -> Unit) {
            val u = decidePolicyForNavigationAction.request.URL?.absoluteString.orEmpty()
            onGo?.invoke(u)
            val stop = stopAt?.let { under(u, it) } == true || !(u.startsWith("http") || u.startsWith("about:") || u.startsWith("blob:") || u.startsWith("data:"))
            decisionHandler(if (stop) WKNavigationActionPolicy.WKNavigationActionPolicyCancel else WKNavigationActionPolicy.WKNavigationActionPolicyAllow)
        }
        override fun webViewWebContentProcessDidTerminate(webView: WKWebView) { onShut?.invoke() }
    }
    private val view: WKWebView
    private var shown: UIViewController? = null
    init {
        val c = WKWebViewConfiguration().apply {
            allowsInlineMediaPlayback = true; mediaTypesRequiringUserActionForPlayback = WKAudiovisualMediaTypeAll
            userContentController.addScriptMessageHandler(told, "sl")
            userContentController.addUserScript(WKUserScript(watchScript("webkit.messageHandlers.sl.postMessage([u, m]);"), WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart, false))
        }
        view = WKWebView(CGRectMake(0.0, 0.0, 390.0, 760.0), c).apply { navigationDelegate = goes; alpha = .01 }
        // Beneath the app: it draws and runs as a page in view does.
        (UIApplication.sharedApplication.connectedScenes.firstOrNull { it is UIWindowScene } as? UIWindowScene)?.windows?.firstNotNullOfOrNull { it as? UIWindow }?.insertSubview(view, 0)
    }
    override fun load(url: String, headers: Map<String, String>) { val u = NSURL.URLWithString(url) ?: return; view.loadRequest(NSMutableURLRequest.requestWithURL(u).apply { headers.forEach { (k, v) -> setValue(v, forHTTPHeaderField = k) } }) }
    override suspend fun eval(script: String): String? = withTimeoutOrNull(8000) { suspendCancellableCoroutine { go -> view.evaluateJavaScript(script) { r, _ -> if (go.isActive) go.resume(when (r) {
        null -> "null"
        else -> runCatching { NSJSONSerialization.dataWithJSONObject(r, NSJSONWritingFragmentsAllowed, null)?.toBytes()?.decodeToString() }.getOrNull()
    }) } } }
    override suspend fun cookies(url: String): Map<String, String> {
        val host = NSURL.URLWithString(url)?.host?.lowercase().orEmpty()
        return suspendCancellableCoroutine { go -> view.configuration.websiteDataStore.httpCookieStore.getAllCookies { all -> go.resume(all.orEmpty().mapNotNull { it as? NSHTTPCookie }.filter { c -> val d = c.domain.lowercase().removePrefix("."); host == d || host.endsWith(".$d") }.associate { it.name to it.value }) } }
    }
    override suspend fun agent() = eval("navigator.userAgent")?.trim('"')?.replace("\\/", "/") ?: AGENT
    override fun agent(name: String) { view.customUserAgent = name }
    private val shutter = object : NSObject(), UIAdaptivePresentationControllerDelegateProtocol { override fun presentationControllerDidDismiss(presentationController: UIPresentationController) { onShut?.invoke() } }
    private val doneAction = Action { onShut?.invoke() }
    override fun show(title: String, inside: Boolean) {
        view.removeFromSuperview(); view.alpha = 1.0
        val c = UIViewController().apply { setTitle(title); setView(this@IosPage.view); navigationItem.rightBarButtonItem = UIBarButtonItem(UIBarButtonSystemItem.UIBarButtonSystemItemClose, doneAction, NSSelectorFromString("go")) }
        val n = UINavigationController(c); n.presentationController?.delegate = shutter
        shown = n; topController()?.presentViewController(n, true, null)
    }
    override fun close() {
        view.stopLoading(); view.configuration.userContentController.removeScriptMessageHandlerForName("sl"); view.navigationDelegate = null
        shown?.dismissViewControllerAnimated(true, null); shown = null; view.removeFromSuperview()
    }
}
internal class Action(private val f: () -> Unit) : NSObject() { @ObjCAction fun go() = f() }

internal object IosPages : WebPages {
    override suspend fun open(): WebPage? = IosPage()
    override suspend fun forget(site: String) = suspendCancellableCoroutine<Unit> { go ->
        val jar = WKWebsiteDataStore.defaultDataStore().httpCookieStore
        jar.getAllCookies { all -> all.orEmpty().mapNotNull { it as? NSHTTPCookie }.filter { it.domain.removePrefix(".").let { d -> d == site || d.endsWith(".$site") } }.forEach { jar.deleteCookie(it, null) }; go.resume(Unit) }
    }
}
