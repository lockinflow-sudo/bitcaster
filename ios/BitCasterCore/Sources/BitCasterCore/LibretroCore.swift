import CLibretro
import Foundation

/// Bitmask matching `RETRO_DEVICE_ID_JOYPAD_*` button positions.
public struct JoypadButtons: OptionSet, Sendable, Hashable {
    public let rawValue: UInt16

    public init(rawValue: UInt16) {
        self.rawValue = rawValue
    }

    public static let b      = JoypadButtons(rawValue: 1 << 0)
    public static let y      = JoypadButtons(rawValue: 1 << 1)
    public static let select = JoypadButtons(rawValue: 1 << 2)
    public static let start  = JoypadButtons(rawValue: 1 << 3)
    public static let up     = JoypadButtons(rawValue: 1 << 4)
    public static let down   = JoypadButtons(rawValue: 1 << 5)
    public static let left   = JoypadButtons(rawValue: 1 << 6)
    public static let right  = JoypadButtons(rawValue: 1 << 7)
    public static let a      = JoypadButtons(rawValue: 1 << 8)
    public static let x      = JoypadButtons(rawValue: 1 << 9)
    public static let l      = JoypadButtons(rawValue: 1 << 10)
    public static let r      = JoypadButtons(rawValue: 1 << 11)
}

/// Tightly packed BGRA8888 video frame delivered by a libretro core.
public struct VideoFrame: Sendable, Equatable {
    public let width: Int
    public let height: Int
    public let bytesPerRow: Int
    public let bgraData: Data

    public init(width: Int, height: Int, bytesPerRow: Int, bgraData: Data) {
        self.width = width
        self.height = height
        self.bytesPerRow = bytesPerRow
        self.bgraData = bgraData
    }
}

public enum LibretroCoreError: Error, LocalizedError, Sendable {
    case coreNotFound(Console, searchedPaths: [String])
    case openFailed(String)
    case loadGameFailed(String)
    case notLoaded

    public var errorDescription: String? {
        switch self {
        case let .coreNotFound(console, searched):
            return "Could not find libretro core for \(console.label). Searched: \(searched.joined(separator: ", "))"
        case let .openFailed(reason):
            return "Failed to open libretro core: \(reason)"
        case let .loadGameFailed(reason):
            return "Failed to load ROM: \(reason)"
        case .notLoaded:
            return "Libretro core is not loaded."
        }
    }
}

private func bcRumbleBridgeCallback(weak: Float, strong: Float, userData: UnsafeMutableRawPointer?) {
    guard let userData else { return }
    let core = Unmanaged<LibretroCore>.fromOpaque(userData).takeUnretainedValue()
    core.handleRumble(weak: weak, strong: strong)
}

/// Swift wrapper around a single libretro core instance (`bc_core_t`).
/// Callers must serialize core mutations (e.g., via `EmulatorSession`'s serial queue and `CoreGate`).
public final class LibretroCore: @unchecked Sendable {
    public let console: Console

    private var handle: OpaquePointer?
    private var gameLoaded = false
    private let callbackLock = NSLock()
    private var _onVideoFrame: ((VideoFrame) -> Void)?
    private var _onRawVideoFrame: ((_ width: Int, _ height: Int, _ bytesPerRow: Int, _ data: UnsafeRawBufferPointer) -> Void)?
    private var _onAudioSamples: ((UnsafeBufferPointer<Int16>) -> Void)?
    private var _onRumble: ((_ weak: Float, _ strong: Float) -> Void)?

    /// Called after each frame when a new video frame is produced (copy-backed `VideoFrame`).
    public var onVideoFrame: ((VideoFrame) -> Void)? {
        get { callbackLock.lock(); defer { callbackLock.unlock() }; return _onVideoFrame }
        set { callbackLock.lock(); defer { callbackLock.unlock() }; _onVideoFrame = newValue }
    }

    /// Optional zero-copy video callback receiving a temporary BGRA8888 buffer pointer valid during the callback.
    public var onRawVideoFrame: ((_ width: Int, _ height: Int, _ bytesPerRow: Int, _ data: UnsafeRawBufferPointer) -> Void)? {
        get { callbackLock.lock(); defer { callbackLock.unlock() }; return _onRawVideoFrame }
        set { callbackLock.lock(); defer { callbackLock.unlock() }; _onRawVideoFrame = newValue }
    }

