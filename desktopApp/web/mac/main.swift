// CineXDR's pages on a Mac: WebKit in a process of its own, told what to do line by line (JSON) and ending with the app.
import AppKit
import Network
import WebKit

func say(_ o: [String: Any]) {
  guard let d = try? JSONSerialization.data(withJSONObject: o, options: [.fragmentsAllowed]) else { return }
  FileHandle.standardOutput.write(d + Data([10]))
}

final class Page: NSObject, WKNavigationDelegate, WKUIDelegate, WKScriptMessageHandler, NSWindowDelegate {
  let n: Int
  let view: WKWebView
  let window: NSWindow
  var stopAt: String?
  var closing = false
  /** Drawn in CineXDR's own window: its pictures sent there, as they change, while this runs. */
  var mirror: Timer?
  var lastFrame: Data?
  init(_ n: Int, _ watch: String) {
    self.n = n
    let c = WKWebViewConfiguration()
    c.mediaTypesRequiringUserActionForPlayback = .all
    if !watch.isEmpty { c.userContentController.addUserScript(WKUserScript(source: watch, injectionTime: .atDocumentStart, forMainFrameOnly: false)) }
    view = WKWebView(frame: NSRect(x: 0, y: 0, width: 980, height: 720), configuration: c)
    // Drawn, so that it runs as a page in view does, but nowhere to be seen.
    window = NSWindow(contentRect: NSRect(x: -20000, y: -20000, width: 980, height: 720), styleMask: [.titled, .closable, .resizable], backing: .buffered, defer: false)
    super.init()
    c.userContentController.add(self, name: "sl")
    view.customUserAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15"
    view.navigationDelegate = self
    view.uiDelegate = self
    window.isReleasedWhenClosed = false
    window.delegate = self
    window.contentView = view
    window.alphaValue = 0
    window.ignoresMouseEvents = true
    window.acceptsMouseMovedEvents = true
    window.orderBack(nil)
  }
  func userContentController(_ c: WKUserContentController, didReceive m: WKScriptMessage) {
    if let a = m.body as? [Any], let u = a.first as? String { say(["p": n, "ask": u, "m": a.count > 1 ? (a[1] as? String ?? "GET") : "GET"]) }
  }
  func webView(_ w: WKWebView, decidePolicyFor a: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
    let u = a.request.url?.absoluteString ?? ""
    if let s = stopAt, u == s || u.hasPrefix(s + "/") || u.hasPrefix(s + "?") || u.hasPrefix(s + "#") { say(["p": n, "go": u]); return decisionHandler(.cancel) }
    if !(u.hasPrefix("http") || u.hasPrefix("about:") || u.hasPrefix("blob:") || u.hasPrefix("data:")) { return decisionHandler(.cancel) }
    say(["p": n, "go": u])
    decisionHandler(.allow)
  }
  func webView(_ w: WKWebView, createWebViewWith c: WKWebViewConfiguration, for a: WKNavigationAction, windowFeatures f: WKWindowFeatures) -> WKWebView? {
    if window.alphaValue > 0, a.navigationType == .linkActivated { w.load(a.request) }
    return nil
  }
  func webViewWebContentProcessDidTerminate(_ w: WKWebView) { say(["p": n, "shut": true]) }
  func windowShouldClose(_ s: NSWindow) -> Bool { if !closing { say(["p": n, "shut": true]) }; return true }
  func show(_ title: String) {
    window.title = title
    window.alphaValue = 1
    window.ignoresMouseEvents = false
    window.setContentSize(NSSize(width: 980, height: 720))
    window.center()
    NSApp.setActivationPolicy(.regular)
    window.makeKeyAndOrderFront(nil)
    NSApp.activate(ignoringOtherApps: true)
  }
  /** Its page drawn in CineXDR's window, [w]×[h] points: it stays out of sight here, its pictures sent as they change. */
  func mirror(_ w: CGFloat, _ h: CGFloat) {
    window.setContentSize(NSSize(width: w, height: h))
    view.frame = NSRect(x: 0, y: 0, width: w, height: h)
    // Out of reach of the mouse (off every screen), it takes the pointer CineXDR sends.
    window.ignoresMouseEvents = false
    if mirror != nil { return }
    lastFrame = nil
    mirror = Timer.scheduledTimer(withTimeInterval: 0.15, repeats: true) { [weak self] _ in self?.frame() }
  }
  func frame() {
    let c = WKSnapshotConfiguration()
    c.afterScreenUpdates = false
    view.takeSnapshot(with: c) { [weak self] image, _ in
      guard let self = self, self.mirror != nil, let image = image, let cg = image.cgImage(forProposedRect: nil, context: nil, hints: nil) else { return }
      guard let jpeg = NSBitmapImageRep(cgImage: cg).representation(using: .jpeg, properties: [.compressionFactor: 0.75]), jpeg != self.lastFrame else { return }
      self.lastFrame = jpeg
      say(["p": self.n, "frame": jpeg.base64EncodedString(), "w": cg.width, "h": cg.height])
    }
  }
  /** The person's pointer in CineXDR's window, at [x], [y] points from the page's top left. */
  func pointer(_ kind: String, _ x: CGFloat, _ y: CGFloat) {
    let type: NSEvent.EventType
    switch kind { case "down": type = .leftMouseDown; case "up": type = .leftMouseUp; case "drag": type = .leftMouseDragged; default: type = .mouseMoved }
    let at = NSPoint(x: x, y: view.bounds.height - y)
    guard let e = NSEvent.mouseEvent(with: type, location: at, modifierFlags: [], timestamp: ProcessInfo.processInfo.systemUptime, windowNumber: window.windowNumber, context: nil, eventNumber: 0, clickCount: kind == "move" ? 0 : 1, pressure: kind == "down" || kind == "drag" ? 1 : 0) else { return }
    // Straight to the view under it: through the window, a click on a window that isn't the active one would only activate it.
    let target = view.hitTest(view.convert(at, to: view.superview)) ?? view
    switch type { case .leftMouseDown: target.mouseDown(with: e); case .leftMouseUp: target.mouseUp(with: e); case .leftMouseDragged: target.mouseDragged(with: e); default: target.mouseMoved(with: e) }
  }
  func close() {
    mirror?.invalidate(); mirror = nil
    closing = true
    view.stopLoading()
    view.configuration.userContentController.removeScriptMessageHandler(forName: "sl")
    window.orderOut(nil)
    window.contentView = nil
  }
}

