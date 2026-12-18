import SwiftUI

/// Property-wrapper alias for `SwiftUI.State<Value>` so SwiftUI views build cleanly both in Xcode
/// and with standalone Apple Command Line Tools (where newer SDKs omit the `SwiftUIMacros` plugin).
public typealias ViewState<Value> = SwiftUI.State<Value>

// MARK: - Color Hex Helpers

public extension Color {
    /// Creates a SwiftUI Color from an Android-style `0xAARRGGBB` integer.
    init(argb: UInt32) {
        let a = Double((argb >> 24) & 0xFF) / 255.0
        let r = Double((argb >> 16) & 0xFF) / 255.0
        let g = Double((argb >> 8) & 0xFF) / 255.0
        let b = Double(argb & 0xFF) / 255.0
        self.init(.sRGB, red: r, green: g, blue: b, opacity: a)
    }

    /// Creates an opaque SwiftUI Color from a `0xRRGGBB` integer.
    init(rgb: UInt32, opacity: Double = 1.0) {
        let r = Double((rgb >> 16) & 0xFF) / 255.0
        let g = Double((rgb >> 8) & 0xFF) / 255.0
        let b = Double(rgb & 0xFF) / 255.0
        self.init(.sRGB, red: r, green: g, blue: b, opacity: opacity)
    }
}

// MARK: - Astra Player Palette

public enum AstraPlayer: String, CaseIterable, Sendable {
    case p1 = "P1"
    case p2 = "P2"
    case p3 = "P3"
    case p4 = "P4"

    public var argb: UInt32 {
        switch self {
        case .p1: return 0xFF62FFE0
        case .p2: return 0xFFFF8566
        case .p3: return 0xFFFFD857
        case .p4: return 0xFFC7A2FF
        }
    }

    public var color: Color { Color(argb: argb) }
}

// MARK: - Astra Theme Constants

public enum AstraTheme {
    // Primary accents
    public static let mint = Color(argb: 0xFF62FFE0)
    public static let amber = Color(argb: 0xFFFFD857)
    public static let coral = Color(argb: 0xFFFF8566)
    public static let violet = Color(argb: 0xFFC7A2FF)
    public static let muted = Color(argb: 0xFFC3BBDF)
    public static let danger = Color(argb: 0xFFFFA19E)

    // Surfaces
    public static let boardBase = Color(argb: 0xFF221F40)
    public static let panel = Color(argb: 0xFF211B38)
    public static let sheetBackground = Color(argb: 0xFF18142B)
    public static let sheetBorder = Color(argb: 0xFF63548B)
    public static let housingTop = Color(argb: 0xFF212234)
    public static let housingBottom = Color(argb: 0xFF0C0D18)
    public static let housingBorder = Color(argb: 0xFF8C80AC)
    public static let searchBackground = Color(argb: 0xFF0B0A16)
    public static let searchBorder = Color(argb: 0xFF514E6B)
    public static let carouselBackground = Color(argb: 0xFF0C0C1B)
    public static let carouselBorder = Color(argb: 0xFF49455F)
    public static let socketBackground = Color(argb: 0xFF050411)
    public static let socketBorder = Color(argb: 0xFFB5A2FA)
    public static let goldPin = Color(argb: 0xFFDDA762)
    public static let darkInk = Color(argb: 0xFF092735)
    public static let cartridgeDarkText = Color(argb: 0xFF171329)

    // Button A (glossy teal)
    public static let buttonATop = Color(argb: 0xFFBCFFEF)
    public static let buttonAMid = Color(argb: 0xFF33E2C8)
    public static let buttonALow = Color(argb: 0xFF0A958E)
    public static let buttonABase = Color(argb: 0xFF004A4E)

    // Button B (glossy violet)
    public static let buttonBTop = Color(argb: 0xFFE4D6FF)
    public static let buttonBMid = Color(argb: 0xFF997DFF)
    public static let buttonBLow = Color(argb: 0xFF6741DC)
    public static let buttonBBase = Color(argb: 0xFF341778)

    // Typography helpers
    public static func hardwareLabel(_ size: CGFloat, weight: Font.Weight = .bold) -> Font {
        .system(size: size, weight: weight, design: .rounded)
    }

    public static func mono(_ size: CGFloat, weight: Font.Weight = .bold) -> Font {
        .system(size: size, weight: weight, design: .monospaced)
    }

    // Shell corner math (ported from Circuit.kt Shell)
    public static let fallbackCorner: CGFloat = 36