    /// Called after each frame with interleaved stereo `Int16` audio samples (valid during the callback).
    public var onAudioSamples: ((UnsafeBufferPointer<Int16>) -> Void)? {
        get { callbackLock.lock(); defer { callbackLock.unlock() }; return _onAudioSamples }
        set { callbackLock.lock(); defer { callbackLock.unlock() }; _onAudioSamples = newValue }
    }

    /// Called when the core reports rumble changes (weak, strong in `0...1`).
    public var onRumble: ((_ weak: Float, _ strong: Float) -> Void)? {
        get { callbackLock.lock(); defer { callbackLock.unlock() }; return _onRumble }
        set { callbackLock.lock(); defer { callbackLock.unlock() }; _onRumble = newValue }
    }

    public var fps: Double {
        guard let handle else { return 60.0 }
        return bc_core_fps(handle)
    }

    public var sampleRate: Double {
        guard let handle else { return 44_100.0 }
        return bc_core_sample_rate(handle)
    }

    public var aspectRatio: Float {
        guard let handle else { return console.aspect }
        return bc_core_aspect_ratio(handle)
    }

    public var libraryName: String {
        guard let handle, let cstr = bc_core_library_name(handle) else { return "" }
        return String(cString: cstr)
    }

    public var libraryVersion: String {
        guard let handle, let cstr = bc_core_library_version(handle) else { return "" }
        return String(cString: cstr)
    }

    public var isLoaded: Bool {
        handle != nil && gameLoaded
    }

    /// Locates the compiled core library for a console across explicit path, env var, app bundle, and dev tree.
    public static func findCoreLibrary(
        for console: Console,
        explicitPath: URL? = nil,
        bundle: Bundle = .main
    ) -> URL? {
        let candidates = candidateCorePaths(for: console, explicitPath: explicitPath, bundle: bundle)
        let fm = FileManager.default
        return candidates.first { fm.fileExists(atPath: $0.path) }
    }

