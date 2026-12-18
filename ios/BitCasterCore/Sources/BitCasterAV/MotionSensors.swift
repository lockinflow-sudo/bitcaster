import BitCasterCore
import Combine
import Foundation

#if os(iOS)
import CoreMotion
import UIKit
#endif

/// Bridges iOS `CoreMotion` (`CMMotionManager`) sensors into BitCaster's `Tilt` and `ActivePlay`
/// domain models, emitting `JoypadButtons` and live telemetry for Settings / Calibration views.
///
/// On macOS, compiles as a clean no-op reporting `isAvailable == false`.
public final class MotionSensorBridge: ObservableObject, @unchecked Sendable {
    @Published public private(set) var tiltDelta: Angles = Angles(right: 0, down: 0)
    @Published public private(set) var tiltX: Int = 0
    @Published public private(set) var tiltY: Int = 0
    @Published public private(set) var movement: Movement = Movement()
    @Published public private(set) var activeInput: ActiveInput = .idle
    @Published public private(set) var motionButtons: JoypadButtons = []
    @Published public private(set) var isTiltRunning: Bool = false
    @Published public private(set) var isActivePlayRunning: Bool = false

    public private(set) var tiltOptions: TiltOptions
    public private(set) var activeOptions: ActiveOptions
    public private(set) var jumpProfile: JumpProfile?

    /// Fired whenever the motion-derived `JoypadButtons` change (combining Tilt + Active Play).
    public var onButtonsChanged: ((JoypadButtons) -> Void)?

    /// Fired on Tilt updates with `(deltaAngles, padX, padY)`.
    public var onTiltChanged: ((Angles, Int, Int) -> Void)?

    /// Fired on Active Play movement state transitions with `(movement, mappedInput)`.
    public var onMovementChanged: ((Movement, ActiveInput) -> Void)?

    private let stateLock = NSLock()
    private let detectorLock = NSLock()
    private var tiltActiveFlag: Bool = false
    private var activePlayActiveFlag: Bool = false

    private weak var settings: SettingsStore?
    private var tiltFilter = TiltFilter()
    private var tiltPad = TiltPad()
    private var currentRotation: Int = -1
    private var tiltCenter: Angles?
    private var tiltCurrent: Angles?
    private var fallbackNeutrals: [Int: Angles] = [:]

    private var movementDetector: MovementDetector
    private var activeRecorder: ((Int64, Float) -> Void)?
    private var activePreviousX: Int = 0
    private var lastPublishedButtons: JoypadButtons = []

    #if os(iOS)
    private let motionManager = CMMotionManager()
    private let sensorQueue: OperationQueue = {
        let queue = OperationQueue()
        queue.name = "dev.bitcaster.motion"
        queue.maxConcurrentOperationCount = 1
        queue.qualityOfService = .userInteractive
        return queue
    }()
    private var tiltUsingAccelerometer: Bool = false
    private var activeExpirationTimer: Timer?
    private var cachedRotation: Int = 0
    private var lastInterfaceRotation: Int = -1
    private var imuRotationOffset: Int = 0
    private var orientationObserver: NSObjectProtocol?
    #endif

