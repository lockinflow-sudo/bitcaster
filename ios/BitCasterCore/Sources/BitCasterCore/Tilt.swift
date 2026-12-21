import Foundation

public struct Angles: Equatable, Hashable, Codable, Sendable {
    public var right: Float
    public var down: Float

    public init(right: Float, down: Float) {
        self.right = right
        self.down = down
    }

    public func relativeTo(_ center: Angles) -> Angles {
        let wrappedDown = (down - center.down + 540).truncatingRemainder(dividingBy: 360) - 180
        return Angles(right: right - center.right, down: wrappedDown)
    }

    /// Rotates acceleration opposing gravity into the screen's axes.
    public static func from(x: Float, y: Float, z: Float, rotation: Int) -> Angles {
        let across: Float
        let along: Float
        switch rotation {
        case 1:
            across = -y
            along = x
        case 2:
            across = -x
            along = -y
        case 3:
            across = y
            along = -x
        default:
            across = x
            along = y
        }
        return Angles(
            right: -atan2f(across, hypotf(along, z)) * 57.29578,
            down: atan2f(along, z) * 57.29578
        )
    }
}

public struct NeutralPosition: Equatable, Hashable, Codable, Sendable {
    public var rotation: Int
    public var angles: Angles

    public init(rotation: Int, angles: Angles) {
        self.rotation = rotation
        self.angles = angles
    }
}

public struct TiltOptions: Equatable, Hashable, Codable, Sendable {
    public var enabled: Bool
    public var sensitivity: Int
    public var deadZone: Int
    public var invertY: Bool
    public var horizontalOnly: Bool
    public var enhanced: Bool

    public var pressAngle: Int {
        deadZone + 12 - sensitivity
    }

    public init(
        enabled: Bool = false,
        sensitivity: Int = 6,
        deadZone: Int = 5,
        invertY: Bool = false,
        horizontalOnly: Bool = false,
        enhanced: Bool = true
    ) {
        self.enabled = enabled
        self.sensitivity = sensitivity
        self.deadZone = deadZone
        self.invertY = invertY
        self.horizontalOnly = horizontalOnly
        self.enhanced = enhanced
    }
}

public final class TiltFilter {
    private var last: Int64 = 0
    private var gx: Float = 0
    private var gy: Float = 0
    private var gz: Float = 0

    public init() {}

    public func sample(values: [Float], time: Int64, rotation: Int, accelerometer: Bool) -> Angles {
        precondition(values.count >= 3, "TiltFilter requires at least 3 axis values")
        return sample(x: values[0], y: values[1], z: values[2], time: time, rotation: rotation, accelerometer: accelerometer)
    }

    public func sample(x: Float, y: Float, z: Float, time: Int64, rotation: Int, accelerometer: Bool) -> Angles {
        let tau: Double = accelerometer ? 65_000_000.0 : 22_000_000.0
        let alpha: Float = last == 0 ? 1 : Float(1.0 - exp(-Double(time - last) / tau))
        last = time
        gx += alpha * (x - gx)
        gy += alpha * (y - gy)
        gz += alpha * (z - gz)
        return Angles.from(x: gx, y: gy, z: gz, rotation: rotation)
    }

    public func reset() {
        last = 0
        gx = 0
        gy = 0
        gz = 0
    }
}

public final class TiltPad {
    public private(set) var x: Int = 0
    public private(set) var y: Int = 0

    public init() {}

    public func update(offset: Angles, options: TiltOptions) {
        // Separate press and release thresholds prevent chatter near a boundary.
        func axis(_ angle: Float, _ held: Int) -> Int {
            if !options.enabled { return 0 }
            if angle >= Float(options.pressAngle) { return 1 }
            if angle <= Float(-options.pressAngle) { return -1 }
            if angle * Float(held) > Float(options.deadZone) { return held }
            return 0
        }

        x = axis(offset.right, x)
        y = options.horizontalOnly ? 0 : axis(options.invertY ? -offset.down : offset.down, y)
    }

    public func reset() {
        x = 0
        y = 0
    }
}
