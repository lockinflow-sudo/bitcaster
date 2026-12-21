import SwiftUI
import Combine
#if os(iOS)
import UIKit
#endif

// MARK: - AirPlay & External Display Manager

/// Observes connected external displays (AirPlay Mirroring / HDMI / USB-C display) on iOS
/// and hosts a dedicated full-screen game window on the TV while the phone switches into
/// full-width Controller Mode with a Link Monitor.
///
/// On macOS, provides a clean stub reporting `isCasting = false`.
@MainActor
public final class AirPlayManager: ObservableObject {
    /// Shared instance so UIKit external-display scene delegates can hand TV scenes straight to SwiftUI.
    public static let shared = AirPlayManager()

    @Published public private(set) var isExternalDisplayConnected: Bool = false
    @Published public private(set) var externalScreenName: String? = nil
    @Published public var preferPhoneDisplay: Bool = false

    /// True when the game should render on the external TV and the device acts as a controller.
    public var isCasting: Bool {
        isExternalDisplayConnected && !preferPhoneDisplay
    }

    #if os(iOS)
    private weak var registeredExternalScene: UIWindowScene?
    private var externalWindow: UIWindow?
    private var contentProvider: (() -> AnyView)?
    private var observers: [NSObjectProtocol] = []
    #endif

    public init() {
        #if os(iOS)
        setupObservers()
        refreshExternalScreens()
        #endif
    }

    #if os(iOS)
    /// Called by `ExternalDisplaySceneDelegate` when iOS connects an AirPlay Screen Mirroring
    /// or HDMI/USB-C external display scene (`.windowExternalDisplayNonInteractive`).
    public func registerExternalScene(_ scene: UIWindowScene) {
        registeredExternalScene = scene
        preferPhoneDisplay = false
        refreshExternalScreens()
    }

    /// Called by `ExternalDisplaySceneDelegate` when the external display disconnects.
    public func unregisterExternalScene(_ scene: UIWindowScene) {
        if registeredExternalScene === scene {
            registeredExternalScene = nil
        }
        preferPhoneDisplay = false
        refreshExternalScreens()
    }
    #endif

    deinit {
        #if os(iOS)
        for token in observers {
            NotificationCenter.default.removeObserver(token)
        }
        #endif
    }

    /// Attaches SwiftUI content (e.g. `MetalVideoView`) to the external TV display whenever casting is active.
    public func attachExternalContent<Content: View>(@ViewBuilder _ content: @escaping () -> Content) {
        #if os(iOS)
        contentProvider = { AnyView(content()) }
        updateExternalWindow()
        #endif
    }

    /// Detaches any active external TV content and tears down the secondary window.
    public func detachExternalContent() {
        #if os(iOS)
        contentProvider = nil
        teardownExternalWindow()
        #endif
    }

    /// Toggles between showing the game on the connected external display or keeping it on the phone.
    public func toggleDisplayTarget() {
        guard isExternalDisplayConnected else { return }
        preferPhoneDisplay.toggle()
        #if os(iOS)
        updateExternalWindow()
        #endif
    }

    #if os(iOS)
    private func setupObservers() {
        let nc = NotificationCenter.default
        observers.append(
            nc.addObserver(forName: UIScreen.didConnectNotification, object: nil, queue: .main) { [weak self] _ in
                Task { @MainActor in
                    self?.preferPhoneDisplay = false
                    self?.refreshExternalScreens()
                }
            }
        )
        observers.append(
            nc.addObserver(forName: UIScreen.didDisconnectNotification, object: nil, queue: .main) { [weak self] _ in
                Task { @MainActor in
                    self?.preferPhoneDisplay = false
                    self?.refreshExternalScreens()
                }
            }
        )
        observers.append(
            nc.addObserver(forName: UIScene.didActivateNotification, object: nil, queue: .main) { [weak self] _ in
                Task { @MainActor in
                    self?.refreshExternalScreens()
                }
            }
        )
        observers.append(
            nc.addObserver(forName: UIScene.didDisconnectNotification, object: nil, queue: .main) { [weak self] _ in
                Task { @MainActor in
                    self?.refreshExternalScreens()
                }
            }
        )
    }

    private func externalWindowScene() -> UIWindowScene? {
        if let registered = registeredExternalScene, registered.activationState != .unattached {
            return registered
        }
        return UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .first { scene in
                scene.session.role == .windowExternalDisplayNonInteractive
                    && scene.activationState != .unattached
            }
    }

