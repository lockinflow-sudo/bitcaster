import SwiftUI
import BitCasterCore
#if os(iOS)
import UIKit
#elseif os(macOS)
import AppKit
#endif

// MARK: - Cross-Platform Thumbnail Loader

enum CartridgeArtLoader {
    static func loadImage(from url: URL) -> Image? {
        guard FileManager.default.fileExists(atPath: url.path),
              let data = try? Data(contentsOf: url) else {
            return nil
        }
        #if os(iOS)
        guard let uiImage = UIImage(data: data) else { return nil }
        return Image(uiImage: uiImage)
        #elseif os(macOS)
        guard let nsImage = NSImage(data: data) else { return nil }
        return Image(nsImage: nsImage)
        #endif
    }
}

// MARK: - Cartridge Card View (matches HomeHardware.kt ContactStrip)

/// Drawn retro NES / Game Boy / GBC cartridge seated inside an edge-connector socket
/// with gold contact pins, sculpted plastic grip ribs, label art thumbnail (when saved),
/// console badge, resume glow, and press-to-seat animation.
public struct CartridgeView: View {
    public let game: LibraryGame
    public let isResume: Bool
    public let onLaunch: () -> Void
    public let onOptions: () -> Void

    @ViewState private var isPressing = false
    @ViewState private var isSeating = false

    public init(
        game: LibraryGame,
        isResume: Bool = false,
        onLaunch: @escaping () -> Void,
        onOptions: @escaping () -> Void
    ) {
        self.game = game
        self.isResume = isResume
        self.onLaunch = onLaunch
        self.onOptions = onOptions
    }

    private var isHandheld: Bool {
        game.console == .gameBoy
    }

    private var artImage: Image? {
        CartridgeArtLoader.loadImage(from: game.files.art)
    }

