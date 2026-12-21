import BitCasterCore
import Foundation
import Testing

@Suite("Library")
struct LibraryTests {
    private func makeTempDir() throws -> URL {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("bitcaster-library-tests-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    private func game(in dir: URL, _ name: String, played: TimeInterval = 0) throws -> LibraryGame {
        let rom = dir.appendingPathComponent(name)
        try Data().write(to: rom)
        let files = GameFiles(root: dir, game: rom)
        if played != 0 {
            try FileManager.default.createDirectory(
                at: files.auto.deletingLastPathComponent(),
                withIntermediateDirectories: true
            )
            try Data("state".utf8).write(to: files.auto)
            try FileManager.default.setAttributes(
                [.modificationDate: Date(timeIntervalSince1970: played)],
                ofItemAtPath: files.auto.path
            )
        }
        return LibraryGame(files: files)
    }

    @Test func mixedLibraryOrdersByTitleAndDisambiguatesConsoles() throws {
        let dir = try makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }

        let gb = try game(in: dir, "Golf.gb")
        let color = try game(in: dir, "Golf.gbc")
        let nes = try game(in: dir, "Golf.nes")
        let bike = try game(in: dir, "excitebike.NES")
        let games = [nes, color, gb, bike]
        #expect(games.page(console: nil).shelf == [bike, gb, color, nes])
        #expect([gb, color, nes].map { $0.badge } == ["GB", "GBC", "NES"])
        #expect(games.page(console: .gameBoy).shelf == [gb, color])
        #expect(games.page(console: .nes).resume == nil)
        #expect(games.page(console: nil, query: "nes").shelf.isEmpty)
    }

    @Test func resumeTracksTheNewestSaveInEachSystemAndExcludesOnlyThatFile() throws {
        let dir = try makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }

        let latest = try game(in: dir, "Summit.gbc", played: 50)
        let nes = try game(in: dir, "Night Run.nes", played: 20)
        let older = try game(in: dir, "Golf.gb", played: 20)
        let a = try game(in: dir, "A.nes")
        let games = [nes, a, latest, older]
        #expect(games.page(console: nil) == LibraryPage(resume: latest, shelf: [a, older, nes]))
        #expect(games.page(console: .nes) == LibraryPage(resume: nes, shelf: [a]))
        #expect(games.page(console: .gameBoy) == LibraryPage(resume: latest, shelf: [older]))
        #expect([nes].page(console: nil) == LibraryPage(resume: nes, shelf: []))
    }

    @Test func searchIncludesSlottedGamesAndIgnoresCarouselSelection() throws {
        let dir = try makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }

        let gb = try game(in: dir, "Golf.gb", played: 50)
        let nes = try game(in: dir, "Golf.nes", played: 20)
        let games = [nes, gb, try game(in: dir, "Summit.gb")]
        #expect(games.page(console: .nes, query: " oLf ") == LibraryPage(resume: nil, shelf: [gb, nes]))
        #expect(games.page(console: .gameBoy, query: "").shelf.count == 3)
    }
}
