import SwiftUI
import BitCasterCore
import BitCasterAV

// MARK: - Settings View (matches Android Settings.kt + CalibrationWizard.kt)

public struct SettingsView: View {
    @ObservedObject public var settings: SettingsStore
    @ObservedObject public var motion: MotionSensorBridge
    public let haptics: HapticEngine
    public let onAudioMuteChanged: ((Bool) -> Void)?
    public let onDone: () -> Void

    @ViewState private var showCalibrationWizard = false
    @ViewState private var showHowToPlay = false
    @ViewState private var statusBanner: String?

    public init(
        settings: SettingsStore,
        motion: MotionSensorBridge,
        haptics: HapticEngine,
        onAudioMuteChanged: ((Bool) -> Void)? = nil,
        onDone: @escaping () -> Void
    ) {
        self.settings = settings
        self.motion = motion
        self.haptics = haptics
        self.onAudioMuteChanged = onAudioMuteChanged
        self.onDone = onDone
    }

    public var body: some View {
        ZStack {
            AstraTheme.sheetBackground.ignoresSafeArea()

            VStack(spacing: 0) {
                // Header bar
                HStack {
                    Text("Settings")
                        .font(AstraTheme.hardwareLabel(22, weight: .bold))
                        .foregroundColor(.white)
                    Spacer()
                    Button("Done") {
                        onDone()
                    }
                    .buttonStyle(AstraHardwareButtonStyle(primary: true, cornerRadius: 10))
                    .frame(width: 78, height: 36)
                }
                .padding(.horizontal, 18)
                .padding(.vertical, 14)
                .background(Color(argb: 0xFF141026))
                .overlay(
                    Rectangle()
                        .fill(AstraTheme.sheetBorder.opacity(0.6))
                        .frame(height: 1),
                    alignment: .bottom
                )

                if let statusBanner {
                    Text(statusBanner)
                        .font(AstraTheme.hardwareLabel(13, weight: .semibold))
                        .foregroundColor(AstraTheme.darkInk)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                        .frame(maxWidth: .infinity)
                        .background(AstraTheme.mint)
                        .transition(.move(edge: .top).combined(with: .opacity))
                }

                ScrollView {
                    VStack(alignment: .leading, spacing: 18) {
                        soundSection
                        feedbackSection
                        tiltSection
                        activePlaySection
                        aboutSection
                    }
                    .padding(18)
                }
            }
        }
        .preferredColorScheme(.dark)
        .onAppear {
            haptics.configure(settings.feedback)
            syncLivePreviews()
        }
        .onDisappear {
            motion.stopAll()
            haptics.stop()
        }
        .sheet(isPresented: $showCalibrationWizard) {
            CalibrationWizardView(settings: settings, motion: motion) { saved in
                showCalibrationWizard = false
                if saved {
                    flashStatus("Active Play calibration saved")
                }
                syncLivePreviews()
            }
        }
        .sheet(isPresented: $showHowToPlay) {
            HowToPlaySheet {
                showHowToPlay = false
            }
        }
    }

    // MARK: - Sound & Audio

    private var soundSection: some View {
        settingsCard(title: "Sound & Audio") {
            Toggle(isOn: Binding(
                get: { !settings.isMuted },
                set: { enabled in
                    settings.isMuted = !enabled
                    onAudioMuteChanged?(!enabled)
                }
            )) {
                Label("Game audio", systemImage: settings.isMuted ? "speaker.slash.fill" : "speaker.wave.2.fill")
                    .font(AstraTheme.hardwareLabel(15, weight: .semibold))
                    .foregroundColor(.white)
            }
            .tint(AstraTheme.mint)
        }
    }

    // MARK: - Controller Feedback (Rumble & Haptics)

