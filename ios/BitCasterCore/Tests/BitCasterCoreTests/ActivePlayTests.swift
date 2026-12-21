import BitCasterCore
import Testing

@Suite("Active Play, Jump Profile, Pace & Pace Profile")
struct ActivePlayTests {
    private let options = ActiveOptions(enabled: true)
    private let still = Movement()

    /// Replay a 50 Hz accelerometer trace with a stationary lead-in.
    private func trace(
        config: ActiveOptions? = nil,
        duration: Int = 2200,
        value: (Int) -> Float
    ) -> [Movement] {
        let detector = MovementDetector(options: config ?? options)
        return stride(from: 0, through: duration, by: 20).map { t in
            detector.sample(now: Int64(t), magnitude: t < 400 ? 9.81 : value(t - 400))
        }
    }

    // MARK: - ActivePlayTest.kt

    @Test func jumpIsOneShortPressEvenWithALanding() {
        var cfg = options
        cfg.hold = .short
        let states = trace(config: cfg) { t in
            if (0...80).contains(t) || (320...380).contains(t) { return 22 }
            if (100...300).contains(t) { return 1 }
            return 9.81
        }
        #expect(states.filter { $0.jumping }.count == 5)
        #expect(!states.contains { $0.running })
        #expect(states.last == still)
    }

    @Test func isolatedBumpsAndNoiseAreIgnored() {
        #expect(trace { ($0 == 400 || $0 == 700) ? 30 : 9 + Float($0 % 60) / 30 }.allSatisfy { $0 == still })
        #expect(trace { $0 < 200 ? 1 : 9.81 }.allSatisfy { $0 == still })
        #expect(trace { $0 < 600 ? 22 : 9.81 }.allSatisfy { $0 == still })
    }

    @Test func runStartsOnThirdRhythmicStepAndReleasesWithoutNewSamples() {
        let detector = MovementDetector(options: options)
        for time in stride(from: 0, through: 1400, by: 20) {
            let peak = time >= 400 && (time - 400) % 320 < 80
            let state = detector.sample(now: Int64(time), magnitude: peak ? 16 : 9.81)
            if time < 1040 { #expect(!state.running) }
            if time >= 1080 { #expect(state.running) }
            #expect(!state.jumping)
        }
        #expect(detector.state(now: 2200) == still)
    }

    @Test func irregularStepsAndSensorGapsDoNotAccumulate() {
        #expect(trace {
            ((0...60).contains($0) || (200...260).contains($0) || (760...820).contains($0)) ? 16 : 9.81
        }.allSatisfy { $0 == still })

        let d = MovementDetector(options: options)
        for t in stride(from: 0, through: 800, by: 20) {
            d.sample(now: Int64(t), magnitude: ((400...460).contains(t) || (720...780).contains(t)) ? 16 : 9.81)
        }
        d.sample(now: 1200, magnitude: 9.81)
        #expect(d.sample(now: 1240, magnitude: 20) == still)
    }

    @Test func sensitivitiesAndDisabledModes() {
        func jog(_ config: ActiveOptions) -> Bool {
            trace(config: config) { $0 % 320 < 100 ? 12.3 : 9.81 }.contains { $0.running }
        }
        #expect(!jog(options))
        var highStep = options
        highStep.stepSensitivity = 10
        #expect(jog(highStep))
        var noRun = highStep
        noRun.run = .none
        noRun.direction = .manual
        #expect(!jog(noRun))

        func jump(_ config: ActiveOptions) -> Bool {
            trace(config: config) { $0 < 100 ? 15 : 3 }.contains { $0.jumping }
        }
        #expect(!jump(options))
        var highJump = options
        highJump.jumpSensitivity = 10
        #expect(jump(highJump))
        var jumpOff = highJump
        jumpOff.jump = .off
        #expect(!jump(jumpOff))
        var disabled = highJump
        disabled.enabled = false
        #expect(!jump(disabled))
    }

