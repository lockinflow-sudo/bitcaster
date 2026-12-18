import Foundation

/// Read the save metadata on the game I/O queue, never while typing or recycling a row.
public struct LibraryGame: Identifiable, Hashable, Sendable {
    public var id: String { files.game.path }
    public let files: GameFiles
    public let title: String
    public let sortTitle: String
    public let console: Console
    public let badge: String
    public let lastPlayed: TimeInterval
    public var saved: Bool { lastPlayed > 0 }

    public init(files: GameFiles) {
        self.files = files
        self.title = files.game.deletingPathExtension().lastPathComponent
        self.sortTitle = title.lowercased()
        guard let console = Console.forFile(files.game) else {
            preconditionFailure("Unsupported game file extension: \(files.game.lastPathComponent)")
        }
        self.console = console
        switch console {
        case .nes:
            self.badge = "NES"
        case .gameBoy:
            self.badge = files.game.pathExtension.lowercased() == "gbc" ? "GBC" : "GB"
        }

        let fm = FileManager.default
        var isDir: ObjCBool = false
        if fm.fileExists(atPath: files.auto.path, isDirectory: &isDir),
           !isDir.boolValue,
           let attrs = try? fm.attributesOfItem(atPath: files.auto.path),
           let modDate = attrs[.modificationDate] as? Date {
            self.lastPlayed = modDate.timeIntervalSince1970
        } else {
            self.lastPlayed = 0
        }
    }
}

public struct LibraryPage: Equatable, Sendable {
    public let resume: LibraryGame?
    public let shelf: [LibraryGame]

    public init(resume: LibraryGame?, shelf: [LibraryGame]) {
        self.resume = resume
        self.shelf = shelf
    }
}

public extension Array where Element == LibraryGame {
    /// A search includes every system and the seated game. Only real autosaves can occupy the slot.
    func page(console: Console?, query: String? = nil) -> LibraryPage {
        let text = query?.trimmingCharacters(in: .whitespacesAndNewlines)
        let matches = filter { game in
            if let text {
                return text.isEmpty || game.title.range(of: text, options: .caseInsensitive) != nil
            } else {
                return console == nil || console == game.console
            }
        }.sorted { lhs, rhs in
            if lhs.sortTitle != rhs.sortTitle {
                return lhs.sortTitle < rhs.sortTitle
            }
            return lhs.files.game.lastPathComponent < rhs.files.game.lastPathComponent
        }

        let resume: LibraryGame?
        if text == nil {
            let newest = matches.max { $0.lastPlayed < $1.lastPlayed }
            resume = (newest?.saved == true) ? newest : nil
        } else {
            resume = nil
        }

        let shelf: [LibraryGame]
        if let resume {
            shelf = matches.filter { $0.id != resume.id }
        } else {
            shelf = matches
        }
        return LibraryPage(resume: resume, shelf: shelf)
    }
}
