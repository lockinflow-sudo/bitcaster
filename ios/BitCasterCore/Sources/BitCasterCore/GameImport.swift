import Compression
import Darwin
import Foundation

/// Caps on what one import may write. A small ZIP can otherwise expand to fill the device.
public struct ImportLimits: Equatable, Sendable {
    /// NES and Game Boy games are a few MB at most; anything far bigger isn't one.
    public var game: Int64
    public var archive: Int64
    public var unpacked: Int64
    public var games: Int

    public init(
        game: Int64 = 32 * 1024 * 1024,
        archive: Int64 = 128 * 1024 * 1024,
        unpacked: Int64 = 256 * 1024 * 1024,
        games: Int = 1000
    ) {
        self.game = game
        self.archive = archive
        self.unpacked = unpacked
        self.games = games
    }
}

public struct ImportTooLargeError: Error, LocalizedError, Equatable, Sendable {
    public init() {}

    public var errorDescription: String? {
        "The import is over the size limit"
    }
}

public struct ImportArchiveError: Error, LocalizedError, Equatable, Sendable {
    public let message: String

    public init(_ message: String) {
        self.message = message
    }

    public var errorDescription: String? {
        message
    }
}

/// Copies games into `library`. Everything is written to a staging folder first, so an import that fails
/// or goes over a limit adds nothing. Call from one thread at a time.
public struct GameImport: Sendable {
    public let library: URL
    public let limits: ImportLimits

    private static let stagingPrefix = ".import-"
    private static let bufferSize = 64 * 1024

    public init(library: URL, limits: ImportLimits = ImportLimits()) {
        self.library = library
        self.limits = limits
    }

    public func add(fileURL: URL) throws -> [URL] {
        guard let stream = InputStream(url: fileURL) else {
            throw ImportArchiveError("Couldn't open file for import")
        }
        return try add(name: fileURL.lastPathComponent, stream: stream)
    }

    public func add(name: String, data: Data) throws -> [URL] {
        let stream = InputStream(data: data)
        return try add(name: name, stream: stream)
    }

    /// Returns the games added, empty when `stream` holds nothing playable.
    public func add(name: String, stream: InputStream) throws -> [URL] {
        let fm = FileManager.default
        try fm.createDirectory(at: library, withIntermediateDirectories: true)

        // A previous import may have been killed part way through.
        if let existing = try? fm.contentsOfDirectory(at: library, includingPropertiesForKeys: nil, options: []) {
            for item in existing where item.lastPathComponent.hasPrefix(Self.stagingPrefix) {
                try? fm.removeItem(at: item)
            }
        }

        let staging = library.appendingPathComponent(Self.stagingPrefix + UUID().uuidString, isDirectory: true)
        try fm.createDirectory(at: staging, withIntermediateDirectories: false)
        defer {
            try? fm.removeItem(at: staging)
        }

        let gamesDir = staging.appendingPathComponent("games", isDirectory: true)
        try fm.createDirectory(at: gamesDir, withIntermediateDirectories: false)

        stream.open()
        defer {
            stream.close()
        }

        if name.lowercased().hasSuffix(".zip") {
            let archive = staging.appendingPathComponent("archive")
            let copied = try copy(stream: stream, to: archive, limit: limits.archive)
            if copied > limits.archive {
                throw ImportTooLargeError()
            }
            try unpack(archive: archive, into: gamesDir, staging: staging)
        } else if let validName = importName(name) {
            _ = try save(stream: stream, to: gamesDir.appendingPathComponent(validName), staging: staging)
        }

        let staged = (try? fm.contentsOfDirectory(at: gamesDir, includingPropertiesForKeys: nil, options: [])) ?? []
        let sorted = staged.sorted { $0.lastPathComponent < $1.lastPathComponent }
        var added: [URL] = []
        for game in sorted {
            let dest = library.appendingPathComponent(game.lastPathComponent)
            if Darwin.rename(game.path, dest.path) == 0 {
                added.append(dest)
            }
        }
        return added
    }

