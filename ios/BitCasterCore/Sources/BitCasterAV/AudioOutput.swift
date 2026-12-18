import AVFoundation
import Foundation
import os

/// Low-latency stereo audio output backed by `AVAudioEngine` and an `AVAudioSourceNode`.
///
/// Accepts interleaved stereo `Int16` samples from any libretro core (e.g., 44100 Hz, 48000 Hz,
/// or 32768 Hz for Gambatte) into a pre-allocated ~100 ms ring buffer. `AVAudioEngine`'s
/// `mainMixerNode` handles sample-rate conversion to the active hardware route automatically.
public final class AudioOutput: @unchecked Sendable {
    private final class StereoRingBuffer {
        private var lock = os_unfair_lock_s()
        private var storage: UnsafeMutablePointer<Int16>
        private var capacitySamples: Int // Always even (interleaved L, R)
        private var readIndex: Int = 0
        private var writeIndex: Int = 0
        private var countSamples: Int = 0
        private var muted: Bool = false

        init(capacityFrames: Int) {
            let frames = max(2048, capacityFrames)
            let samples = frames * 2
            self.capacitySamples = samples
            self.storage = .allocate(capacity: samples)
            self.storage.initialize(repeating: 0, count: samples)
        }

        deinit {
            storage.deinitialize(count: capacitySamples)
            storage.deallocate()
        }

        var isMuted: Bool {
            get {
                os_unfair_lock_lock(&lock)
                let value = muted
                os_unfair_lock_unlock(&lock)
                return value
            }
            set {
                os_unfair_lock_lock(&lock)
                muted = newValue
                os_unfair_lock_unlock(&lock)
            }
        }

        var bufferedFrameCount: Int {
            os_unfair_lock_lock(&lock)
            let frames = countSamples / 2
            os_unfair_lock_unlock(&lock)
            return frames
        }

        func resize(capacityFrames: Int) {
            let frames = max(2048, capacityFrames)
            let newCapacity = frames * 2
            let newStorage = UnsafeMutablePointer<Int16>.allocate(capacity: newCapacity)
            newStorage.initialize(repeating: 0, count: newCapacity)

            os_unfair_lock_lock(&lock)
            let oldStorage = storage
            let oldCapacity = capacitySamples
            storage = newStorage
            capacitySamples = newCapacity
            readIndex = 0
            writeIndex = 0
            countSamples = 0
            os_unfair_lock_unlock(&lock)

            oldStorage.deinitialize(count: oldCapacity)
            oldStorage.deallocate()
        }

        func clear() {
            os_unfair_lock_lock(&lock)
            readIndex = 0
            writeIndex = 0
            countSamples = 0
            os_unfair_lock_unlock(&lock)
        }

        /// Enqueues interleaved stereo `Int16` samples. Drops oldest frames if full to keep latency bounded.
        func write(_ samples: UnsafeBufferPointer<Int16>) {
            // Ensure an even number of samples (complete stereo frames).
            let incoming = samples.count & ~1
            guard incoming > 0, let base = samples.baseAddress else { return }

            os_unfair_lock_lock(&lock)
            let cap = capacitySamples

            var srcPtr = base
            var toWrite = incoming
            if toWrite >= cap {
                // Keep only the most recent `cap` samples.
                srcPtr = base.advanced(by: toWrite - cap)
                toWrite = cap
                readIndex = 0
                writeIndex = 0
                countSamples = 0
            } else {
                let overflow = (countSamples + toWrite) - cap
                if overflow > 0 {
                    // Advance read index by an even sample count to preserve L/R alignment.
                    let drop = (overflow + 1) & ~1
                    readIndex = (readIndex + drop) % cap
                    countSamples -= drop
                }
            }

            let firstChunk = min(toWrite, cap - writeIndex)
            storage.advanced(by: writeIndex).update(from: srcPtr, count: firstChunk)
            let secondChunk = toWrite - firstChunk
            if secondChunk > 0 {
                storage.update(from: srcPtr.advanced(by: firstChunk), count: secondChunk)
            }
            writeIndex = (writeIndex + toWrite) % cap
            countSamples += toWrite
            os_unfair_lock_unlock(&lock)
        }

