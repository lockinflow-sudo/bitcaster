import Foundation

public enum JumpKey: String, CaseIterable, Codable, Hashable, Sendable {
    case a = "A"
    case b = "B"
    case up = "UP"
    case off = "OFF"

    public var label: String {
        switch self {
        case .a: return "A"
        case .b: return "B"
        case .up: return "Up"
        case .off: return "Off"
        }
    }
}

public enum JumpHold: String, CaseIterable, Codable, Hashable, Sendable {
    case motion = "MOTION"
    case high = "HIGH"
    case short = "SHORT"

    public var label: String {
        switch self {
        case .motion: return "Motion"
        case .high: return "High · 700 ms"
        case .short: return "Short · 100 ms"
        }
    }
}

public enum RunMode: String, CaseIterable, Codable, Hashable, Sendable {
    case auto = "AUTO"
    case always = "ALWAYS"
    case manual = "MANUAL"

    public var label: String {
        switch self {
        case .auto: return "Automatic"
        case .always: return "Always run"
        case .manual: return "Manual"
        }
    }
}

public enum RunKey: String, CaseIterable, Codable, Hashable, Sendable {
    case b = "B"
    case a = "A"
    case none = "NONE"

    public var label: String {
        switch self {
        case .b: return "B"
        case .a: return "A"
        case .none: return "None"
        }
    }
}

public enum RunDirection: String, CaseIterable, Codable, Hashable, Sendable {
    case right = "RIGHT"
    case left = "LEFT"
    case up = "UP"
    case down = "DOWN"
    case manual = "MANUAL"

    public var label: String {
        switch self {
        case .right: return "Right"
        case .left: return "Left"
        case .up: return "Up"
        case .down: return "Down"
        case .manual: return "Manual"
        }
    }

    public var x: Int {
        switch self {
        case .right: return 1
        case .left: return -1
        case .up, .down, .manual: return 0
        }
    }

    public var y: Int {
        switch self {
        case .up: return -1
        case .down: return 1
        case .right, .left, .manual: return 0
        }
    }
}

public struct ActiveOptions: Equatable, Hashable, Codable, Sendable {
    public var enabled: Bool
    public var jump: JumpKey
    public var direction: RunDirection
    public var run: RunKey
    public var jumpSensitivity: Int
    public var stepSensitivity: Int
    public var hold: JumpHold
    public var runMode: RunMode
    public var threshold: Int
    public var momentum: Int

    public init(
        enabled: Bool = false,
        jump: JumpKey = .a,
        direction: RunDirection = .right,
        run: RunKey = .b,
        jumpSensitivity: Int = 5,
        stepSensitivity: Int = 5,
        hold: JumpHold = .motion,
        runMode: RunMode = .auto,
        threshold: Int = 175,
        momentum: Int = 500
    ) {
        self.enabled = enabled
        self.jump = jump
        self.direction = direction
        self.run = run
        self.jumpSensitivity = jumpSensitivity
        self.stepSensitivity = stepSensitivity
        self.hold = hold
        self.runMode = runMode
        self.threshold = threshold
        self.momentum = momentum
    }

    /// A held run key cannot generate another down edge for a jump.
    public func distinctButtons() -> ActiveOptions {
        var copy = self
        if jump == .a && run == .a {
            copy.run = .b
        } else if jump == .b && run == .b {
            copy.run = .a
        }
        return copy
    }

    public var runMask: Int {
        switch run {
        case .a: return 1
        case .b: return 2
        case .none: return 0
        }
    }

    public var detectRun: Bool {
        direction != .manual || (run != .none && runMode != .manual)
    }

    public func platformer() -> ActiveOptions {
        var copy = self
        copy.jump = .a
        copy.run = .b
        copy.direction = .right
        copy.runMode = .auto
        copy.hold = .motion
        return copy
    }
}

public struct ActiveInput: Equatable, Hashable, Sendable {
    public var x: Int
    public var y: Int
    public var buttons: Int
    public var alwaysRun: Int

    public static let idle = ActiveInput()

    public init(x: Int = 0, y: Int = 0, buttons: Int = 0, alwaysRun: Int = 0) {
        self.x = x
        self.y = y
        self.buttons = buttons
        self.alwaysRun = alwaysRun
    }

    /// A finger on the D-pad owns both axes. Otherwise tilt can steer a run.
    public func merge(touch: ActiveInput, touchingPad: Bool, tiltX: Int, tiltY: Int) -> ActiveInput {
        let horizontal = touchingPad ? touch.x : (tiltX != 0 ? tiltX : x)
        let vertical = touchingPad ? touch.y : (y != 0 ? y : tiltY)
        let extra = (horizontal != 0 || vertical != 0) ? alwaysRun : 0
        return ActiveInput(x: horizontal, y: vertical, buttons: buttons | touch.buttons | extra)
    }
}

