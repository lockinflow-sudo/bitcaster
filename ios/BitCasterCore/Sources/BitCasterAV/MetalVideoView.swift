import BitCasterCore
import CoreGraphics
import Foundation
import ImageIO
import Metal
import MetalKit
import SwiftUI
import UniformTypeIdentifiers

#if os(iOS)
import UIKit
#elseif os(macOS)
import AppKit
#endif

/// Thread-safe latest-frame pixel buffer (tightly packed or strided BGRA8888) shared between
/// `EmulatorSession` and `MetalVideoView`.
///
/// Reuses its backing byte storage across frames to avoid per-frame allocations.
public final class VideoFrameBuffer: @unchecked Sendable {
    private let lock = NSLock()
    private var storage: [UInt8] = []
    private var frameWidth: Int = 0
    private var frameHeight: Int = 0
    private var frameBytesPerRow: Int = 0
    private var generation: UInt64 = 0

    public init() {}

    /// Current frame dimensions `(width, height)`, or `(0, 0)` before the first frame arrives.
    public var dimensions: (width: Int, height: Int) {
        lock.lock()
        defer { lock.unlock() }
        return (frameWidth, frameHeight)
    }

    /// True once at least one non-empty frame has been written.
    public var hasFrame: Bool {
        lock.lock()
        defer { lock.unlock() }
        return frameWidth > 0 && frameHeight > 0 && !storage.isEmpty
    }

    /// Monotonically increasing counter incremented on each frame update.
    public var frameGeneration: UInt64 {
        lock.lock()
        defer { lock.unlock() }
        return generation
    }

    /// Copies a BGRA8888 frame from raw memory into the reusable buffer.
    public func update(width: Int, height: Int, bytesPerRow: Int, data: UnsafeRawBufferPointer) {
        guard width > 0, height > 0, bytesPerRow >= width * 4, let base = data.baseAddress else {
            return
        }
        let needed = bytesPerRow * height
        guard data.count >= needed else { return }

        lock.lock()
        if storage.count != needed {
            storage = [UInt8](repeating: 0, count: needed)
        }
        storage.withUnsafeMutableBytes { dst in
            if let dstBase = dst.baseAddress {
                memcpy(dstBase, base, needed)
            }
        }
        frameWidth = width
        frameHeight = height
        frameBytesPerRow = bytesPerRow
        generation &+= 1
        lock.unlock()
    }

    /// Copies a BGRA8888 frame from `Data` into the reusable buffer.
    public func update(width: Int, height: Int, bytesPerRow: Int, data: Data) {
        data.withUnsafeBytes { raw in
            update(width: width, height: height, bytesPerRow: bytesPerRow, data: raw)
        }
    }

    /// Copies a `VideoFrame` delivered by `LibretroCore` / `EmulatorSession`.
    public func update(frame: VideoFrame) {
        update(
            width: frame.width,
            height: frame.height,
            bytesPerRow: frame.bytesPerRow,
            data: frame.bgraData
        )
    }

    /// Clears the stored frame so the display renders blank black until the next frame arrives.
    public func clear() {
        lock.lock()
        frameWidth = 0
        frameHeight = 0
        frameBytesPerRow = 0
        storage.removeAll(keepingCapacity: true)
        generation &+= 1
        lock.unlock()
    }

    /// Returns a copy of the latest frame's raw BGRA8888 pixels and geometry.
    public func snapshotData() -> (width: Int, height: Int, bytesPerRow: Int, data: Data)? {
        lock.lock()
        defer { lock.unlock() }
        guard frameWidth > 0, frameHeight > 0, frameBytesPerRow >= frameWidth * 4 else {
            return nil
        }
        let count = frameBytesPerRow * frameHeight
        guard storage.count >= count else { return nil }
        return (frameWidth, frameHeight, frameBytesPerRow, Data(storage.prefix(count)))
    }