    public static func candidateCorePaths(
        for console: Console,
        explicitPath: URL? = nil,
        bundle: Bundle = .main
    ) -> [URL] {
        var candidates: [URL] = []
        if let explicitPath {
            candidates.append(explicitPath)
        }

        let coreName = console.coreName
        let dylibNames = [
            "lib\(coreName)_libretro.dylib",
            "\(coreName)_libretro.dylib",
        ]
        let frameworkName: String = switch console {
        case .nes: "FCEUmmCore"
        case .gameBoy: "GambatteCore"
        }

        if let envDir = ProcessInfo.processInfo.environment["BITCASTER_CORES_DIR"], !envDir.isEmpty {
            let base = URL(fileURLWithPath: envDir, isDirectory: true)
            for name in dylibNames {
                candidates.append(base.appendingPathComponent(name))
            }
            candidates.append(base.appendingPathComponent("\(frameworkName).framework/\(frameworkName)"))
        }

        if let fwDir = bundle.privateFrameworksURL {
            candidates.append(fwDir.appendingPathComponent("\(frameworkName).framework/\(frameworkName)"))
            for name in dylibNames {
                candidates.append(fwDir.appendingPathComponent(name))
            }
        }

        if let plugInsDir = bundle.builtInPlugInsURL {
            candidates.append(plugInsDir.appendingPathComponent("\(frameworkName).framework/\(frameworkName)"))
            for name in dylibNames {
                candidates.append(plugInsDir.appendingPathComponent(name))
            }
        }

        if let resDir = bundle.resourceURL {
            for name in dylibNames {
                candidates.append(resDir.appendingPathComponent("Cores/macos/\(name)"))
                candidates.append(resDir.appendingPathComponent(name))
            }
        }

        // Source-relative lookup for host / simulator dev and tests.
        let sourceURL = URL(fileURLWithPath: #filePath)
        let iosRoot = sourceURL
            .deletingLastPathComponent() // BitCasterCore
            .deletingLastPathComponent() // Sources
            .deletingLastPathComponent() // BitCasterCore package
            .deletingLastPathComponent() // ios
        #if targetEnvironment(simulator)
        candidates.append(
            iosRoot.appendingPathComponent(
                "Frameworks/\(frameworkName).xcframework/ios-arm64_x86_64-simulator/\(frameworkName).framework/\(frameworkName)"
            )
        )
        #elseif os(macOS)
        for name in dylibNames {
            candidates.append(iosRoot.appendingPathComponent("Cores/macos/\(name)"))
        }

        let cwd = URL(fileURLWithPath: FileManager.default.currentDirectoryPath, isDirectory: true)
        for prefix in ["ios/Cores/macos", "Cores/macos", "../Cores/macos"] {
            for name in dylibNames {
                candidates.append(cwd.appendingPathComponent("\(prefix)/\(name)"))
            }
        }
        #endif

        return candidates
    }

    public init(
        console: Console,
        coreLibraryURL: URL? = nil,
        systemDirectory: URL? = nil,
        saveDirectory: URL? = nil,
        bundle: Bundle = .main
    ) throws {
        self.console = console

        let candidates = Self.candidateCorePaths(for: console, explicitPath: coreLibraryURL, bundle: bundle)
        let fm = FileManager.default
        guard let libraryURL = candidates.first(where: { fm.fileExists(atPath: $0.path) }) else {
            throw LibretroCoreError.coreNotFound(console, searchedPaths: candidates.map(\.path))
        }

        var errBuf = [CChar](repeating: 0, count: 512)
        let opened = bc_core_open_dylib(
            libraryURL.path,
            systemDirectory?.path,
            saveDirectory?.path,
            &errBuf,
            errBuf.count
        )
        guard let opened else {
            throw LibretroCoreError.openFailed(String(cString: errBuf))
        }

        self.handle = opened
        bc_core_set_rumble_callback(opened, bcRumbleBridgeCallback, Unmanaged.passUnretained(self).toOpaque())
    }

    public init(
        console: Console,
        staticSymbols: bc_core_symbols_t,
        systemDirectory: URL? = nil,
        saveDirectory: URL? = nil
    ) throws {
        self.console = console

        var syms = staticSymbols
        var errBuf = [CChar](repeating: 0, count: 512)
        let opened = bc_core_open_static(
            &syms,
            systemDirectory?.path,
            saveDirectory?.path,
            &errBuf,
            errBuf.count
        )
        guard let opened else {
            throw LibretroCoreError.openFailed(String(cString: errBuf))
        }

        self.handle = opened
        bc_core_set_rumble_callback(opened, bcRumbleBridgeCallback, Unmanaged.passUnretained(self).toOpaque())
    }

    deinit {
        unload()
    }

    internal func handleRumble(weak: Float, strong: Float) {
        onRumble?(weak, strong)
    }

    @discardableResult
    public func setVariable(_ key: String, value: String) -> Bool {
        guard let handle else { return false }
        return bc_core_set_variable(handle, key, value)
    }

    public func loadGame(at romURL: URL) throws {
        guard let handle else { throw LibretroCoreError.notLoaded }
        var errBuf = [CChar](repeating: 0, count: 512)
        let ok = bc_core_load_game_path(handle, romURL.path, &errBuf, errBuf.count)
        guard ok else {
            throw LibretroCoreError.loadGameFailed(String(cString: errBuf))
        }
        gameLoaded = true
    }

    public func loadGame(data: Data, virtualPath: String) throws {
        guard let handle else { throw LibretroCoreError.notLoaded }
        var errBuf = [CChar](repeating: 0, count: 512)
        let ok = data.withUnsafeBytes { rawBuf -> Bool in
            bc_core_load_game_data(handle, virtualPath, rawBuf.baseAddress, rawBuf.count, &errBuf, errBuf.count)
        }
        guard ok else {
            throw LibretroCoreError.loadGameFailed(String(cString: errBuf))
        }
        gameLoaded = true
    }

    public func setJoypad(_ buttons: JoypadButtons) {
        guard let handle else { return }
        bc_core_set_joypad(handle, buttons.rawValue)
    }

    /// Runs a single emulation frame, invokes video/audio callbacks, and optionally returns the BGRA8888 `VideoFrame`.
    @discardableResult
    public func stepFrame(captureFrame: Bool = true) -> VideoFrame? {
        guard let handle, gameLoaded else { return nil }

        bc_core_run(handle)

        callbackLock.lock()
        let audioCb = _onAudioSamples
        let rawVideoCb = _onRawVideoFrame
        let videoCb = _onVideoFrame
        callbackLock.unlock()

        let audioCount = bc_core_audio_sample_count(handle)
        if audioCount > 0, let audioPtr = bc_core_audio_samples(handle), let audioCb {
            audioCb(UnsafeBufferPointer(start: audioPtr, count: audioCount))
        }

        let width = Int(bc_core_video_width(handle))
        let height = Int(bc_core_video_height(handle))
        let bytesPerRow = bc_core_video_bytes_per_row(handle)
        let updated = bc_core_video_updated(handle)

        guard updated, width > 0, height > 0, bytesPerRow > 0, let videoPtr = bc_core_video_data(handle) else {
            return nil
        }

        let totalBytes = bytesPerRow * height
        if let rawVideoCb {
            rawVideoCb(width, height, bytesPerRow, UnsafeRawBufferPointer(start: videoPtr, count: totalBytes))
        }

        if captureFrame || videoCb != nil {
            let frame = VideoFrame(
                width: width,
                height: height,
                bytesPerRow: bytesPerRow,
                bgraData: Data(bytes: videoPtr, count: totalBytes)
            )
            videoCb?(frame)
            return captureFrame ? frame : nil
        }

        return nil
    }

    /// Returns a copy of the most recent rendered video frame, if available.
    public func latestVideoFrame() -> VideoFrame? {
        guard let handle, gameLoaded else { return nil }
        let width = Int(bc_core_video_width(handle))
        let height = Int(bc_core_video_height(handle))
        let bytesPerRow = bc_core_video_bytes_per_row(handle)
        guard width > 0, height > 0, bytesPerRow > 0, let videoPtr = bc_core_video_data(handle) else {
            return nil
        }
        return VideoFrame(
            width: width,
            height: height,
            bytesPerRow: bytesPerRow,
            bgraData: Data(bytes: videoPtr, count: bytesPerRow * height)
        )
    }

    /// Returns a copy of the interleaved stereo `Int16` samples produced during the most recent `stepFrame()`.
    public func latestAudioSamples() -> [Int16] {
        guard let handle, gameLoaded else { return [] }
        let count = bc_core_audio_sample_count(handle)
        guard count > 0, let ptr = bc_core_audio_samples(handle) else { return [] }
        return Array(UnsafeBufferPointer(start: ptr, count: count))
    }

    public func reset() {
        guard let handle, gameLoaded else { return }
        bc_core_reset(handle)
    }

    public func serializeState() -> Data? {
        guard let handle, gameLoaded else { return nil }
        let size = bc_core_serialize_size(handle)
        guard size > 0 else { return nil }
        var data = Data(count: size)
        let ok = data.withUnsafeMutableBytes { rawBuf -> Bool in
            guard let base = rawBuf.baseAddress else { return false }
            return bc_core_serialize(handle, base, size)
        }
        return ok ? data : nil
    }

    public func unserializeState(_ data: Data) -> Bool {
        guard let handle, gameLoaded, !data.isEmpty else { return false }
        return data.withUnsafeBytes { rawBuf -> Bool in
            guard let base = rawBuf.baseAddress else { return false }
            return bc_core_unserialize(handle, base, rawBuf.count)
        }
    }

    public func serializeSRAM() -> Data? {
        guard let handle, gameLoaded else { return nil }
        let size = bc_core_sram_size(handle)
        guard size > 0, let ptr = bc_core_sram_data(handle) else { return nil }
        return Data(bytes: ptr, count: size)
    }

    public func unserializeSRAM(_ data: Data) -> Bool {
        guard let handle, gameLoaded, !data.isEmpty else { return false }
        return data.withUnsafeBytes { rawBuf -> Bool in
            guard let base = rawBuf.baseAddress else { return false }
            return bc_core_set_sram(handle, base, rawBuf.count)
        }
    }

    public func unload() {
        guard let handle else { return }
        bc_core_set_rumble_callback(handle, nil, nil)
        bc_core_close(handle)
        self.handle = nil
        self.gameLoaded = false
    }
}
