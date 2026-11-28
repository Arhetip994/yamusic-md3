import UIKit

@UIApplicationMain
final class AppDelegate: UIResponder, UIApplicationDelegate {
    var window: UIWindow?

    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]?
    ) -> Bool {
        let win = UIWindow(frame: UIScreen.main.bounds)
        self.window = win
        showInitialScreen()
        win.makeKeyAndVisible()
        return true
    }

    private func showInitialScreen() {
        if let token = YandexApi.shared.token, !token.isEmpty {
            AudioPlayer.shared.refreshLibrary()
            showMain()
        } else {
            showAuth()
        }
    }

    private func showAuth() {
        let auth = AuthViewController()
        auth.onAuthenticated = { [weak self] in
            self?.showMain()
        }
        window?.rootViewController = auth
    }

    private func showMain() {
        let main = MainTabBarController()
        main.onSignOut = { [weak self] in
            self?.showAuth()
        }
        window?.rootViewController = main
    }
}
