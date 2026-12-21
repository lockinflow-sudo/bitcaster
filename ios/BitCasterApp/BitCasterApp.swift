import SwiftUI
import UIKit
import BitCasterCore
import BitCasterAV
import BitCasterUI

/// Routes `.windowExternalDisplayNonInteractive` scenes (AirPlay Screen Mirroring / HDMI / USB-C)
/// to `ExternalDisplaySceneDelegate` so BitCaster renders full-screen game video on the TV while
/// turning the iPhone into a dedicated controller.
final class BitCasterAppDelegate: NSObject, UIApplicationDelegate {
    func application(
        _ application: UIApplication,
        configurationForConnecting connectingSceneSession: UISceneSession,
        options: UIScene.ConnectionOptions
    ) -> UISceneConfiguration {
        if connectingSceneSession.role == .windowExternalDisplayNonInteractive {
            let config = UISceneConfiguration(
                name: "External Display",
                sessionRole: connectingSceneSession.role
            )
            config.delegateClass = ExternalDisplaySceneDelegate.self
            return config
        }
        return UISceneConfiguration(name: nil, sessionRole: connectingSceneSession.role)
    }
}

@MainActor
final class ExternalDisplaySceneDelegate: NSObject, UIWindowSceneDelegate {
    func scene(
        _ scene: UIScene,
        willConnectTo session: UISceneSession,
        options connectionOptions: UIScene.ConnectionOptions
    ) {
        guard let windowScene = scene as? UIWindowScene else { return }
        AirPlayManager.shared.registerExternalScene(windowScene)
    }

    func sceneDidDisconnect(_ scene: UIScene) {
        guard let windowScene = scene as? UIWindowScene else { return }
        AirPlayManager.shared.unregisterExternalScene(windowScene)
    }
}

/// Native iOS / iPadOS BitCaster app entry point.
///
/// - Launches `LibraryView` backed by `GamesStore`, `SettingsStore`, and `AirPlayManager.shared`.
/// - Imports `.nes`, `.gb`, `.gbc`, and `.zip` ROMs opened from the Files app or AirDrop via `.onOpenURL`.
/// - Supports AirPlay Screen Mirroring / HDMI external display TV casting managed by `AirPlayManager.shared`
///   while turning the iPhone into a full-width Astra controller with Link Monitor.
/// - Preserves saves across backgrounding/inactivity via `scenePhase` inside `GamePlayView`.
@main
struct BitCasterApp: App {
    @UIApplicationDelegateAdaptor(BitCasterAppDelegate.self) private var appDelegate

    private let store = GamesStore()
    @StateObject private var settings = SettingsStore()
    @ObservedObject private var airPlay = AirPlayManager.shared
    @ViewState private var pendingImportURL: URL?

    var body: some Scene {
        WindowGroup {
            LibraryView(
                store: store,
                settings: settings,
                airPlay: airPlay,
                externalImportURL: $pendingImportURL
            )
            .preferredColorScheme(.dark)
            .onOpenURL { url in
                pendingImportURL = url
            }
        }
    }
}