    public var body: some View {
        GeometryReader { geo in
            let fullWidth = geo.size.width
            let socketWidth: CGFloat = isHandheld
                ? min(fullWidth, max(220, fullWidth * 0.72))
                : fullWidth
            let socketHeight: CGFloat = isHandheld ? 64 : 74

            ZStack {
                // Horizontal PCB trace lines flanking handheld cartridges (matches ContactStrip.dispatchDraw)
                if isHandheld {
                    let edge = max(0, (fullWidth - socketWidth) / 2)
                    Canvas { ctx, size in
                        for i in -1...1 {
                            let y = size.height / 2 + CGFloat(i) * 5
                            if edge > 8 {
                                var leftLine = Path()
                                leftLine.move(to: CGPoint(x: 4, y: y))
                                leftLine.addLine(to: CGPoint(x: edge, y: y))
                                ctx.stroke(leftLine, with: .color(Color(argb: 0x749788C7)), lineWidth: 1)

                                var rightLine = Path()
                                rightLine.move(to: CGPoint(x: size.width - edge, y: y))
                                rightLine.addLine(to: CGPoint(x: size.width - 4, y: y))
                                ctx.stroke(rightLine, with: .color(Color(argb: 0x749788C7)), lineWidth: 1)
                            }
                        }
                    }
                    .allowsHitTesting(false)
                }

                // Socket housing + gold contact pins + seated cartridge face
                ZStack(alignment: .bottom) {
                    // Socket recess
                    RoundedRectangle(cornerRadius: 11, style: .continuous)
                        .fill(AstraTheme.socketBackground)

                    // Gold edge-connector contact teeth along bottom
                    Canvas { ctx, size in
                        let pinCount = max(8, Int(size.width / 12))
                        for i in 0..<pinCount {
                            let x = size.width / 2 - CGFloat(pinCount) * 3 + CGFloat(i) * 6
                            let pin = Path(roundedRect: CGRect(x: x, y: size.height - 10, width: 3, height: 7.5), cornerRadius: 0.4)
                            ctx.fill(pin, with: .color(AstraTheme.goldPin))
                        }
                    }
                    .allowsHitTesting(false)

                    // Cartridge face (sinks smoothly into socket on launch)
                    cartridgeFace(width: socketWidth - 8, height: socketHeight - 14)
                        .padding(.top, 4)
                        .padding(.horizontal, 4)
                        .padding(.bottom, 10)
                        .offset(y: isSeating ? socketHeight : (isPressing ? 4 : 0))
                        .animation(.easeIn(duration: 0.2), value: isSeating)
                        .animation(.easeOut(duration: 0.08), value: isPressing)
                }
                .frame(width: socketWidth, height: socketHeight)
                .clipShape(RoundedRectangle(cornerRadius: 11, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 11, style: .continuous)
                        .stroke(isResume ? AstraTheme.mint : AstraTheme.socketBorder, lineWidth: isResume ? 1.5 : 1)
                )
                .shadow(
                    color: isResume ? AstraTheme.mint.opacity(0.32) : Color.black.opacity(0.35),
                    radius: isResume ? 10 : 4,
                    y: isResume ? 0 : 2
                )
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .frame(height: isHandheld ? 72 : 80)
    }

    @ViewBuilder
    private func cartridgeFace(width: CGFloat, height: CGFloat) -> some View {
        let leftInset: CGFloat = isHandheld ? 20 : 27
        let rightButtonWidth: CGFloat = 42

        ZStack {
            // Plastic cartridge shell & grip ribs & label recess
            Canvas { ctx, size in
                let w = size.width
                let h = size.height
                let bodyRect = CGRect(origin: .zero, size: size)

                let plasticColors: [Color] = isHandheld
                    ? [Color(argb: 0xFFECE8F5), Color(argb: 0xFFAAA6BC), Color(argb: 0xFF716C89)]
                    : [Color(argb: 0xFF78748B), Color(argb: 0xFF493F63), Color(argb: 0xFF25243B)]

                ctx.fill(
                    Path(roundedRect: bodyRect, cornerRadius: 8),
                    with: .linearGradient(
                        Gradient(colors: plasticColors),
                        startPoint: .zero,
                        endPoint: CGPoint(x: 0, y: h)
                    )
                )
                ctx.stroke(
                    Path(roundedRect: bodyRect.insetBy(dx: 0.6, dy: 0.6), cornerRadius: 8),
                    with: .color(Color(argb: 0xFFBAB5CE)),
                    lineWidth: 1.2
                )

                // Left grip notches (5 horizontal ribs)
                for i in 0..<5 {
                    let y = h / 2 - 15 + CGFloat(i) * 7
                    let rib = Path(roundedRect: CGRect(x: 6, y: y, width: max(4, leftInset - 12), height: 3), cornerRadius: 1.5)
                    ctx.fill(rib, with: .color(isHandheld ? Color(argb: 0xFF68647A) : Color(argb: 0xFF151229)))
                }

                // Label recess border
                let labelOuter = CGRect(x: leftInset - 3, y: 2, width: max(20, w - leftInset - rightButtonWidth + 3), height: max(12, h - 4))
                ctx.fill(Path(roundedRect: labelOuter, cornerRadius: 6), with: .color(Color(argb: 0xFF100E24)))

                // Colored cartridge sticker label (sky blue for GB/GBC, lavender for NES)
                let labelInner = CGRect(x: leftInset, y: 5, width: max(16, w - leftInset - rightButtonWidth - 3), height: max(8, h - 10))
                let stickerColor = isHandheld ? Color(argb: 0xFF83DCFF) : Color(argb: 0xFFB69AFF)
                ctx.fill(Path(roundedRect: labelInner, cornerRadius: 4), with: .color(stickerColor))

                // Diagonal speed stripes on right edge of sticker
                var stripeCtx = ctx
                stripeCtx.clip(to: Path(roundedRect: labelInner, cornerRadius: 4))
                for i in 0..<4 {
                    let x = labelInner.maxX - 4 - CGFloat(i) * 6
                    var stripe = Path()
                    stripe.move(to: CGPoint(x: x, y: labelInner.minY))
                    stripe.addLine(to: CGPoint(x: x - 18, y: labelInner.maxY))
                    stripeCtx.stroke(stripe, with: .color(Color(argb: 0x2E151125)), lineWidth: 3)
                }
            }

            // Interactive content row: main tap zone + trailing ⋮ menu button
            HStack(spacing: 0) {
                Button {
                    triggerLaunch()
                } label: {
                    HStack(spacing: 8) {
                        // Optional saved screenshot label art thumbnail
                        if let art = artImage {
                            art
                                .resizable()
                                .interpolation(.none)
                                .aspectRatio(contentMode: .fill)
                                .frame(width: isHandheld ? 32 : 38, height: isHandheld ? 30 : 38)
                                .clipShape(RoundedRectangle(cornerRadius: 3, style: .continuous))
                                .overlay(
                                    RoundedRectangle(cornerRadius: 3, style: .continuous)
                                        .stroke(Color(argb: 0xFF171329).opacity(0.45), lineWidth: 1)
                                )
                        }

                        VStack(alignment: .leading, spacing: 1) {
                            Text(game.title.uppercased())
                                .font(.system(size: isHandheld ? 14 : 16, weight: .heavy, design: .rounded))
                                .foregroundColor(AstraTheme.cartridgeDarkText)
                                .lineLimit(1)
                                .truncationMode(.tail)

                            HStack(spacing: 6) {
                                Text(game.badge)
                                    .font(AstraTheme.mono(10.5, weight: .bold))
                                    .foregroundColor(Color(argb: 0xFF231B36))
                                    .tracking(0.8)

                                if game.saved && !isResume {
                                    Text("• SAVED")
                                        .font(AstraTheme.mono(9.5, weight: .bold))
                                        .foregroundColor(Color(argb: 0xFF1F3B36))
                                }
                            }
                        }

                        Spacer(minLength: 4)
                    }
                    .padding(.leading, leftInset + 8)
                    .padding(.trailing, 8)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("\(isResume ? "Resume" : "Play") \(game.title), \(game.badge)")

                Button {
                    onOptions()
                } label: {
                    Image(systemName: "ellipsis")
                        .rotationEffect(.degrees(90))
                        .font(.system(size: 17, weight: .bold))
                        .foregroundColor(isHandheld ? AstraTheme.cartridgeDarkText : .white)
                        .frame(width: rightButtonWidth, height: height)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Options for \(game.title)")
            }
        }
        .frame(width: width, height: height)
    }

    private func triggerLaunch() {
        guard !isSeating else { return }
        isPressing = true
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.05) {
            isSeating = true
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.22) {
            onLaunch()
            isPressing = false
            isSeating = false
        }
    }
}
