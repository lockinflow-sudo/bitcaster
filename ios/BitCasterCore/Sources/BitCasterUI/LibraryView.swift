import SwiftUI
import UniformTypeIdentifiers
import BitCasterCore
import BitCasterAV

// MARK: - Launch Request

public struct GameLaunchRequest: Identifiable, Hashable {
    public let id: String
    public let game: LibraryGame
    public let continueGame: Bool

    public init(game: LibraryGame, continueGame: Bool) {
        self.id = "\(game.id)-\(continueGame)"
        self.game = game
        self.continueGame = continueGame
    }
}

// MARK: - Custom ROM UTTypes

public enum BitCasterUTTypes {
    public static var importableTypes: [UTType] {
        var types: [UTType] = [.zip]
        for id in ["dev.projectx.arcade.nes", "dev.projectx.arcade.gb", "dev.projectx.arcade.gbc"] {
            if let t = UTType(id), !types.contains(t) {
                types.append(t)
            }
        }
        for ext in ["nes", "fds", "unf", "unif", "gb", "gbc", "dmg"] {
            if let t = UTType(filenameExtension: ext), !types.contains(t) {
                types.append(t)
            }
        }
        return types
    }
}

// MARK: - Library View (matches Android MainActivity.kt + library.png)

public struct LibraryView: View {
    public let store: GamesStore
    @ObservedObject public var settings: SettingsStore
    @ObservedObject public var airPlay: AirPlayManager

    /// Optional binding populated when the host app opens a ROM URL (e.g. iOS Files `.onOpenURL` or macOS Cmd+O).
    @Binding public var externalImportURL: URL?

    @ViewState private var games: [LibraryGame] = []
    @ViewState private var searchText: String = ""
    @ViewState private var isSearching: Bool = false
    @ViewState private var showFileImporter: Bool = false
    @ViewState private var showSettings: Bool = false
    @ViewState private var showTVSheet: Bool = false
    @ViewState private var activeLaunch: GameLaunchRequest?
    @ViewState private var optionsGame: LibraryGame?
    @ViewState private var deleteCandidate: LibraryGame?
    @ViewState private var alertTitle: String = ""
    @ViewState private var alertMessage: String = ""
    @ViewState private var showAlert: Bool = false
    @ViewState private var toastMessage: String?

    @StateObject private var previewMotion: MotionSensorBridge
    private let haptics: HapticEngine

    public init(
        store: GamesStore,
        settings: SettingsStore,
        airPlay: AirPlayManager,
        externalImportURL: Binding<URL?> = .constant(nil)
    ) {
        self.store = store
        self.settings = settings
        self.airPlay = airPlay
        self._externalImportURL = externalImportURL
        _previewMotion = StateObject(wrappedValue: MotionSensorBridge(settings: settings))
        self.haptics = HapticEngine(options: settings.feedback)
    }

    private var currentPage: LibraryPage {
        games.page(console: settings.selectedConsole, query: isSearching ? searchText : nil)
    }

