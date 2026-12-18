import BitCasterCore
import Compression
import Foundation
import Testing

@Suite("Game Import")
struct GameImportTests {
    private let limits = ImportLimits(game: 1000, archive: 100_000, unpacked: 200_000, games: 5)

    private func makeTempDir() throws -> URL {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("bitcaster-import-tests-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    private func add(in dir: URL, _ name: String, _ data: Data, limits: ImportLimits? = nil) throws -> [String] {
        let urls = try GameImport(library: dir, limits: limits ?? self.limits).add(name: name, data: data)
        return urls.map { $0.lastPathComponent }
    }

    private func library(in dir: URL) throws -> [String] {
        try FileManager.default.contentsOfDirectory(atPath: dir.path).sorted()
    }

    @Test func addsOneGameOrEveryGameInAZip() throws {
        let dir = try makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }

        #expect(try add(in: dir, "One.nes", Data([1])) == ["One.nes"])
        let pack = makeZip([
            ("a/Two.gb", Data([2])),
            ("readme.txt", Data([9])),
            ("Three.gbc", Data([3])),
        ])
        #expect(try add(in: dir, "pack.ZIP", pack) == ["Three.gbc", "Two.gb"])
        #expect(try library(in: dir) == ["One.nes", "Three.gbc", "Two.gb"])
        #expect(try Data(contentsOf: dir.appendingPathComponent("Two.gb")) == Data([2]))
    }

    @Test func ignoresFilesThatAreNotGames() throws {
        let dir = try makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }

        #expect(try add(in: dir, "notes.txt", Data([1])).isEmpty)
        #expect(try add(in: dir, "Empty.nes", Data()).isEmpty)
        #expect(try add(in: dir, "pack.zip", makeZip([("readme.txt", Data([1]))])).isEmpty)
        #expect(try library(in: dir).isEmpty)
    }

    @Test func sameNameInTwoFoldersCountsOnce() throws {
        let dir = try makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }

        let pack = makeZip([("US/Game.nes", Data([1])), ("EU/Game.nes", Data([2]))])
        #expect(try add(in: dir, "pack.zip", pack) == ["Game.nes"])
    }

    @Test func skipsAnOversizedGameAndKeepsTheRest() throws {
        let dir = try makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }

        let pack = makeZip([("Huge.nes", Data(count: 1001)), ("Exact.gb", Data(count: 1000))])
        #expect(try add(in: dir, "pack.zip", pack) == ["Exact.gb"])
        #expect(try add(in: dir, "Huge.nes", Data(count: 1001)).isEmpty)
        #expect(try library(in: dir) == ["Exact.gb"])
    }

    @Test func goingOverALimitAddsNothingAndCleansUp() throws {
        let dir = try makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }

        _ = try add(in: dir, "Mine.nes", Data([7]))

        let many = (0..<6).map { ("Game\($0).nes", Data([1])) }
        #expect(throws: ImportTooLargeError.self) {
            _ = try add(in: dir, "many.zip", makeZip(many))
        }

        var totalLimit = limits
        totalLimit.unpacked = 1500
        #expect(throws: ImportTooLargeError.self) {
            _ = try add(in: dir, "total.zip", makeZip([("A.nes", Data(count: 800)), ("B.nes", Data(count: 800))]), limits: totalLimit)
        }

        #expect(throws: ImportTooLargeError.self) {
            _ = try add(in: dir, "archive.zip", Data(count: 100_001))
        }

        #expect(try library(in: dir) == ["Mine.nes"])
    }

    @Test func oversizedGamesCountTowardsTheTotal() throws {
        let dir = try makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }

        let bombs = (0..<4).map { ("Bomb\($0).nes", Data(count: 500_000)) }
        #expect(throws: ImportTooLargeError.self) {
            _ = try add(in: dir, "bombs.zip", makeZip(bombs, deflate: true))
        }
        #expect(try library(in: dir).isEmpty)
    }

    @Test func damagedZipAddsNothing() throws {
        let dir = try makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }

        #expect(throws: ImportArchiveError.self) {
            _ = try add(in: dir, "bad.zip", Data([1, 2, 3]))
        }
        #expect(try library(in: dir).isEmpty)
    }

    @Test func clearsAnInterruptedImport() throws {
        let dir = try makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }

        let fm = FileManager.default
        try fm.createDirectory(at: dir.appendingPathComponent(".import-123/games"), withIntermediateDirectories: true)
        try Data("old".utf8).write(to: dir.appendingPathComponent(".import-456.part"))
        _ = try add(in: dir, "One.nes", Data([1]))
        #expect(try library(in: dir) == ["One.nes"])
    }

    // MARK: - Test ZIP Builder (STORED & DEFLATED)

    private func makeZip(_ entries: [(String, Data)], deflate: Bool = true) -> Data {
        var archive = Data()
        var centralDirectory = Data()

        for (name, payload) in entries {
            let nameData = Data(name.utf8)
            let crc = computeCRC32(payload)
            let method: UInt16
            let body: Data
            if deflate, let compressed = rawDeflate(payload) {
                method = 8
                body = compressed
            } else {
                method = 0
                body = payload
            }

            let localOffset = UInt32(archive.count)
            archive.appendLE(UInt32(0x04034b50))
            archive.appendLE(UInt16(20))
            archive.appendLE(UInt16(0))
            archive.appendLE(method)
            archive.appendLE(UInt16(0))
            archive.appendLE(UInt16(0))
            archive.appendLE(crc)
            archive.appendLE(UInt32(body.count))
            archive.appendLE(UInt32(payload.count))
            archive.appendLE(UInt16(nameData.count))
            archive.appendLE(UInt16(0))
            archive.append(nameData)
            archive.append(body)

            centralDirectory.appendLE(UInt32(0x02014b50))
            centralDirectory.appendLE(UInt16(20))
            centralDirectory.appendLE(UInt16(20))
            centralDirectory.appendLE(UInt16(0))
            centralDirectory.appendLE(method)
            centralDirectory.appendLE(UInt16(0))
            centralDirectory.appendLE(UInt16(0))
            centralDirectory.appendLE(crc)
            centralDirectory.appendLE(UInt32(body.count))
            centralDirectory.appendLE(UInt32(payload.count))
            centralDirectory.appendLE(UInt16(nameData.count))
            centralDirectory.appendLE(UInt16(0))
            centralDirectory.appendLE(UInt16(0))
            centralDirectory.appendLE(UInt16(0))
            centralDirectory.appendLE(UInt16(0))
            centralDirectory.appendLE(UInt32(0))
            centralDirectory.appendLE(localOffset)
            centralDirectory.append(nameData)
        }

        let cdOffset = UInt32(archive.count)
        let cdSize = UInt32(centralDirectory.count)
        archive.append(centralDirectory)

        archive.appendLE(UInt32(0x06054b50))
        archive.appendLE(UInt16(0))
        archive.appendLE(UInt16(0))
        archive.appendLE(UInt16(entries.count))
        archive.appendLE(UInt16(entries.count))
        archive.appendLE(cdSize)
        archive.appendLE(cdOffset)
        archive.appendLE(UInt16(0))
        return archive
    }

    private func rawDeflate(_ data: Data) -> Data? {
        if data.isEmpty {
            return Data([0x03, 0x00])
        }
        let dstCapacity = max(data.count + 1024, 4096)
        let dstBuffer = UnsafeMutablePointer<UInt8>.allocate(capacity: dstCapacity)
        defer { dstBuffer.deallocate() }

        let compressedSize: Int = data.withUnsafeBytes { raw in
            guard let src = raw.baseAddress?.assumingMemoryBound(to: UInt8.self) else { return 0 }
            return compression_encode_buffer(dstBuffer, dstCapacity, src, data.count, nil, COMPRESSION_ZLIB)
        }
        guard compressedSize > 0 else { return nil }
        return Data(bytes: dstBuffer, count: compressedSize)
    }

    private func computeCRC32(_ data: Data) -> UInt32 {
        var crc: UInt32 = 0xFFFF_FFFF
        for byte in data {
            crc ^= UInt32(byte)
            for _ in 0..<8 {
                crc = (crc & 1) != 0 ? (0xEDB8_8320 ^ (crc >> 1)) : (crc >> 1)
            }
        }
        return crc ^ 0xFFFF_FFFF
    }
}

private extension Data {
    mutating func appendLE(_ value: UInt16) {
        var v = value.littleEndian
        Swift.withUnsafeBytes(of: &v) { append(contentsOf: $0) }
    }

    mutating func appendLE(_ value: UInt32) {
        var v = value.littleEndian
        Swift.withUnsafeBytes(of: &v) { append(contentsOf: $0) }
    }
}