var pages: [Int: Page] = [:]
func cookies(_ url: String, _ f: @escaping ([HTTPCookie]) -> Void) {
  let host = URL(string: url)?.host?.lowercased() ?? ""
  WKWebsiteDataStore.default().httpCookieStore.getAllCookies { all in
    f(all.filter { c in let d = c.domain.lowercased().hasPrefix(".") ? String(c.domain.lowercased().dropFirst()) : c.domain.lowercased(); return host == d || host.hasSuffix("." + d) })
  }
}
func heard(_ o: [String: Any]) {
  let p = o["p"] as? Int ?? 0, n = o["n"] as? Int ?? 0
  switch o["op"] as? String {
  case "open": pages[p] = Page(p, o["watch"] as? String ?? "")
  case "load":
    guard let u = URL(string: o["url"] as? String ?? "") else { return }
    var r = URLRequest(url: u)
    for (k, v) in o["headers"] as? [String: String] ?? [:] { r.setValue(v, forHTTPHeaderField: k) }
    pages[p]?.view.load(r)
  case "eval":
    guard let page = pages[p] else { return say(["n": n, "r": NSNull()]) }
    page.view.evaluateJavaScript(o["js"] as? String ?? "") { r, _ in
      let d = r.flatMap { try? JSONSerialization.data(withJSONObject: $0, options: [.fragmentsAllowed]) }
      say(["n": n, "r": d.flatMap { String(data: $0, encoding: .utf8) } ?? "null"])
    }
  case "cookies": cookies(o["url"] as? String ?? "") { all in say(["n": n, "r": Dictionary(all.map { ($0.name, $0.value) }, uniquingKeysWith: { a, _ in a })]) }
  case "forget": cookies("https://" + (o["site"] as? String ?? "")) { _ in
    let site = o["site"] as? String ?? ""
    let jar = WKWebsiteDataStore.default().httpCookieStore
    jar.getAllCookies { all in
      for c in all { let d = c.domain.hasPrefix(".") ? String(c.domain.dropFirst()) : c.domain; if d == site || d.hasSuffix("." + site) { jar.delete(c) } }
      say(["n": n, "r": true])
    }
  }
  case "agent": pages[p]?.view.customUserAgent = o["name"] as? String
  case "stop": pages[p]?.stopAt = o["at"] as? String
  case "show": pages[p]?.show(o["title"] as? String ?? "CineXDR")
  case "mirror": pages[p]?.mirror(CGFloat(o["w"] as? Double ?? 980), CGFloat(o["h"] as? Double ?? 720))
  case "pointer": pages[p]?.pointer(o["kind"] as? String ?? "move", CGFloat(o["x"] as? Double ?? 0), CGFloat(o["y"] as? Double ?? 0))
  case "scroll":
    let x = o["x"] as? Double ?? 0, y = o["y"] as? Double ?? 0, dx = o["dx"] as? Double ?? 0, dy = o["dy"] as? Double ?? 0
    // The nearest part under the pointer that scrolls, else the page.
    pages[p]?.view.evaluateJavaScript("(function(){var e=document.elementFromPoint(\(x),\(y));while(e&&e!==document.body&&e!==document.documentElement&&!(e.scrollHeight>e.clientHeight&&/(auto|scroll)/.test(getComputedStyle(e).overflowY)))e=e.parentElement;(e&&e!==document.body&&e!==document.documentElement?e:window).scrollBy(\(dx),\(dy))})()")
  case "close":
    pages.removeValue(forKey: p)?.close()
    if !pages.values.contains(where: { $0.window.alphaValue > 0 }) { NSApp.setActivationPolicy(.accessory) }
  default: break
  }
}

