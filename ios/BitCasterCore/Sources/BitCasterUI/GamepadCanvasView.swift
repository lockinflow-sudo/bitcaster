import SwiftUI
import BitCasterCore
#if os(iOS)
import UIKit
#endif

// MARK: - Link Monitor View (TV Casting Mode, ported from LinkMonitor.kt)

/// Animated oscilloscope & session link monitor displayed inside the handheld bezel
/// while the game video is routed to an external TV via AirPlay.
public struct LinkMonitorView: View {
    public let player: AstraPlayer
    public let gameTitle: String
    public let displayName: String
    public let sessionStart: Date
    public let inputPulseCount: Int
    public let isRunning: Bool

    @ViewState private var blips: [Date] = []

    public init(
        player: AstraPlayer = .p1,
        gameTitle: String,
        displayName: String,
        sessionStart: Date,
        inputPulseCount: Int = 0,
        isRunning: Bool = true
    ) {
        self.player = player
        self.gameTitle = gameTitle
        self.displayName = displayName
        self.sessionStart = sessionStart
        self.inputPulseCount = inputPulseCount
        self.isRunning = isRunning
    }

    public var body: some View {
        TimelineView(.periodic(from: .now, by: isRunning ? 1.0 / 24.0 : 1.0)) { timeline in
            let now = timeline.date
            let elapsed = max(0, Int(now.timeIntervalSince(sessionStart)))
            let stamp = String(format: "%02d:%02d", elapsed / 60, elapsed % 60)

            Canvas { ctx, size in
                let unit = min(size.width / 128.0, size.height / 120.0)
                guard unit > 0.01 else { return }
                let w = size.width / unit
                let h = size.height / unit

                var c = ctx
                c.scaleBy(x: unit, y: unit)

                // Deep CRT oscilloscope backdrop
                c.fill(
                    Path(CGRect(x: 0, y: 0, width: w, height: h)),
                    with: .linearGradient(
                        Gradient(colors: [Color(argb: 0xFF0D1530), Color(argb: 0xFF091322), Color(argb: 0xFF0F0F23)]),
                        startPoint: .zero,
                        endPoint: CGPoint(x: 0, y: h)
                    )
                )

                // Subtle grid lines
                let gridColor = Color(argb: 0x10A1EEFF)
                for i in 0...Int(w / 8) {
                    var p = Path()
                    p.move(to: CGPoint(x: CGFloat(i) * 8, y: 0))
                    p.addLine(to: CGPoint(x: CGFloat(i) * 8, y: h))
                    c.stroke(p, with: .color(gridColor), lineWidth: 0.65)
                }
                for i in 0...Int(h / 8) {
                    var p = Path()
                    p.move(to: CGPoint(x: 0, y: CGFloat(i) * 8))
                    p.addLine(to: CGPoint(x: w, y: CGFloat(i) * 8))
                    c.stroke(p, with: .color(gridColor), lineWidth: 0.65)
                }

                // TV LINK + signal bars
                let accent = player.color
                c.draw(
                    Text("TV LINK").font(.system(size: 7, weight: .bold, design: .monospaced)).foregroundColor(accent),
                    at: CGPoint(x: w / 2 - 10, y: h * 0.11)
                )
                for i in 0..<4 {
                    let bar = CGRect(
                        x: w / 2 + 12 + CGFloat(i) * 3.7,
                        y: h * 0.11 + 1 - CGFloat(i) * 2,
                        width: 2,
                        height: 3 + CGFloat(i) * 2
                    )
                    c.fill(Path(bar), with: .color(accent))
                }

                // Player label (P1)
                c.draw(
                    Text(player.rawValue).font(.system(size: 26, weight: .bold, design: .monospaced)).foregroundColor(accent),
                    at: CGPoint(x: w / 2, y: h * 0.32)
                )

                // Live heartbeat + input blip waveform
                let nowMs = now.timeIntervalSince1970 * 1000.0
                var wave = Path()
                let steps = max(1, Int(w) + 1)
                for i in 0...steps {
                    let phase = Double((i + Int(nowMs.truncatingRemainder(dividingBy: 1100.0) / 25.0)) % 44 - 22)
                    var y = Double(h) * 0.55 + sin(phase * 0.55) * exp(-abs(phase) * 0.25) * 8.0
                    for blipDate in blips {
                        let ageMs = now.timeIntervalSince(blipDate) * 1000.0
                        if ageMs < 0 || ageMs >= 1100 { continue }
                        let offset = Double(i) - Double(w) * (0.92 - ageMs / 1050.0)
                        if abs(offset) < 14 {
                            y += cos(offset * 0.71) * (14.0 - abs(offset)) * 1.2
                        }
                    }
                    let py = CGFloat(min(max(y, Double(h) * 0.42), Double(h) * 0.69))
                    if i == 0 {
                        wave.move(to: CGPoint(x: 0, y: py))
                    } else {
                        wave.addLine(to: CGPoint(x: CGFloat(i), y: py))
                    }
                }
                c.stroke(wave, with: .color(accent.opacity(0.28)), style: StrokeStyle(lineWidth: 4, lineCap: .round))
                c.stroke(wave, with: .color(accent), style: StrokeStyle(lineWidth: 1.45, lineCap: .round))

                // Title, external display name, session timer
                c.draw(
                    Text(gameTitle).font(.system(size: 7.5, weight: .bold, design: .monospaced)).foregroundColor(Color(argb: 0xFFEFFBFF)),
                    at: CGPoint(x: w / 2, y: h * 0.74)
                )
                c.draw(
                    Text(displayName).font(.system(size: 6, weight: .bold, design: .monospaced)).foregroundColor(Color(argb: 0xFFB5C6DC)),
                    at: CGPoint(x: w / 2, y: h * 0.835)
                )
                c.draw(
                    Text(stamp).font(.system(size: 7, weight: .bold, design: .monospaced)).foregroundColor(accent),
                    at: CGPoint(x: w / 2, y: h * 0.93)
                )

                // Subtle CRT scanlines
                let scanColor = Color(argb: 0x2211051C)
                for i in 0...Int(h / 2) {
                    var line = Path()
                    line.move(to: CGPoint(x: 0, y: CGFloat(i) * 2))
                    line.addLine(to: CGPoint(x: w, y: CGFloat(i) * 2))
                    c.stroke(line, with: .color(scanColor), lineWidth: 0.4)
                }
            }
        }
        .onValueChange(of: inputPulseCount) { _ in
            let now = Date()
            blips.append(now)
            if blips.count > 8 {
                blips.removeFirst(blips.count - 8)
            }
        }
    }
}