    public var body: some View {
        ZStack {
            #if os(macOS)
            if let launch = activeLaunch {
                GamePlayView(
                    game: launch.game,
                    continueGame: launch.continueGame,
                    store: store,
                    settings: settings,
                    airPlay: airPlay,
                    onExit: {
                        activeLaunch = nil
                        refreshLibrary()
                    }
                )
            } else {
                libraryContent
            }
            #else
            libraryContent
            #endif

            if let toast = toastMessage {
                VStack {
                    Text(toast)
                        .font(AstraTheme.hardwareLabel(14, weight: .bold))
                        .foregroundColor(AstraTheme.darkInk)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 9)
                        .background(Capsule().fill(AstraTheme.mint))
                        .shadow(color: .black.opacity(0.45), radius: 8, y: 3)
                        .padding(.top, 20)
                    Spacer()
                }
                .transition(.move(edge: .top).combined(with: .opacity))
                .allowsHitTesting(false)
            }
        }
        .preferredColorScheme(.dark)
        .onAppear {
            refreshLibrary()
        }
        .onValueChange(of: externalImportURL) { url in
            guard let url else { return }
            externalImportURL = nil
            importURLs([url])
        }
        .fileImporter(
            isPresented: $showFileImporter,
            allowedContentTypes: BitCasterUTTypes.importableTypes,
            allowsMultipleSelection: true
        ) { result in
            switch result {
            case .success(let urls):
                importURLs(urls)
            case .failure(let error):
                presentError(title: "Couldn’t open file", message: error.localizedDescription)
            }
        }
        #if os(iOS)
        .fullScreenCover(item: $activeLaunch, onDismiss: {
            refreshLibrary()
        }) { launch in
            GamePlayView(
                game: launch.game,
                continueGame: launch.continueGame,
                store: store,
                settings: settings,
                airPlay: airPlay,
                onExit: {
                    activeLaunch = nil
                }
            )
        }
        #endif
        .sheet(isPresented: $showTVSheet) {
            PlayOnTVSheet(airPlay: airPlay) {
                showTVSheet = false
            }
            #if os(iOS)
            .presentationDetents([.medium])
            #endif
        }
        .sheet(isPresented: $showSettings) {
            SettingsView(
                settings: settings,
                motion: previewMotion,
                haptics: haptics,
                onDone: {
                    showSettings = false
                }
            )
            #if os(macOS)
            .frame(minWidth: 440, minHeight: 560)
            #endif
        }
        .confirmationDialog(
            optionsGame?.files.game.lastPathComponent ?? "Game options",
            isPresented: Binding(
                get: { optionsGame != nil },
                set: { if !$0 { optionsGame = nil } }
            ),
            titleVisibility: .visible
        ) {
            if let game = optionsGame {
                if game.saved {
                    Button("Continue") {
                        launchGame(game, continueGame: true)
                    }
                }
                Button("Play from start") {
                    launchGame(game, continueGame: false)
                }
                Button("Delete game", role: .destructive) {
                    deleteCandidate = game
                }
                Button("Cancel", role: .cancel) {}
            }
        } message: {
            if let game = optionsGame {
                Text(game.console.label)
            }
        }
        .alert(
            "Delete \(deleteCandidate?.title ?? "game")?",
            isPresented: Binding(
                get: { deleteCandidate != nil },
                set: { if !$0 { deleteCandidate = nil } }
            )
        ) {
            Button("Cancel", role: .cancel) {
                deleteCandidate = nil
            }
            Button("Delete", role: .destructive) {
                if let candidate = deleteCandidate {
                    deleteCandidate = nil
                    deleteGame(candidate)
                }
            }
        } message: {
            Text("This also deletes its save states and battery SRAM.")
        }
        .alert(alertTitle, isPresented: $showAlert) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(alertMessage)
        }
    }

    // MARK: - Main Library Layout

    private var libraryContent: some View {
        ZStack {
            AstraShellBackground(dimmed: true, cornerRadius: platformCorner)
                .ignoresSafeArea()

            VStack(spacing: 12) {
                // Top recessed console housing panel (Header + Search/Add + Carousel + Seated Resume Slot)
                VStack(spacing: 10) {
                    headerRow

                    if !games.isEmpty {
                        searchAndAddRow

                        if !isSearching {
                            SystemCarouselView(selected: Binding(
                                get: { settings.selectedConsole },
                                set: { settings.selectedConsole = $0 }
                            ))
                            .frame(height: 126)
                        }

                        if let resume = currentPage.resume {
                            VStack(spacing: 4) {
                                Text("PRESS TO RESUME")
                                    .font(AstraTheme.mono(11, weight: .bold))
                                    .tracking(1.4)
                                    .foregroundColor(AstraTheme.mint)

                                CartridgeView(
                                    game: resume,
                                    isResume: true,
                                    onLaunch: { launchGame(resume, continueGame: true) },
                                    onOptions: { optionsGame = resume }
                                )
                                .contextMenu {
                                    cartridgeContextMenu(for: resume)
                                }
                            }
                            .padding(.top, 2)
                        }
                    }
                }
                .padding(.horizontal, 12)
                .padding(.top, 6)
                .padding(.bottom, 12)
                .astraHousing(cornerRadius: 21)

                // Body: Empty state OR Shelf list
                if games.isEmpty {
                    emptyStateView
                } else {
                    shelfSectionView
                }
            }
            .frame(maxWidth: 580, maxHeight: .infinity, alignment: .top)
            .padding(.horizontal, 18)
            .padding(.top, topClearance)
            .padding(.bottom, 16)
        }
    }

    private var platformCorner: CGFloat {
        #if os(iOS)
        return AstraTheme.fallbackCorner
        #else
        return 18
        #endif
    }

    private var topClearance: CGFloat {
        #if os(iOS)
        return 16
        #else
        return 20
        #endif
    }

    // MARK: - Top Bar

    private var headerRow: some View {
        HStack {
            PlayerLEDView(player: .p1, fontSize: 12)
            Spacer()
            BitCasterMarkView(height: 18)
            Spacer()
            HStack(spacing: 6) {
                Button {
                    showTVSheet = true
                } label: {
                    AstraCastIconView(isCasting: airPlay.isCasting, size: 20, idleColor: AstraTheme.muted)
                        .frame(width: 36, height: 36)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Play on TV")

                Button {
                    showSettings = true
                } label: {
                    Image(systemName: "gearshape")
                        .font(.system(size: 19, weight: .semibold))
                        .foregroundColor(AstraTheme.muted)
                        .frame(width: 36, height: 36)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Settings")
            }
        }
        .frame(height: 44)
    }

    private var searchAndAddRow: some View {
        HStack(spacing: 8) {
            HStack(spacing: 8) {
                Image(systemName: "magnifyingglass")
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundColor(Color(argb: 0xFFF5F2FF))
                TextField(
                    "",
                    text: $searchText,
                    prompt: Text("Search all games").foregroundColor(AstraTheme.muted)
                )
                .textFieldStyle(.plain)
                .font(.system(size: 15))
                .foregroundColor(.white)
                .onTapGesture {
                    isSearching = true
                }
                .onValueChange(of: searchText) { newValue in
                    if !newValue.isEmpty && !isSearching {
                        isSearching = true
                    }
                }
            }
            .padding(.horizontal, 12)
            .frame(height: 44)
            .background(
                RoundedRectangle(cornerRadius: 11, style: .continuous)
                    .fill(AstraTheme.searchBackground)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 11, style: .continuous)
                    .stroke(isSearching ? AstraTheme.mint : AstraTheme.searchBorder, lineWidth: 1)
            )

            if isSearching {
                Button {
                    searchText = ""
                    isSearching = false
                } label: {
                    Image(systemName: "xmark")
                        .font(.system(size: 17, weight: .bold))
                        .foregroundColor(AstraTheme.mint)
                        .frame(width: 44, height: 44)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Close search")
            } else {
                Button {
                    showFileImporter = true
                } label: {
                    Text("+ Add")
                        .frame(width: 82, height: 44)
                }
                .buttonStyle(AstraHardwareButtonStyle(primary: true, cornerRadius: 12))
            }
        }
    }

    // MARK: - Shelf & Empty States

    private var shelfSectionView: some View {
        let page = currentPage
        return VStack(alignment: .leading, spacing: 8) {
            Text(isSearching ? "MATCHES  ·  \(page.shelf.count)" : "SHELFED  ·  \(page.shelf.count)")
                .font(AstraTheme.hardwareLabel(14.5, weight: .bold))
                .tracking(0.8)
                .foregroundColor(.white)
                .padding(.horizontal, 6)

            if page.shelf.isEmpty && page.resume == nil {
                Button {
                    settings.selectedConsole = nil
                    searchText = ""
                    isSearching = false
                } label: {
                    Text("No matches  ·  Clear filters")
                        .font(AstraTheme.hardwareLabel(15.5, weight: .bold))
                        .foregroundColor(AstraTheme.mint)
                        .frame(maxWidth: .infinity)
                        .frame(height: 88)
                        .astraHousing(cornerRadius: 18)
                }
                .buttonStyle(.plain)
            } else {
                ScrollView {
                    LazyVStack(spacing: 10) {
                        ForEach(page.shelf) { game in
                            CartridgeView(
                                game: game,
                                isResume: false,
                                onLaunch: { launchGame(game, continueGame: false) },
                                onOptions: { optionsGame = game }
                            )
                            .contextMenu {
                                cartridgeContextMenu(for: game)
                            }
                        }
                    }
                    .padding(.vertical, 4)
                }
            }
        }
        .frame(maxHeight: .infinity, alignment: .top)
    }

    private var emptyStateView: some View {
        ScrollView {
            VStack(spacing: 16) {
                AstraEmptySlotArtView()
                    .frame(height: 196)

                VStack(spacing: 12) {
                    Text("Add your first game")
                        .font(AstraTheme.hardwareLabel(22, weight: .bold))
                        .foregroundColor(.white)

                    Text("Bring your own backups or homebrew ROMs from your device — try Robot Hop, the free test game from the BitCaster repo.")
                        .font(.system(size: 14.5))
                        .foregroundColor(AstraTheme.muted)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 6)

                    Button {
                        showFileImporter = true
                    } label: {
                        Text("+  Add game")
                            .frame(maxWidth: .infinity)
                            .frame(height: 50)
                    }
                    .buttonStyle(AstraHardwareButtonStyle(primary: true, cornerRadius: 13))
                    .padding(.top, 4)

                    Text(".nes    .gb    .gbc    .zip")
                        .font(AstraTheme.mono(13, weight: .semibold))
                        .foregroundColor(AstraTheme.muted)
                        .padding(.top, 2)
                }
                .padding(20)
                .astraHousing(cornerRadius: 21)
            }
            .padding(.vertical, 8)
        }
    }

    @ViewBuilder
    private func cartridgeContextMenu(for game: LibraryGame) -> some View {
        if game.saved {
            Button {
                launchGame(game, continueGame: true)
            } label: {
                Label("Continue", systemImage: "play.fill")
            }
        }
        Button {
            launchGame(game, continueGame: false)
        } label: {
            Label("Play from start", systemImage: "arrow.counterclockwise")
        }
        Divider()
        Button(role: .destructive) {
            deleteCandidate = game
        } label: {
            Label("Delete game", systemImage: "trash")
        }
    }

    // MARK: - Actions

    private func refreshLibrary() {
        GamesStore.sharedIOQueue.async { [store] in
            let list = store.libraryGames()
            DispatchQueue.main.async {
                self.games = list
                if list.isEmpty {
                    self.settings.selectedConsole = nil
                    self.isSearching = false
                    self.searchText = ""
                }
            }
        }
    }

    private func launchGame(_ game: LibraryGame, continueGame: Bool) {
        if isSearching {
            settings.selectedConsole = nil
            searchText = ""
            isSearching = false
        }
        activeLaunch = GameLaunchRequest(game: game, continueGame: continueGame)
    }

    private func deleteGame(_ game: LibraryGame) {
        GamesStore.sharedIOQueue.async { [store] in
            do {
                try game.files.migrate(library: store.list())
                try game.files.delete()
                DispatchQueue.main.async {
                    self.refreshLibrary()
                }
            } catch {
                DispatchQueue.main.async {
                    self.presentError(title: "Couldn’t delete game", message: error.localizedDescription)
                }
            }
        }
    }

    private func importURLs(_ urls: [URL]) {
        guard !urls.isEmpty else { return }
        GamesStore.sharedIOQueue.async { [store] in
            var added: [URL] = []
            var firstError: Error?
            for url in urls {
                do {
                    let imported = try store.importFile(at: url)
                    added.append(contentsOf: imported)
                } catch {
                    if firstError == nil { firstError = error }
                }
            }

            let updatedList = store.libraryGames()
            DispatchQueue.main.async {
                self.games = updatedList
                if !added.isEmpty {
                    self.settings.selectedConsole = nil
                    self.isSearching = false
                    self.searchText = ""
                }

                if let err = firstError, added.isEmpty {
                    if err is ImportTooLargeError {
                        self.presentError(
                            title: "File too large",
                            message: "That file or ZIP archive exceeds BitCaster’s import size limit. Try adding fewer games at once."
                        )
                    } else {
                        self.presentError(
                            title: "Couldn’t import file",
                            message: "Pick a valid .nes, .gb, .gbc, or .zip file containing supported games."
                        )
                    }
                    return
                }

                if added.isEmpty {
                    self.presentError(
                        title: "No supported games found",
                        message: "Pick a .nes, .gb, .gbc, or .zip file."
                    )
                } else if added.count == 1, let firstURL = added.first {
                    let libraryGame = LibraryGame(files: store.files(for: firstURL))
                    self.launchGame(libraryGame, continueGame: false)
                } else {
                    self.showToast("Added \(added.count) games")
                }
            }
        }
    }

    private func presentError(title: String, message: String) {
        alertTitle = title
        alertMessage = message
        showAlert = true
    }

    private func showToast(_ text: String) {
        withAnimation {
            toastMessage = text
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 2.2) {
            withAnimation {
                if toastMessage == text {
                    toastMessage = nil
                }
            }
        }
    }
}

