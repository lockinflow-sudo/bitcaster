import SwiftUI
import Combine
import BitCasterCore
import BitCasterAV
#if os(macOS)
import AppKit
#elseif os(iOS)
import UIKit
#endif

// MARK: - Game Play Session Controller

@MainActor
final class GamePlayController: ObservableObject {
    let game: LibraryGame
    let continueGame: Bool
    let store: GamesStore
    let settings: SettingsStore
    let airPlay: AirPlayManager

    let frameBuffer = VideoFrameBuffer()
    let audio = AudioOutput()
    let hardwareController = HardwareControllerManager()
    let motion: MotionSensorBridge
    let haptics: HapticEngine

    @Published var isLoading = true
    @Published var errorMessage: String?
    @Published var isPaused = false
    @Published var activeButtons: JoypadButtons = []
    @Published var toastMessage: String?
    @Published var quickSaveDate: Date?
    @Published var inputPulseCount: Int = 0
    @Published var sessionStart: Date = Date()

    private var session: EmulatorSession?
    private var touchButtons: JoypadButtons = []
    private var controllerButtons: JoypadButtons = []
    private var motionButtons: JoypadButtons = []
    private var flashDetector = FlashDetector()
    private var refreshTask: Task<Void, Never>?
    private var isLeaving = false

    #if os(macOS)
    private var keyDownMonitor: Any?
    private var keyUpMonitor: Any?
    private var flagsMonitor: Any?
    #endif

    init(
        game: LibraryGame,
        continueGame: Bool,
        store: GamesStore,
        settings: SettingsStore,
        airPlay: AirPlayManager
    ) {
        self.game = game
        self.continueGame = continueGame
        self.store = store
        self.settings = settings
        self.airPlay = airPlay
        self.motion = MotionSensorBridge(settings: settings)
        self.haptics = HapticEngine(options: settings.feedback)
        refreshQuickSaveTimestamp()
    }

    var isPlaying: Bool {
        !isLoading && errorMessage == nil && !isPaused && !isLeaving && session?.ready == true
    }

    func start() async {
        // 1. Migrate legacy 0.1 saves on the shared IO queue before booting core.
        await withCheckedContinuation { continuation in
            GamesStore.sharedIOQueue.async { [store, files = game.files] in
                try? files.migrate(library: store.list())
                continuation.resume()
            }
        }

        // 2. Open libretro core and create EmulatorSession.
        do {
            let emu = try EmulatorSession(
                files: game.files,
                systemDirectory: store.systemDir
            )
            self.session = emu

            // Wire video frames (zero-copy into reusable VideoFrameBuffer + optional impact flash detector)
            let buffer = self.frameBuffer
            let hapticsRef = self.haptics
            let flashRef = self.flashDetector
            emu.onRawVideoFrame = { width, height, bytesPerRow, raw in
                buffer.update(width: width, height: height, bytesPerRow: bytesPerRow, data: raw)
                if hapticsRef.options.rumble && hapticsRef.options.impacts, let base = raw.baseAddress {
                    let nowMs = Int64(ProcessInfo.processInfo.systemUptime * 1000.0)
                    let data = Data(bytesNoCopy: UnsafeMutableRawPointer(mutating: base), count: bytesPerRow * height, deallocator: .none)
                    if flashRef.sampleBGRA(data: data, width: width, height: height, bytesPerRow: bytesPerRow, now: nowMs) {
                        hapticsRef.impact()
                    }
                }
            }

            // Wire stereo Int16 audio into AVAudioEngine ring buffer
            let audioRef = self.audio
            audioRef.configure(sampleRate: emu.sampleRate)
            audioRef.isMuted = settings.isMuted
            emu.onAudioSamples = { samples in
                audioRef.enqueue(samples: samples)
            }

            // Wire native libretro rumble into CoreHaptics
            emu.onRumble = { weak, strong in
                hapticsRef.nativeRumble(weak: weak, strong: strong)
            }

            // Wire hardware controller + keyboard callbacks
            hardwareController.onButtonsChanged = { [weak self] buttons in
                Task { @MainActor in
                    self?.controllerButtons = buttons
                    self?.pushMergedInput()
                }
            }
            hardwareController.onMenuPressed = { [weak self] in
                Task { @MainActor in
                    self?.togglePause()
                }
            }

            // Wire motion sensor callbacks
            motion.onButtonsChanged = { [weak self] buttons in
                Task { @MainActor in
                    self?.motionButtons = buttons
                    self?.pushMergedInput()
                }
            }

            // Install macOS keyboard monitors
            installPlatformInputMonitors()

            // Attach external TV display content if AirPlay is active
            attachAirPlayDisplay()

            // Boot session & restore SRAM / handoff / auto state
            let restored = await emu.start(continueGame: continueGame)
            if continueGame && !restored && FileManager.default.fileExists(atPath: game.files.auto.path) {
                showToast("Couldn’t restore previous progress.")
            }

            isLoading = false
            syncPlaybackState()

            // Periodic 3-second snapshot refresh (mirrors Android GameActivity.kt)
            refreshTask = Task { [weak self] in
                while !Task.isCancelled {
                    try? await Task.sleep(nanoseconds: 3_000_000_000)
                    guard let self, !Task.isCancelled else { break }
                    if self.isPlaying {
                        await self.session?.refresh()
                    }
                }
            }
        } catch {
            isLoading = false
            errorMessage = error.localizedDescription
        }
    }

