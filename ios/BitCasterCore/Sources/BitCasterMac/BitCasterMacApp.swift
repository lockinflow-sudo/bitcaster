import SwiftUI
import BitCasterCore
import BitCasterAV
import BitCasterUI
#if os(macOS)
import AppKit
#endif

@main
struct BitCasterMacApp: App {
    private let store = GamesStore()
    @StateObject private var settings = SettingsStore()
    @StateObject private var airPlay = AirPlayManager()
    @ViewState private var pendingImportURL: URL?

    var body: some Scene {
        #if os(macOS)
        WindowGroup("BitCaster") {
            LibraryView(
                store: store,
                settings: settings,
                airPlay: airPlay,
                externalImportURL: $pendingImportURL
            )
            .frame(minWidth: 420, idealWidth: 520, minHeight: 620, idealHeight: 840)
            .onOpenURL { url in
                pendingImportURL = url
            }
        }
        .defaultSize(width: 520, height: 840)
        .commands {
            CommandGroup(after: .newItem) {
                Button("Import Game…") {
                    openROMPanel()
                }
                .keyboardShortcut("o", modifiers: .command)

                Divider()

                Button("Import Robot Hop (NES Demo)…") {
                    importDemoROM(named: "Robot Hop.nes")
                }

                Button("Import Robot Hop (GBC Demo)…") {
                    importDemoROM(named: "Robot Hop.gbc")
                }
            }
        }
        #else
        WindowGroup("BitCaster") {
            LibraryView(
                store: store,
                settings: settings,
                airPlay: airPlay,
                externalImportURL: $pendingImportURL
            )
            .onOpenURL { url in
                pendingImportURL = url
            }
        }
        #endif
    }

    private func openROMPanel() {
        #if os(macOS)
        let panel = NSOpenPanel()
        panel.title = "Choose a NES, Game Boy, or ZIP ROM"
        panel.canChooseFiles = true
        panel.canChooseDirectories = false
        panel.allowsMultipleSelection = false
        panel.allowedContentTypes = BitCasterUTTypes.importableTypes
        if panel.runModal() == .OK, let url = panel.url {
            pendingImportURL = url
        }
        #endif
    }

    private func importDemoROM(named filename: String) {
        if let demoURL = locateDemoROM(named: filename) {
            pendingImportURL = demoURL
            return
        }
        #if os(macOS)
        // Fall back to open panel so the user can point to the demo folder manually.
        let panel = NSOpenPanel()
        panel.title = "Locate \(filename)"
        panel.canChooseFiles = true
        panel.canChooseDirectories = false
        panel.allowsMultipleSelection = false
        panel.allowedContentTypes = BitCasterUTTypes.importableTypes
        if panel.runModal() == .OK, let url = panel.url {
            pendingImportURL = url
        }
        #endif
    }

    /// Searches relative to the repository source tree and current directory for the repo's
    /// open-source homebrew test ROM (`demo/Robot Hop.nes` or `demo/Robot Hop.gbc`).
    private func locateDemoROM(named filename: String) -> URL? {
        let fm = FileManager.default
        let sourceURL = URL(fileURLWithPath: #filePath)
        // ios/BitCasterCore/Sources/BitCasterMac/BitCasterMacApp.swift -> repo root
        let repoRoot = sourceURL
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()

        let candidates = [
            repoRoot.appendingPathComponent("demo/\(filename)"),
            URL(fileURLWithPath: fm.currentDirectoryPath).appendingPathComponent("demo/\(filename)"),
            URL(fileURLWithPath: fm.currentDirectoryPath).appendingPathComponent("../demo/\(filename)"),
        ]
        return candidates.first { fm.fileExists(atPath: $0.path) }
    }
}