// MARK: - Gamepad Canvas View (Portrait & Landscape Astra Handheld Shell)

/// Complete Astra handheld controller shell wrapping a game screen (or TV Link Monitor).
/// Uses `@domain`'s `PadLayout.fit(...)` for exact portrait and landscape geometry,
/// draws sculpted hardware controls matching `Keys.kt` and `Circuit.kt`, and layers
/// true multi-touch UITouch tracking on iOS or mouse + keyboard highlights on macOS.
public struct GamepadCanvasView<ScreenContent: View>: View {
    public let console: Console
    public let player: AstraPlayer
    public let isCasting: Bool
    /// Combined active buttons from touch, hardware controller, keyboard, and motion for live visual highlights.
    public let activeButtons: JoypadButtons
    /// Callback reporting changes in on-screen touch/pointer input only.
    public let onTouchButtonsChanged: (JoypadButtons) -> Void
    public let onButtonPressHaptic: () -> Void
    public let onMenuTap: () -> Void
    public let onCastTap: () -> Void
    public let onGeometryChanged: (() -> Void)?
    @ViewBuilder public let screenContent: () -> ScreenContent

    @ViewState private var menuPressed = false

    public init(
        console: Console,
        player: AstraPlayer = .p1,
        isCasting: Bool = false,
        activeButtons: JoypadButtons = [],
        onTouchButtonsChanged: @escaping (JoypadButtons) -> Void,
        onButtonPressHaptic: @escaping () -> Void = {},
        onMenuTap: @escaping () -> Void,
        onCastTap: @escaping () -> Void = {},
        onGeometryChanged: (() -> Void)? = nil,
        @ViewBuilder screenContent: @escaping () -> ScreenContent
    ) {
        self.console = console
        self.player = player
        self.isCasting = isCasting
        self.activeButtons = activeButtons
        self.onTouchButtonsChanged = onTouchButtonsChanged
        self.onButtonPressHaptic = onButtonPressHaptic
        self.onMenuTap = onMenuTap
        self.onCastTap = onCastTap
        self.onGeometryChanged = onGeometryChanged
        self.screenContent = screenContent
    }