    func updateTouchButtons(_ buttons: JoypadButtons) {
        touchButtons = buttons
        pushMergedInput()
    }

    func triggerButtonHaptic() {
        haptics.buttonTap()
    }

    func togglePause() {
        guard !isLoading, errorMessage == nil, !isLeaving else { return }
        isPaused.toggle()
        syncPlaybackState()
        refreshQuickSaveTimestamp()
    }

    func resume() {
        isPaused = false
        syncPlaybackState()
    }

    func setMuted(_ muted: Bool) {
        settings.isMuted = muted
        audio.isMuted = muted
    }

    func applySettings() {
        audio.isMuted = settings.isMuted
        haptics.configure(settings.feedback)
        motion.configureTilt(settings.tilt)
        motion.configureActivePlay(settings.activePlay, jumpProfile: settings.jumpProfile)
        syncPlaybackState()
    }

    func quickSave() async {
        guard let session else { return }
        let ok = await session.save(to: game.files.quick, allowFallback: false)
        captureThumbnailArt()
        refreshQuickSaveTimestamp()
        showToast(ok ? "Saved state" : "Couldn’t save state.")
    }

    func quickLoad() async {
        guard let session else { return }
        let ok = await session.restore(from: game.files.quick)
        if ok {
            showToast("Loaded saved state")
            resume()
        } else {
            showToast("Couldn’t load that save.")
        }
    }

    func resetGame() async {
        guard let session else { return }
        let ok = await session.reset()
        if ok {
            showToast("Game reset")
            resume()
        } else {
            showToast("Couldn’t reset game.")
        }
    }

    func handleScenePhase(_ phase: ScenePhase) {
        switch phase {
        case .active:
            #if os(iOS)
            UIApplication.shared.isIdleTimerDisabled = true
            #endif
            syncPlaybackState()
        case .inactive, .background:
            #if os(iOS)
            UIApplication.shared.isIdleTimerDisabled = false
            #endif
            audio.pause()
            session?.setRunning(false)
            motion.stopAll()
            haptics.stop()
            releaseAllInputs()
            if !isLeaving {
                session?.backgroundSave()
                captureThumbnailArt()
            }
        @unknown default:
            break
        }
    }

