import Foundation

/// Owns the lifecycle, frame loop, input forwarding, and save-safe teardown of a single running
/// libretro core session. Faithful Swift port of Android's `Session.kt`.
public final class EmulatorSession: @unchecked Sendable {
    private struct Snapshot: Sendable {
        let state: Data
        let ram: Data?
    }

    public let core: LibretroCore
    public let files: GameFiles

    private let gate = CoreGate()
    private let emuQueue = DispatchQueue(label: "dev.bitcaster.emulator", qos: .userInteractive)
    private let stateLock = NSLock()

    private var latest: Snapshot?
    private var _ready = false
    private var _isRunning = false
    private var frameTimer: DispatchSourceTimer?

    public var ready: Bool {
        stateLock.lock()
        defer { stateLock.unlock() }
        return _ready
    }

    public var isRunning: Bool {
        stateLock.lock()
        defer { stateLock.unlock() }
        return _isRunning
    }

    public var fps: Double { core.fps }
    public var sampleRate: Double { core.sampleRate }
    public var aspectRatio: Float { core.aspectRatio }

    public var onVideoFrame: ((VideoFrame) -> Void)? {
        get { core.onVideoFrame }
        set { core.onVideoFrame = newValue }
    }

    public var onRawVideoFrame: ((_ width: Int, _ height: Int, _ bytesPerRow: Int, _ data: UnsafeRawBufferPointer) -> Void)? {
        get { core.onRawVideoFrame }
        set { core.onRawVideoFrame = newValue }
    }

    public var onAudioSamples: ((UnsafeBufferPointer<Int16>) -> Void)? {
        get { core.onAudioSamples }
        set { core.onAudioSamples = newValue }
    }

    public var onRumble: ((_ weak: Float, _ strong: Float) -> Void)? {
        get { core.onRumble }
        set { core.onRumble = newValue }
    }

    public init(core: LibretroCore, files: GameFiles) {
        self.core = core
        self.files = files
    }

    /// Convenience initializer that opens the appropriate libretro core for `files.game` and loads the ROM.
    public convenience init(
        files: GameFiles,
        systemDirectory: URL? = nil,
        coreLibraryURL: URL? = nil,
        bundle: Bundle = .main
    ) throws {
        guard let console = Console.forFile(files.game) else {
            throw LibretroCoreError.loadGameFailed("Unsupported ROM extension: \(files.game.lastPathComponent)")
        }
        let core = try LibretroCore(
            console: console,
            coreLibraryURL: coreLibraryURL,
            systemDirectory: systemDirectory,
            saveDirectory: files.root,
            bundle: bundle
        )
        do {
            try core.loadGame(at: files.game)
        } catch {
            core.unload()
            throw error
        }
        self.init(core: core, files: files)
    }

    deinit {
        destroy()
    }

    // MARK: - Input

    public func setJoypad(_ buttons: JoypadButtons) {
        core.setJoypad(buttons)
    }

    // MARK: - Playback loop

    /// Starts or pauses the 60fps emulation frame timer.
    public func setRunning(_ play: Bool) {
        stateLock.lock()
        if play == _isRunning {
            stateLock.unlock()
            return
        }
        _isRunning = play
        if play {
            let intervalSeconds = 1.0 / max(core.fps, 30.0)
            let intervalNanos = Int(intervalSeconds * 1_000_000_000.0)
            let timer = DispatchSource.makeTimerSource(flags: .strict, queue: emuQueue)
            timer.schedule(
                deadline: .now(),
                repeating: .nanoseconds(intervalNanos),
                leeway: .milliseconds(2)
            )
            timer.setEventHandler { [weak self] in
                guard let self else { return }
                self.gate.use {
                    _ = self.core.stepFrame(captureFrame: false)
                }
            }
            frameTimer = timer
            stateLock.unlock()
            timer.resume()
        } else {
            let timer = frameTimer
            frameTimer = nil
            stateLock.unlock()
            timer?.cancel()
        }
    }

    public func resume() {
        setRunning(true)
    }

    public func pause() {
        setRunning(false)
    }

    /// Deterministically steps a single frame on the emulator queue and returns the rendered BGRA8888 frame.
    @discardableResult
    public func stepFrame() async -> VideoFrame? {
        await onCore {
            self.core.stepFrame(captureFrame: true)
        } ?? nil
    }

    /// Deterministically steps `count` frames on the emulator queue and returns the last rendered BGRA8888 frame.
    @discardableResult
    public func stepFrames(_ count: Int) async -> VideoFrame? {
        guard count > 0 else { return nil }
        return await onCore {
            var last: VideoFrame?
            for i in 0..<count {
                let capture = (i == count - 1)
                if let frame = self.core.stepFrame(captureFrame: capture) {
                    last = frame
                }
            }
            return last ?? self.core.latestVideoFrame()
        } ?? nil
    }

    // MARK: - Session lifecycle & saves

