import BitCasterCore
import Foundation

#if os(iOS)
import CoreHaptics
import UIKit
#endif

/// Drives tactile button feedback, native libretro rumble, and screen-flash impact pulses
/// scaled by `FeedbackOptions`.
///
/// Uses `CoreHaptics` (`CHHapticEngine`) on iOS with a `UIImpactFeedbackGenerator` fallback,
/// and compiles as a clean no-op on macOS (`isAvailable == false`).
/// Safe to invoke from both the UI main thread and the emulator serial queue.
public final class HapticEngine: @unchecked Sendable {
    private let lock = NSLock()
    private var _options: FeedbackOptions
    private var activeMotorLevel: Int = 0
    private var lastNativeTimeMs: Int64 = -1000

    #if os(iOS)
    private let supportsCoreHaptics: Bool
    private var engine: CHHapticEngine?
    private var continuousPlayer: CHHapticAdvancedPatternPlayer?
    #endif

    public init(options: FeedbackOptions = FeedbackOptions()) {
        self._options = options
        #if os(iOS)
        self.supportsCoreHaptics = CHHapticEngine.capabilitiesForHardware().supportsHaptics
        #endif
    }

    deinit {
        stop()
    }

    /// Current feedback preferences.
    public var options: FeedbackOptions {
        lock.lock()
        defer { lock.unlock() }
        return _options
    }

    /// Whether the current device supports haptic/rumble feedback.
    public var isAvailable: Bool {
        #if os(iOS)
        return supportsCoreHaptics
        #else
        return false
        #endif
    }

    /// True when tactile button taps should fire (disabled while native rumble motor is active,
    /// matching Android `Feedback.buttonFeedback`).
    public var buttonFeedbackEnabled: Bool {
        lock.lock()
        defer { lock.unlock() }
        return _options.buttons && activeMotorLevel == 0
    }

    /// Updates active feedback preferences and stops any in-flight continuous rumble.
    public func configure(_ value: FeedbackOptions) {
        stop()
        lock.lock()
        _options = value
        lock.unlock()
    }

    /// Fires a crisp tactile tap for on-screen D-pad / button presses.
    public func buttonTap() {
        lock.lock()
        let allowed = _options.buttons && activeMotorLevel == 0
        lock.unlock()
        guard allowed else { return }

        #if os(iOS)
        if supportsCoreHaptics {
            lock.lock()
            let played = playTransientLocked(intensity: 0.45, sharpness: 0.7)
            lock.unlock()
            if played { return }
        }
        DispatchQueue.main.async {
            let generator = UIImpactFeedbackGenerator(style: .light)
            generator.impactOccurred(intensity: 0.65)
        }
        #endif
    }

    /// Drives continuous rumble from core rumble events (`weak` and `strong` in `0...1`).
    ///
    /// Matches Android `Feedback.native`: deduplicates identical strength levels and bounds
    /// each continuous effect to 5 seconds in case a core stop event is dropped.
    public func nativeRumble(weak: Float, strong: Float) {
        guard isAvailable else { return }

        lock.lock()
        let level = _options.strength(weak: weak, strong: strong)
        if level == activeMotorLevel {
            lock.unlock()
            return
        }
        lastNativeTimeMs = Self.monotonicMilliseconds()

        if level == 0 {
            activeMotorLevel = 0
            #if os(iOS)
            stopContinuousPlayerLocked()
            #endif
            lock.unlock()
            return
        }

        activeMotorLevel = level
        #if os(iOS)
        let normalized = max(0.05, min(1.0, Float(level) / 255.0))
        let played = playContinuousLocked(intensity: normalized, sharpness: 0.35, duration: 5.0)
        lock.unlock()

        if !played {
            DispatchQueue.main.async {
                let generator = UIImpactFeedbackGenerator(style: .medium)
                generator.impactOccurred(intensity: CGFloat(normalized))
            }
        }
        #else
        lock.unlock()
        #endif
    }

    /// Triggers a short impact pulse when screen-flash impact detection fires and native rumble
    /// has been idle for more than 400 ms (matching Android `Feedback.impact`).
    public func impact() {
        lock.lock()
        let shouldFire = _options.impacts && activeMotorLevel == 0 &&
            (Self.monotonicMilliseconds() - lastNativeTimeMs > 400)
        lock.unlock()
        if shouldFire {
            pulse()
        }
    }

