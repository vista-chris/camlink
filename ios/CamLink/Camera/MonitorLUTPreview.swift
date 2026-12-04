import Foundation
import SwiftUI
import MetalKit
import CoreImage
import AVFoundation

/// Metal-backed preview used only when a monitoring LUT is enabled.
///
/// AVCaptureVideoPreviewLayer cannot apply a LUT, so this view renders camera
/// frames through CIColorCube into an MTKView. It is deliberately preview-only;
/// WebRTC and photo output never see this transform.
struct MonitorLUTPreview: UIViewRepresentable {
    let camera: CameraEngine
    let lut: MonitorLUT
    let facing: CameraFacing
    let mirrorFront: Bool

    func makeUIView(context: Context) -> LUTPreviewUIView {
        let view = LUTPreviewUIView()
        view.configure(camera: camera, lut: lut, facing: facing, mirrorFront: mirrorFront)
        return view
    }

    func updateUIView(_ uiView: LUTPreviewUIView, context: Context) {
        uiView.update(lut: lut, facing: facing, mirrorFront: mirrorFront)
    }

    static func dismantleUIView(_ uiView: LUTPreviewUIView, coordinator: ()) {
        uiView.stopConsumingFrames()
    }
}

final class LUTPreviewUIView: MTKView, MTKViewDelegate {
    private var camera: CameraEngine?
    private var consumerID: UUID?
    private var lut: MonitorLUT = .off
    private var facing: CameraFacing = .back
    private var mirrorFront = false

    private let imageLock = NSLock()
    private var latestImage: CIImage?
    private var pendingDraw = false

    private let commandQueue: MTLCommandQueue?
    private let ciContext: CIContext?

    private static let cubeDimension = 32
    private static let filmicCube = LUTPreviewUIView.makeCubeData(.filmic)
    private static let warmCube = LUTPreviewUIView.makeCubeData(.warm)

    init() {
        let device = MTLCreateSystemDefaultDevice()
        self.commandQueue = device?.makeCommandQueue()
        if let device {
            self.ciContext = CIContext(mtlDevice: device)
        } else {
            self.ciContext = nil
        }
        super.init(frame: .zero, device: device)
        colorPixelFormat = .bgra8Unorm
        framebufferOnly = false
        enableSetNeedsDisplay = true
        isPaused = true
        autoResizeDrawable = true
        backgroundColor = .black
        isOpaque = true
        delegate = self
    }