    public static func screwInset(corner: CGFloat = fallbackCorner) -> CGFloat {
        corner <= 26 ? 23 : corner - (corner - 23) / 1.4142
    }

    public static func cornerClear(corner: CGFloat = fallbackCorner) -> CGFloat {
        screwInset(corner: corner) + 15
    }

    // Gradients
    public static let housingGradient = LinearGradient(
        colors: [housingTop, housingBottom],
        startPoint: .top,
        endPoint: .bottom
    )

    public static let primaryKeyGradient = LinearGradient(
        colors: [Color(argb: 0xFFADFFF1), mint, Color(argb: 0xFF36CFBC)],
        startPoint: .top,
        endPoint: .bottom
    )

    public static let secondaryKeyGradient = LinearGradient(
        colors: [Color(argb: 0xFF524E69), Color(argb: 0xFF363348), Color(argb: 0xFF272538)],
        startPoint: .top,
        endPoint: .bottom
    )
}

// MARK: - Housing Card Modifier

public struct AstraHousingModifier: ViewModifier {
    public var cornerRadius: CGFloat
    public init(cornerRadius: CGFloat = 21) {
        self.cornerRadius = cornerRadius
    }

    public func body(content: Content) -> some View {
        content
            .background(
                RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                    .fill(AstraTheme.housingGradient)
            )
            .overlay(
                RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                    .stroke(AstraTheme.housingBorder, lineWidth: 1)
            )
    }
}

public extension View {
    func astraHousing(cornerRadius: CGFloat = 21) -> some View {
        modifier(AstraHousingModifier(cornerRadius: cornerRadius))
    }

    /// Cross-version `onChange` helper supporting iOS 16 and macOS 14+ with zero deprecation warnings.
    @ViewBuilder
    func onValueChange<V: Equatable>(of value: V, perform action: @escaping (V) -> Void) -> some View {
        if #available(iOS 17.0, macOS 14.0, *) {
            self.onChange(of: value) { _, newValue in
                action(newValue)
            }
        } else {
            self.onChange(of: value, perform: action)
        }
    }
}

// MARK: - Hardware Button Styles

public struct AstraHardwareButtonStyle: ButtonStyle {
    public var primary: Bool
    public var cornerRadius: CGFloat

    public init(primary: Bool = true, cornerRadius: CGFloat = 12) {
        self.primary = primary
        self.cornerRadius = cornerRadius
    }

    public func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(AstraTheme.hardwareLabel(16, weight: .bold))
            .foregroundColor(primary ? AstraTheme.darkInk : .white)
            .background(
                RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                    .fill(primary ? AstraTheme.primaryKeyGradient : AstraTheme.secondaryKeyGradient)
            )
            .overlay(
                RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                    .stroke(primary ? Color.white : Color(argb: 0xFF8D86A9), lineWidth: 1)
            )
            .shadow(color: .black.opacity(0.35), radius: configuration.isPressed ? 1 : 3, y: configuration.isPressed ? 1 : 2)
            .scaleEffect(configuration.isPressed ? 0.97 : 1.0)
            .animation(.easeOut(duration: 0.1), value: configuration.isPressed)
    }
}

// MARK: - Deterministic Seeded RNG (matches Circuit.kt board stability)

struct SeededGenerator {
    private var state: UInt64

    init(seed: UInt64) {
        self.state = seed == 0 ? 0x9E3779B97F4A7C15 : seed
    }

    mutating func nextFloat() -> CGFloat {
        // SplitMix64 step
        state &+= 0x9E3779B97F4A7C15
        var z = state
        z = (z ^ (z >> 30)) &* 0xBF58476D1CE4E5B9
        z = (z ^ (z >> 27)) &* 0x94D049BB133111EB
        z = z ^ (z >> 31)
        return CGFloat(Double(z & 0x001F_FFFF_FFFF_FFFF) / Double(1 << 53))
    }
}

// MARK: - Astra Shell PCB Canvas

/// Draws BitCaster's translucent atomic-purple resin shell over an illuminated retro PCB,
/// faithfully ported from `Circuit.kt` and `Cartridge.kt` (`Resin`).
public struct AstraShellBackground: View {
    public var dimmed: Bool
    public var padCenterY: CGFloat?
    public var isWide: Bool
    public var padHeight: CGFloat
    public var cornerRadius: CGFloat
    public var speakerCenter: CGPoint?