public struct Movement: Equatable, Hashable, Sendable {
    public var jumping: Bool
    public var running: Bool
    public var cadence: Int

    public var moving: Bool {
        cadence > 0 || running
    }

    public init(jumping: Bool = false, running: Bool = false, cadence: Int = 0) {
        self.jumping = jumping
        self.running = running
        self.cadence = cadence
    }

    public func map(options: ActiveOptions, previousX: Int = 0) -> ActiveInput {
        guard options.enabled else { return .idle }
        let direction = moving ? options.direction : .manual
        let jump = jumping ? options.jump : .off
        let run = (running && options.runMode != .manual) ? options.run : .none
        let a = (jump == .a || run == .a) ? 1 : 0
        let b = (jump == .b || run == .b) ? 2 : 0
        let x = (moving && jumping && previousX != 0) ? previousX : direction.x
        let y = (jump == .up) ? -1 : direction.y
        return ActiveInput(
            x: x,
            y: y,
            buttons: a | b,
            alwaysRun: options.runMode == .always ? options.runMask : 0
        )
    }
}

/// Acceleration magnitude in m/s² includes gravity. All timestamps are monotonic milliseconds.
public final class MovementDetector {
    private let options: ActiveOptions
    public var profile: JumpProfile?
    private let takeoff = Takeoff()
    public private(set) var jumpScore: Float = 0

    private var heavySince: Int64 = -1
    private var gentleArmed = false
    private var lastGentle: Int64 = -1500
    private var pendingGentle = false
    private var pendingQuick = false
    private var gentleBlockedUntil: Int64 = 0
    private var settleUntil: Int64 = 0
    private var gentleUntil: Int64 = 0
    private var gentlePace = 0
    private var first: Int64 = -1
    private var last: Int64 = -1
    private var filtered: Float = 9.81
    private var armed = false
    private var lastStep: Int64 = -1000
    private var interval: Int64 = 0
    private var fastSteps = 0
    private var steps = 0
    private var launch: Int64 = -1000
    private var lightSince: Int64 = -1
    private var lightMin = Float.greatestFiniteMagnitude
    private var jumpStarted: Int64 = 0
    private var trackingLift = false
    private var jumpUntil: Int64 = 0
    private var movingFrom: Int64 = 0
    private var movingUntil: Int64 = 0
    private var cadence = 0
    private var sprint = false
    private var sprintUntil: Int64 = 0
    private var nextJump: Int64 = 0
    private var awaitingLanding = false

    public init(options: ActiveOptions) {
        self.options = options
    }

    public func state(now: Int64) -> Movement {
        let moving = now >= movingFrom && now < movingUntil
        let pace: Int
        if moving {
            pace = cadence
        } else if now < gentleUntil {
            pace = gentlePace
        } else {
            pace = 0
        }
        return Movement(
            jumping: now < jumpUntil,
            running: moving && (sprint || now < sprintUntil),
            cadence: pace
        )
    }

    // Track smaller, slower oscillations separately. They can supply a
    // direction, but never count toward the two fast strides that engage B.
    private func gentleStep(now: Int64, magnitude: Float) {
        guard options.detectRun && options.stepSensitivity > 5 else { return }
        // Even an under-threshold hop has a low-force phase. Don't join
        // the push and rebound into a walk if it never became a jump.
        if options.jump != .off && magnitude < 7.5 && now >= gentleUntil && now - lastGentle <= 350 {
            clearGentlePair(now: now)
        }
        if now < gentleBlockedUntil { return }
        if pendingGentle && magnitude >= (pendingQuick ? 18 : 13) {
            pendingGentle = false
        }
        let limit: Float = 12.7 - 0.55 * Float(options.stepSensitivity - 5)
        // Wait for a return to neutral before starting movement.
        if pendingGentle {
            if now - lastGentle > 260 {
                pendingGentle = false
            } else if magnitude <= 10.4 && now - launch > 190 {
                gentleUntil = lastGentle + max(Int64(options.momentum), 60000 / Int64(gentlePace) + 155)
                pendingGentle = false
            }
        }
        if filtered < 9.5 {
            gentleArmed = true
        }
        let gap = now - lastGentle
        guard gentleArmed && filtered >= limit && gap >= 350 else { return }
        gentleArmed = false
        lastGentle = now
        if gap > 1000 { return }
        gentlePace = Int(60000.0 / Double(gap) + 0.5)
        pendingQuick = false
        pendingGentle = now >= gentleUntil && options.jump != .off
        if !pendingGentle {
            gentleUntil = now + max(Int64(options.momentum), gap + 155)
        }
    }