    private var feedbackSection: some View {
        settingsCard(title: "Controller Feedback") {
            if haptics.isAvailable {
                Toggle("Rumble", isOn: Binding(
                    get: { settings.feedback.rumble },
                    set: { val in
                        settings.feedback.rumble = val
                        haptics.configure(settings.feedback)
                    }
                ))
                .tint(AstraTheme.mint)
                .foregroundColor(.white)

                sliderRow(
                    title: "Rumble intensity",
                    valueText: "\(settings.feedback.intensity)%",
                    value: Binding(
                        get: { Double(settings.feedback.intensity) },
                        set: { val in
                            settings.feedback.intensity = Int(val.rounded())
                            haptics.configure(settings.feedback)
                        }
                    ),
                    range: 1...100,
                    step: 1
                )

                Button {
                    haptics.configure(settings.feedback)
                    haptics.pulse()
                } label: {
                    Text("Test vibration")
                        .frame(maxWidth: .infinity)
                        .frame(height: 44)
                }
                .buttonStyle(AstraHardwareButtonStyle(primary: false, cornerRadius: 12))
                .disabled(!settings.feedback.rumble)
                .opacity(settings.feedback.rumble ? 1.0 : 0.45)

                Toggle("Native game rumble", isOn: Binding(
                    get: { settings.feedback.native },
                    set: { val in
                        settings.feedback.native = val
                        haptics.configure(settings.feedback)
                    }
                ))
                .tint(AstraTheme.mint)
                .foregroundColor(.white)

                Toggle("Experimental impact detection", isOn: Binding(
                    get: { settings.feedback.impacts },
                    set: { val in
                        settings.feedback.impacts = val
                        haptics.configure(settings.feedback)
                    }
                ))
                .tint(AstraTheme.mint)
                .foregroundColor(.white)

                Text("Rumble follows supported games. Impact detection also reacts to brief screen flashes and may miss hits or trigger on other effects.")
                    .font(.system(size: 13))
                    .foregroundColor(AstraTheme.muted)

                Toggle("Button feedback", isOn: Binding(
                    get: { settings.feedback.buttons },
                    set: { val in
                        settings.feedback.buttons = val
                        haptics.configure(settings.feedback)
                    }
                ))
                .tint(AstraTheme.mint)
                .foregroundColor(.white)
            } else {
                Text("This device has no vibration motor. Haptics and rumble are active on iPhone.")
                    .font(.system(size: 13.5))
                    .foregroundColor(AstraTheme.muted)
            }
        }
    }

    // MARK: - Tilt Controls

    private var tiltSection: some View {
        settingsCard(title: "Tilt Controls") {
            Toggle("Enable tilt steering", isOn: Binding(
                get: { settings.tilt.enabled },
                set: { val in
                    settings.tilt.enabled = val
                    motion.configureTilt(settings.tilt)
                    syncLivePreviews()
                }
            ))
            .tint(AstraTheme.mint)
            .foregroundColor(.white)
            .disabled(!motion.isTiltAvailable)

            // Live Tilt preview readout
            Text(tiltPreviewText)
                .font(AstraTheme.mono(14, weight: .bold))
                .foregroundColor(AstraTheme.mint)
                .frame(maxWidth: .infinity)
                .frame(minHeight: 46)
                .background(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .fill(AstraTheme.panel)
                )

            if motion.isTiltAvailable {
                Text("Hold the phone in your playing position and set neutral. Lower an edge to move that way. Touch the D-pad to take over.")
                    .font(.system(size: 13))
                    .foregroundColor(AstraTheme.muted)

                Button {
                    if motion.calibrateTiltNeutral() != nil {
                        flashStatus("Neutral position saved for this orientation.")
                    }
                } label: {
                    Text("Set neutral position")
                        .frame(maxWidth: .infinity)
                        .frame(height: 44)
                }
                .buttonStyle(AstraHardwareButtonStyle(primary: false, cornerRadius: 12))
                .disabled(!settings.tilt.enabled || motion.currentNeutralPosition == nil)
                .opacity(settings.tilt.enabled ? 1.0 : 0.45)

                if motion.isEnhancedTiltAvailable {
                    Toggle("Enhanced gyroscope tracking", isOn: Binding(
                        get: { settings.tilt.enhanced },
                        set: { val in
                            settings.tilt.enhanced = val
                            motion.configureTilt(settings.tilt)
                            syncLivePreviews()
                        }
                    ))
                    .tint(AstraTheme.mint)
                    .foregroundColor(.white)
                }

                sliderRow(
                    title: "Sensitivity",
                    valueText: "\(settings.tilt.sensitivity) / 10",
                    value: Binding(
                        get: { Double(settings.tilt.sensitivity) },
                        set: { val in
                            settings.tilt.sensitivity = Int(val.rounded())
                            motion.configureTilt(settings.tilt)
                        }
                    ),
                    range: 1...10,
                    step: 1
                )

                sliderRow(
                    title: "Dead zone",
                    valueText: "\(settings.tilt.deadZone)°",
                    value: Binding(
                        get: { Double(settings.tilt.deadZone) },
                        set: { val in
                            settings.tilt.deadZone = Int(val.rounded())
                            motion.configureTilt(settings.tilt)
                        }
                    ),
                    range: 1...15,
                    step: 1
                )

                Text("Press at \(settings.tilt.pressAngle)°  ·  Release at \(settings.tilt.deadZone)°")
                    .font(AstraTheme.mono(12.5, weight: .semibold))
                    .foregroundColor(AstraTheme.muted)

                Toggle("Left and right only", isOn: Binding(
                    get: { settings.tilt.horizontalOnly },
                    set: { val in
                        settings.tilt.horizontalOnly = val
                        motion.configureTilt(settings.tilt)
                    }
                ))
                .tint(AstraTheme.mint)
                .foregroundColor(.white)

                Toggle("Invert up and down", isOn: Binding(
                    get: { settings.tilt.invertY },
                    set: { val in
                        settings.tilt.invertY = val
                        motion.configureTilt(settings.tilt)
                    }
                ))
                .tint(AstraTheme.mint)
                .foregroundColor(.white)
            } else {
                Text("Motion sensor unavailable on this device.")
                    .font(.system(size: 13))
                    .foregroundColor(AstraTheme.muted)
            }
        }
    }