    public init(
        dimmed: Bool = false,
        padCenterY: CGFloat? = nil,
        isWide: Bool = false,
        padHeight: CGFloat = 136,
        cornerRadius: CGFloat = AstraTheme.fallbackCorner,
        speakerCenter: CGPoint? = nil
    ) {
        self.dimmed = dimmed
        self.padCenterY = padCenterY
        self.isWide = isWide
        self.padHeight = padHeight
        self.cornerRadius = cornerRadius
        self.speakerCenter = speakerCenter
    }

    public var body: some View {
        Canvas { ctx, size in
            AstraShellRenderer.drawBoard(
                in: &ctx,
                size: size,
                padCenterY: padCenterY,
                isWide: isWide,
                padHeight: padHeight,
                corner: cornerRadius,
                speakerCenter: speakerCenter,
                dimmed: dimmed
            )
        }
        .drawingGroup()
    }
}

enum AstraShellRenderer {
    static func drawBoard(
        in ctx: inout GraphicsContext,
        size: CGSize,
        padCenterY: CGFloat?,
        isWide: Bool,
        padHeight: CGFloat,
        corner: CGFloat,
        speakerCenter: CGPoint?,
        dimmed: Bool
    ) {
        let w = size.width
        let h = size.height
        guard w > 1, h > 1 else { return }

        var rng = SeededGenerator(seed: 711)

        // 1. Base PCB board color
        ctx.fill(Path(CGRect(origin: .zero, size: size)), with: .color(Color(argb: 0xFF221F40)))

        // 2. Vertical routed circuit traces
        let traceColor = Color(argb: 0x526F76A1)
        let traceCount = max(1, Int(w / 10))
        for i in 0...traceCount {
            let x = CGFloat(i) * 10
            let turn = rng.nextFloat() * 42 - 21
            let y = h * rng.nextFloat()
            var p = Path()
            p.move(to: CGPoint(x: x, y: 0))
            p.addLine(to: CGPoint(x: x, y: y))
            p.addLine(to: CGPoint(x: x + turn, y: y + 30))
            p.addLine(to: CGPoint(x: x + turn, y: h))
            ctx.stroke(p, with: .color(traceColor), lineWidth: 1.1)
        }

        // 3. Vias and SMD resistors
        let smdCount = min(450, max(12, Int(w * h / 1500)))
        for idx in 0..<smdCount {
            let x = 14 + rng.nextFloat() * max(1, w - 28)
            let y = 14 + rng.nextFloat() * max(1, h - 28)
            if idx % 4 == 0 {
                let circle = Path(ellipseIn: CGRect(x: x - 3.1, y: y - 3.1, width: 6.2, height: 6.2))
                ctx.fill(circle, with: .color(Color(argb: 0xFF0F0B1B)))
                ctx.stroke(circle, with: .color(Color(argb: 0xFFA696AC)), lineWidth: 1)
            } else {
                let body = Path(roundedRect: CGRect(x: x, y: y, width: 9, height: 4), cornerRadius: 0.7)
                ctx.fill(body, with: .color(idx % 2 == 0 ? Color(argb: 0xFF171629) : Color(argb: 0xFFA38E7B)))
                let capL = Path(roundedRect: CGRect(x: x, y: y, width: 2, height: 4), cornerRadius: 0.5)
                let capR = Path(roundedRect: CGRect(x: x + 7, y: y, width: 2, height: 4), cornerRadius: 0.5)
                ctx.fill(capL, with: .color(Color(argb: 0xFFB6ACBB)))
                ctx.fill(capR, with: .color(Color(argb: 0xFFB6ACBB)))
            }
        }

        // 4. Symmetric ribbon bus traces
        let mid = padCenterY ?? (h * 0.65)
        let offset = isWide ? w * 0.40 : w * 0.33
        for sign in [-1.0, 1.0] as [CGFloat] {
            for i in 0...8 {
                let dx = offset - CGFloat(i) * 3.4
                let dy = min(136, max(40, h - mid - 26)) - CGFloat(i) * 3.4
                var bus = Path()
                bus.move(to: CGPoint(x: w / 2, y: mid + dy))
                bus.addLine(to: CGPoint(x: w / 2 + sign * (dx - 35), y: mid + dy))
                bus.addLine(to: CGPoint(x: w / 2 + sign * dx, y: mid + dy - 35))
                bus.addLine(to: CGPoint(x: w / 2 + sign * dx, y: mid - 88))
                bus.addLine(to: CGPoint(x: w / 2 + sign * (dx - 34), y: mid - 122))
                ctx.stroke(bus, with: .color(i % 3 == 0 ? Color(argb: 0xFFBCAAA9) : Color(argb: 0xFF928CC3)), lineWidth: 1)
                let vx = w / 2 + sign * (dx - 34)
                let vy = mid - 122
                ctx.fill(Path(ellipseIn: CGRect(x: vx - 2, y: vy - 2, width: 4, height: 4)), with: .color(Color(argb: 0xFF161621)))
            }
        }

        // 5. Two IC chips
        drawChip(in: &ctx, x: 38, y: mid - 144, w: 54, h: 36)
        drawChip(in: &ctx, x: w - 78, y: mid + 72, w: 40, h: 34)

        // 6. Bottom edge connector gold fingers (29 pins)
        for i in 0..<29 {
            let pin = Path(roundedRect: CGRect(x: w / 2 - 84 + CGFloat(i) * 6, y: h - 23, width: 3, height: 8), cornerRadius: 0.5)
            ctx.fill(pin, with: .color(Color(argb: 0xFFEFB688)))
        }

        // 7. Four internal standoff rings
        let socketOffset = (padCenterY == nil || isWide) ? 95 : (padHeight / 2 + 28)
        for sx in [33, w - 33] {
            for sy in [mid - socketOffset, mid + socketOffset] {
                let outer = Path(ellipseIn: CGRect(x: sx - 10, y: sy - 10, width: 20, height: 20))
                ctx.fill(outer, with: .color(Color(argb: 0xFF131122)))
                ctx.stroke(outer, with: .color(Color(argb: 0xFFB0A3F0)), lineWidth: 1.5)
                let inner = Path(ellipseIn: CGRect(x: sx - 7.5, y: sy - 7.5, width: 15, height: 15))
                ctx.fill(
                    inner,
                    with: .linearGradient(
                        Gradient(colors: [Color(argb: 0xFF515370), Color(argb: 0xFF0C0D1D)]),
                        startPoint: CGPoint(x: sx, y: sy - 7),
                        endPoint: CGPoint(x: sx, y: sy + 8)
                    )
                )
                let pin = Path(ellipseIn: CGRect(x: sx - 3.8, y: sy - 3.8, width: 7.6, height: 7.6))
                ctx.fill(pin, with: .color(Color(argb: 0xFFC1AAB6)))
            }
        }

        // 8. Translucent atomic purple resin overlays
        let fullRect = Path(CGRect(origin: .zero, size: size))
        ctx.fill(
            fullRect,
            with: .linearGradient(
                Gradient(colors: [
                    Color(argb: 0x7A734CE7),
                    Color(argb: 0x72332064),
                    Color(argb: 0x75403267),
                    Color(argb: 0x75100C2C),
                ]),
                startPoint: .zero,
                endPoint: CGPoint(x: 0, y: h)
            )
        )
        ctx.fill(
            fullRect,
            with: .linearGradient(
                Gradient(colors: [
                    Color(argb: 0x30D0B5FF),
                    Color(argb: 0x02FFFFFF),
                    Color(argb: 0x30130021),
                    Color(argb: 0x129986FF),
                    Color(argb: 0x32BB83FF),
                ]),
                startPoint: .zero,
                endPoint: CGPoint(x: w, y: 0)
            )
        )

        // 9. Side purple glows + acrylic edge bevels
        for edge in [0, w] as [CGFloat] {
            drawRadialGlow(in: &ctx, center: CGPoint(x: edge, y: h * 0.43), radius: 160, color: Color(argb: 0x889959FF))
            drawRadialGlow(in: &ctx, center: CGPoint(x: edge, y: h * 0.75), radius: 120, color: Color(argb: 0x996333EF))
            let inner: CGFloat = edge == 0 ? 24 : w - 24
            let edgeRect = Path(CGRect(x: min(edge, inner), y: 0, width: 24, height: h))
            ctx.fill(
                edgeRect,
                with: .linearGradient(
                    Gradient(colors: [Color(argb: 0x99170938), Color(argb: 0x50BB90FF), Color(argb: 0x008B56D9)]),
                    startPoint: CGPoint(x: edge, y: 0),
                    endPoint: CGPoint(x: inner, y: 0)
                )
            )
        }

        // 10. Outer lavender rim & inner shadow rim
        let outerRim = Path(roundedRect: CGRect(x: 3, y: 3, width: max(1, w - 6), height: max(1, h - 6)), cornerRadius: max(corner - 3, 12))
        ctx.stroke(outerRim, with: .color(Color(argb: 0x66DFD0FF)), lineWidth: 3)
        let innerRim = Path(roundedRect: CGRect(x: 10, y: 10, width: max(1, w - 20), height: max(1, h - 20)), cornerRadius: max(corner - 10, 8))
        ctx.stroke(innerRim, with: .color(Color(argb: 0x7D0B0729)), lineWidth: 3)

        // 11. Four corner Phillips screws
        let k = AstraTheme.screwInset(corner: corner)
        for bx in [k, w - k] {
            for by in [k, h - k] {
                drawBolt(in: &ctx, center: CGPoint(x: bx, y: by))
            }
        }

        // 12. Optional landscape speaker grille
        if let sp = speakerCenter {
            for i in -3...3 {
                let sw = 46 - CGFloat(abs(i)) * 9
                let rect = CGRect(x: sp.x - sw / 2, y: sp.y + CGFloat(i) * 7 - 2.2, width: sw, height: 4.4)
                let slot = Path(roundedRect: rect, cornerRadius: 2.2)
                ctx.fill(slot, with: .color(Color(argb: 0xFF100A23)))
                ctx.stroke(slot, with: .color(Color(argb: 0xFF8A75C6)), lineWidth: 1)
            }
        }

        // 13. Library dim wash (matches Resin.kt)
        if dimmed {
            ctx.fill(fullRect, with: .color(Color(argb: 0x27100C24)))
        }
    }