    /// Reads the ZIP Central Directory and inflates ONLY playable entries (matching Android's ZipFile).
    private func unpack(archive: URL, into gamesDir: URL, staging: URL) throws {
        let reader = try ZipCentralDirectoryReader(url: archive)
        var total: Int64 = 0
        var count = 0

        for entry in reader.entries {
            if entry.isDirectory { continue }
            guard let name = importName(entry.name) else { continue }
            count += 1
            if count > limits.games {
                throw ImportTooLargeError()
            }
            let target = gamesDir.appendingPathComponent(name)
            let written = try saveZipEntry(reader: reader, entry: entry, to: target, staging: staging)
            total += written
            if total > limits.unpacked {
                throw ImportTooLargeError()
            }
        }
    }

    private func save(stream: InputStream, to target: URL, staging: URL) throws -> Int64 {
        let part = staging.appendingPathComponent("part")
        let size = try copy(stream: stream, to: part, limit: limits.game)
        try finalizePart(part: part, target: target, size: size)
        return size
    }

    private func saveZipEntry(reader: ZipCentralDirectoryReader, entry: ZipEntry, to target: URL, staging: URL) throws -> Int64 {
        let part = staging.appendingPathComponent("part")
        let size = try reader.extract(entry: entry, to: part, limit: limits.game, bufferSize: Self.bufferSize)
        try finalizePart(part: part, target: target, size: size)
        return size
    }

    private func finalizePart(part: URL, target: URL, size: Int64) throws {
        if size >= 1 && size <= limits.game {
            guard Darwin.rename(part.path, target.path) == 0 else {
                try? FileManager.default.removeItem(at: part)
                throw NSError(domain: NSPOSIXErrorDomain, code: Int(errno))
            }
        } else {
            try? FileManager.default.removeItem(at: part)
        }
    }

    /// Stops as soon as `limit` is passed, so the result is over the limit by at most one buffer.
    private func copy(stream: InputStream, to target: URL, limit: Int64) throws -> Int64 {
        FileManager.default.createFile(atPath: target.path, contents: nil)
        let handle = try FileHandle(forWritingTo: target)
        defer {
            try? handle.close()
        }

        var buffer = [UInt8](repeating: 0, count: Self.bufferSize)
        var total: Int64 = 0
        while total <= limit {
            let n = stream.read(&buffer, maxLength: buffer.count)
            if n < 0 {
                throw stream.streamError ?? ImportArchiveError("Failed reading input stream")
            }
            if n == 0 {
                break
            }
            try handle.write(contentsOf: buffer[0..<n])
            total += Int64(n)
        }
        return total
    }
}

// MARK: - Pure-Swift ZIP Central Directory Reader (RFC 1951 via Apple Compression)

private struct ZipEntry {
    let name: String
    let isDirectory: Bool
    let compressionMethod: UInt16
    let crc32: UInt32
    let compressedSize: UInt64
    let uncompressedSize: UInt64
    let localHeaderOffset: UInt64
}

private final class ZipCentralDirectoryReader {
    let url: URL
    let fileSize: UInt64
    let entries: [ZipEntry]

    private static let eocdSignature: UInt32 = 0x06054b50
    private static let cdSignature: UInt32 = 0x02014b50
    private static let localSignature: UInt32 = 0x04034b50