// MARK: - System Filter Carousel (ported from SystemCarousel.kt)

public struct SystemCarouselView: View {
    @Binding public var selected: Console?

    private let systems: [Console?] = [nil, .nes, .gameBoy]

    public init(selected: Binding<Console?>) {
        self._selected = selected
    }

    private var currentIndex: Int {
        systems.firstIndex(of: selected) ?? 0
    }

    public var body: some View {
        ZStack {
            // Recessed carousel well with soft central radial halo
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(AstraTheme.carouselBackground)

            RadialGradient(
                colors: [Color(argb: 0x384C7298), Color.clear],
                center: .center,
                startRadius: 4,
                endRadius: 105
            )
            .allowsHitTesting(false)

            VStack(spacing: 4) {
                HStack(spacing: 0) {
                    ForEach(-1...1, id: \.self) { step in
                        let idx = (currentIndex + step + systems.count) % systems.count
                        let item = systems[idx]
                        let isCenter = (step == 0)

                        Button {
                            if step != 0 {
                                withAnimation(.easeOut(duration: 0.18)) {
                                    selected = item
                                }
                            }
                        } label: {
                            SystemCardCanvas(system: item, isCenter: isCenter)
                                .frame(maxWidth: .infinity, maxHeight: .infinity)
                        }
                        .buttonStyle(.plain)
                        .frame(maxWidth: .infinity)
                        .layoutPriority(isCenter ? 1.5 : 1.0)
                        .accessibilityLabel(item?.label ?? "All systems")
                    }
                }

                // Mint pill + dots indicator
                HStack(spacing: 8) {
                    ForEach(0..<systems.count, id: \.self) { i in
                        if i == currentIndex {
                            Capsule()
                                .fill(AstraTheme.mint)
                                .frame(width: 14, height: 4)
                        } else {
                            Circle()
                                .fill(Color(argb: 0xFF787597))
                                .frame(width: 4, height: 4)
                        }
                    }
                }
                .padding(.bottom, 7)
            }
        }
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .stroke(AstraTheme.carouselBorder, lineWidth: 1)
        )
        .gesture(
            DragGesture(minimumDistance: 24)
                .onEnded { value in
                    let dx = value.translation.width
                    guard abs(dx) > 28 else { return }
                    let step = dx < 0 ? 1 : -1
                    withAnimation(.easeOut(duration: 0.18)) {
                        selected = systems[(currentIndex + step + systems.count) % systems.count]
                    }
                }
        )
    }
}