    public var body: some View {
        GeometryReader { geo in
            let insets = geo.safeAreaInsets
            let totalW = max(1, geo.size.width + insets.leading + insets.trailing)
            let totalH = max(1, geo.size.height + insets.top + insets.bottom)
            let size = CGSize(width: totalW, height: totalH)
            let corner: CGFloat = platformCornerRadius
            let safeBox = Box(
                x: Float(insets.leading),
                y: Float(insets.top),
                w: Float(max(1, geo.size.width)),
                h: Float(max(1, geo.size.height))
            )
            let windowBox = Box(x: 0, y: 0, w: Float(totalW), h: Float(totalH))
            let layout = PadLayout.fit(
                safe: safeBox,
                aspect: console.aspect,
                top: Float(AstraTheme.cornerClear(corner: corner)),
                window: windowBox,
                buttonRise: console.buttonRise
            )

            let screenRect = CGRect(
                x: CGFloat(layout.screen.x),
                y: CGFloat(layout.screen.y),
                width: CGFloat(layout.screen.w),
                height: CGFloat(layout.screen.h)
            )
            let speakerPos: CGPoint? = layout.wide
                ? CGPoint(x: CGFloat(layout.select.cx), y: CGFloat(layout.menu.cy))
                : nil

            ZStack(alignment: .topLeading) {
                // 1. Translucent atomic purple PCB resin shell
                AstraShellBackground(
                    dimmed: false,
                    padCenterY: CGFloat(layout.pad.cy),
                    isWide: layout.wide,
                    padHeight: CGFloat(layout.pad.h),
                    cornerRadius: corner,
                    speakerCenter: speakerPos
                )

                // 2. Bezel, control sockets, PCB link traces, and hardware controls canvas
                Canvas { ctx, _ in
                    GamepadPainter.drawBezel(in: &ctx, layout: layout, player: player, isCasting: isCasting)
                    GamepadPainter.drawControlTraces(in: &ctx, layout: layout, accent: player.color)
                    GamepadPainter.drawSockets(in: &ctx, layout: layout)

                    let dx = (activeButtons.contains(.right) ? 1 : 0) - (activeButtons.contains(.left) ? 1 : 0)
                    let dy = (activeButtons.contains(.down) ? 1 : 0) - (activeButtons.contains(.up) ? 1 : 0)
                    GamepadPainter.drawDpad(in: &ctx, box: layout.pad, dx: dx, dy: dy, accent: player.color)
                    GamepadPainter.drawFaceButton(in: &ctx, box: layout.a, isA: true, pressed: activeButtons.contains(.a), accent: player.color)
                    GamepadPainter.drawFaceButton(in: &ctx, box: layout.b, isA: false, pressed: activeButtons.contains(.b), accent: player.color)
                    GamepadPainter.drawLever(in: &ctx, box: layout.select, title: "SELECT", pressed: activeButtons.contains(.select), accent: player.color)
                    GamepadPainter.drawLever(in: &ctx, box: layout.start, title: "START", pressed: activeButtons.contains(.start), accent: player.color)
                    GamepadPainter.drawLever(in: &ctx, box: layout.menu, title: "", pressed: menuPressed, accent: player.color)
                }
                .allowsHitTesting(false)

                // 3. Embedded game screen (MetalVideoView or LinkMonitorView) clipped with glass corners
                screenContent()
                    .frame(width: max(1, screenRect.width), height: max(1, screenRect.height))
                    .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                    .position(x: screenRect.midX, y: screenRect.midY)

                // 4. Platform-native multi-touch / pointer overlay
                #if os(iOS)
                MultiTouchGamepadView(
                    layout: layout,
                    onButtonsChanged: onTouchButtonsChanged,
                    onButtonPressHaptic: onButtonPressHaptic,
                    onMenuTap: {
                        menuPressed = true
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.1) {
                            menuPressed = false
                            onMenuTap()
                        }
                    },
                    onCastTap: onCastTap
                )
                .frame(width: size.width, height: size.height)
                #else
                MacPointerGamepadOverlay(
                    layout: layout,
                    onButtonsChanged: onTouchButtonsChanged,
                    onMenuTap: onMenuTap,
                    onCastTap: onCastTap,
                    onMenuPressedChanged: { menuPressed = $0 }
                )
                .frame(width: size.width, height: size.height)
                #endif
            }
            .frame(width: totalW, height: totalH)
            .offset(x: -insets.leading, y: -insets.top)
            .onValueChange(of: geo.size) { _ in
                onGeometryChanged?()
            }
        }
        #if os(iOS)
        .persistentSystemOverlays(.hidden)
        #endif
    }

    private var platformCornerRadius: CGFloat {
        #if os(iOS)
        return AstraTheme.fallbackCorner
        #else
        return 18
        #endif
    }
}

// MARK: - Hardware Control Painter (exact port of Keys.kt & Circuit.kt bezel/sockets)

enum GamepadPainter {
    static func drawBezel(in ctx: inout GraphicsContext, layout: PadLayout, player: AstraPlayer, isCasting: Bool) {
        let b = layout.bezel
        let s = layout.screen
        let bx = CGFloat(b.x)
        let by = CGFloat(b.y)
        let bw = CGFloat(b.w)
        let bh = CGFloat(b.h)
        let sx = CGFloat(s.x)
        let sy = CGFloat(s.y)
        let sw = CGFloat(s.w)
        let sh = CGFloat(s.h)

        AstraShellRenderer.drawRadialGlow(
            in: &ctx,
            center: CGPoint(x: CGFloat(b.cx), y: CGFloat(b.bottom)),
            radius: bw * 0.56,
            color: Color(argb: 0x50CB56FF)
        )

        let px = CGFloat(s.x - b.x - 3)
        let py = CGFloat(b.bottom - s.bottom - 3)
        let low: CGFloat = (px <= 0 || py <= 0) ? 3 : min(23, px + py + sqrt(2 * px * py)) + 3

        let shadowPath = unevenRoundedRect(CGRect(x: bx - 2, y: by - 2, width: bw + 4, height: bh + 7), top: 28, bottom: low + 2)
        ctx.fill(shadowPath, with: .color(Color(argb: 0x79000000)))

        let outerPath = unevenRoundedRect(CGRect(x: bx, y: by, width: bw, height: bh), top: 26, bottom: low)
        ctx.fill(
            outerPath,
            with: .linearGradient(
                Gradient(colors: [Color(argb: 0xFF696973), Color(argb: 0xFF0E0E18), Color(argb: 0xFF08090B)]),
                startPoint: CGPoint(x: 0, y: by),
                endPoint: CGPoint(x: 0, y: by + bh)
            )
        )
        ctx.stroke(outerPath, with: .color(Color(argb: 0xFF06060C)), lineWidth: 2.2)

        let innerPath = unevenRoundedRect(CGRect(x: bx + 3, y: by + 3, width: max(1, bw - 6), height: max(1, bh - 6)), top: 23, bottom: max(2, low - 3))
        ctx.fill(innerPath, with: .color(Color(argb: 0xFF0E0E18)))
        ctx.stroke(innerPath, with: .color(Color(argb: 0x29FFFFFF)), lineWidth: 1)

        // Screen well border
        let wellRect = CGRect(x: sx - 2, y: sy - 2, width: sw + 4, height: sh + 4)
        ctx.fill(Path(roundedRect: wellRect, cornerRadius: 6), with: .color(Color(argb: 0xFF020308)))
        ctx.stroke(Path(roundedRect: wellRect, cornerRadius: 6), with: .color(Color(argb: 0x28FFFFFF)), lineWidth: 1)

        // Bezel header row: P1 LED | BC mark | Cast icon
        let headerY = (sy + by) / 2
        let headerScale = min(1.0, bw / 208.0)

        // BC Mark centered
        AstraShellRenderer.drawBitCasterMark(in: &ctx, center: CGPoint(x: CGFloat(b.cx), y: headerY), height: 11 * headerScale)

        // P1 LED left
        let ledX = bx + 20
        ctx.fill(Path(ellipseIn: CGRect(x: ledX - 6 * headerScale, y: headerY - 6 * headerScale, width: 12 * headerScale, height: 12 * headerScale)), with: .color(Color(argb: 0xFF030308)))
        AstraShellRenderer.drawRadialGlow(in: &ctx, center: CGPoint(x: ledX, y: headerY), radius: 11 * headerScale, color: Color(argb: 0x805FFFE0))
        ctx.fill(Path(ellipseIn: CGRect(x: ledX - 3 * headerScale, y: headerY - 3 * headerScale, width: 6 * headerScale, height: 6 * headerScale)), with: .color(player.color))
        ctx.draw(
            Text(player.rawValue).font(.system(size: 10 * headerScale, weight: .bold, design: .monospaced)).foregroundColor(player.color),
            at: CGPoint(x: ledX + 18 * headerScale, y: headerY)
        )

        // Cast icon right
        drawCastGlyph(in: &ctx, center: CGPoint(x: CGFloat(b.right) - 25, y: headerY), size: 17 * headerScale, isCasting: isCasting)
    }