    /// Autosaves progress, captures cartridge thumbnail JPEG to `files.art`, flushes I/O, and shuts down cleanly.
    func exitToLibrary() async {
        guard !isLeaving else { return }
        isLeaving = true
        refreshTask?.cancel()
        refreshTask = nil

        removePlatformInputMonitors()
        motion.stopAll()
        haptics.stop()
        audio.stop()
        airPlay.detachExternalContent()

        #if os(iOS)
        UIApplication.shared.isIdleTimerDisabled = false
        #endif

        captureThumbnailArt()

        if let session {
            session.setRunning(false)
            if session.ready {
                _ = await session.save(to: game.files.auto, allowFallback: true)
            }
            session.destroy()
            await session.flushPendingSaves()
            self.session = nil
        }
    }

    func cleanupImmediately() {
        refreshTask?.cancel()
        refreshTask = nil
        removePlatformInputMonitors()
        motion.stopAll()
        haptics.stop()
        audio.stop()
        airPlay.detachExternalContent()
        if let session {
            if !isLeaving && session.ready {
                session.backgroundSave()
                captureThumbnailArt()
            }
            session.destroy()
            self.session = nil
        }
    }

    // MARK: - Private Helpers

    private func attachAirPlayDisplay() {
        let buffer = frameBuffer
        let aspect = Double(game.console.aspect)
        airPlay.attachExternalContent {
            MetalVideoView(frameBuffer: buffer, aspectRatio: aspect)
                .background(Color.black)
        }
    }

    private func syncPlaybackState() {
        let running = isPlaying
        session?.setRunning(running)
        if running {
            audio.isMuted = settings.isMuted
            audio.start()
            haptics.configure(settings.feedback)
            motion.configureTilt(settings.tilt)
            motion.configureActivePlay(settings.activePlay, jumpProfile: settings.jumpProfile)
            if settings.tilt.enabled && motion.isTiltAvailable {
                _ = motion.startTilt()
            } else {
                motion.stopTilt()
            }
            if settings.activePlay.enabled && motion.isActivePlayAvailable {
                _ = motion.startActivePlay(options: settings.activePlay, jumpProfile: settings.jumpProfile)
            } else {
                motion.stopActivePlay()
            }
            #if os(iOS)
            UIApplication.shared.isIdleTimerDisabled = true
            #endif
        } else {
            audio.pause()
            motion.stopAll()
            haptics.stop()
            releaseAllInputs()
        }
    }

    private func pushMergedInput() {
        let combined: JoypadButtons
        if isPlaying {
            let touchX = (touchButtons.contains(.right) ? 1 : 0) - (touchButtons.contains(.left) ? 1 : 0)
            let touchY = (touchButtons.contains(.down) ? 1 : 0) - (touchButtons.contains(.up) ? 1 : 0)
            let touchingPad = touchX != 0 || touchY != 0
            var touchMask = 0
            if touchButtons.contains(.a) { touchMask |= 1 }
            if touchButtons.contains(.b) { touchMask |= 2 }
            if touchButtons.contains(.select) { touchMask |= 4 }
            if touchButtons.contains(.start) { touchMask |= 8 }
            let touchActive = ActiveInput(x: touchX, y: touchY, buttons: touchMask)
            let mergedTouchAndMotion = motion.mergedButtons(touchInput: touchActive, touchingPad: touchingPad)
            // Preserve any extra non-NES/GB buttons (X/Y/L/R) from hardware controllers.
            combined = mergedTouchAndMotion.union(controllerButtons)
        } else {
            combined = []
        }

        let newlyPressed = combined.subtracting(activeButtons)
        if !newlyPressed.isEmpty {
            inputPulseCount &+= 1
        }
        activeButtons = combined
        session?.setJoypad(combined)
    }

    private func releaseAllInputs() {
        touchButtons = []
        controllerButtons = []
        motionButtons = []
        hardwareController.releaseKeyboard()
        activeButtons = []
        session?.setJoypad([])
    }

    private func captureThumbnailArt() {
        guard let jpeg = frameBuffer.captureJPEGData(compressionQuality: 0.82) else { return }
        let artURL = game.files.art
        GamesStore.sharedIOQueue.async {
            try? replaceBytes(jpeg, at: artURL)
        }
    }