    private func clearGentlePair(now: Int64) {
        gentleArmed = false
        pendingGentle = false
        lastGentle = now - 1100
        gentleBlockedUntil = now + 320
    }

    private func step(now: Int64, magnitude: Float, jumpThreshold: Float) {
        let possibleJump = options.jump != .off && magnitude >= jumpThreshold
        let gap = now - lastStep
        lastStep = now
        let moving = now >= movingFrom && now < movingUntil
        let landing = moving && (awaitingLanding || now < jumpUntil)
        awaitingLanding = false
        if landing {
            // Keep the pre-jump pace until the next complete stride.
            steps = 3
        } else {
            let consistent = Float(abs(gap - interval)) <= Float(interval) * 0.35
            if !(265...1000).contains(gap) {
                steps = 1
            } else if steps >= 3 {
                steps = 3 // A slower stride can arrive just after momentum expired.
            } else if steps >= 2 && !consistent {
                steps = 2
            } else {
                steps += 1
            }
            // Smooth small timing differences but react immediately to deliberate pace changes.
            interval = (steps >= 3 && consistent) ? (interval + gap) / 2 : gap
        }
        // One short interval can be a bounce or takeoff. Require two fast
        // intervals before switching from walking to holding the run button.
        if !landing {
            fastSteps = (steps >= 2 && gap * Int64(options.threshold) <= 60000) ? min(2, fastSteps + 1) : 0
        }
        if !options.detectRun || now < settleUntil { return }
        // Start walking on a quick pair once the push has eased. Still
        // require two fast intervals to engage the run button.
        if steps < 3 {
            if steps == 2 && gap <= 440 && !moving && options.stepSensitivity > 5 &&
                now - gap >= gentleBlockedUntil &&
                (settleUntil == 0 || now - gap >= settleUntil + 200) &&
                magnitude < 18 {
                gentlePace = Int(60000.0 / Double(gap) + 0.5)
                lastGentle = now
                pendingQuick = true
                pendingGentle = true
            }
            return
        }
        cadence = Int(60000.0 / Double(interval) + 0.5)
        // A lower exit threshold prevents repeated presses when hovering at the cutoff.
        // A forceful push can look like the third stride. Hold only a new
        // start briefly while the jump detector checks for unloading.
        if !moving {
            movingFrom = (possibleJump && magnitude >= 18 && now >= gentleUntil) ? now + 200 : now
        }
        let wasRunning = moving && sprint
        let cutoff = options.threshold - (wasRunning ? 8 : 0)
        if options.run != .none {
            switch options.runMode {
            case .auto:
                sprint = landing ? wasRunning : (cadence >= cutoff && (wasRunning || fastSteps >= 2))
            case .always:
                sprint = true
            case .manual:
                sprint = false
            }
        } else {
            sprint = false
        }
        // A late takeoff can look like a slower step. Allow time for unloading
        // to confirm the jump before dropping B, even with high jump sensitivity.
        sprintUntil = (possibleJump && wasRunning && !sprint) ? now + 240 : 0
        // Allow a slightly late stride without releasing direction between steps.
        let grace: Int64 = options.stepSensitivity > 5 ? 165 : 80
        let timeout = max(Int64(options.momentum), interval + grace)
        movingUntil = max(movingUntil, now + timeout)
    }