    /// Fires the signature two-beat BitCaster rumble pulse (used for impacts and Settings test).
    public func pulse() {
        guard isAvailable else { return }
        lock.lock()
        let opts = _options
        guard opts.rumble else {
            lock.unlock()
            return
        }
        #if os(iOS)
        let normalized = max(0.08, min(1.0, Float(opts.intensity) / 100.0))
        let played = playDoublePulseLocked(intensity: normalized)
        lock.unlock()

        if !played {
            DispatchQueue.main.async {
                let generator = UIImpactFeedbackGenerator(style: .medium)
                generator.impactOccurred(intensity: CGFloat(normalized))
            }
        }
        #else
        lock.unlock()
        #endif
    }

    /// Cancels any active continuous rumble immediately.
    public func stop() {
        lock.lock()
        activeMotorLevel = 0
        #if os(iOS)
        stopContinuousPlayerLocked()
        #endif
        lock.unlock()
    }

    private static func monotonicMilliseconds() -> Int64 {
        Int64(ProcessInfo.processInfo.systemUptime * 1000.0)
    }

    #if os(iOS)
    private func stopContinuousPlayerLocked() {
        if let player = continuousPlayer {
            try? player.stop(atTime: CHHapticTimeImmediate)
            continuousPlayer = nil
        }
    }

    private func ensureEngineStartedLocked() -> CHHapticEngine? {
        guard supportsCoreHaptics else { return nil }
        if engine == nil {
            guard let created = try? CHHapticEngine() else { return nil }
            created.playsHapticsOnly = true
            created.stoppedHandler = { [weak self] _ in
                guard let self else { return }
                self.lock.lock()
                self.continuousPlayer = nil
                self.lock.unlock()
            }
            created.resetHandler = { [weak self] in
                guard let self else { return }
                self.lock.lock()
                self.continuousPlayer = nil
                try? self.engine?.start()
                self.lock.unlock()
            }
            engine = created
        }
        if let engine {
            try? engine.start()
        }
        return engine
    }

    private func playTransientLocked(intensity: Float, sharpness: Float) -> Bool {
        guard let engine = ensureEngineStartedLocked() else { return false }
        let event = CHHapticEvent(
            eventType: .hapticTransient,
            parameters: [
                CHHapticEventParameter(parameterID: .hapticIntensity, value: intensity),
                CHHapticEventParameter(parameterID: .hapticSharpness, value: sharpness),
            ],
            relativeTime: 0
        )
        guard let pattern = try? CHHapticPattern(events: [event], parameters: []),
              let player = try? engine.makePlayer(with: pattern)
        else {
            return false
        }
        try? player.start(atTime: CHHapticTimeImmediate)
        return true
    }

    private func playContinuousLocked(intensity: Float, sharpness: Float, duration: TimeInterval) -> Bool {
        guard let engine = ensureEngineStartedLocked() else { return false }
        stopContinuousPlayerLocked()
        let event = CHHapticEvent(
            eventType: .hapticContinuous,
            parameters: [
                CHHapticEventParameter(parameterID: .hapticIntensity, value: intensity),
                CHHapticEventParameter(parameterID: .hapticSharpness, value: sharpness),
            ],
            relativeTime: 0,
            duration: duration
        )
        guard let pattern = try? CHHapticPattern(events: [event], parameters: []),
              let player = try? engine.makeAdvancedPlayer(with: pattern)
        else {
            return false
        }
        continuousPlayer = player
        try? player.start(atTime: CHHapticTimeImmediate)
        return true
    }

    private func playDoublePulseLocked(intensity: Float) -> Bool {
        guard let engine = ensureEngineStartedLocked() else { return false }
        let first = CHHapticEvent(
            eventType: .hapticContinuous,
            parameters: [
                CHHapticEventParameter(parameterID: .hapticIntensity, value: intensity),
                CHHapticEventParameter(parameterID: .hapticSharpness, value: 0.45),
            ],
            relativeTime: 0.0,
            duration: 0.045
        )
        let second = CHHapticEvent(
            eventType: .hapticContinuous,
            parameters: [
                CHHapticEventParameter(parameterID: .hapticIntensity, value: intensity * 0.6),
                CHHapticEventParameter(parameterID: .hapticSharpness, value: 0.35),
            ],
            relativeTime: 0.093,
            duration: 0.030
        )
        guard let pattern = try? CHHapticPattern(events: [first, second], parameters: []),
              let player = try? engine.makePlayer(with: pattern)
        else {
            return false
        }
        try? player.start(atTime: CHHapticTimeImmediate)
        return true
    }
    #endif
}