    private var tiltPreviewText: String {
        if !motion.isTiltAvailable { return "Motion sensor unavailable" }
        if !settings.tilt.enabled { return "Tilt is off" }
        let arrow: String = {
            switch (motion.tiltX, motion.tiltY) {
            case (-1, -1): return "↖"
            case (0, -1): return "↑"
            case (1, -1): return "↗"
            case (-1, 0): return "←"
            case (1, 0): return "→"
            case (-1, 1): return "↙"
            case (0, 1): return "↓"
            case (1, 1): return "↘"
            default: return "Center"
            }
        }()
        return "\(arrow)   ·   X \(Int(motion.tiltDelta.right.rounded()))°   Y \(Int(motion.tiltDelta.down.rounded()))°"
    }

    // MARK: - Active Play

    private var activePlaySection: some View {
        settingsCard(title: "Active Play") {
            Toggle("Enable Active Play", isOn: Binding(
                get: { settings.activePlay.enabled },
                set: { val in
                    settings.activePlay.enabled = val
                    motion.configureActivePlay(settings.activePlay, jumpProfile: settings.jumpProfile)
                    syncLivePreviews()
                }
            ))
            .tint(AstraTheme.mint)
            .foregroundColor(.white)
            .disabled(!motion.isActivePlayAvailable)

            if !motion.isActivePlayAvailable {
                Text("Active Play needs an iPhone/iPad accelerometer.")
                    .font(.system(size: 13))
                    .foregroundColor(AstraTheme.muted)
            } else if settings.activePlay.enabled {
                // Calibration wizard CTA
                Button {
                    motion.stopAll()
                    showCalibrationWizard = true
                } label: {
                    Text("Calibration wizard")
                        .frame(maxWidth: .infinity)
                        .frame(height: 44)
                }
                .buttonStyle(AstraHardwareButtonStyle(primary: true, cornerRadius: 12))

                if let pace = settings.paceProfile {
                    Text("Walk \(pace.walk)  ·  Jog \(pace.jog)  ·  Run \(pace.run) steps/min")
                        .font(AstraTheme.mono(12.5, weight: .semibold))
                        .foregroundColor(AstraTheme.muted)
                        .frame(maxWidth: .infinity, alignment: .center)
                } else {
                    Text("Set neutral, jump height, and three movement speeds")
                        .font(.system(size: 13))
                        .foregroundColor(AstraTheme.muted)
                        .frame(maxWidth: .infinity, alignment: .center)
                }

                // Live active movement telemetry
                Text(activeMovementStatus)
                    .font(AstraTheme.mono(14, weight: .bold))
                    .foregroundColor(AstraTheme.mint)
                    .frame(maxWidth: .infinity)
                    .frame(minHeight: 46)
                    .background(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .fill(AstraTheme.panel)
                    )

                Button {
                    settings.activePlay = settings.activePlay.platformer()
                    motion.configureActivePlay(settings.activePlay, jumpProfile: settings.jumpProfile)
                    flashStatus("Jump A · Run B · Automatic · Right")
                } label: {
                    Text("Use platformer preset (A jump + B run)")
                        .frame(maxWidth: .infinity)
                        .frame(height: 42)
                }
                .buttonStyle(AstraHardwareButtonStyle(primary: false, cornerRadius: 12))

                // Mappings
                pickerRow(title: "Run mode", selection: Binding(
                    get: { settings.activePlay.runMode },
                    set: { settings.activePlay.runMode = $0 }
                ), label: { $0.label })

                pickerRow(title: "Run button", selection: Binding(
                    get: { settings.activePlay.run },
                    set: { settings.activePlay.run = $0 }
                ), label: { $0.label })

                pickerRow(title: "Step direction", selection: Binding(
                    get: { settings.activePlay.direction },
                    set: { settings.activePlay.direction = $0 }
                ), label: { $0.label })

                pickerRow(title: "Jump button", selection: Binding(
                    get: { settings.activePlay.jump },
                    set: { settings.activePlay.jump = $0 }
                ), label: { $0.label })

                pickerRow(title: "Jump hold", selection: Binding(
                    get: { settings.activePlay.hold },
                    set: { settings.activePlay.hold = $0 }
                ), label: { $0.label })

                sliderRow(
                    title: "Run threshold",
                    valueText: "\(settings.activePlay.threshold) steps/min",
                    value: Binding(
                        get: { Double(settings.activePlay.threshold) },
                        set: { settings.activePlay.threshold = Int($0.rounded()) }
                    ),
                    range: 90...210,
                    step: 5
                )

                sliderRow(
                    title: "Momentum",
                    valueText: "\(settings.activePlay.momentum) ms",
                    value: Binding(
                        get: { Double(settings.activePlay.momentum) },
                        set: { settings.activePlay.momentum = Int($0.rounded()) }
                    ),
                    range: 250...1000,
                    step: 50
                )

                sliderRow(
                    title: "Jump sensitivity",
                    valueText: "\(settings.activePlay.jumpSensitivity) / 10",
                    value: Binding(
                        get: { Double(settings.activePlay.jumpSensitivity) },
                        set: { settings.activePlay.jumpSensitivity = Int($0.rounded()) }
                    ),
                    range: 1...10,
                    step: 1
                )

                sliderRow(
                    title: "Step sensitivity",
                    valueText: "\(settings.activePlay.stepSensitivity) / 10",
                    value: Binding(
                        get: { Double(settings.activePlay.stepSensitivity) },
                        set: { settings.activePlay.stepSensitivity = Int($0.rounded()) }
                    ),
                    range: 1...10,
                    step: 1
                )

                if settings.jumpProfile != nil {
                    Button(role: .destructive) {
                        settings.setJumpCalibration(nil)
                        motion.setJumpProfile(nil)
                        flashStatus("Jump calibration reset")
                    } label: {
                        Text("Reset jump calibration")
                            .font(AstraTheme.hardwareLabel(14, weight: .semibold))
                            .foregroundColor(AstraTheme.danger)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 6)
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }

    private var activeMovementStatus: String {
        let m = motion.movement
        if m.jumping && m.running { return "Jump + Run" }
        if m.jumping { return "Jump · \(settings.activePlay.jump.label)" }
        if m.running { return "Run · \(m.cadence) steps/min · \(settings.activePlay.run.label)" }
        if m.moving { return "Walk · \(m.cadence) steps/min" }
        return "Ready · Try a jump or three steps"
    }

    // MARK: - About & Licenses

    private var aboutSection: some View {
        settingsCard(title: "About & Licenses") {
            HStack(spacing: 12) {
                BitCasterMarkView(height: 22)
                VStack(alignment: .leading, spacing: 2) {
                    Text("BitCaster for Apple")
                        .font(AstraTheme.hardwareLabel(16, weight: .bold))
                        .foregroundColor(.white)
                    Text("Offline retro game player · Bring Your Own ROMs")
                        .font(.system(size: 12.5))
                        .foregroundColor(AstraTheme.muted)
                }
            }

            Button {
                showHowToPlay = true
            } label: {
                Text("How to play")
                    .frame(maxWidth: .infinity)
                    .frame(height: 42)
            }
            .buttonStyle(AstraHardwareButtonStyle(primary: false, cornerRadius: 12))

            VStack(alignment: .leading, spacing: 6) {
                Text("Open-Source Licenses")
                    .font(AstraTheme.mono(12, weight: .bold))
                    .foregroundColor(AstraTheme.mint)
                Text("• BitCaster — GNU General Public License v3.0 (GPL-3.0)")
                Text("• FCEUmm (NES core) — GNU GPL v2.0, built from libretro source")
                Text("• Gambatte (Game Boy / GBC core) — GNU GPL v2.0, built from libretro source")
                Text("• Zero network access, zero telemetry, zero commercial ROMs included.")
            }
            .font(.system(size: 12.5))
            .foregroundColor(AstraTheme.muted)
        }
    }

    // MARK: - Helpers

    @ViewBuilder
    private func settingsCard<Content: View>(title: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(title.uppercased())
                .font(AstraTheme.mono(12, weight: .bold))
                .tracking(1.1)
                .foregroundColor(AstraTheme.mint)
            content()
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .astraHousing(cornerRadius: 18)
    }

    @ViewBuilder
    private func sliderRow(
        title: String,
        valueText: String,
        value: Binding<Double>,
        range: ClosedRange<Double>,
        step: Double
    ) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                Text(title)
                    .font(.system(size: 14.5, weight: .medium))
                    .foregroundColor(.white)
                Spacer()
                Text(valueText)
                    .font(AstraTheme.mono(13, weight: .bold))
                    .foregroundColor(AstraTheme.mint)
            }
            Slider(value: value, in: range, step: step)
                .tint(AstraTheme.mint)
        }
    }

