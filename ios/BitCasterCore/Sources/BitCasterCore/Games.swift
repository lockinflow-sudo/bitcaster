import CryptoKit
import Darwin
import Foundation

public enum Console: String, CaseIterable, Codable, Hashable, Sendable {
    case nes = "NES"
    case gameBoy = "GAME_BOY"

    public var label: String {
        switch self {
        case .nes: return "NES"
        case .gameBoy: return "Game Boy"
        }
    }

    public var coreName: String {
        switch self {
        case .nes: return "fceumm"
        case .gameBoy: return "gambatte"
        }
    }

    public var extensions: Set<String> {
        switch self {
        case .nes: return ["nes", "fds", "unf", "unif"]
        case .gameBoy: return ["gb", "gbc", "dmg"]
        }
    }

    public var aspect: Float {
        switch self {
        case .nes: return 4.0 / 3.0
        case .gameBoy: return 10.0 / 9.0
        }
    }

    /// Vertical displacement of each face button in button diameters.
    public var buttonRise: Float {
        switch self {
        case .nes: return 0
        case .gameBoy: return 0.32
        }
    }

    public static func forFile(_ url: URL) -> Console? {
        let ext = url.pathExtension.lowercased()
        guard !ext.isEmpty else { return nil }
        return Self.allCases.first { $0.extensions.contains(ext) }
    }
}

public func importName(_ path: String) -> String? {
    let afterSlash = path.split(separator: "/", omittingEmptySubsequences: false).last.map(String.init) ?? path
    let name = afterSlash.split(separator: "\\", omittingEmptySubsequences: false).last.map(String.init) ?? afterSlash
    guard !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
          !name.hasPrefix("."),
          !name.contains("\0"),
          name.utf8.count <= 255,
          Console.forFile(URL(fileURLWithPath: name)) != nil else {
        return nil
    }
    return name
}

public func saveKey(for game: URL) -> String {
    guard let console = Console.forFile(game) else {
        preconditionFailure("Unsupported game file extension: \(game.lastPathComponent)")
    }
    let name = game.lastPathComponent
    let utf8 = Data(name.utf8)
    // Reserve room for the suffix and temporary file even at the filesystem's name limit.
    let id: String
    if utf8.count <= 220 {
        id = name
    } else {
        let digest = SHA256.hash(data: utf8)
        id = digest.map { String(format: "%02x", $0) }.joined()
    }
    return "\(console.rawValue)-\(id)"
}

public struct GameFiles: Sendable, Hashable {
    public let root: URL
    public let game: URL
    public let sram: URL
    public let quick: URL
    public let auto: URL
    public let handoff: URL
    public let art: URL

    public init(root: URL, game: URL) {
        self.root = root
        self.game = game
        let v2 = root.appendingPathComponent("v2", isDirectory: true)
        let key = saveKey(for: game)
        self.sram = v2.appendingPathComponent("\(key).srm")
        self.quick = v2.appendingPathComponent("\(key).state")
        self.auto = v2.appendingPathComponent("\(key).auto")
        self.handoff = v2.appendingPathComponent("\(key).handoff")
        self.art = v2.appendingPathComponent("\(key).jpg")
    }

    private func slot(_ ext: String) -> URL {
        let v2 = root.appendingPathComponent("v2", isDirectory: true)
        return v2.appendingPathComponent("\(saveKey(for: game)).\(ext)")
    }

    /// A 0.1 save has no console info. Preserve a copy for every matching ROM before removing it.
    public func migrate(library: [URL]) throws {
        let fm = FileManager.default
        let v2 = root.appendingPathComponent("v2", isDirectory: true)
        try fm.createDirectory(at: v2, withIntermediateDirectories: true)
        let stem = game.deletingPathExtension().lastPathComponent
        for ext in ["srm", "state"] {
            let old = root.appendingPathComponent("\(stem).\(ext)")
            var isDir: ObjCBool = false
            guard fm.fileExists(atPath: old.path, isDirectory: &isDir), !isDir.boolValue else {
                continue
            }
            let matches = library.filter { $0.deletingPathExtension().lastPathComponent == stem }
            let oldBytes = try Data(contentsOf: old)
            for other in matches {
                let target = GameFiles(root: root, game: other).slot(ext)
                if !fm.fileExists(atPath: target.path) {
                    try replaceBytes(oldBytes, at: target)
                }
            }
            if !matches.isEmpty {
                try fm.removeItem(at: old)
            }
        }
    }

    public func delete() throws {
        let fm = FileManager.default
        for file in [quick, auto, sram, handoff, art] {
            if fm.fileExists(atPath: file.path) {
                try fm.removeItem(at: file)
            }
        }
        try fm.removeItem(at: game)
    }
}

public func replaceBytes(_ data: Data, at url: URL) throws {
    let fm = FileManager.default
    let parent = url.deletingLastPathComponent()
    try fm.createDirectory(at: parent, withIntermediateDirectories: true)
    let temp = parent.appendingPathComponent("\(url.lastPathComponent).tmp")
    defer {
        try? fm.removeItem(at: temp)
    }
    try data.write(to: temp)
    guard Darwin.rename(temp.path, url.path) == 0 else {
        throw NSError(domain: NSPOSIXErrorDomain, code: Int(errno))
    }
}

/// Games are copied into the app's own folder so the emulator can open them by path.
public final class GamesStore: Sendable {
    /// Serialization, migration and deletion share one ordered queue across screens.
    public static let sharedIOQueue = DispatchQueue(label: "dev.bitcaster.io")

    public let baseDir: URL
    public let romsDir: URL
    public let savesDir: URL
    public let systemDir: URL

    public init(baseDir: URL? = nil) {
        let resolvedBase: URL
        if let baseDir {
            resolvedBase = baseDir
        } else {
            let support = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
                ?? FileManager.default.temporaryDirectory
            resolvedBase = support.appendingPathComponent("BitCaster", isDirectory: true)
        }
        self.baseDir = resolvedBase
        self.romsDir = resolvedBase.appendingPathComponent("roms", isDirectory: true)
        self.savesDir = resolvedBase.appendingPathComponent("saves", isDirectory: true)
        self.systemDir = resolvedBase.appendingPathComponent("system", isDirectory: true)

        let fm = FileManager.default
        try? fm.createDirectory(at: romsDir, withIntermediateDirectories: true)
        try? fm.createDirectory(at: savesDir, withIntermediateDirectories: true)
        try? fm.createDirectory(at: systemDir, withIntermediateDirectories: true)
    }

    public func list() -> [URL] {
        let fm = FileManager.default
        let items = (try? fm.contentsOfDirectory(at: romsDir, includingPropertiesForKeys: nil, options: [])) ?? []
        return items
            .filter { Console.forFile($0) != nil }
            .sorted { $0.lastPathComponent.lowercased() < $1.lastPathComponent.lowercased() }
    }

    public func libraryGames() -> [LibraryGame] {
        list().map { LibraryGame(files: files(for: $0)) }
    }

    public func files(for game: URL) -> GameFiles {
        GameFiles(root: savesDir, game: game)
    }

    @discardableResult
    public func importFile(at url: URL, limits: ImportLimits = ImportLimits()) throws -> [URL] {
        let accessed = url.startAccessingSecurityScopedResource()
        defer {
            if accessed {
                url.stopAccessingSecurityScopedResource()
            }
        }
        return try GameImport(library: romsDir, limits: limits).add(fileURL: url)
    }

    @discardableResult
    public func importData(_ data: Data, named name: String, limits: ImportLimits = ImportLimits()) throws -> [URL] {
        try GameImport(library: romsDir, limits: limits).add(name: name, data: data)
    }
}
