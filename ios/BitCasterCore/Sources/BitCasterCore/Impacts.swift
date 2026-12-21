import Foundation

/// Look for a short bright or red flash that returns to the previous scene.
public final class FlashDetector {
    private var previous = -1
    private var baseline = -1
    private var started: Int64 = 0
    private var lastHit: Int64 = -1000

    public init() {}

    /// Samples ARGB8888 / XRGB8888 pixels (0xAARRGGBB).
    public func sample(pixels: [UInt32], now: Int64) -> Bool {
        guard !pixels.isEmpty else { return false }
        var sum = 0
        for color in pixels {
            let r = Int((color >> 16) & 255)
            let g = Int((color >> 8) & 255)
            let b = Int(color & 255)
            sum += (r * 2 + g * 5 + b) / 8 + max(r - max(g, b), 0) / 2
        }
        return evaluate(level: sum / pixels.count, now: now)
    }

    /// Samples a BGRA8888 frame buffer on a 24×18 grid (matching Android's 24×18 readback).
    public func sampleBGRA(data: Data, width: Int, height: Int, bytesPerRow: Int, now: Int64) -> Bool {
        guard width > 0, height > 0, bytesPerRow >= width * 4, data.count >= bytesPerRow * height else {
            return false
        }
        let cols = 24
        let rows = 18
        var sum = 0
        data.withUnsafeBytes { raw in
            guard let base = raw.baseAddress?.assumingMemoryBound(to: UInt8.self) else { return }
            for row in 0..<rows {
                let y = (row * height) / rows
                let rowOffset = y * bytesPerRow
                for col in 0..<cols {
                    let x = (col * width) / cols
                    let p = rowOffset + x * 4
                    let b = Int(base[p])
                    let g = Int(base[p + 1])
                    let r = Int(base[p + 2])
                    sum += (r * 2 + g * 5 + b) / 8 + max(r - max(g, b), 0) / 2
                }
            }
        }
        return evaluate(level: sum / (cols * rows), now: now)
    }

    private func evaluate(level: Int, now: Int64) -> Bool {
        let before = previous
        previous = level
        if before < 0 || now - lastHit < 550 {
            return false
        }
        if baseline >= 0 {
            if now - started > 180 {
                baseline = -1
            } else if abs(level - baseline) <= 18 {
                baseline = -1
                lastHit = now
                return true
            }
        } else if level - before >= 48 {
            baseline = before
            started = now
        }
        return false
    }
}