    static func drawCastGlyph(in ctx: inout GraphicsContext, center: CGPoint, size: CGFloat, isCasting: Bool) {
        let s = size / 22.0
        var c = ctx
        c.translateBy(x: center.x, y: center.y)
        c.scaleBy(x: s, y: s)
        c.translateBy(x: -12, y: -12)

        let tint = isCasting ? AstraTheme.mint : Color(argb: 0xAAEEEEEE)
        if isCasting {
            AstraShellRenderer.drawRadialGlow(in: &c, center: CGPoint(x: 12, y: 12), radius: 16, color: Color(argb: 0x6662FFE0))
            c.fill(Path(roundedRect: CGRect(x: 5, y: 7, width: 14, height: 10), cornerRadius: 1), with: .color(AstraTheme.mint.opacity(0.65)))
        }

        // TV frame outline
        var frame = Path()
        frame.move(to: CGPoint(x: 2, y: 8))
        frame.addLine(to: CGPoint(x: 2, y: 5))
        frame.addQuadCurve(to: CGPoint(x: 4, y: 3), control: CGPoint(x: 2, y: 3))
        frame.addLine(to: CGPoint(x: 20, y: 3))
        frame.addQuadCurve(to: CGPoint(x: 22, y: 5), control: CGPoint(x: 22, y: 3))
        frame.addLine(to: CGPoint(x: 22, y: 19))
        frame.addQuadCurve(to: CGPoint(x: 20, y: 21), control: CGPoint(x: 22, y: 21))
        frame.addLine(to: CGPoint(x: 14, y: 21))
        c.stroke(frame, with: .color(tint), style: StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))

