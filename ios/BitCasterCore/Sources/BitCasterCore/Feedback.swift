import Foundation

public struct FeedbackOptions: Equatable, Hashable, Codable, Sendable {
    public var rumble: Bool
    public var intensity: Int
    public var native: Bool
    public var impacts: Bool
    public var buttons: Bool

    public init(
        rumble: Bool = false,
        intensity: Int = 65,
        native: Bool = true,
        impacts: Bool = false,
        buttons: Bool = true
    ) {
        self.rumble = rumble
        self.intensity = intensity
        self.native = native
        self.impacts = impacts
        self.buttons = buttons
    }

    public func strength(weak: Float, strong: Float) -> Int {
        guard rumble && native && weak.isFinite && strong.isFinite else { return 0 }
        let clamped = min(max(max(weak * 0.65, strong), 0), 1)
        return Int(floor(Double(clamped * Float(intensity) * 2.55) + 0.5))
    }
}
