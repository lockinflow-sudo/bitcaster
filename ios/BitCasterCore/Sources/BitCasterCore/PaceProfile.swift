import Foundation

public struct PaceProfile: Equatable, Hashable, Codable, Sendable {
    public let walk: Int
    public let jog: Int
    public let run: Int

    public init(walk: Int, jog: Int, run: Int) {
        self.walk = walk
        self.jog = jog
        self.run = run
    }

    public var threshold: Int {
        Int(floor(Double(jog + run) / 10.0 + 0.5)) * 5
    }

    public var momentum: Int {
        let raw = Int(floor((60000.0 / Double(jog) + 140.0) / 50.0 + 0.5))
        return min(max(raw, 8), 20) * 50
    }

    public func label(cadence: Int) -> String {
        if cadence <= 0 {
            return "Still"
        } else if cadence * 2 < walk + jog {
            return "Walk"
        } else if cadence < threshold {
            return "Jog"
        } else {
            return "Run"
        }
    }

    public func sensitivity(recordings: [StrideRecording], config: ActiveOptions) -> Int? {
        let rates = [walk, jog, run]
        guard recordings.count == rates.count else { return nil }
        var preview = config.platformer()
        preview.threshold = threshold
        preview.momentum = momentum

        let candidates = (1...10).sorted { abs($0 - config.stepSensitivity) < abs($1 - config.stepSensitivity) }
        return candidates.first { sensitivity in
            var tested = preview
            tested.stepSensitivity = sensitivity
            return recordings.indices.allSatisfy { i in
                recordings[i].matches(options: tested, target: rates[i], sprint: i == 2)
            }
        }
    }

    public static func learn(walk: Int, jog: Int, run: Int) -> PaceProfile? {
        guard (60...185).contains(walk),
              (80...205).contains(jog),
              (100...225).contains(run),
              jog - walk >= 10,
              run - jog >= 15 else {
            return nil
        }
        let profile = PaceProfile(walk: walk, jog: jog, run: run)
        return (90...210).contains(profile.threshold) ? profile : nil
    }
}

/// Measure strides independently of the user's current run threshold and button mapping.
public final class StrideRecording {
    private var times: [Int64] = []
    private var values: [Float] = []
    private var peaks: [Int64] = []
    private var filtered: Float = 9.81
    private var armed = false

    public init() {}

    public func add(time: Int64, magnitude: Float) {
        guard magnitude.isFinite else { return }
        if let lastTime = times.last, time <= lastTime { return }
        let dt: Int64 = times.last.map { time - $0 } ?? 20
        times.append(time)
        values.append(magnitude)
        filtered += (magnitude - filtered) * Float(dt) / (Float(dt) + 18.0)
        if filtered < 9.6 {
            armed = true
        }
        if armed && filtered >= 10.6 && (peaks.last.map { time - $0 >= 265 } ?? true) {
            peaks.append(time)
            armed = false
        }
    }

    public func cadence() -> Int? {
        guard peaks.count >= 5,
              let firstPeak = peaks.first,
              let lastPeak = peaks.last,
              lastPeak - firstPeak >= 3000 else {
            return nil
        }
        let gaps = zip(peaks, peaks.dropFirst()).map { $1 - $0 }.sorted()
        let middle = gaps[gaps.count / 2]
        let steady = gaps.filter { Double(abs($0 - middle)) <= Double(middle) * 0.22 }
        guard steady.count * 4 >= gaps.count * 3 else { return nil }
        let avg = Double(steady.reduce(0, +)) / Double(steady.count)
        let bpm = Int(floor(60000.0 / avg + 0.5))
        return (60...225).contains(bpm) ? bpm : nil
    }

    /// Use the gameplay detector to check each sensitivity against the recorded rhythm.
    public func matches(options: ActiveOptions, target: Int, sprint: Bool) -> Bool {
        var enabledOptions = options
        enabledOptions.enabled = true
        let detector = MovementDetector(options: enabledOptions)
        guard let firstTime = times.first else { return false }
        var good = 0
        var count = 0
        for i in times.indices {
            let state = detector.sample(now: times[i], magnitude: values[i])
            if times[i] - firstTime < 2000 { continue }
            count += 1
            if state.running == sprint && Double(abs(state.cadence - target)) <= Double(target) * 0.22 {
                good += 1
            }
        }
        return count > 0 && good * 5 >= count * 3
    }
}