        // Cast corner waves
        c.fill(Path(ellipseIn: CGRect(x: 1.5, y: 18.5, width: 3, height: 3)), with: .color(tint))
        for r in [5.5, 9.5] as [CGFloat] {
            var arc = Path()
            arc.addArc(center: CGPoint(x: 2, y: 20), radius: r, startAngle: .degrees(-90), endAngle: .degrees(0), clockwise: false)
            c.stroke(arc, with: .color(tint), style: StrokeStyle(lineWidth: 1.8, lineCap: .round))
        }
    }

    static func drawControlTraces(in ctx: inout GraphicsContext, layout: PadLayout, accent: Color) {
        for side in 0...1 {
            let sign: CGFloat = side == 0 ? 1 : -1
            let key = side == 0 ? layout.pad : layout.b
            let lever = side == 0 ? layout.select : layout.start
            let bend = CGFloat(lever.y) - 12
            var trace = Path()
            trace.move(to: CGPoint(x: CGFloat(key.cx), y: CGFloat(key.cy)))
            trace.addLine(to: CGPoint(x: CGFloat(key.cx), y: bend - 8))
            trace.addLine(to: CGPoint(x: CGFloat(key.cx) + (lever.cx < key.cx ? -8 : 8), y: bend))
            trace.addLine(to: CGPoint(x: CGFloat(lever.cx) - 30 * sign, y: bend))
            trace.addLine(to: CGPoint(x: CGFloat(lever.cx) - 30 * sign, y: CGFloat(lever.cy)))
            ctx.stroke(trace, with: .color(accent.opacity(0.4)), lineWidth: 1.6)
        }
    }

    static func drawSockets(in ctx: inout GraphicsContext, layout: PadLayout) {
        let d = layout.pad
        let dr = CGFloat(d.w) / 2
        let dc = CGPoint(x: CGFloat(d.cx), y: CGFloat(d.cy))
        let dOuter = Path(ellipseIn: CGRect(x: dc.x - (dr + 8), y: dc.y - (dr + 8), width: (dr + 8) * 2, height: (dr + 8) * 2))
        ctx.fill(dOuter, with: .color(Color(argb: 0x9E090918)))
        ctx.stroke(dOuter, with: .color(Color(argb: 0x70C4A6FB)), lineWidth: 2.8)
        let dInner = Path(ellipseIn: CGRect(x: dc.x - (dr + 3), y: dc.y - (dr + 3), width: (dr + 3) * 2, height: (dr + 3) * 2))
        ctx.stroke(dInner, with: .color(Color(argb: 0xFF0B0A12)), lineWidth: 2)

        for key in [layout.a, layout.b] {
            let r = CGFloat(key.w) / 2
            let kc = CGPoint(x: CGFloat(key.cx), y: CGFloat(key.cy))
            let outer = Path(ellipseIn: CGRect(x: kc.x - (r + 7), y: kc.y - (r + 7), width: (r + 7) * 2, height: (r + 7) * 2))
            ctx.fill(outer, with: .color(Color(argb: 0x88121124)))
            ctx.stroke(outer, with: .color(Color(argb: 0x8CCAAAF3)), lineWidth: 1.8)
            let sheen = Path(ellipseIn: CGRect(x: kc.x - (r + 4), y: kc.y + 2 - (r + 4), width: (r + 4) * 2, height: (r + 4) * 2))
            ctx.fill(sheen, with: .color(Color(argb: 0x55FFFFFF)))
            let well = Path(ellipseIn: CGRect(x: kc.x - (r + 4), y: kc.y - (r + 4), width: (r + 4) * 2, height: (r + 4) * 2))
            ctx.fill(well, with: .color(Color(argb: 0xFF030308)))
        }
    }

    static func drawFaceButton(in ctx: inout GraphicsContext, box: Box, isA: Bool, pressed: Bool, accent: Color) {
        let press: CGFloat = pressed ? 1.0 : 0.0
        let scale = CGFloat(box.w) / 70.0
        var c = ctx
        c.translateBy(x: CGFloat(box.cx), y: CGFloat(box.cy))
        c.scaleBy(x: scale, y: scale)

        let top = isA ? AstraTheme.buttonATop : AstraTheme.buttonBTop
        let mid = isA ? AstraTheme.buttonAMid : AstraTheme.buttonBMid
        let lo = isA ? AstraTheme.buttonALow : AstraTheme.buttonBLow
        let base = isA ? AstraTheme.buttonABase : AstraTheme.buttonBBase

        if pressed {
            AstraShellRenderer.drawRadialGlow(in: &c, center: .zero, radius: 55, color: accent.opacity(0.6))
            c.fill(Path(ellipseIn: CGRect(x: -37, y: -37, width: 74, height: 74)), with: .color(accent))
        }

        c.translateBy(x: 0, y: -3 + 5.7 * press)
        let s = 1.0 - 0.045 * press
        c.scaleBy(x: s, y: s)

        // 3D base rim
        let baseY = 5 * (1 - press)
        c.fill(Path(ellipseIn: CGRect(x: -34, y: baseY - 34, width: 68, height: 68)), with: .color(base))

        // Main glossy dome
        let dome = Path(ellipseIn: CGRect(x: -34, y: -34, width: 68, height: 68))
        c.fill(
            dome,
            with: .radialGradient(
                Gradient(colors: [top, mid, lo, base]),
                center: CGPoint(x: -12, y: -22),
                startRadius: 0,
                endRadius: 64
            )
        )
        c.stroke(dome, with: .color(top), lineWidth: 1.1)

        // Inner recessed glossy dish
        let inner = Path(ellipseIn: CGRect(x: -30, y: -30, width: 60, height: 60))
        c.fill(
            inner,
            with: .radialGradient(
                Gradient(colors: [mid, lo, base]),
                center: CGPoint(x: 8, y: 18),
                startRadius: 0,
                endRadius: 56
            )
        )
        c.stroke(inner, with: .color(Color(argb: 0x68FFFFFF)), lineWidth: 1)

        // Top-left & bottom-right specular rim arcs
        var topArc = Path()
        topArc.addArc(center: .zero, radius: 31.7, startAngle: .degrees(217), endAngle: .degrees(295), clockwise: false)
        c.stroke(topArc, with: .color(Color(argb: 0xBEFFFFFF)), style: StrokeStyle(lineWidth: 2.4, lineCap: .round))

        var botArc = Path()
        botArc.addArc(center: .zero, radius: 29, startAngle: .degrees(22), endAngle: .degrees(112), clockwise: false)
        c.stroke(botArc, with: .color(top), style: StrokeStyle(lineWidth: 1.8, lineCap: .round))

        // Engraved letter A / B
        let title = isA ? "A" : "B"
        c.draw(
            Text(title).font(.system(size: 29, weight: .heavy, design: .rounded)).foregroundColor(Color(argb: 0x44000000)),
            at: CGPoint(x: 0, y: 2.5)
        )
        c.draw(
            Text(title).font(.system(size: 29, weight: .heavy, design: .rounded)).foregroundColor(Color(argb: 0xFFF8FFFF)),
            at: CGPoint(x: 0, y: 0.8)
        )
    }

    static func drawDpad(in ctx: inout GraphicsContext, box: Box, dx: Int, dy: Int, accent: Color) {
        let scale = CGFloat(box.w) / 64.0
        var c = ctx
        c.translateBy(x: CGFloat(box.cx), y: CGFloat(box.cy))
        c.scaleBy(x: scale, y: scale)

        let cross = crossPath()
        c.stroke(cross, with: .color(Color(argb: 0xFF040408)), lineWidth: 4.7)

        let shiftY: CGFloat = CGFloat(dy) + ((dx != 0 || dy != 0) ? 0.45 : -1.7)
        c.translateBy(x: CGFloat(dx), y: shiftY)

        c.fill(
            cross,
            with: .linearGradient(
                Gradient(colors: [Color(argb: 0xFF515064), Color(argb: 0xFF292B38), Color(argb: 0xFF20212E), Color(argb: 0xFF101117)]),
                startPoint: CGPoint(x: 0, y: -32),
                endPoint: CGPoint(x: 0, y: 32)
            )
        )
        c.stroke(cross, with: .color(Color(argb: 0xFF787688)), lineWidth: 1)

        var triangle = Path()
        triangle.move(to: CGPoint(x: -5, y: -20))
        triangle.addLine(to: CGPoint(x: 0, y: -26))
        triangle.addLine(to: CGPoint(x: 5, y: -20))
        triangle.closeSubpath()

        for dir in 0..<4 {
            let active: Bool = {
                switch dir {
                case 0: return dy < 0
                case 1: return dx > 0
                case 2: return dy > 0
                default: return dx < 0
                }
            }()

            var arm = c
            arm.rotate(by: .degrees(Double(dir) * 90.0))

            if active {
                AstraShellRenderer.drawRadialGlow(in: &arm, center: CGPoint(x: 0, y: -20), radius: 17, color: accent.opacity(0.67))
                arm.fill(Path(roundedRect: CGRect(x: -10, y: -31, width: 20, height: 20), cornerRadius: 2), with: .color(accent.opacity(0.28)))
            }

            arm.fill(triangle, with: .color(active ? accent : Color(argb: 0xFF0D0C14)))
            arm.stroke(triangle, with: .color(active ? accent : Color(argb: 0x5FFFFFFF)), lineWidth: 0.6)
            arm.fill(Path(roundedRect: CGRect(x: -4, y: -29, width: 8, height: 1.2), cornerRadius: 0.6), with: .color(active ? .white : accent))
        }

        // Concave center thumb pivot
        let pivot = Path(ellipseIn: CGRect(x: -8, y: -8, width: 16, height: 16))
        c.fill(
            pivot,
            with: .linearGradient(
                Gradient(colors: [Color(argb: 0xFF070810), Color(argb: 0xFF343444)]),
                startPoint: CGPoint(x: 0, y: -8),
                endPoint: CGPoint(x: 0, y: 8)
            )
        )
        c.stroke(pivot, with: .color(Color(argb: 0x2FFFFFFF)), lineWidth: 0.6)
    }

    static func drawLever(in ctx: inout GraphicsContext, box: Box, title: String, pressed: Bool, accent: Color) {
        let press: CGFloat = pressed ? 1.0 : 0.0
        let scale = CGFloat(box.h) / 48.0
        var c = ctx
        c.translateBy(x: CGFloat(box.cx), y: CGFloat(box.cy))
        c.scaleBy(x: scale, y: scale)

        let isMenu = title.isEmpty
        let h: CGFloat = isMenu ? 31 : 22
        let center: CGFloat = isMenu ? 0 : -9

        let wellRect = CGRect(x: -35, y: center - h / 2 - 2, width: 70, height: h + 8)
        let wellPath = Path(roundedRect: wellRect, cornerRadius: h / 2 + 4)
        c.fill(wellPath, with: .color(Color(argb: 0xFF0E0E14)))
        c.stroke(wellPath, with: .color(Color(argb: 0x55FFFFFF)), lineWidth: 1.2)

        let y = center - 1.5 + 4 * press
        let capRect = CGRect(x: -31, y: y - h / 2, width: 62, height: h)
        let capPath = Path(roundedRect: capRect, cornerRadius: h / 2)
        c.fill(
            capPath,
            with: .linearGradient(
                Gradient(colors: [Color(argb: 0xFF555663), Color(argb: 0xFF30313C), Color(argb: 0xFF1A1A21)]),
                startPoint: CGPoint(x: 0, y: capRect.minY),
                endPoint: CGPoint(x: 0, y: capRect.maxY)
            )
        )
        c.stroke(capPath, with: .color(pressed ? accent : Color(argb: 0x77FFFFFF)), lineWidth: 1.4)

        if isMenu {
            for i in -1...1 {
                let cx = CGFloat(i) * 11
                c.fill(Path(ellipseIn: CGRect(x: cx - 2.8, y: y - 2.8, width: 5.6, height: 5.6)), with: .color(.white))
            }
        } else {
            c.fill(Path(roundedRect: CGRect(x: -17, y: y - 1.4, width: 34, height: 2.8), cornerRadius: 1.4), with: .color(Color(argb: 0xFF101115)))
            c.draw(
                Text(title).font(.system(size: 11.5, weight: .bold, design: .rounded)).foregroundColor(Color(argb: 0xFFEFEDFF)),
                at: CGPoint(x: 0, y: 15)
            )
        }
    }

    private static func crossPath() -> Path {
        var p = Path()
        p.move(to: CGPoint(x: -9, y: -32))
        p.addLine(to: CGPoint(x: 9, y: -32))
        p.addQuadCurve(to: CGPoint(x: 12, y: -29), control: CGPoint(x: 12, y: -32))
        p.addLine(to: CGPoint(x: 12, y: -15))
        p.addQuadCurve(to: CGPoint(x: 15, y: -12), control: CGPoint(x: 12, y: -12))
        p.addLine(to: CGPoint(x: 29, y: -12))
        p.addQuadCurve(to: CGPoint(x: 32, y: -9), control: CGPoint(x: 32, y: -12))
        p.addLine(to: CGPoint(x: 32, y: 9))
        p.addQuadCurve(to: CGPoint(x: 29, y: 12), control: CGPoint(x: 32, y: 12))
        p.addLine(to: CGPoint(x: 15, y: 12))
        p.addQuadCurve(to: CGPoint(x: 12, y: 15), control: CGPoint(x: 12, y: 12))
        p.addLine(to: CGPoint(x: 12, y: 29))
        p.addQuadCurve(to: CGPoint(x: 9, y: 32), control: CGPoint(x: 12, y: 32))
        p.addLine(to: CGPoint(x: -9, y: 32))
        p.addQuadCurve(to: CGPoint(x: -12, y: 29), control: CGPoint(x: -12, y: 32))
        p.addLine(to: CGPoint(x: -12, y: 15))
        p.addQuadCurve(to: CGPoint(x: -15, y: 12), control: CGPoint(x: -12, y: 12))
        p.addLine(to: CGPoint(x: -29, y: 12))
        p.addQuadCurve(to: CGPoint(x: -32, y: 9), control: CGPoint(x: -32, y: 12))
        p.addLine(to: CGPoint(x: -32, y: -9))
        p.addQuadCurve(to: CGPoint(x: -29, y: -12), control: CGPoint(x: -32, y: -12))
        p.addLine(to: CGPoint(x: -15, y: -12))
        p.addQuadCurve(to: CGPoint(x: -12, y: -15), control: CGPoint(x: -12, y: -12))
        p.addLine(to: CGPoint(x: -12, y: -29))
        p.addQuadCurve(to: CGPoint(x: -9, y: -32), control: CGPoint(x: -12, y: -32))
        p.closeSubpath()
        return p
    }

    private static func unevenRoundedRect(_ rect: CGRect, top: CGFloat, bottom: CGFloat) -> Path {
        let tl = min(top, rect.width / 2, rect.height / 2)
        let tr = tl
        let bl = min(bottom, rect.width / 2, rect.height / 2)
        let br = bl

        var p = Path()
        p.move(to: CGPoint(x: rect.minX + tl, y: rect.minY))
        p.addLine(to: CGPoint(x: rect.maxX - tr, y: rect.minY))
        p.addArc(center: CGPoint(x: rect.maxX - tr, y: rect.minY + tr), radius: tr, startAngle: .degrees(-90), endAngle: .degrees(0), clockwise: false)
        p.addLine(to: CGPoint(x: rect.maxX, y: rect.maxY - br))
        p.addArc(center: CGPoint(x: rect.maxX - br, y: rect.maxY - br), radius: br, startAngle: .degrees(0), endAngle: .degrees(90), clockwise: false)
        p.addLine(to: CGPoint(x: rect.minX + bl, y: rect.maxY))
        p.addArc(center: CGPoint(x: rect.minX + bl, y: rect.maxY - bl), radius: bl, startAngle: .degrees(90), endAngle: .degrees(180), clockwise: false)
        p.addLine(to: CGPoint(x: rect.minX, y: rect.minY + tl))
        p.addArc(center: CGPoint(x: rect.minX + tl, y: rect.minY + tl), radius: tl, startAngle: .degrees(180), endAngle: .degrees(270), clockwise: false)
        p.closeSubpath()
        return p
    }
}