    init(url: URL) throws {
        self.url = url
        let attrs = try FileManager.default.attributesOfItem(atPath: url.path)
        guard let rawSize = attrs[.size] as? NSNumber else {
            throw ImportArchiveError("Unable to determine archive size")
        }
        self.fileSize = rawSize.uint64Value
        guard self.fileSize >= 22 else {
            throw ImportArchiveError("Archive is too small to be a valid ZIP file")
        }

        let handle = try FileHandle(forReadingFrom: url)
        defer { try? handle.close() }

        let maxSearch = min(fileSize, UInt64(22 + 65535))
        let searchStart = fileSize - maxSearch
        try handle.seek(toOffset: searchStart)
        let tail = try handle.readToEnd() ?? Data()

        guard let eocdRelOffset = Self.findEOCD(in: tail) else {
            throw ImportArchiveError("Invalid ZIP archive: missing end of central directory")
        }

        let entryCount = Int(tail.readUInt16LE(at: eocdRelOffset + 10))
        let cdSize = UInt64(tail.readUInt32LE(at: eocdRelOffset + 12))
        let cdOffset = UInt64(tail.readUInt32LE(at: eocdRelOffset + 16))

        guard cdOffset <= fileSize, cdSize <= fileSize - cdOffset else {
            throw ImportArchiveError("Invalid ZIP archive: central directory out of bounds")
        }

        try handle.seek(toOffset: cdOffset)
        let cdData = try handle.read(upToCount: Int(cdSize)) ?? Data()
        guard UInt64(cdData.count) == cdSize else {
            throw ImportArchiveError("Invalid ZIP archive: truncated central directory")
        }

        var parsed: [ZipEntry] = []
        parsed.reserveCapacity(entryCount)
        var cursor = 0
        while cursor < cdData.count {
            guard cursor + 46 <= cdData.count else {
                throw ImportArchiveError("Invalid ZIP archive: truncated central directory header")
            }
            guard cdData.readUInt32LE(at: cursor) == Self.cdSignature else {
                throw ImportArchiveError("Invalid ZIP archive: bad central directory signature")
            }

            let method = cdData.readUInt16LE(at: cursor + 10)
            let crc = cdData.readUInt32LE(at: cursor + 16)
            var compSize = UInt64(cdData.readUInt32LE(at: cursor + 20))
            var uncompSize = UInt64(cdData.readUInt32LE(at: cursor + 24))
            let nameLen = Int(cdData.readUInt16LE(at: cursor + 28))
            let extraLen = Int(cdData.readUInt16LE(at: cursor + 30))
            let commentLen = Int(cdData.readUInt16LE(at: cursor + 32))
            var localOffset = UInt64(cdData.readUInt32LE(at: cursor + 42))

            let headerEnd = cursor + 46 + nameLen + extraLen + commentLen
            guard headerEnd <= cdData.count else {
                throw ImportArchiveError("Invalid ZIP archive: central directory entry out of bounds")
            }

            let nameStart = cursor + 46
            let nameSlice = cdData.subdata(in: nameStart..<(nameStart + nameLen))
            let name = String(data: nameSlice, encoding: .utf8)
                ?? String(data: nameSlice, encoding: .isoLatin1)
                ?? ""

            // Parse ZIP64 extra field if needed.
            if uncompSize == 0xFFFF_FFFF || compSize == 0xFFFF_FFFF || localOffset == 0xFFFF_FFFF {
                let extraStart = nameStart + nameLen
                let extraEnd = extraStart + extraLen
                var ex = extraStart
                while ex + 4 <= extraEnd {
                    let fieldID = cdData.readUInt16LE(at: ex)
                    let fieldSize = Int(cdData.readUInt16LE(at: ex + 2))
                    let bodyStart = ex + 4
                    let bodyEnd = bodyStart + fieldSize
                    guard bodyEnd <= extraEnd else { break }
                    if fieldID == 0x0001 {
                        var zPos = bodyStart
                        if uncompSize == 0xFFFF_FFFF, zPos + 8 <= bodyEnd {
                            uncompSize = cdData.readUInt64LE(at: zPos)
                            zPos += 8
                        }
                        if compSize == 0xFFFF_FFFF, zPos + 8 <= bodyEnd {
                            compSize = cdData.readUInt64LE(at: zPos)
                            zPos += 8
                        }
                        if localOffset == 0xFFFF_FFFF, zPos + 8 <= bodyEnd {
                            localOffset = cdData.readUInt64LE(at: zPos)
                        }
                        break
                    }
                    ex = bodyEnd
                }
            }

            let isDir = name.hasSuffix("/") || name.hasSuffix("\\")
            parsed.append(ZipEntry(
                name: name,
                isDirectory: isDir,
                compressionMethod: method,
                crc32: crc,
                compressedSize: compSize,
                uncompressedSize: uncompSize,
                localHeaderOffset: localOffset
            ))
            cursor = headerEnd
        }

        self.entries = parsed
    }