    /// Captures the latest video frame as JPEG data suitable for saving to `GameFiles.art`.
    public func captureJPEGData(compressionQuality: CGFloat = 0.85) -> Data? {
        guard let snap = snapshotData() else { return nil }
        let colorSpace = CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGBitmapInfo(
            rawValue: CGImageAlphaInfo.noneSkipFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue
        )
        guard let provider = CGDataProvider(data: snap.data as CFData),
              let cgImage = CGImage(
                  width: snap.width,
                  height: snap.height,
                  bitsPerComponent: 8,
                  bitsPerPixel: 32,
                  bytesPerRow: snap.bytesPerRow,
                  space: colorSpace,
                  bitmapInfo: bitmapInfo,
                  provider: provider,
                  decode: nil,
                  shouldInterpolate: false,
                  intent: .defaultIntent
              )
        else {
            return nil
        }

        let output = NSMutableData()
        guard let destination = CGImageDestinationCreateWithData(
            output as CFMutableData,
            UTType.jpeg.identifier as CFString,
            1,
            nil
        ) else {
            return nil
        }
        let options: [CFString: Any] = [
            kCGImageDestinationLossyCompressionQuality: max(0.1, min(1.0, compressionQuality)),
        ]
        CGImageDestinationAddImage(destination, cgImage, options as CFDictionary)
        guard CGImageDestinationFinalize(destination) else {
            return nil
        }
        return output as Data
    }

    /// Runs `body` while holding the buffer lock if a frame newer than `lastGeneration` exists.
    /// Avoids intermediate `Data` copies during Metal texture upload.
    fileprivate func withFrameIfNewer(
        than lastGeneration: UInt64,
        _ body: (_ width: Int, _ height: Int, _ bytesPerRow: Int, _ pixels: UnsafeRawPointer?) -> Void
    ) -> UInt64 {
        lock.lock()
        defer { lock.unlock() }
        guard generation != lastGeneration else {
            return lastGeneration
        }
        let gen = generation
        if frameWidth > 0, frameHeight > 0, frameBytesPerRow >= frameWidth * 4,
           storage.count >= frameBytesPerRow * frameHeight
        {
            storage.withUnsafeBytes { raw in
                body(frameWidth, frameHeight, frameBytesPerRow, raw.baseAddress)
            }
        } else {
            body(0, 0, 0, nil)
        }
        return gen
    }
}

// MARK: - SwiftUI Metal Video View

/// Hardware-accelerated Metal renderer displaying a `VideoFrameBuffer` with crisp nearest-neighbor
/// pixel filtering and aspect-preserving scaling (supporting both 4:3 NES and 10:9 Game Boy).
public struct MetalVideoView: View {
    public let frameBuffer: VideoFrameBuffer
    public let aspectRatio: Double
    public let integerScaling: Bool

    public init(
        frameBuffer: VideoFrameBuffer,
        aspectRatio: Double = 4.0 / 3.0,
        integerScaling: Bool = false
    ) {
        self.frameBuffer = frameBuffer
        self.aspectRatio = aspectRatio
        self.integerScaling = integerScaling
    }

    public var body: some View {
        MetalVideoRepresentable(
            frameBuffer: frameBuffer,
            aspectRatio: aspectRatio,
            integerScaling: integerScaling
        )
    }
}

#if os(iOS)
private struct MetalVideoRepresentable: UIViewRepresentable {
    let frameBuffer: VideoFrameBuffer
    let aspectRatio: Double
    let integerScaling: Bool

    func makeCoordinator() -> MetalVideoRenderer {
        MetalVideoRenderer(
            frameBuffer: frameBuffer,
            aspectRatio: aspectRatio,
            integerScaling: integerScaling
        )
    }

    func makeUIView(context: Context) -> MTKView {
        let view = MTKView()
        context.coordinator.configure(view: view)
        return view
    }

    func updateUIView(_ uiView: MTKView, context: Context) {
        context.coordinator.update(
            frameBuffer: frameBuffer,
            aspectRatio: aspectRatio,
            integerScaling: integerScaling
        )
    }
}
#elseif os(macOS)
private struct MetalVideoRepresentable: NSViewRepresentable {
    let frameBuffer: VideoFrameBuffer
    let aspectRatio: Double
    let integerScaling: Bool

    func makeCoordinator() -> MetalVideoRenderer {
        MetalVideoRenderer(
            frameBuffer: frameBuffer,
            aspectRatio: aspectRatio,
            integerScaling: integerScaling
        )
    }

    func makeNSView(context: Context) -> MTKView {
        let view = MTKView()
        context.coordinator.configure(view: view)
        return view
    }

    func updateNSView(_ nsView: MTKView, context: Context) {
        context.coordinator.update(
            frameBuffer: frameBuffer,
            aspectRatio: aspectRatio,
            integerScaling: integerScaling
        )
    }
}
#endif

