import Shared
import UIKit

/// Holds the app's page, and does what it says of the system's bars and how the phone is held.
final class Root: UIViewController {
  private let page = Shared.shared.controller()
  override func viewDidLoad() {
    super.viewDidLoad()
    view.backgroundColor = UIColor(red: 0x0B / 255, green: 0x0C / 255, blue: 0x0F / 255, alpha: 1)
    UIDevice.current.beginGeneratingDeviceOrientationNotifications()
    addChild(page)
    page.view.frame = view.bounds
    page.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
    view.addSubview(page.view)
    page.didMove(toParent: self)
    Window.shared.onChange = { [weak self] in DispatchQueue.main.async { self?.settle() } }
  }
  private var way: Int32 = 0
  private func settle() {
    setNeedsStatusBarAppearanceUpdate()
    setNeedsUpdateOfHomeIndicatorAutoHidden()
    guard way != Window.shared.way else { return }
    way = Window.shared.way
    setNeedsUpdateOfSupportedInterfaceOrientations()
    // Let go, it turns back to how the phone is held.
    let to: UIInterfaceOrientationMask = way != 0 || UIDevice.current.userInterfaceIdiom == .pad ? supportedInterfaceOrientations : UIDevice.current.orientation.isLandscape ? .landscape : .portrait
    view.window?.windowScene?.requestGeometryUpdate(.iOS(interfaceOrientations: to)) { _ in }
  }
  override var childForStatusBarStyle: UIViewController? { nil }
  override var childForStatusBarHidden: UIViewController? { nil }
  override var childForHomeIndicatorAutoHidden: UIViewController? { nil }
  override var preferredStatusBarStyle: UIStatusBarStyle { Window.shared.lightBars ? .darkContent : .lightContent }
  override var prefersStatusBarHidden: Bool { Window.shared.hideBars }
  override var prefersHomeIndicatorAutoHidden: Bool { Window.shared.hideBars }
  override var supportedInterfaceOrientations: UIInterfaceOrientationMask {
    if UIDevice.current.userInterfaceIdiom == .pad { return .all }
    switch Window.shared.way { case 1: return .portrait; case 2: return .landscape; default: return .allButUpsideDown }
  }
}

final class AppScene: UIResponder, UIWindowSceneDelegate {
  var window: UIWindow?
  func scene(_ scene: UIScene, willConnectTo session: UISceneSession, options: UIScene.ConnectionOptions) {
    guard let s = scene as? UIWindowScene else { return }
    let w = UIWindow(windowScene: s)
    w.rootViewController = Root()
    w.makeKeyAndVisible()
    window = w
    options.urlContexts.forEach { Shared.shared.offer(link: $0.url.absoluteString) }
  }
  func scene(_ scene: UIScene, openURLContexts contexts: Set<UIOpenURLContext>) {
    contexts.forEach { Shared.shared.offer(link: $0.url.absoluteString) }
  }
}

final class AppDelegate: UIResponder, UIApplicationDelegate {
  func application(_ app: UIApplication, configurationForConnecting s: UISceneSession, options: UIScene.ConnectionOptions) -> UISceneConfiguration {
    let c = UISceneConfiguration(name: nil, sessionRole: s.role)
    c.delegateClass = AppScene.self
    return c
  }
}

UIApplicationMain(CommandLine.argc, CommandLine.unsafeArgv, nil, NSStringFromClass(AppDelegate.self))