    @ViewBuilder
    private func pickerRow<T: Hashable & CaseIterable>(
        title: String,
        selection: Binding<T>,
        label: @escaping (T) -> String
    ) -> some View where T.AllCases: RandomAccessCollection {
        HStack {
            Text(title)
                .font(.system(size: 14.5, weight: .medium))
                .foregroundColor(.white)
            Spacer()
            Picker(title, selection: selection) {
                ForEach(Array(T.allCases), id: \.self) { option in
                    Text(label(option)).tag(option)
                }
            }
            .pickerStyle(.menu)
            .tint(AstraTheme.mint)
        }
    }

    private func syncLivePreviews() {
        motion.configureTilt(settings.tilt)
        motion.configureActivePlay(settings.activePlay, jumpProfile: settings.jumpProfile)
        if settings.tilt.enabled && motion.isTiltAvailable {
            motion.startTilt()
        } else {
            motion.stopTilt()
        }
        if settings.activePlay.enabled && motion.isActivePlayAvailable {
            motion.startActivePlay(options: settings.activePlay, jumpProfile: settings.jumpProfile)
        } else {
            motion.stopActivePlay()
        }
    }

    private func flashStatus(_ message: String) {
        withAnimation {
            statusBanner = message
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 2.4) {
            withAnimation {
                if statusBanner == message {
                    statusBanner = nil
                }
            }
        }
    }
}