// MARK: - Metal Renderer

private struct QuadUniforms {
    var scaleX: Float
    var scaleY: Float
}

@MainActor
private final class MetalVideoRenderer: NSObject, MTKViewDelegate {
    private static let shaderSource = """
    #include <metal_stdlib>
    using namespace metal;

    struct QuadUniforms {
        float2 scale;
    };

    struct VertexOut {
        float4 position [[position]];
        float2 texCoord;
    };

    vertex VertexOut bc_vertex(uint vid [[vertex_id]], constant QuadUniforms &u [[buffer(0)]]) {
        constexpr float2 positions[4] = {
            float2(-1.0, -1.0),
            float2( 1.0, -1.0),
            float2(-1.0,  1.0),
            float2( 1.0,  1.0)
        };
        constexpr float2 texCoords[4] = {
            float2(0.0, 1.0),
            float2(1.0, 1.0),
            float2(0.0, 0.0),
            float2(1.0, 0.0)
        };

        VertexOut out;
        out.position = float4(positions[vid] * u.scale, 0.0, 1.0);
        out.texCoord = texCoords[vid];
        return out;
    }

    fragment float4 bc_fragment(
        VertexOut in [[stage_in]],
        texture2d<float> colorTex [[texture(0)]],
        sampler nearestSampler [[sampler(0)]]
    ) {
        float4 c = colorTex.sample(nearestSampler, in.texCoord);
        return float4(c.rgb, 1.0);
    }
    """

    private var frameBuffer: VideoFrameBuffer
    private var aspectRatio: Double
    private var integerScaling: Bool

    private var device: MTLDevice?
    private var commandQueue: MTLCommandQueue?
    private var pipelineState: MTLRenderPipelineState?
    private var samplerState: MTLSamplerState?
    private var texture: MTLTexture?
    private var textureWidth: Int = 0
    private var textureHeight: Int = 0
    private var uploadedGeneration: UInt64 = 0

    init(frameBuffer: VideoFrameBuffer, aspectRatio: Double, integerScaling: Bool) {
        self.frameBuffer = frameBuffer
        self.aspectRatio = aspectRatio
        self.integerScaling = integerScaling
        super.init()
    }

    func configure(view: MTKView) {
        view.colorPixelFormat = .bgra8Unorm
        // Matches BitCaster's obsidian bezel glass (#020308).
        view.clearColor = MTLClearColor(red: 2.0 / 255.0, green: 3.0 / 255.0, blue: 8.0 / 255.0, alpha: 1.0)
        view.framebufferOnly = true
        view.preferredFramesPerSecond = 60
        view.enableSetNeedsDisplay = false
        view.isPaused = false
        #if os(iOS)
        view.isOpaque = true
        view.backgroundColor = UIColor(red: 2.0 / 255.0, green: 3.0 / 255.0, blue: 8.0 / 255.0, alpha: 1.0)
        #elseif os(macOS)
        view.layer?.isOpaque = true
        #endif

        guard let device = MTLCreateSystemDefaultDevice() else {
            view.isPaused = true
            return
        }

        self.device = device
        self.commandQueue = device.makeCommandQueue()
        view.device = device
        view.delegate = self

        buildPipeline(device: device, pixelFormat: view.colorPixelFormat)
    }

    func update(frameBuffer: VideoFrameBuffer, aspectRatio: Double, integerScaling: Bool) {
        if self.frameBuffer !== frameBuffer {
            self.frameBuffer = frameBuffer
            self.uploadedGeneration = 0
        }
        self.aspectRatio = aspectRatio
        self.integerScaling = integerScaling
    }

    private func buildPipeline(device: MTLDevice, pixelFormat: MTLPixelFormat) {
        guard let library = try? device.makeLibrary(source: Self.shaderSource, options: nil),
              let vertexFn = library.makeFunction(name: "bc_vertex"),
              let fragmentFn = library.makeFunction(name: "bc_fragment")
        else {
            return
        }

        let desc = MTLRenderPipelineDescriptor()
        desc.vertexFunction = vertexFn
        desc.fragmentFunction = fragmentFn
        desc.colorAttachments[0].pixelFormat = pixelFormat

        self.pipelineState = try? device.makeRenderPipelineState(descriptor: desc)

        let samplerDesc = MTLSamplerDescriptor()
        samplerDesc.minFilter = .nearest
        samplerDesc.magFilter = .nearest
        samplerDesc.mipFilter = .notMipmapped
        samplerDesc.sAddressMode = .clampToEdge
        samplerDesc.tAddressMode = .clampToEdge
        self.samplerState = device.makeSamplerState(descriptor: samplerDesc)
    }