    static func drawChip(in ctx: inout GraphicsContext, x: CGFloat, y: CGFloat, w: CGFloat, h: CGFloat) {
        ctx.fill(Path(roundedRect: CGRect(x: x, y: y, width: w, height: h), cornerRadius: 3), with: .color(Color(argb: 0xFF080817)))
        ctx.fill(Path(roundedRect: CGRect(x: x + 3, y: y + 3, width: w - 6, height: h - 6), cornerRadius: 2), with: .color(Color(argb: 0xFF242339)))
        ctx.fill(Path(ellipseIn: CGRect(x: x + 6, y: y + 6, width: 4, height: 4)), with: .color(Color(argb: 0xFF696881)))
        let hPins = max(1, Int(w / 5))
        for i in 1..<hPins {
            for py in [y - 5, y + h] {
                ctx.fill(Path(roundedRect: CGRect(x: x + 5 * CGFloat(i), y: py, width: 2.6, height: 5), cornerRadius: 0.45), with: .color(Color(argb: 0xFFA79FAC)))
            }
        }
        let vPins = max(1, Int(h / 5))
        for i in 1..<vPins {
            for px in [x - 5, x + w] {
                ctx.fill(Path(roundedRect: CGRect(x: px, y: y + 5 * CGFloat(i), width: 5, height: 2.6), cornerRadius: 0.45), with: .color(Color(argb: 0xFF948EA2)))
            }
        }
    }

