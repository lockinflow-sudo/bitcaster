import BitCasterCore
import Testing

@Suite("Tilt")
struct TiltTests {
    private let enabled = TiltOptions(enabled: true)

    @Test func directionsFollowScreenRotation() {
        let expected = Angles.from(x: -3, y: 4, z: 8, rotation: 0)
        #expect(expected.right > 11 && expected.down > 11)
        #expect(Angles.from(x: 4, y: 3, z: 8, rotation: 1) == expected)
        #expect(Angles.from(x: 3, y: -4, z: 8, rotation: 2) == expected)
        #expect(Angles.from(x: -4, y: -3, z: 8, rotation: 3) == expected)
    }

    @Test func centerCompensatesForGripAndWrapsPitch() {
        #expect(
            Angles(right: 3, down: 30).relativeTo(Angles(right: 3, down: 45)) ==
                Angles(right: 0, down: -15)
        )
        #expect(
            Angles(right: 1, down: -179).relativeTo(Angles(right: 0, down: 179)) ==
                Angles(right: 1, down: 2)
        )
    }

    @Test func separatePressAndReleaseAnglesAllowStableDiagonals() {
        let pad = TiltPad()
        func check(_ x: Int, _ y: Int, _ dx: Int, _ dy: Int) {
            pad.update(offset: Angles(right: Float(x), down: Float(y)), options: enabled)
            #expect(pad.x == dx)
            #expect(pad.y == dy)
        }
        check(10, -10, 0, 0)
        check(11, -12, 1, -1)
        check(6, -9, 1, -1)
        check(5, -6, 0, -1)
        check(-20, 15, -1, 1)
        check(0, 0, 0, 0)
    }

    @Test func settingsChangeOutput() {
        let pad = TiltPad()
        let delta = Angles(right: 8, down: 18)

        var opt1 = enabled
        opt1.sensitivity = 10
        opt1.invertY = true
        pad.update(offset: delta, options: opt1)
        #expect(pad.x == 1)
        #expect(pad.y == -1)

        var opt2 = enabled
        opt2.horizontalOnly = true
        pad.update(offset: delta, options: opt2)
        #expect(pad.x == 1)
        #expect(pad.y == 0)

        var opt3 = enabled
        opt3.deadZone = 10
        opt3.horizontalOnly = true
        pad.update(offset: delta, options: opt3)
        #expect(pad.x == 0)
        #expect(pad.y == 0)

        pad.update(offset: Angles(right: 40, down: 20), options: TiltOptions())
        #expect(pad.x == 0)
        #expect(pad.y == 0)
    }

    @Test func accelerationSpikeIsDampedButSustainedTiltRegisters() {
        let filter = TiltFilter()
        _ = filter.sample(values: [0, 0, 10], time: 1, rotation: 0, accelerometer: true)
        let tilt: [Float] = [-4, 0, 9]
        #expect(filter.sample(values: tilt, time: 20_000_001, rotation: 0, accelerometer: true).right < Float(enabled.pressAngle))
        #expect(filter.sample(values: tilt, time: 120_000_001, rotation: 0, accelerometer: true).right > Float(enabled.pressAngle))
    }
}