    private static func findEOCD(in data: Data) -> Int? {
        guard data.count >= 22 else { return nil }
        for i in stride(from: data.count - 22, through: 0, by: -1) {
            if data.readUInt32LE(at: i) == eocdSignature {
                let commentLen = Int(data.readUInt16LE(at: i + 20))
                if i + 22 + commentLen == data.count {
                    return i
                }
            }
        }
        return nil
    }

    func extract(entry: ZipEntry, to target: URL, limit: Int64, bufferSize: Int) throws -> Int64 {
        let inHandle = try FileHandle(forReadingFrom: url)
        defer { try? inHandle.close() }

        guard entry.localHeaderOffset + 30 <= fileSize else {
            throw ImportArchiveError("Invalid ZIP archive: local header out of bounds")
        }
        try inHandle.seek(toOffset: entry.localHeaderOffset)
        let localHeader = try inHandle.read(upToCount: 30) ?? Data()
        guard localHeader.count == 30, localHeader.readUInt32LE(at: 0) == Self.localSignature else {
            throw ImportArchiveError("Invalid ZIP archive: bad local file header")
        }

        let localNameLen = UInt64(localHeader.readUInt16LE(at: 26))
        let localExtraLen = UInt64(localHeader.readUInt16LE(at: 28))
        let dataOffset = entry.localHeaderOffset + 30 + localNameLen + localExtraLen
        guard dataOffset <= fileSize, entry.compressedSize <= fileSize - dataOffset else {
            throw ImportArchiveError("Invalid ZIP archive: entry data out of bounds")
        }
        try inHandle.seek(toOffset: dataOffset)

        FileManager.default.createFile(atPath: target.path, contents: nil)
        let outHandle = try FileHandle(forWritingTo: target)
        defer { try? outHandle.close() }

        switch entry.compressionMethod {
        case 0:
            return try extractStored(
                from: inHandle,
                to: outHandle,
                compressedSize: entry.compressedSize,
                expectedCRC: entry.crc32,
                limit: limit,
                bufferSize: bufferSize
            )
        case 8:
            return try extractDeflated(
                from: inHandle,
                to: outHandle,
                compressedSize: entry.compressedSize,
                expectedCRC: entry.crc32,
                limit: limit,
                bufferSize: bufferSize
            )
        default:
            throw ImportArchiveError("Unsupported ZIP compression method: \(entry.compressionMethod)")
        }
    }

    private func extractStored(
        from inHandle: FileHandle,
        to outHandle: FileHandle,
        compressedSize: UInt64,
        expectedCRC: UInt32,
        limit: Int64,
        bufferSize: Int
    ) throws -> Int64 {
        var remaining = compressedSize
        var total: Int64 = 0
        var crc = CRC32()

        while remaining > 0 && total <= limit {
            let toRead = Int(min(UInt64(bufferSize), remaining))
            guard let chunk = try inHandle.read(upToCount: toRead), !chunk.isEmpty else {
                throw ImportArchiveError("Truncated stored ZIP entry")
            }
            try outHandle.write(contentsOf: chunk)
            crc.update(chunk)
            total += Int64(chunk.count)
            remaining -= UInt64(chunk.count)
        }

        if remaining == 0 && total <= limit && crc.value != expectedCRC {
            throw ImportArchiveError("ZIP entry CRC mismatch")
        }
        return total
    }