    static func drawBolt(in ctx: inout GraphicsContext, center: CGPoint) {
        let outer = Path(ellipseIn: CGRect(x: center.x - 11, y: center.y - 11, width: 22, height: 22))
        ctx.fill(outer, with: .color(Color(argb: 0x44998BE1)))
        ctx.stroke(outer, with: .color(Color(argb: 0x77C3A2FC)), lineWidth: 1)

        let shadow = Path(ellipseIn: CGRect(x: center.x - 7.8, y: center.y - 6.8, width: 15.6, height: 15.6))
        ctx.fill(shadow, with: .color(Color(argb: 0x99000000)))

        let head = Path(ellipseIn: CGRect(x: center.x - 6, y: center.y - 6, width: 12, height: 12))
        ctx.fill(
            head,
            with: .linearGradient(
                Gradient(colors: [
                    Color(argb: 0xFFE1E1EE),
                    Color(argb: 0xFF575765),
                    Color(argb: 0xFF98949C),
                    Color(argb: 0xFF303039),
                ]),
                startPoint: CGPoint(x: center.x, y: center.y - 6),
                endPoint: CGPoint(x: center.x, y: center.y + 6)
            )
        )

        var slotCtx = ctx
        slotCtx.translateBy(x: center.x, y: center.y)
        let angle = Angle.degrees(Double((center.x * center.y).truncatingRemainder(dividingBy: 85)))
        slotCtx.rotate(by: angle)
        let slotH = Path(roundedRect: CGRect(x: -4, y: -1, width: 8, height: 2), cornerRadius: 0.4)
        let slotV = Path(roundedRect: CGRect(x: -1, y: -4, width: 2, height: 8), cornerRadius: 0.4)
        slotCtx.fill(slotH, with: .color(Color(argb: 0xFF17161F)))
        slotCtx.fill(slotV, with: .color(Color(argb: 0xFF17161F)))
    }