    @discardableResult
    public func sample(now: Int64, magnitude: Float) -> Movement {
        if !options.enabled || !magnitude.isFinite || now <= last {
            return state(now: max(0, max(now, last)))
        }
        if first < 0 || now - last > 250 {
            first = now
            filtered = magnitude
            lastStep = now - 1000
            launch = lastStep
            steps = 0
            fastSteps = 0
            gentleArmed = false
            lastGentle = now - 1500
            gentleUntil = 0
            pendingGentle = false
            gentleBlockedUntil = 0
            settleUntil = 0
            armed = false
            lightSince = -1
            movingFrom = 0
            movingUntil = 0
            sprintUntil = 0
            jumpUntil = 0
            trackingLift = false
            nextJump = 0
            awaitingLanding = false
        }
        let dt = now - last
        last = now
        takeoff.add(now: now, dt: dt, magnitude: magnitude)
        filtered += (magnitude - filtered) * (Float(dt) / (Float(dt) + 18.0))
        if trackingLift {
            // A single sideways jolt should not cut a sustained jump short.
            let elapsed = now - jumpStarted
            if magnitude < 8 {
                heavySince = -1
            } else if heavySince < 0 {
                heavySince = now
            }
            if now >= jumpUntil || elapsed >= 180 || (heavySince >= 0 && now - heavySince >= 30) {
                trackingLift = false
            } else if heavySince < 0 && elapsed >= 75 {
                holdJump(duration: elapsed >= 125 ? 700 : 300)
                if elapsed >= 125 {
                    trackingLift = false
                }
            }
        }
        if now - first < 300 {
            return state(now: now)
        }

        let jumpThreshold: Float = 19.5 - 0.65 * Float(options.jumpSensitivity)
        // A takeoff and landing must not form a gentle pair. Strong steps
        // can rebuild a rhythm from scratch, but an impact cannot extend
        // an existing run or start movement during the landing window.
        if now >= settleUntil {
            gentleStep(now: now, magnitude: magnitude)
        }
        if filtered < 10.2 {
            armed = true
        }
        // A quieter footfall can maintain a rhythm once established.
        let maintaining = now >= movingFrom && now < movingUntil && options.stepSensitivity > 5
        let stepLimit: Float = 14.2 - 0.30 * Float(options.stepSensitivity) - (maintaining ? 0.65 : 0)
        if armed && filtered >= stepLimit && now - lastStep >= 265 {
            armed = false
            if now >= settleUntil || now >= movingUntil {
                step(now: now, magnitude: magnitude, jumpThreshold: jumpThreshold)
            }
        }
        if now < nextJump {
            return state(now: now)
        }
        // Look for takeoff on the raw signal: filtering short dips a second
        // time used to delay or suppress jumps, especially during a run.
        if now >= jumpUntil + 40 && options.jump != .off &&
            (filtered >= jumpThreshold || magnitude >= jumpThreshold + 1.5) {
            launch = now
            lightSince = -1
        }
        let lightLimit: Float = 4.5 + 0.23 * Float(options.jumpSensitivity)
        if now - launch <= 190 && magnitude < lightLimit {
            if lightSince < 0 {
                lightSince = now
                lightMin = magnitude
            }
            lightMin = min(lightMin, magnitude)
            // Running can briefly unload the phone on every stride. Require
            // sustained lift, or a deeper dip, before interrupting that rhythm.
            let inStride = now < movingUntil || now < gentleUntil || (steps >= 2 && now - lastStep <= 200)
            let minLift: Int64
            if !inStride || (lightMin < 3.5 && options.jumpSensitivity == 10) {
                minLift = 15
            } else if lightMin < 3.5 {
                minLift = 35
            } else {
                minLift = 75
            }
            if now - lightSince >= minLift && lightMin < lightLimit - 1.0 {
                // Never pair a takeoff with its landing or the next jump.
                // Retain only an established pace and its release deadline.
                if now < movingFrom {
                    movingUntil = 0
                }
                awaitingLanding = now < movingUntil
                armed = false
                clearGentlePair(now: now)
                steps = 0
                fastSteps = 0
                lastStep = now - 1100
                settleUntil = now + 400
                jumpStarted = now
                jumpScore = takeoff.score(now: now)
                let personal = profile?.hold(score: jumpScore)
                // Use takeoff immediately for strong pushes. For comparable
                // takeoffs, sustained flight can still lengthen a single press.
                let duration: Int64
                switch options.hold {
                case .short:
                    duration = 100
                case .high:
                    duration = 700
                case .motion:
                    duration = personal ?? (jumpScore >= 1.25 ? 700 : 100)
                }
                trackingLift = options.hold == .motion && personal == nil &&
                    duration == 100 && jumpScore >= 0.6
                heavySince = -1
                holdJump(duration: duration)
                launch = now - 1000
                lightSince = -1
            }
        } else {
            lightSince = -1
        }
        return state(now: now)
    }

    private func holdJump(duration: Int64) {
        jumpUntil = jumpStarted + duration
        nextJump = jumpStarted + 270
        if gentleUntil > jumpStarted {
            gentleUntil = max(gentleUntil, max(jumpStarted + Int64(options.momentum) + 140, jumpUntil + 100))
        }
        if movingUntil > jumpStarted {
            if jumpStarted < sprintUntil {
                sprint = true
            }
            movingUntil = max(movingUntil, max(jumpStarted + Int64(options.momentum) + 140, jumpUntil + 100))
        }
    }
}
