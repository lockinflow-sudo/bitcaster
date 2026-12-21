import Foundation

/// Personal takeoff scores can be ordered either way, depending on grip and arm motion.
public struct JumpProfile: Equatable, Hashable, Codable, Sendable {
    public let low: Float
    public let high: Float

    public init(low: Float, high: Float) {
        self.low = low
        self.high = high
    }

    public func hold(score: Float) -> Int64 {
        let fraction = (score - low) / (high - low)
        if fraction <= 0.4 {
            return 100
        } else if fraction >= 0.6 {
            return 700
        } else {
            return 300
        }
    }

    public static func learn(low1: Float, low2: Float, high1: Float, high2: Float) -> JumpProfile? {
        let low = (low1 + low2) / 2
        let high = (high1 + high2) / 2
        let spread = max(abs(low1 - low2), abs(high1 - high2))
        if abs(high - low) < max(0.12, spread * 1.3) {
            return nil
        }
        return JumpProfile(low: low, high: high)
    }
}

/// Integrate the push over the last 200 ms. Limit isolated spikes and ignore old impacts.
public final class Takeoff {
    private var times = [Int64](repeating: 0, count: 64)
    private var pushes = [Float](repeating: 0, count: 64)
    private var index = 0

    public init() {}

    public func add(now: Int64, dt: Int64, magnitude: Float) {
        times[index] = now
        let push = min(max(magnitude - 9.81, 0), 16)
        pushes[index] = push * Float(min(dt, 35)) / 1000.0
        index = (index + 1) % times.count
    }

    public func score(now: Int64) -> Float {
        var total: Float = 0
        for i in times.indices where now - times[i] < 200 {
            total += pushes[i]
        }
        return total
    }
}