    private func refreshQuickSaveTimestamp() {
        if let attrs = try? FileManager.default.attributesOfItem(atPath: game.files.quick.path),
           let modDate = attrs[.modificationDate] as? Date {
            quickSaveDate = modDate
        } else {
            quickSaveDate = nil
        }
    }

    private func showToast(_ text: String) {
        withAnimation {
            toastMessage = text
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 2.0) { [weak self] in
            withAnimation {
                if self?.toastMessage == text {
                    self?.toastMessage = nil
                }
            }
        }
    }

    private func installPlatformInputMonitors() {
        #if os(macOS)
        removePlatformInputMonitors()
        keyDownMonitor = NSEvent.addLocalMonitorForEvents(matching: .keyDown) { [weak self] event in
            guard let self else { return event }
            if self.hardwareController.handleMacVirtualKeyCode(event.keyCode, isDown: true) {
                return nil
            }
            return event
        }
        keyUpMonitor = NSEvent.addLocalMonitorForEvents(matching: .keyUp) { [weak self] event in
            guard let self else { return event }
            if self.hardwareController.handleMacVirtualKeyCode(event.keyCode, isDown: false) {
                return nil
            }
            return event
        }
        flagsMonitor = NSEvent.addLocalMonitorForEvents(matching: .flagsChanged) { [weak self] event in
            guard let self else { return event }
            self.hardwareController.handleShiftChanged(event.modifierFlags.contains(.shift))
            return event
        }
        #endif
    }

    private func removePlatformInputMonitors() {
        #if os(macOS)
        if let m = keyDownMonitor { NSEvent.removeMonitor(m); keyDownMonitor = nil }
        if let m = keyUpMonitor { NSEvent.removeMonitor(m); keyUpMonitor = nil }
        if let m = flagsMonitor { NSEvent.removeMonitor(m); flagsMonitor = nil }
        #endif
    }
}

// MARK: - GamePlayView

public struct GamePlayView: View {
    @Environment(\.scenePhase) private var scenePhase

    @StateObject private var controller: GamePlayController
    @ObservedObject private var settings: SettingsStore
    @ObservedObject private var airPlay: AirPlayManager

    private let onExit: () -> Void

    @ViewState private var showSettings = false
    @ViewState private var showResetConfirm = false
    @ViewState private var showAirPlaySheet = false

    public init(
        game: LibraryGame,
        continueGame: Bool,
        store: GamesStore,
        settings: SettingsStore,
        airPlay: AirPlayManager,
        onExit: @escaping () -> Void
    ) {
        self.settings = settings
        self.airPlay = airPlay
        self.onExit = onExit
        _controller = StateObject(
            wrappedValue: GamePlayController(
                game: game,
                continueGame: continueGame,
                store: store,
                settings: settings,
                airPlay: airPlay
            )
        )
    }