    @Test func runningResumesAfterLandingWithoutAnotherThreeStepDelay() {
        let states = trace(duration: 3000) { t in
            if (960...1040).contains(t) { return 23 }
            if (1060...1260).contains(t) { return 1 }
            if (1640...1720).contains(t) || (1960...2040).contains(t) { return 16 }
            if t < 960 && t % 320 < 80 { return 16 }
            return 9.81
        }
        #expect(states[60...125].allSatisfy { $0.running })
        #expect(states.last == still)
    }

    @Test func jumpWhileRunningAndTouchOverride() throws {
        let states = trace(duration: 2500) { t in
            if (960...1040).contains(t) { return 23 }
            if (1060...1260).contains(t) { return 1 }
            if t < 960 && t % 320 < 80 { return 16 }
            return 9.81
        }
        let both = try #require(states.first(where: { $0.running && $0.jumping }))
        #expect(both.map(options: options) == ActiveInput(x: 1, y: 0, buttons: 3))
        var alt = options
        alt.jump = .up
        alt.direction = .left
        alt.run = .a
        #expect(both.map(options: alt) == ActiveInput(x: -1, y: -1, buttons: 1))
        let run = Movement(running: true).map(options: options)
        let touch = ActiveInput(x: -1, y: 1, buttons: 1)
        #expect(run.merge(touch: touch, touchingPad: true, tiltX: 0, tiltY: 0) == ActiveInput(x: -1, y: 1, buttons: 3))
        #expect(ActiveInput.idle.merge(touch: touch, touchingPad: true, tiltX: 1, tiltY: 0) == touch)
        #expect(run.merge(touch: .idle, touchingPad: false, tiltX: -1, tiltY: 0) == ActiveInput(x: -1, y: 0, buttons: 2))
        #expect(states.last == still)
    }

    @Test func shortAndHighStartTogetherAndMotionScalesOneContinuousPress() {
        func press(_ hold: JumpHold, _ air: Int) -> [Int] {
            var cfg = options
            cfg.hold = hold
            let states = trace(config: cfg) { t in
                if t < 100 { return 22 }
                if t < 100 + air { return 1 }
                return 9.81
            }
            let frames = states.indices.filter { states[$0].jumping }
            #expect(!frames.isEmpty, "No jump for \(hold), \(air) ms")
            #expect(frames.last! - frames.first! + 1 == frames.count)
            return frames
        }
        let short = press(.short, 240)
        let high = press(.high, 100)
        #expect(short.first == high.first)
        #expect(short.count == 5)
        #expect(high.count == 35)
        #expect(press(.motion, 100) == short)
        #expect(press(.motion, 140).count == 15)
        #expect(press(.motion, 240) == high)
    }