    static func drawRadialGlow(in ctx: inout GraphicsContext, center: CGPoint, radius: CGFloat, color: Color) {
        let rect = CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2)
        ctx.fill(
            Path(ellipseIn: rect),
            with: .radialGradient(
                Gradient(colors: [color, color.opacity(0)]),
                center: center,
                startRadius: 0,
                endRadius: radius
            )
        )
    }

    /// Draws the BitCaster BC trace mark centered on `center` with letter height `height`.
    static func drawBitCasterMark(in ctx: inout GraphicsContext, center: CGPoint, height: CGFloat) {
        let scale = height / 36.0
        var c = ctx
        c.translateBy(x: center.x, y: center.y)
        c.scaleBy(x: scale, y: scale)
        c.translateBy(x: -49.5, y: -50.0)

        var bc = Path()
        // B stem
        bc.move(to: CGPoint(x: 25, y: 35))
        bc.addLine(to: CGPoint(x: 25, y: 65))
        // B top loop
        bc.move(to: CGPoint(x: 25, y: 35))
        bc.addLine(to: CGPoint(x: 39, y: 35))
        bc.addLine(to: CGPoint(x: 43, y: 39))
        bc.addLine(to: CGPoint(x: 43, y: 46))
        bc.addLine(to: CGPoint(x: 39, y: 50))
        bc.addLine(to: CGPoint(x: 25, y: 50))
        // B bottom loop
        bc.move(to: CGPoint(x: 25, y: 50))
        bc.addLine(to: CGPoint(x: 40, y: 50))
        bc.addLine(to: CGPoint(x: 44, y: 54))
        bc.addLine(to: CGPoint(x: 44, y: 61))
        bc.addLine(to: CGPoint(x: 40, y: 65))
        bc.addLine(to: CGPoint(x: 25, y: 65))
        // C
        bc.move(to: CGPoint(x: 74, y: 35))
        bc.addLine(to: CGPoint(x: 59, y: 35))
        bc.addLine(to: CGPoint(x: 54.5, y: 39.5))
        bc.addLine(to: CGPoint(x: 54.5, y: 60.5))
        bc.addLine(to: CGPoint(x: 59, y: 65))
        bc.addLine(to: CGPoint(x: 74, y: 65))

        let strokeRound = StrokeStyle(lineWidth: 9.4, lineCap: .round, lineJoin: .round)
        c.stroke(bc, with: .color(Color(argb: 0x3362FFE0)), style: strokeRound)
        c.stroke(bc, with: .color(Color(argb: 0xFF62FFE0)), style: StrokeStyle(lineWidth: 5.8, lineCap: .round, lineJoin: .round))
        c.stroke(bc, with: .color(Color(argb: 0x66DCFFF8)), style: StrokeStyle(lineWidth: 1.4, lineCap: .round, lineJoin: .round))

        let vias: [CGPoint] = [
            CGPoint(x: 25, y: 35), CGPoint(x: 25, y: 50), CGPoint(x: 25, y: 65),
            CGPoint(x: 74, y: 35), CGPoint(x: 74, y: 65),
        ]
        for pt in vias {
            c.fill(Path(ellipseIn: CGRect(x: pt.x - 3.2, y: pt.y - 3.2, width: 6.4, height: 6.4)), with: .color(Color(argb: 0xFF62FFE0)))
            c.fill(Path(ellipseIn: CGRect(x: pt.x - 1.2, y: pt.y - 1.2, width: 2.4, height: 2.4)), with: .color(Color(argb: 0xFF0E0E18)))
        }

        // Amber cast signal dot + waves
        let waveOrigin = CGPoint(x: 63.5, y: 50)
        c.fill(Path(ellipseIn: CGRect(x: waveOrigin.x - 4.6, y: waveOrigin.y - 4.6, width: 9.2, height: 9.2)), with: .color(Color(argb: 0x38FFD857)))
        for (radius, halfDeg) in [(7.0, 44.0), (12.4, 38.0)] as [(CGFloat, Double)] {
            var arc = Path()
            arc.addArc(center: waveOrigin, radius: radius, startAngle: .degrees(-halfDeg), endAngle: .degrees(halfDeg), clockwise: false)
            c.stroke(arc, with: .color(Color(argb: 0x38FFD857)), style: StrokeStyle(lineWidth: 5.6, lineCap: .round))
            c.stroke(arc, with: .color(Color(argb: 0xFFFFD857)), style: StrokeStyle(lineWidth: 2.9, lineCap: .round))
        }
        c.fill(Path(ellipseIn: CGRect(x: waveOrigin.x - 2.8, y: waveOrigin.y - 2.8, width: 5.6, height: 5.6)), with: .color(Color(argb: 0xFFFFD857)))
        c.fill(Path(ellipseIn: CGRect(x: waveOrigin.x - 0.95, y: waveOrigin.y - 0.95, width: 1.9, height: 1.9)), with: .color(Color(argb: 0xFF0E0E18)))
    }
}