        /// Real-time audio render callback: reads `frameCount` stereo frames directly into CoreAudio buffers.
        /// Performs zero heap allocations.
        @inline(__always)
        func render(frameCount: Int, audioBufferList: UnsafeMutablePointer<AudioBufferList>) {
            let abl = UnsafeMutableAudioBufferListPointer(audioBufferList)
            guard !abl.isEmpty else { return }

            os_unfair_lock_lock(&lock)
            let isMutedNow = muted
            let availableFrames = countSamples / 2
            let framesToRead = min(frameCount, availableFrames)
            let scale: Float = 1.0 / 32768.0

            if isMutedNow || framesToRead == 0 {
                // Consume buffered audio while muted so latency doesn't build up.
                if isMutedNow && framesToRead > 0 {
                    let consume = framesToRead * 2
                    readIndex = (readIndex + consume) % capacitySamples
                    countSamples -= consume
                }
                os_unfair_lock_unlock(&lock)
                for buffer in abl {
                    if let data = buffer.mData {
                        memset(data, 0, Int(buffer.mDataByteSize))
                    }
                }
                return
            }

            if abl.count >= 2,
               let leftPtr = abl[0].mData?.assumingMemoryBound(to: Float.self),
               let rightPtr = abl[1].mData?.assumingMemoryBound(to: Float.self)
            {
                // Non-interleaved stereo Float32 (standard AVAudioSourceNode format).
                let cap = capacitySamples
                var idx = readIndex
                for frame in 0..<framesToRead {
                    leftPtr[frame] = Float(storage[idx]) * scale
                    rightPtr[frame] = Float(storage[idx + 1]) * scale
                    idx += 2
                    if idx >= cap { idx = 0 }
                }
                readIndex = idx
                countSamples -= framesToRead * 2
                os_unfair_lock_unlock(&lock)

                if framesToRead < frameCount {
                    let remaining = frameCount - framesToRead
                    memset(leftPtr.advanced(by: framesToRead), 0, remaining * MemoryLayout<Float>.size)
                    memset(rightPtr.advanced(by: framesToRead), 0, remaining * MemoryLayout<Float>.size)
                }
            } else if abl.count == 1,
                      let outPtr = abl[0].mData?.assumingMemoryBound(to: Float.self)
            {
                let channels = max(1, Int(abl[0].mNumberChannels))
                let cap = capacitySamples
                var idx = readIndex
                if channels >= 2 {
                    for frame in 0..<framesToRead {
                        let l = Float(storage[idx]) * scale
                        let r = Float(storage[idx + 1]) * scale
                        let baseOut = frame * channels
                        outPtr[baseOut] = l
                        outPtr[baseOut + 1] = r
                        idx += 2
                        if idx >= cap { idx = 0 }
                    }
                } else {
                    for frame in 0..<framesToRead {
                        let l = Float(storage[idx]) * scale
                        let r = Float(storage[idx + 1]) * scale
                        outPtr[frame] = (l + r) * 0.5
                        idx += 2
                        if idx >= cap { idx = 0 }
                    }
                }
                readIndex = idx
                countSamples -= framesToRead * 2
                os_unfair_lock_unlock(&lock)

                if framesToRead < frameCount {
                    let start = framesToRead * channels
                    let remaining = (frameCount - framesToRead) * channels
                    memset(outPtr.advanced(by: start), 0, remaining * MemoryLayout<Float>.size)
                }
            } else {
                os_unfair_lock_unlock(&lock)
            }
        }
    }

