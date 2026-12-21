import BitCasterCore
import Foundation
import Testing

@Suite("Arcade Layout & Game Files")
struct ArcadeLayoutTests {
    private func makeTempDir() throws -> URL {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("bitcaster-arcade-tests-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    @Test func phoneTargetsFitAndStaySeparate() {
        let sizes: [(Int, Int)] = [
            (320, 568), (360, 640), (360, 800), (384, 854), (412, 915), (480, 960), (768, 1024)
        ]
        for (w, h) in sizes {
            for wide in [false, true] {
                let safe = wide
                    ? Box(x: 36, y: 24, w: Float(h) - 60, h: Float(w) - 44)
                    : Box(x: 0, y: 36, w: Float(w), h: Float(h) - 68)
                let layout = checkBounds(safe)
                #expect(layout.pad.w >= 150 - 0.01 || safe.h < 290)
                #expect(layout.a.w >= 64 - 0.01 || safe.h < 290)
                #expect(layout.b.w == layout.a.w)
                #expect(layout.select.y > layout.pad.bottom)
                #expect(layout.start.y > layout.b.bottom)
                #expect(abs(safe.cx - layout.screen.cx) <= 0.01)
                if wide {
                    #expect(abs((safe.h - 32) - layout.bezel.h) <= 0.01)
                }
            }
        }
    }

    @Test func faceButtonsFollowTheSystemInBothOrientations() {
        for safe in [Box(x: 0, y: 0, w: 390, h: 850), Box(x: 0, y: 0, w: 850, h: 390)] {
            let nes = PadLayout.fit(safe: safe, aspect: Console.nes.aspect, buttonRise: Console.nes.buttonRise)
            let gb = PadLayout.fit(safe: safe, aspect: Console.gameBoy.aspect, buttonRise: Console.gameBoy.buttonRise)
            #expect(abs(nes.a.cy - nes.b.cy) <= 0.01)
            #expect(gb.a.cy < gb.b.cy)
        }
    }

    @Test func resizingAndSplitScreen() {
        for w in stride(from: 220, through: 1000, by: 23) {
            for h in stride(from: 200, through: 1024, by: 31) {
                for aspect: Float in [4.0 / 3.0, 10.0 / 9.0] {
                    checkBounds(Box(x: 19, y: 7, w: Float(w), h: Float(h)), aspect: aspect)
                }
            }
        }
    }

    @Test func portraitScreenHugsTheGameAndRowsAreEven() {
        let safe = Box(x: 0, y: 40, w: 412, h: 915 - 88)
        for aspect: Float in [4.0 / 3.0, 10.0 / 9.0] {
            let l = checkBounds(safe, aspect: aspect, top: 45)
            #expect(abs(aspect - (l.screen.w / l.screen.h)) <= 0.01)
            #expect(l.screen.w >= 380 - 0.01)
            #expect(l.bezel.y >= 45)
            #expect(abs(28 - (l.menu.y - l.pad.bottom)) <= 0.01)
            #expect(abs(l.select.cx - l.pad.cx) <= 0.01)
            #expect(abs(l.menu.cx - safe.cx) <= 0.01)
        }
    }

    @Test func landscapeScreenFillsTheHeightAndColumnsMirror() {
        let window = Box(x: 0, y: 0, w: 923, h: 411)
        let l = checkBounds(Box(x: 52, y: 52, w: 923 - 52, h: 411 - 52 - 24), window: window)
        // Never wider than the picture; on this phone the columns cap it just short of 4:3.
        #expect(l.screen.w / l.screen.h <= 4.0 / 3.0 + 0.01)
        #expect(l.screen.w >= 440)
        #expect(abs(14 - l.bezel.y) <= 0.01)
        #expect(abs((window.bottom - 14) - l.bezel.bottom) <= 0.01)
        #expect(l.screen.h >= 340)
        #expect(l.pad.w >= 150)
        #expect(abs(l.pad.cx - l.select.cx) <= 0.01)
        #expect(abs(l.menu.cx - l.start.cx) <= 0.01)
        #expect(abs((l.pad.cx - l.bezel.x) - (l.bezel.right - l.start.cx)) <= 0.01)
    }

    @discardableResult
    private func checkBounds(_ safe: Box, aspect: Float = 4.0 / 3.0, top: Float = 0, window: Box? = nil) -> PadLayout {
        let rise: Float = aspect == Console.gameBoy.aspect ? Console.gameBoy.buttonRise : 0
        let layout = PadLayout.fit(safe: safe, aspect: aspect, top: top, window: window, buttonRise: rise)
        let targets = layout.controls + [layout.screen]
        let screenIndex = targets.count - 1
        for (index, a) in targets.enumerated() {
            let isScreen = index == screenIndex
            // Touch targets keep 16pt from the edges. The screen may come within 8pt.
            let m: Float = isScreen ? 7.99 : 15.99
            // In landscape the screen may also use the window's height above and below the safe area.
            let tall = isScreen && window != nil && layout.wide
            let verticalOk: Bool
            if tall, let window {
                verticalOk = a.y >= window.y + 14 && a.bottom <= window.bottom - 14
            } else {
                verticalOk = a.y >= safe.y + m && a.bottom <= safe.bottom - m
            }
            #expect(
                a.w > 0 && a.h > 0 && a.x >= safe.x + m && a.right <= safe.right - m && verticalOk,
                "\(safe) \(a)"
            )
            for b in targets.dropFirst(index + 1) {
                #expect(
                    a.right <= b.x || b.right <= a.x || a.bottom <= b.y || b.bottom <= a.y,
                    "\(safe) \(a) and \(b)"
                )
            }
        }
        return layout
    }

    @Test func fullNameAndConsoleIdentifySaves() {
        #expect(saveKey(for: URL(fileURLWithPath: "Tetris.nes")) == "NES-Tetris.nes")
        #expect(saveKey(for: URL(fileURLWithPath: "Tetris.gb")) == "GAME_BOY-Tetris.gb")
        #expect(
            saveKey(for: URL(fileURLWithPath: "Tetris.gbc")) !=
                saveKey(for: URL(fileURLWithPath: "Tetris.gb"))
        )
        let longName = String(repeating: "水", count: 80) + ".gb"
        #expect(saveKey(for: URL(fileURLWithPath: longName)).utf8.count < 240)
    }

    @Test func migrateBothGamesOnceAndDeleteOnlyOne() throws {
        let tempDir = try makeTempDir()
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let root = tempDir.appendingPathComponent("saves", isDirectory: true)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        let gbGame = tempDir.appendingPathComponent("Tetris.gb")
        let nesGame = tempDir.appendingPathComponent("Tetris.nes")
        try Data("gb".utf8).write(to: gbGame)
        try Data("nes".utf8).write(to: nesGame)
        let games = [gbGame, nesGame]
        let gb = GameFiles(root: root, game: gbGame)
        let nes = GameFiles(root: root, game: nesGame)

        try Data("battery".utf8).write(to: root.appendingPathComponent("Tetris.srm"))
        try Data("progress".utf8).write(to: root.appendingPathComponent("Tetris.state"))

        try gb.migrate(library: games)
        #expect(try String(contentsOf: nes.quick, encoding: .utf8) == "progress")
        #expect(try String(contentsOf: gb.sram, encoding: .utf8) == "battery")

        try Data("new".utf8).write(to: nes.quick)
        try nes.migrate(library: games)
        try Data("auto".utf8).write(to: gb.auto)
        try gb.delete()

        let fm = FileManager.default
        #expect(!(
            fm.fileExists(atPath: gb.auto.path) ||
                fm.fileExists(atPath: gb.sram.path) ||
                fm.fileExists(atPath: gb.quick.path) ||
                fm.fileExists(atPath: gb.game.path)
        ))
        #expect(try String(contentsOf: nes.quick, encoding: .utf8) == "new")
        #expect(fm.fileExists(atPath: nes.game.path))
    }

    @Test func zipNamesAreFlattenedAndFiltered() {
        #expect(importName("Games/One.NES") == "One.NES")
        #expect(importName("..\\folder\\Two.gbc") == "Two.gbc")
        #expect(importName("../../Three.gb") == "Three.gb")
        for invalid in ["folder/", "._One.nes", ".gb", "readme.txt", "game.zip", "x\0.gb"] {
            #expect(importName(invalid) == nil, "Expected nil for \(invalid)")
        }
    }
}