private struct SystemCardCanvas: View {
    let system: Console?
    let isCenter: Bool

    var body: some View {
        Canvas { ctx, size in
            let w = size.width
            let h = size.height
            let textSize: CGFloat = isCenter ? 16 : 11.5
            let scale = min((w - 8) / 120, (h - textSize - 10) / 80, isCenter ? 1.05 : 0.62)
            let cy = h / 2 - textSize * 0.55

            var c = ctx
            c.translateBy(x: w / 2, y: cy)
            c.scaleBy(x: scale, y: scale)

            switch system {
            case .nes:
                drawNES(in: &c)
            case .gameBoy:
                drawHandheld(in: &c)
            case nil:
                var nesCtx = c
                nesCtx.translateBy(x: 10, y: -7)
                nesCtx.scaleBy(x: 0.8, y: 0.8)
                nesCtx.rotate(by: .degrees(10))
                drawNES(in: &nesCtx)

                var gbCtx = c
                gbCtx.translateBy(x: -9, y: 6)
                gbCtx.scaleBy(x: 0.75, y: 0.75)
                gbCtx.rotate(by: .degrees(-12))
                drawHandheld(in: &gbCtx)
            }

            let title = system?.label ?? "All systems"
            ctx.draw(
                Text(title)
                    .font(AstraTheme.hardwareLabel(textSize, weight: .bold))
                    .foregroundColor(isCenter ? .white : Color(argb: 0xFFC4C1D6)),
                at: CGPoint(x: w / 2, y: cy + 40 * scale + textSize * 0.55)
            )

            if !isCenter {
                ctx.fill(Path(CGRect(origin: .zero, size: size)), with: .color(Color(argb: 0x510C0C1B)))
            }
        }
    }