    private let stateLock = NSLock()
    private let ringBuffer: StereoRingBuffer
    private var engine: AVAudioEngine?
    private var sourceNode: AVAudioSourceNode?
    private var configuredSampleRate: Double
    private var wantRunning: Bool = false
    private var engineRunning: Bool = false

    #if os(iOS)
    private var interruptionObserver: NSObjectProtocol?
    private var routeChangeObserver: NSObjectProtocol?
    #endif

    public init(sampleRate: Double = 44_100) {
        let validRate = Self.sanitizedSampleRate(sampleRate)
        self.configuredSampleRate = validRate
        self.ringBuffer = StereoRingBuffer(capacityFrames: Self.ringCapacityFrames(for: validRate))
        #if os(iOS)
        registerAudioSessionNotifications()
        #endif
    }

    deinit {
        #if os(iOS)
        if let observer = interruptionObserver {
            NotificationCenter.default.removeObserver(observer)
        }
        if let observer = routeChangeObserver {
            NotificationCenter.default.removeObserver(observer)
        }
        #endif
        stop()
    }

    /// Mutes audio output immediately without tearing down the audio graph.
    public var isMuted: Bool {
        get { ringBuffer.isMuted }
        set { ringBuffer.isMuted = newValue }
    }

    /// Current configured input sample rate in Hz.
    public var sampleRate: Double {
        stateLock.lock()
        defer { stateLock.unlock() }
        return configuredSampleRate
    }

    /// Whether the underlying `AVAudioEngine` is currently running.
    public var isRunning: Bool {
        stateLock.lock()
        defer { stateLock.unlock() }
        return engineRunning
    }

    /// Number of stereo frames currently queued in the ring buffer.
    public var bufferedFrames: Int {
        ringBuffer.bufferedFrameCount
    }

    /// Configures or reconfigures the audio graph for the core's output sample rate
    /// (for example 44100 Hz, 48000 Hz, or 32768 Hz for Gambatte).
    public func configure(sampleRate: Double) {
        let validRate = Self.sanitizedSampleRate(sampleRate)

        stateLock.lock()
        defer { stateLock.unlock() }

        if engine != nil && abs(validRate - configuredSampleRate) < 1.0 {
            return
        }

        let shouldRestart = wantRunning
        teardownGraphLocked()
        configuredSampleRate = validRate
        ringBuffer.resize(capacityFrames: Self.ringCapacityFrames(for: validRate))

        if shouldRestart {
            buildAndStartGraphLocked()
        }
    }

    /// Appends interleaved stereo `Int16` samples into the ring buffer.
    public func enqueue(samples: UnsafeBufferPointer<Int16>) {
        ringBuffer.write(samples)
    }

    /// Appends interleaved stereo `Int16` samples from a Swift array.
    public func enqueue(samples: [Int16]) {
        samples.withUnsafeBufferPointer { buffer in
            ringBuffer.write(buffer)
        }
    }

    /// Starts (or resumes) audio playback.
    public func start() {
        stateLock.lock()
        defer { stateLock.unlock() }
        wantRunning = true
        if engineRunning, let engine, engine.isRunning {
            return
        }
        buildAndStartGraphLocked()
    }

    /// Pauses audio playback while keeping the audio graph configured for quick resume.
    public func pause() {
        stateLock.lock()
        defer { stateLock.unlock() }
        wantRunning = false
        engine?.pause()
        engineRunning = false
    }

    /// Stops audio playback, tears down the audio engine, and clears queued samples.
    public func stop() {
        stateLock.lock()
        defer { stateLock.unlock() }
        wantRunning = false
        teardownGraphLocked()
        ringBuffer.clear()
    }

    /// Drops any buffered audio samples without stopping playback.
    public func flush() {
        ringBuffer.clear()
    }

    // MARK: - Private Audio Graph Management

    private static func sanitizedSampleRate(_ rate: Double) -> Double {
        guard rate.isFinite, rate >= 8_000, rate <= 192_000 else {
            return 44_100
        }
        return rate
    }