    @Test func briefRunningLiftsGiveSeparatePressesWithoutDroppingB() {
        var cfg = options
        cfg.jumpSensitivity = 10
        cfg.stepSensitivity = 8
        let detector = MovementDetector(options: cfg)
        var presses: [Int64] = []
        var held = false
        for t in stride(from: Int64(0), through: 2100, by: 20) {
            let force: Float
            if t < 400 {
                force = 9.81
            } else if t < 1360 {
                force = ((t - 400) % 320 < 60) ? 16 : 9.81
            } else {
                switch (t - 1360) % 380 {
                case 0: force = 14.5
                case 20: force = 10.1
                case 40: force = 5
                case 60: force = 3.2
                case 80: force = 3.6
                case 100: force = 5.5
                case 120: force = 22
                default: force = 9.81
                }
            }
            let state = detector.sample(now: t, magnitude: force)
            if t >= 1100 { #expect(state.running) }
            if state.jumping && !held { presses.append(t) }
            held = state.jumping
        }
        #expect(presses == [1420, 1800])
    }

    @Test func singleLowSampleDoesNotTurnAFootfallIntoAJump() {
        var cfg = options
        cfg.jumpSensitivity = 10
        let states = trace(config: cfg) { t in
            switch t % 320 {
            case 0, 20: return 24
            case 60: return 3
            default: return 9.81
            }
        }
        #expect(states.contains { $0.running })
        #expect(!states.contains { $0.jumping })
    }

    @Test func legacyConflictGivesFreshJumpWhileHoldingRunAndReleasesWithoutSamples() {
        var raw = options
        raw.run = .a
        raw.hold = .high
        let fixed = raw.distinctButtons()
        #expect(fixed.run == .b)

        var bJump = options
        bJump.jump = .b
        #expect(bJump.distinctButtons().run == .a)

        let detector = MovementDetector(options: fixed)
        var pressed: Int64 = 0
        for time in stride(from: Int64(0), through: 1800, by: 20) {
            let force: Float
            if time < 400 {
                force = 9.81
            } else if (1360...1440).contains(time) {
                force = 23
            } else if time > 1440 {
                force = 1
            } else if (time - 400) % 320 < 80 {
                force = 16
            } else {
                force = 9.81
            }
            let input = detector.sample(now: time, magnitude: force).map(options: fixed)
            if time == 1300 { #expect(input == ActiveInput(x: 1, y: 0, buttons: 2)) }
            if input.buttons == 3 {
                pressed = time
                break
            }
        }
        #expect(pressed > 0)
        #expect(detector.state(now: pressed + 699).map(options: fixed) == ActiveInput(x: 1, y: 0, buttons: 3))
        #expect(detector.state(now: pressed + 700).map(options: fixed) == ActiveInput(x: 1, y: 0, buttons: 2))
        #expect(detector.state(now: pressed + 800) == still)
    }

    // MARK: - JumpProfileTest.kt

    private func holdDuration(
        push: Float,
        air: Int,
        profile: JumpProfile? = nil,
        mode: JumpHold = .motion
    ) -> Int {
        let cfg = ActiveOptions(enabled: true, jumpSensitivity: 10, stepSensitivity: 8, hold: mode)
        let detector = MovementDetector(options: cfg)
        detector.profile = profile
        let frames = stride(from: 0, through: 1600, by: 20).filter { t in
            let force: Float
            if t < 400 {
                force = 9.81
            } else if t < 500 {
                force = push
            } else if t < 500 + air {
                force = 4
            } else {
                force = 9.81
            }
            return detector.sample(now: Int64(t), magnitude: force).jumping
        }.count
        return frames * 20
    }

    @Test func forcefulTakeoffSurvivesShortDipAndWeakLiftDoesNotMaxOut() {
        #expect(holdDuration(push: 25, air: 60) == 700)
        #expect(holdDuration(push: 15, air: 220) == 100)
    }

    @Test func personalCalibrationCanLearnEitherOrderingWithoutChangingFixedModes() throws {
        let normal = try #require(JumpProfile.learn(low1: 0.48, low2: 0.54, high1: 1.48, high2: 1.55))
        let reversed = try #require(JumpProfile.learn(low1: 1.48, low2: 1.55, high1: 0.48, high2: 0.54))
        #expect(holdDuration(push: 15, air: 220, profile: normal) == 100)
        #expect(holdDuration(push: 25, air: 60, profile: normal) == 700)
        #expect(holdDuration(push: 25, air: 220, profile: reversed) == 100)
        #expect(holdDuration(push: 15, air: 60, profile: reversed) == 700)
        #expect(holdDuration(push: 20, air: 60, profile: reversed) == 300)
        #expect(holdDuration(push: 15, air: 60, profile: reversed, mode: .short) == 100)
        #expect(holdDuration(push: 25, air: 220, profile: reversed, mode: .high) == 700)
    }

    @Test func overlappingSamplesAreRejected() {
        #expect(JumpProfile.learn(low1: 0.5, low2: 1.2, high1: 1.0, high2: 1.1) == nil)
        #expect(JumpProfile.learn(low1: 0.5, low2: 0.52, high1: 0.54, high2: 0.53) == nil)
    }

    @Test func gentleStepsMoveAfterTwoWithoutSprintOrDrift() {
        let cfg = ActiveOptions(enabled: true, jumpSensitivity: 10, stepSensitivity: 8)
        let d = MovementDetector(options: cfg)
        for t in stride(from: Int64(0), through: 4400, by: 20) {
            let force: Float
            if t < 400 || t >= 3400 {
                force = 9.81
            } else if (t - 400) % 600 < 100 {
                force = 8.5
            } else if (t - 400) % 600 < 200 {
                force = 11.6
            } else {
                force = 9.81
            }
            let state = d.sample(now: t, magnitude: force)
            if t < 1100 || t > 4000 { #expect(!state.moving) }
            if (1200...3400).contains(t) { #expect(state.map(options: cfg) == ActiveInput(x: 1)) }
            #expect(!(state.running || state.jumping))
        }
    }

    // MARK: - PaceProfileTest.kt

    private func strideTrace(period: Int, strength: Float = 14) -> StrideRecording {
        let recording = StrideRecording()
        for t in stride(from: 0, to: 6000, by: 20) {
            let mod = t % period
            let value: Float
            if (0...79).contains(mod) {
                value = 8
            } else if (80...159).contains(mod) {
                value = strength
            } else {
                value = 9.81
            }
            recording.add(time: Int64(t), magnitude: value)
        }
        return recording
    }

    @Test func learnAndReplayAllThreePaces() throws {
        let traces = [strideTrace(period: 600), strideTrace(period: 400), strideTrace(period: 300)]
        let rates = try traces.map { try #require($0.cadence()) }
        #expect(rates == [100, 150, 200])
        let pace = try #require(PaceProfile.learn(walk: rates[0], jog: rates[1], run: rates[2]))
        #expect(pace.threshold == 175)
        #expect(pace.momentum == 550)
        #expect([0, 100, 150, 200].map { pace.label(cadence: $0) } == ["Still", "Walk", "Jog", "Run"])
        let config = ActiveOptions(threshold: pace.threshold, momentum: pace.momentum)
        for i in traces.indices {
            #expect(traces[i].matches(options: config, target: rates[i], sprint: i == 2))
        }
    }

    @Test func selectSensitivityFromGameplayIncludingDisabledMappings() throws {
        let pace = PaceProfile(walk: 100, jog: 150, run: 200)
        let traces = [strideTrace(period: 600, strength: 11.5), strideTrace(period: 400), strideTrace(period: 300)]
        let config = ActiveOptions(direction: .manual, run: .none, stepSensitivity: 3)
        let picked = try #require(pace.sensitivity(recordings: traces, config: config))
        #expect(picked > 3)
        #expect(pace.sensitivity(recordings: Array(traces.reversed()), config: config) == nil)
        #expect(pace.sensitivity(recordings: Array(traces.prefix(2)), config: config) == nil)
    }

    @Test func softStepsNeedMoreSensitivity() {
        let walk = strideTrace(period: 600, strength: 11.5)
        #expect(walk.cadence() == 100)
        #expect(!walk.matches(options: ActiveOptions(stepSensitivity: 3), target: 100, sprint: false))
        #expect(walk.matches(options: ActiveOptions(stepSensitivity: 10), target: 100, sprint: false))
    }

    @Test func rejectNoiseAndInconsistentStrides() {
        #expect(strideTrace(period: 600, strength: 10.1).cadence() == nil)
        #expect(strideTrace(period: 2000).cadence() == nil)
        let uneven = StrideRecording()
        for t in stride(from: 0, to: 6000, by: 20) {
            let phase = t % 1200
            let val: Float = ((100...180).contains(phase) || (400...480).contains(phase)) ? 15 : 8
            uneven.add(time: Int64(t), magnitude: val)
        }
        #expect(uneven.cadence() == nil)
    }

    @Test func rejectOverlappingOrUnusablePaces() {
        #expect(PaceProfile.learn(walk: 130, jog: 120, run: 200) == nil)
        #expect(PaceProfile.learn(walk: 100, jog: 150, run: 160) == nil)
        #expect(PaceProfile.learn(walk: 0, jog: 0, run: 0) == nil)
        #expect(PaceProfile.learn(walk: 120, jog: 205, run: 225) == nil)
    }

    // MARK: - PaceTest.kt

    private final class Steps {
        let detector: MovementDetector
        var time: Int64 = 0
        private var peak: Int64 = 400

        init(_ options: ActiveOptions) {
            self.detector = MovementDetector(options: options)
        }

        @discardableResult
        func step(_ gap: Int64 = 0) -> Movement {
            peak += gap
            while time <= peak + 80 {
                detector.sample(now: time, magnitude: (peak..<(peak + 80)).contains(time) ? 16 : 9.81)
                time += 20
            }
            return detector.state(now: time)
        }

        @discardableResult
        func start(_ gap: Int64) -> Movement {
            step()
            step(gap)
            return step(gap)
        }
    }

    @Test func walkAccelerateAndSlowDown() {
        let trace = Steps(options)
        let walk = trace.start(600)
        #expect(walk.cadence == 100)
        #expect(walk.map(options: options) == ActiveInput(x: 1, y: 0, buttons: 0))
        #expect(!trace.step(320).running)
        let sprint = trace.step(320)
        #expect(sprint.running)
        #expect(sprint.map(options: options) == ActiveInput(x: 1, y: 0, buttons: 2))
        let slower = trace.step(560)
        #expect(slower.map(options: options) == ActiveInput(x: 1, y: 0, buttons: 0))
        #expect(slower.moving)
    }

    @Test func thresholdAndHysteresis() {
        var t150 = options
        t150.threshold = 150
        let trace = Steps(t150)
        #expect(trace.start(400).running)
        for _ in 0..<4 { #expect(trace.step(420).running) }
        #expect(!trace.step(500).running)
        for _ in 0..<4 { #expect(!trace.step(420).running) }
        #expect(!trace.step(360).running)
        #expect(trace.step(360).running)

        var t170 = options
        t170.threshold = 170
        #expect(!Steps(t170).start(400).running)
    }

    @Test func slowJogWithSecondaryPeaksDoesNotSprint() {
        var cfg = options
        cfg.stepSensitivity = 8
        let detector = MovementDetector(options: cfg)
        for t in stride(from: Int64(0), through: 3000, by: 20) {
            let phase = (t - 400) % 380
            let peak = t >= 400 && (phase == 0 || phase == 20 || phase == 200 || phase == 220)
            let state = detector.sample(now: t, magnitude: peak ? 15 : 9.81)
            #expect(!state.running)
            if t >= 1200 { #expect(state.moving) }
        }
    }

    @Test func timedReleaseAndTiltWalking() {
        var m850 = options
        m850.momentum = 850
        let trace = Steps(m850)
        trace.start(320)
        #expect(trace.detector.state(now: 1889).running)
        let stopped = trace.detector.state(now: 1890)
        #expect(stopped == Movement())
        #expect(stopped.map(options: options).merge(touch: .idle, touchingPad: false, tiltX: -1, tiltY: 0) == ActiveInput(x: -1))

        let slow = Steps(options)
        slow.start(800)
        #expect(slow.detector.state(now: 2800).moving)
        #expect(!slow.detector.state(now: 2900).moving)
    }

    @Test func manualAndAlwaysRunRespectTouchAndTilt() {
        var manual = options
        manual.runMode = .manual
        let pace = Steps(manual).start(300)
        #expect(!pace.running)
        let walk = pace.map(options: manual)
        #expect(walk.buttons == 0)
        let b = ActiveInput(buttons: 2)
        #expect(walk.merge(touch: b, touchingPad: false, tiltX: -1, tiltY: 0) == ActiveInput(x: -1, y: 0, buttons: 2))
        #expect(walk.merge(touch: .idle, touchingPad: false, tiltX: 0, tiltY: 0) == ActiveInput(x: 1))

        var always = options
        always.runMode = .always
        let idle = Movement().map(options: always)
        #expect(idle.merge(touch: .idle, touchingPad: false, tiltX: 0, tiltY: 0) == ActiveInput.idle)
        #expect(idle.merge(touch: .idle, touchingPad: false, tiltX: -1, tiltY: 0) == ActiveInput(x: -1, y: 0, buttons: 2))
        #expect(idle.merge(touch: ActiveInput(x: 1), touchingPad: true, tiltX: -1, tiltY: 0) == ActiveInput(x: 1, y: 0, buttons: 2))
        #expect(Steps(always).start(700).running)
    }

    @Test func lateTakeoffKeepsBButHeavyWalkingStillSlowsDown() {
        var cfg = options
        cfg.momentum = 700
        cfg.jumpSensitivity = 10
        let trace = Steps(cfg)
        #expect(trace.start(320).running)
        // Take off 560 ms after the previous step, slower than the sprint threshold.
        for t in stride(from: trace.time, through: 2000, by: 20) {
            let force: Float
            if t < 1600 {
                force = 9.81
            } else if t < 1700 {
                force = 24
            } else {
                force = 1
            }
            let state = trace.detector.sample(now: t, magnitude: force)
            #expect(state.running)
            if t >= 1820 { #expect(state.map(options: cfg).buttons == 3) }
        }
        let decelerate = Steps(cfg)
        decelerate.start(320)
        decelerate.step(560)
        #expect(!decelerate.detector.state(now: 1900).running)
        #expect(decelerate.detector.state(now: 1900).moving)
    }

    @Test func presetRestoresMappingsAndPreservesTuning() {
        let disabled = ActiveOptions(
            enabled: true,
            jump: .off,
            direction: .manual,
            run: .none,
            jumpSensitivity: 7,
            stepSensitivity: 8,
            threshold: 160,
            momentum: 600
        )
        let expected = ActiveOptions(
            enabled: true,
            jumpSensitivity: 7,
            stepSensitivity: 8,
            threshold: 160,
            momentum: 600
        )
        #expect(disabled.platformer() == expected)
        #expect(Steps(disabled).start(300).map(options: disabled) == ActiveInput.idle)
    }

    @Test func quickPairStartsWalkingBeforeThirdStepEngagesRun() {
        var cfg = options
        cfg.stepSensitivity = 8
        cfg.jumpSensitivity = 8
        let trace = Steps(cfg)
        #expect(!trace.step().moving)
        trace.step(320)
        for t in stride(from: trace.time, through: 980, by: 20) {
            let movement = trace.detector.sample(now: t, magnitude: 9.81)
            if t >= 980 { #expect(movement.moving) }
            #expect(!movement.running)
        }
        trace.time = 1000
        #expect(trace.step(320).running)
    }

    @Test func briefDipsDuringRunDoNotJumpButDeliberateLiftDoes() {
        var cfg = options
        cfg.stepSensitivity = 8
        cfg.jumpSensitivity = 8
        let trace = Steps(cfg)
        #expect(trace.start(320).running)
        for t in stride(from: trace.time, through: 2500, by: 20) {
            let phase = (t - 1040) % 320
            let force: Float
            if t >= 2400 {
                force = 4.5
            } else if phase < 60 {
                force = 16
            } else if (100...140).contains(phase) {
                force = 4.5
            } else {
                force = 9.81
            }
            let state = trace.detector.sample(now: t, magnitude: force)
            #expect(state.running)
            if t < 2400 { #expect(!state.jumping) }
            if t >= 2480 { #expect(state.jumping) }
        }
    }

    @Test func softerAndLateWalkingStepsKeepDirectionHeld() {
        var cfg = options
        cfg.stepSensitivity = 8
        let trace = Steps(cfg)
        trace.start(500)
        for t in stride(from: trace.time, through: 2420, by: 20) {
            let state = trace.detector.sample(now: t, magnitude: (2040...2120).contains(t) ? 11.7 : 9.81)
            #expect(state.moving, "Dropped direction at \(t)")
            #expect(!state.running)
        }
        #expect(!trace.detector.state(now: 3000).moving)
    }
}