// MARK: - Hit Testing Shared Geometry (matches GamepadView.kt)

enum GamepadHitTest {
    static func castArea(for layout: PadLayout) -> Box {
        Box(
            x: layout.bezel.right - 50,
            y: layout.bezel.y - 10,
            w: 50,
            h: max(36, layout.screen.y - layout.bezel.y + 10)
        )
    }

    static func dpadDirection(at point: CGPoint, pad: Box) -> JoypadButtons {
        let ax = Float(point.x) - pad.cx
        let ay = Float(point.y) - pad.cy
        guard hypot(ax, ay) > pad.w * 0.11 else { return [] }
        var buttons: JoypadButtons = []
        if abs(ax) >= abs(ay) * 0.4142 {
            buttons.insert(ax > 0 ? .right : .left)
        }
        if abs(ay) >= abs(ax) * 0.4142 {
            buttons.insert(ay > 0 ? .down : .up)
        }
        return buttons
    }

    static func actionButtons(at point: CGPoint, layout: PadLayout) -> JoypadButtons {
        let px = Float(point.x)
        let py = Float(point.y)
        // Bridge between A and B triggers simultaneous A+B chord (just like Android GamepadView.kt)
        let midX = (layout.a.cx + layout.b.cx) / 2
        let midY = (layout.a.cy + layout.b.cy) / 2
        if hypot(px - midX, py - midY) < layout.a.w * 0.19 {
            return [.a, .b]
        }
        if layout.a.contains(px: px, py: py) { return .a }
        if layout.b.contains(px: px, py: py) { return .b }
        if layout.select.contains(px: px, py: py) { return .select }
        if layout.start.contains(px: px, py: py) { return .start }
        return []
    }
}

