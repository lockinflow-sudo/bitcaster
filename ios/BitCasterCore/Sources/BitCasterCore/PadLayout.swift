import Foundation

/// All measurements, including insets, are in points (equivalent to Android dp).
public struct Box: Equatable, Hashable, Sendable {
    public var x: Float
    public var y: Float
    public var w: Float
    public var h: Float

    public init(x: Float, y: Float, w: Float, h: Float) {
        self.x = x
        self.y = y
        self.w = w
        self.h = h
    }

    public var right: Float { x + w }
    public var bottom: Float { y + h }
    public var cx: Float { x + w / 2 }
    public var cy: Float { y + h / 2 }

    public func contains(px: Float, py: Float) -> Bool {
        px >= x && px <= right && py >= y && py <= bottom
    }
}

public struct PadLayout: Equatable, Hashable, Sendable {
    public let wide: Bool
    public let screen: Box
    public let bezel: Box
    public let pad: Box
    public let b: Box
    public let a: Box
    public let select: Box
    public let start: Box
    public let menu: Box

    public var controls: [Box] {
        [pad, b, a, select, start, menu]
    }

    public init(
        wide: Bool,
        screen: Box,
        bezel: Box,
        pad: Box,
        b: Box,
        a: Box,
        select: Box,
        start: Box,
        menu: Box
    ) {
        self.wide = wide
        self.screen = screen
        self.bezel = bezel
        self.pad = pad
        self.b = b
        self.a = a
        self.select = select
        self.start = start
        self.menu = menu
    }

    /// `safe` is the window minus the stable system bars, navigation gestures and cutouts.
    /// `aspect` is the game picture's width / height. `top` is the first row the bezel may use (clear of the screws).
    /// `window` is the whole window: in landscape the screen isn't touched, so it may use the height the hidden
    /// status bar and gesture bar keep free, inside the shell's rim.
    ///
    /// Portrait: the screen spans the width at the game's own shape. The d-pad and A/B share one row with
    /// SELECT · ••• · START just below, each lever under its own control; that group is centred in the
    /// height left under the screen. Landscape: the screen fills the height and the two columns
    /// mirror each other (••• opposite the speaker, SELECT under the d-pad, START under A/B).
    public static func fit(
        safe: Box,
        aspect: Float = 4.0 / 3.0,
        top: Float = 0,
        window: Box? = nil,
        buttonRise: Float = 0
    ) -> PadLayout {
        let wide = safe.w > safe.h
        let x = safe.x + 16
        let y = safe.y + 16
        let w = max(safe.w - 32, 1)
        let h = max(safe.h - 32, 1)
        // Only scale below phone-size windows, e.g. split screen.
        let s = min(1, min(w / (wide ? 480 : 288), h / (wide ? 258 : 460)))
        let head = 24 * s
        let foot = 10 * s
        let lip = 6 * s
        let leverW = 78 * s
        let leverH = 48 * s

        func centered(_ cx: Float, _ cy: Float, _ width: Float, _ height: Float) -> Box {
            Box(x: cx - width / 2, y: cy - height / 2, w: width, h: height)
        }

        // The largest A/B pair (key size, gap) that fits `room` across, next to a d-pad of size `d`.
        func keys(_ room: Float, _ d: Float) -> (Float, Float) {
            let key = min(84 * s, min((room - 2 * s) / 2, (d - 2 * s) / 2))
            let gap = max(min(14 * s, min(room - 2 * key, d - 2 * key)), 0)
            return (key, gap)
        }

        if wide {
            let tall = h - 2 * (leverH + 10 * s)
            // The screen comes first: the columns give up size, down to a 150pt d-pad, to keep its shape.
            // Each column keeps 16pt around its controls so their rings clear the bezel and the rim.
            let column = 182 * s
            let frameTop = window.map { min(y, $0.y + 14) } ?? y
            let frameBottom = window.map { max(y + h, $0.bottom - 14) } ?? (y + h)
            let frameH = frameBottom - frameTop
            let screenH = frameH - head - foot
            let screenW = max(min(screenH * aspect, w - 2 * column - 2 * lip - 16 * s), 1)
            let frameW = screenW + 2 * lip
            let bezel = Box(x: safe.cx - frameW / 2, y: frameTop, w: frameW, h: frameH)
            let screen = Box(x: bezel.x + lip, y: bezel.y + head, w: screenW, h: screenH)
            let side = (w - frameW) / 2
            let left = x + side / 2
            let right = x + w - side / 2
            let d = min(186 * s, min(tall, side - 32 * s))
            let (key, gap) = keys(side - 32 * s, d)
            let cy = y + h / 2
            let offset = (key + gap) / 2
            let pad = centered(left, cy, d, d)
            let a = centered(right + offset, cy - key * buttonRise, key, key)
            let b = centered(right - offset, cy + key * buttonRise, key, key)
            let select = centered(left, y + h - leverH / 2, leverW, leverH)
            let start = centered(right, y + h - leverH / 2, leverW, leverH)
            let menu = centered(right, y + leverH / 2, 76 * s, leverH)
            return PadLayout(
                wide: true,
                screen: screen,
                bezel: bezel,
                pad: pad,
                b: b,
                a: a,
                select: select,
                start: start,
                menu: menu
            )
        }

        // Outer margin keeps the key rings off the shell's rim; the middle gap keeps B off the d-pad ring.
        let d = min(176 * s, max(150 * s, (w - 56 * s) * 0.5))
        let key = min(80 * s, min(max(64 * s, (w - 68 * s - d) / 2), (d - 2 * s) / 2))
        let gap = max(min(12 * s, w - d - 2 * key - 1), 0)
        let bank = 2 * key + gap
        let free = max(w - d - bank, 0)
        let inset = min(free * 0.3, max(14 * s, free * 0.2))
        let padX = x + inset + d / 2
        let bankX = x + w - inset - bank / 2
        let row = max(d, key * 1.64)
        // The d-pad row and the levers under it form one group, like the controls on a handheld.
        let group = row + 28 * s + leverH

        // The bezel sits just inside the shell's inner rim.
        let edge = max(11 * s, 8 - 5 * s)
        let frameW = safe.w - 2 * edge
        let screenW = frameW - 2 * 5 * s
        let bezelY = min(max(safe.y + 8 * s, top), y)
        let room = y + h - group - 14 * s - bezelY
        let screenH = max(min(screenW / aspect, room - head - foot), 1)
        let bezel = Box(x: safe.x + edge, y: bezelY, w: frameW, h: screenH + head + foot)
        let screen = Box(x: bezel.x + 5 * s, y: bezel.y + head, w: screenW, h: screenH)
        // Centre the group in what is left, a little low so thumbs rest naturally.
        let spare = max(y + h - bezel.bottom - group, 14 * s)
        let cy = bezel.bottom + spare * 0.7 + row / 2
        let leverY = cy + row / 2 + 28 * s + leverH / 2
        let menu = centered(safe.cx, leverY, 76 * s, leverH)
        let select = centered(min(padX, menu.x - 8 * s - leverW / 2), leverY, leverW, leverH)
        let start = centered(max(bankX, menu.right + 8 * s + leverW / 2), leverY, leverW, leverH)
        let offset = (key + gap) / 2
        let pad = centered(padX, cy, d, d)
        let a = centered(bankX + offset, cy - key * buttonRise, key, key)
        let b = centered(bankX - offset, cy + key * buttonRise, key, key)
        return PadLayout(
            wide: false,
            screen: screen,
            bezel: bezel,
            pad: pad,
            b: b,
            a: a,
            select: select,
            start: start,
            menu: menu
        )
    }
}