// MARK: - BitCaster Mark View

public struct BitCasterMarkView: View {
    public var height: CGFloat

    public init(height: CGFloat = 18) {
        self.height = height
    }

    public var body: some View {
        Canvas { ctx, size in
            AstraShellRenderer.drawBitCasterMark(
                in: &ctx,
                center: CGPoint(x: size.width / 2, y: size.height / 2),
                height: height
            )
        }
        .frame(width: height * 1.9, height: height * 1.35)
        .accessibilityLabel("BitCaster")
    }
}

// MARK: - Player Indicator LED

public struct PlayerLEDView: View {
    public var player: AstraPlayer
    public var fontSize: CGFloat

    public init(player: AstraPlayer = .p1, fontSize: CGFloat = 12) {
        self.player = player
        self.fontSize = fontSize
    }

    public var body: some View {
        HStack(spacing: 6) {
            ZStack {
                Circle()
                    .fill(player.color.opacity(0.45))
                    .frame(width: 22, height: 22)
                    .blur(radius: 4)
                Circle()
                    .fill(Color(argb: 0xFF070812))
                    .frame(width: 14, height: 14)
                Circle()
                    .fill(player.color)
                    .frame(width: 6.8, height: 6.8)
            }
            Text(player.rawValue)
                .font(AstraTheme.mono(fontSize, weight: .bold))
                .foregroundColor(player.color)
        }
    }
}

// MARK: - Cast / AirPlay Icon

public struct AstraCastIconView: View {
    public var isCasting: Bool
    public var size: CGFloat
    public var idleColor: Color

    public init(isCasting: Bool, size: CGFloat = 20, idleColor: Color = AstraTheme.violet) {
        self.isCasting = isCasting
        self.size = size
        self.idleColor = idleColor
    }

    public var body: some View {
        ZStack {
            if isCasting {
                Circle()
                    .fill(AstraTheme.mint.opacity(0.35))
                    .frame(width: size * 1.5, height: size * 1.5)
                    .blur(radius: 5)
            }
            Image(systemName: isCasting ? "airplayvideo.circle.fill" : "airplayvideo")
                .font(.system(size: size, weight: .semibold))
                .foregroundColor(isCasting ? AstraTheme.mint : idleColor)
        }
        .frame(width: size + 8, height: size + 8)
    }
}

// MARK: - Empty Library Slot Art (ported from HomeHardware.kt EmptySlot)

public struct AstraEmptySlotArtView: View {
    public init() {}