    private func extractDeflated(
        from inHandle: FileHandle,
        to outHandle: FileHandle,
        compressedSize: UInt64,
        expectedCRC: UInt32,
        limit: Int64,
        bufferSize: Int
    ) throws -> Int64 {
        var dummySrc: UInt8 = 0
        var dummyDst: UInt8 = 0
        var stream = withUnsafePointer(to: &dummySrc) { srcPtr in
            withUnsafeMutablePointer(to: &dummyDst) { dstPtr in
                compression_stream(
                    dst_ptr: dstPtr,
                    dst_size: 0,
                    src_ptr: srcPtr,
                    src_size: 0,
                    state: nil
                )
            }
        }

        guard compression_stream_init(&stream, COMPRESSION_STREAM_DECODE, COMPRESSION_ZLIB) == COMPRESSION_STATUS_OK else {
            throw ImportArchiveError("Failed to initialize deflate decoder")
        }
        defer {
            compression_stream_destroy(&stream)
        }

        let inCapacity = 32 * 1024
        let inBuffer = UnsafeMutablePointer<UInt8>.allocate(capacity: inCapacity)
        let outBuffer = UnsafeMutablePointer<UInt8>.allocate(capacity: bufferSize)
        defer {
            inBuffer.deallocate()
            outBuffer.deallocate()
        }

        var remainingCompressed = compressedSize
        var total: Int64 = 0
        var crc = CRC32()
        var finished = false
        stream.src_ptr = UnsafePointer(inBuffer)
        stream.src_size = 0

        while !finished && total <= limit {
            stream.dst_ptr = outBuffer
            stream.dst_size = bufferSize

            while stream.dst_size > 0 && !finished {
                if stream.src_size == 0 && remainingCompressed > 0 {
                    let toRead = Int(min(UInt64(inCapacity), remainingCompressed))
                    guard let chunk = try inHandle.read(upToCount: toRead), !chunk.isEmpty else {
                        throw ImportArchiveError("Truncated deflate ZIP entry")
                    }
                    chunk.copyBytes(to: inBuffer, count: chunk.count)
                    stream.src_ptr = UnsafePointer(inBuffer)
                    stream.src_size = chunk.count
                    remainingCompressed -= UInt64(chunk.count)
                }

                let flags: Int32 = remainingCompressed == 0 ? Int32(COMPRESSION_STREAM_FINALIZE.rawValue) : 0
                let status = compression_stream_process(&stream, flags)
                switch status {
                case COMPRESSION_STATUS_OK:
                    if stream.dst_size > 0 && stream.src_size == 0 && remainingCompressed == 0 {
                        throw ImportArchiveError("Truncated deflate stream")
                    }
                case COMPRESSION_STATUS_END:
                    finished = true
                default:
                    throw ImportArchiveError("Corrupt deflate stream in ZIP entry")
                }
            }

            let produced = bufferSize - stream.dst_size
            if produced > 0 {
                let data = Data(bytesNoCopy: outBuffer, count: produced, deallocator: .none)
                try outHandle.write(contentsOf: data)
                crc.update(UnsafeBufferPointer(start: outBuffer, count: produced))
                total += Int64(produced)
            }
        }

        if finished && total <= limit && crc.value != expectedCRC {
            throw ImportArchiveError("ZIP entry CRC mismatch")
        }
        return total
    }
}

private struct CRC32 {
    private static let table: [UInt32] = (0..<256).map { i in
        var c = UInt32(i)
        for _ in 0..<8 {
            c = (c & 1) != 0 ? (0xEDB8_8320 ^ (c >> 1)) : (c >> 1)
        }
        return c
    }

    private var state: UInt32 = 0xFFFF_FFFF

    var value: UInt32 {
        state ^ 0xFFFF_FFFF
    }

    mutating func update(_ data: Data) {
        data.withUnsafeBytes { raw in
            guard let ptr = raw.baseAddress?.assumingMemoryBound(to: UInt8.self) else { return }
            update(UnsafeBufferPointer(start: ptr, count: raw.count))
        }
    }

    mutating func update(_ buffer: UnsafeBufferPointer<UInt8>) {
        var c = state
        for byte in buffer {
            c = Self.table[Int((c ^ UInt32(byte)) & 0xFF)] ^ (c >> 8)
        }
        state = c
    }
}

private extension Data {
    func readUInt16LE(at offset: Int) -> UInt16 {
        let base = startIndex + offset
        return UInt16(self[base]) | (UInt16(self[base + 1]) << 8)
    }

    func readUInt32LE(at offset: Int) -> UInt32 {
        let base = startIndex + offset
        return UInt32(self[base])
            | (UInt32(self[base + 1]) << 8)
            | (UInt32(self[base + 2]) << 16)
            | (UInt32(self[base + 3]) << 24)
    }

    func readUInt64LE(at offset: Int) -> UInt64 {
        UInt64(readUInt32LE(at: offset)) | (UInt64(readUInt32LE(at: offset + 4)) << 32)
    }
}
