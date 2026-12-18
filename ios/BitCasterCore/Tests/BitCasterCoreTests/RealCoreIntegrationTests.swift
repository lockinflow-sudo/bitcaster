import BitCasterCore
import Compression
import Foundation
import Testing

@Suite("Real Core Integration", .serialized)
struct RealCoreIntegrationTests {
    private final class AudioAccumulator: @unchecked Sendable {
        private let lock = NSLock()
        private var sampleCount = 0
        private var nonZeroSampleCount = 0

        func record(_ samples: UnsafeBufferPointer<Int16>) {
            var nonZero = 0
            for sample in samples where sample != 0 {
                nonZero += 1
            }
            lock.lock()
            sampleCount += samples.count
            nonZeroSampleCount += nonZero
            lock.unlock()
        }

        func reset() {
            lock.lock()
            sampleCount = 0
            nonZeroSampleCount = 0
            lock.unlock()
        }

        var totals: (total: Int, nonZero: Int) {
            lock.lock()
            defer { lock.unlock() }
            return (sampleCount, nonZeroSampleCount)
        }
    }

    // MARK: - Helpers

    private static func repoRootURL() -> URL {
        // #filePath -> <repo>/ios/BitCasterCore/Tests/BitCasterCoreTests/RealCoreIntegrationTests.swift
        var url = URL(fileURLWithPath: #filePath)
        for _ in 0..<5 {
            url.deleteLastPathComponent()
        }
        return url
    }

    private static func demoROMURL(named filename: String) -> URL {
        repoRootURL()
            .appendingPathComponent("demo", isDirectory: true)
            .appendingPathComponent(filename)
    }

    private func makeTempDirectory(prefix: String) throws -> URL {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("\(prefix)-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    private func makeZipArchive(containing fileURL: URL, in directory: URL, archiveName: String) throws -> URL {
        let zipURL = directory.appendingPathComponent(archiveName)
        let payload = try Data(contentsOf: fileURL)
        let entryName = Data(fileURL.lastPathComponent.utf8)

        // Raw DEFLATE via Apple Compression (works on both macOS and iOS Simulator).
        let dstCapacity = max(payload.count + 1024, 4096)
        var compressed = Data(count: dstCapacity)
        let compressedSize: Int = payload.withUnsafeBytes { srcRaw in
            compressed.withUnsafeMutableBytes { dstRaw in
                guard let srcPtr = srcRaw.baseAddress?.assumingMemoryBound(to: UInt8.self),
                      let dstPtr = dstRaw.baseAddress?.assumingMemoryBound(to: UInt8.self)
                else { return 0 }
                return compression_encode_buffer(dstPtr, dstCapacity, srcPtr, payload.count, nil, COMPRESSION_ZLIB)
            }
        }
        let method: UInt16
        let body: Data
        if compressedSize > 0 && compressedSize < payload.count {
            method = 8 // DEFLATE
            body = compressed.prefix(compressedSize)
        } else {
            method = 0 // STORED
            body = payload
        }

        // Standard IEEE CRC-32
        var crc: UInt32 = 0xFFFF_FFFF
        for byte in payload {
            crc ^= UInt32(byte)
            for _ in 0..<8 {
                crc = (crc & 1) != 0 ? (crc >> 1) ^ 0xEDB8_8320 : (crc >> 1)
            }
        }
        crc ^= 0xFFFF_FFFF

        func appendU16(_ out: inout Data, _ v: UInt16) {
            var le = v.littleEndian
            withUnsafeBytes(of: &le) { out.append(contentsOf: $0) }
        }
        func appendU32(_ out: inout Data, _ v: UInt32) {
            var le = v.littleEndian
            withUnsafeBytes(of: &le) { out.append(contentsOf: $0) }
        }

        var zip = Data()
        // Local file header
        appendU32(&zip, 0x0403_4B50)
        appendU16(&zip, 20)
        appendU16(&zip, 0)
        appendU16(&zip, method)
        appendU16(&zip, 0)
        appendU16(&zip, 0)
        appendU32(&zip, crc)
        appendU32(&zip, UInt32(body.count))
        appendU32(&zip, UInt32(payload.count))
        appendU16(&zip, UInt16(entryName.count))
        appendU16(&zip, 0)
        zip.append(entryName)
        zip.append(body)

        let centralOffset = UInt32(zip.count)
        // Central directory header
        appendU32(&zip, 0x0201_4B50)
        appendU16(&zip, 20)
        appendU16(&zip, 20)
        appendU16(&zip, 0)
        appendU16(&zip, method)
        appendU16(&zip, 0)
        appendU16(&zip, 0)
        appendU32(&zip, crc)
        appendU32(&zip, UInt32(body.count))
        appendU32(&zip, UInt32(payload.count))
        appendU16(&zip, UInt16(entryName.count))
        appendU16(&zip, 0)
        appendU16(&zip, 0)
        appendU16(&zip, 0)
        appendU16(&zip, 0)
        appendU32(&zip, 0)
        appendU32(&zip, 0)
        zip.append(entryName)

        let centralSize = UInt32(zip.count) - centralOffset
        // End of central directory
        appendU32(&zip, 0x0605_4B50)
        appendU16(&zip, 0)
        appendU16(&zip, 0)
        appendU16(&zip, 1)
        appendU16(&zip, 1)
        appendU32(&zip, centralSize)
        appendU32(&zip, centralOffset)
        appendU16(&zip, 0)

        try zip.write(to: zipURL)
        #expect(FileManager.default.fileExists(atPath: zipURL.path))
        return zipURL
    }

    private func analyzeBGRAFrame(_ frame: VideoFrame) -> (nonBlackPixels: Int, distinctColors: Int) {
        var nonBlack = 0
        var colors = Set<UInt32>()
        colors.reserveCapacity(64)

        frame.bgraData.withUnsafeBytes { raw in
            let bytes = raw.bindMemory(to: UInt8.self)
            for y in 0..<frame.height {
                let rowStart = y * frame.bytesPerRow
                for x in 0..<frame.width {
                    let i = rowStart + x * 4
                    let b = bytes[i]
                    let g = bytes[i + 1]
                    let r = bytes[i + 2]
                    if r != 0 || g != 0 || b != 0 {
                        nonBlack += 1
                    }
                    let rgb = (UInt32(r) << 16) | (UInt32(g) << 8) | UInt32(b)
                    colors.insert(rgb)
                }
            }
        }
        return (nonBlack, colors.count)
    }

    // MARK: - 1. GameImport tests with real Robot Hop ROMs (direct & ZIP)

    @Test func importRobotHopNESDirectlyAndFromZip() throws {
        let romURL = Self.demoROMURL(named: "Robot Hop.nes")
        #expect(FileManager.default.fileExists(atPath: romURL.path))
        let expectedData = try Data(contentsOf: romURL)

        let root = try makeTempDirectory(prefix: "bitcaster-import-nes")
        defer { try? FileManager.default.removeItem(at: root) }

        // Direct import
        let directLib = root.appendingPathComponent("direct", isDirectory: true)
        try FileManager.default.createDirectory(at: directLib, withIntermediateDirectories: true)
        let directImported = try GameImport(library: directLib).add(fileURL: romURL)
        #expect(directImported.count == 1)
        #expect(Console.forFile(directImported[0]) == .nes)
        #expect(try Data(contentsOf: directImported[0]) == expectedData)

        // ZIP import (real DEFLATE archive)
        let zipURL = try makeZipArchive(containing: romURL, in: root, archiveName: "robot-hop-nes.zip")
        let zipLib = root.appendingPathComponent("from-zip", isDirectory: true)
        try FileManager.default.createDirectory(at: zipLib, withIntermediateDirectories: true)
        let zipImported = try GameImport(library: zipLib).add(fileURL: zipURL)
        #expect(zipImported.count == 1)
        #expect(Console.forFile(zipImported[0]) == .nes)
        #expect(try Data(contentsOf: zipImported[0]) == expectedData)
    }

    @Test func importRobotHopGBCDirectlyAndFromZip() throws {
        let romURL = Self.demoROMURL(named: "Robot Hop.gbc")
        #expect(FileManager.default.fileExists(atPath: romURL.path))
        let expectedData = try Data(contentsOf: romURL)

        let root = try makeTempDirectory(prefix: "bitcaster-import-gbc")
        defer { try? FileManager.default.removeItem(at: root) }

        let directLib = root.appendingPathComponent("direct", isDirectory: true)
        try FileManager.default.createDirectory(at: directLib, withIntermediateDirectories: true)
        let directImported = try GameImport(library: directLib).add(fileURL: romURL)
        #expect(directImported.count == 1)
        #expect(Console.forFile(directImported[0]) == .gameBoy)
        #expect(try Data(contentsOf: directImported[0]) == expectedData)

        let zipURL = try makeZipArchive(containing: romURL, in: root, archiveName: "robot-hop-gbc.zip")
        let zipLib = root.appendingPathComponent("from-zip", isDirectory: true)
        try FileManager.default.createDirectory(at: zipLib, withIntermediateDirectories: true)
        let zipImported = try GameImport(library: zipLib).add(fileURL: zipURL)
        #expect(zipImported.count == 1)
        #expect(Console.forFile(zipImported[0]) == .gameBoy)
        #expect(try Data(contentsOf: zipImported[0]) == expectedData)
    }

    // MARK: - 2. Real FCEUmm core E2E (Robot Hop.nes)

    @Test(
        "NES real core boot, video, audio, input, save and resume",
        .enabled(
            if: LibretroCore.findCoreLibrary(for: .nes) != nil,
            "Run ios/scripts/build-cores.sh --macos to build FCEUmm before running real-core tests."
        )
    )
    func nesRealCoreBootVideoAudioInputSaveAndResume() async throws {
        let coreURL = try #require(LibretroCore.findCoreLibrary(for: .nes))
        let romURL = Self.demoROMURL(named: "Robot Hop.nes")
        #expect(FileManager.default.fileExists(atPath: romURL.path))

        let baseDir = try makeTempDirectory(prefix: "bitcaster-e2e-nes")
        defer { try? FileManager.default.removeItem(at: baseDir) }

        let store = GamesStore(baseDir: baseDir)
        let imported = try store.importFile(at: romURL)
        #expect(imported.count == 1)
        let files = store.files(for: imported[0])

        let audio = AudioAccumulator()

        // Session 1: Boot, step 90 frames, verify video & audio, send input, save state & SRAM, destroy.
        do {
            let session = try EmulatorSession(
                files: files,
                systemDirectory: store.systemDir,
                coreLibraryURL: coreURL
            )
            defer { session.destroy() }

            session.onAudioSamples = { samples in
                audio.record(samples)
            }

            let started = await session.start(continueGame: false)
            #expect(started)
            #expect(session.ready)
            #expect(session.sampleRate > 0)

            let initialFrame = try #require(
                await session.stepFrames(90),
                "Expected BGRA8 video frame after 90 NES frames"
            )
            #expect(initialFrame.width == 256)
            #expect(initialFrame.height == 240)
            #expect(initialFrame.bytesPerRow == 256 * 4)
            #expect(initialFrame.bgraData.count == 256 * 240 * 4)

            let initialStats = analyzeBGRAFrame(initialFrame)
            #expect(initialStats.nonBlackPixels > 0, "NES framebuffer should not be solid black")
            #expect(initialStats.distinctColors > 1, "NES framebuffer should contain multiple colors")

            let audioTotals = audio.totals
            #expect(audioTotals.total > 0, "FCEUmm should emit stereo audio samples")
            #expect(audioTotals.total % 2 == 0, "Audio samples should be stereo pairs")

            // Send Start / Right / A inputs over additional frames and confirm the game responds.
            session.setJoypad([.start, .right, .a])
            let afterInputA = try #require(await session.stepFrames(20))
            session.setJoypad([.right, .a])
            let afterInputB = try #require(await session.stepFrames(20))
            session.setJoypad([])
            _ = await session.stepFrames(5)

            #expect(
                afterInputA.bgraData != initialFrame.bgraData || afterInputB.bgraData != initialFrame.bgraData,
                "NES framebuffer should change in response to Start/Right/A inputs"
            )

            // Save both quick and auto slots (+ SRAM if exposed by the core).
            let savedQuick = await session.save(to: files.quick)
            let savedAuto = await session.save(to: files.auto)
            #expect(savedQuick, "Quick slot save should succeed")
            #expect(savedAuto, "Auto slot save should succeed")

            let quickData = try Data(contentsOf: files.quick)
            let autoData = try Data(contentsOf: files.auto)
            #expect(!quickData.isEmpty)
            #expect(!autoData.isEmpty)

            // Exercise backgroundSave + destroy + flushPendingSaves.
            session.backgroundSave()
            session.destroy()
            await session.flushPendingSaves()

            #expect(FileManager.default.fileExists(atPath: files.auto.path))
            let flushedAutoData = try Data(contentsOf: files.auto)
            #expect(!flushedAutoData.isEmpty)
        }

        // Session 2: Fresh EmulatorSession restoring from auto save with continueGame: true.
        audio.reset()
        do {
            let resumedSession = try EmulatorSession(
                files: files,
                systemDirectory: store.systemDir,
                coreLibraryURL: coreURL
            )
            defer { resumedSession.destroy() }

            resumedSession.onAudioSamples = { samples in
                audio.record(samples)
            }

            let resumed = await resumedSession.start(continueGame: true)
            #expect(resumed, "Fresh session should restore auto save cleanly")
            #expect(resumedSession.ready)

            let resumedFrame = try #require(await resumedSession.stepFrames(30))
            #expect(resumedFrame.width == 256)
            #expect(resumedFrame.height == 240)
            let stats = analyzeBGRAFrame(resumedFrame)
            #expect(stats.nonBlackPixels > 0)
            #expect(audio.totals.total > 0)

            // Also verify quick-slot restore works cleanly.
            let quickRestored = await resumedSession.restore(from: files.quick)
            #expect(quickRestored, "Quick slot restore should succeed")
            let postQuickFrame = try #require(await resumedSession.stepFrames(15))
            #expect(postQuickFrame.width == 256)
            #expect(postQuickFrame.height == 240)

            resumedSession.destroy()
        }
    }