    required init(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func configure(camera: CameraEngine, lut: MonitorLUT, facing: CameraFacing, mirrorFront: Bool) {
        self.camera = camera
        update(lut: lut, facing: facing, mirrorFront: mirrorFront)
        guard consumerID == nil else { return }
        consumerID = camera.addVideoFrameConsumer { [weak self] frame in
            self?.ingest(frame)
        }
    }

    func update(lut: MonitorLUT, facing: CameraFacing, mirrorFront: Bool) {
        self.lut = lut
        self.facing = facing
        self.mirrorFront = mirrorFront
    }

    func stopConsumingFrames() {
        if let camera, let consumerID {
            camera.removeVideoFrameConsumer(consumerID)
        }
        consumerID = nil
        camera = nil
    }

    deinit {
        stopConsumingFrames()
    }

    private func ingest(_ frame: CameraFrame) {
        guard let pixelBuffer = CMSampleBufferGetImageBuffer(frame.sampleBuffer) else { return }
        var image = CIImage(cvPixelBuffer: pixelBuffer)
        image = image.oriented(orientation(for: frame.rotationDegrees))
        if mirrorFront && facing == .front {
            image = image.transformed(by: CGAffineTransform(scaleX: -1, y: 1))
        }

        imageLock.lock()
        latestImage = image
        let schedule = !pendingDraw
        pendingDraw = true
        imageLock.unlock()

        if schedule {
            DispatchQueue.main.async { [weak self] in
                self?.setNeedsDisplay()
            }
        }
    }

    private func orientation(for degrees: Int) -> CGImagePropertyOrientation {
        switch degrees {
        case 0: return .up
        case 90: return .right
        case 180: return .down
        case 270: return .left
        default: return .right
        }
    }

    func mtkView(_ view: MTKView, drawableSizeWillChange size: CGSize) {}

    func draw(in view: MTKView) {
        imageLock.lock()
        let image = latestImage
        pendingDraw = false
        imageLock.unlock()

        guard let image,
              let ciContext,
              let commandQueue,
              let drawable = currentDrawable,
              let commandBuffer = commandQueue.makeCommandBuffer() else { return }

        let filtered = applyLUT(to: image)
        let canvas = CGRect(origin: .zero, size: drawableSize)
        guard canvas.width > 0, canvas.height > 0 else { return }

        let extent = filtered.extent
        guard extent.width > 0, extent.height > 0 else { return }
        let scale = max(canvas.width / extent.width, canvas.height / extent.height)
        let scaled = filtered.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
        let translated = scaled.transformed(by: CGAffineTransform(
            translationX: (canvas.width - scaled.extent.width) / 2 - scaled.extent.origin.x,
            y: (canvas.height - scaled.extent.height) / 2 - scaled.extent.origin.y
        ))

        ciContext.render(
            translated,
            to: drawable.texture,
            commandBuffer: commandBuffer,
            bounds: canvas,
            colorSpace: CGColorSpaceCreateDeviceRGB()
        )
        commandBuffer.present(drawable)
        commandBuffer.commit()
    }

    private func applyLUT(to image: CIImage) -> CIImage {
        guard lut != .off, let filter = CIFilter(name: "CIColorCube") else { return image }
        let cube = lut == .warm ? Self.warmCube : Self.filmicCube
        filter.setValue(Self.cubeDimension, forKey: "inputCubeDimension")
        filter.setValue(cube, forKey: "inputCubeData")
        filter.setValue(image, forKey: kCIInputImageKey)
        return filter.outputImage ?? image
    }

    private static func makeCubeData(_ lut: MonitorLUT) -> Data {
        let dimension = cubeDimension
        var data = [Float]()
        data.reserveCapacity(dimension * dimension * dimension * 4)
        for blueIndex in 0..<dimension {
            for greenIndex in 0..<dimension {
                for redIndex in 0..<dimension {
                    let r = Float(redIndex) / Float(dimension - 1)
                    let g = Float(greenIndex) / Float(dimension - 1)
                    let b = Float(blueIndex) / Float(dimension - 1)
                    var rr = r, gg = g, bb = b

                    switch lut {
                    case .filmic:
                        // Slight S-curve with lifted shadows and a soft
                        // highlight shoulder. Monitoring only.
                        rr = curve(r, contrast: 1.08, lift: 0.012)
                        gg = curve(g, contrast: 1.06, lift: 0.010)
                        bb = curve(b, contrast: 1.04, lift: 0.012)
                        let luma = 0.2126 * rr + 0.7152 * gg + 0.0722 * bb
                        rr = luma + (rr - luma) * 0.94
                        gg = luma + (gg - luma) * 0.94
                        bb = luma + (bb - luma) * 0.94
                    case .warm:
                        rr = min(1, curve(r, contrast: 1.02, lift: 0) * 1.045)
                        gg = min(1, curve(g, contrast: 1.02, lift: 0) * 1.005)
                        bb = min(1, curve(b, contrast: 1.02, lift: 0) * 0.965)
                    case .off:
                        break
                    }

                    data.append(rr)
                    data.append(gg)
                    data.append(bb)
                    data.append(1)
                }
            }
        }
        return data.withUnsafeBytes { Data($0) }
    }

    private static func curve(_ value: Float, contrast: Float, lift: Float) -> Float {
        let pivoted = (value - 0.5) * contrast + 0.5
        let lifted = pivoted + lift * (1 - pivoted)
        return min(1, max(0, lifted))
    }
}