// MARK: - How To Play Sheet

public struct HowToPlaySheet: View {
    public let onDismiss: () -> Void

    public init(onDismiss: @escaping () -> Void) {
        self.onDismiss = onDismiss
    }

    public var body: some View {
        ZStack {
            AstraTheme.sheetBackground.ignoresSafeArea()
            VStack(alignment: .leading, spacing: 16) {
                Text("How to play")
                    .font(AstraTheme.hardwareLabel(22, weight: .bold))
                    .foregroundColor(.white)

                Text(
                    "Add a backup or homebrew game (.nes, .gb, .gbc, or a .zip archive containing games).\n\n" +
                    "Switch systems with the carousel at the top. Search finds games across all systems. " +
                    "Tap a shelf cartridge to start fresh, or the top glowing cartridge to resume. " +
                    "Tap ••• (or press Esc) to pause, save, or change settings.\n\n" +
                    "On iPhone, connect AirPlay or an external display to play on your TV while your phone becomes a wireless controller.\n\n" +
                    "On Mac, use Arrow keys / WASD to move, X / J for A, Z / K for B, Tab / Shift for Select, Return for Start, and Escape for Menu."
                )
                .font(.system(size: 14.5))
                .foregroundColor(AstraTheme.muted)
                .fixedSize(horizontal: false, vertical: true)

                Spacer(minLength: 8)

                Button {
                    onDismiss()
                } label: {
                    Text("Got it")
                        .frame(maxWidth: .infinity)
                        .frame(height: 48)
                }
                .buttonStyle(AstraHardwareButtonStyle(primary: true, cornerRadius: 14))
            }
            .padding(22)
        }
        .preferredColorScheme(.dark)
    }
}