// MARK: - iOS True Multi-Touch UIViewRepresentable

#if os(iOS)
/// Zero-latency multi-touch overlay tracking simultaneous `UITouch` pointers so players can
/// hold & roll the D-pad with their left thumb while pressing A, B, or A+B with their right thumb.
public struct MultiTouchGamepadView: UIViewRepresentable {
    public let layout: PadLayout
    public let onButtonsChanged: (JoypadButtons) -> Void
    public let onButtonPressHaptic: () -> Void
    public let onMenuTap: () -> Void
    public let onCastTap: () -> Void

    public init(
        layout: PadLayout,
        onButtonsChanged: @escaping (JoypadButtons) -> Void,
        onButtonPressHaptic: @escaping () -> Void,
        onMenuTap: @escaping () -> Void,
        onCastTap: @escaping () -> Void
    ) {
        self.layout = layout
        self.onButtonsChanged = onButtonsChanged
        self.onButtonPressHaptic = onButtonPressHaptic
        self.onMenuTap = onMenuTap
        self.onCastTap = onCastTap
    }

    public func makeUIView(context: Context) -> MultiTouchGamepadUIView {
        let view = MultiTouchGamepadUIView()
        view.backgroundColor = .clear
        view.isMultipleTouchEnabled = true
        view.isExclusiveTouch = false
        updateUIView(view, context: context)
        return view
    }