    private func ensureTexture(width: Int, height: Int) -> MTLTexture? {
        if let texture, textureWidth == width, textureHeight == height {
            return texture
        }
        guard let device, width > 0, height > 0 else { return nil }
        let desc = MTLTextureDescriptor.texture2DDescriptor(
            pixelFormat: .bgra8Unorm,
            width: width,
            height: height,
            mipmapped: false
        )
        desc.usage = .shaderRead
        #if os(macOS)
        desc.storageMode = .managed
        #else
        desc.storageMode = .shared
        #endif
        guard let newTexture = device.makeTexture(descriptor: desc) else {
            return nil
        }
        self.texture = newTexture
        self.textureWidth = width
        self.textureHeight = height
        return newTexture
    }

    private func computeScale(drawableSize: CGSize) -> QuadUniforms {
        let viewW = Double(drawableSize.width)
        let viewH = Double(drawableSize.height)
        guard viewW > 0, viewH > 0 else {
            return QuadUniforms(scaleX: 1, scaleY: 1)
        }

        let targetAspect: Double
        if aspectRatio > 0 && aspectRatio.isFinite {
            targetAspect = aspectRatio
        } else if textureWidth > 0 && textureHeight > 0 {
            targetAspect = Double(textureWidth) / Double(textureHeight)
        } else {
            targetAspect = 4.0 / 3.0
        }

        if integerScaling, textureWidth > 0, textureHeight > 0 {
            let baseW = Double(textureWidth)
            let baseH = Double(textureHeight)
            let maxFactor = floor(min(viewW / baseW, viewH / baseH))
            if maxFactor >= 1.0 {
                let quadW = baseW * maxFactor
                let quadH = baseH * maxFactor
                return QuadUniforms(
                    scaleX: Float(quadW / viewW),
                    scaleY: Float(quadH / viewH)
                )
            }
        }

        let viewAspect = viewW / viewH
        if viewAspect > targetAspect {
            // Pillarbox: fit height, shrink X.
            return QuadUniforms(scaleX: Float(targetAspect / viewAspect), scaleY: 1.0)
        } else {
            // Letterbox: fit width, shrink Y.
            return QuadUniforms(scaleX: 1.0, scaleY: Float(viewAspect / targetAspect))
        }
    }

    // MARK: - MTKViewDelegate

    func mtkView(_ view: MTKView, drawableSizeWillChange size: CGSize) {}

    func draw(in view: MTKView) {
        guard let commandQueue,
              let pipelineState,
              let samplerState,
              let renderPass = view.currentRenderPassDescriptor,
              let drawable = view.currentDrawable
        else {
            return
        }

        uploadedGeneration = frameBuffer.withFrameIfNewer(than: uploadedGeneration) { width, height, bytesPerRow, pixels in
            guard width > 0, height > 0, let pixels else {
                self.texture = nil
                self.textureWidth = 0
                self.textureHeight = 0
                return
            }
            if let tex = self.ensureTexture(width: width, height: height) {
                let region = MTLRegionMake2D(0, 0, width, height)
                tex.replace(
                    region: region,
                    mipmapLevel: 0,
                    withBytes: pixels,
                    bytesPerRow: bytesPerRow
                )
            }
        }

        guard let commandBuffer = commandQueue.makeCommandBuffer(),
              let encoder = commandBuffer.makeRenderCommandEncoder(descriptor: renderPass)
        else {
            return
        }

        if let texture {
            var uniforms = computeScale(drawableSize: view.drawableSize)
            encoder.setRenderPipelineState(pipelineState)
            encoder.setVertexBytes(&uniforms, length: MemoryLayout<QuadUniforms>.stride, index: 0)
            encoder.setFragmentTexture(texture, index: 0)
            encoder.setFragmentSamplerState(samplerState, index: 0)
            encoder.drawPrimitives(type: .triangleStrip, vertexStart: 0, vertexCount: 4)
        }

        encoder.endEncoding()
        commandBuffer.present(drawable)
        commandBuffer.commit()
    }
}