    private func refreshExternalScreens() {
        // Rely strictly on UIWindowScene's `.windowExternalDisplayNonInteractive` role.
        // Checking `UIScreen.screens.count > 1` falsely triggers on dual-screen/foldable
        // iPhones and screen-mirroring sessions that are not external TV displays.
        if let scene = externalWindowScene() {
            isExternalDisplayConnected = true
            let w = Int(scene.screen.bounds.width * scene.screen.scale)
            let h = Int(scene.screen.bounds.height * scene.screen.scale)
            externalScreenName = "TV Display (\(w)×\(h))"
            updateExternalWindow()
            return
        }

        isExternalDisplayConnected = false
        externalScreenName = nil
        teardownExternalWindow()
    }

    private func updateExternalWindow() {
        guard isCasting, let provider = contentProvider, let scene = externalWindowScene() else {
            teardownExternalWindow()
            return
        }

        let host = UIHostingController(rootView: provider().ignoresSafeArea().background(Color.black))
        host.view.backgroundColor = .black

        let win = externalWindow ?? UIWindow(windowScene: scene)
        win.windowScene = scene
        win.frame = scene.screen.bounds
        win.backgroundColor = .black
        win.rootViewController = host
        win.isHidden = false
        externalWindow = win
    }

    private func teardownExternalWindow() {
        externalWindow?.isHidden = true
        externalWindow?.rootViewController = nil
        externalWindow = nil
    }
    #endif
}

// MARK: - Play on TV Instructions Sheet

/// Replaces the audio-only `AVRoutePickerView` with clear Screen Mirroring / HDMI instructions,
/// or a quick display-target toggle when an external TV display is already connected.
public struct PlayOnTVSheet: View {
    @ObservedObject public var airPlay: AirPlayManager
    public var onDone: () -> Void

    public init(airPlay: AirPlayManager, onDone: @escaping () -> Void) {
        self.airPlay = airPlay
        self.onDone = onDone
    }

    public var body: some View {
        ZStack {
            AstraTheme.sheetBackground.ignoresSafeArea()
            VStack(spacing: 18) {
                AstraCastIconView(isCasting: airPlay.isCasting, size: 34, idleColor: AstraTheme.mint)

                Text(airPlay.isExternalDisplayConnected ? "TV Connected" : "Play on TV")
                    .font(AstraTheme.hardwareLabel(21, weight: .bold))
                    .foregroundColor(.white)

                if airPlay.isExternalDisplayConnected {
                    Text(airPlay.externalScreenName ?? "External Display")
                        .font(AstraTheme.hardwareLabel(14, weight: .semibold))
                        .foregroundColor(AstraTheme.mint)

                    Button {
                        airPlay.toggleDisplayTarget()
                        onDone()
                    } label: {
                        Text(airPlay.isCasting ? "Show game on this device" : "Move game to TV")
                            .frame(maxWidth: .infinity)
                            .frame(height: 46)
                    }
                    .buttonStyle(AstraHardwareButtonStyle(primary: true, cornerRadius: 12))
                } else {
                    VStack(alignment: .leading, spacing: 12) {
                        stepRow(
                            number: "1",
                            icon: "hand.draw",
                            text: "Swipe down from the top-right corner to open Control Center."
                        )
                        stepRow(
                            number: "2",
                            icon: "rectangle.on.rectangle",
                            text: "Tap Screen Mirroring and pick your Apple TV or AirPlay 2 TV (or plug in a USB-C / HDMI cable)."
                        )
                        stepRow(
                            number: "3",
                            icon: "gamecontroller",
                            text: "BitCaster puts the game full-screen on the TV and turns your phone into the controller."
                        )
                    }
                    .padding(16)
                    .background(
                        RoundedRectangle(cornerRadius: 16, style: .continuous)
                            .fill(AstraTheme.panel)
                    )
                }

                Button {
                    onDone()
                } label: {
                    Text("Done")
                        .frame(maxWidth: .infinity)
                        .frame(height: 46)
                }
                .buttonStyle(AstraHardwareButtonStyle(primary: !airPlay.isExternalDisplayConnected, cornerRadius: 12))
            }
            .padding(24)
        }
        .preferredColorScheme(.dark)
        #if os(macOS)
        .frame(minWidth: 380, minHeight: 320)
        #endif
    }

    private func stepRow(number: String, icon: String, text: String) -> some View {
        HStack(alignment: .top, spacing: 12) {
            ZStack {
                Circle()
                    .fill(AstraTheme.mint.opacity(0.16))
                    .frame(width: 28, height: 28)
                Image(systemName: icon)
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundColor(AstraTheme.mint)
            }
            Text(text)
                .font(.system(size: 14))
                .foregroundColor(Color(argb: 0xFFEAE7FF))
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}