// MARK: - Interactive Active Play Calibration Wizard (ported from CalibrationWizard.kt)

struct CalibrationWizardView: View {
    @ObservedObject var settings: SettingsStore
    @ObservedObject var motion: MotionSensorBridge
    let onFinish: (Bool) -> Void

    @ViewState private var stage: Int = 0
    @ViewState private var capturedNeutral: NeutralPosition?
    @ViewState private var jumpScores: [Float] = []
    @ViewState private var learnedJump: JumpProfile?
    @ViewState private var paceRecordings: [StrideRecording] = []
    @ViewState private var learnedPace: PaceProfile?
    @ViewState private var draftSensitivity: Int = 5
    @ViewState private var meterText: String = "Hold your device in your playing position…"
    @ViewState private var isRecordingStride = false
    @ViewState private var countdownSeconds: Int = 0
    @ViewState private var errorMessage: String?

    private let stageTitles = ["Neutral position", "Jump height", "Walk", "Jog", "Run", "Live test"]

    var body: some View {
        ZStack {
            AstraTheme.sheetBackground.ignoresSafeArea()
            VStack(alignment: .leading, spacing: 16) {
                HStack {
                    Text(stage == 5 ? "Live test" : "Step \(stage + 1) of 5 · \(stageTitles[stage])")
                        .font(AstraTheme.hardwareLabel(19, weight: .bold))
                        .foregroundColor(AstraTheme.mint)
                    Spacer()
                    Button("Cancel") {
                        motion.stopAll()
                        onFinish(false)
                    }
                    .foregroundColor(AstraTheme.muted)
                }

                Text(stageGuide)
                    .font(.system(size: 14.5))
                    .foregroundColor(AstraTheme.muted)

                Text(meterText)
                    .font(AstraTheme.mono(17, weight: .bold))
                    .foregroundColor(AstraTheme.mint)
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: .infinity)
                    .frame(minHeight: 84)
                    .padding(.horizontal, 12)
                    .background(
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .fill(AstraTheme.panel)
                    )

                if let errorMessage {
                    Text(errorMessage)
                        .font(.system(size: 13.5, weight: .semibold))
                        .foregroundColor(AstraTheme.danger)
                }

                Spacer()

                HStack(spacing: 12) {
                    if stage > 0 {
                        Button {
                            goToStage(stage - 1)
                        } label: {
                            Text("Back")
                                .frame(maxWidth: .infinity)
                                .frame(height: 46)
                        }
                        .buttonStyle(AstraHardwareButtonStyle(primary: false, cornerRadius: 12))
                    }

                    Button {
                        advanceStage()
                    } label: {
                        Text(primaryActionLabel)
                            .frame(maxWidth: .infinity)
                            .frame(height: 46)
                    }
                    .buttonStyle(AstraHardwareButtonStyle(primary: true, cornerRadius: 12))
                    .disabled(isRecordingStride)
                }
            }
            .padding(20)
        }
        .preferredColorScheme(.dark)
        .onAppear {
            goToStage(0)
        }
        .onDisappear {
            motion.stopAll()
        }
    }

    private var stageGuide: String {
        switch stage {
        case 0:
            return "Hold your phone in your usual playing position. Keep it steady, then tap Set neutral."
        case 1:
            return "Hold your phone securely near your chest. Do two low hops, then two higher jumps, pausing between each."
        case 2, 3, 4:
            return "\(stageTitles[stage]) in place with the phone near your chest for 6 seconds so BitCaster can learn your cadence."
        default:
            return "Review your learned walk, jog, and run paces. Save calibration when ready."
        }
    }

    private var primaryActionLabel: String {
        switch stage {
        case 0: return "Set neutral"
        case 1: return learnedJump != nil ? "Continue to walk" : "Record jump (\(jumpScores.count)/4)"
        case 2, 3, 4: return isRecordingStride ? "Recording (\(countdownSeconds)s)…" : "Record \(stageTitles[stage].lowercased())"
        default: return "Save calibration"
        }
    }

    private func goToStage(_ next: Int) {
        motion.stopAll()
        errorMessage = nil
        isRecordingStride = false
        stage = next

        switch next {
        case 0:
            _ = motion.startTilt()
            meterText = "Hold steady, then tap Set neutral"
        case 1:
            jumpScores.removeAll()
            learnedJump = nil
            var cfg = settings.activePlay
            cfg.enabled = true
            cfg.jump = .a
            cfg.hold = .short
            cfg.direction = .manual
            cfg.run = .none
            _ = motion.startActivePlay(options: cfg, jumpProfile: nil)
            meterText = "Low hop · 1 of 2"
        case 2, 3, 4:
            while paceRecordings.count > next - 2 {
                paceRecordings.removeLast()
            }
            meterText = "Ready to record \(stageTitles[next].lowercased())"
        default:
            if let pace = learnedPace {
                meterText = "Walk \(pace.walk) · Jog \(pace.jog) · Run \(pace.run) steps/min\nStep sensitivity \(draftSensitivity)/10"
            } else {
                meterText = "Calibration ready to save"
            }
        }
    }

    private func advanceStage() {
        errorMessage = nil
        switch stage {
        case 0:
            capturedNeutral = motion.currentNeutralPosition ?? NeutralPosition(rotation: 0, angles: Angles(right: 0, down: 0))
            goToStage(1)
        case 1:
            if learnedJump != nil {
                goToStage(2)
            } else {
                let score = max(0.3, motion.jumpScore)
                jumpScores.append(score)
                if jumpScores.count == 4 {
                    if let learned = JumpProfile.learn(low1: jumpScores[0], low2: jumpScores[1], high1: jumpScores[2], high2: jumpScores[3]) {
                        learnedJump = learned
                        meterText = "Jump heights learned!"
                    } else {
                        jumpScores.removeAll()
                        errorMessage = "Jumps were too similar. Try two distinct low hops and two higher jumps."
                        meterText = "Low hop · 1 of 2"
                    }
                } else {
                    meterText = jumpScores.count < 2
                        ? "Low hop · \(jumpScores.count + 1) of 2"
                        : "High jump · \(jumpScores.count - 1) of 2"
                }
            }
        case 2, 3, 4:
            beginStrideRecording()
        default:
            if let neutral = capturedNeutral {
                settings.saveNeutral(neutral)
            }
            if let jumps = learnedJump, let pace = learnedPace {
                settings.saveCalibration(jumps: jumps, strides: pace, sensitivity: draftSensitivity)
            } else if let jumps = learnedJump {
                settings.setJumpCalibration(jumps)
            }
            onFinish(true)
        }
    }

    private func beginStrideRecording() {
        isRecordingStride = true
        countdownSeconds = 6
        let recording = StrideRecording()
        let startMs = Int64(ProcessInfo.processInfo.systemUptime * 1000.0)
        var cfg = settings.activePlay
        cfg.enabled = true

        guard motion.startActivePlay(options: cfg, jumpProfile: learnedJump, sampleRecorder: { time, mag in
            if time >= startMs && time < startMs + 6000 {
                recording.add(time: time, magnitude: mag)
            }
        }) else {
            isRecordingStride = false
            errorMessage = "Accelerometer unavailable."
            return
        }

        meterText = "\(stageTitles[stage]) · 6 s"
        Timer.scheduledTimer(withTimeInterval: 1.0, repeats: true) { timer in
            countdownSeconds -= 1
            if countdownSeconds > 0 {
                meterText = "\(stageTitles[stage]) · \(countdownSeconds) s"
            } else {
                timer.invalidate()
                motion.stopActivePlay()
                isRecordingStride = false
                finishStrideRecording(recording)
            }
        }
    }

    private func finishStrideRecording(_ recording: StrideRecording) {
        guard let rate = recording.cadence() else {
            errorMessage = "No steady rhythm detected. Keep moving steadily with the phone near your chest."
            return
        }
        paceRecordings.append(recording)
        if stage == 4 {
            let rates = paceRecordings.compactMap { $0.cadence() }
            guard rates.count == 3,
                  let learned = PaceProfile.learn(walk: rates[0], jog: rates[1], run: rates[2]) else {
                errorMessage = "Paces were too close together. Try a slower jog or faster run."
                paceRecordings.removeLast()
                return
            }
            learnedPace = learned
            var draft = settings.activePlay
            draft.threshold = learned.threshold
            draft.momentum = learned.momentum
            draftSensitivity = learned.sensitivity(recordings: paceRecordings, config: draft) ?? settings.activePlay.stepSensitivity
            goToStage(5)
        } else {
            meterText = "\(stageTitles[stage]) · \(rate) steps/min"
            goToStage(stage + 1)
        }
    }
}