    public var body: some View {
        ZStack {
            if let error = controller.errorMessage {
                errorStateView(message: error)
            } else {
                GamepadCanvasView(
                    console: controller.game.console,
                    player: .p1,
                    isCasting: airPlay.isCasting,
                    activeButtons: controller.activeButtons,
                    onTouchButtonsChanged: { buttons in
                        controller.updateTouchButtons(buttons)
                    },
                    onButtonPressHaptic: {
                        controller.triggerButtonHaptic()
                    },
                    onMenuTap: {
                        controller.togglePause()
                    },
                    onCastTap: {
                        if airPlay.isExternalDisplayConnected {
                            airPlay.toggleDisplayTarget()
                        } else {
                            showAirPlaySheet = true
                        }
                    },
                    onGeometryChanged: {
                        #if os(iOS)
                        controller.motion.refreshInterfaceOrientation(allowDeviceSample: true)
                        #endif
                    }
                ) {
                    ZStack {
                        if airPlay.isCasting {
                            LinkMonitorView(
                                player: .p1,
                                gameTitle: controller.game.title,
                                displayName: airPlay.externalScreenName ?? "External TV",
                                sessionStart: controller.sessionStart,
                                inputPulseCount: controller.inputPulseCount,
                                isRunning: controller.isPlaying
                            )
                        } else {
                            MetalVideoView(
                                frameBuffer: controller.frameBuffer,
                                aspectRatio: Double(controller.game.console.aspect)
                            )
                            .background(Color(argb: 0xFF020308))
                        }

                        if controller.isLoading {
                            ProgressView()
                                .tint(AstraTheme.mint)
                        }
                    }
                }
            }

            // Toast notification pill
            if let toast = controller.toastMessage {
                VStack {
                    Text(toast)
                        .font(AstraTheme.hardwareLabel(14, weight: .bold))
                        .foregroundColor(AstraTheme.darkInk)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 9)
                        .background(Capsule().fill(AstraTheme.mint))
                        .shadow(color: .black.opacity(0.45), radius: 8, y: 3)
                        .padding(.top, 24)
                    Spacer()
                }
                .transition(.move(edge: .top).combined(with: .opacity))
                .allowsHitTesting(false)
            }

            // In-game Pause Menu overlay
            if controller.isPaused {
                pauseMenuOverlay
                    .transition(.opacity)
            }
        }
        .preferredColorScheme(.dark)
        .task {
            await controller.start()
        }
        .onValueChange(of: scenePhase) { newPhase in
            controller.handleScenePhase(newPhase)
        }
        .onDisappear {
            controller.cleanupImmediately()
        }
        .sheet(isPresented: $showSettings, onDismiss: {
            controller.applySettings()
        }) {
            SettingsView(
                settings: settings,
                motion: controller.motion,
                haptics: controller.haptics,
                onAudioMuteChanged: { muted in
                    controller.setMuted(muted)
                },
                onDone: {
                    showSettings = false
                }
            )
            #if os(macOS)
            .frame(minWidth: 440, minHeight: 560)
            #endif
        }
        .sheet(isPresented: $showAirPlaySheet) {
            airPlayHelpSheet
        }
        .alert("Restart game?", isPresented: $showResetConfirm) {
            Button("Cancel", role: .cancel) {}
            Button("Restart", role: .destructive) {
                Task { await controller.resetGame() }
            }
        } message: {
            Text("You’ll lose any progress since your last save.")
        }
    }

    // MARK: - Pause Menu Overlay

    private var pauseMenuOverlay: some View {
        ZStack {
            Color.black.opacity(0.65)
                .ignoresSafeArea()
                .onTapGesture {
                    controller.resume()
                }

            ScrollView {
                VStack(alignment: .leading, spacing: 10) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text("Paused")
                            .font(AstraTheme.hardwareLabel(22, weight: .bold))
                            .foregroundColor(.white)
                        Text(quickSaveSubtitle)
                            .font(AstraTheme.mono(12, weight: .semibold))
                            .foregroundColor(AstraTheme.muted)
                    }
                    .padding(.horizontal, 6)
                    .padding(.bottom, 6)

                    menuButton("Resume", primary: true) {
                        controller.resume()
                    }

                    HStack(spacing: 8) {
                        menuButton("Save State") {
                            Task { await controller.quickSave() }
                        }
                        menuButton("Load State", enabled: controller.quickSaveDate != nil) {
                            Task { await controller.quickLoad() }
                        }
                    }

                    // Sound mute toggle
                    menuButton(settings.isMuted ? "Sound: Muted (Tap to Unmute)" : "Sound: On (Tap to Mute)") {
                        controller.setMuted(!settings.isMuted)
                    }

                    // AirPlay / TV display section
                    if airPlay.isExternalDisplayConnected {
                        menuButton(airPlay.isCasting ? "Play on device screen" : "Play on TV (\(airPlay.externalScreenName ?? "External"))") {
                            airPlay.toggleDisplayTarget()
                        }
                    } else {
                        menuButton("Play on TV…") {
                            showAirPlaySheet = true
                        }
                    }

                    // Quick motion toggles when sensors exist
                    if controller.motion.isTiltAvailable {
                        HStack(spacing: 8) {
                            menuButton(settings.tilt.enabled ? "Tilt: On" : "Tilt: Off") {
                                settings.tilt.enabled.toggle()
                                controller.applySettings()
                            }
                            if controller.motion.isActivePlayAvailable {
                                menuButton(settings.activePlay.enabled ? "Active Play: On" : "Active Play: Off") {
                                    settings.activePlay.enabled.toggle()
                                    controller.applySettings()
                                }
                            }
                        }
                    }

                    menuButton("Settings") {
                        showSettings = true
                    }

                    menuButton("Reset Game") {
                        showResetConfirm = true
                    }

                    menuButton("Exit to Library", destructive: true) {
                        Task {
                            await controller.exitToLibrary()
                            onExit()
                        }
                    }

                    #if os(macOS)
                    Text("Keys: Arrows/WASD = D-Pad · X/J = A · Z/K = B · Shift/Tab = Select · Return = Start · Esc = Pause")
                        .font(AstraTheme.mono(10.5, weight: .medium))
                        .foregroundColor(AstraTheme.muted)
                        .padding(.top, 4)
                        .padding(.horizontal, 4)
                    #endif
                }
                .padding(18)
                .background(
                    RoundedRectangle(cornerRadius: 24, style: .continuous)
                        .fill(AstraTheme.sheetBackground)
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 24, style: .continuous)
                        .stroke(AstraTheme.sheetBorder, lineWidth: 1.2)
                )
                .frame(maxWidth: 440)
                .padding(20)
            }
            .frame(maxHeight: 620)
        }
    }

    private var quickSaveSubtitle: String {
        guard let date = controller.quickSaveDate else {
            return "\(controller.game.title) · No manual save yet"
        }
        let formatter = DateFormatter()
        formatter.dateStyle = .short
        formatter.timeStyle = .short
        return "\(controller.game.title) · Last save \(formatter.string(from: date))"
    }

    @ViewBuilder
    private func menuButton(
        _ title: String,
        primary: Bool = false,
        destructive: Bool = false,
        enabled: Bool = true,
        action: @escaping () -> Void
    ) -> some View {
        Button {
            action()
        } label: {
            Text(title)
                .font(AstraTheme.hardwareLabel(15.5, weight: .bold))
                .foregroundColor(primary ? AstraTheme.darkInk : (destructive ? AstraTheme.danger : .white))
                .frame(maxWidth: .infinity)
                .frame(height: 46)
                .background(
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .fill(primary ? AstraTheme.mint : AstraTheme.panel)
                )
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .opacity(enabled ? 1.0 : 0.42)
    }

    // MARK: - Error State

    private func errorStateView(message: String) -> some View {
        ZStack {
            AstraShellBackground(dimmed: true).ignoresSafeArea()
            VStack(spacing: 16) {
                Image(systemName: "exclamationmark.triangle.fill")
                    .font(.system(size: 40))
                    .foregroundColor(AstraTheme.amber)
                Text("Couldn’t start \(controller.game.title)")
                    .font(AstraTheme.hardwareLabel(20, weight: .bold))
                    .foregroundColor(.white)
                    .multilineTextAlignment(.center)
                Text(message)
                    .font(.system(size: 14))
                    .foregroundColor(AstraTheme.muted)
                    .multilineTextAlignment(.center)
                Button {
                    Task {
                        await controller.exitToLibrary()
                        onExit()
                    }
                } label: {
                    Text("Back to Library")
                        .frame(maxWidth: 220)
                        .frame(height: 46)
                }
                .buttonStyle(AstraHardwareButtonStyle(primary: true, cornerRadius: 12))
            }
            .padding(24)
            .astraHousing(cornerRadius: 22)
            .padding(24)
        }
    }

    private var airPlayHelpSheet: some View {
        PlayOnTVSheet(airPlay: airPlay) {
            showAirPlaySheet = false
        }
    }
}