    public var body: some View {
        Canvas { ctx, size in
            let w = size.width
            let h = size.height
            let scale = min(h / 230, w / 300)
            var c = ctx
            c.translateBy(x: w / 2, y: h / 2)
            c.scaleBy(x: scale, y: scale)

            // Back glow
            AstraShellRenderer.drawRadialGlow(in: &c, center: CGPoint(x: 0, y: -18), radius: 138, color: Color(argb: 0x808361FF))

            // Symmetric trace lines into slot
            for sign in [-1.0, 1.0] as [CGFloat] {
                for i in 0...3 {
                    let x = 101 + CGFloat(i) * 7
                    let y = -49 + CGFloat(i) * 9
                    var p = Path()
                    p.move(to: CGPoint(x: sign * 49, y: y))
                    p.addLine(to: CGPoint(x: sign * (x - 24), y: y))
                    p.addLine(to: CGPoint(x: sign * x, y: y + 24))
                    p.addLine(to: CGPoint(x: sign * x, y: 53))
                    c.stroke(p, with: .color(Color(argb: 0x99CBB6FF)), lineWidth: 1.5)
                    c.fill(Path(ellipseIn: CGRect(x: sign * x - 3, y: 51, width: 6, height: 6)), with: .color(Color(argb: 0xFFC5ACFB)))
                }
            }

            // Bottom edge board + 19 gold pins
            c.fill(Path(roundedRect: CGRect(x: -50, y: 22, width: 100, height: 22), cornerRadius: 2), with: .color(Color(argb: 0xFF1D3140)))
            for i in 0..<19 {
                c.fill(Path(roundedRect: CGRect(x: -46 + CGFloat(i) * 5, y: 34, width: 3, height: 9), cornerRadius: 0.3), with: .color(Color(argb: 0xFFFFCE71)))
            }

            // Cartridge body shadow + purple housing + lavender border
            c.fill(Path(roundedRect: CGRect(x: -67, y: -97, width: 134, height: 132), cornerRadius: 10), with: .color(Color(argb: 0xFF241946)))
            let cartRect = CGRect(x: -67, y: -100, width: 134, height: 129)
            c.fill(
                Path(roundedRect: cartRect, cornerRadius: 9),
                with: .linearGradient(
                    Gradient(colors: [Color(argb: 0xFFB49CFF), Color(argb: 0xFF7654DE), Color(argb: 0xFF472899)]),
                    startPoint: CGPoint(x: 0, y: -100),
                    endPoint: CGPoint(x: 0, y: 29)
                )
            )
            c.stroke(Path(roundedRect: cartRect, cornerRadius: 9), with: .color(Color(argb: 0xFFE4D9FF)), lineWidth: 1.5)

            // Top grip ribs
            for i in 0..<3 {
                c.fill(Path(roundedRect: CGRect(x: -43, y: -91 + CGFloat(i) * 6, width: 86, height: 3), cornerRadius: 1), with: .color(Color(argb: 0xFF372673)))
            }

            // Label recess + diagonal retro stripes
            let labelRect = CGRect(x: -52, y: -67, width: 104, height: 75)
            c.fill(Path(roundedRect: labelRect, cornerRadius: 4), with: .color(Color(argb: 0xFF191634)))
            var clipped = c
            clipped.clip(to: Path(roundedRect: labelRect, cornerRadius: 4))
            let stripeColors: [UInt32] = [0xFF9774FF, 0xFFFF8566, 0xFFFFD857]
            for (idx, col) in stripeColors.enumerated() {
                var stripe = Path()
                stripe.move(to: CGPoint(x: -51, y: -14 + CGFloat(idx) * 8))
                stripe.addLine(to: CGPoint(x: 51, y: -58 + CGFloat(idx) * 8))
                clipped.stroke(stripe, with: .color(Color(argb: col)), lineWidth: 6)
            }

            // Center + emblem
            let plusBox = Path(roundedRect: CGRect(x: -20, y: -50, width: 40, height: 40), cornerRadius: 6)
            c.fill(plusBox, with: .color(Color(argb: 0xFF131126)))
            c.stroke(plusBox, with: .color(AstraTheme.mint), lineWidth: 1.5)
            c.fill(Path(roundedRect: CGRect(x: -11, y: -33, width: 22, height: 6), cornerRadius: 1), with: .color(AstraTheme.mint))
            c.fill(Path(roundedRect: CGRect(x: -3, y: -41, width: 6, height: 22), cornerRadius: 1), with: .color(AstraTheme.mint))

            // Cartridge slot below
            let slotPath = Path(roundedRect: CGRect(x: -116, y: 61, width: 232, height: 27), cornerRadius: 6)
            c.fill(slotPath, with: .color(Color(argb: 0xFF0D0B19)))
            c.stroke(slotPath, with: .color(Color(argb: 0xFFC4B8FC)), lineWidth: 2)
            for i in 0..<32 {
                c.fill(Path(roundedRect: CGRect(x: -94 + CGFloat(i) * 6, y: 75, width: 3, height: 7), cornerRadius: 0.5), with: .color(Color(argb: 0xFFB8956C)))
            }

            // Downward insert chevrons
            for i in 0..<2 {
                let cy = 94 + CGFloat(i) * 9
                var chev = Path()
                chev.move(to: CGPoint(x: -8, y: cy))
                chev.addLine(to: CGPoint(x: 0, y: cy + 5))
                chev.addLine(to: CGPoint(x: 8, y: cy))
                c.stroke(chev, with: .color(AstraTheme.mint), style: StrokeStyle(lineWidth: 2.6, lineCap: .round, lineJoin: .round))
            }
        }
        .accessibilityHidden(true)
    }
}