/// The proxy set in CineXDR (host:port, from the app): every page goes through it but this Mac's own and its network's. WebKit has it from macOS 14.
func proxied() {
  guard #available(macOS 14.0, *) else { return }
  guard let at = ProcessInfo.processInfo.environment["CINEXDR_PROXY"], let colon = at.lastIndex(of: ":"), let port = NWEndpoint.Port(String(at[at.index(after: colon)...])) else { return }
  let host = String(at[..<colon]).trimmingCharacters(in: CharacterSet(charactersIn: "[]"))
  var p = ProxyConfiguration(httpCONNECTProxy: .hostPort(host: NWEndpoint.Host(host), port: port))
  p.excludedDomains = ["localhost", "local", "lan", "127.0.0.1", "::1"]
  p.allowFailover = false
  WKWebsiteDataStore.default().proxyConfigurations = [p]
}
proxied()
let app = NSApplication.shared
app.setActivationPolicy(.accessory)
// Copy and paste, for a password from elsewhere.
let menu = NSMenu(), edit = NSMenuItem(), items = NSMenu(title: "Edit")
for (t, s, k) in [("Cut", "cut:", "x"), ("Copy", "copy:", "c"), ("Paste", "paste:", "v"), ("Select All", "selectAll:", "a"), ("Close", "performClose:", "w")] { items.addItem(withTitle: t, action: NSSelectorFromString(s), keyEquivalent: k) }
menu.addItem(NSMenuItem()); edit.submenu = items; menu.addItem(edit); app.mainMenu = menu
Thread.detachNewThread {
  while let l = readLine() {
    if let o = (try? JSONSerialization.jsonObject(with: Data(l.utf8))) as? [String: Any] { DispatchQueue.main.async { heard(o) } }
  }
  exit(0)
}
app.run()