    public init(settings: SettingsStore? = nil) {
        self.settings = settings
        let initialTilt = settings?.tilt ?? TiltOptions()
        let initialActive = (settings?.activePlay ?? ActiveOptions()).distinctButtons()
        self.tiltOptions = initialTilt
        self.activeOptions = initialActive
        self.jumpProfile = settings?.jumpProfile
        self.movementDetector = MovementDetector(options: initialActive)
        self.movementDetector.profile = self.jumpProfile

        #if os(iOS)
        DispatchQueue.main.async {
            UIDevice.current.beginGeneratingDeviceOrientationNotifications()
        }
        refreshInterfaceOrientation(allowDeviceSample: true)
        orientationObserver = NotificationCenter.default.addObserver(
            forName: UIDevice.orientationDidChangeNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            self?.refreshInterfaceOrientation(allowDeviceSample: false)
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.2) { [weak self] in
                self?.refreshInterfaceOrientation(allowDeviceSample: false)
            }
        }
        #endif
    }

    deinit {
        #if os(iOS)
        if let observer = orientationObserver {
            NotificationCenter.default.removeObserver(observer)
        }
        DispatchQueue.main.async {
            UIDevice.current.endGeneratingDeviceOrientationNotifications()
        }
        #endif
        stopAll()
    }

    /// True if any motion sensor (gyro/deviceMotion or accelerometer) is available on this device.
    public var isAvailable: Bool {
        #if os(iOS)
        return motionManager.isDeviceMotionAvailable || motionManager.isAccelerometerAvailable
        #else
        return false
        #endif
    }

    /// True if Tilt steering is supported on this device.
    public var isTiltAvailable: Bool {
        isAvailable
    }

    /// True if fused gyroscope/device-motion tracking is available for Enhanced Tilt.
    public var isEnhancedTiltAvailable: Bool {
        #if os(iOS)
        return motionManager.isDeviceMotionAvailable
        #else
        return false
        #endif
    }

    /// True if Active Play accelerometer motion tracking is available.
    public var isActivePlayAvailable: Bool {
        #if os(iOS)
        return motionManager.isAccelerometerAvailable
        #else
        return false
        #endif
    }

    /// Current tilt attitude suitable for saving as a neutral position for the active orientation.
    public var currentNeutralPosition: NeutralPosition? {
        guard let current = tiltCurrent, currentRotation >= 0 else { return nil }
        return NeutralPosition(rotation: currentRotation, angles: current)
    }

    /// Most recent jump takeoff score computed by `MovementDetector` (used by Calibration).
    public var jumpScore: Float {
        detectorLock.lock()
        defer { detectorLock.unlock() }
        return movementDetector.jumpScore
    }

    // MARK: - Configuration

    public func configureTilt(_ options: TiltOptions) {
        let enhancedChanged = tiltOptions.enhanced != options.enhanced
        if enhancedChanged {
            stopTilt()
        }
        tiltOptions = options
        tiltPad.reset()
        emitTilt()
    }

    public func configureActivePlay(_ options: ActiveOptions, jumpProfile: JumpProfile? = nil) {
        stopActivePlay()
        activeOptions = options.distinctButtons()
        if let jumpProfile {
            self.jumpProfile = jumpProfile
        }
        detectorLock.lock()
        movementDetector = MovementDetector(options: activeOptions)
        movementDetector.profile = self.jumpProfile
        detectorLock.unlock()
    }

    public func setJumpProfile(_ profile: JumpProfile?) {
        jumpProfile = profile
        detectorLock.lock()
        movementDetector.profile = profile
        detectorLock.unlock()
    }

    // MARK: - Tilt Lifecycle & Calibration

    @discardableResult
    public func startTilt() -> Bool {
        #if os(iOS)
        stateLock.lock()
        let alreadyRunning = tiltActiveFlag
        stateLock.unlock()
        if alreadyRunning { return true }
        guard isTiltAvailable else { return false }

        refreshInterfaceOrientation(allowDeviceSample: true)
        tiltFilter.reset()
        tiltPad.reset()
        currentRotation = -1
        tiltCenter = nil
        tiltCurrent = nil

        if tiltOptions.enhanced && motionManager.isDeviceMotionAvailable {
            stateLock.lock()
            tiltUsingAccelerometer = false
            tiltActiveFlag = true
            stateLock.unlock()
            motionManager.deviceMotionUpdateInterval = 1.0 / 100.0
            motionManager.startDeviceMotionUpdates(using: .xArbitraryZVertical, to: sensorQueue) { [weak self] motion, _ in
                guard let self, let motion else { return }
                // CoreMotion gravity points toward Earth in G; negate and scale to m/s²
                // to match Android's opposing-gravity convention used by Tilt.swift.
                let g: Float = -9.80665
                let x = Float(motion.gravity.x) * g
                let y = Float(motion.gravity.y) * g
                let z = Float(motion.gravity.z) * g
                let timeNs = Int64(motion.timestamp * 1_000_000_000.0)
                self.processTiltSample(x: x, y: y, z: z, timeNs: timeNs, accelerometer: false)
            }
            setTiltRunning(true)
            return true
        }

        if motionManager.isAccelerometerAvailable {
            stateLock.lock()
            tiltUsingAccelerometer = true
            tiltActiveFlag = true
            stateLock.unlock()
            setTiltRunning(true)
            ensureAccelerometerRunning()
            return true
        }
        return false
        #else
        return false
        #endif
    }

    public func stopTilt() {
        #if os(iOS)
        stateLock.lock()
        let wasRunning = tiltActiveFlag
        let usedAccel = tiltUsingAccelerometer
        let activeStillRunning = activePlayActiveFlag
        tiltActiveFlag = false
        tiltUsingAccelerometer = false
        stateLock.unlock()

        if wasRunning {
            if !usedAccel {
                motionManager.stopDeviceMotionUpdates()
            } else if !activeStillRunning {
                motionManager.stopAccelerometerUpdates()
            }
        }
        #else
        stateLock.lock()
        tiltActiveFlag = false
        stateLock.unlock()
        #endif

        tiltCurrent = nil
        tiltCenter = nil
        currentRotation = -1
        tiltFilter.reset()
        tiltPad.reset()
        setTiltRunning(false)
        publishTiltState(delta: Angles(right: 0, down: 0), x: 0, y: 0)
    }

    /// Captures the current phone angle as the neutral position for the active screen orientation.
    @discardableResult
    public func calibrateTiltNeutral() -> NeutralPosition? {
        #if os(iOS)
        refreshInterfaceOrientation(allowDeviceSample: true)
        #endif
        guard let neutral = currentNeutralPosition else { return nil }
        saveTiltNeutral(neutral)
        return neutral
    }

    /// Saves a neutral position for a given screen orientation and updates the active center.
    public func saveTiltNeutral(_ neutral: NeutralPosition) {
        fallbackNeutrals[neutral.rotation] = neutral.angles
        settings?.saveNeutral(neutral)
        if neutral.rotation == currentRotation {
            tiltCenter = neutral.angles
        }
        emitTilt()
    }

    // MARK: - Active Play Lifecycle

    @discardableResult
    public func startActivePlay(
        options: ActiveOptions? = nil,
        jumpProfile: JumpProfile? = nil,
        sampleRecorder: ((Int64, Float) -> Void)? = nil
    ) -> Bool {
        #if os(iOS)
        stateLock.lock()
        let alreadyRunning = activePlayActiveFlag
        stateLock.unlock()
        if alreadyRunning { return true }
        let config = (options ?? activeOptions).distinctButtons()
        guard config.enabled, motionManager.isAccelerometerAvailable else { return false }

        activeOptions = config
        let resolvedProfile = jumpProfile ?? self.jumpProfile
        self.jumpProfile = resolvedProfile
        detectorLock.lock()
        movementDetector = MovementDetector(options: config)
        movementDetector.profile = resolvedProfile
        detectorLock.unlock()
        activeRecorder = sampleRecorder
        activePreviousX = 0
        stateLock.lock()
        activePlayActiveFlag = true
        stateLock.unlock()
        setActivePlayRunning(true)
        ensureAccelerometerRunning()
        publishMovementState(Movement())
        return true
        #else
        return false
        #endif
    }

    public func stopActivePlay() {
        #if os(iOS)
        activeExpirationTimer?.invalidate()
        activeExpirationTimer = nil
        stateLock.lock()
        let wasRunning = activePlayActiveFlag
        let tiltNeedsAccel = tiltActiveFlag && tiltUsingAccelerometer
        activePlayActiveFlag = false
        stateLock.unlock()
        setActivePlayRunning(false)
        if wasRunning && !tiltNeedsAccel {
            motionManager.stopAccelerometerUpdates()
        }
        #else
        stateLock.lock()
        activePlayActiveFlag = false
        stateLock.unlock()
        setActivePlayRunning(false)
        #endif
        activeRecorder = nil
        activePreviousX = 0
        publishMovementState(Movement())
    }

    /// Stops both Tilt and Active Play sensors and resets emitted motion buttons.
    public func stopAll() {
        stopTilt()
        stopActivePlay()
    }

    // MARK: - Input Merging Helpers

    /// Merges touch D-pad/buttons with current Tilt and Active Play inputs using Android's exact
    /// priority rules (touch on D-pad owns both axes; otherwise tilt steers Active Play runs)
    /// and returns the resulting `JoypadButtons`.
    public func mergedButtons(touchInput: ActiveInput = .idle, touchingPad: Bool = false) -> JoypadButtons {
        let merged = activeInput.merge(
            touch: touchInput,
            touchingPad: touchingPad,
            tiltX: tiltX,
            tiltY: tiltY
        )
        return Self.joypadButtons(from: merged)
    }

    /// Converts an `ActiveInput` (D-pad `x`/`y` and button bitmask `A=1, B=2, Select=4, Start=8`)
    /// into `JoypadButtons`.
    public static func joypadButtons(from input: ActiveInput) -> JoypadButtons {
        var mask: JoypadButtons = []
        if input.x < 0 { mask.insert(.left) }
        if input.x > 0 { mask.insert(.right) }
        if input.y < 0 { mask.insert(.up) }
        if input.y > 0 { mask.insert(.down) }
        if (input.buttons & 1) != 0 { mask.insert(.a) }
        if (input.buttons & 2) != 0 { mask.insert(.b) }
        if (input.buttons & 4) != 0 { mask.insert(.select) }
        if (input.buttons & 8) != 0 { mask.insert(.start) }
        return mask
    }

    // MARK: - Private Sample Processing

    private func emitTilt() {
        guard let current = tiltCurrent, let center = tiltCenter else { return }
        let delta = current.relativeTo(center)
        tiltPad.update(offset: delta, options: tiltOptions)
        publishTiltState(delta: delta, x: tiltPad.x, y: tiltPad.y)
    }

    private func publishTiltState(delta: Angles, x: Int, y: Int) {
        let work: @Sendable () -> Void = { [weak self] in
            guard let self else { return }
            self.tiltDelta = delta
            self.tiltX = x
            self.tiltY = y
            self.onTiltChanged?(delta, x, y)
            self.refreshCombinedMotionButtons()
        }
        if Thread.isMainThread {
            work()
        } else {
            DispatchQueue.main.async(execute: work)
        }
    }

    private func publishMovementState(_ next: Movement) {
        let work: @Sendable () -> Void = { [weak self] in
            guard let self else { return }
            let previousHorizontal = self.tiltX != 0 ? self.tiltX : self.activePreviousX
            let mapped = next.map(options: self.activeOptions, previousX: previousHorizontal)
            self.activePreviousX = self.tiltX != 0 ? self.tiltX : mapped.x
            self.movement = next
            self.activeInput = mapped
            self.onMovementChanged?(next, mapped)
            self.refreshCombinedMotionButtons()
        }
        if Thread.isMainThread {
            work()
        } else {
            DispatchQueue.main.async(execute: work)
        }
    }

    private func refreshCombinedMotionButtons() {
        let combined = mergedButtons(touchInput: .idle, touchingPad: false)
        if combined != lastPublishedButtons {
            lastPublishedButtons = combined
            motionButtons = combined
            onButtonsChanged?(combined)
        }
    }

    private func setTiltRunning(_ value: Bool) {
        if Thread.isMainThread {
            isTiltRunning = value
        } else {
            DispatchQueue.main.async { [weak self] in
                self?.isTiltRunning = value
            }
        }
    }

    private func setActivePlayRunning(_ value: Bool) {
        if Thread.isMainThread {
            isActivePlayRunning = value
        } else {
            DispatchQueue.main.async { [weak self] in
                self?.isActivePlayRunning = value
            }
        }
    }

    #if os(iOS)
    private func ensureAccelerometerRunning() {
        guard !motionManager.isAccelerometerActive, motionManager.isAccelerometerAvailable else {
            return
        }
        // Sample at 100 Hz (10 ms) to match Android's SENSOR_DELAY_GAME cadence for jump/stride detection.
        motionManager.accelerometerUpdateInterval = 1.0 / 100.0
        motionManager.startAccelerometerUpdates(to: sensorQueue) { [weak self] data, _ in
            guard let self, let data else { return }
            let g: Float = -9.80665
            let ax = Float(data.acceleration.x) * g
            let ay = Float(data.acceleration.y) * g
            let az = Float(data.acceleration.z) * g

            self.stateLock.lock()
            let runTiltAccel = self.tiltActiveFlag && self.tiltUsingAccelerometer
            let runActive = self.activePlayActiveFlag
            self.stateLock.unlock()

            if runTiltAccel {
                let timeNs = Int64(data.timestamp * 1_000_000_000.0)
                self.processTiltSample(x: ax, y: ay, z: az, timeNs: timeNs, accelerometer: true)
            }
            if runActive {
                let timeMs = Int64(data.timestamp * 1000.0)
                let magnitude = sqrtf(ax * ax + ay * ay + az * az)
                self.processActiveSample(timeMs: timeMs, magnitude: magnitude)
            }
        }
    }

    private func processTiltSample(x: Float, y: Float, z: Float, timeNs: Int64, accelerometer: Bool) {
        guard x.isFinite, y.isFinite, z.isFinite, !(x == 0 && y == 0 && z == 0) else { return }
        stateLock.lock()
        let screen = cachedRotation
        stateLock.unlock()
        let position = tiltFilter.sample(
            x: x,
            y: y,
            z: z,
            time: timeNs,
            rotation: screen,
            accelerometer: accelerometer
        )
        if screen != currentRotation {
            currentRotation = screen
            tiltPad.reset()
            let saved = settings?.neutralPosition(for: screen) ?? fallbackNeutrals[screen]
            tiltCenter = saved ?? position
        }
        tiltCurrent = position
        emitTilt()
    }

    private func processActiveSample(timeMs: Int64, magnitude: Float) {
        let nowMs = Int64(ProcessInfo.processInfo.systemUptime * 1000.0)
        if nowMs - timeMs > 150 { return }
        activeRecorder?(timeMs, magnitude)
        detectorLock.lock()
        _ = movementDetector.sample(now: timeMs, magnitude: magnitude)
        let state = movementDetector.state(now: nowMs)
        detectorLock.unlock()
        DispatchQueue.main.async { [weak self] in
            guard let self, self.isActivePlayRunning else { return }
            if state != self.movement {
                self.publishMovementState(state)
                self.scheduleActiveExpirationIfNeeded(state)
            }
        }
    }

    private func scheduleActiveExpirationIfNeeded(_ state: Movement) {
        activeExpirationTimer?.invalidate()
        activeExpirationTimer = nil
        guard state.jumping || state.moving else { return }
        activeExpirationTimer = Timer.scheduledTimer(withTimeInterval: 0.016, repeats: true) { [weak self] timer in
            guard let self, self.isActivePlayRunning else {
                timer.invalidate()
                return
            }
            let nowMs = Int64(ProcessInfo.processInfo.systemUptime * 1000.0)
            self.detectorLock.lock()
            let updated = self.movementDetector.state(now: nowMs)
            self.detectorLock.unlock()
            if updated != self.movement {
                self.publishMovementState(updated)
            }
            if !(updated.jumping || updated.moving) {
                timer.invalidate()
                self.activeExpirationTimer = nil
            }
        }
    }

    /// Refreshes the screen-to-IMU rotation mapping.
    ///
    /// Some multi-display / foldable devices expose an inner screen whose native scanout
    /// (`interfaceOrientation`) is rotated 90° relative to the physical IMU (`UIDeviceOrientation`).
    /// When `allowDeviceSample` is true (at Tilt start, calibration, or when UI orientation changes),
    /// we learn the hardware offset between `UIDeviceOrientation` and `interfaceOrientation` so
    /// tilting matches the screen on every form factor without breaking Portrait Lock mid-game.
    public func refreshInterfaceOrientation(allowDeviceSample: Bool = false) {
        let update = { [weak self] in
            guard let self else { return }
            let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
            let scene = scenes.first { $0.activationState == .foregroundActive && $0.session.role == .windowApplication }
                ?? scenes.first { $0.session.role == .windowApplication }
                ?? scenes.first
            let effective = scene?.effectiveGeometry.interfaceOrientation ?? .unknown
            let legacy = scene?.interfaceOrientation ?? .unknown
            let orientation = effective != .unknown ? effective : (legacy != .unknown ? legacy : .portrait)

            let uiRot: Int
            switch orientation {
            case .landscapeRight:
                uiRot = 1
            case .portraitUpsideDown:
                uiRot = 2
            case .landscapeLeft:
                uiRot = 3
            default:
                uiRot = 0
            }

            let deviceRot: Int?
            switch UIDevice.current.orientation {
            case .portrait:
                deviceRot = 0
            case .landscapeLeft:
                deviceRot = 1
            case .portraitUpsideDown:
                deviceRot = 2
            case .landscapeRight:
                deviceRot = 3
            default:
                deviceRot = nil
            }

            let interfaceChanged = uiRot != self.lastInterfaceRotation
            self.lastInterfaceRotation = uiRot

            let resolvedRot: Int
            if (allowDeviceSample || interfaceChanged), let dRot = deviceRot {
                self.imuRotationOffset = (dRot - uiRot + 4) % 4
                resolvedRot = dRot
            } else {
                resolvedRot = (uiRot + self.imuRotationOffset) % 4
            }

            self.stateLock.lock()
            self.cachedRotation = resolvedRot
            self.stateLock.unlock()
        }
        if Thread.isMainThread {
            update()
        } else {
            DispatchQueue.main.async(execute: update)
        }
    }
    #endif
}