    // MARK: - 3. Real Gambatte core E2E (Robot Hop.gbc)

    @Test(
        "GBC real core boot, video, audio, input, save and resume",
        .enabled(
            if: LibretroCore.findCoreLibrary(for: .gameBoy) != nil,
            "Run ios/scripts/build-cores.sh --macos to build Gambatte before running real-core tests."
        )
    )
    func gbcRealCoreBootVideoAudioInputSaveAndResume() async throws {
        let coreURL = try #require(LibretroCore.findCoreLibrary(for: .gameBoy))
        let romURL = Self.demoROMURL(named: "Robot Hop.gbc")
        #expect(FileManager.default.fileExists(atPath: romURL.path))

        let baseDir = try makeTempDirectory(prefix: "bitcaster-e2e-gbc")
        defer { try? FileManager.default.removeItem(at: baseDir) }

        let store = GamesStore(baseDir: baseDir)
        let imported = try store.importFile(at: romURL)
        #expect(imported.count == 1)
        let files = store.files(for: imported[0])

        let audio = AudioAccumulator()

        // Session 1: Boot, step 90 frames, verify 160x144 BGRA8 video & audio, input response, save & destroy.
        do {
            let session = try EmulatorSession(
                files: files,
                systemDirectory: store.systemDir,
                coreLibraryURL: coreURL
            )
            defer { session.destroy() }

            session.onAudioSamples = { samples in
                audio.record(samples)
            }

            let started = await session.start(continueGame: false)
            #expect(started)
            #expect(session.ready)
            #expect(session.sampleRate > 0)

            let initialFrame = try #require(
                await session.stepFrames(90),
                "Expected BGRA8 video frame after 90 GBC frames"
            )
            #expect(initialFrame.width == 160)
            #expect(initialFrame.height == 144)
            #expect(initialFrame.bytesPerRow == 160 * 4)
            #expect(initialFrame.bgraData.count == 160 * 144 * 4)

            let initialStats = analyzeBGRAFrame(initialFrame)
            #expect(initialStats.nonBlackPixels > 0, "GBC framebuffer should not be solid black")
            #expect(initialStats.distinctColors > 1, "GBC framebuffer should contain multiple colors")

            let audioTotals = audio.totals
            #expect(audioTotals.total > 0, "Gambatte should emit stereo audio samples")
            #expect(audioTotals.total % 2 == 0, "Audio samples should be stereo pairs")

            // Send Start / Right / A inputs over additional frames and verify framebuffer changes.
            session.setJoypad([.start, .right, .a])
            let afterInputA = try #require(await session.stepFrames(20))
            session.setJoypad([.right, .a])
            let afterInputB = try #require(await session.stepFrames(20))
            session.setJoypad([])
            _ = await session.stepFrames(5)

            #expect(
                afterInputA.bgraData != initialFrame.bgraData || afterInputB.bgraData != initialFrame.bgraData,
                "GBC framebuffer should change in response to Start/Right/A inputs"
            )

