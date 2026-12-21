import Combine
import Foundation

/// UserDefaults-backed settings store matching Android's feedback, tilt, active play, and audio/filter preferences.
public final class SettingsStore: ObservableObject {
    private let defaults: UserDefaults

    private enum Keys {
        static let isMuted = "bitcaster.audio.muted"
        static let selectedConsole = "bitcaster.library.selectedConsole"
        static let feedback = "bitcaster.feedback"
        static let tilt = "bitcaster.tilt"
        static let activePlay = "bitcaster.activePlay"
        static let jumpProfile = "bitcaster.activePlay.jumpProfile"
        static let paceProfile = "bitcaster.activePlay.paceProfile"
        static func neutralRight(_ rotation: Int) -> String { "bitcaster.tilt.neutral.right.\(rotation)" }
        static func neutralDown(_ rotation: Int) -> String { "bitcaster.tilt.neutral.down.\(rotation)" }
    }

    @Published public var isMuted: Bool {
        didSet { defaults.set(isMuted, forKey: Keys.isMuted) }
    }

    @Published public var selectedConsole: Console? {
        didSet {
            if let selectedConsole {
                defaults.set(selectedConsole.rawValue, forKey: Keys.selectedConsole)
            } else {
                defaults.removeObject(forKey: Keys.selectedConsole)
            }
        }
    }

    @Published public var feedback: FeedbackOptions {
        didSet { Self.encode(feedback, to: defaults, forKey: Keys.feedback) }
    }

    @Published public var tilt: TiltOptions {
        didSet { Self.encode(tilt, to: defaults, forKey: Keys.tilt) }
    }

    @Published public var activePlay: ActiveOptions {
        didSet {
            let normalized = activePlay.distinctButtons()
            if normalized != activePlay {
                activePlay = normalized
                return
            }
            Self.encode(activePlay, to: defaults, forKey: Keys.activePlay)
        }
    }

    @Published public var jumpProfile: JumpProfile? {
        didSet { Self.encodeOptional(jumpProfile, to: defaults, forKey: Keys.jumpProfile) }
    }

    @Published public var paceProfile: PaceProfile? {
        didSet { Self.encodeOptional(paceProfile, to: defaults, forKey: Keys.paceProfile) }
    }

    public init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        self.isMuted = defaults.bool(forKey: Keys.isMuted)
        if let rawConsole = defaults.string(forKey: Keys.selectedConsole) {
            self.selectedConsole = Console(rawValue: rawConsole)
        } else {
            self.selectedConsole = nil
        }
        self.feedback = Self.decode(FeedbackOptions.self, from: defaults, forKey: Keys.feedback) ?? FeedbackOptions()
        self.tilt = Self.decode(TiltOptions.self, from: defaults, forKey: Keys.tilt) ?? TiltOptions()
        self.activePlay = (Self.decode(ActiveOptions.self, from: defaults, forKey: Keys.activePlay) ?? ActiveOptions()).distinctButtons()
        self.jumpProfile = Self.decode(JumpProfile.self, from: defaults, forKey: Keys.jumpProfile)
        self.paceProfile = Self.decode(PaceProfile.self, from: defaults, forKey: Keys.paceProfile)
    }

    public func neutralPosition(for rotation: Int) -> Angles? {
        let rightKey = Keys.neutralRight(rotation)
        let downKey = Keys.neutralDown(rotation)
        guard defaults.object(forKey: rightKey) != nil,
              defaults.object(forKey: downKey) != nil else {
            return nil
        }
        return Angles(right: defaults.float(forKey: rightKey), down: defaults.float(forKey: downKey))
    }

    public func saveNeutral(_ neutral: NeutralPosition) {
        defaults.set(neutral.angles.right, forKey: Keys.neutralRight(neutral.rotation))
        defaults.set(neutral.angles.down, forKey: Keys.neutralDown(neutral.rotation))
        objectWillChange.send()
    }

    public func saveCalibration(jumps: JumpProfile, strides: PaceProfile, sensitivity: Int) {
        jumpProfile = jumps
        paceProfile = strides
        var updated = activePlay
        updated.threshold = strides.threshold
        updated.momentum = strides.momentum
        updated.stepSensitivity = sensitivity
        activePlay = updated
    }

    public func setJumpCalibration(_ profile: JumpProfile?) {
        jumpProfile = profile
    }

    public func resetAll() {
        isMuted = false
        selectedConsole = nil
        feedback = FeedbackOptions()
        tilt = TiltOptions()
        activePlay = ActiveOptions()
        jumpProfile = nil
        paceProfile = nil
        for rotation in 0...3 {
            defaults.removeObject(forKey: Keys.neutralRight(rotation))
            defaults.removeObject(forKey: Keys.neutralDown(rotation))
        }
    }

    private static func encode<T: Encodable>(_ value: T, to defaults: UserDefaults, forKey key: String) {
        if let data = try? JSONEncoder().encode(value) {
            defaults.set(data, forKey: key)
        }
    }

    private static func encodeOptional<T: Encodable>(_ value: T?, to defaults: UserDefaults, forKey key: String) {
        if let value, let data = try? JSONEncoder().encode(value) {
            defaults.set(data, forKey: key)
        } else {
            defaults.removeObject(forKey: key)
        }
    }

    private static func decode<T: Decodable>(_ type: T.Type, from defaults: UserDefaults, forKey key: String) -> T? {
        guard let data = defaults.data(forKey: key) else { return nil }
        return try? JSONDecoder().decode(type, from: data)
    }
}