    private static func ringCapacityFrames(for sampleRate: Double) -> Int {
        // ~100 ms buffer absorbs jitter while keeping audio latency tight.
        return max(2048, Int((sampleRate * 0.10).rounded(.up)))
    }

    private func buildAndStartGraphLocked() {
        #if os(iOS)
        configureAudioSession()
        #endif

        if engine == nil || sourceNode == nil {
            guard let format = AVAudioFormat(
                standardFormatWithSampleRate: configuredSampleRate,
                channels: 2
            ) else {
                return
            }

            let newEngine = AVAudioEngine()
            let buffer = ringBuffer
            let node = AVAudioSourceNode(format: format) { _, _, frameCount, audioBufferList -> OSStatus in
                buffer.render(frameCount: Int(frameCount), audioBufferList: audioBufferList)
                return noErr
            }

            newEngine.attach(node)
            newEngine.connect(node, to: newEngine.mainMixerNode, format: format)
            newEngine.prepare()

            self.engine = newEngine
            self.sourceNode = node
        }

        guard let engine else { return }
        do {
            try engine.start()
            engineRunning = true
        } catch {
            engineRunning = false
        }
    }

    private func teardownGraphLocked() {
        if let engine {
            engine.stop()
            if let sourceNode {
                engine.detach(sourceNode)
            }
        }
        sourceNode = nil
        engine = nil
        engineRunning = false
    }

    #if os(iOS)
    private func configureAudioSession() {
        let session = AVAudioSession.sharedInstance()
        do {
            try session.setCategory(.playback, mode: .default, options: [])
            try session.setPreferredIOBufferDuration(0.005)
            try session.setActive(true)
        } catch {
            // Audio session configuration can fail temporarily during phone calls;
            // interruption/route observers will retry when the session resumes.
        }
    }

    private func registerAudioSessionNotifications() {
        let center = NotificationCenter.default
        interruptionObserver = center.addObserver(
            forName: AVAudioSession.interruptionNotification,
            object: AVAudioSession.sharedInstance(),
            queue: nil
        ) { [weak self] notification in
            self?.handleInterruption(notification)
        }

        routeChangeObserver = center.addObserver(
            forName: AVAudioSession.routeChangeNotification,
            object: AVAudioSession.sharedInstance(),
            queue: nil
        ) { [weak self] notification in
            self?.handleRouteChange(notification)
        }
    }

    private func handleInterruption(_ notification: Notification) {
        guard let userInfo = notification.userInfo,
              let rawType = userInfo[AVAudioSessionInterruptionTypeKey] as? UInt,
              let type = AVAudioSession.InterruptionType(rawValue: rawType)
        else { return }

        stateLock.lock()
        defer { stateLock.unlock() }

        switch type {
        case .began:
            engine?.pause()
            engineRunning = false
        case .ended:
            let rawOptions = userInfo[AVAudioSessionInterruptionOptionKey] as? UInt ?? 0
            let options = AVAudioSession.InterruptionOptions(rawValue: rawOptions)
            if wantRunning && options.contains(.shouldResume) {
                buildAndStartGraphLocked()
            }
        @unknown default:
            break
        }
    }

    private func handleRouteChange(_ notification: Notification) {
        guard let userInfo = notification.userInfo,
              let rawReason = userInfo[AVAudioSessionRouteChangeReasonKey] as? UInt,
              let reason = AVAudioSession.RouteChangeReason(rawValue: rawReason)
        else { return }

        stateLock.lock()
        defer { stateLock.unlock() }

        switch reason {
        case .newDeviceAvailable, .oldDeviceUnavailable, .categoryChange, .override, .routeConfigurationChange:
            guard wantRunning else { return }
            if let engine, !engine.isRunning {
                teardownGraphLocked()
                buildAndStartGraphLocked()
            }
        default:
            break
        }
    }
    #endif
}