            // Save quick & auto state (+ SRAM) and test backgroundSave + destroy.
            let savedQuick = await session.save(to: files.quick)
            let savedAuto = await session.save(to: files.auto)
            #expect(savedQuick, "Quick slot save should succeed on Gambatte")
            #expect(savedAuto, "Auto slot save should succeed on Gambatte")

            #expect(!(try Data(contentsOf: files.quick)).isEmpty)
            #expect(!(try Data(contentsOf: files.auto)).isEmpty)

            session.backgroundSave()
            session.destroy()
            await session.flushPendingSaves()

            #expect(!(try Data(contentsOf: files.auto)).isEmpty)
        }

        // Session 2: Fresh EmulatorSession restoring from auto save with continueGame: true.
        audio.reset()
        do {
            let resumedSession = try EmulatorSession(
                files: files,
                systemDirectory: store.systemDir,
                coreLibraryURL: coreURL
            )
            defer { resumedSession.destroy() }

            resumedSession.onAudioSamples = { samples in
                audio.record(samples)
            }

            let resumed = await resumedSession.start(continueGame: true)
            #expect(resumed, "Fresh Gambatte session should restore auto save cleanly")
            #expect(resumedSession.ready)

            let resumedFrame = try #require(await resumedSession.stepFrames(30))
            #expect(resumedFrame.width == 160)
            #expect(resumedFrame.height == 144)
            let stats = analyzeBGRAFrame(resumedFrame)
            #expect(stats.nonBlackPixels > 0)
            #expect(audio.totals.total > 0)

            let quickRestored = await resumedSession.restore(from: files.quick)
            #expect(quickRestored, "Quick slot restore should succeed on Gambatte")
            let postQuickFrame = try #require(await resumedSession.stepFrames(15))
            #expect(postQuickFrame.width == 160)
            #expect(postQuickFrame.height == 144)

            resumedSession.destroy()
        }
    }
}