    private func drawCross(in ctx: inout GraphicsContext, x: CGFloat, y: CGFloat, s: CGFloat) {
        var c = ctx
        c.translateBy(x: x, y: y)
        c.scaleBy(x: s, y: s)
        c.fill(Path(roundedRect: CGRect(x: -13, y: -4, width: 26, height: 8), cornerRadius: 1), with: .color(Color(argb: 0xFF121222)))
        c.fill(Path(roundedRect: CGRect(x: -4, y: -13, width: 8, height: 26), cornerRadius: 1), with: .color(Color(argb: 0xFF121222)))
        c.fill(Path(ellipseIn: CGRect(x: -2.5, y: -2.5, width: 5, height: 5)), with: .color(Color(argb: 0xFF424050)))
    }

    private func drawNES(in ctx: inout GraphicsContext) {
        ctx.fill(Path(roundedRect: CGRect(x: -56, y: -24, width: 112, height: 54), cornerRadius: 5), with: .color(Color(argb: 0xFF79768B)))
        ctx.fill(Path(roundedRect: CGRect(x: -56, y: -27, width: 112, height: 54), cornerRadius: 5), with: .color(Color(argb: 0xFFE5E3EC)))
        ctx.fill(Path(roundedRect: CGRect(x: -52, y: -18, width: 104, height: 41), cornerRadius: 2), with: .color(Color(argb: 0xFF2D293E)))
        drawCross(in: &ctx, x: -34, y: 3, s: 1)
        for i in 0..<2 {
            let fi = CGFloat(i)
            ctx.fill(Path(roundedRect: CGRect(x: -16, y: -15 + fi * 6, width: 31, height: 4), cornerRadius: 2), with: .color(Color(argb: 0xFF83808B)))
            ctx.fill(Path(roundedRect: CGRect(x: -16, y: 11 + fi * 6, width: 31, height: 4), cornerRadius: 2), with: .color(Color(argb: 0xFF83808B)))
            ctx.fill(Path(ellipseIn: CGRect(x: 26 + fi * 17 - 7, y: 0, width: 14, height: 14)), with: .color(Color(argb: 0xFFFF526B)))
        }
        ctx.fill(Path(roundedRect: CGRect(x: -16, y: -3, width: 31, height: 11), cornerRadius: 2), with: .color(Color(argb: 0xFFDAD8E3)))
        for i in 0..<2 {
            ctx.fill(Path(roundedRect: CGRect(x: -11 + CGFloat(i) * 13, y: 1, width: 8, height: 3), cornerRadius: 1), with: .color(Color(argb: 0xFF242331)))
        }
        ctx.fill(Path(roundedRect: CGRect(x: 20, y: -13, width: 28, height: 3), cornerRadius: 1), with: .color(Color(argb: 0xFFFF526B)))
    }