    public func updateUIView(_ uiView: MultiTouchGamepadUIView, context: Context) {
        uiView.layout = layout
        uiView.onButtonsChanged = onButtonsChanged
        uiView.onButtonPressHaptic = onButtonPressHaptic
        uiView.onMenuTap = onMenuTap
        uiView.onCastTap = onCastTap
    }
}

public final class MultiTouchGamepadUIView: UIView {
    var layout: PadLayout?
    var onButtonsChanged: ((JoypadButtons) -> Void)?
    var onButtonPressHaptic: (() -> Void)?
    var onMenuTap: (() -> Void)?
    var onCastTap: (() -> Void)?

    private var activeTouches: Set<UITouch> = []
    private weak var dpadTouch: UITouch?
    private var currentButtons: JoypadButtons = []

    public override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let layout else { return }
        let castBox = GamepadHitTest.castArea(for: layout)

        for touch in touches {
            let pt = touch.location(in: self)
            let fx = Float(pt.x)
            let fy = Float(pt.y)

            if layout.menu.contains(px: fx, py: fy) {
                onButtonPressHaptic?()
                onMenuTap?()
                continue
            }
            if dpadTouch !== touch && castBox.contains(px: fx, py: fy) {
                onButtonPressHaptic?()
                onCastTap?()
                continue
            }
            if dpadTouch == nil && layout.pad.contains(px: fx, py: fy) {
                dpadTouch = touch
            }
            activeTouches.insert(touch)
        }
        recomputeTouches()
    }

    public override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        recomputeTouches()
    }

    public override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        for touch in touches {
            activeTouches.remove(touch)
            if dpadTouch === touch { dpadTouch = nil }
        }
        recomputeTouches()
    }

    public override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        activeTouches.removeAll()
        dpadTouch = nil
        recomputeTouches()
    }

    private func recomputeTouches() {
        guard let layout else { return }
        var next: JoypadButtons = []

        for touch in activeTouches {
            let pt = touch.location(in: self)
            if touch === dpadTouch {
                next.formUnion(GamepadHitTest.dpadDirection(at: pt, pad: layout.pad))
            } else {
                next.formUnion(GamepadHitTest.actionButtons(at: pt, layout: layout))
            }
        }

        let newlyPressed = next.subtracting(currentButtons)
        if next != currentButtons {
            currentButtons = next
            onButtonsChanged?(next)
            if !newlyPressed.isEmpty {
                onButtonPressHaptic?()
            }
        }
    }
}
#endif

// MARK: - macOS Pointer Overlay

#if os(macOS)
struct MacPointerGamepadOverlay: View {
    let layout: PadLayout
    let onButtonsChanged: (JoypadButtons) -> Void
    let onMenuTap: () -> Void
    let onCastTap: () -> Void
    let onMenuPressedChanged: (Bool) -> Void

    @ViewState private var heldButtons: JoypadButtons = []
    @ViewState private var draggingPad = false

    var body: some View {
        Color.clear
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { value in
                        let pt = value.location
                        let start = value.startLocation
                        let fx = Float(start.x)
                        let fy = Float(start.y)

                        if layout.menu.contains(px: fx, py: fy) {
                            onMenuPressedChanged(layout.menu.contains(px: Float(pt.x), py: Float(pt.y)))
                            return
                        }
                        if GamepadHitTest.castArea(for: layout).contains(px: fx, py: fy) {
                            return
                        }

                        var next: JoypadButtons = []
                        if draggingPad || layout.pad.contains(px: fx, py: fy) {
                            draggingPad = true
                            next = GamepadHitTest.dpadDirection(at: pt, pad: layout.pad)
                        } else {
                            next = GamepadHitTest.actionButtons(at: pt, layout: layout)
                        }

                        if next != heldButtons {
                            heldButtons = next
                            onButtonsChanged(next)
                        }
                    }
                    .onEnded { value in
                        let start = value.startLocation
                        let end = value.location
                        if layout.menu.contains(px: Float(start.x), py: Float(start.y)) {
                            onMenuPressedChanged(false)
                            if layout.menu.contains(px: Float(end.x), py: Float(end.y)) {
                                onMenuTap()
                            }
                        } else if GamepadHitTest.castArea(for: layout).contains(px: Float(start.x), py: Float(start.y)) {
                            if GamepadHitTest.castArea(for: layout).contains(px: Float(end.x), py: Float(end.y)) {
                                onCastTap()
                            }
                        }
                        draggingPad = false
                        if !heldButtons.isEmpty {
                            heldButtons = []
                            onButtonsChanged([])
                        }
                    }
            )
    }
}
#endif
