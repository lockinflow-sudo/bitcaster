import BitCasterCore
import Foundation
import Testing

@Suite("Feedback & Settings")
struct FeedbackTests {
    @Test func rumbleRequiresBothSwitchesAndHonorsIntensity() {
        let options = FeedbackOptions(rumble: true, intensity: 100)
        #expect(FeedbackOptions().strength(weak: 1, strong: 1) == 0)

        var noNative = options
        noNative.native = false
        #expect(noNative.strength(weak: 1, strong: 1) == 0)

        #expect(options.strength(weak: 0, strong: 0) == 0)
        #expect(options.strength(weak: 1, strong: 1) == 255)

        var half = options
        half.intensity = 50
        #expect(half.strength(weak: 0, strong: 1) == 128)

        #expect(options.strength(weak: 1, strong: 0) == 166)
        #expect(options.strength(weak: .nan, strong: 1) == 0)
    }

    @Test func briefRedFlashTriggersOnceWithCooldown() {
        let detector = FlashDetector()
        func frame(_ color: UInt32, _ ms: Int64) -> Bool {
            detector.sample(pixels: [UInt32](repeating: color, count: 24), now: ms)
        }

        #expect(!frame(0x303030, 0))
        #expect(!frame(0xff0000, 40))
        #expect(frame(0x303030, 80))
        #expect(!frame(0xffffff, 120))
        #expect(!frame(0x303030, 160))
        #expect(!frame(0xffffff, 900))
        #expect(frame(0x303030, 950))
    }

    @Test func ignoresSmallChangesAndSustainedSceneCuts() {
        let detector = FlashDetector()
        func frame(_ color: UInt32, _ ms: Int64) -> Bool {
            detector.sample(pixels: [UInt32](repeating: color, count: 24), now: ms)
        }

        #expect(!frame(0x303030, 0))
        #expect(!frame(0x404040, 50))
        #expect(!frame(0x303030, 100))
        #expect(!frame(0xffffff, 150))
        #expect(!frame(0xffffff, 350))
        #expect(!frame(0x303030, 400))
    }

    @Test func bgraFlashDetectionMatchesARGB() {
        let detector = FlashDetector()
        func bgraFrame(r: UInt8, g: UInt8, b: UInt8, ms: Int64) -> Bool {
            let width = 48
            let height = 36
            var data = Data(count: width * height * 4)
            data.withUnsafeMutableBytes { raw in
                let ptr = raw.baseAddress!.assumingMemoryBound(to: UInt8.self)
                for i in stride(from: 0, to: width * height * 4, by: 4) {
                    ptr[i] = b
                    ptr[i + 1] = g
                    ptr[i + 2] = r
                    ptr[i + 3] = 255
                }
            }
            return detector.sampleBGRA(data: data, width: width, height: height, bytesPerRow: width * 4, now: ms)
        }

        #expect(!bgraFrame(r: 0x30, g: 0x30, b: 0x30, ms: 0))
        #expect(!bgraFrame(r: 0xff, g: 0x00, b: 0x00, ms: 40))
        #expect(bgraFrame(r: 0x30, g: 0x30, b: 0x30, ms: 80))
    }

    @Test func settingsStorePersistenceAndCalibration() throws {
        let suiteName = "dev.bitcaster.test.\(UUID().uuidString)"
        let defaults = try #require(UserDefaults(suiteName: suiteName))
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let store = SettingsStore(defaults: defaults)
        store.isMuted = true
        store.selectedConsole = .gameBoy
        store.feedback = FeedbackOptions(rumble: true, intensity: 80, native: true, impacts: true, buttons: false)
        store.tilt = TiltOptions(enabled: true, sensitivity: 8, deadZone: 4, invertY: true, horizontalOnly: true, enhanced: false)
        store.saveNeutral(NeutralPosition(rotation: 1, angles: Angles(right: 2.5, down: 35.0)))
        store.saveCalibration(
            jumps: JumpProfile(low: 0.5, high: 1.5),
            strides: PaceProfile(walk: 100, jog: 150, run: 200),
            sensitivity: 7
        )

        let reloaded = SettingsStore(defaults: defaults)
        #expect(reloaded.isMuted)
        #expect(reloaded.selectedConsole == .gameBoy)
        #expect(reloaded.feedback.intensity == 80)
        #expect(reloaded.feedback.rumble)
        #expect(reloaded.tilt.enabled)
        #expect(reloaded.tilt.sensitivity == 8)
        #expect(reloaded.neutralPosition(for: 1) == Angles(right: 2.5, down: 35.0))
        #expect(reloaded.jumpProfile == JumpProfile(low: 0.5, high: 1.5))
        #expect(reloaded.paceProfile == PaceProfile(walk: 100, jog: 150, run: 200))
        #expect(reloaded.activePlay.threshold == 175)
        #expect(reloaded.activePlay.momentum == 550)
        #expect(reloaded.activePlay.stepSensitivity == 7)
    }
}