    private func drawHandheld(in ctx: inout GraphicsContext) {
        ctx.fill(Path(roundedRect: CGRect(x: -21, y: -34, width: 44, height: 74), cornerRadius: 6), with: .color(Color(argb: 0xFF858195)))
        ctx.fill(Path(roundedRect: CGRect(x: -23, y: -37, width: 44, height: 74), cornerRadius: 6), with: .color(Color(argb: 0xFFE5E3EC)))
        ctx.fill(Path(roundedRect: CGRect(x: -19, y: -31, width: 36, height: 30), cornerRadius: 4), with: .color(Color(argb: 0xFF565567)))
        ctx.fill(Path(roundedRect: CGRect(x: -13, y: -28, width: 24, height: 23), cornerRadius: 1), with: .color(Color(argb: 0xFFA0AD67)))
        ctx.fill(Path(roundedRect: CGRect(x: -11, y: -26, width: 20, height: 19), cornerRadius: 1), with: .color(Color(argb: 0xFFBFDA81)))
        ctx.fill(Path(ellipseIn: CGRect(x: -17, y: -20, width: 2, height: 2)), with: .color(Color(argb: 0xFFFF6473)))
        drawCross(in: &ctx, x: -12, y: 12, s: 0.56)
        for i in 0..<2 {
            let fi = CGFloat(i)
            ctx.fill(Path(ellipseIn: CGRect(x: 6 + fi * 8 - 3.5, y: 15 - fi * 5 - 3.5, width: 7, height: 7)), with: .color(Color(argb: 0xFFD6356C)))
            ctx.fill(Path(roundedRect: CGRect(x: -8 + fi * 9, y: 25, width: 6, height: 2), cornerRadius: 1), with: .color(Color(argb: 0xFF656074)))
        }
    }
}