    /// Restores battery SRAM (if present) and either `handoff` (deleting it after restore) or `auto`
    /// when `continueGame` is true, then marks the session ready and captures an initial snapshot.
    @discardableResult
    public func start(continueGame: Bool) async -> Bool {
        if let sramData = await readFileOnIO(files.sram), !sramData.isEmpty {
            _ = await onCore {
                _ = self.core.unserializeSRAM(sramData)
            }
        }

        let fm = FileManager.default
        let source: URL?
        if fm.fileExists(atPath: files.handoff.path) {
            source = files.handoff
        } else if continueGame {
            source = files.auto
        } else {
            source = nil
        }

        let ok: Bool
        if let source {
            ok = await restore(from: source)
        } else {
            ok = true
        }

        if ok && source == files.handoff {
            await runOnIO {
                try? FileManager.default.removeItem(at: self.files.handoff)
            }
        }

        setReady(true)
        await refresh()
        return ok
    }

    public func refresh() async {
        guard ready else { return }
        _ = await onCore {
            _ = self.capture()
        }
    }

    @discardableResult
    public func restore(from file: URL) async -> Bool {
        guard let data = await readFileOnIO(file), !data.isEmpty else {
            return false
        }
        return await onCore {
            let ok = self.core.unserializeState(data)
            if ok {
                _ = self.capture()
            }
            return ok
        } == true
    }

    @discardableResult
    public func reset() async -> Bool {
        await onCore {
            self.core.reset()
            _ = self.capture()
            return true
        } == true
    }

    /// Captures and atomically persists state (+ SRAM) to `slot`.
    /// When `allowFallback` is true, falls back to the last captured snapshot if the core is already unavailable.
    @discardableResult
    public func save(to slot: URL, allowFallback: Bool = false) async -> Bool {
        guard ready else { return false }
        let captured = await onCore { self.capture() } ?? nil
        guard let snapshot = captured ?? (allowFallback ? latestSnapshot() : nil) else {
            return false
        }
        return await runOnIO {
            self.persist(snapshot, to: slot)
        }
    }

    /// Schedules an autosave that cannot be lost even if `destroy()` races before the emulator queue runs.
    public func backgroundSave() {
        guard ready else { return }
        gate.requestSave()
        emuQueue.async { [weak self] in
            guard let self else { return }
            self.gate.save {
                if let snapshot = self.capture() ?? self.latestSnapshot() {
                    self.autosave(snapshot)
                }
            }
        }
    }

    /// Stops playback, ensures any pending background save is persisted, and unloads the native core.
    public func destroy() {
        setRunning(false)
        gate.close(
            unsaved: {
                if let snapshot = self.latestSnapshot() {
                    self.autosave(snapshot)
                }
            },
            teardown: {
                self.core.unload()
            }
        )
    }

    /// Waits for any queued background save I/O on `GamesStore.sharedIOQueue` to finish.
    public func flushPendingSaves() async {
        await runOnIO { () -> Void in }
    }

    // MARK: - Internal helpers

    private func setReady(_ value: Bool) {
        stateLock.lock()
        _ready = value
        stateLock.unlock()
    }

    private func latestSnapshot() -> Snapshot? {
        stateLock.lock()
        defer { stateLock.unlock() }
        return latest
    }

    private func setLatestSnapshot(_ snapshot: Snapshot) {
        stateLock.lock()
        latest = snapshot
        stateLock.unlock()
    }

    private func capture() -> Snapshot? {
        guard let state = core.serializeState(), !state.isEmpty else {
            return nil
        }
        let ram = core.serializeSRAM().flatMap { $0.isEmpty ? nil : $0 }
        let snapshot = Snapshot(state: state, ram: ram)
        setLatestSnapshot(snapshot)
        return snapshot
    }

    private func persist(_ snapshot: Snapshot, to slot: URL) -> Bool {
        do {
            try replaceBytes(snapshot.state, at: slot)
            if let ram = snapshot.ram {
                try replaceBytes(ram, at: files.sram)
            }
            return true
        } catch {
            return false
        }
    }

    private func autosave(_ snapshot: Snapshot) {
        let autoURL = files.auto
        GamesStore.sharedIOQueue.async { [files] in
            do {
                try replaceBytes(snapshot.state, at: autoURL)
                if let ram = snapshot.ram {
                    try replaceBytes(ram, at: files.sram)
                }
            } catch {
                // Best-effort background autosave; atomic replaceBytes leaves any prior save intact.
            }
        }
    }

    private func onCore<T: Sendable>(_ block: @escaping @Sendable () -> T) async -> T? {
        await withCheckedContinuation { continuation in
            emuQueue.async { [weak self] in
                guard let self else {
                    continuation.resume(returning: nil)
                    return
                }
                let result = self.gate.use(block)
                continuation.resume(returning: result)
            }
        }
    }

    private func runOnIO<T: Sendable>(_ block: @escaping @Sendable () -> T) async -> T {
        await withCheckedContinuation { continuation in
            GamesStore.sharedIOQueue.async {
                continuation.resume(returning: block())
            }
        }
    }

    private func readFileOnIO(_ url: URL) async -> Data? {
        await runOnIO {
            try? Data(contentsOf: url)
        }
    }
}
